package com.phonepilot.android.agent

import com.phonepilot.android.data.CapabilityAccess
import com.phonepilot.android.data.CapabilityCategory
import com.phonepilot.android.data.CapabilityPolicies
import com.phonepilot.android.data.PermissionMode
import com.phonepilot.android.tools.RiskLevel

/**
 * Maps a tool call to its capability category and enforces the user's permission matrix.
 * PROHIBITED tools are always blocked. Task-control tools (finish, ask_user, task board and
 * request_takeover) are never governed by the capability matrix so a task can still end/ask.
 */
class SafetyPolicy(
    private val capabilities: Map<CapabilityCategory, CapabilityAccess> =
        CapabilityPolicies.preset(PermissionMode.FULL)
) {
    constructor(mode: PermissionMode) : this(CapabilityPolicies.preset(mode))

    fun decide(toolName: String, level: RiskLevel): PolicyDecision {
        if (level == RiskLevel.PROHIBITED) return PolicyDecision.BLOCK
        val category = categoryFor(toolName, level) ?: return PolicyDecision.AUTO
        val access = capabilities[category]
            ?: if (level == RiskLevel.OBSERVE) CapabilityAccess.ALLOW else CapabilityAccess.ASK
        return when (access) {
            CapabilityAccess.DENY -> PolicyDecision.BLOCK
            CapabilityAccess.ASK -> PolicyDecision.CONFIRM
            CapabilityAccess.ALLOW -> PolicyDecision.AUTO
        }
    }

    companion object {
        private val CONTROL_TOOLS = setOf(
            "finish", "request_takeover", "update_task_board", "ask_user", "submit_plan"
        )
        private val UI_TOOLS = setOf(
            "ui_tap", "ui_long_press", "ui_scroll", "ui_set_text", "ui_swipe", "ui_global_action"
        )
        private val APP_TOOLS = setOf("launch_app", "open_settings", "open_uri", "app_control")
        private val DEVICE_TOOLS = setOf("device_control", "system_user_control")
        private val FILE_TOOLS = setOf(
            "file_write", "file_mkdir", "file_move", "file_copy", "file_delete", "file_inspect",
            "file_archive", "ffmpeg", "android_image"
        )
        private val LSPOSED_TOOLS = setOf("lsposed_control", "lsp_bridge", "lsp_hook")

        /**
         * Returns null for task-control tools. OBSERVE tools always map to the read/observe
         * category (including read-only LSPosed queries and allow-listed read-only shell).
         */
        fun categoryFor(toolName: String, level: RiskLevel): CapabilityCategory? = when {
            toolName in CONTROL_TOOLS -> null
            level == RiskLevel.OBSERVE -> CapabilityCategory.OBSERVE
            toolName.startsWith("mcp") -> CapabilityCategory.MCP
            toolName in UI_TOOLS -> CapabilityCategory.UI
            toolName in APP_TOOLS -> CapabilityCategory.APPS
            toolName in DEVICE_TOOLS -> CapabilityCategory.DEVICE
            toolName in FILE_TOOLS -> CapabilityCategory.FILES
            toolName == "shell_exec" -> CapabilityCategory.SHELL
            toolName in LSPOSED_TOOLS -> CapabilityCategory.LSPOSED
            else -> CapabilityCategory.OTHER
        }
    }
}
