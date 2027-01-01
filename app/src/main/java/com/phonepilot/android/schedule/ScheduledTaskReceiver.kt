package com.phonepilot.android.schedule

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.phonepilot.android.PhonePilotApp
import com.phonepilot.android.agent.AgentStatus
import com.phonepilot.android.data.PermissionMode
import com.phonepilot.android.service.AgentForegroundService
import com.phonepilot.android.util.RuntimeLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class ScheduledTaskReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_RUN) return
        val id = intent.getStringExtra(EXTRA_ID) ?: return
        val app = context.applicationContext as? PhonePilotApp ?: return
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val container = app.container
                val manager = container.scheduleManager
                val task = manager.find(id) ?: return@launch
                val settings = container.settingsRepository.current()
                if (!settings.isModelConfigured) {
                    manager.postpone(id, reason = "跳过：未配置模型；5分钟后重试")
                    RuntimeLog.warn("Schedule", "定时任务跳过（未配置模型）：${task.title}")
                    return@launch
                }
                val status = container.runtime.state.value.status
                val busy = status == AgentStatus.RUNNING || status == AgentStatus.WAITING_CONFIRMATION ||
                    status == AgentStatus.WAITING_USER || status == AgentStatus.WAITING_PLAN
                if (busy) {
                    manager.postpone(id, reason = "跳过：有任务运行中；5分钟后重试")
                    RuntimeLog.warn("Schedule", "定时任务跳过（运行中）：${task.title}")
                    return@launch
                }
                val consumed = manager.consumeTrigger(id) ?: return@launch
                val serviceIntent = Intent(app, AgentForegroundService::class.java)
                    .setAction(AgentForegroundService.ACTION_START)
                    .putExtra(AgentForegroundService.EXTRA_GOAL, consumed.goal)
                    .putExtra(AgentForegroundService.EXTRA_SESSION_ID, settings.activeSessionId)
                ContextCompat.startForegroundService(app, serviceIntent)
                RuntimeLog.info("Schedule", "已触发定时任务：${consumed.title}")
            } catch (e: Throwable) {
                RuntimeLog.error("Schedule", "定时任务启动失败", e)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION_RUN = "com.phonepilot.android.action.SCHEDULED_TASK_RUN"
        const val EXTRA_ID = "task_id"
    }
}

class ScheduledTaskBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val app = context.applicationContext as? PhonePilotApp ?: return
        runCatching { app.container.scheduleManager.rescheduleAll() }
            .onFailure { RuntimeLog.error("Schedule", "开机恢复定时任务失败", it) }
    }
}
