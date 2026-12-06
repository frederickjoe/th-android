package com.hfq.holdem.engine

import com.hfq.holdem.R
import com.hfq.holdem.i18n.tr
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/**
 * 169 个翻前手牌类的强度百分位，以及按位置的开池/防守范围。
 *
 * 百分位由「对随机对手的全下胜率」离线式预计算：
 * 0 = 最弱（72o），1 = 最强（AA）。机器人用它查翻前范围表，
 * 蒙特卡洛也用它给对手范围加权。
 */
object PreflopRanges {
    const val CLASS_COUNT = 169

    private const val SUITED_START = 13
    private const val OFFSUIT_START = 91

    /** 手牌类索引：0..12 对子，13..90 同花，91..168 非同花。 */
    fun classIndexOf(a: Int, b: Int): Int {
        val ra = CardUtil.rank(a)
        val rb = CardUtil.rank(b)
        val hi = max(ra, rb)
        val lo = min(ra, rb)
        if (hi == lo) return hi - 2
        val tri = (hi - 3) * (hi - 2) / 2 + (lo - 2)
        return if (CardUtil.suit(a) == CardUtil.suit(b)) {
            SUITED_START + tri
        } else {
            OFFSUIT_START + tri
        }
    }

    fun classIndex(hole: IntArray): Int {
        require(hole.size >= 2) { tr(R.string.engine_need_two_cards) }
        return classIndexOf(hole[0], hole[1])
    }

    /** 百分位越高牌越强。 */
    fun percentileOfCards(a: Int, b: Int): Double = table[classIndexOf(a, b)]

    fun percentile(hole: IntArray): Double = table[classIndex(hole)]

    fun labelOf(index: Int): String {
        val hole = representative(index)
        val r1 = CardUtil.rankLabel(hole[0])
        val r2 = CardUtil.rankLabel(hole[1])
        return when {
            index < SUITED_START -> "$r1$r2"
            index < OFFSUIT_START -> "$r1${r2}s"
            else -> "$r1${r2}o"
        }
    }

    private val table: DoubleArray by lazy { buildPercentileTable() }

    private fun buildPercentileTable(): DoubleArray {
        val equities = DoubleArray(CLASS_COUNT)
        // 固定种子，保证不同设备上的范围表一致。
        val mc = MonteCarlo(Random(20260101L))
        for (i in 0 until CLASS_COUNT) {
            equities[i] = mc.equity(representative(i), emptyList(), 1, 220)
        }
        val order = (0 until CLASS_COUNT).sortedBy { equities[it] }
        val result = DoubleArray(CLASS_COUNT)
        order.forEachIndexed { rank, index ->
            result[index] = rank.toDouble() / (CLASS_COUNT - 1)
        }
        return result
    }

    /** 取每个手牌类的代表组合：对子用两个花色，同花/非同花各取一组。 */
    private fun representative(index: Int): IntArray {
        if (index < SUITED_START) {
            val rank = index + 2
            return intArrayOf(CardUtil.card(rank, 0), CardUtil.card(rank, 1))
        }
        val suited = index < OFFSUIT_START
        val offset = if (suited) index - SUITED_START else index - OFFSUIT_START
        var acc = 0
        for (hi in 3..14) {
            val count = hi - 2
            if (offset < acc + count) {
                val lo = 2 + (offset - acc)
                return if (suited) {
                    intArrayOf(CardUtil.card(hi, 0), CardUtil.card(lo, 0))
                } else {
                    intArrayOf(CardUtil.card(hi, 0), CardUtil.card(lo, 1))
                }
            }
            acc += count
        }
        return intArrayOf(CardUtil.card(14, 0), CardUtil.card(13, 1))
    }

    /**
     * 翻前开池阈值（百分位）。[actorsAfter] 是身后还有多少玩家要行动：
     * 越多越靠前，开池越紧；0 表示大盲位。
     */
    fun openThreshold(actorsAfter: Int): Double = when {
        actorsAfter >= 6 -> 0.86
        actorsAfter == 5 -> 0.83
        actorsAfter == 4 -> 0.79
        actorsAfter == 3 -> 0.76
        actorsAfter == 2 -> 0.68
        actorsAfter == 1 -> 0.60
        else -> 0.55
    }

    /** 面对一次加注时的跟注阈值。 */
    fun callThreshold(
        actorsAfter: Int,
        isSmallBlind: Boolean,
        isBigBlind: Boolean,
        inPosition: Boolean,
    ): Double {
        val base = when {
            isBigBlind -> 0.55
            isSmallBlind -> 0.62
            inPosition -> 0.66
            actorsAfter <= 2 -> 0.70
            actorsAfter <= 4 -> 0.75
            else -> 0.80
        }
        return (base + if (inPosition) -0.02 else 0.0).coerceIn(0.40, 0.88)
    }

    /** 面对一次加注时 3bet 的阈值。 */
    fun threeBetThreshold(aggression: Double): Double =
        (0.945 - aggression * 0.025).coerceIn(0.90, 0.97)

    /** 面对 3bet 时继续游戏的阈值。 */
    fun fourBetThreshold(): Double = 0.985
}
