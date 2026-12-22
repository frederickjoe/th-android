#!/usr/bin/env python3
"""ppo_v9 大注防守门控适配器：冻结 ppo_v8 权重，只训练 491 维输入中的 165 个新门控行。

491 维 = 326（ppo_v8 输入，前 326 行权重完整保留）
         + 1 场景指示（probeDefenseGate：翻后首次下注，跟注额 ∈ (半池, 2倍底池]）
         + 161 维基础/桌型特征复制
         + 3 维末次下注者统计（probeRate / pfr / aggression）。
门控未激活时新输入全 0，输出与 ppo_v8 逐位一致。

「RL + 启发式」两阶段训练：
  1) 启发式：读取 BigProbeCollector 采集的 491 维状态 + HARD 规则教师动作标签，CE 预训练；
  2) RL：读取 MultiRlRollout 真实牌局轨迹（只取门控激活决策点），PPO clip 更新；
     同时保留启发式教师 CE 锚定（ANCHOR_W），防止偏离已知有效防守。

用法:
  train_hybrid_gate.py <init_or_current.mlp> <out_prefix> <guide.dat[,guide2.dat]> [normal.dat] 
环境变量:
  EPOCHS=12 LR=1e-3 BATCH=2048 WD=1e-4 GUIDE_W=1 NORMAL_W=4 SEED=12345 TORCH_THREADS=16
  TRAJ=<MultiRlRollout输出>  PPO_EPOCHS=3 PPO_LR=1e-4 PPO_BATCH=2048 CLIP=0.2 ENT=0.01
  ANCHOR_W=1.0 KL_STOP=0.02
"""
import os, struct, sys, time
import numpy as np
import torch
import torch.nn.functional as F

ROOT = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), '..'))
sys.path.insert(0, f'{ROOT}/tools/nn')
from torch_bridge import load_mlp, save_mlp

torch.set_num_threads(int(os.environ.get('TORCH_THREADS', '16')))
torch.manual_seed(int(os.environ.get('SEED', '12345')))

BASE = int(os.environ.get('BASE_DIM', '326'))
D = int(os.environ.get('IN_DIM', '491'))
GATE_IDX = int(os.environ.get('GATE_IDX', str(BASE)))
NEW = D - BASE
INIT = sys.argv[1]
OUT = sys.argv[2]
GUIDE_FILES = [p for p in sys.argv[3].split(',') if p and p != '-']
NORMAL_FILE = sys.argv[4] if len(sys.argv) > 4 and sys.argv[4] != '-' else ''

EPOCHS = int(os.environ.get('EPOCHS', '12'))
LR = float(os.environ.get('LR', '1e-3'))
BATCH = int(os.environ.get('BATCH', '2048'))
WD = float(os.environ.get('WD', '1e-4'))
GUIDE_W = float(os.environ.get('GUIDE_W', '1.0'))
NORMAL_W = float(os.environ.get('NORMAL_W', '4.0'))
TRAJ = os.environ.get('TRAJ', '')
PPO_EPOCHS = int(os.environ.get('PPO_EPOCHS', '3'))
PPO_LR = float(os.environ.get('PPO_LR', '1e-4'))
PPO_BATCH = int(os.environ.get('PPO_BATCH', '2048'))
CLIP = float(os.environ.get('CLIP', '0.2'))
ENT = float(os.environ.get('ENT', '0.01'))
ANCHOR_W = float(os.environ.get('ANCHOR_W', '1.0'))
KL_STOP = float(os.environ.get('KL_STOP', '0.02'))


def load_bin(path, dim=D):
    raw = open(path, 'rb').read()
    n = struct.unpack('>i', raw[:4])[0]
    dt = np.dtype([('y', '>i4'), ('x', '>f8', (dim,))])
    rec = np.frombuffer(raw, dtype=dt, count=n, offset=4)
    assert len(raw) == 4 + n * (4 + 8 * dim), (path, len(raw), n)
    return torch.tensor(rec['x'].astype(np.float32)), torch.tensor(rec['y'].astype(np.int64))


def read_traj_gate(path, dim=D):
    """读取 MultiRlRollout 轨迹，只保留门控激活（x[GATE_IDX]>0.5）的决策步。"""
    xs, acts, rews = [], [], []
    with open(path, 'rb') as f:
        ntraj = struct.unpack('>i', f.read(4))[0]
        for _ in range(ntraj):
            nh = struct.unpack('>i', f.read(4))[0]
            for _ in range(nh):
                n = struct.unpack('>i', f.read(4))[0]
                hand = []
                for _ in range(n):
                    x = np.frombuffer(f.read(8 * dim), dtype='>f8')
                    a = struct.unpack('>i', f.read(4))[0]
                    if x[GATE_IDX] > 0.5:
                        hand.append((x.astype(np.float32), a))
                r = struct.unpack('>d', f.read(8))[0]
                for x, a in hand:
                    xs.append(x); acts.append(a); rews.append(r)
    if not xs:
        return (torch.zeros((0, dim), dtype=torch.float32),
                torch.zeros((0,), dtype=torch.long),
                torch.zeros((0,), dtype=torch.float32))
    return torch.tensor(np.stack(xs)), torch.tensor(acts, dtype=torch.long), torch.tensor(rews, dtype=torch.float32)


