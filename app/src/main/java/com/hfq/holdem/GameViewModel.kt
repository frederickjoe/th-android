package com.hfq.holdem

import android.app.Application
import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.hfq.holdem.engine.Action
import com.hfq.holdem.engine.BotBrain
import com.hfq.holdem.engine.CardUtil
import com.hfq.holdem.engine.ChipDenominations
import com.hfq.holdem.engine.GameEngine
import com.hfq.holdem.engine.MonteCarlo
import com.hfq.holdem.engine.Phase
import com.hfq.holdem.engine.PlayerState
import com.hfq.holdem.engine.RoomConfig
import com.hfq.holdem.llm.LlmConfig
import com.hfq.holdem.llm.LlmService
import com.hfq.holdem.llm.ThinkingMode
import com.hfq.holdem.llm.TrashTalkPrompt
import com.hfq.holdem.llm.TrashTalkStyle
import com.hfq.holdem.ui.ChipFlight
import com.hfq.holdem.ui.ChipFlightTiming
import com.hfq.holdem.ui.GameUi
import com.hfq.holdem.ui.PlayerUi
import com.hfq.holdem.ui.PlayerProfileUi
import com.hfq.holdem.ui.Screen
import com.hfq.holdem.ui.SpeechUi
import com.hfq.holdem.ui.TimeMachinePointUi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

class GameViewModel(app: Application) : AndroidViewModel(app) {
    var ui by mutableStateOf(GameUi())
        private set

    private var engine: GameEngine? = null
    private var brain: BotBrain? = null
    private var job: Job? = null
    private var speechJob: Job? = null
    private val talkQueue = ArrayDeque<Int>()
    private var thinkingSeat = -1
    private var speechBusySeat = -1
    private var speechError: String? = null
    private val speechList = ArrayDeque<SpeechUi>()
    private val handHistory = ArrayDeque<String>()
    private val sessionLog = ArrayDeque<String>()
    private val talkTimeline = ArrayDeque<TalkEvent>()
    private val chipFlights = ArrayDeque<ChipFlight>()
    /** 当前这批筹码起飞（写入 ui）的时刻，用于计算动画还剩多久播完。 */
    private var chipFlightsAt = 0L
    private var chipFlightId = 0L
    private var loggedHand = -1
    private var loggedLines = 0
    // 存档限流：记录上次落盘时刻，高频刷新时不每次都序列化整局 JSON。
    private var lastPersistElapsed = 0L
    // 引擎日志是滚动窗口（最多 24 条），不能只靠 size 判断是否有新行。
    private var lastSyncedLogLine: String? = null
    private var chipsAtHandStart = IntArray(0)
    private var lastRecordedHand = -1
    private var showWinRate = true
    private var winRate: Double? = null
    private var winRateCalculating = false
    private var winRateJob: Job? = null
    private var winRateToken = 0
    private var timeMachineEnabled = false
    private val timeMachinePoints = ArrayDeque<TimeMachinePoint>()
    private var nextTimeMachinePointId = 1
    private var rewinding = false
    private var gameEpoch = 0
    private var bubbleSpeech: SpeechUi? = null
    private var bubbleJob: Job? = null

    init {
        restoreSavedGame()
    }

    fun startGame(config: RoomConfig) {
        job?.cancel()
        speechJob?.cancel()
        talkQueue.clear()
        GameStateStore.clear(getApplication())
        gameEpoch++
        rewinding = false
        bubbleJob?.cancel()
        bubbleJob = null
        bubbleSpeech = null
        thinkingSeat = -1
        speechBusySeat = -1
        speechError = null
        speechList.clear()
        handHistory.clear()
        sessionLog.clear()
        talkTimeline.clear()
        chipFlights.clear()
        loggedHand = -1
        loggedLines = 0
        lastSyncedLogLine = null
        chipsAtHandStart = IntArray(0)
        lastRecordedHand = -1
        clearWinRate()
        showWinRate = loadShowWinRate()
        timeMachineEnabled = loadTimeMachineEnabled()
        timeMachinePoints.clear()
        nextTimeMachinePointId = 1
        // 新的一局第一次刷新就落盘，不受上一局留下的限流时钟影响。
        lastPersistElapsed = 0L
        val newEngine = GameEngine(config)
        engine = newEngine
        brain = BotBrain(config.difficulty)
        ui = ui.copy(
            screen = Screen.GAME,
            config = config,
            gameOver = false,
            humanBusted = false,
            spectating = false,
            gameOverText = "",
            trashTalkEnabled = loadTrashTalkEnabled(),
            showWinRate = showWinRate,
            winRate = null,
            winRateCalculating = false,
            speeches = emptyList(),
            speechBusySeat = -1,
            speechError = null,
            timeMachineEnabled = timeMachineEnabled,
            timeMachinePoints = emptyList(),
            bubbleSpeech = null,
        )
        startHandInternal()
    }

    private fun startHandInternal() {
        val e = engine ?: return
        val chipsBefore = e.players.map { it.chips }.toIntArray()
        val committedBefore = e.players.map { it.totalCommitted }.toIntArray()
        val winsBefore = e.players.map { it.winAmount }.toIntArray()
        if (!e.startHand()) {
            evaluateEndState()
            refresh()
            return
        }
        chipFlights.clear()
        recordChipFlights(e, committedBefore, winsBefore)
        chipsAtHandStart = chipsBefore
        lastRecordedHand = -1
        clearWinRate()
        brain?.onHandStarted(e)
        refresh()
        drive()
    }

