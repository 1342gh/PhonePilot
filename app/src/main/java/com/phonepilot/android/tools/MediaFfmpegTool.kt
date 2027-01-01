package com.phonepilot.android.tools

import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFmpegSession
import com.arthenica.ffmpegkit.FFmpegSessionCompleteCallback
import com.arthenica.ffmpegkit.FFprobeKit
import com.arthenica.ffmpegkit.ReturnCode
import com.phonepilot.android.files.FilePathPolicy
import com.phonepilot.android.policy.AccessPolicy
import com.phonepilot.android.tools.Schemas.bool
import com.phonepilot.android.tools.Schemas.int
import com.phonepilot.android.tools.Schemas.num
import com.phonepilot.android.tools.Schemas.obj
import com.phonepilot.android.tools.Schemas.str
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.util.Locale
import java.util.UUID

internal data class FfmpegOptions(
    val videoCodec: String = "h264",
    val audioCodec: String = "aac",
    val videoBitrateKbps: Int = 1500,
    val maxWidth: Int? = null,
    val bitrateKbps: Int = 192,
    val timeSeconds: Double = 0.0,
    val width: Int = 640
)

/**
 * Pure builder so the exact FFmpeg argv can be tested on the JVM without loading native code.
 * Paths are passed as array elements (not a shell command), so spaces/quotes are never evaluated by
 * a shell. In production they are app-cache staging paths with simple names.
 */
internal fun buildFfmpegArgs(
    action: String,
    input: String,
    output: String,
    options: FfmpegOptions
): List<String> {
    val args = mutableListOf<String>()
    when (action) {
        "extract_audio" -> {
            args += listOf("-y", "-i", input, "-map", "0:a:0?", "-vn", "-sn", "-dn")
            when (options.audioCodec) {
                "copy" -> args += listOf("-c:a", "copy")
                "mp3" -> args += listOf("-c:a", "libmp3lame", "-b:a", "${options.bitrateKbps}k")
                "aac" -> args += listOf("-c:a", "aac", "-b:a", "${options.bitrateKbps}k")
                else -> throw IllegalArgumentException("不支持的 audio_codec")
            }
            args += output
        }
        "thumbnail" -> {
            args += listOf(
                "-y", "-ss", formatSeconds(options.timeSeconds), "-i", input,
                "-map", "0:v:0?", "-frames:v", "1", "-vf", "scale=${options.width}:-2"
            )
            if (output.lowercase(Locale.US).endsWith(".jpg") || output.lowercase(Locale.US).endsWith(".jpeg")) {
                args += listOf("-q:v", "2")
            }
            args += output
        }
        "transcode", "compress_video" -> {
            val videoCodec = if (action == "compress_video") "h264" else options.videoCodec
            val audioCodec = options.audioCodec
            if (videoCodec !in setOf("h264", "mpeg4", "copy", "none")) {
                throw IllegalArgumentException("不支持的 video_codec")
            }
            if (audioCodec !in setOf("aac", "mp3", "copy", "none")) {
                throw IllegalArgumentException("不支持的 audio_codec")
            }
            args += listOf("-y", "-i", input)
            if (videoCodec != "none") args += listOf("-map", "0:v:0?")
            if (audioCodec != "none") args += listOf("-map", "0:a:0?")
            args += listOf("-sn", "-dn")
            when (videoCodec) {
                "h264" -> {
                    args += listOf(
                        // The maintained FFmpegKit build enables libopenh264 (not libx264).
                        "-c:v", "libopenh264", "-b:v", "${options.videoBitrateKbps}k",
                        "-pix_fmt", "yuv420p"
                    )
                }
                "mpeg4" -> args += listOf("-c:v", "mpeg4", "-b:v", "${options.videoBitrateKbps}k")
                "copy" -> args += listOf("-c:v", "copy")
                else -> args += "-vn"
            }
            options.maxWidth?.let { width ->
                if (videoCodec !in setOf("h264", "mpeg4")) {
                    throw IllegalArgumentException("video_codec=copy/none 时不能指定 max_width")
                }
                args += listOf("-vf", "scale=min(iw\\,${width}):-2")
            }
            when (audioCodec) {
                "aac" -> args += listOf("-c:a", "aac", "-b:a", "${options.bitrateKbps}k")
                "mp3" -> args += listOf("-c:a", "libmp3lame", "-b:a", "${options.bitrateKbps}k")
                "copy" -> args += listOf("-c:a", "copy")
                else -> args += "-an"
            }
            val lowerOutput = output.lowercase(Locale.US)
            if (lowerOutput.endsWith(".mp4") || lowerOutput.endsWith(".m4v") || lowerOutput.endsWith(".mov")) {
                args += listOf("-movflags", "+faststart")
            }
            args += output
        }
        else -> throw IllegalArgumentException("未知 action")
    }
    return args
}

