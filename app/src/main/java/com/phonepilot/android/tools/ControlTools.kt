package com.phonepilot.android.tools

import android.util.Base64
import com.phonepilot.android.policy.AccessPolicy
import com.phonepilot.android.shell.ShellGateway
import com.phonepilot.android.shell.ShellResult
import com.phonepilot.android.tools.Schemas.int
import com.phonepilot.android.tools.Schemas.obj
import com.phonepilot.android.tools.Schemas.str
import com.phonepilot.android.xposed.LspBridgeProtocol
import kotlinx.serialization.json.JsonObject
import org.json.JSONArray
import org.json.JSONObject

private val PACKAGE_NAME = Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+")
private val SHELL_ERROR = Regex("(?im)^\\s*(error|failure|failed|exception)\\b")
private val SHELL_HINTS = listOf(
    "permission denied", "not allowed", "not permitted", "unknown command",
    "operation not permitted", "requires "
)

private fun q(value: String): String = "'" + value.replace("'", "'\\''") + "'"

private fun shellFailed(result: ShellResult): Boolean {
    if (result.exitCode != 0 || result.timedOut) return true
    val text = (result.stdout + "\n" + result.stderr).trim()
    val lower = text.lowercase()
    return SHELL_ERROR.containsMatchIn(text) || SHELL_HINTS.any { lower.contains(it) }
}

/** Accepts on/off, true/false, 1/0, enable/disable/enabled/disabled. */
internal fun parseControlState(raw: String?): Boolean? = when (raw?.trim()?.lowercase()) {
    "on", "true", "1", "enable", "enabled" -> true
    "off", "false", "0", "disable", "disabled" -> false
    else -> null
}

private suspend fun runFirst(ctx: ToolContext, commands: List<String>): ShellResult {
    var last = ShellResult(-1, "", "没有可执行的命令", false, "无")
    for (command in commands) {
        last = ctx.services.shellGateway.execute(command, ctx.settings.shellTimeoutSeconds)
        if (!shellFailed(last)) return last
    }
    return last
}

private fun outcome(successText: String, result: ShellResult): ToolResult {
    if (shellFailed(result)) {
        return ToolResult(false, "失败：$successText\n${result.summary()}")
    }
    return ToolResult(true, "$successText\n${result.summary()}")
}

/**
 * Hardware/software switches and common system settings. Root/Shizuku shell commands are used
 * for settings that normal third-party apps are not allowed to change on modern Android.
 */
class DeviceControlTool : Tool {
    override val name = "device_control"
    override val description =
        "控制手机硬件/系统开关与常用设置。action + value：brightness(0-100)，volume(0-100，媒体音量)，" +
        "rotation(auto/portrait/landscape/reverse_portrait/reverse_landscape)，auto_rotate(on/off)，" +
        "screen_timeout(5-1800 秒)，adaptive_brightness(on/off)，wifi(on/off)，mobile_data(on/off)，" +
        "bluetooth(on/off)，airplane_mode(on/off)，location(on/off)，nfc(on/off)，dnd(on/off)。" +
        "这些是修改操作，只读模式会被阻止。网络开关会断网；先确认用户意图，操作后再用 get_device_status 或系统命令确认。"

    override val parameters = obj(
        "action" to str("要执行的控制动作"),
        "value" to str("数字或 on/off 等状态（按 action 的描述）")
    )

    override fun assess(input: JsonObject) = RiskAssessment(RiskLevel.HIGH, "修改设备硬件/系统设置")

