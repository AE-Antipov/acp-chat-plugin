package com.yourplugin.acp.bridge

import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.search.FilenameIndex
import com.intellij.psi.search.GlobalSearchScope
import java.net.URI

data class MentionUri(
    val raw: String,
    val uri: URI,
    val displayName: String
)

class MentionResolver(private val project: Project) {
    private val logger = Logger.getInstance(MentionResolver::class.java)

    fun parseMentions(input: String): List<MentionUri> {
        // A local cache deduplicates repeated @mentions in the same message,
        // avoiding multiple global PSI index scans for the same name.
        val cache = HashMap<String, MentionUri?>()
        val tokens = input.split(" ").filter { it.startsWith("@") && it.length > 1 }
        return tokens.mapNotNull { token ->
            val value = token.removePrefix("@")
            if (cache.containsKey(value)) {
                cache[value]
            } else {
                val resolved = resolveFileMention(value) ?: resolveExtensionMention(value)
                cache[value] = resolved
                resolved
            }
        }
    }

    private fun resolveFileMention(name: String): MentionUri? {
        val file = ReadAction.compute<VirtualFile?, RuntimeException> {
            val files = FilenameIndex.getVirtualFilesByName(name, GlobalSearchScope.projectScope(project))
            files.firstOrNull()
        } ?: return null
        return MentionUri("@$name", URI.create("file://${file.path}"), file.name)
    }

    private fun resolveExtensionMention(name: String): MentionUri? {
        return MentionTargetResolver.EP_NAME.extensionList.firstNotNullOfOrNull { resolver ->
            runCatching { resolver.resolve(project, name) }
                .onFailure { logger.warn("Mention resolver failed for @$name", it) }
                .getOrNull()
        }
    }

    fun resolveFilePath(path: String): com.intellij.openapi.vfs.VirtualFile? {
        val absolute = project.basePath?.let { java.nio.file.Path.of(it).resolve(path).normalize().toString() } ?: path
        return LocalFileSystem.getInstance().findFileByPath(absolute)
    }

    fun mentionForFile(file: VirtualFile): MentionUri {
        val projectRoot = project.basePath?.let { java.nio.file.Path.of(it).normalize() }
        val filePath = java.nio.file.Path.of(file.path).normalize()
        val displayName = if (projectRoot != null && filePath.startsWith(projectRoot)) {
            runCatching { projectRoot.relativize(filePath).toString().replace('\\', '/') }.getOrDefault(file.name)
        } else {
            file.name
        }
        return MentionUri(
            raw = "@$displayName",
            uri = URI.create("file://${file.path}"),
            displayName = displayName
        )
    }
}
