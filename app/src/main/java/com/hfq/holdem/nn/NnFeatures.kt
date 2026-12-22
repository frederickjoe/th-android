package com.hfq.holdem.nn

import com.hfq.holdem.engine.CardUtil
import com.hfq.holdem.engine.GameEngine
import com.hfq.holdem.engine.HandAnalyzer
import com.hfq.holdem.engine.HandEvaluator
import com.hfq.holdem.engine.MonteCarlo
import com.hfq.holdem.engine.OpponentModel
import com.hfq.holdem.engine.PreflopRanges
import com.hfq.holdem.engine.Street
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * 把引擎局面编码成 153 维向量，与训练侧 `tools/nn/src/nn/Features.java` 逐位一致：
 *
 * - 0-63 牌局本体（底池/赔率/位置/成牌/牌面）
 * - 64-79 对手建模摘要（HARD 决策依赖 `OpponentModel` 读牌）
 * - 80-83 蒙特卡洛 equity（300 sims，按状态哈希定种，同一局面结果恒定）
 * - 84-121 逐座位对手块与本街道动作历史
 * - 122-152 v4 追加：花色与听牌/牌面纹理（HandAnalyzer 读牌结果），前 122 维逐位不变
 *
 * 与 Java 版相同循环序 + 共享同一套引擎类（MonteCarlo/OpponentModel/PreflopRanges），
 * 同一 JVM 上对同一局面产出 bit 级一致的特征；`MlpPolicyTest`/`NnFeaturesTest` 守护此不变量。
 * 改动维度必须同步训练侧与权重第一维。
 */
object NnFeatures {

    const val D = 153

    /** 桌型门控模型：153 维基础特征 + 8 维本桌总座位数 one-hot（2..9），共 161 维。 */
    const val GATED_D = 161

    /** 过牌后小注抓鸡门控模型：161 + 1 维场景指示 + 161 维复制特征 + 3 维末次下注者统计 = 326 维。 */
    const val GATED_V2_D = 326

    /**
     * 大注防守门控模型（ppo_v9）：326 基础上追加 1 维场景指示 + 161 维复制特征
     * + 3 维末次下注者统计 = 491 维；场景为翻后首次下注且下注额超过下注前底池（跟注额 > 行动后底池的一半）。
     */
    const val GATED_V3_D = 491

    /**
     * check-raise 门控模型（ppo_v10）：491 基础上追加 1 维门控指示
     * （本街已过牌后面对首次下注，且 1~2 个在局对手）+ 161 维复制特征
     * + 3 维末次下注者统计 = 656 维。
     */
    const val GATED_V4_D = 656

    /** 抓鸡门控触发阈值：末次下注者的翻后过牌后偷池频率（收缩后）>= 该值才激活 326 维适配器。 */
    const val CATCH_GATE_MIN_RATE = 0.6

    /** 牌局本体维度（对手特征从这开始）。 */
    const val CORE = 64

    /** MC 模拟次数：采样/推理都要跑，300 次估计标准差约 ±2.8%。 */
    const val MC_SIMS = 300

