package com.hfq.holdem

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.hfq.holdem.R
import com.hfq.holdem.engine.Action
import com.hfq.holdem.i18n.PlayerNames
import com.hfq.holdem.i18n.tr
import com.hfq.holdem.engine.ChipDenominations
import com.hfq.holdem.engine.Difficulty
import com.hfq.holdem.engine.GameEngine
import com.hfq.holdem.engine.Phase
import com.hfq.holdem.engine.RoomConfig
import com.hfq.holdem.net.Mp
import com.hfq.holdem.net.MpGuestBridge
import com.hfq.holdem.net.MpSeats
import com.hfq.holdem.ui.ChipFlight
import com.hfq.holdem.ui.ChipFlightKind
import com.hfq.holdem.ui.GameUi
import com.hfq.holdem.ui.PlayerUi
import com.hfq.holdem.ui.Screen
import com.hfq.holdem.ui.SpeechUi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min

/**
 * 联机客人端：不跑任何引擎逻辑，只把房主发来的脱敏快照镜像成本地引擎，
 * 再按自己的座位旋转成界面状态（「我」永远在 0 号位）；
 * 出牌 / 下一手 / 戳机器人 / 发言全部原样上行给房主。
 */
class GuestViewModel(app: Application) : AndroidViewModel(app), MpGuestBridge {

    var ui by mutableStateOf(GameUi())
        private set

    private val mp = Mp.get(app)
    private var engine: GameEngine? = null
    private var mySeat = 0
    private var config = RoomConfig()

    private val speechList = ArrayDeque<SpeechUi>()
    private var bubbleSpeech: SpeechUi? = null
    private var bubbleJob: Job? = null
    /** 本机刚戳过、还在等房主 LLM 回复的机器人（本机显示座位）。 */
    private var speechBusySeat = -1
    private var speechError: String? = null

    private val chipFlights = ArrayDeque<ChipFlight>()
    private var chipFlightId = 0L
    private var pokeTimeoutJob: Job? = null

    // 日志：引擎日志是滚动窗口，这里持续拷贝增量，保证整局日志不缩水。
    private val logLines = ArrayDeque<String>()
    private var lastSyncedLogLine: String? = null
    private var loggedHand = -1

    init {
        mp.guestBridge = this
    }

    // ---------- 房主消息 ----------

    override fun onWelcome(seat: Int, room: JSONObject) {
        mySeat = seat
        mp.guestRoomUpdated(room.optJSONArray("players") ?: JSONArray())
    }

    override fun onRoomUpdate(players: JSONArray) {
        mp.guestRoomUpdated(players)
    }

    override fun onStartGame(seat: Int, config: JSONObject, players: JSONArray, trashTalk: Boolean) {
        mySeat = seat
        val difficulty = runCatching {
            Difficulty.valueOf(config.optString("difficulty", "NORMAL"))
        }.getOrDefault(Difficulty.NORMAL)
        this.config = RoomConfig(
            playerCount = config.optInt("seats", 2).coerceIn(2, 9),
            startingChips = config.optInt("chips", 1000),
            smallBlind = config.optInt("sb", 10),
            bigBlind = config.optInt("bb", 20),
            difficulty = difficulty,
            playerName = PlayerNames.random(),
            maxChip = config.optInt(
                "maxChip",
                ChipDenominations.capFor(config.optInt("seats", 2), config.optInt("chips", 1000)),
            ),
        )
        speechList.clear()
        bubbleSpeech = null
        bubbleJob?.cancel()
        bubbleJob = null
        speechBusySeat = -1
        speechError = null
        chipFlights.clear()
        logLines.clear()
        lastSyncedLogLine = null
        loggedHand = -1
        engine = null
        ui = GameUi(
            screen = Screen.GAME,
            config = this.config,
            multiplayer = true,
            trashTalkEnabled = trashTalk,
            showWinRate = false,
        )
    }

