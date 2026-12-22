package com.hfq.holdem

import com.hfq.holdem.engine.Action
import com.hfq.holdem.engine.BotBrain
import com.hfq.holdem.engine.Difficulty
import com.hfq.holdem.engine.GameEngine
import com.hfq.holdem.engine.OpponentModel
import com.hfq.holdem.engine.Phase
import com.hfq.holdem.engine.PlayerBrain
import com.hfq.holdem.engine.PlayerState
import com.hfq.holdem.engine.RoomConfig
import com.hfq.holdem.nn.MlpPolicy
import com.hfq.holdem.nn.NnActions
import com.hfq.holdem.nn.NnFeatures
import com.hfq.holdem.nn.NnPlayer
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.util.Collections
import java.util.Random
import kotlin.math.max

/**
 * 端上全链路验收：MlpPolicy（assets 权重）+ NnFeatures + NnActions 复现训练侧
 * `nn.FixtureDump` / `nn.MultiFixtureDump` 的逐种子结果（同种子、同共享 HARD brain、同 argmax 决策）。
 * 特征/前向/动作任何一位偏差都会改变后续牌局，逐种子净筹码立刻对不上——
 * 这是「端上 = 训练管线」的最强对照。
 * 基准值：ppo_v5 旧权重由 FixtureDump（2026-12-17）；现行 ppo_v10（ppo_v9 + check-raise 门控）由
 * MultiFixtureDump（2026-12-22，覆盖 2/2、3/3、3/2、6/6、6/2、9/2 等桌型与死座缩桌）。
 */
class NnPolicyGameTest {

    /** FixtureDump 对 8 种子 × 100 手输出的 NN 方净筹码（6 人桌 3 NN 座位合计，补码前）。 */
    private val expectedNnChips = longArrayOf(5620L, 4490L, 12710L, 4380L, 1380L, 10020L, -7260L, 2460L)

    private fun loadPolicy(): MlpPolicy {
        val candidates = listOf(
            File("src/main/assets/nn/ppo_v5.mlp"),
            File("app/src/main/assets/nn/ppo_v5.mlp"),
        )
        val file = candidates.firstOrNull { it.exists() }
            ?: error("找不到权重文件: $candidates")
        return MlpPolicy.fromBytes(file.readBytes())
    }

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

    @Test
    fun kotlinPipelineReproducesTrainingRollout() {
        val policy = loadPolicy()
        val baseSeed = 20261216L
        for (idx in expectedNnChips.indices) {
            val seed = baseSeed + idx * 1_000_003L
            val e = GameEngine(RoomConfig(6, 2000, 10, 20, Difficulty.HARD, "P", "😎", 500), seed)
            val hard = BotBrain(Difficulty.HARD, seed xor 0x5DEECE66DL, true, 511)
            val featsModel = OpponentModel(false)
            val isNn = BooleanArray(6)
            for (s in 0 until 6) isNn[s] = ((s and 1) == 0) == ((idx and 1) == 0)
            val netChips = LongArray(6)
            for (h in 0 until 100) {
                val before = IntArray(6) { s -> e.players[s].chips }
                if (!e.startHand()) break
                hard.onHandStarted(e)
                featsModel.onHandStarted(e.players.filter { it.chips > 0 }.map { it.seat })
                var guard = 0
                while (e.phase != Phase.HAND_OVER && guard++ < 4000) {
                    if (e.phase == Phase.ADVANCE) {
                        e.advanceStreet()
                        continue
                    }
                    check(e.phase == Phase.BETTING)
                    val seat = e.toAct
                    if (seat < 0) break
                    val action: Action
                    if (isNn[seat]) {
                        val x = DoubleArray(NnFeatures.D)
                        NnFeatures.extract(e, seat, featsModel, x)
                        action = NnActions.toEngine(e, seat, policy.argmax(x))
                    } else {
                        action = hard.decide(e, seat)
                    }
                    hard.observeAction(e, seat, action)
                    recordAction(featsModel, e, seat, action)
                    check(e.applyAction(seat, action)) { "illegal $action" }
                }
                assertEquals(Phase.HAND_OVER, e.phase)
                for (s in 0 until 6) {
                    val p: PlayerState = e.players[s]
                    val after = p.chips
                    if (after <= 0) p.chips = 2000
                    netChips[s] += (after - before[s]).toLong()
                }
            }
            var nn = 0L
            for (s in 0 until 6) if (isNn[s]) nn += netChips[s]
            assertEquals("seed $idx 逐种子净筹码与训练管线不一致", expectedNnChips[idx], nn)
        }
    }

