package com.hfq.holdem.engine

import androidx.annotation.StringRes
import com.hfq.holdem.R
import com.hfq.holdem.i18n.tr
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min

/** 玩家风格标签；UI 用 [labelRes]，提示词/测试用 [styleLabel] 的本地化文本。 */
enum class PlayerStyle(@StringRes val labelRes: Int) {
    UNKNOWN(R.string.style_unknown),
    MANIAC(R.string.style_maniac),
    LAG(R.string.style_lag),
    CALLING_STATION(R.string.style_calling_station),
    ROCK(R.string.style_rock),
    TAG(R.string.style_tag),
    FOLDS_OFTEN(R.string.style_folds_often),
    WEAK_TIGHT(R.string.style_weak_tight),
    BALANCED(R.string.style_balanced),
}

/** 某个座位在本局内的原始统计，用于展示玩家风格画像。 */
data class SeatProfile(
    val hands: Int = 0,
    val vpipHands: Int = 0,
    val pfrHands: Int = 0,
    val betsFaced: Int = 0,
    val foldsToBet: Int = 0,
    val callsVsBet: Int = 0,
    val raisesVsBet: Int = 0,
    val aggressiveActions: Int = 0,
    val passiveActions: Int = 0,
)

/** 综合多个对手后得到的利用参数。 */
data class ExploitProfile(
    val foldToBet: Double = 0.45,
    val bluffMultiplier: Double = 1.0,
    val valueMultiplier: Double = 1.0,
    val callMultiplier: Double = 1.0,
)

/**
 * 座位级别的对手建模。
 *
 * 统计量都做了小样本收缩（贝叶斯式先验），前十几手不会因为一两次
 * 诈唬就被误判成疯子。风格只用于调整频率和范围，不直接决定动作。
 */
