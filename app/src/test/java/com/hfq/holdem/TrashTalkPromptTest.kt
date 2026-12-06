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
        assertTrue(prompt.indexOf("接最后一句发言") < prompt.indexOf("只有完全没有发言可接"))
    }

    @Test
    fun systemPromptPrefersSingleTarget() {
        val prompt = TrashTalkPrompt.system("阿福")
        assertFalse("不应再鼓励点名两个玩家", prompt.contains("两个玩家"))
        assertTrue(prompt.contains("只挑一个"))
        assertTrue(prompt.contains("唯一对象"))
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
