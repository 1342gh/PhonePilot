package com.phonepilot.android

import com.phonepilot.android.agent.REPEATED_SHELL_LIMIT
import com.phonepilot.android.agent.REPEATED_SHELL_ESCALATED_LIMIT
import com.phonepilot.android.agent.REPEATED_SHELL_MAX_INTERVENTIONS
import com.phonepilot.android.agent.REPEATED_SHELL_WARN_AT
import com.phonepilot.android.agent.RepeatedShellGuard
import com.phonepilot.android.agent.repeatedShellBlockedMessage
import com.phonepilot.android.agent.repeatedShellFeedback
import com.phonepilot.android.agent.repeatedShellReminder
import com.phonepilot.android.agent.repeatedShellStoppedMessage
import com.phonepilot.android.tools.ToolResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RepeatedShellGuardTest {

    @Test
    fun countsConsecutiveRepeatedResults() {
        val guard = RepeatedShellGuard(3)
        assertEquals(1, guard.record("same-command", "same-output"))
        assertEquals(2, guard.record("same-command", "same-output"))
        assertEquals(3, guard.record("same-command", "same-output"))
    }

    @Test
    fun differentResultOrOtherToolResetsTheStreak() {
        val guard = RepeatedShellGuard(3)
        assertEquals(1, guard.record("same-command", "same-output"))
        assertEquals(1, guard.record("same-command", "changed-output"))
        assertEquals(2, guard.record("same-command", "changed-output"))
        guard.reset()
        assertEquals(1, guard.record("same-command", "same-output"))
        assertEquals(2, guard.record("same-command", "same-output"))
        assertEquals(3, guard.record("same-command", "same-output"))
    }

    @Test
    fun warnsBeforeTheHardLimitWithoutReplacingTheResult() {
        val base = ToolResult(true, "original output")
        assertEquals(base, repeatedShellFeedback(base, 1))
        val warned = repeatedShellFeedback(base, REPEATED_SHELL_WARN_AT)
        assertTrue(warned.message.startsWith("original output"))
        assertTrue(warned.message.contains("重复命令提醒"))
        assertTrue(warned.message.contains("finish"))
        assertFalse(warned.message.contains("已自动停止"))
    }

    @Test
    fun blockedAndStoppedMessagesAreDistinctAndActionable() {
        assertTrue(REPEATED_SHELL_WARN_AT < REPEATED_SHELL_LIMIT)
        val reminder = repeatedShellReminder(REPEATED_SHELL_WARN_AT)
        val blocked = repeatedShellBlockedMessage(REPEATED_SHELL_LIMIT)
        val stopped = repeatedShellStoppedMessage(REPEATED_SHELL_LIMIT)
        assertTrue(reminder.contains("不要再次原样调用"))
        assertTrue(blocked.contains("已阻止继续重复"))
        assertTrue(blocked.contains("finish"))
        assertTrue(blocked.contains("直接推进"))
        assertTrue(stopped.contains("已自动停止"))
        assertFalse(blocked == stopped)
        assertTrue(REPEATED_SHELL_ESCALATED_LIMIT < REPEATED_SHELL_LIMIT)
        assertTrue(REPEATED_SHELL_MAX_INTERVENTIONS >= 2)
    }
}
