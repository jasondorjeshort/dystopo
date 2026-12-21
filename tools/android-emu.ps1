# Boots a headless emulator, installs the debug app, pushes the Rainier region pack, launches the app and
# forwards its debug server, so agents can `curl` it:
#
#   powershell -ExecutionPolicy Bypass -File tools\android-emu.ps1 -Build
#   curl -H "X-Dystopo-Token: <token>" http://localhost:8686/health
#
# Every request needs the app's per-launch loopback token (T49), as `-H "X-Dystopo-Token: <token>"` or
# `?t=<token>`. T57: the debug routes answer on a random device port per launch, logged with the token only
# in logcat (`I/Dystopo: debug server on port N token T`); this script reads that line and forwards -Port to
# that device port, and ends by printing the token. Both change whenever the app restarts: run
# `tools\android-emu.ps1 -Avd <avd> -EmuPort <n> -Port <p> -Forward` (or the Python tools, which do it
# themselves) to re-read them. The app setting debugFixedPort=1 keeps the debug routes on the tile port (8688 in a debug build, T303) with the
# GET /health token bootstrap (from the next launch); the script then still finds the port in logcat.
#
# Several emulators side by side: give each its own AVD, console port and host port. The serial is
# emulator-<EmuPort>; every adb call in this script (and android-push-pack.ps1) uses it, and the run ends
# by printing it for ANDROID_SERIAL:
#
#   powershell -ExecutionPolicy Bypass -File tools\android-emu.ps1 -Avd dystopo35-T28a -EmuPort 5570 -Port 8694
#   powershell -ExecutionPolicy Bypass -File tools\android-emu.ps1 -Avd dystopo35-T28a -EmuPort 5570 -Port 8694 -Stop
#
# T147: two starts at once in one checkout work: -Build builds one at a time (a lock per checkout, a log per AVD) and
# android-push-pack.ps1 makes each run's sprite sheet in a folder of its own (out\push-pack\<pid>-<random>).
#
# The script only ever acts on the emulator running -Avd: an emulator on -EmuPort that runs another AVD,
# or a host port already forwarded to another device, stops the run instead of being reused. Without
# -EmuPort it reuses the running instance of -Avd, or boots on the first free even port from 5554.
#
# T81, device matrix and network: -Api <n> boots the google_apis x86_64 image of that API level (installed with
# sdkmanager when missing; the minimum supported is 26), -Device a hardware profile (pixel_tablet for a tablet),
# -Locale de-DE the system locale (emulator -change-locale, at boot), -FontScale 2.0 and -Dark the system font
# scale and night mode (applied after boot, every run), -NetSpeed/-NetDelay the emulator's network throttling
# (gsm edge umts hsdpa lte full, gprs edge umts none; at boot, and also set on a running emulator through its
# console). -BootOnly stops after the boot and those settings: no build, install, push or debug forward (the
# release parts in tools/android-ui.py install their own APK).
#
#   powershell -ExecutionPolicy Bypass -File tools\android-emu.ps1 -Avd dystopo26-T81 -EmuPort 5662 -Port 9055 -Api 26 -BootOnly -AvdHome E:\dystopo-avd
#   powershell -ExecutionPolicy Bypass -File tools\android-emu.ps1 -Avd dystopo35-tab -EmuPort 5664 -Port 9056 -Device pixel_tablet -Locale de-DE -BootOnly
#
# T105: -Server <url>|none sets the app's server from its first start (written into a fresh install's preferences with
# run-as, then POST /settings?server= once it runs); without it a debug build on an emulator uses the host's 8765, the
# coordinator's live viewer, so a task or sweep emulator should pass its own server or none.
#
# T287: -Fix "lat,lon[,alt]" (default Paradise at Rainier, 46.7864,-121.7366,1629) is sent with `adb emu geo fix` after
# every boot or -SnapshotLoad, also with -BootOnly, before the install and the first launch: an emulator never given a
# fix reports its own default position, outside the public areas, and the app's first launch recentres there. -NoFix
# sends none; a phone (-NoEmulator) gets none. A part that sets its own fix later still does.
# T299: the altitude (metres) becomes the fix's Location.altitude, a height above the WGS84 ellipsoid, not above sea
# level: the default 1629 is Paradise's about 1,650 m above sea level less the geoid's about 21 m there (EGM2008 lies
# about 21 m below the ellipsoid at Rainier). Without one the console sends 0 and the readout shows "elevation 0 ft";
# "lat,lon" with no altitude sends none.
#
# Needs tools\android-sdk.ps1 first. The AVD lives under -AvdHome (default ANDROID_AVD_HOME, else <sdk>\avd);
# each takes about 6 GB, so put several on a big disk. -Stop -Delete removes the AVD after stopping it.
# The emulator needs CPU virtualization: Windows Hypervisor Platform (WHPX) or the Android Emulator
# hypervisor driver (AEHD); both need an administrator once (see docs/reference/android-emulator.md). Without either the
# script stops with instructions: x86_64 images under pure software emulation (-accel off) start QEMU but
# never run the guest on emulator 37 (tested 2026-10), and ARM images are refused on x86_64 hosts.
# -Accel off still tries, for experiments. -Gpu picks the emulator GPU at boot (default: host when there is a
# hardware GPU; swiftshader draws no MapLibre text or dashes). To change it, -Stop the AVD and boot again;
# the app is reinstalled and the packs re-pushed on every run (a GPU mode change can wipe the app).
#
# T273, snapshots (docs/reference/android-emulator.md, Snapshots): every boot is a cold boot (-no-snapshot-load
# -no-snapshot-save: no Quick Boot load at the start, no save at the exit; a console save still works). -SnapshotSave
# <name> saves the emulator as <name> at the end of the run (after the install and the push, or after the boot with
# -BootOnly, so -BootOnly -SnapshotSave on a running emulator saves without installing anything), the app stopped first
# so no process with a stale token or debug port is restored. -SnapshotLoad <name> loads it into the running emulator
# instead of booting, reads the console's OK or KO, reconnects adb when it stays offline, and skips the install and the
# push: the guest's disk is the snapshot's, so whatever was installed, imported or downloaded after the save is gone,
# and a caller that needs more installs and seeds it after the load. A KO exits 3: the snapshot is missing or no longer
# matches the emulator, the image or the AVD; save it again. An app that does not start within 120 s after the load
# exits 4 (a stuck guest was saved: reboot, save again on a quiet guest, a few minutes after the boot). After a boot and after a load the script waits for the
# guest's storage (the package manager and a writable /sdcard) before it installs anything or exits.
#
#   powershell -ExecutionPolicy Bypass -File tools\android-emu.ps1 -Avd dystopo35-T273 -EmuPort 5574 -Port 8698 -BootOnly -SnapshotSave clean
#   powershell -ExecutionPolicy Bypass -File tools\android-emu.ps1 -Avd dystopo35-T273 -EmuPort 5574 -Port 8698 -SnapshotLoad clean
#
# T558, a hung boot (finding docs/findings/2026-12-21-a-wedged-netsimd-hangs-every-new-emulator.md): a fresh boot with no sign
# of progress -BootHangSeconds (180) after its start is called hung (one line with the log's last line, the netsim startup
# count, adb's state and the qemu's private bytes); a hung, timed-out or exited-before-boot emulator is stopped by the lock's
# PIDs, its lock, guard and ports freed, and booted once more. Before every boot, inside the lock mutex, a leftover netsimd is
# stopped by the PID in %TEMP%\netsim.ini when nothing else is an emulator; a hung boot whose reset that rule refuses exits 5
# with one line naming netsimd and the emulators that block it. -Stop waits for the qemu, emulator.exe and the qemu's kill
# helper, which holds the log 20 s (a boot into a held log exits code 1). -DecideBoot <file> prints these decisions for
# figures and touches nothing (tools/test_android_emu_boot.py); -TestHangBoot starts the qemu paused, for the forced-hang check.
param(
    [string]$Avd = 'dystopo35',
    [string]$SystemImage = 'system-images;android-35;google_apis;x86_64',
    [string]$Device = 'pixel_6',
    # Host port forwarded to the app's debug server (T57: a random device port per launch, read from logcat).
    [int]$Port = 8686,
    # T57: only re-read the debug port and token from logcat and re-forward -Port (after an app restart).
    [switch]$Forward,
    # Emulator console port (even, 5554-5682); adb uses EmuPort+1 and the serial is emulator-<EmuPort>.
    [int]$EmuPort = 0,
    # Kill this AVD's emulator (found by -EmuPort or by AVD name) and remove its port forward.
    [switch]$Stop,
    # With -Stop: also delete the AVD (its .avd folder and .ini, about 6 GB each).
    [switch]$Delete,
    # Where AVDs live (created and booted from). Default: ANDROID_AVD_HOME, else <sdk>\avd. Each AVD takes
    # about 6 GB, so point this at a big disk when running several.
    [string]$AvdHome = '',
    # The APK to install. T454: by default the newest debug APK in androidApp\build\outputs\apk\debug\: androidApp-debug.apk,
    # or the split androidApp-x86_64-debug.apk or androidApp-universal-debug.apk that a Gradle run asking for a release task
    # too writes there (the ABI splits are on for any such run, androidApp/build.gradle.kts).
    [string]$Apk = '',
    [switch]$Build,
    [string]$Dem = 'out\rainier-dem.pmtiles',
    [string]$Osm = 'out\rainier-outdoors.pmtiles',
    [switch]$NoPush,
    # Push the packs as a named pack (<name>-dem.pmtiles, <name>-outdoors.pmtiles); see android-push-pack.ps1.
    [string]$PackName = '',
    [int]$BootTimeoutMinutes = 60,
    [ValidateSet('auto', 'on', 'off')] [string]$Accel = 'auto',
    # Emulator GPU. auto: host when the machine has a hardware GPU, else swiftshader_indirect. Under the
    # software GPU MapLibre draws no text and no dash patterns (found in T25), so tours need host.
    [ValidateSet('auto', 'host', 'swiftshader_indirect', 'angle_indirect')] [string]$Gpu = 'auto',
    # T190: guest RAM in MB. 3072 measured at 4.1 GB of host working set for the qemu and emulator.exe pair after a minute
    # of the map (2048: 3.7 GB, and an ANR dialog on the guest), so the cap of 2 costs about 8.5 GB; docs/reference/machines.md.
    [int]$Memory = 3072,
    [int]$Cores = 4,
    # Use a connected device (a phone with USB debugging) instead of an emulator; -Serial picks one of several.
    [switch]$NoEmulator,
    [string]$Serial = '',
    # T81: API level of the system image (overrides -SystemImage); 0 keeps -SystemImage.
    [int]$Api = 0,
    # T81: system locale at boot (BCP 47, e.g. de-DE); '' leaves the image's.
    [string]$Locale = '',
    # T81: system font scale after boot (0 leaves it; 1.0 resets).
    [double]$FontScale = 0,
    # T81: system night mode after boot.
    [switch]$Dark,
    # T81: emulator network speed and latency ('' leaves them).
    [string]$NetSpeed = '',
    [string]$NetDelay = '',
    # T81: boot (and apply the settings above) only.
    [switch]$BootOnly,
    # T81: emulator feature flags at boot (-feature X), e.g. GLESDynamicVersion: older images otherwise offer only
    # OpenGL ES 2 and MapLibre (ES 3) crashes in its render thread.
    [string[]]$Feature = @(),
    # T105: the app's server (Settings > Sources) from its first start: a URL the emulator reaches (the host is 10.0.2.2),
    # or 'none' for no server (the packs and the public sources). Not given: the debug build's own default on an
    # emulator, the host's 8765 (AppSettings.EMULATOR_DEBUG_SERVER).
    [string]$Server = '',
    # T190: who holds this emulator's lock (the task or role of the brief, e.g. T190 or T190-verify); default: the AVD
    # name without its dystopoNN- prefix. Named in the refusal when the cap is reached.
    [string]$Owner = '',
    # T231: the guard and admission by RAM, for this boot only (0: the emulators block of .claude/hooks/policy.json).
    # The guard (tools\android-emu-guard.ps1, T492) stops this emulator when the PC's free RAM or commit headroom stays
    # under -FreeFloorGB (the larger of two emulators first), or at once when its qemu private bytes pass the backstop:
    # -PrivateLimitGB, or 0 for one scaled to the PC's RAM; a boot waits up to -RamWaitMinutes, then refuses, while free
    # RAM is under -BootCostGB plus -FreeFloorGB (plus what emulators still booting will take).
    [double]$PrivateLimitGB = 0,
    [double]$FreeFloorGB = 0,
    [double]$BootCostGB = 0,
    [int]$RamWaitMinutes = 5,
    # T273: save the emulator as this snapshot at the end of the run (the app stopped first).
    [string]$SnapshotSave = '',
    # T273: load this snapshot into the running emulator instead of booting it, then launch the app (no install, no push).
    [string]$SnapshotLoad = '',
    # T273: the longest wait for the guest's storage after a boot or a load.
    [int]$StorageWaitSeconds = 180,
    # T287: the emulator's GPS fix ("lat,lon[,alt]", alt in metres above the ellipsoid, T299), sent after the boot (or
    # the load) and before the install and the first launch. Default Paradise at Rainier, inside the pushed pack (the
    # position tools\android-firstrun.py uses), at 1629 m: about 1,650 m above sea level less the geoid's about 21 m.
    [string]$Fix = '46.7864,-121.7366,1629',
    # T287: send no fix (the emulator keeps its own default position, outside the public areas).
    [switch]$NoFix,
    # T375 (ADR 0070): while the emulator cap is reached, wait up to this many minutes for a free slot instead of refusing
    # (0: refuse at once, as before). Both cap checks wait (the early one before the build, the real one before the boot)
    # on one deadline; the oldest waiter goes first (a ticket in the lock folder, header of The emulator cap below).
    [double]$WaitForSlot = 0,
    # T375, for tests only: stop after the slot decision (the lock written in the lock folder, then exit 0; nothing is built,
    # created or booted, and adb is never called). Only in this mode are -TestLockDir (a scratch lock folder in place of
    # emulators.lockDir), -TestAdbSerials (the emulators adb would list, comma-separated) and -TestHoldSeconds (stay alive
    # that long after taking the slot, so the lock reads live) honoured; given without it they are refused, so they can
    # never steer a real boot past the cap.
    [switch]$SlotDecisionOnly,
    [string]$TestLockDir = '',
    [string[]]$TestAdbSerials = @(),
    [int]$TestHoldSeconds = 0,
    # T410: with it, the cap of this decision (in place of emulators.max), so a test does not depend on the machine's policy.
    [int]$TestMax = 0,
    # T558, the boot watchdog: a fresh boot is called hung when, this many seconds after the start, the emulator's log has
    # no "Monitoring duration of emulator setup", adb has never listed the serial as `device`, and the qemu's private bytes
    # grew less than -BootHangGrowthGB from their first sample. -BootTimeoutMinutes stays the bound otherwise.
    [int]$BootHangSeconds = 180,
    [double]$BootHangGrowthGB = 0.3,
    # T558, for the forced-hang check only: start this boot's qemu paused (-qemu -S), so it never runs the guest. It touches
    # only this emulator's own process (never netsim.ini, which every emulator of the account reads).
    [switch]$TestHangBoot,
    # T558, test mode: print the decision for the figures in this JSON file and exit; no adb, no lock, no process touched
    # (kind watchdog, netsim or failure; tools/test_android_emu_boot.py drives it).
    [string]$DecideBoot = ''
)
$ErrorActionPreference = 'Stop'
# T65: progress lines go to the output stream, not the host (Write-Host is the information stream in
# PowerShell 5.1, which `| Tee-Object`, `| Select-Object` and `> log` in the calling session never see), so a
# piped or redirected run shows each step as it happens. Functions below that return values never print.
function Write-Host { Write-Output ($args -join ' ') }

