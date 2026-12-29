"""T498: the sweep's fixes from wave 55's close (finding 2026-12-07; the idea of 2026-12-11), offline: no device, no build.

(1) `rainier-dem-small.pmtiles` is an optional file of the data step: copied into a worktree's out\\ when -DataDir has it,
never warned about; `-DryRun` lists the copy. (2) A closing sweep (`-Closing`, or an `-Out` folder named `-w<n>`) whose
parts hold `features` refuses to start, `driveFixtureMissing`, while the Mont Blanc pair is in none of the folders the data
step looks in; with the pair, without `features`, or outside a close it runs. Both run the real `tools/sweep.ps1` copied
into a throwaway git repository, so neither this checkout's out\\ nor the main checkout's is read or written. (5) The LAN
check's pure halves (the failed step from the part's report, the verdict) and its wiring into features and network.
(6) The system dialog check's pure half (the dialog from the focus line and a uiautomator dump, taken from an API 35
emulator's "has stopped" dialog) and its place before each device part. The functions are read out of sweep.ps1 by the
PowerShell parser and run alone. Skipped (exit 0, said on stdout) where Windows PowerShell is missing.

    python -I tools/test_sweep_fixes.py
"""
import json
import os
import shutil
import subprocess
import sys
import tempfile
import unittest

here = os.path.dirname(os.path.abspath(__file__))
SWEEP = os.path.join(here, "sweep.ps1")
PS = shutil.which("powershell") or shutil.which("powershell.exe")
PAIR = ("montblanc-outdoors.pmtiles", "montblanc-dem.pmtiles")


class FakeRepo:
    """A git repository of its own holding only tools/sweep.ps1, with its data folder and cache beside it."""

    def __init__(self):
        self.tmp = tempfile.mkdtemp(prefix="t498-sweep-")
        self.repo = os.path.join(self.tmp, "repo")
        self.data = os.path.join(self.tmp, "data")
        os.makedirs(os.path.join(self.repo, "tools"))
        os.makedirs(self.data)
        shutil.copy(SWEEP, os.path.join(self.repo, "tools", "sweep.ps1"))
        subprocess.run(["git", "init", "-q", self.repo], check=True, capture_output=True)
        # a commit, as any checkout has (meta.json reads HEAD); no hooks in this throwaway repository
        subprocess.run(["git", "-C", self.repo, "-c", "core.hooksPath=", "-c", "user.name=t498", "-c", "user.email=t498@example.invalid",
                        "commit", "-q", "--allow-empty", "-m", "t498"], check=True, capture_output=True)

    def put(self, folder, *names):
        for n in names:
            with open(os.path.join(folder, n), "wb") as f:
                f.write(b"T498 " + n.encode())

    def sweep(self, *args, timeout=600):
        env = dict(os.environ, DYSTOPO_CACHE=os.path.join(self.tmp, "cache"))
        env.pop("DYSTOPO_MACHINE", None)
        p = subprocess.run([PS, "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", os.path.join(self.repo, "tools", "sweep.ps1"),
                            "-DataDir", self.data, *args], capture_output=True, text=True, timeout=timeout, cwd=self.repo, env=env)
        return p.returncode, p.stdout, " ".join((p.stdout + p.stderr).split())

    def dry(self, *args):
        code, out, text = self.sweep("-DryRun", *args)
        line = [l for l in out.splitlines() if l.startswith("{")]
        return code, (json.loads(line[-1]) if line else None), text

    def close(self):
        shutil.rmtree(self.tmp, ignore_errors=True)


