package com.yourplugin.acp.session

import com.agentclientprotocol.client.Client
import com.agentclientprotocol.client.ClientOperationsFactory
import com.agentclientprotocol.client.ClientSession
import com.agentclientprotocol.annotations.UnstableApi
import com.agentclientprotocol.common.ClientSessionOperations
import com.agentclientprotocol.common.Event
import com.agentclientprotocol.common.SessionCreationParameters
import com.agentclientprotocol.model.AuthMethodId
import com.agentclientprotocol.model.ContentBlock
import com.agentclientprotocol.model.ModelInfo
import com.agentclientprotocol.model.ModelId
import com.agentclientprotocol.model.RequestPermissionResponse
import com.agentclientprotocol.model.SessionId
import com.agentclientprotocol.model.SessionMode
import com.agentclientprotocol.model.SessionModeId
import com.agentclientprotocol.model.SessionUpdate
import com.agentclientprotocol.model.WriteTextFileResponse
import com.agentclientprotocol.model.ReadTextFileResponse
import com.intellij.openapi.Disposable
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.agentclientprotocol.protocol.AcpExpectedError
import com.yourplugin.acp.bridge.IdeFileSystemBridge
import com.yourplugin.acp.bridge.MentionUri
import com.yourplugin.acp.bridge.McpServerForwarder
import com.yourplugin.acp.bridge.WorkspaceContextProvider
import com.yourplugin.acp.debug.AcpLogBus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement

sealed class ConnectionLifecycleState {
    data object Disconnected : ConnectionLifecycleState()
    data object Connecting : ConnectionLifecycleState()
    data object Initializing : ConnectionLifecycleState()
    data object AuthRequired : ConnectionLifecycleState()
    data class WaitingForManualAuth(val instructions: String) : ConnectionLifecycleState()
    data object Ready : ConnectionLifecycleState()
    data class Error(val message: String) : ConnectionLifecycleState()
}

