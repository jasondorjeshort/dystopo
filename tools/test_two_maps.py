"""T339: the two-maps fixture and its sweep part, offline (no device, no build).  Run: python -I tools/test_two_maps.py"""
import importlib.util
import json
import os
import shutil
import tempfile

here = os.path.dirname(os.path.abspath(__file__))


def load(name, file):
    spec = importlib.util.spec_from_file_location(name, os.path.join(here, file))
    m = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(m)
    return m


fx = load("two_maps_fixture", "two-maps-fixture.py")
part = load("two_maps_part", "two-maps-part.py")

# The recipe: public Rainier only, the fine map inside the wide one, both from z8, the wide one coarser.
with open(os.path.join(os.path.dirname(here), "areas.json"), encoding="utf-8") as fh:
    areas = json.load(fh)["areas"]
w, s, e, n = areas["rainier"]["bbox"]
wide, fine = fx.MAPS
assert wide["name"] == "rainier-wide" and fine["name"] == "rainier-fine"
assert wide["bbox"][0] <= fine["bbox"][0] and wide["bbox"][1] <= fine["bbox"][1] and fine["bbox"][2] <= wide["bbox"][2] and fine["bbox"][3] <= wide["bbox"][3], "the fine map lies inside the wide one"
assert wide["bbox"][0] <= w and wide["bbox"][2] >= e and wide["bbox"][1] <= s and wide["bbox"][3] >= n, "the wide map holds the rainier area"
assert wide["dem"][1] < fine["dem"][1] and wide["vector"][1] <= fine["vector"][1], "the wide map is the coarse one"
assert wide["dem"][0] == fine["dem"][0] == wide["vector"][0] == fine["vector"][0] == 8, "both start at z8, as the phone's downloads"

# The four places: each one inside exactly the maps it says, and one of each kind.
assert [p["id"] for p in fx.PLACES] == ["inside-both", "wide-only", "outside", "fine-edge"]
for p in fx.PLACES:
    got = [m["name"] for m in fx.MAPS if fx.inside(p, m)]
    assert got == p["inside"], (p["id"], got)
outside = fx.PLACES[2]
for m in fx.MAPS:  # outside both maps' tiles at every zoom, the coarsest (z8) included
    assert not any(fx.tiles_hold(outside, m, z) for z in range(m["dem"][0], m["dem"][1] + 1)), m["name"]
assert fx.tiles_hold(fx.PLACES[1], fine, 8) and not fx.tiles_hold(fx.PLACES[1], fine, 10), "wide-only is in the fine map's z8 tile only"
w8, s8, e8, n8 = fx.tile_bounds(8, 41, 90)
assert round(s8, 2) == 46.07 and round(n8, 2) == 47.04 and w8 < -121.95 and e8 > -121.45, (w8, s8, e8, n8)
edge = fx.PLACES[3]
assert edge["lat"] - fine["bbox"][1] < 0.005, "the edge place is within about 500 m of the fine map's edge"

# The build commands: devtool tiles for the DEM, tilebuild for the vector map, into the folder given.
cmds = fx.commands(fine, "out/two-maps")
assert cmds["dem"][0] == ":devtool:run" and "--pmtiles out/two-maps/rainier-fine-dem.pmtiles" in cmds["dem"][1], cmds
assert "--min-zoom 8 --max-zoom 14" in cmds["dem"][1] and "--bbox=-121.82,46.8,-121.68,46.9" in cmds["dem"][1], cmds
assert cmds["vector"][0] == ":tilebuild:run" and "--profile outdoors" in cmds["vector"][1] and cmds["vector"][1].endswith("--out out/two-maps/rainier-fine-outdoors.pmtiles"), cmds
assert fx.EXTRACT in cmds["vector"][1]

# Built once: a folder with every archive and the same recipe needs nothing; another recipe or a missing file rebuilds.
names = [nm for m in fx.MAPS for nm in fx.files_of(m).values()]
tmp = tempfile.mkdtemp(prefix="two-maps-test-")
try:
    assert fx.missing(tmp) == names, "an empty folder needs everything"
    for nm in names:
        with open(os.path.join(tmp, nm), "wb") as fh:
            fh.write(b"x")
    assert fx.missing(tmp) == names, "no fixture.json: the archives are of an unknown recipe"
    fx.write_stamp(tmp, names)
    assert fx.missing(tmp) == [], "same recipe, every archive: nothing to build"
    os.remove(os.path.join(tmp, names[1]))
    assert fx.missing(tmp) == [names[1]]
    with open(os.path.join(tmp, names[1]), "wb") as fh:
        fh.write(b"x")
    with open(os.path.join(tmp, "fixture.json"), "w", encoding="utf-8") as fh:
        json.dump({"key": "another"}, fh)
    assert fx.missing(tmp) == names, "another recipe rebuilds everything"
    # A second build over a complete folder runs no Gradle (gradle() would fail the test if called).
    fx.write_stamp(tmp, names)
    called = []
    real = fx.gradle
    fx.gradle = lambda *a: called.append(a) or 1
    try:
        rel = os.path.relpath(tmp, fx.REPO)
        rep = fx.build(None, rel)
        assert rep["ok"] and rep["built"] == [] and sorted(rep["kept"]) == sorted(names) and not called, rep
        # --from: a complete set elsewhere is copied, nothing built.
        tmp2 = tempfile.mkdtemp(prefix="two-maps-test-")
        try:
            rep = fx.build(tmp, os.path.relpath(tmp2, fx.REPO))
            assert rep["ok"] and sorted(rep["copied"]) == sorted(names) and rep["built"] == [] and not called, rep
            assert fx.missing(tmp2) == []
        finally:
            shutil.rmtree(tmp2, ignore_errors=True)
    finally:
        fx.gradle = real
finally:
    shutil.rmtree(tmp, ignore_errors=True)

# GET /packs' names.
assert fx.pack_names({"packs": [{"name": "rainier-wide"}, {"name": "rainier-fine"}], "inUse": [{"name": "rainier-fine"}]}) == (["rainier-wide", "rainier-fine"], ["rainier-fine"])
assert fx.pack_names(None) == ([], [])

