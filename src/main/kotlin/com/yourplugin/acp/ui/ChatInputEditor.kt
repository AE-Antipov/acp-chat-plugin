package com.yourplugin.acp.ui

import com.intellij.icons.AllIcons
import com.intellij.openapi.util.IconLoader
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.event.DocumentEvent
import com.intellij.openapi.editor.event.DocumentListener
import com.intellij.openapi.fileTypes.PlainTextFileType
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.EditorTextField
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPanel
import com.intellij.ui.JBColor
import com.intellij.util.ui.JBUI
import com.agentclientprotocol.model.ModelInfo
import com.agentclientprotocol.model.SessionMode
import com.yourplugin.acp.debug.AcpLogBus
import com.yourplugin.acp.process.AgentDescriptor
import com.yourplugin.acp.process.builtin.ClaudeCodeAgent
import com.yourplugin.acp.process.builtin.GeminiCliAgent
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Graphics
import java.awt.RenderingHints
import java.awt.event.ActionEvent
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.io.File
import java.net.URI
import javax.swing.AbstractAction
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.KeyStroke
import javax.swing.JPanel
import javax.swing.TransferHandler
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.ui.popup.JBPopup
import com.intellij.openapi.options.ShowSettingsUtil
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.Icon
import javax.swing.JSeparator
import javax.swing.SwingUtilities

