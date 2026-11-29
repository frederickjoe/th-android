package com.hfq.holdem.llm

/** 不同 OpenAI 兼容服务表达“思考开关”的方式。 */
enum class ThinkingMode(val id: String, val label: String, val description: String) {
    AUTO("auto", "自动", "按服务地址识别常见平台"),
    THINKING_TYPE("thinking_type", "thinking.type", "DeepSeek / 智谱 / Moonshot 等"),
    ENABLE_THINKING("enable_thinking", "enable_thinking", "通义千问 / DashScope"),
    REASONING_EFFORT("reasoning_effort", "reasoning_effort", "OpenAI o 系列，用 minimal/medium 控制"),
    NONE("none", "不发送", "不添加任何思考参数"),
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
