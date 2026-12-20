#!/usr/bin/env python3
"""抓鸡门控适配器（ppo_v8）训练：冻结 ppo_v7 全部旧权重，只训练 326 维新输入中的 165 个门控适配行。

326 维输入 = 161 基础特征（153 + 8 桌型 one-hot）
  + 1 维场景指示（小注首次下注且末次下注者 probeRate>=0.6）
  + 161 维场景内基础特征复制
  + 3 维末次下注者统计（probeRate / pfr / aggression）。
场景不激活时适配行输入全 0，网络输出与 ppo_v7 逐位一致。

训练数据（均由 tools/nn 采集器生成，二进制格式: int count + [int label + 326 double x]）：
  - 偷鸡者数据: nn.ProbeCollector（HARD 规则教师动作标签，抓鸡防守）
  - 常规数据:   nn.GateNormalCollector（ppo_v7 自身动作标签，保持常规强度）

用法: train_probe_gate.py <init_ppo_v7.mlp> <out_prefix> <probe_files逗号分隔> <normal.dat>
环境变量: EPOCHS=15 LR=0.001 BATCH=2048 WD=1e-4 NORMAL_W=4 SEED=12345 TORCH_THREADS=16
"""
import os, struct, sys, time
import numpy as np, torch
import torch.nn.functional as F
ROOT=os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)),'..','..'))
sys.path.insert(0,f'{ROOT}/tools/nn')
from torch_bridge import load_mlp, save_mlp
torch.set_num_threads(int(os.environ.get('TORCH_THREADS','16'))); torch.manual_seed(int(os.environ.get('SEED','12345')))
INIT=sys.argv[1]; OUT=sys.argv[2]; PROBE_FILES=sys.argv[3].split(','); NORMAL_FILE=sys.argv[4]
EPOCHS=int(os.environ.get('EPOCHS','15')); LR=float(os.environ.get('LR','1e-3')); BATCH=int(os.environ.get('BATCH','2048'))
WD=float(os.environ.get('WD','1e-4')); NORMAL_W=float(os.environ.get('NORMAL_W','1.0'))
D=326
def load_bin(path):
    raw=open(path,'rb').read(); n=struct.unpack('>i',raw[:4])[0]
    rec=np.frombuffer(raw,dtype=np.dtype([('y','>i4'),('x','>f8',(D,))]),count=n,offset=4)
    assert len(raw)==4+n*(4+8*D),(path,len(raw),n)
    return torch.tensor(rec['x'].astype(np.float32)), torch.tensor(rec['y'].astype(np.int64))
base=load_mlp(INIT)
W1,b1,W2,b2,W3,b3=[p.detach().clone() for p in base]
for p in (W1,b1,W2,b2,W3,b3): p.requires_grad_(False)
px=[]; py=[]
for f in PROBE_FILES:
    x,y=load_bin(f.strip()); px.append(x); py.append(y)
px=torch.cat(px,0); py=torch.cat(py,0)
nx,ny=load_bin(NORMAL_FILE)
print(f'probe={len(py)} normal={len(nx)}',flush=True)
# split each source 90/10 deterministically by stride
pv=(torch.arange(len(py))%10)==0
nv=(torch.arange(len(nx))%10)==0
xtr=torch.cat([px[~pv],nx[~nv]],0); ytr=torch.cat([py[~pv],ny[~nv]],0)
wtr=torch.cat([torch.ones(int((~pv).sum())),torch.full((int((~nv).sum()),),NORMAL_W)])
xva=torch.cat([px[pv],nx[nv]],0); yva=torch.cat([py[pv],ny[nv]],0)
src=torch.cat([torch.zeros(int(pv.sum()),dtype=torch.long),torch.ones(int(nv.sum()),dtype=torch.long)])
Wextra=torch.zeros(D-161,512,requires_grad=True)
def logits(x):
    h1=F.relu(x[:,:161]@W1 + x[:,161:]@Wextra + b1)
    return F.relu(h1@W2+b2)@W3+b3
def val_stats():
    with torch.no_grad():
        pr=torch.cat([logits(xva[i:i+8192]).argmax(1) for i in range(0,len(xva),8192)])
        a=100*(pr==yva).float().mean().item()
        ap=100*(pr[src==0]==yva[src==0]).float().mean().item()
        an=100*(pr[src==1]==yva[src==1]).float().mean().item()
        nf=100*(pr[src==1]==0).float().mean().item()
        return a,ap,an,nf
opt=torch.optim.AdamW([Wextra],lr=LR,weight_decay=WD)
sched=torch.optim.lr_scheduler.CosineAnnealingLR(opt,T_max=EPOCHS)
print('init',val_stats(),flush=True); t0=time.time()
for ep in range(EPOCHS):
    perm=torch.randperm(len(xtr))
    for i in range(0,len(perm),BATCH):
        idb=perm[i:i+BATCH]
        z=logits(xtr[idb]); loss=(F.cross_entropy(z,ytr[idb],reduction='none')*wtr[idb]).mean()
        opt.zero_grad(); loss.backward(); opt.step()
    sched.step(); a,ap,an,nf=val_stats()
    print(f'epoch {ep+1} acc={a:.1f} probe_acc={ap:.1f} normal_acc={an:.1f} normal_fold={nf:.1f} lr={opt.param_groups[0]["lr"]:.2e} {time.time()-t0:.1f}s',flush=True)
    W1ext=torch.cat([W1,Wextra.detach().cpu()],0)
    save_mlp(f'{OUT}_ep{ep+1}.mlp',tuple(p.cpu().numpy() for p in (W1ext,b1,W2,b2,W3,b3)))
print('done',flush=True)
