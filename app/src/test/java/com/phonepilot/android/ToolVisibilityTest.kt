package com.phonepilot.android

import com.phonepilot.android.tools.isToolVisible
import com.phonepilot.android.ui.shouldShowRootUi
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolVisibilityTest {
    @Test
    fun noRootHidesRootOnlyAndShellOnlyToolsButKeepsNonRootPaths() {
        assertFalse(isToolVisible("lsposed_control", rootFeatures = false, shellAvailable = true))
        assertFalse(isToolVisible("lsp_hook", rootFeatures = false, shellAvailable = true))
        assertFalse(isToolVisible("shell_exec", rootFeatures = false, shellAvailable = false))
        assertFalse(isToolVisible("app_control", rootFeatures = false, shellAvailable = false))
        assertFalse(isToolVisible("android_image", rootFeatures = false, shellAvailable = false))
        assertTrue(isToolVisible("shell_exec", rootFeatures = false, shellAvailable = true))
        assertTrue(isToolVisible("file_read", rootFeatures = false, shellAvailable = false))
        assertTrue(isToolVisible("ffmpeg", rootFeatures = false, shellAvailable = false))
        assertTrue(isToolVisible("observe_screen", rootFeatures = false, shellAvailable = false))
        assertTrue(isToolVisible("shell_exec", rootFeatures = true, shellAvailable = false))
    }

    @Test
    fun rootUiIsHiddenUntilRootOrExplicitOptIn() {
        assertFalse(shouldShowRootUi(rootGranted = false, showRootFeatures = false))
        assertTrue(shouldShowRootUi(rootGranted = true, showRootFeatures = false))
        assertTrue(shouldShowRootUi(rootGranted = false, showRootFeatures = true))
    }
}
