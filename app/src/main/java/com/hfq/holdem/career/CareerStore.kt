package com.hfq.holdem.career

import android.content.Context

/** 生涯战绩落盘：独立于整局存档，离桌/开新局都不会清掉。 */
object CareerStore {
    private const val PREFS = "holdem_lobby"
    private const val KEY = "career_stats_v1"

    fun load(context: Context): CareerStats {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, null)
        return CareerCodec.decode(raw)
    }

    fun save(context: Context, stats: CareerStats) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY, CareerCodec.encode(stats))
            .apply()
    }
}
