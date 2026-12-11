[CmdletBinding(SupportsShouldProcess)]
param(
    [Parameter(Mandatory)]
    [ValidatePattern('^(?!emulator-)[A-Za-z0-9][A-Za-z0-9_-]{0,127}$')]
    [string]$UsbSerial,

    [Parameter(Mandatory)]
    [string]$DeviceIp,

    [string]$AdbPath,

    [ValidateRange(1, 120)]
    [int]$AuthorizationTimeoutSeconds = 30
)

$ErrorActionPreference = 'Stop'
if (
    $DeviceIp -notmatch '^(?:10|172\.(?:1[6-9]|2[0-9]|3[01])|192\.168)(?:\.(?:0|[1-9][0-9]{0,2})){2,3}$' -or
    ($DeviceIp -split '\.').Length -ne 4 -or
    ($DeviceIp -split '\.' | Where-Object { [int]$_ -gt 255 })
) {
    throw 'DeviceIp harus berupa IPv4 privat Android pada jaringan uji.'
}

if (-not $AdbPath) {
    $command = Get-Command adb.exe -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($command) {
        $AdbPath = $command.Source
    } elseif ($env:ANDROID_SDK_ROOT) {
        $AdbPath = Join-Path $env:ANDROID_SDK_ROOT 'platform-tools\adb.exe'
    } else {
        throw 'ADB tidak ditemukan. Pasang Android SDK Platform-Tools atau isi -AdbPath.'
    }
}
$adb = Get-Item -LiteralPath $AdbPath
if ($adb.PSIsContainer -or $adb.Name -ne 'adb.exe') {
    throw 'AdbPath harus menunjuk ke adb.exe.'
}

$serialPattern = '^{0}\s+(\S+)' -f [regex]::Escape($UsbSerial)
$deadline = [DateTime]::UtcNow.AddSeconds($AuthorizationTimeoutSeconds)
$state = ''
do {
    $entries = & $adb.FullName devices -l
    if ($LASTEXITCODE -ne 0) { throw 'ADB lokal gagal membaca perangkat.' }
    $state = ''
    foreach ($entry in $entries) {
        if ($entry -cmatch $serialPattern) {
            $state = $Matches[1]
            break
        }
    }
    if ($state -eq 'device') { break }
    if ($state -eq 'unauthorized') {
        Write-Progress -Activity 'Menunggu otorisasi USB' -Status 'Buka layar Android dan setujui dialog RSA untuk PC pemasangan.'
    }
    if ([DateTime]::UtcNow -lt $deadline) { Start-Sleep -Seconds 1 }
} while ([DateTime]::UtcNow -lt $deadline)
Write-Progress -Activity 'Menunggu otorisasi USB' -Completed
if ($state -ne 'device') {
    throw "USB '$UsbSerial' belum berstatus device. Periksa kabel data, USB debugging, dan dialog RSA di Android."
}

$addresses = & $adb.FullName -s $UsbSerial shell ip -o -4 addr show scope global
$addressPattern = '\binet\s+{0}/' -f [regex]::Escape($DeviceIp)
if ($LASTEXITCODE -ne 0 -or -not ($addresses -match $addressPattern)) {
    throw "IP '$DeviceIp' tidak ditemukan pada Android '$UsbSerial'. Periksa alamat LAN di unit yang tersambung USB."
}
$identity = (& $adb.FullName -s $UsbSerial shell getprop ro.serialno | Out-String).Trim()
if ($LASTEXITCODE -ne 0 -or -not $identity) {
    throw 'Nomor seri firmware kosong. Identitas Android tidak dapat diverifikasi lewat LAN.'
}

$target = '{0}:5555' -f $DeviceIp
if (-not $PSCmdlet.ShouldProcess("$UsbSerial ($target)", 'Alihkan ADB ke TCP untuk uji di segmen LAN privat')) {
    return
}

try {
    & $adb.FullName -s $UsbSerial tcpip 5555 | Out-Host
    if ($LASTEXITCODE -ne 0) { throw 'Android menolak pengalihan ADB ke TCP.' }

    $connected = $false
    for ($attempt = 0; $attempt -lt 4; $attempt++) {
        $connection = & $adb.FullName connect $target 2>&1
        if ($LASTEXITCODE -eq 0 -and $connection -match '^(connected to|already connected to) ') {
            $state = (& $adb.FullName -s $target get-state 2>$null | Out-String).Trim()
            if ($LASTEXITCODE -eq 0 -and $state -eq 'device') {
                $connected = $true
                break
            }
        }
        if ($attempt -lt 3) { Start-Sleep -Seconds 1 }
    }
    if (-not $connected) { throw "PC tidak dapat membuka koneksi ADB ke $target." }
    $networkIdentity = (& $adb.FullName -s $target shell getprop ro.serialno | Out-String).Trim()
    if ($LASTEXITCODE -ne 0 -or $networkIdentity -cne $identity) {
        & $adb.FullName disconnect $target | Out-Null
        throw 'Identitas perangkat USB dan LAN berbeda. Sesi ADB LAN dibatalkan.'
    }
} catch {
    # Leave the USB cable attached until validation succeeds.
    & $adb.FullName -s $UsbSerial usb 2>$null | Out-Null
    if ($LASTEXITCODE -ne 0) {
        Write-Warning 'ADB belum bisa dikembalikan ke USB. Matikan USB debugging di Android sebelum meninggalkan jaringan uji.'
    }
    throw
}

Write-Output $target
