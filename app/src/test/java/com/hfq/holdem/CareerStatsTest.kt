package com.hfq.holdem

import com.hfq.holdem.career.Achievement
import com.hfq.holdem.career.CareerCodec
import com.hfq.holdem.career.CareerProgress
import com.hfq.holdem.career.CareerStats
import com.hfq.holdem.career.HandOutcome
import com.hfq.holdem.engine.CardUtil
import com.hfq.holdem.engine.HandEvaluator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CareerStatsTest {

    private fun card(text: String): Int {
        val rank = when (text[0]) {
            'A' -> 14
            'K' -> 13
            'Q' -> 12
            'J' -> 11
            'T' -> 10
            else -> text[0] - '0'
        }
        val suit = when (text[1]) {
            's' -> CardUtil.SPADE
            'h' -> CardUtil.HEART
            'd' -> CardUtil.DIAMOND
            else -> CardUtil.CLUB
        }
        return CardUtil.card(rank, suit)
    }

    private fun hand(text: String): IntArray = text.trim().split(" ").map(::card).toIntArray()

    private fun score(text: String): Int = HandEvaluator.score(hand(text))

    private fun win(
        net: Int = 20,
        gross: Int = 30,
        showdown: Boolean = true,
        allIn: Boolean = false,
        hole: List<Int> = listOf(card("Ah"), card("Kd")),
        handScore: Int? = null,
        bigBlind: Int = 10,
    ) = HandOutcome(
        won = true,
        netWin = net,
        grossWin = gross,
        bigBlind = bigBlind,
        showdown = showdown,
        allIn = allIn,
        holeCards = hole,
        handScore = handScore,
    )

    private fun loss() = HandOutcome(
        won = false,
        netWin = -20,
        grossWin = 0,
        bigBlind = 10,
        showdown = false,
        allIn = false,
        holeCards = listOf(card("7c"), card("2d")),
    )

    @Test
    fun lossCountsHandAndResetsStreak() {
        val first = CareerProgress.apply(CareerStats(), 1L, 1, win(showdown = false))
        assertEquals(1, first.stats.handsPlayed)
        assertEquals(1, first.stats.handsWon)
        assertEquals(1, first.stats.currentWinStreak)
        assertTrue(first.unlockedNow.contains(Achievement.FIRST_WIN))

        val second = CareerProgress.apply(first.stats, 1L, 2, loss())
        assertEquals(2, second.stats.handsPlayed)
        assertEquals(1, second.stats.handsWon)
        assertEquals(0, second.stats.currentWinStreak)
        assertEquals(1, second.stats.bestWinStreak)
        assertTrue(second.unlockedNow.isEmpty())
        assertEquals(0.5f, second.stats.winRate, 0.0001f)
    }

    @Test
    fun showdownWinTracksShowdownAndHandStrength() {
        val trips = score("Qh Qs Qd 9c 5s 2h 3d")
        val update = CareerProgress.apply(
            CareerStats(),
            7L,
            1,
            win(showdown = true, handScore = trips),
        )
        assertEquals(1, update.stats.showdownWins)
        assertEquals(0, update.stats.foldWins)
        assertEquals(HandEvaluator.TRIPS, update.stats.bestHandCategory)
        assertTrue(update.unlockedNow.contains(Achievement.FIRST_SHOWDOWN))
        assertTrue(update.unlockedNow.contains(Achievement.BIG_HAND))
        assertFalse(update.unlockedNow.contains(Achievement.FULL_HOUSE))
        assertFalse(update.unlockedNow.contains(Achievement.FOLD_WIN))

        // 同样牌型但弃牌获胜：不算摊牌成就。
        val foldUpdate = CareerProgress.apply(
            CareerStats(),
            7L,
            1,
            win(showdown = false, handScore = trips),
        )
        assertEquals(0, foldUpdate.stats.showdownWins)
        // 没摊牌时手牌强度不参与统计。
        assertEquals(-1, foldUpdate.stats.bestHandCategory)
        assertFalse(foldUpdate.unlockedNow.contains(Achievement.BIG_HAND))
        assertTrue(foldUpdate.unlockedNow.contains(Achievement.FOLD_WIN))
    }

    @Test
    fun foldWinAndBluffConditions() {
        val low = CareerProgress.apply(
            CareerStats(),
            2L,
            1,
            win(showdown = false, hole = listOf(card("2c"), card("Td"))),
        )
        assertTrue(low.unlockedNow.contains(Achievement.FOLD_WIN))
        assertTrue(low.unlockedNow.contains(Achievement.BLUFF_WIN))

        val high = CareerProgress.apply(
            CareerStats(),
            2L,
            1,
            win(showdown = false, hole = listOf(card("Jc"), card("Td"))),
        )
        assertTrue(high.unlockedNow.contains(Achievement.FOLD_WIN))
        assertFalse(high.unlockedNow.contains(Achievement.BLUFF_WIN))
    }

    @Test
    fun bigPotUsesBigBlindThresholdAndOnlyOnWin() {
        val below = CareerProgress.apply(
            CareerStats(),
            3L,
            1,
            win(net = 199, bigBlind = 10),
        )
        assertFalse(below.unlockedNow.contains(Achievement.BIG_POT))
        assertEquals(199, below.stats.biggestNetWin)

        val atThreshold = CareerProgress.apply(
            below.stats,
            3L,
            2,
            win(net = 200, bigBlind = 10, showdown = false),
        )
        assertTrue(atThreshold.unlockedNow.contains(Achievement.BIG_POT))
        assertEquals(200, atThreshold.stats.biggestNetWin)

        val higherBlind = CareerProgress.apply(
            CareerStats(),
            4L,
            1,
            win(net = 300, bigBlind = 20),
        )
        // 20BB = 400，净赢 300 不达标。
        assertFalse(higherBlind.unlockedNow.contains(Achievement.BIG_POT))
    }

    @Test
    fun biggestPotAndNetIgnoreLosses() {
        val start = CareerStats(biggestPotWon = 100, biggestNetWin = 80)
        val loss = CareerProgress.apply(
            start,
            5L,
            1,
            HandOutcome(
                won = false,
                netWin = 500,
                grossWin = 500,
                bigBlind = 10,
                showdown = true,
                allIn = false,
            ),
        )
        assertEquals(100, loss.stats.biggestPotWon)
        assertEquals(80, loss.stats.biggestNetWin)
        assertEquals(0, loss.stats.currentWinStreak)
    }

    @Test
    fun allInWinUnlocksEvenWhenOpponentsFold() {
        val update = CareerProgress.apply(
            CareerStats(),
            6L,
            1,
            win(showdown = false, allIn = true),
        )
        assertTrue(update.unlockedNow.contains(Achievement.ALL_IN_WIN))
        assertEquals(1, update.stats.allInWins)
    }

    @Test
    fun winStreakUnlocksAtThreeAndFive() {
        var stats = CareerStats()
        val unlockedAt3 = mutableListOf<Achievement>()
        for (h in 1..5) {
            val u = CareerProgress.apply(stats, 9L, h, win(showdown = false))
            stats = u.stats
            if (h == 2) assertFalse(u.unlockedNow.contains(Achievement.STREAK_3))
            if (h == 3) unlockedAt3 += u.unlockedNow.filter {
                it == Achievement.STREAK_3 || it == Achievement.STREAK_5
            }
            if (h == 4) assertFalse(u.unlockedNow.contains(Achievement.STREAK_5))
            if (h == 5) {
                assertTrue(u.unlockedNow.contains(Achievement.STREAK_5))
                assertEquals(5, u.stats.bestWinStreak)
            }
        }
        assertEquals(listOf(Achievement.STREAK_3), unlockedAt3)
    }

    @Test
    fun showdownCategoriesUnlockExactAchievements() {
        val fullHouse = score("Kh Ks Kd 2c 2s 7h 8d")
        val u1 = CareerProgress.apply(
            CareerStats(),
            11L,
            1,
            win(showdown = true, handScore = fullHouse),
        )
        assertEquals(HandEvaluator.FULL_HOUSE, u1.stats.bestHandCategory)
        assertTrue(u1.unlockedNow.contains(Achievement.FULL_HOUSE))
        assertTrue(u1.unlockedNow.contains(Achievement.BIG_HAND))
        assertFalse(u1.unlockedNow.contains(Achievement.QUADS))

        val quads = score("9h 9s 9d 9c Ks 2h 3d")
        val u2 = CareerProgress.apply(
            CareerStats(),
            11L,
            1,
            win(showdown = true, handScore = quads),
        )
        assertTrue(u2.unlockedNow.contains(Achievement.QUADS))
        assertTrue(u2.unlockedNow.contains(Achievement.BIG_HAND))
        assertFalse(u2.unlockedNow.contains(Achievement.FULL_HOUSE))

        val flush = score("Ah Jh 8h 5h 2h Ks Qd")
        val u3 = CareerProgress.apply(
            CareerStats(),
            11L,
            1,
            win(showdown = true, handScore = flush),
        )
        assertEquals(HandEvaluator.FLUSH, u3.stats.bestHandCategory)
        assertTrue(u3.unlockedNow.contains(Achievement.BIG_HAND))
        assertTrue(u3.unlockedNow.contains(Achievement.FIRST_SHOWDOWN))

        val pair = score("Th Ts 8d 5c 3s 2h 4d")
        val uPair = CareerProgress.apply(
            CareerStats(),
            11L,
            1,
            win(showdown = true, handScore = pair),
        )
        assertEquals(HandEvaluator.ONE_PAIR, uPair.stats.bestHandCategory)
        assertFalse(uPair.unlockedNow.contains(Achievement.BIG_HAND))

        val straightFlush = score("9h 8h 7h 6h 5h Ks Qd")
        val u4 = CareerProgress.apply(
            CareerStats(),
            11L,
            1,
            win(showdown = true, handScore = straightFlush),
        )
        assertTrue(u4.unlockedNow.contains(Achievement.STRAIGHT_FLUSH))
        assertTrue(u4.unlockedNow.contains(Achievement.BIG_HAND))
        assertFalse(u4.unlockedNow.contains(Achievement.ROYAL_FLUSH))

        val royal = score("As Ks Qs Js Ts 2h 3d")
        val u5 = CareerProgress.apply(
            CareerStats(),
            11L,
            1,
            win(showdown = true, handScore = royal),
        )
        assertTrue(u5.unlockedNow.contains(Achievement.STRAIGHT_FLUSH))
        assertTrue(u5.unlockedNow.contains(Achievement.ROYAL_FLUSH))
        assertEquals(HandEvaluator.STRAIGHT_FLUSH, u5.stats.bestHandCategory)
    }

    @Test
    fun hundredHandsUnlocksExactlyAtHundred() {
        val start = CareerStats(
            handsPlayed = 98,
            lastGameSeed = 12L,
            lastHandNumber = 98,
        )
        val at99 = CareerProgress.apply(start, 12L, 99, loss())
        assertFalse(at99.unlockedNow.contains(Achievement.HANDS_100))
        val at100 = CareerProgress.apply(at99.stats, 12L, 100, loss())
        assertTrue(at100.unlockedNow.contains(Achievement.HANDS_100))
        assertEquals(100, at100.stats.handsPlayed)
    }

    @Test
    fun rewindSameHandIsNotCountedTwice() {
        val first = CareerProgress.apply(CareerStats(), 42L, 5, win(showdown = false))
        assertEquals(1, first.stats.handsPlayed)

        val replay = CareerProgress.apply(
            first.stats,
            42L,
            5,
            win(showdown = true, handScore = score("As Ks Qs Js Ts 2h 3d")),
        )
        assertEquals(first.stats, replay.stats)
        assertTrue(replay.unlockedNow.isEmpty())

        val oldHand = CareerProgress.apply(first.stats, 42L, 4, loss())
        assertEquals(first.stats, oldHand.stats)
        assertTrue(oldHand.unlockedNow.isEmpty())

        val nextHand = CareerProgress.apply(first.stats, 42L, 6, loss())
        assertEquals(2, nextHand.stats.handsPlayed)
        assertEquals(6, nextHand.stats.lastHandNumber)

        // 新的一局（新种子）手号从 1 重新开始，应正常计入。
        val newGame = CareerProgress.apply(first.stats, 43L, 1, loss())
        assertEquals(2, newGame.stats.handsPlayed)
        assertEquals(43L, newGame.stats.lastGameSeed)
        assertEquals(1, newGame.stats.lastHandNumber)
    }

    @Test
    fun titlesFollowUnlockedCount() {
        val ids = Achievement.values().map { it.id }
        fun titleFor(count: Int) = CareerStats(unlocked = ids.take(count).toSet()).titleRes
        assertEquals(R.string.career_title_0, titleFor(0))
        assertEquals(R.string.career_title_1, titleFor(1))
        assertEquals(R.string.career_title_1, titleFor(3))
        assertEquals(R.string.career_title_2, titleFor(4))
        assertEquals(R.string.career_title_3, titleFor(8))
        assertEquals(R.string.career_title_4, titleFor(11))
        assertEquals(R.string.career_title_5, titleFor(14))
        assertEquals(14, Achievement.values().size)
    }

    @Test
    fun codecRoundTripsAndToleratesBadData() {
        val stats = CareerStats(
            handsPlayed = 123,
            handsWon = 45,
            showdownWins = 20,
            foldWins = 25,
            allInWins = 4,
            biggestPotWon = 3600,
            biggestNetWin = 2800,
            currentWinStreak = 3,
            bestWinStreak = 7,
            bestHandCategory = HandEvaluator.STRAIGHT_FLUSH,
            unlocked = setOf(
                Achievement.FIRST_WIN.id,
                Achievement.FULL_HOUSE.id,
                Achievement.ROYAL_FLUSH.id,
            ),
            lastGameSeed = 9876543210123L,
            lastHandNumber = 88,
        )
        val decoded = CareerCodec.decode(CareerCodec.encode(stats))
        assertEquals(stats, decoded)

        assertEquals(CareerStats(), CareerCodec.decode(null))
        assertEquals(CareerStats(), CareerCodec.decode(""))
        assertEquals(CareerStats(), CareerCodec.decode("{broken"))
        assertEquals(CareerStats(), CareerCodec.decode("{}"))

        val partial = CareerCodec.decode(
            """{"handsPlayed":-5,"handsWon":2,"unlocked":["first_win","unknown_id","quads"],"bestHandCategory":-9}""",
        )
        assertEquals(0, partial.handsPlayed)
        assertEquals(2, partial.handsWon)
        assertEquals(-1, partial.bestHandCategory)
        assertEquals(setOf("first_win", "quads"), partial.unlocked)
    }
}
