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
}
