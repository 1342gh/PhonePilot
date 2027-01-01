package com.phonepilot.android.llm

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.json.JsonObject

@Serializable
data class ChatMessage(
    val role: String,
    val content: String? = null,
    val name: String? = null,
    @SerialName("tool_calls") val toolCalls: List<ToolCall>? = null,
    @SerialName("tool_call_id") val toolCallId: String? = null,
    /**
     * Image data URLs to send with this user message. Transient because OpenAI's wire format uses
     * a content array (text + image_url parts) instead of a plain string; ChatRequestBuilder builds it.
     */
    @Transient val images: List<String> = emptyList(),
    /** API finish reason for the immediate model reply; never serialized back to the model. */
    @Transient val finishReason: String? = null
)

@Serializable
data class ToolCall(
    val id: String,
    val type: String = "function",
    val function: FunctionCall
)

@Serializable
data class FunctionCall(
    val name: String,
    val arguments: String
)

@Serializable
data class ToolFunctionDefinition(
    val name: String,
    val description: String,
    val parameters: JsonObject
)

@Serializable
data class ToolDefinition(
    val type: String = "function",
    val function: ToolFunctionDefinition
)

@Serializable
data class ChatCompletionRequest(
    val model: String,
    val messages: List<ChatMessage>,
    val tools: List<ToolDefinition>? = null,
    @SerialName("tool_choice") val toolChoice: String = "auto",
    val temperature: Double = 0.0
)

@Serializable
data class ChatCompletionResponse(
    val choices: List<Choice>,
    val usage: Usage? = null
)

@Serializable
data class Choice(
    val message: ChatMessage,
    @SerialName("finish_reason") val finishReason: String? = null
)

@Serializable
data class Usage(
    @SerialName("prompt_tokens") val promptTokens: Long? = null,
    @SerialName("completion_tokens") val completionTokens: Long? = null,
    @SerialName("total_tokens") val totalTokens: Long? = null,
    /** DeepSeek prompt cache counters. */
    @SerialName("prompt_cache_hit_tokens") val promptCacheHitTokens: Long? = null,
    @SerialName("prompt_cache_miss_tokens") val promptCacheMissTokens: Long? = null,
    /** OpenAI-compatible prompt cache counter. */
    @SerialName("prompt_tokens_details") val promptTokensDetails: PromptTokensDetails? = null
) {
    val cacheHitTokens: Long?
        get() = promptCacheHitTokens ?: promptTokensDetails?.cachedTokens

    val cacheMissTokens: Long?
        get() {
            promptCacheMissTokens?.let { return it }
            val prompt = promptTokens ?: return null
            val hit = cacheHitTokens ?: return null
            return (prompt - hit).coerceAtLeast(0)
        }
}

@Serializable
data class PromptTokensDetails(
    @SerialName("cached_tokens") val cachedTokens: Long? = null
)
