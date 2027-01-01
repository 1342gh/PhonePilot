package com.phonepilot.android.tools

import android.util.Base64
import com.phonepilot.android.policy.AccessPolicy
import com.phonepilot.android.util.RuntimeLog
import com.phonepilot.android.tools.Schemas.bool
import com.phonepilot.android.tools.Schemas.int
import com.phonepilot.android.tools.Schemas.obj
import com.phonepilot.android.tools.Schemas.str
import kotlinx.serialization.json.JsonObject
import org.apache.commons.compress.archivers.ArchiveEntry
import org.apache.commons.compress.archivers.ArchiveInputStream
import org.apache.commons.compress.archivers.ArchiveOutputStream
import org.apache.commons.compress.archivers.cpio.CpioArchiveEntry
import org.apache.commons.compress.archivers.cpio.CpioArchiveInputStream
import org.apache.commons.compress.archivers.cpio.CpioArchiveOutputStream
import org.apache.commons.compress.archivers.cpio.CpioConstants
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipArchiveInputStream
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.file.Files
import java.util.UUID

private fun archiveFileDenied(ctx: ToolContext, path: String): ToolResult? =
    if (AccessPolicy.isFileAllowed(path, ctx.settings.fileWhitelist, ctx.settings.fileBlacklist)) null
    else ToolResult(false, "已拒绝：路径 $path 不在文件白名单内或命中文件黑名单。")

/**
 * Read-only practical file-format inspection: real type via magic bytes and optional SHA-256.
 * This complements file_stat/file_read for modding files where the extension is misleading.
 */
class FileInspectTool : Tool {
    override val name = "file_inspect"
    override val description =
        "识别文件真实格式并给出操作建议。按文件头（不是扩展名）识别 boot/recovery、sparse、payload、super、ext4、erofs、f2fs、dtb/dtbo、cpio、zip、tar、gzip/bzip2/xz/lz4/zstd、ELF、dex，以及 PDF/PNG/JPEG/WebP/GIF 等；同时返回普通文件属性和可选 SHA-256。只读，不修改文件。"
    override val parameters = obj(
        "path" to str("文件的绝对路径"),
        "hash" to bool("是否计算 SHA-256，默认 false；大文件会较慢")
    )

    override fun assess(input: JsonObject) = RiskAssessment(RiskLevel.OBSERVE, "只读识别文件格式")

    override suspend fun execute(input: JsonObject, ctx: ToolContext): ToolResult {
        val path = Args.str(input, "path")?.trim()?.takeIf { it.isNotEmpty() }
            ?: return ToolResult(false, "缺少 path")
        archiveFileDenied(ctx, path)?.let { return it }
        val timeout = ctx.settings.shellTimeoutSeconds
        val read = ctx.services.fileManager.read(path, 0, 4096, "base64", timeout)
        if (!read.ok) return ToolResult(false, read.message)
        val head = when {
            read.message.contains("读取到 0 字节") -> ByteArray(0)
            else -> {
                val encoded = read.message.substringAfter("----- base64 内容开始 -----\n", "")
                    .substringBefore("\n----- base64 内容结束 -----")
                runCatching { Base64.decode(encoded, Base64.DEFAULT) }.getOrDefault(ByteArray(0))
            }
        }
        val image = describeImage(head)
        val extra = if (image.id == "unknown") extraTextType(head, path) else null
        val label = extra?.first ?: image.label
        val hint = extra?.second ?: image.hint
        val detail = image.detail
        val stat = ctx.services.fileManager.stat(path, timeout)
        val hash = if (Args.bool(input, "hash") == true) ctx.services.fileManager.sha256(path, timeout) else null
        return ToolResult(true, buildString {
            append("文件：").append(path).append('\n')
            append("真实格式：").append(label).append(" [").append(extra?.third ?: image.id).append("]\n")
            if (detail.isNotBlank()) append("详情：").append(detail).append('\n')
            if (hint.isNotBlank()) append("建议：").append(hint).append('\n')
            if (hash != null) append("SHA-256：").append(hash).append('\n')
            if (stat.ok) append(stat.message.substringAfter("路径：").let { "\n文件属性：\n" + it })
        }.trimEnd())
    }

