package com.hfq.holdem.net

import org.json.JSONArray
import org.json.JSONObject

/**
 * 联机消息协议：每条消息是一行 JSON（内部不含裸换行），以 '\n' 结尾。
 *
 * 客人 → 房主：
 *  - join    申请加入（等待室）
 *  - action  出牌（fold/check/call/raise），座位由连接绑定
 *  - nextHand 请求开始下一手
 *  - poke    点机器人头像求吐槽
 *  - chat    真人发言
 *
 * 房主 → 客人：
 *  - welcome 加入成功，分配座位并带等待室信息
 *  - room    等待室人数变化
 *  - start   开局（配置 + 全体玩家 + 自己的座位）
 *  - state   引擎快照（按收件人脱敏）
 *  - speech  发言/机器人吐槽
 *  - over    牌局结束
 *  - kick    踢回大厅（房主解散 / 掉线）
 */
object Protocol {
    const val TYPE_JOIN = "join"
    const val TYPE_ACTION = "action"
    const val TYPE_NEXT_HAND = "nextHand"
    const val TYPE_POKE = "poke"
    const val TYPE_CHAT = "chat"
    const val TYPE_WELCOME = "welcome"
    const val TYPE_ROOM = "room"
    const val TYPE_START = "start"
    const val TYPE_STATE = "state"
    const val TYPE_SPEECH = "speech"
    const val TYPE_OVER = "over"
    const val TYPE_KICK = "kick"
    const val TYPE_PING = "ping"

    private fun envelope(type: String): JSONObject = JSONObject().put("t", type)

    fun join(name: String, avatar: String): String = envelope(TYPE_JOIN)
        .put("name", name)
        .put("avatar", avatar)
        .line()

    fun action(type: String, raiseTo: Int = 0): String = envelope(TYPE_ACTION)
        .put("type", type)
        .put("to", raiseTo)
        .line()

    fun nextHand(): String = envelope(TYPE_NEXT_HAND).line()

    fun poke(botSeat: Int): String = envelope(TYPE_POKE).put("seat", botSeat).line()

    fun chat(text: String): String = envelope(TYPE_CHAT).put("text", text).line()

    fun welcome(seat: Int, room: JSONObject): String = envelope(TYPE_WELCOME)
        .put("seat", seat)
        .put("room", room)
        .line()

    fun room(players: JSONArray): String = envelope(TYPE_ROOM).put("players", players).line()

    fun start(seat: Int, config: JSONObject, players: JSONArray, trashTalk: Boolean): String =
        envelope(TYPE_START)
            .put("seat", seat)
            .put("config", config)
            .put("players", players)
            .put("trashTalk", trashTalk)
            .line()

    fun state(engineJson: String): String = envelope(TYPE_STATE).put("engine", engineJson).line()

    fun speech(seat: Int, name: String, avatar: String, text: String, isHuman: Boolean, pokeSeat: Int): String =
        envelope(TYPE_SPEECH)
            .put("seat", seat)
            .put("name", name)
            .put("avatar", avatar)
            .put("text", text)
            .put("isHuman", isHuman)
            .put("pokeSeat", pokeSeat)
            .line()

    fun over(text: String): String = envelope(TYPE_OVER).put("text", text).line()

    fun kick(reason: String): String = envelope(TYPE_KICK).put("reason", reason).line()

    /** 房主 → 客人的保活心跳，客人端不响应也不展示。 */
    fun ping(): String = envelope(TYPE_PING).line()

    /** 等待室玩家列表的一个条目。 */
    fun roomPlayer(seat: Int, name: String, avatar: String, isHost: Boolean, isBot: Boolean): JSONObject =
        JSONObject()
            .put("seat", seat)
            .put("name", name)
            .put("avatar", avatar)
            .put("host", isHost)
            .put("bot", isBot)

    fun roomConfigJson(
        seats: Int,
        bots: Int,
        startingChips: Int,
        smallBlind: Int,
        bigBlind: Int,
        difficulty: String,
        maxChip: Int = 1000,
    ): JSONObject = JSONObject()
        .put("seats", seats)
        .put("bots", bots)
        .put("chips", startingChips)
        .put("sb", smallBlind)
        .put("bb", bigBlind)
        .put("difficulty", difficulty)
        .put("maxChip", maxChip)

    /** 解码一行 JSON；返回 null 表示不是合法消息。 */
    fun decode(line: String): JSONObject? = runCatching {
        val obj = JSONObject(line)
        if (obj.optString("t").isEmpty()) null else obj
    }.getOrNull()

    fun typeOf(msg: JSONObject): String = msg.optString("t")

    private fun JSONObject.line(): String = toString().replace("\n", " ") + "\n"
}
