# The emulator guard (T231; T492 stops on the host's headroom). tools\android-emu.ps1 starts one beside every emulator it
# boots or adopts, hidden and detached, and records its PID in the emulator's lock as guardPid. It watches that one
# emulator, and the PC:
#
#   - the PC's free (available) physical RAM and its commit headroom (the commit limit less the commit charge: what can
#     still be allocated before the paging file is full, finding 2026-10-31); when either stays under -FloorGB for
#     -FloorSeconds in a row it stops the emulator, unless another guarded emulator holds more private bytes (that one's
#     guard goes first, and the next reads see the RAM back): with two emulators up, the larger alone is stopped.
#   - a backstop on its qemu process's private bytes (from the PID in the lock, -LockFile), against one emulator that
#     runs away while the PC still has room: past it the emulator is stopped at once. -LimitGB gives it; 0 scales it to
#     the PC's physical RAM: half of what the floor leaves, and never under 8 GB (Get-Backstop says why).
#
# The emulator's own size is no longer a stop below the backstop (T492, the owner's "Adaptive stop", 2026-12-13): the
# sweep's parts passed a fixed 12 GB while free RAM stayed over 11.5 GB (finding 2026-11-05-emulator-private-bytes-grow-
# per-cold-launch); the sweep reboots its emulator past its reboot line instead, between parts and between steps.
#
# A stop is the one emulator-stop.js does: `adb -s <serial> emu kill` when the console answers with the lock's AVD, then,
# if the PID still runs after 20 s, the PID itself, and the lock's emulator.exe parent likewise; each only after checking
# the PID still runs an emulator image (qemu-system-*, emulator*). Never by name or command line (CLAUDE.md; finding
# 2026-10-10-kill-by-command-line-substring). The lock is removed once the emulator is gone. Each stop is a line, with
# the figures, in the lock folder's stop.log and in -Log (out\emulator-guard-<avd>.log in the booting checkout).
#
# The guard ends with its emulator: when the lock's PID no longer runs an emulator image, when the lock file is gone or
# names another PID, when the lock still boots and the script that wrote it has gone, or after a stop. It writes
# nothing into the lock. Not run by hand; docs/reference/android-emulator.md, The emulator cap.
#
# Test mode (T492): -Decide <file> prints the stop decision for the figures in that JSON file and exits, touching
# nothing: no lock, no process, no adb. Its input: privGB, freeGB, commitGB (null: not read), floorGB, limitGB (0: scaled), physicalGB,
# underSeconds (how long the PC has been under the floor, null when it is not), floorSeconds, and others: the private GB
# of the other guarded emulators ([{serial, privGB}]). It prints {action: none|wait|defer|stop, reason, backstopGB, low,
# deferTo}. python -I tools/test_android_emu_guard.py drives it.
param(
    [string]$LockFile = '',
    [string]$Serial = '',
    [string]$Avd = '',
    [double]$LimitGB = 0,
    [double]$FloorGB = 0,
    [string]$Log = '',
    [string]$Adb = '',
    [int]$FloorSeconds = 30,
    [int]$IntervalSeconds = 2,
    [string]$Decide = ''
)
$ErrorActionPreference = 'Stop'

# The backstop on one emulator's private bytes, in GB: -LimitGB when given, else half of the physical RAM the floor
# leaves, so two emulators (the two lanes a wave runs) each at the backstop still leave the floor free; never under 8 GB,
# T231's fixed limit (a boot of 4.6 to 4.9 GB and about six debug cold starts), so a small PC still runs a part. 22 GB on
# the second PC (48 GB): over the 14.1 GB T486 measured at the worst, which the reboots between steps now keep far below.
function Get-Backstop([double]$physicalGB, [double]$floorGB, [double]$limitGB) {
    if ($limitGB -gt 0) { return $limitGB }
    [math]::Max(8.0, [math]::Round(($physicalGB - $floorGB) / 2, 1))
}

