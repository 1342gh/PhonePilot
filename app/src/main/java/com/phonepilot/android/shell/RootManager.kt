package com.phonepilot.android.shell

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * Own-root authorization for PhonePilot. The first [requestRoot] call runs `su -c id`, which makes
 * KernelSU/Magisk show its normal user consent prompt. The app never self-grants or hides this step.
 * Once granted, RootManager caches it; Root is then preferred over Shizuku by [ShellGateway].
 */
object RootManager {
    private const val PREFS = "phonepilot_root"
    private const val KEY_GRANTED = "granted"
    private const val TAG = "PhonePilotRoot"

    @Volatile
    private var appContext: Context? = null

    // KernelSU 3.x removed reactive su prompts: apps are granted ahead of time in its Superuser
    // tab. In that environment a su probe fails fast when not granted and never shows a dialog, so
    // re-checking on resume is safe. Magisk may still prompt, so only auto-probe when KSU is installed.
    @Volatile
    private var probeOnRefresh = false
    private val _granted = MutableStateFlow(false)
    val granted: StateFlow<Boolean> = _granted.asStateFlow()
    private val _inProgress = MutableStateFlow(false)
    val inProgress: StateFlow<Boolean> = _inProgress.asStateFlow()

    fun init(context: Context) {
        appContext = context.applicationContext
        probeOnRefresh = runCatching {
            context.packageManager.getPackageInfo("me.weishu.kernelsu", 0)
            true
        }.getOrDefault(false)
        _granted.value = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_GRANTED, false)
    }

    private fun persist(granted: Boolean) {
        _granted.value = granted
        appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)?.edit()
            ?.putBoolean(KEY_GRANTED, granted)?.apply()
    }

    /** Shows the root manager's consent prompt (first time) and waits for the result. */
    suspend fun requestRoot(timeoutSeconds: Int = 90): Boolean = withContext(Dispatchers.IO) {
        if (_inProgress.value) return@withContext _granted.value
        _inProgress.value = true
        try {
            Log.i(TAG, "requestRoot: waiting up to ${timeoutSeconds}s for the root manager prompt")
            val ok = probeSudo(timeoutSeconds)
            Log.i(TAG, "requestRoot: granted=$ok")
            persist(ok)
            ok
        } finally {
            _inProgress.value = false
        }
    }

    /**
     * Silent re-check. With KernelSU installed it also detects a grant the user just enabled in the
     * manager's Superuser tab (KernelSU has no reactive prompt). Otherwise only a prior grant is
     * re-verified so a Magisk prompt is never triggered merely by resuming the app.
     */
    suspend fun refresh(timeoutSeconds: Int = 5): Boolean = withContext(Dispatchers.IO) {
        if (!_granted.value && !probeOnRefresh) return@withContext false
        val ok = probeSudo(timeoutSeconds)
        if (ok != _granted.value) {
            Log.i(TAG, "refresh: granted=$ok")
            persist(ok)
        }
        ok
    }

    fun invalidate() = persist(false)

    private fun probeSudo(timeoutSeconds: Int): Boolean {
        val process = try {
            ProcessBuilder("/system/bin/su", "-c", "id")
                .redirectErrorStream(true)
                .start()
        } catch (e: Exception) {
            Log.w(TAG, "requestRoot: /system/bin/su failed (${e.message}), trying PATH su")
            try {
                ProcessBuilder("su", "-c", "id").redirectErrorStream(true).start()
            } catch (e2: Exception) {
                Log.w(TAG, "requestRoot: su unavailable (${e2.message})")
                return false
            }
        }
        val finished = try {
            process.waitFor(timeoutSeconds.toLong(), TimeUnit.SECONDS)
        } catch (_: InterruptedException) {
            process.destroyForcibly()
            return false
        }
        if (!finished) {
            process.destroyForcibly()
            return false
        }
        val output = try {
            process.inputStream.bufferedReader().use { it.readText() }
        } catch (_: Exception) {
            ""
        }
        return process.exitValue() == 0 && output.contains("uid=0")
    }
}
