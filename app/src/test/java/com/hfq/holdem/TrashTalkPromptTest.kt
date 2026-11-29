package com.hfq.holdem

import com.hfq.holdem.llm.TrashTalkPrompt
import com.hfq.holdem.llm.TrashTalkStyle
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrashTalkPromptTest {

    @Test
    fun systemPromptDoesNotMentionPlayerIdentity() {
        val prompt = TrashTalkPrompt.system("阿福", TrashTalkStyle.CLASSIC)
        assertFalse("system prompt mentions 真人", prompt.contains("真人"))
        assertFalse("system prompt mentions 机器人", prompt.contains("机器人"))
    }

    @Test
    fun systemPromptAsksToPickUpLastSpeech() {
        val prompt = TrashTalkPrompt.system("阿福", TrashTalkStyle.CLASSIC)
        assertTrue(prompt.contains("接最后一句发言的话茬"))
        assertTrue(prompt.contains("回应或反驳说话的人"))
        assertTrue(prompt.contains("不要照抄原句"))
        assertTrue(prompt.contains("不要无视它去吐槽别人"))
        assertTrue(prompt.indexOf("接最后一句发言") < prompt.indexOf("只有完全没有发言可接"))
    }

    @Test
    fun timelineNoteDoesNotMentionPlayerIdentity() {
        val note = TrashTalkPrompt.TIMELINE_NOTE
        assertFalse(note.contains("真人"))
        assertFalse(note.contains("机器人"))
        assertTrue(note.contains("最后一句发言"))
    }
}
