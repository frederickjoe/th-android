package com.hfq.holdem.llm

import com.hfq.holdem.R
import com.hfq.holdem.i18n.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.util.UUID

/** OpenAI 兼容服务的连接配置。 */
data class LlmConfig(
    val baseUrl: String = "",
    val apiKey: String = "",
    val model: String = "",
    val thinkingEnabled: Boolean = false,
    val thinkingMode: ThinkingMode = ThinkingMode.AUTO,
) {
    val isConfigured: Boolean
        get() = baseUrl.isNotBlank() && model.isNotBlank()
}

object LlmService {
    private const val CONNECT_TIMEOUT = 10_000
    private const val READ_TIMEOUT = 60_000

    /** OpenCode Go 网关要求每个对话带稳定的 x-opencode-session 头（Console/其它服务忽略即可）。 */
    private val openCodeSessionId: String = UUID.randomUUID().toString()

    suspend fun fetchModels(config: LlmConfig): Result<List<String>> = withContext(Dispatchers.IO) {
        runCatching {
            require(config.baseUrl.isNotBlank()) { tr(R.string.llm_enter_url) }
            val conn = openConnection(endpoint(config.baseUrl, "models"), config.apiKey)
            try {
                val code = conn.responseCode
                val body = conn.readBody(code)
                if (code !in 200..299) error("HTTP $code：${body.take(120)}")
                val data = JSONObject(body).optJSONArray("data")
                    ?: error(tr(R.string.llm_no_models))
                val models = mutableListOf<String>()
                for (i in 0 until data.length()) {
                    val id = data.optJSONObject(i)?.optString("id")
                        ?: data.optString(i)
                    if (id.isNotBlank()) models += id
                }
                if (models.isEmpty()) error(tr(R.string.llm_empty_models))
                models.distinct().sorted()
            } finally {
                conn.disconnect()
            }
        }.onFailure { if (it is CancellationException) throw it }
    }

    suspend fun chat(
        config: LlmConfig,
        system: String,
        user: String,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            require(config.isConfigured) { tr(R.string.llm_not_configured) }
            val payload = JSONObject().apply {
                put("model", config.model)
                put("temperature", 0.9)
                put("max_tokens", 1000)
                // 各平台表达思考开关的方式不同，按配置添加对应字段。
                // 嵌套的 Map 必须显式转成 JSONObject，否则 Android 的 org.json 会序列化成字符串。
                ThinkingParams.fields(config).forEach { (key, value) ->
                    if (value is Map<*, *>) {
                        val obj = JSONObject()
                        value.forEach { (mapKey, mapValue) -> obj.put(mapKey.toString(), mapValue) }
                        put(key, obj)
                    } else {
                        put(key, value)
                    }
                }
                put(
                    "messages",
                    JSONArray().apply {
                        put(JSONObject().put("role", "system").put("content", system))
                        put(JSONObject().put("role", "user").put("content", user))
                    },
                )
            }
            val conn = openConnection(endpoint(config.baseUrl, "chat/completions"), config.apiKey).apply {
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
            try {
                conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                val body = conn.readBody(code)
                if (code !in 200..299) error("HTTP $code：${body.take(120)}")
                val content = JSONObject(body)
                    .optJSONArray("choices")
                    ?.optJSONObject(0)
                    ?.optJSONObject("message")
                    ?.optString("content")
                    .orEmpty()
                if (content.isBlank()) error(tr(R.string.llm_empty_reply))
                tidy(content)
            } finally {
                conn.disconnect()
            }
        }.onFailure { if (it is CancellationException) throw it }
    }

    fun friendlyError(error: Throwable): String {
        val message = error.message.orEmpty().trim()
        return when (error) {
            is ConnectException -> tr(R.string.llm_connect_failed)
            is UnknownHostException -> tr(R.string.llm_bad_url)
            is SocketTimeoutException -> tr(R.string.llm_timeout)
            else -> message.take(80).ifBlank { tr(R.string.llm_network_error) }
        }
    }

    private fun openConnection(url: String, apiKey: String): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = CONNECT_TIMEOUT
        conn.readTimeout = READ_TIMEOUT
        conn.setRequestProperty("Accept", "application/json")
        if (apiKey.isNotBlank()) {
            conn.setRequestProperty("Authorization", "Bearer ${apiKey.trim()}")
        }
        if (isOpenCodeGateway(url)) {
            conn.setRequestProperty("x-opencode-session", openCodeSessionId)
        }
        return conn
    }

    private fun isOpenCodeGateway(url: String): Boolean = runCatching {
        val host = URL(url).host.lowercase()
        host == "opencode.ai" || host.endsWith(".opencode.ai")
    }.getOrDefault(false)

    private fun HttpURLConnection.readBody(code: Int): String {
        val stream = if (code in 200..299) inputStream else errorStream
        return stream?.bufferedReader()?.use { it.readText() }.orEmpty()
    }

    private fun endpoint(baseUrl: String, path: String): String {
        var base = baseUrl.trim().trimEnd('/')
        if (base.endsWith("/chat/completions")) base = base.removeSuffix("/chat/completions")
        if (base.endsWith("/models")) base = base.removeSuffix("/models")
        return "$base/$path"
    }

    private fun tidy(raw: String): String {
        val first = raw.trim().lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        val prefix = tr(R.string.llm_trash_prefix)
        return first
            .trim('"', '\'', '“', '”', '「', '」', '『', '』')
            .removePrefix(prefix)
            .removePrefix(prefix.trimEnd('：', ':'))
            .removePrefix("垃圾话：")
            .removePrefix("垃圾话:")
            .trim()
    }
}
