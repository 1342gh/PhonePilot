package com.phonepilot.android

import com.phonepilot.android.llm.ChatMessage
import com.phonepilot.android.llm.ChatRequestBuilder
import com.phonepilot.android.llm.FunctionCall
import com.phonepilot.android.llm.ToolCall
import com.phonepilot.android.util.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatRequestBuilderTest {

    @Test
    fun imageMessageUsesMultimodalContentParts() {
        val message = ChatMessage(
            role = "user",
            content = "看看这张图",
            images = listOf("data:image/jpeg;base64,AAAA")
        )
        val request = ChatRequestBuilder.build("vision-model", listOf(message), emptyList())
        val text = Json.instance.encodeToString(JsonObject.serializer(), request)
        val messages = Json.instance.parseToJsonElement(text).jsonObject["messages"]!!.jsonArray
        assertEquals(1, messages.size)
        val content = messages[0].jsonObject["content"]
        assertTrue(content is JsonArray)
        val parts = content!!.jsonArray
        assertEquals(2, parts.size)
        assertEquals("text", parts[0].jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("看看这张图", parts[0].jsonObject["text"]!!.jsonPrimitive.content)
        assertEquals("image_url", parts[1].jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals(
            "data:image/jpeg;base64,AAAA",
            parts[1].jsonObject["image_url"]!!.jsonObject["url"]!!.jsonPrimitive.content
        )
    }

    @Test
    fun textAndToolMessagesKeepStringContent() {
        val messages = listOf(
            ChatMessage("system", "sys"),
            ChatMessage("user", "plain text"),
            ChatMessage(
                "assistant",
                toolCalls = listOf(ToolCall("call_1", function = FunctionCall("finish", "{\"success\":true}")))
            ),
            ChatMessage("tool", "{\"ok\":true}", toolCallId = "call_1")
        )
        val request = ChatRequestBuilder.build("m", messages, emptyList())
        val arr = request["messages"]!!.jsonArray
        assertEquals("plain text", arr[1].jsonObject["content"]!!.jsonPrimitive.content)
        assertEquals("", arr[2].jsonObject["content"]?.jsonPrimitive?.content.orEmpty())
        assertTrue(arr[2].jsonObject["tool_calls"] != null)
        assertEquals("call_1", arr[3].jsonObject["tool_call_id"]!!.jsonPrimitive.content)
    }

    @Test
    fun imageOnlyMessageHasNoEmptyTextPart() {
        val message = ChatMessage("user", "", images = listOf("data:image/jpeg;base64,AAAA"))
        val request = ChatRequestBuilder.build("vision-model", listOf(message), emptyList())
        val parts = request["messages"]!!.jsonArray[0].jsonObject["content"]!!.jsonArray
        assertEquals(1, parts.size)
        assertEquals("image_url", parts[0].jsonObject["type"]!!.jsonPrimitive.content)
    }
}