# The decision for one read. $others: the private GB of the other guarded emulators. Returns action none (over the
# floor), wait (under it for less than $floorSeconds), defer (under it, but a larger guarded emulator goes first) or
# stop, with the reason a stop line carries.
function Get-GuardDecision([double]$privGB, [double]$freeGB, $commitGB, [double]$floorGB, [double]$backstopGB,
                           $underSeconds, [int]$floorSeconds, $others) {
    $f = { param($v) '{0:n1} GB' -f [double]$v }
    $figures = "free RAM $(& $f $freeGB), commit headroom $(if ($null -eq $commitGB) { 'not read' } else { & $f $commitGB }), floor $floorGB GB; private $(& $f $privGB), backstop $backstopGB GB"
    if ($privGB -gt $backstopGB) {
        return @{ action = 'stop'; low = $false; reason = "private bytes $(& $f $privGB) over the backstop $backstopGB GB ($figures)" }
    }
    $short = @()
    if ($freeGB -lt $floorGB) { $short += 'free RAM' }
    if ($null -ne $commitGB -and [double]$commitGB -lt $floorGB) { $short += 'commit headroom' }
    if (-not $short.Count) { return @{ action = 'none'; low = $false; reason = '' } }
    $what = $short -join ' and '
    if ($null -eq $underSeconds -or [double]$underSeconds -lt $floorSeconds) {
        return @{ action = 'wait'; low = $true; reason = "$what under the floor ($figures)" }
    }
    $bigger = $null
    foreach ($o in @($others)) {
        if ($null -eq $o) { continue }
        if ([double]$o.privGB -gt $privGB -and ($null -eq $bigger -or [double]$o.privGB -gt [double]$bigger.privGB)) { $bigger = $o }
    }
    if ($bigger) {
        return @{ action = 'defer'; low = $true; deferTo = "$($bigger.serial)"; reason = "$what under the floor: $($bigger.serial) holds more ($(& $f $bigger.privGB)) and its guard goes first" }
    }
    @{ action = 'stop'; low = $true; reason = "$what under the floor $floorGB GB for $floorSeconds s, the largest guarded emulator ($figures)" }
}

if ($Decide) {
    $in = Get-Content -Raw -LiteralPath $Decide | ConvertFrom-Json
    $backstop = Get-Backstop ([double]$in.physicalGB) ([double]$in.floorGB) ([double]$in.limitGB)
    $fs = if ($null -ne $in.floorSeconds) { [int]$in.floorSeconds } else { 30 }
    $d = Get-GuardDecision ([double]$in.privGB) ([double]$in.freeGB) $in.commitGB ([double]$in.floorGB) $backstop $in.underSeconds $fs @($in.others)
    $d.backstopGB = $backstop
    [pscustomobject]$d | ConvertTo-Json -Compress
    exit 0
}
foreach ($need in 'LockFile', 'Serial', 'Avd', 'Log', 'Adb') {
    if (-not (Get-Variable -Name $need -ValueOnly)) { throw "-$need is required (android-emu.ps1 starts the guard)" }
}
if ($FloorGB -le 0) { throw '-FloorGB is required (android-emu.ps1 starts the guard)' }

$emuImage = '^(qemu-system-[\w.-]+|emulator\d*)(\.exe)?$'
$lockDir = Split-Path -Parent $LockFile
$stopLog = Join-Path $lockDir 'stop.log'
Add-Type -AssemblyName Microsoft.VisualBasic
$computer = New-Object Microsoft.VisualBasic.Devices.ComputerInfo

