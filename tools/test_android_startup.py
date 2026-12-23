"""T228: the parsing of tools/android-startup.py; T268: the stages, the budget and the seed.  Run: python -I tools/test_android_startup.py"""
import importlib.util
import os

here = os.path.dirname(os.path.abspath(__file__))
spec = importlib.util.spec_from_file_location("android_startup", os.path.join(here, "android-startup.py"))
m = importlib.util.module_from_spec(spec)
spec.loader.exec_module(m)

AM = """Starting: Intent { cmp=io.github.jasondorjeshort.dystopo/.app.MainActivity }
Status: ok
LaunchState: COLD
Activity: io.github.jasondorjeshort.dystopo/.app.MainActivity
TotalTime: 1086
WaitTime: 1090
Complete
"""
got = m.parse_am_start(AM)
assert got == {"amTotalMs": 1086, "amWaitMs": 1090, "launchState": "COLD"}, got
assert m.parse_am_start("") == {"amTotalMs": None, "amWaitMs": None, "launchState": None}
assert m.parse_am_start("Warning: Activity not started\nTotalTime: x\n")["amTotalMs"] is None

TRACE = {
    "state": "open",
    "launch": {"overheadMs": 6.5, "mainMs": 4.5, "lagMs": 2.0},
    "window": {
        "id": "42-1000", "kind": "cold", "kindSource": "startInfo", "firstFrameMs": 2100, "longestStallMs": 700, "reasons": [],
        "marks": [
            {"name": "PackSet.open", "atMs": 200, "ms": 300, "samples": 3, "cpuMs": 10, "states": {"disk": 3}, "frame": "x.y(Z.kt:1)"},
            {"name": "first frame", "atMs": 2100, "ms": None, "samples": 0, "cpuMs": 0, "states": {}, "frame": None},
        ],
    },
}
line = m.parse_trace(TRACE)
assert line["kind"] == "cold" and line["kindSource"] == "startInfo" and line["firstFrameMs"] == 2100 and line["longestStallMs"] == 700, line
assert [x["name"] for x in line["marks"]] == ["PackSet.open", "first frame"]
assert line["launchOverheadMs"] == 6.5, line  # T266
assert m.parse_trace({"state": "none", "window": None})["launchOverheadMs"] is None
assert "states" not in line["marks"][0], "the summary stays small"
empty = m.parse_trace(None)
assert empty["firstFrameMs"] is None and empty["marks"] == [], empty
assert m.parse_trace({"state": "none", "window": None})["state"] == "none"

assert m.median([3, None, 1, 2]) == 2
assert m.median([None]) is None
assert m.median([]) is None

launches = [
    {"amTotalMs": 1000, "firstFrameMs": 1100, "longestStallMs": 0, "launchOverheadMs": 7.0, "marks": [{"name": "a", "ms": 10}, {"name": "b", "ms": 300}, {"name": "first frame", "ms": None}]},
    {"amTotalMs": 1200, "firstFrameMs": 1300, "longestStallMs": 600, "launchOverheadMs": 5.0, "marks": [{"name": "a", "ms": 30}, {"name": "b", "ms": 100}]},
    {"amTotalMs": 1100, "firstFrameMs": None, "longestStallMs": None},
]
s = m.summary(launches, "cold")
assert s["medians"] == {"amTotalMs": 1100, "firstFrameMs": 1200.0, "fullyLoadedMs": None, "longestStallMs": 300.0, "launchOverheadMs": 6.0}, s["medians"]
assert "stageMedians" not in s, "no stages read, no stage table"
assert [r["name"] for r in s["markMedians"]] == ["b", "a"], s["markMedians"]
assert s["markMedians"][0] == {"name": "b", "medianMs": 200.0, "maxMs": 300, "launches": 2}, s["markMedians"]
assert s["mode"] == "cold" and len(s["launches"]) == 3

