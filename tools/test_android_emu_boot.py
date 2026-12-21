"""T558: tools/android-emu.ps1's boot decisions (-DecideBoot), offline: no emulator, lock, adb or process touched.

The watchdog (hung, progressing, adb `device` with no log line, slow growth not called hung), the netsimd rule (a live
lock, an adb `offline` serial and an unlocked qemu process each block the reset; none allows it; a wrong image and a PID
started after netsim.ini are left alone) and what a failed boot stops and does next (hung, timed out, exited before
booting; by the lock's PIDs after their image is checked, by the boot's own tree when the lock recorded none). Each case
writes the figures to a file and reads the decision back, as tools/test_android_emu_guard.py does for the guard.

    python -I tools/test_android_emu_boot.py
"""
import json
import os
import shutil
import subprocess
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
SCRIPT = os.path.join(HERE, "android-emu.ps1")
PS = shutil.which("powershell") or shutil.which("powershell.exe")
SDK_NETSIMD = r"<sdk>\emulator\netsimd.exe"
CALLS = [0]


def decide(tmp, figures):
    CALLS[0] += 1
    path = os.path.join(tmp, "decide.json")
    with open(path, "w", encoding="utf-8") as fh:
        json.dump(figures, fh)
    p = subprocess.run([PS, "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-File", SCRIPT, "-DecideBoot", path],
                       capture_output=True, text=True, timeout=120)
    assert p.returncode == 0, (p.returncode, p.stdout, p.stderr)
    return json.loads(p.stdout.strip().splitlines()[-1])


def watchdog(tmp, **over):
    base = {"kind": "watchdog", "elapsedS": 180, "monitoringLine": False, "adbEverDevice": False, "privFirstGB": 3.6, "privNowGB": 3.6}
    return decide(tmp, {**base, **over})


def netsim(tmp, **over):
    base = {"kind": "netsim", "otherLocks": [], "adb": {}, "emuProcs": [], "sdkNetsimd": SDK_NETSIMD,
            "netsimd": {"pid": 62480, "path": SDK_NETSIMD.upper(), "startedAt": "2026-12-20T21:03:50Z", "iniWrittenAt": "2026-12-20T21:03:51Z"}}
    return decide(tmp, {**base, **over})


def failure(tmp, **over):
    base = {"kind": "failure", "failure": "hung", "attempt": 1, "netsim": "none",
            "lock": {"pid": 62556, "emulatorPid": 61000},
            "images": {"62556": "qemu-system-x86_64-headless.exe", "61000": "emulator.exe"},
            "tree": [{"pid": 61000, "image": "emulator.exe"}, {"pid": 62556, "image": "qemu-system-x86_64-headless.exe"}]}
    return decide(tmp, {**base, **over})


