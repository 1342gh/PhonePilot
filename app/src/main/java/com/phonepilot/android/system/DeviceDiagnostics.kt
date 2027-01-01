package com.phonepilot.android.system

import android.app.ActivityManager
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.display.DisplayManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import android.os.SystemClock
import android.provider.Settings
import android.view.Display
import com.phonepilot.android.access.AutomationAccessibilityService
import com.phonepilot.android.data.AppSettings
import com.phonepilot.android.data.PermissionMode
import com.phonepilot.android.shell.ShellGateway
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Read-only hardware-level diagnostics and system/runtime environment report.
 * Uses Android APIs first; a handful of fixed, read-only sysfs/getprop reads use the available
 * Root/Shizuku gateway as fallback (for SoC, CPU frequency, GPU, SELinux/boot state). It never
 * writes settings, files or hardware state.
 */
data class CoreFreqInfo(val index: Int, val maxKhz: Long, val curKhz: Long?)

/** Parses `grep -H . .../cpu*\/cpufreq/{cpuinfo_max_freq,scaling_cur_freq}` output. */
internal fun parseCpuFreqGrep(text: String): List<CoreFreqInfo> {
    val maxByCore = mutableMapOf<Int, Long>()
    val curByCore = mutableMapOf<Int, Long>()
    val pattern = Regex("cpu([0-9]+)/cpufreq/(cpuinfo_max_freq|scaling_cur_freq):([0-9]+)")
    text.lineSequence().forEach { line ->
        val match = pattern.find(line) ?: return@forEach
        val core = match.groupValues[1].toIntOrNull() ?: return@forEach
        val value = match.groupValues[3].toLongOrNull() ?: return@forEach
        if (match.groupValues[2] == "cpuinfo_max_freq") maxByCore[core] = value else curByCore[core] = value
    }
    return maxByCore.keys.sorted().mapNotNull { core ->
        maxByCore[core]?.let { CoreFreqInfo(core, it, curByCore[core]) }
    }
}

class DeviceDiagnostics(private val context: Context) {

    suspend fun hardwareReport(shell: ShellGateway): String = withContext(Dispatchers.IO) {
        val out = StringBuilder()
        out.appendLine("【硬件级检测报告】（只读）")

        val brand = Build.BRAND.orEmpty()
        val manufacturer = Build.MANUFACTURER.orEmpty()
        val model = Build.MODEL.orEmpty()
        out.appendLine("设备：$manufacturer $model（brand=${brand.ifBlank { "?" }}，device=${Build.DEVICE}，board=${Build.BOARD}，hardware=${Build.HARDWARE}）")

        val socModel = (if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL else null)
            ?.takeIf { it.isNotBlank() }
            ?: shellText(shell, "getprop ro.soc.model")
        val socMfg = (if (Build.VERSION.SDK_INT >= 31) Build.SOC_MANUFACTURER else null)
            ?.takeIf { it.isNotBlank() }
            ?: shellText(shell, "getprop ro.soc.manufacturer")
        val soc = listOfNotNull(socModel, socMfg).joinToString(" / ").ifBlank { "未知" }
        out.appendLine("SoC：$soc")

        val freqs = cpuFrequencies(shell)
        val coreCount = freqs.size.takeIf { it > 0 } ?: Runtime.getRuntime().availableProcessors()
        out.appendLine("CPU：$coreCount 核；ABI=${Build.SUPPORTED_ABIS.joinToString(", ").ifBlank { "未知" }}")
        if (freqs.isNotEmpty()) {
            val groups = freqs.groupBy { it.maxKhz }.toSortedMap()
            val maxText = groups.entries.joinToString("，") { (khz, list) -> "${formatGhz(khz)} ×${list.size}" }
            val current = freqs.mapNotNull { it.curKhz }.takeIf { it.isNotEmpty() }?.average()
            out.appendLine("  最高频率：$maxText" + (current?.let { "；采样当前平均≈${formatGhz(it)}" } ?: ""))
        }

        out.appendLine("GPU：${gpuModel(shell) ?: "未知"}")

        val mem = memorySummary()
        out.appendLine("内存：$mem")
        out.appendLine("存储（/data）：${storageSummary()}")

        out.appendLine(batterySummary())
        out.appendLine(displaySummary())
        out.appendLine(temperatureStatus())
        out.appendLine(sensorSummary())
        cameraSummary()?.let { out.appendLine("摄像头：$it") }
        out.appendLine("硬件特性：${hardwareFeatures().ifBlank { "未检测到常见硬件特性" }}")
        out.toString().trimEnd()
    }

