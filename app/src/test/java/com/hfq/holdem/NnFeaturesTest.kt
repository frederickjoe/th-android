package com.hfq.holdem

import com.hfq.holdem.engine.Action
import com.hfq.holdem.engine.BotBrain
import com.hfq.holdem.engine.Difficulty
import com.hfq.holdem.engine.GameEngine
import com.hfq.holdem.engine.OpponentModel
import com.hfq.holdem.engine.Phase
import com.hfq.holdem.engine.RoomConfig
import com.hfq.holdem.nn.NnFeatures
import com.hfq.holdem.testing.ReferenceFeatures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max

/**
 * NnFeatures 与训练侧参考实现（ReferenceFeatures = tools/nn Features.java 副本）的逐位一致性：
 * 用 HARD 自博弈跑真实牌局，在每个决策点同时用两套实现提特征，84 维逐个断言 delta=0。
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

    private fun compareGames(seeds: Int, handsPerSeed: Int) {
        var decisionPoints = 0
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
                        // 同一局面、同一 model 状态，两套实现必须产出逐位一致的 84 维特征
                        val ref = DoubleArray(NnFeatures.D)
                        ReferenceFeatures.extract(e, seat, model, ref)
                        val mine = DoubleArray(NnFeatures.D)
                        NnFeatures.extract(e, seat, model, mine)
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
    }

    @Test
    fun featuresBitIdenticalWithReference() {
        compareGames(seeds = 5, handsPerSeed = 40)
    }

    @Test
    fun featuresBitIdenticalWithOtherSeeds() {
        compareGames(seeds = 3, handsPerSeed = 60)
    }
}
