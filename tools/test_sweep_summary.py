"""T147: sweep-summary.py offline: load_last_json with log text around a report, and the both-units part's four
screenshots (both phones after each carry); T154: the diagnostics part; T268: the startup part; T270: the a11y part;
T289: `changes` keeps the diff's three --first lists on a rerun, the route-sheet part and `routeSheet`'s counts;
T292: the retry's classification on fixture logs of each device class, each outcome code and failures never retried,
`--retry-check`, `retried`, `reruns` (with -RerunOf), the sheet's mark, other changes.json lists kept, and sweep.ps1's
-ListParts order against its Part calls.

    python -I tools/test_sweep_summary.py
    python -I -m unittest discover -s tools -p test_sweep_summary.py
"""
import contextlib
import importlib.util
import io
import json
import os
import shutil
import sys
import tempfile
from unittest import mock

here = os.path.dirname(os.path.abspath(__file__))
spec = importlib.util.spec_from_file_location("sweep_summary", os.path.join(here, "sweep-summary.py"))
summary = importlib.util.module_from_spec(spec)
spec.loader.exec_module(summary)

d = tempfile.mkdtemp(prefix="t147-summary-")
try:
    def write(name, text):
        p = os.path.join(d, name)
        with open(p, "w", encoding="utf-8") as f:
            f.write(text)
        return p

    report = {"ok": True, "steps": [{"step": "peer", "ok": True, "a": {"code": 200}}, {"step": "last", "ok": False, "error": "x"}],
              "screenshots": []}
    body = json.dumps(report, indent=2)

    # The report alone, and with a BOM (PowerShell's redirection writes one).
    assert summary.load_last_json(write("plain.json", body)) == report
    assert summary.load_last_json(write("bom.json", "﻿" + body)) == report
    # Log text before the report: the report, not its last inner object (the step), which the old reverse scan returned.
    log = "[ui] peer: ok\n[ui] last: FAILED x\nwarning: {not json} and [brackets] and {\"k\": 1}\n"
    assert summary.load_last_json(write("before.json", log + body)) == report
    # Log text after it too, and an earlier JSON value: the last top-level value wins.
    assert summary.load_last_json(write("around.json", '{"early": true}\n' + log + body + "\n[ui] done\n")) == report
    # A list report, and a file with no JSON at all.
    assert summary.load_last_json(write("list.json", "log line\n[1, {\"a\": [2]}]\n")) == [1, {"a": [2]}]
    assert summary.load_last_json(write("none.json", "only {log} text [here]\n")) is None
    assert summary.load_last_json(os.path.join(d, "missing.json")) is None

    # The both-units part: each carry's `pngs` holds both phones; the summary lists all four, in the order taken.
    shots = os.path.join(d, "ui", "bothunits")
    os.makedirs(shots)
    names = ["01-a-on-to-b-b.png", "02-a-on-to-b-a.png", "03-b-off-to-a-a.png", "04-b-off-to-a-b.png"]
    for n in names:
        open(os.path.join(shots, n), "wb").close()
    p = {n: os.path.join(shots, n) for n in names}
    both = {"part": "bothunits", "ok": True, "peer": "http://10.0.2.2:8783", "steps": [
        {"step": "peer", "ok": True}, {"step": "baseline", "ok": True},
        {"step": "a-on-to-b", "ok": True, "value": "on", "dstAfter": {"bothUnits": True}, "png": p[names[0]],
         "pngs": {"b": p[names[0]], "a": p[names[1]]}},
        {"step": "b-off-to-a", "ok": True, "value": "off", "dstAfter": {"bothUnits": False}, "png": p[names[2]],
         "pngs": {"a": p[names[2]], "b": p[names[3]]}}],
        "screenshots": [p[names[0]], p[names[2]]]}
    write("bothunits.json", "[ui] peer: ok\n" + json.dumps(both, indent=1))  # with a log line before it
    got = summary.bothunits(d, "bothunits")
    assert got["screenshots"] == ["ui/bothunits/" + n for n in names], got
    assert got["carries"]["a-on-to-b"]["dstBothUnits"] is True and got["carries"]["b-off-to-a"]["dstBothUnits"] is False, got
    assert got["peer"] == "http://10.0.2.2:8783" and "error" not in got, got

    # T154: the diagnostics part (android-ui.py diagnostics on the release build): the row's numbers, how the
    # force-stopped session ended, its screenshots on the sheet, and the first failed step as the error.
    dshots = os.path.join(d, "ui", "diagnostics")
    os.makedirs(dshots)
    open(os.path.join(dshots, "02-diagnostics.png"), "wb").close()
    diag = {"part": "diagnostics", "ok": True, "sdk": 35, "steps": [
        {"step": "install", "ok": True}, {"step": "row", "ok": True, "heapsize": "576m", "now": {"Max heap": "576 MB"}},
        {"step": "copy", "ok": True}, {"step": "refresh", "ok": True},
        {"step": "after-force-stop", "ok": True, "last": {"Ended": "force-stopped", "Peak heap": "80 MB"}}, {"step": "alive", "ok": True}]}
    write("diagnostics.json", "[ui] install: ok\n" + json.dumps(diag))
    got = summary.PARTS["diagnostics"](d, "diagnostics")
    assert got["heapsize"] == "576m" and got["lastAfterForceStop"]["Ended"] == "force-stopped" and got["sdk"] == 35, got
    assert got["steps"]["after-force-stop"] is True and "error" not in got, got
    assert ("Diagnostics row (by taps)", "02-diagnostics", os.path.join("ui", "diagnostics", "02-diagnostics.png")) in summary.sheet_images(d)
    diag["steps"][4] = {"step": "after-force-stop", "ok": False, "error": "after the force-stop: ended"}
    write("diagnostics.json", json.dumps(diag))
    assert summary.PARTS["diagnostics"](d, "diagnostics")["error"] == "after-force-stop: after the force-stop: ended"

    # T305: a step passed over is named with its reason (the update part's real-API check when GitHub's quota is spent).
    write("update.json", json.dumps({"part": "update", "ok": True, "steps": [{"step": "survived", "ok": True},
                                                                         {"step": "real-api", "ok": True, "skipped": "quota spent"}]}))
    got = summary.PARTS["update"](d, "update")
    assert got["skippedSteps"] == {"real-api": "quota spent"} and "error" not in got, got

    # T572b: one that did not run and does not say ok: named, not red, and the summary's own list and first line have it.
    write("areas.json", json.dumps({"part": "areas", "ok": True, "steps": [{"step": "blocks-area", "ok": True},
                                                                           {"step": "blocks-move", "ok": None, "skipped": "no --old-apk"}]}))
    got = summary.PARTS["areas"](d, "areas")
    assert got == {"steps": {"blocks-area": True, "blocks-move": "skipped"}, "skippedSteps": {"blocks-move": "no --old-apk"}}, got
    # T583a: one that ran in part and found a fault there is the part's error, and its reason stays named.
    assert summary.ui_steps({"steps": [{"step": "pieces-on-use", "ok": False, "skipped": "in part: x", "error": "a hole was not built"}]}) == {
        "steps": {"pieces-on-use": False}, "skippedSteps": {"pieces-on-use": "in part: x"}, "error": "pieces-on-use: a hole was not built"}
    # T583a: what a green step noted is named with it
    assert summary.ui_steps({"steps": [{"step": "blocks-move", "ok": True, "notes": ["after: 3 tiles stay loose: a b c"]}, {"step": "grant", "ok": True, "notes": []}]}) == {
        "steps": {"blocks-move": True, "grant": True}, "notes": {"blocks-move": ["after: 3 tiles stay loose: a b c"]}}
    with tempfile.TemporaryDirectory() as e:
        with open(os.path.join(e, "steps.tsv"), "w", encoding="utf-8") as f:
            f.write("areas\t0\t12.0\t\n")
        shutil.copy(os.path.join(d, "areas.json"), e)
        with contextlib.redirect_stdout(io.StringIO()), mock.patch.object(sys, "argv", ["sweep-summary.py", e, "--no-sheet"]):
            code = summary.main()
        with open(os.path.join(e, "summary.json"), encoding="utf-8") as f:
            s = json.load(f)
        assert s["notRun"] == {"areas": {"blocks-move": "no --old-apk"}} and s["ok"] and s["verdict"] == "green" and not code, (code, s)
        assert summary.head_line(s) == "GREEN (exit 0): not run: areas blocks-move", summary.head_line(s)

    # T154: the device tour's runs name the views whose tiles check counted a tile served before the baseline.
    os.makedirs(os.path.join(d, "device"))
    tour = {"viewsOk": 2, "viewsTotal": 2, "views": [
        {"label": "region-z8", "ok": True, "seconds": 12.0, "tiles": {"dem": {"served": 1}, "osm": {"served": 0, "servedBeforeBaseline": 1}}},
        {"label": "region-z10", "ok": True, "tiles": {"dem": {"served": 4}, "osm": {"served": 3}}}]}
    write(os.path.join("device", "tour1.json"), json.dumps(tour))
    runs = summary.device_tour(d, "device-tour")["runs"]
    assert runs[0]["servedBeforeBaseline"] == {"region-z8": {"osm": 1}} and "failedViews" not in runs[0], runs
    # T305: the frames' sidecars (tour1-0.place.json) are not runs; a run that died before its report is listed with its log's last line.
    write(os.path.join("device", "tour1-0.place.json"), json.dumps({"area": "rainier", "basis": "camera"}))
    write(os.path.join("device", "tour1-1-cards-glance.place.json"), json.dumps({"area": "rainier", "basis": "camera"}))
    write(os.path.join("device", "tour2.stdout.json"), "")
    write(os.path.join("device", "tour2.err.log"), "quiet device after 6.3 s\nzlib.error: Error -5 while decompressing data\n")
    runs = summary.device_tour(d, "device-tour")["runs"]
    assert [r["run"] for r in runs] == [1, 2] and runs[0]["viewsOk"] == 2, runs
    assert runs[1]["viewsOk"] is None and runs[1]["noReport"].startswith("zlib.error"), runs

    # T268: the startup part's table (android-startup.py --budget's report), the reasons when red, the seeded store.
    assert summary.PARTS["startup"](d, "startup") == {}, "no report, no entry"
    rep = {"mode": "cold", "launches": [{}, {}, {}, {}, {}],
           "medians": {"amTotalMs": 3505, "firstFrameMs": 3369, "fullyLoadedMs": 4642, "longestStallMs": 0, "launchOverheadMs": 6.7},
           "seed": {"tracks": 52, "tracksImported": 0, "seedPoints": 26000, "packs": ["dem.pmtiles", "osm.pmtiles"], "seconds": 0.4},
           "budget": {"set": {"date": "2026-11-13", "from": ["a", "b"]}, "factor": 1.25, "red": True,
                      "reasons": ["stage composition: median 1049.5 ms over its ceiling of 500 ms"], "undeclared": [],
                      "rows": [{"name": "firstFrameMs", "kind": "frame", "medianMs": 3369, "ceilingMs": 4212, "status": "ok"},
                               {"name": "composition", "kind": "stage", "medianMs": 1049.5, "ceilingMs": 500, "status": "over"}]}}
    write("startup.json", json.dumps(rep, indent=1))
    got = summary.PARTS["startup"](d, "startup")
    assert got["table"][1] == {"name": "composition", "kind": "stage", "medianMs": 1049.5, "ceilingMs": 500, "status": "over"}, got
    assert got["red"] is True and got["reasons"] == rep["budget"]["reasons"] and got["launches"] == 5, got
    assert got["seed"] == {"tracks": 52, "seedPoints": 26000, "packs": ["dem.pmtiles", "osm.pmtiles"], "seconds": 0.4}, got
    assert got["medians"]["firstFrameMs"] == 3369 and got["budgetSet"]["date"] == "2026-11-13" and "error" not in got, got
    del rep["budget"]
    write("startup.json", json.dumps(rep))
    assert summary.PARTS["startup"](d, "startup")["error"] == "no budget in the report"

    # T270: the a11y part (android-a11y.py --baseline): counts per screen, a skipped screen's reason, the new findings, the sheet.
    assert summary.PARTS["a11y"](d, "a11y") == {}, "no report, no entry"
    new = {"screen": "route:2.0", "kind": "under48", "label": "Fit", "boundsDp": [100, 100, 130, 120]}
    rep = {"part": "a11y", "ok": False, "fontScales": [1.0, 2.0], "screensChecked": 1, "seconds": 260.4,
           "totals": {"under48": 1, "contrast": 2},
           "screens": [{"screen": "route:2.0", "counts": {"under48": 1, "contrast": 2}, "findings": [{}]},
                       {"screen": "share:2.0", "skipped": "RuntimeError: POST /share/start: 500"}],
           "skipped": ["share:2.0"], "baseline": {"file": "tools/a11y-baseline.json", "entries": 40, "matched": 2, "new": [new], "gone": []}}
    write("a11y.json", "[a11y] map:1.0: ...\n" + json.dumps(rep))
    got = summary.PARTS["a11y"](d, "a11y")
    assert got["screens"]["route:2.0"] == {"under48": 1, "contrast": 2} and got["screens"]["share:2.0"] == {"skipped": "RuntimeError: POST /share/start: 500"}, got
    assert got["baseline"] == {"entries": 40, "matched": 2, "new": 1, "gone": 0} and got["new"] == [new] and got["skipped"] == ["share:2.0"], got
    assert "unsteady" not in got, got
    # T381: a screen whose layout moved across its frame is a line of the part's summary, with what moved.
    rep["screens"].append({"screen": "recording-stale-unfolded:2.0", "counts": {}, "unsteady": ["Hide", "Waypoint"]})
    write("a11y.json", json.dumps(rep))
    assert summary.PARTS["a11y"](d, "a11y")["unsteady"] == {"recording-stale-unfolded:2.0": ["Hide", "Waypoint"]}
    # end T381
    write("a11y.json", json.dumps({"part": "a11y", "ok": False, "error": "RuntimeError: no debug server"}))
    assert summary.PARTS["a11y"](d, "a11y") == {"error": "RuntimeError: no debug server"}
    os.makedirs(os.path.join(d, "a11y"))
    open(os.path.join(d, "a11y", "a11y-sheet.png"), "wb").close()
    assert ("Accessibility, offending nodes outlined", "a11y sheet", os.path.join("a11y", "a11y-sheet.png")) in summary.sheet_images(d)

    # T289 (T288's report): `changes` keeps the diff's three --first lists when the summary is written again.
    write("changes.json", json.dumps({"count": 1, "paired": 3, "changed": [{"path": "ui/features/drive-fuel.png", "first": ["drive"]}],
                                      "added": [], "removed": [], "prev": "x/sweep-1", "firstMissing": ["nosuchscreen"],
                                      "firstUnchanged": ["settings"], "firstAdded": ["ui/features/drive-row.png"]}))
    ch = summary.changes(d)
    assert ch["firstMissing"] == ["nosuchscreen"] and ch["firstUnchanged"] == ["settings"], ch
    assert ch["firstAdded"] == ["ui/features/drive-row.png"] and ch["first"] == ["ui/features/drive-fuel.png"], ch
    write("changes.json", json.dumps({"count": 0, "changed": []}))
    assert summary.changes(d)["firstMissing"] == [] and summary.changes(d)["firstAdded"] == []
    # ... through main(): a rerun over a folder whose changes.json carries the lists writes them into summary.json.
    write("changes.json", json.dumps({"count": 0, "changed": [], "firstMissing": ["nosuchscreen"], "firstUnchanged": [], "firstAdded": []}))
    write("steps.tsv", "sync-sim\t0\t1.0\t\nroute-sheet\t0\t104.0\t\n")

    # T289: the route-sheet part's entry and summary.json's routeSheet counts.
    write("route-sheet.json", "[route-sheet] a: 1 m\n" + json.dumps(
        {"routes": 4, "planned": 3, "pictures": 2, "skipped": [{"name": "grand-canyon-hike", "why": "no out/grand-canyon-outdoors.pmtiles"}],
         "noPicture": [{"name": "b", "why": "no DEM pack"}], "failed": [], "seconds": 12.5}))
    got = summary.PARTS["route-sheet"](d, "route-sheet")
    assert got == {"routes": 4, "planned": 3, "pictures": 2, "skipped": ["grand-canyon-hike"], "noPicture": ["b"],
                   "failed": [], "routeSeconds": 12.5}, got
    assert summary.route_changes(d) is None, "no route-changes.json, no entry"
    write("route-changes.json", json.dumps({"prev": "C:/x/sweep-1", "count": 1, "changed": [{"name": "a", "why": ["timeS", "line"]}],
                                            "new": ["c"], "removed": [], "unchanged": ["b"], "skipped": ["grand-canyon-hike"],
                                            "failed": [], "pages": [{"png": os.path.join(d, "route-changes.png")}]}))
    rc = summary.route_changes(d)
    assert (rc["changed"], rc["new"], rc["skipped"], rc["removed"], rc["unchanged"], rc["failed"]) == (1, 1, 1, 0, 1, 0), rc
    assert rc["routes"] == {"a": ["timeS", "line"]} and rc["prev"] == "sweep-1" and rc["png"][0].endswith("route-changes.png"), rc
    import subprocess, sys
    subprocess.run([sys.executable, "-I", os.path.join(here, "sweep-summary.py"), d, "--no-sheet"], check=False, capture_output=True)
    with open(os.path.join(d, "summary.json"), encoding="utf-8") as f:
        s = json.load(f)
    assert s["changes"]["firstMissing"] == ["nosuchscreen"], s.get("changes")
    assert s["routeSheet"]["changed"] == 1 and s["parts"]["route-sheet"]["planned"] == 3, s
    write("route-changes.json", json.dumps({"error": "boom"}))
    assert summary.route_changes(d)["error"] == "boom"

    # T292 (T295's lists, T289's rerun bug): any other list in changes.json is kept on a rerun of the summary.
    write("changes.json", json.dumps({"count": 0, "changed": [], "leftOut": ["ui/features/a.png"], "unknown": ["device/b.png"],
                                      "renumbered": [{"x": 1}]}))
    ch = summary.changes(d)
    assert ch["leftOut"] == ["ui/features/a.png"] and ch["unknown"] == ["device/b.png"] and "renumbered" not in ch, ch

    # T292: the retry. Fixture logs of each device class, each outcome code, and failures that are never retried.
    import time
    r = os.path.join(d, "retry-fixtures")
    os.makedirs(os.path.join(r, "ui", "features"))
    os.makedirs(os.path.join(r, "device"))

    def put(rel, text, mtime=None):
        p = os.path.join(r, *rel.split("/"))
        with open(p, "w", encoding="utf-8") as f:
            f.write(text)
        if mtime is not None:
            os.utime(p, (mtime, mtime))

    device_class = {
        "device-offline": ("release.err.log", "Open-View 1\nadb.exe: error: device offline\n"),
        "device-not-found": ("routes.err.log", "error: device 'emulator-5560' not found\n"),
        "adb-permission-denied": ("features.json", "[ui] install-map: FAILED\n" + json.dumps(
            {"ok": False, "steps": [{"step": "install-map", "ok": False, "error": "mkdir /sdcard/Android: Permission denied"}]})),
        "storage-not-ready": ("device/emu.err.log", "the guest's storage was not ready 180 s after sys.boot_completed (pm path android: '')\n"),
        "adb-daemon": ("features-routes.err.log", "* daemon still not running\nerror: cannot connect to daemon\n"),  # T486, folded by T492
        # T498: sweep.ps1's LAN check (Test-LanSync) after features' sync step, its verdict line in the part's lan log
        "lan-unreachable": ("features-lan.log", "verdict: the emulator could not reach the sweep's server at the host's LAN address, port 8984 "
                                                "(the host could; 10.0.2.2 from the emulator answered)\n"),
    }
    for reason, (rel, text) in device_class.items():
        got = summary.retry_reason("1", "emulator private 4.4 GB at the start", [(rel, text)])
        assert got and got["reason"] == reason and got["file"] == rel, (reason, got)
    # The outcome codes of sweep.ps1's Part: retried on the code alone, the line is the note's first clause.
    for code in ("emulator-gone", "guard-stop"):
        # The order sweep.ps1 writes (T292's sweep): the memory clause and retry counts first, then how the emulator went.
        got = summary.retry_reason(code, "emulator private 4.7 GB at the start, peak 5.1 GB, none at the end; captureRetries 52; "
                                         "emulator-5560 stopped while the part ran, not by its guard; the part's own result: 1", [])
        assert got == {"reason": code, "line": "emulator-5560 stopped while the part ran, not by its guard", "file": "steps.tsv"}, got
    # T498: the LAN check's other verdicts are no device line: the failure stands as the part's.
    for v in ("LAN check after sync (features-lan.log): the emulator reached the host's LAN address, port 8984 afterwards: the failure stands as the part's",
              "LAN check after setup (network-lan.log): the server answered neither at the host's LAN address, port 8985 nor at 127.0.0.1 on the host: the server's, not the network's"):
        assert summary.retry_reason("1", v, []) is None, v
    assert summary.retry_reason("1", "LAN check after sync (features-lan.log): the emulator could not reach the sweep's server at the host's LAN address, port 8984", [])["reason"] == "lan-unreachable"
    # A device-class line in the note (a body that threw) is enough too.
    assert summary.retry_reason("error", "adb -s emulator-5560 shell getprop failed: error: device offline", [])["reason"] == "device-offline"
    # Never retried: an assertion, a golden, a test, a budget; a timeout, a skip or a refused boot even with a device line;
    # the success line of the storage wait, and a "Permission denied" that is not the device's.
    never = [("1", "", [("release.json", json.dumps({"ok": False, "probeOk": False, "error": "probe /dem: 200, expected 402"}))]),
             ("1", "", [("check.log", "StyleParityTest > golden rainier-z13 FAILED\nAssertionError: expected 0 differing pixels\n")]),
             ("1", "", [("startup.json", json.dumps({"budget": {"red": True, "reasons": ["stage composition: over its ceiling"]}}))]),
             ("1", "rebooted emulator-5560 before release; guest storage ready 4.3 s after sys.boot_completed", []),
             ("1", "", [("x.log", "PermissionError: [Errno 13] Permission denied: 'C:/tmp/x'\n")]),
             ("timeout", "timed out at its ceiling of 900 s; error: device offline", []),
             ("skip", "error: device offline", []), ("cap-refused", "", [("e.log", "device offline")]), ("0", "", [])]
    for code, note, texts in never:
        assert summary.retry_reason(code, note, texts) is None, (code, note, texts)
    # A recovered device error early in a long log is not the failure: only the last LOG_TAIL lines are read.
    t0 = time.time()
    put("tour.log", "error: device offline\n" + "".join(f"[tour] view {i}: ok\n" for i in range(summary.LOG_TAIL + 5)) + "AssertionError: 3 views failed\n", t0 - 3600)
    assert summary.retry_reason("1", "", summary.part_texts(r, ["tour.log"])) is None
    put("tour.log", "error: device offline\nAssertionError: 3 views failed\n", t0 - 3600)
    assert summary.retry_reason("1", "", summary.part_texts(r, ["tour.log"]))["reason"] == "device-offline"

    # retry_check over a folder: only files written since the run started count, the first run's text files are copied to
    # retry/<part>/ (no PNG), and retries.json records it; an assertion is not retried and leaves no record.
    put("release.err.log", "adb.exe: error: device offline\n", t0 - 3600)  # an older sweep's line: not this run's
    put("features.json", "[ui] install-map: FAILED\n" + json.dumps({"ok": False, "steps": [{"step": "x", "ok": False, "error": "wrong card: 12 km, expected 13 km"}]}))
    assert summary.retry_check(r, "features", "1", t0 - 1, 40.0, "") == {"retry": False}
    assert not os.path.exists(os.path.join(r, "retries.json"))
    put("features.err.log", "Traceback ...\nsubprocess error: adb: error: failed to copy: remote couldn't create file: Permission denied\n")
    with open(os.path.join(r, "ui", "features", "01-map.png"), "wb") as f:
        f.write(b"png")
    got = summary.retry_check(r, "features", "1", t0 - 1, 40.0, "emulator private 4.4 GB")
    assert got["retry"] and got["reason"] == "adb-permission-denied" and got["file"] == "features.err.log", got
    assert os.path.exists(os.path.join(r, "retry", "features", "features.err.log"))
    assert os.path.exists(os.path.join(r, "retry", "features", "features.json"))
    assert not os.path.exists(os.path.join(r, "retry", "features", "ui", "features", "01-map.png")), "no PNG copied"
    assert not os.path.exists(os.path.join(r, "retry", "features", "release.err.log")), "an older file is not this run's"
    # The copies under retry/ are never read again as the part's own files.
    assert summary.part_files(r, t0 - 1) == ["features.err.log", "features.json"], summary.part_files(r, t0 - 1)
    # The CLI: one JSON line, retries.json appended (a second retry of another part).
    import subprocess, sys
    put("device/note.txt", "emulator-5560 stopped while the part ran, not by its guard (no stop line); the part's own result: 1")
    out = subprocess.run([sys.executable, "-I", os.path.join(here, "sweep-summary.py"), r, "--retry-check", "release", "--code",
                          "emulator-gone", "--since", str(t0 - 1), "--seconds", "61.5", "--note-file", os.path.join(r, "device", "note.txt")],
                         capture_output=True, text=True, check=True).stdout
    assert json.loads(out)["reason"] == "emulator-gone", out
    with open(os.path.join(r, "retries.json"), encoding="utf-8") as f:
        rec = json.load(f)
    assert [(x["part"], x["reason"], x["code"]) for x in rec] == [("features", "adb-permission-denied", "1"), ("release", "emulator-gone", "emulator-gone")], rec

    # The summary of that folder: each retried part's two lines (the last decides), `retried` and `reruns`, the sheet's mark.
    put("steps.tsv", "release\temulator-gone\t61.5\tretried once (emulator-gone: ...)\nrelease\t0\t120.0\tthe retry\n"
                     "features\t1\t40.0\tretried once (adb-permission-denied: ...)\nfeatures\t1\t300.0\tthe retry\n"
                     "recenter\t0\t50.0\t\nmatrix\tskip\t0\tneeds -Matrix\n")
    subprocess.run([sys.executable, "-I", os.path.join(here, "sweep-summary.py"), r, "--no-sheet"], check=False, capture_output=True)
    with open(os.path.join(r, "summary.json"), encoding="utf-8") as f:
        s = json.load(f)
    rel_, feat = s["parts"]["release"], s["parts"]["features"]
    assert rel_["ok"] and rel_["passedOnRetry"] and rel_["runs"] == 2 and rel_["earlier"][0]["exit"] == "emulator-gone", rel_
    assert not feat["ok"] and "passedOnRetry" not in feat and feat["runs"] == 2, feat
    assert s["failed"] == ["features"] and not s["ok"] and s["totalSeconds"] == 571.5, s
    assert [(x["part"], x["reason"], x["passedOnRetry"], x["firstRun"]["exit"]) for x in s["retried"]] == [
        ("features", "adb-permission-denied", False, "1"), ("release", "emulator-gone", True, "emulator-gone")], s["retried"]
    assert s["reruns"] == {"release": 1, "features": 1}, s["reruns"]
    with open(os.path.join(r, "sheet.html"), encoding="utf-8") as f:
        page = f.read()
    assert "ok on retry: emulator-gone" in page and "passed on retry: release" in page and "FAIL (2 runs)" in page, page[:600]
    # A sweep with no retry has an empty `retried` and `reruns`.
    clean = os.path.join(d, "retry-clean")
    os.makedirs(clean)
    with open(os.path.join(clean, "steps.tsv"), "w", encoding="utf-8") as f:
        f.write("probe\t0\t4.0\t\n")
    subprocess.run([sys.executable, "-I", os.path.join(here, "sweep-summary.py"), clean, "--no-sheet"], check=False, capture_output=True)
    with open(os.path.join(clean, "summary.json"), encoding="utf-8") as f:
        s = json.load(f)
    assert s["retried"] == [] and s["reruns"] == {} and "rerunOf" not in s, s

    # -RerunOf: a -Only rerun into a second folder counts against the first, and follows the first's own rerunOf.
    second = os.path.join(d, "sweep-rerun")
    os.makedirs(second)
    with open(os.path.join(second, "steps.tsv"), "w", encoding="utf-8") as f:
        f.write("features\t0\t290.0\t\nrecenter\t0\t40.0\t\nprobe\t0\t5.0\t\n")
    with open(os.path.join(second, "meta.json"), "w", encoding="utf-8") as f:
        json.dump({"rerunOf": r}, f)
    third = os.path.join(d, "sweep-rerun2")
    os.makedirs(third)
    with open(os.path.join(third, "steps.tsv"), "w", encoding="utf-8") as f:
        f.write("features\t0\t280.0\t\n")
    with open(os.path.join(third, "meta.json"), "w", encoding="utf-8") as f:
        json.dump({"rerunOf": second}, f)
    # features: retried in the first (1), rerun in the second (+1); recenter ran in the first; probe did not (not a rerun).
    assert summary.reruns(second) == {"features": 2, "recenter": 1}, summary.reruns(second)
    assert summary.reruns(third) == {"features": 3}, summary.reruns(third)
    subprocess.run([sys.executable, "-I", os.path.join(here, "sweep-summary.py"), third, "--no-sheet"], check=False, capture_output=True)
    with open(os.path.join(third, "summary.json"), encoding="utf-8") as f:
        s = json.load(f)
    assert s["rerunOf"] == "sweep-rerun" and s["reruns"] == {"features": 3}, s

    # sweep.ps1 -ListParts: its $runOrder is the order of the Part calls in the script (the order they run in).
    import re
    with open(os.path.join(here, "sweep.ps1"), encoding="utf-8") as f:
        ps = f.read()
    m = re.search(r"\$runOrder = @\(([^)]*)\)", ps)
    order = re.findall(r"'([\w-]+)'", m.group(1))
    calls = re.findall(r"^\s*\$\w+ = (?:Part|Phone-Step) '([\w-]+)'", ps, re.M)  # T303: the phone parts go through Phone-Step
    assert order == calls, (order, calls)
    assert order.index("startup") > order.index("bothunits") and order.index("a11y") > order.index("startup") and order[-1] == "apk-strings", order
    # T303: the phone parts run after every emulator part, in sweep-summary.py's order.
    assert [p for p in order if p.startswith("phone-")] == list(summary.PHONE_PARTS) and order.index("phone-attach") > order.index("matrix"), order

    # T303: the phone section, from the phone parts' outputs under phone/ (and none without them).
    ph = os.path.join(d, "sweep-phone")
    os.makedirs(os.path.join(ph, "phone"))
    assert summary.phone(ph) == {}
    def pw(name, obj, prefix=""):
        with open(os.path.join(ph, "phone", name), "w", encoding="utf-8") as f:
            f.write(prefix + json.dumps(obj))
    rel = {"installed": True, "versionCode": "550", "versionName": "0.1.32-alpha", "firstInstallTime": "a", "lastUpdateTime": "b", "files": 12, "listingSha256": "ab"}
    pw("attach.json", {"model": "Pixel X", "android": "15", "sdk": "35", "emulator": False, "release": rel})
    pw("tour.json", {"viewsOk": 9, "viewsTotal": 10, "fixBy": "POST /location", "views": [{"label": "a", "ok": True, "seconds": 12.5}, {"label": "b", "ok": False}],
                     "memory": {"totalPssKb": 409600}, "contourGeneration": {"count": 5, "avgMs": 80, "maxMs": 200}})
    pw("startup.json", {"launches": [{}] * 5, "medians": {"firstFrameMs": 900, "fullyLoadedMs": 2100, "amTotalMs": None},
                        "stageMedians": [{"name": "packs", "medianMs": 40}, {"name": "mapview", "medianMs": 120}, {"name": "x", "medianMs": None}]}, "[startup] log line\n")
    pw("diagnostics.json", {"path": "/diagnostics", "body": {"heapMaxBytes": 512 << 20, "heapUsedBytes": 64 << 20, "pssKb": 300 * 1024,
                                                            "lowMemory": False, "system": {"buildType": "debug"}}})
    pw("release.json", {"before": rel, "after": rel, "changed": [], "listingSame": True})
    p = summary.phone(ph)
    assert p["device"] == {"model": "Pixel X", "android": "15", "sdk": "35", "emulator": False}, p
    assert p["tour"]["viewsOk"] == 9 and p["tour"]["failedViews"] == ["b"] and p["tour"]["pssMb"] == 400 and p["tour"]["fixBy"] == "POST /location", p
    assert p["startup"]["launches"] == 5 and p["startup"]["medians"] == {"firstFrameMs": 900, "fullyLoadedMs": 2100}, p
    assert [x["stage"] for x in p["startup"]["slowestStages"]] == ["mapview", "packs"], p
    assert p["diagnostics"]["heapMaxMb"] == 512 and p["diagnostics"]["pssMb"] == 300 and p["diagnostics"]["buildType"] == "debug", p
    assert p["release"]["unchanged"] is True and p["release"]["listingSame"] is True, p
    assert "serial" not in json.dumps(p)
    t = summary.phone_table(p)
    assert "Pixel X" in t and "9/10 views ok" in t and "unchanged" in t and "the same" in t, t
    pw("release.json", {"before": rel, "after": {**rel, "lastUpdateTime": "c"}, "changed": ["lastUpdateTime"], "listingSame": False})
    assert summary.phone(ph)["release"]["unchanged"] is False and "CHANGED: lastUpdateTime" in summary.phone_table(summary.phone(ph))
    # T304: a failed re-read is not a change: no "CHANGED", no "unchanged", the reason shown.
    pw("release.json", {"before": rel, "after": None, "unreadable": "adb shell pm list timed out after 30 s", "changed": [], "listingSame": None})
    u = summary.phone(ph)["release"]
    assert u["unchanged"] is None and "timed out" in u["unreadable"], u
    t = summary.phone_table(summary.phone(ph))
    assert "could not re-read: adb shell pm list timed out" in t and "CHANGED" not in t and "unchanged" not in t, t
    assert summary.phone_table({}) == ""
