package com.yourplugin.acp.bridge

import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import java.nio.charset.StandardCharsets
import java.nio.file.Path

data class FileEntry(val name: String, val path: String, val directory: Boolean)

class IdeFileSystemBridge(
    private val project: Project,
    private val mentionResolver: MentionResolver,
    private val editorApplier: EditorApplier,
    val changeTracker: FileTracker
) {
    fun readTextFile(path: String): String {
        val file = resolveFile(path) ?: error("File not found: $path")
        return ReadAction.compute<String, RuntimeException> {
            String(file.contentsToByteArray(), StandardCharsets.UTF_8)
        }
    }

    fun writeTextFile(path: String, content: String) {
        changeTracker.snapshotBeforeWrite(path)
        val file = resolveOrCreate(path)
        editorApplier.applyText(file, content)
        changeTracker.recordAfterWrite(path, content)
    }

    fun listDirectory(path: String): List<FileEntry> {
        val root = resolveFile(path) ?: return emptyList()
        return ReadAction.compute<List<FileEntry>, RuntimeException> {
            root.children.map {
                FileEntry(it.name, it.path, it.isDirectory)
            }
        }
    }

    private fun resolveFile(path: String): VirtualFile? {
        return mentionResolver.resolveFilePath(path)
    }

    private fun resolveOrCreate(path: String): VirtualFile {
        resolveFile(path)?.let { return it }
        val projectRoot = project.basePath ?: error("Project root is unavailable")
        val absolute = Path.of(projectRoot).resolve(path).normalize()
        val parent = absolute.parent ?: error("Invalid path: $path")
        val parentVf = VfsUtil.createDirectories(parent.toString())
        return parentVf.findOrCreateChildData(this, absolute.fileName.toString())
    }
}
