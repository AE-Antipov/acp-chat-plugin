package com.yourplugin.acp.ui

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.VirtualFile
import com.yourplugin.acp.AcpPluginService
import com.yourplugin.acp.bridge.EditorApplier
import com.yourplugin.acp.bridge.IdeFileSystemBridge
import com.yourplugin.acp.bridge.McpServerForwarder
import com.yourplugin.acp.bridge.MentionResolver
import com.yourplugin.acp.bridge.WorkspaceContextProvider
import com.yourplugin.acp.bridge.FileTracker
import com.yourplugin.acp.debug.AcpLogBus
import com.yourplugin.acp.process.AgentRegistry
import com.yourplugin.acp.session.AcpSessionController
import com.yourplugin.acp.session.AcpThread
import com.yourplugin.acp.session.AuthHandler
import com.yourplugin.acp.session.SessionController
import com.yourplugin.acp.session.ToolCallPermissionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Handles agent connection lifecycle, message sending, and session creation.
 * Extracted from [AcpChatPanel] to isolate session management from UI layout.
 *
 * Communicate results back to the panel via [Events].
 */
class SessionCoordinator(
    private val project: Project,
    private val appService: AcpPluginService,
    private val agentRegistry: AgentRegistry,
    private val mentionResolver: MentionResolver,
    private val changeTracker: FileTracker,
    private val scope: CoroutineScope,
    private val panelDisposable: Disposable,
    private val events: Events,
) {
    /**
     * Callbacks invoked on the EDT so the panel can update its UI.
     * All methods are called inside `invokeLater` where required.
     */
    interface Events {
        /** Called once the SessionController is live and ready for observation. */
        fun onControllerReady(
            controller: SessionController,
            handler: ToolCallPermissionHandler,
            agentDisplayName: String,
        )
        /** Called when the initial process/connection fails. */
        fun onConnectFailed(agentDisplayName: String, error: Throwable)
        /** Post an informational system message to the chat view. */
        fun onSystemMessage(text: String)
    }

    private val logger = Logger.getInstance(SessionCoordinator::class.java)

    var controller: SessionController? = null
        private set
    var permissionHandler: ToolCallPermissionHandler? = null
        private set

    @Volatile
    private var connecting = false

    // ── Public API ──────────────────────────────────────────────────────────

    fun connect(agentName: String) {
        if (connecting || controller != null) return
        val descriptor = agentRegistry.getAgent(agentName) ?: return
        val workingDir = project.basePath ?: "."

        connecting = true
        events.onSystemMessage("Connecting to ${descriptor.displayName}...")

        scope.launch {
            runCatching {
                val connection = appService.processManager.startAgent(descriptor, workingDir)
                val mcpForwarder = McpServerForwarder(agentRegistry)
                val workspace = WorkspaceContextProvider(project, mcpForwarder)
                val fsBridge = IdeFileSystemBridge(project, mentionResolver, EditorApplier(project), changeTracker)
                val thread = AcpThread()
                val localHandler = ToolCallPermissionHandler(project, thread, panelDisposable)
                permissionHandler = localHandler

                controller = AcpSessionController(
                    project = project,
                    client = connection.client,
                    fsBridge = fsBridge,
                    workspaceContextProvider = workspace,
                    mcpServerForwarder = mcpForwarder,
                    permissionHandler = localHandler,
                    authHandler = AuthHandler(project),
                    thread = thread
                ).also { sessionController ->
                    Disposer.register(panelDisposable, sessionController)
                    ApplicationManager.getApplication().invokeLater {
                        events.onControllerReady(sessionController, localHandler, descriptor.displayName)
                    }
                    sessionController.newSession()
                }
            }.onFailure { error ->
                AcpLogBus.emit("[ui] connect failed: ${error.message}")
                logger.warn("ACP connect failed", error)
                ApplicationManager.getApplication().invokeLater {
                    events.onConnectFailed(descriptor.displayName, error)
                }
            }
            connecting = false
            AcpLogBus.emit("[ui] connect() finished")
        }
    }

    /**
     * Sends a message to the active session.
     * @return `true` if the message was dispatched (input should be cleared), `false` if there is no session.
     */
    fun send(text: String, droppedFiles: List<VirtualFile>): Boolean {
        val active = controller ?: run {
            events.onSystemMessage("No active session. Select agent and press +.")
            return false
        }
        val mentions = mentionResolver.parseMentions(text) + droppedFiles.map(mentionResolver::mentionForFile)
        active.prompt(text, mentions)
        return true
    }

    fun startNewSession(selectedAgentName: String?) {
        if (connecting) {
            events.onSystemMessage("Still connecting… please wait")
            return
        }
        controller?.let { current ->
            scope.launch {
                runCatching { current.newSession() }.onFailure {
                    ApplicationManager.getApplication().invokeLater {
                        events.onSystemMessage("Failed to create new session: ${it.message}")
                    }
                }
            }
            return
        }
        if (selectedAgentName != null) {
            connect(selectedAgentName)
            return
        }
        events.onSystemMessage("Select an agent first, then press +")
    }
}