    private fun drive() {
        job?.cancel()
        val e = engine ?: return
        val b = brain ?: return
        job = viewModelScope.launch {
            while (isActive) {
                when (e.phase) {
                    Phase.HAND_OVER -> {
                        thinkingSeat = -1
                        // 全弃牌结束时最后一下下注的飞行刚起飞，先让它落进底池，
                        // 再播「底池 → 赢家」，两段动画不互相打断。
                        awaitChipFlights()
                        recordHandIfNeeded()
                        // 摊牌是在 advanceStreet() 里结算的，不会走 applyAction 的飞行记录，
                        // 这里补上「底池 → 赢家」的动画。
                        recordWinFlightsIfNeeded(e)
                        // 真人输光时立刻切到观战/终局面板，避免短暂显示「开始下一手」。
                        if (e.human.chips <= 0) evaluateEndState()
                        refresh()
                        // 展示摊牌结果，稍作停顿后判断是否终局；不再自动开始下一手。
                        delay(2200)
                        evaluateEndState()
                        // 一手结束是等待点，之后可能长时间没有事件，存档要立即落盘。
                        refresh(forcePersist = true)
                        return@launch
                    }

                    Phase.ADVANCE -> {
                        thinkingSeat = -1
                        // 等上一批筹码落袋再发牌，公共牌出现时桌面上没有还在飞的钱。
                        awaitChipFlights()
                        refresh()
                        delay(800)
                        if (!isActive) return@launch
                        e.advanceStreet()
                        refresh()
                    }

                    Phase.BETTING -> {
                        val seat = e.toAct
                        if (seat < 0) {
                            refresh()
                            return@launch
                        }
                        val player = e.players[seat]
                        if (player.isHuman) {
                            thinkingSeat = -1
                            captureTimeMachinePoint(e)
                            startWinRate(e)
                            // 轮到真人是停等点，之后可能长时间没有事件，存档要立即落盘。
                            refresh(forcePersist = true)
                            return@launch
                        }
                        // 上一批筹码还在飞时先等它落袋：这一批的 applyAction 会
                        // 把上一批从界面上直接顶掉，bot 的钱不能凭空消失。
                        awaitChipFlights()
                        thinkingSeat = seat
                        refresh()
                        val action = withContext(Dispatchers.Default) { b.decide(e, seat) }
                        delay(420L + Random.nextLong(520L))
                        if (!isActive) return@launch
                        if (e.phase == Phase.BETTING && e.toAct == seat) {
                            b.observeAction(e, seat, action)
                            val committedBefore = e.players.map { it.totalCommitted }.toIntArray()
                            val winsBefore = e.players.map { it.winAmount }.toIntArray()
                            e.applyAction(seat, action)
                            recordChipFlights(e, committedBefore, winsBefore, actorSeat = seat)
                        }
                        thinkingSeat = -1
                        refresh()
                    }
                }
            }
        }
    }

    fun act(action: Action) {
        if (rewinding) return
        val e = engine ?: return
        if (ui.gameOver) return
        if (e.canAct(0)) {
            brain?.observeAction(e, 0, action)
            val committedBefore = e.players.map { it.totalCommitted }.toIntArray()
            val winsBefore = e.players.map { it.winAmount }.toIntArray()
            e.applyAction(0, action)
            recordChipFlights(e, committedBefore, winsBefore, actorSeat = 0)
            thinkingSeat = -1
            refresh(forcePersist = true)
            drive()
        }
    }

    fun nextHandNow() {
        if (rewinding) return
        val e = engine ?: return
        if (ui.gameOver) return
        if (e.phase != Phase.HAND_OVER) return
        val aliveBots = e.players.count { !it.isHuman && it.chips > 0 }
        if (e.human.chips <= 0 || aliveBots == 0) {
            evaluateEndState()
            refresh()
            return
        }
        job?.cancel()
        talkQueue.clear()
        val chipsBefore = e.players.map { it.chips }.toIntArray()
        if (!e.startHand()) {
            evaluateEndState()
            refresh()
            return
        }
        chipsAtHandStart = chipsBefore
        lastRecordedHand = -1
        clearWinRate()
        brain?.onHandStarted(e)
        refresh()
        drive()
    }

    /** 观战模式下开始下一手：真人筹码为 0，不参与发牌，只由机器人继续对局。 */
    fun continueSpectating() {
        if (rewinding) return
        val e = engine ?: return
        if (ui.gameOver) return
        if (!ui.spectating) return
        if (e.phase != Phase.HAND_OVER) return
        job?.cancel()
        talkQueue.clear()
        val chipsBefore = e.players.map { it.chips }.toIntArray()
        if (!e.startHand()) {
            evaluateEndState()
            refresh()
            return
        }
        chipsAtHandStart = chipsBefore
        lastRecordedHand = -1
        clearWinRate()
        brain?.onHandStarted(e)
        refresh()
        drive()
    }

    fun restart() {
        startGame(ui.config)
    }

    fun rebuy() {
        if (rewinding) return
        val e = engine ?: return
        if (e.human.chips > 0) return
        job?.cancel()
        talkQueue.clear()
        e.human.chips += ui.config.startingChips
        ui = ui.copy(gameOver = false, humanBusted = false, spectating = false, gameOverText = "")
        val chipsBefore = e.players.map { it.chips }.toIntArray()
        if (!e.startHand()) {
            evaluateEndState()
            refresh()
            return
        }
        chipsAtHandStart = chipsBefore
        lastRecordedHand = -1
        clearWinRate()
        brain?.onHandStarted(e)
        refresh()
        drive()
    }

    fun leaveToLobby() {
        job?.cancel()
        speechJob?.cancel()
        talkQueue.clear()
        clearWinRate()
        GameStateStore.clear(getApplication())
        gameEpoch++
        rewinding = false
        bubbleJob?.cancel()
        bubbleJob = null
        bubbleSpeech = null
        job = null
        engine = null
        brain = null
        thinkingSeat = -1
        speechBusySeat = -1
        speechError = null
        speechList.clear()
        handHistory.clear()
        sessionLog.clear()
        talkTimeline.clear()
        chipFlights.clear()
        loggedHand = -1
        loggedLines = 0
        lastSyncedLogLine = null
        chipsAtHandStart = IntArray(0)
        lastRecordedHand = -1
        timeMachinePoints.clear()
        nextTimeMachinePointId = 1
        ui = GameUi(screen = Screen.LOBBY, config = ui.config)
    }

