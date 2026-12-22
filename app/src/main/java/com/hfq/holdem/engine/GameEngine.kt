package com.hfq.holdem.engine

import android.util.Log
import androidx.annotation.StringRes
import com.hfq.holdem.R
import com.hfq.holdem.i18n.PlayerNames
import com.hfq.holdem.i18n.tr
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

enum class Street {
    PREFLOP,
    FLOP,
    TURN,
    RIVER,
    SHOWDOWN,
    ;

    val label: String
        get() = when (this) {
            PREFLOP -> tr(R.string.street_preflop)
            FLOP -> tr(R.string.street_flop)
            TURN -> tr(R.string.street_turn)
            RIVER -> tr(R.string.street_river)
            SHOWDOWN -> tr(R.string.street_showdown)
        }
}

enum class Phase {
    BETTING,
    ADVANCE,
    HAND_OVER,
}

enum class Difficulty(
    @StringRes val labelRes: Int,
    @StringRes val descRes: Int,
    val sims: Int,
    val noise: Double,
) {
    EASY(R.string.difficulty_easy_label, R.string.difficulty_easy_desc, 320, 0.090),
    // 标准：2026-12-17 起与旧高手同配置（sims/noise 同 HARD，BotBrain 内各门控同样放开），
    // 拉开与轻松档的差距；与高手的差距由 NN 精英策略（NnPlayer）承担。
    NORMAL(R.string.difficulty_normal_label, R.string.difficulty_normal_desc, 1400, 0.010),
    HARD(R.string.difficulty_hard_label, R.string.difficulty_hard_desc, 1400, 0.010),
}

data class RoomConfig @JvmOverloads constructor(
    val playerCount: Int = 6,
    val startingChips: Int = 1000,
    val smallBlind: Int = 10,
    val bigBlind: Int = 20,
    val difficulty: Difficulty = Difficulty.NORMAL,
    val playerName: String = PlayerNames.random(),
    val playerAvatar: String = "\uD83D\uDE0E",
    /** 本局最大筹码面额（按全桌筹码 / 摞上限推算）；默认使用标准面额里最大的。 */
    val maxChip: Int = ChipDenominations.VALUES.first(),
    /**
     * 自定义各机器人座位的难度覆盖（索引 0 对应座位 1，索引 1 对应座位 2……）。
     * 空列表表示全部机器人沿用 [difficulty]；旧存档与联机房间默认空列表。
     */
    val botDifficulties: List<Difficulty> = emptyList(),
) {
    /** 指定座位使用的机器人难度；座位 0（真人）或列表缺省时回退到 [difficulty]。 */
    fun botDifficultyAt(seat: Int): Difficulty {
        if (seat <= 0) return difficulty
        return botDifficulties.getOrNull(seat - 1) ?: difficulty
    }

    /** 本局是否存在不同难度的机器人（用于牌桌顶栏显示「自定义」）。 */
    fun hasMixedBotDifficulties(): Boolean {
        if (botDifficulties.isEmpty() || playerCount <= 2) return false
        val first = botDifficultyAt(1)
        return (2 until playerCount).any { botDifficultyAt(it) != first }
    }

    /** 按座位顺序展开后的全部机器人难度（长度 = playerCount - 1）。 */
    fun normalizedBotDifficulties(): List<Difficulty> =
        (1 until playerCount).map { botDifficultyAt(it) }
}

sealed class Action {
    data object Fold : Action()
    data object Check : Action()
    data object Call : Action()
    data class Raise(val to: Int) : Action()
}

class PlayerState(
    val seat: Int,
    var name: String,
    var avatar: String,
    val isHuman: Boolean,
    var chips: Int,
    /** 机器人难度（真人/联机远程真人座位为 null），头像难度徽章与逐座位 brain 用。 */
    var difficulty: Difficulty? = null,
) {
    var hole: IntArray = IntArray(0)
    var inHand: Boolean = false
    var folded: Boolean = false
    var allIn: Boolean = false
    var streetBet: Int = 0
    var totalCommitted: Int = 0
    var hasActed: Boolean = false
    /** 本街玩家最近一次动作是过牌（用于识别 check-raise 等延迟策略；行动后/街道切换重置）。 */
    var checkedThisStreet: Boolean = false
    var lastAction: String? = null
    var winAmount: Int = 0
    var handName: String? = null
    var bestFive: IntArray? = null

    val isOut: Boolean get() = chips <= 0
}

