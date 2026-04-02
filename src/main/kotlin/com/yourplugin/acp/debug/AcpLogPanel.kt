package com.yourplugin.acp.debug

import com.intellij.openapi.Disposable
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.util.ui.JBUI
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.swing.Swing
import java.awt.BorderLayout
import javax.swing.JPanel

class AcpLogPanel : JPanel(BorderLayout()), Disposable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Swing)
    private val area = JBTextArea().apply {
        isEditable = false
        border = JBUI.Borders.empty(8)
    }

    init {
        add(JBScrollPane(area), BorderLayout.CENTER)
        scope.launch {
            AcpLogBus.events.collect { line ->
                area.append(line)
                area.append("\n")
            }
        }
    }

    override fun dispose() {
        scope.cancel()
    }
}
