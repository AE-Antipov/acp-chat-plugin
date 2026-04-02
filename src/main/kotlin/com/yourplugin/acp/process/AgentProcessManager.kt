package com.yourplugin.acp.process

import com.agentclientprotocol.client.Client
import com.agentclientprotocol.client.ClientInfo
import com.agentclientprotocol.model.AuthCapabilities
import com.agentclientprotocol.model.ClientCapabilities
import com.agentclientprotocol.model.FileSystemCapability
import com.agentclientprotocol.model.Implementation
import com.agentclientprotocol.protocol.Protocol
import com.agentclientprotocol.transport.StdioTransport
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.Logger
import com.yourplugin.acp.debug.AcpLogBus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.io.asSink
import kotlinx.io.asSource
import kotlinx.io.buffered
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class AgentConnection(
    val descriptor: AgentDescriptor,
    val process: Process,
    val protocol: Protocol,
    val client: Client,
    val scope: CoroutineScope,
    val authMethods: List<com.agentclientprotocol.model.AuthMethod>
)

class AgentProcessManager : Disposable {
    private val logger = Logger.getInstance(AgentProcessManager::class.java)
    private val connections = ConcurrentHashMap<String, AgentConnection>()

    fun activeConnections(): Map<String, AgentConnection> = connections.toMap()

    suspend fun startAgent(descriptor: AgentDescriptor, workingDirectory: String): AgentConnection {
        connections[descriptor.name]?.let { return it }

        val managedRuntime = descriptor.bundledRuntime?.let {
            ApplicationManager.getApplication()
                .getService(AgentInstaller::class.java)
                .resolveInstalledAgent(it.agentId)
                ?: error("Adapter ${it.agentId} is not installed. Open ACP Chat Agents settings to install it.")
        }
        val resolvedCommand = managedRuntime?.command ?: resolveCommand(descriptor.command)
        val command = buildCommand(resolvedCommand, (managedRuntime?.args ?: emptyList()) + descriptor.args)
        AcpLogBus.emit("[process] launching ${descriptor.name} with: ${command.joinToString(" ")}")

        val processBuilder = ProcessBuilder(command)
            .directory(File(workingDirectory))
            .apply { environment().putAll(descriptor.env) }
            .redirectErrorStream(false)

        if (isWindows()) {
            augmentWindowsPath(processBuilder)
        }

        val process = processBuilder.start()

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val transport = StdioTransport(
                parentScope = scope,
                ioDispatcher = Dispatchers.IO,
                input = EnvVarAuthPatchingInputStream(process.inputStream).asSource().buffered(),
                output = process.outputStream.asSink().buffered(),
                name = "acp-${descriptor.name}"
            )
            val protocol = Protocol(scope, transport)
            val client = Client(protocol)

            protocol.start()
            val info = client.initialize(
                ClientInfo(
                    protocolVersion = 1,
                    capabilities = ClientCapabilities(
                        fs = FileSystemCapability(readTextFile = true, writeTextFile = true),
                        terminal = true,
                        auth = AuthCapabilities(
                            buildJsonObject {
                                put("terminal", JsonPrimitive(true))
                            }
                        ),
                        _meta = buildJsonObject {
                            put("terminal-auth", JsonPrimitive(true))
                        }
                    ),
                    implementation = Implementation(
                        name = "acp-chat-plugin",
                        version = "0.1.0",
                        title = "ACP Chat"
                    )
                )
            )
            if (info.protocolVersion < 1) {
                error("Unsupported protocol version ${info.protocolVersion} for ${descriptor.displayName}")
            }

            val connection = AgentConnection(descriptor, process, protocol, client, scope, info.authMethods)
            connections[descriptor.name] = connection
            monitorStderr(connection)
            monitorExit(connection)
            return connection
        } catch (e: Exception) {
            scope.cancel()
            process.destroyForcibly()
            throw e
        }
    }

    fun restartAgent(descriptor: AgentDescriptor, workingDirectory: String, scope: CoroutineScope) {
        scope.launch {
            stopAgent(descriptor.name)
            startAgent(descriptor, workingDirectory)
        }
    }

    fun stopAgent(agentName: String) {
        val connection = connections.remove(agentName) ?: return
        runCatching { connection.protocol.close() }
        runCatching { connection.scope.cancel() }
        if (connection.process.isAlive) {
            connection.process.destroy()
            if (!connection.process.waitFor(3, TimeUnit.SECONDS)) {
                connection.process.destroyForcibly()
            }
        }
    }

    private fun monitorStderr(connection: AgentConnection) {
        connection.scope.launch {
            connection.process.errorStream.bufferedReader().useLines { lines ->
                lines.forEach { line ->
                    logger.warn("[${connection.descriptor.name}] $line")
                    AcpLogBus.emit("[stderr:${connection.descriptor.name}] $line")
                }
            }
        }
    }

    private fun monitorExit(connection: AgentConnection) {
        connection.scope.launch {
            val exitCode = connection.process.waitFor()
            AcpLogBus.emit("Agent ${connection.descriptor.displayName} exited with code $exitCode")
            connections.remove(connection.descriptor.name)
        }
    }

    private fun buildCommand(resolvedCommand: String, args: List<String>): List<String> = buildList {
        if (isWindows() && resolvedCommand.endsWith(".cmd", ignoreCase = true)) {
            add("cmd")
            add("/c")
        }
        add(resolvedCommand)
        addAll(args)
    }

    private fun resolveCommand(command: String): String {
        val literal = File(command)
        if (literal.isAbsolute && literal.exists()) return literal.absolutePath

        if (isWindows()) {
            val fromKnown = resolveFromWindowsKnownDirs(command)
            if (fromKnown != null) return fromKnown
        }

        val fromWhere = resolveFromWhere(command)
        if (fromWhere != null) return fromWhere
        return command
    }

    private fun resolveFromWindowsKnownDirs(command: String): String? {
        val appData = System.getenv("APPDATA") ?: return null
        val candidates = listOf(
            File(appData, "npm\\$command.cmd"),
            File(appData, "npm\\$command")
        )
        return candidates.firstOrNull { it.exists() }?.absolutePath
    }

    private fun resolveFromWhere(command: String): String? {
        return try {
            val whereCmd = if (isWindows()) listOf("cmd", "/c", "where", command) else listOf("which", command)
            val proc = ProcessBuilder(whereCmd).redirectErrorStream(true).start()
            val firstLine = proc.inputStream.bufferedReader().use { it.readLine() }?.trim()
            proc.waitFor(2, TimeUnit.SECONDS)
            if (!firstLine.isNullOrBlank() && File(firstLine).exists()) firstLine else null
        } catch (_: IOException) {
            null
        }
    }

    private fun augmentWindowsPath(processBuilder: ProcessBuilder) {
        val appData = System.getenv("APPDATA") ?: return
        val npmDir = File(appData, "npm")
        if (!npmDir.isDirectory) return
        val env = processBuilder.environment()
        val current = env["Path"] ?: env["PATH"] ?: ""
        if (!current.contains(npmDir.absolutePath, ignoreCase = true)) {
            env["Path"] = "${npmDir.absolutePath};$current"
        }
    }

    private fun isWindows(): Boolean {
        return System.getProperty("os.name").lowercase().contains("win")
    }

    override fun dispose() {
        connections.keys.toList().forEach(::stopAgent)
    }
}
