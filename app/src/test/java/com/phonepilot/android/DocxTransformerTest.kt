package com.phonepilot.android

import com.phonepilot.android.docx.DocxTransformer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DocxTransformerTest {

    private fun sampleXml() = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
          <w:body>
            <w:p><w:pPr><w:jc w:val="center"/></w:pPr><w:r><w:rPr><w:rFonts w:ascii="Arial"/></w:rPr><w:t>目 录</w:t></w:r></w:p>
            <w:p><w:r><w:t>一、前言</w:t></w:r></w:p>
            <w:sectPr><w:pgSz w:w="11906"/></w:sectPr>
          </w:body>
        </w:document>
    """.trimIndent()

    @Test
    fun readsParagraphTextInOrder() {
        assertEquals(listOf("目 录", "一、前言"), DocxTransformer.readParagraphs(sampleXml()))
    }

    @Test
    fun replacesParagraphsButKeepsSectionPropertiesAndStyle() {
        val output = DocxTransformer.replaceBodyParagraphs(sampleXml(), listOf("新段落一", "新段落二"))
        assertTrue(output.contains("新段落一"))
        assertTrue(output.contains("新段落二"))
        assertFalse(output.contains("一、前言"))
        assertTrue(output.contains("sectPr"))
        assertTrue(output.contains("xml:space=\"preserve\""))
        assertEquals(listOf("新段落一", "新段落二"), DocxTransformer.readParagraphs(output))
    }
}
