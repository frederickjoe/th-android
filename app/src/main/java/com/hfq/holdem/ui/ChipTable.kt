package com.hfq.holdem.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.hfq.holdem.engine.ChipAllocator
import com.hfq.holdem.engine.ChipDenominations
import kotlinx.coroutines.flow.first
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * 牌桌上的筹码实体层。
 *
 * 和网页版同一套模型：每一枚筹码都是一个持久实体（面额、坐标、正/侧视图），
 * 底池筹码只通过「下注飞行」累积，结算时同一批实体逐枚飞向赢家，
 * 不会按底池金额重新生成。这样下注、找零、退款、摊牌全程都是同一堆钱在动。
 */

/** 筹码边缘花纹：8 块色斑，每块 0.30 弧度，沿圆周均分。 */
private const val CHIP_SPOT_COUNT = 8
private const val CHIP_SPOT_ANGLE_RAD = 0.30f

/**
 * 座位筹码的侧视尺寸（相对筹码直径）。
 *
 * 侧视图是矩形，同样直径下比圆形正面更显大，所以宽度取正面的 86%；
 * 厚度在此基础上再按 [SIDE_CHIP_THICKNESS] 收薄，避免看着笨重。
 */
private const val SIDE_CHIP_WIDTH_SCALE = 0.72f
private const val SIDE_CHIP_THICKNESS = 0.17f

/**
 * 侧视图柱面的横向明暗 stops。
 *
 * 侧面看到的是圆柱轮廓的一半：中间正对观察者（θ=0），两侧是切线（θ=±π/2）。
 * 亮度按 cos(θ) 衰减，这里换算成「叠加多少黑色」：中间 0，两侧最深。
 * 用 24 段折线逼近余弦，确保渐变平滑，不会在中间或边缘出现明显的条带。
 */
private const val CHIP_CYLINDER_STEPS = 32

/**
 * 压暗曲线：中间保持底色，越靠近左右切线越暗；指数 1.15 让暗部更集中在两侧，
 * 把「中间亮、两侧暗」的对比拉开，但中间仍是一条干净的亮带而不是勾边。
 */
private const val CHIP_CYLINDER_DARK_MAX = 0.80f
private const val CHIP_CYLINDER_DARK_POWER = 1.15f
private val chipCylinderStops: Array<Pair<Float, Color>> =
    Array(CHIP_CYLINDER_STEPS + 1) { index ->
        val u = index.toFloat() / CHIP_CYLINDER_STEPS
        val normalized = 2f * u - 1f
        val profile = sqrt((1f - normalized * normalized).coerceAtLeast(0f))
        val dark = (1f - profile).pow(CHIP_CYLINDER_DARK_POWER)
        u to Color.Black.copy(alpha = CHIP_CYLINDER_DARK_MAX * dark)
    }

/** 每摞最多几枚、最多几摞；超过就把小筹码兑成大面额。 */
private const val ROWS_PER_COLUMN = 12
private const val MAX_COLUMNS = 4
private const val MAX_PILE_CHIPS = ROWS_PER_COLUMN * MAX_COLUMNS

/** 座位筹码堆的锚点（px）和底池筹码区（px），由牌桌布局计算后传进来。 */
internal data class ChipLayout(
    val seatAnchors: Map<Int, Offset>,
    /** 每个座位新摞的叠放方向（朝手牌一侧）：+1 向右，-1 向左。 */
    val seatDirections: Map<Int, Int>,
    val potZone: Rect,
    /** 每个座位手牌区域的中心（像素，相对牌桌层左上角），弃牌动画从这里起飞。 */
    val cardCenters: Map<Int, Offset> = emptyMap(),
    /** 每个座位手牌的宽度（像素）。 */
    val cardWidths: Map<Int, Float> = emptyMap(),
)

/** 筹码面额配色：5 深灰、10 黑、20 蓝、50 绿、100 红、500 黄、1000 紫。 */
private fun chipColor(value: Int): Color = when (value) {
    1000 -> Color(0xFF8E44AD)
    500 -> Color(0xFFE1B12C)
    100 -> Color(0xFFC0392B)
    50 -> Color(0xFF2E9E5B)
    20 -> Color(0xFF2E6FD9)
    10 -> Color(0xFF222222)
    else -> Color(0xFF4A4A4A)
}

/** 按比例向白色混合（提亮），正面和侧面的花纹共用。 */
private fun lightenChip(base: Color, fraction: Float): Color = Color(
    red = base.red + (1f - base.red) * fraction,
    green = base.green + (1f - base.green) * fraction,
    blue = base.blue + (1f - base.blue) * fraction,
)

/** 筹码尺寸统一：真实筹码不分面额大小，只靠颜色和面额区分。 */
private val FACE_CHIP_SIZE = 20.dp

private class Chip(
    val id: Long,
    val denom: Int,
    val sizePx: Float,
    var x: Float,
    var y: Float,
    var side: Boolean,
    val phaseRad: Float,
    /** 侧视筹码的叠放方向（+1 右 / -1 左），阴影朝后一摞投。 */
    var shadowDir: Float = 1f,
    /** 筹码在第几摞（0 是最靠近头像的一摞，没有更后面的摞可投影）。 */
    var column: Int = 0,
    /** 在这一摞里从下往上数第几枚（0 是最底下一枚，不会再压在别的筹码上）。 */
    var row: Int = 0,
)