# The row's summary from the routes' answers (missing fields read None, never raise).
reads = {
    "firstrun": {"noPack": False, "mapMessage": "none", "viewInside": True, "textShown": None, "cardVisible": False},
    "online": {"state": "online", "offerDownload": True, "chip": {"text": "On this phone", "source": "pack", "dot": "green"}},
    "areasRows": {"rows": [{"id": "pack:rainier-wide", "state": "Saved", "detail": ["Zooms z8-13", "Elevation: " + "x" * 80]}], "count": 1},
    "maps": {"packs": ["rainier-wide", "rainier-fine"], "inUse": ["rainier-fine"], "startupPacks": 2},
    "horizon": {"horizon": {"source": "pack", "zoom": 12, "highestDeg": 3.2, "bearingsWithoutData": 0}, "horizonReason": None, "placeLine": {"text": "Here"}},
    "horizonFirst": None,
    "panorama": {"showing": "panorama", "work": {"reason": None, "terrain": {"demPacks": ["rainier-fine"], "tiles": 9, "network": False}, "sweeps": [{}, {}]}, "names": {"shown": [{}]}, "stepDrawn": 0.5},
}
sm = part.summarize(reads)
assert sm["map"]["mapMessage"] == "none" and sm["chip"]["offerDownload"] is True and sm["chip"]["text"] == "On this phone"
assert sm["rows"] == [{"id": "pack:rainier-wide", "state": "Saved", "detail": ["Zooms z8-13"]}], "the long credit lines are left out"
assert sm["horizon"]["source"] == "pack" and sm["horizon"]["highestDeg"] == 3.2 and sm["horizonFirst"]["source"] is None
assert sm["panorama"]["demPacks"] == ["rainier-fine"] and sm["panorama"]["sweeps"] == 2 and sm["panorama"]["names"] == 1
assert part.summarize({})["panoramaFirst"]["sweeps"] == 0

# The verdict: only unread rows, a short table, an error or a failed restore fail; a row's content never does.
def row(net, place, ok=True):
    return {"network": net, "place": place, "ok": ok, "unread": [] if ok else [{"read": "horizon", "error": "HTTP 500"}]}

full = {"rows": [row(n, p["id"]) for n in part.PHASES for p in fx.PLACES], "restore": {"ok": True}}
assert part.verdict(full) == [], part.verdict(full)
short = dict(full, rows=full["rows"][:7])
assert [f["what"] for f in part.verdict(short)] == ["rows"]
bad = dict(full, rows=full["rows"][:7] + [row("on", "fine-edge", ok=False)])
assert [f["what"] for f in part.verdict(bad)] == ["unread"] and part.verdict(bad)[0]["row"] == "on/fine-edge"
assert [f["what"] for f in part.verdict(dict(full, restore={"ok": False}))] == ["restore"]
assert part.assertions(full) == [], "rows without a summary assert nothing"

# T591: a phone whose answers come late, on a clock of its own: the camera's view is the chip's after 1 s, a start leaves the maps "tidying"
# for 5 s, and [late] (path before "?") -> a function of (seconds since the last camera move or start, the usual answer) changes an answer.
class LatePhone:
    def __init__(self, late=None):
        self.calls, self.late, self.now, self.moved, self.view, self.net = [], late or {}, 1000.0, 0.0, [0, 0, 0], True

    def __enter__(self):
        self.real = part.fx.network, part.time.sleep, part.time.time
        part.fx.network, part.time.time = self.network, lambda: self.now
        part.time.sleep = lambda s: setattr(self, "now", self.now + s)
        return self

    def __exit__(self, *_):
        part.fx.network, part.time.sleep, part.time.time = self.real

    def network(self, dev, on):
        self.net = on
        return {"on": on}

    def adb(self, *a, **k):
        return 0, ""

    def runas(self, *a, **k):
        return 0, ""

    def restart(self):
        self.calls.append("restart")
        self.moved = self.started = self.now

    started = 0.0

    def usual(self, path, q):
        lat, lon, zoom = self.view if self.now - self.moved >= 1 else [0, 0, 0]
        chip = {"text": "Online · on this phone", "network": self.net, "source": "on this phone"}
        tidying = self.now - self.started < 5
        return {"/health": {"map": {"idle": self.now - self.moved >= 2, "pendingTiles": 0}},
                "/online": {"view": {"lat": lat, "lon": lon, "zoom": zoom}, "chip": chip, "behind": {"dem": {}}},
                "/areas/files": {"progress": {"id": "a1", "percent": 65} if tidying else None, "working": tidying, "packs": {"hashing": None}, "areas": [
                    {"id": "a1", "name": F, "archives": [{"layer": "dem", "first": {"at": 1}}]}]},
                "/areas/rows": {"rows": []}, "/camera": {"lat": lat, "lon": lon, "zoom": zoom},
                "/why": {"cause": "none", "online": {"vector": {"serves": "map"}}},
                }.get(path, {"chip": {}, "shape": "polygon", "fetchLine": "Downloads about 1 MB (9 tiles)"})

    def call(self, path, method="GET", **kw):
        self.calls.append(path)
        p, _, query = path.partition("?")
        q = dict(x.split("=", 1) for x in query.split("&") if "=" in x)
        if p == "/camera" and method == "POST":
            self.view, self.moved = [float(q[k]) for k in ("lat", "lon", "zoom")], self.now
        got = self.usual(p, q)
        if p in self.late:
            got = self.late[p](self.now - self.moved, got)
        return 200, got, None


W, F = fx.MAPS[0]["name"], fx.MAPS[1]["name"]
# T340's block: the same source and sentence in both views, no empty lens, Peaks finished, a skyline online outside.
def srow(net, place, hs, ps, hr=None, pr=None, sweeps=2, peaks="3 peaks"):
    return {"network": net, "place": place, "ok": True, "summary": {
        "horizon": {"source": hs, "reason": hr}, "panorama": {"source": ps, "reason": pr, "sweeps": sweeps, "peaksLine": peaks}}}
good = [srow("on", "outside", "online source", "online source"), srow("off", "outside", None, None, "No data.", "No data.", 0, "No terrain.")]
assert part.assertions({"rows": good}) == [], part.assertions({"rows": good})
bad = [srow("on", "outside", "online source", None, pr="No elevation data here", sweeps=0),
       srow("on", "inside-both", "2 offline maps", "2 offline maps", peaks="Finding the peaks in view..."),
       srow("off", "outside", None, None, "No data.", None, 0)]
