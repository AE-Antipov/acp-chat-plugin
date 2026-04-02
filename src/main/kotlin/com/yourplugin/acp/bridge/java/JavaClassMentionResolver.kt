package com.yourplugin.acp.bridge.java

import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiClass
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.PsiShortNamesCache
import com.yourplugin.acp.bridge.MentionTargetResolver
import com.yourplugin.acp.bridge.MentionUri
import java.net.URI

class JavaClassMentionResolver : MentionTargetResolver {
    override fun resolve(project: Project, name: String): MentionUri? {
        val symbol = ReadAction.compute<PsiClass?, RuntimeException> {
            val cache = PsiShortNamesCache.getInstance(project)
            cache.getClassesByName(name, GlobalSearchScope.projectScope(project)).firstOrNull()
        } ?: return null
        val vFile = symbol.containingFile?.virtualFile ?: return null
        val line = symbol.textOffset
        val uri = URI.create("idea://agent/symbol/${symbol.name}?path=${vFile.path}#L$line")
        return MentionUri("@$name", uri, symbol.name ?: name)
    }
}