# With no trace (a release build, a build with it off) the system's figure stands alone.
s = m.summary([{"amTotalMs": 900}, {"amTotalMs": 1100}], "cold")
assert s["medians"]["amTotalMs"] == 1000.0 and s["medians"]["firstFrameMs"] is None and s["markMedians"] == [], s

# ---------- T268 ----------
import json
import math
import xml.etree.ElementTree as ET

assert m.parse_trace({"window": {"firstFrameMs": 3600, "fullyLoadedMs": 5200}})["fullyLoadedMs"] == 5200

LAUNCH = {"stages": [
    {"name": "prepare", "thread": "main", "ms": 40, "startMs": 100, "endMs": 140, "undeclared": []},
    {"name": "tracking", "thread": "launch-tracking", "ms": 300, "undeclared": []},
    {"name": "style", "thread": "main", "ms": None, "startMs": 900, "endMs": None},
    {"name": "assets", "thread": "main", "ms": 5, "undeclared": ["DiskReadViolation"]},
    {"ms": 3},
]}
st = m.parse_launch(LAUNCH)
assert [x["name"] for x in st] == ["prepare", "tracking", "style", "assets"], st
assert st[2] == {"name": "style", "ms": None, "thread": "main", "undeclared": [], "startMs": 900, "endMs": None} and st[3]["undeclared"] == ["DiskReadViolation"], st
assert st[0]["startMs"] == 100 and st[0]["endMs"] == 140 and st[1]["startMs"] is None, st  # T280: when each ran

# T280: the update-time reads of one launch, from GET /firstrun and the trace's header
pr = m.parse_package_reads({"head": {"packageInfoMs": "0.6", "fdTableMs": "21.4"}},
                           {"assets": {"state": "current", "versionMs": 0.1, "checkMs": 40.4, "version": "1",
                                       "world": {"state": "current", "versionMs": 0.1, "checkMs": 40.3}}})
assert pr == {"assets": {"versionMs": 0.1, "checkMs": 40.4}, "world": {"versionMs": 0.1, "checkMs": 40.3},
              "trace": {"packageInfoMs": 0.6, "fdTableMs": 21.4}}, pr
assert m.parse_package_reads(None, None) == {"assets": {}, "world": {}, "trace": {"packageInfoMs": None, "fdTableMs": None}}
assert m.parse_launch(None) == [] and m.parse_launch({"stages": None}) == []


def launch(ff, full, stages):
    return {"firstFrameMs": ff, "fullyLoadedMs": full, "stages": [{"name": n, "ms": v, "thread": "main", "undeclared": u} for n, v, u in stages]}


ls = [launch(3600, 5000, [("prepare", 40, []), ("tracking", 300, []), ("style", None, [])]),
      launch(3700, 5200, [("prepare", 60, []), ("tracking", 200, []), ("style", 900, [])]),
      launch(4600, 6100, [("prepare", 50, ["DiskReadViolation"]), ("tracking", 250, []), ("style", 700, [])])]
s = m.summary(ls, "cold")
assert s["medians"]["firstFrameMs"] == 3700 and s["medians"]["fullyLoadedMs"] == 5200, s["medians"]
sm = {r["name"]: r for r in s["stageMedians"]}
assert [r["name"] for r in s["stageMedians"]] == ["prepare", "tracking", "style"], "the list's order, not the slowest first"
assert sm["prepare"] == {"name": "prepare", "medianMs": 50, "maxMs": 60, "launches": 3, "thread": "main", "sdMs": 10.0}, sm
assert sm["style"]["medianMs"] == 800.0 and sm["style"]["launches"] == 2, sm
assert s["undeclared"] == [{"stage": "prepare", "kind": "DiskReadViolation", "launches": [3], "frames": []}], s["undeclared"]

