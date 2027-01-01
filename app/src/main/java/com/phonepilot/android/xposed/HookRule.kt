package com.phonepilot.android.xposed

import org.json.JSONArray
import org.json.JSONObject

/** A declarative, persisted per-app hook rule handled by AI控制台's LSPosed module. */
internal data class HookRule(
    val id: String,
    val className: String,
    val methodName: String,
    val paramTypes: List<String>,
    val mode: String,
    val value: String? = null,
    val argIndex: Int? = null
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("className", className)
        .put("methodName", methodName)
        .put("paramTypes", JSONArray(paramTypes))
        .put("mode", mode)
        .apply {
            if (value != null) put("value", value)
            if (argIndex != null) put("argIndex", argIndex)
        }

    fun signature(): String =
        "$className.${methodName}(${paramTypes.joinToString(",")})"

    companion object {
        private val validModes = setOf("log", "skip", "return", "arg", "after")

        fun fromJson(obj: JSONObject): HookRule {
            val id = obj.optString("id").trim()
            require(id.isNotEmpty()) { "hook id is empty" }
            val className = obj.optString("className").trim()
            val methodName = obj.optString("methodName").trim()
            require(className.isNotEmpty()) { "className is empty" }
            require(methodName.isNotEmpty()) { "methodName is empty" }
            val mode = obj.optString("mode").trim().lowercase()
            require(mode in validModes) { "mode must be log/skip/return/arg/after" }
            val paramTypes = mutableListOf<String>()
            obj.optJSONArray("paramTypes")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val s = arr.optString(i).trim()
                    if (s.isNotEmpty()) paramTypes += s
                }
            }
            val value = if (obj.has("value") && !obj.isNull("value")) obj.optString("value") else null
            val argIndex = if (obj.has("argIndex") && !obj.isNull("argIndex")) obj.optInt("argIndex") else null
            if (mode == "return" || mode == "after") require(value != null) { "$mode needs value" }
            if (mode == "arg") {
                require(value != null) { "arg needs value" }
                require(argIndex != null && argIndex >= 0) { "arg needs argIndex >= 0" }
            }
            return HookRule(id, className, methodName, paramTypes, mode, value, argIndex)
        }

        fun listFromJson(text: String?): List<HookRule> {
            if (text.isNullOrBlank()) return emptyList()
            val arr = JSONArray(text)
            val result = mutableListOf<HookRule>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                runCatching { fromJson(obj) }.onSuccess { result += it }
            }
            return result
        }

        fun listToJson(rules: List<HookRule>): JSONArray =
            JSONArray().also { arr -> rules.forEach { arr.put(it.toJson()) } }
    }
}