class DataAndClosing(unittest.TestCase):
    def setUp(self):
        self.f = FakeRepo()
        self.f.put(self.f.data, "rainier-dem.pmtiles", "rainier-outdoors.pmtiles", "rainier-dem-small.pmtiles")

    def tearDown(self):
        self.f.close()

    def plan(self, d):
        return {e["file"]: (e["action"], e["from"]) for e in d["data"]}

    def test_dry_run_lists_the_small_dem_copy(self):
        code, d, text = self.f.dry("-NoDevice")
        self.assertEqual(code, 0, text)
        p = self.plan(d)
        self.assertEqual(p["rainier-dem-small.pmtiles"], ("copy", self.f.data), p)
        self.assertEqual(p["rainier-dem.pmtiles"][0], "copy")
        self.assertEqual(p["rainier-osm.pmtiles"], ("absent", None))
        self.assertFalse(next(e for e in d["data"] if e["file"] == "rainier-dem-small.pmtiles")["needed"], "optional")
        self.assertEqual(d["driveFixtureMissing"], list(PAIR))
        self.assertIs(d["closing"], False)
        self.assertIsNone(d["refused"])
        self.assertFalse(os.path.exists(os.path.join(self.f.repo, "out")), "a dry run copies and makes nothing")
        # present once it is in out\ already
        os.makedirs(os.path.join(self.f.repo, "out"))
        self.f.put(os.path.join(self.f.repo, "out"), "rainier-dem-small.pmtiles")
        self.assertEqual(self.plan(self.f.dry("-NoDevice")[1])["rainier-dem-small.pmtiles"], ("present", None))

    def test_run_copies_the_small_dem_without_a_warning(self):
        # -Only and -Skip name the same part: the data step runs, then no part does.
        code, out, text = self.f.sweep("-NoDevice", "-Only", "check", "-Skip", "check", "-Out", r"out\sweep-t498")
        self.assertIn("copied rainier-dem-small.pmtiles from", text)
        with open(os.path.join(self.f.repo, "out", "rainier-dem-small.pmtiles"), "rb") as fh:
            self.assertEqual(fh.read(), b"T498 rainier-dem-small.pmtiles", "a copy, never a link")
        warnings = [l for l in out.splitlines() if "WARNING" in l or "missing in out" in l]
        self.assertFalse([l for l in warnings if "rainier-dem-small" in l], warnings)
        with open(os.path.join(self.f.repo, "out", "sweep-t498", "meta.json"), encoding="utf-8-sig") as fh:
            meta = json.load(fh)
        self.assertIsNone(meta["closing"])
        self.assertEqual(meta["driveFixtureMissing"], list(PAIR))

    def test_closing_without_the_pair_is_refused(self):
        for args, why in ((["-Out", r"out\sweep-20261214-w99"], "-Out sweep-20261214-w99, wave 99"),
                          (["-Closing", "-Out", r"out\sweep-t498"], "-Closing"),
                          (["-Out", r"out\sweep-20261214-w99-rerunA", "-Only", "features"], "wave 99")):
            code, d, text = self.f.dry(*args)
            self.assertEqual(code, 1, (args, text))
            self.assertIs(d["closing"], True)
            self.assertIn(why, d["closingWhy"])
            self.assertTrue(d["refused"].startswith("refused: driveFixtureMissing: this closing sweep ("), d["refused"])
            self.assertIn("montblanc-outdoors.pmtiles, montblanc-dem.pmtiles found in none of", d["refused"])
            self.assertIn("docs/reference/machines.md", d["refused"])
        # A real run stops before any folder is made or any part runs.
        code, out, text = self.f.sweep("-Closing", "-Out", r"out\sweep-t498-closing")
        self.assertNotEqual(code, 0, text)
        self.assertIn("refused: driveFixtureMissing", text)
        self.assertFalse(os.path.exists(os.path.join(self.f.repo, "out", "sweep-t498-closing")), "no sweep folder")

    def test_closing_runs_with_the_pair_or_without_features(self):
        for args in (["-Out", r"out\sweep-20261214-w99", "-Skip", "features"],
                     ["-Out", r"out\sweep-20261214-w99", "-Only", "network"],
                     ["-Out", r"out\sweep-20261214-w99", "-NoDevice"],
                     ["-Out", r"out\sweep-t498"],          # no close: the warning and meta.json's list, as before
                     ["-Out", r"out\sweep-two-words"]):    # a -w that is no wave number
            code, d, text = self.f.dry(*args)
            self.assertEqual(code, 0, (args, text))
            self.assertIsNone(d["refused"], args)
        self.f.put(self.f.data, *PAIR)
        code, d, text = self.f.dry("-Closing")
        self.assertEqual(code, 0, text)
        self.assertEqual(d["driveFixtureMissing"], [])
        self.assertEqual(self.plan(d)["montblanc-dem.pmtiles"], ("copy", self.f.data))
        self.assertTrue(next(p for p in d["parts"] if p["name"] == "features")["run"])


def ps_functions(names, calls):
    """Runs functions (and script variables) of sweep.ps1 alone: each call {fn, args} -> its result as JSON."""
    tmp = tempfile.mkdtemp(prefix="t498-fn-")
    try:
        cj = os.path.join(tmp, "calls.json")
        with open(cj, "w", encoding="utf-8") as f:
            json.dump(calls, f)
        harness = os.path.join(tmp, "h.ps1")
        with open(harness, "w", encoding="utf-8") as f:
            f.write(r"""param([string]$Sweep, [string]$Calls, [string]$Names)
$ErrorActionPreference = 'Stop'
$ast = [System.Management.Automation.Language.Parser]::ParseFile($Sweep, [ref]$null, [ref]$null)
$want = $Names -split ','
foreach ($a in $ast.FindAll({ param($n) $n -is [System.Management.Automation.Language.AssignmentStatementAst] -and $n.Parent -eq $ast.EndBlock }, $false)) {
    if ($want -contains ('$' + $a.Left.VariablePath.UserPath)) { . ([scriptblock]::Create($a.Extent.Text)) }
}
foreach ($f in $ast.FindAll({ param($n) $n -is [System.Management.Automation.Language.FunctionDefinitionAst] }, $true)) {
    if ($want -contains $f.Name) { . ([scriptblock]::Create($f.Extent.Text)) }
}
$out = foreach ($c in (Get-Content -Raw $Calls | ConvertFrom-Json)) { $argv = @($c.args); ,@{ r = (& $c.fn @argv) } }
ConvertTo-Json -Depth 6 -Compress @(@($out) | ForEach-Object { $_.r })
""")
        p = subprocess.run([PS, "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", harness, "-Sweep", SWEEP, "-Calls", cj,
                            "-Names", ",".join(names)], capture_output=True, text=True, timeout=120)
        assert p.returncode == 0, (p.stdout, p.stderr)
        r = json.loads(p.stdout.strip() or "[]")
        return r if isinstance(r, list) else [r]
    finally:
        shutil.rmtree(tmp, ignore_errors=True)


# The "has stopped" dialog of an API 35 google_apis emulator (am crash com.android.settings, show_first_crash_dialog 1),
# as uiautomator dump gives it, trimmed to the nodes that matter.
CRASH_XML = ('<?xml version=\'1.0\' encoding=\'UTF-8\' standalone=\'yes\' ?><hierarchy rotation="0">'
             '<node index="0" text="" resource-id="" class="android.widget.FrameLayout" package="android" bounds="[28,975][1052,1489]">'
             '<node index="0" text="Settings has stopped" resource-id="android:id/alertTitle" class="android.widget.TextView" package="android" bounds="[133,1064][947,1135]" />'
             '<node index="0" text="App info" resource-id="android:id/aerr_app_info" class="android.widget.Button" package="android" bounds="[70,1174][1010,1300]" />'
             '<node index="1" text="Close app" resource-id="android:id/aerr_close" class="android.widget.Button" package="android" bounds="[70,1300][1010,1426]" />'
             '</node></hierarchy>UI hierchary dumped to: /dev/tty')
