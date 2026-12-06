package com.hfq.holdem.engine

import com.hfq.holdem.R
import com.hfq.holdem.i18n.tr

/**
 * Generic 5-7 card poker hand evaluator.
 *
 * The score packs the category in the top 4 bits and up to five rank
 * kickers, four bits each. Larger score == stronger hand.
 */
object HandEvaluator {
    const val HIGH_CARD = 0
    const val ONE_PAIR = 1
    const val TWO_PAIR = 2
    const val TRIPS = 3
    const val STRAIGHT = 4
    const val FLUSH = 5
    const val FULL_HOUSE = 6
    const val QUADS = 7
    const val STRAIGHT_FLUSH = 8

    private fun encode(cat: Int, a: Int = 0, b: Int = 0, c: Int = 0, d: Int = 0, e: Int = 0): Int {
        return (cat shl 20) or (a shl 16) or (b shl 12) or (c shl 8) or (d shl 4) or e
    }

    private fun straightHigh(mask: Int): Int {
        for (high in 14 downTo 5) {
            var ok = true
            for (k in 0 until 5) {
                if ((mask and (1 shl (high - k))) == 0) {
                    ok = false
                    break
                }
            }
            if (ok) return high
        }
        // Wheel: A-2-3-4-5
        val wheel = (1 shl 14) or (1 shl 5) or (1 shl 4) or (1 shl 3) or (1 shl 2)
        if ((mask and wheel) == wheel) return 5
        return 0
    }

    private fun fillTop(
        cnt: IntArray,
        ex1: Int,
        ex2: Int,
        ex3: Int,
        out: IntArray,
        max: Int,
    ) {
        var k = 0
        for (r in 14 downTo 2) {
            if (k >= max) break
            if (r == ex1 || r == ex2 || r == ex3 || cnt[r] == 0) continue
            out[k++] = r
        }
        while (k < max) out[k++] = 0
    }

    /** Evaluates 5, 6 or 7 cards. */
    fun score(cards: IntArray): Int {
        val cnt = IntArray(15)
        var s0 = 0
        var s1 = 0
        var s2 = 0
        var s3 = 0
        var rankMask = 0
        for (id in cards) {
            val r = id / 4 + 2
            val s = id % 4
            cnt[r]++
            rankMask = rankMask or (1 shl r)
            when (s) {
                0 -> s0++
                1 -> s1++
                2 -> s2++
                else -> s3++
            }
        }

        var flushSuit = -1
        if (s0 >= 5) flushSuit = 0
        if (s1 >= 5) flushSuit = 1
        if (s2 >= 5) flushSuit = 2
        if (s3 >= 5) flushSuit = 3

        if (flushSuit >= 0) {
            var flushMask = 0
            for (id in cards) {
                if (id % 4 == flushSuit) flushMask = flushMask or (1 shl (id / 4 + 2))
            }
            val sfHigh = straightHigh(flushMask)
            if (sfHigh > 0) return encode(STRAIGHT_FLUSH, sfHigh)
        }

        var quad = 0
        for (r in 14 downTo 2) {
            if (cnt[r] == 4) {
                quad = r
                break
            }
        }
        if (quad > 0) {
            val top = IntArray(5)
            fillTop(cnt, quad, 0, 0, top, 1)
            return encode(QUADS, quad, top[0])
        }

        var trip1 = 0
        var trip2 = 0
        var pair1 = 0
        var pair2 = 0
        var pair3 = 0
        for (r in 14 downTo 2) {
            when {
                cnt[r] == 3 -> {
                    if (trip1 == 0) trip1 = r else if (trip2 == 0) trip2 = r
                }
                cnt[r] == 2 -> {
                    if (pair1 == 0) pair1 = r
                    else if (pair2 == 0) pair2 = r
                    else if (pair3 == 0) pair3 = r
                }
            }
        }

        if (trip1 > 0 && (trip2 > 0 || pair1 > 0)) {
            val pair = if (trip2 > pair1) trip2 else pair1
            return encode(FULL_HOUSE, trip1, pair)
        }

        if (flushSuit >= 0) {
            val top = IntArray(5)
            var k = 0
            for (r in 14 downTo 2) {
                if (k >= 5) break
                for (id in cards) {
                    if (id / 4 + 2 == r && id % 4 == flushSuit) {
                        top[k++] = r
                        break
                    }
                }
            }
            return encode(FLUSH, top[0], top[1], top[2], top[3], top[4])
        }

        val sh = straightHigh(rankMask)
        if (sh > 0) return encode(STRAIGHT, sh)

        if (trip1 > 0) {
            val top = IntArray(5)
            fillTop(cnt, trip1, 0, 0, top, 2)
            return encode(TRIPS, trip1, top[0], top[1])
        }

        if (pair1 > 0 && pair2 > 0) {
            val top = IntArray(5)
            fillTop(cnt, pair1, pair2, 0, top, 1)
            return encode(TWO_PAIR, pair1, pair2, top[0])
        }

        if (pair1 > 0) {
            val top = IntArray(5)
            fillTop(cnt, pair1, 0, 0, top, 3)
            return encode(ONE_PAIR, pair1, top[0], top[1], top[2])
        }

        val top = IntArray(5)
        fillTop(cnt, 0, 0, 0, top, 5)
        return encode(HIGH_CARD, top[0], top[1], top[2], top[3], top[4])
    }

