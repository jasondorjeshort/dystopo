"""T550: the PC-load launch gate (tools/pc-load.ps1 -Gate -Samples <file>), offline: it judges recorded sample files and
reads no counter and no process.

The gate launches when the window's minimum available RAM less the lane's cost stays over the line, the window's
highest pages input/s stays at or under the limit and the processor queue stays under the thread count; otherwise it
holds and says why. Each case writes a sample file in the -Watch format and reads the verdict back.

    python -I tools/test_pc_load.py
"""
import datetime
import json
import os
import shutil
import subprocess
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
SCRIPT = os.path.join(HERE, "pc-load.ps1")
PS = shutil.which("powershell") or shutil.which("powershell.exe")

KEYS = ["verdict", "reasons", "costGB", "lineGB", "availableAfterGB", "window", "minAvailableGB", "minAvailableAt",
        "maxPagesInPerSec", "maxPagesInAt", "pagesInSustained", "pagesInSustainedAt", "pagesInSeconds", "pagesInLimit", "cpuPct", "queue", "minCommitHeadroomGB", "laneAddsGB"]
T0 = datetime.datetime(2026, 12, 20, 6, 0, 0)


def sample(i, avail=20000, pages_in=10.0, cpu=20.0, queue=0, step=5):
    t = T0 + datetime.timedelta(seconds=i * step)
    return {"t": t.strftime("%Y-%m-%dT%H:%M:%SZ"), "availMB": avail, "commitMB": 50000, "commitLimitMB": 315000,
            "pagesIn": pages_in, "pagesOut": 0, "cpuPct": cpu, "queue": queue,
            "procs": [{"pid": 100, "kind": "qemu", "role": "emulator-5600 sweep", "wsMB": 7000, "privMB": 8800}]}


def quiet(n=120, **over):
    return [sample(i, **over) for i in range(n)]  # ten minutes at 5 s


def gate(tmp, samples, *args):
    path = os.path.join(tmp, "samples.jsonl")
    with open(path, "w", encoding="utf-8", newline="\n") as fh:
        for s in samples:
            fh.write(json.dumps(s) + "\n")
        fh.write('{"t":"2026-12-20T06:\n')  # a line torn by a write in progress is skipped
    cmd = [PS, "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-File", SCRIPT, "-Gate", "-Samples", path,
           "-Threads", "24", *args]
    p = subprocess.run(cmd, capture_output=True, text=True, timeout=120)
    assert p.returncode == 0, (p.returncode, p.stdout, p.stderr)
    lines = [ln for ln in p.stdout.splitlines() if ln.strip()]
    assert len(lines) == 1, ("one JSON object, one line", p.stdout)
    return json.loads(lines[0])


def main():
    if not PS:
        print("test_pc_load: skipped (no Windows PowerShell to run tools/pc-load.ps1)")
        return 0
    tmp = tempfile.mkdtemp(prefix="t550-pc-load-")
    try:
        # A quiet window launches; the JSON shape is fixed.
        d = gate(tmp, quiet(), "-CostGB", "5")
        assert d["verdict"] == "launch", d
        assert list(d.keys()) == KEYS, list(d.keys())
        assert d["window"]["source"] == "file" and d["window"]["samples"] == 120, d["window"]
        assert set(d["window"].keys()) == {"source", "minutes", "samples", "from", "to"}, d["window"]
        assert set(d["cpuPct"].keys()) == {"avg", "max"} and d["queue"] == {"max": 0, "threads": 24}, d
        assert d["minAvailableGB"] == 19.5 and d["availableAfterGB"] == 14.5 and d["costGB"] == 5, d
        assert d["lineGB"] == 6 and len(d["reasons"]) == 1, d

        # The window's minimum less the cost falls under the line: one dip to 10 GB holds a 5 GB lane.
        s = quiet()
        s[60]["availMB"] = 10240
        d = gate(tmp, s, "-CostGB", "5")
        assert d["verdict"] == "hold" and "not over the 6 GB line" in d["reasons"][0], d
        assert d["minAvailableGB"] == 10 and d["minAvailableAt"] == s[60]["t"], d
        # ... and launches a 3 GB lane (10 - 3 = 7, over 6).
        assert gate(tmp, s, "-CostGB", "3")["verdict"] == "launch"

        # A paging burst holds, even with RAM to spare: a minute over the limit.
        s = quiet()
        for i in range(90, 102):
            s[i]["pagesIn"] = 4000.0
        d = gate(tmp, s, "-CostGB", "5")
        assert d["verdict"] == "hold" and "paging in" in d["reasons"][0], d
        assert d["pagesInSustained"] == 4000 and d["pagesInSustainedAt"] == s[101]["t"], d
        assert d["maxPagesInPerSec"] == 4000 and d["maxPagesInAt"] == s[90]["t"], d
        # One read of thousands (an emulator boot reading its image) does not; nor does half a minute of it.
        s = quiet()
        s[100]["pagesIn"] = 6000.0
        d = gate(tmp, s, "-CostGB", "5")
        assert d["verdict"] == "launch" and d["maxPagesInPerSec"] == 6000, d
        s = quiet()
        for i in range(90, 96):
            s[i]["pagesIn"] = 1800.0
        assert gate(tmp, s, "-CostGB", "5")["verdict"] == "launch"

        # The processor queue at the thread count holds.
        s = quiet()
        s[10]["queue"] = 24
        d = gate(tmp, s, "-CostGB", "5")
        assert d["verdict"] == "hold" and "processor queue reached 24" in d["reasons"][0], d

        # Two reasons at once are both named.
        s = quiet()
        s[5]["availMB"] = 8000
        for i in range(6, 18):
            s[i]["pagesIn"] = 5000.0
        d = gate(tmp, s, "-CostGB", "5")
        assert d["verdict"] == "hold" and len(d["reasons"]) == 2, d

        # Only the last -WindowMinutes count: a dip fifteen minutes before the end is past.
        s = [sample(i) for i in range(300)]  # 25 minutes
        s[60]["availMB"] = 4000
        assert gate(tmp, s, "-CostGB", "5")["verdict"] == "launch"
        d = gate(tmp, s, "-CostGB", "5", "-WindowMinutes", "25")
        assert d["verdict"] == "hold" and d["minAvailableGB"] == 3.9, d
        # -Now ends the window earlier, over the dip.
        d = gate(tmp, s, "-CostGB", "5", "-Now", s[100]["t"])
        assert d["verdict"] == "hold" and d["window"]["to"] == s[100]["t"], d
    finally:
        shutil.rmtree(tmp, ignore_errors=True)
    print("test_pc_load: ok")
    return 0


if __name__ == "__main__":
    sys.exit(main())
