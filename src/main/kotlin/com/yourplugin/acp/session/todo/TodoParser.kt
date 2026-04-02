package com.yourplugin.acp.session.todo

import kotlinx.serialization.json.JsonObject

enum class TodoStatus { PENDING, IN_PROGRESS, COMPLETED, CANCELLED }

data class TodoItem(val content: String, val status: TodoStatus)

interface TodoParser {
    fun matches(toolName: String): Boolean

    /**
     * Parse the todo list from a tool call.
     *
     * Both [input] and [output] are provided because some agent implementations
     * (e.g. OpenCode) embed the canonical todo data in the tool output metadata
     * rather than (or in addition to) the raw input object.
     */
    fun parse(input: JsonObject, output: String?): List<TodoItem>
}