function Stamp { (Get-Date).ToUniversalTime().ToString('o') }
function Say([string]$line) {
    try { [IO.File]::AppendAllText($Log, "$(Stamp) $line`n") } catch { }
}
function Gb([double]$bytes) { '{0:n1} GB' -f ($bytes / 1GB) }
function FreeBytes { [double]$computer.AvailablePhysicalMemory }
# The commit headroom in bytes (the Memory counters' Commit Limit less Committed Bytes, read by their raw values: well
# under a millisecond), or $null when the counters cannot be read (then the floor is on free RAM alone).
$script:commitCounters = $null
try {
    $script:commitCounters = @((New-Object System.Diagnostics.PerformanceCounter('Memory', 'Commit Limit')),
        (New-Object System.Diagnostics.PerformanceCounter('Memory', 'Committed Bytes')))
    $null = $script:commitCounters[0].RawValue
} catch { $script:commitCounters = $null }
function CommitHeadroomBytes {
    if (-not $script:commitCounters) { return $null }
    try { [double]($script:commitCounters[0].RawValue - $script:commitCounters[1].RawValue) } catch { $null }
}
function Get-ProcImage([int]$id) {
    if ($id -le 0) { return '' }
    $p = Get-Process -Id $id -ErrorAction SilentlyContinue
    if ($p) { "$($p.ProcessName).exe" } else { '' }
}
function Test-EmuPid([int]$id) { (Get-ProcImage $id) -match $emuImage }
function Read-Lock([string]$file) {
    try { Get-Content -Raw -LiteralPath $file -ErrorAction Stop | ConvertFrom-Json } catch { $null }
}
function Native {
    $ErrorActionPreference = 'Continue'
    $exe = $args[0]
    $rest = @($args | Select-Object -Skip 1)
    & $exe @rest 2>&1 | ForEach-Object { "$_" }
}
function Wait-Gone([int]$id, [int]$seconds) {
    $deadline = (Get-Date).AddSeconds($seconds)
    while ((Test-EmuPid $id) -and (Get-Date) -lt $deadline) { Start-Sleep -Milliseconds 250 }
    -not (Test-EmuPid $id)
}

# Stops this guard's emulator; returns how.
function Stop-Emulator($lock) {
    $qemu = [int]$lock.pid
    $how = ''
    $name = @(Native $Adb -s $Serial emu avd name | ForEach-Object { $_.Trim() })
    if ($name -contains $Avd) {
        Native $Adb -s $Serial emu kill | Out-Null
        if (Wait-Gone $qemu 20) { $how = 'console kill' }
    }
    if (-not $how -and (Test-EmuPid $qemu)) {
        try { Stop-Process -Id $qemu -Force -ErrorAction Stop } catch { }
        if (Wait-Gone $qemu 5) { $how = "pid $qemu terminated" }
    }
    if ($lock.emulatorPid -and (Test-EmuPid ([int]$lock.emulatorPid))) {
        if (-not (Wait-Gone ([int]$lock.emulatorPid) 5)) {
            try { Stop-Process -Id ([int]$lock.emulatorPid) -Force -ErrorAction Stop } catch { }
        }
    }
    if (Test-EmuPid $qemu) { return "could not stop it: pid $qemu still runs; lock kept" }
    $now = Read-Lock $LockFile
    if ($now -and [int]$now.pid -eq $qemu) { Remove-Item -LiteralPath $LockFile -Force -ErrorAction SilentlyContinue }
    "stopped by $(if ($how) { $how } else { 'pid' }); lock removed"
}

# The other emulators in the lock folder whose guard runs: [{serial, privGB}].
function Get-OtherGuarded {
    foreach ($f in @(Get-ChildItem -LiteralPath $lockDir -Filter 'emulator-*.json' -File -ErrorAction SilentlyContinue)) {
        if ($f.FullName -eq $LockFile) { continue }
        $l = Read-Lock $f.FullName
        if (-not $l -or -not $l.pid -or -not $l.guardPid) { continue }
        if ((Get-ProcImage ([int]$l.guardPid)) -notmatch '^(powershell|pwsh)\.exe$') { continue }
        $p = Get-Process -Id ([int]$l.pid) -ErrorAction SilentlyContinue
        if ($p -and "$($p.ProcessName).exe" -match $emuImage) {
            [pscustomobject]@{ serial = "$($l.serial)"; privGB = [double]$p.PrivateMemorySize64 / 1GB }
        }
    }
}