    override suspend fun execute(input: JsonObject, ctx: ToolContext): ToolResult {
        val action = Args.str(input, "action")?.trim()?.lowercase()
            ?: return ToolResult(false, "缺少 action")
        val raw = Args.str(input, "value")?.trim()
            ?: return ToolResult(false, "缺少 value")
        val shell = ctx.services.shellGateway
        val timeout = ctx.settings.shellTimeoutSeconds

        when (action) {
            "brightness" -> {
                val pct = raw.toIntOrNull()?.takeIf { it in 0..100 }
                    ?: return ToolResult(false, "brightness 的 value 必须是 0-100 的整数")
                val level = ((pct * 255 + 50) / 100).coerceIn(0, 255)
                if (ctx.services.deviceController.setBrightness(level)) {
                    return ToolResult(true, "已设置屏幕亮度 ${pct}%（$level/255，WRITE_SETTINGS 直写，无 Shell）")
                }
                val res = shell.execute(
                    "settings put system screen_brightness_mode 0; settings put system screen_brightness $level",
                    timeout
                )
                return outcome("已设置屏幕亮度 ${pct}%（$level/255）", res)
            }
            "volume" -> {
                val pct = raw.toIntOrNull()?.takeIf { it in 0..100 }
                    ?: return ToolResult(false, "volume 的 value 必须是 0-100 的整数")
                val ok = ctx.services.deviceController.setMediaVolumePercent(pct)
                val abs = ctx.services.deviceController.status().mediaVolume
                return if (ok) ToolResult(true, "已将媒体音量设为 $pct%（当前音量索引 $abs）")
                else ToolResult(false, "设置媒体音量失败")
            }
            "rotation" -> {
                val rotation = when (raw.lowercase()) {
                    "auto" -> "auto"
                    "portrait", "0" -> "0"
                    "landscape", "90", "1" -> "1"
                    "reverse_portrait", "180", "2" -> "2"
                    "reverse_landscape", "270", "3" -> "3"
                    else -> null
                } ?: return ToolResult(
                    false,
                    "rotation 的 value 必须是 auto/portrait/landscape/reverse_portrait/reverse_landscape"
                )
                if (rotation == "auto") {
                    if (ctx.services.deviceController.setAutoRotate(true)) {
                        return ToolResult(true, "已开启自动旋转（WRITE_SETTINGS 直写，无 Shell）")
                    }
                } else if (ctx.services.deviceController.setRotationLocked(rotation.toInt())) {
                    return ToolResult(true, "已锁定屏幕方向（user_rotation=$rotation，WRITE_SETTINGS 直写，无 Shell）")
                }
                val res = if (rotation == "auto") {
                    shell.execute("settings put system accelerometer_rotation 1", timeout)
                } else {
                    shell.execute(
                        "settings put system accelerometer_rotation 0; settings put system user_rotation $rotation",
                        timeout
                    )
                }
                return outcome(
                    if (rotation == "auto") "已开启自动旋转" else "已锁定屏幕方向（user_rotation=$rotation）",
                    res
                )
            }
            "auto_rotate" -> {
                val on = parseControlState(raw) ?: return ToolResult(false, "auto_rotate 的 value 需为 on/off")
                if (ctx.services.deviceController.setAutoRotate(on)) {
                    return ToolResult(true, if (on) "已开启自动旋转（无 Shell）" else "已关闭自动旋转（无 Shell）")
                }
                val res = shell.execute("settings put system accelerometer_rotation ${if (on) 1 else 0}", timeout)
                return outcome(if (on) "已开启自动旋转" else "已关闭自动旋转", res)
            }
            "adaptive_brightness" -> {
                val on = parseControlState(raw) ?: return ToolResult(false, "adaptive_brightness 的 value 需为 on/off")
                if (ctx.services.deviceController.setAdaptiveBrightness(on)) {
                    return ToolResult(true, if (on) "已开启自动亮度（无 Shell）" else "已关闭自动亮度（无 Shell）")
                }
                val res = shell.execute("settings put system screen_brightness_mode ${if (on) 1 else 0}", timeout)
                return outcome(if (on) "已开启自动亮度" else "已关闭自动亮度", res)
            }
            "screen_timeout" -> {
                val seconds = raw.toIntOrNull()?.takeIf { it in 5..1800 }
                    ?: return ToolResult(false, "screen_timeout 的 value 必须是 5-1800 的秒数")
                if (ctx.services.deviceController.setScreenTimeout(seconds)) {
                    return ToolResult(true, "已将屏幕自动关闭时间设为 $seconds 秒（无 Shell）")
                }
                val res = shell.execute("settings put system screen_off_timeout ${seconds * 1000}", timeout)
                return outcome("已将屏幕自动关闭时间设为 $seconds 秒", res)
            }
            "wifi" -> {
                val on = parseControlState(raw) ?: return ToolResult(false, "wifi 的 value 需为 on/off")
                val res = runFirst(
                    ctx,
                    listOf(
                        "cmd wifi set-wifi-enabled ${if (on) "enabled" else "disabled"}",
                        "svc wifi ${if (on) "enable" else "disable"}"
                    )
                )
                return outcome(if (on) "已开启 Wi-Fi" else "已关闭 Wi-Fi", res)
            }
            "mobile_data" -> {
                val on = parseControlState(raw) ?: return ToolResult(false, "mobile_data 的 value 需为 on/off")
                val res = runFirst(ctx, listOf("svc data ${if (on) "enable" else "disable"}"))
                return outcome(if (on) "已开启移动数据" else "已关闭移动数据", res)
            }
            "bluetooth" -> {
                val on = parseControlState(raw) ?: return ToolResult(false, "bluetooth 的 value 需为 on/off")
                val word = if (on) "enable" else "disable"
                val res = runFirst(ctx, listOf("cmd bluetooth_manager $word", "svc bluetooth $word"))
                return outcome(if (on) "已开启蓝牙" else "已关闭蓝牙", res)
            }
            "airplane_mode" -> {
                val on = parseControlState(raw) ?: return ToolResult(false, "airplane_mode 的 value 需为 on/off")
                val word = if (on) "enable" else "disable"
                val res = runFirst(
                    ctx,
                    listOf(
                        "cmd connectivity airplane-mode $word",
                        "settings put global airplane_mode_on ${if (on) 1 else 0}; " +
                            "am broadcast -a android.intent.action.AIRPLANE_MODE --ez state ${if (on) "true" else "false"}"
                    )
                )
                return outcome(if (on) "已开启飞行模式" else "已关闭飞行模式", res)
            }
            "location" -> {
                val on = parseControlState(raw) ?: return ToolResult(false, "location 的 value 需为 on/off")
                val res = runFirst(
                    ctx,
                    listOf("cmd location set-location-enabled ${if (on) "true" else "false"}")
                )
                return outcome(if (on) "已开启定位开关" else "已关闭定位开关", res)
            }
            "nfc" -> {
                val on = parseControlState(raw) ?: return ToolResult(false, "nfc 的 value 需为 on/off")
                val res = runFirst(ctx, listOf("svc nfc ${if (on) "enable" else "disable"}"))
                return outcome(if (on) "已开启 NFC" else "已关闭 NFC", res)
            }
            "dnd" -> {
                val on = parseControlState(raw) ?: return ToolResult(false, "dnd 的 value 需为 on/off")
                val res = runFirst(ctx, listOf("cmd notification set_dnd ${if (on) "on" else "off"}"))
                return outcome(if (on) "已开启勿扰模式" else "已关闭勿扰模式", res)
            }
            else -> return ToolResult(
                false,
                "未知 action：$action。支持 brightness/volume/rotation/auto_rotate/screen_timeout/" +
                    "adaptive_brightness/wifi/mobile_data/bluetooth/airplane_mode/location/nfc/dnd"
            )
        }
    }
}

