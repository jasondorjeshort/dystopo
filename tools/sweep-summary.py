"""Folds one sweep's outputs into summary.json and a contact sheet of contact sheets (T71).

    python -I tools/sweep-summary.py out/sweep-<date> [--channel chrome|""] [--no-sheet]

Called by tools/sweep.ps1 and tools/sweep.sh at the end of a sweep; it can be rerun on a sweep folder by
hand. The folder holds steps.tsv, one line per part the sweep ran or skipped:

    <part>\t<exit code or "skip">\t<seconds>\t<note>

and each part's own outputs under fixed names (the table PARTS below). The summary keeps per part `ok`,
`seconds`, the exit code and the few numbers the dated sweep log entries quote (tour passed/failed, demo
views ok, live DEM sources, sync convergence, device views (T105: with the app's server and the wait for a quiet
device), probe count, release timings, the first-run steps (T105: and the --direct run's timings and screenshots), and
T81's release realism parts: routing and search tours, APK string scan, features, recenter, upgrade, permissions,
background, network, update, the device matrix with any known defects; T139: the two-emulator both-units check, its
carries and screenshots, or the skip and its reason when the second emulator did not start; T268: the launch budget's
table, each stage's and frame's median against its ceiling; T270: the accessibility part's counts per screen and kind, the
findings new against tools/a11y-baseline.json and the baseline's size; T289: the route sheet's routes planned, drawn,
skipped by name and failed, and from route-changes.json (tools/route-diff.py diff) `routeSheet`: the counts changed, new,
skipped, removed, unchanged and failed, what moved per changed route and the sheet's pages); `ok` overall is
true when every part that ran exited 0. Skipped parts are listed, not counted as failures.

T292, the retry: sweep.ps1 runs a device part once more when its first run failed for the machine's sake (the Part
function's outcome codes `emulator-gone` and `guard-stop`, or a device-class line: device offline, device not found, an
adb or /sdcard "Permission denied", the guest's storage not ready; DEVICE_LINES below), asking this script
(`--retry-check`, which copies the first run's text files to retry/<part>/ and appends retries.json). Such a part has
two steps.tsv lines: the last decides `ok`, the first is under `earlier`, `passedOnRetry` marks a pass on the retry (amber
on the sheet). `retried` lists each retry (part, reason, the line that showed it and its file, the first run's exit and
seconds); `reruns` counts per part the runs after the first whatever the cause, including a -Only rerun into a second
folder that names the first (sweep.ps1 -RerunOf, `rerunOf` in meta.json, followed back through that folder's own).

Privacy: only public names reach the summary. Tour failures are named only when the area is in areas.json;
the device tour's pack list and logcat lines are left out; the live views carry the labels from the sweep's
own view list. Nothing here reads devtool.local.json.

The sheet (sheet.png, plus sheet.html beside it) puts every PNG the sweep produced on one page: the world
tour contact sheet, the device tour sheets, the demo, serve and live screenshots, the release smoke views.
It is rendered with Playwright (already needed by demo-check.py); without it the HTML is still written.
T111: Chrome captures at most 16,384 px of a page (a taller full-page capture repeats the top and cuts the end:
the 2026-10-14 sheet was 17,383 px and lost the last demo-tour section), so a page taller than SHEET_MAX_PX gets
more thumbnail columns (6, then 7, 8, 10, 12; the big world and device tour sheets 2, then 3) and, if that is not
enough, is rendered at a device scale factor below 1 (fewer pixels for the same layout); `sheetSize` in the summary has the PNG's width and height (read from the file),
the page height before fitting, the columns and the scale, and `cut` true if the PNG still reached the limit.
Prints the summary JSON; exit 1 when any part failed, 0 otherwise.

T402, the laned sweep (tools/sweep-lanes.ps1): `--merge-lanes <sweep> --lane <name>=<folder> ...` folds the lanes' folders
into the one sweep folder before the summary: steps.tsv gets a fifth column, the lane, and its lines in sweep.ps1's run
order (a part's skip line is dropped when another lane ran it, and kept once when none did); every other file is moved to
its own path in the sweep folder, a different file already there under `<name>.<lane><ext>`; device/emu-private.tsv gains
a lane column, emu-reboots.log a lane word, retries.json is one list. meta.json's `lanes` (the runner's: per lane its
parts, emulator, wall seconds and the guard's peak) becomes summary.json's `lanes`, with `wallSeconds`. Each part gets
`lane`; a part that ran in two lanes (device-boot: each device lane boots its own emulator) is decided by its first lane's
line, with the others under `alsoIn` (and failed when any of them failed). Without a lane column nothing changes.
"""
import argparse
import glob
import html
import json
import os
import re
import sys

REPO = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))


def load(path):
    try:
        with open(path, encoding="utf-8-sig") as f:
            return json.load(f)
    except (OSError, ValueError):
        return None


def load_last_json(path):
    """A file whose last JSON value is the report (stdout with log lines before it, and possibly after it).

    T147 (T139's follow-up): the text is read from the front, one top-level value at a time: a `{` or `[` that starts
    a value is decoded whole and the scan resumes after it, so the braces inside the report are never taken for a
    value of their own. The last top-level value wins. Before, the scan tried every `{` from the end, so with log text
    before the report it returned the report's last inner object (its last step, say) instead of the report."""
    try:
        with open(path, encoding="utf-8-sig", errors="replace") as f:
            text = f.read()
    except OSError:
        return None
    try:
        return json.loads(text)
    except ValueError:
        pass
    dec = json.JSONDecoder()
    last, i = None, 0
    while True:
        m = _VALUE_START.search(text, i)
        if not m:
            return last
        try:
            last, i = dec.raw_decode(text, m.start())
        except ValueError:
            i = m.start() + 1


_VALUE_START = re.compile(r"[{\[]")


def public_areas():
    d = load(os.path.join(REPO, "areas.json")) or {}
    return set((d.get("areas") or {}).keys())


def tour(d, part):
    s = load(os.path.join(d, "tour", "summary.json"))
    if not s:
        return {}
    pub = public_areas()

    def public(names):
        # "<area>-z<zoom>"; anything not named in areas.json is counted but not named.
        return [n for n in names or [] if n.rsplit("-z", 1)[0] in pub]

    out = {k: s.get(k) for k in ("zooms", "renders", "passed", "totalMs") if k in s}
    out["failed"] = len(s.get("failed") or [])
    out["skipped"] = len(s.get("skipped") or [])
    if out["failed"]:
        out["failures"] = public(s.get("failed"))[:20]
    return out


def demo(d, part):
    r = load_last_json(os.path.join(d, part + ".json"))
    if not isinstance(r, list):
        return {}
    out = {"views": len(r), "viewsOk": sum(1 for v in r if v.get("ok"))}
    bad = [v.get("label") or v.get("url", "").split("#")[-1] for v in r if not v.get("ok")]
    if bad:
        out["failedViews"] = bad
    if any(v.get("live") for v in r):
        out["demSources"] = {v.get("label"): v.get("demSource") for v in r}
    return out


def sync_sim(d, part):
    r = load_last_json(os.path.join(d, "sync-sim.json"))
    if not isinstance(r, dict):
        return {}
    out = {k: r[k] for k in ("converged", "seeds", "failures") if k in r}
    if not out.get("failures"):
        out.pop("failures", None)
    return out


def mb(v, unit):
    return round(v / unit) if isinstance(v, (int, float)) else None


