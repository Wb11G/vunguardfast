# Launch a local, visible support session for one already-authorized Android device.
[CmdletBinding()]
param(
    [Parameter(Mandatory)]
    [ValidatePattern('^[A-Za-z0-9][A-Za-z0-9._:\[\]-]{0,199}$')]
    [string]$Serial,

    [Parameter(Mandatory)]
    [string]$ScrcpyPath,

    [string]$AdbPath,

    [switch]$CheckOnly
)

$ErrorActionPreference = 'Stop'
$scrcpy = Get-Item -LiteralPath $ScrcpyPath
if ($scrcpy.PSIsContainer -or $scrcpy.Name -ne 'scrcpy.exe') {
    throw 'ScrcpyPath harus menunjuk ke scrcpy.exe.'
}

if (-not $AdbPath) {
    if ($env:ANDROID_SDK_ROOT) {
        $AdbPath = Join-Path $env:ANDROID_SDK_ROOT 'platform-tools\adb.exe'
    }
    if (-not $AdbPath -or -not (Test-Path -LiteralPath $AdbPath -PathType Leaf)) {
        $AdbPath = Join-Path $scrcpy.DirectoryName 'adb.exe'
    }
}

$adb = Get-Item -LiteralPath $AdbPath
if ($adb.PSIsContainer -or $adb.Name -ne 'adb.exe') {
    throw 'AdbPath harus menunjuk ke adb.exe.'
}

$entries = & $adb.FullName devices
if ($LASTEXITCODE -ne 0) {
    throw 'ADB gagal membaca daftar perangkat.'
}
$pattern = '^{0}\s+(\S+)' -f [regex]::Escape($Serial)
$state = $null
foreach ($entry in $entries) {
    if ($entry -match $pattern) {
        $state = $Matches[1]
        break
    }
}
if ($state -eq 'unauthorized') {
    throw 'Android belum mengotorisasi PC ini. Selesaikan pairing atau konfirmasi RSA di perangkat saat setup.'
}
if ($state -ne 'device') {
    throw "Perangkat '$Serial' belum tersambung dan online di ADB lokal."
}

if ($CheckOnly) {
    Write-Output "Perangkat '$Serial' online dan sudah diotorisasi ADB."
    return
}

$previousAdb = $env:ADB
try {
    $env:ADB = $adb.FullName
    & $scrcpy.FullName --serial $Serial --no-audio --no-clipboard-autosync
    if ($LASTEXITCODE -ne 0) {
        throw "scrcpy berhenti dengan kode $LASTEXITCODE."
    }
} finally {
    $env:ADB = $previousAdb
}
