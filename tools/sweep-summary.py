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
adb or /sdcard "Permission denied", the guest's storage not ready, adb's daemon gone; DEVICE_LINES below), asking this script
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
T481, the gate (ADR 0024's amendment of 2026-12-11): every red part gets `kind` `product` or `tool` (tool: a part's ceiling,
a guard stop, an emulator gone, a refused boot, an error outside the part's program, a failed restore after it, a missing
budget, a DEVICE_LINES line, the diff, the sweep's own error; `toolReason` says which). A product red whose one failed step's
error matches an entry of tools/sweep-known.json (`--known-file`; {id, part, step, signature: {error: a regex, bounds:
[{group, measure: value|spread, min, max}]}, finding, until: a wave}) with its finding in the checkout and `until` not
before this sweep's wave (`--wave`, else the folder's `-w<n>`, else meta.json `wave`, else tools/startup-judged.json's
lastClose + 1) reads `state` `known-red` with `known` (the entry, the figures measured); another signature, a missing
finding or an expired entry stays red with `knownMiss` saying why. T555: a part stopped at its ceiling stays a tool red,
and its failed steps (the report's, else its err.log's `[ui]` lines) are matched the same way: `knownInTimeout` when every
one matched (the sheet names them), else `knownMiss`. The device tour's timing flake (FLAKES): an earlier run
failed only on timing checks (settled, idle, contours) with each failed view's slowest contour tile at most FLAKE_RATIO
(1.5) times the budget, and the last run clean: `ok` true with `flaked` (the rule, the views, the ratios), recorded once in
retries.json. `failed` holds the reds left, `knownRed`, `flaked`, `productRed` and `toolRed` the rest; `verdict` is green,
product-red or tool-red, and the sheet's first line says which.
Prints the summary JSON; exit 1 on a product red, 3 on tool reds alone, 0 otherwise (known-red and flaked parts included).
T486, the durations: with `--prev <the previous sweep folder>` (sweep.ps1 passes its -Prev) each part that took more than
1.25 times its previous figure and at least 30 s more prints a line after the JSON, `WARN duration: <part> took N s, R times
its P s in <folder> (same machine, <label>)`, ending "; the PC may have been shared (not recorded)" until both sweeps carry
a part's `sharedWith`; `summary.json` `durations` has the lines, `grown`, `compared` and `skipped` (per part: red, retried,
not run in the previous sweep, a -RerunOf folder, the PC was shared). Both folders must record the same machine label
(meta.json `machine`, else `startupBudget.machine`), else `durations.note` says why nothing was compared. Never a red; the
exit is unchanged.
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
                    **({"error": s["error"][:300]} if s.get("error") else {}),  # T557: a tour that stopped part way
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
    out = {"steps": {s.get("step"): "skipped" if s.get("skipped") and not s.get("ok") and not s.get("error") else s.get("ok") for s in steps}}
    if r.get("knownDefects"):
        out["knownDefects"] = r["knownDefects"]
    skipped = {s.get("step"): s["skipped"] for s in steps if s.get("skipped")}  # T305: a step passed over, with its reason
    if skipped:
        out["skippedSteps"] = skipped
    notes = {s.get("step"): s["notes"] for s in steps if s.get("notes")}  # T583a: no fault, but a number to be seen growing
    if notes:
        out["notes"] = notes
    bad = next((s for s in steps if not s.get("ok") and (s.get("error") or not s.get("skipped"))), None)  # T583a: a fault in a step skipped in part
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


# T454: the two-maps part's restores around it and its memory trace (sweep.ps1, two-maps-fixture.py restore, two-maps-part.py)
def two_maps(d, part):
    """`restore` (after the part, two-maps/restore.json) and `restoreBefore`: ok, the part's exit and what was left; `memory`:
    the table's trace, each line's collector, private GB and app PSS MB, with the peak private bytes and where it was."""
    out = {}
    for key, name in (("restoreBefore", "restore-before.json"), ("restore", "restore.json")):
        r = load_last_json(os.path.join(d, "two-maps", name))
        if isinstance(r, dict):
            out[key] = {k: r.get(k) for k in ("ok", "when", "partExit", "fixtureLeft", "asideLeft", "packs", "error") if k in r}
    t = load_last_json(os.path.join(d, "two-maps", "table.json"))
    mem = [m for m in ((t or {}).get("memory") or []) if isinstance(m, dict)] if isinstance(t, dict) else []
    if mem:
        out["memory"] = [{k: m.get(k) for k in ("after", "seconds", "privateGb", "appPssMb")} for m in mem]
        peak = max((m for m in mem if isinstance(m.get("privateGb"), (int, float))), key=lambda m: m["privateGb"], default=None)
        if peak:
            out["memoryPeak"] = {"privateGb": peak["privateGb"], "after": peak.get("after")}
    return out
