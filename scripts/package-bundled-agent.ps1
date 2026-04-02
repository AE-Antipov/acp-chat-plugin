param(
    [Parameter(Mandatory = $true)]
    [string]$AgentId,

    [Parameter(Mandatory = $true)]
    [string]$Version,

    [Parameter(Mandatory = $true)]
    [ValidateSet("windows", "macos")]
    [string]$Os,

    [Parameter(Mandatory = $true)]
    [ValidateSet("x64", "aarch64")]
    [string]$Arch,

    [Parameter(Mandatory = $true)]
    [string]$SourceBinary,

    [Parameter(Mandatory = $true)]
    [string]$OutputDir
)

$ErrorActionPreference = "Stop"

function Get-Sha256([string]$Path) {
    return (Get-FileHash -Path $Path -Algorithm SHA256).Hash.ToLowerInvariant()
}

$binaryName = if ($AgentId -eq "claude-acp") { "claude-acp" } else { "codex-acp" }
$archiveName = "$binaryName-$Version-$Os-$Arch.zip"
$stageDir = Join-Path $OutputDir "$binaryName-$Os-$Arch-stage"
$archivePath = Join-Path $OutputDir $archiveName

if (Test-Path $stageDir) {
    Remove-Item -Recurse -Force $stageDir
}
New-Item -ItemType Directory -Path $stageDir | Out-Null

if ($Os -eq "windows") {
    $destBinary = Join-Path $stageDir "$binaryName.exe"
} else {
    $binDir = Join-Path $stageDir "bin"
    New-Item -ItemType Directory -Path $binDir | Out-Null
    $destBinary = Join-Path $binDir $binaryName
}

Copy-Item -Path $SourceBinary -Destination $destBinary -Force

if ($Os -ne "windows") {
    chmod +x $destBinary
}

if (Test-Path $archivePath) {
    Remove-Item -Force $archivePath
}

Compress-Archive -Path (Join-Path $stageDir "*") -DestinationPath $archivePath

$executablePath = if ($Os -eq "windows") {
    "$binaryName.exe"
} else {
    "bin/$binaryName"
}

$metadata = [ordered]@{
    agentId = $AgentId
    version = $Version
    os = $Os
    arch = $Arch
    archiveResource = $archiveName
    executablePath = $executablePath
    args = @()
    sha256 = (Get-Sha256 $archivePath)
}

$metadata | ConvertTo-Json -Depth 4
