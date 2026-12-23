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


if __name__ == "__main__":
    if not PS:
        print("skipped: needs Windows PowerShell (powershell) to run tools/sweep.ps1")
        sys.exit(0)
    unittest.main()