    suspend fun environmentReport(shell: ShellGateway, settings: AppSettings): String = withContext(Dispatchers.IO) {
        val out = StringBuilder()
        out.appendLine("【环境检测报告】（只读）")
        out.appendLine("系统：Android ${Build.VERSION.RELEASE.orEmpty()}（API ${Build.VERSION.SDK_INT}）；安全补丁 ${Build.VERSION.SECURITY_PATCH.orEmpty()}；类型=${Build.TYPE.orEmpty()}；标签=${Build.TAGS.orEmpty()}")
        out.appendLine("Build：ID=${Build.ID}；显示=${Build.DISPLAY}；增量=${Build.VERSION.INCREMENTAL.orEmpty()}")
        out.appendLine("Build 指纹：${Build.FINGERPRINT}")
        out.appendLine("内核：${System.getProperty("os.version").orEmpty()}；Runtime=${System.getProperty("java.vm.version").orEmpty()}")
        val radio = Build.getRadioVersion().orEmpty()
            .split(',')
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString(" / ")
            .ifBlank { "未知" }
        out.appendLine("设备：${Build.MANUFACTURER} ${Build.MODEL}（device=${Build.DEVICE}，board=${Build.BOARD}，hardware=${Build.HARDWARE}）；基带=$radio；bootloader=${Build.BOOTLOADER.orEmpty().ifBlank { "未知" }}")
        val now = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        out.appendLine("运行环境：语言=${Locale.getDefault().toLanguageTag()}；时区=${TimeZone.getDefault().id}；当前时间=$now；已开机 ${formatUptime(SystemClock.elapsedRealtime())}")

        val selinux = selinuxStatus(shell)
        out.appendLine("SELinux：${selinux ?: "未知（无法读取）"}")

        val verified = shellText(shell, "getprop ro.boot.verifiedbootstate", 5)
        val flashLocked = shellText(shell, "getprop ro.boot.flash.locked", 5)
        val vbmeta = shellText(shell, "getprop ro.boot.vbmeta.device_state", 5)
        if (verified != null || flashLocked != null || vbmeta != null) {
            out.appendLine("启动完整性：verifiedbootstate=${verified ?: "未知"}；flash.locked=${flashLocked ?: "未知"}；vbmeta.device_state=${vbmeta ?: "未知"}")
        }

        val backend = shell.backendName() ?: "无"
        val allPackages = packageList(shell, thirdPartyOnly = false)
        val thirdParty = packageList(shell, thirdPartyOnly = true)
        val installed = allPackages.orEmpty().toSet()
        val knownRootTools = linkedMapOf(
            "me.weishu.kernelsu" to "KernelSU",
            "com.rifsxd.ksunext" to "KernelSU Next",
            "com.sukisu.ultra" to "SukiSU Ultra",
            "com.topjohnwu.magisk" to "Magisk",
            "io.github.huskydg.magisk" to "Magisk Alpha",
            "me.bmax.apatch" to "APatch",
            "moe.shizuku.privileged.api" to "Shizuku",
            "org.lsposed.manager" to "LSPosed",
            "com.termux" to "Termux"
        ).filterKeys { it in installed }.values.toList()
        out.appendLine("Root/Shell：Shell 后端=$backend；检测到相关工具=${knownRootTools.joinToString("、").ifBlank { "无（按已知包名，不代表没有其它 Root 方案）" }}")
        if (allPackages != null) {
            out.appendLine("应用包：总数=${allPackages.size}" + (thirdParty?.let { "；第三方=${it.size}" } ?: ""))
        }
        out.appendLine("调试/安全：开发者选项=${settingState(Settings.Global.DEVELOPMENT_SETTINGS_ENABLED)}；ADB=${settingState(Settings.Global.ADB_ENABLED)}；无线调试=${settingStateString("adb_wifi_enabled")}；飞行模式=${settingState(Settings.Global.AIRPLANE_MODE_ON)}；锁屏密码=${if (context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true) "有" else "无/未知"}")
        out.appendLine("网络：${networkSummary()}")
        out.appendLine("无障碍：${accessibilitySummary()}")
        out.appendLine("默认输入法：${Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD) ?: "未知"}")
        val permission = when (settings.permissionMode) {
            PermissionMode.READ_ONLY -> "只读"
            PermissionMode.CONFIRM -> "确认"
            PermissionMode.FULL -> "完全"
            PermissionMode.CUSTOM -> "自定义"
        }
        out.appendLine("AI控制台：版本=${appVersionName()}；权限=$permission；自动化=${if (AutomationAccessibilityService.instance != null) "无障碍" else if (shell.available()) "Shell 回退" else "未就绪"}")
        out.toString().trimEnd()
    }

