#!/usr/bin/env python3
"""PPO-lite：按手结算回报 + critic 基线 + clip 目标，多 epoch 小批量更新。

- reward：每手 bb（NN 方相对收益，clamp ±300），该手全部决策共享。
- critic：D -> 128 -> 64 -> 1，MSE 回归每手回报，跨迭代持久化（critic.pt）。
  上次按手回报实验崩坏在「全局均值基线」，不是粒度本身；V(s) 基线解决偏态问题。
- advantage = r − V(s)，批内标准化。
- policy：PPO clip（eps=0.2）+ 熵 bonus + KL 早停 + 梯度裁剪，防策略坍缩。

两种模式：
  一次性: train_ppo.py <model> <traj> <out> [lr] [critic_lr] [critic.pt]
  常驻:   train_ppo.py --serve <model> <critic> <out_dir> [lr] [critic_lr]
          轮询 out_dir/ppo_cmd.txt（'STEP <traj> <iter>' / 'LOAD <model> <iter>' / 'QUIT'），
          每步写 ppo_next_<iter>.mlp 应答。权重常驻内存，省去每次 import torch 的固定开销。
          语义与一次性模式逐项一致（Adam 每步重建、critic 权重持久化、KL 早停、熵保护）。
"""
import sys, os, struct, time, torch
import torch.nn.functional as F
from torch_bridge import D, load_mlp, save_mlp

torch.set_num_threads(int(os.environ.get("TORCH_THREADS", "16")))

EPOCHS, CLIP, ENT, KL_STOP, BATCH = 3, 0.2, 0.02, 0.015, 4096
# 熵下限保护：批次熵跌破 ENT_FLOOR 时熵系数放大 ENT_BOOST 倍，防止策略坍缩成确定性
ENT_FLOOR, ENT_BOOST = 0.5, 5.0
# 差分学习率（新特征适配）：前 OLD_D 维是旧 ppo_v3 特征，122 维之后的追加特征单独用高 lr，
# 旧行用小 lr 或冻结，避免 320 轮全量微调时新行几乎学不动、旧行先漂移。
OLD_D = 122
DIFF_LR = os.environ.get('PPO_DIFF_LR') == '1'
NEW_LR = float(os.environ.get('PPO_NEW_LR', '0.0005'))
BASE_LR = float(os.environ.get('PPO_BASE_LR', '0.00001'))


class Critic(torch.nn.Module):
    def __init__(self, in_dim):
        super().__init__()
        self.f1 = torch.nn.Linear(in_dim, 128)
        self.f2 = torch.nn.Linear(128, 64)
        self.f3 = torch.nn.Linear(64, 1)

    def forward(self, x):
        h = F.relu(self.f1(x))
        h = F.relu(self.f2(h))
        return self.f3(h).squeeze(-1)


def read_traj(path, in_dim):
    """读取按手轨迹：每步 (state[in_dim], action)，每手一个 reward。
    153 维旧模型与 161 维桌型门控模型共用同一文件格式，in_dim 取模型第一维。"""
    states, actions, hand_of, hand_rewards = [], [], [], []
    with open(path, 'rb') as f:
        ntraj = struct.unpack('>i', f.read(4))[0]
        for _ in range(ntraj):
            nh = struct.unpack('>i', f.read(4))[0]
            for _ in range(nh):
                n = struct.unpack('>i', f.read(4))[0]
                for _ in range(n):
                    states.append(struct.unpack(f'>{in_dim}d', f.read(8 * in_dim)))
                    actions.append(struct.unpack('>i', f.read(4))[0])
                    hand_of.append(len(hand_rewards))
                hand_rewards.append(struct.unpack('>d', f.read(8))[0])
    return (torch.tensor(states, dtype=torch.float32),
            torch.tensor(actions, dtype=torch.long),
            torch.tensor(hand_of, dtype=torch.long),
            torch.tensor(hand_rewards, dtype=torch.float32))


