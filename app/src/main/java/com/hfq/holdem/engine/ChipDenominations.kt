package com.hfq.holdem.engine

/** 筹码面额体系：5 / 10 / 20 / 50 / 100 / 500。颜色由 UI 按面额映射。 */
object ChipDenominations {
    val VALUES = intArrayOf(500, 100, 50, 20, 10, 5)

    /** 初始筹码堆打底用的面额：各放一枚。 */
    private val SEED_VALUES = intArrayOf(100, 50, 20, 10, 5)

    /** 把金额精确拆成筹码，优先用大面额；金额是 5 的倍数时一定拆得尽。 */
    fun decompose(amount: Int): Map<Int, Int> = decomposeCapped(amount, Int.MAX_VALUE)

    /**
     * 初始筹码堆的面额分配：每个面额都露一点，避免整摞只有 500。
     * 先各放一枚小面额打底，剩下的用大面额补齐，总额精确等于 [amount]。
     */
    fun spread(amount: Int): Map<Int, Int> {
        val rest0 = amount.coerceAtLeast(0)
        if (rest0 < SEED_VALUES.sum()) return decompose(rest0)
        val result = linkedMapOf<Int, Int>()
        var rest = rest0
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