# T306: the warm-up launch is reported apart and left out of every median; an undeclared kind in it still counts.
wu = [launch(9500, 10000, [("prepare", 900, ["DiskReadViolation"]), ("tracking", 999, []), ("style", 999, [])])]
s = m.summary(ls, "cold", wu)
assert s["medians"]["firstFrameMs"] == 3700 and s["medians"]["fullyLoadedMs"] == 5200, s["medians"]
assert {r["name"]: r["medianMs"] for r in s["stageMedians"]} == {"prepare": 50, "tracking": 250, "style": 800.0}, s["stageMedians"]
assert len(s["launches"]) == 3 and s["warmup"] == {"launches": 1, "measured": 3, "lines": wu}, s["warmup"]
assert s["undeclared"] == [{"stage": "prepare", "kind": "DiskReadViolation", "launches": [1, 4], "frames": []}], s["undeclared"]
assert m.summary(ls, "cold")["warmup"] == {"launches": 0, "measured": 3, "lines": []}
# T487: the within-run spread (n-1, 0.1 ms) beside each median, the warm-up's 9500 and 900 left out as for the median.
assert s["sds"] == {"amTotalMs": None, "firstFrameMs": 550.8, "fullyLoadedMs": 585.9, "longestStallMs": None, "launchOverheadMs": None}, s["sds"]
assert {r["name"]: r["sdMs"] for r in s["stageMedians"]} == {"prepare": 10.0, "tracking": 50.0, "style": 141.4}, s["stageMedians"]
assert s["sds"] == m.summary(ls, "cold")["sds"] and s["stageMedians"] == m.summary(ls, "cold")["stageMedians"]
one = m.summary(ls[:1], "cold", wu)
assert one["sds"]["firstFrameMs"] is None and one["stageMedians"][0]["sdMs"] is None, "one measured launch has no spread"

# The ceiling: the larger median times 1.25, up to a whole ms, and never under the median plus 16 ms.
assert m.ceiling([3700, 3600]) == 4625 and m.ceiling([3600, None]) == 4500 and m.ceiling([None]) is None
assert m.ceiling([0]) == 16 and m.ceiling([0.4]) == 17 and m.ceiling([8]) == 24 and m.ceiling([64]) == 80 and m.ceiling([68]) == 85
assert m.ceiling([8], floor=0) == 10 and m.ceiling([100], factor=1.5) == 150

# T487: the mean and the sample standard deviation (n-1, not n: 11.2 here) of known medians, 0.1 ms, a missing one skipped.
assert m.mean([100, 110, None, 120, 130]) == 115.0 and m.sd([100, 110, None, 120, 130]) == 12.9
assert m.mean([None]) is None and m.sd([42]) is None and m.sd([42, None]) is None and m.sd([5, 5]) == 0.0

# make_budget from two reports, then the check: green on its own medians.
r1 = {"medians": {"firstFrameMs": 3600, "fullyLoadedMs": 5000}, "stageMedians": [{"name": "prepare", "medianMs": 40}, {"name": "tracking", "medianMs": 300}]}
r2 = {"medians": {"firstFrameMs": 3700, "fullyLoadedMs": None}, "stageMedians": [{"name": "prepare", "medianMs": 48}, {"name": "style", "medianMs": 800}]}
b = m.make_budget([r1, r2], ["a/startup.json", "b/startup.json"], "2026-11-13")
# T487: each entry's mean, n-1 deviation and count of its medians; withinSdMs None, as these reports carry no `sds`.
def stats(mean, sd, runs, within=None):
    return {"meanMs": mean, "sdMs": sd, "runs": runs, "withinSdMs": within}


assert b["frames"] == {"firstFrameMs": {"ceilingMs": 4625, "medianMs": [3600, 3700], **stats(3650.0, 70.7, 2)},
                       "fullyLoadedMs": {"ceilingMs": 6250, "medianMs": [5000, None], **stats(5000.0, None, 1)}}, b["frames"]
assert b["stages"] == {"prepare": {"ceilingMs": 64, "medianMs": [40, 48], **stats(44.0, 5.7, 2)},
                       "tracking": {"ceilingMs": 375, "medianMs": [300, None], **stats(300.0, None, 1)},
                       "style": {"ceilingMs": 1000, "medianMs": [None, 800], **stats(800.0, None, 1)}}, b["stages"]
