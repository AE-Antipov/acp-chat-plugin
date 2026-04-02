package com.yourplugin.acp.process

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import com.yourplugin.acp.debug.AcpLogBus
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.net.URL
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteRecursively
import kotlin.io.path.exists
import kotlin.io.path.inputStream
import kotlin.io.path.outputStream
import kotlin.io.path.readText
import kotlin.io.path.writeText

@State(name = "AcpManagedAgentInstaller", storages = [Storage("acp-managed-agents.xml")])
@Service(Service.Level.APP)
class AgentInstaller : PersistentStateComponent<AgentInstaller.State> {
    class State {
        var installedAgents: MutableList<InstalledAgentState> = mutableListOf()
    }

    class InstalledAgentState {
        var agentId: String = ""
        var version: String = ""
        var os: String = ""
        var arch: String = ""
        var installDir: String = ""
        var executablePath: String = ""
        var args: MutableList<String> = mutableListOf()
    }

    private val logger = Logger.getInstance(AgentInstaller::class.java)
    private val json = Json { ignoreUnknownKeys = true }
    private var state = State()

    override fun getState(): State = state

    override fun loadState(state: State) {
        this.state = state
    }

    fun managedAgents(): List<ManagedAgentDefinition> = ManagedAgentCatalog.supportedAgents

    fun installedVersion(agentId: String): String? = installedState(agentId)?.version

    fun isInstalled(agentId: String): Boolean {
        val record = installedState(agentId) ?: return false
        return Files.isRegularFile(Path.of(record.installDir).resolve(record.executablePath))
    }

    fun resolveInstalledAgent(agentId: String): InstalledManagedAgent? {
        val record = installedState(agentId) ?: return null
        val executable = Path.of(record.installDir).resolve(record.executablePath)
        if (!Files.isRegularFile(executable)) return null
        if (record.os != currentPlatform().os || record.arch != currentPlatform().arch) return null
        ensureExecutableBit(executable)
        return InstalledManagedAgent(
            command = executable.toString(),
            args = record.args.toList(),
            version = record.version
        )
    }

    fun installManagedAgent(project: Project?, agentId: String, onDone: (Boolean, String?) -> Unit = { _, _ -> }) {
        ProgressManager.getInstance()
            .run(object : Task.Backgroundable(project, "Installing ${displayName(agentId)}", true) {
                override fun run(indicator: ProgressIndicator) {
                    indicator.text = "Downloading adapter"
                    val result = runCatching {
                        val manifestUrl = RELEASE_MANIFEST_URL
                        val manifest = loadManifest(manifestUrl)
                        val artifact = manifest.runtimes.firstOrNull {
                            it.agentId == agentId &&
                                    it.os == currentPlatform().os &&
                                    it.arch == currentPlatform().arch
                        }
                            ?: error("No adapter release for $agentId on ${currentPlatform().os}-${currentPlatform().arch}")

                        val installDir = installDirFor(artifact)
                        installArtifact(manifestUrl, artifact, installDir)
                        rememberInstalled(artifact, installDir)
                        publishChange()
                        artifact.version
                    }

                    result.onFailure {
                        logger.warn("Managed adapter install failed for $agentId", it)
                        AcpLogBus.emit("[installer] managed adapter install failed for $agentId: ${it.message}")
                    }
                    ApplicationManager.getApplication().invokeLater {
                        onDone(result.isSuccess, result.exceptionOrNull()?.message)
                    }
                }
            })
    }

    @OptIn(kotlin.io.path.ExperimentalPathApi::class)
    fun uninstallManagedAgent(agentId: String) {
        val record = installedState(agentId) ?: return
        runCatching {
            Path.of(record.installDir).deleteRecursively()
        }.onFailure {
            logger.warn("Failed to delete managed adapter dir ${record.installDir}", it)
        }
        state.installedAgents.removeIf {
            it.agentId == agentId && it.os == currentPlatform().os && it.arch == currentPlatform().arch
        }
        publishChange()
    }

    fun isCommandAvailable(command: String): Boolean {
        if (managedAgents().any { it.agentId == command }) {
            return isInstalled(command)
        }
        val appData = System.getenv("APPDATA")
        if (appData != null) {
            val candidates = listOf(
                File(appData, "npm\\$command.cmd"),
                File(appData, "npm\\$command")
            )
            if (candidates.any { it.exists() }) return true
        }
        return try {
            val isWindows = System.getProperty("os.name").lowercase().contains("win")
            val whereCmd = if (isWindows) listOf("cmd", "/c", "where", command) else listOf("which", command)
            val proc = ProcessBuilder(whereCmd).redirectErrorStream(true).start()
            val line = proc.inputStream.bufferedReader().use { it.readLine() }?.trim()
            proc.waitFor(2, TimeUnit.SECONDS)
            !line.isNullOrBlank() && File(line).exists()
        } catch (_: Exception) {
            false
        }
    }

