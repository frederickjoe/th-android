package com.hfq.holdem

import com.hfq.holdem.ui.SpeechUi

/**
 * 时光机的一个存档点：真人每次可以行动之前，整张牌桌的完整快照。
 *
 * [engineJson] 里包含手牌、公共牌、底池、下注、牌堆和牌堆游标，
 * 因此回退后不仅当前这一手的后续发牌不变，下一手也会由固定种子重新生成同样的牌堆。
 */
data class TimeMachinePoint(
    val id: Int,
    val engineJson: String,
    val handNumber: Int,
    val streetLabel: String,
    val pot: Int,
    val humanChips: Int,
    val callAmount: Int,
    val sessionLog: List<String>,
    val handHistory: List<String>,
    val speeches: List<SpeechUi>,
    /** 与 sessionLog/speeches 对应的按时间排序事件，用于 LLM 上下文。 */
    val timeline: List<TalkEvent> = emptyList(),
    val chipsAtHandStart: IntArray,
    val lastRecordedHand: Int,
    val loggedHand: Int,
    val loggedLines: Int,
    /** 对手风格统计；旧存档没有这一项时为空。 */
    val opponentStatsJson: String = "",
)