    /**
     * 时光机：回到之前某个「轮到真人行动」的时刻。
     * 快照里带着当时的完整牌堆，因此当前这一手的后续发牌不会改变；
     * 之后每一手也会由固定种子按手号重新生成，和回退前保持一致。
     */
    fun rewindToTimePoint(id: Int) {
        if (!timeMachineEnabled || rewinding) return
        val e = engine ?: return
        val index = timeMachinePoints.indexOfFirst { it.id == id }
        if (index < 0) return
        val point = timeMachinePoints[index]
        val epoch = gameEpoch
        val running = job

        rewinding = true
        speechJob?.cancel()
        speechJob = null
        talkQueue.clear()
        bubbleJob?.cancel()
        bubbleJob = null
        bubbleSpeech = null
        clearWinRate()
        thinkingSeat = -1
        speechBusySeat = -1
        speechError = null

        viewModelScope.launch {
            try {
                // 等当前机器人的决策协程退出，避免它还在读牌桌时恢复快照。
                running?.cancelAndJoin()
                if (epoch != gameEpoch || engine !== e) return@launch
                val parsed = runCatching { org.json.JSONObject(point.engineJson) }.getOrNull()
                    ?: return@launch
                job = null
                e.restoreFrom(parsed)
                brain?.restoreStats(point.opponentStatsJson)

                sessionLog.clear()
                sessionLog.addAll(point.sessionLog)
                alignLogCursor(e)
                handHistory.clear()
                handHistory.addAll(point.handHistory)
                speechList.clear()
                speechList.addAll(point.speeches)
                talkTimeline.clear()
                chipFlights.clear()
                talkTimeline.addAll(point.timeline)
                chipsAtHandStart = point.chipsAtHandStart.copyOf()
                lastRecordedHand = point.lastRecordedHand
                loggedHand = point.loggedHand
                loggedLines = point.loggedLines

                // 回到该时刻后，后面那些旧时间线已经作废。
                while (timeMachinePoints.size > index + 1) timeMachinePoints.removeLast()

                ui = ui.copy(gameOver = false, humanBusted = false, spectating = false, gameOverText = "")
                refresh(forcePersist = true)
                drive()
            } finally {
                if (epoch == gameEpoch) rewinding = false
            }
        }
    }

    /** 真人每次可以行动前调用，记录一个完整的回退点。 */
    private fun captureTimeMachinePoint(e: GameEngine) {
        if (!timeMachineEnabled) return
        if (e.phase != Phase.BETTING || e.toAct != 0 || !e.canAct(0)) return
        val snapshot = e.toJson().toString()
        if (timeMachinePoints.lastOrNull()?.engineJson == snapshot) return
        val human = e.human
        val callAmount = min(max(0, e.currentBet - human.streetBet), human.chips)
        timeMachinePoints.addLast(
            TimeMachinePoint(
                id = nextTimeMachinePointId++,
                engineJson = snapshot,
                handNumber = e.handNumber,
                streetLabel = e.street.label,
                pot = e.pot,
                humanChips = human.chips,
                callAmount = callAmount,
                sessionLog = sessionLog.toList(),
                handHistory = handHistory.toList(),
                speeches = speechList.toList(),
                timeline = talkTimeline.toList(),
                chipsAtHandStart = chipsAtHandStart.copyOf(),
                lastRecordedHand = lastRecordedHand,
                loggedHand = loggedHand,
                loggedLines = loggedLines,
                opponentStatsJson = brain?.statsJson() ?: "",
            ),
        )
        while (timeMachinePoints.size > TIME_MACHINE_LIMIT) timeMachinePoints.removeFirst()
    }

    /** 记录本手每个玩家的筹码变化，只保留最近 10 手。 */
    private fun recordHandIfNeeded() {
        val e = engine ?: return
        if (e.phase != Phase.HAND_OVER) return
        if (lastRecordedHand == e.handNumber) return
        lastRecordedHand = e.handNumber
        if (chipsAtHandStart.isEmpty()) return
        // 先同步本手最后的赢家日志，再把整手盈亏作为结算事件追加到时间线。
        syncSessionLog(e)
        val changes = e.players.mapIndexedNotNull { index, p ->
            val before = chipsAtHandStart.getOrNull(index) ?: return@mapIndexedNotNull null
            val delta = p.chips - before
            if (delta == 0) null else "${p.name} ${if (delta > 0) "+" else ""}${CardUtil.formatChips(delta)}"
        }
        if (changes.isNotEmpty()) {
            val summary = "第${e.handNumber}手结算：${changes.joinToString("，")}"
            handHistory.addLast(summary)
            while (handHistory.size > 10) handHistory.removeFirst()
            talkTimeline.addLast(TalkEvent(e.handNumber, summary))
            while (talkTimeline.size > TALK_TIMELINE_LIMIT) talkTimeline.removeFirst()
        }
    }

    /**
     * 可以互动的时机：轮到自己行动，或一手刚刚结束（此时摊牌结果最适合吐槽）。
     * 牌局彻底结束后仍然允许，方便在胜负已定时和机器人互相吐槽。
     */
    private fun canInteract(): Boolean {
        val e = engine ?: return false
        return when {
            e.phase == Phase.HAND_OVER -> true
            e.phase == Phase.BETTING && e.toAct == 0 && e.canAct(0) -> true
            else -> false
        }
    }

    /** 真人在可以互动时发言，加入牌桌发言列表。 */
    fun speak(text: String) {
        if (rewinding) return
        if (!ui.trashTalkEnabled) return
        val e = engine ?: return
        val content = text.trim().replace('\n', ' ')
        if (content.isEmpty()) return
        if (!canInteract()) {
            showSpeechError("轮到你行动或本手结束时才能发言")
            return
        }
        speechError = null
        addSpeech(e.human, content.take(120), isHuman = true)
        refresh()
    }

