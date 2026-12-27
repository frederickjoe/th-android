package com.hfq.holdem.career

import androidx.annotation.StringRes
import com.hfq.holdem.R
import com.hfq.holdem.engine.HandEvaluator
import org.json.JSONArray
import org.json.JSONObject

/**
 * 生涯战绩（跨牌局累计，保存在 `holdem_lobby` 的 `career_stats_v1`）。
 *
 * 只统计真人实际参与发牌的手牌；观战局、联机对局不写入。
 */
data class CareerStats(
    val handsPlayed: Int = 0,
    val handsWon: Int = 0,
    val showdownWins: Int = 0,
    val foldWins: Int = 0,
    /** 全下并在摊牌中赢下底池的次数（全下后对手全弃不算）。 */
    val allInWins: Int = 0,
    /** 用两张点数不超过 10 的非对子底牌偷池成功的次数。 */
    val bluffWins: Int = 0,
    /** 在摊牌中以三条或更强牌型获胜的次数。 */
    val strongHandWins: Int = 0,
    val biggestPotWon: Int = 0,
    val biggestNetWin: Int = 0,
    val currentWinStreak: Int = 0,
    val bestWinStreak: Int = 0,
    /** 当前连续靠对手弃牌获胜的手数（非偷池获胜或输牌清零）。 */
    val foldStreak: Int = 0,
    /** 摊牌亮牌中见过的最强牌型（[HandEvaluator] 分类，-1 表示还没有摊牌记录）。 */
    val bestHandCategory: Int = -1,
    /** 已解锁的成就 id。 */
    val unlocked: Set<String> = emptySet(),
    /** 最近计入过的一局种子与手号，防止时光机回退同一手被重复计数/重复解锁。 */
    val lastGameSeed: Long = 0L,
    val lastHandNumber: Int = 0,
) {
    val winRate: Float
        get() = if (handsPlayed > 0) handsWon.toFloat() / handsPlayed else 0f

    val unlockedCount: Int
        get() = Achievement.values().count { it.id in unlocked }

    /** 按成就数量划分的趣味称号。 */
    @get:StringRes
    val titleRes: Int
        get() {
            val total = Achievement.values().size.coerceAtLeast(1)
            return when {
                unlockedCount >= total -> R.string.career_title_5
                unlockedCount * 100 >= total * 70 -> R.string.career_title_4
                unlockedCount * 100 >= total * 40 -> R.string.career_title_3
                unlockedCount * 100 >= total * 20 -> R.string.career_title_2
                unlockedCount >= 1 -> R.string.career_title_1
                else -> R.string.career_title_0
            }
        }
}

/** 一手牌的结算摘要，交给 [CareerProgress.apply] 更新战绩与成就。 */
data class HandOutcome(
    val won: Boolean,
    /** 本手净输赢（以手牌开始前筹码为基准）。 */
    val netWin: Int,
    /** 赢家从底池收到的毛额。 */
    val grossWin: Int,
    val bigBlind: Int,
    /** 是否在摊牌中亮牌（弃牌结束为 false）。 */
    val showdown: Boolean,
    /** 真人是否以全下状态结束本手。 */
    val allIn: Boolean,
    /** 真人底牌（两张）。 */
    val holeCards: List<Int> = emptyList(),
    /** 摊牌时真人 7 张牌的最佳牌型分；未摊牌为 null。 */
    val handScore: Int? = null,
    /** 本手开始前真人的筹码量（用于背水一战等条件）。 */
    val stackAtHandStart: Int = 1000,
    /** 摊牌时仍在局的其他玩家数量（不含真人）。 */
    val opponentsAtShowdown: Int = 0,
)

