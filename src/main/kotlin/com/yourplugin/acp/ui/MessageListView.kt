package com.yourplugin.acp.ui

import com.intellij.openapi.project.Project
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBPanel
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBUI
import com.yourplugin.acp.session.ChatMessage
import java.awt.BorderLayout
import java.awt.Component
import java.awt.Dimension
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.JComponent
import javax.swing.ScrollPaneConstants
import javax.swing.SwingUtilities

class MessageListView(project: Project) : JBPanel<MessageListView>(BorderLayout()) {
    private val listPanel = JBPanel<JBPanel<*>>().apply {
        layout = BoxLayout(this, BoxLayout.Y_AXIS)
        border = JBUI.Borders.empty(8)
        isOpaque = true
        background = JBColor.PanelBackground
    }
    private val scrollPane = JBScrollPane(listPanel)
    private val renderer = MessageRenderer(project)
    private var stickToBottom = true
    private var currentMessages: List<ChatMessage> = emptyList()
    private var pendingPermissionCards: List<JComponent> = emptyList()

    // Stored so it can be removed in removeNotify().
    private val scrollAdjustmentListener = java.awt.event.AdjustmentListener {
        val bar = scrollPane.verticalScrollBar
        stickToBottom = bar.value + bar.visibleAmount >= bar.maximum - JBUI.scale(20)
    }

    init {
        scrollPane.horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
        scrollPane.verticalScrollBar.addAdjustmentListener(scrollAdjustmentListener)
        add(scrollPane, BorderLayout.CENTER)
    }

    override fun removeNotify() {
        super.removeNotify()
        scrollPane.verticalScrollBar.removeAdjustmentListener(scrollAdjustmentListener)
    }

    fun render(messages: List<ChatMessage>) {
        currentMessages = messages
        rebuild()
    }

    fun updatePendingPermissions(cards: List<JComponent>) {
        pendingPermissionCards = cards
        rebuild()
    }

    private fun rebuild() {
        listPanel.removeAll()
        currentMessages.forEach { message ->
            val row = renderer.render(message)
            row.alignmentX = Component.LEFT_ALIGNMENT
            row.maximumSize = Dimension(Int.MAX_VALUE, Int.MAX_VALUE)
            listPanel.add(row)
            listPanel.add(Box.createVerticalStrut(JBUI.scale(6)))
        }
        pendingPermissionCards.forEach { card ->
            card.alignmentX = Component.LEFT_ALIGNMENT
            card.maximumSize = Dimension(Int.MAX_VALUE, Int.MAX_VALUE)
            listPanel.add(card)
            listPanel.add(Box.createVerticalStrut(JBUI.scale(6)))
        }
        listPanel.add(Box.createVerticalGlue())
        revalidate()
        repaint()
        if (stickToBottom) {
            SwingUtilities.invokeLater {
                val bar = scrollPane.verticalScrollBar
                bar.value = bar.maximum
            }
        }
    }
}
