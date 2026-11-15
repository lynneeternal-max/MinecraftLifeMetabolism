# Local NeoGradle workaround for Accessories beta.48's hard-coded synthetic method names.
# Run from PowerShell; never use the patched jar in a normal launcher/modpack.
param([string]$JdkHome = $env:JAVA_HOME)

$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path $PSScriptRoot -Parent
$modPath = Join-Path $projectRoot 'run/client/mods/aether-1.21.1-1.5.10-neoforge.jar'
$backupDir = Join-Path $projectRoot 'run/client/mod-backups'
$nestedName = 'META-INF/jarjar/accessories-neoforge-1.1.0-beta.48+1.21.1.jar'
$className = 'io/wispforest/accessories/mixin/client/model/EntityRenderersMixin.class'
$encoding = [System.Text.Encoding]::GetEncoding(28591)

if (!$JdkHome) { throw 'Set JAVA_HOME or pass -JdkHome pointing to Java 21.' }
$minecraftJar = Join-Path $projectRoot '.gradle/repositories/ng_dummy_ng/net/neoforged/neoforge/21.1.265/neoforge-21.1.265.jar'
$methods = & (Join-Path $JdkHome 'bin/javap.exe') -p -classpath $minecraftJar net.minecraft.client.renderer.entity.EntityRenderers
if ($LASTEXITCODE -ne 0) { throw 'Could not inspect the development Minecraft jar.' }
foreach ($method in @('lambda$createEntityRenderers$2(', 'lambda$createPlayerRenderers$3(')) {
    if (!($methods -join "`n").Contains($method)) { throw "Development jar does not have expected method $method; do not apply this patch." }
}

function Read-ZipEntry([byte[]]$bytes, [string]$name) {
    $stream = [System.IO.MemoryStream]::new($bytes, $false)
    $zip = [System.IO.Compression.ZipArchive]::new($stream, [System.IO.Compression.ZipArchiveMode]::Read)
    try {
        $entry = $zip.GetEntry($name)
        if (!$entry) { throw "Missing ZIP entry: $name" }
        $inputStream = $entry.Open()
        $output = [System.IO.MemoryStream]::new()
        try { $inputStream.CopyTo($output); return ,$output.ToArray() }
        finally { $inputStream.Dispose(); $output.Dispose() }
    } finally { $zip.Dispose(); $stream.Dispose() }
}

function Replace-ZipEntry([byte[]]$bytes, [string]$name, [byte[]]$replacement) {
    $stream = [System.IO.MemoryStream]::new()
    $stream.Write($bytes, 0, $bytes.Length)
    $stream.Position = 0
    $zip = [System.IO.Compression.ZipArchive]::new($stream, [System.IO.Compression.ZipArchiveMode]::Update, $true)
    try {
        $entry = $zip.GetEntry($name)
        if (!$entry) { throw "Missing ZIP entry: $name" }
        $time = $entry.LastWriteTime
        $entry.Delete()
        $entry = $zip.CreateEntry($name)
        $entry.LastWriteTime = $time
        $output = $entry.Open()
        try { $output.Write($replacement, 0, $replacement.Length) }
        finally { $output.Dispose() }
    } finally { $zip.Dispose() }
    try { return ,$stream.ToArray() } finally { $stream.Dispose() }
}

function Constant-Utf8([string]$value) {
    # CONSTANT_Utf8 tag + big-endian byte length. These selectors are ASCII.
    return [string][char]1 + [char]($value.Length -shr 8) + [char]($value.Length -band 255) + $value
}

$original = [System.IO.File]::ReadAllBytes($modPath)
$nested = Read-ZipEntry $original $nestedName
$class = Read-ZipEntry $nested $className
$text = $encoding.GetString($class)
$selectors = @{
    'lambda$createEntityRenderers$26' = 'lambda$createEntityRenderers$2'
    'lambda$createPlayerRenderers$27' = 'lambda$createPlayerRenderers$3'
}
if ($text.Contains('lambda$createEntityRenderers$2(') -and $text.Contains('lambda$createPlayerRenderers$3(')) {
    Write-Output 'Accessories development selectors are already patched.'
    return
}
foreach ($oldName in $selectors.Keys) {
    $pattern = [regex]::Escape($oldName) + '\([^\x00]+?\)V'
    $matchesFound = [regex]::Matches($text, $pattern)
    if ($matchesFound.Count -ne 1) { throw "Expected exactly one selector for $oldName" }
    $old = $matchesFound[0].Value
    $new = $old.Replace($oldName, $selectors[$oldName])
    $needle = Constant-Utf8 $old
    if (!$text.Contains($needle)) { throw "Invalid class constant for $oldName" }
    $text = $text.Replace($needle, (Constant-Utf8 $new))
}
$patchedNested = Replace-ZipEntry $nested $className ($encoding.GetBytes($text))
$patchedMod = Replace-ZipEntry $original $nestedName $patchedNested
[System.IO.Directory]::CreateDirectory($backupDir) | Out-Null
$backupPath = Join-Path $backupDir 'aether-1.21.1-1.5.10-neoforge.jar.original'
if (Test-Path -LiteralPath $backupPath) { throw "Backup already exists: $backupPath; inspect before overwriting." }
Copy-Item -LiteralPath $modPath -Destination $backupPath
# All writes are restricted to this project's development run directory.
[System.IO.File]::WriteAllBytes($modPath, $patchedMod)
Write-Output "Patched local development jar: $modPath"
Write-Output "Original backup: $backupPath"
