package com.hfq.holdem.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hfq.holdem.engine.CardUtil

@Composable
fun PlayingCard(
    card: Int,
    faceUp: Boolean,
    width: Dp = 38.dp,
    highlighted: Boolean = false,
    dimmed: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val height = width * 1.4f
    val shape = RoundedCornerShape(width * 0.13f)
    val brush = if (faceUp) {
        Brush.verticalGradient(listOf(Color(0xFFFFFFFF), Color(0xFFF0E9DD)))
    } else {
        Brush.verticalGradient(listOf(Color(0xFF1D5482), Color(0xFF0C2941)))
    }
    Box(
        modifier = modifier
            .size(width, height)
            .alpha(if (dimmed) 0.42f else 1f)
            .clip(shape)
            .background(brush)
            .border(
                width = if (highlighted) 2.dp else 0.7.dp,
                color = if (highlighted) HoldemColors.Gold else Color(0x33000000),
                shape = shape,
            ),
    ) {
        if (!faceUp) {
            CardBack(width)
        } else {
            CardFace(card, width)
        }
    }
}

@Composable
private fun CardFace(card: Int, width: Dp) {
    val ink = if (CardUtil.isRed(card)) HoldemColors.Heart else HoldemColors.Ink
    val rank = CardUtil.rankLabel(card)
    val suit = CardUtil.suitSymbol(card)
    val small = width.value < 30f
    if (small) {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = width * 0.03f),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.size(width * 0.05f))
            Text(
                text = rank,
                color = ink,
                fontFamily = DisplaySerif,
                fontSize = (width.value * 0.42f).sp,
                fontWeight = FontWeight.Bold,
                lineHeight = (width.value * 0.44f).sp,
                maxLines = 1,
                textAlign = TextAlign.Center,
            )
            Text(
                text = suit,
                color = ink,
                fontSize = (width.value * 0.48f).sp,
                lineHeight = (width.value * 0.50f).sp,
                maxLines = 1,
                textAlign = TextAlign.Center,
            )
        }
    } else {
        Box(Modifier.fillMaxSize().padding(horizontal = width * 0.09f, vertical = width * 0.05f)) {
            Column {
                Text(
                    text = rank,
                    color = ink,
                    fontFamily = DisplaySerif,
                    fontSize = (width.value * 0.36f).sp,
                    fontWeight = FontWeight.Bold,
                    lineHeight = (width.value * 0.38f).sp,
                )
                Text(
                    text = suit,
                    color = ink,
                    fontSize = (width.value * 0.30f).sp,
                    lineHeight = (width.value * 0.32f).sp,
                )
            }
            Text(
                text = suit,
                color = ink,
                fontSize = (width.value * 0.52f).sp,
                lineHeight = (width.value * 0.54f).sp,
                modifier = Modifier.align(Alignment.BottomEnd),
            )
        }
    }
}

@Composable
private fun CardBack(width: Dp) {
    Box(Modifier.fillMaxSize().padding(width * 0.09f)) {
        Box(
            Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(width * 0.08f))
                .border(0.8.dp, Color(0x66EBCB83), RoundedCornerShape(width * 0.08f)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "\u2660",
                color = Color(0x99EBCB83),
                fontSize = (width.value * 0.45f).sp,
                lineHeight = (width.value * 0.47f).sp,
            )
        }
    }
}

@Composable
fun EmptyCardSlot(width: Dp = 38.dp) {
    val height = width * 1.4f
    Box(
        Modifier
            .size(width, height)
            .clip(RoundedCornerShape(width * 0.13f))
            .background(Color(0x14000000))
            .border(1.dp, Color(0x22FFFFFF), RoundedCornerShape(width * 0.13f)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "\u2660",
            color = Color(0x12FFFFFF),
            fontSize = (width.value * 0.4f).sp,
        )
    }
}

/** Small circular chip with a gold ring. */
@Composable
fun ChipDot(amount: Int, modifier: Modifier = Modifier) {
    Box(
        modifier
            .clip(RoundedCornerShape(50))
            .background(Color(0xCC0A1A12))
            .border(1.dp, Color(0x55EBCB83), RoundedCornerShape(50))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            text = CardUtil.formatChips(amount),
            color = HoldemColors.Gold,
            fontSize = 9.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

@Composable
fun MiniBadge(text: String, background: Color, contentColor: Color) {
    Box(
        Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(background)
            .padding(horizontal = 5.dp, vertical = 1.dp),
    ) {
        Text(text, color = contentColor, fontSize = 8.sp, maxLines = 1)
    }
}
