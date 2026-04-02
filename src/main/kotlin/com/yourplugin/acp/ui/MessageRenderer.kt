package com.yourplugin.acp.ui

import com.intellij.icons.AllIcons
import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.openapi.project.Project
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPanel
import com.intellij.util.ui.JBUI
import com.yourplugin.acp.session.ChatMessage
import com.yourplugin.acp.session.ContentPart
import com.yourplugin.acp.session.todo.TodoItem
import com.yourplugin.acp.session.todo.TodoParserRegistry
import com.yourplugin.acp.session.todo.TodoStatus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.awt.BorderLayout
import java.awt.Component
import java.awt.Font
import javax.swing.BorderFactory
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.JPanel
import javax.swing.JSeparator
import javax.swing.JToggleButton
import javax.swing.JTextArea
import javax.swing.SwingConstants

class MessageRenderer(private val project: Project) {
    private data class DiffHunk(val header: String, val lines: List<String>)

    fun render(message: ChatMessage): JBPanel<*> {
        return when (message) {
            is ChatMessage.User -> alignedBubble(
                title = "You",
                body = markdownPane(message.text),
                bubbleColor = JBColor(0xEAF1FF, 0x27364A),
                alignRight = true
            )

            is ChatMessage.Assistant -> renderAssistant(message)
            is ChatMessage.ToolCall -> renderToolCall(message)
            is ChatMessage.Thinking -> renderThinking(message)
            is ChatMessage.System -> alignedBubble(
                title = "System",
                body = markdownPane(message.text),
                bubbleColor = JBColor(0xFFF4E5, 0x3E2F1F),
                alignRight = false
            )
        }
    }

