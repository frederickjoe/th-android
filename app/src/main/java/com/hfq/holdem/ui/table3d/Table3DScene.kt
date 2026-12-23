package com.hfq.holdem.ui.table3d

import com.hfq.holdem.engine.ChipAllocator
import com.hfq.holdem.engine.ChipDenominations
import com.hfq.holdem.ui.BoardRevealTiming
import com.hfq.holdem.ui.ChipFlight
import com.hfq.holdem.ui.ChipFlightKind
import com.hfq.holdem.ui.ChipFlightTiming
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

data class PlayerSnap(
    val seat: Int,
    val hole: List<Int>,
    val faceUp: Boolean,
    val folded: Boolean,
    val inHand: Boolean,
    val chips: Int,
    val totalCommitted: Int,
    val winAmount: Int,
)

data class TableUiSnapshot(
    val handNumber: Int,
    val humanSeat: Int = 0,
    val players: List<PlayerSnap>,
    val board: List<Int>,
    val pot: Int,
    val potChipStack: List<Int>,
    val chipFlights: List<ChipFlight>,
    val smallBlind: Int,
    val maxChip: Int,
    val showdown: Boolean,
    val spectating: Boolean,
    val multiplayer: Boolean,
    val winnerCards: Set<Int>,
)

class ChipEntity(val id: Long, val denom: Int) {
    /** 底心世界坐标：y 是筹码底面离桌面的高度。 */
    var x = 0f
    var y = 0f
    var z = 0f
    var targetX = 0f
    var targetY = 0f
    var targetZ = 0f
    var hasTarget = false
    var vx = 0f
    var vy = 0f
    var vz = 0f
    var yaw = 0f
    var yawVel = 0f
    var asleep = true
    var restTime = 0f
    var inPot = false
    var inSeatPile = -1
    var column = 0
    var row = 0
    var flying = false
}

private class FlightAnim(
    val chip: ChipEntity,
    val kind: ChipFlightKind,
    val startNanos: Long,
    val delayNanos: Long,
    val durationNanos: Long,
    val fromX: Float,
    val fromY: Float,
    val fromZ: Float,
    val arc: Float,
    val targetSeat: Int = -1,
    val targetX: Float = 0f,
    val targetZ: Float = 0f,
    val fromYaw: Float = 0f,
    val spin: Float = 0f,
    val onDone: () -> Unit,
)

private class SeatHoleAnim(
    val seat: Int,
    val cards: List<Int>,
    var faceUp: Boolean,
    val dealStartNanos: Long,
    val dealDelayNanos: Long,
    val dealStepNanos: Long,
    val dealDurationNanos: Long,
    var flipStartNanos: Long,
    val flipDelayNanos: Long,
    val flipDurationNanos: Long,
    var foldStartNanos: Long = Long.MAX_VALUE,
    var foldFaceUp: Boolean = false,
)

private class BoardSlotAnim(
    val index: Int,
    val card: Int,
    val dealStartNanos: Long,
    val dealDelayNanos: Long,
    val dealDurationNanos: Long,
    val flipStartNanos: Long,
    val flipDurationNanos: Long,
)

data class CardDraw(
    val card: Int,
    val faceUp: Boolean,
    val rollRad: Float,
    val x: Float,
    val y: Float,
    val z: Float,
    val yaw: Float,
    val scale: Float,
    val highlight: Boolean,
    /** 手牌所属座位；公共牌为 -1。 */
    val ownerSeat: Int = -1,
    /** 公共牌槽位 0..4；手牌为 -1。 */
    val slotIndex: Int = -1,
)

/**
 * 3D 牌桌的全部动态状态：筹码实体（座位堆/底池物理/飞行）、扑克牌发牌与弃牌动画。
 * 只在 GL 线程调用，不与 Compose 线程共享可变状态。
 */
class Table3DScene {
    private var seq = 0L
    private val piles = LinkedHashMap<Int, MutableList<ChipEntity>>()
    private val pot = mutableListOf<ChipEntity>()
    private val flying = mutableListOf<ChipEntity>()
    private val anims = mutableListOf<FlightAnim>()
    private val holeStates = LinkedHashMap<Int, SeatHoleAnim>()
    private val boardStates = LinkedHashMap<Int, BoardSlotAnim>()

    private var hand = Int.MIN_VALUE
    private var lastFlightId = 0L
    private var minChip = 5
    private var maxChip = 1000
    private var seatCount = 1
    private var winFlying = false
    private var latestSnap: TableUiSnapshot? = null

    var pending = 0
        private set
    var potPhysicsActive = false
        private set
    private var physicsAccumulator = 0f

    val isFlying: Boolean
        get() = pending > 0 || anims.isNotEmpty()

    val hasSmoothMotion: Boolean
        get() = potPhysicsActive || piles.values.any { list -> list.any { it.hasTarget } }

    fun onUi(snapshot: TableUiSnapshot, nowNanos: Long) {
        latestSnap = snapshot
        seatCount = snapshot.players.size.coerceAtLeast(1)
        maxChip = snapshot.maxChip
        minChip = ChipDenominations.minChipFor(snapshot.smallBlind)
        if (snapshot.handNumber != hand) {
            hand = snapshot.handNumber
            startHand(snapshot, nowNanos)
        }
        consumeFlights(snapshot, nowNanos)
        reconcile(snapshot)
        syncCards(snapshot, nowNanos)
    }

    private fun startHand(snapshot: TableUiSnapshot, nowNanos: Long) {
        pot.clear()
        flying.clear()
        anims.clear()
        pending = 0
        winFlying = false
        potPhysicsActive = false
        physicsAccumulator = 0f
        holeStates.clear()
        boardStates.clear()
        val seats = snapshot.players.map { it.seat }.toSet()
        piles.keys.retainAll(seats)
        snapshot.players.forEach { player ->
            val want = stackBeforeBets(player)
            val pile = piles[player.seat]
            val sum = pile?.sumOf { it.denom } ?: -1
            if (pile == null || (sum != want && sum != player.chips)) {
                buildPile(player.seat, want, snap = true)
            } else {
                layoutPile(player.seat, snap = true)
            }
        }
    }