    fun category(score: Int): Int = score ushr 20

    private fun scoreRank(score: Int, index: Int): Int =
        (score ushr (16 - index * 4)) and 0xF

    private fun rankName(rank: Int): String = when (rank) {
        11 -> "J"
        12 -> "Q"
        13 -> "K"
        14 -> "A"
        else -> rank.toString()
    }

    /** Human-readable hand name including the ranks that decide the comparison. */
    fun describe(score: Int): String {
        val a = scoreRank(score, 0)
        val b = scoreRank(score, 1)
        return when (category(score)) {
            HIGH_CARD -> tr(R.string.eval_high_card, rankName(a))
            ONE_PAIR -> tr(R.string.eval_pair, rankName(a), rankName(b))
            TWO_PAIR -> tr(R.string.eval_two_pair, rankName(a), rankName(b))
            TRIPS -> tr(R.string.eval_three_kind, rankName(a))
            STRAIGHT -> tr(R.string.eval_straight, rankName(a))
            FLUSH -> tr(R.string.eval_flush, rankName(a))
            FULL_HOUSE -> tr(R.string.eval_full_house, rankName(a), rankName(b))
            QUADS -> tr(R.string.eval_four_kind, rankName(a), rankName(b))
            else -> if (a == 14) tr(R.string.eval_royal_flush)
            else tr(R.string.eval_straight_flush, rankName(a))
        }
    }

    fun categoryName(score: Int): String = when (category(score)) {
        HIGH_CARD -> tr(R.string.eval_high_card_short)
        ONE_PAIR -> tr(R.string.eval_pair_short)
        TWO_PAIR -> tr(R.string.eval_two_pair_short)
        TRIPS -> tr(R.string.eval_three_kind_short)
        STRAIGHT -> tr(R.string.eval_straight_short)
        FLUSH -> tr(R.string.eval_flush_short)
        FULL_HOUSE -> tr(R.string.eval_full_house_short)
        QUADS -> tr(R.string.eval_four_kind_short)
        else -> tr(R.string.eval_straight_flush_short)
    }

    /** Returns the best five cards of a 5-7 card hand, for highlighting. */
    fun bestFive(cards: IntArray): IntArray {
        val n = cards.size
        if (n <= 5) return cards.copyOf()
        var bestScore = -1
        var best: IntArray? = null
        for (a in 0..n - 5) {
            for (b in a + 1..n - 4) {
                for (c in b + 1..n - 3) {
                    for (d in c + 1..n - 2) {
                        for (e in d + 1..n - 1) {
                            val hand = intArrayOf(cards[a], cards[b], cards[c], cards[d], cards[e])
                            val s = score(hand)
                            if (s > bestScore) {
                                bestScore = s
                                best = hand
                            }
                        }
                    }
                }
            }
        }
        return best ?: cards.copyOf()
    }
}
