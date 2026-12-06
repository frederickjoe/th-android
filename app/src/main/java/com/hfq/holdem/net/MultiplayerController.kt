package com.hfq.holdem.net

import android.content.Context
import android.net.wifi.p2p.WifiP2pDevice
import android.util.Log
import com.hfq.holdem.R
import com.hfq.holdem.engine.Action
import com.hfq.holdem.engine.Difficulty
import com.hfq.holdem.engine.RoomConfig
import com.hfq.holdem.i18n.PlayerNames
import com.hfq.holdem.i18n.tr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** 联机阶段：大厅（含创建/加入面板）→ 等待室 → 对局。 */
enum class MpPhase { LOBBY, HOST_WAITING, GUEST_WAITING, HOST_GAME, GUEST_GAME }

/** 等待室里展示的一个座位。 */
data class MpSeatUi(
    val seat: Int,
    val name: String,
    val avatar: String,
    val isHost: Boolean,
    val isBot: Boolean,
    val isMe: Boolean,
)

/** 远程真人（座位 + 昵称 + 头像），房主开局时交给引擎。 */
data class RemoteHuman(val seat: Int, val name: String, val avatar: String)

/** 房主侧回调：由 GameViewModel 实现（联机对局的权威端）。 */
interface MpHostBridge {
    fun startMpGame(config: RoomConfig, humans: List<RemoteHuman>)
    fun applyRemoteAction(seat: Int, action: Action)
    fun remoteNextHand()
    fun remotePoke(requesterSeat: Int, botSeat: Int)
    fun remoteChat(requesterSeat: Int, text: String)
    fun remoteLeft(seat: Int)
}

/** 客人侧回调：由 GuestViewModel 实现。 */
interface MpGuestBridge {
    fun onWelcome(seat: Int, room: JSONObject)
    fun onRoomUpdate(players: JSONArray)
    fun onStartGame(seat: Int, config: JSONObject, players: JSONArray, trashTalk: Boolean)
    fun onState(engineJson: String)
    fun onSpeech(seat: Int, name: String, avatar: String, text: String, isHuman: Boolean, pokeSeat: Int)
    fun onOver(text: String)
    fun onKicked(reason: String)
}

/**
 * 联机总控：WiFi Direct 建组/搜索 + TCP 房间 + 消息路由。
 * 房主是唯一权威端（跑引擎、机器人、垃圾话），客人只收脱敏快照、上行操作。
 */
