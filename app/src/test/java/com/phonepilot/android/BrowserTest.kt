package com.phonepilot.android

import com.phonepilot.android.ui.BROWSER_HOME
import com.phonepilot.android.ui.normalizeBrowserAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BrowserTest {

    @Test
    fun emptyAddressDoesNothing() {
        assertNull(normalizeBrowserAddress("   "))
    }

    @Test
    fun fullHttpsUrlIsKept() {
        assertEquals("https://example.com/a?b=1#c", normalizeBrowserAddress(" https://example.com/a?b=1#c "))
        assertEquals(BROWSER_HOME, normalizeBrowserAddress(BROWSER_HOME))
    }

    @Test
    fun bareHostGetsHttpsAndHttpIsUpgraded() {
        assertEquals("https://example.com", normalizeBrowserAddress("example.com"))
        assertEquals("https://example.com/path", normalizeBrowserAddress("http://example.com/path"))
    }

    @Test
    fun loopbackHttpStaysAvailable() {
        assertEquals("http://localhost:8080/a", normalizeBrowserAddress("http://localhost:8080/a"))
        assertEquals("http://127.0.0.1:8000/", normalizeBrowserAddress("http://127.0.0.1:8000/"))
        assertEquals("http://localhost:8080", normalizeBrowserAddress("localhost:8080"))
    }

    @Test
    fun plainWordsSearchBaidu() {
        assertEquals(
            "https://www.baidu.com/s?wd=deepseek+%E6%95%99%E7%A8%8B",
            normalizeBrowserAddress("deepseek 教程")
        )
        assertEquals(
            "https://www.baidu.com/s?wd=hello",
            normalizeBrowserAddress("hello")
        )
    }
}