# end T454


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
    "two-maps": two_maps,  # T454
    "areas": ui_part,  # T571
    "routes": tour_part,
    "search": tour_part,
    "apk-strings": apk_strings,
    "features": ui_part,
    "features-sky": ui_part,  # T353: the features part's second half
    "features-routes": ui_part,  # T473: the route build under the download's notification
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


def read_steps(d):
    steps = []
    try:
        with open(os.path.join(d, "steps.tsv"), encoding="utf-8-sig") as f:
            for line in f:
                cols = line.rstrip("\r\n").split("\t")
                if len(cols) >= 3 and cols[0]:
                    steps.append(cols + [""] * (4 - len(cols)))
    except OSError:
        pass
    return steps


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
                        ("features-routes", "The route network built under the download's notification"),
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
    # T481: the first line says which gate the sweep met (green, product red, tool red only), known-red and flaked named.
    colour = {"green": "#1a7f37", "tool-red": "#b26a00"}.get(summary.get("verdict"), "#c62828")
    head = (f"<h1>Dystopo sweep {html.escape(summary['sweep'])}: "
            f"<span style='color:{colour}'>{html.escape(head_line(summary))}</span>"
            + (f" <span style='color:#b26a00'>(passed on retry: {html.escape(', '.join(flaky))})</span>" if flaky else "") + "</h1>")

    def state(k, v):
        if v.get("state") == "known-red":  # T481
            kn = v.get("known") or {}
            return f"<td style='color:#b26a00'>known-red: {html.escape(str(kn.get('id')))} ({html.escape(str(kn.get('finding')))}, until wave {kn.get('until')})</td>"
        if v.get("flaked"):  # T481
            return f"<td style='color:#b26a00'>flaked: {html.escape(v['flaked'].get('rule', ''))}</td>"
        if not v["ok"] and v.get("kind"):  # T481
            known = "".join(f"; {k['step']} known: {k['id']}" for k in v.get("knownInTimeout") or [])  # T555
            why = f" ({v['toolReason']}{known})" if v.get("toolReason") else ""
            runs = f" ({v['runs']} runs)" if v.get("runs") else ""
            return f"<td>FAIL{runs}, {html.escape(v['kind'])}{html.escape(why)}</td>"
        if v.get("passedOnRetry"):
            why = f": {reasons[k]}" if reasons.get(k) else ""
            return f"<td style='color:#b26a00'>ok on retry{html.escape(why)}</td>"
        runs = f" ({v['runs']} runs)" if v.get("runs") else ""
        # T305: a step passed over (the update part's real-API check when GitHub's quota is spent) is named in the row.
        skipped = "".join(f"; {html.escape(s)} skipped: {html.escape(str(why))}" for s, why in (v.get("skippedSteps") or {}).items())
        return f"<td>{'ok' if v['ok'] else 'FAIL'}{runs}{skipped}</td>"

    rows = "".join(f"<tr><td>{html.escape(k)}</td>{state(k, v)}<td>{v['seconds']}</td></tr>"
                   for k, v in summary["parts"].items())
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
           "firstAdded": r.get("firstAdded") or [], "firstLeftOut": r.get("firstLeftOut") or [],  # T481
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


def roads_fitness(d, part):
    """T436: layer B's fitness line (tools/roads-fitness.py): the verdict, the build stamps, the changes outside their bands."""
    r = load_last_json(os.path.join(d, "roads-fitness.json"))
    if not isinstance(r, dict):
        return {}
    return {"verdict": r.get("verdict"), "build": r.get("build"), "baselineBuild": r.get("baselineBuild"),
            "counts4d": r.get("counts4d"), "changes": [c.get("figure") for c in r.get("changes") or []]}


