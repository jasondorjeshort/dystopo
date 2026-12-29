"""T586: map areas from another phone, on two emulators.

Phone A downloads an area over Longmire (public, Mount Rainier) from the PC's server and opens its Share screen. Phone B, with no map source
of its own, gets the area from A, is stopped once by its user and cut off once by the line, and then, with A no longer sharing and the network
off, draws it, plans a hike on it and finds a place in it. Then B asks as an older app does. Then with an area of B's own over a part of the
same ground, older than A's: every tile of it that B served alone is still served by the debug routes with the network off, when A's is here too
and once that is removed; so again with A's here first. Last a transfer that B's app does not live through, finished by a second Get, and one
removed instead. One JSON object; the frames beside it: view them.

    python -I tools/android-two-phones.py --a emulator-5660:8710 --b emulator-5662:8712 --server http://10.0.2.2:8765 --out out/two-phones
    ... --old-apk <a published app's APK>    # that app on B asks A and is asked by A (its screens by taps); may be given more than once

Both emulators run this branch's debug app (`tools/android-emu.ps1 -NoPush`: no map file on either); the host port of each is the forward to its debug server. B is told A's
address as the PC's forward to A's share port (`--link`); with its Share screen open it finds A on the emulators' shared Wi-Fi by itself and goes on
there. The transfer is cut at the first address and goes on at the second. As `verify-task.ps1 -Scenario`: A is
VERIFY_SERIAL and VERIFY_PORT, B is TWO_PHONES_B (`<serial>:<port>`), the output VERIFY_OUT. Emulators only: the areas on both are removed.
"""
import argparse
import hashlib
import importlib.util
import json
import math
import os
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))


def _load(name, file):
    spec = importlib.util.spec_from_file_location(name, os.path.join(HERE, file))
    m = importlib.util.module_from_spec(spec)
    sys.modules[name] = m
    spec.loader.exec_module(m)
    return m


fx = _load("two_maps_fixture", "two-maps-fixture.py")
ui = _load("android_firstrun", "android-firstrun.py")

LONGMIRE = (46.7500, -121.8120)
UPHILL = (46.7672, -121.7926)  # by the Wonderland Trail, inside the area
RADIUS_M = 5000
LATE_MS, LATE_TILES = 12_000, 3
REST_S = 90
NAME = "T586 Longmire"
OWN = "T586 own"  # B's own area around UPHILL: Longmire is in it, and ground beyond A's
OWN_RADIUS_M = 4000
AWAY = (0.0, -140.0)  # where B's map looks while it has a source
UPDATE_HERE = "Update Dystopo on this phone to get maps from the other one"
UPDATE_THERE = "Update Dystopo on that phone to get maps from this one"
UPDATE_OTHER = "Update Dystopo on the other phone to get maps from it"
OVER = ("done", "stopped", "cancelled", "failed")
RELEASE = "io.github.jasondorjeshort.dystopo"


def phone_of(text):
    m = re.fullmatch(r"(emulator-\d+):(\d+)", text or "")
    if not m:
        raise ValueError(f"a phone is <emulator serial>:<host port>, not {text!r}")
    return m.group(1), int(m.group(2))


class Phone:
    def __init__(self, serial, port, out):
        self.dev, self.taps = fx.Device(serial, port), ui.Device(serial, out)
        self.out, self.prefix = out, ""

    def ask(self, path, method="GET", timeout=60):
        st, j, err = self.dev.call(path, method, timeout)
        if err or j is None:
            raise RuntimeError(f"{self.dev.serial} {method} {path.split('?')[0]}: {err or 'no answer'} {json.dumps(j)[:300] if j else ''}".strip())
        return j

    def areas(self):
        return [r for r in self.ask("/areas").get("areas") or [] if not r.get("pack")]

    def clear(self):
        for r in self.areas():
            self.dev.call(f"/areas/{r['id']}", "DELETE", 300)
        until("the areas gone", lambda: not self.areas(), 120)

    def close_files(self):
        """The map files that a run before this one opened, and their areas: with them on the phone it would download and be given less."""
        for r in self.ask("/areas").get("areas") or []:
            self.dev.call(f"/areas/{r['id']}", "DELETE", 300)
        for x in self.ask("/packs").get("packs") or []:
            if x["name"].startswith("T586-opened"):
                self.dev.call(f"/packs/delete?name={urllib.parse.quote(x['name'])}", "POST", 120)
        until("the opened files gone", lambda: not of_files(self) and not (self.ask("/areas").get("areas") or []), 120)

    def frame(self, name):
        path = os.path.join(self.out, name + ".png")
        with open(path, "wb") as fh:
            fh.write(self.taps.capture())
        return path.replace("\\", "/")

    def scroll(self, rows):
        """The Share screen at its top, or (rows) at the phones whose maps this one uses."""
        for _ in range(3):
            self.taps.shell("input", "swipe", "540", "900", "540", "2000", "200")
        if rows:
            self.taps.shell("input", "swipe", "540", "1900", "540", "900", "800")
        time.sleep(1)

    def rows(self, what):
        self.scroll(True)
        return self.frame(what)

    def says(self, text, timeout=20):
        return bool(self.taps.wait_for(re.escape(text), timeout)[0])


def until(what, read, timeout, poll=0.5):
    t0 = time.time()
    while True:
        v = read()
        if v:
            return v
        if time.time() - t0 >= timeout:
            raise RuntimeError(f"{what}: not within {timeout:g} s")
        time.sleep(poll)


