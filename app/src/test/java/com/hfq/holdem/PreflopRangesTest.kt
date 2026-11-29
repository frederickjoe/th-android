package com.hfq.holdem

import com.hfq.holdem.engine.CardUtil
import com.hfq.holdem.engine.PreflopRanges
import org.junit.Assert.assertTrue
import org.junit.Test

class PreflopRangesTest {

    private fun card(rank: Int, suit: Int): Int = CardUtil.card(rank, suit)

    @Test
    fun strongHandsRankAboveWeakHands() {
        val aa = PreflopRanges.percentile(
            intArrayOf(card(14, CardUtil.SPADE), card(14, CardUtil.HEART)),
        )
        val kk = PreflopRanges.percentile(
            intArrayOf(card(13, CardUtil.SPADE), card(13, CardUtil.HEART)),
        )
        val aks = PreflopRanges.percentile(
            intArrayOf(card(14, CardUtil.SPADE), card(13, CardUtil.SPADE)),
        )
        val ako = PreflopRanges.percentile(
            intArrayOf(card(14, CardUtil.SPADE), card(13, CardUtil.HEART)),
        )
        val seventyTwo = PreflopRanges.percentile(
            intArrayOf(card(7, CardUtil.SPADE), card(2, CardUtil.HEART)),
        )

        assertTrue("AA=$aa", aa > 0.99)
        assertTrue("AA=$aa KK=$kk", aa > kk)
        assertTrue("AKs=$aks AKo=$ako", aks > ako)
        assertTrue("AKo=$ako 72o=$seventyTwo", ako > seventyTwo)
        assertTrue("72o=$seventyTwo", seventyTwo < 0.05)
    }

    @Test
    fun openThresholdTightensInEarlyPosition() {
        val early = PreflopRanges.openThreshold(5)
        val middle = PreflopRanges.openThreshold(2)
        val blind = PreflopRanges.openThreshold(0)
        assertTrue("early=$early", early > 0.80)
        assertTrue("early=$early middle=$middle", early > middle)
        assertTrue("middle=$middle blind=$blind", middle > blind)
    }
}