private class Flight(
    val chip: Chip,
    val startNanos: Long,
    val delayNanos: Long,
    val durationNanos: Long,
    val fromX: Float,
    val fromY: Float,
    val toX: Float,
    val toY: Float,
    val arc: Float,
    val onDone: (Chip) -> Unit,
)

internal class ChipTableState {
    private var seq = 0L
    private val pot = mutableListOf<Chip>()
    private val flying = mutableListOf<Chip>()
    private val piles = LinkedHashMap<Int, MutableList<Chip>>()
    private val anims = mutableListOf<Flight>()
    private var lastFlightId = 0L
    private var hand = Int.MIN_VALUE
    private var winFlying = false

    /** 还在空中的筹码数：不为 0 时不做座位堆对账，避免把飞行中的钱算重。 */
    var pending by mutableIntStateOf(0)
        private set

    /** 是否有飞行中的筹码，驱动逐帧动画循环。 */
    var active by mutableStateOf(false)
        private set

    /** 重绘信号：飞行期间逐帧自增，只触发重绘不触发重组。 */
    var tick by mutableIntStateOf(0)
        private set

    /** 当前桌的最小筹码面额（跟着小盲走；小盲没有对应面额时退回 5）。 */
    private var minChip = 5

    /** 当前桌的最大筹码面额（按全桌筹码 / 摞上限推算）。 */
    private var maxChip = ChipDenominations.VALUES.first()

    fun startHand(ui: GameUi, layout: ChipLayout, density: Density) {
        if (ui.handNumber == hand) return
        hand = ui.handNumber
        minChip = ChipDenominations.minChipFor(ui.config.smallBlind)
        maxChip = ui.config.maxChip
        pot.clear()
        flying.clear()
        anims.clear()
        pending = 0
        active = false
        winFlying = false
        // 座位筹码跨手保留：上一手赢来的筹码实体继续留在堆里，
        // 只有和「下注前应有的整摞」对不上时才重建（首次载入、恢复存档等）。
        val seats = ui.players.map { it.seat }.toSet()
        piles.keys.retainAll(seats)
        ui.players.forEach { player ->
            val want = stackBeforeBets(player)
            val pile = piles[player.seat]
            val sum = pile?.sumOf { it.denom } ?: -1
            // 盲注动画可能已经把盲注从堆里拿走了（sum == chips），也可能还没开始
            // （sum == chips + committed）；两种都保留，避免同一笔盲注被扣两次。
            if (pile == null || (sum != want && sum != player.chips)) {
                buildPile(player.seat, want, layout, density)
            } else {
                layoutPile(player.seat, layout, density)
            }
        }
        tick++
    }

    fun consume(flights: List<ChipFlight>, ui: GameUi, layout: ChipLayout, density: Density) {
        if (flights.isEmpty()) return
        val fresh = flights.filter { it.id > lastFlightId }.sortedBy { it.id }
        if (fresh.isEmpty()) return
        // 客人端快照可能把「最后几下注 + 结算」压在同一帧里到达。
        // 结算/退款前先把还在空中的筹码立即落袋，保证按完整底池分钱。
        if (pending > 0 && fresh.any { it.kind != ChipFlightKind.BET }) settleFlightsNow()
        lastFlightId = fresh.maxOf { it.id }
        fresh.forEach { flight ->
            when (flight.kind) {
                ChipFlightKind.BET -> startBet(flight, ui, layout, density)
                ChipFlightKind.REFUND -> startRefund(flight, layout, density)
                ChipFlightKind.WIN -> startWin(flight, ui, layout, density)
            }
        }
    }

    /** 飞行全部落定后，把座位堆对齐到玩家当前筹码；恢复存档/时光机回退时重建底池。 */
    fun reconcile(ui: GameUi, layout: ChipLayout, density: Density) {
        if (pending > 0 || winFlying) return
        // 还有动画没被消费（例如刚开局的盲注）时先别动筹码堆，
        // 否则会赶在动画把筹码取走之前先按当前余额重建，盲注被扣两次。
        if (ui.chipFlights.any { it.id > lastFlightId }) return
        minChip = ChipDenominations.minChipFor(ui.config.smallBlind)
        maxChip = ui.config.maxChip
        val seats = ui.players.map { it.seat }.toSet()
        piles.keys.retainAll(seats)
        ui.players.forEach { player ->
            val pile = piles[player.seat]
            if (pile == null) {
                // 新座位 / 刷新：才整堆建
                buildPile(player.seat, player.chips, layout, density)
            } else {
                reconcilePile(player.seat, player, layout, density)
            }
        }
        // 恢复存档 / 时光机回退后，桌面上的筹码实体可能和引擎对不上：
        // 以引擎的底池金额为准重建，按真实入池顺序补齐，不重新组合。
        val potSum = pot.sumOf { it.denom }
        when {
            ui.pot > 0 && potSum != ui.pot -> {
                val stack = ui.potChipStack.ifEmpty {
                    ChipDenominations.decompose(ui.pot, maxChip).flatMap { (denom, count) ->
                        List(count) { denom }
                    }
                }
                seedPot(stack, layout, density)
            }
            ui.pot == 0 && pot.isNotEmpty() -> pot.clear()
        }
        tick++
    }

