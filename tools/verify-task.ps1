# The verifier's mechanical half as one command (T246; idea 2026-11-08, cheaper verification). Given a task id and the
# brief's machine facts, it runs, in order, and stops at the first step that fails (naming it; -Continue runs on):
#   fetch     git fetch --prune origin in the main checkout
#   worktree  the detached worktree <WorktreeRoot>\<Task>-verify at origin/task/<Task> (git worktree add --detach); one
#             that already exists and is clean is moved to origin/task/<Task> instead (the rerun after a rebase)
#   base      whether origin/main moved since the branch forked (merge-base): moved is a failure that names the count,
#             which the verifier reports ("behind by N") and reruns with -AllowBehind: nobody rebases a pushed branch
#             (the harness refuses every force push), the coordinator's --no-ff merge integrates main, and only a
#             conflict sends the implementer a git merge origin/main and a plain push
#   step-names (T560, -Steps <names>) each name read against FEATURE_STEPS in the branch's own tools/android-ui.py: an
#             unknown one fails here, before check
#   privacy   the branch's commit messages (git log origin/main..origin/task/<Task> --format=%B), and -ReportFile, through
#             java tools/PrivacyCheck.java scan; any hit fails
#   data      local.properties and the Rainier packs (rainier-dem, rainier-outdoors) copied from the main checkout into
#             the worktree (copies, never links: CLAUDE.md, Working in parallel)
#   check     gradlew check --no-daemon in the worktree; the test counts read from every TEST-*.xml under */build/test-results
#   slot      the console port's shape and owner (a serial running another AVD fails it), and the emulators adb lists
#             against the machine's cap (emulators.max in .claude/hooks/policy.json), as a note; it waits for nothing
#             (T375: the boot waits, under android-emu.ps1's mutex and its waiters' order)
#   boot      tools\android-emu.ps1 -Build with the brief's AVD, AVD home, console and host ports, -Owner and -Server
#             (and -PrivateLimitGB when given), from the worktree, so the APK is the branch's; T375: -WaitForSlot
#             -SlotWaitMinutes (60), so at the cap it waits for a slot, and its ceiling grows by that wait
#   tour      python -I tools/android-check.py --views-file tools/android-tour.txt --server <Server>: views ok, the sheet
#   ui-<part> python -I tools/android-ui.py <part> for each of -Parts (with --serial, --port, --out and -UiArgs)
#   release-apk (T560, -Steps) gradlew :androidApp:assembleRelease --no-daemon in the worktree, after check and the boot's
#             debug build have ended, with the version properties tools\sweep.ps1 gives its own: install-map installs it
#   steps     (T560, -Steps) python -I tools/android-ui.py features --feature-steps <names> --apk <that APK> on this run's
#             emulator; every step that ran is listed with its result, and a named one that did not run fails it
#   sweep     (T296, -SweepThrough <part>) tools\sweep.ps1 from its first part through <part>, in the order the branch's
#             sweep.ps1 -ListParts prints (never an order written here), -Skip for every later part and for the sweep's
#             own check (this script's check step is that), -NoBothUnits unless <part> is bothunits, on the brief's AVD
#             and ports: the part meets the state the earlier parts leave. boot, tour and stop are then skipped (the
#             sweep boots, tours and stops its own emulator); T375: -WaitForSlot -SlotWaitMinutes goes to the sweep, whose
#             boots wait, and the step's ceiling grows by a wait per emulator plus one for a reboot.
#   map       (T401, -Mapped and/or -SweepParts <parts>) the sweep parts to run: tools/sweep-parts.py's answer for the
#             branch's files (origin/main...<branch>, or -Commit's own; the branch's own map when it has one) with the
#             brief's -SweepParts beside it; when the answer is every device part only the brief's parts run and the note
#             says the closing sweep's gate covers the rest; when the launch path changed, startup joins the set, and it
#             runs only when the PC is alone (no other emulator, no other Gradle build; ADR 0070), else the note reads
#             "startup not judged: PC busy". sweep then runs tools\sweep.ps1 -Only <the set> on the brief's AVD and ports.
#   startup   (T401, when the set held startup) the sweep's startup.json judged against the branch's launch budget
#             (sweep-parts.py --judge-startup: android-startup.py's own check), and the PC read alone again at the end
#   chk-<n>   (T296, -Checks <file>) each check of a Checks file: a command's exit code, a test count, a JSON path's value
#   scenario  (T474, -Scenario <file>) the brief's scenario script (.py by python -I, .ps1 by powershell -File) in the
#             worktree, after the checks and before the stop: on this run's emulator when it booted (VERIFY_SERIAL and
#             VERIFY_PORT set), else with none; VERIFY_OUT (<Out>\scenario, for its PNGs), VERIFY_WT and VERIFY_TASK
#             always; its output captured for judge-input.md; a non-zero exit fails it
#   stop      android-emu.ps1 -Stop -Delete of the same emulator (runs whenever boot ran, also after a failure;
#             -KeepEmulator leaves it running for the agent's own scenario and prints the stop command)
#   guard     the guard log's lowest free RAM, lowest commit headroom (T492) and peak private bytes since the boot
#             (out\emulator-guard-<Avd>.log in the worktree) and any stop.log line naming this emulator (emulators.lockDir);
#             a stop.log line fails it
#   judge-input (T474) <Out>\judge-input.md, the judge's one input (.claude/skills/brief/verifier.md, Judge): RESULT, the
#             summary verbatim, each step's figures, the first red step with its log tails, the sweep's parts (T481's
#             kind, known and flaked copied when a part carries them), the scenario's output, every PNG and JSON path;
#             runs last, after a failure too, and under any -Only; -Only judge-input alone rewrites it from the summary
#             already in -Out (a recorded run) and runs nothing else
# Everything goes to -Out (default <worktree>\out\verify): verify-summary.json (each step's ok, timing, counts, the
# screenshot paths), verify-summary.txt (the same in lines an agent reads in one go), judge-input.md, logs\<id>.out.log
# and .err.log per program, tour\, ui\<part>\ and scenario\ with the screenshots. Exit 0 when every step that ran
# passed, 1 when one failed. T560: while the worktree is not there yet, an -Out inside it would make its folder, which
# git worktree add then refuses: the run's files start in a temporary folder and move to -Out once the worktree step passed.
#
#   powershell -ExecutionPolicy Bypass -File tools\verify-task.ps1 -Task T246 -WorktreeRoot C:\...\dystopo-wt `
#       -Avd dystopo35-T246v -AvdHome E:\dystopo-avd -EmuPort 5570 -Port 8694
#   ... -DryRun                       # prints every command, runs nothing
#   ... -Skip boot,tour,stop,guard    # no emulator (a docs-only or tool-only task)
#   ... -Parts routes,search          # debug-build parts of android-ui.py after the tour
#   ... -Skip tour -Steps sky-names,sky-water   # T560: the task's own steps of android-ui.py features (ADR 0088)
#   ... -KeepEmulator                 # leave the emulator for the report's scenario; stop it with the printed command
#   ... -Only stop,guard              # later: stop it and read the guard; the other steps stay in the summary
#   ... -SweepThrough a11y            # T296: the sweep through a new part, in sweep order (-SweepArgs "-BasePort 9100")
#   ... -Checks <file>                # T296: the Done-when's machine-readable items (docs/reference/verifying-a-task.md)
#   ... -Commit 944294c1              # T296: a past commit instead of origin/task/<Task> (base then only notes main's lead)
#   ... -Mapped -SweepParts features-sky,a11y   # T401: the parts the branch's files reach, and the brief's, by sweep.ps1 -Only
#   ... -Scenario <file.py>           # T474: the brief's scripted scenario, its output in judge-input.md
#   ... -Only judge-input -Out <dir>  # T474: judge-input.md again from the summary in <dir>, nothing run
#
# Every Gradle run is --no-daemon (and GRADLE_OPTS gains -Dorg.gradle.daemon=false for the builds of the scripts it runs,
# and T375 -Dorg.gradle.jvmargs=-Xmx5g -Dkotlin.compiler.execution.strategy=in-process: the Kotlin daemon ran out of
# memory in check with two builds on the PC, wave 48);
# every program's wait has a ceiling, at which its process tree is killed by its PID (taskkill /PID /T, never by name),
# as tools\sweep.ps1 does. The procedure around it: docs/reference/verifying-a-task.md.
# -Fixture <dir> runs no program: exit codes come from <dir>\codes.json, git and adb answers from <dir>\answers.json, the
# worktree is <dir>\wt and the lock folder <dir>\lock (tools/test_verify_task.py builds one). T401: two read-only Python
# calls still run for real there, sweep-parts.py on answers.json's changedFiles and its startup judge on the fixture's
# startup.json; answers.json's busy and busyAfter stand for the PC's other emulators and builds before and after the sweep.
param(
    [Parameter(Mandatory = $true)] [string]$Task,
    # Where <Task>-verify is made; default the main checkout's sibling <name>-wt (docs/reference/machines.md).
    [string]$WorktreeRoot = '',
    [string]$Branch = '',
    [string]$Avd = '',
    [string]$AvdHome = '',
    [int]$EmuPort = 0,
    [int]$Port = 0,
    # T492: the guard stops an emulator on the PC's headroom (free RAM or commit headroom under policy.json's floor, the
    # larger first), and past a backstop on its private bytes: this, for the boot (android-emu.ps1 -PrivateLimitGB) and the
    # sweep's emulator (sweep.ps1 -EmuLimitGB, unless -SweepArgs names one); 0 keeps the backstop scaled to the PC's RAM.
    [double]$PrivateLimitGB = 0,
    [string]$JavaHome = '',
    [string]$Cache = '',
    # The app's server for the boot and the tour: 'none', or a URL the emulator reaches. Never the coordinator's 8765.
    [string]$Server = 'none',
    [string]$Owner = '',
    [string[]]$Parts = @(),
    [string[]]$UiArgs = @(),
    # T560: steps of android-ui.py features (its FEATURE_STEPS), run on the release APK this run builds. ADR 0088. The
    # variable has another name because $script:steps, the run's own steps, is the same variable as $Steps here.
    [Alias('Steps')] [string[]]$TaskSteps = @(),
    # The implementer's report as a text file: scanned with the commit messages.
    [string]$ReportFile = '',
    [string]$Out = '',
    [string[]]$Skip = @(),
    [string[]]$Only = @(),
    [switch]$Continue,
    [switch]$DryRun,
    [switch]$KeepEmulator,
    [switch]$AllowBehind,
    # T375: the boot's (and the sweep's boots') wait for a free emulator slot, android-emu.ps1 -WaitForSlot.
    [int]$SlotWaitMinutes = 60,
    # T296: run tools\sweep.ps1 through this part, in its -ListParts order; -SweepArgs adds arguments (one string, split
    # on spaces: "-BasePort 9100 -DataDir C:\...\out"); the whole sweep's ceiling is -SweepCeilingMinutes.
    [string]$SweepThrough = '',
    [string[]]$SweepArgs = @(),
    [int]$SweepCeilingMinutes = 300,
    # T296: a Checks file (JSON; its shape in docs/reference/verifying-a-task.md), each check a step chk-<name>.
    [string]$Checks = '',
    # T296: this commit instead of origin/task/<Task> (a merged task's merge commit); base only notes main's later commits.
    [string]$Commit = '',
    # T401: run the sweep parts tools/sweep-parts.py computes from the branch's files (-Mapped), beside the brief's named
    # parts (-SweepParts; either alone works), through tools\sweep.ps1 -Only on the brief's emulator.
    [switch]$Mapped,
    [string[]]$SweepParts = @(),
    # T474: a scenario script the brief names (.py or .ps1), run after the checks (step scenario); its ceiling in seconds.
    [string]$Scenario = '',
    [int]$ScenarioTimeout = 1800,
    [string]$Fixture = ''
)
$ErrorActionPreference = 'Stop'
$started = Get-Date
# Progress goes straight to stdout: values returned by the functions below stay clean, and a caller that redirects or
# pipes the run sees each line as it happens.
function Put([string]$s) { [Console]::Out.WriteLine($s); [Console]::Out.Flush() }
function Say([string]$s) { Put "[verify] $s" }
function Csv([string[]]$a) { @($a | ForEach-Object { $_ -split ',' } | ForEach-Object { $_.Trim() } | Where-Object { $_ }) }
$Parts = Csv $Parts; $Skip = Csv $Skip; $Only = Csv $Only; $UiArgs = @($UiArgs | Where-Object { $_ -ne $null }); $SweepParts = Csv $SweepParts
$mappedRun = [bool]($Mapped -or $SweepParts.Count) # T401
foreach ($p in $SweepParts) { if ($p -notmatch '^[a-z0-9-]+$') { Write-Output "verify-task: -SweepParts names parts of tools\sweep.ps1 (got '$p')"; exit 2 } }
if ($mappedRun) {
    if ($SweepThrough) { Write-Output 'verify-task: -Mapped or -SweepParts with -SweepThrough: choose one way to run the sweep'; exit 2 }
    if ($Parts.Count) { Write-Output 'verify-task: -Mapped or -SweepParts with -Parts: the sweep runs its parts on its own emulator'; exit 2 }
}
$SweepArgs = @($SweepArgs | ForEach-Object { "$_" -split '\s+' } | Where-Object { $_ })
# T560: the task's own steps. A wide run is a second run (ADR 0088, 5): the sweep has its own emulator and release build.
$ownSteps = @(Csv $TaskSteps | Select-Object -Unique)
if ($PSBoundParameters.ContainsKey('TaskSteps') -and -not $ownSteps.Count) { Write-Output 'verify-task: -Steps names no step'; exit 2 }
foreach ($p in $ownSteps) { if ($p -notmatch '^[a-z0-9-]+$') { Write-Output "verify-task: -Steps names steps of android-ui.py features (got '$p')"; exit 2 } }
if ($ownSteps.Count -and ($mappedRun -or $SweepThrough)) { Write-Output 'verify-task: -Steps with -SweepThrough, -Mapped or -SweepParts: the sweep runs on its own emulator, so run twice: this command with -Steps alone, then the sweep''s with -Skip check and another -Out'; exit 2 }
if ($ownSteps.Count -and $Parts -contains 'features') { Write-Output 'verify-task: -Steps with -Parts features: that part runs every step already; drop one of the two (other -Parts go with -Steps)'; exit 2 }