    private suspend fun shellText(shell: ShellGateway, command: String, timeoutSeconds: Int = 8): String? {
        val result = runCatching { shell.execute(command, timeoutSeconds) }.getOrNull() ?: return null
        if (result.timedOut) return null
        return result.stdout.trim().takeIf { it.isNotEmpty() }
    }

    // ---------------------------------------------------------------------------------------------
    // CPU / GPU
    // ---------------------------------------------------------------------------------------------

    private suspend fun cpuFrequencies(shell: ShellGateway): List<CoreFreqInfo> {
        val fromFiles = runCatching {
            val cpuRoot = File("/sys/devices/system/cpu")
            val cpuDirs = cpuRoot.listFiles()?.filter { it.name.matches(Regex("cpu[0-9]+")) }
                ?.sortedBy { it.name.removePrefix("cpu").toIntOrNull() ?: Int.MAX_VALUE }
                .orEmpty()
            cpuDirs.mapNotNull { dir ->
                val base = File(dir, "cpufreq")
                val max = readLongFile(File(base, "cpuinfo_max_freq")) ?: return@mapNotNull null
                val cur = readLongFile(File(base, "scaling_cur_freq"))
                CoreFreqInfo(dir.name.removePrefix("cpu").toIntOrNull() ?: 0, max, cur)
            }
        }.getOrDefault(emptyList())
        if (fromFiles.isNotEmpty()) return fromFiles

        val text = shellText(
            shell,
            "grep -H . /sys/devices/system/cpu/cpu[0-9]*/cpufreq/cpuinfo_max_freq /sys/devices/system/cpu/cpu[0-9]*/cpufreq/scaling_cur_freq",
            8
        ) ?: return emptyList()
        return parseCpuFreqGrep(text)
    }

    private suspend fun gpuModel(shell: ShellGateway): String? {
        val paths = listOf(
            "/sys/class/kgsl/kgsl-3d0/gpu_model",
            "/sys/kernel/gpu/gpu_model",
            "/sys/class/drm/card0/device/product_id"
        )
        paths.forEach { path ->
            readShortFile(path)?.let { if (it.isNotBlank()) return it }
        }
        paths.forEach { path ->
            shellText(shell, "cat $path", 5)?.let { if (it.isNotBlank()) return it }
        }
        return shellText(shell, "getprop ro.hardware.vulkan", 5)?.let { "Vulkan 驱动=$it" }
            ?: shellText(shell, "getprop ro.hardware.egl", 5)?.let { "EGL 驱动=$it" }
    }

    private fun readLongFile(file: File): Long? =
        runCatching { file.takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull() }.getOrNull()

    private fun readShortFile(path: String): String? = runCatching {
        val file = File(path)
        if (!file.isFile) null else file.readText().trim().take(200).takeIf { it.isNotEmpty() }
    }.getOrNull()

    private fun formatGhz(khz: Double): String = String.format(Locale.US, "%.2f GHz", khz / 1_000_000.0)

    private fun formatGhz(khz: Long): String = formatGhz(khz.toDouble())

    // ---------------------------------------------------------------------------------------------
    // Memory / storage / battery / display / thermal / sensors / cameras / features
    // ---------------------------------------------------------------------------------------------

    private fun memorySummary(): String {
        val am = context.getSystemService(ActivityManager::class.java) ?: return "未知"
        return runCatching {
            val info = ActivityManager.MemoryInfo()
            am.getMemoryInfo(info)
            val used = info.totalMem - info.availMem
            "总 ${formatBytes(info.totalMem)}；已用 ${formatBytes(used)}；可用 ${formatBytes(info.availMem)}；低内存=${info.lowMemory}"
        }.getOrDefault("未知")
    }