assert sorted(f["what"] for f in part.assertions({"rows": bad})) == sorted([
    "T340:same-source", "T340:outside-online", "T340:peaks-unfinished", "T340:same-sentence", "T340:panorama-empty"]), part.assertions({"rows": bad})

PANORAMA = {"work": {"reason": None, "terrain": {"text": "2 offline maps", "demPacks": [F]}, "sweeps": [{}]}, "candidates": 4, "peaksLine": "4 peaks"}
HORIZON = {"horizon": {"source": "2 offline maps"}, "peaks": {"candidates": 5}}


# T591: a row read while the maps are opened again (2026-12-30: "Tidying this map: 65%" in the row, the Panorama's answer empty): the first
# answers of the two views are of a place that is not read yet; each is asked for again, and what never comes stays red.
def view_row(empties):
    left = {"/horizon": empties, "/panorama": empties}

    def late(path, whole):
        def answer(_since, _usual):
            left[path] -= 1
            return whole if left[path] < 0 else {"work": {"sweeps": []}, "peaksLine": part.PEAKS_WORKING, "horizonReason": part.HORIZON_WORKING}
        return answer
    with LatePhone({"/horizon": late("/horizon", HORIZON), "/panorama": late("/panorama", PANORAMA)}) as phone:
        row = part.read_row(phone, fx.PLACES[0], "on", 1000, None)
    return {"rows": [row], "waits": phone.waits}


for empties in (0, 3):  # one of them goes to the read at once
    assert part.assertions(view_row(empties)) == [], (empties, part.assertions(view_row(empties)))
never = view_row(99)
assert {"T340:same-sentence", "T340:panorama-empty", "T340:peaks-unfinished", "T352:horizon-peaks", "T352:panorama-peaks"} == {f["what"] for f in part.assertions(never)}, part.assertions(never)
assert [w["what"] for w in never["waits"] if not w["ok"]] == ["/horizon of on/inside-both", "/panorama of on/inside-both"], never["waits"]
assert [f["what"] for f in part.verdict(never)][-2:] == ["wait", "wait"], "a red run names what did not come"

# The waits themselves: a view that is another place's, a map that is not idle, a needed one that fails a run by itself.
with LatePhone({"/health": lambda since, _h: {"map": {"idle": False, "pendingTiles": 0 if since > 4 else 3, "notIdleBecause": ["notFullyLoaded"]}}}) as phone:
    phone.call("/camera?lat=46&lon=-121&zoom=12", "POST")
    assert part.view_ready(phone, "a hole", (46, -121, 12), True) and phone.waits[-1]["seconds"] >= 4, phone.waits
    assert not part.view_ready(phone, "elsewhere", (47, -121, 12), True) and "the chip is of the view 46.0" in phone.waits[-1]["reason"], phone.waits
    assert not part.view_ready(phone, "offline", (46, -121, 12), False) and "network test is True" in phone.waits[-1]["reason"], phone.waits
    assert part.verdict(dict(full, waits=phone.waits)) == [], "a view not at rest alone fails nothing"
for answers_at, passes in ((30, True), (99, False)):  # the fetcher of the server set before, then the new one not asked yet, then its answer
    with LatePhone({"/online": lambda since, o: dict(o, server="http://new", fetcher={"server": "http://new" if phone.now > 1002 else "http://old",
                                                                                        "state": "online" if not 1002 < phone.now < 1000 + answers_at else "unknown"})}) as phone:
        assert part.source_ready(phone, "http://new", "x") is passes, phone.waits
        assert phone.waits[0]["seconds"] == (30 if passes else 45) and passes or "http://new, unknown" in phone.waits[0]["reason"] and phone.waits[0]["needed"], phone.waits
with LatePhone({"/areas/files": lambda _s, f: dict(f, areas=[{"id": "a1", "name": F, "archives": [{"layer": "dem", "stays": "space"}]}])}) as phone:
    assert not part.maps_ready(phone, "x")
assert part.verdict(dict(full, waits=phone.waits)) == [{"what": "wait", "for": "the maps settled after x", "reason": f"the dem file of {F} is not in the blocks: space", "seconds": phone.waits[0]["seconds"]}]

# T352's block: peaks and a skyline in every row inside a map; its row (a map removed and opened
# again with the Panorama open) read, with peaks and no ClosedChannelException.
sm = part.summarize({"horizon": {"peaks": {"candidates": 5, "tilesRead": 9, "maps": ["rainier-wide"], "reason": None}},
                     "panorama": {"candidates": 4, "work": {"sweeps": [{}], "peaks": {"tiles": 12, "maps": ["rainier-fine"]}}}})
assert sm["horizon"]["peakCandidates"] == 5 and sm["horizon"]["peakMaps"] == ["rainier-wide"] and sm["horizon"]["peakTiles"] == 9
assert sm["panorama"]["peakMaps"] == ["rainier-fine"] and sm["panorama"]["peakTiles"] == 12


def prow(net, place, inside, hc, pc, sweeps=2):
    return {"network": net, "place": place, "inside": inside, "ok": True, "summary": {
        "horizon": {"source": "2 offline maps", "peakCandidates": hc}, "panorama": {"source": "2 offline maps", "candidates": pc, "sweeps": sweeps}}}


def t352(hc=5, pc=4, closed=0, ok=True):
    return {"kind": "reopened-open", "reopened": "rainier-fine", "ok": ok, "logcat": {"closedChannel": closed},
            "summary": {"horizon": {"peakCandidates": hc}, "panorama": {"candidates": pc, "sweeps": 2}}}


