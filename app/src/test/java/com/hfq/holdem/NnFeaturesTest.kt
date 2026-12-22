package com.hfq.holdem

import com.hfq.holdem.engine.Action
import com.hfq.holdem.engine.BotBrain
import com.hfq.holdem.engine.Difficulty
import com.hfq.holdem.engine.GameEngine
import com.hfq.holdem.engine.OpponentModel
import com.hfq.holdem.engine.Phase
import com.hfq.holdem.engine.RoomConfig
import com.hfq.holdem.engine.Street
import com.hfq.holdem.nn.NnFeatures
import com.hfq.holdem.testing.ReferenceFeatures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min

/**
 * NnFeatures 与训练侧参考实现（ReferenceFeatures = tools/nn Features.java 副本）的逐位一致性：
 * 用 HARD 自博弈跑真实牌局，在每个决策点同时用两套实现提特征，逐维逐个断言 delta=0
 * （153 基础维、161 桌型门控维、326 抓鸡门控维）。
 * MC equity（300 sims）因共享同一 MonteCarlo 类 + 相同定种哈希，也必须逐位一致。
 */
class NnFeaturesTest {

    private fun recordAction(model: OpponentModel, e: GameEngine, seat: Int, action: Action) {
        val p = e.players[seat]
        val toCall = max(0, e.currentBet - p.streetBet)
        val maxTo = p.streetBet + p.chips
        val allIn = when (action) {
            is Action.Raise -> action.to >= maxTo
            Action.Call -> toCall >= p.chips
            else -> false
        }
        model.record(seat, e.street, action, toCall > 0, allIn)
    }

    private fun compareGames(seeds: Int, handsPerSeed: Int, dim: Int = NnFeatures.GATED_D): Int {
        var decisionPoints = 0
        var gateActive = 0
        for (s in 0 until seeds) {
            val seed = 777_000L + s * 1_000_003L
            val e = GameEngine(RoomConfig(6, 2000, 10, 20, Difficulty.HARD, "P", "😎", 500), seed)
            val brain = BotBrain(Difficulty.HARD, seed xor 0x5DEECE66DL, true, 511)
            val model = OpponentModel(false)
            for (h in 0 until handsPerSeed) {
                if (!e.startHand()) break
                brain.onHandStarted(e)
                model.onHandStarted(e.players.filter { it.chips > 0 }.map { it.seat })
                var guard = 0
                while (e.phase != Phase.HAND_OVER && guard++ < 4000) {
                    if (e.phase == Phase.ADVANCE) {
                        e.advanceStreet()
                        continue
                    }
                    if (e.phase == Phase.BETTING) {
                        val seat = e.toAct
                        if (seat < 0) break
                        // 同一局面、同一 model 状态，两套实现必须产出逐位一致的 dim 维特征
                        val ref = DoubleArray(dim)
                        ReferenceFeatures.extract(e, seat, model, ref)
                        val mine = DoubleArray(dim)
                        NnFeatures.extract(e, seat, model, mine)
                        if (dim >= NnFeatures.GATED_V4_D) {
                            if (mine[NnFeatures.GATED_V3_D] > 0.5) gateActive++
                        } else if (dim >= NnFeatures.GATED_V3_D) {
                            if (mine[NnFeatures.GATED_V2_D] > 0.5) gateActive++
                        } else if (dim >= NnFeatures.GATED_V2_D && mine[NnFeatures.GATED_D] > 0.5) {
                            gateActive++
                        }
                        for (i in ref.indices) {
                            assertEquals(
                                "seed=$s hand=$h dim=$i",
                                java.lang.Double.doubleToLongBits(ref[i]),
                                java.lang.Double.doubleToLongBits(mine[i]),
                            )
                        }
                        decisionPoints++
                        val action = brain.decide(e, seat)
                        recordAction(model, e, seat, action)
                        brain.observeAction(e, seat, action)
                        if (!e.applyAction(seat, action)) error("illegal action $action")
                    }
                }
                assertEquals(Phase.HAND_OVER, e.phase)
            }
        }
        // 覆盖量兜底：确保测试真的跑到了足够多的决策点（快速弃牌多，实测 ≈9/手）
        assertTrue("决策点过少: $decisionPoints", decisionPoints >= seeds * handsPerSeed * 5)
        return gateActive
    }

