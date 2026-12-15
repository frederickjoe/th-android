package com.hfq.holdem

import com.hfq.holdem.engine.Action
import com.hfq.holdem.engine.OpponentModel
import com.hfq.holdem.engine.Street
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OpponentModelTest {

    @Test
    fun tracksFoldAndVpipTendencies() {
        val model = OpponentModel()
        repeat(20) {
            model.onHandStarted(listOf(0, 1))
            // 座位 0 是岩石：面对下注就弃牌。
            model.record(0, Street.PREFLOP, Action.Fold, facingBet = true, allIn = false)
            // 座位 1 是跟注站：面对下注总是跟。
            model.record(1, Street.PREFLOP, Action.Call, facingBet = true, allIn = false)
        }

        assertTrue("nit fold=${model.foldToBet(0)}", model.foldToBet(0) > 0.70)
        assertTrue("station fold=${model.foldToBet(1)}", model.foldToBet(1) < 0.30)
        assertTrue(model.vpip(1) > model.vpip(0))

        val versusNit = model.exploitFor(listOf(0))
        val versusStation = model.exploitFor(listOf(1))
        assertTrue("bluff vs nit=${versusNit.bluffMultiplier}", versusNit.bluffMultiplier > 1.0)
        assertTrue(
            "bluff vs station=${versusStation.bluffMultiplier}",
            versusStation.bluffMultiplier < 1.0,
        )
        assertTrue(
            "value vs station=${versusStation.valueMultiplier}",
            versusStation.valueMultiplier > 1.0,
        )
    }

    @Test
    fun aggressiveActionsTightenRangeFloor() {
        val model = OpponentModel()
        model.onHandStarted(listOf(0))
        val before = model.floorFor(0)
        model.record(0, Street.PREFLOP, Action.Raise(60), facingBet = false, allIn = false)
        val afterRaise = model.floorFor(0)
        assertTrue("before=$before after=$afterRaise", afterRaise > before)

        model.record(0, Street.PREFLOP, Action.Call, facingBet = true, allIn = true)
        assertTrue(model.floorFor(0) >= 0.88)
    }

    @Test
    fun statsSurviveSerialization() {
        val model = OpponentModel()
        repeat(10) {
            model.onHandStarted(listOf(2))
            model.record(2, Street.FLOP, Action.Call, facingBet = true, allIn = false)
            model.record(2, Street.TURN, Action.Raise(100), facingBet = true, allIn = false)
        }
        val restored = OpponentModel()
        restored.restore(model.toJson())
        assertEquals(model.vpip(2), restored.vpip(2), 1e-9)
        assertEquals(model.foldToBet(2), restored.foldToBet(2), 1e-9)
        assertEquals(model.aggression(2), restored.aggression(2), 1e-9)
    }

    @Test
    fun styleLabelBecomesKnownAfterEightHands() {
        val model = OpponentModel()
        repeat(8) {
            model.onHandStarted(listOf(3))
            model.record(3, Street.PREFLOP, Action.Raise(60), facingBet = false, allIn = false)
        }
        assertTrue("style=${model.styleLabel(3)}", model.styleLabel(3) != "未知")
    }

    @Test
    fun profileReportsRawCountsAndSurvivesSerialization() {
        val model = OpponentModel()
        repeat(4) { index ->
            model.onHandStarted(listOf(0))
            if (index < 3) {
                model.record(0, Street.PREFLOP, Action.Raise(60), facingBet = false, allIn = false)
            }
            model.record(0, Street.FLOP, Action.Call, facingBet = true, allIn = false)
        }

        val profile = model.profile(0)
        assertEquals(4, profile.hands)
        assertEquals(3, profile.vpipHands)
        assertEquals(3, profile.pfrHands)
        assertEquals(4, profile.betsFaced)
        assertEquals(4, profile.callsVsBet)
        assertEquals(3, profile.aggressiveActions)
        assertEquals(4, profile.passiveActions)

        val restored = OpponentModel()
        restored.restore(model.toJson())
        assertEquals(profile, restored.profile(0))
    }

    @Test
    fun loosePassiveIsStationNotLooseAggressive() {
        val model = buildModel(
            hands = 30,
            vpipHands = 15,
            pfrHands = 2,
            postflopRaises = 0,
            postflopCalls = 10,
            postflopFolds = 0,
        )
        assertEquals("跟注站", model.styleLabel(0))
    }

    @Test
    fun tightPassiveIsTightWeak() {
        val model = buildModel(
            hands = 30,
            vpipHands = 8,
            pfrHands = 2,
            postflopRaises = 0,
            postflopCalls = 5,
            postflopFolds = 4,
        )
        assertEquals("紧弱", model.styleLabel(0))
    }

    @Test
    fun tightAggressiveIsTightAggressive() {
        val model = buildModel(
            hands = 30,
            vpipHands = 9,
            pfrHands = 6,
            postflopRaises = 3,
            postflopCalls = 2,
            postflopFolds = 0,
        )
        assertEquals("紧凶", model.styleLabel(0))
    }

    @Test
    fun looseAggressiveIsLooseAggressive() {
        val model = buildModel(
            hands = 30,
            vpipHands = 14,
            pfrHands = 7,
            postflopRaises = 3,
            postflopCalls = 4,
            postflopFolds = 0,
        )
        assertEquals("松凶", model.styleLabel(0))
    }

    @Test
    fun rockStaysRock() {
        val model = buildModel(
            hands = 30,
            vpipHands = 4,
            pfrHands = 1,
            postflopRaises = 0,
            postflopCalls = 0,
            postflopFolds = 0,
        )
        assertEquals("岩石", model.styleLabel(0))
    }

    @Test
    fun highFoldRateIsFlagged() {
        val model = buildModel(
            hands = 30,
            vpipHands = 7,
            pfrHands = 2,
            postflopRaises = 0,
            postflopCalls = 0,
            postflopFolds = 12,
        )
        assertEquals("弃牌多", model.styleLabel(0))
    }

    @Test
    fun neutralProfileStaysBalanced() {
        val model = buildModel(
            hands = 30,
            vpipHands = 7,
            pfrHands = 2,
            postflopRaises = 1,
            postflopCalls = 2,
            postflopFolds = 0,
        )
        assertEquals("均衡", model.styleLabel(0))
    }

    @Test
    fun sameVpipIsLooseInSixMaxButTightHeadsUp() {
        val model = buildModel(
            hands = 30,
            vpipHands = 18,
            pfrHands = 2,
            postflopRaises = 0,
            postflopCalls = 10,
            postflopFolds = 0,
        )
        assertEquals("跟注站", model.styleLabel(0, tableSize = 6))
        assertEquals("紧弱", model.styleLabel(0, tableSize = 2))
    }

    @Test
    fun sameVpipIsTightInSixMaxButLooseInFullRing() {
        val model = buildModel(
            hands = 30,
            vpipHands = 11,
            pfrHands = 7,
            postflopRaises = 3,
            postflopCalls = 2,
            postflopFolds = 0,
        )
        assertEquals("紧凶", model.styleLabel(0, tableSize = 6))
        assertEquals("松凶", model.styleLabel(0, tableSize = 9))
    }

    @Test
    fun unknownBeforeEightHandsThenManiacAtEight() {
        val model = OpponentModel()
        assertEquals("未知", model.styleLabel(99))

        repeat(7) {
            model.onHandStarted(listOf(0))
            model.record(0, Street.PREFLOP, Action.Raise(60), facingBet = false, allIn = false)
        }
        assertEquals("未知", model.styleLabel(0))

        model.onHandStarted(listOf(0))
        model.record(0, Street.PREFLOP, Action.Raise(60), facingBet = false, allIn = false)
        assertEquals("疯子", model.styleLabel(0))
    }

    @Test
    fun threeHandedLooseThresholdIsHigherThanFourHanded() {
        val model = buildModel(
            hands = 30,
            vpipHands = 16,
            pfrHands = 8,
            postflopRaises = 3,
            postflopCalls = 2,
            postflopFolds = 0,
        )
        assertEquals("紧凶", model.styleLabel(0, tableSize = 3))
        assertEquals("松凶", model.styleLabel(0, tableSize = 4))
    }

    @Test
    fun fullRingRockThresholdIsTighterThanSevenHanded() {
        val model = buildModel(
            hands = 30,
            vpipHands = 4,
            pfrHands = 1,
            postflopRaises = 0,
            postflopCalls = 0,
            postflopFolds = 0,
        )
        assertEquals("岩石", model.styleLabel(0, tableSize = 7))
        assertEquals("均衡", model.styleLabel(0, tableSize = 9))
    }

    @Test
    fun threeHandedRockThresholdIsLighterThanSixHanded() {
        val model = buildModel(
            hands = 30,
            vpipHands = 6,
            pfrHands = 1,
            postflopRaises = 0,
            postflopCalls = 0,
            postflopFolds = 0,
        )
        assertEquals("岩石", model.styleLabel(0, tableSize = 3))
        assertEquals("紧弱", model.styleLabel(0, tableSize = 6))
    }

    @Test
    fun headsUpRockThresholdIsLighterThanSixHanded() {
        val model = buildModel(
            hands = 30,
            vpipHands = 11,
            pfrHands = 1,
            postflopRaises = 0,
            postflopCalls = 0,
            postflopFolds = 0,
        )
        assertEquals("岩石", model.styleLabel(0, tableSize = 2))
        assertEquals("紧弱", model.styleLabel(0, tableSize = 6))
    }

    @Test
    fun rockTakesPriorityOverHighFoldRate() {
        val model = buildModel(
            hands = 30,
            vpipHands = 4,
            pfrHands = 1,
            postflopRaises = 0,
            postflopCalls = 0,
            postflopFolds = 12,
        )
        assertEquals("岩石", model.styleLabel(0))
    }

    @Test
    fun tightAggressiveTakesPriorityOverHighFoldRate() {
        val model = buildModel(
            hands = 30,
            vpipHands = 9,
            pfrHands = 6,
            postflopRaises = 3,
            postflopCalls = 0,
            postflopFolds = 12,
        )
        assertEquals("紧凶", model.styleLabel(0))
    }

    @Test
    fun looseAggressiveTakesPriorityOverHighFoldRate() {
        val model = buildModel(
            hands = 30,
            vpipHands = 14,
            pfrHands = 7,
            postflopRaises = 3,
            postflopCalls = 0,
            postflopFolds = 13,
        )
        assertEquals("松凶", model.styleLabel(0))
    }

    @Test
    fun pfrDefaultsAndUsesShrinkage() {
        val model = OpponentModel()
        assertEquals(0.10, model.pfr(0), 1e-9)

        repeat(30) {
            model.onHandStarted(listOf(0))
            model.record(0, Street.PREFLOP, Action.Raise(60), facingBet = false, allIn = false)
        }
        assertEquals((30 + 1.5) / 39.0, model.pfr(0), 1e-9)
    }

    @Test
    fun preflopAggressiveButPostflopPassiveIsBalanced() {
        val model = buildModel(
            hands = 30,
            vpipHands = 10,
            pfrHands = 6,
            postflopRaises = 0,
            postflopCalls = 12,
            postflopFolds = 0,
        )
        assertEquals("均衡", model.styleLabel(0))
    }

    @Test
    fun preflopAggressionAloneCanMakeTightAggressive() {
        val model = buildModel(
            hands = 30,
            vpipHands = 9,
            pfrHands = 6,
            postflopRaises = 0,
            postflopCalls = 9,
            postflopFolds = 0,
        )
        assertEquals("紧凶", model.styleLabel(0))
    }

    @Test
    fun tableSizeIsClampedToTwoThroughNine() {
        val model = buildModel(
            hands = 30,
            vpipHands = 18,
            pfrHands = 2,
            postflopRaises = 0,
            postflopCalls = 10,
            postflopFolds = 0,
        )
        assertEquals(model.styleLabel(0, tableSize = 2), model.styleLabel(0, tableSize = 1))
        assertEquals(model.styleLabel(0, tableSize = 9), model.styleLabel(0, tableSize = 10))
    }

    @Test
    fun tighterPlayerGetsTighterRaiseFloorThanLoosePlayer() {
        val tight = buildModel(
            hands = 30,
            vpipHands = 6,
            pfrHands = 1,
            postflopRaises = 0,
            postflopCalls = 0,
            postflopFolds = 0,
            calibrated = true,
        )
        val loose = buildModel(
            hands = 30,
            vpipHands = 22,
            pfrHands = 10,
            postflopRaises = 3,
            postflopCalls = 8,
            postflopFolds = 0,
            calibrated = true,
        )
        tight.onHandStarted(listOf(0))
        loose.onHandStarted(listOf(0))
        tight.record(0, Street.PREFLOP, Action.Raise(60), facingBet = false, allIn = false)
        loose.record(0, Street.PREFLOP, Action.Raise(60), facingBet = false, allIn = false)
        assertTrue(
            "tight=${tight.floorFor(0)} loose=${loose.floorFor(0)}",
            tight.floorFor(0) > loose.floorFor(0),
        )
    }

    @Test
    fun streetFoldRatesDifferAndSurviveSerialization() {
        val model = OpponentModel()
        repeat(12) {
            model.onHandStarted(listOf(0))
            // 翻牌跟注、转牌弃牌、河牌跟注。
            model.record(0, Street.FLOP, Action.Call, facingBet = true, allIn = false)
            model.record(0, Street.TURN, Action.Fold, facingBet = true, allIn = false)
            model.record(0, Street.RIVER, Action.Call, facingBet = true, allIn = false)
        }
        val flop = model.foldToBetOn(0, Street.FLOP)
        val turn = model.foldToBetOn(0, Street.TURN)
        val river = model.foldToBetOn(0, Street.RIVER)
        assertTrue("flop=$flop turn=$turn", turn > flop + 0.15)
        assertTrue("river=$river turn=$turn", turn > river + 0.15)

        val restored = OpponentModel()
        restored.restore(model.toJson())
        assertEquals(turn, restored.foldToBetOn(0, Street.TURN), 1e-9)
        assertEquals(flop, restored.foldToBetOn(0, Street.FLOP), 1e-9)
    }

    @Test
    fun exploitForUsesStreetSpecificFoldRate() {
        val model = OpponentModel()
        repeat(20) {
            model.onHandStarted(listOf(0))
            model.record(0, Street.FLOP, Action.Call, facingBet = true, allIn = false)
            model.record(0, Street.TURN, Action.Fold, facingBet = true, allIn = false)
            model.record(0, Street.RIVER, Action.Call, facingBet = true, allIn = false)
        }
        val turn = model.exploitFor(listOf(0), Street.TURN)
        val river = model.exploitFor(listOf(0), Street.RIVER)
        assertTrue(
            "turnBluff=${turn.bluffMultiplier} riverBluff=${river.bluffMultiplier}",
            turn.bluffMultiplier > river.bluffMultiplier,
        )
        assertEquals(model.exploitFor(listOf(0)).foldToBet, model.exploitFor(listOf(0), Street.PREFLOP).foldToBet, 1e-9)
    }

    private fun buildModel(
        hands: Int,
        vpipHands: Int,
        pfrHands: Int,
        postflopRaises: Int,
        postflopCalls: Int,
        postflopFolds: Int,
        calibrated: Boolean = false,
    ): OpponentModel {
        val model = OpponentModel(calibrated = calibrated)
        repeat(hands) { index ->
            model.onHandStarted(listOf(0))
            if (index < pfrHands) {
                model.record(0, Street.PREFLOP, Action.Raise(60), facingBet = false, allIn = false)
            } else if (index < vpipHands) {
                model.record(0, Street.PREFLOP, Action.Call, facingBet = true, allIn = false)
            }
            when {
                index < postflopRaises ->
                    model.record(0, Street.FLOP, Action.Raise(100), facingBet = true, allIn = false)
                index < postflopRaises + postflopCalls ->
                    model.record(0, Street.FLOP, Action.Call, facingBet = true, allIn = false)
                index < postflopRaises + postflopCalls + postflopFolds ->
                    model.record(0, Street.FLOP, Action.Fold, facingBet = true, allIn = false)
            }
        }
        return model
    }
}
