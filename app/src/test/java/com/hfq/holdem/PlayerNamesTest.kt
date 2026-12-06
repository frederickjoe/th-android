package com.hfq.holdem

import com.hfq.holdem.i18n.PlayerNames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerNamesTest {

    private val genericNames = setOf("你", "You", "玩家", "Player", "我", "Me")

    @Test
    fun randomNameIsAMeaningfulLocalizedName() {
        repeat(50) {
            val name = PlayerNames.random()
            assertTrue("空名字", name.isNotBlank())
            assertFalse("默认昵称不能是代词：$name", name in genericNames)
        }
    }

    @Test
    fun legacyPlaceholderNicknameIsReplaced() {
        val placeholders = listOf("你", "您", "我", "玩家", "You", "Me", "Player", "", "   ", null)
        for (legacy in placeholders) {
            val name = PlayerNames.resolveSaved(legacy)
            assertTrue("空名字", name.isNotBlank())
            assertFalse("旧占位昵称应被替换：$legacy -> $name", name in genericNames)
        }
    }

    @Test
    fun customNicknameIsKept() {
        assertEquals("Alice", PlayerNames.resolveSaved("  Alice  "))
        assertEquals("阿杰", PlayerNames.resolveSaved("阿杰"))
    }
}
