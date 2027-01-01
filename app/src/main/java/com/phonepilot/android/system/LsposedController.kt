package com.phonepilot.android.system

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.phonepilot.android.shell.ShellGateway
import java.io.File

/**
 * Read-only view of LSPosed's module configuration plus a thin runner for its official
 * `lspctl` CLI. The daemon keeps its own in-memory caches, so every CLI change is applied by
 * LSPosed itself (never by editing modules_config.db behind its back).
 */
class LsposedController(private val context: Context) {

    data class Scope(val appPackage: String, val userId: Int)

    data class UserState(val userId: Int, val enabled: Boolean)

    data class Module(
        val packageName: String,
        val apkPath: String,
        val userStates: List<UserState>,
        val scopes: List<Scope>
    ) {
        val enabled: Boolean get() = userStates.any { it.enabled }
    }

    data class Snapshot(
        val modules: List<Module>,
        val cliAvailable: Boolean,
        val cliWritesAvailable: Boolean,
        val lspdPid: String
    )

    private val dbPath = "/data/adb/lspd/config/modules_config.db"
    private val cliPath = "/data/adb/modules/zygisk_lsposed/lspctl"

    suspend fun snapshot(shell: ShellGateway, timeoutSeconds: Int): Result<Snapshot> {
        if (shell.backendName() != "Root") {
            return Result.failure(IllegalStateException("读取 LSPosed 配置需要 Root（当前后端：${shell.backendName() ?: "无 Shell"}）。"))
        }
        val dir = File(context.cacheDir, "lsp_snapshot")
        dir.deleteRecursively()
        if (!dir.mkdirs()) return Result.failure(IllegalStateException("无法创建 LSPosed 读取缓存目录。"))
        return try {
            val q = ::shellQuote
            val copy = listOf(
                "cp ${q(dbPath)} ${q("${dir.absolutePath}/modules_config.db")} 2>/dev/null || true",
                "cp ${q("$dbPath-wal")} ${q("${dir.absolutePath}/modules_config.db-wal")} 2>/dev/null || true",
                "cp ${q("$dbPath-shm")} ${q("${dir.absolutePath}/modules_config.db-shm")} 2>/dev/null || true",
                "chmod 666 ${q(dir.absolutePath)}/modules_config.db* 2>/dev/null || true",
                "if [ -x ${q(cliPath)} ]; then echo __LSPCTL_OK__; if ${q(cliPath)} --help 2>&1 | grep -q ${q("  module")}; then ${q(cliPath)} module list >/dev/null 2>&1 && echo __LSPCTL_CALLABLE__ || true; fi; else echo __LSPCTL_MISSING__; fi",
                "pidof lspd 2>/dev/null || true"
            ).joinToString("; ")
            val probe = shell.execute(copy, maxOf(timeoutSeconds, 10))
            val dbFile = File(dir, "modules_config.db")
            if (!dbFile.exists() || dbFile.length() == 0L) {
                return Result.failure(
                    IllegalStateException("未找到 LSPosed 配置数据库（${dbPath}）。" + readableShellTail(probe.stderr + "\n" + probe.stdout))
                )
            }
            val modules = readModules(dbFile)
            val cliAvailable = probe.stdout.contains("__LSPCTL_OK__")
            // Only true when the CLI's write-capable commands are actually callable from our
            // root shell. Official LSPosed source-checks that the process ancestor is adbd, so
            // merely enabling developer mode does not make writes usable from this app.
            val cliWritesAvailable = probe.stdout.contains("__LSPCTL_CALLABLE__")
            val pid = probe.stdout.lineSequence().map { it.trim() }
                .firstOrNull { it.isNotEmpty() && it.all { c -> c.isDigit() } }.orEmpty()
            Result.success(Snapshot(modules, cliAvailable, cliWritesAvailable, pid))
        } catch (e: Exception) {
            Result.failure(IllegalStateException("读取 LSPosed 配置失败：${e.message ?: e.javaClass.simpleName}"))
        } finally {
            dir.deleteRecursively()
        }
    }

    /** Runs the official LSPosed CLI. Returned ShellResult still includes LSPosed's own error text. */
    suspend fun runCli(shell: ShellGateway, args: List<String>, timeoutSeconds: Int): com.phonepilot.android.shell.ShellResult {
        // Use the executable directly with an absolute path so a restricted PATH cannot hide it.
        val fixed = listOf(cliPath) + args.map(::shellQuote)
        return shell.execute(fixed.joinToString(" "), maxOf(timeoutSeconds, 15))
    }

