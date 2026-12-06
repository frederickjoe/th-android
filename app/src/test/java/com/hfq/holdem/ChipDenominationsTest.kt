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
        assertEquals(mapOf(1000 to 1), ChipDenominations.decompose(1000))
    }

    @Test
    fun decomposeKeepsExactAmount() {
        val chips = ChipDenominations.decompose(1500)
        assertEquals(1500, ChipDenominations.total(chips))
        // 1500 = 1000 + 500，两枚。
        assertEquals(2, chips.values.sum())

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
    fun spreadRespectsSmallBlindMinimum() {
        // 小盲 10：初始筹码堆里不应该再有 5。
        for (amount in listOf(500, 1000, 2000, 5000)) {
            val chips = ChipDenominations.spread(amount, ChipDenominations.minChipFor(10))
            assertEquals(amount, ChipDenominations.total(chips))
            assertTrue("小盲 10 时不应出现 5：$chips", (chips[5] ?: 0) == 0)
        }
        // 小盲 50：只用 50/100/500。
        val sb50 = ChipDenominations.spread(1000, ChipDenominations.minChipFor(50))
        assertEquals(1000, ChipDenominations.total(sb50))
        assertTrue(sb50.keys.all { it >= 50 })
    }

    @Test
    fun minChipFallsBackToFiveWhenSmallBlindHasNoChip() {
        // 25 没有对应面额，只能靠 5/10/20 凑，最小面额仍是 5。
        assertEquals(5, ChipDenominations.minChipFor(25))
        assertEquals(10, ChipDenominations.minChipFor(10))
        assertEquals(5, ChipDenominations.minChipFor(5))
        assertEquals(50, ChipDenominations.minChipFor(50))
        val chips = ChipDenominations.spread(1000, ChipDenominations.minChipFor(25))
        assertEquals(1000, ChipDenominations.total(chips))
        assertTrue("小盲 25 时需要 5 来凑 25：$chips", (chips[5] ?: 0) > 0)
    }

    @Test
    fun largeStacksUseThousandsAndCanBeCompacted() {
        // 20,000 = 20 枚 1000，兑完不超过 4 摞 x 10 枚。
        val big = ChipDenominations.decomposeMin(20000, 10)
        assertEquals(20000, ChipDenominations.total(big))
        assertTrue(big.values.sum() <= 40)
        assertTrue((big[1000] ?: 0) >= 20)
    }

    @Test
    fun capForScalesWithTableSize() {
        // 赢光全桌要压进 3 摞（30 枚）：取 >= 全桌筹码 / 30 的最小标准面额。
        // 2×500 = 1000 / 30 = 33.3 -> 50
        assertEquals(50, ChipDenominations.capFor(2, 500))
        // 3×500 = 1500 / 30 = 50 -> 50
        assertEquals(50, ChipDenominations.capFor(3, 500))
        // 4×1000 = 4000 / 30 = 133.3 -> 500
        assertEquals(500, ChipDenominations.capFor(4, 1000))
        // 6×1000 = 6000 / 30 = 200 -> 500
        assertEquals(500, ChipDenominations.capFor(6, 1000))
        // 9×1000 = 9000 / 30 = 300 -> 500
        assertEquals(500, ChipDenominations.capFor(9, 1000))
        // 6×5000 = 30000 / 30 = 1000 -> 1000
        assertEquals(1000, ChipDenominations.capFor(6, 5000))
        // 7×5000 = 35000 / 30 = 1167，标准面额不够时封顶 1000（允许超过 3 摞）
        assertEquals(1000, ChipDenominations.capFor(7, 5000))
        assertEquals(1000, ChipDenominations.capFor(9, 5000))
    }

    @Test
    fun capForTableMatchesFullTable() {
        // 大厅可选的 2~9 人 × 500/1000/2000/5000 起始筹码，整张表锁定。
        val chips = intArrayOf(500, 1000, 2000, 5000)
        val expected = arrayOf(
            intArrayOf(50, 100, 500, 500),      // 2 人
            intArrayOf(50, 100, 500, 500),      // 3 人
            intArrayOf(100, 500, 500, 1000),    // 4 人
            intArrayOf(100, 500, 500, 1000),    // 5 人
            intArrayOf(100, 500, 500, 1000),    // 6 人
            intArrayOf(500, 500, 500, 1000),    // 7 人
            intArrayOf(500, 500, 1000, 1000),   // 8 人
            intArrayOf(500, 500, 1000, 1000),   // 9 人
        )
        for (p in 2..9) {
            for ((i, c) in chips.withIndex()) {
                assertEquals(
                    "$p 人 × $c",
                    expected[p - 2][i],
                    ChipDenominations.capFor(p, c),
                )
            }
        }
    }

    @Test
    fun cappedDecomposeNeverExceedsMaxValue() {
        val chips = ChipDenominations.decompose(500, 20)
        assertEquals(500, ChipDenominations.total(chips))
        assertTrue("不应出现大于 20 的筹码：$chips", chips.keys.all { it <= 20 })
        assertEquals(25, chips[20])
    }

    @Test
    fun cappedSpreadKeepsAmountAndRespectsRange() {
        val chips = ChipDenominations.spread(500, minValue = 10, maxValue = 20)
        assertEquals(500, ChipDenominations.total(chips))
        assertTrue("面额应在 10..20：$chips", chips.keys.all { it in 10..20 })
        val min = ChipDenominations.decomposeMin(1000, minValue = 10, maxValue = 20)
        assertEquals(1000, ChipDenominations.total(min))
        assertTrue("换大筹码也不超过 20：$min", min.keys.all { it <= 20 })
    }

    @Test
    fun enginePotChipsRespectConfiguredMax() {
        val config = com.hfq.holdem.engine.RoomConfig(
            playerCount = 2,
            startingChips = 500,
            smallBlind = 10,
            bigBlind = 20,
            difficulty = com.hfq.holdem.engine.Difficulty.EASY,
            maxChip = 20,
        )
        val engine = com.hfq.holdem.engine.GameEngine(config)
        assertTrue(engine.startHand())
        var guard = 0
        while (engine.phase != com.hfq.holdem.engine.Phase.HAND_OVER && guard++ < 500) {
            when (engine.phase) {
                com.hfq.holdem.engine.Phase.BETTING ->
                    engine.applyAction(engine.toAct, com.hfq.holdem.engine.Action.Call)
                com.hfq.holdem.engine.Phase.ADVANCE -> engine.advanceStreet()
                else -> break
            }
        }
        assertTrue("底池筹码不应超过本局最大面额：${engine.potChips}", engine.potChips.keys.all { it <= 20 })
    }

    @Test
    fun decomposeMinKeepsAmountExact() {
        val sb10 = ChipDenominations.decomposeMin(1000, 10)
        assertEquals(1000, ChipDenominations.total(sb10))
        assertEquals(0, sb10[5] ?: 0)
        // 无法用 >=50 凑整时退回完整面额，总额不能少。
        val odd = ChipDenominations.decomposeMin(975, 50)
        assertEquals(975, ChipDenominations.total(odd))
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
