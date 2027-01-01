"""T139: the update part's derived fixture tags (android-ui.py) and the both-units part in sweep-summary.py, offline; T143: the
quiet fixtures' tags, the Diagnostics row's reading and the corridor width case.

    python -I tools/test_android_ui.py
"""
import contextlib
import importlib.util
import io
import json
import os
import re
import shutil
import struct
import urllib.error
import urllib.request
import subprocess
import sys
import tempfile
import time

here = os.path.dirname(os.path.abspath(__file__))


def load(name, file):
    spec = importlib.util.spec_from_file_location(name, os.path.join(here, file))
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


ui = load("android_ui", "android-ui.py")
summary = load("sweep_summary", "sweep-summary.py")

# tag_above: the app's reading of a tag without version.json (its leading dotted numbers), patch steps above the build.
assert ui.tag_above("0.1.10-dev") == "v0.1.11-alpha"
assert ui.tag_above("0.1.11-12-gabc1234-sweep", 3) == "v0.1.14-alpha"
assert ui.tag_above("v0.2-alpha", 2) == "v0.2.2-alpha"
assert ui.tag_above("1.0.9", 1) == "v1.0.10-alpha"  # numeric, not text: 9 + 1 is 10
try:
    ui.tag_above("dev")
    raise AssertionError("a name without numbers must be refused")
except ValueError:
    pass
# Every newer fixture of the update part has a tag of its own, all above the build (the fixed v0.1.9/10/11 before).
assert sorted(ui.ABOVE) == ["offer", "wrong-certificate", "wrong-checksum"], ui.ABOVE
tags = {k: ui.tag_above("0.1.11-sweep", n) for k, n in ui.ABOVE.items()}
assert len(set(tags.values())) == 3 and all(int(t.split(".")[2].split("-")[0]) > 11 for t in tags.values()), tags

# T143: the quiet fixtures' tags, below a build (the fixed v0.1.2-alpha before), and the report's `derived`.
assert ui.tag_below("0.1.12-dev") == "v0.1.11-alpha"
assert ui.tag_below("0.1.12-3-gabc1234-sweep", 2) == "v0.1.10-alpha"
assert ui.tag_below("0.2.0") == "v0.1.0-alpha"  # no patch to step down: the minor goes down
assert ui.tag_below("1.0") == "v0.0.0-alpha"
for bad in ("dev", "0.0.0"):
    try:
        ui.tag_below(bad)
        raise AssertionError(f"{bad!r} must be refused")
    except ValueError:
        pass
names = {"previous": "0.1.12-alpha", "current": "0.1.13-5-gabc-dev"}
offered = {"install-previous": "v0.1.11-alpha", "lower-quiet": "v0.1.12-alpha", "wrong-checksum": "v0.1.14-alpha",
           "wrong-certificate": "v0.1.15-alpha", "offer": "v0.1.16-alpha"}
assert ui.derived_tags(offered, names), offered
assert not ui.derived_tags({**offered, "lower-quiet": "v0.1.2-alpha"}, names), "a fixed tag is not derived"
assert not ui.derived_tags({}, names)
assert sorted(ui.BELOW) == ["install-previous", "lower-quiet"], ui.BELOW

# T143: the Diagnostics row read across scrolls, and its sections.
first = ["About and advanced", "Updates", "Diagnostics", "How much memory...", "Max heap: 576.0 MB", "Heap used now: 42.3 MB"]
second = ["Heap used now: 42.3 MB", "Peak since launch: 120.0 MB", "Last memory signal: none", "Last session",
          "Ended: force-stopped at 2026-10-25 14:00:01", "Last memory signal: none", "Peak heap: 150.0 MB of 576.0 MB",
          "Refresh", "Copy report"]
lines = ui.merge_screens(ui.merge_screens([], first), second)
assert lines.count("Heap used now: 42.3 MB") == 1 and lines.count("Last memory signal: none") == 2, lines
sec = ui.diagnostics_sections(lines)
assert sec["now"]["Max heap"] == "576.0 MB" and sec["now"]["Last memory signal"] == "none", sec
assert sec["last"]["Ended"].startswith("force-stopped") and ui.mb_of(sec["last"]["Peak heap"]) == 150.0, sec
assert ui.diagnostics_sections(["Updates"]) == {"now": {}, "last": {}}
assert ui.mb_of("not read") is None


# T143: the corridor width as a phone reports it (bothunits' width case), on a fake debug server.
class FakeSrv:
    def __init__(self, width):
        self.width = width

    def call(self, method, path):
        if path == "/settings":
            return 200, {"tripCorridorM": self.width}
        if path == "/areas/trips":
            return 200, {"widthM": self.width}
        return 200, {"settingsSync": {"synced": {ui.WIDTH_KEY: str(self.width)}}}


w = ui.width_state(FakeSrv(2000))
assert (w["tripCorridorM"], w["widthM"], w["synced"]) == (2000, 2000, "2000"), w

# sweep-summary: a both-units report becomes the part's carries and screenshots; a skip line is listed, not failed.
d = tempfile.mkdtemp(prefix="t139-summary-")
try:
    shots = os.path.join(d, "ui", "bothunits")
    os.makedirs(shots)
    for n in ("01-a-on-to-b-b.png", "02-a-on-to-b-a.png"):
        open(os.path.join(shots, n), "wb").close()
    report = {"part": "bothunits", "ok": True, "peer": "http://10.0.2.2:8783", "steps": [
        {"step": "peer", "ok": True}, {"step": "baseline", "ok": True},
        {"step": "a-on-to-b", "ok": True, "value": "on", "dstAfter": {"bothUnits": True}, "png": os.path.join(shots, "01-a-on-to-b-b.png")},
        {"step": "b-off-to-a", "ok": True, "value": "off", "dstAfter": {"bothUnits": False}}],
        "screenshots": [os.path.join(shots, "01-a-on-to-b-b.png")]}
    with open(os.path.join(d, "bothunits.json"), "w", encoding="utf-8") as f:
        json.dump(report, f, indent=1)  # android-ui.py's stdout: the report alone (its log lines go to stderr)
    got = summary.bothunits(d, "bothunits")
    assert got["carries"]["a-on-to-b"] == {"ok": True, "value": "on", "dstBothUnits": True}, got
    assert got["carries"]["b-off-to-a"]["dstBothUnits"] is False, got
    assert got["peer"] == "http://10.0.2.2:8783" and got["screenshots"] == ["ui/bothunits/01-a-on-to-b-b.png"], got
    assert "error" not in got, got
    sections = [s for s, _, _ in summary.sheet_images(d)]
    assert sections.count("Both units, two phones through a sync peer") == 2, sections

    # The whole script on a steps.tsv with the part run, then with it skipped for want of a second emulator.
    def run(lines):
        with open(os.path.join(d, "steps.tsv"), "w", encoding="utf-8") as f:
            f.write("".join(l + "\r\n" for l in lines))
        p = subprocess.run([sys.executable, "-I", os.path.join(here, "sweep-summary.py"), d, "--no-sheet"], capture_output=True, text=True)
        return p.returncode, json.load(open(os.path.join(d, "summary.json"), encoding="utf-8"))

    code, s = run(["bothunits\t0\t95.2\tpeer http://10.0.2.2:8783, phones emulator-5636 and emulator-5638"])
    assert code == 0 and s["parts"]["bothunits"]["ok"] and s["parts"]["bothunits"]["carries"], s
    code, s = run(["bothunits\tskip\t40.0\tskipped: the second emulator emulator-5638 (x-b) did not start (android-emu.ps1 exit 1)"])
    assert code == 0 and s["ok"] and "bothunits" not in s["parts"], s
    assert s["skipped"] and s["skipped"][0].startswith("bothunits (skipped: the second emulator"), s
finally:
    shutil.rmtree(d, ignore_errors=True)

# T176: the recenter part reads the zoom from the scale bar's description and width.
assert ui.scale_metres("Scale 500 ft") == 500 * 0.3048
assert ui.scale_metres("Scale 1 km and 0.5 mi") == 1000.0
assert ui.scale_metres("Scale 2,000 ft") == 2000 * 0.3048
assert ui.scale_metres("Scale") is None
bar = lambda desc, w: [{"desc": "Recenter", "bounds": [0, 0, 10, 10]}, {"desc": desc, "bounds": [20, 2000, 20 + w, 2060]}]
d2 = 2.625  # a Pixel 6's 420 dpi
mpp13 = ui.scale_mpp(bar("Scale 1 km", round(84 * d2 + ui.SCALE_PAD_DP * d2)), d2)  # 1 km over an 84 dp ruler
mpp14 = ui.scale_mpp(bar("Scale 500 m", round(84 * d2 + ui.SCALE_PAD_DP * d2)), d2)  # one level in: half the metres
assert ui.zoom_step(mpp13, mpp14) == 1.0, (mpp13, mpp14)
assert abs(ui.zoom_step(mpp14, ui.scale_mpp(bar("Scale 200 m", round(33.6 * d2 + ui.SCALE_PAD_DP * d2)), d2))) < 0.05
assert ui.zoom_step(None, mpp14) is None and ui.scale_mpp([{"desc": "Recenter", "bounds": [0, 0, 1, 1]}]) is None
# T353: since T346 the bar's node also holds the zoom label (8 dp after the ruler, 28 dp wide); the ruler alone counts.
def bar_z(desc, ruler_dp, zoom):
    x1 = 20 + round(ruler_dp * d2 + ui.SCALE_PAD_DP * d2)
    zx = x1 + round(ui.ZOOM_LABEL_PAD_DP * d2)
    return [{"desc": desc, "bounds": [20, 2000, zx + round(28 * d2), 2060]}, {"desc": f"Map zoom {zoom}", "bounds": [zx, 2010, zx + round(28 * d2), 2050]}]
assert abs(ui.zoom_step(ui.scale_mpp(bar_z("Scale 1 km", 84, "13.0"), d2), ui.scale_mpp(bar_z("Scale 500 m", 84, "14.0"), d2)) - 1.0) < 0.02
assert ui.zoom_label(bar_z("Scale 1 km", 84, "13.0")) == 13.0 and ui.zoom_label(bar("Scale 1 km", 100)) is None
# T353: the features part's two halves: each starts with install-map, every other step in exactly one, the order kept
# (part_features checks at run time that its step list is FEATURE_STEPS).
_m, _s, _r = ui.feature_half("map"), ui.feature_half("sky"), ui.feature_half("routes")  # T473: the routes half
assert _m[0] == _s[0] == _r[0] == "install-map" and ui.feature_half("all") == ui.feature_half("") == ui.FEATURE_STEPS
assert sorted(_m[1:] + _s[1:] + _r[1:]) == sorted(ui.FEATURE_STEPS[1:]) and not set(_m[1:]) & set(_s[1:]) and not set(_r[1:]) & set(_m[1:] + _s[1:])
assert all(list(h) == [x for x in ui.FEATURE_STEPS if x in h] for h in (_m, _s, _r))
assert _m[-1] == "drive" and _s[1:] == ("horizon", "horizon-down", "panorama", "panorama-list", "flights", "horizonflights", "peaks-tiles", "viewshed", "peaks-online", "peaks-viewed", "position-agree", "settings-mirrors", "sky-agree", "panorama-camera", "panorama-1x", "view-marker", "peak-names-level", "sky-names", "sky-first-second", "view-height", "panorama-height", "view-location", "sky-water", "gnss")  # T378, T396, T403, T408, T425, T429, T431, T430, T497, T500, T510, T515, T514, T547, T535, T531
assert _r[1:] == ("route-build-notified", "drive-names", "route-screen", "background-work", "route-fit", "route-avoided", "route-grade", "route-map-switch", "nav-drive-time", "nav-landscape", "nav-reroute", "summit-log")  # T473; T476: drive-names; T479: route-screen; T478: background-work; T485: route-fit; T480: route-avoided; T502: route-grade; T516: nav-drive-time; T518: nav-landscape; T519: nav-reroute
try:
    ui.feature_half("both")
    raise AssertionError("an unknown half was accepted")
except ValueError:
    pass
# T353: under the switch, the map's own node (same text, same bounds as on the bare map) is not the view's.
_sw = [21, 2190, 803, 2316]
_credit = {"text": "© OpenStreetMap contributors · Sources", "desc": "", "bounds": [16, 2072, 1064, 2198]}
_row = {"text": "GPS 8", "desc": "", "bounds": [40, 2200, 400, 2260]}
assert ui.under_switch([_credit, _row], _sw) == [_credit["text"], "GPS 8"]
assert ui.under_switch([_credit, _row], _sw, beneath=[dict(_credit)]) == ["GPS 8"]
assert ui.under_switch([dict(_credit, bounds=[16, 2169, 1064, 2198])], _sw, beneath=[_credit]) == []  # clipped by the view: the map's
assert ui.under_switch([dict(_credit, bounds=[16, 2100, 1064, 2230])], _sw, beneath=[_credit]) == [_credit["text"]]  # moved: the view's