    private fun consumeFlights(snapshot: TableUiSnapshot, nowNanos: Long) {
        val fresh = snapshot.chipFlights.filter { it.id > lastFlightId }.sortedBy { it.id }
        if (fresh.isEmpty()) return
        if (pending > 0 && fresh.any { it.kind != ChipFlightKind.BET }) settleFlightsNow()
        lastFlightId = fresh.maxOf { it.id }
        fresh.forEach { flight ->
            when (flight.kind) {
                ChipFlightKind.BET -> startBet(flight, snapshot, nowNanos)
                ChipFlightKind.REFUND -> startRefund(flight, snapshot, nowNanos)
                ChipFlightKind.WIN -> startWin(flight, snapshot, nowNanos)
            }
        }
    }

    private fun reconcile(snapshot: TableUiSnapshot) {
        if (pending > 0 || winFlying) return
        if (snapshot.chipFlights.any { it.id > lastFlightId }) return
        val seats = snapshot.players.map { it.seat }.toSet()
        piles.keys.retainAll(seats)
        snapshot.players.forEach { player ->
            val pile = piles[player.seat]
            val diff = player.chips - (pile?.sumOf { it.denom } ?: -1)
            when {
                pile == null -> buildPile(player.seat, player.chips, snap = true)
                diff > 0 -> {
                    val fresh = mutableListOf<Long>()
                    ChipDenominations.decomposeMin(diff, minChip, maxChip).forEach { (denom, count) ->
                        repeat(count) {
                            val chip = newChip(denom)
                            pile += chip
                            fresh += chip.id
                        }
                    }
                    layoutPile(player.seat, snapIds = fresh.toSet())
                }
                diff < 0 -> {
                    val plan = ChipAllocator.planExchange(pile.map { it.denom }, -diff, maxChip)
                    if (plan.reuse.isNotEmpty() || plan.destroy.isNotEmpty() || plan.change.isNotEmpty()) {
                        val remove = (plan.reuse + plan.destroy).toSet()
                        val kept = pile.filterIndexed { index, _ -> index !in remove }
                        pile.clear()
                        pile += kept
                        val fresh = mutableListOf<Long>()
                        plan.change.forEach { (denom, count) ->
                            repeat(count) {
                                val chip = newChip(denom)
                                pile += chip
                                fresh += chip.id
                            }
                        }
                        layoutPile(player.seat, snapIds = fresh.toSet())
                    }
                }
            }
        }
        val potSum = pot.sumOf { it.denom }
        when {
            snapshot.pot > 0 && potSum != snapshot.pot -> {
                val stack = snapshot.potChipStack.ifEmpty {
                    ChipDenominations.decompose(snapshot.pot, maxChip).flatMap { (denom, count) ->
                        List(count) { denom }
                    }
                }
                seedPot(stack)
            }
            snapshot.pot == 0 && pot.isNotEmpty() -> {
                pot.clear()
                potPhysicsActive = false
            }
        }
    }

    // ------------------------------------------------------------------
    // 筹码堆（座位）
    // ------------------------------------------------------------------

    private fun newChip(denom: Int): ChipEntity {
        val id = ++seq
        return ChipEntity(id, denom).apply {
            yaw = TableGeometry.pseudoRandom(id * 17 + 11) * (2f * PI.toFloat())
        }
    }

    private fun buildPile(seat: Int, stack: Int, snap: Boolean) {
        val list = mutableListOf<ChipEntity>()
        ChipDenominations.spread(stack.coerceAtLeast(0), minChip, maxChip).forEach { (denom, count) ->
            repeat(count) { list += newChip(denom) }
        }
        piles[seat] = list
        layoutPile(seat, snap = snap)
    }

    private fun layoutPile(seat: Int, snap: Boolean = false, snapIds: Set<Long> = emptySet()) {
        val pile = piles[seat] ?: return
        if (pile.isEmpty()) return
        if (pile.size > MAX_PILE_CHIPS) colorUp(pile)
        pile.sortWith(compareByDescending<ChipEntity> { it.denom }.thenBy { it.id })
        val columnCount = ((pile.size + ROWS_PER_COLUMN - 1) / ROWS_PER_COLUMN).coerceAtLeast(1)
        val anchor = TableGeometry.seatStackAnchor(seat, seatCount, columnCount)
        val yaw = TableGeometry.seatCardYaw(seat, seatCount)
        val tangentX = kotlin.math.cos(yaw)
        val tangentZ = -kotlin.math.sin(yaw)
        // 牌面局部 +Z 方向（朝桌沿/座位外侧）
        val outwardX = kotlin.math.sin(yaw)
        val outwardZ = kotlin.math.cos(yaw)
        pile.forEachIndexed { index, chip ->
            // 与旧 2D 一致：整堆按面额统一排序后，按每摞 12 枚依次累加
            val column = index / ROWS_PER_COLUMN
            val row = index % ROWS_PER_COLUMN
            chip.inSeatPile = seat
            chip.inPot = false
            chip.flying = false
            chip.column = column
            chip.row = row
            val off = TableGeometry.stackPileOffset(column, columnCount)
            val jx = TableGeometry.pseudoSigned(chip.id * 37 + 3) * 0.003f
            val jz = TableGeometry.pseudoSigned(chip.id * 53 + 7) * 0.003f
            chip.targetX = anchor.x + tangentX * off.x + outwardX * off.z + jx
            chip.targetZ = anchor.z + tangentZ * off.x + outwardZ * off.z + jz
            chip.targetY = row * (TableGeometry.CHIP_H + 0.0006f)
            if (snap || chip.id in snapIds || !chip.hasTarget && chip.inSeatPile != seat) {
                chip.x = chip.targetX
                chip.y = chip.targetY
                chip.z = chip.targetZ
                chip.hasTarget = false
            } else {
                chip.hasTarget = (abs(chip.x - chip.targetX) > 0.0005f ||
                    abs(chip.y - chip.targetY) > 0.0005f ||
                    abs(chip.z - chip.targetZ) > 0.0005f)
                if (!chip.hasTarget) {
                    chip.x = chip.targetX
                    chip.y = chip.targetY
                    chip.z = chip.targetZ
                }
            }
            chip.vx = 0f; chip.vy = 0f; chip.vz = 0f; chip.asleep = true
        }
    }

