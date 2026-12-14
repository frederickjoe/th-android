package com.hfq.holdem.engine

import kotlin.math.max
import kotlin.math.min

/** 公共牌面的干湿/连接度，供高手 AI 选择下注尺度。 */
data class BoardTexture(
    val paired: Boolean,
    val monotone: Boolean,
    val twoTone: Boolean,
    val connected: Boolean,
    val highCard: Int,
    /** 0 = 极干（K72 彩虹），1 = 极湿（同花连张）。 */
    val wetness: Double,
)

/**
 * 当前手牌的结构化读牌结果。
 *
 * 这里只做「看牌」：成牌类别、相对牌力、听牌、补张数、阻断牌和牌面结构。
 * 具体下注/弃牌频率仍由 [BotBrain] 决定，高手难度才会使用这些信息。
 */
data class HandRead(
    val category: Int,
    val topPair: Boolean,
    val overpair: Boolean,
    val strongMade: Boolean,
    /** 成牌相对强度，0..1，已经考虑顶对踢脚、超对等细节。 */
    val relativeStrength: Double,
    val flushDraw: Boolean,
    val nutFlushDraw: Boolean,
    val openEnded: Boolean,
    val gutshot: Boolean,
    val straightDraw: Boolean,
    val overcards: Int,
    /** 还能听出的补张数（河牌为 0），用于半诈唬频率。 */
    val outs: Int,
    /** 阻断牌强度，0..1；河牌用坚果花阻断牌诈唬时更有底气。 */
    val blockerScore: Double,
    val texture: BoardTexture,
    /** 成牌很强但牌面很湿，容易被反超，需要下大注保护。 */
    val vulnerable: Boolean,
) {
    val comboDraw: Boolean get() = flushDraw && straightDraw
}

object HandAnalyzer {

    fun read(hole: IntArray, board: List<Int>): HandRead {
        require(hole.size >= 2) { "need two hole cards" }
        val texture = boardTexture(board)
        if (board.size < 3) {
            return HandRead(
                category = HandEvaluator.HIGH_CARD,
                topPair = false,
                overpair = false,
                strongMade = false,
                relativeStrength = 0.0,
                flushDraw = false,
                nutFlushDraw = false,
                openEnded = false,
                gutshot = false,
                straightDraw = false,
                overcards = 0,
                outs = 0,
                blockerScore = 0.0,
                texture = texture,
                vulnerable = false,
            )
        }

        val cards = IntArray(hole.size + board.size)
        hole.copyInto(cards)
        board.forEachIndexed { i, c -> cards[hole.size + i] = c }
        val score = HandEvaluator.score(cards)
        val category = HandEvaluator.category(score)

        val holeRanks = hole.map { CardUtil.rank(it) }
        val boardRanks = board.map { CardUtil.rank(it) }
        val boardMax = boardRanks.maxOrNull() ?: 0
        val boardCounts = IntArray(15)
        boardRanks.forEach { boardCounts[it]++ }
        val holeCounts = IntArray(15)
        holeRanks.forEach { holeCounts[it]++ }

        val pocketPair = holeRanks[0] == holeRanks[1]
        val holePairRank = (2..14)
            .filter { holeCounts[it] > 0 && boardCounts[it] > 0 }
            .maxOrNull() ?: 0
        val topPair = holePairRank == boardMax && boardMax > 0
        val overpair = pocketPair && holeRanks[0] > boardMax
        val kicker = holeRanks.filter { it != holePairRank }.maxOrNull() ?: 0
        val strongMade = category >= HandEvaluator.TWO_PAIR ||
            overpair ||
            (topPair && kicker >= 10) ||
            (holePairRank >= boardMax - 1 && kicker >= 12)

        val relativeStrength = relativeStrength(category, overpair, topPair, holePairRank, boardMax, kicker)
        val river = board.size >= 5

        var flushDraw = false
        var nutFlushDraw = false
        if (!river && category < HandEvaluator.FLUSH) {
            val boardSuits = IntArray(4)
            board.forEach { boardSuits[CardUtil.suit(it)]++ }
            val holeSuits = IntArray(4)
            hole.forEach { holeSuits[CardUtil.suit(it)]++ }
            for (suit in 0..3) {
                if (holeSuits[suit] > 0 && boardSuits[suit] + holeSuits[suit] == 4) {
                    flushDraw = true
                    if (hole.any { CardUtil.suit(it) == suit && CardUtil.rank(it) == 14 }) {
                        nutFlushDraw = true
                    }
                }
            }
        }

        var openEnded = false
        var gutshot = false
        if (!river && category < HandEvaluator.STRAIGHT) {
            var rankMask = 0
            hole.forEach { rankMask = rankMask or (1 shl CardUtil.rank(it)) }
            board.forEach { rankMask = rankMask or (1 shl CardUtil.rank(it)) }
            fun has(rank: Int): Boolean = (rankMask and (1 shl rank)) != 0
            for (low in 2..10) {
                var present = 0
                var minRank = 15
                var maxRank = 0
                for (rank in low..low + 4) {
                    if (has(rank)) {
                        present++
                        minRank = min(minRank, rank)
                        maxRank = max(maxRank, rank)
                    }
                }
                if (present == 4) {
                    // 四张连续 → 两头顺；中间缺一张 → 卡顺。
                    if (maxRank - minRank == 3) openEnded = true else gutshot = true
                }
            }
            // A234 只能等 5，算卡顺；2345 已在上面按两头顺处理。
            if (has(14) && has(2) && has(3) && has(4) && !has(5)) gutshot = true
        }
        val straightDraw = openEnded || gutshot

        val overcards = if (category == HandEvaluator.HIGH_CARD) {
            holeRanks.count { it > boardMax }
        } else {
            0
        }

        var outs = 0
        if (flushDraw) outs += 9
        if (openEnded) outs += 8 else if (gutshot) outs += 4
        if (flushDraw && straightDraw) outs -= 2
        if (overcards > 0) outs += overcards * 3 - if (overcards == 2) 1 else 0
        if (river) outs = 0

        val blockerScore = blockerScore(hole, board, boardRanks, boardMax, texture)

        val vulnerable = when {
            category >= HandEvaluator.STRAIGHT -> false
            category >= HandEvaluator.TWO_PAIR -> texture.wetness >= 0.62
            topPair || overpair -> texture.wetness >= 0.48
            else -> false
        }

        return HandRead(
            category = category,
            topPair = topPair,
            overpair = overpair,
            strongMade = strongMade,
            relativeStrength = relativeStrength,
            flushDraw = flushDraw,
            nutFlushDraw = nutFlushDraw,
            openEnded = openEnded,
            gutshot = gutshot,
            straightDraw = straightDraw,
            overcards = overcards,
            outs = outs.coerceIn(0, 20),
            blockerScore = blockerScore,
            texture = texture,
            vulnerable = vulnerable,
        )
    }