# T185: the checked capture (android-firstrun.py's Device.capture) on a fake adb: empty, cut short, then good bytes.
fr = ui.firstrun
png_dir = tempfile.mkdtemp(prefix="t185-png-")
fr.check.encode_png(fr.check.Raster(3, 2, bytearray(range(18))), os.path.join(png_dir, "good.png"))
GOOD = open(os.path.join(png_dir, "good.png"), "rb").read()
shutil.rmtree(png_dir, ignore_errors=True)
assert fr.png_problem(GOOD) is None and fr.png_problem(b"") == "empty"
assert fr.png_problem(GOOD[:len(GOOD) // 2]).startswith("cut short") and fr.png_problem(b"<html>").startswith("not a PNG")


def raw_frame(w, h, fmt=1, head=16):
    return struct.pack("<III", w, h, fmt) + bytes(head - 12) + bytes(range(w * h * 4))


GOOD_RAW = raw_frame(2, 2)
assert fr.raw_problem(GOOD_RAW) is None and fr.raw_problem(raw_frame(2, 2, head=12)) is None
assert fr.raw_problem(GOOD_RAW[:-3]).startswith("cut short") and fr.raw_problem(b"\x00" * 8).startswith("short")


class FakeAdb:
    """subprocess.run for Device: answers each screencap with the next (exit code, stdout, stderr) of a script, or raises
    TimeoutExpired for the entry "timeout". Records the commands and the sleeps."""

    def __init__(self, answers):
        self.answers, self.cmds, self.sleeps = list(answers), [], []

    def __call__(self, cmd, capture_output=True, timeout=60):
        self.cmds.append(cmd)
        a = self.answers.pop(0)
        if a == "timeout":
            raise subprocess.TimeoutExpired(cmd, timeout)
        code, out, err = a
        return subprocess.CompletedProcess(cmd, code, out, err)

    def sleep(self, s):
        self.sleeps.append(s)


def fake_device(answers):
    fake = FakeAdb(answers)
    d = tempfile.mkdtemp(prefix="t185-capture-")
    return fr.Device("emulator-5999", d, exe="adb-fake", run=fake, sleep=fake.sleep), fake, d


def reset_stats():
    fr.CAPTURE_STATS.update(captures=0, retries=0, failures=0, reasons=[])


# screencap: empty, cut short, good; the file is the good PNG, two retries after 0.5 and 1 s, counted.
reset_stats()
dev, fake, d = fake_device([(0, b"", b""), (0, GOOD[:40], b""), (0, GOOD, b"")])
try:
    path, raw = dev.screencap("install-previous")
    assert raw == GOOD and open(path, "rb").read() == GOOD and os.path.basename(path) == "01-install-previous.png", path
    assert fake.sleeps == [0.5, 1] and dev.capture_retries == 2 and len(fake.cmds) == 3, (fake.sleeps, fake.cmds)
    assert all(c[-2:] == ["screencap", "-p"] and c[:3] == ["adb-fake", "-s", "emulator-5999"] for c in fake.cmds), fake.cmds
    rep = fr.capture_report()
    assert rep["captureRetries"] == 2 and len(rep["captureRetryReasons"]) == 2 and "captureFailures" not in rep, rep
    assert "1: empty" in rep["captureRetryReasons"][0] and "cut short" in rep["captureRetryReasons"][1], rep
finally:
    shutil.rmtree(d, ignore_errors=True)

# Every attempt empty: four retries (0.5, 1, 2, 4 s), one error naming all five attempts, and no file written at all.
reset_stats()
dev, fake, d = fake_device([(0, b"", b"")] * 5)
try:
    try:
        dev.screencap("never")
        raise AssertionError("an empty capture must not pass")
    except fr.CaptureError as e:
        assert "failed 5 times" in str(e) and "5: empty" in str(e), str(e)
    assert fake.sleeps == [0.5, 1, 2, 4] and os.listdir(d) == [] and dev.shots == 0, (fake.sleeps, os.listdir(d))
    assert fr.capture_report()["captureRetries"] == 4 and fr.capture_report()["captureFailures"] == 1
finally:
    shutil.rmtree(d, ignore_errors=True)

# A failing exit code (with its stderr in the reason) and a timeout are retried like empty bytes.
reset_stats()
dev, fake, d = fake_device([(1, b"", b"error: closed"), "timeout", (0, GOOD, b"")])
try:
    assert dev.screencap("x")[1] == GOOD and dev.capture_retries == 2
    reasons = fr.CAPTURE_STATS["reasons"]
    assert "exit 1 (error: closed)" in reasons[0] and "exit None (no answer within 60 s)" in reasons[1], reasons
finally:
    shutil.rmtree(d, ignore_errors=True)

# Raw frames (Device.frame, which the parts' still() uses): empty, cut short, then a whole 2x2 RGBA frame.
reset_stats()
dev, fake, d = fake_device([(0, b"", b""), (0, GOOD_RAW[:-5], b""), (0, GOOD_RAW, b"")])
try:
    t, r = dev.frame()
    assert (r.w, r.h) == (2, 2) and r.px(1, 0) == (4, 5, 6) and t is not None, (r.w, r.h, r.px(1, 0))
    assert all("-p" not in c for c in fake.cmds) and fake.sleeps == [0.5, 1], fake.cmds
finally:
    shutil.rmtree(d, ignore_errors=True)

# A raw format raw_raster cannot read (RGB_565 here) is not retried: PNG frames from then on, with no raw capture first.
reset_stats()
dev, fake, d = fake_device([(0, struct.pack("<III", 2, 2, 4) + bytes(4) + bytes(8), b""), (0, GOOD, b""), (0, GOOD, b"")])
try:
    _, r = dev.frame()
    assert (r.w, r.h) == (3, 2) and not dev.raw_frames and fake.sleeps == [], (r.w, fake.sleeps)
    _, r = dev.frame()
    assert [c[-1] for c in fake.cmds] == ["screencap", "-p", "-p"] and fr.CAPTURE_STATS["retries"] == 0, fake.cmds
finally:
    shutil.rmtree(d, ignore_errors=True)

# Run.step: a failed step whose failure screenshot never comes good reports the error and no png (wave 22's 0-byte
# 01-install-previous-failed.png is not written).
reset_stats()
dev, fake, d = fake_device([(0, b"", b"")] * 5)
ui.dismiss_foreign = lambda dev: None  # no uiautomator on the fake
try:
    r = ui.Run(dev)
    assert not r.step("install-previous", lambda: {"ok": False, "error": "boom"})
    assert "png" not in r.steps[0] and os.listdir(d) == [], (r.steps[0], os.listdir(d))
finally:
    shutil.rmtree(d, ignore_errors=True)
reset_stats()

# T191: a step whose process cannot be created (WinError 1455, the paging file full: the 2026-10-31 sweep's record and
# alive steps) fails at once, says so, and tries no failure screenshot (that would need a process too).
if os.name == "nt":
    reset_stats()
    dev, fake, d = fake_device([])  # no answers: a screencap attempt would fail the test by popping an empty list

    def no_process():
        raise OSError(22, "The paging file is too small for this operation to complete", None, 1455)
    try:
        r = ui.Run(dev)
        t0 = time.time()
        assert not r.step("alive", no_process)
        s = r.steps[0]
        assert time.time() - t0 < 2 and s.get("hostOutOfMemory") is True and "paging file" in s["error"] and "png" not in s, s
        assert fake.cmds == [], fake.cmds
        assert ui.host_out_of_memory(MemoryError()) and not ui.host_out_of_memory(OSError(2, "missing"))
    finally:
        shutil.rmtree(d, ignore_errors=True)
    reset_stats()

# T219: the wave's labels, old and new. The route card's header: distance then " · ", with or without a climb.
for line in ("1.8 mi · up 1318 ft · typical 1:15", "2.1 km · 0:40", "1.8 mi · +1318 ft · 1:15", "900 ft · down 300 ft · 0:20"):
    assert re.match(ui.CARD, line), line
for line in ("Nov 3 · 1.2 mi", "Tracks · 3", "From: Paradise"):
    assert not re.match(ui.CARD, line), line
assert ui.route_rows(["Routes", "Paradise to Panorama Point", "1.8 mi · up 1318 ft · 1:15 hike", "Route", "2.1 km · 0:40 bike", "1 via point"]) == \
    (["1.8 mi · up 1318 ft · 1:15 hike", "2.1 km · 0:40 bike"], ["Paradise to Panorama Point", "Route"])
# The Tracks sheet's title and the older list; the row's line, new and old, and one track across the upgrade.
assert re.match(ui.TRACKS_LIST, "Tracks · 12") and re.match(ui.TRACKS_LIST, "Sync status") and not re.match(ui.TRACKS_LIST, "Tracks")
new = ui.parse_track_rows(["Tracks · 1", "● Track 2026-11-03 04:39\nNov 3 · 312 ft", "On foot ›"])
old = ui.parse_track_rows(["Track 2026-11-03 04:39\n14 pts  312 ft\nrecording", "Share"])
assert new == [("Track 2026-11-03 04:39", "Nov 3 · 312 ft")] and old == [("Track 2026-11-03 04:39", "14 pts  312 ft")], (new, old)
assert ui.same_first_track(old, new) and ui.same_first_track(new, new) and not ui.same_first_track(new, [("Track 2026-11-03 04:39", "Nov 3 · 1 mi")])
assert not ui.same_first_track([], new) and not ui.same_first_track(new, [("Track 2026-11-04 09:00", "Nov 4 · 1 mi")])
# T262: the Tracks and routes screen: its title, a track's name and line as two texts, the eye's words, a route's row.
assert re.match(ui.TRACKS_LIST, "Tracks and routes") and re.match(ui.TRACKS_SCREEN, "Tracks and routes")
t262 = ["Tracks and routes", "All · 3", "Tracks · 2", "Track 2026-11-03 04:39", "On foot · Nov 3 · 312 ft", "Shown", "More actions for x",
        "Track 2026-11-02 10:00", "Track · Nov 2 · 0.2 mi · recording", "Hidden"]
assert ui.parse_track_rows(t262) == [("Track 2026-11-03 04:39", "On foot · Nov 3 · 312 ft"), ("Track 2026-11-02 10:00", "Track · Nov 2 · 0.2 mi · recording")]
assert ui.track_states(t262) == ["Shown", "Hidden"]
assert ui.same_first_track(new, ui.parse_track_rows(t262)), "the sheet's row and the screen's row are one track"
assert not ui.same_first_track(new, [("Track 2026-11-03 04:39", "On foot · Nov 3 · 1 mi")])
assert ui.route_rows(["Paradise to Panorama Point", "Hike route · Nov 10 · 1.8 mi · up 1318 ft · 1:15", "Line route · Nov 9 · 2.1 km · 0:40"]) ==     (["1.8 mi · up 1318 ft · 1:15", "2.1 km · 0:40"], ["Paradise to Panorama Point", "Hike route · Nov 10 · 1.8 mi · up 1318 ft · 1:15"])
# T222's failure line and the older ones; a sentence that says it worked is no failure.
for line in ("Download stopped: the connection dropped.", "Sync failed: could not reach your server", "Download failed: timeout"):
    assert re.search(ui.FAILED, line), line
for line in ("Synced with your server: 14 sent, nothing new received", "Syncing with your server", "Paused at 40%. Continues when you are online"):
    assert not re.search(ui.FAILED, line), line
# T223's version lines and the update line.
for line in ("This build: 0.1.19-alpha", "Up to date · 0.1.19-alpha"):
    assert re.match(ui.VERSION_LINE, line), line
assert re.match(ui.UPDATE_LINE, "Up to date · 0.1.19-alpha")
# T305: the failure sentences end the wait for a result; one answered by GitHub's rate limit, or a spent quota, is a skip.
for line in ("The update check did not work. Try again later.", "GitHub did not answer. Try again later.", "No connection.",
             "The connection was cut. Try again later.", "Could not read the release list.", "Update check failed: HTTP 500"):
    assert re.match(ui.UPDATE_LINE, line), line
limited = ["11-18 10:37:46.179 W/DystopoUpdate( 5920): update check failed (attempt 1): other 403: HTTP 403 from api.github.com (rate limited; try later)",
           "11-18 10:37:46.181 I/DystopoUpdate( 5920): update failed: The update check did not work. Try again later."]
assert "rate limit" in ui.rate_limited_skip("The update check did not work. Try again later.", limited, None)
assert ui.rate_limited_skip("The update check did not work. Try again later.", limited[1:], None) is None, "not limited: a failure"
assert ui.rate_limited_skip("Up to date · 0.1.32-alpha", limited, None) is None
assert "resets 18:47 UTC" in ui.rate_limited_skip(None, [], {"remaining": 0, "limit": 60, "reset": 1795027678})
assert ui.rate_limited_skip(None, [], {"remaining": 12, "limit": 60, "reset": 1795027678}) is None and ui.rate_limited_skip(None, [], None) is None


# T556: the real-api step whole, with the screen, the log and the quota simulated: a 404 of the releases API is a skip
# that names the repository's visibility; every other failure stays a failure.
class _ApiDev:
    def shell(self, *a, **k):
        return ""

    def wait_for(self, pattern, timeout):
        return None, []


class _ApiLog:
    def __init__(self, earlier, failures):
        self.kept, self.failures = list(earlier), failures

    def lines(self):
        return list(self.kept)


def _failed(attempt, what):
    return [f"12-20 10:00:0{attempt}.000 W/DystopoUpdate( 5920): update check failed (attempt {attempt}): {what}",
            "12-20 10:00:09.000 W/DystopoUpdate( 5920): \tat app.Updater.check(Updater.kt:207)"]


def _real_api(sentence, *failures, earlier=()):
    """The step's record as the part reports it, and the part's report as sweep-summary.py reads it."""
    log = _ApiLog(earlier, failures)

    def check(dev, timeout):
        for n, what in enumerate(log.failures, 1):
            log.kept += _failed(n, what)
        return sentence, "updates-row.png"

    kept = ui.github_core_quota, ui.check_for_updates, ui.close_sheet
    ui.github_core_quota, ui.check_for_updates, ui.close_sheet = (lambda: {"remaining": 60, "limit": 60, "reset": 0}), check, (lambda dev: None)
    try:
        run = ui.Run()
        run.step("real-api", lambda: ui.real_api_step(_ApiDev(), log))
    finally:
        ui.github_core_quota, ui.check_for_updates, ui.close_sheet = kept
    report = run.report()
    return run.steps[0], report, summary.ui_steps(report)


_other, _server = "The update check did not work. Try again later.", "GitHub did not answer. Try again later."
_404 = "other 404: HTTP 404 from api.github.com"
_step, _report, _read = _real_api(_other, _404)
_why = ("the releases API answered 404: the repository is not public, or not reachable without a token "
        "(The update check did not work. Try again later.)")
assert _step["ok"] and _step["skipped"] == _why and "error" not in _step, _step
assert _report["ok"] and _read == {"steps": {"real-api": True}, "skippedSteps": {"real-api": _why}}, (_report, _read)
_500, _timeout = "server 500: HTTP 500 from api.github.com", "timeout: timeout (SocketTimeoutException)"
for _sentence, _failures, _earlier in (
        (_server, (_500, _500), ()), (_server, (_timeout, _timeout), ()),
        ("Could not read the release list.", ("parse: no array in the body",), ()),  # a wrong body
        ("No connection.", ("network: refused (ConnectException)",), ()),
        (_other, ("other 401: HTTP 401 from api.github.com",), ()),
        (_other, ("other 404: HTTP 404 from github.com",), ()),  # a file of a release, not the releases API
        (_other, ("other: too many redirects",), _failed(1, _404)),  # an earlier check's 404 says nothing about this one
        (_other, (), _failed(1, _404)),  # T557: nor when this check logged no failure at all
        (_other, (), ()), ("Update to 0.1.60-alpha is ready", (), ())):
    _step, _report, _read = _real_api(_sentence, *_failures, earlier=_earlier)
    assert not _step["ok"] and "skipped" not in _step and _step["error"] == f"real API: {_sentence}", _step
    assert not _report["ok"] and _read["error"] == f"real-api: real API: {_sentence}", (_report, _read)
_step, _report, _read = _real_api("Up to date · 0.1.59-alpha")
assert _step["ok"] and "skipped" not in _step and "skippedSteps" not in _read, _step
print("test_android_ui (T556): ok")
# end T556


# T305: the Diagnostics row's own fold, not the Updates row's of the same name (open on Hide after a failed check).
class FoldScreen:
    find = ui.firstrun.Device.find


def node(text, top):
    return {"text": text, "desc": "", "bounds": [60, top, 1000, top + 40]}


page = [node("Updates", 300), node("Technical details", 600), node("Hide", 600), node("Kind: other, HTTP 403", 700),
        node("Technical details", 930), node("Show", 930), node("How much memory the app uses and how the last recording went.", 1010),
        node("Report a problem", 1120)]
assert ui.diagnostics_fold(FoldScreen(), page)["bounds"][1] == 930
assert ui.diagnostics_fold(FoldScreen(), page[:4]) is None, "the row's line not on screen yet: scroll, tap nothing"
assert ui.diagnostics_fold(FoldScreen(), [node("Technical details", 200), node("How much memory the app uses", 260)])["bounds"][1] == 200
# Only the documents app's button is the save dialog's: the route card has a Save of its own.
assert ui.is_save_button({"pkg": "com.google.android.documentsui", "text": "SAVE", "bounds": [0, 0, 1, 1]})
assert ui.is_save_button({"pkg": "com.android.documentsui", "text": "Save", "bounds": [0, 0, 1, 1]})
assert not ui.is_save_button({"pkg": "io.github.jasondorjeshort.dystopo", "text": "Save", "bounds": [0, 0, 1, 1]})

# The Close of the sheet on top is the last in the tree.
closes = [{"text": "Close", "bounds": [0, 0, 1, 1], "id": "tracks"}, {"text": "Done", "bounds": [0, 0, 1, 1]}, {"text": "Close", "bounds": [2, 2, 3, 3], "id": "status"}]
assert ui.top_close(closes)["id"] == "status" and ui.top_close([]) is None

# A node's place counts once two dumps agree: a page still moving is not tapped.
class Moving:
    def __init__(self):
        self.tops = iter([300, 200, 100, 100])

    def nodes(self):
        return [{"text": "Refresh", "bounds": [0, next(self.tops), 10, 10]}]

    def find(self, pattern, nodes):
        return nodes[0]

    def texts(self):
        return []


# T578b: under other apps' notices, folded or not, the app's own is folded: it is opened (not theirs), then its button tapped; the
# Cancel on the app's own screen never is.
class Shade:
    def __init__(self, folded):
        self.folded, self.taps = folded, []

    def shell(self, *a, **k):
        return ""

    def nodes(self):
        def n(y, **k):
            return {"pkg": "com.android.systemui", "text": "", "desc": "", **k, "bounds": [0, y, 1, y + 10]}
        return [n(0, pkg="the.app", text="Cancel"), n(100, text="Another notice"), n(105, desc="Expand"), n(200, text="Mine"),
                n(205, desc="Expand" if self.folded else "Collapse"), n(300, text="A third"), n(305, desc="Expand")] + ([] if self.folded else [n(230, text="Cancel")])

    def tap(self, n):
        self.taps.append((n["bounds"][1], n["text"] or n["desc"]))
        self.folded = False


real_sleep = ui.time.sleep
ui.time.sleep = lambda s: None
try:
    for folded, taps in ((True, [(205, "Expand"), (230, "Cancel")]), (False, [(230, "Cancel")])):
        shade = Shade(folded)
        assert ui.shade_tap(shade, "Cancel", title="Mine") and shade.taps == taps, shade.taps
    assert ui.settled(Moving(), "^Refresh$")["bounds"][1] == 100
finally:
    ui.time.sleep = real_sleep

# T235 (ADR 0056 B1b): the one list's labels, the Packs screen's still accepted.
for label in ("Packs", "Offline maps"):
    assert re.search(ui.PACKS_CHIP, label), label
assert not re.search(ui.PACKS_CHIP, "Offline maps ›") and not re.search(ui.PACKS_CHIP, "Offline areas")
for header in ("▸ From server", "▾ From server", "From server"):
    assert re.search(ui.FROM_SERVER, header), header
assert re.search(ui.ADD_FOLD, "▸ More ways to add a map") and re.search(ui.ADD_FOLD, "▾ More ways to add a map")
assert not re.search(ui.ADD_FOLD, "From server")
# A finished catalog download: the catalog row's word, the Packs screen's words, or one more row of the list reading Saved.
assert ui.pack_saved(["rainier", "INSTALLED"]) and ui.pack_saved(["ACTIVE"]) and ui.pack_saved(["Saved as rainier"])
assert ui.pack_saved(["default", "Saved", "rainier", "Saved"], saved_before=1)
assert ui.pack_saved(["rainier", "Tidying this map: 40%"]) and ui.pack_saved(["rainier", "On this phone as rainier"])  # T590
assert not ui.pack_saved(["default", "Saved", "rainier", "Downloading 40%"], saved_before=1)


class Folded:
    """A list whose fold is below the window until one swipe, then shows folded."""
    def __init__(self):
        self.swipes, self.taps = 0, []

    def wait_for(self, pattern, timeout):
        n = {"text": "▸ More ways to add a map", "bounds": [0, 0, 1, 1]} if self.swipes else None
        return (n if n and re.search(pattern, n["text"]) else None), []

    def shell(self, *a):
        if a[:2] == ("input", "swipe"):
            self.swipes += 1
        return "Physical size: 1080x2400" if a[:2] == ("wm", "size") else "Physical density: 420"

    def tap(self, n):
        self.taps.append(n["text"])


ui.time.sleep = lambda s: None
try:
    f = Folded()
    assert ui.open_fold_header(f, ui.ADD_FOLD)["text"].endswith("add a map") and f.swipes == 1 and f.taps == ["▸ More ways to add a map"]
    g = Folded()
    assert ui.open_fold_header(g, ui.FROM_SERVER, swipes=2) is None and g.swipes == 3 and not g.taps
finally:
    ui.time.sleep = real_sleep

# T243: the long-press card's nodes from its coordinate line to Cancel, and another element's node inside it (478deae5's
# strip, drawn above the card, its semantics node left under it); the window holding the card is not one.
def card_node(text, b, desc="", click=True):
    return {"text": text, "desc": desc, "cls": "TextView", "clickable": click, "bounds": b, "pkg": ui.PACKAGE}


card = [card_node("", [0, 0, 1080, 2400], click=False), card_node("46.80241, -121.72892", [47, 1822, 907, 1859], click=False),
        card_node("Route to here", [47, 2026, 262, 2063]), card_node("Waypoint here", [304, 2026, 534, 2152]),
        card_node("Cancel", [885, 2101, 1011, 2219]), card_node("© OpenStreetMap contributors", [16, 2219, 1064, 2345])]
strip = card_node("", [0, 2063, 404, 2189], desc="elevation 61 ft · climb – ft/h")
actions, intruders = ui.card_intruders(card + [strip, card_node("", [336, 1619, 740, 1745], desc="the strip where it is drawn")])
assert list(actions) == ["Route to here", "Waypoint here", "Cancel"], actions
assert intruders == [["elevation 61 ft · climb – ft/h", [0, 2063, 404, 2189]]], intruders
assert ui.card_intruders(card) == (actions, []) and ui.card_intruders(card[:1]) == ({}, [])

# T253: the record steps end a recording as a user does: Pause, then Finish; a build before T253 by its one Stop. The
# folded chip reads the red distance while recording, and Hide folds the bar (the "×" on an older build).
class Recorder:
    """The bar's chips by state: folded, or unfolded with its record group."""
    def __init__(self, old=False):
        self.state, self.open, self.old, self.taps = "recording", False, old, []

    def nodes(self):
        if not self.open:
            label = "● 1.2 km" if self.state != "idle" else "Tracks"
            return [{"text": "Waypoint", "desc": "", "bounds": [0, 0, 1, 1]}, {"text": label, "desc": "", "bounds": [2, 0, 3, 1]}]
        group = {"idle": ["Record"], "recording": ["Stop"] if self.old else ["Pause"], "paused": ["Resume", "Finish"]}[self.state]
        names = (["×"] if self.old else ["Hide"]) + ["Waypoint", "Tracks"] + group
        return [{"text": t, "desc": "", "bounds": [i, 0, i + 1, 1]} for i, t in enumerate(names)]

    def texts(self, nodes=None):
        return [n["text"] for n in (nodes or self.nodes())]

    def find(self, pattern, nodes=None, exact=False):
        return next((n for n in (nodes or self.nodes()) if re.search(pattern, n["text"])), None)

    def wait_for(self, pattern, timeout, exact=False):
        nodes = self.nodes()
        return self.find(pattern, nodes), nodes

    def tap(self, n):
        t = n["text"]
        self.taps.append(t)
        if t.startswith("●") or t == "Tracks":
            self.open = True
        elif t in ("Hide", "×"):
            self.open = False
        elif t == "Pause":
            self.state = "paused"
        elif t == "Resume":
            self.state = "recording"
        elif t in ("Finish", "Stop"):
            self.state = "idle"

    def tap_text(self, pattern, timeout=15, exact=False):
        n = self.find(pattern)
        if not n:
            raise RuntimeError(pattern)
        self.tap(n)
        return n


for old, taps in ((False, ["● 1.2 km", "Pause", "Finish"]), (True, ["● 1.2 km", "Stop"])):
    r = Recorder(old)
    ui.finish_recording(r)
    assert r.state == "idle" and r.taps == taps, (old, r.taps)
    ui.close_tracks(r)
    assert not r.open and r.taps[-1] == ("×" if old else "Hide"), r.taps
r = Recorder()
r.state, r.open = "paused", True
ui.finish_recording(r)
assert r.taps == ["Finish"], r.taps  # already paused: Finish alone

# T272: the recording notification's actions read from dumpsys: Pause alone while recording, Resume and Finish paused.
DUMP = """  NotificationRecord(0x0123: pkg=com.other user=UserHandle{0} id=31 tag=null importance=2
        actions={
            [0] "Stop" -> PendingIntent{1}
        }
  NotificationRecord(0x058d: pkg=%s user=UserHandle{0} id=31 tag=null importance=2 key=0|x: Notification(channel=tracking actions=%d vis=PRIVATE))
      uid=10209 userId=0
        actions={
%s
        }
      effectiveNotificationChannel=NotificationChannel{mId='tracking'}
"""
row = '            [%d] "%s" -> PendingIntent{443dd01: PendingIntentRecord{7808c8d %s broadcastIntent}}'
assert ui.notification_actions(DUMP % (ui.PACKAGE, 1, row % (0, "Pause", ui.PACKAGE))) == ["Pause"]
assert ui.notification_actions(DUMP % (ui.PACKAGE, 2, row % (0, "Resume", ui.PACKAGE) + "\n" + row % (1, "Finish", ui.PACKAGE))) == ["Resume", "Finish"]
assert ui.notification_actions("nothing posted") is None
assert ui.notification_actions(DUMP.split("  NotificationRecord(0x058d")[0]) is None  # another app's id 31 is not ours

print("test_android_ui: ok")

# T278: a kept Walk's row says "Walk route"; a trip kept before T278 still "Hike route"; the Trip details row's title.
assert ui.route_row_words(["Chamonix streets", "Walk route · Nov 13 · 2.3 km · 0:33", "Hike route · Nov 9 · 1.8 mi · up 1318 ft · 1:15", "Walk"]) == ["Walk", "Hike"]
assert ui.route_rows(["Chamonix streets", "Walk route · Nov 13 · 2.3 km · 0:33"]) == (["2.3 km · 0:33"], ["Chamonix streets"])
assert re.match(ui.TRIP_DETAILS, "▸ Trip details") and re.match(ui.TRIP_DETAILS, "▾ Trip details") and not re.match(ui.TRIP_DETAILS, "Trip details") and re.match(ui.TRIP_DETAILS, "▸ Trip details  2 water places")
# end T278

# T288: the features part's drive step. The zoom that fits both ends; the pack it drives on; a filled choice; the row's
# values and lines as the app draws them (SettingsPages.kt) and the card's fuel line (RouteControls.kt).
for key, d in ui.DRIVES.items():
    c, z = ui.drive_view(d["from"], d["to"], 1080, 2400, 2.625)
    pts = [ui.to_screen(*p, *c, z, 1080, 2400, 2.625) for p in (d["from"], d["to"])]
    # T441: above the readout bar (y 1352 to 1478 while the start-set card shows) and below the chips (to y 540).
    assert 9 <= z <= 14 and all(100 < x < 980 and 600 <= y <= 1248 for x, y in pts), (key, z, pts)
assert ui.drive_view((45.8905, 6.8), (45.8905, 6.8), 1080, 2400, 2.625)[1] == 14.0
class _A:
    drive_osm, drive_dem = os.path.join(here, "no-such-pack.pmtiles"), ""
assert ui.drive_pack(_A()) == ("rainier", None, None)
_A.drive_osm = os.path.abspath(__file__)
assert ui.drive_pack(_A())[0] == "montblanc"
_r = fr.check.Raster(40, 10, bytearray([240] * 40 * 10 * 3))
for y in range(10):
    for x in range(20):
        _r.data[(y * 40 + x) * 3:(y * 40 + x) * 3 + 3] = bytes([110, 60, 30])  # the chips' brown
assert ui.filled(_r, {"bounds": [0, 0, 20, 10]}) and not ui.filled(_r, {"bounds": [20, 0, 40, 10]})
pages = open(os.path.join(os.path.dirname(here), "androidApp", "src", "main", "kotlin", "io", "github", "jasondorjeshort", "dystopo", "app",
                          "settings", "SettingsPages.kt"), encoding="utf-8").read()
for key, label, line in ui.DRIVE_PREFS:
    assert re.search(r'DrivePreference\.%s, "%s", "%s' % (key.upper(), re.escape(label), re.escape(line)), pages), (key, label)
assert re.search(ui.FUEL_LINE, "about 33 % less fuel than the least-time route, under a minute longer")
assert re.search(ui.FUEL_LINE, "Planned for least time: the server does not plan for least fuel.")
assert not re.search(ui.FUEL_LINE, "Based on typical driving speeds")
assert re.match(ui.CARD, "4.8 mi · up 365 ft, down 347 ft · 0:08")
print("test_android_ui (T288): ok")

# T300: the drive step puts back the row's value and removes the pack files it pushed, on success and on failure alike;
# a pack that was there before is left. A fake phone: its packs folder and its Plan drives for value.
class _Phone:
    def __init__(self, files, value="time"):
        self.files, self.value, self.shots, self.cold = set(files), value, 0, 0

    def shell(self, *a, **kw):
        if a[0] == "ls":
            return " ".join(sorted(self.files))
        if a[0] == "rm":
            self.files.discard(a[-1].rsplit("/", 1)[-1])
        return ""

    def screencap(self, name):
        self.shots += 1
        return f"{self.shots:02d}-{name}.png", b""

    def find(self, pattern, nodes=None):
        return {"text": pattern}

    def tap(self, n):
        pass

    def wait_for(self, pattern, timeout):
        return {"text": "How the phone plans a drive"}, []

    def remove(self, name):  # T590: ui.remove_map, by the row's own Remove
        self.files = {f for f in self.files if not f.startswith(name)}
        return True


def _drive_run(files, value, fail_at=None, phone_cls=_Phone):
    phone = phone_cls(files, value)
    calls = []

    def push(dev, name, dem, osm):
        if fail_at == "push":
            raise RuntimeError("adb push failed")
        dev.files |= {f"{name}-dem.pmtiles", f"{name}-outdoors.pmtiles"}

    def set_pref(dev, key, label, line):
        calls.append(("set", key, label))
        dev.value = next(k for k, lab, _l in ui.DRIVE_PREFS if lab == label)
        return {"line": line, "filled": {label: True}, "png": f"drive-row-{key}.png"}

    def plan(dev, key, a, b, first=False, fuel_wait=0):
        if fail_at == key:
            raise RuntimeError(f"no drive card ({key})")
        return {"card": "4.8 mi · 0:08", "second": "Based on typical driving speeds", "fuelLine": "absent", "routeLinePx": 400, "png": f"drive-{key}.png"}

    def cold(dev, lat, lon, z, cold=False):
        dev.cold += cold

    patches = {"drive_pack": lambda args: ("montblanc", "d.pmtiles", "o.pmtiles"), "push_packs_only": push,
               "drive_row": lambda dev: (None, []), "drive_value": lambda dev, nodes: (dev.value, {dev.value: True}),
               "extended_row": lambda dev, nodes: None, "set_drive_pref": set_pref, "plan_drive": plan,
               "clear_route": lambda dev: None, "close_sheet": lambda dev: None, "open_map": cold, "remove_map": lambda dev, name: dev.remove(name),
               "pack_list": lambda dev, name: {"rows": sorted(dev.files), "names": any(name in f for f in dev.files), "png": "packs.png"}}
    saved = {k: getattr(ui, k) for k in patches}
    sleep = ui.time.sleep
    try:
        for k, v in patches.items():
            setattr(ui, k, v)
        ui.time.sleep = lambda s: None
        r = ui.drive_step(phone, None)
    finally:
        for k, v in saved.items():
            setattr(ui, k, v)
        ui.time.sleep = sleep
    return r, phone, calls


rainier = {"rainier-dem.pmtiles", "rainier-outdoors.pmtiles"}
mb = {"montblanc-dem.pmtiles", "montblanc-outdoors.pmtiles"}
# Success: the row from Least time (the default) through each value, back to Least time; the pushed pair gone.
r, phone, calls = _drive_run(rainier, "time")
assert r["ok"], r
assert phone.value == "time" and phone.files == rainier and phone.cold == 1, (phone.value, phone.files)
assert r["restored"]["value"] == "time" and r["restored"]["rowAfter"] == "time" and sorted(r["restored"]["removed"]) == sorted(mb), r["restored"]
assert calls[-1] == ("set", "restore", "Least time"), calls
# The value before was another one: that one is put back.
r, phone, _c = _drive_run(rainier, "fuel")
assert r["ok"] and phone.value == "fuel" and r["rowBefore"] == {"fuel": True}, r
# Failure part way (the second drive): the step fails with its reason, and both are still put back.
r, phone, calls = _drive_run(rainier, "time", fail_at="fuel")
assert not r["ok"] and "no drive card (fuel)" in r["error"], r
assert phone.value == "time" and phone.files == rainier and r["restored"]["ok"], (phone.value, phone.files, r["restored"])
# A push cut short: what it left is removed, the row (never read) is not touched and the report says so.
r, phone, calls = _drive_run(rainier, "quick", fail_at="push")
assert not r["ok"] and phone.files == rainier and phone.value == "quick" and not any(c[0] == "set" for c in calls), (phone.files, calls)
assert "not read" in r["error"], r
# The pair was there before the step: it is left where it was.
r, phone, _c = _drive_run(rainier | mb, "time")
assert r["ok"] and phone.files == rainier | mb and r["restored"]["removed"] == [] and "packList" not in r["restored"], r["restored"]
# A file the phone keeps (rm refused) fails the step and names it.
class _Stuck(_Phone):
    def shell(self, *a, **kw):
        return "" if a[0] == "rm" else super().shell(*a, **kw)

    def remove(self, name):
        raise RuntimeError(f"{name} is on the list 30 s after its Remove")
r, phone, _c = _drive_run(rainier, "time", phone_cls=_Stuck)
assert not r["ok"] and "not removed" in r["error"] and "after its Remove" in r["error"] and "still lists montblanc" in r["error"], r["error"]


# T590: remove_map opens the row, taps Remove and then the question's own Remove; a list without the row is left as it is.
class _List:
    def __init__(self, rows, asks=True):
        self.rows, self.asks, self.open, self.asked, self.taps = rows, asks, None, False, []

    def shell(self, *a, **kw):
        return ""

    def texts(self, nodes=None):
        return self.rows

    def tap_text(self, pattern, timeout=15):
        self.taps.append("list")

    def find(self, pattern, nodes=None):
        shown = self.rows + (["Remove"] if self.open else []) + (["Cancel"] if self.asked else [])
        return next(({"text": t} for t in shown if re.search(pattern, t)), None)

    def wait_for(self, pattern, timeout):
        return self.find(pattern), []

    def tap(self, n):
        self.taps.append(n["text"])
        if n["text"] != "Remove":
            self.open = n["text"]
        elif self.asked:
            self.rows, self.open, self.asked = [x for x in self.rows if x != self.open], None, False
        else:
            self.asked = self.asks


_saved = {k: getattr(ui, k) for k in ("screen", "close_sheet")}
_sleep = ui.time.sleep
try:
    ui.screen, ui.close_sheet, ui.time.sleep = lambda dev: (1080, 2400, 420), lambda dev: dev.taps.append("closed"), lambda s: None
    _l = _List(["rainier", "montblanc"])
    assert ui.remove_map(_l, "montblanc") and _l.rows == ["rainier"] and _l.taps == ["list", "montblanc", "Remove", "Remove", "closed"], _l.taps
    _l = _List(["rainier", "montblanc 2"])
    assert ui.remove_map(_l, "montblanc") is False and _l.taps == ["list", "closed"], _l.taps
    _l = _List(["montblanc"], asks=False)
    try:
        ui.remove_map(_l, "montblanc")
        raise AssertionError("a Remove that asks nothing passed")
    except RuntimeError as e:
        assert "asks nothing" in str(e) and _l.taps[-1] == "closed", (e, _l.taps)
finally:
    ui.time.sleep = _sleep
    for k, v in _saved.items():
        setattr(ui, k, v)
print("test_android_ui (T300): ok")

# T303: the release parts drive the release build's id, routes/search/bothunits the debug build's (.debug), and every
# package-derived name follows use_package.
assert ui.PACKAGE == ui.debug.RELEASE_PACKAGE and set(ui.DEBUG_PARTS) == {"routes", "search", "bothunits", "flights", "horizonflights", "coldupdate"}
ui.use_package(ui.debug.DEBUG_PACKAGE)
assert ui.ACTIVITY == ui.debug.DEBUG_PACKAGE + "/io.github.jasondorjeshort.dystopo.app.MainActivity"
assert ui.EXTERNAL.endswith(".dystopo.debug/files") and ".dystopo.debug/" in ui.STORE_NEW and ui.UPDATE_API_FILE.startswith(ui.EXTERNAL)
ui.use_package(ui.debug.RELEASE_PACKAGE)
assert ui.EXTERNAL == "/sdcard/Android/data/io.github.jasondorjeshort.dystopo/files" and ui.firstrun.PACKAGE == ui.debug.RELEASE_PACKAGE
print("test_android_ui (T303): ok")

# T313: a second top-level def of one name silently replaces the first (scroll_to for the drive row was shadowed by the
# flights steps' scroll_to, so drive_row passed a string where the later one takes the swipe count: TypeError).
import ast
_seen = {}
for _n in ast.parse(open(os.path.join(here, "android-ui.py"), encoding="utf-8").read()).body:
    if isinstance(_n, ast.FunctionDef):
        assert _n.name not in _seen, f"android-ui.py defines {_n.name} twice (lines {_seen[_n.name]} and {_n.lineno})"
        _seen[_n.name] = _n.lineno
print("test_android_ui (T313): ok")

# T336: the Panorama step reads the bearing wanted from the Peaks row's second line, not from a number.
assert ui.row_bearing("14409 ft · 4.7 mi · NNW 343°") == 343 and ui.row_bearing("4.1 mi · N 349°") == 349
assert ui.row_bearing("14409 ft · 4.7 mi") is None and ui.row_bearing(None) is None
_row = {"text": "Mount Rainier", "bounds": [40, 1000, 400, 1060]}
_line = {"text": "14409 ft · 4.7 mi · NNW 343°", "bounds": [40, 1062, 700, 1110]}
assert ui.row_second_line([_row, _line, {"text": "Gibraltar Rock", "bounds": [40, 1140, 400, 1190]}], _row) == _line["text"]
print("test_android_ui (T336): ok")

# T335: a launch check reads only crashes since the part took over the app: DebugServer takes the device clock before
# its first bootstrap, and the forward set up again after a refused connection passes the same `since`.
class _Resp:
    status = 200

    def read(self):
        return b"{}"

    def __enter__(self):
        return self

    def __exit__(self, *a):
        return False


_saved = (ui.debug.device_now, ui.debug.bootstrap, ui.urllib.request.urlopen, ui.check.refused)
_boots, _answers = [], [ConnectionRefusedError("refused"), _Resp()]
ui.debug.device_now = lambda exe, serial: "11-22 09:00:00.000"
ui.debug.bootstrap = lambda exe, serial, port, timeout=30.0, since=None: (_boots.append(since), (41000, "tok"))[1]
ui.check.refused = lambda e: True


def _open(req, timeout=0):
    a = _answers.pop(0)
    if isinstance(a, Exception):
        raise a
    return a


ui.urllib.request.urlopen = _open
try:
    _srv = ui.DebugServer(8700, "emulator-5640")
    assert _srv.since == "11-22 09:00:00.000" and _boots == ["11-22 09:00:00.000"], (_srv.since, _boots)
    assert _srv.call("GET", "/health") == (200, {})
    assert _boots == ["11-22 09:00:00.000"] * 2, _boots
finally:
    ui.debug.device_now, ui.debug.bootstrap, ui.urllib.request.urlopen, ui.check.refused = _saved
    ui.FORWARD_RESTORES.clear()
print("test_android_ui (T335): ok")


# T388: the card's coordinate line is found in each Coordinate format, as the app writes it (CoordinateFormat.line: a no-break
# space inside the latitude and the longitude; the fixtures are tools/privacy-check-coordinates.txt, the formatter's own text).
def _card_line(text):
    if ", " in text:
        a, b = text.split(", ", 1)
        return a.replace(" ", "\xa0") + ", " + b.replace(" ", "\xa0")
    head, north = text.rsplit(" ", 1)
    return head.replace(" ", "\xa0") + " " + north


with open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "privacy-check-coordinates.txt"), encoding="utf-8") as _f:
    _rows = [l.rstrip(chr(10)).split("|") for l in _f if l.strip() and not l.startswith("#")]
