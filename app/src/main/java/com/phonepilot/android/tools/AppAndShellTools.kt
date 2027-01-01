package com.phonepilot.android.tools

import com.phonepilot.android.policy.AccessPolicy
import com.phonepilot.android.tools.Schemas.bool
import com.phonepilot.android.tools.Schemas.obj
import com.phonepilot.android.tools.Schemas.str
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class ListAppsTool : Tool {
    override val name = "list_apps"
    override val description = "列出设备上可启动的应用（包名和名称）。"
    override val parameters = obj()

    override fun assess(input: JsonObject) = RiskAssessment(RiskLevel.OBSERVE, "只读列出应用")

    override suspend fun execute(input: JsonObject, ctx: ToolContext): ToolResult {
        val all = ctx.services.appController.launchableApps()
        val apps = all.filter {
            AccessPolicy.isAppAllowed(it.packageName, ctx.settings.appWhitelist, ctx.settings.appBlacklist)
        }
        val text = apps.take(200).joinToString("\n") { "${it.label}\t${it.packageName}" }
        val restricted = ctx.settings.appWhitelist.isNotEmpty() || ctx.settings.appBlacklist.isNotEmpty()
        val note = if (restricted) "\n（已按应用黑白名单过滤）" else ""
        return ToolResult(
            true,
            if (apps.isEmpty()) {
                if (restricted) "没有符合应用黑白名单的可启动应用$note" else "没有找到可启动应用"
            } else {
                "共 ${apps.size} 个应用：\n$text$note"
            }
        )
    }
}

class LaunchAppTool : Tool {
    override val name = "launch_app"
    override val description = "启动指定包名的应用。"
    override val parameters = obj("package" to str("应用包名"))

    override fun assess(input: JsonObject) = RiskAssessment(RiskLevel.LOW, "启动应用")

    override suspend fun execute(input: JsonObject, ctx: ToolContext): ToolResult {
        val pkg = Args.str(input, "package") ?: return ToolResult(false, "缺少 package")
        if (!AccessPolicy.isAppAllowed(pkg, ctx.settings.appWhitelist, ctx.settings.appBlacklist)) {
            return ToolResult(false, "已拒绝：应用 $pkg 不在应用白名单内或命中应用黑名单。")
        }
        val ok = ctx.services.appController.launch(pkg)
        return ToolResult(ok, if (ok) "已启动 $pkg" else "启动失败：未找到该应用")
    }
}

class OpenSettingsTool : Tool {
    override val name = "open_settings"
    override val description = "打开系统设置（或指定子页面）。"
    override val parameters = obj("section" to str("可选：wifi/bluetooth/display/apps/accessibility/developer/battery/location/notifications/security/sound/date"))

    override fun assess(input: JsonObject) = RiskAssessment(RiskLevel.LOW, "打开设置页")

    override suspend fun execute(input: JsonObject, ctx: ToolContext): ToolResult {
        val section = Args.str(input, "section")
        val policyActive = ctx.settings.appWhitelist.isNotEmpty() || ctx.settings.appBlacklist.isNotEmpty()
        val target = ctx.services.appController.resolveSettingsPackage(section)
        if (target == null && policyActive) {
            return ToolResult(false, "已拒绝：无法确认设置页将打开哪个应用，而应用黑白名单已启用。")
        }
        if (target != null && !AccessPolicy.isAppAllowed(target, ctx.settings.appWhitelist, ctx.settings.appBlacklist)) {
            return ToolResult(false, "已拒绝：$target 不在应用白名单内或命中应用黑名单。")
        }
        val ok = ctx.services.appController.openSettings(section)
        return ToolResult(ok, if (ok) "已打开设置" else "打开设置失败")
    }
}

class OpenUriTool : Tool {
    override val name = "open_uri"
    override val description = "打开一个 URI（http/https/tel 等），可能触发外部应用或电话，属于高风险外部操作。"
    override val parameters = obj("uri" to str("完整 URI"))

    override fun assess(input: JsonObject) = RiskAssessment(RiskLevel.HIGH, "打开 URI 可能产生外部影响")

    override suspend fun execute(input: JsonObject, ctx: ToolContext): ToolResult {
        val uri = Args.str(input, "uri") ?: return ToolResult(false, "缺少 uri")
        val policyActive = ctx.settings.appWhitelist.isNotEmpty() || ctx.settings.appBlacklist.isNotEmpty()
        val target = ctx.services.appController.resolveUriPackage(uri)
        if (target == null && policyActive) {
            return ToolResult(false, "已拒绝：无法确认 URI 将打开哪个应用，而应用黑白名单已启用。")
        }
        if (target != null && !AccessPolicy.isAppAllowed(target, ctx.settings.appWhitelist, ctx.settings.appBlacklist)) {
            return ToolResult(false, "已拒绝：$target 不在应用白名单内或命中应用黑名单。")
        }
        val ok = ctx.services.appController.openUri(uri)
        return ToolResult(ok, if (ok) "已打开 $uri" else "打开 URI 失败")
    }
}