    /** 点击机器人头像，让 LLM 结合牌桌上下文说一句垃圾话。 */
    fun requestBotTalk(seat: Int) {
        if (rewinding) return
        if (!ui.trashTalkEnabled) return
        val e = engine ?: return
        if (!canInteract()) {
            showSpeechError("轮到你行动或本手结束时才能和机器人互动")
            return
        }
        if (seat <= 0 || seat >= e.players.size) return
        val config = loadLlmConfig()
        if (!config.isConfigured) {
            showSpeechError("请先在大厅「高级设置」里配置 LLM 服务")
            return
        }
        if (speechBusySeat >= 0) {
            // 上一个机器人还在请求时把点击排队，等它说完再拼接最新上下文。
            if (talkQueue.size < TALK_QUEUE_LIMIT && seat !in talkQueue) {
                talkQueue.addLast(seat)
            }
            return
        }
        startBotTalk(seat)
    }

    private fun startBotTalk(seat: Int) {
        val e = engine ?: return
        if (!canInteract()) {
            talkQueue.clear()
            return
        }
        val config = loadLlmConfig()
        if (!config.isConfigured) {
            talkQueue.clear()
            showSpeechError("请先在大厅「高级设置」里配置 LLM 服务")
            return
        }
        val target = e.players.getOrNull(seat) ?: return
        // 在发起请求前快照上下文和风格；上一句已经写入时间线，会出现在这里。
        val context = buildTalkContext(target)
        val style = loadTrashTalkStyle()
        speechBusySeat = seat
        speechError = null
        refresh()
        speechJob?.cancel()
        speechJob = viewModelScope.launch {
            val result = LlmService.chat(
                config = config,
                system = systemPrompt(target.name, style),
                user = context,
            )
            speechBusySeat = -1
            speechJob = null
            result.onSuccess { line ->
                val speech = addSpeech(target, line, isHuman = false)
                showBubble(speech)
                refresh()
                startNextQueuedTalk()
            }.onFailure { err ->
                talkQueue.clear()
                speechError = "吐槽失败：${LlmService.friendlyError(err)}"
                refresh()
            }
        }
    }

    /** 上一个机器人说完后，用包含这句话的新上下文继续处理排队的头像。 */
    private fun startNextQueuedTalk() {
        if (talkQueue.isEmpty() || speechBusySeat >= 0) return
        if (!canInteract()) {
            talkQueue.clear()
            return
        }
        startBotTalk(talkQueue.removeFirst())
    }

    /** 让刚说出的吐槽在头像旁的气泡里停留几秒。 */
    private fun showBubble(speech: SpeechUi) {
        bubbleJob?.cancel()
        bubbleSpeech = speech
        bubbleJob = viewModelScope.launch {
            delay(BUBBLE_DURATION_MS)
            if (bubbleSpeech === speech) {
                bubbleSpeech = null
                bubbleJob = null
                refresh()
            }
        }
    }

    private fun addSpeech(player: PlayerState, text: String, isHuman: Boolean): SpeechUi {
        // 先把已经发生但尚未同步的动作写进时间线，保证发言插在正确位置。
        engine?.let { syncSessionLog(it) }
        val speech = SpeechUi(
            seat = player.seat,
            name = player.name,
            avatar = player.avatar,
            text = text,
            isHuman = isHuman,
        )
        speechList.addLast(speech)
        // 界面保留全部吐槽，不在这里截断；提示词窗口由 TalkPromptWindow 单独限制。
        talkTimeline.addLast(
            TalkEvent(
                handNumber = engine?.handNumber ?: 0,
                text = TalkSpeechText.format(speech.avatar, speech.name, speech.text),
                isSpeech = true,
            ),
        )
        while (talkTimeline.size > TALK_TIMELINE_LIMIT) talkTimeline.removeFirst()
        return speech
    }

    private fun showSpeechError(text: String) {
        speechError = text
        refresh()
        viewModelScope.launch {
            delay(4000)
            if (speechError == text) {
                speechError = null
                refresh()
            }
        }
    }

    private fun loadLlmConfig(): LlmConfig {
        val prefs = getApplication<Application>()
            .getSharedPreferences("holdem_lobby", Context.MODE_PRIVATE)
        return LlmConfig(
            baseUrl = prefs.getString("llm_base_url", "").orEmpty(),
            apiKey = prefs.getString("llm_api_key", "").orEmpty(),
            model = prefs.getString("llm_model", "").orEmpty(),
            thinkingEnabled = prefs.getBoolean("llm_thinking_enabled", false),
            thinkingMode = ThinkingMode.fromId(prefs.getString("llm_thinking_mode", null)),
        )
    }

    /** 没有配置 LLM 的全新安装默认关闭垃圾话，避免分享出去后出现配置报错。 */
    private fun loadTrashTalkEnabled(): Boolean {
        val prefs = getApplication<Application>()
            .getSharedPreferences("holdem_lobby", Context.MODE_PRIVATE)
        val llmConfigured = prefs.getString("llm_base_url", "").orEmpty().isNotBlank() &&
            prefs.getString("llm_model", "").orEmpty().isNotBlank()
        return prefs.getBoolean("llm_trash_talk", llmConfigured)
    }

    private fun loadTrashTalkStyle(): TrashTalkStyle {
        val prefs = getApplication<Application>()
            .getSharedPreferences("holdem_lobby", Context.MODE_PRIVATE)
        return TrashTalkStyle.fromId(prefs.getString("llm_trash_talk_style", null))
    }

    private fun systemPrompt(botName: String, style: TrashTalkStyle): String =
        TrashTalkPrompt.system(botName, style)