assert {r[3] for r in _rows} == {"dd", "dm", "dms", "utm", "dd-line", "dm-line", "dms-line", "utm-line"}, _rows
for _r in _rows:
    assert re.match(ui.CARD_COORDS, _card_line(_r[4])), _r
    assert re.match(ui.CARD_COORDS, _r[4]), _r  # plain spaces too (a dump that folded them)
    _card = [card[0], card_node(_card_line(_r[4]), [47, 1822, 907, 1859], click=False)] + card[2:]
    assert ui.card_intruders(_card)[0] == {"Route to here": [47, 2026, 262, 2063], "Waypoint here": [304, 2026, 534, 2152],
                                           "Cancel": [885, 2101, 1011, 2219]}, _r
assert re.match(ui.CARD_COORDS, "46.80241, -121.72892")  # a build before T388
for _t in ("Route to here", "10T", "46.80241° N", "In view, 1.2 mi NNE", "12:47' 09.6\""):
    assert not re.match(ui.CARD_COORDS, _t), _t
print("test_android_ui (T388): ok")
# end T388


# T396: the viewshed step's sentences are the app's (ViewshedText, HorizonData.namesFrom, TerrainText), and its summary
# reads a `POST /viewshed` answer.
_app = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "androidApp", "src", "main", "kotlin", "io", "github",
                    "jasondorjeshort", "dystopo", "app")
with open(os.path.join(_app, "viewshed", "ViewshedText.kt"), encoding="utf-8") as _f:
    _vt = _f.read()
with open(os.path.join(_app, "horizon", "HorizonText.kt"), encoding="utf-8") as _f:
    _ht = _f.read()
_names_online = re.search(r'NAMES_ONLINE = "([^"]+)"', _ht).group(1)  # T403: the online half reads the names online now
assert re.fullmatch(ui.VIEWSHED_ONLINE_NAMES, _names_online), _names_online
assert re.search(ui.VIEWSHED_AREA_LINE, "Elevation from the downloaded area. Names from the downloaded area Summit tiles.")
assert re.search(ui.VIEWSHED_AREA_LINE, "Elevation from the downloaded area. Names from the downloaded area Summit tiles and the online map, kept on this phone.")  # T403
assert re.fullmatch(ui.PEAKS_TILES_LINE, "Names from the downloaded area Paradise tiles.")
assert "viewshed" in ui.feature_half("sky") and "viewshed" not in ui.feature_half("map")
_vs = ui._viewshed_of({"result": {"point": {"name": "Liberty Cap", "tagM": 4297.0, "summitRule": True},
                                  "viewshed": {"observer": {"chosenBy": "tag"}, "visibleFraction": 0.3},
                                  "terrain": {"text": "downloaded area", "maps": ["area:Summit tiles"], "online": False, "onlineBytes": 0},
                                  "peakTiles": 9, "peakSources": [{"name": "Summit tiles", "kind": "area"}],
                                  "listed": [{"name": "Columbia Crest"}], "timingsMs": {"demMs": 812.0}},
                       "strings": {"read": "Elevation from the downloaded area.", "noPeaks": None}})
assert _vs["point"]["name"] == "Liberty Cap" and _vs["names"] == ["Columbia Crest"] and _vs["terrain"]["maps"] == ["area:Summit tiles"], _vs
assert _vs["observer"] == {"chosenBy": "tag"} and _vs["error"] is None and _vs["read"].startswith("Elevation from")
assert ui._viewshed_of(None)["names"] == [] and ui._viewshed_of({"error": "x"})["error"] == "x"
print("test_android_ui (T396): ok")
# end T396


# T403: the peaks-online step's sentences are the app's (OnlinePeaks.nameFor, ViewshedText.noPeaks with Refusal.LIMIT).
assert "peaks-online" in ui.feature_half("sky") and "peaks-online" not in ui.feature_half("map")
assert re.search(ui.PEAKS_ONLINE_LIMIT, "No named peaks: the online data limit for this session (1 MB) is reached. Raise it in Settings › Sources, or download an area here.")
with open(os.path.join(_app, "horizon", "OnlinePeaks.kt"), encoding="utf-8") as _f:
    _op = _f.read()
assert '"${view.title}, $range around "' in _op and all(f'"{p[:-2]}"' in _op for p in ui.PEAKS_ONLINE_PREFIX)  # T421: the views' titles
assert re.search(ui.OFFLINE_BY_APP, "Downloaded by the app · 96\u00a0MB") and re.search(ui.OFFLINE_BY_APP, "Downloaded by the app · 5.7 MB")
assert re.search(ui.OFFLINE_WORLD, "World overview (built in)") and re.search(ui.OFFLINE_YOURS, "Your areas")
assert 'the online data limit for this session' in _op and ui._online_of({"result": {"peakOnline": {"bytes": 0}}}) == {"bytes": 0}
print("test_android_ui (T403): ok")
# end T403


# T425: the peaks-viewed step's line is the app's (HorizonText.NAMES_CACHE), in the sky half.
assert "peaks-viewed" in ui.feature_half("sky") and "peaks-viewed" not in ui.feature_half("map")
with open(os.path.join(_app, "horizon", "HorizonText.kt"), encoding="utf-8") as _f:
    _ht = _f.read()
assert '"Names from the map viewed earlier."' in _ht and re.search(ui.PEAKS_VIEWED_LINE, "Names from the map viewed earlier.")
print("test_android_ui (T425): ok")
# end T425
# T432: routes in an area kept as tiles: the features map half runs area-routes after search-tiles; the status reader.
assert "area-routes" in ui.feature_half("map") and ui.FEATURE_STEPS.index("area-routes") == ui.FEATURE_STEPS.index("search-tiles") + 1
_st = {"areaRouting": {"areas": [{"area": "a1", "status": "ready"}], "last": {"ends": [{"layer": "disc", "radiusM": 5000.0}, {"layer": "area", "radiusM": None}]}}}
assert ui.area_route_ends(_st) == ([("disc", 5000.0), ("area", None)], [{"area": "a1", "status": "ready"}])
assert ui.area_route_ends(None) == ([], []) and ui.area_route_ends({"areaRouting": {}}) == ([], [])
assert len(ui.AREA_ROUTES_PAIRS) == 3 and ui.DISC_TOO_DENSE.startswith("This end is in a part of the map too dense")
print("test_android_ui (T432): ok")
assert ui.AREA_NEEDS_MEMORY.startswith("Routes in Rainier tiles need more memory than this phone has free. ") and 70_000_000 < ui.AREA_ROUTES_APART_CAP < 80_000_000  # T432 FIX
# T614: the refused hike's way out and its button are the app's words; a line in a scrolling card is whole when its parts are.
with open(os.path.join(_app, "routing", "RoutesOnUse.kt"), encoding="utf-8") as _f:
    _ro = _f.read()
_closer = re.search(r'const val PLAN_CLOSER = "([^"]+)"', _ro).group(1)
_drive = re.search(r'const val PLAN_CLOSER_OR_DRIVE = "\$PLAN_CLOSER([^"]+)"', _ro).group(1)
assert ui.AREA_NEEDS_MEMORY == "Routes in Rainier tiles need more memory than this phone has free" + _closer + _drive
with open(os.path.join(_app, "routing", "LongRoutes.kt"), encoding="utf-8") as _f:
    assert f'const val PLAN_AS_DRIVE = "{ui.AREA_PLAN_AS_DRIVE}"' in _f.read()
def _at(scroll, top, bottom, right=900):
    return {"scroll": scroll, "bounds": [50, top, right, bottom], "size": [850, 300]}
assert ui.line_shown([_at(0, 1000, 1300)]) and not ui.line_shown([]) and not ui.line_shown([_at(0, 1000, 1200)])
assert ui.line_shown([_at(0, 1100, 1300), _at(150, 1000, 1250)])  # its first 200 px, then its last 250
assert not ui.line_shown([_at(0, 1200, 1300), _at(350, 1000, 1250)])  # 50 px between the two never seen
assert not ui.line_shown([_at(0, 1000, 1300, right=700)]) and not ui.line_shown([_at(0, 1300, 1300)])  # cut at the side; clipped away
print("test_android_ui (T614): ok")
# T578d: the guard's caps come from a build that measured the block of Paradise and Longmire, not from one a route had built it for.
def _caps_area(x, tiles, dense, whole, status="ready"):
    return {"status": status, "guard": {"size": {"tiles": tiles, "estimateBytes": whole}},
            "partitions": {"measure": {"densest": {"x": x, "y": 722, "estimateBytes": dense}}}}
assert ui.area_routes_caps(_caps_area(331, 70, 78_764_472, 80_054_172)) == (80_054_172, 78_764_472)
assert ui.area_routes_caps(_caps_area(330, 22, 76_338_972, 76_787_172)) is None  # the joined sweep of 2026-12-27
assert ui.area_routes_caps(_caps_area(331, 70, 78_764_472, 80_054_172, "building")) is None and ui.area_routes_caps(None) is None
assert ui.area_routes_caps(_caps_area(331, 48, 78_764_472, 78_764_472)) is None  # no cap lies between the two
print("test_android_ui (T578d, area-routes): ok")
# T439: the search-cache step runs in the map half, its row's words are the app's (CacheTiles.NAME).
assert "search-cache" in ui.feature_half("map") and "search-cache" not in ui.feature_half("sky")
with open(os.path.join(_app, "search", "CacheTiles.kt"), encoding="utf-8") as _f:
    assert 'const val NAME = "map viewed earlier"' in _f.read() and re.search(ui.SEARCH_CACHE_ROW, "Lake  ·  map viewed earlier")
print("test_android_ui (T439): ok")
# end T439
# T434: the roads-row step runs in the map half after search-cache; its words are the app's (OfflineMapList's roads strings).
assert "roads-row" in ui.feature_half("map") and "roads-row" not in ui.feature_half("sky")
assert ui.FEATURE_STEPS.index("roads-row") == ui.FEATURE_STEPS.index("search-cache") + 1
with open(os.path.join(_app, "areas", "OfflineMapList.kt"), encoding="utf-8") as _f:
    _oml = _f.read()
assert 'const val ROADS = "Roads for long routes"' in _oml and 'fun roadsTitle(country: String): String = "$ROADS, $country"' in _oml
assert 'const val ROADS_GET = "Get (about "' in _oml and f'const val ROADS_LINE = "{ui.ROADS_LINE}' in _oml
assert re.search(ui.ROADS_TITLE, "Roads for long routes, United States of America") and re.search(ui.ROADS_GET, "Get (about 33 MB)")
assert 'fun roadsOfferSize(bytes: Long): String = "About ${aboutSize(bytes)} to get"' in _oml and re.search(ui.ROADS_OFFER_SIZE, "About 32 MB to get")
assert not re.search(ui.ROADS_GET, "Get (about 33 MB) now") and ui.ROADS_PROBE.startswith("around=46.7864,-121.7366")
print("test_android_ui (T434): ok")
# T576: a row stopped at the 50 MB reads its share and what goes on, and never as saved.
assert re.search(ui.PART_CAP_STATE, "0% saved, Continue for more") and re.search(ui.PART_CAP_STATE, "Not finished, Continue for more")
assert not any(re.search(ui.PART_CAP_STATE, x) for x in ("0% saved", "Part saved", "Saved", "Stopped: over the storage budget"))
assert 'const val FOR_MORE = "$CONTINUE for more"' in _oml
# end T434
# T448: the long-route step runs in the map half right after roads-row; its sentences are the app's (LongRoutes).
assert "long-route" in ui.feature_half("map") and "long-route" not in ui.feature_half("sky")
assert ui.FEATURE_STEPS.index("long-route") == ui.FEATURE_STEPS.index("roads-row") + 1
with open(os.path.join(_app, "routing", "LongRoutes.kt"), encoding="utf-8") as _f:
    _lr = _f.read()
assert "In between, major roads from a coarse map: distance and time are approximate." in _lr
assert "from the nearest major road on this map; that stretch is a straight line." in _lr
assert re.search(ui.LONG_DETAILED, "Detailed for the first 2.9 mi and the last 0.5 mi. In between, major roads from a coarse map: distance and time are approximate.")
assert re.search(ui.LONG_DETAILED, "Detailed for the first 4.7 km and the last 850 m. In between, major roads from a coarse map: distance and time are approximate.")
assert re.search(ui.LONG_STRAIGHT, "The end is 6.4 mi from the nearest major road on this map; that stretch is a straight line.")
assert not re.search(ui.LONG_STRAIGHT, "The start is 6.4 mi from the nearest major road on this map; that stretch is a straight line.")
assert ui.LONG_HOW == ("joined", "joined-after-local") and all(f'"{x}"' in _lr for x in ui.LONG_HOW) and "local" not in ui.LONG_HOW  # T578b
assert [n for n, _r in ui.LONG_MAPS] == ["Nisqually tiles", "US 12 tiles"] and all(len(r.split(";")) == 4 for _n, r in ui.LONG_MAPS)
_w, _s, _e, _n = (-121.95, 46.68, -121.45, 46.98)  # the Rainier pack's bounds: every fixture point is inside it
for _lat, _lon in [ui.LONG_NISQUALLY, ui.LONG_US12, ui.LONG_PARADISE] + [tuple(map(float, q.split(","))) for _n2, r in ui.LONG_MAPS for q in r.split(";")]:
    assert _s <= _lat <= _n and _w <= _lon <= _e, (_lat, _lon)
assert f'ROADS_MISSING_SENTENCE = "{ui.LONG_MISSING}"' in _lr and re.search(ui.LONG_OFFER, "Roads for long routes: Get (about 32 MB)")  # T448 FIX: area-routes' discs apart
print("test_android_ui (T448): ok")
# end T448
# T453: features-sky after the one resolver (ADR 0077 decision 3: the map viewed earlier is a member of the names online too).
# viewshed: the area's sentence may end with the cache's part, and the kinds beside the area include `cache`.
for _t in ("Names from the downloaded area Summit tiles.", "Names from the downloaded area Summit tiles and the map viewed earlier.",
           "Names from the downloaded area Summit tiles and the online map, kept on this phone.",
           "Names from the downloaded area Summit tiles and the online map, kept on this phone and the map viewed earlier."):
    assert re.search(ui.VIEWSHED_AREA_LINE, _t), _t
assert not re.search(ui.VIEWSHED_AREA_LINE, "Names from the map viewed earlier.") and ui.VIEWSHED_AREA_KINDS == {"area", "online", "cache"}
with open(os.path.join(_app, "horizon", "HorizonData.kt"), encoding="utf-8") as _f:
    _hd = _f.read()
assert 'others.removeSuffix(".") + " and " + HorizonText.NAMES_CACHE.removePrefix("Names from ")' in _hd  # the sentence's cache part
assert 'Kind.CACHE.word' in _hd and 'CACHE("cache"' in open(os.path.join(here, "..", "shared", "src", "commonMain", "kotlin", "io", "github",
                                                                    "jasondorjeshort", "dystopo", "packs", "Holdings.kt"), encoding="utf-8").read()
# peaks-online: the limit case clears the online cache first (Storage's clear route), after the limit is set.
import inspect as _inspect
_po = _inspect.getsource(ui.peaks_online_step)
assert _po.index('"/firstrun/direct?sessionMb=1"') < _po.index('"/storage/clear?store=online"') < _po.index("lim = _viewshed_of(v)")
assert _po.index('f"/settings?viewRange={VIEWSHED_KM}"') < _po.index("# (1) The first press.") and 'viewRange={range_was}' in _po
with open(os.path.join(_app, "storage", "Storage.kt"), encoding="utf-8") as _f:
    assert '"POST" to "/storage/clear" ->' in _f.read()
# sky-agree: the Mont Blanc fixture found (pushed to the debug build) or warned, as T441's drive.
class _A:
    drive_osm = os.path.join(tempfile.gettempdir(), "t453-absent", "montblanc-outdoors.pmtiles")
    drive_dem = os.path.join(tempfile.gettempdir(), "t453-absent", "montblanc-dem.pmtiles")
class _S:
    def __init__(self, packs): self.packs = packs; self.calls = []
    def call(self, m, path, **k):
        self.calls.append((m, path))
        return 200, {"packs": self.packs}
_fx = ui.sky_agree_fixture(None, _S([]), _A())
assert _fx["ready"] is False and _fx["pushed"] is False and _fx["missing"] == list(ui.SKY_AGREE_FIXTURE), _fx
_fx = ui.sky_agree_fixture(None, _S([{"name": "montblanc", "usable": True}]), _A())
assert _fx["ready"] is True and _fx["pushed"] is False, _fx
ui.sky_agree_fixture_off(None, _S([]), _fx)  # a pack found on the phone stays: nothing called on the device
_sa = _inspect.getsource(ui.sky_agree_step)
assert "fixtureMissing" in _sa and "far_errors" in _sa and "sky_agree_fixture_off(dev, srv, fixture)" in _sa
assert "_restore_server(srv, server_was)" in _sa and _sa.index("_use_direct(srv)") < _sa.index("sky_agree_fixture(dev, srv, args)")  # direct sources, put back after
assert "srv.call(\"GET\"" not in _sa and '"noAnswerRetried"' in _sa  # GETs asked again on a broken answer; one retry on noAnswer
assert '"horizonFarListed"' in _sa and "aims = far[-1:] if far else" in _sa  # the lens aimed at the far peaks listed in sight
# /agree: the readout's elevation at another zoom carries its record (documented, AgreeRoutes.POINT_RECORD).
with open(os.path.join(_app, "AgreeRoutes.kt"), encoding="utf-8") as _f:
    _ar = _f.read()
assert "const val POINT_RECORD" in _ar and 'readout.zoom != hZoom) POINT_RECORD else null' in _ar
print("test_android_ui (T453): ok")
# end T453
# T454b: peaks-tiles pins the View range (a choice of Viewshed.RANGES_KM under the 20 km that keeps the coarse window inside
# the seeded tiles) and puts it back in its finally; sky-agree's brief and its Flying failure name the four fields.
with open(os.path.join(here, "..", "shared", "src", "commonMain", "kotlin", "io", "github", "jasondorjeshort", "dystopo", "dem",
                       "Viewshed.kt"), encoding="utf-8") as _f:
    _ranges = [int(x) for x in re.search(r"val RANGES_KM = listOf\(([^)]*)\)", _f.read()).group(1).split(",")]
assert ui.PEAKS_TILES_RANGE_KM in _ranges and ui.PEAKS_TILES_RANGE_KM <= 20, (ui.PEAKS_TILES_RANGE_KM, _ranges)
_pt = _inspect.getsource(ui.peaks_tiles_step)
_fin = _pt.index("finally:")
assert _pt.index('f"/settings?viewRange={PEAKS_TILES_RANGE_KM}"') < _pt.index("airplane(dev, True)") < _fin
assert _fin < _pt.index("""f"/settings?viewRange={vr['was']}\"""") < _pt.index('vr["restored"]') and 'out["viewRange"]' in _pt
_ag = {"ok": False, "aloft": True, "undocumented": 1, "ms": 900,
       "disagreements": [{"field": "elevationM", "values": {"horizon": 246.0, "panorama": 246.0, "readout": 249.1}, "reason": None, "documented": False}],
       "readings": {"horizon": {"elevationZoom": 14}}, "readout": {"elevationM": 249.1, "source": "online", "zoom": 14, "heldZoom": 14, "behind": None, "ms": 1.2},
       "terrain": {"answered": {"text": "online", "maps": [], "online": True, "complete": True}},
       "unchecked": {"readoutZoom": 14, "readoutHeldZoom": 14, "searchIndexes": []}}
