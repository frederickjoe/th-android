package com.hfq.holdem.engine

import kotlin.math.floor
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

    /**
     * 多人底池份额：同时计算每位在局玩家的胜率，返回值总和恒为 1。
     *
     * [holes] 只传仍在牌局中的玩家（已弃牌的不要传）；[deadCards] 传已弃牌玩家
     * 已经扣下的底牌，这些牌不会再出现在公共牌里。已发 3 张以上公共牌时直接枚举
     * 剩余公共牌，结果精确；翻牌前用 [sims] 次蒙特卡洛采样。
     * 平局按人数均分，所以各玩家份额相加一定是 100%。
     */
    fun equities(
        holes: List<IntArray>,
        board: List<Int>,
        sims: Int,
        deadCards: List<Int> = emptyList(),
    ): DoubleArray {
        val n = holes.size
        val equity = DoubleArray(n)
        if (n == 0) return equity
        if (n == 1) {
            equity[0] = 1.0
            return equity
        }
        if (holes.any { it.size < 2 } || board.size > 5) return equity

        val dead = BooleanArray(52)
        for (hole in holes) {
            for (c in hole) dead[c] = true
        }
        for (c in board) dead[c] = true
        for (c in deadCards) {
            if (c !in 0 until 52) return equity
            dead[c] = true
        }
        val unknown = IntArray(52)
        var unknownCount = 0
        for (c in 0 until 52) {
            if (!dead[c]) unknown[unknownCount++] = c
        }
        if (unknownCount != 52 - board.size - n * 2 - deadCards.size) return equity

        val fullBoard = IntArray(5)
        for (i in board.indices) fullBoard[i] = board[i]
        val scores = IntArray(n)
        val hand = IntArray(7)
        val boardStart = board.size

        fun award() {
            var best = -1
            var winners = 0
            for (i in 0 until n) {
                hand[0] = holes[i][0]
                hand[1] = holes[i][1]
                for (k in 0 until 5) hand[2 + k] = fullBoard[k]
                val score = HandEvaluator.score(hand)
                scores[i] = score
                if (score > best) {
                    best = score
                    winners = 1
                } else if (score == best) {
                    winners++
                }
            }
            val portion = 1.0 / winners
            for (i in 0 until n) {
                if (scores[i] == best) equity[i] += portion
            }
        }

        val needBoard = 5 - boardStart
        when (needBoard) {
            0 -> award()
            1 -> {
                for (i in 0 until unknownCount) {
                    fullBoard[boardStart] = unknown[i]
                    award()
                }
            }
            2 -> {
                for (i in 0 until unknownCount - 1) {
                    fullBoard[boardStart] = unknown[i]
                    for (j in i + 1 until unknownCount) {
                        fullBoard[boardStart + 1] = unknown[j]
                        award()
                    }
                }
            }
            else -> {
                val runs = sims.coerceAtLeast(1)
                repeat(runs) {
                    for (i in 0 until needBoard) {
                        val j = i + rng.nextInt(unknownCount - i)
                        val t = unknown[i]
                        unknown[i] = unknown[j]
                        unknown[j] = t
                    }
                    for (i in 0 until needBoard) {
                        fullBoard[boardStart + i] = unknown[i]
                    }
                    award()
                }
                for (i in 0 until n) equity[i] /= runs
            }
        }
        return equity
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

    companion object {
        /**
         * 把多人底池份额换算成整数百分比，并用最大余数法保证加起来正好 100。
         *
         * 直接逐项四舍五入会出现 33% + 33% + 33% = 99% 的情况，
         * 观战界面要求所有胜率之和必须是 100%，所以这里统一分配余数。
         */
        fun percentShares(shares: DoubleArray): IntArray {
            if (shares.isEmpty()) return IntArray(0)
            val total = shares.sum()
            if (total <= 0.0) return IntArray(shares.size)
            val exact = DoubleArray(shares.size) { shares[it] / total * 100.0 }
            val percent = IntArray(shares.size) { floor(exact[it]).toInt() }
            var left = 100 - percent.sum()
            val order = shares.indices.sortedByDescending { exact[it] - floor(exact[it]) }
            var k = 0
            while (left > 0) {
                percent[order[k % order.size]]++
                left--
                k++
            }
            return percent
        }
    }
}
