package com.hfq.holdem.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.hfq.holdem.engine.Action
import com.hfq.holdem.engine.CardUtil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.delay

@Composable
fun TableScreen(
    ui: GameUi,
    onAction: (Action) -> Unit,
    onNextHand: () -> Unit,
    onContinueSpectating: () -> Unit,
    onLeave: () -> Unit,
    onRestart: () -> Unit,
    onRebuy: () -> Unit,
    onBotTalk: (Int) -> Unit,
    onSpeak: (String) -> Unit,
    onRewind: (Int) -> Unit,
    leaveHint: String = "当前牌局将结束，返回大厅后可以重新开始。",
) {
    var showLeaveConfirm by remember { mutableStateOf(false) }
    var showSpeechDialog by remember { mutableStateOf(false) }
    var showProfile by remember { mutableStateOf(false) }
    BackHandler { showLeaveConfirm = true }

    Box(
        Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF0B261B), HoldemColors.Background, Color(0xFF030B07)),
                ),
            ),
    ) {
        Column(Modifier.fillMaxSize()) {
            TopBar(
                ui = ui,
                onSpeakClick = { showSpeechDialog = true },
                onLeaveClick = { showLeaveConfirm = true },
            )
            Box(Modifier.weight(1f).fillMaxWidth()) {
                TableArea(
                    ui,
                    onBotTalk = onBotTalk,
                    onShowProfile = { showProfile = true },
                    onRewind = onRewind,
                    onTurnTimeout = { onAction(Action.Fold) },
                )
            }
            ActionPanel(
                ui,
                onAction,
                onNextHand,
                onContinueSpectating,
                onLeave,
                onRestart,
                onRebuy,
            )
        }
    }

    if (showSpeechDialog) {
        SpeechDialog(
            ui = ui,
            onDismiss = { showSpeechDialog = false },
            onSpeak = onSpeak,
        )
    }

    if (showProfile) {
        PlayerProfileDialog(
            ui = ui,
            onDismiss = { showProfile = false },
        )
    }

    if (showLeaveConfirm) {
        AlertDialog(
            onDismissRequest = { showLeaveConfirm = false },
            containerColor = HoldemColors.Panel,
            titleContentColor = HoldemColors.Gold,
            textContentColor = HoldemColors.TextPrimary,
            title = { Text("离开牌桌？") },
            text = { Text(leaveHint) },
            confirmButton = {
                TextButton(onClick = {
                    showLeaveConfirm = false
                    onLeave()
                }) { Text("离桌", color = HoldemColors.Danger) }
            },
            dismissButton = {
                TextButton(onClick = { showLeaveConfirm = false }) {
                    Text("继续游戏", color = HoldemColors.TextPrimary)
                }
            },
        )
    }
}

