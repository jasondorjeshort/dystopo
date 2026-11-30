"""T402: tools/sweep-lanes.ps1's plan and sweep.ps1's laned inputs, offline (no build, no device).

-ListLanes splits sweep.ps1 -ListParts' default parts into the debug, release and jvm lanes: every default part but the
phone's in exactly one lane, bothunits and startup in the debug lane (the solo window), distinct consoles and ports, -Skip
honoured, an unknown part refused. sweep.ps1 refuses -BuildOnly with a draft or -Prebuilt, and a -Prebuilt folder with no
prebuilt.json, before any sweep folder is made. The merge itself is tested in tools/test_sweep_summary.py. Skipped (exit 0,
said on stdout) where Windows PowerShell is missing.
"""
import json
import os
import shutil
import subprocess
import sys
import tempfile
import unittest

here = os.path.dirname(os.path.abspath(__file__))
repo = os.path.dirname(here)


def ps(script, *args, timeout=300):
    p = subprocess.run(["powershell", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", os.path.join(here, script), *args],
                       capture_output=True, text=True, timeout=timeout, cwd=repo)
    return p.returncode, p.stdout, " ".join((p.stdout + p.stderr).split())


class Lanes(unittest.TestCase):
    def test_plan(self):
        code, out, _ = ps("sweep.ps1", "-ListParts")
        self.assertEqual(code, 0)
        parts = json.loads(out)["parts"]
        code, out, text = ps("sweep-lanes.ps1", "-ListLanes")
        self.assertEqual(code, 0, text)
        plan = json.loads(out)
        lanes = {x["name"]: x for x in plan["lanes"]}
        self.assertEqual(list(lanes), ["debug", "release", "jvm"])
        default = [p["name"] for p in parts if p["default"] and not p.get("phone")]
        placed = [n for x in plan["lanes"] for n in x["parts"]]
        self.assertEqual(sorted(placed), sorted(default))  # each default part in one lane, none twice, no opt-in part
        by = {p["name"]: p for p in parts}
        self.assertTrue(all(by[n]["device"] and by[n]["build"] == "debug" for n in lanes["debug"]["parts"]))
        self.assertTrue(all(by[n]["device"] and by[n]["build"] == "release" for n in lanes["release"]["parts"]))
        self.assertTrue(all(not by[n]["device"] for n in lanes["jvm"]["parts"]))
        self.assertEqual(plan["solo"], ["bothunits", "startup"])
        self.assertIn("device-boot", lanes["debug"]["parts"])
        self.assertNotEqual(lanes["debug"]["emuPort"], lanes["release"]["emuPort"])
        bases = [x["basePort"] for x in plan["lanes"]]
        self.assertTrue(all(abs(a - b) >= 10 for i, a in enumerate(bases) for b in bases[i + 1:]), bases)  # each lane uses base..base+7
        self.assertNotEqual(lanes["debug"]["avd"], lanes["release"]["avd"])
        code, out, text = ps("sweep-lanes.ps1", "-ListLanes", "-Skip", "a11y,update")
        self.assertEqual(code, 0, text)
        placed = [n for x in json.loads(out)["lanes"] for n in x["parts"]]
        self.assertNotIn("a11y", placed)
        self.assertNotIn("update", placed)
        code, _, text = ps("sweep-lanes.ps1", "-ListLanes", "-Skip", "nosuchpart")
        self.assertNotEqual(code, 0)
        self.assertIn("unknown part", text)

    def test_refusals(self):
        tmp = tempfile.mkdtemp(prefix="sweep-lanes-")
        try:
            apk = os.path.join(tmp, "x.apk")
            open(apk, "wb").close()
            o = os.path.join("out", f"test-sweep-lanes-{os.getpid()}")
            code, _, text = ps("sweep.ps1", "-BuildOnly", "-Apk", apk, "-Out", o)
            self.assertNotEqual(code, 0)
            self.assertIn("-BuildOnly builds the tree", text)
            code, _, text = ps("sweep.ps1", "-Prebuilt", tmp, "-NoDevice", "-Only", "notices", "-Out", o)
            self.assertNotEqual(code, 0)
            self.assertIn("no prebuilt.json", text)
            self.assertFalse(os.path.exists(os.path.join(repo, o)))  # refused before any sweep folder
        finally:
            shutil.rmtree(tmp, ignore_errors=True)


if __name__ == "__main__":
    if not shutil.which("powershell"):
        print("test_sweep_lanes: skipped (no Windows PowerShell)")
        sys.exit(0)
    r = unittest.main(exit=False, verbosity=1).result
    print("test_sweep_lanes: ok" if r.wasSuccessful() else "test_sweep_lanes: FAILED")
    sys.exit(0 if r.wasSuccessful() else 1)
