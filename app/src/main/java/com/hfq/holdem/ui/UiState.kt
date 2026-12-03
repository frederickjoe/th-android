package com.hfq.holdem.ui

import com.hfq.holdem.engine.Phase
import com.hfq.holdem.engine.RoomConfig

enum class Screen { LOBBY, GAME }

data class PlayerUi(
    val seat: Int,
    val name: String,
    val avatar: String,
    val isHuman: Boolean,
    val chips: Int,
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
)

data class SpeechUi(
    val seat: Int,
    val name: String,
    val avatar: String,
    val text: String,
    val isHuman: Boolean,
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
    val style: String = "未知",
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

/** 一次筹码飞行动画，-1 表示底池。 */
data class ChipFlight(
    val id: Long,
    val fromSeat: Int,
    val toSeat: Int,
    val chips: Map<Int, Int>,
)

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
    val speeches: List<SpeechUi> = emptyList(),
    val speechBusySeat: Int = -1,
    val speechError: String? = null,
    val timeMachineEnabled: Boolean = false,
    val timeMachinePoints: List<TimeMachinePointUi> = emptyList(),
    val bubbleSpeech: SpeechUi? = null,
    val humanProfile: PlayerProfileUi? = null,
)