    private fun renderAssistant(message: ChatMessage.Assistant): JBPanel<*> {
        val body = JBPanel<JBPanel<*>>().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            isOpaque = true
            background = JBColor.PanelBackground
        }
        message.parts.forEach { part ->
            when (part) {
                is ContentPart.Text -> body.add(markdownPane(part.text))
                is ContentPart.Code -> body.add(codeBlock(part.code, part.language))
            }
            body.add(Box.createVerticalStrut(JBUI.scale(6)))
        }
        return JBPanel<JBPanel<*>>(BorderLayout()).apply {
            isOpaque = true
            background = JBColor.PanelBackground
            add(body, BorderLayout.CENTER)
        }
    }

    private fun renderToolCall(message: ChatMessage.ToolCall): JBPanel<*> {
        val todoParser = TodoParserRegistry.resolve(message.name)
        if (todoParser != null) return renderTodoWrite(todoParser.parse(message.input, message.output))
        val parsedOutput = parseOutputJson(message.output)
        val statusText = "Status: ${message.status.name.lowercase().replaceFirstChar { it.uppercase() }}"
        val editPayload = extractEditPayload(message.input, parsedOutput)

        if (editPayload != null) {
            return renderEditToolCard(
                diff = editPayload.diff,
                filePath = editPayload.filePath,
                toolName = message.name,
                statusText = statusText
            )
        }

        val details = JBPanel<JBPanel<*>>().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            isOpaque = false
            border = JBUI.Borders.emptyTop(4)
            add(markdownPane("Input"))
            add(codeBlock(prettyJson(message.input), "json"))
            if (!message.output.isNullOrBlank()) {
                add(Box.createVerticalStrut(JBUI.scale(6)))
                add(markdownPane("Output"))
                add(codeBlock(message.output, null))
            }
        }
        val statusColor = when (message.status) {
            com.yourplugin.acp.session.ToolCallStatus.COMPLETED -> JBColor(0x1B8F4D, 0x5FD38D)
            com.yourplugin.acp.session.ToolCallStatus.FAILED,
            com.yourplugin.acp.session.ToolCallStatus.REJECTED -> JBColor(0xC62828, 0xFF8A80)

            com.yourplugin.acp.session.ToolCallStatus.PENDING -> JBColor(0xA16A00, 0xFFCC80)
            else -> JBColor(0x1565C0, 0x90CAF9)
        }
        val body = JBPanel<JBPanel<*>>().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            isOpaque = false
            add(JBLabel(statusText).apply {
                foreground = statusColor
                border = JBUI.Borders.emptyBottom(6)
            })
            add(details)
        }
        return JBPanel<JBPanel<*>>(BorderLayout()).apply {
            isOpaque = false
            add(
                ToolCardPanel(
                    title = "Tool: ${message.name}",
                    icon = iconForToolName(message.name),
                    tone = ToolCardPanel.Tone.EDIT,
                    subtitle = statusText,
                    body = body
                ),
                BorderLayout.CENTER
            )
        }
    }

    private fun renderTodoWrite(todos: List<TodoItem>): JBPanel<*> {
        val completed = todos.count { it.status == TodoStatus.COMPLETED }
        val total = todos.size

        val body = JBPanel<JBPanel<*>>().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            isOpaque = false
            border = JBUI.Borders.empty(2, 0)
        }

        todos.forEach { todo ->
            val (icon, fg, strikethrough) = when (todo.status) {
                TodoStatus.COMPLETED  -> Triple(AllIcons.RunConfigurations.TestPassed, JBColor.GRAY, true)
                TodoStatus.IN_PROGRESS -> Triple(AllIcons.General.Gear, JBColor(0x1565C0, 0x90CAF9), false)
                TodoStatus.CANCELLED  -> Triple(AllIcons.Actions.Cancel, JBColor.GRAY, true)
                TodoStatus.PENDING    -> Triple(AllIcons.RunConfigurations.TestNotRan, JBColor.foreground(), false)
            }
            val escaped = todo.content.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            val labelText = if (strikethrough) "<html><s>$escaped</s></html>" else todo.content
            val row = JBPanel<JBPanel<*>>(BorderLayout()).apply {
                isOpaque = false
                border = JBUI.Borders.empty(3, 4)
                add(JBLabel(icon).apply { border = JBUI.Borders.emptyRight(6) }, BorderLayout.WEST)
                add(JBLabel(labelText).apply { foreground = fg }, BorderLayout.CENTER)
            }
            body.add(row)
        }

        val subtitle = if (total > 0) "$completed/$total" else null
        return JBPanel<JBPanel<*>>(BorderLayout()).apply {
            isOpaque = false
            add(
                ToolCardPanel(
                    title = "Plan",
                    icon = AllIcons.Actions.Checked,
                    tone = ToolCardPanel.Tone.EDIT,
                    subtitle = subtitle,
                    body = body,
                    startCollapsed = false
                ),
                BorderLayout.CENTER
            )
        }
    }

    private fun renderEditToolCard(diff: String, filePath: String?, toolName: String, statusText: String): JBPanel<*> {
        val resolvedPath = filePath ?: "Unknown file"
        val fileIcon = runCatching {
            FileTypeManager.getInstance().getFileTypeByFileName(resolvedPath).icon
        }.getOrNull() ?: AllIcons.FileTypes.Any_type
        return JBPanel<JBPanel<*>>(BorderLayout()).apply {
            isOpaque = false
            add(
                ToolCardPanel(
                    title = "Tool: $toolName",
                    icon = fileIcon,
                    tone = ToolCardPanel.Tone.EDIT,
                    subtitle = "$resolvedPath    $statusText",
                    body = renderDiff(diff),
                    startCollapsed = false,
                    bodyPadding = false
                ),
                BorderLayout.CENTER
            )
        }
    }

    private fun renderThinking(message: ChatMessage.Thinking): JBPanel<*> {
        val subtitle = if (message.isStreaming) "Streaming thoughts" else null
        return JBPanel<JBPanel<*>>(BorderLayout()).apply {
            isOpaque = false
            add(
                ToolCardPanel(
                    title = "Thinking",
                    icon = AllIcons.Actions.Search,
                    tone = ToolCardPanel.Tone.WARNING,
                    subtitle = subtitle,
                    body = markdownPane(message.text),
                    startCollapsed = false
                ),
                BorderLayout.CENTER
            )
        }
    }

    private fun alignedBubble(title: String, body: Component, bubbleColor: JBColor, alignRight: Boolean): JBPanel<*> {
        val row = JBPanel<JBPanel<*>>(BorderLayout()).apply { isOpaque = false }
        val bubble = JBPanel<JBPanel<*>>(BorderLayout()).apply {
            background = bubbleColor
            border = BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(JBColor.border(), 1, true),
                JBUI.Borders.empty(8, 10)
            )
            maximumSize = java.awt.Dimension(Int.MAX_VALUE, Int.MAX_VALUE)
            add(JBLabel(title).apply { foreground = JBColor.GRAY }, BorderLayout.NORTH)
            add(body, BorderLayout.CENTER)
        }
        row.add(bubble, BorderLayout.CENTER)
        return row
    }

    private fun markdownPane(text: String) = MarkdownRenderer.createPane(project, text, JBColor.PanelBackground)

    private fun codeBlock(code: String, language: String?): JPanel {
        val area = JTextArea(code).apply {
            lineWrap = true
            wrapStyleWord = true
            isEditable = false
            font = Font(Font.MONOSPACED, Font.PLAIN, JBUI.scale(12))
            background = JBColor(0xF0F2F5, 0x1F2329)
            border = JBUI.Borders.empty(8)
        }
        return JBPanel<JBPanel<*>>(BorderLayout()).apply {
            isOpaque = false
            add(
                JBLabel(language?.uppercase() ?: "TEXT").apply {
                    foreground = JBColor.GRAY
                    border = JBUI.Borders.emptyBottom(2)
                },
                BorderLayout.NORTH
            )
            add(
                JBScrollPane(area).apply { border = BorderFactory.createLineBorder(JBColor.border()) },
                BorderLayout.CENTER
            )
            maximumSize = java.awt.Dimension(Int.MAX_VALUE, JBUI.scale(240))
        }
    }

    private fun collapsible(details: Component, headerBody: Component, expanded: Boolean): JPanel {
        val content = JBPanel<JBPanel<*>>(BorderLayout()).apply {
            isOpaque = false
            add(headerBody, BorderLayout.NORTH)
            add(details, BorderLayout.CENTER)
            details.isVisible = expanded
        }
        val toggle = JToggleButton(if (expanded) "Hide details" else "Show details", expanded).apply {
            isOpaque = false
            border = JBUI.Borders.empty(2, 0)
            addActionListener {
                details.isVisible = isSelected
                text = if (isSelected) "Hide details" else "Show details"
                content.revalidate()
                content.repaint()
            }
        }
        return JBPanel<JBPanel<*>>(BorderLayout()).apply {
            isOpaque = false
            add(content, BorderLayout.CENTER)
            add(toggle, BorderLayout.SOUTH)
        }
    }

    private fun prettyJson(value: JsonObject): String {
        return Json { prettyPrint = true }.encodeToString(JsonObject.serializer(), value)
    }

    private fun parseOutputJson(output: String?): JsonObject? {
        if (output.isNullOrBlank()) return null
        return runCatching {
            Json.decodeFromString(JsonElement.serializer(), output).jsonObject
        }.getOrNull()
    }

    private data class EditPayload(val diff: String, val filePath: String?)

    private fun extractEditPayload(input: JsonObject, parsedOutput: JsonObject?): EditPayload? {
        extractDiffFromMetadata(parsedOutput)?.let { return it }
        extractDiffFromMetadata(input)?.let { return it }
        extractDiffFromChanges(parsedOutput)?.let { return it }
        extractDiffFromChanges(input)?.let { return it }
        return null
    }

    private fun extractUnifiedDiff(parsed: JsonObject?): String? {
        if (parsed == null) return null
        val metadata = parsed["metadata"]?.jsonObject ?: return null
        val direct = metadata["diff"]?.jsonPrimitive?.contentOrNull
        if (!direct.isNullOrBlank()) return direct

        val filediff = metadata["filediff"]?.jsonObject
        val before = filediff?.get("before")?.jsonPrimitive?.contentOrNull
        val after = filediff?.get("after")?.jsonPrimitive?.contentOrNull
        val file = filediff?.get("file")?.jsonPrimitive?.contentOrNull ?: "file"
        if (before == null || after == null) return null
        return buildPseudoUnifiedDiff(file, before, after)
    }

    private fun extractDiffFromMetadata(parsed: JsonObject?): EditPayload? {
        val diff = extractUnifiedDiff(parsed) ?: return null
        return EditPayload(diff, extractDiffFilePath(parsed, diff))
    }

    private fun extractDiffFromChanges(parsed: JsonObject?): EditPayload? {
        if (parsed == null) return null
        val changes = parsed["changes"]?.jsonObject ?: return null
        val firstEntry = changes.entries.firstOrNull() ?: return null
        val filePath = firstEntry.key
        val changeObject = firstEntry.value.jsonObject
        val diff = changeObject["unified_diff"]?.jsonPrimitive?.contentOrNull
            ?: changeObject["unifiedDiff"]?.jsonPrimitive?.contentOrNull
            ?: changeObject["diff"]?.jsonPrimitive?.contentOrNull
            ?: return null
        return EditPayload(diff, filePath)
    }

    private fun extractDiffFilePath(parsed: JsonObject?, unifiedDiff: String?): String? {
        val fromJson = parsed
            ?.get("metadata")
            ?.jsonObject
            ?.get("filediff")
            ?.jsonObject
            ?.get("file")
            ?.jsonPrimitive
            ?.contentOrNull
        if (!fromJson.isNullOrBlank()) return fromJson

        val fromUnified = unifiedDiff
            ?.lineSequence()
            ?.firstOrNull { it.startsWith("+++ ") }
            ?.removePrefix("+++ ")
            ?.trim()
        if (!fromUnified.isNullOrBlank()) return fromUnified

        return null
    }


    private fun buildPseudoUnifiedDiff(file: String, before: String, after: String): String {
        val beforeLines = before.lines()
        val afterLines = after.lines()
        val max = maxOf(beforeLines.size, afterLines.size)
        val body = StringBuilder()
        body.append("--- ").append(file).append('\n')
        body.append("+++ ").append(file).append('\n')
        body.append("@@ @@\n")
        for (i in 0 until max) {
            val b = beforeLines.getOrNull(i)
            val a = afterLines.getOrNull(i)
            when {
                b == a && b != null -> body.append(" ").append(b).append('\n')
                b != null && a == null -> body.append("-").append(b).append('\n')
                b == null && a != null -> body.append("+").append(a).append('\n')
                b != null && a != null -> {
                    body.append("-").append(b).append('\n')
                    body.append("+").append(a).append('\n')
                }
            }
        }
        return body.toString()
    }

    private fun renderDiff(diff: String): JPanel {
        val hunks = parseHunks(diff)
        val panel = JBPanel<JBPanel<*>>().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            isOpaque = true
            background = JBColor.PanelBackground
        }
        hunks.forEachIndexed { index, hunk ->
            val block = JBPanel<JBPanel<*>>().apply {
                layout = BoxLayout(this, BoxLayout.Y_AXIS)
                isOpaque = true
                background = JBColor.PanelBackground
                border = JBUI.Borders.empty()
            }
            hunk.lines.forEach { line ->
                block.add(diffLine(line))
            }
            panel.add(block)
            if (index < hunks.lastIndex) {
                panel.add(Box.createVerticalStrut(JBUI.scale(6)))
                panel.add(JSeparator(SwingConstants.HORIZONTAL))
                panel.add(Box.createVerticalStrut(JBUI.scale(6)))
            }
        }
        return panel
    }

    private fun parseHunks(diff: String): List<DiffHunk> {
        val lines = diff.lines()
        val hunks = mutableListOf<DiffHunk>()
        var header = "@@"
        var current = mutableListOf<String>()
        for (line in lines) {
            if (line.startsWith("Index:") || line.startsWith("===") || line.startsWith("--- ") || line.startsWith("+++ ")) {
                continue
            }
            if (line.startsWith("@@")) {
                if (current.isNotEmpty()) {
                    hunks += DiffHunk(header, current.toList())
                    current = mutableListOf()
                }
                header = line
                continue
            }
            if (line.startsWith("\\ No newline")) continue
            if (line.startsWith("+") || line.startsWith("-") || line.startsWith(" ")) {
                current += line
            }
        }
        if (current.isNotEmpty()) {
            hunks += DiffHunk(header, current)
        }
        if (hunks.isEmpty()) {
            return listOf(DiffHunk("@@ diff @@", lines.filter { it.isNotBlank() }))
        }
        return hunks
    }

    private fun diffLine(line: String): JTextArea {
        val bg = when {
            line.startsWith("+") -> JBColor(0xEAF7EA, 0x1F3522)
            line.startsWith("-") -> JBColor(0xFCECEC, 0x3A2323)
            else -> JBColor.PanelBackground
        }
        return JTextArea(line).apply {
            isEditable = false
            lineWrap = true
            wrapStyleWord = true
            font = Font(Font.MONOSPACED, Font.PLAIN, JBUI.scale(12))
            background = bg
            border = JBUI.Borders.empty(3, 8)
            margin = JBUI.emptyInsets()
        }
    }

    private fun iconForToolName(name: String) = when {
        name.contains("edit", ignoreCase = true) -> AllIcons.Actions.Edit
        name.contains("read", ignoreCase = true) -> AllIcons.Actions.Preview
        name.contains("delete", ignoreCase = true) -> AllIcons.Actions.Cancel
        name.contains("exec", ignoreCase = true) || name.contains(
            "run",
            ignoreCase = true
        ) -> AllIcons.Actions.Run_anything

        else -> AllIcons.Nodes.Plugin
    }

}
