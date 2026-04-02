param(
    [string]$ClaudeVersion = "0.24.2",
    [string]$CodexVersion = "0.10.0",
    [string]$WorkRoot = ".work",
    [string]$OutputRoot = "build-out",
    [string]$BundledAgentsDir = "bundled-agents",
    [switch]$WindowsOnly,
    [switch]$PrintMacosInstructionsOnly
)

$ErrorActionPreference = "Stop"
$runningOnWindows = [System.Runtime.InteropServices.RuntimeInformation]::IsOSPlatform(
    [System.Runtime.InteropServices.OSPlatform]::Windows
)
$repoRoot = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot ".."))
$packageScript = Join-Path $repoRoot "scripts\package-bundled-agent.ps1"
$manifestScript = Join-Path $repoRoot "scripts\write-bundled-manifest.ps1"

$WorkRoot = [System.IO.Path]::GetFullPath((Join-Path $repoRoot $WorkRoot))
$OutputRoot = [System.IO.Path]::GetFullPath((Join-Path $repoRoot $OutputRoot))
$BundledAgentsDir = [System.IO.Path]::GetFullPath((Join-Path $repoRoot $BundledAgentsDir))

function Ensure-Command([string]$Command, [string]$Hint) {
    $resolved = Get-Command $Command -ErrorAction SilentlyContinue
    if (-not $resolved) {
        throw "Required command '$Command' was not found. $Hint"
    }
}

function Run-Cmd([string]$Command, [string]$WorkingDirectory) {
    Push-Location $WorkingDirectory
    try {
        cmd /c $Command
        if ($LASTEXITCODE -ne 0) {
            throw "Command failed with exit code ${LASTEXITCODE}: $Command"
        }
    } finally {
        Pop-Location
    }
}

function Run-Native([scriptblock]$Action, [string]$Description) {
    Write-Host "==> $Description"
    & $Action
}

function Build-WindowsArtifacts(
    [string]$ClaudeVersion,
    [string]$CodexVersion,
    [string]$WorkRoot,
    [string]$OutputRoot,
    [string]$BundledAgentsDir
) {
    Ensure-Command "git" "Install Git."
    Ensure-Command "node" "Install Node.js 22+."
    Ensure-Command "cargo" "Install Rust toolchain."

    $metadataDir = Join-Path $OutputRoot "metadata"
    New-Item -ItemType Directory -Force -Path $WorkRoot,$OutputRoot,$metadataDir,$BundledAgentsDir | Out-Null

    $claudeRepo = Join-Path $WorkRoot "claude-agent-acp"
    $codexRepo = Join-Path $WorkRoot "codex-acp"
    $claudeVersionTag = "v$ClaudeVersion"
    $codexVersionTag = "v$CodexVersion"

    if (-not (Test-Path $claudeRepo)) {
        Run-Native {
            git clone --depth 1 --branch $claudeVersionTag https://github.com/agentclientprotocol/claude-agent-acp.git $claudeRepo
        } "Cloning Claude ACP $claudeVersionTag"
    }

    if (-not (Test-Path $codexRepo)) {
        Run-Native {
            git clone --depth 1 --branch $codexVersionTag https://github.com/zed-industries/codex-acp.git $codexRepo
        } "Cloning Codex ACP $codexVersionTag"
    }

    $claudeBinary = Join-Path $OutputRoot "claude-acp.exe"
    $codexBinary = Join-Path $OutputRoot "codex-acp.exe"

    Run-Native {
        Run-Cmd "npm ci" $claudeRepo
        Run-Cmd "npm run build" $claudeRepo
        Run-Cmd "npm install --no-save @yao-pkg/pkg" $claudeRepo
        Run-Cmd ".\node_modules\.bin\pkg.cmd package.json --targets node22-win-x64 --output $($claudeBinary -replace '\\','\\')" $claudeRepo
    } "Building Claude ACP standalone binary for Windows x64"

    Run-Native {
        Push-Location $codexRepo
        try {
            cargo build --release --locked
            if ($LASTEXITCODE -ne 0) {
                throw "cargo build failed with exit code $LASTEXITCODE"
            }
        } finally {
            Pop-Location
        }
        Copy-Item (Join-Path $codexRepo "target\release\codex-acp.exe") $codexBinary -Force
    } "Building Codex ACP standalone binary for Windows x64"

    Run-Native {
        & $packageScript `
            -AgentId "claude-acp" `
            -Version $ClaudeVersion `
            -Os "windows" `
            -Arch "x64" `
            -SourceBinary $claudeBinary `
            -OutputDir $BundledAgentsDir | Out-File (Join-Path $metadataDir "claude-windows-x64.json") -Encoding utf8
    } "Packaging Claude ACP Windows archive"

    Run-Native {
        & $packageScript `
            -AgentId "codex-acp" `
            -Version $CodexVersion `
            -Os "windows" `
            -Arch "x64" `
            -SourceBinary $codexBinary `
            -OutputDir $BundledAgentsDir | Out-File (Join-Path $metadataDir "codex-windows-x64.json") -Encoding utf8
    } "Packaging Codex ACP Windows archive"
}

