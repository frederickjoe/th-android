package com.hfq.holdem

import android.content.Context
import com.hfq.holdem.R
import com.hfq.holdem.engine.Difficulty
import com.hfq.holdem.i18n.PlayerNames
import com.hfq.holdem.i18n.tr
import com.hfq.holdem.engine.GameEngine
import com.hfq.holdem.engine.RoomConfig
import org.json.JSONArray
import org.json.JSONObject

data class SavedSpeech(
    val seat: Int,
    val name: String,
    val avatar: String,
    val text: String,
    val isHuman: Boolean,
)

data class SavedGame(
    val engine: GameEngine,
    val sessionLog: List<String>,
    val handHistory: List<String>,
    val speeches: List<SavedSpeech>,
    val chipsAtHandStart: IntArray,
    val lastRecordedHand: Int,
    val loggedHand: Int,
    val loggedLines: Int,
    /** 机器人对每个座位的风格统计。 */
    val opponentStatsJson: String = "",
    /** 按时间排序的动作/发言事件，供垃圾话提示词使用；旧存档为空。 */
    val timeline: List<TalkEvent> = emptyList(),
    /** 本局是否已经使用过时光机（用过后本局不计生涯战绩与成就，直到新开一局）。 */
    val careerDisabled: Boolean = false,
)

/**
 * 把整局状态落盘到 SharedPreferences。进程被系统回收后重新打开时，
 * 可以从这里恢复牌桌，而不是回到大厅。
 */
object GameStateStore {
    private const val PREFS = "holdem_lobby"
    private const val KEY = "saved_game_v1"

    fun save(context: Context, game: SavedGame) {
        val json = JSONObject().apply {
            put(
                "config",
                JSONObject().apply {
                    with(game.engine.config) {
                        put("playerCount", playerCount)
                        put("startingChips", startingChips)
                        put("smallBlind", smallBlind)
                        put("bigBlind", bigBlind)
                        put("difficulty", difficulty.name)
                        put("playerName", playerName)
                        put("playerAvatar", playerAvatar)
                        put("maxChip", maxChip)
                        put(
                            "botDifficulties",
                            JSONArray().apply { botDifficulties.forEach { put(it.name) } },
                        )
                    }
                },
            )
            put("engine", game.engine.toJson())
            put("sessionLog", JSONArray(game.sessionLog))
            put("handHistory", JSONArray(game.handHistory))
            put(
                "speeches",
                JSONArray().apply {
                    game.speeches.forEach { s ->
                        put(
                            JSONObject().apply {
                                put("seat", s.seat)
                                put("name", s.name)
                                put("avatar", s.avatar)
                                put("text", s.text)
                                put("isHuman", s.isHuman)
                            },
                        )
                    }
                },
            )
            put(
                "chipsAtHandStart",
                JSONArray().apply { game.chipsAtHandStart.forEach { put(it) } },
            )
            put("lastRecordedHand", game.lastRecordedHand)
            put("loggedHand", game.loggedHand)
            put("loggedLines", game.loggedLines)
            put("opponentStats", game.opponentStatsJson)
            put("careerDisabled", game.careerDisabled)
            put(
                "timeline",
                JSONArray().apply {
                    game.timeline.forEach { event ->
                        put(
                            JSONObject().apply {
                                put("hand", event.handNumber)
                                put("text", event.text)
                                put("speech", event.isSpeech)
                            },
                        )
                    }
                },
            )
        }
        prefs(context).edit().putString(KEY, json.toString()).apply()
    }

    fun load(context: Context): SavedGame? {
        val raw = prefs(context).getString(KEY, null) ?: return null
        val loaded = runCatching {
            val json = JSONObject(raw)
            val c = json.getJSONObject("config")
            val config = RoomConfig(
                playerCount = c.optInt("playerCount", 6),
                startingChips = c.optInt("startingChips", 1000),
                smallBlind = c.optInt("smallBlind", 10),
                bigBlind = c.optInt("bigBlind", 20),
                difficulty = runCatching { Difficulty.valueOf(c.optString("difficulty")) }
                    .getOrDefault(Difficulty.NORMAL),
                playerName = c.optString("playerName", PlayerNames.random()),
                playerAvatar = c.optString("playerAvatar", "\uD83D\uDE0E"),
                maxChip = c.optInt(
                    "maxChip",
                    com.hfq.holdem.engine.ChipDenominations.capFor(
                        c.optInt("playerCount", 6),
                        c.optInt("startingChips", 1000),
                    ),
                ),
                botDifficulties = c.optJSONArray("botDifficulties")?.let { arr ->
                    (0 until arr.length()).mapNotNull { i ->
                        runCatching { Difficulty.valueOf(arr.optString(i)) }.getOrNull()
                    }
                } ?: emptyList(),
            )
            val engine = GameEngine(config)
            engine.restoreFrom(json.getJSONObject("engine"))
            require(engine.players.size == config.playerCount) {
                tr(R.string.state_player_count_mismatch)
            }

            SavedGame(
                engine = engine,
                sessionLog = json.optJSONArray("sessionLog").toStringList(),
                handHistory = json.optJSONArray("handHistory").toStringList(),
                speeches = buildList {
                    val arr = json.optJSONArray("speeches") ?: JSONArray()
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        add(
                            SavedSpeech(
                                seat = o.optInt("seat"),
                                name = o.optString("name"),
                                avatar = o.optString("avatar"),
                                text = o.optString("text"),
                                isHuman = o.optBoolean("isHuman"),
                            ),
                        )
                    }
                },
                chipsAtHandStart = json.optJSONArray("chipsAtHandStart")
                    ?.let { arr -> IntArray(arr.length()) { arr.optInt(it) } }
                    ?: IntArray(0),
                lastRecordedHand = json.optInt("lastRecordedHand", -1),
                loggedHand = json.optInt("loggedHand", -1),
                loggedLines = json.optInt("loggedLines", 0),
                opponentStatsJson = json.optString("opponentStats", ""),
                careerDisabled = json.optBoolean("careerDisabled", false),
                timeline = buildList {
                    val arr = json.optJSONArray("timeline") ?: JSONArray()
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val raw = o.optString("text")
                        if (raw.isBlank()) continue
                        val isSpeech = o.optBoolean("speech")
                        add(
                            TalkEvent(
                                handNumber = o.optInt("hand", 0),
                                text = if (isSpeech) TalkSpeechText.normalize(raw) else raw,
                                isSpeech = isSpeech,
                            ),
                        )
                    }
                },
            )
        }.getOrNull()

        if (loaded == null) prefs(context).edit().remove(KEY).apply()
        return loaded
    }

    fun clear(context: Context) {
        prefs(context).edit().remove(KEY).apply()
    }

    private fun JSONArray?.toStringList(): List<String> {
        if (this == null) return emptyList()
        return List(length()) { optString(it) }
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
