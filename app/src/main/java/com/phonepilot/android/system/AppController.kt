package com.phonepilot.android.system

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings

class AppController(private val context: Context) {

    data class LaunchableApp(val packageName: String, val label: String)

    fun launchableApps(): List<LaunchableApp> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return runCatching {
            pm.queryIntentActivities(intent, 0).mapNotNull { resolve ->
                val pkg = resolve.activityInfo?.packageName ?: return@mapNotNull null
                val label = resolve.loadLabel(pm)?.toString() ?: pkg
                LaunchableApp(pkg, label)
            }.sortedBy { it.label }
        }.getOrDefault(emptyList())
    }

    fun launch(packageName: String): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage(packageName) ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(intent); true }.getOrDefault(false)
    }

    fun resolveSettingsPackage(section: String? = null): String? = runCatching {
        context.packageManager.resolveActivity(settingsIntent(section), 0)?.activityInfo?.packageName
    }.getOrNull()

    fun openSettings(section: String? = null): Boolean {
        val intent = settingsIntent(section)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(intent); true }.getOrDefault(false)
    }

    private fun settingsIntent(section: String? = null): Intent {
        val intent = when (section?.trim()?.lowercase()) {
            "wifi" -> Intent(Settings.ACTION_WIFI_SETTINGS)
            "bluetooth" -> Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
            "display" -> Intent(Settings.ACTION_DISPLAY_SETTINGS)
            "apps" -> Intent(Settings.ACTION_APPLICATION_SETTINGS)
            "accessibility" -> Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            "developer" -> Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
            "battery" -> Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS)
            "location" -> Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
            "notifications" -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            "security" -> Intent(Settings.ACTION_SECURITY_SETTINGS)
            "date" -> Intent(Settings.ACTION_DATE_SETTINGS)
            "sound" -> Intent(Settings.ACTION_SOUND_SETTINGS)
            else -> Intent(Settings.ACTION_SETTINGS)
        }
        return intent
    }

    fun resolveUriPackage(uri: String): String? = runCatching {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uri))
        context.packageManager.resolveActivity(intent, 0)?.activityInfo?.packageName
    }.getOrNull()

    fun openUri(uri: String): Boolean {
        return runCatching {
            val parsed = Uri.parse(uri)
            val intent = Intent(Intent.ACTION_VIEW, parsed).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }
}
