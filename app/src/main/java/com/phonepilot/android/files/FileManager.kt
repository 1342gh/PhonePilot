package com.phonepilot.android.files

import com.phonepilot.android.shell.ShellGateway
import com.phonepilot.android.shell.ShellResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.util.Base64

data class FileOutcome(val ok: Boolean, val message: String)

data class FileDirEntry(val name: String, val isDirectory: Boolean, val sizeBytes: Long? = null)

data class FileDirListing(
    val ok: Boolean,
    val path: String,
    val entries: List<FileDirEntry>,
    val message: String
)

/**
 * File-system operations routed through the automatic Shizuku/Root shell backend, so the agent can
 * manage the whole file system (not just app-scoped storage). Paths are always single-quoted before
 * entering a shell command; paths are normalized and destructive targets are guarded.
 */
class FileManager(private val shell: ShellGateway, val localAccess: LocalFileAccess) {

    companion object {
        /** Hard safety ceiling; users can lower the per-read limit in Settings (1KB-4096KB). */
        const val MAX_READ_BYTES = 4 * 1024 * 1024
        const val DEFAULT_READ_BYTES = 32 * 1024
        const val MAX_WRITE_BYTES = 48 * 1024
    }

    private fun q(value: String): String = FilePathPolicy.shellQuote(value)

    private fun unavailable(): FileOutcome =
        FileOutcome(
            false,
            "这个路径需要可用的 Root/Shizuku Shell。无 Root 时可到「能力与授权」授予“所有文件访问权限”，" +
                "file_* 就能直接读写共享存储；App 自己的文件/cache 不需要该权限。"
        )

    private fun invalidPath(): FileOutcome =
        FileOutcome(false, "路径必须是以 / 开头的绝对路径，且不能包含空字符。")

    private fun failure(prefix: String, result: ShellResult): FileOutcome {
        val detail = result.stderr.trim().ifBlank { result.stdout.trim() }.ifBlank { "退出码 ${result.exitCode}" }
        return FileOutcome(false, "$prefix：${detail.take(1200)}")
    }

    /** Blocks only clearly dangerous write locations; ordinary file-system writes stay available. */
    private fun writeBlockReason(path: String): String? = when {
        path == "/" -> "不能写入根目录"
        FilePathPolicy.isPseudoFs(path) -> "禁止写入 /dev、/proc、/sys 伪文件系统。"
        FilePathPolicy.isSelfDataPath(path) -> "不能通过文件工具修改 AI控制台 自己的数据；请在设置界面操作。"
        else -> null
    }

    private suspend fun ensureParent(path: String, timeoutSeconds: Int): FileOutcome? {
        val parent = FilePathPolicy.parent(path) ?: return null
        if (parent == "/") return null
        if (FilePathPolicy.isPseudoFs(parent)) return FileOutcome(false, "禁止在 /dev、/proc、/sys 下创建目录。")
        if (FilePathPolicy.isSelfDataPath(parent)) return FileOutcome(false, "不能通过文件工具修改 AI控制台 自己的数据。")
        val result = shell.execute("mkdir -p ${q(parent)}", timeoutSeconds)
        if (result.timedOut) return FileOutcome(false, "创建父目录超时：$parent")
        if (result.exitCode != 0) return failure("无法创建父目录 $parent", result)
        return null
    }

    suspend fun list(rawPath: String, timeoutSeconds: Int): FileOutcome {
        val path = FilePathPolicy.normalize(rawPath) ?: return invalidPath()
        if (localAccess.canAccess(path)) return localAccess.list(path)
        if (!shell.available()) return unavailable()
        val result = shell.execute("LC_ALL=C ls -lA ${q(path)}", timeoutSeconds)
        if (result.timedOut) return FileOutcome(false, "列目录超时：$path")
        if (result.exitCode != 0) return failure("列目录失败", result)
        val output = result.stdout.trimEnd()
        if (output.isBlank()) return FileOutcome(true, "目录为空：$path")
        val shown = if (output.length > 16000) output.take(16000) + "\n…（列表已截断）" else output
        return FileOutcome(true, "目录：$path\n$shown")
    }

