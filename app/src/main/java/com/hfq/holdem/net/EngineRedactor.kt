package com.hfq.holdem.net

import com.hfq.holdem.R
import com.hfq.holdem.engine.GameEngine
import com.hfq.holdem.i18n.LogMarkers
import org.json.JSONArray

/**
 * 引擎快照脱敏：联机时房主给每个客人发的是「以他的视角能看到的引擎状态」。
 *
 * 规则（与单机的信息可见性一致）：
 *  - 牌堆（deck/deckIndex）绝不出门，那是所有底牌的来源；
 *  - 摊牌前其他玩家的底牌不发，摊牌后只发未弃牌者的（和牌桌明牌规则一致）；
 *  - 收件人自己在快照里标记为唯一 isHuman，客人端渲染「我的手牌/轮到我」；
 *  - 引擎日志里带底牌的行（「你的底牌 …」属于房主视角）整行剔除。
 */
object EngineRedactor {

    fun forViewer(engine: GameEngine, viewerSeat: Int): String {
        val obj = engine.toJson()
        obj.remove("deck")
        obj.remove("deckIndex")

        val players = obj.optJSONArray("players") ?: JSONArray()
        for (i in 0 until players.length()) {
            val p = players.getJSONObject(i)
            if (p.optInt("seat") == viewerSeat) {
                p.put("isHuman", true)
            } else {
                p.put("isHuman", false)
                val revealed = engine.showdownReveal && !p.optBoolean("folded")
                if (!revealed) {
                    // 底牌内容保密，但保留「手里有两张牌」的形状（-1 哨兵），
                    // 客人端据此画牌背；直接清空会导致不渲染任何牌。
                    val n = p.optJSONArray("hole")?.length() ?: 0
                    if (n > 0) {
                        val backs = JSONArray()
                        repeat(n) { backs.put(-1) }
                        p.put("hole", backs)
                    }
                }
            }
        }

        val log = obj.optJSONArray("log") ?: JSONArray()
        val cleaned = JSONArray()
        for (i in 0 until log.length()) {
            val line = log.optString(i)
            if (!LogMarkers.isHoleCardLine(line)) cleaned.put(line)
        }
        obj.put("log", cleaned)
        return obj.toString()
    }
}
