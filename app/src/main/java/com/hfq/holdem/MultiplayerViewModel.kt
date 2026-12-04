package com.hfq.holdem

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import com.hfq.holdem.engine.Difficulty
import com.hfq.holdem.net.Mp
import com.hfq.holdem.net.MpPhase

/**
 * 大厅联机面板：包装 MultiplayerController 的状态流；
 * 房主配置了 LLM 垃圾话时，开局会随 start 消息告知客人「可吐槽」。
 */
class MultiplayerViewModel(app: Application) : AndroidViewModel(app) {

    private val mp = Mp.get(app)

    val phase = mp.phase
    val roomName = mp.roomName
    val seatList = mp.seatList
    val error = mp.error
    val mySeat = mp.mySeat
    val rooms = mp.rooms
    val peers = mp.peers

    fun createRoom(
        roomName: String,
        name: String,
        avatar: String,
        seats: Int,
        bots: Int,
        chips: Int,
        bigBlind: Int,
        difficulty: Difficulty,
    ) = mp.createRoom(roomName, name, avatar, seats, bots, chips, bigBlind, difficulty)

    fun hostStartGame() {
        val prefs = getApplication<Application>()
            .getSharedPreferences("holdem_lobby", Context.MODE_PRIVATE)
        val configured = prefs.getString("llm_base_url", "").orEmpty().isNotBlank() &&
            prefs.getString("llm_model", "").orEmpty().isNotBlank()
        val trashTalk = configured && prefs.getBoolean("llm_trash_talk", configured)
        mp.hostStartGame(trashTalk)
    }

    fun startDiscovery() = mp.startDiscovery()

    fun refreshRooms() = mp.refreshRooms()

    fun stopScanning() = mp.stopScanning()

    fun joinRoom(deviceAddress: String) = mp.joinRoom(deviceAddress)

    /** 调试钩子：自动搜索并加入第一个可用房间/设备。 */
    fun debugAutoJoin() = mp.debugAutoJoin()

    /** 等待室取消：房主解散房间 / 客人断开连接，都回大厅。 */
    fun cancelWaiting() {
        when (mp.phase.value) {
            MpPhase.HOST_WAITING -> mp.hostLeave()
            MpPhase.GUEST_WAITING -> mp.guestLeave()
            else -> Unit
        }
    }
}
