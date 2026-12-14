"""T492: the sweep's emulator rebooted at a step boundary inside a part, when it is past the sweep's reboot line.

The emulator's host process grows about 0.33 GB per app cold start and nothing gives it back but a reboot (finding
docs/findings/2026-11-05-emulator-private-bytes-grow-per-cold-launch.md); `features` from `search-tiles` on and
`two-maps` grow past a fresh boot's room within one part. So before a step that starts the app's process (a cold start
of its own, which leans on no process an earlier step left), a part asks here whether to reboot:

- tools/sweep.ps1 sets DYSTOPO_EMU_REBOOT for its parts, a JSON object: `serial` (its own emulator), `lineGB` (its
  -EmuRebootGB), `lockFile` (the emulator's lock, with the qemu PID), `request` and `done` (two files in its device
  folder) and `timeoutS`. Without it (a part run by hand, a task's own run, another serial) nothing happens.
- `decide` reads the qemu process's private bytes from the PID in the lock, checked to run an emulator image; at or under
  the line, or unreadable, there is no reboot. Past it the part writes `request` ({id, step, reason, privateGb}) and waits
  for `done` with the same id: the sweep, which watches the part in 2 s slices, reboots its emulator the way it does
  between parts (stopped, 60 s, booted again with -BootOnly: the guest's disk, the installed builds and their data stay;
  no snapshot, which leaves 0.3 to 0.8 GB and undoes the disk), waits until the guest has been up 75 s (the app's 60 s
  timers count from its boot), moves the part's ceiling on by the reboot's time, puts
  the reboot's line on the part's steps.tsv line and in device\\emu-reboots.log, and answers {id, ok, rebooted, note}.
- The caller then brings back what the reboot took: the app processes that ran (the one in front last) and the last
  fix the part sent (android-ui.py's Run.step; two-maps-part.py restarts its build).

Pure helpers (`config`, `decide`) and the wait (`ask`, its clock and sleep injectable) are tested offline in
tools/test_android_ui.py's T492 block.
"""
import json
import os
import time

ENV = "DYSTOPO_EMU_REBOOT"
GB = float(1 << 30)


def config(environ=None):
    """The sweep's reboot settings from DYSTOPO_EMU_REBOOT, or None (unset, unreadable or incomplete)."""
    raw = (os.environ if environ is None else environ).get(ENV)
    if not raw:
        return None
    try:
        cfg = json.loads(raw)
    except ValueError:
        return None
    if not isinstance(cfg, dict) or not all(cfg.get(k) for k in ("serial", "lineGB", "lockFile", "request", "done")):
        return None
    return cfg


def private_bytes(pid):
    """A process's private bytes (PROCESS_MEMORY_COUNTERS_EX.PrivateUsage, the figure the guard and the sweep read as
    PrivateMemorySize64) and its image's file name; (None, None) off Windows or when it cannot be read."""
    if os.name != "nt" or not pid:
        return None, None
    import ctypes
    from ctypes import wintypes

    class Counters(ctypes.Structure):
        _fields_ = [("cb", wintypes.DWORD), ("PageFaultCount", wintypes.DWORD)] + [(n, ctypes.c_size_t) for n in (
            "PeakWorkingSetSize", "WorkingSetSize", "QuotaPeakPagedPoolUsage", "QuotaPagedPoolUsage", "QuotaPeakNonPagedPoolUsage",
            "QuotaNonPagedPoolUsage", "PagefileUsage", "PeakPagefileUsage", "PrivateUsage")]
    k32 = ctypes.WinDLL("kernel32", use_last_error=True)
    k32.OpenProcess.restype = wintypes.HANDLE
    h = k32.OpenProcess(0x1000, False, int(pid))  # PROCESS_QUERY_LIMITED_INFORMATION
    if not h:
        return None, None
    try:
        c = Counters()
        c.cb = ctypes.sizeof(c)
        if not ctypes.WinDLL("psapi").GetProcessMemoryInfo(wintypes.HANDLE(h), ctypes.byref(c), c.cb):
            return None, None
        buf = ctypes.create_unicode_buffer(1024)
        size = wintypes.DWORD(len(buf))
        image = os.path.basename(buf.value) if k32.QueryFullProcessImageNameW(wintypes.HANDLE(h), 0, buf, ctypes.byref(size)) else None
        return int(c.PrivateUsage), image
    finally:
        k32.CloseHandle(wintypes.HANDLE(h))


def emulator_private_gb(cfg, serial, read=private_bytes):
    """The private GB of the qemu process in the lock of `serial`, or None (no lock, another serial, no PID, a PID that
    no longer runs an emulator image)."""
    try:
        with open(cfg["lockFile"], encoding="utf-8-sig") as fh:
            lock = json.load(fh)
    except (OSError, ValueError, KeyError, TypeError):
        return None
    if not isinstance(lock, dict) or lock.get("serial") != serial or not lock.get("pid"):
        return None
    b, image = read(lock["pid"])
    name = (image or "").lower()
    if b is None or not (name.startswith("qemu-system-") or name.startswith("emulator")):
        return None
    return b / GB


def decide(cfg, serial, private_gb):
    """Why to reboot before the next step, or None: no settings, another serial, no reading, or at or under the line."""
    if not cfg or serial != cfg.get("serial") or private_gb is None:
        return None
    line = float(cfg["lineGB"])
    if private_gb <= line:
        return None
    return f"private {private_gb:.2f} GB over the reboot line {line:g} GB"


def ask(cfg, step, reason, private_gb, clock=time.time, sleep=time.sleep, poll_s=1.0):
    """Asks the sweep for the reboot and waits for its answer: {ok, rebooted, note, seconds}. A sweep that does not answer
    within timeoutS (an older sweep, or none) reads as no reboot, ok, with a note saying so."""
    t0 = clock()
    rid = f"{os.getpid()}-{int(t0 * 1000)}"
    try:
        os.remove(cfg["done"])  # an answer to an earlier request is never this one's
    except OSError:
        pass
    tmp = cfg["request"] + ".tmp"
    with open(tmp, "w", encoding="utf-8") as fh:
        json.dump({"id": rid, "step": step, "reason": reason, "privateGb": round(private_gb, 2)}, fh)
    os.replace(tmp, cfg["request"])
    limit = float(cfg.get("timeoutS") or 3600)
    while clock() - t0 < limit:
        try:
            with open(cfg["done"], encoding="utf-8-sig") as fh:
                done = json.load(fh)
        except (OSError, ValueError):
            done = None
        if isinstance(done, dict) and done.get("id") == rid:
            return {"ok": bool(done.get("ok")), "rebooted": bool(done.get("rebooted")), "note": done.get("note") or "",
                    "seconds": round(clock() - t0, 1)}
        sleep(poll_s)
    try:
        os.remove(cfg["request"])
    except OSError:
        pass
    return {"ok": True, "rebooted": False, "note": f"no answer from the sweep within {limit:g} s; no reboot",
            "seconds": round(clock() - t0, 1)}


def before(serial, step, environ=None, read=private_bytes, asker=ask):
    """The whole check before a step or collector: None when no reboot is due (the common case: one lock read), else
    the sweep's answer with `reason` and `privateGb`."""
    cfg = config(environ)
    if cfg is None or serial != cfg.get("serial"):
        return None
    gb = emulator_private_gb(cfg, serial, read)
    reason = decide(cfg, serial, gb)
    if not reason:
        return None
    return {"step": step, "reason": reason, "privateGb": round(gb, 2), **asker(cfg, step, reason, gb)}
