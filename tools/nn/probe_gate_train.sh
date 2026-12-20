#!/bin/bash
# 复现 ppo_v8.mlp（ppo_v7 + 抓鸡门控适配器）：
#   1) build_cp.sh 编译 Kotlin 引擎与 tools/nn Java 采集器；
#   2) ProbeCollector 采集偷鸡者局面（松/紧两种翻前入池率），GateNormalCollector 采集 HARD 常规门控局面；
#   3) train_probe_gate.py 冻结 ppo_v7 权重，只训练 326 维输入的 165 个门控适配行。
#
# 用法: tools/nn/probe_gate_train.sh [work_dir]
# 环境变量: JAVA_HOME / GRADLE / PY / THREADS=16 / TORCH_THREADS=16 / INSTALL=1
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
WORK="${1:-$ROOT/tools/nn/build/probe_gate}"
LOGS="$WORK/logs"
mkdir -p "$WORK" "$LOGS" "$WORK/checkpoints"
cd "$ROOT"

export JAVA_HOME="${JAVA_HOME:-}"
export GRADLE="${GRADLE:-gradle}"
PY="${PY:-$ROOT/.venv/bin/python}"
JAVA="${JAVA:-${JAVA_HOME:+$JAVA_HOME/bin/java}}"; JAVA="${JAVA:-java}"
THREADS="${THREADS:-16}"
TORCH_THREADS="${TORCH_THREADS:-16}"
export TORCH_THREADS EPOCHS="${EPOCHS:-15}" LR="${LR:-0.001}" BATCH="${BATCH:-2048}" \
  WD="${WD:-1e-4}" NORMAL_W="${NORMAL_W:-4}" SEED="${SEED:-12345}" PROBE_W="${PROBE_W:-1.0}"

echo "=== [1/3] compile engine + tools ==="
CP="$("$ROOT/tools/nn/build_cp.sh" 2> "$LOGS/gradle.log")"

echo "=== [2/3] collect probe/normal gate states ==="
if [ ! -f "$WORK/p8_loose.dat" ] || [ "${FORCE_COLLECT:-0}" = "1" ]; then
  "$JAVA" -cp "$CP" nn.ProbeCollector "$WORK/p8_loose.dat" 512 100 "$THREADS" 31000000021 \
    "$ROOT/tools/nn/models/ppo_v7.mlp" 2,3,4,5,6,7,8,9 1000,2000,3000,5000 1.0 > "$LOGS/p8_loose.log" 2>&1 &
else
  echo "skip existing p8_loose.dat"
fi
if [ ! -f "$WORK/p8_tight.dat" ] || [ "${FORCE_COLLECT:-0}" = "1" ]; then
  "$JAVA" -cp "$CP" nn.ProbeCollector "$WORK/p8_tight.dat" 512 100 "$THREADS" 31000000022 \
    "$ROOT/tools/nn/models/ppo_v7.mlp" 2,3,4,5,6,7,8,9 1000,2000,3000,5000 0.3 > "$LOGS/p8_tight.log" 2>&1 &
else
  echo "skip existing p8_tight.dat"
fi
if [ ! -f "$WORK/n8_normal.dat" ] || [ "${FORCE_COLLECT:-0}" = "1" ]; then
  "$JAVA" -cp "$CP" nn.GateNormalCollector "$WORK/n8_normal.dat" 4096 100 "$THREADS" 33000000002 \
    "$ROOT/tools/nn/models/ppo_v7.mlp" > "$LOGS/n8_normal.log" 2>&1 &
else
  echo "skip existing n8_normal.dat"
fi
wait
[ -f "$WORK/p8_loose.dat" ] && tail -n 2 "$LOGS/p8_loose.log" || true
[ -f "$WORK/p8_tight.dat" ] && tail -n 2 "$LOGS/p8_tight.log" || true
[ -f "$WORK/n8_normal.dat" ] && tail -n 2 "$LOGS/n8_normal.log" || true

echo "=== [3/3] train gate adapter ==="
"$PY" "$ROOT/tools/nn/train_probe_gate.py" \
  "$ROOT/tools/nn/models/ppo_v7.mlp" "$WORK/checkpoints/ppo_v8" \
  "$WORK/p8_loose.dat,$WORK/p8_tight.dat" "$WORK/n8_normal.dat" \
  > "$LOGS/train_probe_gate.log" 2>&1
tail -n 3 "$LOGS/train_probe_gate.log"
cp "$WORK/checkpoints/ppo_v8_ep${EPOCHS}.mlp" "$WORK/ppo_v8.mlp"
echo "--- md5 ---"
md5sum "$WORK/ppo_v8.mlp" "$ROOT/app/src/main/assets/nn/ppo_v8.mlp" 2>/dev/null || md5sum "$WORK/ppo_v8.mlp"
if [ "${INSTALL:-0}" = "1" ]; then
  cp "$WORK/ppo_v8.mlp" "$ROOT/app/src/main/assets/nn/ppo_v8.mlp"
  echo "installed -> app/src/main/assets/nn/ppo_v8.mlp"
fi
