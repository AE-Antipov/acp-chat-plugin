# AGENTS.md

> Instructions for AI coding agents working on this project.
> This file is automatically read by Claude Code, Codex, Copilot, and other ACP-compatible agents.

---

## Project Overview

This is an **IntelliJ Platform plugin** (Kotlin, Gradle) that adds Agent Client Protocol (ACP) chat support to JetBrains IDEs (IntelliJ IDEA, PyCharm, WebStorm, GoLand, etc.). It allows users to connect external AI coding agents (Claude Code, Codex, Gemini CLI, and others) directly inside the IDE via a chat panel.

**Target platform**: IntelliJ Platform 2024.1+ (build 241+)
**Language**: Kotlin 1.9+ with coroutines
**Build system**: Gradle with `gradle-intellij-plugin`
**Protocol**: Agent Client Protocol (ACP) — https://agentclientprotocol.com
**SDK**: Kotlin ACP SDK — https://github.com/agentclientprotocol/kotlin-sdk

---

## Architecture

The plugin follows a strict 4-layer architecture. Every file belongs to exactly one layer. Do not create cross-layer dependencies that skip a layer.

```
Layer 1: process/    — Agent Process Manager (spawn, lifecycle, discovery)
Layer 2: session/    — Session/Thread Controller (state machine, streaming, tool calls)
Layer 3: ui/         — Chat UI Panel (tool windows, message rendering, input)
Layer 4: bridge/     — IDE Integration Bridge (file system, editor, PSI, workspace)
         debug/      — Debug tools (ACP log viewer)
```

**Dependency direction**: UI → Session → Process. Bridge is used by Session (callbacks) and UI (mention resolution). Never import `ui/` from `session/` or `process/`.

### Reference implementation

This architecture mirrors Zed IDE's ACP implementation. When making design decisions, consult these reference files from `https://github.com/zed-industries/zed`:

| Layer | Zed reference file | Our equivalent |
|-------|-------------------|----------------|
| Process | `crates/agent_servers/src/acp.rs` | `process/AgentProcessManager.kt` |
| Session | `crates/acp_thread/src/acp_thread.rs` | `session/AcpThread.kt` |
| Session | `crates/acp_thread/src/connection.rs` | `session/AcpSessionController.kt` |
| UI | `crates/agent_ui/src/acp/thread_view.rs` | `ui/MessageListView.kt` |
| UI | `crates/agent_ui/src/agent_panel.rs` | `ui/AcpChatPanel.kt` |
| Bridge | `crates/acp_thread/src/mention.rs` | `bridge/MentionResolver.kt` |
| Debug | `crates/acp_tools/` | `debug/AcpLogPanel.kt` |

---

## Critical Rules

### Threading (violations cause deadlocks and freezes)

```
RULE: Never perform I/O or long operations on the EDT (Event Dispatch Thread).
RULE: Never update Swing UI from a background thread.
RULE: Never access PSI or VirtualFileSystem outside ReadAction/WriteAction.
```

Correct patterns:

```kotlin
// ACP I/O — always on background coroutine
withContext(Dispatchers.IO) {
    client.prompt(sessionId, request)
}

// UI updates — always on EDT
ApplicationManager.getApplication().invokeLater {
    messageList.updateMessages(thread.messages)
}
// Or with coroutines:
withContext(Dispatchers.Swing) {
    messageList.updateMessages(thread.messages)
}

// Reading files/PSI — always inside ReadAction
ReadAction.compute<String, Throwable> {
    virtualFile.contentsToByteArray().toString(Charsets.UTF_8)
}

// Writing files — always inside WriteCommandAction
WriteCommandAction.runWriteCommandAction(project) {
    document.setText(newContent)
}

// Reading PSI indexes — always on background with ReadAction
ReadAction.nonBlocking<List<PsiFile>> {
    FilenameIndex.getFilesByName(project, name, GlobalSearchScope.projectScope(project)).toList()
}.executeSynchronously()
```

### Disposable lifecycle (violations cause memory leaks)

Every component that holds resources (coroutine scopes, process handles, listeners) MUST implement `Disposable` and register with a parent:

```kotlin
class MyComponent(private val parentDisposable: Disposable) : Disposable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    init {
        Disposer.register(parentDisposable, this)
    }

    override fun dispose() {
        scope.cancel()
    }
}
```

Disposal hierarchy:
- `Application` → `AcpPluginService` → `AgentProcessManager`
- `Project` → `AcpToolWindow` → `AcpChatPanel` → `AcpSessionController` → `AcpThread`

