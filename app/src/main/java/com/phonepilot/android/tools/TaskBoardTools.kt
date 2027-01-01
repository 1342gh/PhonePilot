package com.phonepilot.android.tools

import com.phonepilot.android.agent.AgentTask
import com.phonepilot.android.tools.Schemas.obj
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Local progress checklist for complex runs. It never touches the device itself. */
class UpdateTaskBoardTool : Tool {
    override val name = "update_task_board"
    override val description =
        "更新当前任务的进度清单（任务板）。用于多步骤复杂任务：开始时列出 3-8 个具体步骤，执行中在开始、完成或受阻时更新。" +
            "每组任务的首次调用会把任务板设为你传入的完整列表；之后也要传完整列表（覆盖旧列表，不要只传改动的行）。" +
            "状态只能是 todo（待办）、doing（进行中）、done（已完成）、blocked（受阻）；同一时刻最多一项 doing。" +
            "最多 12 项；简单任务不需要使用。"
    override val parameters = obj(
        "tasks" to buildJsonObject {
            put("type", "array")
            put("description", "完整任务清单，覆盖当前任务板；最多 12 项")
            put("maxItems", 12)
            put("items", buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    put("id", buildJsonObject {
                        put("type", "string")
                        put("description", "简短稳定的 id；省略时自动生成 t1、t2…")
                    })
                    put("title", buildJsonObject {
                        put("type", "string")
                        put("description", "具体可验证的步骤")
                    })
                    put("status", buildJsonObject {
                        put("type", "string")
                        put("enum", buildJsonArray {
                            listOf("todo", "doing", "done", "blocked").forEach { add(JsonPrimitive(it)) }
                        })
                    })
                    put("note", buildJsonObject {
                        put("type", "string")
                        put("description", "可选：进度或受阻原因")
                    })
                })
                put("required", buildJsonArray {
                    add(JsonPrimitive("title"))
                    add(JsonPrimitive("status"))
                })
            })
        }
    )

    override fun assess(input: JsonObject) = RiskAssessment(RiskLevel.OBSERVE, "更新本地任务进度")

    override suspend fun execute(input: JsonObject, ctx: ToolContext): ToolResult {
        val array = input["tasks"] as? JsonArray
            ?: return ToolResult(false, "缺少 tasks 数组。请传完整任务列表。")
        if (array.size > 12) return ToolResult(false, "任务板最多 12 项，请合并或删减后再更新。")

        val seen = mutableSetOf<String>()
        val tasks = mutableListOf<AgentTask>()
        for ((position, element) in array.withIndex()) {
            val row = element as? JsonObject
                ?: return ToolResult(false, "tasks 的第 ${position + 1} 项不是对象。")
            val title = Args.str(row, "title")?.trim().orEmpty()
            if (title.isEmpty()) return ToolResult(false, "tasks 的第 ${position + 1} 项缺少 title。")
            if (title.length > 160) return ToolResult(false, "任务标题太长（最多 160 字）。")
            val status = Args.str(row, "status")?.trim()?.lowercase() ?: "todo"
            if (status !in TASK_STATUSES) {
                return ToolResult(false, "无效状态「$status」。只能是 todo、doing、done、blocked。")
            }
            val id = Args.str(row, "id")?.trim()?.takeIf { it.isNotEmpty() } ?: "t${position + 1}"
            if (id.length > 40) return ToolResult(false, "任务 id 太长（最多 40 字）。")
            if (!seen.add(id)) return ToolResult(false, "任务 id 重复：$id。每项 id 必须唯一。")
            val note = Args.str(row, "note")?.trim().orEmpty().take(300)
            tasks += AgentTask(id = id, title = title, status = status, note = note)
        }
        if (tasks.count { it.status == "doing" } > 1) {
            return ToolResult(false, "同一时刻最多只能有一项 doing；可以并行推进时也请选主步骤。")
        }
        ctx.runtime.setTasks(tasks)
        if (tasks.isEmpty()) return ToolResult(true, "任务板已清空。")
        val done = tasks.count { it.status == "done" }
        val lines = tasks.joinToString("\n") { task ->
            "${statusMark(task.status)} [${task.id}] ${task.title}" +
                if (task.note.isNotBlank()) " — ${task.note}" else ""
        }
        return ToolResult(true, "任务板已更新：$done/${tasks.size} 完成\n$lines")
    }

    private fun statusMark(status: String): String = when (status) {
        "done" -> "[x]"
        "doing" -> "[>]"
        "blocked" -> "[!]"
        else -> "[ ]"
    }

    companion object {
        val TASK_STATUSES = setOf("todo", "doing", "done", "blocked")
    }
}
