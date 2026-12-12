package com.hfq.holdem

import com.hfq.holdem.engine.CardUtil
import com.hfq.holdem.engine.MonteCarlo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class MonteCarloTest {

    private fun card(rank: Int, suit: Int): Int = CardUtil.card(rank, suit)

    @Test
    fun boardRoyalFlush_splitsEquityBetweenAllPlayers() {
        val board = listOf(
            card(14, CardUtil.SPADE),
            card(13, CardUtil.SPADE),
            card(12, CardUtil.SPADE),
            card(11, CardUtil.SPADE),
            card(10, CardUtil.SPADE),
        )
        val hole = intArrayOf(card(2, CardUtil.HEART), card(3, CardUtil.CLUB))
        assertEquals(
            0.5,
            MonteCarlo(Random(1)).equity(hole, board, 1, 200),
            1e-9,
        )
        assertEquals(
            0.25,
            MonteCarlo(Random(1)).equity(hole, board, 3, 200),
            1e-9,
        )
    }

    @Test
    fun royalFlushInHand_alwaysWins() {
        val hole = intArrayOf(card(14, CardUtil.SPADE), card(13, CardUtil.SPADE))
        val board = listOf(
            card(12, CardUtil.SPADE),
            card(11, CardUtil.SPADE),
            card(10, CardUtil.SPADE),
            card(2, CardUtil.DIAMOND),
            card(3, CardUtil.CLUB),
        )
        assertEquals(
            1.0,
            MonteCarlo(Random(2)).equity(hole, board, 2, 300),
            1e-9,
        )
    }

    @Test
    fun highCardOnly_isNotFavouriteHeadsUp() {
        val hole = intArrayOf(card(2, CardUtil.CLUB), card(7, CardUtil.DIAMOND))
        val board = listOf(
            card(14, CardUtil.SPADE),
            card(13, CardUtil.HEART),
            card(12, CardUtil.DIAMOND),
            card(11, CardUtil.CLUB),
            card(9, CardUtil.SPADE),
        )
        val equity = MonteCarlo(Random(3)).equity(hole, board, 1, 500)
        assertTrue("equity=$equity", equity < 0.6)
    }

    @Test
    fun tighterOpponentRange_lowersEquity() {
        // 中等对子，面对“随机牌”胜率不错，面对前 8% 的范围会明显下降。
        val hole = intArrayOf(card(13, CardUtil.SPADE), card(12, CardUtil.SPADE))
        val board = listOf(
            card(12, CardUtil.HEART),
            card(7, CardUtil.DIAMOND),
            card(2, CardUtil.CLUB),
        )
        val loose = MonteCarlo(Random(9)).equity(hole, board, 1, 1500)
        val tight = MonteCarlo(Random(9)).equity(
            hole,
            board,
            1,
            1500,
            doubleArrayOf(0.92),
        )
        assertTrue("loose=$loose tight=$tight", loose - tight > 0.02)
    }

    @Test
    fun equities_splitBoardTieBetweenAllLivePlayers() {
        val board = listOf(
            card(14, CardUtil.SPADE),
            card(13, CardUtil.SPADE),
            card(12, CardUtil.SPADE),
            card(11, CardUtil.SPADE),
            card(10, CardUtil.SPADE),
        )
        val holes = listOf(
            intArrayOf(card(2, CardUtil.HEART), card(3, CardUtil.CLUB)),
            intArrayOf(card(4, CardUtil.HEART), card(5, CardUtil.CLUB)),
            intArrayOf(card(6, CardUtil.HEART), card(7, CardUtil.CLUB)),
        )
        val shares = MonteCarlo(Random(4)).equities(holes, board, 100)
        assertEquals(1.0, shares.sum(), 1e-9)
        shares.forEach { assertEquals(1.0 / 3.0, it, 1e-9) }
    }

    @Test
    fun equities_exactOnRiverAndSumToOne() {
        val board = listOf(
            card(12, CardUtil.SPADE),
            card(11, CardUtil.SPADE),
            card(10, CardUtil.SPADE),
            card(2, CardUtil.DIAMOND),
            card(3, CardUtil.CLUB),
        )
        val hero = intArrayOf(card(14, CardUtil.SPADE), card(13, CardUtil.SPADE))
        val villain = intArrayOf(card(14, CardUtil.HEART), card(14, CardUtil.CLUB))
        val shares = MonteCarlo(Random(5)).equities(listOf(hero, villain), board, 100)
        assertEquals(1.0, shares.sum(), 1e-9)
        assertEquals(1.0, shares[0], 1e-9)
        assertEquals(0.0, shares[1], 1e-9)
    }

    @Test
    fun equities_foldedCardsAreDeadAndCannotHitTheBoard() {
        val board = listOf(
            card(14, CardUtil.SPADE),
            card(13, CardUtil.SPADE),
            card(12, CardUtil.SPADE),
            card(11, CardUtil.SPADE),
            card(2, CardUtil.DIAMOND),
        )
        val hero = intArrayOf(card(10, CardUtil.SPADE), card(3, CardUtil.CLUB))
        val villain = intArrayOf(card(14, CardUtil.HEART), card(14, CardUtil.CLUB))
        val folded = listOf(card(3, CardUtil.HEART), card(3, CardUtil.DIAMOND))
        val shares = MonteCarlo(Random(6)).equities(
            listOf(hero, villain),
            board,
            100,
            folded,
        )
        assertEquals(1.0, shares.sum(), 1e-9)
        assertEquals(1.0, shares[0], 1e-9)
        assertEquals(0.0, shares[1], 1e-9)
    }

    @Test
    fun equities_preflopSharesSumToOne() {        val hero = intArrayOf(card(14, CardUtil.SPADE), card(14, CardUtil.HEART))
        val villain = intArrayOf(card(13, CardUtil.SPADE), card(13, CardUtil.HEART))
        val shares = MonteCarlo(Random(7)).equities(listOf(hero, villain), emptyList(), 2000)
        assertEquals(1.0, shares.sum(), 1e-9)
        assertTrue("hero=${shares[0]}", shares[0] in 0.75..0.90)
    }

    @Test
    fun percentShares_alwaysAddUpTo100() {
        val thirds = MonteCarlo.percentShares(doubleArrayOf(1.0 / 3, 1.0 / 3, 1.0 / 3))
        assertEquals(100, thirds.sum())
        thirds.forEach { assertTrue("p=$it", it == 33 || it == 34) }

        val uneven = MonteCarlo.percentShares(
            doubleArrayOf(0.7777, 0.1111, 0.1112),
        )
        assertEquals(100, uneven.sum())
        assertEquals(78, uneven[0])

        val zeros = MonteCarlo.percentShares(DoubleArray(4))
        assertEquals(0, zeros.sum())
    }
}
