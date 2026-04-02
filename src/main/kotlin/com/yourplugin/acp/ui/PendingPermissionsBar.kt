package com.yourplugin.acp.ui

import com.intellij.icons.AllIcons
import com.intellij.ui.components.JBPanel
import java.awt.BorderLayout

class PendingPermissionsBar(
    private val onAllowAll: () -> Unit,
    private val onDenyAll: () -> Unit
) : JBPanel<PendingPermissionsBar>(BorderLayout()) {

    private val card = ToolCardPanel(
        title = "Pending Tool Permissions",
        icon = AllIcons.General.Warning,
        tone = ToolCardPanel.Tone.WARNING,
        actions = ToolCardPanel.actionRow(
            ToolCardPanel.actionButton("Allow All", AllIcons.Actions.Checked, onAllowAll),
            ToolCardPanel.actionButton("Deny All", AllIcons.Actions.Cancel, onDenyAll)
        )
    )

    init {
        add(card, BorderLayout.CENTER)
        isVisible = false
    }

    fun updateCount(count: Int) {
        card.updateSubtitle("$count action${if (count == 1) "" else "s"} waiting for approval")
        isVisible = count >= 2
    }
}
