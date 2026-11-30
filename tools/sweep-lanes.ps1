# T402: the closing sweep in lanes on the two emulators ADR 0070 allows, with one summary and one sheet.
#
#   powershell -ExecutionPolicy Bypass -File tools\sweep-lanes.ps1 -Prev <wave n-1's sweep folder>   # the closing sweep
#   powershell -ExecutionPolicy Bypass -File tools\sweep-lanes.ps1 -ListLanes                         # the plan as JSON
#
# Runs tools\sweep.ps1 four times (its header's T402 paragraph has the inputs):
#   1. build    sweep.ps1 -BuildOnly -Out <sweep>: the data copy, then one after another the debug APK with devtool's,
#               the server's and tilebuild's installs, the release (its copies and apks.json as Build-Release writes
#               them, re-signed from a worktree) and the update part's second release (versionCode +1), into <sweep>\apk.
#               Every lane reads these (-Prebuilt), so the tree is built once and no lane builds beside another lane.
#   2. lanes, at once, each sweep.ps1 -Prebuilt <sweep>\apk -NoSummary -Only <its parts> -Out <sweep>\lanes\<lane>:
#      debug    the default device parts of the debug build (device-boot to two-maps), on its own emulator (-DebugEmuPort,
#               AVD <Avd>-debug), with -SoloGate: bothunits and startup wait after two-maps for the solo window;
#      release  the default device parts of the release build (release to update), on its own emulator (-ReleaseEmuPort,
#               AVD <Avd>-release; device-boot implied, as for any -Only of device parts), -NoBothUnits;
#      jvm      the parts without a device (check to route-sheet, apk-strings), -NoDevice. check runs here, after the
#               build and beside no build: the lanes build nothing (T400's Kotlin daemon heap in gradle.properties).
#   3. solo     once the release and jvm lanes have ended (their emulator stopped and deleted), the runner writes
#               <sweep>\lanes\solo.open and the debug lane runs bothunits (its second emulator is the other of the cap's
#               two) and startup, with nothing beside them: startup's budget (tools/launch-budget.json) was set with
#               nothing beside it, so it is kept and the part runs alone (the rule T402 chose; ADR 0070's timed runs).
#   4. merge    tools/sweep-summary.py --merge-lanes folds the lanes' folders into <sweep> (steps.tsv in run order with a
#               lane column, every file at its one-lane path), meta.json gets `lanes` (per lane its parts, emulator, wall
#               seconds, exit, the guard's peak private bytes and reboots, the solo wait) and `wallSeconds`; then
#               sweep.ps1 -SummaryOnly writes summary.json and the sheet and, with -Prev, runs sweep-diff.py. The folder
#               reads as one sweep's: summary.json's shape is the one-lane sweep's plus `lane` per part, `alsoIn` on
#               device-boot (each device lane boots its own emulator), `lanes` and `wallSeconds`.
# -RerunOf, the retry, the emulator guard and the part ceilings are sweep.ps1's, unchanged inside each lane. A counted rerun
# of some parts is sweep.ps1 -Only <parts> -RerunOf <this sweep> as before (one lane).
# Draft mode passes through: with -FromDraft or -Apk the runner runs sweep.ps1 once with them (the release skill's step 5,
# one lane: its five parts share the draft's one emulator and fresh AVD).
# Ports: the debug lane takes sweep.ps1's defaults (-BasePort 8980, -Port 8990, console 5640 and bothunits' 5642), the
# release lane -BasePort 9400, -Port 9420, console 5650, the jvm lane -BasePort 9440; each lane refuses a port in use.
# Stops only what it started: a lane past -LaneHours is killed by its PID's process tree (taskkill /T), never by name.
# Exit: the summary's (1 when a part failed), 1 when the build failed (no lane runs then; the summary says why).
[CmdletBinding(PositionalBinding = $false)]
param(
    [string]$Date = (Get-Date -Format 'yyyyMMdd-HHmm'),
    [string]$Out = '',
    [string]$Prev = '',
    [string[]]$First = @(),
    [string]$DiffArgs = '',
    [string[]]$Skip = @(),
    [switch]$NoDaemon,
    [string]$DataDir = '',
    [string]$PrevRelease = '',
    [string]$Channel = 'chrome',
    [string]$AvdHome = '',
    [string]$Avd = '',
    [double]$WaitForSlot = 60,
    [double]$EmuLimitGB = 0,
    [double]$EmuRebootGB = 0,
    [int]$EmuMemory = 0,
    [int]$DebugEmuPort = 5640,
    [int]$DebugBasePort = 8980,
    [int]$DebugPort = 8990,
    [int]$ReleaseEmuPort = 5650,
    [int]$ReleaseBasePort = 9400,
    [int]$ReleasePort = 9420,
    [int]$JvmBasePort = 9440,
    [double]$LaneHours = 4,
    [string]$FromDraft = '',
    [string]$DraftDir = '',
    [string]$Apk = '',
    [switch]$ListLanes
)
$ErrorActionPreference = 'Stop'
$repo = Split-Path -Parent $PSScriptRoot
Set-Location $repo
$sweep = Join-Path $repo 'tools\sweep.ps1'
foreach ($jdk in @('C:\Program Files\Eclipse Adoptium\jdk-21.0.12.101-hotspot', 'C:\Program Files\Java\jdk-21')) {
    if (-not $env:JAVA_HOME -and (Test-Path $jdk)) { $env:JAVA_HOME = $jdk }
}

