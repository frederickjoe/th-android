package com.hfq.holdem.ui

import kotlin.math.PI
import kotlin.math.cos

/**
 * 正面花纹投影到侧视图的几何计算。
 *
 * 正面筹码的边沿花纹是一段固定角宽 [CHIP_SPOT_ANGLE_RAD] 的圆弧；
 * 从侧面看时，圆弧沿圆柱表面转过 [centerAngle] 角，投影到屏幕 x 轴的宽度
 * 不是固定的，而是 `R * (cos(θ - half) - cos(θ + half))`。
 *
 * 侧视图只看到朝向观察者的半圈（屏幕坐标系里 `sin(angle) >= 0`），
 * 所以先把圆弧裁剪到 `[0, π]` 再投影。
 *
 * @return 可见部分相对筹码中心的左右偏移（px）；完全在背面时返回 null。
 */
internal fun projectSideSpot(
    radius: Float,
    centerAngle: Float,
    halfAngle: Float,
): ClosedFloatingPointRange<Float>? {
    if (radius <= 0f || halfAngle <= 0f) return null
    val twoPi = (2.0 * PI).toFloat()
    val pi = PI.toFloat()

    var center = centerAngle % twoPi
    if (center < 0f) center += twoPi

    var start = center - halfAngle
    var end = center + halfAngle
    if (start < 0f) {
        // 跨过 0：可见部分从 0 开始，另一侧在背面。
        start = 0f
    } else if (end > twoPi) {
        // 跨过 2π：可见部分回到 0 附近。
        start = 0f
        end -= twoPi
    }

    val visibleStart = start.coerceAtLeast(0f)
    val visibleEnd = end.coerceAtMost(pi)
    if (visibleEnd <= visibleStart) return null

    // [0, π] 上 cos 单调递减，所以终点在左、起点在右。
    val left = radius * cos(visibleEnd)
    val right = radius * cos(visibleStart)
    return left..right
}