    private fun extraTextType(head: ByteArray, path: String): Triple<String, String, String>? {
        fun has(off: Int, text: String) = off + text.length <= head.size &&
            text.indices.all { head[off + it] == text[it].code.toByte() }
        return when {
            has(0, "%PDF-") -> Triple("PDF 文档", "PDF 可用 PdfRenderer 转页面图片；文字/OCR 解析需要额外工具。", "pdf")
            head.size >= 8 && head[0] == 0x89.toByte() && has(1, "PNG") ->
                Triple("PNG 图片", "可用图片工具读取、缩放或转换格式。", "png")
            head.size >= 3 && head[0] == 0xff.toByte() && head[1] == 0xd8.toByte() && head[2] == 0xff.toByte() ->
                Triple("JPEG 图片", "可用图片工具读取、缩放或压缩。", "jpeg")
            has(0, "GIF87a") || has(0, "GIF89a") -> Triple("GIF 图片", "动图处理需要专门转换。", "gif")
            head.size >= 12 && has(0, "RIFF") && has(8, "WEBP") ->
                Triple("WebP 图片", "可用图片工具转换或缩放。", "webp")
            head.size >= 6 && head[0] == 0x37.toByte() && head[1] == 0x7a.toByte() && head[2] == 0xbc.toByte() &&
                head[3] == 0xaf.toByte() && head[4] == 0x27.toByte() && head[5] == 0x1c.toByte() ->
                Triple("7-Zip 压缩包", "通用 7z 解包尚未加入；请先确认授权和文件来源。", "7z")
            head.size >= 4 && has(0, "Rar!") -> Triple("RAR 压缩包", "RAR 解包尚未加入。", "rar")
            head.isNotEmpty() && head.none { it == 0.toByte() } && strictUtf8(head) != null ->
                Triple("文本文件", "可用 file_read 查看；若为配置/日志可继续按文本处理。", "text")
            else -> null
        }
    }

    private fun strictUtf8(bytes: ByteArray): String? = try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (_: Exception) {
        null
    }
}

/**
 * Safe archive operations on app-accessible files. Supports ZIP, tar, tar.gz/tgz, tar.bz2 and
 * newc CPIO. Archives are staged in app cache, entry paths are validated, and extraction is capped.
 */
class FileArchiveTool : Tool {
    override val name = "file_archive"
    override val description =
        "处理归档/压缩包（ZIP、tar、tar.gz/tgz、tar.bz2、CPIO/ramdisk.cpio）。" +
            "action=list 只列出；extract 解到 output 目录（output 必须不存在，overwrite=true 可替换）；" +
            "create 从 input 目录创建压缩包，格式由 output 扩展名决定（.zip/.tar/.tar.gz/.tgz/.tar.bz2/.cpio）。" +
            "采用安全路径检查，拒绝 ../、绝对路径和符号链接，单次最多 20,000 项、解压总量上限 1 GiB。"
    override val parameters = obj(
        "action" to str("list | extract | create"),
        "input" to str("压缩包路径（list/extract）或源目录路径（create）"),
        "output" to str("解压输出目录（extract）或新压缩包路径（create）；list 不需要"),
        "overwrite" to bool("输出已存在时是否覆盖，默认 false（extract 会替换整目录）"),
        "timeout_seconds" to int("超时秒数，默认 120，范围 10-600")
    )

    override fun assess(input: JsonObject): RiskAssessment = when (Args.str(input, "action")?.lowercase()) {
        "list" -> RiskAssessment(RiskLevel.OBSERVE, "只读列出压缩包")
        "extract" -> RiskAssessment(RiskLevel.HIGH, "解压归档并写文件")
        "create" -> RiskAssessment(RiskLevel.HIGH, "创建压缩包并写文件")
        else -> RiskAssessment(RiskLevel.OBSERVE, "查看归档工具参数")
    }

    override suspend fun execute(input: JsonObject, ctx: ToolContext): ToolResult {
        val action = Args.str(input, "action")?.trim()?.lowercase()
            ?: return ToolResult(false, "缺少 action")
        if (action !in setOf("list", "extract", "create")) {
            return ToolResult(false, "未知 action：$action。支持 list / extract / create")
        }
        val inputPath = Args.str(input, "input")?.trim().orEmpty()
        if (inputPath.isEmpty() || !inputPath.startsWith("/")) return ToolResult(false, "input 必须是绝对路径")
        archiveFileDenied(ctx, inputPath)?.let { return it }
        val outputPath = Args.str(input, "output")?.trim()?.takeIf { it.isNotEmpty() }
        if (action != "list" && (outputPath == null || !outputPath.startsWith("/"))) {
            return ToolResult(false, "$action 需要绝对路径 output")
        }
        if (outputPath != null) archiveFileDenied(ctx, outputPath)?.let { return it }
        val timeout = (Args.int(input, "timeout_seconds") ?: 120).coerceIn(10, 600)
        val overwrite = Args.bool(input, "overwrite") ?: false
        return if (action == "create") {
            create(ctx, inputPath, outputPath!!, overwrite, timeout)
        } else {
            listOrExtract(ctx, action, inputPath, outputPath, overwrite, timeout)
        }
    }