    override fun onState(engineJson: String) {
        if (ui.screen != Screen.GAME) return
        val obj = runCatching { JSONObject(engineJson) }.getOrNull()
        if (obj == null) {
            android.util.Log.e("HoldemMp", "state parse FAILED, len=${engineJson.length}")
            return
        }
        android.util.Log.d(
            "HoldemMp",
            "state ok: hand=${obj.optInt("handNumber")} seats=${obj.optJSONArray("players")?.length()}",
        )
        val committedBefore = engine?.players?.map { it.totalCommitted }?.toIntArray()
        val winsBefore = engine?.players?.map { it.winAmount }?.toIntArray()
        val prevHand = engine?.handNumber
        val e = (engine ?: GameEngine(config)).apply { restoreFrom(obj) }
        engine = e
        syncLog(e)
        // 新手牌从 0 开始记投入：上一手的 totalCommitted 不能当基准。
        val newHand = prevHand != null && prevHand != e.handNumber
        recordChipFlights(
            e,
            if (newHand) IntArray(e.players.size) else committedBefore,
            if (newHand) IntArray(e.players.size) else winsBefore,
        )
        refresh(e)
    }

    override fun onSpeech(
        seat: Int,
        name: String,
        avatar: String,
        text: String,
        isHuman: Boolean,
        pokeSeat: Int,
    ) {
        if (ui.screen != Screen.GAME) return
        val e = engine
        val localSeat = if (e != null) MpSeats.toLocal(seat, mySeat, e.players.size) else 0
        val speech = SpeechUi(
            seat = localSeat,
            name = name,
            avatar = avatar,
            text = text,
            isHuman = isHuman,
        )
        speechList.addLast(speech)
        speechError = null
        pokeTimeoutJob?.cancel()
        // 等待圈该清就清；所有发言（人类聊天、机器人吐槽）都在说话人头像旁弹气泡。
        if (speechBusySeat == localSeat) speechBusySeat = -1
        showBubble(speech)
        refresh(e)
    }

    override fun onOver(text: String) {
        ui = ui.copy(
            gameOver = true,
            humanBusted = false,
            spectating = false,
            gameOverText = text,
        )
    }

    override fun onKicked(reason: String) {
        resetToLobby()
    }

    // ---------- 本机操作 ----------

    /** 仅触发 VM 创建：init 里把 guestBridge 挂到 Mp 单例，必须早于任何联机消息。 */
    fun ensureBridge() = Unit

    fun act(action: Action) {
        val e = engine ?: return
        if (ui.gameOver) return
        if (e.phase != Phase.BETTING || e.toAct != mySeat || !e.canAct(mySeat)) return
        val type = when (action) {
            Action.Fold -> "fold"
            Action.Check -> "check"
            Action.Call -> "call"
            is Action.Raise -> "raise"
        }
        val to = if (action is Action.Raise) action.to else 0
        if (!mp.guestAction(type, to)) {
            speechError = tr(R.string.net_disconnected)
            refresh(e)
        }
    }

    fun nextHand() {
        if (ui.gameOver) return
        val e = engine ?: return
        if (e.phase != Phase.HAND_OVER) return
        mp.guestNextHand()
    }

    /** [seat] 是本机显示座位。 */
    fun pokeBot(seat: Int) {
        val e = engine ?: return
        if (!ui.trashTalkEnabled) return
        if (!canInteract(e)) {
            speechError = tr(R.string.vm_need_your_turn)
            refresh(e)
            return
        }
        if (speechBusySeat >= 0) return
        val abs = MpSeats.toAbsolute(seat, mySeat, e.players.size)
        if (mp.guestPoke(abs)) {
            speechBusySeat = seat
            // 房主忙时会丢弃请求；超时未回就把等待圈收掉，避免永远转圈。
            pokeTimeoutJob?.cancel()
            pokeTimeoutJob = viewModelScope.launch {
                delay(POKE_TIMEOUT_MS)
                if (speechBusySeat == seat) {
                    speechBusySeat = -1
                    speechError = tr(R.string.vm_bot_no_reply)
                    refresh(engine)
                }
            }
        }
        refresh(e)
    }

