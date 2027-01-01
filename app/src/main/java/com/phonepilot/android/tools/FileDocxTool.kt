package com.phonepilot.android.tools

import com.phonepilot.android.docx.DocxTransformer
import com.phonepilot.android.files.FileManager
import com.phonepilot.android.files.FileOutcome
import com.phonepilot.android.files.FilePathPolicy
import com.phonepilot.android.policy.AccessPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Reads a .docx as plain paragraphs, or replaces the body paragraphs of a template .docx with
 * plain text (inline or from a text file) and writes a new .docx. This removes the need for the
 * model to hand-assemble OOXML with shell commands, which is where the agent looped.
 */
class FileDocxTool(private val workRoot: File) : Tool {
    override val name = "file_docx"
    override val description =
        "读取 .docx 的正文文本；或用纯文本段落替换模板 .docx 的正文并另存为新 .docx（保留模板第一段的段落/字符样式和页面设置）。" +
            " action=read 只读；action=set_body 需要 path、output，以及 content 或 text_path 二选一。"
    override val parameters = Schemas.obj(
        "action" to Schemas.str("read 或 set_body"),
        "path" to Schemas.str("输入 .docx 的绝对路径（read 与 set_body 都需要）"),
        "output" to Schemas.str("set_body 的输出 .docx 绝对路径"),
        "content" to Schemas.str("set_body 的正文文本，换行分隔段落；与 text_path 二选一"),
        "text_path" to Schemas.str("set_body 的正文纯文本文件绝对路径；与 content 二选一"),
        required = listOf("action", "path")
    )

    override fun assess(input: JsonObject): RiskAssessment = when (Args.str(input, "action")) {
        "read" -> RiskAssessment(RiskLevel.OBSERVE, "只读读取 docx 正文")
        "set_body" -> RiskAssessment(RiskLevel.HIGH, "写入/生成 docx 文件")
        else -> RiskAssessment(RiskLevel.HIGH, "未知 docx 操作")
    }

    override suspend fun execute(input: JsonObject, ctx: ToolContext): ToolResult =
        withContext(Dispatchers.IO) {
            when (Args.str(input, "action")) {
                "read" -> readDocx(input, ctx)
                "set_body" -> setBody(input, ctx)
                else -> ToolResult(false, "action 只能是 read 或 set_body")
            }
        }

    private suspend fun readDocx(input: JsonObject, ctx: ToolContext): ToolResult {
        val path = Args.str(input, "path").orEmpty()
        deny(ctx, path)?.let { return it }
        val staged = stage(ctx, path, ".docx")
        val result = try {
            val error = staged.second
            if (error != null) {
                ToolResult(false, error)
            } else {
                val xml = readZipEntry(staged.first!!, "word/document.xml")
                if (xml == null) {
                    ToolResult(false, "不是有效的 .docx：缺少 word/document.xml")
                } else {
                    val paragraphs = DocxTransformer.readParagraphs(xml)
                    if (paragraphs.isEmpty()) {
                        ToolResult(true, "正文为空：$path")
                    } else {
                        ToolResult(
                            true,
                            "共 ${paragraphs.size} 段：\n" +
                                paragraphs.mapIndexed { i, text -> "${i + 1}: $text" }.joinToString("\n")
                        )
                    }
                }
            }
        } catch (e: Exception) {
            ToolResult(false, "读取 docx 失败：${e.message}")
        } finally {
            staged.first?.delete()
        }
        return result
    }

