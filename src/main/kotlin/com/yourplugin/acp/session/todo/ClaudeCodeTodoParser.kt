package com.yourplugin.acp.session.todo

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Parses the Claude Code `TodoWrite` tool call.
 *
 * Schema: {"todos": [{"id": "...", "content": "...", "status": "...", "priority": "..."}]}
 * Tool name: "TodoWrite" (PascalCase)
 * Statuses: pending | in_progress | completed
 */
object ClaudeCodeTodoParser : TodoParser {
    override fun matches(toolName: String) = toolName == "TodoWrite"

    override fun parse(input: JsonObject, output: String?): List<TodoItem> = runCatching {
        input["todos"]?.jsonArray?.mapNotNull { element ->
            val obj = element.jsonObject
            val content = obj["content"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val status = parseStatus(obj["status"]?.jsonPrimitive?.contentOrNull)
            TodoItem(content, status)
        } ?: emptyList()
    }.getOrElse { emptyList() }

    private fun parseStatus(raw: String?) = when (raw) {
        "completed" -> TodoStatus.COMPLETED
        "in_progress" -> TodoStatus.IN_PROGRESS
        else -> TodoStatus.PENDING
    }
}
