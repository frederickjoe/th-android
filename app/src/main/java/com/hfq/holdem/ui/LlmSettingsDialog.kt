package com.hfq.holdem.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hfq.holdem.llm.LlmConfig
import com.hfq.holdem.llm.LlmService
import com.hfq.holdem.llm.ThinkingMode
import com.hfq.holdem.llm.TrashTalkStyle
import kotlinx.coroutines.launch

/**
 * 大厅「高级设置」：配置 OpenAI 兼容的 LLM 服务，并可自动拉取模型列表。
 */
@Composable
fun LlmSettingsDialog(
    initial: LlmConfig,
    initialTrashTalkEnabled: Boolean,
    initialTrashTalkStyle: TrashTalkStyle,
    initialShowWinRate: Boolean,
    initialTimeMachineEnabled: Boolean,
    onDismiss: () -> Unit,
    onSave: (LlmConfig, Boolean, TrashTalkStyle, Boolean, Boolean) -> Unit,
) {
    var trashTalkEnabled by remember { mutableStateOf(initialTrashTalkEnabled) }
    var trashTalkStyle by remember { mutableStateOf(initialTrashTalkStyle) }
    var showWinRate by remember { mutableStateOf(initialShowWinRate) }
    var timeMachineEnabled by remember { mutableStateOf(initialTimeMachineEnabled) }
    var baseUrl by remember { mutableStateOf(initial.baseUrl) }
    var apiKey by remember { mutableStateOf(initial.apiKey) }
    var model by remember { mutableStateOf(initial.model) }
    var models by remember { mutableStateOf<List<String>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var showKey by remember { mutableStateOf(false) }
    var thinkingEnabled by remember { mutableStateOf(initial.thinkingEnabled) }
    var thinkingMode by remember { mutableStateOf(initial.thinkingMode) }
    val scope = rememberCoroutineScope()

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = HoldemColors.Panel,
        titleContentColor = HoldemColors.Gold,
        textContentColor = HoldemColors.TextPrimary,
        title = { Text("高级设置") },
        text = {
            Column(
                Modifier
                    .heightIn(max = 470.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                SettingToggleRow(
                    title = "显示胜率",
                    description = "轮到你行动时计算并显示当前胜率",
                    checked = showWinRate,
                    onCheckedChange = { showWinRate = it },
                )
                SettingToggleRow(
                    title = "时光机器",
                    description = "牌桌右下角显示时光机，可回到之前轮到你行动的时刻；后续发牌保持不变",
                    checked = timeMachineEnabled,
                    onCheckedChange = { timeMachineEnabled = it },
                )
                SettingToggleRow(
                    title = "启用垃圾话",
                    description = "关闭后机器人不吐槽，也不显示发言入口",
                    checked = trashTalkEnabled,
                    onCheckedChange = { trashTalkEnabled = it },
                )

                if (trashTalkEnabled) {
                SettingLabel("垃圾话风格")
                TrashTalkStyle.values().toList().chunked(2).forEach { row ->
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        row.forEach { style ->
                            val selected = style == trashTalkStyle
                            Box(
                                Modifier
                                    .weight(1f)
                                    .height(32.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(
                                        if (selected) HoldemColors.Gold.copy(alpha = 0.22f)
                                        else HoldemColors.PanelLight,
                                    )
                                    .border(
                                        1.dp,
                                        if (selected) HoldemColors.Gold else Color(0x18FFFFFF),
                                        RoundedCornerShape(8.dp),
                                    )
                                    .clickable { trashTalkStyle = style },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = style.label,
                                    color = if (selected) HoldemColors.Gold
                                    else HoldemColors.TextPrimary,
                                    fontSize = 10.5.sp,
                                    fontWeight = if (selected) FontWeight.Bold
                                    else FontWeight.Normal,
                                    maxLines = 1,
                                )
                            }
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
                Text(
                    text = trashTalkStyle.description,
                    color = HoldemColors.TextSecondary,
                    fontSize = 9.5.sp,
                )
                SettingToggleRow(
                    title = "开启思考",
                    description = "允许模型先思考再生成吐槽，响应更慢；默认关闭",
                    checked = thinkingEnabled,
                    onCheckedChange = { thinkingEnabled = it },
                )
                SettingLabel("思考参数格式")
                ThinkingMode.values().toList().chunked(3).forEach { row ->
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        row.forEach { mode ->
                            val selected = mode == thinkingMode
                            Box(
                                Modifier
                                    .weight(1f)
                                    .height(32.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(
                                        if (selected) HoldemColors.Gold.copy(alpha = 0.22f)
                                        else HoldemColors.PanelLight,
                                    )
                                    .border(
                                        1.dp,
                                        if (selected) HoldemColors.Gold else Color(0x18FFFFFF),
                                        RoundedCornerShape(8.dp),
                                    )
                                    .clickable { thinkingMode = mode },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = mode.label,
                                    color = if (selected) HoldemColors.Gold
                                    else HoldemColors.TextPrimary,
                                    fontSize = 10.5.sp,
                                    fontWeight = if (selected) FontWeight.Bold
                                    else FontWeight.Normal,
                                    maxLines = 1,
                                )
                            }
                        }
                        if (row.size < 3) repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
                Text(
                    text = thinkingMode.description,
                    color = HoldemColors.TextSecondary,
                    fontSize = 9.5.sp,
                )
                SettingLabel("LLM 服务")
                SettingLabel("服务地址（OpenAI 兼容）")
                SettingField(
                    value = baseUrl,
                    placeholder = "https://api.openai.com/v1",
                    onValueChange = { baseUrl = it },
                )

                Row(verticalAlignment = Alignment.CenterVertically) {
                    SettingLabel("API Key")
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = if (showKey) "隐藏" else "显示",
                        color = HoldemColors.TextSecondary,
                        fontSize = 9.5.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { showKey = !showKey }
                            .padding(horizontal = 6.dp, vertical = 3.dp),
                    )
                }
                SettingField(
                    value = apiKey,
                    placeholder = "sk-...",
                    onValueChange = { apiKey = it },
                    visualTransformation = if (showKey) VisualTransformation.None
                    else PasswordVisualTransformation(),
                )

                SettingLabel("模型名称")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SettingField(
                        value = model,
                        placeholder = "gpt-4o-mini",
                        onValueChange = { model = it },
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    Box(
                        Modifier
                            .height(36.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(if (loading) HoldemColors.PanelLight else HoldemColors.Gold)
                            .clickable(enabled = !loading) {
                                val url = baseUrl.trim()
                                if (url.isEmpty()) {
                                    error = "请先填写服务地址"
                                    return@clickable
                                }
                                if (!url.startsWith("http://") && !url.startsWith("https://")) {
                                    error = "服务地址需以 http:// 或 https:// 开头"
                                    return@clickable
                                }
                                loading = true
                                error = null
                                scope.launch {
                                    LlmService.fetchModels(
                                        LlmConfig(
                                            baseUrl = url,
                                            apiKey = apiKey.trim(),
                                            model = model.trim(),
                                            thinkingEnabled = thinkingEnabled,
                                            thinkingMode = thinkingMode,
                                        ),
                                    ).onSuccess { list ->
                                        models = list
                                        if (model.isBlank()) model = list.first()
                                    }.onFailure { err ->
                                        error = "获取失败：${LlmService.friendlyError(err)}"
                                    }
                                    loading = false
                                }
                            }
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (loading) "获取中" else "获取模型",
                            color = if (loading) HoldemColors.TextSecondary else Color(0xFF231704),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                        )
                    }
                }

                if (models.isNotEmpty()) {
                    Text(
                        text = "选择模型（共 ${models.size} 个）",
                        color = HoldemColors.TextSecondary,
                        fontSize = 10.sp,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = 156.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        models.forEach { id ->
                            val selected = id == model
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .height(30.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(
                                        if (selected) HoldemColors.Gold.copy(alpha = 0.22f)
                                        else HoldemColors.PanelLight,
                                    )
                                    .border(
                                        1.dp,
                                        if (selected) HoldemColors.Gold else Color(0x18FFFFFF),
                                        RoundedCornerShape(8.dp),
                                    )
                                    .clickable { model = id }
                                    .padding(horizontal = 10.dp),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                Text(
                                    text = id,
                                    color = if (selected) HoldemColors.Gold else HoldemColors.TextPrimary,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }

                error?.let {
                    Text(
                        text = it,
                        color = HoldemColors.Danger,
                        fontSize = 10.sp,
                    )
                }

                Text(
                    text = "提示：本地或第三方服务也可以，地址通常以 /v1 结尾。" +
                        "配置只保存在本机，垃圾话由该服务生成。",
                    color = HoldemColors.TextSecondary.copy(alpha = 0.85f),
                    fontSize = 9.5.sp,
                )
                } else {
                    Text(
                        text = "开启「启用垃圾话」后，可在这里配置用于生成吐槽的 LLM 服务。",
                        color = HoldemColors.TextSecondary.copy(alpha = 0.85f),
                        fontSize = 9.5.sp,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val url = baseUrl.trim()
                if (url.isNotEmpty() &&
                    !url.startsWith("http://") &&
                    !url.startsWith("https://")
                ) {
                    error = "服务地址需以 http:// 或 https:// 开头"
                } else {
                    onSave(
                        LlmConfig(
                            baseUrl = url,
                            apiKey = apiKey.trim(),
                            model = model.trim(),
                            thinkingEnabled = thinkingEnabled,
                            thinkingMode = thinkingMode,
                        ),
                        trashTalkEnabled,
                        trashTalkStyle,
                        showWinRate,
                        timeMachineEnabled,
                    )
                }
            }) {
                Text("保存", color = HoldemColors.Gold)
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
private fun SettingToggleRow(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(HoldemColors.PanelLight.copy(alpha = 0.65f))
            .padding(start = 10.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                color = HoldemColors.TextPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = description,
                color = HoldemColors.TextSecondary,
                fontSize = 9.5.sp,
            )
        }
        Spacer(Modifier.width(8.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color(0xFF231704),
                checkedTrackColor = HoldemColors.Gold,
                uncheckedThumbColor = HoldemColors.TextSecondary,
                uncheckedTrackColor = HoldemColors.PanelLight,
            ),
        )
    }
}

@Composable
private fun SettingLabel(text: String) {
    Text(
        text = text,
        color = HoldemColors.Gold,
        fontSize = 10.5.sp,
        fontWeight = FontWeight.SemiBold,
    )
}

@Composable
private fun SettingField(
    value: String,
    placeholder: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    visualTransformation: VisualTransformation = VisualTransformation.None,
) {
    BasicTextField(
        value = value,
        onValueChange = { if (!it.contains('\n')) onValueChange(it) },
        singleLine = true,
        textStyle = TextStyle(
            color = HoldemColors.TextPrimary,
            fontSize = 12.sp,
        ),
        visualTransformation = visualTransformation,
        cursorBrush = SolidColor(HoldemColors.Gold),
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .background(HoldemColors.PanelLight)
            .border(1.dp, Color(0x22FFFFFF), RoundedCornerShape(9.dp))
            .padding(horizontal = 10.dp, vertical = 9.dp),
        decorationBox = { innerTextField ->
            Box(contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) {
                    Text(
                        text = placeholder,
                        color = HoldemColors.TextSecondary.copy(alpha = 0.5f),
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                innerTextField()
            }
        },
    )
}
