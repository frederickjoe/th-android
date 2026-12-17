#!/bin/bash
# v3 候选定稿盲测：3 个从未用于训练/跟踪的种子族 × {HARD, NORMAL} 对手，
# 96 种子 × 200 手。与 v2 战绩（vs HARD +203±33 / vs NORMAL +261±34）同口径对比。
# 裁决规则：vs HARD 与 vs NORMAL 都不低于 v2 才换代（多族均值，不看单族极值）。
# 用法: ./tools/nn/blind_v3.sh <模型路径> [seeds] [hands] [threads]
set -e
MODEL="${1:?用法: blind_v3.sh <模型路径> [seeds] [hands] [threads]}"
SEEDS="${2:-96}"
HANDS="${3:-200}"
THREADS="${4:-24}"
ROOT="/home/huangfq/warehouse/code/th-android"
cd "$ROOT"
CP="$(cat /tmp/thbench/cp.txt)"
JAVA="/home/huangfq/tools/jdk21/bin/java"
# 新种子族：与训练 salt（900M+）、跟踪评估（5G）、v2 定稿（25G/35G/45G）都不重叠的 2.5e10+ 区域
FAMILIES=(25000000000 35000000000 45000000000)

echo "=== 盲测 $MODEL  ${SEEDS}x${HANDS} × 3 族 × {HARD,NORMAL} ==="
for off in "${FAMILIES[@]}"; do
  $JAVA -cp "tools/nn/build:$CP" nn.AbRunner "$MODEL" "$SEEDS" "$HANDS" "$THREADS" "$off" HARD
  $JAVA -cp "tools/nn/build:$CP" nn.AbRunner "$MODEL" "$SEEDS" "$HANDS" "$THREADS" "$off" NORMAL
done
