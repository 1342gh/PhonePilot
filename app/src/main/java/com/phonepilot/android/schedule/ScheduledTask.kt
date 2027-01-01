package com.phonepilot.android.schedule

import kotlinx.serialization.Serializable

@Serializable
data class ScheduledTask(
    val id: String,
    val title: String,
    val goal: String,
    /** Epoch millis in the device's local timezone. */
    val triggerAt: Long,
    /** "once" or "daily". */
    val repeat: String = "once",
    val enabled: Boolean = true,
    val lastRunAt: Long? = null,
    val lastStatus: String? = null
) {
    val repeatLabel: String get() = if (repeat == "daily") "每天" else "仅一次"
}