    private fun buildTalkContext(target: PlayerState): String {
        val e = engine ?: return ""
        // 先把最新动作同步进时间线，再拼接上下文。
        syncSessionLog(e)
        val handOver = e.phase == Phase.HAND_OVER
        val gameOver = ui.gameOver
        val handDeltas = if (chipsAtHandStart.size == e.players.size) {
            e.players.mapIndexed { index, p -> p.chips - chipsAtHandStart[index] }
        } else {
            emptyList()
        }
        val stage = when {
            gameOver -> "牌局已结束"
            handOver -> "本手已结束"
            else -> e.street.label
        }
        val snapshot = e.players.joinToString("；") { p ->
            buildString {
                append("${p.avatar} ${p.name} 筹码 ${p.chips}")
                when {
                    p.chips <= 0 -> append(if (p.isHuman) "，筹码输光" else "，已出局")
                    !p.inHand -> append("，不在本手")
                    else -> {
                        if (p.folded) append("，已弃牌")
                        if (p.allIn) append("，已全下")
                        if (p.streetBet > 0) append("，本街下注 ${p.streetBet}")
                        if (p.totalCommitted > 0) append("，本手投入 ${p.totalCommitted}")
                        // 自己永远知道自己本手的底牌；其他人的底牌只有摊牌后才公开。
                        if (p.seat == target.seat && p.hole.isNotEmpty()) {
                            append("，你的底牌 " + p.hole.joinToString(" ") { CardUtil.label(it) })
                        } else if (p.hole.isNotEmpty() && e.showdownReveal && !p.folded) {
                            append("，底牌 " + p.hole.joinToString(" ") { CardUtil.label(it) })
                        }
                        p.handName?.let { append("，牌型 $it") }
                        p.lastAction?.let { append("，最近动作 $it") }
                    }
                }
                if (handOver) {
                    if (p.winAmount > 0) append("，本手赢得 ${p.winAmount}")
                    val delta = handDeltas.getOrNull(p.seat)
                    if (delta != null && delta != 0) {
                        append("，本手盈亏 ${if (delta > 0) "+" else ""}${CardUtil.formatChips(delta)}")
                    }
                }
                if (p.seat == e.dealerSeat) append("，庄家")
            }
        }
        val selectedEvents = TalkPromptWindow.select(
            events = talkTimeline.toList(),
            maxSpeeches = TALK_PROMPT_SPEECHES,
            maxActions = TALK_PROMPT_ACTIONS,
        )
        val ownCards = target.hole.joinToString(" ") { CardUtil.label(it) }
        val timeline = TrashTalkPrompt.timelineLines(selectedEvents, e.handNumber, ownCards)
            .joinToString("\n")
            .ifEmpty { "- 暂无事件" }
        val others = e.players.filter { it.seat != target.seat }

        return buildString {
            appendLine(
                "牌局：${e.players.size} 人桌，盲注 ${e.smallBlind}/${e.bigBlind}，" +
                    "第 ${e.handNumber} 手，阶段：$stage，底池：${e.pot}。",
            )
            appendLine(
                "公共牌（明牌）：" +
                    if (e.board.isEmpty()) "无（翻牌前）" else e.board.joinToString(" ") { CardUtil.label(it) },
            )
            if (e.currentBet > 0) appendLine("当前跟注到：${e.currentBet}")
            appendLine("当前状态（快照）：$snapshot")
            appendLine("（快照里的「你的底牌」是你自己本手的两张牌；其他人的底牌只在摊牌后可见。）")
            if (others.isNotEmpty()) {
                appendLine(
                    "可吐槽对象：" + others.joinToString("、") {
                        it.name
                    },
                )
            }
            appendLine()
            appendLine("事件时间线（按发生时间排序，聊天与动作穿插）：")
            appendLine(timeline)
            appendLine(TrashTalkPrompt.TIMELINE_NOTE)
            if (handOver) {
                appendLine()
                appendLine("本手结果：")
                if (e.resultLines.isEmpty()) {
                    appendLine("- 未知")
                } else {
                    e.resultLines.forEach { appendLine("- $it") }
                }
            }
            appendLine()
            if (target.chips <= 0) {
                appendLine("注意：你（${target.name}）已经输光筹码、彻底出局了，没有下一手了。")
                appendLine("请针对刚才这手或当前牌桌说一句垃圾话，对象可以是一个玩家、多个玩家或整桌，")
                appendLine("但绝对不要提「下一手」「下把」「待会再来」这类承诺。")
            } else if (gameOver) {
                appendLine("注意：牌局已经结束，${e.human.name} 已经输光筹码，你是赢家之一。")
                appendLine("请以 ${target.name} 的身份，对桌上玩家或整桌说一句收尾垃圾话，")
                appendLine("可以得意、可以嘲讽，但不要再提「下一手」「下把」「待会再来」这类承诺。")
            } else if (target.inHand && target.folded) {
                appendLine("注意：你（${target.name}）本手已经弃牌，已经不在底池争夺中。")
                if (handOver) {
                    appendLine("本手刚刚结束。可以拿赢家、让你弃牌的人或牌桌局势开涮，也可以顺带带上别的玩家，")
                } else {
                    appendLine("可以吐槽还在场上的玩家或刚才逼你弃牌的人，也可以顺带带上多个玩家，")
                }
                appendLine("但不要说得像自己还在打这手牌，也不要再假装还有下注或摊牌的机会。")
            } else if (handOver) {
                appendLine("本手刚刚结束。请以 ${target.name} 的身份，针对这手的结果或当前牌桌，")
                appendLine("对桌上一位或多位玩家，甚至整桌，说一句垃圾话，对象不限于 ${e.human.name}；")
                appendLine("优先挑本手或最近和你针锋相对、发生过冲突的玩家；没有明显冲突时再吐槽局势、整桌或换一个目标。如果你赢了可以得意炫耀，如果别人赢了可以不服气地回一句，但都要简短。")
            } else {
                appendLine("现在轮到 ${e.human.name} 行动。")
                appendLine("请以 ${target.name} 的身份，对桌上一位或多位玩家，甚至整桌，说一句垃圾话。")
            }
        }
    }