    /**
     * Structured directory listing for the manual file editor / picker. The regular file_list
     * output is intentionally human-readable ls output; UI needs names and dir/file state.
     */
    suspend fun listEntries(rawPath: String, timeoutSeconds: Int): FileDirListing {
        val path = FilePathPolicy.normalize(rawPath)
            ?: return FileDirListing(false, rawPath, emptyList(), invalidPath().message)
        if (localAccess.canAccess(path)) {
            val dir = File(path)
            if (!dir.exists()) return FileDirListing(false, path, emptyList(), "目录不存在：$path")
            if (!dir.isDirectory) return FileDirListing(false, path, emptyList(), "不是目录：$path")
            val children = runCatching { dir.listFiles() }.getOrNull()
                ?: return FileDirListing(false, path, emptyList(), "没有读取权限：$path")
            val entries = children
                .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
                .map { FileDirEntry(it.name, it.isDirectory, if (it.isDirectory) null else it.length()) }
            return FileDirListing(true, path, entries, "")
        }
        if (!shell.available()) return FileDirListing(false, path, emptyList(), unavailable().message)
        val result = shell.execute("LC_ALL=C ls -1pA ${q(path)}", timeoutSeconds)
        if (result.timedOut) return FileDirListing(false, path, emptyList(), "列目录超时：$path")
        if (result.exitCode != 0) {
            return FileDirListing(false, path, emptyList(), failure("列目录失败", result).message)
        }
        val entries = result.stdout.lineSequence()
            .map { it.trimEnd('\r') }
            .filter { it.isNotEmpty() && it != "." && it != ".." }
            .mapNotNull { line ->
                val isDir = line.endsWith("/")
                val name = if (isDir) line.dropLast(1) else line
                if (name.isBlank()) null else FileDirEntry(name, isDir, null)
            }
            .sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))
            .toList()
        return FileDirListing(true, path, entries, "")
    }

    suspend fun stat(rawPath: String, timeoutSeconds: Int): FileOutcome {
        val path = FilePathPolicy.normalize(rawPath) ?: return invalidPath()
        if (localAccess.canAccess(path)) return localAccess.stat(path)
        if (!shell.available()) return unavailable()
        val result = shell.execute("LC_ALL=C ls -ld ${q(path)}", timeoutSeconds)
        if (result.timedOut) return FileOutcome(false, "读取文件属性超时：$path")
        if (result.exitCode != 0) return failure("读取文件属性失败", result)
        return FileOutcome(true, "路径：$path\n${result.stdout.trim()}\n后端：${result.backend}")
    }

    suspend fun read(
        rawPath: String,
        offset: Int,
        length: Int,
        encoding: String,
        timeoutSeconds: Int
    ): FileOutcome {
        val path = FilePathPolicy.normalize(rawPath) ?: return invalidPath()
        if (localAccess.canAccess(path)) return localAccess.read(path, offset, length, encoding)
        if (!shell.available()) return unavailable()
        val start = offset.coerceAtLeast(0)
        val want = length.coerceIn(1, MAX_READ_BYTES)
        val qp = q(path)
        val command = "if [ ! -e $qp ]; then exit 44; fi; " +
            "if [ -d $qp ]; then exit 46; fi; " +
            "if [ ! -r $qp ]; then exit 45; fi; " +
            "dd if=$qp bs=1 skip=$start count=$want 2>/dev/null | base64"
        val result = shell.execute(command, timeoutSeconds)
        if (result.timedOut) return FileOutcome(false, "读取文件超时：$path（可尝试更小的 length）")
        when (result.exitCode) {
            44 -> return FileOutcome(false, "文件不存在：$path")
            45 -> return FileOutcome(false, "没有读取权限：$path")
            46 -> return FileOutcome(false, "目标是目录，不能当文件读取：$path")
        }
        if (result.exitCode != 0) return failure("读取文件失败", result)

        val bytes = try {
            Base64.getMimeDecoder().decode(result.stdout.trim())
        } catch (e: IllegalArgumentException) {
            return FileOutcome(false, "读取结果不是有效的 base64：${e.message}")
        }
        if (bytes.isEmpty()) {
            return FileOutcome(true, "文件：$path\n偏移：$start；读取到 0 字节（空文件，或偏移已超出文件末尾）。")
        }

        val strictText = decodeStrictUtf8(bytes)
        val binary = bytes.any { it == 0.toByte() } || strictText == null
        val requested = encoding.trim().lowercase()
        val asBase64 = requested == "base64" || binary
        val content = if (asBase64) Base64.getEncoder().encodeToString(bytes) else strictText.orEmpty()
        val encodingLabel = if (asBase64) {
            if (requested == "base64") "base64" else "base64（检测到二进制内容）"
        } else {
            "text"
        }
        val text = buildString {
            append("文件：").append(path).append('\n')
            append("偏移：").append(start).append("；读取字节：").append(bytes.size).append("；编码：").append(encodingLabel).append('\n')
            if (asBase64) {
                append("----- base64 内容开始 -----\n").append(content).append("\n----- base64 内容结束 -----")
            } else {
                append("----- 内容开始 -----\n").append(content).append("\n----- 内容结束 -----")
            }
            if (bytes.size == want) {
                append("\n已达到本次读取上限；如需继续请使用 offset=").append(start + bytes.size).append("。")
            }
        }
        return FileOutcome(true, text)
    }

    suspend fun write(
        rawPath: String,
        bytes: ByteArray,
        append: Boolean,
        createParents: Boolean,
        timeoutSeconds: Int
    ): FileOutcome {
        val path = FilePathPolicy.normalize(rawPath) ?: return invalidPath()
        if (bytes.size > MAX_WRITE_BYTES) {
            return FileOutcome(false, "单次写入最多 ${MAX_WRITE_BYTES / 1024} KB；大文件请用 append 分段写入。")
        }
        writeBlockReason(path)?.let { return FileOutcome(false, it) }
        if (localAccess.canAccess(path)) return localAccess.write(path, bytes, append, createParents)
        if (!shell.available()) return unavailable()
        if (createParents) ensureParent(path, timeoutSeconds)?.let { return it }

        val qp = q(path)
        val typeCheck = "if [ -e $qp ]; then if [ -f $qp ]; then echo REG; elif [ -d $qp ]; then echo DIR; else echo OTHER; fi; else echo MISSING; fi"
        val checked = shell.execute(typeCheck, timeoutSeconds)
        if (checked.timedOut) return FileOutcome(false, "检查目标文件超时：$path")
        if (checked.exitCode != 0) return failure("检查目标文件失败", checked)
        val type = checked.stdout.trim()
        if (type != "MISSING" && type != "REG") {
            return FileOutcome(false, "目标路径已存在但不是普通文件（$type），拒绝写入：$path")
        }

        val encoded = Base64.getEncoder().encodeToString(bytes)
        val redirect = if (append) ">>" else ">"
        val result = shell.execute("printf %s ${q(encoded)} | base64 -d $redirect $qp", timeoutSeconds)
        if (result.timedOut) return FileOutcome(false, "写入超时：$path")
        if (result.exitCode != 0) return failure(if (append) "追加失败" else "写入失败", result)
        val action = if (append) "已追加" else "已写入"
        return FileOutcome(true, "$action ${bytes.size} 字节：$path（后端：${result.backend}）")
    }

    suspend fun mkdir(rawPath: String, timeoutSeconds: Int): FileOutcome {
        val path = FilePathPolicy.normalize(rawPath) ?: return invalidPath()
        writeBlockReason(path)?.let { return FileOutcome(false, it) }
        if (localAccess.canAccess(path)) return localAccess.mkdir(path)
        if (!shell.available()) return unavailable()
        val result = shell.execute("mkdir -p ${q(path)}", timeoutSeconds)
        if (result.timedOut) return FileOutcome(false, "创建目录超时：$path")
        if (result.exitCode != 0) return failure("创建目录失败", result)
        return FileOutcome(true, "目录已创建或已存在：$path")
    }

    suspend fun delete(rawPath: String, recursive: Boolean, timeoutSeconds: Int): FileOutcome {
        val path = FilePathPolicy.normalize(rawPath) ?: return invalidPath()
        if (path == "/" || FilePathPolicy.isCriticalPath(path)) {
            return FileOutcome(false, "拒绝删除关键系统路径：$path")
        }
        if (FilePathPolicy.isPseudoFs(path)) return FileOutcome(false, "禁止删除 /dev、/proc、/sys 中的路径。")
        if (FilePathPolicy.isSelfDataPath(path)) {
            return FileOutcome(false, "不能通过文件工具删除 AI控制台 自己的数据；请在系统设置中管理。")
        }
        if (localAccess.canAccess(path)) return localAccess.delete(path, recursive)
        if (!shell.available()) return unavailable()
        val qp = q(path)
        val remove = if (recursive) "rm -rf $qp" else "rm $qp"
        val result = shell.execute("if [ ! -e $qp ] && [ ! -L $qp ]; then exit 44; fi; $remove", timeoutSeconds)
        if (result.timedOut) return FileOutcome(false, "删除超时：$path")
        if (result.exitCode == 44) return FileOutcome(false, "路径不存在：$path")
        if (result.exitCode != 0) return failure("删除失败", result)
        return FileOutcome(true, "已删除${if (recursive) "（递归）" else ""}：$path")
    }

    suspend fun move(
        rawSource: String,
        rawDestination: String,
        overwrite: Boolean,
        createParents: Boolean,
        timeoutSeconds: Int
    ): FileOutcome = transfer(
        rawSource, rawDestination, isCopy = false, recursive = false,
        overwrite = overwrite, createParents = createParents, timeoutSeconds = timeoutSeconds
    )

    suspend fun copy(
        rawSource: String,
        rawDestination: String,
        recursive: Boolean,
        overwrite: Boolean,
        createParents: Boolean,
        timeoutSeconds: Int
    ): FileOutcome = transfer(
        rawSource, rawDestination, isCopy = true, recursive = recursive,
        overwrite = overwrite, createParents = createParents, timeoutSeconds = timeoutSeconds
    )

    /** Copies an input file into an app-private staging file for archive/document tools. */
    suspend fun stageFileToCache(rawPath: String, destination: File, timeoutSeconds: Int): String? {
        val path = FilePathPolicy.normalize(rawPath) ?: return invalidPath().message
        if (localAccess.canAccess(path)) return localAccess.copyFile(path, destination.absolutePath)
        if (!shell.available()) {
            return "无法读取 $path：需要可用的 Root/Shizuku Shell，或到「能力与授权 → 系统权限 → 所有文件访问」授权。"
        }
        destination.parentFile?.mkdirs()
        val result = shell.execute("cp -f ${q(path)} ${q(destination.absolutePath)}", timeoutSeconds)
        if (result.timedOut) return "复制输入超时：$path"
        if (result.exitCode != 0) return failure("复制输入失败：$path", result).message
        runCatching { shell.execute("chmod 644 ${q(destination.absolutePath)}", 15) }
        return null
    }

    /** Copies an input directory into app-private cache for archive creation. */
    suspend fun stageDirectoryToCache(rawPath: String, destination: File, timeoutSeconds: Int): String? {
        val path = FilePathPolicy.normalize(rawPath) ?: return invalidPath().message
        if (localAccess.canAccess(path)) {
            if (destination.exists()) destination.deleteRecursively()
            val outcome = localAccess.copy(
                path, destination.absolutePath, recursive = true, overwrite = true, createParents = true
            )
            return if (outcome.ok) null else outcome.message
        }
        if (!shell.available()) {
            return "无法读取目录 $path：需要可用的 Root/Shizuku Shell，或到「能力与授权 → 系统权限 → 所有文件访问」授权。"
        }
        if (destination.exists()) destination.deleteRecursively()
        val result = shell.execute(
            "cp -R ${q(path)} ${q(destination.absolutePath)}", timeoutSeconds
        )
        if (result.timedOut) return "复制输入目录超时：$path"
        if (result.exitCode != 0) return failure("复制输入目录失败：$path", result).message
        runCatching { shell.execute("chmod -R a+rX ${q(destination.absolutePath)}", 30) }
        return null
    }

    /** Publishes an app-private generated file to a user path, respecting overwrite semantics. */
    suspend fun publishFileFromCache(
        source: File,
        rawDestination: String,
        overwrite: Boolean,
        timeoutSeconds: Int
    ): String? {
        val destination = FilePathPolicy.normalize(rawDestination) ?: return invalidPath().message
        if (destination == "/" || FilePathPolicy.isPseudoFs(destination) ||
            FilePathPolicy.isCriticalPath(destination) || FilePathPolicy.isSelfDataPath(destination)
        ) {
            return "不能写入关键系统路径或 AI控制台 自己的数据：$destination"
        }
        val target = File(destination)
        if (localAccess.canAccess(destination)) {
            if (target.isDirectory) return "目标路径是一个目录：$destination"
            if (target.exists() && !overwrite) return "目标已存在：$destination。覆盖请设置 overwrite=true。"
            return localAccess.copyFile(source.absolutePath, destination)
        }
        if (!shell.available()) {
            return "无法写入 $destination：需要可用的 Root/Shizuku Shell，或授予“所有文件访问”权限。"
        }
        val qd = q(destination)
        val exists = shell.execute("if [ -d $qd ]; then echo DIR; elif [ -e $qd ]; then echo FILE; else echo MISSING; fi", timeoutSeconds)
        if (exists.timedOut) return "检查目标超时：$destination"
        val kind = exists.stdout.trim()
        if (kind == "DIR") return "目标路径是一个目录：$destination"
        if (kind == "FILE" && !overwrite) return "目标已存在：$destination。覆盖请设置 overwrite=true。"
        val parent = FilePathPolicy.parent(destination)
        if (parent != null) {
            val mk = shell.execute("mkdir -p ${q(parent)}", timeoutSeconds)
            if (mk.exitCode != 0) return failure("无法创建目标父目录 $parent", mk).message
        }
        val result = shell.execute("cp -f ${q(source.absolutePath)} $qd", timeoutSeconds)
        if (result.timedOut) return "写入目标超时：$destination"
        if (result.exitCode != 0) return failure("写入目标失败", result).message
        runCatching { shell.execute("chmod 644 $qd", 15) }
        return null
    }

    /** Publishes a generated directory to a user path. Existing targets are replaced only with overwrite=true. */
    suspend fun publishDirectoryFromCache(
        sourceDir: File,
        rawDestination: String,
        overwrite: Boolean,
        timeoutSeconds: Int
    ): String? {
        val destination = FilePathPolicy.normalize(rawDestination) ?: return invalidPath().message
        if (destination == "/" || FilePathPolicy.isPseudoFs(destination) ||
            FilePathPolicy.isCriticalPath(destination) || FilePathPolicy.isSelfDataPath(destination)
        ) {
            return "不能写入关键系统路径或 AI控制台 自己的数据：$destination"
        }
        if (localAccess.canAccess(destination)) {
            val target = File(destination)
            if (target.exists()) {
                if (!overwrite) return "目标目录已存在：$destination。覆盖请设置 overwrite=true。"
                if (!target.deleteRecursively()) return "无法移除已存在的目标目录：$destination"
            }
            val outcome = localAccess.copy(
                sourceDir.absolutePath, destination, recursive = true, overwrite = true, createParents = true
            )
            return if (outcome.ok) null else outcome.message
        }
        if (!shell.available()) {
            return "无法写入 $destination：需要可用的 Root/Shizuku Shell，或授予“所有文件访问”权限。"
        }
        val qd = q(destination)
        val check = shell.execute("if [ -e $qd ]; then echo EXISTS; fi", timeoutSeconds)
        if (check.timedOut) return "检查目标超时：$destination"
        if (check.stdout.trim().isNotEmpty()) {
            if (!overwrite) return "目标目录已存在：$destination。覆盖请设置 overwrite=true。"
            val rm = shell.execute("rm -rf $qd", timeoutSeconds)
            if (rm.exitCode != 0) return failure("无法移除已存在的目标目录", rm).message
        }
        val parent = FilePathPolicy.parent(destination)
        if (parent != null) {
            val mk = shell.execute("mkdir -p ${q(parent)}", timeoutSeconds)
            if (mk.exitCode != 0) return failure("无法创建目标父目录 $parent", mk).message
        }
        val result = shell.execute("cp -R ${q(sourceDir.absolutePath)} $qd", timeoutSeconds)
        if (result.timedOut) return "写入目标目录超时：$destination"
        if (result.exitCode != 0) return failure("写入目标目录失败", result).message
        runCatching { shell.execute("chmod -R a+rX $qd", 30) }
        return null
    }

    /** SHA-256 via the same local/shell choice as the other file tools. Null means unavailable. */
    suspend fun sha256(rawPath: String, timeoutSeconds: Int): String? {
        val path = FilePathPolicy.normalize(rawPath) ?: return null
        if (localAccess.canAccess(path)) {
            return withContext(Dispatchers.IO) {
                runCatching {
                    val digest = MessageDigest.getInstance("SHA-256")
                    val buffer = ByteArray(64 * 1024)
                    FileInputStream(File(path)).use { input ->
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            if (n > 0) digest.update(buffer, 0, n)
                        }
                    }
                    digest.digest().joinToString("") { String.format("%02x", it.toInt() and 0xff) }
                }.getOrNull()
            }
        }
        if (!shell.available()) return null
        val result = shell.execute("sha256sum ${q(path)}", timeoutSeconds)
        if (result.exitCode != 0 || result.timedOut) return null
        return result.stdout.trim().substringBefore(' ').takeIf { Regex("[a-fA-F0-9]{64}").matches(it) }
    }

    private suspend fun transfer(
        rawSource: String,
        rawDestination: String,
        isCopy: Boolean,
        recursive: Boolean,
        overwrite: Boolean,
        createParents: Boolean,
        timeoutSeconds: Int
    ): FileOutcome {
        val source = FilePathPolicy.normalize(rawSource) ?: return invalidPath()
        val destination = FilePathPolicy.normalize(rawDestination) ?: return invalidPath()
        if (source == destination) return FileOutcome(false, "源路径和目标路径相同。")
        if (FilePathPolicy.isPseudoFs(source)) return FileOutcome(false, "不支持对 /dev、/proc、/sys 执行此操作。")
        if (!isCopy && (FilePathPolicy.isCriticalPath(source) || FilePathPolicy.isSelfDataPath(source))) {
            return FileOutcome(false, "拒绝移动关键系统路径或 AI控制台 自己的数据：$source")
        }
        if (FilePathPolicy.isPseudoFs(destination) || FilePathPolicy.isCriticalPath(destination) ||
            FilePathPolicy.isSelfDataPath(destination)
        ) {
            return FileOutcome(false, "不能以关键系统路径或 AI控制台 自己的数据作为目标：$destination")
        }
        if (localAccess.canAccess(source) && localAccess.canAccess(destination)) {
            return if (isCopy) {
                localAccess.copy(source, destination, recursive, overwrite, createParents)
            } else {
                localAccess.move(source, destination, overwrite, createParents)
            }
        }
        if (!shell.available()) return unavailable()
        if (createParents) ensureParent(destination, timeoutSeconds)?.let { return it }

        val qs = q(source)
        val qd = q(destination)
        val sourceCheck = shell.execute("if [ ! -e $qs ] && [ ! -L $qs ]; then exit 44; fi", timeoutSeconds)
        if (sourceCheck.timedOut) return FileOutcome(false, "检查源路径超时：$source")
        if (sourceCheck.exitCode == 44) return FileOutcome(false, "源路径不存在：$source")
        if (sourceCheck.exitCode != 0) return failure("检查源路径失败", sourceCheck)

        if (isCopy && !recursive) {
            val dirCheck = shell.execute("if [ -d $qs ]; then exit 52; fi", timeoutSeconds)
            if (dirCheck.exitCode == 52) return FileOutcome(false, "源路径是目录；复制目录需要 recursive=true。")
        }

        val destCheck = shell.execute(
            "if [ -e $qd ]; then if [ -d $qd ]; then exit 51; else exit 50; fi; else exit 0; fi",
            timeoutSeconds
        )
        if (destCheck.timedOut) return FileOutcome(false, "检查目标路径超时：$destination")
        if (destCheck.exitCode == 51) return FileOutcome(false, "目标路径是已存在的目录；请指定完整的新目标路径：$destination")
        if (destCheck.exitCode == 50 && !overwrite) {
            return FileOutcome(false, "目标已存在：$destination。如需覆盖请设置 overwrite=true。")
        }
        if (destCheck.exitCode != 0 && destCheck.exitCode != 50) return failure("检查目标路径失败", destCheck)

        val command = when {
            isCopy && recursive -> "cp -R -f $qs $qd"
            isCopy -> "cp -f $qs $qd"
            overwrite -> "mv -f $qs $qd"
            else -> "mv $qs $qd"
        }
        val result = shell.execute(command, timeoutSeconds)
        if (result.timedOut) return FileOutcome(false, "${if (isCopy) "复制" else "移动"}超时")
        if (result.exitCode != 0) return failure(if (isCopy) "复制失败" else "移动失败", result)
        return FileOutcome(true, "已${if (isCopy) "复制" else "移动"}：$source → $destination")
    }

    private fun decodeStrictUtf8(bytes: ByteArray): String? = try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (_: Exception) {
        null
    }
}