def tile_story(lines):
    """Of the request log's [lines], oldest first: each map tile's last answer, and how many there were."""
    out = {}
    for x in lines:
        if re.match(r"/(dem|osm|contours|shade)/\d", x["path"]):
            n = out.get(x["path"], {}).get("answers", 0)
            out[x["path"]] = {"answers": n + 1, **{k: x.get(k) for k in ("ts", "status", "bytes", "ms", "pack")}}
    return out


def tile_of(at, z):
    n, la = 1 << z, math.radians(at[0])
    return int((at[1] + 180) / 360 * n), int((1 - math.asinh(math.tan(la)) / math.pi) / 2 * n)


def came_late(hold, seconds, story, at, z):
    """Problems, unless [hold]'s tiles were contours in the view of [at] at [z], each held its whole time and then answered, and the map waited for them."""
    bad = []
    if (len(set(hold["paths"])), hold["held"], hold["left"], hold["ended"]) != (LATE_TILES, LATE_TILES, 0, LATE_TILES):
        bad.append(f"{len(set(hold['paths']))} contour tiles were held back, {hold['ended']} answers to the end, not {LATE_TILES}")
    x0, y0 = tile_of(at, z)
    for p in hold["paths"]:
        m = re.match(rf"/contours/{z}/(\d+)/(\d+)\.", p)
        if not m or abs(int(m[1]) - x0) > 1 or abs(int(m[2]) - y0) > 2:
            bad.append(f"held back, and no contour tile of the view: {p}")
        last = story.get(p) or {}
        if last.get("status") != 200:
            bad.append(f"the held tile {p} was last answered {last.get('status')}")
    if not LATE_MS / 1000 <= seconds < REST_S:
        bad.append(f"the map was at rest {seconds} s after the camera moved: not between the hold's {LATE_MS / 1000:g} s and {REST_S} s")
    return bad


def lost_tiles(log):
    """MapLibre's lines in the phone's [log] on tiles that timed out or were not loaded; also a log that lost its start."""
    lines = log.splitlines()
    out = [] if any("DystopoServer" in x and "listening on" in x for x in lines) else ["the phone's log does not go back to the app's start"]
    return out + [x.strip() for x in lines if "Mbgl" in x and re.search(r"temporary error: .*(timeout|timed out)|Failed to load tile", x)]


def not_drawn(p):
    """What docs/findings/2026-12-24-maplibre-stops-drawing-before-the-picture-is-whole.md asks for, read before anything asks for a frame."""
    h = p.ask("/health?repair=0")
    log = p.ask("/stats/requests?limit=4096")
    out = {"map": h.get("map"), "server": h.get("server"), "tiles": tile_story(log.get("lines") or []), "pools": (p.ask("/stats").get("server") or {}).get("pools"),
           "cpu": p.ask("/debug/cpu"), "requests": log}
    p.frame(p.prefix + "not-drawn")
    p.ask("/health")  # asks for a frame, if one is missing
    time.sleep(5)
    out["mapAfterAFrameWasAskedFor"] = p.ask("/health?repair=0").get("map")
    with open(os.path.join(p.out, p.prefix + "not-drawn.json"), "w", encoding="utf-8", newline="\n") as fh:
        json.dump(out, fh, indent=1)
    with open(os.path.join(p.out, p.prefix + "not-drawn.log"), "w", encoding="utf-8", newline="\n") as fh:
        fh.write(p.taps.adb("logcat", "-d", "-t", "20000", check_ok=False))
    return out["map"] or {}


def drawn(p, timeout=REST_S, since=None):
    """The map at rest, by the app's own doing: these looks ask for no frame. Seconds (from [since], else from now); else what it waits for, and not_drawn's files beside the output."""
    t0 = time.time()
    try:
        until("the map drawn", lambda: (p.ask("/health?repair=0").get("map") or {}).get("idle"), timeout)
        return round(time.time() - (since or t0), 1)
    except RuntimeError as e:
        m = not_drawn(p)
        keys = ("notIdleBecause", "pendingTiles", "animating", "fullyLoaded", "lastFrameFully", "msSinceCamera", "msSinceTile", "msSinceFrame")
        raise RuntimeError(f"{e}: {json.dumps({k: m.get(k) for k in keys})}")


def attach(p, server):
    try:
        p.dev.connect()
    except RuntimeError:
        p.dev.restart()
    files = p.taps.shell("run-as", fx.PACKAGE, "ls", "files/packs") or ""
    if ".pmtiles" in files:  # B would draw from it, and A would not download what it holds
        raise RuntimeError(f"{p.dev.serial} has a map file ({' '.join(files.split())}): boot it with android-emu.ps1 -NoPush")
    net = fx.network(p.dev, True)
    if not net["ok"]:
        raise RuntimeError(f"{p.dev.serial}: the network is not up: {net}")
    # Some boots never get their Wi-Fi (docs/findings/2026-10-10-emulator-share-direct-connect.md): such a phone finds no other.
    until(f"{p.dev.serial}'s Wi-Fi (without it a phone finds no other: boot it again)", lambda: "inet " in (p.taps.shell("ip", "-4", "addr", "show", "wlan0") or ""), 60, 2)
    p.ask("/firstrun/direct?on=0", "POST")
    p.ask("/settings?server=" + urllib.parse.quote(server, safe=""), "POST")
    p.ask("/share/stop", "POST")
    p.clear()
    p.close_files()


