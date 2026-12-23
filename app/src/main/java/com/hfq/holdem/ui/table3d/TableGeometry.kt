package com.hfq.holdem.ui.table3d

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

data class XZ(val x: Float, val z: Float)

/**
 * 3D 牌桌的世界坐标（单位可理解为米，Y 轴朝上，桌面高度 y = 0）。
 * 默认相机在 +Z 方向，down 方向对应屏幕下方；座位 0 永远在靠近玩家的一侧。
 */
object TableGeometry {
    const val FELT_RX = 2.35f
    const val FELT_RZ = 3.90f
    const val RAIL_WIDTH = 0.44f
    const val OUTER_RX = FELT_RX + RAIL_WIDTH
    const val OUTER_RZ = FELT_RZ + RAIL_WIDTH
    const val RAIL_TOP = 0.21f
    const val TABLE_BOTTOM = -0.36f

    const val CHIP_R = 0.155f
    const val CHIP_DIAMETER = CHIP_R * 2f
    const val CHIP_H = 0.038f

    const val CARD_W = 0.42f
    const val CARD_L = 0.588f
    const val CARD_T = 0.009f
    const val CARD_GAP = 0.02f
    /** 手牌尺寸比公共牌小一号（与旧 2D 界面比例一致，也给座位之间留出空间）。 */
    const val HOLE_CARD_SCALE = 0.78f

    const val STACK_COLUMN_SPACING = CHIP_DIAMETER + 0.015f
    const val HOLE_CARD_W = CARD_W * HOLE_CARD_SCALE
    const val HOLE_CARD_L = CARD_L * HOLE_CARD_SCALE
    const val HOLE_CARD_GAP = 0.04f
    const val HOLE_CARD_STACK_GAP = 0.03f

    const val POT_CX = 0f
    const val POT_CZ = -0.72f
    const val POT_RX = 0.88f
    const val POT_RZ = 0.27f

    const val BOARD_Z = 0.40f
    const val BOARD_SPACING = 0.44f
    const val BOARD_CARDS = 5

    /** 发牌起点（桌面中央上方）。 */
    const val DEAL_X = 0f
    const val DEAL_Y = 0.42f
    const val DEAL_Z = -0.10f

    const val SEAT_OVERLAY_RX = OUTER_RX + 0.35f
    const val SEAT_OVERLAY_RZ = OUTER_RZ + 0.45f
    const val SEAT_OVERLAY_Y = 0.10f

    fun seatAngle(seat: Int, count: Int): Float {
        val n = count.coerceAtLeast(1)
        return (PI / 2.0 + seat * (2.0 * PI / n)).toFloat()
    }

    /** 卡牌/筹码的朝向：rotateY 角度，使牌顶指向桌心、底边朝向座位。 */
    fun seatCardYaw(seat: Int, count: Int): Float = (PI / 2.0).toFloat() - seatAngle(seat, count)

    /** 筹码堆朝桌心方向占用的最大半径（决定手牌紧贴筹码堆时要让开多少）。 */
    fun stackInwardExtent(columnCount: Int): Float {
        val cols = columnCount.coerceAtLeast(1)
        var maxInward = 0f
        for (col in 0 until cols) {
            val off = stackPileOffset(col, cols)
            if (-off.z > maxInward) maxInward = -off.z
        }
        return maxInward + CHIP_R
    }

    /**
     * 手牌位置基于该座位当前筹码堆的位置计算：
     * 紧贴在筹码堆朝桌心的一侧（留一条小缝），两张牌沿桌沿并排。
     * [stackColumnCount] 为该座位筹码堆当前摞数（1..4）。
     */
    fun seatHoleCardCenter(seat: Int, count: Int, index: Int, stackColumnCount: Int = 1): XZ {
        val anchor = seatStackAnchor(seat, count, stackColumnCount)
        val yaw = seatCardYaw(seat, count)
        // 牌面局部 +Z 指向座位外侧（远离桌心）
        val outwardX = sin(yaw)
        val outwardZ = cos(yaw)
        val tangentX = cos(yaw)
        val tangentZ = -sin(yaw)
        val distance = stackInwardExtent(stackColumnCount) + HOLE_CARD_STACK_GAP + HOLE_CARD_L * 0.5f
        val cx = anchor.x - outwardX * distance
        val cz = anchor.z - outwardZ * distance
        val offset = (index - 0.5f) * (HOLE_CARD_W + HOLE_CARD_GAP)
        return XZ(cx + tangentX * offset, cz + tangentZ * offset)
    }