    /**
     * 增量对账：只补/取和 player.chips 的差额，现有筹码尽量原样保留。
     * 账目已经正确时不做任何事（不会重建、不会改变实体 id）。
     */
    private fun reconcilePile(
        seat: Int,
        player: PlayerUi,
        layout: ChipLayout,
        density: Density,
    ) {
        val pile = piles[seat] ?: return
        val diff = player.chips - pile.sumOf { it.denom }
        when {
            diff > 0 -> {
                ChipDenominations.decomposeMin(diff, minChip, maxChip).forEach { (denom, count) ->
                    repeat(count) { pile += newChip(denom, 0f, 0f, side = true, density) }
                }
                layoutPile(seat, layout, density)
            }
            diff < 0 -> {
                val plan = ChipAllocator.planExchange(pile.map { it.denom }, -diff, maxChip)
                if (plan.reuse.isEmpty() && plan.destroy.isEmpty() && plan.change.isEmpty()) {
                    return
                }
                val remove = (plan.reuse + plan.destroy).toSet()
                val kept = pile.filterIndexed { index, _ -> index !in remove }
                pile.clear()
                pile += kept
                plan.change.forEach { (denom, count) ->
                    repeat(count) { pile += newChip(denom, 0f, 0f, side = true, density) }
                }
                layoutPile(seat, layout, density)
            }
        }
    }

    fun step(nowNanos: Long) {
        if (anims.isEmpty()) {
            active = false
            return
        }
        val done = mutableListOf<Flight>()
        for (flight in anims) {
            val elapsed = nowNanos - flight.startNanos - flight.delayNanos
            if (elapsed < 0) continue
            val t = (elapsed.toDouble() / flight.durationNanos).coerceIn(0.0, 1.0)
            // 平滑起步、平滑落点，中间略快，接近网页版两段缓动的观感。
            val e = t * t * (3.0 - 2.0 * t)
            flight.chip.x = (flight.fromX + (flight.toX - flight.fromX) * e).toFloat()
            flight.chip.y = (flight.fromY + (flight.toY - flight.fromY) * e -
                sin(e * PI) * flight.arc).toFloat()
            if (t >= 1.0) done += flight
        }
        if (done.isNotEmpty()) {
            anims.removeAll(done)
            done.forEach { flight ->
                flight.chip.x = flight.toX
                flight.chip.y = flight.toY
                flight.onDone(flight.chip)
            }
        }
        tick++
        if (anims.isEmpty()) active = false
    }

    fun draw(scope: DrawScope, measurer: TextMeasurer, cache: MutableMap<Long, TextLayoutResult>) {
        // 在绘制阶段读取 tick：飞行期间只触发重绘，不逐帧重组整个牌桌。
        if (tick < 0) return
        piles.values.forEach { pile -> pile.forEach { scope.drawSideChip(it) } }
        pot.forEach { scope.drawFaceChip(it, measurer, cache) }
        flying.forEach { scope.drawFaceChip(it, measurer, cache) }
    }

    private fun startBet(flight: ChipFlight, ui: GameUi, layout: ChipLayout, density: Density) {
        val amount = flight.amount
        if (amount <= 0) return
        val pile = piles.getOrPut(flight.seat) { mutableListOf() }
        if (pile.isEmpty()) {
            val player = ui.players.firstOrNull { it.seat == flight.seat } ?: return
            buildPile(flight.seat, stackBeforeBets(player), layout, density)
        }
        val taken = takeChips(flight.seat, pile, amount, layout, density)
        if (taken.isEmpty()) return
        val now = System.nanoTime()
        val stagger = ChipFlightTiming.betStaggerMs(taken.size)
        taken.forEachIndexed { index, chip ->
            chip.side = false
            flying += chip
            val land = potLanding(chip.id, layout.potZone)
            val arc = arcHeight(hypot(land.x - chip.x, land.y - chip.y), density) * arcSign(chip.id)
            anims += Flight(
                chip = chip,
                startNanos = now,
                delayNanos = index * stagger * 1_000_000L,
                durationNanos = ChipFlightTiming.BET_FLY_MS * 1_000_000L,
                fromX = chip.x,
                fromY = chip.y,
                toX = land.x,
                toY = land.y,
                arc = arc,
            ) { done ->
                flying.remove(done)
                pot += done
                finishFlight()
            }
            pending++
        }
        active = true
    }

