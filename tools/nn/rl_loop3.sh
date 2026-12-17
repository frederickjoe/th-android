#!/bin/bash
# PPO-lite RL 循环：采样（纯随机策略，on-policy）-> critic+PPO 更新 -> 定期评估，best 跟踪。
# 稳定性：PPO clip / KL 早停 / 熵下限保护 / advantage 标准化；崩溃(<-2000)才回滚 best。
# 发牌种子：salt 落在 900M+ 从未用过的区域并带随机抖动——严禁复用历史 deal 网格
# （run2 复用 run1 的 salt 序列导致策略在旧发牌上「记忆式进步」、真实水平退化的教训）。
# 用法: rl_loop3.sh <初始模型> [iters] [seeds] [hands] [lr] [critic_lr] [explore] [eval_seeds] [eval_hands] [ckpt] [eval_off] [champion] [league_hard] [league_champ]
#   champion（可选）：联盟对手池的冠军模型路径（如 ppo_v2.mlp）。提供后每种子对手按
#   {HARD league_hard, 冠军 league_champ, 标准 余量} 抽取；缺省为 legacy 纯 HARD 对手。
#   v3 实测：40/40/20 配比稀释对 HARD 火力；修正实验用 0.6 0.2。
set -e
MODEL="${1:-tools/nn/build/bc_v4.mlp}"
ITERS="${2:-300}"
SEEDS="${3:-96}"
HANDS="${4:-60}"
LR="${5:-0.0001}"
CLR="${6:-0.001}"
EXPLORE="${7:-1.0}"
EVAL_SEEDS="${8:-96}"
EVAL_HANDS="${9:-100}"
CKPT="${10:-10}"
EVAL_OFF="${11:-5000000000}"
CHAMPION="${12:-}"
LEAGUE_HARD_P="${13:-0.4}"
LEAGUE_CHAMP_P="${14:-0.4}"
ROOT="/home/huangfq/warehouse/code/th-android"
cd "$ROOT"
CP="$(cat /tmp/thbench/cp.txt)"
OUT="$ROOT/tools/nn/build"
JAVA="/home/huangfq/tools/jdk21/bin/java"
PY="/home/huangfq/data/.venv/bin/python"
CMP="$OUT/ppo_current.mlp"
BEST="$OUT/ppo_best.mlp"
CRITIC="$OUT/critic.pt"
rm -f "$CRITIC"
# 初始模型可能就是 BEST/FINAL 本身（如从上轮 best 续训），同文件时跳过拷贝。
[ "$MODEL" -ef "$CMP" ] || cp "$MODEL" "$CMP"
[ "$MODEL" -ef "$BEST" ] || cp "$MODEL" "$BEST"
# hardProb=1.0 → 共享 HARD brain（与 AbRunner 评估口径逐手一致，raw 校准已验证）
HARD_PROB=1.0
mkdir -p "$OUT/ckpt3"
BEST_BB=-999999
SALT_BASE=$((900000000 + RANDOM * 1000003))

echo "=== PPO loop: iters=$ITERS seeds=$SEEDS hands=$HANDS lr=$LR clr=$CLR explore=$EXPLORE salt_base=$SALT_BASE champion=${CHAMPION:-none} league=$LEAGUE_HARD_P/$LEAGUE_CHAMP_P ==="
CHAMP_ARG=()
if [ -n "$CHAMPION" ]; then
  CHAMP_ARG=("$CHAMPION" "$LEAGUE_HARD_P" "$LEAGUE_CHAMP_P")
fi
for ((it=0; it<ITERS; it++)); do
  SALT=$((SALT_BASE + it * 7919))
  TRAJ="$OUT/ppo_traj.dat"
  NEXT="$OUT/ppo_next.mlp"
  $JAVA -cp "$OUT:$CP" nn.RlRollout "$CMP" "$SEEDS" "$HANDS" 24 "$HARD_PROB" "$EXPLORE" "$SALT" "$TRAJ" "${CHAMP_ARG[@]}" >> "$OUT/ppo_rollout.log" 2>&1
  PYTHONPATH=tools/nn $PY tools/nn/train_ppo.py "$CMP" "$TRAJ" "$NEXT" "$LR" "$CLR" "$CRITIC" >> "$OUT/ppo_train.log" 2>&1
  mv "$NEXT" "$CMP"
  if (( (it+1) % CKPT == 0 )); then
    cp "$CMP" "$OUT/ckpt3/ppo_$(printf '%03d' $((it+1))).mlp"
    RES=$($JAVA -cp "$OUT:$CP" nn.AbRunner "$CMP" "$EVAL_SEEDS" "$EVAL_HANDS" 24 "$EVAL_OFF" 2>> "$OUT/ppo_eval_err.log" | tail -1)
    BB=$(echo "$RES" | grep -oP 'NN\s+\K[+-]?[0-9]+\.?[0-9]*' | head -1)
    if [ -z "$BB" ]; then
      echo "iter $((it+1)): EVAL FAILED res='$RES' (见 ppo_eval_err.log)"
      continue
    fi
    echo "iter $((it+1)): $RES"
    BETTER=$($PY -c "print(1 if float('$BB') > $BEST_BB else 0)")
    if [ "$BETTER" = "1" ]; then
      BEST_BB=$BB
      cp "$CMP" "$BEST"
    fi
    # 坍缩保护：评估崩盘（< -2000）时回滚到 best。只救崩溃、不频繁触发、不衰减 lr。
    COLLAPSED=$($PY -c "print(1 if float('$BB') < -2000 else 0)")
    if [ "$COLLAPSED" = "1" ]; then
      echo "  collapse detected ($BB): restore best ($BEST_BB)"
      cp "$BEST" "$CMP"
    fi
  fi
done
cp "$BEST" "$OUT/ppo_final.mlp"
echo "best model: $BEST (bb=$BEST_BB)"