    @Test
    fun newStructureFeaturesEncodeSuitsAndDraws() {
        val e = GameEngine(RoomConfig(6, 2000, 10, 20, Difficulty.HARD, "P", "😎", 500), 20261217L)
        e.startHand()
        val spade = com.hfq.holdem.engine.CardUtil.SPADE
        val heart = com.hfq.holdem.engine.CardUtil.HEART
        val diamond = com.hfq.holdem.engine.CardUtil.DIAMOND
        val club = com.hfq.holdem.engine.CardUtil.CLUB
        fun c(rank: Int, suit: Int) = com.hfq.holdem.engine.CardUtil.card(rank, suit)

        // 坚果同花听牌：A♠2♠ + K♠7♠3♥
        e.players[0].hole = intArrayOf(c(14, spade), c(2, spade))
        e.board.clear()
        e.board.addAll(listOf(c(13, spade), c(7, spade), c(3, heart)))
        val flushDraw = DoubleArray(NnFeatures.D)
        NnFeatures.extract(e, 0, null, flushDraw)
        assertEquals(1.0, flushDraw[122 + spade], 0.0)
        assertEquals(1.0, flushDraw[126 + spade], 0.0)
        assertEquals(2.0 / 5.0, flushDraw[130 + spade], 0.0)
        assertEquals(1.0 / 5.0, flushDraw[130 + heart], 0.0)
        assertEquals(1.0, flushDraw[143], 0.0) // flush_draw
        assertEquals(1.0, flushDraw[144], 0.0) // nut_flush_draw
        assertTrue("应在 122-152 输出非零结构特征", (122 until NnFeatures.D).any { flushDraw[it] != 0.0 })

        // 两头顺听牌：9♣8♦ + 7♥6♠2♣
        e.players[0].hole = intArrayOf(c(9, club), c(8, diamond))
        e.board.clear()
        e.board.addAll(listOf(c(7, heart), c(6, spade), c(2, club)))
        val straightDraw = DoubleArray(NnFeatures.D)
        NnFeatures.extract(e, 0, null, straightDraw)
        assertEquals(1.0, straightDraw[145], 0.0) // open_ended
        assertEquals(0.0, straightDraw[146], 0.0) // gutshot
        assertEquals(1.0, straightDraw[147], 0.0) // straight_draw
        assertEquals(0.0, straightDraw[143], 0.0) // flush_draw
    }

    @Test
    fun featuresBitIdenticalWithReference() {
        compareGames(seeds = 5, handsPerSeed = 40)
    }

    @Test
    fun featuresBitIdenticalWithOtherSeeds() {
        compareGames(seeds = 3, handsPerSeed = 60)
    }

    @Test
    fun full326FeaturesBitIdenticalWithReference() {
        val gate = compareGames(seeds = 6, handsPerSeed = 50, dim = NnFeatures.GATED_V2_D)
        assertTrue("326 维对比应覆盖抓鸡门控激活状态: gate=$gate", gate > 0)
    }

    @Test
    fun full491FeaturesBitIdenticalWithReference() {
        val gate = compareGames(seeds = 16, handsPerSeed = 60, dim = NnFeatures.GATED_V3_D)
        assertTrue("491 维对比应覆盖大注防守门控激活状态: gate=$gate", gate > 0)
    }

    @Test
    fun full656FeaturesBitIdenticalWithReference() {
        val gate = compareGames(seeds = 12, handsPerSeed = 60, dim = NnFeatures.GATED_V4_D)
        assertTrue("656 维对比应覆盖 check-raise 门控激活状态: gate=$gate", gate > 0)
    }

