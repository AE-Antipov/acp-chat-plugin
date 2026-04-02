package com.yourplugin.acp.bridge

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiDocumentManager

class EditorApplier(private val project: Project) {
    fun applyText(virtualFile: VirtualFile, content: String) {
        WriteCommandAction.runWriteCommandAction(project, "ACP Apply Edit", null, Runnable {
            val document = com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().getDocument(virtualFile)
                ?: return@Runnable
            document.setText(content)
            PsiDocumentManager.getInstance(project).commitDocument(document)
        })
        // openFile and navigate are UI operations — must run on the EDT.
        ApplicationManager.getApplication().invokeLater {
            FileEditorManager.getInstance(project).openFile(virtualFile, true)
            OpenFileDescriptor(project, virtualFile).navigate(true)
        }
    }

    fun applyBatch(changes: Map<VirtualFile, String>) {
        WriteCommandAction.runWriteCommandAction(project, "ACP Apply Multi-File Edit", null, Runnable {
            val manager = com.intellij.openapi.fileEditor.FileDocumentManager.getInstance()
            changes.forEach { (file, text) ->
                manager.getDocument(file)?.setText(text)
            }
        })
    }
}