    private suspend fun listOrExtract(
        ctx: ToolContext,
        action: String,
        inputPath: String,
        outputPath: String?,
        overwrite: Boolean,
        timeoutSeconds: Int
    ): ToolResult {
        val workRoot = ctx.services.fileManager.localAccess.cacheRoot()
        val jobDir = File(workRoot, "archive-" + UUID.randomUUID())
        if (!jobDir.mkdirs()) return ToolResult(false, "无法创建归档临时目录")
        try {
            val staged = File(jobDir, "input.bin")
            ctx.services.fileManager.stageFileToCache(inputPath, staged, timeoutSeconds)
                ?.let { return ToolResult(false, it) }
            FileInputStream(staged).use { raw ->
                val archive = openArchive(BufferedInputStream(raw))
                archive.use { stream ->
                    if (action == "list") {
                        val entries = collectEntries(stream)
                        if (entries.error != null) return ToolResult(false, entries.error)
                        return ToolResult(true, buildList(entries.entries, entries.skipped))
                    }
                    val extractedDir = File(jobDir, "extracted")
                    if (!extractedDir.mkdirs()) return ToolResult(false, "无法创建解压临时目录")
                    val result = extractEntries(stream, extractedDir)
                    if (result.error != null) return ToolResult(false, result.error)
                    if (result.count == 0) return ToolResult(false, "归档里没有可解出的普通文件或目录")
                    val publish = ctx.services.fileManager.publishDirectoryFromCache(
                        extractedDir, outputPath!!, overwrite, timeoutSeconds
                    )
                    if (publish != null) return ToolResult(false, publish)
                    return ToolResult(true, buildString {
                        append("解压完成：").append(inputPath).append(" → ").append(outputPath).append('\n')
                        append("解出 ").append(result.count).append(" 项（目录 ").append(result.dirs).append(" 个）")
                        if (result.skipped.isNotEmpty()) append("；跳过 ").append(result.skipped.size).append(" 项")
                        append("\n总大小：").append(formatByteCount(result.bytes))
                        if (result.skipped.isNotEmpty()) append("\n\n跳过的特殊项：\n").append(result.skipped.take(12).joinToString("\n"))
                    })
                }
            }
        } catch (e: Throwable) {
            RuntimeLog.error("FileArchive", "归档处理失败", e)
            return ToolResult(false, "归档处理失败：${e.javaClass.simpleName}: ${e.message}")
        } finally {
            runCatching { jobDir.deleteRecursively() }
        }
    }

    private suspend fun create(
        ctx: ToolContext,
        inputPath: String,
        outputPath: String,
        overwrite: Boolean,
        timeoutSeconds: Int
    ): ToolResult {
        val format = archiveOutputKind(outputPath)
            ?: return ToolResult(false, "无法根据 output 扩展名判断归档格式；支持 .zip/.tar/.tar.gz/.tgz/.tar.bz2/.cpio")
        val workRoot = ctx.services.fileManager.localAccess.cacheRoot()
        val jobDir = File(workRoot, "archive-" + UUID.randomUUID())
        if (!jobDir.mkdirs()) return ToolResult(false, "无法创建归档临时目录")
        try {
            val stagedDir = File(jobDir, "source")
            ctx.services.fileManager.stageDirectoryToCache(inputPath, stagedDir, timeoutSeconds)
                ?.let { return ToolResult(false, it) }
            if (!stagedDir.isDirectory) return ToolResult(false, "create 的 input 必须是目录：$inputPath")
            val archiveFile = File(jobDir, "archive.out")
            val stats = writeArchive(stagedDir, archiveFile, format)
            if (stats.error != null) return ToolResult(false, stats.error)
            val published = ctx.services.fileManager.publishFileFromCache(archiveFile, outputPath, overwrite, timeoutSeconds)
            if (published != null) return ToolResult(false, published)
            return ToolResult(true,
                "归档已创建：$outputPath\n源目录：$inputPath\n格式：${format.label}\n" +
                    "条目：${stats.count}（文件 ${stats.files}，目录 ${stats.dirs}）\n大小：${formatByteCount(archiveFile.length())}" +
                    (if (stats.skipped.isNotEmpty()) "\n跳过: ${stats.skipped.take(8).joinToString(", ")}" else "")
            )
        } catch (e: Throwable) {
            RuntimeLog.error("FileArchive", "创建归档失败", e)
            return ToolResult(false, "创建归档失败：${e.javaClass.simpleName}: ${e.message}")
        } finally {
            runCatching { jobDir.deleteRecursively() }
        }
    }

