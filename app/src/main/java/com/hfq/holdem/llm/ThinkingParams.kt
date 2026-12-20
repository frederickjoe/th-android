package com.hfq.holdem.llm

import androidx.annotation.StringRes
import com.hfq.holdem.R

/** 不同 OpenAI 兼容服务表达“思考开关”的方式。 */
enum class ThinkingMode(
    val id: String,
    @StringRes val labelRes: Int,
    @StringRes val descRes: Int,
) {
    AUTO("auto", R.string.thinking_auto_label, R.string.thinking_auto_desc),
    THINKING_TYPE("thinking_type", R.string.thinking_deepseek_label, R.string.thinking_deepseek_desc),
    ENABLE_THINKING("enable_thinking", R.string.thinking_qwen_label, R.string.thinking_qwen_desc),
    REASONING_EFFORT("reasoning_effort", R.string.thinking_openai_label, R.string.thinking_openai_desc),
    NONE("none", R.string.thinking_off_label, R.string.thinking_off_desc),
    ;

    companion object {
        fun fromId(id: String?): ThinkingMode = values().firstOrNull { it.id == id } ?: AUTO
    }
}

/** 根据配置生成要放进请求体的思考参数。 */
object ThinkingParams {
    fun resolvedMode(config: LlmConfig): ThinkingMode {
        if (config.thinkingMode != ThinkingMode.AUTO) return config.thinkingMode
        val host = config.baseUrl.lowercase()
        val model = config.model.lowercase()
        return when {
            host.contains("dashscope") || host.contains("qwen") || host.contains("aliyun") ->
                ThinkingMode.ENABLE_THINKING
            host.contains("openai") &&
                (model.contains("o1") || model.contains("o3") || model.contains("o4") || model.contains("codex")) ->
                ThinkingMode.REASONING_EFFORT
            host.contains("opencode.ai") && model.contains("deepseek") ->
                ThinkingMode.THINKING_TYPE
            host.contains("deepseek") || host.contains("zhipu") || host.contains("bigmodel") ||
                host.contains("moonshot") || host.contains("kimi") ->
                ThinkingMode.THINKING_TYPE
            else -> ThinkingMode.NONE
        }
    }

    fun fields(config: LlmConfig): Map<String, Any> {
        val enabled = config.thinkingEnabled
        return when (resolvedMode(config)) {
            ThinkingMode.NONE -> emptyMap()
            ThinkingMode.THINKING_TYPE -> mapOf(
                "thinking" to mapOf("type" to if (enabled) "enabled" else "disabled"),
            )
            ThinkingMode.ENABLE_THINKING -> mapOf("enable_thinking" to enabled)
            ThinkingMode.REASONING_EFFORT -> mapOf(
                "reasoning_effort" to if (enabled) "medium" else "minimal",
            )
            ThinkingMode.AUTO -> emptyMap()
        }
    }
}
