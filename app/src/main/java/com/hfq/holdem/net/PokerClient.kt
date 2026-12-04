package com.hfq.holdem.net

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 客人侧 TCP 连接：连到房主（Group Owner），一行 JSON 一条消息。
 * 连接成功后必须先发 join（服务端靠它分配座位），之后等待房主下行。
 */
class PokerClient(
    private val scope: CoroutineScope,
    private val callbacks: Callbacks,
) {
    interface Callbacks {
        fun onMessage(json: org.json.JSONObject)

        fun onDisconnected(reason: String)
    }

    private var socket: Socket? = null
    private var writer: BufferedWriter? = null
    private val closed = AtomicBoolean(false)

    fun connect(address: InetAddress, name: String, avatar: String) {
        scope.launch(Dispatchers.IO) {
            try {
                val sock = Socket()
                sock.soTimeout = READ_TIMEOUT_MS
                sock.connect(java.net.InetSocketAddress(address, WifiDirectController.GAME_PORT), CONNECT_TIMEOUT_MS)
                socket = sock
                val w = BufferedWriter(OutputStreamWriter(sock.getOutputStream(), Charsets.UTF_8))
                writer = w
                // 第一条消息必须是 join，否则服务端会在超时后掐线。
                if (!send(Protocol.join(name, avatar))) return@launch
                val reader = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.UTF_8))
                while (true) {
                    val line = reader.readLine() ?: break
                    val msg = Protocol.decode(line) ?: continue
                    callbacks.onMessage(msg)
                }
                if (!closed.get()) callbacks.onDisconnected("与房主的连接已断开")
            } catch (t: java.net.SocketTimeoutException) {
                if (!closed.get()) callbacks.onDisconnected("与房主失去联系（心跳超时）")
            } catch (t: Throwable) {
                if (!closed.get()) callbacks.onDisconnected("无法连接房主：${t.message ?: "网络错误"}")
            }
        }
    }

    fun send(message: String): Boolean {
        val w = writer ?: return false
        return runCatching {
            synchronized(w) {
                w.write(message)
                w.flush()
            }
            true
        }.getOrDefault(false)
    }

    fun close() {
        closed.set(true)
        runCatching { socket?.close() }
        socket = null
        writer = null
    }

    companion object {
        /** 房主可能长时间不广播（本手结束等玩家点「下一手」），靠 15s 心跳保活。 */
        private const val READ_TIMEOUT_MS = 45_000
        private const val CONNECT_TIMEOUT_MS = 8_000
    }
}
