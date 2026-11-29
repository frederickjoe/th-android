package com.hfq.holdem

import com.hfq.holdem.llm.TrashTalkStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrashTalkStyleTest {

    @Test
    fun unknownStyleFallsBackToClassic() {
        assertEquals(TrashTalkStyle.CLASSIC, TrashTalkStyle.fromId(null))
        assertEquals(TrashTalkStyle.CLASSIC, TrashTalkStyle.fromId("not-a-style"))
    }

    @Test
    fun stylesHaveUniqueIdsAndPromptText() {
        val styles = TrashTalkStyle.values()
        assertEquals(styles.size, styles.map { it.id }.toSet().size)
        styles.forEach { style ->
            assertTrue("style=${style.id}", style.label.isNotBlank())
            assertTrue("style=${style.id}", style.prompt.isNotBlank())
        }
    }

    @Test
    fun zhihuStyleBansFixedOpeners() {
        val prompt = TrashTalkStyle.ZHIHU.prompt
        assertTrue("prompt should ban fixed openers", prompt.contains("不要用"))
        assertTrue("prompt should mention 固定开场", prompt.contains("固定开场"))
    }

    @Test
    fun stylePromptsStayShort() {
        TrashTalkStyle.values().forEach { style ->
            assertTrue(
                "style=${style.id} len=${style.prompt.length}",
                style.prompt.length <= 60,
            )
        }
    }
}
