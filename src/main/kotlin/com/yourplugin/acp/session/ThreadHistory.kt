package com.yourplugin.acp.session

import com.intellij.openapi.project.Project
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText

class ThreadHistory(private val project: Project) {
    @Serializable
    data class Snapshot(
        val sessionId: String,
        val agentName: String,
        val createdAt: Long,
        val preview: String
    )

    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }
    private val historyFile: Path
        get() = Path.of(project.basePath ?: ".", ".idea", "acp-thread-history.json")

    fun load(): List<Snapshot> {
        if (!historyFile.exists()) return emptyList()
        return runCatching { json.decodeFromString<List<Snapshot>>(historyFile.readText()) }.getOrDefault(emptyList())
    }

    fun save(items: List<Snapshot>) {
        Files.createDirectories(historyFile.parent)
        historyFile.writeText(json.encodeToString(items))
    }
}
