package com.phonepilot.android.agent

import kotlinx.serialization.Serializable

enum class AgentStatus {
    IDLE, RUNNING, WAITING_CONFIRMATION, WAITING_USER, WAITING_PLAN,
    SUCCEEDED, FAILED, CANCELLED, TAKE_OVER
}

@Serializable
data class StepInfo(
    val index: Int,
    val tool: String,
    val risk: String,
    val status: String,
    val message: String,
    val timestamp: Long,
    /** Raw tool arguments, kept for the expandable tool card (capped before persisting). */
    val args: String = "",
    /** Tool execution time in milliseconds; 0 when unknown/not executed. */
    val durationMs: Long = 0
)

data class ConfirmationRequest(
    val tool: String,
    val detail: String,
    val risk: String
)

/** A question the agent asks the user mid-run; at least one option or free text is required. */
data class UserQuestion(
    val question: String,
    val options: List<String> = emptyList(),
    val allowFreeText: Boolean = true
)

data class UserAnswer(
    val text: String? = null,
    val skipped: Boolean = false
)

@Serializable
data class PlanProposal(
    val title: String,
    val content: String
)

enum class PlanReviewDecision { APPROVE, REQUEST_CHANGES }

data class PlanReviewResponse(
    val decision: PlanReviewDecision,
    val feedback: String = ""
)

/** One user message submitted while a run is active; injected at the next model request. */
data class QueuedInstruction(
    val id: Long,
    val text: String,
    val enqueuedAt: Long
)

@Serializable
data class AgentTask(
    val id: String,
    val title: String,
    val status: String,
    val note: String = ""
)

enum class ConfirmationDecision { APPROVE, APPROVE_FOR_TASK, DENY, STOP, TAKE_OVER }

enum class PolicyDecision { AUTO, CONFIRM, BLOCK }

data class AgentResult(
    val status: AgentStatus,
    val summary: String,
    val steps: List<StepInfo>
)