    private fun colorUp(pile: MutableList<ChipEntity>) {
        val total = pile.sumOf { it.denom }
        val target = ChipDenominations.decomposeMin(total, minChip, maxChip)
        if (target.values.sum() >= pile.size) return
        pile.clear()
        target.forEach { (denom, count) ->
            repeat(count) { pile += newChip(denom) }
        }
    }

    private fun takeChips(seat: Int, pile: MutableList<ChipEntity>, amount: Int): List<ChipEntity> {
        if (amount <= 0 || pile.isEmpty()) return emptyList()
        val value = amount.coerceAtMost(pile.sumOf { it.denom })
        if (value <= 0) return emptyList()
        val plan = ChipAllocator.planExchange(pile.map { it.denom }, value, maxChip)
        if (plan.reuse.isEmpty() && plan.shortfall <= 0) return emptyList()
        val remove = (plan.reuse + plan.destroy).toSet()
        val kept = pile.filterIndexed { index, _ -> index !in remove }
        val reused = plan.reuse.map { pile[it] }
        pile.clear()
        pile += kept
        val fresh = mutableListOf<Long>()
        plan.change.forEach { (denom, count) ->
            repeat(count) {
                val chip = newChip(denom)
                pile += chip
                fresh += chip.id
            }
        }
        if (fresh.isNotEmpty()) layoutPile(seat, snapIds = fresh.toSet())
        else layoutPile(seat)

        val result = mutableListOf<ChipEntity>()
        reused.forEach { chip ->
            chip.inSeatPile = -1
            chip.hasTarget = false
            chip.flying = true
            result += chip
        }
        val anchor = pileAnchor(seat, pile.size)
        ChipDenominations.decompose(plan.shortfall, maxChip).forEach { (denom, count) ->
            repeat(count) {
                val chip = newChip(denom)
                chip.inSeatPile = -1
                chip.x = anchor.x + TableGeometry.pseudoSigned(chip.id * 3 + 1) * 0.14f
                chip.z = anchor.z + TableGeometry.pseudoSigned(chip.id * 5 + 2) * 0.14f
                chip.y = 0.06f + TableGeometry.pseudoRandom(chip.id * 7 + 3) * 0.10f
                chip.flying = true
                result += chip
            }
        }
        return result
    }

    // ------------------------------------------------------------------
    // 筹码飞行动画
    // ------------------------------------------------------------------

    private fun startBet(flight: ChipFlight, snapshot: TableUiSnapshot, nowNanos: Long) {
        val amount = flight.amount
        if (amount <= 0) return
        val pile = piles.getOrPut(flight.seat) { mutableListOf() }
        if (pile.isEmpty()) {
            val player = snapshot.players.firstOrNull { it.seat == flight.seat } ?: return
            buildPile(flight.seat, stackBeforeBets(player), snap = true)
        }
        val taken = takeChips(flight.seat, pile, amount)
        if (taken.isEmpty()) return
        val staggerNs = ChipFlightTiming.betStaggerMs(taken.size) * 1_000_000L
        val durationNs = ChipFlightTiming.BET_FLY_MS * 1_000_000L
        taken.forEachIndexed { index, chip ->
            val landing = TableGeometry.potLanding(chip.id)
            val fromX = chip.x
            val fromY = chip.y
            val fromZ = chip.z
            val dist = hypot(landing.x - fromX, landing.z - fromZ)
            val arc = (0.28f + dist * 0.10f).coerceIn(0.35f, 1.3f)
            val spin = TableGeometry.pseudoSigned(chip.id * 23 + 9) * 1.6f
            flying += chip
            anims += FlightAnim(
                chip = chip,
                kind = ChipFlightKind.BET,
                startNanos = nowNanos,
                delayNanos = index * staggerNs,
                durationNanos = durationNs,
                fromX = fromX,
                fromY = fromY,
                fromZ = fromZ,
                arc = arc,
                targetX = landing.x,
                targetZ = landing.z,
                fromYaw = chip.yaw,
                spin = spin,
            ) {
                flying.remove(chip)
                landChipInPot(chip, landing.x, landing.z)
                finishFlight()
            }
            pending++
        }
    }

