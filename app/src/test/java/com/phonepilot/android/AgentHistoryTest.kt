package com.phonepilot.android

import com.phonepilot.android.agent.singleToolCallForHistory
import com.phonepilot.android.llm.ChatMessage
import com.phonepilot.android.llm.FunctionCall
import com.phonepilot.android.llm.ToolCall
import org.junit.Assert.assertEquals
import org.junit.Test

class AgentHistoryTest {

    @Test
    fun extraToolCallsAreDroppedFromHistory() {
        val call = ToolCall("call_1", function = FunctionCall("get_device_status", "{}"))
        val extra = ToolCall("call_2", function = FunctionCall("get_device_status", "{}"))
        val message = ChatMessage("assistant", toolCalls = listOf(call, extra))
        val normalized = message.singleToolCallForHistory()
        assertEquals(listOf(call), normalized.toolCalls)
        assertEquals(message.content, normalized.content)
    }

    @Test
    fun singleAndMissingToolCallsAreUnchanged() {
        val call = ToolCall("call_1", function = FunctionCall("observe_screen", "{}"))
        val single = ChatMessage("assistant", toolCalls = listOf(call))
        assertEquals(listOf(call), single.singleToolCallForHistory().toolCalls)
        val plain = ChatMessage("assistant", "hello")
        assertEquals(plain, plain.singleToolCallForHistory())
    }
}
