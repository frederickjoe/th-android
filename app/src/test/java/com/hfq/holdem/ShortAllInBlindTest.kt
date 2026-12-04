package com.hfq.holdem

import com.hfq.holdem.engine.Action
import com.hfq.holdem.engine.Difficulty
import com.hfq.holdem.engine.GameEngine
import com.hfq.holdem.engine.HandEvaluator
import com.hfq.holdem.engine.Phase
import com.hfq.holdem.engine.RoomConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 复现真机第 11 手：大盲只有 20 筹码，盲注入池即全下（不产生行动日志）；
 * 其余两人先跟到 60、河牌又互下 80。全下者不管拿多强的牌
 * （真机上是葫芦），能赢的只有 20 这一级的主池 60，240 的边池与他无关。
 */
class ShortAllInBlindTest {

    private fun config() = RoomConfig(
        playerCount = 9,
        startingChips = 1000,
        smallBlind = 10,
        bigBlind = 20,
        difficulty = Difficulty.EASY,
    )

    /** 一条翻后街上所有人过牌。 */
    private fun checkStreet(engine: GameEngine) {
        var guard = 0
        while (engine.phase == Phase.BETTING && guard++ < 100) {
            assertTrue(engine.applyAction(engine.toAct, Action.Check))
        }
    }

    @Test
    fun shortBlindAllIn_canOnlyWinLevelsHePaidFor() {
        repeat(30) { seed ->
            // 找一个 2 号位恰好是大盲的种子，方便固定短码位置。
            val engine = GameEngine(config(), seed = seed.toLong())
            engine.players[2].chips = 20
            if (!engine.startHand()) return@repeat
            val bb = engine.players.first { it.lastAction == "盲注 20" }
            if (bb.seat != 2) return@repeat
            assertEquals("短码盲注入池即全下", 0, bb.chips)
            assertTrue(bb.allIn)

            // 翻前：第一个行动者加注到 60，小盲跟注，其余全弃。
            val sbSeat = engine.players.first { it.lastAction == "盲注 10" }.seat
            val aggressor = engine.toAct
            var raised = false
            var guard = 0
            while (engine.phase == Phase.BETTING && guard++ < 100) {
                val seat = engine.toAct
                val action = when {
                    !raised && seat == aggressor -> { raised = true; Action.Raise(60) }
                    seat == sbSeat -> Action.Call
                    else -> Action.Fold
                }
                assertTrue(engine.applyAction(seat, action))
            }
            assertEquals(Phase.ADVANCE, engine.phase)
            // 短码全下后场上只剩两个可行动玩家：翻牌/转牌互相过牌，河牌下注 80 后跟注。
            engine.advanceStreet() // 翻牌
            checkStreet(engine)
            engine.advanceStreet() // 转牌
            checkStreet(engine)
            engine.advanceStreet() // 河牌
            assertTrue(engine.applyAction(engine.toAct, Action.Raise(80)))
            guard = 0
            while (engine.phase == Phase.BETTING && guard++ < 100) {
                assertTrue(engine.applyAction(engine.toAct, Action.Call))
            }
            assertEquals(Phase.ADVANCE, engine.phase)
            engine.advanceStreet() // 摊牌
            assertEquals(Phase.HAND_OVER, engine.phase)

            // 底池 = 主池 20×3 + 边池 (60-20)×2 + 河牌 80×2 = 300。
            val contenders = engine.players.filter { it.inHand && !it.folded }
            assertEquals(3, contenders.size)
            val short = engine.players[2]
            assertEquals(20, short.totalCommitted)
            // 全下者最高只能碰 20 这一级：牌最好也只赢 60，牌输则颗粒无收。
            val shortScore = HandEvaluator.score(short.hole + engine.board.toIntArray())
            val bestScore = contenders.maxOf { HandEvaluator.score(it.hole + engine.board.toIntArray()) }
            assertEquals(if (shortScore == bestScore) 60 else 0, short.winAmount)
            assertEquals(300, engine.players.sumOf { it.winAmount })
            // 筹码守恒：9×1000 - 980（人为调走）。
            assertEquals(8020, engine.players.sumOf { it.chips })
        }
    }
}
