package com.phonepilot.android.agent

import com.phonepilot.android.attachments.ChatAttachment
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

fun interface ConfirmationGate {
    suspend fun awaitConfirmation(request: ConfirmationRequest): ConfirmationDecision
}

/** Shared, in-process runtime state bridging the agent loop, the foreground service, and the UI. */
class AgentRuntime {

    data class UiState(
        val status: AgentStatus = AgentStatus.IDLE,
        val goal: String = "",
        val attachments: List<ChatAttachment> = emptyList(),
        val steps: List<StepInfo> = emptyList(),
        val summary: String = "",
        val lastScreenshotBase64: String? = null,
        val pendingConfirmation: ConfirmationRequest? = null,
        val pendingQuestion: UserQuestion? = null,
        /** A plan submitted by submit_plan and waiting for the user's review. */
        val pendingPlanReview: PlanProposal? = null,
        /** Latest plan submitted in this run; kept after review for the side panel. */
        val currentPlan: PlanProposal? = null,
        /** Messages queued while the run is active, shown until the next model request drains them. */
        val queuedInstructions: List<QueuedInstruction> = emptyList(),
        /** Model-maintained checklist for the active complex task. Runtime-only. */
        val tasks: List<AgentTask> = emptyList(),
        /** Changes on every start() so UI-only state such as the trace expansion resets per run. */
        val runSerial: Long = 0L,
        /** Tools the user explicitly allowed for the rest of this run. */
        val taskApprovedTools: Set<String> = emptySet()
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    @Volatile
    private var pendingDeferred: CompletableDeferred<ConfirmationDecision>? = null
    @Volatile
    private var pendingQuestionDeferred: CompletableDeferred<UserAnswer>? = null
    @Volatile
    private var pendingPlanDeferred: CompletableDeferred<PlanReviewResponse>? = null

    val gate: ConfirmationGate = ConfirmationGate { request ->
        _state.update { it.copy(status = AgentStatus.WAITING_CONFIRMATION, pendingConfirmation = request) }
        val deferred = CompletableDeferred<ConfirmationDecision>()
        pendingDeferred = deferred
        deferred.await()
    }

    fun respond(decision: ConfirmationDecision) {
        _state.update { state ->
            val resume = state.status == AgentStatus.WAITING_CONFIRMATION &&
                decision in setOf(
                    ConfirmationDecision.APPROVE,
                    ConfirmationDecision.APPROVE_FOR_TASK,
                    ConfirmationDecision.DENY
                )
            state.copy(
                pendingConfirmation = null,
                status = if (resume) AgentStatus.RUNNING else state.status
            )
        }
        val deferred = pendingDeferred
        pendingDeferred = null
        deferred?.complete(decision)
    }

    suspend fun askUser(question: UserQuestion): UserAnswer {
        _state.update { it.copy(status = AgentStatus.WAITING_USER, pendingQuestion = question) }
        val deferred = CompletableDeferred<UserAnswer>()
        pendingQuestionDeferred = deferred
        return deferred.await()
    }

    fun answerQuestion(answer: UserAnswer) {
        _state.update { state ->
            state.copy(
                pendingQuestion = null,
                status = if (state.status == AgentStatus.WAITING_USER) AgentStatus.RUNNING else state.status
            )
        }
        val deferred = pendingQuestionDeferred
        pendingQuestionDeferred = null
        deferred?.complete(answer)
    }

    /** Called after a run is cancelled so an in-flight ask_user is released and its UI cleared. */
    fun clearPendingQuestion() {
        _state.update { it.copy(pendingQuestion = null) }
        val deferred = pendingQuestionDeferred
        pendingQuestionDeferred = null
        deferred?.complete(UserAnswer(skipped = true))
    }

    suspend fun submitPlan(plan: PlanProposal): PlanReviewResponse {
        _state.update {
            it.copy(
                status = AgentStatus.WAITING_PLAN,
                pendingPlanReview = plan,
                currentPlan = plan
            )
        }
        val deferred = CompletableDeferred<PlanReviewResponse>()
        pendingPlanDeferred = deferred
        return deferred.await()
    }

    fun respondPlanReview(decision: PlanReviewDecision, feedback: String = "") {
        _state.update { state ->
            state.copy(
                pendingPlanReview = null,
                status = if (state.status == AgentStatus.WAITING_PLAN) AgentStatus.RUNNING else state.status
            )
        }
        val deferred = pendingPlanDeferred
        pendingPlanDeferred = null
        deferred?.complete(PlanReviewResponse(decision, feedback.trim()))
    }

    fun clearPendingPlanReview() {
        _state.update { it.copy(pendingPlanReview = null) }
        val deferred = pendingPlanDeferred
        pendingPlanDeferred = null
        deferred?.complete(PlanReviewResponse(PlanReviewDecision.REQUEST_CHANGES))
    }

    fun start(goal: String, attachments: List<ChatAttachment> = emptyList()) {
        _state.value = UiState(
            status = AgentStatus.RUNNING, goal = goal, attachments = attachments,
            runSerial = _state.value.runSerial + 1
        )
    }

    fun setStatus(status: AgentStatus) = _state.update { it.copy(status = status) }

    fun setSummary(summary: String) = _state.update { it.copy(summary = summary) }

    fun appendStep(step: StepInfo) = _state.update { it.copy(steps = it.steps + step) }

    fun setScreenshot(base64: String?) = _state.update { it.copy(lastScreenshotBase64 = base64) }

    @Synchronized
    fun enqueueInstruction(text: String): QueuedInstruction? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        val item = QueuedInstruction(
            id = System.nanoTime(),
            text = trimmed,
            enqueuedAt = System.currentTimeMillis()
        )
        _state.update { it.copy(queuedInstructions = it.queuedInstructions + item) }
        return item
    }

    /** Removes and returns queued instructions; the agent injects them into the next request. */
    @Synchronized
    fun drainQueuedInstructions(): List<QueuedInstruction> {
        val current = _state.value.queuedInstructions
        if (current.isEmpty()) return emptyList()
        _state.value = _state.value.copy(queuedInstructions = emptyList())
        return current
    }

    @Synchronized
    fun removeQueuedInstruction(id: Long) {
        _state.update { it.copy(queuedInstructions = it.queuedInstructions.filterNot { q -> q.id == id }) }
    }

    fun clearQueuedInstructions() {
        _state.update { it.copy(queuedInstructions = emptyList()) }
    }

    fun setTasks(tasks: List<AgentTask>) = _state.update { it.copy(tasks = tasks) }

    fun approveToolForTask(toolName: String) =
        _state.update { it.copy(taskApprovedTools = it.taskApprovedTools + toolName) }

    fun reset() {
        _state.value = UiState()
    }
}
