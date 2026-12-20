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
 * 决策链路：[NnFeatures]（153 维，内部消费 [OpponentModel] 对手统计 + [MonteCarlo][com.hfq.holdem.engine.MonteCarlo]
 * equity + PreflopRanges）→ [MlpPolicy] 前向 → argmax → [NnActions] 落子。
 * 权重按开局桌型静态路由（[assetForPlayerCount]）：
 * - 4~9 人桌用 ppo_v6（ppo_v5 在 3~9 人桌/淘汰缩桌/死座分布上低学习率继续 PPO 的通用权重）；
 * - 3 人桌用 ppo_v6_3max（在 ppo_v6 基础上混合 3 人桌 HARD 硬标签 + 3 人桌缩 2 人蒸馏）；
 * - 2 人单挑桌用 ppo_v5_hu（ppo_v5 初始化 + 单挑 HARD 动作监督微调）。
 * 三套权重都使用同一 153 维特征与 [OpponentModel] 接口，存档 opponentStats 完全兼容；
 * 权重缺失/损坏时回退通用权重，再回退规则引擎。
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
        val x = DoubleArray(NnFeatures.D)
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
        /** 4~9 人桌通用权重 ppo_v6（153 维特征 256×128 网络）。 */
        const val MODEL_ASSET = "nn/ppo_v6.mlp"

        /**
         * 3 人桌专项权重 ppo_v6_3max：修复 ppo_v5 在 3/3 打不过规则 HARD 的短板，
         * 同时覆盖 3 人桌淘汰到 2 人的死座局面。
         */
        const val SMALL_MODEL_ASSET = "nn/ppo_v6_3max.mlp"

        /**
         * 单挑（2 人桌）专项权重：以 ppo_v5 为初始化的单挑 HARD 监督微调（418k 决策样本），
         * 100BB 对 HARD/GTO 约 +46/+63 bb/100（ppo_v5 为 -308/-316）。
         */
        const val HU_MODEL_ASSET = "nn/ppo_v5_hu.mlp"

        /** 按开局总座位数选择权重：2 人单挑 / 3 人桌 / 4~9 人桌。 */
        fun assetForPlayerCount(playerCount: Int): String = when {
            playerCount <= 2 -> HU_MODEL_ASSET
            playerCount == 3 -> SMALL_MODEL_ASSET
            else -> MODEL_ASSET
        }

        /** 从 assets 加载指定权重；权重缺失/损坏时返回 null，调用方回退 BotBrain 或默认权重。 */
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