    /**
     * @param e 引擎（必须处于 BETTING 且 toAct==seat）
     * @param seat 决策座位
     * @param model 决策座位视角的对手建模；null 时用中性先验
     * @param dst 长度 >= D 的输出数组
     */
    fun extract(e: GameEngine, seat: Int, model: OpponentModel?, dst: DoubleArray) {
        require(dst.size >= D) { "输出数组 ${dst.size} < $D" }
        extractCore(e, seat, dst)
        extractOpponents(e, seat, model, dst)
        extractHandStructure(e, seat, dst)
        if (dst.size >= GATED_D) {
            for (i in D until GATED_D) dst[i] = 0.0
            val table = e.players.size
            dst[D + max(0, min(7, table - 2))] = 1.0
        }
        if (dst.size >= GATED_V2_D) {
            for (i in GATED_D until GATED_V2_D) dst[i] = 0.0
            if (catchGate(e, seat, model)) {
                dst[GATED_D] = 1.0
                for (i in 0 until GATED_D) dst[GATED_D + 1 + i] = dst[i]
                val la = e.lastAggressor
                if (la >= 0) {
                    dst[GATED_D + 1 + GATED_D] = model?.probeRate(la) ?: 0.33
                    dst[GATED_D + 2 + GATED_D] = model?.pfr(la) ?: 0.10
                    dst[GATED_D + 3 + GATED_D] = model?.aggression(la) ?: 0.35
                }
            }
        }
        if (dst.size >= GATED_V3_D) {
            for (i in GATED_V2_D until GATED_V3_D) dst[i] = 0.0
            if (probeDefenseGate(e, seat)) {
                dst[GATED_V2_D] = 1.0
                for (i in 0 until GATED_D) dst[GATED_V2_D + 1 + i] = dst[i]
                val la = e.lastAggressor
                if (la >= 0) {
                    dst[GATED_V2_D + 1 + GATED_D] = model?.probeRate(la) ?: 0.33
                    dst[GATED_V2_D + 2 + GATED_D] = model?.pfr(la) ?: 0.10
                    dst[GATED_V2_D + 3 + GATED_D] = model?.aggression(la) ?: 0.35
                }
            }
        }
        if (dst.size >= GATED_V4_D) {
            for (i in GATED_V3_D until GATED_V4_D) dst[i] = 0.0
            if (checkRaiseGate(e, seat)) {
                dst[GATED_V3_D] = 1.0
                for (i in 0 until GATED_D) dst[GATED_V3_D + 1 + i] = dst[i]
                val la = e.lastAggressor
                if (la >= 0) {
                    dst[GATED_V3_D + 1 + GATED_D] = model?.probeRate(la) ?: 0.33
                    dst[GATED_V3_D + 2 + GATED_D] = model?.pfr(la) ?: 0.10
                    dst[GATED_V3_D + 3 + GATED_D] = model?.aggression(la) ?: 0.35
                }
            }
        }
    }

    /** check-raise 门控：翻后 1~2 人底池，本街自己已过牌、现在面对首次下注。 */
    fun checkRaiseGate(e: GameEngine, seat: Int): Boolean = checkRaiseExecuteContext(e, seat)

    fun checkRaiseExecuteContext(e: GameEngine, seat: Int): Boolean {
        if (e.street == Street.PREFLOP) return false
        val p = e.players[seat]
        if (!p.inHand || p.folded || p.allIn) return false
        if (!p.checkedThisStreet || p.streetBet != 0) return false
        if (e.currentBet <= 0 || max(0, e.currentBet - p.streetBet) <= 0) return false
        var active = 0
        var raises = 0
        for (q in e.players) {
            if (q.seat != seat && q.inHand && !q.folded) active++
            if (q.hasActed && isRaiseAct(q.lastAction)) raises++
        }
        return active in 1..2 && raises <= 1
    }

    /** 大注防守门控：翻后面对本街首个下注（含过牌后反打），下注额超过下注前底池（即跟注额 > 行动后底池的一半）。 */
    fun probeDefenseGate(e: GameEngine, seat: Int): Boolean = largeFirstBetContext(e, seat)

    fun largeFirstBetContext(e: GameEngine, seat: Int): Boolean {
        if (e.street == Street.PREFLOP) return false
        val p = e.players[seat]
        val toCall = max(0, e.currentBet - p.streetBet)
        if (toCall <= 0) return false
        val pot = e.pot
        if (pot <= 0) return false
        if (toCall.toLong() * 2L <= pot.toLong()) return false
        var raises = 0
        for (q in e.players) {
            if (q.hasActed && isRaiseAct(q.lastAction)) raises++
        }
        return raises <= 1
    }

    /** 抓鸡门控：小注首次下注 + 末次下注者历史过牌后偷池频率高（识别爱偷鸡/松凶对手）。 */
    fun catchGate(e: GameEngine, seat: Int, model: OpponentModel?): Boolean {
        if (!smallFirstBetContext(e, seat)) return false
        val la = e.lastAggressor
        if (la < 0) return false
        if (model == null) return true
        return model.probeRate(la) >= CATCH_GATE_MIN_RATE
    }

