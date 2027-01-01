package com.phonepilot.android.tools

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

object Args {
    fun str(input: JsonObject, key: String): String? = (input[key] as? JsonPrimitive)?.content
    fun int(input: JsonObject, key: String): Int? = (input[key] as? JsonPrimitive)?.content?.toIntOrNull()
    fun float(input: JsonObject, key: String): Float? = (input[key] as? JsonPrimitive)?.content?.toFloatOrNull()
    fun bool(input: JsonObject, key: String): Boolean? =
        (input[key] as? JsonPrimitive)?.content?.toBooleanStrictOrNull()
}

object Schemas {
    fun str(description: String): JsonObject = buildJsonObject {
        put("type", "string")
        put("description", description)
    }

    fun num(description: String): JsonObject = buildJsonObject {
        put("type", "number")
        put("description", description)
    }

    fun int(description: String): JsonObject = buildJsonObject {
        put("type", "integer")
        put("description", description)
    }

    fun bool(description: String): JsonObject = buildJsonObject {
        put("type", "boolean")
        put("description", description)
    }

    fun obj(vararg props: Pair<String, JsonObject>, required: List<String> = emptyList()): JsonObject =
        buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject { props.forEach { put(it.first, it.second) } })
            if (required.isNotEmpty()) {
                put("required", buildJsonArray { required.forEach { add(JsonPrimitive(it)) } })
            }
        }
}