CRASH_FOCUS = "  mCurrentFocus=Window{f47ff24 u0 Application Error: com.android.settings}"
ANR_FOCUS = "  mCurrentFocus=Window{7bbbf26 u0 Application Not Responding: com.google.android.apps.messaging}"
ANR_XML = ('<hierarchy><node text="Messages isn&apos;t responding" resource-id="android:id/alertTitle" package="android" bounds="[133,1000][947,1070]" />'
           '<node text="Close app" resource-id="android:id/aerr_close" package="android" bounds="[70,1100][1010,1226]" />'
           '<node text="Wait" resource-id="android:id/aerr_wait" package="android" bounds="[70,1226][1010,1352]" /></hierarchy>')
OWN_FOCUS = "  mCurrentFocus=Window{1 u0 Application Not Responding: io.github.jasondorjeshort.dystopo.debug}"
LAUNCHER = "  mCurrentFocus=Window{f6e55c6 u0 com.google.android.apps.nexuslauncher/com.google.android.apps.nexuslauncher.NexusLauncherActivity}"


class Functions(unittest.TestCase):
    def test_system_dialog(self):
        own = "io.github.jasondorjeshort.dystopo"
        crash, anr, ours, none, untappable = ps_functions(["Find-SystemDialog", "$dialogFocusRx"], [
            {"fn": "Find-SystemDialog", "args": [CRASH_FOCUS, CRASH_XML, own]},
            {"fn": "Find-SystemDialog", "args": [ANR_FOCUS, ANR_XML, own]},
            {"fn": "Find-SystemDialog", "args": [OWN_FOCUS, ANR_XML, own]},
            {"fn": "Find-SystemDialog", "args": [LAUNCHER, CRASH_XML, own]},
            {"fn": "Find-SystemDialog", "args": [CRASH_FOCUS, "", own]},
        ])
        self.assertEqual(crash, {"kind": "crash", "process": "com.android.settings", "title": "Settings has stopped", "ours": False, "tap": "540 1363"})
        self.assertEqual(anr, {"kind": "anr", "process": "com.google.android.apps.messaging", "title": "Messages isn't responding", "ours": False, "tap": "540 1163"})
        self.assertIs(ours["ours"], True, "the app's own (the debug build too) is left for the part")
        self.assertIsNone(none, "the launcher in focus: no dialog")
        self.assertEqual((untappable["tap"], untappable["title"]), (None, "com.android.settings (crash)"))

    def test_screen_off_normal(self):  # T594
        normal = "font_scale=1.0\nuser_rotation=0\naccelerometer_rotation=1\nPhysical density: 420"
        fresh = "font_scale=null\r\nuser_rotation=null\r\naccelerometer_rotation=null\r\nPhysical density: 420"
        double = "font_scale=2.0\nuser_rotation=0\naccelerometer_rotation=1\nPhysical density: 420"
        every = "font_scale=1.3\r\nuser_rotation=1\r\naccelerometer_rotation=0\r\nPhysical density: 420\r\nOverride density: 540"
        fn = "Find-ScreenOffNormal"
        r = ps_functions([fn], [{"fn": fn, "args": [t]} for t in (normal, fresh, double, every, "")])
        self.assertEqual([r[0], r[1]], [{"found": [], "fix": []}] * 2)
        self.assertEqual(r[2], {"found": ["text size 2.0"], "fix": ["settings put system font_scale 1.0"]})
        self.assertEqual(r[3]["found"], ["text size 1.3", "rotation 1", "auto-rotate 0", "display size 540 dpi"])
        self.assertEqual(r[3]["fix"], ["settings put system font_scale 1.0", "settings put system user_rotation 0",
                                                    "settings put system accelerometer_rotation 1", "wm density reset"])
        self.assertIsNone(r[4], "nothing read is not normal")

    def test_lan_failed_step_and_verdict(self):
        report = json.dumps({"ok": False, "steps": [{"step": "install-map", "ok": True},
                                                    {"step": "sync", "ok": False, "error": "Sync failed: could not reach your server"}]})
        other = json.dumps({"ok": False, "steps": [{"step": "sync", "ok": True}, {"step": "gpx", "ok": False, "error": "no file"}]})
        r = ps_functions(["Get-LanFailedStep", "Get-LanVerdict"], [
            {"fn": "Get-LanFailedStep", "args": [report, ["sync"]]},
            {"fn": "Get-LanFailedStep", "args": ["[ui] sync: FAILED\n" + report, ["sync"]]},  # text before the JSON line
            {"fn": "Get-LanFailedStep", "args": [other, ["sync"]]},
            {"fn": "Get-LanFailedStep", "args": ["", ["setup"]]},
            {"fn": "Get-LanVerdict", "args": [True, True, False, True, "the host's LAN address, port 8984"]},
            {"fn": "Get-LanVerdict", "args": [False, True, False, False, "the host's LAN address, port 8984"]},
            {"fn": "Get-LanVerdict", "args": [True, True, True, True, "the host's LAN address, port 8984"]},
            {"fn": "Get-LanVerdict", "args": [False, False, False, False, "the host's LAN address, port 8984"]},
        ])
        self.assertEqual(r[0], {"step": "sync", "error": "Sync failed: could not reach your server"})
        self.assertEqual(r[1], r[0])
        self.assertIsNone(r[2], "another step's failure is no LAN failure")
        self.assertIsNone(r[3], "no report")
        self.assertTrue(r[4].startswith("the emulator could not reach the sweep's server at the host's LAN address, port 8984 (the host could;"), r[4])
        self.assertIn("10.0.2.2 from the emulator answered", r[4])
        self.assertIn("the host could only at 127.0.0.1", r[5])
        self.assertIn("the emulator could not reach the sweep's server", r[5])
        self.assertIn("the failure stands as the part's", r[6])
        self.assertIn("the server's, not the network's", r[7])
        # The device-class line the retry reads is the unreachable verdict's alone (tools/sweep-summary.py DEVICE_LINES).
        sys.path.insert(0, here)
        import importlib.util
        spec = importlib.util.spec_from_file_location("sweep_summary", os.path.join(here, "sweep-summary.py"))
        summary = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(summary)
        self.assertEqual(summary.retry_reason("1", "LAN check after sync (features-lan.log): " + r[4], [])["reason"], "lan-unreachable")
        for v in (r[6], r[7]):
            self.assertIsNone(summary.retry_reason("1", v, []), v)


