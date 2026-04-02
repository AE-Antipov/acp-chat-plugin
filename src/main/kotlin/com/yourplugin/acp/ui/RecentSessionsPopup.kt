package com.yourplugin.acp.ui

import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPanel
import com.intellij.util.ui.JBUI
import com.yourplugin.acp.session.ThreadHistory
import java.awt.BorderLayout
import java.awt.Component
import java.awt.Cursor
import java.awt.Dimension
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.util.concurrent.atomic.AtomicReference
import javax.swing.BoxLayout
import javax.swing.JSeparator

object RecentSessionsPopup {
    private const val MAX_RECENT = 5
    private const val POPUP_WIDTH = 380

    fun show(
        anchor: Component?,
        dataContext: DataContext,
        snapshots: List<ThreadHistory.Snapshot>,
        onSelect: (ThreadHistory.Snapshot) -> Unit,
        onViewAll: () -> Unit,
    ) {
        val dismissRef = AtomicReference<() -> Unit> {}

        val content = buildContent(
            snapshots = snapshots.take(MAX_RECENT),
            onSelect = { snapshot -> dismissRef.get()(); onSelect(snapshot) },
            onViewAll = { dismissRef.get()(); onViewAll() },
        )

        val popup = JBPopupFactory.getInstance()
            .createComponentPopupBuilder(content, null)
            .setRequestFocus(true)
            .setResizable(false)
            .setMovable(false)
            .createPopup()

        dismissRef.set { popup.cancel() }

        if (anchor != null) popup.showUnderneathOf(anchor)
        else popup.showInBestPositionFor(dataContext)
    }

    private fun buildContent(
        snapshots: List<ThreadHistory.Snapshot>,
        onSelect: (ThreadHistory.Snapshot) -> Unit,
        onViewAll: () -> Unit,
    ): JBPanel<*> {
        val root = object : JBPanel<JBPanel<*>>() {
            override fun getPreferredSize(): java.awt.Dimension {
                val d = super.getPreferredSize()
                return java.awt.Dimension(POPUP_WIDTH, d.height)
            }
        }.apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            border = JBUI.Borders.empty(4, 0)
        }

        root.add(JBLabel("Recently Updated").apply {
            foreground = JBColor.GRAY
            font = JBUI.Fonts.smallFont()
            border = JBUI.Borders.empty(4, 12, 6, 12)
            alignmentX = Component.LEFT_ALIGNMENT
        })

        if (snapshots.isEmpty()) {
            root.add(JBLabel("No recent sessions").apply {
                foreground = JBColor.GRAY
                border = JBUI.Borders.empty(4, 12, 8, 12)
                alignmentX = Component.LEFT_ALIGNMENT
            })
        } else {
            snapshots.forEach { snapshot ->
                root.add(sessionRow(snapshot, onSelect))
            }
        }

        root.add(JSeparator().apply {
            maximumSize = Dimension(Int.MAX_VALUE, 1)
            alignmentX = Component.LEFT_ALIGNMENT
        })

        root.add(viewAllRow(onViewAll))

        return root
    }

    private fun sessionRow(
        snapshot: ThreadHistory.Snapshot,
        onSelect: (ThreadHistory.Snapshot) -> Unit,
    ): JBPanel<*> {
        val fullText = snapshot.preview.ifBlank { "Session ${snapshot.sessionId.take(8)}" }
        val label = JBLabel(truncate(fullText, 58)).apply {
            toolTipText = fullText
        }

        return JBPanel<JBPanel<*>>(BorderLayout()).apply {
            isOpaque = true
            border = JBUI.Borders.empty(5, 12)
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
            maximumSize = Dimension(POPUP_WIDTH, Int.MAX_VALUE)
            alignmentX = Component.LEFT_ALIGNMENT
            add(label, BorderLayout.CENTER)
            addMouseListener(hoverListener(
                onClick = { onSelect(snapshot) },
                onColors = { bg, fg -> background = bg; label.foreground = fg; repaint() },
            ))
        }
    }

    private fun viewAllRow(onViewAll: () -> Unit): JBPanel<*> {
        val label = JBLabel("View All")

        return JBPanel<JBPanel<*>>(BorderLayout()).apply {
            isOpaque = true
            border = JBUI.Borders.empty(5, 12)
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
            maximumSize = Dimension(POPUP_WIDTH, Int.MAX_VALUE)
            alignmentX = Component.LEFT_ALIGNMENT
            add(label, BorderLayout.WEST)
            addMouseListener(hoverListener(
                onClick = { onViewAll() },
                onColors = { bg, fg -> background = bg; label.foreground = fg; repaint() },
            ))
        }
    }

    private fun hoverListener(
        onClick: () -> Unit,
        onColors: (background: java.awt.Color, foreground: java.awt.Color) -> Unit,
    ) = object : MouseAdapter() {
        override fun mouseClicked(e: MouseEvent) = onClick()
        override fun mouseEntered(e: MouseEvent) = onColors(
            JBColor.namedColor("List.selectionBackground", JBColor(0x3875D6, 0x2F65CA)),
            JBColor.namedColor("List.selectionForeground", JBColor.WHITE),
        )
        override fun mouseExited(e: MouseEvent) = onColors(
            JBColor.PanelBackground,
            JBColor.foreground(),
        )
    }

    private fun truncate(text: String, maxLen: Int): String =
        if (text.length > maxLen) text.take(maxLen - 1) + "…" else text
}