private fun formatSeconds(value: Double): String =
    if (value == Math.rint(value) && value >= 0 && value <= Long.MAX_VALUE) value.toLong().toString()
    else String.format(Locale.US, "%.3f", value)

/**
 * On-device media processor using the FFmpegKit native libraries. The ffmpeg process runs as the
 * app UID, so root/Shizuku Shell is used only to stage input into the app cache and copy the output
 * back to the requested public path. File whitelist/blacklist checks apply to both user paths.
 */
class MediaFfmpegTool(private val workRoot: File) : Tool {
    override val name = "ffmpeg"
    override val description =
        "用内置 FFmpeg 处理本机音视频（不需要 Root，也没有网络下载）。action: " +
            "info 查看媒体信息（不输出文件）；" +
            "extract_audio 抽音轨（audio_codec=copy 默认/ mp3 / aac）；" +
            "transcode 转码（video_codec=h264 默认/ mpeg4 / copy / none；audio_codec=aac 默认/ mp3 / copy / none；可设 video_bitrate_kbps/max_width）；" +
            "compress_video 用 H.264 压缩视频（默认视频码率1000kbps，可设 video_bitrate_kbps/max_width）；" +
            "thumbnail 按 time_seconds 截一帧图片（默认 0 秒、宽 640，可设 width）。" +
            "input 和 output 必须是绝对路径；非 info 时 output 必须有扩展名，已存在默认拒绝，overwrite=true 才覆盖。" +
            "较长任务请设 timeout_seconds（默认 300，范围 10-1800）。只用于本机媒体文件，不要用于网络 URL 或任意命令。"

    override val parameters = obj(
        "action" to str("info / extract_audio / transcode / compress_video / thumbnail"),
        "input" to str("输入音视频文件的绝对路径"),
        "output" to str("输出文件绝对路径（info 可省略）；必须带扩展名，例如 /sdcard/Download/out.mp4"),
        "video_codec" to str("transcode 的视频编码：h264（默认）/ mpeg4 / copy / none"),
        "audio_codec" to str("extract_audio：copy（默认）/ mp3 / aac；transcode：aac（默认）/ mp3 / copy / none；compress_video 默认 aac"),
        "video_bitrate_kbps" to int("转码/压缩的视频码率 kbps：transcode 默认2000，compress_video 默认1000；越低文件越小，范围 100-50000"),
        "max_width" to int("转码/压缩时可选最大宽度像素（等比缩小，不放大）；copy/none 视频编码不支持"),
        "bitrate_kbps" to int("音频码率 kbps：抽音轨/转码默认192，压缩视频默认128；范围 16-512"),
        "time_seconds" to num("thumbnail 截取时间点（秒，默认 0）"),
        "width" to int("thumbnail 输出宽度像素（默认 640）"),
        "overwrite" to bool("输出已存在时是否覆盖（默认 false）"),
        "timeout_seconds" to int("FFmpeg 最长等待秒数（默认 300，范围 10-1800）")
    )

    override fun assess(input: JsonObject) =
        RiskAssessment(RiskLevel.HIGH, "处理音视频并写入输出文件")

