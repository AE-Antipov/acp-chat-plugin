package com.yourplugin.acp.bridge

import com.intellij.openapi.extensions.ExtensionPointName
import com.intellij.openapi.project.Project

interface GitBranchProvider {
    fun currentBranch(project: Project): String?

    companion object {
        val EP_NAME: ExtensionPointName<GitBranchProvider> =
            ExtensionPointName.create("com.acpchat.acp-chat-plugin.gitBranchProvider")
    }
}
