package com.phonepilot.android

import com.phonepilot.android.agent.AgentRuntime
import com.phonepilot.android.agent.AgentStatus
import com.phonepilot.android.agent.UserAnswer
import com.phonepilot.android.agent.UserQuestion
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AgentRuntimeQuestionTest {

    @Test
    fun questionSuspendsTheRunUntilAnAnswerArrives() = runTest {
        val runtime = AgentRuntime()
        runtime.start("task")
        var answer: UserAnswer? = null
        val question = UserQuestion("Which one?", listOf("A", "B"))
        val job = launch { answer = runtime.askUser(question) }
        runCurrent()

        assertEquals(AgentStatus.WAITING_USER, runtime.state.value.status)
        assertEquals(question, runtime.state.value.pendingQuestion)

        runtime.answerQuestion(UserAnswer(text = "A"))
        job.join()
        assertEquals("A", answer?.text)
        assertEquals(AgentStatus.RUNNING, runtime.state.value.status)
        assertNull(runtime.state.value.pendingQuestion)
    }
}