    /** 翻后面对本街首个下注且跟注不超过底池一半（小注/约 1/3~满池）时为 true。 */
    fun smallFirstBetContext(e: GameEngine, seat: Int): Boolean {
        if (e.street == Street.PREFLOP) return false
        val p = e.players[seat]
        val toCall = max(0, e.currentBet - p.streetBet)
        if (toCall <= 0) return false
        val pot = e.pot
        if (pot <= 0 || toCall.toLong() * 2L > pot.toLong()) return false
        var raises = 0
        for (q in e.players) {
            if (q.hasActed && isRaiseAct(q.lastAction)) raises++
        }
        return raises <= 1
    }

    private fun extractCore(e: GameEngine, seat: Int, dst: DoubleArray) {
        for (i in 0 until CORE) dst[i] = 0.0
        val p = e.players[seat]
        val bb = e.bigBlind
        val pot = e.pot
        val toCall = max(0, e.currentBet - p.streetBet)
        val stack = p.chips
        val minTo = e.minRaiseToFor(seat)
        val maxTo = e.maxRaiseToFor(seat)

        dst[0] = 1.0
        dst[1] = pot / bb.toDouble()
        dst[2] = toCall / bb.toDouble()
        dst[3] = stack / bb.toDouble()
        dst[4] = toCall / (pot + toCall + 1).toDouble()
        dst[5] = if (pot > 0) min(8.0, stack / pot.toDouble()) else 8.0
        dst[6] = e.currentBet / bb.toDouble()
        dst[7] = (minTo - p.streetBet) / bb.toDouble()
        dst[27] = if (toCall >= stack * 0.5 && stack > 0) 1.0 else 0.0
        dst[28] = if (pot >= max(1, stack)) 1.0 else 0.0
        dst[61] = if (stack > 0) min(1.0, toCall / stack.toDouble()) else 1.0
        dst[62] = if (maxTo > e.currentBet) 1.0 else 0.0
        dst[63] = sqrt(pot / bb.toDouble())

        var opponents = 0
        var active = 0
        var folded = 0
        var allin = 0
        var acted = 0
        var maxOppStack = 0
        var minOppStack = Int.MAX_VALUE
        var committedSum = 0
        var oppRaised = 0
        var limpers = 0
        for (q in e.players) {
            if (q.seat == seat) continue
            opponents++
            maxOppStack = max(maxOppStack, q.chips)
            minOppStack = min(minOppStack, q.chips)
            committedSum += q.totalCommitted
            if (q.inHand && !q.folded) active++
            if (q.folded) folded++
            if (q.allIn) allin++
            if (q.hasActed) acted++
            val act = q.lastAction
            if (isRaiseAct(act)) oppRaised++
            if (q.inHand && !q.folded && q.hasActed && q.streetBet == bb) limpers++
        }
        dst[8] = opponents / 5.0
        dst[9] = active / 5.0
        dst[31] = folded / 5.0
        dst[32] = allin / 5.0
        dst[33] = acted / 5.0
        dst[54] = maxOppStack / bb.toDouble()
        dst[55] = if (minOppStack == Int.MAX_VALUE) 0.0 else minOppStack / bb.toDouble()
        dst[56] = committedSum / (bb * max(1, opponents)).toDouble()
        dst[57] = oppRaised / 5.0
        dst[58] = limpers / 5.0
        dst[59] = 1.0
        dst[60] = 0.5

        val hole = p.hole
        var pct = 0.0
        if (hole.size == 2) {
            val r0 = CardUtil.rank(hole[0])
            val r1 = CardUtil.rank(hole[1])
            val hi = max(r0, r1)
            val lo = min(r0, r1)
            pct = PreflopRanges.percentile(hole)
            dst[10] = pct
            dst[11] = (hi - 2) / 12.0
            dst[12] = (lo - 2) / 12.0
            dst[13] = (hi - lo) / 12.0
            dst[14] = if (CardUtil.suit(hole[0]) == CardUtil.suit(hole[1])) 1.0 else 0.0
            dst[41 + (r0 - 2)] += 0.5
            dst[41 + (r1 - 2)] += 0.5
            dst[34] = p.totalCommitted / max(1, p.totalCommitted + stack).toDouble()
        }
        dst[35] = pot / max(1, pot + p.totalCommitted).toDouble()

        val board = e.board
        dst[15] = board.size / 5.0
        var boardHi = 0
        val rankCount = IntArray(13)
        for (i in board.indices) {
            if (i >= 5) break
            val r = CardUtil.rank(board[i])
            dst[36 + i] = (r - 2) / 12.0
            boardHi = max(boardHi, r)
            rankCount[r - 2]++
            dst[41 + (r - 2)] += 0.3
        }
        dst[16] = if (boardHi == 0) 0.0 else (boardHi - 2) / 12.0
        var pairs = 0
        for (c in rankCount) if (c >= 2) pairs++
        dst[17] = pairs / 3.0

        if (hole.size == 2 && board.isNotEmpty()) {
            val cards = IntArray(hole.size + board.size)
            hole.copyInto(cards)
            for (i in board.indices) cards[hole.size + i] = board[i]
            val score = HandEvaluator.score(cards)
            dst[18] = HandEvaluator.category(score) / 8.0
            dst[19] = min(1.0, (score and 0xFFFFF) / 140000.0)
        } else {
            dst[18] = 0.0
            dst[19] = pct
        }

        val n = e.players.size
        val dealer = e.dealerSeat
        val blinds = blindSeats(e, n, dealer)
        val sb = blinds[0]
        val bbSeat = blinds[1]
        val actorsAfter = ((dealer - seat) % n + n) % n
        dst[20] = actorsAfter / n.toDouble()
        dst[21] = if (seat == sb) 1.0 else 0.0
        dst[22] = if (seat == bbSeat) 1.0 else 0.0
        dst[23] = if (actorsAfter <= 1) 1.0 else 0.0
        val st = e.street
        dst[24] = if (st == Street.FLOP) 1.0 else 0.0
        dst[25] = if (st == Street.TURN) 1.0 else 0.0
        dst[26] = if (st == Street.RIVER) 1.0 else 0.0
        dst[29] = if (e.lastAggressor == seat) 1.0 else 0.0
        dst[30] = if (e.lastAggressor == bbSeat) 1.0 else 0.0
    }

