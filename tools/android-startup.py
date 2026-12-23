"""Launches the Android app again and again and reports its first frame and longest stall (T228).

The start trace's own figures (`StartupTrace`, `GET /debug/startup`) next to the system's (`am start -W`, which runs whatever
the app does, so it also reads a build with the trace off and a release build, which has no debug routes):

  python -I tools/android-startup.py --serial emulator-5574 --launches 10             # cold: force-stops before each launch
  python -I tools/android-startup.py --serial emulator-5574 --launches 5 --warm       # the activity finished, the process alive
  python -I tools/android-startup.py --serial emulator-5574 --launches 5 --hot        # HOME, then back
  python -I tools/android-startup.py --serial emulator-5574 --launches 10 --no-trace  # a release build, or a scratch build with the trace off

Prints one JSON object: `launches` (per launch `amTotalMs`, `amWaitMs`, `launchState`, `kind`, `firstFrameMs`, `longestStallMs`,
`reasons`, `marks`, and T266's `launchOverheadMs`, the launch runner's own overhead from `GET /debug/startup` `launch.overheadMs`,
ADR 0061), `medians` (`amTotalMs`, `firstFrameMs`, `longestStallMs`, `launchOverheadMs`) and, cold or warm, the marks'
`markMedians` (ms by name, the slowest first). The stages themselves are `GET /debug/launch`'s. Each launch waits for `--wait` s (at most) for the trace's first frame, then `--settle` s before the next;
a device that is still busy reads as slow, so run it on a quiet one (`android-emulator.md`).

On an emulator with `-gpu host` every cold start of this app grows qemu by about 0.5 GB of private memory, trace on or off, and a
reboot is the only thing seen to give it back (T228: 85 launches reached 44 GB). So run at most six cold launches a boot and read
the emulator's private bytes between runs; a warm or hot return, or another app's cold start, costs far less.
Boot through `tools/android-emu.ps1`, whose guard (T231) stops the emulator past its private-bytes limit or under the free-RAM floor and
logs both to `out/emulator-guard-<avd>.log` (`android-emulator.md`); a run the guard cut short ends in an adb error. Clear an earlier
run's thresholds and pending stall first (`POST /debug/startup/thresholds?clear=1`, `POST /debug/startup/stall?clear=1`).

T268, the launch budget (the sweep's `startup` part, `tools/sweep.ps1`):

  python -I tools/android-startup.py --serial emulator-5570 --port 8694 --warmup 1 --launches 9 --seed-tracks 52 --dem out/rainier-dem.pmtiles --osm out/rainier-outdoors.pmtiles --budget tools/launch-budget.json
  python -I tools/android-startup.py --set-budget out/sweep-a/startup.json ... out/sweep-h/startup.json --budget tools/launch-budget.json

T306: `--warmup N` launches N times first, measured and reported under `warmup` (`launches`, `measured`, `lines`) but left
out of every median: the first launch after a boot, an install or the seed reads 8.5 to 10 s on the sweep's emulator and
dragged a five-launch median. An undeclared StrictMode kind in a warm-up launch still counts.

Cold, each launch also waits for the map drawn (`fullyLoadedMs`) and reads `GET /debug/launch`: every stage's `ms` and the
StrictMode kinds its declared work does not allow (`undeclared`). The report gains `stageMedians` (per stage: `medianMs`,
`maxMs`, `launches`, `thread`, and T487's `sdMs`), `medians.fullyLoadedMs`, `undeclared` (stage, kind, launches) and `seed`. `--seed-tracks N`
first imports N synthetic GPX tracks over Rainier (areas.json's box; fixed ids in `dystopo:id`, so a second run imports
none) through `POST /tracks/import`, T280's `--clear-online-cache` empties the online tile cache (`POST /online/cache/clear`;
the `cacheIndex` stage walks every cached file, reported per launch as `cacheWalk`), `--clear-divergences` deletes the kept
trail divergences (`files/divergence.json`: a recording after the seed runs them over the 52 synthetic tracks, 56 records in
80 KB, which `map.attach` parsed on the main thread until T347 moved the read to a thread of its own, `mapview` 58 to about 200 ms), and `--dem`/`--osm` copy the packs to `files/packs/` (as `android-emu.ps1` does) when
the phone's copy differs in size; then the device's load is waited out (`android_debug.wait_quiet`). `--budget` compares
the medians with the file's ceilings (`budget`: one row per stage and frame, `red` and its `reasons`) and exits 1 when a
median is over its ceiling or a stage shows an undeclared StrictMode kind; a stage missing from the run or from the file
is listed, not red. `--set-budget` writes the file from the reports of several sweeps, eight or more since T306 (`make_budget`,
`ceiling`: the largest median times 1.25, and never under it plus 16 ms, `FLOOR_MS`; never under the file's old ceiling,
`_keep`); lower a ceiling by hand in the commit that lands an improvement, never raise one without a line in the dated log.

T495, the StrictMode frames: each cold launch's line also has `strictMode`, `GET /debug/strictmode` read once the map
is drawn (`parse_strictmode`: `counted`, `exempt`, `exemptByKind`, `byStage`, `byFrame`, `undeclaredSeen` and
`undeclaredStacks`, the first five main-thread violations a stage's declared work does not allow, each with `stage`,
`kind`, `frame` (the topmost app frame or null) and its whole `stack`). Each `undeclared` row gains `frames` (`frame`,
`launches`): the app frame, else the first frame of the stack outside the I/O plumbing (`strict_frame`), so a red reason
names where the read was made, also one with no app frame. `--set-budget` reads none of it.

T487, the spread: a report's `sds` (beside `medians`) and each `stageMedians` row's `sdMs` are the sample standard deviation
(n-1, 0.1 ms) of its measured launches, the warm-up left out as for the median, null under two launches. A budget entry
carries, beside its ceiling and its `medianMs` list, `meanMs` and `sdMs` (the mean and sample standard deviation of those
medians, null under two), `runs` (how many there are) and `withinSdMs` (the mean of the reports' within-run figures); a
`--budget` row carries the entry's `meanMs` and `sdMs` and, when `sdMs` is above zero, `sigma` (the run's median less the
mean, in standard deviations), information only: the ceiling rule does not read them.

T454, a budget per PC: `--which-budget` prints the startup part's plan on this PC (`budget_plan`) and the sweep follows it.
The PC's label is the environment variable DYSTOPO_MACHINE, else `machine` in the gitignored `machine.local.json` at the
checkout's root or its main checkout's (never a host name; `docs/reference/machines.md`). No label: `tools/launch-budget.json`,
set on the first PC. A label: `tools/launch-budget-<label>.json`, set by `--set-budget ... --budget tools/launch-budget-<label>.json`
from eight or more `-Only startup` reports on that PC; until it exists the part skips with its reason while fewer than two
closing sweeps have passed since one judged startup on any PC (`tools/startup-judged.json`: `lastClose`, and `judged` per
label, written by the coordinator at each wave close, never by the sweep), and is red (`no-budget`) from the third.

  python -I tools/android-startup.py --which-budget        # {"action": "run"|"skip"|"no-budget", "machine", "budget", "reason", ...}
"""
import argparse
import importlib.util
import json
import os
import re
import statistics
import sys
import time
import math
import random
import uuid
import urllib.error
import urllib.request

