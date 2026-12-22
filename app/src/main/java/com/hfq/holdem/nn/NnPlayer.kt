package com.hfq.holdem.nn

import android.content.Context
import com.hfq.holdem.engine.Action
import com.hfq.holdem.engine.GameEngine
import com.hfq.holdem.engine.PlayerBrain
import com.hfq.holdem.engine.PlayerStyle
import com.hfq.holdem.engine.SeatProfile
import com.hfq.holdem.engine.OpponentModel
import kotlin.math.max

/**
 * NN 精英策略（高手档的决策 brain）。
 *
 * 决策链路：[NnFeatures]（核心 161 维 = 153 基础特征 + 8 维本桌总座位数 2~9 one-hot；
 * 小注抓鸡门控 165 维共 326 维；大注防守门控再加 165 维共 491 维；
 * 内部消费 [OpponentModel] 对手统计 + [MonteCarlo][com.hfq.holdem.engine.MonteCarlo] equity + PreflopRanges）
 * → [MlpPolicy] 前向 → argmax → [NnActions] 落子。
 * 单一权重 ppo_v10（656→512→256→20）在 ppo_v9 冻结基座上加 execute-only check-raise 门控适配器：
 * - 桌型 one-hot 位于 153~160 维（[NnFeatures.GATED_D]），同一权重覆盖全部桌型与淘汰死座缩桌；
 * - 抓鸡门控 161~325 维仅在对手 probeRate 高时激活（[NnFeatures.catchGate]），平时输出与 ppo_v7 一致；
 * - 大注防守门控 326~490 维在翻后首次下注且下注额超过下注前底池时激活（[NnFeatures.probeDefenseGate]），
 *   修正面对超池探针/偷池过度弃牌；未激活时输出与 ppo_v8 一致；
 * - check-raise 门控 491~655 维在翻后 1~2 人底池、本街已过牌后面对首个下注时激活，
 *   用 HARD 加注启发式 + 常规保留 + RL PPO 训练；未激活时输出与 ppo_v9 一致；
 * - 与 [OpponentModel] 接口和存档 opponentStats 完全兼容；权重缺失/损坏时由调用方回退规则引擎。
 *
 * 「感知器官」与 BotBrain 完全共享：自带一个 [OpponentModel] 喂全桌动作流，
 * `observeAction` 的记录口径与 `BotBrain.observeAction` 一致（含 allIn 判定），
 * 因此 UI 的「我的风格画像」、存档 opponentStats、对手统计全部无缝兼容。
 *
 * 确定性：argmax 决策 + 特征内 MC 定种，同一局面永远同一动作——满足时光机回退
 * 后发牌/行为一致的项目不变量。
 */
class NnPlayer private constructor(
    private val policy: MlpPolicy,
) : PlayerBrain {

    /** 决策座位视角的对手建模：喂全桌动作流（含真人），与训练/评估口径一致。 */
    private val model = OpponentModel(false)

    override fun onHandStarted(e: GameEngine) {
        val seats = e.players.filter { it.chips > 0 }.map { it.seat }
        model.onHandStarted(seats)
    }

    override fun observeAction(e: GameEngine, seat: Int, action: Action) {
        val p = e.players.getOrNull(seat) ?: return
        val toCall = max(0, e.currentBet - p.streetBet)
        val maxTo = p.streetBet + p.chips
        val allIn = when (action) {
            is Action.Raise -> action.to >= maxTo
            Action.Call -> toCall >= p.chips
            else -> false
        }
        model.record(seat, e.street, action, toCall > 0, allIn)
    }

    override fun decide(e: GameEngine, seat: Int): Action {
        val x = DoubleArray(
            when {
                policy.inDim > NnFeatures.GATED_V3_D -> NnFeatures.GATED_V4_D
                policy.inDim > NnFeatures.GATED_V2_D -> NnFeatures.GATED_V3_D
                policy.inDim > NnFeatures.GATED_D -> NnFeatures.GATED_V2_D
                policy.inDim > NnFeatures.D -> NnFeatures.GATED_D
                else -> NnFeatures.D
            },
        )
        NnFeatures.extract(e, seat, model, x)
        return NnActions.toEngine(e, seat, policy.argmax(x))
    }

    override fun statsJson(): String = model.toJson()

    override fun restoreStats(raw: String?) {
        model.restore(raw)
    }

    override fun styleLabel(seat: Int, tableSize: Int): String = model.styleLabel(seat, tableSize)

    override fun playerStyle(seat: Int, tableSize: Int): PlayerStyle = model.playerStyle(seat, tableSize)

    override fun seatProfile(seat: Int): SeatProfile = model.profile(seat)

    /** 测试钩子：暴露内部对手模型供诊断对照。 */
    internal fun debugModel(): OpponentModel = model

    companion object {
        /** check-raise 门控融合权重 ppo_v10：656 维输入（ppo_v9 491 维 + 165 check-raise 门控特征），512×256 网络。 */
        const val MODEL_ASSET = "nn/ppo_v10.mlp"

        /**
         * 兼容旧调用点：所有开局桌型（2~9 人）统一使用同一个桌型门控融合权重，
         * 由权重内部的 161 维本桌人数门控特征自行区分行为，不再做多文件静态路由。
         */
        fun assetForPlayerCount(playerCount: Int): String = MODEL_ASSET

        /** 从 assets 加载指定权重；权重缺失/损坏时返回 null，调用方回退规则引擎。 */
        fun create(context: Context, asset: String = MODEL_ASSET): NnPlayer? = try {
            val bytes = context.assets.open(asset).use { it.readBytes() }
            NnPlayer(MlpPolicy.fromBytes(bytes))
        } catch (_: Exception) {
            null
        }

        /** 测试/工具用：从权重字节直接构建（无 Android Context）。 */
        fun fromBytes(bytes: ByteArray): NnPlayer = NnPlayer(MlpPolicy.fromBytes(bytes))
    }
}
