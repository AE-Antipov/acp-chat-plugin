Place production agent archives and `manifest.json` in this directory before building a distributable plugin.

Expected files:
- `manifest.json`
- one zip per bundled runtime referenced by the manifest

The Gradle production build copies this directory into plugin resources under `agents/` and fails if the manifest or any referenced archive is missing.

To generate real archives on native Windows/macOS runners, use [.github/workflows/build-bundled-agents.yml](/C:/Users/user/Documents/CodingProjects/acp-chat-plugin/.github/workflows/build-bundled-agents.yml).
That workflow:
- builds `claude-acp` from `agentclientprotocol/claude-agent-acp`
- builds `codex-acp` from `zed-industries/codex-acp`
- zips each platform artifact
- computes SHA-256
- writes a production `manifest.json`

For local builds, use [build-bundled-agents-local.ps1](/C:/Users/user/Documents/CodingProjects/acp-chat-plugin/scripts/build-bundled-agents-local.ps1).
On Windows it automates the Windows x64 build and prints the exact macOS Intel / Apple Silicon commands you need to run on Macs.

On macOS, use [build-bundled-agents-local-macos.sh](/C:/Users/user/Documents/CodingProjects/acp-chat-plugin/scripts/build-bundled-agents-local-macos.sh).
It builds the native macOS arch you run it on, packages the archives, and writes metadata json files for manifest generation.

Example `manifest.json`:

```json
{
  "schemaVersion": 1,
  "runtimes": [
    {
      "agentId": "claude-acp",
      "version": "1.0.0",
      "os": "windows",
      "arch": "x64",
      "archiveResource": "agents/claude-acp-1.0.0-windows-x64.zip",
      "executablePath": "claude-acp.exe",
      "args": [],
      "sha256": "<sha256>"
    },
    {
      "agentId": "codex-acp",
      "version": "1.0.0",
      "os": "macos",
      "arch": "aarch64",
      "archiveResource": "agents/codex-acp-1.0.0-macos-aarch64.zip",
      "executablePath": "bin/codex-acp",
      "args": [],
      "sha256": "<sha256>"
    }
  ]
}
```

Supported platform keys:
- `os`: `windows`, `macos`
- `arch`: `x64`, `aarch64`