_spec = importlib.util.spec_from_file_location("android_debug", os.path.join(os.path.dirname(os.path.abspath(__file__)), "android_debug.py"))
android_debug = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(android_debug)
adb = android_debug.adb

PACKAGE = android_debug.DEBUG_PACKAGE  # T303: the debug build's own id (the ids live in android_debug.py)
ACTIVITY = android_debug.activity(PACKAGE)
AM_LINE = re.compile(r"^\s*(TotalTime|WaitTime|ThisTime|LaunchState):\s*(\S+)", re.M)


def parse_am_start(text):
    """`am start -W`'s figures: `amTotalMs`, `amWaitMs`, `launchState`, each None when the output has none."""
    found = dict(AM_LINE.findall(text or ""))

    def num(key):
        v = found.get(key)
        return int(v) if v is not None and v.isdigit() else None

    return {"amTotalMs": num("TotalTime"), "amWaitMs": num("WaitTime"), "launchState": found.get("LaunchState")}


def parse_trace(j):
    """One launch's line from `GET /debug/startup`: the window's kind, figures and marks."""
    w = (j or {}).get("window") or {}
    return {
        "state": (j or {}).get("state"), "kind": w.get("kind"), "kindSource": w.get("kindSource"),
        "firstFrameMs": w.get("firstFrameMs"), "fullyLoadedMs": w.get("fullyLoadedMs"), "longestStallMs": w.get("longestStallMs"), "reasons": w.get("reasons"),
        "launchOverheadMs": ((j or {}).get("launch") or {}).get("overheadMs"),  # T266: the launch runner's own overhead
        "marks": [{"name": m.get("name"), "atMs": m.get("atMs"), "ms": m.get("ms"), "samples": m.get("samples"), "cpuMs": m.get("cpuMs"), "frame": m.get("frame")} for m in w.get("marks") or []],
    }


def median(values):
    v = [x for x in values if x is not None]
    return statistics.median(v) if v else None


def mean(values, places=1):
    """T487: the mean of the values that are there, rounded to `places`; None with none."""
    v = [x for x in values if x is not None]
    return round(statistics.fmean(v), places) if v else None


def sd(values, places=1):
    """T487: the sample standard deviation (n-1) of the values that are there, rounded to `places`; None under two."""
    v = [x for x in values if x is not None]
    return round(statistics.stdev(v), places) if len(v) >= 2 else None


def mark_medians(launches):
    """The median ms of each mark over the launches that had it, the slowest first; {} with no trace."""
    by = {}
    for ln in launches:
        for m in ln.get("marks") or []:
            if m.get("ms") is not None:
                by.setdefault(m["name"], []).append(m["ms"])
    rows = [{"name": k, "medianMs": statistics.median(v), "maxMs": max(v), "launches": len(v)} for k, v in by.items()]
    return sorted(rows, key=lambda r: -r["medianMs"])


def parse_launch(j):
    """T268: one launch's stages from `GET /debug/launch`: name, ms (None when it has no end), thread, undeclared kinds."""
    return [{"name": st.get("name"), "ms": st.get("ms"), "thread": st.get("thread"), "undeclared": list(st.get("undeclared") or []),
             "startMs": st.get("startMs"), "endMs": st.get("endMs")}
            for st in (j or {}).get("stages") or [] if st.get("name")]


def parse_cache_walk(j):
    """T280: the online cache's index after the launch (`GET /debug/cache` `online`): `state`, `entries` and the walk's
    `walked` files and `walkMs`."""
    o = (j or {}).get("online") or {}
    ix = o.get("index") or {}
    return {"state": o.get("state"), "entries": o.get("entries"), "walked": ix.get("walked"), "walkMs": ix.get("walkMs")}


def parse_package_reads(trace, firstrun):
    """T280: the APK's update time as each launch read it: `assets` (main thread) and `world` (its worker) from `GET /firstrun`
    `assets` (`versionMs`, the `getPackageInfo` call; `checkMs`, the marker and folders after it), the trace's own read
    (`GET /debug/startup` `head.packageInfoMs`, on its I/O thread) and the growth of the table of open files at the start of
    the process (`head.fdTableMs`, `DystopoApp.growFdTable`)."""
    a = (firstrun or {}).get("assets") or {}
    w = a.get("world") or {}
    head = ((trace or {}).get("head")) or {}

    def num(v):
        try:
            return float(v)
        except (TypeError, ValueError):
            return None
    keys = ("versionMs", "checkMs")
    return {"assets": {k: a.get(k) for k in keys if k in a}, "world": {k: w.get(k) for k in keys if k in w},
            "trace": {"packageInfoMs": num(head.get("packageInfoMs")), "fdTableMs": num(head.get("fdTableMs"))}}