finally:
    shutil.rmtree(d, ignore_errors=True)

# T454: the two-maps part's restores and memory trace, and the startup part's plan from meta.json (a skip: no parts entry,
# its reason in `skipped` and the plan beside it).
d = tempfile.mkdtemp(prefix="t454-summary-")
try:
    os.makedirs(os.path.join(d, "two-maps"))
    def put(rel, obj):
        with open(os.path.join(d, rel), "w", encoding="utf-8") as f:
            json.dump(obj, f)
    put("two-maps/restore.json", {"ok": True, "when": "after", "partExit": "timeout", "fixtureLeft": [], "asideLeft": [], "packs": ["rainier"], "network": {"ok": True}})
    put("two-maps/restore-before.json", {"ok": True, "when": "before", "fixtureLeft": [], "asideLeft": []})
    put("two-maps/table.json", {"rows": [], "memory": [{"after": "start", "seconds": 1, "privateGb": 4.6, "appPssMb": 180.0},
                                                      {"after": "t354", "seconds": 90, "privateGb": 9.1, "appPssMb": 420.5},
                                                      {"after": "t359", "seconds": 120, "privateGb": 8.8, "appPssMb": None}]})
    tm = summary.two_maps(d, "two-maps")
    assert tm["restore"]["ok"] and tm["restore"]["partExit"] == "timeout" and tm["restoreBefore"]["when"] == "before", tm
    assert [x["after"] for x in tm["memory"]] == ["start", "t354", "t359"] and tm["memoryPeak"] == {"privateGb": 9.1, "after": "t354"}, tm
    assert summary.PARTS["two-maps"] is summary.two_maps
    plan = {"machine": "second", "action": "skip", "reason": "no startup budget for machine second (tools/launch-budget-second.json): skip 1 of 2"}
    put("meta.json", {"host": "windows", "commit": "abc", "startupBudget": plan})
    with open(os.path.join(d, "steps.tsv"), "w", encoding="utf-8") as f:
        f.write(f"startup\tskip\t0\t{plan['reason']}\ntwo-maps\t0\t100.0\ttwo-maps restore before: ok; two-maps restore after: ok\n")
    import subprocess, sys
    r = subprocess.run([sys.executable, "-I", os.path.join(here, "sweep-summary.py"), d, "--no-sheet"], capture_output=True, text=True, timeout=120)
    with open(os.path.join(d, "summary.json"), encoding="utf-8") as f:
        out = json.load(f)
    assert out["startupBudget"]["action"] == "skip" and "startup" not in out["parts"], out
    assert any(x.startswith("startup (no startup budget for machine second") for x in out["skipped"]), out["skipped"]
    assert out["parts"]["two-maps"]["restore"]["ok"] and out["parts"]["two-maps"]["memoryPeak"]["privateGb"] == 9.1, out["parts"]["two-maps"]