    override suspend fun execute(input: JsonObject, ctx: ToolContext): ToolResult {
        val action = Args.str(input, "action")?.trim()?.lowercase(Locale.US).orEmpty()
        if (action !in setOf("info", "extract_audio", "transcode", "compress_video", "thumbnail")) {
            return ToolResult(false, "action 必须是 info / extract_audio / transcode / compress_video / thumbnail")
        }
        val rawInput = Args.str(input, "input")?.trim().orEmpty()
        val inputPath = FilePathPolicy.normalize(rawInput)
            ?: return ToolResult(false, "input 必须是以 / 开头的绝对路径。")
        allowFile(ctx, inputPath)?.let { return it }
        val rawOutput = Args.str(input, "output")?.trim().orEmpty()
        val outputPath = if (action == "info") null else {
            if (rawOutput.isEmpty()) return ToolResult(false, "缺少 output（info 以外必须提供输出文件路径）。")
            FilePathPolicy.normalize(rawOutput) ?: return ToolResult(false, "output 必须是以 / 开头的绝对路径。")
        }
        if (outputPath != null) {
            allowFile(ctx, outputPath)?.let { return it }
            outputBlockReason(outputPath)?.let { return ToolResult(false, it) }
        }

        val timeoutSeconds = (Args.int(input, "timeout_seconds") ?: 300).coerceIn(10, 1800)
        val overwrite = Args.bool(input, "overwrite") ?: false
        val videoBitrateKbps = (Args.int(input, "video_bitrate_kbps") ?: if (action == "compress_video") 1000 else 2000)
            .also { if (it !in 100..50000) return ToolResult(false, "video_bitrate_kbps 必须在 100-50000 之间。") }
        val maxWidth = Args.int(input, "max_width")?.also {
            if (it !in 64..7680) return ToolResult(false, "max_width 必须在 64-7680 之间。")
        }
        val bitrateKbps = (Args.int(input, "bitrate_kbps") ?: if (action == "compress_video") 128 else 192)
            .also { if (it !in 16..512) return ToolResult(false, "bitrate_kbps 必须在 16-512 之间。") }
        val timeSeconds = (Args.float(input, "time_seconds")?.toDouble() ?: 0.0)
        if (timeSeconds < 0 || timeSeconds > 86400) return ToolResult(false, "time_seconds 必须在 0-86400 之间。")
        val thumbWidth = Args.int(input, "width") ?: 640
        if (thumbWidth !in 64..4096) return ToolResult(false, "width 必须在 64-4096 之间。")
        val lowercaseInput = inputPath.lowercase(Locale.US)
        val outputExt = outputPath?.substringAfterLast('/')?.substringAfterLast('.', "")?.lowercase(Locale.US)
            ?.takeIf { it.isNotEmpty() && it.length <= 8 && it.all(Char::isLetterOrDigit) }
        if (outputPath != null && outputExt == null) {
            return ToolResult(false, "output 必须带一个 1-8 位字母数字扩展名（如 .mp4/.mp3/.jpg）。")
        }
        val videoCodec = Args.str(input, "video_codec")?.trim()?.lowercase(Locale.US)?.ifBlank { null }
            ?: if (action == "compress_video") "h264" else "h264"
        val audioCodecDefault = when (action) {
            "extract_audio" -> if (outputExt == "mp3") "mp3" else "copy"
            "compress_video" -> "aac"
            else -> "aac"
        }
        val audioCodec = Args.str(input, "audio_codec")?.trim()?.lowercase(Locale.US)?.ifBlank { null } ?: audioCodecDefault
        if (action == "extract_audio" && audioCodec !in setOf("copy", "mp3", "aac")) {
            return ToolResult(false, "extract_audio 的 audio_codec 只能是 copy / mp3 / aac。")
        }
        if (action in setOf("transcode", "compress_video") &&
            (videoCodec !in setOf("h264", "mpeg4", "copy", "none") || audioCodec !in setOf("aac", "mp3", "copy", "none"))
        ) {
            return ToolResult(false, "video_codec 或 audio_codec 不受支持。")
        }
        if (maxWidth != null && (videoCodec == "copy" || videoCodec == "none")) {
            return ToolResult(false, "video_codec=copy/none 时不能使用 max_width（无法缩放）。")
        }

        val shell = ctx.services.shellGateway
        val local = ctx.services.fileManager.localAccess
        if (!shell.available() && !local.canAccess(inputPath)) {
            return ToolResult(
                false,
                "无 Root/Shizuku Shell，且当前不能直接读取 $inputPath。请到“能力与授权 → 系统权限 → 所有文件访问”授权共享存储；" +
                    "App 自己的 files/cache 不需要该权限。"
            )
        }
        if (outputPath != null && !shell.available() && !local.canAccess(outputPath)) {
            return ToolResult(false, "无 Root/Shizuku Shell，且当前不能直接写入 $outputPath。请先授予“所有文件访问”权限。")
        }
        if (!workRoot.exists() && !workRoot.mkdirs()) return ToolResult(false, "无法创建 FFmpeg 临时目录。")
        val workDir = File(workRoot, "job-" + UUID.randomUUID())
        if (!workDir.mkdirs()) return ToolResult(false, "无法创建 FFmpeg 临时目录。")
        var usedLocalStage = false
        try {
            val inputExt = lowercaseInput.substringAfterLast('/').substringAfterLast('.', "")
                .takeIf { it.length in 1..8 && it.all(Char::isLetterOrDigit) }
            val stagedInput = File(workDir, if (inputExt != null) "input.$inputExt" else "input.bin")
            val inputCopy = copyStage(ctx, inputPath, stagedInput.absolutePath, timeoutSeconds)
            inputCopy.error?.let { return ToolResult(false, it) }
            usedLocalStage = usedLocalStage || inputCopy.local

            if (action == "info") {
                val info = withTimeoutOrNull(60_000L) {
                    withContext(Dispatchers.IO) { FFprobeKit.getMediaInformation(stagedInput.absolutePath) }
                } ?: return ToolResult(false, "读取媒体信息超时。")
                val media = info.mediaInformation
                if (media == null) {
                    return ToolResult(false, "无法读取媒体信息：${clipLogs(info.allLogsAsString ?: info.failStackTrace)}")
                }
                val sb = StringBuilder("媒体信息：$inputPath\n")
                sb.append("容器：").append(media.format ?: "未知").append('\n')
                sb.append("时长：").append(formatDurationSeconds(media.duration)).append('\n')
                sb.append("大小：").append(media.size?.toLongOrNull()?.let(::formatBytes) ?: media.size ?: "未知").append('\n')
                sb.append("总码率：").append(media.bitrate ?: "未知").append(" bps\n")
                media.streams.orEmpty().forEachIndexed { index, stream ->
                    val parts = mutableListOf<String>()
                    parts += stream.type?.let { "类型=$it" } ?: "类型=未知"
                    parts += stream.codec?.let { "编码=$it" } ?: ""
                    stream.width?.let { w -> stream.height?.let { h -> parts += "分辨率=${w}x$h" } }
                    stream.averageFrameRate?.let { parts += "帧率=$it" }
                    stream.sampleRate?.let { parts += "采样率=$it" }
                    stream.channelLayout?.let { parts += "声道=$it" }
                    sb.append("流#").append(index + 1).append("：").append(parts.filter { it.isNotEmpty() }.joinToString("，")).append('\n')
                }
                sb.append("输入：$inputPath")
                return ToolResult(true, sb.toString().trimEnd())
            }

            val target = outputPath!!
            val stagedOutput = File(workDir, "output.$outputExt")
            val existing = probeOutput(ctx, target, timeoutSeconds)
                ?: return ToolResult(false, "无法检查输出路径：$target")
            if (existing == "DIR") return ToolResult(false, "输出路径是一个目录：$target")
            if (existing == "FILE" && !overwrite) {
                return ToolResult(false, "输出文件已存在：$target。确认覆盖时请设置 overwrite=true。")
            }

            val options = FfmpegOptions(
                videoCodec = videoCodec,
                audioCodec = audioCodec,
                videoBitrateKbps = videoBitrateKbps,
                maxWidth = maxWidth,
                bitrateKbps = bitrateKbps,
                timeSeconds = timeSeconds,
                width = thumbWidth
            )
            val args = try {
                buildFfmpegArgs(action, stagedInput.absolutePath, stagedOutput.absolutePath, options)
            } catch (e: IllegalArgumentException) {
                return ToolResult(false, e.message ?: "FFmpeg 参数无效")
            }
            val run = runFfmpeg(args, timeoutSeconds)
            val session = run.session
            val code = session?.returnCode
            val logs = clipLogs(session?.allLogsAsString ?: session?.failStackTrace ?: run.error.orEmpty(), 2600)
            if (run.timedOut) {
                return ToolResult(false, "FFmpeg 超时（>${timeoutSeconds}s），已请求取消。\n${logs.takeLast(800)}")
            }
            if (run.error != null) {
                return ToolResult(false, "FFmpeg 执行失败：${run.error}\n${logs.takeLast(800)}")
            }
            if (code == null || !ReturnCode.isSuccess(code)) {
                return ToolResult(
                    false,
                    "FFmpeg 未成功（${code?.toString() ?: "无返回码"}）。\n" +
                        (if (ReturnCode.isCancel(code)) "操作被取消。\n" else "") + logs
                )
            }
            if (!stagedOutput.isFile || stagedOutput.length() <= 0L) {
                return ToolResult(false, "FFmpeg 返回成功但没有生成有效输出文件。\n${logs.takeLast(800)}")
            }
            val outputCopy = copyStage(ctx, stagedOutput.absolutePath, target, timeoutSeconds)
            outputCopy.error?.let { return ToolResult(false, it) }
            usedLocalStage = usedLocalStage || outputCopy.local
            val result = buildString {
                append("FFmpeg 完成（").append(action).append("）\n")
                append("输入：").append(inputPath).append('\n')
                append("输出：").append(target).append('\n')
                append("输出大小：").append(formatBytes(stagedOutput.length())).append('\n')
                if (usedLocalStage) append("文件读写：本地文件 API（无需 Root/Shizuku）\n")
                when (action) {
                    "extract_audio" -> append("音频：").append(audioCodec).append("；码率 ").append(bitrateKbps).append(" kbps")
                    "thumbnail" -> append("截取 ").append(formatSeconds(timeSeconds)).append(" 秒，宽 ").append(thumbWidth)
                    else -> append("视频：").append(videoCodec).append(" @ ").append(videoBitrateKbps)
                        .append(" kbps；音频：").append(audioCodec).append(" @ ").append(bitrateKbps).append(" kbps")
                }
                append('\n')
                val tail = logs.lines().takeLast(3).joinToString("\n").trim()
                if (tail.isNotEmpty()) append("日志尾部：\n").append(tail.take(700))
            }
            return ToolResult(true, result.trimEnd())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            return ToolResult(false, "FFmpeg 处理失败：${e.javaClass.simpleName}: ${e.message ?: "未知错误"}")
        } finally {
            runCatching { workDir.deleteRecursively() }
        }
    }