    private fun startRefund(flight: ChipFlight, layout: ChipLayout, density: Density) {
        val amount = flight.amount
        if (amount <= 0) return
        val anchor = layout.seatAnchors[flight.seat] ?: return
        val pile = piles.getOrPut(flight.seat) { mutableListOf() }
        val value = amount.coerceAtMost(pot.sumOf { it.denom })
        if (value <= 0) return
        val plan = ChipAllocator.planExchange(pot.map { it.denom }, value, maxChip)
        if (plan.reuse.isEmpty() && plan.shortfall <= 0) return

        val remove = (plan.reuse + plan.destroy).toSet()
        val reused = plan.reuse.map { pot[it] }
        val destroyed = plan.destroy.map { pot[it] }
        val left = pot.filterIndexed { index, _ -> index !in remove }
        pot.clear()
        pot += left

        // 找零留在底池：位置贴着被拆掉的那枚，避免视觉上跳走。
        val split = destroyed.firstOrNull()
        plan.change.forEach { (denom, count) ->
            repeat(count) {
                pot += newChip(denom, split?.x ?: 0f, split?.y ?: 0f, side = false, density)
            }
        }

        // 复用的原实体 + shortfall 新造筹码，一起飞回玩家。
        val flyingChips = reused.toMutableList()
        ChipDenominations.decompose(plan.shortfall, maxChip).forEach { (denom, count) ->
            repeat(count) {
                flyingChips += newChip(denom, split?.x ?: 0f, split?.y ?: 0f, side = false, density)
            }
        }

        val now = System.nanoTime()
        val stagger = ChipFlightTiming.betStaggerMs(flyingChips.size)
        flyingChips.forEachIndexed { index, chip ->
            chip.side = false
            flying += chip
            val land = scatterAround(chip.id, anchor, 26f * density.density, 11f * density.density)
            val arc = arcHeight(hypot(land.x - chip.x, land.y - chip.y), density) * arcSign(chip.id)
            anims += Flight(
                chip = chip,
                startNanos = now,
                delayNanos = index * stagger * 1_000_000L,
                durationNanos = ChipFlightTiming.BET_FLY_MS * 1_000_000L,
                fromX = chip.x,
                fromY = chip.y,
                toX = land.x,
                toY = land.y,
                arc = arc,
            ) { done ->
                flying.remove(done)
                done.side = true
                pile += done
                layoutPile(flight.seat, layout, density)
                finishFlight()
            }
            pending++
        }
        active = true
    }

    private fun startWin(flight: ChipFlight, ui: GameUi, layout: ChipLayout, density: Density) {
        if (winFlying) return
        if (flight.winShares.isEmpty()) return
        // 客人端合帧快照的兜底在 consume() 里、批量处理之前做；
        // 这里不再强制落袋，否则会把同一批刚起飞的退款筹码也瞬间传送。
        if (pot.isEmpty() && flight.potStack.isNotEmpty()) {
            seedPot(flight.potStack, layout, density)
        }
        if (pot.isEmpty()) return
        winFlying = true
        val chips = pot.toList()
        pot.clear()
        val groups = ChipAllocator.allocateIndices(chips.map { it.denom }, flight.winShares)
        val total = groups.values.sumOf { it.size }
        val stagger = ChipFlightTiming.winStaggerMs(total)
        // 每个筹码归谁、在组内的起飞序号。加入 flying 的顺序沿用底池原来的顺序，
        // 绘制层序（前后遮挡）保持不变，筹码就是原位直接飞走。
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
        val now = System.nanoTime()
        chips.forEachIndexed { chipIndex, chip ->
            val seat = owner[chipIndex] ?: run {
                pot += chip
                return@forEachIndexed
            }
            val anchor = layout.seatAnchors[seat] ?: run {
                // 座位已经不在桌上：筹码留在底池，避免凭空消失。
                pot += chip
                return@forEachIndexed
            }
            val pile = piles.getOrPut(seat) { mutableListOf() }
            val delayMs = ChipFlightTiming.WIN_LEAD_MS +
                ChipFlightTiming.WIN_GROUP_MS * (groupIndex[seat] ?: 0) +
                (orderInGroup[chipIndex] ?: 0) * stagger
            val land = scatterAround(
                chip.id,
                anchor,
                26f * density.density,
                11f * density.density,
            )
            val arc = arcHeight(hypot(land.x - chip.x, land.y - chip.y), density) *
                arcSign(chip.id)
            flying += chip
            anims += Flight(
                chip = chip,
                startNanos = now,
                delayNanos = delayMs * 1_000_000L,
                durationNanos = ChipFlightTiming.WIN_FLY_MS * 1_000_000L,
                fromX = chip.x,
                fromY = chip.y,
                toX = land.x,
                toY = land.y,
                arc = arc,
            ) { done ->
                flying.remove(done)
                done.side = true
                pile += done
                layoutPile(seat, layout, density)
                finishFlight()
            }
            pending++
        }
        active = true
    }

    private fun finishFlight() {
        pending = (pending - 1).coerceAtLeast(0)
        if (pending == 0) winFlying = false
    }

    /** 把还在空中的筹码立即落位：结算前保证底池里是完整的钱。 */
    private fun settleFlightsNow() {
        if (anims.isEmpty()) return
        val done = anims.toList()
        anims.clear()
        done.forEach { flight ->
            flight.chip.x = flight.toX
            flight.chip.y = flight.toY
            flight.onDone(flight.chip)
        }
    }