def device_tour(d, part):
    # T305: only the runs' own reports, tour<n>.json: the frames' sidecars (tour1-3.place.json, T295) also match tour*.json
    # and read as empty runs. A run that wrote no report (android-check.py died before its summary) is listed with the
    # last line of its tour<n>.err.log.
    dev = os.path.join(d, "device")
    nums = sorted({int(m.group(1)) for p in glob.glob(os.path.join(dev, "tour*"))
                   if (m := re.match(r"^tour(\d+)\.(?:json|stdout\.json|err\.log)$", os.path.basename(p)))})
    res = []
    for n in nums:
        s = load(os.path.join(dev, f"tour{n}.json"))
        if not isinstance(s, dict):
            try:
                with open(os.path.join(dev, f"tour{n}.err.log"), encoding="utf-8", errors="replace") as f:
                    err = [ln.strip() for ln in f if ln.strip()]
            except OSError:
                err = []
            res.append({"run": n, "viewsOk": None, "viewsTotal": None, "noReport": err[-1][:300] if err else "no report and no log"})
            continue
        cg = s.get("contourGeneration") or {}
        mem = s.get("memory") or {}
        setup = s.get("setup") or {}
        views = s.get("views") or []
        res.append({"run": n, "viewsOk": s.get("viewsOk"), "viewsTotal": s.get("viewsTotal"),
                    "glyphsOk": (s.get("glyphs") or {}).get("ok"),
                    "failedViews": [v.get("label") for v in views if not v.get("ok")],
                    # T154: per view and source, the tiles a pack answered before the view's baseline that the check counted
                    "servedBeforeBaseline": {v.get("label"): early for v in views if (early := {
                        k: t["servedBeforeBaseline"] for k, t in (v.get("tiles") or {}).items()
                        if isinstance(t, dict) and t.get("servedBeforeBaseline")})},
                    # T105: the app's server during the tour, the wait for a quiet device, the first view's seconds
                    "server": (s.get("online") or setup.get("online") or {}).get("server") or "none",
                    "quietWaitS": (setup.get("quiet") or {}).get("waitedS"),
                    "firstViewS": views[0].get("seconds") if views else None,
                    "contourMs": {k: cg.get(k) for k in ("count", "avgMs", "maxMs")},
                    "pssMb": mb(mem.get("totalPssKb"), 1024), "javaHeapMb": mb(mem.get("javaHeapUsedBytes"), 1 << 20),
                    "nativeHeapMb": mb(mem.get("nativeHeapAllocatedBytes"), 1 << 20)})
    for r in res:
        for k in ("failedViews", "servedBeforeBaseline"):
            if k in r and not r[k]:
                del r[k]
    return {"runs": res} if res else {}


def probe(d, part):
    r = load_last_json(os.path.join(d, "device", "probe.json"))
    if not isinstance(r, dict):
        return {}
    out = {"ok": r.get("ok")}
    probes = r.get("probes") or r.get("results")
    if isinstance(probes, list):
        out["probes"] = len(probes)
        out["probesOk"] = sum(1 for p in probes if isinstance(p, dict) and p.get("ok"))
        bad = [p.get("probe") or p.get("name") for p in probes if isinstance(p, dict) and not p.get("ok")]
        if bad:
            out["failed"] = bad
    for k in ("passed", "failed", "total", "serverAlive"):
        if k in r and k not in out:
            out[k] = r[k]
    return out


def release(d, part):
    r = load(os.path.join(d, "release", "release-summary.json"))
    if not isinstance(r, dict):
        return {}
    views = r.get("views") or []
    keys = ("amTotalMs", "firstContourMs", "firstOsmMs", "settledMs")
    out = {"ok": r.get("ok"), "probeOk": r.get("probeOk"),
           "views": [{k: v.get(k) for k in ("ok",) + keys} for v in views if isinstance(v, dict)],
           "crashLines": (r.get("logcat") or {}).get("crashLines"),
           "appErrorLines": (r.get("logcat") or {}).get("appErrorLines")}
    for k in ("apk", "apkBytes", "abi"):
        if k in r:
            out[k] = os.path.basename(r[k]) if k == "apk" and isinstance(r[k], str) else r[k]
    return out


def first_run_direct(d):
    """T105 (T91's follow-up): the --direct run (no server: the public sources, then the phone's own download and
    offline), per step ok, the timings per place and the screenshots."""
    r = load_last_json(os.path.join(d, "first-run-direct.json"))
    if not isinstance(r, dict):
        return None
    steps = [s for s in r.get("steps") or [] if isinstance(s, dict)]
    out = {"ok": r.get("ok"), "steps": {s.get("step"): s.get("ok") for s in steps}, "places": {}}
    for s in steps:
        t = {k: s.get(k) for k in ("firstContoursS", "fullContoursS", "settledS", "contourShare") if s.get(k) is not None}
        if s.get("skipped"):
            t["skipped"] = s["skipped"]
        if t:
            out["places"][s.get("step")] = t
        if s.get("step") == "download" and s.get("waitS") is not None:
            out["downloadWaitS"] = s["waitS"]
        if not s.get("ok"):
            out.setdefault("error", f"{s.get('step')}: {s.get('error')}")
    out["screenshots"] = sorted(os.path.relpath(p, d).replace(os.sep, "/") for p in glob.glob(os.path.join(d, "first-run", "direct", "*.png")))
    return out


def first_run(d, part):
    """T79: the release first run driven by taps (tools/android-firstrun.py): per step ok, and the screenshots;
    T105: the --direct run under `direct`."""
    r = load_last_json(os.path.join(d, "first-run.json"))
    direct = first_run_direct(d)
    if not isinstance(r, dict):
        return {"direct": direct} if direct else {}
    steps = [s for s in r.get("steps") or [] if isinstance(s, dict)]
    out = {"steps": {s.get("step"): s.get("ok") for s in steps},
           "screenshots": [os.path.relpath(s["png"], d).replace(os.sep, "/") for s in steps if s.get("png") and os.path.isabs(s["png"])]}
    if direct:
        out["direct"] = direct
    for s in steps:
        if s.get("step") == "test":
            out["catalogPacks"] = s.get("packs")  # the sweep's server starts with an empty out\: 0 until the download builds one
        if s.get("step") in ("map", "import-map"):
            out[s["step"] + "ContourShare"] = s.get("contourShare")
        if s.get("step") == "download":
            out["downloadWaitS"] = s.get("waitS")
        if not s.get("ok"):
            out.setdefault("error", f"{s.get('step')}: {s.get('error')}")
    return out


def ui_steps(r):
    """T81: an android-ui.py report: per step ok, the known defects (filed follow-ups) and the first error."""
    steps = [s for s in r.get("steps") or [] if isinstance(s, dict)]
    out = {"steps": {s.get("step"): s.get("ok") for s in steps}}
    if r.get("knownDefects"):
        out["knownDefects"] = r["knownDefects"]
    skipped = {s.get("step"): s["skipped"] for s in steps if s.get("skipped")}  # T305: a step passed over, with its reason
    if skipped:
        out["skippedSteps"] = skipped
    bad = next((s for s in steps if not s.get("ok")), None)
    if bad or r.get("error"):
        out["error"] = f"{bad.get('step')}: {bad.get('error')}" if bad else r.get("error")
    return out


