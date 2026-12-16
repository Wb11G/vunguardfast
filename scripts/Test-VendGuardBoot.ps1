#requires -Version 5.1
[CmdletBinding()]
param(
    [Parameter(Mandatory)][uri]$WebUrl,
    [Parameter(Mandatory)][guid]$DeviceId,
    [Parameter(Mandatory)][pscredential]$Credential,
    [ValidateRange(60, 1800)][int]$TimeoutSeconds = 360,
    [switch]$CheckAction
)

$ErrorActionPreference = 'Stop'
if (!$WebUrl.IsAbsoluteUri -or $WebUrl.UserInfo -or $WebUrl.AbsolutePath -ne '/' -or
    $WebUrl.Query -or $WebUrl.Fragment -or
    ($WebUrl.Scheme -ne 'https' -and !($WebUrl.Scheme -eq 'http' -and $WebUrl.IsLoopback))) {
    throw 'Gunakan alamat web HTTPS atau HTTP localhost tanpa path dan tanpa kredensial.'
}
$base = $WebUrl.GetLeftPart([System.UriPartial]::Authority)
$login = @{ username=$Credential.UserName; password=$Credential.GetNetworkCredential().Password } | ConvertTo-Json
try {
    $null = Invoke-RestMethod -Uri "$base/api/auth/login" -Method Post -ContentType 'application/json' -Body $login -SessionVariable client -MaximumRedirection 0 -TimeoutSec 12
} finally { $login = $null }
$endpoint = "$base/api/backend/api/v1/devices/$DeviceId"
function Get-VendGuardBootReport {
    Invoke-RestMethod -Uri $endpoint -WebSession $client -MaximumRedirection 0 -TimeoutSec 10
}
try {
    $before = Get-VendGuardBootReport
    if (!$before.online -or $null -eq $before.remoteReadiness.uptimeSeconds) {
        throw 'Mulai ketika mesin online dan laporan waktu sejak boot sudah tersedia. Periksa versi APK dan backend.'
    }
    $oldBoot = ([DateTimeOffset]$before.lastSeen).AddSeconds(-$before.remoteReadiness.uptimeSeconds)
    $timer = [Diagnostics.Stopwatch]::StartNew()
    Write-Host 'Siap. Nyalakan ulang unit uji sekarang. Skrip ini tidak mengirim perintah reboot.'
    do {
        Start-Sleep -Seconds 3
        $unit = Get-VendGuardBootReport
        $r = $unit.remoteReadiness
        if ($unit.online -and $null -ne $r.uptimeSeconds -and
            ([DateTimeOffset]$unit.lastSeen).AddSeconds(-$r.uptimeSeconds) -gt $oldBoot.AddSeconds(10) -and
            $r.monitorRunning -and $null -ne $r.pollAgeSeconds -and $r.pollAgeSeconds -le 15) { break }
    } while ($timer.Elapsed.TotalSeconds -lt $TimeoutSeconds)
    if ($timer.Elapsed.TotalSeconds -ge $TimeoutSeconds) { throw 'Boot baru dengan pemantau tersambung belum terkonfirmasi.' }
    $result = 'Tidak diuji'
    if ($CheckAction) {
        if ('REFRESH_STATUS' -notin $unit.allowedActions) { throw 'Aksi perbarui status belum diizinkan pada mesin ini.' }
        $action = Invoke-RestMethod -Uri "$endpoint/actions" -WebSession $client -Method Post -ContentType 'application/json' -Body '{"type":"REFRESH_STATUS"}' -MaximumRedirection 0 -TimeoutSec 10
        $result = 'Belum terkonfirmasi'
        for ($i=0; $i -lt 30; $i++) {
            Start-Sleep -Seconds 2
            $last = (Get-VendGuardBootReport).lastAction
            if ($last.id -eq $action.id -and $last.status -in 'SUCCEEDED','FAILED','EXPIRED') {
                $result = $last.status
                break
            }
        }
    }
    [pscustomobject]@{
        Mesin=$unit.name
        SejakBootDetik=$r.uptimeSeconds
        BerandaKiosk=$r.homeSelected
        Tampilan=$r.hostView
        LayarTerkunci=$r.deviceLocked
        PemantauTersambung=$true
        UjiPerbaruiStatus=$result
        Video='Tidak diuji'
    }
    if ($CheckAction -and $result -ne 'SUCCEEDED') { throw 'Perangkat belum mengonfirmasi keberhasilan aksi.' }
} finally {
    try { $null = Invoke-RestMethod -Uri "$base/api/auth/logout" -Method Post -WebSession $client -MaximumRedirection 0 -TimeoutSec 5 }
    catch { Write-Warning 'Sesi uji tidak dapat ditutup. Periksa koneksi web.' }
}
