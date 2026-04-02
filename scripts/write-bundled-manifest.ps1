param(
    [Parameter(Mandatory = $true)]
    [string]$MetadataDir,

    [Parameter(Mandatory = $true)]
    [string]$ManifestPath
)

$ErrorActionPreference = "Stop"

$items = Get-ChildItem -Path $MetadataDir -Filter *.json | Sort-Object Name
if ($items.Count -eq 0) {
    throw "No metadata json files found in $MetadataDir"
}

$runtimes = foreach ($item in $items) {
    Get-Content $item.FullName -Raw | ConvertFrom-Json
}

$manifest = [ordered]@{
    schemaVersion = 1
    runtimes = $runtimes
}

$json = $manifest | ConvertTo-Json -Depth 6
[System.IO.File]::WriteAllText($ManifestPath, $json + [Environment]::NewLine, [System.Text.UTF8Encoding]::new($false))