function Show-MacosInstructions(
    [string]$ClaudeVersion,
    [string]$CodexVersion,
    [string]$BundledAgentsDir,
    [string]$OutputRoot
) {
    $metadataDir = Join-Path $OutputRoot "metadata"
    $text = @"
Run these commands on native macOS machines from the plugin repo root.

macOS Intel (x64):
git clone --depth 1 --branch v$ClaudeVersion https://github.com/agentclientprotocol/claude-agent-acp.git .work/claude-agent-acp-macos-x64
git clone --depth 1 --branch v$CodexVersion https://github.com/zed-industries/codex-acp.git .work/codex-acp-macos-x64
cd .work/claude-agent-acp-macos-x64
npm ci
npm run build
npm install --no-save pkg
npm install --no-save @yao-pkg/pkg
./node_modules/.bin/pkg package.json --targets node22-macos-x64 --output ../../build-out/claude-acp
cd ../codex-acp-macos-x64
cargo build --release --locked
cp target/release/codex-acp ../../build-out/codex-acp
cd ../..
pwsh $packageScript -AgentId claude-acp -Version $ClaudeVersion -Os macos -Arch x64 -SourceBinary build-out/claude-acp -OutputDir $BundledAgentsDir | Out-File $metadataDir/claude-macos-x64.json -Encoding utf8
pwsh $packageScript -AgentId codex-acp -Version $CodexVersion -Os macos -Arch x64 -SourceBinary build-out/codex-acp -OutputDir $BundledAgentsDir | Out-File $metadataDir/codex-macos-x64.json -Encoding utf8

macOS Apple Silicon (aarch64):
git clone --depth 1 --branch v$ClaudeVersion https://github.com/agentclientprotocol/claude-agent-acp.git .work/claude-agent-acp-macos-arm64
git clone --depth 1 --branch v$CodexVersion https://github.com/zed-industries/codex-acp.git .work/codex-acp-macos-arm64
cd .work/claude-agent-acp-macos-arm64
npm ci
npm run build
npm install --no-save pkg
npm install --no-save @yao-pkg/pkg
./node_modules/.bin/pkg package.json --targets node22-macos-arm64 --output ../../build-out/claude-acp
cd ../codex-acp-macos-arm64
cargo build --release --locked
cp target/release/codex-acp ../../build-out/codex-acp
cd ../..
pwsh $packageScript -AgentId claude-acp -Version $ClaudeVersion -Os macos -Arch aarch64 -SourceBinary build-out/claude-acp -OutputDir $BundledAgentsDir | Out-File $metadataDir/claude-macos-aarch64.json -Encoding utf8
pwsh $packageScript -AgentId codex-acp -Version $CodexVersion -Os macos -Arch aarch64 -SourceBinary build-out/codex-acp -OutputDir $BundledAgentsDir | Out-File $metadataDir/codex-macos-aarch64.json -Encoding utf8

After collecting all six metadata files on one machine:
pwsh $manifestScript -MetadataDir $metadataDir -ManifestPath $BundledAgentsDir/manifest.json
./gradlew buildPlugin -PproductionBuild=true
"@

    Write-Host ""
    Write-Host $text
}

if ($PrintMacosInstructionsOnly) {
    Show-MacosInstructions -ClaudeVersion $ClaudeVersion -CodexVersion $CodexVersion -BundledAgentsDir $BundledAgentsDir -OutputRoot $OutputRoot
    exit 0
}

if ($runningOnWindows) {
    Build-WindowsArtifacts -ClaudeVersion $ClaudeVersion -CodexVersion $CodexVersion -WorkRoot $WorkRoot -OutputRoot $OutputRoot -BundledAgentsDir $BundledAgentsDir
    Show-MacosInstructions -ClaudeVersion $ClaudeVersion -CodexVersion $CodexVersion -BundledAgentsDir $BundledAgentsDir -OutputRoot $OutputRoot

    if (-not $WindowsOnly) {
        Write-Host ""
        Write-Host "Windows artifacts are ready. Run the printed macOS commands on Intel and Apple Silicon Macs, copy the resulting metadata files into $OutputRoot\metadata, then run:"
        Write-Host "pwsh ./scripts/write-bundled-manifest.ps1 -MetadataDir $OutputRoot\metadata -ManifestPath $BundledAgentsDir\manifest.json"
    }
} else {
    Write-Host "This orchestrator only automates the Windows side."
    Show-MacosInstructions -ClaudeVersion $ClaudeVersion -CodexVersion $CodexVersion -BundledAgentsDir $BundledAgentsDir -OutputRoot $OutputRoot
}
