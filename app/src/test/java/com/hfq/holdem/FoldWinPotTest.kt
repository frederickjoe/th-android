package com.hfq.holdem

import com.hfq.holdem.engine.Action
import com.hfq.holdem.engine.ChipDenominations
import com.hfq.holdem.engine.Difficulty
import com.hfq.holdem.engine.GameEngine
import com.hfq.holdem.engine.Phase
import com.hfq.holdem.engine.RoomConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 弃牌结束时「赢得底池」必须和界面显示的底池一致。
 * 真机反馈：3 人桌大小盲 10/20，两人弃牌后大盲显示只赢 20，而底池明明有 30
 * （大盲自己投入的 20 被当成「未跟注」退回，界面却只显示剩下的 20）。
 */
class FoldWinPotTest {

    private fun config(playerCount: Int = 3) = RoomConfig(
        playerCount = playerCount,
        startingChips = 1000,
        smallBlind = 10,
        bigBlind = 20,
        difficulty = Difficulty.EASY,
    )

    /** 依次弃牌直到只剩一个人（弃到大盲就结束，大盲不需要行动）。 */
    private fun foldDown(engine: GameEngine) {
        var guard = 0
        while (engine.phase == Phase.BETTING && guard++ < 20) {
            assertTrue(engine.applyAction(engine.toAct, Action.Fold))
        }
        assertEquals(Phase.HAND_OVER, engine.phase)
    }

    @Test
    fun walk_winnerCollectsWholeDisplayedPot() {
        val engine = GameEngine(config(), seed = 20261219L)
        assertTrue(engine.startHand())
        // 3 人桌：庄家 0，小盲 1，大盲 2；庄家和小盲弃牌，大盲赢。
        assertEquals(0, engine.dealerSeat)
        val bb = engine.players[2]
        foldDown(engine)

        // 底池 30（小盲 10 + 大盲 20），赢家就赢 30，而不是退回 10 后只显示 20。
        assertEquals(30, bb.winAmount)
        assertEquals(mapOf(2 to 30), engine.winners.toMap())
        assertEquals(30, ChipDenominations.total(engine.potChips))
        // 大盲净赚小盲的 10：1000 - 20 + 30 = 1010。
        assertEquals(1010, bb.chips)
        assertEquals(990, engine.players[1].chips)
        assertEquals(1000, engine.players[0].chips)
        assertEquals(3000, engine.players.sumOf { it.chips })
        assertTrue("结算文案应显示整池 30：${engine.message}", engine.message.contains("30"))
    }

    @Test
    fun shortBigBlindWalk_refundsOnlyWhatWinnerCannotCover() {
        val engine = GameEngine(config(), seed = 20261219L)
        // 大盲只有 5 筹码：盲注入池即全下，小盲 10 里只有 5 能被赢走。
        engine.players[2].chips = 5
        assertTrue(engine.startHand())
        val bb = engine.players[2]
        assertTrue(bb.allIn)
        foldDown(engine)

        // 赢家最多只能赢到自己投入的 5：底池 5 + 5 = 10，小盲多出的 5 退回。
        assertEquals(10, bb.winAmount)
        assertEquals(10, ChipDenominations.total(engine.potChips))
        assertEquals(10, bb.chips)
        assertEquals(995, engine.players[1].chips)
        assertEquals(1000, engine.players[0].chips)
        assertEquals(2005, engine.players.sumOf { it.chips })
    }

    @Test
    fun sixHandedWalk_potStaysThirty() {
        val engine = GameEngine(config(playerCount = 6), seed = 20261219L)
        assertTrue(engine.startHand())
        foldDown(engine)
        val winner = engine.players.first { it.winAmount > 0 }
        assertEquals(30, winner.winAmount)
        assertEquals(30, ChipDenominations.total(engine.potChips))
    }
}