    private fun relativeStrength(
        category: Int,
        overpair: Boolean,
        topPair: Boolean,
        holePairRank: Int,
        boardMax: Int,
        kicker: Int,
    ): Double {
        val base = when (category) {
            HandEvaluator.HIGH_CARD -> 0.05
            HandEvaluator.ONE_PAIR -> 0.30
            HandEvaluator.TWO_PAIR -> 0.58
            HandEvaluator.TRIPS -> 0.78
            HandEvaluator.STRAIGHT -> 0.86
            HandEvaluator.FLUSH -> 0.92
            HandEvaluator.FULL_HOUSE -> 0.96
            HandEvaluator.QUADS -> 0.99
            else -> 0.995
        }
        val adjust = when {
            overpair -> 0.12
            topPair -> when {
                kicker >= 12 -> 0.10
                kicker >= 9 -> 0.06
                else -> 0.02
            }
            category == HandEvaluator.ONE_PAIR && holePairRank >= boardMax - 1 -> 0.04
            category == HandEvaluator.ONE_PAIR -> -0.02
            else -> 0.0
        }
        return (base + adjust).coerceIn(0.0, 1.0)
    }

    private fun blockerScore(
        hole: IntArray,
        board: List<Int>,
        boardRanks: List<Int>,
        boardMax: Int,
        texture: BoardTexture,
    ): Double {
        var score = 0.0
        val boardSuits = IntArray(4)
        board.forEach { boardSuits[CardUtil.suit(it)]++ }
        val flushSuit = (0..3).maxByOrNull { boardSuits[it] } ?: 0
        if (boardSuits[flushSuit] >= 3) {
            val aceOfSuit = hole.any {
                CardUtil.suit(it) == flushSuit && CardUtil.rank(it) == 14
            }
            val pictureOfSuit = hole.any {
                CardUtil.suit(it) == flushSuit && CardUtil.rank(it) >= 12
            }
            score += when {
                aceOfSuit -> 0.38
                pictureOfSuit -> 0.16
                else -> 0.0
            }
        }
        if (hole.any { CardUtil.rank(it) == 14 } && boardMax < 14) score += 0.10
        if (texture.connected) {
            val low = boardRanks.minOrNull() ?: 0
            val high = boardRanks.maxOrNull() ?: 0
            if (hole.any { CardUtil.rank(it) in (low - 1)..(high + 1) }) score += 0.10
        }
        return score.coerceIn(0.0, 1.0)
    }

    fun boardTexture(board: List<Int>): BoardTexture {
        if (board.isEmpty()) {
            return BoardTexture(
                paired = false,
                monotone = false,
                twoTone = false,
                connected = false,
                highCard = 0,
                wetness = 0.05,
            )
        }
        val ranks = board.map { CardUtil.rank(it) }
        val suits = IntArray(4)
        board.forEach { suits[CardUtil.suit(it)]++ }
        val maxSuit = suits.maxOrNull() ?: 0
        val monotone = board.size >= 3 && maxSuit >= 3
        val twoTone = !monotone && maxSuit == 2
        val paired = ranks.toSet().size < ranks.size
        val distinct = ranks.distinct().sorted()
        var connected = false
        for (i in 0 until distinct.size - 2) {
            if (distinct[i + 2] - distinct[i] <= 4) {
                connected = true
                break
            }
        }
        val highCard = ranks.maxOrNull() ?: 0
        var wetness = 0.05
        if (monotone) wetness += 0.45
        if (twoTone) wetness += 0.22
        if (connected) wetness += 0.28
        if (highCard >= 12) wetness += 0.12
        if (highCard >= 10) wetness += 0.05
        if (paired) wetness -= 0.08
        return BoardTexture(
            paired = paired,
            monotone = monotone,
            twoTone = twoTone,
            connected = connected,
            highCard = highCard,
            wetness = wetness.coerceIn(0.05, 1.0),
        )
    }
}