    internal data class EntrySummary(val name: String, val dir: Boolean, val size: Long)
    internal data class EntryScan(val entries: List<EntrySummary> = emptyList(), val skipped: List<String> = emptyList(), val error: String? = null)
    internal data class ExtractScan(val count: Int = 0, val dirs: Int = 0, val bytes: Long = 0, val skipped: List<String> = emptyList(), val error: String? = null)
    internal data class WriteScan(val count: Int = 0, val files: Int = 0, val dirs: Int = 0, val skipped: List<String> = emptyList(), val error: String? = null)
    internal data class OutputKind(val label: String, val kind: String)

    internal fun collectEntries(stream: ArchiveInputStream): EntryScan {
        val entries = mutableListOf<EntrySummary>()
        val skipped = mutableListOf<String>()
        var count = 0
        try {
            while (true) {
                val entry = stream.nextEntry ?: break
                if (++count > MAX_ENTRIES) return EntryScan(error = "归档条目超过 $MAX_ENTRIES，已拒绝处理")
                val name = entry.name
                if (isUnsafeEntry(entry)) {
                    skipped += name
                    continue
                }
                entries += EntrySummary(name, entry.isDirectory, if (entry.isDirectory) 0 else entry.size)
            }
        } catch (e: Throwable) {
            return EntryScan(error = "读取归档目录失败：${e.javaClass.simpleName}: ${e.message}")
        }
        return EntryScan(entries, skipped)
    }

    internal fun extractEntries(stream: ArchiveInputStream, destination: File): ExtractScan {
        val base = destination.canonicalFile
        var count = 0
        var dirs = 0
        var bytes = 0L
        val skipped = mutableListOf<String>()
        val buffer = ByteArray(64 * 1024)
        try {
            while (true) {
                val entry = stream.nextEntry ?: break
                count++
                if (count > MAX_ENTRIES) return ExtractScan(error = "归档条目超过 $MAX_ENTRIES，已拒绝处理")
                val relative = safeArchiveRelative(entry.name)
                if (relative == null || isUnsafeEntry(entry)) {
                    skipped += entry.name
                    continue
                }
                val target = File(base, relative).canonicalFile
                if (target.path != base.path && !target.path.startsWith(base.path + File.separator)) {
                    skipped += entry.name
                    continue
                }
                if (entry.isDirectory) {
                    target.mkdirs()
                    dirs++
                    continue
                }
                target.parentFile?.mkdirs()
                FileOutputStream(target).use { out ->
                    while (true) {
                        val n = stream.read(buffer)
                        if (n < 0) break
                        if (n == 0) continue
                        bytes += n
                        if (bytes > MAX_EXTRACT_BYTES) return ExtractScan(error = "解压总量超过 1 GiB 上限，已中止")
                        out.write(buffer, 0, n)
                    }
                }
            }
        } catch (e: Throwable) {
            return ExtractScan(error = "解压失败：${e.javaClass.simpleName}: ${e.message}")
        }
        return ExtractScan(count, dirs, bytes, skipped)
    }

