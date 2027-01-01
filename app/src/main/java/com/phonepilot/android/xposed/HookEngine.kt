package com.phonepilot.android.xposed

import android.content.Context
import android.util.Log
import io.github.libxposed.api.XposedInterface
import org.json.JSONArray
import org.json.JSONObject
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/**
 * AI-authored, declarative per-app hooks. A rule identifies a class/method and one of five safe
 * actions (log, skip, return constant, replace argument, call then return constant). Rules are
 * persisted in the target app's own SharedPreferences and re-applied in every process of that app
 * after Application creation. No arbitrary code is compiled or evaluated here.
 */
internal class HookEngine(private val xposed: XposedInterface) {
    private val handles = LinkedHashMap<String, XposedInterface.HookHandle>()
    private val lock = Any()

    fun applyPersisted(context: Context) {
        val rules = loadRules(context)
        var applied = 0
        for (rule in rules) {
            try {
                synchronized(lock) {
                    installHandleLocked(context, rule)
                    applied++
                }
            } catch (t: Throwable) {
                Log.e(TAG, "failed to apply persisted hook ${rule.id} (${rule.signature()}): ${t.message}", t)
            }
        }
        Log.i(TAG, "applied $applied/${rules.size} persisted hooks in ${context.packageName}")
    }

    fun install(context: Context, ruleJson: String): JSONObject {
        val rule = HookRule.fromJson(JSONObject(ruleJson))
        require(RULE_ID.matches(rule.id)) { "rule id must be 1-64 letters/digits/._-" }
        synchronized(lock) {
            installHandleLocked(context, rule)
            saveRules(context, loadRules(context).filter { it.id != rule.id } + rule)
        }
        return JSONObject()
            .put("rule", rule.toJson())
            .put("signature", rule.signature())
            .put("process", context.packageName)
    }

    fun remove(context: Context, id: String): JSONObject {
        synchronized(lock) {
            handles.remove(id)?.let { runCatching { it.unhook() } }
            val before = loadRules(context)
            val after = before.filter { it.id != id }
            saveRules(context, after)
            return JSONObject().put("id", id).put("removed", before.size != after.size)
        }
    }

