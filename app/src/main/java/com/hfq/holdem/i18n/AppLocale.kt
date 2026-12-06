package com.hfq.holdem.i18n

import android.content.Context
import android.content.res.Configuration
import java.util.Locale

/**
 * 应用内语言设置：默认跟随系统，也可手动固定为英文或简体中文。
 *
 * 语言标签保存在 [PREFS] 的 [KEY] 里；Activity 在 [android.content.ContextWrapper.attachBaseContext]
 * 阶段用 [wrap] 包一层带 locale 的 Context，Compose 的 `stringResource` 就会读到对应语言。
 */
object AppLocale {
    const val PREFS = "holdem_lobby"
    const val KEY = "app_language"

    const val SYSTEM = "system"
    const val EN = "en"
    const val ZH = "zh"

    val options = listOf(SYSTEM, EN, ZH)

    fun savedTag(context: Context): String {
        val tag = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, SYSTEM)
        return if (tag in options) tag!! else SYSTEM
    }

    fun save(context: Context, tag: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY, tag)
            .apply()
    }

    fun wrap(base: Context): Context {
        val tag = savedTag(base)
        val locale = if (tag == SYSTEM) {
            base.resources.configuration.locales[0]
        } else {
            Locale.forLanguageTag(tag)
        }
        Locale.setDefault(locale)
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        config.setLayoutDirection(locale)
        return base.createConfigurationContext(config)
    }
}