    private fun allowFile(ctx: ToolContext, path: String): ToolResult? {
        if (AccessPolicy.isFileAllowed(path, ctx.settings.fileWhitelist, ctx.settings.fileBlacklist)) return null
        return ToolResult(false, "已拒绝：路径 $path 不在文件白名单内或命中文件黑名单。请在设置 → 文件黑白名单中调整。")
    }

    private fun outputBlockReason(path: String): String? = when {
        path == "/" -> "不能写入根目录。"
        FilePathPolicy.isPseudoFs(path) -> "禁止写入 /dev、/proc、/sys 伪文件系统。"
        FilePathPolicy.isSelfDataPath(path) -> "不能通过媒体处理工具覆盖 AI控制台 自己的数据目录。"
        else -> null
    }

    private data class StageCopy(val error: String?, val local: Boolean)

    private suspend fun copyStage(
        ctx: ToolContext,
        source: String,
        destination: String,
        timeoutSeconds: Int
    ): StageCopy {
        val local = ctx.services.fileManager.localAccess
        if (local.canAccess(source) && local.canAccess(destination)) {
            local.copyFile(source, destination)?.let { return StageCopy(it, local = true) }
            return StageCopy(null, local = true)
        }
        if (!ctx.services.shellGateway.available()) {
            return StageCopy(
                "需要可用的 Root/Shizuku Shell，或为源/目标授予“所有文件访问”权限后使用本地文件 API：$source → $destination",
                local = false
            )
        }
        val qs = FilePathPolicy.shellQuote(source)
        val qd = FilePathPolicy.shellQuote(destination)
        val result = ctx.services.shellGateway.execute("cp -f $qs $qd", timeoutSeconds)
        if (result.timedOut) return StageCopy("复制文件超时：$source", local = false)
        if (result.exitCode != 0) {
            val detail = result.stderr.trim().ifBlank { result.stdout.trim() }.take(800)
            return StageCopy(
                "复制文件失败（${source} → ${destination}）：${detail.ifBlank { "退出码 ${result.exitCode}" }}",
                local = false
            )
        }
        // Root's cp may preserve restrictive source modes; make the staged input readable by the
        // app UID (FFmpeg runs in-process), and public outputs readable by the user's apps.
        runCatching {
            ctx.services.shellGateway.execute("chmod 644 $qd", 15)
        }
        return StageCopy(null, local = false)
    }