_b = ui._agree_brief(_ag)
assert (_b["readoutZoom"], _b["readoutHeldZoom"], _b["readout"]["source"], _b["horizonZoom"]) == (14, 14, "online", 14), _b
assert _b["terrain"] == _ag["terrain"] and _b["disagreements"][0]["values"]["readout"] == 249.1, _b
_t = ui._agree_fields(_b)
assert all(k in _t for k in ("readoutZoom 14", "readoutHeldZoom 14", "readout.source 'online'", "terrain {")), _t
_b0 = ui._agree_brief({})
assert _b0["readout"] is None and _b0["readoutZoom"] is None and _b0["terrain"] is None and "readout.source None" in ui._agree_fields(_b0)
_sa = _inspect.getsource(ui.sky_agree_step)
assert "Flying: /agree undocumented {bad} ({_agree_fields(out['agreeFlying'])})" in _sa
print("test_android_ui (T454b): ok")
# end T454b

# T476: the drive-names step: in the routes half, and the class-word check of its texts.
assert "drive-names" in ui.feature_half("routes") and "drive-names" not in ui.feature_half("map")
_dt, _dc = ui.drive_names_texts({"instructions": [{"text": "Head west on Forest Road 012, then turn right"}, {"text": "Turn right onto the road"},
                                                  {"text": "Bear right to stay on the highway"}, {"text": "Turn left onto the service road"}, {"text": "Arrive at the end of the route"}]})
assert len(_dt) == 5 and _dc == ["Turn right onto the road", "Bear right to stay on the highway"], _dc
assert ui.drive_names_texts(None) == ([], [])
print("test_android_ui (T476): ok")
# end T476

# T470: the settings-from-views step in the map half after volume-zoom, and the gear found by its description at the top right.
assert "settings-from-views" in ui.feature_half("map") and ui.FEATURE_STEPS.index("settings-from-views") == ui.FEATURE_STEPS.index("volume-zoom") + 1
_gn = [{"text": "", "desc": "Settings", "bounds": [100, 2000, 200, 2100]}, {"text": "Settings", "desc": "", "bounds": [10, 10, 200, 60]},
       {"text": "", "desc": "Settings", "bounds": [900, 100, 1000, 200]}]
assert ui.settings_gear(_gn, 1080, 2400) == (_gn[2], True)  # the last in the tree: the gear drawn on top
assert ui.settings_gear([{"text": "", "desc": "Settings", "bounds": [900, 2000, 1000, 2100]}], 1080, 2400)[1] is False
assert ui.settings_gear([], 1080, 2400) == (None, False)
assert ui.SETTINGS_PAGE_FROM == {"map": None, "horizon": "navigation", "panorama": "navigation", "list": "navigation"}
print("test_android_ui (T470): ok")
# end T470

# T479: the route-screen step in the routes half, and the map's share of the window's height above the route card.
assert "route-screen" in ui.feature_half("routes") and "route-screen" not in ui.feature_half("map")
assert ui.map_share({"routeCardTopFromWindowTopDp": 600, "topChipsBottomDp": 120}, 800) == 0.6
assert ui.map_share({"routeCardTopFromWindowTopDp": 100, "topChipsBottomDp": 120}, 800) == 0.0
assert ui.map_share({}, 800) is None and ui.map_share(None, 800) is None
print("test_android_ui (T479): ok")
# end T479

# T478: the background-work step in the routes half, the row's routes line read from `GET /areas/rows`, the dump's work section.
assert "background-work" in ui.feature_half("routes") and "background-work" not in ui.feature_half("map")
_rows = {"rows": [{"id": "area:a1", "detail": ["With routing and place search", "Routes: building 40 %", "Kept"]}, {"id": "area:a2", "detail": ["x"]}]}
assert ui.bw_row_line(_rows, "a1") == "Routes: building 40 %" and ui.bw_row_line(_rows, "a2") is None and ui.bw_row_line(None, "a1") is None
_dump = "dystopo-dump 1\nkind: diagnostics\n\n== clocks\nnone\n\n== work\nline Routes: ready for <area>\nroutes area=1 state=ready percent=0 done=0 of=0\n\n== logcat\nx\n"
assert ui.bw_work_section(_dump) == ["line Routes: ready for <area>", "routes area=1 state=ready percent=0 done=0 of=0"]
assert ui.bw_work_section("") == []
print("test_android_ui (T478): ok")
# end T478


# T485: the route-fit step in the routes half; the route ends read against the drawn elements.
assert "route-fit" in ui.feature_half("routes") and "route-fit" not in ui.feature_half("map")
_els = [{"name": "routesChip", "rectPx": [900, 100, 1060, 180], "state": "shown"}, {"name": "planningCard", "rectPx": [0, 1500, 1080, 2400], "state": "shown"},
        {"name": "readoutStrip", "rectPx": [0, 1300, 600, 1400], "state": "hidden"}, {"name": "scaleBar", "rectPx": None, "state": "shown"}]
assert ui.fit_ends_clear([[500, 600], [700, 1200]], _els, 1080, 2400, 20) == []
assert ui.fit_ends_clear([[1000, 190], [500, 1350]], _els, 1080, 2400, 20) == ["start under routesChip at 1000,190 [900, 100, 1060, 180]"]  # the strip is hidden
assert ui.fit_ends_clear([[500, 600], [500, 1490]], _els, 1080, 2400, 20)[0].startswith("end under planningCard")
assert ui.fit_ends_clear([[-5, 600], [500, 900]], _els, 1080, 2400, 20) == ["start off the window at -5,600"]
assert ui.fit_ends_clear(None, _els, 1080, 2400, 20) and ui.fit_ends_clear([[1, 1]], _els, 1080, 2400, 20)
assert ui.rf_clearance([[500, 600], [1000, 190]], _els) == [580, 10] and ui.rf_clearance(None, _els) is None
print("test_android_ui (T485): ok")
# end T485

# T480: the route-avoided step in the routes half (T502: route-grade, then T516: nav-drive-time, follow it).
assert "route-avoided" in ui.feature_half("routes") and "route-avoided" not in ui.feature_half("map")
assert ui.AV_LINE == "Avoids US 12 (closed to bikes here)"
print("test_android_ui (T480): ok")
# end T480

# T489: the download poll waits through a resumable partial; the clock is injected.
class _Clk:
    def __init__(self): self.t = 0.0
    def now(self): return self.t
    def sleep(self, s): self.t += s


def _poll(seq, **kw):
    clk, it = _Clk(), iter(seq)
    last = [None]

    def call(_m, _p):
        try: last[0] = next(it)
        except StopIteration: pass
        return 200, last[0]
    return ui.wait_download(call, "a1", clock=clk.now, sleep=clk.sleep, **kw), clk.t


_d = lambda state, done=0: {"id": "a1", "state": state, "done": done, "planned": 10}
(_dl, _end), _ = _poll([_d("tiles", 1), _d("partial", 1), _d("tiles", 2), _d("done", 10)])
assert _end == "done" and _dl["done"] == 10  # partial, then downloading, then done passes
(_dl, _end), _t = _poll([_d("tiles", 3), _d("partial", 3)])
assert _end == "partial" and 90 <= _t < 100 and _dl["state"] == "partial"  # no growth for 90 s fails
(_dl, _end), _t = _poll([_d("partial", 3)] * 20 + [_d("partial", 4)] * 20 + [_d("done", 9)])
assert _end == "done"  # a partial that keeps growing is not final
for _s in ("failed", "refused", "cancelled"):
    (_dl, _end), _t = _poll([_d(_s, 1)])
    assert _end == _s and _t == 0  # at once
(_dl, _end), _t = _poll([_d("tiles", 1)], timeout_s=20)
assert _end == "timeout" and _t >= 20
(_dl, _end), _ = _poll([{"id": "other", "state": "done"}, _d("done", 10)])
assert _end == "done" and _dl["id"] == "a1"  # another area's job is ignored
_tap = lambda d, busy: dict(d, loop={"busy": busy, "taps": [{"area": "a1"}]})
(_dl, _end), _t = _poll([_tap(_d("done", 10), False)] * 2 + [_tap(_d("tiles", 11), True)] * 3 + [_d("done", 20)])
assert _end == "done" and _dl["done"] == 20  # T573a: the job of an earlier tap is not this one's end
(_dl, _end), _t = _poll([_tap(_d("cancelled", 3), True)] * 5 + [_tap(_d("cancelled", 3), False)])
assert _end == "cancelled" and 20 <= _t < 26  # a tap that stays with the loop at rest: ended
print("test_android_ui (T489): ok")
# end T489

# T490: tap_row_choice on the full-window Settings screen (T470): the bound is the header's bottom from the tree, not the
# bottom sheet's 0.3 of the height. Display's first row, Units, at 1080 by 2400 px (density 2.625): the header row (HeaderLink
# "‹ Settings" and Close) ends at 221 px, the page scrolls from 247 px, the Units choices start at 410 px (under 720).
_SCR = [1080, 2400]
_MAP = [{"text": "Settings", "boundsPx": [100, 1900, 300, 2000], "sizePx": [200, 100]},  # a card's Settings under the screen
        {"contentDescription": "Settings", "testTag": "settingsGear", "boundsPx": [960, 140, 1065, 245], "sizePx": [105, 105]}]


def _page(dy=0, cut_top=None):
    """The Display page scrolled by [dy] px; [cut_top] clips the Units choices' tops at the scroll's top as Compose does."""
    def ch(text, l, r):
        t, b = 410 + dy, 536 + dy
        return {"text": text, "clickable": True, "selected": text == "Feet", "sizePx": [r - l, 126],
                "boundsPx": [l, max(t, cut_top) if cut_top else t, r, b]}
    return (_MAP + [{"testTag": "settingsScreen", "boundsPx": [0, 0, 1080, 2400], "sizePx": [1080, 2400]},
                    {"text": "‹ Settings", "clickable": True, "boundsPx": [42, 120, 330, 196], "sizePx": [288, 76]},
                    {"text": "Close", "clickable": True, "boundsPx": [900, 95, 1040, 221], "sizePx": [140, 126]},
                    {"text": "Display", "boundsPx": [42, 247 + dy, 300, 315 + dy], "sizePx": [258, 68]},
                    {"text": "Units", "boundsPx": [42, 347 + dy, 200, 400 + dy], "sizePx": [158, 53]},
                    ch("Feet", 42, 250), ch("Metres", 270, 520),
                    {"text": "Pressure units", "boundsPx": [42, 580 + dy, 400, 633 + dy], "sizePx": [358, 53]}])


_top, _start = ui.settings_page_top(_page(), _SCR)
assert _top == 221 and _start == 2, (_top, _start)  # Close's bottom, below the title's; the card's "Settings" not counted
assert ui.settings_page_top([n for n in _page() if n.get("testTag") != "settingsScreen"], _SCR)[0] == 221  # the topmost title
_list = [x for x in _page() if x.get("text") != "‹ Settings"] + [{"text": "Settings", "boundsPx": [42, 120, 300, 190]}]
assert ui.settings_page_top(_list, _SCR)[0] == 221  # the list of groups: the bold title
assert ui.settings_page_top(_MAP, _SCR) == (_SCR[1] * ui.SHEET_TOP, -1)  # no Settings screen: the sheet's bound as before
_units = ui.row_choices(_page(), "Units", ("Feet", "Metres"))
assert set(_units) == {"Feet", "Metres"}
assert ui.wholly_shown(_units["Metres"], _top, _SCR)
assert not ui._on_screen(_units["Metres"], _SCR, ui.SHEET_TOP)  # the old bound: the first row never counted as reached
_cut = ui.row_choices(_page(dy=-200, cut_top=247), "Units", ("Feet", "Metres"))["Metres"]  # scrolled up under the header
assert _cut["boundsPx"][1] >= _top and not ui.wholly_shown(_cut, _top, _SCR)  # below the header, but cut: 89 of 126 px
assert not ui.wholly_shown(dict(_units["Metres"], boundsPx=[270, 150, 520, 276]), _top, _SCR)  # drawn under the header
assert not ui.wholly_shown(dict(_units["Metres"], boundsPx=[270, 2300, 520, 2390]), _top, _SCR)  # in the bottom 3 percent
assert ui.wholly_shown({"boundsPx": [0, 400, 100, 470]}, _top, _SCR) and not ui.wholly_shown({"boundsPx": [0, 400, 100, 450]}, _top, _SCR)


class _SettingsSrv:
    """GET /semantics?tree=merged over pages in turn: a swipe that brings the page down moves to the next one."""
    def __init__(self, pages):
        self.pages, self.i = pages, 0

    def call(self, method, path):
        return 200, {"windows": [{"merged": self.pages[min(self.i, len(self.pages) - 1)]}], "screenPx": _SCR}


class _SettingsDev:
    def __init__(self, srv):
        self.srv, self.calls = srv, []

    def shell(self, *a, **kw):
        self.calls.append(a)
        if a[:2] == ("input", "swipe") and int(a[5]) > int(a[3]):  # a finger moving down brings the page down
            self.srv.i += 1


_sleep, ui.time.sleep = ui.time.sleep, lambda s: None
try:
    _srv = _SettingsSrv([_page()])
    _dev = _SettingsDev(_srv)
    assert ui.tap_row_choice(_dev, _srv, "Units", ("Feet", "Metres"), "Metres")
    assert _dev.calls == [("input", "tap", "395", "473")], _dev.calls  # at once, no swipe (wave 57's sweep: 24 swipes, not reached)
    _srv = _SettingsSrv([_page(dy=-200, cut_top=247), _page()])
    _dev = _SettingsDev(_srv)
    assert ui.tap_row_choice(_dev, _srv, "Units", ("Feet", "Metres"), "Feet")
    assert len(_dev.calls) == 2 and _dev.calls[0][1] == "swipe" and _dev.calls[1] == ("input", "tap", "146", "473"), _dev.calls
    _srv = _SettingsSrv([[n for n in _page() if n.get("text") not in ("Feet", "Metres")]])
    assert not ui.tap_row_choice(_SettingsDev(_srv), _srv, "Units", ("Feet", "Metres"), "Metres", swipes=3)  # never drawn
finally:
    ui.time.sleep = _sleep
print("test_android_ui (T490): ok")
# end T490

# T513: two notifications at once (the download's build and the build-only work) are two series, not one dip.
def _rb_rec(key, title, text):
    return (f"  NotificationRecord(0x1: pkg={ui.debug.DEBUG_PACKAGE} user=UserHandle{{0}} id=7 tag=null importance=2 key={key}: Notification(x))\n"
            f"      android.title=String ({title})\n      android.text=String ({text})\n")


_rb_line = lambda n: f"Building routes: {n} of 9 pieces"
_rb_d1 = _rb_rec("0|p|7|null|10", "Dystopo", _rb_line(1)) + _rb_rec("0|p|8|null|10", "Dystopo", _rb_line(0))
_rb_d2 = _rb_rec("0|p|7|null|10", "Dystopo", _rb_line(3)) + _rb_rec("0|p|8|null|10", "Dystopo", _rb_line(0))
_rb_d3 = _rb_rec("0|p|7|null|10", "Dystopo", _rb_line(4))
assert ui._rb_parse_notes(_rb_d1) == [("Dystopo", _rb_line(1)), ("Dystopo", _rb_line(0))]  # the old shape
_by = {}
for _d in (_rb_d1, _rb_d2, _rb_d3):
    ui._rb_add_counts(_by, ui._rb_parse_notes(_d, keyed=True))
assert _by == {"0|p|7|null|10": [1, 3, 4], "0|p|8|null|10": [0]}, _by
assert ui._rb_dips(_by) == {} and ui._rb_top_series(_by) == [1, 3, 4]  # no dip read, `counts` is the highest key's series
_dip = {"a": [1, 0, 3]}
assert ui._rb_dips(_dip) == _dip  # a real dip within one key still fails
_one = {"a": [0, 1, 2]}
assert ui._rb_top_series(_one) == [0, 1, 2] and ui._rb_top_series({}) == []  # one key: counts unchanged
# T578a: a map removed and added under a running build (route-map-switch): green, then each fault the step must see
_ms = {"log": "I DystopoRouting: routes for m: block 11/331/722 read again, the maps were opened anew (ClosedChannelException)", "routes": [{"code": 200, "distanceM": 7465.4}] * 3, "wantM": 7465.4,
       "status": "ready", "before": [["a"], ["a", "b"]], "after": ["a", "b", "c"], "made": 4, "changes": 2, "later": ""}
assert ui.map_switch_errors("x", _ms) == []
for _k, _v in (("log", "W DystopoRouting: java.nio.channels.ClosedChannelException"), ("log", "W DystopoRouting: routes for m failed"), ("routes", [{"code": 422, "error": "not_connected"}] * 3),
               ("routes", [{"code": 200, "distanceM": 9000.0}] * 3), ("routes", []), ("status", "error"), ("after", ["b", "c", "d"]), ("before", [[], ["a"]]), ("made", 9), ("later", "I DystopoRouting: routes for m: built again (2 of 3)")):
    assert len(ui.map_switch_errors("x", {**_ms, _k: _v})) == 1, (_k, _v)
# T578a: the network dropped mid-build: run #1 hands over; the system starts the job again and #2 is the last run within the second
_rb_stop = "I/DystopoResume( 6419): job worker run job 2147483491 #1: stopped: connectivity, download left running, build handed to the build-only work (8109 ms, watched [a77], builds [], foreground true)\n"
_rb_two = "I/DystopoResume( 6419): job worker run job 2147483491 #2: done (9 ms, watched [], builds [], foreground null)\n"
assert ui._rb_handed("done", _rb_stop + _rb_two) and ui._rb_handed("stopped: connectivity, build handed to the build-only work", None)
assert not ui._rb_handed("done", _rb_two) and not ui._rb_handed(None, "") and not ui._rb_handed("done", _rb_stop.replace(", build handed to the build-only work", ""))
print("test_android_ui (T513): ok")
# end T513

# T559: the notification's own creation time and the opening's timeline, on the device's clock.
_t559_rec = lambda pkg, text, ms: (f"    NotificationRecord(0x1: pkg={pkg} user=UserHandle{{0}} id=157 tag=null key=0|{pkg}|157: Notification(x))\n"
                                   f"                android.text=String ({text})\n" + (f"      mCreationTimeMs={ms}\n" if ms else ""))
_pkg = ui.debug.DEBUG_PACKAGE
_d = _t559_rec("android", "Building routes: other", 1000) + _t559_rec(_pkg, "12 of 40 tiles", 2000) + _t559_rec(_pkg, "Building routes: 0 of 9 pieces", 105500)
assert ui.t559_posted(_d) == (105.5, "Building routes: 0 of 9 pieces"), ui.t559_posted(_d)
assert ui.t559_posted(_t559_rec(_pkg, "Building routes", None)) == (None, "Building routes")
assert ui.t559_posted(_t559_rec(_pkg, "12 of 40 tiles", 2000)) == ui.t559_posted("") == ui.t559_posted(None) == (None, None)
_log = f"""--------- beginning of main
          99.000   10   10 I DystopoResume: build stage: routes for Rainier routes (stale), queued
         100.200  614  700 I ActivityTaskManager: START u0 {{act=x cmp={_pkg}/a.MainActivity}} from uid 0
         104.000  614  637 I ActivityTaskManager: Displayed {_pkg}/a.MainActivity for user 0: +3s800ms
         105.250   11   12 I DystopoResume: build-only work start: asked for Rainier routes
         105.500   11   13 I DystopoResume: build worker in the foreground (the routes of Rainier routes)
         105.520   11   13 I DystopoResume: build stage: routes for Rainier routes (format), queued
         105.900   11   14 I DystopoResume: build-only work graph of Rainier routes not current at its load: asked for Rainier routes
"""
assert ui.t559_timeline(_log, 100.0) == ({"start": 0.2, "displayed": 4.0, "asked": 5.25, "foreground": 5.5, "stage": 5.52}, "format"), ui.t559_timeline(_log, 100.0)
assert ui.t559_timeline(_log, 99.0)[1] == "stale" and ui.t559_timeline("", 0) == ui.t559_timeline(None, 0) == ({}, None)
# The build must be the opening's own (asked, then the foreground), under the limit and for `format`; the PC's CPU excuses nothing.
import types
_ok = {"notificationAfterS": 7.5, "postedAfterS": 7.45, "stageWhy": "format", "timelineS": {"displayed": 5.6, "asked": 6.7, "foreground": 7.4}, "pcCpu": {"before": 30, "during": 60}}
assert ui.t559_opening_errors("a", _ok) == []
_left = ui.t559_opening_errors("a", {**_ok, "notificationAfterS": 4.6, "postedAfterS": 4.6, "timelineS": {"displayed": 4.0, "foreground": 4.55, "asked": 9.31}})
assert len(_left) == 1 and "not the opening's own" in _left[0], _left
assert len(ui.t559_opening_errors("a", {**_ok, "timelineS": {"displayed": 5.6, "foreground": 4.55}})) == 1
# Judged from the activity displayed to the notification's posting, at most 5 s; the total from `am start` only past 30 s.
_at = lambda shown, asked, posted, **k: ui.t559_opening_errors("a", {**_ok, "notificationAfterS": posted, "postedAfterS": posted, "timelineS": {"displayed": shown, "asked": asked, "foreground": asked and asked + 0.1}, **k})
assert _at(15.9, 18.66, 19.8) == [] and _at(9.8, 11.7, 14.8) == []  # a slow launch is `startup`'s to judge
_slow = _at(5.6, 10.5, 10.7, pcCpu={"before": 100, "during": 100})
assert len(_slow) == 1 and "5.1 s after the activity was displayed" in _slow[0] and "'before': 100" in _slow[0], _slow
_hung = _at(28.0, 29.5, 30.2)
assert len(_hung) == 1 and "the start hung" in _hung[0], _hung
assert _at(28.0, 29.5, 30.0) == []
_none = _at(None, 6.7, 7.5)
assert len(_none) == 1 and "displayed (None)" in _none[0], _none
_none = ui.t559_opening_errors("a", {**_ok, "postedAfterS": None})  # seen by the step, the record without its time
assert len(_none) == 1 and "posting (None)" in _none[0], _none
assert _at(5.6, 4.0, 4.5) == []  # asked and posted before the activity was displayed
_early = _at(5.6, 5.0, 4.5)
assert len(_early) == 1 and "no ask before it" in _early[0], _early
_early = _at(5.6, None, 4.5)
assert any("no ask before it" in e for e in _early) and any("not the opening's own" in e for e in _early), _early
assert len(ui.t559_opening_errors("a", {})) == 3
_nb = {"routeId": "r1", "line": [2100.0, {"solid": 1}], "session": "ab", "navigating": True, "building": True, "camera": {"lat": 46.7864, "lon": -121.7366, "zoom": 16.0}}
_nr = {"waiting": [], "last": {"area": "a1", "end": "ready"}, "card": {"did": "held", "routeBefore": "r1"}}
assert ui.t559_nav_faults(_nb, dict(_nb), _nr, "a1") == []
assert ui.t559_nav_faults(_nb, dict(_nb), {**_nr, "last": {"area": "route", "end": "ready"}}, "a1") == []  # T578b: the route's own pieces ended
assert len(ui.t559_nav_faults(_nb, dict(_nb), {**_nr, "last": {"area": "a2", "end": "ready"}}, "a1")) == 1
for _line in ("Building routes for Rainier routes", "Building routes for Rainier routes: 1 of 4", "Preparing routes: 0 of 1 pieces"):  # T578b
    assert re.search(ui.RB_CARD, _line) and not re.search(ui.RB_STILL, _line), _line
assert re.search(ui.RB_STILL, "Preparing routes: 0 of 1 pieces; this route is planned once they are ready")
assert re.search(ui.RB_STILL, "Routes in Rainier routes are still being built; this route uses the roads near each end")
assert re.search(ui.RS_BUILDING, "Preparing routes: 0 of 2 pieces") and re.search(ui.RS_BUILDING, "Building routes for Route screen tiles: 1 of 4")
for _k, _v in (("routeId", "r2"), ("line", [2050.0, {"solid": 1}]), ("session", "cd"), ("navigating", False), ("camera", {**_nb["camera"], "zoom": 13.2}), ("camera", {})):
    assert len(ui.t559_nav_faults(_nb, {**_nb, _k: _v}, _nr, "a1")) == 1, _k
assert len(ui.t559_nav_faults(_nb, _nb, {**_nr, "card": {"did": "planned", "routeBefore": "r1"}}, "a1")) == 1
assert "did not happen" in ui.t559_nav_faults({**_nb, "building": False}, _nb, _nr, "a1")[0] and "did not happen" in ui.t559_nav_faults({}, {}, None, "a1")[0]
_taken = {"replan": {"card": {"did": "planned"}}, "routeId": "r2"}
assert ui.t559_taken_faults("r1", _taken) == []
for _bad in ({**_taken, "routeId": "r1"}, {**_taken, "routeId": None}, {**_taken, "replan": {"card": {"did": "held"}}}, {}):
    assert len(ui.t559_taken_faults("r1", _bad)) == 1, _bad
