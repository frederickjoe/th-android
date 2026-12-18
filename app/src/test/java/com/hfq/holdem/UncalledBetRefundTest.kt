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
 * 结算金额语义：
 * - 摊牌时，没人跟的超额下注在结算前退回；退回的是玩家自己的本金，绝不能算进 winAmount / winners。
 * - 弃牌结束时，赢家收走桌面上整堆底池（自己投入的部分也计入「赢得底池」），
 *   与界面显示的底池金额一致；只有赢家短码全下时才退回他吃不到的超额部分。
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
     * 弃牌结束的赢家收走桌面上整堆底池（6 人各投入 20 + 河牌 500 = 620），
     * 与界面显示的底池金额一致；自己投入的部分不算额外盈利，净筹码仍是 +100。
     */
    @Test
    fun foldWin_winnerCollectsWholeDisplayedPot() {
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
        // 赢家收走整池：底池显示 620，winAmount 就是 620。
        assertEquals(620, winner.winAmount)
        assertEquals(mapOf(bettor to 620), engine.winners.toMap())
        // 筹码守恒：1000 - 520 投入 + 620 赢得 = 1100。
        assertEquals(1100, winner.chips)
        engine.players.filter { it.seat != bettor }.forEach {
            assertEquals("弃牌者只损失翻前跟注", 980, it.chips)
        }
        assertEquals(6000, engine.players.sumOf { it.chips })
        // 底池账本保留整池，飞行动画把桌面上这堆筹码整体飞给赢家。
        assertEquals(620, ChipDenominations.total(engine.potChips))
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
     * 场景三：弃牌结束不得整堆重排底池筹码。
     * 翻前 6 人各投入 20（小盲是两枚 10，其余是五枚 20），河牌下注 500 无人跟、全弃。
     * 账本必须保留积累出来的 {10×2, 20×5, 500×1}，而不是把 620 重新贪心拆分。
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
        assertEquals(mapOf(10 to 2, 20 to 5, 500 to 1), engine.potChips)
        assertEquals(620, ChipDenominations.total(engine.potChips))
        assertEquals(8, engine.potChipStack.size)
    }
}
