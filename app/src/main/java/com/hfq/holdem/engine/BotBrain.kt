package com.hfq.holdem.engine

import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

data class BotProfile(
    val aggression: Double,
    val looseness: Double,
    val bluff: Double,
)

/**
 * 机器人决策：
 *  - 翻前：按位置查范围表，不再用「随机两张牌」的胜率；
 *  - 翻后：范围化的蒙特卡洛胜率 + 底池赔率 + 弃牌率/EV；
 *  - 全程：对手建模，按对手风格调整诈唬、价值和跟注频率。
 */
class BotBrain(
    private val difficulty: Difficulty,
    seed: Long = System.nanoTime(),
    /** 仅用于自博弈回归：关闭后高手难度退回旧策略，方便 A/B 对比。 */
    internal val advancedStrategies: Boolean = true,
    /** 仅用于自博弈回归：按位开关高手策略，定位哪一项在拖后腿。 */
    internal val advancedFeatures: Int = ADVANCED_ALL,
) : PlayerBrain {
    private val rng = Random(seed)
    private val mc = MonteCarlo(Random(seed xor 0x5DEECE66DL))
    private val model = OpponentModel(
        calibrated = difficulty == Difficulty.HARD && advancedStrategies,
    )
    private val profiles: List<BotProfile>

    private var trackedHand = -1
    private var trackedStreet: Street? = null
    private var raisesThisStreet = 0

    init {
        val archetypes = listOf(
            BotProfile(0.65, 0.00, 0.04),
            BotProfile(0.85, 0.08, 0.12),
            BotProfile(0.30, -0.04, 0.02),
            BotProfile(0.55, 0.03, 0.06),
            BotProfile(0.80, 0.14, 0.16),
            BotProfile(0.40, 0.10, 0.03),
        )
        val shuffled = archetypes.shuffled(rng)
        profiles = List(16) { shuffled[it % shuffled.size] }
    }

    /** 每一手开始时调用，重置本手范围并累计对手手数。 */
    override fun onHandStarted(e: GameEngine) {
        val seats = e.players.filter { it.chips > 0 }.map { it.seat }
        model.onHandStarted(seats)
        trackedHand = e.handNumber
        trackedStreet = e.street
        raisesThisStreet = 0
    }

    /** 在动作真正执行前调用，用于统计对手风格。 */
    override fun observeAction(e: GameEngine, seat: Int, action: Action) {
        val p = e.players.getOrNull(seat) ?: return
        syncTracking(e)
        val toCall = max(0, e.currentBet - p.streetBet)
        val maxTo = p.streetBet + p.chips
        val allIn = when (action) {
            is Action.Raise -> action.to >= maxTo
            Action.Call -> toCall >= p.chips
            else -> false
        }
        model.record(
            seat = seat,
            street = e.street,
            action = action,
            facingBet = toCall > 0,
            allIn = allIn,
        )
        if (action is Action.Raise) raisesThisStreet++
    }

    override fun statsJson(): String = model.toJson()

    override fun restoreStats(raw: String?) {
        model.restore(raw)
    }

    private fun featureOn(feature: Int): Boolean =
        difficulty == Difficulty.HARD && advancedStrategies &&
            (advancedFeatures and feature) != 0

    override fun styleLabel(seat: Int, tableSize: Int): String = model.styleLabel(seat, tableSize)

    override fun playerStyle(seat: Int, tableSize: Int): PlayerStyle =
        model.playerStyle(seat, tableSize)

    override fun seatProfile(seat: Int): SeatProfile = model.profile(seat)

    override fun decide(e: GameEngine, seat: Int): Action {
        val p = e.players.getOrNull(seat) ?: return Action.Fold
        if (!p.inHand || p.folded || p.allIn) return Action.Fold
        syncTracking(e)

        // 简单难度偶尔会主动犯错：多跟一注，或在没人下注时乱开一枪。
        if (difficulty == Difficulty.EASY && rng.nextDouble() < 0.025) {
            easyMistake(e, p)?.let { return it }
        }

        val profile = profiles[seat % profiles.size]
        val position = positionOf(e, seat)
        val activeSeats = e.players
            .filter { it.inHand && !it.folded && it.seat != seat }
            .map { it.seat }
        val opponents = activeSeats.size
        val pot = e.pot
        val toCall = max(0, e.currentBet - p.streetBet).coerceAtMost(p.chips)
        val maxTo = p.streetBet + p.chips
        val canRaise = maxTo > e.currentBet
        val minTo = min(e.minRaiseToFor(seat), maxTo)

        if (e.street == Street.PREFLOP) {
            return preflopDecision(
                e = e,
                p = p,
                profile = profile,
                position = position,
                opponents = opponents,
                toCall = toCall,
                canRaise = canRaise,
                minTo = minTo,
                maxTo = maxTo,
            )
        }

        return postflopDecision(
            e = e,
            p = p,
            seat = seat,
            profile = profile,
            position = position,
            activeSeats = activeSeats,
            opponents = opponents,
            pot = pot,
            toCall = toCall,
            canRaise = canRaise,
            minTo = minTo,
            maxTo = maxTo,
        )
    }

    // ---------------------------------------------------------------- 翻前

    private fun preflopDecision(
        e: GameEngine,
        p: PlayerState,
        profile: BotProfile,
        position: Position,
        opponents: Int,
        toCall: Int,
        canRaise: Boolean,
        minTo: Int,
        maxTo: Int,
    ): Action {
        val bb = e.bigBlind
        val pct = PreflopRanges.percentile(p.hole)
        val raises = max(raisesThisStreet, if (e.currentBet > bb) 1 else 0)
        val effectiveBB = p.chips.toDouble() / bb

        // 短码：直接推回或弃牌，避免被盲注磨死。
        if (effectiveBB <= 10.0) {
            val pushPct = when {
                opponents <= 1 -> 0.42
                opponents == 2 -> 0.60
                opponents == 3 -> 0.70
                else -> 0.78
            }
            if (canRaise && pct >= pushPct) return Action.Raise(maxTo)
            if (toCall <= 0) return Action.Check
            return if (pct >= pushPct - 0.15 && toCall <= p.chips * 0.35) {
                Action.Call
            } else {
                Action.Fold
            }
        }

        val limpers = e.players.count {
            it.inHand && !it.folded && it.seat != p.seat &&
                it.seat != position.sbSeat && it.seat != position.bbSeat &&
                it.hasActed && it.streetBet == bb
        }

        if (raises == 0) {
            // 大盲位无人加注时以过牌为主，只用强牌偶尔加注，避免无谓放大底池。
            if (position.isBB && toCall <= 0) {
                if (canRaise && pct >= 0.85 && rng.nextDouble() < 0.45) {
                    return Action.Raise(preflopOpenSize(e, limpers, minTo, maxTo))
                }
                return Action.Check
            }
            val openPct = PreflopRanges.openThreshold(position.preflopActorsAfter) +
                min(0.04, limpers * 0.015)
            val openChance = (0.82 + profile.aggression * 0.18).coerceAtMost(0.98)
            if (canRaise && pct >= openPct && rng.nextDouble() < openChance) {
                return Action.Raise(preflopOpenSize(e, limpers, minTo, maxTo))
            }
            // 后位/小盲偶尔用垃圾牌偷盲。
            if (canRaise && position.preflopActorsAfter in 1..2 &&
                rng.nextDouble() < 0.06 + profile.bluff * 0.55
            ) {
                return Action.Raise(preflopOpenSize(e, limpers, minTo, maxTo))
            }
            if (toCall <= 0) return Action.Check
            // 补盲/溜入：便宜时用较宽的范围看翻牌。
            val limpFloor = (openPct - 0.20).coerceAtLeast(0.28)
            if (toCall <= bb && pct >= limpFloor) return Action.Call
            return Action.Fold
        }

        if (raises == 1) {
            val threeBet = PreflopRanges.threeBetThreshold(profile.aggression) -
                profile.looseness * 0.10
            val callPct = PreflopRanges.callThreshold(
                actorsAfter = position.preflopActorsAfter,
                isSmallBlind = position.isSB,
                isBigBlind = position.isBB,
                inPosition = position.inPosition,
            ) - profile.looseness * 0.10 + (opponents - 1) * 0.02

            if (canRaise && pct >= threeBet &&
                rng.nextDouble() < 0.80 + profile.aggression * 0.20
            ) {
                return Action.Raise(preflopThreeBetSize(e, minTo, maxTo))
            }
            // 轻 3bet：偶尔用被阻断的牌施压。
            if (canRaise && pct in 0.30..0.78 && rng.nextDouble() < profile.bluff * 0.16) {
                return Action.Raise(preflopThreeBetSize(e, minTo, maxTo))
            }
            if (pct >= callPct) return Action.Call
            if (position.isBB && toCall <= bb * 2 && pct >= 0.42) return Action.Call
            return Action.Fold
        }

        // 面对 3bet 及以上：范围进一步收窄。
        if (canRaise && pct >= PreflopRanges.fourBetThreshold() && rng.nextDouble() < 0.55) {
            val target = min(maxTo, e.currentBet * 2 + e.bigBlind)
            return Action.Raise(target)
        }
        if (pct >= 0.93) return Action.Call
        if (toCall <= p.chips / 8 && pct >= 0.78) return Action.Call
        return Action.Fold
    }

    private fun preflopOpenSize(e: GameEngine, limpers: Int, minTo: Int, maxTo: Int): Int {
        val bb = e.bigBlind
        var target = bb * (3 + min(limpers, 3))
        target = ((target + bb / 2) / bb) * bb
        if (rng.nextDouble() < 0.12) target += bb
        return target.coerceIn(minTo, maxTo)
    }

    private fun preflopThreeBetSize(e: GameEngine, minTo: Int, maxTo: Int): Int {
        var target = e.currentBet * 3
        if (target <= e.currentBet) target = minTo
        return target.coerceIn(minTo, maxTo)
    }

    // ---------------------------------------------------------------- 翻后

    private fun postflopDecision(
        e: GameEngine,
        p: PlayerState,
        seat: Int,
        profile: BotProfile,
        position: Position,
        activeSeats: List<Int>,
        opponents: Int,
        pot: Int,
        toCall: Int,
        canRaise: Boolean,
        minTo: Int,
        maxTo: Int,
    ): Action {
        val bb = e.bigBlind
        val sims = when (e.street) {
            Street.FLOP -> difficulty.sims
            Street.TURN -> difficulty.sims
            else -> (difficulty.sims * 1.15).toInt()
        }.coerceIn(220, 1400)

        // 轻松难度按随机牌估胜率；标准/高手使用对手范围，标准难度只采信七成。
        val floors = when (difficulty) {
            Difficulty.EASY -> null
            Difficulty.NORMAL -> DoubleArray(opponents) { i ->
                (model.floorFor(activeSeats[i]) * 0.50).coerceIn(0.0, 0.92)
            }
            Difficulty.HARD -> DoubleArray(opponents) { i -> model.floorFor(activeSeats[i]) }
        }
        var equity = mc.equity(p.hole, e.board, opponents, sims, floors)
        equity = (equity + rng.nextDouble(-difficulty.noise, difficulty.noise))
            .coerceIn(0.01, 0.99)

        val fair = 1.0 / (opponents + 1)
        val potOdds = if (toCall > 0) toCall.toDouble() / (pot + toCall) else 0.0
        val inPosition = position.inPosition

        val rawExploit = if (difficulty == Difficulty.HARD) {
            if (featureOn(ADVANCED_STREET_EXPLOIT)) {
                model.exploitFor(activeSeats, e.street)
            } else {
                model.exploitFor(activeSeats)
            }
        } else {
            ExploitProfile()
        }
        val bluffMul = rawExploit.bluffMultiplier
        val valueMul = rawExploit.valueMultiplier
        val callMul = rawExploit.callMultiplier
        val baseFold = rawExploit.foldToBet
        val advanced = difficulty == Difficulty.HARD && advancedStrategies
        val read = if (advanced) HandAnalyzer.read(p.hole, e.board) else null
        val oppAggr = activeSeats
            .map { model.aggression(it) }
            .average()
            .let { if (it.isNaN()) 0.35 else it }
        val spr = if (pot > 0) {
            val oppMax = activeSeats.maxOfOrNull { e.players[it].chips } ?: 0
            min(p.chips, oppMax).toDouble() / pot
        } else {
            10.0
        }
        val advancedSpr = featureOn(ADVANCED_SPR)

        val strongThreshold = if (advancedSpr && opponents <= 1) {
            when {
                spr <= 2.0 -> 0.52
                spr <= 4.0 -> 0.60
                else -> 0.68
            }
        } else {
            0.68
        }
        val strong = if (opponents <= 1) {
            equity >= strongThreshold
        } else {
            equity >= max(0.52, fair * 2.2)
        }
        val medium = equity >= fair * 1.20
        val drawish = equity >= 0.18 && equity < 0.52

        // 下注/加注尺度和弃牌率。
        val baseSizeFrac = if (read != null && featureOn(ADVANCED_SIZING)) {
            advancedBetFraction(e, read, strong, equity, callMul)
        } else {
            when {
                strong -> 0.60 + rng.nextDouble() * 0.24
                equity < 0.35 -> 0.42 + rng.nextDouble() * 0.12
                else -> 0.50 + rng.nextDouble() * 0.20
            }
        }
        val sizeFrac = if (advancedSpr && spr <= 3.0 && (strong || equity >= 0.50)) {
            max(baseSizeFrac, 0.75)
        } else {
            baseSizeFrac
        }
        val target = raiseTarget(e, p, pot, sizeFrac, toCall, minTo, maxTo)
        val raiseCost = (target - p.streetBet).coerceAtMost(p.chips)
        val callerExtra = (target - e.currentBet).coerceAtLeast(0)
        val sizeRatio = if (pot > 0) raiseCost.toDouble() / pot else 0.5
        val multiway = 1.0 / (1.0 + 0.55 * (opponents - 1).coerceAtLeast(0))
        val sizeFactor = 0.82 + 0.28 * sizeRatio.coerceIn(0.0, 1.8)
        val foldEquity = if (featureOn(ADVANCED_MULTIWAY)) {
            // 多路底池：所有对手都弃牌才算拿下底池，概率是各自弃牌率的连乘。
            var allFold = 1.0
            activeSeats.forEach { s ->
                val base = if (featureOn(ADVANCED_STREET)) {
                    model.foldToBetOn(s, e.street)
                } else {
                    model.foldToBet(s)
                }
                var pFold = base * sizeFactor
                if (inPosition) pFold += 0.03
                if (e.lastAggressor == seat) pFold += 0.02
                if (e.street == Street.RIVER) pFold -= 0.03
                allFold *= pFold.coerceIn(0.05, 0.85)
            }
            allFold.coerceIn(0.03, 0.80)
        } else {
            val base = if (featureOn(ADVANCED_STREET) && activeSeats.isNotEmpty()) {
                activeSeats.map { model.foldToBetOn(it, e.street) }.average()
            } else {
                baseFold
            }
            var fe = base * sizeFactor * multiway
            if (inPosition) fe += 0.03
            if (e.lastAggressor == seat) fe += 0.02
            if (e.street == Street.RIVER) fe -= 0.03
            fe.coerceIn(0.05, 0.75)
        }

        val evCall = if (toCall > 0) equity * pot - (1.0 - equity) * toCall else 0.0
        val evRaise = foldEquity * pot +
            (1.0 - foldEquity) *
            (equity * (pot + callerExtra) - (1.0 - equity) * raiseCost)

        // 短筹码：手里是怪兽牌才直接压满，避免用边缘胜率送死。
        if (canRaise && strong && p.chips <= pot + toCall) {
            return Action.Raise(maxTo)
        }
        // 高手 SPR：低筹码底池比时，顶对/强听可以直接投入剩余筹码。
        if (advancedSpr && canRaise && p.chips > 0 && p.chips <= pot * 5 / 4) {
            val commitEq = if (opponents <= 1) 0.50 else max(0.40, fair + 0.10)
            if (equity >= commitEq) return Action.Raise(maxTo)
        }

        if (canRaise && strong) {
            val chance = (0.72 + profile.aggression * 0.28) * valueMul.coerceIn(0.8, 1.25) *
                if (read != null && featureOn(ADVANCED_SIZING) && read.vulnerable) 1.10 else 1.0
            if (rng.nextDouble() < chance) return Action.Raise(target)
        }

        if (canRaise && medium && !strong &&
            evRaise > max(evCall, 0.0) + bb * 0.15 &&
            rng.nextDouble() < (0.50 + profile.aggression * 0.25) * valueMul
        ) {
            return Action.Raise(target)
        }

        // 半诈唬：听牌 + 弃牌率，高手按真实补张数提高频率。
        if (canRaise && drawish && foldEquity >= 0.30) {
            val drawBonus = if (read != null && featureOn(ADVANCED_DRAW) && read.outs >= 8) {
                ((read.outs - 6) / 14.0).coerceIn(0.0, 0.5) * 0.14
            } else {
                0.0
            }
            val chance = (0.14 + profile.bluff * 0.65 + (bluffMul - 1.0) * 0.20 + drawBonus)
                .coerceIn(0.02, 0.62)
            if (rng.nextDouble() < chance) return Action.Raise(target)
        }

        // 纯诈唬：范围很弱但对手弃牌率高。高手在河牌用坚果花/顺子阻断牌更敢开火。
        val blockerBluff = read != null && featureOn(ADVANCED_BLOCKER) &&
            e.street == Street.RIVER && read.blockerScore >= 0.35
        val bluffFloor = if (blockerBluff) 0.28 else 0.38
        if (canRaise && equity < 0.32 && foldEquity >= bluffFloor) {
            val baseChance = 0.03 + profile.bluff * 0.45 + if (blockerBluff) 0.12 else 0.0
            val chance = (baseChance / opponents.coerceAtLeast(1)) * bluffMul
                .coerceIn(0.01, 0.45)
            if (rng.nextDouble() < chance) return Action.Raise(target)
        }

        // 高手：河牌用中等强度牌向跟注站做薄价值下注。
        if (read != null && featureOn(ADVANCED_THIN_VALUE) && canRaise && toCall <= 0 &&
            e.street == Street.RIVER && opponents == 1 && !strong && callMul > 1.03 &&
            (read.topPair || read.overpair || read.category >= HandEvaluator.TWO_PAIR) &&
            equity >= 0.54 && equity < 0.68 && read.texture.wetness < 0.62 &&
            rng.nextDouble() < 0.35 * valueMul
        ) {
            return Action.Raise(target)
        }

        if (toCall <= 0) return Action.Check

        val advancedMargin = if (read != null && featureOn(ADVANCED_EXPLOIT)) {
            when {
                oppAggr > 0.58 -> -0.02
                oppAggr < 0.28 -> 0.025
                else -> 0.0
            }
        } else {
            0.0
        }
        val callMargin = when (difficulty) {
            Difficulty.EASY -> 0.07
            Difficulty.NORMAL -> 0.04
            Difficulty.HARD -> 0.0
        } + (opponents - 1) * 0.025 - (if (inPosition) 0.01 else 0.0) +
            (if (toCall >= p.chips) 0.02 else 0.0) + advancedMargin
        val callThreshold = (potOdds + callMargin).coerceIn(0.0, 0.98)

        // 高手：河牌面对被动玩家的大注，边缘牌该弃就弃；面对疯子则多抓诈唬。
        if (read != null && featureOn(ADVANCED_EXPLOIT) && e.street == Street.RIVER &&
            toCall > bb && oppAggr < 0.28 && equity < max(0.46, fair * 1.15)
        ) {
            return Action.Fold
        }
        if (read != null && featureOn(ADVANCED_EXPLOIT) && e.street == Street.RIVER &&
            toCall > pot * 0.90 && equity < 0.55 && !read.strongMade
        ) {
            return Action.Fold
        }

        if (evCall > 0 && equity >= callThreshold) return Action.Call
        // 听牌看隐含赔率：只在便宜、非河牌时放宽，避免用空气跟大注。
        if (e.street != Street.RIVER && equity >= 0.26 &&
            toCall <= pot * 0.50 && equity + 0.06 >= potOdds
        ) {
            return Action.Call
        }
        // 对手是疯子时适度放宽跟注。
        if (callMul > 1.12 && equity >= max(potOdds - 0.03, fair * 0.95) &&
            toCall <= pot * 0.50
        ) {
            return Action.Call
        }
        // 高手：对手整体很激进时，河牌用中等牌抓诈唬。
        if (read != null && featureOn(ADVANCED_EXPLOIT) && e.street == Street.RIVER &&
            oppAggr > 0.55 && equity >= max(fair * 1.15, 0.30) && toCall <= pot * 0.65
        ) {
            return Action.Call
        }
        // 便宜的跟注只在前两条街放宽，河牌不再用空气送钱。
        if (toCall <= bb && e.street != Street.RIVER && equity >= 0.18) {
            return Action.Call
        }
        if (toCall <= bb && e.street == Street.RIVER && equity >= 0.32) {
            return Action.Call
        }
        return Action.Fold
    }

    /**
     * 高手的下注尺度：
     *  - 干燥面用小球，湿润面/容易被反超时大注保护；
     *  - 河牌坚果对跟注站可以超池，中等牌只做薄价值；
     *  - 听牌用中等偏大的半诈唬尺度。
     */
    private fun advancedBetFraction(
        e: GameEngine,
        read: HandRead,
        strong: Boolean,
        equity: Double,
        callMul: Double,
    ): Double {
        val roll = rng.nextDouble()
        return when (e.street) {
            Street.RIVER -> when {
                read.relativeStrength >= 0.82 || equity >= 0.82 ->
                    if (callMul > 1.02) 1.05 + roll * 0.35 else 0.72 + roll * 0.16
                strong -> 0.62 + roll * 0.16
                read.relativeStrength >= 0.45 && equity >= 0.52 -> 0.38 + roll * 0.14
                read.texture.wetness < 0.50 -> 0.50 + roll * 0.12
                else -> 0.62 + roll * 0.18
            }
            else -> when {
                strong && read.vulnerable -> 0.72 + roll * 0.18
                strong && read.texture.wetness < 0.35 -> 0.55 + roll * 0.14
                strong -> 0.60 + roll * 0.15
                read.comboDraw -> 0.58 + roll * 0.14
                read.flushDraw || read.openEnded -> 0.50 + roll * 0.12
                read.texture.wetness < 0.35 -> 0.38 + roll * 0.10
                else -> 0.48 + roll * 0.14
            }
        }
    }

    private fun raiseTarget(
        e: GameEngine,
        p: PlayerState,
        pot: Int,
        fraction: Double,
        toCall: Int,
        minTo: Int,
        maxTo: Int,
    ): Int {
        val bb = e.bigBlind
        val raw = if (e.currentBet <= 0) {
            p.streetBet + (pot * fraction).toInt()
        } else {
            e.currentBet + max(e.minRaise, (pot * fraction + toCall).toInt())
        }
        var target = ((raw + bb / 2) / bb) * bb
        if (target <= e.currentBet) target = minTo
        if (target <= e.currentBet) target = min(minTo, maxTo)
        return target.coerceIn(0, maxTo)
    }

    // ---------------------------------------------------------------- 工具

    private fun syncTracking(e: GameEngine) {
        if (e.handNumber != trackedHand || e.street != trackedStreet) {
            trackedHand = e.handNumber
            trackedStreet = e.street
            raisesThisStreet = 0
        }
    }

    /** 轻松难度的“鱼味”错误：偶尔多跟一注，或在没人下注时乱开一枪。 */
    private fun easyMistake(e: GameEngine, p: PlayerState): Action? {
        val toCall = max(0, e.currentBet - p.streetBet)
        val maxTo = p.streetBet + p.chips
        val canRaise = maxTo > e.currentBet
        if (toCall <= 0) {
            return if (canRaise && rng.nextDouble() < 0.30) {
                Action.Raise(min(e.minRaiseToFor(p.seat), maxTo))
            } else {
                Action.Check
            }
        }
        return Action.Call
    }

    private data class Position(
        val sbSeat: Int,
        val bbSeat: Int,
        val isSB: Boolean,
        val isBB: Boolean,
        val preflopActorsAfter: Int,
        val postflopActorsAfter: Int,
    ) {
        val inPosition: Boolean get() = postflopActorsAfter == 0
    }

    private fun positionOf(e: GameEngine, seat: Int): Position {
        val n = e.players.size
        val inHandCount = e.players.count { it.inHand }
        val sbSeat = if (inHandCount == 2) {
            e.dealerSeat
        } else {
            nextInHandSeat(e, e.dealerSeat)
        }
        val bbSeat = nextInHandSeat(e, sbSeat)
        return Position(
            sbSeat = sbSeat,
            bbSeat = bbSeat,
            isSB = seat == sbSeat,
            isBB = seat == bbSeat,
            preflopActorsAfter = seatDistance(seat, bbSeat, n),
            postflopActorsAfter = seatDistance(seat, e.dealerSeat, n),
        )
    }

    private fun nextInHandSeat(e: GameEngine, from: Int): Int {
        val n = e.players.size
        for (i in 1..n) {
            val s = ((from + i) % n + n) % n
            if (e.players[s].inHand) return s
        }
        return from
    }

    private fun seatDistance(from: Int, to: Int, n: Int): Int =
        ((to - from) % n + n) % n

    companion object {
        internal const val ADVANCED_SIZING = 1
        internal const val ADVANCED_THIN_VALUE = 1 shl 1
        internal const val ADVANCED_BLOCKER = 1 shl 2
        internal const val ADVANCED_DRAW = 1 shl 3
        internal const val ADVANCED_EXPLOIT = 1 shl 4
        internal const val ADVANCED_STREET = 1 shl 5
        internal const val ADVANCED_MULTIWAY = 1 shl 6
        internal const val ADVANCED_SPR = 1 shl 7
        internal const val ADVANCED_STREET_EXPLOIT = 1 shl 8
        internal const val ADVANCED_ALL = (1 shl 9) - 1
    }
}