/** Install/uninstall/disable/enable apps. Protected system packages are never removed/disabled. */
class AppControlTool : Tool {
    override val name = "app_control"
    override val description =
        "软件（应用）控制。action：force_stop（强停），enable，disable（为当前用户禁用），" +
        "clear_data（清空应用数据，危险），uninstall（为当前用户卸载，系统预装可恢复），" +
        "install（需 path，安装或覆盖 APK，受 file 黑白名单与 app 白名单约束）。" +
        "通常需要 package；force_stop/enable/disable/clear_data/uninstall 受应用黑白名单约束；" +
        "禁止卸载/禁用 AI控制台 与系统关键包。属于修改操作，只读模式会被阻止。"

    override val parameters = obj(
        "action" to str("force_stop/enable/disable/clear_data/uninstall/install"),
        "package" to str("应用包名（install 不需要）"),
        "path" to str("APK 的绝对路径（仅 install）")
    )

    override fun assess(input: JsonObject) = RiskAssessment(RiskLevel.HIGH, "修改、停用、卸载或安装应用")

    override suspend fun execute(input: JsonObject, ctx: ToolContext): ToolResult {
        val action = Args.str(input, "action")?.trim()?.lowercase()
            ?: return ToolResult(false, "缺少 action")
        val shell = ctx.services.shellGateway
        val timeout = ctx.settings.shellTimeoutSeconds
        if (action == "install") {
            val path = Args.str(input, "path")?.trim().orEmpty()
            if (!path.startsWith("/") || !path.lowercase().endsWith(".apk")) {
                return ToolResult(false, "install 需要 path，且必须是 .apk 的绝对路径")
            }
            if (!AccessPolicy.isFileAllowed(path, ctx.settings.fileWhitelist, ctx.settings.fileBlacklist)) {
                return ToolResult(false, "已拒绝：APK 路径不在文件白名单内或命中文件黑名单。")
            }
            if (ctx.settings.appWhitelist.isNotEmpty()) {
                return ToolResult(false, "已拒绝：应用白名单启用时不能通过该工具安装新 APK（无法预先确认包名）。")
            }
            val res = shell.execute("pm install -r -g ${q(path)}", maxOf(timeout, 120))
            return outcome("安装结果：$path", res).copy(
                message = if (shellFailed(res)) "安装失败：$path\n${res.summary()}"
                else "已执行安装：$path\n${res.summary()}"
            )
        }
        val pkg = Args.str(input, "package")?.trim().orEmpty()
        if (!PACKAGE_NAME.matches(pkg)) return ToolResult(false, "package 不是合法包名：$pkg")
        if (pkg == "com.phonepilot.android") {
            return ToolResult(false, "已拒绝：不能通过该工具操作 AI控制台 自身。")
        }
        if (!AccessPolicy.isAppAllowed(pkg, ctx.settings.appWhitelist, ctx.settings.appBlacklist)) {
            return ToolResult(false, "已拒绝：应用 $pkg 不在应用白名单内或命中应用黑名单。")
        }
        val critical = setOf(
            "android", "com.android.systemui", "com.android.phone", "com.android.settings",
            "com.android.providers.settings", "com.android.permissioncontroller"
        )
        if (pkg in critical && action in setOf("disable", "clear_data", "uninstall")) {
            return ToolResult(false, "已拒绝：$pkg 是系统关键组件，不能通过 app_control 执行 $action。")
        }
        val (command, successText) = when (action) {
            "force_stop" -> "am force-stop ${q(pkg)}" to "已强停应用 $pkg"
            "enable" -> "pm enable ${q(pkg)}" to "已启用应用 $pkg"
            "disable" -> "pm disable-user --user 0 ${q(pkg)}" to "已为当前用户禁用应用 $pkg"
            "clear_data" -> "pm clear --user 0 ${q(pkg)}" to "已清空应用 $pkg 的数据"
            "uninstall" -> "pm uninstall --user 0 ${q(pkg)}" to "已为当前用户卸载应用 $pkg"
            else -> return ToolResult(
                false,
                "未知 action：$action。支持 force_stop/enable/disable/clear_data/uninstall/install"
            )
        }
        val res = shell.execute(command, maxOf(timeout, 25))
        return outcome(successText, res)
    }
}

/** Android multi-user control: list/current/switch/create/remove/start/stop. */
class SystemUserControlTool : Tool {
    override val name = "system_user_control"
    override val description =
        "Android 系统多用户层控制。action：list（列出用户与运行状态），current（当前用户），" +
        "switch（切到 user_id 的前台用户），create（用 name 创建新用户），remove（删除 user_id），" +
        "start（后台启动 user_id），stop（停止后台 user_id）。user_id/name 为对应参数。" +
        "删除用户、切换用户、创建/停止用户都是高风险修改，只读模式会被阻止；不要删除/停止当前用户或主用户 0。"

    override val parameters = obj(
        "action" to str("list/current/switch/create/remove/start/stop"),
        "user_id" to int("目标 Android 用户 ID（switch/remove/start/stop 需要）"),
        "name" to str("新用户名称（仅 create）")
    )

    override fun assess(input: JsonObject): RiskAssessment {
        val action = Args.str(input, "action")?.trim()?.lowercase()
        return if (action == "list" || action == "current") {
            RiskAssessment(RiskLevel.OBSERVE, "只读查询 Android 用户")
        } else {
            RiskAssessment(RiskLevel.HIGH, "修改 Android 多用户状态")
        }
    }

