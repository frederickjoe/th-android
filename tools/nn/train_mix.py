#!/usr/bin/env python3
"""混合教师 SFT / 策略蒸馏。

用途：从已有 MLP 初始化，在「回放状态」上蒸馏教师策略（KL/软标签），
同时用 HARD 专家标签修正特定分布（默认 3 人满员桌，ppo_v5 的明显 OOD 短板）。

数据：
  - distill：MultiRlRollout 产生的轨迹（explore=0，动作即教师 argmax），
    可传逗号分隔多个文件；训练时用教师 softmax 作为软标签。
  - hard：MultiBcCollector 的 BC 数据（int(y)+153*double），硬标签交叉熵。

用法：
  train_mix.py <init.mlp> <teacher.mlp> <distill1[,distill2...]> <hard.dat> <out_prefix> \
      [epochs] [lr] [batch] [hard_weight] [temp] [seed]

每个 epoch 输出 <out_prefix>_ep{N}.mlp，便于逐轮评估。
"""
import os, struct, sys, time
import torch
import torch.nn.functional as F

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from torch_bridge import D, load_bc, load_mlp, save_mlp

torch.set_num_threads(int(os.environ.get("TORCH_THREADS", "16")))
torch.manual_seed(int(os.environ.get("SEED", "12345")))

INIT = sys.argv[1]
TEACHER = sys.argv[2]
DISTILL = sys.argv[3]
HARD = sys.argv[4]
OUT_PREFIX = sys.argv[5]
EPOCHS = int(sys.argv[6]) if len(sys.argv) > 6 else 3
LR = float(sys.argv[7]) if len(sys.argv) > 7 else 5e-5
BATCH = int(sys.argv[8]) if len(sys.argv) > 8 else 4096
HARD_WEIGHT = float(sys.argv[9]) if len(sys.argv) > 9 else 0.5
TEMP = float(sys.argv[10]) if len(sys.argv) > 10 else 1.0


def read_traj(path):
    """读取 RlRollout/MultiRlRollout 轨迹：只保留 (state, action)。"""
    xs, acts = [], []
    with open(path, "rb") as f:
        ntraj = struct.unpack(">i", f.read(4))[0]
        for _ in range(ntraj):
            nh = struct.unpack(">i", f.read(4))[0]
            for _ in range(nh):
                n = struct.unpack(">i", f.read(4))[0]
                for _ in range(n):
                    xs.append(struct.unpack(f">{D}d", f.read(8 * D)))
                    acts.append(struct.unpack(">i", f.read(4))[0])
                f.read(8)  # reward
    return torch.tensor(xs, dtype=torch.float32), torch.tensor(acts, dtype=torch.long)


def load_net(path):
    W1, b1, W2, b2, W3, b3 = load_mlp(path)
    return [t.detach().clone().requires_grad_(True) for t in (W1, b1, W2, b2, W3, b3)]


def forward(params, x):
    W1, b1, W2, b2, W3, b3 = params
    h1 = F.relu(x @ W1 + b1)
    h2 = F.relu(h1 @ W2 + b2)
    return h2 @ W3 + b3


def save(params, path):
    with torch.no_grad():
        save_mlp(path, tuple(p.detach().cpu().numpy() for p in params))


Xds, Ads = [], []
for p in DISTILL.split(","):
    x, a = read_traj(p)
    Xds.append(x); Ads.append(a)
XD = torch.cat(Xds); AD = torch.cat(Ads)
XH, YH = load_bc(HARD)
print(f"distill={len(XD)} hard={len(XH)}", flush=True)

student = load_net(INIT)
teacher = [t.detach() for t in load_mlp(TEACHER)]
FREEZE_HIDDEN = os.environ.get("TRAIN_LAST_ONLY") == "1"
FREEZE_FIRST = os.environ.get("TRAIN_FREEZE_FIRST") == "1"
if FREEZE_HIDDEN:
    for t in student[:4]:
        t.requires_grad_(False)
elif FREEZE_FIRST:
    for t in student[:2]:
        t.requires_grad_(False)
trainable = [t for t in student if t.requires_grad]
print(f"trainable params={sum(t.numel() for t in trainable)} freeze_hidden={FREEZE_HIDDEN} freeze_first={FREEZE_FIRST}", flush=True)
opt = torch.optim.Adam(trainable, lr=LR, weight_decay=1e-5)
sched = torch.optim.lr_scheduler.CosineAnnealingLR(opt, T_max=EPOCHS)
gen = torch.Generator().manual_seed(20261220)

with torch.no_grad():
    tl = forward(teacher, XD[:4096])
    tp = F.softmax(tl / TEMP, dim=1)
    sl = forward(student, XD[:4096])
    sp = F.softmax(sl / TEMP, dim=1)
    print(f"init distill top1={100*(sl.argmax(1)==tl.argmax(1)).float().mean():.2f}% "
          f"KL={(tp*(tp.log()-sp.log())).sum(1).mean():.4f}", flush=True)

t0 = time.time()
for ep in range(EPOCHS):
    perm_d = torch.randperm(len(XD), generator=gen)
    perm_h = torch.randperm(len(XH), generator=gen)
    steps = max(len(perm_d), len(perm_h)) // BATCH
    if steps == 0:
        steps = 1
    tot_soft = tot_hard = 0.0
    seen = 0
    for st in range(steps):
        idx_d = perm_d[(st * BATCH) % len(perm_d):(st * BATCH) % len(perm_d) + BATCH]
        idx_h = perm_h[(st * BATCH) % len(perm_h):(st * BATCH) % len(perm_h) + BATCH]
        xd = XD[idx_d]
        xh = XH[idx_h]
        yh = YH[idx_h]
        with torch.no_grad():
            tlog = forward(teacher, xd)
            tprob = F.softmax(tlog / TEMP, dim=1)
        slog = forward(student, xd)
        logp = F.log_softmax(slog / TEMP, dim=1)
        soft = -(tprob * logp).sum(1).mean() * (TEMP * TEMP)
        hl = F.cross_entropy(forward(student, xh), yh)
        loss = (1.0 - HARD_WEIGHT) * soft + HARD_WEIGHT * hl
        opt.zero_grad(); loss.backward()
        torch.nn.utils.clip_grad_norm_(trainable, 5.0)
        opt.step()
        tot_soft += soft.item(); tot_hard += hl.item(); seen += 1
    sched.step()
    out = f"{OUT_PREFIX}_ep{ep+1}.mlp"
    save(student, out)
    with torch.no_grad():
        tl = forward(teacher, XD[:8192]); sl = forward(student, XD[:8192])
        agree = 100 * (sl.argmax(1) == tl.argmax(1)).float().mean()
        kl = (F.softmax(tl / TEMP, 1) * (F.log_softmax(tl / TEMP, 1) - F.log_softmax(sl / TEMP, 1))).sum(1).mean()
    print(f"epoch {ep+1}/{EPOCHS} soft={tot_soft/seen:.4f} hard={tot_hard/seen:.4f} "
          f"agree={agree:.2f}% kl={kl:.4f} lr={opt.param_groups[0]['lr']:.6f} "
          f"{time.time()-t0:.1f}s -> {out}", flush=True)