def ui_part(d, part):
    r = load_last_json(os.path.join(d, part + ".json"))
    if not isinstance(r, dict):
        return {}
    out = ui_steps(r)
    steps = {s.get("step"): s for s in r.get("steps") or [] if isinstance(s, dict)}
    if part == "features":
        out["route"] = (steps.get("route") or {}).get("card")
        out["routeLine"] = {k: (steps.get("route") or {}).get(k) for k in ("routeLinePx", "tripLinePx")}  # T105
        out["sync"] = (steps.get("sync") or {}).get("result")
    elif part == "upgrade":
        out["from"] = (steps.get("install-new") or {}).get("from")
        out["to"] = (steps.get("install-new") or {}).get("to")
        out["survived"] = (steps.get("survived") or {}).get("checks")
    elif part == "background":
        st = steps.get("return-stop") or {}
        out.update({k: st.get(k) for k in ("fixesFed", "gained")})
    elif part == "network":
        out["downloadKilledAt"] = (steps.get("download-killed") or {}).get("killedAt")
        out["downloadMessage"] = (steps.get("download-killed") or {}).get("message")
        out["syncMessage"] = (steps.get("sync-killed") or {}).get("message")
    elif part == "permissions":
        out["api"] = r.get("api")
    elif part == "recenter":  # T105
        out["movedPx"] = (steps.get("pan") or {}).get("movedPx")
        out["offsetPx"] = (steps.get("tap") or {}).get("offsetPx")
    elif part == "diagnostics":  # T154 (T143's follow-up): the row's numbers and how the force-stopped session ended
        row = steps.get("row") or {}
        out["heapsize"] = row.get("heapsize")
        out["now"] = row.get("now")
        out["lastAfterForceStop"] = (steps.get("after-force-stop") or {}).get("last")
        out["sdk"] = r.get("sdk")
    elif part == "update":  # T99
        out["versions"] = r.get("versions")
        out["previousCheckAsked"] = (steps.get("create-data") or {}).get("previousCheckAsked")
        out["startupCheckAsked"] = (steps.get("lower-quiet") or {}).get("dailyCheckAsked")
        out["survived"] = (steps.get("survived") or {}).get("checks")
    return out


def tour_part(d, part):
    """T81: routes and search tours (debug build)."""
    r = load_last_json(os.path.join(d, part + ".json"))
    if not isinstance(r, dict):
        return {}
    if part == "routes":
        out = {"ok": r.get("routesOk"), "of": r.get("routesTotal")}
        bad = [x.get("label") for x in r.get("routes") or [] if not x.get("ok")]
    else:
        out = {"ok": r.get("queriesOk"), "of": r.get("queriesTotal")}
        bad = [x.get("label") for x in r.get("queries") or [] if not x.get("ok")]
    if bad:
        out["failed"] = bad
    if r.get("error"):
        out["error"] = r["error"]
    return {"passed": out}


def apk_strings(d, part):
    r = load_last_json(os.path.join(d, "apk-strings.json"))
    if not isinstance(r, dict):
        return {}
    scan = r.get("scan") or {}
    return {"apk": r.get("apk"), "strings": r.get("strings"), "privateFile": r.get("privateFile"),
            **{k: scan.get(k) for k in ("termHits", "coordinatePairHits", "coordinateValueHits")}, **({"error": r["error"]} if r.get("error") else {})}


def matrix(d, part):
    out = {}
    for p in sorted(glob.glob(os.path.join(d, "ui", "matrix", "*.json"))):
        r = load_last_json(p)
        if isinstance(r, dict):
            label = os.path.splitext(os.path.basename(p))[0]
            out[label] = {"ok": r.get("ok"), "config": r.get("config"), **ui_steps(r)}
    return {"configs": out} if out else {}


def bothunits(d, part):
    """T139: the both-units check (android-ui.py bothunits under sweep.ps1 -BothUnits): per carry whether the value
    reached the other phone, the peer, and the screenshots of both phones (ui/bothunits/)."""
    r = load_last_json(os.path.join(d, "bothunits.json"))
    if not isinstance(r, dict):
        return {}
    out = ui_steps(r)
    carries = {}
    for s in r.get("steps") or []:
        if isinstance(s, dict) and s.get("value"):
            carries[s.get("step")] = {"ok": s.get("ok"), "value": s.get("value"), "dstBothUnits": (s.get("dstAfter") or {}).get("bothUnits")}
    # T147 (T139's follow-up): both phones' screenshots. The report's `screenshots` holds only each step's `png` (the
    # receiving phone's), so the summary listed two of the four; each carry's `pngs` has both phones, in the order taken.
    shots = []
    for s in r.get("steps") or []:
        if isinstance(s, dict):
            pngs = s.get("pngs")
            shots += [p for p in (pngs.values() if isinstance(pngs, dict) else []) if isinstance(p, str)]
    shots += [p for p in r.get("screenshots") or [] if isinstance(p, str)]
    out.update({"peer": r.get("peer"), "carries": carries,
                "screenshots": list(dict.fromkeys(
                    os.path.relpath(p, d).replace(os.sep, "/") if os.path.isabs(p) and os.path.splitdrive(p)[0].lower() == os.path.splitdrive(d)[0].lower()
                    else p for p in shots))})
    return out


# T268: the launch budget (sweep.ps1's startup part, tools/android-startup.py --budget)
def startup(d, part):
    """The medians table against the ceilings of tools/launch-budget.json (`table`: name, kind stage or frame, medianMs,
    ceilingMs, status ok, over, missing or unbudgeted), `red` and its reasons, the undeclared StrictMode kinds, the
    launches' medians and the seeded store's size. The part's exit code decides `ok`, as for every part."""
    r = load_last_json(os.path.join(d, "startup.json"))
    if not isinstance(r, dict):
        return {}
    b = r.get("budget") or {}
    seed = r.get("seed") or {}
    out = {"launches": len(r.get("launches") or []),
           "medians": {k: v for k, v in (r.get("medians") or {}).items() if v is not None},
           "seed": {k: seed.get(k) for k in ("tracks", "seedPoints", "packs", "quiet", "seconds") if k in seed},
           "table": [{k: row.get(k) for k in ("name", "kind", "medianMs", "ceilingMs", "status")} for row in b.get("rows") or []],
           "budgetSet": b.get("set"), "red": b.get("red"), "reasons": b.get("reasons") or [], "undeclared": b.get("undeclared") or []}
    if not b:
        out["error"] = "no budget in the report"
    return out
# end T268


# T270: the accessibility part (sweep.ps1's a11y part, tools/android-a11y.py --baseline)
def a11y(d, part):
    """Per screen (`<name>:<font scale>`) the counts by kind, or the reason it was skipped; the totals; the baseline's size,
    how many findings it matched and the new ones (screen, kind, label, bounds in dp: the part is red on these), the entries
    no longer seen; the sheet. The part's exit code decides `ok`, as for every part."""
    r = load_last_json(os.path.join(d, "a11y.json"))
    if not isinstance(r, dict):
        return {}
    if r.get("error"):
        return {"error": r["error"]}
    b = r.get("baseline") or {}
    out = {"fontScales": r.get("fontScales"), "screensChecked": r.get("screensChecked"), "seconds": r.get("seconds"),
           "totals": r.get("totals"),
           "screens": {s.get("screen"): (s.get("counts") if "counts" in s else {"skipped": s.get("skipped")}) for s in r.get("screens") or []},
           "baseline": {"entries": b.get("entries"), "matched": b.get("matched"), "new": len(b.get("new") or []),
                        "gone": len(b.get("gone") or [])} if b else None,
           "new": (b.get("new") or [])[:30]}
    if r.get("skipped"):
        out["skipped"] = r["skipped"]
    if r.get("errors"):
        out["errors"] = r["errors"]
    # T381: the screens whose layout still moved across their frame (the a11y tool's `unsteady`, T373), with what moved.
    unsteady = {s.get("screen"): s["unsteady"] for s in r.get("screens") or [] if s.get("unsteady")}
    if unsteady:
        out["unsteady"] = unsteady
    # end T381
    return out
# end T270


# T303: the owner's phone (sweep.ps1 -Phone <serial>): its parts' outputs under phone/, folded into one `phone` section.
PHONE_PARTS = ("phone-attach", "phone-install", "phone-tour", "phone-startup", "phone-diagnostics", "phone-release")


