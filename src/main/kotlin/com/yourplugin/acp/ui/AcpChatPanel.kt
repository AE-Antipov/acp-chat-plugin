package com.yourplugin.acp.ui

import com.intellij.icons.AllIcons
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.ui.AnimatedIcon
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPanel
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.util.ui.JBUI
import com.yourplugin.acp.AcpPluginService
import com.yourplugin.acp.bridge.FileChangeTracker
import com.yourplugin.acp.bridge.MentionResolver
import com.yourplugin.acp.process.ManagedAgentEvents
import com.yourplugin.acp.process.ManagedAgentListener
import com.yourplugin.acp.session.AcpThreadState
import com.yourplugin.acp.session.SessionController
import com.yourplugin.acp.session.ChatMessage
import com.yourplugin.acp.session.ThreadHistory
import com.yourplugin.acp.session.ConnectionLifecycleState
import com.yourplugin.acp.session.PermissionKind
import com.yourplugin.acp.session.ToolCallPermissionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.awt.BorderLayout
import java.awt.CardLayout
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import javax.swing.JButton
import javax.swing.SwingConstants

class AcpChatPanel(private val project: Project) : JBPanel<AcpChatPanel>(BorderLayout()), Disposable {
    private val logger = Logger.getInstance(AcpChatPanel::class.java)
    private val appService = ApplicationManager.getApplication().service<AcpPluginService>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    // ── Collaborators ────────────────────────────────────────────────────────
    private val mentionResolver = MentionResolver(project)
    private val changeTracker = FileChangeTracker(project)
    private val historyManager = HistoryManager(project)
    private val coordinator = SessionCoordinator(
        project = project,
        appService = appService,
        agentRegistry = appService.agentRegistry,
        mentionResolver = mentionResolver,
        changeTracker = changeTracker,
        scope = scope,
        panelDisposable = this,
        events = object : SessionCoordinator.Events {
            override fun onControllerReady(
                controller: SessionController,
                handler: ToolCallPermissionHandler,
                agentDisplayName: String,
            ) {
                observeController(controller, handler, agentDisplayName)
            }

            override fun onConnectFailed(agentDisplayName: String, error: Throwable) {
                messageList.render(
                    listOf(
                        ChatMessage.System(
                            "Connection failed for $agentDisplayName: ${error.message}"
                        )
                    )
                )
            }

            override fun onSystemMessage(text: String) {
                messageList.render(listOf(ChatMessage.System(text)))
            }
        }
    )

    // ── UI components ────────────────────────────────────────────────────────
    private val centerLayout = CardLayout()
    private val centerCards = JBPanel<JBPanel<*>>(centerLayout)
    private val messageList = MessageListView(project)
    private val authPanel = JBPanel<JBPanel<*>>(GridBagLayout())
    private val historyPanel: ThreadHistoryPanel = ThreadHistoryPanel(
        onBack = ::showChatView,
        onSelect = ::loadSnapshot,
        onDelete = { snapshot ->
            historyManager.delete(snapshot)
            historyPanel.update(filteredSnapshots())
        },
    )
    private val input: ChatInputEditor = ChatInputEditor(
        project = project,
        onSubmit = { text, droppedFiles ->
            if (coordinator.send(text, droppedFiles)) input.clear()
        },
        onCancel = { coordinator.controller?.cancel() },
        onAgentSelected = { descriptor ->
            if (descriptor != null) coordinator.connect(descriptor.name)
        },
        onModeSelected = { modeId -> scope.launch { coordinator.controller?.setReasoningMode(modeId) } },
        onModelSelected = { modelId -> scope.launch { coordinator.controller?.setModel(modelId) } }
    )
    private val pendingBar = PendingPermissionsBar(
        onAllowAll = { coordinator.permissionHandler?.resolveAllPending(PermissionKind.ALLOW_ONCE) },
        onDenyAll = { coordinator.permissionHandler?.resolveAllPending(PermissionKind.REJECT_ONCE) }
    )
    private val responseStateIcon = JBLabel(AnimatedIcon.Default.INSTANCE).apply {
        isVisible = false
        border = JBUI.Borders.empty(0, 8, 0, 4)
    }
    private val responseStateLabel = JBLabel("").apply {
        foreground = com.intellij.ui.JBColor.GRAY
        border = JBUI.Borders.empty(4, 0, 4, 8)
    }
    private val responseStateBar = JBPanel<JBPanel<*>>(BorderLayout()).apply {
        isOpaque = true
        background = com.intellij.ui.JBColor.PanelBackground
        border = JBUI.Borders.customLineTop(com.intellij.ui.JBColor.border())
        preferredSize = java.awt.Dimension(10, JBUI.scale(28))
        minimumSize = java.awt.Dimension(10, JBUI.scale(28))
        maximumSize = java.awt.Dimension(Int.MAX_VALUE, JBUI.scale(28))
        add(JBPanel<JBPanel<*>>(BorderLayout()).apply {
            isOpaque = false
            add(responseStateIcon, BorderLayout.WEST)
            add(responseStateLabel, BorderLayout.CENTER)
        }, BorderLayout.WEST)
    }
    private val fileChangesBar = FileChangesReviewBar(
        project = project,
        changeTracker = changeTracker,
        onAllAccepted = { }
    )