class Link:
    """The way from B to A through the PC: B says 10.0.2.2:<port>, the PC forwards it to A's share port."""

    def __init__(self, a, port):
        self.a, self.port, self.addr = a, port, f"10.0.2.2:{port}"

    def up(self):
        to = self.a.ask("/share/status").get("port")
        code, out = self.a.dev.adb("forward", f"tcp:{self.port}", f"tcp:{to}", timeout=30)
        if code:
            raise RuntimeError(f"the forward to the share port: {out.strip()}")

    def down(self):
        self.a.dev.adb("forward", "--remove", f"tcp:{self.port}", timeout=30)


def share(a, link):
    a.ask("/share/start", "POST")
    s = until("the share port", lambda: (lambda s: s if s.get("port") and s.get("code") else None)(a.ask("/share/status")), 30)
    link.up()
    return s["code"]


def transfer(b):
    t = b.ask("/share/peers").get("transfers") or []
    return t[-1] if t else {}


def passing(a, b, link, r):
    """The area from A to B: a stop by the user, a cut of the line, the end."""
    code = share(a, link)
    peer = b.ask(f"/share/peers/add?addr={link.addr}&code={code}", "POST")
    r["offered"] = peer.get("areas")
    b.ask("/share/start", "POST")
    r["frames"].append(b.rows("b-offer"))
    r["namesNothing"] = NAME not in json.dumps(peer) and "Longmire" not in json.dumps(peer)
    rows = peer.get("areas") or []
    if len(rows) != 1:
        raise RuntimeError(f"A offers {len(rows)} areas, not 1")
    get = f"/share/peers/area?peer={urllib.parse.quote(peer['device'])}&id={rows[0]['id']}"  # by the phone: its address changes

    b.ask(get, "POST")
    until("the first blocks", lambda: (transfer(b).get("written") or 0) >= 3 or transfer(b).get("state") in OVER, 120, 0.05)
    b.ask(get, "DELETE")
    r["stopped"] = until("the stop", lambda: (lambda t: t if t.get("state") in OVER else None)(transfer(b)), 60)
    r["frames"].append(b.rows("b-stopped"))

    # Again, at the PC's address, with no Share screen open. The way there is cut; the open screen then finds A at its own address.
    b.ask("/share/stop", "POST")
    b.ask(f"/share/peers/add?addr={link.addr}&code={code}", "POST")
    b.ask(get, "POST")
    had = r["stopped"].get("written") or 0
    until("more blocks", lambda: (transfer(b).get("written") or 0) >= 3 or transfer(b).get("state") in OVER, 120, 0.05)
    link.down()
    r["cut"] = until("the wait for the other phone", lambda: (lambda t: t if t.get("state") in ("waiting",) + OVER else None)(transfer(b)), 60, 0.1)
    time.sleep(6)
    b.ask("/share/start", "POST")
    r["frames"].append(b.rows("b-waiting"))
    end = r["end"] = until("the transfer's end", lambda: (lambda t: t if t.get("state") in OVER else None)(transfer(b)), 600)
    r["frames"] += [b.rows("b-done"), a.frame("a-serving")]
    r["moved"] = [r["cut"].get("peer"), end.get("peer")]
    r["serving"] = a.ask("/share/status").get("serving")
    bad = []
    if r["stopped"].get("state") != "cancelled":
        bad.append(f"the stopped transfer is {r['stopped'].get('state')}")
    if (end.get("held") or 0) < had:
        bad.append(f"the second Get found {end.get('held')} blocks here, not the first one's {had}")
    if r["cut"].get("state") != "waiting":
        bad.append(f"the cut transfer was {r['cut'].get('state')}, not waiting")
    if end.get("state") != "done" or not end.get("whole") or end.get("bad") or end.get("missing") or not end.get("cuts"):
        bad.append(f"the transfer ended {json.dumps({k: end.get(k) for k in ('state', 'whole', 'bad', 'missing', 'cuts', 'error')})}")
    if r["moved"][0] == r["moved"][1]:
        bad.append(f"the transfer went on at the same address, {r['moved'][0]}: following a phone to another one was not seen")
    if not r["namesNothing"]:
        bad.append("the list named the area")
    return bad


def older_ask(a, b, link, r):
    """What an app from before the blocks gets, asked by this one."""
    ask = lambda path: b.ask(f"/share/peers/ask?path={urllib.parse.quote(path, safe='')}")
    r["olderAsk"] = {p: ask(p) for p in ("/peer/areas", "/peer/catalog")}
    r["olderSaidHere"] = a.says(UPDATE_THERE)
    r["frames"].append(a.frame("a-older-asked"))
    bad = []
    rows = json.loads(r["olderAsk"]["/peer/areas"]["text"] or "{}").get("areas") or []
    if [x.get("name") for x in rows] != [UPDATE_HERE]:
        bad.append(f"an older app's list is {rows}")
    if not r["olderSaidHere"]:
        bad.append("the sharing phone's screen does not say that the other app is older")
    return bad