Kill agent processes in `dispose()`. Cancel all coroutine scopes in `dispose()`. Remove all listeners in `dispose()`.

### Error handling

Never let exceptions from agent communication crash the IDE. Catch at layer boundaries:

```kotlin
// In session layer — catch protocol errors
try {
    val response = client.prompt(sessionId, request)
} catch (e: AcpProtocolException) {
    thread.addMessage(ChatMessage.System("Agent error: ${e.message}"))
    logger.warn("ACP protocol error", e)
} catch (e: IOException) {
    thread.updateState(ThreadState.Disconnected)
    logger.warn("Agent process died", e)
}
```

Always show user-friendly messages in the chat panel. Log technical details to the IDE log and ACP debug panel.

---

## IntelliJ Platform Conventions

### Services

```kotlin
// Application-level service (singleton for entire IDE)
@Service(Service.Level.APP)
class AcpPluginService : Disposable {
    companion object {
        fun getInstance(): AcpPluginService =
            ApplicationManager.getApplication().getService(AcpPluginService::class.java)
    }
}

// Project-level service (one per open project)
@Service(Service.Level.PROJECT)
class AcpProjectService(private val project: Project) : Disposable {
    companion object {
        fun getInstance(project: Project): AcpProjectService =
            project.getService(AcpProjectService::class.java)
    }
}
```

Register in `plugin.xml`:
```xml
<applicationService serviceImplementation="...AcpPluginService"/>
<projectService serviceImplementation="...AcpProjectService"/>
```

### Tool Windows

```kotlin
class AcpToolWindowFactory : ToolWindowFactory {
    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        val panel = AcpChatPanel(project, toolWindow.disposable)
        val content = ContentFactory.getInstance().createContent(panel, "", false)
        toolWindow.contentManager.addContent(content)
    }

    // Only show when a project is open
    override fun shouldBeAvailable(project: Project): Boolean = true
}
```

### UI Components

Always use IntelliJ platform components, never raw Swing:

| Need | Use | Not |
|------|-----|-----|
| Panel | `JBPanel` | `JPanel` |
| List | `JBList` | `JList` |
| Scroll pane | `JBScrollPane` | `JScrollPane` |
| Text input | `EditorTextField` | `JTextField` |
| Label | `JBLabel` | `JLabel` |
| Separator | `JSeparator` with `JBUI.Borders` | custom painting |
| Colors | `JBColor` | hardcoded `Color(...)` |
| Fonts | `JBUI.Fonts` | hardcoded `Font(...)` |
| Borders/insets | `JBUI.Borders`, `JBUI.insets()` | hardcoded `EmptyBorder(...)` |
| Icons | `AllIcons.*` or custom 16×16 SVG | PNG icons |
| Notifications | `NotificationGroupManager` | `JOptionPane` |
| Progress | `ProgressManager.getInstance()` | custom spinners |

For markdown rendering in assistant messages, prefer `JBCefBrowser` (JCEF-based) with a simple HTML template. Fallback to `JEditorPane` with `HTMLEditorKit` if JCEF is unavailable.

### Sizing and layout

```kotlin
// Always use JBUI.scale() for pixel values (handles HiDPI)
panel.preferredSize = Dimension(JBUI.scale(400), JBUI.scale(600))
panel.border = JBUI.Borders.empty(8, 12)

// Use IntelliJ's layout DSL when possible
panel {
    row("Agent:") {
        comboBox(agents)
    }
    row {
        scrollPane(messageList).resizableColumn().align(AlignX.FILL)
    }
}
```

---

## Kotlin Conventions

### Coroutines

Use structured concurrency. Every coroutine scope is tied to a `Disposable`:

```kotlin
// Create scope tied to component lifecycle
private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

// Launch work
scope.launch {
    // background work
    val result = fetchData()
    // switch to EDT for UI
    withContext(Dispatchers.Swing) {
        updateUI(result)
    }
}

// Cancel in dispose()
override fun dispose() {
    scope.cancel()
}
```

Never use `GlobalScope`. Never use `runBlocking` on EDT.

### State management

Use `StateFlow` for observable state consumed by UI:

```kotlin
class AcpThread {
    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    private val _state = MutableStateFlow(ThreadState.Idle)
    val state: StateFlow<ThreadState> = _state.asStateFlow()

    fun addMessage(message: ChatMessage) {
        _messages.update { it + message }
    }
}

// In UI — collect on EDT
scope.launch {
    thread.messages.collect { messages ->
        withContext(Dispatchers.Swing) {
            messageListView.setMessages(messages)
        }
    }
}
```

