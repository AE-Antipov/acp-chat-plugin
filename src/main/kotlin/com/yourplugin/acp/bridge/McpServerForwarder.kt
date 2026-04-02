package com.yourplugin.acp.bridge

import com.agentclientprotocol.model.EnvVariable
import com.agentclientprotocol.model.McpServer
import com.yourplugin.acp.process.AgentRegistry

class McpServerForwarder(private val agentRegistry: AgentRegistry) {
    fun forward(): List<McpServer> {
        return agentRegistry.listMcpServers().map {
            McpServer.Stdio(
                name = it.name,
                command = it.command,
                args = it.args,
                env = it.env.map { (k, v) -> EnvVariable(k, v) }
            )
        }
    }
}
