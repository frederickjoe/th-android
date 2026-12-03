package com.hfq.holdem

import com.hfq.holdem.engine.BotBrain
import com.hfq.holdem.engine.ChipDenominations
import com.hfq.holdem.engine.Difficulty
import com.hfq.holdem.engine.GameEngine
import com.hfq.holdem.engine.Phase
import com.hfq.holdem.engine.RoomConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineSimulationTest {

    @Test
    fun potChipsOnlyGrowWhileBetting() {
        val config = RoomConfig(
            playerCount = 6,
            startingChips = 1000,
            smallBlind = 10,
            bigBlind = 20,
            difficulty = Difficulty.NORMAL,
        )
        val engine = GameEngine(config, seed = 2024L)
        val brain = BotBrain(Difficulty.NORMAL, seed = 77L)
        var checkedSteps = 0
        repeat(6) {
            if (!engine.startHand()) return@repeat
            brain.onHandStarted(engine)
            assertEquals(
                "pot chips must match the pot after blinds",
                engine.pot,
                ChipDenominations.total(engine.potChips),
            )
            var previous = engine.potChips.toMap()
            var previousStack = engine.potChipStack.toList()
            var guard = 0
            while (engine.phase != Phase.HAND_OVER && guard++ < 3000) {
                when (engine.phase) {
                    Phase.ADVANCE -> engine.advanceStreet()
                    Phase.BETTING -> {
                        val seat = engine.toAct
                        val action = brain.decide(engine, seat)
                        brain.observeAction(engine, seat, action)
                        assertTrue("illegal action $action by seat $seat", engine.applyAction(seat, action))
                    }
                    Phase.HAND_OVER -> Unit
                }
                if (engine.phase == Phase.HAND_OVER) break
                assertEquals(
                    "pot chips must always equal the pot",
                    engine.pot,
                    ChipDenominations.total(engine.potChips),
                )
                engine.potChips.forEach { (value, count) ->
                    assertTrue(
                        "pot chips may only be added while betting: $value x$count " +
                            "was ${previous[value] ?: 0}",
                        count >= (previous[value] ?: 0),
                    )
                }
                val stack = engine.potChipStack
                assertEquals("pot chip stack must equal the pot", engine.pot, stack.sum())
                assertTrue(
                    "pot chip stack must only append, never reorder",
                    stack.size >= previousStack.size &&
                        stack.subList(0, previousStack.size) == previousStack,
                )
                previous = engine.potChips.toMap()
                previousStack = stack.toList()
                checkedSteps++
            }
        }
        assertTrue("expected some betting steps", checkedSteps > 20)
    }

    @Test
    fun botsPlayLegalHandsAndChipsAreConserved() {
        val config = RoomConfig(
            playerCount = 4,
            startingChips = 500,
            smallBlind = 5,
            bigBlind = 10,
            difficulty = Difficulty.EASY,
        )
        val engine = GameEngine(config, seed = 12345L)
        val brain = BotBrain(Difficulty.EASY, seed = 999L)
        val totalChips = engine.players.sumOf { it.chips }

        var handsPlayed = 0
        repeat(8) {
            if (!engine.startHand()) return@repeat
            handsPlayed++
            brain.onHandStarted(engine)
            var guard = 0
            while (engine.phase != Phase.HAND_OVER && guard++ < 3000) {
                when (engine.phase) {
                    Phase.ADVANCE -> engine.advanceStreet()
                    Phase.BETTING -> {
                        val seat = engine.toAct
                        assertTrue("no actor while betting", seat >= 0)
                        val action = brain.decide(engine, seat)
                        brain.observeAction(engine, seat, action)
                        val applied = engine.applyAction(seat, action)
                        assertTrue("illegal action $action by seat $seat", applied)
                    }
                    Phase.HAND_OVER -> Unit
                }
                if (engine.phase != Phase.HAND_OVER) {
                    assertEquals(
                        "chips + pot must be constant during the hand",
                        totalChips,
                        engine.players.sumOf { p -> p.chips } + engine.pot,
                    )
                }
                engine.players.forEach { p ->
                    assertTrue("chips cannot go negative", p.chips >= 0)
                    assertTrue("street bet cannot go negative", p.streetBet >= 0)
                    assertTrue("total committed cannot go negative", p.totalCommitted >= 0)
                }
            }
            assertTrue("hand did not finish", engine.phase == Phase.HAND_OVER)
            assertEquals(
                "chips must be conserved after settlement",
                totalChips,
                engine.players.sumOf { it.chips },
            )
            val winners = engine.players.filter { it.winAmount > 0 }
            assertTrue("someone won the pot", winners.isNotEmpty() || engine.pot == 0)
            engine.players.forEach { p ->
                if (p.winAmount > 0) {
                    assertTrue("folded player cannot win", !p.folded)
                }
            }
        }
        assertTrue("some hands should have been played", handsPlayed > 0)
        assertEquals("pot must be collected after settlement", 0, engine.pot)
    }

    @Test
    fun hardBotsPlayLegalHandsWithRangeModeling() {
        val config = RoomConfig(
            playerCount = 6,
            startingChips = 800,
            smallBlind = 5,
            bigBlind = 10,
            difficulty = Difficulty.HARD,
        )
        val engine = GameEngine(config, seed = 424242L)
        val brain = BotBrain(Difficulty.HARD, seed = 31337L)
        val totalChips = engine.players.sumOf { it.chips }

        repeat(8) {
            if (!engine.startHand()) return@repeat
            brain.onHandStarted(engine)
            var guard = 0
            while (engine.phase != Phase.HAND_OVER && guard++ < 4000) {
                when (engine.phase) {
                    Phase.ADVANCE -> engine.advanceStreet()
                    Phase.BETTING -> {
                        val seat = engine.toAct
                        assertTrue("no actor while betting", seat >= 0)
                        val action = brain.decide(engine, seat)
                        brain.observeAction(engine, seat, action)
                        assertTrue(
                            "illegal action $action by seat $seat",
                            engine.applyAction(seat, action),
                        )
                    }
                    else -> Unit
                }
                if (engine.phase != Phase.HAND_OVER) {
                    assertEquals(
                        "chips + pot must be constant during the hand",
                        totalChips,
                        engine.players.sumOf { p -> p.chips } + engine.pot,
                    )
                }
            }
            assertTrue("hand did not finish", engine.phase == Phase.HAND_OVER)
            assertEquals(
                "chips must be conserved after settlement",
                totalChips,
                engine.players.sumOf { it.chips },
            )
        }
    }

    @Test
    fun botsKeepPlayingWhenHumanIsBusted() {
        val config = RoomConfig(
            playerCount = 5,
            startingChips = 500,
            smallBlind = 5,
            bigBlind = 10,
            difficulty = Difficulty.NORMAL,
        )
        val engine = GameEngine(config, seed = 777L)
        engine.players[0].chips = 0
        val brain = BotBrain(Difficulty.NORMAL, seed = 888L)

        repeat(2) {
            assertTrue("spectating hand should start", engine.startHand())
            assertTrue("human should not be dealt in", !engine.players[0].inHand)
            assertTrue("human should have no hole cards", engine.players[0].hole.isEmpty())
            brain.onHandStarted(engine)

            var guard = 0
            while (engine.phase != Phase.HAND_OVER && guard++ < 4000) {
                when (engine.phase) {
                    Phase.ADVANCE -> engine.advanceStreet()
                    Phase.BETTING -> {
                        val seat = engine.toAct
                        assertTrue("only bots should act while spectating", seat > 0)
                        val action = brain.decide(engine, seat)
                        brain.observeAction(engine, seat, action)
                        assertTrue(
                            "illegal action $action by seat $seat",
                            engine.applyAction(seat, action),
                        )
                    }
                    else -> Unit
                }
            }
            assertEquals("spectating hand must finish", Phase.HAND_OVER, engine.phase)
        }
    }

    @Test
    fun showdownLogsRevealedCardsAndAllResults() {
        val config = RoomConfig(
            playerCount = 4,
            startingChips = 500,
            smallBlind = 5,
            bigBlind = 10,
            difficulty = Difficulty.EASY,
        )
        val engine = GameEngine(config, seed = 777L)
        val brain = BotBrain(Difficulty.EASY, seed = 31337L)
        var checked = false

        repeat(20) {
            if (checked || !engine.startHand()) return@repeat
            brain.onHandStarted(engine)
            var guard = 0
            while (engine.phase != Phase.HAND_OVER && guard++ < 3000) {
                when (engine.phase) {
                    Phase.ADVANCE -> engine.advanceStreet()
                    Phase.BETTING -> {
                        val seat = engine.toAct
                        assertTrue("no actor while betting", seat >= 0)
                        val action = brain.decide(engine, seat)
                        brain.observeAction(engine, seat, action)
                        assertTrue(engine.applyAction(seat, action))
                    }
                    else -> Unit
                }
            }
            if (!engine.showdownReveal) return@repeat

            val log = engine.log.joinToString("\n")
            val revealed = engine.players.filter { it.handName != null }
            assertTrue("showdown must reveal at least one hand", revealed.isNotEmpty())
            revealed.forEach { p ->
                assertTrue(
                    "missing reveal line for ${p.name}",
                    log.contains("${p.avatar} ${p.name} 摊牌 底牌"),
                )
            }
            engine.resultLines.forEach { line ->
                assertTrue("missing result line: $line", log.contains(line))
            }
            checked = true
        }
        assertTrue("no showdown occurred", checked)
        assertEquals("showdown pot must be collected", 0, engine.pot)
        assertEquals(
            "pot chip composition must match all winners",
            engine.players.sumOf { it.winAmount },
            ChipDenominations.total(engine.potChips),
        )
    }
}