if ($Task -notmatch '^T\d+[a-z]?$') { Write-Output "verify-task: -Task is a task id such as T246 (got '$Task')"; exit 2 }
foreach ($p in $Parts) { if ($p -notmatch '^[a-z]+$') { Write-Output "verify-task: -Parts names android-ui.py parts (got '$p')"; exit 2 } }
if ($SweepThrough) {
    if ($SweepThrough -notmatch '^[a-z0-9-]+$') { Write-Output "verify-task: -SweepThrough names a part of tools\sweep.ps1 (got '$SweepThrough')"; exit 2 }
    if ($Parts.Count) { Write-Output 'verify-task: -SweepThrough and -Parts together: the sweep runs its parts on its own emulator'; exit 2 }
}
# T296: the Checks file, read before the steps are named (each check is a step chk-<name>).
$checkKeys = @('name', 'about', 'run', 'exit', 'timeout', 'tests', 'minTests', 'testsPattern', 'file', 'path', 'equals')
$script:checkList = @()
if ($Checks) {
    if (-not (Test-Path -LiteralPath $Checks)) { Write-Output "verify-task: no Checks file $Checks"; exit 2 }
    try { $cj = Get-Content -Raw -LiteralPath $Checks | ConvertFrom-Json } catch { Write-Output "verify-task: $Checks is not JSON: $($_.Exception.Message)"; exit 2 }
    # A list, or an object with a checks list (a one-element list arrives as its element: ConvertFrom-Json unrolls it).
    # T401: or the board's shorthand {"commands": [[...], ...]}, each command a check cmd-<n> that must exit 0.
    if ($cj -isnot [array] -and $cj -and $cj.PSObject.Properties['commands'] -and -not $cj.PSObject.Properties['checks']) {
        $n = 0
        $cj = [pscustomobject]@{ checks = @(foreach ($cmd in @($cj.commands)) { $n++; [pscustomobject]@{ name = "cmd-$n"; run = @($cmd); exit = 0 } }) }
    }
    $items = @(if ($cj -isnot [array] -and $cj -and $cj.PSObject.Properties['checks']) { @($cj.checks) } else { @($cj | Where-Object { $null -ne $_ }) })
    if (-not $items.Count) { Write-Output "verify-task: $Checks holds no checks (a list, or an object with a checks list)"; exit 2 }
    $seen = @{}
    foreach ($c in $items) {
        $keys = @($c.PSObject.Properties | ForEach-Object { $_.Name })
        $bad = @($keys | Where-Object { $checkKeys -notcontains $_ })
        $why = if ($bad.Count) { "unknown key $($bad -join ', ') (keys: $($checkKeys -join ', '))" }
            elseif ("$($c.name)" -notmatch '^[a-z0-9][a-z0-9-]*$') { 'name is lower-case letters, digits and dashes' }
            elseif ($seen.ContainsKey("$($c.name)")) { 'name used twice' }
            elseif (-not $c.run -and -not $c.file) { 'needs run (a command as a list) or file (a JSON file)' }
            elseif (($keys -contains 'path') -ne ($keys -contains 'equals')) { 'path and equals go together' }
            elseif ($c.file -and $keys -notcontains 'path') { 'file needs path and equals' }
            elseif (($keys -contains 'tests' -or $keys -contains 'minTests') -and -not $c.run) { 'a test count needs run' }
            else { '' }
        if ($why) { Write-Output "verify-task: check '$($c.name)' in ${Checks}: $why"; exit 2 }
        $seen["$($c.name)"] = $true
        $script:checkList += $c
    }
}
# T474: the scenario script, resolved against the caller's directory.
if ($Scenario) {
    $Scenario = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($Scenario)
    if (-not (Test-Path -LiteralPath $Scenario -PathType Leaf)) { Write-Output "verify-task: no -Scenario file $Scenario"; exit 2 }
    if ($Scenario -notmatch '\.(py|ps1)$') { Write-Output "verify-task: -Scenario is a .py or .ps1 file (got $Scenario)"; exit 2 }
}
$stepNames = @('fetch', 'worktree') + @($(if ($ownSteps.Count) { 'step-names' })) + @('base', 'privacy', 'data', 'check') + @($(if ($mappedRun) { 'map' })) + @('slot', 'boot', 'tour') + @($Parts | ForEach-Object { "ui-$_" }) + @($(if ($ownSteps.Count) { 'release-apk', 'steps' })) +
    @($(if ($SweepThrough -or $mappedRun) { 'sweep' })) + @($(if ($mappedRun) { 'startup' })) + @($script:checkList | ForEach-Object { "chk-$($_.name)" }) +
    @($(if ($Scenario) { 'scenario' })) + @('stop', 'guard', 'judge-input')
foreach ($s in $Skip + $Only) { if ($stepNames -notcontains $s) { Write-Output "verify-task: unknown step '$s' (steps: $($stepNames -join ', '))"; exit 2 } }
# T296: under -SweepThrough the sweep boots, tours and stops its own emulator on the brief's AVD and ports; T401: and under
# -Mapped or -SweepParts.
$autoSkipped = @{}
$sweepWhy = if ($SweepThrough) { '-SweepThrough' } else { '-Mapped/-SweepParts' }
if ($SweepThrough -or $mappedRun) { foreach ($n in @('boot', 'tour', 'stop')) { if ($Skip -notcontains $n) { $Skip += $n; $autoSkipped[$n] = "${sweepWhy}: the sweep boots, tours and stops its own emulator" } } }
# T401: a mapped sweep asks for the emulator's arguments only when its set holds a device part (the sweep step says so);
# T454: so does -SweepThrough, whose range may boot none (through roads-fitness, say).
$deviceSteps = @('boot', 'tour', 'stop') + @($Parts | ForEach-Object { "ui-$_" }) + @($(if ($ownSteps.Count) { 'steps' }))
function Selected([string]$name) { (-not $Only.Count -or $Only -contains $name) -and $Skip -notcontains $name }
# T375: stop runs only after a boot (or by -Only stop), so a run with -Skip boot,tour (verifier.md's no-emulator line) needs
# no emulator arguments; before, it exited 2 asking for them.
if (@($deviceSteps | Where-Object { (Selected $_) -and ($_ -ne 'stop' -or $Only -contains 'stop' -or (Selected 'boot')) }).Count -and -not $Fixture) {
    if (-not $EmuPort -or -not $Port -or -not $Avd) { Write-Output 'verify-task: the device steps need -Avd, -EmuPort and -Port from the brief (or -Skip boot,tour,stop,guard)'; exit 2 }
    if ($Port -eq 8765 -or $EmuPort -eq 5554) { Write-Output 'verify-task: 8765 and console 5554 are the coordinator''s'; exit 2 }
}
if ($Server -match ':8765\b') { Write-Output 'verify-task: -Server must not be the coordinator''s live viewer (8765)'; exit 2 }

# --- the judge's input (T474) ----------------------------------------------------------------------------------------
# judge-input.md, the one file the judge reads first (.claude/skills/brief/verifier.md, Judge): RESULT, the summary's
# lines verbatim, each step's verdict and figures, the first red step with its log tails, the sweep's parts (T481's kind,
# known and flaked copied as they are when a part carries them), the scenario's output, every PNG and JSON path. It reads
# the summary from disk, so a recorded run's folder works the same (-Only judge-input); logs\ is read beside the summary.
function Write-JudgeInput([string]$summaryFile, [string]$dest) {
    $j = Get-Content -Raw -LiteralPath $summaryFile | ConvertFrom-Json
    $dir = Split-Path -Parent $summaryFile
    $L = New-Object System.Collections.Generic.List[string]
    function J($v, [int]$max = 2000) {
        $t = ConvertTo-Json -InputObject $v -Compress -Depth 12
        if ($t.Length -gt $max) { $t.Substring(0, $max) + ' ... (cut; the JSON has the rest)' } else { $t }
    }
    function Block([string]$file, [int]$n) {
        if (-not $file -or -not (Test-Path -LiteralPath $file)) { return }
        $all = @(Get-Content -LiteralPath $file)
        $L.Add("``$file``$(if ($all.Count -gt $n) { " (its last $n of $($all.Count) lines)" } elseif (-not $all.Count) { ' (empty)' }):")
        if ($all.Count) { $L.Add('```'); foreach ($x in @($all | Select-Object -Last $n)) { $L.Add("$x") }; $L.Add('```') }
    }
    $steps = @($j.steps)
    $byName = @{}; foreach ($s in $steps) { $byName["$($s.name)"] = $s }
    $first = if ($j.failedStep) { $byName["$($j.failedStep)"] } else { $null }
    $okCount = @($steps | Where-Object { $_.status -eq 'ok' }).Count
    $plain = @('name', 'status', 'ok', 'seconds', 'note', 'error')

    $L.Add("# Judge input: $($j.task) at $($j.head)")
    $L.Add('')
    $L.Add("Written by tools/verify-task.ps1 (step judge-input) from ``$summaryFile``. The judge reads this file, views every PNG listed below, then reads the diff, the report and the Done when (.claude/skills/brief/verifier.md, Judge).")
    $L.Add('')
    $L.Add($(if ($j.ok) { "RESULT: ok ($okCount steps ok)" } else { "RESULT: FAILED at step $($j.failedStep)" }))
    $L.Add("ref $(if ($j.commit) { $j.commit } else { "origin/$($j.branch)" }); worktree ``$($j.worktree)``; started $($j.started); $($j.seconds) s")

    $L.Add(''); $L.Add('## The summary (verify-summary.txt, verbatim)'); $L.Add('')
    $txt = Join-Path $dir 'verify-summary.txt'
    if (Test-Path -LiteralPath $txt) { $L.Add('```'); foreach ($x in @(Get-Content -LiteralPath $txt)) { $L.Add("$x") }; $L.Add('```') } else { $L.Add("(no $txt)") }

    $L.Add(''); $L.Add("## Each step's verdict and figures"); $L.Add('')
    foreach ($s in $steps) {
        $said = if ($s.error) { ": $($s.error)" } elseif ($s.note) { ": $($s.note)" } else { '' }
        $L.Add("- ``$($s.name)`` $($s.status)$(if ($null -ne $s.seconds) { ", $($s.seconds) s" })$said")
        $figs = [ordered]@{}
        foreach ($p in @($s.PSObject.Properties)) { if ($plain -notcontains $p.Name) { $figs[$p.Name] = $p.Value } }
        if ($figs.Count) { $L.Add("  figures: $(J $figs)") }
    }

    $L.Add(''); $L.Add('## The first red step, verbatim'); $L.Add('')
    if ($first) {
        $L.Add("``$($first.name)``: $($first.error)")
        foreach ($w in @('out', 'err')) { Block (Join-Path $dir "logs\$($first.name).$w.log") 40 }
    } else { $L.Add('none: every step that ran passed') }

    $os = $byName['steps'] # T560
    if ($os) {
        $L.Add(''); $L.Add("## The task's own steps (android-ui.py features; $($os.status))"); $L.Add('')
        $L.Add("named: $(@($os.named) -join ', ')")
        foreach ($m in @($os.missing | Where-Object { $_ })) { $L.Add("- ``$m``: DID NOT RUN") }
        foreach ($r in @($os.ran | Where-Object { $_ })) { $L.Add("- ``$($r.name)``: $(if ($r.ok -ne $true) { 'red' } elseif ($r.skipped) { "SKIPPED ($($r.skipped))" } else { 'ok' }); $($r.seconds) s$(if (@($os.named) -contains $r.name) { '; named' })$(if ($r.error) { "; $($r.error)" })") }
        if (-not @($os.ran | Where-Object { $_ }).Count) { $L.Add('(no step is known to have run)') }
    }

    $sw = $byName['sweep']
    $sweepDir = ''
    if ($sw -and $sw.summary) {
        $L.Add(''); $L.Add("## The sweep's parts (``$($sw.summary)``)"); $L.Add('')
        if (Test-Path -LiteralPath $sw.summary) {
            $sweepDir = Split-Path -Parent $sw.summary
            $sj = $null
            try { $sj = Get-Content -Raw -LiteralPath $sw.summary | ConvertFrom-Json } catch { }
            if ($sj -and $sj.parts) {
                foreach ($p in @($sj.parts.PSObject.Properties)) {
                    $v = $p.Value
                    $bits = @($(if ($v.ok -eq $true) { 'ok' } elseif ($v.ok -eq $false) { 'red' } else { 'no verdict' }))
                    if ($null -ne $v.seconds) { $bits += "$($v.seconds) s" }
                    foreach ($k in @('kind', 'known', 'flaked')) { if ($v.PSObject.Properties[$k]) { $bits += "${k}: $(J $v.$k 500)" } } # T481's fields, as they are
                    if ($v.steps) { $red = @($v.steps.PSObject.Properties | Where-Object { $_.Value -eq $false } | ForEach-Object { $_.Name }); if ($red.Count) { $bits += "red steps: $($red -join ', ')" } }
                    $L.Add("- ``$($p.Name)``: $($bits -join '; ')")
                    if ($v.ok -ne $true -and $v.note) { $L.Add("  note: $($v.note)") }
                }
                if (@($sj.retried).Count) { $L.Add("retried: $(J $sj.retried)") }
            } else { $L.Add('(no parts in it)') }
        } else { $L.Add('(that file is gone)') }
    }

    $sc = $byName['scenario']
    if ($sc) {
        $L.Add(''); $L.Add("## The scenario's output (``$($sc.script)``, $($sc.status)$(if ($null -ne $sc.exitCode) { ", exit $($sc.exitCode)" }))"); $L.Add('')
        $outLog = if ($sc.outLog) { "$($sc.outLog)" } else { Join-Path $dir 'logs\scenario.out.log' }
        $errLog = if ($sc.errLog) { "$($sc.errLog)" } else { Join-Path $dir 'logs\scenario.err.log' }
        if (-not (Test-Path -LiteralPath $outLog)) { $outLog = Join-Path $dir 'logs\scenario.out.log' } # a recorded run read elsewhere
        if (-not (Test-Path -LiteralPath $errLog)) { $errLog = Join-Path $dir 'logs\scenario.err.log' }
        Block $outLog 300
        Block $errLog 60
        if (-not (Test-Path -LiteralPath $outLog) -and -not (Test-Path -LiteralPath $errLog)) { $L.Add('(no output captured)') }
    }

    $pngs = New-Object System.Collections.Generic.List[string]
    $jsons = New-Object System.Collections.Generic.List[string]
    foreach ($x in @($j.screenshots)) { if ($x) { $pngs.Add("$x") } }
    foreach ($root in @($dir, $sweepDir)) {
        if (-not $root -or -not (Test-Path -LiteralPath $root)) { continue }
        foreach ($f in @(Get-ChildItem -LiteralPath $root -Recurse -File -ErrorAction SilentlyContinue)) {
            if ($f.Extension -eq '.png') { $pngs.Add($f.FullName) } elseif ($f.Extension -eq '.json') { $jsons.Add($f.FullName) }
        }
    }
    $pngList = @($pngs | Select-Object -Unique | Sort-Object @{ Expression = { $_ -notmatch 'sheet' } }, @{ Expression = { $_ } })
    $jsonList = @($jsons | Select-Object -Unique | Sort-Object)
    $L.Add(''); $L.Add("## PNGs ($($pngList.Count); view each, the sheets first)"); $L.Add('')
    if ($pngList.Count) { foreach ($x in $pngList) { $L.Add("- $x") } } else { $L.Add('none') }
    $L.Add(''); $L.Add("## JSON files ($($jsonList.Count))"); $L.Add('')
    if ($jsonList.Count) { foreach ($x in $jsonList) { $L.Add("- $x") } } else { $L.Add('none') }
    [IO.File]::WriteAllText($dest, (($L -join "`r`n") + "`r`n"), [Text.UTF8Encoding]::new($false))
    @{ pngs = $pngList.Count; jsons = $jsonList.Count }
}