    private fun seedPot(stack: List<Int>, layout: ChipLayout, density: Density) {
        pot.clear()
        stack.forEach { denom ->
            val chip = newChip(denom, 0f, 0f, side = false, density)
            val land = potLanding(chip.id, layout.potZone)
            chip.x = land.x
            chip.y = land.y
            pot += chip
        }
        tick++
    }

    private fun buildPile(seat: Int, stack: Int, layout: ChipLayout, density: Density) {
        val list = mutableListOf<Chip>()
        // 初始/重建筹码堆用「每个面额都有一点」的分配，不整摞都是 500；
        // 最小面额跟着小盲走，避免攒下永远花不出去的 5。
        ChipDenominations.spread(stack.coerceAtLeast(0), minChip, maxChip).forEach { (denom, count) ->
            repeat(count) {
                list += newChip(denom, 0f, 0f, side = true, density)
            }
        }
        piles[seat] = list
        layoutPile(seat, layout, density)
    }

    /**
     * 从座位堆里取 [amount]：优先精确面额；凑不出来时把超额筹码就地兑换成
     * 「下注额 + 找零」，飞进底池的永远恰好等于下注额。
     */
    private fun takeChips(
        seat: Int,
        pile: MutableList<Chip>,
        amount: Int,
        layout: ChipLayout,
        density: Density,
    ): List<Chip> {
        if (amount <= 0) return emptyList()
        // 下注额不能超过堆里实际的钱，否则差额会凭空造出筹码。
        val value = amount.coerceAtMost(pile.sumOf { it.denom })
        if (value <= 0) return emptyList()
        val plan = ChipAllocator.planExchange(pile.map { it.denom }, value, maxChip)
        if (plan.reuse.isEmpty() && plan.shortfall <= 0) return emptyList()
        val anchor = layout.seatAnchors[seat] ?: Offset.Zero

        // 只移除 reuse + destroy，其余筹码原样留在堆里。
        val remove = (plan.reuse + plan.destroy).toSet()
        val kept = pile.filterIndexed { index, _ -> index !in remove }
        val reused = plan.reuse.map { pile[it] }
        pile.clear()
        pile += kept

        // 找零只补差额，不重铸整组。
        plan.change.forEach { (denom, count) ->
            repeat(count) { pile += newChip(denom, 0f, 0f, side = true, density) }
        }

        // 复用的原实体翻成正视图飞走。
        reused.forEach { it.side = false }
        val flyingChips = reused.toMutableList()

        // 只有 shortfall 需要新造筹码。
        ChipDenominations.decompose(plan.shortfall, maxChip).forEach { (denom, count) ->
            repeat(count) {
                val chip = newChip(denom, 0f, 0f, side = false, density)
                val point = scatterAround(chip.id, anchor, 20f * density.density, 8f * density.density)
                chip.x = point.x
                chip.y = point.y
                flyingChips += chip
            }
        }
        layoutPile(seat, layout, density)
        return flyingChips
    }

    private fun layoutPile(seat: Int, layout: ChipLayout, density: Density) {
        val pile = piles[seat] ?: return
        val anchor = layout.seatAnchors[seat] ?: return
        // 超过 4 摞就把零散小筹码兑成大面额，保证筹码堆不会越摆越宽。
        if (pile.size > MAX_PILE_CHIPS) colorUp(pile, density)
        pile.sortWith(compareByDescending<Chip> { it.denom }.thenBy { it.id })
        val chipWidth = with(density) { FACE_CHIP_SIZE.toPx() } * SIDE_CHIP_WIDTH_SCALE
        val chipHeight = chipWidth * SIDE_CHIP_THICKNESS
        // 叠放间距必须等于筹码的真实厚度：小于它的话每枚只露出一部分，
        // 而每摞最上面那枚露出完整厚度，看起来就会「有的厚有的薄」。
        val stepY = chipHeight
        // 摞与摞之间多压一点，屏幕边缘的座位也放得下。
        val columnWidth = with(density) { 8.dp.toPx() }
        val dir = (layout.seatDirections[seat] ?: 1).toFloat()
        pile.forEachIndexed { index, chip ->
            val column = index / ROWS_PER_COLUMN
            val row = index % ROWS_PER_COLUMN
            chip.shadowDir = dir
            chip.column = column
            chip.row = row
            // 锚点是整摞的底边：最下面一枚筹码的底边正好落在锚点上。
            val halfHeight = chipHeight / 2f
            chip.x = anchor.x + dir * column * columnWidth + jitterX(chip.id)
            chip.y = anchor.y - row * stepY - halfHeight
        }
    }

    /** 把一堆零散筹码兑成大面额：总额不变，枚数大幅减少（仅用于超过 4 摞时）。 */
    private fun colorUp(pile: MutableList<Chip>, density: Density) {
        val total = pile.sumOf { it.denom }
        val target = ChipDenominations.decomposeMin(total, minChip, maxChip)
        // 面额已经到顶、兑完还是这么多枚时保持原样：否则每次行动都会重建筹码堆。
        if (target.values.sum() >= pile.size) return
        val rebuilt = mutableListOf<Chip>()
        target.forEach { (denom, count) ->
            repeat(count) { rebuilt += newChip(denom, 0f, 0f, side = true, density) }
        }
        pile.clear()
        pile += rebuilt
    }