# --- T558: the boot's decisions (finding docs/findings/2026-12-21-a-wedged-netsimd-hangs-every-new-emulator.md) ----------
# Pure functions of their figures, so -DecideBoot can test them without an emulator.
$emuImage = '^(qemu-system-[\w.-]+|emulator\d*)(\.exe)?$'
# The watchdog's verdict for one sample of a fresh boot: hung, progressing (a sign of progress seen) or waiting (no sign yet,
# before -BootHangSeconds). $privFirstGB/$privNowGB are $null while no qemu was seen (no growth then).
function Get-BootVerdict([double]$elapsedS, [int]$hangS, [double]$growthGB, [bool]$monitoringLine, [bool]$adbEverDevice, $privFirstGB, $privNowGB) {
    $grew = if ($null -ne $privFirstGB -and $null -ne $privNowGB) { [double]$privNowGB - [double]$privFirstGB } else { 0.0 }
    $signs = @()
    if ($monitoringLine) { $signs += 'the log has "Monitoring duration of emulator setup"' }
    if ($adbEverDevice) { $signs += 'adb listed it as device' }
    if ($grew -ge $growthGB) { $signs += ('private bytes grew {0:n1} GB' -f $grew) }
    if ($signs.Count) { return @{ verdict = 'progressing'; grewGB = [math]::Round($grew, 2); reason = $signs -join '; ' } }
    if ($elapsedS -lt $hangS) { return @{ verdict = 'waiting'; grewGB = [math]::Round($grew, 2); reason = "no sign of progress yet, $([math]::Round($elapsedS)) s of $hangS" } }
    @{ verdict = 'hung'; grewGB = [math]::Round($grew, 2); reason = ("no sign of progress {0} s after the start: no ""Monitoring duration of emulator setup"" in the log, adb never listed it as device, private bytes grew {1:n1} GB (under {2} GB)" -f [math]::Round($elapsedS), $grew, $growthGB) }
}
# The netsimd rule (T558 (1)): reset (stop the leftover netsimd by its PID), refuse (it runs, but so do emulators, which
# reach the host and each other through it) or none (nothing to reset, or the PID is not that daemon: left alone).
# $s: otherLocks [{serial, avd, owner, booting}], adb {serial: state}, emuProcs [{pid, image}], netsimd $null or
# {pid, path, startedAt, iniWrittenAt}, sdkNetsimd (the SDK's netsimd.exe path).
function Get-NetsimDecision($s) {
    $n = $s.netsimd
    if (-not $n -or -not $n.pid) { return @{ action = 'none'; reason = 'no netsimd runs (no pid in %TEMP%\netsim.ini, or it is gone)'; blockers = @() } }
    $since = '?'
    try { $since = ([datetime]$n.startedAt).ToLocalTime().ToString('yyyy-MM-dd HH:mm:ss') } catch { }
    $who = "netsimd pid $($n.pid) (started $since)"
    if (-not $n.path -or "$($n.path)".ToLowerInvariant() -ne "$($s.sdkNetsimd)".ToLowerInvariant()) {
        return @{ action = 'none'; reason = "pid $($n.pid) in netsim.ini runs '$($n.path)', not the SDK's $($s.sdkNetsimd); left alone"; blockers = @() }
    }
    $started = $null; $written = $null
    try { $started = ([datetime]$n.startedAt).ToUniversalTime(); $written = ([datetime]$n.iniWrittenAt).ToUniversalTime() } catch { }
    if (-not $started -or -not $written -or $started -gt $written) {
        return @{ action = 'none'; reason = "pid $($n.pid) started after netsim.ini was written (or a time is missing): not the daemon the ini names; left alone"; blockers = @() }
    }
    $blockers = @()
    foreach ($l in @($s.otherLocks | Where-Object { $_ })) { $blockers += "$($l.serial) ($($l.avd), owner $($l.owner)$(if ($l.booting) { ', booting' }))" }
    $locked = @($s.otherLocks | Where-Object { $_ } | ForEach-Object { "$($_.serial)" })
    if ($s.adb) {
        foreach ($p in $s.adb.PSObject.Properties) {
            if ($p.Name -match '^emulator-\d+$' -and $locked -notcontains $p.Name) { $blockers += "$($p.Name) (adb: $($p.Value))" }
        }
    }
    foreach ($e in @($s.emuProcs | Where-Object { $_ })) { $blockers += "pid $($e.pid) ($($e.image))" }
    if ($blockers.Count) {
        return @{ action = 'refuse'; blockers = $blockers
            reason = "$who not reset: emulators run ($($blockers -join '; ')); drain them, then the next boot resets it" }
    }
    @{ action = 'reset'; blockers = @(); reason = "$who and no emulator runs: stopping it by its PID" }
}
# What a failed fresh boot does next (T558 (3)): $kind hung, timeout or exited; $attempt 1 or 2; $netsim the rule's action
# now. A hung boot whose netsimd reset is refused exits 5 at once with the rule's line (a retry would meet the same daemon);
# a first failure otherwise retries once; a second exits 5 when hung, else throws (exit 1).
function Get-AfterFailure([string]$kind, [int]$attempt, [string]$netsim) {
    if ($kind -eq 'hung' -and $netsim -eq 'refuse') { return @{ next = 'exit'; code = 5 } }
    if ($attempt -lt 2) { return @{ next = 'retry'; code = 0 } }
    if ($kind -eq 'hung') { return @{ next = 'exit'; code = 5 } }
    @{ next = 'fail'; code = 1 }
}
# Which processes a failed boot stops: the lock's qemu and emulator.exe PIDs, each only while it still runs an emulator
# image; when the lock recorded none, the emulator images in the boot's own process tree. $images: {pid: image now ('' gone)}.
function Get-StopPlan($lockPid, $lockEmulatorPid, $images, $tree) {
    $stop = @(); $left = @()
    $img = { param($id) $v = $images."$id"; if ($null -eq $v) { '' } else { "$v" } }
    $recorded = @(@($lockPid, $lockEmulatorPid) | Where-Object { $_ -and [int]$_ -gt 0 })
    if ($recorded.Count) {
        foreach ($id in $recorded) {
            $i = & $img $id
            if ($i -match $emuImage) { $stop += [pscustomobject]@{ pid = [int]$id; image = $i } }
            else { $left += [pscustomobject]@{ pid = [int]$id; why = $(if ($i) { "now runs $i" } else { 'gone' }) } }
        }
    } else {
        foreach ($t in @($tree | Where-Object { $_ })) {
            if ("$($t.image)" -match $emuImage) { $stop += [pscustomobject]@{ pid = [int]$t.pid; image = "$($t.image)" } }
            else { $left += [pscustomobject]@{ pid = [int]$t.pid; why = "$($t.image) is not an emulator image" } }
        }
    }
    # The qemu first: emulator.exe waits on it.
    $stop = @($stop | Sort-Object { if ($_.image -match '^qemu') { 0 } else { 1 } })
    @{ stop = $stop; left = $left; source = $(if ($recorded.Count) { 'lock' } else { 'tree' }) }
}
if ($DecideBoot) {
    $in = Get-Content -Raw -LiteralPath $DecideBoot | ConvertFrom-Json
    $out = switch ($in.kind) {
        'watchdog' {
            Get-BootVerdict ([double]$in.elapsedS) $(if ($null -ne $in.hangS) { [int]$in.hangS } else { $BootHangSeconds }) $(if ($null -ne $in.growthGB) { [double]$in.growthGB } else { $BootHangGrowthGB }) ([bool]$in.monitoringLine) ([bool]$in.adbEverDevice) $in.privFirstGB $in.privNowGB
        }
        'netsim' { Get-NetsimDecision $in }
        'failure' {
            $plan = Get-StopPlan $in.lock.pid $in.lock.emulatorPid $in.images @($in.tree)
            $next = Get-AfterFailure "$($in.failure)" ([int]$in.attempt) "$($in.netsim)"
            @{ stop = @($plan.stop | ForEach-Object { $_.pid }); left = @($plan.left | ForEach-Object { $_.pid }); source = $plan.source; next = $next.next; code = $next.code }
        }
        default { throw "-DecideBoot: kind is watchdog, netsim or failure (got '$($in.kind)')" }
    }
    [pscustomobject]$out | ConvertTo-Json -Compress -Depth 4
    exit 0
}
$repoRoot = Split-Path -Parent $PSScriptRoot
$sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { Join-Path $env:USERPROFILE 'Android\sdk' }
$env:ANDROID_HOME = $sdk
$env:ANDROID_SDK_ROOT = $sdk
if ($AvdHome) { $env:ANDROID_AVD_HOME = [IO.Path]::GetFullPath($AvdHome) }
elseif (-not $env:ANDROID_AVD_HOME) { $env:ANDROID_AVD_HOME = Join-Path $sdk 'avd' }
if ($Delete -and -not $Stop) { throw '-Delete goes with -Stop' }
$TestAdbSerials = @($TestAdbSerials | ForEach-Object { "$_" -split ',' } | ForEach-Object { $_.Trim() } | Where-Object { $_ })
if (($TestLockDir -or $TestAdbSerials.Count -or $TestHoldSeconds -or $TestMax) -and -not $SlotDecisionOnly) {
    throw '-TestLockDir, -TestAdbSerials, -TestHoldSeconds and -TestMax go only with -SlotDecisionOnly (a mode that stops after the slot decision and never boots)'
}
if ($SlotDecisionOnly -and ($Stop -or $Forward -or $NoEmulator -or $SnapshotLoad -or $SnapshotSave -or -not $EmuPort)) {
    throw '-SlotDecisionOnly takes -Avd and -EmuPort, and not -Stop, -Forward, -NoEmulator or a snapshot'
}
if ($WaitForSlot -lt 0) { throw "-WaitForSlot is minutes, 0 or more (got $WaitForSlot)" }
if ($TestHangBoot -and ($NoEmulator -or $Stop -or $Forward -or $SnapshotLoad -or $SlotDecisionOnly)) { throw '-TestHangBoot goes with a boot of an emulator, not with -NoEmulator, -Stop, -Forward, -SnapshotLoad or -SlotDecisionOnly' }
foreach ($n in @($SnapshotSave, $SnapshotLoad | Where-Object { $_ })) { if ($n -notmatch '^[\w.-]+$') { throw "a snapshot name is letters, digits, '.', '_' or '-' (got '$n')" } }
if (($SnapshotSave -or $SnapshotLoad) -and ($NoEmulator -or $Stop -or $Forward)) { throw '-SnapshotSave and -SnapshotLoad go with an emulator, not with -NoEmulator, -Stop or -Forward' }
if ($Fix -notmatch '^\s*(-?\d{1,2}(?:\.\d+)?)\s*,\s*(-?\d{1,3}(?:\.\d+)?)\s*(?:,\s*(-?\d{1,4}(?:\.\d+)?)\s*)?$' -or
    [math]::Abs([double]$Matches[1]) -gt 90 -or [math]::Abs([double]$Matches[2]) -gt 180 -or
    ($Matches[3] -and ([double]$Matches[3] -lt -500 -or [double]$Matches[3] -gt 9000))) {
    throw "-Fix is ""lat,lon[,alt]"" in degrees and metres above the ellipsoid, alt -500 to 9000 (got '$Fix')"
}
# `geo fix` takes the longitude first, then the latitude, then the altitude (T299).
$script:fixLat = $Matches[1]; $script:fixLon = $Matches[2]; $script:fixAlt = $Matches[3]
if ($Api -gt 0) { $SystemImage = "system-images;android-$Api;google_apis;x86_64" }
$adb = Join-Path $sdk 'platform-tools\adb.exe'
$emulator = Join-Path $sdk 'emulator\emulator.exe'
. (Join-Path $PSScriptRoot 'android-ids.ps1')  # T303: the debug build's own id and tile port
$package = $DystopoDebugPackage
$activity = Get-DystopoActivity $package
$devicePort = $DystopoDebugTilePort
if (-not $SlotDecisionOnly) { foreach ($tool in @($adb, $emulator)) { if (-not (Test-Path $tool)) { throw "$tool missing; run tools\android-sdk.ps1" } } }
if ($EmuPort -ne 0 -and ($EmuPort % 2 -ne 0 -or $EmuPort -lt 5554 -or $EmuPort -gt 5682)) { throw "-EmuPort must be even, 5554-5682 (got $EmuPort)" }