# T495: the frames of a StrictMode stack that only carry the read (the policy, the blocking I/O, the file and stream
# classes); the first frame past them is the one that asked for it.
PLUMBING = ("android.os.StrictMode", "libcore.", "java.io.", "java.nio.", "sun.nio.", "dalvik.system.BlockGuard",
            "dalvik.system.CloseGuard", "android.system.", "java.util.zip.", "java.util.jar.")


def parse_strictmode(j):
    """T495: one launch's `GET /debug/strictmode`, as saved in its line (`installed` left out)."""
    j = j or {}
    keys = ("counted", "exempt", "exemptByKind", "byStage", "byFrame", "undeclaredSeen")
    out = {k: j.get(k) for k in keys}
    out["undeclaredStacks"] = [{"stage": e.get("stage"), "kind": e.get("kind"), "frame": e.get("frame"), "stack": list(e.get("stack") or [])}
                               for e in j.get("undeclaredStacks") or [] if isinstance(e, dict)]
    return out


def strict_frame(entry):
    """T495: the frame that names one kept stack: its app frame, else the first frame outside PLUMBING, else the top one."""
    if entry.get("frame"):
        return entry["frame"]
    stack = entry.get("stack") or []
    return next((f for f in stack if not f.startswith(PLUMBING)), stack[0] if stack else None)


def stage_medians(launches):
    """T268: the median ms of each stage over the launches that timed it, in the list's order; T487: `sdMs`, their sample
    standard deviation."""
    by, order, threads = {}, [], {}
    for ln in launches:
        for st in ln.get("stages") or []:
            n = st["name"]
            if n not in order:
                order.append(n)
            if st.get("thread"):
                threads[n] = st["thread"]
            if st.get("ms") is not None:
                by.setdefault(n, []).append(st["ms"])
    return [{"name": n, "medianMs": statistics.median(by[n]) if n in by else None, "maxMs": max(by[n]) if n in by else None,
             "launches": len(by.get(n, [])), "thread": threads.get(n), "sdMs": sd(by.get(n, []))} for n in order]


def undeclared(launches):
    """T268: each stage and StrictMode kind its declared work does not allow, with the launches (from 1) it was seen in;
    T495: and `frames`, the frame each launch's kept stacks name for it (`strict_frame`) with their launches."""
    out, frames = {}, {}
    for i, ln in enumerate(launches):
        for st in ln.get("stages") or []:
            for kind in st.get("undeclared") or []:
                out.setdefault((st["name"], kind), []).append(i + 1)
        for e in ((ln.get("strictMode") or {}).get("undeclaredStacks")) or []:
            f = strict_frame(e)
            if f:
                seen = frames.setdefault((e.get("stage"), e.get("kind")), {}).setdefault(f, [])
                if i + 1 not in seen:
                    seen.append(i + 1)
    return [{"stage": s, "kind": k, "launches": v, "frames": [{"frame": f, "launches": n} for f, n in frames.get((s, k), {}).items()]}
            for (s, k), v in out.items()]


def summary(launches, mode, warm_up=None):
    """The report. `launches` and every median are the measured launches only; T306's warm-up launches (the first after a
    boot, an install or the seed read 8.5 to 10 s on the sweep's emulator and drag a median) are kept apart in `warmup`
    (`launches`, `measured`, `lines`). An undeclared StrictMode kind counts in every launch, the warm-up's included: it is
    not a time, and the first launch is where a one-off main-thread read shows; its launch numbers run from the first
    warm-up."""
    warm_up = list(warm_up or [])
    keys = ("amTotalMs", "firstFrameMs", "fullyLoadedMs", "longestStallMs", "launchOverheadMs")
    out = {
        "mode": mode, "launches": launches,
        "warmup": {"launches": len(warm_up), "measured": len(launches), "lines": warm_up},
        "medians": {k: median(ln.get(k) for ln in launches) for k in keys},
        "sds": {k: sd([ln.get(k) for ln in launches]) for k in keys},  # T487: the within-run spread, the warm-up left out
        "markMedians": mark_medians(launches),
    }
    if any(ln.get("stages") for ln in launches):  # T268
        out["stageMedians"] = stage_medians(launches)
        out["undeclared"] = undeclared(warm_up + launches)
    return out


# ---------- T268: the launch budget ----------

FACTOR = 1.25
# A stage of a few ms swings by more than a quarter of itself from launch to launch (0 to 11 ms for cacheIndex in five
# launches, T268's first run) and `GET /debug/launch` times in whole ms, so a ceiling is never closer to its median than one
# frame at 60 Hz: a new disk read on the main thread costs more than that and still shows.
FLOOR_MS = 16
FRAMES = ("firstFrameMs", "fullyLoadedMs")


def ceiling(medians, factor=FACTOR, floor=FLOOR_MS):
    """The ceiling from the runs' medians: the largest times `factor`, rounded up to a whole ms, and at least that
    median plus `floor` ms."""
    v = [m for m in medians if m is not None]
    return max(math.ceil(max(v) * factor - 1e-9), math.ceil(max(v)) + floor) if v else None


