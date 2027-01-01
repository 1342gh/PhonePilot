package com.phonepilot.android.tools

import com.phonepilot.android.agent.AgentServices
import com.phonepilot.android.agent.AgentRuntime
import com.phonepilot.android.data.AppSettings
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

enum class RiskLevel(val label: String) {
    OBSERVE("观察"),
    LOW("低"),
    HIGH("高"),
    PROHIBITED("禁止")
}

data class RiskAssessment(val level: RiskLevel, val message: String)

data class ToolResult(
    val ok: Boolean,
    val message: String,
    val structured: JsonObject? = null
) {
    fun toJsonString(): String {
        val obj = buildJsonObject {
            put("ok", ok)
            put("message", message)
            if (structured != null) put("structured", structured)
        }
        return obj.toString()
    }
}

data class ToolContext(
    val services: AgentServices,
    val settings: AppSettings,
    val runtime: AgentRuntime
)

interface Tool {
    val name: String
    val description: String
    val parameters: JsonObject
    fun assess(input: JsonObject): RiskAssessment
    suspend fun execute(input: JsonObject, ctx: ToolContext): ToolResult
}

class ToolRegistry(tools: List<Tool>) {
    private val byName = tools.associateBy { it.name }

    fun all(): List<Tool> = byName.values.toList()

    fun get(name: String): Tool? = byName[name]

    fun definitions(): List<com.phonepilot.android.llm.ToolDefinition> = all().map {
        com.phonepilot.android.llm.ToolDefinition(
            function = com.phonepilot.android.llm.ToolFunctionDefinition(it.name, it.description, it.parameters)
        )
    }
}
