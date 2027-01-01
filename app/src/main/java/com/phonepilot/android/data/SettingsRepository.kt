package com.phonepilot.android.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.phonepilot.android.policy.AccessPolicy
import com.phonepilot.android.util.KeystoreCrypto
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore by preferencesDataStore(name = "phonepilot_settings")

class SettingsRepository(private val context: Context) {

    private object Keys {
        val baseUrl = stringPreferencesKey("base_url")
        val model = stringPreferencesKey("model")
        val apiKey = stringPreferencesKey("api_key_encrypted")
        val enableImages = booleanPreferencesKey("enable_images")
        val showRootFeatures = booleanPreferencesKey("show_root_features")
        val permissionMode = stringPreferencesKey("permission_mode")
        val capabilityPolicy = stringPreferencesKey("capability_policy_json")
        val legacyRiskMode = stringPreferencesKey("risk_mode")
        val maxSteps = intPreferencesKey("max_steps")
        val shellTimeout = intPreferencesKey("shell_timeout")
        val fileReadMaxBytes = intPreferencesKey("file_read_max_bytes")
        val appWhitelist = stringPreferencesKey("app_whitelist")
        val appBlacklist = stringPreferencesKey("app_blacklist")
        val fileWhitelist = stringPreferencesKey("file_whitelist")
        val fileBlacklist = stringPreferencesKey("file_blacklist")
        val longTermGoal = stringPreferencesKey("long_term_goal")
        val planMode = booleanPreferencesKey("plan_mode")
        val mcpServersJson = stringPreferencesKey("mcp_servers_json")
        val disabledTools = stringPreferencesKey("disabled_tools")
        val fileBookmarks = stringPreferencesKey("file_bookmarks")
        val activeSessionId = longPreferencesKey("active_session_id")
        val legacyBlockedPackages = stringPreferencesKey("blocked_packages")
    }

    val flow: Flow<AppSettings> = context.settingsDataStore.data.map { prefs ->
        // Older versions stored a 3-level risk mode. OBSERVE_ONLY becomes READ_ONLY; the other
        // two map to FULL. New installations default to FULL as well.
        val permissionMode = runCatching {
            PermissionMode.valueOf(prefs[Keys.permissionMode] ?: "")
        }.getOrNull() ?: if (prefs[Keys.legacyRiskMode] == "OBSERVE_ONLY") {
            PermissionMode.READ_ONLY
        } else {
            PermissionMode.FULL
        }

        AppSettings(
            baseUrl = prefs[Keys.baseUrl] ?: "",
            model = prefs[Keys.model] ?: "",
            apiKeyEncrypted = prefs[Keys.apiKey] ?: "",
            enableImages = prefs[Keys.enableImages] ?: false,
            showRootFeatures = prefs[Keys.showRootFeatures] ?: false,
            permissionMode = permissionMode,
            capabilityPolicyJson = prefs[Keys.capabilityPolicy] ?: "",
            maxSteps = prefs[Keys.maxSteps] ?: 20,
            shellTimeoutSeconds = prefs[Keys.shellTimeout] ?: 30,
            fileReadMaxBytes = (prefs[Keys.fileReadMaxBytes] ?: (128 * 1024))
                .coerceIn(1024, 4 * 1024 * 1024),
            appWhitelist = AccessPolicy.parseLines(prefs[Keys.appWhitelist] ?: ""),
            // Preserve the old "blocked packages" list as the app blacklist on upgrade.
            appBlacklist = AccessPolicy.parseLines(
                prefs[Keys.appBlacklist] ?: prefs[Keys.legacyBlockedPackages] ?: ""
            ),
            fileWhitelist = AccessPolicy.parseLines(prefs[Keys.fileWhitelist] ?: ""),
            fileBlacklist = AccessPolicy.parseLines(prefs[Keys.fileBlacklist] ?: ""),
            longTermGoal = prefs[Keys.longTermGoal] ?: "",
            planMode = prefs[Keys.planMode] ?: false,
            mcpServersJson = prefs[Keys.mcpServersJson] ?: "[]",
            disabledTools = AccessPolicy.parseLines(prefs[Keys.disabledTools] ?: ""),
            fileBookmarks = AccessPolicy.parseLines(prefs[Keys.fileBookmarks] ?: ""),
            activeSessionId = prefs[Keys.activeSessionId] ?: 0L
        )
    }

    suspend fun current(): AppSettings = flow.first()

    suspend fun update(
        baseUrl: String? = null,
        model: String? = null,
        enableImages: Boolean? = null,
        showRootFeatures: Boolean? = null,
        permissionMode: PermissionMode? = null,
        capabilityPolicyJson: String? = null,
        maxSteps: Int? = null,
        shellTimeoutSeconds: Int? = null,
        fileReadMaxBytes: Int? = null,
        appWhitelist: Set<String>? = null,
        appBlacklist: Set<String>? = null,
        fileWhitelist: Set<String>? = null,
        fileBlacklist: Set<String>? = null,
        longTermGoal: String? = null,
        planMode: Boolean? = null,
        mcpServersJson: String? = null,
        disabledTools: Set<String>? = null,
        fileBookmarks: Set<String>? = null,
        activeSessionId: Long? = null
    ) {
        context.settingsDataStore.edit { prefs ->
            baseUrl?.let { prefs[Keys.baseUrl] = it }
            model?.let { prefs[Keys.model] = it }
            enableImages?.let { prefs[Keys.enableImages] = it }
            showRootFeatures?.let { prefs[Keys.showRootFeatures] = it }
            permissionMode?.let { prefs[Keys.permissionMode] = it.name }
            capabilityPolicyJson?.let { prefs[Keys.capabilityPolicy] = it }
            maxSteps?.let { prefs[Keys.maxSteps] = it }
            shellTimeoutSeconds?.let { prefs[Keys.shellTimeout] = it }
            fileReadMaxBytes?.let { prefs[Keys.fileReadMaxBytes] = it.coerceIn(1024, 4 * 1024 * 1024) }
            appWhitelist?.let { prefs[Keys.appWhitelist] = it.joinToString("\n") }
            appBlacklist?.let { prefs[Keys.appBlacklist] = it.joinToString("\n") }
            fileWhitelist?.let { prefs[Keys.fileWhitelist] = it.joinToString("\n") }
            fileBlacklist?.let { prefs[Keys.fileBlacklist] = it.joinToString("\n") }
            longTermGoal?.let { prefs[Keys.longTermGoal] = it }
            planMode?.let { prefs[Keys.planMode] = it }
            mcpServersJson?.let { prefs[Keys.mcpServersJson] = it }
            disabledTools?.let { prefs[Keys.disabledTools] = it.joinToString("\n") }
            fileBookmarks?.let { prefs[Keys.fileBookmarks] = it.joinToString("\n") }
            activeSessionId?.let { prefs[Keys.activeSessionId] = it }
        }
    }

    suspend fun setApiKey(plain: String) {
        val encrypted = if (plain.isEmpty()) "" else KeystoreCrypto.encrypt(plain)
        context.settingsDataStore.edit { prefs -> prefs[Keys.apiKey] = encrypted }
    }
}
