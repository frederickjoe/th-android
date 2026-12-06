package com.hfq.holdem

import com.hfq.holdem.i18n.FallbackTexts
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 兜底文案表由 values-zh/strings.xml 生成，新增字符串时容易漏同步。
 * 这里用反射遍历 R.string，确保每个资源在纯 JVM 环境下都有非空兜底。
 */
class FallbackTextsTest {

    @Test
    fun everyStringResourceHasNonEmptyFallback() {
        val missing = R.string::class.java.declaredFields
            .filter { it.type == Int::class.javaPrimitiveType }
            .mapNotNull { field ->
                field.isAccessible = true
                val id = field.getInt(null)
                val text = FallbackTexts.str(id)
                if (text.isEmpty()) field.name else null
            }
        assertTrue("缺少兜底文案：$missing", missing.isEmpty())
    }
}
