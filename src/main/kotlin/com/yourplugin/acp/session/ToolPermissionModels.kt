package com.yourplugin.acp.session

import kotlinx.serialization.Serializable
import java.time.Instant

@Serializable
data class PermissionOption(
    val optionId: String,
    val name: String,
    val kind: PermissionKind
)

@Serializable
enum class PermissionKind {
    ALLOW_ONCE,
    ALLOW_ALWAYS,
    REJECT_ONCE,
    REJECT_ALWAYS;

    val isAllow: Boolean
        get() = this == ALLOW_ONCE || this == ALLOW_ALWAYS
}

data class PendingPermission(
    val requestId: Long,
    val sessionId: String,
    val toolCallId: String,
    val title: String,
    val kind: String,
    val description: String?,
    val rawInput: Map<String, Any?>?,
    val options: List<PermissionOption>,
    val timestamp: Instant = Instant.now()
)

@Serializable
data class ToolPermissionRules(
    val default: PermissionDefault = PermissionDefault.CONFIRM,
    val tools: Map<String, ToolRules> = emptyMap()
)

@Serializable
enum class PermissionDefault { ALLOW, CONFIRM }

@Serializable
data class ToolRules(
    val default: PermissionDefault = PermissionDefault.CONFIRM,
    val alwaysAllow: List<PatternRule> = emptyList(),
    val alwaysDeny: List<PatternRule> = emptyList()
)

@Serializable
data class PatternRule(val pattern: String)