def phone(d):
    """The phone section: the device (model and Android, never the serial), the tour's views and memory, the cold
    launches' medians and slowest stages, the diagnostics' heap and memory figures, and whether the release install was
    left as it was. Only figures; nothing the phone holds of the owner's (the release's data is a listing digest, compared)."""
    pd = os.path.join(d, "phone")
    if not os.path.isdir(pd):
        return {}
    out = {}
    a = load(os.path.join(pd, "attach.json"))
    if isinstance(a, dict):
        out["device"] = {k: a.get(k) for k in ("model", "android", "sdk", "emulator")}
    t = load(os.path.join(pd, "tour.json"))
    if isinstance(t, dict):
        views = t.get("views") or []
        mem = t.get("memory") or {}
        cg = t.get("contourGeneration") or {}
        out["tour"] = {"viewsOk": t.get("viewsOk"), "viewsTotal": t.get("viewsTotal"), "fixBy": t.get("fixBy"),
                       "failedViews": [v.get("label") for v in views if not v.get("ok")],
                       "firstViewS": views[0].get("seconds") if views else None,
                       "contourMs": {k: cg.get(k) for k in ("count", "avgMs", "maxMs")},
                       "pssMb": mb(mem.get("totalPssKb"), 1024), "javaHeapMb": mb(mem.get("javaHeapUsedBytes"), 1 << 20)}
    s = load_last_json(os.path.join(pd, "startup.json"))
    if isinstance(s, dict):
        stages = s.get("stageMedians") or []  # [{name, medianMs, maxMs, launches, thread}, ...]
        slow = sorted(((v.get("name"), v.get("medianMs")) for v in stages if isinstance(v, dict) and isinstance(v.get("medianMs"), (int, float))),
                      key=lambda kv: -kv[1])[:5]
        out["startup"] = {"launches": len(s.get("launches") or []),
                          "medians": {k: v for k, v in (s.get("medians") or {}).items() if v is not None},
                          "slowestStages": [{"stage": k, "medianMs": v} for k, v in slow],
                          "undeclared": (s.get("budget") or {}).get("undeclared") or s.get("undeclared") or []}
        if s.get("error"):
            out["startup"]["error"] = str(s["error"])[:200]
    g = load_last_json(os.path.join(pd, "diagnostics.json"))
    if isinstance(g, dict):
        body = g.get("body") or {}
        system = body.get("system") or {}
        out["diagnostics"] = {"heapMaxMb": mb(body.get("heapMaxBytes"), 1 << 20), "heapUsedMb": mb(body.get("heapUsedBytes"), 1 << 20),
                              "peakHeapMb": mb(body.get("peakHeapBytes"), 1 << 20), "nativeMb": mb(body.get("nativeAllocatedBytes"), 1 << 20),
                              "pssMb": mb(body.get("pssKb"), 1024), "availMemMb": mb(body.get("availMemBytes"), 1 << 20),
                              "lowMemory": body.get("lowMemory"), "buildType": system.get("buildType")}
        if g.get("error"):
            out["diagnostics"]["error"] = str(g["error"])[:200]
    r = load(os.path.join(pd, "release.json"))
    if isinstance(r, dict):
        before = r.get("before") or {}
        out["release"] = {"installed": before.get("installed"), "versionName": before.get("versionName"),
                          "changed": r.get("changed") or [], "unchanged": before.get("installed") and not r.get("changed"),
                          "listingSame": r.get("listingSame"), "files": before.get("files")}
        if r.get("unreadable"):  # T304: a failed adb read is not a change; nothing was compared
            out["release"]["unchanged"] = None
            out["release"]["unreadable"] = str(r["unreadable"])[:200]
    return out
# end T303


PARTS = {
    "a11y": a11y,  # T270
    "startup": startup,  # T268
    "routes": tour_part,
    "search": tour_part,
    "apk-strings": apk_strings,
    "features": ui_part,
    "features-sky": ui_part,  # T353: the features part's second half
    "recenter": ui_part,
    "diagnostics": ui_part,  # T154
    "upgrade": ui_part,
    "permissions": ui_part,
    "background": ui_part,
    "network": ui_part,
    "update": ui_part,
    "matrix": matrix,
    "bothunits": bothunits,
    "tour": tour,
    "demo-static": demo,
    "demo-serve": demo,
    "live": demo,
    "sync-sim": sync_sim,
    "device-tour": device_tour,
    "probe": probe,
    "release": release,
    "first-run": first_run,
}


def read_steps(d, lanes=False):
    """steps.tsv's lines as [part, code, seconds, note], or with lanes=True [part, code, seconds, note, lane] (T402: the
    laned sweep's fifth column; '' in a one-lane sweep)."""
    steps = []
    n = 5 if lanes else 4
    try:
        with open(os.path.join(d, "steps.tsv"), encoding="utf-8-sig") as f:
            for line in f:
                cols = line.rstrip("\r\n").split("\t")
                if len(cols) >= 3 and cols[0]:
                    steps.append((cols + [""] * (5 - len(cols)))[:n])
    except OSError:
        pass
    return steps


def run_order():
    """T402: sweep.ps1's $runOrder (the order its Part calls run in), read from the script as the test reads it."""
    try:
        with open(os.path.join(REPO, "tools", "sweep.ps1"), encoding="utf-8") as f:
            m = re.search(r"\$runOrder = @\(([^)]*)\)", f.read())
        return re.findall(r"'([\w-]+)'", m.group(1)) if m else []
    except OSError:
        return []


MERGED_TEXT = {"device/emu-private.tsv", "device/emu-reboots.log", "retries.json"}
LANE_KEEP = {"steps.tsv", "meta.json", "summary.json", "sheet.html", "sheet.png"}


def merge_lanes(out, lanes, order=None):
    """T402: the lanes' folders ([(lane, folder)], in lane order) folded into the sweep folder `out` (the module's
    docstring says how). Returns {"lines": n, "moved": n, "renamed": [paths], "merged": [paths]}."""
    order = order if order is not None else run_order()
    rank = {p: i for i, p in enumerate(order)}
    lines = [(lane, cols) for lane, ld in lanes for cols in read_steps(ld)]
    ran = {cols[0] for _, cols in lines if cols[1] != "skip"}
    kept, skip_seen = [], set()
    for lane, cols in lines:
        name, code = cols[0], cols[1]
        if code == "skip":
            if name in ran or name in skip_seen:
                continue
            skip_seen.add(name)
        kept.append((rank.get(name, len(rank)), cols[:4] + [lane]))
    kept.sort(key=lambda x: x[0])  # stable: a part's lines keep their lane order and their order within a lane
    os.makedirs(out, exist_ok=True)
    with open(os.path.join(out, "steps.tsv"), "w", encoding="utf-8", newline="") as f:
        f.writelines("\t".join(c.replace("\t", " ") for c in cols) + "\r\n" for _, cols in kept)
    moved, renamed, merged = 0, [], []
    retries = []
    texts = {}
    for lane, ld in lanes:
        for root, _, files in os.walk(ld):
            for fn in files:
                src = os.path.join(root, fn)
                rel = os.path.relpath(src, ld).replace(os.sep, "/")
                if rel in LANE_KEEP:
                    continue
                if rel == "retries.json":
                    for r in load(src) or []:
                        if isinstance(r, dict):
                            retries.append({**r, "lane": lane})
                    continue
                if rel in MERGED_TEXT:
                    with open(src, encoding="utf-8-sig", errors="replace") as f:
                        texts.setdefault(rel, []).append((lane, f.read().splitlines()))
                    continue
                dst = os.path.join(out, *rel.split("/"))
                if os.path.exists(dst):
                    if os.path.getsize(dst) == os.path.getsize(src) and open(dst, "rb").read() == open(src, "rb").read():
                        continue
                    base, ext = os.path.splitext(dst)
                    dst = f"{base}.{lane}{ext}"
                    renamed.append(os.path.relpath(dst, out).replace(os.sep, "/"))
                os.makedirs(os.path.dirname(dst), exist_ok=True)
                os.replace(src, dst)
                moved += 1
    for rel, per in texts.items():
        dst = os.path.join(out, *rel.split("/"))
        os.makedirs(os.path.dirname(dst), exist_ok=True)
        out_lines = []
        if rel.endswith(".tsv"):
            for lane, ls in per:
                for i, ln in enumerate(ls):
                    if i == 0:
                        if not out_lines:
                            out_lines.append(ln + "\tlane")
                        continue
                    if ln.strip():
                        out_lines.append(ln + "\t" + lane)
        else:
            out_lines = [f"{lane} {ln}" for lane, ls in per for ln in ls if ln.strip()]
        with open(dst, "w", encoding="utf-8", newline="") as f:
            f.writelines(ln + "\r\n" for ln in out_lines)
        merged.append(rel)
    if retries:
        with open(os.path.join(out, "retries.json"), "w", encoding="utf-8") as f:
            json.dump(retries, f, indent=2)
        merged.append("retries.json")
    return {"lines": len(kept), "moved": moved, "renamed": renamed, "merged": merged}


