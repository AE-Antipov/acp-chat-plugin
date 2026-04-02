package com.yourplugin.acp.bridge

/**
 * Tracks file changes made by the agent during a turn.
 *
 * Extracted as an interface so that [com.yourplugin.acp.ui.FileChangesReviewBar],
 * [IdeFileSystemBridge], and [com.yourplugin.acp.session.AcpSessionController]
 * can be tested against a fake/mock without a live IntelliJ project.
 *
 * The concrete implementation is [FileChangeTracker].
 */
interface FileTracker {
    val changes: List<FileChange>
    val hasChanges: Boolean

    fun snapshotBeforeWrite(filePath: String)
    fun recordAfterWrite(filePath: String, newContent: String)
    fun revertFile(filePath: String)
    fun revertAll()
    fun acceptAll()
    fun acceptFile(filePath: String)
    fun startNewTurn()
}