PARTS["roads-fitness"] = roads_fitness  # T436 (end T436)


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
    # T486's features-routes blip, folded by T492: adb's own server gone mid-part ("* daemon still not running",
    # "cannot connect to daemon"), the machine's and never the build's
    ("adb-daemon", re.compile(r"\bdaemon still not running\b|\bcannot connect to daemon\b", re.I)),
    # T498: sweep.ps1's LAN check after a features or network step that needs the sweep's server (Test-LanSync): the server
    # answered on the host and the emulator got nothing at the host's LAN address
    ("lan-unreachable", re.compile(r"\bthe emulator could not reach the sweep's server\b", re.I)),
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
    for name, code, _, _ in read_steps(d):
        if code != "skip" and name != "diff":
            n[name] = n.get(name, 0) + 1
    return n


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


# T481: a sweep that is red only for a new product fault (the owner, 2026-12-09). Every red part gets a `kind`: `tool` when
# the machine or the harness failed it (a part's ceiling, a guard stop, an emulator gone, a refused boot, an error outside
# the part's own program, a failed restore after it, a missing budget, a device-class line of DEVICE_LINES, the diff, the
# sweep's own error line), else `product`. A failed step whose error matches an entry of tools/sweep-known.json (the
# coordinator's alone; each names its finding and an `until` wave) reads `known-red`; a timing failure inside FLAKE_RATIO of
# its budget whose next run was clean reads `flaked` (FLAKES). Neither is in `failed`. The exit: 0 when nothing else is red,
# 1 on any product red, 3 on tool reds alone (ADR 0024's amendment of 2026-12-11).
KNOWN_FILE = os.path.join(REPO, "tools", "sweep-known.json")
TOOL_CODES = ("timeout", "guard-stop", "emulator-gone", "cap-refused", "error", "after-failed", "no-budget", "running")
TOOL_PARTS = ("diff", "sweep")
FLAKE_RATIO = 1.5
EXIT_PRODUCT, EXIT_TOOL = 1, 3


def sweep_wave(d, given=None):
    """The wave a sweep belongs to, for the known entries' `until`: --wave, else the folder's `-w<n>` (sweep-20261209-w56),
    else meta.json `wave`, else the wave after tools/startup-judged.json's lastClose (the close in progress). None when
    nothing says."""
    if given:
        return int(given)
    m = re.search(r"-w(\d+)(?:\D|$)", os.path.basename(os.path.normpath(d)))
    if m:
        return int(m.group(1))
    meta = load(os.path.join(d, "meta.json"))
    if isinstance(meta, dict) and isinstance(meta.get("wave"), int):
        return meta["wave"]
    judged = load(os.path.join(REPO, "tools", "startup-judged.json"))
    if isinstance(judged, dict) and isinstance(judged.get("lastClose"), int):
        return judged["lastClose"] + 1
    return None


def load_known(path):
    """(entries, error): tools/sweep-known.json's `entries`; a missing file is no entries, an unreadable one an error
    (every known-red then reads red)."""
    if not os.path.exists(path):
        return [], None
    r = load(path)
    if not isinstance(r, dict) or not isinstance(r.get("entries"), list):
        return [], f"{os.path.basename(path)} is not a JSON object with `entries`"
    return [e for e in r["entries"] if isinstance(e, dict)], None


NUMBER = re.compile(r"-?\d+(?:\.\d+)?")


def measure(kind, text):
    """A signature bound's figure from a regex group: `value` (its first number) or `spread` (the largest of its numbers
    less the smallest). None when the group holds no number."""
    nums = [float(x) for x in NUMBER.findall(text or "")]
    if not nums:
        return None
    return round(max(nums) - min(nums), 3) if kind == "spread" else nums[0]


def signature_match(sig, error):
    """(matched, figures or the reason it did not): `sig` is {"error": a regex searched in the step's error, "bounds":
    [{"group", "measure": value|spread, "min", "max"}]}; every bound must hold."""
    try:
        m = re.search(sig.get("error") or "", error or "", re.S)
    except re.error as e:
        return False, f"bad regex: {e}"
    if not m:
        return False, "the error does not match the signature"
    figures = {}
    for b in sig.get("bounds") or []:
        try:
            text = m.group(b.get("group") or 0)
        except IndexError:  # an unknown group name
            return False, f"no group {b.get('group')!r} in the signature"
        v = measure(b.get("measure") or "value", text)
        name = f"{b.get('group') or 'match'}.{b.get('measure') or 'value'}"
        figures[name] = v
        if v is None:
            return False, f"{name}: no number"
        if b.get("max") is not None and v > b["max"]:
            return False, f"{name} {v:g} over its bound {b['max']:g}"
        if b.get("min") is not None and v < b["min"]:
            return False, f"{name} {v:g} under its bound {b['min']:g}"
    return True, figures


