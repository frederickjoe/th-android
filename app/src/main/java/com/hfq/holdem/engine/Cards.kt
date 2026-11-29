package com.hfq.holdem.engine

/**
 * A card is encoded as an Int:
 * id = (rank - 2) * 4 + suit, rank in 2..14 (14 = Ace), suit in 0..3.
 */
object CardUtil {
    const val SPADE = 0
    const val HEART = 1
    const val DIAMOND = 2
    const val CLUB = 3

    fun card(rank: Int, suit: Int): Int = (rank - 2) * 4 + suit

    fun rank(id: Int): Int = id / 4 + 2

    fun suit(id: Int): Int = id % 4

    fun isRed(id: Int): Boolean = suit(id) == HEART || suit(id) == DIAMOND

    fun rankLabel(id: Int): String = when (val r = rank(id)) {
        11 -> "J"
        12 -> "Q"
        13 -> "K"
        14 -> "A"
        else -> r.toString()
    }

    fun suitSymbol(id: Int): String = when (suit(id)) {
        SPADE -> "\u2660"
        HEART -> "\u2665"
        DIAMOND -> "\u2666"
        else -> "\u2663"
    }

    fun label(id: Int): String = rankLabel(id) + suitSymbol(id)

    fun formatChips(value: Int): String {
        val negative = value < 0
        var v = if (negative) -value.toLong() else value.toLong()
        val sb = StringBuilder()
        while (v >= 1000) {
            sb.insert(0, String.format(",%03d", v % 1000))
            v /= 1000
        }
        sb.insert(0, v.toString())
        return if (negative) "-$sb" else sb.toString()
    }
}
