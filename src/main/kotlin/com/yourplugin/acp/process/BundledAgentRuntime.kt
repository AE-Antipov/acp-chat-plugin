package com.yourplugin.acp.process

import com.intellij.openapi.application.PathManager
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteRecursively
import kotlin.io.path.exists
import kotlin.io.path.inputStream
import kotlin.io.path.outputStream
import kotlin.io.path.readText
import kotlin.io.path.writeText

@Serializable
data class BundledAgentManifest(
    val schemaVersion: Int = 1,
    val runtimes: List<BundledAgentRuntimeArtifact> = emptyList()
)

@Serializable
data class BundledAgentRuntimeArtifact(
    val agentId: String,
    val version: String,
    val os: String,
    val arch: String,
    val archiveResource: String,
    val executablePath: String,
    val args: List<String> = emptyList(),
    val sha256: String? = null
)

data class BundledPlatform(
    val os: String,
    val arch: String
) {
    companion object {
        fun current(): BundledPlatform {
            val rawOs = System.getProperty("os.name").lowercase()
            val rawArch = System.getProperty("os.arch").lowercase()
            val os = when {
                rawOs.contains("win") -> "windows"
                rawOs.contains("mac") || rawOs.contains("darwin") -> "macos"
                else -> error("Unsupported OS for bundled ACP agents: $rawOs")
            }
            val arch = when (rawArch) {
                "x86_64", "amd64" -> "x64"
                "aarch64", "arm64" -> "aarch64"
                else -> error("Unsupported CPU architecture for bundled ACP agents: $rawArch")
            }
            return BundledPlatform(os = os, arch = arch)
        }
    }
}

data class ResolvedBundledRuntime(
    val command: String,
    val args: List<String>,
    val version: String
)

class BundledAgentRuntimeManager(
    private val manifestLoader: () -> BundledAgentManifest = { loadManifestFromResources(DEFAULT_MANIFEST_RESOURCE) },
    private val resourceOpener: (String) -> InputStream? = {
        BundledAgentRuntimeManager::class.java.classLoader.getResourceAsStream(
            it
        )
    },
    private val systemDirProvider: () -> Path = { Path.of(PathManager.getSystemPath()) },
    private val platform: BundledPlatform = BundledPlatform.current()
) {
    private val manifest: BundledAgentManifest by lazy(manifestLoader)

    fun hasRuntime(agentId: String): Boolean {
        return manifest.runtimes.any {
            it.agentId == agentId && it.os == platform.os && it.arch == platform.arch
        }
    }

    fun resolve(agentId: String): ResolvedBundledRuntime {
        val artifact = manifest.runtimes.firstOrNull {
            it.agentId == agentId && it.os == platform.os && it.arch == platform.arch
        } ?: error("No bundled runtime for $agentId on ${platform.os}-${platform.arch}")

        val installDir = systemDirProvider()
            .resolve("acp-chat-plugin")
            .resolve("bundled-agents")
            .resolve(artifact.agentId)
            .resolve(artifact.version)
            .resolve("${artifact.os}-${artifact.arch}")

        val executable = ensureExtracted(artifact, installDir)
        return ResolvedBundledRuntime(
            command = executable.toString(),
            args = artifact.args,
            version = artifact.version
        )
    }

    @OptIn(kotlin.io.path.ExperimentalPathApi::class)
    private fun ensureExtracted(artifact: BundledAgentRuntimeArtifact, installDir: Path): Path {
        val executable = installDir.resolve(artifact.executablePath)
        val marker = installDir.resolve(".bundle-version")
        val expectedMarker = buildString {
            append(artifact.version)
            append('\n')
            append(artifact.sha256 ?: "")
        }

        if (Files.isRegularFile(executable) && Files.isRegularFile(marker) && marker.readText() == expectedMarker) {
            ensureExecutableBit(executable)
            return executable
        }

        if (installDir.exists()) {
            installDir.deleteRecursively()
        }
        installDir.createDirectories()

        val tempArchive = Files.createTempFile(installDir, artifact.agentId, ".zip")
        try {
            copyResourceToTemp(artifact.archiveResource, tempArchive)
            verifyChecksum(tempArchive, artifact)
            unzip(tempArchive, installDir)
            require(Files.isRegularFile(executable)) {
                "Bundled runtime ${artifact.archiveResource} did not contain ${artifact.executablePath}"
            }
            ensureExecutableBit(executable)
            marker.writeText(
                expectedMarker,
                Charsets.UTF_8,
                StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING
            )
            return executable
        } finally {
            Files.deleteIfExists(tempArchive)
        }
    }

    private fun copyResourceToTemp(resourcePath: String, target: Path) {
        resourceOpener(resourcePath)?.use { input ->
            Files.copy(input, target, StandardCopyOption.REPLACE_EXISTING)
        } ?: error("Missing bundled agent resource: $resourcePath")
    }

    private fun verifyChecksum(archive: Path, artifact: BundledAgentRuntimeArtifact) {
        val expected = artifact.sha256?.lowercase()?.trim().orEmpty()
        if (expected.isBlank()) return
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
        require(actual == expected) {
            "Bundled runtime checksum mismatch for ${artifact.archiveResource}"
        }
    }

    private fun unzip(archive: Path, targetDir: Path) {
        ZipInputStream(archive.inputStream()).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                val normalized = targetDir.resolve(entry.name).normalize()
                require(normalized.startsWith(targetDir)) {
                    "Illegal entry in bundled runtime archive: ${entry.name}"
                }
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

    private fun ensureExecutableBit(executable: Path) {
        if (platform.os != "windows") {
            executable.toFile().setExecutable(true, true)
        }
    }

    companion object {
        const val DEFAULT_MANIFEST_RESOURCE = "agents/manifest.json"

        fun loadManifestFromResources(resourcePath: String): BundledAgentManifest {
            val loader = BundledAgentRuntimeManager::class.java.classLoader
            val raw = loader.getResourceAsStream(resourcePath)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                ?: return BundledAgentManifest()
            return Json { ignoreUnknownKeys = true }.decodeFromString(BundledAgentManifest.serializer(), raw)
        }
    }
}
