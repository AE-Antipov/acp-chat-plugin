package com.yourplugin.acp.process

enum class AgentType {
    REGISTRY,
    CUSTOM,
    BUILTIN
}

data class AgentDescriptor(
    val name: String,
    val displayName: String,
    val command: String,
    val args: List<String> = emptyList(),
    val env: Map<String, String> = emptyMap(),
    val type: AgentType = AgentType.CUSTOM,
    val version: String? = null,
    val authMethods: List<String> = emptyList(),
    val bundledRuntime: BundledRuntimeRef? = null
)

data class BundledRuntimeRef(
    val agentId: String
)
