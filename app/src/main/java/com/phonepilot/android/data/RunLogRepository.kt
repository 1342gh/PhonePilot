package com.phonepilot.android.data

import com.phonepilot.android.agent.AgentStatus
import com.phonepilot.android.agent.StepInfo
import com.phonepilot.android.attachments.ChatAttachment
import com.phonepilot.android.attachments.ChatAttachmentCodec
import com.phonepilot.android.util.Json
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.builtins.ListSerializer

class RunLogRepository(
    private val dao: RunDao,
    private val sessionDao: SessionDao
) {

    companion object {
        const val DEFAULT_SESSION_TITLE = "新会话"
    }

    suspend fun save(
        sessionId: Long,
        goal: String,
        status: AgentStatus,
        startedAt: Long,
        summary: String,
        steps: List<StepInfo>,
        attachments: List<ChatAttachment> = emptyList()
    ) {
        val now = System.currentTimeMillis()
        dao.insert(
            RunRecord(
                goal = goal,
                status = status.name,
                startedAt = startedAt,
                endedAt = now,
                summary = summary,
                stepsJson = Json.instance.encodeToString(ListSerializer(StepInfo.serializer()), steps),
                attachmentsJson = ChatAttachmentCodec.encode(attachments),
                sessionId = sessionId
            )
        )
        val session = sessionDao.get(sessionId)
        if (session != null) {
            if (session.title.isBlank() || session.title == DEFAULT_SESSION_TITLE) {
                sessionDao.retitle(sessionId, titleFromGoal(goal), now)
            } else {
                sessionDao.touch(sessionId, now)
            }
        }
    }

    /** First non-empty goal line becomes the title of a previously unnamed session. */
    private fun titleFromGoal(goal: String): String {
        val line = goal.lineSequence().map { it.trim() }.firstOrNull { it.isNotBlank() }
            ?: return DEFAULT_SESSION_TITLE
        val compact = line.replace(Regex("\\s+"), " ").removePrefix("#").trim()
        if (compact.isBlank()) return DEFAULT_SESSION_TITLE
        return if (compact.length > 24) compact.take(23) + "…" else compact
    }

    suspend fun recent(limit: Int = 50): List<RunRecord> = dao.recent(limit)

    fun observeRecent(limit: Int = 50): Flow<List<RunRecord>> = dao.observeRecent(limit)

    suspend fun recentForSession(sessionId: Long, limit: Int = 50): List<RunRecord> =
        dao.recentForSession(sessionId, limit)

    /** Oldest-to-newest turns for the chat UI and for prior-conversation context. */
    fun observeChronological(sessionId: Long, limit: Int = 40): Flow<List<RunRecord>> =
        dao.observeRecentForSession(sessionId, limit).map { it.asReversed() }

    suspend fun runsForSession(sessionId: Long): List<RunRecord> = dao.runsForSession(sessionId)

    suspend fun clearSession(sessionId: Long) = dao.clearSession(sessionId)

    suspend fun clear() = dao.clear()

    fun observeSessionSummaries(): Flow<List<SessionSummary>> = sessionDao.observeSummaries()

    suspend fun allSessions(): List<SessionRecord> = sessionDao.all()

    suspend fun sessionCount(): Int = sessionDao.count()

    suspend fun getSession(id: Long): SessionRecord? = sessionDao.get(id)

    suspend fun runCount(sessionId: Long): Int = sessionDao.runCount(sessionId)

    suspend fun createSession(title: String = DEFAULT_SESSION_TITLE): Long {
        val now = System.currentTimeMillis()
        return sessionDao.insert(SessionRecord(title = title, createdAt = now, updatedAt = now))
    }

    suspend fun deleteSession(sessionId: Long) {
        dao.clearSession(sessionId)
        sessionDao.delete(sessionId)
    }

    fun decodeSteps(json: String): List<StepInfo> = runCatching {
        Json.instance.decodeFromString(ListSerializer(StepInfo.serializer()), json)
    }.getOrDefault(emptyList())

    fun decodeAttachments(json: String): List<ChatAttachment> = ChatAttachmentCodec.decode(json)
}