_noPack = []  # (c) a map that does not open is a red, not a pass
_quiet = types.SimpleNamespace(call=lambda *a, **k: (200, {}))
_keep = {k: getattr(ui, k) for k in ("_t559_opening", "_t559_check", "_rb_watch", "_t559_nav_state", "_map_files")}
ui._t559_opening, ui._t559_check = (lambda *a, **k: ({}, _quiet)), (lambda *a, **k: None)
ui._rb_watch, ui._t559_nav_state = (lambda *a, **k: {"last": {}}), (lambda *a, **k: {})
ui._map_files = lambda *a, **k: {"dem": "d", "osm": "o"}
_time, ui.time = ui.time, types.SimpleNamespace(sleep=lambda s: None, time=iter(range(0, 10**6, 100)).__next__)
ui.t559_scenarios(types.SimpleNamespace(screencap=lambda n: (n,)), _quiet, "a1", None, lambda: _quiet, None, {"frames": {}}, _noPack)
ui.time = _time
for _k, _v in _keep.items():
    setattr(ui, _k, _v)
assert any("POST /packs/import: 200" in e for e in _noPack), _noPack
assert ui.t559_cpu((100, 200), (150, 400)) == 75 and ui.t559_cpu(None, (1, 2)) is None and ui.t559_cpu((1, 2), (1, 2)) is None
# A watch for an area ends on that area's build, not on the pack's `done` that was the last build before it.
_seq = [{"area": "pack:default", "state": "done", "done": 480, "of": 480}, {"area": "a1", "state": "running", "done": 1, "of": 9}, {"area": "a1", "state": "done", "done": 9, "of": 9}]
_srv = types.SimpleNamespace(call=lambda *a, **k: (200, {"build": _seq.pop(0)}))
_ran = []
_w = ui._rb_watch(types.SimpleNamespace(shell=lambda *a, **k: ""), _srv, on_running=lambda b: _ran.append(b["area"]), timeout=30, ident="a1")
assert _w["states"] == [None, "running", "done"] and _ran == ["a1"] and _w["last"]["area"] == "a1", _w
print("test_android_ui (T559): ok")
# end T559


# T492: the reboot at a step boundary. tools/android_emu_reboot.py decides from the emulator's private bytes (no reboot at
# or under the sweep's line, nor without its settings or for another serial) and asks the sweep; android-ui.py's Run
# reboots only before the steps that start the app's process (REBOOT_BEFORE_STEPS), outside the step's seconds, then
# starts again what ran (the one in front last) and sends the part's last fix again.
import inspect  # noqa: E402

er = ui.emu_reboot
_t492 = tempfile.mkdtemp(prefix="t492-ui-")
try:
    _lock = os.path.join(_t492, "emulator-5660.json")
    with open(_lock, "w", encoding="utf-8") as _fh:
        json.dump({"serial": "emulator-5660", "avd": "dystopo35-T492", "pid": 4242}, _fh)
    _cfg = {"serial": "emulator-5660", "lineGB": 6, "lockFile": _lock, "request": os.path.join(_t492, "req.json"),
            "done": os.path.join(_t492, "done.json"), "timeoutS": 30}
    _env = {er.ENV: json.dumps(_cfg)}
    # config: unset, not JSON, incomplete: none.
    assert er.config({}) is None and er.config({er.ENV: "{"}) is None and er.config({er.ENV: json.dumps({"serial": "x"})}) is None
    assert er.config(_env)["lineGB"] == 6
    # The reading: the lock's PID, an emulator image only.
    _gb = lambda b, image="qemu-system-x86_64-headless.exe": (lambda pid: (int(b * er.GB), image) if pid == 4242 else (None, None))
    assert abs(er.emulator_private_gb(_cfg, "emulator-5660", _gb(6.5)) - 6.5) < 1e-9
    assert er.emulator_private_gb(_cfg, "emulator-5662", _gb(6.5)) is None  # the lock is another serial's
    assert er.emulator_private_gb(_cfg, "emulator-5660", _gb(6.5, "node.exe")) is None  # the PID no longer runs an emulator
    # decide: at or under the line no reboot; past it the reason.
    assert er.decide(None, "emulator-5660", 9.0) is None and er.decide(_cfg, "emulator-5662", 9.0) is None
    assert er.decide(_cfg, "emulator-5660", None) is None and er.decide(_cfg, "emulator-5660", 6.0) is None
    assert er.decide(_cfg, "emulator-5660", 6.01) == "private 6.01 GB over the reboot line 6 GB"

    # ask: the request written, the sweep's answer with the same id read back; an earlier answer never taken for it.
    with open(_cfg["done"], "w", encoding="utf-8") as _fh:
        json.dump({"id": "old", "ok": True, "rebooted": True, "note": "stale"}, _fh)
    _clock = [1000.0]

    def _sweep_answers(_s):  # what Answer-RebootRequest does on its next 2 s slice
        _clock[0] += 2
        if os.path.exists(_cfg["request"]):
            with open(_cfg["request"], encoding="utf-8") as fh:
                req = json.load(fh)
            assert req["step"] == "search-tiles" and req["privateGb"] == 6.4, req
            os.remove(_cfg["request"])
            with open(_cfg["done"], "w", encoding="utf-8") as fh:
                json.dump({"id": req["id"], "ok": True, "rebooted": True, "note": "rebooted emulator-5660 before features's step search-tiles"}, fh)

    _a = er.ask(_cfg, "search-tiles", "why", 6.4, clock=lambda: _clock[0], sleep=_sweep_answers)
    assert _a["ok"] and _a["rebooted"] and _a["note"].startswith("rebooted") and _a["seconds"] == 2.0, _a
    # No answer within timeoutS: no reboot, ok, and the request taken back.
    _clock[0] = 0.0

    def _tick(_s):
        _clock[0] += 5

    _a = er.ask(_cfg, "search-tiles", "why", 6.4, clock=lambda: _clock[0], sleep=_tick)
    assert _a["ok"] and not _a["rebooted"] and "no answer" in _a["note"] and not os.path.exists(_cfg["request"]), _a

    # reboot_before_step: a no-op without the sweep's settings or under the line (no adb at all), else the answer and the
    # builds started again, the one in front last, and the last fix.
    class _RebootDev:
        serial = "emulator-5660"

        def __init__(self):
            self.calls, self.fix = [], (46.85, -121.76)

        def shell(self, *a, **kw):
            self.calls.append(("shell",) + a)
            if a[:2] == ("dumpsys", "activity"):
                return "  topResumedActivity=ActivityRecord{2b7c1d0 u0 io.github.jasondorjeshort.dystopo.debug/io.github.x.MainActivity t23}\n"
            return ""

        def adb(self, *a, **kw):
            self.calls.append(("adb",) + a)
            return ""

    _asked = []

    def _asker(cfg, step, reason, gb):
        _asked.append((step, reason))
        return {"ok": True, "rebooted": True, "note": "rebooted", "seconds": 150.0}

    _app_pid, _adb_path = ui.debug.app_pid, ui.debug.adb_path
    ui.debug.app_pid = lambda exe, serial, pkg=None: 77 if pkg in (ui.debug.RELEASE_PACKAGE, ui.debug.DEBUG_PACKAGE) else None
    ui.debug.adb_path = lambda: "adb"
    try:
        _d = _RebootDev()
        assert ui.reboot_before_step(_d, "search-tiles", environ={}, read=_gb(9.0), asker=_asker) is None
        assert ui.reboot_before_step(_d, "search-tiles", environ=_env, read=_gb(5.9), asker=_asker) is None
        assert ui.reboot_before_step(_d, "search-tiles", environ={er.ENV: json.dumps({**_cfg, "serial": "emulator-5662"})}, read=_gb(9.0), asker=_asker) is None
        assert _d.calls == [] and _asked == [], (_d.calls, _asked)  # below the line: nothing touched
        _r = ui.reboot_before_step(_d, "search-tiles", environ=_env, read=_gb(6.7), asker=_asker)
        assert _asked == [("search-tiles", "private 6.70 GB over the reboot line 6 GB")], _asked
        assert _r["rebooted"] and _r["privateGb"] == 6.7 and _r["fix"] == [46.85, -121.76], _r
        assert _r["relaunched"] == [ui.debug.RELEASE_PACKAGE, ui.debug.DEBUG_PACKAGE], _r  # the debug build was in front: last
        _starts = [c for c in _d.calls if c[:3] == ("shell", "am", "start")]
        assert [c[-1] for c in _starts] == [ui.debug.activity(ui.debug.RELEASE_PACKAGE), ui.debug.activity(ui.debug.DEBUG_PACKAGE)], _starts
        assert ("adb", "emu", "geo", "fix", "-121.76", "46.85") in _d.calls, _d.calls
        # The sweep answered with no reboot (it read the emulator under the line, or did not boot it): nothing started.
        _d = _RebootDev()
        _r = ui.reboot_before_step(_d, "search-tiles", environ=_env, read=_gb(6.7),
                                   asker=lambda *a: {"ok": True, "rebooted": False, "note": "", "seconds": 2.0})
        assert not _r["rebooted"] and "relaunched" not in _r and not [c for c in _d.calls if c[:3] == ("shell", "am", "start")]

        # Run: the hook only before the listed steps; a failed reboot fails the step without running it; the step's
        # seconds leave the reboot out.
        _seen = []
        _orig_hook, _orig_dismiss = ui.reboot_before_step, ui.dismiss_foreign
        ui.dismiss_foreign = lambda dev: None
        try:
            ui.reboot_before_step = lambda dev, name: (_seen.append(name) or {"ok": True, "rebooted": True, "note": "r", "seconds": 150.0, "reason": "x"})
            _run = ui.Run(_RebootDev(), reboot_before=("search-tiles",))
            assert _run.step("settings", lambda: {"png": "p"}) and _seen == []
            assert _run.step("search-tiles", lambda: {"png": "p"}) and _seen == ["search-tiles"]
            assert _run.steps[-1]["emuReboot"]["seconds"] == 150.0 and _run.steps[-1]["s"] < 5, _run.steps[-1]
            ui.reboot_before_step = lambda dev, name: {"ok": False, "rebooted": False, "note": "the reboot of emulator-5660 failed", "seconds": 1.0, "reason": "x"}
            _ran = []
            assert not _run.step("search-tiles", lambda: _ran.append(1))
            assert _ran == [] and "reboot before the step failed: the reboot of emulator-5660 failed" in _run.steps[-1]["error"]
            # A Run without the list (every other part) never calls the hook.
            _seen.clear()
            assert ui.Run(_RebootDev()).step("search-tiles", lambda: {"png": "p"}) and _seen == []
        finally:
            ui.reboot_before_step, ui.dismiss_foreign = _orig_hook, _orig_dismiss
    finally:
        ui.debug.app_pid, ui.debug.adb_path = _app_pid, _adb_path
finally:
    shutil.rmtree(_t492, ignore_errors=True)

# REBOOT_BEFORE_STEPS is exactly the features steps that start a build's process before any tap (a cold start, or
# tile_area_fixture's): a step that only taps on what an earlier one left must never follow a reboot, and a new step that
# cold-starts first belongs in the list.
_UI_FIRST = ("dev.tap(", "dev.tap_text(", "tracks_list(", "open_settings(", "close_sheet(", "dev.wait_for(", "dev.find(")


def _cold_first(src):
    if "tile_area_fixture(" in src:
        return True
    i = min((src.find(u) for u in ('"force-stop"', "aside.take()") if src.find(u) >= 0), default=-1)  # T589: Aside.take stops the app
    taps = [src.find(u) for u in _UI_FIRST if src.find(u) >= 0]
    return i >= 0 and i < min(taps or [len(src)])


assert set(ui.REBOOT_BEFORE_STEPS) <= set(ui.FEATURE_STEPS), set(ui.REBOOT_BEFORE_STEPS) - set(ui.FEATURE_STEPS)
for _name in ui.FEATURE_STEPS:
    _fn = getattr(ui, _name.replace("-", "_") + "_step", None) or {"horizonflights": ui.horizon_flights_step}.get(_name)
    if _fn is None:
        assert _name not in ui.REBOOT_BEFORE_STEPS, _name  # the part's own closures (install-map to settings) tap on the map
        continue
    assert _cold_first(inspect.getsource(_fn)) == (_name in ui.REBOOT_BEFORE_STEPS), _name
assert ui.REBOOT_BEFORE_STEPS[0] == "search-tiles"  # the finding: features grows from search-tiles on
print("test_android_ui (T492): ok")
# end T492

# T497: camera_still, the panorama-camera step's still: the centred 4:3 crop of the plot and the angle across its width.
_r = ui.check.Raster(100, 200)
for _y in range(200):
    for _x in range(100):
        _r.data[(_y * 100 + _x) * 3:(_y * 100 + _x) * 3 + 3] = bytes((_x, _y, 7))
_s, _across = ui.camera_still(_r, (0, 20, 100, 180), 60.0)
assert (_s.w, _s.h) == (50, 38), (_s.w, _s.h)  # half the plot's width, 4:3
assert _s.px(0, 0) == (25, 100 - 19, 7) and _s.px(49, 37) == (74, 100 - 19 + 37, 7), (_s.px(0, 0), _s.px(49, 37))  # centred on the plot
assert abs(_across - 32.204) < 0.01, _across  # 2 atan(0.5 tan 30 deg)
_s, _across = ui.camera_still(_r, (0, 20, 100, 180), 60.0, share=1.0)
assert abs(_across - 60.0) < 1e-9 and _s.w == 100, (_across, _s.w)  # the whole width spans the plot's own angle
print("test_android_ui (T497): ok")
# end T497

# T500: one_x_pressed, the panorama-1x step's check of one press: the field of view after it is the arc's, and it changed.
assert ui.one_x_pressed(81.79, 40.0, {"fovDeg": 40.0}) == []
assert ui.one_x_pressed(81.79, 40.0, {"fovDeg": 40.04}) == []
assert len(ui.one_x_pressed(81.79, 41.0, {"fovDeg": 40.0})) == 1  # not the arc's
assert len(ui.one_x_pressed(40.0, 40.0, {"fovDeg": 40.0})) == 1  # unchanged
assert len(ui.one_x_pressed(60.0, None, {"fovDeg": 40.0})) == 1 and len(ui.one_x_pressed(60.0, 40.0, None)) == 1
print("test_android_ui (T500): ok")
# end T500

# T503: the settings-search step in the map half, and its check of `GET /settings/search?q=gps`: title, keyword, body in order.
assert "settings-search" in ui.feature_half("map") and "settings-search" in ui.REBOOT_BEFORE_STEPS
assert ui.FEATURE_STEPS.index("settings-search") == ui.FEATURE_STEPS.index("settings-from-views") + 1
_sj = {"query": "gps", "count": 4, "hits": [{"id": "row:navStale", "field": "title"}, {"id": "row:gnssStatus", "field": "title"},
                                            {"id": "row:trackFallback", "field": "keyword"}, {"id": "row:skyPlot", "field": "body"}]}
assert ui.settings_search_faults(_sj) == [], ui.settings_search_faults(_sj)
_sj2 = dict(_sj, hits=[_sj["hits"][2], _sj["hits"][0], _sj["hits"][1], _sj["hits"][3]])  # a keyword hit before a title hit
assert any("not title, then keyword" in f for f in ui.settings_search_faults(_sj2)), ui.settings_search_faults(_sj2)
assert any("no body hit" in f for f in ui.settings_search_faults(dict(_sj, count=3, hits=_sj["hits"][:3])))
assert any("row:trackFallback is not a keyword hit" in f for f in ui.settings_search_faults(dict(_sj, hits=_sj["hits"][:2] + [dict(_sj["hits"][2], field="body"), _sj["hits"][3]])))
assert any("count" in f for f in ui.settings_search_faults(dict(_sj, count=5)))
assert ui.settings_search_faults({"query": "gps", "hits": []}) == ["no hits for 'gps'"]
print("test_android_ui (T503): ok")
# end T503

# T511: the stall's evidence (network download-killed, update wrong-checksum): the host's netstat lines for the part's ports,
# the files saved with a guest that answers and one that does not, the proxy's per-connection counts, the mock's sent bytes.
_ns = """
Active Connections

  Proto  Local Address          Foreign Address        State           PID
  TCP    0.0.0.0:8796           0.0.0.0:0              LISTENING       4242
  TCP    127.0.0.1:51000        127.0.0.1:8795         ESTABLISHED     4242
  TCP    192.168.1.20:8796      192.168.1.20:51001     TIME_WAIT       0
  TCP    127.0.0.1:18796        127.0.0.1:51002        ESTABLISHED     77
  TCP    [::]:8795              [::]:0                 LISTENING       99
"""
_l = ui.netstat_lines(_ns, (8796, 8795, None))
assert _l == ["TCP 0.0.0.0:8796 0.0.0.0:0 LISTENING 4242", "TCP 127.0.0.1:51000 127.0.0.1:8795 ESTABLISHED 4242",
              "TCP 192.168.1.20:8796 192.168.1.20:51001 TIME_WAIT 0", "TCP [::]:8795 [::]:0 LISTENING 99"], _l  # not :18796
assert ui.netstat_lines("", (8796,)) == [] and ui.netstat_lines(_ns, ()) == []


class _NsRun:
    def __init__(self, out=None, exc=None):
        self.out, self.exc, self.cmds = out, exc, []

    def __call__(self, cmd, timeout):
        self.cmds.append(cmd)
        if self.exc:
            raise self.exc
        return subprocess.CompletedProcess(cmd, 0, self.out.encode(), b"")


_r = _NsRun(_ns)
assert ui.host_netstat((8795,), _r)[0] == ["TCP 127.0.0.1:51000 127.0.0.1:8795 ESTABLISHED 4242", "TCP [::]:8795 [::]:0 LISTENING 99"]
assert _r.cmds == [["netstat", "-ano", "-p", "TCP"]]
_l, _t = ui.host_netstat((8795,), _NsRun(exc=OSError("no netstat")))
assert _l == [] and "no netstat" in _t


class _StallDev:
    def __init__(self, out, broken=False):
        self.out, self.broken, self.calls = out, broken, []

    def adb(self, *a, **kw):
        self.calls.append(a)
        if self.broken:
            raise RuntimeError("device offline")
        if a[:2] == ("shell", "logcat"):
            return "12-14 10:00:00.000 W/DystopoDownload( 1): stalled\n"
        if a[:3] == ("emu", "network", "status"):
            return "Current network status:\n  download speed:   384000 bits/s\nOK\n"
        return f"out of {' '.join(a[1:])}\n"

    def shell(self, *a, **kw):
        return self.adb("shell", *a, **kw)


_d = tempfile.mkdtemp(prefix="t511-")
try:
    _ev = ui.stall_evidence(_StallDev(_d), "download-killed", (8796, 8795), _NsRun(_ns))
    assert _ev["ports"] == [8796, 8795] and len(_ev["netstat"]) == 4, _ev
    assert sorted(_ev["files"]) == ["guest", "logcat", "netstat"], _ev
    _g = open(_ev["files"]["guest"], encoding="utf-8").read()
    for _label, _cmd in ui.STALL_GUEST:
        assert f"## {_label}: {' '.join(_cmd)}" in _g, _label
    assert "384000 bits/s" in _g and "stalled" in open(_ev["files"]["logcat"], encoding="utf-8").read()
    assert open(_ev["files"]["netstat"], encoding="utf-8").read().splitlines()[1] == _ev["netstat"][0]  # the ports' lines first
    _ev = ui.stall_evidence(_StallDev(_d, broken=True), "wrong-checksum", (8797,), _NsRun(exc=OSError("x")))  # never raises
    assert _ev["netstat"] == [] and "RuntimeError: device offline" in open(_ev["files"]["guest"], encoding="utf-8").read()
finally:
    shutil.rmtree(_d, ignore_errors=True)

# The proxy's log: one entry per relayed connection with its first line and bytes each way; a refused upstream says so.
import socket as _so
import threading as _th
_up = _so.socket()
_up.bind(("127.0.0.1", 0))
_up.listen(4)


def _answer():
    c, _ = _up.accept()
    c.recv(4096)
    c.sendall(b"HTTP/1.1 200 OK\r\nContent-Length: 5\r\n\r\nhello")
    c.close()


_th.Thread(target=_answer, daemon=True).start()
_ps = _so.socket()
_ps.bind(("127.0.0.1", 0))
_pport = _ps.getsockname()[1]
_ps.close()
_px = ui.StallProxy(_pport, _up.getsockname()[1])
try:
    _c = _so.create_connection(("127.0.0.1", _pport), timeout=10)
    _c.sendall(b"GET /packs/rainier.pmtiles HTTP/1.1\r\nHost: x\r\n\r\n")
    _got = b""
    while not _got.endswith(b"hello"):  # the body's 5 bytes; the proxy's close may reset the socket after them
        _b = _c.recv(4096)
        if not _b:
            break
        _got += _b
    _c.close()
    assert _got.endswith(b"hello"), _got
    for _ in range(50):
        if _px.stats()["last"] and _px.stats()["last"][0]["down"]:
            break
        time.sleep(0.05)
    _s = _px.stats()
    assert _s["connections"] == 1 and _s["last"][0]["first"] == "GET /packs/rainier.pmtiles HTTP/1.1", _s
    assert _s["last"][0]["up"] > 0 and _s["last"][0]["down"] == len(_got), _s
    assert _px.sent_of("/packs/") == len(_got) and _px.sent_of("/dem/") == 0, _px.sent
    _px.rate, _t = 100_000, time.time()  # the limit is one for every connection: 30 kB at 100 kB/s, in three turns
    _turns = [_th.Thread(target=_px._wait_turn, args=(10_000,)) for _ in range(3)]
    [x.start() for x in _turns], [x.join() for x in _turns]
    assert 0.25 < time.time() - _t < 2, time.time() - _t
    _row = lambda text, top, bottom: {"text": text, "bounds": [0, top, 500, bottom]}
    assert ui.progress_seen([_row("Downloading 3%", 100, 140), _row("Downloading: 3.1 MB of 104.1 MB", 2390, 2430), _row("Downloading: 1 MB of 2 MB", 2390, 2400),
                             _row("Saved", 200, 240), _row("Downloading", 300, 340)], 2400) == ["Downloading 3%"]
    # Progress is one that goes up: a row that stands at 0 %, one that falls and a single reading are none, and MB is not held to percent.
    for _told, _up_ in ((["Downloading 0%", "Downloading 1%"], True), (["Downloading 0%"] * 5, False), (["Downloading 4%", "Downloading 2%"], False), (["Downloading 3%"], False),
                        ([], False), (["Downloading 2%", "Downloading: 3.1 MB of 104.1 MB"], False), (["Downloading: 3.1 MB of 104.1 MB", "Downloading: 4 MB of 104.1 MB"], True)):
        assert ui.progress_moved([{"s": 1, "told": []}] + [{"s": 2, "told": [t]} for t in _told]) is _up_, _told
finally:
    _px.close()
    _up.close()
_dead = _so.socket()
_dead.bind(("127.0.0.1", 0))
_dport = _dead.getsockname()[1]
_dead.close()  # nothing listens there
_px = ui.StallProxy(_pport, _dport)
try:
    _c = _so.create_connection(("127.0.0.1", _pport), timeout=10)
    try:
        _c.recv(10)
    except OSError:
        pass
    _c.close()
    for _ in range(50):
        if _px.stats()["last"] and _px.stats()["last"][0]["error"]:
            break
        time.sleep(0.05)
    assert _px.stats()["last"][0]["error"].startswith("connect:"), _px.stats()
finally:
    _px.close()

# The mock releases server counts what it sent of each file.
_d = tempfile.mkdtemp(prefix="t511-")
try:
    _apk = os.path.join(_d, "next.apk")
    with open(_apk, "wb") as _f:
        _f.write(b"\0" * (3 << 20))
    _ms = _so.socket()
    _ms.bind(("127.0.0.1", 0))
    _mport = _ms.getsockname()[1]
    _ms.close()
    _m = ui.MockReleases(_mport)
    try:
        _m.announce("v9.9.9-alpha", _apk, code=9)
        import urllib.request as _ur
        with _ur.urlopen(f"http://127.0.0.1:{_mport}/dl/v9.9.9-alpha/dystopo-v9.9.9-alpha-universal.apk", timeout=30) as _resp:
            assert len(_resp.read()) == 3 << 20
        for _ in range(100):  # the handler records the linger once the client has closed
            if _m.served and _m.served[-1].get("linger"):
                break
            time.sleep(0.05)
        _sv = _m.served[-1]
        assert _sv["size"] == _sv["sent"] == 3 << 20 and _sv["error"] is None and _sv["path"].endswith("universal.apk"), _sv
        assert _sv["linger"]["ended"] == "peer closed" and _sv["linger"]["seconds"] < 5, _sv  # the client closed first
        assert _resp.headers.get("Connection") == "close", dict(_resp.headers)  # so a client never reuses it
        # A client that holds the connection after the body: its thread waits, and another request is served meanwhile.
        _url = "/dl/v9.9.9-alpha/dystopo-v9.9.9-alpha-universal.apk"
        _h = _so.create_connection(("127.0.0.1", _mport), timeout=30)
        _h.sendall(f"GET {_url} HTTP/1.1\r\nHost: x\r\n\r\n".encode())
        _got = 0
        while _got < (3 << 20):  # headers and the whole body, then the socket stays open
            _b = _h.recv(1 << 16)
            assert _b, "the mock closed before the client"
            _got += len(_b)
        _t0 = time.time()
        with _ur.urlopen(f"http://127.0.0.1:{_mport}/dl/v9.9.9-alpha/SHA256SUMS.txt", timeout=10) as _resp:
            assert b"universal.apk" in _resp.read()
        assert time.time() - _t0 < 5, "a held connection stalled the next request"
        _h.close()
    finally:
        _m.close()
