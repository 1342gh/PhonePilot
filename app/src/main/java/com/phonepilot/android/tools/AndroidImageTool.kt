package com.phonepilot.android.tools

import android.content.res.AssetManager
import com.phonepilot.android.files.FilePathPolicy
import com.phonepilot.android.policy.AccessPolicy
import com.phonepilot.android.shell.ShellResult
import com.phonepilot.android.tools.Schemas.bool
import com.phonepilot.android.tools.Schemas.int
import com.phonepilot.android.tools.Schemas.obj
import com.phonepilot.android.tools.Schemas.str
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import java.io.ByteArrayInputStream
import java.io.File
import java.util.Base64
import java.util.Locale
import java.util.UUID
import java.util.zip.GZIPInputStream

internal data class ImageFormatInfo(
    val id: String,
    val label: String,
    val detail: String = "",
    val hint: String = ""
)

internal val KERNEL_COMPRESS_FORMATS = setOf(
    "gzip", "lzma", "xz", "lz4", "lz4_legacy", "lz4_lg", "bzip2"
)

/** Conservative auto size for mke2fs -d: 1.2x source + 16MiB, minimum 16MiB. */
internal fun ext4AutoSizeMb(sourceKb: Long): Long {
    val withOverhead = sourceKb + sourceKb / 5 + 16L * 1024L
    return maxOf(16L, (withOverhead + 1023L) / 1024L)
}

internal data class KernelConfigExtract(
    val text: String,
    val startOffset: Int,
    val compressedBytes: Int
)

/**
 * Extracts an embedded gzip kernel config from a boot kernel's IKCFG_ST..IKCFG_ED block.
 * BusyBox awk/strings pipelines cannot be used here: the binary contains NUL bytes and the
 * regular expression record splitting yields no printable output, which caused the run54 loop.
 */
internal fun extractKernelConfig(data: ByteArray): KernelConfigExtract? {
    val startMark = "IKCFG_ST".toByteArray(Charsets.US_ASCII)
    val endMark = "IKCFG_ED".toByteArray(Charsets.US_ASCII)
    fun find(from: Int, mark: ByteArray): Int {
        var i = from
        val last = data.size - mark.size
        while (i <= last) {
            if (data[i] == mark[0]) {
                var j = 1
                while (j < mark.size && data[i + j] == mark[j]) j++
                if (j == mark.size) return i
            }
            i += 1
        }
        return -1
    }
    val start = find(0, startMark)
    if (start < 0) return null
    val gzStart = start + startMark.size
    val end = find(gzStart, endMark)
    if (end <= gzStart) return null
    if (data.size < gzStart + 2 || data[gzStart] != 0x1f.toByte() || data[gzStart + 1] != 0x8b.toByte()) return null
    val compressedBytes = end - gzStart
    return try {
        val reader = GZIPInputStream(ByteArrayInputStream(data, gzStart, compressedBytes))
        val text = reader.bufferedReader(Charsets.UTF_8).use { it.readText() }
        if (text.isBlank()) null else KernelConfigExtract(text, start, compressedBytes)
    } catch (e: Exception) {
        null
    }
}

private fun ByteArray.u16le(off: Int): Int =
    (this[off].toInt() and 0xff) or ((this[off + 1].toInt() and 0xff) shl 8)

private fun ByteArray.u32le(off: Int): Long =
    (this[off].toLong() and 0xff) or
        ((this[off + 1].toLong() and 0xff) shl 8) or
        ((this[off + 2].toLong() and 0xff) shl 16) or
        ((this[off + 3].toLong() and 0xff) shl 24)

private fun ByteArray.u32be(off: Int): Long =
    ((this[off].toLong() and 0xff) shl 24) or
        ((this[off + 1].toLong() and 0xff) shl 16) or
        ((this[off + 2].toLong() and 0xff) shl 8) or
        (this[off + 3].toLong() and 0xff)

private fun ByteArray.u64be(off: Int): Long =
    (u32be(off) shl 32) or u32be(off + 4)

private fun ByteArray.ascii(off: Int, len: Int): String =
    String(this, off, len, Charsets.US_ASCII)

