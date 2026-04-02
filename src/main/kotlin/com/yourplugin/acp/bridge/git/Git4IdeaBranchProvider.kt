package com.yourplugin.acp.bridge.git

import com.intellij.openapi.project.Project
import com.yourplugin.acp.bridge.GitBranchProvider
import git4idea.repo.GitRepositoryManager

class Git4IdeaBranchProvider : GitBranchProvider {
    override fun currentBranch(project: Project): String? {
        return GitRepositoryManager.getInstance(project).repositories.firstOrNull()?.currentBranchName
    }
}