def using(a, b, link, r):
    """B alone with what it got."""
    a.ask("/share/stop", "POST")
    link.down()
    b.ask("/share/stop", "POST")
    net = fx.network(b.dev, False)
    if not net["ok"]:
        raise RuntimeError(f"B's network is not off: {net}")
    b.dev.restart()  # nothing kept in memory from A
    bad = []
    try:
        rec = next((x for x in b.areas() if x.get("name") == NAME), None)
        r["record"] = rec and {k: rec.get(k) for k in ("name", "state", "error", "bytes", "source")}
        if rec and (rec.get("source") or "").startswith("peer:"):
            bad.append("A is named as the area's own map source on B")
        if rec and abs((rec.get("bytes") or 0) - r["end"]["totalBytes"]) > 0.02 * r["end"]["totalBytes"]:
            bad.append(f"the area on B counts {rec.get('bytes')} bytes, {r['end']['totalBytes']} came")
        h = b.ask(f"/holdings?z=14&lat={LONGMIRE[0]}&lon={LONGMIRE[1]}")
        r["serves"] = {k: [(h.get(k) or {}).get("serves"), ((h.get(k) or {}).get("pick") or {}).get("copy")] for k in ("vector", "dem")}
        for z in (15, 13):
            b.ask(f"/camera?lat={LONGMIRE[0]}&lon={LONGMIRE[1]}&zoom={z}", "POST")
            r.setdefault("drawnS", {})[f"z{z}"] = drawn(b)
            time.sleep(2)
            r["frames"].append(b.frame(f"{b.prefix}b-map-z{z}"))
        # A phone too busy to make a tile within the 10 s that MapLibre waits by itself: the tile is late, not lost.
        b.ask("/cache/clear", "POST")
        b.ask(f"/debug/map/hold?kind=contours&z=15&ms={LATE_MS}&count={LATE_TILES}", "POST")
        moved = time.time()
        b.ask(f"/camera?lat={UPHILL[0]}&lon={UPHILL[1]}&zoom=15", "POST")
        try:
            r["drawnS"]["late tiles"] = drawn(b, since=moved)
        finally:
            r["held"] = b.ask("/debug/map/hold")["hold"]
            b.ask("/debug/map/hold?ms=0", "POST")
        bad += came_late(r["held"], r["drawnS"]["late tiles"], tile_story(b.ask("/stats/requests?limit=4096").get("lines") or []), UPHILL, 15)
        time.sleep(2)
        r["frames"].append(b.frame(f"{b.prefix}b-map-late-tiles"))
        j = b.ask(f"/route?from={LONGMIRE[0]},{LONGMIRE[1]}&to={UPHILL[0]},{UPHILL[1]}&mode=hike&wait=300000", "POST", 330)
        r["hikeM"] = (j.get("route") or {}).get("distanceM")
        time.sleep(2)
        r["frames"].append(b.frame(b.prefix + "b-hike"))
        hits = until("a place found", lambda: (b.dev.call(f"/search?q=Longmire&lat={LONGMIRE[0]}&lon={LONGMIRE[1]}", "GET", 60)[1] or {}).get("hits"), 120, 2.0)
        r["found"] = [x.get("name") for x in hits][:3]
        b.ask("/route/clear", "POST")
        b.ask("/areas/ui?open=1", "POST")
        time.sleep(2)
        r["frames"].append(b.frame(b.prefix + "b-offline-maps"))
        b.ask("/areas/ui?open=0", "POST")
    finally:
        r["lost"] = lost_tiles(b.taps.adb("logcat", "-d", check_ok=False))  # restart cleared the log
        fx.network(b.dev, True)
    if r["lost"]:
        bad.append(f"{len(r['lost'])} lines on tiles not loaded: {r['lost'][:3]}")
    if not rec or rec.get("state") != "done":
        bad.append(f"the area's record on B: {r['record']}")
    if not r.get("hikeM") or not 1500 < r["hikeM"] < 8000:
        bad.append(f"the hike is {r.get('hikeM')} m")
    if any(not v[1] for v in r["serves"].values()):
        bad.append(f"no copy serves the place: {r['serves']}")
    return bad


def using_again(a, b, link, r, times):
    """The transfer without its cuts and [using], anew each time: whether what comes and goes there does."""
    bad = []
    for n in range(1, times + 1):
        o = {"frames": r["frames"]}
        r.setdefault("rounds", []).append(o)
        b.prefix = f"round{n}-"
        b.clear()
        get_area(a, b, link)
        until("the transfer's end", lambda: transfer(b).get("state") in OVER, 600)
        o["end"] = transfer(b)
        try:
            bad += [f"round {n}: {x}" for x in using(a, b, link, o)]
        except RuntimeError as e:
            bad.append(f"round {n}: {e}")
        o.pop("frames")
    b.prefix = ""
    return bad


def get_area(a, b, link):
    """B adds A by the PC's address and taps Get on its one area; the job's route, to ask it again or stop it."""
    code = share(a, link)
    peer = b.ask(f"/share/peers/add?addr={link.addr}&code={code}", "POST")
    rows = peer.get("areas") or []
    if len(rows) != 1:
        raise RuntimeError(f"A offers {len(rows)} areas, not 1")
    get = f"/share/peers/area?peer={urllib.parse.quote(peer['device'])}&id={rows[0]['id']}"
    b.ask(get, "POST")
    return get


def ended(b):
    end = until("the transfer's end", lambda: (lambda t: t if t.get("state") in OVER else None)(transfer(b)), 600)
    return {k: end.get(k) for k in ("state", "whole", "blocks", "written", "held", "bad", "missing", "error")}


def by_name(p, name):
    return next((x for x in p.areas() if x.get("name") == name), None)


def source(p, server):
    p.ask("/settings?server=" + urllib.parse.quote(server, safe=""), "POST")


