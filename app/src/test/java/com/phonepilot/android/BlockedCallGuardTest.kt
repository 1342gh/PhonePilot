package com.phonepilot.android

import com.phonepilot.android.agent.BlockedCallGuard
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BlockedCallGuardTest {

    @Test
    fun stopsAtTheConsecutiveBlockedLimit() {
        val guard = BlockedCallGuard(3)
        assertFalse(guard.recordBlocked())
        assertFalse(guard.recordBlocked())
        assertTrue(guard.recordBlocked())
    }

    @Test
    fun allowedActionResetsTheStreak() {
        val guard = BlockedCallGuard(3)
        assertFalse(guard.recordBlocked())
        assertFalse(guard.recordBlocked())
        guard.reset()
        assertFalse(guard.recordBlocked())
        assertFalse(guard.recordBlocked())
        assertTrue(guard.recordBlocked())
    }
}
