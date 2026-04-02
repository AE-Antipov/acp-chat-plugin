package com.yourplugin.acp.session

import com.agentclientprotocol.model.PermissionOption
import com.agentclientprotocol.model.RequestPermissionOutcome
import com.agentclientprotocol.model.RequestPermissionResponse
import com.agentclientprotocol.model.SessionUpdate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.minutes

data class ToolPermissionRequest(
    val toolCall: SessionUpdate.ToolCallUpdate,
    val options: List<PermissionOption>,
    val deferred: CompletableDeferred<RequestPermissionResponse>
)

class ToolCallHandler {
    private val pending = ConcurrentHashMap<String, CompletableDeferred<RequestPermissionResponse>>()
    private val toolKindsById = ConcurrentHashMap<String, String>()
    private val allowAllKinds = mutableSetOf<String>()
    private val _requests = MutableSharedFlow<ToolPermissionRequest>(extraBufferCapacity = 64)
    val requests: SharedFlow<ToolPermissionRequest> = _requests.asSharedFlow()

    suspend fun requestPermission(
        toolCall: SessionUpdate.ToolCallUpdate,
        options: List<PermissionOption>
    ): RequestPermissionResponse {
        val toolKind = toolCall.kind?.name ?: "unknown"
        if (allowAllKinds.contains(toolKind)) {
            return RequestPermissionResponse(RequestPermissionOutcome.Selected(options.first().optionId))
        }
        val deferred = CompletableDeferred<RequestPermissionResponse>()
        pending[toolCall.toolCallId.value] = deferred
        toolKindsById[toolCall.toolCallId.value] = toolKind
        _requests.tryEmit(ToolPermissionRequest(toolCall, options, deferred))
        return withContext(Dispatchers.Default) {
            withTimeoutOrNull(5.minutes) { deferred.await() }
                ?: RequestPermissionResponse(RequestPermissionOutcome.Cancelled)
        }
    }

    fun allow(toolCallId: String, optionId: String, allowAll: Boolean = false) {
        val deferred = pending.remove(toolCallId) ?: return
        if (allowAll) {
            toolKindsById[toolCallId]?.let { allowAllKinds.add(it) }
        }
        toolKindsById.remove(toolCallId)
        deferred.complete(
            RequestPermissionResponse(
                RequestPermissionOutcome.Selected(
                    com.agentclientprotocol.model.PermissionOptionId(
                        optionId
                    )
                )
            )
        )
    }

    fun deny(toolCallId: String) {
        toolKindsById.remove(toolCallId)
        pending.remove(toolCallId)?.complete(RequestPermissionResponse(RequestPermissionOutcome.Cancelled))
    }
}