class AcpSessionController(
    private val project: Project,
    private val client: Client,
    private val fsBridge: IdeFileSystemBridge,
    private val workspaceContextProvider: WorkspaceContextProvider,
    private val mcpServerForwarder: McpServerForwarder,
    private val permissionHandler: ToolCallPermissionHandler,
    private val authHandler: AuthHandler,
    override val thread: AcpThread = AcpThread()
) : SessionController {
    private val logger = Logger.getInstance(AcpSessionController::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val accumulator = MessageAccumulator(thread)
    private var session: ClientSession? = null

    private val _state = MutableStateFlow<ConnectionLifecycleState>(ConnectionLifecycleState.Disconnected)
    override val state: StateFlow<ConnectionLifecycleState> = _state.asStateFlow()
    private val _currentSessionId = MutableStateFlow<String?>(null)
    override val currentSessionId: StateFlow<String?> = _currentSessionId.asStateFlow()
    private val _availableModes = MutableStateFlow<List<SessionMode>>(emptyList())
    override val availableModes: StateFlow<List<SessionMode>> = _availableModes.asStateFlow()
    private val _availableModels = MutableStateFlow<List<ModelInfo>>(emptyList())
    override val availableModels: StateFlow<List<ModelInfo>> = _availableModels.asStateFlow()
    private var pendingManualAuthMethodId: String? = null

    override suspend fun newSession() {
        AcpLogBus.emit("[session] newSession() begin")
        thread.resetForNewSession()
        _currentSessionId.value = null
        _state.value = ConnectionLifecycleState.Initializing
        createSessionWithAuth(0)
    }

    override suspend fun loadSession(id: String) {
        thread.resetForNewSession()
        _state.value = ConnectionLifecycleState.Initializing
        val params = SessionCreationParameters(
            cwd = workspaceContextProvider.projectRoot() ?: ".",
            mcpServers = mcpServerForwarder.forward()
        )
        session = client.loadSession(SessionId(id), params, ClientOperationsFactory { _, _ -> operations() })
        _currentSessionId.value = session?.sessionId?.toString()
        refreshSessionCapabilities()
        _state.value = ConnectionLifecycleState.Ready
    }

    @OptIn(UnstableApi::class)
    suspend fun resumeSession(id: String) {
        _state.value = ConnectionLifecycleState.Initializing
        val params = SessionCreationParameters(
            cwd = workspaceContextProvider.projectRoot() ?: ".",
            mcpServers = mcpServerForwarder.forward()
        )
        session = client.resumeSession(SessionId(id), params, ClientOperationsFactory { _, _ -> operations() })
        _currentSessionId.value = session?.sessionId?.toString()
        refreshSessionCapabilities()
        _state.value = ConnectionLifecycleState.Ready
    }

    suspend fun closeSession() {
        session?.cancel()
        session = null
        _currentSessionId.value = null
        _availableModes.value = emptyList()
        _availableModels.value = emptyList()
        _state.value = ConnectionLifecycleState.Disconnected
    }

    override suspend fun setReasoningMode(modeId: String) {
        session?.setMode(SessionModeId(modeId))
    }

    @OptIn(UnstableApi::class)
    override suspend fun setModel(modelId: String) {
        session?.setModel(ModelId(modelId))
    }

    override fun prompt(message: String, mentions: List<MentionUri>) {
        val currentSession = session ?: return
        if (
            thread.state.value == AcpThreadState.Streaming ||
            thread.state.value == AcpThreadState.WaitingForResponse ||
            thread.state.value == AcpThreadState.WaitingForToolApproval
        ) {
            thread.queuePrompt(message, mentions)
            return
        }

        fsBridge.changeTracker.startNewTurn()
        thread.addMessage(ChatMessage.User(message, mentions, java.time.Instant.now()))
        thread.updateState(AcpThreadState.WaitingForResponse)

        scope.launch {
            runPrompt(currentSession, message, mentions)
            thread.dequeuePrompt()?.let { (next, nextMentions) -> prompt(next, nextMentions) }
        }
    }

    override fun cancel() {
        scope.launch {
            thread.cancelPendingPermissions()
            session?.cancel()
            thread.updateState(AcpThreadState.Idle)
        }
    }

    suspend fun authenticate(methodId: String) {
        client.authenticate(AuthMethodId(methodId))
    }

    override suspend fun retryAfterManualAuth() {
        val methodId = pendingManualAuthMethodId ?: return
        when (val result = authHandler.authenticateManual(client, methodId)) {
            is AuthHandler.AuthResult.Success -> newSession()
            is AuthHandler.AuthResult.Failed -> {
                thread.addMessage(ChatMessage.System(result.message))
                _state.value = ConnectionLifecycleState.Error(result.message)
            }
            is AuthHandler.AuthResult.WaitingForManualAuth -> {
                _state.value = ConnectionLifecycleState.WaitingForManualAuth(result.instructions)
            }
        }
    }

    private suspend fun operations(): ClientSessionOperations {
        return object : ClientSessionOperations {
            override suspend fun requestPermissions(
                toolCall: SessionUpdate.ToolCallUpdate,
                permissions: List<com.agentclientprotocol.model.PermissionOption>,
                _meta: JsonElement?
            ): RequestPermissionResponse {
                thread.updateState(AcpThreadState.WaitingForToolApproval)
                return permissionHandler.handlePermissionRequest(
                    sessionId = session?.sessionId?.toString().orEmpty(),
                    toolCall = toolCall,
                    options = permissions
                )
            }

            override suspend fun notify(notification: SessionUpdate, _meta: JsonElement?) {
                accumulator.onEvent(Event.SessionUpdateEvent(notification))
            }

            override suspend fun fsReadTextFile(
                path: String,
                line: UInt?,
                limit: UInt?,
                _meta: JsonElement?
            ): ReadTextFileResponse {
                return ReadTextFileResponse(fsBridge.readTextFile(path))
            }

            override suspend fun fsWriteTextFile(
                path: String,
                content: String,
                _meta: JsonElement?
            ): WriteTextFileResponse {
                fsBridge.writeTextFile(path, content)
                return WriteTextFileResponse()
            }
        }
    }

    private fun buildPromptContent(message: String, mentions: List<MentionUri>): List<ContentBlock> {
        val content = mutableListOf<ContentBlock>(ContentBlock.Text(message))
        mentions.forEach { mention ->
            content += ContentBlock.ResourceLink(
                name = mention.displayName,
                uri = mention.uri.toString(),
                description = mention.displayName
            )
        }
        return content
    }

    override fun dispose() {
        thread.cancelPendingPermissions()
        scope.cancel()
    }

    private fun refreshSessionCapabilities() {
        val current = session ?: return
        _availableModes.value = if (current.modesSupported) current.availableModes else emptyList()
        _availableModels.value = if (current.modelsSupported) current.availableModels else emptyList()
    }

    private suspend fun createSessionWithAuth(retryCount: Int) {
        if (retryCount > 2) {
            val message = "Authentication failed after multiple attempts"
            thread.addMessage(ChatMessage.System(message))
            _state.value = ConnectionLifecycleState.Error(message)
            return
        }

        runCatching {
            val params = SessionCreationParameters(
                cwd = workspaceContextProvider.projectRoot() ?: ".",
                mcpServers = mcpServerForwarder.forward()
            )
            AcpLogBus.emit("[session] calling client.newSession(...)")
            session = client.newSession(params, ClientOperationsFactory { _, _ -> operations() })
            _currentSessionId.value = session?.sessionId?.toString()
        }.onSuccess {
            pendingManualAuthMethodId = null
            AcpLogBus.emit("[session] client.newSession() success")
            refreshSessionCapabilities()
            thread.addMessage(ChatMessage.System("New session started"))
            _state.value = ConnectionLifecycleState.Ready
        }.onFailure { error ->
            if (error is com.intellij.openapi.progress.ProcessCanceledException) throw error
            if (handleAuthFailure(error) { createSessionWithAuth(retryCount + 1) }) {
                return@onFailure
            }

            logger.warn("client.newSession() failed", error)
            AcpLogBus.emit("[session] client.newSession() failed: ${error.message}")
            thread.addMessage(ChatMessage.System("Failed to start new session: ${error.message}"))
            _state.value = ConnectionLifecycleState.Error(error.message ?: "Failed to start session")
        }
    }

    private suspend fun runPrompt(currentSession: ClientSession, message: String, mentions: List<MentionUri>, retryCount: Int = 0) {
        runCatching {
            val content = buildPromptContent(message, mentions)
            currentSession.prompt(content).collect { event ->
                accumulator.onEvent(event)
            }
        }.onFailure {
            if (it is com.intellij.openapi.progress.ProcessCanceledException) throw it
            if (retryCount < 1 && handleAuthFailure(it) { runPrompt(currentSession, message, mentions, retryCount + 1) }) {
                return@onFailure
            }
            logger.warn("Prompt failed", it)
            thread.addMessage(ChatMessage.System("Error: ${it.message}"))
            thread.updateState(AcpThreadState.Error)
        }
    }

    private suspend fun handleAuthFailure(error: Throwable, onSuccess: suspend () -> Unit): Boolean {
        if (!isAuthRequiredError(error)) {
            return false
        }

        _state.value = ConnectionLifecycleState.AuthRequired
        val authMethods = client.agentInfo.authMethods
        when (val result = authHandler.handleAuthRequired(client, authMethods)) {
            is AuthHandler.AuthResult.Success -> {
                pendingManualAuthMethodId = null
                onSuccess()
            }
            is AuthHandler.AuthResult.WaitingForManualAuth -> {
                pendingManualAuthMethodId = result.methodId
                thread.addMessage(ChatMessage.System(result.instructions))
                _state.value = ConnectionLifecycleState.WaitingForManualAuth(result.instructions)
            }
            is AuthHandler.AuthResult.Failed -> {
                thread.addMessage(ChatMessage.System(result.message))
                _state.value = ConnectionLifecycleState.Error(result.message)
            }
        }
        return true
    }

    private fun isAuthRequiredError(error: Throwable): Boolean {
        if (error is AcpExpectedError) {
            return error.message?.contains("auth", ignoreCase = true) == true
        }
        return error.message?.contains("auth", ignoreCase = true) == true ||
            error.message?.contains("/login", ignoreCase = true) == true
    }
}