def shot_labels(d, part):
    """screenshot file name -> view label, from a demo-check.py report."""
    r = load_last_json(os.path.join(d, part + ".json"))
    if not isinstance(r, list):
        return {}
    return {os.path.basename(v.get("screenshot", "")): (v.get("label") or str(v.get("index", ""))) + ("" if v.get("ok") else " FAIL")
            for v in r if isinstance(v, dict)}


PHONE_TOUR = "Phone: device tour (debug build, the fix by POST /location)"  # T303


def phone_table(p):
    """T303: the phone section's figures as an HTML block for the sheet ('' without a phone run)."""
    if not p:
        return ""
    dev = p.get("device") or {}
    rows = []
    t = p.get("tour") or {}
    if t:
        rows.append(("tour", f"{t.get('viewsOk')}/{t.get('viewsTotal')} views ok, first view {t.get('firstViewS')} s, PSS {t.get('pssMb')} MB"
                     + (f", failed: {', '.join(map(str, t.get('failedViews') or []))}" if t.get("failedViews") else "")))
    st = p.get("startup") or {}
    if st:
        m = st.get("medians") or {}
        rows.append(("startup", f"{st.get('launches')} cold launches; medians: first frame {m.get('firstFrameMs')} ms, map drawn {m.get('fullyLoadedMs')} ms, "
                     f"am start {m.get('amTotalMs')} ms; slowest stages: " + ", ".join(f"{x['stage']} {x['medianMs']} ms" for x in st.get("slowestStages") or [])))
    g = p.get("diagnostics") or {}
    if g.get("error"):
        rows.append(("diagnostics", f"not read: {g['error']}"))
    elif g:
        rows.append(("diagnostics", f"heap {g.get('heapUsedMb')} of {g.get('heapMaxMb')} MB (peak {g.get('peakHeapMb')}), native {g.get('nativeMb')} MB, "
                     f"PSS {g.get('pssMb')} MB, available {g.get('availMemMb')} MB, low memory {g.get('lowMemory')}"))
    r = p.get("release") or {}
    if r.get("unreadable"):
        rows.append(("release install", f"could not re-read: {r['unreadable']}"))
    elif r:
        rows.append(("release install", "not installed" if not r.get("installed") else
                     ("unchanged" if r.get("unchanged") else f"CHANGED: {', '.join(r.get('changed') or [])}")
                     + ("" if r.get("listingSame") is None else f"; data listing {'the same' if r.get('listingSame') else 'changed'}")))
    head = f"Phone: {dev.get('model') or '?'}, Android {dev.get('android') or '?'}"
    return (f"<h2>{html.escape(head)}</h2><table>" + "".join(f"<tr><td>{html.escape(k)}</td><td>{html.escape(v)}</td></tr>" for k, v in rows)
            + "</table>")


def sheet_images(d):
    """(section, label, path relative to d) for every PNG worth looking at, in a fixed order."""
    out = []

    def add(section, pattern, labels=None, label=None):
        # Natural order (view-2 before view-10, 02-x before 08-y; T99: was by length first, which put 08-alive first).
        for p in sorted(glob.glob(os.path.join(d, pattern)), key=lambda s: [int(t) if t.isdigit() else t for t in re.split(r"(\d+)", s)]):
            name = os.path.basename(p)
            out.append((section, label or (labels or {}).get(name) or os.path.splitext(name)[0], os.path.relpath(p, d)))

    add("World tour", os.path.join("tour", "contact-sheet.png"), label="contact sheet")
    add("Device tour", os.path.join("device", "tour*-sheet.png"))
    add("Release smoke tour", os.path.join("release", "*.png"))
    add("First run (release, by taps)", os.path.join("first-run", "*.png"))
    add("First run, no server (release, by taps)", os.path.join("first-run", "direct", "*.png"))  # T105
    for part, title in (("features", "Release features (by taps)"), ("features-sky", "Release features, the sky views (by taps)"),
                        ("recenter", "Recenter (by taps)"),
                        ("diagnostics", "Diagnostics row (by taps)"), ("upgrade", "Upgrade in place"),
                        ("permissions", "Permissions"),
                        ("background", "Background recording under doze"), ("network", "Network: throttled, server killed"),
                        ("update", "In-app update (mock releases API)")):
        add(title, os.path.join("ui", part, "*.png"))
    add("Device matrix", os.path.join("ui", "matrix", "*", "*.png"))
    add("Both units, two phones through a sync peer", os.path.join("ui", "bothunits", "*.png"))  # T139
    add(PHONE_TOUR, os.path.join("phone", "tour-sheet.png"), label="tour sheet")  # T303
    add("Accessibility, offending nodes outlined", os.path.join("a11y", "a11y-sheet.png"), label="a11y sheet")  # T270 (end T270)
    for part, title in (("live", "Live views (serve --live)"), ("demo-static", "Demo tour, static page"),
                        ("demo-serve", "Demo tour, devtool serve")):
        add(title, os.path.join(part, "*.png"), shot_labels(d, part))
    return out


