package com.hfq.holdem

import com.hfq.holdem.engine.GameEngine
import com.hfq.holdem.engine.RoomConfig
import org.junit.Test

class DebugSeatsTest {
    @Test
    fun printFirstHand() {
        val e = GameEngine(RoomConfig(6, 1000, 10, 20), seed = 7L)
        e.startHand()
        println("dealer=${e.dealerSeat} toAct=${e.toAct} currentBet=${e.currentBet} sb=${e.smallBlind} bb=${e.bigBlind}")
        e.players.forEach {
            println("seat=${it.seat} name=${it.name} chips=${it.chips} bet=${it.streetBet} last=${it.lastAction} folded=${it.folded}")
        }
    }
}