    /**
     * NnPlayer 包装层验收：通过 PlayerBrain 接口（onHandStarted/observeAction/decide——
     * 与 GameViewModel 驱动方式完全一致）跑同一批定盘种子，逐种子净筹码必须精确相等。
     * 证明「UI 实际使用的决策对象」=「训练管线验证过的 ppo_v5 策略」（正常 6/9 人桌不回退，面对全下疯子有明确跟注响应）。
     */
    @Test
    fun nnPlayerReproducesTrainingRollout() {
        val candidates = listOf(
            File("src/main/assets/nn/ppo_v5.mlp"),
            File("app/src/main/assets/nn/ppo_v5.mlp"),
        )
        val file = candidates.firstOrNull { it.exists() }
            ?: error("找不到权重文件: $candidates")
        val baseSeed = 20261216L
        for (idx in expectedNnChips.indices) {
            // 每种子新建 brain：定盘器（FixtureDump）每种子用全新 OpponentModel，
            // 复用会把上一种子的统计带进来导致特征分歧（真实牌局中 brain 本就跨手累计，属预期）。
            val nnBrain: PlayerBrain = NnPlayer.fromBytes(file.readBytes())
            val seed = baseSeed + idx * 1_000_003L
            val e = GameEngine(RoomConfig(6, 2000, 10, 20, Difficulty.HARD, "P", "😎", 500), seed)
            val hard = BotBrain(Difficulty.HARD, seed xor 0x5DEECE66DL, true, 511)
            val isNn = BooleanArray(6)
            for (s in 0 until 6) isNn[s] = ((s and 1) == 0) == ((idx and 1) == 0)
            val netChips = LongArray(6)
            for (h in 0 until 100) {
                val before = IntArray(6) { s -> e.players[s].chips }
                if (!e.startHand()) break
                hard.onHandStarted(e)
                nnBrain.onHandStarted(e)
                var guard = 0
                while (e.phase != Phase.HAND_OVER && guard++ < 4000) {
                    if (e.phase == Phase.ADVANCE) {
                        e.advanceStreet()
                        continue
                    }
                    check(e.phase == Phase.BETTING)
                    val seat = e.toAct
                    if (seat < 0) break
                    val action: Action = if (isNn[seat]) nnBrain.decide(e, seat) else hard.decide(e, seat)
                    // 与 GameViewModel 相同：所有座位的动作都喂给双方 brain
                    hard.observeAction(e, seat, action)
                    nnBrain.observeAction(e, seat, action)
                    check(e.applyAction(seat, action)) { "illegal $action" }
                }
                assertEquals(Phase.HAND_OVER, e.phase)
                for (s in 0 until 6) {
                    val p: PlayerState = e.players[s]
                    val after = p.chips
                    if (after <= 0) p.chips = 2000
                    netChips[s] += (after - before[s]).toLong()
                }
            }
            var nn = 0L
            for (s in 0 until 6) if (isNn[s]) nn += netChips[s]
            assertEquals("seed $idx NnPlayer 净筹码与训练管线不一致", expectedNnChips[idx], nn)
        }
    }

    @Test
    fun singleFusedModelAssetCoversAllTableSizes() {
        for (n in 2..9) {
            assertEquals(NnPlayer.MODEL_ASSET, NnPlayer.assetForPlayerCount(n))
        }
        assertEquals("nn/ppo_v10.mlp", NnPlayer.MODEL_ASSET)
    }

    private fun loadAsset(name: String): ByteArray {
        val candidates = listOf(
            File("src/main/assets/$name"),
            File("app/src/main/assets/$name"),
        )
        val file = candidates.firstOrNull { it.exists() }
            ?: error("找不到权重文件: $candidates")
        return file.readBytes()
    }