assert b["factor"] == 1.25 and b["floorMs"] == 16 and b["set"] == {"date": "2026-11-13", "from": ["a/startup.json", "b/startup.json"]} and b["aliases"] == {}
assert m.make_budget([r1], ["a"], "d", old={"aliases": {"old": "new"}, "rule": "R"})["aliases"] == {"old": "new"}
# T306: --set-budget never lowers a ceiling: a higher old one is kept (with the new medians, `kept` its set date), a lower
# one gives way; a `raised` note stays, and T347's `lowered` note.
was = {"set": {"date": "2026-11-13"}, "frames": {"firstFrameMs": {"ceilingMs": 4000, "medianMs": [3200]}},
       "stages": {"prepare": {"ceilingMs": 90, "medianMs": [70], "raised": "why", **stats(70.0, 3.0, 9, 8.0)},
                  "tracking": {"ceilingMs": 200, "medianMs": [150], "raised": "why", "lowered": "less"},
                  "style": {"ceilingMs": 1200, "medianMs": [900], "kept": "2026-10-01"}}}
nb = m.make_budget([r1, r2], ["a", "b"], "d", old=was)
# T487: a kept ceiling takes the new reports' statistics, not the old file's.
assert nb["stages"]["prepare"] == {"ceilingMs": 90, "medianMs": [40, 48], **stats(44.0, 5.7, 2), "raised": "why", "kept": "2026-11-13"}, nb["stages"]
assert nb["stages"]["tracking"] == {"ceilingMs": 375, "medianMs": [300, None], **stats(300.0, None, 1), "lowered": "less", "raised": "why"}, nb["stages"]
assert nb["stages"]["style"] == {"ceilingMs": 1200, "medianMs": [None, 800], **stats(800.0, None, 1), "kept": "2026-10-01"}, nb["stages"]
assert nb["frames"]["firstFrameMs"] == {"ceilingMs": 4625, "medianMs": [3600, 3700], **stats(3650.0, 70.7, 2)}, nb["frames"]
assert json.loads(m.format_budget(b)) == b, "the file's text reads back as the budget"
assert ('\n  "prepare": {"ceilingMs": 64, "medianMs": [40, 48], "meanMs": 44.0, "sdMs": 5.7, "runs": 2, "withinSdMs": null},\n'
        in m.format_budget(b)), "one line per stage"

# T487: withinSdMs is the mean of the reports' own deviations (`sds`, a stage row's `sdMs`); a report without them is skipped.
w1 = dict(r1, sds={"firstFrameMs": 100.0}, stageMedians=[{"name": "prepare", "medianMs": 40, "sdMs": 4.0}, {"name": "tracking", "medianMs": 300}])
w2 = dict(r2, sds={"firstFrameMs": 150.0}, stageMedians=[{"name": "prepare", "medianMs": 48, "sdMs": 7.0}, {"name": "style", "medianMs": 800}])
wb = m.make_budget([w1, w2, r1], ["a", "b", "c"], "d")
assert wb["frames"]["firstFrameMs"] == {"ceilingMs": 4625, "medianMs": [3600, 3700, 3600], **stats(3633.3, 57.7, 3, 125.0)}, wb["frames"]
assert wb["stages"]["prepare"] == {"ceilingMs": 64, "medianMs": [40, 48, 40], **stats(42.7, 4.6, 3, 5.5)}, wb["stages"]
assert wb["stages"]["tracking"]["withinSdMs"] is None and wb["frames"]["fullyLoadedMs"]["withinSdMs"] is None

# T487: from a single report every deviation is null, and a check against it has no sigma.
sb = m.make_budget([w1], ["a"], "d")
assert sb["frames"]["firstFrameMs"] == {"ceilingMs": 4500, "medianMs": [3600], **stats(3600.0, None, 1, 100.0)}, sb["frames"]
assert all(e["sdMs"] is None and e["runs"] == 1 for e in list(sb["frames"].values()) + list(sb["stages"].values())), sb
assert not any("sigma" in x for x in m.check_budget(w1, sb)["rows"]), m.check_budget(w1, sb)["rows"]

