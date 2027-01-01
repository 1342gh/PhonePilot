package com.phonepilot.android.system

import android.app.ActivityManager
import android.app.KeyguardManager
import android.content.Context
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import android.os.SystemClock
import android.provider.Settings
import java.util.Locale

class DeviceController(private val context: Context) {

    data class DeviceStatus(
        val batteryLevel: Int,
        val isCharging: Boolean,
        val isScreenOn: Boolean,
        val isLocked: Boolean,
        val isWifiConnected: Boolean,
        val brightness: Int,
        val mediaVolume: Int,
        val ringerMode: String,
        val androidVersion: String = "",
        val sdkInt: Int = 0,
        val manufacturer: String = "",
        val model: String = "",
        val kernelVersion: String = "",
        val uptime: String = "",
        val cpuAbi: String = "",
        val memory: String = "",
        val storage: String = "",
        val display: String = "",
        val securityPatch: String = ""
    ) {
        fun toText(): String = buildString {
            append("电量=$batteryLevel% 充电=$isCharging 亮屏=$isScreenOn 锁屏=$isLocked ")
            appendLine("WiFi=$isWifiConnected 亮度=$brightness 媒体音量=$mediaVolume 铃声模式=$ringerMode")
            appendLine("系统=Android $androidVersion (API $sdkInt) 品牌=$manufacturer 型号=$model 安全补丁=$securityPatch")
            appendLine("内核=$kernelVersion 运行时间=$uptime CPU=$cpuAbi")
            append("内存(已用/总)=$memory 存储/data(已用/总)=$storage 屏幕=$display")
        }
    }

    fun status(): DeviceStatus {
        val batteryManager = context.getSystemService(BatteryManager::class.java)
        val batteryLevel = batteryManager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
        val charging = batteryManager?.isCharging ?: false

        val powerManager = context.getSystemService(PowerManager::class.java)
        val screenOn = powerManager?.isInteractive ?: false

        val keyguard = context.getSystemService(KeyguardManager::class.java)
        val locked = keyguard?.isDeviceLocked ?: false

        val wifi = isWifiConnected()

        val brightness = runCatching {
            Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS)
        }.getOrDefault(-1)

        val audio = context.getSystemService(AudioManager::class.java)
        val volume = audio?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: -1
        val ringer = when (audio?.ringerMode) {
            AudioManager.RINGER_MODE_SILENT -> "静音"
            AudioManager.RINGER_MODE_VIBRATE -> "震动"
            else -> "正常"
        }

        val memory = runCatching {
            val activityManager = context.getSystemService(ActivityManager::class.java)
                ?: return@runCatching "未知"
            val info = ActivityManager.MemoryInfo()
            activityManager.getMemoryInfo(info)
            if (info.totalMem <= 0) "未知"
            else "${formatBytes(info.totalMem - info.availMem)} / ${formatBytes(info.totalMem)}"
        }.getOrDefault("未知")

        val storage = runCatching {
            val stat = StatFs(Environment.getDataDirectory().absolutePath)
            "${formatBytes(stat.totalBytes - stat.availableBytes)} / ${formatBytes(stat.totalBytes)}"
        }.getOrDefault("未知")

        val display = runCatching {
            val dm = context.resources.displayMetrics
            "${dm.widthPixels}×${dm.heightPixels} @${dm.densityDpi}dpi"
        }.getOrDefault("未知")

        return DeviceStatus(
            batteryLevel = batteryLevel,
            isCharging = charging,
            isScreenOn = screenOn,
            isLocked = locked,
            isWifiConnected = wifi,
            brightness = brightness,
            mediaVolume = volume,
            ringerMode = ringer,
            androidVersion = Build.VERSION.RELEASE.orEmpty(),
            sdkInt = Build.VERSION.SDK_INT,
            manufacturer = Build.MANUFACTURER.orEmpty(),
            model = Build.MODEL.orEmpty(),
            kernelVersion = System.getProperty("os.version").orEmpty(),
            uptime = formatUptime(SystemClock.elapsedRealtime()),
            cpuAbi = Build.SUPPORTED_ABIS.joinToString(", "),
            memory = memory,
            storage = storage,
            display = display,
            securityPatch = Build.VERSION.SECURITY_PATCH.orEmpty()
        )
    }

    private fun formatBytes(bytes: Long): String = when {
        bytes >= 1024L * 1024L * 1024L -> String.format(Locale.US, "%.1f GB", bytes / (1024.0 * 1024 * 1024))
        bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024))
        bytes >= 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> "$bytes B"
    }

    private fun formatUptime(ms: Long): String {
        val totalSeconds = (ms / 1000).coerceAtLeast(0)
        val days = totalSeconds / 86400
        val hours = (totalSeconds % 86400) / 3600
        val minutes = (totalSeconds % 3600) / 60
        return buildString {
            if (days > 0) append("${days}天")
            if (days > 0 || hours > 0) append("${hours}小时")
            append("${minutes}分钟")
        }
    }

    fun setMediaVolume(level: Int): Boolean {
        val audio = context.getSystemService(AudioManager::class.java) ?: return false
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val target = level.coerceIn(0, max)
        return runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0); true }
            .getOrDefault(false)
    }

    fun setMediaVolumePercent(percent: Int): Boolean {
        val audio = context.getSystemService(AudioManager::class.java) ?: return false
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val target = ((percent.coerceIn(0, 100) * max + 50) / 100).coerceIn(0, max)
        return runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0); true }
            .getOrDefault(false)
    }

    fun setBrightness(level: Int): Boolean {
        if (!Settings.System.canWrite(context)) return false
        return runCatching {
            Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
            Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, level.coerceIn(0, 255))
            true
        }.getOrDefault(false)
    }

    fun canWriteSystemSettings(): Boolean = Settings.System.canWrite(context)

    /** Direct Settings.System controls used when the user granted WRITE_SETTINGS (no shell). */
    fun setAutoRotate(enabled: Boolean): Boolean = writeSystemSetting(
        Settings.System.ACCELEROMETER_ROTATION, if (enabled) 1 else 0
    )

    fun setRotationLocked(rotation: Int): Boolean {
        if (rotation !in 0..3) return false
        if (!writeSystemSetting(Settings.System.ACCELEROMETER_ROTATION, 0)) return false
        return writeSystemSetting(Settings.System.USER_ROTATION, rotation)
    }

    fun setAdaptiveBrightness(enabled: Boolean): Boolean = writeSystemSetting(
        Settings.System.SCREEN_BRIGHTNESS_MODE,
        if (enabled) Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC else Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
    )

    fun setScreenTimeout(seconds: Int): Boolean =
        writeSystemSetting(Settings.System.SCREEN_OFF_TIMEOUT, seconds * 1000)

    private fun writeSystemSetting(key: String, value: Int): Boolean {
        if (!Settings.System.canWrite(context)) return false
        return runCatching {
            Settings.System.putInt(context.contentResolver, key, value)
        }.getOrDefault(false)
    }

    private fun isWifiConnected(): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }
}
