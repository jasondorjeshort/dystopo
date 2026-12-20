# The PC's load, measured (T550): a sampler and a launch gate in place of a fixed lane count. Read-only: it reads the
# machine's counters and the working set and private bytes of the emulator and java processes, and acts on no process.
#
#   -Watch   samples every -IntervalSeconds (5) into a rolling folder, ~/.dystopo/pc-load/ (one JSON line a sample, one
#            file an hour, files past -KeepHours (24) deleted), until stopped by its PID. One watcher a machine: a second
#            refuses while the first still writes. Its PID is in watch.json there.
#   -Gate    prints one JSON object: verdict launch or hold, reasons, and the window's figures. It reads the last
#            -WindowMinutes (10) of the watcher's samples, or samples -SampleSeconds (60) itself when no watcher has
#            written in the last three intervals or the window holds under a minute. -CostGB is the peak a new lane is
#            assumed to add (docs/reference/pc-load.md has the figures per lane kind).
#   -Samples <file>  with -Gate: judges a recorded sample file instead (the window ends at its last sample, or -Now);
#            touches no counter and no process. python -I tools/test_pc_load.py drives it.
#
# The rule: launch when the window's minimum available RAM less -CostGB stays over -LineGB (6), the window's highest
# mean pages input/s over -PagingSeconds (60) stays at or under -MaxPagesIn, and the processor queue's highest stays
# under the logical thread count.
# Per process it records the working set and private bytes of qemu-system-*, emulator* and java, each java with its role
# read from its command line (the Gradle daemon, a test worker, the Kotlin daemon, ...), and each emulator with the
# serial and owner of its lock in ~/.dystopo/emulators/. The names only label figures: nothing selects a process for any
# action (CLAUDE.md; finding 2026-10-10-kill-by-command-line-substring).
param(
    [switch]$Watch,
    [switch]$Gate,
    [double]$CostGB = 0,
    [double]$LineGB = 6,
    [double]$MaxPagesIn = 1000,
    [int]$PagingSeconds = 60,
    [int]$WindowMinutes = 10,
    [int]$SampleSeconds = 60,
    [int]$IntervalSeconds = 5,
    [int]$KeepHours = 24,
    [string]$Dir = '',
    [string]$Samples = '',
    [string]$Now = '',
    [int]$Threads = 0
)
$ErrorActionPreference = 'Stop'
if (-not $Dir) { $Dir = Join-Path $env:USERPROFILE '.dystopo\pc-load' }
$lockDir = Join-Path $env:USERPROFILE '.dystopo\emulators'
if ($Threads -le 0) { $Threads = [Environment]::ProcessorCount }
$inv = [Globalization.CultureInfo]::InvariantCulture

# ---- sampling ----------------------------------------------------------------------------------------------------------
$script:counters = $null
function Open-Counters {
    $c = [ordered]@{}
    $c.avail = New-Object Diagnostics.PerformanceCounter('Memory', 'Available MBytes')
    $c.commit = New-Object Diagnostics.PerformanceCounter('Memory', 'Committed Bytes')
    $c.limit = New-Object Diagnostics.PerformanceCounter('Memory', 'Commit Limit')
    $c.pagesIn = New-Object Diagnostics.PerformanceCounter('Memory', 'Pages Input/sec')
    $c.pagesOut = New-Object Diagnostics.PerformanceCounter('Memory', 'Pages Output/sec')
    $c.cpu = New-Object Diagnostics.PerformanceCounter('Processor', '% Processor Time', '_Total')
    $c.queue = New-Object Diagnostics.PerformanceCounter('System', 'Processor Queue Length')
    foreach ($k in 'pagesIn', 'pagesOut', 'cpu') { $null = $c[$k].NextValue() } # a rate's first read is 0
    $script:counters = $c
}

