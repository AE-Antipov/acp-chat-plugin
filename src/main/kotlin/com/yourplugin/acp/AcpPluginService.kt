package com.yourplugin.acp

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.yourplugin.acp.process.AgentInstaller
import com.yourplugin.acp.process.AgentProcessManager
import com.yourplugin.acp.process.AgentRegistry

@Service(Service.Level.APP)
class AcpPluginService : Disposable {
    val processManager = AgentProcessManager()
    val agentRegistry: AgentRegistry
        get() = ApplicationManager.getApplication().getService(AgentRegistry::class.java)
    val agentInstaller: AgentInstaller
        get() = ApplicationManager.getApplication().getService(AgentInstaller::class.java)

    override fun dispose() {
        processManager.dispose()
    }
}
