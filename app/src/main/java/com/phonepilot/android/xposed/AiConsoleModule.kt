package com.phonepilot.android.xposed

import android.app.Application
import android.app.Instrumentation
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.util.Base64
import android.util.Log
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.ModuleLoadedParam
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import org.json.JSONObject

/**
 * Modern libxposed (API 102) entry point for AI控制台.
 *
 * The module installs a tiny, sender-checked command receiver after the scoped app's Application
 * is ready. It can read/write System/Secure/Global settings through the target process's own
 * permissions (useful in the Settings process) and can toggle another app's enabled state there.
 * It has no arbitrary code execution / reflection surface and does not alter app behavior otherwise.
 */
class AiConsoleModule : XposedModule() {
    @Volatile private var applicationHookInstalled = false
    @Volatile private var bridgeRegistered = false
    @Volatile private var hooksApplied = false
    private var bridgeReceiver: BroadcastReceiver? = null
    private val hookEngine by lazy { HookEngine(this) }

    override fun onModuleLoaded(param: ModuleLoadedParam) {
        val process = param.processName
        val systemServer = param.isSystemServer
        val message = "AI控制台 LSPosed module loaded: process=$process systemServer=$systemServer"
        Log.i(TAG, message)
        log(Log.INFO, TAG, message)
    }

    override fun onPackageReady(param: PackageReadyParam) {
        if (applicationHookInstalled) return
        try {
            val method = Instrumentation::class.java.getDeclaredMethod(
                "callApplicationOnCreate",
                Application::class.java
            )
            hook(method).intercept(object : XposedInterface.Hooker {
                override fun intercept(chain: XposedInterface.Chain): Any? {
                    val result = chain.proceed()
                    try {
                        (chain.getArg(0) as? Application)?.let(::onApplicationReady)
                    } catch (t: Throwable) {
                        log(Log.ERROR, TAG, "application-ready setup failed", t)
                    }
                    return result
                }
            })
            applicationHookInstalled = true
            log(Log.INFO, TAG, "bridge hook installed in ${param.packageName}")
        } catch (t: Throwable) {
            log(Log.ERROR, TAG, "bridge hook install failed in ${param.packageName}: ${t.message}", t)
        }
    }

    private fun onApplicationReady(app: Application) {
        // Persisted declarative hooks apply in every process of the scoped app.
        if (!hooksApplied) {
            hooksApplied = true
            try {
                hookEngine.applyPersisted(app)
            } catch (t: Throwable) {
                log(Log.ERROR, TAG, "persisted hooks application failed", t)
            }
        }
        val process = Application.getProcessName()
        if (process != app.packageName) {
            log(Log.INFO, TAG, "bridge skipped in secondary process $process (hooks applied)")
            return
        }
        registerBridge(app)
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    private fun registerBridge(app: Application) {
        if (bridgeRegistered) return
        val process = Application.getProcessName()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action != LspBridgeProtocol.ACTION) return
                // getSentFromUid() was added in Android 14 (API 34). On Android 11-13 the
                // signature permission on this receiver already limits callers; sentFromUid is
                // unavailable there, not -1 as the earlier >= R check wrongly assumed.
                val senderUid = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    getSentFromUid()
                } else {
                    -1
                }
                val moduleUid = runCatching { this@AiConsoleModule.getModuleApplicationInfo().uid }
                    .getOrDefault(-1)
                // The receiver is registered with a signature permission: ordinary apps cannot
                // reach this callback. Root/ADB am broadcasts report sentFromUid=-1 on this ROM,
                // same-signature AI控制台 broadcasts report our UID. Keep the explicit check too.
                val trusted = senderUid == -1 || senderUid == 0 || senderUid == 2000 || senderUid == moduleUid
                val result: JSONObject = if (trusted) {
                    LspBridge.handle(context.applicationContext, intent, hookEngine)
                } else {
                    JSONObject().put("ok", false).put("error", "untrusted sender uid=$senderUid")
                }
                val json = result.toString()
                val encoded = Base64.encodeToString(json.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                setResultCode(if (result.optBoolean("ok")) 0 else if (trusted) 1 else 2)
                setResultData(encoded)
                Log.i(
                    TAG,
                    "bridge ${intent.getStringExtra(LspBridgeProtocol.EXTRA_COMMAND)} uid=$senderUid ok=${result.optBoolean("ok")} $json"
                )
            }
        }
        bridgeReceiver = receiver
        val filter = IntentFilter(LspBridgeProtocol.ACTION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            app.registerReceiver(receiver, filter, LspBridgeProtocol.PERMISSION, null, Context.RECEIVER_EXPORTED)
        } else {
            app.registerReceiver(receiver, filter, LspBridgeProtocol.PERMISSION, null)
        }
        bridgeRegistered = true
        log(Log.INFO, TAG, "bridge registered in ${app.packageName} ($process)")
    }

    private companion object {
        const val TAG = "AiConsoleXposed"
    }
}