### Sealed classes and data classes

Use sealed classes for message types, events, and state enums. Use data classes for pure data:

```kotlin
// Prefer sealed class over enum when variants carry different data
sealed class ThreadState {
    object Idle : ThreadState()
    object Connecting : ThreadState()
    data class Streaming(val tokensSoFar: Int) : ThreadState()
    data class Error(val message: String, val cause: Throwable?) : ThreadState()
}
```

### Logging

Use IntelliJ's logger, not `println` or `System.out`:

```kotlin
private val logger = Logger.getInstance(MyClass::class.java)

logger.info("Session created: $sessionId")
logger.warn("Agent stderr: $line")
logger.error("Failed to initialize agent", exception)
```

---

## ACP Protocol Integration

### SDK usage pattern

```kotlin
// 1. Spawn agent process
val process = ProcessBuilder(descriptor.command, *descriptor.args.toTypedArray())
    .apply { environment().putAll(descriptor.env) }
    .redirectErrorStream(false)
    .start()

// 2. Create SDK transport + client
val transport = StdioTransport(process.inputStream, process.outputStream)
val client = Client(transport, myClientSupport)

// 3. Initialize (negotiate capabilities)
val initResult = client.initialize()
// Check initResult.protocolVersion >= V1

// 4. Create session
val sessionId = client.newSession(NewSessionRequest(...))

// 5. Send prompt (streaming)
client.prompt(sessionId, PromptRequest(
    messages = listOf(
        Message(role = "user", content = listOf(
            ContentPart.Text(userMessage)
        ))
    )
)) { update ->
    // Handle streaming updates
    messageAccumulator.onUpdate(update)
}
```

### Client callbacks

Implement `ClientSupport` (or equivalent SDK interface) to handle agent requests:

```kotlin
class IdeClientSupport(
    private val fsBridge: IdeFileSystemBridge,
    private val toolHandler: ToolCallHandler
) : ClientSupport {

    override suspend fun onReadFile(path: String): String {
        return fsBridge.readTextFile(path)
    }

    override suspend fun onWriteFile(path: String, content: String) {
        fsBridge.writeTextFile(path, content)
    }

    override suspend fun onPermissionRequest(request: PermissionRequest): PermissionResponse {
        return toolHandler.requestPermission(request)
    }
}
```

### Stderr monitoring

Always read agent stderr on a background thread for diagnostics:

```kotlin
scope.launch(Dispatchers.IO) {
    process.errorStream.bufferedReader().useLines { lines ->
        lines.forEach { line ->
            logger.warn("Agent stderr: $line")
            acpLogPanel.appendStderr(line)
        }
    }
}
```

---

## Testing

### Unit tests

Test session state machine and message accumulator without a real agent:

```kotlin
class AcpThreadTest {
    @Test
    fun `message queue sends after current turn completes`() {
        val thread = AcpThread()
        thread.addMessage(ChatMessage.User("first", emptyList(), Instant.now()))
        thread.updateState(ThreadState.Streaming(0))

        // Queue second message while streaming
        thread.queueMessage("second")

        // Complete turn
        thread.updateState(ThreadState.Idle)

        // Verify queued message was sent
        assertEquals(2, thread.messages.value.filterIsInstance<ChatMessage.User>().size)
    }
}
```

### Integration tests

Use `HeavyPlatformTestCase` or `BasePlatformTestCase` for tests that need IntelliJ platform:

```kotlin
class IdeFileSystemBridgeTest : BasePlatformTestCase() {
    fun `test readTextFile resolves project relative path`() {
        val file = myFixture.addFileToProject("src/Main.kt", "fun main() {}")
        val bridge = IdeFileSystemBridge(project)
        val content = bridge.readTextFile("src/Main.kt")
        assertEquals("fun main() {}", content)
    }
}
```

### Manual testing

To test with a real agent locally:
1. Install an ACP agent: `npm install -g @anthropic-ai/claude-code`
2. Run IDE with plugin: `./gradlew runIde`
3. Open a project, open ACP Agent tool window
4. Select agent, start new thread, send a prompt
5. Check `ACP Logs` panel for raw JSON-RPC traffic

---

## Build and Run

```bash
# Build plugin
./gradlew build

# Run IDE with plugin loaded (for testing)
./gradlew runIde

# Run tests
./gradlew test

# Build distributable plugin zip
./gradlew buildPlugin
# Output: build/distributions/plugin-name-version.zip

# Verify plugin compatibility
./gradlew verifyPlugin
```

### Gradle plugin configuration

