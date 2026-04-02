package com.yourplugin.acp.ui

import com.intellij.icons.AllIcons
import com.intellij.ui.DocumentAdapter
import com.intellij.ui.JBColor
import com.intellij.ui.SearchTextField
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBPanel
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBUI
import com.yourplugin.acp.session.ThreadHistory
import java.awt.BorderLayout
import java.awt.Component
import java.awt.Cursor
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.swing.DefaultListCellRenderer
import javax.swing.DefaultListModel
import javax.swing.DefaultListSelectionModel
import javax.swing.JList
import javax.swing.JMenuItem
import javax.swing.JPopupMenu
import javax.swing.event.DocumentEvent

class ThreadHistoryPanel(
    private val onBack: () -> Unit,
    private val onSelect: (ThreadHistory.Snapshot) -> Unit,
    private val onDelete: (ThreadHistory.Snapshot) -> Unit,
) : JBPanel<ThreadHistoryPanel>(BorderLayout()) {

    // ── Item model ────────────────────────────────────────────────────────────

    private sealed class Item {
        data class SectionHeader(val label: String) : Item()
        data class Session(val snapshot: ThreadHistory.Snapshot) : Item()
    }

    // ── State ─────────────────────────────────────────────────────────────────

    private var allSnapshots: List<ThreadHistory.Snapshot> = emptyList()
    private val listModel = DefaultListModel<Item>()

    // ── Widgets ───────────────────────────────────────────────────────────────

    private val searchField = SearchTextField(false).apply {
        textEditor.emptyText.text = "Search threads..."
        addDocumentListener(object : DocumentAdapter() {
            override fun textChanged(e: DocumentEvent) = rebuild()
        })
    }

    private val list = object : JBList<Item>(listModel) {
        // Prevent horizontal scroll — cells must fit within the viewport width
        override fun getScrollableTracksViewportWidth(): Boolean = true
    }.apply {
        cellRenderer = HistoryItemRenderer()
        // Headers are not selectable
        selectionModel = object : DefaultListSelectionModel() {
            override fun setSelectionInterval(i0: Int, i1: Int) {
                if (i0 in 0 until listModel.size && listModel.getElementAt(i0) is Item.SectionHeader) return
                super.setSelectionInterval(i0, i1)
            }
        }
    }

    // ── Init ──────────────────────────────────────────────────────────────────

    init {
        val headerBar = JBPanel<JBPanel<*>>(BorderLayout()).apply {
            border = JBUI.Borders.empty(6, 10)
            val backBtn = JBLabel(AllIcons.Actions.Back).apply {
                cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
                addMouseListener(object : MouseAdapter() {
                    override fun mouseClicked(e: MouseEvent) = onBack()
                })
            }
            add(backBtn, BorderLayout.WEST)
            add(JBLabel("History").apply {
                font = JBUI.Fonts.label(13f).asBold()
                border = JBUI.Borders.emptyLeft(8)
            }, BorderLayout.CENTER)
        }

        val topPanel = JBPanel<JBPanel<*>>().apply {
            layout = javax.swing.BoxLayout(this, javax.swing.BoxLayout.Y_AXIS)
            border = JBUI.Borders.customLineBottom(JBColor.border())
            add(headerBar)
            add(JBPanel<JBPanel<*>>(BorderLayout()).apply {
                border = JBUI.Borders.empty(4, 8)
                add(searchField, BorderLayout.CENTER)
            })
        }

        add(topPanel, BorderLayout.NORTH)
        add(JBScrollPane(list).apply { border = JBUI.Borders.empty() }, BorderLayout.CENTER)

        list.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (e.button != MouseEvent.BUTTON1) return
                val index = list.locationToIndex(e.point)
                if (index < 0) return
                (listModel.getElementAt(index) as? Item.Session)?.let { onSelect(it.snapshot) }
            }

            override fun mousePressed(e: MouseEvent) = maybeShowContextMenu(e)
            override fun mouseReleased(e: MouseEvent) = maybeShowContextMenu(e)

            private fun maybeShowContextMenu(e: MouseEvent) {
                if (!e.isPopupTrigger) return
                val index = list.locationToIndex(e.point)
                if (index < 0) return
                val item = listModel.getElementAt(index) as? Item.Session ?: return
                JPopupMenu().apply {
                    add(JMenuItem("Delete").apply {
                        addActionListener { onDelete(item.snapshot) }
                    })
                }.show(list, e.x, e.y)
            }
        })
    }

    // ── Public API ────────────────────────────────────────────────────────────

    fun update(snapshots: List<ThreadHistory.Snapshot>) {
        allSnapshots = snapshots
        rebuild()
    }

    // ── Private ───────────────────────────────────────────────────────────────

    private fun rebuild() {
        val query = searchField.text.trim().lowercase()
        val filtered = if (query.isEmpty()) allSnapshots
        else allSnapshots.filter { it.preview.lowercase().contains(query) }

        listModel.clear()
        group(filtered).forEach { (header, items) ->
            listModel.addElement(Item.SectionHeader(header))
            items.forEach { listModel.addElement(Item.Session(it)) }
        }
    }

    private fun group(snapshots: List<ThreadHistory.Snapshot>): LinkedHashMap<String, List<ThreadHistory.Snapshot>> {
        val today = LocalDate.now()
        val buckets = linkedMapOf(
            "Today" to mutableListOf<ThreadHistory.Snapshot>(),
            "Yesterday" to mutableListOf(),
            "This Week" to mutableListOf(),
            "Past Week" to mutableListOf(),
            "All" to mutableListOf(),
        )
        for (s in snapshots) {
            val date = Instant.ofEpochMilli(s.createdAt).atZone(ZoneId.systemDefault()).toLocalDate()
            val key = when {
                date == today -> "Today"
                date == today.minusDays(1) -> "Yesterday"
                date.isAfter(today.minusDays(7)) -> "This Week"
                date.isAfter(today.minusDays(14)) -> "Past Week"
                else -> "All"
            }
            buckets[key]!!.add(s)
        }
        return LinkedHashMap(buckets.filter { it.value.isNotEmpty() })
    }

    private fun relativeTime(createdAt: Long): String {
        val zdt = Instant.ofEpochMilli(createdAt).atZone(ZoneId.systemDefault())
        val diffDays = LocalDate.now().toEpochDay() - zdt.toLocalDate().toEpochDay()
        return when {
            diffDays == 0L -> DateTimeFormatter.ofPattern("HH:mm").format(zdt)
            diffDays < 30 -> "${diffDays}d"
            diffDays < 365 -> "${diffDays / 30}mo"
            else -> "${diffDays / 365}y"
        }
    }

    // ── Cell renderer ─────────────────────────────────────────────────────────

    private inner class HistoryItemRenderer : DefaultListCellRenderer() {
        // Section header
        private val headerLabel = JBLabel().apply {
            foreground = JBColor.GRAY
            font = JBUI.Fonts.smallFont()
        }
        private val headerPanel = JBPanel<JBPanel<*>>(BorderLayout()).apply {
            isOpaque = true
            border = JBUI.Borders.empty(10, 12, 3, 12)
            add(headerLabel, BorderLayout.WEST)
        }

        // Session row
        private val previewLabel = JBLabel().apply {
            minimumSize = java.awt.Dimension(0, 0)
        }
        private val timeLabel = JBLabel().apply {
            font = JBUI.Fonts.smallFont()
            border = JBUI.Borders.emptyLeft(10)
            // Never let BorderLayout shrink the time column
            horizontalAlignment = javax.swing.SwingConstants.RIGHT
        }
        private val rowPanel = JBPanel<JBPanel<*>>(BorderLayout()).apply {
            isOpaque = true
            border = JBUI.Borders.empty(7, 12)
            add(previewLabel, BorderLayout.CENTER)
            add(timeLabel, BorderLayout.EAST)
        }

        override fun getListCellRendererComponent(
            list: JList<*>,
            value: Any?,
            index: Int,
            isSelected: Boolean,
            cellHasFocus: Boolean,
        ): Component = when (value) {
            is Item.SectionHeader -> {
                headerLabel.text = value.label
                headerPanel.background = list.background
                headerPanel
            }
            is Item.Session -> {
                val text = value.snapshot.preview.ifBlank { "Session ${value.snapshot.sessionId.take(8)}" }
                previewLabel.text = text
                previewLabel.toolTipText = text
                timeLabel.text = relativeTime(value.snapshot.createdAt)

                val selBg = JBColor.namedColor("List.selectionBackground", JBColor(0x3875D6, 0x2F65CA))
                val selFg = JBColor.namedColor("List.selectionForeground", JBColor.WHITE)
                rowPanel.background = if (isSelected) selBg else list.background
                previewLabel.foreground = if (isSelected) selFg else list.foreground
                timeLabel.foreground = if (isSelected) selFg else JBColor.GRAY
                rowPanel
            }
            else -> super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus)
        }
    }
}