    private fun startRefund(flight: ChipFlight, snapshot: TableUiSnapshot, nowNanos: Long) {
        val amount = flight.amount
        if (amount <= 0) return
        val value = amount.coerceAtMost(pot.sumOf { it.denom })
        if (value <= 0) return
        val plan = ChipAllocator.planExchange(pot.map { it.denom }, value, maxChip)
        if (plan.reuse.isEmpty() && plan.shortfall <= 0 && plan.destroy.isEmpty()) return
        val remove = (plan.reuse + plan.destroy).toSet()
        val reused = plan.reuse.map { pot[it] }
        val destroyed = plan.destroy.map { pot[it] }
        val left = pot.filterIndexed { index, _ -> index !in remove }
        pot.clear()
        pot += left
        val split = destroyed.firstOrNull()
        val splitX = split?.x ?: TableGeometry.POT_CX
        val splitZ = split?.z ?: TableGeometry.POT_CZ
        val splitY = split?.y ?: 0f

        plan.change.forEach { (denom, count) ->
            repeat(count) {
                val chip = newChip(denom)
                val p = TableGeometry.clampToFelt(
                    splitX + TableGeometry.pseudoSigned(chip.id * 7 + 1) * 0.12f,
                    splitZ + TableGeometry.pseudoSigned(chip.id * 11 + 2) * 0.10f,
                    TableGeometry.CHIP_R + 0.01f,
                )
                chip.x = p.x
                chip.z = p.z
                chip.y = supportTopAt(chip.x, chip.z, chip) + 0.03f
                chip.inPot = true
                chip.inSeatPile = -1
                chip.asleep = false
                chip.restTime = 0f
                pot += chip
            }
        }
        if (pot.isNotEmpty()) wakeAllPot()

        val flyingChips = reused.toMutableList()
        ChipDenominations.decompose(plan.shortfall, maxChip).forEach { (denom, count) ->
            repeat(count) {
                val chip = newChip(denom)
                chip.x = splitX
                chip.z = splitZ
                chip.y = splitY
                chip.inPot = false
                chip.inSeatPile = -1
                flyingChips += chip
            }
        }
        if (flyingChips.isEmpty()) return
        val staggerNs = ChipFlightTiming.betStaggerMs(flyingChips.size) * 1_000_000L
        val durationNs = ChipFlightTiming.BET_FLY_MS * 1_000_000L
        val anchor = pileAnchor(flight.seat, piles[flight.seat]?.size ?: 0)
        flyingChips.forEachIndexed { index, chip ->
            val (fromX, fromY, fromZ) = Triple(chip.x, chip.y, chip.z)
            val jx = TableGeometry.pseudoSigned(chip.id * 29 + 3) * 0.05f
            val jz = TableGeometry.pseudoSigned(chip.id * 31 + 5) * 0.05f
            val tx = anchor.x + jx
            val tz = anchor.z + jz
            val dist = hypot(tx - fromX, tz - fromZ)
            val arc = (0.28f + dist * 0.10f).coerceIn(0.35f, 1.3f)
            chip.flying = true
            chip.hasTarget = false
            flying += chip
            anims += FlightAnim(
                chip = chip,
                kind = ChipFlightKind.REFUND,
                startNanos = nowNanos,
                delayNanos = index * staggerNs,
                durationNanos = durationNs,
                fromX = fromX,
                fromY = fromY,
                fromZ = fromZ,
                arc = arc,
                targetSeat = flight.seat,
                targetX = tx,
                targetZ = tz,
                fromYaw = chip.yaw,
                spin = TableGeometry.pseudoSigned(chip.id * 41 + 7) * 1.2f,
            ) {
                flying.remove(chip)
                chip.flying = false
                chip.inPot = false
                val pile = piles.getOrPut(flight.seat) { mutableListOf() }
                pile += chip
                layoutPile(flight.seat)
                finishFlight()
            }
            pending++
        }
    }

    private fun startWin(flight: ChipFlight, snapshot: TableUiSnapshot, nowNanos: Long) {
        if (winFlying) return
        if (flight.winShares.isEmpty()) return
        if (pot.isEmpty() && flight.potStack.isNotEmpty()) seedPot(flight.potStack)
        if (pot.isEmpty()) return
        winFlying = true
        val chips = pot.toList()
        pot.clear()
        potPhysicsActive = false
        val groups = ChipAllocator.allocateIndices(chips.map { it.denom }, flight.winShares)
        val total = groups.values.sumOf { it.size }
        val staggerNs = ChipFlightTiming.winStaggerMs(total) * 1_000_000L
        val owner = HashMap<Int, Int>()
        val orderInGroup = HashMap<Int, Int>()
        val groupIndex = HashMap<Int, Int>()
        var gi = 0
        groups.forEach { (seat, indices) ->
            groupIndex[seat] = gi++
            indices.forEachIndexed { order, chipIndex ->
                owner[chipIndex] = seat
                orderInGroup[chipIndex] = order
            }
        }
        chips.forEachIndexed { chipIndex, chip ->
            val seat = owner[chipIndex] ?: run {
                pot += chip
                return@forEachIndexed
            }
            val pile = piles.getOrPut(seat) { mutableListOf() }
            val anchor = pileAnchor(seat, pile.size)
            val fromX = chip.x
            val fromY = chip.y
            val fromZ = chip.z
            val tx = anchor.x + TableGeometry.pseudoSigned(chip.id * 43 + 3) * 0.05f
            val tz = anchor.z + TableGeometry.pseudoSigned(chip.id * 47 + 5) * 0.05f
            val dist = hypot(tx - fromX, tz - fromZ)
            val arc = (0.30f + dist * 0.10f).coerceIn(0.35f, 1.3f)
            val delayMs = ChipFlightTiming.WIN_LEAD_MS +
                ChipFlightTiming.WIN_GROUP_MS * (groupIndex[seat] ?: 0) +
                (orderInGroup[chipIndex] ?: 0) * ChipFlightTiming.winStaggerMs(total)
            chip.inPot = false
            chip.flying = true
            chip.hasTarget = false
            flying += chip
            anims += FlightAnim(
                chip = chip,
                kind = ChipFlightKind.WIN,
                startNanos = nowNanos,
                delayNanos = delayMs * 1_000_000L,
                durationNanos = ChipFlightTiming.WIN_FLY_MS * 1_000_000L,
                fromX = fromX,
                fromY = fromY,
                fromZ = fromZ,
                arc = arc,
                targetSeat = seat,
                targetX = tx,
                targetZ = tz,
                fromYaw = chip.yaw,
                spin = TableGeometry.pseudoSigned(chip.id * 53 + 11) * 1.4f,
            ) {
                flying.remove(chip)
                chip.flying = false
                chip.inPot = false
                pile += chip
                layoutPile(seat)
                finishFlight()
            }
            pending++
        }
        if (pot.isNotEmpty()) wakeAllPot()
        if (pending == 0) winFlying = false
    }

    private fun finishFlight() {
        pending = (pending - 1).coerceAtLeast(0)
        if (pending == 0) winFlying = false
    }

    private fun settleFlightsNow() {
        if (anims.isEmpty()) return
        val done = anims.toList()
        anims.clear()
        done.forEach { f ->
            val chip = f.chip
            chip.x = f.targetX
            chip.z = f.targetZ
            chip.y = when (f.kind) {
                ChipFlightKind.BET -> supportTopAt(f.targetX, f.targetZ, chip) + 0.10f
                else -> seatPileTop(f.targetSeat) + 0.04f
            }
            chip.yaw = f.fromYaw + f.spin
            f.onDone()
        }
    }