rep_ok = {"medians": {"firstFrameMs": 3700, "fullyLoadedMs": 5200},
          "stageMedians": [{"name": "prepare", "medianMs": 50}, {"name": "tracking", "medianMs": 300}, {"name": "style", "medianMs": 800}], "undeclared": []}
c = m.check_budget(rep_ok, b)
assert not c["red"] and c["reasons"] == [], c
assert [(x["name"], x["status"]) for x in c["rows"]] == [("firstFrameMs", "ok"), ("fullyLoadedMs", "ok"), ("prepare", "ok"), ("tracking", "ok"), ("style", "ok")], c["rows"]
# T487: the row carries the entry's mean and deviation, and sigma, (3700 - 3650) / 70.7, information only.
assert c["rows"][0] == {"name": "firstFrameMs", "kind": "frame", "medianMs": 3700, "ceilingMs": 4625, "meanMs": 3650.0, "sdMs": 70.7,
                        "status": "ok", "sigma": 0.71}, c["rows"][0]
rows = {x["name"]: x for x in c["rows"]}
assert "sigma" not in rows["tracking"] and rows["tracking"]["sdMs"] is None, "one run: no deviation, no sigma"
assert m.check_budget(dict(rep_ok, medians={"firstFrameMs": 3579.3}), b)["rows"][0]["sigma"] == -1.0, "below the mean reads negative"
zero = json.loads(json.dumps(b))
zero["frames"]["firstFrameMs"]["sdMs"] = 0.0
assert "sigma" not in m.check_budget(rep_ok, zero)["rows"][0], "a deviation of zero gives no sigma"
far = json.loads(json.dumps(b))
far["frames"]["firstFrameMs"]["sdMs"] = 1.0
assert m.check_budget(rep_ok, far)["rows"][0]["sigma"] == 50.0 and not m.check_budget(rep_ok, far)["red"], "sigma is never red"

# T487: a budget file set before the statistics still reads: its rows carry None for them and no sigma.
bare = {"frames": {k: {"ceilingMs": v["ceilingMs"], "medianMs": v["medianMs"]} for k, v in b["frames"].items()},
        "stages": {k: {"ceilingMs": v["ceilingMs"], "medianMs": v["medianMs"]} for k, v in b["stages"].items()}}
c0 = m.check_budget(rep_ok, bare)
assert not c0["red"] and [x["status"] for x in c0["rows"]] == ["ok"] * 5, c0
assert all(x["meanMs"] is None and x["sdMs"] is None and "sigma" not in x for x in c0["rows"]), c0["rows"]
nb0 = m.make_budget([r1, r2], ["a", "b"], "d", old=bare)
assert nb0["stages"]["prepare"] == b["stages"]["prepare"], nb0["stages"]

# A ceiling lowered under its median turns it red, and only that row is over (the Done-when check).
low = json.loads(json.dumps(b))
low["stages"]["tracking"]["ceilingMs"] = 299
c = m.check_budget(rep_ok, low)
assert c["red"] and c["reasons"] == ["stage tracking: median 300 ms over its ceiling of 299 ms"], c
assert [x["name"] for x in c["rows"] if x["status"] == "over"] == ["tracking"], c["rows"]
low["frames"]["firstFrameMs"]["ceilingMs"] = 3000
assert m.check_budget(rep_ok, low)["reasons"][0] == "frame firstFrameMs: median 3700 ms over its ceiling of 3000 ms"
assert not m.check_budget(dict(rep_ok, medians={"firstFrameMs": 4625, "fullyLoadedMs": 1}), b)["red"], "at the ceiling is not over"

# An undeclared StrictMode kind is red with every ceiling met.
c = m.check_budget(dict(rep_ok, undeclared=[{"stage": "prepare", "kind": "DiskReadViolation", "launches": [3]}]), b)
assert c["red"] and c["reasons"] == ["stage prepare: StrictMode DiskReadViolation, which its declared work does not allow (launches [3])"], c
assert c["undeclared"][0]["stage"] == "prepare"

