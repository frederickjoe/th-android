package com.hfq.holdem.net

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.util.Log
import com.hfq.holdem.R
import com.hfq.holdem.i18n.tr
import android.net.MacAddress
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pDevice
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.net.wifi.p2p.nsd.WifiP2pDnsSdServiceInfo
import android.net.wifi.p2p.nsd.WifiP2pDnsSdServiceRequest
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.net.InetAddress

/** 搜索到的可加入房间（来自 WiFi Direct DNS-SD 服务广播）。 */
data class P2pRoom(
    val deviceAddress: String,
    val roomName: String,
    val hostName: String,
    val seats: Int,
    val humansJoined: Int,
    val bots: Int,
    /** 最近一次收到该房间 TXT 记录的时刻（elapsedRealtime），用于清理过期房间。 */
    val lastSeenMs: Long = 0,
)

/** 搜索到的 WiFi Direct 对端设备：即使房间广播收不到，也能看到对方手机并直接加入。 */
data class P2pPeer(
    val deviceAddress: String,
    val deviceName: String,
    val status: Int,
)

/**
 * WiFi Direct（P2P）封装：房主建组并用 DNS-SD 广播房间；客人搜服务、连组。
 * 建组成功后房主是 Group Owner，客人在 onGroupReady 里拿到 Owner 地址去连 TCP。
 */
