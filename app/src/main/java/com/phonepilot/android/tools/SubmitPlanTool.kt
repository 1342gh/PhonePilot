package com.phonepilot.android.tools

import com.phonepilot.android.agent.PlanProposal
import com.phonepilot.android.agent.PlanReviewDecision
import com.phonepilot.android.tools.Schemas.obj
import com.phonepilot.android.tools.Schemas.str
import kotlinx.serialization.json.JsonObject

/**
 * Presents a complete Markdown plan to the user for review. The run waits for approval; only after
 * approval does AgentEngine exit plan mode and allow modifying tools.
 */
class SubmitPlanTool : Tool {
    override val name = "submit_plan"
    override val description =
        "在计划模式中提交一份完整、可执行的计划给用户审查（不是最终答复）。" +
            "计划越具体越好：目标、要操作的应用/页面、关键步骤、涉及的文件/设置、验证方式、风险与回滚。" +
            "提交后运行会暂停：用户批准后自动退出计划模式，你可以继续执行；用户要求修改时会收到修改意见，请修订后再次 submit_plan。" +
            "未获批准前不能执行修改；不要用 finish 代替提交计划。计划内容使用 Markdown。"
    override val parameters = obj(
        "title" to str("计划标题（建议 6-40 字）"),
        "content" to str("完整计划的 Markdown 正文；最多 12000 字，要具体可执行")
    )

    override fun assess(input: JsonObject) =
        RiskAssessment(RiskLevel.OBSERVE, "提交计划给用户审查")

    override suspend fun execute(input: JsonObject, ctx: ToolContext): ToolResult {
        val title = Args.str(input, "title")?.trim().orEmpty()
        val content = Args.str(input, "content")?.trim().orEmpty()
        if (title.isEmpty()) return ToolResult(false, "缺少 title。")
        if (content.isEmpty()) return ToolResult(false, "缺少 content。")
        if (title.length > 120) return ToolResult(false, "title 太长（最多 120 字）。")
        if (content.length > 12000) return ToolResult(false, "content 太长（最多 12000 字），请精简为可执行的要点。")
        val response = ctx.runtime.submitPlan(PlanProposal(title = title, content = content))
        return when (response.decision) {
            PlanReviewDecision.APPROVE -> ToolResult(
                true,
                "用户已批准计划。系统已退出计划模式；现在可以按计划执行修改，完成后调用 finish 汇报结果。"
            )
            PlanReviewDecision.REQUEST_CHANGES -> {
                val feedback = response.feedback.trim().ifEmpty { "请根据用户意见修订计划。" }
                ToolResult(
                    false,
                    "用户要求修改计划：$feedback\n请修订后再次调用 submit_plan 提交新的完整计划；当前仍在计划模式，修改工具会被阻止。"
                )
            }
        }
    }
}
