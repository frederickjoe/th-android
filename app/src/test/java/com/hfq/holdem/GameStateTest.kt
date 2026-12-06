package com.hfq.holdem

import com.hfq.holdem.engine.Action
import com.hfq.holdem.engine.GameEngine
import com.hfq.holdem.engine.Phase
import com.hfq.holdem.engine.RoomConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GameStateTest {

    private fun newEngine() = GameEngine(
        RoomConfig(
            playerCount = 4,
            startingChips = 1000,
            smallBlind = 10,
            bigBlind = 20,
            // 固定昵称，避免默认随机名字让「底牌日志只属于真人」的断言变得不稳定。
            playerName = "你",
        ),
    )

    @Test
    fun snapshot_restoresTableState() {
        val engine = newEngine()
        engine.startHand()
        var guard = 0
        while (engine.phase == Phase.BETTING && engine.toAct >= 0 && guard < 3) {
            engine.applyAction(engine.toAct, Action.Call)
            guard++
        }

        val restored = newEngine()
        restored.restoreFrom(engine.toJson())

        assertEquals(engine.handNumber, restored.handNumber)
        assertEquals(engine.dealerSeat, restored.dealerSeat)
        assertEquals(engine.street, restored.street)
        assertEquals(engine.phase, restored.phase)
        assertEquals(engine.toAct, restored.toAct)
        assertEquals(engine.currentBet, restored.currentBet)
        assertEquals(engine.minRaise, restored.minRaise)
        assertEquals(engine.pot, restored.pot)
        assertEquals(engine.potChips, restored.potChips)
        assertEquals(engine.potChipStack, restored.potChipStack)
        assertEquals(engine.board, restored.board)
        assertEquals(engine.log, restored.log)
        assertEquals(engine.resultLines, restored.resultLines)
        assertEquals(engine.players.size, restored.players.size)
        engine.players.forEachIndexed { index, p ->
            val r = restored.players[index]
            assertEquals(p.name, r.name)
            assertEquals(p.chips, r.chips)
            assertEquals(p.hole.toList(), r.hole.toList())
            assertEquals(p.inHand, r.inHand)
            assertEquals(p.folded, r.folded)
            assertEquals(p.streetBet, r.streetBet)
            assertEquals(p.totalCommitted, r.totalCommitted)
            assertEquals(p.lastAction, r.lastAction)
        }
    }

    @Test
    fun restoredEngine_canContinuePlaying() {
        val engine = newEngine()
        engine.startHand()
        val before = engine.toJson().toString()

        val restored = newEngine()
        restored.restoreFrom(engine.toJson())

        val seat = restored.toAct
        assertTrue(restored.canAct(seat))
        assertTrue(restored.applyAction(seat, Action.Call))
        assertNotEquals(before, restored.toJson().toString())
    }

    @Test
    fun snapshot_restoresDeckAndSeed() {
        val config = RoomConfig(
            playerCount = 4,
            startingChips = 1000,
            smallBlind = 10,
            bigBlind = 20,
        )
        val engine = GameEngine(config, seed = 20261123L)
        engine.startHand()
        engine.applyAction(engine.toAct, Action.Call)

        val restored = GameEngine(config, seed = 99L)
        restored.restoreFrom(engine.toJson())

        assertEquals(20261123L, restored.gameSeed)
        assertEquals(
            engine.toJson().getJSONArray("deck").toString(),
            restored.toJson().getJSONArray("deck").toString(),
        )
        assertEquals(engine.toJson().getInt("deckIndex"), restored.toJson().getInt("deckIndex"))
        assertEquals(engine.toJson().getInt("handNumber"), restored.handNumber)
    }

    @Test
    fun sameSeed_producesSameDealsForEveryHand() {
        val config = RoomConfig(
            playerCount = 2,
            startingChips = 1000,
            smallBlind = 10,
            bigBlind = 20,
        )
        val seed = 777888L
        val a = GameEngine(config, seed = seed)
        val b = GameEngine(config, seed = seed)
        a.startHand()
        b.startHand()
        assertEquals(
            a.toJson().getJSONArray("deck").toString(),
            b.toJson().getJSONArray("deck").toString(),
        )
        a.applyAction(a.toAct, Action.Fold)
        b.applyAction(b.toAct, Action.Fold)
        a.startHand()
        b.startHand()
        assertEquals(
            a.toJson().getJSONArray("deck").toString(),
            b.toJson().getJSONArray("deck").toString(),
        )
        assertEquals(
            a.players.map { it.hole.toList() },
            b.players.map { it.hole.toList() },
        )
    }

    @Test
    fun timeMachineRestore_keepsFutureDealsUnchanged() {
        val config = RoomConfig(
            playerCount = 2,
            startingChips = 1000,
            smallBlind = 10,
            bigBlind = 20,
        )
        val original = GameEngine(config, seed = 424242L)
        original.startHand()
        val rewindPoint = original.toJson()
        original.applyAction(original.toAct, Action.Fold)
        original.startHand()
        val expectedDeck = original.toJson().getJSONArray("deck").toString()
        val expectedHoles = original.players.map { it.hole.toList() }

        // 时光机：用另一个引擎恢复到回退点，再正常打到下一手。
        val rewound = GameEngine(config, seed = 1L)
        rewound.restoreFrom(rewindPoint)
        rewound.applyAction(rewound.toAct, Action.Fold)
        rewound.startHand()

        assertEquals(expectedDeck, rewound.toJson().getJSONArray("deck").toString())
        assertEquals(expectedHoles, rewound.players.map { it.hole.toList() })
    }

    @Test
    fun logContainsDealingInformation() {
        val engine = newEngine()
        engine.startHand()
        assertTrue(engine.log.any { it.startsWith("第 1 手开始") })
        val holeLine = engine.log.firstOrNull { it.contains(" 底牌 ") }
        assertTrue(holeLine != null && holeLine.startsWith("你 "))
        // 只有真人的底牌会进入日志，不泄露机器人底牌。
        assertEquals(1, engine.log.count { it.contains(" 底牌 ") })

        var guard = 0
        while (engine.phase == Phase.BETTING && engine.toAct >= 0 && guard < 12) {
            engine.applyAction(engine.toAct, Action.Call)
            guard++
        }
        engine.advanceStreet()
        val flopLine = engine.log.firstOrNull { it.startsWith("翻牌：") }
        val expected = "翻牌：" + engine.board.takeLast(3).joinToString(" ") {
            com.hfq.holdem.engine.CardUtil.label(it)
        }
        assertEquals(expected, flopLine)
        assertTrue(engine.board.size == 3)
    }

    @Test
    fun snapshot_restoresFinishedHand() {
        val engine = GameEngine(
            RoomConfig(
                playerCount = 2,
                startingChips = 1000,
                smallBlind = 10,
                bigBlind = 20,
            ),
        )
        engine.startHand()
        engine.applyAction(engine.toAct, Action.Fold)
        assertEquals(Phase.HAND_OVER, engine.phase)

        val restored = GameEngine(
            RoomConfig(
                playerCount = 2,
                startingChips = 1000,
                smallBlind = 10,
                bigBlind = 20,
            ),
        )
        restored.restoreFrom(engine.toJson())

        assertEquals(engine.phase, restored.phase)
        assertEquals(engine.resultLines, restored.resultLines)
        assertEquals(engine.message, restored.message)
        assertEquals(
            engine.players.map { it.winAmount },
            restored.players.map { it.winAmount },
        )
        assertEquals(
            engine.players.map { it.chips },
            restored.players.map { it.chips },
        )
    }
}
