package com.phonepilot.android.files

import android.content.Context
import android.os.Environment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale

/**
 * App-UID file access used when no Root/Shizuku Shell is available (and as a faster path when the
 * user granted MANAGE_EXTERNAL_STORAGE). It can always reach the app's own files; shared storage
 * (/sdcard, /storage/...) needs Android's "所有文件访问" special permission.
 */
class LocalFileAccess(private val context: Context) {

    companion object {
        const val BACKEND = "本地文件 API（无 Shell）"
        private const val MAX_LIST_CHARS = 16_000
    }

    private val packageName = context.packageName
    private val dataDir = context.applicationInfo.dataDir.trimEnd('/')
    private val appAliases = listOf(
        dataDir, "/data/data/$packageName", "/data/user/0/$packageName"
    ).distinct()
    private val appRoots = listOfNotNull(
        context.filesDir, context.cacheDir, context.noBackupFilesDir, context.codeCacheDir,
        context.getExternalFilesDir(null), context.getExternalCacheDir(), File(dataDir)
    ).map { it.absolutePath.trimEnd('/') }.distinct()

    fun hasAllFilesAccess(): Boolean = Environment.isExternalStorageManager()

    fun cacheRoot(): File = context.cacheDir

    /** True when this app UID can read/write the path without going through a Shell. */
    fun canAccess(rawPath: String): Boolean {
        val path = FilePathPolicy.normalize(rawPath) ?: return false
        if (isAppPath(path)) return true
        if (!hasAllFilesAccess()) return false
        return path == "/sdcard" || path.startsWith("/sdcard/") ||
            path == "/storage" || path.startsWith("/storage/") ||
            path.startsWith("/mnt/media_rw/")
    }

    private fun isAppPath(path: String): Boolean =
        appAliases.any { path == it || path.startsWith("$it/") } ||
            appRoots.any { path == it || path.startsWith("$it/") }

    suspend fun list(rawPath: String): FileOutcome = withContext(Dispatchers.IO) {
        val path = FilePathPolicy.normalize(rawPath) ?: return@withContext invalidPath()
        val dir = File(path)
        if (!dir.exists()) return@withContext fail("列目录失败：路径不存在：$path")
        if (!dir.isDirectory) return@withContext fail("列目录失败：不是目录：$path")
        val children = runCatching { dir.listFiles() }.getOrNull()
            ?: return@withContext fail("列目录失败：没有读取权限：$path")
        val sorted = children.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
        val sb = StringBuilder("目录：").append(path)
            .append("\n后端：").append(BACKEND).append("\n")
        if (sorted.isEmpty()) {
            sb.append("（空目录）")
        } else {
            val format = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
            sb.append("类型\t大小\t修改时间\t名称\n")
            for (entry in sorted) {
                sb.append(if (entry.isDirectory) "dir" else "file").append('\t')
                sb.append(if (entry.isDirectory) "-" else entry.length()).append('\t')
                sb.append(format.format(Date(entry.lastModified()))).append('\t')
                sb.append(entry.name).append(if (entry.isDirectory) "/" else "").append('\n')
            }
        }
        val text = sb.toString().trimEnd()
        if (text.length > MAX_LIST_CHARS) {
            return@withContext FileOutcome(true, text.take(MAX_LIST_CHARS) + "\n…（列表已截断）")
        }
        FileOutcome(true, text)
    }

    suspend fun stat(rawPath: String): FileOutcome = withContext(Dispatchers.IO) {
        val path = FilePathPolicy.normalize(rawPath) ?: return@withContext invalidPath()
        val file = File(path)
        if (!file.exists()) return@withContext fail("读取文件属性失败：路径不存在：$path")
        val kind = when {
            file.isDirectory -> "目录"
            file.isFile -> "普通文件"
            else -> "其它"
        }
        val format = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val text = buildString {
            append("路径：").append(path).append('\n')
            append("类型：").append(kind).append('\n')
            if (!file.isDirectory) append("大小：").append(file.length()).append(" 字节\n")
            append("修改时间：").append(format.format(Date(file.lastModified()))).append('\n')
            append("可读：").append(file.canRead()).append("；可写：").append(file.canWrite())
            append("\n后端：").append(BACKEND)
        }
        FileOutcome(true, text)
    }