    internal fun writeArchive(source: File, target: File, format: OutputKind): WriteScan {
        // Commons Compress 1.21's CPIO writer reuses a CharsetEncoder via NioZipEncoding;
        // Android's encoder throws "Current state = CODING" when a non-ASCII name follows an
        // ASCII entry. Write newc headers directly in UTF-8 instead.
        if (format.kind == "cpio") return writeCpioNewc(source, target)
        val base = source.canonicalFile
        var count = 0
        var files = 0
        var dirs = 0
        val skipped = mutableListOf<String>()
        try {
            archiveOutput(target, format.kind).use { out ->
                source.walkTopDown().drop(1).forEach { file ->
                    if (Files.isSymbolicLink(file.toPath())) {
                        skipped += file.relativeTo(source).path
                        return@forEach
                    }
                    val relative = file.relativeTo(source).path.replace('\\', '/')
                    val name = if (file.isDirectory) "$relative/" else relative
                    val entry = out.createArchiveEntry(file, name)
                    // Android's File.length() reports a non-zero st_size for directories. CPIO's
                    // File-based factory can copy that into the entry size; closing such a
                    // directory entry without writing st_size bytes leaves the stream in CODING
                    // state and the next putArchiveEntry throws IllegalStateException. Directories
                    // never carry data in these archive formats.
                    if (file.isDirectory) {
                        when (entry) {
                            is CpioArchiveEntry -> entry.size = 0L
                            is TarArchiveEntry -> entry.size = 0L
                            is ZipArchiveEntry -> entry.size = 0L
                        }
                    }
                    out.putArchiveEntry(entry)
                    if (!file.isDirectory) file.inputStream().use { input ->
                        input.copyTo(out)
                    }
                    out.closeArchiveEntry()
                    count++
                    if (file.isDirectory) dirs++ else files++
                }
                out.finish()
            }
        } catch (e: Throwable) {
            RuntimeLog.error("FileArchive", "writeArchive failed", e)
            return WriteScan(error = "创建归档失败：${e.javaClass.simpleName}: ${e.message}")
        }
        return WriteScan(count, files, dirs, skipped)
    }

    private fun writeCpioNewc(source: File, target: File): WriteScan {
        var count = 0
        var files = 0
        var dirs = 0
        var inode = 1L
        val skipped = mutableListOf<String>()
        try {
            FileOutputStream(target).buffered().use { out ->
                fun hex8(value: Long): String = String.format(java.util.Locale.US, "%08x", value and 0xffffffffL)
                fun pad4(length: Long) {
                    val pad = ((4 - (length % 4)) % 4).toInt()
                    repeat(pad) { out.write(0) }
                }
                source.walkTopDown().drop(1).forEach { file ->
                    if (Files.isSymbolicLink(file.toPath())) {
                        skipped += file.relativeTo(source).path
                        return@forEach
                    }
                    val relative = file.relativeTo(source).path.replace('\\', '/')
                    val name = if (file.isDirectory) "$relative/" else relative
                    val nameBytes = name.toByteArray(Charsets.UTF_8)
                    val size = if (file.isDirectory) 0L else file.length()
                    if (size > 0xffffffffL) throw IllegalArgumentException("文件过大，newc CPIO 不支持 >4GiB: $name")
                    val mode = if (file.isDirectory) 0x41EDL else if (file.canExecute()) 0x81EDL else 0x81A4L
                    val mtime = file.lastModified() / 1000L
                    val header = "070701" + hex8(inode) + hex8(mode) + hex8(0) + hex8(0) +
                        hex8(if (file.isDirectory) 2 else 1) + hex8(mtime) + hex8(size) +
                        hex8(0) + hex8(0) + hex8(0) + hex8(0) +
                        hex8((nameBytes.size + 1).toLong()) + hex8(0)
                    val headerBytes = header.toByteArray(Charsets.US_ASCII)
                    if (headerBytes.size != 110) throw IllegalStateException("internal CPIO header size error")
                    out.write(headerBytes)
                    out.write(nameBytes)
                    out.write(0)
                    pad4(110L + nameBytes.size + 1L)
                    if (!file.isDirectory) file.inputStream().use { input -> input.copyTo(out) }
                    pad4(size)
                    count++
                    if (file.isDirectory) dirs++ else files++
                    inode++
                }
                val trailer = "TRAILER!!!".toByteArray(Charsets.US_ASCII)
                val trailerHeader = "070701" + hex8(0) + hex8(0) + hex8(0) + hex8(0) + hex8(1) +
                    hex8(0) + hex8(0) + hex8(0) + hex8(0) + hex8(0) + hex8(0) +
                    hex8((trailer.size + 1).toLong()) + hex8(0)
                out.write(trailerHeader.toByteArray(Charsets.US_ASCII))
                out.write(trailer)
                out.write(0)
                pad4(110L + trailer.size + 1L)
            }
        } catch (e: Throwable) {
            RuntimeLog.error("FileArchive", "writeCpioNewc failed", e)
            return WriteScan(error = "创建 CPIO 失败：${e.javaClass.simpleName}: ${e.message}")
        }
        return WriteScan(count, files, dirs, skipped)
    }

