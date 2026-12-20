#!/bin/bash
# PPO-lite RL 循环：采样（纯随机策略，on-policy）-> critic+PPO 更新 -> 定期评估，best 跟踪。
# 稳定性：PPO clip / KL 早停 / 熵下限保护 / advantage 标准化；崩溃(<-2000)才回滚 best。
# 发牌种子：salt 落在 900M+ 从未用过的区域并带随机抖动——严禁复用历史 deal 网格
# （run2 复用 run1 的 salt 序列导致策略在旧发牌上「记忆式进步」、真实水平退化的教训）。
# 效率：PPO 常驻进程（train_ppo.py --serve，省去每轮 import torch ~3.5s）；
#       常驻应答超时自动降级为一次性模式，不会卡死。跟踪评估每 EVAL_EVERY 轮一次
#       （选型以多族盲测为准，跟踪仅用于 best 监控与坍缩保护）。
# 用法: rl_loop3.sh <初始模型> [iters] [seeds] [hands] [lr] [critic_lr] [explore] [eval_seeds] [eval_hands] [ckpt] [eval_off] [champion] [league_hard] [league_champ] [eval_every]
# 环境变量 MANIAC_PROB（默认 0）：以该概率把一个对手座位变成每手全下的 maniac 场景。
#   champion（可选）：联盟对手池的冠军模型路径。提供后每种子对手按
#   {HARD league_hard, 冠军 league_champ, 标准 余量} 抽取；缺省为 legacy 纯 HARD 对手。
#   v3 实测：40/40/20 配比稀释对 HARD 火力；60/20/20 已验证可换代（ppo_v3）。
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
EVAL_EVERY="${15:-20}"
MANIAC_PROB="${MANIAC_PROB:-0}"
GTO_PROB="${GTO_PROB:-0}"
# HU_PROB：以该概率把某个种子改成 2 人单挑（只放 1 个 NN 座位），HU_START 为单挑起始筹码。
# 单挑对手池固定 HARD 50% / 冠军 25% / GTO 25%（余量 NORMAL），与 6 人桌联盟池互不影响。
HU_PROB="${HU_PROB:-0}"
HU_START="${HU_START:-2000}"
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
cd "$ROOT"
CP="${THBENCH_CP:-$(cat /tmp/thbench/cp.txt)}"
OUT="${NN_BUILD_DIR:-$ROOT/tools/nn/build}"
JAVA="${JAVA:-${JAVA_HOME:+$JAVA_HOME/bin/java}}"
JAVA="${JAVA:-java}"
PY="${PY:-$ROOT/.venv/bin/python}"
THREADS="${THREADS:-16}"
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
# 对照实验可传 SALT_BASE 固定发牌；默认仍落在未用过的 900M+ 区域并带随机抖动。
SALT_BASE="${SALT_BASE:-$((900000000 + RANDOM * 1000003))}"

# ---- PPO 常驻进程管理 ----
CMD="$OUT/ppo_cmd.txt"
SERVE_LOG="$OUT/ppo_serve.log"
rm -f "$CMD" "$OUT"/ppo_next_*.mlp
PYTHONPATH=tools/nn $PY tools/nn/train_ppo.py --serve "$CMP" "$CRITIC" "$OUT" "$LR" "$CLR" > "$SERVE_LOG" 2>&1 &
SERVE_PID=$!
trap 'kill $SERVE_PID 2>/dev/null || true' EXIT

send_cmd() { printf '%s\n' "$*" > "$OUT/ppo_cmd.tmp"; mv "$OUT/ppo_cmd.tmp" "$CMD"; }

# 等待常驻进程写出 ppo_next_$1.mlp；超时（120s）返回 1。
wait_next() {
  local f="$OUT/ppo_next_$1.mlp" i=0
  while [ ! -f "$f" ]; do
    sleep 0.25
    i=$((i+1))
    [ $i -gt 480 ] && return 1
  done
  return 0
}

# 常驻失效时整轮降级为一次性模式（并杀掉常驻，避免状态错位）。
fallback_oneshot() {
  if [ -n "$SERVE_PID" ]; then
    echo "  serve timeout -> fallback one-shot (剩余迭代不再用常驻)" | tee -a "$SERVE_LOG"
    kill "$SERVE_PID" 2>/dev/null || true
    wait "$SERVE_PID" 2>/dev/null || true
    SERVE_PID=""
  fi
}

