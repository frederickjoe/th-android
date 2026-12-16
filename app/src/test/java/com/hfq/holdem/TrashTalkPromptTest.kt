package com.hfq.holdem

import com.hfq.holdem.llm.TrashTalkPrompt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrashTalkPromptTest {

    @Test
    fun systemPromptDoesNotMentionPlayerIdentity() {
        val prompt = TrashTalkPrompt.system("阿福")
        assertFalse("system prompt mentions 真人", prompt.contains("真人"))
        assertFalse("system prompt mentions 机器人", prompt.contains("机器人"))
    }

    @Test
    fun systemPromptAsksToPickUpLastSpeech() {
        val prompt = TrashTalkPrompt.system("阿福")
        assertTrue(prompt.contains("接最后一句发言的话茬"))
        assertTrue(prompt.contains("回应或反驳说话的人"))
        assertTrue(prompt.contains("不要照抄原句"))
        assertTrue(prompt.contains("不要无视它去吐槽别人"))
        assertTrue(prompt.indexOf("如果时间线里有发言") < prompt.indexOf("针对当前最新局面自由发挥"))
    }

    @Test
    fun systemPromptIsFreeformAndEntertaining() {
        val prompt = TrashTalkPrompt.system("阿福")
        assertFalse("不应再限制只挑一个玩家", prompt.contains("只挑一个"))
        assertFalse("不应再限制唯一对象", prompt.contains("唯一对象"))
        assertFalse("不应再限制只盯一个对象", prompt.contains("只盯一个对象"))
        assertTrue(prompt.contains("当前最新局面"))
        assertTrue(prompt.contains("嘲讽"))
        assertTrue(prompt.contains("骂人"))
        assertTrue(prompt.contains("发泄"))
        assertTrue(prompt.contains("有节目效果"))
    }

    @Test
    fun ownCardsAreInsertedAfterCurrentHandStart() {
        val events = listOf(
            TalkEvent(11, "第 11 手开始，盲注 10/20"),
            TalkEvent(11, "😅 你爹 加注 60"),
            TalkEvent(10, "第 10 手结算：你爹 +120"),
        )

        val lines = TrashTalkPrompt.timelineLines(events, 11, "J♣ 10♦")

        assertEquals("- 第 11 手开始，盲注 10/20", lines[0])
        assertEquals("- 你的底牌：J♣ 10♦", lines[1])
        assertEquals("- 😅 你爹 加注 60", lines[2])
        assertEquals("- 第 10 手结算：你爹 +120", lines[3])
    }

    @Test
    fun ownCardsFallbackBeforeFirstEventOfCurrentHand() {
        val events = listOf(
            TalkEvent(10, "第 10 手结算：你爹 +120"),
            TalkEvent(11, "😅 你爹 加注 60"),
        )

        val lines = TrashTalkPrompt.timelineLines(events, 11, "J♣")

        assertEquals("- 第 10 手结算：你爹 +120", lines[0])
        assertEquals("- 你的底牌：J♣", lines[1])
        assertEquals("- 😅 你爹 加注 60", lines[2])
    }

    @Test
    fun timelineNoteDoesNotMentionPlayerIdentity() {
        val note = TrashTalkPrompt.TIMELINE_NOTE
        assertFalse(note.contains("真人"))
        assertFalse(note.contains("机器人"))
        assertTrue(note.contains("最后一句发言"))
    }
}
