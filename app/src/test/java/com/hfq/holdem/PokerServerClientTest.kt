package com.hfq.holdem

import com.hfq.holdem.net.Protocol
import com.hfq.holdem.net.PokerClient
import com.hfq.holdem.net.PokerServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * 房主/客人 TCP 层的本地回环测试：join 分配座位、welcome/room 下行、
 * 客人上行 action，以及在真实手机上无法单机验证的「客人加入被房主看见」链路。
 */
class PokerServerClientTest {

    private class Harness {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        lateinit var server: PokerServer

        /** 服务端收到的客人消息：seat -> (type, json)。 */
        val fromClients = LinkedBlockingQueue<Pair<Int, JSONObject>>()
        /** 服务端看到的断开座位。 */
        val disconnects = LinkedBlockingQueue<Int>()
        var nextSeat = 1

        fun start() {
            server = PokerServer(scope, object : PokerServer.Callbacks {
                override fun onJoinRequested(
                    name: String,
                    avatar: String,
                    reply: (String) -> Unit,
                ): Int {
                    val seat = nextSeat++
                    val room = JSONObject().put(
                        "players",
                        JSONArray().put(Protocol.roomPlayer(0, "房主", "😎", true, false))
                            .put(Protocol.roomPlayer(seat, name, avatar, false, false)),
                    )
                    reply(Protocol.welcome(seat, room))
                    return seat
                }

                override fun onClientMessage(seat: Int, json: JSONObject) {
                    fromClients.add(seat to json)
                }

                override fun onClientDisconnected(seat: Int) {
                    disconnects.add(seat)
                }
            })
            server.start()
        }
    }

    private class Guest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        lateinit var client: PokerClient
        val messages = LinkedBlockingQueue<JSONObject>()
        val disconnected = LinkedBlockingQueue<String>()

        fun connect(name: String, avatar: String) {
            client = PokerClient(scope, object : PokerClient.Callbacks {
                override fun onMessage(json: JSONObject) {
                    messages.add(json)
                }

                override fun onDisconnected(reason: String) {
                    disconnected.add(reason)
                }
            })
            client.connect(java.net.InetAddress.getLoopbackAddress(), name, avatar)
        }
    }

    @Test
    fun `客人连接后发送join并被分配座位收到welcome`() {
        val harness = Harness()
        harness.start()
        Thread.sleep(300) // 等 ServerSocket 就绪

        val guest = Guest()
        guest.connect("小明", "🦊")

        // 客人应收到 welcome（携带分配的座位）
        val welcome = guest.messages.poll(5, TimeUnit.SECONDS)
        assertTrue("客人应收到 welcome，实际收到: $guest.messages", welcome != null)
        assertEquals(Protocol.TYPE_WELCOME, Protocol.typeOf(welcome!!))
        assertEquals(1, welcome.optInt("seat"))
        assertEquals("小明", welcome.optJSONObject("room")!!.optJSONArray("players")!!.getJSONObject(1).optString("name"))

        // 房主应收到客人的上行消息，且座位绑定正确
        guest.client.send(Protocol.action("raise", 120))
        val msg = harness.fromClients.poll(5, TimeUnit.SECONDS)
        assertTrue("房主应收到客人消息", msg != null)
        assertEquals(1, msg!!.first)
        assertEquals(Protocol.TYPE_ACTION, Protocol.typeOf(msg.second))
        assertEquals("raise", msg.second.optString("type"))
        assertEquals(120, msg.second.optInt("to"))

        guest.client.close()
        harness.server.closeAll()
        harness.scope.cancel()
        guest.scope.cancel()
    }

    @Test
    fun `两个客人依次加入获得不同座位`() {
        val harness = Harness()
        harness.start()
        Thread.sleep(300)

        val g1 = Guest()
        g1.connect("甲", "😀")
        val w1 = g1.messages.poll(5, TimeUnit.SECONDS)
        val g2 = Guest()
        g2.connect("乙", "😺")
        val w2 = g2.messages.poll(5, TimeUnit.SECONDS)

        assertTrue(w1 != null && w2 != null)
        assertTrue(w1!!.optInt("seat") != w2!!.optInt("seat"))

        g1.client.close()
        g2.client.close()
        harness.server.closeAll()
        harness.scope.cancel()
        g1.scope.cancel()
        g2.scope.cancel()
    }

    @Test
    fun `join 消息格式符合协议且一行一条`() {
        val raw = Protocol.join("测试昵称", "😎")
        assertTrue(raw.endsWith("\n"))
        assertEquals(1, raw.count { it == '\n' })
        val decoded = Protocol.decode(raw.trim())!!
        assertEquals(Protocol.TYPE_JOIN, Protocol.typeOf(decoded))
        assertEquals("测试昵称", decoded.optString("name"))
        assertEquals("😎", decoded.optString("avatar"))
    }

    @Test
    fun `心跳消息不会让客户端误判`() {
        // ping 解码后没有任何分支会处理它，也不该崩
        val decoded = Protocol.decode(Protocol.ping().trim())
        assertEquals(Protocol.TYPE_PING, Protocol.typeOf(decoded!!))
    }
}