def known_red(part, entry, entries, wave, repo=REPO):
    """(the `known` record, None) when the part's one failed step matches an unexpired entry with its finding on disk;
    (None, why not) otherwise. Only a part whose program failed by its own exit code (a number) can be known-red."""
    cands = [e for e in entries if e.get("part") == part]
    if not cands:
        return None, None
    failed = [s for s, ok in (entry.get("steps") or {}).items() if ok is False]
    if len(failed) != 1:
        return None, f"{len(failed)} steps failed; a known entry covers one" if failed else "no failed step named"
    step = failed[0]
    error = entry.get("error") or ""
    if not error.startswith(step + ":"):
        return None, f"the error is not step {step}'s"
    why = f"no entry for step {step}"
    for e in cands:
        if e.get("step") != step:
            continue
        ok, figures = signature_match(e.get("signature") or {}, error)
        if not ok:
            why = f"{e.get('id')}: {figures}"
            continue
        finding = e.get("finding") or ""
        if not finding or not os.path.isfile(os.path.join(repo, finding)):
            why = f"{e.get('id')}: its finding {finding or '(none)'} is not in the checkout"
            continue
        until = e.get("until")
        if not isinstance(until, int):
            why = f"{e.get('id')}: no `until` wave"
            continue
        if wave is None or wave > until:
            why = f"{e.get('id')}: expired (until wave {until}, this sweep's wave {wave if wave is not None else 'unknown'})"
            continue
        return {"id": e.get("id"), "step": step, "finding": finding, "until": until, "wave": wave, "measured": figures}, None
    return None, why


UI_STEP_LINE = re.compile(r"^\[ui\] ([\w-]+): (?:ok|skipped: .*|FAILED (.*))$")


def timeout_known(d, part, entry, entries, wave, repo=REPO):
    """T555: a part stopped at its ceiling stays a tool red, but each step that failed before the kill is matched against the
    known entries: `knownInTimeout` lists the matches when every failed step matched, else `knownMiss` says why not. The
    steps are the report's, else the err.log's `[ui] <step>: ok|FAILED <error>` lines (a part killed by its PID wrote none)."""
    r = load_last_json(os.path.join(d, part + ".json"))
    steps = [(s.get("step"), s.get("ok"), s.get("error")) for s in (r.get("steps") or []) if isinstance(s, dict)] if isinstance(r, dict) else []
    if not steps:
        try:
            with open(os.path.join(d, part + ".err.log"), encoding="utf-8", errors="replace") as f:
                steps = [(m.group(1), m.group(2) is None, m.group(2)) for m in map(UI_STEP_LINE.match, f.read().splitlines()) if m]
        except OSError:
            return
    entry.pop("knownInTimeout", None)
    failed = {name: err for name, ok, err in steps if ok is False}  # a step printed twice: its last line
    matches, misses = [], []
    for name, err in failed.items():
        k, why = known_red(part, {"steps": {name: False}, "error": f"{name}: {err}"}, entries, wave, repo)
        if k:
            matches.append(k)
        else:
            misses.append(why or f"no entry for step {name}")
    if misses:
        entry["knownMiss"] = "; ".join(misses)
    elif matches:
        entry["knownInTimeout"] = matches


# T481: the timing checks of a device tour view (tools/android-check.py): a half-loaded screenshot, a map not idle, a contour
# tile over its budget. Any other failed check (an assertion, a golden, a count) is never a flake.
TIMING_CHECKS = ("settled", "idle", "contours")


