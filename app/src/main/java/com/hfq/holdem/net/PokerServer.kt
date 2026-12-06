package com.hfq.holdem.net

import com.hfq.holdem.R
import com.hfq.holdem.i18n.PlayerNames
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 房主侧 TCP 服务：等待室接受加入并分配座位，开局后连接-座位绑定不变。
 * 消息为一行 JSON；广播给所有客人，也可按座位单发。
 */
class PokerServer(
    private val scope: CoroutineScope,
    private val callbacks: Callbacks,
) {
    interface Callbacks {
        /** 客人连上并发来 join；返回分配的座位，<0 表示拒绝（房间满了等）。 */
        fun onJoinRequested(name: String, avatar: String, reply: (String) -> Unit): Int

        fun onClientMessage(seat: Int, json: org.json.JSONObject)

        fun onClientDisconnected(seat: Int)
    }

    private class Client(
        val socket: Socket,
        val writer: BufferedWriter,
    )

    private val serverSocket = AtomicBoolean(false)
    private var socket: ServerSocket? = null
    private val clients = ConcurrentHashMap<Int, Client>()

    fun start() {
        if (!serverSocket.compareAndSet(false, true)) return
        scope.launch(Dispatchers.IO) {
            try {
                val server = ServerSocket(WifiDirectController.GAME_PORT)
                socket = server
                while (serverSocket.get()) {
                    val client = runCatching { server.accept() }.getOrNull() ?: break
                    handleClient(client)
                }
            } catch (t: Throwable) {
                if (serverSocket.get()) callbacks.onClientDisconnected(-1)
            }
        }
        // 心跳：WiFi Direct 组可能悄悄散掉，客人靠 45s 读超时感知；写失败时把
        // 死连接的 socket 关掉，读线程会走统一的断开清理（只清一次）。
        scope.launch(Dispatchers.IO) {
            while (serverSocket.get()) {
                kotlinx.coroutines.delay(HEARTBEAT_MS)
                if (clients.isNotEmpty()) broadcast(Protocol.ping())
            }
        }
    }

    private fun handleClient(raw: Socket) {
        scope.launch(Dispatchers.IO) {
            var seat = -1
            try {
                raw.soTimeout = CONNECT_TIMEOUT_MS
                val reader = BufferedReader(InputStreamReader(raw.getInputStream(), Charsets.UTF_8))
                val writer = BufferedWriter(OutputStreamWriter(raw.getOutputStream(), Charsets.UTF_8))
                val first = reader.readLine() ?: return@launch
                val hello = Protocol.decode(first) ?: return@launch
                if (Protocol.typeOf(hello) != Protocol.TYPE_JOIN) return@launch
                raw.soTimeout = 0
                seat = callbacks.onJoinRequested(
                    hello.optString("name").ifBlank { PlayerNames.random() },
                    hello.optString("avatar").ifBlank { "🙂" },
                ) { reply -> synchronized(writer) { writer.write(reply); writer.flush() } }
                if (seat < 0) {
                    runCatching { raw.close() }
                    return@launch
                }
                val conn = Client(raw, writer)
                clients[seat] = conn
                while (true) {
                    val line = reader.readLine() ?: break
                    val msg = Protocol.decode(line) ?: continue
                    callbacks.onClientMessage(seat, msg)
                }
            } catch (t: Throwable) {
                // 读断了就走离开流程
            } finally {
                if (seat >= 0) {
                    clients.remove(seat)
                    callbacks.onClientDisconnected(seat)
                }
                runCatching { raw.close() }
            }
        }
    }

    fun send(seat: Int, message: String): Boolean {
        val conn = clients[seat] ?: return false
        val ok = runCatching {
            synchronized(conn.writer) {
                conn.writer.write(message)
                conn.writer.flush()
            }
        }.isSuccess
        if (!ok) runCatching { conn.socket.close() }
        return ok
    }

    fun broadcast(message: String) {
        clients.keys.toList().forEach { seat -> send(seat, message) }
    }

    fun closeAll() {
        serverSocket.set(false)
        runCatching { socket?.close() }
        socket = null
        clients.values.forEach { runCatching { it.socket.close() } }
        clients.clear()
    }

    companion object {
        private const val CONNECT_TIMEOUT_MS = 8000
        private const val HEARTBEAT_MS = 15_000L
    }
}
