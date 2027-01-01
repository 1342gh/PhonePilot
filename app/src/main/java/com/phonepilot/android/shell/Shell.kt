package com.phonepilot.android.shell

import android.os.ParcelFileDescriptor
import com.phonepilot.android.files.FilePathPolicy
import com.phonepilot.android.util.RuntimeLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import moe.shizuku.server.IRemoteProcess
import java.io.File
import java.util.concurrent.TimeUnit

const val MAX_SHELL_OUTPUT = 8 * 1024 * 1024

data class ShellResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
    val timedOut: Boolean,
    val backend: String
) {
    fun summary(): String = buildString {
        append("后端=").append(backend)
        if (timedOut) append("（超时）")
        append("，退出码=").append(exitCode)
        if (stdout.isNotBlank()) append("\nstdout:\n").append(stdout.take(6000))
        if (stderr.isNotBlank()) append("\nstderr:\n").append(stderr.take(2000))
    }
}

interface ShellBackend {
    val name: String
    fun available(): Boolean
    suspend fun execute(command: String, timeoutSeconds: Int): ShellResult
}

/**
 * Picks the available Shell implementation automatically: the app's own granted Root first, then
 * Shizuku. There is no separate backend selector; the permission mode decides what may run.
 */
class ShellGateway(
    private val shizuku: ShizukuShellBackend,
    private val root: RootShellBackend,
    private val linuxToolbox: LinuxToolbox? = null
) {
    fun backendName(): String? = when {
        root.available() -> root.name
        shizuku.available() -> shizuku.name
        else -> null
    }

    fun available(): Boolean = backendName() != null

    suspend fun execute(command: String, timeoutSeconds: Int): ShellResult {
        // Root gets a BusyBox-backed fallback PATH (system toybox still wins). Shizuku-only
        // sessions keep the device PATH because the shell UID cannot execute app-private files.
        val effective = withToolboxPath(command, if (root.available()) linuxToolbox?.ensurePath() else null)
        return when {
            root.available() -> root.execute(effective, timeoutSeconds)
            shizuku.available() -> shizuku.execute(effective, timeoutSeconds)
            else -> ShellResult(-1, "", "没有可用的 Shell：请在设置中点击“授权 Root”，或启用并授权 Shizuku。", false, "无")
        }
    }
}

/** Appends the bundled toolbox after the system PATH, so only missing commands are filled in. */
internal fun withToolboxPath(command: String, binDir: String?): String {
    if (binDir.isNullOrBlank()) return command
    val escaped = binDir.replace("\\", "\\\\").replace("\"", "\\\"")
    return "export PATH=\"\$PATH:$escaped\"; $command"
}

suspend fun runProcess(
    process: Process,
    timeoutSeconds: Int,
    backend: String,
    pgidFile: File? = null
): ShellResult =
    withContext(Dispatchers.IO) {
        // Do not use coroutineScope here. If a root shell outlives its timeout, a blocking
        // reader can stay in readText() forever and coroutineScope would wait for it, freezing
        // the whole Agent step. A detached SupervisorJob lets us abandon the reader after a
        // bounded wait (after killing the root process tree and closing both pipes).
        val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val stdoutJob = ioScope.async {
            runCatching { process.inputStream.bufferedReader().use { it.readText() } }.getOrDefault("")
        }
        val stderrJob = ioScope.async {
            runCatching { process.errorStream.bufferedReader().use { it.readText() } }.getOrDefault("")
        }
        var finished = false
        var timedOut = false
        var terminated = false
        var groupCleaned = false
        try {
            finished = process.waitFor(timeoutSeconds.toLong(), TimeUnit.SECONDS)
            timedOut = !finished
            if (pgidFile != null) {
                runCatching { cleanupRootProcessGroup(pgidFile) }
                    .onFailure { RuntimeLog.warn("Shell", "回收 Root 进程组失败：${it.message}") }
                groupCleaned = true
            }
            if (timedOut) {
                terminateTimedOutProcess(process, backend)
                terminated = true
            }
            val stdout = withTimeoutOrNull(1200) { stdoutJob.await() }.orEmpty()
            val stderr = withTimeoutOrNull(1200) { stderrJob.await() }.orEmpty()
            ShellResult(
                exitCode = if (finished) runCatching { process.exitValue() }.getOrDefault(-1) else -1,
                stdout = stdout.take(MAX_SHELL_OUTPUT),
                stderr = stderr.take(MAX_SHELL_OUTPUT),
                timedOut = timedOut,
                backend = backend
            )
        } finally {
            ioScope.cancel()
            if (!finished && !terminated) {
                // The caller was cancelled while waitFor() was blocked; still clean up.
                runCatching { terminateTimedOutProcess(process, backend) }
            }
            if (!groupCleaned && pgidFile != null) {
                runCatching { cleanupRootProcessGroup(pgidFile) }
            }
            if (!finished) runCatching { process.destroyForcibly() }
        }
    }

/**
 * A Root command is launched through `setsid -w sh -c ...`; the shell writes its PID to a
 * temporary file before executing the user command. With setsid that PID is also the session
 * and process-group id. Killing `-PGID` reaps background, already-reparented jobs (e.g.
 * `nohup ... &`) that are no longer descendants of the app. The same helper runs after normal
 * exit and after timeout/cancellation.
 */