internal fun describeImage(head: ByteArray): ImageFormatInfo {
    fun has(off: Int, text: String): Boolean {
        if (off + text.length > head.size) return false
        for (i in text.indices) if (head[off + i] != text[i].code.toByte()) return false
        return true
    }

    if (has(0, "ANDROID!") && head.size >= 44) {
        val version = head.u32le(40).toInt()
        // v0-v2 store page_size at offset 36; v3+ dropped it from the header (always 4096).
        val page = if (version >= 3) 4096 else head.u32le(36).toInt()
        val kernel = head.u32le(8)
        val ramdisk = head.u32le(if (version >= 3) 12 else 16)
        val second = if (version < 3) head.u32le(24) else 0L
        val detail = buildString {
            append("header_version=$version, page_size=$page, kernel_size=$kernel, ramdisk_size=$ramdisk")
            if (version < 3) append(", second_size=$second")
        }
        return ImageFormatInfo(
            "boot", "Android boot image v$version（boot / recovery / init_boot 等）", detail,
            "可 boot_unpack 解出 kernel / ramdisk.cpio / dtb 等；repack 用 boot_repack。"
        )
    }
    if (has(0, "VNDRBOOT") && head.size >= 2084) {
        return ImageFormatInfo(
            "vendor_boot", "Android vendor_boot image",
            "header_version=${head.u32le(8)}, page_size=${head.u32le(12)}, vendor_ramdisk_size=${head.u32le(24)}, dtb_size=${head.u32le(2080)}",
            "可 boot_unpack 解出 vendor ramdisk / dtb 等（magiskboot 返回码 3 也是成功）。"
        )
    }
    if (head.size >= 24 && head.u32le(0) == 0xed26ff3aL) {
        val blk = head.u32le(12)
        val blocks = head.u32le(16)
        val chunks = head.u32le(20)
        return ImageFormatInfo(
            "sparse", "Android sparse image",
            "version=${head.u16le(4)}.${head.u16le(6)}, file_hdr=${head.u16le(8)}, chunk_hdr=${head.u16le(10)}, block_size=$blk, total_blocks=$blocks, total_chunks=$chunks, raw_size=${blk * blocks}",
            "可 sparse_to_raw 解成 raw；super_extract / payload_extract 写入的分区通常是 raw。"
        )
    }
    if (has(0, "CrAU") && head.size >= 24) {
        return ImageFormatInfo(
            "payload", "Android OTA payload.bin",
            "version=${head.u64be(4)}, manifest_size=${head.u64be(12)}, metadata_signature_size=${head.u32be(20).toInt()}",
            "可 payload_list 查看分区；payload_extract 提取（支持 zip 内的 payload.bin）。"
        )
    }
    if (head.size >= 4096 + 52 && head.u32le(4096) == 0x616c4467L) {
        val maxSize = head.u32le(4096 + 40)
        val slots = head.u32le(4096 + 44).toInt()
        val block = head.u32le(4096 + 48)
        val meta = if (head.size >= 12296 && head.u32le(12288) == 0x414c5030L) {
            "metadata_version=${head.u16le(12292)}.${head.u16le(12294)}"
        } else {
            "metadata_header=not-in-first-64KB"
        }
        return ImageFormatInfo(
            "super", "Android super / logical partition metadata",
            "geometry@4096: metadata_max_size=$maxSize, slots=$slots, block_size=$block; $meta",
            "可 super_extract（lpunpack）提取 system/vendor 等分区；sparse 包装请先 sparse_to_raw（super_extract 会自动转）。"
        )
    }
    if (head.size >= 1082 && head.u16le(1080) == 0xef53) {
        return ImageFormatInfo(
            "ext4", "ext2/ext3/ext4 filesystem image", "superblock magic 0xEF53 @1080",
            "可 ext4_list / ext4_extract 用 7zzs 查看/解出；ext4_repack 用源目录新建 ext4 镜像（mke2fs -d）。"
        )
    }
    if (head.size >= 1028 && head.u32le(1024) == 0xe0f5e1e2L) {
        return ImageFormatInfo(
            "erofs", "EROFS filesystem image", "superblock magic 0xE0F5E1E2 @1024",
            "可 erofs_extract 使用系统 fsck.erofs --extract 解出目录。"
        )
    }
    if (head.size >= 1028 && head.u32le(1024) == 0xf2f52010L) {
        return ImageFormatInfo("f2fs", "F2FS filesystem image", "superblock magic 0xF2F52010 @1024")
    }
    if (has(0, "AVB0")) {
        return ImageFormatInfo(
            "vbmeta", "Android Verified Boot (vbmeta) image",
            hint = "magiskboot 可处理部分 boot 内嵌 AVB；本工具不重置 verified boot 状态。"
        )
    }
    if (head.size >= 32 && head.u32be(0) == 0xd7b7ab1eL) {
        return ImageFormatInfo(
            "dtbo", "Android DTBO image",
            "total_size=${head.u32be(4)}, header_size=${head.u32be(8)}, entry_size=${head.u32be(12)}, entry_count=${head.u32be(16)}, page_size=${head.u32be(24)}, version=${head.u32be(28)}",
            "magiskboot unpack 可导出 dtb；也可用 dtc 等外部工具。"
        )
    }
    if (head.size >= 4 && head.u32be(0) == 0xd00dfeedL) {
        return ImageFormatInfo("dtb", "Flattened Device Tree (FDT/dtb) binary")
    }
    if (head.size >= 60 && head.u16le(0) == 0x5a4d && has(56, "ARMd")) {
        return ImageFormatInfo(
            "arm64_kernel", "ARM64 Linux kernel Image（EFI stub / MZ）",
            "ARM64 Image magic 'ARM\\x64' @0x38",
            "可用 magiskboot unpack 的 kernel 文件分析；不是 boot 容器本身。"
        )
    }
    if (has(0, "070701") || has(0, "070702") || has(0, "070707")) {
        return ImageFormatInfo("cpio", "CPIO archive（常见 ramdisk.cpio）", hint = "可用 busybox cpio -it / -id 解包。")
    }
    if (has(0, "PK\u0003\u0004") || has(0, "PK\u0005\u0006")) {
        return ImageFormatInfo("zip", "ZIP / APK / JAR / APEX（容器）", hint = "可用 unzip -l / busybox unzip 查看或解压。")
    }
    if (head.size >= 263 && has(257, "ustar")) {
        return ImageFormatInfo("tar", "POSIX tar archive", hint = "可用 tar -tvf / tar -xf。")
    }
    if (has(0, "dex\n")) {
        return ImageFormatInfo("dex", "Dalvik DEX bytecode")
    }
    if (has(0, "ELF")) {
        return ImageFormatInfo("elf", "ELF executable / shared object", hint = "可用 strings/readelf（若设备提供）。")
    }
    if (head.size >= 2 && head[0] == 0x1f.toByte() && head[1] == 0x8b.toByte()) {
        return ImageFormatInfo("gzip", "gzip compressed data", hint = "可用 zcat/gunzip；很可能是 .tar.gz 或压缩的镜像。")
    }
    if (has(0, "BZh")) {
        return ImageFormatInfo("bzip2", "bzip2 compressed data", hint = "可用 bunzip2/bzcat。")
    }
    if (head.size >= 6 && head[0] == 0xfd.toByte() && head[1] == 0x37.toByte() &&
        head[2] == 0x7a.toByte() && head[3] == 0x58.toByte() && head[4] == 0x5a.toByte() && head[5] == 0x00.toByte()
    ) {
        return ImageFormatInfo("xz", "xz compressed data", hint = "可用 xz -dc / xzcat（BusyBox）。")
    }
    if (head.size >= 4 && head[0] == 0x04.toByte() && head[1] == 0x22.toByte() &&
        head[2] == 0x4d.toByte() && head[3] == 0x18.toByte()
    ) {
        return ImageFormatInfo("lz4", "LZ4 frame/legacy compressed data", hint = "当前设备无 lz4 CLI；magiskboot 内部可解常见 lz4。")
    }
    if (head.size >= 4 && head[0] == 0x28.toByte() && head[1] == 0xb5.toByte() &&
        head[2] == 0x2f.toByte() && head[3] == 0xfd.toByte()
    ) {
        return ImageFormatInfo("zstd", "Zstandard compressed data", hint = "当前没有 zstd CLI；可用 payload_extract 处理 OTA payload 内 zstd 分区(由 dumper 内置解码)。")
    }
    val hex = head.take(24).joinToString(" ") { String.format(Locale.US, "%02x", it.toInt() and 0xff) }
    return ImageFormatInfo("unknown", "未识别的格式（文件头 $hex）")
}

/**
 * Android image/OTA toolkit. It bundles prebuilt aarch64 tools as APK assets and executes them
 * through the app's existing Root shell:
 *  - magiskboot: boot/recovery/init_boot/vendor_boot/dtbo unpack and repack;
 *  - simg2img / img2simg: Android sparse <-> raw;
 *  - lpunpack: super logical partition extraction (raw or sparse input);
 *  - payload-dumper-go: OTA payload.bin list/extract (zip packages too);
 *  - system fsck.erofs: EROFS filesystem extraction.
 *
 * All file arguments pass through the normal file whitelist/blacklist. Outputs go to a private
 * cache job dir first and are only copied to the user path after the tool succeeded.
 */