good_rows = [prow("off", "inside-both", ["rainier-wide", "rainier-fine"], 5, 4), prow("off", "outside", [], 0, 0)]
good_extra = {"rows": [t352()]}
assert part.assertions({"rows": good_rows, "t352": good_extra}) == [], part.assertions({"rows": good_rows, "t352": good_extra})
assert part.assertions({"rows": good_rows}) == [], "a table without T352's rows from a run that did not install asserts nothing more"
assert [f["what"] for f in part.assertions({"rows": good_rows, "install": {"ok": True}})] == ["T352:rows-missing"]
bad_rows = [prow("on", "wide-only", ["rainier-wide"], 0, 3), prow("off", "fine-edge", ["rainier-wide", "rainier-fine"], 2, 0, 0)]
bad_extra = {"rows": [t352(hc=0, closed=2, ok=False)]}
got = sorted(f["what"] for f in part.assertions({"rows": bad_rows, "t352": bad_extra}) if f["what"].startswith("T352"))
assert got == sorted(["T352:horizon-peaks", "T352:panorama-peaks", "T352:horizon-peaks", "T352:unread", "T352:closed-channel"]), got
assert [f["what"] for f in part.assertions({"rows": [], "t352": {"rows": []}})] == ["T352:rows"]
# end T352

# T342's block: with the fine map removed every reader is on the wide one, opened again (no restart) it is read again, both gone the
# first-run card.
def t342_row(case, in_use, hm, pm, pid=4242, message="none", card=False):
    return {"case": case, "ok": True, "pid": pid, "horizonMaps": hm, "panoramaMaps": pm,
            "summary": {"maps": {"inUse": in_use}, "map": {"mapMessage": message, "actionShown": None, "noPack": card, "cardVisible": card}}}
t342_good = {"changes": [{"name": F, "ok": True, "error": None}], "rows": [
    t342_row("fine-removed", [W], [W], [W]),
    t342_row("fine-opened-again", [W, F], [F, W], [F, W]),
    t342_row("both-removed", [], None, None, pid=4343, message="nothingHeld", card=True)]}
assert part.t342_assertions({"t342": t342_good}) == [], part.t342_assertions({"t342": t342_good})
assert part.t342_assertions({}) == [], "a table without the block's rows asserts nothing"
t342_bad = {"changes": [{"name": F, "ok": False, "error": "HTTP 500"}], "rows": [
    t342_row("fine-removed", [W, F], [F, W], [W]),
    t342_row("fine-opened-again", [W], [W], [W], pid=1),
    t342_row("both-removed", [], None, None, message="outside")]}
assert sorted(f["what"] for f in part.t342_assertions({"t342": t342_bad})) == sorted([
    "T342:change", "T342:fine-removed-inUse", "T342:fine-removed-horizon", "T342:opened-again-inUse",
    "T342:opened-again-horizon", "T342:opened-again-panorama", "T342:restarted", "T342:both-removed-message"]), part.t342_assertions({"t342": t342_bad})
# T418: where tiles viewed earlier draw (`blank` false) the outside message has no line; a line there is the bug.
def t418_outside(blank, action):
    return {"rows": [{"network": "off", "place": "outside", "summary": {"map": {"mapMessage": "outside", "blank": blank, "actionShown": action}}}]}
assert part.t342_assertions(t418_outside(False, None)) == []
assert part.t342_assertions(t418_outside(True, "Offline maps")) == []
assert [f["what"] for f in part.t342_assertions(t418_outside(False, "Offline maps"))] == ["T342:outside-line"]
assert [f["what"] for f in part.t342_assertions(t418_outside(True, None))] == ["T342:outside-line"]
# T589: an area made of a file is read under the file's name; another map's name stays.
assert part.by_file_name({"inUse": [f"{W} (file)", f"{F} (file 2)", "rainier (file)"], "copy": f"map:{F} (file)@0a"}) == {"inUse": [W, F, "rainier (file)"], "copy": f"map:{F}@0a"}
# end T342

# T343's block: the three cards (held coarser, held whole, nothing held) and the chip and the button agreeing in every row.
def t343_card(case, held=None, nothing_new=None, can=True, source="on this phone", enabled=True):
    return {"case": case, "errors": [], "heldLine": held, "nothingNew": nothing_new, "canDownload": can, "source": source,
            "button": {"shown": True, "enabled": enabled}}
t343_good = {"cards": [t343_card("coarser", held="On this phone at low detail"),
                       t343_card("held", held="On this phone at full detail", enabled=False),
                       t343_card("nothing", source="no data here")]}
assert part.t343_assertions({"t343": t343_good}) == [], part.t343_assertions({"t343": t343_good})
assert part.t343_assertions({}) == [], "a table without the block's cards asserts nothing"
t343_bad = {"cards": [t343_card("coarser"), t343_card("held", can=False), t343_card("nothing", held="On this phone at low detail")]}
assert sorted(f["what"] for f in part.t343_assertions({"t343": t343_bad})) == ["T343:coarser", "T343:held", "T343:nothing"], part.t343_assertions({"t343": t343_bad})
import tempfile
with tempfile.TemporaryDirectory() as raw:
    with open(os.path.join(raw, "on-inside-both-online.json"), "w", encoding="utf-8") as fh:
        json.dump({"body": {"chip": {"download": {"shown": True, "text": "Already on this phone", "enabled": False}}}}, fh)
    rows = [{"network": "on", "place": "inside-both", "summary": {"chip": {"source": "from public sources", "text": "Online · from public sources"}}}]
    whats = sorted(f["what"] for f in part.t343_assertions({"rows": rows, "t343": {"cards": t343_good["cards"], "rawDir": raw}}))
    assert whats == ["T343:already-not-on-phone", "T343:off-phone-not-offered"], whats
with LatePhone() as t343_dev:
    t343_out = part.t343_collect(t343_dev, None)
assert t343_dev.waits and all(w["ok"] for w in t343_dev.waits), t343_dev.waits
assert t343_dev.calls.index("/areas/files") < min(i for i, c in enumerate(t343_dev.calls) if c.startswith("/camera")), "the maps are settled before the first view"
# T574: the cards are opened as the map's button does, the polygon editor on the view, and closed after.
assert "error" not in t343_out and [c.get("fetchLine") for c in t343_out["cards"]] == ["Downloads about 1 MB (9 tiles)"] * 3, t343_out
assert t343_dev.calls.count("/areas/draw?map=1&wait=60000") == 3 and not [p for p in t343_dev.calls if "/areas/region" in p], t343_dev.calls
assert t343_dev.calls[-1] == "/areas/picker/close", t343_dev.calls
# end T343

