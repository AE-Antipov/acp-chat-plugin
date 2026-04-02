package com.yourplugin.acp.session

import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import org.jetbrains.plugins.terminal.TerminalToolWindowManager

/**
 * Terminal launcher that uses the JetBrains Terminal plugin API directly (no reflection).
 *
 * Registered as an optional extension in `terminal-features.xml`, which is only loaded
 * when the Terminal plugin (`org.jetbrains.plugins.terminal`) is present.
 */
class IdeTerminalLauncher : TerminalLauncher {
    private val logger = Logger.getInstance(IdeTerminalLauncher::class.java)

    override fun openAndRun(
        project: Project,
        tabName: String,
        workingDirectory: String,
        command: String,
        onOpened: (() -> Unit)?,
    ): Boolean {
        return runCatching {
            val manager = TerminalToolWindowManager.getInstance(project) ?: return false
            val widget = manager.createLocalShellWidget(workingDirectory, tabName) ?: return false
            widget.executeCommand(command)
            onOpened?.invoke()
            true
        }.getOrElse {
            logger.warn("Failed to open terminal tab '$tabName'", it)
            false
        }
    }
}