def make_net(model_path):
    """加载模型为可训练状态；DIFF_LR 时把 W1 拆成旧特征行(冻结) + 新特征行(高 lr)。"""
    W1, b1, W2, b2, W3, b3 = load_mlp(model_path)
    if DIFF_LR:
        if W1.shape[0] != D:
            raise ValueError(f'DIFF_LR 需要 {D} 维模型，得到 {W1.shape[0]}')
        w_old = W1[:OLD_D].detach().clone()
        w_new = W1[OLD_D:].clone().requires_grad_(True)
        trainable_rest = BASE_LR > 0
        rest = []
        for t in (b1, W2, b2, W3, b3):
            rest.append(t.clone().requires_grad_(trainable_rest))
        return {'diff': True, 'w_old': w_old, 'w_new': w_new, 'rest': rest}
    params = [p.detach().clone().requires_grad_(True) for p in (W1, b1, W2, b2, W3, b3)]
    return {'diff': False, 'params': params}


def net_in_dim(net):
    if net['diff']:
        return net['w_old'].shape[0] + net['w_new'].shape[0]
    return net['params'][0].shape[0]


def forward_logits(net, x):
    if net['diff']:
        b1, W2, b2, W3, b3 = net['rest']
        h = F.relu(x[:, :OLD_D] @ net['w_old'] + x[:, OLD_D:] @ net['w_new'] + b1)
    else:
        W1, b1, W2, b2, W3, b3 = net['params']
        h = F.relu(x @ W1 + b1)
    h = F.relu(h @ W2 + b2)
    return h @ W3 + b3


def save_net(net, out_path):
    if net['diff']:
        W1 = torch.cat([net['w_old'], net['w_new'].detach()], dim=0)
        rest = net['rest']
        arrays = [W1] + rest
    else:
        arrays = net['params']
    save_mlp(out_path, tuple(p.detach().cpu().numpy() for p in arrays))


def policy_update(net, X, A, R, HAND, lr, critic_lr, critic_path, critic_state, out_path, t0):
    """PPO clip 更新：critic 基线 + advantage 标准化 + KL 早停。net 原地更新并写出。

    critic_state：上一迭代的 critic 权重（None = 全新初始化）；训练后落盘并返回新状态。
    """
    # ---- critic：回归每手回报（Adam 每次重建，与一次性模式语义一致）----
    in_dim = X.shape[1]
    critic = Critic(in_dim)
    if critic_state is not None and critic_state['f1.weight'].shape[1] == in_dim:
        critic.load_state_dict(critic_state)
    c_opt = torch.optim.Adam(critic.parameters(), lr=critic_lr)
    R_hand = R[HAND]  # 每步展开成所在手的回报
    for ep in range(2):
        for idx in torch.randperm(len(X)).split(8192):
            loss = F.mse_loss(critic(X[idx]), R_hand[idx])
            c_opt.zero_grad(); loss.backward()
            torch.nn.utils.clip_grad_norm_(critic.parameters(), 5.0)
            c_opt.step()
    new_critic_state = critic.state_dict()
    torch.save(new_critic_state, critic_path)
    with torch.no_grad():
        v_mse = F.mse_loss(critic(X), R_hand)
    print(f'critic trained: mse={v_mse:.3f} ({time.time()-t0:.1f}s)', flush=True)

    # ---- advantage：r − V(s)，批内标准化 ----
    with torch.no_grad():
        ADV = R_hand - critic(X)
    ADV = (ADV - ADV.mean()) / (ADV.std() + 1e-8)

    # ---- policy：PPO clip 更新 ----
    if net['diff']:
        trainable = [net['w_new']]
        opt_new = torch.optim.Adam([net['w_new']], lr=NEW_LR)
        opt_base = None
        if BASE_LR > 0:
            opt_base = torch.optim.Adam(net['rest'], lr=BASE_LR)
            trainable += net['rest']
        opt = None
    else:
        opt = torch.optim.Adam(net['params'], lr=lr)
        opt_new = opt_base = None
        trainable = net['params']

    with torch.no_grad():
        LOGP_OLD = F.log_softmax(forward_logits(net, X), 1).gather(1, A.unsqueeze(1)).squeeze(1)

    def entropy_of(logits):
        logp = F.log_softmax(logits, 1)
        return -(logp.exp() * logp).sum(1)

    stop = False
    ent = torch.tensor(0.0)
    for ep in range(EPOCHS):
        if stop:
            break
        for idx in torch.randperm(len(X)).split(BATCH):
            x, a, adv, lo = X[idx], A[idx], ADV[idx], LOGP_OLD[idx]
            logits = forward_logits(net, x)
            logp = F.log_softmax(logits, 1).gather(1, a.unsqueeze(1)).squeeze(1)
            ratio = (logp - lo).exp()
            s1 = ratio * adv
            s2 = ratio.clamp(1 - CLIP, 1 + CLIP) * adv
            pi_loss = -torch.min(s1, s2).mean()
            ent = entropy_of(logits).mean()
            # 熵下限：跌破 ENT_FLOOR 时加强熵正则，防坍缩
            ent_coef = ENT * (ENT_BOOST if ent.item() < ENT_FLOOR else 1.0)
            loss = pi_loss - ent_coef * ent
            if net['diff']:
                opt_new.zero_grad()
                if opt_base is not None:
                    opt_base.zero_grad()
            else:
                opt.zero_grad()
            loss.backward()
            torch.nn.utils.clip_grad_norm_(trainable, 1.0)
            if net['diff']:
                opt_new.step()
                if opt_base is not None:
                    opt_base.step()
            else:
                opt.step()
            with torch.no_grad():
                kl = (lo - logp).mean().abs()
            if kl > KL_STOP:
                print(f'early stop ep={ep} kl={kl:.4f}', flush=True)
                stop = True
                break

    save_net(net, out_path)
    print(f'updated -> {out_path} ({time.time()-t0:.1f}s) entropy={ent:.3f} stopped={stop}', flush=True)
    return new_critic_state