def device_tour_flake(d, entry):
    """The `flaked` record when the device tour's earlier runs failed only on timing within FLAKE_RATIO of the contour budget
    (the view's slowest contour tile against contourBudgetMs) and its last run was clean; else None."""
    dev = os.path.join(d, "device")
    nums = sorted(int(m.group(1)) for p in glob.glob(os.path.join(dev, "tour*.json"))
                  if (m := re.match(r"^tour(\d+)\.json$", os.path.basename(p))))
    if len(nums) < 2:
        return None
    reports = {n: load(os.path.join(dev, f"tour{n}.json")) for n in nums}
    last = reports[nums[-1]]
    if not isinstance(last, dict) or last.get("ok") is not True:
        return None
    views = []
    for n in nums[:-1]:
        r = reports[n]
        if not isinstance(r, dict):
            return None
        if r.get("ok") is True:
            continue
        if not (r.get("glyphs") or {}).get("ok") or any((r.get(k) or {}).get("ok", True) is False
                                                       for k in ("backgroundStep", "directStep", "cardsStep", "offlineStep")):
            return None
        budget = r.get("contourBudgetMs")
        bad = [v for v in r.get("views") or [] if isinstance(v, dict) and not v.get("ok")]
        if not bad or not isinstance(budget, (int, float)) or budget <= 0:
            return None
        for v in bad:
            failed = [k for k, ok in (v.get("checks") or {}).items() if ok is False]
            worst = (v.get("contours") or {}).get("maxMs")
            if not failed or any(k not in TIMING_CHECKS for k in failed) or not isinstance(worst, (int, float)):
                return None
            ratio = round(worst / budget, 3)
            if ratio > FLAKE_RATIO:
                return None
            views.append({"run": n, "view": v.get("label"), "failed": failed, "maxMs": worst, "budgetMs": budget, "ratio": ratio})
    if not views:
        return None
    return {"rule": f"run 1 over by at most {FLAKE_RATIO:g}x its budget and run {nums[-1]} clean", "views": views,
            "cleanRun": nums[-1]}


FLAKES = {"device-tour": device_tour_flake}


def tool_reason(d, name, code, note, entry):
    """Why a red part is the tool's (a short reason), or None for a product red."""
    if name in TOOL_PARTS:
        return f"the {name} step"
    if code in TOOL_CODES:
        return code
    if entry.get("summaryError"):
        return "the summary could not read its report"
    texts = [("error", str(entry.get("error") or ""))]
    for rel in (name + ".err.log", name + ".json"):
        if os.path.exists(os.path.join(d, rel)):
            texts += part_texts(d, [rel])
    why = retry_reason(code, note, texts)
    return f"{why['reason']}: {why['line'][:160]}" if why else None


def judge(d, summary, entries, known_error, wave, repo=REPO):
    """T481: per red part its `kind`, `known` or `flaked`; then `failed` (the reds left), `knownRed`, `flaked`, `productRed`,
    `toolRed`, `verdict` and `exit`. Idempotent, so sweep-diff.py calls it again after it folds the diff's part in."""
    parts = summary["parts"]
    failed, known, flaked, product, tool = [], [], [], [], []
    for name, entry in parts.items():
        if entry.get("flaked"):  # judged flaked earlier (this runs again after the diff)
            flaked.append(name)
            continue
        if entry.get("ok"):
            entry.pop("kind", None)
            continue
        code = str(entry.get("exit", ""))
        reason = tool_reason(d, name, code, entry.get("note") or "", entry)
        if reason:
            entry["kind"], entry["toolReason"] = "tool", reason
        else:
            entry["kind"] = "product"
            entry.pop("toolReason", None)
        if entry["kind"] == "product" and name in FLAKES:
            f = FLAKES[name](d, entry)
            if f:
                entry.update(ok=True, flaked=f, state="flaked")
                entry.pop("kind", None)
                flaked.append(name)
                continue
        if entry["kind"] == "product" and NUMBER.fullmatch(code or ""):
            k, why = known_red(name, entry, entries, wave, repo) if not known_error else (None, known_error)
            if k:
                entry.update(known=k, state="known-red")
                known.append(name)
                continue
            if why:
                entry["knownMiss"] = why
        if code == "timeout" and not known_error:  # T555: the steps it ran still meet the known entries
            timeout_known(d, name, entry, entries, wave, repo)
        entry["state"] = "red"
        failed.append(name)
        (product if entry["kind"] == "product" else tool).append(name)
    for extra in summary.get("failed") or []:  # a line with no part of its own ("no steps.tsv")
        if extra not in parts and extra not in failed:
            failed.append(extra)
            tool.append(extra)
    # The known-red parts first, in the summary and on the sheet.
    summary["parts"] = {**{k: parts[k] for k in known}, **{k: v for k, v in parts.items() if k not in known}}
    summary.update(failed=failed, knownRed=known, flaked=flaked, productRed=product, toolRed=tool, ok=not failed,
                   verdict="product-red" if product else ("tool-red" if tool else "green"),
                   exit=EXIT_PRODUCT if product else (EXIT_TOOL if tool else 0), wave=wave)
    if known_error:
        summary["knownFileError"] = known_error
    return summary


