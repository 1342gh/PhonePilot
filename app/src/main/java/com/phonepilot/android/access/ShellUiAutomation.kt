package com.phonepilot.android.access

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import com.phonepilot.android.files.FilePathPolicy
import com.phonepilot.android.input.PhonePilotImeService
import com.phonepilot.android.shell.ShellGateway
import com.phonepilot.android.util.RuntimeLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt

/**
 * ADB/Root fallback for UI automation when no AccessibilityService is connected.
 *
 * Observation uses `uiautomator dump` written into an app-owned directory and read directly by the
 * app (full XML, not truncated by the shell output cap). Actions use Android's `input` command via
 * the automatic Root → Shizuku shell. Complex/Unicode text is committed through a temporary
 * keyboard-less InputMethodService, then the previous input method is restored.
 */
class ShellUiAutomation(
    private val context: Context,
    private val shell: ShellGateway
) {
    private val generation = AtomicLong(0)
    private val rootDir = File(context.cacheDir, "shell_ui").apply { mkdirs() }
    private val externalDir = File(context.getExternalFilesDir(null) ?: context.filesDir, "shell_ui")
        .apply { mkdirs() }

    fun available(): Boolean = shell.available()

    suspend fun observe(includeImage: Boolean = false): ScreenSnapshot? {
        if (!shell.available()) {
            RuntimeLog.warn("ShellUI", "Shell 后端不可用，无法使用 ADB/Root 回退")
            return null
        }
        val dirs = if (shell.backendName() == "Root") {
            listOf(rootDir, externalDir)
        } else {
            // Shizuku is normally the ADB shell user and cannot read the app's private cache.
            listOf(externalDir, rootDir)
        }
        for (attempt in 0..1) {
            var retryable = false
            for (dir in dirs) {
                val result = tryObserve(dir)
                val snapshot = result.snapshot
                if (snapshot != null) {
                    if (!includeImage) return snapshot
                    return snapshot.copy(screenshotBase64 = captureScreenshot(dir))
                }
                retryable = retryable || result.retryable
            }
            if (attempt == 0 && retryable) {
                RuntimeLog.warn("ShellUI", "uiautomator dump 未成功，300ms 后重试一次")
                delay(300)
            } else {
                break
            }
        }
        return null
    }

    private data class ObserveAttempt(val snapshot: ScreenSnapshot?, val retryable: Boolean)

    private suspend fun tryObserve(dir: File): ObserveAttempt {
        if (!dir.isDirectory && !dir.mkdirs()) return ObserveAttempt(null, false)
        val dump = File(dir, "ui_dump.xml")
        val qFile = q(dump.absolutePath)
        val qDir = q(dir.absolutePath)
        val result = shell.execute(
            "mkdir -p $qDir; rm -f $qFile; uiautomator dump $qFile; chmod 644 $qFile",
            20
        )
        if (result.timedOut) {
            RuntimeLog.warn("ShellUI", "uiautomator dump 超时 20s（backend=${result.backend}）")
            return ObserveAttempt(null, false)
        }
        val xml = withContext(Dispatchers.IO) {
            runCatching { if (dump.isFile) dump.readText() else null }.getOrNull()
        }
        runCatching { dump.delete() }
        if (xml.isNullOrBlank()) {
            val output = (result.stdout + "\n" + result.stderr).trim().replace('\n', ' ').take(500)
            RuntimeLog.warn(
                "ShellUI",
                "uiautomator dump 未生成 XML（exit=${result.exitCode}, backend=${result.backend}, " +
                    "out=${output.ifBlank { "<无输出>" }}）"
            )
            return ObserveAttempt(null, true)
        }
        val locked = withContext(Dispatchers.IO) {
            runCatching {
                (context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager)?.isKeyguardLocked == true
            }.getOrDefault(false)
        }
        val snapshot = withContext(Dispatchers.Default) {
            UiHierarchyParser.parse(xml, locked, System.currentTimeMillis(), generation.incrementAndGet())
        }
        if (snapshot == null) {
            RuntimeLog.warn("ShellUI", "UI XML 解析失败（${xml.length} 字节）")
            return ObserveAttempt(null, true)
        }
        if (snapshot.nodes.isEmpty() && snapshot.packageName.isBlank()) {
            RuntimeLog.warn("ShellUI", "UI dump 解析结果为空（${xml.length} 字节）")
            return ObserveAttempt(null, true)
        }
        return ObserveAttempt(snapshot, false)
    }

    suspend fun click(ref: String): Boolean {
        val node = findNode(ref) ?: return false
        return tap(node.centerX.roundToInt(), node.centerY.roundToInt())
    }

    suspend fun longClick(ref: String): Boolean {
        val node = findNode(ref) ?: return false
        return longPress(node.centerX, node.centerY)
    }

    suspend fun scroll(ref: String, forward: Boolean): Boolean {
        val node = findNode(ref) ?: return false
        val h = node.bottom - node.top
        if (h <= 0) return false
        val x = node.centerX.roundToInt()
        val yForwardStart = node.top + (h * 3) / 4
        val yForwardEnd = node.top + h / 4
        return if (forward) {
            swipeTo(x, yForwardStart, x, yForwardEnd, 350)
        } else {
            swipeTo(x, yForwardEnd, x, yForwardStart, 350)
        }
    }

    suspend fun tap(x: Float, y: Float): Boolean {
        if (!x.isFinite() || !y.isFinite()) return false
        return run("input tap ${x.roundToInt()} ${y.roundToInt()}", 10)
    }

    suspend fun longPress(x: Float, y: Float): Boolean {
        if (!x.isFinite() || !y.isFinite()) return false
        val px = x.roundToInt()
        val py = y.roundToInt()
        return run("input swipe $px $py $px $py 650", 12)
    }

    suspend fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long): Boolean {
        if (!x1.isFinite() || !y1.isFinite() || !x2.isFinite() || !y2.isFinite()) return false
        val duration = durationMs.coerceIn(1L, 5000L).toInt()
        return swipeTo(x1.roundToInt(), y1.roundToInt(), x2.roundToInt(), y2.roundToInt(), duration)
    }

    suspend fun setText(ref: String, text: String): Boolean {
        val node = findNode(ref) ?: return false
        if (!tap(node.centerX.roundToInt(), node.centerY.roundToInt())) return false
        // Give the field a chance to take focus and the editor to receive its input connection.
        delay(300)

        // Clear a controlled number of characters so the common case (short fields) is fully
        // replaced even if an editor ignores the select-all editor action below.
        clearExisting(node.text.orEmpty())

        // Preferred path: a temporary keyboard-less IME can commit any Unicode text through the
        // real InputConnection. selectAll is attempted there as an extra safety net.
        if (tryImeCommit(text)) return true

        // ASCII fallback if input-method switching is blocked (e.g. a secure field).
        if (isSimpleAscii(text)) {
            val arg = text.replace(" ", "%s")
            return run("input text ${q(arg)}", 12)
        }
        return false
    }

    suspend fun globalAction(action: Int): Boolean {
        val command = when (action) {
            AccessibilityService.GLOBAL_ACTION_BACK -> "input keyevent 4"
            AccessibilityService.GLOBAL_ACTION_HOME -> "input keyevent 3"
            AccessibilityService.GLOBAL_ACTION_RECENTS -> "input keyevent 187"
            AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS -> "cmd statusbar expand-notifications"
            AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS -> "cmd statusbar expand-settings"
            AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN -> "input keyevent 26"
            else -> return false
        }
        return run(command, 10)
    }

    suspend fun captureScreenshot(): String? {
        if (!shell.available()) return null
        val dirs = if (shell.backendName() == "Root") {
            listOf(rootDir, externalDir)
        } else {
            listOf(externalDir, rootDir)
        }
        for (dir in dirs) {
            val image = captureScreenshot(dir)
            if (image != null) return image
        }
        return null
    }

    private suspend fun captureScreenshot(dir: File): String? {
        if (!dir.isDirectory && !dir.mkdirs()) return null
        val file = File(dir, "screenshot.png")
        val qFile = q(file.absolutePath)
        val result = shell.execute("rm -f $qFile; screencap -p $qFile; chmod 644 $qFile", 15)
        if (result.timedOut) return null
        val bytes = withContext(Dispatchers.IO) {
            runCatching { if (file.isFile) file.readBytes() else null }.getOrNull()
        }
        runCatching { file.delete() }
        if (bytes == null || bytes.isEmpty()) return null
        val bitmap = withContext(Dispatchers.IO) {
            runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull()
        } ?: return null
        return withContext(Dispatchers.Default) { bitmapToBase64Jpeg(bitmap) }
    }

    private fun bitmapToBase64Jpeg(bitmap: Bitmap): String {
        val largest = maxOf(bitmap.width, bitmap.height)
        val scaled = if (largest > 1024) {
            val scale = 1024f / largest
            Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * scale).toInt().coerceAtLeast(1),
                (bitmap.height * scale).toInt().coerceAtLeast(1),
                true
            )
        } else {
            bitmap
        }
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 75, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    private suspend fun findNode(ref: String): NodeInfo? {
        val snapshot = observe(false) ?: return null
        return snapshot.nodes.firstOrNull { it.ref == ref }
    }

    private suspend fun tap(x: Int, y: Int): Boolean = run("input tap $x $y", 10)

    private suspend fun swipeTo(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int): Boolean =
        run("input swipe $x1 $y1 $x2 $y2 $durationMs", 12)

    private suspend fun clearExisting(oldText: String) {
        if (oldText.isEmpty()) return
        val count = oldText.length.coerceAtMost(500)
        val command = buildString {
            append("input keyevent 123") // MOVE_END
            repeat(count + 1) { append(" 67") } // DEL
        }
        run(command, 20)
        delay(100)
    }

    private suspend fun currentIme(): String {
        val result = shell.execute("settings get secure default_input_method", 5)
        return result.stdout.lineSequence().map { it.trim() }.firstOrNull {
            it.isNotBlank() && it.contains("/")
        }.orEmpty()
    }

    private suspend fun tryImeCommit(text: String): Boolean {
        val previousIme = currentIme()
        if (previousIme.isBlank()) return false
        // `ime` requires the short component form package/.InputMethodServiceClass.
        val ours = context.packageName + "/." +
            PhonePilotImeService::class.java.name.removePrefix(context.packageName + ".")
        val qOurs = q(ours)
        val enabledBefore = runCatching {
            shell.execute("ime list -s", 5).stdout.lineSequence().any { it.trim() == ours }
        }.getOrDefault(true)
        var committed = false
        try {
            val switched = run("ime enable $qOurs; ime set $qOurs", 10)
            if (!switched) return false
            delay(350)
            committed = PhonePilotImeService.commitText(text, 3000)
        } finally {
            if (previousIme.isNotBlank() && previousIme != ours) {
                run("ime set ${q(previousIme)}", 10)
                delay(120)
            }
            if (!enabledBefore && previousIme != ours) {
                run("ime disable $qOurs", 10)
            }
        }
        return committed
    }

    private fun isSimpleAscii(text: String): Boolean =
        text.isNotEmpty() && text.length <= 1000 &&
            text.all { it.code in 32..126 } &&
            !text.contains('%') &&
            !text.startsWith("-")

    private suspend fun run(command: String, timeoutSeconds: Int): Boolean {
        if (!shell.available()) return false
        val result = shell.execute(command, timeoutSeconds)
        return !result.timedOut && result.exitCode == 0
    }

    private fun q(value: String): String = FilePathPolicy.shellQuote(value)
}