class OpponentModel(
    /**
     * 是否按对手 VPIP 校准本手范围下限。
     * 只有高手难度开启；轻松/标准沿用固定阈值，避免影响原有的难度梯度。
     */
    private val calibrated: Boolean = false,
) {

    private class Stats {
        var hands = 0
        var vpipHands = 0
        var pfrHands = 0
        var betsFaced = 0
        var foldsToBet = 0
        var callsVsBet = 0
        var raisesVsBet = 0
        var aggressiveActions = 0
        var passiveActions = 0
        var flopFaced = 0
        var flopFolds = 0
        var turnFaced = 0
        var turnFolds = 0
        var riverFaced = 0
        var riverFolds = 0
        var probeBets = 0
        var probeOpps = 0
    }

    private val stats = HashMap<Int, Stats>()
    private val handVpip = HashSet<Int>()
    private val handPfr = HashSet<Int>()
    private val handFloors = HashMap<Int, Double>()

    /** 每一手开始时调用：重置本手标记，并累计“参与过的手数”。 */
    fun onHandStarted(seats: List<Int>) {
        handVpip.clear()
        handPfr.clear()
        handFloors.clear()
        seats.forEach { stats.getOrPut(it) { Stats() }.hands++ }
    }

    /**
     * 在动作真正执行前调用，这样还能读到跟注额等上下文。
     * [facingBet] 表示这次行动是否面对下注（过牌/主动下注为 false）。
     */
    fun record(
        seat: Int,
        street: Street,
        action: Action,
        facingBet: Boolean,
        allIn: Boolean,
    ) {
        val s = stats.getOrPut(seat) { Stats() }

        if (facingBet) {
            s.betsFaced++
            when (action) {
                Action.Fold -> s.foldsToBet++
                Action.Call -> s.callsVsBet++
                is Action.Raise -> s.raisesVsBet++
                else -> Unit
            }
            when (street) {
                Street.FLOP -> {
                    s.flopFaced++
                    if (action == Action.Fold) s.flopFolds++
                }
                Street.TURN -> {
                    s.turnFaced++
                    if (action == Action.Fold) s.turnFolds++
                }
                Street.RIVER -> {
                    s.riverFaced++
                    if (action == Action.Fold) s.riverFolds++
                }
                else -> Unit
            }
        }

        when (action) {
            is Action.Raise -> s.aggressiveActions++
            Action.Call -> s.passiveActions++
            else -> Unit
        }

        if (street == Street.PREFLOP) {
            val voluntary = action is Action.Raise || (action is Action.Call && facingBet)
            if (voluntary && handVpip.add(seat)) s.vpipHands++
            if (action is Action.Raise && handPfr.add(seat)) s.pfrHands++
        } else if (!facingBet) {
            // 翻后「过牌到该玩家」的首次行动：下注计入 probe，过牌计机会。
            when (action) {
                is Action.Raise -> { s.probeBets++; s.probeOpps++ }
                Action.Check -> s.probeOpps++
                else -> Unit
            }
        }

        // 本手范围下限：动作越强，范围越窄。
        // 高手难度按对手自己的松紧校准：松凶玩家加注范围很宽，不能一律按 0.80 收紧。
        val base = baseFloor(seat)
        val current = handFloors[seat] ?: base
        val next = if (calibrated) {
            val v = vpip(seat)
            val preflopRaiseFloor = (0.55 + (1.0 - v) * 0.30).coerceIn(0.55, 0.88)
            val preflopCallFloor = (0.45 + (1.0 - v) * 0.20).coerceIn(0.45, 0.70)
            val postflopRaiseFloor = (base + 0.16).coerceIn(0.45, 0.88)
            when {
                allIn -> max(current, 0.90)
                street == Street.PREFLOP && action is Action.Raise -> max(current, preflopRaiseFloor)
                street == Street.PREFLOP && action is Action.Call -> max(current, preflopCallFloor)
                action is Action.Raise -> max(current, postflopRaiseFloor)
                action is Action.Call && facingBet -> max(current, base + 0.01)
                action is Action.Check -> max(base, current - 0.03)
                else -> current
            }
        } else {
            when {
                allIn -> max(current, 0.90)
                street == Street.PREFLOP && action is Action.Raise -> max(current, 0.80)
                street == Street.PREFLOP && action is Action.Call -> max(current, 0.52)
                action is Action.Raise -> max(current, base + 0.05)
                action is Action.Call && facingBet -> max(current, base + 0.02)
                action is Action.Check -> max(base, current - 0.03)
                else -> current
            }
        }
        handFloors[seat] = next.coerceIn(0.05, 0.92)
    }

    /** 对手当前手牌范围的下限（百分位）。0 表示完全随机。 */
    fun floorFor(seat: Int): Double {
        val base = baseFloor(seat)
        return (handFloors[seat] ?: base).coerceIn(0.0, 0.92)
    }

    /** 对手的翻前入池率（已收缩）。 */
    fun vpip(seat: Int): Double {
        val s = stats[seat] ?: return 0.33
        return ((s.vpipHands + 3.0) / (s.hands + 9.0)).coerceIn(0.05, 0.90)
    }

    /** 对手的翻前加注率（已收缩）。 */
    fun pfr(seat: Int): Double {
        val s = stats[seat] ?: return 0.10
        return ((s.pfrHands + 1.5) / (s.hands + 9.0)).coerceIn(0.0, 0.90)
    }

    /** 对手面对下注的弃牌率（已收缩）。 */
    fun foldToBet(seat: Int): Double {
        val s = stats[seat] ?: return 0.45
        return ((s.foldsToBet + 4.0) / (s.betsFaced + 9.0)).coerceIn(0.10, 0.80)
    }

    /**
     * 某个街道面对下注的弃牌率：样本少时向该玩家的整体弃牌率收缩，
     * 用来区分「翻牌跟得多、转牌/河牌爱弃牌」和「一路跟到底」的对手。
     */
    fun foldToBetOn(seat: Int, street: Street): Double {
        if (street == Street.PREFLOP) return foldToBet(seat)
        val s = stats[seat] ?: return 0.45
        val faced: Int
        val folds: Int
        when (street) {
            Street.FLOP -> {
                faced = s.flopFaced
                folds = s.flopFolds
            }
            Street.TURN -> {
                faced = s.turnFaced
                folds = s.turnFolds
            }
            Street.RIVER -> {
                faced = s.riverFaced
                folds = s.riverFolds
            }
            else -> return foldToBet(seat)
        }
        val overall = foldToBet(seat)
        if (faced < 2) return overall
        return ((folds + overall * 6.0) / (faced + 6.0)).coerceIn(0.10, 0.80)
    }

    /** 翻后无人下注时该玩家主动下注（偷池/探针下注）的频率（已向 1/3 先验收缩）。 */
    fun probeRate(seat: Int): Double {
        val s = stats[seat] ?: return 0.33
        return ((s.probeBets + 1.0) / (s.probeOpps + 3.0)).coerceIn(0.05, 0.95)
    }

    /** 总体激进度：0 偏被动，1 偏激进。 */
    fun aggression(seat: Int): Double {
        val s = stats[seat] ?: return 0.35
        val total = s.aggressiveActions + s.passiveActions
        return ((s.aggressiveActions + 3.0) / (total + 8.0)).coerceIn(0.10, 0.90)
    }

    fun handsSeen(seat: Int): Int = stats[seat]?.hands ?: 0

    /** 返回未经收缩的原始统计，供风格画像展示；缺失座位返回全 0。 */
    fun profile(seat: Int): SeatProfile {
        val s = stats[seat] ?: return SeatProfile()
        return SeatProfile(
            hands = s.hands,
            vpipHands = s.vpipHands,
            pfrHands = s.pfrHands,
            betsFaced = s.betsFaced,
            foldsToBet = s.foldsToBet,
            callsVsBet = s.callsVsBet,
            raisesVsBet = s.raisesVsBet,
            aggressiveActions = s.aggressiveActions,
            passiveActions = s.passiveActions,
        )
    }

    /** 综合所有仍在牌局中的对手，得到诈唬/价值/跟注的调整系数。 */
    fun exploitFor(seats: List<Int>, street: Street? = null): ExploitProfile {
        if (seats.isEmpty()) return ExploitProfile()
        var fold = 0.0
        var bluff = 0.0
        var value = 0.0
        var call = 0.0
        seats.forEach { seat ->
            val f = if (street != null) foldToBetOn(seat, street) else foldToBet(seat)
            val v = vpip(seat)
            val a = aggression(seat)
            fold += f
            bluff += (0.62 + (f - 0.42) * 2.1).coerceIn(0.45, 1.75)
            value += (0.72 + (1.0 - f) * 1.05 + (v - 0.30) * 0.65).coerceIn(0.60, 1.55)
            call += (0.80 + (a - 0.35) * 1.05 + (v - 0.30) * 0.45).coerceIn(0.65, 1.35)
        }
        val n = seats.size.toDouble()
        return ExploitProfile(
            foldToBet = (fold / n).coerceIn(0.10, 0.80),
            bluffMultiplier = (bluff / n).coerceIn(0.45, 1.75),
            valueMultiplier = (value / n).coerceIn(0.60, 1.55),
            callMultiplier = (call / n).coerceIn(0.65, 1.35),
        )
    }

    /** 人类可读的风格，供调试/日志使用。 */
    fun styleLabel(seat: Int, tableSize: Int = 6): String =
        tr(playerStyle(seat, tableSize).labelRes)

    /** 结构化的风格，供 UI 选择说明文案。 */
    fun playerStyle(seat: Int, tableSize: Int = 6): PlayerStyle {
        if ((stats[seat]?.hands ?: 0) < 8) return PlayerStyle.UNKNOWN
        val v = vpip(seat)
        val p = pfr(seat)
        val a = aggression(seat)
        val f = foldToBet(seat)
        // 同样的 VPIP，在 2 人桌和 9 人桌的含义完全不同，阈值要随人数调整。
        val players = tableSize.coerceIn(2, 9)
        val looseThreshold = when (players) {
            2 -> 0.65
            3 -> 0.50
            4, 5 -> 0.45
            6, 7 -> 0.40
            else -> 0.34
        }
        val rockThreshold = when (players) {
            2 -> 0.40
            3 -> 0.28
            4, 5, 6, 7 -> 0.18
            else -> 0.15
        }
        val maniacThreshold = (looseThreshold + 0.15).coerceAtMost(0.75)
        // 主动既看翻前加注率，也看翻后加注/跟注比例；两者都低才算被动。
        val aggressive = a >= 0.42 || (p >= 0.16 && a >= 0.32)
        val passive = a < 0.32 && p < 0.16
        return when {
            v >= maniacThreshold && aggressive && a >= 0.50 -> PlayerStyle.MANIAC
            v >= looseThreshold && aggressive -> PlayerStyle.LAG
            v >= looseThreshold -> PlayerStyle.CALLING_STATION
            v <= rockThreshold -> PlayerStyle.ROCK
            aggressive -> PlayerStyle.TAG
            f >= 0.58 -> PlayerStyle.FOLDS_OFTEN
            passive -> PlayerStyle.WEAK_TIGHT
            else -> PlayerStyle.BALANCED
        }
    }

    private fun baseFloor(seat: Int): Double {
        val s = stats[seat] ?: return 0.30
        val v = ((s.vpipHands + 3.0) / (s.hands + 9.0)).coerceIn(0.05, 0.90)
        // 入池越宽，范围下限越低。
        return (1.02 - v).coerceIn(0.15, 0.82)
    }

    fun toJson(): String {
        val root = JSONObject()
        stats.forEach { (seat, s) ->
            root.put(
                seat.toString(),
                JSONObject().apply {
                    put("hands", s.hands)
                    put("vpip", s.vpipHands)
                    put("pfr", s.pfrHands)
                    put("faced", s.betsFaced)
                    put("folds", s.foldsToBet)
                    put("calls", s.callsVsBet)
                    put("raises", s.raisesVsBet)
                    put("agg", s.aggressiveActions)
                    put("passive", s.passiveActions)
                    put("flopFaced", s.flopFaced)
                    put("flopFolds", s.flopFolds)
                    put("turnFaced", s.turnFaced)
                    put("turnFolds", s.turnFolds)
                    put("riverFaced", s.riverFaced)
                    put("riverFolds", s.riverFolds)
                    put("probeBets", s.probeBets)
                    put("probeOpps", s.probeOpps)
                },
            )
        }
        return root.toString()
    }

    fun restore(raw: String?) {
        stats.clear()
        handVpip.clear()
        handPfr.clear()
        handFloors.clear()
        if (raw.isNullOrBlank()) return
        runCatching {
            val root = JSONObject(raw)
            root.keys().forEach { key ->
                val seat = key.toIntOrNull() ?: return@forEach
                val o = root.optJSONObject(key) ?: return@forEach
                val s = Stats().apply {
                    hands = o.optInt("hands")
                    vpipHands = o.optInt("vpip")
                    pfrHands = o.optInt("pfr")
                    betsFaced = o.optInt("faced")
                    foldsToBet = o.optInt("folds")
                    callsVsBet = o.optInt("calls")
                    raisesVsBet = o.optInt("raises")
                    aggressiveActions = o.optInt("agg")
                    passiveActions = o.optInt("passive")
                    flopFaced = o.optInt("flopFaced")
                    flopFolds = o.optInt("flopFolds")
                    turnFaced = o.optInt("turnFaced")
                    turnFolds = o.optInt("turnFolds")
                    riverFaced = o.optInt("riverFaced")
                    riverFolds = o.optInt("riverFolds")
                    probeBets = o.optInt("probeBets")
                    probeOpps = o.optInt("probeOpps")
                }
                stats[seat] = s
            }
        }
    }
}
