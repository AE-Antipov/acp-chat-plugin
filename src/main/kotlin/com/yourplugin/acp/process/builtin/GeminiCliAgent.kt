package com.yourplugin.acp.process.builtin

import com.yourplugin.acp.process.AgentDescriptor
import com.yourplugin.acp.process.AgentType

object GeminiCliAgent : BuiltinAgentProvider {
    override val agentName = "gemini-cli"

    override fun descriptor() = AgentDescriptor(
        name = agentName,
        displayName = "Gemini CLI",
        command = "gemini",
        args = listOf("--experimental-acp"),
        type = AgentType.BUILTIN
    )
}
