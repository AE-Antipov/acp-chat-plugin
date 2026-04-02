package com.yourplugin.acp.session

import com.agentclientprotocol.annotations.UnstableApi
import com.agentclientprotocol.client.Client
import com.agentclientprotocol.model.AuthMethod
import com.agentclientprotocol.model.AuthMethodId
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.yourplugin.acp.debug.AcpLogBus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

@OptIn(UnstableApi::class)
class AuthHandler(private val project: Project) {
    private val logger = Logger.getInstance(AuthHandler::class.java)

    sealed class AuthResult {
        data object Success : AuthResult()
        data class Failed(val message: String) : AuthResult()
        data class WaitingForManualAuth(val instructions: String, val methodId: String) : AuthResult()
    }

    suspend fun handleAuthRequired(client: Client, methods: List<AuthMethod>): AuthResult {
        val terminalMethod = methods.filterIsInstance<AuthMethod.TerminalAuth>().firstOrNull()
        if (terminalMethod != null) {
            return handleTerminalAuth(client, terminalMethod)
        }

        val envMethod = methods.filterIsInstance<AuthMethod.EnvVarAuth>().firstOrNull()
        if (envMethod != null) {
            val instructions = buildString {
                append(envMethod.description ?: "Set the required environment variables and retry.")
                envMethod.link?.let {
                    append("\n")
                    append(it)
                }
            }
            return AuthResult.WaitingForManualAuth(instructions, envMethod.id.value)
        }

        val agentMethod = methods.filterIsInstance<AuthMethod.AgentAuth>().firstOrNull()
        if (agentMethod != null) {
            return runCatching {
                client.authenticate(agentMethod.id)
                AcpLogBus.emit("[auth] authenticated with agent method ${agentMethod.id.value}")
                AuthResult.Success
            }.getOrElse {
                logger.warn("Agent authentication failed", it)
                AuthResult.Failed(it.message ?: "Authentication failed")
            }
        }

        return AuthResult.Failed("No supported authentication method available")
    }

    suspend fun authenticateManual(client: Client, methodId: String): AuthResult {
        return runCatching {
            client.authenticate(AuthMethodId(methodId))
            AuthResult.Success
        }.getOrElse {
            logger.warn("Manual authenticate() failed", it)
            AuthResult.Failed(it.message ?: "Authentication verification failed")
        }
    }

    private suspend fun handleTerminalAuth(client: Client, method: AuthMethod.TerminalAuth): AuthResult {
        val authCommand = extractTerminalCommand(method)
        val instructions = method.description ?: "Run `claude /login` in your terminal to authenticate."
        if (authCommand == null) {
            return AuthResult.WaitingForManualAuth(instructions, method.id.value)
        }

        val opened = withContext(Dispatchers.Swing) {
            TerminalLauncher.find()?.openAndRun(
                project = project,
                tabName = terminalLabel(method),
                workingDirectory = project.basePath ?: System.getProperty("user.home"),
                command = authCommand,
                onOpened = { AcpLogBus.emit("[auth] opened terminal auth command: $authCommand") }
            ) ?: false
        }
        if (!opened) {
            return AuthResult.WaitingForManualAuth(instructions, method.id.value)
        }

        return runCatching {
            client.authenticate(method.id)
            AcpLogBus.emit("[auth] authenticate() acknowledged for ${method.id.value}")
            AuthResult.Success
        }.getOrElse {
            logger.warn("authenticate() after terminal launch failed", it)
            AuthResult.Failed(it.message ?: "Authentication verification failed")
        }
    }

    private fun terminalLabel(method: AuthMethod.TerminalAuth): String {
        val meta = method._meta as? JsonObject
        val terminalMeta = meta?.get("terminal-auth")?.jsonObject
        return terminalMeta?.get("label")?.jsonPrimitive?.contentOrNull ?: method.name
    }

    private fun extractTerminalCommand(method: AuthMethod.TerminalAuth): String? {
        val meta = method._meta as? JsonObject
        val terminalMeta = meta?.get("terminal-auth")?.jsonObject
        val metaCommand = terminalMeta?.get("command")?.jsonPrimitive?.contentOrNull
        val metaArgs = terminalMeta?.get("args")?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
        if (metaCommand != null) {
            return shellJoin(listOf(metaCommand) + metaArgs)
        }

        val methodArgs = method.args
        if (!methodArgs.isNullOrEmpty()) {
            return shellJoin(methodArgs)
        }
        return null
    }

    private fun shellJoin(parts: List<String>): String {
        return parts.joinToString(" ") { part ->
            if (part.any { it.isWhitespace() || it == '"' }) {
                "\"" + part.replace("\"", "\\\"") + "\""
            } else {
                part
            }
        }
    }
}
