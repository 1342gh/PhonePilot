package com.phonepilot.android.tools

import android.accessibilityservice.AccessibilityService
import com.phonepilot.android.tools.Schemas.bool
import com.phonepilot.android.tools.Schemas.num
import com.phonepilot.android.tools.Schemas.obj
import com.phonepilot.android.tools.Schemas.str
import kotlinx.serialization.json.JsonObject

class UiTapTool : Tool {
    override val name = "ui_tap"
    override val description = "点击节点（ref）或屏幕坐标（x,y，单位像素）。坐标点击目标未知，属于高风险操作。"
    override val parameters = obj(
        "ref" to str("来自 observe_screen 的节点引用；与坐标二选一，优先 ref"),
        "x" to num("目标点 x 坐标（像素）"),
        "y" to num("目标点 y 坐标（像素）")
    )

    override fun assess(input: JsonObject): RiskAssessment =
        if (Args.str(input, "ref") != null) RiskAssessment(RiskLevel.LOW, "按节点点击")
        else RiskAssessment(RiskLevel.HIGH, "坐标点击目标未知（高风险）")

    override suspend fun execute(input: JsonObject, ctx: ToolContext): ToolResult {
        val ref = Args.str(input, "ref")
        if (ref != null) {
            val ok = ctx.services.automation.click(ref)
            return ToolResult(ok, if (ok) "已点击节点 $ref" else "点击失败：节点可能已失效")
        }
        val x = Args.float(input, "x") ?: return ToolResult(false, "缺少坐标 x")
        val y = Args.float(input, "y") ?: return ToolResult(false, "缺少坐标 y")
        val ok = ctx.services.automation.tap(x, y)
        return ToolResult(ok, if (ok) "已点击坐标 ($x,$y)" else "坐标点击失败")
    }
}

class UiLongPressTool : Tool {
    override val name = "ui_long_press"
    override val description = "长按节点（ref）或屏幕坐标（x,y）。"
    override val parameters = obj(
        "ref" to str("节点引用，优先于坐标"),
        "x" to num("x 坐标"),
        "y" to num("y 坐标")
    )

    override fun assess(input: JsonObject): RiskAssessment =
        if (Args.str(input, "ref") != null) RiskAssessment(RiskLevel.LOW, "按节点长按")
        else RiskAssessment(RiskLevel.HIGH, "坐标长按目标未知（高风险）")

    override suspend fun execute(input: JsonObject, ctx: ToolContext): ToolResult {
        val ref = Args.str(input, "ref")
        if (ref != null) {
            val ok = ctx.services.automation.longClick(ref)
            return ToolResult(ok, if (ok) "已长按节点 $ref" else "长按失败")
        }
        val x = Args.float(input, "x") ?: return ToolResult(false, "缺少坐标 x")
        val y = Args.float(input, "y") ?: return ToolResult(false, "缺少坐标 y")
        val ok = ctx.services.automation.longPress(x, y)
        return ToolResult(ok, if (ok) "已长按坐标 ($x,$y)" else "坐标长按失败")
    }
}

class UiScrollTool : Tool {
    override val name = "ui_scroll"
    override val description = "在可滚动节点上向前/向后滚动。"
    override val parameters = obj(
        "ref" to str("可滚动节点引用"),
        "forward" to bool("true 向下/向后滚动，false 向上/向前滚动，默认 true")
    )

    override fun assess(input: JsonObject) = RiskAssessment(RiskLevel.LOW, "滚动")

    override suspend fun execute(input: JsonObject, ctx: ToolContext): ToolResult {
        val ref = Args.str(input, "ref") ?: return ToolResult(false, "缺少 ref")
        val forward = Args.bool(input, "forward") ?: true
        val ok = ctx.services.automation.scroll(ref, forward)
        return ToolResult(ok, if (ok) "已滚动节点 $ref" else "滚动失败：节点可能不可滚动")
    }
}

class UiSetTextTool : Tool {
    override val name = "ui_set_text"
    override val description = "在可编辑节点中输入文字（会替换原有内容）。密码/验证码等敏感字段会被拒绝。"
    override val parameters = obj(
        "ref" to str("可编辑节点引用"),
        "text" to str("要输入的文本")
    )

    override fun assess(input: JsonObject) = RiskAssessment(RiskLevel.LOW, "输入文本")

    override suspend fun execute(input: JsonObject, ctx: ToolContext): ToolResult {
        val ref = Args.str(input, "ref") ?: return ToolResult(false, "缺少 ref")
        val text = Args.str(input, "text") ?: return ToolResult(false, "缺少 text")
        val snapshot = ctx.services.automation.observe(false)
        val node = snapshot?.nodes?.firstOrNull { it.ref == ref }
        if (node?.isPassword == true) {
            return ToolResult(false, "已拒绝：目标是密码/验证码等敏感输入框，请使用 request_takeover 让用户输入。")
        }
        val ok = ctx.services.automation.setText(ref, text)
        return ToolResult(ok, if (ok) "已输入文本" else "输入失败：节点可能不可编辑或已失效")
    }
}

class UiSwipeTool : Tool {
    override val name = "ui_swipe"
    override val description = "在屏幕上滑动（像素坐标）。"
    override val parameters = obj(
        "x1" to num("起点 x"),
        "y1" to num("起点 y"),
        "x2" to num("终点 x"),
        "y2" to num("终点 y"),
        "duration_ms" to num("时长毫秒，默认 400")
    )

    override fun assess(input: JsonObject) = RiskAssessment(RiskLevel.LOW, "滑动")

    override suspend fun execute(input: JsonObject, ctx: ToolContext): ToolResult {
        val x1 = Args.float(input, "x1") ?: return ToolResult(false, "缺少 x1")
        val y1 = Args.float(input, "y1") ?: return ToolResult(false, "缺少 y1")
        val x2 = Args.float(input, "x2") ?: return ToolResult(false, "缺少 x2")
        val y2 = Args.float(input, "y2") ?: return ToolResult(false, "缺少 y2")
        val duration = (Args.float(input, "duration_ms") ?: 400f).toLong().coerceIn(0, 5000)
        val ok = ctx.services.automation.swipe(x1, y1, x2, y2, duration)
        return ToolResult(ok, if (ok) "已滑动" else "滑动失败")
    }
}

class UiGlobalActionTool : Tool {
    override val name = "ui_global_action"
    override val description = "执行系统全局动作：back/home/recents/notifications/quick_settings/lock。"
    override val parameters = obj("action" to str("back | home | recents | notifications | quick_settings | lock"))

    override fun assess(input: JsonObject): RiskAssessment {
        val action = Args.str(input, "action")?.lowercase()
        return if (action == "lock") RiskAssessment(RiskLevel.HIGH, "锁屏会打断当前任务")
        else RiskAssessment(RiskLevel.LOW, "系统全局动作")
    }

    override suspend fun execute(input: JsonObject, ctx: ToolContext): ToolResult {
        val code = when (Args.str(input, "action")?.lowercase()) {
            "back" -> AccessibilityService.GLOBAL_ACTION_BACK
            "home" -> AccessibilityService.GLOBAL_ACTION_HOME
            "recents" -> AccessibilityService.GLOBAL_ACTION_RECENTS
            "notifications" -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
            "quick_settings" -> AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS
            "lock" -> AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN
            else -> return ToolResult(false, "未知全局动作")
        }
        val ok = ctx.services.automation.globalAction(code)
        return ToolResult(ok, if (ok) "已执行全局动作" else "全局动作失败")
    }
}
