package com.phonepilot.android.tools

import com.phonepilot.android.tools.Schemas.bool
import com.phonepilot.android.tools.Schemas.int
import com.phonepilot.android.tools.Schemas.obj
import com.phonepilot.android.tools.Schemas.str
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class ObserveScreenTool : Tool {
    override val name = "observe_screen"
    override val description = "读取当前屏幕的节点树（无障碍或 Root/ADB 回退；含可点/可输入/可滚动标记和节点引用）。"
    override val parameters = obj(
        "include_image" to bool("是否附带截图（当前版本截图仅本地保存，不会发送给模型）")
    )

    override fun assess(input: JsonObject) = RiskAssessment(RiskLevel.OBSERVE, "只读观察")

    override suspend fun execute(input: JsonObject, ctx: ToolContext): ToolResult {
        val snapshot = ctx.services.automation.observe(false)
            ?: return ToolResult(false, "无障碍未连接，且 Root/Shizuku 回退不可用。请启用无障碍，或在设置中授权 Root/Shizuku。")
        val structured = buildJsonObject {
            put("package", snapshot.packageName)
            put("locked", snapshot.isLocked)
            put("node_count", snapshot.nodes.size)
        }
        return ToolResult(true, snapshot.toPromptText(), structured)
    }
}

class GetDeviceStatusTool : Tool {
    override val name = "get_device_status"
    override val description = "快速读取只读的设备状态概览：Android 版本/SDK、品牌型号、安全补丁、内核、CPU ABI、运行时间、内存、存储、屏幕，以及电池、充电、亮屏、锁屏、WiFi、亮度、媒体音量、铃声模式。详细硬件检测用 get_hardware_info，系统/运行环境检测用 get_environment_info。"
    override val parameters = obj()

    override fun assess(input: JsonObject) = RiskAssessment(RiskLevel.OBSERVE, "只读设备状态")

    override suspend fun execute(input: JsonObject, ctx: ToolContext): ToolResult {
        val status = ctx.services.deviceController.status().toText()
        val backend = ctx.services.shellGateway.backendName()
        return ToolResult(true, "$status\nShell 后端=${backend ?: "无"}")
    }
}

class WaitForTool : Tool {
    override val name = "wait_for"
    override val description = "等待某段文字或某个包名出现/消失（最多约 timeout_seconds 秒）。"
    override val parameters = obj(
        "predicate" to str("要等待的文字或 \"package:包名\"；留空则等待界面变化"),
        "timeout_seconds" to int("超时秒数，默认 10"),
        "invert" to bool("为 true 时等待条件消失")
    )

    override fun assess(input: JsonObject) = RiskAssessment(RiskLevel.OBSERVE, "只读等待")

    override suspend fun execute(input: JsonObject, ctx: ToolContext): ToolResult {
        val predicate = Args.str(input, "predicate")
        val timeout = (Args.int(input, "timeout_seconds") ?: 10).coerceIn(1, 60)
        val invert = Args.bool(input, "invert") ?: false

        val matched = withTimeoutOrNull(timeout * 1000L) {
            while (true) {
                val snapshot = ctx.services.automation.observe(false) ?: return@withTimeoutOrNull null
                val found = matches(snapshot, predicate)
                if (if (invert) !found else found) return@withTimeoutOrNull true
                delay(1000)
            }
            @Suppress("UNREACHABLE_CODE")
            false
        }
        return if (matched == true) {
            ToolResult(true, if (invert) "条件已消失" else "条件已满足：${predicate ?: "界面已变化"}")
        } else {
            ToolResult(false, "等待超时（${timeout}s）：${predicate ?: "界面未变化"}")
        }
    }

    private fun matches(snapshot: com.phonepilot.android.access.ScreenSnapshot, predicate: String?): Boolean {
        if (predicate == null || predicate.isBlank()) return true
        if (predicate.startsWith("package:")) {
            return snapshot.packageName == predicate.removePrefix("package:")
        }
        return snapshot.nodes.any { it.label?.contains(predicate, ignoreCase = true) == true }
    }
}
