[CmdletBinding()]
param(
    [string] $Project = 'D:\fastmart vanguard\VendGuard-2.0',
    [string] $AlamatApi = '127.0.0.1',
    [ValidateRange(1024,65535)] [int] $PortWeb = 3100,
    [ValidateRange(1024,65535)] [int] $PortApi = 8180,
    [ValidateRange(1024,65535)] [int] $PortDb = 55432,
    [string] $WorkDirectory,
    [switch] $Uji
)
$ErrorActionPreference = 'Stop'
if ([string]::IsNullOrWhiteSpace($WorkDirectory)) {
    $relativeWork = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\..\work'))
    $existingWork = 'C:\Users\USER\Documents\Codex\2026-12-03\referenced-chatgpt-conversation-this-is-an\work'
    $WorkDirectory = if (Test-Path -LiteralPath (Join-Path $relativeWork 'pg17-qa\bin\pg_ctl.exe')) {
        $relativeWork
    } else {
        $existingWork
    }
}
$work = [IO.Path]::GetFullPath($WorkDirectory)
if (!(Test-Path -LiteralPath (Join-Path $work 'pg17-qa\bin\pg_ctl.exe'))) {
    throw "PostgreSQL portabel belum tersedia di $work. Gunakan -WorkDirectory untuk menunjuk folder work yang berisi pg17-qa."
}
$pg = Join-Path $work 'pg17-qa\bin'
$admin = Join-Path $Project 'admin'
$backend = Join-Path $Project 'backend'
$state = Join-Path $work 'vendguard-lokal'
$data = Join-Path $state 'data'
$webAddress = "http://127.0.0.1:$PortWeb"
$apiAddress = "http://$AlamatApi" + ":$PortApi"
$pgCtl = Join-Path $pg 'pg_ctl.exe'
$web = $null
$api = $null
$dbStarted = $false
$lock = $null

function New-LocalPassword {
    $buf = [byte[]]::new(24)
    $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
    try { $rng.GetBytes($buf) } finally { $rng.Dispose() }
    return [Convert]::ToBase64String($buf).Replace('+','-').Replace('/','_')
}

function Get-LocalPassword([string]$Name) {
    $file = Join-Path $state "$Name.xml"
    if (!(Test-Path -LiteralPath $file)) {
        if (Test-Path -LiteralPath "$data\PG_VERSION") {
            throw "Kredensial lokal tidak lengkap. Pulihkan berkas $file dari cadangan akun Windows ini."
        }
        $secret = ConvertTo-SecureString -String (New-LocalPassword) -AsPlainText -Force
        [PSCredential]::new($Name, $secret) | Export-Clixml -LiteralPath $file
    }
    $credential = Import-Clixml -LiteralPath $file
    return $credential.GetNetworkCredential().Password
}

function Test-LocalPort([string]$Address, [int]$Port) {
    $test = [Net.Sockets.TcpListener]::new([Net.IPAddress]::Parse($Address), $Port)
    try { $test.Start() } catch { throw "Alamat $Address atau port $Port tidak tersedia. Periksa IP atau pilih port lain." }
    finally { $test.Stop() }
}

function Wait-LocalService([string]$Url, $Process, [string]$Log) {
    for ($i=0; $i -lt 45; $i++) {
        if ($Process.HasExited) { throw "Layanan berhenti. Lihat $Log" }
        try {
            $response = Invoke-WebRequest -Uri $Url -UseBasicParsing -TimeoutSec 3
            if ($response.StatusCode -eq 200) { return }
        } catch {}
        Start-Sleep -Milliseconds 650
    }
    throw "Layanan belum siap di $Url. Lihat $Log"
}