finally:
    shutil.rmtree(_d, ignore_errors=True)

# linger_until_closed: the peer closes (at once), the peer holds (the bound fires on a fake clock), the peer resets.
_a, _b2 = _so.socketpair()
_b2.close()
_r = ui.linger_until_closed(_a, 10)
assert _r["ended"] == "peer closed" and _r["seconds"] < 2, _r
_a.close()
_a, _b2 = _so.socketpair()
_b2.sendall(b"GET /repos/x/releases HTTP/1.1\r\n\r\n")  # a client reusing the connection: no 120 s wait for it
_r = ui.linger_until_closed(_a, 10)
assert _r["ended"] == "peer sent more" and _r["seconds"] < 2, _r
_a.close()
_b2.close()


class _HeldSock:
    def __init__(self):
        self.now = 0.0

    def settimeout(self, t):
        self.t = t

    def recv(self, n):
        self.now += self.t  # nothing arrives: each wait runs to its timeout
        raise TimeoutError()


_hs = _HeldSock()
_r = ui.linger_until_closed(_hs, 12, clock=lambda: _hs.now)
assert _r == {"ended": "timeout", "seconds": 12.0} or (_r["ended"] == "timeout" and 12 <= _r["seconds"] <= 15), _r


class _ResetSock(_HeldSock):
    def recv(self, n):
        raise ConnectionResetError("reset by peer")


assert ui.linger_until_closed(_ResetSock(), 10)["ended"] == "reset"
print("test_android_ui (T511): ok")
# end T511


# T499: the horizon-down step's look-down part: its synthetic replay, the flights' check against GET /horizon, the sun's pin.
_rep = json.loads(ui.below_replay())
_ac = _rep["frames"][0]["ac"]
assert [a["hex"] for a in _ac] == [a["hex"] for a in ui.BELOW_AIRCRAFT] and _rep["loopS"] == 0
assert all(abs(a["alt_geom"] * 0.3048 - b["altM"]) < 0.2 for a, b in zip(_ac, ui.BELOW_AIRCRAFT)), _ac  # feet, as the feed sends
assert all(len(a["flight"]) == 8 for a in _ac)
_lat, _lon, _alt = ui.BELOW_FIX
assert -121.86 <= _lon <= -121.66 and 46.78 <= _lat <= 46.93 and _alt == 5000  # inside areas.json's rainier box
_good = {"flights": {"down": True, "aircraft": [
    {"hex": "c0ffb1", "elevationDeg": -18.4, "hidden": False}, {"hex": "c0ffb2", "elevationDeg": -8.5, "hidden": True}]}}
assert ui.below_flights_faults(_good) == []
assert len(ui.below_flights_faults({"flights": {**_good["flights"], "down": None}})) == 1  # not reported looking down
_bad = json.loads(json.dumps(_good))
_bad["flights"]["aircraft"][1]["hidden"] = False  # the one past the summit drawn solid
_bad["flights"]["aircraft"].append({"hex": "c0ffb3", "elevationDeg": 3.0, "hidden": False})  # the one above listed
assert len(ui.below_flights_faults(_bad)) == 2, ui.below_flights_faults(_bad)
assert len(ui.below_flights_faults({"flights": {"down": True, "aircraft": []}})) == 2  # neither below listed
assert ui.below_flights_faults({"flights": None}) and ui.below_flights_faults(None)
assert ui.below_sun_at(1_765_840_000_000, 8) == "2025-12-15T23:14:40Z", ui.below_sun_at(1_765_840_000_000, 8)
assert ui.HORIZON_REASON_UP == "Satellites show only when looking up."  # HorizonPlace.UP_ONLY, as LookDownTest pins it
print("test_android_ui (T499): ok")
# end T499

# T505: the open-with step in the map half, before which the sweep may reboot (it cold-starts the debug build), and its check of
# one `GET /openwith` answer per kind.
assert "open-with" in ui.feature_half("map") and "open-with" in ui.REBOOT_BEFORE_STEPS
assert ui.FEATURE_STEPS.index("open-with") == ui.FEATURE_STEPS.index("around-held") + 1
_ow = {"last": {"n": 1, "action": "view", "kind": "gpx", "name": ui.OPEN_WITH_GPX, "line": None,
                "result": {"imported": ["r1"], "message": ui.OPEN_WITH_ADDED}}}
assert ui.open_with_faults(_ow, "gpx", "view", ui.OPEN_WITH_GPX) == []
assert any("action 'view', not 'send'" in f for f in ui.open_with_faults(_ow, "gpx", "send", ui.OPEN_WITH_GPX))
_ow2 = {"last": dict(_ow["last"], result={"imported": [], "message": "Already added"}, line="Already added")}
assert len(ui.open_with_faults(_ow2, "gpx", "view", ui.OPEN_WITH_GPX)) == 2, ui.open_with_faults(_ow2, "gpx", "view", ui.OPEN_WITH_GPX)
_owp = {"last": {"n": 3, "action": "view", "kind": "pack", "name": ui.OPEN_WITH_PACK, "import": "started", "line": None},
        "packImport": {"state": "done", "name": ui.OPEN_WITH_PACK_NAME}, "offlineMapsOpen": True}
assert ui.open_with_faults(_owp, "pack", "view", ui.OPEN_WITH_PACK) == []
assert any("not done" in f for f in ui.open_with_faults(dict(_owp, packImport={"state": "failed", "error": "x"}), "pack", "view", ui.OPEN_WITH_PACK))
assert any("Offline maps" in f for f in ui.open_with_faults(dict(_owp, offlineMapsOpen=False), "pack", "view", ui.OPEN_WITH_PACK))
_owu = {"last": {"n": 4, "action": "view", "kind": "unsupported", "name": ui.OPEN_WITH_TEXT, "line": ui.OPEN_WITH_UNSUPPORTED}}
assert ui.open_with_faults(_owu, "unsupported", "view", ui.OPEN_WITH_TEXT) == []
assert any("the line is" in f for f in ui.open_with_faults({"last": dict(_owu["last"], line=None)}, "unsupported", "view", ui.OPEN_WITH_TEXT))
assert any("kind" in f for f in ui.open_with_faults({}, "gpx", "view", ui.OPEN_WITH_GPX))
print("test_android_ui (T505): ok")
# end T505

# T510: the view-marker step's pure parts: the marker's checks, the pointer's box and its dark share, the route's midpoint.
assert "view-marker" in ui.FEATURE_STEPS and "view-marker" in ui.FEATURES_SKY and "view-marker" in ui.feature_half("sky")
assert "view-marker" not in ui.feature_half("map")
_p = ui.vm_offset(*ui.VM_FIX, north_m=500)
assert abs(ui.vm_distance_m(ui.VM_FIX, _p) - 500) < 1, ui.vm_distance_m(ui.VM_FIX, _p)
assert abs(ui.vm_distance_m(ui.VM_FIX, ui.vm_offset(*ui.VM_FIX, east_m=300)) - 300) < 1
for _lat, _lon in (ui.VM_FIX, ui.VM_POINT):
    assert -121.86 <= _lon <= -121.66 and 46.78 <= _lat <= 46.93  # inside areas.json's rainier box
_m = {"source": "here", "atFix": True, "via": None, "lat": ui.VM_FIX[0], "lon": ui.VM_FIX[1], "installedOnStyle": True,
      "layer": "dystopo-view-place-fix", "drawn": {"lat": ui.VM_FIX[0], "lon": ui.VM_FIX[1]}, "screenPx": [540, 1200],
      "tipOffsetDp": 12.0, "layerIndex": {"mark": 200, "puckDot": 199, "searchDot": -1, "above": []}}
assert ui.view_marker_faults(_m, "here", ui.VM_FIX) == []
assert len(ui.view_marker_faults(_m, "at", ui.VM_FIX)) == 2  # the source and atFix disagree with what the frame wants
assert len(ui.view_marker_faults(_m, "here", _p)) == 1  # 500 m off
assert ui.view_marker_faults(None, "here") == ["no marker (wanted here)"]
_a = {**_m, "source": "at", "atFix": False, "via": "peak", "layer": "dystopo-view-place-mark",
      "layerIndex": {"mark": 150, "puckDot": 199, "searchDot": 170, "above": ["dystopo-search-result-dot"]}, "drawn": None}
_f = ui.view_marker_faults(_a, "at", ui.VM_FIX, via="search")
assert len(_f) == 4, _f  # the via, nothing drawn, a layer over it, under the search dot
assert ui.vm_brief(_m)["source"] == "here" and ui.vm_brief(None) is None
# The box sits inside the fill, above the tip: 12 dp above the point at the fix, at a density of 2.625.
_box = ui.vm_pointer_box((540, 1200), 12.0, 2.625)
assert _box[2] - _box[0] <= 10 and _box[3] < 1200 - 12 * 2.625 - 4 * 2.625 and _box[1] > 1200 - 12 * 2.625 - 13 * 2.625, _box
_r = ui.check.Raster(1080, 2400)
for _y in range(_box[1], _box[3]):
    for _x in range(_box[0], _box[2]):
        _i = (_y * 1080 + _x) * 3
        _r.data[_i:_i + 3] = b"\x1a\x1a\x1a"
assert ui.vm_dark_share(_r, _box) == 1.0
assert ui.vm_dark_share(ui.check.Raster(1080, 2400, bytearray(b"\xff" * (1080 * 2400 * 3))), _box) == 0.0
assert ui.vm_dark_share(_r, (-5, 0, 3, 3)) is None
# A route's line: GeoJSON [lon, lat] pairs, wherever they sit in the answer.
assert ui.vm_route_mid({"route": {"distanceM": 2000, "instructions": [{"lat": 46.78, "lon": -121.73, "alongM": 0},
       {"lat": 46.79, "lon": -121.72, "alongM": 900}, {"lat": 46.80, "lon": -121.71, "alongM": 1800}]}}) == (46.79, -121.72)
assert ui.vm_route_mid({"route": {"name": "x"}}) is None and ui.vm_route_mid(None) is None
_rep = json.loads(ui.vm_replay((46.8, -121.73)))
assert _rep["frames"][0]["ac"][0]["lat"] == 46.8 and len(_rep["frames"][0]["ac"][0]["flight"]) == 8
assert ui.vm_uptime_s("1234.56 4321.0\n") == 1234.56 and ui.vm_uptime_s("") is None
assert ui.vm_stale_lag(3600, 300) == (600000, 0.0)  # up an hour: ten minutes
assert ui.vm_stale_lag(400, 300) == (395000, 0.0)  # inside the uptime, past the rule
assert ui.vm_stale_lag(150, 300) == (330000, 186.0)  # just rebooted: wait until the uptime holds the least lag
assert ui.vm_stale_lag(None, 300) == (330000, 335.0)
print("test_android_ui (T510): ok")
# end T510

# T516: the nav-drive-time step last in the routes half, before which the sweep may reboot (it cold-starts the debug build),
# and its check of a drive's navigation against its route card: the card's End within a minute, plannedTimeS the plan's.
assert ui.feature_half("routes")[-4] == "nav-drive-time" and "nav-drive-time" in ui.REBOOT_BEFORE_STEPS  # T518: nav-landscape follows it; T519: nav-reroute; T507: summit-log
assert ui.hm_seconds("1:37") == 5820 and ui.hm_seconds("0:05") == 300 and ui.hm_seconds("12:00") == 43200 and ui.hm_seconds("") is None and ui.hm_seconds(None) is None
_ndt_route = {"timeS": 5820, "time": "1:37"}
_ndt_nav = {"active": True, "options": {"mode": "drive"}, "ui": {"endTime": "1:37"}, "path": {"plannedTimeS": 5820}, "routePlanTimeS": 5820}
assert ui.nav_drive_time_faults(_ndt_route, _ndt_nav) == []
assert ui.nav_drive_time_faults(_ndt_route, {**_ndt_nav, "ui": {"endTime": "1:38"}}) == []  # the card rounds to the minute
_f = ui.nav_drive_time_faults(_ndt_route, {**_ndt_nav, "ui": {"endTime": "2:15"}, "path": {"plannedTimeS": 8095}})  # the flat 45 km/h
assert len(_f) == 2 and _f[0].startswith("the nav card's End time '2:15'") and _f[1] == "path.plannedTimeS 8095 is not routePlanTimeS 5820", _f
assert ui.nav_drive_time_faults(_ndt_route, {**_ndt_nav, "options": {"mode": "hike"}})[0] == "navigation's mode is 'hike', not drive"
assert ui.nav_drive_time_faults(_ndt_route, {"active": False}) == ["navigation is not active"]
# The fix round: the part's build up again before `alive`. A fake clock: each poll and sleep moves it.
def _ndt_back(pids, wait_s=2):
    _t, _opened = [0.0], []
    def _sleep(s): _t[0] += s
    _it = iter(pids)
    return ui.ndt_part_back(None, "111", wait_s=wait_s, opener=_opened.append, pid_of=lambda: next(_it, None),
                            clock=lambda: _t[0], sleep=_sleep), _opened
_b, _o = _ndt_back(["222"])  # up at once
assert _b == {"pidBefore": "111", "pid": "222", "waitS": 0.0, "cold": False} and _o == [False], (_b, _o)
_b, _o = _ndt_back([None, None, "333"])  # the restart's process carries its name a second later
assert _b["pid"] == "333" and _b["cold"] is False and _b["waitS"] == 1.0 and _o == [False], (_b, _o)
_b, _o = _ndt_back([None] * 5 + ["444"])  # none within the wait: a cold open, then up
assert _b["pid"] == "444" and _b["cold"] is True and _o == [False, True], (_b, _o)
_b, _o = _ndt_back([])  # never: both opens, no pid (the step names it)
assert _b["pid"] is None and _b["cold"] is True and _o == [False, True] and _b["waitS"] == 4.0, (_b, _o)
print("test_android_ui (T516): ok")
# end T516

# T518: the nav-landscape step last in the routes half (it cold-starts the debug build, so the sweep may reboot before it);
# its GPX reading, the points along the line, and its checks of the card's place and the camera.
assert ui.feature_half("routes")[-3] == "nav-landscape" and "nav-landscape" in ui.REBOOT_BEFORE_STEPS  # T519: nav-reroute follows it; T507: summit-log
_gpx = '<gpx><trk><trkseg><trkpt lat="46.78" lon="-121.73"><ele>1600</ele></trkpt>\n<trkpt  lat="46.79" lon="-121.73"/></trkseg></trk></gpx>'
assert ui.gpx_points(_gpx) == [(46.78, -121.73), (46.79, -121.73)] and ui.gpx_points("") == []
_al = ui.along_line([(46.78, -121.73), (46.79, -121.73)], 100.0, 5, skip_m=20.0)  # about 1113 m north
assert len(_al) == 5 and _al[0][1] == -121.73 and abs((_al[0][0] - 46.78) * 111320 - 20) < 0.01
assert all(abs((b[0] - a[0]) * 111320 - 100) < 0.01 for a, b in zip(_al, _al[1:]))
assert len(ui.along_line([(46.78, -121.73), (46.781, -121.73)], 50.0, 10)) == 3  # 111 m holds 0, 50 and 100 m
_lay = {"window": {"widthDp": 914, "heightDp": 411}, "elements": [{"name": "waypointAndTracks", "rectPx": [2100, 160, 2390, 280]},
                                                                  {"name": "routesChip", "rectPx": [2200, 300, 2390, 400]}]}
_tops = ui.layout_tops(_lay)
assert _tops == {"waypointAndTracks": 160, "routesChip": 300}
assert ui.layout_tops({"elements": [{"name": "routesChip", "rectPx": None}]}) == {"waypointAndTracks": None, "routesChip": None}
_nav = {"active": True, "layout": {"navCard": {"side": "start", "widthDp": 320}, "tracksClearOfNavCard": True, "navCardPx": [21, 200, 861, 900]}}
assert ui.nav_landscape_faults(_nav, _lay, {"shown": True, "clearOfNavCard": True}, _tops) == []
_f = ui.nav_landscape_faults(_nav, _lay, {"shown": False, "hiddenBecause": "noRoom"}, _tops)  # beside the card, never hidden
assert _f == ["the scale bar is hidden ('noRoom') beside a start-side card"], _f
_f = ui.nav_landscape_faults({**_nav, "layout": {**_nav["layout"], "navCard": {"side": "top", "widthDp": 898}}}, _lay, {"shown": True, "clearOfNavCard": True}, _tops)
assert _f == ["layout.navCard.side is 'top', not 'start'", "the card's width 898 dp is not within 35% to 45% of 914 dp (at least 280)"], _f
_f = ui.nav_landscape_faults({**_nav, "layout": {**_nav["layout"], "tracksClearOfNavCard": False}}, _lay, {"shown": True, "clearOfNavCard": False}, {"waypointAndTracks": 160, "routesChip": 420})
assert _f == ["layout.tracksClearOfNavCard is False", "routesChip top 300 px is not its no-card place 420 px", "the scale bar's clearOfNavCard is False"], _f
assert ui.nav_landscape_faults({"active": True, "layout": {"navCard": {"side": "top"}}}, _lay, {}, None, side="top") == []
assert ui.nav_landscape_faults({"active": False}, _lay, {}, _tops) == ["navigation is not active"]
_cam = {"orientation": {"following": True, "card": {"fixPx": [1650, 540]}}}
assert ui.nav_landscape_camera_faults(_cam, _nav) == []
_f = ui.nav_landscape_camera_faults({"orientation": {"following": False, "lastFollowEnd": {"reason": "cameraMoved"}, "card": {"fixPx": [540, 540]}}}, _nav)
assert len(_f) == 2 and _f[0].startswith("following stopped") and _f[1].startswith("the fix on screen [540, 540]"), _f
print("test_android_ui (T518): ok")
# end T518

# T502: the route-grade step in the routes half right after route-avoided (T516's and T518's steps after it), a cold start (REBOOT_BEFORE_STEPS), and its check of `GET /route`
# `tripDetails.grade` on foot (the grade and the poorly visible metres), on a bike (no grade) and on an easy walk (no line).
assert ui.feature_half("routes")[ui.feature_half("routes").index("route-avoided") + 1] == "route-grade" and "route-grade" not in ui.feature_half("map") and "route-grade" in ui.REBOOT_BEFORE_STEPS
assert ui.FEATURE_STEPS.index("route-grade") == ui.FEATURE_STEPS.index("route-avoided") + 1
_rgh = {"line": "0.62 mi of demanding alpine hiking (T5), 1.66 mi poorly visible",
        "totals": ["Demanding alpine hiking (T5): 0.62 mi", "Hiking (T1): 2.24 mi", "Poorly visible: 1.66 mi. Path hard to see in places"],
        "rows": ["At 148 ft: 1.20 mi of hiking (T1)", "At 1.60 mi: 1.04 mi of hiking (T1), poorly visible",
                 "At 2.64 mi: 0.62 mi of demanding alpine hiking (T5), poorly visible"], "help": ui.RG_HELP, "open": False}
assert ui.route_grade_faults(_rgh, "hike") == [], ui.route_grade_faults(_rgh, "hike")
assert any("does not name" in f for f in ui.route_grade_faults(dict(_rgh, line="1.66 mi poorly visible"), "hike"))
assert any("first total" in f for f in ui.route_grade_faults(dict(_rgh, totals=_rgh["totals"][1:]), "hike"))
assert any("do not end" in f for f in ui.route_grade_faults(dict(_rgh, rows=_rgh["rows"][:2]), "hike"))
assert any("the help" in f for f in ui.route_grade_faults(dict(_rgh, help="x"), "hike"))
_rgb = {"line": "1.66 mi poorly visible", "totals": ["Poorly visible: 1.66 mi. Path hard to see in places"],
        "rows": ["At 1.53 mi: 1.66 mi poorly visible"], "help": ui.RG_HELP, "open": False}
assert ui.route_grade_faults(_rgb, "bike") == [], ui.route_grade_faults(_rgb, "bike")
assert any("a grade on a bike" in f for f in ui.route_grade_faults(_rgh, "bike"))
assert any("no poorly visible" in f for f in ui.route_grade_faults(dict(_rgb, line="0.62 mi"), "bike"))
assert ui.route_grade_faults({"line": None, "totals": ["Hiking (T1): 1.43 mi"]}, "none") == [] and ui.route_grade_faults(None, "none") == []
assert ui.route_grade_faults(_rgh, "none") and ui.route_grade_faults(None, "hike") == ["no tripDetails.grade"]
for _lat, _lon in (ui.RG_FROM, ui.RG_TO):
    assert -121.86 <= _lon <= -121.66 and 46.74 <= _lat <= 46.93  # inside the rainier pack
print("test_android_ui (T502): ok")
# end T502

# T519: the nav-reroute step last in the routes half (it cold-starts the debug build, so the sweep may reboot before it); its
# checks of a reroute (the new plan in, the card's route and the kept routes untouched) and of a failure (the old line kept).
assert ui.feature_half("routes")[-2] == "nav-reroute" and "nav-reroute" in ui.REBOOT_BEFORE_STEPS  # T507: summit-log follows it
_nr_before = {"active": True, "reroutes": 0, "routePlanTimeS": 5173, "ui": {"endTime": "1:26", "offRoute": True}, "path": {"totalM": 82069.0}}
_nr_after = {"active": True, "reroutes": 1, "replanning": False, "replanMs": 2140, "routePlanTimeS": 6011, "replan": {"outcome": "rerouted"},
             "ui": {"endTime": "1:40", "offRoute": False}, "path": {"totalM": 95000.0}}
_nr_card = {"timeS": 5173, "distanceM": 82069}
assert ui.nav_reroute_faults(_nr_before, _nr_after, _nr_card, dict(_nr_card), 2, 2) == []
_f = ui.nav_reroute_faults(_nr_before, {**_nr_after, "reroutes": 0, "replan": {"outcome": "failed", "notice": "No road near you to replan from"}, "routePlanTimeS": 5173,
                                        "ui": {"endTime": "1:26", "offRoute": True}}, _nr_card, {"timeS": 6011, "distanceM": 95000}, 2, 3)
assert len(_f) == 7 and _f[0] == "reroutes 0, not 1" and _f[1].startswith("replan.outcome 'failed'") and _f[2] == "routePlanTimeS 5173 -> 5173: not the new plan's", _f
assert _f[3] == "the card's End '1:26' -> '1:26': unchanged" and _f[4] == "still off route on the new line" and _f[5].startswith("the route card's route changed") and _f[6] == "the kept routes went from 2 to 3", _f
assert ui.nav_reroute_faults(_nr_before, {**_nr_after, "replanning": True, "replanMs": None}, _nr_card, _nr_card, 0, 0) == ["replanMs None", "still replanning"]
assert ui.nav_reroute_faults(_nr_before, {"active": False}, _nr_card, _nr_card, 0, 0) == ["navigation is not active after the replan"]
_nf_after = {"reroutes": 1, "replan": {"outcome": "failed"}, "ui": {"replanNotice": "No road near you to replan from", "rejoin": "Head S 9 km to rejoin"}, "path": {"totalM": 95000.0}}
assert ui.nav_reroute_failure_faults({"reroutes": 1, "path": {"totalM": 95000.0}}, _nf_after) == []
_f = ui.nav_reroute_failure_faults({"reroutes": 1, "path": {"totalM": 95000.0}}, {"reroutes": 2, "replan": {"outcome": "rerouted"}, "ui": {"replanNotice": "Could not"}, "path": {"totalM": 1.0}})
assert len(_f) == 5 and _f[0] == "replan.outcome 'rerouted', not 'failed'" and _f[2] == "the rejoin hint is gone" and _f[3] == "reroutes 1 -> 2 on a failure", _f
assert set(ui.NR_NOTICES) == {"No map data here to replan from", "No trail near you to replan from", "No road near you to replan from"}
print("test_android_ui (T519): ok")
# end T519

# T507: the summit-log step last in the routes half (it cold-starts the debug build); its synthetic climb ends on Columbia
# Crest inside the rainier pack; its checks of the index, the Summits list, the open summit and the climb's row.
assert ui.feature_half("routes")[-1] == "summit-log" and "summit-log" in ui.REBOOT_BEFORE_STEPS
_g = ui.summit_log_gpx(1_780_000_000_000, n=4)
assert _g.count("<trkpt") == 5 and ui.SL_CREST_NAME in _g and 'lat="46.85290" lon="-121.76030"' in _g and "<ele>4392</ele>" in _g, _g
assert "flight-past-rainier.gpx" not in ui.SL_FIXTURES
for _lat, _lon in (ui.SL_CREST, ui.SL_MUIR):
    assert -121.86 <= _lon <= -121.66 and 46.74 <= _lat <= 46.93  # inside the rainier pack
