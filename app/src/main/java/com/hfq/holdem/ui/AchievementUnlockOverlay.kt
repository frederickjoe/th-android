package com.hfq.holdem.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hfq.holdem.R
import com.hfq.holdem.career.Achievement
import java.util.Random
import kotlin.math.pow

private data class AchievementConfettiPiece(
    val x: Float,
    val delay: Float,
    val speed: Float,
    val size: Float,
    val color: Color,
    val drift: Float,
    val spin: Float,
)

/**
 * 成就解锁提示：顶部金框卡片滑入，同时全屏撒一次彩带。
 * 不加点击/触摸处理，不阻挡牌桌和底部按钮的操作。
 */
@Composable
fun AchievementUnlockOverlay(
    toast: AchievementToastUi,
    modifier: Modifier = Modifier,
) {
    val achievement = Achievement.fromId(toast.id) ?: return
    val progress = remember { Animatable(0f) }
    LaunchedEffect(toast.token) {
        progress.snapTo(0f)
        progress.animateTo(1f, tween(4200, easing = LinearEasing))
    }
    val pieces = remember(toast.token) {
        val r = Random(20261226L + toast.token * 7919L)
        val colors = listOf(
            Color(0xFFEBCB83),
            Color(0xFFE74C3C),
            Color(0xFF2E9E5B),
            Color(0xFF2E6FD9),
            Color(0xFF8E44AD),
            Color.White,
        )
        List(48) {
            AchievementConfettiPiece(
                x = r.nextFloat(),
                delay = r.nextFloat() * 0.32f,
                speed = 0.75f + r.nextFloat() * 0.7f,
                size = 6f + r.nextFloat() * 8f,
                color = colors[r.nextInt(colors.size)],
                drift = (r.nextFloat() - 0.5f) * 0.34f,
                spin = 1f + r.nextFloat() * 2.4f,
            )
        }
    }
    val density = LocalDensity.current
    val t = progress.value
    val appear = (t / 0.07f).coerceIn(0f, 1f)
    val fadeOut = ((1f - t) / 0.12f).coerceIn(0f, 1f)
    val alpha = minOf(appear, fadeOut)
    val eased = 1f - (1f - appear).pow(3)
    val scale = 0.82f + 0.18f * eased

    Box(modifier.fillMaxSize()) {
        Canvas(Modifier.fillMaxSize()) {
            val localT = progress.value
            pieces.forEach { p ->
                val local = ((localT - p.delay) / 0.55f * p.speed).coerceIn(0f, 1.45f)
                if (local <= 0f) return@forEach
                val px = p.x * size.width + p.drift * size.width * local
                val py = -24f + local * (size.height * 0.72f)
                rotate(degrees = local * 360f * p.spin, pivot = Offset(px, py)) {
                    drawRect(
                        color = p.color.copy(alpha = (1f - (local - 1f).coerceIn(0f, 1f))),
                        topLeft = Offset(px - p.size / 2f, py - p.size / 4f),
                        size = Size(p.size, p.size / 2f),
                    )
                }
            }
        }
        Row(
            Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 58.dp)
                .widthIn(max = 340.dp)
                .fillMaxWidth()
                .graphicsLayer {
                    this.alpha = alpha
                    scaleX = scale
                    scaleY = scale
                    translationY = (1f - eased) * -16f * density.density
                }
                .clip(RoundedCornerShape(17.dp))
                .background(
                    Brush.horizontalGradient(
                        listOf(Color(0xF00D241B), Color(0xF0183425)),
                    ),
                )
                .border(
                    1.5.dp,
                    Brush.horizontalGradient(
                        listOf(Color(0xFFF4DFA8), HoldemColors.Gold, Color(0xFFB88C36)),
                    ),
                    RoundedCornerShape(17.dp),
                )
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(HoldemColors.Gold.copy(alpha = 0.18f))
                    .border(1.5.dp, HoldemColors.Gold.copy(alpha = 0.75f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Text(achievement.icon, fontSize = 22.sp)
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.achievement_unlocked),
                    color = HoldemColors.Gold.copy(alpha = 0.85f),
                    fontSize = 9.sp,
                    letterSpacing = 1.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(1.dp))
                Text(
                    text = stringResource(achievement.titleRes),
                    color = Color(0xFFFFF2CC),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(1.dp))
                Text(
                    text = stringResource(achievement.descRes),
                    color = HoldemColors.TextSecondary,
                    fontSize = 9.5.sp,
                    lineHeight = 12.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
