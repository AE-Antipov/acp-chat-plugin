package com.yourplugin.acp.process

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.yourplugin.acp.debug.AcpLogBus
import com.yourplugin.acp.process.builtin.BuiltinAgentProvider
import com.yourplugin.acp.process.builtin.ClaudeCodeAgent
import com.yourplugin.acp.process.builtin.CodexAgent
import com.yourplugin.acp.process.builtin.GeminiCliAgent
import com.yourplugin.acp.process.builtin.OpenCodeAgent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.URL

@Service(Service.Level.APP)
@State(name = "AcpAgentRegistry", storages = [Storage("acp-agent-registry.xml")])
class AgentRegistry : PersistentStateComponent<AgentRegistry.State>, Disposable {
    @Serializable
    data class State(
        val customAgents: List<CustomAgentState> = emptyList(),
        val mcpServers: List<McpServerState> = emptyList()
    )

    @Serializable
    data class CustomAgentState(
        val name: String,
        val displayName: String,
        val command: String,
        val args: List<String> = emptyList(),
        val env: Map<String, String> = emptyMap(),
        val version: String? = null
    )

    @Serializable
    data class McpServerState(
        val name: String,
        val command: String,
        val args: List<String> = emptyList(),
        val env: Map<String, String> = emptyMap()
    )

    @Serializable
    private data class RegistryPayload(
        val agents: List<RegistryAgent> = emptyList()
    )

    @Serializable
    private data class RegistryAgent(
        val name: String,
        @SerialName("display_name") val displayName: String? = null,
        val command: String? = null,
        val args: List<String> = emptyList(),
        val env: Map<String, String> = emptyMap(),
        val version: String? = null
    )

    private val json = Json { ignoreUnknownKeys = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val agentInstaller: AgentInstaller
        get() = ApplicationManager.getApplication().getService(AgentInstaller::class.java)
    private var state: State = State()
    private val registryAgents = MutableStateFlow<List<AgentDescriptor>>(emptyList())

    init {
        refreshRegistryInBackground()
    }

    override fun getState(): State = state

    override fun loadState(state: State) {
        this.state = state
    }

    fun registryFlow(): StateFlow<List<AgentDescriptor>> = registryAgents.asStateFlow()

    fun listAgents(): List<AgentDescriptor> {
        val merged = linkedMapOf<String, AgentDescriptor>()
        BUILTIN_PROVIDERS.forEach { provider ->
            if (provider.requiresBundledRuntime && !agentInstaller.isInstalled(provider.agentName)) {
                AcpLogBus.emit("Managed adapter missing for built-in agent ${provider.agentName}; hiding agent")
                return@forEach
            }
            val d = provider.descriptor()
            merged[d.name] = d
        }
        registryAgents.value.forEach { merged[it.name] = it }
        state.customAgents.forEach { custom ->
            merged[custom.name] = AgentDescriptor(
                name = custom.name,
                displayName = custom.displayName,
                command = custom.command,
                args = custom.args,
                env = custom.env,
                type = AgentType.CUSTOM,
                version = custom.version
            )
        }
        return merged.values.toList()
    }

    fun getAgent(name: String): AgentDescriptor? = listAgents().firstOrNull { it.name == name }

    fun listMcpServers(): List<McpServerState> = state.mcpServers

    fun refreshRegistryInBackground() {
        scope.launch {
            runCatching {
                val raw = URL(REGISTRY_URL).readText()
                val payload = json.decodeFromString<RegistryPayload>(raw)
                payload.agents.mapNotNull { item ->
                    val command = item.command ?: return@mapNotNull null
                    AgentDescriptor(
                        name = item.name,
                        displayName = item.displayName ?: item.name,
                        command = command,
                        args = item.args,
                        env = item.env,
                        type = AgentType.REGISTRY,
                        version = item.version
                    )
                }
            }.onSuccess {
                registryAgents.value = it
            }.onFailure {
                AcpLogBus.emit("Registry fetch failed: ${it.message}")
            }
        }
    }

    override fun dispose() {
        scope.cancel()
    }

    companion object {
        private const val REGISTRY_URL = "https://cdn.agentclientprotocol.com/registry/v1/latest/registry.json"

        /**
         * Ordered list of all built-in agent providers.
         *
         * To add a new built-in agent:
         *  1. Create a file in `process/builtin/` implementing [BuiltinAgentProvider].
         *  2. Add one entry here.
         *
         * No other files need to change.
         */
        val BUILTIN_PROVIDERS: List<BuiltinAgentProvider> = listOf(
            OpenCodeAgent,
            ClaudeCodeAgent,
            CodexAgent,
            GeminiCliAgent
        )
    }
}