# T495: the StrictMode frames. GET /debug/strictmode as saved per launch (`installed` left out, every stack whole).
PLAT = ["android.os.StrictMode$AndroidBlockGuardPolicy.onReadFromDisk(StrictMode.java:1772)",
        "libcore.io.BlockGuardOs.access(BlockGuardOs.java:74)", "java.io.File.exists(File.java:829)",
        "android.app.ContextImpl.getDataDir(ContextImpl.java:3315)", "android.app.ContextImpl.getSharedPreferences(ContextImpl.java:595)",
        "androidx.compose.runtime.Recomposer.composeInitial(Recomposer.kt:1)"]
APPF = "io.github.jasondorjeshort.dystopo.app.aircraft.AircraftPoller.enabled(AircraftPoller.kt:390)"
SM = {"installed": True, "counted": 1, "exempt": 1, "exemptByKind": {"DiskReadViolation": 1}, "byStage": {"composition": {"DiskReadViolation": 2}},
      "byFrame": [{"frame": APPF, "kind": "DiskReadViolation", "count": 1}], "undeclaredSeen": 2,
      "undeclaredStacks": [{"stage": "composition", "kind": "DiskReadViolation", "frame": None, "stack": PLAT},
                           {"stage": "composition", "kind": "DiskReadViolation", "frame": APPF, "stack": PLAT[:3] + [APPF]}, "junk"]}
ps = m.parse_strictmode(SM)
assert "installed" not in ps and ps["undeclaredSeen"] == 2 and ps["byFrame"] == SM["byFrame"] and ps["byStage"] == SM["byStage"], ps
assert ps["undeclaredStacks"][0] == {"stage": "composition", "kind": "DiskReadViolation", "frame": None, "stack": PLAT}, ps
assert len(ps["undeclaredStacks"]) == 2, "an entry that is not an object is dropped"
assert m.parse_strictmode(None)["undeclaredStacks"] == [] and m.parse_strictmode({"counted": 0})["undeclaredSeen"] is None
# The naming frame: the app frame; with none, the first frame past the read's plumbing; with only plumbing, the top one.
assert m.strict_frame(ps["undeclaredStacks"][1]) == APPF
assert m.strict_frame(ps["undeclaredStacks"][0]) == "android.app.ContextImpl.getDataDir(ContextImpl.java:3315)"
assert m.strict_frame({"frame": None, "stack": PLAT[:3]}) == PLAT[0] and m.strict_frame({"stack": []}) is None
# Per launch into the summary's undeclared rows: each frame with its launches (from the first warm-up), no repeats.
sl = [dict(launch(3600, 5000, [("composition", 30, ["DiskReadViolation"])]), strictMode=ps),
      launch(3700, 5100, [("composition", 31, [])]),
      dict(launch(3800, 5200, [("composition", 32, ["DiskReadViolation"])]), strictMode=m.parse_strictmode(dict(SM, undeclaredStacks=SM["undeclaredStacks"][:1] * 2)))]
su = m.summary(sl[1:], "cold", sl[:1])
assert su["launches"][1]["strictMode"]["undeclaredStacks"][0]["stack"] == PLAT, "the whole stack is kept in the launch's line"
assert su["undeclared"] == [{"stage": "composition", "kind": "DiskReadViolation", "launches": [1, 3], "frames": [
    {"frame": "android.app.ContextImpl.getDataDir(ContextImpl.java:3315)", "launches": [1, 3]}, {"frame": APPF, "launches": [1]}]}], su["undeclared"]
# A red reason names the frame.
c = m.check_budget(dict(rep_ok, undeclared=su["undeclared"]), b)
assert c["red"] and c["reasons"] == ["stage composition: StrictMode DiskReadViolation, which its declared work does not allow (launches [1, 3]), at "
                                     "android.app.ContextImpl.getDataDir(ContextImpl.java:3315) (launches [1, 3]); " + APPF + " (launches [1])"], c["reasons"]
