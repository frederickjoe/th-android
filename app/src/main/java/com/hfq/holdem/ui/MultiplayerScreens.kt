package com.hfq.holdem.ui

import android.Manifest
import android.content.Context
import android.location.LocationManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hfq.holdem.MultiplayerViewModel
import com.hfq.holdem.R
import com.hfq.holdem.i18n.PlayerNames
import com.hfq.holdem.engine.CardUtil
import com.hfq.holdem.engine.Difficulty
import com.hfq.holdem.net.MpSeatUi
import com.hfq.holdem.net.P2pRoom

/**
 * 联机主页：创建房间（房主）/ 加入房间（搜索 WiFi Direct 房间）两个标签。
 */
@Composable
fun MultiplayerHomeScreen(
    vm: MultiplayerViewModel,
    onBack: () -> Unit,
) {
    val chipOptions = listOf(500, 1000, 2000, 5000)
    val blindOptions = listOf(10, 20, 50, 100)
    val context = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember { context.getSharedPreferences("holdem_lobby", Context.MODE_PRIVATE) }
    val nickname = remember {
        val saved = prefs.getString("nickname", null)
        val name = PlayerNames.resolveSaved(saved)
        if (name != saved) prefs.edit().putString("nickname", name).apply()
        name
    }

    var tab by rememberSaveable { mutableStateOf(0) } // 0 创建 1 加入
    var roomName by rememberSaveable {
        mutableStateOf(prefs.getString("mp_room_name", "") ?: "")
    }
    var seats by rememberSaveable {
        mutableStateOf(prefs.getInt("mp_seats", 6).coerceIn(2, 9))
    }
    var bots by rememberSaveable {
        mutableStateOf(prefs.getInt("mp_bots", 2).coerceIn(0, 8))
    }
    var chips by rememberSaveable {
        mutableStateOf(prefs.getInt("mp_chips", 1000).takeIf { it in chipOptions } ?: 1000)
    }
    var blindBig by rememberSaveable {
        mutableStateOf(prefs.getInt("mp_blind", 20).takeIf { it in blindOptions } ?: 20)
    }
    var difficultyName by rememberSaveable {
        val saved = prefs.getString("mp_difficulty", null)
        mutableStateOf(
            if (Difficulty.values().any { it.name == saved }) saved else Difficulty.NORMAL.name,
        )
    }
    val difficulty = Difficulty.values().firstOrNull { it.name == difficultyName } ?: Difficulty.NORMAL
    val rooms by vm.rooms.collectAsState()
    val peers by vm.peers.collectAsState()
    val error by vm.error.collectAsState()

    // 房间广播 + 裸设备合并：DNS-SD 收不到时，对方手机也会以设备名出现，同样可点。
    val joinEntries = remember(rooms, peers) {
        val seen = mutableSetOf<String>()
        buildList {
            rooms.forEach { r ->
                if (seen.add(r.deviceAddress)) {
                    add(Triple(r.deviceAddress, r.roomName, context.getString(R.string.mp_host_room_line, r.hostName, r.humansJoined + r.bots, r.seats)))
                }
            }
            peers.forEach { p ->
                if (seen.add(p.deviceAddress)) {
                    add(Triple(p.deviceAddress, p.deviceName, context.getString(R.string.mp_wifi_devices)))
                }
            }
        }
    }

    BackHandler {
        if (vm.phase.value != com.hfq.holdem.net.MpPhase.LOBBY) {
            vm.cancelWaiting()
        } else {
            vm.stopScanning()
        }
        onBack()
    }

    // 加入页停留时每 8 秒续一轮扫描：新房间尽快出现，过期房间被清掉。
    LaunchedEffect(tab) {
        while (tab == 1) {
            vm.refreshRooms()
            kotlinx.coroutines.delay(8000)
        }
    }

    // 加入房间需要定位权限（系统要求），Android 13+ 还要「附近设备」。
    var locationEnabled by remember {
        mutableStateOf(isLocationOn(context))
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        locationEnabled = isLocationOn(context)
        if (grants.values.all { it }) {
            vm.startDiscovery()
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF0A2117), HoldemColors.Background, Color(0xFF040C08)),
                ),
            ),
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .statusBarsPadding()
                .padding(horizontal = 22.dp)
                .padding(bottom = 40.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(12.dp))
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.common_back),
                    color = HoldemColors.Gold,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(9.dp))
                        .clickable {
                            if (vm.phase.value != com.hfq.holdem.net.MpPhase.LOBBY) {
                                vm.cancelWaiting()
                            } else {
                                vm.stopScanning()
                            }
                            onBack()
                        }
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = stringResource(R.string.mp_title),
                    color = HoldemColors.Gold,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 3.sp,
                )
                Spacer(Modifier.weight(1f))
                Spacer(Modifier.width(52.dp))
            }

            Spacer(Modifier.height(14.dp))

            // 标签切换
            Row(
                Modifier
                    .fillMaxWidth()
                    .widthIn(max = 460.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(HoldemColors.Panel.copy(alpha = 0.9f))
                    .border(1.dp, Color(0x33EBCB83), RoundedCornerShape(13.dp))
                    .padding(4.dp),
            ) {
                listOf(
                    stringResource(R.string.mp_create_room),
                    stringResource(R.string.mp_join_room),
                ).forEachIndexed { index, label ->
                    val selected = tab == index
                    Box(
                        Modifier
                            .weight(1f)
                            .height(38.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (selected) HoldemColors.Gold else Color.Transparent)
                            .clickable { tab = index },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            color = if (selected) Color(0xFF2B1E06) else HoldemColors.TextPrimary,
                            fontSize = 14.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                        )
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            error?.let { msg ->
                Box(
                    Modifier
                        .fillMaxWidth()
                        .widthIn(max = 460.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0x33B3261E))
                        .border(1.dp, Color(0x66B3261E), RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Text(text = msg, color = Color(0xFFFFB4AB), fontSize = 12.sp)
                }
                Spacer(Modifier.height(10.dp))
            }

            if (tab == 0) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .widthIn(max = 460.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .background(HoldemColors.Panel.copy(alpha = 0.94f))
                        .border(1.dp, Color(0x33EBCB83), RoundedCornerShape(22.dp))
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(text = stringResource(R.string.mp_room_name), color = HoldemColors.Gold, fontSize = 11.sp, letterSpacing = 1.5.sp, fontWeight = FontWeight.SemiBold)
                    BasicTextField(
                        value = roomName,
                        onValueChange = { input ->
                            if (input.length <= 16 && !input.contains('\n')) roomName = input
                        },
                        singleLine = true,
                        textStyle = TextStyle(
                            color = HoldemColors.TextPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                        ),
                        cursorBrush = androidx.compose.ui.graphics.SolidColor(HoldemColors.Gold),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(HoldemColors.PanelLight)
                            .border(1.dp, Color(0x22FFFFFF), RoundedCornerShape(10.dp))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        decorationBox = { innerTextField ->
                            Box(contentAlignment = Alignment.CenterStart) {
                                if (roomName.isEmpty()) {
                                    Text(
                                        text = stringResource(R.string.mp_room_name_value, nickname),
                                        color = HoldemColors.TextSecondary.copy(alpha = 0.6f),
                                        fontSize = 13.sp,
                                    )
                                }
                                innerTextField()
                            }
                        },
                    )

                    SectionLabelMp(stringResource(R.string.mp_seats))
                    StepRowMp(
                        value = seats,
                        text = stringResource(R.string.mp_seats_value, seats),
                        onMinus = {
                            if (seats > 2) {
                                seats--
                                if (bots > seats - 1) bots = seats - 1
                            }
                        },
                        onPlus = { if (seats < 9) seats++ },
                    )
                    SectionLabelMp(stringResource(R.string.mp_bots))
                    StepRowMp(
                        value = bots,
                        text = stringResource(R.string.mp_bots_value, bots),
                        onMinus = { if (bots > 0) bots-- },
                        onPlus = { if (bots < seats - 1) bots++ },
                    )
                    Text(
                        text = stringResource(R.string.mp_seats_left, seats - 1 - bots),
                        color = HoldemColors.TextSecondary,
                        fontSize = 10.sp,
                        modifier = Modifier.padding(start = 2.dp),
                    )

                    SectionLabelMp(stringResource(R.string.mp_starting_chips))
                    OptionRowMp(chipOptions, chips, { CardUtil.formatChips(it) }) { chips = it }
                    SectionLabelMp(stringResource(R.string.mp_blinds))
                    OptionRowMp(blindOptions, blindBig, { "${it / 2}/$it" }) { blindBig = it }
                    SectionLabelMp(stringResource(R.string.mp_bot_difficulty))
                    OptionRowMp(
                        Difficulty.values().toList(),
                        difficulty,
                        { context.getString(it.labelRes) },
                    ) { difficultyName = it.name }

                    Spacer(Modifier.height(6.dp))
                    GoldButton(stringResource(R.string.mp_create_wait)) {
                        val finalName = roomName.trim().ifBlank { context.getString(R.string.mp_room_name_value, nickname) }
                        prefs.edit()
                            .putString("mp_room_name", finalName)
                            .putInt("mp_seats", seats)
                            .putInt("mp_bots", bots)
                            .putInt("mp_chips", chips)
                            .putInt("mp_blind", blindBig)
                            .putString("mp_difficulty", difficulty.name)
                            .apply()
                        vm.createRoom(
                            roomName = finalName,
                            name = nickname.ifBlank { PlayerNames.random() },
                            avatar = prefs.getString("avatar", "😎") ?: "😎",
                            seats = seats,
                            bots = bots,
                            chips = chips,
                            bigBlind = blindBig,
                            difficulty = difficulty,
                        )
                    }
                    Text(
                        text = stringResource(R.string.mp_nearby_hint),
                        color = HoldemColors.TextSecondary.copy(alpha = 0.8f),
                        fontSize = 10.sp,
                    )
                }
            } else {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .widthIn(max = 460.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .background(HoldemColors.Panel.copy(alpha = 0.94f))
                        .border(1.dp, Color(0x33EBCB83), RoundedCornerShape(22.dp))
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (!locationEnabled) {
                        Text(
                            text = stringResource(R.string.mp_location_warning),
                            color = Color(0xFFFFD54F),
                            fontSize = 12.sp,
                        )
                    }
                    GoldButton(stringResource(R.string.mp_search_nearby)) {
                        val permissions = buildList {
                            add(Manifest.permission.ACCESS_FINE_LOCATION)
                            if (Build.VERSION.SDK_INT >= 33) {
                                add(Manifest.permission.NEARBY_WIFI_DEVICES)
                            }
                        }
                        permissionLauncher.launch(permissions.toTypedArray())
                    }
                    Text(
                        text = stringResource(R.string.mp_search_hint),
                        color = HoldemColors.TextSecondary.copy(alpha = 0.8f),
                        fontSize = 10.sp,
                    )

                    if (joinEntries.isEmpty()) {
                        Text(
                            text = stringResource(R.string.mp_no_rooms),
                            color = HoldemColors.TextSecondary,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(vertical = 10.dp),
                        )
                    } else {
                        joinEntries.forEach { (addr, title, subtitle) ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(HoldemColors.PanelLight)
                                    .border(1.dp, Color(0x22FFFFFF), RoundedCornerShape(12.dp))
                                    .clickable { vm.joinRoom(addr) }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(text = "🃏", fontSize = 20.sp)
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = title,
                                        color = HoldemColors.TextPrimary,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Text(
                                        text = subtitle,
                                        color = HoldemColors.TextSecondary,
                                        fontSize = 11.sp,
                                    )
                                }
                                Text(
                                    text = stringResource(R.string.mp_join),
                                    color = HoldemColors.Gold,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun MpWaitingScreen(
    vm: MultiplayerViewModel,
    onBack: () -> Unit,
) {
    val roomName by vm.roomName.collectAsState()
    val seatList by vm.seatList.collectAsState()
    val error by vm.error.collectAsState()
    val isHost = vm.phase.value == com.hfq.holdem.net.MpPhase.HOST_WAITING
    val humans = seatList.count { !it.isBot }

    BackHandler {
        vm.cancelWaiting()
        onBack()
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF0A2117), HoldemColors.Background, Color(0xFF040C08)),
                ),
            ),
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .statusBarsPadding()
                .padding(horizontal = 22.dp)
                .padding(bottom = 40.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(12.dp))
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.mp_leave),
                    color = HoldemColors.Gold,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(9.dp))
                        .clickable {
                            vm.cancelWaiting()
                            onBack()
                        }
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = roomName.ifBlank { stringResource(R.string.mp_room_title) },
                    color = HoldemColors.Gold,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 2.sp,
                )
                Spacer(Modifier.weight(1f))
                Spacer(Modifier.width(44.dp))
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = if (isHost) stringResource(R.string.mp_waiting_friends) else stringResource(R.string.mp_joined_waiting),
                color = HoldemColors.TextSecondary,
                fontSize = 12.sp,
            )

            Spacer(Modifier.height(18.dp))

            Column(
                Modifier
                    .fillMaxWidth()
                    .widthIn(max = 460.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(HoldemColors.Panel.copy(alpha = 0.94f))
                    .border(1.dp, Color(0x33EBCB83), RoundedCornerShape(22.dp))
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                error?.let { msg ->
                    Text(text = msg, color = Color(0xFFFFB4AB), fontSize = 12.sp)
                }
                seatList.forEach { s ->
                    SeatRowMp(s)
                }
                if (seatList.none { it.isBot } && isHost) {
                    Text(
                        text = stringResource(R.string.mp_need_players_hint),
                        color = HoldemColors.TextSecondary,
                        fontSize = 11.sp,
                    )
                }
            }
        }

        if (isHost) {
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(listOf(Color.Transparent, Color(0xFF040C08))),
                    )
                    .navigationBarsPadding()
                    .padding(horizontal = 22.dp)
                    .padding(top = 12.dp, bottom = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                GoldButton(
                    if (humans >= 2) stringResource(R.string.mp_start_game_players, humans)
                    else stringResource(R.string.mp_start_game),
                ) {
                    vm.hostStartGame()
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.mp_room_closes_hint),
                    color = HoldemColors.TextSecondary.copy(alpha = 0.8f),
                    fontSize = 9.sp,
                )
            }
        }
    }
}

