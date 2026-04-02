package com.yourplugin.acp.ui

import com.intellij.icons.AllIcons
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPanel
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.Component
import javax.swing.BorderFactory
import javax.swing.Icon
import javax.swing.JComponent
import javax.swing.JButton
import javax.swing.SwingConstants

class ToolCardPanel(
    title: String,
    icon: Icon,
    private val tone: Tone = Tone.EDIT,
    subtitle: String? = null,
    body: JComponent? = null,
    actions: JComponent? = null,
    startCollapsed: Boolean = true,
    bodyPadding: Boolean = true
) : JBPanel<ToolCardPanel>(BorderLayout()) {
    private val bodyContainer = body?.let { wrapBody(it, bodyPadding) }
    private val actionsContainer = actions?.let(::wrapActions)
    private val collapsible = bodyContainer != null || actionsContainer != null
    private var collapsed = startCollapsed && collapsible
    private var toggleButton: JButton? = null
    // Stored so callers can update the subtitle without rebuilding the entire card.
    private val subtitleLabel = JBLabel("").apply {
        foreground = tone.subtitleFg
        horizontalAlignment = SwingConstants.RIGHT
        isVisible = false
    }

    enum class Tone(
        val border: JBColor,
        val headerBg: JBColor,
        val bodyBg: JBColor,
        val titleFg: JBColor,
        val subtitleFg: JBColor
    ) {
        EDIT(
            border = JBColor(0xC9D1DB, 0x4C5663),
            headerBg = JBColor(0xEEF0F2, 0x34373B),
            bodyBg = JBColor(0xFFFFFF, 0x2B2B2B),
            titleFg = JBColor(0x222222, 0xD8D8D8),
            subtitleFg = JBColor(0x555555, 0xA8A8A8)
        ),
        WARNING(
            border = JBColor(0xE8A838, 0xCC8833),
            headerBg = JBColor(0xFFF2CC, 0x4A3D22),
            bodyBg = JBColor(0xFFF8E7, 0x3D3522),
            titleFg = JBColor(0x553800, 0xF2D58A),
            subtitleFg = JBColor(0x7A6333, 0xD0BB86)
        ),
        INFO(
            border = JBColor(0x3574F0, 0x467FF7),
            headerBg = JBColor(0xE8F0FF, 0x2F3A52),
            bodyBg = JBColor(0xF0F4FF, 0x2B3040),
            titleFg = JBColor(0x1E3A78, 0xBBD1FF),
            subtitleFg = JBColor(0x4D6596, 0x90A9D7)
        )
    }

    init {
        border = BorderFactory.createLineBorder(tone.border, 1, true)
        background = tone.bodyBg
        add(createHeader(title, icon, subtitle), BorderLayout.NORTH)
        bodyContainer?.let { add(it, BorderLayout.CENTER) }
        actionsContainer?.let { add(it, BorderLayout.SOUTH) }
        updateCollapsedState()
    }

    private fun createHeader(title: String, icon: Icon, subtitle: String?): JComponent {
        // Seed the stored subtitleLabel with the initial value (if any).
        subtitle?.takeIf { it.isNotBlank() }?.let { text ->
            subtitleLabel.text = elideMiddle(text, 110)
            subtitleLabel.toolTipText = text
            subtitleLabel.isVisible = true
        }
        return JBPanel<JBPanel<*>>(BorderLayout()).apply {
            background = tone.headerBg
            border = JBUI.Borders.empty(6, 8)
            add(JBPanel<JBPanel<*>>(BorderLayout()).apply {
                isOpaque = false
                add(
                    JBLabel(title, icon, SwingConstants.LEFT).apply {
                        foreground = tone.titleFg
                        font = JBUI.Fonts.label().asBold()
                    },
                    BorderLayout.WEST
                )
                // Always add subtitleLabel so it can be shown/hidden by updateSubtitle().
                add(subtitleLabel, BorderLayout.CENTER)
            }, BorderLayout.CENTER)
            if (collapsible) {
                add(createToggleButton().also { toggleButton = it }, BorderLayout.EAST)
            }
        }
    }

    /** Updates the subtitle text in place — no rebuild needed. */
    fun updateSubtitle(text: String) {
        if (text.isNotBlank()) {
            subtitleLabel.text = elideMiddle(text, 110)
            subtitleLabel.toolTipText = text
            subtitleLabel.isVisible = true
        } else {
            subtitleLabel.text = ""
            subtitleLabel.isVisible = false
        }
        revalidate()
        repaint()
    }

    private fun createToggleButton(): JButton {
        return JButton().apply {
            isOpaque = false
            preferredSize = java.awt.Dimension(JBUI.scale(24), JBUI.scale(24))
            putClientProperty("JButton.buttonType", "square")
            border = JBUI.Borders.empty()
            toolTipText = if (collapsed) "Show details" else "Hide details"
            icon = if (collapsed) AllIcons.General.ArrowDown else AllIcons.General.ArrowUp
            addActionListener {
                collapsed = !collapsed
                updateCollapsedState()
            }
        }
    }

    private fun updateCollapsedState() {
        bodyContainer?.isVisible = !collapsed
        actionsContainer?.isVisible = !collapsed
        updateToggleButton()
        revalidate()
        repaint()
    }

    private fun updateToggleButton() {
        val button = toggleButton ?: return
        button.icon = if (collapsed) AllIcons.General.ArrowDown else AllIcons.General.ArrowUp
        button.toolTipText = if (collapsed) "Show details" else "Hide details"
    }

    private fun wrapBody(body: JComponent, padded: Boolean): JComponent {
        return JBPanel<JBPanel<*>>(BorderLayout()).apply {
            background = tone.bodyBg
            border = if (padded) JBUI.Borders.empty(8) else JBUI.Borders.empty()
            add(body, BorderLayout.CENTER)
        }
    }

    private fun wrapActions(actions: JComponent): JComponent {
        return JBPanel<JBPanel<*>>(BorderLayout()).apply {
            background = tone.bodyBg
            border = BorderFactory.createCompoundBorder(
                JBUI.Borders.customLineTop(JBColor.border()),
                JBUI.Borders.empty(0, 8, 8, 8)
            )
            add(actions, BorderLayout.CENTER)
        }
    }

    private fun elideMiddle(value: String, maxLen: Int): String {
        if (value.length <= maxLen) return value
        val keep = (maxLen - 3) / 2
        return value.take(keep) + "..." + value.takeLast(keep)
    }

    companion object {
        fun actionRow(vararg components: Component): JComponent {
            return JBPanel<JBPanel<*>>(java.awt.FlowLayout(java.awt.FlowLayout.LEFT, JBUI.scale(4), 0)).apply {
                isOpaque = false
                components.forEach(::add)
            }
        }

        fun actionButton(text: String, icon: Icon? = null, onClick: () -> Unit): JButton {
            return JButton(text).apply {
                this.icon = icon
                putClientProperty("JButton.buttonType", "roundRect")
                addActionListener { onClick() }
            }
        }

        fun iconButton(icon: Icon, onClick: () -> Unit): JButton {
            return JButton(icon).apply {
                preferredSize = java.awt.Dimension(JBUI.scale(24), JBUI.scale(24))
                putClientProperty("JButton.buttonType", "roundRect")
                addActionListener { onClick() }
            }
        }
    }
}
