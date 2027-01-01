package com.phonepilot.android

import com.phonepilot.android.data.CapabilityAccess
import com.phonepilot.android.data.CapabilityCategory
import com.phonepilot.android.data.CapabilityPolicies
import com.phonepilot.android.data.PermissionMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CapabilityPolicyTest {

    @Test
    fun standardPresetsMatchTheThreeQuickModes() {
        val readOnly = CapabilityPolicies.preset(PermissionMode.READ_ONLY)
        assertEquals(CapabilityAccess.ALLOW, readOnly[CapabilityCategory.OBSERVE])
        assertEquals(CapabilityAccess.DENY, readOnly[CapabilityCategory.SHELL])

        val confirm = CapabilityPolicies.preset(PermissionMode.CONFIRM)
        assertEquals(CapabilityAccess.ALLOW, confirm[CapabilityCategory.OBSERVE])
        assertEquals(CapabilityAccess.ASK, confirm[CapabilityCategory.UI])

        val full = CapabilityPolicies.preset(PermissionMode.FULL)
        assertEquals(1, full.values.toSet().size)
        assertEquals(CapabilityAccess.ALLOW, full[CapabilityCategory.FILES])
        assertEquals(PermissionMode.FULL, CapabilityPolicies.standardModeFor(full))
        assertEquals(PermissionMode.READ_ONLY, CapabilityPolicies.standardModeFor(readOnly))
    }

    @Test
    fun customMapRoundTripsAndFillsMissingCategoriesFromConfirm() {
        val custom = CapabilityPolicies.preset(PermissionMode.CONFIRM) + mapOf(
            CapabilityCategory.UI to CapabilityAccess.ALLOW,
            CapabilityCategory.SHELL to CapabilityAccess.DENY
        )
        val decoded = CapabilityPolicies.decode(CapabilityPolicies.encode(custom))
        assertEquals(custom, decoded)
        assertEquals(CapabilityAccess.ALLOW, decoded[CapabilityCategory.UI])
        assertEquals(CapabilityAccess.DENY, decoded[CapabilityCategory.SHELL])
        assertNull(CapabilityPolicies.standardModeFor(custom))
    }

    @Test
    fun allDenyOrAllAskIsNotMistakenForAStandardPreset() {
        val allDeny = CapabilityPolicies.all(CapabilityAccess.DENY)
        val allAsk = CapabilityPolicies.all(CapabilityAccess.ASK)
        assertNull(CapabilityPolicies.standardModeFor(allDeny))
        assertNull(CapabilityPolicies.standardModeFor(allAsk))
        assertEquals(CapabilityAccess.DENY, CapabilityPolicies.decode(CapabilityPolicies.encode(allDeny))[CapabilityCategory.OBSERVE])
        assertEquals(CapabilityAccess.ASK, CapabilityPolicies.decode(CapabilityPolicies.encode(allAsk))[CapabilityCategory.SHELL])
    }
}
