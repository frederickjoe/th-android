#!/bin/bash
# RL 微调循环：Java 采样 -> PyTorch 更新 -> 定期 A/B 评估
# 用法: ./tools/nn/rl_loop.sh <初始模型> <迭代轮数> [seeds] [hands_per_seed] [lr]
set -e
MODEL="${1:-tools/nn/build/bc_torch.mlp}"
ITERS="${2:-40}"
SEEDS="${3:-16}"
HANDS="${4:-25}"
LR="${5:-0.0004}"
EXPLORE="${6:-0.10}"
ROOT="/home/huangfq/warehouse/code/th-android"
cd "$ROOT"
CP="$(cat /tmp/thbench/cp.txt)"
OUT="$ROOT/tools/nn/build"
JAVA="/home/huangfq/tools/jdk21/bin/java"
PY="/home/huangfq/data/.venv/bin/python"
CMP="$OUT/rl_current.mlp"
cp "$MODEL" "$CMP"
HARD_PROB=0.85
CKPT=5
mkdir -p "$OUT/ckpt"

echo "=== RL loop: iters=$ITERS seeds=$SEEDS hands=$HANDS lr=$LR explore=$EXPLORE ==="
for ((it=0; it<ITERS; it++)); do
  # seed salt 按轮次变化，保证每轮看到不同牌局
  SALT=$((it * 7919))
  TRAJ="$OUT/rl_traj.dat"
  NEXT="$OUT/rl_next.mlp"
  $JAVA -cp "$OUT:$CP" nn.RlRollout "$CMP" "$SEEDS" "$HANDS" 24 "$HARD_PROB" "$EXPLORE" "$SALT" "$TRAJ" > /dev/null
  PYTHONPATH=tools/nn $PY tools/nn/train_rl.py "$CMP" "$TRAJ" "$NEXT" "$LR" > /dev/null
  mv "$NEXT" "$CMP"
  if (( (it+1) % CKPT == 0 )); then
    cp "$CMP" "$OUT/ckpt/rl_$(printf '%03d' $((it+1))).mlp"
    echo -n "iter $((it+1)): "
    $JAVA -cp "$OUT:$CP" nn.AbRunner "$CMP" 12 60 24
  fi
done
cp "$CMP" "$OUT/rl_final.mlp"
echo "final model: $OUT/rl_final.mlp"