object ShellAllowlist {
    /** Exact, single-command allowlist for READ_ONLY shell_exec. */
    val readOnlyCommands: List<String> = listOf(
        "pm list packages",
        "pm list packages -3",
        "getprop ro.build.version.release",
        "getprop ro.build.version.sdk",
        "getprop ro.product.model",
        "getprop ro.product.manufacturer",
        "date",
        "uptime",
        "df -h",
        "id",
        "uname -a",
        "wm size",
        "wm density"
    )

    private val getpropName = Regex("[A-Za-z0-9_][A-Za-z0-9_.-]{0,99}")

    fun isReadOnly(command: String): Boolean {
        val trimmed = command.trim()
        if (trimmed in readOnlyCommands) return true
        // Reading any single Android property is read-only. Require one plain property name
        // (no pipes, semicolons, redirects or extra arguments) so chained commands stay blocked.
        if (trimmed.startsWith("getprop ")) {
            return getpropName.matches(trimmed.removePrefix("getprop ").trim())
        }
        // Root-enabled read-only commands. We never allow a shell pipeline/redirect/chaining
        // here: the command must be one simple argv, so read-only is provable from the binary
        // and its arguments rather than from the model's description of the command.
        val argv = simpleTokens(trimmed) ?: return false
        val exe = argv.firstOrNull() ?: return false
        val args = argv.drop(1)
        return when {
            exe in READ_ONLY_FILE_COMMANDS -> true
            exe == "dumpsys" -> args.isEmpty() || (args.size == 1 && args[0] in READ_ONLY_DUMPSYS_SERVICES)
            exe == "find" -> args.none { arg ->
                arg == "-delete" || arg.startsWith("-exec") || arg.startsWith("-ok") ||
                    arg.startsWith("-fprint") || arg == "-fls"
            }
            exe == "logcat" -> isReadOnlyLogcat(args)
            exe == "pm" -> when (args.firstOrNull()) {
                "list" -> true
                "path" -> args.size >= 2
                "dump" -> args.size >= 2
                "get-install-location", "get-max-users", "get-app-links" -> args.size >= 1
                else -> false
            }
            exe == "settings" -> when (args.firstOrNull()) {
                "get" -> args.size >= 3
                "list" -> args.size == 2
                else -> false
            }
            exe == "wm" -> args.size == 1 && args[0] in setOf("size", "density")
            exe == "mount" -> args.isEmpty() || args == listOf("-l")
            exe == "service" -> args.firstOrNull() == "list"
            else -> false
        }
    }

    private val READ_ONLY_FILE_COMMANDS = setOf(
        "ls", "stat", "cat", "head", "tail", "wc", "grep", "du", "file", "readlink",
        "realpath", "od", "hexdump", "strings", "ps", "free", "lsblk", "blkid",
        "getenforce"
    )

    /** Only the plain, no-subcommand dump of these services is exposed in READ_ONLY. */
    private val READ_ONLY_DUMPSYS_SERVICES = setOf(
        "battery", "batterystats", "meminfo", "cpuinfo", "display", "window", "activity",
        "package", "power", "connectivity", "telephony.registry", "input", "audio",
        "notification", "alarm", "usagestats", "wifi", "bluetooth_manager", "sensorservice",
        "mount", "diskstats", "procstats", "netstats", "thermalservice", "netpolicy",
        "clipboard", "permission", "vibrator", "accessibility", "jobscheduler",
        "trust", "security", "lock_settings"
    )

    private val LOGCAT_READ_FLAGS = setOf(
        "-d", "--dump", "-s", "--silent", "-S", "--statistics", "-g", "--get-size",
        "-L", "--last", "--print"
    )
    private val LOGCAT_VALUE_FLAGS = setOf(
        "-t", "--tail", "-b", "--buffer", "-v", "--format", "-e", "--regex", "--pid", "--uid"
    )

    /**
     * logcat has several write options (--clear, --file, --buffer-size, --rotate-kbytes,
     * --rotate-count, --prune, ...). Keep READ_ONLY to the dump path with read-only filters,
     * rather than blacklisting a handful of flags and missing another.
     */
    private fun isReadOnlyLogcat(args: List<String>): Boolean {
        if (args.isEmpty()) return false
        var dump = false
        var i = 0
        while (i < args.size) {
            val arg = args[i]
            when {
                arg in LOGCAT_READ_FLAGS -> {
                    if (arg == "-d" || arg == "--dump") dump = true
                    i++
                }
                arg in LOGCAT_VALUE_FLAGS -> {
                    i++
                    if (i >= args.size) return false
                    i++
                }
                arg.startsWith("--pid=") || arg.startsWith("--uid=") || arg.startsWith("--regex=") -> i++
                arg.startsWith("-") -> return false
                else -> i++ // A tag:priority filter expression.
            }
        }
        return dump
    }

