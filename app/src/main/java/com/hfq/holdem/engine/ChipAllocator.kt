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
     *
     * @deprecated 新代码请用 [planExchange]：它能保证取出金额严格等于 amount，
     * 并尽量复用原筹码实体。保留它是为了兼容旧调用和测试。
     */
    fun takeIndices(
        stack: List<Int>,
        amount: Int,
        maxValue: Int = ChipDenominations.VALUES.first(),
    ): List<Int> {
        if (amount <= 0) return emptyList()
        val want = ChipDenominations.decompose(amount, maxValue)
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

    /**
     * 从一堆筹码里取出 [amount] 的完整计划。
     *
     * 金额守恒（amount <= stack.sum 时）：
     *   stack[reuse].sum + shortfall == amount
     *   stack[destroy].sum - total(change) == shortfall
     *
     * [reuse] / [destroy] 下标互不重叠，且都不包含在 [change] 里。
     */
    data class TakePlan(
        /** 直接复用的原筹码下标（下注/退款时飞走；对账减仓时就地销毁） */
        val reuse: List<Int> = emptyList(),
        /** 需要销毁的原筹码下标（兑换掉的多余筹码） */
        val destroy: List<Int> = emptyList(),
        /** 源容器补回的新筹码：面额 -> 枚数（找零） */
        val change: Map<Int, Int> = emptyMap(),
        /** 还差多少金额需要用「新造筹码」补上（飞走或销毁） */
        val shortfall: Int = 0,
    ) {
        fun reuseSum(stack: List<Int>): Int = reuse.sumOf { stack[it] }
        fun destroySum(stack: List<Int>): Int = destroy.sumOf { stack[it] }
        fun changeSum(): Int = ChipDenominations.total(change)
    }

    fun planExchange(
        stack: List<Int>,
        amount: Int,
        maxValue: Int = ChipDenominations.VALUES.first(),
    ): TakePlan {
        if (amount <= 0) return TakePlan()

        // 1) 贪心面额精确命中：最理想，原样复用
        val want = ChipDenominations.decompose(amount, maxValue)
        val used = BooleanArray(stack.size)
        var exact = true
        for ((denom, count) in want) {
            var need = count
            for (i in stack.indices) {
                if (need == 0) break
                if (!used[i] && stack[i] == denom) {
                    used[i] = true
                    need--
                }
            }
            if (need > 0) {
                exact = false
                break
            }
        }
        if (exact) return TakePlan(reuse = stack.indices.filter { used[it] })

        // 2) 任意组合精确命中（例如 20+20+20 凑 60，
        //    而 decompose(60)=50+10 在手里不存在）
        exactSubsetIndices(stack, amount)?.let { return TakePlan(reuse = it) }

        // 3) 复用最大子集，只兑换不够的差额
        val (bestSum, bestIndices) = bestSubsetIndices(stack, amount)
        val shortfall = amount - bestSum
        val reuseSet = bestIndices.toSet()
        val candidates = stack.indices
            .filter { it !in reuseSet }
            .sortedBy { stack[it] }          // 先拿小筹码，尽量少拆大额
        var extraSum = 0
        val destroy = mutableListOf<Int>()
        for (i in candidates) {
            if (extraSum >= shortfall) break
            destroy += i
            extraSum += stack[i]
        }
        val changeAmount = (extraSum - shortfall).coerceAtLeast(0)
        return TakePlan(
            reuse = bestIndices,
            destroy = destroy,
            change = ChipDenominations.decompose(changeAmount, maxValue),
            shortfall = shortfall,
        )
    }

    /** 面额和恰好等于 [target] 的下标集合；无解返回 null。 */
    fun exactSubsetIndices(stack: List<Int>, target: Int): List<Int>? {
        if (target <= 0) return emptyList()
        val (reach, prev) = buildReach(stack, target) ?: return null
        return if (reach[target] == -1) null else reconstruct(reach, prev, target)
    }

    /** 面额和不超过 [target] 的最大可达子集，返回 (和, 下标集合)。 */
    fun bestSubsetIndices(stack: List<Int>, target: Int): Pair<Int, List<Int>> {
        if (target <= 0) return 0 to emptyList()
        val (reach, prev) = buildReach(stack, target) ?: return 0 to emptyList()
        var s = target
        while (s > 0 && reach[s] == -1) s--
        return s to reconstruct(reach, prev, s)
    }

    /** 0/1 背包建表：reach[s] 是凑出和 s 的最后一枚筹码下标，prev[s] 是前一个和。 */
    private fun buildReach(stack: List<Int>, target: Int): Pair<IntArray, IntArray>? {
        if (target <= 0 || target > DP_LIMIT) return null
        val reach = IntArray(target + 1) { -1 }
        val prev = IntArray(target + 1) { -1 }
        reach[0] = -2
        for (i in stack.indices) {
            val v = stack[i]
            if (v <= 0 || v > target) continue
            for (s in target downTo v) {
                if (reach[s] == -1 && reach[s - v] != -1) {
                    reach[s] = i
                    prev[s] = s - v
                }
            }
        }
        return reach to prev
    }

    private fun reconstruct(reach: IntArray, prev: IntArray, sum: Int): List<Int> {
        val out = mutableListOf<Int>()
        var s = sum
        while (s > 0) {
            out += reach[s]
            s = prev[s]
        }
        return out
    }

    private const val DP_LIMIT = 100_000
}