    fun cliPath(): String = cliPath

    private fun readModules(dbFile: File): List<Module> {
        val modules = mutableListOf<Module>()
        SQLiteDatabase.openDatabase(dbFile.absolutePath, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            val columns = mutableSetOf<String>()
            db.rawQuery("PRAGMA table_info(modules)", null).use { c ->
                while (c.moveToNext()) columns += c.getString(1)
            }
            if ("module_pkg_name" in columns && "mid" !in columns) {
                // Current LSPosed 2.x schema: modules / modules_state / scope are keyed by package.
                val statesByPkg = mutableMapOf<String, MutableList<UserState>>()
                db.rawQuery(
                    "SELECT module_pkg_name, user_id, enabled FROM modules_state ORDER BY module_pkg_name, user_id",
                    null
                ).use { c ->
                    while (c.moveToNext()) {
                        val pkg = c.getString(0) ?: continue
                        statesByPkg.getOrPut(pkg) { mutableListOf() }
                            .add(UserState(c.getInt(1), c.getInt(2) != 0))
                    }
                }
                val scopesByPkg = mutableMapOf<String, MutableList<Scope>>()
                db.rawQuery(
                    "SELECT module_pkg_name, app_pkg_name, user_id FROM scope ORDER BY module_pkg_name, user_id, app_pkg_name",
                    null
                ).use { c ->
                    while (c.moveToNext()) {
                        val pkg = c.getString(0) ?: continue
                        scopesByPkg.getOrPut(pkg) { mutableListOf() }
                            .add(Scope(c.getString(1) ?: "", c.getInt(2)))
                    }
                }
                db.rawQuery(
                    "SELECT module_pkg_name, apk_path FROM modules ORDER BY module_pkg_name",
                    null
                ).use { c ->
                    while (c.moveToNext()) {
                        val pkg = c.getString(0) ?: continue
                        // "lspd" is LSPosed's internal manager entry, not a user module.
                        if (pkg == "lspd") continue
                        modules += Module(
                            packageName = pkg,
                            apkPath = c.getString(1) ?: "",
                            userStates = statesByPkg[pkg].orEmpty(),
                            scopes = scopesByPkg[pkg].orEmpty()
                        )
                    }
                }
            } else {
                // Older LSPosed/EdXposed-style schema keyed by numeric mid.
                val scopesByMid = mutableMapOf<Int, MutableList<Scope>>()
                val statesByPkg = mutableMapOf<String, Boolean>()
                db.rawQuery(
                    "SELECT mid, module_pkg_name, apk_path, enabled FROM modules ORDER BY module_pkg_name",
                    null
                ).use { c ->
                    while (c.moveToNext()) {
                        val pkg = c.getString(1) ?: continue
                        statesByPkg[pkg] = c.getInt(3) != 0
                        // mid is only needed below; store it temporarily in apkPath suffix-free map keyed by mid.
                        scopesByMid.putIfAbsent(c.getInt(0), mutableListOf())
                    }
                }
                if (statesByPkg.isNotEmpty()) {
                    val scopeRows = mutableListOf<Pair<Int, Scope>>()
                    db.rawQuery(
                        "SELECT mid, app_pkg_name, user_id FROM scope ORDER BY mid, user_id, app_pkg_name",
                        null
                    ).use { c ->
                        while (c.moveToNext()) {
                            scopeRows += c.getInt(0) to Scope(c.getString(1) ?: "", c.getInt(2))
                        }
                    }
                    db.rawQuery(
                        "SELECT mid, module_pkg_name, apk_path, enabled FROM modules ORDER BY module_pkg_name",
                        null
                    ).use { c ->
                        while (c.moveToNext()) {
                            val mid = c.getInt(0)
                            val pkg = c.getString(1) ?: continue
                            modules += Module(
                                packageName = pkg,
                                apkPath = c.getString(2) ?: "",
                                userStates = listOf(UserState(0, c.getInt(3) != 0)),
                                scopes = scopeRows.filter { it.first == mid }.map { it.second }
                            )
                        }
                    }
                }
            }
        }
        return modules
    }

    private fun readableShellTail(text: String): String {
        val clean = text.filter { it.code == 10 || it.code >= 32 }.trim()
        return if (clean.isEmpty()) "" else " Shell 输出：${clean.take(600)}"
    }
}

private fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"