# A java's role from its command line, read once a PID (a CIM read takes tens of ms).
$script:roles = @{}
function Get-JavaRole([int]$id) {
    if ($script:roles.ContainsKey($id)) { return $script:roles[$id] }
    $cmd = ''
    try { $cmd = "$((Get-CimInstance Win32_Process -Filter "ProcessId=$id" -ErrorAction Stop).CommandLine)" } catch { }
    $role = switch -Regex ($cmd) {
        'KotlinCompileDaemon' { 'kotlin-daemon'; break }
        'GradleDaemon' { 'gradle-daemon'; break }
        'GradleWorkerMain|worker\.org\.gradle\.process' { 'gradle-worker'; break }
        'GradleWrapperMain|gradle-wrapper\.jar|org\.gradle\.launcher\.GradleMain' { 'gradle-client'; break }
        'server\.MainKt' { 'server'; break }
        'devtool' { 'devtool'; break }
        'tilebuild' { 'tilebuild'; break }
        'PrivacyCheck' { 'privacy-check'; break }
        '^$' { 'unreadable'; break } # another session's (session 0) or an elevated process
        default { 'other' }
    }
    $script:roles[$id] = $role
    $role
}

# The emulator locks by qemu PID and emulator.exe PID: serial and owner, to label the figures.
function Get-LockLabels {
    $m = @{}
    foreach ($f in @(Get-ChildItem -LiteralPath $lockDir -Filter 'emulator-*.json' -File -ErrorAction SilentlyContinue)) {
        try { $l = Get-Content -Raw -LiteralPath $f.FullName | ConvertFrom-Json } catch { continue }
        $label = "$($l.serial) $($l.owner)".Trim()
        if ($l.pid) { $m[[int]$l.pid] = $label }
        if ($l.emulatorPid) { $m[[int]$l.emulatorPid] = $label }
    }
    $m
}

