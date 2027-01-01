package com.phonepilot.android.ui

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Base64
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.animation.AnimatedVisibility
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.phonepilot.android.BuildConfig
import com.phonepilot.android.R
import com.phonepilot.android.agent.AgentRuntime
import com.phonepilot.android.agent.AgentStatus
import com.phonepilot.android.agent.AgentTask
import com.phonepilot.android.agent.ConfirmationDecision
import com.phonepilot.android.agent.ConfirmationRequest
import com.phonepilot.android.agent.PlanReviewDecision
import com.phonepilot.android.agent.QueuedInstruction
import com.phonepilot.android.agent.StepInfo
import com.phonepilot.android.agent.UserAnswer
import com.phonepilot.android.agent.UserQuestion
import com.phonepilot.android.attachments.ChatAttachment
import com.phonepilot.android.data.PermissionMode
import com.phonepilot.android.data.SessionSummary
import com.phonepilot.android.util.RuntimeLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    vm: MainViewModel,
    onOpenSettings: () -> Unit,
    onOpenLogs: () -> Unit,
    onOpenTasks: () -> Unit,
    onOpenMore: () -> Unit
) {
    val settings by vm.settings.collectAsState()
    val runtime by vm.runtimeState.collectAsState()
    val history by vm.history.collectAsState()
    val accessibility by vm.accessibility.collectAsState()
    val shellBackend by vm.shellBackend.collectAsState()
    val screenRotation by vm.screenRotation.collectAsState()
    val rotationMessage by vm.rotationMessage.collectAsState()
    val sessions by vm.sessions.collectAsState()
    val activeSessionId by vm.activeSessionId.collectAsState()
    val sessionBusy by vm.sessionBusy.collectAsState()
    val automationLabel = when {
        accessibility -> "无障碍"
        shellBackend != null -> "${shellBackend} 回退"
        else -> "未就绪"
    }
    val automationReady = accessibility || shellBackend != null

    var goal by rememberSaveable { mutableStateOf("") }
    var showClearDialog by rememberSaveable { mutableStateOf(false) }
    var showGoalDialog by rememberSaveable { mutableStateOf(false) }
    var goalDraft by rememberSaveable { mutableStateOf("") }
    var showFeedbackDialog by rememberSaveable { mutableStateOf(false) }
    var feedbackDraft by rememberSaveable { mutableStateOf("") }
    var showRotationDialog by rememberSaveable { mutableStateOf(false) }
    var sessionToDelete by remember { mutableStateOf<SessionSummary?>(null) }
    val scrollState = rememberScrollState()
    val coroutineScope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    var sidePanelOpen by rememberSaveable { mutableStateOf(false) }
    var sidePanelTab by rememberSaveable { mutableStateOf("trace") }
    val running = runtime.status == AgentStatus.RUNNING ||
        runtime.status == AgentStatus.WAITING_CONFIRMATION ||
        runtime.status == AgentStatus.WAITING_USER || runtime.status == AgentStatus.WAITING_PLAN
    val context = LocalContext.current
    val clipboard = remember(context) { context.getSystemService(ClipboardManager::class.java) }
    val pendingAttachments by vm.pendingAttachments.collectAsState()
    val attachmentImporting by vm.attachmentImporting.collectAsState()
    val attachmentError by vm.attachmentError.collectAsState()
    val canManageSessions = !running && !attachmentImporting && !sessionBusy
    val activeSession = sessions.firstOrNull { it.id == activeSessionId }
    val attachmentPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) vm.importAttachments(uris)
    }
    val attachFile: () -> Unit = { attachmentPicker.launch(arrayOf("*/*")) }
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) vm.importAttachments(uris)
    }
    val attachPhoto: () -> Unit = { photoPicker.launch(arrayOf("image/*")) }
    var voiceListening by remember { mutableStateOf(false) }
    var speechRecognizer by remember { mutableStateOf<SpeechRecognizer?>(null) }
    val systemSpeech = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        voiceListening = false
        val text = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            ?.firstOrNull()?.trim().orEmpty()
        if (text.isNotEmpty()) {
            goal = if (goal.isBlank()) text else goal.trimEnd() + " " + text
            RuntimeLog.info("Voice", "system activity result: ${text.length} chars")
            Toast.makeText(context, "已输入语音，可检查后发送", Toast.LENGTH_SHORT).show()
        } else if (result.resultCode != Activity.RESULT_CANCELED) {
            RuntimeLog.warn("Voice", "system activity returned no text (resultCode=${result.resultCode})")
            Toast.makeText(context, "没有识别到语音", Toast.LENGTH_SHORT).show()
        }
    }
    fun beginVoice() {
        val appContext = context.applicationContext
        if (!SpeechRecognizer.isRecognitionAvailable(appContext)) {
            RuntimeLog.warn("Voice", "isRecognitionAvailable=false; speech service unavailable or not visible")
            Toast.makeText(context, "此设备没有可用的语音识别服务", Toast.LENGTH_SHORT).show()
            return
        }
        val recognizer = speechRecognizer ?: runCatching {
            SpeechRecognizer.createSpeechRecognizer(appContext)
        }.onFailure { RuntimeLog.error("Voice", "createSpeechRecognizer failed", it) }.getOrNull()?.also { speechRecognizer = it }
        if (recognizer == null) {
            RuntimeLog.warn("Voice", "speech recognizer is null")
            Toast.makeText(context, "无法启动语音识别", Toast.LENGTH_SHORT).show()
            return
        }
        var fallbackTried = false
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                RuntimeLog.info("Voice", "onReadyForSpeech")
                Toast.makeText(context, "请说话；再说一次会追加文字", Toast.LENGTH_SHORT).show()
            }
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit
            override fun onError(error: Int) {
                voiceListening = false
                RuntimeLog.warn("Voice", "onError code=$error")
                if (error == SpeechRecognizer.ERROR_CLIENT || error == SpeechRecognizer.ERROR_SERVER) {
                    if (fallbackTried) return
                    fallbackTried = true
                    RuntimeLog.info("Voice", "falling back to system RecognizeSpeech activity")
                    runCatching { systemSpeech.launch(voiceActivityIntent()) }.onFailure {
                        RuntimeLog.error("Voice", "fallback speech activity failed", it)
                        Toast.makeText(context, "语音识别不可用：没有可用的识别服务", Toast.LENGTH_SHORT).show()
                    }
                } else {
                    Toast.makeText(context, "语音识别：${speechErrorMessage(error)}", Toast.LENGTH_SHORT).show()
                }
            }
            override fun onResults(results: Bundle?) {
                voiceListening = false
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()?.trim().orEmpty()
                if (text.isEmpty()) {
                    RuntimeLog.warn("Voice", "onResults: empty text")
                    Toast.makeText(context, "没有识别到语音", Toast.LENGTH_SHORT).show()
                } else {
                    goal = if (goal.isBlank()) text else goal.trimEnd() + " " + text
                    RuntimeLog.info("Voice", "onResults: ${text.length} chars")
                    Toast.makeText(context, "已输入语音，可检查后发送", Toast.LENGTH_SHORT).show()
                }
            }
            override fun onPartialResults(partialResults: Bundle?) = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, Locale.getDefault().toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
            putExtra(RecognizerIntent.EXTRA_PROMPT, "向 AI控制台 说话")
        }
        runCatching {
            recognizer.startListening(intent)
            voiceListening = true
            RuntimeLog.info("Voice", "startListening requested")
        }.onFailure {
            voiceListening = false
            RuntimeLog.error("Voice", "startListening failed", it)
            Toast.makeText(context, "语音识别启动失败：${it.message ?: "未知错误"}", Toast.LENGTH_SHORT).show()
        }
    }
    val voicePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) beginVoice() else Toast.makeText(context, "需要录音权限才能使用语音输入", Toast.LENGTH_SHORT).show()
    }
    val toggleVoice: () -> Unit = {
        if (voiceListening) {
            runCatching { speechRecognizer?.stopListening() }
            voiceListening = false
        } else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            beginVoice()
        } else {
            voicePermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            runCatching { speechRecognizer?.destroy() }
            speechRecognizer = null
            voiceListening = false
        }
    }
    val pasteFromClipboard: () -> Unit = {
        val clip = runCatching { clipboard?.primaryClip }.getOrNull()
        val item = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)
        if (clip == null || item == null) {
            Toast.makeText(context, "剪贴板为空", Toast.LENGTH_SHORT).show()
        } else {
            val uri = item.uri
            val mime = runCatching {
                uri?.let { context.contentResolver.getType(it) }
            }.getOrNull() ?: clip.description?.getMimeType(0)
            if (uri != null && mime != null && !mime.startsWith("text/")) {
                vm.importAttachments(listOf(uri))
            } else {
                val pasted = runCatching { item.coerceToText(context)?.toString() }
                    .getOrNull().orEmpty()
                if (pasted.isEmpty()) {
                    Toast.makeText(context, "剪贴板没有可粘贴的内容", Toast.LENGTH_SHORT).show()
                } else {
                    goal = if (goal.isEmpty()) pasted else goal + pasted
                }
            }
        }
    }

    // The service saves a finished run to Room and then sets the terminal runtime state. Once the
    // last saved turn equals the runtime turn, render it only once (with its live step details).
    val currentIsLastSaved = runtime.status != AgentStatus.IDLE && history.lastOrNull()?.let { turn ->
        turn.goal == runtime.goal && turn.reply == runtime.summary && turn.status == runtime.status &&
            turn.attachments == runtime.attachments
    } == true
    val shownHistory = if (currentIsLastSaved) history.dropLast(1) else history
    val panelSteps = if (runtime.status != AgentStatus.IDLE) runtime.steps
    else history.lastOrNull()?.steps.orEmpty()
    val panelPlan = runtime.currentPlan ?: planFromSteps(panelSteps)
    val panelStatus = if (runtime.status != AgentStatus.IDLE) statusLabel(runtime.status)
    else history.lastOrNull()?.status?.let(::statusLabel) ?: "空闲"

    LaunchedEffect(activeSessionId, shownHistory, runtime.status, runtime.steps.size) {
        scrollState.animateScrollTo(scrollState.maxValue)
    }

    BackHandler(enabled = drawerState.isOpen) {
        coroutineScope.launch { drawerState.close() }
    }

    LaunchedEffect(rotationMessage) {
        rotationMessage?.let { message ->
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            vm.clearRotationMessage()
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            WorkspaceDrawer(
                sessions = sessions,
                activeSessionId = activeSessionId,
                canManage = canManageSessions,
                busy = sessionBusy,
                onNewSession = {
                    vm.newSession()
                    coroutineScope.launch { drawerState.close() }
                },
                onSelectSession = { session ->
                    vm.selectSession(session.id)
                    coroutineScope.launch { drawerState.close() }
                },
                onDeleteSession = { sessionToDelete = it },
                onClose = { coroutineScope.launch { drawerState.close() } }
            )
        }
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .imePadding()
        ) {
            ChatHeader(
                automationLabel = automationLabel,
                automationReady = automationReady,
                shellBackend = shellBackend,
                planMode = settings.planMode,
                longTermGoal = settings.longTermGoal,
                rotationEnabled = !running && !attachmentImporting,
                clearEnabled = !running && !attachmentImporting,
                onOpenWorkspace = { coroutineScope.launch { drawerState.open() } },
                onOpenSidePanel = { sidePanelOpen = true },
                onOpenRotation = {
                    vm.refreshScreenRotation()
                    showRotationDialog = true
                },
                onClear = { showClearDialog = true },
                onOpenSettings = onOpenSettings
            )

            if (!settings.isModelConfigured) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("还没有配置 AI 模型", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = onOpenSettings) { Text("去设置") }
                    }
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(scrollState)
                        .padding(horizontal = 16.dp)
                        .padding(top = 8.dp, bottom = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(26.dp)
                ) {
                    if (shownHistory.isEmpty() && runtime.status == AgentStatus.IDLE) {
                        EmptyChatIntro(onPick = { goal = it })
                    }

                    shownHistory.forEach { turn ->
                        key(turn.id) {
                            ChatHistoryTurn(
                                turn = turn,
                                onRetry = if (!running && pendingAttachments.isEmpty() && turn.attachments.isEmpty()) {
                                    { vm.startRun(turn.goal) }
                                } else null
                            )
                        }
                    }

                    if (runtime.status != AgentStatus.IDLE) {
            key(runtime.runSerial) {
                CurrentRuntimeTurn(
                    runtime = runtime,
                    onRetry = if (!running && pendingAttachments.isEmpty() &&
                        runtime.attachments.isEmpty() && runtime.goal.isNotBlank()
                    ) {
                        { vm.startRun(runtime.goal) }
                    } else null
                )
            }
                    }
                }

                if (scrollState.maxValue - scrollState.value > 180) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerLowest,
                        shadowElevation = 4.dp,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 12.dp, bottom = 12.dp)
                            .size(42.dp)
                            .clip(CircleShape)
                            .clickable {
                                coroutineScope.launch { scrollState.animateScrollTo(scrollState.maxValue) }
                            }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                painter = painterResource(R.drawable.ic_expand_more),
                                contentDescription = "回到底部",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            PendingAttachmentsBar(
                attachments = pendingAttachments,
                importing = attachmentImporting,
                error = attachmentError,
                enabled = !running && !attachmentImporting,
                onRemove = vm::removePendingAttachment,
                onDismissError = vm::clearAttachmentError
            )
            if (pendingAttachments.isNotEmpty() && !running && !attachmentImporting) {
                AttachmentQuickSuggestions(onPick = { goal = it })
            }

            if (running && runtime.queuedInstructions.isNotEmpty()) {
                QueuedInstructionsBar(
                    items = runtime.queuedInstructions,
                    onRemove = vm::removeQueuedInstruction
                )
            }

            runtime.pendingConfirmation?.let { request ->
                PendingConfirmationCard(request = request, onRespond = vm::respond)
            }
            runtime.pendingQuestion?.let { question ->
                PendingQuestionCard(
                    question = question,
                    onAnswer = vm::answerQuestion,
                    onSkip = { vm.answerQuestion(UserAnswer(skipped = true)) }
                )
            }
            runtime.pendingPlanReview?.let { plan ->
                PendingPlanReviewCard(
                    plan = plan,
                    onOpenPlan = {
                        sidePanelTab = "plan"
                        sidePanelOpen = true
                    },
                    onApprove = { vm.respondPlanReview(PlanReviewDecision.APPROVE) },
                    onRequestChanges = { feedback ->
                        vm.respondPlanReview(PlanReviewDecision.REQUEST_CHANGES, feedback)
                    }
                )
            }

            val canSend = (goal.isNotBlank() || pendingAttachments.isNotEmpty()) &&
                !attachmentImporting && settings.isModelConfigured
            ChatComposer(
                goal = goal,
                onGoalChange = { goal = it },
                running = running,
                canSend = canSend,
                modelName = settings.model,
                modelConfigured = settings.isModelConfigured,
                permissionMode = settings.permissionMode,
                onSelectPermission = vm::setPermissionMode,
                onOpenModelSettings = onOpenSettings,
                attachEnabled = !running && !attachmentImporting,
                voiceListening = voiceListening,
                longTermGoal = settings.longTermGoal,
                planMode = settings.planMode,
                onAttach = attachFile,
                onPhoto = attachPhoto,
                onVoice = toggleVoice,
                onPaste = pasteFromClipboard,
                onOpenGoal = {
                    goalDraft = settings.longTermGoal
                    showGoalDialog = true
                },
                onTogglePlan = {
                    val next = !settings.planMode
                    vm.setPlanMode(next)
                    Toast.makeText(
                        context,
                        if (next) "已进入计划模式：只读观察并给出计划" else "已退出计划模式",
                        Toast.LENGTH_SHORT
                    ).show()
                },
                onOpenFeedback = {
                    feedbackDraft = ""
                    showFeedbackDialog = true
                },
                onOpenLogs = onOpenLogs,
                canQueue = canSend,
                onQueue = {
                    if (vm.queueInstruction(goal)) {
                        goal = ""
                        Toast.makeText(context, "已排队：将在下一步注入模型", Toast.LENGTH_SHORT).show()
                    }
                },
                onSend = {
                    vm.startRun(goal)
                    goal = ""
                },
                onStop = vm::stopRun
            )
            MainBottomNav(selected = "chat", onSelect = { tab ->
                when (tab) {
                    "tasks" -> onOpenTasks()
                    "more" -> onOpenMore()
                }
            })
        }
    }
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text("清空当前会话？") },
            text = {
                Text(
                    "将删除当前会话「${activeSession?.title ?: "当前会话"}」的全部对话记录、本地附件和模型上下文" +
                        "（当前 ${history.size} 轮）。会话本身保留，此操作不可撤销。"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showClearDialog = false
                    vm.clearHistory()
                }) { Text("清空") }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) { Text("取消") }
            }
        )
    }

    sessionToDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { sessionToDelete = null },
            title = { Text("删除会话？") },
            text = {
                Text("将删除「${target.title}」及其 ${target.turnCount} 轮记录和本地附件，不可恢复。")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        sessionToDelete = null
                        vm.deleteSession(target.id)
                    },
                    enabled = canManageSessions
                ) { Text("删除") }
            },
            dismissButton = {
                TextButton(onClick = { sessionToDelete = null }) { Text("取消") }
            }
        )
    }

    if (showGoalDialog) {
        AlertDialog(
            onDismissRequest = { showGoalDialog = false },
            title = { Text("长期任务目标") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "保存后会附在之后每次运行给模型的系统提示里，跨对话和重启保留。它是背景目标，不是自动执行命令。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = goalDraft,
                        onValueChange = { if (it.length <= 2000) goalDraft = it },
                        placeholder = { Text("例如：让手机保持流畅、省电；长期帮我管理某个应用…") },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 3,
                        maxLines = 7
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.setLongTermGoal(goalDraft)
                    showGoalDialog = false
                }) { Text("保存") }
            },
            dismissButton = {
                Row {
                    if (settings.longTermGoal.isNotBlank()) {
                        TextButton(onClick = {
                            vm.setLongTermGoal("")
                            goalDraft = ""
                            showGoalDialog = false
                        }) { Text("清除") }
                    }
                    TextButton(onClick = { showGoalDialog = false }) { Text("取消") }
                }
            }
        )
    }

    if (showFeedbackDialog) {
        AlertDialog(
            onDismissRequest = { showFeedbackDialog = false },
            title = { Text("反馈") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "说说哪里不好用、遇到什么问题，或希望增加什么。将打开系统分享面板，由你选择应用发送；AI控制台不会自动上传。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = feedbackDraft,
                        onValueChange = { if (it.length <= 2000) feedbackDraft = it },
                        placeholder = { Text("反馈内容…") },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 3,
                        maxLines = 6
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val feedbackText = buildString {
                            append(feedbackDraft.trim())
                            append("\n\n—— AI控制台 ").append(BuildConfig.VERSION_NAME)
                            append("\n模型：").append(settings.model.ifBlank { "未配置" })
                            append("\n会话：").append(history.size).append(" 轮")
                            append("\n权限：").append(permissionLabel(settings.permissionMode))
                            append("\n计划模式：").append(if (settings.planMode) "开" else "关")
                        }
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, "AI控制台反馈")
                            putExtra(Intent.EXTRA_TEXT, feedbackText)
                        }
                        runCatching {
                            context.startActivity(Intent.createChooser(send, "发送反馈"))
                        }.onFailure {
                            Toast.makeText(context, "没有可用于分享的应用", Toast.LENGTH_SHORT).show()
                        }
                        showFeedbackDialog = false
                    },
                    enabled = feedbackDraft.isNotBlank()
                ) { Text("发送…") }
            },
            dismissButton = {
                TextButton(onClick = { showFeedbackDialog = false }) { Text("取消") }
            }
        )
    }

    if (showRotationDialog) {
        ScreenRotationDialog(
            state = screenRotation,
            onDismissRequest = { showRotationDialog = false },
            onSelect = { option ->
                showRotationDialog = false
                vm.setScreenRotation(option)
            }
        )
    }

    if (sidePanelOpen) {
        AgentSidePanel(
            data = AgentSidePanelData(
                status = panelStatus,
                goal = if (runtime.status != AgentStatus.IDLE) runtime.goal
                else history.lastOrNull()?.goal.orEmpty(),
                model = settings.model,
                permission = permissionLabel(settings.permissionMode),
                planMode = settings.planMode,
                automation = automationLabel,
                shellBackend = shellBackend,
                maxSteps = settings.maxSteps,
                queuedCount = runtime.queuedInstructions.size,
                tasks = runtime.tasks,
                steps = panelSteps,
                plan = panelPlan,
                planPending = runtime.pendingPlanReview != null
            ),
            selectedTab = sidePanelTab,
            onSelectTab = { sidePanelTab = it },
            onDismiss = { sidePanelOpen = false },
            onOpenLogs = {
                sidePanelOpen = false
                onOpenLogs()
            }
        )
    }
}

