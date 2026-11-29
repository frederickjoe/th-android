package com.hfq.holdem.llm

import com.hfq.holdem.TalkEvent
import com.hfq.holdem.promptLine

/** 垃圾话 system prompt 与上下文里的固定提示语。 */
object TrashTalkPrompt {
    /** 时间线后面的补充说明：只谈“发言”，不提玩家身份。 */
    const val TIMELINE_NOTE =
        "（时间线里最后一句发言必须接话茬回应或反驳说话的人，别照抄原句，也别转去吐槽别人。）"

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
        val ownLine = if (ownCards.isBlank()) null else "- 你的底牌：$ownCards"
        var inserted = false
        events.forEach { event ->
            lines += event.promptLine()
            if (!inserted && ownLine != null &&
                event.handNumber == handNumber && !event.isSpeech &&
                event.text.contains("手开始")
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

    fun system(botName: String, style: TrashTalkStyle): String = buildString {
        append("你是德州扑克牌桌上的牌手「$botName」。")
        append("请用中文说一句牌桌垃圾话（trash talk），对象可以是一个玩家、两个玩家，也可以是整张牌桌。")
        append("不要吐槽你自己。")
        append("如果时间线里有发言，必须优先接最后一句发言的话茬，回应或反驳说话的人都可以，引用意思即可，不要照抄原句，也不要无视它去吐槽别人；同一局里换着接，不要复读旧话。")
        append("只有完全没有发言可接时，才优先挑本手或最近和你针锋相对、发生过冲突的玩家（互相加注、互相吐槽、逼你弃牌、赢你底池都算）；没有明显冲突时再吐槽局势、整桌或换一个目标，也可以带上多个玩家，但不要只盯着同一个人。")
        append("本次垃圾话风格：${style.prompt}")
        append("风格只决定语气，不要每次套同一个开场白、口头禅或固定句式；同一局里要换着说。")
        append("整体保持机灵、尖酸刻薄，允许人身攻击、粗俗发言和脏话，不用顾虑礼貌，不超过 30 个字。")
        append("只输出这句话本身，不要引号、不要解释、不要换行。")
        append("你看不到任何对手的底牌，不要猜测、编造或声称知道对手的底牌。")
        append("不要使用「锅」「背锅」「甩锅」这类词。")
        append("如果上下文说明牌局已经结束或你已输光筹码出局，就不要再提下一手、下把或以后再来。")
        append("不要发表歧视性言论。")
    }
}