# T574's block: the four entrances, a drag and a step.
def t574_row(entrance, shape, radius=None, tiles=1500, line="Downloads about 90 MB (1,500 tiles)", **kw):
    return {"entrance": entrance, "shape": shape, "title": "Download this area", "fetchLine": line, "fetch": {"areaTiles": tiles}, "circle": {"radiusM": radius} if radius else None, **kw}
t574_around = t574_row("around", "circle", 4000, dragged=t574_row(None, "circle", 2500, 900, "Downloads about 60 MB (900 tiles)"), stepped=t574_row(None, "circle", 3000, 1000))
t574_view = t574_row("view", "polygon", camera={"handlesInReach": True}, zooms=[12, 10.9, 12.0], backLatLon=[46.0, -121.7, 46.0, -121.7])
t574_good = {"entrances": [t574_view, t574_around, t574_row("search", "circle", 5000, title=f"Download around {part.T574_NAME}"), t574_row("country", "country")]}
assert part.t574_assertions({"t574": t574_good}) == [], part.t574_assertions({"t574": t574_good})
assert part.t574_assertions({}) == []
assert [f["what"] for f in part.t574_assertions({"t574": {"entrances": [dict(t574_view, zooms=[12, 12, 12])] + t574_good["entrances"][1:]}})] == ["T574:frame"], "the camera did not go out"
assert [f["what"] for f in part.t574_assertions({"t574": {"entrances": [dict(t574_view, zooms=[12, 10.9, 10.9])] + t574_good["entrances"][1:]}})] == ["T574:cancel"], "Cancel left the camera out"
t574_bad = {"entrances": [dict(t574_view, shape="circle"), dict(t574_around, dragged=dict(t574_around, circle={"radiusM": 4000}), stepped=t574_row(None, "circle", 4000)), t574_row("search", "circle", 5000)]}
assert [f["what"] for f in part.t574_assertions({"t574": t574_bad})] == ["T574:entrance", "T574:entrance", "T574:missing", "T574:drag", "T574:step"], part.t574_assertions({"t574": t574_bad})
with LatePhone() as t574_dev:
    t574_out = part.t574_collect(t574_dev, None)
assert all(w["ok"] for w in t574_dev.waits), t574_dev.waits
assert "error" not in t574_out and [r["entrance"] for r in t574_out["entrances"]] == [e for e, _s in part.T574_ENTRANCES], t574_out
assert [p for p in t574_dev.calls if p.startswith("/areas/draw/touch?op=drag&to=46.0,-121.66")] and t574_dev.calls[-1] == "/areas/picker/close" and "/areas/picker/cancel?wait=5000" in t574_dev.calls, t574_dev.calls
# end T574

# T341's block: GET /why and the chip at the overview's zooms, offline and online.
def t341_read(net, z, cause, serves, column, fetch_behind=False, errors=None):
    return {"network": net, "zoom": z, "errors": errors or [], "cause": cause, "vector": {"serves": serves, "fetchBehind": fetch_behind},
            "column": column, "chip": column}
t341_good = {"reads": [
    t341_read("off", 5.5, "overview-offline", "overview", "world"), t341_read("off", 6.5, "above-overview-top", "network", "wider"),
    t341_read("off", 12, "none", "map", "pack"), t341_read("on", 5.5, "none", "cache", "network_public"),
    t341_read("on", 6.5, "none", "network", "network_public"), t341_read("on", 12, "none", "map", "pack")]}
assert part.t341_assertions({"t341": t341_good}) == [], part.t341_assertions({"t341": t341_good})
assert part.t341_assertions({}) == []
t341_bad = {"reads": [
    t341_read("off", 5.5, "overview", "cache", "cache"), t341_read("off", 6.5, "empty-tile", "network", "no_data"),
    t341_read("on", 5.5, "overview", "overview", "world"), t341_read("on", 6.5, "none", "network", "no_data"),
    t341_read("on", 12, "below-maps-floor", "network", "no_data"), t341_read("on", 13, None, None, None, errors=["HTTP 500"])]}
whats = sorted(f["what"] for f in part.t341_assertions({"t341": t341_bad}))
assert whats == ["T341:chip-no-data", "T341:cut-from-overview", "T341:map-cause", "T341:overview-offline", "T341:overview-online", "T341:unread"], whats


# T591: no tile of the view at z6.5 is asked for until 9 s after the move (2026-12-30: read at 5 s, "below-maps-floor", red): waited for.
# One that never comes is red as before, with what it lacked.
def t341_why(at):
    def why(phone):
        def answer(since, _usual):
            z = phone.view[2]
            serves = "map" if z >= 8 else "network" if z > 6 else "cache" if phone.net else "overview"
            last = "wider" if serves == "network" and since >= at else None
            return {"cause": "none" if serves == "map" else "above-overview-top" if last else "below-maps-floor",
                    "online": {"vector": {"serves": serves}, "lastVector": last}}
        return answer
    return why


def t341_run(at):
    phone = LatePhone()
    phone.late["/why"] = t341_why(at)(phone)
    phone.late["/online"] = lambda since, o: dict(o, chip=dict(o["chip"], column="world" if phone.view[2] < 6 and not phone.net else "pack"))
    with phone:
        return {"t341": part.t341_collect(phone, None), "waits": phone.waits}


assert part.t341_assertions(t341_run(9)) == [], part.t341_assertions(t341_run(9))
t341_never = t341_run(1e9)
assert [f["what"] for f in part.t341_assertions(t341_never)] == ["T341:cut-from-overview"], part.t341_assertions(t341_never)
assert [w["reason"] for w in t341_never["waits"] if not w["ok"]] == ["no vector tile of the view was asked for yet"] * 2, t341_never["waits"]
# end T341

# T354's block: GET /holdings against /why and the sky views, at the four places.
def t354_row(place, vec, dem, members, hm, inside=True, read_zoom=14, horizon_zoom=14, why_vec=None, why_dem=None):
    role = lambda s, ms: {"serves": s, "tilePathServes": s, "members": ms, "pick": {"copy": f"map:{s}@0a", "step": "complete"}}
    return {"place": place, "inside": [W] if inside else [], "errors": [],
            "vector": role(vec, [vec] if vec else []), "dem": role(dem, members), "readZoom": read_zoom, "horizonZoom": horizon_zoom,
            "whyVector": why_vec if why_vec is not None else [m for m in [vec] if m], "whyDem": why_dem if why_dem is not None else [m for m in [dem] if m],
            "horizonMaps": hm, "panoramaMaps": hm}