    /**
     * 手牌结束后刷新终局/观战状态。
     *
     * 真人输光但桌上还剩至少两个机器人时，不结束整局，而是进入观战模式：
     * 每手结束后由玩家选择返回大厅、继续观战或再借筹码。
     */
    private fun evaluateEndState() {
        val e = engine ?: return
        val human = e.players[0]
        val aliveBots = e.players.count { !it.isHuman && it.chips > 0 }
        // 手牌进行中只需要恢复「观战中」标记，不能提前判定终局。
        if (e.phase != Phase.HAND_OVER) {
            if (human.chips <= 0 && aliveBots >= 2) {
                ui = ui.copy(
                    gameOver = false,
                    humanBusted = true,
                    spectating = true,
                    gameOverText = "",
                )
            }
            return
        }
        when {
            aliveBots == 0 -> {
                ui = ui.copy(
                    gameOver = true,
                    humanBusted = false,
                    spectating = false,
                    gameOverText = "你击败了所有机器人，赢下了整张牌桌！",
                )
            }
            human.chips <= 0 && aliveBots >= 2 -> {
                ui = ui.copy(
                    gameOver = false,
                    humanBusted = true,
                    spectating = true,
                    gameOverText = "",
                )
            }
            human.chips <= 0 -> {
                ui = ui.copy(
                    gameOver = true,
                    humanBusted = true,
                    spectating = false,
                    gameOverText = "你的筹码已经输光，再借一些筹码继续挑战吧。",
                )
            }
            else -> {
                ui = ui.copy(
                    gameOver = false,
                    humanBusted = false,
                    spectating = false,
                    gameOverText = "",
                )
            }
        }
    }

    /**
     * 对比一次动作前后的投入/赢额，生成筹码飞行动画。
     *
     * 每次只保留当前这一批：一个玩家下注就是一批，盲注是两人一批，
     * 结算则是所有赢家一批。避免不同时间点的动画叠在一起，
     * 看起来像所有人同时往底池扔筹码。
     */
    private fun recordChipFlights(
        e: GameEngine,
        committedBefore: IntArray,
        winsBefore: IntArray,
        actorSeat: Int? = null,
    ) {
        val planned = mutableListOf<ChipFlight>()
        fun plan(fromSeat: Int, toSeat: Int, chips: Map<Int, Int>) {
            if (chips.isNotEmpty()) {
                planned += ChipFlight(++chipFlightId, fromSeat, toSeat, chips)
            }
        }

        val winners = e.players.filter { p ->
            p.winAmount > (winsBefore.getOrNull(p.seat) ?: 0)
        }.map { it.seat }

        if (winners.isNotEmpty()) {
            // 结算：只飞底池里实际收到的筹码，从底池到每个赢家。
            winners.forEach { seat -> plan(-1, seat, e.potChips.toMap()) }
        } else {
            e.players.forEach { p ->
                // 下注动画只属于本次实际行动的人；开局盲注 actorSeat 为 null，
                // 由投入差额自然筛出两个盲注位。
                if (actorSeat == null || p.seat == actorSeat) {
                    val betDelta = p.totalCommitted - (committedBefore.getOrNull(p.seat) ?: 0)
                    if (betDelta > 0) {
                        plan(p.seat, -1, ChipDenominations.sample(betDelta))
                    }
                }
            }
        }

        if (planned.isEmpty()) return
        chipFlights.clear()
        planned.takeLast(12).forEach { chipFlights.addLast(it) }
        chipFlightsAt = SystemClock.elapsedRealtime()
    }

    /**
     * 摊牌/比牌结束时补一条「底池 → 赢家」的筹码飞行。
     * 弃牌结束会在 applyAction 里直接记录，这里只处理还没有赢家动画的情况。
     */
    private fun recordWinFlightsIfNeeded(e: GameEngine) {
        if (chipFlights.any { it.fromSeat < 0 }) return
        val winners = e.players.filter { it.winAmount > 0 }
        if (winners.isEmpty() || e.potChips.isEmpty()) return
        val chips = e.potChips.toMap()
        chipFlights.clear()
        winners.forEach { p ->
            chipFlights.addLast(ChipFlight(++chipFlightId, -1, p.seat, chips))
        }
        chipFlightsAt = SystemClock.elapsedRealtime()
    }

    /**
     * 等当前这批筹码飞完再继续。
     * 下一批筹码生成时会把上一批直接从界面上顶掉（recordChipFlights 先 clear），
     * 所以 bot 行动、发牌、结算前先等动画收尾，飞行的钱不会被凭空打断。
     */
    private suspend fun awaitChipFlights() {
        if (chipFlights.isEmpty()) return
        val isWin = chipFlights.any { it.fromSeat < 0 }
        val maxChips = chipFlights.maxOf { it.chips.values.sum() }
        val total = ChipFlightTiming.totalMs(isWin, maxChips)
        val remain = total - (SystemClock.elapsedRealtime() - chipFlightsAt)
        if (remain > 0) delay(remain)
    }

    /** 恢复存档/时光机后，按界面日志最后一行对齐引擎日志游标（空行分隔符不参与对齐）。 */
    private fun alignLogCursor(e: GameEngine) {
        val last = sessionLog.lastOrNull { it.isNotEmpty() }
        lastSyncedLogLine = if (last == null) {
            null
        } else {
            e.log.lastOrNull { raw -> last == raw || last.endsWith(raw) }
        }
        loggedHand = e.handNumber
        loggedLines = e.log.size
    }