class ChatInputEditor(
    private val project: Project,
    private val onSubmit: (String, List<VirtualFile>) -> Unit,
    private val onCancel: () -> Unit = {},
    private val onAgentSelected: (AgentDescriptor?) -> Unit = {},
    private val onModeSelected: (String) -> Unit = {},
    private val onModelSelected: (String) -> Unit = {}
) : JPanel(BorderLayout()) {
    companion object {
        private val CLAUDE_PLACEHOLDER_ICON: Icon =
            IconLoader.getIcon("/icons/claudecode-icon-agent.svg", ChatInputEditor::class.java)
    }

    private val logger = Logger.getInstance(ChatInputEditor::class.java)

    private data class DroppedItem(
        val file: VirtualFile,
        val label: String,
        val isDirectory: Boolean
    )

    private inner class AttachmentChip(val item: DroppedItem) : JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(3), 0)) {
        init {
            isOpaque = false
            border = JBUI.Borders.empty(2, 6, 2, 4)
            cursor = java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.DEFAULT_CURSOR)

            add(JLabel(fileIcon(item)))
            add(JLabel(item.label).apply { font = JBUI.Fonts.smallFont() })

            val closeLabel = JLabel(AllIcons.Actions.Close).apply {
                border = JBUI.Borders.emptyLeft(2)
                cursor = java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR)
                addMouseListener(object : java.awt.event.MouseAdapter() {
                    override fun mouseClicked(e: java.awt.event.MouseEvent) = removeDroppedFile(item.file.path)
                    override fun mouseEntered(e: java.awt.event.MouseEvent) {
                        icon = AllIcons.Actions.CloseHovered
                    }

                    override fun mouseExited(e: java.awt.event.MouseEvent) {
                        icon = AllIcons.Actions.Close
                    }
                })
            }
            add(closeLabel)
        }

        override fun paintComponent(g: Graphics) {
            val g2 = g.create() as java.awt.Graphics2D
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            val arc = JBUI.scale(14)
            g2.color = JBColor(0xE4E8EE, 0x393C40)
            g2.fillRoundRect(0, 0, width, height, arc, arc)
            g2.color = JBColor(0xC4CAD1, 0x52565C)
            g2.drawRoundRect(0, 0, width - 1, height - 1, arc, arc)
            g2.dispose()
        }
    }

    private fun fileIcon(item: DroppedItem): Icon =
        if (item.isDirectory) AllIcons.Nodes.Folder else item.file.fileType.icon ?: AllIcons.FileTypes.Any_type

    private val field = EditorTextField("", project, PlainTextFileType.INSTANCE).apply {
        border = JBUI.Borders.empty(8, 0)
        setOneLineMode(false)
        addSettingsProvider { editor -> editor.settings.isUseSoftWraps = true }
        preferredSize = Dimension(10, JBUI.scale(90))
        minimumSize = Dimension(10, JBUI.scale(74))
    }
    private val attachmentsPanel = JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(4), JBUI.scale(2))).apply {
        isOpaque = false
        isVisible = false
        border = JBUI.Borders.empty(0, 0, 2, 0)
    }
    private val agentIconLabel = JLabel(AllIcons.Nodes.Plugin)
    private val agentNameLabel = JBLabel("Select agent")
    private val agentArrowLabel = JLabel(AllIcons.General.ArrowDown)
    private val agentPicker = JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.LEFT, JBUI.scale(4), 0)).apply {
        isOpaque = false
        border = JBUI.Borders.empty(1, 0)
        toolTipText = "Choose agent"
        add(agentIconLabel)
        add(agentNameLabel)
        add(agentArrowLabel)
    }
    private val modeNameLabel = JBLabel("Effort")
    private val modeArrowLabel = JLabel(AllIcons.General.ArrowDown)
    private val modePicker = JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.LEFT, JBUI.scale(4), 0)).apply {
        isOpaque = false
        border = JBUI.Borders.empty(1, 0)
        toolTipText = "Choose effort"
        add(modeNameLabel)
        add(modeArrowLabel)
    }
    private val modelNameLabel = JBLabel("Model")
    private val modelArrowLabel = JLabel(AllIcons.General.ArrowDown)
    private val modelPicker = JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.LEFT, JBUI.scale(4), 0)).apply {
        isOpaque = false
        border = JBUI.Borders.empty(1, 0)
        toolTipText = "Choose model"
        add(modelNameLabel)
        add(modelArrowLabel)
    }
    private val sendButton = JButton().apply {
        icon = AllIcons.Actions.Execute
        preferredSize = Dimension(JBUI.scale(24), JBUI.scale(24))
        minimumSize = preferredSize
        maximumSize = preferredSize
        toolTipText = "Send"
        addActionListener { if (busy) onCancel() else submitFromUi("button") }
    }

    private val modeIdByLabel = linkedMapOf<String, String>()
    private val modelIdByLabel = linkedMapOf<String, String>()
    private var agents: List<AgentDescriptor> = emptyList()
    private var selectedAgentDescriptor: AgentDescriptor? = null
    private var busy = false
    private val droppedItems = linkedMapOf<String, DroppedItem>()
    private val attachmentChips = linkedMapOf<String, AttachmentChip>()
    private var boundEditor: Editor? = null
    private var dropHandler: TransferHandler? = null

    // Stored so they can be removed in removeNotify() and avoid leaking this component.
    private val agentPickerListener = object : java.awt.event.MouseAdapter() {
        override fun mouseClicked(e: java.awt.event.MouseEvent?) = showAgentPopup()
    }
    private val modePickerListener = object : java.awt.event.MouseAdapter() {
        override fun mouseClicked(e: java.awt.event.MouseEvent?) = showModePopup()
    }
    private val modelPickerListener = object : java.awt.event.MouseAdapter() {
        override fun mouseClicked(e: java.awt.event.MouseEvent?) = showModelPopup()
    }

    init {
        border = JBUI.Borders.empty()
        agentIconLabel.border = JBUI.Borders.emptyRight(2)
        agentNameLabel.font = JBUI.Fonts.smallFont()
        agentArrowLabel.border = JBUI.Borders.emptyLeft(1)
        modeNameLabel.font = JBUI.Fonts.smallFont()
        modeArrowLabel.border = JBUI.Borders.emptyLeft(1)
        modelNameLabel.font = JBUI.Fonts.smallFont()
        modelArrowLabel.border = JBUI.Borders.emptyLeft(1)

        val inputArea = JBPanel<JBPanel<*>>(BorderLayout()).apply {
            isOpaque = false
            add(field, BorderLayout.CENTER)
            add(attachmentsPanel, BorderLayout.SOUTH)
        }
        val composer = JBPanel<JBPanel<*>>(BorderLayout()).apply {
            border = JBUI.Borders.empty(8, 8, 8, 8)
            add(inputArea, BorderLayout.CENTER)
            add(
                JBPanel<JBPanel<*>>(BorderLayout()).apply {
                    border = JBUI.Borders.emptyTop(4)
                    add(
                        JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.LEFT, JBUI.scale(4), 0)).apply {
                            add(agentPicker)
                            add(modePicker)
                            add(modelPicker)
                        },
                        BorderLayout.CENTER
                    )
                    add(sendButton, BorderLayout.EAST)
                },
                BorderLayout.SOUTH
            )
        }
        add(composer, BorderLayout.CENTER)
        installDropTarget()

        agentPicker.addMouseListener(agentPickerListener)
        modePicker.addMouseListener(modePickerListener)
        modelPicker.addMouseListener(modelPickerListener)
        field.addDocumentListener(object : DocumentListener {
            override fun documentChanged(event: DocumentEvent) = Unit
        })
        setReasoningVisible(false)
        setModelVisible(false)
        installEnterSubmitBindings()
        ensureEditorBindings()
    }

    override fun removeNotify() {
        super.removeNotify()
        agentPicker.removeMouseListener(agentPickerListener)
        modePicker.removeMouseListener(modePickerListener)
        modelPicker.removeMouseListener(modelPickerListener)
    }

    fun clear() {
        droppedItems.clear()
        attachmentChips.clear()
        attachmentsPanel.removeAll()
        attachmentsPanel.isVisible = false
        attachmentsPanel.revalidate()
        attachmentsPanel.repaint()
        field.text = ""
        ensureEditorBindings()
    }

    fun setBusy(busy: Boolean) {
        this.busy = busy
        field.isEnabled = !busy
        sendButton.isEnabled = true
        sendButton.icon = if (busy) AllIcons.Actions.Suspend else AllIcons.Actions.Execute
        sendButton.toolTipText = if (busy) "Stop" else "Send"
        ensureEditorBindings()
    }

    fun setAgents(agents: List<AgentDescriptor>) {
        val previous = selectedAgent()?.name
        this.agents = agents
        if (agents.isEmpty()) {
            selectedAgentDescriptor = null
            updateAgentPickerUi(null)
            return
        }
        // Only restore an existing explicit selection; never auto-pick on first load.
        val next = if (previous != null) agents.firstOrNull { it.name == previous } else null
        selectedAgentDescriptor = next
        updateAgentPickerUi(next)
    }

    fun selectedAgent(): AgentDescriptor? = selectedAgentDescriptor

    private fun showAgentPopup() {
        var popup: JBPopup? = null
        val panel = buildAgentPopupPanel { descriptor ->
            selectedAgentDescriptor = descriptor
            updateAgentPickerUi(descriptor)
            onAgentSelected(descriptor)
            popup?.cancel()
        }
        popup = JBPopupFactory.getInstance()
            .createComponentPopupBuilder(panel, null)
            .setMovable(false)
            .setResizable(false)
            .setRequestFocus(true)
            .createPopup()
        popup.showUnderneathOf(agentPicker)
    }

    private fun buildAgentPopupPanel(onSelect: (AgentDescriptor) -> Unit): JPanel {
        val hasClaude = agents.any { it.name == ClaudeCodeAgent.agentName }
        val hasGemini = agents.any { it.name == GeminiCliAgent.agentName }

        return JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            isOpaque = false
            border = JBUI.Borders.empty(4, 0)
            minimumSize = Dimension(JBUI.scale(230), 0)

            add(popupHeaderRow("Agents"))
            agents.forEach { descriptor ->
                add(popupAgentRow(descriptor.displayName, iconForAgent(descriptor), available = true) {
                    onSelect(descriptor)
                })
            }
            if (!hasClaude) add(popupAgentRow("Claude Agent", CLAUDE_PLACEHOLDER_ICON, available = false))
            if (!hasGemini) add(popupAgentRow("Gemini CLI", AllIcons.General.Warning, available = false))

            add(Box.createVerticalStrut(JBUI.scale(4)))
            add(JSeparator().apply { maximumSize = Dimension(Int.MAX_VALUE, 1) })
            add(Box.createVerticalStrut(JBUI.scale(4)))

            add(popupActionRow("Install From ACP Registry...") {
                ShowSettingsUtil.getInstance().showSettingsDialog(project, AcpAgentsConfigurable::class.java)
            })
            add(popupFooterRow("Ctrl+/ switch between chat and\nthe last agent"))
        }
    }

    private fun popupHeaderRow(text: String): JComponent =
        JPanel(BorderLayout()).apply {
            isOpaque = false
            alignmentX = LEFT_ALIGNMENT
            border = JBUI.Borders.empty(2, 12, 6, 12)
            add(JBLabel(text).apply {
                font = JBUI.Fonts.smallFont()
                foreground = JBColor(0x8C8C8C, 0x8C8C8C)
            })
            maximumSize = Dimension(Int.MAX_VALUE, preferredSize.height)
        }

    private fun popupAgentRow(
        displayName: String,
        icon: Icon,
        available: Boolean,
        onClick: (() -> Unit)? = null
    ): JComponent {
        var hovered = false
        val row = object : JPanel(BorderLayout()) {
            override fun paintComponent(g: Graphics) {
                if (hovered) {
                    val g2 = g.create() as java.awt.Graphics2D
                    g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                    g2.color = JBColor(0xE8ECF1, 0x3D4045)
                    val inset = JBUI.scale(4)
                    g2.fillRoundRect(inset, 0, width - inset * 2, height, JBUI.scale(6), JBUI.scale(6))
                    g2.dispose()
                }
                super.paintComponent(g)
            }
        }
        row.isOpaque = false
        row.alignmentX = java.awt.Component.LEFT_ALIGNMENT
        row.border = JBUI.Borders.empty(0, 8, 0, 8)

        val iconLabel = JLabel(icon)
        val nameLabel = JBLabel(displayName).apply {
            border = JBUI.Borders.emptyLeft(6)
            if (!available) foreground = JBColor(0x777777, 0x666666)
        }
        val inner = JPanel(FlowLayout(FlowLayout.LEFT, 0, JBUI.scale(4))).apply {
            isOpaque = false
            add(iconLabel)
            add(nameLabel)
        }
        row.add(inner)
        row.maximumSize = Dimension(Int.MAX_VALUE, inner.preferredSize.height + JBUI.scale(8))

        if (available && onClick != null) {
            val handCursor = java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR)
            row.cursor = handCursor
            inner.cursor = handCursor
            iconLabel.cursor = handCursor
            nameLabel.cursor = handCursor

            val adapter = object : java.awt.event.MouseAdapter() {
                override fun mouseClicked(e: java.awt.event.MouseEvent) = onClick()
                override fun mouseEntered(e: java.awt.event.MouseEvent) {
                    hovered = true; row.repaint()
                }

                override fun mouseExited(e: java.awt.event.MouseEvent) {
                    val pt = SwingUtilities.convertPoint(e.component, e.point, row)
                    if (!row.contains(pt)) {
                        hovered = false; row.repaint()
                    }
                }
            }
            row.addMouseListener(adapter)
            inner.addMouseListener(adapter)
            iconLabel.addMouseListener(adapter)
            nameLabel.addMouseListener(adapter)
        }
        return row
    }

    private fun popupActionRow(text: String, onClick: () -> Unit): JComponent {
        var hovered = false
        val row = object : JPanel(BorderLayout()) {
            override fun paintComponent(g: Graphics) {
                if (hovered) {
                    val g2 = g.create() as java.awt.Graphics2D
                    g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                    g2.color = JBColor(0xE8ECF1, 0x3D4045)
                    val inset = JBUI.scale(4)
                    g2.fillRoundRect(inset, 0, width - inset * 2, height, JBUI.scale(6), JBUI.scale(6))
                    g2.dispose()
                }
                super.paintComponent(g)
            }
        }
        row.isOpaque = false
        row.alignmentX = java.awt.Component.LEFT_ALIGNMENT
        row.border = JBUI.Borders.empty(0, 8, 0, 8)
        row.cursor = java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR)

        val accentColor = JBColor(0x4A9EE0, 0x4A9EE0)
        val plusLabel = JBLabel("+").apply {
            foreground = accentColor
            font = font.deriveFont(java.awt.Font.BOLD)
        }
        val textLabel = JBLabel(text).apply {
            border = JBUI.Borders.emptyLeft(6)
            foreground = accentColor
        }
        val inner = JPanel(FlowLayout(FlowLayout.LEFT, 0, JBUI.scale(4))).apply {
            isOpaque = false
            add(plusLabel)
            add(textLabel)
        }
        row.add(inner)
        row.maximumSize = Dimension(Int.MAX_VALUE, inner.preferredSize.height + JBUI.scale(8))

        val adapter = object : java.awt.event.MouseAdapter() {
            override fun mouseClicked(e: java.awt.event.MouseEvent) = onClick()
            override fun mouseEntered(e: java.awt.event.MouseEvent) {
                hovered = true; row.repaint()
            }

            override fun mouseExited(e: java.awt.event.MouseEvent) {
                val pt = SwingUtilities.convertPoint(e.component, e.point, row)
                if (!row.contains(pt)) {
                    hovered = false; row.repaint()
                }
            }
        }
        row.addMouseListener(adapter)
        inner.addMouseListener(adapter)
        plusLabel.addMouseListener(adapter)
        textLabel.addMouseListener(adapter)
        return row
    }

    private fun popupFooterRow(text: String): JComponent =
        JPanel(BorderLayout()).apply {
            isOpaque = false
            alignmentX = LEFT_ALIGNMENT
            border = JBUI.Borders.empty(6, 12, 6, 12)
            add(JBLabel("<html>${text.replace("\n", "<br>")}</html>").apply {
                font = JBUI.Fonts.smallFont()
                foreground = JBColor(0x8C8C8C, 0x8C8C8C)
            })
            maximumSize = Dimension(Int.MAX_VALUE, preferredSize.height)
        }

    private fun updateAgentPickerUi(agent: AgentDescriptor?) {
        agentIconLabel.icon = agent?.let { iconForAgent(it) } ?: AllIcons.Nodes.Plugin
        agentNameLabel.text = agent?.displayName ?: "Select agent"
    }

    private fun iconForAgent(agent: AgentDescriptor): Icon =
        if (agent.displayName.equals("OpenCode", ignoreCase = true) ||
            agent.name.equals("opencode", ignoreCase = true)
        ) AllIcons.Actions.Execute else AllIcons.Nodes.Plugin

    private fun installEnterSubmitBindings() {
        val submitAction = object : AbstractAction() {
            override fun actionPerformed(e: ActionEvent?) = submitFromUi("enter")
        }
        val key = "acp-submit"
        field.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke("ENTER"), key)
        field.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(KeyStroke.getKeyStroke("ENTER"), key)
        field.actionMap.put(key, submitAction)
        getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(KeyStroke.getKeyStroke("ENTER"), key)
        actionMap.put(key, submitAction)
    }

    private fun ensureEditorBindings() {
        ApplicationManager.getApplication().invokeLater {
            val editor = field.editor ?: return@invokeLater
            if (boundEditor === editor) {
                editor.contentComponent.transferHandler = dropHandler
                return@invokeLater
            }
            boundEditor = editor
            val editorComponent = editor.contentComponent

            val submitKey = "acp-editor-submit"
            editorComponent.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke("ENTER"), submitKey)
            editorComponent.actionMap.put(submitKey, object : AbstractAction() {
                override fun actionPerformed(e: ActionEvent?) = submitFromUi("editor-enter")
            })

            editorComponent.transferHandler = dropHandler
            AcpLogBus.emit("[input] editor bindings installed")
        }
    }

    private fun submitFromUi(source: String) {
        AcpLogBus.emit("[input] submit triggered from $source")
        logger.info("ACP input: submit from $source")
        val text = field.text.trim()
        if (text.isNotEmpty() || droppedItems.isNotEmpty()) {
            AcpLogBus.emit("[input] submit text length=${text.length}")
            onSubmit(text, droppedItems.values.map { it.file })
        } else {
            AcpLogBus.emit("[input] submit skipped: empty text")
        }
    }

    private fun installDropTarget() {
        val handler = object : TransferHandler() {
            override fun canImport(support: TransferSupport): Boolean {
                if (busy) return false
                return extractVirtualFiles(support.transferable).isNotEmpty()
            }

            override fun importData(support: TransferSupport): Boolean {
                val files = extractVirtualFiles(support.transferable)
                if (files.isEmpty()) return false
                ApplicationManager.getApplication().invokeLater {
                    files.forEach { addDroppedFile(it) }
                }
                return true
            }
        }
        dropHandler = handler
        field.transferHandler = handler
        transferHandler = handler
        ensureEditorBindings()
    }

    private fun addDroppedFile(file: VirtualFile) {
        if (droppedItems.containsKey(file.path)) return
        val item = DroppedItem(
            file = file,
            label = projectRelativeLabel(file),
            isDirectory = file.isDirectory
        )
        droppedItems[file.path] = item
        val chip = AttachmentChip(item)
        attachmentChips[file.path] = chip
        attachmentsPanel.add(chip)
        attachmentsPanel.isVisible = true
        attachmentsPanel.revalidate()
        attachmentsPanel.repaint()
    }

    private fun removeDroppedFile(path: String) {
        droppedItems.remove(path) ?: return
        attachmentChips.remove(path)?.let { attachmentsPanel.remove(it) }
        attachmentsPanel.isVisible = attachmentChips.isNotEmpty()
        attachmentsPanel.revalidate()
        attachmentsPanel.repaint()
    }

    private fun projectRelativeLabel(file: VirtualFile): String {
        val basePath = project.basePath?.let { java.nio.file.Path.of(it).normalize() }
        val filePath = runCatching { java.nio.file.Path.of(file.path).normalize() }.getOrNull()
        return if (basePath != null && filePath != null && filePath.startsWith(basePath)) {
            runCatching { basePath.relativize(filePath).toString().replace('\\', '/') }.getOrDefault(file.name)
        } else {
            file.name
        }
    }

    private fun extractVirtualFiles(transferable: Transferable): List<VirtualFile> {
        readVirtualFileFlavor(transferable)?.let { if (it.isNotEmpty()) return it }
        if (transferable.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
            val files = runCatching {
                @Suppress("UNCHECKED_CAST")
                transferable.getTransferData(DataFlavor.javaFileListFlavor) as List<File>
            }.getOrDefault(emptyList())
            return files.mapNotNull { LocalFileSystem.getInstance().findFileByIoFile(it) }
        }
        if (transferable.isDataFlavorSupported(DataFlavor.stringFlavor)) {
            val raw = runCatching {
                transferable.getTransferData(DataFlavor.stringFlavor) as String
            }.getOrNull().orEmpty()
            return raw.lineSequence()
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .mapNotNull { line ->
                    val path = runCatching {
                        if (line.startsWith("file:/")) URI(line).path else line
                    }.getOrNull() ?: return@mapNotNull null
                    LocalFileSystem.getInstance().findFileByPath(path)
                }
                .toList()
        }
        return emptyList()
    }

    private fun readVirtualFileFlavor(transferable: Transferable): List<VirtualFile>? {
        val flavor = transferable.transferDataFlavors.firstOrNull { flavor ->
            val rep = flavor.representationClass ?: return@firstOrNull false
            (rep.isArray && rep.componentType?.name == VirtualFile::class.java.name) ||
                    rep.name.contains("VirtualFile")
        } ?: return null
        val data = runCatching { transferable.getTransferData(flavor) }.getOrNull() ?: return null
        return when (data) {
            is Array<*> -> data.filterIsInstance<VirtualFile>()
            is Collection<*> -> data.filterIsInstance<VirtualFile>()
            is VirtualFile -> listOf(data)
            else -> emptyList()
        }
    }

    fun updateReasoningOptions(modes: List<SessionMode>) {
        modeIdByLabel.clear()
        modes.forEach { modeIdByLabel[it.name] = it.id.toString() }
        val first = modes.firstOrNull()?.name
        if (first != null) modeNameLabel.text = first
        setReasoningVisible(modes.isNotEmpty())
    }

    fun updateModelOptions(models: List<ModelInfo>) {
        modelIdByLabel.clear()
        models.forEach { modelIdByLabel[it.name] = it.modelId.toString() }
        val first = models.firstOrNull()?.name
        if (first != null) modelNameLabel.text = first
        setModelVisible(models.isNotEmpty())
    }

    private fun setReasoningVisible(visible: Boolean) {
        modePicker.isVisible = visible
    }

    private fun setModelVisible(visible: Boolean) {
        modelPicker.isVisible = visible
    }

    private fun showModePopup() {
        if (modeIdByLabel.isEmpty()) return
        var popup: JBPopup? = null
        val panel = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            isOpaque = false
            border = JBUI.Borders.empty(4, 0)
            minimumSize = Dimension(JBUI.scale(180), 0)
            add(popupHeaderRow("Effort"))
            modeIdByLabel.keys.forEach { label ->
                add(popupTextRow(label, selected = label == modeNameLabel.text) {
                    modeNameLabel.text = label
                    modeIdByLabel[label]?.let { onModeSelected(it) }
                    popup?.cancel()
                })
            }
        }
        popup = JBPopupFactory.getInstance()
            .createComponentPopupBuilder(panel, null)
            .setMovable(false).setResizable(false).setRequestFocus(true)
            .createPopup()
        popup.showUnderneathOf(modePicker)
    }

    private fun showModelPopup() {
        if (modelIdByLabel.isEmpty()) return
        var popup: JBPopup? = null
        val panel = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            isOpaque = false
            border = JBUI.Borders.empty(4, 0)
            minimumSize = Dimension(JBUI.scale(220), 0)
            add(popupHeaderRow("Model"))
            modelIdByLabel.keys.forEach { label ->
                add(popupTextRow(label, selected = label == modelNameLabel.text) {
                    modelNameLabel.text = label
                    modelIdByLabel[label]?.let { onModelSelected(it) }
                    popup?.cancel()
                })
            }
        }
        popup = JBPopupFactory.getInstance()
            .createComponentPopupBuilder(panel, null)
            .setMovable(false).setResizable(false).setRequestFocus(true)
            .createPopup()
        popup.showUnderneathOf(modelPicker)
    }

    private fun popupTextRow(
        text: String,
        selected: Boolean,
        onClick: () -> Unit
    ): JComponent {
        var hovered = false
        val row = object : JPanel(BorderLayout()) {
            override fun paintComponent(g: Graphics) {
                if (hovered || selected) {
                    val g2 = g.create() as java.awt.Graphics2D
                    g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                    g2.color = if (selected && !hovered) JBColor(0xDDE5EF, 0x383C42)
                    else JBColor(0xE8ECF1, 0x3D4045)
                    val inset = JBUI.scale(4)
                    g2.fillRoundRect(inset, 0, width - inset * 2, height, JBUI.scale(6), JBUI.scale(6))
                    g2.dispose()
                }
                super.paintComponent(g)
            }
        }
        row.isOpaque = false
        row.alignmentX = java.awt.Component.LEFT_ALIGNMENT
        row.border = JBUI.Borders.empty(0, 8, 0, 8)
        row.cursor = java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR)

        val checkLabel = JBLabel(if (selected) AllIcons.Actions.Checked else AllIcons.Nodes.EmptyNode).apply {
            border = JBUI.Borders.emptyRight(4)
        }
        val textLabel = JBLabel(text)
        val inner = JPanel(FlowLayout(FlowLayout.LEFT, 0, JBUI.scale(4))).apply {
            isOpaque = false
            add(checkLabel)
            add(textLabel)
        }
        row.add(inner)
        row.maximumSize = Dimension(Int.MAX_VALUE, inner.preferredSize.height + JBUI.scale(8))

        val adapter = object : java.awt.event.MouseAdapter() {
            override fun mouseClicked(e: java.awt.event.MouseEvent) = onClick()
            override fun mouseEntered(e: java.awt.event.MouseEvent) {
                hovered = true; row.repaint()
            }

            override fun mouseExited(e: java.awt.event.MouseEvent) {
                val pt = SwingUtilities.convertPoint(e.component, e.point, row)
                if (!row.contains(pt)) {
                    hovered = false; row.repaint()
                }
            }
        }
        row.addMouseListener(adapter)
        inner.addMouseListener(adapter)
        checkLabel.addMouseListener(adapter)
        textLabel.addMouseListener(adapter)
        return row
    }
}
