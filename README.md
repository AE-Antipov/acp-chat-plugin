# ACP Chat Plugin for JetBrains IDEs

An IntelliJ IDEA plugin that connects to local AI coding agents via the **Agent Client Protocol (ACP)** — the open standard for editor ↔ agent communication.

## What is ACP?

The [Agent Client Protocol](https://agentclientprotocol.com/) standardizes communication between code editors and AI coding agents using JSON-RPC 2.0 over stdio. It works similarly to LSP but for AI agents — any ACP-compatible agent works with any ACP-compatible editor.

## Supported Agents

| Agent | Command | Status |
|-------|---------|--------|
| [OpenCode](https://opencode.ai) | `opencode acp` | ✅ Primary |
| [Claude Code](https://docs.anthropic.com/en/docs/claude-code) | `npx -y @agentclientprotocol/claude-agent-acp` | ✅ |
| [Codex (OpenAI)](https://github.com/zed-industries/codex-acp) | `npx -y @zed-industries/codex-acp` | ✅ |
| [Gemini CLI](https://github.com/google-gemini/gemini-cli) | `gemini --experimental-acp` | ✅ |

## Features

- **Right sidebar chat panel** — like JetBrains AI Assistant
- **Connect/disconnect agents** from the toolbar menu
- **Session management** — multiple conversations, session history
- **File attachments** — attach project files as context
- **Agent switching** — swap between connected agents
- **Streaming responses** — real-time token streaming
- **Tool call display** — see what the agent is doing
- **File system handling** — responds to agent `fs/read_text_file` / `fs/write_text_file` requests
- **Session history** — persistent snapshots with previews
- **Tool call approval dialogs** — interactive permission requests
- **MCP server forwarding** — Model Context Protocol integration
- **Authentication handling** — terminal login for Claude Code
- **Real-time ACP log viewer** — debug JSON-RPC traffic in non-production builds

## Architecture

The plugin follows a strict 4-layer architecture with clear separation of concerns:

```
Layer 1: process/    – Agent Process Manager (spawn, lifecycle, discovery)
Layer 2: session/    – Session/Thread Controller (state machine, streaming, tool calls)
Layer 3: ui/         – Chat UI Panel (tool windows, message rendering, input)
Layer 4: bridge/     – IDE Integration Bridge (file system, editor, PSI, workspace)
         debug/      – Debug tools (ACP log viewer)
```

**Dependency direction**: UI → Session → Process. Bridge is used by Session (callbacks) and UI (mention resolution).

```
┌─────────────────────────────────────────┐
│              AcpChatPanel (UI)          │
│  ┌─────────────────────────────────┐    │
│  │      MessageListView            │    │
│  │  (scrollable message bubbles)   │    │
│  ├─────────────────────────────────┤    │
│  │      ChatInputEditor            │    │
│  │  [text area] [▶] [🤖 Agent ▾]  │    │
│  └─────────────────────────────────┘    │
└─────────────────┬───────────────────────┘
                  │
         ┌────────▼────────┐
         │ AcpSessionController │  (session state machine)
         └────────┬────────┘
                  │
        ┌─────────▼─────────┐
        │ AgentProcessManager│  (subprocess lifecycle)
        └─────────┬─────────┘
                  │
          ┌───────▼───────┐
          │   ACP Client  │  (Kotlin SDK)
          └───────┬───────┘
                  │
        ┌─────────▼─────────┐
        │  StdioTransport   │  (JSON-RPC over stdio)
        └─────────┬─────────┘
                  │ stdin/stdout
          ┌───────▼───────┐
          │  Agent Process │  (e.g. `npx -y @agentclientprotocol/claude-agent-acp`)
          └───────────────┘
```

**Bridge layer** provides IDE integration:
- `IdeFileSystemBridge` – file read/write operations
- `MentionResolver` – file/editor mention resolution  
- `EditorApplier` – apply code edits to open editors
- `McpServerForwarder` – Model Context Protocol integration

**Optional IDE integrations**:
- Java symbol mention resolution is loaded only when the host IDE provides `com.intellij.modules.java`
- Git branch detection is loaded only when the host IDE provides `Git4Idea`
- The base plugin remains installable in RustRover, GoLand, WebStorm, PyCharm, and IntelliJ IDEA without extra dependency prompts

## Protocol Flow

Uses the official Kotlin ACP SDK (`com.agentclientprotocol:acp-jvm:0.16.6`) for protocol handling:

```
Client (Plugin)              Agent (e.g. Claude Code)
     │                              │
     │── initialize ───────────────>│
     │<─ InitializeResponse ────────│
     │                              │
     │── session/new ──────────────>│
     │<─ NewSessionResult ──────────│
     │                              │
     │── session/prompt ───────────>│
     │<─ session/update (thought) ──│
     │<─ session/update (message) ──│
     │                              │
     │    (agent reads a file)      │
     │<─ fs/read_text_file ─────────│
     │── FsReadTextFileResponse ───>│
     │                              │
     │<─ session/update (tool) ─────│
     │<─ session/update (message) ──│
     │<─ PromptResponse ────────────│
```

**Threading model**: All ACP I/O runs on background coroutines (`Dispatchers.IO`), UI updates on EDT (`Dispatchers.Swing`), file/PSI operations inside `ReadAction`/`WriteCommandAction`.

## Prerequisites

- **JDK 17+** (required for IntelliJ 2024.3+)
- **IntelliJ IDEA 2024.3+** (or any JetBrains IDE)
- One of the supported agents installed and on PATH

## Building

```bash
# Clone and build
./gradlew buildPlugin

# The distributable zip will be at:
# build/distributions/acp-chat-plugin-0.1.0.zip
```

### Windows

Use the Gradle wrapper batch file:

```powershell
.\gradlew buildPlugin -PproductionBuild=true
```

If `.\gradlew.bat` fails with `Could not find or load main class org.gradle.wrapper.GradleWrapperMain`, the repository is missing `gradle/wrapper/gradle-wrapper.jar`. Regenerate it once with Gradle 8.10:

```powershell
$gradleVersion = "8.10"
$zipPath = "$env:TEMP\gradle-$gradleVersion-bin.zip"
Invoke-WebRequest -Uri "https://services.gradle.org/distributions/gradle-$gradleVersion-bin.zip" -OutFile $zipPath

$extractPath = "$env:TEMP\gradle-$gradleVersion"
if (Test-Path $extractPath) { Remove-Item $extractPath -Recurse -Force }
Expand-Archive -Path $zipPath -DestinationPath $extractPath -Force

& "$extractPath\gradle-$gradleVersion\bin\gradle.bat" wrapper
```

After that:

```powershell
.\gradlew.bat test
.\gradlew.bat buildPlugin
```

### Production vs Debug Builds

The plugin supports two packaging modes:

- Default build: includes the `ACP Logs` debug tool window
- Production build: excludes the `ACP Logs` tool window from the packaged plugin

Default/debug build:

```bash
./gradlew buildPlugin
```

Production build:

```bash
./gradlew buildPlugin -PproductionBuild=true
```

On Windows:

```powershell
.\gradlew.bat buildPlugin -PproductionBuild=true
```

## Running in Development

```bash
# Launch a sandboxed IDE instance with the plugin loaded
./gradlew runIde
```

This starts a new IntelliJ IDEA instance with the plugin pre-installed.

## Installing in Your IDE

1. Build the plugin: `./gradlew buildPlugin`
2. Open your JetBrains IDE
3. Go to **Settings → Plugins → ⚙️ → Install Plugin from Disk...**
4. Select `build/distributions/acp-chat-plugin-0.1.0.zip`
5. Restart the IDE

### Distribution Notes

- The same plugin ZIP is used for both Windows and macOS testers
- IntelliJ Platform plugins are packaged as cross-platform ZIPs unless they bundle OS-specific binaries
- This project currently ships as a single ZIP that can be installed manually in compatible JetBrains IDEs
- Java-specific and Git-specific enhancements are optional at runtime, so unsupported IDEs should still install the base plugin cleanly

## Usage

1. Open a project in your IDE
2. Click the **ACP Chat** icon on the right sidebar
3. Click the **⋮** menu → **Connect Agent** → select an agent (e.g., OpenCode)
4. Wait for the connection to initialize
5. Type a message and press **Enter** to send
6. Use **📎** to attach project files as context
7. Use **Shift+Enter** for multi-line input

## Agent Installation

### OpenCode (standalone)
```bash
curl -fsSL https://opencode.ai/install | bash
# Verify:
opencode --version
```

### Claude Code (ACP wrapper)
```bash
npm install -g @agentclientprotocol/claude-agent-acp
# Verify:
npx -y @agentclientprotocol/claude-agent-acp --version
```

### Codex (OpenAI) (ACP wrapper)
```bash
npm install -g @zed-industries/codex-acp
# Verify:
npx -y @zed-industries/codex-acp --version
```

### Gemini CLI
```bash
npm install -g @google/gemini
# Verify:
gemini --version
```

**Note**: The plugin uses ACP wrapper packages for Claude Code and Codex, which handle authentication and protocol translation.

## Project Structure

```
src/main/kotlin/com/yourplugin/acp/
├── process/
│   ├── AgentDescriptor.kt     # Agent definitions & types
│   ├── AgentRegistry.kt       # Built-in + registry + custom agents
│   ├── AgentInstaller.kt      # Agent installation utilities
│   └── AgentProcessManager.kt # Subprocess lifecycle management
├── session/
│   ├── AcpSessionController.kt # Session state machine
│   ├── AcpThread.kt           # Thread state & message queue
│   ├── MessageAccumulator.kt  # Streaming message accumulation
│   ├── ToolCallHandler.kt     # Tool permission requests
│   ├── AuthHandler.kt         # Authentication flow handling
│   └── ThreadHistory.kt       # Session history persistence
├── ui/
│   ├── AcpToolWindowFactory.kt # Tool window registration
│   ├── AcpChatPanel.kt        # Root panel composition
│   ├── MessageListView.kt     # Scrollable message display
│   ├── ChatInputEditor.kt     # Input with agent/mode/model selection
│   ├── MessageRenderer.kt     # Message bubble rendering
│   ├── ThreadHistoryPanel.kt  # Session history UI
│   ├── AgentSelectorPanel.kt  # Agent selection dropdown
│   └── ToolApprovalDialog.kt  # Tool permission dialogs
├── bridge/
│   ├── IdeFileSystemBridge.kt # File read/write operations
│   ├── MentionResolver.kt     # File/editor mention resolution
│   ├── EditorApplier.kt       # Apply code edits to open editors
│   ├── McpServerForwarder.kt  # MCP server integration
│   └── WorkspaceContextProvider.kt # Project workspace info
└── debug/
    ├── AcpLogToolWindowFactory.kt # Log viewer tool window
    ├── AcpLogPanel.kt         # Real-time JSON-RPC log display
    └── AcpLogBus.kt           # Log event bus

src/main/kotlin/com/yourplugin/acp/
└── AcpPluginService.kt        # Application-level service
```

## Technical Details

- **ACP SDK**: Official Kotlin ACP SDK (`com.agentclientprotocol:acp-jvm:0.16.6`)
- **Coroutines**: Structured concurrency with scopes tied to `Disposable` lifecycle
- **Threading**: ACP I/O on `Dispatchers.IO`, UI on `Dispatchers.Swing`, PSI operations in `ReadAction`/`WriteCommandAction`
- **State Management**: `StateFlow` for observable UI state
- **Persistence**: `PersistentStateComponent` for agent registry and session history
- **UI Components**: IntelliJ platform components (`JBPanel`, `JBList`, `JBScrollPane`, etc.)
- **Error Handling**: Catch at layer boundaries with user-friendly messages
- **Optional Dependencies**: Java and Git integrations are registered through optional plugin descriptors, so the base plugin stays installable across JetBrains IDEs
- **Build Flavors**: `-PproductionBuild=true` removes the ACP Logs tool window from production ZIPs while keeping it available in development builds

For detailed architecture guidelines and coding conventions, see [AGENTS.md](AGENTS.md).

## License

Apache 2.0