def download(p, name, at, radius):
    q = f"around={at[0]},{at[1]}&radiusM={radius}&detail=full&name={urllib.parse.quote(name)}"
    p.ask(f"/areas/download?{q}", "POST", 120)
    return until(f"the download of {name}", lambda: (lambda x: x if x and x.get("state") == "done" else None)(by_name(p, name)), 900, 2.0)["id"]


def remove(p, name):
    p.dev.call(f"/areas/{by_name(p, name)['id']}", "DELETE", 300)
    until(f"{name} gone", lambda: not by_name(p, name), 120)


def tiles_around(at, radius, margin=1):
    """Each tile of z8 to z14 over the box around a circle, and [margin] more on every side."""
    dlat = radius / 111_320.0
    dlon = dlat / math.cos(math.radians(at[0]))
    for z in range(8, 15):
        def xy(lat, lon):
            n, la = 1 << z, math.radians(lat)
            return int((lon + 180) / 360 * n), int((1 - math.asinh(math.tan(la)) / math.pi) / 2 * n)
        (x0, y0), (x1, y1) = xy(at[0] + dlat, at[1] - dlon), xy(at[0] - dlat, at[1] + dlon)
        for x in range(x0 - margin, x1 + margin + 1):
            for y in range(y0 - margin, y1 + margin + 1):
                yield z, x, y


def served(p):
    """{layer/z/x/y: hash} of what the app's own tile routes give around B's own area at that very zoom: none that was cut from a wider one."""
    out = {}
    for layer, ext in (("osm", "pbf"), ("dem", "png")):
        for z, x, y in tiles_around(UPHILL, OWN_RADIUS_M):
            url = f"http://127.0.0.1:{p.dev.port}/{layer}/{z}/{x}/{y}.{ext}?t={p.dev.token}"
            try:
                with urllib.request.urlopen(url, timeout=60) as a:
                    body = a.read()
                    if a.status == 200 and body and not a.headers.get("X-Dystopo-Wider-Zoom"):
                        out[f"{layer}/{z}/{x}/{y}"] = hashlib.sha256(body).hexdigest()[:16]
            except urllib.error.HTTPError as e:
                if e.code >= 500:
                    raise RuntimeError(f"/{layer}/{z}/{x}/{y}: HTTP {e.code}")
    return out


def alone(b, what, r, o, base):
    """B's own area with the network off and the app started anew; against [base], what it served when it was there alone (filled where empty). Problems."""
    net = fx.network(b.dev, False)
    if not net["ok"]:
        raise RuntimeError(f"B's network is not off: {net}")
    bad = []
    try:
        b.dev.restart()
        rec = by_name(b, OWN)
        got = served(b)
        blocks = b.ask(f"/blocks?area={rec['id']}")
        w = o[what] = {"record": {k: rec.get(k) for k in ("state", "error")}, "tiles": len(got), "blocks": blocks.get("area") or {k: blocks.get(k) for k in ("osm", "dem")}}
        if not base:
            base.update(got)
        else:
            gone = sorted(set(base) - set(got))
            w["missing"], w["changed"] = len(gone), sum(1 for k in base if k in got and got[k] != base[k])
            if gone:
                bad.append(f"{what}: {len(gone)} of the {len(base)} tiles of B's own area are not served any more: {gone[:6]}")
            b.ask(f"/camera?lat={UPHILL[0]}&lon={UPHILL[1]}&zoom=12.5", "POST")
            drawn(b)
            time.sleep(2)
            r["frames"].append(b.frame("b-own-" + what.replace(" ", "-")))
            j = b.ask(f"/route?from={LONGMIRE[0]},{LONGMIRE[1]}&to={UPHILL[0]},{UPHILL[1]}&mode=hike&wait=300000", "POST", 330)
            w["hikeM"] = (j.get("route") or {}).get("distanceM")
            b.ask("/route/clear", "POST")
            hits = until("a place found", lambda: (b.dev.call(f"/search?q=Longmire&lat={LONGMIRE[0]}&lon={LONGMIRE[1]}", "GET", 60)[1] or {}).get("hits"), 120, 2.0)
            w["found"] = [x.get("name") for x in hits][:3]
            if not w["hikeM"] or not 1500 < w["hikeM"] < 8000:
                bad.append(f"{what}: the hike is {w['hikeM']} m")
            b.ask(f"/camera?lat={AWAY[0]}&lon={AWAY[1]}&zoom=4", "POST")
        if rec.get("state") != "done":
            bad.append(f"{what}: B's own area is {rec.get('state')}")
        if not any(k.startswith("osm/14") for k in got) or not any(k.startswith("dem/") for k in got):
            bad.append(f"{what}: {len(got)} tiles are served, not both kinds to the deepest")
    finally:
        fx.network(b.dev, True)
    return bad


def replaced(o):
    """Problems, unless A's blocks took the place of B's own, layer by layer; [o]'s counts are of the tiles in the blocks of B's own area alone."""
    bad = [] if o.get("older") else ["none of B's own blocks was made older, so nothing says that A's were the better ones"]
    for layer in ("osm", "dem"):
        first, then = (o[k]["blocks"][layer]["versions"] for k in ("own alone", "with the received one"))
        ours = {k.split("@")[0] for k in first if "/" in k}  # an opened file's has no source before a slash
        had = sum(n for k, n in first.items() if k.split("@")[0] in ours)
        left = sum(n for k, n in then.items() if k.split("@")[0] in ours)
        came = sum(n for k, n in then.items() if k.startswith("phone-"))
        if not had or left * 2 > had or came * 2 < had:
            bad.append(f"{layer}: B's own area had {had} tiles in blocks of its own, and beside the received one {left}, with {came} in A's: not replaced")
    return bad