$who = "$Serial ($Avd)"
$physicalGB = [double]$computer.TotalPhysicalMemory / 1GB
$backstopGB = Get-Backstop $physicalGB $FloorGB $LimitGB
$backstopWhy = if ($LimitGB -gt 0) { 'given' } else { "half of the $('{0:n1}' -f $physicalGB) GB of RAM less the floor, at least 8" }
$c0 = CommitHeadroomBytes
Say "guard pid $PID for $who started: floor $FloorGB GB of free RAM or commit headroom for $FloorSeconds s (the larger emulator first), backstop $backstopGB GB private ($backstopWhy); free now $(Gb (FreeBytes)), commit headroom $(if ($null -eq $c0) { 'not read' } else { Gb $c0 })"
$peak = 0.0
$nextMark = 1GB
$underSince = $null
$deferredTo = ''
$why = ''
while ($true) {
    $lock = Read-Lock $LockFile
    if (-not (Test-Path -LiteralPath $LockFile)) { $why = 'its lock is gone'; break }
    if (-not $lock) { Start-Sleep -Seconds $IntervalSeconds; continue } # torn while being rewritten
    if ($lock.serial -ne $Serial -or $lock.avd -ne $Avd) { $why = "the lock now holds $($lock.serial) ($($lock.avd))"; break }
    if (-not $lock.pid) {
        if ((Get-ProcImage ([int]$lock.bootedBy)) -notmatch '^(powershell|pwsh)\.exe$') { $why = "still booting and its script (pid $($lock.bootedBy)) is gone"; break }
        Start-Sleep -Seconds $IntervalSeconds
        continue
    }
    $qemu = [int]$lock.pid
    $p = Get-Process -Id $qemu -ErrorAction SilentlyContinue
    if (-not $p -or "$($p.ProcessName).exe" -notmatch $emuImage) { $why = "its emulator (pid $qemu) is gone"; break }
    $priv = [double]$p.PrivateMemorySize64
    $free = FreeBytes
    $commit = CommitHeadroomBytes
    if ($priv -gt $peak) { $peak = $priv }
    if ($priv -ge $nextMark) {
        Say "private $(Gb $priv) (pid $qemu), free $(Gb $free), commit headroom $(if ($null -eq $commit) { 'not read' } else { Gb $commit })"
        while ($nextMark -le $priv) { $nextMark += 1GB }
    }
    $low = ($free -lt $FloorGB * 1GB) -or ($null -ne $commit -and $commit -lt $FloorGB * 1GB)
    if ($low -and -not $underSince) { $underSince = Get-Date }
    $underS = if ($underSince) { ((Get-Date) - $underSince).TotalSeconds } else { $null }
    # The others are read only once the floor has held for its seconds (a stop is then near): a folder read every 2 s
    # for nothing would cost the PC what the guard is there to save.
    $others = if ($low -and $underS -ge $FloorSeconds) { @(Get-OtherGuarded) } else { @() }
    $d = Get-GuardDecision ($priv / 1GB) ($free / 1GB) $(if ($null -eq $commit) { $null } else { $commit / 1GB }) $FloorGB $backstopGB $underS $FloorSeconds $others
    $reason = ''
    switch ($d.action) {
        'none' {
            if ($underSince) { Say "free RAM $(Gb $free) and commit headroom $(if ($null -eq $commit) { 'not read' } else { Gb $commit }) back over the floor" }
            $underSince = $null; $deferredTo = ''
        }
        'wait' { if ($underS -lt $IntervalSeconds) { Say "$($d.reason); stopping after $FloorSeconds s of it unless a larger emulator goes first" } }
        'defer' { if ($deferredTo -ne $d.deferTo) { Say $d.reason; $deferredTo = $d.deferTo } }
        'stop' { $reason = $d.reason }
    }
    if ($reason) {
        $owner = if ($lock.owner) { $lock.owner } else { '?' }
        $result = Stop-Emulator $lock
        $line = "guard pid ${PID}: $Serial ($Avd, owner $owner, pid $qemu): $reason; $result"
        Say $line
        try { [IO.File]::AppendAllText($stopLog, "$(Stamp) $line`n") } catch { }
        $why = 'it stopped its emulator'
        break
    }
    Start-Sleep -Seconds $IntervalSeconds
}
Say "guard pid $PID for $who ends: $why (peak private $(Gb $peak))"