    override suspend fun execute(input: JsonObject, ctx: ToolContext): ToolResult {
        val action = Args.str(input, "action")?.trim()?.lowercase()
            ?: return ToolResult(false, "缺少 action")
        val shell = ctx.services.shellGateway
        val timeout = ctx.settings.shellTimeoutSeconds
        val usersResult = shell.execute("pm list users", timeout)
        if (shellFailed(usersResult)) {
            return ToolResult(false, "无法读取 Android 用户列表（设备可能不支持多用户）。\n${usersResult.summary()}")
        }
        val currentResult = shell.execute("am get-current-user", timeout)
        val currentId = currentResult.stdout.lineSequence().map { it.trim() }
            .lastOrNull { it.isNotEmpty() && it.all(Char::isDigit) }?.toIntOrNull()
        return when (action) {
            "list" -> {
                val users = parseAndroidUsers(usersResult.stdout)
                val summary = if (users.isEmpty()) usersResult.stdout.trim() else users.joinToString("\n") {
                    val current = if (it.id == currentId) "（当前）" else ""
                    "用户 ${it.id}：${it.name} [${it.flags}] running=${it.running}$current"
                }
                ToolResult(true, "Android 用户列表：\n$summary")
            }
            "current" -> {
                if (currentId == null) ToolResult(false, "无法解析当前用户。\n${currentResult.summary()}")
                else ToolResult(true, "当前前台用户 ID：$currentId")
            }
            "create" -> {
                val name = Args.str(input, "name")?.trim().orEmpty()
                if (name.isEmpty() || name.length > 40 || name.contains('\n') || name.contains('\r')) {
                    return ToolResult(false, "create 需要 1-40 个字符的 name（不能包含换行）")
                }
                val res = shell.execute("pm create-user ${q(name)}", maxOf(timeout, 25))
                val created = if (!shellFailed(res)) {
                    "已执行创建用户 ${q(name)}。\n${res.summary()}"
                } else "创建用户失败。\n${res.summary()}"
                ToolResult(!shellFailed(res), created + "\n\n${afterUsers(shell, timeout)}")
            }
            "switch", "remove", "start", "stop" -> {
                val id = Args.int(input, "user_id")
                    ?: return ToolResult(false, "$action 需要整数 user_id")
                if (id < 0) return ToolResult(false, "user_id 不能为负数")
                if (action in setOf("remove", "stop") && id == 0) {
                    return ToolResult(false, "已拒绝：不能 remove/stop 主用户 0")
                }
                if (action == "remove" && currentId != null && id == currentId) {
                    return ToolResult(false, "已拒绝：不能删除当前前台用户 $id。请先切换到其它用户。")
                }
                if (action == "stop" && currentId != null && id == currentId) {
                    return ToolResult(false, "已拒绝：不能停止当前前台用户 $id。")
                }
                val knownIds = parseAndroidUsers(usersResult.stdout).map { it.id }.toSet()
                if (knownIds.isNotEmpty() && id !in knownIds) {
                    return ToolResult(false, "user_id=$id 不存在。当前用户：${knownIds.joinToString(",")}")
                }
                val command = when (action) {
                    "switch" -> "am switch-user $id"
                    "remove" -> "pm remove-user $id"
                    "start" -> "am start-user -w $id"
                    else -> "am stop-user -w $id"
                }
                val res = shell.execute(command, maxOf(timeout, 25))
                val verb = when (action) {
                    "switch" -> "已请求切换到用户 $id"
                    "remove" -> "已请求删除用户 $id"
                    "start" -> "已请求启动用户 $id"
                    else -> "已请求停止用户 $id"
                }
                val result = outcome(verb, res)
                if (result.ok) {
                    ToolResult(true, result.message + "\n\n${afterUsers(shell, timeout)}")
                } else {
                    result
                }
            }
            else -> ToolResult(false, "未知 action：$action。支持 list/current/switch/create/remove/start/stop")
        }
    }

    private suspend fun afterUsers(shell: ShellGateway, timeout: Int): String {
        val list = shell.execute("pm list users", timeout)
        val current = shell.execute("am get-current-user", timeout).stdout.trim()
        return if (shellFailed(list)) "" else "当前用户：$current\n${list.stdout.trim()}"
    }
}

internal data class AndroidUser(val id: Int, val name: String, val flags: String, val running: Boolean)

internal fun parseAndroidUsers(text: String): List<AndroidUser> {
    val regex = Regex("""UserInfo\{(\d+):([^:}]*):([^}]*)\}(\s*running)?""")
    return regex.findAll(text).mapNotNull { m ->
        val id = m.groupValues[1].toIntOrNull() ?: return@mapNotNull null
        AndroidUser(
            id = id,
            name = m.groupValues[2],
            flags = m.groupValues[3],
            running = m.groupValues.getOrNull(4).orEmpty().isNotBlank()
        )
    }.toList()
}

/**
 * Uses LSPosed's own CLI for changes (never modifies its live SQLite DB) and reads module/scope
 * state from a private, disposable copy of the config DB.
 */
