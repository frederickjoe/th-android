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
    const val FELT_RX = 2.85f
    const val FELT_RZ = 2.20f
    const val RAIL_WIDTH = 0.44f
    const val OUTER_RX = FELT_RX + RAIL_WIDTH
    const val OUTER_RZ = FELT_RZ + RAIL_WIDTH
    const val RAIL_TOP = 0.21f
    const val TABLE_BOTTOM = -0.36f

    const val CHIP_R = 0.155f
    const val CHIP_DIAMETER = CHIP_R * 2f
    const val CHIP_H = 0.038f

    const val CARD_W = 0.46f
    const val CARD_L = 0.644f
    const val CARD_T = 0.009f
    const val CARD_GAP = 0.06f
    /** 手牌尺寸比公共牌小一号（与旧 2D 界面比例一致，也给座位之间留出空间）。 */
    const val HOLE_CARD_SCALE = 0.78f
    const val HOLE_CARD_W = CARD_W * HOLE_CARD_SCALE
    const val HOLE_CARD_GAP = 0.04f

    /** 手牌离桌心的径向系数随角度略微变化：侧边座位让开公共牌，上下座位靠近桌心让开筹码堆。 */
    const val CARD_RADIAL_BASE = 0.60f
    const val CARD_RADIAL_COEF = 0.12f
    const val STACK_RADIAL = 0.90f
    const val STACK_COLUMN_SPACING = CHIP_DIAMETER + 0.015f

    const val POT_CX = 0f
    const val POT_CZ = -0.53f
    const val POT_RX = 0.88f
    const val POT_RZ = 0.27f

    const val BOARD_Z = 0.34f
    const val BOARD_SPACING = 0.48f
    const val BOARD_CARDS = 5

    /** 发牌起点（桌面中央上方）。 */
    const val DEAL_X = 0f
    const val DEAL_Y = 0.42f
    const val DEAL_Z = -0.10f

    const val SEAT_OVERLAY_RX = OUTER_RX + 0.55f
    const val SEAT_OVERLAY_RZ = OUTER_RZ + 0.88f
    const val SEAT_OVERLAY_Y = 0.10f

    fun seatAngle(seat: Int, count: Int): Float {
        val n = count.coerceAtLeast(1)
        return (PI / 2.0 + seat * (2.0 * PI / n)).toFloat()
    }

    /** 卡牌/筹码的朝向：rotateY 角度，使牌顶指向桌心、底边朝向座位。 */
    fun seatCardYaw(seat: Int, count: Int): Float = (PI / 2.0).toFloat() - seatAngle(seat, count)

    fun seatCardRadial(seat: Int, count: Int): Float {
        val ca = kotlin.math.abs(cos(seatAngle(seat, count)))
        return CARD_RADIAL_BASE + CARD_RADIAL_COEF * ca
    }

    fun seatCardCenter(seat: Int, count: Int, index: Int): XZ {
        val a = seatAngle(seat, count)
        val ca = cos(a)
        val sa = sin(a)
        val radial = seatCardRadial(seat, count)
        val cx = FELT_RX * radial * ca
        val cz = FELT_RZ * radial * sa
        // 牌面局部 +X 在世界里的方向（与 rotateY(yaw) 一致）
        val yaw = seatCardYaw(seat, count)
        val lx = cos(yaw)
        val lz = -sin(yaw)
        val offset = (index - 0.5f) * (HOLE_CARD_W + HOLE_CARD_GAP)
        return XZ(cx + lx * offset, cz + lz * offset)
    }

    /** 座位筹码堆放在手牌外侧、紧靠护栏的桌布上（按角度分布，不压手牌/公共牌）。 */
    fun seatStackAnchor(seat: Int, count: Int): XZ {
        val a = seatAngle(seat, count)
        return XZ(
            FELT_RX * STACK_RADIAL * cos(a),
            FELT_RZ * STACK_RADIAL * sin(a),
        )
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