    init {
        border = JBUI.Borders.empty()
        centerCards.add(messageList, CARD_CHAT)
        centerCards.add(authPanel, CARD_AUTH)
        centerCards.add(historyPanel, CARD_HISTORY)
        add(JBPanel<JBPanel<*>>(BorderLayout()).apply {
            isOpaque = true
            background = com.intellij.ui.JBColor.PanelBackground
            add(centerCards, BorderLayout.CENTER)
            add(responseStateBar, BorderLayout.SOUTH)
        }, BorderLayout.CENTER)
        add(JBPanel<JBPanel<*>>(VerticalLayout(0)).apply {
            add(pendingBar)
            add(fileChangesBar)
            add(input)
        }, BorderLayout.SOUTH)

        input.setAgents(appService.agentRegistry.listAgents())
        ApplicationManager.getApplication().messageBus.connect(this).subscribe(
            ManagedAgentEvents.TOPIC,
            object : ManagedAgentListener {
                override fun adaptersChanged() {
                    ApplicationManager.getApplication().invokeLater {
                        input.setAgents(appService.agentRegistry.listAgents())
                    }
                }
            }
        )
        historyPanel.update(filteredSnapshots())
        showChatView()
    }

    // ── Toolbar actions ──────────────────────────────────────────────────────

    /** True when an agent is selected in the dropdown or a connection is already active. */
    fun isAgentChosen(): Boolean = input.selectedAgent() != null || coordinator.controller != null

    /** Snapshots for the currently selected agent only. */
    private fun filteredSnapshots(): List<ThreadHistory.Snapshot> {
        val agentName = input.selectedAgent()?.displayName ?: return emptyList()
        return historyManager.sortedSnapshots().filter { it.agentName == agentName }
    }

    fun triggerNewSessionFromToolbar() {
        coordinator.startNewSession(input.selectedAgent()?.name)
    }

    fun triggerHistoryFromToolbar(e: AnActionEvent) {
        RecentSessionsPopup.show(
            anchor = e.inputEvent?.component,
            dataContext = e.dataContext,
            snapshots = filteredSnapshots(),
            onSelect = ::loadSnapshot,
            onViewAll = ::showHistoryView,
        )
    }

    private fun loadSnapshot(snapshot: ThreadHistory.Snapshot) {
        scope.launch {
            val active = coordinator.controller
            if (active == null) {
                ApplicationManager.getApplication().invokeLater {
                    messageList.render(listOf(ChatMessage.System("Connect to an agent first, then open a history session.")))
                    showChatView()
                }
                return@launch
            }
            runCatching { active.loadSession(snapshot.sessionId) }
                .onSuccess { ApplicationManager.getApplication().invokeLater { showChatView() } }
                .onFailure {
                    ApplicationManager.getApplication().invokeLater {
                        messageList.render(listOf(ChatMessage.System("Failed to load session: ${it.message}")))
                        showChatView()
                    }
                }
        }
    }

    // ── Controller observation ───────────────────────────────────────────────

    private fun observeController(
        sessionController: SessionController,
        permissionHandler: ToolCallPermissionHandler,
        agentDisplayName: String,
    ) {
        scope.launch {
            sessionController.thread.messages.collect { messages ->
                ApplicationManager.getApplication().invokeLater {
                    messageList.render(messages)
                }
                historyManager.upsert(sessionController, agentDisplayName, messages)
            }
        }
        scope.launch {
            sessionController.thread.pendingPermissions.collect { pending ->
                ApplicationManager.getApplication().invokeLater {
                    pendingBar.updateCount(pending.size)
                    messageList.updatePendingPermissions(
                        pending.map { entry ->
                            ToolPermissionCard(
                                pending = entry.permission,
                                onOptionSelected = { optionId ->
                                    permissionHandler.resolvePermission(entry.permission.toolCallId, optionId)
                                },
                                onSaveRule = { toolKind, pattern, allow ->
                                    permissionHandler.saveRule(toolKind, pattern, allow)
                                }
                            )
                        }
                    )
                }
            }
        }
        scope.launch {
            sessionController.thread.state.collect { state ->
                ApplicationManager.getApplication().invokeLater {
                    val busy = state == AcpThreadState.WaitingForResponse ||
                            state == AcpThreadState.Streaming ||
                            state == AcpThreadState.WaitingForToolApproval
                    input.setBusy(busy)
                    val responding = state == AcpThreadState.WaitingForResponse || state == AcpThreadState.Streaming
                    responseStateLabel.text = if (responding) "Agent is responding" else ""
                    responseStateIcon.isVisible = responding
                    when (state) {
                        AcpThreadState.Idle -> fileChangesBar.refresh()
                        AcpThreadState.Streaming,
                        AcpThreadState.WaitingForResponse,
                        AcpThreadState.WaitingForToolApproval -> fileChangesBar.isVisible = false

                        else -> Unit
                    }
                }
            }
        }
        scope.launch {
            sessionController.availableModes.collect { modes ->
                ApplicationManager.getApplication().invokeLater { input.updateReasoningOptions(modes) }
            }
        }
        scope.launch {
            sessionController.availableModels.collect { models ->
                ApplicationManager.getApplication().invokeLater { input.updateModelOptions(models) }
            }
        }
        scope.launch {
            sessionController.state.collect { state ->
                ApplicationManager.getApplication().invokeLater {
                    renderConnectionState(state, sessionController)
                }
            }
        }
    }