```kotlin
// build.gradle.kts
intellij {
    version.set("2024.1")           // Target platform version
    type.set("IC")                   // IC = Community, IU = Ultimate
    plugins.set(listOf("git4idea"))  // Required for git integration
}

tasks {
    patchPluginXml {
        sinceBuild.set("241")        // 2024.1+
        untilBuild.set("261.*")      // Up to 2026.1.x
    }
}
```

---

## File Naming Conventions

| Type | Pattern | Example |
|------|---------|---------|
| Service | `*Service.kt` | `AcpPluginService.kt` |
| Tool window factory | `*ToolWindowFactory.kt` | `AcpToolWindowFactory.kt` |
| UI panel | `*Panel.kt` | `AcpChatPanel.kt` |
| Data class | descriptive noun | `AgentDescriptor.kt` |
| Handler | `*Handler.kt` | `ToolCallHandler.kt` |
| Bridge/adapter | `*Bridge.kt` | `IdeFileSystemBridge.kt` |
| Test | `*Test.kt` | `AcpThreadTest.kt` |

---

## Common Mistakes to Avoid

1. **Blocking EDT with `runBlocking`** — causes IDE freeze. Use `launch` + `withContext(Dispatchers.Swing)` instead.

2. **Accessing `PsiFile` outside `ReadAction`** — causes `PsiInvalidElementAccessException`. Always wrap in `ReadAction.compute{}`.

3. **Modifying `Document` outside `WriteCommandAction`** — causes assertion errors. Always use `WriteCommandAction.runWriteCommandAction()`.

4. **Using `GlobalScope`** — causes coroutine leaks. Tie scopes to `Disposable` lifecycle.

5. **Hardcoding colors/sizes** — breaks dark theme and HiDPI. Use `JBColor`, `JBUI.scale()`, `JBUI.Fonts`.

6. **Catching `Throwable` or `Exception` broadly** — swallows `ProcessCanceledException` which IntelliJ uses for cancellation. Always rethrow `ProcessCanceledException`:
   ```kotlin
   try { ... }
   catch (e: ProcessCanceledException) { throw e }
   catch (e: Exception) { logger.error("...", e) }
   ```

7. **Creating UI components on background threads** — Swing is single-threaded. All component creation and mutation must happen on EDT.

8. **Forgetting `Disposer.register()`** — causes resource leaks. Every `Disposable` must have a parent.

9. **Using `java.io.File` instead of `VirtualFile`** — breaks remote development and file events. Always use IntelliJ's VFS.

10. **Shading/bundling Kotlin stdlib** — IntelliJ provides Kotlin stdlib. Bundling it causes classloader conflicts. Exclude it from your plugin distribution.

---

## Useful IntelliJ Platform APIs

```kotlin
// Get project base path
project.basePath

// Find file by path
LocalFileSystem.getInstance().findFileByPath(absolutePath)

// Find file relative to project
project.guessProjectDir()?.findFileByRelativePath(relativePath)

// Open file in editor
FileEditorManager.getInstance(project).openFile(virtualFile, true)

// Get current editor
FileEditorManager.getInstance(project).selectedTextEditor

// Search files by name
FilenameIndex.getFilesByName(project, name, GlobalSearchScope.projectScope(project))

// Search symbols
PsiShortNamesCache.getInstance(project).getMethodsByName(name, scope)

// Show notification
NotificationGroupManager.getInstance()
    .getNotificationGroup("ACP Agent")
    .createNotification("Title", "Content", NotificationType.INFORMATION)
    .notify(project)

// Run background task with progress
ProgressManager.getInstance().run(object : Task.Backgroundable(project, "Connecting to agent...") {
    override fun run(indicator: ProgressIndicator) {
        indicator.isIndeterminate = true
        // do work
    }
})

// Application message bus (subscribe to IDE events)
project.messageBus.connect(disposable).subscribe(FileEditorManagerListener.FILE_EDITOR_MANAGER, listener)
```

---

## When in Doubt

- Check JetBrains Plugin SDK docs: https://plugins.jetbrains.com/docs/intellij/
- Check IntelliJ Platform source: https://github.com/JetBrains/intellij-community
- Check ACP protocol spec: https://agentclientprotocol.com/protocol/schema
- Check Kotlin SDK examples: https://github.com/agentclientprotocol/kotlin-sdk
- Check Zed's ACP implementation: https://github.com/zed-industries/zed/tree/main/crates/acp_thread
- Check JetBrains ACP docs: https://www.jetbrains.com/help/ai-assistant/acp.html