class LsposedControlTool : Tool {
    override val name = "lsposed_control"
    override val description =
        "LSPosed 模块与应用作用域控制。action：list（列出模块、开关、作用域），status（框架/CLI 状态），" +
        "open_manager（打开 LSPosed 管理器），enable / disable（module 包名，user_id 默认 0），" +
        "add_scope / remove_scope（module + target 包名，user_id 默认 0）。" +
        "list/status 通过只读快照；官方 lspctl 写命令只接受来自 ADB root shell 的调用，PhonePilot 自己的 Root Shell 通过 su 发起时通常会被拒绝。" +
        "若返回来源校验错误，不要重试：用 open_manager 打开管理器请用户手动设置。只读模式只允许 list/status。"

    override val parameters = obj(
        "action" to str("list/status/open_manager/enable/disable/add_scope/remove_scope"),
        "module" to str("LSPosed 模块的包名（写操作需要）"),
        "target" to str("目标应用包名（add_scope/remove_scope 需要）"),
        "user_id" to int("Android 用户 ID，默认 0")
    )

    override fun assess(input: JsonObject): RiskAssessment {
        val action = Args.str(input, "action")?.trim()?.lowercase()
        return when (action) {
            "list", "status" -> RiskAssessment(RiskLevel.OBSERVE, "只读查询 LSPosed 模块与作用域")
            "open_manager" -> RiskAssessment(RiskLevel.LOW, "打开 LSPosed 管理器界面")
            else -> RiskAssessment(RiskLevel.HIGH, "启用/停用 LSPosed 模块或修改其应用作用域")
        }
    }

    override suspend fun execute(input: JsonObject, ctx: ToolContext): ToolResult {
        val action = Args.str(input, "action")?.trim()?.lowercase()
            ?: return ToolResult(false, "缺少 action")
        val shell = ctx.services.shellGateway
        val controller = ctx.services.lsposedController
        if (action == "open_manager") {
            val res = shell.execute(
                "am broadcast -a android.telephony.action.SECRET_CODE -d android_secret_code://5776733 android",
                ctx.settings.shellTimeoutSeconds
            )
            if (shellFailed(res)) {
                return ToolResult(false, "打开 LSPosed 管理器失败。\n${res.summary()}")
            }
            return ToolResult(true, "已请求打开 LSPosed 管理器。\n${res.summary()}\n可在“模块”里修改开关与作用域；修改后普通应用需强停重开，系统框架/系统界面作用域需重启手机。")
        }
        if (action == "list" || action == "status") {
            val snapshot = controller.snapshot(shell, ctx.settings.shellTimeoutSeconds).getOrElse {
                return ToolResult(false, it.message ?: "读取 LSPosed 状态失败")
            }
            val enabledCount = snapshot.modules.count { it.enabled }
            val cliLabel = when {
                !snapshot.cliAvailable -> "未找到"
                snapshot.cliWritesAvailable -> "可用（本 App 可调用写命令）"
                else -> "可用（仅状态；写命令不可由本 App 调用）"
            }
            val header = "LSPosed 状态：模块 ${snapshot.modules.size} 个（已启用 $enabledCount），" +
                "lspd PID=${snapshot.lspdPid.ifBlank { "未运行" }}，lspctl=$cliLabel"
            if (action == "status") {
                return ToolResult(true, header + "\n" + modulesText(snapshot.modules, withScopes = false))
            }
            return ToolResult(true, header + "\n" + modulesText(snapshot.modules, withScopes = true))
        }
        val snapshot = controller.snapshot(shell, ctx.settings.shellTimeoutSeconds).getOrElse {
            return ToolResult(false, it.message ?: "读取 LSPosed 状态失败")
        }
        if (!snapshot.cliAvailable) {
            return ToolResult(
                false,
                "未找到 ${controller.cliPath()}。写操作需要带 lspctl 的较新 LSPosed（2.2+）并在 LSPosed 管理器设置中启用开发者模式；" +
                    "当前只能用 list/status 查看，或请打开 LSPosed 管理器手动修改。"
            )
        }
        if (shell.backendName() != "Root") {
            return ToolResult(false, "修改 LSPosed 需要 Root（当前 Shell：${shell.backendName() ?: "无"}）。")
        }
        if (!snapshot.cliWritesAvailable) {
            return ToolResult(
                false,
                "无法从本 App 写入 LSPosed：官方 lspctl 的 module/scope 写命令需要 LSPosed 2.2+ 的开发者模式，并且只接受来自 ADB root shell 的调用；" +
                    "PhonePilot 通过 su 发起的 Root Shell 不满足来源校验（即使已开启开发者模式也会被拒绝）。" +
                    "请改用 lsposed_control action=open_manager 打开管理器手动设置；list/status 只读查询仍可使用。"
            )
        }
        val module = Args.str(input, "module")?.trim().orEmpty()
        if (!PACKAGE_NAME.matches(module)) return ToolResult(false, "module 不是合法包名：$module")
        val target = Args.str(input, "target")?.trim().orEmpty()
        if (action in setOf("add_scope", "remove_scope") && !PACKAGE_NAME.matches(target)) {
            return ToolResult(false, "$action 需要合法的 target 包名：$target")
        }
        val userId = Args.int(input, "user_id") ?: 0
        if (userId !in 0..999) return ToolResult(false, "user_id 必须在 0-999 之间")
        val args = when (action) {
            "enable" -> listOf("module", "enable", "--user=$userId", module)
            "disable" -> listOf("module", "disable", "--user=$userId", module)
            "add_scope" -> listOf("scope", "add", "--user=$userId", module, target)
            "remove_scope" -> listOf("scope", "remove", "--user=$userId", module, target)
            else -> return ToolResult(
                false,
                "未知 action：$action。支持 list/status/enable/disable/add_scope/remove_scope"
            )
        }
        val res = controller.runCli(shell, args, ctx.settings.shellTimeoutSeconds)
        if (shellFailed(res)) {
            return ToolResult(false, "LSPosed 操作失败（$action $module）。\n${res.summary()}\n" +
                "若提示开发者模式/权限/用法错误，请打开 LSPosed 管理器检查设置。")
        }
        return ToolResult(
            true,
            "LSPosed 操作完成：$action $module" + (if (target.isNotBlank()) " → $target" else "") +
                "（user_id=$userId）。\n${res.summary()}\n" +
                "作用域/开关变化不会热更新已经运行的进程：请强停并重开目标应用；若作用域是 android 或系统界面，需要重启手机。"
        )
    }