_ids = {"crest": "c1", "skyline-loop.gpx": "s1", "paradise-out-and-back.gpx": "p1"}
_idx = {"summits": [{"name": "Columbia Crest", "trackIds": ["c1"]}, {"name": "Panorama Point", "trackIds": ["s1", "x"]}]}
_rows = [{"key": "cc", "name": "Columbia Crest", "line": "4392 m · reached Dec 17", "eleM": 4392, "tracks": [ui.SL_CREST_NAME]},
         {"key": "pp", "name": "Panorama Point", "line": "2072 m · reached Aug 14, 2025", "eleM": 2072, "tracks": ["Skyline"]}]
_sum = {"open": True, "chip": "Summits · 2", "expanded": "cc", "rows": _rows, "reached": {"c1": "Reached Columbia Crest"}}
_lt = ["Columbia Crest", "4392 m · reached Dec 17", "Panorama Point", "2072 m · reached Aug 14, 2025"]
assert ui.summit_log_faults(_idx, _sum, _ids, _lt, _lt + [ui.SL_CREST_NAME], ["Reached Columbia Crest"]) == []
_f = ui.summit_log_faults({"summits": [{"name": "Columbia Crest", "trackIds": []}]}, {**_sum, "open": False, "chip": "Summits · 5", "expanded": None,
                          "reached": {}}, _ids, ["Columbia Crest"], [], [])
assert len(_f) == 9 and _f[0].startswith("Columbia Crest's tracks") and _f[1].startswith("the index has no Panorama Point") and _f[2] == "the Summits list is not showing", _f
assert _f[3] == "the chip 'Summits · 5' for 2 rows" and "is not on the screen" in _f[4] and "is not on the screen" in _f[5], _f
assert _f[6] == "expanded None, not Columbia Crest's key" and _f[7].startswith("the climb") and _f[8] == "the climb's row line None", _f
_f = ui.summit_log_faults(_idx, {**_sum, "rows": [dict(_rows[0], line="4392 m")] + _rows[1:]}, _ids, _lt, _lt + [ui.SL_CREST_NAME], [])
assert _f[0] == "Columbia Crest's line '4392 m' has no ' · reached '" and _f[-1] == "the climb's line 'Reached Columbia Crest' is not on the Tracks rows", _f
print("test_android_ui (T507): ok")
# end T507

# T514: the sky-names step last in the sky half (it cold-starts the debug build); its check of the frames: a layout made
# again only where a finer step lands, no name lost zooming in; pano_names reads `names.shown` (and the list before T514).
assert "sky-names" in ui.feature_half("sky") and "sky-names" in ui.REBOOT_BEFORE_STEPS and "sky-names" not in ui.feature_half("map")
_sn = [{"label": "a", "layouts": 2, "step": 0.5, "shown": ["X", "Y"]},
       {"label": "turn", "layouts": 2, "step": 0.5, "shown": ["Y"]},
       {"label": "in", "layouts": 3, "step": 0.1, "shown": ["Y", "Z"], "zoomIn": True, "lost": []}]
assert ui.sky_names_faults(_sn) == []
_f = ui.sky_names_faults(_sn[:2] + [{"label": "in", "layouts": 3, "step": 0.5, "zoomIn": True, "lost": ["Y"]}])
assert len(_f) == 2 and "no finer step" in _f[0] and "lost ['Y']" in _f[1], _f
# T521: the w58 sweep's zoom rows: the step went finer a frame before the layout came (26.5 at 0.25, 17.8 at 0.1, 11.9
# laid out again at 0.1), then the zoom out keeps 3 at 0.1: no fault; a second layout at the same step still is one.
_lag = [{"label": "fov 100", "layouts": 1, "step": 0.5}, {"label": "zoom in", "layouts": 1, "step": 0.5},
        {"label": "zoom in", "layouts": 2, "step": 0.25}, {"label": "zoom in", "layouts": 2, "step": 0.25},
        {"label": "zoom in", "layouts": 2, "step": 0.1}, {"label": "zoom in", "layouts": 3, "step": 0.1},
        {"label": "zoom in", "layouts": 3, "step": 0.1}, {"label": "zoom out", "layouts": 3, "step": 0.1},
        {"label": "after", "layouts": 3, "step": 0.1}]
assert ui.sky_names_faults(_lag) == [], ui.sky_names_faults(_lag)
_f = ui.sky_names_faults(_lag[:6] + [{"label": "again", "layouts": 4, "step": 0.1}])
assert _f == ["again: laid out again (3 to 4) with no finer step"], _f
_f = ui.sky_names_faults(_lag[:3] + [{"label": "again", "layouts": 3, "step": 0.25}])
assert _f == ["again: laid out again (2 to 3) with no finer step"], _f
assert ui.pano_names({"names": {"shown": [{"name": "A"}]}}) == [{"name": "A"}] and ui.pano_names({"names": [{"name": "B"}]}) == [{"name": "B"}]
assert ui.pano_names(None) == [] and ui.pano_names({"names": {}}) == []
print("test_android_ui (T514): ok")
# end T514

# T515: the peak-names-level step in the sky half before sky-names (it cold-starts the debug build); its check of the level
# changes: the view follows to the level with one layout a change (more only across a finer step); the control's chosen
# segment read from the tags.
assert "peak-names-level" in ui.feature_half("sky") and "peak-names-level" in ui.REBOOT_BEFORE_STEPS and "peak-names-level" not in ui.feature_half("map")
assert ui.feature_half("sky").index("peak-names-level") == ui.feature_half("sky").index("sky-names") - 1
_pc = [{"view": "horizon", "to": "fewer", "level": "fewer", "before": 3, "after": 4, "stepBefore": None, "stepAfter": None},
       {"view": "panorama", "to": "more", "level": "more", "before": 5, "after": 7, "stepBefore": 0.5, "stepAfter": 0.25}]
assert ui.peak_names_level_faults(_pc) == []
_f = ui.peak_names_level_faults([dict(_pc[0], after=5), dict(_pc[1], level="normal", after=5)])
assert len(_f) == 3 and "one per change" in _f[0] and "names.level reads 'normal'" in _f[1] and "5 to 5" in _f[2], _f
_nodes = [{"testTag": "peakNames.fewer"}, {"testTag": "peakNames.normal", "selected": True}, {"testTag": "peakNames.more"}]
assert ui.peak_names_chosen(_nodes) == "Normal" and ui.peak_names_chosen(_nodes[:1]) is None
assert ui.peak_names_chosen([dict(n, selected=True) for n in _nodes]) is None
print("test_android_ui (T515): ok")
# end T515

# T547: the sky-water step in the sky half, before T535's gnss (it cold-starts the debug build); its check of the views' water.
assert ui.feature_half("sky")[-2] == "sky-water" and "sky-water" in ui.REBOOT_BEFORE_STEPS and "sky-water" not in ui.feature_half("map")
assert ui.feature_half("sky")[-1] == "gnss" and "gnss" in ui.REBOOT_BEFORE_STEPS and "gnss" not in ui.feature_half("map")  # T535
_w = [{"label": "a", "want": "drawn", "water": {"spans": 12, "drawn": 4}}, {"label": "b", "want": "off", "water": {"reason": "off", "drawn": 0}}]
assert ui.sky_water_faults(_w) == []
_f = ui.sky_water_faults([dict(_w[0], water={"spans": 3, "drawn": 0}), dict(_w[1], water={"reason": None, "drawn": 2})])
assert len(_f) == 2 and "drawn 0" in _f[0] and "reason None" in _f[1], _f
assert ui.sky_water_value("night", False) == "off" and ui.sky_water_value("horizonSun", True) == "1" and ui.sky_water_value("viewRange", 30) == 30
# T604: on the sea every bearing's water runs from straight down.
_sea = {"label": "s", "want": "feet", "water": {"spans": 720, "drawn": 9, "straightDown": 720, "record": {"bins": 720}}}
assert ui.sky_water_faults([_sea]) == []
_f = ui.sky_water_faults([dict(_sea, water={**_sea["water"], "straightDown": 3}), dict(_sea, water={"spans": 9, "drawn": 4})])
assert len(_f) == 2 and "3 of 720" in _f[0] and "None of None" in _f[1], _f
print("test_android_ui (T547): ok")
# end T547

# T531: the view-location step in the sky half before sky-water (it cold-starts the debug build); its check of a view at a
# chosen point: Satellites off with their reason, Flights on and polled at the place, the line the place alone.
assert "view-location" in ui.feature_half("sky") and "view-location" in ui.REBOOT_BEFORE_STEPS and "view-location" not in ui.feature_half("map")
assert ui.feature_half("sky").index("view-location") == ui.feature_half("sky").index("sky-water") - 1
_vl = {"source": {"kind": "at"}, "layersOff": {"satellites": ui.VL_REASON}, "fix": {"lat": 46.8529, "lon": -121.7604},
       "flights": {"centre": {"lat": 46.9, "lon": -121.8, "radiusNm": 100}, "owners": ["horizon"]}}
assert ui.view_location_faults(_vl, "At Columbia Crest · Flights as of 14:05 UTC-8") == []
assert ui.view_location_faults(_vl, "46.85, -121.76", want_as_of=False) == []
_f = ui.view_location_faults(dict(_vl, layersOff={"satellites": ui.VL_REASON, "flights": "x"}, flights={"centre": {"lat": 46.0, "lon": -121.0}, "owners": []}), "7.6 km NNW of you")
assert len(_f) == 5 and "flights off" in _f[0] and "centre" in _f[1] and "does not ask" in _f[2] and "place alone" in _f[3] and "Flights as of" in _f[4], _f
assert ui.view_location_faults(None, None) == ["no GET /viewlocation answer"]
print("test_android_ui (T531): ok")
# end T531

# T560: --feature-steps refuses a name outside the chosen half (exit 2, naming it) before it asks for a device; a good list
# passes on to that question. Every step is known in its own half and in "all".
assert ui.feature_steps_unknown("", "all") == [] and ui.feature_steps_unknown(",".join(ui.FEATURE_STEPS), "all") == []
assert ui.feature_steps_unknown("sky-names,sky-water", "sky") == [] and ui.feature_steps_unknown("sky-water,sky-wter", "all") == ["sky-wter"]
assert ui.feature_steps_unknown("search,sky-water", "map") == ["sky-water"] and ui.feature_steps_unknown("sky-names, sky-water", "sky") == [" sky-water"]


def _steps_exit(*extra):
    env = {k: v for k, v in os.environ.items() if k != "ANDROID_SERIAL"}  # no device, whatever the caller's shell names
    p = subprocess.run([sys.executable, "-I", os.path.join(here, "android-ui.py"), "features", *extra], capture_output=True, text=True, timeout=120, env=env)
    return p.returncode, p.stderr


_c, _e = _steps_exit("--feature-steps", "sky-wter")
assert _c == 2 and "no step 'sky-wter' in --features-half all" in _e, _e
_c, _e = _steps_exit("--features-half", "map", "--feature-steps=search,sky-water")
assert _c == 2 and "no step 'sky-water' in --features-half map" in _e, _e
_c, _e = _steps_exit("--features-half", "sky", "--feature-steps", "sky-water")
assert _c == 2 and "--serial is required" in _e and "no step" not in _e, _e
print("test_android_ui (T560): ok")
# end T560

# T532: the panorama-height step in the sky half before view-location; the checks of a sweep and a Panorama at a height.
assert "panorama-height" in ui.REBOOT_BEFORE_STEPS and ui.feature_half("sky").index("panorama-height") == ui.feature_half("sky").index("view-location") - 1
assert ui.height_sweep_faults({"altM": 6000, "aloft": True, "bearingsWithoutData": 0}, 6000) == []
assert ui.height_sweep_faults(None, 6000) == ["no sweep at 6000 m"] and len(ui.height_sweep_faults({"altM": None, "aloft": False, "bearingsWithoutData": 3}, 6000)) == 2
_p = {"work": {"height": {"altM": 6000, "aloft": True, "landKm": 200}}, "layersDrawn": [{}], "water": {"record": {"bins": 720}, "reason": None}}
assert ui.panorama_height_faults(_p, 6000) == [] and ui.panorama_height_faults(dict(_p, water={}), 6000, record=False) == []
assert len(ui.panorama_height_faults(dict(_p, water={"reason": "waiting"}, layersDrawn=None), 3000, land_km=60)) == 4
assert ui.PH_LAND.search("At Columbia Crest · 19685 ft above sea level · Land drawn to 37 mi") and not ui.PH_LAND.search("At Columbia Crest")
print("test_android_ui (T532): ok")
# end T532

# T533: the view-height step in the sky half before panorama-height; the check of the height control against its route.
assert "view-height" in ui.REBOOT_BEFORE_STEPS and ui.feature_half("sky").index("view-height") == ui.feature_half("sky").index("panorama-height") - 1
_vh = [{"testTag": f"viewHeight.{k}", "selected": k == "air"} for k in ui.VH_ENTRIES] + [{"testTag": "viewHeightLine", "text": ["That is 7392 m above sea level here."]}]
assert ui.view_height_faults(_vh, {"height": {"entry": "air"}}, "air", ui.re.compile("above sea level here")) == []
_f = ui.view_height_faults(_vh[1:], {"height": {"entry": "msl"}}, "msl", ui.VH_REFUSED)
assert len(_f) == 4 and "no 'Ground' entry" in _f[0] and "line under the control" in _f[-1], _f
assert ui.VH_REFUSED.search("That is not a height. Type a height such as 3000, 3000 m, 9800 ft or FL350. A number alone is in metres.")
assert ui.VH_SUN.match("Now in view, 1.2° below the level, toward SW.") and not ui.VH_SUN.match("Now below the horizon.")
print("test_android_ui (T533): ok")
# end T533

# T541: route-fit on its side: the landed line's box against the card's rectangle.
_fl = {"landed": {"boxPx": [1002, 131, 1401, 653], "inView": True}}
_fe = [{"name": "navigationCard", "rectPx": [154, 273, 1162, 784], "state": "shown"}, {"name": "planningCard", "rectPx": [0, 0, 9, 9], "state": "hidden"}]
assert ui.fit_box_clear(_fl, _fe, "navigationCard") == ["the route's box [1002, 131, 1401, 653] is over navigationCard [154, 273, 1162, 784]"]
assert ui.fit_box_clear({"landed": {"boxPx": [1214, 131, 1613, 653], "inView": True}}, _fe, "navigationCard") == []
assert ui.fit_box_clear(_fl, _fe, "planningCard") == ["no planningCard drawn"] and ui.fit_box_clear({}, _fe, "navigationCard") == ["the fit did not land"]
print("test_android_ui (T541): ok")
# end T541
# T557: a fit that landed clear of the card is still a fault when it is the one of before the plan (what _rf_fit returns at its
# timeout), or when its box is outside its own frame.
_fn = {"via": "plan", "atMs": 5000, "landed": {"boxPx": [1214, 131, 1613, 653], "framePx": [1200, 100, 2300, 1000], "inView": True}}
assert ui.fit_box_clear(_fn, _fe, "navigationCard", 4000) == [] and ui.fit_box_clear(_fn, _fe, "navigationCard", 0) == []
assert ui.fit_box_clear(_fn, _fe, "navigationCard", 5000)[0].startswith("no new fit"), "the previous fit passed for a new one"
assert ui.fit_box_clear({}, _fe, "navigationCard", 0)[0].startswith("no new fit")
for _iv in (False, None):
    _fo = dict(_fn, landed=dict(_fn["landed"], boxPx=[2500, 131, 2900, 653], inView=_iv))
    assert "not inside the fit's frame" in ui.fit_box_clear(_fo, _fe, "navigationCard", 4000)[0], _iv
print("test_android_ui (T557, route-fit): ok")


# T557: `survived` read no track while the list held it (v0.1.59-alpha's draft check). The list opened late on a busy guest, so
# tracks_bar sent Back to close it, and the next dump was taken while it went: its title and count chips, the bar's chips under
# it, and no row. _GOING is such a dump of an emulator run (2026-12-22), the map's texts left out.
_BAR = ["Hide", "Waypoint", "Tracks", "Help: Recording tracks", "Record", "On foot"]
_HEAD = ["Tracks and routes", "Help: Tracks and routes", "Close", "Import", "Select", "More actions"]
_CHIPS = ["All · 2", "Tracks · 1", "Routes · 1", "Summits · 0", "Sort", "Newest", "Name", "Length", "Keep a folder",
          "A GPX copy of every track and route, in a folder you pick", "Help: Keep a folder"]
_ROWS = ["Track 2026-12-22 13:16", "On foot · Dec 22 · 0 m", "Shown", "Skyline Trailhead to Panorama Point", "Hike route · Dec 22 · 2.95 km", "Shown"]
_OPEN, _GOING = _BAR + _HEAD + _CHIPS + _ROWS, _BAR + _HEAD + _CHIPS
_NONE = _BAR + _HEAD + ["All · 0", "Tracks · 0", "Routes · 0", "Summits · 0", "No tracks or routes yet."]


class _LateList:
    """The dumps in order (the last one again when they run out); a tap or Back moves nothing: the script says what is drawn."""
    find, texts, wait_for = ui.firstrun.Device.find, ui.firstrun.Device.texts, ui.firstrun.Device.wait_for

    def __init__(self, *dumps):
        self.dumps, self.did = list(dumps), []

    def nodes(self):
        texts = self.dumps.pop(0) if len(self.dumps) > 1 else self.dumps[0]
        return [{"text": t, "desc": "", "cls": "", "pkg": ui.PACKAGE, "bounds": [0, 10 * i, 100, 10 * i + 9]} for i, t in enumerate(texts)]

    def tap(self, n):
        self.did.append(n["text"])

    def shell(self, *a, **k):
        self.did.append(a[-1])
        return ""

    def close_other_anr(self, nodes):
        return False


ui.time.sleep, _slept = (lambda s: None), ui.time.sleep
try:
    # The red's order: the bar, the list found late and closed, its last moment, the bar, then the list opened again.
    _d = _LateList(_BAR, _OPEN, _GOING, _BAR, _OPEN)
    assert ui.track_rows(_d) == [("Track 2026-12-22 13:16", "On foot · Dec 22 · 0 m")] and _d.did == ["KEYCODE_BACK", "Tracks"], _d.did
    # The list still up after the Back: closed once more, never read as the bar.
    _d = _LateList(_OPEN, _OPEN, _OPEN, _BAR)
    assert not _d.find(ui.TRACKS_SCREEN, ui.tracks_bar(_d)) and _d.did == ["KEYCODE_BACK"] * 2, _d.did
    # A dump of the list half drawn is read again; one that stays so is given as it is, so the step fails on what it saw.
    assert len(ui.track_rows(_LateList(_GOING, _OPEN))) == 1 and ui.track_rows(_LateList(_GOING)) == []
    # A lost track is not waited for: the list counts it out itself, one dump, no rows.
    _d = _LateList(_NONE, _OPEN)
    assert ui.track_rows(_d) == [] and len(_d.dumps) == 1
finally:
    ui.time.sleep = _slept
assert ui.list_torn(_GOING) and not ui.list_torn(_OPEN) and not ui.list_torn(_NONE) and not ui.list_torn(_BAR)
assert not ui.list_torn(_BAR + _HEAD + ["All · 1", "Tracks · 0", "Routes · 1", "No tracks yet. Record one with the track bar, or import a GPX file."])
assert ui.list_counts(_GOING) == ["All · 2", "Tracks · 1", "Routes · 1", "Summits · 0"]
print("test_android_ui (T557, the list's rows): ok")
# end T557

# T534: the sky-first-second step before view-height; the first frames in short and what none may show.
_sky = ui.feature_half("sky")
assert _sky.index("sky-first-second") + 1 == _sky.index("view-height") and "sky-first-second" in ui.REBOOT_BEFORE_STEPS
_ff = [{"ms": 20, "land": True, "fromM": 3654, "waterSpans": 1, "namesFromM": 3654}, {"ms": 1100, "land": True, "fromM": 3654, "waterSpans": 1}, {"ms": 2100, "land": True, "fromM": 0, "waterSpans": 0}]
assert ui.first_second_brief(_ff) == {"frames": 3, "firstMs": 20, "firstFromM": 3654, "firstWaterSpans": 1, "namesFromM": 3654, "oldUntilMs": 1100, "replaced": True}
_none = {"ms": 9, "land": False, "fromM": None, "waterSpans": 0, "namesFromM": None}
_own = {"ms": 2100, "land": True, "fromM": 0, "waterSpans": 9, "namesFromM": 0}
assert ui.first_second_brief([_none])["oldUntilMs"] is None and ui.first_second_brief([])["frames"] == 0
assert ui.first_second_faults("up", "horizon", _ff) == ["up: opened after a move, land swept 3654 m away drawn", "up: opened after a move, names read 3654 m away drawn"]
assert ui.first_second_faults("up", "horizon", [_none, _own]) == []  # empty, then the right land
assert ui.first_second_faults("down", "horizon", [_none, {**_own, "namesFromM": 15941}]) == ["down: opened after a move, names read 15941 m away drawn"]
assert len(ui.first_second_faults("up", "horizon", [])) == 1
assert ui.first_second_faults("return", "horizon", [_none, _own], opened=(3, 4)) == []
assert ui.first_second_faults("return", "horizon", [_own], opened=(3, 3)) == ["return: not taken for an opening"]  # an earlier opening's frames
assert len(ui.first_second_faults("up", "horizon", [{**_none, "waterSpans": 4}])) == 1
_stand = {**_own, "fromM": 3654, "namesFromM": 3654}
assert ui.first_second_faults("up-open", "horizon", [_own, _stand], True) == []  # open and moving: the stand-in
assert ui.first_second_faults("up-open", "horizon", [_own, _none], True) == ["up-open: blank while open and moving"]
assert ui.first_second_faults("up-open", "horizon", [_none, _own], True) == ["up-open: opened where it was, its own land not in the first frame"]
assert ui.first_second_faults("down-beyond-open", "horizon", [_own, _none], True, stands=False) == []
assert ui.first_second_faults("down-beyond-open", "horizon", [_own, {**_own, "fromM": 74890}], True, stands=False) == ["down-beyond-open: land swept 74890 m away drawn, past 50000 m"]
print("test_android_ui (T534): ok")
# end T534

# T572b: an area the published build downloaded, across the upgrade.
_kept = {"lost": 0, "changed": 0, "examples": [], "loose": 30, "blocks": 900, "both": 0}
assert ui.moved_area_problems(930, _kept, ["Your areas", "Around here, 25 December", "12 MB"], ["Your areas", "Around here, 25 December", "11 MB"]) == []
for _more, _rows, _before, _says in (({"lost": 1}, [], 930, "1 tiles gone"), ({"changed": 2}, [], 930, "2 with other bytes"), ({"both": 80}, [], 930, "110 loose"),
                                     ({"blocks": 100}, [], 930, "100 of 930"), ({}, ["Your areas"], 930, "lost lines: ['Your areas']"), ({}, ["90 MB"], 930, "lost lines: ['90 MB']"), ({}, [], 40, "no area")):
    _got = ui.moved_area_problems(_before, {**_kept, **_more}, _rows, [])
    assert len(_got) == 1 and _says in _got[0], (_says, _got)
# A size may be a little off, no more, and any other figure not at all; and a step that did not run is no ok, stops nothing after it and turns nothing red.
for _after, _bad in (("91 MB", 0), ("Downloading 90 MB", 1), ("70 MB", 1)):
    assert len(ui.moved_area_problems(930, _kept, ["90 MB"], [_after])) == _bad, _after
for _was, _now, _bad in (("100% on this phone", "91% on this phone", 1), ("930 tiles", "929 tiles", 1), ("930 tiles, 90 MB", "930 tiles, 88 MB", 0), ("930 tiles, 90 MB", "929 tiles, 90 MB", 1),
                         ("25 December", "24 December", 1), ("1.5 GB", "1.4 GB", 0), ("1.5 GB", "1.1 GB", 1), ("1.0 GB", "1020 MB", 0), ("900 kB", "1.2 MB", 0)):
    assert len(ui.moved_area_problems(930, _kept, [_was], [_now])) == _bad, (_was, _now)
# The map behind the sheet is another one after the upgrade. "Saved" may go only where the opened row says that all is here, and the area's size is held to
# what the phone has of it, 5 % either way; any other line lost is a red by its name.
_opened = "113 MB downloaded (about 65 MB planned) \u00b7 100% on this phone"
assert ui.told_bytes(["Zooms z8-15", _opened]) == ("113 MB", 113 * (1 << 20), True)
assert ui.told_bytes(["31 MB downloaded (about 65 MB planned) \u00b7 70% on this phone"])[2] is False and ui.told_bytes(["26 MB"]) == (None, None, False)
_sheet = ["Scale 2 mi", "Download this area", "Your areas", "Around here Dec 27, 2026", "Saved", "\u25b8", "Full detail \u00b7", "56 MB", "Off", "Downloaded by the app",
          "Roads for long routes", "Saved", "\u25b8", "26 MB", "World overview (built in)"]
