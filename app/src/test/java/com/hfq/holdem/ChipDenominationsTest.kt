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
}