function Quote([string]$a) {
    if ($a -eq '') { return '""' }
    if ($a -match '[\s"]') { return '"' + ($a -replace '"', '\"') + '"' }
    $a
}
# The arguments every sweep.ps1 run of this runner shares (only the ones given, so sweep.ps1's defaults stand).
$common = @('-Date', $Date, '-Channel', $Channel)
if ($NoDaemon) { $common += '-NoDaemon' }
if ($DataDir) { $common += @('-DataDir', $DataDir) }
if ($PrevRelease) { $common += @('-PrevRelease', $PrevRelease) }
if ($AvdHome) { $common += @('-AvdHome', $AvdHome) }
if ($EmuLimitGB) { $common += @('-EmuLimitGB', "$EmuLimitGB") }
if ($EmuRebootGB) { $common += @('-EmuRebootGB', "$EmuRebootGB") }
if ($EmuMemory) { $common += @('-EmuMemory', "$EmuMemory") }
$common += @('-WaitForSlot', "$WaitForSlot")

# Draft mode: one sweep.ps1 run with the draft's inputs (the header says why).
if ($FromDraft -or $Apk) {
    if ($ListLanes) { throw '-ListLanes plans the laned closing sweep; a draft check is one sweep.ps1 run' }
    $argv = @('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', $sweep) + $common
    if ($FromDraft) { $argv += @('-FromDraft', $FromDraft) }
    if ($DraftDir) { $argv += @('-DraftDir', $DraftDir) }
    if ($Apk) { $argv += @('-Apk', $Apk) }
    if ($Out) { $argv += @('-Out', $Out) }
    if ($Avd) { $argv += @('-Avd', $Avd) }
    if ($Prev) { $argv += @('-Prev', $Prev) }
    if ($First.Count) { $argv += @('-First', ($First -join ',')) }
    if ($DiffArgs) { $argv += @('-DiffArgs', $DiffArgs) }
    if ($Skip.Count) { $argv += @('-Skip', ($Skip -join ',')) }
    & powershell.exe @argv
    exit $LASTEXITCODE
}