    private suspend fun setBody(input: JsonObject, ctx: ToolContext): ToolResult {
        val path = Args.str(input, "path").orEmpty()
        val output = Args.str(input, "output").orEmpty()
        val inline = Args.str(input, "content")
        val textPath = Args.str(input, "text_path")
        deny(ctx, path, output)?.let { return it }
        if (output.isBlank()) return ToolResult(false, "set_body 需要 output 输出路径")
        if ((inline == null) == (textPath == null)) {
            return ToolResult(false, "content 与 text_path 只能提供一个")
        }

        val stagedInput = stage(ctx, path, ".docx")
        val stagedText = textPath?.let { stage(ctx, it, ".txt") }
        val inputFile = stagedInput.first
        val textFile = stagedText?.first
        val result = try {
            val inputError = stagedInput.second
            if (inputError != null) {
                ToolResult(false, inputError)
            } else {
                val textError = stagedText?.second
                if (textError != null) {
                    ToolResult(false, textError)
                } else {
                    val paragraphs = when {
                        inline != null -> inline.normalizeLines()
                        textFile != null -> textFile.readText(Charsets.UTF_8).normalizeLines()
                        else -> emptyList()
                    }
                    if (paragraphs.isEmpty()) {
                        ToolResult(false, "正文为空，未生成 docx")
                    } else if (paragraphs.size > 4000) {
                        ToolResult(false, "段落数超过 4000，请拆分或确认输入")
                    } else {
                        val xml = readZipEntry(inputFile!!, "word/document.xml")
                        if (xml == null) {
                            ToolResult(false, "不是有效的 .docx：缺少 word/document.xml")
                        } else {
                            val replaced = DocxTransformer.replaceBodyParagraphs(xml, paragraphs)
                            if (replaced.isBlank()) {
                                ToolResult(false, "处理 word/document.xml 失败")
                            } else {
                                val stagedOutput = File(workRoot, "docx-out-${UUID.randomUUID().toString().replace("-", "")}.docx")
                                writeDocxZip(inputFile, stagedOutput, replaced)
                                val bytes = stagedOutput.readBytes()
                                val outcome = writeBytes(ctx, output, bytes)
                                stagedOutput.delete()
                                if (outcome.ok) {
                                    ToolResult(true, "已生成 ${bytes.size} 字节、${paragraphs.size} 段：$output")
                                } else {
                                    ToolResult(false, outcome.message)
                                }
                            }
                        }
                    }
                }
            }
        } catch (e: Exception) {
            ToolResult(false, "生成 docx 失败：${e.message}")
        } finally {
            stagedInput.first?.delete()
            stagedText?.first?.delete()
        }
        return result
    }

    private suspend fun stage(ctx: ToolContext, rawPath: String, suffix: String): Pair<File?, String?> {
        val normalized = FilePathPolicy.normalize(rawPath)
        if (normalized == null || !normalized.startsWith("/")) {
            return null to "路径必须是以 / 开头的绝对路径"
        }
        workRoot.mkdirs()
        val dest = File(workRoot, "docx-${UUID.randomUUID().toString().replace("-", "")}$suffix")
        val error = ctx.services.fileManager.stageFileToCache(rawPath, dest, timeout(ctx))
        return if (error == null) dest to null else null to error
    }

    private fun timeout(ctx: ToolContext): Int = maxOf(30, ctx.settings.shellTimeoutSeconds)

    private suspend fun writeBytes(ctx: ToolContext, rawPath: String, bytes: ByteArray): FileOutcome {
        val fileManager = ctx.services.fileManager
        val timeout = timeout(ctx)
        if (bytes.isEmpty()) return fileManager.write(rawPath, bytes, false, true, timeout)
        var offset = 0
        while (offset < bytes.size) {
            val end = minOf(offset + FileManager.MAX_WRITE_BYTES, bytes.size)
            val result = fileManager.write(
                rawPath, bytes.copyOfRange(offset, end), append = offset > 0,
                createParents = true, timeoutSeconds = timeout
            )
            if (!result.ok) return result
            offset = end
        }
        return FileOutcome(true, "已写入 ${bytes.size} 字节")
    }

    private fun deny(ctx: ToolContext, vararg paths: String): ToolResult? {
        val denied = paths.firstOrNull {
            !AccessPolicy.isFileAllowed(it, ctx.settings.fileWhitelist, ctx.settings.fileBlacklist)
        } ?: return null
        return ToolResult(false, "已拒绝：路径 $denied 不在文件白名单内或命中文件黑名单。请在设置 → 文件黑白名单中调整。")
    }

    private fun readZipEntry(file: File, entryName: String): String? =
        ZipInputStream(FileInputStream(file)).use { zip ->
            var result: String? = null
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.name == entryName) {
                    result = zip.readBytes().toString(Charsets.UTF_8)
                    break
                }
            }
            result
        }

    private fun writeDocxZip(input: File, output: File, newDocumentXml: String) {
        ZipInputStream(FileInputStream(input)).use { zipIn ->
            ZipOutputStream(FileOutputStream(output)).use { zipOut ->
                while (true) {
                    val entry = zipIn.nextEntry ?: break
                    zipOut.putNextEntry(ZipEntry(entry.name))
                    if (entry.name == "word/document.xml") {
                        zipOut.write(newDocumentXml.toByteArray(Charsets.UTF_8))
                    } else {
                        zipIn.copyTo(zipOut)
                    }
                    zipOut.closeEntry()
                }
            }
        }
    }

    private fun String.normalizeLines(): List<String> = replace("\r\n", "\n").replace('\r', '\n').split('\n')
}
