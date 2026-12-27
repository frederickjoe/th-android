package com.hfq.holdem

import android.app.Application
import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.hfq.holdem.R
import com.hfq.holdem.career.Achievement
import com.hfq.holdem.career.CareerProgress
import com.hfq.holdem.career.CareerStats
import com.hfq.holdem.career.CareerStore
import com.hfq.holdem.career.HandOutcome
import com.hfq.holdem.engine.Action
import com.hfq.holdem.engine.BotBrain
import com.hfq.holdem.engine.PlayerBrain
import com.hfq.holdem.engine.CardUtil
import com.hfq.holdem.engine.ChipDenominations
import com.hfq.holdem.engine.Difficulty
import com.hfq.holdem.engine.GameEngine
import com.hfq.holdem.engine.HandEvaluator
import com.hfq.holdem.engine.MonteCarlo
import com.hfq.holdem.engine.Phase
import com.hfq.holdem.engine.PlayerState
import com.hfq.holdem.engine.RoomConfig
import com.hfq.holdem.llm.LlmConfig
import com.hfq.holdem.i18n.LogMarkers
import com.hfq.holdem.i18n.tr
import com.hfq.holdem.llm.LlmService
import com.hfq.holdem.llm.ThinkingMode
import com.hfq.holdem.llm.TrashTalkPrompt
import com.hfq.holdem.net.Mp
import com.hfq.holdem.net.MpHostBridge
import com.hfq.holdem.net.RemoteHuman
import com.hfq.holdem.ui.AchievementToastUi
import com.hfq.holdem.ui.ChipFlight
import com.hfq.holdem.ui.ChipFlightKind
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

class GameViewModel(app: Application) : AndroidViewModel(app), MpHostBridge {
    var ui by mutableStateOf(GameUi())
        private set

    // 联机（房主）模式：引擎在本地跑，向客人广播脱敏快照，远程真人操作走网络进来。
    private var mpMode = false
    private var remoteHumanSeats = emptySet<Int>()
    private var lastBroadcastElapsed = 0L
    private var pendingPokeRequester = -1

    private var engine: GameEngine? = null
    private var brains: Map<Difficulty, PlayerBrain> = emptyMap()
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
    /** 观战模式下每个在局玩家的底池份额（整数百分比，总和 100）。 */
    private var spectateWinRates: Map<Int, Int> = emptyMap()
    private var spectateWinRateJob: Job? = null
    private var spectateWinRateToken = 0
    private var spectateWinRateKey: String? = null
    private var timeMachineEnabled = false
    private val timeMachinePoints = ArrayDeque<TimeMachinePoint>()
    private var nextTimeMachinePointId = 1
    private var rewinding = false
    private var gameEpoch = 0
    private var bubbleSpeech: SpeechUi? = null
    private var bubbleJob: Job? = null
    private var career = CareerStats()
    private var careerDisabled = false
    private val achievementQueue = ArrayDeque<Achievement>()
    private var achievementToast: AchievementToastUi? = null
    private var achievementToastJob: Job? = null
    private var achievementToastSerial = 0L

    init {
        career = CareerStore.load(getApplication())
        ui = ui.copy(career = career)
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
        clearAchievementToasts()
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
        careerDisabled = false
        val newEngine = GameEngine(config)
        engine = newEngine
        brains = createBrains(config)
        ui = ui.copy(
            screen = Screen.GAME,
            config = config,
            gameOver = false,
            humanBusted = false,
            spectating = false,
            gameOverText = "",
            careerDisabledForGame = false,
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
            achievementToast = null,
        )
        startHandInternal()
    }

    /** 大厅进入联机等待室时挂上房主桥；MultiplayerController 点火「开始牌局」时回调 startMpGame。 */
    fun registerAsHostBridge() {
        Mp.get(getApplication()).hostBridge = this
    }

