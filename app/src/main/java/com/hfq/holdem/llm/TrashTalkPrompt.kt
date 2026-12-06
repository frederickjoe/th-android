package com.hfq.holdem.llm

import com.hfq.holdem.R
import com.hfq.holdem.TalkEvent
import com.hfq.holdem.i18n.LogMarkers
import com.hfq.holdem.i18n.tr
import com.hfq.holdem.promptLine

/** 垃圾话 system prompt 与上下文里的固定提示语。 */
object TrashTalkPrompt {
    /** 时间线后面的补充说明：只谈“发言”，不提玩家身份。 */
    val TIMELINE_NOTE: String
        get() = tr(R.string.talk_timeline_note)

    /**
     * 把时间线转成提示词行，并把自己的底牌插到本手开始那条之后。
     *
     * 如果「第 N 手开始」被窗口截掉了，就退而插到本手第一条事件之前；
     * 两者都找不到时放在末尾。
     */
    fun timelineLines(
        events: List<TalkEvent>,
        handNumber: Int,
        ownCards: String = "",
    ): List<String> {
        val lines = mutableListOf<String>()
        val ownLine = if (ownCards.isBlank()) null else tr(R.string.talk_own_cards, ownCards)
        var inserted = false
        events.forEach { event ->
            lines += event.promptLine()
            if (!inserted && ownLine != null &&
                event.handNumber == handNumber && !event.isSpeech &&
                LogMarkers.isHandStartLine(event.text)
            ) {
                lines += ownLine
                inserted = true
            }
        }
        if (!inserted && ownLine != null) {
            val index = events.indexOfFirst { it.handNumber == handNumber }
            lines.add(if (index >= 0) index else lines.size, ownLine)
        }
        return lines
    }

    fun system(botName: String): String = buildString {
        append(tr(R.string.talk_system_intro, botName))
        append(tr(R.string.talk_system_task))
        append(tr(R.string.talk_system_no_self))
        append(tr(R.string.talk_system_reply))
        append(tr(R.string.talk_system_target))
        append(tr(R.string.talk_system_variety))
        append(tr(R.string.talk_system_tone))
        append(tr(R.string.talk_system_output))
        append(tr(R.string.talk_system_no_hole))
        append(tr(R.string.talk_system_banned_words))
        append(tr(R.string.talk_system_no_next))
        append(tr(R.string.talk_system_no_discrimination))
    }
}