# --- the plan: sweep.ps1's own parts, split by what they need ---------------------------------------------
$Skip = @($Skip | ForEach-Object { $_ -split ',' } | Where-Object { $_ })
$listed = (& powershell.exe -NoProfile -ExecutionPolicy Bypass -File $sweep -ListParts | Out-String | ConvertFrom-Json).parts
foreach ($p in $Skip) { if (@($listed | Where-Object { $_.name -eq $p }).Count -eq 0) { throw "unknown part '$p'" } }
$default = @($listed | Where-Object { $_.default -and -not $_.phone -and $Skip -notcontains $_.name })
$solo = @('bothunits', 'startup')
if (-not $Avd) { $Avd = 'dystopo35-sweep-' + (Get-Date -Format 'yyyyMMdd') }
$lanes = @(
    [ordered]@{ name = 'debug'; parts = @($default | Where-Object { $_.device -and $_.build -eq 'debug' } | ForEach-Object { $_.name })
        emuPort = $DebugEmuPort; port = $DebugPort; basePort = $DebugBasePort; avd = "$Avd-debug" },
    [ordered]@{ name = 'release'; parts = @($default | Where-Object { $_.device -and $_.build -eq 'release' } | ForEach-Object { $_.name })
        emuPort = $ReleaseEmuPort; port = $ReleasePort; basePort = $ReleaseBasePort; avd = "$Avd-release" },
    [ordered]@{ name = 'jvm'; parts = @($default | Where-Object { -not $_.device } | ForEach-Object { $_.name })
        emuPort = $null; port = $null; basePort = $JvmBasePort; avd = $null }
)
if ($ListLanes) {
    [ordered]@{ schema = 1; build = 'sweep.ps1 -BuildOnly'; lanes = $lanes; solo = @($solo | Where-Object { $lanes[0].parts -contains $_ }); soloLane = 'debug' } | ConvertTo-Json -Depth 4 -Compress
    exit 0
}
if (@($DebugEmuPort, $ReleaseEmuPort) -contains 5554) { throw 'console 5554 is the coordinator''s emulator; pick another' }

