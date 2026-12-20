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
 * 权重 ppo_v5（ppo_v4 继续在联盟池加入“每手 all-in 疯子”对手微调）：
 * 面对全下型对手，6 人桌跟注率由 ~4% 提升到 17~23%，9 人桌由 ~2-4% 提升到 41~46%，
 * 人类靠每手全下白拿盲注的收益转负；正常 6/9 人桌对 HARD 强度相对 ppo_v4 无显著回退。
 * 2 人单挑桌使用专项权重 ppo_v5_hu（ppo_v5 初始化 + 单挑 HARD 动作监督微调），
 * 因为 ppo_v5 只在 6/9 人桌分布训练，直接打单挑会被 HARD 明显剥削。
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
        /** 训练产物（ppo_v5，153 维特征 256×128 网络，约 586KB），由训练管线导出、随包分发。6/9 人桌用。 */
        const val MODEL_ASSET = "nn/ppo_v5.mlp"

        /**
         * 单挑（2 人桌）专项权重：以 ppo_v5 为初始化的单挑 HARD 监督微调（418k 决策样本），
         * 100BB 对 HARD/GTO 约 +46/+63 bb/100（ppo_v5 为 -308/-316）；6/9 人桌仍用 [MODEL_ASSET]。
         */
        const val HU_MODEL_ASSET = "nn/ppo_v5_hu.mlp"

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
