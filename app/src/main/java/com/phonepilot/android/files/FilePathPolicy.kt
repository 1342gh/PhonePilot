package com.phonepilot.android.files

import java.util.ArrayDeque

/**
 * Pure path helpers and the few hard limits that protect the phone from catastrophic file-tool
 * mistakes. Full permission still means full access to ordinary files; these checks only stop
 * obviously destructive targets (root/system locations, pseudo filesystems, PhonePilot's own data).
 */
object FilePathPolicy {

    private val criticalPaths = setOf(
        "/system", "/system_ext", "/vendor", "/product", "/odm",
        "/boot", "/vendor_boot", "/dtbo", "/init_boot",
        "/data", "/data/data", "/data/system", "/data/misc", "/data/adb",
        "/data/media", "/data/app", "/data/vendor", "/data/local",
        "/sdcard", "/storage", "/mnt",
        "/proc", "/sys", "/dev",
        "/metadata", "/persist", "/misc", "/efs"
    )

    private val pseudoRoots = listOf("/dev", "/proc", "/sys")
    private const val SELF_PACKAGE = "com.phonepilot.android"
    private val selfDataPrefixes = listOf(
        "/data/data/$SELF_PACKAGE",
        "/data/user/0/$SELF_PACKAGE",
        "/data/user_de/0/$SELF_PACKAGE"
    )

    /** Requires an absolute POSIX path; normalizes "." and ".." without touching the filesystem. */
    fun normalize(raw: String): String? {
        if (raw.isEmpty() || raw.contains('\u0000') || !raw.startsWith("/")) return null
        val parts = ArrayDeque<String>()
        for (part in raw.split('/')) {
            when (part) {
                "", "." -> Unit
                ".." -> if (parts.isNotEmpty()) parts.removeLast()
                else -> parts.addLast(part)
            }
        }
        return "/" + parts.joinToString("/")
    }

    fun parent(path: String): String? {
        if (path == "/") return null
        val slash = path.lastIndexOf('/')
        return if (slash <= 0) "/" else path.substring(0, slash)
    }

    fun isPseudoFs(path: String): Boolean = pseudoRoots.any { path == it || path.startsWith("$it/") }

    /** Root-level paths and system data roots whose wholesale deletion would brick/lose the phone. */
    fun isCriticalPath(path: String): Boolean = path == "/" || path in criticalPaths

    fun isSelfDataPath(path: String): Boolean =
        selfDataPrefixes.any { path == it || path.startsWith("$it/") }

    /** Safe single-quoted shell argument (handles spaces, quotes, newlines). */
    fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"
}