def rejudge(d, summary):
    """T481: the verdict again over a summary already written (sweep-diff.py after it folds the diff's part in), with the
    known file and the wave the summary recorded."""
    path = summary.get("knownFile") or KNOWN_FILE
    entries, known_error = load_known(path if os.path.isabs(path) else os.path.join(REPO, path))
    return judge(d, summary, entries, known_error, summary.get("wave") if summary.get("wave") is not None else sweep_wave(d))


def record_flakes(d, summary):
    """T481: every flake in retries.json (once per part), as a retry the sweep did not have to make."""
    path = os.path.join(d, "retries.json")
    done = load(path)
    done = done if isinstance(done, list) else []
    have = {r.get("part") for r in done if isinstance(r, dict) and r.get("reason") == "timing-flake"}
    new = []
    for name in summary.get("flaked") or []:
        if name in have:
            continue
        f = summary["parts"][name]["flaked"]
        v = (f.get("views") or [{}])[0]
        new.append({"part": name, "reason": "timing-flake", "flaked": True,
                    "line": f"{v.get('view')}: {', '.join(v.get('failed') or [])} at {v.get('maxMs')} ms against {v.get('budgetMs')} ms "
                            f"({v.get('ratio')}x); run {f.get('cleanRun')} clean",
                    "file": f"device/tour{v.get('run')}.json", "code": summary["parts"][name].get("exit"),
                    "seconds": summary["parts"][name].get("seconds"), "logs": "device"})
    if new:
        with open(path, "w", encoding="utf-8") as fh:
            json.dump(done + new, fh, indent=2)


def head_line(summary):
    """The sheet's first line: which gate the sweep met."""
    extra = "; ".join(x for x in (
        f"known-red: {', '.join(summary.get('knownRed') or [])}" if summary.get("knownRed") else "",
        f"flaked: {', '.join(summary.get('flaked') or [])}" if summary.get("flaked") else "") if x)
    if summary.get("notRun"):  # T572b
        extra = "; ".join(x for x in (extra, "not run: " + ", ".join(f"{p} {s}" for p, m in summary["notRun"].items() for s in m)) if x)
    v = summary.get("verdict")
    if v == "product-red":
        return f"PRODUCT RED (exit 1): {', '.join(summary.get('productRed') or [])}" + (
            f"; tool red: {', '.join(summary['toolRed'])}" if summary.get("toolRed") else "") + (f"; {extra}" if extra else "")
    if v == "tool-red":
        return f"TOOL RED only (exit 3, rerun these parts): {', '.join(summary.get('toolRed') or [])}" + (f"; {extra}" if extra else "")
    return "GREEN (exit 0)" + (f": {extra}" if extra else "")
# end T481


# T486: each part's time against the previous sweep (--prev, sweep.ps1 -Prev). A part that took more than GROWTH_RATIO
# times its previous figure, and at least GROWTH_MIN_S more, gets a warning line with both figures; it is never a red and
# changes no exit. Compared only when both sweeps record the same machine label (meta.json `machine`, else
# `startupBudget.machine`), and only for a part that ran once and exited 0 in both, was not run again in a -RerunOf folder,
# and was not marked shared (`sharedWith`, the idea of 2026-11-26, when it exists); without that mark the line says the PC
# may have been shared.
GROWTH_RATIO = 1.25
GROWTH_MIN_S = 30.0
NOT_PARTS = ("diff", "sweep")


def machine_label(d):
    meta = load(os.path.join(d, "meta.json"))
    if not isinstance(meta, dict):
        return None
    budget = meta.get("startupBudget") if isinstance(meta.get("startupBudget"), dict) else {}
    label = str(meta.get("machine") or budget.get("machine") or "").strip()
    return label or None


