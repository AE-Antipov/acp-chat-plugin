package com.yourplugin.acp.session

import com.agentclientprotocol.model.ModelInfo
import com.agentclientprotocol.model.SessionMode
import com.intellij.openapi.Disposable
import com.yourplugin.acp.bridge.MentionUri
import kotlinx.coroutines.flow.StateFlow

/**
 * Controls an active ACP agent session.
 *
 * Extracted as an interface so that [com.yourplugin.acp.ui.SessionCoordinator],
 * [com.yourplugin.acp.ui.AcpChatPanel], and [com.yourplugin.acp.ui.HistoryManager]
 * can be tested against a fake without a live ACP process.
 *
 * The concrete implementation is [AcpSessionController].
 */
interface SessionController : Disposable {
    val thread: AcpThread
    val state: StateFlow<ConnectionLifecycleState>
    val currentSessionId: StateFlow<String?>
    val availableModes: StateFlow<List<SessionMode>>
    val availableModels: StateFlow<List<ModelInfo>>

    suspend fun newSession()
    suspend fun loadSession(id: String)
    fun prompt(message: String, mentions: List<MentionUri>)
    fun cancel()
    suspend fun setReasoningMode(modeId: String)
    suspend fun setModel(modelId: String)
    suspend fun retryAfterManualAuth()
}
