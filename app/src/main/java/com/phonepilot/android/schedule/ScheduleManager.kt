package com.phonepilot.android.schedule

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.phonepilot.android.util.Json
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.builtins.ListSerializer
import java.util.UUID

/**
 * Local one-shot/daily reminders that start an AgentForegroundService run.
 * Alarms are intentionally inexact (setAndAllowWhileIdle): no special exact-alarm permission is
 * required, at the cost of the system possibly delaying execution. Repeats are recomputed from the
 * stored wall-clock trigger.
 */
class ScheduleManager(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("phonepilot_schedules", Context.MODE_PRIVATE)
    private val _tasks = MutableStateFlow(load())
    val tasks: StateFlow<List<ScheduledTask>> = _tasks.asStateFlow()

    init {
        // Also repairs alarms after an app update/restart; PendingIntent uses replace semantics.
        runCatching { rescheduleAll() }
    }

    @Synchronized
    fun add(title: String, goal: String, triggerAt: Long, repeat: String): ScheduledTask? {
        val cleanGoal = goal.trim().take(4000)
        if (cleanGoal.isEmpty() || triggerAt <= 0L) return null
        val cleanTitle = title.trim().take(40).ifBlank { cleanGoal.lineSequence().firstOrNull()?.take(28) ?: "定时任务" }
        val cleanRepeat = if (repeat == "daily") "daily" else "once"
        val now = System.currentTimeMillis()
        val actualTrigger = if (triggerAt <= now) now + 60_000L else triggerAt
        val task = ScheduledTask(
            id = UUID.randomUUID().toString(),
            title = cleanTitle,
            goal = cleanGoal,
            triggerAt = actualTrigger,
            repeat = cleanRepeat
        )
        val next = _tasks.value + task
        persist(next)
        scheduleAlarm(task)
        return task
    }

    @Synchronized
    fun remove(id: String) {
        cancelAlarm(id)
        persist(_tasks.value.filterNot { it.id == id })
    }

    @Synchronized
    fun setEnabled(id: String, enabled: Boolean) {
        val now = System.currentTimeMillis()
        val updated = _tasks.value.map { task ->
            if (task.id != id) task else {
                var trigger = task.triggerAt
                if (enabled && trigger <= now) {
                    trigger = if (task.repeat == "daily") nextDaily(trigger, now) else now + 60_000L
                }
                task.copy(enabled = enabled, triggerAt = trigger, lastStatus = if (enabled) null else task.lastStatus)
            }
        }
        persist(updated)
        val task = updated.firstOrNull { it.id == id } ?: return
        if (enabled) scheduleAlarm(task) else cancelAlarm(id)
    }

    fun find(id: String): ScheduledTask? = _tasks.value.firstOrNull { it.id == id }

    /** Called by the alarm receiver; advances/retires the task and returns the old snapshot to run. */
    @Synchronized
    fun consumeTrigger(id: String): ScheduledTask? {
        val task = _tasks.value.firstOrNull { it.id == id && it.enabled } ?: return null
        val now = System.currentTimeMillis()
        val advanced = if (task.repeat == "daily") {
            task.copy(triggerAt = nextDaily(task.triggerAt, now), lastRunAt = now, lastStatus = "已触发")
        } else {
            task.copy(enabled = false, lastRunAt = now, lastStatus = "已触发")
        }
        persist(_tasks.value.map { if (it.id == id) advanced else it })
        if (advanced.enabled) scheduleAlarm(advanced) else cancelAlarm(id)
        return task
    }

    /** If the phone is busy or not configured, retry the same task five minutes later. */
    @Synchronized
    fun postpone(id: String, delayMs: Long = 5 * 60_000L, reason: String) {
        val task = _tasks.value.firstOrNull { it.id == id && it.enabled } ?: return
        val updated = task.copy(triggerAt = System.currentTimeMillis() + delayMs, lastStatus = reason)
        persist(_tasks.value.map { if (it.id == id) updated else it })
        scheduleAlarm(updated)
    }

    @Synchronized
    fun rescheduleAll() {
        val now = System.currentTimeMillis()
        val repaired = _tasks.value.map { task ->
            if (!task.enabled) task else {
                val next = when {
                    task.repeat == "daily" && task.triggerAt <= now -> nextDaily(task.triggerAt, now)
                    task.repeat == "once" && task.triggerAt <= now -> now + 60_000L
                    else -> task.triggerAt
                }
                task.copy(triggerAt = next)
            }
        }
        if (repaired != _tasks.value) persist(repaired)
        repaired.filter { it.enabled }.forEach { scheduleAlarm(it) }
    }

    private fun nextDaily(triggerAt: Long, now: Long): Long {
        var next = triggerAt
        if (next <= now) {
            val days = (now - next) / DAY_MS + 1
            next += days * DAY_MS
        }
        return next
    }

    private fun persist(list: List<ScheduledTask>) {
        _tasks.value = list
        prefs.edit().putString(KEY, Json.instance.encodeToString(ListSerializer(ScheduledTask.serializer()), list)).apply()
    }

    private fun load(): List<ScheduledTask> {
        val raw = prefs.getString(KEY, null) ?: return emptyList()
        return runCatching {
            Json.instance.decodeFromString(ListSerializer(ScheduledTask.serializer()), raw)
        }.getOrDefault(emptyList())
    }

    private fun pendingIntent(id: String): PendingIntent = PendingIntent.getBroadcast(
        appContext,
        id.hashCode(),
        Intent(appContext, ScheduledTaskReceiver::class.java)
            .setAction(ScheduledTaskReceiver.ACTION_RUN)
            .putExtra(ScheduledTaskReceiver.EXTRA_ID, id),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    private fun scheduleAlarm(task: ScheduledTask) {
        val alarm = appContext.getSystemService(AlarmManager::class.java) ?: return
        runCatching {
            alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, task.triggerAt, pendingIntent(task.id))
        }
    }

    private fun cancelAlarm(id: String) {
        runCatching {
            appContext.getSystemService(AlarmManager::class.java)?.cancel(pendingIntent(id))
        }
    }

    private companion object {
        const val KEY = "tasks_json"
        const val DAY_MS = 24L * 60L * 60L * 1000L
    }
}
