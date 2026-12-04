package com.hfq.holdem.net

/**
 * 联机座位映射：引擎里房主永远是 0 号、绝对座位不变；
 * 每个客人的界面把自己转到 0 号位（桌面上「我」永远在正下方），
 * 与单机 TableScreen 的座位布局假设保持一致。
 */
object MpSeats {

    /** 绝对座位 → 本机显示座位；-1（底池）原样返回。 */
    fun toLocal(absoluteSeat: Int, myAbsoluteSeat: Int, playerCount: Int): Int {
        if (absoluteSeat < 0) return absoluteSeat
        val n = playerCount.coerceAtLeast(1)
        return ((absoluteSeat - myAbsoluteSeat) % n + n) % n
    }

    /** 本机显示座位 → 绝对座位；-1（底池）原样返回。 */
    fun toAbsolute(localSeat: Int, myAbsoluteSeat: Int, playerCount: Int): Int {
        if (localSeat < 0) return localSeat
        val n = playerCount.coerceAtLeast(1)
        return (localSeat + myAbsoluteSeat) % n
    }
}