if ($AlamatApi -ne '127.0.0.1') {
    $ip = [Net.IPAddress]::Parse($AlamatApi)
    if ($ip.ToString() -ne $AlamatApi -or $AlamatApi -notmatch '^(10\.|192\.168\.|172\.(1[6-9]|2[0-9]|3[01])\.)') {
        throw 'Masukkan IPv4 privat milik komputer pada jaringan uji.'
    }
}
if (@($PortApi,$PortWeb,$PortDb | Sort-Object -Unique).Count -ne 3) { throw 'Gunakan tiga port berbeda.' }
foreach ($file in @($pgCtl,"$pg\initdb.exe","$backend\go.mod","$admin\node_modules\next\dist\bin\next","$admin\.next\BUILD_ID")) {
    if (!(Test-Path -LiteralPath $file)) { throw "Berkas belum ada: $file. Baca PANDUAN.md." }
}
$node = (Get-Command node.exe -CommandType Application | Select-Object -First 1).Source
$go = (Get-Command go.exe -CommandType Application | Select-Object -First 1).Source
[void][IO.Directory]::CreateDirectory($state)
$oldEnv = @{}
foreach ($key in 'GOCACHE','GOMODCACHE','GOPROXY','PGPASSWORD','PGUSER','PGDATABASE','PGHOST','PGPORT','PGSSLMODE','DATABASE_URL','JWT_SECRET','BOOTSTRAP_ADMIN_USERNAME','BOOTSTRAP_ADMIN_PASSWORD','PORT','LISTEN_HOST','BACKEND_INTERNAL_URL','NEXT_TELEMETRY_DISABLED','VENDGUARD_SCRCPY_DEVICE_ID') {
    $oldEnv[$key] = [Environment]::GetEnvironmentVariable($key,'Process')
}
try {
    try { $lock = [IO.File]::Open("$state\run.lock",'OpenOrCreate','ReadWrite','None') }
    catch { throw 'Peluncur lokal sudah aktif atau direktori data tidak dapat diakses.' }
    Test-LocalPort '127.0.0.1' $PortWeb
    Test-LocalPort $AlamatApi $PortApi
    Test-LocalPort '127.0.0.1' $PortDb
    $env:GOCACHE = Join-Path $work 'vg-gocache'
    $env:GOMODCACHE = Join-Path $work 'vg-gomodcache'
    $env:GOPROXY = 'off'
    Write-Host '1/3  Menyiapkan backend Go dari proyek lokal...'
    Push-Location -LiteralPath $backend
    try {
        & $go build -o "$state\vendguard.exe" .
        if ($LASTEXITCODE -ne 0) { throw 'Build Go gagal. Periksa dependensi di PANDUAN.md.' }
    } finally { Pop-Location }

    Write-Host '2/3  Menjalankan PostgreSQL lokal terpisah...'
    $pgPass = Get-LocalPassword 'database'
    $adminPass = Get-LocalPassword 'admin'
    if (!(Test-Path -LiteralPath "$data\PG_VERSION")) {
        $pwFile = Join-Path $state ('init-' + [guid]::NewGuid().ToString('N') + '.tmp')
        try {
            [IO.File]::WriteAllText($pwFile,$pgPass,[Text.Encoding]::ASCII)
            & "$pg\initdb.exe" -U vg_local -D $data -A scram-sha-256 --pwfile=$pwFile --no-locale -E UTF8 > "$state\initdb.log"
            if ($LASTEXITCODE -ne 0) { throw "Inisialisasi gagal. Lihat $state\initdb.log" }
        } finally {
            if (Test-Path -LiteralPath $pwFile) { Remove-Item -LiteralPath $pwFile -Force }
        }
    }
    & $pgCtl -D $data -l "$state\postgres.log" -o "-h 127.0.0.1 -p $PortDb" -w start
    if ($LASTEXITCODE -ne 0) { throw "PostgreSQL belum siap. Lihat $state\postgres.log" }
    $dbStarted = $true
    $env:DATABASE_URL = "postgresql://vg_local:$pgPass@127.0.0.1:$PortDb/postgres?sslmode=disable"
    $env:LISTEN_HOST = $AlamatApi
    $env:PORT = [string]$PortApi
    $env:JWT_SECRET = New-LocalPassword
    $env:BOOTSTRAP_ADMIN_USERNAME = 'admin'
    $env:BOOTSTRAP_ADMIN_PASSWORD = $adminPass
    $env:VENDGUARD_SCRCPY_DEVICE_ID = $null
    $api = Start-Process -FilePath "$state\vendguard.exe" -WorkingDirectory $backend -WindowStyle Hidden -PassThru -RedirectStandardError "$state\backend.log"
    $env:DATABASE_URL = $null
    $env:PGPASSWORD = $null
    $env:JWT_SECRET = $null
    $env:BOOTSTRAP_ADMIN_PASSWORD = $null
    Wait-LocalService "$apiAddress/health/ready" $api "$state\backend.log"
    Write-Host '3/3  Menjalankan dashboard Next.js...'
    $env:BACKEND_INTERNAL_URL = $apiAddress
    $env:PORT = [string]$PortWeb
    $env:NEXT_TELEMETRY_DISABLED = '1'
    $web = Start-Process -FilePath $node -ArgumentList "node_modules/next/dist/bin/next start --hostname 127.0.0.1 --port $PortWeb" -WorkingDirectory $admin -WindowStyle Hidden -PassThru -RedirectStandardOutput "$state\web.log" -RedirectStandardError "$state\web-error.log"
    Wait-LocalService "$webAddress/login" $web "$state\web-error.log"
    $body = @{ username='admin';password=$adminPass } | ConvertTo-Json -Compress
    $login = Invoke-RestMethod -Uri "$webAddress/api/auth/login" -Method Post -ContentType 'application/json' -Body $body -SessionVariable session -TimeoutSec 12
    if ($login.user.role -ne 'ADMIN') { throw 'Login lokal tidak memberikan akses admin.' }
    foreach ($route in 'setup','storage','api/backend/api/v1/devices','api/backend/api/v1/locations') {
        $response = Invoke-WebRequest -Uri "$webAddress/$route" -WebSession $session -UseBasicParsing -TimeoutSec 10
        if ($response.StatusCode -ne 200) { throw "Uji rute $route gagal." }
    }
    Write-Host "Siap. Login, Setup awal, Penyimpanan, daftar mesin dan lokasi berhasil diuji."
    Write-Host "Web   $webAddress/login"
    Write-Host "API   $apiAddress/health/ready"
    if (!$Uji) {
        Write-Host 'Pengguna admin. Gunakan kata sandi lokal yang ditampilkan di bawah.'
        Write-Host $adminPass
        if ($AlamatApi -eq '127.0.0.1') { Write-Host 'Mode komputer lokal. Untuk HP fisik, baca PANDUAN.md.' }
        [void](Read-Host 'Biarkan jendela ini terbuka. Tekan Enter untuk menghentikan ketiga layanan')
    }
} finally {
    foreach ($child in $web,$api) {
        if ($null -ne $child -and !$child.HasExited) {
            Stop-Process -Id $child.Id -ErrorAction SilentlyContinue
            [void]$child.WaitForExit(5000)
        }
    }
    if ($dbStarted) {
        & $pgCtl -D $data -m fast -w stop
        if ($LASTEXITCODE -ne 0) { Write-Warning "Periksa status database di $state\postgres.log" }
    }
    foreach ($key in $oldEnv.Keys) { [Environment]::SetEnvironmentVariable($key,$oldEnv[$key],'Process') }
    if ($lock) { $lock.Dispose() }
}