def check_budget(report, budget):
    """The medians of `report` against the ceilings of `budget`: rows (`name`, `kind` stage or frame, `medianMs`,
    `ceilingMs`, `status` ok, over, missing or unbudgeted), the undeclared StrictMode kinds, `red` and its `reasons`.
    `aliases` ({old name: new name}) lets a ceiling set under a stage's old name read the renamed stage. T487: a budgeted
    row also carries the entry's `meanMs` and `sdMs` (None in a file set before them) and, when `sdMs` is above zero,
    `sigma`; information only, never red."""
    aliases = budget.get("aliases") or {}
    measured = {r["name"]: r for r in report.get("stageMedians") or []}
    rows, reasons, seen = [], [], set()
    for name, c in (budget.get("frames") or {}).items():
        rows.append(_row(name, "frame", (report.get("medians") or {}).get(name), c, reasons))
    for name, c in (budget.get("stages") or {}).items():
        reads = aliases.get(name, name)
        seen.add(reads)
        rows.append(_row(reads, "stage", (measured.get(reads) or {}).get("medianMs"), c, reasons))
    for name, r in measured.items():
        if name not in seen:
            rows.append({"name": name, "kind": "stage", "medianMs": r.get("medianMs"), "ceilingMs": None, "status": "unbudgeted"})
    bad = report.get("undeclared") or []
    for u in bad:
        at = "; ".join(f"{f['frame']} (launches {f['launches']})" for f in u.get("frames") or [])  # T495
        reasons.append(f"stage {u['stage']}: StrictMode {u['kind']}, which its declared work does not allow (launches {u['launches']})"
                       + (f", at {at}" if at else ""))
    return {"set": budget.get("set"), "factor": budget.get("factor"), "rows": rows, "undeclared": bad, "red": bool(reasons), "reasons": reasons}


def refused_budget(font_scale):
    """T594, pure: the `budget` of a run at a text size other than 1.0 (`settings get system font_scale`), red with its reason
    and no rows, or None at 1.0: the ceilings were set at 1.0, and a launch at 2.0 lays out more (wave 60: 5 % over)."""
    if android_debug.screen_is_normal("font_scale", font_scale):
        return None
    return {"rows": [], "undeclared": [], "red": True, "refused": True,
            "reasons": [f"not judged: the text size is {font_scale.strip()}, and the budget is for 1.0 (adb shell settings put system font_scale 1.0)"]}


def _row(name, kind, median_ms, entry, reasons):
    ceiling_ms, mean_ms, sd_ms = entry.get("ceilingMs"), entry.get("meanMs"), entry.get("sdMs")
    row = {"name": name, "kind": kind, "medianMs": median_ms, "ceilingMs": ceiling_ms, "meanMs": mean_ms, "sdMs": sd_ms}
    if median_ms is None:
        row["status"] = "missing"
        return row
    over = ceiling_ms is not None and median_ms > ceiling_ms
    if over:
        reasons.append(f"{kind} {name}: median {median_ms} ms over its ceiling of {ceiling_ms} ms")
    row["status"] = "over" if over else "ok"
    if mean_ms is not None and sd_ms:  # T487: how far above the runs' mean, in their standard deviations
        row["sigma"] = round((median_ms - mean_ms) / sd_ms, 2)
    return row


def format_budget(b):
    """The budget file's text: one line per frame and per stage, so a lowered ceiling is a one-line diff."""
    keys = list(b)
    lines = ["{"]
    for i, k in enumerate(keys):
        end = "," if i < len(keys) - 1 else ""
        v = b[k]
        if k in ("frames", "stages") and v:
            names = list(v)
            lines.append(f" {json.dumps(k)}: {{")
            lines += [f"  {json.dumps(n)}: {json.dumps(v[n])}" + ("," if j < len(names) - 1 else "") for j, n in enumerate(names)]
            lines.append(" }" + end)
        else:
            lines.append(f" {json.dumps(k)}: {json.dumps(v)}{end}")
    return "\n".join(lines) + "\n}\n"


def _keep(entry, was, old):
    """T306: `--set-budget` never lowers a ceiling. The reports are of the part alone after a fresh boot; a full sweep runs it
    after the device parts and reads some stages slower (T268: `maplibre` 178 ms on a task's emulator, 203 to 241 on sweep
    emulators), and a lower ceiling is set by hand in the commit that lands an improvement (the rule). When `was` (the old
    file's entry) has the higher ceiling, the entry keeps it and says so in `kept` (the old file's set date); its `raised`
    and `lowered` notes (T347) stay either way. T487: the entry's statistics (`meanMs`, `sdMs`, `runs`, `withinSdMs`) are
    the new reports' whether the ceiling is kept or not."""
    was = was or {}
    for note in ("lowered", "raised"):
        if was.get(note):
            entry[note] = was[note]
    if (was.get("ceilingMs") or 0) > entry["ceilingMs"]:
        entry["ceilingMs"] = was["ceilingMs"]
        entry["kept"] = was.get("kept") or ((old or {}).get("set") or {}).get("date") or True
    return entry


def _entry(ms, within, factor):
    """T487: one budget entry: the ceiling, the runs' medians and their statistics (`meanMs`, `sdMs` n-1, `runs`), and
    `withinSdMs`, the mean of the reports' within-run standard deviations (None for reports from before T487)."""
    return {"ceilingMs": ceiling(ms, factor), "medianMs": ms, "meanMs": mean(ms), "sdMs": sd(ms),
            "runs": sum(m is not None for m in ms), "withinSdMs": mean(within)}