def part_runs(d):
    """part -> (last exit code, its seconds or None, the number of lines), from a sweep folder's steps.tsv; skips left out."""
    out = {}
    for name, code, secs, _ in read_steps(d):
        if code == "skip" or name in NOT_PARTS:
            continue
        try:
            seconds = float(secs)
        except ValueError:
            seconds = None
        n = out.get(name, (None, None, 0))[2]
        out[name] = (code, seconds, n + 1)
    return out


def shared_marks(d):
    """part -> its `sharedWith` from a sweep folder's summary.json, for the parts that carry the key."""
    s = load(os.path.join(d, "summary.json"))
    parts = s.get("parts") if isinstance(s, dict) else None
    return {k: v.get("sharedWith") for k, v in (parts or {}).items() if isinstance(v, dict) and "sharedWith" in v}


def durations(d, prev, cur_shared=None):
    """The comparison with the previous sweep folder: {prev, machine, prevMachine, compared, grown, skipped, warnings}."""
    name = os.path.basename(os.path.normpath(prev))
    res = {"prev": name, "machine": machine_label(d), "prevMachine": machine_label(prev), "compared": 0, "grown": [],
           "skipped": {}, "warnings": []}
    if not os.path.isfile(os.path.join(prev, "steps.tsv")):
        res["note"] = f"no comparison: {name} has no steps.tsv"
        return res
    if not res["machine"] or not res["prevMachine"]:
        res["note"] = "no comparison: the machine label is not recorded in " + " or ".join(
            n for n, m in (("this sweep", res["machine"]), (name, res["prevMachine"])) if not m)
        return res
    if res["machine"] != res["prevMachine"]:
        res["note"] = f"no comparison: {name} ran on {res['prevMachine']}, this sweep on {res['machine']}"
        return res
    now, before = part_runs(d), part_runs(prev)
    rerun_here = bool((load(os.path.join(d, "meta.json")) or {}).get("rerunOf"))
    rerun_there = bool((load(os.path.join(prev, "meta.json")) or {}).get("rerunOf"))
    shared_now = shared_marks(d) if cur_shared is None else cur_shared
    shared_then = shared_marks(prev)
    for part, (code, secs, n) in now.items():
        old = before.get(part)
        why = ""
        if not old:
            why = "not run in the previous sweep"
        elif code != "0" or old[0] != "0":
            why = "red" + ("" if code != "0" else " in the previous sweep")
        elif n > 1 or old[2] > 1:
            why = "retried" + ("" if n > 1 else " in the previous sweep")
        elif rerun_here or rerun_there:
            why = "a -RerunOf folder" + ("" if rerun_here else "'s figure in the previous sweep")
        elif shared_now.get(part) or shared_then.get(part):
            why = "the PC was shared"
        elif secs is None or not old[1]:
            why = "no seconds"
        if why:
            res["skipped"][part] = why
            continue
        res["compared"] += 1
        if secs > old[1] * GROWTH_RATIO and secs - old[1] >= GROWTH_MIN_S:
            known = part in shared_now and part in shared_then
            g = {"part": part, "seconds": round(secs, 1), "prevSeconds": round(old[1], 1), "ratio": round(secs / old[1], 2)}
            res["grown"].append(g)
            res["warnings"].append(
                f"WARN duration: {part} took {g['seconds']} s, {g['ratio']} times its {g['prevSeconds']} s in {name} "
                f"(same machine, {res['machine']})" + ("" if known else "; the PC may have been shared (not recorded)"))
    return res
