package com.phonepilot.android

import com.phonepilot.android.policy.AccessPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccessPolicyTest {

    @Test
    fun appListsDefaultToAllow() {
        assertTrue(AccessPolicy.isAppAllowed("com.example.any", emptySet(), emptySet()))
    }

    @Test
    fun appWhitelistIsDefaultDenyAndBlacklistWins() {
        val white = setOf("com.example.chat")
        val black = setOf("com.example.bank")
        assertTrue(AccessPolicy.isAppAllowed("com.example.chat", white, black))
        assertFalse(AccessPolicy.isAppAllowed("com.example.other", white, black))
        assertFalse(AccessPolicy.isAppAllowed("com.example.bank", white, black))
        assertFalse(AccessPolicy.isAppAllowed("com.example.bank", emptySet(), black))
    }

    @Test
    fun fileWhitelistUsesDirectoryPrefixBoundaries() {
        val white = setOf("/sdcard/Download")
        assertTrue(AccessPolicy.isFileAllowed("/sdcard/Download/a.txt", white, emptySet()))
        assertTrue(AccessPolicy.isFileAllowed("/sdcard/Download", white, emptySet()))
        assertFalse(AccessPolicy.isFileAllowed("/sdcard/Downloads/a.txt", white, emptySet()))
        assertFalse(AccessPolicy.isFileAllowed("/sdcard/Pictures/a.txt", white, emptySet()))
    }

    @Test
    fun fileBlacklistOverridesWhitelist() {
        val white = setOf("/sdcard/Download")
        val black = setOf("/sdcard/Download/private")
        assertTrue(AccessPolicy.isFileAllowed("/sdcard/Download/public.txt", white, black))
        assertFalse(AccessPolicy.isFileAllowed("/sdcard/Download/private/a.txt", white, black))
        assertFalse(AccessPolicy.isFileAllowed("/sdcard/Download/private", white, black))
    }

    @Test
    fun fileListAllowsEverythingWhenBothEmptyAndNormalizesPaths() {
        assertTrue(AccessPolicy.isFileAllowed("/data/local/tmp/file", emptySet(), emptySet()))
        assertTrue(AccessPolicy.isFileAllowed("/sdcard/Download/../Download/a.txt", emptySet(), emptySet()))
        assertFalse(AccessPolicy.isFileAllowed("relative/path", emptySet(), emptySet()))
        assertFalse(AccessPolicy.isFileAllowed("/tmp/bad\u0000name", emptySet(), emptySet()))
    }

    @Test
    fun invalidWhitelistEntryDeniesInsteadOfOpeningAccess() {
        assertFalse(AccessPolicy.isFileAllowed("/sdcard/a.txt", setOf("sdcard/Download"), emptySet()))
        assertTrue(AccessPolicy.isFileAllowed("/everything", setOf("/"), emptySet()))
        assertFalse(AccessPolicy.isFileAllowed("/anything", emptySet(), setOf("/")))
        assertFalse(AccessPolicy.isFileAllowed("/a", setOf("bad relative"), setOf("bad relative")))
    }

    @Test
    fun parseLinesTrimsDeduplicatesAndHandlesCrlf() {
        assertEquals(setOf("com.a", "com.b"), AccessPolicy.parseLines(" com.a \r\n\ncom.b\rcom.a "))
    }
}
