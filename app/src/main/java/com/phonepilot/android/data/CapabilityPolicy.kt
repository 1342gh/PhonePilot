package com.phonepilot.android.data

import com.phonepilot.android.util.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** How a capability category behaves when a tool in that category is requested. */
enum class CapabilityAccess(val label: String) {
    DENY("禁止"),
    ASK("询问"),
    ALLOW("允许")
}

/**
 * Coarse capability groups used by the per-category permission matrix. Read-only tools are
 * always grouped under OBSERVE; mutating tools are grouped by what they change.
 */
enum class CapabilityCategory(val label: String, val hint: String) {
    OBSERVE("读取与观察", "只读工具：状态/环境检测、应用与文件读取、lsposed list 等；每轮自动屏幕快照不在表内"),
    UI("界面操作", "点击、长按、滚动、输入、滑动、全局动作"),
    APPS("应用管理", "启动应用、打开设置/URI、暂停/安装/卸载"),
    DEVICE("设备设置", "亮度、音量、网络、开关、多用户"),
    FILES("文件修改", "写入、创建、移动、复制、删除"),
    SHELL("Shell 命令", "shell_exec（只读白名单命令仍归入读取与观察）"),
    LSPOSED("LSPosed / Hook", "LSPosed 控制、桥接写入和 Hook 的修改操作"),
    MCP("外部 MCP", "已连接的远程 MCP 工具"),
    OTHER("其他工具", "未归类的修改类工具")
}

/**
 * Permission matrices. A standard [PermissionMode] is a named preset; CUSTOM stores an
 * explicit per-category map in AppSettings.capabilityPolicyJson. The map always covers every
 * category so a corrupt/old value falls back to a safe preset per missing category.
 */
object CapabilityPolicies {

    fun preset(mode: PermissionMode): Map<CapabilityCategory, CapabilityAccess> = when (mode) {
        PermissionMode.FULL -> CapabilityCategory.entries.associateWith { CapabilityAccess.ALLOW }
        PermissionMode.CONFIRM -> CapabilityCategory.entries.associateWith { category ->
            if (category == CapabilityCategory.OBSERVE) CapabilityAccess.ALLOW else CapabilityAccess.ASK
        }
        PermissionMode.READ_ONLY -> CapabilityCategory.entries.associateWith { category ->
            if (category == CapabilityCategory.OBSERVE) CapabilityAccess.ALLOW else CapabilityAccess.DENY
        }
        // CUSTOM is only produced with an explicit JSON map. If that map is missing, fall
        // back to the conservative-but-usable confirmation preset.
        PermissionMode.CUSTOM -> preset(PermissionMode.CONFIRM)
    }

    fun all(access: CapabilityAccess): Map<CapabilityCategory, CapabilityAccess> =
        CapabilityCategory.entries.associateWith { access }

    fun effective(settings: AppSettings): Map<CapabilityCategory, CapabilityAccess> =
        if (settings.permissionMode == PermissionMode.CUSTOM) {
            decode(settings.capabilityPolicyJson)
        } else {
            preset(settings.permissionMode)
        }

    fun encode(policy: Map<CapabilityCategory, CapabilityAccess>): String =
        buildJsonObject {
            CapabilityCategory.entries.forEach { category ->
                put(category.name, (policy[category] ?: CapabilityAccess.DENY).name)
            }
        }.toString()

    /** Decodes a stored map, filling missing or invalid entries from the CONFIRM preset. */
    fun decode(json: String): Map<CapabilityCategory, CapabilityAccess> {
        val fallback = preset(PermissionMode.CONFIRM)
        if (json.isBlank()) return fallback
        val obj = runCatching { Json.instance.parseToJsonElement(json) as? JsonObject }.getOrNull()
            ?: return fallback
        return CapabilityCategory.entries.associateWith { category ->
            val value = (obj[category.name] as? JsonPrimitive)?.content
            CapabilityAccess.entries.firstOrNull { it.name == value } ?: fallback.getValue(category)
        }
    }

    /** The named preset matching [policy] exactly, or null for a custom matrix. */
    fun standardModeFor(policy: Map<CapabilityCategory, CapabilityAccess>): PermissionMode? =
        listOf(PermissionMode.READ_ONLY, PermissionMode.CONFIRM, PermissionMode.FULL)
            .firstOrNull { preset(it) == policy }
}
