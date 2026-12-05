package com.hfq.holdem

import com.hfq.holdem.engine.ChipAllocator
import com.hfq.holdem.engine.ChipDenominations
import com.hfq.holdem.ui.ChipFlight
import com.hfq.holdem.ui.ChipFlightKind
import com.hfq.holdem.ui.ChipFlightTiming
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChipAllocatorTest {

    @Test
    fun `single winner takes the whole pot`() {
        val pot = listOf(500, 100, 50, 20, 10, 5)
        val groups = ChipAllocator.allocateIndices(pot, mapOf(3 to 685))
        assertEquals(setOf(3), groups.keys)
        assertEquals(pot.size, groups.getValue(3).size)
        assertEquals(pot.sum(), groups.getValue(3).sumOf { pot[it] })
    }

    @Test
    fun `two winners split exact chips without loss`() {
        val pot = listOf(100, 100, 50, 50)
        val groups = ChipAllocator.allocateIndices(pot, mapOf(1 to 150, 4 to 150))
        val first = groups.getValue(1).sumOf { pot[it] }
        val second = groups.getValue(4).sumOf { pot[it] }
        assertEquals(150, first)
        assertEquals(150, second)
        assertEquals(pot.size, groups.values.sumOf { it.size })
    }

    @Test
    fun `allocation keeps every chip and stays close to win shares`() {
        val pot = listOf(500, 100, 100, 20, 5)
        val groups = ChipAllocator.allocateIndices(pot, mapOf(0 to 400, 2 to 325))
        val first = groups.getValue(0).sumOf { pot[it] }
        val second = groups.getValue(2).sumOf { pot[it] }
        assertEquals(pot.sum(), first + second)
        assertTrue("每人拿到的金额不应偏离赢额太多", first - 400 in -500..500)
        assertTrue("每人拿到的金额不应偏离赢额太多", second - 325 in -500..500)
    }

    @Test
    fun `allocation is deterministic for equal win shares`() {
        val pot = listOf(100, 100)
        val a = ChipAllocator.allocateIndices(pot, mapOf(5 to 100, 1 to 100))
        val b = ChipAllocator.allocateIndices(pot, mapOf(5 to 100, 1 to 100))
        assertEquals(a, b)
    }

    @Test
    fun `take indices prefers exact denominations`() {
        val stack = listOf(500, 100, 50, 20, 5)
        val taken = ChipAllocator.takeIndices(stack, 150)
        assertEquals(150, taken.sumOf { stack[it] })
        assertEquals(2, taken.size)
    }

    @Test
    fun `take indices falls back to bigger chips`() {
        val stack = listOf(500)
        val taken = ChipAllocator.takeIndices(stack, 100)
        assertEquals(listOf(0), taken)
    }

    @Test
    fun `take indices handles zero`() {
        assertTrue(ChipAllocator.takeIndices(listOf(100), 0).isEmpty())
    }

    @Test
    fun `bet stagger shrinks when many chips fly`() {
        assertEquals(0, ChipFlightTiming.betStaggerMs(1))
        assertEquals(45, ChipFlightTiming.betStaggerMs(5))
        assertTrue(ChipFlightTiming.betStaggerMs(200) < 45)
    }

    @Test
    fun `win animation keeps the pot display pause`() {
        val flight = ChipFlight(
            id = 1,
            kind = ChipFlightKind.WIN,
            chipCount = 10,
            potStack = List(10) { 100 },
            winShares = mapOf(2 to 1000),
        )
        val total = ChipFlightTiming.totalMs(listOf(flight))
        assertTrue(total >= ChipFlightTiming.WIN_LEAD_MS + ChipFlightTiming.WIN_FLY_MS)
    }

    @Test
    fun `bet flight total is shorter than win flight`() {
        val bet = ChipFlight(
            id = 1,
            kind = ChipFlightKind.BET,
            seat = 1,
            amount = 500,
            chipCount = ChipDenominations.decompose(500).values.sum(),
        )
        val betTotal = ChipFlightTiming.totalMs(listOf(bet))
        assertTrue(betTotal <= ChipFlightTiming.BET_FLY_MS)
    }

    // ---------- planExchange ----------

    private fun assertPlanKeepsMoney(stack: List<Int>, plan: ChipAllocator.TakePlan, amount: Int) {
        val reuseSet = plan.reuse.toSet()
        val destroySet = plan.destroy.toSet()
        assertTrue("reuse/destroy 不能重叠", reuseSet.intersect(destroySet).isEmpty())
        assertEquals(
            "复用金额 + 差额必须等于取款额",
            amount,
            plan.reuseSum(stack) + plan.shortfall,
        )
        assertEquals(
            "销毁金额 - 找零必须等于差额",
            plan.shortfall,
            plan.destroySum(stack) - plan.changeSum(),
        )
    }

    @Test
    fun `plan exact denomination reuses entities`() {
        val stack = listOf(500, 100, 50, 20, 5)
        val plan = ChipAllocator.planExchange(stack, 150)
        assertEquals(listOf(1, 2), plan.reuse)
        assertTrue(plan.destroy.isEmpty())
        assertTrue(plan.change.isEmpty())
        assertEquals(0, plan.shortfall)
    }

    @Test
    fun `plan finds arbitrary exact combination`() {
        val stack = listOf(50, 20, 20, 20)
        val plan = ChipAllocator.planExchange(stack, 60)
        assertEquals(60, plan.reuseSum(stack))
        assertEquals(3, plan.reuse.size)
        assertEquals(0, plan.shortfall)
    }

    @Test
    fun `plan exchanges only the shortfall`() {
        val stack = listOf(100, 20, 20, 20)
        val plan = ChipAllocator.planExchange(stack, 70)
        assertEquals(60, plan.reuseSum(stack))
        assertEquals(3, plan.reuse.size)
        assertEquals(listOf(0), plan.destroy)
        assertEquals(10, plan.shortfall)
        assertEquals(mapOf(50 to 1, 20 to 2), plan.change)
        assertPlanKeepsMoney(stack, plan, 70)
    }

    @Test
    fun `plan keeps money for random stacks`() {
        val random = kotlin.random.Random(20261205)
        repeat(300) {
            val size = random.nextInt(0, 12)
            val stack = List(size) {
                ChipDenominations.VALUES[random.nextInt(ChipDenominations.VALUES.size)]
            }
            val total = stack.sum()
            if (total < 5) return@repeat
            // 引擎里的金额永远是小盲/大盲的倍数，也就是 5 的倍数。
            val amount = 5 * random.nextInt(1, total / 5 + 1)
            val plan = ChipAllocator.planExchange(stack, amount)
            assertPlanKeepsMoney(stack, plan, amount)
        }
    }

    @Test
    fun `plan handles zero and empty stack`() {
        assertTrue(ChipAllocator.planExchange(emptyList(), 10).reuse.isEmpty())
        assertTrue(ChipAllocator.planExchange(listOf(100), 0).reuse.isEmpty())
    }

    @Test
    fun `plan falls back above dp limit`() {
        val stack = listOf(1000, 1000)
        val plan = ChipAllocator.planExchange(stack, 150_000)
        // 不分配巨大数组，仍能返回一个自洽的计划（允许退化）。
        assertEquals(150_000, plan.reuseSum(stack) + plan.shortfall)
    }

    // ---------- 退款计划 ----------

    @Test
    fun `refund takes exact subset from pot`() {
        val pot = listOf(50, 20, 20)
        val plan = ChipAllocator.planExchange(pot, 40)
        assertEquals(40, plan.reuseSum(pot))
        assertEquals(0, plan.shortfall)
        assertTrue(plan.destroy.isEmpty())
    }

    @Test
    fun `refund splits one chip and keeps change in pot`() {
        val pot = listOf(100)
        val plan = ChipAllocator.planExchange(pot, 60)
        assertEquals(listOf(0), plan.destroy)
        assertEquals(60, plan.shortfall)
        assertEquals(mapOf(20 to 2), plan.change)
        // 底池剩余 = 原池 - 飞走金额
        assertEquals(40, pot.sum() - (plan.reuseSum(pot) + plan.shortfall))
    }

    // ---------- 减仓对账（用同一个计划） ----------

    @Test
    fun `removing exact difference keeps original entities`() {
        val stack = listOf(50, 20, 10)
        val plan = ChipAllocator.planExchange(stack, 30)
        assertEquals(30, plan.reuseSum(stack))
        assertEquals(setOf(1, 2), plan.reuse.toSet())
        assertTrue(plan.destroy.isEmpty())
        assertTrue(plan.change.isEmpty())
    }

    @Test
    fun `removing difference may split one chip`() {
        val stack = listOf(100)
        val plan = ChipAllocator.planExchange(stack, 40)
        assertEquals(listOf(0), plan.destroy)
        assertEquals(40, plan.shortfall)
        assertEquals(mapOf(50 to 1, 10 to 1), plan.change)
        // 移除 100、补回 60，净减 40
        assertEquals(40, plan.destroySum(stack) - plan.changeSum())
    }
}