    /** 对手建模摘要（64-79）：HARD 读牌依赖的核心统计与利用乘数。 */
    private fun extractOpponents(e: GameEngine, seat: Int, model: OpponentModel?, dst: DoubleArray) {
        // 中性先验（与 OpponentModel 查询函数的缺省收缩值一致）
        var avgVpip = 0.33
        var maxVpip = 0.33
        var minVpip = 0.33
        var avgPfr = 0.10
        var avgFoldStreet = 0.45
        var avgFoldOverall = 0.45
        var avgAgg = 0.35
        var exFold = 0.45
        var exBluff = 1.0
        var exValue = 1.0
        var exCall = 1.0
        var avgHands = 0.0
        var fracLoose = 0.0
        var fracTight = 0.0
        var lastRaiserVpip = 0.33
        var myVpip = 0.33

        if (model != null) {
            val activeSeats = ArrayList<Int>()
            for (q in e.players) {
                if (q.seat != seat && q.inHand && !q.folded) activeSeats.add(q.seat)
            }
            val st = e.street
            if (activeSeats.isNotEmpty()) {
                var sVpip = 0.0
                var sPfr = 0.0
                var sFoldS = 0.0
                var sFoldO = 0.0
                var sAgg = 0.0
                var sHands = 0.0
                maxVpip = 0.0
                minVpip = 1.0
                var loose = 0
                var tight = 0
                for (s in activeSeats) {
                    val v = model.vpip(s)
                    sVpip += v
                    if (v > maxVpip) maxVpip = v
                    if (v < minVpip) minVpip = v
                    if (v > 0.42) loose++
                    if (v < 0.22) tight++
                    sPfr += model.pfr(s)
                    sFoldS += model.foldToBetOn(s, st)
                    sFoldO += model.foldToBet(s)
                    sAgg += model.aggression(s)
                    sHands += model.handsSeen(s)
                }
                val k = activeSeats.size
                avgVpip = sVpip / k
                maxVpip = max(0.0, maxVpip)
                minVpip = min(1.0, minVpip)
                avgPfr = sPfr / k
                avgFoldStreet = sFoldS / k
                avgFoldOverall = sFoldO / k
                avgAgg = sAgg / k
                avgHands = sHands / k.toDouble() / 30.0
                fracLoose = loose / k.toDouble()
                fracTight = tight / k.toDouble()
            }
            // HARD 决策直接依赖的利用乘数（同 exploitFor 聚合口径）
            val ep = model.exploitFor(activeSeats, e.street)
            exFold = ep.foldToBet
            exBluff = ep.bluffMultiplier
            exValue = ep.valueMultiplier
            exCall = ep.callMultiplier
            val la = e.lastAggressor
            if (la >= 0 && la != seat) lastRaiserVpip = model.vpip(la)
            myVpip = model.vpip(seat)
        }

        dst[64] = avgVpip
        dst[65] = maxVpip
        dst[66] = minVpip
        dst[67] = avgPfr
        dst[68] = avgFoldStreet
        dst[69] = avgFoldOverall
        dst[70] = avgAgg
        dst[71] = exFold
        dst[72] = exBluff
        dst[73] = exValue
        dst[74] = exCall
        dst[75] = min(1.0, avgHands)
        dst[76] = fracLoose
        dst[77] = fracTight
        dst[78] = lastRaiserVpip
        dst[79] = myVpip

        // ---- 蒙特卡洛 equity（80-83）：HARD 翻后决策的核心信号 ----
        val hole = e.players[seat].hole
        val toCall = max(0, e.currentBet - e.players[seat].streetBet)
        val pot = e.pot
        var opponents = 0
        for (q in e.players) {
            if (q.seat != seat && q.inHand && !q.folded) opponents++
        }
        val valid = hole.size == 2 && opponents > 0
        if (valid) {
            // 按状态哈希固定种子：同一局面永远得到同一估计（BC/部署确定性）。
            var h = 7777
            for (c in hole) h = h * 31 + c
            for (c in e.board) h = h * 31 + c
            h = h xor ((toCall * 31) xor (e.currentBet * 17))
            val kr = Random(h)
            val kr2 = Random(h + 1)
            val eq = MonteCarlo(kr).equity(hole, e.board, opponents, MC_SIMS, null)
            val eqHu = if (opponents == 1) eq else MonteCarlo(kr2).equity(hole, e.board, 1, MC_SIMS, null)
            dst[80] = eq
            dst[81] = eq - (toCall / (pot + toCall + 1).toDouble())
            dst[82] = eqHu
            dst[83] = 1.0
        } else {
            dst[80] = 0.0
            dst[81] = 0.0
            dst[82] = 0.0
            dst[83] = 0.0
        }

        // ---- 逐座位对手块（84-113）：5 槽 × 6 维，相对座位序 (seat+k+1)%n ----
        val players = e.players
        val n = players.size
        for (k in 0 until 5) {
            val base = 84 + k * 6
            if (k + 1 >= n) {
                for (j in 0 until 6) dst[base + j] = 0.0
                continue
            }
            val s = (seat + k + 1) % n
            val q = players[s]
            val act = q.inHand && !q.folded
            dst[base] = if (act) 1.0 else 0.0
            if (act && model != null) {
                dst[base + 1] = model.vpip(s)
                dst[base + 2] = model.pfr(s)
                dst[base + 3] = model.foldToBetOn(s, e.street)
                dst[base + 4] = model.aggression(s)
                dst[base + 5] = min(1.0, model.handsSeen(s) / 30.0)
            } else {
                for (j in 1 until 6) dst[base + j] = 0.0
            }
        }

        // ---- 本街道动作历史（114-121）----
        var raises = 0
        var calls = 0
        var folds = 0
        var allinActive = 0
        var maxOppStreetBet = 0
        var streetBetSum = 0
        for (q in players) {
            if (q.hasActed) {
                val actStr = q.lastAction
                if (isRaiseAct(actStr)) raises++
                else if (isCallAct(actStr)) calls++
                else if (isFoldAct(actStr)) folds++
            }
            streetBetSum += q.streetBet
            if (q.seat != seat) maxOppStreetBet = max(maxOppStreetBet, q.streetBet)
            if (q.inHand && !q.folded && q.allIn) allinActive++
        }
        val la = e.lastAggressor
        val laActive = la >= 0 && la != seat && players[la].inHand && !players[la].folded
        dst[114] = raises / 3.0
        dst[115] = calls / 5.0
        dst[116] = folds / 5.0
        dst[117] = maxOppStreetBet / e.bigBlind.toDouble()
        dst[118] = if (laActive) 1.0 else 0.0
        dst[119] = allinActive / 3.0
        dst[120] = if (players[seat].hasActed) 1.0 else 0.0
        dst[121] = streetBetSum / (pot + 1).toDouble()
    }

