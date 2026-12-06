package com.hfq.holdem.ui

import android.app.Activity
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hfq.holdem.R
import com.hfq.holdem.i18n.AppLocale
import com.hfq.holdem.llm.LlmConfig
import com.hfq.holdem.llm.LlmService
import com.hfq.holdem.llm.ThinkingMode
import kotlinx.coroutines.launch

/**
 * 大厅「高级设置」：语言、显示选项与 OpenAI 兼容的 LLM 服务配置。
 */
@Composable
fun LlmSettingsDialog(
    initial: LlmConfig,
    initialTrashTalkEnabled: Boolean,
    initialShowWinRate: Boolean,
    initialTimeMachineEnabled: Boolean,
    onDismiss: () -> Unit,
    onSave: (LlmConfig, Boolean, Boolean, Boolean) -> Unit,
) {
    var trashTalkEnabled by remember { mutableStateOf(initialTrashTalkEnabled) }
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
    val context = LocalContext.current
    val savedLanguage = remember { AppLocale.savedTag(context) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = HoldemColors.Panel,
        titleContentColor = HoldemColors.Gold,
        textContentColor = HoldemColors.TextPrimary,
        title = { Text(stringResource(R.string.settings_title)) },
        text = {
            Column(
                Modifier
                    .heightIn(max = 470.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                SettingLabel(stringResource(R.string.settings_language))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    AppLocale.options.forEach { tag ->
                        val selected = tag == savedLanguage
                        val label = when (tag) {
                            AppLocale.EN -> R.string.settings_language_en
                            AppLocale.ZH -> R.string.settings_language_zh
                            else -> R.string.settings_language_system
                        }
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
                                .clickable {
                                    if (!selected) {
                                        AppLocale.save(context, tag)
                                        (context as? Activity)?.recreate()
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(label),
                                color = if (selected) HoldemColors.Gold else HoldemColors.TextPrimary,
                                fontSize = 10.5.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                maxLines = 1,
                            )
                        }
                    }
                }

                SettingToggleRow(
                    title = stringResource(R.string.settings_show_win_rate),
                    description = stringResource(R.string.settings_show_win_rate_desc),
                    checked = showWinRate,
                    onCheckedChange = { showWinRate = it },
                )
                SettingToggleRow(
                    title = stringResource(R.string.settings_time_machine),
                    description = stringResource(R.string.settings_time_machine_desc),
                    checked = timeMachineEnabled,
                    onCheckedChange = { timeMachineEnabled = it },
                )
                SettingToggleRow(
                    title = stringResource(R.string.settings_trash_talk),
                    description = stringResource(R.string.settings_trash_talk_desc),
                    checked = trashTalkEnabled,
                    onCheckedChange = { trashTalkEnabled = it },
                )

                if (trashTalkEnabled) {
                SettingToggleRow(
                    title = stringResource(R.string.settings_thinking),
                    description = stringResource(R.string.settings_thinking_desc),
                    checked = thinkingEnabled,
                    onCheckedChange = { thinkingEnabled = it },
                )
                SettingLabel(stringResource(R.string.settings_thinking_mode))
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
                                    text = stringResource(mode.labelRes),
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
                    text = stringResource(thinkingMode.descRes),
                    color = HoldemColors.TextSecondary,
                    fontSize = 9.5.sp,
                )
                SettingLabel(stringResource(R.string.settings_llm))
                SettingLabel(stringResource(R.string.settings_base_url))
                SettingField(
                    value = baseUrl,
                    placeholder = "https://api.openai.com/v1",
                    onValueChange = { baseUrl = it },
                )

                Row(verticalAlignment = Alignment.CenterVertically) {
                    SettingLabel("API Key")
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = stringResource(
                            if (showKey) R.string.settings_hide else R.string.settings_show,
                        ),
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

                SettingLabel(stringResource(R.string.settings_model))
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
                                    error = context.getString(R.string.settings_enter_url)
                                    return@clickable
                                }
                                if (!url.startsWith("http://") && !url.startsWith("https://")) {
                                    error = context.getString(R.string.settings_url_invalid)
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
                                        error = context.getString(
                                            R.string.settings_fetch_failed,
                                            LlmService.friendlyError(err),
                                        )
                                    }
                                    loading = false
                                }
                            }
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(
                                if (loading) R.string.settings_fetching else R.string.settings_fetch_models,
                            ),
                            color = if (loading) HoldemColors.TextSecondary else Color(0xFF231704),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                        )
                    }
                }

                if (models.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.settings_choose_model, models.size),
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
                    text = stringResource(R.string.settings_url_hint) + " " +
                        stringResource(R.string.settings_privacy_note),
                    color = HoldemColors.TextSecondary.copy(alpha = 0.85f),
                    fontSize = 9.5.sp,
                )
                } else {
                    Text(
                        text = stringResource(R.string.settings_trash_talk_config_hint),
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
                    error = context.getString(R.string.settings_url_invalid)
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
                        showWinRate,
                        timeMachineEnabled,
                    )
                }
            }) {
                Text(stringResource(R.string.common_save), color = HoldemColors.Gold)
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
