package com.phonepilot.android

import com.phonepilot.android.tools.ShellAllowlist
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShellAllowlistTest {

    @Test
    fun knownReadOnlyCommandsMatch() {
        assertTrue(ShellAllowlist.isReadOnly("pm list packages"))
        assertTrue(ShellAllowlist.isReadOnly("getprop ro.build.version.release"))
        assertTrue(ShellAllowlist.isReadOnly("getprop ro.sf.lcd_density"))
        assertTrue(ShellAllowlist.isReadOnly("getprop persist.sys.locale"))
        assertTrue(ShellAllowlist.isReadOnly("id"))
        assertTrue(ShellAllowlist.isReadOnly("wm size"))
    }

    @Test
    fun arbitraryCommandsAreNotReadOnly() {
        assertFalse(ShellAllowlist.isReadOnly("rm -rf /data"))
        assertFalse(ShellAllowlist.isReadOnly("settings put global airplane_mode_on 1"))
        assertFalse(ShellAllowlist.isReadOnly("pm uninstall com.example"))
    }

    @Test
    fun chainedCommandsCannotBypassAllowlist() {
        assertFalse(ShellAllowlist.isReadOnly("pm list packages; rm -rf /"))
        assertFalse(ShellAllowlist.isReadOnly("pm list packages && echo hi"))
        assertFalse(ShellAllowlist.isReadOnly("pm list packages | cat"))
        assertFalse(ShellAllowlist.isReadOnly("getprop ro.build.version.release; rm -rf /"))
        assertFalse(ShellAllowlist.isReadOnly("getprop ro.build.version.release | cat"))
        assertFalse(ShellAllowlist.isReadOnly("getprop"))
    }

    @Test
    fun rootReadOnlyFamiliesAreAllowed() {
        assertTrue(ShellAllowlist.isReadOnly("ls -la /data/local/tmp"))
        assertTrue(ShellAllowlist.isReadOnly("cat /data/system/packages.list"))
        assertTrue(ShellAllowlist.isReadOnly("head -n 5 /data/system/packages.list"))
        assertTrue(ShellAllowlist.isReadOnly("stat /data/system/packages.list"))
        assertTrue(ShellAllowlist.isReadOnly("grep -i com.android /data/system/packages.list"))
        assertTrue(ShellAllowlist.isReadOnly("find /data/local/tmp -maxdepth 2 -type f"))
        assertTrue(ShellAllowlist.isReadOnly("dumpsys battery"))
        assertTrue(ShellAllowlist.isReadOnly("pm list packages -U"))
        assertTrue(ShellAllowlist.isReadOnly("settings get global device_name"))
        assertTrue(ShellAllowlist.isReadOnly("settings list global"))
        assertTrue(ShellAllowlist.isReadOnly("logcat -d -t 50"))
        assertTrue(ShellAllowlist.isReadOnly("logcat -d -b crash -t 50"))
        assertTrue(ShellAllowlist.isReadOnly("logcat -d ActivityManager:I *:S"))
        assertTrue(ShellAllowlist.isReadOnly("mount"))
        assertTrue(ShellAllowlist.isReadOnly("mount -l"))
        assertTrue(ShellAllowlist.isReadOnly("service list"))
        assertTrue(ShellAllowlist.isReadOnly("ls \"/data/local/tmp/a b\""))
        assertTrue(ShellAllowlist.isReadOnly("cat 'a;b'"))
    }

    @Test
    fun rootReadOnlyStillRejectsWritesAndShellInjection() {
        assertFalse(ShellAllowlist.isReadOnly("ls /data; reboot"))
        assertFalse(ShellAllowlist.isReadOnly("ls /data && reboot"))
        assertFalse(ShellAllowlist.isReadOnly("ls /data || reboot"))
        assertFalse(ShellAllowlist.isReadOnly("cat /data > /sdcard/copy"))
        assertFalse(ShellAllowlist.isReadOnly("cat /data | head"))
        assertFalse(ShellAllowlist.isReadOnly("cat /data < /dev/null"))
        assertFalse(ShellAllowlist.isReadOnly("ls $(reboot)"))
        assertFalse(ShellAllowlist.isReadOnly("ls `reboot`"))
        assertFalse(ShellAllowlist.isReadOnly("ls \"$(reboot)\""))
        assertFalse(ShellAllowlist.isReadOnly("cat /data\nreboot"))
        assertFalse(ShellAllowlist.isReadOnly("find /data -delete"))
        assertFalse(ShellAllowlist.isReadOnly("find /data -exec rm {} +"))
        assertFalse(ShellAllowlist.isReadOnly("find /data -fprint /sdcard/out"))
        assertFalse(ShellAllowlist.isReadOnly("logcat -d -c"))
        assertFalse(ShellAllowlist.isReadOnly("logcat -c"))
        assertFalse(ShellAllowlist.isReadOnly("logcat -d -f /sdcard/log"))
        assertFalse(ShellAllowlist.isReadOnly("logcat -d -G 16M"))
        assertFalse(ShellAllowlist.isReadOnly("logcat -d -r 1024"))
        assertFalse(ShellAllowlist.isReadOnly("logcat -d -n 5"))
        assertFalse(ShellAllowlist.isReadOnly("logcat -d --file=/sdcard/log"))
        assertFalse(ShellAllowlist.isReadOnly("pm clear com.example"))
        assertFalse(ShellAllowlist.isReadOnly("settings put global airplane_mode_on 1"))
        assertFalse(ShellAllowlist.isReadOnly("mount -o remount,rw /"))
        assertFalse(ShellAllowlist.isReadOnly("service call phone 1"))
        assertFalse(ShellAllowlist.isReadOnly("dumpsys deviceidle force-idle"))
        assertFalse(ShellAllowlist.isReadOnly("dumpsys battery set level 1"))
        assertFalse(ShellAllowlist.isReadOnly("sort -o /sdcard/out /sdcard/in"))
        assertFalse(ShellAllowlist.isReadOnly("cat 'unterminated"))
    }
}
