package com.yourplugin.acp.ui

import com.intellij.ide.BrowserUtil
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.service
import com.intellij.openapi.options.SearchableConfigurable
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.util.IconLoader
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPanel
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBUI
import com.yourplugin.acp.process.AgentInstaller
import com.yourplugin.acp.process.ManagedAgentCatalog
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Font
import javax.swing.BorderFactory
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.Icon
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.SwingConstants

class AcpAgentsConfigurable : SearchableConfigurable {
    private var root: JPanel? = null
    private val cards = linkedMapOf<String, AgentCard>()

    override fun getDisplayName(): String = "Agents"

    override fun getId(): String = ID

    override fun createComponent(): JComponent {
        val cardsPanel = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            isOpaque = false
            border = JBUI.Borders.empty(0, 0, 8, 0)
        }

        ManagedAgentCatalog.supportedAgents.forEach { agent ->
            val card = AgentCard(agent.agentId)
            cards[agent.agentId] = card
            cardsPanel.add(buildCard(agent, card))
            cardsPanel.add(Box.createVerticalStrut(JBUI.scale(8)))
        }

        root = JBPanel<JBPanel<*>>(BorderLayout()).apply {
            border = JBUI.Borders.empty(12)
            add(buildHeader(), BorderLayout.NORTH)
            add(JBScrollPane(cardsPanel).apply {
                border = BorderFactory.createEmptyBorder()
                horizontalScrollBarPolicy = JBScrollPane.HORIZONTAL_SCROLLBAR_NEVER
                preferredSize = Dimension(JBUI.scale(760), JBUI.scale(520))
            }, BorderLayout.CENTER)
        }

        refreshCards()
        return root!!
    }

    override fun isModified(): Boolean = false

    override fun apply() {}

    override fun reset() {
        refreshCards()
    }

    override fun disposeUIResources() {
        cards.clear()
        root = null
    }

    private fun buildHeader(): JComponent {
        return JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            isOpaque = false
            border = JBUI.Borders.emptyBottom(12)

            add(JBLabel("Managed Adapters").apply {
                font = font.deriveFont(Font.BOLD, font.size2D + 1f)
                alignmentX = JComponent.LEFT_ALIGNMENT
            })
            add(Box.createVerticalStrut(JBUI.scale(6)))
            add(JBLabel("Download Claude Code and Codex adapters from your GitHub Releases manifest.").apply {
                toolTipText = AgentInstaller.RELEASE_MANIFEST_URL
                foreground = JBColor.GRAY
                alignmentX = JComponent.LEFT_ALIGNMENT
            })
            add(Box.createVerticalStrut(JBUI.scale(10)))
            add(JPanel(BorderLayout(JBUI.scale(8), 0)).apply {
                isOpaque = false
                alignmentX = JComponent.LEFT_ALIGNMENT
                add(JBLabel("Release Source").apply {
                    foreground = JBColor.GRAY
                    horizontalAlignment = SwingConstants.LEFT
                }, BorderLayout.WEST)
                add(JBLabel(AgentInstaller.RELEASE_MANIFEST_URL).apply {
                    foreground = JBColor(0x4A9EE0, 0x589DF6)
                }, BorderLayout.CENTER)
            })
        }
    }

    private fun buildCard(agent: com.yourplugin.acp.process.ManagedAgentDefinition, card: AgentCard): JComponent {
        val icon = iconFor(agent.agentId)
        return JBPanel<JBPanel<*>>(BorderLayout(JBUI.scale(12), 0)).apply {
            border = JBUI.Borders.compound(
                JBUI.Borders.customLine(JBColor.border()),
                JBUI.Borders.empty(14)
            )
            background = JBColor.PanelBackground
            add(JBLabel(icon).apply {
                verticalAlignment = SwingConstants.TOP
                border = JBUI.Borders.emptyTop(2)
            }, BorderLayout.WEST)
            add(JPanel().apply {
                layout = BoxLayout(this, BoxLayout.Y_AXIS)
                isOpaque = false
                add(JBLabel(agent.displayName).apply {
                    font = font.deriveFont(Font.BOLD, font.size2D)
                    alignmentX = JComponent.LEFT_ALIGNMENT
                })
                add(Box.createVerticalStrut(JBUI.scale(4)))
                add(card.versionLabel.apply {
                    foreground = JBColor.GRAY
                    alignmentX = JComponent.LEFT_ALIGNMENT
                })
                add(Box.createVerticalStrut(JBUI.scale(4)))
                add(JBLabel(agent.description).apply {
                    foreground = JBColor.GRAY
                    alignmentX = JComponent.LEFT_ALIGNMENT
                })
                add(Box.createVerticalStrut(JBUI.scale(4)))
                add(JButton(agent.vendorName).apply {
                    alignmentX = JComponent.LEFT_ALIGNMENT
                    isOpaque = false
                    border = JBUI.Borders.empty()
                    foreground = JBColor(0x4A9EE0, 0x589DF6)
                    horizontalAlignment = SwingConstants.LEFT
                    addActionListener { BrowserUtil.browse(agent.vendorUrl) }
                })
            }, BorderLayout.CENTER)
            add(JPanel(FlowLayout(FlowLayout.RIGHT, 0, 0)).apply {
                isOpaque = false
                add(card.installButton.apply {
                    addActionListener {
                        installer().installManagedAgent(null, agent.agentId) { ok, error ->
                            if (!ok && error != null) {
                                Messages.showErrorDialog(root, error, "Adapter Install Failed")
                            }
                            refreshCards()
                        }
                    }
                })
                add(Box.createHorizontalStrut(JBUI.scale(8)))
                add(card.uninstallButton.apply {
                    addActionListener {
                        installer().uninstallManagedAgent(agent.agentId)
                        refreshCards()
                    }
                })
            }, BorderLayout.EAST)
        }
    }

    private fun refreshCards() {
        val installer = installer()
        cards.forEach { (agentId, card) ->
            val version = installer.installedVersion(agentId)
            val installed = installer.isInstalled(agentId)
            card.versionLabel.text = if (installed && version != null) {
                "Installed version $version"
            } else {
                "Not installed for this OS"
            }
            card.installButton.text = if (installed) "Reinstall" else "Install"
            card.uninstallButton.isVisible = installed
        }
        root?.revalidate()
        root?.repaint()
    }

    private fun installer(): AgentInstaller = ApplicationManager.getApplication().service()

    private fun iconFor(agentId: String): Icon {
        return when (agentId) {
            "claude-acp" -> IconLoader.getIcon("/icons/claudecode-icon-agent.svg", javaClass)
            else -> com.intellij.icons.AllIcons.Nodes.Plugin
        }
    }

    private class AgentCard(agentId: String) {
        val versionLabel = JBLabel("Not installed")
        val installButton = JButton("Install")
        val uninstallButton = JButton("Uninstall").apply {
            isVisible = false
        }
    }

    companion object {
        const val ID = "acpChat.agents"
    }
}