class Wiring(unittest.TestCase):
    def setUp(self):
        with open(SWEEP, encoding="utf-8") as f:
            self.src = f.read()

    def test_dialogs_before_each_device_part(self):
        part = self.src[self.src.index("function Part("):self.src.index("function Test-StaleCompile")]
        # after the reboot check, before the part's clock starts and before -Before (two-maps' restore)
        self.assertLess(part.index("Ensure-Emulator $name"), part.index("Close-SystemDialogs $name"))
        self.assertLess(part.index("Close-SystemDialogs $name"), part.index("$t0 = Get-Date"))
        self.assertLess(part.index("Close-SystemDialogs $name"), part.index("& $Before $attempt"))
        self.assertIn("$rebootNote, $dialogNote, $screenNote, $script:partNote", part)

    def test_screen_normal_before_each_device_part_and_after_a_reboot(self):  # T594
        part = self.src[self.src.index("function Part("):self.src.index("function Test-StaleCompile")]
        self.assertLess(part.index("Ensure-Emulator $name"), part.index("Set-ScreenNormal $name"))
        self.assertLess(part.index("Set-ScreenNormal $name"), part.index("$t0 = Get-Date"))
        reboot = self.src[self.src.index("function Ensure-Emulator("):self.src.index("function Ensure-EmulatorBetween(")]
        self.assertLess(reboot.index("if ($null -eq $after)"), reboot.index("Set-ScreenNormal $before"))

    def test_lan_check_on_features_and_network(self):
        self.assertIn("-LanSync @{ Steps = @('sync'); Probe = { @{ Url = $uiServer } } }", self.src)
        self.assertIn("-LanSync @{ Steps = @('setup', 'sync-retry'); Probe = {", self.src)
        part = self.src[self.src.index("function Part("):self.src.index("function Test-StaleCompile")]
        self.assertLess(part.index("Test-LanSync $name $LanSync $attempt"), part.index("$retry = Get-RetryReason"))

    def test_small_dem_is_optional(self):
        line = next(l for l in self.src.splitlines() if l.startswith("$optionalPacks = "))
        self.assertIn("'rainier-dem-small.pmtiles'", line)


# T610: a boot that is a phone to test on, the areas part's own server, its ceiling.
PNG = b"\x89PNG\r\n\x1a\n" + b"\x00\x00\x00\x0dIHDR" + (1080).to_bytes(4, "big") + (2400).to_bytes(4, "big") + b"\x08\x06\x00\x00\x00" + b"\0" * 4 \
    + b"\0" * 64 + b"\0\0\0\0IEND\xaeB`\x82"
EVENTS = "--------- beginning of events\n12-25 12:55:04.226   604   633 I boot_progress_enable_screen: 39915\n"
OTHER_ANR = EVENTS + ("12-25 12:55:44.844   604  2356 I am_anr  : [0,2072,com.google.android.apps.messaging,952876613,Broadcast of Intent "
                      "{ act=android.intent.action.SIM_STATE_CHANGED flg=0x15000010 cmp=com.android.systemui/.Receiver }]\n")
UI_ANR = OTHER_ANR + ("12-25 12:56:32.545   604  2735 I am_anr  : [0,847,com.android.systemui,550026765,Broadcast of Intent "
                      "{ act=android.intent.action.BOOT_COMPLETED flg=0x89000010 cmp=com.android.systemui/com.google.android.systemui.X }]\n")

