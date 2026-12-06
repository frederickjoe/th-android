package com.hfq.holdem

import com.hfq.holdem.i18n.tr

/**
 * 垃圾话提示词里的一条按时间排序的事件。
 *
 * 玩家动作、发牌/摊牌结果和牌桌发言都进同一个队列，
 * 这样上下文就是聊天与动作穿插的时间线，而不是按事件类型分块。
 */
data class TalkEvent(
    val handNumber: Int,
    val text: String,
    val isSpeech: Boolean = false,
)

/** 发言进入提示词时间线时的格式。 */
fun TalkEvent.promptLine(): String = if (isSpeech) "- 💬 $text" else "- $text"

/** 时间线里发言的统一写法：`头像 名字说：内容`。 */
object TalkSpeechText {
    fun format(avatar: String, name: String, text: String): String =
        tr(R.string.talk_speech_format, avatar, name, text)

    /** 兼容旧存档里没有「说」字的发言文本。 */
    fun normalize(raw: String): String {
        val colon = raw.indexOf('：')
        if (colon < 0 || (colon > 0 && raw[colon - 1] == '说')) return raw
        return raw.substring(0, colon) + "说" + raw.substring(colon)
    }
}

/**
 * 从完整时间线中截取提示词窗口。
 *
 * 动作和发言分开限流：最多保留 [maxActions] 条动作/牌局事件和
 * [maxSpeeches] 条发言，再按原始时间顺序合并，保证聊天和动作仍然穿插。
 */
object TalkPromptWindow {
    fun select(
        events: List<TalkEvent>,
        maxSpeeches: Int = 30,
        maxActions: Int = 90,
    ): List<TalkEvent> {
        val selected = ArrayList<TalkEvent>()
        var speeches = 0
        var actions = 0
        for (event in events.asReversed()) {
            if (event.isSpeech) {
                if (speeches >= maxSpeeches) continue
                speeches++
            } else {
                if (actions >= maxActions) continue
                actions++
            }
            selected.add(event)
        }
        selected.reverse()
        return selected
    }
}