    private fun syncSessionLog(e: GameEngine) {
        if (e.handNumber != loggedHand) {
            loggedHand = e.handNumber
            lastSyncedLogLine = null
            // 每手之间空一行，让日志按手分段；空行不进垃圾话时间线。
            if (sessionLog.isNotEmpty() && sessionLog.lastOrNull() != "") {
                sessionLog.addLast("")
            }
        }
        val log = e.log
        if (log.isEmpty()) return
        // 找到上次同步的最后一行在滚动窗口里的位置，只追加它后面的新行。
        val start = if (lastSyncedLogLine == null) {
            0
        } else {
            val index = log.lastIndexOf(lastSyncedLogLine)
            if (index >= 0) index + 1 else 0
        }
        if (start >= log.size) return
        for (i in start until log.size) {
            val raw = log[i]
            // 行动日志统一带上发起该动作玩家的头像；赢家行引擎已自带头像，不重复添加。
            val actor = e.players.firstOrNull { p ->
                raw.startsWith(p.name + " ") && !raw.startsWith(p.avatar + " ")
            }
            val line = if (actor != null) "${actor.avatar} $raw" else raw
            sessionLog.addLast(line)
            // 含「底牌」的行只进界面日志，不进入垃圾话上下文。
            if (!raw.contains(" 底牌 ")) {
                talkTimeline.addLast(TalkEvent(e.handNumber, line))
            }
        }
        lastSyncedLogLine = log.last()
        loggedLines = log.size
        while (sessionLog.size > SESSION_LOG_LIMIT) sessionLog.removeFirst()
        while (talkTimeline.size > TALK_TIMELINE_LIMIT) talkTimeline.removeFirst()
    }

    private fun refresh(forcePersist: Boolean = false) {
        val e = engine
        if (e == null) {
            ui = ui.copy(screen = Screen.LOBBY)
            return
        }
        val human = e.human
        val humanTurn = e.phase == Phase.BETTING && e.toAct == 0 && e.canAct(0)
        if ((!humanTurn || !showWinRate) &&
            (winRate != null || winRateCalculating || winRateJob != null)
        ) {
            clearWinRate()
        }
        val toCall = max(0, e.currentBet - human.streetBet)
        val maxTo = e.maxRaiseToFor(0)
        val canRaise = humanTurn && maxTo > e.currentBet && human.chips > 0
        val minTo = if (canRaise) e.minRaiseToFor(0) else 0
        val canCheck = e.currentBet == human.streetBet

        syncSessionLog(e)

        val seats = e.players.map { p ->
            PlayerUi(
                seat = p.seat,
                name = p.name,
                avatar = p.avatar,
                isHuman = p.isHuman,
                chips = p.chips,
                bet = p.streetBet,
                hole = p.hole.toList(),
                faceUp = p.hole.isNotEmpty() && (p.isHuman || (e.showdownReveal && !p.folded)),
                folded = p.folded,
                allIn = p.allIn,
                inHand = p.inHand,
                isDealer = e.dealerSeat == p.seat,
                isTurn = e.phase == Phase.BETTING && e.toAct == p.seat,
                isThinking = thinkingSeat == p.seat && !p.isHuman,
                lastAction = p.lastAction,
                handName = p.handName,
                winAmount = p.winAmount,
                bestFive = p.bestFive?.toList() ?: emptyList(),
                out = p.chips <= 0 && !p.inHand,
            )
        }

        val humanProfile = brain?.seatProfile(0)?.let { p ->
            PlayerProfileUi(
                hands = p.hands,
                vpipHands = p.vpipHands,
                pfrHands = p.pfrHands,
                betsFaced = p.betsFaced,
                foldsToBet = p.foldsToBet,
                callsVsBet = p.callsVsBet,
                raisesVsBet = p.raisesVsBet,
                aggressiveActions = p.aggressiveActions,
                passiveActions = p.passiveActions,
                style = brain?.styleLabel(0, e.players.size) ?: "未知",
            )
        }

        ui = ui.copy(
            screen = Screen.GAME,
            players = seats,
            board = e.board.toList(),
            pot = e.pot,
            potChips = e.potChips.toMap(),
            potChipStack = e.potChipStack.toList(),
            chipFlights = chipFlights.toList(),
            streetLabel = e.street.label,
            handNumber = e.handNumber,
            dealerSeat = e.dealerSeat,
            actorSeat = e.toAct,
            isHumanTurn = humanTurn,
            callAmount = min(toCall, human.chips),
            canCheck = canCheck,
            canRaise = canRaise,
            minRaiseTo = minTo,
            maxRaiseTo = maxTo,
            currentBet = e.currentBet,
            phase = e.phase,
            message = e.message,
            log = sessionLog.toList(),
            handOver = e.phase == Phase.HAND_OVER,
            showdown = e.showdownReveal,
            resultLines = e.resultLines,
            thinkingSeat = thinkingSeat,
            showWinRate = showWinRate,
            winRate = winRate,
            winRateCalculating = winRateCalculating,
            speeches = speechList.toList(),
            speechBusySeat = speechBusySeat,
            speechError = speechError,
            timeMachineEnabled = timeMachineEnabled,
            timeMachinePoints = if (timeMachineEnabled) {
                timeMachinePoints.map { p ->
                    TimeMachinePointUi(
                        id = p.id,
                        handNumber = p.handNumber,
                        streetLabel = p.streetLabel,
                        pot = p.pot,
                        humanChips = p.humanChips,
                        callAmount = p.callAmount,
                    )
                }
            } else {
                emptyList()
            },
            bubbleSpeech = bubbleSpeech,
            humanProfile = humanProfile,
        )
        persistGame(force = forcePersist)
    }

    /** 供 Activity 在退到后台时立即落盘。 */
    fun persistNow() {
        persistGame(force = true)
    }

