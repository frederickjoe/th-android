#!/usr/bin/env python3
"""监督微调（SFT）：拟合 BC / DAgger 采集的专家动作分布（153 -> 256 -> 128 -> 20）。

与 train_bc.py 的区别：支持从已有 MLP 权重初始化（scratch 则随机初始化）、
支持逗号分隔合并多份数据、余弦退火 lr，权重布局与 nn.Mlp 完全一致。

单挑专项权重 ppo_v5_hu.mlp 的生成方式（仓库根目录）：
  java ... nn.BcCollector 128 800 16 tools/nn/build/hu_bc.dat 2 987654321
  .venv/bin/python tools/nn/train_sft.py tools/nn/build/hu_bc.dat tools/nn/build/ppo_v5_hu.mlp 15 0.0003 \\
      app/src/main/assets/nn/ppo_v5.mlp 8192

用法: train_sft.py <data[,data2...]> <out.mlp> [epochs] [lr] [init.mlp|scratch] [batch]
"""
import os, struct, sys, time
import torch
import torch.nn.functional as F

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from torch_bridge import D, load_bc, load_mlp, save_mlp

torch.set_num_threads(int(os.environ.get("TORCH_THREADS", "16")))

DATA = sys.argv[1]
OUT = sys.argv[2]
EPOCHS = int(sys.argv[3]) if len(sys.argv) > 3 else 15
LR = float(sys.argv[4]) if len(sys.argv) > 4 else 0.0003
INIT = sys.argv[5] if len(sys.argv) > 5 else "scratch"
BATCH = int(sys.argv[6]) if len(sys.argv) > 6 else 8192

Xs, Ys = [], []
for path in DATA.split(','):
    x, y = load_bc(path)
    Xs.append(x)
    Ys.append(y)
X, Y = torch.cat(Xs), torch.cat(Ys)
print(f'samples={len(Y)} dist={torch.bincount(Y, minlength=20).tolist()}', flush=True)

if INIT != "scratch":
    W1, b1, W2, b2, W3, b3 = load_mlp(INIT)
    W1, b1, W2, b2, W3, b3 = [t.detach().clone() for t in (W1, b1, W2, b2, W3, b3)]
else:
    torch.manual_seed(777)
    W1 = torch.randn(D, 256) * (2.0 / D) ** 0.5
    b1 = torch.zeros(256)
    W2 = torch.randn(256, 128) * (2.0 / 256) ** 0.5
    b2 = torch.zeros(128)
    W3 = torch.randn(128, 20) * (2.0 / 128) ** 0.5
    b3 = torch.zeros(20)
params = [p.requires_grad_(True) for p in (W1, b1, W2, b2, W3, b3)]
opt = torch.optim.Adam(params, lr=LR, weight_decay=1e-5)
sched = torch.optim.lr_scheduler.CosineAnnealingLR(opt, T_max=EPOCHS)
gen = torch.Generator().manual_seed(12345)
t0 = time.time()
for ep in range(EPOCHS):
    perm = torch.randperm(len(Y), generator=gen)
    total_loss, correct = 0.0, 0
    for chunk in perm.split(BATCH):
        x, y = X[chunk], Y[chunk]
        h1 = F.relu(x @ W1 + b1)
        h2 = F.relu(h1 @ W2 + b2)
        logits = h2 @ W3 + b3
        loss = F.cross_entropy(logits, y)
        opt.zero_grad()
        loss.backward()
        opt.step()
        total_loss += loss.item() * len(y)
        correct += (logits.argmax(1) == y).sum().item()
    sched.step()
    if ep % 5 == 0 or ep == EPOCHS - 1:
        print(f'epoch {ep:3d} loss={total_loss/len(Y):.4f} acc={correct/len(Y):.3f} '
              f'lr={opt.param_groups[0]["lr"]:.5f} {time.time()-t0:.1f}s', flush=True)

with torch.no_grad():
    save_mlp(OUT, tuple(p.detach().numpy() for p in params))
print(f'saved {OUT}', flush=True)