    // ------------------------------------------------------------------
    // 底池物理（扁圆柱筹码：水平碰撞推开、竖直叠放、不穿模）
    // ------------------------------------------------------------------

    private fun landChipInPot(chip: ChipEntity, tx: Float, tz: Float) {
        val clamped = TableGeometry.clampToFelt(tx, tz, TableGeometry.CHIP_R + 0.005f)
        val support = supportTopAt(clamped.x, clamped.z, chip)
        chip.inPot = true
        chip.inSeatPile = -1
        chip.flying = false
        chip.hasTarget = false
        chip.x = clamped.x
        chip.z = clamped.z
        chip.y = support + 0.10f
        chip.vx = TableGeometry.pseudoSigned(chip.id * 7 + 3) * 0.18f
        chip.vz = TableGeometry.pseudoSigned(chip.id * 11 + 5) * 0.12f
        chip.vy = -0.35f
        chip.yawVel = TableGeometry.pseudoSigned(chip.id * 13 + 9) * 2.0f
        chip.asleep = false
        chip.restTime = 0f
        pot += chip
        potPhysicsActive = true
    }

    private fun seedPot(stack: List<Int>) {
        pot.clear()
        potPhysicsActive = false
        stack.forEachIndexed { index, denom ->
            val chip = newChip(denom)
            val p = TableGeometry.potLanding(index * 17L + 31L)
            chip.x = p.x
            chip.z = p.z
            chip.y = 0.12f + TableGeometry.pseudoRandom(index * 19L + 5L) * 0.18f
            chip.vx = TableGeometry.pseudoSigned(chip.id * 7 + 3) * 0.12f
            chip.vz = TableGeometry.pseudoSigned(chip.id * 11 + 5) * 0.10f
            chip.inPot = true
            chip.inSeatPile = -1
            chip.asleep = false
            chip.restTime = 0f
            pot += chip
        }
        if (pot.isNotEmpty()) {
            potPhysicsActive = true
            var guard = 0
            while (potPhysicsActive && guard < 360) {
                stepPotPhysics(1f / 120f)
                guard++
            }
        }
    }

    private fun wakeAllPot() {
        pot.forEach {
            it.asleep = false
            it.restTime = 0f
        }
        potPhysicsActive = pot.isNotEmpty()
    }

    private fun supportTopAt(x: Float, z: Float, exclude: ChipEntity?): Float {
        var top = 0f
        for (c in pot) {
            if (c === exclude || c.flying) continue
            val dx = c.x - x
            val dz = c.z - z
            if (dx * dx + dz * dz <= SUPPORT_DIST * SUPPORT_DIST) {
                val t = c.y + TableGeometry.CHIP_H
                if (t > top) top = t
            }
        }
        return top
    }

    private fun supportTopBelow(c: ChipEntity): Float {
        var top = 0f
        for (o in pot) {
            if (o === c || o.flying) continue
            val dx = o.x - c.x
            val dz = o.z - c.z
            if (dx * dx + dz * dz <= SUPPORT_DIST * SUPPORT_DIST) {
                val topY = o.y + TableGeometry.CHIP_H
                if (topY <= c.y + 0.035f && topY > top) top = topY
            }
        }
        return top
    }

    private fun seatPileTop(seat: Int): Float {
        val pile = piles[seat] ?: return 0f
        var top = 0f
        pile.forEach { val t = it.targetY + TableGeometry.CHIP_H; if (t > top) top = t }
        return top
    }

    private fun pileAnchor(seat: Int, pileSize: Int): XZ {
        val cols = if (pileSize <= 0) 1 else (pileSize + ROWS_PER_COLUMN - 1) / ROWS_PER_COLUMN
        return TableGeometry.seatStackAnchor(seat, seatCount, cols)
    }

    private fun stepPotPhysics(dt: Float) {
        if (pot.isEmpty()) {
            potPhysicsActive = false
            return
        }
        var anyAwake = false
        for (c in pot) {
            if (c.asleep || c.flying) continue
            anyAwake = true
            c.vy -= GRAVITY * dt
            c.x += c.vx * dt
            c.y += c.vy * dt
            c.z += c.vz * dt
            c.yaw += c.yawVel * dt
            val drag = exp(-0.35f * dt)
            c.vx *= drag
            c.vz *= drag
            c.yawVel *= exp(-0.8f * dt)
        }
        if (!anyAwake) {
            potPhysicsActive = false
            return
        }
        repeat(4) {
            for (i in pot.indices) {
                val a = pot[i]
                for (j in i + 1 until pot.size) {
                    val b = pot[j]
                    if (a.asleep && b.asleep) continue
                    if (a.flying || b.flying) continue
                    resolvePair(a, b)
                }
            }
            for (c in pot) {
                if (c.asleep || c.flying) continue
                val clamped = TableGeometry.clampToFelt(c.x, c.z, TableGeometry.CHIP_R + 0.005f)
                if (clamped.x != c.x || clamped.z != c.z) {
                    c.x = clamped.x
                    c.z = clamped.z
                    c.vx *= 0.5f
                    c.vz *= 0.5f
                }
            }
        }
        for (c in pot) {
            if (c.asleep || c.flying) continue
            val support = maxOf(0f, supportTopBelow(c))
            if (c.y <= support + 0.002f) {
                if (c.y < support) c.y = support
                if (c.vy < -0.55f) {
                    c.vy = -c.vy * 0.22f
                    c.vx *= 0.86f
                    c.vz *= 0.86f
                    c.restTime = 0f
                } else {
                    c.vy = 0f
                    val f = exp(-8f * dt)
                    c.vx *= f
                    c.vz *= f
                    c.yawVel *= exp(-10f * dt)
                    val hs = c.vx * c.vx + c.vz * c.vz
                    if (hs < 0.0016f && abs(c.yawVel) < 0.15f) {
                        c.restTime += dt
                        if (c.restTime > 0.12f && !overlapsAnyPotChip(c)) {
                            c.asleep = true
                            c.vx = 0f; c.vy = 0f; c.vz = 0f; c.yawVel = 0f
                        }
                    } else {
                        c.restTime = 0f
                    }
                }
            } else {
                c.restTime = 0f
            }
        }
        potPhysicsActive = pot.any { !it.asleep && !it.flying }
    }

