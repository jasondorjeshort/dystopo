"""T492: the emulator guard's stop decision (tools/android-emu-guard.ps1 -Decide), offline: no emulator, lock or adb.

The guard stops its emulator on the host's headroom (free RAM or commit headroom under the floor for its seconds, the
larger of two guarded emulators first) and past a backstop on its private bytes scaled to the PC's RAM; the emulator's
own size below the backstop is no stop. Each case writes the figures to a file and reads the decision back.

    python -I tools/test_android_emu_guard.py
"""
import json
import os
import shutil
import subprocess
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
GUARD = os.path.join(HERE, "android-emu-guard.ps1")
PS = shutil.which("powershell") or shutil.which("powershell.exe")

BASE = {"privGB": 5.0, "freeGB": 20.0, "commitGB": 200.0, "floorGB": 4, "limitGB": 0, "physicalGB": 48.0,
        "underSeconds": None, "floorSeconds": 30, "others": []}


def decide(tmp, **over):
    figures = {**BASE, **over}
    path = os.path.join(tmp, "decide.json")
    with open(path, "w", encoding="utf-8") as fh:
        json.dump(figures, fh)
    p = subprocess.run([PS, "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-File", GUARD, "-Decide", path],
                       capture_output=True, text=True, timeout=120)
    assert p.returncode == 0, (p.returncode, p.stdout, p.stderr)
    return json.loads(p.stdout.strip().splitlines()[-1])


def main():
    if not PS:
        print("test_android_emu_guard: skipped (no Windows PowerShell to run tools/android-emu-guard.ps1)")
        return 0
    tmp = tempfile.mkdtemp(prefix="t492-guard-")
    try:
        # The size alone is no stop: 13 GB private with the PC's room (the old fixed 12 GB limit stopped it).
        d = decide(tmp, privGB=13.0)
        assert d["action"] == "none" and d["backstopGB"] == 22, d

        # The backstop by RAM: half of what the floor leaves, never under 8; -LimitGB (policy or a boot's) wins.
        assert decide(tmp, physicalGB=48.0)["backstopGB"] == 22, "48 GB"
        assert decide(tmp, physicalGB=128.0)["backstopGB"] == 62, "128 GB"
        assert decide(tmp, physicalGB=16.0)["backstopGB"] == 8, "16 GB: the floor of 8"
        assert decide(tmp, physicalGB=48.0, limitGB=10)["backstopGB"] == 10, "given"
        d = decide(tmp, privGB=22.5)
        assert d["action"] == "stop" and "over the backstop 22 GB" in d["reason"], d  # at once: no seconds under a floor
        d = decide(tmp, privGB=10.5, limitGB=10)
        assert d["action"] == "stop" and "backstop 10 GB" in d["reason"], d

        # Free RAM under the floor: a wait first, then the stop.
        d = decide(tmp, freeGB=3.5, underSeconds=0)
        assert d["action"] == "wait" and d["reason"].startswith("free RAM under the floor"), d
        d = decide(tmp, freeGB=3.5, underSeconds=29.9)
        assert d["action"] == "wait", d
        d = decide(tmp, freeGB=3.5, underSeconds=30)
        assert d["action"] == "stop" and "free RAM under the floor 4 GB for 30 s" in d["reason"], d
        assert "free RAM 3.5 GB" in d["reason"] and "commit headroom 200.0 GB" in d["reason"], d

        # Commit headroom under the floor with free RAM to spare (the paging file nearly full): stops as well.
        d = decide(tmp, freeGB=20.0, commitGB=3.0, underSeconds=45)
        assert d["action"] == "stop" and d["reason"].startswith("commit headroom under the floor"), d
        d = decide(tmp, freeGB=3.0, commitGB=3.0, underSeconds=45)
        assert d["reason"].startswith("free RAM and commit headroom under the floor"), d
        # Counters not read: the floor is on free RAM alone.
        d = decide(tmp, commitGB=None)
        assert d["action"] == "none", d
        d = decide(tmp, freeGB=3.0, commitGB=None, underSeconds=45)
        assert d["action"] == "stop" and "commit headroom not read" in d["reason"], d

        # Two emulators: the smaller defers to the larger, which stops; equal sizes do not defer (each would wait on
        # the other), and an emulator with no other stops.
        two = [{"serial": "emulator-5662", "privGB": 9.0}]
        d = decide(tmp, privGB=6.0, freeGB=3.0, underSeconds=40, others=two)
        assert d["action"] == "defer" and d["deferTo"] == "emulator-5662" and "holds more (9.0 GB)" in d["reason"], d
        d = decide(tmp, privGB=9.5, freeGB=3.0, underSeconds=40, others=[{"serial": "emulator-5660", "privGB": 6.0}])
        assert d["action"] == "stop" and "the largest guarded emulator" in d["reason"], d
        d = decide(tmp, privGB=9.0, freeGB=3.0, underSeconds=40, others=two)
        assert d["action"] == "stop", d
        three = two + [{"serial": "emulator-5664", "privGB": 11.0}]
        d = decide(tmp, privGB=6.0, freeGB=3.0, underSeconds=40, others=three)
        assert d["action"] == "defer" and d["deferTo"] == "emulator-5664", d  # the largest of the others
        # Over the floor, a larger other changes nothing.
        d = decide(tmp, privGB=6.0, others=two)
        assert d["action"] == "none", d
    finally:
        shutil.rmtree(tmp, ignore_errors=True)

    # android-emu.ps1 starts the guard with the floor and the backstop (0: scaled), never a fixed private limit of its own.
    with open(os.path.join(HERE, "android-emu.ps1"), encoding="utf-8") as fh:
        emu = fh.read()
    assert "-LimitGB $($pol.LimitGB) -FloorGB $($pol.FloorGB)" in emu
    assert "$limit = 0.0" in emu, "android-emu.ps1's default backstop is the guard's scaled one"
    print("test_android_emu_guard: ok")
    return 0


if __name__ == "__main__":
    sys.exit(main())