    /**
     * 联机开局（房主）：引擎仍在本地权威运行，远程真人座位的人类标记保持 false
     * （引擎视角与机器人无差别），由本类在 drive/广播/操作入口处区分对待。
     * 联机不落盘、不开时光机；机器人垃圾话沿用房主自己的 LLM 配置。
     * 与 startGame 的区别：必须先挂好 mpMode/远程座位，再发第一手，
     * 否则首个等待点机器人会替远程玩家代打。
     */
    override fun startMpGame(config: RoomConfig, humans: List<RemoteHuman>) {
        job?.cancel()
        speechJob?.cancel()
        talkQueue.clear()
        GameStateStore.clear(getApplication())
        gameEpoch++
        rewinding = false
        bubbleJob?.cancel()
        bubbleJob = null
        bubbleSpeech = null
        clearAchievementToasts()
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
        mpMode = true
        remoteHumanSeats = humans.map { it.seat }.toSet()
        Mp.get(getApplication()).hostBridge = this
        lastPersistElapsed = 0L
        careerDisabled = false
        val newEngine = GameEngine(config)
        engine = newEngine
        // 把机器人占位名换成真实加入的客人。
        humans.forEach { h ->
            newEngine.players.getOrNull(h.seat)?.let { p ->
                p.name = h.name
                p.avatar = h.avatar
                // 远程真人不是机器人：清掉该座位继承的机器人难度，避免头像显示难度徽章。
                p.difficulty = null
            }
        }
        brains = createBrains(config)
        timeMachineEnabled = false
        timeMachinePoints.clear()
        nextTimeMachinePointId = 1
        ui = ui.copy(
            screen = Screen.GAME,
            config = config,
            gameOver = false,
            humanBusted = false,
            spectating = false,
            gameOverText = "",
            careerDisabledForGame = false,
            multiplayer = true,
            trashTalkEnabled = loadTrashTalkEnabled(),
            showWinRate = showWinRate,
            winRate = null,
            winRateCalculating = false,
            speeches = emptyList(),
            speechBusySeat = -1,
            speechError = null,
            timeMachineEnabled = false,
            timeMachinePoints = emptyList(),
            bubbleSpeech = null,
        )
        startHandInternal()
    }

    private fun startHandInternal() {
        val e = engine ?: return
        val chipsBefore = e.players.map { it.chips }.toIntArray()
        if (!e.startHand()) {
            evaluateEndState()
            refresh()
            return
        }
        chipFlights.clear()
        // 新手牌从 0 开始记投入：上手的 totalCommitted 不能拿来当基准，
        // 否则盲注会被算成负数（退款），也不会从筹码堆里飞出去。
        recordChipFlights(e, IntArray(e.players.size), IntArray(e.players.size))
        chipsAtHandStart = chipsBefore
        lastRecordedHand = -1
        clearWinRate()
        notifyHandStarted(e)
        refresh()
        drive()
    }

    private fun drive() {
        job?.cancel()
        val e = engine ?: return
        if (brains.isEmpty()) return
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
                        // 摊牌会在 advanceStreet 里直接结算：同时可能退回没人跟的下注。
                        // 把「退回 + 底池 → 赢家」一起记录并放进同一次刷新，
                        // 否则中间状态会先被对账逻辑按下注后的余额重建，赢家筹码凭空出现。
                        val committedBefore = e.players.map { it.totalCommitted }.toIntArray()
                        val winsBefore = e.players.map { it.winAmount }.toIntArray()
                        val boardBefore = e.board.size
                        e.advanceStreet()
                        if (e.phase == Phase.HAND_OVER) {
                            recordChipFlights(e, committedBefore, winsBefore)
                        }
                        refresh()
                        // 公共牌发牌/翻牌动画播完后再让循环进入下一步：
                        // 机器人不会在牌还没翻完时就开始显示思考和下注。
                        val revealed = (e.board.size - boardBefore).coerceAtLeast(0)
                        if (revealed > 0) {
                            delay(com.hfq.holdem.ui.BoardRevealTiming.waitMs(revealed))
                            if (!isActive) return@launch
                        }
                    }

