package com.phonepilot.android.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.phonepilot.android.PhonePilotApp
import com.phonepilot.android.R
import com.phonepilot.android.agent.AgentStatus
import com.phonepilot.android.agent.ConfirmationDecision
import com.phonepilot.android.attachments.AttachmentPayloadBuilder
import com.phonepilot.android.attachments.ChatAttachment
import com.phonepilot.android.attachments.ChatAttachmentCodec
import com.phonepilot.android.llm.ChatMessage
import com.phonepilot.android.ui.ConfirmationOverlay
import com.phonepilot.android.ui.MainActivity
import com.phonepilot.android.ui.QuestionOverlay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class AgentForegroundService : Service() {

    companion object {
        const val ACTION_START = "com.phonepilot.android.action.START"
        const val ACTION_STOP = "com.phonepilot.android.action.STOP"
        const val EXTRA_GOAL = "goal"
        const val EXTRA_ATTACHMENTS = "attachments_json"
        const val EXTRA_SESSION_ID = "session_id"
        private const val NOTIFICATION_ID = 1001
        private const val CHANNEL_ID = "agent_running"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    private var overlayJob: Job? = null
    private var overlay: ConfirmationOverlay? = null
    private var questionOverlayJob: Job? = null
    private var questionOverlay: QuestionOverlay? = null
    private var planReviewNoticeJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                startAsForeground()
                val attachments = ChatAttachmentCodec.decode(intent.getStringExtra(EXTRA_ATTACHMENTS))
                launchRun(
                    intent.getStringExtra(EXTRA_GOAL).orEmpty(),
                    attachments,
                    intent.getLongExtra(EXTRA_SESSION_ID, 0L)
                )
            }
            ACTION_STOP -> stopRun()
        }
        return START_NOT_STICKY
    }

    private fun startAsForeground() {
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification("正在准备任务…"),
            specialUseForegroundType()
        )
    }

    private fun launchRun(goal: String, attachments: List<ChatAttachment>, requestedSessionId: Long) {
        job?.cancel()
        cleanupConfirmationUi()
        val container = (application as PhonePilotApp).container
        container.runtime.start(goal, attachments)

        // Show the confirmation card above other apps while the agent is running in the background.
        overlayJob = scope.launch {
            container.runtime.state
                .map { it.pendingConfirmation }
                .distinctUntilChanged()
                .collect { request ->
                    if (request == null) {
                        overlay?.hide()
                    } else {
                        val current = overlay ?: ConfirmationOverlay(this@AgentForegroundService) { decision ->
                            container.runtime.respond(decision)
                        }.also { overlay = it }
                        if (current.canShow()) {
                            current.show(request)
                        } else {
                            getSystemService(NotificationManager::class.java).notify(
                                NOTIFICATION_ID,
                                buildNotification("有操作等待确认，点击打开 AI控制台 处理")
                            )
                        }
                    }
                }
        }
        questionOverlayJob = scope.launch {
            container.runtime.state
                .map { it.pendingQuestion }
                .distinctUntilChanged()
                .collect { question ->
                    if (question == null) {
                        questionOverlay?.hide()
                    } else {
                        val current = questionOverlay ?: QuestionOverlay(this@AgentForegroundService) { answer ->
                            container.runtime.answerQuestion(answer)
                        }.also { questionOverlay = it }
                        if (current.canShow()) {
                            current.show(question)
                        } else {
                            getSystemService(NotificationManager::class.java).notify(
                                NOTIFICATION_ID,
                                buildNotification("AI 有问题等你回答，点击打开 AI控制台 处理")
                            )
                        }
                    }
                }
        }
        planReviewNoticeJob = scope.launch {
            container.runtime.state
                .map { it.pendingPlanReview }
                .distinctUntilChanged()
                .collect { plan ->
                    getSystemService(NotificationManager::class.java).notify(
                        NOTIFICATION_ID,
                        buildNotification(
                            if (plan != null) {
                                "AI 提交了计划，点击打开 AI控制台 审查：${plan.title.take(40)}"
                            } else {
                                "AI 控制台正在处理任务…"
                            }
                        )
                    )
                }
        }

        job = scope.launch {
            val settings = container.settingsRepository.current()
            if (!settings.isModelConfigured) {
                container.runtime.setStatus(AgentStatus.FAILED)
                container.runtime.setSummary("尚未配置 AI 模型，请在设置中填写接口地址、模型名和 API Key。")
                cleanupConfirmationUi()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return@launch
            }

            val mcpTools = container.mcpToolLoader.load(settings)
            val engine = container.createEngine(settings, mcpTools)
            val startedAt = System.currentTimeMillis()
            val sessionId = when {
                requestedSessionId > 0 &&
                    container.runLogRepository.getSession(requestedSessionId) != null -> requestedSessionId
                settings.activeSessionId > 0 &&
                    container.runLogRepository.getSession(settings.activeSessionId) != null -> settings.activeSessionId
                else -> container.runLogRepository.createSession()
            }

            // Previous turns become conversation context. Include attachment summaries (and a
            // bounded number of recent images) so follow-up questions about a just-sent image work,
            // without replaying every old tool call or unlimited image data.
            val priorRuns = container.runLogRepository.recentForSession(sessionId, 6).asReversed()
            val priorMessages = mutableListOf<ChatMessage>()
            var priorImageBudget = AttachmentPayloadBuilder.MAX_PRIOR_IMAGES_TOTAL
            val firstVisualIndex = priorRuns.size - AttachmentPayloadBuilder.PRIOR_VISUAL_RUNS
            priorRuns.forEachIndexed { index, run ->
                val runAttachments = container.runLogRepository.decodeAttachments(run.attachmentsJson)
                val budget = if (index >= firstVisualIndex) {
                    minOf(AttachmentPayloadBuilder.MAX_PRIOR_IMAGES_PER_RUN, priorImageBudget)
                } else 0
                val payload = if (runAttachments.isEmpty()) null else AttachmentPayloadBuilder.build(
                    runAttachments, budget, AttachmentPayloadBuilder.MAX_TEXT_PRIOR
                )
                priorImageBudget -= payload?.images?.size ?: 0
                val content = buildString {
                    append(run.goal.take(800))
                    if (payload != null && payload.contextText.isNotBlank()) {
                        append("\n\n").append(payload.contextText.take(6000))
                    }
                }
                priorMessages += ChatMessage("user", content, images = payload?.images.orEmpty())
                priorMessages += ChatMessage("assistant", run.summary.ifBlank { run.status }.take(1200))
            }
            val priorConversation = priorMessages.takeLast(12)

            val currentPayload = AttachmentPayloadBuilder.build(attachments)
            val result = engine.run(
                goal = goal,
                priorConversation = priorConversation,
                attachmentContext = currentPayload.contextText,
                currentImages = currentPayload.images
            )

            cleanupConfirmationUi()
            container.runLogRepository.save(
                sessionId, goal, result.status, startedAt, result.summary, result.steps, attachments
            )
            container.runtime.setStatus(result.status)
            container.runtime.setSummary(result.summary)

            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun cleanupConfirmationUi() {
        overlayJob?.cancel()
        overlayJob = null
        overlay?.hide()
        overlay = null
        questionOverlayJob?.cancel()
        questionOverlayJob = null
        questionOverlay?.hide()
        questionOverlay = null
        planReviewNoticeJob?.cancel()
        planReviewNoticeJob = null
    }

    private fun stopRun() {
        job?.cancel()
        job = null
        cleanupConfirmationUi()
        val container = (application as PhonePilotApp).container
        container.runtime.respond(ConfirmationDecision.STOP)
        container.runtime.clearPendingQuestion()
        container.runtime.clearPendingPlanReview()
        container.runtime.clearQueuedInstructions()
        container.runtime.setStatus(AgentStatus.CANCELLED)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.foreground_channel_name),
            NotificationManager.IMPORTANCE_LOW
        )
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(text: String): Notification {
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, AgentForegroundService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_console)
            .setContentTitle(getString(R.string.foreground_notification_title))
            .setContentText(text)
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .addAction(0, "停止", stopIntent)
            .build()
    }

    override fun onDestroy() {
        cleanupConfirmationUi()
        job?.cancel()
        scope.cancel()
        super.onDestroy()
    }
}
