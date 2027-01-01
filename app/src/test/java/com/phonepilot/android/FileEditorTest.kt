package com.phonepilot.android

import com.phonepilot.android.files.FileOutcome
import com.phonepilot.android.ui.parseEditorHexOutcome
import com.phonepilot.android.ui.parseEditorReadOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class FileEditorTest {

    private fun textMessage(content: String): String =
        "文件：/sdcard/Download/a.txt\n" +
            "偏移：0；读取字节：${content.toByteArray().size}；编码：text\n" +
            "后端：Root\n" +
            "----- 内容开始 -----\n$content\n----- 内容结束 -----"

    @Test
    fun opensPlainTextWithoutChangingNewlines() {
        val content = "line 1\nline 2\n"
        val parsed = parseEditorReadOutcome(FileOutcome(true, textMessage(content)))
        assertEquals(content, parsed.text)
        assertNull(parsed.error)
    }

    @Test
    fun keepsContentThatContainsTheEndMarker() {
        val content = "a\n----- 内容结束 -----\nb"
        val parsed = parseEditorReadOutcome(FileOutcome(true, textMessage(content)))
        assertEquals(content, parsed.text)
    }

    @Test
    fun emptyFileOpensAsBlankEditor() {
        val parsed = parseEditorReadOutcome(
            FileOutcome(true, "文件：/sdcard/empty.txt\n偏移：0；读取到 0 字节（空文件，或偏移已超出文件末尾）。")
        )
        assertEquals("", parsed.text)
        assertNull(parsed.error)
    }

    @Test
    fun binaryAndOversizedFilesAreRejected() {
        val binary = FileOutcome(true, "文件：/data/x\n偏移：0；读取字节：4；编码：base64（检测到二进制内容）\n后端：Root")
        assertNotNull(parseEditorReadOutcome(binary).error)
        val tooBig = FileOutcome(true, textMessage("x") + "\n已达到本次读取上限；如需继续请使用 offset=524289。")
        assertNotNull(parseEditorReadOutcome(tooBig).error)
        val failed = FileOutcome(false, "文件不存在：/sdcard/nope")
        assertEquals("文件不存在：/sdcard/nope", parseEditorReadOutcome(failed).error)
    }

    @Test
    fun hexViewerReadsBase64PageIntoBytes() {
        val raw = byteArrayOf(0, 1, 127, -128, -1)
        val encoded = java.util.Base64.getEncoder().encodeToString(raw)
        val message = "文件：/sdcard/a.bin\n偏移：0；读取字节：5；编码：base64\n后端：Root\n" +
            "----- base64 内容开始 -----\n$encoded\n----- base64 内容结束 -----"
        val parsed = parseEditorHexOutcome(FileOutcome(true, message))
        assertFalse(parsed.bytes == null)
        org.junit.Assert.assertArrayEquals(raw, parsed.bytes)
    }

    @Test
    fun hexViewerEmptyFileAndOversizeAreHandled() {
        val empty = parseEditorHexOutcome(
            FileOutcome(true, "文件：/sdcard/empty.bin\n偏移：0；读取到 0 字节（空文件，或偏移已超出文件末尾）。")
        )
        assertEquals(0, empty.bytes?.size)
        val huge = parseEditorHexOutcome(FileOutcome(true, "x\n已达到本次读取上限；如需继续请使用 offset=524289。"))
        assertNotNull(huge.error)
    }
}