    fun clear(context: Context): JSONObject {
        synchronized(lock) {
            val count = handles.size
            handles.values.forEach { runCatching { it.unhook() } }
            handles.clear()
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY).apply()
            return JSONObject().put("cleared_active_handles", count)
        }
    }

    fun list(context: Context): JSONArray {
        val configured = loadRules(context)
        val arr = JSONArray()
        for (rule in configured) {
            val obj = rule.toJson()
            obj.put("active_in_this_process", handles.containsKey(rule.id))
            arr.put(obj)
        }
        return arr
    }

    fun listMethods(context: Context, className: String, methodFilter: String?, limit: Int = 120): JSONObject {
        val cls = Class.forName(className, false, context.classLoader)
        val all = cls.declaredMethods
            .filter { !it.isSynthetic && !it.isBridge }
            .filter { methodFilter.isNullOrBlank() || it.name == methodFilter }
            .sortedWith(compareBy({ it.name }, { it.parameterCount }, { it.parameterTypes.joinToString(",") { p -> p.typeName } }))
        val arr = JSONArray()
        for (m in all.take(limit)) {
            arr.put(
                JSONObject()
                    .put("name", m.name)
                    .put("paramTypes", JSONArray(m.parameterTypes.map { it.typeName }))
                    .put("returnType", m.returnType.typeName)
                    .put("static", Modifier.isStatic(m.modifiers))
                    .put("public", Modifier.isPublic(m.modifiers))
            )
        }
        return JSONObject()
            .put("className", className)
            .put("total", all.size)
            .put("truncated", all.size > limit)
            .put("methods", arr)
    }

    fun activeCount(): Int = synchronized(lock) { handles.size }

    private fun installHandleLocked(context: Context, rule: HookRule) {
        val method = resolveMethod(rule, context.classLoader)
        if (Modifier.isAbstract(method.modifiers) || Modifier.isNative(method.modifiers)) {
            error("method is abstract/native and cannot be hooked: ${rule.signature()}")
        }
        if (rule.mode == "return" || rule.mode == "after") {
            if (method.returnType == Void.TYPE) error("${rule.mode} requires a non-void method")
            convertValue(rule.value!!, method.returnType) // validate before installing
        }
        if (rule.mode == "arg") {
            val idx = rule.argIndex ?: error("arg needs argIndex")
            if (idx !in method.parameterTypes.indices) error("argIndex $idx is out of range")
            convertValue(rule.value!!, method.parameterTypes[idx])
        }

        // Replace an existing handle only after the new rule has been fully validated.
        handles.remove(rule.id)?.let { runCatching { it.unhook() } }
        val handle = xposed.hook(method)
            .setId("ai_console:${rule.id}")
            .intercept(object : XposedInterface.Hooker {
                override fun intercept(chain: XposedInterface.Chain): Any? = interceptRule(rule, method, chain)
            })
        handles[rule.id] = handle
        Log.i(TAG, "installed hook ${rule.id}: ${rule.signature()} mode=${rule.mode}")
    }

    private fun interceptRule(rule: HookRule, method: Method, chain: XposedInterface.Chain): Any? {
        return try {
            when (rule.mode) {
                "log" -> {
                    val result = chain.proceed()
                    try {
                        Log.i(TAG, "hit ${rule.id}: ${rule.signature()} -> ${preview(result)}")
                    } catch (_: Throwable) { /* logging must never affect the target */ }
                    result
                }
                "skip" -> defaultValue(method.returnType)
                "return" -> convertValue(rule.value!!, method.returnType)
                "after" -> {
                    val original = chain.proceed()
                    try {
                        convertValue(rule.value!!, method.returnType)
                    } catch (t: Throwable) {
                        Log.e(TAG, "after-hook ${rule.id} conversion failed: ${t.message}", t)
                        original
                    }
                }
                "arg" -> {
                    val idx = rule.argIndex ?: error("arg needs argIndex")
                    try {
                        val args = chain.getArgs().toMutableList()
                        while (args.size <= idx) args += null
                        args[idx] = convertValue(rule.value!!, method.parameterTypes[idx])
                        chain.proceed(args.toTypedArray())
                    } catch (t: Throwable) {
                        Log.e(TAG, "arg-hook ${rule.id} failed, calling original: ${t.message}", t)
                        chain.proceed()
                    }
                }
                else -> chain.proceed()
            }
        } catch (t: Throwable) {
            Log.e(TAG, "hook ${rule.id} failed: ${t.message}", t)
            // For skip/return/after, do not retry the original — it may have side effects. The
            // declared constant/default is the intended behavior. For log we already proceeded.
            defaultValue(method.returnType)
        }
    }

    private fun resolveMethod(rule: HookRule, loader: ClassLoader): Method {
        val cls = Class.forName(rule.className, false, loader)
        val byName = cls.declaredMethods.filter { it.name == rule.methodName && !it.isBridge && !it.isSynthetic }
        val candidates = if (rule.paramTypes.isEmpty()) {
            byName
        } else {
            byName.filter { m -> m.parameterTypes.joinToString(",") { it.typeName } == rule.paramTypes.joinToString(",") }
        }
        if (candidates.isEmpty()) {
            val names = byName.take(20).joinToString("; ") { "${it.name}(${it.parameterTypes.joinToString(",") { p -> p.typeName }})" }
            error("method not found: ${rule.signature()} in ${rule.className}. Available: ${names.ifEmpty { "none" }}")
        }
        if (candidates.size > 1) {
            val names = candidates.joinToString("; ") { "${it.name}(${it.parameterTypes.joinToString(",") { p -> p.typeName }})" }
            error("ambiguous method: ${rule.signature()}. Specify paramTypes. Candidates: $names")
        }
        return candidates[0]
    }

    private fun convertValue(raw: String, type: Class<*>): Any? {
        if (raw == "null" && !type.isPrimitive) return null
        return when (type) {
            Boolean::class.javaPrimitiveType, java.lang.Boolean::class.java -> when (raw.trim().lowercase()) {
                "true", "1", "on", "enabled" -> true
                "false", "0", "off", "disabled" -> false
                else -> error("not a boolean: $raw")
            }
            Integer.TYPE, java.lang.Integer::class.java -> raw.trim().toIntOrNull() ?: error("not an int: $raw")
            Long::class.javaPrimitiveType, java.lang.Long::class.java -> raw.trim().toLongOrNull() ?: error("not a long: $raw")
            Short::class.javaPrimitiveType, java.lang.Short::class.java -> raw.trim().toShortOrNull() ?: error("not a short: $raw")
            Byte::class.javaPrimitiveType, java.lang.Byte::class.java -> raw.trim().toByteOrNull() ?: error("not a byte: $raw")
            Float::class.javaPrimitiveType, java.lang.Float::class.java -> raw.trim().toFloatOrNull() ?: error("not a float: $raw")
            Double::class.javaPrimitiveType, java.lang.Double::class.java -> raw.trim().toDoubleOrNull() ?: error("not a double: $raw")
            Character.TYPE, Character::class.java -> raw.firstOrNull() ?: error("not a char: $raw")
            String::class.java, CharSequence::class.java -> raw
            else -> if (type.isAssignableFrom(String::class.java)) raw else error("unsupported value type ${type.name}")
        }
    }

    private fun defaultValue(type: Class<*>): Any? = when (type) {
        Boolean::class.javaPrimitiveType -> false
        Integer.TYPE -> 0
        Long::class.javaPrimitiveType -> 0L
        Short::class.javaPrimitiveType -> 0.toShort()
        Byte::class.javaPrimitiveType -> 0.toByte()
        Float::class.javaPrimitiveType -> 0f
        Double::class.javaPrimitiveType -> 0.0
        Character.TYPE -> '\u0000'
        else -> null
    }

    private fun preview(value: Any?): String {
        val text = value?.toString() ?: "null"
        return if (value == null || value is Number || value is CharSequence || value is Boolean) text.take(160)
        else value.javaClass.name
    }

    private fun loadRules(context: Context): List<HookRule> =
        HookRule.listFromJson(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null))

    private fun saveRules(context: Context, rules: List<HookRule>) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY, HookRule.listToJson(rules).toString()).apply()
    }

    private companion object {
        const val TAG = "AiConsoleHook"
        const val PREFS = "ai_console_hooks"
        const val KEY = "rules_v1"
        val RULE_ID = Regex("[A-Za-z0-9_.-]{1,64}")
    }
}
