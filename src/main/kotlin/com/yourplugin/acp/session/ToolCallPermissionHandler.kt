package com.yourplugin.acp.session

import com.agentclientprotocol.model.ContentBlock
import com.agentclientprotocol.model.PermissionOptionId
import com.agentclientprotocol.model.PermissionOptionKind
import com.agentclientprotocol.model.RequestPermissionOutcome
import com.agentclientprotocol.model.RequestPermissionResponse
import com.agentclientprotocol.model.SessionUpdate
import com.agentclientprotocol.model.ToolCallContent
import com.intellij.openapi.Disposable
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import java.util.concurrent.atomic.AtomicLong

class ToolCallPermissionHandler(
    private val project: Project,
    private val thread: AcpThread,
    parentDisposable: Disposable
) : Disposable {
    private val logger = Logger.getInstance(ToolCallPermissionHandler::class.java)
    private val requestCounter = AtomicLong()
    private val json = Json { ignoreUnknownKeys = true }
    @Volatile private var rules = loadRules()

    init {
        com.intellij.openapi.util.Disposer.register(parentDisposable, this)
    }

    suspend fun handlePermissionRequest(
        sessionId: String,
        toolCall: SessionUpdate.ToolCallUpdate,
        options: List<com.agentclientprotocol.model.PermissionOption>
    ): RequestPermissionResponse {
        val parsedOptions = options.map { option ->
            PermissionOption(
                optionId = option.optionId.value,
                name = option.name,
                kind = option.kind.toUiKind()
            )
        }

        val autoResult = checkSavedRules(toolCall, parsedOptions)
        if (autoResult != null) {
            logger.info("Auto-resolved permission for ${toolCall.title}: ${autoResult.optionId}")
            return RequestPermissionResponse(RequestPermissionOutcome.Selected(PermissionOptionId(autoResult.optionId)))
        }

        val pending = PendingPermission(
            requestId = requestCounter.incrementAndGet(),
            sessionId = sessionId,
            toolCallId = toolCall.toolCallId.value,
            title = toolCall.title?.ifBlank { "Unknown operation" } ?: "Unknown operation",
            kind = toolCall.kind?.name?.lowercase() ?: "unknown",
            description = extractDescription(toolCall),
            rawInput = extractRawInput(toolCall),
            options = parsedOptions
        )

        val userChoice = CompletableDeferred<String>()
        thread.addPendingPermission(pending, userChoice)

        val selected = withTimeoutOrNull(PERMISSION_TIMEOUT_MS) { userChoice.await() }
        return when {
            selected == null -> {
                logger.warn("Permission request timed out for ${toolCall.title}")
                thread.removePendingPermission(pending.toolCallId)
                val rejectOption = parsedOptions.firstOrNull { !it.kind.isAllow }
                if (rejectOption != null) {
                    RequestPermissionResponse(RequestPermissionOutcome.Selected(PermissionOptionId(rejectOption.optionId)))
                } else {
                    RequestPermissionResponse(RequestPermissionOutcome.Cancelled)
                }
            }

            selected == CANCELLED_OUTCOME -> {
                thread.removePendingPermission(pending.toolCallId)
                RequestPermissionResponse(RequestPermissionOutcome.Cancelled)
            }

            else -> RequestPermissionResponse(RequestPermissionOutcome.Selected(PermissionOptionId(selected)))
        }
    }

    fun resolvePermission(toolCallId: String, selectedOptionId: String) {
        thread.resolvePendingPermission(toolCallId, selectedOptionId)
    }

    fun resolveAllPending(useKind: PermissionKind = PermissionKind.ALLOW_ONCE) {
        thread.resolveAllPendingPermissions(useKind)
    }

    fun saveRule(toolKind: String, pattern: String?, allow: Boolean) {
        val current = rules
        val existing = current.tools[toolKind] ?: ToolRules()
        val updated = when {
            pattern != null && allow ->
                if (existing.alwaysAllow.none { it.pattern == pattern })
                    existing.copy(alwaysAllow = existing.alwaysAllow + PatternRule(pattern))
                else existing
            pattern != null && !allow ->
                if (existing.alwaysDeny.none { it.pattern == pattern })
                    existing.copy(alwaysDeny = existing.alwaysDeny + PatternRule(pattern))
                else existing
            allow ->
                existing.copy(default = PermissionDefault.ALLOW)
            else -> {
                val denyAll = ".*"
                if (existing.alwaysDeny.none { it.pattern == denyAll })
                    existing.copy(alwaysDeny = existing.alwaysDeny + PatternRule(denyAll))
                else existing
            }
        }
        rules = current.copy(tools = current.tools + (toolKind to updated))
        persistRules()
    }

    override fun dispose() {
        thread.cancelPendingPermissions()
    }

    private fun checkSavedRules(
        toolCall: SessionUpdate.ToolCallUpdate,
        options: List<PermissionOption>
    ): PermissionOption? {
        val toolKind = toolCall.kind?.name?.lowercase() ?: return null
        val toolRules = rules.tools[toolKind]
        val input = extractInputString(toolCall).orEmpty()

        toolRules?.alwaysDeny?.firstOrNull { ruleMatches(it.pattern, input) }?.let {
            return options.firstOrNull { !it.kind.isAllow }
        }
        toolRules?.alwaysAllow?.firstOrNull { ruleMatches(it.pattern, input) }?.let {
            return options.firstOrNull { it.kind.isAllow }
        }

        val effectiveDefault = toolRules?.default ?: rules.default
        return if (effectiveDefault == PermissionDefault.ALLOW) {
            options.firstOrNull { it.kind.isAllow }
        } else {
            null
        }
    }

    private fun ruleMatches(pattern: String, input: String): Boolean {
        return runCatching { Regex(pattern).containsMatchIn(input) }.getOrDefault(false)
    }

    private fun persistRules() {
        val encoded = json.encodeToString(ToolPermissionRules.serializer(), rules)
        project.service<ToolPermissionSettings>().rules = encoded
    }

    private fun loadRules(): ToolPermissionRules {
        val raw = project.service<ToolPermissionSettings>().rules ?: return ToolPermissionRules()
        return runCatching { json.decodeFromString(ToolPermissionRules.serializer(), raw) }
            .getOrElse {
                logger.warn("Failed to load tool permission rules", it)
                ToolPermissionRules()
            }
    }

    private fun extractDescription(toolCall: SessionUpdate.ToolCallUpdate): String? {
        return toolCall.content.orEmpty().firstNotNullOfOrNull { content ->
            when (content) {
                is ToolCallContent.Content -> (content.content as? ContentBlock.Text)?.text
                else -> null
            }
        }
    }

    private fun extractRawInput(toolCall: SessionUpdate.ToolCallUpdate): Map<String, Any?>? {
        val raw = toolCall.rawInput as? JsonObject ?: return null
        return raw.mapValues { (_, value) -> jsonToValue(value) }
    }

    private fun extractInputString(toolCall: SessionUpdate.ToolCallUpdate): String? {
        val rawInput = extractRawInput(toolCall).orEmpty()
        return when (toolCall.kind?.name?.lowercase()) {
            "execute" -> rawInput["command"]?.toString()
            "edit", "read", "delete", "move", "fetch" -> rawInput["path"]?.toString()
                ?: rawInput["sourcePath"]?.toString()
                ?: rawInput["destinationPath"]?.toString()
            else -> rawInput.values.firstOrNull()?.toString()
        }
    }

    private fun jsonToValue(element: JsonElement): Any? {
        return when (element) {
            JsonNull -> null
            is JsonObject -> element.mapValues { (_, value) -> jsonToValue(value) }
            is JsonArray -> element.map { jsonToValue(it) }
            is JsonPrimitive -> when {
                element.isString -> element.contentOrNull
                element.booleanOrNull != null -> element.booleanOrNull
                element.longOrNull != null -> element.longOrNull
                element.doubleOrNull != null -> element.doubleOrNull
                else -> element.contentOrNull ?: element.toString()
            }
        }
    }

    private fun PermissionOptionKind.toUiKind(): PermissionKind {
        return when (this) {
            PermissionOptionKind.ALLOW_ONCE -> PermissionKind.ALLOW_ONCE
            PermissionOptionKind.ALLOW_ALWAYS -> PermissionKind.ALLOW_ALWAYS
            PermissionOptionKind.REJECT_ONCE -> PermissionKind.REJECT_ONCE
            PermissionOptionKind.REJECT_ALWAYS -> PermissionKind.REJECT_ALWAYS
        }
    }

    companion object {
        const val CANCELLED_OUTCOME = "__cancelled__"
        private const val PERMISSION_TIMEOUT_MS = 5 * 60 * 1000L
    }
}
