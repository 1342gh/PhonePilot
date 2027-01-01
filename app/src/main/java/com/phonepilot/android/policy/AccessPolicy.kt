package com.phonepilot.android.policy

import com.phonepilot.android.files.FilePathPolicy

/**
 * User-configured allow/deny lists. Blacklist always wins. A non-empty whitelist switches the
 * matching domain to default-deny; an empty whitelist means "no whitelist restriction".
 *
 * App entries are exact package names. File entries are absolute POSIX paths / directory prefixes
 * (boundary-aware: /sdcard/Download does not match /sdcard/Downloads). Invalid file entries never
 * match; a whitelist containing only invalid entries therefore denies everything instead of
 * silently opening up access. Shell is not filtered by these lists (see settings copy).
 */
object AccessPolicy {

    fun parseLines(text: String): Set<String> =
        text.split('\n', '\r').map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    fun isAppAllowed(packageName: String, whitelist: Set<String>, blacklist: Set<String>): Boolean {
        if (packageName in blacklist) return false
        if (whitelist.isEmpty()) return true
        return packageName in whitelist
    }

    fun isFileAllowed(path: String, whitelist: Set<String>, blacklist: Set<String>): Boolean {
        val normalized = FilePathPolicy.normalize(path) ?: return false
        if (blacklist.any { prefixMatches(normalized, it) }) return false
        if (whitelist.isEmpty()) return true
        return whitelist.any { prefixMatches(normalized, it) }
    }

    private fun prefixMatches(path: String, rawPrefix: String): Boolean {
        val prefix = FilePathPolicy.normalize(rawPrefix.trim()) ?: return false
        if (prefix == "/") return true
        return path == prefix || path.startsWith("$prefix/")
    }
}