private fun cleanupRootProcessGroup(pgidFile: File) {
    val quoted = FilePathPolicy.shellQuote(pgidFile.absolutePath)
    val script = "p=\$(cat $quoted 2>/dev/null); " +
        "if [ -n \"\$p\" ] && [ \"\$p\" -gt 1 ] 2>/dev/null; then " +
        "kill -9 -- \"-\$p\" 2>/dev/null; fi; rm -f $quoted"
    val killer = ProcessBuilder("su", "-c", script).start()
    runCatching { killer.waitFor(2, TimeUnit.SECONDS) }
    if (killer.isAlive) runCatching { killer.destroyForcibly() }
    runCatching { killer.inputStream.close() }
    runCatching { killer.errorStream.close() }
}

/**
 * `Process.destroyForcibly()` cannot signal a process that `su` turned into uid 0. Kill the
 * whole descendant tree through a fresh root shell; otherwise a 5s timeout can leave the root
 * shell holding the stdout/stderr pipes open forever.
 */
private fun terminateTimedOutProcess(process: Process, backend: String) {
    if (backend == "Root") {
        runCatching { killRootProcessTree() }
            .onFailure { RuntimeLog.warn("Shell", "终止超时 Root 进程树失败：${it.message}") }
    } else {
        runCatching { process.destroyForcibly() }
        runCatching { process.waitFor(1000, TimeUnit.MILLISECONDS) }
    }
    runCatching { process.inputStream.close() }
    runCatching { process.errorStream.close() }
}

private fun killRootProcessTree() {
    val appPid = android.os.Process.myPid().toLong()
    val ps = ProcessBuilder("su", "-c", "ps -A -o PID,PPID,USER").start()
    val snapshot = runCatching {
        ps.inputStream.bufferedReader().use { it.readText() }
    }.getOrDefault("")
    runCatching { ps.waitFor(1, TimeUnit.SECONDS) }
    if (ps.isAlive) runCatching { ps.destroyForcibly() }

    val children = HashMap<Long, MutableList<Long>>()
    val users = HashMap<Long, String>()
    snapshot.lineSequence().forEach { line ->
        val parts = line.trim().split(Regex("\\s+"))
        val pid = parts.getOrNull(0)?.toLongOrNull()
        val parent = parts.getOrNull(1)?.toLongOrNull()
        val user = parts.getOrNull(2)
        if (pid != null && parent != null && user != null) {
            children.getOrPut(parent) { ArrayList() }.add(pid)
            users[pid] = user
        }
    }
    val tree = ArrayList<Long>()
    val queue = ArrayDeque<Long>()
    queue.add(appPid)
    while (queue.isNotEmpty()) {
        val pid = queue.removeFirst()
        children[pid]?.forEach { child ->
            // Only root-owned shell descendants belong to this timeout. Never touch the
            // app process itself or any normal app/child process.
            if (users[child] == "root") {
                tree.add(child)
                queue.add(child)
            }
        }
    }
    if (tree.isEmpty()) return
    RuntimeLog.warn("Shell", "命令超时，终止 Root 进程树：${tree.size} 个进程（app=$appPid）")
    val kill = ProcessBuilder(
        "su", "-c", "kill -9 " + tree.asReversed().joinToString(" ")
    ).start()
    runCatching { kill.waitFor(2, TimeUnit.SECONDS) }
    if (kill.isAlive) runCatching { kill.destroyForcibly() }
    runCatching { kill.inputStream.close() }
    runCatching { kill.errorStream.close() }
}

/** Runs an [IRemoteProcess] returned by Shizuku, with bounded output and timeout. */
suspend fun runRemoteProcess(process: IRemoteProcess, timeoutSeconds: Int, backend: String): ShellResult =
    withContext(Dispatchers.IO) {
        coroutineScope {
            val stdoutJob = async(Dispatchers.IO) {
                ParcelFileDescriptor.AutoCloseInputStream(process.inputStream)
                    .use { it.readBytes().toString(Charsets.UTF_8) }
            }
            val stderrJob = async(Dispatchers.IO) {
                ParcelFileDescriptor.AutoCloseInputStream(process.errorStream)
                    .use { it.readBytes().toString(Charsets.UTF_8) }
            }
            val deadline = System.currentTimeMillis() + timeoutSeconds * 1000L
            var finished = false
            while (System.currentTimeMillis() < deadline) {
                if (!process.alive()) {
                    finished = true
                    break
                }
                delay(50)
            }
            val timedOut = !finished
            val exit = if (finished) {
                try {
                    process.exitValue()
                } catch (_: Exception) {
                    0
                }
            } else {
                runCatching { process.destroy() }
                -1
            }
            ShellResult(
                exitCode = exit,
                stdout = stdoutJob.await().take(MAX_SHELL_OUTPUT),
                stderr = stderrJob.await().take(MAX_SHELL_OUTPUT),
                timedOut = timedOut,
                backend = backend
            )
        }
    }
