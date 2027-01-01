package com.phonepilot.android.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.phonepilot.android.PhonePilotApp
import com.phonepilot.android.access.AutomationAccessibilityService
import com.phonepilot.android.agent.AgentRuntime
import com.phonepilot.android.agent.AgentStatus
import com.phonepilot.android.agent.ConfirmationDecision
import com.phonepilot.android.agent.PlanReviewDecision
import com.phonepilot.android.agent.StepInfo
import com.phonepilot.android.agent.UserAnswer
import com.phonepilot.android.attachments.ChatAttachment
import com.phonepilot.android.attachments.ChatAttachmentCodec
import com.phonepilot.android.data.AppSettings
import com.phonepilot.android.data.CapabilityAccess
import com.phonepilot.android.data.CapabilityCategory
import com.phonepilot.android.data.CapabilityPolicies
import com.phonepilot.android.data.PermissionMode
import com.phonepilot.android.data.RunLogRepository
import com.phonepilot.android.data.RunRecord
import com.phonepilot.android.data.SessionSummary
import com.phonepilot.android.mcp.McpServerConfig
import com.phonepilot.android.mcp.decodeMcpServers
import com.phonepilot.android.mcp.encodeMcpServers
import com.phonepilot.android.policy.AccessPolicy
import com.phonepilot.android.service.AgentForegroundService
import com.phonepilot.android.shell.RootManager
import com.phonepilot.android.schedule.ScheduledTask
import com.phonepilot.android.shell.ShizukuManager
import com.phonepilot.android.system.SystemAccess
import com.phonepilot.android.tools.Tool
import com.phonepilot.android.util.KeystoreCrypto
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.ExperimentalCoroutinesApi
import java.util.UUID

/** One persisted user→assistant exchange, rendered as a chat bubble. */
data class ChatTurn(
    val id: Long,
    val goal: String,
    val reply: String,
    val status: AgentStatus?,
    val steps: List<StepInfo>,
    val startedAt: Long,
    val attachments: List<ChatAttachment> = emptyList()
)

/** Manual screen-rotation choices offered from the chat top bar. */
enum class ScreenRotationOption(
    val label: String,
    val description: String,
    val value: Int?
) {
    AUTO("自动旋转", "跟随手机方向自动旋转", null),
    PORTRAIT("锁定竖屏", "始终竖屏显示", 0),
    LANDSCAPE("锁定横屏", "始终横屏显示", 1)
}