def fetched_little(o):
    """Problems, unless B's download over the received area left A's blocks there and fetched far fewer than that download does alone ([o] "older": all its blocks)."""
    def files(origin, layer=None):
        return sum(s["files"] for s in o["setsAfterDownload"] if s["origin"] == origin and layer in (None, s["layer"]))
    bad = [f"{layer}: none of A's blocks is left after B's download over them" for layer in ("osm", "dem") if not files("peer", layer)]
    if files("source") * 2 >= (o.get("older") or 0):
        bad.append(f"B's download over the received area left {files('source')} blocks of the source, and {o.get('older')} where it was alone: not fewer than half")
    return bad


def beside_own(a, b, link, server, r):
    """An area of B's own over a part of A's: what it counts as here it can read, whoever brought it and whatever is removed since."""
    o = r["own"] = {}
    bad = []
    b.clear()
    b.ask(f"/camera?lat={AWAY[0]}&lon={AWAY[1]}&zoom=4", "POST")  # a view of the ground would leave tiles of its own there

    # B's own first, and older than A's, which so takes its blocks' place.
    source(b, server)
    own = download(b, OWN, UPHILL, OWN_RADIUS_M)
    base = {}
    bad += alone(b, "own alone", r, o, base)
    o["older"] = len(b.ask(f"/areas/fixture/older?id={own}&blocks=100000", "POST", 300).get("blocks") or [])
    source(b, "")
    get_area(a, b, link)
    o["get"] = ended(b)
    if o["get"]["state"] != "done" or not o["get"]["whole"] or not o["get"]["written"]:
        bad.append(f"beside B's own area the transfer ended {o['get']}")
    bad += alone(b, "with the received one", r, o, base)
    bad += replaced(o)
    remove(b, NAME)
    bad += alone(b, "the received one removed", r, o, base)

    # The other order: A's first, B's own downloaded over it, which fetches only what is not here.
    b.clear()
    get_area(a, b, link)
    o["getFirst"] = ended(b)
    source(b, server)
    download(b, OWN, UPHILL, OWN_RADIUS_M)
    o["setsAfterDownload"] = [{k: g.get(k) for k in ("origin", "layer", "files")} for g in b.ask("/blocks").get("sets") or []]
    bad += fetched_little(o)
    bad += alone(b, "downloaded over the received one", r, o, base)
    remove(b, NAME)
    bad += alone(b, "downloaded over it and it removed", r, o, base)
    source(b, "")
    b.clear()
    return bad


def killed(a, b, link, r):
    """B's app does not live through the transfer: the area stays unfinished, Get finishes it, or Remove leaves nothing."""
    o = r["killed"] = {}
    bad = []

    def cut_short(what):
        b.clear()
        get_area(a, b, link)
        until("the first blocks", lambda: (transfer(b).get("written") or 0) >= 12 or transfer(b).get("state") in OVER, 120, 0.05)
        o[what] = {"state": transfer(b).get("state"), "written": transfer(b).get("written")}
        b.dev.restart()
        rec = by_name(b, NAME)
        o[what]["record"] = rec and {k: rec.get(k) for k in ("state", "error")}
        if o[what]["state"] != "running" or not rec or rec.get("state") != "partial":
            bad.append(f"a transfer that B's app did not live through: {o[what]}")
        return b.ask("/blocks").get("sets") or []

    cut_short("thenGet")
    get_area(a, b, link)
    o["get"] = ended(b)
    rec = by_name(b, NAME)
    if o["get"]["state"] != "done" or not o["get"]["whole"] or (o["get"]["held"] or 0) < o["thenGet"]["written"] or not rec or rec.get("state") != "done":
        bad.append(f"the second Get ended {o['get']}, {rec and rec.get('state')}")
    if not cut_short("thenRemove"):
        bad.append("no block was here before the Remove")
    remove(b, NAME)
    left = lambda: [g for g in b.ask("/blocks").get("sets") or [] if g.get("files")]
    try:
        until("the blocks gone", lambda: not left(), 60)
    except RuntimeError:
        bad.append(f"blocks left after Remove: {json.dumps(left())[:300]}")
    return bad


def of_files(p):
    """What the block store has of opened files: {owner layer: files}."""
    return {f"{g['owner']} {g['layer']}": g.get("files") for g in p.ask("/blocks").get("sets") or [] if g.get("origin") == "file"}


