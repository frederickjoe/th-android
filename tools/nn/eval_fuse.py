#!/usr/bin/env python3
"""配对评估：桌型门控融合权重 vs 各桌型教师（2 人 ppo_v5_hu、3 人 ppo_v6_3max、4~9 人 ppo_v6）。

用法:
  tools/nn/eval_fuse.py <fused.mlp> [seeds=64] [hands=200] [seed_offset=19000000000]
      [opp=HARD] [configs=2x2,3x3,...]

环境变量:
  WITH_V5=1  额外报告 ppo_v5（线上旧高手权重）在同种子上的结果
  NN_CP=...  覆盖自动构造的训练/评估 classpath（默认使用 app/build 产物 + Gradle 缓存里的 kotlin-stdlib）
"""
import concurrent.futures
import glob
import math
import os
import re
import subprocess
import sys

ROOT = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', '..'))
JAVA = os.path.join(os.environ['JAVA_HOME'], 'bin', 'java') if os.environ.get('JAVA_HOME') else 'java'
HU = f'{ROOT}/tools/nn/models/ppo_v5_hu.mlp'
SMALL = f'{ROOT}/tools/nn/models/ppo_v6_3max.mlp'
GEN = f'{ROOT}/tools/nn/models/ppo_v6.mlp'
V5 = f'{ROOT}/app/src/main/assets/nn/ppo_v5.mlp'


def build_cp():
    if os.environ.get('NN_CP'):
        return os.environ['NN_CP']
    cache = os.path.join(os.environ.get('GRADLE_USER_HOME', os.path.expanduser('~/.gradle')),
                         'caches/modules-2/files-2.1')
    ks = sorted(glob.glob(f'{cache}/org.jetbrains.kotlin/kotlin-stdlib/*/*/kotlin-stdlib-2.0.21.jar'))
    if not ks:
        ks = sorted(glob.glob(f'{cache}/org.jetbrains.kotlin/kotlin-stdlib/*/*/kotlin-stdlib-*.jar'))
    if not ks:
        raise SystemExit('找不到 kotlin-stdlib jar，请设置 NN_CP')
    r_jar = f'{ROOT}/app/build/intermediates/compile_and_runtime_not_namespaced_r_class_jar/debug/processDebugResources/R.jar'
    return ':'.join([
        f'{ROOT}/tools/nn/build',
        f'{ROOT}/app/build/tmp/kotlin-classes/debug',
        r_jar,
        ks[-1],
    ])


CP = build_cp()


def teacher(t):
    return HU if t == 2 else (SMALL if t == 3 else GEN)


def run_one(model, seeds, hands, offset, table, live, opp='HARD', threads=2):
    cmd = [JAVA, '-cp', CP, 'nn.MultiRunner', model, opp, str(seeds), str(hands),
           str(threads), '2000', str(offset), str(table), str(live), 'dump']
    out = subprocess.run(cmd, capture_output=True, text=True, timeout=1800)
    if out.returncode != 0:
        raise RuntimeError(out.stderr[-800:])
    vals = [float(m.group(1)) for line in out.stdout.splitlines()
            if (m := re.match(r'seed \d+: ([-0-9.]+)', line))]
    assert len(vals) == seeds, (model, table, live, len(vals), out.stdout[:300])
    return vals


def stat(v):
    n = len(v); m = sum(v) / n
    sd = math.sqrt(sum((x - m) ** 2 for x in v) / (n - 1)) if n > 1 else 0.0
    se = sd / math.sqrt(n)
    return m, 1.96 * se, (m / se if se > 0 else 0.0)


def main():
    fused = sys.argv[1]
    seeds = int(sys.argv[2]) if len(sys.argv) > 2 else 64
    hands = int(sys.argv[3]) if len(sys.argv) > 3 else 200
    offset = int(sys.argv[4]) if len(sys.argv) > 4 else 19000000000
    opp = sys.argv[5] if len(sys.argv) > 5 else 'HARD'
    if len(sys.argv) > 6:
        configs = [tuple(map(int, c.split('x'))) for c in sys.argv[6].split(',')]
    else:
        configs = [(2, 2), (3, 3), (3, 2), (4, 4), (4, 2), (5, 5), (5, 2),
                   (6, 6), (6, 2), (7, 7), (7, 2), (8, 8), (8, 2), (9, 9), (9, 2)]
    with_v5 = os.environ.get('WITH_V5', '0') == '1'
    futs = {}
    with concurrent.futures.ThreadPoolExecutor(max_workers=8) as ex:
        for t, k in configs:
            futs[(t, k, 'teach')] = ex.submit(run_one, teacher(t), seeds, hands, offset, t, k, opp)
            futs[(t, k, 'fused')] = ex.submit(run_one, fused, seeds, hands, offset, t, k, opp)
            if with_v5:
                futs[(t, k, 'v5')] = ex.submit(run_one, V5, seeds, hands, offset, t, k, opp)
        res = {key: f.result() for key, f in futs.items()}
    print(f'fused={os.path.basename(fused)} opp={opp} seeds={seeds} hands={hands} offset={offset}')
    print(f'{"cfg":>5} {"teacher":>18} {"fused":>18} {"fused-teacher":>22}' + (f' {"v5":>10}' if with_v5 else ''))
    all_t = []; all_f = []; all_d = []; cfg_d = []
    for t, k in configs:
        tv = res[(t, k, 'teach')]; fv = res[(t, k, 'fused')]
        tm, tci, tt = stat(tv); fm, fci, ft = stat(fv)
        d = [a - b for a, b in zip(fv, tv)]
        dm, dci, dt = stat(d)
        all_t += tv; all_f += fv; all_d += d; cfg_d.append((sum(d) / len(d), t, k))
        extra = ''
        if with_v5:
            vv = res[(t, k, 'v5')]; vm, _, _ = stat(vv); extra = f' {vm:+10.1f}'
        print(f'{t}/{k:<2}  {tm:+8.1f}±{tci:5.1f}   {fm:+8.1f}±{fci:5.1f}   {dm:+8.1f}±{dci:5.1f}(t={dt:+.2f}){extra}')
    tm, tci, tt = stat(all_t); fm, fci, ft = stat(all_f); dm, dci, dt = stat(all_d)
    cmean = sum(x[0] for x in cfg_d) / len(cfg_d)
    csd = math.sqrt(sum((x[0] - cmean) ** 2 for x in cfg_d) / max(1, len(cfg_d) - 1))
    cse = csd / math.sqrt(len(cfg_d))
    print(f'agg teacher={tm:+.1f} fused={fm:+.1f} paired={dm:+.1f}±{dci:.1f} (seed-t={dt:+.2f}) '
          f'configΔ={cmean:+.1f}±{1.96*cse:.1f} (config-t={cmean/cse if cse else 0:+.2f})')
    worst = sorted(cfg_d)[:5]
    print('worst configs:', ', '.join(f'{t}/{k}:{d:+.1f}' for d, t, k in worst))


if __name__ == '__main__':
    main()
