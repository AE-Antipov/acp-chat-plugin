package com.yourplugin.acp.ui

import com.intellij.ui.components.JBPanel
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import com.intellij.openapi.ui.ComboBox
import com.yourplugin.acp.process.AgentDescriptor
import java.awt.BorderLayout
import javax.swing.DefaultListCellRenderer
import javax.swing.JList

class AgentSelectorPanel(
    private val onAgentSelected: (AgentDescriptor?) -> Unit
) : JBPanel<AgentSelectorPanel>(BorderLayout()) {
    private val combo = ComboBox<AgentDescriptor>()

    init {
        border = JBUI.Borders.empty(4)
        add(JBLabel("Agent"), BorderLayout.WEST)
        add(combo, BorderLayout.CENTER)
        combo.addActionListener {
            onAgentSelected(combo.selectedItem as? AgentDescriptor)
        }
    }

    fun setAgents(agents: List<AgentDescriptor>) {
        combo.removeAllItems()
        agents.forEach { combo.addItem(it) }
        if (combo.itemCount > 0 && combo.selectedItem == null) {
            combo.selectedIndex = 0
        }
        combo.setRenderer(object : DefaultListCellRenderer() {
            override fun getListCellRendererComponent(
                list: JList<*>?,
                value: Any?,
                index: Int,
                isSelected: Boolean,
                cellHasFocus: Boolean
            ) = super.getListCellRendererComponent(
                list,
                (value as? AgentDescriptor)?.displayName ?: "",
                index,
                isSelected,
                cellHasFocus
            )
        })
    }

    fun selectedAgent(): AgentDescriptor? = combo.selectedItem as? AgentDescriptor
}
