package com.phonepilot.android

import com.phonepilot.android.files.FilePathPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FilePathPolicyTest {

    @Test
    fun normalizesAbsolutePaths() {
        assertEquals("/sdcard/Download", FilePathPolicy.normalize("/sdcard//Download/"))
        assertEquals("/etc/hosts", FilePathPolicy.normalize("/sdcard/../etc/./hosts"))
        assertEquals("/", FilePathPolicy.normalize("/"))
    }

    @Test
    fun rejectsRelativeOrNullBytePaths() {
        assertNull(FilePathPolicy.normalize("sdcard/file.txt"))
        assertNull(FilePathPolicy.normalize("/tmp/bad\u0000name"))
        assertNull(FilePathPolicy.normalize(""))
    }

    @Test
    fun parentForRootAndNestedPaths() {
        assertNull(FilePathPolicy.parent("/"))
        assertEquals("/", FilePathPolicy.parent("/init"))
        assertEquals("/data/local/tmp", FilePathPolicy.parent("/data/local/tmp/file.txt"))
    }

    @Test
    fun pseudoFilesystemsAreProtectedFromWrites() {
        assertTrue(FilePathPolicy.isPseudoFs("/proc"))
        assertTrue(FilePathPolicy.isPseudoFs("/sys/kernel"))
        assertTrue(FilePathPolicy.isPseudoFs("/dev/block/by-name/boot"))
        assertFalse(FilePathPolicy.isPseudoFs("/sdcard/Download"))
    }

    @Test
    fun criticalPathsAreProtectedFromDeletionButChildrenAreAllowed() {
        assertTrue(FilePathPolicy.isCriticalPath("/"))
        assertTrue(FilePathPolicy.isCriticalPath("/data"))
        assertTrue(FilePathPolicy.isCriticalPath("/system"))
        assertFalse(FilePathPolicy.isCriticalPath("/sdcard/Download"))
        assertFalse(FilePathPolicy.isCriticalPath("/data/local/tmp/file.txt"))
    }

    @Test
    fun ownAppDataIsProtected() {
        assertTrue(FilePathPolicy.isSelfDataPath("/data/data/com.phonepilot.android"))
        assertTrue(FilePathPolicy.isSelfDataPath("/data/user/0/com.phonepilot.android/files/x"))
        assertTrue(FilePathPolicy.isSelfDataPath("/data/user_de/0/com.phonepilot.android"))
        assertFalse(FilePathPolicy.isSelfDataPath("/data/data/com.example.other"))
    }

    @Test
    fun shellQuoteHandlesSpacesAndSingleQuotes() {
        assertEquals("'/sdcard/My Files/a.txt'", FilePathPolicy.shellQuote("/sdcard/My Files/a.txt"))
        assertEquals("'/tmp/it'\\''s.txt'", FilePathPolicy.shellQuote("/tmp/it's.txt"))
        assertEquals("'/tmp/a\nb'", FilePathPolicy.shellQuote("/tmp/a\nb"))
    }
}