                    Phase.BETTING -> {
                        val seat = e.toAct
                        if (seat < 0) {
                            refresh()
                            return@launch
                        }
                        val player = e.players[seat]
                        if (player.isHuman || seat in remoteHumanSeats) {
                            thinkingSeat = -1
                            if (mpMode) {
                                // 远程真人：停等他的操作从网络进来；快照已在 refresh 里广播。
                                if (player.isHuman) {
                                    captureTimeMachinePoint(e)
                                    startWinRate(e)
                                }
                                refresh(forcePersist = false)
                                return@launch
                            }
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
                        val b = seatBrain(e, seat) ?: return@launch
                        val action = withContext(Dispatchers.Default) { b.decide(e, seat) }
                        delay(420L + Random.nextLong(520L))
                        if (!isActive) return@launch
                        if (e.phase == Phase.BETTING && e.toAct == seat) {
                            observeAll(e, seat, action)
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
            observeAll(e, 0, action)
            val committedBefore = e.players.map { it.totalCommitted }.toIntArray()
            val winsBefore = e.players.map { it.winAmount }.toIntArray()
            e.applyAction(0, action)
            recordChipFlights(e, committedBefore, winsBefore, actorSeat = 0)
            thinkingSeat = -1
            refresh(forcePersist = true)
            drive()
        }
    }

    // ---------- 联机（房主）回调 ----------

    /** 客人的出牌从网络进来，在引擎里落账后继续驱动。 */
    override fun applyRemoteAction(seat: Int, action: Action) {
        if (!mpMode || rewinding) return
        val e = engine ?: return
        if (ui.gameOver) return
        if (e.phase != Phase.BETTING || e.toAct != seat || !e.canAct(seat)) return
        observeAll(e, seat, action)
        val committedBefore = e.players.map { it.totalCommitted }.toIntArray()
        val winsBefore = e.players.map { it.winAmount }.toIntArray()
        e.applyAction(seat, action)
        recordChipFlights(e, committedBefore, winsBefore, actorSeat = seat)
        thinkingSeat = -1
        refresh(forcePersist = false)
        drive()
    }

    override fun remoteNextHand() {
        if (mpMode) nextHandNow()
    }

    /** 客人点了机器人头像：由房主的 LLM 生成，气泡只出现在发起的客人屏幕上。 */
    override fun remotePoke(requesterSeat: Int, botSeat: Int) {
        if (!mpMode) return
        // 忙时直接丢弃（客人可稍后再点）；排队会让 pokeSeat 记到别的请求头上。
        if (speechBusySeat >= 0 || talkQueue.isNotEmpty()) return
        pendingPokeRequester = requesterSeat
        requestBotTalk(botSeat)
    }

    override fun remoteChat(requesterSeat: Int, text: String) {
        if (!mpMode) return
        val e = engine ?: return
        val player = e.players.getOrNull(requesterSeat) ?: return
        val content = text.trim().replace('\n', ' ').take(120)
        if (content.isEmpty()) return
        addSpeech(player, content, isHuman = true)
        refresh()
    }

    /** 客人中途离开：本手按弃牌处理，手结束后清掉筹码出局。 */
    override fun remoteLeft(seat: Int) {
        if (!mpMode) return
        val e = engine ?: return
        val p = e.players.getOrNull(seat) ?: return
        if (e.phase == Phase.BETTING && p.inHand && !p.folded && e.toAct == seat && e.canAct(seat)) {
            e.applyAction(seat, Action.Fold)
        } else {
            p.folded = true
        }
        p.chips = 0
        remoteHumanSeats = remoteHumanSeats - seat
        refresh()
        drive()
    }

    fun nextHandNow() {
        if (rewinding) return
        val e = engine ?: return
        if (ui.gameOver) return
        if (e.phase != Phase.HAND_OVER) return
        val aliveBots = e.players.count { !it.isHuman && it.chips > 0 }
        // 联机时客人也会催「下一手」：房主输光且在观战时不能在这里停住，否则客人卡死。
        if (aliveBots == 0 || (e.human.chips <= 0 && !ui.spectating)) {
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
        // 和开局一致：新手牌的盲注从座位筹码堆飞进底池，
        // 否则这一手会先按「没扣盲注」的余额刷新，再被对账逻辑改回去。
        chipFlights.clear()
        recordChipFlights(e, IntArray(e.players.size), IntArray(e.players.size))
        lastRecordedHand = -1
        clearWinRate()
        notifyHandStarted(e)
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
        // 观战续局同样要记录盲注飞行，保持筹码堆和底池对账。
        chipFlights.clear()
        recordChipFlights(e, IntArray(e.players.size), IntArray(e.players.size))
        lastRecordedHand = -1
        clearWinRate()
        notifyHandStarted(e)
        refresh()
        drive()
    }

    fun restart() {
        if (mpMode) return // 联机没有「再来一局」，结束即回大厅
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
        // 借钱后重新入局，也要把盲注从筹码堆飞进底池。
        chipFlights.clear()
        recordChipFlights(e, IntArray(e.players.size), IntArray(e.players.size))
        lastRecordedHand = -1
        clearWinRate()
        notifyHandStarted(e)
        refresh()
        drive()
    }

    fun leaveToLobby() {
        if (mpMode) {
            // 房主离桌 = 解散房间，所有客人收到 kick 回大厅。
            Mp.get(getApplication()).hostLeave()
        }
        mpMode = false
        remoteHumanSeats = emptySet()
        pendingPokeRequester = -1
        job?.cancel()
        speechJob?.cancel()
        talkQueue.clear()
        clearWinRate()
        clearSpectateWinRates()
        GameStateStore.clear(getApplication())
        gameEpoch++
        rewinding = false
        bubbleJob?.cancel()
        bubbleJob = null
        bubbleSpeech = null
        clearAchievementToasts()
        job = null
        engine = null
        brains = emptyMap()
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
        careerDisabled = false
        ui = GameUi(screen = Screen.LOBBY, config = ui.config, career = career)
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

        // 时光机一旦使用，本局后续手牌不再计入生涯战绩与成就（直到新开一局），
        // 避免回退重玩被重复计数或刷成就；牌桌上会持续显示提示。
        careerDisabled = true
        ui = ui.copy(careerDisabledForGame = true)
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
                restoreAllStats(point.opponentStatsJson)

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
                opponentStatsJson = primaryBrain?.statsJson() ?: "",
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
        recordCareerIfNeeded(e)
        val changes = e.players.mapIndexedNotNull { index, p ->
            val before = chipsAtHandStart.getOrNull(index) ?: return@mapIndexedNotNull null
            val delta = p.chips - before
            if (delta == 0) null else "${p.name} ${if (delta > 0) "+" else ""}${CardUtil.formatChips(delta)}"
        }
        if (changes.isNotEmpty()) {
            val summary = tr(
                R.string.vm_hand_result,
                e.handNumber,
                changes.joinToString(tr(R.string.common_list_separator)),
            )
            handHistory.addLast(summary)
            while (handHistory.size > 10) handHistory.removeFirst()
            talkTimeline.addLast(TalkEvent(e.handNumber, summary))
            while (talkTimeline.size > TALK_TIMELINE_LIMIT) talkTimeline.removeFirst()
        }
    }

    /**
     * 生涯战绩只统计单机模式里真人实际参与发牌的手牌；
     * 观战手、联机对局不计入。时光机重复回放同一手由 [CareerProgress] 去重。
     */
    private fun recordCareerIfNeeded(e: GameEngine) {
        if (mpMode || careerDisabled) return
        val human = e.human
        if (!human.inHand || human.hole.size < 2) return
        val before = chipsAtHandStart.getOrNull(0) ?: human.chips
        val won = human.winAmount > 0
        val showdown = e.showdownReveal && !human.folded
        val score = if (showdown && e.board.size == 5) {
            HandEvaluator.score(human.hole + e.board.toIntArray())
        } else {
            null
        }
        val opponentsAtShowdown = if (showdown) {
            e.players.count { it.seat != 0 && it.inHand && !it.folded }
        } else {
            0
        }
        val outcome = HandOutcome(
            won = won,
            netWin = human.chips - before,
            grossWin = human.winAmount,
            bigBlind = e.config.bigBlind,
            showdown = showdown,
            allIn = human.allIn,
            holeCards = human.hole.toList(),
            handScore = score,
            stackAtHandStart = before,
            opponentsAtShowdown = opponentsAtShowdown,
        )
        val update = CareerProgress.apply(career, e.gameSeed, e.handNumber, outcome)
        if (update.stats != career) {
            career = update.stats
            CareerStore.save(getApplication(), career)
            ui = ui.copy(career = career)
        }
        if (update.unlockedNow.isNotEmpty()) enqueueAchievementToasts(update.unlockedNow)
    }

    private fun enqueueAchievementToasts(items: List<Achievement>) {
        if (items.isEmpty()) return
        achievementQueue.addAll(items)
        if (achievementToastJob?.isActive == true) return
        achievementToastJob = viewModelScope.launch {
            while (isActive) {
                val next = achievementQueue.removeFirstOrNull() ?: break
                achievementToast = AchievementToastUi(next.id, ++achievementToastSerial)
                ui = ui.copy(achievementToast = achievementToast)
                delay(ACHIEVEMENT_TOAST_MS)
            }
            achievementToast = null
            ui = ui.copy(achievementToast = null)
        }
    }

    private fun clearAchievementToasts() {
        achievementToastJob?.cancel()
        achievementToastJob = null
        achievementQueue.clear()
        achievementToast = null
        if (ui.achievementToast != null) ui = ui.copy(achievementToast = null)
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
            // 联机：轮到远程真人时他同样处于互动窗口（可戳机器人吐槽）。
            mpMode && e.phase == Phase.BETTING && e.toAct in remoteHumanSeats && e.canAct(e.toAct) -> true
            else -> false
        }
    }

    /**
     * 真人发言（聊天）：任何时候都可以说，不用等轮到自己行动。
     * 联机时即使没开垃圾话也能发言（相当于聊天）；单机仍跟随垃圾话开关。
     */
    fun speak(text: String) {
        if (rewinding) return
        val e = engine ?: return
        if (!ui.multiplayer && !ui.trashTalkEnabled) return
        val content = text.trim().replace('\n', ' ')
        if (content.isEmpty()) return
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
            showSpeechError(tr(R.string.vm_need_your_turn))
            return
        }
        if (seat <= 0 || seat >= e.players.size) return
        val config = loadLlmConfig()
        if (!config.isConfigured) {
            showSpeechError(tr(R.string.vm_configure_llm))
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
            showSpeechError(tr(R.string.vm_configure_llm))
            return
        }
        val target = e.players.getOrNull(seat) ?: return
        // 在发起请求前快照上下文；上一句已经写入时间线，会出现在这里。
        val context = buildTalkContext(target)
        speechBusySeat = seat
        speechError = null
        refresh()
        speechJob?.cancel()
        speechJob = viewModelScope.launch {
            val result = LlmService.chat(
                config = config,
                system = systemPrompt(target.name),
                user = context,
            )
            speechBusySeat = -1
            speechJob = null
            result.onSuccess { line ->
                val requester = pendingPokeRequester
                val speech = addSpeech(target, line, isHuman = false)
                // 联机时只有发起 poke 的客人屏幕上弹气泡；房主本地点击照常弹。
                if (requester <= 0) showBubble(speech)
                refresh()
                startNextQueuedTalk()
            }.onFailure { err ->
                talkQueue.clear()
                speechError = tr(
                    R.string.vm_trash_talk_failed,
                    LlmService.friendlyError(err),
                )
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
        if (mpMode) {
            // 联机：房主本地产生的发言也要广播给客人；所有屏幕都会为这句话弹气泡。
            // pokeSeat 只用于让发起 poke 的客人清掉等待圈，人类发言固定 -1。
            Mp.get(getApplication()).broadcastSpeech(
                seat = speech.seat,
                name = speech.name,
                avatar = speech.avatar,
                text = speech.text,
                isHuman = isHuman,
                pokeSeat = if (isHuman) -1 else pendingPokeRequester,
            )
            if (!isHuman) pendingPokeRequester = -1
        }
        // 所有发言（人类聊天、机器人吐槽）都在说话人头像旁弹气泡。
        showBubble(speech)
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

    private fun systemPrompt(botName: String): String =
        TrashTalkPrompt.system(botName)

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
            gameOver -> tr(R.string.vm_game_over)
            handOver -> tr(R.string.vm_hand_over)
            else -> e.street.label
        }
        val snapshot = e.players.joinToString("；") { p ->
            buildString {
                append(tr(R.string.vm_snapshot_chips, p.avatar, p.name, p.chips))
                when {
                    p.chips <= 0 -> append(
                        tr(if (p.isHuman) R.string.vm_snapshot_busted else R.string.vm_snapshot_out),
                    )
                    !p.inHand -> append(tr(R.string.vm_snapshot_not_in_hand))
                    else -> {
                        if (p.folded) append(tr(R.string.vm_snapshot_folded))
                        if (p.allIn) append(tr(R.string.vm_snapshot_all_in))
                        if (p.streetBet > 0) append(tr(R.string.vm_snapshot_street_bet, p.streetBet))
                        if (p.totalCommitted > 0) {
                            append(tr(R.string.vm_snapshot_committed, p.totalCommitted))
                        }
                        // 自己永远知道自己本手的底牌；其他人的底牌只有摊牌后才公开。
                        if (p.seat == target.seat && p.hole.isNotEmpty()) {
                            append(
                                tr(
                                    R.string.vm_snapshot_your_cards,
                                    p.hole.joinToString(" ") { CardUtil.label(it) },
                                ),
                            )
                        } else if (p.hole.isNotEmpty() && e.showdownReveal && !p.folded) {
                            append(
                                tr(
                                    R.string.vm_snapshot_cards,
                                    p.hole.joinToString(" ") { CardUtil.label(it) },
                                ),
                            )
                        }
                        p.handName?.let { append(tr(R.string.vm_snapshot_hand_name, it)) }
                        p.lastAction?.let { append(tr(R.string.vm_snapshot_last_action, it)) }
                    }
                }
                if (handOver) {
                    if (p.winAmount > 0) append(tr(R.string.vm_snapshot_won, p.winAmount))
                    val delta = handDeltas.getOrNull(p.seat)
                    if (delta != null && delta != 0) {
                        append(
                            tr(
                                if (delta > 0) R.string.vm_snapshot_net_win
                                else R.string.vm_snapshot_net_loss,
                                CardUtil.formatChips(if (delta > 0) delta else -delta),
                            ),
                        )
                    }
                }
                if (p.seat == e.dealerSeat) append(tr(R.string.vm_snapshot_dealer))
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
            .ifEmpty { tr(R.string.vm_no_events) }
        val others = e.players.filter { it.seat != target.seat }

        return buildString {
            appendLine(
                tr(
                    R.string.vm_table_info,
                    e.players.size,
                    e.smallBlind,
                    e.bigBlind,
                    e.handNumber,
                    stage,
                    e.pot,
                ),
            )
            appendLine(
                tr(
                    R.string.vm_board,
                    if (e.board.isEmpty()) tr(R.string.vm_board_none)
                    else e.board.joinToString(" ") { CardUtil.label(it) },
                ),
            )
            if (e.currentBet > 0) appendLine(tr(R.string.vm_to_call, e.currentBet))
            appendLine(tr(R.string.vm_snapshot_label, snapshot))
            appendLine(tr(R.string.vm_snapshot_note))
            if (others.isNotEmpty()) {
                appendLine(
                    tr(R.string.vm_targets) + others.joinToString(tr(R.string.common_list_separator)) {
                        it.name
                    },
                )
            }
            appendLine()
            appendLine(tr(R.string.vm_timeline))
            appendLine(timeline)
            appendLine(TrashTalkPrompt.TIMELINE_NOTE)
            if (handOver) {
                appendLine()
                appendLine(tr(R.string.vm_hand_result_label))
                if (e.resultLines.isEmpty()) {
                    appendLine(tr(R.string.vm_none))
                } else {
                    e.resultLines.forEach { appendLine("- $it") }
                }
            }
            appendLine()
            if (target.chips <= 0) {
                appendLine(tr(R.string.vm_you_busted, target.name))
                appendLine(tr(R.string.vm_you_busted_hint))
            } else if (gameOver) {
                appendLine(tr(R.string.vm_game_over_note, e.human.name))
                appendLine(tr(R.string.vm_game_over_hint, target.name))
            } else if (target.inHand && target.folded) {
                appendLine(tr(R.string.vm_you_folded, target.name))
                if (handOver) {
                    appendLine(tr(R.string.vm_folded_hint_1))
                } else {
                    appendLine(tr(R.string.vm_folded_hint_2))
                }
                appendLine(tr(R.string.vm_folded_hint_3))
            } else if (handOver) {
                appendLine(tr(R.string.vm_hand_over_prompt, target.name))
                appendLine(tr(R.string.vm_hand_over_prompt_2, e.human.name))
                appendLine(tr(R.string.vm_hand_over_prompt_3))
            } else {
                appendLine(tr(R.string.vm_your_turn_note, e.human.name))
                appendLine(tr(R.string.vm_speak_now, target.name))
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
        if (mpMode) {
            evaluateMpEndState(e)
            return
        }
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
                    gameOverText = tr(R.string.vm_victory_text),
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
                    gameOverText = tr(R.string.vm_busted_text),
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
     * 联机终局：只剩一名有筹码的玩家时整局结束，赢家文案广播给客人；
     * 房主输光后本机转观战（联机保留借钱入口，客人无感），客人继续打到分出胜负。
     */
    private fun evaluateMpEndState(e: GameEngine) {
        val alive = e.players.filter { it.chips > 0 }
        if (e.phase == Phase.HAND_OVER && alive.size <= 1) {
            val winner = alive.firstOrNull()
            val text = when {
                winner == null -> tr(R.string.engine_game_over)
                winner.seat == 0 -> tr(R.string.vm_host_won, winner.name)
                else -> tr(R.string.vm_won_table, winner.name)
            }
            ui = ui.copy(
                gameOver = true,
                humanBusted = false,
                spectating = false,
                gameOverText = text,
            )
            Mp.get(getApplication()).broadcastOver(text)
            return
        }
        // 未终局：房主输光则本机转观战，客人不受影响。
        val hostOut = e.players[0].chips <= 0
        ui = ui.copy(
            gameOver = false,
            humanBusted = hostOut,
            spectating = hostOut,
            gameOverText = "",
        )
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
        fun planBet(seat: Int, amount: Int) {
            if (amount <= 0) return
            planned += ChipFlight(
                id = ++chipFlightId,
                kind = ChipFlightKind.BET,
                seat = seat,
                amount = amount,
                chipCount = ChipDenominations.decompose(amount, e.config.maxChip).values.sum(),
            )
        }

        // 超注退回：没被跟注的部分从底池飞回自己面前。
        e.players.forEach { p ->
            val refund = (committedBefore.getOrNull(p.seat) ?: 0) - p.totalCommitted
            if (refund > 0) {
                planned += ChipFlight(
                    id = ++chipFlightId,
                    kind = ChipFlightKind.REFUND,
                    seat = p.seat,
                    amount = refund,
                    chipCount = ChipDenominations.decompose(refund, e.config.maxChip).values.sum(),
                )
            }
        }

        val winners = e.players.filter { p ->
            p.winAmount > (winsBefore.getOrNull(p.seat) ?: 0)
        }
        if (winners.isNotEmpty()) {
            // 结算：底池里那堆实体筹码按赢额分给赢家，不再重新生成。
            planned += ChipFlight(
                id = ++chipFlightId,
                kind = ChipFlightKind.WIN,
                chipCount = e.potChipStack.size,
                potStack = e.potChipStack.toList(),
                winShares = winners.associate { it.seat to it.winAmount },
            )
        } else {
            e.players.forEach { p ->
                // 下注动画只属于本次实际行动的人；开局盲注 actorSeat 为 null，
                // 由投入差额自然筛出两个盲注位。
                if (actorSeat == null || p.seat == actorSeat) {
                    val betDelta = p.totalCommitted - (committedBefore.getOrNull(p.seat) ?: 0)
                    planBet(p.seat, betDelta)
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
        if (chipFlights.any { it.kind == ChipFlightKind.WIN }) return
        val winners = e.players.filter { it.winAmount > 0 }
        if (winners.isEmpty() || e.potChips.isEmpty()) return
        chipFlights.clear()
        chipFlights.addLast(
            ChipFlight(
                id = ++chipFlightId,
                kind = ChipFlightKind.WIN,
                chipCount = e.potChipStack.size,
                potStack = e.potChipStack.toList(),
                winShares = winners.associate { it.seat to it.winAmount },
            ),
        )
        chipFlightsAt = SystemClock.elapsedRealtime()
    }

    /**
     * 等当前这批筹码飞完再继续。
     * 下一批筹码生成时会把上一批直接从界面上顶掉（recordChipFlights 先 clear），
     * 所以 bot 行动、发牌、结算前先等动画收尾，飞行的钱不会被凭空打断。
     */
    private suspend fun awaitChipFlights() {
        if (chipFlights.isEmpty()) return
        val total = ChipFlightTiming.totalMs(chipFlights.toList())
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
            if (!LogMarkers.isHoleCardLine(raw)) {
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
        // 观战模式下亮出还在牌局里的玩家底牌；联机不亮，避免把客人的底牌泄露给房主。
        val spectateReveal = !mpMode && ui.spectating
        if ((!humanTurn || !showWinRate) &&
            (winRate != null || winRateCalculating || winRateJob != null)
        ) {
            clearWinRate()
        }
        updateSpectateWinRates(e)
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
                difficulty = p.difficulty,
                bet = p.streetBet,
                hole = p.hole.toList(),
                faceUp = p.hole.isNotEmpty() &&
                    (p.isHuman || ((spectateReveal || e.showdownReveal) && !p.folded)),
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
                totalCommitted = p.totalCommitted,
            )
        }

        val humanProfile = primaryBrain?.seatProfile(0)?.let { p ->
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
                style = primaryBrain?.playerStyle(0, e.players.size) ?: com.hfq.holdem.engine.PlayerStyle.UNKNOWN,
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
            spectateWinRates = spectateWinRates,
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
            career = career,
            achievementToast = achievementToast,
            careerDisabledForGame = careerDisabled,
        )
        if (mpMode) {
            // 快照广播：常规动作 120ms 节流；本手结束、轮到远程真人时必须立即发，
            // 否则客人要么看不到结算、要么轮到自己了却没有最新状态。
            val urgent = e.phase == Phase.HAND_OVER ||
                (e.phase == Phase.BETTING && e.toAct in remoteHumanSeats)
            val now = SystemClock.elapsedRealtime()
            if (urgent || now - lastBroadcastElapsed >= BROADCAST_MIN_INTERVAL_MS) {
                lastBroadcastElapsed = now
                Mp.get(getApplication()).broadcastState(e)
            }
        }
        persistGame(force = forcePersist)
    }

    /** 供 Activity 在退到后台时立即落盘。 */
    fun persistNow() {
        persistGame(force = true)
    }

    private fun persistGame(force: Boolean = false) {
        // 联机对局不落盘：一旦退出就回到大厅，也没有断线恢复。
        if (mpMode) return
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
                opponentStatsJson = primaryBrain?.statsJson() ?: "",
                timeline = talkTimeline.toList(),
                careerDisabled = careerDisabled,
            ),
        )
    }

    /**
     * 机器人决策 brain 工厂：高手档用 NN 精英策略（单一权重 ppo_v10 = 桌型门控 ppo_v7 +
     * 抓鸡门控 + 大注防守门控 + check-raise 门控；656 维特征含超池防守与过牌后 check-raise 场景）；
     * 权重缺失/损坏时回退规则引擎；轻松/标准档维持 BotBrain 不变。
     */
    private fun createBrain(
        difficulty: Difficulty,
        playerCount: Int,
    ): PlayerBrain =
        if (difficulty == Difficulty.HARD) {
            val app = getApplication<android.app.Application>()
            val asset = com.hfq.holdem.nn.NnPlayer.assetForPlayerCount(playerCount)
            com.hfq.holdem.nn.NnPlayer.create(app, asset)
                ?: BotBrain(difficulty)
        } else {
            BotBrain(difficulty)
        }

    /** 按本局实际出现的机器人难度各建一个 brain；同难度座位共享实例（保留原单难度行为）。 */
    private fun createBrains(config: RoomConfig): Map<Difficulty, PlayerBrain> {
        val active = (1 until config.playerCount)
            .map { config.botDifficultyAt(it) }
            .distinct()
        return active.associateWith { createBrain(it, config.playerCount) }
    }

    /** 统计/画像的读取代表（所有 brain 都喂同一份全桌动作流，统计一致）。 */
    private val primaryBrain: PlayerBrain?
        get() = brains[Difficulty.HARD] ?: brains[Difficulty.NORMAL] ?: brains[Difficulty.EASY]

    /** 取某座位机器人对应的 brain；远程真人等无难度座位回退代表 brain。 */
    private fun seatBrain(e: GameEngine, seat: Int): PlayerBrain? {
        val p = e.players.getOrNull(seat) ?: return null
        return p.difficulty?.let { brains[it] } ?: primaryBrain
    }

    /** 所有 brain 都要收到每手开始/动作观察，保证各自对手模型统计完整。 */
    private fun notifyHandStarted(e: GameEngine) {
        brains.values.forEach { it.onHandStarted(e) }
    }

    private fun observeAll(e: GameEngine, seat: Int, action: Action) {
        brains.values.forEach { it.observeAction(e, seat, action) }
    }

    private fun restoreAllStats(raw: String?) {
        brains.values.forEach { it.restoreStats(raw) }
    }

    private fun restoreSavedGame() {
        val saved = GameStateStore.load(getApplication()) ?: return
        val e = saved.engine
        engine = e
        brains = createBrains(e.config)
        restoreAllStats(saved.opponentStatsJson)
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
            talkTimeline.addAll(
                saved.timeline.filterNot { !it.isSpeech && LogMarkers.isHoleCardLine(it.text) },
            )
        } else {
            // 旧存档没有时间线：先恢复动作（空行分隔符不进时间线），再把留存发言补在末尾。
            saved.sessionLog.filterNot { it.isBlank() || LogMarkers.isHoleCardLine(it) }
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
        careerDisabled = saved.careerDisabled
        timeMachinePoints.clear()
        nextTimeMachinePointId = 1
        ui = ui.copy(
            screen = Screen.GAME,
            config = e.config,
            careerDisabledForGame = careerDisabled,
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

    /**
     * 观战时给每位在局玩家算底池份额。
     *
     * 只有手牌公开（观战）且至少两人还在局中时才算；同一手牌、同一公共牌、
     * 同一批在局玩家只算一次。结果按最大余数法转成整数百分比，保证相加正好 100。
     */
    private fun updateSpectateWinRates(e: GameEngine) {
        // 观战胜率与「轮到自己时显示胜率」开关无关：那个开关只控制真人自己的胜率。
        val active = !mpMode && ui.spectating &&
            (e.phase == Phase.BETTING || e.phase == Phase.ADVANCE)
        val live = if (active) {
            e.players.filter { it.inHand && !it.folded && it.hole.size >= 2 }
        } else {
            emptyList()
        }
        if (live.size < 2) {
            if (spectateWinRates.isNotEmpty() || spectateWinRateJob != null) {
                clearSpectateWinRates()
            }
            return
        }
        val key = buildString {
            append(e.handNumber).append('|').append(e.board.joinToString(","))
            live.forEach { append('|').append(it.seat).append(':').append(it.hole.joinToString("-")) }
        }
        if (key == spectateWinRateKey) return
        spectateWinRateKey = key
        val token = ++spectateWinRateToken
        spectateWinRateJob?.cancel()
        val holes = live.map { it.hole.copyOf() }
        val seats = live.map { it.seat }
        // 弃牌玩家的底牌已经扣下，不能再被发到公共牌里。
        val deadCards = e.players
            .filter { it.inHand && it.folded && it.hole.size >= 2 }
            .flatMap { p -> p.hole.map { it } }
        val board = e.board.toList()
        spectateWinRateJob = viewModelScope.launch {
            val shares = withContext(Dispatchers.Default) {
                MonteCarlo(Random(System.nanoTime()))
                    .equities(holes, board, SPECTATE_WIN_RATE_SIMS, deadCards)
            }
            if (isActive && token == spectateWinRateToken) {
                val percents = MonteCarlo.percentShares(shares)
                spectateWinRates = seats.indices.associate { seats[it] to percents[it] }
                spectateWinRateJob = null
                refresh()
            }
        }
    }

    private fun clearSpectateWinRates() {
        spectateWinRateJob?.cancel()
        spectateWinRateJob = null
        spectateWinRateToken++
        spectateWinRateKey = null
        spectateWinRates = emptyMap()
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
        const val SPECTATE_WIN_RATE_SIMS = 4000
        const val SESSION_LOG_LIMIT = 3000
        const val TALK_TIMELINE_LIMIT = 300
        const val TALK_PROMPT_ACTIONS = 90
        const val TALK_PROMPT_SPEECHES = 30
        const val TALK_QUEUE_LIMIT = 3
        const val TIME_MACHINE_LIMIT = 80
        const val BUBBLE_DURATION_MS = 5000L
        const val ACHIEVEMENT_TOAST_MS = 4200L
        /** 存档限流：两次落盘之间的最小间隔。 */
        const val PERSIST_MIN_INTERVAL_MS = 1_000L
        /** 联机快照广播限流：常规动作之间的最小间隔（本手结束/远程真人轮次不受限）。 */
        const val BROADCAST_MIN_INTERVAL_MS = 120L
    }
}