def opened(a, b, link, r, files):
    """T585: both phones open the same map file, whose area is not the other phone's to have; on B it lies where the area arrives again."""
    out = r["opened"] = {}
    bad = []
    for key, p in (("a", a), ("b", b)):
        folder = f"/sdcard/Android/data/{fx.PACKAGE}/files/two-phones"
        p.dev.shell(f"mkdir -p {folder}")
        names = []
        for f in files:
            code, said = p.dev.adb("push", f, f"{folder}/{os.path.basename(f)}", timeout=120)
            if code:
                raise RuntimeError(f"push: {said.strip()[-300:]}")
            names.append(f"two-phones/{os.path.basename(f)}")
        p.ask("/packs/import?" + urllib.parse.urlencode({"dem": names[0], "osm": names[1], "name": "T586-opened"}), "POST", 180)

        def unpacked():
            l = p.ask("/areas/files").get("areas") or []
            return l if l and all(x.get("first") for y in l for x in y["archives"]) else None
        until("the file unpacked", unpacked, 300, 2.0)
        p.dev.shell(f"rm -r {folder}")
        out[key] = of_files(p)
    b.clear()
    until("the first copy of the area gone", lambda: not any(g.get("origin") == "peer" for g in b.ask("/blocks").get("sets") or []), 120)
    out["afterRemove"] = of_files(b)
    get_area(a, b, link)  # which wants one area: A's opened file is none of them
    end = out["end"] = ended(b)
    out["after"] = of_files(b)
    out["records"] = [{k: x.get(k) for k in ("name", "state", "pack", "source", "error")} for x in b.ask("/areas").get("areas") or []]
    b.ask("/areas/ui?open=1", "POST")
    time.sleep(3)
    r["frames"].append(b.frame("b-beside-a-file"))
    b.ask("/areas/ui?open=0", "POST")
    if not out["b"] or not out["a"]:
        bad.append("an opened file has no blocks")
    if not out["b"] == out["afterRemove"] == out["after"]:
        bad.append(f"the opened file's blocks on B changed: {out['b']}, {out['afterRemove']}, {out['after']}")
    if end.get("state") != "done" or not end.get("whole") or not end.get("written") or end.get("bad") or end.get("missing"):
        bad.append(f"beside an opened file the transfer ended {out['end']}")
    return bad


def older_app(a, b, link, apk):
    """A published app on B beside the debug one, by taps: it asks A, and A asks it."""
    name = re.sub(r"[^a-z0-9.]+", "-", os.path.basename(apk).lower()).removesuffix(".apk")
    o, bad = {"apk": name, "frames": []}, []
    t, names = b.taps, fx.ad.NamesOff(b.dev.exe, b.dev.serial)
    b.dev.shell(f"am force-stop {fx.PACKAGE}")
    names.off()  # a published app asks the public map's host by itself
    try:
        t.adb("uninstall", RELEASE, check_ok=False)
        if "Success" not in t.adb("install", apk, timeout=300):
            raise RuntimeError(f"{name} was not installed")
        code = share(a, link)
        t.adb("logcat", "-c")
        t.shell("am", "start", "-n", fx.ad.activity(RELEASE))
        n, _ = t.wait_for(r"^(While using the app|Only this time|Allow)$", 30)
        if n:
            t.tap(n)
        t.shell("am", "start", "-n", fx.ad.activity(RELEASE), "-a", "android.intent.action.VIEW", "-d", f"'dystopo://share?addr={link.addr}&code={code}'")

        def see(pattern, swipes=6):
            for i in range(swipes + 1):
                n, nodes = t.wait_for(pattern, 4)
                if n and n["bounds"] and n["bounds"][3] < 2100:  # clear of the buttons at the screen's end
                    return n
                t.shell("input", "swipe", "540", "1700", "540", "1100", "500")
            raise RuntimeError(f"{name} does not show {pattern!r} (texts: {t.texts(nodes)[:40]})")

        def frame(what):
            o["frames"].append(b.frame(f"{name}-{what}"))

        t.wait_for(r"^Close$", 30)
        frame("share-screen")
        own = " ".join(t.texts())
        t.tap(see(r"^Use its maps$"))
        see("^" + re.escape(UPDATE_HERE), 8)
        frame("asks-new")
        o["sees"] = [x for x in t.texts() if "Dystopo" in x or "map" in x.lower()]
        nodes = t.nodes()
        row = t.find("^" + re.escape(UPDATE_HERE), nodes)
        gets = [x for x in nodes if x["text"] == "Get" and x["bounds"] and abs(x["bounds"][1] - row["bounds"][1]) < 200]
        if gets:
            t.tap(gets[0])
            time.sleep(3)
            frame("tapped-get")
            o["afterGet"] = [x for x in t.texts() if "area" in x.lower() or "Update" in x or "HTTP" in x]
        a.scroll(False)
        o["newSays"] = a.says(UPDATE_THERE)
        o["frames"].append(a.frame(f"new-asked-by-{name}"))

        # The other way round: the older app shares, the new one asks.
        link.down()
        a.ask("/share/stop", "POST")
        m = re.search(r"\b([0-9A-Z]{4})[ -]?([0-9A-Z]{4})[ -]?([0-9A-Z]{4})[ -]?([0-9A-Z]{4})\b", own)
        if not m:
            raise RuntimeError(f"no code on {name}'s Share screen: {own[:400]}")
        t.adb("forward", f"tcp:{link.port}", "tcp:8841")
        peer = a.ask(f"/share/peers/add?addr={link.addr}&code={''.join(m.groups())}", "POST")
        o["newAsks"] = {k: peer.get(k) for k in ("state", "older", "areas", "error")}
        a.ask("/share/start", "POST")
        o["newShows"] = a.says(UPDATE_OTHER, 4)
        for _ in range(5):
            if o["newShows"]:
                break
            a.taps.shell("input", "swipe", "540", "1700", "540", "900", "300")
            o["newShows"] = a.says(UPDATE_OTHER, 4)
        o["frames"].append(a.frame(f"new-asks-{name}"))
        crash = t.adb("logcat", "-d", "-b", "crash", check_ok=False)
        o["crashed"] = "FATAL" in crash or not fx.ad.app_pid(b.dev.exe, b.dev.serial, RELEASE)
        if o["crashed"]:
            bad.append(f"{name} crashed: {crash[-400:]}")
        if not o["newSays"]:
            bad.append(f"the new app's screen does not say that {name} is older")
        if peer.get("older") is not True or not o["newShows"]:
            bad.append(f"the new app does not say that {name} is older when it asks it")
    except Exception as e:
        bad.append(f"{type(e).__name__}: {e}"[:600])
        o["frames"].append(b.frame(f"{name}-failed"))
    finally:
        t.adb("forward", "--remove", f"tcp:{link.port}", check_ok=False)
        t.adb("uninstall", RELEASE, check_ok=False)
        names.back()
    return o, bad


