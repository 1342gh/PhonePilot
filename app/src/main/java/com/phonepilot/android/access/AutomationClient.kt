package com.phonepilot.android.access

import android.graphics.Bitmap
import android.util.Base64
import com.phonepilot.android.shell.ShellGateway
import com.phonepilot.android.util.RuntimeLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume

/**
 * UI automation facade. Prefers the AccessibilityService when connected, and otherwise falls back
 * to Root/ADB-style shell automation (uiautomator dump + input). Both paths return the same models.
 */
class AutomationClient(
    private val shell: ShellGateway,
    private val shellUi: ShellUiAutomation
) {

    fun isConnected(): Boolean = AutomationAccessibilityService.instance != null

    fun hasShellFallback(): Boolean = shell.available()

    fun backendSummary(): String =
        "无障碍=${if (isConnected()) "已连接" else "未连接"}，Shell=${shell.backendName() ?: "未就绪"}"

    suspend fun observe(includeImage: Boolean = false): ScreenSnapshot? {
        val service = withContext(Dispatchers.Main.immediate) { AutomationAccessibilityService.instance }
        var snapshot: ScreenSnapshot? = if (service != null) {
            runCatching { withContext(Dispatchers.Main.immediate) { service.currentSnapshot() } }
                .onFailure { RuntimeLog.error("Automation", "无障碍读取屏幕失败", it) }
                .getOrNull()
        } else {
            null
        }
        if (snapshot != null && snapshot.nodes.isEmpty() && snapshot.packageName.isBlank()) {
            RuntimeLog.warn("Automation", "无障碍已连接但没有当前窗口节点，改用 Shell 回退")
            snapshot = null
        }
        if (snapshot == null) {
            snapshot = shellUi.observe(false)
            if (snapshot == null) {
                RuntimeLog.error("Automation", "无法获取屏幕快照 · ${backendSummary()}")
                return null
            }
        }
        if (!includeImage) return snapshot
        return snapshot.copy(screenshotBase64 = captureScreenshot())
    }

    suspend fun captureScreenshot(): String? {
        val accessibilityShot = withContext(Dispatchers.Main.immediate) {
            suspendCancellableCoroutine { cont ->
                val service = AutomationAccessibilityService.instance
                if (service == null) {
                    if (cont.isActive) cont.resume(null)
                    return@suspendCancellableCoroutine
                }
                service.takeScreenshotAsync { bitmap ->
                    if (!cont.isActive) return@takeScreenshotAsync
                    if (bitmap == null) {
                        cont.resume(null)
                    } else {
                        val scaled = scaleDown(bitmap, 1024)
                        cont.resume(bitmapToBase64Jpeg(scaled))
                    }
                }
            }
        }
        if (accessibilityShot != null) return accessibilityShot
        return shellUi.captureScreenshot()
    }

    suspend fun click(ref: String): Boolean = serviceOrFallback(
        accessibility = { it.clickByRef(ref) },
        fallback = { shellUi.click(ref) }
    )

    suspend fun longClick(ref: String): Boolean = serviceOrFallback(
        accessibility = { it.longClickByRef(ref) },
        fallback = { shellUi.longClick(ref) }
    )

    suspend fun scroll(ref: String, forward: Boolean): Boolean = serviceOrFallback(
        accessibility = { it.scrollByRef(ref, forward) },
        fallback = { shellUi.scroll(ref, forward) }
    )

    suspend fun setText(ref: String, text: String): Boolean = serviceOrFallback(
        accessibility = { it.setTextByRef(ref, text) },
        fallback = { shellUi.setText(ref, text) }
    )

    suspend fun tap(x: Float, y: Float): Boolean = serviceOrFallback(
        accessibility = { it.tap(x, y) },
        fallback = { shellUi.tap(x, y) }
    )

    suspend fun longPress(x: Float, y: Float): Boolean = serviceOrFallback(
        accessibility = { it.longPress(x, y) },
        fallback = { shellUi.longPress(x, y) }
    )

    suspend fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long): Boolean =
        serviceOrFallback(
            accessibility = { it.swipe(x1, y1, x2, y2, durationMs) },
            fallback = { shellUi.swipe(x1, y1, x2, y2, durationMs) }
        )

    suspend fun globalAction(action: Int): Boolean = serviceOrFallback(
        accessibility = { it.globalAction(action) },
        fallback = { shellUi.globalAction(action) }
    )

    private suspend fun serviceOrFallback(
        accessibility: suspend (AutomationAccessibilityService) -> Boolean,
        fallback: suspend () -> Boolean
    ): Boolean {
        val service = withContext(Dispatchers.Main.immediate) { AutomationAccessibilityService.instance }
        if (service != null && withContext(Dispatchers.Main.immediate) { accessibility(service) }) {
            return true
        }
        // No service, or the accessibility action itself failed: let the Root/ADB path try.
        return fallback()
    }

    private fun scaleDown(bitmap: Bitmap, maxEdge: Int): Bitmap {
        val width = bitmap.width
        val height = bitmap.height
        val largest = maxOf(width, height)
        if (largest <= maxEdge) return bitmap
        val scale = maxEdge.toFloat() / largest
        return Bitmap.createScaledBitmap(bitmap, (width * scale).toInt(), (height * scale).toInt(), true)
    }

    private fun bitmapToBase64Jpeg(bitmap: Bitmap): String {
        val stream = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 75, stream)
        return Base64.encodeToString(stream.toByteArray(), Base64.NO_WRAP)
    }
}