class AndroidImageTool(
    private val assets: AssetManager,
    private val toolDir: File,
    private val workRoot: File
) : Tool {
    override val name = "android_image"
    override val description =
        "处理 Android 系统镜像/升级包，并写入输出。action: " +
            "probe 识别格式与头信息（需 input）；" +
            "kernel_decompress 自动识别并解压压缩的 kernel（magiskboot decompress）；kernel_compress 再压缩（默认 gzip，可设 format）；" +
            "kernel_config 从已解压的 kernel 中取出内嵌 IKCFG_ST..IKCFG_ED gzip 配置并写成文本（input kernel + output .config）；" +
            "boot_unpack 用 magiskboot 解包 boot/recovery/init_boot/vendor_boot/dtbo（input 镜像 + output 新目录）；" +
            "boot_repack 用 work_dir 的解包组件与 input 原始镜像重新打包（input + work_dir + output 文件）；" +
            "sparse_to_raw / raw_to_sparse 转换 Android sparse 与 raw（input + output 文件）；" +
            "super_extract 用 lpunpack 提取 super 的分区到 output 目录；" +
            "payload_list 列出 payload.bin 分区；payload_extract 提取 payload.bin/含它的 zip 到 output 目录（可设 partitions）；" +
            "erofs_extract 用系统 fsck.erofs 解出 EROFS 镜像到 output 目录；" +
            "ext4_list 列出 ext4 内容；ext4_extract 解出到 output 目录；ext4_repack 用 input 源目录生成新的 ext4 镜像（可设 size_mb、block_size）。" +
            "所有路径必须绝对；input/output 受文件黑白名单限制；output 已存在默认拒绝（文件 overwrite=true 才覆盖，提取目录必须不存在或为空）；" +
            "默认 timeout_seconds=600，范围 10-3600。只处理本机文件，不下载网络 URL。"

    override val parameters = obj(
        "action" to str("probe / kernel_decompress / kernel_compress / kernel_config / boot_unpack / boot_repack / sparse_to_raw / raw_to_sparse / super_extract / payload_list / payload_extract / erofs_extract / ext4_list / ext4_extract / ext4_repack"),
        "input" to str("输入镜像/升级包/压缩内核的绝对路径；ext4_repack 时为源目录"),
        "output" to str("输出文件或输出目录的绝对路径；probe/payload_list 不需要"),
        "work_dir" to str("boot_repack 的组件目录：boot_unpack 解出的目录（含 header、kernel、ramdisk.cpio 等）"),
        "partitions" to str("payload_extract 可选：逗号分隔的分区名（例如 boot,vendor_boot）；省略=全部"),
        "format" to str("kernel_compress 的格式：gzip（默认）/ lzma / xz / lz4 / lz4_legacy / lz4_lg / bzip2"),
        "size_mb" to int("ext4_repack 可选：新镜像大小 MiB；省略时按源目录大小估算（最小值 16MiB）"),
        "block_size" to int("ext4_repack 可选块大小：默认 4096（仅支持 1024/2048/4096）"),
        "overwrite" to bool("输出文件已存在时是否覆盖（默认 false）"),
        "timeout_seconds" to int("最长等待秒数（默认 600，范围 10-3600）；大镜像可适当增大")
    )

    override fun assess(input: JsonObject) =
        RiskAssessment(RiskLevel.HIGH, "处理 Android 镜像/升级包并写入输出文件")

    override suspend fun execute(input: JsonObject, ctx: ToolContext): ToolResult {
        val action = Args.str(input, "action")?.trim()?.lowercase(Locale.US).orEmpty()
        if (action !in ACTIONS) return ToolResult(false, "action 必须是 ${ACTIONS.joinToString(" / ")}")
        val inputPath = FilePathPolicy.normalize(Args.str(input, "input")?.trim().orEmpty())
            ?: return ToolResult(false, "input 必须是以 / 开头的绝对路径。")
        allowFile(ctx, inputPath)?.let { return it }
        val timeoutSeconds = (Args.int(input, "timeout_seconds") ?: 600).coerceIn(10, 3600)
        val overwrite = Args.bool(input, "overwrite") ?: false
        val shell = ctx.services.shellGateway
        if (!shell.available()) return ToolResult(false, "镜像处理需要可用的 Root 或 Shizuku 后端。")
        if (!workRoot.exists() && !workRoot.mkdirs()) return ToolResult(false, "无法创建镜像处理临时目录。")
        val jobDir = File(workRoot, "job-" + UUID.randomUUID())
        if (!jobDir.mkdirs()) return ToolResult(false, "无法创建镜像处理临时目录。")
        try {
            ensureTools()?.let { return ToolResult(false, it) }
            return when (action) {
                "probe" -> probe(ctx, inputPath, timeoutSeconds)
                "kernel_decompress", "kernel_compress" -> kernelCodec(
                    ctx, action, inputPath, input, timeoutSeconds, overwrite, jobDir
                )
                "kernel_config" -> kernelConfig(ctx, inputPath, input, timeoutSeconds, overwrite, jobDir)
                "payload_list" -> payloadList(ctx, inputPath, timeoutSeconds)
                "payload_extract" -> payloadExtract(ctx, inputPath, input, timeoutSeconds, overwrite, jobDir)
                "boot_unpack" -> bootUnpack(ctx, inputPath, input, timeoutSeconds, jobDir)
                "boot_repack" -> bootRepack(ctx, inputPath, input, timeoutSeconds, overwrite, jobDir)
                "sparse_to_raw", "raw_to_sparse" -> convertSparse(ctx, action, inputPath, input, timeoutSeconds, overwrite, jobDir)
                "super_extract" -> superExtract(ctx, inputPath, input, timeoutSeconds, jobDir)
                "erofs_extract" -> erofsExtract(ctx, inputPath, input, timeoutSeconds, jobDir)
                "ext4_list" -> ext4List(ctx, inputPath, timeoutSeconds)
                "ext4_extract" -> ext4Extract(ctx, inputPath, input, timeoutSeconds, jobDir)
                "ext4_repack" -> ext4Repack(ctx, inputPath, input, timeoutSeconds, overwrite, jobDir)
                else -> ToolResult(false, "不支持的 action。")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            return ToolResult(false, "镜像处理失败：${e.javaClass.simpleName}: ${e.message ?: "未知错误"}")
        } finally {
            withContext(NonCancellable) {
                runCatching { shell.execute("rm -rf ${q(jobDir.absolutePath)}", 30) }
                runCatching { jobDir.deleteRecursively() }
            }
        }
    }

    private suspend fun ensureTools(): String? = withContext(Dispatchers.IO) {
        if (toolsReady) return@withContext null
        toolsMutex.withLock {
            if (toolsReady) return@withLock null
            if (!toolDir.exists() && !toolDir.mkdirs()) return@withLock "无法创建镜像工具目录。"
            for (assetName in TOOL_ASSETS) {
                val dest = File(toolDir, assetName)
                try {
                    assets.open("toolbox/$assetName").use { input ->
                        dest.outputStream().use { output -> input.copyTo(output) }
                    }
                    dest.setReadable(true, false)
                    dest.setExecutable(true, false)
                    if (!dest.isFile || dest.length() <= 0L) return@withLock "镜像工具解包失败：$assetName"
                } catch (e: Exception) {
                    return@withLock "镜像工具解包失败（$assetName）：${e.message}"
                }
            }
            toolsReady = true
            null
        }
    }

    private suspend fun probe(ctx: ToolContext, inputPath: String, timeoutSeconds: Int): ToolResult {
        val state = pathState(ctx, inputPath, timeoutSeconds)
            ?: return ToolResult(false, "无法读取输入路径的状态：$inputPath")
        if (state == "MISSING") return ToolResult(false, "输入不存在：$inputPath")
        if (state.startsWith("DIR")) return ToolResult(false, "输入是目录，probe 需要镜像文件：$inputPath")
        val head = readHead(ctx, inputPath, timeoutSeconds)
            ?: return ToolResult(false, "无法读取文件头（没有权限或输入不可读）：$inputPath")
        if (head.isEmpty()) return ToolResult(false, "输入为空或不可读：$inputPath")
        val info = describeImage(head)
        val sizeText = runCatching {
            val r = ctx.services.shellGateway.execute(
                "if [ -b ${q(inputPath)} ]; then blockdev --getsize64 ${q(inputPath)} 2>/dev/null; " +
                    "else stat -c %s ${q(inputPath)} 2>/dev/null || wc -c < ${q(inputPath)}; fi",
                timeoutSeconds
            )
            r.stdout.trim().toLongOrNull()?.let(::formatBytes)
        }.getOrNull()
        return ToolResult(
            true,
            buildString {
                append("Android 镜像识别（probe）\n")
                append("输入：").append(inputPath).append('\n')
                sizeText?.let { append("大小：").append(it).append('\n') }
                append("格式：").append(info.label).append('\n')
                if (info.detail.isNotBlank()) append("详情：").append(info.detail).append('\n')
                if (info.hint.isNotBlank()) append("建议：").append(info.hint).append('\n')
                append("内置工具：magiskboot / simg2img / img2simg / lpunpack / payload-dumper-go / fsck.erofs")
            }.trimEnd()
        )
    }

    private suspend fun bootUnpack(
        ctx: ToolContext, inputPath: String, input: JsonObject, timeoutSeconds: Int, jobDir: File
    ): ToolResult {
        val state = pathState(ctx, inputPath, timeoutSeconds)
            ?: return ToolResult(false, "无法读取输入路径状态：$inputPath")
        if (state == "MISSING") return ToolResult(false, "输入不存在：$inputPath")
        if (state.startsWith("DIR")) return ToolResult(false, "输入是目录：$inputPath")
        val (outPath, outProblem) = prepareOutput(ctx, Args.str(input, "output"), directory = true, overwrite = false, timeoutSeconds)
        if (outProblem != null) return outProblem
        if (outPath == inputPath) return ToolResult(false, "output 不能与 input 相同。")
        val staged = File(jobDir, "input.img")
        copyIn(ctx, inputPath, staged.absolutePath, timeoutSeconds)?.let { return ToolResult(false, it) }
        val unpackDir = File(jobDir, "unpacked")
        if (!unpackDir.mkdirs()) return ToolResult(false, "无法创建解包临时目录。")
        val bin = File(toolDir, "magiskboot")
        val r = ctx.services.shellGateway.execute(
            "cd ${q(unpackDir.absolutePath)} && ${q(bin.absolutePath)} unpack -h ${q(staged.absolutePath)}",
            timeoutSeconds
        )
        if (r.timedOut) return ToolResult(false, "magiskboot 解包超时（>${timeoutSeconds}s）。\n${detail(r)}")
        if (r.exitCode != 0 && r.exitCode != 3) {
            return ToolResult(false, "magiskboot 解包失败（退出码 ${r.exitCode}）。\n${detail(r)}")
        }
        val files = listDir(ctx, unpackDir.absolutePath, timeoutSeconds)
            ?: return ToolResult(false, "解包完成但无法列出输出目录。\n${detail(r)}")
        if (files.isBlank()) return ToolResult(false, "magiskboot 没有产出可识别的镜像组件。\n${detail(r)}")
        copyDirToTarget(ctx, unpackDir.absolutePath, outPath!!, timeoutSeconds)?.let { return ToolResult(false, it) }
        return ToolResult(
            true,
            buildString {
                append("Android 镜像解包完成（magiskboot）\n")
                append("输入：").append(inputPath).append('\n')
                append("输出目录：").append(outPath).append('\n')
                append("magiskboot 返回码：").append(r.exitCode).append(if (r.exitCode == 3) "（vendor_boot 正常）" else "").append('\n')
                append("解包组件：\n").append(files.take(3000)).append('\n')
                append("提示：header 可读；kernel/ramdisk.cpio 等可用文件工具继续分析。")
            }.trimEnd()
        )
    }

    private suspend fun bootRepack(
        ctx: ToolContext, inputPath: String, input: JsonObject, timeoutSeconds: Int, overwrite: Boolean, jobDir: File
    ): ToolResult {
        val inState = pathState(ctx, inputPath, timeoutSeconds)
            ?: return ToolResult(false, "无法读取原始镜像状态：$inputPath")
        if (inState == "MISSING") return ToolResult(false, "原始镜像不存在：$inputPath")
        if (inState.startsWith("DIR")) return ToolResult(false, "原始镜像是一个目录：$inputPath")
        val workRaw = Args.str(input, "work_dir")?.trim().orEmpty()
        if (workRaw.isEmpty()) return ToolResult(false, "boot_repack 需要 work_dir（boot_unpack 解出的组件目录）。")
        val workDir = FilePathPolicy.normalize(workRaw)
            ?: return ToolResult(false, "work_dir 必须是以 / 开头的绝对路径。")
        allowFile(ctx, workDir)?.let { return it }
        val workState = pathState(ctx, workDir, timeoutSeconds)
        if (workState != "DIR_EMPTY" && workState != "DIR_NONEMPTY") {
            return ToolResult(false, "work_dir 必须是一个包含解包组件的目录：$workDir")
        }
        val (outPath, outProblem) = prepareOutput(ctx, Args.str(input, "output"), directory = false, overwrite, timeoutSeconds)
        if (outProblem != null) return outProblem
        if (outPath == inputPath || outPath == workDir) return ToolResult(false, "output 不能与 input 或 work_dir 相同。")
        val stagedOrig = File(jobDir, "original.img")
        copyIn(ctx, inputPath, stagedOrig.absolutePath, timeoutSeconds)?.let { return ToolResult(false, it) }
        val buildDir = File(jobDir, "build")
        if (!buildDir.mkdirs()) return ToolResult(false, "无法创建重新打包临时目录。")
        val copied = ctx.services.shellGateway.execute(
            // Do not use cp -a here: copying from FUSE /sdcard to app cache with ownership
            // preservation fails with chown EPERM on this device; component data/modes are enough.
            "cp -rf ${q(workDir)}/. ${q(buildDir.absolutePath)}/", timeoutSeconds
        )
        if (copied.timedOut || copied.exitCode != 0) {
            return ToolResult(false, "复制解包组件失败（退出码 ${copied.exitCode}）。\n${detail(copied)}")
        }
        val outTemp = File(buildDir, "new.img")
        val bin = File(toolDir, "magiskboot")
        val r = ctx.services.shellGateway.execute(
            "cd ${q(buildDir.absolutePath)} && ${q(bin.absolutePath)} repack ${q(stagedOrig.absolutePath)} ${q(outTemp.absolutePath)}",
            timeoutSeconds
        )
        if (r.timedOut) return ToolResult(false, "magiskboot 重新打包超时（>${timeoutSeconds}s）。\n${detail(r)}")
        if (r.exitCode != 0) return ToolResult(false, "magiskboot 重新打包失败（退出码 ${r.exitCode}）。\n${detail(r)}")
        val outSize = fileSize(ctx, outTemp.absolutePath, timeoutSeconds)
            ?: return ToolResult(false, "重新打包没有生成输出文件。\n${detail(r)}")
        if (outSize <= 0L) return ToolResult(false, "重新打包输出为空。\n${detail(r)}")
        copyFileToTarget(ctx, outTemp.absolutePath, outPath!!, timeoutSeconds)?.let { return ToolResult(false, it) }
        return ToolResult(
            true,
            "Android 镜像重新打包完成（magiskboot）\n输入：$inputPath\n组件目录：$workDir\n输出：$outPath\n输出大小：${formatBytes(outSize)}\n返回码：0"
        )
    }

    private suspend fun convertSparse(
        ctx: ToolContext, action: String, inputPath: String, input: JsonObject, timeoutSeconds: Int, overwrite: Boolean, jobDir: File
    ): ToolResult {
        val inState = pathState(ctx, inputPath, timeoutSeconds)
            ?: return ToolResult(false, "无法读取输入路径状态：$inputPath")
        if (inState == "MISSING") return ToolResult(false, "输入不存在：$inputPath")
        if (inState.startsWith("DIR")) return ToolResult(false, "输入是目录：$inputPath")
        val (outPath, outProblem) = prepareOutput(ctx, Args.str(input, "output"), directory = false, overwrite, timeoutSeconds)
        if (outProblem != null) return outProblem
        if (outPath == inputPath) return ToolResult(false, "output 不能与 input 相同。")
        val staged = File(jobDir, "input.img")
        copyIn(ctx, inputPath, staged.absolutePath, timeoutSeconds)?.let { return ToolResult(false, it) }
        val outTemp = File(jobDir, "output.img")
        val bin = File(toolDir, if (action == "sparse_to_raw") "simg2img" else "img2simg")
        val r = ctx.services.shellGateway.execute(
            "${q(bin.absolutePath)} ${q(staged.absolutePath)} ${q(outTemp.absolutePath)}", timeoutSeconds
        )
        if (r.timedOut) return ToolResult(false, "$action 超时（>${timeoutSeconds}s）。\n${detail(r)}")
        if (r.exitCode != 0) return ToolResult(false, "$action 失败（退出码 ${r.exitCode}）。\n${detail(r)}")
        val size = fileSize(ctx, outTemp.absolutePath, timeoutSeconds)
            ?: return ToolResult(false, "$action 没有生成输出文件。\n${detail(r)}")
        if (size <= 0L) return ToolResult(false, "$action 输出为空。\n${detail(r)}")
        copyFileToTarget(ctx, outTemp.absolutePath, outPath!!, timeoutSeconds)?.let { return ToolResult(false, it) }
        return ToolResult(
            true,
            "稀疏镜像转换完成（$action）\n输入：$inputPath\n输出：$outPath\n输出大小：${formatBytes(size)}\n工具：${bin.name}\n${detail(r).take(900)}".trimEnd()
        )
    }

    private suspend fun payloadList(ctx: ToolContext, inputPath: String, timeoutSeconds: Int): ToolResult {
        val state = pathState(ctx, inputPath, timeoutSeconds)
            ?: return ToolResult(false, "无法读取输入路径状态：$inputPath")
        if (state == "MISSING") return ToolResult(false, "输入不存在：$inputPath")
        if (state.startsWith("DIR")) return ToolResult(false, "输入是目录：$inputPath")
        val bin = File(toolDir, "payload-dumper-go")
        val r = ctx.services.shellGateway.execute(
            "${q(bin.absolutePath)} -l ${q(inputPath)}", timeoutSeconds
        )
        if (r.timedOut) return ToolResult(false, "payload_list 超时（>${timeoutSeconds}s）。\n${detail(r)}")
        if (r.exitCode != 0) return ToolResult(false, "payload_list 失败（退出码 ${r.exitCode}）。\n${detail(r)}")
        val out = detail(r)
        return ToolResult(true, "payload 分区列表：$inputPath\n${out.take(6000)}".trimEnd())
    }

    private suspend fun payloadExtract(
        ctx: ToolContext, inputPath: String, input: JsonObject, timeoutSeconds: Int, overwrite: Boolean, jobDir: File
    ): ToolResult {
        val state = pathState(ctx, inputPath, timeoutSeconds)
            ?: return ToolResult(false, "无法读取输入路径状态：$inputPath")
        if (state == "MISSING") return ToolResult(false, "输入不存在：$inputPath")
        if (state.startsWith("DIR")) return ToolResult(false, "输入是目录：$inputPath")
        val (outPath, outProblem) = prepareOutput(ctx, Args.str(input, "output"), directory = true, overwrite = false, timeoutSeconds)
        if (outProblem != null) return outProblem
        if (outPath == inputPath) return ToolResult(false, "output 不能与 input 相同。")
        val rawParts = Args.str(input, "partitions")?.trim().orEmpty()
        val parts = if (rawParts.isBlank()) "" else {
            if (!Regex("^[A-Za-z0-9_.-]+(\\s*,\\s*[A-Za-z0-9_.-]+)*$").matches(rawParts)) {
                return ToolResult(false, "partitions 必须是逗号分隔的分区名（字母数字、下划线、点、连字符）。")
            }
            rawParts.split(',').joinToString(",") { it.trim() }
        }
        val extractDir = File(jobDir, "payload-out")
        if (!extractDir.mkdirs()) return ToolResult(false, "无法创建 payload 提取临时目录。")
        val bin = File(toolDir, "payload-dumper-go")
        val partArg = if (parts.isBlank()) "" else " -p ${q(parts)}"
        val r = ctx.services.shellGateway.execute(
            "${q(bin.absolutePath)} -o ${q(extractDir.absolutePath)}$partArg ${q(inputPath)}",
            timeoutSeconds
        )
        if (r.timedOut) return ToolResult(false, "payload_extract 超时（>${timeoutSeconds}s）。\n${detail(r)}")
        if (r.exitCode != 0) return ToolResult(false, "payload_extract 失败（退出码 ${r.exitCode}）。\n${detail(r)}")
        val files = listDir(ctx, extractDir.absolutePath, timeoutSeconds)
            ?: return ToolResult(false, "payload_extract 完成但无法列出输出目录。\n${detail(r)}")
        if (files.isBlank()) return ToolResult(false, "payload_extract 没有产出分区镜像。\n${detail(r)}")
        copyDirToTarget(ctx, extractDir.absolutePath, outPath!!, timeoutSeconds)?.let { return ToolResult(false, it) }
        return ToolResult(
            true,
            "payload 提取完成（payload-dumper-go）\n输入：$inputPath\n输出目录：$outPath\n" +
                (if (parts.isBlank()) "分区：全部\n" else "分区：$parts\n") +
                "输出文件：\n${files.take(3000)}\n${detail(r).takeLast(900)}".trimEnd()
        )
    }

    private suspend fun superExtract(
        ctx: ToolContext, inputPath: String, input: JsonObject, timeoutSeconds: Int, jobDir: File
    ): ToolResult {
        val state = pathState(ctx, inputPath, timeoutSeconds)
            ?: return ToolResult(false, "无法读取输入路径状态：$inputPath")
        if (state == "MISSING") return ToolResult(false, "输入不存在：$inputPath")
        if (state.startsWith("DIR")) return ToolResult(false, "输入是目录：$inputPath")
        val (outPath, outProblem) = prepareOutput(ctx, Args.str(input, "output"), directory = true, overwrite = false, timeoutSeconds)
        if (outProblem != null) return outProblem
        if (outPath == inputPath) return ToolResult(false, "output 不能与 input 相同。")
        val head = readHead(ctx, inputPath, timeoutSeconds) ?: ByteArray(0)
        val sparse = head.size >= 4 && head.u32le(0) == 0xed26ff3aL
        val raw = File(jobDir, "super.raw")
        var pre = ""
        var source: File? = null
        val isBlock = ctx.services.shellGateway.execute(
            "if [ -b ${q(inputPath)} ]; then echo BLOCK; else echo FILE; fi", timeoutSeconds
        ).stdout.trim() == "BLOCK"
        if (sparse || isBlock) {
            // Only sparse inputs need a staging copy. A raw multi-GB super is opened in place to
            // avoid doubling the copy (and the wait) for every extraction.
            val staged = File(jobDir, "input.img")
            copyIn(ctx, inputPath, staged.absolutePath, timeoutSeconds)?.let { return ToolResult(false, it) }
            if (sparse) {
                val simg = File(toolDir, "simg2img")
                val sr = ctx.services.shellGateway.execute(
                    "${q(simg.absolutePath)} ${q(staged.absolutePath)} ${q(raw.absolutePath)}", timeoutSeconds
                )
                if (sr.timedOut || sr.exitCode != 0) {
                    return ToolResult(false, "super 稀疏镜像转 raw 失败（退出码 ${sr.exitCode}）。\n${detail(sr)}")
                }
                pre = "已先把 Android sparse 输入转为 raw。\n"
                source = raw
            } else {
                // Block devices have no regular-file size that lpunpack-go can seek by; cp first.
                source = staged
            }
        } else {
            source = File(inputPath)
        }
        val extractDir = File(jobDir, "super-out")
        if (!extractDir.mkdirs()) return ToolResult(false, "无法创建 super 提取临时目录。")
        val bin = File(toolDir, "lpunpack")
        val r = ctx.services.shellGateway.execute(
            "${q(bin.absolutePath)} -v ${q(source!!.absolutePath)} ${q(extractDir.absolutePath)}", timeoutSeconds
        )
        if (r.timedOut) return ToolResult(false, "super_extract 超时（>${timeoutSeconds}s）。\n${detail(r)}")
        if (r.exitCode != 0) return ToolResult(false, "super_extract 失败（退出码 ${r.exitCode}）。\n${detail(r)}")
        val files = listDir(ctx, extractDir.absolutePath, timeoutSeconds)
            ?: return ToolResult(false, "super_extract 完成但无法列出输出。\n${detail(r)}")
        if (files.isBlank()) return ToolResult(false, "super_extract 没有产出分区镜像。\n${detail(r)}")
        copyDirToTarget(ctx, extractDir.absolutePath, outPath!!, timeoutSeconds)?.let { return ToolResult(false, it) }
        return ToolResult(
            true,
            "super 分区提取完成（lpunpack）\n${pre}输入：$inputPath\n输出目录：$outPath\n输出文件：\n${files.take(3000)}\n${detail(r).takeLast(800)}".trimEnd()
        )
    }

    private suspend fun erofsExtract(
        ctx: ToolContext, inputPath: String, input: JsonObject, timeoutSeconds: Int, jobDir: File
    ): ToolResult {
        val state = pathState(ctx, inputPath, timeoutSeconds)
            ?: return ToolResult(false, "无法读取输入路径状态：$inputPath")
        if (state == "MISSING") return ToolResult(false, "输入不存在：$inputPath")
        if (state.startsWith("DIR")) return ToolResult(false, "输入是目录：$inputPath")
        val (outPath, outProblem) = prepareOutput(ctx, Args.str(input, "output"), directory = true, overwrite = false, timeoutSeconds)
        if (outProblem != null) return outProblem
        if (outPath == inputPath) return ToolResult(false, "output 不能与 input 相同。")
        // fsck.erofs insists on chmod'ing the extraction root; root cannot chmod an app-private
        // cache directory under this device's SELinux policy. Use a root-created /data/local/tmp
        // directory, then copy only the finished tree to the requested output.
        val extractDir = "/data/local/tmp/phonepilot-erofs-" + UUID.randomUUID()
        val prepared = ctx.services.shellGateway.execute("rm -rf ${q(extractDir)}; mkdir -p ${q(extractDir)}", timeoutSeconds)
        if (prepared.timedOut || prepared.exitCode != 0) {
            return ToolResult(false, "无法创建 EROFS 提取临时目录。\n${detail(prepared)}")
        }
        val check = ctx.services.shellGateway.execute("command -v fsck.erofs", 15)
        if (check.exitCode != 0 || check.stdout.isBlank()) {
            ctx.services.shellGateway.execute("rm -rf ${q(extractDir)}", 30)
            return ToolResult(false, "系统没有 fsck.erofs，无法提取 EROFS 镜像。")
        }
        try {
            val r = ctx.services.shellGateway.execute(
                "fsck.erofs --extract=${q(extractDir)} --no-preserve ${q(inputPath)}", timeoutSeconds
            )
            if (r.timedOut) return ToolResult(false, "erofs_extract 超时（>${timeoutSeconds}s）。\n${detail(r)}")
            if (r.exitCode != 0) return ToolResult(false, "erofs_extract 失败（退出码 ${r.exitCode}）。\n${detail(r)}")
            val files = listDir(ctx, extractDir, timeoutSeconds)
                ?: return ToolResult(false, "EROFS 提取完成但无法列出输出。\n${detail(r)}")
            copyDirToTarget(ctx, extractDir, outPath!!, timeoutSeconds)?.let { return ToolResult(false, it) }
            return ToolResult(
                true,
                "EROFS 提取完成（fsck.erofs --extract）\n输入：$inputPath\n输出目录：$outPath\n目录内容：\n${files.take(3000)}".trimEnd()
            )
        } finally {
            withContext(NonCancellable) {
                runCatching { ctx.services.shellGateway.execute("rm -rf ${q(extractDir)}", 30) }
            }
        }
    }

    private suspend fun kernelCodec(
        ctx: ToolContext, action: String, inputPath: String, input: JsonObject,
        timeoutSeconds: Int, overwrite: Boolean, jobDir: File
    ): ToolResult {
        val state = pathState(ctx, inputPath, timeoutSeconds)
            ?: return ToolResult(false, "无法读取输入路径状态：$inputPath")
        if (state == "MISSING") return ToolResult(false, "输入不存在：$inputPath")
        if (state.startsWith("DIR")) return ToolResult(false, "输入是目录：$inputPath")
        val (outPath, outProblem) = prepareOutput(ctx, Args.str(input, "output"), directory = false, overwrite, timeoutSeconds)
        if (outProblem != null) return outProblem
        if (outPath == inputPath) return ToolResult(false, "output 不能与 input 相同。")
        val staged = File(jobDir, "kernel-input.bin")
        copyIn(ctx, inputPath, staged.absolutePath, timeoutSeconds)?.let { return ToolResult(false, it) }
        val outTemp = File(jobDir, if (action == "kernel_compress") "kernel.compressed" else "kernel")
        val bin = File(toolDir, "magiskboot")
        val format = Args.str(input, "format")?.trim()?.lowercase(Locale.US)?.ifBlank { null } ?: "gzip"
        if (action == "kernel_compress" && format !in KERNEL_COMPRESS_FORMATS) {
            return ToolResult(false, "format 只能是 ${KERNEL_COMPRESS_FORMATS.joinToString(" / ")}")
        }
        val actionArg = if (action == "kernel_compress") "compress=$format" else "decompress"
        val r = ctx.services.shellGateway.execute(
            "${q(bin.absolutePath)} $actionArg ${q(staged.absolutePath)} ${q(outTemp.absolutePath)}", timeoutSeconds
        )
        if (r.timedOut) return ToolResult(false, "$action 超时（>${timeoutSeconds}s）。\n${detail(r)}")
        if (r.exitCode != 0) return ToolResult(false, "$action 失败（退出码 ${r.exitCode}）。\n${detail(r)}")
        val size = fileSize(ctx, outTemp.absolutePath, timeoutSeconds)
            ?: return ToolResult(false, "$action 没有生成输出文件。\n${detail(r)}")
        if (size <= 0L) return ToolResult(false, "$action 输出为空。\n${detail(r)}")
        copyFileToTarget(ctx, outTemp.absolutePath, outPath!!, timeoutSeconds)?.let { return ToolResult(false, it) }
        val label = if (action == "kernel_compress") "内核压缩（magiskboot compress=$format）" else "内核解压（magiskboot decompress）"
        return ToolResult(
            true,
            "$label\n输入：$inputPath\n输出：$outPath\n输出大小：${formatBytes(size)}\n${detail(r).take(900)}".trimEnd()
        )
    }

    private suspend fun ext4List(ctx: ToolContext, inputPath: String, timeoutSeconds: Int): ToolResult {
        val state = pathState(ctx, inputPath, timeoutSeconds)
            ?: return ToolResult(false, "无法读取输入路径状态：$inputPath")
        if (state == "MISSING") return ToolResult(false, "输入不存在：$inputPath")
        if (state.startsWith("DIR")) return ToolResult(false, "输入是目录：$inputPath")
        val bin = File(toolDir, "7zzs")
        val r = ctx.services.shellGateway.execute(
            "${q(bin.absolutePath)} l -ba ${q(inputPath)}", timeoutSeconds
        )
        if (r.timedOut) return ToolResult(false, "ext4_list 超时（>${timeoutSeconds}s）。\n${detail(r)}")
        if (r.exitCode != 0) return ToolResult(false, "ext4_list 失败（退出码 ${r.exitCode}）。\n${detail(r)}")
        val list = detail(r)
        return ToolResult(
            true,
            ("ext4 内容列表（7zzs l -ba）\n输入：$inputPath\n" +
                (if (list.length > 6000) list.take(6000) + "\n…（列表已截断，共 ${list.length} 字符）" else list)).trimEnd()
        )
    }

    private suspend fun ext4Extract(
        ctx: ToolContext, inputPath: String, input: JsonObject, timeoutSeconds: Int, jobDir: File
    ): ToolResult {
        val state = pathState(ctx, inputPath, timeoutSeconds)
            ?: return ToolResult(false, "无法读取输入路径状态：$inputPath")
        if (state == "MISSING") return ToolResult(false, "输入不存在：$inputPath")
        if (state.startsWith("DIR")) return ToolResult(false, "输入是目录：$inputPath")
        val (outPath, outProblem) = prepareOutput(ctx, Args.str(input, "output"), directory = true, overwrite = false, timeoutSeconds)
        if (outProblem != null) return outProblem
        if (outPath == inputPath) return ToolResult(false, "output 不能与 input 相同。")
        // 7zzs writes modes/times as root; keep the staging tree in root-writable /data/local/tmp
        // (app-private cache setattr failed with fsck.erofs on this device).
        val extractDir = "/data/local/tmp/phonepilot-ext4-" + UUID.randomUUID()
        val prepared = ctx.services.shellGateway.execute("rm -rf ${q(extractDir)}; mkdir -p ${q(extractDir)}", timeoutSeconds)
        if (prepared.timedOut || prepared.exitCode != 0) {
            return ToolResult(false, "无法创建 ext4 提取临时目录。\n${detail(prepared)}")
        }
        try {
            val bin = File(toolDir, "7zzs")
            val r = ctx.services.shellGateway.execute(
                "${q(bin.absolutePath)} x -y -o${q(extractDir)} ${q(inputPath)}", timeoutSeconds
            )
            if (r.timedOut) return ToolResult(false, "ext4_extract 超时（>${timeoutSeconds}s）。\n${detail(r)}")
            if (r.exitCode != 0) return ToolResult(false, "ext4_extract 失败（退出码 ${r.exitCode}）。\n${detail(r)}")
            // [SYS]/Journal is an internal metadata reparse point, not a normal filesystem entry.
            runCatching { ctx.services.shellGateway.execute("rm -rf ${q("$extractDir/[SYS]")}", 30) }
            val files = listDir(ctx, extractDir, timeoutSeconds)
                ?: return ToolResult(false, "ext4_extract 完成但无法列出输出。\n${detail(r)}")
            copyDirToTarget(ctx, extractDir, outPath!!, timeoutSeconds)?.let { return ToolResult(false, it) }
            return ToolResult(
                true,
                "ext4 提取完成（7zzs）\n输入：$inputPath\n输出目录：$outPath\n目录内容：\n${files.take(3000)}".trimEnd()
            )
        } finally {
            withContext(NonCancellable) {
                runCatching { ctx.services.shellGateway.execute("rm -rf ${q(extractDir)}", 30) }
            }
        }
    }

    private suspend fun kernelConfig(
        ctx: ToolContext, inputPath: String, input: JsonObject, timeoutSeconds: Int,
        overwrite: Boolean, jobDir: File
    ): ToolResult {
        val state = pathState(ctx, inputPath, timeoutSeconds)
            ?: return ToolResult(false, "无法读取输入路径状态：$inputPath")
        if (state == "MISSING") return ToolResult(false, "输入不存在：$inputPath")
        if (state.startsWith("DIR")) return ToolResult(false, "输入是目录：$inputPath")
        val (outPath, outProblem) = prepareOutput(ctx, Args.str(input, "output"), directory = false, overwrite, timeoutSeconds)
        if (outProblem != null) return outProblem
        if (outPath == inputPath) return ToolResult(false, "output 不能与 input 相同。")
        val staged = File(jobDir, "kernel-config-input.bin")
        copyIn(ctx, inputPath, staged.absolutePath, timeoutSeconds)?.let { return ToolResult(false, it) }
        val bytes = try {
            staged.readBytes()
        } catch (e: Throwable) {
            return ToolResult(false, "读取 kernel 失败：${e.javaClass.simpleName}: ${e.message}")
        }
        val extracted = extractKernelConfig(bytes)
            ?: return ToolResult(
                false,
                "未找到可读的 IKCFG_ST..IKCFG_ED gzip 内核配置。input 应是 boot_unpack 或 kernel_decompress 得到的“已解压 kernel”（不是 boot.img，也不是仍被压缩的 kernel）；" +
                    "若 probe 显示 gzip/xz/lz4 等，请先 kernel_decompress。"
            )
        val configFile = File(jobDir, "kernel.config")
        try {
            configFile.writeText(extracted.text, Charsets.UTF_8)
        } catch (e: Throwable) {
            return ToolResult(false, "写临时配置失败：${e.javaClass.simpleName}: ${e.message}")
        }
        copyFileToTarget(ctx, configFile.absolutePath, outPath!!, timeoutSeconds)?.let { return ToolResult(false, it) }
        val lines = extracted.text.lines()
        val configLineCount = lines.count { it.startsWith("CONFIG_") }
        val header = lines.firstOrNull { it.startsWith("# Linux/") }?.take(160) ?: lines.firstOrNull()?.take(160) ?: ""
        val preview = lines.filter { it.startsWith("CONFIG_") }.take(12).joinToString("\n")
        return ToolResult(
            true,
            ("内核配置已解出（IKCFG_ST..IKCFG_ED / gzip）\n输入：$inputPath\n输出：$outPath\n" +
                "压缩段偏移：${extracted.startOffset}，压缩大小：${formatBytes(extracted.compressedBytes.toLong())}\n" +
                "配置：${lines.size} 行（${configLineCount} 行 CONFIG_*），${formatBytes(configFile.length())}\n" +
                "头：$header\n${preview.take(1000)}").trimEnd()
        )
    }

    private suspend fun ext4Repack(
        ctx: ToolContext, sourceDir: String, input: JsonObject, timeoutSeconds: Int,
        overwrite: Boolean, jobDir: File
    ): ToolResult {
        val state = pathState(ctx, sourceDir, timeoutSeconds)
            ?: return ToolResult(false, "无法读取输入目录状态：$sourceDir")
        if (state != "DIR_EMPTY" && state != "DIR_NONEMPTY") {
            return ToolResult(false, "ext4_repack 的 input 必须是已解出的源目录：$sourceDir")
        }
        val (outPath, outProblem) = prepareOutput(ctx, Args.str(input, "output"), directory = false, overwrite, timeoutSeconds)
        if (outProblem != null) return outProblem
        if (outPath == sourceDir) return ToolResult(false, "output 不能与 input 目录相同。")
        val blockSize = Args.int(input, "block_size") ?: 4096
        if (blockSize !in setOf(1024, 2048, 4096)) return ToolResult(false, "block_size 只能是 1024 / 2048 / 4096。")
        val du = ctx.services.shellGateway.execute("du -sk ${q(sourceDir)} 2>/dev/null", timeoutSeconds)
        val sourceKb = du.stdout.trim().split(Regex("\\s+")).firstOrNull()?.toLongOrNull()
        if (du.exitCode != 0 || sourceKb == null) {
            return ToolResult(false, "无法统计源目录大小。\n${detail(du)}")
        }
        val requestedSize = Args.int(input, "size_mb")
        if (requestedSize != null && requestedSize !in 1..1_048_576) {
            return ToolResult(false, "size_mb 必须在 1-1048576 之间。")
        }
        val sizeMb = requestedSize?.toLong() ?: ext4AutoSizeMb(sourceKb)
        val blocks = sizeMb * 1024L * 1024L / blockSize
        if (blocks < 1024) return ToolResult(false, "size_mb 对 block_size=$blockSize 太小，至少需要 1024 个块。")
        val outTemp = File(jobDir, "ext4-new.img")
        val bin = File(toolDir, "mke2fs")
        val r = ctx.services.shellGateway.execute(
            "${q(bin.absolutePath)} -t ext4 -b $blockSize -I 256 -d ${q(sourceDir)} -F ${q(outTemp.absolutePath)} $blocks",
            timeoutSeconds
        )
        if (r.timedOut) return ToolResult(false, "ext4_repack 超时（>${timeoutSeconds}s）。\n${detail(r)}")
        if (r.exitCode != 0) return ToolResult(false, "ext4_repack 失败（退出码 ${r.exitCode}）。\n${detail(r)}")
        val size = fileSize(ctx, outTemp.absolutePath, timeoutSeconds)
            ?: return ToolResult(false, "mke2fs 没有生成输出镜像。\n${detail(r)}")
        if (size <= 0L) return ToolResult(false, "mke2fs 输出为空。\n${detail(r)}")
        copyFileToTarget(ctx, outTemp.absolutePath, outPath!!, timeoutSeconds)?.let { return ToolResult(false, it) }
        return ToolResult(
            true,
            "ext4 重新打包完成（mke2fs -d）\n源目录：$sourceDir\n输出：$outPath\n大小：${formatBytes(size)}（${sizeMb}MiB, block_size=$blockSize）\n" +
                "提示：这是新 ext4 镜像，不是 Android fs_config/AVB/verity 签名镜像。\n${detail(r).takeLast(900)}".trimEnd()
        )
    }

    private suspend fun readHead(ctx: ToolContext, path: String, timeoutSeconds: Int): ByteArray? {
        val r = ctx.services.shellGateway.execute(
            "dd if=${q(path)} bs=1 count=65536 2>/dev/null | base64", timeoutSeconds
        )
        if (r.timedOut || r.exitCode != 0) return null
        val data = r.stdout.filterNot { it.isWhitespace() }
        return try {
            if (data.isEmpty()) null else Base64.getDecoder().decode(data)
        } catch (e: Exception) {
            null
        }
    }

    private suspend fun fileSize(ctx: ToolContext, path: String, timeoutSeconds: Int): Long? {
        val r = ctx.services.shellGateway.execute("stat -c %s ${q(path)} 2>/dev/null", timeoutSeconds)
        if (r.exitCode == 0) return r.stdout.trim().toLongOrNull()
        val r2 = ctx.services.shellGateway.execute("wc -c < ${q(path)} 2>/dev/null", timeoutSeconds)
        return if (r2.exitCode == 0) r2.stdout.trim().toLongOrNull() else null
    }

    private suspend fun pathState(ctx: ToolContext, path: String, timeoutSeconds: Int): String? {
        val command = "if [ -d ${q(path)} ]; then if [ -z \"\$(ls -A ${q(path)} 2>/dev/null | head -n 1)\" ]; then echo DIR_EMPTY; else echo DIR_NONEMPTY; fi; " +
            "elif [ -e ${q(path)} ]; then echo FILE; else echo MISSING; fi"
        val r = ctx.services.shellGateway.execute(command, timeoutSeconds)
        if (r.timedOut || r.exitCode != 0) return null
        return r.stdout.trim().ifBlank { null }
    }

    private suspend fun prepareOutput(
        ctx: ToolContext, raw: String?, directory: Boolean, overwrite: Boolean, timeoutSeconds: Int
    ): Pair<String?, ToolResult?> {
        if (raw.isNullOrBlank()) {
            return null to ToolResult(false, if (directory) "缺少 output：请提供一个新的输出目录绝对路径。" else "缺少 output：请提供输出文件绝对路径。")
        }
        val path = FilePathPolicy.normalize(raw) ?: return null to ToolResult(false, "output 必须是以 / 开头的绝对路径。")
        allowFile(ctx, path)?.let { return null to it }
        outputBlockReason(path)?.let { return null to ToolResult(false, it) }
        val state = pathState(ctx, path, timeoutSeconds)
            ?: return null to ToolResult(false, "无法检查输出路径：$path")
        if (directory) {
            if (state != "MISSING" && state != "DIR_EMPTY") {
                return null to ToolResult(false, "输出目录已存在且非空（或不是目录）：$path。请换一个新路径。")
            }
        } else if (state != "MISSING" && !(state == "FILE" && overwrite)) {
            return null to ToolResult(false, "输出文件已存在：$path。确认覆盖时请设置 overwrite=true（目录不能作输出文件）。")
        }
        return path to null
    }

    private suspend fun copyIn(ctx: ToolContext, source: String, destination: String, timeoutSeconds: Int): String? {
        val r = ctx.services.shellGateway.execute(
            "cp -f ${q(source)} ${q(destination)}", timeoutSeconds
        )
        if (r.timedOut) return "复制输入超时：$source"
        if (r.exitCode != 0) return "复制输入失败：${detail(r).take(800)}"
        runCatching { ctx.services.shellGateway.execute("chmod 644 ${q(destination)}", 15) }
        return null
    }

    private suspend fun copyFileToTarget(ctx: ToolContext, source: String, target: String, timeoutSeconds: Int): String? {
        val r = ctx.services.shellGateway.execute("cp -f ${q(source)} ${q(target)}", timeoutSeconds)
        if (r.timedOut) return "复制输出超时：$target"
        if (r.exitCode != 0) return "复制输出失败：${detail(r).take(800)}"
        runCatching { ctx.services.shellGateway.execute("chmod 644 ${q(target)}", 15) }
        return null
    }

    private suspend fun copyDirToTarget(ctx: ToolContext, sourceDir: String, target: String, timeoutSeconds: Int): String? {
        val r = ctx.services.shellGateway.execute(
            "mkdir -p ${q(target)} && cp -rf ${q(sourceDir)}/. ${q(target)}/", timeoutSeconds
        )
        if (r.timedOut) return "复制输出目录超时：$target"
        if (r.exitCode != 0) return "复制输出目录失败：${detail(r).take(800)}"
        runCatching {
            ctx.services.shellGateway.execute("chmod -R u+rwX,go+rX ${q(target)} 2>/dev/null || true", 30)
        }
        return null
    }

    private suspend fun listDir(ctx: ToolContext, dir: String, timeoutSeconds: Int): String? {
        val r = ctx.services.shellGateway.execute("LC_ALL=C ls -lh ${q(dir)}", timeoutSeconds)
        if (r.timedOut || r.exitCode != 0) return null
        return r.stdout.trim()
    }

    private fun detail(r: ShellResult): String {
        val raw = listOf(r.stdout.trim(), r.stderr.trim()).filter { it.isNotEmpty() }.joinToString("\n")
        return if (raw.length <= 2400) raw else "…（前文已截断）\n" + raw.takeLast(2400)
    }

    private fun allowFile(ctx: ToolContext, path: String): ToolResult? {
        if (AccessPolicy.isFileAllowed(path, ctx.settings.fileWhitelist, ctx.settings.fileBlacklist)) return null
        return ToolResult(false, "已拒绝：路径 $path 不在文件白名单内或命中文件黑名单。请在设置 → 文件黑白名单中调整。")
    }

    private fun outputBlockReason(path: String): String? = when {
        path == "/" -> "不能写入根目录。"
        FilePathPolicy.isPseudoFs(path) -> "禁止写入 /dev、/proc、/sys 伪文件系统。"
        FilePathPolicy.isSelfDataPath(path) -> "不能通过镜像工具覆盖 AI控制台 自己的数据目录。"
        else -> null
    }

    private fun q(value: String): String = FilePathPolicy.shellQuote(value)

    private fun formatBytes(bytes: Long): String = when {
        bytes >= 1_073_741_824L -> String.format(Locale.US, "%.2f GB", bytes / 1_073_741_824.0)
        bytes >= 1_048_576L -> String.format(Locale.US, "%.1f MB", bytes / 1_048_576.0)
        bytes >= 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> "$bytes B"
    }

    private companion object {
        val ACTIONS = setOf(
            "probe", "kernel_decompress", "kernel_compress", "kernel_config", "boot_unpack", "boot_repack",
            "sparse_to_raw", "raw_to_sparse", "super_extract", "payload_list", "payload_extract",
            "erofs_extract", "ext4_list", "ext4_extract", "ext4_repack"
        )
        val TOOL_ASSETS = listOf(
            "magiskboot", "payload-dumper-go", "lpunpack", "simg2img", "img2simg",
            "mke2fs", "7zzs"
        )
        val toolsMutex = Mutex()
        @Volatile var toolsReady = false
    }
}
