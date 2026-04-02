package com.yourplugin.acp.process.builtin

import com.yourplugin.acp.process.AgentDescriptor
import com.yourplugin.acp.process.AgentType

object OpenCodeAgent : BuiltinAgentProvider {
    override val agentName = "opencode"

    override fun descriptor() = AgentDescriptor(
        name = agentName,
        displayName = "OpenCode",
        command = "opencode",
        args = listOf("acp"),
        type = AgentType.BUILTIN
    )
}
