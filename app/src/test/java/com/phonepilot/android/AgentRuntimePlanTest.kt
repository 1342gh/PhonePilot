package com.phonepilot.android

import com.phonepilot.android.agent.AgentRuntime
import com.phonepilot.android.agent.AgentStatus
import com.phonepilot.android.agent.PlanProposal
import com.phonepilot.android.agent.PlanReviewDecision
import com.phonepilot.android.agent.PlanReviewResponse
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AgentRuntimePlanTest {

    @Test
    fun submittedPlanWaitsForReviewAndStaysVisibleAfterApproval() = runTest {
        val runtime = AgentRuntime()
        runtime.start("task")
        val plan = PlanProposal("标题", "1. 查看\n2. 执行")
        var response: PlanReviewResponse? = null
        val job = launch { response = runtime.submitPlan(plan) }
        runCurrent()

        assertEquals(AgentStatus.WAITING_PLAN, runtime.state.value.status)
        assertEquals(plan, runtime.state.value.pendingPlanReview)
        assertEquals(plan, runtime.state.value.currentPlan)

        runtime.respondPlanReview(PlanReviewDecision.APPROVE)
        job.join()
        assertEquals(PlanReviewDecision.APPROVE, response?.decision)
        assertEquals(AgentStatus.RUNNING, runtime.state.value.status)
        assertNull(runtime.state.value.pendingPlanReview)
        assertEquals(plan, runtime.state.value.currentPlan)
    }
}