class GameEngine(
    val config: RoomConfig,
    seed: Long = System.nanoTime(),
) {
    val players = mutableListOf<PlayerState>()
    val board = mutableListOf<Int>()
    val log = mutableListOf<String>()
    val winners = linkedMapOf<Int, Int>()

    var dealerSeat: Int = -1
        private set
    var handNumber: Int = 0
        private set
    var street: Street = Street.PREFLOP
        private set
    var phase: Phase = Phase.HAND_OVER
        private set
    var currentBet: Int = 0
        private set
    var minRaise: Int = config.bigBlind
        private set
    var toAct: Int = -1
        private set
    var message: String = ""
        private set
    var showdownReveal: Boolean = false
        private set
    var resultLines: List<String> = emptyList()
        private set
    var lastAggressor: Int = -1
        private set

    val smallBlind: Int get() = config.smallBlind
    val bigBlind: Int get() = config.bigBlind
    // 结算后底池已被赢家收走，界面显示 0；各玩家的「本手投入」仍保留在状态快照里。
    val pot: Int
        get() = if (phase == Phase.HAND_OVER) 0 else players.sumOf { it.totalCommitted }
    /** 底池里实际收到的筹码：面额 -> 数量，跨手结算保留到下一手开始。 */
    val potChips = linkedMapOf<Int, Int>()
    /** 底池筹码的入池顺序，界面按这个顺序只往上叠，不重新排列已有筹码。 */
    val potChipStack = mutableListOf<Int>()
    val human: PlayerState get() = players[0]

    private var deck = IntArray(0)
    private var deckIndex = 0
    private val rng = Random(seed)

    /** 整局固定种子；每一手的牌堆都由它和手号确定，回退后重玩可复现同样的发牌。 */
    var gameSeed: Long = seed
        private set

    init {
        val pool = BOT_TABLE.shuffled(rng)
        for (i in 0 until config.playerCount) {
            if (i == 0) {
                players += PlayerState(0, config.playerName, config.playerAvatar, true, config.startingChips)
            } else {
                val bot = pool[(i - 1) % pool.size]
                players += PlayerState(
                    seat = i,
                    name = bot.first,
                    avatar = bot.second,
                    isHuman = false,
                    chips = config.startingChips,
                    difficulty = config.botDifficultyAt(i),
                )
            }
        }
    }

    private fun addLog(text: String) {
        log += text
        while (log.size > 24) log.removeAt(0)
    }

    private fun draw(): Int = deck[deckIndex++]

    /**
     * 每一手用「整局种子 + 手号」重新生成牌堆。
     * 这样时光机回退到之前的任意时刻后，后续每一手的发牌仍与回退前完全一致。
     */
    private fun freshDeck(): IntArray {
        val handRng = Random(gameSeed + handNumber * 1_000_003L)
        val cards = IntArray(52) { it }
        for (i in cards.lastIndex downTo 1) {
            val j = handRng.nextInt(i + 1)
            val t = cards[i]
            cards[i] = cards[j]
            cards[j] = t
        }
        return cards
    }

    private fun nextSeatWithChips(from: Int): Int {
        val n = players.size
        for (i in 1..n) {
            val s = ((from + i) % n + n) % n
            if (players[s].chips > 0) return s
        }
        return -1
    }

    private fun nextInHandSeat(from: Int): Int {
        val n = players.size
        for (i in 1..n) {
            val s = ((from + i) % n + n) % n
            if (players[s].inHand) return s
        }
        return -1
    }

    private fun needsAction(p: PlayerState): Boolean {
        return p.inHand && !p.folded && !p.allIn &&
            (!p.hasActed || p.streetBet < currentBet)
    }

    private fun findNextActorInclusive(from: Int): Int {
        val n = players.size
        for (i in 0 until n) {
            val s = ((from + i) % n + n) % n
            if (needsAction(players[s])) return s
        }
        return -1
    }

    private fun actingCount(): Int = players.count { it.inHand && !it.folded && !it.allIn }

    private fun nonFoldedCount(): Int = players.count { it.inHand && !it.folded }

    fun startHand(): Boolean {
        val alive = players.filter { it.chips > 0 }
        if (alive.size < 2) {
            phase = Phase.HAND_OVER
            message = tr(R.string.engine_game_over)
            return false
        }
        handNumber++
        board.clear()
        winners.clear()
        log.clear()
        resultLines = emptyList()
        showdownReveal = false
        lastAggressor = -1
        deck = freshDeck()
        deckIndex = 0
        potChips.clear()
        potChipStack.clear()

        players.forEach { p ->
            p.hole = IntArray(0)
            p.inHand = false
            p.folded = false
            p.allIn = false
            p.streetBet = 0
            p.totalCommitted = 0
            p.hasActed = false
            p.checkedThisStreet = false
            p.lastAction = null
            p.winAmount = 0
            p.handName = null
            p.bestFive = null
        }

        dealerSeat = nextSeatWithChips(dealerSeat)
        if (dealerSeat < 0) {
            phase = Phase.HAND_OVER
            return false
        }
        alive.forEach { it.inHand = true }

        var s = dealerSeat
        repeat(2) {
            repeat(players.size) {
                s = (s + 1) % players.size
                val p = players[s]
                if (p.inHand) {
                    p.hole = p.hole + draw()
                }
            }
        }


        val inHandCount = players.count { it.inHand }
        val sbSeat: Int
        val bbSeat: Int
        if (inHandCount == 2) {
            sbSeat = dealerSeat
            bbSeat = nextInHandSeat(dealerSeat)
        } else {
            sbSeat = nextInHandSeat(dealerSeat)
            bbSeat = nextInHandSeat(sbSeat)
        }

        postBlind(players[sbSeat], smallBlind)
        postBlind(players[bbSeat], bigBlind)

        currentBet = bigBlind
        minRaise = bigBlind
        street = Street.PREFLOP
        phase = Phase.BETTING
        players.forEach { it.hasActed = false }

        val startFrom = if (inHandCount == 2) sbSeat else (bbSeat + 1) % players.size
        val first = findNextActorInclusive(startFrom)
        if (first < 0) {
            toAct = -1
            phase = Phase.ADVANCE
        } else {
            toAct = first
        }
        message = if (toAct >= 0) {
            tr(R.string.engine_new_hand_first, players[toAct].name)
        } else {
            tr(R.string.engine_new_hand)
        }
        addLog(tr(R.string.engine_hand_start, handNumber, smallBlind, bigBlind))
        players.firstOrNull { it.isHuman && it.inHand && it.hole.isNotEmpty() }?.let { human ->
            addLog(
                tr(
                    R.string.engine_hole_cards,
                    human.name,
                    human.hole.joinToString(" ") { CardUtil.label(it) },
                ),
            )
        }
        Log.d(
            "HoldemEngine",
            "hand=$handNumber dealer=$dealerSeat sb=$sbSeat(${players[sbSeat].name}) " +
                "bb=$bbSeat(${players[bbSeat].name}) first=$toAct(${players.getOrNull(toAct)?.name})",
        )
        return true
    }

    private fun postBlind(p: PlayerState, amount: Int) {
        val pay = min(amount, p.chips)
        p.chips -= pay
        p.streetBet += pay
        p.totalCommitted += pay
        addPotChips(pay)
        if (p.chips == 0) p.allIn = true
        p.lastAction = tr(R.string.engine_blind, pay)
        p.hasActed = false
        p.checkedThisStreet = false
        // 盲注入池即全下的玩家不会再有行动日志，这里补一条，否则结算时
        // 「短码只赢一小份」看起来像分池分错了。
        if (p.allIn) addLog(tr(R.string.engine_blind_all_in, p.name, pay))
    }

    fun minRaiseToFor(seat: Int): Int {
        val p = players[seat]
        val maxTo = p.streetBet + p.chips
        return if (currentBet <= 0) {
            min(bigBlind, maxTo)
        } else {
            min(currentBet + minRaise, maxTo)
        }
    }

    fun maxRaiseToFor(seat: Int): Int = players[seat].streetBet + players[seat].chips

    fun canAct(seat: Int): Boolean {
        val p = players[seat]
        return phase == Phase.BETTING && seat == toAct && p.inHand && !p.folded && !p.allIn
    }

    fun applyAction(seat: Int, action: Action): Boolean {
        if (!canAct(seat)) return false
        val p = players[seat]
        val toCall = max(0, currentBet - p.streetBet)
        val wasBet = currentBet
        Log.d(
            "HoldemEngine",
            "action seat=$seat(${p.name}) $action toCall=$toCall pot=$pot " +
                "streetBet=${p.streetBet} currentBet=$currentBet",
        )

        when (action) {
            Action.Fold -> {
                p.folded = true
                p.hasActed = true
                p.checkedThisStreet = false
                p.lastAction = tr(R.string.engine_fold)
                message = tr(R.string.engine_fold_action, p.name)
                addLog(message)
            }

            Action.Check -> {
                if (toCall > 0) {
                    return doCall(p, toCall)
                }
                p.hasActed = true
                p.checkedThisStreet = true
                p.lastAction = tr(R.string.engine_check)
                message = tr(R.string.engine_check_action, p.name)
                addLog(message)
            }

            Action.Call -> {
                return doCall(p, toCall)
            }

            is Action.Raise -> {
                val maxTo = p.streetBet + p.chips
                var target = action.to.coerceAtMost(maxTo)
                if (target <= currentBet) {
                    return doCall(p, toCall)
                }
                val isAllIn = target == maxTo
                val requiredMin = if (currentBet <= 0) bigBlind else currentBet + minRaise
                if (!isAllIn && target < requiredMin) {
                    target = min(requiredMin, maxTo)
                }
                val pay = target - p.streetBet
                commit(p, pay)
                val raiseSize = target - currentBet
                currentBet = target
                if (raiseSize >= minRaise) minRaise = raiseSize
                p.hasActed = true
                p.checkedThisStreet = false
                players.forEach { other ->
                    if (other.seat != p.seat && other.inHand && !other.folded && !other.allIn) {
                        other.hasActed = false
                    }
                }
                lastAggressor = p.seat
                p.lastAction = when {
                    p.allIn -> tr(R.string.engine_all_in, p.streetBet)
                    wasBet <= 0 -> tr(R.string.engine_bet, p.streetBet)
                    else -> tr(R.string.engine_raise_to, p.streetBet)
                }
                message = when {
                    p.allIn -> tr(R.string.engine_all_in_action, p.name, p.streetBet)
                    wasBet <= 0 -> tr(R.string.engine_bet_action, p.name, p.streetBet)
                    else -> tr(R.string.engine_raise_action, p.name, p.streetBet)
                }
                addLog(message)
            }
        }

        advanceAfterAction(seat)
        Log.d(
            "HoldemEngine",
            "done seat=$seat(${p.name}) streetBet=${p.streetBet} currentBet=$currentBet " +
                "last=${p.lastAction} msg=$message phase=$phase toAct=$toAct pot=$pot",
        )
        return true
    }

    private fun doCall(p: PlayerState, toCall: Int): Boolean {
        val pay = min(toCall, p.chips)
        commit(p, pay)
        p.hasActed = true
        p.checkedThisStreet = false
        p.lastAction = if (p.allIn) {
            tr(R.string.engine_call_all_in, p.streetBet)
        } else {
            tr(R.string.engine_call, p.streetBet)
        }
        message = if (p.allIn) {
            tr(R.string.engine_call_all_in_action, p.name, p.streetBet)
        } else {
            tr(R.string.engine_call_action, p.name, p.streetBet)
        }
        addLog(message)
        advanceAfterAction(p.seat)
        return true
    }

    private fun commit(p: PlayerState, amount: Int) {
        val pay = min(amount, p.chips).coerceAtLeast(0)
        p.chips -= pay
        p.streetBet += pay
        p.totalCommitted += pay
        addPotChips(pay)
        if (p.chips == 0) p.allIn = true
    }

    /** 底池筹码逐笔累加：下注/加注只会往底池里加筹码，不会重新组合已有的筹码。 */
    private fun addPotChips(amount: Int) {
        if (amount <= 0) return
        val chips = ChipDenominations.decompose(amount, config.maxChip)
        ChipDenominations.add(potChips, chips)
        chips.forEach { (value, count) ->
            repeat(count) { potChipStack += value }
        }
    }

    /**
     * 按每位玩家的本手投入重建底池筹码。仅用于旧存档恢复（没有入池顺序字段）
     * 和取款兜底：退回/重排无法精确进行时，保证「筹码总额 == 底池金额」。
     */
    private fun rebuildPotChips() {
        potChips.clear()
        potChipStack.clear()
        players.forEach { addPotChips(it.totalCommitted) }
    }

    private fun advanceAfterAction(seat: Int) {
        if (nonFoldedCount() == 1) {
            finishByFold()
            return
        }
        if (!players.any { needsAction(it) }) {
            phase = Phase.ADVANCE
            toAct = -1
            return
        }
        val next = findNextActorInclusive((seat + 1) % players.size)
        if (next < 0) {
            phase = Phase.ADVANCE
            toAct = -1
        } else {
            toAct = next
        }
    }

    fun advanceStreet() {
        if (phase != Phase.ADVANCE) return
        players.forEach {
            it.streetBet = 0
            it.hasActed = false
            it.checkedThisStreet = false
            it.lastAction = null
        }
        currentBet = 0
        minRaise = bigBlind

        if (street == Street.RIVER) {
            showdown()
            return
        }

        draw() // burn
        when (street) {
            Street.PREFLOP -> {
                repeat(3) { board += draw() }
                street = Street.FLOP
                addLog(
                    tr(
                        R.string.engine_flop,
                        board.takeLast(3).joinToString(" ") { CardUtil.label(it) },
                    ),
                )
            }
            Street.FLOP -> {
                board += draw()
                street = Street.TURN
                addLog(tr(R.string.engine_turn, CardUtil.label(board.last())))
            }
            Street.TURN -> {
                board += draw()
                street = Street.RIVER
                addLog(tr(R.string.engine_river, CardUtil.label(board.last())))
            }
            else -> Unit
        }

        if (nonFoldedCount() <= 1) {
            finishByFold()
            return
        }

        message = tr(
            R.string.engine_street_board,
            street.label,
            board.joinToString(" ") { CardUtil.label(it) },
        )

        if (actingCount() <= 1) {
            phase = Phase.ADVANCE
            toAct = -1
            return
        }

        val first = findNextActorInclusive((dealerSeat + 1) % players.size)
        if (first < 0) {
            phase = Phase.ADVANCE
            toAct = -1
        } else {
            phase = Phase.BETTING
            toAct = first
            message = tr(R.string.engine_street_first, street.label, players[first].name)
        }
    }

    private fun returnUncalled() {
        val sorted = players.sortedByDescending { it.totalCommitted }
        val top = sorted.firstOrNull() ?: return
        val second = sorted.getOrNull(1)?.totalCommitted ?: 0
        if (top.totalCommitted > second) {
            val refund = top.totalCommitted - second
            top.chips += refund
            top.totalCommitted -= refund
            top.streetBet = (top.streetBet - refund).coerceAtLeast(0)
            removePotChips(refund)
        }
    }

    /**
     * 弃牌结束时退回赢家吃不到的超额投入：每个对手最多只输到赢家的投入额，
     * 超出的部分原样退回（例如短码大盲全下 5、小盲弃牌时，小盲多出的 5 要退回）。
     * 常见情况赢家投入最多，不会触发；此时整池原样归赢家。
     */
    private fun refundExcessOverWinner(winner: PlayerState) {
        players.forEach { p ->
            if (p.seat == winner.seat) return@forEach
            val excess = p.totalCommitted - winner.totalCommitted
            if (excess > 0) {
                p.chips += excess
                p.totalCommitted -= excess
                p.streetBet = (p.streetBet - excess).coerceAtLeast(0)
                removePotChips(excess)
            }
        }
    }

    /**
     * 从底池账本里取回 [refund]（未跟注部分退回下注者）。
     * 尽量原样拿走底池里已有的筹码：先试大面额整额取回——退回的通常就是
     * 刚才那笔超额下注本身；凑不齐再从小面额逐枚拿、拿最小一枚找零。
     * 只动退款涉及的几枚，摊牌时飞向赢家的仍是桌面上看着积累起来的那堆筹码。
     */
    private fun removePotChips(refund: Int) {
        val plan = takePlan(refund, smallestFirst = false, allowChange = false)
            ?: takePlan(refund, smallestFirst = true, allowChange = true)
        if (plan == null) {
            // 理论上到不了（退款必然不超过底池总额）：兜底保证总额一致。
            rebuildPotChips()
            return
        }
        plan.removed.forEach { (value, count) -> repeat(count) { takeFromPot(value) } }
        plan.change.forEach { (value, count) ->
            ChipDenominations.add(potChips, mapOf(value to count))
            repeat(count) { potChipStack += value }
        }
    }

    private class RefundPlan(
        val removed: MutableMap<Int, Int>,
        val change: Map<Int, Int> = emptyMap(),
    )

    /** 在账本副本上模拟取款，不直接改底池；[smallestFirst] 从小面额拿，[allowChange] 允许拿一枚找零。 */
    private fun takePlan(refund: Int, smallestFirst: Boolean, allowChange: Boolean): RefundPlan? {
        val scratch = LinkedHashMap(potChips)
        val order = if (smallestFirst) ChipDenominations.VALUES.reversed() else ChipDenominations.VALUES.toList()
        val removed = linkedMapOf<Int, Int>()
        var rest = refund
        for (value in order) {
            while (rest >= value && (scratch[value] ?: 0) > 0) {
                scratch[value] = scratch[value]!! - 1
                if (scratch[value] == 0) scratch.remove(value)
                removed[value] = (removed[value] ?: 0) + 1
                rest -= value
            }
        }
        if (rest > 0) {
            if (!allowChange) return null
            // 剩余筹码面额都比 rest 大：拿最小的一枚找零，尽量少动原有筹码。
            val cover = ChipDenominations.VALUES.reversed().firstOrNull { (scratch[it] ?: 0) > 0 }
                ?: return null
            scratch[cover] = scratch[cover]!! - 1
            if (scratch[cover] == 0) scratch.remove(cover)
            removed[cover] = (removed[cover] ?: 0) + 1
            val change = cover - rest
            return if (change > 0) {
                RefundPlan(removed, ChipDenominations.decompose(change, config.maxChip))
            } else {
                RefundPlan(removed)
            }
        }
        return RefundPlan(removed)
    }

    private fun takeFromPot(value: Int) {
        ChipDenominations.remove(potChips, mapOf(value to 1))
        val i = potChipStack.lastIndexOf(value)
        if (i >= 0) potChipStack.removeAt(i)
    }

    private fun finishByFold() {
        val winner = players.first { it.inHand && !it.folded }
        // 弃牌结束：赢家收走桌面上整堆底池，自己投进去的部分也算「赢得底池」，
        // 与界面显示的底池金额一致（否则会出现「底池 30、只赢 20」的错觉）。
        // 只有赢家是短码全下、别人投得比他多时，才把赢家吃不到的超额部分退回。
        refundExcessOverWinner(winner)
        val amount = pot
        winner.chips += amount
        winner.winAmount = amount
        winners.clear()
        winners[winner.seat] = amount
        showdownReveal = false
        phase = Phase.HAND_OVER
        toAct = -1
        message = tr(R.string.engine_win_pot, winner.name, CardUtil.formatChips(amount))
        resultLines = listOf(
            tr(
                R.string.engine_win_by_fold,
                "${winner.avatar} ${winner.name}",
                CardUtil.formatChips(amount),
            ),
        )
        addLog(message)
    }

    private fun showdown() {
        street = Street.SHOWDOWN
        showdownReveal = true
        returnUncalled()

        val fullBoard = board.toIntArray()
        val contenders = players.filter { it.inHand && !it.folded }
        val scores = HashMap<Int, Int>()
        contenders.forEach { p ->
            val cards = p.hole + fullBoard
            val score = HandEvaluator.score(cards)
            scores[p.seat] = score
            p.handName = HandEvaluator.describe(score)
            p.bestFive = HandEvaluator.bestFive(cards)
        }

        val winMap = IntArray(players.size)
        val levels = players.map { it.totalCommitted }.filter { it > 0 }.distinct().sorted()
        var prev = 0
        for (level in levels) {
            var amount = 0
            for (p in players) {
                amount += (min(p.totalCommitted, level) - prev).coerceAtLeast(0)
            }
            if (amount > 0) {
                val eligible = contenders.filter { it.totalCommitted >= level }
                if (eligible.isNotEmpty()) {
                    val best = eligible.maxOf { scores[it.seat] ?: 0 }
                    val potWinners = eligible.filter { scores[it.seat] == best }
                    val share = amount / potWinners.size
                    var remainder = amount % potWinners.size
                    potWinners.forEach { winMap[it.seat] += share }
                    var s = dealerSeat
                    var guard = 0
                    while (remainder > 0 && guard < players.size) {
                        s = (s + 1) % players.size
                        if (potWinners.any { it.seat == s }) {
                            winMap[s]++
                            remainder--
                        }
                        guard++
                    }
                }
            }
            prev = level
        }

        players.forEachIndexed { i, p ->
            if (winMap[i] > 0) {
                p.chips += winMap[i]
                p.winAmount = winMap[i]
                winners[p.seat] = winMap[i]
            }
        }

        // 摊牌结果完整写进日志：先列出所有亮牌玩家的底牌和牌型，再列出所有赢家。
        // 含「 底牌 」的行会被垃圾话上下文过滤，不会泄露给 LLM。
        contenders.forEach { p ->
            addLog(
                tr(
                    R.string.engine_showdown,
                    p.avatar,
                    p.name,
                    p.hole.joinToString(" ") { CardUtil.label(it) },
                    p.handName ?: "",
                ),
            )
        }
        val lines = mutableListOf<String>()
        winners.forEach { (seat, amount) ->
            val p = players[seat]
            lines += tr(
                R.string.engine_win_hand,
                p.avatar,
                p.name,
                CardUtil.formatChips(amount),
                p.handName ?: "",
            )
        }
        if (lines.isEmpty()) lines += tr(R.string.engine_no_winner)
        resultLines = lines
        message = lines.first()
        phase = Phase.HAND_OVER
        toAct = -1
        lines.forEach { addLog(it) }
    }

    /** 序列化当前牌局，供进程被回收后恢复。 */
    fun toJson(): JSONObject = JSONObject().apply {
        put("seed", gameSeed)
        put("dealerSeat", dealerSeat)
        put("handNumber", handNumber)
        put("street", street.name)
        put("phase", phase.name)
        put("currentBet", currentBet)
        put("minRaise", minRaise)
        put("toAct", toAct)
        put("message", message)
        put("showdownReveal", showdownReveal)
        put("lastAggressor", lastAggressor)
        put("deckIndex", deckIndex)
        put("deck", deck.toJsonArray())
        put("board", JSONArray(board))
        put("log", JSONArray(log))
        put("resultLines", JSONArray(resultLines))
        put(
            "winners",
            JSONObject().apply {
                winners.forEach { (seat, amount) -> put(seat.toString(), amount) }
            },
        )
        put(
            "potChips",
            JSONObject().apply {
                potChips.forEach { (value, count) -> put(value.toString(), count) }
            },
        )
        put("potChipStack", JSONArray().apply { potChipStack.forEach { put(it) } })
        put(
            "players",
            JSONArray().apply {
                players.forEach { p ->
                    put(
                        JSONObject().apply {
                            put("seat", p.seat)
                            put("name", p.name)
                            put("avatar", p.avatar)
                            put("isHuman", p.isHuman)
                            put("difficulty", p.difficulty?.name ?: JSONObject.NULL)
                            put("chips", p.chips)
                            put("hole", p.hole.toJsonArray())
                            put("inHand", p.inHand)
                            put("folded", p.folded)
                            put("allIn", p.allIn)
                            put("streetBet", p.streetBet)
                            put("totalCommitted", p.totalCommitted)
                            put("hasActed", p.hasActed)
                            put("checkedThisStreet", p.checkedThisStreet)
                            put("lastAction", p.lastAction ?: JSONObject.NULL)
                            put("winAmount", p.winAmount)
                            put("handName", p.handName ?: JSONObject.NULL)
                            p.bestFive?.let { put("bestFive", it.toJsonArray()) }
                        },
                    )
                }
            },
        )
    }

    /** 用 [toJson] 的结果覆盖当前引擎状态。配置仍以构造函数传入的为准。 */
    fun restoreFrom(json: JSONObject) {
        gameSeed = json.optLong("seed", gameSeed)
        dealerSeat = json.optInt("dealerSeat", -1)
        handNumber = json.optInt("handNumber", 0)
        street = runCatching { Street.valueOf(json.optString("street")) }
            .getOrDefault(Street.PREFLOP)
        phase = runCatching { Phase.valueOf(json.optString("phase")) }
            .getOrDefault(Phase.HAND_OVER)
        currentBet = json.optInt("currentBet", 0)
        minRaise = json.optInt("minRaise", bigBlind)
        toAct = json.optInt("toAct", -1)
        message = json.optString("message")
        showdownReveal = json.optBoolean("showdownReveal")
        lastAggressor = json.optInt("lastAggressor", -1)
        deckIndex = json.optInt("deckIndex", 0)
        deck = json.optJSONArray("deck").toIntArray()

        players.clear()
        val playerArray = json.optJSONArray("players") ?: JSONArray()
        for (i in 0 until playerArray.length()) {
            val o = playerArray.optJSONObject(i) ?: continue
            val p = PlayerState(
                seat = o.optInt("seat", i),
                name = o.optString("name"),
                avatar = o.optString("avatar"),
                isHuman = o.optBoolean("isHuman"),
                chips = o.optInt("chips"),
            )
            p.difficulty = when {
                !o.has("difficulty") ->
                    // 旧存档/旧快照没有逐座位难度：非真人座位回退到房间配置。
                    if (p.isHuman) null else config.botDifficultyAt(p.seat)
                o.isNull("difficulty") -> null
                else -> runCatching { Difficulty.valueOf(o.optString("difficulty")) }.getOrNull()
            }
            p.hole = o.optJSONArray("hole").toIntArray()
            p.inHand = o.optBoolean("inHand")
            p.folded = o.optBoolean("folded")
            p.allIn = o.optBoolean("allIn")
            p.streetBet = o.optInt("streetBet")
            p.totalCommitted = o.optInt("totalCommitted")
            p.hasActed = o.optBoolean("hasActed")
            p.checkedThisStreet = o.optBoolean("checkedThisStreet", false)
            p.lastAction = if (o.isNull("lastAction")) null else o.optString("lastAction")
            p.winAmount = o.optInt("winAmount")
            p.handName = if (o.isNull("handName")) null else o.optString("handName")
            p.bestFive = o.optJSONArray("bestFive")?.toIntArray()
            players += p
        }

        board.clear()
        json.optJSONArray("board").toIntArray().forEach { board += it }

        log.clear()
        val logArray = json.optJSONArray("log") ?: JSONArray()
        for (i in 0 until logArray.length()) log += logArray.optString(i)

        resultLines = buildList {
            val arr = json.optJSONArray("resultLines") ?: JSONArray()
            for (i in 0 until arr.length()) add(arr.optString(i))
        }

        winners.clear()
        json.optJSONObject("winners")?.let { obj ->
            obj.keys().forEach { key ->
                val seat = key.toIntOrNull() ?: return@forEach
                winners[seat] = obj.optInt(key)
            }
        }
        // 底池筹码优先按入池顺序恢复；旧存档没有这个字段时按每位玩家的本手投入重建。
        val stackJson = json.optJSONArray("potChipStack")
        if (stackJson != null && stackJson.length() > 0) {
            potChips.clear()
            potChipStack.clear()
            for (i in 0 until stackJson.length()) {
                val value = stackJson.optInt(i)
                if (value > 0) {
                    potChipStack += value
                    potChips[value] = (potChips[value] ?: 0) + 1
                }
            }
        } else {
            rebuildPotChips()
        }
    }

    private fun IntArray.toJsonArray(): JSONArray = JSONArray().apply {
        forEach { put(it) }
    }

    private fun JSONArray?.toIntArray(): IntArray {
        if (this == null) return IntArray(0)
        return IntArray(length()) { optInt(it) }
    }

    companion object {
        /** 机器人名字随语言变化；名字在开局时写进存档，之后不再随语言切换。 */
        private val BOT_AVATARS = listOf(
            "\uD83E\uDD8A",
            "\uD83D\uDC3B",
            "\uD83D\uDC3C",
            "\uD83E\uDD81",
            "\uD83D\uDC2F",
            "\uD83D\uDC38",
            "\uD83E\uDD89",
            "\uD83D\uDC3A",
            "\uD83D\uDC30",
            "\uD83D\uDC35",
        )

        private val BOT_NAME_RES = listOf(
            R.string.bot_name_0,
            R.string.bot_name_1,
            R.string.bot_name_2,
            R.string.bot_name_3,
            R.string.bot_name_4,
            R.string.bot_name_5,
            R.string.bot_name_6,
            R.string.bot_name_7,
            R.string.bot_name_8,
            R.string.bot_name_9,
        )

        private val BOT_TABLE: List<Pair<String, String>>
            get() = BOT_NAME_RES.mapIndexed { i, res -> tr(res) to BOT_AVATARS[i] }
    }
}
