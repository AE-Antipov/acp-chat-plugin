package com.yourplugin.acp.ui

import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.ui.content.ContentFactory

class AcpToolWindowFactory : ToolWindowFactory, DumbAware {
    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        val panel = AcpChatPanel(project)
        val content = ContentFactory.getInstance().createContent(panel, "", false)
        content.setDisposer(panel)
        toolWindow.contentManager.addContent(content)
        toolWindow.setTitleActions(
            listOf(
                object : DumbAwareAction("New Session", "Start new session", AllIcons.General.Add) {
                    override fun update(e: AnActionEvent) {
                        e.presentation.isEnabled = panel.isAgentChosen()
                    }
                    override fun actionPerformed(e: AnActionEvent) {
                        panel.triggerNewSessionFromToolbar()
                    }
                },
                object : DumbAwareAction("History", "Show session history", AllIcons.Vcs.History) {
                    override fun update(e: AnActionEvent) {
                        e.presentation.isEnabled = panel.isAgentChosen()
                    }
                    override fun actionPerformed(e: AnActionEvent) {
                        panel.triggerHistoryFromToolbar(e)
                    }
                }
            )
        )
    }

    override fun shouldBeAvailable(project: Project): Boolean = true
}
