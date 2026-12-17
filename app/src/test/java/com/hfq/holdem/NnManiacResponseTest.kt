package com.hfq.holdem

import com.hfq.holdem.engine.Action
import com.hfq.holdem.engine.Difficulty
import com.hfq.holdem.engine.GameEngine
import com.hfq.holdem.engine.Phase
import com.hfq.holdem.engine.RoomConfig
import com.hfq.holdem.nn.NnPlayer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 全下疯子专项回归：0 号座位（人类玩家）每次能加注就 all-in，其余座位由线上 NnPlayer
 * 决策（共享一个 brain，与 GameViewModel 的 HARD 档驱动方式一致）。
 * ppo_v5 通过联盟池加入 maniac 样本学会跟注惩罚：旧 ppo_v4 在这种 4 种子×20 手样本里
 * 几乎全部弃牌、人类很少破产；ppo_v5 必须出现明确跟注并让人类破产。
 */
class NnManiacResponseTest {

    private fun loadBytes(): ByteArray {
        val candidates = listOf(
            File("src/main/assets/nn/ppo_v5.mlp"),
            File("app/src/main/assets/nn/ppo_v5.mlp"),
        )
        val file = candidates.firstOrNull { it.exists() }
            ?: error("找不到权重文件: $candidates")
        return file.readBytes()
    }

    @Test
    fun allInManiacIsPunishedByFoldedCalls() {
        val bytes = loadBytes()
        var shoves = 0
        var folds = 0
        var calls = 0
        var humanBusts = 0
        val baseSeed = 20261216L
        for (idx in 0 until 4) {
            val nn = NnPlayer.fromBytes(bytes)
            val seed = baseSeed + idx * 1_000_003L
            val e = GameEngine(RoomConfig(6, 2000, 10, 20, Difficulty.HARD, "P", "😎", 500), seed)
            for (h in 0 until 20) {
                if (!e.startHand()) break
                nn.onHandStarted(e)
                var humanShoved = false
                var guard = 0
                while (e.phase != Phase.HAND_OVER && guard++ < 4000) {
                    if (e.phase == Phase.ADVANCE) {
                        e.advanceStreet()
                        continue
                    }
                    check(e.phase == Phase.BETTING)
                    val seat = e.toAct
                    if (seat < 0) break
                    val p = e.players[seat]
                    val action: Action = if (seat == 0) {
                        val maxTo = e.maxRaiseToFor(0)
                        if (maxTo > e.currentBet) Action.Raise(maxTo)
                        else if (e.currentBet > p.streetBet) Action.Call
                        else Action.Check
                    } else {
                        nn.decide(e, seat)
                    }
                    if (seat == 0 && action is Action.Raise) {
                        humanShoved = true
                        shoves++
                    }
                    if (seat != 0 && humanShoved) {
                        when (action) {
                            Action.Fold -> folds++
                            Action.Call -> calls++
                            else -> Unit
                        }
                    }
                    nn.observeAction(e, seat, action)
                    check(e.applyAction(seat, action)) { "illegal $action" }
                }
                assertEquals(Phase.HAND_OVER, e.phase)
                if (e.players[0].chips <= 0) {
                    humanBusts++
                    break
                }
            }
            // 每个种子 20 手里人类都持续全下，至少应该被跟注若干次并最终破产。
        }
        val faced = folds + calls
        assertTrue("全下样本过少：shoves=$shoves", shoves >= 15)
        assertTrue(
            "机器人仍然过度弃牌：folds=$folds calls=$calls (${calls * 100 / faced.coerceAtLeast(1)}%)",
            faced > 0 && calls * 100 / faced >= 12,
        )
        assertTrue("人类靠每手 all-in 没有被惩罚到破产：busts=$humanBusts", humanBusts >= 3)
    }
}