# T87: programs that outlive this script (the emulator, a Gradle daemon a build starts) are started through
# ShellExecute (Start-Process without -NoNewWindow or redirection) with cmd writing their output to a log.
# Started any other way they inherit this script's handles, among them the caller's stdout pipe, so a caller
# reading the output (an agent's shell, `| Tee-Object`) waited until the emulator was stopped. Returns the cmd
# process: it lives as long as the program and exits with its code.
function Start-Detached([string]$exe, [string[]]$argv, [string]$log, [string]$dir = $repoRoot) {
    $q = { param($s) if ($s -match '[\s"]') { '"' + ($s -replace '"', '\"') + '"' } else { $s } }
    $line = ((@($exe) + $argv) | ForEach-Object { & $q $_ }) -join ' '
    Start-Process -FilePath $env:ComSpec -ArgumentList "/d /s /c `"$line > `"$log`" 2>&1`"" -WorkingDirectory $dir -WindowStyle Hidden -PassThru
}
function Native {
    # Runs a native tool without PowerShell turning its stderr into terminating errors.
    $ErrorActionPreference = 'Continue'
    $exe = $args[0]
    $rest = @($args | Select-Object -Skip 1)
    & $exe @rest 2>&1 | ForEach-Object { "$_" }
}

# adb against the chosen device only; never a bare `adb` that could pick whichever device is first.
$script:serial = ''
function Adb {
    if (-not $script:serial) { throw 'internal: adb call before a serial was chosen' }
    Native $adb -s $script:serial @args
}

# serial -> state ('device', 'offline', ...) for everything adb knows about.
function Get-AdbDevices {
    $map = @{}
    if ($SlotDecisionOnly) { foreach ($s in $TestAdbSerials) { $map[$s] = 'device' }; return $map } # T375: no adb in the test mode
    foreach ($line in (Native $adb devices)) {
        if ($line -match '^(\S+)\s+(device|offline|unauthorized|recovery|sideload|bootloader)\s*$') { $map[$Matches[1]] = $Matches[2] }
    }
    $map
}

# The AVD an emulator serial runs (from its console), or '' if it does not answer.
function Get-EmuAvdName([string]$s) {
    if ($SlotDecisionOnly) { return 'test-avd' }
    $out = Native $adb -s $s emu avd name
    $name = $out | Where-Object { $_ -and $_.Trim() -ne 'OK' -and $_ -notmatch 'error|KO' } | Select-Object -First 1
    if ($name) { $name.Trim() } else { '' }
}

function Find-AvdSerial {
    foreach ($s in (Get-AdbDevices).Keys) {
        if ($s -match '^emulator-\d+$' -and (Get-EmuAvdName $s) -eq $Avd) { return $s }
    }
    ''
}

function Test-PortFree([int]$p) {
    $listeners = [System.Net.NetworkInformation.IPGlobalProperties]::GetIPGlobalProperties().GetActiveTcpListeners()
    -not ($listeners | Where-Object { $_.Port -eq $p -or $_.Port -eq ($p + 1) })
}

# `adb forward --list` lines: "<serial> tcp:<host> tcp:<device>".
function Get-Forwards {
    foreach ($line in (Native $adb forward --list)) {
        if ($line -match '^(\S+)\s+tcp:(\d+)\s+(\S+)') { [pscustomobject]@{ Serial = $Matches[1]; Port = [int]$Matches[2]; Remote = $Matches[3] } }
    }
}

# T57: the debug server's device port and token, from the app's logcat line `debug server on port N token T`
# (its current process only); waits up to $timeoutS seconds. Returns @(port, token) or $null.
function Get-DebugEndpoint([int]$timeoutS = 60) {
    $deadline = (Get-Date).AddSeconds($timeoutS)
    while ($true) {
        $procId = (Adb shell pidof $package | Select-Object -First 1)
        if ($procId -and "$procId".Trim() -match '^\d+') {
            $lines = Adb logcat -d -v brief "--pid=$($Matches[0])" -s 'Dystopo:I'
            $hit = @($lines | Where-Object { $_ -match 'debug server on port (\d+) token ([0-9a-f]+)' } | Select-Object -Last 1)
            if ($hit -and $hit[0] -match 'debug server on port (\d+) token ([0-9a-f]+)') { return @([int]$Matches[1], $Matches[2]) }
        }
        if ((Get-Date) -gt $deadline) { return $null }
        Start-Sleep -Milliseconds 500
    }
}

# T57: forwards -Port to the debug server; returns the token ('' when the line never appeared: then the tile port 8688 and
# the /health bootstrap, the debugFixedPort mode of builds before T57).
function Connect-DebugServer {
    $taken = @(Get-Forwards | Where-Object { $_.Port -eq $Port -and $_.Serial -ne $script:serial })
    if ($taken) { throw "host port $Port is already forwarded to $($taken[0].Serial); pick another -Port" }
    $ep = Get-DebugEndpoint
    $remote = if ($ep) { $ep[0] } else { $devicePort }
    $fwd = Adb forward "tcp:$Port" "tcp:$remote"
    if ($LASTEXITCODE -ne 0) { throw "adb forward tcp:$Port failed: $fwd" }
    $script:debugRemote = $remote
    if ($ep) { $ep[1] } else { '' }
}

