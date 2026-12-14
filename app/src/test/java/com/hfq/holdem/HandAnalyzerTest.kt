package com.hfq.holdem

import com.hfq.holdem.engine.CardUtil
import com.hfq.holdem.engine.HandAnalyzer
import com.hfq.holdem.engine.HandEvaluator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HandAnalyzerTest {

    private val spade = CardUtil.SPADE
    private val heart = CardUtil.HEART
    private val diamond = CardUtil.DIAMOND
    private val club = CardUtil.CLUB

    private fun c(rank: Int, suit: Int): Int = CardUtil.card(rank, suit)

    @Test
    fun detectsNutFlushDraw() {
        val read = HandAnalyzer.read(
            intArrayOf(c(14, spade), c(2, spade)),
            listOf(c(13, spade), c(7, spade), c(3, heart)),
        )
        assertTrue(read.flushDraw)
        assertTrue(read.nutFlushDraw)
        assertFalse(read.straightDraw)
    }

    @Test
    fun detectsOpenEndedStraightDraw() {
        val read = HandAnalyzer.read(
            intArrayOf(c(9, club), c(8, diamond)),
            listOf(c(7, heart), c(6, spade), c(2, club)),
        )
        assertTrue(read.openEnded)
        assertTrue(read.straightDraw)
        assertFalse(read.gutshot)
    }

    @Test
    fun detectsGutshot() {
        val read = HandAnalyzer.read(
            intArrayOf(c(9, club), c(5, diamond)),
            listOf(c(7, heart), c(6, spade), c(13, club)),
        )
        assertTrue(read.gutshot)
        assertTrue(read.straightDraw)
        assertFalse(read.openEnded)
    }

    @Test
    fun wheelDrawCountsAsGutshot() {
        val read = HandAnalyzer.read(
            intArrayOf(c(14, club), c(4, diamond)),
            listOf(c(2, heart), c(3, spade), c(13, club)),
        )
        assertTrue(read.gutshot)
    }

    @Test
    fun recognizesOverpairAndTopPair() {
        val overpair = HandAnalyzer.read(
            intArrayOf(c(14, club), c(14, diamond)),
            listOf(c(13, heart), c(9, spade), c(3, club)),
        )
        assertTrue(overpair.overpair)
        assertTrue(overpair.strongMade)

        val topPair = HandAnalyzer.read(
            intArrayOf(c(14, club), c(13, diamond)),
            listOf(c(13, heart), c(9, spade), c(3, club)),
        )
        assertTrue(topPair.topPair)
        assertTrue(topPair.strongMade)
    }

    @Test
    fun recognizesSetAndAvoidsRecountingStraight() {
        val set = HandAnalyzer.read(
            intArrayOf(c(7, club), c(7, diamond)),
            listOf(c(7, heart), c(9, spade), c(3, club)),
        )
        assertEquals(HandEvaluator.TRIPS, set.category)
        assertTrue(set.strongMade)

        val straight = HandAnalyzer.read(
            intArrayOf(c(9, club), c(8, diamond)),
            listOf(c(7, heart), c(6, spade), c(5, club)),
        )
        assertEquals(HandEvaluator.STRAIGHT, straight.category)
        assertFalse(straight.straightDraw)
        assertEquals(0, straight.outs)
    }

    @Test
    fun combinationDrawKeepsFlushAndStraight() {
        val read = HandAnalyzer.read(
            intArrayOf(c(11, spade), c(10, spade)),
            listOf(c(9, spade), c(8, spade), c(2, heart)),
        )
        assertTrue(read.flushDraw)
        assertTrue(read.openEnded)
        assertTrue(read.comboDraw)
    }

    @Test
    fun wetBoardIsWetterThanDryRainbow() {
        val dry = HandAnalyzer.boardTexture(listOf(c(13, heart), c(7, diamond), c(2, club)))
        val wet = HandAnalyzer.boardTexture(listOf(c(13, spade), c(9, spade), c(3, spade)))
        assertFalse(dry.monotone)
        assertTrue(wet.monotone)
        assertTrue(wet.wetness > dry.wetness + 0.25)
    }

    @Test
    fun riverHasNoDrawsAndNutBlockerScoresHigh() {
        val read = HandAnalyzer.read(
            intArrayOf(c(14, spade), c(2, diamond)),
            listOf(c(13, spade), c(9, spade), c(3, spade), c(7, spade), c(2, club)),
        )
        assertEquals(HandEvaluator.FLUSH, read.category)
        assertFalse(read.flushDraw)
        assertFalse(read.straightDraw)
        assertEquals(0, read.outs)
        assertTrue("blocker=${read.blockerScore}", read.blockerScore >= 0.35)
    }
}