    /** 发言（聊天）：任何时候都可以说；联机时不需要开启垃圾话。 */
    fun speak(text: String) {
        val e = engine ?: return
        val content = text.trim().replace('\n', ' ')
        if (content.isEmpty()) return
        mp.guestChat(content.take(120))
    }

    fun leave() {
        mp.guestLeave()
        resetToLobby()
    }

    // ---------- 内部 ----------

    private fun canInteract(e: GameEngine): Boolean = when {
        e.phase == Phase.HAND_OVER -> true
        e.phase == Phase.BETTING && e.toAct == mySeat && e.canAct(mySeat) -> true
        else -> false
    }

    private fun resetToLobby() {
        bubbleJob?.cancel()
        bubbleJob = null
        bubbleSpeech = null
        engine = null
        speechList.clear()
        speechBusySeat = -1
        speechError = null
        chipFlights.clear()
        logLines.clear()
        lastSyncedLogLine = null
        loggedHand = -1
        ui = GameUi(screen = Screen.LOBBY)
    }

    private fun showBubble(speech: SpeechUi) {
        bubbleJob?.cancel()
        bubbleSpeech = speech
        bubbleJob = viewModelScope.launch {
            delay(BUBBLE_DURATION_MS)
            if (bubbleSpeech === speech) {
                bubbleSpeech = null
                bubbleJob = null
                refresh(engine)
            }
        }
    }

    /**
     * 对比前后两份快照的投入/赢额，在本地推演筹码飞行动画；
     * 座位全部换成本机显示座位，和房主端的动画表现一致。
     */
    private fun recordChipFlights(
        e: GameEngine,
        committedBefore: IntArray?,
        winsBefore: IntArray?,
    ) {
        val cb = committedBefore ?: return
        val n = e.players.size
        val planned = mutableListOf<ChipFlight>()
        // 超注退回：没被跟注的部分从底池飞回自己面前。
        e.players.forEach { p ->
            val refund = cb.getOrElse(p.seat) { 0 } - p.totalCommitted
            if (refund > 0) {
                planned += ChipFlight(
                    id = ++chipFlightId,
                    kind = ChipFlightKind.REFUND,
                    seat = MpSeats.toLocal(p.seat, mySeat, n),
                    amount = refund,
                    chipCount = ChipDenominations.decompose(refund, e.config.maxChip).values.sum(),
                )
            }
        }
        val winners = e.players.filter { p ->
            winsBefore != null && p.winAmount > winsBefore.getOrElse(p.seat) { 0 }
        }
        if (winners.isNotEmpty()) {
            if (e.potChipStack.isNotEmpty()) {
                planned += ChipFlight(
                    id = ++chipFlightId,
                    kind = ChipFlightKind.WIN,
                    chipCount = e.potChipStack.size,
                    potStack = e.potChipStack.toList(),
                    winShares = winners.associate {
                        MpSeats.toLocal(it.seat, mySeat, n) to it.winAmount
                    },
                )
            }
        } else {
            e.players.forEach { p ->
                val betDelta = p.totalCommitted - cb.getOrElse(p.seat) { 0 }
                if (betDelta > 0) {
                    planned += ChipFlight(
                        id = ++chipFlightId,
                        kind = ChipFlightKind.BET,
                        seat = MpSeats.toLocal(p.seat, mySeat, n),
                        amount = betDelta,
                        chipCount = ChipDenominations.decompose(betDelta, e.config.maxChip).values.sum(),
                    )
                }
            }
        }
        if (planned.isNotEmpty()) {
            chipFlights.clear()
            planned.takeLast(12).forEach { chipFlights.addLast(it) }
        }
    }