finally:
    shutil.rmtree(d, ignore_errors=True)
# end T454

# T481: the gate. A known signature matched reads known-red (exit 0); another signature, a missing finding and an expired
# entry stay red; the device tour's 1.3x timing flake passes with `flaked` (in retries.json once) and a 1.6x one, or an
# assertion, stays red; tool reds alone exit 3, a product red 1; the sheet's first line says which.
d = tempfile.mkdtemp(prefix="t481-summary-")
try:
    import subprocess, sys
    repo = os.path.join(d, "repo")
    os.makedirs(os.path.join(repo, "docs", "findings"))
    with open(os.path.join(repo, "docs", "findings", "2026-12-05-sky.md"), "w", encoding="utf-8") as f:
        f.write("finding\n")
    entry = {"id": "sky-spread", "part": "features-sky", "step": "sky-agree", "finding": "docs/findings/2026-12-05-sky.md", "until": 58,
             "signature": {"error": r"^sky-agree: Flying: /agree undocumented .*elevationM: \{(?P<elevations>[^}]*)\}",
                           "bounds": [{"group": "elevations", "measure": "spread", "max": 3.5}]}}
    known_file = os.path.join(d, "sweep-known.json")
    with open(known_file, "w", encoding="utf-8") as f:
        json.dump({"entries": [entry]}, f)

    def sky(readout):
        return {"ok": False, "exit": "1", "steps": {"install-map": True, "sky-agree": False, "alive": True},
                "error": f"sky-agree: Flying: /agree undocumented [\"elevationM: {{'horizon': 246, 'panorama': 246, 'readout': {readout}}}\"] (readoutZoom 14)"}

    def judged(parts, wave=56, entries=(entry,), err=None):
        out = {"parts": json.loads(json.dumps(parts)), "failed": []}
        return summary.judge(d, out, list(entries), err, wave, repo)

    # The real repo's file holds the sky-agree entry with its finding (the first entry, by the task).
    real, err = summary.load_known(summary.KNOWN_FILE)
    assert err is None and real[0]["part"] == "features-sky" and real[0]["step"] == "sky-agree", (real, err)
    assert os.path.isfile(os.path.join(summary.REPO, real[0]["finding"])), real[0]

    # Matched: spread 3.1 m within 3.5.
    s = judged({"features-sky": sky(249.1), "check": {"ok": True}})
    p = s["parts"]["features-sky"]
    assert (s["verdict"], s["exit"], s["ok"], s["knownRed"], s["failed"]) == ("green", 0, True, ["features-sky"], []), s
    assert p["state"] == "known-red" and p["kind"] == "product" and p["known"]["finding"] == entry["finding"], p
    assert p["known"]["measured"] == {"elevations.spread": 3.1} and list(s["parts"])[0] == "features-sky", p
    assert summary.head_line(s) == "GREEN (exit 0): known-red: features-sky", summary.head_line(s)
    # A different signature: the spread over its bound, or another error in the same step: red, with the reason.
    for bad, why in ((sky(250.0), "over its bound 3.5"),
                     ({**sky(249.1), "error": "sky-agree: Rainier: /agree undocumented (none)"}, "does not match")):
        s = judged({"features-sky": bad})
        p = s["parts"]["features-sky"]
        assert (s["verdict"], s["exit"], s["productRed"], p["state"]) == ("product-red", 1, ["features-sky"], "red"), s
        assert why in p["knownMiss"], p
    # Another step red beside the known one: red (a known entry covers one step).
    two = sky(249.1)
    two["steps"]["alive"] = False
    assert judged({"features-sky": two})["exit"] == 1
    # Expired (the sweep's wave past `until`), an unknown wave, a finding not in the checkout: red.
    s = judged({"features-sky": sky(249.1)}, wave=59)
    assert s["exit"] == 1 and "expired (until wave 58" in s["parts"]["features-sky"]["knownMiss"], s
    assert judged({"features-sky": sky(249.1)}, wave=None)["exit"] == 1
    assert "not in the checkout" in judged({"features-sky": sky(249.1)}, entries=({**entry, "finding": "docs/findings/none.md"},))["parts"]["features-sky"]["knownMiss"]
    # An unreadable known file: every known-red reads red.
    assert summary.judge(d, {"parts": {"features-sky": sky(249.1)}, "failed": []}, [], "bad file", 56, repo)["exit"] == 1
    # The wave: --wave, else the folder's -w<n>.
    assert summary.sweep_wave("x/sweep-20261209-w56") == 56 and summary.sweep_wave("x/sweep-20261209-w56-rerunA") == 56
    assert summary.sweep_wave("x/whatever", 57) == 57

    # The device tour: run 1 failed on timing only, run 2 clean.
    sw = os.path.join(d, "sweep-flake")
    os.makedirs(os.path.join(sw, "device"))
    open(os.path.join(sw, "device", "tour1-sheet.png"), "wb").close()  # a picture, so the sheet is written

    def tours(max_ms, checks=("settled",), run2_ok=True):
        view = {"label": "mowich-lake-z14", "ok": False, "checks": {"style": True, **{c: False for c in checks}},
                "contours": {"maxMs": max_ms}}
        r1 = {"ok": False, "contourBudgetMs": 1000.0, "glyphs": {"ok": True}, "cardsStep": {"ok": True}, "viewsOk": 9, "viewsTotal": 10,
              "views": [{"label": "a", "ok": True, "checks": {}}, view]}
        r2 = {"ok": run2_ok, "contourBudgetMs": 1000.0, "glyphs": {"ok": True}, "viewsOk": 10 if run2_ok else 9, "viewsTotal": 10, "views": []}
        for n, r in ((1, r1), (2, r2)):
            with open(os.path.join(sw, "device", f"tour{n}.json"), "w", encoding="utf-8") as f:
                json.dump(r, f)

    def tour_steps(extra=""):
        with open(os.path.join(sw, "steps.tsv"), "w", encoding="utf-8") as f:
            f.write("check\t0\t10\t\ndevice-tour\t1\t1463.2\trun 1; run 2\n" + extra)
        for name in ("retries.json", "summary.json"):
            if os.path.exists(os.path.join(sw, name)):
                os.remove(os.path.join(sw, name))
        r = subprocess.run([sys.executable, "-I", os.path.join(here, "sweep-summary.py"), sw, "--no-sheet", "--known-file", known_file,
                            "--wave", "56"], capture_output=True, text=True, timeout=120)
        with open(os.path.join(sw, "summary.json"), encoding="utf-8") as f:
            return r.returncode, json.load(f)

    tours(1300.0)  # 1.3x
    code, s = tour_steps()
    p = s["parts"]["device-tour"]
    assert (code, s["verdict"], s["flaked"], s["failed"], p["ok"], p["state"]) == (0, "green", ["device-tour"], [], True, "flaked"), (code, s)
    assert p["flaked"]["views"][0]["ratio"] == 1.3 and p["flaked"]["cleanRun"] == 2 and "kind" not in p, p
    assert [r["reason"] for r in s["retried"]] == ["timing-flake"] and s["retried"][0]["flaked"], s["retried"]
    subprocess.run([sys.executable, "-I", os.path.join(here, "sweep-summary.py"), sw, "--no-sheet", "--known-file", known_file], capture_output=True)
    with open(os.path.join(sw, "retries.json"), encoding="utf-8") as f:
        assert len(json.load(f)) == 1, "a flake is recorded once, however often the summary is written"
    with open(os.path.join(sw, "sheet.html"), encoding="utf-8") as f:
        html_text = f.read()
    assert "GREEN (exit 0): flaked: device-tour" in html_text and "flaked: run 1 over by at most 1.5x" in html_text, html_text[:600]
    # 1.6x, an assertion beside the timing, or run 2 not clean: red, a product red, exit 1, no retries.json line.
    for args in ((1600.0,), (1300.0, ("settled", "labels")), (1300.0, ("settled",), False)):
        tours(*args)
        code, s = tour_steps()
        assert (code, s["verdict"], s["failed"], s["parts"]["device-tour"]["kind"]) == (1, "product-red", ["device-tour"], "product"), (args, s)
        assert not os.path.exists(os.path.join(sw, "retries.json")), args

    # Tool reds alone exit 3: a part's ceiling, a guard stop, a device-class line, the diff; with a product red, 1.
    tours(1300.0)
    code, s = tour_steps("a11y\ttimeout\t1800\tthe part's ceiling\nupgrade\tguard-stop\t50\temulator-5640 guard stopped it\n"
                         "network\t1\t20\tadb: device offline\ndiff\t2\t5\terror: x\n")
    assert (code, s["verdict"], s["exit"], sorted(s["toolRed"]), s["productRed"]) == (3, "tool-red", 3, ["a11y", "diff", "network", "upgrade"], []), (code, s)
    assert s["parts"]["a11y"]["toolReason"] == "timeout" and s["parts"]["network"]["toolReason"].startswith("device-offline"), s["parts"]
    with open(os.path.join(sw, "sheet.html"), encoding="utf-8") as f:
        assert "TOOL RED only (exit 3, rerun these parts)" in f.read()
    code, s = tour_steps("a11y\ttimeout\t1800\t\nroutes\t1\t20\t\n")
    assert (code, s["verdict"], s["productRed"], s["toolRed"]) == (1, "product-red", ["routes"], ["a11y"]), (code, s)
    assert summary.head_line(s).startswith("PRODUCT RED (exit 1): routes; tool red: a11y"), summary.head_line(s)

    # T555: a part stopped at its ceiling (killed by its PID, so no report: its err.log's [ui] lines up to the kill, as in
    # wave 59's closing sweep) stays a tool red, exit 3, and its known step still matches: `knownInTimeout`, on the sheet.
    sw = os.path.join(d, "sweep-timeout")
    os.makedirs(sw)
    sky_err = (f"[ui] install-map: ok\n[ui] sky-agree: emulator reboot first (private 6.30 GB over the reboot line 6 GB): rebooted, 146.1 s\n"
               f"[ui] sky-agree: FAILED {sky(249.1)['error'].removeprefix('sky-agree: ')}\n[ui] panorama-camera: ok\n"
               f"[ui] route mowich: FAILED (a route line, not a step)\n")

    def timed_out(err_log, report=""):
        for name, text in (("features-sky.err.log", err_log), ("features-sky.json", report),
                           ("steps.tsv", "check\t0\t10\t\nfeatures-sky\ttimeout\t3575.2\trebooted emulator-5640 before features-sky's step "
                                         "sky-agree: ...; timed out at its ceiling of 2700 s: python.exe (PID 1) and its process tree killed "
                                         "by PID; ceiling 2700 s (table), counted 2701 s (6 restarts inside it, 874 s not counted)\n")):
            with open(os.path.join(sw, name), "w", encoding="utf-8") as f:
                f.write(text)
        r = subprocess.run([sys.executable, "-I", os.path.join(here, "sweep-summary.py"), sw, "--known-file", timeout_known_file, "--wave", "56"],
                           capture_output=True, text=True, timeout=120)
        with open(os.path.join(sw, "summary.json"), encoding="utf-8") as f:
            return r.returncode, json.load(f)

    os.makedirs(os.path.join(sw, "device"))
    open(os.path.join(sw, "device", "tour1-sheet.png"), "wb").close()  # a picture, so the sheet is written
    timeout_known_file = os.path.join(d, "sweep-known-timeout.json")  # the summary's own checkout holds the finding
    with open(timeout_known_file, "w", encoding="utf-8") as f:
        json.dump({"entries": [{**entry, "finding": real[0]["finding"]}]}, f)
    code, s = timed_out(sky_err)
    p = s["parts"]["features-sky"]
    assert (code, s["verdict"], s["toolRed"], s["knownRed"], p["toolReason"], p["state"]) == (3, "tool-red", ["features-sky"], [], "timeout", "red"), (code, s)
    assert [(k["id"], k["step"], k["measured"]) for k in p["knownInTimeout"]] == [("sky-spread", "sky-agree", {"elevations.spread": 3.1})], p
    assert "knownMiss" not in p, p
    with open(os.path.join(sw, "sheet.html"), encoding="utf-8") as f:
        assert "FAIL, tool (timeout; sky-agree known: sky-spread)" in f.read()
    # The report when there is one; another failed step beside the known one, or a known step out of its bound: knownMiss.
    rep = {"ok": False, "steps": [{"step": "install-map", "ok": True}, {"step": "sky-agree", "ok": False, "error": sky(249.1)["error"].removeprefix("sky-agree: ")}]}
    code, s = timed_out("", json.dumps(rep))
    assert code == 3 and s["parts"]["features-sky"]["knownInTimeout"][0]["id"] == "sky-spread", s["parts"]["features-sky"]
    code, s = timed_out(sky_err + "[ui] sky-water: FAILED sky-water-horizon-summit: water spans 58, drawn 0\n")
    p = s["parts"]["features-sky"]
    assert code == 3 and "knownInTimeout" not in p and p["knownMiss"] == "no entry for step sky-water", p
    code, s = timed_out(sky_err.replace("249.1", "250.0"))
    assert code == 3 and "over its bound 3.5" in s["parts"]["features-sky"]["knownMiss"], s["parts"]["features-sky"]
    # No failed step before the kill: neither field.
    code, s = timed_out("[ui] install-map: ok\n")
    assert code == 3 and not ({"knownInTimeout", "knownMiss"} & set(s["parts"]["features-sky"])), s["parts"]["features-sky"]