t354_good = {"rows": [t354_row(p, v, d, ms, hm, inside=ins, read_zoom=rz, horizon_zoom=rz) for (p, v, d, ms, hm, ins, rz) in (
    ("inside-both", W, F, [F, W], [F, W], True, 14), ("wide-only", W, W, [W], [F, W], True, 11),
    ("outside", None, None, [], [], False, None), ("fine-edge", W, W, [F, W], [F, W], True, 14))]}
assert part.t354_assertions({"t354": t354_good}) == [], part.t354_assertions({"t354": t354_good})
assert part.t354_assertions({}) == [], "a table without the block's rows asserts nothing"
t354_bad = {"rows": [t354_row("inside-both", W, W, [W, F], [F, W], why_dem=[F]),  # the coarser map ahead of the deeper one
                     t354_row("inside-both", W, F, [F, W], [F, W], read_zoom=11),
                     t354_row("wide-only", W, W, [W], [W]), t354_row("wide-only", W, W, [W], [W])]}
t354_bad["rows"][2]["errors"] = [{"read": "holdings", "status": 404}]
t354_bad["rows"][3]["dem"]["tilePathServes"] = F
t354_bad["rows"][1]["dem"]["pick"] = {"copy": f"map:{W}@0a", "step": "newer"}
whats = sorted(f["what"] for f in part.t354_assertions({"t354": t354_bad}))
assert whats == sorted(["T354:why-dem", "T354:horizon-order", "T354:panorama-order", "T354:fine-inside", "T354:read-zoom",
                        "T354:unread", "T354:dem-pick", "T354:dem-serves-tile-path", "T354:why-dem"]), whats
assert [f["what"] for f in part.t354_assertions({"t354": {"rows": t354_good["rows"][1:]}})] == ["T354:rows"]
# end T354

# T356's block: an area's z15 cells inside the coarse map, offline and with no source set.
png = part.t356_png(15, 5319, 11561, size=8)
assert png[:4] == bytes([0x89]) + b"PNG" and b"IHDR" in png and b"IDAT" in png, "a PNG"
_, tx, ty = part.t356_tile(15, 46.73, -121.56)
lines = [{"path": f"/dem/15/{tx}/{ty}.png", "pack": "area:t356-held", "status": 200}, {"path": f"/contours/15/{tx + 1}/{ty}.pbf", "pack": "area:t356-held", "status": 200},
         {"path": f"/dem/15/{tx + 5}/{ty}.png", "pack": "rainier-wide", "status": 200}, {"path": "/osm/14/1/1.pbf", "pack": None, "status": 200}]
t356_seen = part.t356_here([{"path": "/dem/15/0/0.png"}] + lines, 1, 5, 46.73, -121.56)
assert [h["kind"] for h in t356_seen] == ["dem", "contours"], t356_seen
assert part.t356_here(lines, 5, 5, 46.73, -121.56) == [], "nothing new"
ph = lambda name, serves="t356-held", z15=None: {"phase": name, "errors": [], "dem": {"serves": serves, "tilePathServes": serves}, "z15Here": z15 if z15 is not None else t356_seen}
t356_good = {"download": {"state": "done", "demFetchedByZoom": {"12": 4, "13": 6, "14": 9, "15": 20}}, "phases": [ph("airplane"), ph("no-source")]}
assert part.t356_assertions({"t356": t356_good}) == [], part.t356_assertions({"t356": t356_good})
assert part.t356_assertions({}) == []
t356_bad = {"download": {"state": "done", "demFetchedByZoom": {"12": 4}},  # the old skip: nothing past the map's z11 inside it
            "phases": [ph("airplane", serves="rainier-wide"), ph("no-source", z15=[{"kind": "dem", "pack": None, "status": 404}])]}
whats = sorted(f["what"] for f in part.t356_assertions({"t356": t356_bad}))
assert whats == sorted(["T356:download-skip", "T356:holdings", "T356:request-log", "T356:z15-404"]), whats
# end T356

# T368's block: the network's deeper elevation fetched behind the coarse map, the setting on and off.
ph = lambda detail, **k: dict({"onlineDetail": detail, "errors": [], "started": 0, "landed": 0, "failed": 0, "inFlight": 0, "waiting": 0, "refreshes": 0,
                               "recent": [], "serves": "rainier-wide", "z15": {}, "upgraded": 0}, **k)
t368_good = {"phases": [ph(1, started=25, landed=24, failed=1, askedAgain=1, slow="dem/15/1/1.png", refreshes=1, serves="cache", upgraded=6), ph(0)]}
assert part.t368_assertions({"t368": t368_good}) == [], part.t368_assertions({"t368": t368_good})
assert part.t368_assertions({}) == []
t368_bad = {"phases": [ph(1, started=24, landed=20, inFlight=4, failed=1, askedAgain=1, slow="dem/15/1/1.png", recent=[{"ended": "style changed"}], refreshes=1, serves="rainier-wide"), ph(0, started=3)]}
whats = sorted(f["what"] for f in part.t368_assertions({"t368": t368_bad}))
assert whats == sorted(["T368:fetch-behind", "T368:refresh", "T368:holdings-on", "T368:upgraded", "T368:setting-off-fetched"]), whats
assert [part.t368_phase_red(p) for p in t368_good["phases"] + t368_bad["phases"]] == [False, False, True, True]
# T628: a connect that took too long: what it left is asked for again, and the step says so when it was not, or when none was slow.
for lost, want in ((dict(failed=16, landed=8, askedAgain=0), "T628:tiles-lost"), (dict(failed=0, landed=25, askedAgain=0), "T628:tiles-lost"), (dict(slow=None), "T628:no-slow-connect")):
    whats = [f["what"] for f in part.t368_assertions({"t368": {"phases": [{**t368_good["phases"][0], **lost}, ph(0)]}})]
    assert want in whats, (lost, whats)