def make_budget(reports, sources, date, factor=FACTOR, old=None):
    """The budget file from the reports: each frame's and stage's ceiling by `ceiling`, with the medians it came from and
    T487's statistics (`_entry`). T306: never lower than `old`'s ceiling (`_keep`)."""
    old = old or {}
    frames, stages = {}, {}
    for k in FRAMES:
        ms = [(r.get("medians") or {}).get(k) for r in reports]
        if any(m is not None for m in ms):
            within = [(r.get("sds") or {}).get(k) for r in reports]
            frames[k] = _keep(_entry(ms, within, factor), (old.get("frames") or {}).get(k), old)
    names = []
    for r in reports:
        for row in r.get("stageMedians") or []:
            if row["name"] not in names:
                names.append(row["name"])
    for n in names:
        rows = [next((row for row in r.get("stageMedians") or [] if row["name"] == n), {}) for r in reports]
        ms = [row.get("medianMs") for row in rows]
        if any(m is not None for m in ms):
            stages[n] = _keep(_entry(ms, [row.get("sdMs") for row in rows], factor), (old.get("stages") or {}).get(n), old)
    return {
        "about": "T268: the launch budget. Ceilings in ms per stage of GET /debug/launch (shared launch/Launch.kt) and for the "
                 "first frame and the map drawn, against the medians of tools/android-startup.py --warmup 1 --launches 9 (cold, "
                 "a seeded store; T306: the warm-up launch is measured and left out of the medians) in the sweep's startup "
                 "part; a median over its ceiling, or a StrictMode kind a stage's declared work does not allow, turns the part red. "
                 "T487: meanMs and sdMs are the mean and sample standard deviation (n-1) of medianMs, runs its count, withinSdMs "
                 "the mean of the reports' own standard deviations over their measured launches; information only.",
        "rule": "Set by android-startup.py --set-budget from the medians of at least eight startup.json reports in sweep conditions "
                "(T306; the first ceilings: three sweeps of 2026-11-13): the largest times the factor, rounded up to whole ms, and "
                "never under that median plus floorMs (one frame at 60 Hz; a stage of a few ms swings by more than a quarter of "
                "itself). It never lowers a ceiling: one the reports would set lower keeps its value and says so in kept (the date it "
                "was set; the reports are of the part alone after a boot, a full sweep reads some stages slower). Lower a ceiling by hand in the commit that lands an improvement; never raise one "
                "without a line in the dated log. A renamed stage keeps its ceiling through aliases, {old name: new name}.",
        "factor": factor,
        "floorMs": FLOOR_MS,
        "set": {"date": date, "from": sources},
        "frames": frames,
        "stages": stages,
        "aliases": old.get("aliases") or {},
    }


def log(*a):
    print(*a, file=sys.stderr, flush=True)


class Trace:
    """`GET /debug/startup` of the app's current process, through a forwarded host port."""

    def __init__(self, exe, serial, port):
        self.exe, self.serial, self.port = exe, serial, port
        self.token = None

    def reset(self):
        self.token = None

    def read(self, timeout=10.0):
        if self.token is None:
            _, self.token = android_debug.bootstrap(self.exe, self.serial, self.port, timeout=30.0)
        req = urllib.request.Request(f"http://127.0.0.1:{self.port}/debug/startup", headers={"X-Dystopo-Token": self.token})
        with urllib.request.urlopen(req, timeout=timeout) as r:
            return json.loads(r.read().decode("utf-8"))

    def call(self, path, method="GET", body=None, timeout=60.0):
        """T268: one request to the debug server with the token; the JSON answer."""
        if self.token is None:
            _, self.token = android_debug.bootstrap(self.exe, self.serial, self.port, timeout=30.0)
        req = urllib.request.Request(f"http://127.0.0.1:{self.port}{path}", data=body, method=method,
                                     headers={"X-Dystopo-Token": self.token, "Content-Type": "application/gpx+xml"})
        with urllib.request.urlopen(req, timeout=timeout) as r:
            return json.loads(r.read().decode("utf-8"))

    def wait_launch(self, wait):
        """T268: the trace once the map is drawn (`fullyLoadedMs`) and `GET /debug/launch` once every stage that started has
        ended, or the last reads when `wait` s pass first: (trace, launch)."""
        deadline = time.time() + wait
        trace = launch = None
        while time.time() < deadline:
            try:
                trace = self.read()
                if ((trace.get("window") or {}).get("fullyLoadedMs")) is not None:
                    launch = self.call("/debug/launch", timeout=10.0)
                    if all(st.get("endMs") is not None for st in launch.get("stages") or [] if st.get("startMs") is not None):
                        return trace, launch
            except (RuntimeError, OSError, ValueError, urllib.error.URLError):
                self.token = None
            time.sleep(0.5)
        return trace, launch

    def wait_frame(self, wait, opened_after=None):
        """The trace once its window has a first frame and is the one this launch opened; the last read if none came in time."""
        deadline = time.time() + wait
        last = None
        while time.time() < deadline:
            try:
                last = self.read()
                w = last.get("window") or {}
                if w.get("firstFrameMs") is not None and w.get("id") != opened_after:
                    return last
            except (RuntimeError, OSError, ValueError, urllib.error.URLError):
                self.token = None
            time.sleep(0.3)
        return last


# ---------- T268: the seeded store ----------

RAINIER = (-121.86, 46.78, -121.66, 46.93)  # areas.json's public box (west, south, east, north)
SEED_NS = uuid.UUID("6f1b2a9e-3c4d-4e5f-8a7b-268268268268")


def seed_gpx(i, points, box=RAINIER):
    """Synthetic track `i` (0-based) as GPX: a seeded walk of `points` fixes 5 s apart inside `box`, its id fixed by `i`
    (`dystopo:id`), so importing it twice keeps one copy. Returns (id, text)."""
    rnd = random.Random(268000 + i)
    w, so, e, n = box
    lat, lon = so + (n - so) * rnd.uniform(0.2, 0.8), w + (e - w) * rnd.uniform(0.2, 0.8)
    ele, heading = rnd.uniform(800, 2400), rnd.uniform(0, 2 * math.pi)
    t0 = 1767225600 + i * 86400 + 8 * 3600  # 2026-01-01 08:00 UTC, a day apart
    tid = str(uuid.uuid5(SEED_NS, f"track-{i}"))
    pts = []
    for k in range(points):
        heading += rnd.uniform(-0.4, 0.4)
        lat = min(n, max(so, lat + 0.00009 * math.cos(heading)))
        lon = min(e, max(w, lon + 0.00013 * math.sin(heading)))
        ele = min(4300.0, max(500.0, ele + rnd.uniform(-2.0, 2.5)))
        ts = time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime(t0 + 5 * k))
        pts.append(f'<trkpt lat="{lat:.6f}" lon="{lon:.6f}"><ele>{ele:.1f}</ele><time>{ts}</time></trkpt>')
    text = ('<?xml version="1.0" encoding="UTF-8"?>\n'
            '<gpx version="1.1" creator="dystopo android-startup.py" xmlns="http://www.topografix.com/GPX/1/1" '
            'xmlns:dystopo="https://jasondorjeshort.github.io/dystopo/gpx/1">'
            f'<trk><name>Launch seed {i + 1:02d}</name><extensions><dystopo:id>{tid}</dystopo:id></extensions>'
            f'<trkseg>{"".join(pts)}</trkseg></trk></gpx>\n')
    return tid, text


