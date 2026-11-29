package com.hfq.holdem

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TalkEventTest {

    @Test
    fun keepsEverythingWhenBelowLimits() {
        val events = listOf(
            TalkEvent(1, "a0"),
            TalkEvent(1, "s0", isSpeech = true),
            TalkEvent(1, "a1"),
        )
        assertEquals(events, TalkPromptWindow.select(events))
        assertTrue(TalkPromptWindow.select(emptyList()).isEmpty())
    }

    @Test
    fun capsSpeechesAtThirtyAndActionsAtNinety() {
        val events = mutableListOf<TalkEvent>()
        repeat(100) { index ->
            events += TalkEvent(1, "a$index")
            if (index < 35) events += TalkEvent(1, "s$index", isSpeech = true)
        }

        val selected = TalkPromptWindow.select(
            events = events,
            maxSpeeches = 30,
            maxActions = 90,
        )

        assertEquals(30, selected.count { it.isSpeech })
        assertEquals(90, selected.count { !it.isSpeech })
        assertEquals("s5", selected.filter { it.isSpeech }.first().text)
        assertEquals("s34", selected.filter { it.isSpeech }.last().text)

        val indices = selected.map { events.indexOf(it) }
        assertEquals(indices.sorted(), indices)
    }

    @Test
    fun speechTextUsesNameSaysFormat() {
        assertEquals("😅 你爹说：你这手全靠运气", TalkSpeechText.format("😅", "你爹", "你这手全靠运气"))
        assertEquals(
            "😅 你爹说：你这手全靠运气",
            TalkSpeechText.normalize("😅 你爹：你这手全靠运气"),
        )
        assertEquals(
            "😅 你爹说：他说这手全靠运气",
            TalkSpeechText.normalize("😅 你爹说：他说这手全靠运气"),
        )
    }

    @Test
    fun speechAndActionLinesAreFormattedDifferently() {
        val speech = TalkEvent(1, "😎 你：这手你就是运气好", isSpeech = true)
        val action = TalkEvent(1, "大牛 弃牌")

        assertTrue(speech.promptLine().startsWith("- 💬 "))
        assertTrue(speech.promptLine().contains("这手你就是运气好"))
        assertFalse(action.promptLine().contains("💬"))
    }

    @Test
    fun interleavingOrderIsPreserved() {
        val events = mutableListOf<TalkEvent>()
        repeat(40) { index ->
            events += TalkEvent(1, "a$index")
            if (index % 2 == 0) events += TalkEvent(1, "s$index", isSpeech = true)
        }

        val selected = TalkPromptWindow.select(events, maxSpeeches = 10, maxActions = 50)

        assertEquals(10, selected.count { it.isSpeech })
        val ev = selected
        for (i in 1 until ev.size) {
            assertTrue(
                "timeline order broken at $i: ${ev[i - 1].text} -> ${ev[i].text}",
                events.indexOf(ev[i - 1]) < events.indexOf(ev[i]),
            )
        }
    }
}