REBOOT = r"""param([string]$Sweep, [string]$Case)
$ErrorActionPreference = 'Stop'
$script:fake = Get-Content -Raw $Case | ConvertFrom-Json
$ast = [System.Management.Automation.Language.Parser]::ParseFile($Sweep, [ref]$null, [ref]$null)
$want = 'Ensure-Emulator', 'Test-Boot', 'Read-BootEvents', 'Settle-Boot', 'Part', 'Find-PictureFault', 'Find-SystemUiFault', '$bootPictureTries', '$bootSettleS', '$bootTries', '$inPartUptimeS'
foreach ($a in $ast.FindAll({ param($n) $n -is [System.Management.Automation.Language.AssignmentStatementAst] -and $n.Parent -eq $ast.EndBlock }, $false)) {
    if ($want -contains ('$' + $a.Left.VariablePath.UserPath)) { . ([scriptblock]::Create($a.Extent.Text)) } }
foreach ($f in $ast.FindAll({ param($n) $n -is [System.Management.Automation.Language.FunctionDefinitionAst] }, $true)) { if ($want -contains $f.Name) { . ([scriptblock]::Create($f.Extent.Text)) } }
$dev = Split-Path -Parent $Case; $serial = 'emulator-5640'; $Avd = 'x'; $EmuPort = 5640; $EmuRebootGB = 7; $slotWaitS = 0; $adbExe = 'adb'; $emuArgs = @('emu')
$dem = 'd'; $osm = 'o'; $deviceServerArg = 'none'
$script:emuBroken = ''; $script:emulatorStarted = $script:fake.own; $script:emuReboots = 0; $script:emuPhase = 'release'
$script:did = New-Object System.Collections.Generic.List[string]; $script:boot = -1; $script:slept = 0
$script:worked = 0; $script:t0 = [datetime]'2026-12-26T12:00:00'
function Start-Sleep([double]$Seconds, [int]$Milliseconds) { $script:slept += $Seconds }
function Get-Date([string]$Format) { $d = $script:t0.AddSeconds($script:slept + $script:worked); if ($Format) { $d.ToString($Format) } else { $d } }
function Write-Host { }
function Format-Gb($b) { "$b" }
function Wait-ConsolePorts { '' }
function Describe-PortHolder { 'nobody' }
function Set-ScreenNormal { $script:did.Add('screen'); '' }
function Read-EmuPrivate { if ($script:gone) { $null } else { $script:emuSeen = $true; $script:private } }
function Run([string]$exe, [string[]]$argv, [string]$stdout, [string]$stderr, [int]$TimeoutS = 0, [switch]$Cleanup) {
    if (-not $Cleanup -or $TimeoutS -le 0) { throw "unbounded: $argv" }
    if ($argv -contains 'screencap') { [IO.File]::WriteAllBytes($stdout, [Convert]::FromBase64String($script:fake.boots[$script:boot].png)); return 0 }
    if ($argv -contains '-Stop') { $script:did.Add('stop'); return 0 }
    $script:did.Add('boot'); $script:boot++; $script:gone = $false; [IO.File]::WriteAllText($stdout, ''); $script:fake.boots[$script:boot].exit
}
function Tool-Text([string]$exe, [string[]]$argv, [int]$TimeoutS = 60, [switch]$Cleanup) {
    if ($argv -contains '-d') { $script:did.Add('look'); $script:fake.boots[$script:boot].events } elseif ($argv -contains 'date') { "$($script:fake.guestS)" } else { '500.0 1.0' } }
$script:private = 1.0; $script:gone = $false; $script:lines = @()
if ($script:fake.runs) {
    # Part itself, before which the emulator is past the line; each run of its body is (exit, seconds, what happens to the emulator).
    $script:private = 9GB; $script:planned = @{}; $NoDevice = $false; $deviceParts = @('features'); $Out = $dev; $InjectHang = ''; $InjectSlow = ''; $script:run = -1
    function Want { $true }
    function Close-SystemDialogs { '' }
    function Get-GuardLineCount { 0 }
    function Describe-EmuLost { 'emulator-5640 stopped while the part ran, not by its guard' }
    function Part-CeilingInfo { @{ ceilingS = 900; source = 'table' } }
    function Add-TimesRecord { $script:did.Add('record') }
    function Get-RetryReason([string]$name, $code, [string]$note) { $script:asked = @("$code", $note); if ("$code" -in 'emulator-gone', 'guard-stop') { @{ reason = "$code"; line = 'x'; file = 'steps.tsv' } } }
    function Step([string]$name, $code, [double]$seconds, [string]$note) { $script:lines += , @("$code", $note) }
    $r = @{ Ok = (Part 'features' {
        $script:run++; $one = $script:fake.runs[$script:run]; $script:did.Add('run'); $script:private = 1.0; $script:worked += $one.s
        if ($one.does -eq 'reboot') { $script:private = 9GB; $null = Ensure-Emulator "features's step x" -InPart; $script:private = 1.0 }
        if ($one.does -eq 'lost') { $script:gone = $true }
        $one.exit }); Note = '' }
} else { $r = Ensure-Emulator 'features' 'a test' }
@{ ok = $r.Ok; note = "$($r.Note)"; did = @($script:did); slept = $script:slept; broken = $script:emuBroken; lines = @($script:lines); asked = @($script:asked) } | ConvertTo-Json -Compress -Depth 4
"""


def boots(*each, own=True, runs=()):
    """Ensure-Emulator of sweep.ps1 with a fake emulator whose boots are [each]: (exit, screenshot, event log); with [runs] Part,
    before which it is rebooted: each run of its body is (exit, seconds) or (exit, seconds, 'reboot' or 'lost')."""
    import base64
    tmp = tempfile.mkdtemp(prefix="t610-boot-")
    try:
        case, script = os.path.join(tmp, "case.json"), os.path.join(tmp, "h.ps1")
        with open(case, "w", encoding="utf-8") as f:
            json.dump({"own": own, "guestS": GUEST_S, "runs": [dict(zip(("exit", "s", "does"), r)) for r in runs], "boots": [{"exit": e, "png": base64.b64encode(p).decode(), "events": ev} for e, p, ev in each]}, f)
        with open(script, "w", encoding="utf-8") as f:
            f.write(REBOOT)
        p = subprocess.run([PS, "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", script, "-Sweep", SWEEP, "-Case", case], capture_output=True, text=True, timeout=120)
        assert p.returncode == 0, (p.stdout, p.stderr)
        return json.loads(p.stdout.strip().splitlines()[-1])
    finally:
        shutil.rmtree(tmp, ignore_errors=True)


GOOD, NO_PICTURE, UI_HUNG = (0, PNG, OTHER_ANR), (0, b"", EVENTS), (0, PNG, UI_ANR)
GUEST_S = 1766692560  # the guest's clock when a boot ends


def ui_anr(after):
    """An event log (logcat -v epoch) whose system UI line comes [after] seconds after the boot's end."""
    return ("--------- beginning of events\n         %d.226   604   633 I boot_progress_enable_screen: 39915\n"
            "         %d.545   604  2735 I am_anr  : [0,847,com.android.systemui,550026765,Broadcast of Intent { act=x }]\n" % (GUEST_S - 9, GUEST_S + after))


EARLY, LATE = (0, PNG, ui_anr(72)), (0, PNG, ui_anr(95))


