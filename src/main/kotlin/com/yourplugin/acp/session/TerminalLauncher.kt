package com.yourplugin.acp.session

import com.intellij.openapi.extensions.ExtensionPointName
import com.intellij.openapi.project.Project

/**
 * Abstraction for opening an IDE terminal tab and running a command.
 *
 * The default implementation ([IdeTerminalLauncher]) uses the JetBrains Terminal plugin API
 * and is registered as an optional extension in `terminal-features.xml`.
 * When the Terminal plugin is absent, no extension is registered and auth falls back
 * to [AuthResult.WaitingForManualAuth].
 */
interface TerminalLauncher {
    fun openAndRun(
        project: Project,
        tabName: String,
        workingDirectory: String,
        command: String,
        onOpened: (() -> Unit)? = null,
    ): Boolean

    companion object {
        val EP_NAME: ExtensionPointName<TerminalLauncher> =
            ExtensionPointName.create("com.acpchat.acp-chat-plugin.terminalLauncher")

        /** Returns the first registered launcher, or null when the Terminal plugin is absent. */
        fun find(): TerminalLauncher? = EP_NAME.extensionList.firstOrNull()
    }
}