    private fun overlapsAnyPotChip(c: ChipEntity): Boolean {
        val cTop = c.y + TableGeometry.CHIP_H
        for (o in pot) {
            if (o === c || o.flying) continue
            val dx = o.x - c.x
            val dz = o.z - c.z
            if (dx * dx + dz * dz >= TableGeometry.CHIP_DIAMETER * TableGeometry.CHIP_DIAMETER) continue
            val overlapV = min(cTop, o.y + TableGeometry.CHIP_H) - max(c.y, o.y)
            if (overlapV > 0.0025f) return true
        }
        return false
    }

    private fun resolvePair(a: ChipEntity, b: ChipEntity) {
        val dx = b.x - a.x
        val dz = b.z - a.z
        val d2 = dx * dx + dz * dz
        val minDist = TableGeometry.CHIP_DIAMETER
        if (d2 >= minDist * minDist) return
        val aTop = a.y + TableGeometry.CHIP_H
        val bTop = b.y + TableGeometry.CHIP_H
        val overlapV = min(aTop, bTop) - max(a.y, b.y)
        if (overlapV <= 0.0025f) return
        val d = sqrt(d2.coerceAtLeast(1e-8f))
        if (d < SUPPORT_DIST) {
            // 水平几乎对齐：一枚落在另一枚上，竖直叠放
            when {
                a.y > b.y + TableGeometry.CHIP_H * 0.45f -> {
                    a.y = max(a.y, b.y + TableGeometry.CHIP_H)
                    if (a.vy < 0f) {
                        if (a.vy < -0.55f) a.vy = -a.vy * 0.2f else a.vy = 0f
                    }
                    a.vx *= 0.9f; a.vz *= 0.9f
                    return
                }
                b.y > a.y + TableGeometry.CHIP_H * 0.45f -> {
                    b.y = max(b.y, a.y + TableGeometry.CHIP_H)
                    if (b.vy < 0f) {
                        if (b.vy < -0.55f) b.vy = -b.vy * 0.2f else b.vy = 0f
                    }
                    b.vx *= 0.9f; b.vz *= 0.9f
                    return
                }
            }
        }
        // 同层重叠：沿水平法线推开（位置修正 + 冲量），保证不穿模
        val nx = if (d > 1e-5f) dx / d else 1f
        val nz = if (d > 1e-5f) dz / d else 0f
        val overlap = minDist - d
        val push = overlap * 0.5f + 0.0002f
        if (a.asleep && push > 0.0005f) { a.asleep = false; a.restTime = 0f }
        if (b.asleep && push > 0.0005f) { b.asleep = false; b.restTime = 0f }
        if (!a.asleep) { a.x -= nx * push; a.z -= nz * push }
        if (!b.asleep) { b.x += nx * push; b.z += nz * push }
        val rvx = b.vx - a.vx
        val rvz = b.vz - a.vz
        val vn = rvx * nx + rvz * nz
        if (vn < 0f) {
            val j = -(1.15f) * vn * 0.5f
            if (!a.asleep) { a.vx -= j * nx; a.vz -= j * nz }
            if (!b.asleep) { b.vx += j * nx; b.vz += j * nz }
        }
        // 水平摩擦
        if (!a.asleep) { a.vx *= 0.98f; a.vz *= 0.98f }
        if (!b.asleep) { b.vx *= 0.98f; b.vz *= 0.98f }
    }

    // ------------------------------------------------------------------
    // 每帧推进
    // ------------------------------------------------------------------

    fun step(nowNanos: Long, dtSeconds: Float) {
        val dt = dtSeconds.coerceIn(0f, 0.05f)
        // 1) 飞行筹码
        if (anims.isNotEmpty()) {
            val done = mutableListOf<FlightAnim>()
            for (f in anims) {
                val elapsed = nowNanos - f.startNanos - f.delayNanos
                val chip = f.chip
                if (elapsed < 0) {
                    chip.x = f.fromX
                    chip.y = f.fromY
                    chip.z = f.fromZ
                    continue
                }
                val t = (elapsed.toDouble() / f.durationNanos.toDouble()).coerceIn(0.0, 1.0)
                val e = (t * t * (3.0 - 2.0 * t)).toFloat()
                val targetY = when (f.kind) {
                    ChipFlightKind.BET -> supportTopAt(f.targetX, f.targetZ, chip) + 0.10f
                    else -> seatPileTop(f.targetSeat) + 0.04f
                }
                chip.x = f.fromX + (f.targetX - f.fromX) * e
                chip.z = f.fromZ + (f.targetZ - f.fromZ) * e
                chip.y = f.fromY + (targetY - f.fromY) * e +
                    sin(e * PI.toFloat()) * f.arc
                chip.yaw = f.fromYaw + f.spin * e
                if (t >= 1.0) done += f
            }
            if (done.isNotEmpty()) {
                anims.removeAll(done.toSet())
                done.forEach { f ->
                    f.onDone()
                }
            }
        }
        // 2) 底池物理
        if (potPhysicsActive) {
            physicsAccumulator += dt
            var steps = 0
            val sub = 1f / 120f
            while (physicsAccumulator >= sub && steps < 5) {
                stepPotPhysics(sub)
                physicsAccumulator -= sub
                steps++
            }
            if (physicsAccumulator > 0.1f) physicsAccumulator = 0f
        } else {
            physicsAccumulator = 0f
        }
        // 3) 座位堆平滑归位
        for ((_, pile) in piles) {
            for (chip in pile) {
                if (!chip.hasTarget || chip.flying) continue
                val k = 1f - exp(-16f * dt)
                chip.x += (chip.targetX - chip.x) * k
                chip.y += (chip.targetY - chip.y) * k
                chip.z += (chip.targetZ - chip.z) * k
                if (abs(chip.x - chip.targetX) < 0.0005f &&
                    abs(chip.y - chip.targetY) < 0.0005f &&
                    abs(chip.z - chip.targetZ) < 0.0005f
                ) {
                    chip.x = chip.targetX
                    chip.y = chip.targetY
                    chip.z = chip.targetZ
                    chip.hasTarget = false
                }
            }
        }
        // 4) 清理已经飞完的弃牌状态
        val it = holeStates.entries.iterator()
        while (it.hasNext()) {
            val st = it.next().value
            if (st.foldStartNanos != Long.MAX_VALUE &&
                nowNanos > st.foldStartNanos + FOLD_DURATION_NS + 120_000_000L
            ) {
                it.remove()
            }
        }
    }

