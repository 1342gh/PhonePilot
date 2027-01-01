package com.phonepilot.android.shell

import android.content.Context
import com.phonepilot.android.files.FilePathPolicy
import com.phonepilot.android.util.RuntimeLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Provides the BusyBox applets that old Android toybox builds lack (wget, xz, hexdump, diff,
 * bzip2, less, ...). The busybox binary is an APK asset; it is unpacked into the app's private
 * files dir and the applet symlinks are created by BusyBox itself through the already-authorized
 * Root shell. ShellGateway appends this dir to PATH only when Root is the active backend.
 *
 * This is a command fallback, not a claim of GNU/Python parity: Python, Perl, zstd/lz4 CLI and
 * ffmpeg CLI are still intentionally absent (ffmpeg has its own in-process tool).
 */
class LinuxToolbox(private val context: Context) {
    private val binDir = File(context.filesDir, "linux-bin")
    private val mutex = Mutex()

    @Volatile
    private var ready = false

    suspend fun ensurePath(): String? = withContext(Dispatchers.IO) {
        if (ready) return@withContext binDir.absolutePath
        mutex.withLock {
            if (ready) return@withLock binDir.absolutePath
            val busybox = File(binDir, "busybox")
            try {
                if (!binDir.exists() && !binDir.mkdirs()) {
                    RuntimeLog.warn("Toolbox", "无法创建命令目录：${binDir.absolutePath}")
                    return@withLock null
                }
                // Copy on every new app process (once: 'ready' short-circuits). 1.7 MB is cheap and
                // this also upgrades the binary when a new APK ships a newer BusyBox.
                context.assets.open("toolbox/busybox").use { input ->
                    busybox.outputStream().use { output -> input.copyTo(output) }
                }
                busybox.setExecutable(true, false)
                busybox.setReadable(true, false)
                val qb = FilePathPolicy.shellQuote(busybox.absolutePath)
                val qd = FilePathPolicy.shellQuote(binDir.absolutePath)
                val command = "chmod 755 $qb; $qb --install -s $qd"
                val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
                val opened = process.inputStream.bufferedReader().use { it.readText() }
                val finished = process.waitFor(30, TimeUnit.SECONDS)
                if (!finished) {
                    process.destroyForcibly()
                    RuntimeLog.warn("Toolbox", "BusyBox 安装超时")
                    return@withLock null
                }
                val applets = binDir.list()?.size ?: 0
                if (process.exitValue() == 0 && applets > 50 && File(binDir, "busybox").isFile) {
                    ready = true
                    RuntimeLog.info("Toolbox", "BusyBox 命令已启用：$applets 个条目 · ${binDir.absolutePath}")
                    binDir.absolutePath
                } else {
                    RuntimeLog.warn(
                        "Toolbox",
                        "BusyBox 安装失败（exit=${process.exitValue()}, entries=$applets）：${opened.take(500)}"
                    )
                    null
                }
            } catch (e: Exception) {
                RuntimeLog.warn("Toolbox", "BusyBox 准备失败：${e.javaClass.simpleName}: ${e.message}")
                null
            }
        }
    }
}
