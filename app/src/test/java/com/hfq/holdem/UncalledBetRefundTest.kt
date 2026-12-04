package com.hfq.holdem

import com.hfq.holdem.engine.Action
import com.hfq.holdem.engine.ChipDenominations
import com.hfq.holdem.engine.Difficulty
import com.hfq.holdem.engine.GameEngine
import com.hfq.holdem.engine.Phase
import com.hfq.holdem.engine.RoomConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 超额下注未跟注部分的退回（uncalled bet refund）语义：
 * 退回的钱是玩家自己的本金，绝不能算进 winAmount / winners。
 */
class UncalledBetRefundTest {

    private fun config() = RoomConfig(
        playerCount = 6,
        startingChips = 1000,
        smallBlind = 10,
        bigBlind = 20,
        difficulty = Difficulty.EASY,
    )

    /** 翻前所有人跟注到底，让全场投入一致（各 20）。 */
    private fun callPreflop(engine: GameEngine) {
        var guard = 0
        while (engine.phase == Phase.BETTING && guard++ < 200) {
            assertTrue(engine.applyAction(engine.toAct, Action.Call))
        }
    }

    /** 一条翻后公共街上所有人过牌。 */
    private fun checkStreet(engine: GameEngine) {
        var guard = 0
        while (engine.phase == Phase.BETTING && guard++ < 200) {
            assertTrue(engine.applyAction(engine.toAct, Action.Check))
        }
    }

    /**
     * 场景一：河牌下注 500，其他人全部弃牌。
     * 下注者本手共投入 520（翻前 20 + 河牌 500），其中 500 没人跟、应退回；
     * 真正赢下的只有底池 6×20 = 120。winAmount 必须是 120 而不是 620。
     */
    @Test
    fun foldWin_winAmountExcludesUncalledExcess() {
        val engine = GameEngine(config(), seed = 42L)
        assertTrue(engine.startHand())
        callPreflop(engine)
        engine.advanceStreet() // 翻牌
        checkStreet(engine)
        engine.advanceStreet() // 转牌
        checkStreet(engine)
        engine.advanceStreet() // 河牌
        assertEquals(Phase.BETTING, engine.phase)

        val bettor = engine.toAct
        assertTrue(engine.applyAction(bettor, Action.Raise(500)))
        var guard = 0
        while (engine.phase == Phase.BETTING && guard++ < 200) {
            assertTrue(engine.applyAction(engine.toAct, Action.Fold))
        }
        assertEquals(Phase.HAND_OVER, engine.phase)

        val winner = engine.players[bettor]
        // 退回的 500 不算赢：只有 120 进 winAmount / winners。
        assertEquals(120, winner.winAmount)
        assertEquals(mapOf(bettor to 120), engine.winners.toMap())
        // 筹码守恒：1000 - 520 投入 + 500 退回 + 120 赢得 = 1100。
        assertEquals(1100, winner.chips)
        engine.players.filter { it.seat != bettor }.forEach {
            assertEquals("弃牌者只损失翻前跟注", 980, it.chips)
        }
        assertEquals(6000, engine.players.sumOf { it.chips })
        // 底池里实际收到的筹码也只有 120，飞行动画不会把退回部分再飞一遍。
        assertEquals(120, ChipDenominations.total(engine.potChips))
    }