    // ------------------------------------------------------------------
    // 扑克牌动画状态
    // ------------------------------------------------------------------

    private fun syncCards(snapshot: TableUiSnapshot, nowNanos: Long) {
        // 手牌
        val seats = snapshot.players.map { it.seat }.toSet()
        holeStates.keys.retainAll(seats)
        val ordered = snapshot.players.sortedBy { it.seat }
        ordered.forEachIndexed { order, p ->
            val existing = holeStates[p.seat]
            if (!p.inHand || p.folded) {
                if (p.folded) {
                    if (existing != null && existing.foldStartNanos == Long.MAX_VALUE) {
                        existing.foldStartNanos = nowNanos
                        existing.foldFaceUp = existing.faceUp
                    }
                } else if (existing != null && existing.foldStartNanos == Long.MAX_VALUE) {
                    holeStates.remove(p.seat)
                }
                return@forEachIndexed
            }
            if (p.hole.size < 2) return@forEachIndexed
            val cards = p.hole.take(2)
            if (existing == null || existing.cards != cards) {
                val dealStart = nowNanos
                val baseDelay = order * 45_000_000L
                val step = 90_000_000L
                val dur = 320_000_000L
                val flipDelay = 70_000_000L
                val flipStart = if (p.faceUp) {
                    dealStart + baseDelay + step + dur + 30_000_000L
                } else {
                    Long.MAX_VALUE
                }
                holeStates[p.seat] = SeatHoleAnim(
                    seat = p.seat,
                    cards = cards,
                    faceUp = p.faceUp,
                    dealStartNanos = dealStart,
                    dealDelayNanos = baseDelay,
                    dealStepNanos = step,
                    dealDurationNanos = dur,
                    flipStartNanos = flipStart,
                    flipDelayNanos = flipDelay,
                    flipDurationNanos = 240_000_000L,
                )
            } else {
                // 时光机回退等情况下，可能从「已弃牌」回到未弃牌状态：取消弃牌动画
                if (existing.foldStartNanos != Long.MAX_VALUE && !p.folded) {
                    existing.foldStartNanos = Long.MAX_VALUE
                }
                if (p.faceUp && !existing.faceUp) {
                    existing.faceUp = true
                    existing.flipStartNanos = nowNanos
                } else if (!p.faceUp && existing.faceUp) {
                    existing.faceUp = false
                    existing.flipStartNanos = Long.MAX_VALUE
                }
            }
        }
        // 公共牌
        val board = snapshot.board
        boardStates.keys.retainAll(board.indices.toSet())
        for (i in board.indices) {
            val existing = boardStates[i]
            if (existing != null && existing.card == board[i]) continue
            boardStates.remove(i)
        }
        var newIndex = 0
        val staggerNs = BoardRevealTiming.DEAL_STAGGER_MS * 1_000_000L
        val dealNs = BoardRevealTiming.DEAL_MS * 1_000_000L
        val flipDelayNs = BoardRevealTiming.FLIP_DELAY_MS * 1_000_000L
        val flipNs = BoardRevealTiming.FLIP_MS * 1_000_000L
        for (i in board.indices) {
            if (boardStates.containsKey(i)) continue
            val delay = newIndex * staggerNs
            boardStates[i] = BoardSlotAnim(
                index = i,
                card = board[i],
                dealStartNanos = nowNanos,
                dealDelayNanos = delay,
                dealDurationNanos = dealNs,
                flipStartNanos = nowNanos + delay + dealNs + flipDelayNs,
                flipDurationNanos = flipNs,
            )
            newIndex++
        }
    }