    private fun storageSummary(): String {
        return runCatching {
            val stat = StatFs(Environment.getDataDirectory().absolutePath)
            "总 ${formatBytes(stat.totalBytes)}；已用 ${formatBytes(stat.totalBytes - stat.availableBytes)}；可用 ${formatBytes(stat.availableBytes)}"
        }.getOrDefault("未知")
    }

    private fun batterySummary(): String {
        val bm = context.getSystemService(BatteryManager::class.java)
        val sticky = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        val level = (sticky?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)?.takeIf { it >= 0 }
            ?: bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it >= 0 })
        val health = healthLabel(sticky?.getIntExtra(BatteryManager.EXTRA_HEALTH, 0) ?: 0)
        val status = batteryStatusLabel(sticky?.getIntExtra(BatteryManager.EXTRA_STATUS, 0) ?: 0)
        val plugged = pluggedLabel(sticky?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0)
        val temp = sticky?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
            ?.takeIf { it != Int.MIN_VALUE }?.let { String.format(Locale.US, "%.1f°C", it / 10.0) }
        val voltage = sticky?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1)?.takeIf { it > 0 }?.let { "${it}mV" }
        val tech = sticky?.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY)?.takeIf { it.isNotBlank() }

        val chargeUah = bm?.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)?.takeIf { it != Long.MIN_VALUE && it != Int.MIN_VALUE.toLong() }
        val currentUa = bm?.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)?.takeIf { it != Long.MIN_VALUE && it != Int.MIN_VALUE.toLong() }
        val energyNwh = bm?.getLongProperty(BatteryManager.BATTERY_PROPERTY_ENERGY_COUNTER)?.takeIf { it != Long.MIN_VALUE && it != Int.MIN_VALUE.toLong() }

        val parts = mutableListOf<String>()
        if (level != null) parts += "电量=$level%"
        parts += "状态=$status"
        parts += "健康=$health"
        if (temp != null) parts += "温度=$temp"
        if (voltage != null) parts += "电压=$voltage"
        if (tech != null) parts += "技术=$tech"
        parts += "充电来源=$plugged"
        // The charge-counter unit is vendor-dependent in practice (this MIUI device reports its
        // 3590 value roughly as mAh, not the documented µAh), so show the raw value without
        // claiming a conversion. Never convert it to a misleading "3mAh".
        if (chargeUah != null) parts += "电量计原始值=$chargeUah（厂商单位）"
        if (currentUa != null) parts += "电流≈${currentUa / 1000}mA（符号/比例依机型）"
        if (energyNwh != null) parts += "剩余能量≈${energyNwh / 1_000_000}mWh"
        return "电池：" + parts.joinToString("；")
    }

    private fun healthLabel(value: Int): String = when (value) {
        BatteryManager.BATTERY_HEALTH_GOOD -> "良好"
        BatteryManager.BATTERY_HEALTH_OVERHEAT -> "过热"
        BatteryManager.BATTERY_HEALTH_DEAD -> "失效"
        BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "过压"
        BatteryManager.BATTERY_HEALTH_COLD -> "过冷"
        BatteryManager.BATTERY_HEALTH_UNKNOWN -> "未知"
        else -> "未知($value)"
    }

    private fun batteryStatusLabel(value: Int): String = when (value) {
        BatteryManager.BATTERY_STATUS_CHARGING -> "充电中"
        BatteryManager.BATTERY_STATUS_DISCHARGING -> "放电中"
        BatteryManager.BATTERY_STATUS_FULL -> "已充满"
        BatteryManager.BATTERY_STATUS_NOT_CHARGING -> "未充电"
        else -> "未知"
    }

    private fun pluggedLabel(value: Int): String = when (value) {
        BatteryManager.BATTERY_PLUGGED_AC -> "AC"
        BatteryManager.BATTERY_PLUGGED_USB -> "USB"
        BatteryManager.BATTERY_PLUGGED_WIRELESS -> "无线"
        BatteryManager.BATTERY_PLUGGED_DOCK -> "底座"
        0 -> "电池"
        else -> "其它($value)"
    }

    private fun displaySummary(): String {
        val display = context.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)
            ?: return "未知"
        return runCatching {
            val mode = display.mode
            val hz = display.supportedModes.map { it.refreshRate }.maxOrNull()
            val density = context.resources.displayMetrics.densityDpi
            "分辨率=${mode.physicalWidth}×${mode.physicalHeight}；密度=${density}dpi；当前刷新率≈${String.format(Locale.US, "%.0f", mode.refreshRate)}Hz；最高≈${String.format(Locale.US, "%.0f", hz ?: mode.refreshRate)}Hz"
        }.getOrDefault("未知")
    }

    private fun temperatureStatus(): String {
        val pm = context.getSystemService(PowerManager::class.java) ?: return "温控=未知"
        val status = when (pm.currentThermalStatus) {
            PowerManager.THERMAL_STATUS_NONE -> "正常"
            PowerManager.THERMAL_STATUS_LIGHT -> "轻度"
            PowerManager.THERMAL_STATUS_MODERATE -> "中度"
            PowerManager.THERMAL_STATUS_SEVERE -> "严重"
            PowerManager.THERMAL_STATUS_CRITICAL -> "临界"
            PowerManager.THERMAL_STATUS_EMERGENCY -> "紧急"
            PowerManager.THERMAL_STATUS_SHUTDOWN -> "关机"
            else -> "未知"
        }
        return "温控：thermalStatus=$status（${pm.currentThermalStatus}）；省电模式=${pm.isPowerSaveMode}"
    }

    private fun sensorSummary(): String {
        val manager = context.getSystemService(SensorManager::class.java) ?: return "传感器：未知"
        val sensors = runCatching { manager.getSensorList(Sensor.TYPE_ALL) }.getOrNull().orEmpty()
        if (sensors.isEmpty()) return "传感器：未知"
        val labels = sensors.map { sensorLabel(it.type) ?: it.name }.distinct().take(24)
        return "传感器：共 ${sensors.size} 个；类型=${labels.joinToString("、").take(1000)}"
    }

    private fun sensorLabel(type: Int): String? = when (type) {
        Sensor.TYPE_ACCELEROMETER -> "加速度计"
        Sensor.TYPE_MAGNETIC_FIELD -> "磁力计"
        Sensor.TYPE_GYROSCOPE -> "陀螺仪"
        Sensor.TYPE_LIGHT -> "光线"
        Sensor.TYPE_PRESSURE -> "气压计"
        Sensor.TYPE_PROXIMITY -> "距离"
        Sensor.TYPE_GRAVITY -> "重力"
        Sensor.TYPE_LINEAR_ACCELERATION -> "线性加速度"
        Sensor.TYPE_ROTATION_VECTOR -> "旋转矢量"
        Sensor.TYPE_RELATIVE_HUMIDITY -> "湿度"
        Sensor.TYPE_AMBIENT_TEMPERATURE -> "环境温度"
        Sensor.TYPE_STEP_DETECTOR -> "计步检测"
        Sensor.TYPE_STEP_COUNTER -> "计步器"
        Sensor.TYPE_HEART_RATE -> "心率"
        Sensor.TYPE_GAME_ROTATION_VECTOR -> "游戏旋转矢量"
        Sensor.TYPE_SIGNIFICANT_MOTION -> "显著运动"
        else -> null
    }

    private fun cameraSummary(): String? {
        val cm = context.getSystemService(CameraManager::class.java) ?: return null
        val ids = runCatching { cm.cameraIdList }.getOrNull() ?: return null
        if (ids.isEmpty()) return "未检测到摄像头"
        val parts = ids.mapNotNull { id ->
            runCatching {
                val chars = cm.getCameraCharacteristics(id)
                val facing = when (chars.get(CameraCharacteristics.LENS_FACING)) {
                    CameraCharacteristics.LENS_FACING_FRONT -> "前置"
                    CameraCharacteristics.LENS_FACING_BACK -> "后置"
                    CameraCharacteristics.LENS_FACING_EXTERNAL -> "外接"
                    else -> "未知"
                }
                val size = chars.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)
                val mp = size?.let { "，${"%.1f".format(Locale.US, (it.width.toLong() * it.height) / 1_000_000.0)}MP" }.orEmpty()
                "$id=$facing$mp"
            }.getOrNull()
        }
        return if (parts.isEmpty()) "检测到 ${ids.size} 个摄像头（无法读取详情）" else parts.joinToString("；")
    }

    private fun hardwareFeatures(): String {
        val pm = context.packageManager
        val features = listOf(
            "android.hardware.wifi" to "WiFi",
            "android.hardware.wifi.direct" to "WiFi Direct",
            "android.hardware.wifi.aware" to "WiFi Aware",
            "android.hardware.bluetooth" to "蓝牙",
            "android.hardware.bluetooth_le" to "BLE",
            "android.hardware.nfc" to "NFC",
            "android.hardware.nfc.hce" to "NFC HCE",
            "android.hardware.location.gps" to "GPS",
            "android.hardware.telephony" to "蜂窝通信",
            "android.hardware.usb.host" to "USB Host",
            "android.hardware.usb.accessory" to "USB Accessory",
            "android.hardware.fingerprint" to "指纹",
            "android.hardware.biometrics.face" to "人脸识别",
            "android.hardware.iris" to "虹膜",
            "android.hardware.camera" to "摄像头",
            "android.hardware.camera.front" to "前置摄像头",
            "android.hardware.camera.flash" to "闪光灯",
            "android.hardware.camera.autofocus" to "自动对焦",
            "android.hardware.sensor.accelerometer" to "加速度传感器",
            "android.hardware.sensor.gyroscope" to "陀螺仪传感器",
            "android.hardware.sensor.compass" to "电子罗盘",
            "android.hardware.sensor.light" to "光线传感器",
            "android.hardware.sensor.proximity" to "距离传感器",
            "android.hardware.sensor.barometer" to "气压传感器",
            "android.hardware.sensor.heartrate" to "心率传感器",
            "android.hardware.sensor.stepcounter" to "计步器",
            "android.hardware.sensor.stepdetector" to "计步检测器",
            "android.hardware.consumerir" to "红外发射",
            "android.hardware.audio.low_latency" to "音频低延迟",
            "android.hardware.midi" to "MIDI"
        )
        return features.filter { (name, _) -> runCatching { pm.hasSystemFeature(name) }.getOrDefault(false) }
            .joinToString("、") { it.second }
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

    // ---------------------------------------------------------------------------------------------
    // Environment helpers
    // ---------------------------------------------------------------------------------------------

    private suspend fun selinuxStatus(shell: ShellGateway): String? {
        val direct = readShortFile("/sys/fs/selinux/enforce")
        val raw = direct ?: shellText(shell, "getenforce", 5)
        return when (raw?.trim()?.lowercase(Locale.ROOT)) {
            "1", "enforcing" -> "Enforcing（强制）"
            "0", "permissive" -> "Permissive（宽容）"
            null -> null
            else -> raw
        }
    }

    private suspend fun packageList(shell: ShellGateway, thirdPartyOnly: Boolean): List<String>? {
        val text = shellText(shell, if (thirdPartyOnly) "pm list packages -3" else "pm list packages", 8) ?: return null
        return text.lineSequence().mapNotNull { line ->
            line.trim().removePrefix("package:").takeIf { it.isNotBlank() }
        }.toList()
    }

    private fun settingState(name: String): String = settingStateString(name)

    private fun settingStateString(name: String): String {
        val value = runCatching { Settings.Global.getInt(context.contentResolver, name, -1) }.getOrDefault(-1)
        return when (value) {
            1 -> "开"
            0 -> "关"
            else -> "未知"
        }
    }

    private fun networkSummary(): String {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return "未知"
        val network = cm.activeNetwork ?: return "无活动网络"
        val caps = cm.getNetworkCapabilities(network) ?: return "无网络能力信息"
        val transports = buildList {
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) add("WiFi")
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) add("蜂窝")
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) add("以太网")
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) add("VPN")
        }.joinToString("+").ifBlank { "未知" }
        val internet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        val validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        val metered = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        val privateDnsRaw = runCatching { Settings.Global.getString(context.contentResolver, "private_dns_mode") }.getOrNull()
        val privateDns = when (privateDnsRaw) {
            "hostname" -> "主机名模式"
            "opportunistic" -> "自动"
            "off" -> "关闭"
            else -> "未知"
        }
        return "传输=$transports；互联网能力=$internet；已验证=$validated；计费网络=$metered；私有 DNS=$privateDns"
    }

    private fun accessibilitySummary(): String {
        val raw = runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        }.getOrNull()
        val services = raw?.split(':')?.map { it.trim() }?.filter { it.isNotBlank() }.orEmpty().distinct()
        return if (services.isEmpty()) "未启用" else "${services.size} 项：${services.joinToString("、").take(800)}"
    }

    private fun appVersionName(): String = runCatching {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo(context.packageName, 0).versionName
    }.getOrNull().orEmpty().ifBlank { "未知" }
}
