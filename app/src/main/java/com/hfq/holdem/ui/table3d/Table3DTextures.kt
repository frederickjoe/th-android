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
    const val CARD_CELL_W = 160
    const val CARD_CELL_H = 224
    const val CARD_ATLAS_W = CARD_ATLAS_COLS * CARD_CELL_W
    const val CARD_ATLAS_H = CARD_ATLAS_ROWS * CARD_CELL_H
    const val CARD_BACK_CELL = 52
    const val CARD_SIDE_CELL = 55

    const val CHIP_ATLAS_SIZE = 512

    private val serifBold: Typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
    private val serif: Typeface = Typeface.create(Typeface.SERIF, Typeface.NORMAL)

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
        Color.argb((alpha.coerceIn(0f, 1f) * 255).toInt(), Color.red(color), Color.green(color), Color.blue(color))

    // ------------------------------------------------------------------
    // 扑克牌图集：52 张正面 + 牌背（同单元格），其余格作牌边米白
    // ------------------------------------------------------------------

    fun createCardAtlas(): Bitmap {
        val bmp = Bitmap.createBitmap(CARD_ATLAS_W, CARD_ATLAS_H, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        // 未用格（牌侧边取色处）涂成暖米白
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
        return bmp
    }

    private fun drawCardFace(c: Canvas, left: Float, top: Float, id: Int) {
        val w = CARD_CELL_W.toFloat()
        val h = CARD_CELL_H.toFloat()
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                left, top, left + w * 0.25f, top + h,
                Color.rgb(255, 254, 249), Color.rgb(241, 233, 216),
                Shader.TileMode.CLAMP,
            )
        }
        c.drawRect(left, top, left + w, top + h, bg)

        // 柔和纸面暗角
        val edge = paint(Color.argb(24, 120, 100, 70), Paint.Style.STROKE).apply { strokeWidth = 4f }
        c.drawRoundRect(RectF(left + 2f, top + 2f, left + w - 2f, top + h - 2f), 16f, 16f, edge)
        val innerLine = paint(Color.argb(26, 60, 50, 35), Paint.Style.STROKE).apply { strokeWidth = 1.5f }
        c.drawRoundRect(RectF(left + 8f, top + 8f, left + w - 8f, top + h - 8f), 11f, 11f, innerLine)

        val red = CardUtil.isRed(id)
        val ink = if (red) Color.rgb(192, 34, 48) else Color.rgb(2, 3, 5)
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
            isTailLetter -> top + 41f
            else -> top + 44f
        }
        val rankPaint = paint(ink).apply {
            typeface = displayFont
            textSize = rankTextSize
            textAlign = Paint.Align.CENTER
        }
        val suitPaint = paint(ink)

        // 左上角：点数 + 小花色（花色用矢量绘制，避免字体回退成灰色/彩色 emoji）
        c.drawText(rank, left + 27f, rankBaseline, rankPaint)
        SuitArt.drawOnCanvas(c, suitIndex, left + 27f, top + 63f, 25f, suitPaint)
        // 中间大花色：严格居中于牌面中心
        SuitArt.drawOnCanvas(c, suitIndex, left + w / 2f, top + h * 0.5f, 86f, suitPaint)
        // 右下角倒置
        c.save()
        c.rotate(180f, left + w / 2f, top + h / 2f)
        c.drawText(rank, left + 27f, rankBaseline, rankPaint)
        SuitArt.drawOnCanvas(c, suitIndex, left + 27f, top + 63f, 25f, suitPaint)
        c.restore()

        // 高光纸感
        val gloss = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                left, top, left + w, top + h * 0.55f,
                Color.argb(28, 255, 255, 255), Color.argb(0, 255, 255, 255),
                Shader.TileMode.CLAMP,
            )
        }
        c.drawRect(left, top, left + w, top + h, gloss)
    }

    private fun drawCardBack(c: Canvas, left: Float, top: Float) {
        val w = CARD_CELL_W.toFloat()
        val h = CARD_CELL_H.toFloat()
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                left, top, left + w, top + h,
                Color.rgb(30, 92, 140), Color.rgb(11, 41, 68),
                Shader.TileMode.CLAMP,
            )
        }
        c.drawRect(left, top, left + w, top + h, bg)

        val gold = Color.rgb(235, 203, 131)
        val border = paint(withAlpha(gold, 0.9f), Paint.Style.STROKE).apply { strokeWidth = 3.5f }
        c.drawRoundRect(RectF(left + 9f, top + 9f, left + w - 9f, top + h - 9f), 14f, 14f, border)
        val border2 = paint(withAlpha(gold, 0.5f), Paint.Style.STROKE).apply { strokeWidth = 1.5f }
        c.drawRoundRect(RectF(left + 16f, top + 16f, left + w - 16f, top + h - 16f), 10f, 10f, border2)

        // 菱形格纹
        c.save()
        c.clipRect(left + 17f, top + 17f, left + w - 17f, top + h - 17f)
        val line = paint(Color.argb(42, 235, 203, 131), Paint.Style.STROKE).apply { strokeWidth = 1.4f }
        val step = 22f
        var x = left - h
        while (x < left + w + h) {
            c.drawLine(x, top, x + h, top + h, line)
            c.drawLine(x, top + h, x + h, top, line)
            x += step
        }
        // 细小的点阵
        val dot = paint(Color.argb(58, 245, 225, 175))
        for (gy in 0..10) {
            for (gx in 0..7) {
                val px = left + 24f + gx * 16f
                val py = top + 24f + gy * 17.5f
                if ((gx + gy) % 2 == 0) c.drawCircle(px, py, 1.5f, dot)
            }
        }
        c.restore()

        // 中央徽章
        val cx = left + w / 2f
        val cy = top + h / 2f
        val med = paint(Color.rgb(14, 48, 78))
        c.drawOval(RectF(cx - 44f, cy - 58f, cx + 44f, cy + 58f), med)
        val medRing = paint(gold, Paint.Style.STROKE).apply { strokeWidth = 2.5f }
        c.drawOval(RectF(cx - 44f, cy - 58f, cx + 44f, cy + 58f), medRing)
        c.drawOval(RectF(cx - 36f, cy - 49f, cx + 36f, cy + 49f), paint(withAlpha(gold, 0.45f), Paint.Style.STROKE).apply { strokeWidth = 1.2f })
        SuitArt.drawOnCanvas(c, SuitArt.SPADE, cx, cy, 68f, paint(withAlpha(gold, 0.95f)))

        // 顶部与底部小菱形装饰
        val deco = paint(withAlpha(gold, 0.75f))
        for (sign in listOf(-1f, 1f)) {
            val dy = cy + sign * 74f
            val path = Path().apply {
                moveTo(cx, dy - 8f)
                lineTo(cx + 8f, dy)
                lineTo(cx, dy + 8f)
                lineTo(cx - 8f, dy)
                close()
            }
            c.drawPath(path, deco)
        }
    }

    // ------------------------------------------------------------------
    // 筹码图集：左上 256x256 正面，下方 y=384..448 一圈侧面条纹
    // ------------------------------------------------------------------

    fun createChipAtlas(denom: Int): Bitmap {
        val base = when (denom) {
            1000 -> Color.rgb(142, 68, 173)
            500 -> Color.rgb(225, 177, 44)
            100 -> Color.rgb(192, 57, 43)
            50 -> Color.rgb(46, 158, 91)
            20 -> Color.rgb(46, 111, 217)
            10 -> Color.rgb(34, 34, 34)
            else -> Color.rgb(74, 74, 74)
        }
        val bmp = Bitmap.createBitmap(CHIP_ATLAS_SIZE, CHIP_ATLAS_SIZE, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(base)
        val cream = Color.rgb(242, 232, 210)
        val cx = 128f
        val cy = 128f

        // 外圈底色（左上略亮）
        val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx - 28f, cy - 34f, 190f,
                intArrayOf(lighten(base, 0.16f), base, darken(base, 0.18f)),
                floatArrayOf(0f, 0.58f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        c.drawCircle(cx, cy, 126f, basePaint)

        // 8 块边沿条纹
        val stripePaint = paint(withAlpha(cream, 0.95f), Paint.Style.STROKE).apply {
            strokeWidth = 21f
            strokeCap = Paint.Cap.BUTT
        }
        val spotRect = RectF(cx - 103f, cy - 103f, cx + 103f, cy + 103f)
        for (i in 0 until 8) {
            c.drawArc(spotRect, i * 45f - 8.2f, 16.4f, false, stripePaint)
        }

        // 细环线
        c.drawCircle(cx, cy, 121f, paint(withAlpha(darken(base, 0.35f), 0.55f), Paint.Style.STROKE).apply { strokeWidth = 2.2f })
        c.drawCircle(cx, cy, 116f, paint(withAlpha(lighten(base, 0.55f), 0.38f), Paint.Style.STROKE).apply { strokeWidth = 1.4f })
        c.drawCircle(cx, cy, 80f, paint(withAlpha(darken(base, 0.4f), 0.65f), Paint.Style.STROKE).apply { strokeWidth = 3.5f })
        c.drawCircle(cx, cy, 86f, paint(withAlpha(lighten(base, 0.35f), 0.35f), Paint.Style.STROKE).apply { strokeWidth = 1.5f })

        // 内芯
        val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx - 20f, cy - 24f, 118f,
                intArrayOf(Color.rgb(255, 254, 247), Color.rgb(235, 225, 204), Color.rgb(214, 202, 176)),
                floatArrayOf(0f, 0.62f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        c.drawCircle(cx, cy, 75f, corePaint)
        c.drawCircle(cx, cy, 75f, paint(Color.argb(70, 40, 30, 20), Paint.Style.STROKE).apply { strokeWidth = 2f })
        c.drawCircle(cx, cy, 68f, paint(Color.argb(28, 255, 255, 255), Paint.Style.STROKE).apply { strokeWidth = 1.2f })

        // 面额数字
        val label = denom.toString()
        val textSize = when {
            denom >= 1000 -> 56f
            denom >= 100 -> 66f
            else -> 76f
        }
        val text = paint(Color.rgb(26, 26, 26)).apply {
            typeface = displayFont
            this.textSize = textSize
            textAlign = Paint.Align.CENTER
        }
        // 文字基线视觉居中
        val fm = text.fontMetrics
        val baseline = cy - (fm.ascent + fm.descent) / 2f
        c.drawText(label, cx, baseline, text)
        // 数字轻微高光/阴影
        c.drawText(label, cx, baseline + 1.5f, paint(Color.argb(44, 0, 0, 0)).apply {
            typeface = displayFont
            this.textSize = textSize
            textAlign = Paint.Align.CENTER
            style = Paint.Style.STROKE
            strokeWidth = 1.2f
        })

        // 侧面条纹区域 (0..512, 384..448)
        val sideTop = 384f
        val sideH = 64f
        val side = Paint(Paint.ANTI_ALIAS_FLAG)
        side.shader = LinearGradient(
            0f, sideTop, 0f, sideTop + sideH,
            intArrayOf(darken(base, 0.20f), lighten(base, 0.06f), darken(base, 0.24f)),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP,
        )
        c.drawRect(0f, sideTop, 512f, sideTop + sideH, side)
        val spotW = 18.5f
        val sideSpot = paint(withAlpha(cream, 0.95f))
        for (i in 0 until 8) {
            val centerX = (i + 0.5f) * 64f
            c.drawRect(centerX - spotW / 2f, sideTop + 1f, centerX + spotW / 2f, sideTop + sideH - 1f, sideSpot)
        }
        c.drawRect(0f, sideTop, 512f, sideTop + 2f, paint(Color.argb(60, 0, 0, 0)))
        c.drawRect(0f, sideTop + sideH - 2f, 512f, sideTop + sideH, paint(Color.argb(70, 0, 0, 0)))
        return bmp
    }

    // ------------------------------------------------------------------
    // 绿色绒面牌布
    // ------------------------------------------------------------------

    fun createFeltTexture(): Bitmap {
        // 贴图宽高比与竖椭圆桌面一致（FELT_RX / FELT_RZ），文字和花纹不会被拉变形
        val w = 640
        val h = 1024
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val cx = w * 0.5f
        val cy = h * 0.5f
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx, cy, h * 0.56f,
                intArrayOf(Color.rgb(16, 112, 76), Color.rgb(11, 84, 58), Color.rgb(7, 55, 39), Color.rgb(5, 38, 27)),
                floatArrayOf(0f, 0.48f, 0.82f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bg)

        // 大块柔和色差
        val rnd = Random(20261222)
        repeat(26) {
            val bx = rnd.nextFloat() * w
            val by = rnd.nextFloat() * h
            val r = 50f + rnd.nextFloat() * 130f
            val light = rnd.nextBoolean()
            val col = if (light) Color.argb(10, 190, 255, 215) else Color.argb(14, 0, 20, 12)
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(bx, by, r, col, Color.TRANSPARENT, Shader.TileMode.CLAMP)
            }
            c.drawCircle(bx, by, r, p)
        }
        // 细绒噪点
        repeat(12000) {
            val x = rnd.nextFloat() * w
            val y = rnd.nextFloat() * h
            val len = 1f + rnd.nextFloat() * 4f
            val angle = rnd.nextFloat() * PI.toFloat()
            val a = 6 + rnd.nextInt(18)
            val col = if (rnd.nextBoolean()) Color.argb(a, 200, 255, 225) else Color.argb(a, 0, 15, 10)
            c.drawLine(x, y, x + cos(angle) * len, y + sin(angle) * len, paint(col).apply { strokeWidth = 1f })
        }

        // 金色椭圆边线（竖椭圆桌沿）
        val gold = Color.rgb(235, 203, 131)
        val outer = RectF(18f, 22f, w - 18f, h - 22f)
        c.drawOval(outer, paint(withAlpha(gold, 0.42f), Paint.Style.STROKE).apply { strokeWidth = 3.5f })
        val inner = RectF(30f, 36f, w - 30f, h - 36f)
        c.drawOval(inner, paint(withAlpha(gold, 0.20f), Paint.Style.STROKE).apply { strokeWidth = 1.5f })
        val inner2 = RectF(40f, 48f, w - 40f, h - 48f)
        c.drawOval(inner2, paint(withAlpha(gold, 0.10f), Paint.Style.STROKE).apply { strokeWidth = 1.1f })

        // 远端文字与装饰
        drawSpacedText(c, "TEXAS HOLD'EM", cx, h * 0.115f, 34f, withAlpha(gold, 0.26f), spacing = 4f)
        drawSpacedText(c, "NO LIMIT", cx, h * 0.145f, 14f, withAlpha(gold, 0.20f), spacing = 4f)
        val deco = paint(withAlpha(gold, 0.20f), Paint.Style.STROKE).apply { strokeWidth = 1.3f }
        c.drawLine(cx - w * 0.31f, h * 0.085f, cx - w * 0.10f, h * 0.085f, deco)
        c.drawLine(cx + w * 0.10f, h * 0.085f, cx + w * 0.31f, h * 0.085f, deco)
        c.drawLine(cx - w * 0.25f, h * 0.130f, cx - w * 0.11f, h * 0.130f, deco)
        c.drawLine(cx + w * 0.11f, h * 0.130f, cx + w * 0.25f, h * 0.130f, deco)

        // 桌面中央淡淡的竖椭圆装饰
        c.drawOval(
            RectF(cx - w * 0.36f, cy - h * 0.22f, cx + w * 0.36f, cy + h * 0.22f),
            paint(withAlpha(gold, 0.07f), Paint.Style.STROKE).apply { strokeWidth = 2.6f },
        )
        c.drawOval(
            RectF(cx - w * 0.30f, cy - h * 0.185f, cx + w * 0.30f, cy + h * 0.185f),
            paint(withAlpha(gold, 0.055f), Paint.Style.STROKE).apply { strokeWidth = 1.5f },
        )

        // 四角小菱形
        val dia = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = withAlpha(gold, 0.18f) }
        for (sx in listOf(-1f, 1f)) {
            for (sy in listOf(-1f, 1f)) {
                val px = cx + sx * w * 0.29f
                val py = cy + sy * h * 0.32f
                val path = Path().apply {
                    moveTo(px, py - 7f); lineTo(px + 7f, py); lineTo(px, py + 7f); lineTo(px - 7f, py); close()
                }
                c.drawPath(path, dia)
            }
        }
        SuitArt.drawOnCanvas(c, SuitArt.SPADE, cx, h * 0.87f, 62f, paint(withAlpha(gold, 0.09f)))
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
        val w = 1024
        val h = 256
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val base = Color.rgb(35, 22, 15)
        c.drawColor(base)
        val rnd = Random(778899)
        // 皮革大块明暗
        repeat(40) {
            val cx = rnd.nextFloat() * w
            val cy = rnd.nextFloat() * h
            val r = 30f + rnd.nextFloat() * 120f
            val light = rnd.nextBoolean()
            val col = if (light) Color.argb(12, 255, 225, 190) else Color.argb(16, 0, 0, 0)
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(cx, cy, r, col, Color.TRANSPARENT, Shader.TileMode.CLAMP)
            }
            c.drawCircle(cx, cy, r, p)
        }
        // 皮纹颗粒
        repeat(9000) {
            val x = rnd.nextFloat() * w
            val y = rnd.nextFloat() * h
            val a = 4 + rnd.nextInt(13)
            val col = if (rnd.nextBoolean()) Color.argb(a, 235, 200, 165) else Color.argb(a, 0, 0, 0)
            c.drawCircle(x, y, 0.7f + rnd.nextFloat() * 1.4f, paint(col))
        }
        // 细褶皱纹
        repeat(70) {
            val x0 = rnd.nextFloat() * w
            val y0 = rnd.nextFloat() * h
            val len = 20f + rnd.nextFloat() * 90f
            val path = Path()
            path.moveTo(x0, y0)
            val steps = 5
            var px = x0
            var py = y0
            repeat(steps) {
                px += len / steps + (rnd.nextFloat() - 0.5f) * 12f
                py += (rnd.nextFloat() - 0.5f) * 14f
                path.lineTo(px, py)
            }
            c.drawPath(path, paint(Color.argb(14, 0, 0, 0), Paint.Style.STROKE).apply { strokeWidth = 1.6f })
        }
        // 两排缝线
        val stitch = paint(Color.argb(70, 205, 175, 130), Paint.Style.STROKE).apply {
            strokeWidth = 2.2f
            pathEffect = android.graphics.DashPathEffect(floatArrayOf(12f, 9f), 0f)
        }
        c.drawLine(0f, 32f, w.toFloat(), 32f, stitch)
        c.drawLine(0f, 216f, w.toFloat(), 216f, stitch)
        return bmp
    }

    fun createWoodTexture(): Bitmap {
        val w = 1024
        val h = 256
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, 0f, h.toFloat(),
                intArrayOf(Color.rgb(40, 22, 12), Color.rgb(25, 14, 8), Color.rgb(12, 7, 4)),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bg)
        val rnd = Random(424242)
        repeat(90) {
            val x = rnd.nextFloat() * w
            val width = 1f + rnd.nextFloat() * 5f
            val col = if (rnd.nextBoolean()) Color.argb(18, 150, 95, 52) else Color.argb(24, 0, 0, 0)
            val path = Path().apply {
                moveTo(x, 0f)
                var px = x
                for (i in 1..8) {
                    px += (rnd.nextFloat() - 0.5f) * 14f
                    lineTo(px, i * h / 8f)
                }
            }
            c.drawPath(path, paint(col, Paint.Style.STROKE).apply { strokeWidth = width })
        }
        // 顶部一线暖色倒角
        c.drawRect(0f, 0f, w.toFloat(), 5f, paint(Color.argb(35, 235, 185, 120)))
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
        val fill = paint(Color.argb(42, 0, 10, 6))
        c.drawRoundRect(RectF(8f, 8f, w - 8f, h - 8f), 22f, 22f, fill)
        c.drawRoundRect(
            RectF(9f, 9f, w - 9f, h - 9f),
            22f, 22f,
            paint(Color.argb(78, 235, 203, 131), Paint.Style.STROKE).apply { strokeWidth = 3f },
        )
        c.drawRoundRect(
            RectF(18f, 18f, w - 18f, h - 18f),
            16f, 16f,
            paint(Color.argb(34, 255, 255, 255), Paint.Style.STROKE).apply { strokeWidth = 1.5f },
        )
        return bmp
    }

    fun createCardGlowTexture(): Bitmap {
        val w = 256
        val h = 358
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val gold = Color.rgb(235, 203, 131)
        val outer = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(gold, 0.75f)
            style = Paint.Style.STROKE
            strokeWidth = 24f
            maskFilter = BlurMaskFilter(22f, BlurMaskFilter.Blur.NORMAL)
        }
        c.drawRoundRect(RectF(22f, 22f, w - 22f, h - 22f), 26f, 26f, outer)
        val inner = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(gold, 0.85f)
            style = Paint.Style.STROKE
            strokeWidth = 7f
            maskFilter = BlurMaskFilter(4f, BlurMaskFilter.Blur.NORMAL)
        }
        c.drawRoundRect(RectF(22f, 22f, w - 22f, h - 22f), 26f, 26f, inner)
        return bmp
    }
}
