package com.hfq.holdem.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.hfq.holdem.R
import com.hfq.holdem.engine.CardUtil
import com.hfq.holdem.ui.table3d.CameraController
import com.hfq.holdem.ui.table3d.CardHit
import com.hfq.holdem.ui.table3d.PlayerSnap
import com.hfq.holdem.ui.table3d.PokerGLView
import com.hfq.holdem.ui.table3d.ScreenPoint
import com.hfq.holdem.ui.table3d.Table3DScene
import com.hfq.holdem.ui.table3d.TableCamera
import com.hfq.holdem.ui.table3d.TableGeometry
import com.hfq.holdem.ui.table3d.TableUiSnapshot
import com.hfq.holdem.ui.table3d.projectWorld
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

private fun buildSnapshot(ui: GameUi, winnerCards: Set<Int>): TableUiSnapshot = TableUiSnapshot(
    handNumber = ui.handNumber,
    humanSeat = ui.players.firstOrNull { it.isHuman }?.seat ?: 0,
    players = ui.players.map {
        PlayerSnap(
            seat = it.seat,
            hole = it.hole.take(2),
            faceUp = it.faceUp,
            folded = it.folded,
            inHand = it.inHand,
            chips = it.chips,
            totalCommitted = it.totalCommitted,
            winAmount = it.winAmount,
        )
    },
    board = ui.board,
    pot = ui.pot,
    potChipStack = ui.potChipStack,
    chipFlights = ui.chipFlights,
    smallBlind = ui.config.smallBlind,
    maxChip = ui.config.maxChip,
    showdown = ui.showdown,
    spectating = ui.spectating,
    multiplayer = ui.multiplayer,
    winnerCards = winnerCards,
)

/**
 * 座位头像/信息层的位置：以该座位筹码堆的投影为基准，再沿「屏幕上的桌外方向」
 * 外移固定屏幕距离（[outwardOffsetPx]），不再用固定的外圈椭圆，避免左右下方头像飘得太远。
 */
internal fun projectSeatOverlay(
    camera: CameraController,
    seat: Int,
    count: Int,
    widthPx: Float,
    heightPx: Float,
    outwardOffsetPx: Float = 0f,
): ScreenPoint {
    val pose = camera.poseState.value
    val vp = TableCamera.build(pose, widthPx / heightPx.coerceAtLeast(1f)).viewProj
    val stack = TableGeometry.seatStackAnchor(seat, count, 2)
    val base = projectWorld(vp, stack.x, 0.12f, stack.z)
    if (outwardOffsetPx <= 0f) return base
    val a = TableGeometry.seatAngle(seat, count)
    val outWorld = projectWorld(
        vp,
        stack.x + cos(a) * 0.8f,
        0.12f,
        stack.z + sin(a) * 0.8f,
    )
    val dx = (outWorld.nx - base.nx) * widthPx
    val dy = (outWorld.ny - base.ny) * heightPx
    val len = hypot(dx.toDouble(), dy.toDouble()).toFloat().coerceAtLeast(0.001f)
    val ux = dx / len
    val uy = dy / len
    return ScreenPoint(
        nx = base.nx + ux * outwardOffsetPx / widthPx.coerceAtLeast(1f),
        ny = base.ny + uy * outwardOffsetPx / heightPx.coerceAtLeast(1f),
        depth = base.depth,
        visible = base.visible,
    )
}

/**
 * 3D 牌桌层：GL 牌桌/筹码/扑克 + 跟随 3D 投影的座位信息、底池数字和中央消息。
 */