data class ScreenRotationState(val autoRotate: Boolean, val userRotation: Int) {
    val selectedOption: ScreenRotationOption?
        get() = if (autoRotate) ScreenRotationOption.AUTO
        else ScreenRotationOption.entries.firstOrNull { it.value == userRotation }
}

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val container = (application as PhonePilotApp).container

    val settings: StateFlow<AppSettings> = container.settingsRepository.flow
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    fun builtinTools(): List<Tool> = container.builtinTools()

    fun setToolEnabled(name: String, enabled: Boolean) {
        val current = settings.value.disabledTools
        val next = if (enabled) current - name else current + name
        viewModelScope.launch { container.settingsRepository.update(disabledTools = next) }
    }

    val runtimeState: StateFlow<AgentRuntime.UiState> = container.runtime.state
    val shizukuState: StateFlow<Boolean> = ShizukuManager.state

    private val _shellBackend = MutableStateFlow(container.shellGateway.backendName())
    val shellBackend: StateFlow<String?> = _shellBackend.asStateFlow()

    private val _pendingAttachments = MutableStateFlow<List<ChatAttachment>>(emptyList())
    val pendingAttachments: StateFlow<List<ChatAttachment>> = _pendingAttachments.asStateFlow()
    private val _attachmentImporting = MutableStateFlow(false)
    val attachmentImporting: StateFlow<Boolean> = _attachmentImporting.asStateFlow()
    private val _attachmentError = MutableStateFlow<String?>(null)
    val attachmentError: StateFlow<String?> = _attachmentError.asStateFlow()
    private val _screenRotation = MutableStateFlow(readScreenRotation())
    val screenRotation: StateFlow<ScreenRotationState> = _screenRotation.asStateFlow()
    private val _rotationMessage = MutableStateFlow<String?>(null)
    val rotationMessage: StateFlow<String?> = _rotationMessage.asStateFlow()

    private val _activeSessionId = MutableStateFlow(0L)
    val activeSessionId: StateFlow<Long> = _activeSessionId.asStateFlow()
    private val _sessionBusy = MutableStateFlow(false)
    val sessionBusy: StateFlow<Boolean> = _sessionBusy.asStateFlow()
    val sessions: StateFlow<List<SessionSummary>> = container.runLogRepository
        .observeSessionSummaries()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val recentRuns: StateFlow<List<RunRecord>> = container.runLogRepository.observeRecent(30)
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val scheduledTasks: StateFlow<List<ScheduledTask>> = container.scheduleManager.tasks

    /** Chronological conversation turns (oldest first) restored from Room. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val history: StateFlow<List<ChatTurn>> = _activeSessionId
        .flatMapLatest { sessionId ->
            if (sessionId <= 0) {
                flowOf(emptyList())
            } else {
                container.runLogRepository.observeChronological(sessionId, 40)
                    .map { records -> records.map { it.toChatTurn() } }
            }
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    // Poll the service instance as well as the service's own Flow: MIUI can rebind the service
    // without the Activity receiving a resume, and a stale "未开启" label is worse than a 1s poll.
    private val _accessibility = MutableStateFlow(
        container.automation.isConnected() || AutomationAccessibilityService.connected.value
    )
    val accessibility: StateFlow<Boolean> = _accessibility.asStateFlow()

    private val _overlayGranted = MutableStateFlow(Settings.canDrawOverlays(application))
    val overlayGranted: StateFlow<Boolean> = _overlayGranted.asStateFlow()
    private val _writeSettingsGranted = MutableStateFlow(SystemAccess.isWriteSettingsGranted(application))
    val writeSettingsGranted: StateFlow<Boolean> = _writeSettingsGranted.asStateFlow()
    private val _notificationsEnabled = MutableStateFlow(SystemAccess.areNotificationsEnabled(application))
    val notificationsEnabled: StateFlow<Boolean> = _notificationsEnabled.asStateFlow()
    private val _allFilesGranted = MutableStateFlow(SystemAccess.isAllFilesGranted(application))
    val allFilesGranted: StateFlow<Boolean> = _allFilesGranted.asStateFlow()

    init {
        _sessionBusy.value = true
        viewModelScope.launch {
            try {
                ensureActiveSession()
            } finally {
                _sessionBusy.value = false
            }
        }
        viewModelScope.launch {
            while (true) {
                _accessibility.value = container.automation.isConnected() ||
                    AutomationAccessibilityService.connected.value
                delay(1000)
            }
        }
    }

    private suspend fun ensureActiveSession() {
        val stored = container.settingsRepository.current().activeSessionId
        val all = container.runLogRepository.allSessions()
        val targetId = all.firstOrNull { it.id == stored }?.id
            ?: all.maxByOrNull { it.updatedAt }?.id
            ?: container.runLogRepository.createSession()
        _activeSessionId.value = targetId
        if (stored != targetId) {
            container.settingsRepository.update(activeSessionId = targetId)
        }
    }

    private fun RunRecord.toChatTurn(): ChatTurn = ChatTurn(
        id = id,
        goal = goal,
        reply = summary,
        status = runCatching { AgentStatus.valueOf(status) }.getOrNull(),
        steps = container.runLogRepository.decodeSteps(stepsJson),
        startedAt = startedAt,
        attachments = container.runLogRepository.decodeAttachments(attachmentsJson)
    )

    fun refreshCapabilities() {
        _accessibility.value = container.automation.isConnected() ||
            AutomationAccessibilityService.connected.value
        _overlayGranted.value = Settings.canDrawOverlays(getApplication())
        _writeSettingsGranted.value = SystemAccess.isWriteSettingsGranted(getApplication())
        _notificationsEnabled.value = SystemAccess.areNotificationsEnabled(getApplication())
        _allFilesGranted.value = SystemAccess.isAllFilesGranted(getApplication())
        ShizukuManager.refresh()
        _shellBackend.value = container.shellGateway.backendName()
        _screenRotation.value = readScreenRotation()
        viewModelScope.launch {
            // If Root was granted before, silently verify it is still valid. This never triggers
            // the root manager prompt for an app that has not been granted Root.
            RootManager.refresh()
            _shellBackend.value = container.shellGateway.backendName()
        }
    }

    fun requestRootPermission() {
        viewModelScope.launch {
            RootManager.requestRoot(90)
            _shellBackend.value = container.shellGateway.backendName()
        }
    }

    fun startRun(goal: String) {
        val sessionId = _activeSessionId.value
        if (sessionId <= 0 || _sessionBusy.value) return
        val attachments = _pendingAttachments.value
        val text = goal.trim()
        val effectiveGoal = if (text.isNotEmpty()) {
            text
        } else if (attachments.isNotEmpty()) {
            "请理解并描述我上传的附件。"
        } else {
            return
        }
        val intent = Intent(getApplication(), AgentForegroundService::class.java)
            .setAction(AgentForegroundService.ACTION_START)
            .putExtra(AgentForegroundService.EXTRA_GOAL, effectiveGoal)
            .putExtra(AgentForegroundService.EXTRA_SESSION_ID, sessionId)
        if (attachments.isNotEmpty()) {
            intent.putExtra(AgentForegroundService.EXTRA_ATTACHMENTS, ChatAttachmentCodec.encode(attachments))
        }
        ContextCompat.startForegroundService(getApplication(), intent)
        _pendingAttachments.value = emptyList()
        _attachmentError.value = null
    }

    fun importAttachments(uris: List<Uri>) {
        if (uris.isEmpty()) return
        // Avoid concurrent imports: two picker/paste operations could otherwise both pass the
        // max-8 check and race with a history clear or overwrite the pending list.
        if (_attachmentImporting.value) return
        val currentStatus = container.runtime.state.value.status
        if (currentStatus == AgentStatus.RUNNING || currentStatus == AgentStatus.WAITING_CONFIRMATION || currentStatus == AgentStatus.WAITING_USER || currentStatus == AgentStatus.WAITING_PLAN) return
        viewModelScope.launch {
            _attachmentImporting.value = true
            _attachmentError.value = null
            val errors = mutableListOf<String>()
            try {
                val current = _pendingAttachments.value
                val remaining = (MAX_PENDING_ATTACHMENTS - current.size).coerceAtLeast(0)
                if (uris.size > remaining) {
                    errors += "每条消息最多添加 $MAX_PENDING_ATTACHMENTS 个附件。"
                }
                val added = mutableListOf<ChatAttachment>()
                for (uri in uris.take(remaining)) {
                    try {
                        added += container.attachmentStore.import(uri)
                    } catch (e: Exception) {
                        errors += e.message ?: "读取附件失败"
                    }
                }
                // Do not overwrite an attachment added while a slow import was running.
                _pendingAttachments.value = _pendingAttachments.value + added
            } finally {
                _attachmentImporting.value = false
                _attachmentError.value = errors.takeIf { it.isNotEmpty() }?.joinToString("\n")
            }
        }
    }

    fun removePendingAttachment(id: String) {
        val target = _pendingAttachments.value.firstOrNull { it.id == id } ?: return
        _pendingAttachments.value = _pendingAttachments.value.filterNot { it.id == id }
        viewModelScope.launch { container.attachmentStore.delete(target) }
    }

    fun clearAttachmentError() {
        _attachmentError.value = null
    }

    fun stopRun() {
        val intent = Intent(getApplication(), AgentForegroundService::class.java)
            .setAction(AgentForegroundService.ACTION_STOP)
        getApplication<Application>().startService(intent)
    }

    fun addScheduledTask(title: String, goal: String, triggerAt: Long, repeat: String): Boolean =
        container.scheduleManager.add(title, goal, triggerAt, repeat) != null

    fun removeScheduledTask(id: String) = container.scheduleManager.remove(id)

    fun setScheduledTaskEnabled(id: String, enabled: Boolean) =
        container.scheduleManager.setEnabled(id, enabled)

    /**
     * Queue a message for a running task. The agent injects it before its next cloud request;
     * if it has already produced a final answer, it continues with this instruction instead.
     */
    fun queueInstruction(text: String): Boolean {
        val status = container.runtime.state.value.status
        if (status != AgentStatus.RUNNING && status != AgentStatus.WAITING_CONFIRMATION && status != AgentStatus.WAITING_USER && status != AgentStatus.WAITING_PLAN) return false
        return container.runtime.enqueueInstruction(text) != null
    }

    fun removeQueuedInstruction(id: Long) = container.runtime.removeQueuedInstruction(id)

    fun respond(decision: ConfirmationDecision) = container.runtime.respond(decision)

    fun answerQuestion(answer: UserAnswer) = container.runtime.answerQuestion(answer)

    fun respondPlanReview(decision: PlanReviewDecision, feedback: String = "") =
        container.runtime.respondPlanReview(decision, feedback)

    fun requestShizukuPermission() = ShizukuManager.requestPermissionIfNeeded()

    fun saveModel(baseUrl: String, model: String) {
        viewModelScope.launch { container.settingsRepository.update(baseUrl = baseUrl, model = model) }
    }

    fun saveApiKey(key: String) {
        viewModelScope.launch { container.settingsRepository.setApiKey(key) }
    }

    fun setPermissionMode(mode: PermissionMode) {
        if (mode == PermissionMode.CUSTOM) return
        viewModelScope.launch {
            container.settingsRepository.update(permissionMode = mode, capabilityPolicyJson = "")
        }
    }

    fun setCapabilityAccess(category: CapabilityCategory, access: CapabilityAccess) {
        viewModelScope.launch {
            val current = CapabilityPolicies.effective(container.settingsRepository.current())
            storeCapabilityPolicy(current + (category to access))
        }
    }

    fun setAllCapabilityAccess(access: CapabilityAccess) {
        viewModelScope.launch { storeCapabilityPolicy(CapabilityPolicies.all(access)) }
    }

    private suspend fun storeCapabilityPolicy(policy: Map<CapabilityCategory, CapabilityAccess>) {
        val mode = CapabilityPolicies.standardModeFor(policy) ?: PermissionMode.CUSTOM
        container.settingsRepository.update(
            permissionMode = mode,
            capabilityPolicyJson = if (mode == PermissionMode.CUSTOM) CapabilityPolicies.encode(policy) else ""
        )
    }

    fun addMcpServer(name: String, url: String, token: String) {
        val cleanName = name.trim().take(40)
        val cleanUrl = url.trim().take(800)
        if (cleanName.isEmpty() || !(cleanUrl.startsWith("https://") || cleanUrl.startsWith("http://"))) return
        viewModelScope.launch {
            val current = decodeMcpServers(container.settingsRepository.current().mcpServersJson).toMutableList()
            if (current.size >= 8 || current.any { it.url == cleanUrl }) return@launch
            current += McpServerConfig(
                id = UUID.randomUUID().toString(),
                name = cleanName,
                url = cleanUrl,
                enabled = true,
                tokenEncrypted = if (token.isBlank()) "" else KeystoreCrypto.encrypt(token.trim())
            )
            container.settingsRepository.update(mcpServersJson = encodeMcpServers(current))
        }
    }

    fun setMcpServerEnabled(id: String, enabled: Boolean) {
        viewModelScope.launch {
            val current = decodeMcpServers(container.settingsRepository.current().mcpServersJson)
            container.settingsRepository.update(
                mcpServersJson = encodeMcpServers(current.map { if (it.id == id) it.copy(enabled = enabled) else it })
            )
        }
    }

    fun removeMcpServer(id: String) {
        viewModelScope.launch {
            val current = decodeMcpServers(container.settingsRepository.current().mcpServersJson)
            container.settingsRepository.update(
                mcpServersJson = encodeMcpServers(current.filterNot { it.id == id })
            )
        }
    }

    fun setEnableImages(enabled: Boolean) {
        viewModelScope.launch { container.settingsRepository.update(enableImages = enabled) }
    }

    fun setShowRootFeatures(enabled: Boolean) {
        viewModelScope.launch { container.settingsRepository.update(showRootFeatures = enabled) }
    }

    fun setLongTermGoal(goal: String) {
        viewModelScope.launch {
            container.settingsRepository.update(longTermGoal = goal.trim().take(2000))
        }
    }

    fun setPlanMode(enabled: Boolean) {
        viewModelScope.launch { container.settingsRepository.update(planMode = enabled) }
    }

    private fun readScreenRotation(): ScreenRotationState {
        val resolver = getApplication<Application>().contentResolver
        val autoRotate = runCatching {
            Settings.System.getInt(resolver, Settings.System.ACCELEROMETER_ROTATION, 0) == 1
        }.getOrDefault(false)
        val userRotation = runCatching {
            Settings.System.getInt(resolver, Settings.System.USER_ROTATION, 0)
        }.getOrDefault(0)
        return ScreenRotationState(autoRotate, userRotation)
    }

    fun refreshScreenRotation() {
        _screenRotation.value = readScreenRotation()
    }

    fun clearRotationMessage() {
        _rotationMessage.value = null
    }

    /**
     * Manual rotation control. Like other UI buttons this is a direct user action, so the AI's
     * read-only permission mode does not block it. WRITE_SETTINGS is tried first (no Root), then
     * the Root/Shizuku shell as the fallback.
     */
    fun setScreenRotation(option: ScreenRotationOption) {
        viewModelScope.launch {
            val direct = if (option.value == null) {
                container.deviceController.setAutoRotate(true)
            } else {
                container.deviceController.setRotationLocked(option.value)
            }
            if (direct) {
                val updated = readScreenRotation()
                _screenRotation.value = updated
                val applied = if (option == ScreenRotationOption.AUTO) updated.autoRotate
                else !updated.autoRotate && updated.userRotation == option.value
                _rotationMessage.value = if (applied) "已设为${option.label}（系统权限直写，无 Shell）"
                else "系统设置已写入，但读取到旋转设置还没有变化"
                return@launch
            }
            val timeout = settings.value.shellTimeoutSeconds.coerceIn(5, 120)
            val command = if (option.value == null) {
                "settings put system accelerometer_rotation 1"
            } else {
                "settings put system accelerometer_rotation 0; settings put system user_rotation ${option.value}"
            }
            val result = container.shellGateway.execute(command, timeout)
            val updated = readScreenRotation()
            _screenRotation.value = updated
            val detail = (result.stderr + "\n" + result.stdout).trim().take(160)
            val message = when {
                result.timedOut -> "旋转设置超时：请检查“修改系统设置”权限或 Root / Shizuku 授权"
                result.exitCode != 0 -> "旋转设置失败：${detail.ifBlank { "Shell 退出码 ${result.exitCode}" }}"
                else -> {
                    val applied = if (option == ScreenRotationOption.AUTO) {
                        updated.autoRotate
                    } else {
                        !updated.autoRotate && updated.userRotation == option.value
                    }
                    if (applied) "已设为${option.label}"
                    else "命令已执行，但系统旋转设置没有变化"
                }
            }
            _rotationMessage.value = message
        }
    }

    fun setMaxSteps(value: Int) {
        // 0 means no step limit; other values keep the existing 1..40 range (0 must not be
        // produced by clamping a negative number, so handle it explicitly).
        val normalized = if (value == 0) 0 else value.coerceIn(1, 40)
        viewModelScope.launch { container.settingsRepository.update(maxSteps = normalized) }
    }

    fun setShellTimeout(value: Int) {
        viewModelScope.launch { container.settingsRepository.update(shellTimeoutSeconds = value.coerceIn(1, 120)) }
    }

    fun setFileReadLimit(kilobytes: Int) {
        viewModelScope.launch {
            container.settingsRepository.update(
                fileReadMaxBytes = kilobytes.coerceIn(1, 4096) * 1024
            )
        }
    }

    fun setAppLists(whitelistText: String, blacklistText: String) {
        val whitelist = AccessPolicy.parseLines(whitelistText)
        val blacklist = AccessPolicy.parseLines(blacklistText)
        viewModelScope.launch {
            container.settingsRepository.update(appWhitelist = whitelist, appBlacklist = blacklist)
        }
    }

    fun setFileLists(whitelistText: String, blacklistText: String) {
        val whitelist = AccessPolicy.parseLines(whitelistText)
        val blacklist = AccessPolicy.parseLines(blacklistText)
        viewModelScope.launch {
            container.settingsRepository.update(fileWhitelist = whitelist, fileBlacklist = blacklist)
        }
    }

    fun clearHistory() {
        val status = container.runtime.state.value.status
        if (status == AgentStatus.RUNNING || status == AgentStatus.WAITING_CONFIRMATION || status == AgentStatus.WAITING_USER || status == AgentStatus.WAITING_PLAN) return
        // A slow attachment import could otherwise recreate files/list entries after the clear.
        if (_attachmentImporting.value || _sessionBusy.value) return
        val sessionId = _activeSessionId.value
        if (sessionId <= 0) return
        _sessionBusy.value = true
        viewModelScope.launch {
            try {
                val runs = container.runLogRepository.runsForSession(sessionId)
                container.runLogRepository.clearSession(sessionId)
                deleteAttachments(runs)
                discardPendingAttachments()
                container.runtime.reset()
            } finally {
                _sessionBusy.value = false
            }
        }
    }

    private suspend fun discardPendingAttachments() {
        val pending = _pendingAttachments.value
        _pendingAttachments.value = emptyList()
        _attachmentError.value = null
        pending.forEach { attachment ->
            runCatching { container.attachmentStore.delete(attachment) }
        }
    }

    private suspend fun deleteAttachments(runs: List<RunRecord>) {
        for (run in runs) {
            container.runLogRepository.decodeAttachments(run.attachmentsJson).forEach { attachment ->
                runCatching { container.attachmentStore.delete(attachment) }
            }
        }
    }

    /** Switch the visible conversation. Session actions are blocked while a run is active. */
    fun selectSession(sessionId: Long) {
        if (sessionId == _activeSessionId.value) return
        val status = container.runtime.state.value.status
        if (status == AgentStatus.RUNNING || status == AgentStatus.WAITING_CONFIRMATION || status == AgentStatus.WAITING_USER || status == AgentStatus.WAITING_PLAN) return
        if (_attachmentImporting.value || _sessionBusy.value) return
        _sessionBusy.value = true
        viewModelScope.launch {
            try {
                if (container.runLogRepository.getSession(sessionId) == null) return@launch
                discardPendingAttachments()
                container.runtime.reset()
                _activeSessionId.value = sessionId
                container.settingsRepository.update(activeSessionId = sessionId)
            } finally {
                _sessionBusy.value = false
            }
        }
    }

    /** Start a fresh conversation; an already-empty selected session is reused. */
    fun newSession() {
        val status = container.runtime.state.value.status
        if (status == AgentStatus.RUNNING || status == AgentStatus.WAITING_CONFIRMATION || status == AgentStatus.WAITING_USER || status == AgentStatus.WAITING_PLAN) return
        if (_attachmentImporting.value || _sessionBusy.value) return
        _sessionBusy.value = true
        viewModelScope.launch {
            try {
                val currentId = _activeSessionId.value
                if (currentId > 0 && container.runLogRepository.getSession(currentId) != null &&
                    container.runLogRepository.runCount(currentId) == 0
                ) {
                    container.runtime.reset()
                    return@launch
                }
                discardPendingAttachments()
                val newId = container.runLogRepository.createSession()
                container.runtime.reset()
                _activeSessionId.value = newId
                container.settingsRepository.update(activeSessionId = newId)
            } finally {
                _sessionBusy.value = false
            }
        }
    }

    /** Delete a session, its turns and their attachment files. Never deletes the last empty slot. */
    fun deleteSession(sessionId: Long) {
        val status = container.runtime.state.value.status
        if (status == AgentStatus.RUNNING || status == AgentStatus.WAITING_CONFIRMATION || status == AgentStatus.WAITING_USER || status == AgentStatus.WAITING_PLAN) return
        if (_attachmentImporting.value || _sessionBusy.value) return
        _sessionBusy.value = true
        viewModelScope.launch {
            try {
                if (container.runLogRepository.getSession(sessionId) == null) return@launch
                val wasActive = _activeSessionId.value == sessionId
                val runs = container.runLogRepository.runsForSession(sessionId)
                if (wasActive) {
                    discardPendingAttachments()
                    container.runtime.reset()
                }
                container.runLogRepository.deleteSession(sessionId)
                deleteAttachments(runs)
                if (wasActive) {
                    val remaining = container.runLogRepository.allSessions()
                    val nextId = remaining.maxByOrNull { it.updatedAt }?.id
                        ?: container.runLogRepository.createSession()
                    _activeSessionId.value = nextId
                    container.settingsRepository.update(activeSessionId = nextId)
                }
            } finally {
                _sessionBusy.value = false
            }
        }
    }

    companion object {
        const val MAX_PENDING_ATTACHMENTS = 8
    }
}
