package com.phonepilot.android

import com.phonepilot.android.access.NodeInfo
import com.phonepilot.android.access.ScreenSnapshot
import com.phonepilot.android.agent.RestrictedSurfaces
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RestrictedSurfacesTest {

    private fun node(ref: String, label: String) = NodeInfo(
        ref = ref,
        className = "android.widget.Button",
        text = label,
        contentDescription = null,
        viewId = null,
        left = 0, top = 0, right = 100, bottom = 100,
        isClickable = true,
        isLongClickable = false,
        isEditable = false,
        isScrollable = false,
        isChecked = false,
        isEnabled = true,
        isFocused = false,
        isPassword = false,
        inputType = 0
    )

    private fun snapshot(pkg: String, vararg labels: String) = ScreenSnapshot(
        packageName = pkg,
        activityName = null,
        title = null,
        isLocked = false,
        timestamp = 0,
        generation = 1,
        nodes = labels.mapIndexed { i, label -> node("n$i", label) }
    )

    @Test
    fun ownAppIsProtectedFromAgentUiActions() {
        assertTrue(RestrictedSurfaces.isRestricted(snapshot("com.phonepilot.android", "保存模型"), emptySet()))
    }

    @Test
    fun appSwitchInterceptorIsProtected() {
        val s = snapshot("com.alphi.activitystartmanager", "PhonePilot 想要打开 X，是否允许", "拒绝", "同意")
        assertTrue(RestrictedSurfaces.isRestricted(s, emptySet()))
    }

    @Test
    fun commonPermissionPromptIsProtected() {
        val s = snapshot("com.android.permissioncontroller", "要允许此应用访问吗", "允许", "不允许")
        assertTrue(RestrictedSurfaces.isRestricted(s, emptySet()))
    }

    @Test
    fun settingsAccessibilityPageIsProtected() {
        val s = snapshot("com.android.settings", "无障碍", "PhonePilot 屏幕自动化")
        assertTrue(RestrictedSurfaces.isRestricted(s, emptySet()))
    }

    @Test
    fun normalFixtureScreenIsNotRestricted() {
        val s = snapshot("com.phonepilot.fixture", "计算 12×7", "结果：", "读取输入")
        assertFalse(RestrictedSurfaces.isRestricted(s, emptySet()))
    }

    @Test
    fun userBlockedPackagesAreHonored() {
        val s = snapshot("com.example.bank", "转账", "确认")
        assertTrue(RestrictedSurfaces.isRestricted(s, setOf("com.example.bank")))
    }
}