@Composable
internal fun PokerTable3DLayer(
    ui: GameUi,
    camera: CameraController,
    widthPx: Float,
    heightPx: Float,
    winnerCards: Set<Int>,
    onBotTalk: (Int) -> Unit,
    onShowProfile: () -> Unit,
    onFlyingChanged: (Boolean) -> Unit,
    onCardTap: (CardHit) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val glView = remember(context, camera) { PokerGLView(context, camera) }
    val lifecycleOwner = LocalLifecycleOwner.current
    val latestFlying by rememberUpdatedState(onFlyingChanged)
    val latestCardTap by rememberUpdatedState(onCardTap)

    DisposableEffect(lifecycleOwner, glView) {
        glView.onFlyingChanged = { latestFlying(it) }
        glView.onCardTap = { latestCardTap(it) }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> glView.onResume()
                Lifecycle.Event.ON_PAUSE -> glView.onPause()
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            glView.onFlyingChanged = null
            glView.onCardTap = null
            glView.onPause()
        }
    }

    Box(modifier.fillMaxSize()) {
        AndroidView(
            factory = { glView },
            update = { view ->
                view.onFlyingChanged = { latestFlying(it) }
                view.updateSnapshot(buildSnapshot(ui, winnerCards))
            },
            modifier = Modifier.fillMaxSize(),
        )

        val seatCount = ui.players.size.coerceAtLeast(1)
        val seatScale = when {
            seatCount >= 8 -> 0.90f
            seatCount >= 6 -> 0.95f
            else -> 1f
        }
        val overlayOffsetPx = with(LocalDensity.current) { 46.dp.toPx() }
        ui.players.forEach { player ->
            key(player.seat) {
                Box(
                    modifier = Modifier
                        .wrapContentSize(Alignment.TopStart)
                        .graphicsLayer {
                            val sp = projectSeatOverlay(
                                camera,
                                player.seat,
                                seatCount,
                                widthPx,
                                heightPx,
                                overlayOffsetPx,
                            )
                            if (sp.visible) {
                                translationX = (sp.nx * widthPx - size.width / 2f)
                                    .coerceIn(4f, (widthPx - size.width - 4f).coerceAtLeast(4f))
                                translationY = (sp.ny * heightPx - size.height / 2f)
                                    .coerceIn(4f, (heightPx - size.height - 4f).coerceAtLeast(4f))
                                alpha = 1f
                            } else {
                                // 放大到座位投影出屏后移走，避免透明座位挡住拖动/点击
                                translationX = -10000f
                                translationY = -10000f
                                alpha = 0f
                            }
                            scaleX = seatScale
                            scaleY = seatScale
                            transformOrigin = TransformOrigin.Center
                        },
                ) {
                    Seat3DView(
                        player = player,
                        ui = ui,
                        onBotTalk = onBotTalk,
                        onShowProfile = onShowProfile,
                    )
                }
            }
        }

        Center3DPanel(ui = ui, camera = camera, widthPx = widthPx, heightPx = heightPx)
    }
}

@Composable
private fun Center3DPanel(
    ui: GameUi,
    camera: CameraController,
    widthPx: Float,
    heightPx: Float,
) {
    val potScale = remember { Animatable(1f) }
    val potValue = remember { Animatable(ui.pot.toFloat()) }
    LaunchedEffect(ui.pot) {
        potScale.snapTo(1.12f)
        potScale.animateTo(1f, tween(200))
    }
    LaunchedEffect(ui.pot) {
        potValue.animateTo(ui.pot.toFloat(), tween(500))
    }

    if (ui.pot > 0) {
        Box(
            modifier = Modifier
                .wrapContentSize(Alignment.TopStart)
                .graphicsLayer {
                    val pose = camera.poseState.value
                    val vp = TableCamera.build(pose, widthPx / heightPx.coerceAtLeast(1f)).viewProj
                    val sp = projectWorld(vp, 0f, 0.92f, TableGeometry.POT_CZ + 0.04f)
                    translationX = (sp.nx * widthPx - size.width / 2f)
                        .coerceIn(4f, (widthPx - size.width - 4f).coerceAtLeast(4f))
                    translationY = (sp.ny * heightPx - size.height / 2f)
                        .coerceIn(4f, (heightPx - size.height - 4f).coerceAtLeast(4f))
                    alpha = if (sp.visible) 1f else 0f
                },
        ) {
            Text(
                text = CardUtil.formatChips(potValue.value.roundToInt()),
                color = HoldemColors.Gold,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .background(Color(0xCC040D09), RoundedCornerShape(50))
                    .border(0.8.dp, Color(0x55EBCB83), RoundedCornerShape(50))
                    .padding(horizontal = 8.dp, vertical = 1.5.dp)
                    .graphicsLayer {
                        scaleX = potScale.value
                        scaleY = potScale.value
                        transformOrigin = TransformOrigin.Center
                    },
            )
        }
    }

    if (ui.message.isNotEmpty()) {
        Box(
            modifier = Modifier
                .wrapContentSize(Alignment.TopStart)
                .graphicsLayer {
                    val pose = camera.poseState.value
                    val vp = TableCamera.build(pose, widthPx / heightPx.coerceAtLeast(1f)).viewProj
                    val sp = projectWorld(vp, 0f, 0.04f, 1.18f)
                    translationX = (sp.nx * widthPx - size.width / 2f)
                        .coerceIn(4f, (widthPx - size.width - 4f).coerceAtLeast(4f))
                    translationY = (sp.ny * heightPx - size.height / 2f)
                        .coerceIn(4f, (heightPx - size.height - 4f).coerceAtLeast(4f))
                    alpha = if (sp.visible) 1f else 0f
                },
        ) {
            Text(
                text = ui.message,
                color = HoldemColors.TextSecondary,
                fontSize = 11.sp,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.width(236.dp),
            )
        }
    }
}