    private fun modulesText(modules: List<com.phonepilot.android.system.LsposedController.Module>, withScopes: Boolean): String {
        if (modules.isEmpty()) return "没有从 LSPosed 配置数据库读到模块。"
        return modules.joinToString("\n") { m ->
            val scopes = if (withScopes) {
                if (m.scopes.isEmpty()) "\n    作用域：（空）"
                else "\n    作用域：" + m.scopes.joinToString(", ") { "${it.appPackage}@user${it.userId}" }
            } else ""
            val states = if (m.userStates.isEmpty()) "未配置状态"
            else m.userStates.joinToString(", ") { "user${it.userId}=${if (it.enabled) "启用" else "停用"}" }
            "[${if (m.enabled) "启用" else "停用"}] ${m.packageName}（$states）$scopes"
        }
    }
}

/**
 * Calls the opt-in command receiver installed by AI控制台's own LSPosed module inside every
 * scoped, running app process. The receiver verifies the sender UID and only accepts settings
 * read/write and app-enabled commands; this is not an arbitrary code-execution bridge.
 */
class LspBridgeTool : Tool {
    override val name = "lsp_bridge"
    override val description =
        "调用 AI控制台 自己 LSPosed 模块（API 102）在已启用作用域且正在运行的目标应用进程中注册的受限命令桥。" +
            "需要 target 包名和 command：ping；get_setting（namespace=system/secure/global，key）；" +
            "set_setting（namespace/key/value；由目标进程自己的权限写入，例如 target=com.android.settings 可写系统设置）；" +
            "set_app_enabled（package，value=on/off；由 Settings 进程权限启用/禁用应用）。" +
            "目标应用必须已在 LSPosed 管理器中加入 AI控制台 模块作用域并正在运行；默认只有 com.android.settings。" +
            "模块更新后要强停并重开目标。读命令为观察；写命令为高风险，只读模式被阻止。"

    override val parameters = obj(
        "target" to str("作用域目标应用的包名，例如 com.android.settings"),
        "command" to str("ping/get_setting/set_setting/set_app_enabled"),
        "namespace" to str("设置命名空间：system/secure/global（get_setting/set_setting）"),
        "key" to str("设置键名（get_setting/set_setting）"),
        "value" to str("设置值，或 set_app_enabled 的 on/off"),
        "package" to str("要启用/禁用的应用包名（set_app_enabled）")
    )

    override fun assess(input: JsonObject): RiskAssessment {
        val command = Args.str(input, "command")?.trim()?.lowercase()
        return if (command == "ping" || command == "get_setting") {
            RiskAssessment(RiskLevel.OBSERVE, "只读查询目标应用的 LSPosed 模块桥")
        } else {
            RiskAssessment(RiskLevel.HIGH, "通过 LSPosed 模块写系统设置或切换应用启用状态")
        }
    }

