package com.phonepilot.android

import com.phonepilot.android.agent.BatchClass
import com.phonepilot.android.agent.MAX_BATCH_TOOL_CALLS
import com.phonepilot.android.agent.PolicyDecision
import com.phonepilot.android.agent.batchAuthorizationAllowed
import com.phonepilot.android.agent.batchClassFor
import com.phonepilot.android.tools.RiskLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolBatchPolicyTest {

    @Test
    fun batchesReadsAndStateOnlyMutationsButNotUiOrControlTools() {
        assertEquals(BatchClass.READ, batchClassFor("get_environment_info", RiskLevel.OBSERVE, false))
        assertEquals(BatchClass.READ, batchClassFor("file_read", RiskLevel.OBSERVE, false))
        assertEquals(BatchClass.READ, batchClassFor("observe_screen", RiskLevel.OBSERVE, false))
        assertEquals(BatchClass.READ, batchClassFor("update_task_board", RiskLevel.OBSERVE, false))

        assertEquals(BatchClass.STATE_MUTATION, batchClassFor("device_control", RiskLevel.HIGH, false))
        assertEquals(BatchClass.STATE_MUTATION, batchClassFor("file_write", RiskLevel.HIGH, false))
        assertEquals(BatchClass.STATE_MUTATION, batchClassFor("app_control", RiskLevel.HIGH, false))
        assertEquals(BatchClass.STATE_MUTATION, batchClassFor("shell_exec", RiskLevel.HIGH, false))
        assertEquals(BatchClass.STATE_MUTATION, batchClassFor("ffmpeg", RiskLevel.HIGH, false))
        assertEquals(BatchClass.STATE_MUTATION, batchClassFor("android_image", RiskLevel.HIGH, false))

        assertEquals(BatchClass.UNSUPPORTED, batchClassFor("ui_tap", RiskLevel.LOW, false))
        assertEquals(BatchClass.UNSUPPORTED, batchClassFor("launch_app", RiskLevel.LOW, false))
        assertEquals(BatchClass.UNSUPPORTED, batchClassFor("system_user_control", RiskLevel.HIGH, false))
        assertEquals(BatchClass.UNSUPPORTED, batchClassFor("lsposed_control", RiskLevel.HIGH, false))
        assertEquals(BatchClass.UNSUPPORTED, batchClassFor("finish", RiskLevel.OBSERVE, false))
        assertEquals(BatchClass.UNSUPPORTED, batchClassFor("ask_user", RiskLevel.OBSERVE, false))
        assertEquals(BatchClass.UNSUPPORTED, batchClassFor("submit_plan", RiskLevel.OBSERVE, false))
        assertEquals(BatchClass.UNSUPPORTED, batchClassFor("wait_for", RiskLevel.OBSERVE, false))
        assertEquals(BatchClass.UNSUPPORTED, batchClassFor("shell_exec", RiskLevel.HIGH, true))
    }

    @Test
    fun batchLimitIsRaisedToEightAndAuthorizationNeverBypassesBlock() {
        assertEquals(8, MAX_BATCH_TOOL_CALLS)
        assertTrue(batchAuthorizationAllowed(PolicyDecision.AUTO, false))
        assertTrue(batchAuthorizationAllowed(PolicyDecision.CONFIRM, true))
        assertFalse(batchAuthorizationAllowed(PolicyDecision.CONFIRM, false))
        assertFalse(batchAuthorizationAllowed(PolicyDecision.BLOCK, true))
    }
}