# end T486


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("dir")
    ap.add_argument("--channel", default="chrome", help="playwright browser channel for the sheet; '' for bundled chromium")
    ap.add_argument("--no-sheet", action="store_true", help="write sheet.html only, no PNG")
    # T481: the known entries (tools/sweep.ps1 -KnownFile) and the sweep's wave for their `until` (else from the folder's name).
    ap.add_argument("--known-file", default=KNOWN_FILE, help="the known-red entries (default tools/sweep-known.json)")
    ap.add_argument("--wave", type=int, default=None, help="this sweep's wave, for the known entries' until")
    # T486: the previous sweep folder (sweep.ps1 -Prev): a part that grew more than a quarter prints a warning line.
    ap.add_argument("--prev", default="", help="the previous sweep folder, for the duration warnings (never a red)")
    # T292: sweep.ps1's retry question (no summary is written): the part, its outcome code, when its run started (epoch s),
    # its seconds and a file holding its steps.tsv note. Prints {"retry": true|false, "reason", "line", "file"}.
    ap.add_argument("--retry-check", metavar="PART", help=argparse.SUPPRESS)
    ap.add_argument("--code", default="", help=argparse.SUPPRESS)
    ap.add_argument("--since", type=float, default=0.0, help=argparse.SUPPRESS)
    ap.add_argument("--seconds", type=float, default=None, help=argparse.SUPPRESS)
    ap.add_argument("--note-file", default="", help=argparse.SUPPRESS)
    a = ap.parse_args()
    d = os.path.abspath(a.dir)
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
    steps = read_steps(d)
    # T481: the verdict and its lists first, so the summary's first lines say which gate the sweep met.
    summary = {"sweep": os.path.basename(os.path.normpath(d)).removeprefix("sweep-"), "verdict": None, "exit": None, "ok": True,
               "knownRed": [], "flaked": [], "failed": [], "productRed": [], "toolRed": [], "wave": None, "skipped": [], "notRun": {}, "parts": {}}
    meta = load(os.path.join(d, "meta.json"))
    if isinstance(meta, dict):
        summary.update({k: meta[k] for k in ("host", "machine", "commit", "noDevice", "startedAt") if k in meta})
        if isinstance(meta.get("startupBudget"), dict):  # T454: the startup part's plan on this PC (run, skip or no-budget)
            summary["startupBudget"] = meta["startupBudget"]
    total = 0.0
    # T292: a part retried by the sweep has two lines; the last one decides, the earlier ones are kept under `earlier`.
    runs = {}
    for name, code, secs, note in steps:
        if code == "skip":
            summary["skipped"].append(name + (f" ({note})" if note else ""))
            continue
        try:
            seconds = round(float(secs), 1)
        except ValueError:
            seconds = None
        total += seconds or 0
        runs.setdefault(name, []).append((code, seconds, note))
    for name, lines in runs.items():
        code, seconds, note = lines[-1]
        ok = code == "0"
        entry = {"ok": ok, "seconds": seconds}
        if not ok:
            entry["exit"] = code
            summary["failed"].append(name)
        if note:
            entry["note"] = note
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
        if entry.get("skippedSteps"):  # T572b: green says nothing of them
            summary["notRun"][name] = entry["skippedSteps"]
    if not steps:
        summary["failed"].append("no steps.tsv")
    # T481: kinds, known-red and flaked parts, the verdict and the exit; each flake goes into retries.json.
    known_path = os.path.abspath(a.known_file)
    entries, known_error = load_known(known_path)
    summary["knownFile"] = rel_path(known_path)
    judge(d, summary, entries, known_error, sweep_wave(d, a.wave))
    record_flakes(d, summary)
    summary["totalSeconds"] = round(total, 1)
    # T292: each retry the sweep made (retries.json) with its first run, and the reruns per part whatever the cause.
    retried = []
    for r in load(os.path.join(d, "retries.json")) or []:
        if isinstance(r, dict) and r.get("part"):
            p = summary["parts"].get(r["part"]) or {}
            retried.append({"part": r["part"], "reason": r.get("reason"), "line": r.get("line"), "file": r.get("file"),
                            "firstRun": {"exit": r.get("code"), "seconds": r.get("seconds")}, "logs": r.get("logs"),
                            "passedOnRetry": bool(p.get("passedOnRetry")), **({"flaked": True} if r.get("flaked") else {})})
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
    if a.prev:  # T486: the duration warnings, after the JSON; never a red, the exit unchanged
        summary["durations"] = durations(d, os.path.abspath(a.prev),
                                         {k: v.get("sharedWith") for k, v in summary["parts"].items() if "sharedWith" in v})
    with open(os.path.join(d, "summary.json"), "w", encoding="utf-8") as f:
        json.dump(summary, f, indent=2)
    print(json.dumps(summary, indent=2))
    du = summary.get("durations") or {}
    for line in du.get("warnings") or []:
        print(line)
    if du.get("note"):
        print(f"[summary] durations: {du['note']}")
    return summary["exit"]


if __name__ == "__main__":
    sys.exit(main())
