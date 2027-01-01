package com.phonepilot.android.shell

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import moe.shizuku.server.IShizukuService
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuBinderWrapper

class ShizukuShellBackend : ShellBackend {
    override val name = "Shizuku"

    override fun available(): Boolean = ShizukuManager.isAvailable()

    override suspend fun execute(command: String, timeoutSeconds: Int): ShellResult {
        if (!available()) return ShellResult(-1, "", "Shizuku 不可用或未授权。", false, name)
        return withContext(Dispatchers.IO) {
            val process = try {
                val binder = Shizuku.getBinder()
                    ?: return@withContext ShellResult(-1, "", "Shizuku 服务不可用。", false, name)
                val service = IShizukuService.Stub.asInterface(ShizukuBinderWrapper(binder))
                service.newProcess(arrayOf("sh", "-c", command), null, null)
            } catch (e: Exception) {
                return@withContext ShellResult(-1, "", "无法创建 Shizuku 进程：${e.message}", false, name)
            }
            if (process == null) {
                ShellResult(-1, "", "无法创建 Shizuku 进程（权限不足）。", false, name)
            } else {
                runRemoteProcess(process, timeoutSeconds, name)
            }
        }
    }
}