# --- where things are ----------------------------------------------------------------------------------------------
$here = Split-Path -Parent $PSScriptRoot
if ($Fixture) {
    $Fixture = [IO.Path]::GetFullPath($Fixture)
    $main = $Fixture; $wt = Join-Path $Fixture 'wt'; $lockDir = Join-Path $Fixture 'lock'
    $answers = Get-Content -Raw (Join-Path $Fixture 'answers.json') | ConvertFrom-Json
    $codesFile = Join-Path $Fixture 'codes.json'
    $codes = if (Test-Path $codesFile) { Get-Content -Raw $codesFile | ConvertFrom-Json } else { $null }
    if (-not $Out) { $Out = $Fixture }
    if (-not $Avd) { $Avd = "dystopo35-$Task" + 'v' }
    if (-not $EmuPort) { $EmuPort = 5570 }
    if (-not $Port) { $Port = 8694 }
} else {
    $common = (& git -C $here rev-parse --path-format=absolute --git-common-dir).Trim()
    $main = Split-Path -Parent ($common -replace '/', '\')
    if (-not $WorktreeRoot) { $WorktreeRoot = Join-Path (Split-Path -Parent $main) ((Split-Path -Leaf $main) + '-wt') }
    $wt = Join-Path ([IO.Path]::GetFullPath($WorktreeRoot)) "$Task-verify"
    $policyFile = Join-Path $main '.claude\hooks\policy.json'
    $policy = if (Test-Path $policyFile) { (Get-Content -Raw $policyFile | ConvertFrom-Json).emulators } else { $null }
    $lockDir = if ($policy -and $policy.lockDir) { $policy.lockDir -replace '^~', $env:USERPROFILE } else { Join-Path $env:USERPROFILE '.dystopo\emulators' }
    if (-not $Out) { $Out = Join-Path $wt 'out\verify' }
}
$Out = [IO.Path]::GetFullPath($Out)
# T474: -Only judge-input alone writes judge-input.md from the summary already in -Out (a recorded run) and nothing else;
# any other -Only keeps judge-input, so the file follows every rerun.
if ($Only.Count -eq 1 -and $Only[0] -eq 'judge-input') {
    $sf = Join-Path $Out 'verify-summary.json'
    if (-not (Test-Path -LiteralPath $sf)) { Write-Output "verify-task: -Only judge-input reads $sf, which is not there (give -Out the run's folder)"; exit 2 }
    $was = (Get-Content -Raw -LiteralPath $sf | ConvertFrom-Json).task
    if ($was -ne $Task) { Write-Output "verify-task: $sf is $was's summary, not ${Task}'s"; exit 2 }
    $dest = Join-Path $Out 'judge-input.md'
    if ($DryRun) { Put "  write $dest from $sf"; exit 0 }
    $r = Write-JudgeInput $sf $dest
    Write-Output "judge input: $dest ($($r.pngs) PNGs, $($r.jsons) JSON files listed)"
    exit 0
}
if ($Only.Count -and $Only -notcontains 'judge-input') { $Only += 'judge-input' }
if (-not $Branch) { $Branch = "task/$Task" }
$remoteRef = if ($Commit) { $Commit } else { "origin/$Branch" }
if (-not $Owner) { $Owner = "$Task-verify" }
$serial = "emulator-$EmuPort"
$emuMax = if ($policy -and $policy.max) { [int]$policy.max } else { 2 }
$sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { Join-Path $env:USERPROFILE 'Android\sdk' }
$adb = Join-Path $sdk 'platform-tools\adb.exe'

if (-not $Fixture) {
    if ($JavaHome) { $env:JAVA_HOME = $JavaHome }
    foreach ($jdk in @('C:\Program Files\Eclipse Adoptium\jdk-21.0.12.101-hotspot', 'C:\Program Files\Java\jdk-21')) { # the two PCs (machines.md)
        if (-not $env:JAVA_HOME -and (Test-Path $jdk)) { $env:JAVA_HOME = $jdk }
    }
    if (-not $env:JAVA_HOME) { Write-Output 'verify-task: no JAVA_HOME (pass -JavaHome)'; exit 2 }
    $env:JAVA_HOME = $env:JAVA_HOME -replace '/', '\'
    $env:PATH = (Join-Path $env:JAVA_HOME 'bin') + ';' + $env:PATH
    $env:DYSTOPO_CACHE = if ($Cache) { $Cache } elseif ($env:DYSTOPO_CACHE) { $env:DYSTOPO_CACHE } else { Join-Path $main 'cache' }
    # Every Gradle build of this run and of the scripts it runs (android-emu.ps1, android-push-pack.ps1) without a daemon.
    if ("$env:GRADLE_OPTS" -notmatch 'org\.gradle\.daemon=false') { $env:GRADLE_OPTS = ("$env:GRADLE_OPTS -Dorg.gradle.daemon=false").Trim() }
    # T375: the memory the wave's briefs give every Gradle run (a value the caller already set is kept).
    if ("$env:GRADLE_OPTS" -notmatch 'org\.gradle\.jvmargs=') { $env:GRADLE_OPTS = ("$env:GRADLE_OPTS -Dorg.gradle.jvmargs=-Xmx5g").Trim() }
    if ("$env:GRADLE_OPTS" -notmatch 'kotlin\.compiler\.execution\.strategy=') { $env:GRADLE_OPTS = ("$env:GRADLE_OPTS -Dkotlin.compiler.execution.strategy=in-process").Trim() }
}
# T560: an -Out inside a worktree that is not there yet waits in a temporary folder (Move-Stage, after the worktree step).
$finalOut = ''
if (-not $DryRun -and -not $Fixture -and -not (Test-Path (Join-Path $wt '.git')) -and "$Out\".StartsWith("$wt\", [StringComparison]::OrdinalIgnoreCase)) {
    $finalOut = $Out
    $Out = Join-Path ([IO.Path]::GetTempPath()) "dystopo-verify-$Task-$([Guid]::NewGuid().ToString('N').Substring(0, 8))"
    Say "until the worktree is there, this run's files are in $Out"
}
function Move-Stage {
    if (-not $script:finalOut) { return }
    $from = $script:Out
    New-Item -ItemType Directory -Force $script:finalOut | Out-Null
    Get-ChildItem -Force -LiteralPath $from | Copy-Item -Destination $script:finalOut -Recurse -Force
    $script:Out = $script:finalOut; $script:logs = Join-Path $script:Out 'logs'; $script:finalOut = ''
    Remove-Item -LiteralPath $from -Recurse -Force -ErrorAction SilentlyContinue
}
$logs = Join-Path $Out 'logs'
if (-not $DryRun) { New-Item -ItemType Directory -Force $logs | Out-Null }

# --- programs ------------------------------------------------------------------------------------------------------
function Quote([string]$a) {
    if ($a -eq '') { return '""' }
    if ($a -match '[\s"]') { return '"' + ($a -replace '"', '\"') + '"' }
    $a
}
$script:commands = New-Object System.Collections.Generic.List[object]
$script:current = ''
# Kills one process and its descendants by its PID (taskkill /T walks the tree from it; nothing is matched by name).
function Stop-Tree([int]$id) {
    $eap = $ErrorActionPreference; $ErrorActionPreference = 'Continue'
    try { $o = @(& taskkill.exe /PID $id /T /F 2>&1 | ForEach-Object { "$_" }) } catch { $o = @() } finally { $ErrorActionPreference = $eap }
    @($o | ForEach-Object { if ($_ -match 'PID (\d+)') { $Matches[1] } }) -join ', '
}
# Runs one program to completion, stdout and stderr in logs\<id>.*.log; returns its exit code. At the ceiling its process
# tree is killed by its PID and the step fails with what was killed.
function Invoke-Program([string]$id, [string]$exe, [string[]]$argv, [string]$cwd, [int]$timeoutS, [string]$stdin = '') {
    $line = "$cwd> " + ((@($exe) + $argv | ForEach-Object { Quote $_ }) -join ' ') + $(if ($stdin) { " < $stdin" } else { '' })
    $script:commands.Add([ordered]@{ step = $script:current; id = $id; command = $line; ceilingS = $timeoutS })
    if ($DryRun) { Put "  $line"; return 0 }
    if ($Fixture) { if ($codes -and $null -ne $codes.$id) { return [int]$codes.$id } else { return 0 } }
    Put "  $line"
    $sp = @{ FilePath = $exe; ArgumentList = (($argv | ForEach-Object { Quote $_ }) -join ' '); NoNewWindow = $true; PassThru = $true
        RedirectStandardOutput = (Join-Path $logs "$id.out.log"); RedirectStandardError = (Join-Path $logs "$id.err.log"); WorkingDirectory = $cwd }
    if ($stdin) { $sp.RedirectStandardInput = $stdin }
    $p = Start-Process @sp
    $null = $p.Handle # makes ExitCode available after the wait
    if ($p.WaitForExit([int][math]::Min([int]::MaxValue, $timeoutS * 1000.0))) { return $p.ExitCode }
    $killed = Stop-Tree $p.Id
    $null = $p.WaitForExit(30000)
    throw "timed out at its ceiling of $timeoutS s: $([IO.Path]::GetFileName($exe)) (PID $($p.Id)) and its process tree killed by PID (taskkill /T: $(if ($killed) { $killed } else { 'none reported' }))"
}
function Log-Text([string]$id, [string]$which = 'out') {
    $f = Join-Path $logs "$id.$which.log"
    if (Test-Path $f) { "$(Get-Content -Raw $f)".Trim() } else { '' }
}
function Log-Tail([string]$id, [int]$n = 4) {
    $t = @((Log-Text $id 'out') -split "`r?`n" | Where-Object { $_.Trim() }) + @((Log-Text $id 'err') -split "`r?`n" | Where-Object { $_.Trim() })
    (@($t | Select-Object -Last $n) -join ' | ') -replace '\s+', ' '
}
# A short read-only query (git, adb): its trimmed stdout. In a dry run it is printed and '' returned; with -Fixture the
# answer is answers.json's $key.
function Query([string]$key, [string]$exe, [string[]]$argv) {
    if ($Fixture) { $v = $answers.$key; return $(if ($null -eq $v) { '' } else { "$v".Trim() }) }
    $null = Invoke-Program "q-$key" $exe $argv $main 120
    if ($DryRun) { return '' }
    Log-Text "q-$key"
}

# T296: a program run to completion with its output read back, also in a dry run (only for read-only queries such as
# sweep.ps1 -ListParts); at the ceiling its process tree is killed by its PID.
function Read-Program([string]$exe, [string[]]$argv, [string]$cwd, [int]$timeoutS) {
    $psi = New-Object System.Diagnostics.ProcessStartInfo
    $psi.FileName = $exe; $psi.Arguments = (($argv | ForEach-Object { Quote $_ }) -join ' '); $psi.WorkingDirectory = $cwd
    $psi.UseShellExecute = $false; $psi.RedirectStandardOutput = $true; $psi.RedirectStandardError = $true; $psi.CreateNoWindow = $true
    $p = [System.Diagnostics.Process]::Start($psi)
    $outTask = $p.StandardOutput.ReadToEndAsync(); $errTask = $p.StandardError.ReadToEndAsync()
    if (-not $p.WaitForExit($timeoutS * 1000)) { $null = Stop-Tree $p.Id; return @{ code = -1; out = ''; err = "timed out at $timeoutS s" } }
    $p.WaitForExit()
    @{ code = $p.ExitCode; out = $outTask.Result; err = $errTask.Result }
}

# --- the summary ---------------------------------------------------------------------------------------------------
$script:prevSummary = $null
if (($Only.Count -or $Skip.Count) -and (Test-Path (Join-Path $Out 'verify-summary.json'))) {
    try { $script:prevSummary = Get-Content -Raw (Join-Path $Out 'verify-summary.json') | ConvertFrom-Json } catch { }
}
function Write-Summary {
    $file = Join-Path $Out 'verify-summary.json'
    $stepsOut = @($script:steps.Values)
    # A rerun with -Only or -Skip keeps the earlier run's results for the steps it did not select: the summary as it was
    # before this run began (this run rewrites the file after every step). T296: a step this run skipped for a reason
    # (its note: no emulator wanted, the sweep's own emulator) keeps that reason.
    $prev = $script:prevSummary
    if ($prev -and $prev.task -eq $Task) {
        if (-not $script:headSha) { $script:headSha = $prev.head }
        $stepsOut = @(foreach ($s in $stepsOut) {
            $old = @($prev.steps | Where-Object { $_.name -eq $s.name })[0]
            if ($s.status -eq 'skipped' -and -not $s.note -and $old -and $old.status -ne 'skipped') { $o = $old; if (-not $o.from) { $o | Add-Member -Force NoteProperty from $prev.started }; $o } else { $s }
        })
    }
    $okAll = -not @($stepsOut | Where-Object { $_.status -eq 'failed' }).Count
    $failedStep = @($stepsOut | Where-Object { $_.status -eq 'failed' } | ForEach-Object { $_.name })[0]
    $sum = [ordered]@{
        task = $Task; branch = $(if ($Commit) { $null } else { $Branch }); commit = $(if ($Commit) { $Commit } else { $null })
        head = $script:headSha; worktree = $wt; out = $Out
        started = $started.ToString('o'); seconds = [math]::Round(((Get-Date) - $started).TotalSeconds, 1)
        ok = $okAll; failedStep = $failedStep; dryRun = [bool]$DryRun
        steps = $stepsOut; screenshots = $script:screens.ToArray(); commands = $script:commands.ToArray()
    }
    New-Item -ItemType Directory -Force $Out | Out-Null
    [IO.File]::WriteAllText($file, ($sum | ConvertTo-Json -Depth 8), [Text.UTF8Encoding]::new($false))
    $lines = @()
    $lines += "verify $Task at $(if ($script:headSha) { $script:headSha } else { '?' }) ($remoteRef), worktree $wt"
    $lines += if ($okAll) { "RESULT: ok ($(@($stepsOut | Where-Object { $_.status -eq 'ok' }).Count) steps ok)" } else { "RESULT: FAILED at step $failedStep" }
    $nameW = [math]::Max(10, (@($stepsOut | ForEach-Object { "$($_.name)".Length }) | Measure-Object -Maximum).Maximum)
    foreach ($s in $stepsOut) {
        $detail = if ($s.error) { $s.error } elseif ($s.note) { $s.note } else { '' }
        $lines += (("{0,-" + $nameW + "} {1,-8} {2,7} s  {3}") -f $s.name, $s.status, $(if ($null -ne $s.seconds) { $s.seconds } else { '-' }), $detail)
    }
    if ($script:screens.Count) { $lines += "screenshots: $($script:screens.Count) (look at each; the sheet first): $(@($script:screens | Where-Object { $_ -like '*sheet*' }) -join ', ')" }
    $lines += "summary: $file"
    [IO.File]::WriteAllText((Join-Path $Out 'verify-summary.txt'), (($lines -join "`r`n") + "`r`n"), [Text.UTF8Encoding]::new($false))
    $script:textLines = $lines
}

# --- steps ---------------------------------------------------------------------------------------------------------
$script:steps = [ordered]@{}
foreach ($n in $stepNames) { $script:steps[$n] = [ordered]@{ name = $n; status = $(if (Selected $n) { 'not run' } else { 'skipped' }); ok = $null } }
foreach ($n in $autoSkipped.Keys) { $script:steps[$n].note = $autoSkipped[$n] }
$script:failed = ''
$script:bootRan = $false
$script:screens = New-Object System.Collections.Generic.List[string]
$script:headSha = ''

function Fail([string]$why) { throw [System.Exception]::new("STEPFAIL:$why") }
# Runs one step's body, which returns a hashtable of figures (merged into the step) and calls Fail for a failure.
function Run-Step([string]$name, [scriptblock]$body, [switch]$Cleanup) {
    $s = $script:steps[$name]
    if (-not (Selected $name)) { return }
    if ($script:failed -and -not $Continue -and -not $Cleanup) { return }
    $script:current = $name
    Say "$name ..."
    $t0 = Get-Date
    try {
        $figs = & $body
        if ($figs -is [System.Collections.IDictionary]) { foreach ($k in @($figs.Keys)) { $s[$k] = $figs[$k] } }
        $s.status = if ($DryRun) { 'dry run' } else { 'ok' }
        $s.ok = $true
    } catch {
        $msg = $_.Exception.Message -replace '^STEPFAIL:', ''
        $s.status = 'failed'; $s.ok = $false; $s.error = $msg
        if (-not $script:failed) { $script:failed = $name }
    }
    $s.seconds = [math]::Round(((Get-Date) - $t0).TotalSeconds, 1)
    Say ("{0} {1} in {2} s{3}" -f $name, $s.status, $s.seconds, $(if ($s.error) { ": $($s.error)" } elseif ($s.note) { ": $($s.note)" } else { '' }))
    if (-not $DryRun) { Write-Summary }
}

function GitArgs([string[]]$a) { @('-C', $main) + $a }

Run-Step 'fetch' {
    $c = Invoke-Program 'fetch' 'git' (GitArgs @('fetch', '--prune', 'origin')) $main 600
    if ($c -ne 0) { Fail "git fetch exit ${c}: $(Log-Tail 'fetch')" }
    $sha = Query 'head' 'git' (GitArgs @('rev-parse', '--verify', '--quiet', "$remoteRef^{commit}"))
    if (-not $DryRun -and -not $sha) { Fail $(if ($Commit) { "no commit $Commit (fetched?)" } else { "no $remoteRef on the remote (pushed?)" }) }
    $script:headSha = $sha
    @{ head = $sha }
}

Run-Step 'worktree' {
    $isWt = (Test-Path (Join-Path $wt '.git'))
    if ($Fixture) { $isWt = $true }
    # An empty folder is fine (git worktree add fills it): a removed worktree's folder can stay while a process that
    # started inside it (seen in T246: one started during the run, the adb server likely) holds it as its directory.
    $emptyDir = (Test-Path $wt) -and -not @(Get-ChildItem -Force -LiteralPath $wt -ErrorAction SilentlyContinue).Count
    if (-not $isWt -and (Test-Path $wt) -and -not $emptyDir -and -not $DryRun) { Fail "$wt exists but is not a worktree: remove it (docs/reference/windows-and-shells.md, Worktrees)" }
    if ($isWt) {
        $dirty = Query 'dirty' 'git' @('-C', $wt, 'status', '--porcelain', '--untracked-files=no')
        if ($dirty) { Fail "$wt exists with changes ($(($dirty -split "`n").Count) files): commit or push your rebase first, or remove it" }
        $c = Invoke-Program 'worktree' 'git' @('-C', $wt, 'checkout', '--detach', '--quiet', $remoteRef) $wt 300
        if ($c -ne 0) { Fail "checkout of $remoteRef in $wt exit ${c}: $(Log-Tail 'worktree')" }
        return @{ path = $wt; reused = $true }
    }
    $c = Invoke-Program 'worktree' 'git' (GitArgs @('worktree', 'add', '--detach', $wt, $remoteRef)) $main 600
    if ($c -ne 0) { Fail "git worktree add exit ${c}: $(Log-Tail 'worktree')" }
    if (-not $DryRun) { Move-Stage }
    @{ path = $wt; reused = $false }
}

# T560: -Steps against the branch's own list, read from its tools/android-ui.py (never written here), before the hour of
# check. A branch older than android-ui.py's own refusal skips a misspelt name without a word, so it is asked here too.
if ($ownSteps.Count) {
    Run-Step 'step-names' {
        $root = if ($Fixture) { $here } else { $wt }
        $ui = Join-Path $root 'tools\android-ui.py'
        if ($DryRun -and -not (Test-Path -LiteralPath $ui)) { Put "  read the step names of $ui once the worktree is there"; return @{} }
        $code = 'import importlib.util as u,json,sys; s=u.spec_from_file_location(''ui'',sys.argv[1]); m=u.module_from_spec(s); s.loader.exec_module(m); print(json.dumps(list(m.feature_half(''all''))))'
        $o = Read-Program 'python' @('-I', '-B', '-c', $code, $ui) $root 120
        $known = $null
        try { $list = $o.out | ConvertFrom-Json; $known = @($list | ForEach-Object { "$_" }) } catch { }
        if ($o.code -ne 0 -or -not $known) { Fail "no step names read from $ui (exit $($o.code)): $((("$($o.out) $($o.err)") -replace '\s+', ' ').Trim())" }
        $bad = @($ownSteps | Where-Object { $known -cnotcontains $_ })
        if ($bad.Count) { Fail "-Steps names no step of android-ui.py features: $($bad -join ', ') (its steps: $($known -join ', '))" }
        @{ named = $ownSteps; note = "$($ownSteps -join ', '): in the branch's $($known.Count) steps" }
    }
}

Run-Step 'base' {
    $mb = Query 'mergeBase' 'git' (GitArgs @('merge-base', 'origin/main', $remoteRef))
    $mainSha = Query 'mainHead' 'git' (GitArgs @('rev-parse', 'origin/main'))
    $behind = Query 'behind' 'git' (GitArgs @('rev-list', '--count', "$(if ($mb) { $mb } else { '<merge-base>' })..origin/main"))
    $ahead = Query 'ahead' 'git' (GitArgs @('rev-list', '--count', "origin/main..$remoteRef"))
    if ($DryRun) { return @{} }
    $f = @{ mergeBase = $mb; mainHead = $mainSha; mainMovedBy = [int]$behind; branchCommits = [int]$ahead }
    if ([int]$behind -gt 0) {
        $f.note = if ($Commit) { "a past commit: origin/main has $behind commits after it" } else { "origin/main moved $behind commits since the fork" }
        if (-not $AllowBehind -and -not $Commit) {
            foreach ($k in $f.Keys) { $script:steps['base'][$k] = $f[$k] }
            Fail "origin/main moved $behind commits since the fork ($($mb.Substring(0, [math]::Min(9, $mb.Length)))): report 'behind by $behind' and run this again with -AllowBehind (nobody rebases a pushed branch: the harness refuses every force push; the coordinator's --no-ff merge integrates main, and only a conflict sends the implementer a git merge origin/main and a plain push)"
        }
    } else { $f.note = 'origin/main has not moved since the fork' }
    $f
}

Run-Step 'privacy' {
    $msgFile = Join-Path $logs 'privacy-input.txt'
    $c = Invoke-Program 'privacy-log' 'git' (GitArgs @('log', "origin/main..$remoteRef", '--format=%B')) $main 120
    if ($c -ne 0) { Fail "git log exit ${c}: $(Log-Tail 'privacy-log')" }
    if (-not $DryRun -and -not $Fixture) {
        $text = Log-Text 'privacy-log'
        if ($ReportFile) { $text += "`n" + (Get-Content -Raw $ReportFile) }
        [IO.File]::WriteAllText($msgFile, $text + "`n")
    }
    $java = if ($Fixture) { 'java' } else { Join-Path $env:JAVA_HOME 'bin\java.exe' }
    $c = Invoke-Program 'privacy' $java @('tools\PrivacyCheck.java', 'scan') $(if (Test-Path $wt) { $wt } else { $main }) 300 $msgFile
    if ($DryRun) { return @{} }
    $j = $null
    try { $j = (Log-Text 'privacy') | ConvertFrom-Json } catch { }
    if (-not $j) { Fail "PrivacyCheck scan exit ${c} without its JSON: $(Log-Tail 'privacy')" }
    $f = @{ lines = $j.lines; termHits = $j.termHits; coordinateValueHits = $j.coordinateValueHits; coordinatePairHits = $j.coordinatePairHits
        pairsOutsidePublicAreas = $j.pairsOutsidePublicAreas; localFile = $j.localFile; reportScanned = [bool]$ReportFile }
    $hits = [int]$j.termHits + [int]$j.coordinateValueHits + [int]$j.coordinatePairHits
    if ($c -ne 0 -or $hits -gt 0) { foreach ($k in $f.Keys) { $script:steps['privacy'][$k] = $f[$k] }; Fail "PrivacyCheck scan found $hits hits (exit $c): describe the place generically" }
    $f.note = "clean ($($j.lines) lines$(if ($j.localFile -eq $false) { '; no devtool.local.json, so no private terms: read the text yourself' }))"
    $f
}

Run-Step 'data' {
    $copied = @()
    foreach ($rel in @('local.properties', 'out\rainier-dem.pmtiles', 'out\rainier-outdoors.pmtiles')) {
        $src = Join-Path $main $rel; $dst = Join-Path $wt $rel
        if ($DryRun) { Put "  copy $src -> $dst"; continue }
        if ($Fixture) { $copied += $rel; continue }
        if (-not (Test-Path $src)) {
            if ($rel -like 'out\*' -and -not (Selected 'boot')) { continue }
            Fail "$src missing in the main checkout (build the Rainier packs first: docs/reference/android-emulator.md)"
        }
        if ((Test-Path $dst) -and (Get-Item $dst).Length -eq (Get-Item $src).Length) { continue }
        New-Item -ItemType Directory -Force (Split-Path $dst) | Out-Null
        Copy-Item -LiteralPath $src -Destination $dst -Force
        $copied += $rel
    }
    @{ copied = $copied }
}

# The test counts of every TEST-*.xml under the worktree's */build/test-results (JUnit XML, one per test class).
function Read-Tests {
    $t = [ordered]@{ tests = 0; failures = 0; errors = 0; skipped = 0; files = 0; modules = [ordered]@{} }
    foreach ($dir in @(Get-ChildItem -LiteralPath $wt -Directory -ErrorAction SilentlyContinue)) {
        $res = Join-Path $dir.FullName 'build\test-results'
        if (-not (Test-Path $res)) { continue }
        $m = [ordered]@{ tests = 0; failures = 0; errors = 0; skipped = 0 }
        foreach ($f in @(Get-ChildItem -LiteralPath $res -Recurse -Filter 'TEST-*.xml')) {
            try { $x = ([xml](Get-Content -Raw -LiteralPath $f.FullName)).testsuite } catch { continue }
            foreach ($k in @('tests', 'failures', 'errors', 'skipped')) { $m[$k] += [int]$x.$k; $t[$k] += [int]$x.$k }
            $t.files++
        }
        if ($m.tests) { $t.modules[$dir.Name] = $m }
    }
    $t
}

Run-Step 'check' {
    $gradle = Join-Path $wt 'gradlew.bat'
    # T520: 4200 s, above tools/run-tool-tests.py's TIMEOUT_S (3600 s, the tool tests inside check): move them together.
    $checkCeilingS = 4200
    try { $c = Invoke-Program 'check' $gradle @('check', '--no-daemon', '--console=plain') $wt $checkCeilingS }
    catch { if ($_.Exception.Message -like 'timed out at its ceiling*') { Fail "gradlew check timed out at $checkCeilingS s: $($_.Exception.Message)" } else { throw } }
    if ($DryRun) { return @{} }
    $t = Read-Tests
    $f = @{ tests = $t.tests; failures = $t.failures; errors = $t.errors; skipped = $t.skipped; testFiles = $t.files; modules = $t.modules
        log = (Join-Path $logs 'check.out.log') }
    $f.note = "$($t.tests) tests, $($t.failures) failures, $($t.errors) errors, $($t.skipped) skipped in $($t.files) files"
    if ($c -ne 0) {
        foreach ($k in $f.Keys) { $script:steps['check'][$k] = $f[$k] }
        $what = @((Log-Text 'check') -split "`r?`n" | Where-Object { $_ -match "^> Task .*FAILED|^\* What went wrong|FAILED$" } | Select-Object -First 3) -join ' | '
        Fail "gradlew check exit ${c}: $(if ($what) { $what } else { Log-Tail 'check' }) ($($f.note))"
    }
    $f
}

# T296: the sweep's parts in their run order, from the branch's own tools\sweep.ps1 -ListParts (T292), never written here.
# Accepted shapes: a list of names, a list of objects with name (or part) and optionally device, or an object with such a
# list under parts. Cached; on failure .error says why.
$script:listedParts = $null
function Get-SweepParts {
    if ($script:listedParts) { return $script:listedParts }
    $r = @{ parts = @(); error = ''; command = '' }
    if ($Fixture) { $raw = "$($answers.listParts)"; $code = 0 }
    else {
        $root = if (Test-Path (Join-Path $wt 'tools\sweep.ps1')) { $wt } else { $main }
        # A sweep.ps1 without the switch takes -ListParts for nothing and starts a sweep (T296's dry run on a main before
        # T292: it made an out\sweep-<date> folder and stopped only at a port another sweep held).
        if ((Get-Content -Raw (Join-Path $root 'tools\sweep.ps1')) -notmatch '\$ListParts\b') {
            $r.error = "$(Join-Path $root 'tools\sweep.ps1') has no -ListParts switch (T292's): the sweep's order cannot be read"; $script:listedParts = $r; return $r
        }
        $argv = @('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', (Join-Path $root 'tools\sweep.ps1'), '-ListParts')
        $r.command = "$root> powershell.exe " + (($argv | ForEach-Object { Quote $_ }) -join ' ')
        $script:commands.Add([ordered]@{ step = $script:current; id = 'list-parts'; command = $r.command })
        $o = Read-Program 'powershell.exe' $argv $root 120
        $raw = $o.out; $code = $o.code
        if ($code -ne 0) { $r.error = "sweep.ps1 -ListParts exit ${code} (has T292's -ListParts reached this branch?): $((("$($o.out) $($o.err)") -replace '\s+', ' ').Trim())"; $script:listedParts = $r; return $r }
    }
    $at = $raw.IndexOfAny([char[]]'[{')
    $j = $null
    try { if ($at -ge 0) { $j = $raw.Substring($at) | ConvertFrom-Json } } catch { }
    $items = if ($null -eq $j) { $null } elseif ($j -isnot [array] -and $j -isnot [string] -and $j.PSObject.Properties['parts']) { @($j.parts) }
        elseif ($j -is [array] -or $j -is [string]) { @($j) } else { $null }
    if ($null -eq $items) { $r.error = "sweep.ps1 -ListParts printed no list of parts: $(("$raw" -replace '\s+', ' ').Trim())"; $script:listedParts = $r; return $r }
    $r.parts = @(foreach ($i in $items) {
        if ($i -is [string]) { [pscustomobject]@{ name = $i; device = $null } }
        else { [pscustomobject]@{ name = $(if ($i.name) { "$($i.name)" } else { "$($i.part)" }); device = $i.device } }
    })
    $script:listedParts = $r
    $r
}
# What -SweepThrough runs: every part up to and including the named one, the sweep's check left out (this script's check
# step is that one); everything after it skipped. Emulators: one when a part in the range is a device part (the list's
# device flag, or device-boot in the range when the list has no flags), two when the part is bothunits.
function Get-SweepPlan {
    $l = Get-SweepParts
    if ($l.error) { return @{ error = $l.error } }
    $names = @($l.parts | ForEach-Object { $_.name })
    $i = [array]::IndexOf($names, $SweepThrough)
    if ($i -lt 0) { return @{ error = "'$SweepThrough' is not a part of sweep.ps1 -ListParts ($($names -join ', '))" } }
    $range = @($l.parts | Select-Object -First ($i + 1))
    $run = @($range | Where-Object { $_.name -ne 'check' -or $SweepThrough -eq 'check' })
    $skip = @($names | Where-Object { $run.name -notcontains $_ })
    $flagged = @($l.parts | Where-Object { $null -ne $_.device }).Count -gt 0
    $device = if ($flagged) { @($run | Where-Object { $_.device -eq $true }).Count -gt 0 } else { @($run.name) -contains 'device-boot' }
    @{ error = ''; run = @($run | ForEach-Object { $_.name }); skip = $skip; emulators = $(if (-not $device) { 0 } elseif ($SweepThrough -eq 'bothunits') { 2 } else { 1 }) }
}

# T401: what else runs on the PC, for a timed run (ADR 0070: no other Gradle build or emulator): the emulators adb lists
# besides this run's own (its console port and bothunits' second, -EmuPort+2), and every Gradle build's client process
# (GradleWrapperMain: one per running gradlew; an idle daemon is not a build). Read only; nothing is stopped. With -Fixture,
# answers.json's busy (before the sweep) or busyAfter, one line each.
function Get-Busy([string]$when) {
    if ($Fixture) { $v = if ($when -eq 'after') { $answers.busyAfter } else { $answers.busy }; return @("$v" -split "`r?`n" | Where-Object { $_.Trim() }) }
    if ($DryRun) { Put "  read the PC ($when): $adb devices and the Gradle builds (Win32_Process, GradleWrapperMain)"; return @() }
    $mine = @($serial, "emulator-$($EmuPort + 2)")
    $out = @()
    $listing = Query "adbDevices-$when" $adb @('devices')
    $out += @(($listing -split "`r?`n") | ForEach-Object { if ($_ -match '^(emulator-\d+)\s+\S+') { $Matches[1] } } | Where-Object { $mine -notcontains $_ })
    try {
        $out += @(Get-CimInstance Win32_Process -Filter "Name = 'java.exe'" -ErrorAction Stop | Where-Object { "$($_.CommandLine)" -match 'GradleWrapperMain' } |
            ForEach-Object { "a Gradle build (PID $($_.ProcessId))" })
    } catch { $out += "the process list unread ($($_.Exception.Message))" }
    $out
}

# T401: the map step's set (below), read by the slot, the sweep and the startup steps.
$script:mappedPlan = $null
$script:startupDecision = ''
if ($mappedRun) {
    Run-Step 'map' {
        $l = Get-SweepParts
        if ($l.error) { Fail $l.error }
        $names = @($l.parts | ForEach-Object { $_.name })
        $bad = @($SweepParts | Where-Object { $names -notcontains $_ })
        if ($bad.Count) { Fail "-SweepParts names no part of sweep.ps1 -ListParts: $($bad -join ', ') (parts: $($names -join ', '))" }
        $computed = @(); $ans = $null
        if ($Mapped) {
            # The branch's own tool and map when it has them (a branch that changes the map is read by its own), else this
            # checkout's; git reads the main checkout, which shares the worktree's objects.
            $toolRoot = if (-not $Fixture -and (Test-Path (Join-Path $wt 'tools\sweep-parts.py'))) { $wt } else { $here }
            $argv = @('-I', (Join-Path $toolRoot 'tools\sweep-parts.py'), '--brief')
            if ($Fixture) { $argv += @($answers.changedFiles | ForEach-Object { "$_" -split "`r?`n" } | Where-Object { $_.Trim() }) }
            elseif ($Commit) { $argv += @('--repo', $main, '--commit', $Commit) }
            else { $argv += @('--repo', $main, '--range', "origin/main...$remoteRef") }
            $line = "$main> python " + (($argv | ForEach-Object { Quote $_ }) -join ' ')
            $script:commands.Add([ordered]@{ step = 'map'; id = 'sweep-parts'; command = $line })
            Put "  $line"
            $o = Read-Program 'python' $argv $main 300
            try { $ans = $o.out | ConvertFrom-Json } catch { }
            if ($o.code -ne 0 -or -not $ans -or $ans.error) { Fail "sweep-parts.py exit $($o.code): $(if ($ans -and $ans.error) { $ans.error } else { (("$($o.out) $($o.err)") -replace '\s+', ' ').Trim() })" }
            $computed = @($ans.parts)
        }
        $launch = [bool]($ans -and $ans.launchPath)
        $every = [bool]($ans -and $ans.everyDevice)
        $want = @(if ($every) { $SweepParts } else { @($computed) + @($SweepParts) }) # @(): one name stays a list, never a string to += onto
        if ($launch) { $want += 'startup' }
        $want = @($want | Where-Object { $_ -ne 'check' }) # the check step is the sweep's check
        $notes = @()
        if ($Mapped) {
            $notes += "$($ans.files) files: the map answers $(if ($ans.every) { 'every part' } elseif ($computed.Count) { $computed -join ', ' } else { 'no part' })"
            if (@($ans.unmapped).Count) { $notes += "no rule names $(@($ans.unmapped).Count) of them ($(@($ans.unmapped | Select-Object -First 3) -join ', '))" }
            if ($every) { $notes += "every device part: the brief's parts run$(if ($SweepParts.Count) { " ($($SweepParts -join ', '))" } else { ' (none named)' }) and the closing sweep's gate covers the rest" }
        }
        if ($SweepParts.Count) { $notes += "the brief's: $($SweepParts -join ', ')" }
        $busy = @()
        if ($want -contains 'startup') {
            $busy = @(Get-Busy 'before')
            if ($busy.Count) {
                $want = @($want | Where-Object { $_ -ne 'startup' })
                $script:startupDecision = "startup not judged: PC busy ($($busy -join ', '))"
            } else { $script:startupDecision = 'run' }
            $notes += $(if ($script:startupDecision -eq 'run') { "startup runs alone on the PC$(if ($launch) { ' (the launch path changed)' })" } else { $script:startupDecision })
        }
        $run = @($names | Where-Object { $want -contains $_ })
        $flagged = @($l.parts | Where-Object { $null -ne $_.device }).Count -gt 0
        $device = if ($flagged) { @($l.parts | Where-Object { $run -contains $_.name -and $_.device -eq $true }).Count -gt 0 } else { $run.Count -gt 0 }
        $script:mappedPlan = @{ error = ''; run = $run; emulators = $(if (-not $device) { 0 } elseif ($run -contains 'bothunits') { 2 } else { 1 }) }
        $notes += "runs: $(if ($run.Count) { $run -join ', ' } else { 'no sweep part' })"
        $f = [ordered]@{ mapped = [bool]$Mapped; brief = @($SweepParts); computed = $computed; run = $run; emulators = $script:mappedPlan.emulators
            launchPath = $launch; everyDevice = $every; startup = $script:startupDecision; busy = $busy; note = ($notes -join '; ') }
        if ($ans) { $f.every = [bool]$ans.every; $f.files = $ans.files; $f.unmapped = @($ans.unmapped); $f.optIn = @($ans.optIn); $f.launchFiles = @($ans.launchFiles) }
        if ($DryRun) { Put "  the parts: $($f.note)" }
        $f
    }
}

# T296: the slot is wanted only for an emulator: the boot, or a sweep whose range holds a device part. A run without one
# reads slot as skipped, never as failed (T268's and T291's verifiers met "FAILED at step slot" on tasks with no device).
$script:slotNeed = 0
if (Selected 'boot') { $script:slotNeed = 1 }
if ($SweepThrough -and (Selected 'sweep')) { $script:current = 'sweep'; $plan = Get-SweepPlan; if (-not $plan.error) { $script:slotNeed = [math]::Max($script:slotNeed, $plan.emulators) } }
if ($mappedRun -and (Selected 'sweep') -and $script:mappedPlan) { $script:slotNeed = [math]::Max($script:slotNeed, $script:mappedPlan.emulators) } # T401
if (-not $script:slotNeed) {
    foreach ($n in @('slot', 'stop', 'guard')) {
        if ((Selected $n) -and $Only -notcontains $n -and $script:steps[$n].status -eq 'not run') { $script:steps[$n].status = 'skipped'; $script:steps[$n].note = 'no emulator wanted' }
    }
}

if ($script:slotNeed) { Run-Step 'slot' {
    # A wrong console port fails here, before the build: android-emu.ps1's own shape rule, and a serial that runs another AVD.
    # T375: no wait here any more (it read adb only, outside the mutex, and missed an emulator still booting): the boot
    # waits for a slot in android-emu.ps1 -WaitForSlot, so the emulators of others are only noted.
    if (-not $EmuPort) { return @{ note = 'no emulator port given: nothing to check' } }
    if ($EmuPort % 2 -ne 0 -or $EmuPort -lt 5554 -or $EmuPort -gt 5682) { Fail "-EmuPort must be even, 5554-5682 (got $EmuPort)" }
    $listing = Query 'adbDevices' $adb @('devices')
    if ($DryRun) { return @{} }
    $all = @(($listing -split "`r?`n") | ForEach-Object { if ($_ -match '^(emulator-\d+)\s+\S+') { $Matches[1] } })
    if ($all -contains $serial) {
        $name = @((Query 'avdName' $adb @('-s', $serial, 'emu', 'avd', 'name')) -split "`r?`n")[0].Trim()
        if ($name -ne $Avd) { Fail "console port $EmuPort is taken: $serial runs $(if ($name) { "AVD $name" } else { 'an AVD that does not answer' }), not $Avd (the brief's port?)" }
    }
    $others = @($all | Where-Object { $_ -ne $serial })
    $short = $script:slotNeed - ($emuMax - $others.Count)
    @{ others = $others; cap = $emuMax; need = $script:slotNeed; waitForSlotMinutes = $SlotWaitMinutes
        note = "$($others.Count) of $emuMax slots taken by others$(if ($short -gt 0) { "; the boot waits up to $SlotWaitMinutes min for $short more (-WaitForSlot)" })" }
} }

function EmuArgs([string[]]$extra) {
    $a = @('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', (Join-Path $wt 'tools\android-emu.ps1'), '-Avd', $Avd, '-EmuPort', "$EmuPort", '-Port', "$Port")
    if ($AvdHome) { $a += @('-AvdHome', $AvdHome) }
    $a + $extra
}

Run-Step 'boot' {
    $script:bootRan = -not $DryRun
    $script:bootStarted = (Get-Date).ToUniversalTime()
    $extra = @('-Build', '-Owner', $Owner, '-Server', $Server, '-WaitForSlot', "$SlotWaitMinutes")
    if ($PrivateLimitGB -gt 0) { $extra += @('-PrivateLimitGB', "$PrivateLimitGB") }
    # T375: the build and the boot's 1500 s, plus the wait for a slot.
    $c = Invoke-Program 'boot' 'powershell.exe' (EmuArgs $extra) $wt (1500 + 60 * $SlotWaitMinutes)
    if ($DryRun) { return @{} }
    $built = if ((Log-Text 'boot') -match 'built in ([\d,]+) s') { [int]($Matches[1] -replace ',', '') } else { $null }
    if ($c -ne 0) { Fail "android-emu.ps1 -Build exit ${c}: $(Log-Tail 'boot' 3)" }
    @{ serial = $serial; buildSeconds = $built; note = "$serial booted, the branch's debug APK installed, server $Server" }
}

Run-Step 'tour' {
    $dir = Join-Path $Out 'tour'
    if (-not $DryRun -and -not $Fixture) { New-Item -ItemType Directory -Force $dir | Out-Null }
    $c = Invoke-Program 'tour' 'python' @('-I', 'tools/android-check.py', '--port', "$Port", '--serial', $serial, '--views-file', 'tools/android-tour.txt',
        '--server', $Server, '--out', (Join-Path $dir 'tour.png')) $wt 1500
    if ($DryRun) { return @{} }
    $j = $null
    try { $j = Get-Content -Raw (Join-Path $dir 'tour.json') | ConvertFrom-Json } catch { }
    if (-not $j) { Fail "android-check.py exit $c without tour.json: $(Log-Tail 'tour')" }
    $shots = @(Get-ChildItem -LiteralPath $dir -Filter '*.png' -ErrorAction SilentlyContinue | Sort-Object Name | ForEach-Object { $_.FullName })
    foreach ($s in $shots) { $script:screens.Add($s) }
    $badViews = @($j.views | Where-Object { -not $_.ok } | ForEach-Object { "$($_.label): $(@($_.failed) -join ' ')" })
    $f = [ordered]@{ viewsOk = $j.viewsOk; viewsTotal = $j.viewsTotal; tourOk = $j.ok; glyphsOk = $j.glyphs.ok
        backgroundOk = $j.backgroundStep.ok; directOk = $j.directStep.ok; cardsOk = $j.cardsStep.ok; failedViews = $badViews
        sheet = $j.sheet; screenshots = $shots.Count; json = (Join-Path $dir 'tour.json') }
    $f.note = "$($j.viewsOk)/$($j.viewsTotal) views ok; sheet $($j.sheet)"
    if ($c -ne 0 -or -not $j.ok) {
        foreach ($k in @($f.Keys)) { $script:steps['tour'][$k] = $f[$k] }
        $parts = @(foreach ($k in @('glyphsOk', 'backgroundOk', 'directOk', 'cardsOk')) { if ($f[$k] -eq $false) { $k -replace 'Ok$', '' } })
        Fail "tour not ok (exit $c): $($f.note)$(if ($badViews.Count) { '; ' + ($badViews -join '; ') })$(if ($parts.Count) { '; failed steps: ' + ($parts -join ', ') })"
    }
    $f
}

foreach ($part in $Parts) {
    Run-Step "ui-$part" {
        $dir = Join-Path $Out "ui\$part"
        if (-not $DryRun -and -not $Fixture) { New-Item -ItemType Directory -Force $dir | Out-Null }
        $c = Invoke-Program "ui-$part" 'python' (@('-I', 'tools/android-ui.py', $part, '--serial', $serial, '--port', "$Port", '--out', $dir) + $UiArgs) $wt 900
        if ($DryRun) { return @{} }
        $j = $null
        try { $j = (Log-Text "ui-$part") | ConvertFrom-Json } catch { }
        $shots = @(Get-ChildItem -LiteralPath $dir -Recurse -Filter '*.png' -ErrorAction SilentlyContinue | Sort-Object FullName | ForEach-Object { $_.FullName })
        foreach ($s in $shots) { $script:screens.Add($s) }
        $f = @{ partOk = $(if ($j) { [bool]$j.ok } else { $false }); screenshots = $shots.Count; json = (Join-Path $logs "ui-$part.out.log") }
        if ($c -ne 0 -or -not $f.partOk) {
            foreach ($k in $f.Keys) { $script:steps["ui-$part"][$k] = $f[$k] }
            Fail "android-ui.py $part exit ${c}: $(if ($j -and $j.error) { "$($j.error)".Substring(0, [math]::Min(300, "$($j.error)".Length)) } else { Log-Tail "ui-$part" })"
        }
        $f.note = "ok, $($shots.Count) screenshots"
        $f
    }
}

# T560: the release APK install-map installs, and the task's own steps on this run's emulator. The build starts after check
# and after the boot's debug build have exited, so no two Gradle runs share the worktree; its version properties are the
# sweep's (tools\sweep.ps1, Build-Release), so the APK is the one the closing sweep would test. A worktree holds no release
# key, so it carries the debug key; install-map uninstalls first, so no re-signing is needed.
function Get-ReleaseApk {
    $abi = Query 'abi' $adb @('-s', $serial, 'shell', 'getprop', 'ro.product.cpu.abi')
    $dir = Join-Path $wt 'androidApp\build\outputs\apk\release'
    if ($DryRun) { return (Join-Path $dir 'androidApp-<abi>-release.apk') }
    if (-not $abi) { Fail "$serial did not answer its ABI (adb getprop ro.product.cpu.abi)" }
    $apk = Join-Path $dir "androidApp-$abi-release.apk"
    if (-not (Test-Path -LiteralPath $apk)) { $apk = Join-Path $dir 'androidApp-universal-release.apk' }
    if (-not (Test-Path -LiteralPath $apk)) { Fail "no release APK for $abi in $dir" }
    # With -Skip release-apk a reused worktree can hold an older head's build: Gradle's own record names its version.
    $built = ''
    try { $built = "$(@((Get-Content -Raw -LiteralPath (Join-Path $dir 'output-metadata.json') | ConvertFrom-Json).elements)[0].versionName)" } catch { }
    $want = "$((Query 'describe' 'git' @('-C', $wt, 'describe', '--tags', '--always')) -replace '^v', '')-sweep"
    if ($built -cne $want) { Fail "the release APK in $dir is $(if ($built) { $built } else { 'of an unread version' }), not this head's ${want}: run without -Skip release-apk" }
    $apk
}
if ($ownSteps.Count) {
    # A reused -Out: an earlier run's frames would be listed as this one's, also when this run stops before its steps.
    if ((Selected 'steps') -and -not $DryRun) {
        Get-ChildItem -LiteralPath (Join-Path $Out 'ui\steps') -Recurse -File -Filter '*.png' -ErrorAction SilentlyContinue | Where-Object { $_.LastWriteTime -lt $started } | Remove-Item -Force
    }
    Run-Step 'release-apk' {
        $count = Query 'commitCount' 'git' @('-C', $wt, 'rev-list', '--count', 'HEAD')
        $desc = (Query 'describe' 'git' @('-C', $wt, 'describe', '--tags', '--always')) -replace '^v', ''
        if ($DryRun) { $count = '<commit count>'; $desc = '<git describe>' }
        elseif (-not $count -or -not $desc) { Fail "no version for the release build (git rev-list --count: '$count'; git describe: '$desc')" }
        $c = Invoke-Program 'release-apk' (Join-Path $wt 'gradlew.bat') @(':androidApp:assembleRelease', "-PdystopoVersion=$desc-sweep", "-PdystopoVersionCode=$count", '--no-daemon', '--console=plain') $wt 2400
        if ($c -ne 0) { Fail "gradlew :androidApp:assembleRelease exit ${c}: $(Log-Tail 'release-apk')" }
        $apk = Get-ReleaseApk
        if ($DryRun) { return @{} }
        @{ apk = $apk; version = "$desc-sweep"; versionCode = [int]$count; note = "$([IO.Path]::GetFileName($apk)), $desc-sweep ($count)" }
    }
    Run-Step 'steps' {
        $dir = Join-Path $Out 'ui\steps'
        if (-not $DryRun -and -not $Fixture) { New-Item -ItemType Directory -Force $dir | Out-Null }
        $apk = Get-ReleaseApk
        # -UiArgs (--server for a step of the routes half) goes first: argparse keeps the last value, so these flags win.
        $c = Invoke-Program 'steps' 'python' (@('-I', 'tools/android-ui.py', 'features') + $UiArgs + @('--serial', $serial, '--port', "$Port", '--out', $dir,
            '--apk', $apk, '--feature-steps', ($ownSteps -join ','))) $wt (900 + 900 * $ownSteps.Count)
        if ($DryRun) { return @{} }
        $j = $null
        try { $j = (Log-Text 'steps') | ConvertFrom-Json } catch { }
        $shots = @(Get-ChildItem -LiteralPath $dir -Recurse -Filter '*.png' -ErrorAction SilentlyContinue | Sort-Object FullName | ForEach-Object { $_.FullName })
        foreach ($s in $shots) { $script:screens.Add($s) }
        $ran = @(if ($j) { foreach ($r in @($j.steps | Where-Object { $_ -and $_.step })) {
            $row = [ordered]@{ name = "$($r.step)"; ok = ($r.ok -is [bool] -and $r.ok); seconds = $r.s }
            if ($r.error) { $row.error = "$($r.error)" }
            if ($r.skipped) { $row.skipped = "$($r.skipped)" } # ok with a skip: the step ran and tested nothing (sync without --server)
            [pscustomobject]$row
        } })
        # install-map and alive run in every such call and count as the task's own (ADR 0088, 6): their absence is a failure too.
        $missing = @(@('install-map') + $ownSteps + @('alive') | Select-Object -Unique | Where-Object { @($ran | ForEach-Object { $_.name }) -cnotcontains $_ })
        $red = @($ran | Where-Object { -not $_.ok })
        $skippedNamed = @($ran | Where-Object { $_.ok -and $_.skipped -and $ownSteps -ccontains $_.name })
        $f = [ordered]@{ named = $ownSteps; ran = $ran; missing = $missing; partOk = [bool]($j -and $j.ok -is [bool] -and $j.ok); apk = $apk; screenshots = $shots.Count
            json = (Join-Path $logs 'steps.out.log') }
        $why = @()
        if (-not $j) { $why += "no readable result in $($f.json)" }
        if ($missing.Count) { $why += "did not run: $($missing -join ', ')" }
        if ($red.Count) { $why += "red: $(@($red | ForEach-Object { "$($_.name)$(if ($_.error) { " ($("$($_.error)".Substring(0, [math]::Min(300, "$($_.error)".Length))))" })" }) -join '; ')" }
        if ($skippedNamed.Count) { $why += "named but skipped: $(@($skippedNamed | ForEach-Object { "$($_.name) ($($_.skipped))" }) -join ', ')" }
        if (-not $why.Count -and -not $f.partOk) { $why += "the part's ok is false$(if ($j.error) { ": $($j.error)" })" }
        if ($c -ne 0 -or $why.Count) {
            foreach ($k in @($f.Keys)) { $script:steps['steps'][$k] = $f[$k] }
            Fail "android-ui.py features --feature-steps $($ownSteps -join ',') exit ${c}: $(if ($why.Count) { $why -join '; ' } else { 'every step green' })$(if (-not $j) { ": $(Log-Tail 'steps')" })"
        }
        $f.note = "ran $(@($ran | ForEach-Object { "$($_.name) $(if ($_.skipped) { "skipped ($($_.skipped))" } else { 'ok' })" }) -join ', '); $($shots.Count) screenshots"
        $f
    }
}

# T296: the sweep through one part, in the sweep's own order (Get-SweepPlan), into the worktree's out\verify-sweep (the
# sweep takes -Out relative to its checkout only).
$script:sweepRan = $false
# T401: a mapped sweep with nothing to run reads skipped, with the map's word.
if ($mappedRun -and $script:mappedPlan -and -not $script:mappedPlan.run.Count -and (Selected 'sweep')) {
    $script:steps['sweep'].status = 'skipped'; $script:steps['sweep'].note = 'no sweep part to run (the map step says why)'
}
if ($SweepThrough -or ($mappedRun -and $script:steps['sweep'].status -ne 'skipped')) {
    Run-Step 'sweep' {
        $plan = if ($mappedRun) { $script:mappedPlan } else { Get-SweepPlan }
        if (-not $plan) { Fail 'the map step did not run, so the parts are not known' }
        if ($plan.error) { Fail $plan.error }
        if ($plan.emulators -and -not $Fixture -and (-not $EmuPort -or -not $Port -or -not $Avd)) { Fail "the $(if ($mappedRun) { 'set' } else { 'range' }) holds a device part ($($plan.run -join ', ')): give -Avd, -EmuPort and -Port from the brief" } # T454: -SweepThrough too
        if ($Port -eq 8765 -or $EmuPort -eq 5554) { Fail '8765 and console 5554 are the coordinator''s' }
        $rel = 'out\verify-sweep'
        $argv = @('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', (Join-Path $wt 'tools\sweep.ps1'), '-Out', $rel, '-NoDaemon')
        if ($mappedRun) { $argv += @('-Only', ($plan.run -join ',')) }
        elseif ($plan.skip.Count) { $argv += @('-Skip', ($plan.skip -join ',')) }
        if ($(if ($mappedRun) { $plan.run -notcontains 'bothunits' } else { $SweepThrough -ne 'bothunits' })) { $argv += '-NoBothUnits' }
        if ($Avd) { $argv += @('-Avd', $Avd) }
        if ($EmuPort) { $argv += @('-EmuPort', "$EmuPort") }
        if ($Port) { $argv += @('-Port', "$Port") }
        if ($AvdHome) { $argv += @('-AvdHome', $AvdHome) }
        if ($plan.emulators) { $argv += @('-WaitForSlot', "$SlotWaitMinutes") } # T375
        if ($PrivateLimitGB -gt 0 -and $SweepArgs -notcontains '-EmuLimitGB') { $argv += @('-EmuLimitGB', "$PrivateLimitGB") } # T492
        $argv += $SweepArgs
        $what = if ($mappedRun) { "the mapped parts" } else { "through $SweepThrough" }
        $f = [ordered]@{ through = $(if ($mappedRun) { $null } else { $SweepThrough }); run = $plan.run; skippedParts = $plan.skip; emulators = $plan.emulators }
        if ($DryRun -and $mappedRun) { Put "  sweep of the mapped parts: -Only $($plan.run -join ','); $($plan.emulators) emulator(s)" }
        elseif ($DryRun) { Put "  sweep through ${SweepThrough}: runs $($plan.run -join ', '); skips $(if ($plan.skip.Count) { $plan.skip -join ', ' } else { 'nothing' }); $($plan.emulators) emulator(s)" }
        if ($plan.emulators) { $script:sweepRan = -not $DryRun; $script:bootStarted = (Get-Date).ToUniversalTime() }
        # T375: a wait for a slot per emulator the range boots, and one more for a reboot that loses its slot meanwhile.
        $c = Invoke-Program 'sweep' 'powershell.exe' $argv $wt (60 * ($SweepCeilingMinutes + $(if ($plan.emulators) { $SlotWaitMinutes * ($plan.emulators + 1) } else { 0 })))
        if ($DryRun) { return $f }
        $sumFile = Join-Path $wt "$rel\summary.json"
        $j = $null
        try { $j = Get-Content -Raw -LiteralPath $sumFile | ConvertFrom-Json } catch { }
        $f.summary = $sumFile
        if ($j) {
            $f.sweepOk = [bool]$j.ok; $f.failed = @($j.failed)
            $f.ran = @($j.parts.PSObject.Properties | ForEach-Object { $_.Name })
            if ($null -ne $j.retried) { $f.retried = $j.retried } # T292's reruns, when its summary carries them
            if ($j.sheet) { $f.sheet = $j.sheet; $sheetPath = Join-Path $wt $j.sheet; if (Test-Path -LiteralPath $sheetPath) { $script:screens.Add($sheetPath) } }
        }
        $f.note = if ($j) { "$($f.ran.Count) parts ran $(if ($mappedRun) { "($($plan.run -join ', '))" } else { "through $SweepThrough" }); failed: $(if ($f.failed.Count) { $f.failed -join ', ' } else { 'none' })" } else { "no summary.json in $rel" }
        if ($c -ne 0 -or -not $j -or -not $j.ok) {
            foreach ($k in @($f.Keys)) { $script:steps['sweep'][$k] = $f[$k] }
            Fail "sweep.ps1 $what exit ${c}: $($f.note) (steps.tsv in $rel)"
        }
        $f
    }
}

# T401: startup's stages judged against the branch's launch budget, by android-startup.py's own check (sweep-parts.py
# --judge-startup), when the set held startup and the PC was alone; the PC is read again at the end, since a run beside
# another emulator or build reads slow and fails its ceilings on a false reading (ADR 0070). Runs after a red sweep too,
# so the stage that went over is named.
if ($mappedRun -and (Selected 'startup')) {
    if (-not $script:startupDecision) {
        $script:steps['startup'].status = 'skipped'; $script:steps['startup'].note = 'startup not in the set'
    } elseif ($script:startupDecision -ne 'run') {
        $script:steps['startup'].status = 'skipped'; $script:steps['startup'].note = $script:startupDecision
    } elseif ($script:sweepRan -or $DryRun -or $Fixture) {
        Run-Step 'startup' {
            $report = Join-Path $wt 'out\verify-sweep\startup.json'
            $budgetRoot = if (Test-Path (Join-Path $wt 'tools\launch-budget.json')) { $wt } else { $here }
            $toolRoot = if (-not $Fixture -and (Test-Path (Join-Path $wt 'tools\sweep-parts.py'))) { $wt } else { $here }
            $argv = @('-I', (Join-Path $toolRoot 'tools\sweep-parts.py'), '--judge-startup', $report, '--budget', (Join-Path $budgetRoot 'tools\launch-budget.json'))
            $line = "$wt> python " + (($argv | ForEach-Object { Quote $_ }) -join ' ')
            $script:commands.Add([ordered]@{ step = 'startup'; id = 'judge-startup'; command = $line })
            if ($DryRun) { Put "  $line"; $null = Get-Busy 'after'; return @{} }
            $after = @(Get-Busy 'after')
            if ($after.Count) {
                $script:steps['startup'].busy = $after
                return @{ judged = $false; note = "startup not judged: PC busy at the end of the run ($($after -join ', '))" }
            }
            $o = Read-Program 'python' $argv $(if (Test-Path $wt) { $wt } else { $main }) 120
            $j = $null
            try { $j = $o.out | ConvertFrom-Json } catch { }
            if (-not $j -or $j.error) { Fail "startup not judged: $(if ($j -and $j.error) { $j.error } else { (("$($o.out) $($o.err)") -replace '\s+', ' ').Trim() })" }
            $f = [ordered]@{ judged = $true; red = [bool]$j.red; stages = $j.stages; over = @($j.over); missing = @($j.missing); closest = $j.closest; report = $report }
            if ($j.red) { foreach ($k in @($f.Keys)) { $script:steps['startup'][$k] = $f[$k] }; Fail "startup over its budget: $(@($j.reasons) -join '; ')" }
            $f.note = "judged alone: $($j.stages) stages within their ceilings$(if ($j.closest) { "; closest $($j.closest.name) $($j.closest.medianMs) of $($j.closest.ceilingMs) ms ($($j.closest.pct)%)" })"
            $f
        } -Cleanup
        if ($script:steps['startup'].judged -eq $false) { $script:steps['startup'].status = 'skipped' }
    }
}

# T296: the Checks file's checks, one step each. {wt}, {main} and {out} in a check's run and file become the verify
# worktree, the main checkout and -Out.
function Expand([string]$s) { $s.Replace('{wt}', $wt).Replace('{main}', $main).Replace('{out}', $Out) }
function Same($a, $b) {
    if ($null -eq $a -or $null -eq $b) { return ($null -eq $a) -and ($null -eq $b) }
    $num = { param($x) $x -is [int] -or $x -is [long] -or $x -is [double] -or $x -is [decimal] }
    if ((& $num $a) -and (& $num $b)) { return [double]$a -eq [double]$b }
    (ConvertTo-Json -InputObject $a -Compress -Depth 20) -ceq (ConvertTo-Json -InputObject $b -Compress -Depth 20)
}
# A dotted path into parsed JSON (numbers index a list: views.0.ok); @{ found; value }.
function Walk($o, [string]$path) {
    foreach ($seg in ($path -split '\.')) {
        if ($null -eq $o) { return @{ found = $false } }
        if ($o -is [array] -and $seg -match '^\d+$') { if ([int]$seg -ge $o.Count) { return @{ found = $false } }; $o = $o[[int]$seg]; continue }
        $p = $o.PSObject.Properties[$seg]
        if (-not $p -or $o -is [string] -or $o -is [ValueType]) { return @{ found = $false } }
        $o = $p.Value
    }
    @{ found = $true; value = $o }
}
function Short($v) { $t = ConvertTo-Json -InputObject $v -Compress -Depth 5; if ($t.Length -gt 120) { $t.Substring(0, 117) + '...' } else { $t } }
foreach ($chk in $script:checkList) {
    Run-Step "chk-$($chk.name)" {
        $id = "chk-$($chk.name)"
        $keys = @($chk.PSObject.Properties | ForEach-Object { $_.Name })
        $f = [ordered]@{}
        if ($chk.about) { $f.about = "$($chk.about)" }
        $said = @()
        function Keep { foreach ($k in @($f.Keys)) { $script:steps[$id][$k] = $f[$k] } }
        if ($chk.run) {
            $argv = @($chk.run | ForEach-Object { Expand "$_" })
            $timeout = if ($chk.timeout) { [int]$chk.timeout } else { 600 }
            $code = Invoke-Program $id $argv[0] @($argv | Select-Object -Skip 1) $wt $timeout
            if (-not $DryRun) {
                $want = if ($keys -contains 'exit') { [int]$chk.exit } else { 0 }
                $f.exitCode = $code; $f.expectedExit = $want
                if ($code -ne $want) { Keep; Fail "exit $code, expected ${want}: $(Log-Tail $id)" }
                $said += "exit $code"
            }
        }
        if ($keys -contains 'tests' -or $keys -contains 'minTests') {
            if ($DryRun) { Put "  count the tests in its output$(if ($keys -contains 'tests') { ": $($chk.tests)" } else { ": at least $($chk.minTests)" })" }
            else {
                $text = (Log-Text $id 'out') + "`n" + (Log-Text $id 'err')
                $pattern = if ($chk.testsPattern) { "$($chk.testsPattern)" } else { 'Ran (\d+) tests?\b' } # unittest's line
                $ms = [regex]::Matches($text, $pattern)
                if (-not $ms.Count) { Keep; Fail "no test count in its output (pattern $pattern)" }
                $n = [int]$ms[$ms.Count - 1].Groups[1].Value
                $f.tests = $n
                if ($keys -contains 'tests') { $f.expectedTests = [int]$chk.tests; if ($n -ne [int]$chk.tests) { Keep; Fail "$n tests, expected $($chk.tests)" } }
                if ($keys -contains 'minTests') { $f.minTests = [int]$chk.minTests; if ($n -lt [int]$chk.minTests) { Keep; Fail "$n tests, expected at least $($chk.minTests)" } }
                $said += "$n tests"
            }
        }
        if ($keys -contains 'path') {
            $src = if ($chk.file) { Expand "$($chk.file)" } else { 'its output' }
            $f.path = "$($chk.path)"; $f.expected = $chk.equals
            if ($chk.file) { $f.file = $src }
            if ($DryRun) { Put "  read $src at $($chk.path), expect $(Short $chk.equals)"; return @{} }
            $j = $null
            try { $raw = if ($chk.file) { Get-Content -Raw -LiteralPath $src } else { Log-Text $id 'out' }; $j = $raw | ConvertFrom-Json } catch { }
            if ($null -eq $j) { Keep; Fail "no JSON in $src" }
            $w = Walk $j "$($chk.path)"
            if (-not $w.found) { Keep; Fail "no $($chk.path) in $src" }
            $f.value = $w.value
            if (-not (Same $w.value $chk.equals)) { Keep; Fail "$($chk.path) is $(Short $w.value), expected $(Short $chk.equals) ($src)" }
            $said += "$($chk.path) = $(Short $w.value)"
        }
        if ($DryRun) { return @{} }
        $f.note = $said -join '; '
        $f
    }
}

# T474: the brief's scenario script, after the checks and before the stop: on this run's emulator when it booted, else
# with none (a run with no boot, or a sweep that stopped its own). Its output is quoted in judge-input.md.
if ($Scenario) {
    Run-Step 'scenario' {
        $dir = Join-Path $Out 'scenario'
        if (-not $DryRun) { New-Item -ItemType Directory -Force $dir | Out-Null }
        if ($Scenario -like '*.py') { $exe = 'python'; $argv = @('-I', $Scenario) }
        else { $exe = 'powershell.exe'; $argv = @('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', $Scenario) }
        $vars = [ordered]@{ VERIFY_TASK = $Task; VERIFY_SERIAL = $(if ($script:bootRan) { $serial } else { '' }); VERIFY_PORT = $(if ($script:bootRan) { "$Port" } else { '' })
            VERIFY_OUT = $dir; VERIFY_WT = $wt }
        foreach ($k in $vars.Keys) { if ($vars[$k]) { Set-Item "env:$k" $vars[$k] } }
        try { $c = Invoke-Program 'scenario' $exe $argv $(if (Test-Path $wt) { $wt } else { $main }) $ScenarioTimeout }
        finally { foreach ($k in $vars.Keys) { Remove-Item "env:$k" -ErrorAction SilentlyContinue } }
        if ($DryRun) { return @{} }
        $shots = @(Get-ChildItem -LiteralPath $dir -Recurse -Filter '*.png' -ErrorAction SilentlyContinue | Sort-Object FullName | ForEach-Object { $_.FullName })
        foreach ($s in $shots) { $script:screens.Add($s) }
        $n = @((Log-Text 'scenario' 'out') -split "`r?`n" | Where-Object { $_.Trim() }).Count
        $f = [ordered]@{ script = $Scenario; exitCode = $c; serial = $vars.VERIFY_SERIAL; lines = $n; screenshots = $shots.Count
            outLog = (Join-Path $logs 'scenario.out.log'); errLog = (Join-Path $logs 'scenario.err.log') }
        if ($c -ne 0) { foreach ($k in @($f.Keys)) { $script:steps['scenario'][$k] = $f[$k] }; Fail "the scenario exit ${c}: $(Log-Tail 'scenario')" }
        $f.note = "exit 0, $n lines of output$(if ($shots.Count) { ", $($shots.Count) PNGs" }), $(if ($f.serial) { "on $serial" } else { 'no emulator of this run' }) (judge-input.md quotes it)"
        $f
    }
}

$stopCommand ='powershell -ExecutionPolicy Bypass -File ' + ((EmuArgs @('-Stop', '-Delete') | Select-Object -Skip 4 | ForEach-Object { Quote $_ }) -join ' ')
if ($KeepEmulator -and (Selected 'stop')) {
    $script:steps['stop'].status = 'kept'
    $script:steps['stop'].note = "-KeepEmulator: stop it yourself with $stopCommand, then read the guard with -Only stop,guard"
} elseif ($script:bootRan -or $DryRun -or $Only -contains 'stop') {
    Run-Step 'stop' {
        $c = Invoke-Program 'stop' 'powershell.exe' (EmuArgs @('-Stop', '-Delete')) $wt 300
        if ($DryRun) { return @{} }
        if ($c -ne 0) { Fail "android-emu.ps1 -Stop -Delete exit ${c}: $(Log-Tail 'stop')" }
        $listing = Query 'adbDevicesAfter' $adb @('devices')
        if ($listing -match "(?m)^$([regex]::Escape($serial))\s") { Fail "$serial still listed by adb devices after the stop" }
        @{ note = "$serial stopped and $Avd deleted; adb devices no longer lists it" }
    } -Cleanup
}

# Figures from the guard's log since the boot: free RAM is in its start line and in every per-GB line, private bytes in
# those lines and in its end line (peak private).
function Read-Guard([datetime]$since) {
    $log = Join-Path $wt "out\emulator-guard-$Avd.log"
    $g = [ordered]@{ log = $log; lines = 0; lowestFreeGB = $null; lowestCommitGB = $null; peakPrivateGB = $null; stops = @() }
    $stamp = '^(\d{4}-\d\d-\d\dT[\d:.]+Z)\s+(.*)$'
    function In-Range([string]$line) {
        if ($line -notmatch $stamp) { return $null }
        $t = [datetime]::Parse($Matches[1], [Globalization.CultureInfo]::InvariantCulture, [Globalization.DateTimeStyles]::RoundtripKind).ToUniversalTime()
        if ($t -lt $since) { return $null }
        $Matches[2]
    }
    if (Test-Path $log) {
        foreach ($line in Get-Content -LiteralPath $log) {
            $body = In-Range $line
            if ($null -eq $body) { continue }
            $g.lines++
            foreach ($m in [regex]::Matches($body, 'free (?:now |RAM )?([\d,]+\.\d) GB')) {
                $v = [double]($m.Groups[1].Value -replace ',', '')
                if ($null -eq $g.lowestFreeGB -or $v -lt $g.lowestFreeGB) { $g.lowestFreeGB = $v }
            }
            foreach ($m in [regex]::Matches($body, 'commit headroom ([\d,]+\.\d) GB')) { # T492
                $v = [double]($m.Groups[1].Value -replace ',', '')
                if ($null -eq $g.lowestCommitGB -or $v -lt $g.lowestCommitGB) { $g.lowestCommitGB = $v }
            }
            foreach ($m in [regex]::Matches($body, 'private (?:bytes )?([\d,]+\.\d) GB')) {
                $v = [double]($m.Groups[1].Value -replace ',', '')
                if ($null -eq $g.peakPrivateGB -or $v -gt $g.peakPrivateGB) { $g.peakPrivateGB = $v }
            }
        }
    }
    $stopLog = Join-Path $lockDir 'stop.log'
    if (Test-Path $stopLog) {
        foreach ($line in Get-Content -LiteralPath $stopLog) {
            $body = In-Range $line
            if ($null -ne $body -and ($body -match "\b$([regex]::Escape($serial))\b" -or $body -match "\($([regex]::Escape($Avd))\b")) { $g.stops += $body }
        }
    }
    $g
}

if ($script:bootRan -or $script:sweepRan -or $DryRun -or $Only -contains 'guard') {
    Run-Step 'guard' {
        if ($DryRun) { Put "  read $(Join-Path $wt "out\emulator-guard-$Avd.log") and $(Join-Path $lockDir 'stop.log')"; return @{} }
        $since = if ($Fixture) { [datetime]::MinValue } elseif ($script:bootStarted) { $script:bootStarted } else { $started.ToUniversalTime() }
        if ($Only -contains 'guard' -and -not $script:bootRan) { $since = (Get-Date).ToUniversalTime().AddDays(-1) } # a later -Only stop,guard: the last day's lines
        $g = Read-Guard $since
        $g.note = "lowest free $($g.lowestFreeGB) GB, lowest commit headroom $($g.lowestCommitGB) GB, peak private $($g.peakPrivateGB) GB, $($g.stops.Count) stop.log lines"
        if (-not $g.lines) { $g.note = "no guard lines since the boot in $($g.log)" }
        if ($g.stops.Count) { foreach ($k in @($g.Keys)) { $script:steps['guard'][$k] = $g[$k] }; Fail "stop.log: $($g.stops -join ' | ')" }
        $g
    } -Cleanup
}

# T474: the judge's input, last and after a failure too: the summary is written first, then read back into judge-input.md.
Run-Step 'judge-input' {
    $dest = Join-Path $Out 'judge-input.md'
    if ($DryRun) { Put "  write $dest from $(Join-Path $Out 'verify-summary.json')"; return @{} }
    Write-Summary
    $r = Write-JudgeInput (Join-Path $Out 'verify-summary.json') $dest
    @{ file = $dest; pngs = $r.pngs; jsons = $r.jsons; note = "$dest ($($r.pngs) PNGs, $($r.jsons) JSON files listed): the runner reports this path" }
} -Cleanup

if ($DryRun) {
    Say "dry run: $($script:commands.Count) commands listed, nothing run$(if ($script:failed) { "; step $($script:failed) cannot run as given" })"
    if ($script:failed) { exit 1 }
    exit 0
}
Write-Summary
Write-Output ''
$script:textLines | ForEach-Object { Write-Output $_ }
if ($script:failed) { exit 1 }
exit 0