    suspend fun read(
        rawPath: String,
        offset: Int,
        length: Int,
        encoding: String
    ): FileOutcome = withContext(Dispatchers.IO) {
        val path = FilePathPolicy.normalize(rawPath) ?: return@withContext invalidPath()
        val file = File(path)
        if (!file.exists()) return@withContext fail("文件不存在：$path")
        if (file.isDirectory) return@withContext fail("目标是目录，不能当文件读取：$path")
        if (!file.canRead()) return@withContext fail("没有读取权限：$path")
        val start = offset.coerceAtLeast(0)
        val want = length.coerceIn(1, FileManager.MAX_READ_BYTES)
        val bytes = try {
            RandomAccessFile(file, "r").use { raf ->
                val available = (raf.length() - start).coerceAtLeast(0L)
                val count = minOf(want.toLong(), available).toInt()
                val out = ByteArray(count)
                raf.seek(start.toLong())
                var read = 0
                while (read < count) {
                    val n = raf.read(out, read, count - read)
                    if (n < 0) break
                    read += n
                }
                if (read < count) out.copyOf(read) else out
            }
        } catch (e: Exception) {
            return@withContext fail("读取文件失败：${e.javaClass.simpleName}: ${e.message}")
        }
        val text = formatRead(path, start, bytes, want, encoding)
        FileOutcome(true, text)
    }

    private fun formatRead(path: String, start: Int, bytes: ByteArray, want: Int, encoding: String): String {
        if (bytes.isEmpty()) {
            return "文件：$path\n偏移：$start；读取到 0 字节（空文件，或偏移已超出文件末尾）。\n后端：$BACKEND"
        }
        val strictText = decodeStrictUtf8(bytes)
        val binary = bytes.any { it == 0.toByte() } || strictText == null
        val requested = encoding.trim().lowercase(Locale.US)
        val asBase64 = requested == "base64" || binary
        val content = if (asBase64) Base64.getEncoder().encodeToString(bytes) else strictText.orEmpty()
        val label = if (asBase64) {
            if (requested == "base64") "base64" else "base64（检测到二进制内容）"
        } else "text"
        return buildString {
            append("文件：").append(path).append('\n')
            append("偏移：").append(start).append("；读取字节：").append(bytes.size)
                .append("；编码：").append(label).append('\n')
            append("后端：").append(BACKEND).append('\n')
            if (asBase64) {
                append("----- base64 内容开始 -----\n").append(content).append("\n----- base64 内容结束 -----")
            } else {
                append("----- 内容开始 -----\n").append(content).append("\n----- 内容结束 -----")
            }
            if (bytes.size == want) {
                append("\n已达到本次读取上限；如需继续请使用 offset=").append(start + bytes.size).append("。")
            }
        }
    }

    suspend fun write(
        rawPath: String,
        bytes: ByteArray,
        append: Boolean,
        createParents: Boolean
    ): FileOutcome = withContext(Dispatchers.IO) {
        val path = FilePathPolicy.normalize(rawPath) ?: return@withContext invalidPath()
        if (bytes.size > FileManager.MAX_WRITE_BYTES) {
            return@withContext fail("单次写入最多 ${FileManager.MAX_WRITE_BYTES / 1024} KB；大文件请用 append 分段写入。")
        }
        val file = File(path)
        if (file.exists() && !file.isFile) return@withContext fail("目标路径已存在但不是普通文件，拒绝写入：$path")
        val parent = file.parentFile
        if (parent != null && !parent.exists() && createParents) parent.mkdirs()
        if (parent != null && !parent.isDirectory) return@withContext fail("无法创建父目录：${parent.path}")
        val result = runCatching {
            java.io.FileOutputStream(file, append).use { it.write(bytes) }
        }
        if (result.isFailure) {
            val error = result.exceptionOrNull()
            return@withContext fail("写入失败：${error?.javaClass?.simpleName}: ${error?.message}")
        }
        FileOutcome(true, "${if (append) "已追加" else "已写入"} ${bytes.size} 字节：$path（后端：$BACKEND）")
    }

    suspend fun mkdir(rawPath: String): FileOutcome = withContext(Dispatchers.IO) {
        val path = FilePathPolicy.normalize(rawPath) ?: return@withContext invalidPath()
        val file = File(path)
        if (file.isDirectory) return@withContext FileOutcome(true, "目录已存在：$path")
        if (file.exists()) return@withContext fail("创建目录失败：目标已存在但不是目录：$path")
        if (file.mkdirs() || file.isDirectory) {
            FileOutcome(true, "目录已创建：$path（后端：$BACKEND）")
        } else {
            fail("创建目录失败：$path")
        }
    }

    suspend fun delete(rawPath: String, recursive: Boolean): FileOutcome = withContext(Dispatchers.IO) {
        val path = FilePathPolicy.normalize(rawPath) ?: return@withContext invalidPath()
        val file = File(path)
        if (!file.exists()) return@withContext fail("路径不存在：$path")
        if (file.isDirectory && !recursive) {
            val children = runCatching { file.listFiles() }.getOrNull()
            if (children == null) return@withContext fail("删除失败：没有读取目录权限：$path")
            if (children.isNotEmpty()) {
                return@withContext fail("目标是非空目录：$path。递归删除请传 recursive=true。")
            }
        }
        val ok = runCatching {
            if (recursive && file.isDirectory) file.deleteRecursively() else file.delete()
        }.getOrDefault(false)
        if (!ok) fail("删除失败：$path") else
            FileOutcome(true, "已删除${if (recursive) "（递归）" else ""}：$path（后端：$BACKEND）")
    }

