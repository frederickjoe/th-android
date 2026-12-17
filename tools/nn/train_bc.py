#!/usr/bin/env python3
"""BC 训练（PyTorch CPU 批处理）：拟合 HARD 的动作分布，导出 Java 可读权重。"""
import sys, time, torch
import torch.nn.functional as F
from torch_bridge import D, load_bc, save_mlp

torch.set_num_threads(24)

DATA = sys.argv[1] if len(sys.argv) > 1 else 'tools/nn/build/bc.dat'
OUT = sys.argv[2] if len(sys.argv) > 2 else 'tools/nn/build/bc.mlp'
EPOCHS = int(sys.argv[3]) if len(sys.argv) > 3 else 80
LR = float(sys.argv[4]) if len(sys.argv) > 4 else 0.002
H1 = int(sys.argv[5]) if len(sys.argv) > 5 else 128
H2 = int(sys.argv[6]) if len(sys.argv) > 6 else 64

X, Y = load_bc(DATA)
N_OUT = int(sys.argv[7]) if len(sys.argv) > 7 else 5
print(f'samples={len(Y)}  dist={torch.bincount(Y, minlength=N_OUT).tolist()}', flush=True)

torch.manual_seed(777)
W1 = torch.randn(D, H1) * (2.0 / 64) ** 0.5; W1.requires_grad_(True)
b1 = torch.zeros(H1, requires_grad=True)
W2 = torch.randn(H1, H2) * (2.0 / H1) ** 0.5; W2.requires_grad_(True)
b2 = torch.zeros(H2, requires_grad=True)
W3 = torch.randn(H2, N_OUT) * (2.0 / H2) ** 0.5; W3.requires_grad_(True)
b3 = torch.zeros(N_OUT, requires_grad=True)
params = [W1, b1, W2, b2, W3, b3]
opt = torch.optim.Adam(params, lr=LR, weight_decay=1e-5)

gen = torch.Generator().manual_seed(12345)
t0 = time.time()
for ep in range(EPOCHS):
    perm = torch.randperm(len(Y), generator=gen)
    total_loss, correct = 0.0, 0
    for chunk in perm.split(2048):
        x, y = X[chunk], Y[chunk]
        h1 = F.relu(x @ W1 + b1)
        h2 = F.relu(h1 @ W2 + b2)
        logits = h2 @ W3 + b3
        loss = F.cross_entropy(logits, y)
        opt.zero_grad(); loss.backward(); opt.step()
        total_loss += loss.item() * len(y)
        correct += (logits.argmax(1) == y).sum().item()
    if ep % 10 == 0 or ep == EPOCHS - 1:
        print(f'epoch {ep:3d} loss={total_loss/len(Y):.4f} acc={correct/len(Y):.3f} '
              f'{time.time()-t0:.1f}s', flush=True)

with torch.no_grad():
    save_mlp(OUT, tuple(p.detach().numpy() for p in params))
print(f'saved {OUT}', flush=True)