    private fun syncLog(e: GameEngine) {
        if (e.handNumber != loggedHand) {
            loggedHand = e.handNumber
            lastSyncedLogLine = null
            if (logLines.isNotEmpty() && logLines.lastOrNull() != "") {
                logLines.addLast("")
            }
        }
        val log = e.log
        if (log.isEmpty()) return
        val start = if (lastSyncedLogLine == null) {
            0
        } else {
            val index = log.lastIndexOf(lastSyncedLogLine)
            if (index >= 0) index + 1 else 0
        }
        if (start >= log.size) return
        for (i in start until log.size) {
            val raw = log[i]
            val actor = e.players.firstOrNull { p ->
                raw.startsWith(p.name + " ") && !raw.startsWith(p.avatar + " ")
            }
            logLines.addLast(if (actor != null) "${actor.avatar} $raw" else raw)
        }
        lastSyncedLogLine = log.last()
        while (logLines.size > LOG_LINES_LIMIT) logLines.removeFirst()
    }

    /** 把镜像引擎按本机座位旋转成界面状态。 */
    private fun refresh(e: GameEngine?) {
        if (e == null || ui.screen != Screen.GAME) return
        val n = e.players.size
        val me = e.players.getOrNull(mySeat) ?: return
        val myTurn = e.phase == Phase.BETTING && e.toAct == mySeat && e.canAct(mySeat)
        val toCall = max(0, e.currentBet - me.streetBet)
        val maxTo = e.maxRaiseToFor(mySeat)
        val canRaise = myTurn && maxTo > e.currentBet && me.chips > 0
        val minTo = if (canRaise) e.minRaiseToFor(mySeat) else 0
        val canCheck = e.currentBet == me.streetBet

        val seats = (0 until n).mapNotNull { local ->
            val abs = MpSeats.toAbsolute(local, mySeat, n)
            val p = e.players.getOrNull(abs) ?: return@mapNotNull null
            PlayerUi(
                seat = local,
                name = p.name,
                avatar = p.avatar,
                isHuman = abs == mySeat,
                chips = p.chips,
                difficulty = if (abs == mySeat) null else p.difficulty,
                bet = p.streetBet,
                hole = p.hole.toList(),
                faceUp = p.hole.isNotEmpty() && (abs == mySeat || (e.showdownReveal && !p.folded)),
                folded = p.folded,
                allIn = p.allIn,
                inHand = p.inHand,
                isDealer = e.dealerSeat == abs,
                isTurn = e.phase == Phase.BETTING && e.toAct == abs,
                isThinking = false,
                lastAction = p.lastAction,
                handName = p.handName,
                winAmount = p.winAmount,
                bestFive = p.bestFive?.toList() ?: emptyList(),
                out = p.chips <= 0 && !p.inHand,
                totalCommitted = p.totalCommitted,
            )
        }

        ui = ui.copy(
            players = seats,
            board = e.board.toList(),
            pot = e.pot,
            potChips = e.potChips.toMap(),
            potChipStack = e.potChipStack.toList(),
            chipFlights = chipFlights.toList(),
            streetLabel = e.street.label,
            handNumber = e.handNumber,
            dealerSeat = MpSeats.toLocal(e.dealerSeat, mySeat, n),
            actorSeat = MpSeats.toLocal(e.toAct, mySeat, n),
            isHumanTurn = myTurn,
            callAmount = min(toCall, me.chips),
            canCheck = canCheck,
            canRaise = canRaise,
            minRaiseTo = minTo,
            maxRaiseTo = maxTo,
            currentBet = e.currentBet,
            phase = e.phase,
            message = e.message,
            log = logLines.toList(),
            handOver = e.phase == Phase.HAND_OVER,
            showdown = e.showdownReveal,
            resultLines = e.resultLines,
            thinkingSeat = -1,
            showWinRate = false,
            winRate = null,
            winRateCalculating = false,
            speeches = speechList.toList(),
            speechBusySeat = speechBusySeat,
            speechError = speechError,
            timeMachineEnabled = false,
            timeMachinePoints = emptyList(),
            bubbleSpeech = bubbleSpeech,
            humanProfile = null,
        )
    }

    private companion object {
        const val BUBBLE_DURATION_MS = 5000L
        const val POKE_TIMEOUT_MS = 15_000L
        const val LOG_LINES_LIMIT = 600
    }
}