    /**
     * A deliberately small argv tokenizer for the read-only shell path. It returns null on
     * unquoted separators, pipes, redirects, command substitution, malformed quotes or control
     * line breaks. Quoted semicolons are data, not separators, matching POSIX shell rules.
     */
    private fun simpleTokens(raw: String): List<String>? {
        val out = ArrayList<String>()
        val token = StringBuilder()
        var quote: Char? = null
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            if (c == '\n' || c == '\r' || c == '\u0000') return null
            if (c == '\\') {
                if (quote == '\'') {
                    token.append(c)
                    i++
                    continue
                }
                if (i + 1 >= raw.length) return null
                val next = raw[i + 1]
                if (next == '\n' || next == '\r' || next == '\u0000') return null
                token.append(next)
                i += 2
                continue
            }
            if (quote != null) {
                if (c == quote) {
                    quote = null
                } else {
                    if (quote == '"' && (c == '$' || c == '`')) return null
                    token.append(c)
                }
                i++
                continue
            }
            when {
                c == '\'' || c == '"' -> quote = c
                c.isWhitespace() -> if (token.isNotEmpty()) {
                    out += token.toString()
                    token.clear()
                }
                c == ';' || c == '&' || c == '|' || c == '<' || c == '>' ||
                    c == '(' || c == ')' || c == '$' || c == '`' ||
                    c == '{' || c == '}' -> return null
                else -> token.append(c)
            }
            i++
        }
        if (quote != null) return null
        if (token.isNotEmpty()) out += token.toString()
        return out
    }

    /** Human-readable list used in prompts and block messages. */
    fun describeReadOnly(): String =
        readOnlyCommands.joinToString("；") +
            "；getprop <单个属性名>（属性名仅字母、数字、点、下划线、连字符）" +
            "；只读 Root 文件命令：ls、stat、cat、head、tail、wc、grep、du、file、readlink、realpath、" +
            "od、hexdump、strings、find（不允许 -delete/-exec）、ps、dumpsys（仅无参数或单个只读服务名）、free、lsblk、blkid、" +
            "getenforce、mount（仅无参数或 -l）、logcat -d（仅 dump + 只读过滤选项）、pm list/path/dump、" +
            "settings get/list、wm size/density、service list" +
            "；以上只接受单条命令，不能带管道、分号、&&、重定向、命令替换"
}

class ShellExecTool : Tool {
    override val name = "shell_exec"
    override val description = "自动选择可用的 Shizuku 或 Root 执行一条 Shell 命令；只读权限允许白名单只读命令（有 Root 时用 Root 读取，但禁止写入），完全权限允许任意命令。"
    override val parameters = obj("command" to str("完整命令"))

    override fun assess(input: JsonObject): RiskAssessment {
        val command = Args.str(input, "command").orEmpty()
        return if (ShellAllowlist.isReadOnly(command)) {
            RiskAssessment(RiskLevel.OBSERVE, "只读白名单命令")
        } else {
            RiskAssessment(RiskLevel.HIGH, "不在只读白名单的 Shell 命令")
        }
    }

    override suspend fun execute(input: JsonObject, ctx: ToolContext): ToolResult {
        val command = Args.str(input, "command") ?: return ToolResult(false, "缺少 command")
        val result = ctx.services.shellGateway.execute(command, ctx.settings.shellTimeoutSeconds)
        val ok = result.exitCode == 0 && !result.timedOut
        return ToolResult(ok, result.summary())
    }
}

class FinishTool : Tool {
    override val name = "finish"
    override val description = "结束任务并报告结果。"
    override val parameters = obj(
        "success" to bool("是否成功完成"),
        "summary" to str("给用户的结果说明")
    )

    override fun assess(input: JsonObject) = RiskAssessment(RiskLevel.OBSERVE, "结束任务")

    override suspend fun execute(input: JsonObject, ctx: ToolContext): ToolResult {
        val success = Args.bool(input, "success") ?: true
        val summary = Args.str(input, "summary") ?: "任务结束"
        return ToolResult(success, summary)
    }
}

class RequestTakeoverTool : Tool {
    override val name = "request_takeover"
    override val description = "暂停自动化并请用户本人接管（例如需要输入密码、完成支付或处理安全弹窗）。"
    override val parameters = obj("reason" to str("接管原因"))

    override fun assess(input: JsonObject) = RiskAssessment(RiskLevel.OBSERVE, "请求用户接管")

    override suspend fun execute(input: JsonObject, ctx: ToolContext): ToolResult {
        val reason = Args.str(input, "reason") ?: "需要用户操作"
        return ToolResult(true, "已请求用户接管：$reason")
    }
}