    private suspend fun copyStageWithShell(
        ctx: ToolContext,
        source: String,
        destination: String,
        timeoutSeconds: Int
    ): String? {
        val qs = FilePathPolicy.shellQuote(source)
        val qd = FilePathPolicy.shellQuote(destination)
        val result = ctx.services.shellGateway.execute("cp -f $qs $qd", timeoutSeconds)
        if (result.timedOut) return "复制文件超时：$source"
        if (result.exitCode != 0) {
            val detail = result.stderr.trim().ifBlank { result.stdout.trim() }.take(800)
            return "复制文件失败（${source} → $destination）：${detail.ifBlank { "退出码 ${result.exitCode}" }}"
        }
        // Root's cp may preserve restrictive source modes; make the staged input readable by the
        // app UID (FFmpeg runs in-process), and public outputs readable by the user's apps.
        runCatching {
            ctx.services.shellGateway.execute("chmod 644 $qd", 15)
        }
        return null
    }

    private suspend fun probeOutput(ctx: ToolContext, output: String, timeoutSeconds: Int): String? {
        val local = ctx.services.fileManager.localAccess
        if (local.canAccess(output)) return local.outputKind(output)
        if (!ctx.services.shellGateway.available()) return null
        val q = FilePathPolicy.shellQuote(output)
        val result = ctx.services.shellGateway.execute(
            "if [ -d $q ]; then echo DIR; elif [ -e $q ]; then echo FILE; else echo MISSING; fi",
            timeoutSeconds
        )
        if (result.timedOut || result.exitCode != 0) return null
        return result.stdout.trim().ifBlank { null }
    }

