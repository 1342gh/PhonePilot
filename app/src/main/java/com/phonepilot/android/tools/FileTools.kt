package com.phonepilot.android.tools

import com.phonepilot.android.files.FileManager
import com.phonepilot.android.files.FileOutcome
import com.phonepilot.android.policy.AccessPolicy
import com.phonepilot.android.tools.Schemas.bool
import com.phonepilot.android.tools.Schemas.int
import com.phonepilot.android.tools.Schemas.obj
import com.phonepilot.android.tools.Schemas.str
import kotlinx.serialization.json.JsonObject
import java.util.Base64

private fun FileOutcome.toToolResult(): ToolResult = ToolResult(ok, message)

/** Returns a policy rejection when any path is outside the file whitelist or hits the blacklist. */
private fun filePolicyDenial(ctx: ToolContext, vararg paths: String): ToolResult? {
    val denied = paths.firstOrNull {
        !AccessPolicy.isFileAllowed(it, ctx.settings.fileWhitelist, ctx.settings.fileBlacklist)
    } ?: return null
    return ToolResult(false, "已拒绝：路径 $denied 不在文件白名单内或命中文件黑名单。请在设置 → 文件黑白名单中调整。")
}

class FileListTool : Tool {
    override val name = "file_list"
    override val description = "列出目录内容（ls -lA，含隐藏文件）；需要绝对路径。通过自动选择的 Shell 后端访问。"
    override val parameters = obj("path" to str("绝对路径，例如 /sdcard/Download"))

    override fun assess(input: JsonObject) = RiskAssessment(RiskLevel.OBSERVE, "只读列目录")

    override suspend fun execute(input: JsonObject, ctx: ToolContext): ToolResult {
        val path = Args.str(input, "path") ?: return ToolResult(false, "缺少 path")
        filePolicyDenial(ctx, path)?.let { return it }
        return ctx.services.fileManager.list(path, ctx.settings.shellTimeoutSeconds).toToolResult()
    }
}

class FileStatTool : Tool {
    override val name = "file_stat"
    override val description = "查看路径的类型、权限、所有者和大小（ls -ld）；需要绝对路径。"
    override val parameters = obj("path" to str("绝对路径"))

    override fun assess(input: JsonObject) = RiskAssessment(RiskLevel.OBSERVE, "只读查看文件属性")

    override suspend fun execute(input: JsonObject, ctx: ToolContext): ToolResult {
        val path = Args.str(input, "path") ?: return ToolResult(false, "缺少 path")
        filePolicyDenial(ctx, path)?.let { return it }
        return ctx.services.fileManager.stat(path, ctx.settings.shellTimeoutSeconds).toToolResult()
    }
}

class FileReadTool : Tool {
    override val name = "file_read"
    override val description = "读取文件的字节内容。默认按 UTF-8 返回文本；检测到二进制时返回 base64。默认读取 32KB，单次上限默认 128KB、可在设置→高级设置改为 1-4096KB（4MB），可用 offset 分段读取。大文件读取会占用大量模型上下文，建议分段。"
    override val parameters = obj(
        "path" to str("绝对路径"),
        "offset" to int("起始字节偏移，默认 0"),
        "length" to int("读取字节数，默认 32768；超过设置里的单次读取上限时会被截到该上限"),
        "encoding" to str("auto（默认）/ text / base64")
    )

    override fun assess(input: JsonObject) = RiskAssessment(RiskLevel.OBSERVE, "只读读取文件")

    override suspend fun execute(input: JsonObject, ctx: ToolContext): ToolResult {
        val path = Args.str(input, "path") ?: return ToolResult(false, "缺少 path")
        filePolicyDenial(ctx, path)?.let { return it }
        val offset = (Args.int(input, "offset") ?: 0).coerceAtLeast(0)
        val maxRead = ctx.settings.fileReadMaxBytes
            .coerceIn(1024, FileManager.MAX_READ_BYTES)
        val length = (Args.int(input, "length") ?: minOf(FileManager.DEFAULT_READ_BYTES, maxRead))
            .coerceIn(1, maxRead)
        val encoding = Args.str(input, "encoding") ?: "auto"
        return ctx.services.fileManager.read(path, offset, length, encoding, ctx.settings.shellTimeoutSeconds)
            .toToolResult()
    }
}

class FileWriteTool : Tool {
    override val name = "file_write"
    override val description = "写入或追加文本/二进制文件（会创建父目录；单次最多 48KB）。完全权限可用，只读权限会被阻止。用 content 或 content_base64 二选一。"
    override val parameters = obj(
        "path" to str("绝对路径"),
        "content" to str("UTF-8 文本内容（与 content_base64 二选一）"),
        "content_base64" to str("base64 编码的字节内容（与 content 二选一）"),
        "append" to bool("true 追加，false（默认）覆盖写入"),
        "create_parents" to bool("是否自动创建父目录，默认 true")
    )

    override fun assess(input: JsonObject) = RiskAssessment(RiskLevel.HIGH, "写入/追加文件")

