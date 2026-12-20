#!/usr/bin/env python3
"""桌型门控融合训练：把 2 人桌 / 3 人桌 / 4~9 人桌三套专项权重蒸馏进一个 161 维 MLP。

输入特征 = 153 维基础特征 + 8 维「本桌总座位数 2~9」one-hot（dim 153~160，
见 tools/nn/src/nn/Features.java 的 GATED_D=161 与端上 NnFeatures.GATED_D）。
网络结构 161 -> H1 -> H2 -> 20，默认 H1=512, H2=256。

教师数据（由 nn.MultiRlRollout 生成，格式与 RlRollout 相同，每个决策点 153 维）：
  - hu_teacher.dat : 2 人桌教师 tools/nn/models/ppo_v5_hu.mlp vs HARD
  - t3_teacher.dat : 3 人桌教师 tools/nn/models/ppo_v6_3max.mlp vs HARD（late=0.5 含 3/2 死座）
  - general.dat    : 4~9 人桌教师 tools/nn/models/ppo_v6.mlp vs HARD（late=0.5 含缩桌）
训练时按桌型 2..9 拆成 8 个组、等权采样；每组损失 = 教师 logits 蒸馏 (TEMP) +
教师 argmax 硬标签交叉熵 (HARD_W)。初始化自 ppo_v6：复制到更大的 H1/H2 对应位置，
其余新增行/列/单元全部置零，因此初始函数与 ppo_v6 完全一致（4~9 人桌不退化起点）。

用法:
  train_fuse.py <hu_teacher.dat> <t3_teacher.dat> <general.dat> <out_prefix> [init.mlp]

环境变量（默认值即仓库 ppo_v7.mlp 的生成配置）:
  HIDDEN=512,256  EPOCHS=40  LR=0.0003  STEPS=400  GROUP_BATCH=512
  TEMP=1.5  HARD_W=0.5  VAL_FRAC=0.1  WEIGHT_DECAY=1e-5  SEED=12345
  TORCH_THREADS=16  OUT_SUFFIX=_ep{N}.mlp（每个 epoch 保存）
"""
import os, struct, sys, time
import torch
import torch.nn.functional as F

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from torch_bridge import load_mlp, save_mlp, D

torch.set_num_threads(int(os.environ.get('TORCH_THREADS', '16')))
torch.manual_seed(int(os.environ.get('SEED', '12345')))

if len(sys.argv) < 5:
    raise SystemExit(__doc__)
HU_DATA, T3_DATA, GENERAL_DATA, OUT_PREFIX = sys.argv[1:5]
ROOT = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', '..'))
INIT = sys.argv[5] if len(sys.argv) > 5 else os.environ.get(
    'INIT', os.path.join(ROOT, 'tools/nn/models/ppo_v6.mlp'))

HIDDEN = [int(x) for x in os.environ.get('HIDDEN', '512,256').split(',')]
H1, H2 = HIDDEN[0], HIDDEN[1]
EPOCHS = int(os.environ.get('EPOCHS', '40'))
LR = float(os.environ.get('LR', '0.0003'))
STEPS = int(os.environ.get('STEPS', '400'))
GROUP_BATCH = int(os.environ.get('GROUP_BATCH', '512'))
TEMP = float(os.environ.get('TEMP', '1.5'))
HARD_W = float(os.environ.get('HARD_W', '0.5'))
VAL_FRAC = float(os.environ.get('VAL_FRAC', '0.1'))
WEIGHT_DECAY = float(os.environ.get('WEIGHT_DECAY', '1e-5'))


def read_traj(path):
    """读 MultiRlRollout 轨迹，返回每个种子的 (x[153], action)。"""
    out = []
    with open(path, 'rb') as f:
        ntraj = struct.unpack('>i', f.read(4))[0]
        for _ in range(ntraj):
            xs = []; acts = []
            nh = struct.unpack('>i', f.read(4))[0]
            for _ in range(nh):
                n = struct.unpack('>i', f.read(4))[0]
                for _ in range(n):
                    xs.append(struct.unpack(f'>{D}d', f.read(8 * D)))
                    acts.append(struct.unpack('>i', f.read(4))[0])
                f.read(8)
            if xs:
                out.append((torch.tensor(xs, dtype=torch.float32),
                            torch.tensor(acts, dtype=torch.long)))
    return out


def fwd(net, x):
    return F.relu(F.relu(x @ net[0] + net[1]) @ net[2] + net[3]) @ net[4] + net[5]


print(f'loading datasets (HIDDEN={H1},{H2})...', flush=True)
raw = {}
raw['2'] = read_traj(HU_DATA)
raw['3'] = read_traj(T3_DATA)
segments = read_traj(GENERAL_DATA)
for t in range(4, 10):
    raw[str(t)] = []
for seg in segments:
    x, a = seg
    ts = torch.round(x[:, 8] * 5 + 1).long()
    for t in range(4, 10):
        m = ts == t
        if m.any():
            raw[str(t)].append((x[m], a[m]))