    @Test
    fun checkRaiseGateExecuteAndSnapshotRoundTrip() {
        val e = GameEngine(RoomConfig(2, 2000, 10, 20, Difficulty.HARD, "P", "😎", 500), 20261222L)
        check(e.startHand())
        val sb = e.toAct
        check(e.applyAction(sb, Action.Raise(40)))
        val bb = e.toAct
        check(bb != sb)
        check(e.applyAction(bb, Action.Call))
        if (e.phase == Phase.ADVANCE) e.advanceStreet()
        assertEquals(Street.FLOP, e.street)
        assertEquals(Phase.BETTING, e.phase)
        val first = e.toAct
        assertEquals(bb, first)
        assertTrue(!NnFeatures.checkRaiseExecuteContext(e, first))
        val setupX = DoubleArray(NnFeatures.GATED_V4_D)
        val model = OpponentModel(false)
        NnFeatures.extract(e, first, model, setupX)
        for (i in NnFeatures.GATED_V3_D until NnFeatures.GATED_V4_D) {
            assertEquals(0.0, setupX[i], 0.0)
        }

        check(e.applyAction(first, Action.Check))
        assertTrue(e.players[first].checkedThisStreet)
        // 检查点序列化：checkedThisStreet 必须随引擎快照恢复
        val restored = GameEngine(RoomConfig(2, 2000, 10, 20, Difficulty.HARD, "P", "😎", 500), 1L)
        restored.restoreFrom(e.toJson())
        assertTrue(restored.players[first].checkedThisStreet)
        assertEquals(sb, restored.toAct)
        val betTo = restored.minRaiseToFor(sb)
        check(restored.applyAction(sb, Action.Raise(betTo)))
        assertEquals(first, restored.toAct)
        assertTrue(NnFeatures.checkRaiseExecuteContext(restored, first))
        assertTrue(NnFeatures.checkRaiseGate(restored, first))
        val execX = DoubleArray(NnFeatures.GATED_V4_D)
        NnFeatures.extract(restored, first, model, execX)
        assertEquals(1.0, execX[NnFeatures.GATED_V3_D], 0.0)
        val ref = DoubleArray(NnFeatures.GATED_V4_D)
        ReferenceFeatures.extract(restored, first, model, ref)
        for (i in execX.indices) {
            assertEquals("check-raise ref dim=$i", java.lang.Double.doubleToLongBits(execX[i]), java.lang.Double.doubleToLongBits(ref[i]))
        }
    }

    @Test
    fun probeDefenseGateActivatesOnOverbetAndKeepsBaseFeatures() {
        val e = GameEngine(RoomConfig(2, 2000, 10, 20, Difficulty.HARD, "P", "😎", 500), 20261222L)
        check(e.startHand())
        var guard = 0
        while (e.phase != Phase.HAND_OVER && e.street == Street.PREFLOP && guard++ < 100) {
            if (e.phase == Phase.ADVANCE) { e.advanceStreet(); continue }
            if (e.phase != Phase.BETTING) break
            val seat = e.toAct
            if (seat < 0) break
            val p = e.players[seat]
            val toCall = max(0, e.currentBet - p.streetBet)
            check(e.applyAction(seat, if (toCall == 0) Action.Check else Action.Call))
        }
        assertEquals(Street.FLOP, e.street)
        assertEquals(Phase.BETTING, e.phase)
        val first = e.toAct
        check(e.applyAction(first, Action.Check))
        val second = e.toAct
        check(second != first)
        val potBefore = e.pot
        val overbetTo = min(e.maxRaiseToFor(second), potBefore + e.bigBlind)
        check(overbetTo > potBefore)
        check(e.applyAction(second, Action.Raise(overbetTo)))
        assertEquals(Phase.BETTING, e.phase)
        assertEquals(first, e.toAct)
        assertTrue(NnFeatures.largeFirstBetContext(e, first))
        assertTrue(NnFeatures.probeDefenseGate(e, first))

        val fresh = OpponentModel(false)
        val base = DoubleArray(NnFeatures.GATED_D)
        NnFeatures.extract(e, first, fresh, base)
        val full = DoubleArray(NnFeatures.GATED_V3_D)
        NnFeatures.extract(e, first, fresh, full)
        val ref = DoubleArray(NnFeatures.GATED_V3_D)
        ReferenceFeatures.extract(e, first, fresh, ref)
        assertEquals(1.0, full[NnFeatures.GATED_V2_D], 0.0)
        for (i in 0 until NnFeatures.GATED_D) {
            assertEquals("v3 copy dim=$i", java.lang.Double.doubleToLongBits(base[i]), java.lang.Double.doubleToLongBits(full[NnFeatures.GATED_V2_D + 1 + i]))
        }
        assertEquals(fresh.probeRate(second), full[NnFeatures.GATED_V2_D + 1 + NnFeatures.GATED_D], 0.0)
        assertEquals(fresh.pfr(second), full[NnFeatures.GATED_V2_D + 2 + NnFeatures.GATED_D], 0.0)
        assertEquals(fresh.aggression(second), full[NnFeatures.GATED_V2_D + 3 + NnFeatures.GATED_D], 0.0)
        for (i in full.indices) {
            assertEquals("v3 ref dim=$i", java.lang.Double.doubleToLongBits(full[i]), java.lang.Double.doubleToLongBits(ref[i]))
        }
    }

