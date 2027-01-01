package com.phonepilot.android.agent

import com.phonepilot.android.access.ScreenSnapshot

/**
 * Surfaces whose confirmation/security decisions belong to the user, not to the agent.
 * The list is enforced in the runtime, before a UI-mutating tool can run; it is not a prompt rule
 * the model can argue with.
 */
object RestrictedSurfaces {

    val UI_MUTATION_TOOLS = setOf(
        "ui_tap", "ui_long_press", "ui_scroll", "ui_set_text", "ui_swipe", "ui_global_action"
    )

    private val restrictedPackages = setOf(
        "com.phonepilot.android",
        "com.miui.securitycenter",
        "com.miui.securitycore",
        "com.lbe.security.miui",
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller",
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
        "com.miui.packageinstaller",
        "com.alphi.activitystartmanager"
    )

    private val settingsSensitiveKeywords = listOf(
        "无障碍", "设备管理", "USB 调试", "USB调试", "受信任的凭据", "安装未知应用",
        "通知使用权", "显示在其他应用的上层", "修改系统设置", "电池优化", "安全设置", "允许后台启动"
    )

    private val allowButtonLabels = setOf(
        "允许", "始终允许", "本次允许", "仅在使用中允许", "仅在使用该应用时允许",
        "同意", "授权", "安装", "确定允许"
    )

    private val promptCues = listOf(
        "是否允许", "想要打开", "想要访问", "授予", "权限", "始终允许", "本次允许",
        "设备管理", "USB 调试", "USB调试", "想要安装"
    )

    fun isRestricted(snapshot: ScreenSnapshot, userBlockedPackages: Set<String>): Boolean {
        val packageName = snapshot.packageName
        if (packageName.isBlank()) return false
        if (packageName in userBlockedPackages) return true
        if (packageName in restrictedPackages) return true

        val labels = snapshot.nodes.mapNotNull { it.label }.filter { it.isNotBlank() }
        if (labels.isEmpty()) return false
        val text = labels.joinToString("\n")

        if (packageName == "com.android.settings" || packageName == "com.miui.securitycenter") {
            if (settingsSensitiveKeywords.any { it in text }) return true
        }

        val hasAllowButton = labels.any { it.trim() in allowButtonLabels }
        return hasAllowButton && promptCues.any { it in text }
    }
}
