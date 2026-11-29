package com.hfq.holdem.engine

import kotlin.math.max
import kotlin.random.Random

/**
 * 蒙特卡洛胜率估算。
 *
 * [ranges] 可选：给每个对手一个范围下限（0..1 百分位）。
 * 采样对手底牌时会拒绝明显低于该下限的组合，从而模拟
 * “加注者范围更窄”这类信息，而不是永远假设对手随机两张牌。
 */
class MonteCarlo(private val rng: Random) {

    fun equity(
        hole: IntArray,
        board: List<Int>,
        opponents: Int,
        sims: Int,
        ranges: DoubleArray? = null,
    ): Double {
        if (opponents <= 0) return 1.0
        if (hole.size < 2) return 0.0

        val dead = BooleanArray(52)
        for (c in hole) dead[c] = true
        for (c in board) dead[c] = true

        val deck = IntArray(52 - hole.size - board.size)
        var idx = 0
        for (c in 0 until 52) {
            if (!dead[c]) deck[idx++] = c
        }

        val needBoard = 5 - board.size
        val need = needBoard + opponents * 2
        val boardCards = IntArray(5)
        for (i in board.indices) boardCards[i] = board[i]
        val hand = IntArray(7)
        // 范围判断只允许使用已知公共牌，不能偷看还没发出的牌。
        val knownBoard = board.toIntArray()
        val pctCards = IntArray(2 + knownBoard.size)

        var equity = 0.0
        repeat(sims) {
            // Partial Fisher-Yates shuffle of the unknown prefix.
            for (i in 0 until need) {
                val j = i + rng.nextInt(deck.size - i)
                val t = deck[i]
                deck[i] = deck[j]
                deck[j] = t
            }
            for (i in 0 until needBoard) {
                boardCards[board.size + i] = deck[i]
            }

            hand[0] = hole[0]
            hand[1] = hole[1]
            for (i in 0 until 5) hand[2 + i] = boardCards[i]
            val hero = HandEvaluator.score(hand)

            var better = 0
            var equal = 0
            for (o in 0 until opponents) {
                val floor = ranges?.getOrNull(o) ?: 0.0
                val base = needBoard + o * 2
                var c1: Int
                var c2: Int
                var tries = 0
                do {
                    val j1 = base + rng.nextInt(deck.size - base)
                    val t1 = deck[base]
                    deck[base] = deck[j1]
                    deck[j1] = t1
                    val j2 = base + 1 + rng.nextInt(deck.size - base - 1)
                    val t2 = deck[base + 1]
                    deck[base + 1] = deck[j2]
                    deck[j2] = t2
                    c1 = deck[base]
                    c2 = deck[base + 1]
                    tries++
                } while (
                    floor > 0.05 && tries < 5 &&
                    opponentPercentile(c1, c2, knownBoard, pctCards) < floor
                )

                hand[0] = c1
                hand[1] = c2
                val other = HandEvaluator.score(hand)
                if (other > hero) better++
                else if (other == hero) equal++
            }
            if (better == 0) {
                equity += 1.0 / (equal + 1)
            }
        }
        return equity / sims
    }

    private fun opponentPercentile(
        c1: Int,
        c2: Int,
        knownBoard: IntArray,
        scratch: IntArray,
    ): Double {
        val preflop = PreflopRanges.percentileOfCards(c1, c2)
        if (knownBoard.isEmpty()) return preflop
        scratch[0] = c1
        scratch[1] = c2
        for (i in knownBoard.indices) scratch[2 + i] = knownBoard[i]
        val made = madeHandPercentile(HandEvaluator.score(scratch))
        return max(preflop, made)
    }

    private fun madeHandPercentile(score: Int): Double = when (HandEvaluator.category(score)) {
        HandEvaluator.HIGH_CARD -> 0.10
        HandEvaluator.ONE_PAIR -> 0.38
        HandEvaluator.TWO_PAIR -> 0.68
        HandEvaluator.TRIPS -> 0.86
        HandEvaluator.STRAIGHT -> 0.91
        HandEvaluator.FLUSH -> 0.95
        HandEvaluator.FULL_HOUSE -> 0.975
        HandEvaluator.QUADS -> 0.99
        else -> 0.998
    }
}