@Composable
private fun Seat3DView(
    player: PlayerUi,
    ui: GameUi,
    onBotTalk: (Int) -> Unit,
    onShowProfile: () -> Unit,
) {
    val infinite = rememberInfiniteTransition(label = "seat3d")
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
    val seatW = 84.dp
    val avatarSize = if (big) 34.dp else 30.dp
    val avatarColors = listOf(
        Color(0xFF2A4A3C),
        Color(0xFF3B3048),
        Color(0xFF44331F),
        Color(0xFF243B4C),
        Color(0xFF4A2B2B),
    )
    val avatarBg = if (player.isHuman) {
        HoldemColors.Gold.copy(alpha = 0.22f)
    } else {
        avatarColors[player.seat % avatarColors.size]
    }
    val ringColor = when {
        player.isTurn -> HoldemColors.Gold.copy(alpha = pulse)
        isWinner -> HoldemColors.Gold.copy(alpha = 0.8f)
        else -> Color(0x33FFFFFF)
    }
    val canTalk = ui.trashTalkEnabled && (ui.isHumanTurn || ui.handOver)
    val isSpeaking = ui.speechBusySeat == player.seat
    // 结算显示净胜筹码：奖池收入 - 本手投入，而不是把退回的本金也算成盈利
    val netWin = (player.winAmount - player.totalCommitted).coerceAtLeast(0)
    val status = when {
        isSpeaking -> stringResource(R.string.table_typing)
        player.out -> stringResource(R.string.table_out)
        ui.showdown && player.handName != null ->
            if (player.winAmount > 0) {
                "+${CardUtil.formatChips(netWin)} · ${player.handName}"
            } else {
                player.handName
            }
        player.winAmount > 0 -> "+${CardUtil.formatChips(netWin)}"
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
    val winRate: Double? = if (player.isHuman) {
        ui.winRate
    } else if (ui.spectating && !ui.multiplayer && player.inHand && !player.folded) {
        ui.spectateWinRates[player.seat]?.takeIf { it > 0 }?.div(100.0)
    } else {
        null
    }
    val winRateCompact = !player.isHuman
    val avatarClick: (() -> Unit)? = when {
        player.isHuman -> onShowProfile
        canTalk -> { { onBotTalk(player.seat) } }
        else -> null
    }

    Box(modifier = Modifier.width(seatW)) {
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .widthIn(min = 54.dp, max = seatW)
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
                .padding(horizontal = 4.dp, vertical = 2.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                Modifier
                    .size(avatarSize)
                    .clip(CircleShape)
                    .background(avatarBg)
                    .border(if (player.isTurn) 2.dp else 1.dp, ringColor, CircleShape)
                    .then(
                        if (avatarClick != null) Modifier.clickable(onClick = avatarClick) else Modifier,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(player.avatar, fontSize = if (big) 17.sp else 15.sp)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (player.isDealer) {
                    Box(
                        Modifier
                            .size(12.dp)
                            .clip(CircleShape)
                            .background(HoldemColors.Gold)
                            .border(1.dp, HoldemColors.GoldDeep, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "D",
                            color = Color(0xFF231704),
                            fontSize = 7.5.sp,
                            lineHeight = 8.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Spacer(Modifier.width(2.dp))
                }
                Text(
                    text = player.name,
                    color = if (player.isHuman) HoldemColors.Gold else HoldemColors.TextPrimary,
                    fontSize = if (big) 10.5.sp else 9.5.sp,
                    lineHeight = 11.sp,
                    fontWeight = if (player.isHuman) FontWeight.Bold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 56.dp),
                )
            }
            Text(
                text = CardUtil.formatChips(player.chips),
                color = HoldemColors.Gold.copy(alpha = 0.95f),
                fontSize = if (big) 11.sp else 10.sp,
                lineHeight = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
            if (status.isNotEmpty()) {
                Text(
                    text = status,
                    color = statusColor,
                    fontSize = if (big) 8.5.sp else 8.sp,
                    lineHeight = 9.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        // 难度徽章叠加在头像右下角
        player.difficulty?.let { difficulty ->
            DifficultyBadge(
                difficulty = difficulty,
                size = if (big) 14.dp else 12.dp,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .offset(x = avatarSize / 2 - 10.dp, y = avatarSize - 12.dp),
            )
        }
        if (player.out) {
            BustedStamp(
                big = big,
                size = avatarSize,
                animate = justBecameOut,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .offset(y = 2.dp),
            )
        }
        if (winRate != null && !winRateCompact) {
            WinRateChip(
                rate = winRate,
                compact = false,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .offset(y = (-20).dp),
            )
        }
        if (winRate != null && winRateCompact) {
            WinRateChip(
                rate = winRate,
                compact = true,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .offset(y = 10.dp),
            )
        }
    }
}
