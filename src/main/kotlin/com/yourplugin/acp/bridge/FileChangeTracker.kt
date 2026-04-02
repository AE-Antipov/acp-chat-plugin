package com.yourplugin.acp.bridge

import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiDocumentManager
import java.nio.file.Path

data class FileChange(
    val filePath: String,
    val virtualFile: VirtualFile?,
    val originalContent: String,
    val newContent: String,
    val linesAdded: Int,
    val linesRemoved: Int,
    val isNewFile: Boolean,
    val isDeleted: Boolean = false
)

class FileChangeTracker(private val project: Project) : FileTracker {

    private val changesByPath = linkedMapOf<String, FileChange>()

    override val changes: List<FileChange>
        get() = changesByPath.values.toList()

    override val hasChanges: Boolean
        get() = changesByPath.isNotEmpty()

    override fun snapshotBeforeWrite(filePath: String) {
        val normalized = normalizePath(filePath)
        if (changesByPath.containsKey(normalized)) {
            return
        }
        val vFile = resolveFile(filePath)
        val existed = vFile?.exists() == true
        val originalContent = if (existed) {
            ReadAction.compute<String, RuntimeException> {
                String(vFile!!.contentsToByteArray(), vFile.charset)
            }
        } else {
            ""
        }

        changesByPath[normalized] = FileChange(
            filePath = filePath,
            virtualFile = vFile,
            originalContent = originalContent,
            newContent = originalContent,
            linesAdded = 0,
            linesRemoved = 0,
            isNewFile = !existed
        )
    }

    override fun recordAfterWrite(filePath: String, newContent: String) {
        val normalized = normalizePath(filePath)
        val existing = changesByPath[normalized] ?: return
        val (added, removed) = computeDiffStats(existing.originalContent, newContent)
        changesByPath[normalized] = existing.copy(
            virtualFile = resolveFile(filePath),
            newContent = newContent,
            linesAdded = added,
            linesRemoved = removed,
            isDeleted = false
        )
    }

    override fun revertFile(filePath: String) {
        val normalized = normalizePath(filePath)
        val change = changesByPath[normalized] ?: return

        WriteCommandAction.runWriteCommandAction(project, "Revert Agent Change", null, Runnable {
            if (change.isNewFile) {
                resolveFile(change.filePath)?.delete(this)
                return@Runnable
            }

            val vFile = resolveFile(change.filePath) ?: return@Runnable
            val document = FileDocumentManager.getInstance().getDocument(vFile) ?: return@Runnable
            document.setText(change.originalContent)
            PsiDocumentManager.getInstance(project).commitDocument(document)
            FileDocumentManager.getInstance().saveDocument(document)
        })

        changesByPath.remove(normalized)
    }

    override fun revertAll() {
        changes.toList().forEach { revertFile(it.filePath) }
    }

    override fun acceptAll() {
        changesByPath.clear()
    }

    override fun acceptFile(filePath: String) {
        changesByPath.remove(normalizePath(filePath))
    }

    override fun startNewTurn() {
        changesByPath.clear()
    }

    private fun computeDiffStats(originalContent: String, newContent: String): Pair<Int, Int> {
        // Build a frequency map of original lines — O(n) — then consume entries
        // as new lines match, avoiding the O(n²) indexOf+removeAt loop.
        val freq = originalContent.lines().groupingBy { it }.eachCount().toMutableMap()
        var added = 0
        for (line in newContent.lines()) {
            val remaining = freq[line] ?: 0
            if (remaining > 0) freq[line] = remaining - 1
            else added++
        }
        val removed = freq.values.sum()
        return added to removed
    }

    private fun resolveFile(filePath: String): VirtualFile? {
        return LocalFileSystem.getInstance().findFileByPath(normalizePath(filePath))
    }

    private fun normalizePath(filePath: String): String {
        val path = Path.of(filePath)
        if (path.isAbsolute) {
            return path.normalize().toString()
        }
        val basePath = project.basePath ?: return path.normalize().toString()
        return Path.of(basePath).resolve(filePath).normalize().toString()
    }
}
