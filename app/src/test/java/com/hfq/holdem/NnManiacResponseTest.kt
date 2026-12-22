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
 * ppo_v5 通过联盟池加入 maniac 样本学会跟注惩罚；现行 ppo_v10（ppo_v9 + check-raise 门控）
 * 也必须在默认高手档保持响应。
 */
class NnManiacResponseTest {

    private data class Stats(val shoves: Int, val folds: Int, val calls: Int, val busts: Int)

    private fun loadBytes(asset: String): ByteArray {
        val candidates = listOf(
            File("src/main/assets/$asset"),
            File("app/src/main/assets/$asset"),
        )
        val file = candidates.firstOrNull { it.exists() }
            ?: error("找不到权重文件: $candidates")
        return file.readBytes()
    }

    private fun evalManiac(asset: String): Stats {
        val bytes = loadBytes(asset)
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
        }
        return Stats(shoves, folds, calls, humanBusts)
    }

    private fun assertPunished(tag: String, s: Stats) {
        val faced = s.folds + s.calls
        assertTrue("$tag 全下样本过少：shoves=${s.shoves}", s.shoves >= 15)
        assertTrue(
            "$tag 机器人仍然过度弃牌：folds=${s.folds} calls=${s.calls} " +
                "(${s.calls * 100 / faced.coerceAtLeast(1)}%)",
            faced > 0 && s.calls * 100 / faced >= 12,
        )
        assertTrue("$tag 人类靠每手 all-in 没有被惩罚到破产：busts=${s.busts}", s.busts >= 3)
    }

    @Test
    fun allInManiacIsPunishedByFoldedCalls() {
        assertPunished("ppo_v5", evalManiac("nn/ppo_v5.mlp"))
    }

    @Test
    fun allInManiacIsPunishedByDefaultModel() {
        assertPunished("ppo_v10", evalManiac(NnPlayer.MODEL_ASSET))
    }
}
