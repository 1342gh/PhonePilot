package com.phonepilot.android.xposed

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.provider.Settings
import org.json.JSONObject

/**
 * Handlers executed inside the scoped target process. Settings read/write, app-enabled state and
 * the declarative hook-rule operations are accepted. There is no arbitrary code or shell execution.
 */
internal object LspBridge {
    private val criticalPackages = setOf(
        "android", "com.android.systemui", "com.android.phone", "com.android.settings",
        "com.android.providers.settings", "com.android.permissioncontroller"
    )

    fun handle(context: Context, intent: Intent, hooks: HookEngine): JSONObject {
        val command = intent.getStringExtra(LspBridgeProtocol.EXTRA_COMMAND)?.trim()?.lowercase().orEmpty()
        return try {
            when (command) {
                "ping" -> ping(context)
                "get_setting" -> getSetting(context, intent)
                "set_setting" -> setSetting(context, intent)
                "set_app_enabled" -> setAppEnabled(context, intent)
                "hook_list" -> JSONObject()
                    .put("ok", true)
                    .put("rules", hooks.list(context))
                    .put("active_in_this_process", hooks.activeCount())
                    .put("process", processName())
                "hook_list_methods" -> hooks.listMethods(
                    context,
                    required(intent, LspBridgeProtocol.EXTRA_CLASS_NAME),
                    intent.getStringExtra(LspBridgeProtocol.EXTRA_METHOD_NAME)
                ).put("ok", true)
                "hook_install" -> JSONObject()
                    .put("ok", true)
                    .put("installed", hooks.install(context, required(intent, LspBridgeProtocol.EXTRA_RULE)))
                "hook_remove" -> JSONObject()
                    .put("ok", true)
                    .put("removed", hooks.remove(context, required(intent, LspBridgeProtocol.EXTRA_RULE_ID)))
                "hook_clear" -> JSONObject()
                    .put("ok", true)
                    .put("cleared", hooks.clear(context))
                else -> error("unknown command: $command")
            }
        } catch (t: Throwable) {
            JSONObject()
                .put("ok", false)
                .put("error", "${t.javaClass.simpleName}: ${t.message ?: "no message"}")
        }
    }

    private fun ping(context: Context): JSONObject = JSONObject()
        .put("ok", true)
        .put("protocol", LspBridgeProtocol.PROTOCOL_VERSION)
        .put("package", context.packageName)
        .put("process", processName())
        .put("uid", Process.myUid())
        .put("pid", Process.myPid())

    private fun getSetting(context: Context, intent: Intent): JSONObject {
        val namespace = namespace(intent)
        val key = required(intent, LspBridgeProtocol.EXTRA_KEY)
        val value = readSetting(context, namespace, key)
        return JSONObject()
            .put("ok", true)
            .put("namespace", namespace)
            .put("key", key)
            .put("value", value ?: JSONObject.NULL)
    }

    private fun setSetting(context: Context, intent: Intent): JSONObject {
        val namespace = namespace(intent)
        val key = required(intent, LspBridgeProtocol.EXTRA_KEY)
        val value = required(intent, LspBridgeProtocol.EXTRA_VALUE)
        val ok = writeSetting(context, namespace, key, value)
        if (!ok) error("Settings.$namespace.putString returned false for $key")
        val readBack = readSetting(context, namespace, key)
        return JSONObject()
            .put("ok", true)
            .put("namespace", namespace)
            .put("key", key)
            .put("value", readBack ?: JSONObject.NULL)
    }

    private fun setAppEnabled(context: Context, intent: Intent): JSONObject {
        val pkg = required(intent, LspBridgeProtocol.EXTRA_PACKAGE)
        val enabled = parseState(required(intent, LspBridgeProtocol.EXTRA_VALUE))
            ?: error("value must be on/off")
        if (pkg == "com.phonepilot.android") error("cannot change AI控制台's own enabled state")
        if (!enabled && pkg in criticalPackages) error("refusing to disable critical package $pkg")
        val pm = context.packageManager
        val before = appState(pm, pkg)
        val state = if (enabled) PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        else PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER
        pm.setApplicationEnabledSetting(pkg, state, 0)
        return JSONObject()
            .put("ok", true)
            .put("package", pkg)
            .put("before", before)
            .put("after", appState(pm, pkg))
    }

    private fun appState(pm: PackageManager, pkg: String): Int = try {
        pm.getApplicationEnabledSetting(pkg)
    } catch (_: Throwable) {
        -1
    }

    private fun namespace(intent: Intent): String {
        val ns = required(intent, LspBridgeProtocol.EXTRA_NAMESPACE).lowercase()
        if (ns !in setOf("system", "secure", "global")) {
            error("namespace must be system/secure/global")
        }
        return ns
    }

    private fun required(intent: Intent, name: String): String =
        intent.getStringExtra(name)?.takeIf { it.isNotEmpty() }
            ?: error("missing $name")

    private fun parseState(raw: String): Boolean? = when (raw.trim().lowercase()) {
        "on", "true", "1", "enable", "enabled" -> true
        "off", "false", "0", "disable", "disabled" -> false
        else -> null
    }

    private fun readSetting(context: Context, ns: String, key: String): String? {
        val cr = context.contentResolver
        return when (ns) {
            "system" -> Settings.System.getString(cr, key)
            "secure" -> Settings.Secure.getString(cr, key)
            else -> Settings.Global.getString(cr, key)
        }
    }

    private fun writeSetting(context: Context, ns: String, key: String, value: String): Boolean {
        val cr = context.contentResolver
        return when (ns) {
            "system" -> Settings.System.putString(cr, key, value)
            "secure" -> Settings.Secure.putString(cr, key, value)
            else -> Settings.Global.putString(cr, key, value)
        }
    }

    private fun processName(): String = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) android.app.Application.getProcessName()
        else ""
    } catch (_: Throwable) {
        ""
    }
}
