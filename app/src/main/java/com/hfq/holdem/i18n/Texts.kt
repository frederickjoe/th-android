package com.hfq.holdem.i18n

import android.content.res.Resources
import androidx.annotation.StringRes

/** 非 Compose 代码（引擎日志、ViewModel、联机、LLM）取字符串的统一入口。 */
interface Texts {
    fun str(@StringRes id: Int, vararg args: Any): String
}

class ResTexts(private val resources: Resources) : Texts {
    override fun str(id: Int, vararg args: Any): String =
        if (args.isEmpty()) resources.getString(id) else resources.getString(id, *args)
}

object TextStore {
    @Volatile
    var current: Texts = FallbackTexts

    fun install(resources: Resources) {
        current = ResTexts(resources)
    }
}

/** 便捷写法：[tr]\(R.string.xxx, arg1, arg2)。 */
fun tr(@StringRes id: Int, vararg args: Any): String = TextStore.current.str(id, *args)

/**
 * 引擎日志里的结构化标记。
 *
 * 日志会写进存档，切换语言后旧日志仍是原语言，因此这里同时识别所有语言的标记，
 * 避免「换语言后旧底牌日志漏进垃圾话上下文」这类问题。
 */
object LogMarkers {
    private val holeCardMarkers = listOf("底牌", "hole cards")
    private val handStartMarkers = listOf("手开始", "starts")

    fun isHoleCardLine(text: String): Boolean = holeCardMarkers.any { text.contains(it) }

    fun isHandStartLine(text: String): Boolean = handStartMarkers.any { text.contains(it) }
}