    /**
     * 场景二：超额下注遇到短码全下跟注，其余人弃牌，跑马到摊牌。
     * 下注者投入 520，短码只跟到 200，摊牌时退回 320。
     * 若下注者输了牌，他绝不能因为这笔退回出现在 winners 里。
     */
    @Test
    fun showdown_refundIsNotCountedAsWin() {
        val shortSeat = 2
        // 找一个「翻牌首个行动者不是短码位」的种子，保证超额下注者是满码。
        var engine: GameEngine? = null
        var bettor = -1
        for (seed in 1L..80L) {
            val e = GameEngine(config(), seed = seed)
            e.players[shortSeat].chips = 200
            if (!e.startHand()) continue
            callPreflop(e)
            e.advanceStreet() // 翻牌
            val first = e.toAct
            if (first >= 0 && first != shortSeat) {
                engine = e
                bettor = first
                break
            }
        }
        val e = checkNotNull(engine) { "no suitable seed found" }

        // 超额下注 500：短码全下跟到 200，其他人弃牌。
        assertTrue(e.applyAction(bettor, Action.Raise(500)))
        var guard = 0
        while (e.phase == Phase.BETTING && guard++ < 200) {
            val seat = e.toAct
            val action = if (seat == shortSeat) Action.Call else Action.Fold
            assertTrue(e.applyAction(seat, action))
        }
        assertEquals(Phase.ADVANCE, e.phase)
        while (e.phase != Phase.HAND_OVER) {
            e.advanceStreet()
        }
        assertEquals(Phase.HAND_OVER, e.phase)

        val bettorP = e.players[bettor]
        val short = e.players[shortSeat]
        // 摊牌前已退回超注部分：下注者只保留与短码等额的 200。
        assertEquals(200, bettorP.totalCommitted)
        assertEquals(200, short.totalCommitted)

        // 可争夺的底池 = 两人各 200 + 其余四人各 20 = 480；退回的 320 不在其中。
        val totalWon = e.players.sumOf { it.winAmount }
        assertEquals(480, totalWon)
        assertEquals(480, ChipDenominations.total(e.potChips))
        assertEquals(e.winners.values.sum(), totalWon)

        // 每个赢家的 winAmount 都等于他名字下实际赢得的金额；输家必须是 0。
        e.players.forEach { p ->
            if (p.winAmount > 0) {
                assertTrue("赢家必须在 winners 表里", e.winners[p.seat] == p.winAmount)
                assertFalse("赢家不可能已弃牌", p.folded)
            } else {
                assertFalse("输家不能出现在 winners 表里", e.winners.containsKey(p.seat))
            }
        }
        // 下注者筹码 = 1000 - 520 投入 + 320 退回 + 赢得部分；退回绝不混进赢得部分。
        assertEquals(800 + bettorP.winAmount, bettorP.chips)
        // 短码全下没有退回：筹码 = 200 - 200 投入 + 赢得部分。
        assertEquals(short.winAmount, short.chips)
        // 筹码守恒：5×1000 + 200。
        assertEquals(5200, e.players.sumOf { it.chips })
    }

    /**
     * 场景三：退回未跟注部分时不得整堆重排底池筹码。
     * 翻前 6 人各投入 20（小盲是两枚 10，其余是五枚 20），河牌下注 500 无人跟、全弃。
     * 退回的 500 正好是账本里那枚 500 筹码：底池剩下的必须还是原来积累的
     * {10×2, 20×5}，而不是把 120 重新贪心拆分出的 {20×6}。
     */
    @Test
    fun foldWin_potLedgerKeepsAccumulatedChips() {
        val engine = GameEngine(config(), seed = 42L)
        assertTrue(engine.startHand())
        callPreflop(engine)
        engine.advanceStreet() // 翻牌
        checkStreet(engine)
        engine.advanceStreet() // 转牌
        checkStreet(engine)
        engine.advanceStreet() // 河牌

        val bettor = engine.toAct
        assertTrue(engine.applyAction(bettor, Action.Raise(500)))
        var guard = 0
        while (engine.phase == Phase.BETTING && guard++ < 200) {
            assertTrue(engine.applyAction(engine.toAct, Action.Fold))
        }
        assertEquals(Phase.HAND_OVER, engine.phase)

        // 桌面上看着积累起来的那堆筹码原样保留，赢钱动画飞的就是它。
        assertEquals(mapOf(10 to 2, 20 to 5), engine.potChips)
        assertEquals(120, ChipDenominations.total(engine.potChips))
        assertEquals(7, engine.potChipStack.size)
    }
}
