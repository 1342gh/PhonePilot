package com.phonepilot.android.tools

import com.phonepilot.android.policy.AccessPolicy
import com.phonepilot.android.web.WebSearchParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.URLEncoder
import java.util.UUID

private const val WEB_USER_AGENT =
    "Mozilla/5.0 (Linux; Android 15; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"
private const val MAX_WEB_DOWNLOAD_BYTES = 200L * 1024 * 1024

class WebSearchTool(private val http: OkHttpClient) : Tool {
    override val name = "web_search"
    override val description =
        "联网搜索网页。使用必应（cn.bing.com）返回标题、链接和摘要。query 为搜索词，count 为返回条数（1-10，默认 5）。" +
            "结果只用于获取资料；需要下载文件时用 web_download。"
    override val parameters = Schemas.obj(
        "query" to Schemas.str("搜索关键词"),
        "count" to Schemas.int("返回结果条数，1-10，默认 5"),
        required = listOf("query")
    )

    override fun assess(input: JsonObject) = RiskAssessment(RiskLevel.OBSERVE, "联网搜索公开网页")

    override suspend fun execute(input: JsonObject, ctx: ToolContext): ToolResult = withContext(Dispatchers.IO) {
        val query = Args.str(input, "query")?.trim().orEmpty()
        if (query.isEmpty()) return@withContext ToolResult(false, "缺少 query")
        val count = (Args.int(input, "count") ?: 5).coerceIn(1, 10)
        val encoded = URLEncoder.encode(query, "UTF-8")
        val url = "https://cn.bing.com/search?q=$encoded&setlang=zh-CN&count=$count"
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", WEB_USER_AGENT)
            .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
            .header("Accept", "text/html,application/xhtml+xml")
            .get()
            .build()
        val html = try {
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext ToolResult(false, "联网搜索失败：HTTP ${response.code} ${response.message}")
                }
                response.body?.string().orEmpty()
            }
        } catch (e: Exception) {
            return@withContext ToolResult(false, "联网搜索失败：${e.javaClass.simpleName}: ${e.message}")
        }
        val results = WebSearchParser.parse(html, count)
        if (results.isEmpty()) {
            return@withContext ToolResult(false, "没有解析到搜索结果（可能被搜索站验证页拦截，或关键词没有结果）。")
        }
        val message = buildString {
            append("Bing 搜索结果（${results.size} 条）：")
            results.forEachIndexed { index, r ->
                append("\n\n").append(index + 1).append(". ").append(r.title)
                append("\n   ").append(r.url)
                if (r.snippet.isNotBlank()) append("\n   ").append(r.snippet)
            }
        }
        ToolResult(true, message)
    }
}

class WebDownloadTool(
    private val http: OkHttpClient,
    private val workRoot: File
) : Tool {
    override val name = "web_download"
    override val description =
        "从 http/https 链接下载文件到本机绝对路径（最大 200 MB）。url 为下载地址，output 为保存的完整路径（含文件名）；" +
            "目标已存在时需 overwrite=true。下载通过 App 网络请求完成，不依赖 Root/Shizuku；文件路径受文件黑白名单约束。"
    override val parameters = Schemas.obj(
        "url" to Schemas.str("http/https 下载地址"),
        "output" to Schemas.str("保存的绝对路径（含文件名），例如 /sdcard/Download/a.apk"),
        "overwrite" to Schemas.bool("目标文件已存在时是否覆盖，默认 false"),
        required = listOf("url", "output")
    )

    override fun assess(input: JsonObject) = RiskAssessment(RiskLevel.HIGH, "联网下载并写入本地文件")

    override suspend fun execute(input: JsonObject, ctx: ToolContext): ToolResult = withContext(Dispatchers.IO) {
        val url = Args.str(input, "url")?.trim().orEmpty()
        val output = Args.str(input, "output")?.trim().orEmpty()
        if (url.isEmpty() || output.isEmpty()) return@withContext ToolResult(false, "需要 url 和 output")
        val scheme = runCatching { java.net.URI(url).scheme?.lowercase() }.getOrNull()
        if (scheme != "http" && scheme != "https") return@withContext ToolResult(false, "只支持 http/https 下载地址")
        if (!AccessPolicy.isFileAllowed(output, ctx.settings.fileWhitelist, ctx.settings.fileBlacklist)) {
            return@withContext ToolResult(false, "已拒绝：输出路径不在文件白名单内或命中文件黑名单。")
        }
        val overwrite = Args.bool(input, "overwrite") ?: false
        workRoot.mkdirs()
        val temp = File(workRoot, "download-${UUID.randomUUID().toString().replace("-", "")}.tmp")
        val downloaded = try {
            downloadToFile(url, temp)
        } catch (e: Exception) {
            temp.delete()
            return@withContext ToolResult(false, "下载失败：${e.javaClass.simpleName}: ${e.message}")
        }
        if (!downloaded.ok) {
            temp.delete()
            return@withContext ToolResult(false, downloaded.message)
        }
        val copy = try {
            ctx.services.fileManager.copy(
                temp.absolutePath,
                output,
                recursive = false,
                overwrite = overwrite,
                createParents = true,
                timeoutSeconds = maxOf(60, ctx.settings.shellTimeoutSeconds)
            )
        } finally {
            temp.delete()
        }
        if (!copy.ok) return@withContext ToolResult(false, copy.message)
        ToolResult(
            true,
            "已下载 ${downloaded.bytes} 字节 → $output\n类型：${downloaded.contentType.ifBlank { "未知" }}\n最终地址：${downloaded.finalUrl}"
        )
    }

    private data class DownloadOutcome(
        val ok: Boolean,
        val message: String = "",
        val bytes: Long = 0,
        val contentType: String = "",
        val finalUrl: String = ""
    )

    private fun downloadToFile(url: String, temp: File): DownloadOutcome {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", WEB_USER_AGENT)
            .header("Accept", "*/*")
            .get()
            .build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                return DownloadOutcome(false, "下载失败：HTTP ${response.code} ${response.message}")
            }
            val body = response.body ?: return DownloadOutcome(false, "下载失败：响应为空")
            val declared = body.contentLength()
            if (declared > MAX_WEB_DOWNLOAD_BYTES) {
                return DownloadOutcome(false, "文件过大：${declared} 字节，超过 200 MB 上限")
            }
            var total = 0L
            val buffer = ByteArray(64 * 1024)
            body.byteStream().use { input ->
                temp.outputStream().use { output ->
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        total += n
                        if (total > MAX_WEB_DOWNLOAD_BYTES) {
                            return DownloadOutcome(false, "文件超过 200 MB 上限，已中止下载")
                        }
                        output.write(buffer, 0, n)
                    }
                }
            }
            return DownloadOutcome(
                true,
                bytes = total,
                contentType = body.contentType()?.toString().orEmpty(),
                finalUrl = response.request.url.toString()
            )
        }
    }
}
