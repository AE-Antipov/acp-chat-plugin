package com.yourplugin.acp.ui

import com.intellij.diff.DiffDialogHints
import com.intellij.diff.DiffContentFactory
import com.intellij.diff.DiffManager
import com.intellij.diff.chains.SimpleDiffRequestChain
import com.intellij.diff.requests.SimpleDiffRequest
import com.intellij.icons.AllIcons
import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.openapi.project.Project
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPanel
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.util.ui.JBUI
import com.yourplugin.acp.bridge.FileChange
import com.yourplugin.acp.bridge.FileTracker
import java.awt.BorderLayout
import java.awt.Cursor
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.Icon
import javax.swing.SwingConstants

class FileChangesReviewBar(
    private val project: Project,
    private val changeTracker: FileTracker,
    private val onAllAccepted: () -> Unit
) : JBPanel<FileChangesReviewBar>(BorderLayout()) {
    private var isExpanded = false
    private val fileListPanel = JBPanel<JBPanel<*>>(VerticalLayout(0)).apply {
        isOpaque = false
    }

    init {
        isVisible = false
    }

    fun refresh() {
        removeAll()
        val changes = changeTracker.changes
        if (changes.isEmpty()) {
            isVisible = false
            revalidate()
            repaint()
            return
        }

        isVisible = true
        fileListPanel.isVisible = isExpanded
        rebuildFileList()
        add(
            ToolCardPanel(
                title = "Edit",
                icon = AllIcons.Actions.Edit,
                tone = ToolCardPanel.Tone.EDIT,
                subtitle = "${changes.size} file${if (changes.size == 1) "" else "s"} changed",
                body = fileListPanel,
                actions = ToolCardPanel.actionRow(
                    ToolCardPanel.actionButton(if (isExpanded) "Hide Files" else "Show Files") {
                        isExpanded = !isExpanded
                        fileListPanel.isVisible = isExpanded
                        revalidate()
                        repaint()
                    },
                    ToolCardPanel.actionButton("Keep All") {
                        changeTracker.acceptAll()
                        onAllAccepted()
                        refresh()
                    },
                    ToolCardPanel.actionButton("Reject All") {
                        changeTracker.revertAll()
                        refresh()
                    },
                    ToolCardPanel.actionButton("Review", AllIcons.Actions.Diff) {
                        openDiffReview()
                    }
                )
            ),
            BorderLayout.CENTER
        )
        revalidate()
        repaint()
    }

    private fun rebuildFileList() {
        fileListPanel.removeAll()
        changeTracker.changes.forEach { change ->
            fileListPanel.add(createFileRow(change))
        }
    }

    private fun createFileRow(change: FileChange): JBPanel<*> {
        val fileName = change.filePath.substringAfterLast('/').substringAfterLast('\\')
        val stats = when {
            change.isNewFile -> "new"
            change.isDeleted -> "deleted"
            else -> buildString {
                if (change.linesAdded > 0) append("+${change.linesAdded}")
                if (change.linesRemoved > 0) {
                    if (isNotEmpty()) append(" ")
                    append("-${change.linesRemoved}")
                }
            }.ifBlank { "modified" }
        }

        val fileIcon = runCatching {
            FileTypeManager.getInstance().getFileTypeByFileName(fileName).icon
        }.getOrNull() ?: AllIcons.FileTypes.Any_type

        val body = JBPanel<JBPanel<*>>().apply {
            layout = VerticalLayout(JBUI.scale(2))
            isOpaque = false
            add(JBLabel("<html><b>$fileName</b></html>", fileIcon, SwingConstants.LEFT).apply {
                toolTipText = change.filePath
            })
            add(JBLabel(change.filePath).apply {
                foreground = JBColor.GRAY
                toolTipText = change.filePath
            })
            add(JBLabel(stats).apply { foreground = JBColor.GRAY })
        }

        return JBPanel<JBPanel<*>>(BorderLayout()).apply {
            isOpaque = false
            border = JBUI.Borders.emptyBottom(6)
            add(
                ToolCardPanel(
                    title = "Edit",
                    icon = AllIcons.Actions.Edit,
                    tone = ToolCardPanel.Tone.EDIT,
                    subtitle = change.filePath,
                    body = body,
                    actions = ToolCardPanel.actionRow(
                        ToolCardPanel.actionButton("Keep") {
                            changeTracker.acceptFile(change.filePath)
                            refresh()
                        },
                        ToolCardPanel.actionButton("Reject") {
                            changeTracker.revertFile(change.filePath)
                            refresh()
                        },
                        ToolCardPanel.actionButton("Review", AllIcons.Actions.Diff) {
                            openFileDiff(change)
                        }
                    )
                ),
                BorderLayout.CENTER
            )
        }
    }

    private fun openFileDiff(change: FileChange) {
        val request = SimpleDiffRequest(
            "Agent Changes: ${change.filePath}",
            DiffContentFactory.getInstance().create(project, change.originalContent, change.virtualFile?.fileType),
            DiffContentFactory.getInstance().create(project, change.newContent, change.virtualFile?.fileType),
            "Before",
            "After"
        )
        DiffManager.getInstance().showDiff(project, request)
    }

    private fun openDiffReview() {
        val requests = changeTracker.changes.map { change ->
            SimpleDiffRequest(
                change.filePath,
                DiffContentFactory.getInstance().create(project, change.originalContent, change.virtualFile?.fileType),
                DiffContentFactory.getInstance().create(project, change.newContent, change.virtualFile?.fileType),
                "Before",
                "After"
            )
        }
        if (requests.isNotEmpty()) {
            DiffManager.getInstance().showDiff(project, SimpleDiffRequestChain(requests), DiffDialogHints.DEFAULT)
        }
    }

}