class BootCheck(unittest.TestCase):  # T610 (1)
    def test_picture(self):
        tmp = tempfile.mkdtemp(prefix="t610-png-")
        try:
            files = {"good": PNG, "empty": b"", "text": b"\nTIMEOUT", "signature": PNG[:8], "cut": PNG[:-20], "nosize": PNG.replace((2400).to_bytes(4, "big"), b"\0" * 4)}
            for n, b in files.items():
                with open(os.path.join(tmp, n), "wb") as f:
                    f.write(b)
            names = list(files) + ["missing"]
            r = dict(zip(names, ps_functions(["Find-PictureFault"], [{"fn": "Find-PictureFault", "args": [os.path.join(tmp, n)]} for n in names])))
        finally:
            shutil.rmtree(tmp, ignore_errors=True)
        self.assertEqual(r.pop("good"), "")
        for n, why in r.items():
            self.assertIn("no picture from the phone", why, n)

    def test_system_ui(self):
        r = ps_functions(["Find-SystemUiFault"], [{"fn": "Find-SystemUiFault", "args": [t]} for t in (EVENTS, OTHER_ANR, UI_ANR, "")])
        self.assertEqual(r[:2], ["", ""], "another app that did not answer is no fault of the boot, even where its line names the system UI")
        self.assertIn("the system UI did not respond (am_anr com.android.systemui", r[2])
        self.assertIn("event log was not read", r[3])

    def test_a_good_boot_is_kept(self):
        r = boots(GOOD)
        self.assertTrue(r["ok"], r)
        self.assertEqual(r["did"], ["stop", "boot", "look", "screen"])
        self.assertGreaterEqual(r["slept"], 60 + 75, "the system UI's line came 72 s after the bad boot")

    def test_a_bad_boot_is_stopped_and_done_again(self):
        for bad, why in ((NO_PICTURE, "no picture from the phone"), (UI_HUNG, "the system UI did not respond")):
            r = boots(bad, GOOD)
            self.assertTrue(r["ok"], r)
            self.assertEqual([d for d in r["did"] if d != "look"], ["stop", "boot", "stop", "boot", "screen"])
            self.assertIn(why, r["note"])

    def test_three_bad_boots_end_as_a_named_failure(self):
        r = boots(UI_HUNG, NO_PICTURE, UI_HUNG)
        self.assertFalse(r["ok"], r)
        self.assertEqual(r["did"].count("boot"), 3, "booted again at most twice")
        self.assertEqual(r["note"], r["broken"])
        self.assertIn("no picture from the phone", r["note"])
        self.assertIn("the system UI did not respond", r["note"])

    def test_a_boot_that_fails_is_tried_twice_as_before(self):
        r = boots((1, b"", ""), (1, b"", ""))
        self.assertFalse(r["ok"], r)
        self.assertEqual(r["did"], ["stop", "boot", "boot"])

    def test_a_part_overlaps_the_wait(self):
        r = boots(GOOD, runs=[(0, 300)])
        self.assertTrue(r["ok"], r)
        self.assertEqual(r["did"], ["stop", "boot", "screen", "screen", "run", "look", "record"])
        self.assertEqual(r["slept"], 60, "no wait but the one before a boot")
        self.assertEqual([c for c, _ in r["lines"]], ["0"])

    def test_a_short_part_waits_the_rest(self):
        r = boots(GOOD, runs=[(0, 30)])
        self.assertTrue(r["ok"], r)
        self.assertEqual(r["slept"], 60 + 50)

    def test_a_part_on_a_bad_boot_is_run_again(self):
        import importlib.util
        spec = importlib.util.spec_from_file_location("sweep_summary", os.path.join(here, "sweep-summary.py"))
        summary = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(summary)
        for first in (0, 1):  # a green one too
            r = boots(EARLY, GOOD, runs=[(first, 300), (0, 300)])
            self.assertTrue(r["ok"], r)
            self.assertEqual([d for d in r["did"] if d != "screen"], ["stop", "boot", "run", "look", "stop", "boot", "look", "run"], "the second boot is waited for, and no time is recorded")
            self.assertEqual([c for c, _ in r["lines"]], ["emulator-gone", "0"])
            self.assertIn("the system UI did not respond (am_anr com.android.systemui, 72 s after the boot)", r["lines"][0][1])
            self.assertIn(f"the part's own result: {first}", r["lines"][0][1])
            why = summary.retry_reason(*r["asked"], [])
            self.assertTrue(why["line"].startswith("a bad boot of emulator-5640, seen while the part ran: the system UI"), why)

    def test_a_system_ui_line_after_the_80_s_is_no_boot_fault(self):
        r = boots(LATE, runs=[(1, 300)])
        self.assertEqual([c for c, _ in r["lines"]], ["1"], r)
        self.assertEqual(r["did"].count("boot"), 1)

    def test_three_bad_boots_with_a_part_between(self):
        for each in ((EARLY, EARLY, EARLY), (EARLY, NO_PICTURE, EARLY), (NO_PICTURE, EARLY, EARLY)):
            r = boots(*each, runs=[(0, 300)])
            self.assertFalse(r["ok"], r)
            self.assertEqual((r["did"].count("boot"), r["did"].count("run")), (3, 1), r)
            self.assertEqual([c for c, _ in r["lines"]], ["emulator-gone", "error"])
        r = boots(NO_PICTURE, NO_PICTURE, EARLY, runs=[(0, 300)])  # the third is waited for before any part
        self.assertEqual((r["did"].count("boot"), r["did"].count("run"), r["lines"][0][0]), (3, 0, "error"), r)

    def test_a_reboot_inside_the_part_looks_first(self):
        r = boots(EARLY, GOOD, GOOD, runs=[(0, 300, "reboot"), (0, 300)])
        self.assertTrue(r["ok"], r)
        did = [d for d in r["did"] if d != "screen"]
        self.assertEqual(did[:7], ["stop", "boot", "run", "look", "stop", "boot", "look"], "the log is read before the reboot takes it, and the new boot is waited for")
        self.assertEqual([c for c, _ in r["lines"]], ["emulator-gone", "0"])

    def test_a_lost_emulator_is_as_before(self):
        r = boots(EARLY, GOOD, runs=[(1, 300, "lost"), (0, 300)])
        self.assertTrue(r["ok"], r)
        self.assertIn("stopped while the part ran", r["lines"][0][1])
        self.assertEqual(r["did"].count("look"), 1, "no log of an emulator that is gone")

    def test_an_emulator_of_another_is_left(self):
        self.assertEqual(boots(own=False)["did"], [])

    def test_device_boot_checks_its_own_boot(self):
        with open(SWEEP, encoding="utf-8") as f:
            src = f.read()
        body = src[src.index("$booted = Part 'device-boot' {"):src.index("$deviceSkipNote = 'emulator did not boot'")]
        check = body.index("Test-Boot 'device-boot'")
        self.assertLess(body.index("return 'cap-refused'"), check)
        self.assertIn("Ensure-EmulatorBetween 'device-boot' -Retry $fault -Tries ($bootTries - 1) -Full", body[check:])
        self.assertIn("-Tries $Tries", src[src.index("function Ensure-EmulatorBetween("):src.index("function Answer-RebootRequest")])