def serve(model_path, critic_path, out_dir, lr, critic_lr):
    """常驻模式：轮询 out_dir/ppo_cmd.txt（bash 原子 mv 写入），处理完删除并写应答文件。"""
    cmd_file = os.path.join(out_dir, 'ppo_cmd.txt')
    net = make_net(model_path)
    critic_state = None
    if os.path.exists(critic_path):
        critic_state = torch.load(critic_path, weights_only=True)
    print(f'serve: loaded {model_path}, waiting commands', flush=True)
    while True:
        if not os.path.exists(cmd_file):
            time.sleep(0.15)
            continue
        try:
            parts = open(cmd_file).read().split()
        finally:
            os.remove(cmd_file)
        op, iter_no = parts[0], parts[-1]
        out_next = os.path.join(out_dir, f'ppo_next_{iter_no}.mlp')
        if op == 'QUIT':
            print('serve: quit', flush=True)
            return
        if op == 'LOAD':
            net = make_net(parts[1])
            save_net(net, out_next)
            print(f'serve: loaded {parts[1]} (iter {iter_no})', flush=True)
            continue
        if op != 'STEP':
            print(f'serve: unknown op {op}', flush=True)
            continue
        t0 = time.time()
        X, A, HAND, R = read_traj(parts[1], net_in_dim(net))
        print(f'PPO batch: steps={len(A)} hands={len(R)} r_mean={R.mean():.3f} r_std={R.std():.3f}', flush=True)
        critic_state = policy_update(net, X, A, R, HAND, lr, critic_lr,
                                     critic_path, critic_state, out_next, t0)


# ---- 入口 ----
if len(sys.argv) > 1 and sys.argv[1] == '--serve':
    serve(sys.argv[2], sys.argv[3], sys.argv[4],
          float(sys.argv[5]) if len(sys.argv) > 5 else 0.0001,
          float(sys.argv[6]) if len(sys.argv) > 6 else 0.001)
    sys.exit(0)

MODEL, TRAJ, OUT = sys.argv[1], sys.argv[2], sys.argv[3]
LR = float(sys.argv[4]) if len(sys.argv) > 4 else 0.0001
CRITIC_LR = float(sys.argv[5]) if len(sys.argv) > 5 else 0.001
CRITIC_PATH = sys.argv[6] if len(sys.argv) > 6 else 'tools/nn/build/critic.pt'

net = make_net(MODEL)
X, A, HAND, R = read_traj(TRAJ, net_in_dim(net))
print(f'PPO batch: dim={net_in_dim(net)} steps={len(A)} hands={len(R)} r_mean={R.mean():.3f} r_std={R.std():.3f}', flush=True)

critic_state = None
if os.path.exists(CRITIC_PATH):
    critic_state = torch.load(CRITIC_PATH, weights_only=True)
else:
    print('critic: fresh init', flush=True)
t0 = time.time()
policy_update(net, X, A, R, HAND, LR, CRITIC_LR, CRITIC_PATH, critic_state, OUT, t0)