@Composable
private fun SpeechDialog(
    ui: GameUi,
    onDismiss: () -> Unit,
    onSpeak: (String) -> Unit,
) {
    var input by remember { mutableStateOf("") }
    val scrollState = rememberScrollState()
    // 联机时发言=聊天，任何时候可发；单机跟随垃圾话开关。
    val canSpeak = ui.trashTalkEnabled || ui.multiplayer
    val canSend = canSpeak && input.isNotBlank()
    // 输入框和发送按钮使用同一高度，避免视觉上参差。
    val fieldHeight = 44.dp

    LaunchedEffect(ui.speeches.size) {
        if (ui.speeches.isNotEmpty()) scrollState.animateScrollTo(scrollState.maxValue)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .widthIn(max = 420.dp)
                .fillMaxWidth(0.92f),
            shape = RoundedCornerShape(18.dp),
            color = HoldemColors.Panel,
        ) {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "牌桌发言",
                        color = HoldemColors.Gold,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    Box(
                        Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onDismiss),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier
                                .size(26.dp)
                                .clip(CircleShape)
                                .background(Color(0x1FFFFFFF))
                                .border(
                                    1.dp,
                                    HoldemColors.Gold.copy(alpha = 0.35f),
                                    CircleShape,
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = "关闭",
                                tint = HoldemColors.Gold.copy(alpha = 0.9f),
                                modifier = Modifier.size(15.dp),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                if (ui.speeches.isEmpty()) {
                    Text(
                        text = "还没有人说话，先来一句？",
                        color = HoldemColors.TextSecondary,
                        fontSize = 11.sp,
                    )
                } else {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = 180.dp)
                            .verticalScroll(scrollState),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ui.speeches.forEach { speech ->
                            Row(verticalAlignment = Alignment.Top) {
                                Box(
                                    Modifier
                                        .size(22.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (speech.isHuman) HoldemColors.Gold.copy(alpha = 0.22f)
                                            else HoldemColors.PanelLight,
                                        )
                                        .border(
                                            1.dp,
                                            if (speech.isHuman) HoldemColors.Gold.copy(alpha = 0.7f)
                                            else Color(0x22FFFFFF),
                                            CircleShape,
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(speech.avatar, fontSize = 11.sp)
                                }
                                Spacer(Modifier.width(7.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = speech.name,
                                        color = if (speech.isHuman) HoldemColors.Gold
                                        else HoldemColors.TextSecondary,
                                        fontSize = 9.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Text(
                                        text = speech.text,
                                        color = HoldemColors.TextPrimary,
                                        fontSize = 11.5.sp,
                                        lineHeight = 15.sp,
                                    )
                                }
                            }
                        }
                    }
                }

                ui.speechError?.let {
                    Text(
                        text = it,
                        color = HoldemColors.Danger,
                        fontSize = 10.sp,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }

                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .weight(1f)
                            .height(fieldHeight)
                            .clip(RoundedCornerShape(10.dp))
                            .background(HoldemColors.PanelLight)
                            .border(1.dp, Color(0x22FFFFFF), RoundedCornerShape(10.dp))
                            .padding(horizontal = 10.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        BasicTextField(
                            value = input,
                            onValueChange = { value ->
                                if (value.length <= 80 && !value.contains('\n')) input = value
                            },
                            singleLine = true,
                            textStyle = TextStyle(
                                color = HoldemColors.TextPrimary,
                                fontSize = 12.sp,
                            ),
                            cursorBrush = SolidColor(HoldemColors.Gold),
                            modifier = Modifier.fillMaxWidth(),
                            decorationBox = { innerTextField ->
                                Box(contentAlignment = Alignment.CenterStart) {
                                    if (input.isEmpty()) {
                                        Text(
                                            text = "说点什么…",
                                            color = HoldemColors.TextSecondary.copy(alpha = 0.6f),
                                            fontSize = 11.sp,
                                        )
                                    }
                                    innerTextField()
                                }
                            },
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Box(
                        Modifier
                            .height(fieldHeight)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (canSend) HoldemColors.Gold else HoldemColors.PanelLight)
                            .clickable(enabled = canSend) {
                                onSpeak(input)
                                input = ""
                            }
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "发送",
                            color = if (canSend) Color(0xFF231704)
                            else HoldemColors.TextSecondary.copy(alpha = 0.4f),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PlayerProfileDialog(
    ui: GameUi,
    onDismiss: () -> Unit,
) {
    val human = ui.players.firstOrNull { it.isHuman }
    val profile = ui.humanProfile

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .widthIn(max = 420.dp)
                .fillMaxWidth(0.92f),
            shape = RoundedCornerShape(18.dp),
            color = HoldemColors.Panel,
        ) {
            Column(
                Modifier
                    .heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 16.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "我的风格画像",
                        color = HoldemColors.Gold,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    Box(
                        Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onDismiss),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier
                                .size(26.dp)
                                .clip(CircleShape)
                                .background(Color(0x1FFFFFFF))
                                .border(
                                    1.dp,
                                    HoldemColors.Gold.copy(alpha = 0.35f),
                                    CircleShape,
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = "关闭",
                                tint = HoldemColors.Gold.copy(alpha = 0.9f),
                                modifier = Modifier.size(15.dp),
                            )
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(HoldemColors.Gold.copy(alpha = 0.22f))
                            .border(2.dp, HoldemColors.Gold.copy(alpha = 0.7f), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(human?.avatar ?: "🙂", fontSize = 24.sp)
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = human?.name ?: "你",
                            color = HoldemColors.Gold,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "第 ${ui.handNumber} 手 · 样本 ${profile?.hands ?: 0} 手",
                            color = HoldemColors.TextSecondary,
                            fontSize = 10.sp,
                        )
                    }
                    StyleBadge(profile?.style ?: "未知")
                }

                Spacer(Modifier.height(12.dp))
                Text(
                    text = profileSummary(profile),
                    color = HoldemColors.TextPrimary.copy(alpha = 0.9f),
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                )

                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ProfileMetricCard(
                        title = "入池率 VPIP",
                        value = if ((profile?.hands ?: 0) > 0) pct(profile!!.vpipRate) else "—",
                        detail = profile?.let { "${it.vpipHands}/${it.hands} 手入池" } ?: "暂无样本",
                        fraction = profile?.vpipRate ?: 0f,
                        modifier = Modifier.weight(1f),
                    )
                    ProfileMetricCard(
                        title = "翻前加注 PFR",
                        value = if ((profile?.hands ?: 0) > 0) pct(profile!!.pfrRate) else "—",
                        detail = profile?.let { "${it.pfrHands}/${it.hands} 手加注" } ?: "暂无样本",
                        fraction = profile?.pfrRate ?: 0f,
                        modifier = Modifier.weight(1f),
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ProfileMetricCard(
                        title = "面对下注弃牌",
                        value = if ((profile?.betsFaced ?: 0) > 0) pct(profile!!.foldToBetRate) else "—",
                        detail = profile?.let { "${it.foldsToBet}/${it.betsFaced} 次弃牌" } ?: "暂无样本",
                        fraction = profile?.foldToBetRate ?: 0f,
                        modifier = Modifier.weight(1f),
                    )
                    ProfileMetricCard(
                        title = "激进度",
                        value = if ((profile?.aggressionSample ?: 0) > 0) pct(profile!!.aggressionRate) else "—",
                        detail = profile?.let { "主动 ${it.aggressiveActions} / 被动 ${it.passiveActions}" }
                            ?: "暂无样本",
                        fraction = profile?.aggressionRate ?: 0f,
                        modifier = Modifier.weight(1f),
                    )
                }

                if (profile != null && profile.betsFaced > 0) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "面对下注明细：弃牌 ${profile.foldsToBet} · 跟注 ${profile.callsVsBet}" +
                            " · 加注 ${profile.raisesVsBet}",
                        color = HoldemColors.TextSecondary,
                        fontSize = 10.sp,
                    )
                }

                if (profile == null || profile.hands < 8) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "样本不足 8 手，风格标签暂不可靠；继续对局会越来越准。",
                        color = HoldemColors.TextSecondary.copy(alpha = 0.85f),
                        fontSize = 9.5.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun StyleBadge(style: String) {
    Box(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(HoldemColors.Gold.copy(alpha = 0.18f))
            .border(1.dp, HoldemColors.Gold.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = style,
            color = HoldemColors.Gold,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

@Composable
private fun ProfileMetricCard(
    title: String,
    value: String,
    detail: String,
    fraction: Float,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .background(HoldemColors.PanelLight.copy(alpha = 0.6f))
            .padding(horizontal = 10.dp, vertical = 9.dp),
    ) {
        Text(
            text = title,
            color = HoldemColors.TextSecondary,
            fontSize = 9.5.sp,
            maxLines = 1,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = value,
            color = HoldemColors.Gold,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
        Spacer(Modifier.height(5.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(5.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(Color(0x1FFFFFFF)),
        ) {
            val safe = fraction.coerceIn(0f, 1f)
            if (safe > 0f) {
                Box(
                    Modifier
                        .fillMaxWidth(safe)
                        .height(5.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(HoldemColors.Gold.copy(alpha = 0.85f)),
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = detail,
            color = HoldemColors.TextSecondary.copy(alpha = 0.85f),
            fontSize = 9.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun pct(rate: Float): String = "${(rate * 100).roundToInt()}%"

private fun profileSummary(profile: PlayerProfileUi?): String {
    if (profile == null || profile.hands == 0) {
        return "还没有可统计的行动，先打几手再看。"
    }
    if (profile.hands < 8) {
        return "样本还少（${profile.hands}/8 手），画像会随着对局继续校准。"
    }
    return when (profile.style) {
        "疯子" -> "你入池很宽、下注凶狠，几乎什么牌都敢打，底池容易被你做大。"
        "跟注站" -> "你入池偏多但很少主动加注，更愿意跟注看牌；对手诈唬你通常不划算。"
        "松凶" -> "你入池偏松，又喜欢主动施压，牌桌节奏容易被你带快。"
        "岩石" -> "你只玩很少的牌，一旦出手通常牌力很强，对手会倾向于尊重你的下注。"
        "紧凶" -> "你入池偏紧，但进池后爱加注，整体是很有压迫感的打法。"
        "紧弱" -> "你入池偏紧，但进池后不够主动，面对下注也容易退让；对手会更多地向你施压。"
        "弃牌多" -> "你面对下注容易弃牌，对手可能会用更多诈唬来针对你。"
        else -> "你各项频率比较均衡，暂时没有特别明显的漏洞。"
    }
}

@Composable
private fun TopBar(ui: GameUi, onSpeakClick: () -> Unit, onLeaveClick: () -> Unit) {
    Column {
        Row(
            Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .height(42.dp)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("\u2660", color = HoldemColors.Gold, fontSize = 16.sp)
            Spacer(Modifier.width(6.dp))
            Text(
                "德州扑克",
                color = HoldemColors.TextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.sp,
            )
            Spacer(Modifier.weight(1f))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = buildAnnotatedString {
                        withStyle(SpanStyle(color = HoldemColors.TextSecondary)) {
                            append("第 ${ui.handNumber} 手 · ${ui.players.size} 人桌")
                        }
                        append("\n")
                        withStyle(SpanStyle(color = HoldemColors.Gold.copy(alpha = 0.8f))) {
                            append(
                                "盲注 ${ui.config.smallBlind}/${ui.config.bigBlind}" +
                                    " · 难度 ${ui.config.difficulty.label}",
                            )
                        }
                    },
                    fontSize = 10.sp,
                    lineHeight = 13.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.End,
                    style = TextStyle(
                        platformStyle = PlatformTextStyle(includeFontPadding = false),
                    ),
                )
            }
            Spacer(Modifier.width(8.dp))
            if (ui.trashTalkEnabled || ui.multiplayer) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .border(
                            1.dp,
                            HoldemColors.Gold.copy(alpha = 0.65f),
                            RoundedCornerShape(8.dp),
                        )
                        // 发言=聊天，任何时候都可以点击发言。
                        .clickable(onClick = onSpeakClick)
                        .padding(horizontal = 9.dp, vertical = 5.dp),
                ) {
                    Text(
                        "发言",
                        color = HoldemColors.Gold,
                        fontSize = 11.sp,
                    )
                }
                Spacer(Modifier.width(6.dp))
            }
            Box(
                Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(8.dp))
                    .clickable(onClick = onLeaveClick)
                    .padding(horizontal = 9.dp, vertical = 5.dp),
            ) {
                Text("离桌", color = HoldemColors.TextSecondary, fontSize = 11.sp)
            }
        }
    }
}

/** 面额到颜色：5灰 / 10黑 / 20蓝 / 50绿 / 100红 / 500黄。 */
private fun chipColor(value: Int): Color = when (value) {
    500 -> Color(0xFFE1B12C)
    100 -> Color(0xFFC0392B)
    50 -> Color(0xFF2E9E5B)
    20 -> Color(0xFF2E6FD9)
    10 -> Color(0xFF222222)
    else -> Color(0xFF4A4A4A)
}

/** 筹码配色：按比例向白色混合（提亮），侧面和飞行动画的条纹共用。 */
private fun lightenChip(base: Color, fraction: Float): Color = Color(
    red = base.red + (1f - base.red) * fraction,
    green = base.green + (1f - base.green) * fraction,
    blue = base.blue + (1f - base.blue) * fraction,
)

/** 筹码边缘条纹的统一比例：8 块色斑，每块 0.30 弧度，沿圆周均分。 */
private const val CHIP_SPOT_COUNT = 8
private const val CHIP_SPOT_ANGLE_RAD = 0.30f

/** 动画最多示意 4 枚，按大面额优先。 */
private fun chipVisualsFor(chips: Map<Int, Int>): List<Pair<Int, Color>> {
    val visuals = mutableListOf<Pair<Int, Color>>()
    chips.entries.sortedByDescending { it.key }.forEach { (value, count) ->
        repeat(count.coerceAtMost(4 - visuals.size)) {
            visuals += value to chipColor(value)
        }
    }
    return visuals.ifEmpty { listOf(10 to chipColor(10)) }
}

/** 底池里的全部筹码：赢钱动画要跟底池一一对应，不能只取几枚示意。 */
private fun chipVisualsAll(chips: Map<Int, Int>): List<Pair<Int, Color>> {
    val visuals = mutableListOf<Pair<Int, Color>>()
    chips.entries.sortedByDescending { it.key }.forEach { (value, count) ->
        repeat(count) { visuals += value to chipColor(value) }
    }
    return visuals.ifEmpty { listOf(10 to chipColor(10)) }
}

@Composable
private fun ChipFlightLayer(
    flights: List<ChipFlight>,
    seatCenter: (Int) -> Offset,
    potCenter: Offset,
) {
    flights.forEach { flight ->
        val isWin = flight.fromSeat < 0
        val from = if (isWin) potCenter else seatCenter(flight.fromSeat)
        val to = if (flight.toSeat < 0) potCenter else seatCenter(flight.toSeat)
        val visuals = if (isWin) chipVisualsAll(flight.chips) else chipVisualsFor(flight.chips)
        val flySize = when {
            !isWin -> 24.dp
            visuals.size > 60 -> 17.dp
            visuals.size > 30 -> 20.dp
            visuals.size > 14 -> 24.dp
            else -> 28.dp
        }
        visuals.forEachIndexed { index, visual ->
            val (value, color) = visual
            key("${flight.id}-$index") {
                FlyingChip(
                    from = from,
                    to = to,
                    value = value,
                    color = color,
                    // 筹码多时依次起飞，形成一条连续的钱流；枚数很多时自动压缩间隔。
                    delayMillis = if (isWin) {
                        index * ChipFlightTiming.winStaggerMs(visuals.size)
                    } else {
                        index * ChipFlightTiming.BET_STAGGER_MS
                    },
                    index = index,
                    chipCount = visuals.size,
                    highlight = isWin,
                    chipSize = flySize,
                )
            }
        }
    }
}

@Composable
private fun FlyingChip(
    from: Offset,
    to: Offset,
    value: Int,
    color: Color,
    delayMillis: Int,
    index: Int,
    chipCount: Int = 1,
    highlight: Boolean = false,
    chipSize: Dp = if (highlight) 28.dp else 24.dp,
) {
    var started by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { started = true }
    val progress by animateFloatAsState(
        targetValue = if (started) 1f else 0f,
        animationSpec = tween(
            // 赢钱 = 展示段 + 飞行段，总时长明显放慢。
            durationMillis = if (highlight) ChipFlightTiming.WIN_TOTAL_MS else ChipFlightTiming.BET_FLY_MS,
            // 赢钱筹码要等底池筹码堆先收掉再起飞。
            delayMillis = delayMillis + if (highlight) ChipFlightTiming.WIN_LEAD_MS else 0,
        ),
        label = "chipFly",
    )
    // 展示段在总进度里的分界点（按时间占比）。
    val showEnd = if (highlight) {
        ChipFlightTiming.WIN_SHOW_MS.toFloat() / ChipFlightTiming.WIN_TOTAL_MS
    } else {
        1f
    }
    val density = LocalDensity.current
    val sizePx = with(density) { chipSize.toPx() }
    // 每枚筹码的起飞点略微错开，避免整把筹码重叠成一个点。
    val jitterX = with(density) { (((index * 37) % 11) - 5).dp.toPx() }
    val jitterY = with(density) { (((index * 53) % 9) - 4).dp.toPx() }
    val startX = from.x + jitterX
    val startY = from.y + jitterY
    // 赢钱筹码的落点在头像周围撒开一点，避免几十枚全叠在同一点互相挡住。
    val arriveJitter = if (highlight) 1.6f else 0.5f
    val endX = to.x + jitterX * arriveJitter
    val endY = to.y + jitterY * arriveJitter
    // 弧顶逐枚错开形成扇形钱流；封顶避免筹码多时弧线飞出桌面上边。
    val arcDp = ((if (highlight) 30f else 20f) + index * 4f)
        .coerceAtMost(if (highlight) 84f else 64f)
    val arcPx = with(density) { arcDp.dp.toPx() }
    // 赢钱展示段：向日葵螺旋散开（r = base + c·√i，θ = i·黄金角）。
    // 间距均匀、外圈半径随枚数自动增长，底池再大每枚也能单独露脸，
    // 不会埋在前排筹码后面；y 方向压扁贴合椭圆桌面。展示结束停在原地等飞入赢家。
    val scatterX: Float
    val scatterY: Float
    if (highlight) {
        val basePx = with(density) { 14.dp.toPx() }
        val maxPx = with(density) { 56.dp.toPx() }
        val stepPx = with(density) { 9.dp.toPx() }
        val c = if (chipCount <= 1) 0f
        else minOf(stepPx, (maxPx - basePx) / sqrt((chipCount - 1).toFloat()))
        val angle = Math.toRadians(index * 137.508 + 30.0)
        val dist = basePx + c * sqrt(index.toFloat())
        scatterX = cos(angle).toFloat() * dist
        scatterY = sin(angle).toFloat() * dist * 0.78f
    } else {
        scatterX = 0f
        scatterY = 0f
    }
    Box(
        Modifier
            // 进度只在 layer 阶段读取：动画期间只重绘这一层，不逐帧重组整个筹码。
            .graphicsLayer {
                val p = progress
                alpha = when {
                    p < 0.08f -> p / 0.08f
                    p > 0.92f -> (1f - p) / 0.08f
                    else -> 1f
                }.coerceIn(0f, 1f)
                if (!highlight) {
                    // 下注：直线 + 弧顶，原有路径。
                    val x = startX + (endX - startX) * p
                    val y = startY + (endY - startY) * p - sin(p * Math.PI).toFloat() * arcPx
                    translationX = x - sizePx / 2f
                    translationY = y - sizePx / 2f
                } else if (p <= showEnd) {
                    // 展示段：慢速散开 + 微放大，在底池四周亮个相。
                    val t = (p / showEnd).coerceIn(0f, 1f)
                    val ease = 1f - (1f - t) * (1f - t) * (1f - t)
                    translationX = (startX + scatterX * ease) - sizePx / 2f
                    translationY = (startY + scatterY * ease) - sizePx / 2f
                    val s = 1f + 0.14f * ease
                    scaleX = s
                    scaleY = s
                } else {
                    // 飞行段：从散开位置沿弧线汇入赢家，缩放收回。
                    val t = ((p - showEnd) / (1f - showEnd)).coerceIn(0f, 1f)
                    val ease = if (t < 0.5f) 2f * t * t else 1f - (2f - 2f * t) * (2f - 2f * t) / 2f
                    val holdX = startX + scatterX
                    val holdY = startY + scatterY
                    val x = holdX + (endX - holdX) * ease
                    val y = holdY + (endY - holdY) * ease - sin(ease * Math.PI).toFloat() * arcPx
                    translationX = x - sizePx / 2f
                    translationY = y - sizePx / 2f
                    val s = 1.14f - 0.14f * ease
                    scaleX = s
                    scaleY = s
                }
            }
            .size(chipSize),
        contentAlignment = Alignment.Center,
    ) {
        // 正面：底色 + 边缘条纹 + 白芯 + 滚边；条纹比例与侧视筹码一致。
        val spotColor = lightenChip(color, 0.55f)
        val spotPhase = remember {
            java.util.Random((value * 131 + index * 37).toLong()).nextFloat() *
                (360f / CHIP_SPOT_COUNT)
        }
        Canvas(Modifier.matchParentSize()) {
            val d = size.width
            val r = d / 2f
            val center = Offset(r, r)
            drawCircle(color = color, radius = r, center = center)
            // 条纹带就是底色环：白芯占 0.68d，环带宽 = (1 - 0.68)d / 2。
            val band = d * (1f - 0.68f) / 2f
            val sweep = Math.toDegrees(CHIP_SPOT_ANGLE_RAD.toDouble()).toFloat()
            val step = 360f / CHIP_SPOT_COUNT
            for (i in 0 until CHIP_SPOT_COUNT) {
                drawArc(
                    // 透明度取侧面公式里最亮一档（0.30 + 0.42）。
                    color = spotColor.copy(alpha = 0.72f),
                    startAngle = spotPhase + i * step,
                    sweepAngle = sweep,
                    useCenter = false,
                    topLeft = Offset(band / 2f, band / 2f),
                    size = Size(d - band, d - band),
                    style = Stroke(width = band),
                )
            }
            drawCircle(color = Color.White, radius = d * 0.34f, center = center)
            // 滚边最后画，压在条纹外缘上，与侧视的画法一致；赢钱筹码不加金边。
            drawCircle(
                color = Color(0x66FFFFFF),
                radius = r - 0.5.dp.toPx(),
                style = Stroke(width = 1.dp.toPx()),
            )
        }
        Text(
            text = value.toString(),
            color = Color(0xFF1A1A1A),
            maxLines = 1,
            softWrap = false,
            style = TextStyle(
                // 筹码面额用衬线数字，更像真实筹码上的雕版数字；其他数字不受影响。
                fontFamily = DisplaySerif,
                fontSize = (chipSize.value * 0.36f).sp,
                fontWeight = FontWeight.Bold,
                platformStyle = PlatformTextStyle(includeFontPadding = false),
            ),
        )
    }
}

@Composable
private fun TableArea(
    ui: GameUi,
    onBotTalk: (Int) -> Unit,
    onShowProfile: () -> Unit,
    onRewind: (Int) -> Unit,
    onTurnTimeout: () -> Unit,
) {
    var trayExpanded by remember { mutableStateOf(false) }
    var logExpanded by remember { mutableStateOf(false) }
    var showTimeMachine by remember { mutableStateOf(false) }
    var timeMachinePoints by remember { mutableStateOf<List<TimeMachinePointUi>>(emptyList()) }
    var bubbleHeightPx by remember(ui.bubbleSpeech?.seat, ui.bubbleSpeech?.text) {
        mutableIntStateOf(0)
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val w = maxWidth
        val h = maxHeight
        val cx = w * 0.5f
        val cy = h * 0.445f
        val rx = w * 0.385f
        val ry = h * 0.335f
        val winnerCards = ui.players.filter { it.winAmount > 0 }.flatMap { it.bestFive }.toSet()

        Canvas(Modifier.fillMaxSize()) {
            val ovalW = size.width * 0.97f
            val ovalH = size.height * 0.95f
            val left = (size.width - ovalW) / 2f
            val top = (size.height - ovalH) / 2f
            val railStroke = 9.dp.toPx()
            val inset = 8.dp.toPx()

            drawOval(
                color = HoldemColors.Rail,
                topLeft = Offset(left, top),
                size = Size(ovalW, ovalH),
            )
            drawOval(
                color = HoldemColors.RailLight.copy(alpha = 0.55f),
                topLeft = Offset(left + 2.dp.toPx(), top + 2.dp.toPx()),
                size = Size(ovalW - 4.dp.toPx(), ovalH - 4.dp.toPx()),
                style = Stroke(width = 1.5.dp.toPx()),
            )
            drawOval(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0xFF126B49), HoldemColors.Felt, HoldemColors.FeltDeep),
                    center = Offset(size.width / 2f, size.height / 2f),
                    radius = ovalW * 0.62f,
                ),
                topLeft = Offset(left + inset, top + inset),
                size = Size(ovalW - inset * 2, ovalH - inset * 2),
            )
            drawOval(
                color = Color(0x33EBCB83),
                topLeft = Offset(left + inset, top + inset),
                size = Size(ovalW - inset * 2, ovalH - inset * 2),
                style = Stroke(width = 1.dp.toPx()),
            )
            drawOval(
                color = Color(0x1A000000),
                topLeft = Offset(left + railStroke + inset, top + railStroke + inset),
                size = Size(
                    ovalW - (railStroke + inset) * 2,
                    ovalH - (railStroke + inset) * 2,
                ),
                style = Stroke(width = 24.dp.toPx()),
            )
        }

        val seatCount = ui.players.size.coerceAtLeast(1)
        // 所有座位整体下移一点，让牌桌视觉重心更居中。
        val seatShift = 16.dp
        ui.players.forEach { player ->
            val angle = Math.PI / 2 + player.seat * (2 * Math.PI / seatCount)
            val px = cx + rx * cos(angle).toFloat()
            val py = cy + ry * sin(angle).toFloat()
            val seatW = if (player.isHuman) 100.dp else 88.dp
            val seatH = if (player.isHuman) 86.dp else 80.dp
            // 真人座位稍微下移，避免整体看起来偏高。
            val seatDrop = if (player.isHuman) 40.dp else 0.dp
            // 最上方的座位再下移一点，和左上角吐槽框拉开距离。
            val topNudge = if (sin(angle) < -0.8) 12.dp else 0.dp
            SeatView(
                player = player,
                handNumber = ui.handNumber,
                showdown = ui.showdown,
                highlightCards = winnerCards,
                avatarOnRight = cos(angle) > 0.05,
                canTalk = ui.trashTalkEnabled && (ui.isHumanTurn || ui.handOver),
                isSpeaking = ui.speechBusySeat == player.seat,
                onTalk = { onBotTalk(player.seat) },
                onShowProfile = onShowProfile,
                // 胜率只挂在自己座位的头顶；ui.winRate 非空时一定轮到自己行动。
                winRate = if (player.isHuman) ui.winRate else null,
                modifier = Modifier.offset(
                    x = px - seatW / 2,
                    y = py - seatH / 2 + seatShift + seatDrop + topNudge,
                ),
            )
        }

        CenterContent(
            ui = ui,
            highlightCards = winnerCards,
            modifier = Modifier
                .align(Alignment.Center)
                .offset(y = cy - h * 0.5f - 4.dp),
        )

        SpeechTray(
            ui = ui,
            expanded = trayExpanded,
            onToggle = { trayExpanded = !trayExpanded },
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = 8.dp, top = 0.dp),
        )

        ActionLogPanel(
            lines = ui.log,
            handNumber = ui.handNumber,
            expanded = logExpanded,
            onToggle = { logExpanded = !logExpanded },
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 8.dp, bottom = 6.dp),
        )

        // 联机行动倒计时：轮到自己时出现在右下角（联机无时光机，此处空闲），超时自动弃牌。
        TurnCountdownRing(
            ui = ui,
            onTimeout = onTurnTimeout,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 10.dp, bottom = 10.dp),
        )

        if (ui.timeMachineEnabled) {
            TimeMachineButton(
                pointCount = ui.timeMachinePoints.size,
                onClick = {
                    // 打开时冻结列表，避免机器人在背后行动时列表插入新行导致误点。
                    timeMachinePoints = ui.timeMachinePoints
                    showTimeMachine = true
                },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 8.dp, bottom = 6.dp),
            )
        }

        ui.bubbleSpeech?.let { speech ->
            val player = ui.players.firstOrNull { it.seat == speech.seat }
            if (player != null) {
                val angle = Math.PI / 2 + player.seat * (2 * Math.PI / seatCount)
                val px = cx + rx * cos(angle).toFloat()
                val py = cy + ry * sin(angle).toFloat()
                val seatH = if (player.isHuman) 86.dp else 80.dp
                val seatW = if (player.isHuman) 100.dp else 88.dp
                val avatarSize = if (player.isHuman) 32.dp else 27.dp
                val cardWidth = if (player.isHuman) 26.dp else 22.dp
                val cardHeight = cardWidth * 1.4f
                val cardsWidth = cardWidth * 2 + 2.dp
                val rowSpacing = if (player.isHuman) 4.dp else 3.dp
                val rowWidth = avatarSize + rowSpacing + cardsWidth
                val rowLeft = (seatW - rowWidth) * 0.5f
                val rowHeight = maxOf(avatarSize, cardHeight)
                val seatLeft = px - seatW / 2
                val avatarOnRight = cos(angle) > 0.05
                val avatarCenterX = if (avatarOnRight) {
                    seatLeft + rowLeft + cardsWidth + rowSpacing + avatarSize * 0.5f
                } else {
                    seatLeft + rowLeft + avatarSize * 0.5f
                }
                val seatDrop = if (player.isHuman) 40.dp else 0.dp
                val topNudge = if (sin(angle) < -0.8) 12.dp else 0.dp
                val seatTop = py - seatH / 2 + seatShift + seatDrop + topNudge
                val avatarTop = seatTop + 2.dp + (rowHeight - avatarSize) * 0.5f
                val avatarBottom = avatarTop + avatarSize
                val bubbleW = 176.dp
                val fallbackBubbleH = 76.dp
                val bubbleH = if (bubbleHeightPx > 0) {
                    with(LocalDensity.current) { bubbleHeightPx.toDp() }
                } else {
                    fallbackBubbleH
                }
                val placeAbove = sin(angle) >= 0.0
                val rawX = px - bubbleW / 2
                val maxX = (w - bubbleW - 4.dp).coerceAtLeast(4.dp)
                val rawY = if (placeAbove) {
                    // 气泡在头像上方：尖角贴住头像顶边。
                    avatarTop - bubbleH - 5.dp
                } else {
                    // 气泡在头像下方：盖住名字/筹码，尖角贴住头像底边。
                    avatarBottom + 5.dp
                }
                val maxY = (h - bubbleH - 4.dp).coerceAtLeast(4.dp)
                val bubbleLeft = rawX.coerceIn(4.dp, maxX)
                // 气泡的尖角必须水平对齐到头像中心，而不是永远在气泡正中。
                val tailCenter = (avatarCenterX - bubbleLeft)
                    .coerceIn(14.dp, bubbleW - 14.dp)
                SpeechBubble(
                    speech = speech,
                    above = placeAbove,
                    tailOffset = tailCenter - 5.dp,
                    modifier = Modifier
                        .offset(
                            x = bubbleLeft,
                            y = rawY.coerceIn(4.dp, maxY),
                        )
                        .onSizeChanged { bubbleHeightPx = it.height },
                )
            }
        }

        // 筹码飞行动画放在最上层，避免被座位和中央底池遮住。
        val density = LocalDensity.current
        val cxPx = with(density) { cx.toPx() }
        val cyPx = with(density) { cy.toPx() }
        val rxPx = with(density) { rx.toPx() }
        val ryPx = with(density) { ry.toPx() }
        val shiftPx = with(density) { 16.dp.toPx() }
        val humanDropPx = with(density) { 40.dp.toPx() }
        val topNudgePx = with(density) { 12.dp.toPx() }
        val flightSeatCount = ui.players.size.coerceAtLeast(1)
        ChipFlightLayer(
            flights = ui.chipFlights,
            seatCenter = { seat ->
                val angle = Math.PI / 2 + seat * (2 * Math.PI / flightSeatCount)
                Offset(
                    x = cxPx + rxPx * cos(angle).toFloat(),
                    y = cyPx + ryPx * sin(angle).toFloat() + shiftPx +
                        (if (seat == 0) humanDropPx else 0f) +
                        (if (sin(angle) < -0.8) topNudgePx else 0f),
                )
            },
            potCenter = Offset(cxPx, cyPx - with(density) { 34.dp.toPx() }),
        )
    }

    if (showTimeMachine) {
        TimeMachineDialog(
            points = timeMachinePoints,
            onDismiss = { showTimeMachine = false },
            onRewind = { id ->
                showTimeMachine = false
                onRewind(id)
            },
        )
    }
}

@Composable
private fun TimeMachineButton(
    pointCount: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val enabled = pointCount > 0
    val accent = if (enabled) HoldemColors.Gold else HoldemColors.TextSecondary
    Row(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xCC0B1F16))
            .border(1.dp, Color(0x44EBCB83), RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("\u23F3", fontSize = 10.sp, color = accent)
        Spacer(Modifier.width(4.dp))
        Text(
            text = "时光机",
            color = accent,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
        )
        if (pointCount > 0) {
            Spacer(Modifier.width(4.dp))
            Text(
                text = "$pointCount",
                color = HoldemColors.Gold.copy(alpha = 0.65f),
                fontSize = 8.5.sp,
            )
        }
    }
}

@Composable
private fun TimeMachineDialog(
    points: List<TimeMachinePointUi>,
    onDismiss: () -> Unit,
    onRewind: (Int) -> Unit,
) {
    var selected by remember { mutableStateOf<Int?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = HoldemColors.Panel,
        titleContentColor = HoldemColors.Gold,
        textContentColor = HoldemColors.TextPrimary,
        title = { Text("时光机器") },
        text = {
            Column {
                Text(
                    text = "回到之前轮到你行动的时刻。回退后当前这一手和之后每一手的发牌都与原来一致。",
                    color = HoldemColors.TextSecondary,
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                )
                Spacer(Modifier.height(10.dp))
                if (points.isEmpty()) {
                    Text(
                        text = "还没有可回退的时刻。轮到你行动时会自动记录。",
                        color = HoldemColors.TextSecondary,
                        fontSize = 10.5.sp,
                    )
                } else {
                    LazyColumn(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(points.asReversed(), key = { it.id }) { point ->
                            val isSelected = selected == point.id
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(
                                        if (isSelected) HoldemColors.Gold.copy(alpha = 0.18f)
                                        else HoldemColors.PanelLight.copy(alpha = 0.7f),
                                    )
                                    .border(
                                        1.dp,
                                        if (isSelected) HoldemColors.Gold else Color(0x18FFFFFF),
                                        RoundedCornerShape(9.dp),
                                    )
                                    .clickable { selected = point.id }
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = "第 ${point.handNumber} 手 · ${point.streetLabel}",
                                        color = if (isSelected) HoldemColors.Gold else HoldemColors.TextPrimary,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Spacer(Modifier.weight(1f))
                                    Text(
                                        text = "你的筹码 ${CardUtil.formatChips(point.humanChips)}",
                                        color = HoldemColors.TextSecondary,
                                        fontSize = 9.5.sp,
                                    )
                                }
                                Spacer(Modifier.height(3.dp))
                                Text(
                                    text = if (point.callAmount > 0) {
                                        "底池 ${CardUtil.formatChips(point.pot)} · 跟注 ${CardUtil.formatChips(point.callAmount)}"
                                    } else {
                                        "底池 ${CardUtil.formatChips(point.pot)}"
                                    },
                                    color = HoldemColors.TextSecondary,
                                    fontSize = 9.5.sp,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = selected != null,
                onClick = { selected?.let(onRewind) },
            ) {
                Text(
                    text = "回到此刻",
                    color = if (selected != null) HoldemColors.Gold else HoldemColors.TextSecondary,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = HoldemColors.TextSecondary)
            }
        },
    )
}

@Composable
private fun ActionLogPanel(
    lines: List<String>,
    handNumber: Int,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    LaunchedEffect(expanded, lines.size) {
        if (expanded && lines.isNotEmpty()) {
            withFrameNanos { }
            listState.scrollToItem(lines.lastIndex)
        }
    }

    Column(
        modifier
            .then(if (expanded) Modifier.width(254.dp) else Modifier)
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xCC0B1F16))
            .border(1.dp, Color(0x44EBCB83), RoundedCornerShape(12.dp)),
    ) {
        Row(
            Modifier
                .then(if (expanded) Modifier.fillMaxWidth() else Modifier)
                .clickable(onClick = onToggle)
                .padding(horizontal = 9.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("\uD83D\uDCDC", fontSize = 10.sp)
            Spacer(Modifier.width(4.dp))
            Text(
                text = "日志",
                color = HoldemColors.Gold,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
            )
            if (handNumber > 0) {
                Spacer(Modifier.width(4.dp))
                Text(
                    text = "第 $handNumber 手",
                    color = HoldemColors.Gold.copy(alpha = 0.65f),
                    fontSize = 8.5.sp,
                )
            }
            if (expanded) {
                Spacer(Modifier.weight(1f))
            } else {
                Spacer(Modifier.width(4.dp))
            }
            if (expanded) {
                Text(
                    text = "收起",
                    color = HoldemColors.TextSecondary,
                    fontSize = 8.5.sp,
                )
                Spacer(Modifier.width(2.dp))
            }
            Icon(
                imageVector = if (expanded) {
                    Icons.Filled.KeyboardArrowDown
                } else {
                    Icons.Filled.KeyboardArrowUp
                },
                contentDescription = if (expanded) "收起" else "展开",
                tint = HoldemColors.TextSecondary,
                modifier = Modifier.size(if (expanded) 12.dp else 14.dp),
            )
        }

        if (expanded) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(Color(0x22FFFFFF)),
            )
            if (lines.isEmpty()) {
                Text(
                    text = "还没有行动记录",
                    color = HoldemColors.TextSecondary,
                    fontSize = 9.5.sp,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                )
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 230.dp),
                    contentPadding = PaddingValues(horizontal = 9.dp, vertical = 5.dp),
                ) {
                    items(lines.size) { index ->
                        val line = lines[index]
                        // 手与手之间的空行分隔符：渲染成近一行的间隔，不吃行高。
                        if (line.isEmpty()) {
                            Spacer(Modifier.height(10.dp))
                            return@items
                        }
                        val isHandStart = line.startsWith("第 ") && line.contains("手开始")
                        val isWin = line.contains("赢得")
                        val isDeal = line.contains("底牌 ") ||
                            line.startsWith("翻牌：") ||
                            line.startsWith("转牌：") ||
                            line.startsWith("河牌：")
                        Text(
                            text = line,
                            color = when {
                                isHandStart || isWin -> HoldemColors.Gold.copy(alpha = 0.9f)
                                isDeal -> HoldemColors.Gold.copy(alpha = 0.72f)
                                else -> HoldemColors.TextPrimary.copy(alpha = 0.88f)
                            },
                            fontSize = 9.5.sp,
                            lineHeight = 12.sp,
                            fontWeight = if (isHandStart) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    }
                }
            }
        }
    }
}

/** 联机行动倒计时秒数。 */
private const val TURN_SECONDS = 30

/**
 * 联机行动倒计时：轮到自己时在右下角显示 30 秒圆环，归零自动弃牌。
 * 只在联机且轮到自己时渲染（联机无时光机，右下角空闲）；单机不受限。
 * 超时触发的弃牌走正常出牌通道，若那一刻其实已轮到别人，
 * VM 的合法性检查会自动忽略这次弃牌。
 */
@Composable
private fun TurnCountdownRing(
    ui: GameUi,
    onTimeout: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!ui.multiplayer || !ui.isHumanTurn || ui.gameOver) return
    var remaining by remember { mutableIntStateOf(TURN_SECONDS) }
    LaunchedEffect(ui.isHumanTurn, ui.handNumber, ui.board.size) {
        remaining = TURN_SECONDS
        while (remaining > 0) {
            delay(1_000)
            remaining--
        }
        onTimeout()
    }
    val danger = remaining <= 5
    Box(modifier.size(46.dp)) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 4.dp.toPx()
            drawArc(
                color = Color.White.copy(alpha = 0.14f),
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                style = Stroke(stroke, cap = StrokeCap.Round),
            )
            drawArc(
                color = if (danger) Color(0xFFFF6B5E) else HoldemColors.Gold,
                startAngle = -90f,
                sweepAngle = 360f * (remaining.toFloat() / TURN_SECONDS),
                useCenter = false,
                style = Stroke(stroke, cap = StrokeCap.Round),
            )
        }
        Text(
            text = "$remaining",
            color = if (danger) Color(0xFFFF6B5E) else HoldemColors.Gold,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.Center),
        )
    }
}