# ---- 加载基座/当前 adapter；冻结一切，只训练新增 165 行 ----
W1, b1, W2, b2, W3, b3 = [p.detach().clone() for p in load_mlp(INIT)]
if W1.shape[0] == BASE:
    W1 = torch.cat([W1, torch.zeros((NEW, W1.shape[1]))], dim=0)
assert W1.shape[0] == D, (INIT, W1.shape, D)
W1_frozen = W1[:BASE].detach().clone()
Wextra = W1[BASE:].detach().clone().requires_grad_(True)
for p in (b1, W2, b2, W3, b3):
    p.requires_grad_(False)


def logits(x):
    h1 = F.relu(x[:, :BASE] @ W1_frozen + x[:, BASE:] @ Wextra + b1)
    return F.relu(h1 @ W2 + b2) @ W3 + b3


def save_model(path):
    with torch.no_grad():
        W1out = torch.cat([W1_frozen, Wextra.detach()], dim=0)
        save_mlp(path, tuple(p.detach().cpu().numpy() for p in (W1out, b1, W2, b2, W3, b3)))


# ---- 加载启发式数据 ----
gx, gy = [], []
for f in GUIDE_FILES:
    a, b = load_bin(f)
    gx.append(a); gy.append(b)
gx = torch.cat(gx, 0) if gx else torch.zeros((0, D))
gy = torch.cat(gy, 0) if gy else torch.zeros((0,), dtype=torch.long)
if NORMAL_FILE:
    nx, ny = load_bin(NORMAL_FILE)
else:
    nx = torch.zeros((0, D)); ny = torch.zeros((0,), dtype=torch.long)
print(f'guide={len(gy)} normal={len(ny)} init={INIT} base={BASE} dim={D} gate={GATE_IDX}', flush=True)

# 90/10 split by stride
gv = (torch.arange(len(gy)) % 10) == 0
nv = (torch.arange(len(ny)) % 10) == 0
xtr = torch.cat([gx[~gv], nx[~nv]], 0)
ytr = torch.cat([gy[~gv], ny[~nv]], 0)
wtr = torch.cat([torch.full((int((~gv).sum()),), GUIDE_W), torch.full((int((~nv).sum()),), NORMAL_W)])
xva = torch.cat([gx[gv], nx[nv]], 0)
yva = torch.cat([gy[gv], ny[nv]], 0)
src = torch.cat([torch.zeros(int(gv.sum()), dtype=torch.long), torch.ones(int(nv.sum()), dtype=torch.long)])


def val_stats():
    with torch.no_grad():
        if len(xva) == 0:
            return (0.0, 0.0, 0.0, 0.0)
        pr = torch.cat([logits(xva[i:i + 8192]).argmax(1) for i in range(0, len(xva), 8192)])
        a = 100.0 * (pr == yva).float().mean().item()
        ap = 100.0 * (pr[src == 0] == yva[src == 0]).float().mean().item() if (src == 0).any() else 0.0
        an = 100.0 * (pr[src == 1] == yva[src == 1]).float().mean().item() if (src == 1).any() else 0.0
        nf = 100.0 * (pr[src == 1] == 0).float().mean().item() if (src == 1).any() else 0.0
        return a, ap, an, nf


opt = torch.optim.AdamW([Wextra], lr=LR, weight_decay=WD)
sched = torch.optim.lr_scheduler.CosineAnnealingLR(opt, T_max=max(1, EPOCHS))
print('init val', val_stats(), flush=True)
t0 = time.time()

# ---- 阶段 1：启发式教师 CE 预训练 ----
if EPOCHS > 0 and len(xtr) > 0:
    for ep in range(EPOCHS):
        perm = torch.randperm(len(xtr))
        for i in range(0, len(perm), BATCH):
            idb = perm[i:i + BATCH]
            z = logits(xtr[idb])
            loss = (F.cross_entropy(z, ytr[idb], reduction='none') * wtr[idb]).mean()
            opt.zero_grad(); loss.backward(); opt.step()
        sched.step()
        a, ap, an, nf = val_stats()
        print(f'teacher epoch {ep+1}/{EPOCHS} acc={a:.2f} guide_acc={ap:.2f} normal_acc={an:.2f} '
              f'normal_fold={nf:.2f} lr={opt.param_groups[0]["lr"]:.2e} {time.time()-t0:.1f}s', flush=True)
        save_model(f'{OUT}_ep{ep+1}.mlp')

