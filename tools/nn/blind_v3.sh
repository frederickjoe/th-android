#!/bin/bash
# v3 候选定稿盲测：3 个从未用于训练/跟踪的种子族 × {HARD, NORMAL} 对手，
# 96 种子 × 200 手。与 v2 战绩（vs HARD +203±33 / vs NORMAL +261±34）同口径对比。
# 裁决规则：vs HARD 与 vs NORMAL 都不低于 v2 才换代（多族均值，不看单族极值）。
# 用法: blind_v3.sh <模型路径> [seeds] [hands] [threads] [种子族...]
#   第 5 参数起可覆盖默认三族（25G/35G/45G）；换族用于多重比较后的确认轮。
set -e
MODEL="${1:?用法: blind_v3.sh <模型路径> [seeds] [hands] [threads] [种子族...]}"
SEEDS="${2:-96}"
HANDS="${3:-200}"
THREADS="${4:-16}"
FAMILIES=(25000000000 35000000000 45000000000)
if [ "$#" -gt 4 ]; then
  shift 4
  FAMILIES=("$@")
fi
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
cd "$ROOT"
CP="${THBENCH_CP:-$(cat /tmp/thbench/cp.txt)}"
JAVA="${JAVA:-${JAVA_HOME:+$JAVA_HOME/bin/java}}"
JAVA="${JAVA:-java}"

echo "=== 盲测 $MODEL  ${SEEDS}x${HANDS} × ${#FAMILIES[@]} 族 × {HARD,NORMAL} ==="
for off in "${FAMILIES[@]}"; do
  $JAVA -cp "tools/nn/build:$CP" nn.AbRunner "$MODEL" "$SEEDS" "$HANDS" "$THREADS" "$off" HARD
  $JAVA -cp "tools/nn/build:$CP" nn.AbRunner "$MODEL" "$SEEDS" "$HANDS" "$THREADS" "$off" NORMAL
done
