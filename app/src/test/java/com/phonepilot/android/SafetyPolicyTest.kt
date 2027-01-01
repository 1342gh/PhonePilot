package com.phonepilot.android

import com.phonepilot.android.agent.PolicyDecision
import com.phonepilot.android.agent.SafetyPolicy
import com.phonepilot.android.data.CapabilityAccess
import com.phonepilot.android.data.CapabilityCategory
import com.phonepilot.android.data.CapabilityPolicies
import com.phonepilot.android.data.PermissionMode
import com.phonepilot.android.tools.RiskLevel
import org.junit.Assert.assertEquals
import org.junit.Test

class SafetyPolicyTest {

    @Test
    fun prohibitedAlwaysBlockedInBothModes() {
        assertEquals(PolicyDecision.BLOCK, SafetyPolicy(PermissionMode.FULL).decide("shell_exec", RiskLevel.PROHIBITED))
        assertEquals(PolicyDecision.BLOCK, SafetyPolicy(PermissionMode.READ_ONLY).decide("shell_exec", RiskLevel.PROHIBITED))
    }

    @Test
    fun readOnlyAllowsObservationAndBlocksMutation() {
        val policy = SafetyPolicy(PermissionMode.READ_ONLY)
        assertEquals(PolicyDecision.AUTO, policy.decide("file_read", RiskLevel.OBSERVE))
        assertEquals(PolicyDecision.AUTO, policy.decide("lsposed_control", RiskLevel.OBSERVE))
        assertEquals(PolicyDecision.BLOCK, policy.decide("ui_tap", RiskLevel.LOW))
        assertEquals(PolicyDecision.BLOCK, policy.decide("shell_exec", RiskLevel.HIGH))
    }

    @Test
    fun fullAllowsAllNonProhibitedToolsWithoutConfirmation() {
        val policy = SafetyPolicy(PermissionMode.FULL)
        assertEquals(PolicyDecision.AUTO, policy.decide("file_read", RiskLevel.OBSERVE))
        assertEquals(PolicyDecision.AUTO, policy.decide("ui_tap", RiskLevel.LOW))
        assertEquals(PolicyDecision.AUTO, policy.decide("shell_exec", RiskLevel.HIGH))
    }

    @Test
    fun confirmAsksForMutatingToolsButStillAutoRunsObservations() {
        val policy = SafetyPolicy(PermissionMode.CONFIRM)
        assertEquals(PolicyDecision.AUTO, policy.decide("file_read", RiskLevel.OBSERVE))
        assertEquals(PolicyDecision.CONFIRM, policy.decide("ui_tap", RiskLevel.LOW))
        assertEquals(PolicyDecision.CONFIRM, policy.decide("shell_exec", RiskLevel.HIGH))
        assertEquals(PolicyDecision.BLOCK, policy.decide("shell_exec", RiskLevel.PROHIBITED))
    }

    @Test
    fun customMatrixControlsNamedCapabilityCategories() {
        val capabilities = CapabilityPolicies.preset(PermissionMode.CONFIRM).toMutableMap().apply {
            put(CapabilityCategory.UI, CapabilityAccess.ALLOW)
            put(CapabilityCategory.SHELL, CapabilityAccess.DENY)
            put(CapabilityCategory.FILES, CapabilityAccess.ASK)
            put(CapabilityCategory.MCP, CapabilityAccess.DENY)
        }
        val policy = SafetyPolicy(capabilities)
        assertEquals(PolicyDecision.AUTO, policy.decide("ui_tap", RiskLevel.LOW))
        assertEquals(PolicyDecision.BLOCK, policy.decide("shell_exec", RiskLevel.HIGH))
        assertEquals(PolicyDecision.CONFIRM, policy.decide("file_write", RiskLevel.HIGH))
        assertEquals(PolicyDecision.CONFIRM, policy.decide("ffmpeg", RiskLevel.HIGH))
        assertEquals(PolicyDecision.CONFIRM, policy.decide("android_image", RiskLevel.HIGH))
        assertEquals(PolicyDecision.BLOCK, policy.decide("mcp0_0_echo", RiskLevel.HIGH))
        // OBSERVE tools are grouped by risk, not by their product area.
        assertEquals(PolicyDecision.AUTO, policy.decide("lsposed_control", RiskLevel.OBSERVE))
        // Task controls are never gated by the capability matrix.
        assertEquals(PolicyDecision.AUTO, policy.decide("finish", RiskLevel.OBSERVE))
        assertEquals(PolicyDecision.AUTO, policy.decide("ask_user", RiskLevel.OBSERVE))
        assertEquals(PolicyDecision.AUTO, policy.decide("submit_plan", RiskLevel.OBSERVE))
    }
}