# ---- 阶段 2：RL PPO 微调（可选 TRAJ） ----
if TRAJ and os.path.exists(TRAJ):
    tx, ta, tr = read_traj_gate(TRAJ)
    print(f'PPO gate steps={len(ta)}', flush=True)
    if len(ta) > 0:
        # critic：V(s) 回归每手回报
        class Critic(torch.nn.Module):
            def __init__(self):
                super().__init__()
                self.f1 = torch.nn.Linear(BASE + NEW, 128)
                self.f2 = torch.nn.Linear(128, 64)
                self.f3 = torch.nn.Linear(64, 1)
            def forward(self, x):
                h = F.relu(self.f1(x)); h = F.relu(self.f2(h))
                return self.f3(h).squeeze(-1)
        critic = Critic()
        copt = torch.optim.Adam(critic.parameters(), lr=1e-3)
        for _ in range(2):
            for idx in torch.randperm(len(tx)).split(4096):
                loss = F.mse_loss(critic(tx[idx]), tr[idx])
                copt.zero_grad(); loss.backward(); copt.step()
        with torch.no_grad():
            adv = tr - critic(tx)
        adv = (adv - adv.mean()) / (adv.std() + 1e-8)
        with torch.no_grad():
            LOGP_OLD = F.log_softmax(logits(tx), 1).gather(1, ta.unsqueeze(1)).squeeze(1)
        popt = torch.optim.AdamW([Wextra], lr=PPO_LR, weight_decay=0.0)
        # 教师锚定数据（避免 RL 漂移），每个 PPO 批次前随机采样一小批
        anchor_x = torch.cat([gx[~gv], nx[~nv]], 0) if len(xtr) > 0 else torch.zeros((0, D))
        anchor_y = torch.cat([gy[~gv], ny[~nv]], 0) if len(xtr) > 0 else torch.zeros((0,), dtype=torch.long)
        anchor_w = torch.cat([torch.full((int((~gv).sum()),), GUIDE_W),
                              torch.full((int((~nv).sum()),), NORMAL_W)]) if len(xtr) > 0 else torch.zeros((0,))
        for ep in range(PPO_EPOCHS):
            perm = torch.randperm(len(tx))
            for i in range(0, len(perm), PPO_BATCH):
                idx = perm[i:i + PPO_BATCH]
                x, a, ad, lo = tx[idx], ta[idx], adv[idx], LOGP_OLD[idx]
                logits_new = logits(x)
                logp = F.log_softmax(logits_new, 1).gather(1, a.unsqueeze(1)).squeeze(1)
                ratio = (logp - lo).exp()
                s1 = ratio * ad
                s2 = ratio.clamp(1 - CLIP, 1 + CLIP) * ad
                pi_loss = -torch.min(s1, s2).mean()
                ent = -(F.log_softmax(logits_new, 1).exp() * F.log_softmax(logits_new, 1)).sum(1).mean()
                loss = pi_loss - ENT * ent
                if ANCHOR_W > 0 and len(anchor_x) > 0:
                    # 每个 PPO batch 抽取同等数量的教师锚样本
                    ai = torch.randint(0, len(anchor_x), (min(BATCH, len(anchor_x)),))
                    loss = loss + ANCHOR_W * (F.cross_entropy(logits(anchor_x[ai]), anchor_y[ai], reduction='none') * anchor_w[ai]).mean()
                popt.zero_grad(); loss.backward()
                torch.nn.utils.clip_grad_norm_([Wextra], 5.0)
                popt.step()
            a, ap, an, nf = val_stats()
            print(f'ppo epoch {ep+1}/{PPO_EPOCHS} acc={a:.2f} guide_acc={ap:.2f} normal_acc={an:.2f} '
                  f'ent={ent.item():.3f} {time.time()-t0:.1f}s', flush=True)
            save_model(f'{OUT}_ppo_ep{ep+1}.mlp')
        save_model(f'{OUT}.mlp')
    else:
        save_model(f'{OUT}.mlp')
else:
    # 无轨迹模式最终产物
    if EPOCHS > 0 and len(xtr) > 0:
        import shutil
        shutil.copyfile(f'{OUT}_ep{EPOCHS}.mlp', f'{OUT}.mlp')
    else:
        save_model(f'{OUT}.mlp')
print('done', flush=True)