def push_pack(exe, serial, src, name):
    """Copies `src` to the app's files/packs/<name> through run-as unless the phone's copy has the same size; True when copied."""
    size = os.path.getsize(src)
    _, out = adb(exe, serial, "shell", "run-as", PACKAGE, "stat", "-c", "%s", f"files/packs/{name}", timeout=60)
    if out.strip().isdigit() and int(out.strip()) == size:
        return False
    staged = f"/data/local/tmp/dystopo-startup-{name}"
    code, out = adb(exe, serial, "push", src, staged, timeout=600)
    if code != 0:
        raise RuntimeError(f"adb push {src} failed: {out.strip()[-300:]}")
    code, out = adb(exe, serial, "shell", f"run-as {PACKAGE} mkdir -p files/packs && run-as {PACKAGE} cp {staged} files/packs/{name}; rm -f {staged}", timeout=300)
    if code != 0:
        raise RuntimeError(f"copying {name} into files/packs failed: {out.strip()[-300:]}")
    return True


def seed(args, exe, trace):
    """The packs (`--dem`, `--osm`) and `--seed-tracks` synthetic tracks, then the counts the report gives as `seed`."""
    t0 = time.time()
    out = {"packsCopied": []}
    for src, name in ((args.dem, "dem.pmtiles"), (args.osm, "osm.pmtiles")):
        if src and push_pack(exe, args.serial, src, name):
            out["packsCopied"].append(name)
    adb(exe, args.serial, "shell", "am", "start", "-W", "-n", ACTIVITY, timeout=180)
    trace.reset()
    have = set()
    deadline = time.time() + 120
    while True:
        try:
            have = {t.get("id") for t in trace.call("/tracks").get("tracks") or []}
            break
        except (RuntimeError, OSError, ValueError, urllib.error.URLError):
            trace.reset()
            if time.time() > deadline:
                raise
            time.sleep(1.0)
    imported = 0
    for i in range(args.seed_tracks):
        tid, text = seed_gpx(i, args.seed_points)
        if tid in have:
            continue
        r = trace.call("/tracks/import", "POST", text.encode("utf-8"))
        imported += len(r.get("imported") or [])
    tracks = trace.call("/tracks").get("tracks") or []
    if args.clear_online_cache:  # T280: the cacheIndex stage walks every cached tile; an earlier part's tiles are not this part's
        cleared = trace.call("/online/cache/clear", "POST", b"", timeout=120)
        out["onlineCacheCleared"] = {k: cleared.get(k) for k in ("deleted", "pinnedKept")}
    if args.clear_divergences:  # T280: an earlier part's recording leaves a divergence run over the seeded tracks (80 KB)
        _, ls = adb(exe, args.serial, "shell", "run-as", PACKAGE, "ls", "-l", "files/divergence.json", timeout=60)
        size = next((int(w) for w in ls.split()[3:5] if w.isdigit()), None) if "No such file" not in ls else None
        adb(exe, args.serial, "shell", "run-as", PACKAGE, "rm", "-f", "files/divergence.json", timeout=60)
        out["divergencesCleared"] = {"bytes": size}
    _, ls = adb(exe, args.serial, "shell", "run-as", PACKAGE, "ls", "files/packs", timeout=60)
    out.update({
        "tracks": len(tracks), "tracksImported": imported, "seedTracks": args.seed_tracks, "seedPoints": args.seed_tracks * args.seed_points,
        "points": sum(t.get("points") or 0 for t in tracks) if any("points" in t for t in tracks) else None,
        "packs": sorted(x for x in ls.split() if x.endswith(".pmtiles")), "seconds": round(time.time() - t0, 1),
    })
    log(f"seed: {out['tracks']} tracks ({imported} imported now), packs {out['packs']} ({out['packsCopied'] or 'none'} copied) in {out['seconds']} s")
    return out


