package com.hfq.holdem

import com.hfq.holdem.engine.BotBrain
import com.hfq.holdem.engine.Difficulty
import com.hfq.holdem.engine.GameEngine
import com.hfq.holdem.engine.Phase
import com.hfq.holdem.engine.RoomConfig
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import kotlin.math.sqrt

/**
 * 高手 AI 自博弈回归。
 *
 * 默认只跑一个很小的冒烟用例；完整基准需要显式开启：
 *
 * ```
 * HOLDEM_BENCH=1 BENCH_SEEDS=500 BENCH_HANDS=300 \
 *   $GRADLE -p . testDebugUnitTest \
 *   --tests "com.hfq.holdem.HardStrategyBenchmarkTest" --rerun-tasks
 * ```
 *
 * 每个种子独立建引擎、牌堆和机器人随机源，按种子并行，结果可复现。
 * 基准只用于比较策略强弱，不要把它当成单元测试的硬性性能门槛。
 */
class HardStrategyBenchmarkTest {

    /** 加入本轮街道/多路/SPR 策略之前的高手位掩码。 */
    private val previousHardMask = (1 shl 5) - 1

    private val seeds = System.getenv("BENCH_SEEDS")?.toIntOrNull() ?: 500
    private val handsPerSeed = System.getenv("BENCH_HANDS")?.toIntOrNull() ?: 300
    private val threads = (
        System.getenv("BENCH_THREADS")?.toIntOrNull()
            ?: Runtime.getRuntime().availableProcessors()
        ).coerceAtLeast(1)

    private data class Variant(
        val name: String,
        val newMask: Int,
        val opponentMask: Int,
        val opponentDifficulty: Difficulty,
    )

    private data class SeedOutcome(
        val variant: Int,
        val seedIndex: Int,
        val newBb: Double,
        val oldBb: Double,
    )

    private data class Result(
        val name: String,
        val newBb: Double,
        val oldBb: Double,
        val mean: Double,
        val ci: Double,
        val t: Double,
    )

    @Test
    fun selfPlayHarnessFinishesHands() {
        val outcomes = runBenchmark(
            listOf(
                Variant(
                    "smoke",
                    BotBrain.ADVANCED_ALL,
                    previousHardMask,
                    Difficulty.HARD,
                ),
            ),
            seeds = 2,
            hands = 8,
            parallel = false,
        )
        assertTrue("benchmark produced outcomes", outcomes.isNotEmpty())
        assertTrue(
            "bb/100 should be finite: ${outcomes.first()}",
            outcomes.all { it.newBb.isFinite() && it.oldBb.isFinite() },
        )
    }

    @Test
    fun hardStrategiesBeatPreviousHardAndNormal() {
        assumeTrue(
            "set HOLDEM_BENCH=1 to run the full self-play benchmark",
            System.getenv("HOLDEM_BENCH") == "1",
        )
        val variants = listOf(
            Variant(
                "all-vs-previous-hard",
                BotBrain.ADVANCED_ALL,
                previousHardMask,
                Difficulty.HARD,
            ),
            // 2026-12-17 起标准档与旧高手同配置（吃 advancedFeatures 位掩码 + VPIP 校准），
            // 此对照衡量的不再是「高手 vs 旧标准」，而是「全特征 vs 旧掩码（31）」的差值，
            // 预期与 all-vs-previous-hard 同量级（≈ +110），不再是历史上 vs 旧标准的 +279。
            Variant(
                "all-vs-normal",
                BotBrain.ADVANCED_ALL,
                previousHardMask,
                Difficulty.NORMAL,
            ),
        )
        val outcomes = runBenchmark(variants, seeds, handsPerSeed, parallel = true)
        val results = variants.indices.map { vi ->
            summarize(variants[vi].name, outcomes.filter { it.variant == vi })
        }
        results.forEach { r ->
            println(
                "BENCH ${r.name.padEnd(22)} " +
                    "new=${"%.1f".format(r.newBb)} old=${"%.1f".format(r.oldBb)} " +
                    "diff=${"%.1f".format(r.mean)} ± ${"%.1f".format(r.ci)} " +
                    "t=${"%.2f".format(r.t)}",
            )
        }
        results.forEach { r ->
            assertTrue(
                "${r.name}: new AI should not be weaker, diff=${r.mean}",
                r.mean > 0.0,
            )
        }
    }