def write_sheet(d, summary, channel, render):
    imgs = sheet_images(d)
    if not imgs and not summary.get("phone"):  # T303: a phone-only rerun's figures still get a sheet
        return None
    parts = []
    section = None
    for sec, label, rel in imgs:
        if sec != section:
            if section is not None:
                parts.append("</div>")
            big = sec in ("World tour", "Device tour", PHONE_TOUR)
            parts.append(f"<h2>{html.escape(sec)}</h2><div class='grid{' big' if big else ''}'>")
            section = sec
        parts.append(f"<figure><img src='{html.escape(rel.replace(os.sep, '/'))}'><figcaption>{html.escape(label)}</figcaption></figure>")
    parts.append("</div>")
    ok = summary["ok"]
    # T292: a part that passed on its retry is marked (amber) in the head and in its row, with the retry's reason.
    reasons = {r["part"]: r.get("reason") for r in summary.get("retried") or []}
    flaky = [k for k, v in summary["parts"].items() if v.get("passedOnRetry")]
    head = (f"<h1>Dystopo sweep {html.escape(summary['sweep'])}: "
            f"<span style='color:{'#1a7f37' if ok else '#c62828'}'>{'all green' if ok else 'FAILED: ' + html.escape(', '.join(summary['failed']))}</span>"
            + (f" <span style='color:#b26a00'>(passed on retry: {html.escape(', '.join(flaky))})</span>" if flaky else "") + "</h1>")

    def state(k, v):
        if v.get("passedOnRetry"):
            why = f": {reasons[k]}" if reasons.get(k) else ""
            return f"<td style='color:#b26a00'>ok on retry{html.escape(why)}</td>"
        runs = f" ({v['runs']} runs)" if v.get("runs") else ""
        # T305: a step passed over (the update part's real-API check when GitHub's quota is spent) is named in the row.
        skipped = "".join(f"; {html.escape(s)} skipped: {html.escape(str(why))}" for s, why in (v.get("skippedSteps") or {}).items())
        return f"<td>{'ok' if v['ok'] else 'FAIL'}{runs}{skipped}</td>"

    def lane(v):  # T402: the lane a part ran in (and the others it also ran in), in a laned sweep
        if not summary.get("lanes"):
            return ""
        also = "".join(f"+{a.get('lane')}" for a in v.get("alsoIn") or [])
        return f"<td>{html.escape(str(v.get('lane', '')) + also)}</td>"

    rows = "".join(f"<tr><td>{html.escape(k)}</td>{state(k, v)}<td>{v['seconds']}</td>{lane(v)}</tr>"
                   for k, v in summary["parts"].items())
    if summary.get("lanes"):
        head += ("<p>Laned: " + html.escape(f"{summary.get('wallSeconds')} s wall; ") + html.escape("; ".join(
            f"{x.get('name')} {x.get('wallSeconds')} s" + (f", emulator peak {x.get('emuPeakGB')} GB" if x.get("emuPeakGB") is not None else "")
            for x in summary["lanes"] if isinstance(x, dict))) + "</p>")
    doc = ("<!doctype html><meta charset='utf-8'><title>Sweep sheet</title><style>"
           "body{font:13px system-ui,sans-serif;margin:16px;background:#fff;color:#222;width:1568px}"
           "h1{font-size:20px}h2{font-size:15px;margin:18px 0 6px}table{border-collapse:collapse}td{padding:1px 10px 1px 0}"
           ".grid{display:grid;grid-template-columns:repeat(var(--cols,6),1fr);gap:6px}.grid.big{grid-template-columns:repeat(var(--bigcols,2),1fr)}"
           "figure{margin:0}img{width:100%;display:block;border:1px solid #ccc}figcaption{font-size:11px;color:#555}"
           f"</style>{head}<table>{rows}</table>{phone_table(summary.get('phone'))}{''.join(parts)}")
    html_path = os.path.join(d, "sheet.html")
    with open(html_path, "w", encoding="utf-8") as f:
        f.write(doc)
    if not render:
        return None
    try:
        from playwright.sync_api import sync_playwright
    except ImportError:
        return None
    png = os.path.join(d, "sheet.png")
    try:
        with sync_playwright() as p:
            launch = {"headless": True}
            if channel:
                launch["channel"] = channel
            b = p.chromium.launch(**launch)
            url = "file:///" + os.path.abspath(html_path).replace(os.sep, "/")
            page = b.new_page(viewport={"width": 1600, "height": 900})
            page.goto(url, wait_until="load")
            fit = fit_sheet(page)
            if fit["scale"] < 1:
                # Still too tall at the most columns: render the same layout with fewer device pixels per CSS pixel
                # (the capture limit is in device pixels; CSS zoom does not shrink what the full-page capture takes).
                page.close()
                page = b.new_page(viewport={"width": 1600, "height": 900}, device_scale_factor=fit["scale"])
                page.goto(url, wait_until="load")
                set_columns(page, fit["columns"], fit["bigColumns"])
            page.screenshot(path=png, full_page=True)
            b.close()
    except Exception as e:  # the sheet is a convenience; never fail the sweep over it
        summary["sheetError"] = str(e)[:300]
        return None
    w, h = png_size(png)
    summary["sheetSize"] = {"width": w, "height": h, **fit, "cut": h is not None and h >= SHEET_CAPTURE_PX}
    return png


# T111: Chrome's full-page capture is at most this tall; a taller page repeats its top and loses its end.
SHEET_CAPTURE_PX = 16384
SHEET_MAX_PX = 16000  # what the sheet is fitted to, with room for rounding


def set_columns(page, cols, big):
    page.evaluate("([c, b]) => { document.body.style.setProperty('--cols', c); document.body.style.setProperty('--bigcols', b); }", [cols, big])


def fit_sheet(page):
    """Fits the open sheet page into SHEET_MAX_PX: more thumbnail columns first; if the most columns are still too
    tall, the device scale factor the caller renders with (`scale`, below 1). Returns the page height before, the
    columns, the big columns, the scale and the fitted height in CSS pixels."""
    height = lambda: page.evaluate("() => document.documentElement.scrollHeight")
    before = height()
    out = {"pageHeight": before, "columns": 6, "bigColumns": 2, "scale": 1.0}
    if before <= SHEET_MAX_PX:
        return out
    for cols, big in ((7, 2), (8, 2), (10, 3), (12, 3)):
        set_columns(page, cols, big)
        out.update(columns=cols, bigColumns=big, fittedHeight=height())
        if out["fittedHeight"] <= SHEET_MAX_PX:
            return out
    out["scale"] = int(SHEET_MAX_PX / out["fittedHeight"] * 1000) / 1000  # rounded down
    return out


def png_size(path):
    """(width, height) from a PNG's header, or (None, None)."""
    try:
        with open(path, "rb") as f:
            head = f.read(24)
        if head[:8] == b"\x89PNG\r\n\x1a\n":
            return int.from_bytes(head[16:20], "big"), int.from_bytes(head[20:24], "big")
    except OSError:
        pass
    return None, None


def changes(d):
    """T259: the before-and-after sheet's `changes` entry from changes.json (tools/sweep-diff.py), or None: the count of
    changed pairs, the pairs compared, the timing pairs, the added and removed shots, the previous sweep's folder name,
    the changed paths and the paths of changes.png and changes.json (relative to the checkout when on its drive)."""
    r = load(os.path.join(d, "changes.json"))
    if not isinstance(r, dict) or "count" not in r:
        return None

    def rel(name):
        p = os.path.join(d, name)
        if not os.path.exists(p):
            return None
        same = os.path.splitdrive(p)[0].lower() == os.path.splitdrive(REPO)[0].lower()
        return (os.path.relpath(p, REPO) if same else p).replace(os.sep, "/")

    # T289 (T288's report): the three --first lists are kept too, so a rerun of the summary does not drop them.
    out = {"count": r["count"], "paired": r.get("paired"), "timing": len(r.get("timing") or []),
           "added": len(r.get("added") or []), "removed": len(r.get("removed") or []),
           "prev": os.path.basename(os.path.normpath(r.get("prev") or "")),
           "changed": [c.get("path") for c in r.get("changed") or []][:40],
           "first": [c.get("path") for c in r.get("changed") or [] if c.get("first")],
           "firstMissing": r.get("firstMissing") or [], "firstUnchanged": r.get("firstUnchanged") or [],
           "firstAdded": r.get("firstAdded") or [],
           "png": rel("changes.png"), "json": rel("changes.json")}
    # T292 (T289's rerun bug, for T295's left-out and unknown lists): every other list in changes.json is kept as it is.
    for k, v in r.items():
        if k not in out and k not in CHANGES_COUNTED and isinstance(v, list):
            out[k] = v
    return out


# changes.json lists the summary counts or rewrites above instead of copying.
CHANGES_COUNTED = ("timing", "added", "removed", "changed", "pages", "renumbered")