# --- the sweep folder, as sweep.ps1 resolves -Out -------------------------------------------------------
if (-not $Out) { $Out = Join-Path 'out' "sweep-$Date" }
if ([IO.Path]::IsPathRooted($Out)) { throw "-Out must be relative to the checkout (such as out\sweep-w51), not '$Out'" }
$outRel = $Out.TrimEnd('\', '/')
$outAbs = [IO.Path]::GetFullPath((Join-Path $repo $outRel))
if (-not $outAbs.StartsWith($repo.TrimEnd('\') + '\', [StringComparison]::OrdinalIgnoreCase)) { throw "-Out must stay inside the checkout ($repo), not '$Out'" }
if (Test-Path -LiteralPath (Join-Path $outAbs 'steps.tsv')) { throw "$outRel holds a sweep already; name a new -Out" }
$laneRoot = Join-Path $outAbs 'lanes'
New-Item -ItemType Directory -Force $laneRoot | Out-Null
$gate = Join-Path $laneRoot 'solo.open'
$t0 = Get-Date
$wall = [Diagnostics.Stopwatch]::StartNew()
function Say([string]$t) { Write-Host ("[lanes {0}] {1}" -f (Get-Date -Format 'HH:mm:ss'), $t) }

# Starts one sweep.ps1 run with its output in lanes\<name>.log; returns the process.
function Start-Sweep([string]$name, [string[]]$argv) {
    $all = @('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', $sweep) + $argv
    $p = Start-Process -FilePath 'powershell.exe' -ArgumentList (($all | ForEach-Object { Quote $_ }) -join ' ') -NoNewWindow -PassThru `
        -RedirectStandardOutput (Join-Path $laneRoot "$name.log") -RedirectStandardError (Join-Path $laneRoot "$name.err.log") -WorkingDirectory $repo
    $null = $p.Handle # ExitCode after the wait
    Say "$name started (PID $($p.Id))"
    $p
}
function Stop-Tree([int]$id) { $null = & taskkill.exe /PID $id /T /F 2>&1 }

# --- 1. the build ----------------------------------------------------------------------------------------
$b = Start-Sweep 'build' (@('-BuildOnly', '-Out', $outRel) + $common)
$deadline = (Get-Date).AddHours(1.5)
while (-not $b.WaitForExit(5000)) { if ((Get-Date) -gt $deadline) { Stop-Tree $b.Id; Say 'the build ran past 1.5 h: killed by its PID'; break } }
$buildS = [math]::Round($wall.Elapsed.TotalSeconds, 1)
$prebuilt = Join-Path $outAbs 'apk'
$pb = try { Get-Content -Raw (Join-Path $prebuilt 'prebuilt.json') | ConvertFrom-Json } catch { $null }
$laneInfo = @([ordered]@{ name = 'build'; parts = @(); wallSeconds = $buildS; exit = $(if ($b.HasExited) { $b.ExitCode } else { 'timeout' }); seconds = $(if ($pb) { $pb.seconds } else { $null }) })
Say "the build ended in $buildS s (exit $($laneInfo[0].exit))"

function Write-Meta([double]$wallS) {
    $m = [ordered]@{}
    $lm = Join-Path $laneRoot 'debug\meta.json'
    foreach ($src in @($lm, (Join-Path $outAbs 'meta.json'))) {
        if (Test-Path -LiteralPath $src) { (Get-Content -Raw -LiteralPath $src | ConvertFrom-Json).PSObject.Properties | ForEach-Object { $m[$_.Name] = $_.Value }; break }
    }
    $m['startedAt'] = $t0.ToString('s')
    $m['laned'] = $true
    $m['wallSeconds'] = [math]::Round($wallS, 1)
    $m['lanes'] = $script:laneInfo
    $m | ConvertTo-Json -Depth 6 | Set-Content -Encoding utf8 (Join-Path $outAbs 'meta.json')
}
function Write-SummaryOnly {
    $argv = @('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', $sweep, '-SummaryOnly', '-Out', $outRel, '-Channel', $Channel)
    if ($Prev) { $argv += @('-Prev', $Prev) }
    if ($First.Count) { $argv += @('-First', ($First -join ',')) }
    if ($DiffArgs) { $argv += @('-DiffArgs', $DiffArgs) }
    & powershell.exe @argv | Out-Host
    $LASTEXITCODE
}
if ("$($laneInfo[0].exit)" -ne '0' -or -not $pb) {
    $why = @(Get-Content (Join-Path $laneRoot 'build.log') -ErrorAction SilentlyContinue | Where-Object { $_ -match '-BuildOnly failed' }) | Select-Object -Last 1
    [IO.File]::WriteAllText((Join-Path $outAbs 'steps.tsv'), "sweep`terror`t$buildS`tthe build failed, no lane ran: $(if ($why) { $why.Trim() } else { 'see lanes\build.log' })`r`n", (New-Object Text.UTF8Encoding $false))
    Write-Meta $wall.Elapsed.TotalSeconds
    $null = Write-SummaryOnly
    exit 1
}

# --- 2. the lanes ------------------------------------------------------------------------------------------
$procs = [ordered]@{}
foreach ($l in $lanes) {
    if (-not $l.parts.Count) { continue }
    $argv = @('-Out', (Join-Path $outRel "lanes\$($l.name)"), '-Prebuilt', $prebuilt, '-NoSummary', '-Only', ($l.parts -join ','), '-BasePort', "$($l.basePort)") + $common
    if ($l.name -eq 'jvm') { $argv += '-NoDevice' }
    else { $argv += @('-EmuPort', "$($l.emuPort)", '-Port', "$($l.port)", '-Avd', $l.avd) }
    if ($l.name -eq 'debug') { $argv += @('-SoloGate', $gate) }
    if ($l.name -eq 'release') { $argv += '-NoBothUnits' }
    $l['startedAt'] = (Get-Date).ToString('s')
    $l['startS'] = [math]::Round($wall.Elapsed.TotalSeconds, 1)
    $procs[$l.name] = Start-Sweep $l.name $argv
}
$deadline = (Get-Date).AddHours($LaneHours)
$ended = @{}
while ($true) {
    foreach ($k in @($procs.Keys)) {
        if (-not $ended.ContainsKey($k) -and $procs[$k].HasExited) {
            $ended[$k] = [math]::Round($wall.Elapsed.TotalSeconds, 1)
            Say "$k ended (exit $($procs[$k].ExitCode)) at $($ended[$k]) s"
        }
    }
    # 3. the solo window: once every lane but the debug one has ended.
    if (-not (Test-Path -LiteralPath $gate) -and @($procs.Keys | Where-Object { $_ -ne 'debug' -and -not $ended.ContainsKey($_) }).Count -eq 0) {
        Set-Content -Encoding ascii $gate (Get-Date).ToString('s')
        $script:gateS = [math]::Round($wall.Elapsed.TotalSeconds, 1)
        Say "the solo window is open (bothunits and startup run in the debug lane with nothing beside them)"
    }
    if ($ended.Count -eq $procs.Count) { break }
    if ((Get-Date) -gt $deadline) {
        foreach ($k in @($procs.Keys)) { if (-not $ended.ContainsKey($k)) { Stop-Tree $procs[$k].Id; $ended[$k] = 'killed'; Say "$k ran past -LaneHours $LaneHours`: killed by its PID's tree" } }
        break
    }
    Start-Sleep -Seconds 5
}
$lanesS = $wall.Elapsed.TotalSeconds

# Per lane: its wall time, exit, and the guard's figures (device\emu-private.tsv, emu-reboots.log, solo-gate.json).
foreach ($l in $lanes) {
    if (-not $procs.Contains($l.name)) { continue }
    $dir = Join-Path $laneRoot $l.name
    $e = [ordered]@{ name = $l.name; parts = $l.parts; startedAt = $l.startedAt; wallSeconds = $(if ($ended[$l.name] -is [double]) { [math]::Round($ended[$l.name] - $l.startS, 1) } else { $null })
        exit = $(if ($procs[$l.name].HasExited) { $procs[$l.name].ExitCode } else { 'killed' }) }
    if ($l.emuPort) {
        $e.emulator = "emulator-$($l.emuPort)"; $e.avd = $l.avd
        $rows = @(Import-Csv -Delimiter "`t" (Join-Path $dir 'device\emu-private.tsv') -ErrorAction SilentlyContinue)
        $peaks = @($rows | Where-Object { $_.peakGB } | ForEach-Object { [double]$_.peakGB })
        $e.emuPeakGB = if ($peaks.Count) { ($peaks | Measure-Object -Maximum).Maximum } else { $null }
        $top = $rows | Where-Object { $_.peakGB } | Sort-Object { [double]$_.peakGB } -Descending | Select-Object -First 1
        $e.emuPeakPart = if ($top) { $top.part } else { $null }
        $e.emuReboots = @(Get-Content (Join-Path $dir 'device\emu-reboots.log') -ErrorAction SilentlyContinue | Where-Object { $_ -match 'rebooted|failed' }).Count
    }
    $sg = try { Get-Content -Raw (Join-Path $dir 'solo-gate.json') | ConvertFrom-Json } catch { $null }
    if ($sg) { $e.soloWaitS = $sg.waitedS; $e.soloOpenedAtS = $script:gateS }
    $laneInfo += $e
}

# --- 4. one sweep folder, one summary ----------------------------------------------------------------------
$py = @('-I', (Join-Path $repo 'tools\sweep-summary.py'), $outAbs, '--merge-lanes') + @($lanes | Where-Object { $procs.Contains($_.name) } | ForEach-Object { '--lane'; "$($_.name)=$(Join-Path $laneRoot $_.name)" })
& python @py | Out-Host
Write-Meta $lanesS
$code = Write-SummaryOnly
Say ("laned sweep {0}: lanes and build {1:N0} s wall, {2:N0} s with the summary; exit {3}" -f $outRel, $lanesS, $wall.Elapsed.TotalSeconds, $code)
foreach ($e in $laneInfo) { Say ("  {0,-8} {1,7} s exit {2}{3}" -f $e.name, $e.wallSeconds, $e.exit, $(if ($e.emuPeakGB) { ", emulator peak $($e.emuPeakGB) GB ($($e.emuPeakPart)), $($e.emuReboots) reboot(s)" } else { '' })) }
exit $code