    /**
     * 花色与听牌/牌面纹理（122-152）：v4 追加，前 122 维行为不变。
     * - 122-125：较大底牌花色 one-hot；126-129：较小底牌花色 one-hot
     * - 130-133：公共牌四种花色张数 /5
     * - 134-138：牌面纹理 paired / monotone / twoTone / connected / wetness
     * - 139-152：HandAnalyzer 读牌（成牌相对强度、听牌、补张、阻断牌、脆弱度）
     */
    private fun extractHandStructure(e: GameEngine, seat: Int, dst: DoubleArray) {
        for (i in 122 until D) dst[i] = 0.0
        val hole = e.players[seat].hole
        if (hole.size >= 2) {
            val r0 = CardUtil.rank(hole[0])
            val r1 = CardUtil.rank(hole[1])
            val hi = if (r0 >= r1) hole[0] else hole[1]
            val lo = if (r0 >= r1) hole[1] else hole[0]
            dst[122 + CardUtil.suit(hi)] = 1.0
            dst[126 + CardUtil.suit(lo)] = 1.0
        }
        val board = e.board
        val boardSuits = IntArray(4)
        for (c in board) boardSuits[CardUtil.suit(c)]++
        for (suit in 0..3) dst[130 + suit] = boardSuits[suit] / 5.0
        if (hole.size < 2) return
        val read = HandAnalyzer.read(hole, board)
        val texture = read.texture
        dst[134] = if (texture.paired) 1.0 else 0.0
        dst[135] = if (texture.monotone) 1.0 else 0.0
        dst[136] = if (texture.twoTone) 1.0 else 0.0
        dst[137] = if (texture.connected) 1.0 else 0.0
        dst[138] = texture.wetness
        dst[139] = if (read.topPair) 1.0 else 0.0
        dst[140] = if (read.overpair) 1.0 else 0.0
        dst[141] = if (read.strongMade) 1.0 else 0.0
        dst[142] = read.relativeStrength
        dst[143] = if (read.flushDraw) 1.0 else 0.0
        dst[144] = if (read.nutFlushDraw) 1.0 else 0.0
        dst[145] = if (read.openEnded) 1.0 else 0.0
        dst[146] = if (read.gutshot) 1.0 else 0.0
        dst[147] = if (read.straightDraw) 1.0 else 0.0
        dst[148] = if (read.comboDraw) 1.0 else 0.0
        dst[149] = read.overcards / 2.0
        dst[150] = read.outs / 20.0
        dst[151] = read.blockerScore
        dst[152] = if (read.vulnerable) 1.0 else 0.0
    }