def rel_path(p):
    """A path relative to the checkout when on its drive, with forward slashes."""
    same = os.path.splitdrive(p)[0].lower() == os.path.splitdrive(REPO)[0].lower()
    return (os.path.relpath(p, REPO) if same else p).replace(os.sep, "/")


def route_sheet(d, part):
    """T289: the route-sheet part (tools/route-diff.py run): the routes planned, drawn, skipped by name and failed."""
    r = load_last_json(os.path.join(d, "route-sheet.json"))
    if not isinstance(r, dict):
        return {}
    return {"routes": r.get("routes"), "planned": r.get("planned"), "pictures": r.get("pictures"),
            "skipped": [s.get("name") for s in r.get("skipped") or []],
            "noPicture": [s.get("name") for s in r.get("noPicture") or []],
            "failed": r.get("failed") or [], "routeSeconds": r.get("seconds")}


PARTS["route-sheet"] = route_sheet  # T289


def route_changes(d):
    """T289: summary.json's `routeSheet` from route-changes.json (tools/route-diff.py diff), or None: the counts
    (changed, new, skipped, removed, unchanged, failed), the changed routes' names and what moved, the sheet's pages."""
    r = load(os.path.join(d, "route-changes.json"))
    if not isinstance(r, dict):
        return None
    if r.get("error"):
        return {"error": r["error"], "json": rel_path(os.path.join(d, "route-changes.json"))}
    return {"changed": r.get("count", 0), "new": len(r.get("new") or []), "skipped": len(r.get("skipped") or []),
            "removed": len(r.get("removed") or []), "unchanged": len(r.get("unchanged") or []),
            "failed": len(r.get("failed") or []), "prev": os.path.basename(os.path.normpath(r.get("prev") or "")),
            "routes": {c.get("name"): c.get("why") for c in r.get("changed") or []},
            "skippedNames": r.get("skipped") or [],
            "png": [rel_path(p["png"]) for p in r.get("pages") or [] if p.get("png")],
            "json": rel_path(os.path.join(d, "route-changes.json"))}


# T292: a device part is run once more when its first run failed for the machine's sake, never for the build's. The outcome
# codes sweep.ps1's Part function gives a part that lost its emulator, and the device-class lines looked for in the note and
# in what the part wrote (each log's last LOG_TAIL lines, a JSON report's error strings). A golden, test, assertion or budget
# failure matches none of them; a timeout, a skip and a refused boot are never retried (the ceiling already spent).
RETRY_CODES = ("emulator-gone", "guard-stop")
NEVER_RETRIED = ("0", "skip", "timeout", "cap-refused")
DEVICE_LINES = (
    ("device-offline", re.compile(r"\bdevice offline\b", re.I)),
    ("device-not-found", re.compile(r"\bdevice (?:'[^']*' |\"[^\"]*\" )?not found\b|\bno devices/emulators found\b", re.I)),
    # wave 31's features flake: "mkdir /sdcard/Android: Permission denied" right after a guard reboot
    ("adb-permission-denied", re.compile(r"(?:/sdcard|/storage/emulated|\badb\b)[^\r\n]*\bPermission denied\b", re.I)),
    # tools/android-emu.ps1's storage wait (T273) giving up after a boot; its success line ("guest storage ready") is not this
    ("storage-not-ready", re.compile(r"\bguest's storage was not ready\b", re.I)),
)
LOG_TAIL = 100
# Written by the sweep for every part, or by this script: never one part's output.
RETRY_SKIP_FILES = {"steps.tsv", "summary.json", "meta.json", "retries.json", "changes.json", "route-changes.json",
                    "emu-reboots.log", "emu-private.tsv"}


def retry_reason(code, note, texts):
    """Why a part's failed first run is run again, or None. `texts` are (file name, text) pairs. Returns the reason (an
    outcome code, or the name of the device-class line), the line that showed it and where it was."""
    code = str(code)
    if code in RETRY_CODES:
        # The note's clause that says how the emulator went (sweep.ps1's Describe-EmuLost), else its first clause.
        clauses = (note or code).split("; ")
        lost = [c for c in clauses if re.search(r"while the part ran|guard stopped", c)]
        return {"reason": code, "line": (lost or clauses)[0][:300], "file": "steps.tsv"}
    if code in NEVER_RETRIED:
        return None
    for name, text in [("note", note or "")] + list(texts):
        for line in text.splitlines():
            for reason, rx in DEVICE_LINES:
                if rx.search(line):
                    return {"reason": reason, "line": line.strip()[:300], "file": name}
    return None


def json_errors(v, out):
    """Every string under an `error` key of a report, at any depth (a failed step's, the report's own)."""
    if isinstance(v, dict):
        for k, x in v.items():
            if k == "error" and isinstance(x, str):
                out.append(x)
            else:
                json_errors(x, out)
    elif isinstance(v, list):
        for x in v:
            json_errors(x, out)
    return out


def part_files(d, since):
    """(path relative to d, with /) of the text files a part wrote since `since` (epoch seconds), PNGs and earlier runs'
    copies left out."""
    out = []
    for root, dirs, files in os.walk(d):
        rel_root = os.path.relpath(root, d).replace(os.sep, "/")
        if rel_root == "retry" or rel_root.startswith("retry/"):
            continue
        for f in files:
            if f in RETRY_SKIP_FILES or not f.lower().endswith((".log", ".json", ".txt")):
                continue
            p = os.path.join(root, f)
            try:
                if os.path.getmtime(p) < since:
                    continue
            except OSError:
                continue
            out.append(f if rel_root == "." else rel_root + "/" + f)
    return sorted(out)


def part_texts(d, rels):
    """(file, text) per file: a JSON report's error strings, else the log's last LOG_TAIL lines."""
    texts = []
    for rel in rels:
        p = os.path.join(d, rel)
        if rel.lower().endswith(".json"):
            r = load_last_json(p)
            if r is not None:
                texts.append((rel, "\n".join(json_errors(r, []))))
                continue
        try:
            with open(p, encoding="utf-8-sig", errors="replace") as f:
                texts.append((rel, "".join(f.readlines()[-LOG_TAIL:])))
        except OSError:
            pass
    return texts


def retry_check(d, part, code, since, seconds, note):
    """sweep.ps1's question after a device part's failed first run: retry it? When yes, the files the run wrote are copied
    to retry/<part>/ (the retry overwrites them; PNGs are not copied, so no sheet or diff sees them) and the decision is
    appended to retries.json, which the summary reads. Returns {"retry": bool, ...the reason, line and file}."""
    rels = part_files(d, since)
    why = retry_reason(code, note, part_texts(d, rels))
    if not why:
        return {"retry": False}
    import shutil
    keep = os.path.join(d, "retry", part)
    for rel in rels:
        dst = os.path.join(keep, *rel.split("/"))
        try:
            os.makedirs(os.path.dirname(dst), exist_ok=True)
            shutil.copy2(os.path.join(d, *rel.split("/")), dst)
        except OSError:
            pass  # a file a server still holds; the rest are kept
    entry = {"part": part, **why, "code": str(code), "seconds": seconds, "logs": "retry/" + part}
    path = os.path.join(d, "retries.json")
    done = load(path)
    with open(path, "w", encoding="utf-8") as f:
        json.dump((done if isinstance(done, list) else []) + [entry], f, indent=2)
    return {"retry": True, **why}


def ran_parts(d):
    """part -> the number of lines it has in a sweep folder's steps.tsv that are not skips."""
    n = {}
    for name, code, _, _, lane in read_steps(d, lanes=True):
        if code != "skip" and name != "diff":
            n[(name, lane)] = n.get((name, lane), 0) + 1
    out = {}
    for (name, _), c in n.items():  # T402: a part booted in two lanes (device-boot) ran once in each, not twice
        out[name] = max(out.get(name, 0), c)
    return out