    internal fun openArchive(raw: InputStream): ArchiveInputStream {
        val input = if (raw is BufferedInputStream) raw else BufferedInputStream(raw)
        input.mark(1024)
        val head = ByteArray(512)
        val n = input.read(head)
        input.reset()
        fun at(off: Int, text: String) = off + text.length <= n && text.indices.all { head[off + it] == text[it].code.toByte() }
        return when {
            n >= 4 && head[0] == 0x50.toByte() && head[1] == 0x4b.toByte() -> ZipArchiveInputStream(input)
            at(0, "070701") || at(0, "070702") || at(0, "070707") ->
                CpioArchiveInputStream(input, Charsets.UTF_8.name())
            n >= 2 && head[0] == 0x1f.toByte() && head[1] == 0x8b.toByte() ->
                TarArchiveInputStream(GzipCompressorInputStream(input))
            at(0, "BZh") -> TarArchiveInputStream(BZip2CompressorInputStream(input))
            else -> TarArchiveInputStream(input)
        }
    }

    internal fun archiveOutput(target: File, kind: String): ArchiveOutputStream {
        val fileOut = FileOutputStream(target)
        return when (kind) {
            "zip" -> ZipArchiveOutputStream(fileOut)
            "tar" -> TarArchiveOutputStream(fileOut).apply { setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX) }
            "tar.gz" -> TarArchiveOutputStream(GzipCompressorOutputStream(fileOut)).apply { setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX) }
            "tar.bz2" -> TarArchiveOutputStream(BZip2CompressorOutputStream(fileOut)).apply { setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX) }
            "cpio" -> CpioArchiveOutputStream(fileOut, CpioConstants.FORMAT_NEW)
            else -> throw IllegalArgumentException("unsupported archive format: $kind")
        }
    }

    internal fun archiveOutputKind(path: String): OutputKind? {
        val lower = path.lowercase()
        return when {
            lower.endsWith(".tar.gz") -> OutputKind("tar.gz", "tar.gz")
            lower.endsWith(".tgz") -> OutputKind("tar.gz", "tar.gz")
            lower.endsWith(".tar.bz2") -> OutputKind("tar.bz2", "tar.bz2")
            lower.endsWith(".tar") -> OutputKind("tar", "tar")
            lower.endsWith(".cpio") -> OutputKind("cpio", "cpio")
            lower.endsWith(".zip") -> OutputKind("zip", "zip")
            else -> null
        }
    }

    private fun isUnsafeEntry(entry: ArchiveEntry): Boolean {
        if (entry.isDirectory) return false
        return when (entry) {
            is TarArchiveEntry -> entry.isSymbolicLink || entry.isLink || entry.isCharacterDevice || entry.isBlockDevice || entry.isFIFO
            is CpioArchiveEntry -> entry.isSymbolicLink || entry.isCharacterDevice || entry.isBlockDevice || entry.isPipe || entry.isSocket
            is ZipArchiveEntry -> entry.isUnixSymlink
            else -> false
        }
    }

    private fun safeArchiveRelative(name: String): String? {
        val normalized = name.replace('\\', '/').trim()
        if (normalized.isEmpty() || normalized.startsWith("/") || normalized.contains('\u0000')) return null
        val parts = normalized.split('/').filter { it.isNotEmpty() && it != "." }
        if (parts.isEmpty() || parts.any { it == ".." }) return null
        return parts.joinToString("/")
    }

    private fun buildList(entries: List<EntrySummary>, skipped: List<String>): String = buildString {
        append("归档条目：").append(entries.size).append(" 项\n")
        entries.take(300).forEach { e ->
            append(if (e.dir) "[目录] " else "${formatByteCount(e.size).padStart(9)}  ").append(e.name)
            append(if (e.dir) "/" else "").append('\n')
        }
        if (entries.size > 300) append("…（仅显示前 300 项）\n")
        if (skipped.isNotEmpty()) append("\n安全跳过 ${skipped.size} 项（路径不安全或符号链接/设备）：\n").append(skipped.take(12).joinToString("\n"))
    }.trimEnd()

    private fun formatByteCount(bytes: Long): String = when {
        bytes >= 1024L * 1024L -> String.format(java.util.Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        bytes >= 1024L -> String.format(java.util.Locale.US, "%.1f KB", bytes / 1024.0)
        else -> "$bytes B"
    }

    private companion object {
        const val MAX_ENTRIES = 20_000
        const val MAX_EXTRACT_BYTES = 1L * 1024L * 1024L * 1024L
    }
}
