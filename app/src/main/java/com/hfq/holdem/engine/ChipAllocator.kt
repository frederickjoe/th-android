package com.hfq.holdem.engine

/**
 * 筹码实体的分配/取用规则（纯函数，方便单测）。
 *
 * 这里的「筹码」用面额列表表示，列表下标就是桌面上那一枚实体筹码的身份；
 * 调用方拿到下标后去移动对应实体，保证飞出去的永远是桌面上真实存在的那几枚。
 */
object ChipAllocator {

    /**
     * 结算分配：把底池筹码按赢额分给赢家，返回「赢家座位 → 筹码下标列表」。
     *
     * 贪心：筹码按面额降序，每枚分给当前「剩余需求」最大的赢家。
     * 单赢家全拿；多赢家时每人拿到的金额尽量贴近 [winShares]。
     */
    fun allocateIndices(potStack: List<Int>, winShares: Map<Int, Int>): Map<Int, List<Int>> {
        if (winShares.isEmpty() || potStack.isEmpty()) return emptyMap()
        val need = LinkedHashMap<Int, Int>()
        winShares.entries
            .sortedWith(compareByDescending<Map.Entry<Int, Int>> { it.value }.thenBy { it.key })
            .forEach { need[it.key] = it.value }
        val groups = LinkedHashMap<Int, MutableList<Int>>()
        need.keys.forEach { groups[it] = mutableListOf() }

        val order = potStack.indices.sortedWith(
            compareByDescending<Int> { potStack[it] }.thenBy { it },
        )
        for (index in order) {
            val denom = potStack[index]
            var bestSeat = need.keys.first()
            for (seat in need.keys) {
                val left = need.getValue(seat)
                val bestLeft = need.getValue(bestSeat)
                if (left > bestLeft || (left == bestLeft && seat < bestSeat)) bestSeat = seat
            }
            groups.getValue(bestSeat).add(index)
            need[bestSeat] = need.getValue(bestSeat) - denom
        }
        return groups
    }

    /**
     * 从一堆筹码里取出面额尽量精确等于 [amount] 的下标。
     *
     * 优先按精确面额组合取；凑不出来时退化为「从大到小尽量取够」，
     * 保证取出的总额不会明显少于 [amount]。
     */
    fun takeIndices(stack: List<Int>, amount: Int): List<Int> {
        if (amount <= 0) return emptyList()
        val want = ChipDenominations.decompose(amount)
        val used = BooleanArray(stack.size)
        var exact = true
        for ((denom, count) in want) {
            var need = count
            for (index in stack.indices) {
                if (need == 0) break
                if (!used[index] && stack[index] == denom) {
                    used[index] = true
                    need--
                }
            }
            if (need > 0) {
                exact = false
                break
            }
        }
        if (exact) {
            return stack.indices.filter { used[it] }
        }
        val taken = mutableListOf<Int>()
        var sum = 0
        for (index in stack.indices.sortedByDescending { stack[it] }) {
            if (sum >= amount) break
            taken += index
            sum += stack[index]
        }
        return taken
    }
}