echo "=== PPO loop: iters=$ITERS seeds=$SEEDS hands=$HANDS lr=$LR clr=$CLR explore=$EXPLORE salt_base=$SALT_BASE champion=${CHAMPION:-none} league=$LEAGUE_HARD_P/$LEAGUE_CHAMP_P maniac=$MANIAC_PROB gto=$GTO_PROB hu=$HU_PROB/$HU_START eval_every=$EVAL_EVERY ==="
if [ -n "$CHAMPION" ]; then
  CHAMP_ARG=("$CHAMPION" "$LEAGUE_HARD_P" "$LEAGUE_CHAMP_P" "$MANIAC_PROB" "$GTO_PROB" "$HU_PROB" "$HU_START")
else
  CHAMP_ARG=("-" "0.4" "0.4" "$MANIAC_PROB" "$GTO_PROB" "$HU_PROB" "$HU_START")
fi
for ((it=0; it<ITERS; it++)); do
  SALT=$((SALT_BASE + it * 7919))
  TRAJ="$OUT/ppo_traj.dat"
  ITER_NO=$((it+1))
  $JAVA -cp "$OUT:$CP" nn.RlRollout "$CMP" "$SEEDS" "$HANDS" "$THREADS" "$HARD_PROB" "$EXPLORE" "$SALT" "$TRAJ" "${CHAMP_ARG[@]}" >> "$OUT/ppo_rollout.log" 2>&1
  NEXT="$OUT/ppo_next_$ITER_NO.mlp"
  rm -f "$NEXT"
  if [ -n "$SERVE_PID" ]; then
    send_cmd STEP "$TRAJ" "$ITER_NO"
    if ! wait_next "$ITER_NO"; then
      fallback_oneshot
    fi
  fi
  if [ -z "$SERVE_PID" ]; then
    NEXT="$OUT/ppo_next.mlp"
    PYTHONPATH=tools/nn $PY tools/nn/train_ppo.py "$CMP" "$TRAJ" "$NEXT" "$LR" "$CLR" "$CRITIC" >> "$OUT/ppo_train.log" 2>&1
  fi
  mv "$NEXT" "$CMP"
  if (( ITER_NO % CKPT == 0 )); then
    cp "$CMP" "$OUT/ckpt3/ppo_$(printf '%03d' $ITER_NO).mlp"
  fi
  if (( ITER_NO % EVAL_EVERY == 0 )); then
    RES=$($JAVA -cp "$OUT:$CP" nn.AbRunner "$CMP" "$EVAL_SEEDS" "$EVAL_HANDS" "$THREADS" "$EVAL_OFF" 2>> "$OUT/ppo_eval_err.log" | tail -1)
    BB=$(echo "$RES" | grep -oP 'NN\s+\K[+-]?[0-9]+\.?[0-9]*' | head -1)
    if [ -z "$BB" ]; then
      echo "iter $ITER_NO: EVAL FAILED res='$RES' (见 ppo_eval_err.log)"
      continue
    fi
    echo "iter $ITER_NO: $RES"
    BETTER=$($PY -c "print(1 if float('$BB') > $BEST_BB else 0)")
    if [ "$BETTER" = "1" ]; then
      BEST_BB=$BB
      cp "$CMP" "$BEST"
    fi
    # 坍缩保护：评估崩盘（< -2000）时回滚到 best。只救崩溃、不频繁触发、不衰减 lr。
    COLLAPSED=$($PY -c "print(1 if float('$BB') < -2000 else 0)")
    if [ "$COLLAPSED" = "1" ]; then
      echo "  collapse detected ($BB): restore best ($BEST_BB)"
      if [ -n "$SERVE_PID" ]; then
        send_cmd LOAD "$BEST" "$ITER_NO"
        if wait_next "$ITER_NO"; then
          mv "$OUT/ppo_next_$ITER_NO.mlp" "$CMP"
        else
          fallback_oneshot
          cp "$BEST" "$CMP"
        fi
      else
        cp "$BEST" "$CMP"
      fi
    fi
  fi
done
send_cmd QUIT 2>/dev/null || true
sleep 1
kill "$SERVE_PID" 2>/dev/null || true
cp "$BEST" "$OUT/ppo_final.mlp"
echo "best model: $BEST (bb=$BEST_BB)"