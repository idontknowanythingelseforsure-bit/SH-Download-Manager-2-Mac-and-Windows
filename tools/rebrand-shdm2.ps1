# Rebrands this Mister Download Manager checkout as "SH Download Manager 2".
#
# A fork of Mister Download Manager (GPL-3.0-or-later, Ahmed Nefzaoui). Run once from
# the repository root:
#
#   powershell -ExecutionPolicy Bypass -File tools\rebrand-shdm2.ps1
#
# It rewrites the identity strings only (display name, program names, data folder,
# registry/ProgID, native-messaging host, installer, extension). Feature code is left
# alone, so the fork behaves exactly like the release it came from.

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent (Split-Path -Parent $MyInvocation.MyCommand.Path)
Set-Location $root

# Only these trees hold identity strings. docs/, website/ and .github/ keep their
# upstream wording (they document the original project).
$targets = @("crates", "i18n", "extension", "tools", "Cargo.toml", "rust-toolchain.toml")

$textExtensions = @(
  ".rs", ".toml", ".tsv", ".json", ".js", ".mjs", ".html", ".css",
  ".ps1", ".py", ".iss", ".yml", ".yaml", ".txt", ".sh", ".bat", ".xml", ".md"
)

# Order matters: longest/most specific first, and the domain is protected so links that
# explain the (identical) interface keep working.
$pairs = @(
  @("misterdownloadmanager.com", "@@MDM_DOMAIN@@"),
  @("Mister Download Manager", "SH Download Manager 2"),
  @("MisterDownloadManager", "SHDownloadManager2"),
  @("misterdownloadmanager", "shdownloadmanager2"),
  @("MDM", "SHDM2"),
  @("@@MDM_DOMAIN@@", "misterdownloadmanager.com")
)

$changed = 0
$replacements = 0

$files = foreach ($t in $targets) {
  $p = Join-Path $root $t
  if (Test-Path $p -PathType Container) {
    Get-ChildItem $p -Recurse -File | Where-Object { $textExtensions -contains $_.Extension.ToLower() }
  } elseif (Test-Path $p) {
    Get-Item $p
  }
}

foreach ($file in $files) {
  if ($file.FullName -match "\\target\\" ) { continue }
  # Never rewrite this script or its notes: they quote the old names on purpose.
  if ($file.Name -in @("rebrand-shdm2.ps1", "rebrand-notes.md")) { continue }
  $bytes = [System.IO.File]::ReadAllBytes($file.FullName)
  $hasBom = $bytes.Length -ge 3 -and $bytes[0] -eq 0xEF -and $bytes[1] -eq 0xBB -and $bytes[2] -eq 0xBF
  $text = [System.Text.Encoding]::UTF8.GetString($bytes)
  if ($hasBom) { $text = $text.Substring(1) }

  $before = $text
  $locally = 0
  # Plain ordinal replacement, once per phrase, in the order above.
  $text = $text.Replace("misterdownloadmanager.com", "@@MDM_DOMAIN@@")
  $text = $text.Replace("Mister Download Manager", "SH Download Manager 2")
  $text = $text.Replace("MisterDownloadManager", "SHDownloadManager2")
  $text = $text.Replace("misterdownloadmanager", "shdownloadmanager2")
  # "MDM" as a word only (keeps MDM_DATA_DIR, mdm-crate, mdm.ico and other identifiers).
  $text = [regex]::Replace($text, '\bMDM\b', "SHDM2")
  $text = $text.Replace("@@MDM_DOMAIN@@", "misterdownloadmanager.com")

  if ($text -ne $before) {
    $enc = New-Object System.Text.UTF8Encoding($hasBom)
    [System.IO.File]::WriteAllText($file.FullName, $text, $enc)
    $changed++
  }
}

Write-Host "Rebranded $changed files under: $($targets -join ', ')"
Write-Host ""
Write-Host "Still to do by hand (see tools/rebrand-notes.md):"
Write-Host "  - crates/app/src/help.rs: REPO, LATEST and SPONSORS URLs"
Write-Host "  - crates/crash/src/github.rs: REPO (crash reports)"
Write-Host "  - Cargo.toml: workspace version $((Select-String -Path Cargo.toml -Pattern '^version\s*=' | Select-Object -First 1).Line.Trim())"
Write-Host "  - tools/installer/mdm.iss: AppId GUID, publisher and URLs"