assert part.behind_busy({"behind": {"dem": {}, "again": 2}}) == "the fetches behind the view: to ask for again 2"
seen = []
said = lambda errors, ago: {"fetcher": {"errors": errors, "msSinceFailure": ago, "lastError": "unreachable: x", "backoffMs": 5000, "backoffSkips": 15}}
for on, now in ((said(0, None), 100.0), (None, 101.0), (said(1, 500), 102.0), (said(1, 1500), 103.0), (said(3, 200), 104.0)):
    part.t368_failure(seen, on, now)
assert [(f["at"], f["errors"]) for f in seen] == [(101.5, 1), (103.8, 3)] and seen[0]["lastError"] == "unreachable: x", seen
stub = part.t356_stub()[0]
assert stub.request_queue_size == 128
stub.shutdown()
# end T368

# T359's block: the chip, the button, search and the first-run rule against GET /holdings, the network off and on.
def t359_row(net, place, z, source, vec, dem, msg="none", already=False, shown=None, network=None):
    on = net == "on"
    return {"network": net, "place": place, "zoom": z, "errors": [], "source": source, "chip": f"x · {source}", "chipNetwork": on if network is None else network,
            "allowed": on if network is None else network, "button": {"shown": on if shown is None else shown, "text": "Already on this phone" if already else "Download this area"},
            "holdings": {"vector": {"tilePathServes": vec}, "dem": {"tilePathServes": dem}}, "mapMessage": msg, "cardVisible": False, "noPack": False}
t359_rows = []
for net in ("off", "on"):
    for place in ("inside-both", "wide-only", "outside", "fine-edge"):
        for z in part.T359_ZOOMS:
            m = "rainier-fine" if place != "outside" else None
            vec = m if z >= 8 else None
            if place == "outside":
                src = "from your server" if net == "on" else ("no data here" if z >= 8 else "from a wider zoom")
            elif vec is None and net == "on":
                src = "from your server"
            else:
                src = "on this phone"
            t359_rows.append(t359_row(net, place, z, src, vec, m, msg="outside" if (net == "off" and place == "outside" and z >= 8) else "none"))
t359_search = [{"network": n, "place": "wide-only", "reason": "found", "coverage": "vector", "hits": [part.T359_SEARCH]} for n in ("off", "on")] + \
              [{"network": n, "place": "outside", "reason": "no-map", "coverage": "no-map", "sentence": "Search needs an offline map here"} for n in ("off", "on")]
t359_none = [dict(t359_row("no-map", "outside", 12, "no data here", None, None, msg="nothingHeld", network=False), cardVisible=True)]
t359_good = {"rows": t359_rows, "search": t359_search, "noMap": t359_none, "removed": [{"ok": True}, {"ok": True}]}
assert part.t359_assertions({"t359": t359_good}) == [], part.t359_assertions({"t359": t359_good})
assert part.t359_assertions({}) == []
t359_bad_rows = [dict(r) for r in t359_rows]
t359_bad_rows[0] = dict(t359_rows[0], chipNetwork=True)  # off/inside-both/z12: the chip's network test true in airplane mode
t359_bad_rows[1] = dict(t359_rows[1], source="on this phone", holdings={"vector": {"tilePathServes": None}, "dem": {"tilePathServes": "cache"}})  # cache served, chip on this phone
t359_bad_rows[9] = dict(t359_rows[9], source="on this phone")  # on/inside-both/z7.5: T341's follow-up, the roads online
t359_bad_rows[12] = dict(t359_rows[12], source="no data here")  # on/outside/z12: T339's follow-up
t359_bad_rows[13] = dict(t359_rows[13], button={"shown": True, "text": "Already on this phone"})  # on/outside/z7.5: already where the chip is not on the phone
t359_bad_rows[4] = dict(t359_rows[4], mapMessage="none")  # off/outside/z12: no message offline outside both maps
t359_same = dict(t359_rows[8], holdings={"vector": {"tilePathServes": "rainier-fine"}, "dem": {"tilePathServes": "cache"}}, served={"demSameDepth": True})
assert part.t359_assertions({"t359": dict(t359_good, rows=[t359_same] + t359_rows[1:])}) == [], "a cached tile at the map's own zoom is the map's to the chip"
t359_bad = {"rows": t359_bad_rows, "search": [dict(t359_search[0], reason="tiles-only")] + t359_search[1:],
            "noMap": [dict(t359_none[0], mapMessage="none")], "removed": [{"ok": True}, {"ok": False}]}
whats = sorted(f["what"] for f in part.t359_assertions({"t359": t359_bad}))
assert whats == sorted(["T359:network-test", "T359:on-phone-not-served", "T359:on-phone-not-served", "T359:network-not-named", "T359:network-not-named",
                        "T359:already-not-on-phone", "T359:map-message", "T359:search-inside", "T359:no-map-message", "T359:not-removed"]), whats
# end T359

# T600: the step edge-trails: its made-up tile read back, and its assertions on a good table and a bad one.
assert part.t600_roads(part.t600_tile(1000, "S1")) == {"classes": {"primary": 1}, "refs": ["S1"]}
assert part.t600_varints(part.t600_varint(300) + part.t600_varint(5)) == [300, 5]
t600_edge = lambda z: {"tile": f"{z}/0/0", "own": False, "status": 200, "classes": {"primary": 1, "path": 3}, "refs": ["S1"],
                       "log": f"edge:rainier-fine+area:{part.T600_AREA}", "tilePathServes": part.T600_AREA}
t600_good = {"download": {"state": "done"}, "tiles": [t600_edge(z) for z in part.T600_ZOOMS] + [
                 {"tile": "14/1/0", "own": True, "status": 200, "classes": {"path": 1}, "refs": [], "log": "rainier-fine"}],
             "unchanged": {"state": "done", "bytes": 0}, "changed": {"state": "done"},
             "asks": [{"status": 200, "tag": "1", "refs": ["S1"]}, {"status": 304, "tag": "1", "refs": []}, {"status": 200, "tag": "2", "refs": ["S2"]},
                      {"status": 304, "tag": "2", "refs": []}]}
assert part.t600_assertions({"edgeTrails": t600_good}) == [], part.t600_assertions({"edgeTrails": t600_good})
assert part.t600_assertions({}) == []
t600_bad = {"download": {"state": "failed"}, "unchanged": {"state": "done", "bytes": 9}, "changed": {"state": "done"}, "asks": t600_good["asks"][:2],
            "tiles": [dict(t600_edge(10), classes={"primary": 1})] + t600_good["tiles"][1:3] + [dict(t600_good["tiles"][3], refs=["S1"])]}  # the trails gone, as before T600
