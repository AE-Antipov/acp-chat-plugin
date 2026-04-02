package com.yourplugin.acp.process.builtin

import com.yourplugin.acp.process.AgentDescriptor

/**
 * Implemented by each built-in agent to describe itself.
 *
 * ## Adding a new built-in agent
 *
 * 1. Create a new `object` in this package that implements [BuiltinAgentProvider].
 * 2. Add one entry to [com.yourplugin.acp.process.AgentRegistry.BUILTIN_PROVIDERS].
 *
 * No other files need to change.
 *
 * ### Minimal example
 * ```kotlin
 * object MyNewAgent : BuiltinAgentProvider {
 *     override val agentName = "my-agent"
 *     override fun descriptor() = AgentDescriptor(
 *         name = agentName,
 *         displayName = "My Agent",
 *         command = "my-agent",
 *         args = listOf("--acp"),
 *         type = AgentType.BUILTIN
 *     )
 * }
 * ```
 */
interface BuiltinAgentProvider {
    /**
     * Stable machine-readable identifier for this agent.
     * Must match the [AgentDescriptor.name] returned by [descriptor].
     * Used for equality checks without constructing a full descriptor.
     */
    val agentName: String

    /**
     * True when this provider is only available through plugin-bundled runtime artifacts.
     */
    val requiresBundledRuntime: Boolean
        get() = false

    /** Returns a fully configured [AgentDescriptor] for this agent. */
    fun descriptor(): AgentDescriptor
}
