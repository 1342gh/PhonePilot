package com.phonepilot.android.service

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.phonepilot.android.R
import com.phonepilot.android.access.AutomationAccessibilityService
import com.phonepilot.android.ui.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Optional always-on-top quick controls (SYSTEM_ALERT_WINDOW) plus an ongoing notification.
 * These are non-terminal control surfaces: Back/Home/Recents/notifications/lock are sent through
 * the AccessibilityService; opening AI控制台 uses a plain Activity Intent. No Root/ADB needed.
 */
class FloatingBallService : Service() {

    private lateinit var windowManager: WindowManager
    private var ball: TextView? = null
    private var panel: LinearLayout? = null
    private var touchSlop: Int = 0

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WindowManager::class.java)
        touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        createChannel()
        _running.value = true
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        // A tile / startForegroundService caller requires startForeground promptly; do it before
        // checking overlay permission so a missing grant cannot cause a foreground-service crash.
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, buildNotification(),
            specialUseForegroundType()
        )
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "需要先在 AI控制台 → 能力与授权 中开启悬浮窗权限", Toast.LENGTH_LONG).show()
            stopSelf()
            return START_NOT_STICKY
        }
        when (action) {
            ACTION_BACK -> performGlobal(AccessibilityService.GLOBAL_ACTION_BACK)
            ACTION_HOME -> performGlobal(AccessibilityService.GLOBAL_ACTION_HOME)
            ACTION_RECENTS -> performGlobal(AccessibilityService.GLOBAL_ACTION_RECENTS)
            ACTION_OPEN -> openMain()
        }
        if (ball == null) addBall()
        return START_STICKY
    }

    override fun onDestroy() {
        if (panel != null) {
            runCatching { windowManager.removeView(panel) }
            panel = null
        }
        if (ball != null) {
            runCatching { windowManager.removeView(ball) }
            ball = null
        }
        _running.value = false
        super.onDestroy()
    }

    @SuppressLint("ClickableViewAccessibility") // ACTION_UP delegates to performClick() below.
    private fun addBall() {
        val size = dp(56)
        val view = TextView(this).apply {
            text = "AI"
            contentDescription = "AI悬浮球快捷控制"
            textSize = 18f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            includeFontPadding = false
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.rgb(40, 100, 230))
                setStroke(dp(1), Color.argb(150, 255, 255, 255))
            }
            elevation = dp(6).toFloat()
            setOnClickListener { togglePanel() }
        }
        val params = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = resources.displayMetrics.widthPixels - size - dp(6)
            y = dp(180)
        }
        view.setOnTouchListener(object : View.OnTouchListener {
            var downRawX = 0f
            var downRawY = 0f
            var startX = 0
            var startY = 0
            var moved = false

            override fun onTouch(v: View, event: MotionEvent): Boolean {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downRawX = event.rawX
                        downRawY = event.rawY
                        startX = params.x
                        startY = params.y
                        moved = false
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = event.rawX - downRawX
                        val dy = event.rawY - downRawY
                        if (Math.abs(dx) > touchSlop || Math.abs(dy) > touchSlop) moved = true
                        if (moved) {
                            params.x = (startX + dx.toInt()).coerceIn(0, (resources.displayMetrics.widthPixels - size).coerceAtLeast(0))
                            params.y = (startY + dy.toInt()).coerceIn(0, (resources.displayMetrics.heightPixels - size).coerceAtLeast(0))
                            runCatching { windowManager.updateViewLayout(v, params) }
                        }
                        return true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (!moved) v.performClick()
                        return true
                    }
                    MotionEvent.ACTION_CANCEL -> return true
                }
                return false
            }
        })
        if (runCatching { windowManager.addView(view, params) }.isSuccess) {
            ball = view
        } else {
            Toast.makeText(this, "无法显示悬浮球：请检查悬浮窗权限", Toast.LENGTH_LONG).show()
            stopSelf()
        }
    }

    private fun togglePanel() {
        if (panel != null) {
            runCatching { windowManager.removeView(panel) }
            panel = null
            return
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
            background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(Color.argb(238, 28, 38, 54))
            }
            elevation = dp(8).toFloat()
        }
        val rows = listOf(
            listOf("返回" to AccessibilityService.GLOBAL_ACTION_BACK,
                "主页" to AccessibilityService.GLOBAL_ACTION_HOME,
                "最近" to AccessibilityService.GLOBAL_ACTION_RECENTS),
            listOf("通知栏" to AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS,
                "锁屏" to AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN,
                "AI控制台" to null),
            // Explicit exit on the overlay itself (also available via the notification's 关闭).
            listOf("关闭悬浮球" to CLOSE_ACTION)
        )
        for (row in rows) {
            val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for ((label, action) in row) {
                val button = TextView(this).apply {
                    text = label
                    textSize = 14f
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                    setPadding(dp(11), dp(9), dp(11), dp(9))
                    setOnClickListener {
                        when {
                            action == CLOSE_ACTION -> {
                                hidePanel()
                                stopSelf()
                            }
                            action == null -> {
                                openMain()
                                hidePanel()
                            }
                            else -> {
                                performGlobal(action)
                                hidePanel()
                            }
                        }
                    }
                }
                line.addView(button)
            }
            container.addView(line)
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dp(10)
            y = dp(132)
        }
        if (runCatching { windowManager.addView(container, params) }.isSuccess) {
            panel = container
        }
    }

    private fun hidePanel() {
        panel?.let { runCatching { windowManager.removeView(it) } }
        panel = null
    }

    private fun performGlobal(action: Int) {
        val service = AutomationAccessibilityService.instance
        if (service == null) {
            Toast.makeText(this, "请先在 AI控制台 开启无障碍服务；Root 不是悬浮球的必需项", Toast.LENGTH_SHORT).show()
            return
        }
        service.globalAction(action)
    }

    private fun openMain() {
        val intent = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        startActivity(intent)
    }

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "悬浮球快捷控制", NotificationManager.IMPORTANCE_LOW).apply {
                description = "悬浮球开启时显示：返回、主页、关闭"
            }
        )
    }

    private fun buildNotification(): Notification {
        val content = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        fun action(name: String) = PendingIntent.getService(
            this,
            name.hashCode(),
            Intent(this, FloatingBallService::class.java).setAction(name),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_console)
            .setContentTitle("AI控制悬浮球")
            .setContentText("点悬浮球可拖动/展开快捷控制；也可用通知栏按钮")
            .setContentIntent(content)
            .setOngoing(true)
            .addAction(0, "返回", action(ACTION_BACK))
            .addAction(0, "主页", action(ACTION_HOME))
            .addAction(0, "关闭", action(ACTION_STOP))
            .build()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val CHANNEL_ID = "floating_ball_controls"
        private const val NOTIFICATION_ID = 1002
        const val ACTION_STOP = "com.phonepilot.android.action.FLOATING_STOP"
        const val ACTION_BACK = "com.phonepilot.android.action.FLOATING_BACK"
        const val ACTION_HOME = "com.phonepilot.android.action.FLOATING_HOME"
        const val ACTION_RECENTS = "com.phonepilot.android.action.FLOATING_RECENTS"
        const val ACTION_OPEN = "com.phonepilot.android.action.FLOATING_OPEN"
        private const val CLOSE_ACTION = -100

        private val _running = MutableStateFlow(false)
        val running: StateFlow<Boolean> = _running.asStateFlow()

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, FloatingBallService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, FloatingBallService::class.java))
        }
    }
}
