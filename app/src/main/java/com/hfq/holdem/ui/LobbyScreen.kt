package com.hfq.holdem.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hfq.holdem.R
import com.hfq.holdem.career.Achievement
import com.hfq.holdem.career.CareerStats
import com.hfq.holdem.i18n.PlayerNames
import com.hfq.holdem.engine.CardUtil
import com.hfq.holdem.engine.ChipDenominations
import com.hfq.holdem.engine.Difficulty
import com.hfq.holdem.engine.RoomConfig
import com.hfq.holdem.llm.LlmConfig
import com.hfq.holdem.llm.ThinkingMode

@Composable
fun LobbyScreen(
    initial: RoomConfig,
    onStart: (RoomConfig) -> Unit,
    onMultiplayer: () -> Unit = {},
    career: CareerStats = CareerStats(),
) {
    val chipOptions = listOf(500, 1000, 2000, 5000)
    val blindOptions = listOf(10, 20, 50, 100)
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("holdem_lobby", Context.MODE_PRIVATE) }

    var playerCount by rememberSaveable {
        mutableStateOf(prefs.getInt("room_player_count", initial.playerCount).coerceIn(2, 9))
    }
    var chips by rememberSaveable {
        mutableStateOf(
            prefs.getInt("room_starting_chips", initial.startingChips)
                .takeIf { it in chipOptions } ?: initial.startingChips,
        )
    }
    var blindBig by rememberSaveable {
        mutableStateOf(
            prefs.getInt("room_big_blind", initial.bigBlind)
                .takeIf { it in blindOptions } ?: initial.bigBlind,
        )
    }
    var difficultyName by rememberSaveable {
        val saved = prefs.getString("room_difficulty", null)
        mutableStateOf(
            if (Difficulty.values().any { it.name == saved }) saved else initial.difficulty.name,
        )
    }
    val difficulty = Difficulty.values().firstOrNull { it.name == difficultyName } ?: Difficulty.NORMAL
    var customDifficulty by rememberSaveable {
        mutableStateOf(prefs.getBoolean("room_difficulty_custom", false))
    }
    var customBotsRaw by rememberSaveable {
        mutableStateOf(prefs.getString("room_bot_difficulties", "").orEmpty())
    }
    val botCount = (playerCount - 1).coerceAtLeast(1)
    val customBotDifficulties: List<Difficulty> = remember(customBotsRaw, botCount, difficulty) {
        val parsed = customBotsRaw.split(',').mapNotNull { name ->
            Difficulty.values().firstOrNull { it.name == name.trim() }
        }
        List(botCount) { index -> parsed.getOrNull(index) ?: difficulty }
    }

    var nickname by rememberSaveable {
        val saved = prefs.getString("nickname", null)
        val name = PlayerNames.resolveSaved(saved)
        if (name != saved) prefs.edit().putString("nickname", name).apply()
        mutableStateOf(name)
    }
    var avatar by rememberSaveable {
        mutableStateOf(prefs.getString("avatar", initial.playerAvatar) ?: initial.playerAvatar)
    }
    var showAvatarPicker by remember { mutableStateOf(false) }
    var showLlmSettings by remember { mutableStateOf(false) }
    var showCareer by remember { mutableStateOf(false) }
    var llmConfig by remember {
        mutableStateOf(
            LlmConfig(
                baseUrl = prefs.getString("llm_base_url", "").orEmpty(),
                apiKey = prefs.getString("llm_api_key", "").orEmpty(),
                model = prefs.getString("llm_model", "").orEmpty(),
                thinkingEnabled = prefs.getBoolean("llm_thinking_enabled", false),
                thinkingMode = ThinkingMode.fromId(prefs.getString("llm_thinking_mode", null)),
            ),
        )
    }
    var trashTalkEnabled by remember {
        mutableStateOf(prefs.getBoolean("llm_trash_talk", llmConfig.isConfigured))
    }
    var showWinRate by remember {
        mutableStateOf(prefs.getBoolean("show_win_rate", true))
    }
    var timeMachineEnabled by remember {
        mutableStateOf(prefs.getBoolean("time_machine_enabled", false))
    }
    val avatarOptions = listOf(
        "😀", "😃", "😄", "😁", "😆", "😅", "😂", "🤣", "😊", "😇", "🙂", "😉",
        "😌", "😍", "🥰", "😘", "😋", "😎", "🤩", "🥳", "😏", "😒", "😞", "😔",
        "😢", "😭", "😤", "😠", "😡", "🤯", "😳", "🥺", "😱", "😨", "🤔", "🤗",
        "🐶", "🐱", "🐭", "🐹", "🐰", "🦊", "🐻", "🐼", "🐨", "🐯", "🦁", "🐮",
        "🐷", "🐸", "🐵", "🐒", "🐔", "🐧", "🐦", "🦆", "🦅", "🦉", "🦇", "🐺",
        "🐗", "🐴", "🦄", "🐝", "🦋", "🐌", "🐢", "🐍", "🦎", "🐙", "🦑", "🦀",
        "🐡", "🐬", "🐳", "🦈", "🐊", "🦓", "🦍", "🐘", "🦒", "🦘", "🐪", "🦔",
        "🦥", "🦦", "👻", "💀", "👽", "👾", "🤖", "🎃", "🐲", "🐉", "🧚", "🧜",
        "🧞", "🧟", "🦖", "🦕",
    )

    Box(
        Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF0A2117), HoldemColors.Background, Color(0xFF040C08)),
                ),
            ),
    ) {
        Text(
            text = "\u2660",
            color = Color(0x08FFFFFF),
            fontSize = 420.sp,
            modifier = Modifier.align(Alignment.Center).rotate(-12f),
        )

        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .statusBarsPadding()
                .padding(horizontal = 22.dp)
                // 底部固定区（开始 + 联机 + 说明 + 导航栏）留足余量，
                // 展开自定义难度时最后一行也能完整滚到按钮上方。
                .padding(bottom = 180.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(10.dp))

            Box(Modifier.width(150.dp).height(92.dp)) {
                PlayingCard(
                    card = CardUtil.card(14, CardUtil.SPADE),
                    faceUp = true,
                    width = 58.dp,
                    highlighted = true,
                    modifier = Modifier.align(Alignment.CenterStart).rotate(-13f),
                )
                PlayingCard(
                    card = CardUtil.card(13, CardUtil.HEART),
                    faceUp = true,
                    width = 58.dp,
                    modifier = Modifier.align(Alignment.CenterEnd).rotate(13f),
                )
            }

            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.lobby_title),
                color = HoldemColors.Gold,
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.Bold,
                fontSize = 30.sp,
                letterSpacing = 5.sp,
            )
            Text(
                text = stringResource(R.string.lobby_subtitle),
                color = HoldemColors.TextSecondary,
                fontSize = 11.sp,
                letterSpacing = 1.sp,
            )

            Spacer(Modifier.height(10.dp))
            // 战绩与成就入口：称号 + 成就进度，连胜时带火焰。
            Row(
                Modifier
                    .clip(RoundedCornerShape(11.dp))
                    .background(HoldemColors.Panel.copy(alpha = 0.92f))
                    .border(1.dp, Color(0x33EBCB83), RoundedCornerShape(11.dp))
                    .clickable { showCareer = true }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("\uD83C\uDFC6", fontSize = 12.sp)
                Spacer(Modifier.width(5.dp))
                Text(
                    text = stringResource(career.titleRes),
                    color = HoldemColors.Gold,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
                Spacer(Modifier.width(7.dp))
                Text(
                    text = stringResource(
                        R.string.career_progress,
                        career.unlockedCount,
                        Achievement.values().size,
                    ),
                    color = HoldemColors.TextSecondary,
                    fontSize = 10.sp,
                    maxLines = 1,
                )
                if (career.currentWinStreak >= 2) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "\uD83D\uDD25${career.currentWinStreak}",
                        fontSize = 10.sp,
                        maxLines = 1,
                    )
                }
                Spacer(Modifier.width(4.dp))
                Text(
                    text = "\u203A",
                    color = HoldemColors.Gold.copy(alpha = 0.75f),
                    fontSize = 13.sp,
                    maxLines = 1,
                )
            }

            Spacer(Modifier.height(12.dp))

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
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.lobby_nickname),
                        color = HoldemColors.Gold,
                        fontSize = 11.sp,
                        letterSpacing = 1.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.width(14.dp))
                    BasicTextField(
                        value = nickname,
                        onValueChange = { input ->
                            if (input.length <= 12 && !input.contains('\n')) nickname = input
                        },
                        singleLine = true,
                        textStyle = TextStyle(
                            color = HoldemColors.TextPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                        ),
                        cursorBrush = SolidColor(HoldemColors.Gold),
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(HoldemColors.PanelLight)
                            .border(1.dp, Color(0x22FFFFFF), RoundedCornerShape(10.dp))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        decorationBox = { innerTextField ->
                            Box(contentAlignment = Alignment.CenterStart) {
                                if (nickname.isEmpty()) {
                                    Text(
                                        text = stringResource(R.string.lobby_nickname_hint),
                                        color = HoldemColors.TextSecondary.copy(alpha = 0.6f),
                                        fontSize = 13.sp,
                                    )
                                }
                                innerTextField()
                            }
                        },
                    )
                    Spacer(Modifier.width(8.dp))
                    Box(
                        Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(HoldemColors.PanelLight)
                            .border(1.dp, HoldemColors.Gold.copy(alpha = 0.65f), CircleShape)
                            .clickable { showAvatarPicker = true },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(avatar, fontSize = 19.sp)
                    }
                }

                SectionLabel(stringResource(R.string.lobby_table_size))
                PlayerCountRow(
                    count = playerCount,
                    onMinus = { if (playerCount > 2) playerCount-- },
                    onPlus = { if (playerCount < 9) playerCount++ },
                )

                SectionLabel(stringResource(R.string.lobby_starting_chips))
                OptionRow(
                    options = chipOptions,
                    selected = chips,
                    label = { CardUtil.formatChips(it) },
                    onSelect = { chips = it },
                )
                Spacer(Modifier.height(2.dp))

                SectionLabel(stringResource(R.string.lobby_blinds))
                OptionRow(
                    options = blindOptions,
                    selected = blindBig,
                    label = { "${it / 2}/$it" },
                    onSelect = { blindBig = it },
                )
                Spacer(Modifier.height(2.dp))

                SectionLabel(stringResource(R.string.lobby_bot_difficulty))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val options: List<Difficulty?> = Difficulty.values().toList() + listOf(null)
                    options.forEach { d ->
                        val selected = if (d == null) customDifficulty else !customDifficulty && d == difficulty
                        Box(
                            Modifier
                                .weight(1f)
                                .height(36.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (selected) HoldemColors.Gold else HoldemColors.PanelLight)
                                .border(
                                    1.dp,
                                    if (selected) Color.Transparent else Color(0x14FFFFFF),
                                    RoundedCornerShape(10.dp),
                                )
                                .clickable {
                                    if (d == null) {
                                        customDifficulty = true
                                    } else {
                                        customDifficulty = false
                                        difficultyName = d.name
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = if (d == null) {
                                    stringResource(R.string.difficulty_custom_label)
                                } else {
                                    stringResource(d.labelRes)
                                },
                                color = if (selected) Color(0xFF2B1E06) else HoldemColors.TextPrimary,
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                maxLines = 1,
                            )
                        }
                    }
                }
                Text(
                    text = if (customDifficulty) {
                        stringResource(R.string.difficulty_custom_desc)
                    } else {
                        stringResource(difficulty.descRes)
                    },
                    color = HoldemColors.TextSecondary,
                    fontSize = 10.sp,
                    modifier = Modifier.padding(start = 2.dp, top = 2.dp),
                )
                if (customDifficulty) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        repeat(botCount) { index ->
                            val current = customBotDifficulties.getOrElse(index) { difficulty }
                            Row(
                                modifier = Modifier.fillMaxWidth().height(28.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = stringResource(R.string.lobby_bot_seat, index + 1),
                                    color = HoldemColors.TextPrimary,
                                    fontSize = 11.sp,
                                    modifier = Modifier.weight(1f),
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                    Difficulty.values().forEach { d ->
                                        val selected = d == current
                                        Box(
                                            Modifier
                                                .width(58.dp)
                                                .height(28.dp)
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(
                                                    if (selected) {
                                                        HoldemColors.Gold.copy(alpha = 0.92f)
                                                    } else {
                                                        HoldemColors.PanelLight
                                                    },
                                                )
                                                .border(
                                                    1.dp,
                                                    if (selected) Color.Transparent else Color(0x14FFFFFF),
                                                    RoundedCornerShape(8.dp),
                                                )
                                                .clickable {
                                                    val updated = customBotDifficulties.toMutableList()
                                                    while (updated.size <= index) updated.add(difficulty)
                                                    updated[index] = d
                                                    customBotsRaw = updated.joinToString(",") { it.name }
                                                },
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                                            ) {
                                                DifficultyBadge(d, size = 11.dp)
                                                Text(
                                                    text = stringResource(d.labelRes),
                                                    color = if (selected) {
                                                        Color(0xFF2B1E06)
                                                    } else {
                                                        HoldemColors.TextPrimary
                                                    },
                                                    fontSize = 8.5.sp,
                                                    fontWeight = if (selected) {
                                                        FontWeight.Bold
                                                    } else {
                                                        FontWeight.Normal
                                                    },
                                                    maxLines = 1,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
        }

        // 右上角高级设置入口。
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(top = 10.dp, end = 16.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(HoldemColors.Panel.copy(alpha = 0.92f))
                .border(1.dp, Color(0x33EBCB83), RoundedCornerShape(9.dp))
                .clickable { showLlmSettings = true }
                .padding(horizontal = 10.dp, vertical = 6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (llmConfig.isConfigured && trashTalkEnabled) {
                    Box(
                        Modifier
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(HoldemColors.Gold),
                    )
                    Spacer(Modifier.width(5.dp))
                }
                Text(
                    text = stringResource(R.string.lobby_advanced),
                    color = HoldemColors.Gold,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }

        // 固定底部：上方配置可滚动，开始按钮始终固定在离底边一段距离的位置。
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        0f to Color.Transparent,
                        0.30f to Color(0xFF040C08),
                        1f to Color(0xFF040C08),
                    ),
                )
                .navigationBarsPadding()
                .padding(horizontal = 22.dp)
                .padding(top = 12.dp, bottom = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .widthIn(max = 460.dp)
                    .height(52.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(
                        Brush.horizontalGradient(
                            listOf(Color(0xFFF2DCA2), HoldemColors.Gold, Color(0xFFC8A24C)),
                        ),
                    )
                    .clickable {
                        val playerName = nickname.trim().ifBlank { PlayerNames.random() }
                        val chosenBotDifficulties = if (customDifficulty) {
                            customBotDifficulties
                        } else {
                            emptyList()
                        }
                        val effectiveDifficulty = chosenBotDifficulties.firstOrNull() ?: difficulty
                        prefs.edit()
                            .putString("nickname", playerName)
                            .putString("avatar", avatar)
                            .putInt("room_player_count", playerCount)
                            .putInt("room_starting_chips", chips)
                            .putInt("room_big_blind", blindBig)
                            .putString("room_difficulty", effectiveDifficulty.name)
                            .putBoolean("room_difficulty_custom", customDifficulty)
                            .putString(
                                "room_bot_difficulties",
                                if (customDifficulty) {
                                    chosenBotDifficulties.joinToString(",") { it.name }
                                } else {
                                    customBotsRaw
                                },
                            )
                            .apply()
                        onStart(
                            RoomConfig(
                                playerCount = playerCount,
                                startingChips = chips,
                                smallBlind = blindBig / 2,
                                bigBlind = blindBig,
                                difficulty = effectiveDifficulty,
                                playerName = playerName,
                                playerAvatar = avatar,
                                maxChip = ChipDenominations.capFor(playerCount, chips),
                                botDifficulties = chosenBotDifficulties,
                            ),
                        )
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.lobby_start),
                    color = Color(0xFF231704),
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 2.sp,
                )
            }

            Spacer(Modifier.height(8.dp))
            // 联机入口：与「开始牌局」同宽的次级按钮（淡金底 + 金描边），不再是一行小字。
            Box(
                Modifier
                    .fillMaxWidth()
                    .widthIn(max = 460.dp)
                    .height(46.dp)
                    .clip(RoundedCornerShape(16.dp))
                    // 不透明底：展开自定义难度时滚动内容不能从联机按钮透出来。
                    .background(HoldemColors.PanelLight)
                    .border(
                        1.dp,
                        HoldemColors.Gold.copy(alpha = 0.55f),
                        RoundedCornerShape(16.dp),
                    )
                    .clickable(onClick = onMultiplayer),
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(text = "\uD83D\uDCF6", fontSize = 14.sp)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.lobby_multiplayer),
                        color = HoldemColors.Gold,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.lobby_multiplayer_desc),
                        color = HoldemColors.TextSecondary,
                        fontSize = 10.sp,
                    )
                }
            }

            Spacer(Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.lobby_offline_note),
                color = HoldemColors.TextSecondary.copy(alpha = 0.8f),
                fontSize = 9.sp,
            )
        }
    }

    if (showLlmSettings) {
        LlmSettingsDialog(
            initial = llmConfig,
            initialTrashTalkEnabled = trashTalkEnabled,
            initialShowWinRate = showWinRate,
            initialTimeMachineEnabled = timeMachineEnabled,
            onDismiss = { showLlmSettings = false },
            onSave = { config, enabled, winRateVisible, timeMachine ->
                llmConfig = config
                trashTalkEnabled = enabled
                showWinRate = winRateVisible
                timeMachineEnabled = timeMachine
                prefs.edit()
                    .putString("llm_base_url", config.baseUrl)
                    .putString("llm_api_key", config.apiKey)
                    .putString("llm_model", config.model)
                    .putBoolean("llm_thinking_enabled", config.thinkingEnabled)
                    .putString("llm_thinking_mode", config.thinkingMode.id)
                    .putBoolean("llm_trash_talk", enabled)
                    .putBoolean("show_win_rate", winRateVisible)
                    .putBoolean("time_machine_enabled", timeMachine)
                    .apply()
                showLlmSettings = false
            },
        )
    }

    if (showCareer) {
        CareerDialog(stats = career, onDismiss = { showCareer = false })
    }

    if (showAvatarPicker) {
        AlertDialog(
            onDismissRequest = { showAvatarPicker = false },
            containerColor = HoldemColors.Panel,
            titleContentColor = HoldemColors.Gold,
            textContentColor = HoldemColors.TextPrimary,
            title = { Text(stringResource(R.string.lobby_choose_avatar)) },
            text = {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(6),
                    modifier = Modifier.height(300.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(avatarOptions.size) { index ->
                        val emoji = avatarOptions[index]
                        val selected = emoji == avatar
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .aspectRatio(1f)
                                .clip(CircleShape)
                                .background(
                                    if (selected) HoldemColors.Gold.copy(alpha = 0.22f)
                                    else HoldemColors.PanelLight,
                                )
                                .border(
                                    if (selected) 1.5.dp else 1.dp,
                                    if (selected) HoldemColors.Gold else Color(0x22FFFFFF),
                                    CircleShape,
                                )
                                .clickable {
                                    avatar = emoji
                                    showAvatarPicker = false
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(emoji, fontSize = 19.sp)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showAvatarPicker = false }) {
                    Text(stringResource(R.string.common_done), color = HoldemColors.Gold)
                }
            },
        )
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        color = HoldemColors.Gold,
        fontSize = 11.sp,
        letterSpacing = 1.5.sp,
        fontWeight = FontWeight.SemiBold,
    )
}

@Composable
private fun PlayerCountRow(count: Int, onMinus: () -> Unit, onPlus: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = stringResource(R.string.lobby_table_people, count),
            color = HoldemColors.TextPrimary,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
        StepButton("\u2212", enabled = count > 2, onClick = onMinus)
        Text(
            text = count.toString(),
            color = HoldemColors.TextPrimary,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(44.dp),
        )
        StepButton("+", enabled = count < 9, onClick = onPlus)
    }
}

@Composable
private fun StepButton(label: String, enabled: Boolean, onClick: () -> Unit) {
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
private fun OptionRow(
    options: List<Int>,
    selected: Int,
    label: (Int) -> String,
    onSelect: (Int) -> Unit,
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
