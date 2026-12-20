package com.hfq.holdem.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.hfq.holdem.engine.Difficulty

/** 难度徽章配色：轻松绿、标准蓝、高手橙红。 */
fun difficultyBadgeColor(difficulty: Difficulty): Color = when (difficulty) {
    Difficulty.EASY -> Color(0xFF43B581)
    Difficulty.NORMAL -> Color(0xFF4E9FE8)
    Difficulty.HARD -> Color(0xFFE0664F)
}

/**
 * 机器人难度图形徽章：彩色圆底 + 1/2/3 个白色圆点表示轻松/标准/高手，纯图形不画文字。
 * 供牌桌头像与大厅自定义难度选择器共用，保证两处图形一致。
 */
@Composable
fun DifficultyBadge(
    difficulty: Difficulty,
    modifier: Modifier = Modifier,
    size: Dp = 13.dp,
) {
    val fill = difficultyBadgeColor(difficulty)
    val pips = when (difficulty) {
        Difficulty.EASY -> 1
        Difficulty.NORMAL -> 2
        Difficulty.HARD -> 3
    }
    val label = stringResource(difficulty.labelRes)
    Canvas(
        modifier
            .size(size)
            .clearAndSetSemantics { contentDescription = label },
    ) {
        val d = this.size.minDimension
        val center = Offset(this.size.width / 2f, this.size.height / 2f)
        drawCircle(color = Color(0xFF08130E), radius = d / 2f, center = center)
        drawCircle(
            color = fill,
            radius = d / 2f - 1.1.dp.toPx(),
            center = center,
        )
        val pipRadius = d * 0.075f
        val spacing = d * 0.205f
        for (i in 0 until pips) {
            val x = center.x + (i - (pips - 1) / 2f) * spacing
            drawCircle(
                color = Color.White.copy(alpha = 0.96f),
                radius = pipRadius,
                center = Offset(x, center.y),
            )
        }
    }
}
