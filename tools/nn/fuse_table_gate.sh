#!/bin/bash
# 复现桌型门控融合权重 ppo_v7.mlp（153 基础特征 + 8 维本桌人数 one-hot = 161 维）。
#
# 步骤：
#   1) 编译 app Kotlin 引擎类 + tools/nn Java 工具；
#   2) 用 nn.MultiRlRollout 从仓库内三套教师权重采集 512 种子 x 150 手轨迹（确定性，已存在则跳过）；
#   3) 调 tools/nn/train_fuse.py 做 40 epoch 多桌型蒸馏（初始网络由 ppo_v6 扩展，新增权重全 0）。
#
# 用法:
#   tools/nn/fuse_table_gate.sh [work_dir]
# 环境变量:
#   JAVA_HOME / GRADLE（gradle 8.9 可执行文件）/ PY（默认 .venv/bin/python）
#   THREADS=16（Java 采集线程数；不影响轨迹内容）
#   TORCH_THREADS=8（训练线程数；ppo_v7.mlp 在该线程数下生成，同机可逐位复现）
#   EPOCHS=40 LR=0.0003 STEPS=400 GROUP_BATCH=512 TEMP=1.5 HARD_W=0.5 HIDDEN=512,256 SEED=12345
#   FORCE_COLLECT=1 强制重采轨迹；INSTALL=1 训练后覆盖 app/src/main/assets/nn/ppo_v7.mlp
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
cd "$ROOT"
WORK="${1:-$ROOT/tools/nn/build/fuse}"
LOGS="$WORK/logs"
mkdir -p "$WORK" "$LOGS" "$WORK/checkpoints"

JAVA="${JAVA:-${JAVA_HOME:+$JAVA_HOME/bin/java}}"; JAVA="${JAVA:-java}"
JAVAC="${JAVAC:-${JAVA_HOME:+$JAVA_HOME/bin/javac}}"; JAVAC="${JAVAC:-javac}"
GRADLE="${GRADLE:-gradle}"
PY="${PY:-$ROOT/.venv/bin/python}"
THREADS="${THREADS:-16}"
TORCH_THREADS="${TORCH_THREADS:-8}"
export TORCH_THREADS
export EPOCHS="${EPOCHS:-40}" LR="${LR:-0.0003}" STEPS="${STEPS:-400}" \
  GROUP_BATCH="${GROUP_BATCH:-512}" TEMP="${TEMP:-1.5}" HARD_W="${HARD_W:-0.5}" \
  HIDDEN="${HIDDEN:-512,256}" SEED="${SEED:-12345}" WEIGHT_DECAY="${WEIGHT_DECAY:-1e-5}" \
  VAL_FRAC="${VAL_FRAC:-0.1}"

echo "=== [1/3] compile engine + tools ==="
CP="$("$ROOT/tools/nn/build_cp.sh" 2> "$LOGS/gradle.log")"

echo "=== [2/3] collect teacher trajectories (512 seeds x 150 hands) ==="
collect_one() {
  local file="$1" model="$2" salt="$3" late="$4" tables="$5"
  if [ -f "$file" ] && [ "${FORCE_COLLECT:-0}" != "1" ]; then
    echo "skip existing $(basename "$file")"
    return
  fi
  "$JAVA" -cp "$CP" nn.MultiRlRollout "$ROOT/tools/nn/models/$model" \
    512 150 "$THREADS" 0.0 "$salt" "$file" - 0.6 0.2 0.0 "$late" "$tables" \
    > "$LOGS/collect_$(basename "$file" .dat).log" 2>&1
  tail -n 1 "$LOGS/collect_$(basename "$file" .dat).log"
}
collect_one "$WORK/hu_teacher.dat" ppo_v5_hu.mlp 17100000001 0.0 2
collect_one "$WORK/t3_teacher.dat" ppo_v6_3max.mlp 17100000002 0.5 3
collect_one "$WORK/general.dat" ppo_v6.mlp 17100000003 0.5 4,5,6,7,8,9

echo "=== [3/3] train fused table-gated model ==="
"$PY" "$ROOT/tools/nn/train_fuse.py" \
  "$WORK/hu_teacher.dat" "$WORK/t3_teacher.dat" "$WORK/general.dat" \
  "$WORK/checkpoints/ppo_v7" "$ROOT/tools/nn/models/ppo_v6.mlp" \
  > "$LOGS/train_fuse.log" 2>&1
tail -n 3 "$LOGS/train_fuse.log"
cp "$WORK/checkpoints/ppo_v7_ep${EPOCHS}.mlp" "$WORK/ppo_v7.mlp"
echo "--- md5 ---"
md5sum "$WORK/ppo_v7.mlp" "$ROOT/app/src/main/assets/nn/ppo_v7.mlp"
if [ "${INSTALL:-0}" = "1" ]; then
  cp "$WORK/ppo_v7.mlp" "$ROOT/app/src/main/assets/nn/ppo_v7.mlp"
  echo "installed -> app/src/main/assets/nn/ppo_v7.mlp"
fi