    @Test
    fun catchGateActivatesAfterRepeatedProbeBetsAndKeepsBaseFeatures() {
        val e = GameEngine(RoomConfig(2, 2000, 10, 20, Difficulty.HARD, "P", "😎", 500), 20261220L)
        check(e.startHand())
        var guard = 0
        while (e.phase != Phase.HAND_OVER && e.street == Street.PREFLOP && guard++ < 100) {
            if (e.phase == Phase.ADVANCE) { e.advanceStreet(); continue }
            if (e.phase != Phase.BETTING) break
            val seat = e.toAct
            if (seat < 0) break
            val p = e.players[seat]
            val toCall = max(0, e.currentBet - p.streetBet)
            check(e.applyAction(seat, if (toCall == 0) Action.Check else Action.Call))
        }
        assertEquals(Street.FLOP, e.street)
        assertEquals(Phase.BETTING, e.phase)
        val first = e.toAct
        check(e.applyAction(first, Action.Check))
        val second = e.toAct
        check(second != first)
        check(e.applyAction(second, Action.Raise(e.minRaiseToFor(second))))
        assertEquals(Phase.BETTING, e.phase)
        assertEquals(first, e.toAct)

        val fresh = OpponentModel(false)
        assertTrue(NnFeatures.smallFirstBetContext(e, first))
        assertTrue(!NnFeatures.catchGate(e, first, fresh))
        val extrasOff = DoubleArray(NnFeatures.GATED_V2_D)
        NnFeatures.extract(e, first, fresh, extrasOff)
        assertEquals(0.0, extrasOff[NnFeatures.GATED_D], 0.0)
        for (i in NnFeatures.GATED_D + 1 until NnFeatures.GATED_V2_D) assertEquals(0.0, extrasOff[i], 0.0)

        val hot = OpponentModel(false)
        repeat(3) { hot.record(second, Street.FLOP, Action.Raise(20), false, false) }
        assertTrue(NnFeatures.catchGate(e, first, hot))
        val base161 = DoubleArray(NnFeatures.GATED_D)
        NnFeatures.extract(e, first, hot, base161)
        val full = DoubleArray(NnFeatures.GATED_V2_D)
        NnFeatures.extract(e, first, hot, full)
        val ref = DoubleArray(NnFeatures.GATED_V2_D)
        ReferenceFeatures.extract(e, first, hot, ref)
        for (i in 0 until NnFeatures.GATED_D) {
            assertEquals("base dim=$i", java.lang.Double.doubleToLongBits(base161[i]), java.lang.Double.doubleToLongBits(full[i]))
        }
        assertEquals(1.0, full[NnFeatures.GATED_D], 0.0)
        for (i in 0 until NnFeatures.GATED_D) {
            assertEquals("copy dim=$i", java.lang.Double.doubleToLongBits(base161[i]), java.lang.Double.doubleToLongBits(full[NnFeatures.GATED_D + 1 + i]))
        }
        assertEquals(hot.probeRate(second), full[NnFeatures.GATED_D + 1 + NnFeatures.GATED_D], 0.0)
        for (i in full.indices) {
            assertEquals("ref dim=$i", java.lang.Double.doubleToLongBits(full[i]), java.lang.Double.doubleToLongBits(ref[i]))
        }
    }

    @Test
    fun tableSizeGateOneHotEncodesTotalSeatsAndKeepsBaseFeatures() {
        for (table in 2..9) {
            val e = GameEngine(RoomConfig(table, 2000, 10, 20, Difficulty.HARD, "P", "😎", 500), 20261220L + table)
            check(e.startHand())
            val seat = e.toAct
            val base = DoubleArray(NnFeatures.D)
            NnFeatures.extract(e, seat, null, base)
            val gated = DoubleArray(NnFeatures.GATED_D)
            NnFeatures.extract(e, seat, null, gated)
            for (i in 0 until NnFeatures.D) {
                assertEquals("table=$table base dim=$i", java.lang.Double.doubleToLongBits(base[i]), java.lang.Double.doubleToLongBits(gated[i]))
            }
            for (i in NnFeatures.D until NnFeatures.GATED_D) {
                val want = if (i == NnFeatures.D + (table - 2)) 1.0 else 0.0
                assertEquals("table=$table gate dim=$i", java.lang.Double.doubleToLongBits(want), java.lang.Double.doubleToLongBits(gated[i]))
            }
        }
    }
}