# --set-budget ignores the field: the same file from reports with and without it.
bare_sl = [{k: v for k, v in ln.items() if k != "strictMode"} for ln in sl]
with_sm, without = m.summary(sl[1:], "cold", sl[:1]), m.summary(bare_sl[1:], "cold", bare_sl[:1])
assert with_sm != without and m.make_budget([with_sm, r1], ["a", "b"], "d") == m.make_budget([without, r1], ["a", "b"], "d")

# A stage the run did not time is missing, a stage the file lacks is unbudgeted: listed, neither red.
c = m.check_budget({"medians": {"firstFrameMs": 3700}, "stageMedians": [{"name": "prepare", "medianMs": 50}, {"name": "newstage", "medianMs": 9},
                                                                       {"name": "style", "medianMs": None}]}, b)
st = {x["name"]: x["status"] for x in c["rows"]}
assert st == {"firstFrameMs": "ok", "fullyLoadedMs": "missing", "prepare": "ok", "tracking": "missing", "style": "missing", "newstage": "unbudgeted"}, st
assert not c["red"], c

# A renamed stage keeps its ceiling through aliases {old name: new name}.
ren = json.loads(json.dumps(b))
ren["aliases"] = {"tracking": "tracker"}
c = m.check_budget({"medians": {}, "stageMedians": [{"name": "tracker", "medianMs": 400}]}, ren)
row = next(x for x in c["rows"] if x["name"] == "tracker")
assert row["status"] == "over" and row["ceilingMs"] == 375 and c["red"], c
assert not any(x["status"] == "unbudgeted" for x in c["rows"]), c["rows"]

# The checked-in budget file reads; every ceiling sits over the medians it was set from and no higher than the rule gives
# (a ceiling is lowered by hand after an improvement, never raised).
with open(os.path.join(here, "launch-budget.json"), encoding="utf-8") as f:
    real = json.load(f)
assert real["factor"] == m.FACTOR and set(real["frames"]) == {"firstFrameMs", "fullyLoadedMs"}, real.get("frames")
assert len(real["stages"]) >= 20, "the stages of T266's list"
for k, v in list(real["frames"].items()) + list(real["stages"].items()):
    rule = m.ceiling(v["medianMs"], real["factor"], real["floorMs"])
    assert max(x for x in v["medianMs"] if x is not None) < v["ceilingMs"], (k, v)
    assert v["ceilingMs"] <= rule or (v.get("kept") and v["ceilingMs"] > rule), (k, v, rule)  # T306: kept, never lowered by --set-budget

# The seed: a fixed id per index, inside areas.json's Rainier box, a GPX the importer reads.
tid, text = m.seed_gpx(3, 50)
assert (tid, text) == m.seed_gpx(3, 50) and tid != m.seed_gpx(4, 50)[0]
with open(os.path.join(os.path.dirname(here), "areas.json"), encoding="utf-8") as f:
    w, so, e, n = json.load(f)["areas"]["rainier"]["bbox"]
assert m.RAINIER == (w, so, e, n)
ns = {"g": "http://www.topografix.com/GPX/1/1", "d": "https://jasondorjeshort.github.io/dystopo/gpx/1"}
root = ET.fromstring(text.encode("utf-8"))
assert root.find("g:trk/g:extensions/d:id", ns).text == tid
pts = root.findall("g:trk/g:trkseg/g:trkpt", ns)
assert len(pts) == 50 and all(so <= float(p.get("lat")) <= n and w <= float(p.get("lon")) <= e for p in pts)
assert len(m.seed_gpx(0, 500)[1]) < 1024 * 1024, "under the loopback server's 1 MiB body limit"