enum class Achievement(
    val id: String,
    val icon: String,
    @StringRes val titleRes: Int,
    @StringRes val descRes: Int,
) {
    FIRST_WIN(
        "first_win", "\uD83C\uDF89",
        R.string.achv_first_win_title, R.string.achv_first_win_desc,
    ),
    FIRST_SHOWDOWN(
        "first_showdown", "\uD83C\uDCCF",
        R.string.achv_first_showdown_title, R.string.achv_first_showdown_desc,
    ),
    FOLD_WIN(
        "fold_win", "\uD83D\uDDE1\uFE0F",
        R.string.achv_fold_win_title, R.string.achv_fold_win_desc,
    ),
    STREAK_3(
        "streak_3", "\uD83D\uDD25",
        R.string.achv_streak_3_title, R.string.achv_streak_3_desc,
    ),
    STREAK_5(
        "streak_5", "\u26A1",
        R.string.achv_streak_5_title, R.string.achv_streak_5_desc,
    ),
    ALL_IN_WIN(
        "all_in_win", "\uD83D\uDE80",
        R.string.achv_all_in_win_title, R.string.achv_all_in_win_desc,
    ),
    BIG_POT(
        "big_pot", "\uD83D\uDCB0",
        R.string.achv_big_pot_title, R.string.achv_big_pot_desc,
    ),
    BLUFF_WIN(
        "bluff_win", "\uD83C\uDFAD",
        R.string.achv_bluff_win_title, R.string.achv_bluff_win_desc,
    ),
    BIG_HAND(
        "big_hand", "\uD83C\uDFC6",
        R.string.achv_big_hand_title, R.string.achv_big_hand_desc,
    ),
    FULL_HOUSE(
        "full_house", "\uD83C\uDFE0",
        R.string.achv_full_house_title, R.string.achv_full_house_desc,
    ),
    QUADS(
        "quads", "\uD83D\uDC8E",
        R.string.achv_quads_title, R.string.achv_quads_desc,
    ),
    STRAIGHT_FLUSH(
        "straight_flush", "\uD83C\uDF08",
        R.string.achv_straight_flush_title, R.string.achv_straight_flush_desc,
    ),
    ROYAL_FLUSH(
        "royal_flush", "\uD83D\uDC51",
        R.string.achv_royal_flush_title, R.string.achv_royal_flush_desc,
    ),
    HANDS_100(
        "hands_100", "\uD83D\uDEE1\uFE0F",
        R.string.achv_hands_100_title, R.string.achv_hands_100_desc,
    ),
    HANDS_300(
        "hands_300", "\uD83E\uDD4B",
        R.string.achv_hands_300_title, R.string.achv_hands_300_desc,
    ),
    WINS_50(
        "wins_50", "\uD83C\uDFC5",
        R.string.achv_wins_50_title, R.string.achv_wins_50_desc,
    ),
    SHOWDOWN_25(
        "showdown_25", "\u2694\uFE0F",
        R.string.achv_showdown_25_title, R.string.achv_showdown_25_desc,
    ),
    FOLD_WIN_30(
        "fold_win_30", "\uD83C\uDF2A",
        R.string.achv_fold_win_30_title, R.string.achv_fold_win_30_desc,
    ),
    STREAK_10(
        "streak_10", "\uD83D\uDCAB",
        R.string.achv_streak_10_title, R.string.achv_streak_10_desc,
    ),
    BIG_POT_100(
        "big_pot_100", "\uD83D\uDC0B",
        R.string.achv_big_pot_100_title, R.string.achv_big_pot_100_desc,
    ),
    COMEBACK_SHORT(
        "comeback_short", "\uD83E\uDE96",
        R.string.achv_comeback_short_title, R.string.achv_comeback_short_desc,
    ),
    ALL_IN_FOLD_WIN(
        "all_in_fold_win", "\uD83D\uDC3A",
        R.string.achv_all_in_fold_win_title, R.string.achv_all_in_fold_win_desc,
    ),
    STRAIGHT_WIN(
        "straight_win", "\uD83E\uDE9C",
        R.string.achv_straight_win_title, R.string.achv_straight_win_desc,
    ),
    FLUSH_WIN(
        "flush_win", "\uD83C\uDF0A",
        R.string.achv_flush_win_title, R.string.achv_flush_win_desc,
    ),
    FOLD_STREAK_3(
        "fold_streak_3", "\uD83E\uDD77",
        R.string.achv_fold_streak_3_title, R.string.achv_fold_streak_3_desc,
    ),
    POCKET_PAIR_WIN(
        "pocket_pair_win", "\uD83C\uDFAF",
        R.string.achv_pocket_pair_win_title, R.string.achv_pocket_pair_win_desc,
    ),
    SUITED_WIN(
        "suited_win", "\uD83C\uDF40",
        R.string.achv_suited_win_title, R.string.achv_suited_win_desc,
    ),
    POCKET_ACES_WIN(
        "pocket_aces_win", "\uD83E\uDD85",
        R.string.achv_pocket_aces_win_title, R.string.achv_pocket_aces_win_desc,
    ),
    MULTIWAY_SHOWDOWN(
        "multiway_showdown", "\uD83D\uDC09",
        R.string.achv_multiway_showdown_title, R.string.achv_multiway_showdown_desc,
    ),
    SINGLE_GAME_50(
        "single_game_50", "\uD83E\uDDED",
        R.string.achv_single_game_50_title, R.string.achv_single_game_50_desc,
    );

    companion object {
        fun fromId(id: String): Achievement? = values().firstOrNull { it.id == id }
    }
}

data class CareerUpdate(
    val stats: CareerStats,
    val unlockedNow: List<Achievement>,
)

