#!/usr/bin/env python3
"""PPO-lite：按手结算回报 + critic 基线 + clip 目标，多 epoch 小批量更新。

- reward：每手 bb（NN 方相对收益，clamp ±40），该手全部决策共享。
- critic：84 -> 128 -> 64 -> 1，MSE 回归每手回报，跨迭代持久化（critic.pt）。
  上次按手回报实验崩坏在「全局均值基线」，不是粒度本身；V(s) 基线解决偏态问题。
- advantage = r − V(s)，批内标准化。
- policy：PPO clip（eps=0.2）+ 熵 bonus + KL 早停 + 梯度裁剪，防策略坍缩。

用法: train_ppo.py <model> <traj> <out> [lr] [critic_lr] [critic.pt]
"""
import sys, os, struct, time, torch
import torch.nn.functional as F
from torch_bridge import D, load_mlp, save_mlp

torch.set_num_threads(24)

MODEL, TRAJ, OUT = sys.argv[1], sys.argv[2], sys.argv[3]
LR = float(sys.argv[4]) if len(sys.argv) > 4 else 0.0001
CRITIC_LR = float(sys.argv[5]) if len(sys.argv) > 5 else 0.001
CRITIC_PATH = sys.argv[6] if len(sys.argv) > 6 else 'tools/nn/build/critic.pt'
EPOCHS, CLIP, ENT, KL_STOP, BATCH = 3, 0.2, 0.02, 0.015, 4096
# 熵下限保护：批次熵跌破 ENT_FLOOR 时熵系数放大 ENT_BOOST 倍，防止策略坍缩成确定性
ENT_FLOOR, ENT_BOOST = 0.5, 5.0

# ---- 读取按手轨迹：每步 (state, action)，每手一个 reward ----
states, actions, hand_of, hand_rewards = [], [], [], []
with open(TRAJ, 'rb') as f:
    ntraj = struct.unpack('>i', f.read(4))[0]
    for _ in range(ntraj):
        nh = struct.unpack('>i', f.read(4))[0]
        for _ in range(nh):
            n = struct.unpack('>i', f.read(4))[0]
            for _ in range(n):
                states.append(struct.unpack(f'>{D}d', f.read(8 * D)))
                actions.append(struct.unpack('>i', f.read(4))[0])
                hand_of.append(len(hand_rewards))
            hand_rewards.append(struct.unpack('>d', f.read(8))[0])

X = torch.tensor(states, dtype=torch.float32)
A = torch.tensor(actions, dtype=torch.long)
HAND = torch.tensor(hand_of, dtype=torch.long)
R = torch.tensor(hand_rewards, dtype=torch.float32)
print(f'PPO batch: steps={len(A)} hands={len(R)} r_mean={R.mean():.3f} r_std={R.std():.3f}', flush=True)

# ---- critic：持久化，回归每手回报 ----
class Critic(torch.nn.Module):
    def __init__(self):
        super().__init__()
        self.f1 = torch.nn.Linear(D, 128)
        self.f2 = torch.nn.Linear(128, 64)
        self.f3 = torch.nn.Linear(64, 1)

    def forward(self, x):
        h = F.relu(self.f1(x))
        h = F.relu(self.f2(h))
        return self.f3(h).squeeze(-1)

critic = Critic()
if os.path.exists(CRITIC_PATH):
    critic.load_state_dict(torch.load(CRITIC_PATH, weights_only=True))
else:
    print('critic: fresh init', flush=True)
c_opt = torch.optim.Adam(critic.parameters(), lr=CRITIC_LR)
R_hand = R[HAND]  # 每步展开成所在手的回报
t0 = time.time()
for ep in range(2):
    for idx in torch.randperm(len(X)).split(8192):
        loss = F.mse_loss(critic(X[idx]), R_hand[idx])
        c_opt.zero_grad(); loss.backward()
        torch.nn.utils.clip_grad_norm_(critic.parameters(), 5.0)
        c_opt.step()
torch.save(critic.state_dict(), CRITIC_PATH)
with torch.no_grad():
    v_mse = F.mse_loss(critic(X), R_hand)
print(f'critic trained: mse={v_mse:.3f} ({time.time()-t0:.1f}s)', flush=True)

# ---- advantage：r − V(s)，批内标准化 ----
with torch.no_grad():
    ADV = R_hand - critic(X)
ADV = (ADV - ADV.mean()) / (ADV.std() + 1e-8)

# ---- policy：PPO clip 更新 ----
W1, b1, W2, b2, W3, b3 = [p.detach().clone().requires_grad_(True) for p in load_mlp(MODEL)]
params = [W1, b1, W2, b2, W3, b3]
opt = torch.optim.Adam(params, lr=LR)

def forward_logits(x):
    h = F.relu(x @ W1 + b1)
    h = F.relu(h @ W2 + b2)
    return h @ W3 + b3

with torch.no_grad():
    LOGP_OLD = F.log_softmax(forward_logits(X), 1).gather(1, A.unsqueeze(1)).squeeze(1)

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
        logits = forward_logits(x)
        logp = F.log_softmax(logits, 1).gather(1, a.unsqueeze(1)).squeeze(1)
        ratio = (logp - lo).exp()
        s1 = ratio * adv
        s2 = ratio.clamp(1 - CLIP, 1 + CLIP) * adv
        pi_loss = -torch.min(s1, s2).mean()
        ent = entropy_of(logits).mean()
        # 熵下限：跌破 ENT_FLOOR 时加强熵正则，防坍缩
        ent_coef = ENT * (ENT_BOOST if ent.item() < ENT_FLOOR else 1.0)
        loss = pi_loss - ent_coef * ent
        opt.zero_grad(); loss.backward()
        torch.nn.utils.clip_grad_norm_(params, 1.0)
        opt.step()
        with torch.no_grad():
            kl = (lo - logp).mean().abs()
        if kl > KL_STOP:
            print(f'early stop ep={ep} kl={kl:.4f}', flush=True)
            stop = True
            break

save_mlp(OUT, tuple(p.detach().numpy() for p in params))
print(f'updated -> {OUT} ({time.time()-t0:.1f}s) entropy={ent:.3f} stopped={stop}', flush=True)
