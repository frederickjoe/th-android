package com.hfq.holdem.engine

/** 筹码面额体系：5 / 10 / 20 / 50 / 100 / 500 / 1000。颜色由 UI 按面额映射。 */
object ChipDenominations {
    val VALUES = intArrayOf(1000, 500, 100, 50, 20, 10, 5)

    /** 初始筹码堆打底用的面额：各放一枚。 */
    private val SEED_VALUES = intArrayOf(100, 50, 20, 10, 5)

    /** 把金额精确拆成筹码，优先用大面额；金额是 5 的倍数时一定拆得尽。 */
    fun decompose(amount: Int): Map<Int, Int> = decomposeCapped(amount, Int.MAX_VALUE)

    /**
     * 初始筹码堆的面额分配：每个面额都露一点，避免整摞只有 500。
     * 先各放一枚小面额打底，剩下的用大面额补齐，总额精确等于 [amount]。
     *
     * [minValue] 是最小可用面额（通常取小盲）：初始筹码堆里不放比它更小的筹码，
     * 否则小盲 10 的桌上会永远攒着用不出去的 5。金额无法用可用面额凑整时退回完整面额。
     */
    fun spread(amount: Int, minValue: Int = VALUES.last()): Map<Int, Int> {
        val rest0 = amount.coerceAtLeast(0)
        val usable = VALUES.filter { it >= minValue }.ifEmpty { VALUES.toList() }
        val seeds = SEED_VALUES.filter { it >= minValue }.ifEmpty { SEED_VALUES.toList() }
        val smallest = usable.last()
        // 金额不是最小可用面额的整数倍时，保留全套面额，优先保证总额一分不差。
        if (rest0 % smallest != 0) return spreadFull(rest0)
        if (rest0 < seeds.sum()) return greedy(rest0, usable)
        val result = linkedMapOf<Int, Int>()
        var rest = rest0
        for (value in seeds) {
            result[value] = 1
            rest -= value
        }
        for (value in usable) {
            while (rest >= value) {
                result[value] = (result[value] ?: 0) + 1
                rest -= value
            }
        }
        return if (rest == 0) result else spreadFull(rest0)
    }

    /** 只用 >= [minValue] 的面额贪心拆分；无法精确表示时退回完整面额。 */
    fun decomposeMin(amount: Int, minValue: Int): Map<Int, Int> {
        val rest = amount.coerceAtLeast(0)
        val usable = VALUES.filter { it >= minValue }.ifEmpty { VALUES.toList() }
        if (rest % usable.last() != 0) return decompose(rest)
        return greedy(rest, usable)
    }

    private fun greedy(amount: Int, values: List<Int>): Map<Int, Int> {
        val result = linkedMapOf<Int, Int>()
        var rest = amount.coerceAtLeast(0)
        for (value in values) {
            while (rest >= value) {
                result[value] = (result[value] ?: 0) + 1
                rest -= value
            }
        }
        return result
    }

    /**
     * 该盲注下筹码堆的最小面额：小盲本身是筹码面额（5/10/50…）时就用小盲，
     * 桌上不再出现更小、永远花不出去的筹码；小盲 25 这种没有对应面额的情况
     * 只能用 5/10/20 凑，最小面额仍是 5。
     */
    fun minChipFor(smallBlind: Int): Int =
        if (smallBlind in VALUES) smallBlind else VALUES.last()

    private fun spreadFull(amount: Int): Map<Int, Int> {
        if (amount.coerceAtLeast(0) < SEED_VALUES.sum()) return decompose(amount)
        val result = linkedMapOf<Int, Int>()
        var rest = amount
        for (value in SEED_VALUES) {
            result[value] = 1
            rest -= value
        }
        for (value in VALUES) {
            while (rest >= value) {
                result[value] = (result[value] ?: 0) + 1
                rest -= value
            }
        }
        return result
    }

    /** 动画示意用：只取最多 [maxChips] 枚，不保证金额精确。 */
    fun sample(amount: Int, maxChips: Int = 4): Map<Int, Int> = decomposeCapped(amount, maxChips)

    private fun decomposeCapped(amount: Int, maxChips: Int): Map<Int, Int> {
        val result = linkedMapOf<Int, Int>()
        var rest = amount.coerceAtLeast(0)
        var count = 0
        for (value in VALUES) {
            while (rest >= value && count < maxChips) {
                result[value] = (result[value] ?: 0) + 1
                rest -= value
                count++
            }
        }
        // 金额太小（不足最小面额）时至少给一枚，保证动画有示意。
        if (result.isEmpty() && amount > 0) result[VALUES.last()] = 1
        return result
    }

    fun total(chips: Map<Int, Int>): Int = chips.entries.sumOf { (value, count) -> value * count }

    fun add(target: MutableMap<Int, Int>, chips: Map<Int, Int>) {
        chips.forEach { (value, count) -> target[value] = (target[value] ?: 0) + count }
    }

    fun remove(target: MutableMap<Int, Int>, chips: Map<Int, Int>) {
        chips.forEach { (value, count) ->
            val left = (target[value] ?: 0) - count
            if (left > 0) target[value] = left else target.remove(value)
        }
    }
}