    private fun persistGame(force: Boolean = false) {
        val e = engine ?: return
        if (ui.screen != Screen.GAME) return
        // 刷新非常频繁（每个机器人动作、每个街道推进 tick 都会刷新），
        // 整局 JSON 序列化不便宜，限流到最快每秒一次；
        // 轮到真人、本手结束、真人行动、时光机回退这些关键时刻走 force 立即落盘，
        // 退到后台的 persistNow() 也是 force，保证杀进程前存档尽量新。
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastPersistElapsed < PERSIST_MIN_INTERVAL_MS) return
        lastPersistElapsed = now
        GameStateStore.save(
            getApplication(),
            SavedGame(
                engine = e,
                sessionLog = sessionLog.toList(),
                handHistory = handHistory.toList(),
                speeches = speechList.map {
                    SavedSpeech(it.seat, it.name, it.avatar, it.text, it.isHuman)
                },
                chipsAtHandStart = chipsAtHandStart.copyOf(),
                lastRecordedHand = lastRecordedHand,
                loggedHand = loggedHand,
                loggedLines = loggedLines,
                opponentStatsJson = brain?.statsJson() ?: "",
                timeline = talkTimeline.toList(),
            ),
        )
    }

    private fun restoreSavedGame() {
        val saved = GameStateStore.load(getApplication()) ?: return
        val e = saved.engine
        engine = e
        brain = BotBrain(e.config.difficulty)
        brain?.restoreStats(saved.opponentStatsJson)
        sessionLog.clear()
        sessionLog.addAll(saved.sessionLog)
        alignLogCursor(e)
        handHistory.clear()
        handHistory.addAll(saved.handHistory)
        speechList.clear()
        saved.speeches.forEach {
            speechList.addLast(
                SpeechUi(
                    seat = it.seat,
                    name = it.name,
                    avatar = it.avatar,
                    text = it.text,
                    isHuman = it.isHuman,
                ),
            )
        }
        talkTimeline.clear()
        chipFlights.clear()
        if (saved.timeline.isNotEmpty()) {
            talkTimeline.addAll(saved.timeline.filterNot { !it.isSpeech && it.text.contains(" 底牌 ") })
        } else {
            // 旧存档没有时间线：先恢复动作（空行分隔符不进时间线），再把留存发言补在末尾。
            saved.sessionLog.filterNot { it.isBlank() || it.contains(" 底牌 ") }
                .forEach { talkTimeline.addLast(TalkEvent(0, it)) }
            saved.speeches.forEach {
                talkTimeline.addLast(
                    TalkEvent(
                        handNumber = 0,
                        text = TalkSpeechText.format(it.avatar, it.name, it.text),
                        isSpeech = true,
                    ),
                )
            }
        }
        while (talkTimeline.size > TALK_TIMELINE_LIMIT) talkTimeline.removeFirst()
        chipsAtHandStart = saved.chipsAtHandStart
        lastRecordedHand = saved.lastRecordedHand
        loggedHand = saved.loggedHand
        loggedLines = saved.loggedLines
        thinkingSeat = -1
        speechBusySeat = -1
        speechError = null
        talkQueue.clear()
        bubbleJob?.cancel()
        bubbleJob = null
        bubbleSpeech = null
        showWinRate = loadShowWinRate()
        timeMachineEnabled = loadTimeMachineEnabled()
        timeMachinePoints.clear()
        nextTimeMachinePointId = 1
        ui = ui.copy(
            screen = Screen.GAME,
            config = e.config,
            trashTalkEnabled = loadTrashTalkEnabled(),
            showWinRate = showWinRate,
            winRate = null,
            winRateCalculating = false,
            speeches = speechList.toList(),
            speechBusySeat = -1,
            speechError = null,
        )
        refresh()
        evaluateEndState()
        refresh(forcePersist = true)
        drive()
    }

    /** 轮到自己行动时，用蒙特卡洛估算对剩余对手的胜率。 */
    private fun startWinRate(e: GameEngine) {
        if (!showWinRate || !e.canAct(0)) return
        val human = e.human
        if (human.hole.size < 2) return
        val opponents = e.players.count { it.inHand && !it.folded && !it.isHuman }
        if (opponents <= 0) return
        val hole = human.hole.copyOf()
        val board = e.board.toList()
        clearWinRate()
        winRateCalculating = true
        val token = winRateToken
        winRateJob = viewModelScope.launch {
            val equity = withContext(Dispatchers.Default) {
                MonteCarlo(Random(System.nanoTime()))
                    .equity(hole, board, opponents, WIN_RATE_SIMS)
            }
            if (isActive && showWinRate && token == winRateToken && engine?.canAct(0) == true) {
                winRate = equity
                winRateCalculating = false
                winRateJob = null
                refresh()
            }
        }
    }

    private fun clearWinRate() {
        winRateJob?.cancel()
        winRateJob = null
        winRateToken++
        winRate = null
        winRateCalculating = false
    }

    private fun loadShowWinRate(): Boolean {
        val prefs = getApplication<Application>()
            .getSharedPreferences("holdem_lobby", Context.MODE_PRIVATE)
        return prefs.getBoolean("show_win_rate", true)
    }

    private fun loadTimeMachineEnabled(): Boolean {
        val prefs = getApplication<Application>()
            .getSharedPreferences("holdem_lobby", Context.MODE_PRIVATE)
        return prefs.getBoolean("time_machine_enabled", false)
    }

    private companion object {
        const val WIN_RATE_SIMS = 2200
        const val SESSION_LOG_LIMIT = 3000
        const val TALK_TIMELINE_LIMIT = 300
        const val TALK_PROMPT_ACTIONS = 90
        const val TALK_PROMPT_SPEECHES = 30
        const val TALK_QUEUE_LIMIT = 3
        const val TIME_MACHINE_LIMIT = 80
        const val BUBBLE_DURATION_MS = 5000L
        /** 存档限流：两次落盘之间的最小间隔。 */
        const val PERSIST_MIN_INTERVAL_MS = 1_000L
    }
}
