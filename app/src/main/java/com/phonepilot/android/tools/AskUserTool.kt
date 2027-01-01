package com.phonepilot.android.tools

import com.phonepilot.android.agent.UserAnswer
import com.phonepilot.android.agent.UserQuestion
import com.phonepilot.android.tools.Schemas.bool
import com.phonepilot.android.tools.Schemas.obj
import com.phonepilot.android.tools.Schemas.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Asks the user a focused question mid-run. The run waits until an option, custom text, or skip arrives. */
class AskUserTool : Tool {
    override val name = "ask_user"
    override val description =
        "在任务执行中向用户提问，适合需要用户偏好、缺失信息或两个方案选择时。" +
            "question 要具体简短；options 是 0-4 个简短选项，allow_free_text=true 时用户也可自由输入。" +
            "不要用它询问密码、支付、验证码或系统授权弹窗（这些用 request_takeover）；" +
            "不要在能自己安全查清的问题上反复询问。用户跳过时会收到 skipped 提示，请基于已有信息继续或说明限制。"
    override val parameters = obj(
        "question" to str("向用户提出的问题（尽量一句话，最多 600 字）"),
        "options" to buildJsonObject {
            put("type", "array")
            put("maxItems", 4)
            put("description", "可选：0-4 个简短选项，用户点选后会作为回答返回")
            put("items", buildJsonObject {
                put("type", "string")
                put("description", "一个简短选项（最多 80 字）")
            })
        },
        "allow_free_text" to bool("是否允许用户自由输入（默认 true）；false 时至少给一个选项")
    )

    override fun assess(input: JsonObject) = RiskAssessment(RiskLevel.OBSERVE, "向用户提问")

    override suspend fun execute(input: JsonObject, ctx: ToolContext): ToolResult {
        val question = Args.str(input, "question")?.trim().orEmpty()
        if (question.isEmpty()) return ToolResult(false, "缺少 question。")
        if (question.length > 600) return ToolResult(false, "question 太长（最多 600 字），请缩短。")
        val allowFreeText = Args.bool(input, "allow_free_text") ?: true
        val rawOptions = input["options"] as? JsonArray
            ?: return ToolResult(false, "options 必须是数组（可以为空）。")
        if (rawOptions.size > 4) return ToolResult(false, "最多提供 4 个选项。")
        val options = rawOptions.mapNotNull { element ->
            val text = (element as? JsonPrimitive)?.content?.trim().orEmpty()
            if (text.isEmpty()) null else text
        }.distinct()
        if (options.size != rawOptions.size) return ToolResult(false, "options 不能含空项或重复项。")
        if (options.any { it.length > 80 }) return ToolResult(false, "单个选项最多 80 字。")
        if (options.isEmpty() && !allowFreeText) {
            return ToolResult(false, "options 为空时必须允许自由输入（allow_free_text=true）。")
        }
        val answer = ctx.runtime.askUser(
            UserQuestion(question = question, options = options, allowFreeText = allowFreeText)
        )
        if (answer.skipped) {
            return ToolResult(false, "用户跳过了这个问题。请基于已有信息继续，必要时说明没有确认的部分。")
        }
        val text = answer.text?.trim().orEmpty()
        if (text.isEmpty()) return ToolResult(false, "用户的回答为空。")
        return ToolResult(true, "用户回答：$text")
    }
}