@Composable
private fun ScreenRotationDialog(
    state: ScreenRotationState,
    onDismissRequest: () -> Unit,
    onSelect: (ScreenRotationOption) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text("屏幕旋转") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    "当前：${state.selectedOption?.label ?: "锁定（${state.userRotation}）"}",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.height(4.dp))
                ScreenRotationOption.entries.forEach { option ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onSelect(option) }
                            .padding(vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = state.selectedOption == option,
                            onClick = null
                        )
                        Text(
                            option.label,
                            modifier = Modifier.padding(start = 4.dp),
                            style = MaterialTheme.typography.bodyLarge
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "点选后立即生效。优先使用“修改系统设置”权限（无 Root）；未授权时回退到可用的 Root / Shizuku Shell。这是手动按钮，不受 AI 的只读/完全权限限制。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismissRequest) { Text("关闭") }
        }
    )
}

@Composable
private fun EmptyChatIntro(onPick: (String) -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 4.dp, end = 4.dp, top = 22.dp)
    ) {
        Box(
            modifier = Modifier
                .size(52.dp)
                .clip(RoundedCornerShape(17.dp))
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Text(
                "AI",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
        }
        Spacer(Modifier.height(16.dp))
        Text(
            "今天想让 AI 做什么？",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(Modifier.height(6.dp))
        Text(
            "直接描述目标。可以上传图片、视频或文件；也可以让 AI 检查格式、查看压缩包、处理媒体或安全探测镜像。",
            style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 22.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(22.dp))
        Text(
            "常用入口",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary
        )
        Spacer(Modifier.height(6.dp))
        listOf(
            Triple("看屏幕并操作", "先看一下当前屏幕，然后按我的要求操作：", "无障碍读屏、点击、输入和滑动"),
            Triple("检查文件 / 压缩包", "检查我接下来选择的文件；如果是压缩包，先列出内容，不修改原文件。", "file_inspect · file_archive list"),
            Triple("处理图片 / 音视频", "用 FFmpeg 查看我接下来选择的媒体文件信息，并告诉我可以怎么处理。", "媒体信息、转码、抽音频、缩略图"),
            Triple("探测玩机镜像", "用 android_image 检查我接下来选择或指定的镜像文件，先探测格式，不修改。", "boot · payload · ext4 · sparse · kernel"),
            Triple("手机状态速览", "看下手机当前状态。", "电量、屏幕、网络、存储、运行时间")
        ).forEach { (title, prompt, description) ->
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 3.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .clickable { onPick(prompt) }
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            description,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Icon(
                        painterResource(R.drawable.ic_chevron_right),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        Spacer(Modifier.height(18.dp))
        Text(
            "结果由模型报告，请核对最终文件/屏幕状态；删除、覆盖和刷机类操作前会按权限请求确认。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun HeaderStatusPill(text: String, ready: Boolean) {
    Surface(
        shape = RoundedCornerShape(50),
        color = if (ready) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.errorContainer
    ) {
        Text(
            text,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall,
            color = if (ready) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onErrorContainer
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PermissionStrip(
    mode: PermissionMode,
    enabled: Boolean,
    onSelect: (PermissionMode) -> Unit
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val isFull = mode == PermissionMode.FULL
    val container = if (isFull) {
        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f)
    } else {
        MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
    }
    val content = if (isFull) {
        MaterialTheme.colorScheme.onErrorContainer
    } else {
        MaterialTheme.colorScheme.onSecondaryContainer
    }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 8.dp),
        shape = RoundedCornerShape(16.dp),
        color = container
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "执行权限",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = content
                )
                Spacer(Modifier.width(8.dp))
                Surface(
                    shape = RoundedCornerShape(50),
                    color = content.copy(alpha = 0.12f)
                ) {
                    Text(
                        permissionLabel(mode),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                        color = content
                    )
                }
                Spacer(Modifier.weight(1f))
                Text(
                    if (expanded) "收起" else "修改",
                    style = MaterialTheme.typography.labelSmall,
                    color = content
                )
                Icon(
                    painter = painterResource(if (expanded) R.drawable.ic_expand_less else R.drawable.ic_expand_more),
                    contentDescription = if (expanded) "收起权限设置" else "展开权限设置",
                    tint = content
                )
            }
            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        PermissionMode.entries.filter { it != PermissionMode.CUSTOM }.forEach { option ->
                            FilterChip(
                                selected = mode == option,
                                onClick = {
                                    onSelect(option)
                                    expanded = false
                                },
                                enabled = enabled,
                                label = { Text(permissionLabel(option)) }
                            )
                        }
                    }
                    Text(
                        when (mode) {
        PermissionMode.READ_ONLY -> "只读权限：可用 Root 读取，不修改设备"
                            PermissionMode.CONFIRM -> "确认权限：修改前逐次确认，可为本任务允许某个工具"
                            PermissionMode.FULL -> "完全权限：可直接执行界面操作与文件修改"
                            PermissionMode.CUSTOM -> "自定义能力策略：在设置 → 能力级审批中调整"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = content
                    )
                    if (!enabled) {
                        Text(
                            "任务运行中，停止后可切换权限",
                            style = MaterialTheme.typography.labelSmall,
                            color = content.copy(alpha = 0.85f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WorkspaceDrawer(
    sessions: List<SessionSummary>,
    activeSessionId: Long,
    canManage: Boolean,
    busy: Boolean,
    onNewSession: () -> Unit,
    onSelectSession: (SessionSummary) -> Unit,
    onDeleteSession: (SessionSummary) -> Unit,
    onClose: () -> Unit
) {
    var query by rememberSaveable { mutableStateOf("") }
    val filteredSessions = if (query.isBlank()) sessions
    else sessions.filter { it.title.contains(query.trim(), ignoreCase = true) }
    ModalDrawerSheet {
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(top = 18.dp, bottom = 14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "工作区",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onClose) { Text("收起") }
            }
            Text(
                "本机会话 · ${sessions.size} 个",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(14.dp))
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = if (canManage) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .clickable(enabled = canManage, onClick = onNewSession)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        painterResource(R.drawable.ic_add),
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                        tint = if (canManage) MaterialTheme.colorScheme.onPrimaryContainer
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "新会话",
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = if (canManage) MaterialTheme.colorScheme.onPrimaryContainer
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (busy) {
                        Text(
                            "处理中…",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            Spacer(Modifier.height(22.dp))
            OutlinedTextField(
                value = query,
                onValueChange = { query = it.take(80) },
                placeholder = { Text("搜索会话") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            Text(
                if (query.isBlank()) "历史会话" else "搜索结果 · ${filteredSessions.size} 个",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(6.dp))
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                if (filteredSessions.isEmpty()) {
                    Text(
                        if (sessions.isEmpty()) "还没有会话。点上面的「新会话」开始。"
                        else "没有匹配「${query.trim()}」的会话。",
                        modifier = Modifier.padding(top = 8.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(filteredSessions, key = { it.id }) { session ->
                            WorkspaceSessionRow(
                                session = session,
                                selected = session.id == activeSessionId,
                                canSelect = canManage,
                                canDelete = canManage,
                                onClick = { onSelectSession(session) },
                                onDelete = { onDeleteSession(session) }
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                if (!canManage) "任务运行、附件导入或会话处理中时，不能切换或删除会话。"
                else "点「收起」或按返回键关闭工作区。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun WorkspaceSessionRow(
    session: SessionSummary,
    selected: Boolean,
    canSelect: Boolean,
    canDelete: Boolean,
    onClick: () -> Unit,
    onDelete: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(enabled = canSelect, onClick = onClick)
                    .padding(start = 12.dp, end = 4.dp, top = 9.dp, bottom = 9.dp)
            ) {
                Text(
                    session.title.ifBlank { "新会话" },
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                    else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    "${session.turnCount} 轮 · ${formatSessionTime(session.updatedAt)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.72f)
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
            IconButton(
                onClick = onDelete,
                enabled = canDelete,
                modifier = Modifier.size(42.dp)
            ) {
                Icon(
                    painterResource(R.drawable.ic_delete),
                    contentDescription = "删除会话：${session.title}",
                    tint = if (!canDelete) MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)
                    else if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

private fun formatSessionTime(timestamp: Long): String =
    SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(timestamp))

@Composable
private fun ChatHeader(
    automationLabel: String,
    automationReady: Boolean,
    shellBackend: String?,
    planMode: Boolean,
    longTermGoal: String,
    rotationEnabled: Boolean,
    clearEnabled: Boolean,
    onOpenWorkspace: () -> Unit,
    onOpenSidePanel: () -> Unit,
    onOpenRotation: () -> Unit,
    onClear: () -> Unit,
    onOpenSettings: () -> Unit
) {
    var moreOpen by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 4.dp, end = 6.dp, top = 8.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onOpenWorkspace) {
            Icon(
                painterResource(R.drawable.ic_menu),
                contentDescription = "打开工作区",
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "AI控制台",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(if (automationReady) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                )
            }
            Spacer(Modifier.height(2.dp))
            Text(
                "$automationLabel · Shell ${shellBackend ?: "未就绪"}",
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (automationReady) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error
            )
            if (planMode || longTermGoal.isNotBlank()) {
                Row(
                    modifier = Modifier.padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (planMode) {
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Text(
                                "计划模式",
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                    if (longTermGoal.isNotBlank()) {
                        Text(
                            "目标：${longTermGoal.replace('\n', ' ').take(30)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
        IconButton(onClick = onOpenSidePanel) {
            Icon(
                painterResource(R.drawable.ic_list),
                contentDescription = "任务面板",
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Box {
            IconButton(onClick = { moreOpen = true }, enabled = rotationEnabled || clearEnabled) {
                Icon(
                    painterResource(R.drawable.ic_more_horiz),
                    contentDescription = "更多操作",
                    tint = if (rotationEnabled || clearEnabled) MaterialTheme.colorScheme.onSurfaceVariant
                    else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                )
            }
            DropdownMenu(expanded = moreOpen, onDismissRequest = { moreOpen = false }) {
                DropdownMenuItem(
                    text = { Text("旋转设置") },
                    enabled = rotationEnabled,
                    onClick = { moreOpen = false; onOpenRotation() }
                )
                DropdownMenuItem(
                    text = { Text("清空当前会话") },
                    enabled = clearEnabled,
                    onClick = { moreOpen = false; onClear() }
                )
            }
        }
        IconButton(onClick = onOpenSettings) {
            Icon(
                painterResource(R.drawable.ic_settings),
                contentDescription = "设置",
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun RoundIconButton(
    iconRes: Int,
    contentDescription: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    filled: Boolean = false,
    containerColor: Color? = null,
    size: Dp = 40.dp,
    iconSize: Dp = 20.dp,
    modifier: Modifier = Modifier
) {
    val background = if (filled) {
        if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh
    } else {
        containerColor ?: MaterialTheme.colorScheme.surfaceContainerLow
    }
    val tint = if (filled) {
        if (enabled) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.outline
    } else if (enabled) {
        MaterialTheme.colorScheme.onSurfaceVariant
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
    }
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(background)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            painterResource(iconRes),
            contentDescription = contentDescription,
            modifier = Modifier.size(iconSize),
            tint = tint
        )
    }
}

@Composable
private fun PlusMenuButton(
    enabled: Boolean,
    longTermGoal: String,
    planMode: Boolean,
    onFile: () -> Unit,
    onPhoto: () -> Unit,
    onGoal: () -> Unit,
    onPlan: () -> Unit,
    onFeedback: () -> Unit,
    onLogs: () -> Unit
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(enabled) {
        if (!enabled) expanded = false
    }
    Box {
        RoundIconButton(
            iconRes = R.drawable.ic_add,
            contentDescription = "更多操作",
            onClick = { expanded = true },
            enabled = enabled,
            iconSize = 23.dp
        )
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.widthIn(min = 278.dp, max = 330.dp)
        ) {
            PlusMenuItem(
                iconRes = R.drawable.ic_attach,
                title = "文件",
                english = "file",
                onClick = {
                    expanded = false
                    onFile()
                }
            )
            PlusMenuItem(
                iconRes = R.drawable.ic_photo,
                title = "照片",
                english = "photo",
                description = "从相册选择图片",
                onClick = {
                    expanded = false
                    onPhoto()
                }
            )
            PlusMenuItem(
                iconRes = R.drawable.ic_flag,
                title = "目标",
                english = "goal",
                description = if (longTermGoal.isNotBlank()) {
                    "当前：${longTermGoal.replace('\n', ' ').take(26)}…"
                } else {
                    "设置或查看长期任务目标"
                },
                onClick = {
                    expanded = false
                    onGoal()
                }
            )
            PlusMenuItem(
                iconRes = R.drawable.ic_list,
                title = "计划",
                english = "plan",
                description = if (planMode) "计划模式已开启 · 点此退出" else "进入或退出计划模式",
                selected = planMode,
                onClick = {
                    expanded = false
                    onPlan()
                }
            )
            PlusMenuItem(
                iconRes = R.drawable.ic_feedback,
                title = "反馈",
                english = "feedback",
                description = "发送关于当前会话的反馈",
                onClick = {
                    expanded = false
                    onFeedback()
                }
            )
            PlusMenuItem(
                iconRes = R.drawable.ic_log,
                title = "日志",
                english = "log",
                description = "查看模型与自动化后端日志",
                onClick = {
                    expanded = false
                    onLogs()
                }
            )
        }
    }
}

@Composable
private fun PlusMenuItem(
    iconRes: Int,
    title: String,
    english: String,
    description: String? = null,
    selected: Boolean = false,
    onClick: () -> Unit
) {
    DropdownMenuItem(
        onClick = onClick,
        leadingIcon = {
            Icon(
                painterResource(iconRes),
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        title,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        english,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                }
                if (description != null) {
                    Text(
                        description,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        trailingIcon = if (selected) {
            {
                Text(
                    "✓",
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold
                )
            }
        } else null
    )
}

@Composable
private fun PermissionMenu(
    mode: PermissionMode,
    enabled: Boolean,
    onSelect: (PermissionMode) -> Unit
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(enabled) {
        if (!enabled) expanded = false
    }
    Box {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .clickable(enabled = enabled) { expanded = true }
                .padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                painterResource(R.drawable.ic_shield),
                contentDescription = null,
                modifier = Modifier.size(15.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.width(4.dp))
            Text(
                permissionLabel(mode),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Icon(
                painterResource(R.drawable.ic_expand_more),
                contentDescription = "切换权限",
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            PermissionMode.entries.filter { it != PermissionMode.CUSTOM }.forEach { option ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(permissionLabel(option), style = MaterialTheme.typography.bodyMedium)
                            Text(
                                when (option) {
        PermissionMode.READ_ONLY -> "只读：可用 Root 读取，不修改设备"
                                    PermissionMode.CONFIRM -> "修改前逐次确认，可选择本任务允许该工具"
                                    PermissionMode.FULL -> "可直接操作界面和修改文件"
                                    PermissionMode.CUSTOM -> "按能力级策略逐类允许/询问/禁止"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    },
                    onClick = {
                        expanded = false
                        onSelect(option)
                    },
                    trailingIcon = if (mode == option) {
                        {
                            Text(
                                "✓",
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    } else null
                )
            }
        }
    }
}

@Composable
private fun ModelButton(modelName: String, configured: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            if (configured) modelName.ifBlank { "模型" } else "未配置模型",
            style = MaterialTheme.typography.labelMedium,
            color = if (configured) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 110.dp)
        )
        Icon(
            painterResource(R.drawable.ic_expand_more),
            contentDescription = "模型设置",
            modifier = Modifier.size(16.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun ChatComposer(
    goal: String,
    onGoalChange: (String) -> Unit,
    running: Boolean,
    canSend: Boolean,
    modelName: String,
    modelConfigured: Boolean,
    permissionMode: PermissionMode,
    onSelectPermission: (PermissionMode) -> Unit,
    onOpenModelSettings: () -> Unit,
    attachEnabled: Boolean,
    voiceListening: Boolean,
    longTermGoal: String,
    planMode: Boolean,
    onAttach: () -> Unit,
    onPhoto: () -> Unit,
    onVoice: () -> Unit,
    onPaste: () -> Unit,
    onOpenGoal: () -> Unit,
    onTogglePlan: () -> Unit,
    onOpenFeedback: () -> Unit,
    onOpenLogs: () -> Unit,
    canQueue: Boolean,
    onQueue: () -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shadowElevation = 2.dp,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 8.dp)
    ) {
        Column(
            modifier = Modifier.padding(start = 16.dp, end = 10.dp, top = 14.dp, bottom = 8.dp)
        ) {
            BasicTextField(
                value = goal,
                onValueChange = onGoalChange,
                enabled = true,
                modifier = Modifier.fillMaxWidth(),
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                maxLines = 5,
                decorationBox = { innerTextField ->
                    Box(modifier = Modifier.fillMaxWidth()) {
                        if (goal.isBlank()) {
                            Text(
                                if (running) "运行中：可输入插话，将在下一步注入…" else "给 AI控制台 发消息…",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        innerTextField()
                    }
                }
            )
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PlusMenuButton(
                    enabled = attachEnabled,
                    longTermGoal = longTermGoal,
                    planMode = planMode,
                    onFile = onAttach,
                    onPhoto = onPhoto,
                    onGoal = onOpenGoal,
                    onPlan = onTogglePlan,
                    onFeedback = onOpenFeedback,
                    onLogs = onOpenLogs
                )
                RoundIconButton(
                    iconRes = R.drawable.ic_mic,
                    contentDescription = if (voiceListening) "停止语音输入" else "语音输入",
                    onClick = onVoice,
                    enabled = attachEnabled,
                    filled = voiceListening,
                    iconSize = 19.dp,
                    modifier = Modifier.padding(start = 2.dp)
                )
                RoundIconButton(
                    iconRes = R.drawable.ic_content_paste,
                    contentDescription = "粘贴文字或图片",
                    onClick = onPaste,
                    enabled = attachEnabled,
                    iconSize = 19.dp,
                    modifier = Modifier.padding(start = 2.dp)
                )
                Spacer(Modifier.weight(1f))
                PermissionMenu(
                    mode = permissionMode,
                    enabled = !running,
                    onSelect = onSelectPermission
                )
                Spacer(Modifier.width(2.dp))
                ModelButton(
                    modelName = modelName,
                    configured = modelConfigured,
                    onClick = onOpenModelSettings
                )
                Spacer(Modifier.width(4.dp))
                if (running) {
                    RoundIconButton(
                        iconRes = R.drawable.ic_arrow_upward,
                        contentDescription = "插话",
                        onClick = onQueue,
                        enabled = canQueue,
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        size = 36.dp,
                        iconSize = 18.dp
                    )
                    Spacer(Modifier.width(4.dp))
                }
                RoundIconButton(
                    iconRes = if (running) R.drawable.ic_stop else R.drawable.ic_arrow_upward,
                    contentDescription = if (running) "停止" else "发送",
                    onClick = if (running) onStop else onSend,
                    enabled = if (running) true else canSend,
                    filled = true,
                    size = 44.dp,
                    iconSize = if (running) 17.dp else 22.dp
                )
            }
        }
    }
}

@Composable
private fun ChatHistoryTurn(turn: ChatTurn, onRetry: (() -> Unit)? = null) {
    val duration = turn.steps.lastOrNull()?.timestamp?.minus(turn.startedAt)
        ?.takeIf { it in 1..86_400_000L }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        UserMessage(turn.goal, turn.attachments, timestamp = turn.startedAt)
        AssistantMessage(
            text = turn.reply.ifBlank { "（没有结果说明）" },
            meta = assistantMeta(turn.status),
            durationMs = duration,
            steps = turn.steps,
            onRetry = onRetry
        )
    }
}

@Composable
private fun CurrentRuntimeTurn(runtime: AgentRuntime.UiState, onRetry: (() -> Unit)? = null) {
    val liveText = when (runtime.status) {
        AgentStatus.RUNNING, AgentStatus.WAITING_CONFIRMATION, AgentStatus.WAITING_USER, AgentStatus.WAITING_PLAN ->
            runtime.summary.ifBlank { "正在观察屏幕并处理…" }
        else -> runtime.summary.ifBlank { statusLabel(runtime.status) }
    }
    val active = runtime.status == AgentStatus.RUNNING ||
        runtime.status == AgentStatus.WAITING_CONFIRMATION ||
        runtime.status == AgentStatus.WAITING_USER || runtime.status == AgentStatus.WAITING_PLAN
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        UserMessage(runtime.goal, runtime.attachments, timestamp = null)
        AssistantMessage(
            text = liveText,
            meta = assistantMeta(runtime.status),
            steps = runtime.steps,
            tasks = runtime.tasks,
    screenshotBase64 = runtime.lastScreenshotBase64,
    running = active,
    onRetry = onRetry
        )
    }
}

@Composable
private fun UserMessage(text: String, attachments: List<ChatAttachment>, timestamp: Long?) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.End
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.Top
        ) {
            if (text.isNotBlank() || attachments.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.widthIn(max = 300.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        attachments.forEach { MessageAttachment(it) }
                        if (text.isNotBlank()) {
                            SelectionContainer {
                                Text(
                                    text,
                                    style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 23.sp),
                                    color = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.width(8.dp))
            }
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "我",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
        }
        if (text.isNotBlank()) {
            Row(
                modifier = Modifier.padding(top = 4.dp, end = 36.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (timestamp != null && timestamp > 0) {
                    Text(
                        formatTime(timestamp),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                    Spacer(Modifier.width(4.dp))
                }
                CopyIconButton(text)
            }
        }
    }
}

@Composable
private fun AssistantMessage(
    text: String,
    meta: String,
    durationMs: Long? = null,
    steps: List<StepInfo>,
    tasks: List<AgentTask> = emptyList(),
    screenshotBase64: String? = null,
    running: Boolean = false,
    onRetry: (() -> Unit)? = null
) {
    val metaLine = if (durationMs != null && durationMs > 0) {
        "$meta · 用时 ${formatDuration(durationMs)}"
    } else {
        meta
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Text(
                "AI",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    metaLine,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            CopyIconButton(text, onRetry)
            }
            if (steps.isNotEmpty() || running || tasks.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                ThinkingBlock(
                    steps = steps,
                    tasks = tasks,
                    running = running
                )
                Spacer(Modifier.height(4.dp))
            }
            if (text.isNotBlank()) {
                Spacer(Modifier.height(3.dp))
                SelectionContainer {
                    AssistantMarkdown(text)
                }
            }
            if (screenshotBase64 != null) {
                Spacer(Modifier.height(10.dp))
                ScreenshotPreview(screenshotBase64)
            }
        }
    }
}

@Composable
private fun TaskBoard(tasks: List<AgentTask>) {
    val done = tasks.count { it.status == "done" }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Text(
                "任务板 · $done/${tasks.size} 完成",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary
            )
            tasks.forEach { task ->
                Row(verticalAlignment = Alignment.Top) {
                    val (mark, color) = when (task.status) {
                        "done" -> "✓" to MaterialTheme.colorScheme.primary
                        "doing" -> "▶" to MaterialTheme.colorScheme.primary
                        "blocked" -> "!" to MaterialTheme.colorScheme.error
                        else -> "○" to MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    Text(
                        mark,
                        modifier = Modifier.width(20.dp),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Bold,
                        color = color
                    )
                    Column(Modifier.weight(1f)) {
                        Text(
                            task.title,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (task.status == "done")
                                MaterialTheme.colorScheme.onSurfaceVariant
                            else MaterialTheme.colorScheme.onSurface
                        )
                        if (task.note.isNotBlank()) {
                            Text(
                                task.note,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ThinkingBlock(steps: List<StepInfo>, tasks: List<AgentTask>, running: Boolean) {
    // Process details are always collapsed on entry. Only an explicit tap expands them, and the
    // expanded state survives new steps arriving during the same active turn.
    var expanded by remember { mutableStateOf(false) }
    val shown = steps.takeLast(30)
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable { expanded = !expanded }
                .padding(horizontal = 2.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                if (steps.isEmpty()) {
                    if (running) "思考与执行过程 · 准备中"
                    else if (tasks.isNotEmpty()) "思考与执行过程 · ${tasks.size} 项任务"
                    else "思考与执行过程"
                } else {
                    "思考与执行过程 · ${steps.size} 步" + if (running) " · 进行中" else ""
                },
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary
            )
            Icon(
                painterResource(if (expanded) R.drawable.ic_expand_less else R.drawable.ic_expand_more),
                contentDescription = if (expanded) "收起思考与执行过程" else "展开思考与执行过程",
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        AnimatedVisibility(visible = expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 2.dp, top = 2.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (tasks.isNotEmpty()) {
                    TaskBoard(tasks)
                }
                if (steps.isEmpty()) {
                    Text(
                        if (running) "正在观察并思考…" else "本次没有可显示的执行记录。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    if (steps.size > shown.size) {
                        Text(
                            "仅显示最近 ${shown.size} 步（共 ${steps.size} 步）",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    shown.forEachIndexed { index, step ->
                        AgentToolCallCard(
                            step = step,
                            nextTimestamp = shown.getOrNull(index + 1)?.timestamp
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CopyIconButton(text: String, onRetry: (() -> Unit)? = null) {
    val context = LocalContext.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(1.dp)) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .clickable {
                    val clipboard = context.getSystemService(ClipboardManager::class.java)
                    clipboard?.setPrimaryClip(ClipData.newPlainText("AI控制台", text))
                    Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show()
                },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painterResource(R.drawable.ic_content_copy),
                contentDescription = "复制",
                modifier = Modifier.size(15.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
            )
        }
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .clickable { TtsManager.speak(context, text) },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painterResource(R.drawable.ic_volume_up),
                contentDescription = "朗读",
                modifier = Modifier.size(15.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
            )
        }
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .clickable {
                    val share = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, text)
                    }
                    runCatching { context.startActivity(Intent.createChooser(share, "分享")) }
                },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painterResource(R.drawable.ic_share),
                contentDescription = "分享",
                modifier = Modifier.size(15.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
            )
        }
        if (onRetry != null) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .clickable { onRetry() },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painterResource(R.drawable.ic_refresh),
                    contentDescription = "重试",
                    modifier = Modifier.size(15.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                )
            }
        }
    }
}

private fun assistantMeta(status: AgentStatus?): String = when (status) {
    null -> "已记录"
    AgentStatus.SUCCEEDED -> "已完成 · 模型报告，请核对结果"
    else -> statusLabel(status)
}

private fun speechErrorMessage(code: Int): String = when (code) {
    SpeechRecognizer.ERROR_AUDIO -> "录音失败"
    SpeechRecognizer.ERROR_CLIENT -> "识别客户端被中断"
    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "没有录音权限"
    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "语音服务网络错误"
    SpeechRecognizer.ERROR_NO_MATCH -> "没有识别到内容"
    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "语音识别正忙"
    SpeechRecognizer.ERROR_SERVER -> "语音服务错误"
    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "没有说话或等待超时"
    else -> "识别失败（$code）"
}

private fun voiceActivityIntent(): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
    putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
    putExtra(RecognizerIntent.EXTRA_PROMPT, "向 AI控制台 说话")
}

private fun formatTime(timestamp: Long): String =
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(timestamp))

private val INLINE_MARKDOWN = Regex("\\*\\*(.+?)\\*\\*|`([^`]+)`")

private fun parseInlineMarkdown(text: String, codeColor: Color): AnnotatedString = buildAnnotatedString {
    var last = 0
    for (match in INLINE_MARKDOWN.findAll(text)) {
        append(text.substring(last, match.range.first))
        val bold = match.groupValues[1]
        val code = match.groupValues[2]
        if (bold.isNotEmpty()) {
            withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(bold) }
        } else {
            withStyle(SpanStyle(fontFamily = FontFamily.Monospace, color = codeColor)) { append(code) }
        }
        last = match.range.last + 1
    }
    if (last < text.length) append(text.substring(last))
}

@Composable
private fun InlineMarkdownText(
    text: String,
    style: TextStyle,
    codeColor: Color,
    modifier: Modifier = Modifier
) {
    Text(
        text = parseInlineMarkdown(text, codeColor),
        modifier = modifier,
        style = style,
        color = MaterialTheme.colorScheme.onSurface
    )
}

@Composable
internal fun AssistantMarkdown(text: String) {
    val lines = remember(text) { text.replace("\r\n", "\n").split("\n") }
    val codeColor = MaterialTheme.colorScheme.primary
    val body = MaterialTheme.typography.bodyLarge.copy(lineHeight = 25.sp)
    val h1 = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)
    val h2 = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold)
    val codeStyle = MaterialTheme.typography.bodySmall.copy(
        fontFamily = FontFamily.Monospace,
        lineHeight = 19.sp
    )
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        var index = 0
        while (index < lines.size) {
            val trimmed = lines[index].trim()
            if (trimmed.startsWith("```")) {
                val code = StringBuilder()
                index++
                while (index < lines.size && !lines[index].trim().startsWith("```")) {
                    if (code.isNotEmpty()) code.append('\n')
                    code.append(lines[index])
                    index++
                }
                if (index < lines.size) index++
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        code.toString(),
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        style = codeStyle,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                continue
            }
            val heading = Regex("^(#{1,6})\\s+(.*)$").matchEntire(trimmed)
            val numbered = Regex("^(\\d+)\\.\\s+(.*)$").matchEntire(trimmed)
            when {
                trimmed.isEmpty() -> Spacer(Modifier.height(3.dp))
                heading != null -> InlineMarkdownText(
                    text = heading.groupValues[2],
                    style = if (heading.groupValues[1].length <= 2) h1 else h2,
                    codeColor = codeColor
                )
                trimmed.startsWith("- ") || trimmed.startsWith("* ") || trimmed.startsWith("• ") -> Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 2.dp)
                ) {
                    Text(
                        "•",
                        style = body,
                        color = codeColor,
                        modifier = Modifier.width(16.dp)
                    )
                    InlineMarkdownText(
                        text = trimmed.drop(2).trim(),
                        style = body,
                        codeColor = codeColor,
                        modifier = Modifier.weight(1f)
                    )
                }
                numbered != null -> Row(modifier = Modifier.fillMaxWidth().padding(start = 2.dp)) {
                    Text(
                        "${numbered.groupValues[1]}.",
                        style = body,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.width(24.dp)
                    )
                    InlineMarkdownText(
                        text = numbered.groupValues[2],
                        style = body,
                        codeColor = codeColor,
                        modifier = Modifier.weight(1f)
                    )
                }
                else -> InlineMarkdownText(trimmed, body, codeColor)
            }
            index++
        }
    }
}

@Composable
private fun CopyButton(text: String) {
    val context = LocalContext.current
    TextButton(
        onClick = {
            val clipboard = context.getSystemService(ClipboardManager::class.java)
            clipboard?.setPrimaryClip(ClipData.newPlainText("AI控制台", text))
            Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show()
        },
        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
        modifier = Modifier.height(32.dp)
    ) {
        Text("复制", style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun AttachmentQuickSuggestions(onPick: (String) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        listOf(
            "检查格式" to "用 file_inspect 检查我刚附上的文件，识别真实格式并给出建议，不修改文件。",
            "归档 / 压缩包" to "如果刚附上的文件是归档，先用 file_archive list 列出内容；不是归档就检查它是什么格式。不要修改原文件。",
            "媒体信息" to "用 ffmpeg info 查看我刚附上的媒体文件，告诉我时长、编码、分辨率和可做的处理。",
            "探测镜像" to "用 android_image probe 探测我刚附上的镜像文件并告诉我能做什么，先不要修改或覆盖。"
        ).forEach { (label, prompt) ->
            SuggestionChip(
                onClick = { onPick(prompt) },
                label = { Text(label) }
            )
        }
    }
}

@Composable
private fun PendingAttachmentsBar(
    attachments: List<ChatAttachment>,
    importing: Boolean,
    error: String?,
    enabled: Boolean,
    onRemove: (String) -> Unit,
    onDismissError: () -> Unit
) {
    if (attachments.isEmpty() && !importing && error.isNullOrBlank()) return
    Column(
        modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 2.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        attachments.forEach { attachment ->
            val remove = if (enabled) {
                { onRemove(attachment.id) }
            } else {
                null
            }
            PendingAttachmentRow(attachment, remove)
        }
        if (importing) {
            Text("正在处理附件…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        }
        if (!error.isNullOrBlank()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    error,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
                TextButton(onClick = onDismissError, contentPadding = PaddingValues(0.dp)) { Text("关闭") }
            }
        }
    }
}

@Composable
private fun QueuedInstructionsBar(items: List<QueuedInstruction>, onRemove: (Long) -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 3.dp)
    ) {
        Column(
            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 4.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                "待插话 · ${items.size} 条 · 将在下一步注入模型",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer
            )
            items.takeLast(3).forEach { item ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "• ${item.text.replace('\n', ' ')}",
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                    TextButton(
                        onClick = { onRemove(item.id) },
                        contentPadding = PaddingValues(horizontal = 8.dp)
                    ) { Text("移除") }
                }
            }
            if (items.size > 3) {
                Text(
                    "另有 ${items.size - 3} 条已排队",
                    modifier = Modifier.padding(bottom = 4.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )
            }
        }
    }
}

@Composable
private fun PendingConfirmationCard(
    request: ConfirmationRequest,
    onRespond: (ConfirmationDecision) -> Unit
) {
    var rememberForTask by remember(request) { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(request) {
        runCatching { focusRequester.requestFocus() }
    }
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) {
                    false
                } else {
                    when (event.key) {
                        Key.Enter -> {
                            onRespond(
                                if (rememberForTask) ConfirmationDecision.APPROVE_FOR_TASK
                                else ConfirmationDecision.APPROVE
                            )
                            true
                        }
                        Key.Escape -> {
                            onRespond(ConfirmationDecision.DENY)
                            true
                        }
                        else -> false
                    }
                }
            }
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                "等你确认 · ${request.tool} · 风险 ${request.risk}",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onErrorContainer
            )
            Text(
                request.detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
                maxLines = 8,
                overflow = TextOverflow.Ellipsis
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Checkbox(
                    checked = rememberForTask,
                    onCheckedChange = { rememberForTask = it }
                )
                Text(
                    "本任务内不再询问 ${request.tool}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = {
                        onRespond(
                            if (rememberForTask) ConfirmationDecision.APPROVE_FOR_TASK
                            else ConfirmationDecision.APPROVE
                        )
                    },
                    modifier = Modifier.weight(1f)
                ) { Text(if (rememberForTask) "允许并记住" else "允许一次") }
                OutlinedButton(
                    onClick = { onRespond(ConfirmationDecision.DENY) },
                    modifier = Modifier.weight(1f)
                ) { Text("拒绝") }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                TextButton(onClick = { onRespond(ConfirmationDecision.TAKE_OVER) }) { Text("我来接管") }
                TextButton(onClick = { onRespond(ConfirmationDecision.STOP) }) { Text("停止") }
            }
            Text(
                "勾选会记住对本任务内该工具的允许（默认不勾）。外接键盘：Enter 允许 · Esc 拒绝。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.8f)
            )
        }
    }
}

@Composable
private fun PendingQuestionCard(
    question: UserQuestion,
    onAnswer: (UserAnswer) -> Unit,
    onSkip: () -> Unit
) {
    var freeText by remember(question) { mutableStateOf("") }
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.tertiaryContainer,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                "AI 想问你",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onTertiaryContainer
            )
            Text(
                question.question,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onTertiaryContainer
            )
            question.options.forEach { option ->
                OutlinedButton(
                    onClick = { onAnswer(UserAnswer(text = option)) },
                    modifier = Modifier.fillMaxWidth()
                ) { Text(option) }
            }
            if (question.allowFreeText) {
                OutlinedTextField(
                    value = freeText,
                    onValueChange = { freeText = it },
                    label = { Text("自定义回答") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        val text = freeText.trim()
                        if (text.isNotEmpty()) onAnswer(UserAnswer(text = text))
                    },
                    enabled = freeText.isNotBlank(),
                    modifier = Modifier.fillMaxWidth()
                ) { Text("发送回答") }
            }
            TextButton(onClick = onSkip) { Text("跳过") }
        }
    }
}

@Composable
private fun PendingAttachmentRow(attachment: ChatAttachment, onRemove: (() -> Unit)?) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AttachmentThumb(attachment, Modifier.width(48.dp).height(48.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.primaryContainer
                    ) {
                        Text(
                            attachmentKindLabel(attachment),
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(
                        attachment.name,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    attachmentDetail(attachment),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (onRemove != null) {
                IconButton(onClick = onRemove, modifier = Modifier.size(34.dp)) {
                    Icon(
                        painterResource(R.drawable.ic_delete),
                        contentDescription = "移除附件",
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun MessageAttachment(attachment: ChatAttachment) {
    Column(Modifier.widthIn(max = 240.dp)) {
        if (attachment.previewPath != null) {
            AttachmentThumb(attachment, Modifier.width(220.dp).height(140.dp))
            Spacer(Modifier.height(2.dp))
        }
        Text(
            "${attachmentKindLabel(attachment)} · ${attachment.name}",
            style = MaterialTheme.typography.bodySmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            attachmentDetail(attachment),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun AttachmentThumb(attachment: ChatAttachment, modifier: Modifier) {
    val path = attachment.previewPath
    val bitmap by produceState<ImageBitmap?>(initialValue = null, key1 = path) {
        value = if (path != null) {
            withContext(Dispatchers.IO) {
                runCatching { BitmapFactory.decodeFile(path)?.asImageBitmap() }.getOrNull()
            }
        } else {
            null
        }
    }
    val image = bitmap
    if (image != null) {
        Image(
            bitmap = image,
            contentDescription = attachment.name,
            contentScale = ContentScale.Crop,
            modifier = modifier.clip(RoundedCornerShape(6.dp))
        )
    } else {
        Surface(
            modifier = modifier,
            shape = RoundedCornerShape(6.dp),
            color = MaterialTheme.colorScheme.surfaceVariant
        ) {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(attachmentKindLabel(attachment), style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

private fun attachmentKindLabel(attachment: ChatAttachment): String {
    if (attachment.kind == ChatAttachment.KIND_IMAGE) return "图片"
    if (attachment.kind == ChatAttachment.KIND_VIDEO) return "视频"
    if (attachment.mimeType == "application/pdf" || attachment.name.endsWith(".pdf", ignoreCase = true)) return "PDF"
    if (attachment.textContent != null) return "文本"
    return "文件"
}

private fun attachmentDetail(attachment: ChatAttachment): String {
    val size = formatBytes(attachment.sizeBytes)
    return when {
        attachment.kind == ChatAttachment.KIND_VIDEO -> listOfNotNull(
            attachment.durationMs?.let(::formatDuration), size
        ).joinToString(" · ")
        attachment.kind == ChatAttachment.KIND_IMAGE -> listOfNotNull(
            attachment.width?.let { w -> attachment.height?.let { h -> "${w}×${h}" } }, size
        ).joinToString(" · ")
        attachment.mimeType == "application/pdf" || attachment.name.endsWith(".pdf", ignoreCase = true) -> {
            val pages = attachment.framePaths.size
            if (pages > 0) "PDF · ${pages} 页预览 · $size" else "PDF · $size"
        }
        attachment.textContent != null -> "文本已读入 · $size"
        else -> listOfNotNull(attachment.mimeType, size).joinToString(" · ")
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    else -> "$bytes B"
}

private fun formatDuration(ms: Long): String {
    val totalSeconds = (ms / 1000).coerceAtLeast(0)
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return if (minutes > 0) "${minutes}分${seconds}秒" else "${seconds}秒"
}

@Composable
private fun ScreenshotPreview(base64: String) {
    val bitmap = remember(base64) {
        runCatching {
            val bytes = Base64.decode(base64, Base64.NO_WRAP)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
        }.getOrNull()
    }
    bitmap?.let {
        Image(
            bitmap = it,
            contentDescription = "屏幕截图",
            modifier = Modifier.fillMaxWidth().height(220.dp)
        )
    }
}

@Composable
private fun StepRow(step: StepInfo) {
    Text(
        "${step.index}. [${step.tool}] ${step.risk} ${step.status}\n${step.message.take(220)}",
        style = MaterialTheme.typography.bodySmall
    )
}