class MultiplayerController(private val appContext: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var wifi: WifiDirectController? = null
    private var server: PokerServer? = null
    private var client: PokerClient? = null

    var hostBridge: MpHostBridge? = null
    var guestBridge: MpGuestBridge? = null

    private val _phase = MutableStateFlow(MpPhase.LOBBY)
    val phase: StateFlow<MpPhase> = _phase

    private val _roomName = MutableStateFlow("")
    val roomName: StateFlow<String> = _roomName

    private val _seatList = MutableStateFlow<List<MpSeatUi>>(emptyList())
    val seatList: StateFlow<List<MpSeatUi>> = _seatList

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    private val _mySeat = MutableStateFlow(0)
    val mySeat: StateFlow<Int> = _mySeat

    private val _trashTalkAvailable = MutableStateFlow(false)
    val trashTalkAvailable: StateFlow<Boolean> = _trashTalkAvailable

    /** 客人端：搜到的房间列表。 */
    private val _rooms = MutableStateFlow<List<P2pRoom>>(emptyList())
    val rooms: StateFlow<List<P2pRoom>> = _rooms

    /** 客人端：搜到的对端设备（房间广播收不到时的兜底入口）。 */
    private val _peers = MutableStateFlow<List<P2pPeer>>(emptyList())
    val peers: StateFlow<List<P2pPeer>> = _peers

    // 房间参数（创建时确定）
    private var roomSeats = 6
    private var roomBots = 2
    private var roomChips = 1000
    private var roomBlind = 20
    private var roomDifficulty = Difficulty.NORMAL
    private var hostName = tr(R.string.common_host)
    private var hostAvatar = "😎"
    private var roomLocked = false
    /** 客人已发起过 socket 连接（P2P 连接广播可能多次触发，不能重复连）。 */
    private var clientConnected = false
    /** 客人已点了某个房间、正在等 P2P 连接建立（此阶段 phase 仍是 LOBBY）。 */
    private var joining = false
    /** 房间代号：每次创建/解散都自增，用来拦住「已经被取消的开局」迟到点火。 */
    private var roomEpoch = 0

    /** 扫描期间的定期重新发现循环（DNS-SD 发现窗口可能错过新 advertise 的房间）。 */
    private var discoveryLoopJob: kotlinx.coroutines.Job? = null

    /** 等待室里已加入的客人（座位从 1 开始，与连接绑定）。 */
    private val waitingGuests = ArrayList<RemoteHuman>()
    private var nextGuestSeat = 1

    fun showError(msg: String) {
        _error.value = msg
        scope.launch {
            kotlinx.coroutines.delay(5000)
            if (_error.value == msg) _error.value = null
        }
    }

    private fun clearError() {
        _error.value = null
    }

    private fun ensureWifi(): WifiDirectController? {
        wifi?.let { return it }
        val controller = WifiDirectController(appContext, object : WifiDirectController.Listener {
            override fun onP2pEnabled(enabled: Boolean) {
                if (!enabled) showError(tr(R.string.net_wifi_off))
            }

            override fun onRoomsChanged(rooms: List<P2pRoom>) {
                _rooms.value = rooms
            }

            override fun onPeersChanged(peers: List<P2pPeer>) {
                _peers.value = peers.filter { it.status == WifiP2pDevice.AVAILABLE || it.status == WifiP2pDevice.INVITED }
            }

            override fun onGroupReady(info: android.net.wifi.p2p.WifiP2pInfo) {
                if (info.isGroupOwner) {
                    // 房主自己建组，必然是 Group Owner。
                    if (_phase.value == MpPhase.HOST_WAITING) {
                        server?.start()
                        advertiseCurrentRoom()
                    }
                    return
                }
                // 客人：P2P 组就绪，立刻连房主的 socket 并发送 join。
                if (joining && !clientConnected) {
                    val owner = info.groupOwnerAddress
                    if (owner != null) {
                        clientConnected = true
                        val (name, avatar) = guestIdentity()
                        client?.connect(owner, name, avatar)
                    }
                }
            }

            override fun onGroupDissolved() {
                // 组散了：房主侧等待中则提示；客人侧等 kick/断线消息。
            }

            override fun onError(message: String) {
                showError(message)
            }
        })
        wifi = controller
        controller.start()
        return controller
    }

    // ---------- 房主：创建房间 ----------

    fun createRoom(
        roomName: String,
        name: String,
        avatar: String,
        seats: Int,
        bots: Int,
        chips: Int,
        bigBlind: Int,
        difficulty: Difficulty,
    ) {
        clearError()
        val w = ensureWifi() ?: return
        roomSeats = seats
        roomBots = bots
        roomChips = chips
        roomBlind = bigBlind
        roomDifficulty = difficulty
        hostName = name
        hostAvatar = avatar
        _roomName.value = roomName
        waitingGuests.clear()
        nextGuestSeat = 1
        roomLocked = false
        roomEpoch++

        server = PokerServer(scope, serverCallbacks)
        _phase.value = MpPhase.HOST_WAITING
        _mySeat.value = 0
        updateSeatList()
        w.createGroup()
    }

    private fun advertiseCurrentRoom() {
        wifi?.advertiseRoom(
            roomName = _roomName.value,
            hostName = hostName,
            seats = roomSeats,
            humansJoined = waitingGuests.size + 1,
            bots = roomBots,
        )
    }

    private val serverCallbacks = object : PokerServer.Callbacks {
        override fun onJoinRequested(
            name: String,
            avatar: String,
            reply: (String) -> Unit,
        ): Int {
            synchronized(waitingGuests) {
                if (roomLocked || _phase.value != MpPhase.HOST_WAITING) {
                    reply(Protocol.kick(tr(R.string.net_game_started)))
                    return -1
                }
                if (waitingGuests.size + 1 + roomBots > roomSeats) {
                    reply(Protocol.kick(tr(R.string.net_room_full)))
                    return -1
                }
                val seat = nextGuestSeat++
                waitingGuests.add(RemoteHuman(seat, name, avatar))
                val room = roomPlayersJson()
                reply(Protocol.welcome(seat, room))
                updateSeatList()
                scope.launch(Dispatchers.IO) {
                    server?.broadcast(Protocol.room(room.getJSONArray("players")))
                }
                advertiseCurrentRoom()
                return seat
            }
        }

        override fun onClientMessage(seat: Int, json: JSONObject) {
            scope.launch(Dispatchers.Main) { handleClientMessage(seat, json) }
        }

        override fun onClientDisconnected(seat: Int) {
            if (seat < 0) return
            scope.launch(Dispatchers.Main) { handleGuestDisconnected(seat) }
        }
    }

    private fun handleClientMessage(seat: Int, msg: JSONObject) {
        when (Protocol.typeOf(msg)) {
            Protocol.TYPE_ACTION -> {
                if (_phase.value != MpPhase.HOST_GAME) return
                Log.d("HoldemMp", "host recv action from seat=$seat: ${msg.optString("type")}")
                val action = when (msg.optString("type")) {
                    "fold" -> Action.Fold
                    "check" -> Action.Check
                    "call" -> Action.Call
                    "raise" -> Action.Raise(msg.optInt("to"))
                    else -> return
                }
                hostBridge?.applyRemoteAction(seat, action)
            }
            Protocol.TYPE_NEXT_HAND -> hostBridge?.remoteNextHand()
            Protocol.TYPE_POKE -> hostBridge?.remotePoke(seat, msg.optInt("seat"))
            Protocol.TYPE_CHAT -> hostBridge?.remoteChat(seat, msg.optString("text"))
        }
    }

    private fun handleGuestDisconnected(seat: Int) {
        when (_phase.value) {
            MpPhase.HOST_WAITING -> {
                synchronized(waitingGuests) {
                    waitingGuests.removeAll { it.seat == seat }
                }
                updateSeatList()
                scope.launch(Dispatchers.IO) {
                    server?.broadcast(Protocol.room(roomPlayersJson().getJSONArray("players")))
                }
                advertiseCurrentRoom()
            }
            MpPhase.HOST_GAME -> hostBridge?.remoteLeft(seat)
            else -> Unit
        }
    }

    /** 房主点「开始牌局」：锁定房间，把配置分发给所有客人，然后本机开局。 */
    fun hostStartGame(trashTalkEnabled: Boolean) {
        if (_phase.value != MpPhase.HOST_WAITING || roomLocked) return
        // 房主端的引擎由 GameViewModel 驱动。离开过房间后这个桥一直有效，
        // 不能再被 teardown 清空，否则第二次创建房间开局会卡在空牌桌。
        val bridge = hostBridge
        if (bridge == null) {
            showError(tr(R.string.net_not_ready))
            return
        }
        val humans = synchronized(waitingGuests) { waitingGuests.toList() }
        if (humans.size + roomBots < 2) {
            showError(tr(R.string.net_need_two_players))
            return
        }
        roomLocked = true
        val epoch = roomEpoch
        wifi?.stopAdvertising()
        val humansTotal = humans.size + 1
        val config = RoomConfig(
            playerCount = humansTotal + roomBots,
            startingChips = roomChips,
            smallBlind = roomBlind / 2,
            bigBlind = roomBlind,
            difficulty = roomDifficulty,
            playerName = hostName,
            playerAvatar = hostAvatar,
            maxChip = com.hfq.holdem.engine.ChipDenominations.capFor(
                humansTotal + roomBots,
                roomChips,
            ),
        )
        val configJson = Protocol.roomConfigJson(
            seats = config.playerCount,
            bots = roomBots,
            startingChips = roomChips,
            smallBlind = config.smallBlind,
            bigBlind = config.bigBlind,
            difficulty = roomDifficulty.name,
            maxChip = config.maxChip,
        )
        val playersJson = JSONArray()
        playersJson.put(Protocol.roomPlayer(0, hostName, hostAvatar, isHost = true, isBot = false))
        humans.forEach { h ->
            playersJson.put(Protocol.roomPlayer(h.seat, h.name, h.avatar, isHost = false, isBot = false))
        }
        repeat(roomBots) { i ->
            playersJson.put(
                Protocol.roomPlayer(
                    humansTotal + i,
                    tr(R.string.common_robot),
                    "🤖",
                    isHost = false,
                    isBot = true,
                ),
            )
        }
        scope.launch(Dispatchers.IO) {
            // 每个客人收到带自己座位的 start；发送完成后才在主线程点火开局，
            // 保证 start 在 socket 上排在第一份快照之前（客人 onStartGame 会建 UI）。
            humans.forEach { h ->
                if (epoch != roomEpoch) return@launch
                server?.send(
                    h.seat,
                    Protocol.start(h.seat, configJson, playersJson, trashTalkEnabled),
                )
            }
            scope.launch(Dispatchers.Main) {
                // 发送期间用户可能已经离开等待室 / 又开了新房间：
                // 这时不要再点火，否则会被硬拉回牌桌。先把房主端引擎点亮，
                // 再切到牌桌，避免等待室和牌桌之间闪一帧空桌。
                if (epoch != roomEpoch || _phase.value != MpPhase.HOST_WAITING) return@launch
                bridge.startMpGame(config, humans)
                _phase.value = MpPhase.HOST_GAME
            }
        }
    }

    // ---------- 客人：搜索并加入 ----------

    /**
     * 开始扫描房间。不切 phase：客人留在联机主页看房间列表，
     * 等真正加入（收到 welcome）才进等待室。
     */
    fun startDiscovery() {
        clearError()
        val w = ensureWifi() ?: return
        client = client ?: PokerClient(scope, clientCallbacks)
        w.startDiscovery()
        // 定期续一轮发现：只发一次 discoverPeers 可能错过之后才 advertise 的房间。
        discoveryLoopJob?.cancel()
        discoveryLoopJob = scope.launch {
            while (true) {
                kotlinx.coroutines.delay(5000)
                if (_phase.value == MpPhase.LOBBY && !joining) refreshRooms()
            }
        }
    }

    fun joinRoom(deviceAddress: String) {
        clearError()
        joining = true
        wifi?.connectTo(deviceAddress)
    }

    /**
     * 调试钩子：自动搜索并加入第一个可用房间/设备。
     * 用于 adb 无法注入点击的设备（HyperOS 拦截 INJECT_EVENTS）做无人值守联机测试。
     */
    fun debugAutoJoin() {
        scope.launch {
            startDiscovery()
            val deadline = android.os.SystemClock.elapsedRealtime() + 60_000
            while (android.os.SystemClock.elapsedRealtime() < deadline && !joining) {
                val addr = _rooms.value.firstOrNull()?.deviceAddress
                    ?: _peers.value.firstOrNull()?.deviceAddress
                if (addr != null) {
                    Log.d("HoldemMp", "debugAutoJoin -> $addr")
                    joinRoom(addr)
                    return@launch
                }
                kotlinx.coroutines.delay(1200)
            }
            if (!joining) Log.e("HoldemMp", tr(R.string.net_debug_auto_join_timeout))
        }
    }

    /** 已在扫描时续一轮发现，让新房间尽快出现、过期房间清掉。 */
    fun refreshRooms() {
        val w = wifi ?: return
        if (w.isDiscovering) {
            w.rediscoverPeers()
            w.pruneRooms()
        }
    }

    /** 联机主页返回大厅：停在扫描（此时还没加入任何房间）。 */
    fun stopScanning() {
        joining = false
        wifi?.stopDiscovery()
    }

    /** 客人的昵称/头像：加入房间时随 join 消息发给房主。 */
    private fun guestIdentity(): Pair<String, String> {
        val prefs = appContext.getSharedPreferences("holdem_lobby", Context.MODE_PRIVATE)
        val name = PlayerNames.resolveSaved(prefs.getString("nickname", ""))
        val avatar = prefs.getString("avatar", "").orEmpty().ifBlank { "🙂" }
        return name to avatar
    }

    private val clientCallbacks = object : PokerClient.Callbacks {
        override fun onMessage(json: JSONObject) {
            scope.launch(Dispatchers.Main) { handleHostMessage(json) }
        }

        override fun onDisconnected(reason: String) {
            scope.launch(Dispatchers.Main) {
                if (_phase.value == MpPhase.GUEST_WAITING || _phase.value == MpPhase.GUEST_GAME) {
                    guestBridge?.onKicked(reason)
                    showError(reason)
                    leaveRoom()
                }
            }
        }
    }

    private fun handleHostMessage(msg: JSONObject) {
        val bridge = guestBridge
        Log.d("HoldemMp", "guest recv: ${Protocol.typeOf(msg)}")
        when (Protocol.typeOf(msg)) {
            Protocol.TYPE_WELCOME -> {
                // 真正加入成功：这时才进等待室。
                joining = false
                _phase.value = MpPhase.GUEST_WAITING
                _mySeat.value = msg.optInt("seat", -1)
                val room = msg.optJSONObject("room") ?: JSONObject()
                // 等待室展示不依赖 GuestViewModel：bridge 可能还没创建（懒加载 VM）。
                _roomName.value = room.optString("name")
                _seatList.value = newSeatUiList(room.optJSONArray("players") ?: JSONArray())
                bridge?.onWelcome(_mySeat.value, room)
            }
            Protocol.TYPE_ROOM -> {
                val players = msg.optJSONArray("players") ?: JSONArray()
                if (_phase.value == MpPhase.GUEST_WAITING) {
                    _seatList.value = newSeatUiList(players)
                }
                bridge?.onRoomUpdate(players)
            }
            Protocol.TYPE_START -> {
                val seat = msg.optInt("seat", _mySeat.value)
                _mySeat.value = seat
                _phase.value = MpPhase.GUEST_GAME
                wifi?.stopDiscovery()
                bridge?.onStartGame(
                    seat,
                    msg.optJSONObject("config") ?: JSONObject(),
                    msg.optJSONArray("players") ?: JSONArray(),
                    msg.optBoolean("trashTalk", false),
                )
            }
            Protocol.TYPE_STATE -> bridge?.onState(msg.optString("engine"))
            Protocol.TYPE_SPEECH -> {
                bridge?.onSpeech(
                    msg.optInt("seat"),
                    msg.optString("name"),
                    msg.optString("avatar"),
                    msg.optString("text"),
                    msg.optBoolean("isHuman"),
                    msg.optInt("pokeSeat", -1),
                )
            }
            Protocol.TYPE_OVER -> bridge?.onOver(msg.optString("text"))
            Protocol.TYPE_KICK -> {
                guestBridge?.onKicked(msg.optString("reason"))
                showError(msg.optString("reason").ifBlank { tr(R.string.net_room_dissolved) })
                leaveRoom()
            }
        }
    }

    // ---------- 等待室列表 ----------

    private fun roomPlayersJson(): JSONObject {
        val players = JSONArray()
        players.put(Protocol.roomPlayer(0, hostName, hostAvatar, isHost = true, isBot = false))
        synchronized(waitingGuests) {
            waitingGuests.forEach { g ->
                players.put(Protocol.roomPlayer(g.seat, g.name, g.avatar, isHost = false, isBot = false))
            }
        }
        repeat(roomBots) { i ->
            players.put(
                Protocol.roomPlayer(
                    waitingGuests.size + 1 + i,
                    tr(R.string.common_robot),
                    "🤖",
                    isHost = false,
                    isBot = true,
                ),
            )
        }
        return JSONObject().put("name", _roomName.value).put("players", players)
    }

    private fun updateSeatList() {
        _seatList.value = when (_phase.value) {
            MpPhase.HOST_WAITING -> {
                val list = ArrayList<MpSeatUi>()
                list.add(MpSeatUi(0, hostName, hostAvatar, isHost = true, isBot = false, isMe = true))
                synchronized(waitingGuests) {
                    waitingGuests.forEach { g ->
                        list.add(MpSeatUi(g.seat, g.name, g.avatar, false, false, false))
                    }
                }
                val botFirst = waitingGuests.size + 1
                repeat(roomBots) { i ->
                    list.add(
                        MpSeatUi(
                            botFirst + i,
                            tr(R.string.common_robot),
                            "🤖",
                            false,
                            true,
                            false,
                        ),
                    )
                }
                list
            }
            else -> _seatList.value
        }
    }

    private fun newSeatUiList(players: JSONArray): List<MpSeatUi> {
        val list = ArrayList<MpSeatUi>()
        for (i in 0 until players.length()) {
            val p = players.optJSONObject(i) ?: continue
            list.add(
                MpSeatUi(
                    seat = p.optInt("seat"),
                    name = p.optString("name"),
                    avatar = p.optString("avatar"),
                    isHost = p.optBoolean("host"),
                    isBot = p.optBoolean("bot"),
                    isMe = p.optInt("seat") == _mySeat.value,
                ),
            )
        }
        return list
    }

    /** 客人在等待室收到人数变化时刷新展示列表。 */
    fun guestRoomUpdated(players: JSONArray) {
        if (_phase.value != MpPhase.GUEST_WAITING) return
        _seatList.value = newSeatUiList(players)
    }

    // ---------- 对局中的广播（房主） ----------

    /** 把引擎快照按每个收件人脱敏后广播。 */
    fun broadcastState(engine: com.hfq.holdem.engine.GameEngine) {
        val srv = server ?: return
        scope.launch(Dispatchers.IO) {
            synchronized(waitingGuests) {
                waitingGuests.forEach { g ->
                    srv.send(g.seat, Protocol.state(EngineRedactor.forViewer(engine, g.seat)))
                }
            }
        }
    }

    fun broadcastSpeech(
        seat: Int,
        name: String,
        avatar: String,
        text: String,
        isHuman: Boolean,
        pokeSeat: Int,
    ) {
        val srv = server ?: return
        scope.launch(Dispatchers.IO) {
            srv.broadcast(Protocol.speech(seat, name, avatar, text, isHuman, pokeSeat))
        }
    }

    /** 牌局彻底结束（房主赢光 / 只剩一个机器人等），通知客人展示终局文案。 */
    fun broadcastOver(text: String) {
        val srv = server ?: return
        scope.launch(Dispatchers.IO) {
            srv.broadcast(Protocol.over(text))
        }
    }

    // ---------- 客人上行操作（座位由连接绑定，无需带座位号） ----------

    fun guestAction(type: String, raiseTo: Int = 0): Boolean =
        client?.send(Protocol.action(type, raiseTo)) ?: false

    fun guestNextHand(): Boolean = client?.send(Protocol.nextHand()) ?: false

    fun guestPoke(botSeat: Int): Boolean = client?.send(Protocol.poke(botSeat)) ?: false

    fun guestChat(text: String): Boolean = client?.send(Protocol.chat(text)) ?: false

    // ---------- 退出 ----------

    /** 客人离开（等待室或对局中）：断开连接回大厅。房主看到断连会自行清理。 */
    fun guestLeave() {
        leaveRoom()
    }

    /** 房主解散/离桌：通知所有客人回大厅，拆掉房间。 */
    fun hostLeave() {
        scope.launch(Dispatchers.IO) {
            server?.broadcast(Protocol.kick(tr(R.string.net_host_dissolved)))
            kotlinx.coroutines.delay(200)
            server?.closeAll()
        }
        teardown()
        _phase.value = MpPhase.LOBBY
        _seatList.value = emptyList()
    }

    /** 客人侧本地清理（连接已断或主动离开）。保留 guestBridge：GuestViewModel 与进程同生命周期。 */
    private fun leaveRoom() {
        client?.close()
        client = null
        clientConnected = false
        joining = false
        wifi?.removeGroup()
        _phase.value = MpPhase.LOBBY
        _seatList.value = emptyList()
        _mySeat.value = -1
    }

    private fun teardown() {
        server?.closeAll()
        server = null
        wifi?.stopAdvertising()
        wifi?.removeGroup()
        roomLocked = false
        roomEpoch++
        waitingGuests.clear()
        nextGuestSeat = 1
        // 不要清空 hostBridge：房主端 GameViewModel 与 Activity 同生命周期，
        // 清空后同一进程里再创建房间，开局会找不到引擎，卡在 0 人的空牌桌。
    }

    fun shutdown() {
        hostLeave()
        wifi?.stop()
        wifi = null
        scope.cancel()
    }
}