    private fun newChip(denom: Int, x: Float, y: Float, side: Boolean, density: Density): Chip {
        val size = with(density) { FACE_CHIP_SIZE.toPx() }
        return Chip(
            id = ++seq,
            denom = denom,
            sizePx = size,
            x = x,
            y = y,
            side = side,
            phaseRad = Random.nextFloat() * (2f * PI.toFloat() / CHIP_SPOT_COUNT),
        )
    }
}

@Composable
internal fun ChipTableLayer(
    ui: GameUi,
    layout: ChipLayout,
    modifier: Modifier = Modifier,
    onFlyingChanged: (Boolean) -> Unit = {},
) {
    val density = LocalDensity.current
    val state = remember { ChipTableState() }
    val measurer = rememberTextMeasurer()
    val textCache = remember { mutableMapOf<Long, TextLayoutResult>() }
    val latestUi by rememberUpdatedState(ui)
    val latestLayout by rememberUpdatedState(layout)
    val latestOnFlying by rememberUpdatedState(onFlyingChanged)

    // 给上层（终局特效）一个「现在还有筹码在飞」的信号。
    LaunchedEffect(state) {
        snapshotFlow { state.active || state.pending > 0 }
            .collect { latestOnFlying(it) }
    }

    LaunchedEffect(ui.handNumber) {
        state.startHand(ui, latestLayout, density)
    }
    LaunchedEffect(ui.chipFlights) {
        state.consume(ui.chipFlights, latestUi, latestLayout, density)
    }
    LaunchedEffect(ui, state.pending) {
        if (state.pending == 0) state.reconcile(latestUi, latestLayout, density)
    }
    ChipFrameLoop(state)

    Canvas(modifier) {
        state.draw(this, measurer, textCache)
    }
}

@Composable
private fun ChipFrameLoop(state: ChipTableState) {
    LaunchedEffect(state) {
        while (true) {
            snapshotFlow { state.active }.first { it }
            while (state.active) {
                withFrameNanos { now -> state.step(now) }
            }
        }
    }
}

private fun DrawScope.drawFaceChip(
    chip: Chip,
    measurer: TextMeasurer,
    cache: MutableMap<Long, TextLayoutResult>,
) {
    val d = chip.sizePx
    val r = d / 2f
    val center = Offset(chip.x, chip.y)
    val base = chipColor(chip.denom)
    val band = d * 0.12f
    val spot = lightenChip(base, 0.55f)

    // 阴影分两层，都是径向渐变：贴着筹码边缘最深，向外柔和衰减，
    // 而不是两圈等深的死板圆环。
    val shadowCenter = Offset(center.x, center.y + 0.5.dp.toPx())

    // 环境阴影：只留很窄的一圈柔光，范围到 1.28r。
    val ambientRadius = r * 1.28f
    drawCircle(
        brush = Brush.radialGradient(
            *arrayOf(
                0.00f to Color.Transparent,
                0.70f to Color.Transparent,
                0.781f to Color(0x14000000),
                1.00f to Color.Transparent,
            ),
            center = shadowCenter,
            radius = ambientRadius,
        ),
        radius = ambientRadius,
        center = shadowCenter,
    )
    // 接触阴影：紧贴筹码轮廓一窄圈，0.862 = r / 1.16r。
    val contactRadius = r * 1.16f
    drawCircle(
        brush = Brush.radialGradient(
            *arrayOf(
                0.00f to Color.Transparent,
                0.78f to Color.Transparent,
                0.862f to Color(0x33000000),
                0.94f to Color(0x12000000),
                1.00f to Color.Transparent,
            ),
            center = shadowCenter,
            radius = contactRadius,
        ),
        radius = contactRadius,
        center = shadowCenter,
    )

    drawCircle(color = base, radius = r, center = center)
    // 边缘一圈花纹：8 块色斑沿圆周均布，每枚筹码有自己的转角。
    val step = 360f / CHIP_SPOT_COUNT
    val sweep = Math.toDegrees(CHIP_SPOT_ANGLE_RAD.toDouble()).toFloat()
    val phaseDeg = Math.toDegrees(chip.phaseRad.toDouble()).toFloat()
    for (index in 0 until CHIP_SPOT_COUNT) {
        drawArc(
            color = spot.copy(alpha = 0.78f),
            startAngle = phaseDeg + index * step,
            sweepAngle = sweep,
            useCenter = false,
            topLeft = Offset(center.x - r + band / 2f, center.y - r + band / 2f),
            size = Size(d - band, d - band),
            style = Stroke(width = band),
        )
    }
    // 内芯：暖白而不是纯白，靠近上缘略亮；下方压一圈接触阴影，看起来像嵌进去的。
    val coreRadius = r * 0.68f
    drawCircle(
        color = Color(0x18000000),
        radius = coreRadius + 1.dp.toPx(),
        center = Offset(center.x, center.y + 0.7.dp.toPx()),
    )
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(Color(0xFFFFFCF4), Color(0xFFEDE3CF)),
            center = Offset(center.x, center.y - coreRadius * 0.25f),
            radius = coreRadius * 1.25f,
        ),
        radius = coreRadius,
        center = center,
    )
    drawCircle(
        color = Color(0x30000000),
        radius = coreRadius,
        center = center,
        style = Stroke(width = 0.8.dp.toPx()),
    )
    // 外圈高光：直接压在圆形轮廓线上，宽度比侧视图更细（0.5dp），
    // 只保留最外沿的一条亮边。
    drawCircle(
        color = Color(0x40FFFFFF),
        radius = r,
        center = center,
        style = Stroke(width = 0.5.dp.toPx()),
    )
    // 顶视光照：上缘略亮、下缘略暗，让圆面有轻微厚度感，而不是一张平面贴图。
    drawCircle(
        brush = Brush.verticalGradient(
            colors = listOf(Color(0x14FFFFFF), Color(0x00FFFFFF), Color(0x16000000)),
            startY = center.y - r,
            endY = center.y + r,
        ),
        radius = r,
        center = center,
    )

    val key = chip.denom * 100_000L + d.toLong()
    val text = cache.getOrPut(key) {
        measurer.measure(
            text = chip.denom.toString(),
            style = TextStyle(
                fontFamily = DisplaySerif,
                fontWeight = FontWeight.Bold,
                // 三位数（100/500/1000）收字号，避免数字压到外圈花边。
                fontSize = (d * when {
                    chip.denom >= 1000 -> 0.25f
                    chip.denom >= 100 -> 0.32f
                    else -> 0.40f
                }).toSp(),
                color = Color(0xFF1A1A1A),
            ),
        )
    }
    drawText(
        textLayoutResult = text,
        topLeft = Offset(
            center.x - text.size.width / 2f,
            center.y - text.size.height / 2f,
        ),
    )
}

