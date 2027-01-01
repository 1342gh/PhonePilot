package com.phonepilot.android

import com.phonepilot.android.llm.OpenAiLlmClient
import org.junit.Assert.assertEquals
import org.junit.Test

class LlmUrlTest {

    @Test
    fun appendsV1ChatCompletionsForBareHost() {
        assertEquals(
            "https://api.deepseek.com/v1/chat/completions",
            OpenAiLlmClient.chatCompletionsUrl("https://api.deepseek.com")
        )
    }

    @Test
    fun keepsV1BaseAndAppendsEndpoint() {
        assertEquals(
            "https://api.openai.com/v1/chat/completions",
            OpenAiLlmClient.chatCompletionsUrl("https://api.openai.com/v1")
        )
    }

    @Test
    fun keepsFullEndpointUnchanged() {
        assertEquals(
            "https://example.com/chat/completions",
            OpenAiLlmClient.chatCompletionsUrl("https://example.com/chat/completions")
        )
    }
}
