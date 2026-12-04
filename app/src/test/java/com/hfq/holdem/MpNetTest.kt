package com.hfq.holdem

import com.hfq.holdem.engine.Action
import com.hfq.holdem.engine.Difficulty
import com.hfq.holdem.engine.GameEngine
import com.hfq.holdem.engine.Phase
import com.hfq.holdem.engine.RoomConfig
import com.hfq.holdem.net.EngineRedactor
import com.hfq.holdem.net.MpSeats
import com.hfq.holdem.net.Protocol
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * WiFi Direct 联机的纯逻辑层测试：协议编解码、快照脱敏、座位旋转。
 */
class MpNetTest {

    // ---------- Protocol ----------

    @Test
    fun `协议消息编解码往返`() {
        val cases = listOf(
            Protocol.join("小明", "😎"),
            Protocol.action("raise", 240),
            Protocol.action("fold"),
            Protocol.nextHand(),
            Protocol.poke(3),
            Protocol.chat("打得好啊"),
            Protocol.welcome(2, JSONObject().put("players", "[]")),
            Protocol.room(org.json.JSONArray().put(1)),
            Protocol.state("{\"seed\":1}"),
            Protocol.speech(1, "小明", "😎", "你好", true, 2),
            Protocol.over("房主赢光了"),
            Protocol.kick("房主已解散牌局"),
        )
        for (raw in cases) {
            // 一行一条：内部不能有裸换行，结尾恰好一个 \n
            assertTrue("消息必须以单个 \\n 结尾: $raw", raw.endsWith("\n"))
            assertEquals("消息内部不能有换行: $raw", 1, raw.count { it == '\n' })
            val decoded = Protocol.decode(raw.trim())
            assertEquals(raw.trim(), decoded.toString())
        }
    }

    @Test
    fun `decode 拒绝非法消息`() {
        assertNull(Protocol.decode("not json"))
        assertNull(Protocol.decode("{\"no_type\":1}"))
        assertNull(Protocol.decode(""))
    }

    @Test
    fun `消息内容含换行时不会破坏一行一分帧`() {
        val raw = Protocol.chat("第一行\n第二行")
        // JSON 会把内容里的换行转义，线上只剩结尾一个真正的换行，分帧安全。
        assertTrue(raw.endsWith("\n"))
        assertEquals(1, raw.count { it == '\n' })
        assertEquals("第一行\n第二行", Protocol.decode(raw.trim())!!.optString("text"))
    }

    @Test
    fun `typeOf 提取消息类型`() {
        assertEquals(Protocol.TYPE_JOIN, Protocol.typeOf(Protocol.decode(Protocol.join("a", "b"))!!))
        assertEquals(Protocol.TYPE_STATE, Protocol.typeOf(Protocol.decode(Protocol.state("{}"))!!))
    }

    // ---------- EngineRedactor ----------

    private fun redactedEngine(viewerSeat: Int): Pair<GameEngine, String> {
        val engine = GameEngine(
            RoomConfig(
                playerCount = 4,
                startingChips = 1000,
                smallBlind = 10,
                bigBlind = 20,
                difficulty = Difficulty.EASY,
            ),
        )
        assertTrue(engine.startHand())
        // 打到翻牌为止：有公共牌和玩家动作，且尚未摊牌
        var guard = 0
        while (engine.phase == Phase.BETTING && engine.board.isEmpty() && guard++ < 200) {
            engine.applyAction(engine.toAct, Action.Call)
        }
        val json = EngineRedactor.forViewer(engine, viewerSeat)
        return engine to json
    }

    @Test
    fun `脱敏快照不包含牌堆`() {
        val (_, json) = redactedEngine(viewerSeat = 1)
        val obj = JSONObject(json)
        assertFalse(obj.has("deck"))
        assertFalse(obj.has("deckIndex"))
    }