private fun DrawScope.drawSideChip(chip: Chip) {
    // 侧视图宽度略小于圆形正面，厚度再按比例收薄。
    val w = chip.sizePx * SIDE_CHIP_WIDTH_SCALE
    val h = w * SIDE_CHIP_THICKNESS
    val left = chip.x - w / 2f
    val top = chip.y - h / 2f
    val base = chipColor(chip.denom)

    // 筹码堆是放在桌面上的：不向下投到桌面，只让前面的摞把影子投到后面的摞上。
    // 最靠近头像的一摞后面没有筹码，不画阴影（否则会在桌面上留一条暗边）。
    if (chip.column > 0) {
        // 从前一摞的背光边向后渐隐，看起来是整摞压在后面那摞上。
        val spread = 4.5.dp.toPx()
        val shadow = Color.Black.copy(alpha = 0.48f)
        if (chip.shadowDir > 0f) {
            drawRect(
                brush = Brush.horizontalGradient(
                    colors = listOf(Color.Transparent, shadow),
                    startX = left - spread,
                    endX = left,
                ),
                topLeft = Offset(left - spread, top),
                size = Size(spread, h),
            )
        } else {
            drawRect(
                brush = Brush.horizontalGradient(
                    colors = listOf(shadow, Color.Transparent),
                    startX = left + w,
                    endX = left + w + spread,
                ),
                topLeft = Offset(left + w, top),
                size = Size(spread, h),
            )
        }
    }

    // 侧面是圆柱的轮廓：左右基本垂直，只留一丁点圆角做倒角，
    // 太方会像贴图，太圆又会变成胶囊。
    val radius = CornerRadius(h * 0.20f)
    val shape = Path().apply {
        addRoundRect(RoundRect(left, top, left + w, top + h, radius.x, radius.y))
    }

    // 筹码堆是放在桌面上的：不向下投到桌面，只让前面的摞把影子投到后面的摞上。
    // 最靠近头像的一摞后面没有筹码，不画阴影（否则会在桌面上留一条暗边）。
    if (chip.column > 0) {
        // 从前一摞的背光边向后渐隐，看起来是整摞压在后面那摞上。
        val spread = 4.5.dp.toPx()
        val shadow = Color.Black.copy(alpha = 0.48f)
        if (chip.shadowDir > 0f) {
            drawRect(
                brush = Brush.horizontalGradient(
                    colors = listOf(Color.Transparent, shadow),
                    startX = left - spread,
                    endX = left,
                ),
                topLeft = Offset(left - spread, top),
                size = Size(spread, h),
            )
        } else {
            drawRect(
                brush = Brush.horizontalGradient(
                    colors = listOf(shadow, Color.Transparent),
                    startX = left + w,
                    endX = left + w + spread,
                ),
                topLeft = Offset(left + w, top),
                size = Size(spread, h),
            )
        }
    }

    drawRoundRect(
        color = base,
        topLeft = Offset(left, top),
        size = Size(w, h),
        cornerRadius = radius,
    )
    // 侧面花纹：和正面同一组 8 块色斑、同样的相位和颜色，
    // 但按圆柱侧视的真实投影来画，宽度由 cos 端点差得到（中间宽、两侧窄）。
    val spot = lightenChip(base, 0.55f).copy(alpha = 0.78f)
    val step = (2f * PI.toFloat() / CHIP_SPOT_COUNT)
    val half = CHIP_SPOT_ANGLE_RAD / 2f
    val centerX = left + w / 2f
    clipPath(shape) {
        for (index in 0 until CHIP_SPOT_COUNT) {
            // 正面 drawArc 从 phase + index * step 开始，扫过 CHIP_SPOT_ANGLE_RAD；
            // 侧视图用弧的中点做投影，保证和正面花纹严格对齐。
            val centerAngle = chip.phaseRad + index * step + half
            val span = projectSideSpot(w / 2f, centerAngle, half) ?: continue
            val spotWidth = span.endInclusive - span.start
            if (spotWidth <= 0.05f) continue
            drawRect(
                color = spot,
                topLeft = Offset(centerX + span.start, top),
                size = Size(spotWidth, h),
            )
        }
    }
    // 柱面横向明暗：正对观察者的中央保持底色，靠近轮廓逐渐压暗。
    // 亮度按 cos(θ) 分布，用多档 stop 平滑逼近余弦曲线；
    // 只做压暗、不加中央白光，避免在筹码中间出现一条高光带。
    drawRoundRect(
        brush = Brush.horizontalGradient(
            *chipCylinderStops,
            startX = left,
            endX = left + w,
        ),
        topLeft = Offset(left, top),
        size = Size(w, h),
        cornerRadius = radius,
    )
    // 上方筹码压在下方筹码上：只在接缝处投一圈很窄的接触阴影。
    // 不做上亮下暗的整面渐变，那样看起来像假高光。
    if (chip.row > 0) {
        val seam = (h * 0.30f).coerceAtLeast(0.8f)
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(Color.Black.copy(alpha = 0.30f), Color.Transparent),
                startY = top + h,
                endY = top + h + seam,
            ),
            topLeft = Offset(left, top + h),
            size = Size(w, seam),
        )
    }
    // 倒角高光：沿上边缘和圆角位置勾一条很细的亮边，
    // 只在圆角处转折，不是整面的上亮下暗。
    drawRoundRect(
        brush = Brush.verticalGradient(
            colors = listOf(Color(0x3DFFFFFF), Color(0x00FFFFFF)),
            startY = top,
            endY = top + h * 0.55f,
        ),
        topLeft = Offset(left, top),
        size = Size(w, h),
        cornerRadius = radius,
        style = Stroke(width = 0.7.dp.toPx()),
    )
    // 下缘背光：和上缘高光对称，贴着底部圆角勾一条暗边。
    drawRoundRect(
        brush = Brush.verticalGradient(
            colors = listOf(Color(0x00000000), Color(0x59000000)),
            startY = top + h * 0.55f,
            endY = top + h,
        ),
        topLeft = Offset(left, top),
        size = Size(w, h),
        cornerRadius = radius,
        style = Stroke(width = 0.8.dp.toPx()),
    )
}