def main(argv=None):
    env = os.environ
    ap = argparse.ArgumentParser(description="T586: map areas from one emulator to another")
    ap.add_argument("--a", default=f"{env.get('VERIFY_SERIAL', '')}:{env.get('VERIFY_PORT', '')}", help="the sharing phone, <serial>:<host port>")
    ap.add_argument("--b", default=env.get("TWO_PHONES_B", ""), help="the receiving phone, <serial>:<host port>")
    ap.add_argument("--server", default="http://10.0.2.2:8765", help="the server A downloads from, as the phone names it")
    ap.add_argument("--link", type=int, default=0, help="the host port of the way between them (default: A's port + 1)")
    ap.add_argument("--out", default=env.get("VERIFY_OUT") or os.path.join("out", "two-phones"))
    ap.add_argument("--old-apk", action="append", default=[], help="a published app's APK, to ask A and be asked by it; may be given more than once")
    ap.add_argument("--open-dem", help="an elevation file over Longmire (rainier-dem-small.pmtiles) both phones open, with --open-osm (rainier-outdoors.pmtiles)")
    ap.add_argument("--open-osm")
    ap.add_argument("--only-older", action="store_true", help="the --old-apk part alone")
    ap.add_argument("--only-own", action="store_true", help="B's own area beside the received one, and the killed transfer, alone")
    ap.add_argument("--only-using", type=int, default=0, metavar="TIMES", help="a whole transfer and what B does with it with the network off, that many times, alone")
    ap.add_argument("--keep-area", action="store_true", help="A's area of an earlier run is used again")
    args = ap.parse_args(argv)
    try:
        (sa, pa), (sb, pb) = phone_of(args.a), phone_of(args.b)
        if sa == sb:
            raise ValueError("two phones, not one")
        if not re.fullmatch(r"http://10\.0\.2\.2:\d+", args.server):
            raise ValueError(f"--server must be the PC's own, http://10.0.2.2:<port>, not {args.server!r}")
        if bool(args.open_dem) != bool(args.open_osm) or args.open_dem and not (os.path.isfile(args.open_dem) and os.path.isfile(args.open_osm)):
            raise ValueError("--open-dem and --open-osm: two files that are there")
        for apk in args.old_apk:
            if not os.path.isfile(apk):
                raise ValueError(f"--old-apk: no file {apk!r}")
    except ValueError as e:
        ap.error(str(e))
    os.makedirs(args.out, exist_ok=True)
    r = {"schema": 1, "part": "two-phones", "frames": [], "problems": []}
    a, b = Phone(sa, pa, args.out), Phone(sb, pb, args.out)
    link = Link(a, args.link or pa + 1)
    try:
        if args.keep_area:
            a.dev.connect()
        else:
            attach(a, args.server)
        attach(b, "")
        if not any(x.get("name") == NAME and x.get("state") == "done" for x in a.areas()):
            q = f"around={LONGMIRE[0]},{LONGMIRE[1]}&radiusM={RADIUS_M}&detail=full&name={urllib.parse.quote(NAME)}"
            a.ask(f"/areas/download?{q}", "POST", 120)
            until("A's download", lambda: any(x.get("name") == NAME and x.get("state") == "done" for x in a.areas()), 900, 2.0)
        if args.only_using:
            r["problems"] += using_again(a, b, link, r, args.only_using)
        elif args.only_own:
            r["problems"] += beside_own(a, b, link, args.server, r)
            r["problems"] += killed(a, b, link, r)
        elif not args.only_older:
            r["problems"] += passing(a, b, link, r)
            r["problems"] += older_ask(a, b, link, r)
            r["problems"] += using(a, b, link, r)
            r["problems"] += beside_own(a, b, link, args.server, r)
            r["problems"] += killed(a, b, link, r)
            if args.open_dem:
                r["problems"] += opened(a, b, link, r, [args.open_dem, args.open_osm])
        for apk in args.old_apk:
            o, bad = older_app(a, b, link, apk)
            r.setdefault("olderApps", []).append(o)
            r["problems"] += bad
    except Exception as e:
        r["error"] = f"{type(e).__name__}: {e}"[:600]
    finally:
        for step in (link.down, lambda: a.dev.call("/share/stop", "POST"), lambda: b.dev.call("/share/stop", "POST")):
            try:
                step()
            except Exception:
                pass
    r["ok"] = not r.get("error") and not r["problems"]
    with open(os.path.join(args.out, "two-phones.json"), "w", encoding="utf-8", newline="\n") as fh:
        json.dump(r, fh, indent=1)
    print(json.dumps(r))
    return 0 if r["ok"] else 1


if __name__ == "__main__":
    sys.exit(main())