# T190: the machine-wide emulator cap. Every emulator this script boots holds a lock file, <lockDir>\emulator-<console
# port>.json, with the qemu process's PID (the console port's listener), its emulator.exe parent, the serial, AVD, owner,
# host port, checkout and time. lockDir and max come from the emulators block of .claude/hooks/policy.json (defaults
# ~/.dystopo/emulators and 2): one folder for the whole machine, so a lock binds across worktrees. A boot first
# reclaims dead locks (PID gone or reused by another program; a lock still booting whose script is gone), then refuses
# when the live locks plus running emulators without a lock reach max, naming them. .claude/hooks/emulator-stop.js
# stops an ending subagent's emulators by the PID in the lock; -Stop removes the lock. Same liveness rule as
# .claude/hooks/emulator-lock.js (node .claude/hooks/emulator-lock.js --locks lists them).
# T231: a boot also waits for, then refuses without, enough free RAM (Test-EmuRam), and starts a guard beside the emulator
# (tools\android-emu-guard.ps1, its PID in the lock as guardPid) that stops this emulator under a floor of free RAM or
# commit headroom (the larger emulator first) or past a backstop on its private bytes (T492), and ends with it.
# T375 (ADR 0070), the wait: with -WaitForSlot <minutes> a boot at the cap waits instead of refusing. Each try is one pass
# under the mutex, which is released between tries (every 3 s), so other boots and waiters go on. A waiter keeps a
# ticket in the lock folder, wait-<owner>.json (a name neither lock reader matches: emulator-*.json here,
# ^emulator-\d+\.json$ in emulator-lock.js), with its first wait's time (since), its last try (seen) and its script's
# PID. A requester takes a free slot only when fewer tickets older than its own (all of them, when it has none) are
# waiting than slots are free, so the oldest waiter goes first. The ticket is keyed by -Owner, the PID only saying whether
# the waiter lives: a waiter cut off (an agent's ten-minute foreground limit) that asks again within $ticketGraceS keeps
# its place; a ticket whose script is gone and not seen for that long is reclaimed. It lasts from the first wait until the
# lock is written (so through the build between the two checks) or the script ends. The wait is announced once, with the
# holders; at the time limit the refusal is today's, naming the holders and the wait.
$ticketGraceS = 120
$slotPollS = 3
# T231: freeFloorGB and bootCostGB (defaults 4 and 5; the reasoning is in docs/reference/android-emulator.md, The
# emulator cap); privateLimitGB, when the block has it, is the guard's backstop (T492: none by default, so the guard
# scales it to the PC's RAM); -PrivateLimitGB, -FreeFloorGB and -BootCostGB override them for one boot.
function Get-EmuPolicy {
    $max = 2; $dir = '~/.dystopo/emulators'; $limit = 0.0; $floor = 4.0; $cost = 5.0
    $file = Join-Path $repoRoot '.claude\hooks\policy.json'
    if (Test-Path $file) {
        try {
            $e = (Get-Content -Raw $file | ConvertFrom-Json).emulators
            if ($e -and $e.max) { $max = [int]$e.max }
            if ($e -and $e.lockDir) { $dir = [string]$e.lockDir }
            if ($e -and $e.privateLimitGB) { $limit = [double]$e.privateLimitGB }
            if ($e -and $e.freeFloorGB) { $floor = [double]$e.freeFloorGB }
            if ($e -and $e.bootCostGB) { $cost = [double]$e.bootCostGB }
        } catch { Write-Warning "cannot read the emulators block of ${file}: $_ (using max $max, $dir)" }
    }
    if ($PrivateLimitGB -gt 0) { $limit = $PrivateLimitGB }
    if ($FreeFloorGB -gt 0) { $floor = $FreeFloorGB }
    if ($BootCostGB -gt 0) { $cost = $BootCostGB }
    if ($SlotDecisionOnly -and $TestMax -gt 0) { $max = $TestMax } # T410
    if ($SlotDecisionOnly -and $TestLockDir) { $dir = $TestLockDir } # T375: honoured only in the mode that cannot boot
    if ($dir -eq '~' -or $dir -match '^~[\\/]') { $dir = Join-Path $env:USERPROFILE $dir.Substring(1).TrimStart('\', '/') }
    [pscustomobject]@{ Max = $max; Dir = [IO.Path]::GetFullPath($dir); LimitGB = $limit; FloorGB = $floor; CostGB = $cost }
}
function Get-ProcImage([int]$id) {
    if ($id -le 0) { return '' }
    $p = Get-Process -Id $id -ErrorAction SilentlyContinue
    if ($p) { "$($p.ProcessName).exe" } else { '' }
}
function Get-EmuLocks([string]$dir) {
    foreach ($f in @(Get-ChildItem -LiteralPath $dir -Filter 'emulator-*.json' -File -ErrorAction SilentlyContinue)) {
        $l = $null
        try { $l = Get-Content -Raw -LiteralPath $f.FullName | ConvertFrom-Json } catch { }
        $live = $false; $why = 'unreadable'
        if ($l) {
            if ($l.pid -and [int]$l.pid -gt 0) {
                $img = Get-ProcImage ([int]$l.pid)
                $live = $img -match $emuImage
                $why = if ($live) { '' } elseif ($img) { "pid $($l.pid) now runs $img" } else { "pid $($l.pid) gone" }
            } else {
                $img = Get-ProcImage ([int]$l.bootedBy)
                $live = $img -match '^(powershell|pwsh)\.exe$'
                $why = if ($live) { '' } else { "booting, and its script (pid $($l.bootedBy)) is gone" }
            }
        }
        [pscustomobject]@{ File = $f.FullName; Lock = $l; Live = $live; Why = $why }
    }
}
function Format-EmuHolder($l) {
    $since = '?'
    try { $since = ([datetime]$l.startedAt).ToLocalTime().ToString('HH:mm') } catch { }
    "$($l.serial) ($($l.avd), owner $($l.owner), pid $(if ($l.pid) { $l.pid } else { "booting, script $($l.bootedBy)" }), since $since, $($l.checkout))"
}
function Write-EmuLock([string]$file, [hashtable]$fields) {
    $tmp = "$file.$PID.tmp"
    [IO.File]::WriteAllText($tmp, ($fields | ConvertTo-Json -Compress))
    Move-Item -LiteralPath $tmp -Destination $file -Force
}
# Under a machine-wide mutex (two scripts booting at once must not both see a free slot): reclaim dead locks, then take
# a lock for $serial (its file in $script:emuLock) or throw the refusal. -Adopt writes a lock for an emulator already running
# without one (no cap check: it runs already); -CheckOnly refuses or returns without writing (the early check, before the
# build and the AVD). Returns nothing: progress lines are output here (T65). T375: when the cap (or an older waiter) keeps
# the slot and -WaitForSlot's time is not over, it sets $script:slotWait instead of throwing (Wait-EmulatorLock tries again).
$script:ownerName = if ($Owner) { $Owner } else { $Avd -replace '^dystopo\d*-', '' }
$script:ticketFile = ''
$script:slotDeadline = $null
$script:slotAnnounced = $false
$script:slotWaitStarted = $null
function Get-TicketPath([string]$dir) { Join-Path $dir ('wait-' + ($script:ownerName -replace '[^\w.-]', '_') + '.json') }
# The waiters' tickets: live while the script's PID runs PowerShell, or for $ticketGraceS after its last try.
function Get-EmuTickets([string]$dir) {
    foreach ($f in @(Get-ChildItem -LiteralPath $dir -Filter 'wait-*.json' -File -ErrorAction SilentlyContinue)) {
        $t = $null
        try { $t = Get-Content -Raw -LiteralPath $f.FullName | ConvertFrom-Json } catch { }
        $live = $false; $why = 'unreadable'; $since = [datetime]::MaxValue
        if ($t) {
            try { $since = ([datetime]$t.since).ToUniversalTime() } catch { }
            $seenAgo = [double]::MaxValue
            try { $seenAgo = ((Get-Date).ToUniversalTime() - ([datetime]$t.seen).ToUniversalTime()).TotalSeconds } catch { }
            $running = (Get-ProcImage ([int]$t.pid)) -match '^(powershell|pwsh)\.exe$'
            $live = $running -or $seenAgo -lt $ticketGraceS
            $why = if ($live) { '' } else { "its script (pid $($t.pid)) is gone and it was last seen $([math]::Round($seenAgo)) s ago" }
        }
        [pscustomobject]@{ File = $f.FullName; Ticket = $t; Live = $live; Why = $why; Since = $since; Owner = "$($t.owner)" }
    }
}
function Remove-MyTicket {
    if ($script:ticketFile) { Remove-Item -LiteralPath $script:ticketFile -Force -ErrorAction SilentlyContinue; $script:ticketFile = '' }
}
function Get-EmulatorLock([string]$serial, [string]$avd, [switch]$Adopt, [switch]$CheckOnly) {
    $pol = Get-EmuPolicy
    New-Item -ItemType Directory -Force $pol.Dir | Out-Null
    # T375: a scratch folder of the test mode gets a mutex of its own, so a test never makes a real boot wait.
    $mutexName = 'Local\dystopo-emulator-locks'
    if ($SlotDecisionOnly) {
        $h = [BitConverter]::ToString([Security.Cryptography.SHA1]::Create().ComputeHash([Text.Encoding]::UTF8.GetBytes($pol.Dir.ToLowerInvariant())))
        $mutexName += '-test-' + ($h -replace '-', '').Substring(0, 16)
    }
    $mutex = [System.Threading.Mutex]::new($false, $mutexName)
    $held = $false
    $script:slotWait = $false
    try {
        try { $held = $mutex.WaitOne([TimeSpan]::FromMinutes(2)) } catch [System.Threading.AbandonedMutexException] { $held = $true }
        if (-not $held) { throw 'another android-emu.ps1 has held the emulator lock folder for 2 minutes' }
        $live = @()
        foreach ($x in @(Get-EmuLocks $pol.Dir)) {
            if ($x.Live) { $live += $x; continue }
            Remove-Item -LiteralPath $x.File -Force -ErrorAction SilentlyContinue
            $name = if ($x.Lock) { "$($x.Lock.serial) ($($x.Lock.avd), owner $($x.Lock.owner))" } else { (Split-Path -Leaf $x.File) }
            Write-Host "reclaimed the lock of ${name}: $($x.Why)"
        }
        $file = Join-Path $pol.Dir "$serial.json"
        $mine = @($live | Where-Object { $_.Lock.serial -eq $serial })
        if ($mine) {
            if ($mine[0].Lock.avd -ne $avd) { throw "$serial is locked for AVD $($mine[0].Lock.avd): $(Format-EmuHolder $mine[0].Lock)" }
            if (-not $CheckOnly) { $script:emuLock = $file; Remove-MyTicket }
            return
        }
        if (-not $Adopt) {
            # Emulators adb lists that hold no lock (booted before T190, or around the script) count as holders too.
            $locked = @($live | ForEach-Object { $_.Lock.serial })
            $unlocked = @((Get-AdbDevices).Keys | Where-Object { $_ -match '^emulator-\d+$' -and $locked -notcontains $_ } | Sort-Object)
            $holders = @($live | ForEach-Object { Format-EmuHolder $_.Lock }) + @($unlocked | ForEach-Object { "$_ ($(Get-EmuAvdName $_), no lock)" })
            # T375: the waiters ahead of this one (dead tickets reclaimed first).
            $myTicketPath = Get-TicketPath $pol.Dir
            $tickets = @()
            foreach ($t in @(Get-EmuTickets $pol.Dir)) {
                if ($t.Live -or $t.File -eq $myTicketPath) { $tickets += $t; continue }
                Remove-Item -LiteralPath $t.File -Force -ErrorAction SilentlyContinue
                Write-Host "reclaimed the waiting ticket of owner $(if ($t.Owner) { $t.Owner } else { Split-Path -Leaf $t.File }): $($t.Why)"
            }
            $myT = @($tickets | Where-Object { $_.File -eq $myTicketPath }) | Select-Object -First 1
            $ahead = @($tickets | Where-Object { $_.File -ne $myTicketPath -and (-not $myT -or $_.Since -lt $myT.Since -or ($_.Since -eq $myT.Since -and $_.Owner -lt $script:ownerName)) } | Sort-Object Since)
            $free = $pol.Max - $holders.Count
            if ($free -le $ahead.Count) {
                $aheadText = if ($ahead.Count) { "; $($ahead.Count) waiting before this one (owner $(@($ahead | ForEach-Object { $_.Owner }) -join ', '))" } else { '' }
                $now = Get-Date
                if ($WaitForSlot -gt 0 -and -not $script:slotDeadline) { $script:slotDeadline = $now.AddMinutes($WaitForSlot); $script:slotWaitStarted = $now }
                if ($script:slotDeadline -and $now -lt $script:slotDeadline) {
                    $since = if ($myT -and $myT.Ticket.since) { [string]$myT.Ticket.since } else { $now.ToUniversalTime().ToString('o') }
                    Write-EmuLock $myTicketPath @{ owner = $script:ownerName; pid = $PID; avd = $avd; serial = $serial; checkout = $repoRoot; since = $since
                        seen = $now.ToUniversalTime().ToString('o') }
                    $script:ticketFile = $myTicketPath
                    if (-not $script:slotAnnounced) {
                        $script:slotAnnounced = $true
                        Write-Host ("waiting up to $WaitForSlot min for an emulator slot (-WaitForSlot; ticket $myTicketPath$(if ($myT) { ', kept from ' + $since })): " +
                            "$($holders.Count) of $($pol.Max) running: $($holders -join '; ')$aheadText")
                    }
                    $script:slotWait = $true
                    return
                }
                Remove-MyTicket
                $waited = if ($script:slotWaitStarted) { " Waited $([math]::Round(($now - $script:slotWaitStarted).TotalMinutes, 1)) min (-WaitForSlot $WaitForSlot)." } else { '' }
                $capText = if ($holders.Count -ge $pol.Max) { "emulator cap reached: $($holders.Count) of $($pol.Max) running" } else { "emulator cap reached for this request: $($holders.Count) of $($pol.Max) running and $free free, held for older waiters" }
                throw ("$capText (emulators.max in .claude/hooks/policy.json; locks in $($pol.Dir)): " +
                    ($holders -join '; ') + "$aheadText. Not booting $avd on $serial.$waited Wait in the foreground until one is stopped (adb devices), or stop your own by serial (-Stop).")
            }
            # T231: admission by RAM, read again under the mutex (Wait-EmuRam waited outside it; the early check waits after).
            if (-not $CheckOnly -and -not $SlotDecisionOnly) {
                $short = Test-EmuRam $pol $serial $avd
                if ($short) { throw $short }
            }
        }
        if ($CheckOnly) { return }
        $script:emuLockOwner = if ($Owner) { $Owner } else { $avd -replace '^dystopo\d*-', '' }
        Write-EmuLock $file @{ serial = $serial; consolePort = [int]($serial -replace 'emulator-', ''); avd = $avd; owner = $script:emuLockOwner
            pid = $null; emulatorPid = $null; hostPort = $Port; checkout = $repoRoot; bootedBy = $PID; startedAt = (Get-Date).ToUniversalTime().ToString('o'); state = 'booting' }
        $count = if ($Adopt) { "adopted; $($live.Count + 1) locked" } else { "$($holders.Count + 1) of $($pol.Max) running" }
        $waitedNote = if ($script:slotWaitStarted) { "; waited $([math]::Round(((Get-Date) - $script:slotWaitStarted).TotalSeconds)) s for the slot" } else { '' }
        Write-Host "lock $file (owner $script:emuLockOwner; $count$waitedNote)"
        $script:emuLock = $file
        Remove-MyTicket # T375: the ticket ends when the lock is written
        # T558 (1): under the same mutex and after the own lock is written, so no other boot can start between the check
        # and the stop: a leftover netsimd is stopped only when nothing else is an emulator.
        if (-not $Adopt -and -not $SlotDecisionOnly) {
            try { Invoke-NetsimRule $serial } catch { Write-Warning "netsimd rule not applied: $_" }
        }
    } finally {
        if ($held) { $mutex.ReleaseMutex() }
        $mutex.Dispose()
    }
}
# T375: Get-EmulatorLock until it takes (or, with -CheckOnly, finds) a slot or throws the refusal; the mutex is free
# between the tries.
function Wait-EmulatorLock([string]$serial, [string]$avd, [switch]$CheckOnly) {
    while ($true) {
        Get-EmulatorLock $serial $avd -CheckOnly:$CheckOnly
        if (-not $script:slotWait) { return }
        Start-Sleep -Seconds $slotPollS
    }
}
# A script that stops on an error (a failed build, a refusal) takes its waiting ticket with it; one killed outright leaves
# it to be kept by its owner's next try or reclaimed after $ticketGraceS.
trap { if ($script:ticketFile) { Remove-Item -LiteralPath $script:ticketFile -Force -ErrorAction SilentlyContinue }; break }
# The qemu process listening on the console port, and its emulator.exe parent; written into the lock once seen
# ($script:emuLockPid set then).
function Update-EmulatorLockPid([string]$file, [int]$consolePort) {
    # No -State Listen: on this machine the State column of Get-NetTCPConnection reads empty, so that filter matches
    # nothing. Every socket on the console port (an ephemeral port is never in 5554-5682) belongs to the emulator.
    $qemu = @(Get-NetTCPConnection -LocalPort $consolePort -ErrorAction SilentlyContinue | ForEach-Object { [int]$_.OwningProcess } |
        Where-Object { (Get-ProcImage $_) -match $emuImage } | Select-Object -First 1)
    if (-not $qemu) { return }
    $qemu = $qemu[0]
    $parent = (Get-CimInstance Win32_Process -Filter "ProcessId = $qemu" -ErrorAction SilentlyContinue).ParentProcessId
    $emuPid = if ($parent -and (Get-ProcImage ([int]$parent)) -match '^emulator\d*\.exe$') { [int]$parent } else { $null }
    $l = Get-Content -Raw -LiteralPath $file | ConvertFrom-Json
    $h = @{}; foreach ($p in $l.PSObject.Properties) { $h[$p.Name] = $p.Value }
    $h.pid = $qemu; $h.emulatorPid = $emuPid; $h.state = 'running'
    Write-EmuLock $file $h
    Write-Host "lock: qemu pid $qemu$(if ($emuPid) { ", emulator.exe pid $emuPid" })"
    $script:emuLockPid = $qemu
}
# T558 (1): the netsimd rule's figures, read now. One netsimd serves every emulator of the account; it writes its PID to
# %TEMP%\netsim.ini, which the emulators read to find it. Emulators are found by image only to count them, never to stop them.
$script:sdkNetsimd = Join-Path $sdk 'emulator\netsimd.exe'
function Get-NetsimIni {
    $ini = Join-Path $env:TEMP 'netsim.ini'
    $f = Get-Item -LiteralPath $ini -ErrorAction SilentlyContinue
    if (-not $f) { return $null }
    $id = 0
    foreach ($line in @(Get-Content -LiteralPath $ini -ErrorAction SilentlyContinue)) { if ($line -match '^\s*pid\s*[=:]\s*(\d+)') { $id = [int]$Matches[1] } }
    @{ pid = $id; writtenAt = $f.LastWriteTimeUtc; file = $ini }
}
function Get-NetsimState([string]$ownSerial) {
    $ini = Get-NetsimIni
    $n = $null
    if ($ini -and $ini.pid) {
        $p = Get-Process -Id $ini.pid -ErrorAction SilentlyContinue
        if ($p) {
            $path = ''; $start = $null
            try { $path = $p.Path } catch { }
            try { $start = $p.StartTime.ToUniversalTime().ToString('o') } catch { }
            $n = [pscustomobject]@{ pid = $ini.pid; path = $path; startedAt = $start; iniWrittenAt = $ini.writtenAt.ToString('o') }
        }
    }
    $others = @(Get-EmuLocks (Get-EmuPolicy).Dir | Where-Object { $_.Live -and $_.Lock.serial -ne $ownSerial } |
        ForEach-Object { [pscustomobject]@{ serial = "$($_.Lock.serial)"; avd = "$($_.Lock.avd)"; owner = "$($_.Lock.owner)"; booting = (-not $_.Lock.pid) } })
    $adbMap = [ordered]@{}
    foreach ($kv in (Get-AdbDevices).GetEnumerator()) { if ($kv.Key -match '^emulator-\d+$') { $adbMap[$kv.Key] = $kv.Value } }
    $procs = @(Get-Process -ErrorAction SilentlyContinue | Where-Object { "$($_.ProcessName).exe" -match $emuImage } |
        ForEach-Object { [pscustomobject]@{ pid = $_.Id; image = "$($_.ProcessName).exe" } })
    [pscustomobject]@{ otherLocks = $others; adb = [pscustomobject]$adbMap; emuProcs = $procs; netsimd = $n; sdkNetsimd = $script:sdkNetsimd }
}
# Called inside the lock mutex before a boot: stops a leftover netsimd by the PID in netsim.ini when the rule allows it, after
# checking that PID runs the SDK's netsimd.exe and started before the ini was written. Prints a line only when a netsimd runs.
function Invoke-NetsimRule([string]$ownSerial) {
    $st = Get-NetsimState $ownSerial
    $d = Get-NetsimDecision $st
    $script:netsimDecision = $d
    if (-not $st.netsimd) { return }
    if ($d.action -ne 'reset') { Write-Host "netsimd: $($d.reason)"; return }
    $id = [int]$st.netsimd.pid
    $p = Get-Process -Id $id -ErrorAction SilentlyContinue
    if (-not $p -or "$($p.Path)".ToLowerInvariant() -ne $script:sdkNetsimd.ToLowerInvariant()) { Write-Host "netsimd: pid $id changed before the stop; left alone"; return }
    Stop-Process -Id $id -Force -ErrorAction SilentlyContinue
    $deadline = (Get-Date).AddSeconds(10)
    while ((Get-Process -Id $id -ErrorAction SilentlyContinue) -and (Get-Date) -lt $deadline) { Start-Sleep -Milliseconds 250 }
    $gone = -not (Get-Process -Id $id -ErrorAction SilentlyContinue)
    Write-Host "netsimd reset: $($d.reason); $(if ($gone) { 'it is gone, and this boot starts a fresh one' } else { "pid $id still runs after 10 s" })"
}
# T558 (4): the emulator's log is opened by cmd's redirect (Start-Detached), and every process of the emulator inherits that
# handle. On `adb emu kill` the qemu starts `emulator -kill <qemu pid> -sleep 20` through cmd, which holds the log for its 20 s
# after the qemu is gone: a boot of the same AVD started then fails in cmd's redirect ("being used by another process") and
# exits code 1 in under 2 s (measured 2026-12-21). This waits for the log to open, naming the holders it can see.
function Test-LogFree([string]$path) {
    if (-not (Test-Path -LiteralPath $path)) { return $true }
    try { $fs = [IO.File]::Open($path, 'Open', 'Write', 'Read'); $fs.Close(); $true } catch { $false }
}
function Wait-LogFree([string]$path, [int]$seconds = 40) {
    $t = Get-Date
    if (Test-LogFree $path) { return }
    while (-not (Test-LogFree $path) -and ((Get-Date) - $t).TotalSeconds -lt $seconds) { Start-Sleep -Milliseconds 500 }
    $waited = [math]::Round(((Get-Date) - $t).TotalSeconds, 1)
    if (-not (Test-LogFree $path)) { throw "the emulator log $path is still open in another process after $waited s (an emulator of $Avd still shutting down, or its kill helper); not booting into it" }
    Write-Host "log $path free after $waited s (the last emulator's kill helper held it)"
}
# The processes under $rootId (children by parent PID, created after their parent and after $since), for a boot's own tree.
function Get-ProcTree([int]$rootId, [datetime]$since) {
    $all = @(Get-CimInstance Win32_Process -ErrorAction SilentlyContinue)
    $found = @(); $queue = @($rootId)
    while ($queue.Count) {
        $p = $queue[0]; $queue = @($queue | Select-Object -Skip 1)
        $parent = $all | Where-Object { $_.ProcessId -eq $p } | Select-Object -First 1
        foreach ($c in @($all | Where-Object { $_.ParentProcessId -eq $p -and $_.ProcessId -ne $p })) {
            if (($parent -and $c.CreationDate -lt $parent.CreationDate) -or $c.CreationDate -lt $since) { continue } # a reused parent PID
            $found += [pscustomobject]@{ pid = [int]$c.ProcessId; image = "$($c.Name)" }
            $queue += [int]$c.ProcessId
        }
    }
    $found
}
function Remove-EmulatorLock([string]$serial, [string]$avd) {
    $pol = Get-EmuPolicy
    foreach ($x in @(Get-EmuLocks $pol.Dir)) {
        if ($x.Lock -and $x.Lock.avd -eq $avd -and (-not $serial -or $x.Lock.serial -eq $serial) -and -not ($x.Live -and $x.Lock.pid)) {
            Remove-Item -LiteralPath $x.File -Force -ErrorAction SilentlyContinue
            Write-Host "lock of $($x.Lock.serial) ($avd) removed"
        }
    }
}

# T231: admission by RAM. Free means available physical memory (GlobalMemoryStatusEx, Task Manager's Available). A boot
# needs the boot cost plus the floor free, plus what the emulators still booting will take (each live lock's boot cost less
# the private bytes its qemu holds so far), so two boots in a row do not both count the same free GB. Returns the refusal
# text, or nothing when there is room.
Add-Type -AssemblyName Microsoft.VisualBasic
function Get-FreeBytes { [double](New-Object Microsoft.VisualBasic.Devices.ComputerInfo).AvailablePhysicalMemory }
function Format-Gb([double]$bytes) { '{0:n1} GB' -f ($bytes / 1GB) }
function Test-EmuRam($pol, [string]$serial, [string]$avd) {
    $free = Get-FreeBytes
    $reserved = 0.0; $running = @()
    foreach ($x in @(Get-EmuLocks $pol.Dir | Where-Object { $_.Live -and $_.Lock.serial -ne $serial })) {
        $priv = 0.0
        if ($x.Lock.pid) { $p = Get-Process -Id ([int]$x.Lock.pid) -ErrorAction SilentlyContinue; if ($p) { $priv = [double]$p.PrivateMemorySize64 } }
        $reserved += [Math]::Max(0.0, $pol.CostGB * 1GB - $priv)
        $running += "$($x.Lock.serial) ($($x.Lock.avd), owner $($x.Lock.owner), $(if ($x.Lock.pid) { "private $(Format-Gb $priv)" } else { 'booting' }))"
    }
    $need = ($pol.CostGB + $pol.FloorGB) * 1GB + $reserved
    if ($free -ge $need) { return }
    "not enough free RAM to boot $avd on ${serial}: $(Format-Gb $free) free, $(Format-Gb $need) needed (boot cost $($pol.CostGB) GB + floor $($pol.FloorGB) GB" +
        $(if ($reserved -gt 0) { " + $(Format-Gb $reserved) still to come for emulators booting" } else { '' }) +
        "; emulators.bootCostGB and freeFloorGB in .claude/hooks/policy.json, -BootCostGB and -FreeFloorGB for one boot). Emulators locked: " +
        $(if ($running) { $running -join '; ' } else { 'none' }) + '. Close programs or wait in the foreground until RAM is free, then boot again.'
}
# Waits up to -RamWaitMinutes for room (a line a minute), then throws the refusal with the wait.
function Wait-EmuRam([string]$serial, [string]$avd) {
    $pol = Get-EmuPolicy
    $deadline = (Get-Date).AddMinutes([Math]::Max(0, $RamWaitMinutes))
    $nextSay = Get-Date
    while ($true) {
        $short = Test-EmuRam $pol $serial $avd
        if (-not $short) { return }
        if ((Get-Date) -ge $deadline) { throw "$short (waited $RamWaitMinutes min; -RamWaitMinutes)" }
        if ((Get-Date) -ge $nextSay) { Write-Host "waiting for RAM (up to $RamWaitMinutes min): $short"; $nextSay = (Get-Date).AddMinutes(1) }
        Start-Sleep -Seconds 10
    }
}

# T231: the guard beside the emulator (tools\android-emu-guard.ps1, hidden and detached like the emulator, T87), its PID
# written into the lock as guardPid. Started once per lock: a lock whose guard still runs keeps it.
function Test-GuardPid($id) {
    $id -and (Get-ProcImage ([int]$id)) -match '^(powershell|pwsh)\.exe$'
}
function Start-EmulatorGuard([string]$file, [string]$serial, [string]$avd) {
    $l = Get-Content -Raw -LiteralPath $file | ConvertFrom-Json
    if (Test-GuardPid $l.guardPid) { Write-Host "guard: pid $($l.guardPid) already watches $serial"; return }
    $pol = Get-EmuPolicy
    $guardLog = Join-Path $repoRoot "out\emulator-guard-$avd.log"
    New-Item -ItemType Directory -Force (Split-Path $guardLog) | Out-Null
    $ps = Join-Path $PSHOME 'powershell.exe'
    $q = { param($s) '"' + $s + '"' }
    $argLine = "-NoProfile -NonInteractive -ExecutionPolicy Bypass -File $(& $q (Join-Path $PSScriptRoot 'android-emu-guard.ps1')) " +
        "-LockFile $(& $q $file) -Serial $serial -Avd $avd -LimitGB $($pol.LimitGB) -FloorGB $($pol.FloorGB) " +
        "-Log $(& $q $guardLog) -Adb $(& $q $adb)"
    $g = Start-Process -FilePath $ps -ArgumentList $argLine -WindowStyle Hidden -PassThru
    $l = Get-Content -Raw -LiteralPath $file | ConvertFrom-Json
    $h = @{}; foreach ($p in $l.PSObject.Properties) { $h[$p.Name] = $p.Value }
    $h.guardPid = $g.Id
    Write-EmuLock $file $h
    $script:guardLog = $guardLog; $script:guardPid = $g.Id
    Write-Host "guard: pid $($g.Id) stops $serial under $($pol.FloorGB) GB of free RAM or commit headroom (the larger emulator first) or past its backstop of $(if ($pol.LimitGB -gt 0) { "$($pol.LimitGB) GB" } else { 'half the RAM less the floor' }) private (log: $guardLog)"
}
# -Stop: the guard notices its emulator gone within a few seconds; one still running after 30 s is stopped by its PID,
# after checking that PID still runs the guard script.
function Stop-EmulatorGuard($id) {
    if (-not (Test-GuardPid $id)) { return }
    $deadline = (Get-Date).AddSeconds(30)
    while ((Test-GuardPid $id) -and (Get-Date) -lt $deadline) { Start-Sleep -Milliseconds 500 }
    if (-not (Test-GuardPid $id)) { Write-Host "guard pid $id ended"; return }
    $cmd = (Get-CimInstance Win32_Process -Filter "ProcessId = $([int]$id)" -ErrorAction SilentlyContinue).CommandLine
    if ($cmd -match 'android-emu-guard\.ps1') { Stop-Process -Id ([int]$id) -Force; Write-Host "guard pid $id stopped" }
    else { Write-Warning "guard pid $id now runs something else; left alone" }
}

# T273: the guest's storage after a boot or a load. sys.boot_completed can come before the package manager answers and
# before /sdcard (FUSE) takes writes: wave 32's features part failed once at install-map on "Permission denied" right
# after a reboot. Polls both every second, up to -StorageWaitSeconds. Returns nothing (progress is output, T65).
function Wait-GuestStorage {
    $t = Get-Date
    $probe = '/sdcard/Android/data/.dystopo-storage-probe'
    $tries = 0
    while ($true) {
        $tries++
        $pm = (Adb shell pm path android) -join ' '
        $w = (Adb shell "touch $probe && rm $probe && echo writable") -join ' '
        if ($pm -match 'package:' -and $w -match 'writable') { break }
        if (((Get-Date) - $t).TotalSeconds -gt $StorageWaitSeconds) {
            throw "the guest's storage was not ready $StorageWaitSeconds s after sys.boot_completed (pm path android: '$($pm.Trim())'; a write to /sdcard/Android/data: '$($w.Trim())')"
        }
        Start-Sleep -Seconds 1
    }
    Write-Host ("guest storage ready {0:n1} s after sys.boot_completed ({1} poll(s): the package manager and a writable /sdcard)" -f ((Get-Date) - $t).TotalSeconds, $tries)
}
# T273: a console snapshot command and its reply; returns @{ Ok; Reply; Seconds }, Ok only on an OK without a KO line.
function Invoke-EmuSnapshot([string]$verb, [string]$name) {
    $t = Get-Date
    $reply = @(Adb emu avd snapshot $verb $name | ForEach-Object { $_.Trim() } | Where-Object { $_ })
    $ko = @($reply | Where-Object { $_ -match '^KO' })
    @{ Ok = (-not $ko.Count -and ($reply -contains 'OK')); Reply = ($reply -join ' | '); Seconds = ((Get-Date) - $t).TotalSeconds }
}
# T273: an adb call with a deadline (a job; $null when it did not end in time). After a load the guest answered adb and
# sys.boot_completed but then did not start the app for 2 to 6 minutes in 2 of 22 loads measured (snapshots saved on a
# busy or a stuck guest), so the first app start after a load is bounded.
function Invoke-AdbWithin([int]$seconds, [string[]]$argv) {
    $j = Start-Job -ScriptBlock { param($adb, $s, $a) & $adb -s $s @a 2>&1 | ForEach-Object { "$_" } } -ArgumentList $adb, $script:serial, $argv
    $done = Wait-Job $j -Timeout $seconds
    $out = if ($done) { @(Receive-Job $j -ErrorAction SilentlyContinue) } else { $null }
    if (-not $done) { Stop-Job $j }
    Remove-Job $j -Force
    $out
}
# T273: saves the emulator as $SnapshotSave with the app stopped (its token and debug port would belong to the restored
# process). A KO throws.
function Save-EmuSnapshot {
    Adb shell am force-stop $package | Out-Null
    $r = Invoke-EmuSnapshot 'save' $SnapshotSave
    if (-not $r.Ok) { throw "snapshot save '$SnapshotSave' failed: $($r.Reply)" }
    Write-Host ("snapshot '$SnapshotSave' saved in {0:n1} s (the app stopped; -SnapshotLoad $SnapshotSave relaunches it)" -f $r.Seconds)
}

# 0. -Stop: kill this AVD's emulator and drop its forward.
if ($Stop) {
    if ($NoEmulator) { throw '-Stop applies to emulators only' }
    $s = ''
    if ($EmuPort) {
        $candidate = "emulator-$EmuPort"
        if ((Get-AdbDevices).ContainsKey($candidate)) {
            $name = Get-EmuAvdName $candidate
            if ($name -ne $Avd) { throw "$candidate runs AVD '$name', not '$Avd'; refusing to stop it" }
            $s = $candidate
        }
    } else { $s = Find-AvdSerial }
    # T231: the guards of this AVD's locks, read before the locks go.
    $guards = @(Get-EmuLocks (Get-EmuPolicy).Dir | Where-Object { $_.Lock -and $_.Lock.avd -eq $Avd -and (-not $s -or $_.Lock.serial -eq $s) -and $_.Lock.guardPid } |
        ForEach-Object { $_.Lock.guardPid })
    if (-not $s) {
        $elsewhere = Find-AvdSerial
        if ($elsewhere -and $Delete) { throw "AVD $Avd runs as $elsewhere, not on -EmuPort $EmuPort; stop that one before deleting" }
        Write-Host "AVD $Avd is not running"
    } else {
        $script:serial = $s
        # T558 (4): the lock's qemu and emulator.exe PIDs, read before the kill, each only while it runs an emulator image.
        $mine = @(Get-EmuLocks (Get-EmuPolicy).Dir | Where-Object { $_.Lock -and $_.Lock.avd -eq $Avd -and $_.Lock.serial -eq $s }) | Select-Object -First 1
        $pids = @(if ($mine) { @($mine.Lock.pid, $mine.Lock.emulatorPid) | Where-Object { $_ -and (Get-ProcImage ([int]$_)) -match $emuImage } | ForEach-Object { [int]$_ } })
        $qemuStart = $null
        if ($mine -and $mine.Lock.pid) { try { $qemuStart = (Get-Process -Id ([int]$mine.Lock.pid) -ErrorAction Stop).StartTime } catch { } }
        $stopLog = if ($mine -and $mine.Lock.checkout) { Join-Path $mine.Lock.checkout "out\emulator-$Avd.log" } else { Join-Path $repoRoot "out\emulator-$Avd.log" }
        foreach ($f in @(Get-Forwards | Where-Object { $_.Serial -eq $s })) { Adb forward --remove "tcp:$($f.Port)" | Out-Null }
        Write-Host "stopping $s ($Avd)"
        $t0 = Get-Date
        Adb emu kill | Out-Null
        $deadline = (Get-Date).AddSeconds(60)
        while ((Get-AdbDevices).ContainsKey($s) -and (Get-Date) -lt $deadline) { Start-Sleep -Seconds 2 }
        if ((Get-AdbDevices).ContainsKey($s)) { Write-Warning "$s still listed by adb after 60 s" } else { Write-Host "$s stopped" }
        # Then the processes, not only adb: the qemu and emulator.exe, and the qemu's kill helper (`emulator -kill <qemu pid>
        # -sleep 20` under a cmd, children of the qemu by parent PID), which holds the emulator's log for 20 s.
        $helpers = @()
        if ($pids.Count) {
            $deadline = (Get-Date).AddSeconds(60)
            while (@($pids | Where-Object { (Get-ProcImage $_) -match $emuImage }).Count -and (Get-Date) -lt $deadline) {
                if ($qemuStart) { $helpers = @($helpers + @(Get-ProcTree $pids[0] $qemuStart) | Sort-Object pid -Unique) }
                Start-Sleep -Milliseconds 500
            }
            $still = @($pids | Where-Object { (Get-ProcImage $_) -match $emuImage })
            if ($still.Count) { Write-Warning "pid(s) $($still -join ', ') of $s still run 60 s after the kill" }
            else { Write-Host ("pids $($pids -join ', ') of $s gone {0:n1} s after the kill" -f ((Get-Date) - $t0).TotalSeconds) }
        }
        if ($qemuStart) { $helpers = @($helpers + @(Get-ProcTree $pids[0] $qemuStart) | Sort-Object pid -Unique) }
        $live = @($helpers | Where-Object { Get-Process -Id $_.pid -ErrorAction SilentlyContinue })
        if ($live.Count) {
            $deadline = (Get-Date).AddSeconds(40)
            while (@($live | Where-Object { Get-Process -Id $_.pid -ErrorAction SilentlyContinue }).Count -and (Get-Date) -lt $deadline) { Start-Sleep -Milliseconds 500 }
            $left = @($live | Where-Object { Get-Process -Id $_.pid -ErrorAction SilentlyContinue })
            $desc = ($live | ForEach-Object { "$($_.pid) $($_.image)" }) -join ', '
            if ($left.Count) { Write-Warning "the qemu's kill helper ($desc) still runs 40 s on" }
            else { Write-Host ("the qemu's kill helper ($desc) ended {0:n1} s after the kill" -f ((Get-Date) - $t0).TotalSeconds) }
        }
        Write-Host "log $stopLog $(if (Test-LogFree $stopLog) { 'free' } else { 'still open in another process' })"
    }
    Remove-EmulatorLock $s $Avd # T190: the lock goes with the emulator (a lock whose emulator still runs is kept)
    if (-not $s -or -not (Get-AdbDevices).ContainsKey($s)) { foreach ($g in $guards) { Stop-EmulatorGuard $g } }
    if ($Delete) {
        $ini = Join-Path $env:ANDROID_AVD_HOME "$Avd.ini"
        $dir = Join-Path $env:ANDROID_AVD_HOME "$Avd.avd"
        if (-not (Test-Path $ini) -and -not (Test-Path $dir)) { Write-Host "no AVD $Avd under $env:ANDROID_AVD_HOME"; exit 0 }
        $bytes = if (Test-Path $dir) { (Get-ChildItem -Recurse -Force -File $dir | Measure-Object Length -Sum).Sum } else { 0 }
        # The emulator process can hold its disk images for a few seconds after adb drops it.
        $deadline = (Get-Date).AddSeconds(60)
        while ($true) {
            try {
                if (Test-Path $dir) { Remove-Item -LiteralPath $dir -Recurse -Force -ErrorAction Stop }
                if (Test-Path $ini) { Remove-Item -LiteralPath $ini -Force -ErrorAction Stop }
                break
            } catch {
                if ((Get-Date) -gt $deadline) { throw "could not delete AVD ${Avd}: $_" }
                Start-Sleep -Seconds 3
            }
        }
        Write-Host ("deleted AVD $Avd ({0:n1} GB) from $env:ANDROID_AVD_HOME" -f ($bytes / 1GB))
    }
    exit 0
}

# T57: -Forward: the app restarted (new debug port and token); read them from logcat and re-forward -Port.
if ($Forward) {
    if ($NoEmulator) {
        $script:serial = if ($Serial) { $Serial } else { @((Get-AdbDevices).GetEnumerator() | Where-Object { $_.Value -eq 'device' -and $_.Key -notmatch '^emulator-' } | ForEach-Object { $_.Key })[0] }
    } elseif ($EmuPort) {
        $candidate = "emulator-$EmuPort"
        if ((Get-EmuAvdName $candidate) -ne $Avd) { throw "$candidate does not run AVD $Avd" }
        $script:serial = $candidate
    } else { $script:serial = Find-AvdSerial }
    if (-not $script:serial) { throw "no running device for -Forward" }
    $token = Connect-DebugServer
    Write-Host "ANDROID_SERIAL=$script:serial"
    Write-Host "Dystopo debug server: http://localhost:$Port -> device port $($script:debugRemote) (token $token)"
    exit 0
}

# T190: refuse past the cap before building or creating anything (taken for real just before the boot, below).
# T231: and wait for RAM, or refuse with the figures (read again just before the boot).
# T375: with -WaitForSlot both checks wait for a slot (one deadline for the two).
if ($SlotDecisionOnly) {
    # T375, the test mode: the two checks against the scratch folder (no RAM admission, no adb), then stop. Nothing below
    # this block runs in it: no build, no AVD, no boot.
    $s = "emulator-$EmuPort"
    Wait-EmulatorLock $s $Avd -CheckOnly
    Wait-EmulatorLock $s $Avd
    Write-Host "slot decision: $s taken for $Avd (lock $script:emuLock); -SlotDecisionOnly stops here: nothing built, created or booted"
    if ($TestHoldSeconds -gt 0) { Start-Sleep -Seconds $TestHoldSeconds }
    exit 0
}
if (-not $NoEmulator -and -not (Find-AvdSerial)) {
    $early = "emulator-$(if ($EmuPort) { $EmuPort } else { 'any' })"
    Wait-EmulatorLock $early $Avd -CheckOnly
    Wait-EmuRam $early $Avd
}

# 1. Build (optional) and the AVD.
if ($Build) {
    # A fresh worktree has no local.properties (it is gitignored); without it Gradle skips the Android module.
    $props = Join-Path $repoRoot 'local.properties'
    if (-not (Test-Path $props)) {
        $line = 'sdk.dir=' + ($sdk -replace '\\', '/' -replace ':', '\:')
        [IO.File]::WriteAllText($props, "$line`n")
        Write-Host "wrote $props ($line)"
    }
    Push-Location $repoRoot
    $buildStarted = Get-Date
    Write-Host 'building the debug APK (gradlew :androidApp:assembleDebug --no-daemon)'
    # T147: two starts at once in one checkout (two AVDs) build one at a time, each with its own log: a shared log made
    # the second start's cmd fail to open it, and two Gradle builds writing the same APK could leave a torn one. The
    # lock is a named mutex per checkout; the second build then finds the APK up to date.
    $repoHash = [BitConverter]::ToString([Security.Cryptography.SHA1]::Create().ComputeHash([Text.Encoding]::UTF8.GetBytes($repoRoot.ToLowerInvariant())))
    $buildLock = [System.Threading.Mutex]::new($false, 'Local\dystopo-android-emu-build-' + ($repoHash -replace '-', '').Substring(0, 16))
    $held = $false
    try {
        try { $held = $buildLock.WaitOne([TimeSpan]::FromMinutes(30)) } catch [System.Threading.AbandonedMutexException] { $held = $true }
        if (-not $held) { throw 'another android-emu.ps1 in this checkout has been building for 30 minutes' }
        # Gradle's warnings arrive on stderr: Continue, so they are passed on as lines instead of stopping the script.
        $ErrorActionPreference = 'Continue'
        $buildLog = Join-Path $repoRoot "out\android-emu-build-$Avd.log"
        New-Item -ItemType Directory -Force (Split-Path $buildLog) | Out-Null
        # T190 (T159's follow-up): --no-daemon, so no Gradle daemon outlives the build (machines.md, the second PC's RAM row);
        # T246: the sprite step of android-push-pack.ps1, the other Gradle run of a boot, passes it too.
        $b = Start-Detached (Join-Path $repoRoot 'gradlew.bat') @(':androidApp:assembleDebug', '--console=plain', '-q', '--no-daemon') $buildLog
        $b.WaitForExit()
        if (Test-Path $buildLog) { Get-Content $buildLog | ForEach-Object { "  $_" } }
        if ($b.ExitCode -ne 0) { throw "assembleDebug failed (exit $($b.ExitCode)); see $buildLog" }
    } finally {
        if ($held) { $buildLock.ReleaseMutex() }
        $buildLock.Dispose()
        Pop-Location; $ErrorActionPreference = 'Stop'
    }
    Write-Host ("built in {0:n0} s" -f ((Get-Date) - $buildStarted).TotalSeconds)
}
if (-not $Apk) { # T454
    $debugDir = Join-Path $repoRoot 'androidApp\build\outputs\apk\debug'
    $found = @('androidApp-debug.apk', 'androidApp-x86_64-debug.apk', 'androidApp-universal-debug.apk' | ForEach-Object { Get-Item -LiteralPath (Join-Path $debugDir $_) -ErrorAction SilentlyContinue } |
        Sort-Object LastWriteTimeUtc -Descending)
    $Apk = if ($found.Count) { $found[0].FullName } else { Join-Path $debugDir 'androidApp-debug.apk' }
}
$apkPath = if ([IO.Path]::IsPathRooted($Apk)) { $Apk } else { Join-Path $repoRoot $Apk }
if (-not $BootOnly -and -not (Test-Path $apkPath)) { throw "APK not found: $apkPath (use -Build)" }

New-Item -ItemType Directory -Force $env:ANDROID_AVD_HOME | Out-Null
$imageDir = Join-Path $sdk (($SystemImage -split ';') -join '\')
if (-not $NoEmulator -and -not (Test-Path (Join-Path $imageDir 'system.img'))) {
    # T81: the matrix's other API levels. About 1 to 3 GB each under the SDK; remove with sdkmanager --uninstall.
    Write-Host "installing $SystemImage (sdkmanager)"
    $sdkmanager = Join-Path $sdk 'cmdline-tools\latest\bin\sdkmanager.bat'
    ('y' + "`n") * 20 | Native $sdkmanager "--sdk_root=$sdk" ('"' + $SystemImage + '"') | Select-Object -Last 2 | ForEach-Object { "  $_" }
    if (-not (Test-Path (Join-Path $imageDir 'system.img'))) { throw "sdkmanager did not install $SystemImage" }
}
if (-not $NoEmulator -and -not (Test-Path (Join-Path $env:ANDROID_AVD_HOME "$Avd.ini"))) {
    Write-Host "creating AVD $Avd ($SystemImage, $Device)"
    $avdmanager = Join-Path $sdk 'cmdline-tools\latest\bin\avdmanager.bat'
    # ';' separates arguments in cmd.exe, so the package name goes in literal quotes.
    'no' | Native $avdmanager create avd -n $Avd -k ('"' + $SystemImage + '"') -d $Device --force | Out-Null
    $config = Join-Path $env:ANDROID_AVD_HOME "$Avd.avd\config.ini"
    if (-not (Test-Path $config)) { throw "avdmanager did not create $config" }
    $set = @{ 'hw.ramSize' = "$Memory"; 'hw.cpu.ncore' = "$Cores"; 'hw.keyboard' = 'yes' }
    $lines = @(Get-Content $config | Where-Object { $_ -notmatch ('^(' + (($set.Keys | ForEach-Object { [regex]::Escape($_) }) -join '|') + ')=') })
    $lines += $set.GetEnumerator() | ForEach-Object { "$($_.Key)=$($_.Value)" }
    Set-Content -Encoding ascii $config $lines
}

# T558: one boot: RAM, the lock (and the netsimd rule inside its mutex), the log free, the emulator, its guard. Returns the
# cmd process Start-Detached starts in $script:bootProc (its lines are output, T65, so it returns nothing). Used by the first
# boot and by the retry after a failed one.
function Start-EmuBoot {
    Wait-EmuRam $script:serial $Avd # T231: waits for RAM outside the mutex; Get-EmulatorLock reads it again inside
    Wait-EmulatorLock $script:serial $Avd # T190: refuses past the cap, naming the holders (T375: after -WaitForSlot's wait)
    Wait-LogFree $log # T558 (4)
    Write-Host ("starting emulator " + ($emuArgs -join ' ') + "  (log: $log)")
    $script:bootProc = Start-Detached $emulator $emuArgs $log
    $script:emuLockPid = $null
    $script:bootStartedAt = Get-Date
    Reset-BootWatch
    Start-EmulatorGuard $script:emuLock $script:serial $Avd # T231
}
# T558 (2): the watchdog's figures for the boot under way. Reset by each boot.
function Reset-BootWatch {
    $script:watch = @{ privFirst = $null; privNow = $null; everDevice = $false; monitoringAt = $null; deviceAt = $null; adbState = 'not listed' }
}
function Read-BootWatch([string]$logPath) {
    $w = $script:watch
    $el = ((Get-Date) - $script:bootStartedAt).TotalSeconds
    if ($script:emuLockPid) {
        $q = Get-Process -Id $script:emuLockPid -ErrorAction SilentlyContinue
        if ($q -and "$($q.ProcessName).exe" -match $emuImage) {
            $gb = [double]$q.PrivateMemorySize64 / 1GB
            if ($null -eq $w.privFirst) { $w.privFirst = $gb }
            $w.privNow = $gb
        }
    }
    $state = (Get-AdbDevices)[$script:serial]
    $w.adbState = if ($state) { $state } else { 'not listed' }
    if ($state -eq 'device' -and -not $w.everDevice) { $w.everDevice = $true; $w.deviceAt = $el }
    # The emulator's own lines reach the log in chunks (its stdout is a file): on 2026-12-21 the Monitoring line arrived with
    # "Boot completed", 24 s in, while the netsim lines, written by their own logger, arrive at once. A late sign, so the
    # verdict needs all three missing.
    if (-not $w.monitoringAt -and (Test-Path -LiteralPath $logPath)) {
        if (Select-String -LiteralPath $logPath -SimpleMatch 'Monitoring duration of emulator setup' -Quiet -ErrorAction SilentlyContinue) { $w.monitoringAt = $el }
    }
    Get-BootVerdict $el $BootHangSeconds $BootHangGrowthGB ([bool]$w.monitoringAt) $w.everDevice $w.privFirst $w.privNow
}
# The verdict line's figures: the log's last line (not the indented netsim Args dump), the netsim startup count, adb, private.
function Format-BootFigures([string]$logPath) {
    $w = $script:watch
    $lines = @(if (Test-Path -LiteralPath $logPath) { Get-Content -LiteralPath $logPath -ErrorAction SilentlyContinue })
    $last = @($lines | Where-Object { $_ -match '^\S' -and $_.Trim() -notmatch '^[{}\[\]()]+,?$' }) | Select-Object -Last 1
    $starts = @($lines | Where-Object { $_ -match 'netsim startup' }).Count
    $priv = if ($null -ne $w.privNow) { '{0:n1} GB (first {1:n1} GB)' -f $w.privNow, $w.privFirst } else { 'not read (no qemu seen)' }
    "log's last line '$(if ($last) { $last.Trim() } else { '' })'; $starts 'netsim startup'; adb $($script:serial): $($w.adbState); private $priv"
}
# T558 (3): stops this script's own failed boot: the lock's qemu and emulator.exe by PID after checking their image (the boot's
# own process tree when the lock recorded none), frees the lock and the guard, and waits for the console ports. Never by name.
function Stop-OwnBoot($bootProc) {
    $l = $null
    if ($script:emuLock -and (Test-Path -LiteralPath $script:emuLock)) { try { $l = Get-Content -Raw -LiteralPath $script:emuLock | ConvertFrom-Json } catch { } }
    if ($l -and ($l.serial -ne $script:serial -or $l.avd -ne $Avd)) { $l = $null } # not this boot's lock: never act on it
    $images = @{}
    foreach ($id in @($l.pid, $l.emulatorPid | Where-Object { $_ })) { $images["$id"] = Get-ProcImage ([int]$id) }
    $tree = @(if ($bootProc) { Get-ProcTree $bootProc.Id $script:bootStartedAt.AddSeconds(-1) })
    $plan = Get-StopPlan $(if ($l) { $l.pid }) $(if ($l) { $l.emulatorPid }) ([pscustomobject]$images) $tree
    foreach ($x in $plan.stop) {
        if ((Get-ProcImage $x.pid) -notmatch $emuImage) { continue } # checked again just before the stop
        Stop-Process -Id $x.pid -Force -ErrorAction SilentlyContinue
    }
    $deadline = (Get-Date).AddSeconds(20)
    while (@($plan.stop | Where-Object { (Get-ProcImage $_.pid) -match $emuImage }).Count -and (Get-Date) -lt $deadline) { Start-Sleep -Milliseconds 250 }
    $still = @($plan.stop | Where-Object { (Get-ProcImage $_.pid) -match $emuImage })
    $what = if ($plan.stop.Count) { ($plan.stop | ForEach-Object { "$($_.pid) $($_.image)" }) -join ', ' } else { 'none running' }
    Write-Host "stopped the boot's own processes by PID (from the $($plan.source)): $what$(if ($still.Count) { "; still running: $($still.pid -join ', ')" } else { '; gone' })"
    $guard = if ($l -and $l.guardPid) { $l.guardPid } else { $script:guardPid }
    if ($script:emuLock -and (Test-Path -LiteralPath $script:emuLock)) {
        $now = $null; try { $now = Get-Content -Raw -LiteralPath $script:emuLock | ConvertFrom-Json } catch { }
        if (-not $now -or ($now.serial -eq $script:serial -and $now.avd -eq $Avd)) { Remove-Item -LiteralPath $script:emuLock -Force -ErrorAction SilentlyContinue; Write-Host "lock $script:emuLock freed" }
    }
    if ($guard) { Stop-EmulatorGuard $guard }
    $port = [int]($script:serial -replace 'emulator-', '')
    $t = Get-Date
    # adb too: a serial it still lists (offline) would count as an emulator without a lock at the retry's cap check, and
    # block the netsimd rule.
    while ((-not (Test-PortFree $port) -or (Get-AdbDevices).ContainsKey($script:serial)) -and ((Get-Date) - $t).TotalSeconds -lt 30) { Start-Sleep -Milliseconds 500 }
    $listed = (Get-AdbDevices)[$script:serial]
    if ((Test-PortFree $port) -and -not $listed) { Write-Host ("console ports $port/$($port + 1) free and $($script:serial) gone from adb {0:n1} s after the stop" -f ((Get-Date) - $t).TotalSeconds) }
    else { Write-Warning "30 s after the stop: console ports $port/$($port + 1) $(if (Test-PortFree $port) { 'free' } else { 'still held' }), adb $(if ($listed) { "lists $($script:serial) ($listed)" } else { 'lists nothing' })" }
}

# 2. Choose the device, and boot unless this AVD is already running.
$proc = $null
if ($NoEmulator) {
    $phones = @((Get-AdbDevices).GetEnumerator() | Where-Object { $_.Value -eq 'device' -and $_.Key -notmatch '^emulator-' } | ForEach-Object { $_.Key })
    if ($Serial) {
        if ($phones -notcontains $Serial) { throw "device $Serial not connected (adb devices: $($phones -join ', '))" }
        $script:serial = $Serial
    } elseif ($phones.Count -eq 1) { $script:serial = $phones[0] }
    elseif ($phones.Count -eq 0) { throw 'no device connected (adb devices)' }
    else { throw "several devices connected ($($phones -join ', ')); pass -Serial" }
} else {
    $running = Find-AvdSerial
    if ($EmuPort) {
        $candidate = "emulator-$EmuPort"
        if ((Get-AdbDevices).ContainsKey($candidate)) {
            $name = Get-EmuAvdName $candidate
            if ($name -ne $Avd) { throw "$candidate already runs AVD '$name'; pick another -EmuPort for $Avd" }
        } elseif ($running) {
            throw "AVD $Avd already runs as $running; use -EmuPort $($running -replace 'emulator-', '') or -Stop it first"
        } elseif (-not (Test-PortFree $EmuPort)) {
            throw "ports $EmuPort/$($EmuPort + 1) are in use by another process; pick another -EmuPort"
        }
        $script:serial = $candidate
    } elseif ($running) {
        $script:serial = $running
    } else {
        $known = Get-AdbDevices
        $free = 5554..5682 | Where-Object { $_ % 2 -eq 0 -and -not $known.ContainsKey("emulator-$_") -and (Test-PortFree $_) } | Select-Object -First 1
        if (-not $free) { throw 'no free emulator console port in 5554-5682' }
        $EmuPort = $free
        $script:serial = "emulator-$EmuPort"
    }

    if (-not (Get-AdbDevices).ContainsKey($script:serial)) {
        $accelArgs = @()
        if ($Accel -eq 'off') { $accelArgs = @('-accel', 'off') }
        elseif ($Accel -eq 'auto') {
            $check = Native $emulator -accel-check
            if ($LASTEXITCODE -ne 0) {
                throw ("No hardware acceleration for the emulator (" + (($check | Select-Object -Skip 1 -First 1) -join ' ') + "). " +
                    "An administrator must do one of: (a) Enable-WindowsOptionalFeature -Online -FeatureName HypervisorPlatform -All, then reboot; " +
                    "(b) android sdk install extras/google/Android_Emulator_Hypervisor_Driver, then run " +
                    "<sdk>\extras\google\Android_Emulator_Hypervisor_Driver\silent_install.bat as administrator. " +
                    "Or connect a phone with USB debugging and pass -NoEmulator. (-Accel off forces software emulation; it does not boot x86_64 images.)")
            }
        }
        $log = Join-Path $repoRoot "out\emulator-$Avd.log"
        New-Item -ItemType Directory -Force (Split-Path $log) | Out-Null
        $consolePort = $script:serial -replace 'emulator-', ''
        if ($Gpu -eq 'auto') {
            $hw = @(Get-CimInstance Win32_VideoController -ErrorAction SilentlyContinue |
                Where-Object { $_.Name -and $_.Name -notmatch 'Basic Display|Basic Render|Remote|Hyper-V|Virtual|Parsec|Mirage' })
            $Gpu = if ($hw) { 'host' } else { 'swiftshader_indirect' }
            Write-Host ("gpu: $Gpu" + $(if ($hw) { " ($($hw[0].Name))" } else { ' (no hardware GPU found; MapLibre text and dashes will not draw)' }))
        }
        if ($SnapshotLoad) { throw "-SnapshotLoad $SnapshotLoad loads into a running emulator; $Avd does not run (boot it first)" }
        # T273: -no-snapshot-load: a cold boot, never a Quick Boot from an earlier exit; a console save still works.
        $emuArgs = @('-avd', $Avd, '-port', $consolePort, '-no-window', '-gpu', $Gpu, '-no-audio', '-no-boot-anim', '-no-snapshot-load', '-no-snapshot-save',
            '-memory', "$Memory", '-cores', "$Cores") + $accelArgs
        if ($Locale) { $emuArgs += @('-change-locale', $Locale) }
        if ($NetSpeed) { $emuArgs += @('-netspeed', $NetSpeed) }
        if ($NetDelay) { $emuArgs += @('-netdelay', $NetDelay) }
        foreach ($f in @($Feature | ForEach-Object { $_ -split ',' } | Where-Object { $_ })) { $emuArgs += @('-feature', $f) }
        # T558: the forced-hang seam: this one qemu starts paused and never runs the guest (its own process only).
        if ($TestHangBoot) { $emuArgs += @('-qemu', '-S'); Write-Host 'TestHangBoot: this qemu starts paused (-qemu -S), so the boot watchdog must call it hung' }
        Start-EmuBoot
        $proc = $script:bootProc
    }
}
if (-not $proc -and -not $NoEmulator) {
    # T190: an emulator of this AVD already running keeps its lock, or gets one (adopted, no cap check: it runs already).
    Get-EmulatorLock $script:serial $Avd -Adopt
    Update-EmulatorLockPid $script:emuLock ([int]($script:serial -replace 'emulator-', ''))
    Start-EmulatorGuard $script:emuLock $script:serial $Avd # T231: one that has none gets a guard
}
if (-not $proc -and -not $NoEmulator -and $PSBoundParameters.ContainsKey('Gpu')) {
    Write-Warning "$script:serial is already running; -Gpu $Gpu applies only at boot (use -Stop first to change it)"
}
$env:ANDROID_SERIAL = $script:serial  # for the child scripts and anything run from this process
Write-Host "device: $script:serial"

$deadline = (Get-Date).AddMinutes($BootTimeoutMinutes)
$started = Get-Date
$script:loaded = $false
if ($SnapshotLoad) {
    # T273: the load. The qemu process stays (its lock and its guard keep watching it); adb can go offline for a moment.
    $r = Invoke-EmuSnapshot 'load' $SnapshotLoad
    if (-not $r.Ok) {
        Write-Host "snapshot load KO: '$SnapshotLoad' on $script:serial ($($r.Reply)): it is missing or no longer matches the emulator, the image or the AVD; save it again (-SnapshotSave $SnapshotLoad)"
        exit 3
    }
    Write-Host ("snapshot '$SnapshotLoad' loaded in {0:n1} s" -f $r.Seconds)
    $script:loaded = $true
    $deadline = (Get-Date).AddMinutes(5)
}
$reloads = 0
$lastLoad = Get-Date
$attempt = 1
Write-Host 'waiting for sys.boot_completed'
while ($true) {
    # T558: a fresh boot ($proc) ends this pass as booted, or as a failure: hung (the watchdog), timeout or exited.
    $failure = ''; $failText = ''
    while ($true) {
        $booted = (Adb shell getprop sys.boot_completed) -join ''
        if ($booted.Trim() -eq '1') { break }
        if ($script:loaded -and ((Get-Date) - $lastLoad).TotalSeconds -gt 15) {
            # T273: adb offline after a load (a pitfall the research names). Measured here: offline for minutes, and an
            # adb reconnect did not bring it back; the same load again did, within 2 s. So the load again, twice at most,
            # then one adb reconnect.
            if ($reloads -lt 2) {
                $reloads++
                Write-Host "adb: $script:serial not back 15 s after the load ($(((Get-AdbDevices)[$script:serial]))); loading '$SnapshotLoad' again ($reloads of 2)"
                $r = Invoke-EmuSnapshot 'load' $SnapshotLoad
                if (-not $r.Ok) { Write-Host "snapshot load KO on the retry: $($r.Reply)"; exit 3 }
            } elseif ($reloads -eq 2) {
                $reloads++
                Write-Host "adb: $script:serial not back after two loads; adb reconnect"
                Native $adb -s $script:serial reconnect | Out-Null
            }
            $lastLoad = Get-Date
        }
        if ($proc -and -not $script:emuLockPid) { Update-EmulatorLockPid $script:emuLock ([int]($script:serial -replace 'emulator-', '')) }
        if ($proc -and $proc.HasExited) {
            $tail = if (Test-Path $log) { (Get-Content $log -Tail 10) -join "`n" } else { '' }
            # T231: a guard that stopped it says why in its log's last lines.
            $guardSays = if ($script:guardLog -and (Test-Path $script:guardLog)) { @(Get-Content $script:guardLog -Tail 2 | Where-Object { $_ -match "guard pid $($script:guardPid)\b" }) -join "`n" } else { '' }
            $failure = 'exited'; $failText = "emulator exited (code $($proc.ExitCode)) before booting.$(if ($guardSays) { " Its guard:`n$guardSays`n" }) Log tail:`n$tail"
            break
        }
        if ($proc) {
            $v = Read-BootWatch $log # T558 (2)
            if ($v.verdict -eq 'hung') {
                $failure = 'hung'; $failText = "boot hung: $script:serial ($Avd): $($v.reason); $(Format-BootFigures $log)"
                break
            }
        }
        if ((Get-Date) -gt $deadline) {
            if (-not $proc) { throw "emulator did not boot within $BootTimeoutMinutes minutes" }
            $failure = 'timeout'; $failText = "emulator did not boot within $BootTimeoutMinutes minutes; $(Format-BootFigures $log)"
            break
        }
        Start-Sleep -Seconds 5
    }
    if (-not $failure) { break }
    # T558 (3): stop the own failed boot by PID, free its lock, guard and ports, then retry once (the netsimd rule runs again
    # inside the lock's mutex first), or exit.
    Write-Host $failText
    Stop-OwnBoot $proc
    $st = Get-NetsimState $script:serial
    $nd = Get-NetsimDecision $st
    $next = Get-AfterFailure $failure $attempt $nd.action
    if ($next.next -eq 'exit') {
        # One line for the coordinator: which netsimd, and what blocks its reset (drain those lanes, then boot again).
        $why = if ($nd.action -eq 'refuse') { "the netsimd reset is not allowed: $($nd.reason)" } else { "netsimd: $($nd.reason)" }
        Write-Host "boot of $Avd on $script:serial hung (attempt $attempt of 2; exit $($next.code)); $why"
        exit $next.code
    }
    if ($next.next -eq 'fail') { throw "$failText (attempt $attempt of 2; the boot's own processes were stopped and its lock freed)" }
    $attempt++
    Write-Host "retrying the boot of $Avd on $script:serial (attempt $attempt of 2) after a $failure first boot$(if ($nd.action -eq 'reset') { '; the netsimd rule may reset it under the lock' })"
    Start-EmuBoot
    $proc = $script:bootProc
    $started = Get-Date
    $deadline = (Get-Date).AddMinutes($BootTimeoutMinutes)
}
if (-not $NoEmulator) {
    $name = Get-EmuAvdName $script:serial
    if ($name -ne $Avd) { throw "$script:serial runs AVD '$name', not '$Avd'" }
}
if ($script:loaded) {
    # T273: a VM the load left paused is resumed. The guest clock: without -no-snapshot-update-time the emulator corrects
    # it after a load, but not always at once (measured: 0 to 1 s off at sys.boot_completed in most loads, once the
    # snapshot's age, 47 min, behind), so it is polled until within 5 s of the host's, up to 60 s.
    $status = (Adb emu avd status | Select-Object -First 1) -join ''
    if ($status -notmatch 'running') { Write-Host "after the load: '$($status.Trim())'; avd start"; Adb emu avd start | Out-Null }
    $bootS = ((Get-Date) - $started).TotalSeconds
    $tc = Get-Date
    $skew0 = $null
    while ($true) {
        $g = ((Adb shell date +%s) -join '').Trim()
        $skew = if ($g -match '^\d+$') { [double]$g - [DateTimeOffset]::UtcNow.ToUnixTimeSeconds() } else { [double]::NaN }
        if ($null -eq $skew0) { $skew0 = $skew }
        if ([math]::Abs($skew) -le 5) { break }
        if (((Get-Date) - $tc).TotalSeconds -gt 60) { Write-Warning ("the guest clock is still {0:n0} s off the host's 60 s after the load" -f $skew); break }
        Start-Sleep -Seconds 1
    }
    Write-Host ("sys.boot_completed {0:n1} s after the load ({1} repeat load(s)); guest clock {2:n0} s off the host's at first, {3:n0} s after {4:n0} s" -f $bootS, [math]::Min($reloads, 2), $skew0, $skew, ((Get-Date) - $tc).TotalSeconds)
} else {
    $wd = ''
    if ($proc -and $script:watch) {
        $w = $script:watch
        $wd = " (watchdog: the log's Monitoring line $(if ($w.monitoringAt) { 'at {0:n0} s' -f $w.monitoringAt } else { 'not flushed yet' }), adb device at $(if ($w.deviceAt) { '{0:n0} s' -f $w.deviceAt } else { 'none' }), private $(if ($null -ne $w.privNow) { '{0:n1} GB from {1:n1} GB' -f $w.privNow, $w.privFirst } else { 'not read' })$(if ($attempt -gt 1) { "; attempt $attempt" }))"
    }
    Write-Host ("booted after {0:n0} s$wd" -f ((Get-Date) - $started).TotalSeconds)
}
Wait-GuestStorage # T273
# Animations off: faster, and screenshots never catch a transition.
foreach ($k in 'window_animation_scale', 'transition_animation_scale', 'animator_duration_scale') { Adb shell settings put global $k 0 | Out-Null }
Adb shell svc power stayon true | Out-Null
Adb shell input keyevent KEYCODE_WAKEUP | Out-Null
Adb shell wm dismiss-keyguard | Out-Null
# T81: matrix and network settings (every run, so a reused emulator gets them too).
if ($FontScale -gt 0) { Adb shell settings put system font_scale ([string]$FontScale) | Out-Null; Write-Host "font scale $FontScale" }
if ($Dark) { Adb shell cmd uimode night yes | Out-Null; Write-Host 'night mode on' }
if (-not $NoEmulator) {
    if ($NetSpeed) { Adb emu network speed $NetSpeed | Out-Null; Write-Host "network speed $NetSpeed" }
    if ($NetDelay) { Adb emu network delay $NetDelay | Out-Null; Write-Host "network delay $NetDelay" }
}
if ($Locale) { Write-Host ("locale: " + ((Adb shell getprop persist.sys.locale) -join '').Trim()) }
# T287: a fix on a public area before the app is installed or launched, on every path that ends with an emulator of the
# script's own (a cold boot, -BootOnly, a -SnapshotLoad; -Stop and -Forward leave earlier). Without one an emulator
# reports its own default position, which is outside the public areas, and a first launch with no pack recentres there.
if ($NoEmulator -or $script:serial -notmatch '^emulator-\d+$') { Write-Host "fix: none sent ($script:serial is not an emulator)" }
elseif ($NoFix) { Write-Host 'fix: none sent (-NoFix; the emulator keeps its own position)' }
else {
    $fixArgs = @($script:fixLon, $script:fixLat) + @($script:fixAlt | Where-Object { $_ })
    $reply = @(Adb emu geo fix @fixArgs | ForEach-Object { $_.Trim() } | Where-Object { $_ })
    if ($reply -notcontains 'OK' -or ($reply | Where-Object { $_ -match '^KO' })) { throw "geo fix $Fix failed: $($reply -join ' | ')" }
    $altNote = if ($script:fixAlt) { "altitude $($script:fixAlt) m above the ellipsoid" } else { 'no altitude' }
    Write-Host "fix: $Fix ($altNote; adb emu geo fix; -Fix to change it, -NoFix for none)"
}
if ($BootOnly) {
    if ($SnapshotSave) { Save-EmuSnapshot } # T273
    Write-Host "ANDROID_SERIAL=$script:serial (boot only: nothing installed)"
    exit 0
}

# 3. Install (-g grants the location permission, so the app shows no dialog), push the pack, launch.
# T273: after a load the app, its preferences and the packs are the snapshot's: nothing is installed or pushed.
if ($script:loaded) { Write-Host "after the load: no install, no push (the guest's disk is snapshot '$SnapshotLoad')" }
else {
    Write-Host "installing $Apk"
    $install = Adb install -r -g $apkPath
    if (($install -join ' ') -notmatch 'Success') { throw "install failed: $install" }
}
Adb shell am force-stop $package | Out-Null
$serverValue = if ($Server -eq 'none') { '' } else { $Server }
if ($Server -and -not $script:loaded) {
    # T105: a fresh install has no preferences yet; write the server into them before the first start, so the app never
    # asks the default server for anything. An install that has them gets the setting through the debug route below.
    $prefs = (Adb shell "run-as $package ls shared_prefs/dystopo-settings.xml") -join ' '
    if ($prefs -notmatch 'dystopo-settings\.xml' -or $prefs -match 'No such file') {
        $xmlValue = [System.Security.SecurityElement]::Escape($serverValue)
        $local = Join-Path $repoRoot "out\dystopo-settings-$($script:serial).xml"
        [IO.File]::WriteAllText($local, "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>`n<map>`n    <string name=`"server`">$xmlValue</string>`n</map>`n")
        $staged = "/data/local/tmp/dystopo-settings-$($script:serial).xml"
        Adb push $local $staged | Out-Null
        Adb shell "chmod 644 $staged && run-as $package sh -c 'mkdir -p shared_prefs && cp $staged shared_prefs/dystopo-settings.xml'; rm -f $staged" | Out-Null
        Remove-Item -LiteralPath $local -Force
        Write-Host "server before the first start: $(if ($serverValue) { $serverValue } else { 'none' })"
    }
}
if (-not $NoPush -and -not $script:loaded) {
    & (Join-Path $PSScriptRoot 'android-push-pack.ps1') -Dem $Dem -Osm $Osm -Package $package -Serial $script:serial -Name $PackName
}

# The host port must not already be forwarded to another device (that would be cross-talk).
$taken = @(Get-Forwards | Where-Object { $_.Port -eq $Port -and $_.Serial -ne $script:serial })
if ($taken) { throw "host port $Port is already forwarded to $($taken[0].Serial); pick another -Port" }
Adb logcat -c | Out-Null
if ($script:loaded) {
    # T273: bounded after a load; a guest that does not start the app is not used.
    if ($null -eq (Invoke-AdbWithin 120 @('shell', 'am', 'start', '-W', '-n', $activity))) {
        Write-Host "the app did not start within 120 s after the load of '$SnapshotLoad': the snapshot's guest is stuck; stop the emulator and boot it again, then save the snapshot again on a quiet guest"
        exit 4
    }
} else { Adb shell am start -W -n $activity | Out-Null }
$token = Connect-DebugServer # T57: random debug port and token from logcat

$url = "http://localhost:$Port"
$deadline = (Get-Date).AddMinutes(5)
while ($true) {
    try {
        # T57: token from logcat; else (debugFixedPort) /health without the token gives it.
        if (-not $token) { $token = (Invoke-RestMethod -TimeoutSec 10 "$url/health").token }
        $health = Invoke-RestMethod -TimeoutSec 10 -Headers @{ 'X-Dystopo-Token' = $token } "$url/health"
        if ($health.map.styleLoaded) { break }
    } catch { $token = $null }
    if ((Get-Date) -gt $deadline) { Write-Warning 'app did not report a loaded style within 5 minutes'; break }
    Start-Sleep -Seconds 3
}
if ($Server -and $token) {
    # T105: the same setting through the debug route (persisted; the app reloads its style), for an install that kept
    # its preferences from an earlier run.
    $set = Invoke-RestMethod -Method Post -TimeoutSec 30 -Headers @{ 'X-Dystopo-Token' = $token } "$url/settings?server=$([uri]::EscapeDataString($serverValue))"
    Write-Host "server: $(if ($set.server) { $set.server } else { 'none' })"
}
if ($SnapshotSave) { Save-EmuSnapshot; Write-Host "the app is stopped for the snapshot: the token below is gone (-Forward after the next launch)" } # T273
$stopArgs = if ($NoEmulator) { '' } else { "-Avd $Avd -EmuPort $($script:serial -replace 'emulator-', '') -Port $Port" + $(if ($AvdHome) { " -AvdHome $env:ANDROID_AVD_HOME" } else { '' }) + " -Stop [-Delete]" }
Write-Host ''
Write-Host "ANDROID_SERIAL=$script:serial"
Write-Host "Dystopo debug server: $url -> device port $($script:debugRemote) (token $token; after an app restart re-run with -Forward)"
Write-Host "  curl -H `"X-Dystopo-Token: $token`" $url/health"
Write-Host "  curl `"$url/stats?t=$token`""
Write-Host "  curl -X POST `"$url/camera?lat=46.853&lon=-121.76&zoom=12&t=$token`""
Write-Host "  curl -o out\phone.png `"$url/screenshot?t=$token`""
Write-Host "  python -I tools\android-check.py --port $Port --serial $script:serial --views-file tools\android-tour.txt"
if ($stopArgs) { Write-Host "  powershell -ExecutionPolicy Bypass -File tools\android-emu.ps1 $stopArgs" }
