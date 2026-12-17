#!/usr/bin/env python3
"""Java <-> PyTorch 权重/数据桥接：格式与 nn.Mlp / nn.BcCollector 完全一致。"""
import struct
import numpy as np
import torch

D = 122
N_ACTIONS = 20


def load_bc(path):
    """读 nn.BcCollector.save 的二进制：int(count) + [int(y) + 64*double(x)]*count"""
    X, Y = [], []
    with open(path, 'rb') as f:
        n = struct.unpack('>i', f.read(4))[0]  # Java DataOutputStream 是大端
        for _ in range(n):
            y = struct.unpack('>i', f.read(4))[0]
            x = struct.unpack(f'>{D}d', f.read(8 * D))
            X.append(x); Y.append(y)
    return torch.tensor(X, dtype=torch.float32), torch.tensor(Y, dtype=torch.long)


def save_mlp(path, net):
    """写 nn.Mlp.deserialize 能读的格式：4*int + 全部 double（层顺序 W1,b1,W2,b2,W3,b3）"""
    W1, b1, W2, b2, W3, b3 = net
    # PyTorch 训练用 (in,h1)/(h1,h2)/(h2,out)；Java Mlp 存储按行主序 (h1,in)/(h2,h1)/(out,h2)
    # 因为前向都是 x @ W，必须把权重转置后导出，Java 端才能给出同样的 logits。
    in_d, h1, h2, out_d = W1.shape[0], W1.shape[1], W2.shape[1], W3.shape[1]
    dims = [in_d, h1, h2, out_d]
    arrays = [W1.T, b1, W2.T, b2, W3.T, b3]
    with open(path, 'wb') as f:
        f.write(struct.pack('>4i', *dims))  # 与 Java Mlp.serialize 一致：大端
        for arr in arrays:
            f.write(struct.pack(f'>{arr.size}d', *arr.astype(np.float64).ravel()))


def load_mlp(path):
    """读 nn.Mlp 权重，返回 (W1,b1,W2,b2,W3,b3) 的 torch 张量 tuple。"""
    with open(path, 'rb') as f:
        dims = struct.unpack('>4i', f.read(16))
        in_d, h1, h2, out_d = dims
        shapes = [(h1, in_d), (h1,), (h2, h1), (h2,), (out_d, h2), (out_d,)]
        out = []
        for shp in shapes:
            n = int(np.prod(shp))
            vals = struct.unpack(f'>{n}d', f.read(8 * n))
            out.append(torch.tensor(vals, dtype=torch.float32).reshape(shp))
        # Java 存的 W 是 (out,in) 行主序；PyTorch x@W 需要 (in,out)
        W1, b1, W2, b2, W3, b3 = out
        return (W1.T, b1, W2.T, b2, W3.T, b3)


def to_tensor_net(t):
    """torch nn.Module -> numpy 权重 tuple（顺序 W1,b1,W2,b2,W3,b3）。"""
    W1, b1, W2, b2, W3, b3 = t
    return tuple(x.detach().cpu().numpy() for x in (W1, b1, W2, b2, W3, b3))