def run(args):
    exe = args.adb or android_debug.adb_path()
    if not exe:
        raise SystemExit("adb not found")
    mode = "hot" if args.hot else "warm" if args.warm else "cold"
    trace = None if args.no_trace else Trace(exe, args.serial, args.port)
    launches = []
    previous = None
    seeded = None
    if trace and (args.seed_tracks or args.dem or args.osm or args.clear_online_cache or args.clear_divergences):  # T268
        seeded = seed(args, exe, trace)
    if args.quiet:  # T268: a device still busy reads as slow
        pid = android_debug.app_pid(exe, args.serial)
        q = android_debug.wait_quiet(exe, args.serial, pid, timeout=args.quiet)
        log(f"quiet: {q.get('quiet')} after {q.get('waitedS')} s")
        seeded = dict(seeded or {}, quiet={"quiet": q.get("quiet"), "waitedS": q.get("waitedS")})
    if mode != "cold":
        adb(exe, args.serial, "shell", "am", "start", "-n", ACTIVITY)
        time.sleep(args.settle)
        if trace:
            previous = ((trace.wait_frame(args.wait) or {}).get("window") or {}).get("id")
    warm_up = []
    for i in range(args.warmup + args.launches):
        if mode == "cold":
            adb(exe, args.serial, "shell", "am", "force-stop", PACKAGE)
            time.sleep(1.0)
            if trace:
                trace.reset()
        elif mode == "warm":
            adb(exe, args.serial, "shell", "input", "keyevent", "BACK")
            time.sleep(2.0)
        else:
            adb(exe, args.serial, "shell", "input", "keyevent", "HOME")
            time.sleep(2.0)
        _, out = adb(exe, args.serial, "shell", "am", "start", "-W", "-n", ACTIVITY, timeout=180)
        line = parse_am_start(out)
        if trace:
            t = parse_trace(trace.wait_frame(args.wait, previous))
            if mode == "cold":  # T268: the map drawn, then every stage's time from GET /debug/launch
                full, launch = trace.wait_launch(args.wait)
                if full:
                    t = parse_trace(full)
                t["stages"] = parse_launch(launch)
                try:  # T280: how long the update-time read took in each place
                    t["packageReads"] = parse_package_reads(full, trace.call("/firstrun", timeout=10.0))
                except (RuntimeError, OSError, ValueError, urllib.error.URLError) as e:
                    t["packageReads"] = {"error": str(e)[:200]}
                try:  # T495: the StrictMode frames, the undeclared violations' whole stacks among them
                    t["strictMode"] = parse_strictmode(trace.call("/debug/strictmode", timeout=10.0))
                except (RuntimeError, OSError, ValueError, urllib.error.URLError) as e:
                    t["strictMode"] = {"error": str(e)[:200]}
                try:  # T280: what the cacheIndex stage walked (its time grows with the online cache's files)
                    t["cacheWalk"] = parse_cache_walk(trace.call("/debug/cache", timeout=30.0))
                except (RuntimeError, OSError, ValueError, urllib.error.URLError) as e:
                    t["cacheWalk"] = {"error": str(e)[:200]}
            line.update(t)
            previous = None
            try:
                previous = (trace.read().get("window") or {}).get("id")
            except (RuntimeError, OSError, ValueError, urllib.error.URLError):
                pass
        name = f"warm-up {i + 1}" if i < args.warmup else f"launch {i - args.warmup + 1}"  # T306
        st = {x["name"]: x.get("ms") for x in line.get("stages") or []}
        if "world" in st or "assets" in st:  # T280
            log(f"{name}: world {st.get('world')} ms, assets {st.get('assets')} ms, update-time reads {json.dumps(line.get('packageReads'))}; "
                f"cacheIndex {st.get('cacheIndex')} ms over {json.dumps(line.get('cacheWalk'))}")
        for e in (line.get("strictMode") or {}).get("undeclaredStacks") or []:  # T495
            log(f"{name}: StrictMode {e.get('kind')} in stage {e.get('stage')}, undeclared, at {strict_frame(e)}")
        log(f"{name}: am {line.get('amTotalMs')} ms, {line.get('kind')}, first frame {line.get('firstFrameMs')} ms, map drawn {line.get('fullyLoadedMs')} ms, longest stall {line.get('longestStallMs')} ms, runner {line.get('launchOverheadMs')} ms")
        (warm_up if i < args.warmup else launches).append(line)
        time.sleep(args.settle)
    out = summary(launches, mode, warm_up)
    if seeded is not None:
        out["seed"] = seeded
    return out


# ---------- T454: a budget per PC, and the skip counter ----------
MACHINE_ENV = "DYSTOPO_MACHINE"
MACHINE_FILE = "machine.local.json"  # gitignored by *.local.*: {"machine": "<label>"}
LABEL = re.compile(r"^[a-z0-9][a-z0-9-]{0,31}$")
SKIPS_ALLOWED = 2  # consecutive closing sweeps a PC with no budget of its own may skip startup; the third is red


def main_checkout(repo):
    """The main checkout of `repo` (a worktree's), from git's common dir; `repo` itself when git cannot say."""
    import subprocess
    try:
        p = subprocess.run(["git", "-C", repo, "rev-parse", "--path-format=absolute", "--git-common-dir"],
                           capture_output=True, text=True, timeout=30)
        d = p.stdout.strip()
        return os.path.dirname(os.path.normpath(d)) if p.returncode == 0 and d else repo
    except (OSError, subprocess.SubprocessError):
        return repo


def machine_label(env=None, roots=()):
    """(label, where it came from): the environment variable DYSTOPO_MACHINE, else `machine` in machine.local.json at
    the first of `roots` that holds one (the checkout, then its main checkout); ("", None) when neither says."""
    env = os.environ if env is None else env
    v = (env.get(MACHINE_ENV) or "").strip()
    if v:
        return v, MACHINE_ENV
    for root in roots:
        f = os.path.join(root, MACHINE_FILE)
        if os.path.isfile(f):
            try:
                v = str(load_report(f).get("machine") or "").strip()
            except (OSError, ValueError, AttributeError):
                v = ""
            if v:
                return v, MACHINE_FILE
    return "", None