# 教师 logits 只需在训练/验证开始时算一次；按轨迹留出验证集（与训练轨迹不相交）。
teachers = {}
for name in sorted(raw.keys(), key=int):
    path = {
        '2': os.path.join(ROOT, 'tools/nn/models/ppo_v5_hu.mlp'),
        '3': os.path.join(ROOT, 'tools/nn/models/ppo_v6_3max.mlp'),
    }.get(name, os.path.join(ROOT, 'tools/nn/models/ppo_v6.mlp'))
    teachers[name] = load_mlp(path)


def teacher_logits(name, x):
    out = []
    with torch.no_grad():
        for i in range(0, len(x), 16384):
            out.append(fwd(teachers[name], x[i:i + 16384]))
    return torch.cat(out, 0)


groups = {}
for name in sorted(raw.keys(), key=int):
    segs = raw[name]
    n = len(segs)
    nval = max(1, int(n * VAL_FRAC)) if n > 1 and VAL_FRAC > 0 else 0
    vset = set(range(0, n, max(1, n // nval))[:nval]) if nval else set()
    tr = [s for i, s in enumerate(segs) if i not in vset]
    va = [s for i, s in enumerate(segs) if i in vset]
    xtr = torch.cat([s[0] for s in tr], 0) if tr else None
    atr = torch.cat([s[1] for s in tr], 0) if tr else None
    xva = torch.cat([s[0] for s in va], 0) if va else None
    ava = torch.cat([s[1] for s in va], 0) if va else None
    if xtr is None:
        continue
    ltr = teacher_logits(name, xtr)
    lva = teacher_logits(name, xva) if xva is not None else None
    gate_tr = F.one_hot(torch.full((len(xtr),), int(name) - 2, dtype=torch.long), 8).float()
    gate_va = None if xva is None else F.one_hot(torch.full((len(xva),), int(name) - 2, dtype=torch.long), 8).float()
    groups[name] = dict(xtr=torch.cat([xtr, gate_tr], 1), atr=atr, ltr=ltr,
                        xva=None if xva is None else torch.cat([xva, gate_va], 1),
                        ava=ava, lva=lva)
    print(f'group {name}: train={len(xtr)} val={0 if xva is None else len(xva)}', flush=True)

# 从 ppo_v6 扩展初始化：左上角复制，其余新增输入行/隐藏单元/列全部置零。
src = load_mlp(INIT)
for p in src:
    p.requires_grad_(False)
W1 = torch.zeros(161, H1); W1[:D, :src[0].shape[1]] = src[0]
b1 = torch.zeros(H1); b1[:src[1].shape[0]] = src[1]
W2 = torch.zeros(H1, H2); W2[:src[2].shape[0], :src[2].shape[1]] = src[2]
b2 = torch.zeros(H2); b2[:src[3].shape[0]] = src[3]
W3 = torch.zeros(H2, 20); W3[:src[4].shape[0], :] = src[4]
b3 = src[5].clone()
net = [t.clone().requires_grad_(True) for t in (W1, b1, W2, b2, W3, b3)]


def student(x):
    return fwd(net, x)


def val_agree():
    res = {}
    with torch.no_grad():
        for name, g in groups.items():
            if g['xva'] is None:
                continue
            pred = []
            for i in range(0, len(g['xva']), 16384):
                pred.append(student(g['xva'][i:i + 16384]).argmax(1))
            pred = torch.cat(pred)
            res[name] = 100.0 * (pred == g['ava']).float().mean().item()
    return res


print('init val:', val_agree(), flush=True)
opt = torch.optim.AdamW(net, lr=LR, weight_decay=WEIGHT_DECAY)
sched = torch.optim.lr_scheduler.CosineAnnealingLR(opt, T_max=max(1, EPOCHS))
names = sorted(groups.keys(), key=int)
t0 = time.time()
for ep in range(EPOCHS):
    ptrs = {n: 0 for n in names}
    perms = {n: torch.randperm(len(groups[n]['xtr'])) for n in names}
    tot = 0.0
    for st in range(STEPS):
        loss = 0.0
        for name in names:
            g = groups[name]
            p = ptrs[name]
            idx = perms[name][p:p + GROUP_BATCH]
            if len(idx) == 0:
                perms[name] = torch.randperm(len(g['xtr']))
                idx = perms[name][:GROUP_BATCH]
                p = 0
            ptrs[name] = p + GROUP_BATCH
            xb = g['xtr'][idx]
            z = student(xb)
            tl = g['ltr'][idx]
            tp = F.softmax(tl / TEMP, 1)
            logp = F.log_softmax(z / TEMP, 1)
            soft = -(tp * logp).sum(1).mean() * (TEMP * TEMP)
            hard = F.cross_entropy(z, g['atr'][idx])
            loss = loss + (soft * (1.0 - HARD_W) + hard * HARD_W) / len(names)
        opt.zero_grad()
        loss.backward()
        torch.nn.utils.clip_grad_norm_(net, 5.0)
        opt.step()
        tot += loss.item()
    sched.step()
    va = val_agree()
    mean = sum(va.values()) / max(1, len(va))
    print(f'epoch {ep+1} loss={tot/STEPS:.4f} mean={mean:.2f} val={va} '
          f'lr={opt.param_groups[0]["lr"]:.2e} {time.time()-t0:.1f}s', flush=True)
    save_mlp(f'{OUT_PREFIX}_ep{ep+1}.mlp', tuple(p.detach().cpu().numpy() for p in net))
print('done', flush=True)
