package com.phonepilot.android.web

import java.net.URLDecoder
import java.util.Base64

data class WebSearchResult(val title: String, val url: String, val snippet: String)

/** Small dependency-free parser for Bing's mobile/desktop HTML result list. */
object WebSearchParser {
    private val resultStart = Regex("""<li[^>]*class="[^"]*\bb_algo\b[^"]*"[^>]*>""")
    private val h2 = Regex("""<h2[^>]*>(.*?)</h2>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val titleLink = Regex(
        """<a[^>]*href="([^"]+)"[^>]*>\s*<h2""",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
    )
    private val fallbackLink = Regex("""href="(https?://[^"]+)"""", RegexOption.IGNORE_CASE)
    private val paragraph = Regex("""<p[^>]*>(.*?)</p>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val tags = Regex("""<[^>]+>""")
    private val numericEntity = Regex("""&#(x?[0-9a-fA-F]+);""")

    fun parse(html: String, limit: Int = 5): List<WebSearchResult> {
        val starts = resultStart.findAll(html).map { it.range.last + 1 }.toList()
        val out = mutableListOf<WebSearchResult>()
        for (i in starts.indices) {
            if (out.size >= limit) break
            val end = if (i + 1 < starts.size) starts[i + 1] else html.length
            val rawBlock = html.substring(starts[i], end)
            val block = rawBlock.substringBefore("</li>", rawBlock)
            val titleHtml = h2.find(block)?.groupValues?.getOrNull(1) ?: continue
            val title = clean(titleHtml)
            if (title.isBlank()) continue
            val rawLink = titleLink.find(block)?.groupValues?.getOrNull(1)
                ?: fallbackLink.find(block)?.groupValues?.getOrNull(1)
                ?: continue
            val url = normalizeBingUrl(unescape(rawLink))
            val snippetHtml = paragraph.find(block)?.groupValues?.getOrNull(1).orEmpty()
            val snippet = clean(snippetHtml)
            if (url.isNotBlank()) out += WebSearchResult(title, url, snippet)
        }
        return out
    }

    private fun clean(html: String): String =
        unescape(tags.replace(html, " ")).replace(Regex("\\s+"), " ").trim()

    private fun normalizeBingUrl(url: String): String {
        if (!url.contains("bing.com/ck/a") && !url.contains("/ck/a?")) return url
        val encoded = Regex("[?&]u=a1([^&]+)").find(url)?.groupValues?.getOrNull(1) ?: return url
        return runCatching {
            val padded = encoded + "=".repeat((4 - encoded.length % 4) % 4)
            Base64.getUrlDecoder().decode(padded).toString(Charsets.UTF_8)
        }.getOrElse {
            runCatching { URLDecoder.decode(encoded, "UTF-8") }.getOrDefault(url)
        }
    }

    internal fun unescape(text: String): String {
        var out = text
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&nbsp;", " ")
            .replace("&middot;", "·")
            .replace("&hellip;", "…")
            .replace("&mdash;", "—")
            .replace("&ndash;", "–")
            .replace("&rsquo;", "’")
            .replace("&lsquo;", "‘")
            .replace("&ldquo;", "“")
            .replace("&rdquo;", "”")
        out = numericEntity.replace(out) { m ->
            val raw = m.groupValues[1]
            val code = runCatching {
                if (raw.startsWith("x", ignoreCase = true)) raw.substring(1).toInt(16) else raw.toInt()
            }.getOrNull()
            if (code != null && Character.isValidCodePoint(code)) String(Character.toChars(code)) else m.value
        }
        return out
    }
}
