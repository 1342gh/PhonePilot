package com.phonepilot.android

import com.phonepilot.android.tools.AppControlTool
import com.phonepilot.android.tools.DeviceControlTool
import com.phonepilot.android.tools.LsposedControlTool
import com.phonepilot.android.tools.RiskLevel
import com.phonepilot.android.tools.SystemUserControlTool
import com.phonepilot.android.tools.ToolRegistry
import com.phonepilot.android.tools.parseAndroidUsers
import com.phonepilot.android.tools.parseControlState
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ControlToolsTest {
    @Test
    fun parsesControlStates() {
        listOf("on", "true", "1", "enable", "enabled", " ON ").forEach {
            assertEquals("expected $it to be true", true, parseControlState(it))
        }
        listOf("off", "false", "0", "disable", "disabled").forEach {
            assertEquals("expected $it to be false", false, parseControlState(it))
        }
        assertNull(parseControlState("maybe"))
        assertNull(parseControlState(null))
    }

    @Test
    fun parsesAndroidUsers() {
        val users = parseAndroidUsers(
            "Users:\n\tUserInfo{0:机主:c13} running\n\tUserInfo{10:工作空间:410} running\n\tUserInfo{11:访客:404}"
        )
        assertEquals(listOf(0, 10, 11), users.map { it.id })
        assertEquals("机主", users[0].name)
        assertTrue(users[0].running)
        assertTrue(users[1].running)
        assertFalse(users[2].running)
    }

    @Test
    fun controlToolRisksAndRegistryNames() {
        val device = DeviceControlTool()
        val app = AppControlTool()
        val users = SystemUserControlTool()
        val lsp = LsposedControlTool()
        val registry = ToolRegistry(listOf(device, app, users, lsp))
        assertNotNull(registry.get("device_control"))
        assertNotNull(registry.get("app_control"))
        assertNotNull(registry.get("system_user_control"))
        assertNotNull(registry.get("lsposed_control"))
        assertEquals(RiskLevel.HIGH, device.assess(buildJsonObject { put("action", "wifi") }).level)
        assertEquals(RiskLevel.HIGH, app.assess(buildJsonObject { put("action", "force_stop") }).level)
        assertEquals(RiskLevel.OBSERVE, users.assess(buildJsonObject { put("action", "list") }).level)
        assertEquals(RiskLevel.HIGH, users.assess(buildJsonObject { put("action", "remove") }).level)
        assertEquals(RiskLevel.OBSERVE, lsp.assess(buildJsonObject { put("action", "list") }).level)
        assertEquals(RiskLevel.HIGH, lsp.assess(buildJsonObject { put("action", "add_scope") }).level)
    }
}
