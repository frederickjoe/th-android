package com.hfq.holdem

import com.hfq.holdem.engine.CardUtil
import com.hfq.holdem.engine.HandEvaluator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HandEvaluatorTest {

    private fun card(text: String): Int {
        val rank = when (text[0]) {
            'A' -> 14
            'K' -> 13
            'Q' -> 12
            'J' -> 11
            'T' -> 10
            else -> text[0] - '0'
        }
        val suit = when (text[1]) {
            's' -> CardUtil.SPADE
            'h' -> CardUtil.HEART
            'd' -> CardUtil.DIAMOND
            else -> CardUtil.CLUB
        }
        return CardUtil.card(rank, suit)
    }

    private fun hand(text: String): IntArray = text.trim().split(" ").map(::card).toIntArray()

    @Test
    fun categoriesAndOrdering() {
        val royal = HandEvaluator.score(hand("As Ks Qs Js Ts 2h 3d"))
        val quads = HandEvaluator.score(hand("9h 9s 9d 9c Ks 2h 3d"))
        val fullHouse = HandEvaluator.score(hand("Kh Ks Kd 2c 2s 7h 8d"))
        val flush = HandEvaluator.score(hand("Ah Jh 8h 5h 2h Ks Qd"))
        val straight = HandEvaluator.score(hand("9h 8s 7d 6c 5s Ah Kd"))
        val trips = HandEvaluator.score(hand("Qh Qs Qd 9c 5s 2h 3d"))
        val twoPair = HandEvaluator.score(hand("Jh Js 4d 4c 9s 2h 3d"))
        val pair = HandEvaluator.score(hand("Th Ts 8d 5c 3s 2h 4d"))
        val high = HandEvaluator.score(hand("Ah Js 8d 6c 3s 2h 4d"))

        assertEquals(HandEvaluator.STRAIGHT_FLUSH, HandEvaluator.category(royal))
        assertEquals(HandEvaluator.QUADS, HandEvaluator.category(quads))
        assertEquals(HandEvaluator.FULL_HOUSE, HandEvaluator.category(fullHouse))
        assertEquals(HandEvaluator.FLUSH, HandEvaluator.category(flush))
        assertEquals(HandEvaluator.STRAIGHT, HandEvaluator.category(straight))
        assertEquals(HandEvaluator.TRIPS, HandEvaluator.category(trips))
        assertEquals(HandEvaluator.TWO_PAIR, HandEvaluator.category(twoPair))
        assertEquals(HandEvaluator.ONE_PAIR, HandEvaluator.category(pair))
        assertEquals(HandEvaluator.HIGH_CARD, HandEvaluator.category(high))

        assertTrue(royal > quads)
        assertTrue(quads > fullHouse)
        assertTrue(fullHouse > flush)
        assertTrue(flush > straight)
        assertTrue(straight > trips)
        assertTrue(trips > twoPair)
        assertTrue(twoPair > pair)
        assertTrue(pair > high)
    }

    @Test
    fun wheelStraightAndSteelWheel() {
        val wheel = HandEvaluator.score(hand("Ah 2s 3d 4c 5s Kd Qh"))
        assertEquals(HandEvaluator.STRAIGHT, HandEvaluator.category(wheel))

        val sixHigh = HandEvaluator.score(hand("2s 3d 4c 5s 6h Kd Qh"))
        assertTrue(sixHigh > wheel)

        val steelWheel = HandEvaluator.score(hand("Ah 2h 3h 4h 5h Ks Qd"))
        assertEquals(HandEvaluator.STRAIGHT_FLUSH, HandEvaluator.category(steelWheel))
    }

    @Test
    fun kickersBreakTies() {
        val aceKicker = HandEvaluator.score(hand("9h 9s Ah 5c 3d 2s 7h"))
        val kingKicker = HandEvaluator.score(hand("9h 9s Kh 5c 3d 2s 7h"))
        assertTrue(aceKicker > kingKicker)

        val twoPairAce = HandEvaluator.score(hand("Jh Js 4d 4c As 2h 3d"))
        val twoPairKing = HandEvaluator.score(hand("Jh Js 4d 4c Ks 2h 3d"))
        assertTrue(twoPairAce > twoPairKing)
    }

    @Test
    fun bestFivePicksWinningCards() {
        val cards = hand("As Ks Qs Js Ts 9h 8d")
        val best = HandEvaluator.bestFive(cards).toSet()
        assertEquals(
            setOf(card("As"), card("Ks"), card("Qs"), card("Js"), card("Ts")),
            best,
        )
    }

    @Test
    fun describesDecidingRanks() {
        assertEquals(
            "皇家同花顺",
            HandEvaluator.describe(HandEvaluator.score(hand("As Ks Qs Js Ts 2h 3d"))),
        )
        assertEquals(
            "四条9带K",
            HandEvaluator.describe(HandEvaluator.score(hand("9h 9s 9d 9c Ks 2h 3d"))),
        )
        assertEquals(
            "葫芦K带2",
            HandEvaluator.describe(HandEvaluator.score(hand("Kh Ks Kd 2c 2s 7h 8d"))),
        )
        assertEquals(
            "同花A高",
            HandEvaluator.describe(HandEvaluator.score(hand("Ah Jh 8h 5h 2h Ks Qd"))),
        )
        assertEquals(
            "顺子9高",
            HandEvaluator.describe(HandEvaluator.score(hand("9h 8s 7d 6c 5s Ah Kd"))),
        )
        assertEquals(
            "三条Q",
            HandEvaluator.describe(HandEvaluator.score(hand("Qh Qs Qd 9c 5s 2h 3d"))),
        )
        assertEquals(
            "两对J·4",
            HandEvaluator.describe(HandEvaluator.score(hand("Jh Js 4d 4c 9s 2h 3d"))),
        )
        assertEquals(
            "一对10·8踢",
            HandEvaluator.describe(HandEvaluator.score(hand("Th Ts 8d 5c 3s 2h 4d"))),
        )
        assertEquals(
            "高牌A",
            HandEvaluator.describe(HandEvaluator.score(hand("Ah Js 8d 6c 3s 2h 4d"))),
        )
        assertEquals(
            "顺子5高",
            HandEvaluator.describe(HandEvaluator.score(hand("Ah 2s 3d 4c 5s Kd Qh"))),
        )
    }

    @Test
    fun splitWhenBoardPlays() {
        val board = "Ah Kh Qh Jh Th"
        val a = HandEvaluator.score(hand("$board 2s 3d"))
        val b = HandEvaluator.score(hand("$board 4c 5s"))
        assertEquals(a, b)
    }
}
