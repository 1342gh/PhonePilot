package com.phonepilot.android.tools

/** Tools which only make sense when Root (and its LSPosed stack) is actually available. */
internal val ROOT_ONLY_TOOLS = setOf("lsposed_control", "lsp_bridge", "lsp_hook")

/** Tools which need a Shell backend (Root or Shizuku) for any meaningful operation. */
internal val SHELL_ONLY_TOOLS = setOf("shell_exec", "app_control", "system_user_control", "android_image")

/**
 * Keeps no-root sessions focused on tools that can actually work. Root-specific tools are hidden
 * until Root is granted or the user explicitly opts into Root features in advanced settings.
 * Shell-only tools also disappear when neither Root nor Shizuku is available.
 */
fun isToolVisible(name: String, rootFeatures: Boolean, shellAvailable: Boolean): Boolean {
    if (name in ROOT_ONLY_TOOLS && !rootFeatures) return false
    if (name in SHELL_ONLY_TOOLS && !shellAvailable && !rootFeatures) return false
    return true
}
