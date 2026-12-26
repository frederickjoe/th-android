package com.hfq.holdem.ui

import com.hfq.holdem.career.CareerStats
import com.hfq.holdem.engine.Phase
import com.hfq.holdem.engine.RoomConfig

enum class Screen { LOBBY, GAME }

data class PlayerUi(
    val seat: Int,
    val name: String,
    val avatar: String,
    val isHuman: Boolean,
    val chips: Int,
    /** 机器人难度（头像难度徽章）；真人/联机远程真人为 null。 */
    val difficulty: com.hfq.holdem.engine.Difficulty? = null,
    val bet: Int,
    val hole: List<Int>,
    val faceUp: Boolean,
    val folded: Boolean,
    val allIn: Boolean,
    val inHand: Boolean,
    val isDealer: Boolean,
    val isTurn: Boolean,
    val isThinking: Boolean,
    val lastAction: String?,
    val handName: String?,
    val winAmount: Int,
    val bestFive: List<Int>,
    val out: Boolean,
    /** 本手累计投入（已在底池里的部分），筹码堆据此还原「下注前」的整摞筹码。 */
    val totalCommitted: Int = 0,
)

data class SpeechUi(
    val seat: Int,
    val name: String,
    val avatar: String,
    val text: String,
    val isHuman: Boolean,
)

/** 正在展示的成就解锁提示；token 递增用于重新触发入场/彩带动画。 */
data class AchievementToastUi(
    val id: String,
    val token: Long,
)

/** 时光机里可回退的一个「轮到真人行动」的时刻。 */
data class TimeMachinePointUi(
    val id: Int,
    val handNumber: Int,
    val streetLabel: String,
    val pot: Int,
    val humanChips: Int,
    val callAmount: Int,
)

/**
 * 真人玩家本局的风格统计。
 *
 * 数值来自对手建模的原始计数，不做贝叶斯收缩；样本不足时由 UI 提示。
 */
data class PlayerProfileUi(
    val hands: Int = 0,
    val vpipHands: Int = 0,
    val pfrHands: Int = 0,
    val betsFaced: Int = 0,
    val foldsToBet: Int = 0,
    val callsVsBet: Int = 0,
    val raisesVsBet: Int = 0,
    val aggressiveActions: Int = 0,
    val passiveActions: Int = 0,
    val style: com.hfq.holdem.engine.PlayerStyle = com.hfq.holdem.engine.PlayerStyle.UNKNOWN,
) {
    val vpipRate: Float
        get() = if (hands > 0) vpipHands.toFloat() / hands else 0f
    val pfrRate: Float
        get() = if (hands > 0) pfrHands.toFloat() / hands else 0f
    val foldToBetRate: Float
        get() = if (betsFaced > 0) foldsToBet.toFloat() / betsFaced else 0f
    val aggressionSample: Int
        get() = aggressiveActions + passiveActions
    val aggressionRate: Float
        get() = if (aggressionSample > 0) {
            aggressiveActions.toFloat() / aggressionSample
        } else {
            0f
        }
}

/** 筹码飞行方向：下注、退回、结算。 */
enum class ChipFlightKind { BET, REFUND, WIN }

/**
 * 一批筹码飞行动画。
 *
 * - [ChipFlightKind.BET]：从 [seat] 的筹码堆飞向底池，[amount] 为下注额。
 * - [ChipFlightKind.REFUND]：从底池飞回 [seat] 的筹码堆，[amount] 为退回额。
 * - [ChipFlightKind.WIN]：底池全部筹码（[potStack]）按 [winShares] 分给赢家。
 */
data class ChipFlight(
    val id: Long,
    val kind: ChipFlightKind,
    val seat: Int = -1,
    val amount: Int = 0,
    /** 这批筹码的枚数，用于统一 UI 动画和 ViewModel 等待时长。 */
    val chipCount: Int = 0,
    val potStack: List<Int> = emptyList(),
    /** 赢家座位 → 赢额。 */
    val winShares: Map<Int, Int> = emptyMap(),
)

/**
 * 飞行筹码的动画时序：UI 绘制和 ViewModel 的「等动画播完再行动」共用，
 * 改这里一处，飞行速度和游戏节奏自动保持同步。
 *
 * 参数对齐网页版的筹码动画：下注是快速小弧线，结算先停一下把底池亮出来，
 * 再逐枚慢速飞进赢家；枚数多时自动压缩起飞间隔，整批耗时可控。
 */
object ChipFlightTiming {
    /** 单枚下注/退款筹码的飞行时长。 */
    const val BET_FLY_MS = 560
    /** 一批下注筹码依次起飞的间隔上限。 */
    const val BET_MAX_STAGGER_MS = 45
    /** 起飞间隔的展开上限：枚数多时压缩间隔，整批耗时不超过这个量级。 */
    const val BET_SPREAD_MS = 400
    /** 赢钱筹码起飞前，先让底池筹码在桌面上停一下（不改变绘制顺序）。 */
    const val WIN_LEAD_MS = 900
    /** 单枚赢钱筹码的飞行时长。 */
    const val WIN_FLY_MS = 1250
    /** 多个赢家依次起飞时，每组之间的额外间隔。 */
    const val WIN_GROUP_MS = 40
    /** 一批赢钱筹码依次起飞的间隔上限。 */
    const val WIN_MAX_STAGGER_MS = 18
    /** 起飞间隔的展开上限。 */
    const val WIN_SPREAD_MS = 400