@Composable
private fun SpeechBubble(
    speech: SpeechUi,
    above: Boolean,
    tailOffset: Dp,
    modifier: Modifier = Modifier,
) {
    val bubbleBg = Color(0xF20B1F16)
    var entered by remember(speech.text) { mutableStateOf(false) }
    LaunchedEffect(speech.text) { entered = true }
    val enter by animateFloatAsState(
        targetValue = if (entered) 1f else 0f,
        animationSpec = tween(220),
        label = "bubbleEnter",
    )
    Box(
        modifier.width(176.dp).graphicsLayer {
            alpha = enter
            scaleX = 0.86f + 0.14f * enter
            scaleY = 0.86f + 0.14f * enter
            translationY = (1f - enter) * 8f
        },
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(bubbleBg)
                .border(
                    1.dp,
                    HoldemColors.Gold.copy(alpha = 0.55f),
                    RoundedCornerShape(12.dp),
                )
                .padding(horizontal = 10.dp, vertical = 7.dp),
        ) {
            // 只显示文字：气泡本来就从说话人的头像旁伸出，无需再放头像和名字。
            Text(
                text = speech.text,
                color = HoldemColors.TextPrimary,
                fontSize = 10.5.sp,
                lineHeight = 14.sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            Modifier
                .align(if (above) Alignment.BottomStart else Alignment.TopStart)
                .offset(x = tailOffset, y = if (above) 5.dp else (-5).dp)
                .size(10.dp)
                .rotate(45f)
                .background(bubbleBg, RoundedCornerShape(2.dp)),
        )
    }
}

