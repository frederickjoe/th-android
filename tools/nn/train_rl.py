#!/usr/bin/env python3
"""RL 策略梯度更新：读 Java rollout 轨迹（段平均回报），PyTorch 批量更新，导出 Java 可读权重。

回报粒度：每个轨迹段（一组种子 × hands 手）一个平均 bb 回报，
段内所有 (state, action) 共享；全局减均值做基线。梯度裁剪防单批极端回报打崩策略。
"""
import sys, struct, time, torch
import torch.nn.functional as F
from torch_bridge import D, load_mlp, save_mlp

torch.set_num_threads(24)
MODEL = sys.argv[1]
TRAJ = sys.argv[2]
OUT = sys.argv[3]
LR = float(sys.argv[4]) if len(sys.argv) > 4 else 0.0002
EPOCHS = int(sys.argv[5]) if len(sys.argv) > 5 else 1
# L2 锚定初始权重：信任域，防 REINFORCE 崩坏；6 参 = anchor 强度
W_ANCHOR = [w.detach().clone() for w in load_mlp(MODEL)]
ANCHOR = float(sys.argv[6]) if len(sys.argv) > 6 else 0.05

W1,b1,W2,b2,W3,b3 = [p.detach().clone().requires_grad_(True) for p in load_mlp(MODEL)]
params = [W1,b1,W2,b2,W3,b3]
opt = torch.optim.Adam(params, lr=LR, weight_decay=1e-5)

states, actions, rewards = [], [], []
with open(TRAJ, 'rb') as f:
    ntraj = struct.unpack('>i', f.read(4))[0]
    for _ in range(ntraj):
        n = struct.unpack('>i', f.read(4))[0]
        for _ in range(n):
            x = struct.unpack(f'>{D}d', f.read(8*D))
            a = struct.unpack('>i', f.read(4))[0]
            states.append(x); actions.append(a)
        rew = struct.unpack('>d', f.read(8))[0]
        rewards.extend([rew]*n)  # 段内所有决策共享该段收益

X = torch.tensor(states, dtype=torch.float32)
A = torch.tensor(actions, dtype=torch.long)
R = torch.tensor(rewards, dtype=torch.float32)
# 中位数基线：段回报右偏（少数爆赢拉高均值），中位数更稳
adv = R - R.median()
adv = adv.clamp(-30.0, 30.0)
print(f'RL batch: steps={len(A)} adv_std={adv.std():.3f} r_mean={R.mean():.3f} r_median={R.median():.3f}', flush=True)

t0 = time.time()
for ep in range(EPOCHS):
    for chunk in torch.randperm(len(A)).split(4096):
        x, a, r = X[chunk], A[chunk], adv[chunk]
        h = F.relu(x@W1+b1); h = F.relu(h@W2+b2)
        logits = h@W3+b3
        logp = F.log_softmax(logits, 1).gather(1, a.unsqueeze(1)).squeeze(1)
        loss = -(logp * r).mean()
        if ANCHOR > 0:
            anchor = sum(((pp - w0) ** 2).sum() for pp, w0 in zip(params, W_ANCHOR))
            loss = loss + ANCHOR * anchor
        opt.zero_grad(); loss.backward()
        torch.nn.utils.clip_grad_norm_(params, 5.0)
        opt.step()

save_mlp(OUT, tuple(p.detach().numpy() for p in params))
print(f'updated -> {OUT} ({time.time()-t0:.2f}s)', flush=True)