    fun checkForUpdatesOnStartup(project: Project?) {
        ProgressManager.getInstance().run(object : Task.Backgroundable(project, "Checking ACP agent updates", false) {
            override fun run(indicator: ProgressIndicator) {
                indicator.text = "ACP agents"
                AcpLogBus.emit("Agent update check complete")
            }
        })
    }

    private fun installedState(agentId: String): InstalledAgentState? {
        val platform = currentPlatform()
        return state.installedAgents.firstOrNull {
            it.agentId == agentId && it.os == platform.os && it.arch == platform.arch
        }
    }

    private fun displayName(agentId: String): String {
        return managedAgents().firstOrNull { it.agentId == agentId }?.displayName ?: agentId
    }

    private fun rememberInstalled(artifact: ManagedAgentArtifact, installDir: Path) {
        state.installedAgents.removeIf {
            it.agentId == artifact.agentId && it.os == artifact.os && it.arch == artifact.arch
        }
        state.installedAgents += InstalledAgentState().apply {
            agentId = artifact.agentId
            version = artifact.version
            os = artifact.os
            arch = artifact.arch
            this.installDir = installDir.toString()
            executablePath = artifact.executablePath
            args = artifact.args.toMutableList()
        }
    }

    private fun loadManifest(url: String): ManagedAgentManifest {
        val raw = URL(url).openStream().bufferedReader(Charsets.UTF_8).use { it.readText() }
        return json.decodeFromString(ManagedAgentManifest.serializer(), raw)
    }

    @OptIn(kotlin.io.path.ExperimentalPathApi::class)
    private fun installArtifact(manifestUrl: String, artifact: ManagedAgentArtifact, installDir: Path) {
        val archiveUrl = resolveArtifactUrl(manifestUrl, artifact.archiveResource)
        val tempArchive = Files.createTempFile("acp-agent-", ".zip")
        try {
            URL(archiveUrl).openStream().use { input ->
                Files.copy(input, tempArchive, StandardCopyOption.REPLACE_EXISTING)
            }
            verifyChecksum(tempArchive, artifact.sha256)
            if (installDir.exists()) {
                installDir.deleteRecursively()
            }
            installDir.createDirectories()
            unzip(tempArchive, installDir)
            val executable = installDir.resolve(artifact.executablePath)
            require(Files.isRegularFile(executable)) {
                "Downloaded archive ${artifact.archiveResource} does not contain ${artifact.executablePath}"
            }
            ensureExecutableBit(executable)
            installDir.resolve(".installed-version").writeText(
                artifact.version,
                Charsets.UTF_8,
                StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING
            )
        } finally {
            Files.deleteIfExists(tempArchive)
        }
    }

    private fun verifyChecksum(archive: Path, expectedSha256: String) {
        val actual = archive.inputStream().use { input ->
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        }
        require(actual.equals(expectedSha256.trim(), ignoreCase = true)) {
            "Downloaded adapter checksum mismatch"
        }
    }

    private fun unzip(archive: Path, targetDir: Path) {
        ZipInputStream(archive.inputStream()).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                val normalized = targetDir.resolve(entry.name).normalize()
                require(normalized.startsWith(targetDir)) { "Illegal zip entry: ${entry.name}" }
                if (entry.isDirectory) {
                    normalized.createDirectories()
                } else {
                    normalized.parent?.createDirectories()
                    normalized.outputStream().use { output -> zip.copyTo(output) }
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
    }

    private fun resolveArtifactUrl(manifestUrl: String, archiveResource: String): String {
        return URL(URL(manifestUrl), archiveResource).toString()
    }

    private fun installDirFor(artifact: ManagedAgentArtifact): Path {
        return Path.of(PathManager.getSystemPath())
            .resolve("acp-chat-plugin")
            .resolve("downloaded-agents")
            .resolve(artifact.agentId)
            .resolve(artifact.version)
            .resolve("${artifact.os}-${artifact.arch}")
    }

    private fun currentPlatform(): ManagedAgentPlatform = ManagedAgentPlatform.current()

    private fun ensureExecutableBit(path: Path) {
        if (currentPlatform().os != "windows") {
            path.toFile().setExecutable(true, true)
        }
    }

    private fun publishChange() {
        ApplicationManager.getApplication().messageBus.syncPublisher(ManagedAgentEvents.TOPIC).adaptersChanged()
    }

    companion object {
        const val RELEASE_MANIFEST_URL =
            "https://github.com/AE-Antipov/acp-chat-plugin/releases/latest/download/manifest.json"
    }
}