function Read-Sample {
    if (-not $script:counters) { Open-Counters }
    $c = $script:counters
    $labels = Get-LockLabels
    $procs = @()
    foreach ($p in @(Get-Process -ErrorAction SilentlyContinue)) {
        $n = $p.ProcessName
        $kind = if ($n -match '^qemu-system') { 'qemu' } elseif ($n -match '^emulator') { 'emulator' } elseif ($n -eq 'java') { 'java' } else { $null }
        if (-not $kind) { continue }
        $role = if ($kind -eq 'java') { Get-JavaRole $p.Id } elseif ($labels.ContainsKey($p.Id)) { $labels[$p.Id] } else { 'no lock' }
        $procs += [ordered]@{ pid = $p.Id; kind = $kind; role = $role
            wsMB = [math]::Round($p.WorkingSet64 / 1MB); privMB = [math]::Round($p.PrivateMemorySize64 / 1MB) }
    }
    $live = @{}; foreach ($q in $procs) { $live[[int]$q.pid] = $true }
    foreach ($k in @($script:roles.Keys)) { if (-not $live.ContainsKey([int]$k)) { $script:roles.Remove($k) } }
    [ordered]@{
        t = (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ')
        availMB = [math]::Round($c.avail.NextValue())
        commitMB = [math]::Round($c.commit.RawValue / 1MB)
        commitLimitMB = [math]::Round($c.limit.RawValue / 1MB)
        pagesIn = [math]::Round($c.pagesIn.NextValue(), 1)
        pagesOut = [math]::Round($c.pagesOut.NextValue(), 1)
        cpuPct = [math]::Round($c.cpu.NextValue(), 1)
        queue = [int]$c.queue.NextValue()
        procs = $procs
    }
}

function Get-WatchState {
    $f = Join-Path $Dir 'watch.json'
    if (-not (Test-Path -LiteralPath $f)) { return $null }
    try { Get-Content -Raw -LiteralPath $f | ConvertFrom-Json } catch { $null }
}

# ---- reading samples ---------------------------------------------------------------------------------------------------
function ConvertFrom-SampleLines([string[]]$lines) {
    foreach ($line in $lines) {
        if (-not $line.Trim()) { continue }
        try { $s = $line | ConvertFrom-Json } catch { continue } # a line torn by a write in progress
        $s | Add-Member -NotePropertyName at -NotePropertyValue ([DateTime]::Parse($s.t, $inv, [Globalization.DateTimeStyles]::AdjustToUniversal)) -Force
        $s
    }
}

function Read-WatchedSamples([DateTime]$from) {
    $files = @(Get-ChildItem -LiteralPath $Dir -Filter 'samples-*.jsonl' -File -ErrorAction SilentlyContinue |
        Where-Object { $_.LastWriteTimeUtc -ge $from } | Sort-Object Name)
    foreach ($f in $files) {
        $lines = @()
        try {
            $fs = [IO.File]::Open($f.FullName, 'Open', 'Read', 'ReadWrite')
            try { $lines = (New-Object IO.StreamReader($fs)).ReadToEnd() -split "`n" } finally { $fs.Dispose() }
        } catch { continue }
        ConvertFrom-SampleLines $lines | Where-Object { $_.at -ge $from }
    }
}

# ---- the gate ----------------------------------------------------------------------------------------------------------
function Get-Verdict($samples, [string]$source, [DateTime]$end) {
    $s = @($samples | Sort-Object at)
    $minAvail = ($s | Measure-Object availMB -Minimum).Minimum
    $minAt = ($s | Where-Object { $_.availMB -eq $minAvail } | Select-Object -First 1).t
    $maxIn = ($s | Measure-Object pagesIn -Maximum).Maximum
    $maxInAt = ($s | Where-Object { $_.pagesIn -eq $maxIn } | Select-Object -First 1).t
    # Pages input/s by the minute: the highest mean over -PagingSeconds. A single read of thousands is an emulator boot
    # reading its image (file-backed pages count too), not memory under pressure; paging under pressure lasts.
    $sustIn = 0.0; $sustAt = $s[0].t; $lo = 0; $sum = 0.0
    for ($i = 0; $i -lt $s.Count; $i++) {
        $sum += [double]$s[$i].pagesIn
        while (($s[$i].at - $s[$lo].at).TotalSeconds -ge $PagingSeconds) { $sum -= [double]$s[$lo].pagesIn; $lo++ }
        $mean = $sum / ($i - $lo + 1)
        if ($mean -gt $sustIn) { $sustIn = $mean; $sustAt = $s[$i].t }
    }
    $cpu = $s | Measure-Object cpuPct -Average -Maximum
    $maxQueue = ($s | Measure-Object queue -Maximum).Maximum
    $minHead = ($s | ForEach-Object { $_.commitLimitMB - $_.commitMB } | Measure-Object -Minimum).Minimum
    $afterGB = $minAvail / 1024 - $CostGB
    $reasons = @()
    $g = { param($v) [math]::Round([double]$v, 1) }
    if ($afterGB -le $LineGB) {
        $reasons += "the window's minimum available $(& $g ($minAvail / 1024)) GB less a lane of $CostGB GB leaves $(& $g $afterGB) GB, not over the $LineGB GB line"
    }
    if ($sustIn -gt $MaxPagesIn) {
        $reasons += "pages input averaged $(& $g $sustIn)/s over $PagingSeconds s, over $MaxPagesIn/s: the PC is paging in"
    }
    if ($maxQueue -ge $Threads) {
        $reasons += "the processor queue reached $maxQueue, not under the $Threads logical threads"
    }
    $ok = -not $reasons.Count
    if ($ok) {
        $reasons += "available stays $(& $g $afterGB) GB after a lane of $CostGB GB (line $LineGB), pages input at most $(& $g $sustIn)/s over $PagingSeconds s (limit $MaxPagesIn; one read $(& $g $maxIn)/s), queue at most $maxQueue of $Threads"
    }
    [ordered]@{
        verdict = if ($ok) { 'launch' } else { 'hold' }
        reasons = @($reasons)
        costGB = $CostGB
        lineGB = $LineGB
        availableAfterGB = & $g $afterGB
        window = [ordered]@{ source = $source; minutes = [math]::Round(($s[-1].at - $s[0].at).TotalMinutes, 1); samples = $s.Count
            from = $s[0].t; to = $s[-1].t }
        minAvailableGB = & $g ($minAvail / 1024)
        minAvailableAt = $minAt
        maxPagesInPerSec = & $g $maxIn
        maxPagesInAt = $maxInAt
        pagesInSustained = & $g $sustIn
        pagesInSustainedAt = $sustAt
        pagesInSeconds = $PagingSeconds
        pagesInLimit = $MaxPagesIn
        cpuPct = [ordered]@{ avg = & $g $cpu.Average; max = & $g $cpu.Maximum }
        queue = [ordered]@{ max = [int]$maxQueue; threads = $Threads }
        minCommitHeadroomGB = & $g ($minHead / 1024)
        laneAddsGB = $CostGB
    }
}

if ($Gate) {
    if ($CostGB -lt 0) { throw '-CostGB is the GB a new lane is assumed to add (0 or more)' }
    $source = ''
    if ($Samples) {
        $all = @(ConvertFrom-SampleLines (Get-Content -LiteralPath $Samples))
        if (-not $all.Count) { throw "no samples in $Samples" }
        $end = if ($Now) { [DateTime]::Parse($Now, $inv, [Globalization.DateTimeStyles]::AdjustToUniversal) } else { ($all | Sort-Object at)[-1].at }
        $win = @($all | Where-Object { $_.at -le $end -and $_.at -gt $end.AddMinutes(-$WindowMinutes) })
        $source = 'file'
    } else {
        $end = (Get-Date).ToUniversalTime()
        $win = @(Read-WatchedSamples $end.AddMinutes(-$WindowMinutes))
        $state = Get-WatchState
        $iv = if ($state -and $state.intervalSeconds) { [int]$state.intervalSeconds } else { $IntervalSeconds }
        $fresh = $win.Count -and (($end - ($win | Sort-Object at)[-1].at).TotalSeconds -le 3 * $iv)
        $span = if ($win.Count) { (($win | Sort-Object at)[-1].at - ($win | Sort-Object at)[0].at).TotalSeconds } else { 0 }
        if ($fresh -and $span -ge 60) {
            $source = 'watch'
        } else {
            $win = @()
            $n = [math]::Max(2, [int][math]::Ceiling($SampleSeconds / $IntervalSeconds))
            for ($i = 0; $i -lt $n; $i++) {
                Start-Sleep -Seconds $IntervalSeconds
                $x = [pscustomobject](Read-Sample)
                $x | Add-Member -NotePropertyName at -NotePropertyValue ([DateTime]::Parse($x.t, $inv, [Globalization.DateTimeStyles]::AdjustToUniversal)) -Force
                $win += $x
            }
            $source = 'sampled'
        }
    }
    if (-not $win.Count) { throw 'no samples in the window' }
    [pscustomobject](Get-Verdict $win $source $end) | ConvertTo-Json -Compress -Depth 4
    exit 0
}

if ($Watch) {
    $null = New-Item -ItemType Directory -Force -Path $Dir
    $state = Get-WatchState
    if ($state -and $state.pid -and [int]$state.pid -ne $PID) {
        $p = Get-Process -Id ([int]$state.pid) -ErrorAction SilentlyContinue
        $last = @(Get-ChildItem -LiteralPath $Dir -Filter 'samples-*.jsonl' -File | Sort-Object LastWriteTimeUtc)[-1]
        $recent = $last -and ((Get-Date).ToUniversalTime() - $last.LastWriteTimeUtc).TotalSeconds -le 3 * [int]$state.intervalSeconds
        if ($p -and $p.ProcessName -match '^(powershell|pwsh)$' -and $recent) {
            throw "a watcher already runs: pid $($state.pid) since $($state.startedAt) ($Dir\watch.json)"
        }
    }
    [ordered]@{ pid = $PID; startedAt = (Get-Date).ToUniversalTime().ToString('o'); intervalSeconds = $IntervalSeconds } |
        ConvertTo-Json -Compress | Set-Content -LiteralPath (Join-Path $Dir 'watch.json') -Encoding ascii
    Open-Counters
    $utf8 = New-Object Text.UTF8Encoding($false)
    $nextPrune = Get-Date
    while ($true) {
        $t0 = Get-Date
        $s = Read-Sample
        $file = Join-Path $Dir ("samples-{0}.jsonl" -f $t0.ToUniversalTime().ToString('yyyyMMddHH'))
        [IO.File]::AppendAllText($file, (([pscustomobject]$s | ConvertTo-Json -Compress -Depth 4) + "`n"), $utf8)
        if ($t0 -ge $nextPrune) {
            $cut = (Get-Date).ToUniversalTime().AddHours(-$KeepHours)
            Get-ChildItem -LiteralPath $Dir -Filter 'samples-*.jsonl' -File | Where-Object { $_.LastWriteTimeUtc -lt $cut } |
                Remove-Item -Force -ErrorAction SilentlyContinue
            $nextPrune = $t0.AddMinutes(10)
        }
        $left = $IntervalSeconds * 1000 - ((Get-Date) - $t0).TotalMilliseconds
        if ($left -gt 0) { Start-Sleep -Milliseconds ([int]$left) }
    }
}

throw 'give -Watch or -Gate (with -CostGB, and -Samples <file> to judge a recording)'
