package com.hfq.holdem.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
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
import androidx.compose.foundation.layout.wrapContentSize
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
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.hfq.holdem.R
import com.hfq.holdem.engine.Action
import com.hfq.holdem.engine.CardUtil
import com.hfq.holdem.engine.PlayerStyle
import com.hfq.holdem.i18n.tr
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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
    leaveHint: String? = null,
) {
    var showLeaveConfirm by remember { mutableStateOf(false) }
    var showSpeechDialog by remember { mutableStateOf(false) }
    var showProfile by remember { mutableStateOf(false) }
    // 本局输光特效是否已经被「继续观战」关掉；点「再借」时清除。
    var bustEffectDismissed by remember { mutableStateOf(false) }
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
                    bustEffectDismissed = bustEffectDismissed,
                )
            }
            ActionPanel(
                ui = ui,
                onAction = onAction,
                onNextHand = onNextHand,
                onContinueSpectating = {
                    bustEffectDismissed = true
                    onContinueSpectating()
                },
                onLeave = onLeave,
                onRestart = {
                    bustEffectDismissed = false
                    onRestart()
                },
                onRebuy = {
                    bustEffectDismissed = false
                    onRebuy()
                },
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
            title = { Text(stringResource(R.string.table_leave_title)) },
            text = { Text(leaveHint ?: stringResource(R.string.table_leave_hint)) },
            confirmButton = {
                TextButton(onClick = {
                    showLeaveConfirm = false
                    onLeave()
                }) { Text(stringResource(R.string.table_leave_confirm), color = HoldemColors.Danger) }
            },
            dismissButton = {
                TextButton(onClick = { showLeaveConfirm = false }) {
                    Text(stringResource(R.string.table_continue_game), color = HoldemColors.TextPrimary)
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
                        text = stringResource(R.string.table_speech_title),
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
                                contentDescription = stringResource(R.string.common_close),
                                tint = HoldemColors.Gold.copy(alpha = 0.9f),
                                modifier = Modifier.size(15.dp),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                if (ui.speeches.isEmpty()) {
                    Text(
                        text = stringResource(R.string.table_speech_empty),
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
                                            text = stringResource(R.string.table_speech_hint),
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
                            text = stringResource(R.string.common_send),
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
                        text = stringResource(R.string.table_profile_title),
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
                                contentDescription = stringResource(R.string.common_close),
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
                            text = human?.name ?: stringResource(R.string.common_you),
                            color = HoldemColors.Gold,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = stringResource(R.string.table_profile_hand_sample, ui.handNumber, profile?.hands ?: 0),
                            color = HoldemColors.TextSecondary,
                            fontSize = 10.sp,
                        )
                    }
                    StyleBadge(profile?.style ?: PlayerStyle.UNKNOWN)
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
                        title = stringResource(R.string.table_profile_vpip),
                        value = if ((profile?.hands ?: 0) > 0) pct(profile!!.vpipRate) else "—",
                        detail = profile?.let { stringResource(R.string.table_profile_vpip_value, it.vpipHands, it.hands) } ?: stringResource(R.string.table_profile_no_sample),
                        fraction = profile?.vpipRate ?: 0f,
                        modifier = Modifier.weight(1f),
                    )
                    ProfileMetricCard(
                        title = stringResource(R.string.table_profile_pfr),
                        value = if ((profile?.hands ?: 0) > 0) pct(profile!!.pfrRate) else "—",
                        detail = profile?.let { stringResource(R.string.table_profile_pfr_value, it.pfrHands, it.hands) } ?: stringResource(R.string.table_profile_no_sample),
                        fraction = profile?.pfrRate ?: 0f,
                        modifier = Modifier.weight(1f),
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ProfileMetricCard(
                        title = stringResource(R.string.table_profile_fold_to_bet),
                        value = if ((profile?.betsFaced ?: 0) > 0) pct(profile!!.foldToBetRate) else "—",
                        detail = profile?.let { stringResource(R.string.table_profile_fold_to_bet_value, it.foldsToBet, it.betsFaced) } ?: stringResource(R.string.table_profile_no_sample),
                        fraction = profile?.foldToBetRate ?: 0f,
                        modifier = Modifier.weight(1f),
                    )
                    ProfileMetricCard(
                        title = stringResource(R.string.table_profile_aggression),
                        value = if ((profile?.aggressionSample ?: 0) > 0) pct(profile!!.aggressionRate) else "—",
                        detail = profile?.let { stringResource(R.string.table_profile_aggression_value, it.aggressiveActions, it.passiveActions) }
                            ?: stringResource(R.string.table_profile_no_sample),
                        fraction = profile?.aggressionRate ?: 0f,
                        modifier = Modifier.weight(1f),
                    )
                }

                if (profile != null && profile.betsFaced > 0) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = stringResource(
                            R.string.table_profile_fold_detail,
                            profile.foldsToBet,
                            profile.callsVsBet,
                            profile.raisesVsBet,
                        ),
                        color = HoldemColors.TextSecondary,
                        fontSize = 10.sp,
                    )
                }

                if (profile == null || profile.hands < 8) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.table_profile_sample_warning),
                        color = HoldemColors.TextSecondary.copy(alpha = 0.85f),
                        fontSize = 9.5.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun StyleBadge(style: PlayerStyle) {
    Box(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(HoldemColors.Gold.copy(alpha = 0.18f))
            .border(1.dp, HoldemColors.Gold.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringResource(style.labelRes),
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
        return tr(R.string.table_profile_no_actions)
    }
    if (profile.hands < 8) {
        return tr(R.string.table_profile_calibrating, profile.hands)
    }
    return when (profile.style) {
        PlayerStyle.MANIAC -> tr(R.string.profile_maniac_desc)
        PlayerStyle.CALLING_STATION -> tr(R.string.profile_calling_station_desc)
        PlayerStyle.LAG -> tr(R.string.profile_lag_desc)
        PlayerStyle.ROCK -> tr(R.string.profile_rock_desc)
        PlayerStyle.TAG -> tr(R.string.profile_tag_desc)
        PlayerStyle.WEAK_TIGHT -> tr(R.string.profile_weak_tight_desc)
        PlayerStyle.FOLDS_OFTEN -> tr(R.string.profile_folds_often_desc)
        else -> tr(R.string.profile_balanced_desc)
    }
}

@Composable
private fun TopBar(ui: GameUi, onSpeakClick: () -> Unit, onLeaveClick: () -> Unit) {
    val difficultyLabel = if (ui.config.hasMixedBotDifficulties()) {
        stringResource(R.string.difficulty_custom_label)
    } else {
        stringResource(ui.config.difficulty.labelRes)
    }
    Column {
        Row(
            Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .height(42.dp)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("\u2660", color = HoldemColors.Gold, fontSize = 16.sp)
            Spacer(Modifier.width(5.dp))
            Text(
                stringResource(R.string.lobby_title),
                color = HoldemColors.TextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.4.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(6.dp))
            // 信息列吃掉剩余宽度并允许省略，保证右侧「发言 / 离桌」按钮在窄屏也放得下。
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                Text(
                    text = buildAnnotatedString {
                        withStyle(SpanStyle(color = HoldemColors.TextSecondary)) {
                            append(
                                stringResource(
                                    R.string.table_hand_title,
                                    ui.handNumber,
                                    ui.players.size,
                                ),
                            )
                        }
                        append("\n")
                        withStyle(SpanStyle(color = HoldemColors.Gold.copy(alpha = 0.8f))) {
                            append(
                                stringResource(
                                    R.string.table_blinds,
                                    ui.config.smallBlind,
                                    ui.config.bigBlind,
                                ) + stringResource(
                                    R.string.table_difficulty,
                                    difficultyLabel,
                                ),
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
                        .padding(horizontal = 8.dp, vertical = 5.dp),
                ) {
                    Text(
                        stringResource(R.string.table_speak),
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
                    .padding(horizontal = 8.dp, vertical = 5.dp),
            ) {
                Text(
                    stringResource(R.string.table_leave_short),
                    color = HoldemColors.TextSecondary,
                    fontSize = 11.sp,
                )
            }
        }
    }
}

/**
 * 9 人桌从玩家（自己算 1）顺时针数第 4、7 个座位稍微下移，
 * 避免这两个位置离桌面边缘太近。
 */
private fun nineSeatDrop(seat: Int, playerCount: Int): Dp =
    if (playerCount == 9 && (seat == 3 || seat == 6)) 16.dp else 0.dp

/**
 * 8 人桌从玩家（自己算 1）顺时针数第 2/4/6/8 个斜角座位往桌内收一点，
 * 给外侧的筹码堆留出空间。
 */
private fun eightSeatInward(seat: Int, playerCount: Int): Dp =
    if (playerCount == 8 && (seat == 1 || seat == 3 || seat == 5 || seat == 7)) 12.dp else 0.dp

/**
 * 7 人桌从玩家（自己算 1）顺时针数第 2、7 个座位筹码堆在头顶，
 * 不需要给外侧留位置，可以往外扩一点。
 */
private fun sevenSeatOutward(seat: Int, playerCount: Int): Dp =
    if (playerCount == 7 && (seat == 1 || seat == 6)) 12.dp else 0.dp

@Composable
private fun TableArea(
    ui: GameUi,
    onBotTalk: (Int) -> Unit,
    onShowProfile: () -> Unit,
    onRewind: (Int) -> Unit,
    onTurnTimeout: () -> Unit,
    bustEffectDismissed: Boolean = false,
) {
    var trayExpanded by remember { mutableStateOf(false) }
    var logExpanded by remember { mutableStateOf(false) }
    var showTimeMachine by remember { mutableStateOf(false) }
    var timeMachinePoints by remember { mutableStateOf<List<TimeMachinePointUi>>(emptyList()) }
    var bubbleHeightPx by remember(ui.bubbleSpeech?.seat, ui.bubbleSpeech?.text) {
        mutableIntStateOf(0)
    }
    // 终局特效要等筹码飞行播完再出现。
    val chipsFlying = remember { mutableStateOf(false) }
    var showEndEffect by remember { mutableStateOf(false) }
    LaunchedEffect(ui.gameOver, chipsFlying.value) {
        if (!ui.gameOver) {
            showEndEffect = false
        } else if (!chipsFlying.value) {
            showEndEffect = true
        }
    }
    // 多人桌自己输光不会立刻终局（可以观战/再借），单独补一次「输光」特效。
    // 不自动隐藏：点「继续观战」才关掉并记住本局不再弹；点「再借」才清除标记。
    var showBustEffect by remember { mutableStateOf(false) }
    LaunchedEffect(ui.humanBusted, ui.gameOver, chipsFlying.value, bustEffectDismissed) {
        showBustEffect = ui.humanBusted &&
            !ui.gameOver &&
            !chipsFlying.value &&
            !bustEffectDismissed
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
            val inward = eightSeatInward(player.seat, seatCount)
            val outward = sevenSeatOutward(player.seat, seatCount)
            val px = cx + rx * cos(angle).toFloat() - inward * cos(angle).toFloat() +
                outward * cos(angle).toFloat()
            val py = cy + ry * sin(angle).toFloat() - inward * sin(angle).toFloat() +
                outward * sin(angle).toFloat()
            val seatW = if (player.isHuman) 100.dp else 88.dp
            val seatH = if (player.isHuman) 86.dp else 80.dp
            // 真人座位稍微下移，避免整体看起来偏高。
            val seatDrop = if (player.isHuman) 40.dp else 0.dp
            // 最上方的座位再下移一点，和左上角吐槽框拉开距离。
            val topNudge = (if (sin(angle) < -0.8) 12.dp else 0.dp) +
                nineSeatDrop(player.seat, seatCount)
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
                // 自己的胜率只在轮到自己时出现；观战时每个在局玩家头顶挂各自的底池份额。
                winRate = if (player.isHuman) {
                    ui.winRate
                } else if (ui.spectating && !ui.multiplayer && player.inHand && !player.folded) {
                    ui.spectateWinRates[player.seat]?.takeIf { it > 0 }?.div(100.0)
                } else {
                    null
                },
                // 观战时其他玩家头顶只显示百分数，不再带「胜率」二字。
                winRateCompact = !player.isHuman,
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

        // 筹码层：座位筹码堆、底池筹码、飞行动画。画在座位和公共牌之上，
        // 但排在日志/吐槽面板之下，面板永远不会被筹码盖住。
        val density = LocalDensity.current
        val cxPx = with(density) { cx.toPx() }
        val cyPx = with(density) { cy.toPx() }
        val rxPx = with(density) { rx.toPx() }
        val ryPx = with(density) { ry.toPx() }
        val shiftPx = with(density) { 16.dp.toPx() }
        val humanDropPx = with(density) { 40.dp.toPx() }
        val topNudgePx = with(density) { 12.dp.toPx() }
        val flightSeatCount = ui.players.size.coerceAtLeast(1)
        val seatHumans = ui.players.map { it.seat to it.isHuman }
        val chipLayout = remember(
            cxPx,
            cyPx,
            rxPx,
            ryPx,
            shiftPx,
            humanDropPx,
            topNudgePx,
            flightSeatCount,
            seatHumans,
            density,
        ) {
            // 座位内部布局（dp），和 SeatView 保持一致：头像在手牌外侧，
            // 筹码堆贴着头像外沿放，微微压住一点头像。
            val seatW = with(density) { 88.dp.toPx() }
            val seatWHuman = with(density) { 100.dp.toPx() }
            val seatH = with(density) { 80.dp.toPx() }
            val seatHHuman = with(density) { 86.dp.toPx() }
            val avatarSize = with(density) { 27.dp.toPx() }
            val avatarSizeHuman = with(density) { 32.dp.toPx() }
            val cardWidth = with(density) { 22.dp.toPx() }
            val cardWidthHuman = with(density) { 26.dp.toPx() }
            val rowSpacing = with(density) { 3.dp.toPx() }
            val rowSpacingHuman = with(density) { 4.dp.toPx() }
            val cardGap = with(density) { 2.dp.toPx() }
            val topPad = with(density) { 2.dp.toPx() }
            val edgeGap = with(density) { 5.dp.toPx() }
            val anchors = mutableMapOf<Int, Offset>()
            val directions = mutableMapOf<Int, Int>()
            val cardCenters = mutableMapOf<Int, Offset>()
            val cardWidths = mutableMapOf<Int, Float>()
            ui.players.forEach { player ->
                val angle = Math.PI / 2 + player.seat * (2 * Math.PI / flightSeatCount)
                val inPx = with(density) {
                    eightSeatInward(player.seat, flightSeatCount).toPx()
                }
                val outPx = with(density) {
                    sevenSeatOutward(player.seat, flightSeatCount).toPx()
                }
                val px = cxPx + rxPx * cos(angle).toFloat() - inPx * cos(angle).toFloat() +
                    outPx * cos(angle).toFloat()
                val py = cyPx + ryPx * sin(angle).toFloat() - inPx * sin(angle).toFloat() +
                    outPx * sin(angle).toFloat()
                val w = if (player.isHuman) seatWHuman else seatW
                val h = if (player.isHuman) seatHHuman else seatH
                val av = if (player.isHuman) avatarSizeHuman else avatarSize
                val cw = if (player.isHuman) cardWidthHuman else cardWidth
                val gap = if (player.isHuman) rowSpacingHuman else rowSpacing
                val cardsWidth = cw * 2 + cardGap
                val rowWidth = av + gap + cardsWidth
                val rowLeft = (w - rowWidth) / 2f
                val drop = if (player.isHuman) humanDropPx else 0f
                val nudge = (if (sin(angle) < -0.8) topNudgePx else 0f) +
                    with(density) { nineSeatDrop(player.seat, flightSeatCount).toPx() }
                val seatTop = py - h / 2f + shiftPx + drop + nudge
                val rowH = maxOf(av, cw * 1.4f)
                val avatarCy = seatTop + topPad + rowH / 2f
                val avatarOnRight = cos(angle) > 0.05
                val avatarCx = if (avatarOnRight) {
                    px + w / 2f - rowLeft - av / 2f
                } else {
                    px - w / 2f + rowLeft + av / 2f
                }
                // 靠近屏幕左右边缘的座位，筹码堆叠在头顶（底边贴头像上沿），
                // 新摞从头像朝手牌方向排；其余座位仍放在手牌对面、与头像底边对齐。
                val cardsDir = if (avatarOnRight) -1 else 1
                // 手牌区域中心：弃牌动画从这里起飞（行内手牌和头像并排、垂直居中对齐）。
                val cardsTotalWidth = cw * 2 + cardGap
                val cardsCx = if (avatarOnRight) {
                    avatarCx - av / 2f - gap - cardsTotalWidth / 2f
                } else {
                    avatarCx + av / 2f + gap + cardsTotalWidth / 2f
                }
                cardCenters[player.seat] = Offset(cardsCx, avatarCy)
                cardWidths[player.seat] = cw
                // 0.75：7 人桌的两个下侧座位（|cos|≈0.78）也按「头顶」放，
                // 否则四摞筹码朝屏幕外侧叠会放不下；8 人桌（0.707）保持原样。
                if (abs(cos(angle)) > 0.75) {
                    // 头顶的筹码堆：外侧边缘和头像的外侧切线对齐（左侧座位往左、右侧往右）。
                    val halfChip = with(density) { 7.2.dp.toPx() }
                    val outward = -cardsDir
                    anchors[player.seat] = Offset(
                        x = avatarCx + outward * (av / 2f - halfChip),
                        // 往上挪一点，别压到下面的手牌。
                        y = avatarCy - av / 2f - with(density) { 2.dp.toPx() },
                    )
                    directions[player.seat] = cardsDir
                } else {
                    anchors[player.seat] = Offset(
                        x = avatarCx + cardsDir * -(av / 2f + edgeGap),
                        y = avatarCy + av / 2f,
                    )
                    directions[player.seat] = -cardsDir
                }
            }
            val halfWidth = with(density) { 112.dp.toPx() }
            ChipLayout(
                seatAnchors = anchors,
                seatDirections = directions,
                potZone = Rect(
                    left = cxPx - halfWidth,
                    top = cyPx - with(density) { 72.dp.toPx() },
                    right = cxPx + halfWidth,
                    bottom = cyPx - with(density) { 16.dp.toPx() },
                ),
                cardCenters = cardCenters,
                cardWidths = cardWidths,
            )
        }
        FoldFlightLayer(
            ui = ui,
            cardCenters = chipLayout.cardCenters,
            cardWidths = chipLayout.cardWidths,
            center = Offset(cxPx, cyPx),
        )
        ChipTableLayer(
            ui = ui,
            layout = chipLayout,
            modifier = Modifier.fillMaxSize(),
            onFlyingChanged = { chipsFlying.value = it },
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
                val inward = eightSeatInward(player.seat, seatCount)
                val outward = sevenSeatOutward(player.seat, seatCount)
                val px = cx + rx * cos(angle).toFloat() - inward * cos(angle).toFloat() +
                    outward * cos(angle).toFloat()
                val py = cy + ry * sin(angle).toFloat() - inward * sin(angle).toFloat() +
                    outward * sin(angle).toFloat()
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
                val topNudge = (if (sin(angle) < -0.8) 12.dp else 0.dp) +
                    nineSeatDrop(player.seat, seatCount)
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

        // 输光 / 胜利的强效果：等筹码全部落定后再出现，覆盖整个牌桌区域。
        if (showEndEffect) {
            GameOverEffect(
                victory = !ui.humanBusted,
                modifier = Modifier.matchParentSize(),
            )
        } else if (showBustEffect) {
            GameOverEffect(
                victory = false,
                modifier = Modifier.matchParentSize(),
            )
        }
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
            text = stringResource(R.string.table_time_machine),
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
        title = { Text(stringResource(R.string.table_time_machine_title)) },
        text = {
            Column {
                Text(
                    text = stringResource(R.string.table_time_machine_desc),
                    color = HoldemColors.TextSecondary,
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                )
                Spacer(Modifier.height(10.dp))
                if (points.isEmpty()) {
                    Text(
                        text = stringResource(R.string.table_time_machine_empty),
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
                                        text = stringResource(R.string.table_time_machine_point, point.handNumber, point.streetLabel),
                                        color = if (isSelected) HoldemColors.Gold else HoldemColors.TextPrimary,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Spacer(Modifier.weight(1f))
                                    Text(
                                        text = stringResource(R.string.table_time_machine_chips, CardUtil.formatChips(point.humanChips)),
                                        color = HoldemColors.TextSecondary,
                                        fontSize = 9.5.sp,
                                    )
                                }
                                Spacer(Modifier.height(3.dp))
                                Text(
                                    text = if (point.callAmount > 0) {
                                        stringResource(
                                            R.string.table_time_machine_pot_call,
                                            CardUtil.formatChips(point.pot),
                                            CardUtil.formatChips(point.callAmount),
                                        )
                                    } else {
                                        stringResource(
                                            R.string.table_time_machine_pot,
                                            CardUtil.formatChips(point.pot),
                                        )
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
                    text = stringResource(R.string.table_time_machine_go),
                    color = if (selected != null) HoldemColors.Gold else HoldemColors.TextSecondary,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel), color = HoldemColors.TextSecondary)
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
                text = stringResource(R.string.table_log),
                color = HoldemColors.Gold,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
            )
            if (handNumber > 0) {
                Spacer(Modifier.width(4.dp))
                Text(
                    text = stringResource(R.string.table_log_hand, handNumber),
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
                    text = stringResource(R.string.table_collapse),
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
                contentDescription = stringResource(if (expanded) R.string.table_collapse else R.string.table_expand),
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
                    text = stringResource(R.string.table_log_empty),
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
                        val handPrefix = stringResource(R.string.log_marker_hand_start_prefix)
                        val handSuffix = stringResource(R.string.log_marker_hand_start_suffix)
                        val winMarker = stringResource(R.string.log_marker_win)
                        val holeMarker = stringResource(R.string.log_marker_hole)
                        val flopMarker = stringResource(R.string.log_marker_flop)
                        val turnMarker = stringResource(R.string.log_marker_turn)
                        val riverMarker = stringResource(R.string.log_marker_river)
                        val isHandStart = line.startsWith(handPrefix) && line.contains(handSuffix)
                        val isWin = line.contains(winMarker)
                        val isDeal = line.contains(holeMarker) ||
                            line.startsWith(flopMarker) ||
                            line.startsWith(turnMarker) ||
                            line.startsWith(riverMarker)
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
private fun WinRateChip(
    rate: Double?,
    compact: Boolean = false,
    modifier: Modifier = Modifier,
) {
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
            .padding(
                horizontal = if (compact) 5.dp else 7.dp,
                vertical = if (compact) 0.dp else 2.dp,
            ),
    ) {
        Text(
            text = when {
                percent == null -> stringResource(R.string.table_win_rate)
                compact -> stringResource(R.string.table_win_rate_compact, percent)
                else -> stringResource(R.string.table_win_rate_pct, percent)
            },
            color = color,
            fontSize = if (compact) 9.sp else 9.5.sp,
            lineHeight = if (compact) 9.5.sp else 10.5.sp,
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
        busyName != null -> stringResource(R.string.table_organizing_talk, busyName)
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
                text = stringResource(R.string.table_trash_talk),
                color = HoldemColors.Gold,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
            )
            if (ui.speeches.isNotEmpty()) {
                Spacer(Modifier.width(4.dp))
                Text(
                    text = stringResource(R.string.table_trash_talk_count, ui.speeches.size),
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
                    text = stringResource(R.string.table_collapse),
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
                contentDescription = stringResource(if (expanded) R.string.table_collapse else R.string.table_expand),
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
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 弃牌动画层：弃牌玩家的手牌从座位上飘向桌心并淡出。
 *
 * 座位本身在 [SeatView] 里一旦 `folded` 就不再绘制手牌，由这一层接管飞行；
 * 恢复存档时已经处于弃牌状态的座位不补播动画（首次观察只记录基线）。
 */
@Composable
private fun FoldFlightLayer(
    ui: GameUi,
    cardCenters: Map<Int, Offset>,
    cardWidths: Map<Int, Float>,
    center: Offset,
    modifier: Modifier = Modifier,
) {
    data class FlightKey(val hand: Int, val seat: Int)
    data class Flight(
        val cards: List<Int>,
        val faceUp: Boolean,
        val widthPx: Float,
        val from: Offset,
    )

    val flights = remember { mutableStateMapOf<FlightKey, Flight>() }
    val latestUi by rememberUpdatedState(ui)
    val latestCenters by rememberUpdatedState(cardCenters)
    val latestWidths by rememberUpdatedState(cardWidths)

    LaunchedEffect(ui.handNumber) {
        var previous: Set<Int>? = null
        snapshotFlow { latestUi.players.map { it.seat to it.folded } }.collect { states ->
            if (states.isEmpty()) return@collect
            val folded = states.filter { it.second }.map { it.first }.toSet()
            val before = previous
            previous = folded
            // 首次观察（例如进程被杀后恢复存档）只记录基线，不重播旧动画。
            if (before == null) return@collect
            (folded - before).forEach { seat ->
                val player = latestUi.players.firstOrNull { it.seat == seat } ?: return@forEach
                val from = latestCenters[seat] ?: return@forEach
                if (player.hole.size < 2) return@forEach
                flights[FlightKey(latestUi.handNumber, seat)] = Flight(
                    cards = player.hole.take(2),
                    // 观战时弃牌前底牌是亮着的，飞走的牌也保持正面。
                    faceUp = player.faceUp || (latestUi.spectating && !latestUi.multiplayer),
                    widthPx = latestWidths[seat] ?: 44f,
                    from = from,
                )
            }
        }
    }

    Box(modifier.fillMaxSize()) {
        flights.forEach { (flightKey, flight) ->
            key(flightKey) {
                FlyingFoldCards(
                    cards = flight.cards,
                    faceUp = flight.faceUp,
                    widthPx = flight.widthPx,
                    from = flight.from,
                    center = center,
                    onFinished = { flights.remove(flightKey) },
                )
            }
        }
    }
}

/** 一组飞向桌心的手牌：位移、轻微上抛弧线、缩小和尾部淡出同时进行。 */
@Composable
private fun FlyingFoldCards(
    cards: List<Int>,
    faceUp: Boolean,
    widthPx: Float,
    from: Offset,
    center: Offset,
    onFinished: () -> Unit,
) {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        progress.animateTo(1f, tween(640, easing = FastOutSlowInEasing))
        onFinished()
    }
    val density = LocalDensity.current
    val width = with(density) { widthPx.toDp() }
    val gapPx = with(density) { 2.dp.toPx() }
    val totalWidth = widthPx * cards.size + gapPx * (cards.size - 1).coerceAtLeast(0)
    val totalHeight = widthPx * 1.4f
    val startX = from.x - totalWidth / 2f
    val startY = from.y - totalHeight / 2f
    val dx = center.x - from.x
    val dy = center.y - from.y
    val arcPx = with(density) { 12.dp.toPx() }

    Row(
        modifier = Modifier
            .offset { IntOffset(startX.roundToInt(), startY.roundToInt()) }
            .graphicsLayer {
                val p = progress.value
                translationX = dx * p
                translationY = dy * p - sin(p * PI.toFloat()) * arcPx
                // 前 30% 保持清晰，之后渐隐，飞到桌心时完全消失。
                val fadeStart = 0.3f
                alpha = 1f - ((p - fadeStart) / (1f - fadeStart)).coerceIn(0f, 1f)
                val scale = 1f - 0.10f * p
                scaleX = scale
                scaleY = scale
            },
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        cards.forEach { card ->
            PlayingCard(card = card, faceUp = faceUp, width = width)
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
        )
    }
}

/**
 * 出局印章：只有朱红描边和字、中间完全透明，再用 DstOut 擦掉几处形成「印泥缺墨」的斑驳感。
 * 玩家刚出局时从大号、上方快速压下，落章后轻微回弹并扩散一圈冲击波，像真的盖章。
 */
@Composable
private fun BustedStamp(
    big: Boolean,
    size: Dp,
    animate: Boolean,
    modifier: Modifier = Modifier,
) {
    val ink = Color(0xFFC0473C)
    val scale = remember { Animatable(if (animate) 2.2f else 1f) }
    val alpha = remember { Animatable(if (animate) 0f else 1f) }
    val spin = remember { Animatable(if (animate) -30f else -15f) }
    val shock = remember { Animatable(if (animate) 0f else 1f) }
    LaunchedEffect(Unit) {
        if (!animate) return@LaunchedEffect
        launch { alpha.animateTo(1f, tween(110)) }
        launch { spin.animateTo(-15f, tween(320, easing = FastOutSlowInEasing)) }
        launch {
            delay(230)
            shock.animateTo(1f, tween(320, easing = FastOutSlowInEasing))
        }
        // 先加速压下，轻微压扁回弹一下，再落定，模拟盖章的“啪”一下。
        scale.animateTo(
            targetValue = 1f,
            animationSpec = keyframes {
                durationMillis = 360
                2.2f at 0
                0.90f at 220 using FastOutLinearInEasing
                1.05f at 290
                1f at 360
            },
        )
    }

    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        // 落章瞬间从头像边缘荡开的一圈淡红冲击波。
        Canvas(Modifier.fillMaxSize()) {
            val p = shock.value
            if (p > 0f && p < 1f) {
                drawCircle(
                    color = ink.copy(alpha = 0.40f * (1f - p)),
                    radius = this.size.minDimension * (0.34f + 0.42f * p),
                    style = Stroke(width = 2.dp.toPx() * (1f - 0.5f * p)),
                )
            }
        }
        Box(
            modifier = Modifier
                // 允许印章按文字自然宽度测量，英文 OUT 不会被头像宽度裁掉最后一个 T。
                .wrapContentSize(Alignment.Center, unbounded = true)
                .graphicsLayer {
                    scaleX = scale.value
                    scaleY = scale.value
                    rotationZ = spin.value
                    this.alpha = alpha.value
                    // 放大状态时略微上移，缩回原大小时正好压在头像上。
                    translationY = (scale.value - 1f) * -6.dp.toPx()
                    compositingStrategy = CompositingStrategy.Offscreen
                }
                .drawWithContent {
                    drawContent()
                    val unit = this.size.minDimension
                    fun speck(px: Float, py: Float, r: Float, alpha: Float) {
                        drawCircle(
                            color = Color.Black,
                            radius = unit * r,
                            center = Offset(this.size.width * px, this.size.height * py),
                            alpha = alpha,
                            blendMode = BlendMode.DstOut,
                        )
                    }
                    // 缺口主要落在描边上，笔画里只点两个很小的，保证还能读清。
                    speck(0.05f, 0.16f, 0.050f, 0.95f)
                    speck(0.50f, 0.03f, 0.035f, 0.90f)
                    speck(0.95f, 0.32f, 0.045f, 0.90f)
                    speck(0.72f, 0.97f, 0.040f, 0.90f)
                    speck(0.03f, 0.72f, 0.032f, 0.90f)
                    speck(0.36f, 0.55f, 0.020f, 0.65f)
                    speck(0.64f, 0.42f, 0.018f, 0.60f)
                    drawLine(
                        color = Color.Black,
                        start = Offset(this.size.width * 0.76f, this.size.height * 0.04f),
                        end = Offset(this.size.width * 0.97f, this.size.height * 0.26f),
                        strokeWidth = unit * 0.020f,
                        alpha = 0.55f,
                        blendMode = BlendMode.DstOut,
                    )
                }
                .border(1.5.dp, ink, RoundedCornerShape(3.dp))
                .padding(horizontal = 4.dp, vertical = 1.5.dp),
        ) {
            Text(
                text = stringResource(R.string.table_busted_stamp),
                color = ink,
                fontSize = if (big) 11.sp else 9.5.sp,
                lineHeight = if (big) 12.sp else 10.5.sp,
                fontWeight = FontWeight.Black,
                maxLines = 1,
                style = TextStyle(
                    shadow = Shadow(
                        color = Color(0xA6000000),
                        offset = Offset(0.8f, 0.8f),
                        blurRadius = 0f,
                    ),
                ),
            )
        }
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
    winRateCompact: Boolean = false,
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
    val wasOut = remember { mutableStateOf(player.out) }
    val justBecameOut = player.out && !wasOut.value
    SideEffect { wasOut.value = player.out }
    val seatW = if (big) 100.dp else 88.dp
    val avatarSize = if (big) 32.dp else 27.dp
    val cardWidth = if (big) 26.dp else 22.dp
    val cardsWidth = cardWidth * 2 + 2.dp
    val cardHeight = cardWidth * 1.4f
    // 头像和手牌在座位里的位置：名字、筹码、状态要和头像外侧边缘对齐。
    val rowGap = if (big) 4.dp else 3.dp
    val rowWidth = avatarSize + rowGap + cardsWidth
    val rowLeft = (seatW - rowWidth) / 2
    val avatarLeft = if (avatarOnRight) rowLeft + cardsWidth + rowGap else rowLeft
    val avatarRight = avatarLeft + avatarSize
    // 手牌区在座位里的横向起点，用来把胜率标签摆在手牌正下方。
    val cardsLeft = if (avatarOnRight) rowLeft else avatarLeft + avatarSize + rowGap
    val avatarTop = 2.dp + (maxOf(avatarSize, cardHeight) - avatarSize) / 2
    // 名字行的高度：Dealer 徽章比文字高，筹码行从名字行下面开始。
    val headerHeight = if (player.isDealer) 13.dp else if (big) 12.dp else 11.dp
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
        isSpeaking -> stringResource(R.string.table_typing)
        player.out -> stringResource(R.string.table_out)
        showdown && player.handName != null ->
            if (player.winAmount > 0) {
                "+${CardUtil.formatChips(player.winAmount)} · ${player.handName}"
            } else {
                player.handName
            }
        player.winAmount > 0 -> "+${CardUtil.formatChips(player.winAmount)}"
        player.isThinking -> stringResource(R.string.table_thinking)
        player.lastAction != null -> player.lastAction
        player.allIn -> stringResource(R.string.table_all_in)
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
                    Box(Modifier.size(avatarSize)) {
                        Box(
                            Modifier
                                .matchParentSize()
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
                        // 机器人头像右下角难度图形徽章（真人无难度，不显示）。
                        player.difficulty?.let { difficulty ->
                            DifficultyBadge(
                                difficulty = difficulty,
                                size = if (big) 14.dp else 12.dp,
                                modifier = Modifier.align(Alignment.BottomEnd),
                            )
                        }
                    }
                }
                val cardsContent: @Composable () -> Unit = {
                    // 弃牌后手牌交给 FoldFlightLayer 飞向桌心，座位里不再保留。
                    if (player.inHand && player.hole.isNotEmpty() && !player.folded) {
                        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            player.hole.take(2).forEachIndexed { index, card ->
                                DealtCard(
                                    card = card,
                                    faceUp = player.faceUp,
                                    width = cardWidth,
                                    handNumber = handNumber,
                                    index = index,
                                    highlighted = isWinner && card in highlightCards,
                                )
                            }
                        }
                    } else {
                        // 出局、弃牌或未参与本手时也占住手牌的位置，避免头像被挤到座位正中。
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
            // 名字/筹码/状态贴着头像的外侧边对齐：头像在左就左对齐，头像在右就右对齐。
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = if (avatarOnRight) 0.dp else avatarLeft,
                        end = if (avatarOnRight) seatW - avatarRight else 0.dp,
                    ),
                horizontalAlignment = if (avatarOnRight) Alignment.End else Alignment.Start,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val dealerBadge: @Composable () -> Unit = {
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
                    }
                    val nameText: @Composable () -> Unit = {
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
                    // Dealer 徽章放在靠近手牌的一侧：牌在左边放名字左边，牌在右边放名字右边。
                    if (avatarOnRight) {
                        if (player.isDealer) {
                            dealerBadge()
                            Spacer(Modifier.width(3.dp))
                        }
                        nameText()
                    } else {
                        nameText()
                        if (player.isDealer) {
                            Spacer(Modifier.width(3.dp))
                            dealerBadge()
                        }
                    }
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
        }
        // 观战时把底池份额摆在手牌正下方；名字太长时下移一行，避免和名字/Dealer 徽章重叠。
        if (winRate != null && winRateCompact) {
            // 名字不长（中文 2~3 字、英文 5 字母以内）时放在名字行，长名字下移一行避免重叠。
            val rateRow = if (player.name.length <= 5) 0.dp else headerHeight
            Box(
                modifier = Modifier
                    .offset(
                        x = cardsLeft,
                        y = 2.dp + maxOf(avatarSize, cardHeight) + rateRow,
                    )
                    .width(cardsWidth),
                contentAlignment = Alignment.Center,
            ) {
                WinRateChip(rate = winRate, compact = true)
            }
        }
        // 出局玩家在头像上盖一枚「出局」章：画在整列透明度之外，保证清晰醒目。
        if (player.out) {
            BustedStamp(
                big = big,
                size = avatarSize,
                animate = justBecameOut,
                modifier = Modifier.offset(x = avatarLeft, y = avatarTop),
            )
        }
        // 真人自己的胜率悬浮在座位头顶；观战其他玩家的百分数显示在各自手牌正下方。
        if (winRate != null && !winRateCompact) {
            WinRateChip(
                rate = winRate,
                compact = winRateCompact,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .offset(y = (-22).dp),
            )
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
        // 底池区域固定高度：筹码实体画在覆盖层里，这里只留出位置，公共牌位置始终不动。
        Box(
            modifier = Modifier.height(78.dp).fillMaxWidth(),
            contentAlignment = Alignment.TopCenter,
        ) {
            // 筹码堆上方只显示一个纯数字，不再带「底池」标签和胶囊底。
            if (ui.pot > 0) {
                PotNumberText(
                    potValue = potValue,
                    potScale = potScale,
                    modifier = Modifier.offset(y = (-10).dp),
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        val boardCardWidth = when {
            ui.players.size >= 8 -> 35.dp
            ui.players.size <= 4 -> 31.dp
            // 5 人桌左右两侧的座位最靠近屏幕边缘，公共牌要用小一号，
            // 否则会压住两边玩家的手牌。
            ui.players.size == 5 -> 33.dp
            else -> 38.dp
        }
        val boardGap = if (ui.players.size >= 8 || ui.players.size <= 5) 3.dp else 4.dp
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
    modifier: Modifier = Modifier,
) {
    Text(
        text = CardUtil.formatChips(potValue.value.roundToInt()),
        color = HoldemColors.Gold,
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        modifier = modifier.graphicsLayer {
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
            ui.spectating && thinkingName != null ->
                stringResource(R.string.table_spectating_thinking, thinkingName)
            ui.spectating ->
                stringResource(R.string.table_spectating_wait, ui.streetLabel)
            ui.isHumanTurn && ui.trashTalkEnabled -> stringResource(R.string.table_your_turn_hint)
            ui.isHumanTurn -> stringResource(R.string.table_your_turn)
            thinkingName != null -> stringResource(R.string.table_player_thinking, thinkingName)
            else -> stringResource(R.string.table_waiting, ui.streetLabel)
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
                stringResource(
                    R.string.table_call_pot,
                    CardUtil.formatChips(ui.callAmount),
                    CardUtil.formatChips(ui.pot),
                )
            } else {
                stringResource(R.string.table_pot, CardUtil.formatChips(ui.pot))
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
                text = stringResource(R.string.table_short_stack),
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
            Text(stringResource(R.string.table_raise_to), color = HoldemColors.TextSecondary, fontSize = 11.sp)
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
            PresetChip(stringResource(R.string.table_min), Modifier.weight(1f)) { onRaiseChange(minTo) }
            PresetChip(stringResource(R.string.table_half_pot), Modifier.weight(1f)) {
                onRaiseChange(snapRaise(ui.pot / 2 + ui.callAmount, minTo, maxTo, step))
            }
            PresetChip(stringResource(R.string.table_full_pot), Modifier.weight(1f)) {
                onRaiseChange(snapRaise(ui.pot + ui.callAmount, minTo, maxTo, step))
            }
            PresetChip(stringResource(R.string.table_all_in), Modifier.weight(1f)) { onRaiseChange(maxTo) }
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
        !ui.canRaise -> stringResource(R.string.table_raise)
        shownRaise >= ui.maxRaiseTo ->
            stringResource(R.string.table_all_in_amount, CardUtil.formatChips(shownRaise))
        ui.currentBet <= 0 ->
            stringResource(R.string.table_bet_amount, CardUtil.formatChips(shownRaise))
        else -> stringResource(R.string.table_raise_amount, CardUtil.formatChips(shownRaise))
    }
    Row(
        Modifier.fillMaxWidth().height(50.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TableButton(
            label = stringResource(R.string.table_fold),
            enabled = ui.isHumanTurn,
            modifier = Modifier.weight(0.85f),
            container = Color.Transparent,
            content = HoldemColors.Danger,
            border = HoldemColors.Danger.copy(alpha = 0.55f),
            onClick = { onAction(Action.Fold) },
        )
        TableButton(
            label = if (ui.canCheck) stringResource(R.string.table_check) else stringResource(R.string.table_call_amount, CardUtil.formatChips(ui.callAmount)),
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
                text = if (ui.showdown) stringResource(R.string.table_showdown_result) else stringResource(R.string.table_hand_over),
                color = HoldemColors.Gold,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.sp,
            )
            Spacer(Modifier.width(10.dp))
            Text(stringResource(R.string.table_hand_over_hint), color = HoldemColors.TextSecondary, fontSize = 10.sp)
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
                text = stringResource(R.string.table_hand_over_talk_hint),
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
                stringResource(R.string.table_next_hand),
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
            text = stringResource(R.string.table_busted_spectating),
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
                label = stringResource(R.string.table_back_to_lobby),
                primary = false,
                modifier = Modifier.weight(1f),
                onClick = onLeave,
            )
            EndButton(
                label = stringResource(R.string.table_keep_spectating),
                primary = false,
                modifier = Modifier.weight(1f),
                onClick = onContinueSpectating,
            )
            EndButton(
                label = stringResource(R.string.table_rebuy, CardUtil.formatChips(ui.config.startingChips)),
                primary = true,
                modifier = Modifier.weight(1f),
                onClick = onRebuy,
            )
        }
    }
}

private data class ConfettiPiece(
    val x: Float,
    val delay: Float,
    val speed: Float,
    val size: Float,
    val color: Color,
    val drift: Float,
    val spin: Float,
)

/**
 * 终局特效：胜利时金色闪光 + 彩带雨 + 「🏆 胜利」弹入；
 * 输光时红色暗角 + 屏幕震动 + 「输光」砸下。
 */
@Composable
private fun GameOverEffect(victory: Boolean, modifier: Modifier = Modifier) {
    val stamp = remember { Animatable(0f) }
    val time = remember { Animatable(0f) }
    val shake = remember { Animatable(0f) }
    val pulse = rememberInfiniteTransition(label = "gameover")
    val glow by pulse.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.8f,
        animationSpec = infiniteRepeatable(tween(1100), RepeatMode.Reverse),
        label = "glow",
    )
    LaunchedEffect(victory) {
        stamp.snapTo(0f)
        time.snapTo(0f)
        shake.snapTo(0f)
        if (victory) {
            launch { stamp.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = 360f)) }
            time.animateTo(1f, tween(2600))
        } else {
            launch { stamp.animateTo(1f, spring(dampingRatio = 0.6f, stiffness = 520f)) }
            launch {
                shake.animateTo(
                    0f,
                    keyframes {
                        durationMillis = 700
                        0f at 0
                        16f at 60
                        -13f at 130
                        10f at 200
                        -7f at 280
                        4f at 360
                        -2f at 450
                        0f at 700
                    },
                )
            }
        }
    }
    val confetti = remember(victory) {
        if (!victory) {
            emptyList()
        } else {
            val r = java.util.Random(20261205)
            val colors = listOf(
                Color(0xFFEBCB83),
                Color(0xFFE74C3C),
                Color(0xFF2E9E5B),
                Color(0xFF2E6FD9),
                Color(0xFF8E44AD),
                Color.White,
            )
            List(80) {
                ConfettiPiece(
                    x = r.nextFloat(),
                    delay = r.nextFloat() * 1.0f,
                    speed = 0.6f + r.nextFloat() * 0.9f,
                    size = 6f + r.nextFloat() * 9f,
                    color = colors[r.nextInt(colors.size)],
                    drift = (r.nextFloat() - 0.5f) * 0.32f,
                    spin = 1f + r.nextFloat() * 2.5f,
                )
            }
        }
    }
    val density = LocalDensity.current
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        // 大字稍微偏上，别压住公共牌（终局时底池数字已经消失，这块是空的）。
        val titleOffset = -maxHeight * 0.18f
        Canvas(Modifier.fillMaxSize()) {
            if (victory) {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            HoldemColors.Gold.copy(alpha = 0.28f * glow),
                            Color.Transparent,
                        ),
                        center = center,
                        radius = size.maxDimension * 0.72f,
                    ),
                    radius = size.maxDimension * 0.72f,
                )
                val t = time.value
                confetti.forEach { p ->
                    val local = ((t - p.delay) / 1.0f * p.speed).coerceIn(0f, 1.6f)
                    if (local <= 0f) return@forEach
                    val px = p.x * size.width + p.drift * size.width * local
                    val py = -30f + local * (size.height + 60f)
                    rotate(degrees = local * 360f * p.spin, pivot = Offset(px, py)) {
                        drawRect(
                            color = p.color,
                            topLeft = Offset(px - p.size / 2f, py - p.size / 4f),
                            size = Size(p.size, p.size / 2f),
                        )
                    }
                }
            } else {
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color.Transparent,
                            Color(0xFF3A0000).copy(alpha = 0.30f + 0.38f * glow),
                        ),
                        center = center,
                        radius = size.maxDimension * 0.78f,
                    ),
                )
            }
        }
        val scale = 0.55f + 0.45f * stamp.value
        Text(
            text = if (victory) stringResource(R.string.table_victory) else stringResource(R.string.table_busted),
            color = if (victory) Color(0xFFFFE9B0) else Color(0xFFFF6B5E),
            fontSize = 46.sp,
            fontWeight = FontWeight.Black,
            letterSpacing = 6.sp,
            style = TextStyle(
                shadow = Shadow(
                    color = if (victory) HoldemColors.Gold else Color(0xFF7A0000),
                    blurRadius = if (victory) 26f else 18f,
                ),
            ),
            modifier = Modifier
                .offset(y = titleOffset)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = shake.value * density.density
                    alpha = stamp.value
                },
        )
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
            text = if (ui.humanBusted) stringResource(R.string.table_busted_title) else stringResource(R.string.table_game_over),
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
                    label = stringResource(R.string.table_back_to_lobby),
                    primary = true,
                    modifier = Modifier.weight(1f),
                    onClick = onLeave,
                )
            } else {
                EndButton(
                    label = stringResource(R.string.table_back_to_lobby),
                    primary = false,
                    modifier = Modifier.weight(1f),
                    onClick = onLeave,
                )
                EndButton(
                    label = if (ui.humanBusted) {
                        stringResource(R.string.table_rebuy, CardUtil.formatChips(ui.config.startingChips))
                    } else {
                        stringResource(R.string.table_play_again)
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
