package com.hfq.holdem.net

import android.util.Log
import com.hfq.holdem.R
import com.hfq.holdem.i18n.tr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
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

    /** 待发送消息队列：socket 写入只能在后台线程做（主线程写会抛 NetworkOnMainThreadException）。 */
    private val outgoing = Channel<String>(Channel.UNLIMITED)

    fun connect(address: InetAddress, name: String, avatar: String) {
        scope.launch(Dispatchers.IO) {
            try {
                val sock = Socket()
                sock.soTimeout = READ_TIMEOUT_MS
                sock.connect(java.net.InetSocketAddress(address, WifiDirectController.GAME_PORT), CONNECT_TIMEOUT_MS)
                socket = sock
                val w = BufferedWriter(OutputStreamWriter(sock.getOutputStream(), Charsets.UTF_8))
                writer = w
                startWriterLoop()
                // 第一条消息必须是 join，否则服务端会在超时后掐线。
                if (!send(Protocol.join(name, avatar))) return@launch
                val reader = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.UTF_8))
                while (true) {
                    val line = reader.readLine() ?: break
                    val msg = Protocol.decode(line) ?: continue
                    callbacks.onMessage(msg)
                }
                if (!closed.get()) callbacks.onDisconnected(tr(R.string.net_disconnected))
            } catch (t: java.net.SocketTimeoutException) {
                if (!closed.get()) callbacks.onDisconnected(tr(R.string.net_heartbeat_timeout))
            } catch (t: Throwable) {
                if (!closed.get()) callbacks.onDisconnected(
                    tr(R.string.net_connect_host_failed, t.message ?: tr(R.string.net_network_error)),
                )
            }
        }
    }

    /**
     * 排队发送（任意线程可调用，按入队顺序写出）。
     * 返回 false 仅表示连接已关闭；写入失败由读循环统一走 onDisconnected 清理。
     */
    fun send(message: String): Boolean {
        if (closed.get()) return false
        return outgoing.trySend(message).isSuccess
    }

    /** 单写协程：按序消费队列，写失败即退出（读循环会随后发现断连）。 */
    private fun startWriterLoop() {
        scope.launch(Dispatchers.IO) {
            for (msg in outgoing) {
                val w = writer ?: break
                val ok = runCatching {
                    synchronized(w) {
                        w.write(msg)
                        w.flush()
                    }
                }.isSuccess
                if (!ok) {
                    Log.w("HoldemMp", "client write failed, dropping connection")
                    break
                }
            }
        }
    }

    fun close() {
        closed.set(true)
        outgoing.close()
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