/** 座位堆/飞行的落点：在目标点周围按筹码 id 稳定撒开，避免整把叠成一个点。 */
private fun scatterAround(id: Long, anchor: Offset, jitterX: Float, jitterY: Float): Offset {
    val a = pseudoRandom(id * 7 + 3)
    val b = pseudoRandom(id * 13 + 5)
    return Offset(
        x = anchor.x + (a * 2f - 1f) * jitterX,
        y = anchor.y + (b * 2f - 1f) * jitterY,
    )
}

/** 底池落点：半椭圆（平底、向上拱）内近似均匀撒点，只由筹码 id 决定，重绘不会跳。 */
private fun potLanding(id: Long, zone: Rect): Offset {
    val radius = sqrt(pseudoRandom(id * 3 + 1))
    // 只取上半圆（0..π），底边落在公共牌上方，向上拱成半个椭圆。
    val angle = pseudoRandom(id * 5 + 2) * PI.toFloat()
    val rx = zone.width / 2f * 0.90f
    val ry = zone.height * 0.92f
    return Offset(
        x = zone.center.x + rx * radius * cos(angle),
        y = zone.bottom - ry * radius * sin(angle),
    )
}

private fun pseudoRandom(seed: Long): Float {
    var x = seed * 6364136223846793005L + 1442695040888963407L
    x = x xor (x ushr 33)
    x *= -49064778989728563L
    x = x xor (x ushr 33)
    return ((x ushr 40) and 0xFFFFFF).toFloat() / 0xFFFFFF.toFloat()
}

private fun arcHeight(length: Float, density: Density): Float {
    val base = with(density) { 22.dp.toPx() }
    val max = with(density) { 70.dp.toPx() }
    return (base + length * 0.12f).coerceAtMost(max)
}

private fun arcSign(id: Long): Float = if (id and 1L == 0L) 1f else -1f

// 一摞筹码不是机器码出来的：每枚左右错开一点点，让上下接缝的接触阴影有自然变化。
private fun jitterX(id: Long): Float = (((id * 37) % 5) - 2).toFloat() * 0.9f

/** 玩家在当前下注之前的整摞筹码：结算后筹码已含奖金，要减掉才能还原下注前的样子。 */
private fun stackBeforeBets(player: PlayerUi): Int {
    val before = if (player.winAmount > 0) {
        player.chips - player.winAmount
    } else {
        player.chips + player.totalCommitted
    }
    return before.coerceAtLeast(0)
}