    /** 动作文案关键词（中英双语；英文先 lowercase 再匹配——"Raise to" 首字母大写）。 */
    private fun isRaiseAct(act: String?): Boolean {
        if (act == null) return false
        val low = act.lowercase()
        return low.contains("raise") || low.contains("bet") || act.contains("加注") || act.contains("下注")
    }

    private fun isCallAct(act: String?): Boolean {
        if (act == null) return false
        val low = act.lowercase()
        return low.contains("call") || act.contains("跟注")
    }

    private fun isFoldAct(act: String?): Boolean {
        if (act == null) return false
        val low = act.lowercase()
        return low.contains("fold") || act.contains("弃牌")
    }

    private fun blindSeats(e: GameEngine, n: Int, dealer: Int): IntArray {
        var inHand = 0
        for (q in e.players) if (q.inHand) inHand++
        val sb: Int
        val bb: Int
        if (inHand == 2) {
            sb = dealer
            bb = nextInHand(e, dealer, n)
        } else {
            sb = nextInHand(e, dealer, n)
            bb = nextInHand(e, sb, n)
        }
        return intArrayOf(sb, bb)
    }

    private fun nextInHand(e: GameEngine, from: Int, n: Int): Int {
        for (i in 1..n) {
            val s = ((from + i) % n + n) % n
            if (e.players[s].inHand) return s
        }
        return from
    }
}
