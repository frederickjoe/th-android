#!/bin/bash
# 批量评估 checkpoint：逐个跑 AbRunner 对比 HARD，找出最优模型。
# 用法: ./tools/nn/eval_all.sh <模型目录> [seeds] [hands] [threads]
set -e
DIR="${1:-tools/nn/build/ckpt}"
SEEDS="${2:-20}"
HANDS="${3:-100}"
THREADS="${4:-16}"
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
CP="${THBENCH_CP:-$(cat /tmp/thbench/cp.txt)}"
OUT="$ROOT/tools/nn/build"
JAVA="${JAVA:-${JAVA_HOME:+$JAVA_HOME/bin/java}}"
JAVA="${JAVA:-java}"

echo "=== eval all models in $DIR (${SEEDS}x${HANDS}) ==="
for f in "$DIR"/*.mlp; do
  [ -f "$f" ] || continue
  $JAVA -cp "$OUT:$CP" nn.AbRunner "$f" "$SEEDS" "$HANDS" "$THREADS"
done | sort -t' ' -k4 -rn
