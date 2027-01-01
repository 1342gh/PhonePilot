package com.phonepilot.android

import com.phonepilot.android.llm.ChatCompletionResponse
import com.phonepilot.android.util.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class LlmUsageTest {

    @Test
    fun parsesDeepSeekPromptCacheCounters() {
        val json = """
            {"choices":[{"message":{"role":"assistant","content":"ok"}}],
             "usage":{"prompt_tokens":1200,"completion_tokens":20,"total_tokens":1220,
                      "prompt_cache_hit_tokens":1024,"prompt_cache_miss_tokens":176}}
        """.trimIndent()
        val response = Json.instance.decodeFromString(ChatCompletionResponse.serializer(), json)
        assertEquals(1200L, response.usage?.promptTokens)
        assertEquals(1024L, response.usage?.cacheHitTokens)
        assertEquals(176L, response.usage?.cacheMissTokens)
        assertEquals(20L, response.usage?.completionTokens)
    }

    @Test
    fun acceptsOpenAiCachedTokensAndDerivesMissCount() {
        val json = """
            {"choices":[{"message":{"role":"assistant","content":"ok"}}],
             "usage":{"prompt_tokens":1200,"completion_tokens":20,
                      "prompt_tokens_details":{"cached_tokens":1024}}}
        """.trimIndent()
        val response = Json.instance.decodeFromString(ChatCompletionResponse.serializer(), json)
        assertEquals(1024L, response.usage?.cacheHitTokens)
        assertEquals(176L, response.usage?.cacheMissTokens)
    }
}