    suspend fun copy(
        source: String,
        destination: String,
        recursive: Boolean,
        overwrite: Boolean,
        createParents: Boolean
    ): FileOutcome = transfer(source, destination, true, recursive, overwrite, createParents)

    suspend fun move(
        source: String,
        destination: String,
        overwrite: Boolean,
        createParents: Boolean
    ): FileOutcome = transfer(source, destination, false, true, overwrite, createParents)

    private suspend fun transfer(
        rawSource: String,
        rawDestination: String,
        isCopy: Boolean,
        recursive: Boolean,
        overwrite: Boolean,
        createParents: Boolean
    ): FileOutcome = withContext(Dispatchers.IO) {
        val source = FilePathPolicy.normalize(rawSource) ?: return@withContext invalidPath()
        val destination = FilePathPolicy.normalize(rawDestination) ?: return@withContext invalidPath()
        if (source == destination) return@withContext fail("源路径和目标路径相同。")
        val src = File(source)
        val dst = File(destination)
        if (!src.exists()) return@withContext fail("源路径不存在：$source")
        if (isCopy && src.isDirectory && !recursive) {
            return@withContext fail("源路径是目录；复制目录需要 recursive=true。")
        }
        if (dst.exists() && dst.isDirectory) {
            return@withContext fail("目标路径是已存在的目录；请指定完整的新目标路径：$destination")
        }
        if (dst.exists() && !overwrite) {
            return@withContext fail("目标已存在：$destination。如需覆盖请设置 overwrite=true。")
        }
        val parent = dst.parentFile
        if (parent != null && !parent.exists() && createParents) parent.mkdirs()
        if (parent != null && !parent.isDirectory) return@withContext fail("无法创建目标父目录：${parent.path}")
        if (dst.exists() && !dst.delete()) return@withContext fail("目标已存在且无法移除：$destination")

        val ok = if (isCopy) {
            if (src.isDirectory) copyTree(src, dst) else copyFile(src, dst)
        } else {
            val renamed = runCatching { src.renameTo(dst) }.getOrDefault(false)
            if (renamed) {
                true
            } else {
                val copied = if (src.isDirectory) copyTree(src, dst) else copyFile(src, dst)
                if (!copied) {
                    false
                } else {
                    val deleted = if (src.isDirectory) src.deleteRecursively() else src.delete()
                    if (!deleted) {
                        return@withContext fail("已复制到 $destination，但源路径 $source 删除失败；原文件仍在。")
                    }
                    true
                }
            }
        }
        if (!ok) return@withContext fail("${if (isCopy) "复制" else "移动"}失败：$source → $destination")
        FileOutcome(true, "已${if (isCopy) "复制" else "移动"}：$source → $destination（后端：$BACKEND）")
    }

    private fun copyFile(src: File, dst: File): Boolean = runCatching {
        dst.parentFile?.mkdirs()
        src.inputStream().use { input -> dst.outputStream().use { output -> input.copyTo(output) } }
        true
    }.getOrDefault(false)

    private fun copyTree(src: File, dst: File): Boolean = runCatching {
        if (src.isDirectory) {
            if (!dst.exists() && !dst.mkdirs()) return false
            val children = src.listFiles() ?: return false
            children.all { copyTree(it, File(dst, it.name)) }
        } else {
            copyFile(src, dst)
        }
    }.getOrDefault(false)

    /** Streams a file (for FFmpeg staging); returns null on success. Overwrites destination. */
    suspend fun copyFile(source: String, destination: String): String? = withContext(Dispatchers.IO) {
        val src = File(FilePathPolicy.normalize(source) ?: return@withContext "源路径无效：$source")
        val dst = File(FilePathPolicy.normalize(destination) ?: return@withContext "目标路径无效：$destination")
        if (!src.isFile) return@withContext "不是普通文件：$source"
        val error = copyFile(src, dst)
        if (error) null else "复制文件失败：$source → $destination"
    }

    fun outputKind(rawPath: String): String? {
        val path = FilePathPolicy.normalize(rawPath) ?: return null
        val file = File(path)
        return when {
            file.isDirectory -> "DIR"
            file.exists() -> "FILE"
            else -> "MISSING"
        }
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

    private fun invalidPath(): FileOutcome =
        fail("路径必须是以 / 开头的绝对路径，且不能包含空字符。")

    private fun fail(message: String): FileOutcome = FileOutcome(false, message)
}
