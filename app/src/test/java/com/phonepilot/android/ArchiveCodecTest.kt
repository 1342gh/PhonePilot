package com.phonepilot.android

import com.phonepilot.android.tools.FileArchiveTool
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.file.Files

class ArchiveCodecTest {
    private lateinit var root: File
    private val tool = FileArchiveTool()

    @Before
    fun setUp() {
        root = Files.createTempDirectory("pp-archive-test").toFile()
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    private fun sourceDir(): File {
        val src = File(root, "source").apply { mkdirs() }
        File(src, "a.txt").writeText("hello archive")
        File(src, "sub").mkdirs()
        File(src, "sub/b.txt").writeText("nested")
        File(src, "docs").mkdirs()
        File(src, "docs/中文.txt").writeText("中文测试")
        return src
    }

    private fun roundTrip(archiveName: String) {
        val src = sourceDir()
        val archive = File(root, archiveName)
        val format = tool.archiveOutputKind(archiveName)!!
        val wrote = tool.writeArchive(src, archive, format)
        assertNull(wrote.error)
        assertTrue(archive.length() > 0)
        FileInputStream(archive).use { input ->
            tool.openArchive(input).use { stream ->
                val scan = tool.collectEntries(stream)
                assertNull(scan.error)
                assertTrue(scan.entries.any { it.name == "a.txt" })
                assertTrue(scan.entries.any { it.name == "sub/b.txt" })
                assertTrue(scan.entries.any { it.name == "docs/中文.txt" })
            }
        }
        val out = File(root, "out-$archiveName").apply { mkdirs() }
        FileInputStream(archive).use { input ->
            tool.openArchive(input).use { stream ->
                val scan = tool.extractEntries(stream, out)
                assertNull(scan.error)
                assertTrue(scan.count >= 3)
            }
        }
        assertEquals("hello archive", File(out, "a.txt").readText())
        assertEquals("nested", File(out, "sub/b.txt").readText())
        assertEquals("中文测试", File(out, "docs/中文.txt").readText())
    }

    @Test
    fun zipRoundTrip() = roundTrip("sample.zip")

    @Test
    fun tarGzRoundTrip() = roundTrip("sample.tar.gz")

    @Test
    fun cpioRoundTrip() = roundTrip("sample.cpio")

    @Test
    fun zipSlipEntryIsSkipped() {
        val zip = File(root, "evil.zip")
        ZipArchiveOutputStream(FileOutputStream(zip)).use { out ->
            val entry = org.apache.commons.compress.archivers.zip.ZipArchiveEntry("../evil.txt")
            out.putArchiveEntry(entry)
            out.write("evil".toByteArray())
            out.closeArchiveEntry()
        }
        val outDir = File(root, "out").apply { mkdirs() }
        FileInputStream(zip).use { input ->
            tool.openArchive(input).use { stream ->
                val scan = tool.extractEntries(stream, outDir)
                assertNull(scan.error)
                assertTrue(scan.skipped.contains("../evil.txt"))
            }
        }
        assertFalse(File(root, "evil.txt").exists())
    }
}