# T454: the budget per PC and the skip counter, from fixture files (a temporary budget folder and startup-judged.json).
import shutil
import tempfile
bd = tempfile.mkdtemp(prefix="t454-budget-")
try:
    def judged(last_close, **waves):
        return {"lastClose": last_close, "judged": waves}
    with open(os.path.join(bd, "launch-budget.json"), "w", encoding="utf-8") as f:
        f.write("{}")
    # No label: the default budget, as before.
    p = m.budget_plan("", bd, judged(55, default=54))
    assert p["action"] == "run" and p["budget"].endswith("/launch-budget.json") and p["machine"] is None, p
    # A label with no budget of its own: skip while fewer than two closes have passed since one judged startup.
    p = m.budget_plan("second", bd, judged(54, default=54))
    assert p["action"] == "skip" and p["skipsSoFar"] == 0 and "skip 1 of 2" in p["reason"] and "launch-budget-second.json" in p["reason"], p
    p = m.budget_plan("second", bd, judged(55, default=54))
    assert p["action"] == "skip" and p["skipsSoFar"] == 1 and "skip 2 of 2" in p["reason"], p
    # The third close: red until the PC's budget exists; the newest judged wave of any PC counts.
    p = m.budget_plan("second", bd, judged(56, default=54))
    assert p["action"] == "no-budget" and p["skipsSoFar"] == 2 and "--set-budget" in p["reason"], p
    assert m.budget_plan("second", bd, judged(56, default=54, first=55))["action"] == "skip"
    # From the tracked counter file's own shape, read as the sweep reads it.
    jf = os.path.join(bd, "startup-judged.json")
    with open(jf, "w", encoding="utf-8") as f:
        json.dump({"about": "x", "lastClose": 57, "judged": {"default": 54}, "notes": {"54": "y"}}, f)
    assert m.budget_plan("second", bd, m.load_report(jf))["action"] == "no-budget"
    with open(os.path.join(os.path.dirname(here), "tools", "startup-judged.json"), encoding="utf-8") as f:
        tracked = json.load(f)
    assert isinstance(tracked["lastClose"], int) and all(isinstance(v, int) for v in tracked["judged"].values()), tracked
    # No counter, or one without a judged wave: red, never a silent skip.
    assert m.budget_plan("second", bd, None)["action"] == "no-budget"
    assert m.budget_plan("second", bd, {"lastClose": 55, "judged": {}})["action"] == "no-budget"
    # Its own budget once set: run against it.
    with open(os.path.join(bd, "launch-budget-second.json"), "w", encoding="utf-8") as f:
        f.write("{}")
    p = m.budget_plan("second", bd, judged(60, default=54))
    assert p["action"] == "run" and p["budget"].endswith("/launch-budget-second.json"), p
    # A label that is not a short lower-case word, or that is the host's name: red.
    assert m.budget_plan("Second PC", bd, judged(54, default=54))["action"] == "no-budget"
    assert m.budget_plan("box7", bd, judged(54, default=54), host="BOX7")["action"] == "no-budget"
    # The label: the environment variable first, then machine.local.json in the first root that has one.
    r1, r2 = os.path.join(bd, "r1"), os.path.join(bd, "r2")
    os.makedirs(r1); os.makedirs(r2)
    with open(os.path.join(r2, m.MACHINE_FILE), "w", encoding="utf-8") as f:
        json.dump({"machine": "second"}, f)
    assert m.machine_label({"DYSTOPO_MACHINE": "first"}, (r1, r2)) == ("first", "DYSTOPO_MACHINE")
    assert m.machine_label({}, (r1, r2)) == ("second", m.MACHINE_FILE)
    assert m.machine_label({}, (r1,)) == ("", None)
finally:
    shutil.rmtree(bd, ignore_errors=True)

# T594: a budget is judged at text size 1.0 only (a setting never set is 1.0).
for scale in ("1.0", "1", "null", "", "1.0\r\n"):
    assert m.refused_budget(scale) is None, scale
r = m.refused_budget("2.0\n")
assert r["red"] is True and r["refused"] is True and r["rows"] == [] and "the text size is 2.0" in r["reasons"][0], r

print("ok")