assert sorted(f["what"] for f in part.t600_assertions({"edgeTrails": t600_bad})) == ["T600:download", "T600:edge-tile", "T600:own-tile", "T600:redraw", "T600:unchanged-fetched"]
# end T600

# T454: the restore the sweep runs around the part, after a part that failed (exit 1) and one killed at its ceiling
# (timeout): idempotent, ok only when the phone holds no fixture file and nothing aside, its JSON written with --out.
class FakePhone:
    """A phone's packs folder and what is aside of it, in memory; it understands the restore's few commands."""
    def __init__(self, packs, aside, gone=False):
        self.serial, self.packs, self.aside, self.gone, self.restarts = "emulator-5999", set(packs), aside and set(aside), gone, 0

    def adb(self, *args, timeout=120):
        if self.gone:
            return 1, "error: device 'emulator-5999' not found"
        if args[:2] == ("shell", "settings"):
            return 0, "0"
        if fx.device_maps.back_script() in args[-1]:
            if self.aside is not None:
                self.packs, self.aside = self.aside, None
            return 0, "back"
        return 0, ""

    def shell(self, cmd, timeout=120):
        return self.adb("shell", cmd) if self.gone or not cmd.startswith("ip route") else (0, "up")

    def runas(self, script, timeout=120):
        if self.gone:
            return 1, "error: device not found"
        if script.startswith("cd files/packs && rm -f"):
            self.packs -= {n for mp in fx.MAPS for n in fx.files_of(mp).values()}
        elif script.startswith("ls files/packs"):
            return 0, "\n".join(sorted(self.packs))
        elif script.startswith(f"ls {fx.device_maps.ASIDE}"):
            return 0, "" if self.aside is None else "files\nlist\nno_backup"
        return 0, ""

    def restart(self, timeout=90.0):
        self.restarts += 1

    def call(self, path, method="GET", timeout=60, body=None):
        names = [n[:-len("-dem.pmtiles")] for n in sorted(self.packs) if n.endswith("-dem.pmtiles")]
        return 200, {"packs": [{"name": n} for n in names]} if path == "/packs" else {"head": {"packs": str(len(names))}}, None


_sleep, fx.device_maps.time.sleep = fx.device_maps.time.sleep, lambda s: None
fixture_files = [n for mp in fx.MAPS for n in fx.files_of(mp).values()]
own = {"rainier-dem.pmtiles", "rainier-outdoors.pmtiles"}
for code in ("1", "timeout"):
    ph = FakePhone(fixture_files, own)
    r = fx.restore_report(ph, "after", code)
    assert r["ok"] and r["when"] == "after" and r["partExit"] == code and r["fixtureLeft"] == [] and r["asideLeft"] == [], r
    assert ph.packs == own and r["packs"] == ["rainier"], (ph.packs, r)
    again = fx.restore_report(ph, "before")
    assert again["ok"] and ph.packs == own, "idempotent: a second restore changes nothing"
# A fixture file the restore could not remove, a map of the pair still listed, or the emulator gone (a guard stop): not ok, one JSON object still.
class StuckPhone(FakePhone):
    def runas(self, script, timeout=120):
        return (0, "") if script.startswith("cd files/packs && rm -f") else super().runas(script, timeout)
stuck = fx.restore_report(StuckPhone(fixture_files, None), "after", "guard-stop")
assert not stuck["ok"] and sorted(stuck["fixtureLeft"]) == sorted(fixture_files), stuck
class AreaPhone(FakePhone):
    def call(self, path, **kw):
        return 200, {"packs": [{"name": f"{W} (file)"}]}, None
assert not fx.restore_report(AreaPhone([], None), "after")["ok"], "an area made of the pair is the pair"
gone = fx.restore_report(FakePhone([], None, gone=True), "after", "guard-stop")
assert not gone["ok"] and gone["partExit"] == "guard-stop", gone
fx.device_maps.time.sleep = _sleep

# T454: the memory trace: one line per collector, never an error out of it (a phone that answers nothing reads None).
pt = part.memory_point(FakePhone([], None, gone=True), "t352", 0.0)
assert pt["after"] == "t352" and pt["privateGb"] is None and pt["appPssMb"] is None and "seconds" in pt, pt
class PssPhone(FakePhone):
    def adb(self, *args, timeout=120):
        return 0, "** MEMINFO in pid 1 [x] **\n  TOTAL PSS:   204800            TOTAL RSS:   300000\n"
assert part.memory_point(PssPhone([], None), "rows-off", 0.0)["appPssMb"] == 200.0
assert part.emu_lock("not-an-emulator") is None
run_src = open(os.path.join(here, "two-maps-part.py"), encoding="utf-8").read()
for c in ("rows-", "t352", "t342", "t343", "t341", "t354", "t356", "t368", "t359"):
    assert f'mark("{c}' in run_src or f"mark(f\"{c}" in run_src, c
# end T454

# The part's place in the sweep: listed after a11y, a debug-build device part with its own ceiling.
with open(os.path.join(here, "sweep.ps1"), encoding="utf-8") as fh:
    sweep = fh.read()
assert "'a11y', 'two-maps'" in sweep, "two-maps runs right after a11y in $runOrder"
assert "$ceilings['two-maps']" in sweep
assert "tools/two-maps-part.py" in sweep
# T454: the restore around the part: before it, and after it whatever its exit (Part's -After runs past a timeout and a
# guard stop; -InjectHang replaces only the body), its JSON in two-maps/restore.json.
assert "-Before { Restore-TwoMaps 'before' } -After { param($code) Restore-TwoMaps 'after' $code }" in sweep
assert "'restore.json'" in sweep and "'tools/two-maps-fixture.py', 'restore'" in sweep
body = sweep[sweep.index("function Part("):sweep.index("function Test-StaleCompile")]
assert body.index("& $Before") < body.index("if ($InjectHang -eq $name)") < body.index("& $After"), "the hooks sit around the body the hang replaces"

print(json.dumps({"ok": True, "test": "test_two_maps"}))