    fun collectCards(nowNanos: Long): List<CardDraw> {
        val snap = latestSnap ?: return emptyList()
        val out = ArrayList<CardDraw>(24)
        val n = seatCount
        // 公共牌
        for (i in 0 until TableGeometry.BOARD_CARDS) {
            val st = boardStates[i] ?: continue
            val dealStart = st.dealStartNanos + st.dealDelayNanos
            val t = ((nowNanos - dealStart).toDouble() / st.dealDurationNanos).coerceIn(0.0, 1.0)
            val e = smoothF(t)
            val fx = TableGeometry.boardSlotX(i)
            val fz = TableGeometry.BOARD_Z
            val fy = TableGeometry.CARD_T * 0.5f + 0.004f
            val x = TableGeometry.DEAL_X + (fx - TableGeometry.DEAL_X) * e
            val z = TableGeometry.DEAL_Z + (fz - TableGeometry.DEAL_Z) * e
            val y = TableGeometry.DEAL_Y + (fy - TableGeometry.DEAL_Y) * e +
                sin(e * PI.toFloat()) * 0.34f
            val roll: Float
            if (t < 1.0) {
                roll = PI.toFloat()
            } else {
                val ft = ((nowNanos - st.flipStartNanos).toDouble() / st.flipDurationNanos)
                    .coerceIn(0.0, 1.0)
                roll = PI.toFloat() * (1f - smoothF(ft))
            }
            out += CardDraw(
                card = st.card,
                faceUp = t >= 1.0 && nowNanos >= st.flipStartNanos + st.flipDurationNanos,
                rollRad = roll,
                x = x, y = y, z = z,
                yaw = 0f,
                scale = 0.86f + 0.14f * e,
                highlight = t >= 1f && st.card in snap.winnerCards,
                ownerSeat = -1,
                slotIndex = i,
            )
        }
        // 玩家手牌
        for ((seat, st) in holeStates) {
            val folding = st.foldStartNanos != Long.MAX_VALUE
            val foldT = if (folding) {
                ((nowNanos - st.foldStartNanos).toDouble() / FOLD_DURATION_NS).coerceIn(0.0, 1.0)
            } else 0.0
            if (folding && foldT >= 1.0) continue
            val yaw = TableGeometry.seatCardYaw(seat, n)
            val pileSize = piles[seat]?.size ?: 0
            val pileCols = if (pileSize <= 0) 1 else (pileSize + ROWS_PER_COLUMN - 1) / ROWS_PER_COLUMN
            for (cardIndex in 0..1) {
                val card = st.cards.getOrNull(cardIndex) ?: continue
                val finalPos = TableGeometry.seatHoleCardCenter(seat, n, cardIndex, pileCols)
                val holeT = TableGeometry.CARD_T * TableGeometry.HOLE_CARD_SCALE
                val fy = holeT * 0.5f + 0.004f + cardIndex * 0.0012f
                val dealStart = st.dealStartNanos + st.dealDelayNanos + cardIndex * st.dealStepNanos
                val t = ((nowNanos - dealStart).toDouble() / st.dealDurationNanos)
                    .coerceIn(0.0, 1.0)
                val e = smoothF(t)
                var x = TableGeometry.DEAL_X + (finalPos.x - TableGeometry.DEAL_X) * e
                var z = TableGeometry.DEAL_Z + (finalPos.z - TableGeometry.DEAL_Z) * e
                var y = TableGeometry.DEAL_Y + (fy - TableGeometry.DEAL_Y) * e +
                    sin(e * PI.toFloat()) * 0.34f
                var curYaw = yaw
                var scale = (0.86f + 0.14f * e) * TableGeometry.HOLE_CARD_SCALE
                var roll = PI.toFloat()
                if (!folding) {
                    if (t >= 1.0) {
                        if (st.faceUp) {
                            val flipStart = st.flipStartNanos + cardIndex * st.flipDelayNanos
                            if (flipStart == Long.MAX_VALUE || nowNanos < flipStart) {
                                roll = PI.toFloat()
                            } else {
                                val ft = ((nowNanos - flipStart).toDouble() / st.flipDurationNanos)
                                    .coerceIn(0.0, 1.0)
                                roll = PI.toFloat() * (1f - smoothF(ft))
                            }
                        } else {
                            roll = PI.toFloat()
                        }
                    }
                } else {
                    val fe = smoothF(foldT)
                    val tx = 0.30f + cardIndex * 0.18f
                    val tz = 0.88f - cardIndex * 0.06f
                    x = finalPos.x + (tx - finalPos.x) * fe
                    z = finalPos.z + (tz - finalPos.z) * fe
                    y = fy + sin(fe * PI.toFloat()) * 0.30f + 0.002f
                    curYaw = yaw + fe * 1.5f
                    scale = TableGeometry.HOLE_CARD_SCALE * (1f - 0.72f * fe)
                    roll = if (st.foldFaceUp) 0f else PI.toFloat()
                }
                val flipDone = if (!st.faceUp) {
                    false
                } else if (folding) {
                    true
                } else {
                    val flipStart = st.flipStartNanos + cardIndex * st.flipDelayNanos
                    flipStart != Long.MAX_VALUE && nowNanos >= flipStart + st.flipDurationNanos
                }
                val faceUpNow = if (folding) st.foldFaceUp else (t >= 1f && flipDone)
                out += CardDraw(
                    card = card,
                    faceUp = faceUpNow,
                    rollRad = roll,
                    x = x, y = y, z = z,
                    yaw = curYaw,
                    scale = scale,
                    highlight = !folding && t >= 1f && card in snap.winnerCards,
                    ownerSeat = if (folding) -1 else seat,
                    slotIndex = -1,
                )
            }
        }
        return out
    }

    fun isAnimating(nowNanos: Long): Boolean {
        if (pending > 0 || anims.isNotEmpty() || potPhysicsActive || hasSmoothMotion) return true
        for (b in boardStates.values) {
            if (nowNanos < b.flipStartNanos + b.flipDurationNanos) return true
            if (nowNanos < b.dealStartNanos + b.dealDelayNanos + b.dealDurationNanos) return true
        }
        for (st in holeStates.values) {
            val dealEnd = st.dealStartNanos + st.dealDelayNanos + st.dealStepNanos + st.dealDurationNanos
            if (nowNanos < dealEnd) return true
            if (st.foldStartNanos != Long.MAX_VALUE && nowNanos < st.foldStartNanos + FOLD_DURATION_NS) return true
            if (st.faceUp && st.flipStartNanos != Long.MAX_VALUE &&
                nowNanos < st.flipStartNanos + st.flipDelayNanos + st.flipDurationNanos
            ) return true
        }
        return false
    }

    // ------------------------------------------------------------------
    // 渲染数据访问
    // ------------------------------------------------------------------

    /** 遍历所有筹码（座位堆 + 底池 + 飞行）。回调在 GL 线程、渲染阶段调用。 */
    fun forEachChip(block: (ChipEntity) -> Unit) {
        for (pile in piles.values) for (chip in pile) block(chip)
        for (chip in pot) block(chip)
        for (chip in flying) block(chip)
    }

    private fun smoothF(t: Double): Float {
        val c = t.coerceIn(0.0, 1.0)
        return (c * c * (3.0 - 2.0 * c)).toFloat()
    }

    private fun stackBeforeBets(player: PlayerSnap): Int {
        val before = if (player.winAmount > 0) {
            player.chips - player.winAmount
        } else {
            player.chips + player.totalCommitted
        }
        return before.coerceAtLeast(0)
    }

    companion object {
        private const val ROWS_PER_COLUMN = 12
        private const val MAX_PILE_CHIPS = 48
        private const val GRAVITY = 9.8f
        private const val SUPPORT_DIST = TableGeometry.CHIP_R * 0.65f
        private const val FOLD_DURATION_NS = 640_000_000L
    }
}
