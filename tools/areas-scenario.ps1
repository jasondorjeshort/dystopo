# T621: steps of tools/areas-part.py on the server that the sweep's part areas has: its functions are read out of sweep.ps1, so the command,
# the hosts it may reach and the tile cache (tools/areas-cache.py, checked first) are the sweep's. For the verification of a task with an
# areas step (tools\verify-task.ps1 -Scenario tools\areas-scenario.ps1, which gives VERIFY_SERIAL, VERIFY_PORT and VERIFY_OUT; the steps
# and the server's port then come from AREAS_STEPS and AREAS_PORT), and by hand:
#
#   powershell -ExecutionPolicy Bypass -File tools\areas-scenario.ps1 -Serial emulator-5574 -Port 9071 -Steps list-states,edit-shape
#
# The app under test is the one on the emulator. -Record <file> puts tools/areas-cache.py's recorder (-ServerPort + 1) between the two, for
# making the list of tiles again; the set that lacks a new step's tiles will do for that, since the server's refusals are recorded too.
# -Cache <folder> takes another set, whole or not, that tools/areas-cache.py made. The server writes into it, so the shared cache is refused.
# In -Out: areas.json and the frames, server.log, server.err.log; after a failure also logcat.txt and stats.json, what the app and the
# server saw. Exit code: areas-part.py's (0 when every step is ok), 1 when
# the server did not start, 3 when a step of -Steps was skipped. It stops only what it started, by PID.
param(
    [string]$Steps = $env:AREAS_STEPS,
    [string]$Serial = $env:VERIFY_SERIAL,
    [int]$Port = $(if ($env:VERIFY_PORT) { $env:VERIFY_PORT } else { 0 }),
    [int]$ServerPort = $(if ($env:AREAS_PORT) { $env:AREAS_PORT } else { 8708 }),
    [string]$Out = $env:VERIFY_OUT,
    [string]$DataDir = '',
    [string]$Cache = '',
    [string]$Record = '',
    [switch]$NoBuild,
    [string]$Python = 'python'
)
$ErrorActionPreference = 'Stop'
$repo = Split-Path -Parent $PSScriptRoot
Set-Location $repo
if (-not $Serial -or -not $Port) { throw '-Serial and -Port: the emulator and the PC port that its debug server is forwarded to' }
if (-not $Out) { $Out = Join-Path $repo 'out\areas-scenario' }
$Out = [IO.Path]::GetFullPath($Out)
New-Item -ItemType Directory -Force $Out | Out-Null
$common = & git rev-parse --path-format=absolute --git-common-dir
$main = [IO.Path]::GetFullPath((Split-Path -Parent $common))
if (-not $DataDir) { $DataDir = Join-Path $main 'out' }
if (-not $env:DYSTOPO_CACHE) { $env:DYSTOPO_CACHE = Join-Path $main 'cache' }