def main():
    if not PS:
        print("test_android_emu_boot: skipped (no Windows PowerShell to run tools/android-emu.ps1)")
        return 0
    tmp = tempfile.mkdtemp(prefix="t558-boot-")
    try:
        # --- the watchdog: hung only when all three signs are missing at -BootHangSeconds (180 by default).
        d = watchdog(tmp)
        assert d["verdict"] == "hung", d
        assert "Monitoring duration of emulator setup" in d["reason"] and "adb never listed it as device" in d["reason"], d
        assert watchdog(tmp, elapsedS=179)["verdict"] == "waiting"
        assert watchdog(tmp, privFirstGB=None, privNowGB=None)["verdict"] == "hung", "no qemu seen: no growth"
        # progressing: the log line seen (a healthy boot prints it within seconds of its one netsim startup)
        d = watchdog(tmp, monitoringLine=True)
        assert d["verdict"] == "progressing" and "Monitoring duration" in d["reason"], d
        # adb lists it as device with no log line: not hung
        d = watchdog(tmp, adbEverDevice=True, elapsedS=600)
        assert d["verdict"] == "progressing" and "adb listed it as device" in d["reason"], d
        # growth: a slow boot that grew 0.35 GB is not hung; 0.25 GB (and a healthy boot's 3.6 GB at 2 s alone) is
        d = watchdog(tmp, privNowGB=3.95)
        assert d["verdict"] == "progressing" and "private bytes grew" in d["reason"], d
        assert watchdog(tmp, privNowGB=3.85)["verdict"] == "hung"
        # the thresholds are parameters
        assert watchdog(tmp, elapsedS=100, hangS=90)["verdict"] == "hung"
        assert watchdog(tmp, privNowGB=3.85, growthGB=0.2)["verdict"] == "progressing"

        # --- the netsimd rule
        d = netsim(tmp)
        assert d["action"] == "reset" and "netsimd pid 62480" in d["reason"], d
        lock = [{"serial": "emulator-5604", "avd": "dystopo35-T530v", "owner": "T530v", "booting": False}]
        d = netsim(tmp, otherLocks=lock)
        assert d["action"] == "refuse" and "emulator-5604 (dystopo35-T530v, owner T530v)" in d["reason"], d
        assert "started 2026-12-20" in d["reason"], d  # the line names netsimd's PID and start time
        booting = [{"serial": "emulator-5620", "avd": "dystopo35-T537", "owner": "T537", "booting": True}]
        d = netsim(tmp, otherLocks=booting)
        assert d["action"] == "refuse" and "booting" in d["reason"], d
        d = netsim(tmp, adb={"emulator-5620": "offline"})
        assert d["action"] == "refuse" and "emulator-5620 (adb: offline)" in d["reason"], d
        d = netsim(tmp, emuProcs=[{"pid": 4242, "image": "qemu-system-x86_64-headless.exe"}])
        assert d["action"] == "refuse" and "pid 4242 (qemu-system-x86_64-headless.exe)" in d["reason"], d
        # a locked serial that adb lists is named once
        d = netsim(tmp, otherLocks=lock, adb={"emulator-5604": "device"})
        assert d["blockers"] == ["emulator-5604 (dystopo35-T530v, owner T530v)"], d
        # nothing to reset
        assert netsim(tmp, netsimd=None)["action"] == "none"
        # a wrong image: the PID in netsim.ini now runs something else; left alone even with no emulator
        d = netsim(tmp, netsimd={"pid": 62480, "path": r"C:\Windows\notepad.exe", "startedAt": "2026-12-20T21:03:50Z", "iniWrittenAt": "2026-12-20T21:03:51Z"})
        assert d["action"] == "none" and "left alone" in d["reason"], d
        # a PID reused after the ini was written: left alone
        d = netsim(tmp, netsimd={"pid": 62480, "path": SDK_NETSIMD, "startedAt": "2026-12-21T07:00:00Z", "iniWrittenAt": "2026-12-20T21:03:51Z"})
        assert d["action"] == "none" and "started after netsim.ini" in d["reason"], d

        # --- a failed boot: the three paths, by the lock's PIDs (qemu first) and what comes next
        for kind in ("hung", "timeout", "exited"):
            d = failure(tmp, failure=kind)
            assert d["stop"] == [62556, 61000] and d["source"] == "lock" and d["next"] == "retry", (kind, d)
            d = failure(tmp, failure=kind, attempt=2)
            assert (d["next"], d["code"]) == (("exit", 5) if kind == "hung" else ("fail", 1)), (kind, d)
        # hung with the reset refused: exit 5 with the rule's line (a retry would meet the same daemon)
        d = failure(tmp, failure="hung", netsim="refuse")
        assert d["next"] == "exit" and d["code"] == 5, d
        # timed out or exited with the reset refused: still the one retry (the cause may be another)
        assert failure(tmp, failure="exited", netsim="refuse")["next"] == "retry"
        assert failure(tmp, failure="timeout", netsim="refuse")["next"] == "retry"
        # a lock PID reused by another program is left; a gone one too
        d = failure(tmp, images={"62556": "chrome.exe", "61000": ""})
        assert d["stop"] == [] and sorted(d["left"]) == [61000, 62556], d
        # no PID recorded (the qemu never listened on the console): the boot's own tree, emulator images only
        d = failure(tmp, failure="exited", lock={"pid": None, "emulatorPid": None},
                    tree=[{"pid": 700, "image": "emulator.exe"}, {"pid": 701, "image": "qemu-system-x86_64-headless.exe"},
                          {"pid": 702, "image": "crashpad_handler.exe"}])
        assert d["source"] == "tree" and d["stop"] == [701, 700] and d["left"] == [702], d
    finally:
        shutil.rmtree(tmp, ignore_errors=True)

    # The source: the netsimd rule runs inside the lock mutex after the own lock is written, and the decide mode exits before
    # anything that boots.
    with open(SCRIPT, encoding="utf-8") as fh:
        src = fh.read()
    lock_fn = src[src.index("function Get-EmulatorLock"):src.index("function Wait-EmulatorLock")]
    assert lock_fn.index("Write-EmuLock $file @{ serial") < lock_fn.index("Invoke-NetsimRule") < lock_fn.index("$mutex.ReleaseMutex()")
    decide_exit = src.index("exit 0", src.index("if ($DecideBoot) {"))
    for later in ("Start-Detached $emulator $emuArgs", "Stop-Process -Id $id -Force", "create avd -n"):
        assert src.index(later) > decide_exit, later
    assert "Stop-Process -Name" not in src and "taskkill /im" not in src.lower(), "never by name"
    assert "-Name netsimd" not in src, "netsimd is stopped by its PID, never by name"
    print(f"test_android_emu_boot: ok ({CALLS[0]} decisions)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