class WifiDirectController(
    private val context: Context,
    private val listener: Listener,
) {
    interface Listener {
        /** WiFi Direct 可用性变化（系统开关 P2P 时回调）。 */
        fun onP2pEnabled(enabled: Boolean)
        /** 客人端：搜到的房间列表更新。 */
        fun onRoomsChanged(rooms: List<P2pRoom>)
        /** 客人端：搜到的对端设备列表更新。 */
        fun onPeersChanged(peers: List<P2pPeer>)
        /** P2P 组就绪：房主 isOwner=true；客人带 groupOwnerAddress 去连 socket。 */
        fun onGroupReady(info: WifiP2pInfo)
        fun onGroupDissolved()
        fun onError(message: String)
    }

    private val manager = context.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
    private var channel: WifiP2pManager.Channel? = null
    private var registered = false
    private var advertising = false
    private var discovering = false
    private var currentInstanceName: String? = null
    private var currentTxt: Map<String, String> = emptyMap()

    private val rooms = LinkedHashMap<String, P2pRoom>()
    private val _roomsFlow = MutableStateFlow<List<P2pRoom>>(emptyList())
    val roomsFlow: StateFlow<List<P2pRoom>> = _roomsFlow

    private val _peersFlow = MutableStateFlow<List<P2pPeer>>(emptyList())
    val peersFlow: StateFlow<List<P2pPeer>> = _peersFlow

    private val peerListListener = WifiP2pManager.PeerListListener { peers ->
        val list = peers.deviceList.map { d ->
            P2pPeer(
                deviceAddress = d.deviceAddress,
                deviceName = d.deviceName.ifBlank { tr(R.string.net_unnamed_device) },
                status = d.status,
            )
        }
        Log.d(TAG, "peers=${list.map { "${it.deviceName}(${it.status})" }}")
        _peersFlow.value = list
        listener.onPeersChanged(list)
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            when (intent.action) {
                WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION -> {
                    val enabled = intent.getIntExtra(
                        WifiP2pManager.EXTRA_WIFI_STATE,
                        WifiP2pManager.WIFI_P2P_STATE_DISABLED,
                    ) == WifiP2pManager.WIFI_P2P_STATE_ENABLED
                    Log.d(TAG, "p2p state: enabled=$enabled")
                    listener.onP2pEnabled(enabled)
                    if (!enabled) {
                        rooms.clear()
                        _roomsFlow.value = emptyList()
                    }
                }
                WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION -> {
                    // 拉取最新对端列表：即使 DNS-SD 房间广播收不到，设备也在这里出现。
                    if (discovering) {
                        runCatching { manager?.requestPeers(channel, peerListListener) }
                    }
                }
                WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> {
                    val info = intent.getParcelableExtra<WifiP2pInfo>(WifiP2pManager.EXTRA_WIFI_P2P_INFO)
                    val networkInfo = intent.getParcelableExtra<android.net.NetworkInfo>(
                        WifiP2pManager.EXTRA_NETWORK_INFO,
                    )
                    val connected = networkInfo?.isConnected == true
                    Log.d(TAG, "p2p conn: formed=${info?.groupFormed} owner=${info?.isGroupOwner} ownerAddr=${info?.groupOwnerAddress} connected=$connected")
                    if (connected && info != null && info.groupFormed) {
                        listener.onGroupReady(info)
                    } else if (!connected) {
                        listener.onGroupDissolved()
                    }
                }
            }
        }
    }

    private val serviceListener = object : WifiP2pManager.DnsSdServiceResponseListener {
        override fun onDnsSdServiceAvailable(
            instanceName: String,
            registrationType: String,
            sourceDevice: WifiP2pDevice,
        ) {
            Log.d(TAG, "svc available: $instanceName / $registrationType from ${sourceDevice.deviceName}")
            // 房间详情在 TXT 记录回调里到齐；这里记住是「我们的服务类型」的来源设备。
            seenDevices[sourceDevice.deviceAddress] = instanceName
        }
    }

    private val txtListener = object : WifiP2pManager.DnsSdTxtRecordListener {
        override fun onDnsSdTxtRecordAvailable(
            fullDomainName: String,
            txtRecord: Map<String, String>,
            sourceDevice: WifiP2pDevice,
        ) {
            Log.d(TAG, "txt record: $txtRecord from ${sourceDevice.deviceName}")
            val room = P2pRoom(
                deviceAddress = sourceDevice.deviceAddress,
                roomName = txtRecord["n"].orEmpty().ifEmpty { tr(R.string.net_game_name) },
                hostName = txtRecord["h"].orEmpty(),
                seats = txtRecord["s"]?.toIntOrNull() ?: 0,
                humansJoined = txtRecord["j"]?.toIntOrNull() ?: 0,
                bots = txtRecord["b"]?.toIntOrNull() ?: 0,
                lastSeenMs = android.os.SystemClock.elapsedRealtime(),
            )
            rooms[sourceDevice.deviceAddress] = room
            _roomsFlow.value = rooms.values.toList()
        }
    }

    private val seenDevices = HashMap<String, String>()

    fun start() {
        if (manager == null) {
            listener.onError(tr(R.string.net_no_wifi_direct))
            return
        }
        if (channel == null) {
            channel = manager.initialize(context, context.mainLooper, null)
        }
        if (!registered) {
            val filter = IntentFilter().apply {
                addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
                addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
                addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
                addAction(WifiP2pManager.WIFI_P2P_THIS_DEVICE_CHANGED_ACTION)
            }
            ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
            registered = true
        }
    }

    fun stop() {
        stopAdvertising()
        stopDiscovery()
        runCatching { manager?.removeGroup(channel, null) }
        if (registered) {
            runCatching { context.unregisterReceiver(receiver) }
            registered = false
        }
    }

    // ---------- 房主：广播房间 ----------

    @SuppressLint("MissingPermission")
    fun advertiseRoom(roomName: String, hostName: String, seats: Int, humansJoined: Int, bots: Int) {
        val mgr = manager ?: return
        val ch = channel ?: return
        // 已经在广播时先摘掉旧记录，保证人数变化（TXT 的 j）能更新到搜索方。
        if (advertising && currentInstanceName != null) {
            runCatching {
                mgr.removeLocalService(
                    ch,
                    WifiP2pDnsSdServiceInfo.newInstance(currentInstanceName!!, SERVICE_TYPE, currentTxt),
                    null,
                )
            }
        }
        currentTxt = mapOf(
            "n" to roomName.take(60),
            "h" to hostName.take(40),
            "s" to seats.toString(),
            "j" to humansJoined.toString(),
            "b" to bots.toString(),
        )
        // 实例名只用作服务类型标识，展示名走 TXT（DNS-SD 实例名长度有限制）。
        val instance = "holdem" + (roomName.hashCode().toUInt() and 0xFFFFu)
        currentInstanceName = instance
        val serviceInfo = WifiP2pDnsSdServiceInfo.newInstance(instance, SERVICE_TYPE, currentTxt)
        Log.d(TAG, "advertise room: instance=$instance txt=$currentTxt")
        mgr.addLocalService(ch, serviceInfo, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                Log.d(TAG, "addLocalService OK")
                advertising = true
            }

            override fun onFailure(reason: Int) {
                Log.e(TAG, "addLocalService FAIL $reason")
                listener.onError(tr(R.string.net_broadcast_failed, reasonText(reason)))
            }
        })
    }

    /** 等待室人数变化后刷新广播里的房间信息。 */
    fun refreshAdvertisedRoom(humansJoined: Int) {
        if (!advertising || currentInstanceName == null) return
        val mgr = manager ?: return
        val ch = channel ?: return
        val instance = currentInstanceName!!
        mgr.removeLocalService(ch, WifiP2pDnsSdServiceInfo.newInstance(
            instance, SERVICE_TYPE, currentTxt,
        ), null)
        advertiseRoomInternal(instance, humansJoined)
    }

    private fun advertiseRoomInternal(instance: String, humansJoined: Int) {
        val mgr = manager ?: return
        val ch = channel ?: return
        val txt = currentTxt + mapOf("j" to humansJoined.toString())
        currentTxt = txt
        mgr.addLocalService(
            ch,
            WifiP2pDnsSdServiceInfo.newInstance(instance, SERVICE_TYPE, txt),
            object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    advertising = true
                }

                override fun onFailure(reason: Int) = Unit
            },
        )
    }

    fun stopAdvertising() {
        if (!advertising) return
        currentInstanceName?.let { instance ->
            runCatching {
                manager?.removeLocalService(
                    channel,
                    WifiP2pDnsSdServiceInfo.newInstance(instance, SERVICE_TYPE, currentTxt),
                    null,
                )
            }
        }
        advertising = false
    }

    // ---------- 客人：搜索房间 ----------

    @SuppressLint("MissingPermission")
    fun startDiscovery() {        val mgr = manager ?: return
        val ch = channel ?: return
        if (discovering) return
        rooms.clear()
        _roomsFlow.value = emptyList()
        _peersFlow.value = emptyList()
        seenDevices.clear()
        // 清掉残留的旧直连组（上次异常退出可能留下），否则可能无法发现/加入新组。
        runCatching { mgr.removeGroup(ch, null) }
        mgr.setDnsSdResponseListeners(ch, serviceListener, txtListener)
        mgr.addServiceRequest(
            ch,
            WifiP2pDnsSdServiceRequest.newInstance(),
            object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    Log.d(TAG, "addServiceRequest OK")
                }
                override fun onFailure(reason: Int) {
                    Log.e(TAG, "addServiceRequest FAIL $reason")
                    listener.onError(tr(R.string.net_discover_failed, reasonText(reason)))
                }
            },
        )
        mgr.discoverPeers(ch, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                Log.d(TAG, "discoverPeers OK")
                discovering = true
            }

            override fun onFailure(reason: Int) {
                Log.e(TAG, "discoverPeers FAIL $reason")
                listener.onError(tr(R.string.net_search_failed, reasonText(reason)))
            }
        })
    }

    private fun refreshDiscovery() {
        // DNS-SD 响应由系统持续推送；这里无需额外请求。
    }

    fun stopDiscovery() {
        if (!discovering) return
        discovering = false
        runCatching { manager?.clearServiceRequests(channel, null) }
        rooms.clear()
        _roomsFlow.value = emptyList()
        _peersFlow.value = emptyList()
    }

    /** 是否正在扫描房间。 */
    val isDiscovering: Boolean get() = discovering

    /** 已在扫描时续一轮 discoverPeers，让新房间尽快出现、旧房间刷新。 */
    @SuppressLint("MissingPermission")
    fun rediscoverPeers() {
        val mgr = manager ?: return
        val ch = channel ?: return
        if (!discovering) return
        runCatching { mgr.discoverPeers(ch, null) }
    }

    /** 清掉超过一分钟没再广播的房间（房主已离开/解散）。 */
    fun pruneRooms() {
        val now = android.os.SystemClock.elapsedRealtime()
        val stale = rooms.filterValues { now - it.lastSeenMs > ROOM_STALE_MS }.keys.toList()
        if (stale.isNotEmpty()) {
            stale.forEach { rooms.remove(it) }
            _roomsFlow.value = rooms.values.toList()
        }
    }

    // ---------- 连接 ----------

    @SuppressLint("MissingPermission")
    fun connectTo(deviceAddress: String) {
        val mgr = manager ?: return
        val ch = channel ?: return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            listener.onError(tr(R.string.net_android11))
            return
        }
        val config = WifiP2pConfig.Builder()
            .setDeviceAddress(MacAddress.fromString(deviceAddress))
            .build()
        mgr.connect(ch, config, object : WifiP2pManager.ActionListener {
            override fun onSuccess() = Unit
            override fun onFailure(reason: Int) {
                listener.onError(tr(R.string.net_connect_failed, reasonText(reason)))
            }
        })
    }

    fun createGroup() {
        val mgr = manager ?: return
        val ch = channel ?: return
        Log.d(TAG, "createGroup requested")
        // 残留的直连组（上次对局没正常解散/对方强退）会让 createGroup 报 BUSY：
        // 先尝试移除旧组，稍等释放完成后再建；仍 BUSY 就再重试一次。
        runCatching { mgr.removeGroup(ch, null) }
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        handler.postDelayed({ createGroupAttempt(mgr, ch, handler, retriesLeft = 1) }, 600)
    }

    private fun createGroupAttempt(
        mgr: WifiP2pManager,
        ch: WifiP2pManager.Channel,
        handler: android.os.Handler,
        retriesLeft: Int,
    ) {
        mgr.createGroup(ch, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                Log.d(TAG, "createGroup OK")
            }
            override fun onFailure(reason: Int) {
                Log.e(TAG, "createGroup FAIL $reason")
                if (reason == 2 && retriesLeft > 0) {
                    Log.d(TAG, "createGroup retry after busy")
                    handler.postDelayed({ createGroupAttempt(mgr, ch, handler, retriesLeft - 1) }, 1200)
                } else {
                    listener.onError(tr(R.string.net_create_failed, reasonText(reason)))
                }
            }
        })
    }

    fun removeGroup() {
        runCatching { manager?.removeGroup(channel, null) }
    }

    companion object {
        private const val TAG = "HoldemP2p"
        const val SERVICE_TYPE = "_holdem._tcp."
        /** 房主 TCP 端口。 */
        const val GAME_PORT = 48231
        /** 房间广播超过这个时长没有刷新就从列表里清掉。 */
        private const val ROOM_STALE_MS = 60_000L

        /** 把 WifiP2pManager 的失败码翻译成人话。 */
        fun reasonText(reason: Int): String = when (reason) {
            0 -> tr(R.string.net_internal_error)
            1 -> tr(R.string.net_p2p_unsupported)
            2 -> tr(R.string.net_busy)
            3 -> tr(R.string.net_missing_location)
            else -> tr(R.string.net_error_code, reason)
        }
    }
}
