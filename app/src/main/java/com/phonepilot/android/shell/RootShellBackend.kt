package com.phonepilot.android.shell

import com.phonepilot.android.files.FilePathPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** Executes as the app's own granted root identity (KernelSU/Magisk/APatch). */
class RootShellBackend : ShellBackend {
    override val name = "Root"

    override fun available(): Boolean = RootManager.granted.value

    override suspend fun execute(command: String, timeoutSeconds: Int): ShellResult {
        if (!available()) return ShellResult(-1, "", "AI控制台 尚未获得 Root 授权，请在设置中点击“授权 Root”。", false, name)
        return withContext(Dispatchers.IO) {
            val pgidFile = File(
                "/data/local/tmp",
                "pp_pgid_${UUID.randomUUID().toString().replace("-", "")}.txt"
            )
            val quotedPidFile = FilePathPolicy.shellQuote(pgidFile.absolutePath)
            // The new session leader writes its own PID (= PGID with setsid) before running the
            // command. The app cannot write /data/local/tmp itself, so the root shell creates
            // the small file and cleanupRootProcessGroup() removes it after killing the group.
            val inner = "echo \$\$ > $quotedPidFile; $command"
            val wrapped = "setsid -w sh -c ${FilePathPolicy.shellQuote(inner)}"
            val process = try {
                ProcessBuilder("su", "-c", wrapped)
                    .redirectErrorStream(false)
                    .start()
            } catch (e: Exception) {
                return@withContext ShellResult(-1, "", "无法执行 su：${e.message}", false, name)
            }
            runProcess(process, timeoutSeconds, name, pgidFile)
        }
    }
}
