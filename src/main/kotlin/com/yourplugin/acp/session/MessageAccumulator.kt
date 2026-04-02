package com.yourplugin.acp.session

import com.agentclientprotocol.common.Event
import com.agentclientprotocol.model.ContentBlock
import com.agentclientprotocol.model.SessionUpdate
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import java.time.Instant

sealed class ThreadEvent {
    data object MessageStarted : ThreadEvent()
    data class MessageChunkReceived(val text: String) : ThreadEvent()
    data object MessageCompleted : ThreadEvent()
    data class ToolCallStarted(val id: String, val title: String) : ThreadEvent()
    data class ToolCallCompleted(val id: String) : ThreadEvent()
    data object ThinkingStarted : ThreadEvent()
    data object ThinkingCompleted : ThreadEvent()
    data object TurnCompleted : ThreadEvent()
    data class ErrorOccurred(val message: String) : ThreadEvent()
}

class MessageAccumulator(private val thread: AcpThread) {
    fun onEvent(event: Event) {
        when (event) {
            is Event.SessionUpdateEvent -> onUpdate(event.update)
            is Event.PromptResponseEvent -> {
                finalizeThinking()
                thread.updateState(AcpThreadState.Idle)
                thread.emit(ThreadEvent.TurnCompleted)
                thread.emit(ThreadEvent.MessageCompleted)
            }
        }
    }

    private fun onUpdate(update: SessionUpdate) {
        when (update) {
            is SessionUpdate.AgentMessageChunk -> appendAssistantText(textOf(update.content))
            is SessionUpdate.AgentThoughtChunk -> appendThinking(textOf(update.content))
            is SessionUpdate.ToolCall -> {
                finalizeThinking()
                thread.addMessage(
                    ChatMessage.ToolCall(
                        id = update.toolCallId.value,
                        name = update.title,
                        input = update.rawInput as? JsonObject ?: emptyJson(),
                        status = ToolCallStatus.RUNNING,
                        output = null
                    )
                )
                thread.emit(ThreadEvent.ToolCallStarted(update.toolCallId.value, update.title))
            }

            is SessionUpdate.ToolCallUpdate -> {
                val current = thread.messages.value.toMutableList()
                val index = current.indexOfLast { it is ChatMessage.ToolCall && it.id == update.toolCallId.value }
                if (index >= 0) {
                    val prev = current[index] as ChatMessage.ToolCall
                    thread.replaceAt(
                        index, prev.copy(
                            status = when (update.status?.name) {
                                "PENDING" -> ToolCallStatus.PENDING
                                "COMPLETED" -> ToolCallStatus.COMPLETED
                                "FAILED" -> ToolCallStatus.FAILED
                                else -> ToolCallStatus.RUNNING
                            },
                            output = update.rawOutput?.toString()
                        )
                    )
                }
                thread.emit(ThreadEvent.ToolCallCompleted(update.toolCallId.value))
            }

            else -> Unit
        }
    }

    private fun appendAssistantText(text: String) {
        finalizeThinking()
        thread.updateState(AcpThreadState.Streaming)
        val last = thread.messages.value.lastOrNull()
        if (last is ChatMessage.Assistant && last.isStreaming) {
            val merged = last.parts.toMutableList()
            val previous = merged.lastOrNull()
            if (previous is ContentPart.Text) {
                merged[merged.lastIndex] = ContentPart.Text(previous.text + text)
            } else {
                merged.add(ContentPart.Text(text))
            }
            thread.replaceLast(last.copy(parts = merged, isStreaming = true))
        } else {
            thread.addMessage(
                ChatMessage.Assistant(
                    parts = listOf(ContentPart.Text(text)),
                    isStreaming = true,
                    timestamp = Instant.now()
                )
            )
            thread.emit(ThreadEvent.MessageStarted)
        }
        thread.emit(ThreadEvent.MessageChunkReceived(text))
    }

    private fun appendThinking(text: String) {
        val messages = thread.messages.value
        val last = messages.lastOrNull()
        if (last is ChatMessage.Thinking && last.isStreaming) {
            thread.replaceLast(last.copy(text = last.text + text, isStreaming = true))
        } else {
            thread.addMessage(ChatMessage.Thinking(text, isStreaming = true))
        }
        thread.emit(ThreadEvent.ThinkingStarted)
    }

    private fun finalizeThinking() {
        val messages = thread.messages.value
        val index = messages.indexOfLast { it is ChatMessage.Thinking && it.isStreaming }
        if (index >= 0) {
            val thinking = messages[index] as ChatMessage.Thinking
            thread.replaceAt(index, thinking.copy(isStreaming = false))
            thread.emit(ThreadEvent.ThinkingCompleted)
        }
    }

    private fun textOf(content: ContentBlock): String {
        return when (content) {
            is ContentBlock.Text -> content.text
            else -> content.toString()
        }
    }

    private fun emptyJson(): JsonObject = buildJsonObject { }
}
