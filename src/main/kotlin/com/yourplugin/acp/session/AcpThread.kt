package com.yourplugin.acp.session

import com.yourplugin.acp.bridge.MentionUri
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonObject
import java.time.Instant

enum class AcpThreadState {
    Idle,
    WaitingForResponse,
    Streaming,
    WaitingForToolApproval,
    Error
}

sealed class ChatMessage {
    data class User(val text: String, val mentions: List<MentionUri>, val timestamp: Instant) : ChatMessage()
    data class Assistant(val parts: List<ContentPart>, val isStreaming: Boolean, val timestamp: Instant) : ChatMessage()
    data class ToolCall(
        val id: String,
        val name: String,
        val input: JsonObject,
        val status: ToolCallStatus,
        val output: String?
    ) : ChatMessage()

    data class Thinking(val text: String, val isStreaming: Boolean) : ChatMessage()
    data class System(val text: String) : ChatMessage()
}

sealed class ContentPart {
    data class Text(val text: String) : ContentPart()
    data class Code(val code: String, val language: String?) : ContentPart()
}

enum class ToolCallStatus { PENDING, APPROVED, REJECTED, RUNNING, COMPLETED, FAILED }

class AcpThread {
    data class PendingPermissionEntry(
        val permission: PendingPermission,
        val deferred: CompletableDeferred<String>
    )

    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    private val _state = MutableStateFlow(AcpThreadState.Idle)
    val state: StateFlow<AcpThreadState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<ThreadEvent>(extraBufferCapacity = EVENTS_BUFFER_CAPACITY)
    val events: SharedFlow<ThreadEvent> = _events.asSharedFlow()

    private val _pendingPermissions = MutableStateFlow<List<PendingPermissionEntry>>(emptyList())
    val pendingPermissions: StateFlow<List<PendingPermissionEntry>> = _pendingPermissions.asStateFlow()

    private val pendingQueue = ArrayDeque<Pair<String, List<MentionUri>>>()

    var cumulativeTokensUsed: Long = 0
        private set
    var turnTokensUsed: Long = 0
        private set

    fun addMessage(message: ChatMessage) {
        _messages.value = _messages.value + message
    }

    fun replaceLast(message: ChatMessage) {
        val messages = _messages.value.toMutableList()
        if (messages.isNotEmpty()) {
            messages[messages.lastIndex] = message
            _messages.value = messages
        } else {
            _messages.value = listOf(message)
        }
    }

    fun replaceAt(index: Int, message: ChatMessage) {
        val messages = _messages.value.toMutableList()
        if (index in messages.indices) {
            messages[index] = message
            _messages.value = messages
        }
    }

    fun emit(event: ThreadEvent) {
        _events.tryEmit(event)
    }

    fun updateState(next: AcpThreadState) {
        _state.value = next
    }

    fun queuePrompt(text: String, mentions: List<MentionUri>) {
        pendingQueue.addLast(text to mentions)
    }

    fun dequeuePrompt(): Pair<String, List<MentionUri>>? = pendingQueue.removeFirstOrNull()

    fun hasQueuedPrompt(): Boolean = pendingQueue.isNotEmpty()

    fun recordTurnUsage(used: Long) {
        turnTokensUsed = used
        cumulativeTokensUsed += used
    }

    fun addPendingPermission(permission: PendingPermission, deferred: CompletableDeferred<String>) {
        _pendingPermissions.update { it + PendingPermissionEntry(permission, deferred) }
    }

    fun removePendingPermission(toolCallId: String) {
        _pendingPermissions.update { entries ->
            entries.filterNot { it.permission.toolCallId == toolCallId }
        }
    }

    fun resolvePendingPermission(toolCallId: String, optionId: String) {
        val entry = _pendingPermissions.value.firstOrNull { it.permission.toolCallId == toolCallId } ?: return
        if (!entry.deferred.isCompleted) {
            entry.deferred.complete(optionId)
        }
        removePendingPermission(toolCallId)
    }

    fun resolveAllPendingPermissions(useKind: PermissionKind) {
        _pendingPermissions.value.forEach { entry ->
            val option = entry.permission.options.firstOrNull { it.kind == useKind }
                ?: entry.permission.options.firstOrNull { it.kind.isAllow == useKind.isAllow }
            if (option != null && !entry.deferred.isCompleted) {
                entry.deferred.complete(option.optionId)
            }
        }
        _pendingPermissions.value = emptyList()
    }

    fun cancelPendingPermissions() {
        _pendingPermissions.value.forEach { entry ->
            if (!entry.deferred.isCompleted) {
                entry.deferred.complete(ToolCallPermissionHandler.CANCELLED_OUTCOME)
            }
        }
        _pendingPermissions.value = emptyList()
    }

    val pendingPermissionCount: Int
        get() = _pendingPermissions.value.size

    companion object {
        private const val EVENTS_BUFFER_CAPACITY = 128
    }

    fun resetForNewSession() {
        _messages.value = emptyList()
        _state.value = AcpThreadState.Idle
        _pendingPermissions.value = emptyList()
        pendingQueue.clear()
        turnTokensUsed = 0
    }
}