_after = ["Scale 0.2 mi", "Your areas", "Around here Dec 27, 2026", "\u25b8", "Full detail \u00b7", "113 MB", "Off", "Downloaded by the app",
          "Roads for long routes", "\u25b8", "26 MB", "World overview (built in)", "\u25b8", "1.7 MB"]
assert ui.row_size(ui.sheet_rows(_sheet)) == "56 MB" and ui.row_size(_after) == "113 MB" and ui.row_size(["Your areas", "26 MB"]) is None
_sizes = {"was": "56 MB", "row": "113 MB", "says": "113 MB", "bytes": 113 * (1 << 20), "held": 118_900_000, "whole": True}
assert ui.moved_area_problems(930, _kept, _sheet, _after, _sizes) == []
for _change, _rows, _says in (({"says": "75 MB", "row": "75 MB", "bytes": 75 * (1 << 20)}, ["75 MB" if t == "113 MB" else t for t in _after], "says 75 MB, the phone holds 113 MB"), ({"whole": False}, _after, "100% on this phone"),
                              ({}, [t for t in _after if t != "Roads for long routes"], "lost lines: ['Roads for long routes']"), ({"says": None, "bytes": None}, _after, "gives no size"),
                              ({"row": "75 MB"}, ["75 MB" if t == "113 MB" else t for t in _after], "says 75 MB closed and 113 MB opened")):
    _got = ui.moved_area_problems(930, _kept, _sheet, _rows, {**_sizes, **_change})
    assert _got and any(_says in g for g in _got) and len(_got) == 1, (_says, _got)
# T616: the heading's size, written with a no-break space, is held as any other: a little off is right, more is a red by its line, smaller or larger.
_total = lambda rows, mb: [f"Downloaded by the app \u00b7 {mb}\u00a0MB" if t == "Downloaded by the app" else t for t in rows]
for _mb, _bad in ((28, 0), (30, 0), (26, 0), (20, 1), (40, 1)):
    _got = ui.moved_area_problems(930, _kept, _total(_sheet, 28), _total(_after, _mb), _sizes)
    assert len(_got) == _bad and all("lost lines: ['Downloaded by the app" in g for g in _got), (_mb, _got)
# Each row is held to itself: "Saved" may go when nothing stands in its place, another state there is red by name, in the roads' row as in the area's.
_put = lambda rows, name, *more: [u for t in rows for u in ((t, *more) if t.startswith(name) else (t,))]
for _name in ("Roads", "Around here"):
    _got = ui.moved_area_problems(930, _kept, _sheet, _put(_after, _name, "Not finished"), _sizes)
    assert len(_got) == 1 and _name in _got[0] and "says 'Not finished' where it said 'Saved'" in _got[0], _got
    assert ui.moved_area_problems(930, _kept, _sheet, _put(_after, _name, "Saved"), _sizes) == []
_got = ui.moved_area_problems(930, _kept, _put(_sheet, "World", "\u25b8"), _put(_after, "World", "Waiting"), _sizes)
assert len(_got) == 1 and "World overview (built in)" in _got[0] and "'Waiting', and said nothing before" in _got[0], _got
# Only the area's own row may have another size: a roads row of the area's old size keeps it, or is red.
_same = ["56 MB" if t == "26 MB" else t for t in _sheet]
assert ui.moved_area_problems(930, _kept, _same, ["56 MB" if t == "26 MB" else t for t in _after], _sizes) == []
for _rows in ([t for t in _after if t != "26 MB"], _after):
    _got = ui.moved_area_problems(930, _kept, _same, _rows, _sizes)
    assert len(_got) == 1 and "lost lines: ['56 MB']" in _got[0], _got
assert ui.area_bytes({"h/dem@v/13/1/2.png": 5, "h/osm@v/7/1/2.pbf": 100, "h/osm@v/14/1/2.pbf": 7, "h/contours@v/9/1/2.pbf": 100},
                     {"dem/k/13-1-2_15_15_1.dyb1": 11, "osm/k/7-1-2_7_0_1.dyb1": 100, "osm/k/11-1-2_14_0_1.dyb1": 13, "staging/dem/x/y.dyb1": 100},
                     {("dem", 13): [(2, 0, 1)], ("osm", 14): [(2, 1, 1)]}) == 36
# T587: of the loose tiles only the area's own count, by its manifest: a tile beside it, of another zoom or of another route is the map's.
assert ui.area_bytes({"h/dem@v/8/40/90.png": 5, "h/dem@v/8/42/90.png": 100, "h/dem@v/8/41/91.png": 100, "h/dem@v/9/41/90.png": 100, "h/osm@v/8/41/90.pbf": 100}, {},
                     {("dem", 8): [(90, 40, 41)]}) == 5
_run = ui.Run()
with contextlib.redirect_stderr(io.StringIO()) as _err:
    assert _run.step("survived", lambda: {"ok": True}) and _run.step("area-previous", lambda: {"ok": None, "skipped": "no --server"})
_rep = _run.report()
assert _rep["ok"] and _rep["steps"][1]["ok"] is None and "area-previous: skipped: no --server" in _err.getvalue(), (_rep, _err.getvalue())
print("test_android_ui (T572b): ok")
# end T572b

# T573b: the previous release is not installed where the phone can find the public map's host; it finds none while that release is there, and
# again once the new build is, or the release is stopped at the part's end.
_did = []


class _Names:
    found = None

    def off(self):
        if _public:
            raise RuntimeError("the older app was not started: the phone can find the public map's host")
        self.found = {}
        _did.append("off")

    def back(self):
        self.found = None
        _did.append("back")


class _Phone:
    exe, serial, out = "adb", "emulator-1", tempfile.gettempdir()

    def adb(self, *a, **k):
        _did.append("new" if a[-1] == "new.apk" else a[0])
        return "Success"

    def shell(self, *a, **k):
        _did.append(a[1])


_real = {k: getattr(ui, k) for k in ("device", "Run", "default_apk", "release_with_pack", "install", "version_of", "map_settled", "open_map", "alive_and_clean", "upgraded_area", "upgraded_packs")}
_real_names, _apk = ui.debug.NamesOff, os.path.abspath(ui.__file__)
_args = type("A", (), {"prev_apk": _apk, "apk": "new.apk", "server": "http://10.0.2.2:1", "no_skips": False})
try:
    ui.device, ui.Run, ui.debug.NamesOff = lambda a, b: _Phone(), lambda dev, **k: _RunOf(), lambda exe, serial: _Names()
    _RunOf = type("_RunOf", (_real["Run"],), {})
    ui.release_with_pack = lambda *a, **k: _did.append("previous")
    ui.version_of, ui.map_settled, ui.open_map, ui.alive_and_clean = lambda d: (1, "x"), lambda *a: {"ok": False, "error": "x"}, lambda *a, **k: None, lambda d: {"ok": True}
    ui.upgraded_area = ui.upgraded_packs = lambda *a: []
    with contextlib.redirect_stderr(io.StringIO()):
        for _public, _want in ((True, []), (False, ["off", "previous", "uninstall", "back"])):
            _did.clear()
            _rep = ui.part_upgrade(_args)
            assert _did == ["get", "put", *_want, "delete"] and _rep["steps"][0]["ok"] is False, (_public, _did)  # T587b: the heads-up notices, off and put back
            assert ("the older app was not started" in _rep["steps"][0]["error"]) == _public, _rep["steps"][0]
        ui.upgraded_area, _public = _real["upgraded_area"], True
        ui.install = lambda d, apk, **k: _did.append("previous")
        _su, ui.has_su = ui.has_su, lambda d: True
        _did.clear()
        try:
            dict(ui.upgraded_area(_Phone(), _args, "new.apk", _Names()))["area-previous"]()
            raise AssertionError("the previous release was started")
        except RuntimeError as _e:
            assert "the older app was not started" in str(_e) and not _did, (_e, _did)
            # T616: the step before left the app stopped: the last one starts it, and then looks whether it runs.
            _did.clear()
            _sleep, ui.time.sleep = ui.time.sleep, lambda s: None
            ui.open_map, ui.alive_and_clean = lambda *a, cold=False: _did.append("cold start" if cold else "start"), lambda d: {"ok": _did == ["cold start"]}
            try:
                assert dict(ui.upgraded_area(_Phone(), _args, "new.apk", _Names()))["area-alive"]() == {"ok": True}, _did
            finally:
                ui.time.sleep = _sleep
        finally:
            ui.has_su = _su
finally:
    ui.debug.NamesOff = _real_names
    for _k, _v in _real.items():
        setattr(ui, _k, _v)
print("test_android_ui (T573b): ok")

# T587: a map file's tiles as this PC reads them, the block store's as the format says, and what the way from the one to the other may not do.
import gzip as _gzip, io as _io, struct as _struct, tarfile as _tarfile
_ap = ui._load("areas_part", "areas-part.py")
with tempfile.TemporaryDirectory() as _d:
    _tiles = {(8, 41, 90): _gzip.compress(b"a"), (11, 331, 722): _gzip.compress(b"b"), (12, 662, 1444): _gzip.compress(b"")}
    _ap.write_map(os.path.join(_d, "m.pmtiles"), _tiles, {"name": "m"}, "mvt", [-122, 46, -121, 47])
    _made = ui.map_file_tiles(os.path.join(_d, "m.pmtiles"))
    assert _made == {_ap.standin.tile_id(*k): ui.tile_hash(v) for k, v in _tiles.items()} and len(_made) == 3
    _heads = ui.map_file_head(os.path.join(_d, "m.pmtiles"))
    assert _heads[1]["name"] == "m"
    _head = {"header": _heads[0], "metadata": json.dumps(_heads[1]), "attribution": ""}
    assert set(ui.raw_tiles(os.path.join(_d, "m.pmtiles"), {_ap.standin.tile_id(8, 41, 90)}).values()) == {_tiles[8, 41, 90]}


def _trunk(owner, tiles):
    """A trunk file as docs/reference/block-format.md has it, without the page table and the checksums."""
    record = json.dumps({"dataset": "d", "origin": "file", "owner": owner}).encode()
    body, index, at = b"", b"", 64 + len(record)
    for t, b in tiles:
        index += _struct.pack(">QQIIB", t, at + len(body), len(b), 0, 1).ljust(48, b"\0")
        body += b
    head = b"DYBK" + _struct.pack(">IBBBBIIHHQQIIQII", 1, 2, 1, 0, 255, 0, 0, 0, 48, 0, at + len(body) + len(index), len(tiles), len(record), at + len(body), 0, 0)
    return head + record + body + index


_out = _io.BytesIO()
with _tarfile.open(fileobj=_out, mode="w") as _t:
    _b = _trunk("a1", [(_ap.standin.tile_id(*k), v) for k, v in _tiles.items()] + [(2 ** 63 - 2, b"head"), (2 ** 63 - 1, b"meta")])
    _m = _tarfile.TarInfo("no_backup/blocks/osm/d/trunk_1_2.dyt1")
    _m.size = len(_b)
    _t.addfile(_m, _io.BytesIO(_b))
_stored = ui.stored_file_tiles(_out.getvalue(), _ap)
assert _stored == {("a1", "osm"): _made}, _stored
_note = lambda copy, **k: {"id": "a1", "box": [-122, 46, -121, 47], "archives": [{"copy": f"/x/packs/{copy}", "layer": "osm", "gone": True, "stays": None, "first": {"start": "s1"},
                                                                                  "second": {"start": "s2"}, **_head, **k}]}
_cut = {**_note("cut-outdoors.pmtiles", gone=False, stays="damaged"), "id": "a2"}
_good = ({"m-outdoors.pmtiles": _made}, [_note("m-outdoors.pmtiles"), _cut], _stored, {"cut-outdoors.pmtiles": 1}, "cut-outdoors.pmtiles", {"m-outdoors.pmtiles": _heads})
assert ui.moved_packs_problems(*_good) == []
_one = next(iter(_made))
for _i, _v, _says in ((1, [_cut], "no area"), (2, {}, "3 of 3 tiles gone"), (2, {("a1", "osm"): {**_made, _one: "x"}}, "0 of 3 tiles gone, 1 other"), (3, {}, "the truncated file is gone"),
                      (3, {"cut-outdoors.pmtiles": 1, "m-outdoors.pmtiles": 1}, "still there"), (1, [_note("m-outdoors.pmtiles")], "does not know"),
                      (1, [_note("m-outdoors.pmtiles", second={"start": "s1"}), _cut], "of one start"), (1, [_note("m-outdoors.pmtiles", attribution="another"), _cut], "attribution"),
                      (1, [{**_note("m-outdoors.pmtiles"), "box": [-122, 46, -121.5, 47]}, _cut], "bounds")):
    _got = ui.moved_packs_problems(*[_v if _k == _i else _w for _k, _w in enumerate(_good)])
    assert len(_got) == 1 and _says in _got[0], (_says, _got)
_more = ui.moved_packs_problems(_good[0], _good[1], {("a1", "osm"): {**_made, 5: "x"}}, *_good[3:])
assert len(_more) == 1 and "1 tiles that the file did not have" in _more[0], _more
# T587b: the files' own ground, the search box's rows, and what may differ after the update.
assert all(ui.tile_of_id(_ap.standin.tile_id(*_k)) == _k for _k in ((0, 0, 0), (1, 1, 0), (8, 41, 90), (11, 331, 722), (14, 2650, 5777)))
with tempfile.TemporaryDirectory() as _d:
    _src, _own = os.path.join(_d, "s.pmtiles"), os.path.join(_d, "o.pmtiles")
    _ap.write_map(_src, {**_tiles, (10, 165, 361): _gzip.compress(b"d"), (11, 330, 722): _gzip.compress(b"e"), (12, 660, 1445): _gzip.compress(b"f")}, {"name": "s"}, "mvt", [-121.95, 46.68, -121.45, 46.98])
    ui.file_of_ground(_src, _own, lambda x, y: x == 330, _ap)
    assert {ui.tile_of_id(t) for t in ui.map_file_tiles(_own)} == {(8, 41, 90), (10, 165, 361), (11, 330, 722), (12, 660, 1445)} and ui.map_file_head(_own)[1] == {"name": "s"}
    _box = [v / 1e7 for v in _struct.unpack("<4i", bytes.fromhex(ui.map_file_head(_own)[0])[102:118])]
    assert _box[0] == -121.95 and abs(_box[2] - (331 / 2048 * 360 - 180)) < 1e-6 and _box[1] == 46.68, _box
_rows = ui.search_rows(["Search places", "Dege Peak", "Peak  \u00b7  7008 ft  \u00b7  11 mi  \u00b7  older", "Lost Lake", "Lake  \u00b7  0.4 mi", "\u00a9 a \u00b7 b"])
assert _rows == [["Dege Peak", "Peak, 7008 ft, 11 mi", "older"], ["Lost Lake", "Lake, 0.4 mi", None]], _rows
_was = {"Dege Peak from 1": _rows[:1], "Lake from 1": _rows, "Qzzyx from 1": []}
_off = {**_was, "Lake from 1": [_rows[0], [*_rows[1][:2], "off"]]}
assert ui.search_problems(_was, _was) == ui.search_problems(_was, _off) == ui.search_unfound(_was) == []
for _now, _says in (({**_was, "Lake from 1": _rows[::-1]}, "finds"), ({**_was, "Lake from 1": []}, "finds"), ({"Lake from 1": _rows, "Qzzyx from 1": []}, "finds None"),
                    ({**_was, "Dege Peak from 1": [[*_rows[0][:2], "paths"]]}, "other maps"), ({**_was, "Dege Peak from 1": [["Dege Peak", "Peak, 7008 ft, 12 mi", "older"]]}, "finds")):
    _got = ui.search_problems(_was, _now)
    assert len(_got) == 1 and _says in _got[0], (_says, _got)
assert len(ui.search_unfound({"Dege Peak from 1": [[*_rows[0][:2], "paths"]], "Lake from 1": [], "Qzzyx from 1": _rows})) == 3
_packs = [n for n, _ in ui.upgraded_packs(types.SimpleNamespace(out="."), types.SimpleNamespace(dem="d"), "n", None)]
assert ui.kill_moment(False, False, 40, []) == "unpacking"
assert ui.kill_moment(False, True, 90, ["rainier, dem: 664 of 664 tiles"]) == "after the unpacking"
assert ui.kill_moment(False, False, 0, []) == "before any work was done"
assert ui.kill_moment(False, False, 0, ["a, osm: its copy went"]) == "a second account or a delete"
assert ui.kill_moment(True, True, 0, ["waits at the step delete, as files-pause says"]) == "held at the delete"
assert ui.kills_problems([{"afterS": 1, "in": "held at the delete"}, {"afterS": 2, "in": "unpacking"}]) == []
assert "no kill fell" in ui.kills_problems([{"afterS": 1, "in": "after the unpacking"}, {"afterS": 2, "in": "held at the delete"}])[0] and ui.kills_problems([])


def filled(clears, room=80 << 10, start=4_000_000, limit=600):
    """T635: fill_steady over a phone on which Android clears caches: {second: kB it frees then}. (its answer, what is free after it, the fills)."""
    now, free, fills, due = [0.0], [start], [], dict(clears)

    def nap(s):
        now[0] += s
        for t in [t for t in due if t <= now[0]]:
            free[0] += due.pop(t)

    def fill(kb):
        fills.append(kb)
        free[0] -= kb
    return ui.fill_steady(lambda: free[0], fill, room, limit=limit, clock=lambda: now[0], nap=nap), free[0], fills


r, free, fills = filled({})
assert r["steady"] and free == 80 << 10 and len(fills) == 1 and r["seconds"] >= 60, r
r, free, fills = filled({55: 40_000, 62: 151_100, 121: 90_000})  # wave 62's sweep: 151 MB came free after the last of six looks in a minute
assert r["steady"] and r["leftKb"] == free == 80 << 10 and len(fills) == 4, (r, free, fills)
r, free, fills = filled({t: 50_000 for t in range(5, 900, 30)})
assert not r["steady"], "a phone that never comes to rest is said to be so"
assert set(ui.PACK_REBOOTS) < set(_packs) and _packs.index("packs-rebuilt") == _packs.index("packs-gone") + 1, _packs
_acc = {"a": (5, None), "b": (6, 7), "c": (None, None)}
assert ui.held_problems(["a", "b"], _acc, {"a": 1, "b": 1}, {"a": 1, "b": 1}) == []
assert ui.held_problems(["a", "c", "d"], _acc, {"a": 1, "c": 1, "d": 1}, {"c": 1, "d": 1}) == ["c: not unpacked before the look", "d: not unpacked before the look", "a: its file was not there after the look"]
_idx, _new, _built = {"files/search/shards/8-1-1-search.idx": (9, 100, "h")}, {"files/search/shards/8-1-1-search.idx": (9, 160, "h")}, ["built the search shard 8-1-1"]
assert ui.anew_problems({"cut": 1}, "cut", _idx, {}, 150, _new, _built) == []
for _a, _says in ((({"cut": 1, "a": 1}, "cut", _idx, {}, 150, _new, _built), "still"), (({}, "cut", _idx, _idx, 150, _new, _built), "taken away"), (({}, "cut", {}, {}, 150, {}, _built), "taken away"),
                  (({}, "cut", _idx, {}, 150, _idx, _built), "not built after"), (({}, "cut", _idx, {}, 150, {}, _built), "not built after"), (({}, "cut", _idx, {}, 150, _new, []), "did not log")):
    _got = ui.anew_problems(*_a)
    assert len(_got) == 1 and _says in _got[0], (_says, _got)
assert ui.packs_unlooked(_good[1], _good[4], True, []) == []
assert [_s[:20] for _s in ui.packs_unlooked([_note("m-outdoors.pmtiles", metadata=None), _note("cut-outdoors.pmtiles", metadata=None)], _good[4], False, None)] == [
    "the previous release", "the requests were no", "no metadata in the n"]
for _strict in (False, True):
    _run = ui.Run()
    _run.no_skips = _strict
    with contextlib.redirect_stderr(io.StringIO()):
        assert _run.step("whole", lambda: {"ok": None, "skipped": "no su"}, shot=False) is not _strict
        _run.step("fault", lambda: {"ok": False, "error": "a tile", "skipped": "in part: x"}, shot=False)
        assert _run.step("fine", lambda: {"ok": True}, shot=False)
    assert [bool(_s["ok"]) for _s in _run.steps] == [False, False, True] and ("skipped" in _run.steps[0]) is not _strict
    assert (_run.steps[1]["error"] == "a tile; not looked at: in part: x") is _strict
_status = [("GET", "/packs"), ("GET", "/dem/11/331/722.png")]
assert ui.asked_problems(_status, _status * 9) == []
assert ui.asked_problems(_status, [("GET", f"/dem/12/{_i}/722.png") for _i in range(ui.PACK_ASKS)]) == []
assert ui.lines_problems(0.05, 0.045) == [] and ui.lines_problems(0.05, 0.01) and ui.lines_problems(0.05, None) and ui.lines_problems(None, 0.05)
assert ui.asked_problems([("POST", "/area")], [("POST", "/area")]) == []  # a kept trip's map, planned by the older build as well
for _more, _says in (([("GET", f"/dem@u1/12/{_i}/722.png") for _i in range(ui.PACK_ASKS + 1)], "101 tiles"), ([("POST", "/build")], "to make"), ([("GET", "/out/x-dem.pmtiles")], "map files")):
    _got = ui.asked_problems(_status, _status + _more)
    assert len(_got) == 1 and _says in _got[0], _got
_front = ui.AskCount("http://10.0.2.2:1/", lambda front, method, path, body, headers: (200, f"{front}{path}".encode(), {"Content-Type": "text/plain"}))
_at = _front.url.replace("10.0.2.2", "127.0.0.1")
assert urllib.request.urlopen(_at + "/packs?x=1").read() == b"http://127.0.0.1:1/packs?x=1"
for _k in ({"url": _at + "/osm/12/1/2.mvt"}, {"url": _at + "/build", "data": b"x"}):
    try:
        raise AssertionError(urllib.request.urlopen(urllib.request.Request(**_k)).read())
    except urllib.error.HTTPError as _e:
        assert _e.code == 404
assert _front.take() == [("GET", "/packs"), ("GET", "/osm/12/1/2.mvt"), ("POST", "/build")] and _front.take() == []
_front.server.shutdown()
_front.server.server_close()
# The switch "Use on this phone" may go from the rows of maps that are areas now, and from no other row.
_list = ["Offline maps", "rainier", "\u25b8", "Full detail \u00b7", "104 MB", "Saved", *sorted(ui.SWITCH_WORDS, reverse=True), "hood", "Saved", "\u25b8", "Full detail \u00b7", "9 MB"]
_lay = lambda copy, name="rainier": {"name": name, "archives": [{"copy": copy}]}
assert ui.area_names([_lay("/x/packs/rainier-dem.pmtiles", "Rainier")]) == {"rainier", "Rainier"} and ui.area_names([_lay("rainier-dem.pmtiles")]) == set()
assert ui.switches_gone(_list, {"rainier"}) == ui.SWITCH_WORDS and ui.switches_gone(_list, {"hood"}) == ui.switches_gone(_list, set()) == set()
assert ui.switches_gone(_list + sorted(ui.SWITCH_WORDS), {"rainier"}) == set() and ui.switches_gone(_list + sorted(ui.SWITCH_WORDS), {"rainier", "hood"}) == ui.SWITCH_WORDS
# A red step that others need leaves them named as not run; another red one hides nothing.
for _needed, _stops, _want in (({"a"}, {}, [None, True, True]), (set(), {}, [None, None, None]), (set(), {"stops": True}, [None, True, True])):
    _run = ui.Run()
    with contextlib.redirect_stderr(io.StringIO()):
        _run.group([("a", lambda: {"ok": False, "error": "x", **_stops}), ("b", dict), ("c", dict)], _needed)
    assert [_s.get("notRun") for _s in _run.steps] == _want and [_s["step"] for _s in _run.steps] == ["a", "b", "c"] and not _run.report()["ok"], _run.steps
_acct = {"start": "s", "at": 7}
_row = lambda stored: ui.packs_table({"m-outdoors.pmtiles": _made}, {"m-outdoors.pmtiles": "f0"}, [_note("m-outdoors.pmtiles", bytes=9, dataset="f0", first=_acct, second=_acct, pieces=1, lost=0)],
                                     {("a1", "osm"): stored}, {})["m-outdoors.pmtiles"]
assert (_row(_made)["tiles"], _row(_made)["same"], _row(_made)["fileThere"], _row(_made)["secondAt"]) == (3, 3, False, 7) and _row({**_made, _one: "x"})["same"] == 2
print("test_android_ui (T587): ok")
# end T587
# end T573b