    /** 不同摞数的筹码堆径向位置：3/4 摞更紧凑，需要略向桌心收一点才放得下。 */
    fun stackRadial(columnCount: Int): Float = when (columnCount) {
        1, 2 -> 0.90f
        3 -> 0.875f
        else -> 0.845f
    }

    /** 座位筹码堆的锚点（按角度分布，不压手牌/公共牌/护栏）。 */
    fun seatStackAnchor(seat: Int, count: Int, columnCount: Int = 1): XZ {
        val a = seatAngle(seat, count)
        val radial = stackRadial(columnCount)
        return XZ(
            FELT_RX * radial * cos(a),
            FELT_RZ * radial * sin(a),
        )
    }

    /**
     * 每一摞在锚点局部坐标里的偏移（x = 沿切线，z = 沿桌沿向外/向座位方向）。
     * 1 摞居中；2 摞并排；3 摞三角形（一个尖朝桌心）；4 摞正方形，尽量紧凑且互不重叠。
     */
    fun stackPileOffset(column: Int, columnCount: Int): XZ {
        val s = STACK_COLUMN_SPACING
        return when (columnCount.coerceAtLeast(1)) {
            1 -> XZ(0f, 0f)
            2 -> XZ((column - 0.5f) * s, 0f)
            3 -> {
                val rc = s / sqrt(3f)
                when (column) {
                    0 -> XZ(0f, -rc)
                    1 -> XZ(-s * 0.5f, rc * 0.5f)
                    else -> XZ(s * 0.5f, rc * 0.5f)
                }
            }
            4 -> XZ(
                if (column % 2 == 0) -s * 0.5f else s * 0.5f,
                if (column < 2) -s * 0.5f else s * 0.5f,
            )
            else -> {
                // 极端情况下超过 4 摞：环形排布兜底
                val cols = columnCount
                val radius = s / (2f * sin(PI.toFloat() / cols)) * 1.02f
                val ang = -PI.toFloat() / 2f + column * 2f * PI.toFloat() / cols
                XZ(cos(ang) * radius, sin(ang) * radius)
            }
        }
    }

    fun seatStackColumnOffset(column: Int): Float = when (column) {
        0 -> 0f
        1 -> STACK_COLUMN_SPACING
        else -> -STACK_COLUMN_SPACING
    }

    fun seatStackColumnPosition(seat: Int, count: Int, column: Int): XZ {
        val base = seatStackAnchor(seat, count)
        val yaw = seatCardYaw(seat, count)
        val lx = cos(yaw)
        val lz = -sin(yaw)
        val off = seatStackColumnOffset(column)
        return XZ(base.x + lx * off, base.z + lz * off)
    }

    fun seatOverlayAnchor(seat: Int, count: Int): Vec3 {
        val a = seatAngle(seat, count)
        return Vec3(
            SEAT_OVERLAY_RX * cos(a),
            SEAT_OVERLAY_Y,
            SEAT_OVERLAY_RZ * sin(a),
        )
    }

    fun boardSlotX(index: Int): Float =
        (index - (BOARD_CARDS - 1) / 2f) * BOARD_SPACING

    fun potLanding(seed: Long): XZ {
        val radius = sqrt(pseudoRandom(seed * 3 + 1))
        val angle = pseudoRandom(seed * 5 + 2) * (2.0 * Math.PI).toFloat()
        return XZ(
            POT_CX + POT_RX * radius * cos(angle),
            POT_CZ + POT_RZ * radius * sin(angle),
        )
    }

    fun clampToFelt(x: Float, z: Float, margin: Float): XZ {
        val rx = (FELT_RX - margin).coerceAtLeast(0.1f)
        val rz = (FELT_RZ - margin).coerceAtLeast(0.1f)
        val ex = x / rx
        val ez = z / rz
        val d = sqrt(ex * ex + ez * ez)
        if (d <= 1f || d <= 1e-5f) return XZ(x, z)
        return XZ(x / d, z / d)
    }

    fun pseudoRandom(seed: Long): Float {
        var x = seed * 6364136223846793005L + 1442695040888963407L
        x = x xor (x ushr 33)
        x *= -49064778989728563L
        x = x xor (x ushr 33)
        return ((x ushr 40) and 0xFFFFFF).toFloat() / 0xFFFFFF.toFloat()
    }

    /** 两个值之间的有符号伪随机浮点（-1..1）。 */
    fun pseudoSigned(seed: Long): Float = pseudoRandom(seed) * 2f - 1f
}