    @Test
    fun `脱敏快照只保留收件人的 isHuman 标记`() {
        val (_, json) = redactedEngine(viewerSeat = 2)
        val players = JSONObject(json).getJSONArray("players")
        for (i in 0 until players.length()) {
            val p = players.getJSONObject(i)
            assertEquals(p.optInt("seat") == 2, p.optBoolean("isHuman"))
        }
    }

    @Test
    fun `非摊牌时其他玩家的底牌被哨兵牌背替代而自己的保留`() {
        val engine = GameEngine(
            RoomConfig(playerCount = 3, bigBlind = 20, difficulty = Difficulty.EASY),
        )
        assertTrue(engine.startHand())
        var guard = 0
        while (engine.phase == Phase.BETTING && engine.board.isEmpty() && guard++ < 200) {
            engine.applyAction(engine.toAct, Action.Call)
        }
        val redacted = JSONObject(EngineRedactor.forViewer(engine, 1))
        val players = redacted.getJSONArray("players")
        for (i in 0 until players.length()) {
            val p = players.getJSONObject(i)
            if (p.optInt("seat") != 1) {
                // 非本人：底牌只能是 -1 哨兵（画牌背用），绝不能出现真实牌值（>=0）。
                val hole = p.optJSONArray("hole") ?: org.json.JSONArray()
                for (j in 0 until hole.length()) {
                    assertTrue("他人底牌应被哨兵替代", hole.optInt(j) < 0)
                }
            }
        }
        // 自己的底牌保留真牌
        val me = (0 until players.length())
            .map { players.getJSONObject(it) }
            .first { it.optInt("seat") == 1 }
        val mine = me.optJSONArray("hole") ?: org.json.JSONArray()
        assertEquals(2, mine.length())
        assertTrue(mine.optInt(0) >= 0 && mine.optInt(1) >= 0)
    }

    @Test
    fun `脱敏快照剔除带底牌的日志行`() {
        val engine = GameEngine(
            RoomConfig(playerCount = 3, bigBlind = 20, difficulty = Difficulty.EASY),
        )
        assertTrue(engine.startHand())
        val rawLog = engine.log.count { it.contains(" 底牌 ") }
        val redacted = JSONObject(EngineRedactor.forViewer(engine, 1))
        val log = redacted.optJSONArray("log") ?: org.json.JSONArray()
        for (i in 0 until log.length()) {
            assertFalse(log.optString(i).contains(" 底牌 "))
        }
        // 引擎日志里确实有带底牌的行（本手开始的底牌日志），剔除才有意义
        assertTrue("引擎日志应包含底牌行", rawLog > 0)
    }

    @Test
    fun `脱敏快照可以还原为引擎并保留公共信息`() {
        val (engine, json) = redactedEngine(viewerSeat = 1)
        val mirror = GameEngine(engine.config)
        mirror.restoreFrom(JSONObject(json))
        assertEquals(engine.phase, mirror.phase)
        assertEquals(engine.board.toList(), mirror.board.toList())
        assertEquals(engine.pot, mirror.pot)
        assertEquals(engine.players.map { it.name }, mirror.players.map { it.name })
        assertEquals(engine.players.map { it.chips }, mirror.players.map { it.chips })
        assertEquals(engine.dealerSeat, mirror.dealerSeat)
    }

    // ---------- 客人端筹码建模 ----------

