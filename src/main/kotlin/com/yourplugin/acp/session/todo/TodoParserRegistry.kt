package com.yourplugin.acp.session.todo

object TodoParserRegistry {
    private val parsers: List<TodoParser> = listOf(
        ClaudeCodeTodoParser,
        OpenCodeTodoParser,
    )

    fun resolve(toolName: String): TodoParser? =
        parsers.firstOrNull { it.matches(toolName) }
}
