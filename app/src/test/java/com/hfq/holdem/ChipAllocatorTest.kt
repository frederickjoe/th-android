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
}
