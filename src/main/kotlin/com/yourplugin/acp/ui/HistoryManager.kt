package com.yourplugin.acp.ui

import com.intellij.openapi.project.Project
import com.yourplugin.acp.session.ChatMessage
import com.yourplugin.acp.session.SessionController
import com.yourplugin.acp.session.ContentPart
import com.yourplugin.acp.session.ThreadHistory

/**
 * Manages session history snapshots: loading, upserting, and persisting them.
 * Extracted from [AcpChatPanel] to isolate history concerns.
 */
class HistoryManager(project: Project) {
    private val threadHistory = ThreadHistory(project)
    private val snapshots = mutableListOf<ThreadHistory.Snapshot>()

    init {
        snapshots.addAll(threadHistory.load())
    }

    fun sortedSnapshots(): List<ThreadHistory.Snapshot> =
        snapshots.sortedByDescending { it.createdAt }

    /** Updates or inserts a snapshot for the current session and persists it immediately. */
    fun upsert(controller: SessionController, agentDisplayName: String, messages: List<ChatMessage>) {
        val sessionId = controller.currentSessionId.value ?: return
        val existing = snapshots.firstOrNull { it.sessionId == sessionId }
        val snapshot = ThreadHistory.Snapshot(
            sessionId = sessionId,
            agentName = agentDisplayName,
            createdAt = existing?.createdAt ?: System.currentTimeMillis(),
            preview = buildPreview(messages, sessionId)
        )
        val index = snapshots.indexOfFirst { it.sessionId == sessionId }
        if (index >= 0) snapshots[index] = snapshot else snapshots.add(snapshot)
        threadHistory.save(sortedSnapshots())
    }

    /** Removes a snapshot by session ID and persists immediately. */
    fun delete(snapshot: ThreadHistory.Snapshot) {
        snapshots.removeIf { it.sessionId == snapshot.sessionId }
        threadHistory.save(sortedSnapshots())
    }

    /** Persists the current in-memory snapshots (called on panel dispose). */
    fun save() {
        threadHistory.save(sortedSnapshots())
    }

    private fun buildPreview(messages: List<ChatMessage>, sessionId: String): String =
        messages.asReversed()
            .firstOrNull { it is ChatMessage.User || it is ChatMessage.Assistant }
            ?.let { msg ->
                when (msg) {
                    is ChatMessage.User -> msg.text
                    is ChatMessage.Assistant -> msg.parts.joinToString(" ") { part ->
                        when (part) {
                            is ContentPart.Text -> part.text
                            is ContentPart.Code -> part.code
                        }
                    }
                    else -> ""
                }
            }
            ?.replace('\n', ' ')
            ?.take(180)
            .orEmpty()
            .ifBlank { "Session $sessionId" }
}
