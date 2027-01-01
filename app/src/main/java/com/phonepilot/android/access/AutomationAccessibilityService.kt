package com.phonepilot.android.access

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.phonepilot.android.util.RuntimeLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong

class AutomationAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: AutomationAccessibilityService? = null
        private val _connected = MutableStateFlow(false)
        val connected: StateFlow<Boolean> = _connected.asStateFlow()
        private val generationCounter = AtomicLong(0)
        private const val MAX_NODES = 250
        private const val MAX_DEPTH = 40
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        _connected.value = true
        RuntimeLog.info("Accessibility", "AI控制台 无障碍服务已连接")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        // Guard against a stale instance clearing a newer service instance during a rebind.
        if (instance === this) {
            instance = null
            _connected.value = false
            RuntimeLog.warn("Accessibility", "AI控制台 无障碍服务已断开")
        }
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
            _connected.value = false
            RuntimeLog.warn("Accessibility", "AI控制台 无障碍服务已销毁")
        }
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    fun currentSnapshot(): ScreenSnapshot {
        val generation = generationCounter.incrementAndGet()
        val root = rootInActiveWindow
        if (root == null) {
            return ScreenSnapshot("", null, null, true, System.currentTimeMillis(), generation, emptyList())
        }
        val packageName = root.packageName?.toString() ?: ""
        val activityName = root.className?.toString()
        val nodes = ArrayList<NodeInfo>()
        collect(root, 0, Counter(), nodes)
        root.recycle()
        return ScreenSnapshot(packageName, activityName, null, false, System.currentTimeMillis(), generation, nodes)
    }

    fun currentPackageName(): String = rootInActiveWindow?.packageName?.toString() ?: ""

    private class Counter { var value = 0 }

    private fun collect(node: AccessibilityNodeInfo, depth: Int, counter: Counter, out: MutableList<NodeInfo>) {
        if (out.size >= MAX_NODES) return
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        out.add(
            NodeInfo(
                ref = "n${counter.value}",
                className = node.className?.toString(),
                text = node.text?.toString(),
                contentDescription = node.contentDescription?.toString(),
                viewId = node.viewIdResourceName,
                left = bounds.left,
                top = bounds.top,
                right = bounds.right,
                bottom = bounds.bottom,
                isClickable = node.isClickable,
                isLongClickable = node.isLongClickable,
                isEditable = node.isEditable,
                isScrollable = node.isScrollable,
                isChecked = node.isChecked,
                isEnabled = node.isEnabled,
                isFocused = node.isFocused,
                isPassword = node.isPassword,
                inputType = node.inputType
            )
        )
        counter.value++
        if (depth >= MAX_DEPTH) return
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            collect(child, depth + 1, counter, out)
            child.recycle()
        }
    }

    fun clickByRef(ref: String): Boolean = actionByRef(ref, AccessibilityNodeInfo.ACTION_CLICK)

    fun longClickByRef(ref: String): Boolean = actionByRef(ref, AccessibilityNodeInfo.ACTION_LONG_CLICK)

    fun scrollByRef(ref: String, forward: Boolean): Boolean =
        actionByRef(ref, if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)

    fun setTextByRef(ref: String, text: String): Boolean {
        val bundle = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        return actionByRef(ref, AccessibilityNodeInfo.ACTION_SET_TEXT, bundle)
    }

    fun actionByRef(ref: String, action: Int, bundle: Bundle? = null): Boolean {
        val index = ref.removePrefix("n").toIntOrNull() ?: return false
        val root = rootInActiveWindow ?: return false
        val done = actionRec(root, 0, Counter(), index, action, bundle)
        root.recycle()
        return done
    }

    private fun actionRec(
        node: AccessibilityNodeInfo,
        depth: Int,
        counter: Counter,
        target: Int,
        action: Int,
        bundle: Bundle?
    ): Boolean {
        if (counter.value == target) {
            return if (bundle == null) node.performAction(action) else node.performAction(action, bundle)
        }
        counter.value++
        if (depth >= MAX_DEPTH) return false
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = actionRec(child, depth + 1, counter, target, action, bundle)
            child.recycle()
            if (found) return true
        }
        return false
    }

    fun tap(x: Float, y: Float): Boolean = dispatchPath(Path().apply { moveTo(x, y) }, 60)

    fun longPress(x: Float, y: Float): Boolean = dispatchPath(Path().apply { moveTo(x, y) }, 650)

    fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long): Boolean =
        dispatchPath(Path().apply { moveTo(x1, y1); lineTo(x2, y2) }, durationMs)

    private fun dispatchPath(path: Path, durationMs: Long): Boolean {
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, durationMs))
            .build()
        return dispatchGesture(gesture, null, mainHandler)
    }

    fun globalAction(action: Int): Boolean = performGlobalAction(action)

    fun takeScreenshotAsync(onResult: (Bitmap?) -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            onResult(null)
            return
        }
        takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
            override fun onSuccess(screenshot: ScreenshotResult) {
                val bitmap = try {
                    val buffer = screenshot.hardwareBuffer
                    val colorSpace = screenshot.colorSpace
                    val wrapped = Bitmap.wrapHardwareBuffer(buffer, colorSpace)
                    buffer.close()
                    wrapped?.copy(Bitmap.Config.ARGB_8888, false)
                } catch (e: Exception) {
                    null
                }
                onResult(bitmap)
            }

            override fun onFailure(errorCode: Int) {
                onResult(null)
            }
        })
    }
}
