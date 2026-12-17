package com.hfq.holdem.nn

import com.hfq.holdem.engine.Action
import com.hfq.holdem.engine.GameEngine
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 离散动作空间：fold / check / call / 16 档加注尺度 / all-in，共 [N]=20。
 * 与训练侧 `tools/nn/src/nn/Actions.java` 逐位一致：
 * - 正反推共用公式 `raiseTo = currentBet + round(frac × (pot + toCall))`，再 bb 取整 + clamp [minTo, maxTo]
 * - frac 桶线性覆盖 [0.33, 3.0]
 */
object NnActions {

    /** 动作总数：3（fold/check/call） + 16（加注桶） + 1（all-in）。 */
    const val N = 20

    const val FOLD = 0
    const val CHECK = 1
    const val CALL = 2

    /** 第 i 档加注的动作编号 = RAISE_BASE + i。 */
    const val RAISE_BASE = 3
    const val RAISE_BUCKETS = 16
    const val ALL_IN = RAISE_BASE + RAISE_BUCKETS

    /** 加注桶的下限 / 上限（相对「跟注后底池」的倍数）。 */
    const val FRAC_MIN = 0.33
    const val FRAC_MAX = 3.0
    val FRAC_STEP = (FRAC_MAX - FRAC_MIN) / (RAISE_BUCKETS - 1)

    /** 第 i 档加注的 frac。 */
    fun fracOf(bucket: Int): Double = FRAC_MIN + bucket * FRAC_STEP

    /** frac → 最近桶。 */
    fun bucketOf(frac: Double): Int {
        val b = Math.round((frac - FRAC_MIN) / FRAC_STEP).toInt()
        return max(0, min(RAISE_BUCKETS - 1, b))
    }

    /** 按桶 frac 计算加注目标（与 BotBrain.raiseTarget / 训练侧 Actions.raiseTo 同一取整 + clamp）。 */
    private fun raiseTo(e: GameEngine, seat: Int, frac: Double): Int {
        val p = e.players[seat]
        val bb = e.bigBlind
        val toCall = max(0, e.currentBet - p.streetBet)
        val pot = e.pot
        val minTo = e.minRaiseToFor(seat)
        val maxTo = e.maxRaiseToFor(seat)
        val raw = e.currentBet + max(bb, Math.round(frac * (pot + toCall)).toInt())
        var target = ((raw + bb / 2) / bb) * bb
        if (target <= e.currentBet) target = minTo
        val lo = min(minTo, maxTo)
        if (target < lo) target = lo
        if (target > maxTo) target = maxTo
        return target
    }

    /** 把网络输出的动作索引应用到引擎；非法时自动降级为最保守的合法动作。 */
    fun toEngine(e: GameEngine, seat: Int, action: Int): Action {
        val p = e.players[seat]
        val toCall = max(0, e.currentBet - p.streetBet)
        val maxTo = e.maxRaiseToFor(seat)
        return when {
            action == FOLD -> Action.Fold
            action == CHECK -> if (toCall == 0) Action.Check else Action.Call
            action == CALL -> Action.Call
            action == ALL_IN -> {
                if (maxTo <= e.currentBet) {
                    if (toCall > 0) Action.Call else Action.Check
                } else {
                    Action.Raise(maxTo)
                }
            }
            action in RAISE_BASE until RAISE_BASE + RAISE_BUCKETS -> {
                if (maxTo <= e.currentBet) {
                    if (toCall > 0) Action.Call else Action.Check
                } else {
                    Action.Raise(raiseTo(e, seat, fracOf(action - RAISE_BASE)))
                }
            }
            else -> if (toCall > 0) Action.Call else Action.Check
        }
    }

    /** 把引擎动作离散化成监督标签（raise 反推最近桶；与训练侧 fromEngine 同口径）。 */
    fun fromEngine(e: GameEngine, seat: Int, action: Action): Int {
        val p = e.players[seat]
        val maxTo = e.maxRaiseToFor(seat)
        if (action is Action.Raise) {
            if (action.to >= maxTo) return ALL_IN
            val toCall = max(0, e.currentBet - p.streetBet)
            val potAfterCall = e.pot + toCall
            val frac = (action.to - e.currentBet) / max(1, potAfterCall).toDouble()
            return RAISE_BASE + bucketOf(frac)
        }
        if (action == Action.Fold) return FOLD
        val toCall = max(0, e.currentBet - p.streetBet)
        return if (toCall == 0 && action == Action.Check) CHECK else CALL
    }
}
