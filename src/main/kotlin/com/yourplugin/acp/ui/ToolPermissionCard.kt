package com.yourplugin.acp.ui

import com.intellij.icons.AllIcons
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPanel
import com.intellij.util.ui.JBUI
import com.yourplugin.acp.session.PendingPermission
import com.yourplugin.acp.session.PermissionKind
import java.awt.BorderLayout
import java.awt.Component
import java.awt.Cursor
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.BoxLayout
import javax.swing.Icon
import javax.swing.JComponent

class ToolPermissionCard(
    private val pending: PendingPermission,
    private val onOptionSelected: (String) -> Unit,
    private val onSaveRule: (toolKind: String, pattern: String?, allow: Boolean) -> Unit
) : JBPanel<ToolPermissionCard>(BorderLayout()) {

    private val allowAlwaysOption = pending.options.firstOrNull { it.kind == PermissionKind.ALLOW_ALWAYS }
    private val allowOnceOption   = pending.options.firstOrNull { it.kind == PermissionKind.ALLOW_ONCE }
    private val rejectOnceOption  = pending.options.firstOrNull { it.kind == PermissionKind.REJECT_ONCE }

    init {
        isOpaque = false
        add(buildCard(), BorderLayout.CENTER)
        add(buildActionRows(), BorderLayout.SOUTH)
    }

    // ── Tool card (collapsible, shows path/description) ───────────────────────

    private fun buildCard(): JComponent {
        val body = pending.description
            ?.takeIf { it.isNotBlank() }
            ?.let { desc ->
                JBPanel<JBPanel<*>>().apply {
                    layout = BoxLayout(this, BoxLayout.Y_AXIS)
                    isOpaque = false
                    add(JBLabel("<html><small>$desc</small></html>").apply {
                        foreground = JBColor.GRAY
                    })
                }
            }
        return ToolCardPanel(
            title = pending.title,
            icon = iconForKind(),
            tone = ToolCardPanel.Tone.WARNING,
            subtitle = summarizeRawInput(),
            body = body,
            startCollapsed = false
        )
    }

    // ── Action rows (always visible below the card) ───────────────────────────

    private fun buildActionRows(): JComponent {
        val allowFg  = JBColor(0x1B8F4D, 0x5FD38D)
        val rejectFg = JBColor(0xC62828, 0xFF8A80)

        return JBPanel<JBPanel<*>>().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            isOpaque = false
            border = JBUI.Borders.emptyTop(3)

            // Always Allow — uses the native ALLOW_ALWAYS option when available,
            // otherwise saves a rule and dismisses with ALLOW_ONCE.
            add(actionRow(AllIcons.Actions.Checked, "Always Allow", allowFg, shortcut = null) {
                if (allowAlwaysOption != null) {
                    onOptionSelected(allowAlwaysOption.optionId)
                } else {
                    onSaveRule(pending.kind, null, true)
                    allowOnceOption?.let { onOptionSelected(it.optionId) }
                }
            })

            if (allowOnceOption != null) {
                add(actionRow(AllIcons.Actions.Checked, "Allow", allowFg, shortcut = "Alt+Shift+A") {
                    onOptionSelected(allowOnceOption.optionId)
                })
            }

            if (rejectOnceOption != null) {
                add(actionRow(AllIcons.Actions.Cancel, "Reject", rejectFg, shortcut = null) {
                    onOptionSelected(rejectOnceOption.optionId)
                })
            }
        }
    }

    private fun actionRow(
        icon: Icon,
        label: String,
        fg: JBColor,
        shortcut: String?,
        onClick: () -> Unit,
    ): JComponent {
        // Inner content: icon + label packed left, shortcut to the right
        val labelGroup = JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.LEFT, JBUI.scale(4), 0)).apply {
            isOpaque = false
            add(JBLabel(label).apply { foreground = fg })
            if (shortcut != null) {
                add(JBLabel(shortcut).apply {
                    foreground = JBColor.GRAY
                    font = JBUI.Fonts.smallFont()
                })
            }
        }
        val inner = JBPanel<JBPanel<*>>(BorderLayout()).apply {
            isOpaque = false
            add(JBLabel(icon).apply { border = JBUI.Borders.emptyRight(6) }, BorderLayout.WEST)
            add(labelGroup, BorderLayout.CENTER)
        }

        return JBPanel<JBPanel<*>>(BorderLayout()).apply {
            isOpaque = true
            background = JBColor.PanelBackground
            border = JBUI.Borders.empty(3, 8)
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
            alignmentX = Component.LEFT_ALIGNMENT
            maximumSize = Dimension(Int.MAX_VALUE, JBUI.scale(28))
            add(inner, BorderLayout.WEST)
            addMouseListener(object : MouseAdapter() {
                override fun mouseClicked(e: MouseEvent) = onClick()
                override fun mouseEntered(e: MouseEvent) {
                    background = JBColor.namedColor("List.selectionBackground", JBColor(0xEEF0F2, 0x34373B))
                    repaint()
                }
                override fun mouseExited(e: MouseEvent) {
                    background = JBColor.PanelBackground
                    repaint()
                }
            })
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private fun iconForKind() = when (pending.kind) {
        "execute"     -> AllIcons.Actions.Run_anything
        "edit"        -> AllIcons.Actions.Edit
        "read"        -> AllIcons.Actions.Preview
        "switch_mode" -> AllIcons.Actions.ChangeView
        "delete"      -> AllIcons.Actions.Cancel
        else          -> AllIcons.General.Warning
    }

    private fun summarizeRawInput(): String? {
        val rawInput = pending.rawInput ?: return null
        return when (pending.kind) {
            "execute" -> listOfNotNull(rawInput["command"], rawInput["cwd"])
                .joinToString(" · ") { it.toString() }
                .ifBlank { null }
            else -> rawInput["path"]?.toString()
                ?: rawInput["destinationPath"]?.toString()
                ?: rawInput["sourcePath"]?.toString()
        }
    }
}
