package com.hfq.holdem

import com.hfq.holdem.engine.ChipDenominations
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChipDenominationsTest {

    @Test
    fun sameAmountAlwaysUsesSameChips() {
        assertEquals(mapOf(100 to 1), ChipDenominations.decompose(100))
        assertEquals(mapOf(100 to 1), ChipDenominations.decompose(100))
        assertEquals(mapOf(5 to 1), ChipDenominations.decompose(5))
        assertEquals(mapOf(100 to 2), ChipDenominations.decompose(200))
        assertEquals(mapOf(500 to 1), ChipDenominations.decompose(500))
        assertEquals(mapOf(500 to 1, 100 to 1), ChipDenominations.decompose(600))
    }

    @Test
    fun decomposeKeepsExactAmount() {
        val chips = ChipDenominations.decompose(1500)
        assertEquals(1500, ChipDenominations.total(chips))
        assertEquals(3, chips.values.sum())

        // 2010 以前会被 4 枚上限截成 2000，少掉 10。
        val odd = ChipDenominations.decompose(2010)
        assertEquals(2010, ChipDenominations.total(odd))
    }

    @Test
    fun sampleCapsChipCountForAnimation() {
        val sample = ChipDenominations.sample(1500)
        assertEquals(1500, ChipDenominations.total(sample))
        assertTrue(sample.values.sum() <= 4)

        assertTrue(ChipDenominations.sample(2010).values.sum() <= 4)
    }

    @Test
    fun addAndRemoveKeepPotCompositionConsistent() {
        val pot = linkedMapOf<Int, Int>()
        ChipDenominations.add(pot, ChipDenominations.decompose(100))
        ChipDenominations.add(pot, ChipDenominations.decompose(50))
        assertEquals(150, ChipDenominations.total(pot))

        ChipDenominations.remove(pot, ChipDenominations.decompose(50))
        assertEquals(100, ChipDenominations.total(pot))
        assertEquals(mapOf(100 to 1), pot)
    }

    @Test
    fun spreadInitialStackUsesEveryDenomination() {
        val chips = ChipDenominations.spread(1000)
        assertEquals(1000, ChipDenominations.total(chips))
        // 1000 不要再是两枚 500，而是各面额都有。
        assertTrue("应至少覆盖 5 个面额：$chips", chips.size >= 5)
        assertEquals(1, chips[500])
        assertTrue(chips.values.sum() > 4)
    }

    @Test
    fun spreadKeepsAmountExactForCommonStacks() {
        for (amount in listOf(500, 1000, 2000, 5000)) {
            val chips = ChipDenominations.spread(amount)
            assertEquals("$amount 拆分后总额必须一致：$chips", amount, ChipDenominations.total(chips))
        }
    }

    @Test
    fun spreadFallsBackForTinyStacks() {
        assertEquals(40, ChipDenominations.total(ChipDenominations.spread(40)))
        assertEquals(5, ChipDenominations.total(ChipDenominations.spread(5)))
    }
}
