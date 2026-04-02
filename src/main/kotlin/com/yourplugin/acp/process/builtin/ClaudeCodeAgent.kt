package com.yourplugin.acp.process.builtin

import com.yourplugin.acp.process.AgentDescriptor
import com.yourplugin.acp.process.AgentType
import com.yourplugin.acp.process.BundledRuntimeRef

object ClaudeCodeAgent : BuiltinAgentProvider {
    override val agentName = "claude-acp"
    override val requiresBundledRuntime = true

    override fun descriptor() = AgentDescriptor(
        name = agentName,
        displayName = "Claude Code",
        command = agentName,
        type = AgentType.BUILTIN,
        authMethods = listOf("terminal-login"),
        bundledRuntime = BundledRuntimeRef(agentId = agentName)
    )
}