def reruns(d, depth=0):
    """part -> how many times it was run again: the extra lines of this folder's steps.tsv (the sweep's own retry), plus,
    when meta.json names the folder this sweep reruns (`rerunOf`, sweep.ps1 -RerunOf), one for each part that also ran there
    and that folder's own count, followed back up to 10 folders."""
    ran = ran_parts(d)
    out = {k: v - 1 for k, v in ran.items() if v > 1}
    meta = load(os.path.join(d, "meta.json"))
    prev = meta.get("rerunOf") if isinstance(meta, dict) else None
    if prev and depth < 10 and os.path.isdir(prev):
        before, earlier = ran_parts(prev), reruns(prev, depth + 1)
        for k in ran:
            if k in before:
                out[k] = out.get(k, 0) + 1 + earlier.get(k, 0)
    return out


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("dir")
    ap.add_argument("--channel", default="chrome", help="playwright browser channel for the sheet; '' for bundled chromium")
    ap.add_argument("--no-sheet", action="store_true", help="write sheet.html only, no PNG")
    # T292: sweep.ps1's retry question (no summary is written): the part, its outcome code, when its run started (epoch s),
    # its seconds and a file holding its steps.tsv note. Prints {"retry": true|false, "reason", "line", "file"}.
    ap.add_argument("--retry-check", metavar="PART", help=argparse.SUPPRESS)
    ap.add_argument("--code", default="", help=argparse.SUPPRESS)
    ap.add_argument("--since", type=float, default=0.0, help=argparse.SUPPRESS)
    ap.add_argument("--seconds", type=float, default=None, help=argparse.SUPPRESS)
    ap.add_argument("--note-file", default="", help=argparse.SUPPRESS)
    # T402: tools/sweep-lanes.ps1's merge (no summary is written): the lanes' folders into this one. Prints its counts.
    ap.add_argument("--merge-lanes", action="store_true", help=argparse.SUPPRESS)
    ap.add_argument("--lane", action="append", default=[], metavar="NAME=DIR", help=argparse.SUPPRESS)
    a = ap.parse_args()
    d = os.path.abspath(a.dir)
    if a.merge_lanes:
        lanes = [tuple(x.split("=", 1)) for x in a.lane if "=" in x]
        print(json.dumps(merge_lanes(d, [(n, os.path.abspath(p)) for n, p in lanes])))
        return 0
    if a.retry_check:
        note = ""
        if a.note_file:
            try:
                with open(a.note_file, encoding="utf-8-sig", errors="replace") as f:
                    note = f.read()
            except OSError:
                pass
        print(json.dumps(retry_check(d, a.retry_check, a.code, a.since, a.seconds, note)))
        return 0
    steps = read_steps(d, lanes=True)
    summary = {"sweep": os.path.basename(os.path.normpath(d)).removeprefix("sweep-"), "ok": True, "failed": [],
               "skipped": [], "parts": {}}
    meta = load(os.path.join(d, "meta.json"))
    if isinstance(meta, dict):
        summary.update({k: meta[k] for k in ("host", "commit", "noDevice", "startedAt") if k in meta})
        if isinstance(meta.get("lanes"), list):  # T402: the laned sweep's lanes and its wall time
            summary["lanes"] = meta["lanes"]
            if meta.get("wallSeconds") is not None:
                summary["wallSeconds"] = meta["wallSeconds"]
    total = 0.0
    # T292: a part retried by the sweep has two lines; the last one decides, the earlier ones are kept under `earlier`.
    runs = {}
    for name, code, secs, note, lane in steps:
        if code == "skip":
            summary["skipped"].append(name + (f" ({note})" if note else ""))
            continue
        try:
            seconds = round(float(secs), 1)
        except ValueError:
            seconds = None
        total += seconds or 0
        runs.setdefault(name, []).append((code, seconds, note, lane))
    for name, all_lines in runs.items():
        # T402: a part that ran in more than one lane is decided by its first lane's lines; the others go under alsoIn.
        first_lane = all_lines[0][3]
        lines = [(c, s, n) for c, s, n, ln in all_lines if ln == first_lane]
        others = {}
        for c, s, n, ln in all_lines:
            if ln != first_lane:
                others[ln] = (c, s, n)  # the lane's last line decides there
        code, seconds, note = lines[-1]
        ok = code == "0" and all(c == "0" for c, _, _ in others.values())
        entry = {"ok": ok, "seconds": seconds}
        if code != "0":
            entry["exit"] = code
        if not ok:
            summary["failed"].append(name)
        if note:
            entry["note"] = note
        if first_lane:
            entry["lane"] = first_lane
        if others:
            entry["alsoIn"] = [{"lane": ln, "ok": c == "0", "seconds": s, **({"exit": c} if c != "0" else {}), **({"note": n} if n else {})}
                               for ln, (c, s, n) in others.items()]
        if len(lines) > 1:
            entry["runs"] = len(lines)
            entry["earlier"] = [{"exit": c, "seconds": s, "note": n} for c, s, n in lines[:-1]]
            if ok and any(c != "0" for c, _, _ in lines[:-1]):
                entry["passedOnRetry"] = True  # flaky: the sheet marks it
        fn = PARTS.get(name)
        if fn:
            try:
                entry.update(fn(d, name))
            except Exception as e:  # a report in an unexpected shape is reported, not fatal
                entry["summaryError"] = str(e)[:200]
        entry["ok"] = ok  # the exit code decides; a part's own "ok" field never overrides it
        summary["parts"][name] = entry
    if not steps:
        summary["failed"].append("no steps.tsv")
    summary["ok"] = not summary["failed"]
    summary["totalSeconds"] = round(total, 1)
    # T292: each retry the sweep made (retries.json) with its first run, and the reruns per part whatever the cause.
    retried = []
    for r in load(os.path.join(d, "retries.json")) or []:
        if isinstance(r, dict) and r.get("part"):
            p = summary["parts"].get(r["part"]) or {}
            retried.append({"part": r["part"], "reason": r.get("reason"), "line": r.get("line"), "file": r.get("file"),
                            "firstRun": {"exit": r.get("code"), "seconds": r.get("seconds")}, "logs": r.get("logs"),
                            "passedOnRetry": bool(p.get("passedOnRetry"))})
    summary["retried"] = retried
    summary["reruns"] = reruns(d)
    if isinstance(meta, dict) and meta.get("rerunOf"):
        summary["rerunOf"] = os.path.basename(os.path.normpath(meta["rerunOf"]))
    try:
        ph = phone(d)  # T303: before the sheet, which shows it
    except Exception as e:  # a report in an unexpected shape is reported, not fatal (as for the parts)
        ph = {"summaryError": str(e)[:200]}
    if ph:
        summary["phone"] = ph
    sheet = write_sheet(d, summary, a.channel, not a.no_sheet)
    if sheet:
        rel = os.path.relpath(sheet, REPO) if os.path.splitdrive(sheet)[0].lower() == os.path.splitdrive(REPO)[0].lower() else sheet
        summary["sheet"] = rel.replace(os.sep, "/")
    ch = changes(d)  # T259: kept when the summary is written again after sweep-diff.py
    if ch:
        summary["changes"] = ch
    rc = route_changes(d)  # T289: the route sheet's counts against the previous sweep
    if rc:
        summary["routeSheet"] = rc
    with open(os.path.join(d, "summary.json"), "w", encoding="utf-8") as f:
        json.dump(summary, f, indent=2)
    print(json.dumps(summary, indent=2))
    return 0 if summary["ok"] else 1


if __name__ == "__main__":
    sys.exit(main())