/** 纯函数：累计战绩并判断新解锁的成就，便于单元测试。 */
object CareerProgress {
    fun apply(
        stats: CareerStats,
        gameSeed: Long,
        handNumber: Int,
        outcome: HandOutcome,
    ): CareerUpdate {
        // 时光机回退后重玩同一局已经计过的手牌：不重复累计、不重复解锁。
        if (gameSeed == stats.lastGameSeed && handNumber <= stats.lastHandNumber) {
            return CareerUpdate(stats, emptyList())
        }
        val won = outcome.won
        val played = stats.handsPlayed + 1
        val handsWon = stats.handsWon + if (won) 1 else 0
        val showdownWin = won && outcome.showdown
        val foldWin = won && !outcome.showdown
        val showdownWins = stats.showdownWins + if (showdownWin) 1 else 0
        val foldWins = stats.foldWins + if (foldWin) 1 else 0
        // 全下成就要求被跟注并摊牌赢牌，全下偷池（对手全弃）不算。
        val allInWins = stats.allInWins +
            if (won && outcome.allIn && outcome.showdown) 1 else 0
        val currentStreak = if (won) stats.currentWinStreak + 1 else 0
        val bestStreak = maxOf(stats.bestWinStreak, currentStreak)
        val foldStreak = if (foldWin) stats.foldStreak + 1 else 0
        val netWin = if (won) outcome.netWin.coerceAtLeast(0) else 0
        val grossWin = if (won) outcome.grossWin.coerceAtLeast(0) else 0
        val biggestPot = maxOf(stats.biggestPotWon, grossWin)
        val biggestNet = maxOf(stats.biggestNetWin, netWin)

        val score = outcome.handScore?.takeIf { outcome.showdown }
        val category = score?.let { HandEvaluator.category(it) } ?: -1
        val bestCategory = maxOf(stats.bestHandCategory, category)
        val royalFlush = score != null &&
            category == HandEvaluator.STRAIGHT_FLUSH &&
            ((score ushr 16) and 0xF) == 14

        val strongHandWin = showdownWin && category >= HandEvaluator.TRIPS
        val strongHandWins = stats.strongHandWins + if (strongHandWin) 1 else 0
        val holes = outcome.holeCards
        val validHole = holes.size == 2 && holes[0] >= 0 && holes[1] >= 0
        val r0 = if (validHole) holes[0] / 4 + 2 else -1
        val r1 = if (validHole) holes[1] / 4 + 2 else -1
        val pocketPair = validHole && r0 == r1
        val pocketAces = validHole && r0 == 14 && r1 == 14
        val suited = validHole && holes[0] != holes[1] && holes[0] % 4 == holes[1] % 4
        val bluffWin = foldWin && validHole && r0 <= 10 && r1 <= 10 && r0 != r1
        val bluffWins = stats.bluffWins + if (bluffWin) 1 else 0
        val bigBlind = outcome.bigBlind.coerceAtLeast(1)

        val unlocked = stats.unlocked.toMutableSet()
        val newly = mutableListOf<Achievement>()
        fun unlock(achievement: Achievement, condition: Boolean) {
            if (condition && unlocked.add(achievement.id)) newly += achievement
        }

        // 基础成就都要累计到一定次数；单次事件最多触发少数几个专属成就，避免一穿多。
        unlock(Achievement.FIRST_WIN, handsWon >= 5)
        unlock(Achievement.FIRST_SHOWDOWN, showdownWins >= 10)
        unlock(Achievement.FOLD_WIN, foldWins >= 10)
        unlock(Achievement.STREAK_3, bestStreak >= 3)
        unlock(Achievement.STREAK_5, bestStreak >= 5)
        unlock(Achievement.ALL_IN_WIN, allInWins >= 1)
        unlock(Achievement.BIG_POT, won && netWin >= bigBlind * 40)
        unlock(Achievement.BLUFF_WIN, bluffWins >= 3)
        unlock(Achievement.BIG_HAND, strongHandWins >= 5)
        unlock(Achievement.FULL_HOUSE, showdownWin && category == HandEvaluator.FULL_HOUSE)
        unlock(Achievement.QUADS, showdownWin && category == HandEvaluator.QUADS)
        unlock(
            Achievement.STRAIGHT_FLUSH,
            showdownWin && category == HandEvaluator.STRAIGHT_FLUSH,
        )
        unlock(Achievement.ROYAL_FLUSH, showdownWin && royalFlush)
        unlock(Achievement.HANDS_100, played >= 100)
        unlock(Achievement.HANDS_300, played >= 300)
        unlock(Achievement.WINS_50, handsWon >= 50)
        unlock(Achievement.SHOWDOWN_25, showdownWins >= 25)
        unlock(Achievement.FOLD_WIN_30, foldWins >= 30)
        unlock(Achievement.STREAK_10, bestStreak >= 10)
        unlock(Achievement.BIG_POT_100, won && netWin >= bigBlind * 100)
        unlock(
            Achievement.COMEBACK_SHORT,
            won && outcome.stackAtHandStart >= 0 &&
                outcome.stackAtHandStart <= bigBlind * 5,
        )
        unlock(Achievement.ALL_IN_FOLD_WIN, won && outcome.allIn && !outcome.showdown)
        unlock(Achievement.STRAIGHT_WIN, showdownWin && category == HandEvaluator.STRAIGHT)
        unlock(Achievement.FLUSH_WIN, showdownWin && category == HandEvaluator.FLUSH)
        unlock(Achievement.FOLD_STREAK_3, foldStreak >= 3)
        unlock(Achievement.POCKET_PAIR_WIN, showdownWin && pocketPair)
        unlock(Achievement.SUITED_WIN, showdownWin && suited)
        unlock(Achievement.POCKET_ACES_WIN, won && pocketAces)
        unlock(
            Achievement.MULTIWAY_SHOWDOWN,
            showdownWin && outcome.opponentsAtShowdown >= 3,
        )
        unlock(Achievement.SINGLE_GAME_50, handNumber >= 50)

        val updated = stats.copy(
            handsPlayed = played,
            handsWon = handsWon,
            showdownWins = showdownWins,
            foldWins = foldWins,
            allInWins = allInWins,
            bluffWins = bluffWins,
            strongHandWins = strongHandWins,
            biggestPotWon = biggestPot,
            biggestNetWin = biggestNet,
            currentWinStreak = currentStreak,
            bestWinStreak = bestStreak,
            foldStreak = foldStreak,
            bestHandCategory = bestCategory,
            unlocked = unlocked,
            lastGameSeed = gameSeed,
            lastHandNumber = handNumber,
        )
        return CareerUpdate(updated, newly)
    }
}

