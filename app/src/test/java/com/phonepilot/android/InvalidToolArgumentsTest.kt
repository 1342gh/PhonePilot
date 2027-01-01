package com.phonepilot.android

import com.phonepilot.android.agent.INVALID_ARGUMENT_LIMIT
import com.phonepilot.android.agent.InvalidArgumentGuard
import com.phonepilot.android.agent.parseToolArgumentsStrict
import com.phonepilot.android.llm.ChatMessage
import com.phonepilot.android.util.Json
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InvalidToolArgumentsTest {

    @Test
    fun validArgumentsBecomeAJsonObjectAndBlankMeansEmpty() {
        val parsed = parseToolArgumentsStrict("""{"command":"ls"}""")
        assertNotNull(parsed)
        assertEquals("ls", (parsed!!["command"] as JsonPrimitive).content)
        assertTrue(parseToolArgumentsStrict("   ").orEmpty().isEmpty())
    }

    @Test
    fun truncatedOrNonObjectArgumentsAreRejectedInsteadOfBecomingEmpty() {
        // A long command cut off by the model's single-response max_tokens limit.
        assertNull(parseToolArgumentsStrict("""{"command":"grep -E '^CONFIG_(PREEMPT|HZ=|KPROBES"""))
        assertNull(parseToolArgumentsStrict("[]"))
        assertNull(parseToolArgumentsStrict("not json"))
    }

    @Test
    fun guardStopsRepeatedInvalidArgumentsAndResets() {
        val guard = InvalidArgumentGuard(INVALID_ARGUMENT_LIMIT)
        assertFalse(guard.recordInvalid())
        assertFalse(guard.recordInvalid())
        assertTrue(guard.recordInvalid())
        guard.reset()
        assertFalse(guard.recordInvalid())
    }

    @Test
    fun finishReasonIsLocalOnlyAndNotSentBackToTheModel() {
        val message = ChatMessage("assistant", "x", finishReason = "length")
        val encoded = Json.instance.encodeToString(ChatMessage.serializer(), message)
        assertEquals("length", message.finishReason)
        assertFalse(encoded.contains("finishReason"))
        assertFalse(encoded.contains("length"))
    }
}