    // ── View switching ───────────────────────────────────────────────────────

    private fun showHistoryView() {
        historyPanel.update(filteredSnapshots())
        centerLayout.show(centerCards, CARD_HISTORY)
        input.isVisible = false
        revalidate(); repaint()
    }

    private fun showChatView() {
        centerLayout.show(centerCards, CARD_CHAT)
        input.isVisible = true
        revalidate(); repaint()
    }

    private fun showAuthView() {
        centerLayout.show(centerCards, CARD_AUTH)
        input.isVisible = false
        revalidate(); repaint()
    }

    // ── Connection state rendering ───────────────────────────────────────────

    private fun renderConnectionState(state: ConnectionLifecycleState, sessionController: SessionController) {
        when (state) {
            is ConnectionLifecycleState.Disconnected ->
                showCenteredAuthPanel("Not Connected", "Select an agent to start")

            is ConnectionLifecycleState.Connecting ->
                showCenteredAuthPanel("Connecting", "Starting agent process")

            is ConnectionLifecycleState.Initializing ->
                showCenteredAuthPanel("Starting Session", "Creating an ACP session")

            is ConnectionLifecycleState.AuthRequired ->
                showCenteredAuthPanel("Authentication Required", "A terminal is opening for Claude Code login.")

            is ConnectionLifecycleState.WaitingForManualAuth ->
                showManualAuthPanel(state.instructions, sessionController)

            is ConnectionLifecycleState.Ready -> showChatView()
            is ConnectionLifecycleState.Error ->
                showCenteredAuthPanel("Connection Error", state.message)
        }
    }

    private fun showCenteredAuthPanel(title: String, subtitle: String) {
        authPanel.removeAll()
        val c = GridBagConstraints().apply {
            gridx = 0; gridy = 0
            fill = GridBagConstraints.HORIZONTAL
            insets = JBUI.insets(6)
        }
        authPanel.add(JBLabel(AllIcons.General.Information).apply { horizontalAlignment = SwingConstants.CENTER }, c)
        c.gridy++
        authPanel.add(JBLabel(title).apply { horizontalAlignment = SwingConstants.CENTER }, c)
        c.gridy++
        authPanel.add(JBLabel("<html><center>$subtitle</center></html>").apply {
            horizontalAlignment = SwingConstants.CENTER
        }, c)
        showAuthView()
    }

    private fun showManualAuthPanel(instructions: String, sessionController: SessionController) {
        authPanel.removeAll()
        val c = GridBagConstraints().apply {
            gridx = 0; gridy = 0
            fill = GridBagConstraints.HORIZONTAL
            insets = JBUI.insets(6)
        }
        authPanel.add(JBLabel(AllIcons.General.User).apply { horizontalAlignment = SwingConstants.CENTER }, c)
        c.gridy++
        authPanel.add(JBLabel("Claude Code Authentication").apply { horizontalAlignment = SwingConstants.CENTER }, c)
        c.gridy++
        authPanel.add(JBLabel("<html><center>$instructions</center></html>").apply {
            horizontalAlignment = SwingConstants.CENTER
        }, c)
        c.gridy++
        authPanel.add(JBLabel("<html><center><small>Log in with your Claude subscription. No API key needed.</small></center></html>").apply {
            horizontalAlignment = SwingConstants.CENTER
        }, c)
        c.gridy++
        authPanel.add(JButton("I've Authenticated").apply {
            addActionListener { scope.launch { sessionController.retryAfterManualAuth() } }
        }, c)
        showAuthView()
    }

    // ── Lifecycle ────────────────────────────────────────────────────────────

    override fun dispose() {
        historyManager.save()
        scope.cancel()
    }

    private companion object {
        const val CARD_CHAT = "chat"
        const val CARD_AUTH = "auth"
        const val CARD_HISTORY = "history"
    }
}
