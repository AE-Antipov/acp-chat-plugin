package com.yourplugin.acp.session.todo

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Parses the OpenCode `todowrite` tool call.
 *
 * Tool name: "todowrite" (lowercase, no spaces)
 * Statuses: pending | in_progress | completed | cancelled (extra vs Claude Code)
 * Note: no `id` field in OpenCode's schema.
 *
 * OpenCode embeds the todo list in both the raw input AND the tool output metadata:
 *   output: { "title": "N todos", "output": "[...]", "metadata": { "todos": [...] } }
 *
 * We try the input first (standard ACP path), then fall back to the output metadata
 * in case the ACP SDK's rawInput cast fails or is not populated.
 */
object OpenCodeTodoParser : TodoParser {
    override fun matches(toolName: String) = toolName == "todowrite"

    override fun parse(input: JsonObject, output: String?): List<TodoItem> {
        val fromInput = parseTodosArray(input["todos"]?.takeIf { it is JsonArray }?.jsonArray)
        if (fromInput.isNotEmpty()) return fromInput
        return parseFromOutput(output)
    }

    private fun parseFromOutput(output: String?): List<TodoItem> {
        if (output.isNullOrBlank()) return emptyList()
        return runCatching {
            val root = Json.decodeFromString(JsonElement.serializer(), output).jsonObject
            // OpenCode places todos at: output.metadata.todos
            val todosArray = root["metadata"]?.jsonObject?.get("todos")?.jsonArray
                ?: root["todos"]?.jsonArray  // direct fallback
            parseTodosArray(todosArray)
        }.getOrElse { emptyList() }
    }

    private fun parseTodosArray(array: JsonArray?): List<TodoItem> {
        return array?.mapNotNull { element ->
            val obj = runCatching { element.jsonObject }.getOrNull() ?: return@mapNotNull null
            val content = obj["content"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val status = parseStatus(obj["status"]?.jsonPrimitive?.contentOrNull)
            TodoItem(content, status)
        } ?: emptyList()
    }

    private fun parseStatus(raw: String?) = when (raw) {
        "completed" -> TodoStatus.COMPLETED
        "in_progress" -> TodoStatus.IN_PROGRESS
        "cancelled" -> TodoStatus.CANCELLED
        else -> TodoStatus.PENDING
    }
}
