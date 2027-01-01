package com.phonepilot.android

import com.phonepilot.android.agent.AgentRuntime
import com.phonepilot.android.agent.AgentTask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentRuntimeInstructionsTest {

    @Test
    fun queuedInstructionsSurviveUntilTheAgentDrainsThemInOrder() {
        val runtime = AgentRuntime()
        runtime.start("goal")
        val first = runtime.enqueueInstruction("change direction")!!
        val second = runtime.enqueueInstruction("  also check this  ")!!

        assertEquals(2, runtime.state.value.queuedInstructions.size)
        assertEquals(listOf(first.id, second.id), runtime.drainQueuedInstructions().map { it.id })
        assertTrue(runtime.state.value.queuedInstructions.isEmpty())
        assertEquals("also check this", second.text)
    }

    @Test
    fun removingOneQueuedInstructionKeepsTheOthersAndTasksAreRuntimeState() {
        val runtime = AgentRuntime()
        runtime.start("goal")
        val first = runtime.enqueueInstruction("one")!!
        runtime.enqueueInstruction("two")!!
        runtime.removeQueuedInstruction(first.id)
        assertEquals(listOf("two"), runtime.state.value.queuedInstructions.map { it.text })

        val tasks = listOf(AgentTask("t1", "check", "doing"), AgentTask("t2", "report", "todo"))
        runtime.setTasks(tasks)
        assertEquals(tasks, runtime.state.value.tasks)
    }
}