    @Test
    fun `脱敏快照保留底池筹码与每位玩家的投入赢额`() {
        val config = RoomConfig(
            playerCount = 4,
            startingChips = 1000,
            smallBlind = 10,
            bigBlind = 20,
            difficulty = Difficulty.EASY,
        )
        val engine = GameEngine(config)
        assertTrue(engine.startHand())
        var guard = 0
        while (engine.phase != Phase.HAND_OVER && guard++ < 2000) {
            when (engine.phase) {
                Phase.BETTING -> engine.applyAction(engine.toAct, Action.Call)
                Phase.ADVANCE -> engine.advanceStreet()
                else -> break
            }
        }
        assertEquals("应打到摊牌结算", Phase.HAND_OVER, engine.phase)

        // 每个客人拿到的快照都要能还原出同样的底池筹码、投入和赢额，
        // 客人端筹码动画完全依赖这些字段。
        for (viewer in 0 until config.playerCount) {
            val mirror = GameEngine(config)
            mirror.restoreFrom(JSONObject(EngineRedactor.forViewer(engine, viewer)))
            assertEquals(engine.potChipStack, mirror.potChipStack)
            assertEquals(engine.potChips, mirror.potChips)
            for (i in 0 until config.playerCount) {
                assertEquals(engine.players[i].totalCommitted, mirror.players[i].totalCommitted)
                assertEquals(engine.players[i].winAmount, mirror.players[i].winAmount)
                assertEquals(engine.players[i].chips, mirror.players[i].chips)
            }
            assertTrue("结算快照里应至少有一个赢家", mirror.players.any { it.winAmount > 0 })
        }
    }

    // ---------- MpSeats ----------

    @Test
    fun `座位旋转把自己转到 0 号位`() {
        // 6 人桌，我在 4 号位：4→0，5→1，0→2，1→3，2→4，3→5
        assertEquals(0, MpSeats.toLocal(4, myAbsoluteSeat = 4, playerCount = 6))
        assertEquals(1, MpSeats.toLocal(5, 4, 6))
        assertEquals(2, MpSeats.toLocal(0, 4, 6))
        assertEquals(5, MpSeats.toLocal(3, 4, 6))
    }

    @Test
    fun `座位旋转是双射且往返一致`() {
        for (n in 2..9) {
            for (me in 0 until n) {
                val seen = mutableSetOf<Int>()
                for (abs in 0 until n) {
                    val local = MpSeats.toLocal(abs, me, n)
                    assertTrue(local in 0 until n)
                    seen.add(local)
                    assertEquals(abs, MpSeats.toAbsolute(local, me, n))
                }
                assertEquals("旋转结果应是 0..n-1 的排列", (0 until n).toSet(), seen)
            }
        }
    }

    @Test
    fun `底池座位 -1 不参与旋转`() {
        assertEquals(-1, MpSeats.toLocal(-1, 3, 6))
        assertEquals(-1, MpSeats.toAbsolute(-1, 3, 6))
    }

    @Test
    fun `房主视角旋转是恒等`() {
        for (abs in 0 until 6) {
            assertEquals(abs, MpSeats.toLocal(abs, 0, 6))
            assertEquals(abs, MpSeats.toAbsolute(abs, 0, 6))
        }
    }

    // ---------- 快照广播的一致性 ----------

    @Test
    fun `不同收件人拿到的快照彼此不同且不含他人底牌`() {
        val engine = GameEngine(
            RoomConfig(playerCount = 4, bigBlind = 20, difficulty = Difficulty.EASY),
        )
        assertTrue(engine.startHand())
        var guard = 0
        while (engine.phase == Phase.BETTING && engine.board.isEmpty() && guard++ < 200) {
            engine.applyAction(engine.toAct, Action.Call)
        }
        val forGuest1 = EngineRedactor.forViewer(engine, 1)
        val forGuest2 = EngineRedactor.forViewer(engine, 2)
        assertNotEquals(forGuest1, forGuest2)

        // 每份快照里只有对应收件人有真实底牌（未摊牌；他人位置是 -1 哨兵牌背）
        listOf(forGuest1 to 1, forGuest2 to 2).forEach { (json, seat) ->
            val players = JSONObject(json).getJSONArray("players")
            val withRealHole = (0 until players.length()).count { i ->
                val hole = players.getJSONObject(i).optJSONArray("hole") ?: org.json.JSONArray()
                (0 until hole.length()).any { hole.optInt(it) >= 0 }
            }
            assertEquals("只有收件人 $seat 自己带真底牌", 1, withRealHole)
        }
    }
}
