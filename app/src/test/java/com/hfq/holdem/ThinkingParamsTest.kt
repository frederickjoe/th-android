package com.hfq.holdem

import com.hfq.holdem.llm.LlmConfig
import com.hfq.holdem.llm.ThinkingMode
import com.hfq.holdem.llm.ThinkingParams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThinkingParamsTest {

    @Test
    fun autoDetectsDeepseekThinkingType() {
        val disabled = LlmConfig(
            baseUrl = "https://api.deepseek.com/v1",
            model = "deepseek-flash",
            thinkingEnabled = false,
        )
        assertEquals(ThinkingMode.THINKING_TYPE, ThinkingParams.resolvedMode(disabled))
        assertEquals(
            mapOf("type" to "disabled"),
            ThinkingParams.fields(disabled)["thinking"],
        )

        val enabled = disabled.copy(thinkingEnabled = true)
        assertEquals(mapOf("type" to "enabled"), ThinkingParams.fields(enabled)["thinking"])
    }

    @Test
    fun autoDetectsOpenCodeDeepseekThinkingSwitch() {
        val config = LlmConfig(
            baseUrl = "https://opencode.ai/inference/go/openai/v1",
            model = "deepseek-v4.1-flash",
            thinkingEnabled = false,
        )
        assertEquals(ThinkingMode.THINKING_TYPE, ThinkingParams.resolvedMode(config))
        assertEquals(
            mapOf("type" to "disabled"),
            ThinkingParams.fields(config)["thinking"],
        )
        val enabled = config.copy(thinkingEnabled = true)
        assertEquals(mapOf("type" to "enabled"), ThinkingParams.fields(enabled)["thinking"])
    }

    @Test
    fun autoDetectsDashscopeEnableThinking() {
        val config = LlmConfig(
            baseUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1",
            model = "qwen-plus",
        )
        assertEquals(ThinkingMode.ENABLE_THINKING, ThinkingParams.resolvedMode(config))
        assertEquals(false, ThinkingParams.fields(config)["enable_thinking"])
    }

    @Test
    fun autoDetectsOpenAiReasoningEffort() {
        val config = LlmConfig(
            baseUrl = "https://api.openai.com/v1",
            model = "o3-mini",
        )
        assertEquals(ThinkingMode.REASONING_EFFORT, ThinkingParams.resolvedMode(config))
        assertEquals("minimal", ThinkingParams.fields(config)["reasoning_effort"])
    }

    @Test
    fun unknownProviderSendsNothing() {
        val config = LlmConfig(baseUrl = "https://example.com/v1", model = "whatever")
        assertEquals(ThinkingMode.NONE, ThinkingParams.resolvedMode(config))
        assertTrue(ThinkingParams.fields(config).isEmpty())
    }

    @Test
    fun explicitModeOverridesAutoDetection() {
        val config = LlmConfig(
            baseUrl = "https://api.deepseek.com/v1",
            model = "deepseek-flash",
            thinkingMode = ThinkingMode.ENABLE_THINKING,
        )
        assertEquals(ThinkingMode.ENABLE_THINKING, ThinkingParams.resolvedMode(config))
        assertEquals(false, ThinkingParams.fields(config)["enable_thinking"])
    }

    @Test
    fun noneModeSendsNothing() {
        val config = LlmConfig(
            baseUrl = "https://api.deepseek.com/v1",
            model = "deepseek-flash",
            thinkingMode = ThinkingMode.NONE,
        )
        assertTrue(ThinkingParams.fields(config).isEmpty())
    }
}