    private suspend fun runFfmpeg(args: List<String>, timeoutSeconds: Int): FfmpegRun {
        val deferred = CompletableDeferred<FFmpegSession>()
        val session = try {
            FFmpegKit.executeWithArgumentsAsync(
                args.toTypedArray(),
                FFmpegSessionCompleteCallback { completed ->
                    if (completed != null) deferred.complete(completed)
                    else deferred.completeExceptionally(IllegalStateException("FFmpeg 未返回会话"))
                }
            )
        } catch (e: Throwable) {
            return FfmpegRun(null, "${e.javaClass.simpleName}: ${e.message ?: "原生库不可用"}")
        }
        return try {
            val completed = withTimeout(timeoutSeconds * 1000L) { deferred.await() }
            FfmpegRun(completed, null)
        } catch (e: TimeoutCancellationException) {
            runCatching { session.cancel() }
            FfmpegRun(session, null, timedOut = true)
        } catch (e: CancellationException) {
            runCatching { session.cancel() }
            throw e
        }
    }

    private data class FfmpegRun(
        val session: FFmpegSession?,
        val error: String?,
        val timedOut: Boolean = false
    )

    private fun clipLogs(raw: String?, limit: Int = 2600): String {
        val text = raw.orEmpty().trim()
        return if (text.length <= limit) text else "…（前文已截断）\n" + text.takeLast(limit)
    }

    private fun formatDurationSeconds(raw: String?): String {
        val totalSeconds = raw?.toDoubleOrNull() ?: return raw?.takeIf { it.isNotBlank() } ?: "未知"
        if (totalSeconds <= 0) return "未知"
        return if (totalSeconds < 60) String.format(Locale.US, "%.2f 秒", totalSeconds)
        else String.format(Locale.US, "%d 分 %.1f 秒", (totalSeconds / 60).toInt(), totalSeconds % 60)
    }

    private fun formatBytes(bytes: Long): String = when {
        bytes >= 1_073_741_824L -> String.format(Locale.US, "%.2f GB", bytes / 1_073_741_824.0)
        bytes >= 1_048_576L -> String.format(Locale.US, "%.1f MB", bytes / 1_048_576.0)
        bytes >= 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> "$bytes B"
    }
}
