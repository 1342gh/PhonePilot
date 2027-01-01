package com.phonepilot.android.llm

import com.phonepilot.android.data.AppSettings
import com.phonepilot.android.util.Json
import com.phonepilot.android.util.RuntimeLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

interface LlmClient {
    suspend fun chat(messages: List<ChatMessage>, tools: List<ToolDefinition>): ChatMessage
}

class OpenAiLlmClient(
    private val http: OkHttpClient,
    private val settings: AppSettings
) : LlmClient {

    override suspend fun chat(messages: List<ChatMessage>, tools: List<ToolDefinition>): ChatMessage =
        withContext(Dispatchers.IO) {
            val request = ChatRequestBuilder.build(
                model = settings.model,
                messages = messages,
                tools = tools,
                temperature = 0.0
            )
            val body = Json.instance.encodeToString(JsonObject.serializer(), request)
            val url = chatCompletionsUrl(settings.baseUrl)
            val started = System.currentTimeMillis()
            RuntimeLog.info(
                "LLM",
                "POST $url · model=${settings.model} · messages=${messages.size} · tools=${tools.size}"
            )
            try {
                val httpRequest = Request.Builder()
                    .url(url)
                    .addHeader("Authorization", "Bearer ${settings.apiKeyPlain}")
                    .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()

                http.newCall(httpRequest).execute().use { response ->
                    val rawText = response.body?.string().orEmpty()
                    val key = settings.apiKeyPlain
                    val text = if (key.isBlank()) rawText else rawText.replace(key, "[API_KEY]")
                    val elapsed = System.currentTimeMillis() - started
                    if (!response.isSuccessful) {
                        RuntimeLog.warn(
                            "LLM",
                            "HTTP ${response.code} · ${elapsed}ms · ${text.take(800)}"
                        )
                        throw IOException("LLM 请求失败 HTTP ${response.code}: ${text.take(500)}")
                    }
                    val parsed = Json.instance.decodeFromString(ChatCompletionResponse.serializer(), text)
                    val choice = parsed.choices.firstOrNull()
                        ?: throw IOException("LLM 返回了空结果")
                    val message = choice.message
                    val finishHint = if (choice.finishReason == "length") {
                        " · finish_reason=length（输出达到上限，内容可能被截断）"
                    } else {
                        ""
                    }
                    RuntimeLog.info(
                        "LLM",
                        "HTTP ${response.code} · ${elapsed}ms · tool_calls=${message.toolCalls?.size ?: 0}" +
                            usageLog(parsed.usage) + finishHint
                    )
                    message.copy(finishReason = choice.finishReason)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                RuntimeLog.error("LLM", "请求异常 · ${e.javaClass.simpleName}: ${e.message}", e)
                throw e
            }
        }

    /** Logs prompt-cache usage exposed by DeepSeek (and the OpenAI-compatible fallback field). */
    private fun usageLog(usage: Usage?): String {
        if (usage == null) return " · usage=未返回"
        val hit = usage.cacheHitTokens
        val prompt = usage.promptTokens
        return buildString {
            append(" · tokens 输入=").append(prompt ?: "?")
            if (hit == null) {
                append(" · 缓存命中=?（接口未返回缓存计数字段）")
            } else {
                append(" · 缓存命中=").append(hit)
                if (prompt != null && prompt > 0) {
                    append("（").append(hit * 100 / prompt).append("%）")
                }
                usage.cacheMissTokens?.let { append(" · 未命中=").append(it) }
            }
            usage.completionTokens?.let { append(" · 输出=").append(it) }
        }
    }

    companion object {
        fun chatCompletionsUrl(baseUrl: String): String {
            val b = baseUrl.trim().trimEnd('/')
            return when {
                b.endsWith("/chat/completions") -> b
                b.endsWith("/v1") -> "$b/chat/completions"
                else -> "$b/v1/chat/completions"
            }
        }

        fun httpClient(timeoutSeconds: Int): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(timeoutSeconds.toLong(), TimeUnit.SECONDS)
            .readTimeout((timeoutSeconds * 3L).coerceAtLeast(60L), TimeUnit.SECONDS)
            .writeTimeout(timeoutSeconds.toLong(), TimeUnit.SECONDS)
            .build()
    }
}