    /** 下注/退款筹码依次起飞的间隔：枚数多时自动压缩。 */
    fun betStaggerMs(chipCount: Int): Int {
        val extra = (chipCount - 1).coerceAtLeast(0)
        if (extra == 0) return 0
        return minOf(BET_MAX_STAGGER_MS, (BET_SPREAD_MS + extra - 1) / extra)
    }

    /** 赢钱筹码依次起飞的间隔：枚数多时自动压缩。 */
    fun winStaggerMs(chipCount: Int): Int {
        val extra = (chipCount - 1).coerceAtLeast(0)
        if (extra == 0) return 0
        return minOf(WIN_MAX_STAGGER_MS, (WIN_SPREAD_MS + extra - 1) / extra)
    }

    /** 单批飞行动画从开始到最后一枚落定的总时长。 */
    fun totalMs(flights: List<ChipFlight>): Long {
        var total = 0L
        flights.forEach { flight ->
            val n = flight.chipCount.coerceAtLeast(1)
            val ms = when (flight.kind) {
                ChipFlightKind.WIN -> {
                    val groups = flight.winShares.size.coerceAtLeast(1)
                    WIN_LEAD_MS + WIN_GROUP_MS * (groups - 1) +
                        winStaggerMs(n) * (n - 1) + WIN_FLY_MS
                }
                else -> betStaggerMs(n) * (n - 1) + BET_FLY_MS
            }
            if (ms > total) total = ms.toLong()
        }
        return total
    }
}

/**
 * 公共牌发牌/翻牌动画时序：3D 场景与 ViewModel 的等待共用，
 * 保证翻牌动画完整播完后机器人才开始思考并行动。
 */
object BoardRevealTiming {
    const val DEAL_STAGGER_MS = 90L
    const val DEAL_MS = 300L
    const val FLIP_DELAY_MS = 30L
    const val FLIP_MS = 240L
    private const val SETTLE_MS = 90L

    fun totalMs(cardCount: Int): Long {
        if (cardCount <= 0) return 0L
        return (cardCount - 1) * DEAL_STAGGER_MS + DEAL_MS + FLIP_DELAY_MS + FLIP_MS
    }

    /** 翻牌动画结束后再留一点余量，确保最后一帧已经落到屏幕上。 */
    fun waitMs(cardCount: Int): Long = if (cardCount <= 0) 0L else totalMs(cardCount) + SETTLE_MS
}

data class GameUi(
    val screen: Screen = Screen.LOBBY,
    val config: RoomConfig = RoomConfig(),
    val players: List<PlayerUi> = emptyList(),
    val board: List<Int> = emptyList(),
    val pot: Int = 0,
    val potChips: Map<Int, Int> = emptyMap(),
    val potChipStack: List<Int> = emptyList(),
    val chipFlights: List<ChipFlight> = emptyList(),
    val streetLabel: String = "",
    val handNumber: Int = 0,
    val dealerSeat: Int = -1,
    val actorSeat: Int = -1,
    val isHumanTurn: Boolean = false,
    val callAmount: Int = 0,
    val canCheck: Boolean = false,
    val canRaise: Boolean = false,
    val minRaiseTo: Int = 0,
    val maxRaiseTo: Int = 0,
    val currentBet: Int = 0,
    val phase: Phase = Phase.HAND_OVER,
    val message: String = "",
    val log: List<String> = emptyList(),
    val handOver: Boolean = false,
    val showdown: Boolean = false,
    val resultLines: List<String> = emptyList(),
    val gameOver: Boolean = false,
    val humanBusted: Boolean = false,
    val spectating: Boolean = false,
    val gameOverText: String = "",
    val thinkingSeat: Int = -1,
    val trashTalkEnabled: Boolean = true,
    val showWinRate: Boolean = true,
    val winRate: Double? = null,
    val winRateCalculating: Boolean = false,
    /** 观战模式：每个在局玩家的底池份额（整数百分比，总和 100）。 */
    val spectateWinRates: Map<Int, Int> = emptyMap(),
    val speeches: List<SpeechUi> = emptyList(),
    val speechBusySeat: Int = -1,
    val speechError: String? = null,
    val timeMachineEnabled: Boolean = false,
    val timeMachinePoints: List<TimeMachinePointUi> = emptyList(),
    val bubbleSpeech: SpeechUi? = null,
    val humanProfile: PlayerProfileUi? = null,
    /** 跨牌局累计的生涯战绩与成就。 */
    val career: CareerStats = CareerStats(),
    /** 本手新解锁的成就提示（按队列逐条展示）。 */
    val achievementToast: AchievementToastUi? = null,
    /** 本局使用过时光机：本局后续手牌不计入生涯战绩与成就，直到新开一局。 */
    val careerDisabledForGame: Boolean = false,
    /** 联机模式：隐藏时光机/存档相关入口，房间由大厅联机流程管理。 */
    val multiplayer: Boolean = false,
)
