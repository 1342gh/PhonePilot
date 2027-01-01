package com.phonepilot.android

import com.phonepilot.android.web.WebSearchParser
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Base64

class WebSearchParserTest {

    @Test
    fun parsesBingTitleLinkAndSnippet() {
        val html = """
            <ol id="b_results">
              <li class="b_algo" data-id="x"><div class="b_algoheader"><a href="https://example.com/a" h="ID"><h2><strong>示例</strong> 标题</h2></a></div><div class="b_caption"><p class="b_lineclamp3">第一段 &amp; 摘要</p></div></li>
              <li class="b_algo"><div class="b_algoheader"><a href="https://example.com/b"><h2>第二条</h2></a></div><p>第二段摘要</p></li>
            </ol>
        """.trimIndent()
        val results = WebSearchParser.parse(html, 5)
        assertEquals(2, results.size)
        assertEquals("示例 标题", results[0].title)
        assertEquals("https://example.com/a", results[0].url)
        assertEquals("第一段 & 摘要", results[0].snippet)
        assertEquals("第二条", results[1].title)
        assertEquals("https://example.com/b", results[1].url)
        assertEquals("第二段摘要", results[1].snippet)
    }

    @Test
    fun decodesBingRedirectAndHtmlEntities() {
        val target = "https://example.com/中文?q=1&x=2"
        val encoded = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(target.toByteArray(Charsets.UTF_8))
        val html = """
            <li class="b_algo"><div class="b_algoheader"><a href="https://www.bing.com/ck/a?!&amp;&amp;p=abc&amp;u=a1$encoded&amp;ntb=1"><h2>&#x4E2D;&#25991;标题</h2></a></div><p>a&#38;b</p></li>
        """.trimIndent()
        val results = WebSearchParser.parse(html, 1)
        assertEquals(1, results.size)
        assertEquals(target, results[0].url)
        assertEquals("中文标题", results[0].title)
        assertEquals("a&b", results[0].snippet)
    }

    @Test
    fun respectsLimitAndIgnoresNonResultBlocks() {
        val one = """<li class="b_algo"><a href="https://x.test"><h2>X</h2></a><p>S</p></li>"""
        val html = "<ol>$one$one$one</ol>"
        assertEquals(2, WebSearchParser.parse(html, 2).size)
        assertEquals(0, WebSearchParser.parse("<html>no results</html>").size)
    }
}