    override suspend fun execute(input: JsonObject, ctx: ToolContext): ToolResult {
        val target = Args.str(input, "target")?.trim().orEmpty()
        val command = Args.str(input, "command")?.trim()?.lowercase().orEmpty()
        if (!PACKAGE_NAME.matches(target)) return ToolResult(false, "target 不是合法包名：$target")
        if (target == "com.phonepilot.android") {
            return ToolResult(false, "不能以 AI控制台 自身为 target：现代 Xposed 模块不会 Hook 自身，模块桥只在其它作用域进程里注册。")
        }
        val extras = mutableListOf<Pair<String, String>>()
        extras += LspBridgeProtocol.EXTRA_COMMAND to command
        when (command) {
            "ping" -> Unit
            "get_setting", "set_setting" -> {
                val namespace = Args.str(input, "namespace")?.trim()?.lowercase().orEmpty()
                val key = Args.str(input, "key")?.trim().orEmpty()
                if (namespace !in setOf("system", "secure", "global")) {
                    return ToolResult(false, "$command 的 namespace 必须是 system/secure/global")
                }
                if (key.isEmpty()) return ToolResult(false, "$command 需要 key")
                extras += LspBridgeProtocol.EXTRA_NAMESPACE to namespace
                extras += LspBridgeProtocol.EXTRA_KEY to key
                if (command == "set_setting") {
                    val value = Args.str(input, "value") ?: return ToolResult(false, "set_setting 需要 value")
                    extras += LspBridgeProtocol.EXTRA_VALUE to value
                }
            }
            "set_app_enabled" -> {
                if (target != "com.android.settings") {
                    // Settings has CHANGE_COMPONENT_ENABLED_STATE; other scoped apps may not.
                    return ToolResult(false, "set_app_enabled 目前需要 target=com.android.settings（由 Settings 进程的权限执行）。")
                }
                val pkg = Args.str(input, "package")?.trim().orEmpty()
                if (!PACKAGE_NAME.matches(pkg)) return ToolResult(false, "package 不是合法包名：$pkg")
                if (pkg == "com.phonepilot.android") return ToolResult(false, "已拒绝：不能禁用 AI控制台 自身。")
                val critical = setOf(
                    "android", "com.android.systemui", "com.android.phone", "com.android.settings",
                    "com.android.providers.settings", "com.android.permissioncontroller"
                )
                if (pkg in critical) return ToolResult(false, "已拒绝：$pkg 是系统关键组件。")
                if (!AccessPolicy.isAppAllowed(pkg, ctx.settings.appWhitelist, ctx.settings.appBlacklist)) {
                    return ToolResult(false, "已拒绝：应用 $pkg 不在应用白名单内或命中应用黑名单。")
                }
                val state = Args.str(input, "value")?.trim()?.lowercase()
                if (state !in setOf("on", "off", "true", "false", "1", "0", "enable", "disable", "enabled", "disabled")) {
                    return ToolResult(false, "set_app_enabled 的 value 需为 on/off")
                }
                extras += LspBridgeProtocol.EXTRA_PACKAGE to pkg
                extras += LspBridgeProtocol.EXTRA_VALUE to state.orEmpty()
            }
            else -> return ToolResult(false, "未知 command：$command。支持 ping/get_setting/set_setting/set_app_enabled")
        }

        val parts = mutableListOf(
            "am", "broadcast", "--receiver-registered-only",
            "-a", LspBridgeProtocol.ACTION, "-p", target
        )
        for ((name, value) in extras) {
            parts += listOf("--es", name, value)
        }
        val line = parts.joinToString(" ") { q(it) }
        val res = ctx.services.shellGateway.execute(line, maxOf(ctx.settings.shellTimeoutSeconds, 20))
        if (shellFailed(res)) {
            return ToolResult(false, "LSPosed 模块桥调用失败。\n${res.summary()}")
        }
        val response = parseBridgeResponse(res.stdout)
            ?: return ToolResult(
                false,
                "没有收到 $target 的模块桥响应。请确认：$target 已加入 AI控制台 LSPosed 模块的作用域并启用模块；目标进程正在运行（可先打开它）；模块更新后已强停并重开目标。\n${res.summary()}"
            )
        val ok = response.optBoolean("ok", false)
        return if (ok) {
            ToolResult(true, "LSPosed 模块桥 $command 成功（$target）：\n$response")
        } else {
            ToolResult(false, "LSPosed 模块桥 $command 返回失败（$target）：${response.optString("error", response.toString())}")
        }
    }

    private fun parseBridgeResponse(stdout: String): JSONObject? {
        // `am broadcast` prints the receiver's result data in this line:
        // Broadcast completed: result=0, data="<base64>" (quoted version depends on Android build).
        val match = Regex("""(?:^|[,\s])data=("?)([A-Za-z0-9+/=]+)\1""").find(stdout) ?: return null
        val decoded = runCatching {
            String(Base64.decode(match.groupValues[2], Base64.DEFAULT), Charsets.UTF_8)
        }.getOrNull() ?: return null
        return runCatching { JSONObject(decoded) }.getOrNull()
    }
}

/**
 * AI-authored declarative per-app hooks. The tool only sends a rule definition to the scoped
 * target process; the LSPosed module resolves the method with reflection, installs a libxposed
 * hook and persists the rule in that target app's SharedPreferences. There is no dynamic code.
 */
class LspHookTool : Tool {
    override val name = "lsp_hook"
    override val description =
        "给已加入 AI控制台 LSPosed 模块作用域、正在运行的目标应用单独写/管理声明式 Hook。" +
            "action=list_methods（class_name 必填，可用 method_name 过滤，先查清方法签名与返回类型）；" +
            "action=list（查看已保存规则）；" +
            "action=install（rule_id + class_name + method_name + mode；mode=log 只记录、skip 跳过原方法返回默认值、" +
            "return 直接返回 value、after 先调用原方法再用 value 替换返回值、arg 用 value 替换第 arg_index 个参数后调用原方法）；" +
            "action=remove（rule_id）；action=clear。param_types 可填逗号分隔的 Java 类型全名以避免重载歧义，" +
            "具体写 java.lang.CharSequence 等（由 list_methods 给出）。" +
            "Hook 仅在已 scoped 的应用内生效，保存的规则会在该应用每个进程启动时加载；安装/移除后需强停并重开目标应用。" +
            "只能操作作用域目标；读操作 OBSERVE，install/remove/clear 为 HIGH，只读模式被阻止。"

    override val parameters = obj(
        "target" to str("作用域目标应用包名，例如 com.android.settings"),
        "action" to str("list_methods/list/install/remove/clear"),
        "class_name" to str("目标类全名，如 android.app.Activity 或包内的类"),
        "method_name" to str("方法名（list_methods 时可作过滤；install 必填）"),
        "param_types" to str("可选，逗号分隔的 Java 参数类型全名；用于区分重载"),
        "mode" to str("install 模式：log/skip/return/after/arg"),
        "value" to str("return/after/arg 的常量值（字符串；数字/布尔按参数或返回类型转换）"),
        "arg_index" to int("arg 模式要替换的参数下标（从 0 开始）"),
        "rule_id" to str("install/remove 的规则 id（1-64 位字母数字._-）")
    )

    override fun assess(input: JsonObject): RiskAssessment {
        val action = Args.str(input, "action")?.trim()?.lowercase()
        return if (action == "list" || action == "list_methods") {
            RiskAssessment(RiskLevel.OBSERVE, "只读查询目标应用的方法或已保存 Hook 规则")
        } else {
            RiskAssessment(RiskLevel.HIGH, "为目标应用安装/移除 Hook（会修改该应用行为）")
        }
    }