@Composable
private fun WinRateChip(rate: Double?, modifier: Modifier = Modifier) {
    val percent = rate?.let { (it * 100).roundToInt() }
    val color = when {
        percent == null -> HoldemColors.TextSecondary
        percent >= 65 -> HoldemColors.Gold
        percent >= 45 -> HoldemColors.TextPrimary
        else -> HoldemColors.Danger
    }
    Box(
        modifier
            .clip(RoundedCornerShape(50))
            .background(Color(0x66000000))
            .border(0.8.dp, Color(0x33EBCB83), RoundedCornerShape(50))
            .padding(horizontal = 7.dp, vertical = 2.dp),
    ) {
        Text(
            text = if (percent == null) "胜率 …" else "胜率 $percent%",
            color = color,
            fontSize = 9.5.sp,
            lineHeight = 10.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

@Composable
private fun SpeechTray(
    ui: GameUi,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!ui.trashTalkEnabled) return
    val busyName = ui.players.firstOrNull { it.seat == ui.speechBusySeat }?.name
    if (ui.speeches.isEmpty() && ui.speechError == null && busyName == null) return

    val speechListState = rememberLazyListState()
    LaunchedEffect(expanded, ui.speeches.size) {
        if (expanded && ui.speeches.isNotEmpty()) {
            // 等列表完成布局后直接滚到最新一条（底部）。
            withFrameNanos { }
            speechListState.scrollToItem(ui.speeches.lastIndex)
        }
    }

    // 收起时不再重复显示吐槽内容（头像旁已经有气泡），只保留数量；
    // 仅错误和“组织吐槽中”这类状态需要出现在标题行。
    val statusText = when {
        ui.speechError != null -> ui.speechError
        busyName != null -> "$busyName 组织吐槽中…"
        else -> null
    }
    val statusColor = when {
        ui.speechError != null -> HoldemColors.Danger
        busyName != null -> HoldemColors.Gold
        else -> HoldemColors.TextPrimary.copy(alpha = 0.85f)
    }

    Column(
        modifier
            .then(
                if (expanded) {
                    Modifier.width(236.dp)
                } else {
                    // 收起时不再需要预览内容，整条缩成只带数量的小胶囊。
                    Modifier.widthIn(max = 236.dp)
                },
            )
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xCC0B1F16))
            .border(1.dp, Color(0x44EBCB83), RoundedCornerShape(12.dp)),
    ) {
        Row(
            Modifier
                .then(if (expanded) Modifier.fillMaxWidth() else Modifier)
                .clickable(onClick = onToggle)
                .padding(horizontal = 9.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("\uD83D\uDCAC", fontSize = 10.sp)
            Spacer(Modifier.width(4.dp))
            Text(
                text = "吐槽",
                color = HoldemColors.Gold,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
            )
            if (ui.speeches.isNotEmpty()) {
                Spacer(Modifier.width(4.dp))
                Text(
                    text = "${ui.speeches.size} 条",
                    color = HoldemColors.Gold.copy(alpha = 0.65f),
                    fontSize = 8.5.sp,
                )
            }
            if (statusText != null) {
                Spacer(Modifier.width(6.dp))
                Text(
                    text = statusText,
                    color = statusColor,
                    fontSize = 9.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = if (expanded) {
                        Modifier.weight(1f)
                    } else {
                        Modifier.widthIn(max = 150.dp)
                    },
                )
            } else if (expanded) {
                Spacer(Modifier.weight(1f))
            }
            Spacer(Modifier.width(6.dp))
            if (expanded) {
                Text(
                    text = "收起",
                    color = HoldemColors.TextSecondary,
                    fontSize = 8.5.sp,
                )
                Spacer(Modifier.width(2.dp))
            }
            Icon(
                imageVector = if (expanded) {
                    Icons.Filled.KeyboardArrowUp
                } else {
                    Icons.Filled.KeyboardArrowDown
                },
                contentDescription = if (expanded) "收起" else "展开",
                tint = HoldemColors.TextSecondary,
                modifier = Modifier.size(if (expanded) 12.dp else 14.dp),
            )
        }

        if (expanded) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(Color(0x22FFFFFF)),
            )
            if (ui.speeches.isNotEmpty()) {
                LazyColumn(
                    state = speechListState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 150.dp),
                    contentPadding = PaddingValues(horizontal = 9.dp, vertical = 5.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    // 按时间顺序排列，展开时自动滚到最下面的最新一条。
                    items(ui.speeches) { speech ->
                        Row(verticalAlignment = Alignment.Top) {
                            Text(speech.avatar, fontSize = 10.sp)
                            Spacer(Modifier.width(4.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = speech.name,
                                    color = if (speech.isHuman) HoldemColors.Gold
                                    else HoldemColors.TextSecondary,
                                    fontSize = 8.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                )
                                Text(
                                    text = speech.text,
                                    color = HoldemColors.TextPrimary,
                                    fontSize = 9.5.sp,
                                    lineHeight = 12.sp,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 发牌 / 翻牌时的入场动画：轻微放大 + 上移淡入，按顺序错开。 */
@Composable
private fun DealtCard(
    card: Int,
    faceUp: Boolean,
    width: Dp,
    handNumber: Int,
    index: Int,
    highlighted: Boolean = false,
    dimmed: Boolean = false,
) {
    var entered by remember(handNumber, card, index, faceUp) { mutableStateOf(false) }
    LaunchedEffect(handNumber, card, index, faceUp) { entered = true }
    val progress by animateFloatAsState(
        targetValue = if (entered) 1f else 0f,
        animationSpec = tween(280, delayMillis = index * 55),
        label = "cardEnter",
    )
    val slidePx = with(LocalDensity.current) { 28.dp.toPx() }
    Box(
        Modifier.graphicsLayer {
            alpha = progress
            translationY = (1f - progress) * -slidePx
        },
    ) {
        PlayingCard(
            card = card,
            faceUp = faceUp,
            width = width,
            highlighted = highlighted,
            dimmed = dimmed,
        )
    }
}

@Composable
private fun SeatView(
    player: PlayerUi,
    handNumber: Int,
    showdown: Boolean,
    highlightCards: Set<Int>,
    avatarOnRight: Boolean,
    canTalk: Boolean,
    isSpeaking: Boolean,
    onTalk: () -> Unit,
    onShowProfile: () -> Unit,
    winRate: Double? = null,
    modifier: Modifier = Modifier,
) {
    val infinite = rememberInfiniteTransition(label = "turn")
    val pulse by infinite.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(750), RepeatMode.Reverse),
        label = "pulse",
    )
    val winnerGlow by infinite.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
        label = "winnerGlow",
    )
    val isWinner = player.winAmount > 0
    val big = player.isHuman
    val seatW = if (big) 100.dp else 88.dp
    val avatarSize = if (big) 32.dp else 27.dp
    val cardWidth = if (big) 26.dp else 22.dp
    val cardsWidth = cardWidth * 2 + 2.dp
    val cardHeight = cardWidth * 1.4f
    val avatarColors = listOf(
        Color(0xFF2A4A3C),
        Color(0xFF3B3048),
        Color(0xFF44331F),
        Color(0xFF243B4C),
        Color(0xFF4A2B2B),
    )
    val avatarBg = if (player.isHuman) HoldemColors.Gold.copy(alpha = 0.22f) else avatarColors[player.seat % avatarColors.size]
    val ringColor = when {
        player.isTurn -> HoldemColors.Gold.copy(alpha = pulse)
        isWinner -> HoldemColors.Gold.copy(alpha = 0.8f)
        else -> Color(0x33FFFFFF)
    }
    val status = when {
        isSpeaking -> "正在吐槽…"
        player.out -> "已出局"
        showdown && player.handName != null ->
            if (player.winAmount > 0) {
                "+${CardUtil.formatChips(player.winAmount)} · ${player.handName}"
            } else {
                player.handName
            }
        player.winAmount > 0 -> "+${CardUtil.formatChips(player.winAmount)}"
        player.isThinking -> "思考中…"
        player.lastAction != null -> player.lastAction
        player.allIn -> "全下"
        else -> ""
    }
    val statusColor = when {
        player.winAmount > 0 -> HoldemColors.Gold
        player.isThinking || isSpeaking -> HoldemColors.Gold
        player.out -> HoldemColors.TextSecondary
        else -> HoldemColors.TextSecondary
    }

    Box(modifier) {
        Column(
            modifier = Modifier
                .width(seatW)
                .alpha(if (player.folded || player.out) 0.45f else 1f)
                .clip(RoundedCornerShape(10.dp))
                .background(
                    if (isWinner) HoldemColors.Gold.copy(alpha = 0.06f + winnerGlow * 0.10f)
                    else Color.Transparent,
                )
                .then(
                    if (isWinner) {
                        Modifier.border(
                            1.dp,
                            HoldemColors.Gold.copy(alpha = 0.35f + winnerGlow * 0.45f),
                            RoundedCornerShape(10.dp),
                        )
                    } else Modifier,
                )
                .padding(vertical = 2.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (big) 4.dp else 3.dp),
            ) {
                val avatarClick: (() -> Unit)? = when {
                    player.isHuman -> onShowProfile
                    canTalk -> onTalk
                    else -> null
                }
                val avatarContent: @Composable () -> Unit = {
                    Box(
                        Modifier
                            .size(avatarSize)
                            .clip(CircleShape)
                            .background(avatarBg)
                            .border(if (player.isTurn) 2.dp else 1.dp, ringColor, CircleShape)
                            .then(
                                if (avatarClick != null) {
                                    Modifier.clickable(onClick = avatarClick)
                                } else {
                                    Modifier
                                },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(player.avatar, fontSize = if (big) 17.sp else 14.sp)
                    }
                }
                val cardsContent: @Composable () -> Unit = {
                    if (player.inHand && player.hole.isNotEmpty()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            player.hole.take(2).forEachIndexed { index, card ->
                                DealtCard(
                                    card = card,
                                    faceUp = player.faceUp,
                                    width = cardWidth,
                                    handNumber = handNumber,
                                    index = index,
                                    highlighted = isWinner && card in highlightCards,
                                    dimmed = player.folded,
                                )
                            }
                        }
                    } else {
                        // 出局或未参与本手时也占住手牌的位置，避免头像被挤到座位正中。
                        Spacer(Modifier.width(cardsWidth).height(cardHeight))
                    }
                }
                // 右侧座位的头像放在手牌右侧，保持左右对称。
                if (avatarOnRight) {
                    cardsContent()
                    avatarContent()
                } else {
                    avatarContent()
                    cardsContent()
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (player.isDealer) {
                    Box(
                        Modifier
                            .size(13.dp)
                            .clip(CircleShape)
                            .background(HoldemColors.Gold)
                            .border(1.dp, HoldemColors.GoldDeep, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "D",
                            color = Color(0xFF231704),
                            fontSize = 8.sp,
                            lineHeight = 9.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Spacer(Modifier.width(3.dp))
                }
                Text(
                    text = player.name,
                    color = if (player.isHuman) HoldemColors.Gold else HoldemColors.TextPrimary,
                    fontSize = if (big) 11.sp else 10.sp,
                    lineHeight = if (big) 12.sp else 11.sp,
                    fontWeight = if (player.isHuman) FontWeight.Bold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = CardUtil.formatChips(player.chips),
                color = HoldemColors.Gold.copy(alpha = 0.95f),
                fontSize = if (big) 12.sp else 11.sp,
                lineHeight = if (big) 13.sp else 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
            Text(
                text = status,
                color = statusColor,
                fontSize = if (big) 9.sp else 8.5.sp,
                lineHeight = if (big) 10.sp else 9.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        // 胜率小标签：悬浮在自己座位的头顶（留出几 dp 空隙，不贴住牌面），不占座位布局。
        if (player.isHuman && winRate != null) {
            WinRateChip(
                rate = winRate,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .offset(y = (-22).dp),
            )
        }
    }
}

/** 侧视的一枚筹码：柱面明暗 + 左右暗部 + 侧边色块 + 深色滚边。 */
@Composable
private fun SideChip(value: Int, width: Dp, height: Dp, seed: Int) {
    val base = chipColor(value)
    fun darken(fraction: Float) = Color(
        red = base.red * fraction,
        green = base.green * fraction,
        blue = base.blue * fraction,
    )
    val top = lightenChip(base, 0.30f)
    val bottom = darken(0.50f)
    val rim = darken(0.32f)
    val spot = lightenChip(base, 0.55f)
    // 花纹相位只由 seed 决定，提到组合期算一次，draw 里不再每次新建 Random。
    val spotPhase = remember(seed) {
        java.util.Random(seed.toLong()).nextFloat() *
            ((2.0 * Math.PI / CHIP_SPOT_COUNT).toFloat())
    }
    Canvas(Modifier.width(width).height(height)) {
        val w = size.width
        val h = size.height
        val radius = CornerRadius(h / 2f, h / 2f)
        // 柱面：顶部受光，底部进入阴影。
        drawRoundRect(
            brush = Brush.verticalGradient(
                0f to top,
                0.28f to base,
                0.72f to base,
                1f to bottom,
            ),
            cornerRadius = radius,
        )
        // 左右两端圆弧转过去的暗部，让侧面有圆柱感。
        drawRoundRect(
            brush = Brush.horizontalGradient(
                0f to darken(0.45f).copy(alpha = 0.55f),
                0.22f to Color.Transparent,
                0.78f to Color.Transparent,
                1f to darken(0.45f).copy(alpha = 0.55f),
            ),
            cornerRadius = radius,
        )
        // 侧面花纹：圆形筹码的边缘色块沿圆周均匀分布，投影到侧视面上。
        // 越靠近两侧圆弧，色块越窄、越暗；每枚筹码的转角不同，花纹自然错开。
        val spotCount = CHIP_SPOT_COUNT
        val angularStep = (2.0 * Math.PI / spotCount).toFloat()
        val spotAngle = CHIP_SPOT_ANGLE_RAD
        val phase = spotPhase
        val radiusW = w / 2f
        val corner = CornerRadius(h / 2f)
        val pillPath = Path().apply {
            addRoundRect(
                RoundRect(
                    0f,
                    0f,
                    w,
                    h,
                    corner,
                    corner,
                    corner,
                    corner,
                ),
            )
        }
        clipPath(pillPath) {
            for (index in 0 until spotCount) {
                val theta = phase + index * angularStep
                // sin(theta) 是这一块花纹朝向观察者的程度：中间最宽最亮，两边收窄变暗。
                val facing = sin(theta)
                if (facing <= 0.05f) continue
                val centerX = w / 2f + radiusW * cos(theta)
                val spotWidth = radiusW * spotAngle * facing
                drawRect(
                    color = spot.copy(alpha = 0.30f + 0.42f * facing),
                    topLeft = Offset(centerX - spotWidth / 2f, 0f),
                    size = Size(spotWidth.coerceAtLeast(0.6f), h),
                )
            }
        }
        // 顶部一道很淡的高光。
        drawRoundRect(
            brush = Brush.verticalGradient(
                0f to Color.White.copy(alpha = 0.22f),
                0.25f to Color.Transparent,
            ),
            cornerRadius = radius,
        )
        // 深色滚边，区分每一片。
        drawRoundRect(
            color = rim.copy(alpha = 0.8f),
            cornerRadius = radius,
            style = Stroke(width = (h * 0.12f).coerceAtLeast(0.4.dp.toPx())),
        )
    }
}

/** 底池筹码分列：高斯权重决定新筹码落哪一列，已有筹码不动。纯函数，结果只由 chipStack 决定。 */
private fun distributePotChips(chipStack: List<Int>, columns: Int = 7): List<List<Int>> {
    val center = columns / 2
    val sigma = 1.5
    val weights = List(columns) { i ->
        exp(-((i - center) * (i - center)) / (2.0 * sigma * sigma))
    }
    val columnChips = List(columns) { mutableListOf<Int>() }
    val counts = IntArray(columns)
    chipStack.forEachIndexed { index, value ->
        val prefix = index + 1
        // 筹码少时只允许靠近中心的一两列，堆起来更像一摞。
        val radius = when {
            prefix <= 2 -> 0
            prefix <= 5 -> 1
            prefix <= 11 -> 2
            else -> 3
        }
        val from = center - radius
        val to = center + radius
        var allowedWeight = 0.0
        for (c in from..to) allowedWeight += weights[c]
        var pick = center
        var bestScore = Double.NEGATIVE_INFINITY
        for (c in from..to) {
            // 每列的数量尽量贴近高斯比例；只决定新筹码放哪，已有筹码不动。
            val score = weights[c] * prefix / allowedWeight - counts[c]
            if (score > bestScore) {
                bestScore = score
                pick = c
            }
        }
        columnChips[pick] += value
        counts[pick]++
    }
    return columnChips
}

/**
 * 底池筹码堆：按入池顺序一枚一枚往上叠。
 * 每枚筹码的落点只由它之前的所有筹码决定，所以加注只会往堆上添筹码，已有筹码不会重排。
 */
@Composable
private fun PotChipStack(chipStack: List<Int>, modifier: Modifier = Modifier) {
    if (chipStack.isEmpty()) {
        Spacer(modifier.height(4.dp))
        return
    }
    val columns = 7
    // 分列结果是确定性的，只依赖入池顺序；底池数字动画期间逐帧重组时直接复用，不重算。
    val columnChips = remember(chipStack) { distributePotChips(chipStack, columns) }

    // 固定筹码尺寸：加注时已有筹码不会被缩放或挪位。
    val chipWidth = 18.dp
    val chipHeight = chipWidth * 0.26f
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        repeat(columns) { column ->
            Column(
                modifier = Modifier.width(chipWidth),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(0.dp),
            ) {
                // 先入池的在底部，后加的压在顶部。
                val columnList = columnChips[column]
                for (i in columnList.indices.reversed()) {
                    val value = columnList[i]
                    SideChip(
                        value = value,
                        width = chipWidth,
                        height = chipHeight,
                        // 同一枚筹码在重绘时花纹保持不变。
                        seed = value * 131 + column * 17 + i * 7,
                    )
                }
            }
        }
    }
}

@Composable
private fun CenterContent(
    ui: GameUi,
    highlightCards: Set<Int>,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.width(236.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val potScale = remember { Animatable(1f) }
        val potValue = remember { Animatable(ui.pot.toFloat()) }
        LaunchedEffect(ui.pot) {
            potScale.snapTo(1.1f)
            potScale.animateTo(1f, tween(180))
        }
        LaunchedEffect(ui.pot) {
            // 数字在 0.5s 内从旧值走到新值。
            potValue.animateTo(ui.pot.toFloat(), tween(500))
        }
        // 底池区域固定高度：够码 12 枚筹码往上长，公共牌的位置始终不动。
        var potAreaHeightPx by remember { mutableStateOf(0) }
        val potAreaMaxPx = with(LocalDensity.current) { 78.dp.toPx() }
        val potAreaScale = if (potAreaHeightPx > potAreaMaxPx) {
            potAreaMaxPx / potAreaHeightPx
        } else {
            1f
        }
        Box(
            modifier = Modifier.height(78.dp),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .onSizeChanged { potAreaHeightPx = it.height }
                    .graphicsLayer {
                        scaleX = potAreaScale
                        scaleY = potAreaScale
                        transformOrigin = TransformOrigin(0.5f, 1f)
                    },
            ) {
                // 筹码堆上方只显示一个纯数字，不再带「底池」标签和胶囊底。
                if (ui.pot > 0) {
                    PotNumberText(potValue = potValue, potScale = potScale)
                    Spacer(Modifier.height(2.dp))
                }
                // 结算后底池归零：筹码堆先收掉，再由「底池 → 赢家」的飞行动画接手。
                PotChipStack(if (ui.pot > 0) ui.potChipStack else emptyList())
            }
        }
        Spacer(Modifier.height(6.dp))
        val boardCardWidth = when {
            ui.players.size >= 8 -> 35.dp
            ui.players.size <= 4 -> 31.dp
            else -> 38.dp
        }
        val boardGap = if (ui.players.size >= 8 || ui.players.size <= 4) 3.dp else 4.dp
        Row(horizontalArrangement = Arrangement.spacedBy(boardGap)) {
            repeat(5) { index ->
                val card = ui.board.getOrNull(index)
                Box(contentAlignment = Alignment.Center) {
                    // 空卡位始终保留，牌从上方滑入覆盖上去。
                    EmptyCardSlot(width = boardCardWidth)
                    if (card != null) {
                        DealtCard(
                            card = card,
                            faceUp = true,
                            width = boardCardWidth,
                            handNumber = ui.handNumber,
                            index = index + 2,
                            highlighted = card in highlightCards,
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(7.dp))
        // 消息行高度固定：消息换行时公共牌的位置始终不动。
        Row(
            modifier = Modifier.height(30.dp).width(236.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = ui.message,
                color = HoldemColors.TextSecondary,
                fontSize = 11.sp,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/** 底池数字：数字滚动动画期间只有这个小节点逐帧重组，筹码堆和公共牌不受影响。 */
@Composable
private fun PotNumberText(
    potValue: Animatable<Float, *>,
    potScale: Animatable<Float, *>,
) {
    Text(
        text = CardUtil.formatChips(potValue.value.roundToInt()),
        color = HoldemColors.Gold,
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.graphicsLayer {
            scaleX = potScale.value
            scaleY = potScale.value
        },
    )
}

@Composable
private fun ActionPanel(
    ui: GameUi,
    onAction: (Action) -> Unit,
    onNextHand: () -> Unit,
    onContinueSpectating: () -> Unit,
    onLeave: () -> Unit,
    onRestart: () -> Unit,
    onRebuy: () -> Unit,
) {
    var raiseTo by remember { mutableIntStateOf(0) }
    val bb = ui.config.bigBlind.coerceAtLeast(1)
    val minTo = ui.minRaiseTo
    val maxTo = ui.maxRaiseTo

    LaunchedEffect(ui.handNumber, ui.streetLabel, ui.isHumanTurn) {
        if (ui.isHumanTurn && ui.canRaise) {
            val suggested = (ui.pot * 0.65 + ui.callAmount).toInt()
            raiseTo = snapRaise(suggested, minTo, maxTo, bb)
        }
    }
    val shownRaise = raiseTo.coerceIn(minTo, maxTo)

    Column(
        Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF0C2119), Color(0xFF061410)),
                ),
            )
            .navigationBarsPadding(),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(162.dp)
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            if (ui.gameOver) {
                GameOverPanel(
                    ui = ui,
                    onLeave = onLeave,
                    onRestart = onRestart,
                    onRebuy = onRebuy,
                )
            } else if (ui.spectating && ui.handOver) {
                SpectatorPanel(
                    ui = ui,
                    onLeave = onLeave,
                    onContinueSpectating = onContinueSpectating,
                    onRebuy = onRebuy,
                )
            } else if (ui.handOver) {
                HandOverPanel(ui, onNextHand)
            } else {
                Column(Modifier.fillMaxSize()) {
                    StatusRow(ui)
                    Spacer(Modifier.height(4.dp))
                    Box(Modifier.fillMaxWidth().height(68.dp)) {
                        if (ui.isHumanTurn && ui.canRaise) {
                            RaiseControls(
                                ui = ui,
                                shownRaise = shownRaise,
                                minTo = minTo,
                                maxTo = maxTo,
                                step = bb,
                                onRaiseChange = { raiseTo = it },
                            )
                        } else {
                            LogLines(ui)
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    ActionButtons(
                        ui = ui,
                        shownRaise = shownRaise,
                        onAction = onAction,
                    )
                }
            }
        }
    }
}

@Composable
private fun StatusRow(ui: GameUi) {
    Row(
        Modifier.fillMaxWidth().height(20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val thinkingName = ui.players.firstOrNull { it.seat == ui.thinkingSeat }?.name
        val label = when {
            ui.spectating && thinkingName != null -> "观战中 · $thinkingName 思考中…"
            ui.spectating -> "观战中 · ${ui.streetLabel} · 等待行动"
            ui.isHumanTurn && ui.trashTalkEnabled -> "轮到你行动 · 点头像或发言"
            ui.isHumanTurn -> "轮到你行动"
            thinkingName != null -> "$thinkingName 思考中…"
            else -> "${ui.streetLabel} · 等待行动"
        }
        Text(
            text = label,
            color = if (ui.isHumanTurn) HoldemColors.Gold else HoldemColors.TextSecondary,
            fontSize = 12.sp,
            fontWeight = if (ui.isHumanTurn) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1,
        )
        Spacer(Modifier.weight(1f))
        Text(
            text = if (ui.callAmount > 0) {
                "跟注 ${CardUtil.formatChips(ui.callAmount)} · 底池 ${CardUtil.formatChips(ui.pot)}"
            } else {
                "底池 ${CardUtil.formatChips(ui.pot)}"
            },
            color = HoldemColors.TextSecondary,
            fontSize = 10.sp,
            maxLines = 1,
        )
    }
}

@Composable
private fun LogLines(ui: GameUi) {
    Column(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
    ) {
        val showWarning = ui.isHumanTurn && !ui.canRaise
        // 68dp 高度能放下 4 行；需要显示提示时让出一行。空行分隔符不占这里的位置。
        val lines = ui.log.filter { it.isNotEmpty() }.takeLast(if (showWarning) 3 else 4)
            .ifEmpty { listOf(ui.message) }
        lines.forEach { line ->
            Text(
                text = line,
                color = HoldemColors.TextSecondary.copy(alpha = 0.9f),
                fontSize = 10.sp,
                lineHeight = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (showWarning) {
            Text(
                text = "筹码不足，只能跟注或弃牌",
                color = HoldemColors.Danger.copy(alpha = 0.9f),
                fontSize = 10.sp,
                lineHeight = 12.sp,
            )
        }
    }
}

@Composable
private fun RaiseControls(
    ui: GameUi,
    shownRaise: Int,
    minTo: Int,
    maxTo: Int,
    step: Int,
    onRaiseChange: (Int) -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().height(38.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("加注到", color = HoldemColors.TextSecondary, fontSize = 11.sp)
            Spacer(Modifier.width(8.dp))
            RaiseSlider(
                value = shownRaise,
                min = minTo,
                max = maxTo,
                step = step,
                enabled = minTo < maxTo,
                onValueChange = onRaiseChange,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = CardUtil.formatChips(shownRaise),
                color = HoldemColors.Gold,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.End,
                maxLines = 1,
                modifier = Modifier.width(58.dp),
            )
        }
        Row(
            Modifier.fillMaxWidth().height(26.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PresetChip("最小", Modifier.weight(1f)) { onRaiseChange(minTo) }
            PresetChip("½池", Modifier.weight(1f)) {
                onRaiseChange(snapRaise(ui.pot / 2 + ui.callAmount, minTo, maxTo, step))
            }
            PresetChip("满池", Modifier.weight(1f)) {
                onRaiseChange(snapRaise(ui.pot + ui.callAmount, minTo, maxTo, step))
            }
            PresetChip("全下", Modifier.weight(1f)) { onRaiseChange(maxTo) }
            Spacer(Modifier.weight(0.02f))
        }
    }
}

@Composable
private fun RaiseSlider(
    value: Int,
    min: Int,
    max: Int,
    step: Int,
    enabled: Boolean,
    onValueChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    var widthPx by remember { mutableIntStateOf(0) }
    val fraction = if (max > min) {
        ((value - min).toFloat() / (max - min)).coerceIn(0f, 1f)
    } else {
        0f
    }
    val thumbHalf = 3.dp

    Box(
        modifier
            .height(34.dp)
            .onSizeChanged { widthPx = it.width }
            .pointerInput(enabled, min, max, step, widthPx) {
                if (!enabled || widthPx <= 0) return@pointerInput
                val inset = thumbHalf.toPx()
                fun update(x: Float) {
                    val usable = (widthPx - inset * 2).coerceAtLeast(1f)
                    val f = ((x - inset) / usable).coerceIn(0f, 1f)
                    val raw = min + (f * (max - min)).roundToInt()
                    onValueChange(snapRaise(raw, min, max, step))
                }
                awaitEachGesture {
                    val down = awaitFirstDown()
                    update(down.position.x)
                    down.consume()
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        update(change.position.x)
                        change.consume()
                    }
                }
            },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val cy = size.height / 2f
            val inset = thumbHalf.toPx()
            val usable = (size.width - inset * 2).coerceAtLeast(1f)
            val thumbX = inset + usable * fraction
            val trackH = 10.dp.toPx()
            val trackRadius = CornerRadius(trackH / 2f)

            drawRoundRect(
                color = HoldemColors.PanelLight,
                topLeft = Offset(0f, cy - trackH / 2f),
                size = Size(size.width, trackH),
                cornerRadius = trackRadius,
            )
            // 已选中的部分直接连到滑块手柄，避免手柄两侧出现难看的黑色空隙。
            if (thumbX > inset) {
                drawRoundRect(
                    color = HoldemColors.Gold,
                    topLeft = Offset(inset, cy - trackH / 2f),
                    size = Size(thumbX - inset, trackH),
                    cornerRadius = trackRadius,
                )
            }
            val thumbW = 6.dp.toPx()
            val thumbH = 30.dp.toPx()
            drawRoundRect(
                color = if (enabled) HoldemColors.Gold else HoldemColors.TextSecondary,
                topLeft = Offset(thumbX - thumbW / 2f, cy - thumbH / 2f),
                size = Size(thumbW, thumbH),
                cornerRadius = CornerRadius(thumbW / 2f),
            )
        }
    }
}

@Composable
private fun PresetChip(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .height(22.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(HoldemColors.PanelLight.copy(alpha = 0.8f))
            .border(1.dp, Color(0x1FFFFFFF), RoundedCornerShape(6.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = HoldemColors.TextSecondary, fontSize = 10.sp, maxLines = 1)
    }
}

@Composable
private fun ActionButtons(
    ui: GameUi,
    shownRaise: Int,
    onAction: (Action) -> Unit,
) {
    val raiseLabel = when {
        !ui.canRaise -> "加注"
        shownRaise >= ui.maxRaiseTo -> "全下 ${CardUtil.formatChips(shownRaise)}"
        ui.currentBet <= 0 -> "下注 ${CardUtil.formatChips(shownRaise)}"
        else -> "加注 ${CardUtil.formatChips(shownRaise)}"
    }
    Row(
        Modifier.fillMaxWidth().height(50.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TableButton(
            label = "弃牌",
            enabled = ui.isHumanTurn,
            modifier = Modifier.weight(0.85f),
            container = Color.Transparent,
            content = HoldemColors.Danger,
            border = HoldemColors.Danger.copy(alpha = 0.55f),
            onClick = { onAction(Action.Fold) },
        )
        TableButton(
            label = if (ui.canCheck) "过牌" else "跟注 ${CardUtil.formatChips(ui.callAmount)}",
            enabled = ui.isHumanTurn,
            modifier = Modifier.weight(1.05f),
            container = HoldemColors.PanelLight,
            content = HoldemColors.TextPrimary,
            border = Color(0x33FFFFFF),
            onClick = { onAction(if (ui.canCheck) Action.Check else Action.Call) },
        )
        TableButton(
            label = raiseLabel,
            enabled = ui.isHumanTurn && ui.canRaise,
            modifier = Modifier.weight(1.1f),
            container = HoldemColors.Gold,
            content = Color(0xFF2B1E06),
            onClick = { onAction(Action.Raise(shownRaise)) },
        )
    }
}

@Composable
private fun TableButton(
    label: String,
    enabled: Boolean,
    modifier: Modifier,
    container: Color,
    content: Color,
    border: Color? = null,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier
            .height(50.dp)
            .clip(shape)
            .background(if (enabled) container else HoldemColors.PanelLight.copy(alpha = 0.55f))
            .then(
                if (border != null) {
                    Modifier.border(
                        1.dp,
                        if (enabled) border else Color(0x12FFFFFF),
                        shape,
                    )
                } else {
                    Modifier
                },
            )
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (enabled) content else HoldemColors.TextSecondary.copy(alpha = 0.35f),
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun HandOverPanel(ui: GameUi, onNextHand: () -> Unit) {
    Column(
        Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = if (ui.showdown) "摊牌结果" else "本手结束",
                color = HoldemColors.Gold,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.sp,
            )
            Spacer(Modifier.width(10.dp))
            Text("准备好后手动开始下一手", color = HoldemColors.TextSecondary, fontSize = 10.sp)
        }
        Spacer(Modifier.height(3.dp))
        ui.resultLines.take(2).forEach { line ->
            Text(
                text = line,
                color = HoldemColors.TextPrimary,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (ui.trashTalkEnabled) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = "点头像让机器人吐槽 · 也可以自己发言",
                color = HoldemColors.Gold.copy(alpha = 0.8f),
                fontSize = 9.5.sp,
                maxLines = 1,
            )
        }
        Spacer(Modifier.height(6.dp))
        Box(
            Modifier
                .width(190.dp)
                .height(40.dp)
                .clip(RoundedCornerShape(13.dp))
                .background(
                    Brush.horizontalGradient(
                        listOf(Color(0xFFF2DCA2), HoldemColors.Gold, Color(0xFFC8A24C)),
                    ),
                )
                .clickable(onClick = onNextHand),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "开始下一手",
                color = Color(0xFF231704),
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun SpectatorPanel(
    ui: GameUi,
    onLeave: () -> Unit,
    onContinueSpectating: () -> Unit,
    onRebuy: () -> Unit,
) {
    Column(
        Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = "筹码已输光，观战中",
            color = HoldemColors.Gold,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.sp,
        )
        Spacer(Modifier.height(14.dp))
        Row(
            Modifier.width(340.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            EndButton(
                label = "返回大厅",
                primary = false,
                modifier = Modifier.weight(1f),
                onClick = onLeave,
            )
            EndButton(
                label = "继续观战",
                primary = false,
                modifier = Modifier.weight(1f),
                onClick = onContinueSpectating,
            )
            EndButton(
                label = "再借 ${CardUtil.formatChips(ui.config.startingChips)} 元",
                primary = true,
                modifier = Modifier.weight(1f),
                onClick = onRebuy,
            )
        }
    }
}

@Composable
private fun GameOverPanel(
    ui: GameUi,
    onLeave: () -> Unit,
    onRestart: () -> Unit,
    onRebuy: () -> Unit,
) {
    Column(
        Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = if (ui.humanBusted) "筹码输光了" else "牌局结束",
            color = HoldemColors.Gold,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.sp,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = ui.gameOverText,
            color = HoldemColors.TextSecondary,
            fontSize = 11.sp,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.width(300.dp),
        )
        Spacer(Modifier.height(12.dp))
        Row(
            Modifier.width(300.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (ui.multiplayer) {
                // 联机：没有再来一局/借钱，结束即回大厅。
                EndButton(
                    label = "返回大厅",
                    primary = true,
                    modifier = Modifier.weight(1f),
                    onClick = onLeave,
                )
            } else {
                EndButton(
                    label = "返回大厅",
                    primary = false,
                    modifier = Modifier.weight(1f),
                    onClick = onLeave,
                )
                EndButton(
                    label = if (ui.humanBusted) {
                        "再借 ${CardUtil.formatChips(ui.config.startingChips)} 元"
                    } else {
                        "再来一局"
                    },
                    primary = true,
                    modifier = Modifier.weight(1f),
                    onClick = if (ui.humanBusted) onRebuy else onRestart,
                )
            }
        }
    }
}

@Composable
private fun EndButton(
    label: String,
    primary: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier
            .height(40.dp)
            .clip(RoundedCornerShape(13.dp))
            .background(
                if (primary) {
                    Brush.horizontalGradient(
                        listOf(Color(0xFFF2DCA2), HoldemColors.Gold, Color(0xFFC8A24C)),
                    )
                } else {
                    Brush.horizontalGradient(
                        listOf(HoldemColors.PanelLight, HoldemColors.PanelLight),
                    )
                },
            )
            .then(
                if (primary) Modifier
                else Modifier.border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(13.dp)),
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (primary) Color(0xFF231704) else HoldemColors.TextPrimary,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

private fun snapRaise(value: Int, min: Int, max: Int, step: Int): Int {
    if (max <= min) return min
    val s = step.coerceAtLeast(1)
    val snapped = ((value + s / 2) / s) * s
    return snapped.coerceIn(min, max)
}