class AreasPart(unittest.TestCase):  # T610 (2) and (3)
    def setUp(self):
        with open(SWEEP, encoding="utf-8") as f:
            self.src = f.read()

    def test_server_of_its_own_cut_off_from_the_map_host(self):
        [s] = ps_functions(["Get-AreasServer"], [{"fn": "Get-AreasServer", "args": [8988, "O/out", "O/sweep", "O/out/areas-cache"]}])
        self.assertEqual(s["argv"][:4], ["serve", "--live", "--port", "8988"])
        self.assertNotIn("--no-build-graphs", s["argv"], "such a server never says that a map's pieces are complete")
        self.assertTrue(s["argv"][s["argv"].index("--osm") + 1].endswith("rainier-outdoors.pmtiles"))
        self.assertTrue(s["argv"][s["argv"].index("--dem") + 1].endswith("rainier-dem.pmtiles"))
        opts = s["env"]["DEVTOOL_OPTS"]
        for k in ("https", "http"):
            self.assertIn(f"-D{k}.proxyHost=127.0.0.1 -D{k}.proxyPort=9", opts)
        hosts = next(o for o in opts.split('"') if o.startswith("-Dhttp.nonProxyHosts=")).split("=", 1)[1].split("|")
        with open(os.path.join(here, "areas-part.py"), encoding="utf-8") as f:
            head = f.read().split('"-Dhttp.nonProxyHosts=', 1)[1].split('"', 1)[0]
        self.assertEqual(hosts, head.split("|"), "as the head of areas-part.py says")
        self.assertFalse([h for h in hosts if "openfreemap" in h])
        self.assertNotEqual(s["env"]["DYSTOPO_SYNC_DB"], "")
        self.assertEqual(s["env"]["DYSTOPO_TILE_CACHE"], "O/out/areas-cache", "T621: not the shared one")
        self.assertEqual(s["env"]["DYSTOPO_CACHE"], "O/out/areas-cache", "T621: nor does it write source elevation into that")
        self.assertEqual(s["phone"], "http://10.0.2.2:8988")

    def test_a_set_that_is_absent_is_refused_with_the_command(self):  # T621
        with tempfile.TemporaryDirectory(prefix="t621-") as d:
            [a, b] = ps_functions(["Find-AreasCache"], [{"fn": "Find-AreasCache", "args": [[f"{d}/a", f"{d}/b"]]}, {"fn": "Find-AreasCache", "args": [[f"{d}/b", f"{d}/a"]]}])
            self.assertEqual([os.path.normpath(x) for x in (a, b)], [os.path.normpath(f"{d}/{x}/areas-cache") for x in "ab"])
            os.makedirs(f"{d}/b/areas-cache/openfreemap")
            with open(f"{d}/b/areas-cache/openfreemap/planet.json", "w", encoding="utf-8") as f:
                f.write("{}")
            [a] = ps_functions(["Find-AreasCache"], [{"fn": "Find-AreasCache", "args": [[f"{d}/a", f"{d}/b"]]}])
            self.assertEqual(os.path.normpath(a), os.path.normpath(f"{d}/b/areas-cache"))
        body = self.src[self.src.index("function Assert-AreasCache"):self.src.index("function Get-AreasServer")]
        self.assertIn("tools/areas-cache.py check --dir $dir", body)
        self.assertIn('throw "refused: $($set.why)"', body)

    def test_the_elevation_not_given_is_named(self):  # T621
        with tempfile.TemporaryDirectory(prefix="t621-") as d:
            def line(said):
                with open(f"{d}/python.ps1", "w", encoding="utf-8") as f:
                    f.write(f"'{json.dumps(said)}'")
                return ps_functions(["Complete-AreasElevation"], [{"fn": "Complete-AreasElevation", "args": [f"{d}/python.ps1", "O/set", 8988]}])[0]
            r = {"asked": 9, "rendered": 9, "notGiven": [], "notAsked": 0, "seconds": 4.5, "limitS": 900}
            self.assertEqual(line(r), "elevation: 9 tile(s) made in 4.5 s, 0 not given")
            self.assertEqual(line({**r, "rendered": 8, "notGiven": ["13/1/2"]}), "elevation: 8 tile(s) made in 4.5 s, 1 not given (13/1/2)")
            self.assertEqual(line({**r, "rendered": 2, "notGiven": [f"13/1/{y}" for y in range(7)], "notAsked": 3}),
                             "elevation: 2 tile(s) made in 4.5 s, 7 not given (13/1/0, 13/1/1, 13/1/2, 13/1/3, 13/1/4, ...), 3 of them not asked for: the limit of 900 s")

    def test_the_scenario_refuses_a_cache_that_is_not_a_set(self):  # T621: its server writes into the cache
        with tempfile.TemporaryDirectory(prefix="t621-") as d:
            for name in ("shared", "other"):
                os.makedirs(f"{d}/{name}/openfreemap")
                with open(f"{d}/{name}/openfreemap/planet.json", "w", encoding="utf-8") as f:
                    f.write('{"tiles": ["https://tiles.example/planet/v1/{z}/{x}/{y}.pbf"]}')
            for name, says in (("shared", "is the shared tile cache"), ("other", "was not made by tools/areas-cache.py"), ("absent", "there is no set of map tiles")):
                p = subprocess.run([PS, "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", os.path.join(here, "areas-scenario.ps1"), "-Serial", "none", "-Port", "1", "-NoBuild",
                                    "-Out", f"{d}/out", "-Cache", f"{d}/{name}", "-Python", sys.executable], capture_output=True, text=True, timeout=120, env={**os.environ, "DYSTOPO_CACHE": f"{d}/shared"})
                self.assertEqual(p.returncode, 1, (p.stdout, p.stderr))
                self.assertIn("refused: ", p.stdout)
                self.assertIn(says, " ".join(p.stdout.split()))
                self.assertEqual(os.listdir(f"{d}/out"), [], "no server was started")

    def test_the_scenario_starts_the_sweeps_server(self):  # T621
        with open(os.path.join(here, "areas-scenario.ps1"), encoding="utf-8") as f:
            text = f.read()
        for name in ("Get-AreasServer", "Find-AreasCache", "Assert-AreasCache", "Complete-AreasElevation", "Find-PiecesState", "Wait-MapPieces"):
            self.assertIn(f"'{name}'", text)
            self.assertIn(f"function {name}(", self.src)

    def test_dry_run_names_the_second_server_and_the_ceiling(self):
        f = FakeRepo()
        try:
            f.put(f.data, "rainier-dem.pmtiles", "rainier-outdoors.pmtiles")
            code, d, text = f.dry("-Only", "areas")
            self.assertEqual(code, 0, text)
            [s] = [x for x in d["servers"] if x["name"] == "areas-server"]
            self.assertEqual((s["port"], s["run"]), (8988, True))
            self.assertIn("serve --live --port 8988", s["command"])
            self.assertIn("proxyPort=9", s["env"]["DEVTOOL_OPTS"])
            c = d["areasCeiling"]
            self.assertEqual(c["sumS"], sum(x["s"] for x in c["steps"]))
            self.assertGreaterEqual(c["ceilingS"], 1.5 * c["sumS"])
            self.assertLess(c["ceilingS"], 1.5 * c["sumS"] + 100)
            self.assertEqual({x["name"]: x["run"] for x in f.dry("-Only", "areas", "-DeviceServer", "direct")[1]["servers"]}["areas-server"], False)
            self.assertFalse([x for x in f.dry("-Only", "check")[1]["servers"] if x["run"]])
        finally:
            f.close()

    def test_every_step_has_its_time(self):
        import re
        with open(os.path.join(here, "areas-part.py"), encoding="utf-8") as f:
            steps = re.search(r"^STEPS = \{(.*?)^\}|^STEPS = \{(.*?)\}", f.read(), re.S | re.M)
        names = set(re.findall(r'"([a-z-]+)":', steps.group(0)))
        self.assertGreater(len(names), 20)
        table = self.src[self.src.index("$areasSteps = "):self.src.index("# end T610 areas")]
        known = set(re.findall(r"^ +'([a-z -]+)' = ", table, re.M)) | set(re.findall(r"'([a-z-]+)'", table[table.index("$areasNotRun = "):].split(")")[0]))
        self.assertEqual(names - known, set(), "a new step of areas-part.py needs its seconds in $areasSteps (or a place in $areasNotRun)")
        self.assertTrue({"server-pieces", "edit-shape", "list-states"} <= known, "steps of T583a, T575 and T576")
        self.assertEqual(known - names, {"server and setup"}, "a row whose step is gone")

    def test_part_refuses_an_install_that_is_not_of_this_commit(self):
        start = self.src[self.src.index("function Start-AreasServer"):self.src.index("$null = Part 'areas' {")]
        self.assertLess(start.index('if (-not $script:devtoolBuilt) { throw "refused: '), start.index("Start-Server 'areas-server'"))
        self.assertLess(start.index("Assert-AreasCache $py $areasCache"), start.index("Start-Server 'areas-server'"), "T621")
        self.assertLess(start.index("Start-Server 'areas-server'"), start.index("/version"))
        self.assertLess(start.index("/version"), start.index("Wait-MapPieces"))
        self.assertLess(start.index("Wait-MapPieces"), start.index("Complete-AreasElevation $py $areasCache"), "T621")
        part = self.src[self.src.index("$null = Part 'areas' {"):self.src.index("# end T571\n        Stop-Server 'device-server'")]
        self.assertLess(part.index("$as = Start-AreasServer"), part.index("tools/areas-part.py"))
        self.assertIn("'--server', $as.phone", part)
        self.assertIn("finally { Stop-Server 'areas-server' }", part)
        install = self.src[self.src.index("if ($needDevtool) {"):]
        self.assertIn("else { $script:devtoolBuilt = $meta.commit }", install[:install.index("# T436")])
        self.assertIn("'areas-server' = $BasePort + 8", self.src)
        self.assertRegex(self.src, r"'areas-server' = \$\(if \(\$DeviceServer -eq 'live'\) \{ @\('areas'\) \}")

    def test_pieces_complete(self):
        def st(**k):
            return json.dumps({"pieces": {"enabled": True, "packs": [{"vector": "other.pmtiles", "complete": True}, {"vector": "rainier-outdoors.pmtiles", "pieces": 4, **k}]}})
        r = ps_functions(["Find-PiecesState"], [{"fn": "Find-PiecesState", "args": [t, "rainier-outdoors.pmtiles"]} for t in
                                                (st(complete=True), st(complete=False), json.dumps({"pieces": {"enabled": True, "packs": []}}), json.dumps({"graphs": 1}), "")])
        self.assertEqual(r, ["complete", "building", "building", "none", "building"])


if __name__ == "__main__":
    if not PS:
        print("skipped: needs Windows PowerShell (powershell) to run tools/sweep.ps1")
        sys.exit(0)
    unittest.main()
