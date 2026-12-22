#!/bin/bash
# 复现 ppo_v9.mlp（ppo_v8 + 大注防守门控适配器，RL + 启发式训练）：
#   1) build_cp.sh 编译 Kotlin 引擎与 tools/nn Java 工具；
#   2) BigProbeCollector 采集超池偷池防守样本（HARD 规则教师），BigGateNormalCollector 采集常规门控样本；
#   3) 启发式阶段：冻结 ppo_v8 权重，只训练 491 维输入的 165 个新门控行（教师 CE）；
#   4) RL 阶段：MultiRlRollout(gate 过滤) 在真实多桌对抗中采门控状态，PPO 更新 + 教师 CE 锚定；
#      默认选 PPO 第 3 轮（PPO_PICK 可改）作为最终 ppo_v9。
#
# 用法: tools/nn/ppo_v9_train.sh [work_dir]
# 环境变量: JAVA_HOME / GRADLE / PY / THREADS=16 / TORCH_THREADS=16 / FORCE_COLLECT=1 / INSTALL=1
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
WORK="${1:-$ROOT/tools/nn/build/ppo9}"
LOGS="$WORK/logs"
mkdir -p "$WORK" "$LOGS" "$WORK/checkpoints"
cd "$ROOT"

export JAVA_HOME="${JAVA_HOME:-}"
export GRADLE="${GRADLE:-gradle}"
PY="${PY:-$ROOT/.venv/bin/python}"
JAVA="${JAVA:-${JAVA_HOME:+$JAVA_HOME/bin/java}}"; JAVA="${JAVA:-java}"
THREADS="${THREADS:-16}"
TORCH_THREADS="${TORCH_THREADS:-16}"
BASE="$ROOT/tools/nn/models/ppo_v8.mlp"
LOOSE="$WORK/big_loose.dat"
TIGHT="$WORK/big_tight.dat"
NORMAL="$WORK/big_normal.dat"
TRAJ="$WORK/traj1.dat"

echo "=== [1/4] compile engine + tools ==="
CP="$("$ROOT/tools/nn/build_cp.sh" 2> "$LOGS/gradle.log")"

echo "=== [2/4] collect probe/normal gate states ==="
rm -f "$LOGS"/*.log.collect
if [ ! -f "$LOOSE" ] || [ "${FORCE_COLLECT:-0}" = "1" ]; then
  "$JAVA" -cp "$CP" nn.BigProbeCollector "$LOOSE" 512 100 "$THREADS" 41000000001 \
    "$BASE" 2,3,4,5,6,7,8,9 1000,2000,3000,5000 1.0 > "$LOGS/loose.log" 2>&1 &
else
  echo "skip existing big_loose.dat"
fi
if [ ! -f "$TIGHT" ] || [ "${FORCE_COLLECT:-0}" = "1" ]; then
  "$JAVA" -cp "$CP" nn.BigProbeCollector "$TIGHT" 512 100 "$THREADS" 41000000002 \
    "$BASE" 2,3,4,5,6,7,8,9 1000,2000,3000,5000 0.3 > "$LOGS/tight.log" 2>&1 &
else
  echo "skip existing big_tight.dat"
fi
if [ ! -f "$NORMAL" ] || [ "${FORCE_COLLECT:-0}" = "1" ]; then
  "$JAVA" -cp "$CP" nn.BigGateNormalCollector "$NORMAL" 2048 100 "$THREADS" 43000000002 \
    "$BASE" > "$LOGS/normal.log" 2>&1 &
else
  echo "skip existing big_normal.dat"
fi
wait
[ -f "$LOGS/loose.log" ] && tail -n 2 "$LOGS/loose.log" || true
[ -f "$LOGS/tight.log" ] && tail -n 2 "$LOGS/tight.log" || true
[ -f "$LOGS/normal.log" ] && tail -n 2 "$LOGS/normal.log" || true

echo "=== [3/4] heuristic teacher pretrain (frozen ppo_v8 + 165 gate rows) ==="
TORCH_THREADS="$TORCH_THREADS" EPOCHS=15 LR=0.001 BATCH=2048 WD=0.0001 SEED=12345 \
  GUIDE_W=1 NORMAL_W=16 "$PY" "$ROOT/tools/nn/train_hybrid_gate.py" \
  "$BASE" "$WORK/checkpoints/v9_sup" "$LOOSE,$TIGHT" "$NORMAL" \
  > "$LOGS/train_sup.log" 2>&1
tail -n 2 "$LOGS/train_sup.log"
SUP="$WORK/checkpoints/v9_sup_ep15.mlp"

echo "=== [4/4] RL PPO fine-tune (gate states + teacher CE anchor) ==="
"$JAVA" -cp "$CP" nn.MultiRlRollout "$SUP" 512 120 "$THREADS" 0.4 44000000002 \
  "$TRAJ" "$BASE" 0.5 0.2 0.2 0.5 2,3,4,5,6,7,8,9 1000,2000,3000,5000 \
  0.5,0.2,0.2,0.05,0.05 gate > "$LOGS/rollout.log" 2>&1
tail -n 1 "$LOGS/rollout.log"
TORCH_THREADS=8 EPOCHS=0 PPO_EPOCHS=4 PPO_LR=0.0003 PPO_BATCH=256 CLIP=0.2 ENT=0.01 \
  ANCHOR_W=1.0 SEED=12345 GUIDE_W=1 NORMAL_W=16 TRAJ="$TRAJ" \
  "$PY" "$ROOT/tools/nn/train_hybrid_gate.py" \
  "$SUP" "$WORK/checkpoints/v9_rl1" "$LOOSE,$TIGHT" "$NORMAL" \
  > "$LOGS/train_rl.log" 2>&1
tail -n 2 "$LOGS/train_rl.log"
PICK="${PPO_PICK:-3}"
cp "$WORK/checkpoints/v9_rl1_ppo_ep${PICK}.mlp" "$WORK/ppo_v9.mlp"
echo "--- md5 ---"
md5sum "$WORK/ppo_v9.mlp" "$ROOT/app/src/main/assets/nn/ppo_v9.mlp" 2>/dev/null || md5sum "$WORK/ppo_v9.mlp"
if [ "${INSTALL:-0}" = "1" ]; then
  cp "$WORK/ppo_v9.mlp" "$ROOT/app/src/main/assets/nn/ppo_v9.mlp"
  echo "installed -> app/src/main/assets/nn/ppo_v9.mlp"
fi
