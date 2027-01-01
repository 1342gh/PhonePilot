package com.phonepilot.android.data

/** What the agent is allowed to do. Hard safety boundaries still apply in both modes. */
enum class PermissionMode {
    /** Only observation and read-only tools; allow-listed shell reads may use Root, writes stay blocked. */
    READ_ONLY,

    /** Observation runs freely; every LOW/HIGH action asks, with an option to allow it for this task. */
    CONFIRM,

    /** All non-prohibited tools, including UI changes and arbitrary Shell commands, run directly. */
    FULL,

    /** Explicit per-category matrix stored in capabilityPolicyJson. */
    CUSTOM
}

data class AppSettings(
    val baseUrl: String = "",
    val model: String = "",
    val apiKeyEncrypted: String = "",
    val enableImages: Boolean = false,
    val showRootFeatures: Boolean = false,
    val permissionMode: PermissionMode = PermissionMode.FULL,
    /** JSON map used when permissionMode is CUSTOM; empty for standard presets. */
    val capabilityPolicyJson: String = "",
    /** Agent loop step limit; 0 means no limit. */
    val maxSteps: Int = 20,
    val shellTimeoutSeconds: Int = 30,
    /** User-configurable upper bound for one file_read call, in bytes. Range 1KB..256KB. */
    val fileReadMaxBytes: Int = 128 * 1024,
    val appWhitelist: Set<String> = emptySet(),
    val appBlacklist: Set<String> = emptySet(),
    val fileWhitelist: Set<String> = emptySet(),
    val fileBlacklist: Set<String> = emptySet(),
    /** User-defined long-lived objective shown to the agent on every run. */
    val longTermGoal: String = "",
    /** When true the agent may only observe and produce a plan; modifying tools are blocked. */
    val planMode: Boolean = false,
    /** JSON list of user-added remote MCP servers; see mcp/McpModels.kt. */
    val mcpServersJson: String = "[]",
    /** Built-in tool names the user has disabled. */
    val disabledTools: Set<String> = emptySet(),
    /** User bookmarks for the dual-pane file manager. */
    val fileBookmarks: Set<String> = emptySet(),
    /** Last selected chat session. 0 means no session has been selected yet. */
    val activeSessionId: Long = 0
) {
    val apiKeyPlain: String get() = com.phonepilot.android.util.KeystoreCrypto.decrypt(apiKeyEncrypted)

    val isModelConfigured: Boolean
        get() = baseUrl.isNotBlank() && model.isNotBlank() && apiKeyPlain.isNotBlank()
}
