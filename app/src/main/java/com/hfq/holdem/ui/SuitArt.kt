package com.hfq.holdem.ui

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path as ComposePath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill

/**
 * 矢量花色绘制：不依赖系统字体里的 ♠♥♦♣ 字形（部分设备会回退成彩色 emoji 或灰字），
 * 保证黑色就是纯黑、红色就是纯红，随主题色精确渲染。
 */
object SuitArt {
    const val SPADE = 0
    const val HEART = 1
    const val DIAMOND = 2
    const val CLUB = 3

    private fun androidHeart(): Path = Path().apply {
        moveTo(0f, 0.47f)
        cubicTo(-0.10f, 0.35f, -0.48f, 0.13f, -0.48f, -0.14f)
        cubicTo(-0.48f, -0.38f, -0.17f, -0.49f, 0f, -0.23f)
        cubicTo(0.17f, -0.49f, 0.48f, -0.38f, 0.48f, -0.14f)
        cubicTo(0.48f, 0.13f, 0.10f, 0.35f, 0f, 0.47f)
        close()
    }

    private fun androidDiamond(): Path = Path().apply {
        moveTo(0f, -0.49f)
        lineTo(0.34f, 0f)
        lineTo(0f, 0.49f)
        lineTo(-0.34f, 0f)
        close()
    }

    private fun androidSpade(): Path = Path().apply {
        moveTo(0f, -0.49f)
        cubicTo(0.12f, -0.33f, 0.46f, -0.13f, 0.46f, 0.13f)
        cubicTo(0.46f, 0.33f, 0.23f, 0.41f, 0.10f, 0.25f)
        cubicTo(0.10f, 0.39f, 0.15f, 0.45f, 0.23f, 0.48f)
        lineTo(-0.23f, 0.48f)
        cubicTo(-0.15f, 0.45f, -0.10f, 0.39f, -0.10f, 0.25f)
        cubicTo(-0.23f, 0.41f, -0.46f, 0.33f, -0.46f, 0.13f)
        cubicTo(-0.46f, -0.13f, -0.12f, -0.33f, 0f, -0.49f)
        close()
    }

    private fun androidStem(): Path = Path().apply {
        moveTo(0.09f, 0.08f)
        cubicTo(0.08f, 0.28f, 0.12f, 0.40f, 0.23f, 0.48f)
        lineTo(-0.23f, 0.48f)
        cubicTo(-0.12f, 0.40f, -0.08f, 0.28f, -0.09f, 0.08f)
        close()
    }

    fun drawOnCanvas(canvas: Canvas, suit: Int, cx: Float, cy: Float, size: Float, paint: Paint) {
        if (size <= 0f) return
        val oldStyle = paint.style
        paint.style = Paint.Style.FILL
        canvas.save()
        canvas.translate(cx, cy)
        canvas.scale(size, size)
        when (suit) {
            SPADE -> canvas.drawPath(androidSpade(), paint)
            HEART -> canvas.drawPath(androidHeart(), paint)
            DIAMOND -> canvas.drawPath(androidDiamond(), paint)
            else -> {
                canvas.drawCircle(-0.25f, 0.07f, 0.215f, paint)
                canvas.drawCircle(0.25f, 0.07f, 0.215f, paint)
                canvas.drawCircle(0f, -0.22f, 0.215f, paint)
                canvas.drawPath(androidStem(), paint)
            }
        }
        canvas.restore()
        paint.style = oldStyle
    }

    private fun composePath(suit: Int, center: Offset, size: Float): ComposePath {
        fun x(v: Float) = center.x + v * size
        fun y(v: Float) = center.y + v * size
        val path = ComposePath()
        when (suit) {
            SPADE -> {
                path.moveTo(x(0f), y(-0.49f))
                path.cubicTo(x(0.12f), y(-0.33f), x(0.46f), y(-0.13f), x(0.46f), y(0.13f))
                path.cubicTo(x(0.46f), y(0.33f), x(0.23f), y(0.41f), x(0.10f), y(0.25f))
                path.cubicTo(x(0.10f), y(0.39f), x(0.15f), y(0.45f), x(0.23f), y(0.48f))
                path.lineTo(x(-0.23f), y(0.48f))
                path.cubicTo(x(-0.15f), y(0.45f), x(-0.10f), y(0.39f), x(-0.10f), y(0.25f))
                path.cubicTo(x(-0.23f), y(0.41f), x(-0.46f), y(0.33f), x(-0.46f), y(0.13f))
                path.cubicTo(x(-0.46f), y(-0.13f), x(-0.12f), y(-0.33f), x(0f), y(-0.49f))
                path.close()
            }
            HEART -> {
                path.moveTo(x(0f), y(0.47f))
                path.cubicTo(x(-0.10f), y(0.35f), x(-0.48f), y(0.13f), x(-0.48f), y(-0.14f))
                path.cubicTo(x(-0.48f), y(-0.38f), x(-0.17f), y(-0.49f), x(0f), y(-0.23f))
                path.cubicTo(x(0.17f), y(-0.49f), x(0.48f), y(-0.38f), x(0.48f), y(-0.14f))
                path.cubicTo(x(0.48f), y(0.13f), x(0.10f), y(0.35f), x(0f), y(0.47f))
                path.close()
            }
            DIAMOND -> {
                path.moveTo(x(0f), y(-0.49f))
                path.lineTo(x(0.34f), y(0f))
                path.lineTo(x(0f), y(0.49f))
                path.lineTo(x(-0.34f), y(0f))
                path.close()
            }
            else -> {
                path.moveTo(x(0.09f), y(0.08f))
                path.cubicTo(x(0.08f), y(0.28f), x(0.12f), y(0.40f), x(0.23f), y(0.48f))
                path.lineTo(x(-0.23f), y(0.48f))
                path.cubicTo(x(-0.12f), y(0.40f), x(-0.08f), y(0.28f), x(-0.09f), y(0.08f))
                path.close()
            }
        }
        return path
    }

    fun DrawScope.drawSuit(suit: Int, color: Color, center: Offset, size: Float) {
        if (size <= 0f) return
        if (suit == CLUB) {
            val r = size * 0.215f
            drawCircle(color, r, Offset(center.x - size * 0.25f, center.y + size * 0.07f))
            drawCircle(color, r, Offset(center.x + size * 0.25f, center.y + size * 0.07f))
            drawCircle(color, r, Offset(center.x, center.y - size * 0.22f))
        }
        drawPath(composePath(suit, center, size), color, style = Fill)
    }

    @Composable
    fun SuitGlyph(suit: Int, color: Color, modifier: Modifier = Modifier) {
        ComposeCanvas(modifier) {
            drawSuit(
                suit = suit,
                color = color,
                center = Offset(size.width / 2f, size.height / 2f),
                size = minOf(size.width, size.height),
            )
        }
    }
}