    private fun runBenchmark(
        variants: List<Variant>,
        seeds: Int,
        hands: Int,
        parallel: Boolean,
    ): List<SeedOutcome> {
        val jobs = mutableListOf<Pair<Int, Int>>()
        variants.indices.forEach { vi ->
            for (seedIndex in 0 until seeds) jobs += vi to seedIndex
        }
        val run: (Pair<Int, Int>) -> SeedOutcome = { (vi, seedIndex) ->
            playSeed(vi, variants[vi], seedIndex, hands)
        }
        if (!parallel || jobs.size == 1) return jobs.map(run)

        val pool = Executors.newFixedThreadPool(threads)
        return try {
            val futures = jobs.map { job -> pool.submit(Callable { run(job) }) }
            futures.map { future ->
                try {
                    future.get()
                } catch (e: ExecutionException) {
                    throw e.cause ?: e
                }
            }
        } finally {
            pool.shutdownNow()
        }
    }

    private fun playSeed(
        vi: Int,
        variant: Variant,
        seedIndex: Int,
        hands: Int,
    ): SeedOutcome {
        val starting = 2000
        val smallBlind = 10
        val bigBlind = 20
        val config = RoomConfig(
            playerCount = 6,
            startingChips = starting,
            smallBlind = smallBlind,
            bigBlind = bigBlind,
            difficulty = Difficulty.HARD,
        )
        val engine = GameEngine(config, seed = 9_000_000L + seedIndex)
        // 每组三个座位，按种子左右轮换，抵消位置偏差。
        val newSeats = if (seedIndex % 2 == 0) setOf(0, 1, 2) else setOf(3, 4, 5)
        val newBrain = BotBrain(
            Difficulty.HARD,
            seed = 700_000L + seedIndex * 2,
            advancedFeatures = variant.newMask,
        )
        val oldBrain = BotBrain(
            variant.opponentDifficulty,
            seed = 700_001L + seedIndex * 2,
            advancedFeatures = variant.opponentMask,
        )
        val brains = listOf(newBrain, oldBrain)
        var newNet = 0
        var oldNet = 0
        var played = 0

        repeat(hands) {
            val before = engine.players.map { it.chips }
            if (!engine.startHand()) return@repeat
            played++
            brains.forEach { it.onHandStarted(engine) }
            var guard = 0
            while (engine.phase != Phase.HAND_OVER && guard++ < 5000) {
                when (engine.phase) {
                    Phase.ADVANCE -> engine.advanceStreet()
                    Phase.BETTING -> {
                        val seat = engine.toAct
                        assertTrue("no actor", seat >= 0)
                        val brain = if (seat in newSeats) newBrain else oldBrain
                        val action = brain.decide(engine, seat)
                        brains.forEach { it.observeAction(engine, seat, action) }
                        assertTrue(
                            "illegal action $action by seat $seat",
                            engine.applyAction(seat, action),
                        )
                    }
                    Phase.HAND_OVER -> Unit
                }
            }
            assertTrue("hand did not finish", engine.phase == Phase.HAND_OVER)
            engine.players.forEachIndexed { seat, p ->
                val delta = p.chips - before[seat]
                if (seat in newSeats) newNet += delta else oldNet += delta
                // 破产补码，净输赢仍按本手前后差值计算，补码不计入收益。
                if (p.chips <= 0) p.chips = starting
            }
        }

        assertTrue("no hands played for seed $seedIndex", played > 0)
        val newBb = newNet.toDouble() / (3.0 * played) / bigBlind * 100.0
        val oldBb = oldNet.toDouble() / (3.0 * played) / bigBlind * 100.0
        return SeedOutcome(vi, seedIndex, newBb, oldBb)
    }

    private fun summarize(name: String, outcomes: List<SeedOutcome>): Result {
        val sorted = outcomes.sortedBy { it.seedIndex }
        val diffs = DoubleArray(sorted.size) { sorted[it].newBb - sorted[it].oldBb }
        val mean = diffs.average()
        val sd = sqrt(
            diffs.sumOf { (it - mean) * (it - mean) } /
                (diffs.size - 1).coerceAtLeast(1),
        )
        val stderr = sd / sqrt(diffs.size.toDouble())
        val t = if (stderr > 0) mean / stderr else 0.0
        return Result(
            name = name,
            newBb = sorted.map { it.newBb }.average(),
            oldBb = sorted.map { it.oldBb }.average(),
            mean = mean,
            ci = 1.96 * stderr,
            t = t,
        )
    }
}
