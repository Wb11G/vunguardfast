#requires -Version 5.1
[CmdletBinding(SupportsShouldProcess)]
param(
    [Parameter(Mandatory)]
    [ValidatePattern('^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)+$')]
    [string]$PackageName,
    [string]$ApkPath,
    [switch]$ConfigurePermissions,
    [switch]$SetDeviceOwner,
    [switch]$InstallAsSystemApp,
    [switch]$ProtectUninstall,
    [switch]$UninstallFromSystem,
    [switch]$Reboot,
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

if ($ProtectUninstall) {
    $SetDeviceOwner = $true
}

$folderName = switch ($PackageName) {
    'com.vendguard.agent' { 'VendGuardAgent' }
    'com.vendguard.demo.compose' { 'VendGuardDemoCompose' }
    'com.vendguard.demo.xml' { 'VendGuardDemoXml' }
    default { 'VendGuard_' + ($PackageName -replace '[^A-Za-z0-9]', '_') }
}

$suCheck = Invoke-AdbOptional @('-s', $serial, 'shell', 'su -c id')
$hasRoot = ($suCheck.ExitCode -eq 0 -and $suCheck.Output -match 'uid=0')

if ($UninstallFromSystem) {
    if ($WhatIfPreference) {
        [void]$PSCmdlet.ShouldProcess("$PackageName pada $model", 'Hapus App Sistem (/system/app atau Magisk) & uninstall APK')
        Write-Host 'Simulasi saja. Tidak ada perubahan dilakukan.'
        return
    }
    if ($PSCmdlet.ShouldProcess("$PackageName pada $model", 'Hapus App Sistem dan uninstall paket')) {
        $null = Invoke-AdbOptional @('-s', $serial, 'shell', 'am', 'force-stop', $PackageName)
        $receiver = "$PackageName/com.vendguard.sdk.device.VendGuardDeviceAdminReceiver"
        $removeAdmin = Invoke-AdbOptional @('-s', $serial, 'shell', 'dpm', 'remove-active-admin', $receiver)
        if ($removeAdmin.ExitCode -ne 0 -and $removeAdmin.Output -notmatch 'not an active admin|Unknown admin') {
            Write-Warning "Device Owner/Admin belum dilepas lewat ADB ($($removeAdmin.Output)). Untuk build non-testOnly non-root, perlu factory reset bila ingin melepas Device Owner."
        }
        $null = Invoke-AdbOptional @('-s', $serial, 'shell', 'pm', 'uninstall', $PackageName)
        if ($hasRoot) {
            $rmScript = @"
FOLDER='$folderName'
mount -o rw,remount /system 2>/dev/null || mount -o rw,remount / 2>/dev/null || mount -o rw,remount /system_root 2>/dev/null || true
rm -rf "/system/app/`$FOLDER" "/system_root/system/app/`$FOLDER" 2>/dev/null || true
sync
mount -o ro,remount /system 2>/dev/null || mount -o ro,remount / 2>/dev/null || mount -o ro,remount /system_root 2>/dev/null || true
if [ -d /data/adb/modules/vendguard_system_app ]; then
  rm -rf "/data/adb/modules/vendguard_system_app/system/app/`$FOLDER" 2>/dev/null || true
  if [ -z "`$(ls -A /data/adb/modules/vendguard_system_app/system/app 2>/dev/null)" ]; then
    rm -rf /data/adb/modules/vendguard_system_app 2>/dev/null || true
  fi
fi
sync
echo 'VG_UNINSTALL_DONE=1'
"@
            $tmpRm = Join-Path $env:TEMP ("vg_rm_sysapp_" + [guid]::NewGuid().ToString('N') + ".sh")
            try {
                [System.IO.File]::WriteAllText($tmpRm, ($rmScript -replace "`r`n", "`n"), (New-Object System.Text.UTF8Encoding($false)))
                $null = Invoke-AdbCheck @('-s', $serial, 'push', $tmpRm, '/data/local/tmp/vg_rm_sysapp.sh')
                $rmRes = Invoke-AdbOptional @('-s', $serial, 'shell', 'su -c "sh /data/local/tmp/vg_rm_sysapp.sh"')
                $null = Invoke-AdbOptional @('-s', $serial, 'shell', 'rm -f /data/local/tmp/vg_rm_sysapp.sh')
                if ($rmRes.ExitCode -eq 0) {
                    Write-Host "Berkas App Sistem untuk $PackageName ($folderName) sudah dihapus dari /system/app dan/atau modul Magisk."
                } else {
                    Write-Warning "Gagal membersihkan direktori sistem: $($rmRes.Output)"
                }
            } finally {
                if (Test-Path -LiteralPath $tmpRm) { Remove-Item -LiteralPath $tmpRm -Force -ErrorAction SilentlyContinue }
            }
        } else {
            Write-Warning 'Akses root (su) tidak tersedia; berkas di /system/app tidak dapat disentuh tanpa root.'
        }
        if ($Reboot) {
            $null = Invoke-AdbCheck @('-s', $serial, 'reboot')
            Write-Host "Perangkat $model sedang reboot untuk menyelesaikan penghapusan App Sistem."
        } else {
            Write-Host 'Reboot perangkat, lalu bila masih tersisa jalankan: adb uninstall ' $PackageName
        }
    }
    return
}

$packagePath = Invoke-AdbCheck @('-s', $serial, 'shell', 'pm', 'path', $PackageName)
if ($packagePath -notmatch '(?m)^package:') {
    throw "Paket $PackageName belum terpasang pada $model."
}

$adbTcp = (Invoke-AdbOptional @('-s', $serial, 'shell', 'getprop', 'service.adb.tcp.port')).Output
$isSystemPkg = ((Invoke-AdbOptional @('-s', $serial, 'shell', 'pm', 'list', 'packages', '-s', $PackageName)).Output -match ('(?m)^package:' + [regex]::Escape($PackageName) + '\s*$'))
$devicePolicyDump = (Invoke-AdbOptional @('-s', $serial, 'shell', 'dumpsys', 'device_policy')).Output
$isDeviceOwnerNow = ($devicePolicyDump -match ([regex]::Escape($PackageName)))
$userDump = (Invoke-AdbOptional @('-s', $serial, 'shell', 'dumpsys', 'user')).Output
$isAppsControlLocked = ($userDump -match 'no_apps_control')

if ($ProtectUninstall -and $hasRoot -and -not $isSystemPkg) {
    $InstallAsSystemApp = $true
}

Write-Host "Perangkat $model (API $apiLevel), paket $PackageName terpasang."
Write-Host "Firmware: $firmware"
Write-Host ("Status root (su): " + $(if ($hasRoot) { 'TERSEDIA (calon Tier 1 tanpa popup)' } else { 'Tidak tersedia / ditolak (gunakan Tier 2)' }))
Write-Host ("Status App Sistem: " + $(if ($isSystemPkg) { 'YA (/system/app · tidak bisa di-uninstall biasa)' } elseif ($isDeviceOwnerNow) { 'App Pengguna · Device Owner terdeteksi' } else { 'TIDAK (masih app pengguna biasa / bisa di-uninstall)' }))
Write-Host ("Kunci Cache/Data: " + $(if ($isAppsControlLocked) { 'TERKUNCI Device Owner (no_apps_control)' } elseif ($isSystemPkg) { 'Hapus data dikunci App Sistem (allowClearUserData=false)' } else { 'Kelola Ruang aktif (pasang Device Owner untuk kunci cache)' }))
if ($adbTcp) { Write-Host "service.adb.tcp.port: $adbTcp" }
if ($WhatIfPreference) {
    if ($SetDeviceOwner) { [void]$PSCmdlet.ShouldProcess("$PackageName pada $model", 'Tetapkan Device Owner + blokir uninstall') }
    if ($InstallAsSystemApp) { [void]$PSCmdlet.ShouldProcess("$PackageName pada $model", 'Pasang APK sebagai App Sistem (/system/app atau modul Magisk)') }
    Write-Host 'Simulasi saja. Tidak ada pengaturan Android yang diubah.'
}

if ($SetDeviceOwner -and $PSCmdlet.ShouldProcess("$PackageName pada $model", 'Tetapkan Device Owner VendGuard')) {
    $receiver = "$PackageName/com.vendguard.sdk.device.VendGuardDeviceAdminReceiver"
    $doResult = Invoke-AdbOptional @('-s', $serial, 'shell', 'dpm', 'set-device-owner', $receiver)
    if ($doResult.ExitCode -eq 0) {
        Write-Host "Device Owner berhasil ditetapkan: $receiver (anti-uninstall otomatis aktif saat aplikasi dibuka)."
    } elseif ($doResult.Output -match 'already set|Already has a device owner') {
        Write-Host "Device Owner sudah terpasang sebelumnya."
    } else {
        Write-Warning "Gagal menetapkan Device Owner (pastikan tidak ada akun Google/pengguna lain di perangkat): $($doResult.Output)"
    }
}

if ($InstallAsSystemApp -and $PSCmdlet.ShouldProcess("$PackageName pada $model", 'Promosikan APK menjadi App Sistem (/system/app atau modul Magisk)')) {
    if (-not $hasRoot) {
        Write-Warning 'InstallAsSystemApp memerlukan akses root (su). Untuk non-root gunakan -SetDeviceOwner.'
    } else {
        $srcApkLine = ($packagePath -split "`r?`n" | ForEach-Object { $_.Trim() } | Where-Object { $_ -like 'package:*base.apk' -or $_ -like 'package:*.apk' } | Select-Object -First 1)
        $srcApk = $srcApkLine -replace '^package:', ''
        $sysScript = @"
SRC_APK='$srcApk'
FOLDER='$folderName'
SRC_DIR=`$(dirname "`$SRC_APK")
SRC_LIB="`$SRC_DIR/lib"
install_into_dir() {
  TARGET_DIR="`$1"
  mkdir -p "`$TARGET_DIR" || return 1
  cp -f "`$SRC_APK" "`$TARGET_DIR/`$FOLDER.apk" || return 1
  if [ -d "`$SRC_LIB" ]; then
    rm -rf "`$TARGET_DIR/lib"
    cp -rf "`$SRC_LIB" "`$TARGET_DIR/lib" || return 1
    chmod -R 0755 "`$TARGET_DIR/lib" 2>/dev/null || true
  fi
  chmod 0755 "`$TARGET_DIR" || return 1
  chmod 0644 "`$TARGET_DIR/`$FOLDER.apk" || return 1
  chcon -R u:object_r:system_file:s0 "`$TARGET_DIR" 2>/dev/null || true
  [ -s "`$TARGET_DIR/`$FOLDER.apk" ]
}
mount -o rw,remount /system 2>/dev/null || mount -o rw,remount / 2>/dev/null || mount -o rw,remount /system_root 2>/dev/null || true
for BASE in /system/app /system_root/system/app; do
  if [ -d "`$BASE" ]; then
    mkdir -p "`$BASE/`$FOLDER" 2>/dev/null || true
    if touch "`$BASE/`$FOLDER/.vg_write_test" 2>/dev/null; then
      rm -f "`$BASE/`$FOLDER/.vg_write_test"
      if install_into_dir "`$BASE/`$FOLDER"; then
        sync
        mount -o ro,remount /system 2>/dev/null || mount -o ro,remount / 2>/dev/null || mount -o ro,remount /system_root 2>/dev/null || true
        echo "VG_MODE=DIRECT_SYSTEM_APP"
        echo "VG_TARGET=`$BASE/`$FOLDER/`$FOLDER.apk"
        exit 0
      fi
    fi
  fi
done
if [ -d /data/adb/modules ]; then
  MOD_DIR="/data/adb/modules/vendguard_system_app"
  mkdir -p "`$MOD_DIR/system/app/`$FOLDER" || exit 1
  rm -f "`$MOD_DIR/disable" "`$MOD_DIR/remove" 2>/dev/null || true
  cat <<'EOF' > "`$MOD_DIR/module.prop"
id=vendguard_system_app
name=VendGuard System App
version=v2.0
versionCode=200
author=VendGuard
description=Memasang VendGuard sebagai aplikasi sistem agar tidak dapat di-uninstall secara biasa.
EOF
  if install_into_dir "`$MOD_DIR/system/app/`$FOLDER"; then
    chmod 0755 "`$MOD_DIR" "`$MOD_DIR/system" "`$MOD_DIR/system/app" 2>/dev/null || true
    chmod 0644 "`$MOD_DIR/module.prop" 2>/dev/null || true
    sync
    echo "VG_MODE=MAGISK_SYSTEMLESS"
    echo "VG_TARGET=`$MOD_DIR/system/app/`$FOLDER/`$FOLDER.apk"
    exit 0
  fi
fi
echo "VG_MODE=READONLY_UNSUPPORTED"
exit 2
"@
        $tmpScript = Join-Path $env:TEMP ("vg_sysapp_" + [guid]::NewGuid().ToString('N') + ".sh")
        try {
            [System.IO.File]::WriteAllText($tmpScript, ($sysScript -replace "`r`n", "`n"), (New-Object System.Text.UTF8Encoding($false)))
            $null = Invoke-AdbCheck @('-s', $serial, 'push', $tmpScript, '/data/local/tmp/vg_sysapp.sh')
            $sysRes = Invoke-AdbOptional @('-s', $serial, 'shell', 'su -c "sh /data/local/tmp/vg_sysapp.sh"')
            $null = Invoke-AdbOptional @('-s', $serial, 'shell', 'rm -f /data/local/tmp/vg_sysapp.sh')
            if ($sysRes.ExitCode -eq 0 -and $sysRes.Output -match 'VG_MODE=(DIRECT_SYSTEM_APP|MAGISK_SYSTEMLESS)') {
                Write-Host "App Sistem disiapkan ($($Matches[1])). Reboot perangkat agar status App Sistem aktif di Android."
            } else {
                Write-Warning "Gagal memasang sebagai App Sistem: $($sysRes.Output)"
            }
        } finally {
            if (Test-Path -LiteralPath $tmpScript) { Remove-Item -LiteralPath $tmpScript -Force -ErrorAction SilentlyContinue }
        }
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

if ($Reboot -and $PSCmdlet.ShouldProcess("$model", 'Reboot perangkat untuk mengaktifkan App Sistem')) {
    $null = Invoke-AdbCheck @('-s', $serial, 'reboot')
    Write-Host "Perintah reboot dikirim ke $model. Tunggu perangkat menyala kembali."
}

Write-Host '--- Langkah verifikasi lapangan ---'
if ($hasRoot) {
    Write-Host '1. Unit ROOT (Tier 1): buka VendGuard (mis. com.vendguard.agent), daftar, dan setujui izin su sekali agar remote tanpa popup + cek eMMC root aktif otomatis.'
} else {
    Write-Host '1. Unit NON-ROOT (Tier 2): pastikan Device Owner dan Kendali sentuh VendGuard aktif (gunakan -SetDeviceOwner -ConfigurePermissions bila perlu).'
}
if ($PackageName -eq 'com.vendguard.agent') {
    Write-Host '2. Mode Agen: setelah pendaftaran selesai, tekan "Jalankan di Latar Belakang" agar aplikasi kiosk utama (FASTMART Box) tetap di depan.'
} else {
    Write-Host '2. Khusus unit demo, pilih Dukungan > Pilih beranda Android bila ingin membuka kiosk ini setelah boot.'
}
Write-Host '3. Lepaskan USB. Reboot unit uji dan periksa Kesiapan setelah boot + Kesehatan eMMC di web.'
Write-Host '4. Uji Aksi tanpa video > Perbarui status / Cek kesehatan sekarang, serta uji Minta sesi layar dari web.'