    override suspend fun execute(input: JsonObject, ctx: ToolContext): ToolResult {
        val target = Args.str(input, "target")?.trim().orEmpty()
        val action = Args.str(input, "action")?.trim()?.lowercase().orEmpty()
        if (!PACKAGE_NAME.matches(target)) return ToolResult(false, "target 不是合法包名：$target")
        if (target == "com.phonepilot.android") {
            return ToolResult(false, "不能以 AI控制台 自身为 target：它不会被自己的模块 Hook。")
        }
        val extras = mutableListOf<Pair<String, String>>()
        when (action) {
            "list" -> extras += LspBridgeProtocol.EXTRA_COMMAND to "hook_list"
            "list_methods" -> {
                val className = Args.str(input, "class_name")?.trim().orEmpty()
                if (className.isEmpty()) return ToolResult(false, "list_methods 需要 class_name")
                extras += LspBridgeProtocol.EXTRA_COMMAND to "hook_list_methods"
                extras += LspBridgeProtocol.EXTRA_CLASS_NAME to className
                Args.str(input, "method_name")?.trim()?.takeIf { it.isNotEmpty() }?.let {
                    extras += LspBridgeProtocol.EXTRA_METHOD_NAME to it
                }
            }
            "install" -> {
                val ruleId = Args.str(input, "rule_id")?.trim().orEmpty()
                val className = Args.str(input, "class_name")?.trim().orEmpty()
                val methodName = Args.str(input, "method_name")?.trim().orEmpty()
                val mode = Args.str(input, "mode")?.trim()?.lowercase().orEmpty()
                if (!Regex("[A-Za-z0-9_.-]{1,64}").matches(ruleId)) {
                    return ToolResult(false, "install 需要合法 rule_id（1-64 位字母数字._-）")
                }
                if (className.isEmpty() || methodName.isEmpty()) {
                    return ToolResult(false, "install 需要 class_name 和 method_name")
                }
                if (mode !in setOf("log", "skip", "return", "after", "arg")) {
                    return ToolResult(false, "mode 必须是 log/skip/return/after/arg")
                }
                val value = Args.str(input, "value")
                if (mode in setOf("return", "after", "arg") && value == null) {
                    return ToolResult(false, "$mode 需要 value")
                }
                val argIndex = Args.int(input, "arg_index")
                if (mode == "arg" && (argIndex == null || argIndex < 0)) {
                    return ToolResult(false, "arg 需要非负 arg_index")
                }
                val paramTypes = Args.str(input, "param_types").orEmpty()
                    .split(",").map { it.trim() }.filter { it.isNotEmpty() }
                val rule = JSONObject()
                    .put("id", ruleId)
                    .put("className", className)
                    .put("methodName", methodName)
                    .put("paramTypes", JSONArray(paramTypes))
                    .put("mode", mode)
                if (value != null) rule.put("value", value)
                if (argIndex != null) rule.put("argIndex", argIndex)
                extras += LspBridgeProtocol.EXTRA_COMMAND to "hook_install"
                extras += LspBridgeProtocol.EXTRA_RULE to rule.toString()
            }
            "remove" -> {
                val ruleId = Args.str(input, "rule_id")?.trim().orEmpty()
                if (ruleId.isEmpty()) return ToolResult(false, "remove 需要 rule_id")
                extras += LspBridgeProtocol.EXTRA_COMMAND to "hook_remove"
                extras += LspBridgeProtocol.EXTRA_RULE_ID to ruleId
            }
            "clear" -> extras += LspBridgeProtocol.EXTRA_COMMAND to "hook_clear"
            else -> return ToolResult(false, "未知 action：$action。支持 list_methods/list/install/remove/clear")
        }

        val parts = mutableListOf(
            "am", "broadcast", "--receiver-registered-only",
            "-a", LspBridgeProtocol.ACTION, "-p", target
        )
        for ((name, value) in extras) parts += listOf("--es", name, value)
        val line = parts.joinToString(" ") { q(it) }
        val res = ctx.services.shellGateway.execute(line, maxOf(ctx.settings.shellTimeoutSeconds, 25))
        if (shellFailed(res)) return ToolResult(false, "LSPosed Hook 调用失败。\n${res.summary()}")
        val response = parseHookResponse(res.stdout)
            ?: return ToolResult(
                false,
                "没有收到 $target 的 Hook 响应。请确认 $target 已加入 AI控制台 LSPosed 模块作用域、模块已启用且主进程正在运行；" +
                    "模块升级后要强停并重开目标。\n${res.summary()}"
            )
        if (!response.optBoolean("ok", false)) {
            return ToolResult(false, "LSPosed Hook $action 失败（$target）：${response.optString("error", response.toString())}")
        }
        val suffix = if (action == "install" || action == "remove" || action == "clear") {
            "\n规则已持久化到目标应用；主进程即时生效，其它进程及下次启动在强停重开 $target 后生效。"
        } else ""
        return ToolResult(true, "LSPosed Hook $action 成功（$target）：\n$response$suffix")
    }

    private fun parseHookResponse(stdout: String): JSONObject? {
        val match = Regex("""(?:^|[,\s])data=("?)([A-Za-z0-9+/=]+)\1""").find(stdout) ?: return null
        val decoded = runCatching {
            String(Base64.decode(match.groupValues[2], Base64.DEFAULT), Charsets.UTF_8)
        }.getOrNull() ?: return null
        return runCatching { JSONObject(decoded) }.getOrNull()
    }
}