@Composable
private fun SeatRowMp(s: MpSeatUi) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(HoldemColors.PanelLight)
            .border(
                1.dp,
                if (s.isMe) HoldemColors.Gold.copy(alpha = 0.6f) else Color(0x22FFFFFF),
                RoundedCornerShape(12.dp),
            )
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = s.avatar, fontSize = 20.sp)
        Spacer(Modifier.width(10.dp))
        Text(
            text = s.name,
            color = HoldemColors.TextPrimary,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
        // 多个标签（房主/机器人/我）之间留 6dp 间距，避免贴在一起。
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (s.isHost) TagMp(stringResource(R.string.common_host), HoldemColors.Gold)
            if (s.isBot) TagMp(stringResource(R.string.common_robot), Color(0xFF90A4AE))
            if (s.isMe) TagMp(stringResource(R.string.mp_me), Color(0xFF66BB6A))
        }
    }
}

@Composable
private fun TagMp(text: String, color: Color) {
    Box(
        Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(color.copy(alpha = 0.16f))
            .border(1.dp, color.copy(alpha = 0.5f), RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(text = text, color = color, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun SectionLabelMp(text: String) {
    Text(
        text = text,
        color = HoldemColors.Gold,
        fontSize = 11.sp,
        letterSpacing = 1.5.sp,
        fontWeight = FontWeight.SemiBold,
    )
}

@Composable
private fun StepRowMp(
    value: Int,
    text: String,
    onMinus: () -> Unit,
    onPlus: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = text,
            color = HoldemColors.TextPrimary,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
        StepButtonMp("−", enabled = true, onClick = onMinus)
        Text(
            text = value.toString(),
            color = HoldemColors.TextPrimary,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(44.dp),
        )
        StepButtonMp("+", enabled = true, onClick = onPlus)
    }
}

@Composable
private fun StepButtonMp(label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(30.dp)
            .clip(CircleShape)
            .background(HoldemColors.PanelLight)
            .border(1.dp, Color(0x1FFFFFFF), CircleShape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (enabled) HoldemColors.TextPrimary else HoldemColors.TextSecondary.copy(alpha = 0.3f),
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun <T> OptionRowMp(
    options: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { option ->
            val isSelected = option == selected
            Box(
                Modifier
                    .weight(1f)
                    .height(36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (isSelected) HoldemColors.Gold else HoldemColors.PanelLight)
                    .border(
                        1.dp,
                        if (isSelected) Color.Transparent else Color(0x14FFFFFF),
                        RoundedCornerShape(10.dp),
                    )
                    .clickable { onSelect(option) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label(option),
                    color = if (isSelected) Color(0xFF2B1E06) else HoldemColors.TextPrimary,
                    fontSize = 12.sp,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                )
            }
        }
    }
}

@Composable
private fun GoldButton(text: String, onClick: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(50.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(
                Brush.horizontalGradient(
                    listOf(Color(0xFFF2DCA2), HoldemColors.Gold, Color(0xFFC8A24C)),
                ),
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = Color(0xFF231704),
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.5.sp,
        )
    }
}

private fun isLocationOn(context: Context): Boolean {
    val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
    return lm?.let {
        runCatching { it.isProviderEnabled(LocationManager.GPS_PROVIDER) || it.isProviderEnabled(LocationManager.NETWORK_PROVIDER) }
            .getOrDefault(false)
    } ?: false
}