finally:
    shutil.rmtree(d, ignore_errors=True)
# end T481

# T555: sweep.ps1's side of features-sky's ceiling (wave 59's close). The part's deadline is off while an in-part reboot runs
# (as the release build's is), so a reboot near the ceiling neither counts its minutes nor meets the deadline in its own adb
# calls; whatever the reboot throws kills the part's own program by its PID (finding 2026-12-14: the orphan android-ui.py);
# the restarts and their seconds are on the part's line and in the record; dorje-pc's table for features-sky is 5200 s.
with open(os.path.join(here, "sweep.ps1"), encoding="utf-8") as f:
    ps = f.read()
between = ps[ps.index("function Ensure-EmulatorBetween"):ps.index("function Answer-RebootRequest")]
assert between.index("$script:partDeadline = $null") < between.index("$r = Ensure-Emulator $before") < between.index("$script:partDeadline = $savedDeadline + $moved"), between
assert "finally {" in between and "$script:partReboots++" in between, between
run_fn = ps[ps.index("function Run("):ps.index("function Tool-Text")]
answer = run_fn[run_fn.index("(Answer-RebootRequest)"):]
assert answer.index("catch {") < answer.index("Stop-Tree $p.Id") < answer.index("throw "), answer[:600]
assert "($($script:partReboots) restart" in ps and "s not counted)" in ps
assert "Add-TimesRecord $name $countedS $script:partReboots $script:partMovedS" in ps and "restarts = $restarts; movedS =" in ps
assert "'features-sky' = 5200" in ps
# end T555

