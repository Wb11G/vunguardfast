#requires -Version 5.1
[CmdletBinding(SupportsShouldProcess)]
param(
    [Parameter(Mandatory)]
    [ValidatePattern('^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)+$')]
    [string]$PackageName,
    [string]$ApkPath,
    [switch]$ConfigurePermissions,
    [switch]$SetDeviceOwner,
    [switch]$DryRun,
    [switch]$OpenApp
)

$ErrorActionPreference = 'Stop'
if ($DryRun) { $WhatIfPreference = $true }
$adb = (Get-Command adb.exe -CommandType Application -ErrorAction Stop).Source

function Invoke-AdbCheck {
    param([string[]]$Arguments)
    $result = & $adb @Arguments
    if ($LASTEXITCODE -ne 0) {
        throw 'Pemeriksaan ADB gagal. Hubungkan tepat satu perangkat lewat USB dan otorisasi komputer pada perangkat.'
    }
    return ($result | Out-String).Trim()
}

function Invoke-AdbOptional {
    param([string[]]$Arguments)
    $result = & $adb @Arguments 2>&1
    return [pscustomobject]@{
        ExitCode = $LASTEXITCODE
        Output   = ($result | Out-String).Trim()
    }
}

function Find-Aapt {
    $command = Get-Command aapt.exe -CommandType Application -ErrorAction SilentlyContinue
    if ($command) { return $command.Source }

    $sdkRoots = @($env:ANDROID_SDK_ROOT, $env:ANDROID_HOME, (Join-Path $env:LOCALAPPDATA 'Android\Sdk'))
    foreach ($sdkRoot in $sdkRoots) {
        if ([string]::IsNullOrWhiteSpace($sdkRoot)) { continue }
        $buildTools = Join-Path $sdkRoot 'build-tools'
        if (-not (Test-Path -LiteralPath $buildTools -PathType Container)) { continue }
        foreach ($directory in (Get-ChildItem -LiteralPath $buildTools -Directory | Sort-Object Name -Descending)) {
            $candidate = Join-Path $directory.FullName 'aapt.exe'
            if (Test-Path -LiteralPath $candidate -PathType Leaf) { return $candidate }
        }
    }
    throw 'aapt.exe tidak ditemukan. Pasang Android SDK Build Tools untuk memeriksa APK.'
}

$serial = Invoke-AdbCheck @('-d', 'get-serialno')
if ([string]::IsNullOrWhiteSpace($serial) -or $serial -eq 'unknown') {
    throw 'Perangkat USB belum terdeteksi.'
}

$model = Invoke-AdbCheck @('-s', $serial, 'shell', 'getprop', 'ro.product.model')
$apiLevel = Invoke-AdbCheck @('-s', $serial, 'shell', 'getprop', 'ro.build.version.sdk')
$firmware = Invoke-AdbCheck @('-s', $serial, 'shell', 'getprop', 'ro.build.display.id')
if ([int]$apiLevel -lt 24) { throw 'VendGuard memerlukan Android 7 atau lebih baru.' }

if ($ApkPath) {
    $apk = Get-Item -LiteralPath $ApkPath
    if ($apk.PSIsContainer -or $apk.Extension -ne '.apk') {
        throw 'ApkPath harus menunjuk ke satu file APK yang sudah ditandatangani.'
    }
    $aapt = Find-Aapt
    $apkMetadata = & $aapt dump badging $apk.FullName | Out-String
    if ($LASTEXITCODE -ne 0 -or $apkMetadata -notmatch "(?m)^package: name='([^']+)'") {
        throw 'Nama paket di dalam APK tidak dapat dibaca.'
    }
    if ($Matches[1] -cne $PackageName) {
        throw "Paket di APK berbeda dengan $PackageName."
    }
    if ($PSCmdlet.ShouldProcess("$PackageName pada $model", 'Pasang atau perbarui APK melalui USB')) {
        $installResult = Invoke-AdbCheck @('-s', $serial, 'install', '-r', $apk.FullName)
        if ($installResult -notmatch '(?m)^Success\s*$') { throw 'Android tidak mengonfirmasi instalasi APK.' }
    } elseif ($WhatIfPreference) {
        if ($SetDeviceOwner) {
            [void]$PSCmdlet.ShouldProcess("$PackageName pada $model", 'Tetapkan Device Owner VendGuard')
        }
        if ($ConfigurePermissions) {
            [void]$PSCmdlet.ShouldProcess("$PackageName pada $model", 'Aktifkan aksesibilitas, baterai, overlay, PROJECT_MEDIA, dan notifikasi')
        }
        if ($OpenApp) {
            [void]$PSCmdlet.ShouldProcess("$PackageName pada $model", 'Buka layar pendaftaran VendGuard')
        }
        return
    }
}

$packagePath = Invoke-AdbCheck @('-s', $serial, 'shell', 'pm', 'path', $PackageName)
if ($packagePath -notmatch '(?m)^package:') {
    throw "Paket $PackageName belum terpasang pada $model."
}

$suCheck = Invoke-AdbOptional @('-s', $serial, 'shell', 'su -c id')
$hasRoot = ($suCheck.ExitCode -eq 0 -and $suCheck.Output -match 'uid=0')
$adbTcp = (Invoke-AdbOptional @('-s', $serial, 'shell', 'getprop', 'service.adb.tcp.port')).Output