    /**
     * 与 tools/nn/src/nn/MultiFixtureDump.java 完全同构的 fixed table/live 逐种子净筹码。
     * 覆盖死座（chips=0 但保留总座位数特征）、活座位交替 NN/HARD、补码前统计。
     */
    private fun runMultiFixture(
        modelBytes: ByteArray,
        table: Int,
        live: Int,
        seeds: Int = 4,
        hands: Int = 50,
        seedOffset: Long = 0L,
    ): LongArray {
        val out = LongArray(seeds)
        val liveList = (0 until table).toList()
        for (idx in 0 until seeds) {
            val seed = 20261216L + seedOffset + idx.toLong() * 104_729L
            val pick = Random(
                (-7046029254386353131L) xor (idx.toLong() * 1099511628211L) xor
                    (table.toLong() * 73856093L) xor (live.toLong() * 19349663L),
            )
            val shuffled = liveList.toMutableList()
            Collections.shuffle(shuffled, pick)
            val liveSeats = shuffled.take(live).sorted()
            val heroSeat = BooleanArray(table)
            for (i in liveSeats.indices) {
                val s = liveSeats[i]
                heroSeat[s] = ((i and 1) == 0) == ((idx and 1) == 0)
            }
            val e = GameEngine(RoomConfig(table, 2000, 10, 20, Difficulty.HARD, "P", "😎", 500), seed)
            for (s in 0 until table) {
                if (s !in liveSeats) e.players[s].chips = 0
            }
            val nnBrain = NnPlayer.fromBytes(modelBytes)
            val hard = BotBrain(Difficulty.HARD, seed xor 0x5DEECE66DL, true, 511)
            var heroNet = 0L
            for (h in 0 until hands) {
                val before = IntArray(table) { s -> e.players[s].chips }
                check(e.startHand())
                hard.onHandStarted(e)
                nnBrain.onHandStarted(e)
                var guard = 0
                while (e.phase != Phase.HAND_OVER && guard++ < 4000) {
                    if (e.phase == Phase.ADVANCE) {
                        e.advanceStreet()
                        continue
                    }
                    check(e.phase == Phase.BETTING)
                    val seat = e.toAct
                    if (seat < 0) break
                    val action: Action =
                        if (heroSeat[seat]) nnBrain.decide(e, seat) else hard.decide(e, seat)
                    hard.observeAction(e, seat, action)
                    nnBrain.observeAction(e, seat, action)
                    check(e.applyAction(seat, action)) { "illegal $action" }
                }
                assertEquals(Phase.HAND_OVER, e.phase)
                for (s in 0 until table) {
                    val p = e.players[s]
                    val after = p.chips
                    if (heroSeat[s]) heroNet += (after - before[s]).toLong()
                    if (s in liveSeats && after <= 0) p.chips = 2000
                }
            }
            out[idx] = heroNet
        }
        return out
    }

    /**
     * ppo_v10 端上逐种子等价性：覆盖 2 人单挑、3 人桌满员/缩 2 人、
     * 6 人桌满员/缩 2 人、9 人桌缩 2 人等全部桌型门控分支。
     * 基准值由 nn.MultiFixtureDump 对 ppo_v10.mlp 4 种子×50 手生成。
     */
    @Test
    fun fusedModelReproducesTrainingPipeline() {
        val bytes = loadAsset(NnPlayer.MODEL_ASSET)
        val cases = listOf(
            Triple(2, 2, longArrayOf(-4050L, -1320L, -2030L, 4150L)),
            Triple(3, 3, longArrayOf(4140L, 1200L, 1770L, 5155L)),
            Triple(3, 2, longArrayOf(-360L, -1180L, 1750L, 50L)),
            Triple(6, 6, longArrayOf(1850L, 3815L, 5835L, 8730L)),
            Triple(6, 2, longArrayOf(-1940L, -4020L, 320L, 4030L)),
            Triple(9, 2, longArrayOf(-4010L, -2060L, -1930L, 3690L)),
        )
        for ((table, live, expected) in cases) {
            val actual = runMultiFixture(bytes, table = table, live = live)
            for (i in expected.indices) {
                assertEquals("${table}/${live} seed $i 融合权重净筹码不一致", expected[i], actual[i])
            }
        }
    }
}
