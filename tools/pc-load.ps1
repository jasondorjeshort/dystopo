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
# The rule: launch when the window's minimum available RAM less -CostGB stays over -LineGB (6), paging stays under its
# two backstops (the highest one-minute mean of pages input at most -MaxPagesIn, 32000 a second; the paging file's
# used part rising at most -MaxPagefileRiseMB, 2560, in the window), and the processor queue's highest stays under the
# logical thread count. The paging limits sit at about twice the highest figures T550 recorded with no harm (emulator
# boots, file flushes, the PC writing idle pages out at 8 to 20 GB available); docs/reference/pc-load.md has the
# recording behind each figure.
# Per process it records the working set and private bytes of qemu-system-*, emulator* and java, each java with its role
# read from its command line (the Gradle daemon, a test worker, the Kotlin daemon, ...), and each emulator with the
# serial and owner of its lock in ~/.dystopo/emulators/. The names only label figures: nothing selects a process for any
# action (CLAUDE.md; finding 2026-10-10-kill-by-command-line-substring).
param(
    [switch]$Watch,
    [switch]$Gate,
    [double]$CostGB = 0,
    [double]$LineGB = 6,
    [double]$MaxPagesIn = 32000,
    [double]$MaxPagefileRiseMB = 2560,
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
    $c.pagefile = New-Object Diagnostics.PerformanceCounter('Paging File', '% Usage', '_Total')
    foreach ($k in 'pagesIn', 'pagesOut', 'cpu') { $null = $c[$k].NextValue() } # a rate's first read is 0
    $script:counters = $c
    Update-PagefileSize
}