    override suspend fun execute(input: JsonObject, ctx: ToolContext): ToolResult {
        val path = Args.str(input, "path") ?: return ToolResult(false, "缺少 path")
        filePolicyDenial(ctx, path)?.let { return it }
        val content = Args.str(input, "content")
        val contentBase64 = Args.str(input, "content_base64")
        if (content != null && contentBase64 != null) {
            return ToolResult(false, "content 和 content_base64 只能提供一个")
        }
        if (content == null && contentBase64 == null) {
            return ToolResult(false, "需要 content 或 content_base64")
        }
        val bytes = if (content != null) {
            content.toByteArray(Charsets.UTF_8)
        } else {
            try {
                Base64.getMimeDecoder().decode(contentBase64)
            } catch (e: IllegalArgumentException) {
                return ToolResult(false, "content_base64 不是有效的 base64：${e.message}")
            }
        }
        val append = Args.bool(input, "append") ?: false
        val createParents = Args.bool(input, "create_parents") ?: true
        return ctx.services.fileManager.write(path, bytes, append, createParents, ctx.settings.shellTimeoutSeconds)
            .toToolResult()
    }
}

class FileMkdirTool : Tool {
    override val name = "file_mkdir"
    override val description = "创建目录（mkdir -p，自动创建父目录）。完全权限可用。"
    override val parameters = obj("path" to str("绝对路径"))

    override fun assess(input: JsonObject) = RiskAssessment(RiskLevel.HIGH, "创建目录")

    override suspend fun execute(input: JsonObject, ctx: ToolContext): ToolResult {
        val path = Args.str(input, "path") ?: return ToolResult(false, "缺少 path")
        filePolicyDenial(ctx, path)?.let { return it }
        return ctx.services.fileManager.mkdir(path, ctx.settings.shellTimeoutSeconds).toToolResult()
    }
}

class FileDeleteTool : Tool {
    override val name = "file_delete"
    override val description = "删除文件或目录。目录必须明确传 recursive=true；关键系统路径会拒绝。完全权限可用。"
    override val parameters = obj(
        "path" to str("绝对路径"),
        "recursive" to bool("是否递归删除目录内容，默认 false")
    )

    override fun assess(input: JsonObject) = RiskAssessment(RiskLevel.HIGH, "删除文件或目录")

    override suspend fun execute(input: JsonObject, ctx: ToolContext): ToolResult {
        val path = Args.str(input, "path") ?: return ToolResult(false, "缺少 path")
        filePolicyDenial(ctx, path)?.let { return it }
        val recursive = Args.bool(input, "recursive") ?: false
        return ctx.services.fileManager.delete(path, recursive, ctx.settings.shellTimeoutSeconds).toToolResult()
    }
}

class FileMoveTool : Tool {
    override val name = "file_move"
    override val description = "移动或重命名文件/目录。目标已存在时需 overwrite=true；目标不能是已存在的目录。完全权限可用。"
    override val parameters = obj(
        "source" to str("源绝对路径"),
        "destination" to str("目标绝对路径"),
        "overwrite" to bool("目标已存在时是否覆盖，默认 false"),
        "create_parents" to bool("是否自动创建目标父目录，默认 true")
    )

    override fun assess(input: JsonObject) = RiskAssessment(RiskLevel.HIGH, "移动或重命名文件")

    override suspend fun execute(input: JsonObject, ctx: ToolContext): ToolResult {
        val source = Args.str(input, "source") ?: return ToolResult(false, "缺少 source")
        val destination = Args.str(input, "destination") ?: return ToolResult(false, "缺少 destination")
        filePolicyDenial(ctx, source, destination)?.let { return it }
        val overwrite = Args.bool(input, "overwrite") ?: false
        val createParents = Args.bool(input, "create_parents") ?: true
        return ctx.services.fileManager.move(
            source, destination, overwrite, createParents, ctx.settings.shellTimeoutSeconds
        ).toToolResult()
    }
}

class FileCopyTool : Tool {
    override val name = "file_copy"
    override val description = "复制文件或目录。复制目录需 recursive=true；目标已存在时需 overwrite=true。完全权限可用。"
    override val parameters = obj(
        "source" to str("源绝对路径"),
        "destination" to str("目标绝对路径"),
        "recursive" to bool("是否递归复制目录，默认 false"),
        "overwrite" to bool("目标已存在时是否覆盖，默认 false"),
        "create_parents" to bool("是否自动创建目标父目录，默认 true")
    )

    override fun assess(input: JsonObject) = RiskAssessment(RiskLevel.HIGH, "复制文件或目录")

    override suspend fun execute(input: JsonObject, ctx: ToolContext): ToolResult {
        val source = Args.str(input, "source") ?: return ToolResult(false, "缺少 source")
        val destination = Args.str(input, "destination") ?: return ToolResult(false, "缺少 destination")
        filePolicyDenial(ctx, source, destination)?.let { return it }
        val recursive = Args.bool(input, "recursive") ?: false
        val overwrite = Args.bool(input, "overwrite") ?: false
        val createParents = Args.bool(input, "create_parents") ?: true
        return ctx.services.fileManager.copy(
            source, destination, recursive, overwrite, createParents, ctx.settings.shellTimeoutSeconds
        ).toToolResult()
    }
}
