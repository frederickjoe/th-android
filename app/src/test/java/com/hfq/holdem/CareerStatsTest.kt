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
        stackAtHandStart: Int = 1000,
        opponentsAtShowdown: Int = 0,
    ) = HandOutcome(
        won = true,
        netWin = net,
        grossWin = gross,
        bigBlind = bigBlind,
        showdown = showdown,
        allIn = allIn,
        holeCards = hole,
        handScore = handScore,
        stackAtHandStart = stackAtHandStart,
        opponentsAtShowdown = opponentsAtShowdown,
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
        // 单次胜利不再立刻解锁基础成就。
        assertTrue(first.unlockedNow.isEmpty())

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
        assertEquals(1, update.stats.strongHandWins)
        assertEquals(HandEvaluator.TRIPS, update.stats.bestHandCategory)
        assertTrue(update.unlockedNow.isEmpty())

        // 同样牌型但弃牌获胜：不算摊牌/强牌成就，也不累计强度统计。
        val foldUpdate = CareerProgress.apply(
            CareerStats(),
            7L,
            1,
            win(showdown = false, handScore = trips),
        )
        assertEquals(0, foldUpdate.stats.showdownWins)
        assertEquals(0, foldUpdate.stats.strongHandWins)
        assertEquals(-1, foldUpdate.stats.bestHandCategory)
        assertTrue(foldUpdate.unlockedNow.isEmpty())
    }

    @Test
    fun baselineAchievementsRequireCumulativeThresholds() {
        // 普通弃牌获胜（高张，不是空城计）：第 5 胜才解锁初战告捷。
        var foldStats = CareerStats()
        for (h in 1..10) {
            val update = CareerProgress.apply(
                foldStats,
                2L,
                h,
                win(showdown = false, hole = listOf(card("Jc"), card("Td"))),
            )
            foldStats = update.stats
            assertEquals(h == 5, update.unlockedNow.contains(Achievement.FIRST_WIN))
            assertEquals(h == 10, update.unlockedNow.contains(Achievement.FOLD_WIN))
            assertTrue(h < 5 || Achievement.FIRST_WIN.id in foldStats.unlocked)
        }
        assertEquals(10, foldStats.handsWon)
        assertEquals(10, foldStats.foldWins)

        // 普通摊牌获胜（一对，不是强牌/全下）：第 10 次摊牌获胜才解锁亮牌制胜。
        val pair = score("Th Ts 8d 5c 3s 2h 4d")
        var showdownStats = CareerStats()
        for (h in 1..10) {
            val update = CareerProgress.apply(
                showdownStats,
                3L,
                h,
                win(showdown = true, handScore = pair),
            )
            showdownStats = update.stats
            assertEquals(h >= 10, update.unlockedNow.contains(Achievement.FIRST_SHOWDOWN))
            assertFalse(update.unlockedNow.contains(Achievement.BIG_HAND))
        }
        assertEquals(10, showdownStats.showdownWins)
        assertEquals(0, showdownStats.strongHandWins)
    }

    @Test
    fun bluffWinRequiresThreeQualifyingUnpairedLowFolds() {
        var stats = CareerStats()
        for (h in 1..3) {
            val update = CareerProgress.apply(
                stats,
                4L,
                h,
                win(showdown = false, hole = listOf(card("2c"), card("Td"))),
            )
            stats = update.stats
            assertEquals(h == 3, update.unlockedNow.contains(Achievement.BLUFF_WIN))
        }
        assertEquals(3, stats.bluffWins)

        // 低对子不算空城计。
        var pairStats = CareerStats()
        for (h in 1..3) {
            val update = CareerProgress.apply(
                pairStats,
                5L,
                h,
                win(showdown = false, hole = listOf(card("5c"), card("5d"))),
            )
            pairStats = update.stats
            assertFalse(update.unlockedNow.contains(Achievement.BLUFF_WIN))
        }
        assertEquals(0, pairStats.bluffWins)

        // 含 J 以上的底牌不算空城计。
        var highStats = CareerStats()
        for (h in 1..3) {
            val update = CareerProgress.apply(
                highStats,
                6L,
                h,
                win(showdown = false, hole = listOf(card("Jc"), card("Td"))),
            )
            highStats = update.stats
            assertFalse(update.unlockedNow.contains(Achievement.BLUFF_WIN))
        }
        assertEquals(0, highStats.bluffWins)
    }

    @Test
    fun bigPotUsesFortyBigBlindThresholdAndOnlyOnWin() {
        val below = CareerProgress.apply(
            CareerStats(),
            3L,
            1,
            win(net = 399, bigBlind = 10),
        )
        assertFalse(below.unlockedNow.contains(Achievement.BIG_POT))
        assertEquals(399, below.stats.biggestNetWin)

        val atThreshold = CareerProgress.apply(
            below.stats,
            3L,
            2,
            win(net = 400, bigBlind = 10, showdown = false),
        )
        assertTrue(atThreshold.unlockedNow.contains(Achievement.BIG_POT))
        assertEquals(400, atThreshold.stats.biggestNetWin)

        val higherBlind = CareerProgress.apply(
            CareerStats(),
            4L,
            1,
            win(net = 799, bigBlind = 20),
        )
        // 40BB = 800，净赢 799 不达标。
        assertFalse(higherBlind.unlockedNow.contains(Achievement.BIG_POT))

        val atHigherBlind = CareerProgress.apply(
            higherBlind.stats,
            4L,
            2,
            win(net = 800, bigBlind = 20, showdown = false),
        )
        assertTrue(atHigherBlind.unlockedNow.contains(Achievement.BIG_POT))

        val loss = CareerProgress.apply(
            CareerStats(),
            4L,
            3,
            HandOutcome(
                won = false,
                netWin = 9999,
                grossWin = 9999,
                bigBlind = 10,
                showdown = true,
                allIn = false,
            ),
        )
        assertFalse(loss.unlockedNow.contains(Achievement.BIG_POT))
        assertEquals(0, loss.stats.biggestNetWin)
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
    fun allInWinRequiresShowdownInsteadOfFoldWin() {
        val fold = CareerProgress.apply(
            CareerStats(),
            6L,
            1,
            win(showdown = false, allIn = true),
        )
        assertEquals(0, fold.stats.allInWins)
        assertFalse(fold.unlockedNow.contains(Achievement.ALL_IN_WIN))
        assertTrue(fold.unlockedNow.contains(Achievement.ALL_IN_FOLD_WIN))

        val showdown = CareerProgress.apply(
            CareerStats(),
            6L,
            1,
            win(showdown = true, allIn = true),
        )
        assertEquals(1, showdown.stats.allInWins)
        assertTrue(showdown.unlockedNow.contains(Achievement.ALL_IN_WIN))
    }

    @Test
    fun singleAllInWinDoesNotUnlockABundle() {
        // 一次全下摊牌胜利（普通牌力、非超大底池）：只解锁全下成就本身。
        val trips = score("Qh Qs Qd 9c 5s 2h 3d")
        val showdown = CareerProgress.apply(
            CareerStats(),
            8L,
            1,
            win(
                net = 100,
                gross = 120,
                showdown = true,
                allIn = true,
                handScore = trips,
            ),
        )
        assertEquals(listOf(Achievement.ALL_IN_WIN), showdown.unlockedNow)

        // 一次全下偷池（低牌）只解锁「梭哈威慑」，不会顺带解锁其他成就。
        val fold = CareerProgress.apply(
            CareerStats(),
            8L,
            2,
            win(
                net = 5,
                gross = 5,
                showdown = false,
                allIn = true,
                hole = listOf(card("2c"), card("Td")),
            ),
        )
        assertEquals(listOf(Achievement.ALL_IN_FOLD_WIN), fold.unlockedNow)
        assertEquals(0, fold.stats.allInWins)
        assertEquals(1, fold.stats.bluffWins)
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
        assertEquals(1, u1.stats.strongHandWins)
        assertTrue(u1.unlockedNow.contains(Achievement.FULL_HOUSE))
        assertFalse(u1.unlockedNow.contains(Achievement.BIG_HAND))
        assertFalse(u1.unlockedNow.contains(Achievement.QUADS))

        val quads = score("9h 9s 9d 9c Ks 2h 3d")
        val u2 = CareerProgress.apply(
            CareerStats(),
            11L,
            1,
            win(showdown = true, handScore = quads),
        )
        assertTrue(u2.unlockedNow.contains(Achievement.QUADS))
        assertFalse(u2.unlockedNow.contains(Achievement.BIG_HAND))
        assertFalse(u2.unlockedNow.contains(Achievement.FULL_HOUSE))

        val flush = score("Ah Jh 8h 5h 2h Ks Qd")
        val u3 = CareerProgress.apply(
            CareerStats(),
            11L,
            1,
            win(showdown = true, handScore = flush),
        )
        assertEquals(HandEvaluator.FLUSH, u3.stats.bestHandCategory)
        assertEquals(1, u3.stats.strongHandWins)
        assertFalse(u3.unlockedNow.contains(Achievement.BIG_HAND))
        assertFalse(u3.unlockedNow.contains(Achievement.FIRST_SHOWDOWN))

        val pair = score("Th Ts 8d 5c 3s 2h 4d")
        val uPair = CareerProgress.apply(
            CareerStats(),
            11L,
            1,
            win(showdown = true, handScore = pair),
        )
        assertEquals(HandEvaluator.ONE_PAIR, uPair.stats.bestHandCategory)
        assertEquals(0, uPair.stats.strongHandWins)
        assertFalse(uPair.unlockedNow.contains(Achievement.BIG_HAND))

        val straightFlush = score("9h 8h 7h 6h 5h Ks Qd")
        val u4 = CareerProgress.apply(
            CareerStats(),
            11L,
            1,
            win(showdown = true, handScore = straightFlush),
        )
        assertTrue(u4.unlockedNow.contains(Achievement.STRAIGHT_FLUSH))
        assertFalse(u4.unlockedNow.contains(Achievement.BIG_HAND))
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
        assertFalse(u5.unlockedNow.contains(Achievement.BIG_HAND))
        assertEquals(HandEvaluator.STRAIGHT_FLUSH, u5.stats.bestHandCategory)
    }

    @Test
    fun bigHandUnlocksAtFiveStrongShowdownWins() {
        val trips = score("Qh Qs Qd 9c 5s 2h 3d")
        var stats = CareerStats()
        for (h in 1..5) {
            val update = CareerProgress.apply(
                stats,
                13L,
                h,
                win(showdown = true, handScore = trips),
            )
            stats = update.stats
            assertEquals(h >= 5, update.unlockedNow.contains(Achievement.BIG_HAND))
            assertEquals(h, stats.strongHandWins)
        }
        // 以普通一对获胜不累计强牌次数。
        val pair = score("Th Ts 8d 5c 3s 2h 4d")
        val afterPair = CareerProgress.apply(stats, 13L, 6, win(showdown = true, handScore = pair))
        assertEquals(5, afterPair.stats.strongHandWins)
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
        assertEquals(R.string.career_title_1, titleFor(5))
        assertEquals(R.string.career_title_2, titleFor(6))
        assertEquals(R.string.career_title_2, titleFor(11))
        assertEquals(R.string.career_title_3, titleFor(12))
        assertEquals(R.string.career_title_3, titleFor(20))
        assertEquals(R.string.career_title_4, titleFor(21))
        assertEquals(R.string.career_title_4, titleFor(29))
        assertEquals(R.string.career_title_5, titleFor(30))
        assertEquals(30, Achievement.values().size)
    }

    @Test
    fun codecRoundTripsAndToleratesBadData() {
        val stats = CareerStats(
            handsPlayed = 123,
            handsWon = 45,
            showdownWins = 20,
            foldWins = 25,
            allInWins = 4,
            bluffWins = 3,
            strongHandWins = 6,
            biggestPotWon = 3600,
            biggestNetWin = 2800,
            currentWinStreak = 3,
            bestWinStreak = 7,
            foldStreak = 2,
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
        assertEquals(0, partial.bluffWins)
        assertEquals(0, partial.strongHandWins)
        assertEquals(0, partial.foldStreak)
        assertEquals(-1, partial.bestHandCategory)
        assertEquals(setOf("first_win", "quads"), partial.unlocked)
    }

    @Test
    fun milestoneAchievementsRequireHigherTotals() {
        val hands300 = CareerProgress.apply(
            CareerStats(handsPlayed = 299),
            101L,
            1,
            loss(),
        )
        assertTrue(hands300.unlockedNow.contains(Achievement.HANDS_300))

        val wins49 = CareerProgress.apply(
            CareerStats(handsWon = 48),
            102L,
            1,
            win(showdown = false, hole = listOf(card("Jc"), card("Td"))),
        )
        assertFalse(wins49.unlockedNow.contains(Achievement.WINS_50))
        val wins50 = CareerProgress.apply(
            wins49.stats,
            102L,
            2,
            win(showdown = false, hole = listOf(card("Jc"), card("Td"))),
        )
        assertTrue(wins50.unlockedNow.contains(Achievement.WINS_50))

        val showdown25 = CareerProgress.apply(
            CareerStats(showdownWins = 24),
            103L,
            1,
            win(showdown = true, handScore = score("Th Ts 8d 5c 3s 2h 4d")),
        )
        assertTrue(showdown25.unlockedNow.contains(Achievement.SHOWDOWN_25))

        val fold30 = CareerProgress.apply(
            CareerStats(foldWins = 29),
            104L,
            1,
            win(showdown = false, hole = listOf(card("Jc"), card("Td"))),
        )
        assertTrue(fold30.unlockedNow.contains(Achievement.FOLD_WIN_30))

        var streakStats = CareerStats()
        for (h in 1..10) {
            val u = CareerProgress.apply(
                streakStats,
                105L,
                h,
                win(showdown = false, hole = listOf(card("Jc"), card("Td"))),
            )
            streakStats = u.stats
            assertEquals(h == 10, u.unlockedNow.contains(Achievement.STREAK_10))
        }

        val game49 = CareerProgress.apply(CareerStats(), 106L, 49, loss())
        assertFalse(game49.unlockedNow.contains(Achievement.SINGLE_GAME_50))
        val game50 = CareerProgress.apply(game49.stats, 106L, 50, loss())
        assertTrue(game50.unlockedNow.contains(Achievement.SINGLE_GAME_50))
    }

    @Test
    fun hundredBigBlindPotAndShortStackComeback() {
        val below100bb = CareerProgress.apply(
            CareerStats(),
            111L,
            1,
            win(net = 999, bigBlind = 10),
        )
        assertFalse(below100bb.unlockedNow.contains(Achievement.BIG_POT_100))
        val at100bb = CareerProgress.apply(
            below100bb.stats,
            111L,
            2,
            win(net = 1000, bigBlind = 10, showdown = false),
        )
        assertTrue(at100bb.unlockedNow.contains(Achievement.BIG_POT_100))
        assertTrue(Achievement.BIG_POT.id in at100bb.stats.unlocked)

        val short = CareerProgress.apply(
            CareerStats(),
            112L,
            1,
            win(showdown = false, net = 30, stackAtHandStart = 50),
        )
        assertTrue(short.unlockedNow.contains(Achievement.COMEBACK_SHORT))
        val normalStack = CareerProgress.apply(
            CareerStats(),
            112L,
            1,
            win(showdown = false, net = 30, stackAtHandStart = 51),
        )
        assertFalse(normalStack.unlockedNow.contains(Achievement.COMEBACK_SHORT))
    }

    @Test
    fun straightAndFlushAchievementsAreExactCategories() {
        val straight = score("9h 8s 7d 6c 5s Ah Kd")
        val straightWin = CareerProgress.apply(
            CareerStats(),
            113L,
            1,
            win(showdown = true, handScore = straight),
        )
        assertTrue(straightWin.unlockedNow.contains(Achievement.STRAIGHT_WIN))
        assertFalse(straightWin.unlockedNow.contains(Achievement.FLUSH_WIN))

        val flush = score("Ah Jh 8h 5h 2h Ks Qd")
        val flushWin = CareerProgress.apply(
            CareerStats(),
            113L,
            1,
            win(showdown = true, handScore = flush),
        )
        assertTrue(flushWin.unlockedNow.contains(Achievement.FLUSH_WIN))
        assertFalse(flushWin.unlockedNow.contains(Achievement.STRAIGHT_WIN))
    }

    @Test
    fun foldStreakResetsOnOtherResults() {
        var stats = CareerStats()
        val holes = listOf(card("Jc"), card("Td"))
        stats = CareerProgress.apply(stats, 114L, 1, win(showdown = false, hole = holes)).stats
        stats = CareerProgress.apply(stats, 114L, 2, win(showdown = false, hole = holes)).stats
        // 摊牌胜利中断连续偷池，但不影响总胜场。
        val showdown = CareerProgress.apply(
            stats,
            114L,
            3,
            win(showdown = true, hole = holes, handScore = score("Th Ts 8d 5c 3s 2h 4d")),
        )
        assertEquals(0, showdown.stats.foldStreak)
        stats = CareerProgress.apply(showdown.stats, 114L, 4, loss()).stats
        stats = CareerProgress.apply(stats, 114L, 5, win(showdown = false, hole = holes)).stats
        stats = CareerProgress.apply(stats, 114L, 6, win(showdown = false, hole = holes)).stats
        assertEquals(2, stats.foldStreak)
        assertFalse(Achievement.FOLD_STREAK_3.id in stats.unlocked)
        val third = CareerProgress.apply(stats, 114L, 7, win(showdown = false, hole = holes))
        assertEquals(3, third.stats.foldStreak)
        assertTrue(third.unlockedNow.contains(Achievement.FOLD_STREAK_3))
    }

    @Test
    fun holeCardAndMultiwayAchievements() {
        val pairScore = score("Th Ts 8d 5c 3s 2h 4d")
        val pair = CareerProgress.apply(
            CareerStats(),
            115L,
            1,
            win(showdown = true, hole = listOf(card("9c"), card("9d")), handScore = pairScore),
        )
        assertTrue(pair.unlockedNow.contains(Achievement.POCKET_PAIR_WIN))
        assertFalse(pair.unlockedNow.contains(Achievement.POCKET_ACES_WIN))
        assertFalse(pair.unlockedNow.contains(Achievement.SUITED_WIN))

        val acesShowdown = CareerProgress.apply(
            CareerStats(),
            115L,
            1,
            win(showdown = true, hole = listOf(card("As"), card("Ah")), handScore = pairScore),
        )
        assertTrue(acesShowdown.unlockedNow.contains(Achievement.POCKET_PAIR_WIN))
        assertTrue(acesShowdown.unlockedNow.contains(Achievement.POCKET_ACES_WIN))
        assertFalse(acesShowdown.unlockedNow.contains(Achievement.SUITED_WIN))

        val acesFold = CareerProgress.apply(
            CareerStats(),
            115L,
            1,
            win(showdown = false, hole = listOf(card("As"), card("Ah"))),
        )
        assertTrue(acesFold.unlockedNow.contains(Achievement.POCKET_ACES_WIN))
        assertFalse(acesFold.unlockedNow.contains(Achievement.POCKET_PAIR_WIN))

        val suited = CareerProgress.apply(
            CareerStats(),
            115L,
            1,
            win(showdown = true, hole = listOf(card("As"), card("Ks")), handScore = pairScore),
        )
        assertTrue(suited.unlockedNow.contains(Achievement.SUITED_WIN))
        assertFalse(suited.unlockedNow.contains(Achievement.POCKET_PAIR_WIN))

        val suitedFold = CareerProgress.apply(
            CareerStats(),
            115L,
            1,
            win(showdown = false, hole = listOf(card("As"), card("Ks"))),
        )
        assertFalse(suitedFold.unlockedNow.contains(Achievement.SUITED_WIN))

        val three = CareerProgress.apply(
            CareerStats(),
            115L,
            1,
            win(showdown = true, handScore = pairScore, opponentsAtShowdown = 3),
        )
        assertTrue(three.unlockedNow.contains(Achievement.MULTIWAY_SHOWDOWN))
        val two = CareerProgress.apply(
            CareerStats(),
            115L,
            1,
            win(showdown = true, handScore = pairScore, opponentsAtShowdown = 2),
        )
        assertFalse(two.unlockedNow.contains(Achievement.MULTIWAY_SHOWDOWN))
        val multiwayFold = CareerProgress.apply(
            CareerStats(),
            115L,
            1,
            win(showdown = false, opponentsAtShowdown = 5),
        )
        assertFalse(multiwayFold.unlockedNow.contains(Achievement.MULTIWAY_SHOWDOWN))
    }
}
