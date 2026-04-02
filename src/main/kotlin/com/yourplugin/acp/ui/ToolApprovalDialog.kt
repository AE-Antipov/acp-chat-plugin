package com.yourplugin.acp.ui

import com.intellij.ui.components.JBPanel
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import com.yourplugin.acp.session.ToolPermissionRequest
import java.awt.FlowLayout
import javax.swing.JButton

class ToolApprovalDialog(
    request: ToolPermissionRequest,
    onAllow: () -> Unit,
    onAllowAll: () -> Unit,
    onDeny: () -> Unit
) : JBPanel<ToolApprovalDialog>(FlowLayout(FlowLayout.LEFT)) {
    init {
        border = JBUI.Borders.empty(6)
        add(JBLabel("Tool request: ${request.toolCall.title}"))
        add(JButton("Allow").apply { addActionListener { onAllow() } })
        add(JButton("Allow All (this session)").apply { addActionListener { onAllowAll() } })
        add(JButton("Deny").apply { addActionListener { onDeny() } })
    }
}
