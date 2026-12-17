package com.hfq.holdem.engine

/**
 * 牌桌机器人决策 brain 的统一接口。
 *
 * [BotBrain]（规则引擎，轻松/标准档）与 `com.hfq.holdem.nn.NnPlayer`（NN 策略，高手档）
 * 都实现此接口；`GameViewModel` 通过它驱动机器人，不感知具体实现。
 * 两套实现共享同一套「感知器官」：[OpponentModel] 统计（VPIP/分街道弃牌率/激进度等）
 * 既供 BotBrain 决策，也是 NN 特征 64-79 的数据源。
 */
interface PlayerBrain {
    /** 每手开始时调用：重置本手状态并累计对手手数。 */
    fun onHandStarted(e: GameEngine)

    /** 在动作真正执行前调用，用于统计对手风格（所有座位、所有动作都要喂）。 */
    fun observeAction(e: GameEngine, seat: Int, action: Action)

    /** 决策：返回该座位的动作（必须是合法动作，由引擎最终校验）。 */
    fun decide(e: GameEngine, seat: Int): Action

    /** 对手统计序列化（存档 saved_game_v1 的 opponentStats 字段）。 */
    fun statsJson(): String

    /** 从存档恢复对手统计。 */
    fun restoreStats(raw: String?)

    /** 座位风格标签（i18n 资源 id 由实现方决定）。 */
    fun styleLabel(seat: Int, tableSize: Int = 6): String

    /** 座位风格画像（UI「我的风格画像」）。 */
    fun playerStyle(seat: Int, tableSize: Int = 6): PlayerStyle

    /** 座位统计数据（UI 画像页的数值）。 */
    fun seatProfile(seat: Int): SeatProfile
}
