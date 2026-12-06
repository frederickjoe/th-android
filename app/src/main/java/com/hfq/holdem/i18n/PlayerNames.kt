package com.hfq.holdem.i18n

import com.hfq.holdem.R
import kotlin.random.Random

/**
 * 昵称留空时随机分配的默认玩家名。
 *
 * 名字跟随界面语言，避免出现「你」这种把代词当名字的写法；
 * 只用于首次进入大厅的占位，玩家随时可以改。
 */
object PlayerNames {
    private val nameRes = listOf(
        R.string.player_name_0,
        R.string.player_name_1,
        R.string.player_name_2,
        R.string.player_name_3,
        R.string.player_name_4,
        R.string.player_name_5,
        R.string.player_name_6,
        R.string.player_name_7,
        R.string.player_name_8,
        R.string.player_name_9,
    )

    /** 旧版本把「你 / You」这类代词当成默认昵称写进了偏好，升级时要换成随机名字。 */
    private val legacyPlaceholders = setOf("你", "您", "我", "玩家", "You", "Me", "Player")

    fun random(random: Random = Random.Default): String =
        tr(nameRes[random.nextInt(nameRes.size)])

    fun isLegacyPlaceholder(name: String?): Boolean =
        name.isNullOrBlank() || name.trim() in legacyPlaceholders

    /** 读取已保存昵称；空值或旧默认占位名时返回随机本地化名字。 */
    fun resolveSaved(saved: String?, random: Random = Random.Default): String =
        if (isLegacyPlaceholder(saved)) random(random) else saved!!.trim()
}
