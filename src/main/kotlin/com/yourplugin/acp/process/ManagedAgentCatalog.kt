package com.yourplugin.acp.process

import kotlinx.serialization.Serializable

data class ManagedAgentDefinition(
    val agentId: String,
    val displayName: String,
    val description: String,
    val vendorName: String,
    val vendorUrl: String
)

@Serializable
data class ManagedAgentManifest(
    val schemaVersion: Int = 1,
    val runtimes: List<ManagedAgentArtifact> = emptyList()
)

@Serializable
data class ManagedAgentArtifact(
    val agentId: String,
    val version: String,
    val os: String,
    val arch: String,
    val archiveResource: String,
    val executablePath: String,
    val args: List<String> = emptyList(),
    val sha256: String
)

data class ManagedAgentPlatform(
    val os: String,
    val arch: String
) {
    companion object {
        fun current(): ManagedAgentPlatform {
            val rawOs = System.getProperty("os.name").lowercase()
            val rawArch = System.getProperty("os.arch").lowercase()
            val os = when {
                rawOs.contains("win") -> "windows"
                rawOs.contains("mac") || rawOs.contains("darwin") -> "macos"
                else -> error("Unsupported OS for managed ACP adapters: $rawOs")
            }
            val arch = when (rawArch) {
                "x86_64", "amd64" -> "x64"
                "aarch64", "arm64" -> "aarch64"
                else -> error("Unsupported CPU architecture for managed ACP adapters: $rawArch")
            }
            return ManagedAgentPlatform(os = os, arch = arch)
        }
    }
}

data class InstalledManagedAgent(
    val command: String,
    val args: List<String>,
    val version: String
)

object ManagedAgentCatalog {
    val supportedAgents: List<ManagedAgentDefinition> = listOf(
        ManagedAgentDefinition(
            agentId = "claude-acp",
            displayName = "Claude Code",
            description = "ACP wrapper for Anthropic's Claude Code agent.",
            vendorName = "Anthropic",
            vendorUrl = "https://www.anthropic.com/"
        ),
        ManagedAgentDefinition(
            agentId = "codex-acp",
            displayName = "Codex (OpenAI)",
            description = "ACP wrapper for OpenAI's Codex agent.",
            vendorName = "OpenAI",
            vendorUrl = "https://openai.com/"
        )
    )
}