def budget_plan(label, budget_dir, judged, host=""):
    """What the sweep's startup part does on this PC: {"action": "run" | "skip" | "no-budget", "machine", "budget" (the
    file to compare with, when run), "reason", and with no budget of its own "lastClose", "lastJudged", "skipsSoFar"}.
    No label: launch-budget.json, the budget set on the first PC (as before T454). A label: its own
    launch-budget-<label>.json; without one the part skips while fewer than SKIPS_ALLOWED closing sweeps have passed since
    the last one that judged startup on any PC (`judged`, tools/startup-judged.json, which the coordinator writes at each
    wave close: `lastClose` and per label the wave that judged), and is red ("no-budget") from the third. A label that is
    not a short lower-case word, or that is the host's name, is red: budget file names carry it and they are tracked."""
    default = os.path.join(budget_dir, "launch-budget.json").replace(os.sep, "/")
    if not label:
        return {"action": "run", "machine": None, "budget": default, "reason": "no machine label: the default budget"}
    plan = {"machine": label}
    if not LABEL.match(label) or (host and label.lower() == host.lower()):
        return dict(plan, action="no-budget", reason=f"the machine label is not usable ({MACHINE_ENV} or {MACHINE_FILE}): a short "
                    "lower-case word that is not the host's name, such as first or second")
    own = os.path.join(budget_dir, f"launch-budget-{label}.json").replace(os.sep, "/")
    if os.path.isfile(own):
        return dict(plan, action="run", budget=own, reason=f"the budget of machine {label}")
    judged = judged if isinstance(judged, dict) else {}
    waves = [v for v in (judged.get("judged") or {}).values() if isinstance(v, int) and not isinstance(v, bool)]
    last_close, last_judged = judged.get("lastClose"), (max(waves) if waves else None)
    plan.update(lastClose=last_close, lastJudged=last_judged)
    if not isinstance(last_close, int) or isinstance(last_close, bool) or last_judged is None:
        return dict(plan, action="no-budget", reason=f"no startup budget for machine {label} ({own}) and no skip counter "
                    "(tools/startup-judged.json needs lastClose and a judged wave)")
    skips = max(0, last_close - last_judged)
    plan["skipsSoFar"] = skips
    if skips < SKIPS_ALLOWED:
        return dict(plan, action="skip", reason=f"no startup budget for machine {label} ({own}): skip {skips + 1} of "
                    f"{SKIPS_ALLOWED} since startup was last judged (wave {last_judged}; tools/startup-judged.json)")
    return dict(plan, action="no-budget", reason=f"no startup budget for machine {label} ({own}) and {skips} closing sweeps "
                f"since startup was last judged (wave {last_judged}): set it with --set-budget from eight -Only startup runs on this PC")


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--serial")
    ap.add_argument("--launches", type=int, default=10, help="launches measured into the medians")
    ap.add_argument("--warmup", type=int, default=0,
                    help="T306: launches before those, measured and reported under `warmup` but left out of every median")
    how = ap.add_mutually_exclusive_group()
    how.add_argument("--warm", action="store_true", help="BACK then launch: a new activity in a live process")
    how.add_argument("--hot", action="store_true", help="HOME then launch: the activity comes back")
    ap.add_argument("--no-trace", action="store_true", help="only `am start -W`: a release build, or a build with the trace off")
    ap.add_argument("--port", type=int, default=8698, help="host port forwarded to the app's debug server")
    ap.add_argument("--wait", type=float, default=60.0, help="seconds to wait for each launch's first frame in the trace")
    ap.add_argument("--settle", type=float, default=4.0, help="seconds between one launch and the next")
    ap.add_argument("--adb", help="adb's path (default: from ANDROID_HOME)")
    # T268: the seeded store and the launch budget
    ap.add_argument("--seed-tracks", type=int, default=0, help="import this many synthetic tracks first (fixed ids: none twice)")
    ap.add_argument("--seed-points", type=int, default=500, help="fixes per synthetic track")
    ap.add_argument("--dem", help="DEM pack copied to files/packs/dem.pmtiles first unless the phone's has its size")
    ap.add_argument("--osm", help="vector pack copied to files/packs/osm.pmtiles first unless the phone's has its size")
    ap.add_argument("--clear-online-cache", action="store_true",
                    help="T280: with the seed, empty the online tile cache first (pinned tiles stay): the cacheIndex stage walks every cached file")
    ap.add_argument("--clear-divergences", action="store_true",
                    help="T280: with the seed, delete the kept trail divergences (files/divergence.json), which the map parses at launch (off the main thread since T347)")
    ap.add_argument("--quiet", type=float, default=0, help="before the launches, wait up to this many s for a quiet device")
    ap.add_argument("--budget", help="the ceilings file (tools/launch-budget.json): compare, exit 1 when red")
    ap.add_argument("--set-budget", nargs="+", metavar="REPORT", help="write --budget from the reports (eight or more, T306) instead of launching")
    # T454
    ap.add_argument("--which-budget", action="store_true",
                    help="print the startup part's plan on this PC (run with which budget, skip, or no-budget) and exit 0")
    ap.add_argument("--budget-dir", default="tools", help="--which-budget: where the budget files are (default tools, from the checkout)")
    ap.add_argument("--judged", default="", help="--which-budget: the skip counter (default <budget dir>/startup-judged.json)")
    args = ap.parse_args()
    if args.which_budget:
        import platform
        repo = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
        label, source = machine_label(roots=(repo, main_checkout(repo)))
        try:
            judged = load_report(args.judged or os.path.join(args.budget_dir, "startup-judged.json"))
        except (OSError, ValueError):
            judged = None
        plan = budget_plan(label, args.budget_dir, judged, host=os.environ.get("COMPUTERNAME") or platform.node())
        plan["labelFrom"] = source
        print(json.dumps(plan))
        return 0
    if args.set_budget:
        if not args.budget:
            ap.error("--set-budget needs --budget, the file to write")
        reports = [load_report(p) for p in args.set_budget]
        old = load_report(args.budget) if os.path.exists(args.budget) else None
        b = make_budget(reports, [p.replace(os.sep, "/") for p in args.set_budget], time.strftime("%Y-%m-%d"), old=old)
        with open(args.budget, "w", encoding="utf-8", newline="\n") as f:
            f.write(format_budget(b))
        print(json.dumps(b, indent=1))
        return 0
    if not args.serial:
        ap.error("--serial is required")
    if args.budget:  # T594: refused before the launches, which would take minutes and be compared with nothing
        exe = args.adb or android_debug.adb_path()
        scale = adb(exe, args.serial, "shell", "settings", "get", "system", "font_scale", timeout=30)[1] if exe else ""
        refused = refused_budget(scale)
        if refused:
            log("RED: " + refused["reasons"][0])
            print(json.dumps({"fontScale": scale.strip(), "launches": [], "budget": refused}, indent=1))
            return 1
    out = run(args)
    if args.budget:
        out["budget"] = check_budget(out, load_report(args.budget))
        out["budget"]["file"] = args.budget.replace(os.sep, "/")
        for r in out["budget"]["reasons"]:
            log("RED: " + r)
    print(json.dumps(out, indent=1))
    return 1 if (out.get("budget") or {}).get("red") else 0


def load_report(path):
    """A report or budget file: its last JSON value (a report captured with log lines around it reads too)."""
    with open(path, encoding="utf-8-sig") as f:
        text = f.read()
    try:
        return json.loads(text)
    except ValueError:
        return json.loads(text[text.index("{"):text.rindex("}") + 1])


if __name__ == "__main__":
    sys.exit(main())
