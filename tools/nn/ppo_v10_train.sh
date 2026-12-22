#!/bin/bash
# 复现 ppo_v10.mlp（ppo_v9 + execute-only check-raise 门控适配器，RL + HARD 启发式训练）：
#   1) build_cp.sh 编译 Kotlin 引擎（含 checkedThisStreet）与 tools/nn Java 工具；
#   2) CheckRaiseCollector 采集「本街已过牌后面对首次下注」的 656 维状态：
#      raise 模式=HARD 教师只提供加注动作（非加注保留 ppo_v9 动作），base=ppo_v9 动作（常规保留）；
#   3) 启发式预训练：冻结 ppo_v9，只训练 656 维输入的 165 个新门控行（NORMAL_W=1）；
#   4) RL PPO：MultiRlRollout(gate 过滤) 采真实多桌门控状态，PPO + 教师 CE 锚定，选第 4 轮。
#
# 用法: tools/nn/ppo_v10_train.sh [work_dir]
# 环境变量: JAVA_HOME / GRADLE / PY / THREADS=16 / TORCH_THREADS=16 / FORCE_COLLECT=1 / INSTALL=1
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
WORK="${1:-$ROOT/tools/nn/build/ppo10}"
LOGS="$WORK/logs"
mkdir -p "$WORK" "$LOGS" "$WORK/checkpoints"
cd "$ROOT"

export JAVA_HOME="${JAVA_HOME:-}"
export GRADLE="${GRADLE:-gradle}"
PY="${PY:-$ROOT/.venv/bin/python}"
JAVA="${JAVA:-${JAVA_HOME:+$JAVA_HOME/bin/java}}"; JAVA="${JAVA:-java}"
THREADS="${THREADS:-16}"
TORCH_THREADS="${TORCH_THREADS:-16}"
BASE="$ROOT/tools/nn/models/ppo_v9.mlp"
RAISE_DAT="$WORK/cr_raise.dat"
BASE_DAT="$WORK/cr_base.dat"
TRAJ="$WORK/traj1.dat"

echo "=== [1/4] compile engine + tools ==="
CP="$("$ROOT/tools/nn/build_cp.sh" 2> "$LOGS/gradle.log")"

echo "=== [2/4] collect check-raise execute gate states ==="
if [ ! -f "$RAISE_DAT" ] || [ "${FORCE_COLLECT:-0}" = "1" ]; then
  "$JAVA" -cp "$CP" nn.CheckRaiseCollector "$RAISE_DAT" 512 100 "$THREADS" 47300000001 "$BASE" raise \
    > "$LOGS/collect_raise.log" 2>&1 &
else echo "skip existing cr_raise.dat"; fi
if [ ! -f "$BASE_DAT" ] || [ "${FORCE_COLLECT:-0}" = "1" ]; then
  "$JAVA" -cp "$CP" nn.CheckRaiseCollector "$BASE_DAT" 512 100 "$THREADS" 47300000001 "$BASE" base \
    > "$LOGS/collect_base.log" 2>&1 &
else echo "skip existing cr_base.dat"; fi
wait
[ -f "$LOGS/collect_raise.log" ] && tail -n 2 "$LOGS/collect_raise.log" || true
[ -f "$LOGS/collect_base.log" ] && tail -n 2 "$LOGS/collect_base.log" || true

echo "=== [3/4] heuristic supervised pretrain (frozen ppo_v9 + 165 gate rows) ==="
TORCH_THREADS="$TORCH_THREADS" BASE_DIM=491 IN_DIM=656 EPOCHS=15 LR=0.001 BATCH=2048 WD=0.0001 \
  SEED=12345 GUIDE_W=1 NORMAL_W=1 "$PY" "$ROOT/tools/nn/train_hybrid_gate.py" \
  "$BASE" "$WORK/checkpoints/v10_sup" "$RAISE_DAT" "$BASE_DAT" \
  > "$LOGS/train_sup.log" 2>&1
tail -n 3 "$LOGS/train_sup.log"
SUP="$WORK/checkpoints/v10_sup_ep15.mlp"

echo "=== [4/4] RL PPO fine-tune (gate states + teacher CE anchor) ==="
"$JAVA" -cp "$CP" nn.MultiRlRollout "$SUP" 128 120 "$THREADS" 0.5 48000000003 \
  "$TRAJ" "$BASE" 0.5 0.2 0.2 0.5 2,3,4,5,6,7,8,9 1000,2000,3000,5000 \
  0.5,0.2,0.2,0.05,0.05 gate > "$LOGS/rollout.log" 2>&1
tail -n 1 "$LOGS/rollout.log"
TORCH_THREADS=8 BASE_DIM=491 IN_DIM=656 EPOCHS=0 PPO_EPOCHS=4 PPO_LR=0.0001 PPO_BATCH=512 \
  CLIP=0.2 ENT=0.01 ANCHOR_W=1.0 SEED=12345 GUIDE_W=1 NORMAL_W=1 TRAJ="$TRAJ" \
  "$PY" "$ROOT/tools/nn/train_hybrid_gate.py" \
  "$SUP" "$WORK/checkpoints/v10_rl" "$RAISE_DAT" "$BASE_DAT" \
  > "$LOGS/train_rl.log" 2>&1
tail -n 3 "$LOGS/train_rl.log"
cp "$WORK/checkpoints/v10_rl_ppo_ep4.mlp" "$WORK/ppo_v10.mlp"
echo "--- md5 ---"
md5sum "$WORK/ppo_v10.mlp" "$ROOT/app/src/main/assets/nn/ppo_v10.mlp" 2>/dev/null || md5sum "$WORK/ppo_v10.mlp"
if [ "${INSTALL:-0}" = "1" ]; then
  cp "$WORK/ppo_v10.mlp" "$ROOT/app/src/main/assets/nn/ppo_v10.mlp"
  echo "installed -> app/src/main/assets/nn/ppo_v10.mlp"
fi
