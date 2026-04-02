package com.yourplugin.acp.bridge

import com.intellij.openapi.extensions.ExtensionPointName
import com.intellij.openapi.project.Project

interface MentionTargetResolver {
    fun resolve(project: Project, name: String): MentionUri?

    companion object {
        val EP_NAME: ExtensionPointName<MentionTargetResolver> =
            ExtensionPointName.create("com.acpchat.acp-chat-plugin.mentionTargetResolver")
    }
}