/** 生涯战绩 JSON 编解码；缺字段/损坏时安全回退默认值，保证旧版本升级可读。 */
object CareerCodec {
    fun encode(stats: CareerStats): String = JSONObject().apply {
        put("handsPlayed", stats.handsPlayed)
        put("handsWon", stats.handsWon)
        put("showdownWins", stats.showdownWins)
        put("foldWins", stats.foldWins)
        put("allInWins", stats.allInWins)
        put("bluffWins", stats.bluffWins)
        put("strongHandWins", stats.strongHandWins)
        put("biggestPotWon", stats.biggestPotWon)
        put("biggestNetWin", stats.biggestNetWin)
        put("currentWinStreak", stats.currentWinStreak)
        put("bestWinStreak", stats.bestWinStreak)
        put("foldStreak", stats.foldStreak)
        put("bestHandCategory", stats.bestHandCategory)
        put("lastGameSeed", stats.lastGameSeed)
        put("lastHandNumber", stats.lastHandNumber)
        put("unlocked", JSONArray().apply { stats.unlocked.forEach { put(it) } })
    }.toString()

    fun decode(raw: String?): CareerStats {
        if (raw.isNullOrBlank()) return CareerStats()
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return CareerStats()
        val unlocked = mutableSetOf<String>()
        obj.optJSONArray("unlocked")?.let { arr ->
            for (i in 0 until arr.length()) {
                val id = arr.optString(i)
                if (Achievement.fromId(id) != null) unlocked += id
            }
        }
        return CareerStats(
            handsPlayed = obj.optInt("handsPlayed", 0).coerceAtLeast(0),
            handsWon = obj.optInt("handsWon", 0).coerceAtLeast(0),
            showdownWins = obj.optInt("showdownWins", 0).coerceAtLeast(0),
            foldWins = obj.optInt("foldWins", 0).coerceAtLeast(0),
            allInWins = obj.optInt("allInWins", 0).coerceAtLeast(0),
            bluffWins = obj.optInt("bluffWins", 0).coerceAtLeast(0),
            strongHandWins = obj.optInt("strongHandWins", 0).coerceAtLeast(0),
            biggestPotWon = obj.optInt("biggestPotWon", 0).coerceAtLeast(0),
            biggestNetWin = obj.optInt("biggestNetWin", 0).coerceAtLeast(0),
            currentWinStreak = obj.optInt("currentWinStreak", 0).coerceAtLeast(0),
            bestWinStreak = obj.optInt("bestWinStreak", 0).coerceAtLeast(0),
            foldStreak = obj.optInt("foldStreak", 0).coerceAtLeast(0),
            bestHandCategory = obj.optInt("bestHandCategory", -1)
                .coerceIn(-1, HandEvaluator.STRAIGHT_FLUSH),
            unlocked = unlocked,
            lastGameSeed = obj.optLong("lastGameSeed", 0L),
            lastHandNumber = obj.optInt("lastHandNumber", 0).coerceAtLeast(0),
        )
    }
}
