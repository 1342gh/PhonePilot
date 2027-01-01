package com.phonepilot.android.selftest

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.arthenica.ffmpegkit.FFmpegKitConfig
import com.phonepilot.android.PhonePilotApp
import com.phonepilot.android.files.FilePathPolicy
import com.phonepilot.android.tools.ToolContext
import com.phonepilot.android.tools.KERNEL_COMPRESS_FORMATS
import com.phonepilot.android.tools.describeImage
import com.phonepilot.android.tools.ext4AutoSizeMb
import com.phonepilot.android.tools.extractKernelConfig
import com.phonepilot.android.util.RuntimeLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.GZIPOutputStream

/**
 * Deterministic ADB test interface for update checks. It is exported only with the DUMP
 * permission, which adb shell holds but ordinary apps do not.
 *
 *   adb shell am broadcast -n com.phonepilot.android/.selftest.AdbTestReceiver \
 *       -a com.phonepilot.android.action.SELF_TEST --es suite all
 *   adb shell am broadcast ... --es suite image --es input /sdcard/Download/boot.img
 *
 * The report is written to files/selftest/latest.txt, the app's external files dir, and (with
 * Root/Shizuku) /sdcard/Download/PhonePilot-selftest.txt. The broadcast result data carries a
 * short PASS/FAIL summary. No LLM/API key is involved.
 */
class AdbTestReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_SELF_TEST) return
        val pending = goAsync()
        val app = context.applicationContext as? PhonePilotApp
        val suite = intent.getStringExtra("suite")?.trim()?.lowercase(Locale.US).takeUnless { it.isNullOrBlank() } ?: "all"
        val input = intent.getStringExtra("input")?.trim()?.takeIf { it.isNotEmpty() }
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            val checks = mutableListOf<Triple<String, Boolean, String>>()
            fun check(name: String, ok: Boolean, detail: String) {
                checks += Triple(name, ok, detail.replace('\n', ' ').take(600))
            }
            try {
                if (app == null) {
                    check("app", false, "application is not PhonePilotApp")
                } else {
                    check("suite", suite == "all" || suite in SUITES, "suite=$suite (core/linux/image/ffmpeg/all)")
                    if ("core" in requested(suite)) runCore(app, context, ::check)
                    if ("linux" in requested(suite)) runLinux(app, ::check)
                    if ("image" in requested(suite)) runImage(app, input, ::check)
                    if ("ffmpeg" in requested(suite)) runFfmpeg(::check)
                }
            } catch (e: Throwable) {
                check("selftest", false, "${e.javaClass.simpleName}: ${e.message ?: "unknown error"}")
            }
            val passed = checks.count { it.second }
            val failed = checks.size - passed
            val report = buildReport(context, checks)
            val reportPaths = writeReport(app, context, report)
            RuntimeLog.info("SelfTest", "ADB selftest: $passed/${checks.size} PASS · $failed FAIL · report=${reportPaths.firstOrNull().orEmpty()}")
            val short = "PhonePilot selftest: $passed/${checks.size} PASS, $failed FAIL · report=${reportPaths.joinToString(" | ")}"
            pending.setResultCode(if (failed == 0) 0 else 1)
            pending.setResultData(short.take(1000))
            pending.finish()
        }
    }

    private fun requested(suite: String): Set<String> =
        if (suite == "all") SUITES.filter { it != "all" }.toSet() else setOf(suite)

    private suspend fun runCore(app: PhonePilotApp, context: Context, check: (String, Boolean, String) -> Unit) {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        @Suppress("DEPRECATION")
        val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
        check("app.version", !info.versionName.isNullOrBlank(), "${info.versionName} (versionCode $code) · ${Build.MODEL} · ${Build.VERSION.RELEASE}")
        val names = app.container.registry().all().map { it.name }.toSet()
        val missing = CORE_TOOLS.filterNot { it in names }
        check("core.tools", missing.isEmpty(), "tools=${names.size}, missing=$missing")
        check("core.abi", Build.SUPPORTED_ABIS.contains("arm64-v8a"), "ABIs=${Build.SUPPORTED_ABIS.joinToString(",")}")
        val local = app.container.fileManager.localAccess
        val localDir = File(app.cacheDir, "selftest-local-${System.currentTimeMillis()}")
        val localFile = File(localDir, "a.txt").absolutePath
        val localCopied = File(localDir, "sub/b.txt").absolutePath
        val localMoved = File(localDir, "sub/c.txt").absolutePath
        val write = local.write(localFile, "hello-local-no-root".toByteArray(), append = false, createParents = true)
        val read = local.read(localFile, 0, 128, "text")
        val mkdir = local.mkdir(File(localDir, "sub").absolutePath)
        val copy = local.copy(localFile, localCopied, recursive = false, overwrite = false, createParents = true)
        val move = local.move(localCopied, localMoved, overwrite = false, createParents = true)
        val list = local.list(File(localDir, "sub").absolutePath)
        val stat = local.stat(localMoved)
        val delete = local.delete(localDir.absolutePath, recursive = true)
        val ok = local.canAccess(localFile) && write.ok && read.ok && read.message.contains("hello-local-no-root") &&
            mkdir.ok && copy.ok && move.ok && list.ok && list.message.contains("c.txt") && stat.ok &&
            stat.message.contains("普通文件") && delete.ok && !localDir.exists()
        check("core.local-file", ok, "write=${write.ok} read=${read.ok} mkdir=${mkdir.ok} copy=${copy.ok} move=${move.ok} list=${list.ok} stat=${stat.ok} delete=${delete.ok}")
        runCatching { localDir.deleteRecursively() }
    }

    private suspend fun runLinux(app: PhonePilotApp, check: (String, Boolean, String) -> Unit) {
        val gateway = app.container.shellGateway
        if (!gateway.available()) {
            check("linux.shell", false, "no Root/Shizuku shell")
            return
        }
        val result = gateway.execute(
            "command -v wget; command -v xz; command -v hexdump; command -v less; command -v busybox; command -v grep; busybox --list | wc -l",
            30
        )
        val output = result.stdout.trim()
        val lines = output.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val count = lines.lastOrNull()?.toIntOrNull() ?: 0
        val wget = lines.any { it.endsWith("/wget") }
        val xz = lines.any { it.endsWith("/xz") }
        val busybox = lines.any { it.endsWith("/busybox") }
        check("linux.shell", result.exitCode == 0 && !result.timedOut, "backend=${result.backend}, exit=${result.exitCode}")
        check("linux.busybox", busybox && count >= 100, "applets=$count, output=${lines.take(6).joinToString(" | ")}")
        check("linux.fill-gaps", wget && xz, "wget=${lines.firstOrNull { it.endsWith("/wget") }}, xz=${lines.firstOrNull { it.endsWith("/xz") }}")
    }

    private suspend fun runImage(
        app: PhonePilotApp, input: String?, check: (String, Boolean, String) -> Unit
    ) {
        val boot = ByteArray(48)
        "ANDROID!".toByteArray().copyInto(boot)
        putLe32(boot, 36, 4096)
        putLe32(boot, 40, 4)
        putLe32(boot, 8, 1234)
        val bootInfo = describeImage(boot)
        check(
            "image.describe",
            bootInfo.id == "boot" && bootInfo.detail.contains("page_size=4096") && bootInfo.detail.contains("kernel_size=1234"),
            "${bootInfo.id}: ${bootInfo.detail.take(200)}"
        )
        val sparse = ByteArray(32)
        putLe32(sparse, 0, 0xed26ff3a)
        putLe32(sparse, 12, 4096)
        putLe32(sparse, 16, 3)
        val sp = describeImage(sparse)
        check("image.sparse", sp.id == "sparse" && sp.detail.contains("raw_size=12288"), "${sp.id}: ${sp.detail.take(160)}")
        val payload = ByteArray(24)
        "CrAU".toByteArray().copyInto(payload)
        putBe64(payload, 4, 2)
        putBe64(payload, 12, 4096)
        val pay = describeImage(payload)
        check("image.payload", pay.id == "payload" && pay.detail.contains("manifest_size=4096"), "${pay.id}: ${pay.detail.take(160)}")
        val assets = runCatching { app.assets.list("toolbox")?.toSet().orEmpty() }.getOrDefault(emptySet())
        val needed = setOf("magiskboot", "simg2img", "img2simg", "lpunpack", "payload-dumper-go", "mke2fs", "7zzs")
        check("image.assets", needed.all { it in assets }, "assets=${assets.sorted().joinToString(",")}")
        check("image.kernel-formats", "gzip" in KERNEL_COMPRESS_FORMATS && "lz4_legacy" in KERNEL_COMPRESS_FORMATS, KERNEL_COMPRESS_FORMATS.joinToString(","))
        check("image.ext4-size", ext4AutoSizeMb(0) == 16L && ext4AutoSizeMb(1024) >= 17L, "zero=${ext4AutoSizeMb(0)}MB, 1MB=${ext4AutoSizeMb(1024)}MB")
        val gz = ByteArrayOutputStream()
        GZIPOutputStream(gz).use { it.write("# test config\nCONFIG_KERNEL_CONFIG=y\n".toByteArray()) }
        val embedded = "IKCFG_ST".toByteArray() + gz.toByteArray() + "IKCFG_ED".toByteArray()
        val config = extractKernelConfig(embedded)
        check("image.kernel-config", config?.text?.contains("CONFIG_KERNEL_CONFIG=y") == true, "embedded gzip IKCFG extraction")
        if (!input.isNullOrBlank()) {
            val tool = app.container.registry().get("android_image")
            if (tool == null) {
                check("image.probe", false, "android_image tool not registered")
            } else {
                val settings = app.container.settingsRepository.current()
                val ctx = ToolContext(app.container.services, settings, app.container.runtime)
                val result = tool.execute(buildJsonObject {
                    put("action", "probe")
                    put("input", input)
                }, ctx)
                check("image.probe $input", result.ok, result.message.replace('\n', ' ').take(400))
            }
        }
    }

    private fun runFfmpeg(check: (String, Boolean, String) -> Unit) {
        val version = try {
            FFmpegKitConfig.getFFmpegVersion()
        } catch (e: Throwable) {
            null
        }
        check("ffmpeg.version", !version.isNullOrBlank(), "FFmpeg $version")
    }

    private fun buildReport(
        context: Context,
        checks: List<Triple<String, Boolean, String>>
    ): String = buildString {
        append("AI控制台 ADB SELFTEST\n")
        append("time=").append(SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(Date())).append('\n')
        append("package=").append(context.packageName).append('\n')
        val pass = checks.count { it.second }
        append("result=").append(pass).append('/').append(checks.size).append(" PASS, ")
            .append(checks.size - pass).append(" FAIL\n\n")
        for ((name, ok, detail) in checks) {
            append(if (ok) "[PASS] " else "[FAIL] ").append(name).append(" — ").append(detail).append('\n')
        }
    }

    private suspend fun writeReport(
        app: PhonePilotApp?, context: Context, report: String
    ): List<String> {
        val paths = mutableListOf<String>()
        runCatching {
            val dir = File(context.filesDir, "selftest").apply { mkdirs() }
            val f = File(dir, "latest.txt")
            f.writeText(report, Charsets.UTF_8)
            paths += f.absolutePath
        }
        runCatching {
            val dir = context.getExternalFilesDir(null) ?: return@runCatching
            val f = File(dir, "PhonePilot-selftest.txt")
            f.writeText(report, Charsets.UTF_8)
            paths += f.absolutePath
        }
        if (app != null) {
            runCatching {
                val src = paths.firstOrNull() ?: return@runCatching
                val qs = FilePathPolicy.shellQuote(src)
                val dest = "/sdcard/Download/PhonePilot-selftest.txt"
                val qd = FilePathPolicy.shellQuote(dest)
                val r = app.container.shellGateway.execute("cp -f $qs $qd; chmod 644 $qd", 30)
                if (r.exitCode == 0) paths += dest
            }
        }
        return paths
    }

    private fun putLe32(b: ByteArray, off: Int, v: Long) {
        for (i in 0..3) b[off + i] = ((v ushr (i * 8)) and 0xff).toByte()
    }

    private fun putBe64(b: ByteArray, off: Int, v: Long) {
        for (i in 0..7) b[off + i] = ((v ushr ((7 - i) * 8)) and 0xff).toByte()
    }

    companion object {
        const val ACTION_SELF_TEST = "com.phonepilot.android.action.SELF_TEST"
        private val SUITES = listOf("core", "linux", "image", "ffmpeg")
    private val CORE_TOOLS = listOf(
        "shell_exec", "ffmpeg", "android_image", "file_read", "file_inspect", "file_archive",
        "get_device_status", "ui_tap"
    )
    }
}
