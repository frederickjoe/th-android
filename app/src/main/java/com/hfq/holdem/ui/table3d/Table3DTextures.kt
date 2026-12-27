package com.hfq.holdem.ui.table3d

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import com.hfq.holdem.engine.CardUtil
import com.hfq.holdem.ui.SuitArt
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/** 程序化生成牌桌/扑克牌/筹码贴图（离线，不依赖外部图片资源）。 */
object Table3DTextures {
    const val CARD_ATLAS_COLS = 8
    const val CARD_ATLAS_ROWS = 7
    // 1.4x 分辨率：放大看牌时印刷文字与纸纹仍然清晰
    const val CARD_CELL_W = 224
    const val CARD_CELL_H = 314
    const val CARD_ATLAS_W = CARD_ATLAS_COLS * CARD_CELL_W
    const val CARD_ATLAS_H = CARD_ATLAS_ROWS * CARD_CELL_H
    const val CARD_BACK_CELL = 52
    const val CARD_SIDE_CELL = 55

    const val CHIP_ATLAS_SIZE = 1024

    private val serifBold: Typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)

    /** 与界面文字一致的打包衬线字体（R.font.display_serif，Liberation Serif Bold），加载失败时退回系统衬线。 */
    private var displayFont: Typeface = serifBold

    fun installFont(typeface: Typeface) {
        displayFont = typeface
    }

    private fun paint(color: Int = Color.WHITE, style: Paint.Style = Paint.Style.FILL): Paint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            this.style = style
        }

    private fun lighten(color: Int, fraction: Float): Int = Color.rgb(
        (Color.red(color) + (255 - Color.red(color)) * fraction).toInt().coerceIn(0, 255),
        (Color.green(color) + (255 - Color.green(color)) * fraction).toInt().coerceIn(0, 255),
        (Color.blue(color) + (255 - Color.blue(color)) * fraction).toInt().coerceIn(0, 255),
    )

    private fun darken(color: Int, fraction: Float): Int = Color.rgb(
        (Color.red(color) * (1f - fraction)).toInt().coerceIn(0, 255),
        (Color.green(color) * (1f - fraction)).toInt().coerceIn(0, 255),
        (Color.blue(color) * (1f - fraction)).toInt().coerceIn(0, 255),
    )

    private fun withAlpha(color: Int, alpha: Float): Int =
        Color.argb(
            (alpha.coerceIn(0f, 1f) * 255).toInt(),
            Color.red(color),
            Color.green(color),
            Color.blue(color),
        )

    // ------------------------------------------------------------------
    // 扑克牌图集：52 张正面 + 牌背 + 牌侧边米白
    // ------------------------------------------------------------------

    fun createCardAtlas(): Bitmap {
        val bmp = Bitmap.createBitmap(CARD_ATLAS_W, CARD_ATLAS_H, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        // 未用格（牌侧边取色处）涂成暖米白（纸芯颜色）
        c.drawColor(Color.rgb(239, 231, 214))
        val cellCount = CARD_ATLAS_COLS * CARD_ATLAS_ROWS
        for (id in 0 until cellCount) {
            val col = id % CARD_ATLAS_COLS
            val row = id / CARD_ATLAS_COLS
            val left = (col * CARD_CELL_W).toFloat()
            val top = (row * CARD_CELL_H).toFloat()
            when (id) {
                in 0..51 -> drawCardFace(c, left, top, id)
                CARD_BACK_CELL -> drawCardBack(c, left, top)
                else -> {
                    val p = paint(Color.rgb(239, 231, 214))
                    c.drawRect(left, top, left + CARD_CELL_W, top + CARD_CELL_H, p)
                }
            }
        }
        // 整张图集覆盖一层极淡的纸张纤维颗粒，统一正反面质感
        val grain = Random(881122)
        repeat(16000) {
            val x = grain.nextFloat() * CARD_ATLAS_W
            val y = grain.nextFloat() * CARD_ATLAS_H
            val len = 1f + grain.nextFloat() * 4.5f
            val ang = grain.nextFloat() * PI.toFloat()
            val light = grain.nextBoolean()
            val col = if (light) Color.argb(8 + grain.nextInt(8), 255, 250, 236)
            else Color.argb(7 + grain.nextInt(8), 70, 52, 32)
            c.drawLine(
                x, y, x + cos(ang) * len, y + sin(ang) * len,
                paint(col).apply { strokeWidth = 0.8f },
            )
        }
        return bmp
    }

    private fun drawCardFace(c: Canvas, cellLeft: Float, cellTop: Float, id: Int) {
        val sx = CARD_CELL_W / 160f
        val sy = CARD_CELL_H / 224f
        c.save()
        c.translate(cellLeft, cellTop)
        c.scale(sx, sy)
        drawCardFaceLocal(c, id)
        c.restore()
    }

    private fun drawCardFaceLocal(c: Canvas, id: Int) {
        val w = 160f
        val h = 224f
        val rnd = Random(id * 7919 + 31)

        // 纸面底色：暖白到象牙色，带一点方向性光照渐变
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, w * 0.32f, h,
                intArrayOf(Color.rgb(255, 254, 249), Color.rgb(246, 239, 223), Color.rgb(236, 226, 205)),
                floatArrayOf(0f, 0.6f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        c.drawRect(0f, 0f, w, h, bg)

        // 纸浆纤维（每张牌略有不同）
        repeat(110) {
            val x = rnd.nextFloat() * w
            val y = rnd.nextFloat() * h
            val len = 1.5f + rnd.nextFloat() * 5f
            val ang = rnd.nextFloat() * PI.toFloat()
            val col = if (rnd.nextBoolean()) Color.argb(10 + rnd.nextInt(9), 255, 250, 235)
            else Color.argb(8 + rnd.nextInt(9), 110, 86, 56)
            c.drawLine(
                x, y, x + cos(ang) * len, y + sin(ang) * len,
                paint(col).apply { strokeWidth = 0.55f },
            )
        }

        // 柔和的纸面边缘暗角与压纹边线
        val edge = paint(Color.argb(30, 110, 86, 56), Paint.Style.STROKE).apply { strokeWidth = 3.5f }
        c.drawRoundRect(RectF(2f, 2f, w - 2f, h - 2f), 15f, 15f, edge)
        val innerLine = paint(Color.argb(24, 70, 55, 35), Paint.Style.STROKE).apply { strokeWidth = 1.2f }
        c.drawRoundRect(RectF(7.5f, 7.5f, w - 7.5f, h - 7.5f), 11f, 11f, innerLine)

        val red = CardUtil.isRed(id)
        val ink = if (red) Color.rgb(186, 26, 42) else Color.rgb(1, 2, 4)
        val rank = CardUtil.rankLabel(id)
        val suitIndex = CardUtil.suit(id)

        // Liberation Serif Bold 大写/数字等高，J 不再下伸；仅 Q 的尾笔略低于基线，稍微收小上移避免贴到角标花色
        val isTailLetter = rank == "Q"
        val rankTextSize = when {
            rank.length >= 2 -> 36f
            isTailLetter -> 39f
            else -> 45f
        }
        val rankBaseline = when {
            isTailLetter -> 41f
            else -> 44f
        }
        val rankPaint = paint(ink).apply {
            typeface = displayFont
            textSize = rankTextSize
            textAlign = Paint.Align.CENTER
        }
        val suitPaint = paint(ink)

        // 油墨轻微压印：先画一层极浅的高光/阴影，再画实色油墨（黑色保持纯黑）
        val emboss = paint(Color.argb(30, 255, 255, 255)).apply {
            typeface = displayFont
            textSize = rankTextSize
            textAlign = Paint.Align.CENTER
        }
        c.drawText(rank, 27f - 0.6f, rankBaseline - 0.6f, emboss)
        SuitArt.drawOnCanvas(c, suitIndex, 26.4f, 62.4f, 25f, paint(Color.argb(22, 255, 255, 255)))
        c.drawText(rank, 27f, rankBaseline, rankPaint)
        SuitArt.drawOnCanvas(c, suitIndex, 27f, 63f, 25f, suitPaint)

        // 中央大花色：严格居中于牌面中心
        SuitArt.drawOnCanvas(c, suitIndex, w / 2f, h * 0.5f, 86f, suitPaint)

        // 右下角倒置
        c.save()
        c.rotate(180f, w / 2f, h / 2f)
        c.drawText(rank, 26.4f, rankBaseline - 0.6f, emboss)
        c.drawText(rank, 27f, rankBaseline, rankPaint)
        SuitArt.drawOnCanvas(c, suitIndex, 27f, 63f, 25f, suitPaint)
        c.restore()

        // 表面清漆的反光带
        val gloss = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, w, h * 0.6f,
                intArrayOf(
                    Color.argb(34, 255, 255, 255),
                    Color.argb(8, 255, 255, 255),
                    Color.argb(0, 255, 255, 255),
                ),
                floatArrayOf(0f, 0.42f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        c.drawRect(0f, 0f, w, h, gloss)
        // 右下角轻微暗角，模拟斜射光
        val shade = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                w * 1.1f, h * 1.15f, h * 0.95f,
                Color.argb(20, 40, 30, 18), Color.TRANSPARENT,
                Shader.TileMode.CLAMP,
            )
        }
        c.drawRect(0f, 0f, w, h, shade)
    }

    private fun drawCardBack(c: Canvas, cellLeft: Float, cellTop: Float) {
        val sx = CARD_CELL_W / 160f
        val sy = CARD_CELL_H / 224f
        c.save()
        c.translate(cellLeft, cellTop)
        c.scale(sx, sy)
        drawCardBackLocal(c)
        c.restore()
    }

    private fun drawCardBackLocal(c: Canvas) {
        val w = 160f
        val h = 224f
        // 深蓝缎面底：左上受光更亮
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                w * 0.28f, h * 0.18f, h * 1.05f,
                intArrayOf(Color.rgb(38, 108, 162), Color.rgb(22, 70, 112), Color.rgb(9, 34, 58), Color.rgb(5, 22, 40)),
                floatArrayOf(0f, 0.38f, 0.78f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        c.drawRect(0f, 0f, w, h, bg)

        // 细密斜向织纹
        val weave = paint(Color.argb(10, 220, 240, 255), Paint.Style.STROKE).apply { strokeWidth = 0.6f }
        var wx = -h
        while (wx < w + h) {
            c.drawLine(wx, 0f, wx + h, h, weave)
            wx += 5.5f
        }
        val weave2 = paint(Color.argb(7, 0, 10, 25), Paint.Style.STROKE).apply { strokeWidth = 0.6f }
        wx = -h
        while (wx < w + h) {
            c.drawLine(wx, h, wx + h, 0f, weave2)
            wx += 5.5f
        }

        val gold = Color.rgb(235, 203, 131)
        // 外框双线 + 金色压边
        c.drawRoundRect(
            RectF(7f, 7f, w - 7f, h - 7f), 15f, 15f,
            paint(Color.argb(150, 0, 10, 20), Paint.Style.STROKE).apply { strokeWidth = 5f },
        )
        c.drawRoundRect(
            RectF(8f, 8f, w - 8f, h - 8f), 14f, 14f,
            paint(withAlpha(gold, 0.95f), Paint.Style.STROKE).apply { strokeWidth = 2.6f },
        )
        c.drawRoundRect(
            RectF(13f, 13f, w - 13f, h - 13f), 11f, 11f,
            paint(withAlpha(gold, 0.55f), Paint.Style.STROKE).apply { strokeWidth = 1.1f },
        )
        c.drawRoundRect(
            RectF(17.5f, 17.5f, w - 17.5f, h - 17.5f), 9f, 9f,
            paint(Color.argb(30, 0, 0, 0), Paint.Style.STROKE).apply { strokeWidth = 1.2f },
        )

        // 菱形格纹与细点（只画在内框范围内）
        c.save()
        c.clipRect(19f, 19f, w - 19f, h - 19f)
        val line = paint(Color.argb(30, 235, 203, 131), Paint.Style.STROKE).apply { strokeWidth = 1.0f }
        val step = 18f
        var x = -h
        while (x < w + h) {
            c.drawLine(x, 0f, x + h, h, line)
            c.drawLine(x, h, x + h, 0f, line)
            x += step
        }
        // 菱形交点处的小金点
        val dot = paint(Color.argb(72, 248, 226, 174))
        for (gy in 0..11) {
            for (gx in 0..8) {
                val px = 24f + gx * 14f
                val py = 24f + gy * 15.8f
                if ((gx + gy) % 2 == 0) c.drawCircle(px, py, 1.15f, dot)
            }
        }
        // 中央徽章：深蓝椭圆 + 双金环 + 黑桃
        val cx = w / 2f
        val cy = h / 2f
        val medBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx - 16f, cy - 24f, 72f,
                intArrayOf(Color.rgb(25, 76, 118), Color.rgb(10, 37, 62), Color.rgb(5, 22, 40)),
                floatArrayOf(0f, 0.66f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        c.drawOval(RectF(cx - 47f, cy - 62f, cx + 47f, cy + 62f), medBg)
        c.drawOval(
            RectF(cx - 47f, cy - 62f, cx + 47f, cy + 62f),
            paint(withAlpha(gold, 0.95f), Paint.Style.STROKE).apply { strokeWidth = 2.4f },
        )
        c.drawOval(
            RectF(cx - 42f, cy - 56f, cx + 42f, cy + 56f),
            paint(Color.argb(15, 0, 0, 0), Paint.Style.STROKE).apply { strokeWidth = 1f },
        )
        c.drawOval(
            RectF(cx - 38f, cy - 51f, cx + 38f, cy + 51f),
            paint(withAlpha(gold, 0.5f), Paint.Style.STROKE).apply { strokeWidth = 1.1f },
        )
        // 徽章内部放射细纹
        for (i in 0 until 24) {
            val a = i * 2f * PI.toFloat() / 24f
            val r0 = 30f
            val r1 = 37f
            c.drawLine(
                cx + cos(a) * r0, cy + sin(a) * r0 * 1.24f,
                cx + cos(a) * r1, cy + sin(a) * r1 * 1.24f,
                paint(Color.argb(28, 235, 203, 131), Paint.Style.STROKE).apply { strokeWidth = 0.8f },
            )
        }
        SuitArt.drawOnCanvas(c, SuitArt.SPADE, cx - 0.6f, cy - 0.6f, 66f, paint(Color.argb(45, 0, 0, 0)))
        SuitArt.drawOnCanvas(c, SuitArt.SPADE, cx, cy, 66f, paint(withAlpha(gold, 0.98f)))
        SuitArt.drawOnCanvas(c, SuitArt.SPADE, cx - 2f, cy - 2.5f, 58f, paint(Color.argb(34, 255, 244, 214)))

        // 上下小菱形 + 两侧卷草弧线装饰
        val deco = paint(withAlpha(gold, 0.85f))
        val decoStroke = paint(withAlpha(gold, 0.55f), Paint.Style.STROKE).apply { strokeWidth = 1.1f }
        for (sign in listOf(-1f, 1f)) {
            val dy = cy + sign * 76f
            val path = Path().apply {
                moveTo(cx, dy - 7.5f)
                lineTo(cx + 7.5f, dy)
                lineTo(cx, dy + 7.5f)
                lineTo(cx - 7.5f, dy)
                close()
            }
            c.drawPath(path, deco)
            c.drawCircle(cx - 22f, dy, 2.3f, deco)
            c.drawCircle(cx + 22f, dy, 2.3f, deco)
            // 四角小弧线
            val cornerY = if (sign < 0f) 27f else h - 27f
            for (side in listOf(-1f, 1f)) {
                val cornerX = cx + side * 45f
                c.drawArc(
                    RectF(cornerX - 12f, cornerY - 12f, cornerX + 12f, cornerY + 12f),
                    if (side < 0f) 20f else 70f,
                    70f, false, decoStroke,
                )
            }
        }
        c.restore()

        // 缎面斜向高光与边缘暗角
        val sheen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, w, h,
                intArrayOf(
                    Color.argb(30, 255, 255, 255),
                    Color.argb(8, 255, 255, 255),
                    Color.argb(0, 0, 0, 0),
                    Color.argb(26, 0, 0, 0),
                ),
                floatArrayOf(0f, 0.26f, 0.58f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        c.drawRect(0f, 0f, w, h, sheen)
    }

    // ------------------------------------------------------------------
    // 筹码图集（1024）：左上 512x512 正面，下方 y=768..896 侧面环带
    // ------------------------------------------------------------------

    fun createChipAtlas(denom: Int): Bitmap {
        val base = when (denom) {
            1000 -> Color.rgb(142, 68, 173)
            500 -> Color.rgb(225, 177, 44)
            100 -> Color.rgb(192, 57, 43)
            50 -> Color.rgb(46, 158, 91)
            20 -> Color.rgb(46, 111, 217)
            10 -> Color.rgb(42, 39, 37)
            else -> Color.rgb(84, 80, 74)
        }
        val bmp = Bitmap.createBitmap(CHIP_ATLAS_SIZE, CHIP_ATLAS_SIZE, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(base)

        // 正面：先用 2x 缩放画在 256 逻辑坐标系里
        c.save()
        c.scale(2f, 2f)
        drawChipFaceLocal(c, denom, base)
        c.restore()

        // 侧面环带 y=768..896
        val sideTop = 768f
        val sideH = 128f
        val side = Paint(Paint.ANTI_ALIAS_FLAG)
        side.shader = LinearGradient(
            0f, sideTop, 0f, sideTop + sideH,
            intArrayOf(
                darken(base, 0.38f),
                darken(base, 0.14f),
                lighten(base, 0.10f),
                base,
                darken(base, 0.28f),
            ),
            floatArrayOf(0f, 0.16f, 0.42f, 0.72f, 1f),
            Shader.TileMode.CLAMP,
        )
        c.drawRect(0f, sideTop, 1024f, sideTop + sideH, side)
        // 侧面黏土极细颗粒（低对比，避免出现白点噪点）
        val srnd = Random(denom * 131 + 7)
        repeat(900) {
            val x = srnd.nextFloat() * 1024f
            val y = sideTop + srnd.nextFloat() * sideH
            val dark = srnd.nextBoolean()
            val col = if (dark) Color.argb(4 + srnd.nextInt(6), 0, 0, 0)
            else Color.argb(3 + srnd.nextInt(5), 255, 245, 225)
            c.drawCircle(x, y, 0.8f + srnd.nextFloat() * 1.4f, paint(col))
        }
        // 8 个米色边沿嵌块（与正面 8 个等分位置对应）
        // 侧面车削细纹（拉丝模具留下的极淡横向环纹）
        repeat(14) {
            val y = sideTop + 10f + it * 8.2f
            val dark = it % 2 == 0
            c.drawLine(
                0f, y, 1024f, y,
                paint(if (dark) Color.argb(8, 0, 0, 0) else Color.argb(6, 255, 245, 225)).apply { strokeWidth = 1.2f },
            )
        }
        val cream = Color.rgb(216, 204, 180)
        for (i in 0 until 8) {
            val cx = (i + 0.5f) * 128f
            val left = cx - 16.5f
            val right = cx + 16.5f
            val spot = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    left, 0f, right, 0f,
                    intArrayOf(
                        Color.argb(225, 176, 162, 138),
                        cream,
                        Color.rgb(228, 218, 196),
                        Color.argb(225, 176, 162, 138),
                    ),
                    floatArrayOf(0f, 0.24f, 0.68f, 1f),
                    Shader.TileMode.CLAMP,
                )
            }
            val r = 2.5f
            c.drawRoundRect(RectF(left, sideTop + 2f, right, sideTop + sideH - 2f), r, r, spot)
            // 嵌块边缘暗线（压入黏土的凹槽）
            c.drawRoundRect(
                RectF(left, sideTop + 2f, right, sideTop + sideH - 2f), r, r,
                paint(Color.argb(72, 0, 0, 0), Paint.Style.STROKE).apply { strokeWidth = 1.8f },
            )
            // 嵌块顶部轻微阴影、底部受光
            c.drawRect(left + 2f, sideTop + 3f, right - 2f, sideTop + 13f, paint(Color.argb(22, 0, 0, 0)))
            c.drawLine(left + 3.2f, sideTop + 8f, left + 3.2f, sideTop + sideH - 8f, paint(Color.argb(28, 255, 255, 255)).apply { strokeWidth = 1.1f })
        }
        // 侧面上下倒角明暗线
        c.drawRect(0f, sideTop, 1024f, sideTop + 3f, paint(Color.argb(58, 0, 0, 0)))
        c.drawRect(0f, sideTop + 3f, 1024f, sideTop + 5.5f, paint(Color.argb(16, 255, 245, 225)))
        c.drawRect(0f, sideTop + sideH - 4f, 1024f, sideTop + sideH, paint(Color.argb(66, 0, 0, 0)))
        return bmp
    }

    private fun drawChipFaceLocal(c: Canvas, denom: Int, base: Int) {
        val cx = 128f
        val cy = 128f
        val cream = Color.rgb(242, 232, 210)

        // 外沿底色与柔和受光
        val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx - 30f, cy - 36f, 205f,
                intArrayOf(lighten(base, 0.20f), lighten(base, 0.05f), base, darken(base, 0.22f)),
                floatArrayOf(0f, 0.34f, 0.7f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        c.drawCircle(cx, cy, 126f, basePaint)

        // 黏土复合材质的柔和色斑（大块低对比，模拟真实压模色差）
        val rnd = Random(denom * 733 + 11)
        repeat(18) {
            val a = rnd.nextFloat() * 2f * PI.toFloat()
            val r = kotlin.math.sqrt(rnd.nextFloat()) * 108f
            val br = 14f + rnd.nextFloat() * 26f
            val light = rnd.nextBoolean()
            val col = if (light) Color.argb(5 + rnd.nextInt(5), 255, 240, 215) else Color.argb(5 + rnd.nextInt(6), 0, 0, 0)
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(cx + cos(a) * r, cy + sin(a) * r, br, col, Color.TRANSPARENT, Shader.TileMode.CLAMP)
            }
            c.drawCircle(cx + cos(a) * r, cy + sin(a) * r, br, p)
        }
        // 表面压模同心细纹（极淡）
        for (rr in listOf(87f, 91f, 95f)) {
            c.drawCircle(
                cx, cy, rr,
                paint(Color.argb(8, 255, 248, 232), Paint.Style.STROKE).apply { strokeWidth = 1.1f },
            )
        }
        // 极细黏土颗粒：只用低对比暗点，避免黑色筹码出现白色噪点
        repeat(420) {
            val a = rnd.nextFloat() * 2f * PI.toFloat()
            val r = kotlin.math.sqrt(rnd.nextFloat()) * 121f
            val col = Color.argb(4 + rnd.nextInt(5), 0, 0, 0)
            c.drawCircle(cx + cos(a) * r, cy + sin(a) * r, 0.6f + rnd.nextFloat() * 1.2f, paint(col))
        }

        // 外圈 8 块米色嵌块：靠近外沿、更真实的比例，带偏移投影与柔和受光
        val spotR = 109f
        val spotShadowRect = RectF(cx - spotR + 0.9f, cy - spotR + 1.2f, cx + spotR + 0.9f, cy + spotR + 1.2f)
        val spotRect = RectF(cx - spotR, cy - spotR, cx + spotR, cy + spotR)
        val spotShadow = paint(Color.argb(58, 0, 0, 0), Paint.Style.STROKE).apply {
            strokeWidth = 20.5f
            strokeCap = Paint.Cap.ROUND
        }
        for (i in 0 until 8) {
            c.drawArc(spotShadowRect, i * 45f - 6.7f, 13.4f, false, spotShadow)
        }
        val spotPaint = paint(withAlpha(cream, 0.97f), Paint.Style.STROKE).apply {
            strokeWidth = 17.0f
            strokeCap = Paint.Cap.ROUND
        }
        for (i in 0 until 8) {
            c.drawArc(spotRect, i * 45f - 6.7f, 13.4f, false, spotPaint)
        }
        // 嵌块内部高光细线
        val spotRectHi = RectF(cx - spotR + 1.2f, cy - spotR + 1.2f, cx + spotR - 1.2f, cy + spotR - 1.2f)
        for (i in 0 until 8) {
            c.drawArc(
                spotRectHi, i * 45f - 5.0f, 10.0f, false,
                paint(Color.argb(34, 255, 255, 255), Paint.Style.STROKE).apply { strokeWidth = 1.4f; strokeCap = Paint.Cap.ROUND },
            )
        }

        // 外圈压模环线：整体暗环 + 左上受光亮弧 + 右下暗弧（避免平涂圆环）
        c.drawCircle(cx, cy, 122.5f, paint(Color.argb(125, 0, 0, 0), Paint.Style.STROKE).apply { strokeWidth = 2.6f })
        c.drawArc(
            RectF(cx - 118f, cy - 118f, cx + 118f, cy + 118f),
            172f, 112f, false,
            paint(withAlpha(lighten(base, 0.82f), 0.45f), Paint.Style.STROKE).apply {
                strokeWidth = 2.2f
                maskFilter = BlurMaskFilter(1.0f, BlurMaskFilter.Blur.NORMAL)
            },
        )
        c.drawArc(
            RectF(cx - 119f, cy - 119f, cx + 119f, cy + 119f),
            -8f, 86f, false,
            paint(Color.argb(48, 0, 0, 0), Paint.Style.STROKE).apply {
                strokeWidth = 2.6f
                maskFilter = BlurMaskFilter(1.2f, BlurMaskFilter.Blur.NORMAL)
            },
        )
        // 内圈凹槽（暗线 + 左上高光）
        c.drawCircle(cx, cy, 81f, paint(Color.argb(135, 0, 0, 0), Paint.Style.STROKE).apply { strokeWidth = 3.8f })
        c.drawArc(
            RectF(cx - 78.5f, cy - 78.5f, cx + 78.5f, cy + 78.5f),
            168f, 108f, false,
            paint(Color.argb(34, 255, 250, 235), Paint.Style.STROKE).apply { strokeWidth = 1.6f },
        )

        // 内芯米白嵌片
        val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx - 22f, cy - 26f, 128f,
                intArrayOf(Color.rgb(246, 241, 229), Color.rgb(223, 212, 190), Color.rgb(188, 175, 150)),
                floatArrayOf(0f, 0.56f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        c.drawCircle(cx, cy, 75f, corePaint)
        // 嵌片表面细微陶瓷颗粒
        repeat(280) {
            val a = rnd.nextFloat() * 2f * PI.toFloat()
            val r = kotlin.math.sqrt(rnd.nextFloat()) * 72f
            val col = if (rnd.nextBoolean()) Color.argb(5, 255, 255, 250)
            else Color.argb(5, 90, 74, 50)
            c.drawCircle(cx + cos(a) * r, cy + sin(a) * r, 0.4f + rnd.nextFloat() * 0.8f, paint(col))
        }
        // 中央嵌片略凹：左上内阴影更重、右下边缘带一点环境反光，强化真实凹槽感
        val recessShade = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx + 8f, cy + 10f, 84f,
                intArrayOf(
                    Color.argb(0, 40, 30, 20), Color.argb(0, 40, 30, 20),
                    Color.argb(44, 40, 30, 20), Color.argb(112, 32, 22, 14),
                ),
                floatArrayOf(0f, 0.52f, 0.84f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        c.save()
        c.clipPath(Path().apply { addCircle(cx, cy, 75f, Path.Direction.CW) })
        c.drawCircle(cx, cy, 75f, recessShade)
        c.restore()
        c.drawCircle(cx, cy, 75f, paint(Color.argb(150, 32, 22, 14), Paint.Style.STROKE).apply { strokeWidth = 2.6f })
        c.drawCircle(cx, cy, 70.5f, paint(Color.argb(30, 255, 255, 255), Paint.Style.STROKE).apply { strokeWidth = 1.2f })
        // 凹槽右下内缘的柔和反光
        c.drawArc(
            RectF(cx - 71.8f, cy - 71.8f, cx + 71.8f, cy + 71.8f),
            8f, 72f, false,
            paint(Color.argb(64, 255, 252, 238), Paint.Style.STROKE).apply {
                strokeWidth = 2.6f
                maskFilter = BlurMaskFilter(1.4f, BlurMaskFilter.Blur.NORMAL)
            },
        )

        // 面额数字：带压印阴影与高光
        val label = denom.toString()
        val textSize = when {
            denom >= 1000 -> 52f
            denom >= 100 -> 61f
            else -> 69f
        }
        fun textPaint(color: Int, stroke: Boolean = false): Paint =
            paint(color, if (stroke) Paint.Style.STROKE else Paint.Style.FILL).apply {
                typeface = displayFont
                this.textSize = textSize
                textAlign = Paint.Align.CENTER
            }
        val fm = textPaint(Color.BLACK).fontMetrics
        val baseline = cy - (fm.ascent + fm.descent) / 2f
        // 下缘高光（模拟压印凸起）
        c.drawText(label, cx - 1.0f, baseline - 1.0f, textPaint(Color.argb(45, 255, 255, 250)))
        // 上缘暗影
        c.drawText(label, cx + 1.1f, baseline + 1.3f, textPaint(Color.argb(58, 20, 15, 8), stroke = true).apply { strokeWidth = 1.8f })
        c.drawText(label, cx, baseline, textPaint(Color.rgb(26, 24, 22)))

        // 整体顶光渐变（左上亮、右下暗）
        val lightOverlay = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx - 44f, cy - 52f, 185f,
                intArrayOf(Color.argb(22, 255, 255, 255), Color.argb(0, 255, 255, 255), Color.argb(24, 0, 0, 0)),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        c.drawCircle(cx, cy, 126f, lightOverlay)
    }

    // ------------------------------------------------------------------
    // 绿色绒面牌布
    // ------------------------------------------------------------------

    fun createFeltTexture(): Bitmap {
        // 贴图宽高比与竖椭圆桌面一致（FELT_RX / FELT_RZ），文字和花纹不会被拉变形
        val w = 1024
        val h = 1638
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        // 逻辑坐标 640x1024，按画布缩放绘制更细腻的绒面
        val scale = w / 640f
        c.save()
        c.scale(scale, scale)
        val lw = 640f
        val lh = 1024f
        val cx = lw * 0.5f
        val cy = lh * 0.5f
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx - 30f, cy - 60f, lh * 0.58f,
                intArrayOf(
                    Color.rgb(17, 103, 73),
                    Color.rgb(12, 84, 59),
                    Color.rgb(8, 61, 43),
                    Color.rgb(5, 41, 29),
                    Color.rgb(3, 26, 19),
                ),
                floatArrayOf(0f, 0.3f, 0.58f, 0.82f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        c.drawRect(0f, 0f, lw, lh, bg)

        // 大块柔和色差与受光不均（绒面深浅变化）
        val rnd = Random(20261222)
        repeat(48) {
            val bx = rnd.nextFloat() * lw
            val by = rnd.nextFloat() * lh
            val r = 40f + rnd.nextFloat() * 140f
            val light = rnd.nextBoolean()
            val col = if (light) Color.argb(9, 175, 255, 220) else Color.argb(13, 0, 18, 10)
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(bx, by, r, col, Color.TRANSPARENT, Shader.TileMode.CLAMP)
            }
            c.drawCircle(bx, by, r, p)
        }

        // 绒面纤维：更少、更长、更低对比，避免细小线条在斜视时出现锯齿感/雪花感
        repeat(7000) {
            val x = rnd.nextFloat() * lw
            val y = rnd.nextFloat() * lh
            val len = 1.4f + rnd.nextFloat() * 4.6f
            val angle = rnd.nextFloat() * PI.toFloat() * 0.55f - 0.2f + (rnd.nextFloat() - 0.5f) * 1.1f
            val a = 4 + rnd.nextInt(8)
            val col = if (rnd.nextBoolean()) Color.argb(a, 190, 255, 222) else Color.argb(a + 1, 0, 16, 10)
            c.drawLine(
                x, y, x + cos(angle) * len, y + sin(angle) * len,
                paint(col).apply { strokeWidth = 0.9f + rnd.nextFloat() * 0.4f },
            )
        }
        // 细小绒点（低对比，只保留绒面细腻感）
        repeat(2400) {
            val x = rnd.nextFloat() * lw
            val y = rnd.nextFloat() * lh
            val light = rnd.nextBoolean()
            val col = if (light) Color.argb(3 + rnd.nextInt(5), 205, 250, 226)
            else Color.argb(5 + rnd.nextInt(7), 0, 14, 9)
            c.drawCircle(x, y, 0.55f + rnd.nextFloat() * 1.1f, paint(col))
        }

        // 靠近护栏的内沿自然压暗，模拟护栏遮挡与绒面倒伏
        val edgeShade = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.argb(28, 0, 12, 7)
            strokeWidth = 34f
            maskFilter = BlurMaskFilter(18f, BlurMaskFilter.Blur.NORMAL)
        }
        c.drawOval(RectF(8f, 10f, lw - 8f, lh - 10f), edgeShade)
        val edgeShade2 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.argb(14, 0, 10, 6)
            strokeWidth = 60f
            maskFilter = BlurMaskFilter(30f, BlurMaskFilter.Blur.NORMAL)
        }
        c.drawOval(RectF(16f, 20f, lw - 16f, lh - 20f), edgeShade2)

        // 金色椭圆镶边（带压印阴影与高光）
        val gold = Color.rgb(235, 203, 131)
        fun inlayOval(insetX: Float, insetY: Float, stroke: Float, alpha: Float) {
            val rect = RectF(insetX, insetY, lw - insetX, lh - insetY)
            c.drawOval(
                RectF(insetX + 0.9f, insetY + 1.2f, lw - insetX + 0.9f, lh - insetY + 1.2f),
                paint(Color.argb(90, 0, 10, 6), Paint.Style.STROKE).apply { strokeWidth = stroke + 1.4f },
            )
            c.drawOval(rect, paint(withAlpha(gold, alpha), Paint.Style.STROKE).apply { strokeWidth = stroke })
            c.drawOval(
                RectF(insetX + 0.5f, insetY + 0.4f, lw - insetX + 0.5f, lh - insetY + 0.4f),
                paint(Color.argb(36, 255, 248, 220), Paint.Style.STROKE).apply { strokeWidth = stroke * 0.42f },
            )
        }
        inlayOval(17f, 21f, 3.4f, 0.55f)
        inlayOval(30f, 36f, 1.6f, 0.30f)
        inlayOval(41f, 50f, 1.2f, 0.16f)

        // 远端文字与装饰（压印效果）
        fun embossedText(text: String, cx: Float, baseline: Float, size: Float, alpha: Float, spacing: Float) {
            drawSpacedText(c, text, cx + 0.9f, baseline + 1.2f, size, Color.argb(80, 0, 12, 7), spacing)
            drawSpacedText(c, text, cx, baseline, size, withAlpha(gold, alpha), spacing)
            drawSpacedText(c, text, cx - 0.5f, baseline - 0.5f, size, Color.argb(30, 255, 250, 225), spacing)
        }
        embossedText("TEXAS HOLD'EM", cx, lh * 0.115f, 34f, 0.32f, 4f)
        embossedText("NO LIMIT", cx, lh * 0.145f, 14f, 0.24f, 4f)
        val deco = paint(withAlpha(gold, 0.22f), Paint.Style.STROKE).apply { strokeWidth = 1.25f }
        val decoShadow = paint(Color.argb(60, 0, 12, 7), Paint.Style.STROKE).apply { strokeWidth = 2.2f }
        val decoLines = listOf(
            floatArrayOf(cx - lw * 0.31f, lh * 0.085f, cx - lw * 0.10f, lh * 0.085f),
            floatArrayOf(cx + lw * 0.10f, lh * 0.085f, cx + lw * 0.31f, lh * 0.085f),
            floatArrayOf(cx - lw * 0.25f, lh * 0.130f, cx - lw * 0.11f, lh * 0.130f),
            floatArrayOf(cx + lw * 0.11f, lh * 0.130f, cx + lw * 0.25f, lh * 0.130f),
        )
        for (l in decoLines) {
            c.drawLine(l[0] + 0.8f, l[1] + 1f, l[2] + 0.8f, l[3] + 1f, decoShadow)
            c.drawLine(l[0], l[1], l[2], l[3], deco)
        }

        // 桌面中央淡淡的竖椭圆装饰（双线压印）
        fun centerOval(rx: Float, ry: Float, stroke: Float, alpha: Float) {
            val rect = RectF(cx - rx, cy - ry, cx + rx, cy + ry)
            c.drawOval(
                RectF(cx - rx + 0.8f, cy - ry + 1f, cx + rx + 0.8f, cy + ry + 1f),
                paint(Color.argb(55, 0, 12, 7), Paint.Style.STROKE).apply { strokeWidth = stroke + 1f },
            )
            c.drawOval(rect, paint(withAlpha(gold, alpha), Paint.Style.STROKE).apply { strokeWidth = stroke })
        }
        centerOval(lw * 0.36f, lh * 0.22f, 2.5f, 0.10f)
        centerOval(lw * 0.30f, lh * 0.185f, 1.45f, 0.075f)

        // 四角小菱形（压印）
        val diamondShadow = paint(Color.argb(55, 0, 10, 6))
        val diamond = paint(withAlpha(gold, 0.22f))
        for (sx in listOf(-1f, 1f)) {
            for (sy in listOf(-1f, 1f)) {
                val px = cx + sx * lw * 0.29f
                val py = cy + sy * lh * 0.32f
                fun diamondPath(ox: Float, oy: Float) = Path().apply {
                    moveTo(px + ox, py + oy - 7f); lineTo(px + ox + 7f, py + oy)
                    lineTo(px + ox, py + oy + 7f); lineTo(px + ox - 7f, py + oy); close()
                }
                c.drawPath(diamondPath(0.8f, 1f), diamondShadow)
                c.drawPath(diamondPath(0f, 0f), diamond)
            }
        }
        SuitArt.drawOnCanvas(c, SuitArt.SPADE, cx + 0.9f, lh * 0.87f + 1.2f, 62f, paint(Color.argb(55, 0, 12, 7)))
        SuitArt.drawOnCanvas(c, SuitArt.SPADE, cx, lh * 0.87f, 62f, paint(withAlpha(gold, 0.13f)))
        c.restore()
        return bmp
    }

    private fun drawSpacedText(
        c: Canvas,
        text: String,
        centerX: Float,
        baselineY: Float,
        size: Float,
        color: Int,
        spacing: Float,
    ) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            typeface = displayFont
            textSize = size
            textAlign = Paint.Align.CENTER
        }
        if (spacing <= 0f) {
            c.drawText(text, centerX, baselineY, p)
            return
        }
        val widths = text.map { p.measureText(it.toString()) }
        val total = widths.sum() + spacing * (text.length - 1)
        var x = centerX - total / 2f
        text.forEachIndexed { i, ch ->
            val w = widths[i]
            c.drawText(ch.toString(), x + w / 2f, baselineY, p)
            x += w + spacing
        }
    }

    // ------------------------------------------------------------------
    // 皮质护栏与木质桌身
    // ------------------------------------------------------------------

    fun createRailTexture(): Bitmap {
        val w = 2048
        val h = 512
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val base = Color.rgb(49, 32, 22)
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, 0f, h.toFloat(),
                intArrayOf(
                    darken(base, 0.28f), darken(base, 0.08f), lighten(base, 0.07f),
                    base, lighten(base, 0.04f), darken(base, 0.18f), darken(base, 0.34f),
                ),
                floatArrayOf(0f, 0.14f, 0.34f, 0.5f, 0.70f, 0.88f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bg)

        val rnd = Random(778899)
        // 皮革大块明暗（马鞍皮的自然色差）
        repeat(80) {
            val cx = rnd.nextFloat() * w
            val cy = rnd.nextFloat() * h
            val r = 50f + rnd.nextFloat() * 210f
            val light = rnd.nextBoolean()
            val col = if (light) Color.argb(11, 255, 222, 184) else Color.argb(18, 0, 0, 0)
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(cx, cy, r, col, Color.TRANSPARENT, Shader.TileMode.CLAMP)
            }
            c.drawCircle(cx, cy, r, p)
        }
        // 皮革荔枝纹：更大颗但更低对比的柔和纹理，压掉高频噪点避免斜视锯齿
        repeat(4600) {
            val x = rnd.nextFloat() * w
            val y = rnd.nextFloat() * h
            val r = 1.8f + rnd.nextFloat() * 3.8f
            c.drawOval(
                RectF(x - r * 1.25f + 0.7f, y - r * 0.8f + 0.9f, x + r * 1.25f + 0.7f, y + r * 0.8f + 0.9f),
                paint(Color.argb(14 + rnd.nextInt(13), 0, 0, 0)),
            )
            if (rnd.nextInt(3) != 0) {
                c.drawOval(
                    RectF(x - r * 0.85f - 0.5f, y - r * 0.55f - 0.6f, x + r * 0.85f - 0.5f, y + r * 0.55f - 0.6f),
                    paint(Color.argb(9 + rnd.nextInt(10), 255, 224, 188)),
                )
            }
        }
        // 少量细小毛孔，保持皮革质感但不过分抢眼
        repeat(2600) {
            val x = rnd.nextFloat() * w
            val y = rnd.nextFloat() * h
            val r = 0.8f + rnd.nextFloat() * 1.0f
            c.drawCircle(x, y, r, paint(Color.argb(4 + rnd.nextInt(5), 0, 0, 0)))
        }
        // 细褶皱纹
        repeat(72) {
            val x0 = rnd.nextFloat() * w
            val y0 = rnd.nextFloat() * h
            val len = 26f + rnd.nextFloat() * 150f
            val path = Path()
            path.moveTo(x0, y0)
            val steps = 6
            var px = x0
            var py = y0
            repeat(steps) {
                px += len / steps + (rnd.nextFloat() - 0.5f) * 16f
                py += (rnd.nextFloat() - 0.5f) * 12f
                path.lineTo(px, py)
            }
            c.drawPath(path, paint(Color.argb(12, 0, 0, 0), Paint.Style.STROKE).apply { strokeWidth = 1.6f })
            c.drawPath(path, paint(Color.argb(7, 255, 225, 190), Paint.Style.STROKE).apply { strokeWidth = 0.9f })
        }
        // 上下边缘压边沟槽
        val grooveColor = Color.argb(90, 0, 0, 0)
        c.drawLine(0f, 22f, w.toFloat(), 22f, paint(grooveColor).apply { strokeWidth = 3.5f })
        c.drawLine(0f, 25f, w.toFloat(), 25f, paint(Color.argb(28, 255, 225, 190)).apply { strokeWidth = 1.4f })
        c.drawLine(0f, h - 24f, w.toFloat(), h - 24f, paint(grooveColor).apply { strokeWidth = 3.5f })
        c.drawLine(0f, h - 21f, w.toFloat(), h - 21f, paint(Color.argb(24, 255, 225, 190)).apply { strokeWidth = 1.4f })

        // 两排马鞍缝线（带投影与丝线高光）
        fun stitchRow(y: Float) {
            val dash = android.graphics.DashPathEffect(floatArrayOf(13f, 10f), 0f)
            val shadow = paint(Color.argb(88, 0, 0, 0), Paint.Style.STROKE).apply {
                strokeWidth = 5.2f
                pathEffect = dash
                strokeCap = Paint.Cap.ROUND
            }
            val thread = paint(Color.argb(188, 202, 162, 108), Paint.Style.STROKE).apply {
                strokeWidth = 3.7f
                pathEffect = dash
                strokeCap = Paint.Cap.ROUND
            }
            val hi = paint(Color.argb(48, 255, 232, 194), Paint.Style.STROKE).apply {
                strokeWidth = 1.0f
                pathEffect = dash
                strokeCap = Paint.Cap.ROUND
            }
            c.drawLine(0f, y + 2.5f, w.toFloat(), y + 2.5f, shadow)
            c.drawLine(0f, y, w.toFloat(), y, thread)
            c.drawLine(0f, y - 1.1f, w.toFloat(), y - 1.1f, hi)
        }
        stitchRow(110f)
        stitchRow(404f)

        // 顶部鼓起的柔和反光带
        val ridge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 140f, 0f, 380f,
                intArrayOf(
                    Color.argb(0, 255, 235, 205),
                    Color.argb(18, 255, 235, 205),
                    Color.argb(26, 255, 235, 205),
                    Color.argb(12, 255, 235, 205),
                    Color.argb(0, 255, 235, 205),
                ),
                floatArrayOf(0f, 0.3f, 0.5f, 0.72f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        c.drawRect(0f, 140f, w.toFloat(), 380f, ridge)
        return bmp
    }

    fun createWoodTexture(): Bitmap {
        val w = 2048
        val h = 512
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, 0f, h.toFloat(),
                intArrayOf(
                    Color.rgb(28, 15, 9), Color.rgb(52, 28, 15), Color.rgb(38, 20, 11),
                    Color.rgb(24, 12, 6), Color.rgb(12, 6, 3),
                ),
                floatArrayOf(0f, 0.12f, 0.55f, 0.82f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bg)
        val rnd = Random(424242)

        // 横向木纹：沿桌沿方向延伸的波浪纹理
        repeat(220) {
            val baseY = rnd.nextFloat() * h
            val amp = 2f + rnd.nextFloat() * 15f
            val freq = 0.0025f + rnd.nextFloat() * 0.006f
            val phase = rnd.nextFloat() * 2f * PI.toFloat()
            val width = 0.7f + rnd.nextFloat() * 5.5f
            val light = rnd.nextBoolean()
            val col = if (light) Color.argb(10 + rnd.nextInt(16), 175, 106, 58)
            else Color.argb(12 + rnd.nextInt(18), 0, 0, 0)
            val path = Path().apply {
                var x = -20f
                var first = true
                while (x <= w + 20f) {
                    val y = baseY + sin(x * freq + phase) * amp + sin(x * freq * 2.7f + phase * 1.7f) * amp * 0.35f
                    if (first) { moveTo(x, y); first = false } else lineTo(x, y)
                    x += 14f
                }
            }
            c.drawPath(path, paint(col, Paint.Style.STROKE).apply { strokeWidth = width })
        }

        // 几个木结（年轮弧线）
        repeat(4) {
            val kx = 200f + rnd.nextFloat() * (w - 400f)
            val ky = 170f + rnd.nextFloat() * (h - 340f)
            for (ring in 0 until 8) {
                val rx = 14f + ring * 13f
                val ry = 5f + ring * 5.5f
                val alpha = 26 - ring * 2
                c.drawOval(
                    RectF(kx - rx * 2.1f, ky - ry, kx + rx * 2.1f, ky + ry),
                    paint(Color.argb(alpha.coerceAtLeast(5), 0, 0, 0), Paint.Style.STROKE).apply { strokeWidth = 1.4f },
                )
                c.drawOval(
                    RectF(kx - rx * 2.1f + 1f, ky - ry + 1f, kx + rx * 2.1f + 1f, ky + ry + 1f),
                    paint(Color.argb((alpha * 0.5f).toInt().coerceAtLeast(3), 180, 115, 65), Paint.Style.STROKE).apply { strokeWidth = 0.8f },
                )
            }
        }
        // 导管细孔
        repeat(800) {
            val x = rnd.nextFloat() * w
            val y = rnd.nextFloat() * h
            val len = 6f + rnd.nextFloat() * 22f
            c.drawLine(
                x, y, x + len, y + (rnd.nextFloat() - 0.5f) * 2f,
                paint(Color.argb(10 + rnd.nextInt(10), 0, 0, 0)).apply { strokeWidth = 1.0f + rnd.nextFloat() * 1.4f },
            )
        }
        // 清漆柔和高光与底部自然压暗（去掉黄铜嵌线与踢脚亮线，避免细条在转动时闪烁）
        val varnish = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, 0f, h.toFloat(),
                intArrayOf(
                    Color.argb(0, 255, 214, 160), Color.argb(18, 255, 214, 160),
                    Color.argb(0, 0, 0, 0), Color.argb(74, 0, 0, 0),
                ),
                floatArrayOf(0.1f, 0.42f, 0.72f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), varnish)
        // 木壁最上缘加一点柔和环境遮蔽，让与皮革护栏的接缝自然干净
        val topAo = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, 0f, 46f,
                intArrayOf(Color.argb(70, 0, 0, 0), Color.argb(0, 0, 0, 0)),
                null,
                Shader.TileMode.CLAMP,
            )
        }
        c.drawRect(0f, 0f, w.toFloat(), 46f, topAo)
        return bmp
    }

    // ------------------------------------------------------------------
    // 桌面小贴片（空卡位 / 获胜高光）
    // ------------------------------------------------------------------

    fun createCardSlotTexture(): Bitmap {
        val w = 256
        val h = 358
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        // 内凹暗影 + 柔和金边
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                w * 0.5f, h * 0.5f, h * 0.58f,
                intArrayOf(Color.argb(30, 0, 14, 8), Color.argb(54, 0, 8, 5)),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        c.drawRoundRect(RectF(8f, 8f, w - 8f, h - 8f), 24f, 24f, fill)
        c.drawRoundRect(
            RectF(9.5f, 10.5f, w - 9.5f, h - 8.5f),
            24f, 24f,
            paint(Color.argb(70, 0, 10, 6), Paint.Style.STROKE).apply { strokeWidth = 4f },
        )
        c.drawRoundRect(
            RectF(9f, 9f, w - 9f, h - 9f),
            23f, 23f,
            paint(Color.argb(72, 235, 203, 131), Paint.Style.STROKE).apply { strokeWidth = 2.6f },
        )
        c.drawRoundRect(
            RectF(16f, 16f, w - 16f, h - 16f),
            17f, 17f,
            paint(Color.argb(28, 255, 255, 255), Paint.Style.STROKE).apply { strokeWidth = 1.2f },
        )
        return bmp
    }

    fun createCardGlowTexture(): Bitmap {
        val w = 256
        val h = 358
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val gold = Color.rgb(242, 212, 144)
        val outer = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(gold, 0.68f)
            style = Paint.Style.STROKE
            strokeWidth = 28f
            maskFilter = BlurMaskFilter(26f, BlurMaskFilter.Blur.NORMAL)
        }
        c.drawRoundRect(RectF(22f, 22f, w - 22f, h - 22f), 26f, 26f, outer)
        val inner = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(gold, 0.82f)
            style = Paint.Style.STROKE
            strokeWidth = 6f
            maskFilter = BlurMaskFilter(4f, BlurMaskFilter.Blur.NORMAL)
        }
        c.drawRoundRect(RectF(22f, 22f, w - 22f, h - 22f), 26f, 26f, inner)
        return bmp
    }

    // ------------------------------------------------------------------
    // 接触阴影贴片（筹码/扑克牌与桌面的环境遮蔽，用来消除悬浮感）
    // ------------------------------------------------------------------

    fun createChipContactShadowTexture(): Bitmap {
        val size = 128
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val cx = size * 0.5f
        val r = size * 0.5f
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx, cx, r,
                intArrayOf(
                    Color.argb(115, 0, 0, 0),
                    Color.argb(98, 0, 0, 0),
                    Color.argb(58, 0, 0, 0),
                    Color.argb(16, 0, 0, 0),
                    Color.argb(0, 0, 0, 0),
                ),
                floatArrayOf(0f, 0.45f, 0.72f, 0.88f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        c.drawCircle(cx, cx, r, p)
        return bmp
    }

    fun createCardContactShadowTexture(): Bitmap {
        val w = 256
        val h = 358
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val blur = 15f
        val outer = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(105, 0, 0, 0)
            style = Paint.Style.FILL
            maskFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL)
        }
        c.drawRoundRect(RectF(34f, 34f, w - 34f, h - 34f), 26f, 26f, outer)
        val core = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(62, 0, 0, 0)
            style = Paint.Style.FILL
            maskFilter = BlurMaskFilter(8f, BlurMaskFilter.Blur.NORMAL)
        }
        c.drawRoundRect(RectF(28f, 28f, w - 28f, h - 28f), 24f, 24f, core)
        return bmp
    }
}
