package com.hfq.holdem.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.hfq.holdem.R

/** 牌面点数与筹码面额共用的衬线字体：打包的 Liberation Serif Bold（SIL OFL 1.1 许可），大写字母与数字等高。 */
val DisplaySerif = FontFamily(Font(R.font.display_serif, FontWeight.Bold))

object HoldemColors {
    val Gold = Color(0xFFEBCB83)
    val GoldDeep = Color(0xFFC9A44C)
    val Background = Color(0xFF06120D)
    val BackgroundSoft = Color(0xFF0A1E15)
    val Panel = Color(0xFF0C2119)
    val PanelLight = Color(0xFF153226)
    val Felt = Color(0xFF0E5639)
    val FeltDeep = Color(0xFF06301F)
    val Rail = Color(0xFF2B1C12)
    val RailLight = Color(0xFF4A3322)
    val TextPrimary = Color(0xFFF3EDDD)
    val TextSecondary = Color(0xFFA5B7AC)
    val Danger = Color(0xFFE07A72)
    val Heart = Color(0xFFC63642)
    val Ink = Color(0xFF06080B)
    val CardWhite = Color(0xFFFDFBF4)
    val AllIn = Color(0xFFE8A34A)
}

private val scheme = darkColorScheme(
    primary = HoldemColors.Gold,
    onPrimary = Color(0xFF2B1E06),
    secondary = HoldemColors.GoldDeep,
    onSecondary = Color(0xFF2B1E06),
    background = HoldemColors.Background,
    onBackground = HoldemColors.TextPrimary,
    surface = HoldemColors.Panel,
    onSurface = HoldemColors.TextPrimary,
    surfaceVariant = HoldemColors.PanelLight,
    onSurfaceVariant = HoldemColors.TextSecondary,
    error = HoldemColors.Danger,
    onError = Color(0xFF2B0806),
)

private val typography = Typography(
    titleLarge = TextStyle(
        fontFamily = FontFamily.Serif,
        fontWeight = FontWeight.Bold,
        fontSize = 30.sp,
        letterSpacing = 3.sp,
    ),
    titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 16.sp),
    bodyMedium = TextStyle(fontSize = 13.sp),
    labelLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 14.sp),
)

@Composable
fun HoldemTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, typography = typography, content = content)
}
