package com.yourplugin.acp.bridge

import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.Project

data class WorkspaceContext(
    val root: String?,
    val openFiles: List<String>,
    val gitBranch: String?,
    val mcpServers: List<String>
)

class WorkspaceContextProvider(private val project: Project, private val mcpForwarder: McpServerForwarder) {
    private val logger = Logger.getInstance(WorkspaceContextProvider::class.java)

    fun projectRoot(): String? = project.basePath

    private val cachedBranch: String? by lazy {
        GitBranchProvider.EP_NAME.extensionList.firstNotNullOfOrNull { provider ->
            runCatching { provider.currentBranch(project) }
                .onFailure { logger.warn("Git branch provider failed", it) }
                .getOrNull()
        }
    }

    fun snapshot(): WorkspaceContext {
        return WorkspaceContext(
            root = project.basePath,
            openFiles = FileEditorManager.getInstance(project).openFiles.map { it.path },
            gitBranch = cachedBranch,
            mcpServers = mcpForwarder.forward().map { it.name }
        )
    }
}