# T486: each part's time against the previous sweep (--prev). A part over 1.25 times its figure and 30 s more warns, after
# the JSON, with both figures; the exit is unchanged. Excluded, each by its reason: a part red, retried, not run before, a
# -RerunOf folder on either side, a part marked shared; the whole comparison for another machine label or none recorded.
d = tempfile.mkdtemp(prefix="t486-durations-")
try:
    import subprocess, sys

    def sweep(name, steps, meta, parts=None):
        p = os.path.join(d, name)
        os.makedirs(p, exist_ok=True)
        with open(os.path.join(p, "steps.tsv"), "w", encoding="utf-8") as f:
            f.write("".join("\t".join(map(str, s)) + "\n" for s in steps))
        with open(os.path.join(p, "meta.json"), "w", encoding="utf-8") as f:
            json.dump(meta, f)
        if parts is not None:
            with open(os.path.join(p, "summary.json"), "w", encoding="utf-8") as f:
                json.dump({"parts": parts}, f)
        return p

    def run(cur, prev):
        r = subprocess.run([sys.executable, "-I", os.path.join(here, "sweep-summary.py"), cur, "--no-sheet", "--prev", prev],
                           capture_output=True, text=True, timeout=120)
        with open(os.path.join(cur, "summary.json"), encoding="utf-8") as f:
            return r.returncode, r.stdout, json.load(f)

    m = {"host": "windows", "machine": "dorje-pc"}
    old = sweep("old", [("check", 0, 900, ""), ("features", 0, 1300, ""), ("a11y", 0, 1500, ""), ("server", 0, 8, ""),
                        ("startup", 0, 200, ""), ("two-maps", "guard-stop", 600, ""), ("two-maps", 0, 900, ""),
                        ("first-run", 0, 300, ""), ("recenter", 0, 100, ""), ("diff", 0, 50, "")], m,
                {"startup": {"sharedWith": ["emulator-5642"]}})
    new_steps = [("check", 0, 950, ""), ("features", 0, 1700, ""), ("a11y", 1, 2000, ""), ("server", 0, 23, ""),
                 ("startup", 0, 300, ""), ("two-maps", 0, 1300, ""), ("first-run", "emulator-gone", 50, ""),
                 ("first-run", 0, 500, ""), ("recenter", "skip", 0, "not selected"), ("upgrade", 0, 400, ""), ("diff", 0, 900, "")]
    new = sweep("new", new_steps, m)
    code, out, s = run(new, old)
    du = s["durations"]
    # features 1300 -> 1700 (1.31x, +400 s) warns; check (1.06x) and server (2.9x but +15 s) do not; startup grew 1.5x but
    # the previous sweep's run is marked shared; the exit is the product red's (a11y), with or without the comparison.
    assert [g["part"] for g in du["grown"]] == ["features"] and du["grown"][0] == {"part": "features", "seconds": 1700.0,
                                                                                   "prevSeconds": 1300.0, "ratio": 1.31}, du
    assert du["skipped"] == {"a11y": "red", "startup": "the PC was shared", "two-maps": "retried in the previous sweep",
                             "first-run": "retried", "upgrade": "not run in the previous sweep"}, du["skipped"]
    assert "recenter" not in du["skipped"] and "diff" not in du["skipped"] and du["compared"] == 3, du
    lines = [x for x in out.splitlines() if x.startswith("WARN duration:")]
    assert lines == ["WARN duration: features took 1700.0 s, 1.31 times its 1300.0 s in old (same machine, dorje-pc); "
                     "the PC may have been shared (not recorded)"], out[-600:]
    assert out.rstrip().endswith(lines[0]) and code == 1 and s["exit"] == 1 and s["machine"] == "dorje-pc", (code, s["exit"])
    # Both sweeps carry the shared mark, empty (alone): the line drops the caveat. A part red only before is skipped so.
    old2 = sweep("old2", [("features", 0, 1300, ""), ("check", 1, 900, "")], m, {"features": {"sharedWith": []}})
    new2 = sweep("new2", [("features", 0, 1700, ""), ("check", 0, 900, "")], m)
    du = summary.durations(new2, old2, {"features": []})
    assert du["warnings"] == ["WARN duration: features took 1700.0 s, 1.31 times its 1300.0 s in old2 (same machine, dorje-pc)"], du
    assert du["skipped"] == {"check": "red in the previous sweep"}, du
    code, out, s = run(new2, old2)
    assert code == 0 and s["durations"]["warnings"][0].endswith("; the PC may have been shared (not recorded)"), (code, s["durations"])
    # A -RerunOf folder, on either side: nothing compared.
    rr = sweep("rerun", [("features", 0, 1700, "")], dict(m, rerunOf=old))
    code, out, s = run(rr, old)
    assert s["durations"]["skipped"] == {"features": "a -RerunOf folder"} and not s["durations"]["warnings"], s["durations"]
    code, out, s = run(sweep("after-rerun", [("features", 0, 1700, "")], m), rr)
    assert s["durations"]["skipped"] == {"features": "a -RerunOf folder's figure in the previous sweep"}, s["durations"]
    # Another machine label (the startup plan's label counts too), and none recorded: no comparison, one note.
    first = sweep("first-pc", [("features", 0, 900, "")], {"host": "windows", "startupBudget": {"machine": "first", "action": "run"}})
    code, out, s = run(new, first)
    assert s["durations"]["note"] == "no comparison: first-pc ran on first, this sweep on dorje-pc" and s["durations"]["compared"] == 0, s
    assert "[summary] durations: no comparison: first-pc ran on first" in out and "WARN duration" not in out, out[-400:]
    code, out, s = run(new, sweep("unlabelled", [("features", 0, 900, "")], {"host": "windows"}))
    assert s["durations"]["note"] == "no comparison: the machine label is not recorded in unlabelled", s["durations"]
    # Without --prev: no `durations` and no line.
    r = subprocess.run([sys.executable, "-I", os.path.join(here, "sweep-summary.py"), new, "--no-sheet"], capture_output=True, text=True, timeout=120)
    with open(os.path.join(new, "summary.json"), encoding="utf-8") as f:
        assert "durations" not in json.load(f) and "WARN duration" not in r.stdout
    # sweep.ps1 passes -Prev to the summary and writes the machine label into meta.json.
    with open(os.path.join(here, "sweep.ps1"), encoding="utf-8") as f:
        ps = f.read()
    assert "'--prev', $Prev" in ps and "machine = $machineLabel" in ps
finally:
    shutil.rmtree(d, ignore_errors=True)
# end T486

print("test_sweep_summary: ok")