# The paging files' allocated size in MB (a CIM read of a fifth of a second, so once in a while: a system-managed file
# grows). The used part is the counter's percentage of it: what really sits paged out.
$script:pagefileMB = 0
function Update-PagefileSize {
    try { $script:pagefileMB = [double](@(Get-CimInstance Win32_PageFileUsage -ErrorAction Stop) | Measure-Object AllocatedBaseSize -Sum).Sum } catch { }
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
    $compressed = $null
    foreach ($p in @(Get-Process -ErrorAction SilentlyContinue)) {
        $n = $p.ProcessName
        # The compressed store: pages trimmed from working sets are compressed here before any goes to the paging file.
        if ($n -eq 'Memory Compression') { $compressed = [math]::Round($p.WorkingSet64 / 1MB); continue }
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
        pagefileUsedMB = [math]::Round($c.pagefile.NextValue() / 100 * $script:pagefileMB)
        compressedMB = $compressed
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
# The highest mean of one field over -PagingSeconds, and the sample that ends that stretch. Only full stretches count
# (a stretch at the window's start holding one read of a burst is no minute of it); a window shorter than one stretch
# gives its own mean.
function Get-Sustained($s, [string]$field) {
    $need = [math]::Max(1, [int][math]::Floor($PagingSeconds / $IntervalSeconds))
    $best = $null; $at = $s[-1].t; $lo = 0; $sum = 0.0
    for ($i = 0; $i -lt $s.Count; $i++) {
        $sum += [double]$s[$i].$field
        while (($s[$i].at - $s[$lo].at).TotalSeconds -ge $PagingSeconds) { $sum -= [double]$s[$lo].$field; $lo++ }
        if ($i - $lo + 1 -lt $need) { continue }
        $mean = $sum / ($i - $lo + 1)
        if ($null -eq $best -or $mean -gt $best) { $best = $mean; $at = $s[$i].t }
    }
    if ($null -eq $best) { $best = ($s | Measure-Object $field -Average).Average }
    @{ value = $best; at = $at }
}

# The largest rise of one field inside the window (a later read less the lowest before it), in MB; $null when unread.
function Get-Rise($s, [string]$field) {
    $low = $null; $rise = $null
    foreach ($x in $s) {
        $v = $x.$field
        if ($null -eq $v) { continue }
        if ($null -eq $low -or $v -lt $low) { $low = [double]$v }
        $r = [double]$v - $low
        if ($null -eq $rise -or $r -gt $rise) { $rise = $r }
    }
    $rise
}

function Get-Verdict($samples, [string]$source, [DateTime]$end) {
    $s = @($samples | Sort-Object at)
    $minAvail = ($s | Measure-Object availMB -Minimum).Minimum
    $minAt = ($s | Where-Object { $_.availMB -eq $minAvail } | Select-Object -First 1).t
    $maxIn = ($s | Measure-Object pagesIn -Maximum).Maximum
    $maxInAt = ($s | Where-Object { $_.pagesIn -eq $maxIn } | Select-Object -First 1).t
    # Paging. The page rates count file-backed pages too: emulator boots read 2,000 to 52,000 pages a second (16,800 a
    # second over a minute with two booting) and a flushed file wrote 22,500 in one read, with no pressure (T550's
    # recording); and the PC writes idle pages to the paging file at 20 GB available as at 8. So pages input are judged
    # by the minute (the highest mean over -PagingSeconds), pages output only reported, and the paging file by its rise.
    $sustIn = Get-Sustained $s 'pagesIn'
    $sustOut = Get-Sustained $s 'pagesOut'
    $maxOut = ($s | Measure-Object pagesOut -Maximum).Maximum
    $pfRise = Get-Rise $s 'pagefileUsedMB'
    $cmpRise = Get-Rise $s 'compressedMB'
    $pfMax = ($s | Where-Object { $null -ne $_.pagefileUsedMB } | Measure-Object pagefileUsedMB -Maximum).Maximum
    $cpu = $s | Measure-Object cpuPct -Average -Maximum
    $maxQueue = ($s | Measure-Object queue -Maximum).Maximum
    $minHead = ($s | ForEach-Object { $_.commitLimitMB - $_.commitMB } | Measure-Object -Minimum).Minimum
    $afterGB = $minAvail / 1024 - $CostGB
    $reasons = @()
    $g = { param($v) [math]::Round([double]$v, 1) }
    if ($afterGB -le $LineGB) {
        $reasons += "the minimum available in the window $(& $g ($minAvail / 1024)) GB less a lane of $CostGB GB leaves $(& $g $afterGB) GB, not over the $LineGB GB line"
    }
    if ($sustIn.value -gt $MaxPagesIn) {
        $reasons += "pages input averaged $(& $g $sustIn.value)/s over $PagingSeconds s, over $MaxPagesIn/s: the PC is paging in"
    }
    if ($null -ne $pfRise -and $pfRise -gt $MaxPagefileRiseMB) {
        $reasons += "the used part of the paging file rose $([math]::Round($pfRise)) MB in the window, over $MaxPagefileRiseMB MB: the PC is paging out"
    }
    if ($maxQueue -ge $Threads) {
        $reasons += "the processor queue reached $maxQueue, not under the $Threads logical threads"
    }
    $ok = -not $reasons.Count
    if ($ok) {
        $reasons += "available stays $(& $g $afterGB) GB after a lane of $CostGB GB (line $LineGB), pages input at most $(& $g $sustIn.value)/s over $PagingSeconds s (limit $MaxPagesIn), the paging file rose $(if ($null -eq $pfRise) { 'unread' } else { "$([math]::Round($pfRise)) MB" }) (limit $MaxPagefileRiseMB), queue at most $maxQueue of $Threads"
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
        pagesInSustained = & $g $sustIn.value
        pagesInSustainedAt = $sustIn.at
        pagesInLimit = $MaxPagesIn
        pagingSeconds = $PagingSeconds
        maxPagesOutPerSec = & $g $maxOut
        pagesOutSustained = & $g $sustOut.value
        pagefileUsedGB = if ($null -eq $pfMax) { $null } else { & $g ($pfMax / 1024) }
        pagefileRiseMB = if ($null -eq $pfRise) { $null } else { [math]::Round($pfRise) }
        pagefileRiseLimitMB = $MaxPagefileRiseMB
        compressedRiseMB = if ($null -eq $cmpRise) { $null } else { [math]::Round($cmpRise) }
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
            Update-PagefileSize
            $nextPrune = $t0.AddMinutes(10)
        }
        $left = $IntervalSeconds * 1000 - ((Get-Date) - $t0).TotalMilliseconds
        if ($left -gt 0) { Start-Sleep -Milliseconds ([int]$left) }
    }
}

throw 'give -Watch or -Gate (with -CostGB, and -Samples <file> to judge a recording)'