Write-Host "Perangkat $model (API $apiLevel), paket $PackageName terpasang."
Write-Host "Firmware: $firmware"
Write-Host ("Status root (su): " + $(if ($hasRoot) { 'TERSEDIA (calon Tier 1 tanpa popup)' } else { 'Tidak tersedia / ditolak (gunakan Tier 2)' }))
if ($adbTcp) { Write-Host "service.adb.tcp.port: $adbTcp" }
if ($WhatIfPreference) { Write-Host 'Simulasi saja. Tidak ada pengaturan Android yang diubah.' }

if ($SetDeviceOwner -and $PSCmdlet.ShouldProcess("$PackageName pada $model", 'Tetapkan Device Owner VendGuard')) {
    $receiver = "$PackageName/com.vendguard.sdk.device.VendGuardDeviceAdminReceiver"
    $doResult = Invoke-AdbOptional @('-s', $serial, 'shell', 'dpm', 'set-device-owner', $receiver)
    if ($doResult.ExitCode -eq 0) {
        Write-Host "Device Owner berhasil ditetapkan: $receiver"
    } elseif ($doResult.Output -match 'already set|Already has a device owner') {
        Write-Host "Device Owner sudah terpasang sebelumnya."
    } else {
        Write-Warning "Gagal menetapkan Device Owner (pastikan tidak ada akun Google/pengguna lain di perangkat): $($doResult.Output)"
    }
}

if ($ConfigurePermissions -and $PSCmdlet.ShouldProcess("$PackageName pada $model", 'Aktifkan aksesibilitas, baterai, overlay, PROJECT_MEDIA, dan notifikasi')) {
    $serviceId = "$PackageName/com.vendguard.sdk.screen.ScreenInputService"
    $existingAcc = (Invoke-AdbOptional @('-s', $serial, 'shell', 'settings', 'get', 'secure', 'enabled_accessibility_services')).Output
    $services = @()
    if (-not [string]::IsNullOrWhiteSpace($existingAcc) -and $existingAcc -ne 'null') {
        $services = $existingAcc -split ':' | Where-Object { -not [string]::IsNullOrWhiteSpace($_) }
    }
    if ($services -notcontains $serviceId) {
        $services += $serviceId
    }
    $joinedAcc = $services -join ':'
    $null = Invoke-AdbCheck @('-s', $serial, 'shell', 'settings', 'put', 'secure', 'enabled_accessibility_services', $joinedAcc)
    $null = Invoke-AdbCheck @('-s', $serial, 'shell', 'settings', 'put', 'secure', 'accessibility_enabled', '1')
    Write-Host "Layanan aksesibilitas aktif: $serviceId"

    $null = Invoke-AdbOptional @('-s', $serial, 'shell', 'appops', 'set', $PackageName, 'PROJECT_MEDIA', 'allow')
    $null = Invoke-AdbOptional @('-s', $serial, 'shell', 'appops', 'set', $PackageName, 'SYSTEM_ALERT_WINDOW', 'allow')
    $null = Invoke-AdbOptional @('-s', $serial, 'shell', 'dumpsys', 'deviceidle', 'whitelist', "+$PackageName")
    if ([int]$apiLevel -ge 33) {
        $null = Invoke-AdbOptional @('-s', $serial, 'shell', 'pm', 'grant', $PackageName, 'android.permission.POST_NOTIFICATIONS')
    }
    Write-Host 'Izin baterai, overlay, PROJECT_MEDIA, dan notifikasi (API 33+) sudah diterapkan.'
}

try {
    $home = Invoke-AdbCheck @('-s', $serial, 'shell', 'cmd', 'package', 'resolve-activity', '--brief',
        '-a', 'android.intent.action.MAIN', '-c', 'android.intent.category.HOME')
    if ($home -match ('(?m)^' + [regex]::Escape($PackageName) + '/')) {
        Write-Host 'Beranda: paket kiosk yang dipilih.'
    } else { Write-Host 'Beranda: belum terkonfirmasi. Pertahankan launcher produksi jika sudah ada.' }
} catch { Write-Host 'Firmware belum mendukung pemeriksaan beranda dari USB.' }

if ($OpenApp -and $PSCmdlet.ShouldProcess("$PackageName pada $model", 'Buka layar pendaftaran VendGuard')) {
    $launchResult = Invoke-AdbCheck @('-s', $serial, 'shell', 'am', 'start', '-W', '-a',
        'android.intent.action.MAIN', '-c', 'android.intent.category.LAUNCHER', '-p', $PackageName)
    if ($launchResult -notmatch '(?m)^Status: ok\s*$') {
        throw "Launcher aplikasi belum bisa dibuka. Buka $PackageName langsung di perangkat."
    }
}

Write-Host '--- Langkah verifikasi lapangan ---'
if ($hasRoot) {
    Write-Host '1. Unit ROOT (Tier 1): buka VendGuard, daftar, lalu ketuk "Aktifkan remote root (Tier 1)" (atau Cek kesehatan eMMC) untuk menyetujui izin su sekali.'
} else {
    Write-Host '1. Unit NON-ROOT (Tier 2): pastikan Device Owner dan Kendali sentuh VendGuard aktif (gunakan -SetDeviceOwner -ConfigurePermissions bila perlu).'
}
Write-Host '2. Khusus unit demo, pilih Dukungan > Pilih beranda Android bila ingin membuka kiosk ini setelah boot.'
Write-Host '3. Lepaskan USB. Reboot unit uji dan periksa Kesiapan setelah boot di web (pastikan jalur layar Tier 1 atau Tier 2).'
Write-Host '4. Uji Aksi tanpa video > Diagnostik lalu Beranda aplikasi, dan uji Minta sesi layar dari web.'
