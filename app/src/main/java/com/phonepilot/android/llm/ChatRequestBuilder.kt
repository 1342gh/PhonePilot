package com.phonepilot.android.llm

import com.phonepilot.android.util.Json
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Builds the OpenAI-compatible chat-completions request. Text-only messages keep a plain string
 * `content`; user messages with images use the multimodal content-parts array (text + image_url).
 */
internal object ChatRequestBuilder {

    fun build(
        model: String,
        messages: List<ChatMessage>,
        tools: List<ToolDefinition>,
        temperature: Double = 0.0
    ): JsonObject = buildJsonObject {
        put("model", model)
        put("messages", buildJsonArray { messages.forEach { add(messageJson(it)) } })
        if (tools.isNotEmpty()) {
            put("tools", Json.instance.encodeToJsonElement(ListSerializer(ToolDefinition.serializer()), tools))
        }
        put("tool_choice", "auto")
        put("temperature", temperature)
    }

    private fun messageJson(message: ChatMessage): JsonObject = buildJsonObject {
        put("role", message.role)
        if (message.images.isEmpty()) {
            if (message.content != null) put("content", message.content)
        } else {
            putJsonArray("content") {
                val text = message.content
                if (!text.isNullOrEmpty()) {
                    add(buildJsonObject {
                        put("type", "text")
                        put("text", text)
                    })
                }
                message.images.forEach { url ->
                    add(buildJsonObject {
                        put("type", "image_url")
                        putJsonObject("image_url") { put("url", url) }
                    })
                }
            }
        }
        message.name?.let { put("name", it) }
        message.toolCalls?.let { calls ->
            put("tool_calls", Json.instance.encodeToJsonElement(ListSerializer(ToolCall.serializer()), calls))
        }
        message.toolCallId?.let { put("tool_call_id", it) }
    }
}
