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

    fun connect(address: InetAddress) {
        scope.launch(Dispatchers.IO) {
            try {
                val sock = Socket(address, WifiDirectController.GAME_PORT)
                socket = sock
                val w = BufferedWriter(OutputStreamWriter(sock.getOutputStream(), Charsets.UTF_8))
                writer = w
                val reader = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.UTF_8))
                while (true) {
                    val line = reader.readLine() ?: break
                    val msg = Protocol.decode(line) ?: continue
                    callbacks.onMessage(msg)
                }
                if (!closed.get()) callbacks.onDisconnected("与房主的连接已断开")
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
}
