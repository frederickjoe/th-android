#!/bin/bash
# RL 微调循环 v2：采样 -> 更新 -> 定期 A/B 评估，带自动回滚与学习率退火。
# 评估比历史最佳差超过 ROLLBACK_GAP 就回滚到最佳权重并把 lr 乘 0.7，防止 REINFORCE 崩坏。
# 用法: ./tools/nn/rl_loop2.sh <初始模型> <迭代轮数> [seeds] [hands_per_seed] [lr] [explore]
set -e
MODEL="${1:-tools/nn/build/bc_torch.mlp}"
ITERS="${2:-200}"
SEEDS="${3:-48}"
HANDS="${4:-40}"
LR="${5:-0.0002}"
EXPLORE="${6:-0.06}"
EVAL_SEEDS="${7:-16}"
EVAL_HANDS="${8:-60}"
ROLLBACK_GAP="${9:-300}"
ROOT="/home/huangfq/warehouse/code/th-android"
cd "$ROOT"
CP="$(cat /tmp/thbench/cp.txt)"
OUT="$ROOT/tools/nn/build"
JAVA="/home/huangfq/tools/jdk21/bin/java"
PY="/home/huangfq/data/.venv/bin/python"
CMP="$OUT/rl2_current.mlp"
BEST="$OUT/rl2_best.mlp"
cp "$MODEL" "$CMP"; cp "$MODEL" "$BEST"
HARD_PROB=0.85
CKPT=5
mkdir -p "$OUT/ckpt2"

CUR_LR="$LR"
BEST_BB=-999999

echo "=== RL loop2: iters=$ITERS seeds=$SEEDS hands=$HANDS lr=$LR explore=$EXPLORE ==="
for ((it=0; it<ITERS; it++)); do
  SALT=$((100000 + it * 7919))
  TRAJ="$OUT/rl2_traj.dat"
  NEXT="$OUT/rl2_next.mlp"
  $JAVA -cp "$OUT:$CP" nn.RlRollout "$CMP" "$SEEDS" "$HANDS" 24 "$HARD_PROB" "$EXPLORE" "$SALT" "$TRAJ" > /dev/null
  PYTHONPATH=tools/nn $PY tools/nn/train_rl.py "$CMP" "$TRAJ" "$NEXT" "$CUR_LR" 1 > /dev/null
  mv "$NEXT" "$CMP"
  if (( (it+1) % CKPT == 0 )); then
    cp "$CMP" "$OUT/ckpt2/rl2_$(printf '%03d' $((it+1))).mlp"
    RES=$($JAVA -cp "$OUT:$CP" nn.AbRunner "$CMP" "$EVAL_SEEDS" "$EVAL_HANDS" 24 2>/dev/null | tail -1)
    BB=$(echo "$RES" | grep -oP 'NN\s+\K-?[0-9]+\.?[0-9]*')
    echo "iter $((it+1)): lr=$CUR_LR $RES"
    BETTER=$(python3 -c "print(1 if $BB > $BEST_BB else 0)")
    if [ "$BETTER" = "1" ]; then
      BEST_BB=$BB
      cp "$CMP" "$BEST"
    else
      GAP=$(python3 -c "print(1 if ($BEST_BB - $BB) > $ROLLBACK_GAP else 0)")
      if [ "$GAP" = "1" ]; then
        echo "  rollback: best=$BEST_BB got=$BB, restore + lr*0.7"
        cp "$BEST" "$CMP"
        CUR_LR=$(python3 -c "print(round($CUR_LR * 0.7, 6))")
      fi
    fi
  fi
done
cp "$BEST" "$OUT/rl2_final.mlp"
echo "best model: $BEST (bb=$BEST_BB)"