$ast = [Management.Automation.Language.Parser]::ParseFile((Join-Path $PSScriptRoot 'sweep.ps1'), [ref]$null, [ref]$null)
foreach ($name in 'Get-AreasServer', 'Find-AreasCache', 'Assert-AreasCache', 'Complete-AreasElevation', 'Find-PiecesState', 'Wait-MapPieces') {
    $f = $ast.Find({ param($n) $n -is [Management.Automation.Language.FunctionDefinitionAst] -and $n.Name -eq $name }, $true)
    if (-not $f) { throw "tools\sweep.ps1 has no $name" }
    . ([scriptblock]::Create($f.Extent.Text))
}
$packs = Join-Path $repo 'out'
if (-not (Test-Path (Join-Path $packs 'rainier-outdoors.pmtiles'))) { $packs = $DataDir }
if ($Cache) {
    $Cache = [IO.Path]::GetFullPath($Cache)
    $set = try { "$(& $Python -I tools/areas-cache.py check --dir $Cache)" | ConvertFrom-Json } catch { $null }
    $no = if (-not $set) { "tools/areas-cache.py check said nothing about $Cache" } elseif ($set.refused) { $set.refused } elseif (-not $set.version) { $set.why }
    if ($no) { Write-Output "refused: $no"; exit 1 }
} else {
    $Cache = Find-AreasCache @((Join-Path $repo 'out'), $DataDir)
    try { Assert-AreasCache $Python $Cache } catch { Write-Output "$($_.Exception.Message)"; exit 1 }
}
if (-not $NoBuild) {
    & .\gradlew.bat :devtool:installDist --no-daemon -q
    if ($LASTEXITCODE -ne 0) { Write-Output 'devtool did not build'; exit 1 }
}
$as = Get-AreasServer $ServerPort $packs $Out $Cache
foreach ($k in $as.env.Keys) { [Environment]::SetEnvironmentVariable($k, $as.env[$k]) }
$started = @()
$code = 1
try {
    $bat = Join-Path $repo 'devtool\build\install\devtool\bin\devtool.bat'
    $p = Start-Process -FilePath $bat -ArgumentList (($as.argv | ForEach-Object { if ($_ -match '\s') { "`"$_`"" } else { $_ } }) -join ' ') -PassThru -WindowStyle Hidden `
        -RedirectStandardOutput (Join-Path $Out 'server.log') -RedirectStandardError (Join-Path $Out 'server.err.log')
    $started += $p
    $up = $false
    foreach ($i in 1..90) {
        if ($p.HasExited) { break }
        try { $null = Invoke-WebRequest -UseBasicParsing -TimeoutSec 5 "http://127.0.0.1:$ServerPort/stats"; $up = $true; break } catch { Start-Sleep 2 }
    }
    if (-not $up) { Write-Output "the server did not answer on port $ServerPort (server.err.log)"; exit 1 }
    $v = (Invoke-WebRequest -UseBasicParsing -TimeoutSec 60 "http://127.0.0.1:$ServerPort/version").Content
    Write-Output "server version: $v; tile cache $Cache; $(Wait-MapPieces $ServerPort 'rainier-outdoors.pmtiles' 300); $(Complete-AreasElevation $Python $Cache $ServerPort)"
    $phone = $as.phone
    if ($Record) {
        $started += Start-Process -FilePath $Python -ArgumentList "-I tools/areas-cache.py record --port $($ServerPort + 1) --to http://127.0.0.1:$ServerPort --log `"$Record`"" -PassThru -WindowStyle Hidden `
            -RedirectStandardError (Join-Path $Out 'record.err.log')
        Start-Sleep 2
        $phone = "http://10.0.2.2:$($ServerPort + 1)"
    }
    $argv = @('-I', 'tools/areas-part.py', '--serial', $Serial, '--port', "$Port", '--server', $phone, '--out', (Join-Path $Out 'areas.json'))
    if ($Steps) { $argv += @('--steps', ($Steps -replace '\s+', ',')) } # a list typed without quotes comes with blanks
    & $Python $argv
    $code = $LASTEXITCODE
    if ($code -eq 0 -and $Steps) { # areas-part.py is green with a step that it skipped: here it was asked for by name
        $skipped = @((Get-Content -Raw -Encoding UTF8 (Join-Path $Out 'areas.json') | ConvertFrom-Json).steps | Where-Object { $_.skipped })
        foreach ($s in $skipped) { Write-Output "$($s.step) was not run: $($s.skipped)" }
        if ($skipped.Count) { $code = 3 }
    }
    if ($code -ne 0) {
        # what the app and the server saw, before both are gone
        try { (Invoke-WebRequest -UseBasicParsing -TimeoutSec 20 "http://127.0.0.1:$ServerPort/stats").Content | Out-File -Encoding utf8 (Join-Path $Out 'stats.json') } catch { Write-Output "stats: $($_.Exception.Message)" }
        $sdk = $env:ANDROID_HOME
        $props = @((Join-Path $repo 'local.properties'), (Join-Path $main 'local.properties')) | Where-Object { Test-Path $_ } | Select-Object -First 1
        if ($props) { $line = @(@(Get-Content $props) -match '^sdk\.dir=')[0]; if ($line) { $sdk = $line.Substring(8).Replace('\\', '\').Replace('\:', ':') } }
        if ($sdk) { & (Join-Path $sdk 'platform-tools\adb.exe') -s $Serial logcat -d -v time | Out-File -Encoding utf8 (Join-Path $Out 'logcat.txt') }
    }
} finally {
    foreach ($x in $started) { & taskkill.exe /T /F /PID $x.Id 2>$null | Out-Null }
}
exit $code
