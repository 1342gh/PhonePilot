package com.phonepilot.android

import com.phonepilot.android.system.parseCpuFreqGrep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticsParsingTest {

    @Test
    fun parsesMaxAndCurrentFrequenciesByCore() {
        val text = listOf(
            "/sys/devices/system/cpu/cpu4/cpufreq/cpuinfo_max_freq:2496000",
            "/sys/devices/system/cpu/cpu0/cpufreq/cpuinfo_max_freq:1804800",
            "/sys/devices/system/cpu/cpu7/cpufreq/cpuinfo_max_freq:2918400",
            "/sys/devices/system/cpu/cpu0/cpufreq/scaling_cur_freq:556800",
            "/sys/devices/system/cpu/cpu4/cpufreq/scaling_cur_freq:633600",
            "/sys/devices/system/cpu/cpu7/cpufreq/scaling_cur_freq:921600"
        ).joinToString("\n")
        val parsed = parseCpuFreqGrep(text)
        assertEquals(listOf(0, 4, 7), parsed.map { it.index })
        assertEquals(listOf(1804800L, 2496000L, 2918400L), parsed.map { it.maxKhz })
        assertEquals(listOf(556800L, 633600L, 921600L), parsed.map { it.curKhz })
    }

    @Test
    fun ignoresMalformedAndPermissionErrors() {
        val text = "grep: /sys/foo: Permission denied\n/sys/devices/system/cpu/cpu0/cpufreq/cpuinfo_max_freq:not-a-number\n" +
            "/sys/devices/system/cpu/cpu1/cpufreq/scaling_cur_freq:123456\n"
        assertTrue(parseCpuFreqGrep(text).isEmpty())
    }

    @Test
    fun missingCurrentFrequencyIsAllowed() {
        val parsed = parseCpuFreqGrep("/sys/devices/system/cpu/cpu0/cpufreq/cpuinfo_max_freq:1800000")
        assertEquals(1, parsed.size)
        assertEquals(1800000L, parsed[0].maxKhz)
        assertEquals(null, parsed[0].curKhz)
    }
}
