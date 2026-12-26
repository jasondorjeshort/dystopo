#!/usr/bin/env python3
"""T571: the sweep's part `areas`: the device steps of the offline areas kept as tiles (ADR 0089's wave), debug build.

    python -I tools/areas-part.py --serial emulator-5574 --port 9071 --server http://10.0.2.2:8698 [--steps circle-full,...]
                                  [--circle-runs 3] [--open-runs 3] [--out out/areas/areas.json]

Prints one JSON object (and writes it to --out): `steps`, each with `step`, `ok`, `error` and its figures. Exit 0 when every
step is ok. Emulators only: the part deletes the area records it finds that are no region map's.

A task adds a step as a function between `# Tnn` and `# end Tnn`, `def step_x(ctx)` returning its dict (`ok` last), and a line
in STEPS. **A step leans on no other**: it calls `ctx.only(...)` for the areas it needs, which fetches what is not there, so
`--steps` runs any one alone and a reboot between two (tools/android_emu_reboot.py) costs nothing but time.

What is pinned, since an earlier part or the clock could move a figure (`setup` in the report says what was found; what can
be is put back at the end):
- the source: --server, the direct sources off (`POST /firstrun/direct?on=0`) before it is set. No server is an error: the
  part never reads the public map host.
- the maps over Rainier are switched off (a tile a map holds is not fetched), the trips' corridor width is 0 (a corridor is
  a pinned area too) and other tile areas are removed; the tile cache is emptied, pinned tiles too, before each circle.
- the clock: an opening may refresh offline maps by itself, by the day's count (`keepMapsUpToDate`), which would fetch or load the
  phone during a figure: set to `tap`. Nothing else in the steps reads the date.
- the ground: `route-pieces` (T578c) also downloads circle D, at Lake McDonald in the public area `glacier-park`, when an offline map
  lies over circle W; `search-lakes` needs the vector tiles there too. Before anything is deleted the server is asked which vector
  and elevation tiles it holds for the step's circles (`GET /live/sources`, which fetches none), and when one is lacking that step is
  skipped, with what is lacking as its reason. `joined` (T578d) is asked for in the same way: circles D and W, and the few z7 tiles
  between them; it is skipped too where a map in use lies over circle D, and
  red when the server took a tile from the public map host meanwhile.
- the public map host is never asked, so start the server cut off from it (Windows; DEVTOOL_OPTS is read by devtool.bat):
      DEVTOOL_OPTS=-Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=9 -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=9
        "-Dhttp.nonProxyHosts=localhost|127.*|prd-tnm.s3.amazonaws.com|tnmaccess.nationalmap.gov|copernicus-dem-30m.s3.amazonaws.com"
  (one line): nothing listens on port 9, and only the elevation hosts are reached past it. Ask such a server for `/version` once: it
  then knows from its own copy which build of the vector map it holds, and until then it reports every cached tile as lacking.
- text size, display size and rotation are what tools/sweep.ps1 sets; the day palette is set here (`cmd uimode night no`).
- the tile store's own state: files a clear leaves (tiles the index does not list) are deleted with the app stopped (`orphans`
  counts them), and the held view starts from a store made new. Before T593 a clear, the same tiles again and a kill left such
  files; `clear-restart` is that sequence.
- the held view: airplane mode and the process stopped before each opening. The first opening (`first`) also walks the new store
  and makes the view's contours, which the store then keeps, so it stands apart from `runs`. Times are the device's own
  clock and depend on the PC's load: only their presence is asserted.
"""
import argparse
import base64
import importlib.util
import json
import math
import os
import re
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)  # python -I leaves the script's folder off the path


def _load(name, file):
    spec = importlib.util.spec_from_file_location(name, os.path.join(HERE, file))
    m = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(m)
    return m


fx = _load("two_maps_fixture", "two-maps-fixture.py")
emu_reboot = _load("android_emu_reboot", "android_emu_reboot.py")

STORE = "no_backup/tiles"  # the tile cache under the app's data folder (OnlineService.storeDir)
RADIUS_M = 5000
DETAIL = "full"
# Two circles in the public area `rainier` (areas.json), their centres 3.8 km apart, so they overlap.
CIRCLES = {"A": (46.853, -121.76), "B": (46.853, -121.71),
           "W": (46.755, -121.815), "E": (46.770, -121.715),  # T578a: Longmire, Reflection Lakes; one trail joins them
           "D": (48.580, -113.925)}  # T578c: Lake McDonald, in the public area `glacier-park`: ground no map of Rainier covers
# T578c: the zooms of a circle that is no map detail: circle D takes the map tiles that pieces are built of and, as the areas of
# `search-lakes`, elevation at z8 alone (a piece needs none), so nobody is asked for elevation there: at 48.58 N Canada's host would be too.
CIRCLE_ZOOMS = {"D": (8, 14, 8)}
PIECES_HIKE = ((46.7500, -121.8120), (46.7690, -121.7270))  # T578a: Longmire, in W alone, to Reflection Lakes, in E alone
PIECES_HIKE_M = 9346  # its length on the Rainier map, by the Wonderland Trail
MAP_OWN = 100  # more tiles than the map on screen puts in the store by itself (50 the most seen)
TILE_ROUTES = ("dem", "osm", "contours", "shade")
ENDED = ("done", "partial", "failed", "refused", "cancelled")  # a partial would go on by itself minutes later: here it is a failure


# ---------- pure helpers (tools/test_areas_part.py) ----------

def parse_store(text):
    """{path: (bytes, allocated bytes)} from `stat -c "%s %b %n"` lines; %b counts 512-byte blocks."""
    out = {}
    for line in text.splitlines():
        m = re.fullmatch(r"(\d+) (\d+) (\S.*)", line.strip())
        if m:
            out[m.group(3)] = (int(m.group(1)), int(m.group(2)) * 512)
    return out


def listing(code, text):
    """The files of a listing of the tile store. A failed one is an error, never an empty store, unless what is missing is the
    store itself or a file deleted while it ran ("No such file")."""
    if code != 0 and "No such file" not in text:
        raise RuntimeError(f"listing the tile store: exit {code}: {text.strip()[-200:]}")
    return parse_store(text)


def total(files):
    """{"tiles", "bytes", "diskBytes"} of a store listing."""
    return {"tiles": len(files), "bytes": sum(b for b, _ in files.values()), "diskBytes": sum(d for _, d in files.values())}


def less(a, b):
    """The files of a that b lacks."""
    return {k: v for k, v in a.items() if k not in b}


def overlap_problems(only_a, both, after):
    """What the removal of B did wrong whatever the store's shape: a tile of A gone, nothing freed. What only B held and is
    still there is a figure (`leftBehind`), not a failure: before ADR 0089's blocks a removal deletes the tiles of the
    area's plan and leaves the rest of the whole cells its download fetched to the cache budget, unpinned."""
    out = []
    gone = less(only_a, after)
    if not only_a:
        out.append("the first area holds nothing")
    if gone:
        out.append(f"{len(gone)} tiles of the area kept are gone")
    if not less(both, only_a):
        out.append("the second area added no tile")
    if not less(both, after):
        out.append("the removal freed nothing")
    return out


def process_start_ms(stat, uptime, now_ns):
    """The wall clock (ms) a process started at: /proc/<pid>/stat's 22nd field is in hundredths of a second since the boot."""
    fields = stat.rsplit(")", 1)[1].split()  # the name in brackets may hold spaces; the state is field 3
    return int(now_ns) / 1e6 - (float(uptime.split()[0]) - int(fields[19]) / 100.0) * 1000.0


def iso_ms(ts):
    """java.time.Instant's text as epoch ms (it leaves out a zero fraction)."""
    from datetime import datetime, timezone
    m = re.fullmatch(r"(\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d)(?:\.(\d+))?Z", ts)
    if not m:
        raise ValueError(f"not an instant: {ts}")
    base = datetime.strptime(m.group(1), "%Y-%m-%dT%H:%M:%S").replace(tzinfo=timezone.utc).timestamp()
    return base * 1000 + float("0." + (m.group(2) or "0")) * 1000


def tiles_of(lines, start_ms):
    """The map's tile requests of a request log: counts, who answered, the first asked and the last answered after start_ms."""
    t = [ln for ln in lines if ln.get("route") in TILE_ROUTES]
    count = lambda key: {str(k): sum(1 for x in t if x.get(key) == k) for k in sorted({x.get(key) for x in t}, key=str)}
    ends = [iso_ms(x["ts"]) + x.get("ms", 0) for x in t]
    last = t[ends.index(max(ends))] if t else {}
    answers = {}
    for x in t:
        got = answers.setdefault(x["route"], {})
        got[str(x.get("status"))] = got.get(str(x.get("status")), 0) + 1
    return {"tiles": len(t), "routes": count("route"), "statuses": count("status"), "from": count("pack"),
            "answers": answers, "wider": sum(1 for x in t if x.get("widerZoom") is not None),
            "firstAskedMs": round(min(iso_ms(x["ts"]) for x in t) - start_ms) if t else None,
            "lastTileMs": round(max(ends) - start_ms) if t else None,
            "tilesMs": round(max(ends) - min(iso_ms(x["ts"]) for x in t)) if t else None, "lastTile": last.get("path")}


def held_problems(t, source, fetches):
    """What says a view's tiles ([tiles_of]) did not all come from the store: elevation and vector each asked for and answered
    200 (a contour tile may be a 204, no line in it) at their own zoom, by an area, the cache or [source], and [fetches], the
    tiles the process took from the network, 0. The log's `online:<source key>` is a stored tile as well as a fetched one."""
    bad = []
    for route in ("dem", "osm"):
        got = t["answers"].get(route) or {}
        if not got or set(got) != {"200"}:
            bad.append(f"{route} tiles answered {got}")
    rest = {r: s for r, s in t["answers"].items() if r not in ("dem", "osm") and set(s) - {"200", "204"}}
    if rest:
        bad.append(f"tiles answered {rest}")
    other = {k: n for k, n in t["from"].items() if k not in ("cache", f"online:{source}") and not k.startswith("area:")}
    if other:
        bad.append(f"tiles from {other}, not the store of {source}")
    if t["wider"]:
        bad.append(f"{t['wider']} tiles cut from a wider zoom")
    if fetches != 0:
        bad.append(f"the network gave {fetches} tiles")
    return bad


def clear_restart_problems(r):
    """T593: what a start after a clear, the same tiles again and a stop got wrong."""
    out = []
    if not r["fromSnapshot"]:
        out.append("the start walked the store: it proves nothing about the journal")
    if r["indexEntries"] < r["filesAfter"]:
        out.append(f"the index lists {r['indexEntries']} of {r['filesAfter']} files")
    if (r["pinnedAfter"]["tiles"] or 0) < r["planned"]:
        out.append(f"{r['pinnedAfter']['tiles']} of the area's {r['planned']} tiles pinned after the start")
    if r["leftByClear"] > MAP_OWN:
        out.append(f"{r['leftByClear']} files left by a clear")
    return out


def parse_steps(text):
    names = [s for s in (text or "").split(",") if s] or list(STEPS)
    bad = [s for s in names if s not in STEPS]
    if bad:
        raise ValueError(f"no step {', '.join(bad)}; the steps are {', '.join(STEPS)}")
    return names


# ---------- the device ----------

class Ctx:
    def __init__(self, dev, server, out_dir, circle_runs, open_runs, other=""):
        self.dev, self.server, self.out_dir, self.circle_runs, self.open_runs = dev, server, out_dir, circle_runs, open_runs
        self.other = other  # T580: a second server, for `search-other-server`
        self.orphans, self.maps_off = [], []

    def ask(self, path, method="GET", timeout=60):
        """The route's JSON; an error is raised, never read as an empty answer."""
        st, j, err = self.dev.call(path, method, timeout)
        if err or j is None:
            raise RuntimeError(f"{method} {path.split('?')[0]}: {err or 'no answer'} {json.dumps(j)[:200] if j else ''}".strip())
        return j

    def until(self, what, read, timeout, poll=0.5):
        t0 = time.time()
        while True:
            v = read()
            if v:
                return v
            if time.time() - t0 >= timeout:
                raise RuntimeError(f"{what}: not within {timeout:g} s")
            time.sleep(poll)

    def store(self):
        code, out = self.dev.runas(f'find {STORE} -type f -exec stat -c "%s %b %n" {{}} +', timeout=180)
        return listing(code, out)

    def areas(self):
        return self.ask("/areas")

    def tile_areas(self):
        return [r for r in self.areas().get("areas") or [] if not r.get("pack")]

    def pinned(self):
        c = self.areas().get("cache") or {}
        return {"tiles": c.get("pinnedEntries"), "bytes": c.get("pinnedBytes")}

    def ready(self):
        """The server read as online and the tile store's index whole: a clear deletes what the index lists, and right after a
        start it does not list everything."""
        def online():
            f = self.ask("/online").get("fetcher") or {}
            return f.get("server") == self.server and f.get("state") == "online"
        self.until(f"GET /online online at {self.server}", online, 60)
        self.until("the tile store's index", lambda: (lambda c: c.get("pinsAttached") and (c.get("index") or {}).get("state") == "ready")(
            self.areas().get("cache") or {}), 120)

    def wipe(self):
        """The tile store, its index and its cell ledger deleted with the app stopped, and the app started again."""
        self.dev.adb("shell", "am", "force-stop", fx.PACKAGE, timeout=30)
        code, out = self.dev.runas(f"rm -rf {STORE} {STORE}.*; ls no_backup", timeout=120)
        if any(n.startswith("tiles") for n in out.split()):
            raise RuntimeError(f"the tile store is still there: {out.strip()[:200]}")
        self.dev.restart()
        self.ready()

    def clear(self):
        """No tile area and an empty tile store, the camera at z14 inside circle A: the map's own requests, which go into the
        same store, are then for tiles the circles hold. A download still running is stopped first; it takes its own record
        away."""
        self.ready()
        if self.ask("/areas/download").get("state") not in (None, "idle", *ENDED):
            self.ask("/areas/download", "DELETE")
            self.until("the running download's stop", lambda: self.ask("/areas/download").get("state") in ENDED, 60)
        for r in self.tile_areas():
            st, _, err = self.dev.call(f"/areas/{r['id']}", "DELETE", 300)
            if err and st != 404:
                raise RuntimeError(f"removing area {r['id']}: {err}")
        self.until("every tile area gone", lambda: not self.tile_areas(), 60)
        self.ask("/online/cache/clear?pinned=1", "POST", 300)
        left = len(self.store())
        if left > MAP_OWN:
            self.orphans.append(left)
            self.wipe()
        self.look(14)
        self.still()

    def still(self):
        """The map asks for nothing more: no tile pending and none answered for 3 s. Not its `idle`: on a phone just made,
        after its map was switched off in the running app, MapLibre stayed `notFullyLoaded` past 60 s with none pending."""
        def quiet():
            m = self.ask("/health").get("map") or {}
            return m.get("styleLoaded") and m.get("pendingTiles") == 0 and (m.get("msSinceTile") is None or m["msSinceTile"] >= 3000)
        self.until("the map's last tile", quiet, 60)

    def save_index(self):
        """The tile store's index written now, and its journal begun anew."""
        def generation():
            return self.ask("/debug/cache")["online"]["snapshot"].get("generation") or 0
        was = generation()
        self.ask("/debug/cache/snapshot?save=1&force=1", "POST")
        self.until("the index's write", lambda: generation() > was, 60)

    def held(self):
        """The store with only what an area holds: a tile the map asked for beside the areas is unpinned, and goes first."""
        self.ask("/online/cache/clear", "POST", 300)
        return self.store()

    def look(self, zoom):
        lat, lon = CIRCLES["A"]
        self.ask(f"/camera?lat={lat}&lon={lon}&zoom={zoom}", "POST")

    def key(self):
        """The name the pinned server's copies start with."""
        return next(s["key"] for s in (self.ask("/online").get("fetcher") or {}).get("sources") or [] if s.get("url") == self.server) + "/"

    def maps_here(self):
        """The offline maps setup switched off: those over circle A, whose box holds Paradise too where they are Rainier's."""
        return list(self.maps_off)

    def query(self, name, detail=DETAIL):
        lat, lon = CIRCLES[name]
        zooms = "minZoom={}&maxZoom={}&demMaxZoom={}".format(*CIRCLE_ZOOMS[name]) if name in CIRCLE_ZOOMS else f"detail={detail}"
        return f"around={lat},{lon}&radiusM={RADIUS_M}&{zooms}&name={urllib.parse.quote('T571 ' + name)}"

    def download(self, name, timeout=900, detail=DETAIL):
        """Circle [name] downloaded whole; its area id and the job's report. Recorded first and then started as its Retry: a new
        area's own tap also brings its country's z7 roads row (RoadsRows), which is no part of the circle and hundreds of tiles."""
        return self.fetch(f"circle {name}", self.query(name, detail), timeout)

    def fetch(self, what, query, timeout=900):
        """[download] of any area, by its [query]."""
        area = self.ask("/areas/download?parts=before&state=partial&" + query, "POST", 120)["id"]
        self.ask(f"/areas/{area}/retry", "POST", 120)

        def ended():
            d = self.ask("/areas/download")
            return d if d.get("id") == area and d.get("state") in ENDED else None
        d = self.until(f"the download of {what}", ended, timeout, 1.0)
        if d["state"] != "done" or d.get("failed") or d.get("inPacks"):
            raise RuntimeError(f"{what}: {d['state']}, failed {d.get('failed')}, in maps {d.get('inPacks')}: {d.get('error')}")
        return area, d

    def only(self, *names):
        """The tile store holds these circles and nothing else; {name: area id}."""
        self.clear()
        return {n: self.download(n)[0] for n in names}

    def png(self, name):
        path = os.path.join(self.out_dir, name + ".png")
        url = f"http://127.0.0.1:{self.dev.port}/screenshot?wait=30000&t={self.dev.token}"
        with urllib.request.urlopen(url, timeout=90) as r:
            data = r.read()
        if not data.startswith(b"\x89PNG"):
            raise RuntimeError(f"the screenshot {name} is no PNG")
        with open(path, "wb") as fh:
            fh.write(data)
        return path.replace("\\", "/")

    def window(self, name):
        """The whole window: /screenshot is the map alone, without the credit line and the search box."""
        path = os.path.join(self.out_dir, name + ".png")
        with open(path, "wb") as fh:
            subprocess.run([self.dev.exe, "-s", self.dev.serial, "exec-out", "screencap", "-p"], stdout=fh, timeout=60, check=True)
        with open(path, "rb") as fh:
            if fh.read(4) != b"\x89PNG":
                raise RuntimeError(f"the frame {name} is no PNG")
        return path.replace("\\", "/")


def attach(dev):
    """The running app's token; the app started again when its line has left the log."""
    try:
        dev.connect()
    except RuntimeError:
        dev.restart()


def pin_server(ctx, url):
    ctx.ask("/firstrun/direct?on=0", "POST")
    ctx.ask("/settings?server=" + urllib.parse.quote(url, safe=""), "POST")


def setup(ctx, found):
    """The state every step starts from; what was there goes into [found] before it is changed, so a setup that fails halfway
    is put back too."""
    settings, direct = ctx.ask("/settings"), ctx.ask("/firstrun/direct")
    code, night = ctx.dev.shell("cmd uimode night", timeout=30)
    found.update({"server": settings.get("server") or "", "direct": bool(direct.get("enabled")), "tripCorridorM": settings.get("tripCorridorM"),
                  "keepMapsUpToDate": settings.get("keepMapsUpToDate") or "auto", "night": night.strip().rsplit(" ", 1)[-1], "maps": [], "areas": []})
    ctx.dev.shell("cmd uimode night no", timeout=30)
    ctx.ask("/settings?keepMapsUpToDate=tap", "POST")
    net = fx.network(ctx.dev, True)
    if not net["ok"]:
        raise RuntimeError(f"the network is not up: {net}")
    pin_server(ctx, ctx.server)
    ctx.ready()
    if found["tripCorridorM"]:
        ctx.ask("/settings?tripCorridorM=0", "POST")
        ctx.ask("/areas/trips?wait=60000", "POST", 90)
    lat, lon = CIRCLES["A"]
    for r in ctx.ask("/areas/rows").get("rows") or []:
        b = r.get("bounds")
        if r.get("pack") and r.get("off") is False and isinstance(b, list) and len(b) == 4 and b[0] <= lon <= b[2] and b[1] <= lat <= b[3]:
            ctx.ask(f"/areas/rows/off?id=pack:{urllib.parse.quote(r['pack'])}&off=1", "POST")
            found["maps"].append(r["pack"])
            ctx.maps_off.append(r["pack"])
    found["areas"] = [r.get("name") for r in ctx.tile_areas()]
    ctx.clear()
    ctx.wipe()  # every step from a process that began with these settings, over a store made new


def restore(ctx, found):
    """Everything setup changed put back, each on its own; the problems."""
    problems = []

    def tried(what, f):
        try:
            f()
        except Exception as e:
            problems.append(f"{what}: {type(e).__name__}: {e}"[:200])

    def net():
        n = fx.network(ctx.dev, True)
        if not n["ok"]:
            raise RuntimeError(str(n))
    tried("network", net)
    if not found:
        return problems
    tried("the app", lambda: attach(ctx.dev))  # a step that failed in a start leaves the token of the process before
    tried("areas", ctx.clear)
    for p in found["maps"]:
        tried(f"map {p}", lambda p=p: ctx.ask(f"/areas/rows/off?id=pack:{urllib.parse.quote(p)}&off=0", "POST"))
    if found["tripCorridorM"]:
        tried("corridor width", lambda: ctx.ask(f"/settings?tripCorridorM={found['tripCorridorM']}", "POST"))
    tried("automatic refresh", lambda: ctx.ask(f"/settings?keepMapsUpToDate={found['keepMapsUpToDate']}", "POST"))
    tried("server", lambda: ctx.ask("/settings?server=" + urllib.parse.quote(found["server"], safe=""), "POST"))
    if found["direct"]:
        tried("direct sources", lambda: ctx.ask("/firstrun/direct?on=1", "POST"))
    if found["night"] in ("yes", "auto"):
        tried("night", lambda: ctx.dev.shell(f"cmd uimode night {found['night']}", timeout=30))
    return problems


# ---------- the steps ----------

# T571
def step_circle_full(ctx):
    """A 5 km circle at Full detail: the plan's tiles and bytes, what was fetched, and what the store then holds."""
    runs = []
    for _ in range(ctx.circle_runs):
        ctx.clear()
        empty = ctx.store()
        plan = ctx.ask("/areas/plan?" + ctx.query("A"), "POST", 120)
        area, d = ctx.download("A")
        files = ctx.held()
        runs.append({"planTiles": plan.get("tiles"), "planBytes": plan.get("bytes"), "perRoute": plan.get("perRoute"), "planned": d.get("planned"),
                     "fetched": d.get("fetched"), "missing": d.get("missing"), "fetchedBytes": d.get("bytes"), "ms": d.get("elapsedMs"),
                     "leftBefore": len(empty), "store": total(files), "pinned": ctx.pinned()})
    bad = []
    for i, r in enumerate(runs):
        if r["leftBefore"] > MAP_OWN:
            bad.append(f"run {i + 1}: {r['leftBefore']} tiles left after the clear")
        if not r["planned"] or r["store"]["tiles"] < r["planned"] or (r["pinned"]["tiles"] or 0) < r["planned"]:
            bad.append(f"run {i + 1}: {r['planned']} tiles planned, {r['store']['tiles']} on disk, {r['pinned']['tiles']} pinned")
    ctx.look(12)
    ctx.still()  # T593: else the picture may show the wider zoom's contours in some tiles
    return {"runs": runs, "png": ctx.png("circle-full"), "error": "; ".join(bad) or None, "ok": not bad}


def step_overlap_remove(ctx):
    """Two overlapping circles, the second removed: what it freed, what it left behind, and the first still whole."""
    runs, bad = [], []
    for i in range(ctx.circle_runs):
        a = ctx.only("A")["A"]
        only_a = ctx.held()
        b, d = ctx.download("B")
        both, pinned = ctx.held(), ctx.pinned()
        gone = ctx.ask(f"/areas/{b}", "DELETE", 300)
        after = ctx.store()
        cov = ctx.ask(f"/areas/{a}").get("coverage") or {}
        problems = overlap_problems(only_a, both, after)
        if cov.get("share") != 1.0:
            problems.append(f"the area kept reads {cov.get('share')} of its tiles")
        runs.append({"first": total(only_a), "both": total(both), "after": total(after), "secondAlone": total(less(both, only_a)),
                     "freed": total(less(both, after)), "leftBehind": total(less(after, only_a)), "pinnedBefore": pinned, "pinnedAfter": ctx.pinned(),
                     "secondFetched": d.get("fetched"), "secondAlreadyHeld": d.get("alreadyCached"), "tilesDeleted": gone.get("tilesDeleted"),
                     "removeMs": gone.get("ms"), "keptShare": cov.get("share")})
        bad += [f"run {i + 1}: {p}" for p in problems]
    return {"runs": runs, "error": "; ".join(bad) or None, "ok": not bad}


def step_held_view(ctx):
    """The z14 view in a circle on the phone, opened cold by a link with the network off: ms from the process's start to the
    last tile answered (`lastTileMs`) and to MapLibre fully loaded (`fullyLoadedMs`), and from the first tile asked to the last
    answered (`tilesMs`: the store's own share, which the PC's load moves least). Run 1 in an error is `first`."""
    dev = ctx.dev
    ctx.clear()
    ctx.wipe()
    planned = ctx.download("A")[1]["planned"]
    net = fx.network(dev, False)
    if not net["ok"]:
        raise RuntimeError(f"the network is not off: {net}")
    lat, lon = CIRCLES["A"]
    runs, bad = [], []
    try:
        for i in range(ctx.open_runs + 1):
            dev.adb("shell", "am", "force-stop", fx.PACKAGE, timeout=30)
            quiet = fx.ad.wait_quiet(dev.exe, dev.serial, timeout=60)
            dev.adb("shell", "am", "force-stop", fx.PACKAGE, timeout=30)  # again: a job may have started the process in the wait
            since = fx.ad.device_now(dev.exe, dev.serial)
            dev.adb("logcat", "-c", timeout=30)
            code, out = dev.shell(f"am start -W -a android.intent.action.VIEW -d 'dystopo://map?lat={lat}&lon={lon}&z=14' {fx.PACKAGE}", timeout=120)
            _, dev.token = fx.ad.bootstrap(dev.exe, dev.serial, dev.port, timeout=90, since=since)
            _, clock = dev.shell(f"cat /proc/$(pidof {fx.PACKAGE})/stat; cat /proc/uptime; date +%s%N", timeout=30)
            stat, uptime, now = clock.strip().splitlines()[-3:]
            start = process_start_ms(stat, uptime, now)

            def drawn():
                w = ctx.ask("/debug/startup").get("window") or {}
                return w if w.get("fullyLoadedMs") is not None and (ctx.ask("/health").get("map") or {}).get("idle") else None
            w = ctx.until("the held view drawn", drawn, 120)
            t = tiles_of(ctx.ask("/stats/requests?limit=4096").get("lines") or [], start)
            cam, entries = ctx.ask("/camera"), (ctx.areas().get("cache") or {}).get("entries") or 0
            online = ctx.ask("/online").get("fetcher") or {}
            source = next((s.get("key") for s in online.get("sources") or [] if s.get("url") == ctx.server), None)
            runs.append({"quiet": quiet.get("quiet"), "kind": w.get("kind"), "firstFrameMs": w.get("firstFrameMs"), "styleLoadedMs": w.get("styleLoadedMs"),
                         "fullyLoadedMs": w.get("fullyLoadedMs"), "zoom": cam.get("zoom"), "indexEntries": entries,
                         "contoursMade": (ctx.ask("/stats").get("contourGeneration") or {}).get("count"),
                         "fetches": online.get("fetches"), **t})
            bad += [f"run {i + 1}: {p}" for p in held_problems(t, source, online.get("fetches"))]
            if entries < planned:
                bad.append(f"run {i + 1}: the store's index lists {entries} of the area's {planned} tiles")
            if w.get("kind") != "cold":
                bad.append(f"run {i + 1}: the start was {w.get('kind')}, not cold")
            if abs((cam.get("zoom") or 0) - 14) > 0.01:
                bad.append(f"run {i + 1}: the camera is at z{cam.get('zoom')}")
        png = ctx.png("held-view")
    finally:
        on = fx.network(dev, True)
        if not on["ok"]:
            bad.append("the network did not come back")
    return {"first": runs[0], "runs": runs[1:], "png": png, "error": "; ".join(bad) or None, "ok": not bad}
# end T571


# T593
def step_clear_restart(ctx):
    """A circle, every tile cleared, the same circle again, the process stopped before the index is written, and a start: the
    index lists every file of the store, nothing walked, and a clear then leaves none. Tried again when the app's own write of
    the index (every 5 minutes) fell in between, since the start then reads no clear and proves nothing."""
    runs, bad = [], ["the index was written between the clear and the stop each time"]
    for _ in range(3):
        ctx.only("A")
        ctx.save_index()  # the journal starts here: on a new store there is none yet
        ctx.clear()
        planned = ctx.download("A")[1]["planned"]
        ctx.look(14)
        ctx.still()
        files, pinned = ctx.store(), ctx.pinned()
        ctx.dev.restart()
        ctx.ready()
        ctx.still()
        after, cache = ctx.store(), ctx.ask("/debug/cache")["online"]
        load = cache["snapshot"].get("journal", {}).get("load") or {}
        r = {"planned": planned, "files": len(files), "filesAfter": len(after), "indexEntries": cache["entries"], "replayed": load.get("records"),
             "journals": load.get("journals"), "fromSnapshot": cache.get("fromSnapshot"), "pinnedBefore": pinned, "pinnedAfter": ctx.pinned()}
        runs.append(r)
        if (r["replayed"] or 0) < 2 * planned:  # a removal and a put for each tile of the circle
            continue
        ctx.ask("/online/cache/clear?pinned=1", "POST", 300)
        r["leftByClear"] = len(ctx.store())
        bad = clear_restart_problems(r)
        break
    return {"runs": runs, "error": "; ".join(bad) or None, "ok": not bad}
# end T593


# T567
READERS = (46.795, -121.732)  # the ground of the public Skyline loop at Paradise, 6 km south of circle A's centre
ALTA_VISTA = (46.792369, -121.736546)  # the summit, so that the start of the route has a name too
PANORAMA = (46.803563, -121.729707)  # Panorama Point: a stream crosses the straight line between the two
NOT_MAPPED = "Water not mapped"  # the folded Trip details row of a route on no detailed map
READERS_TRACK = os.path.join(os.path.dirname(HERE), "shared", "src", "commonTest", "resources", "gpx", "skyline-loop.gpx")  # synthetic, public


def reader_problems(r, copy):
    """What the readers of one state ([copy]: how the names of the copies they should read start) did not find."""
    out = []
    w = r["water"]
    if w.get("state") != "ready" or not w.get("count"):
        out.append(f"water along the route: {w.get('state')}, {w.get('count')} places")
    if not w.get("copies") or not all(c.startswith(copy) for c in w["copies"]):
        out.append(f"water was read from {w.get('copies')}")
    if not all(r["ends"].get(k) for k in ("from", "to")):
        out.append(f"the route's end names: {r['ends']}")
    if not (r["press"] or {}).get("eleM"):
        out.append("no known height on the long press")
    if (r["scaleBar"] or {}).get("name") != (r["press"] or {}).get("name"):
        out.append(f"the scale bar's known height is {r['scaleBar']}, the long press's {r['press']}")
    if r["track"].get("status") != "matched" or not r["track"].get("summits"):
        out.append(f"been there: {r['track']}")
    return out


def card_problems(card):
    """A route's card after tiles came under it where there were none: the folded Trip details row as drawn, and the water markers on
    the map, are the answer of now, which has the water."""
    if card.get("summary") == NOT_MAPPED or not card.get("count"):
        return ["the card: the first tiles of the download brought no water answer"]
    out = []
    if card.get("drawnSummary") != card["summary"]:
        out.append(f"the card's row still reads {card.get('drawnSummary')!r}, the answer is {card['summary']!r}")
    if card.get("waterMarkers") != card["count"]:
        out.append(f"the map has {card.get('waterMarkers')} water markers, the answer {card['count']}")
    return out


def credit_problems(cases):
    """The credit line of each case that draws OpenStreetMap's data must name it. A case that says whose copies its view is drawn
    from (`of`: the start of their names, "" for any that is no map's) must have such ones: with none the line would go by what the
    session fetched, and the case would show nothing."""
    bad = [f"{k}: the credit line reads {v['line']!r}" for k, v in cases.items() if v["drawsOsm"] and "OpenStreetMap" not in (v["line"] or "")]
    for k, v in cases.items():
        if v.get("of") is None:
            continue
        osm = (v.get("viewCopies") or {}).get("osm") or []
        if not any(c.startswith(v["of"]) and (v["of"] or not c.startswith("map:")) for c in osm):
            bad.append(f"{k}: the view's map tiles are from {osm}, not {v['of'] or 'the browsed tiles'!r}")
    return bad


def step_area_readers(ctx):
    """A route's card kept on the screen while tiles come under it. One area at Paradise and no map, offline: water and both end
    names on a route, the known height of a long press and of the scale bar, the summits of the public Skyline loop, each by its debug route; then the same with the phone's own map and no
    area. The credit line, with a frame each, over the area while its download is cut short, offline, with no source set, over
    browsed tiles, the map and the overview; while the camera goes from the map onto the area; of the About page after an offline
    restart; and of a printed sheet of the area while the map's own ground is on the screen."""
    dev, bad, credits, readings, card = ctx.dev, [], {}, {}, {}
    here = f"around={READERS[0]},{READERS[1]}&radiusM=4000&detail={DETAIL}&name=T567"
    track = row_open = None

    def look(where, zoom):
        ctx.ask(f"/camera?lat={where[0]}&lon={where[1]}&zoom={zoom}", "POST")
        time.sleep(2)  # before the new view asks for its tiles, still() is true of the old one
        ctx.still()
        time.sleep(3)  # the line narrows 1.5 s after the camera's rest

    def credit(case, draws_osm=True, of=None):
        a = ctx.ask("/attribution")
        credits[case] = {"line": a.get("lineShown"), "drawsOsm": draws_osm, "of": of, "viewCopies": a.get("viewCopies"), "png": ctx.window("credit-" + case)}

    def about(case):
        credits["about-" + case] = {"line": ctx.ask("/attribution").get("compact"), "drawsOsm": True}

    def read(case, copy):
        # The pass first: the track's closest summit is where the route ends and the finger goes down.
        run = ctx.ask("/beenthere/run?force=1", "POST", 600)
        t = next((x for x in run.get("tracks") or [] if x.get("id") == track), {})
        reaches = t.get("reaches") or []
        top = (reaches[0]["lat"], reaches[0]["lon"]) if reaches else READERS
        dev.adb("emu", "geo", "fix", str(top[1]), str(top[0]), timeout=30)
        planned = ctx.ask(f"/route?from={ALTA_VISTA[0]},{ALTA_VISTA[1]}&to={top[0]},{top[1]}&mode=crow", "POST", 300)
        water = ctx.ask("/route/water", timeout=60)
        water = water.get("water") or water
        ends = (ctx.ask("/route").get("ui") or {}).get("ends") or {}
        name = lambda k: ((ends.get(k) or {}).get("named") or {}).get("name")

        def pressed():
            k = ctx.ask(f"/map/longpress?lat={top[0]}&lon={top[1]}&wait=0", "POST").get("knownHeight") or {}
            for _ in range(20):
                if k.get("state") == "done":
                    break
                time.sleep(0.5)
                k = ctx.ask("/map/longpress").get("knownHeight") or {}
            return k if k.get("why") not in ("noFix", None) or k.get("offered") else None
        press = ctx.until("the long press's known height", pressed, 90, 2)
        shot = ctx.png("readers-" + case)
        _, bar, _ = dev.call("/readout/calibrate?nearest=1", "POST")
        ctx.ask("/readout/reset", "POST")  # the height just set
        ctx.ask("/map/longpress/cancel", "POST")
        ctx.ask("/route/clear", "POST")
        r = {"water": {k: water.get(k) for k in ("state", "count", "zoom", "copies", "card", "error")}, "items": water.get("items"),
             "ends": {"from": name("from"), "to": name("to")}, "press": press.get("candidate"), "pressWhy": press.get("why"),
             "scaleBar": (bar or {}).get("candidate"), "exposure": (planned.get("exposure") or {}).get("state"),
             "track": {"status": t.get("status"), "summits": [[x.get("name"), x.get("eleM"), x.get("distanceM"), x.get("demM")] for x in reaches]}, "png": shot}
        readings[case] = r
        bad.extend(f"{case}: {p}" for p in reader_problems(r, copy))

    def map_to_area(name):
        """An area just past the map's east edge: the line must name its source from the first moment the camera leaves the map."""
        held = ctx.ask("/holdings").get("holdings") or []
        edge = next((h["vector"]["bounds"] for h in held if h.get("name") == name and h.get("kind") == "map" and (h.get("vector") or {}).get("bounds")), None)
        if not edge:
            bad.append(f"map-to-area: no bounds of {name} in /holdings")
            return
        west, south, east, north = edge
        on_map, beyond = ((south + north) / 2, east - 0.06), ((south + north) / 2, east + 0.06)
        pin_server(ctx, ctx.server)
        fx.network(dev, True)
        ctx.ready()
        area = ctx.ask(f"/areas/download?parts=before&state=partial&around={beyond[0]},{beyond[1]}&radiusM=4000&detail={DETAIL}&name=T567-edge", "POST", 120)["id"]
        ctx.ask(f"/areas/{area}/retry", "POST", 120)  # as Ctx.download: without the country's roads row
        ctx.until("the area past the edge", lambda: (lambda d: d.get("id") == area and d.get("state") == "done")(ctx.ask("/areas/download")), 900, 1)
        fx.network(dev, False)
        ctx.ask("/settings?server=", "POST")
        dev.restart()
        look(on_map, 14)
        credit("map-before-the-move", draws_osm=False, of="map:")
        ctx.ask(f"/camera?lat={beyond[0]}&lon={beyond[1]}&zoom=14", "POST")
        for i in range(3):  # at once, before the look at the new view (a finger's pan is done by hand)
            a = ctx.ask("/attribution")
            credits[f"map-to-area-{i}"] = {"line": a.get("lineShown"), "drawsOsm": True, "viewCopies": a.get("viewCopies"), "png": ctx.window(f"credit-map-to-area-{i}")}
        ctx.still()
        time.sleep(3)
        credit("map-to-area", of=key)
        look(on_map, 14)
        sheet = ctx.ask(f"/print?format=json&scale=25000&lat={beyond[0]}&lon={beyond[1]}", "POST", 300)
        credits["sheet"] = {"line": sheet.get("attribution"), "drawsOsm": True}

    ctx.clear()
    key = ctx.key()  # before a case unsets the source
    maps = ctx.maps_here()
    try:
        with open(READERS_TRACK, "rb") as fh:
            st, j, err = dev.call("/tracks/import?name=T567", "POST", 120, fh.read())
        if err or not (j or {}).get("imported"):
            raise RuntimeError(f"importing the public track: {st} {err}")
        track = j["imported"][0]["id"]
        # A route's card left on the screen over ground with no map: its folded row must follow the first tiles of the download.
        fx.network(dev, False)
        ctx.ask("/online/cache/clear?pinned=1", "POST", 300)
        ctx.ask(f"/route?from={ALTA_VISTA[0]},{ALTA_VISTA[1]}&to={PANORAMA[0]},{PANORAMA[1]}&mode=crow", "POST", 300)
        ctx.ask("/route/card?expanded=1", "POST")
        row_open = (ctx.ask("/route").get("tripDetails") or {}).get("open")
        ctx.ask("/route/details?open=0", "POST")  # the phone keeps it; an open row draws no summary
        details = lambda: ctx.ask("/route").get("tripDetails") or {}
        water_count = lambda: (lambda w: (w.get("water") or w).get("count"))(ctx.ask("/route/water", timeout=60))
        ctx.until("the card over ground with no map", lambda: details().get("drawnSummary") == NOT_MAPPED, 30)
        fx.network(dev, True)
        ctx.ready()
        # A download cut short: its tiles are drawn, so they are credited. The camera goes there with the network off.
        area = ctx.ask("/areas/download?parts=before&state=partial&" + here, "POST", 120)["id"]
        ctx.ask(f"/areas/{area}/retry", "POST", 120)
        ctx.until("the first tiles, with water on the route", lambda: (ctx.ask("/areas/download").get("fetched") or 0) > 60 and water_count(), 120, 0.2)
        ctx.ask("/areas/download", "DELETE")
        ctx.until("the download's stop", lambda: ctx.ask("/areas/download").get("state") in ENDED, 60)
        time.sleep(6)  # the row asks every 2 s, and the answer under it is made again at most every 2 s
        card = {k: details().get(k) for k in ("summary", "drawnSummary", "waterMarkers")}
        card["count"] = water_count()
        card["png"] = ctx.window("card-during-download")
        bad.extend(card_problems(card))
        ctx.ask("/route/clear", "POST")
        fx.network(dev, False)
        look(READERS, 11)
        credit("part-download", of=key)
        fx.network(dev, True)
        ctx.ready()
        ctx.ask(f"/areas/{area}/retry", "POST", 120)
        ctx.until("the area", lambda: (lambda d: d.get("id") == area and d.get("state") == "done")(ctx.ask("/areas/download")), 900, 1)
        ctx.ask("/online/cache/clear", "POST", 300)  # only what the area holds
        fx.network(dev, False)
        dev.restart()  # no tile fetched in this process: the credit has nothing but the copies to go by
        look(READERS, 14)
        credit("area-offline", of=key)
        about("area-offline")
        read("area", key)
        look((0.0, -150.0), 4)
        credit("overview", draws_osm=False)
        ctx.ask("/settings?server=", "POST")  # the direct sources are off: no source at all
        look(READERS, 14)
        credit("area-no-source", of=key)
        fx.network(dev, True)
        pin_server(ctx, ctx.server)
        ctx.clear()
        look(READERS, 13)
        fx.network(dev, False)
        dev.restart()
        look(READERS, 13)
        credit("browsed-offline", of="")
        about("browsed-offline")
        for m in maps:
            ctx.ask(f"/areas/rows/off?id=pack:{urllib.parse.quote(m)}&off=0", "POST")
        if maps:
            ctx.ask("/settings?server=", "POST")
            look(READERS, 14)
            credit("map", of="map:")
            read("map", "map:")
            map_to_area(maps[0])
    except Exception as e:  # what was read before it stays in the report
        bad.append(f"stopped: {type(e).__name__}: {e}"[:300])
    finally:
        if not fx.network(dev, True)["ok"]:
            bad.append("the network did not come back")
        for what, f in {"the source": lambda: pin_server(ctx, ctx.server), "the route": lambda: ctx.ask("/route/clear", "POST"), "the open Trip details row": lambda: row_open and ctx.ask("/route/details?open=1", "POST"),
                        "the track": lambda: track and ctx.ask(f"/tracks/{track}", "DELETE"),
                        "the summits": lambda: ctx.ask("/beenthere/run?force=1", "POST", 600),
                        "the maps": lambda: [ctx.ask(f"/areas/rows/off?id=pack:{urllib.parse.quote(m)}&off=1", "POST") for m in maps]}.items():
            try:
                f()
            except Exception as e:
                bad.append(f"{what} not put back: {type(e).__name__}: {e}"[:200])
    bad += credit_problems(credits)
    if not maps:
        bad.append("no offline map holds the ground: the second half was not run")
    return {"readings": readings, "credits": credits, "card": card, "error": "; ".join(bad) or None, "ok": not bad}
# end T567


# T578a
# A hike from circle A's middle to circle B's: the trail crosses the overlap, and the two circles are downloads of their own.
PIECES_HOLD_MS = 1500
PIECES_E = {"331/721", "331/722", "332/721", "332/722"}  # T578c: the blocks of circle E
SWEEP_CIRCLES = ("W", "D")  # T578c: the first with a block that no offline map on the phone covers is removed under a roads row
GROUND_ZOOMS = range(8, 15)  # T578c: the vector zooms of a circle's download
GROUND_DEM_ZOOMS = range(6, 16)  # the elevation zooms of the deepest detail
CELL_Z, CELL = 10, {"osm": 8, "dem": 4}  # T578c: from this zoom a download takes its tiles by whole cells, so many tiles a side (shared Cells.kt)
GROUND_DEM_Z = 13  # one elevation tile of this zoom is asked for, or of the circle's deepest


def piece_blocks(names):
    """T578c: the blocks of the piece files [names] (`330-722-<key>.idx`)."""
    return {f"{m[1]}/{m[2]}" for m in (re.match(r"(\d+)-(\d+)-.*\.idx$", n) for n in names) if m}


def blocks_under(box):
    """T578c: the blocks (z11, `x/y`) that [box] (west, south, east, north) touches."""
    n = 1 << 11
    x0, x1 = (int((lon + 180) / 360 * n) for lon in (box[0], box[2]))
    y0, y1 = (int((1 - math.asinh(math.tan(math.radians(lat))) / math.pi) / 2 * n) for lat in (box[3], box[1]))
    return {f"{x}/{y}" for x in range(x0, x1 + 1) for y in range(y0, y1 + 1)}


def own_blocks(box, others):
    """T578c: the blocks of an area's [box] that none of [others] touches, whose pieces go with the area. The box of every offline map on
    the phone is one of them, switched off or not: the app keeps a piece as long as any map lies over it. None: a box that is not
    known, which may lie over all of them."""
    if box is None or any(o is None for o in others):
        return set()
    return blocks_under(box) - set().union(*map(blocks_under, others))


def circle_box(name):
    """T578c: the box (west, south, east, north) round circle [name]."""
    lat, lon = CIRCLES[name]
    dy = RADIUS_M / 111_200
    dx = dy / math.cos(math.radians(lat))
    return [lon - dx, lat - dy, lon + dx, lat + dy]


def free_circle(others):
    """T578c: the first of SWEEP_CIRCLES with a block that none of the boxes [others] touches, or None."""
    return next((c for c in SWEEP_CIRCLES if own_blocks(circle_box(c), others)), None)


def fetched(url):
    """(HTTP status or None, the body, the error) of one address on this PC."""
    try:
        with urllib.request.urlopen(url, timeout=180) as r:  # a live server renders the elevation when it is first asked
            return r.status, r.read(), None
    except urllib.error.HTTPError as e:
        return e.code, b"", f"HTTP {e.code}"
    except Exception as e:
        return None, b"", f"{type(e).__name__}: {e}"[:200]


def tiles_round(name, z, kind="osm"):
    """T578c: the tiles of zoom [z] ([kind]: vector or elevation) that a download of circle [name] may ask for, as boxes (x0, y0, x1,
    y1): the circle's and one of margin on each side, and from CELL_Z every whole cell that one of those lies in."""
    n = 1 << z
    w, s, e, nn = circle_box(name)
    x0, x1 = (int((lon + 180) / 360 * n) for lon in (w, e))
    y0, y1 = (int((1 - math.asinh(math.tan(math.radians(lat))) / math.pi) / 2 * n) for lat in (nn, s))
    x0, y0, x1, y1 = x0 - 1, y0 - 1, x1 + 1, y1 + 1
    if z < CELL_Z:
        return [(x0, y0, x1, y1)]
    c = CELL[kind]
    return [(x * c, y * c, x * c + c - 1, y * c + c - 1) for x in range(x0 // c, x1 // c + 1) for y in range(y0 // c, y1 // c + 1)]


def tiles_box(z, x0, y0, x1, y1):
    """T578c: `west,south,east,north` through the middles of the corner tiles: exactly these tiles are touched by it."""
    n = 1 << z

    def at(x, y):
        return (x + 0.5) / n * 360 - 180, math.degrees(math.atan(math.sinh(math.pi * (1 - 2 * (y + 0.5) / n))))
    (w, north), (e, south) = at(x0, y0), at(x1, y1)
    return f"{w:.6f},{south:.6f},{e:.6f},{north:.6f}"


def ground_problems(server, names, fetch=fetched):
    """T578c: what [server] (as the phone names it) lacks for a download of the circles [names], asked from this PC so that no request
    can go to the public map host, nor hundreds to the elevation hosts: which vector and elevation tiles it holds, by
    `GET /live/sources`, which reads its maps and its cache and fetches nothing. Only when all are there is it asked for an elevation
    tile. A server that lacks a vector tile would fetch it, or fail the download when it is cut off, which says nothing of the app.

    A tile held as an empty one ("no tile there", as at open sea) counts as held. The pieces are built of the z14 tiles: an empty
    tile of a lower zoom in the margin changes nothing in the step's result, only the map drawn from far out past the circle's edge."""
    base, out = server.replace("//10.0.2.2:", "//127.0.0.1:"), []
    for name, kind in ((name, kind) for kind in ("osm", "dem") for name in names):
        word, lacks = {"osm": "vector", "dem": "elevation"}[kind], {}
        deepest = CIRCLE_ZOOMS.get(name, (0, 0, max(GROUND_DEM_ZOOMS)))[2]
        for z in GROUND_ZOOMS if kind == "osm" else [z for z in GROUND_DEM_ZOOMS if z <= deepest]:
            of = pending = 0
            for x0, y0, x1, y1 in tiles_round(name, z, kind):
                status, body, err = fetch(f"{base}/live/sources?bbox={tiles_box(z, x0, y0, x1, y1)}&dz={z if kind == 'dem' else 0}&oz={z if kind == 'osm' else 0}")
                try:
                    held = json.loads(body)[kind] if status == 200 else None
                    total = sum(held.values())
                except (ValueError, KeyError, TypeError, AttributeError):
                    return [f"the server does not say which {word} tiles it holds (GET /live/sources: {err or f'HTTP {status}'}): not a serve --live"]
                box = (x1 - x0 + 1) * (y1 - y0 + 1)
                if total != box:
                    return [f"the server answered for {total} of {box} {word} tiles of z{z} round circle {name}"]
                of, pending = of + box, pending + held.get("pending", 0)
            if pending:
                lacks[z] = f"{pending} of {of} at z{z}"
        if lacks:
            out.append(f"the server lacks {word} tiles for circle {name}: {', '.join(lacks.values())}")
    if out:
        try:
            build = json.loads(fetch(f"{base}/stats")[1])["openfreemap"]["build"]
        except (ValueError, KeyError, TypeError):
            build = "?"
        return out if build else out + ["it has not read yet which build of the vector map its cache holds: cut it off from the map host and ask it for /version"]
    for name in names:
        lat, lon = CIRCLES[name]
        z = min(GROUND_DEM_Z, CIRCLE_ZOOMS.get(name, (0, 0, GROUND_DEM_Z))[2])
        n = 1 << z
        x, y = int((lon + 180) / 360 * n), int((1 - math.asinh(math.tan(math.radians(lat))) / math.pi) / 2 * n)
        status, body, err = fetch(f"{base}/dem/{z}/{x}/{y}.png")
        if status != 200 or not body:
            out.append(f"the server has no elevation tile {z}/{x}/{y} for circle {name}: {err or f'HTTP {status}, {len(body)} bytes'}")
    return out


def pieces_ground(ctx, fetch=fetched):
    """T578c: why `route-pieces` is skipped here, or None: asked before the part deletes anything."""
    boxes = [m.get("bounds") for m in ctx.ask("/areas/rows").get("rows") or [] if m.get("pack")]
    name = free_circle(boxes + [circle_box("E")])
    if name is None:
        return f"every one of the circles {', '.join(SWEEP_CIRCLES)} lies under an offline map, which keeps its pieces"
    return "; ".join(ground_problems(ctx.server, sorted({"W", "E", name}), fetch)) or None


def pieces_problems(r):
    """What the shared routing pieces got wrong (tools/test_areas_part.py)."""
    out = []
    if r["layers"] != ["area", "area"] or not r["distanceM"]:
        out.append(f"no route across the two areas: ends on {r['layers']}, {r['distanceM']} m")
    elif abs(r["distanceM"] - PIECES_HIKE_M) > 0.01 * PIECES_HIKE_M:
        out.append(f"the hike across the two areas is {r['distanceM']} m, not the trail's {PIECES_HIKE_M} m")
    if not max(r["blocksOfEach"]) <= r["buildsAfterBoth"] < sum(r["blocksOfEach"]):  # the circles share a block: its piece is built once
        out.append(f"{r['buildsAfterBoth']} pieces built for areas of {r['blocksOfEach']} blocks that share some")
    up = r["upgrade"]
    if up["built"] or not up["adopted"] or up["distanceM"] is None or abs(up["distanceM"] - r["distanceM"]) > 0.01 * r["distanceM"]:
        out.append(f"the last release's graph was not taken over as it was: {up}")
    if up["oldFileLeft"]:
        out.append("the last release's graph file is still there")
    k = r["kill"]
    # T578b: built by whoever, the route's own ask too, which may be done before the area's look
    if k["stoppedAt"] is None or k["resumedFrom"] is None or k["resumedFrom"] < k["stoppedAt"] or not k["of"] - k["resumedFrom"] <= k["built"] <= k["of"] - k["stoppedAt"]:
        out.append(f"a stop during the build lost more than the piece in work: {k}")
    if r["holes"]:
        out.append(f"holes: {r['holes']}")
    s = r["swept"]  # T578c
    if s.get("setup"):  # nothing is known of the app: the phone was not as the check needs it
        return out + [f"setup, not the app: {s['setup']}; the sweep under a roads row was not run"]
    if not s["row"] or not set(s["own"]) & set(s["before"]):
        out.append(f"nothing to sweep under a roads row: {s}")
    left = sorted(set(s["own"]) & set(s["after"]))
    if left:
        out.append(f"the pieces of an area that was removed stay under the country's roads row: {left}")
    lost = sorted((PIECES_E & set(s["before"])) - set(s["after"]))
    if lost or not s["distanceM"]:
        out.append(f"the pieces of the area still there are gone with the other's: {lost}, a route of {s['distanceM']} m")
    return out


def step_route_pieces(ctx):
    """One routing piece a map block, shared: a hike from one downloaded area into another; the last release's graph taken over
    with no piece built; a stop in the middle of a build, which loses at most the piece in work; and one circle removed with the
    country's roads row on the phone (T578c): its pieces go, those of the other stay. That is asked of blocks no offline map on the
    phone lies over, switched off or not, as such a map keeps them: those of circle W, or of circle D at Lake McDonald, far from
    Rainier (SWEEP_CIRCLES). So the server must hold the vector tiles there too: [pieces_ground] looks before setup, without a
    request that could make it fetch one from the public map host (the head's `the public map host` says how to start it)."""
    ids = ctx.only("W", "E")
    a, b = PIECES_HIKE

    def status():
        return ctx.ask("/route/status")

    def area(name):
        return next((x for x in (status().get("areaRouting") or {}).get("areas") or [] if x.get("area") == ids[name]), {})

    def settled(name, timeout=600):
        return ctx.until(f"the routes of circle {name}", lambda: (lambda x: x if x.get("status") in ("ready", "refused", "error", "cancelled") else None)(area(name)), timeout, 1.0)

    def hike():
        j = ctx.ask(f"/route?from={a[0]},{a[1]}&to={b[0]},{b[1]}&mode=hike&wait=300000", "POST", 330)
        ends = ((status().get("areaRouting") or {}).get("last") or {}).get("ends") or []
        return (j.get("route") or {}).get("distanceM"), [e.get("layer") for e in ends]

    ctx.ask("/route/areas/reset?files=1", "POST", 60)
    before = status()["pieces"]["built"]
    distance, layers = hike()
    each = [(settled(n).get("partitions") or {}).get("count") or 0 for n in ids]
    p = status()["pieces"]
    r = {"distanceM": distance, "layers": layers, "blocksOfEach": each, "buildsAfterBoth": p["built"] - before, "bytes": p["bytes"], "builtMs": p["builtMs"]}

    # the last release's graph of circle W, and a new process: it routes at once, and nothing is built
    ctx.ask(f"/areas/fixture/old-graph?id={ids['W']}", "POST", 300)
    ctx.dev.restart()
    ctx.ready()
    ctx.ask("/areas/fixture/graph-stale?ask=1&holdMs=0", "POST")
    first = hike()[0]
    got = settled("W")
    part = got.get("partitions") or {}
    code, left = ctx.dev.runas("ls files/areas", timeout=30)
    r["upgrade"] = {"built": part.get("built"), "adopted": part.get("adopted"), "distanceM": first, "reason": got.get("rebuildReason"),
                    "oldFileLeft": f"{ids['W']}-graph.idx" in left.split()}

    # a build held before each piece and the process stopped after the first
    ctx.ask(f"/areas/fixture/graph-stale?id={ids['W']}&holdMs={PIECES_HOLD_MS}&ask=1", "POST")
    at = ctx.until("a piece built", lambda: (lambda x: x if x.get("status") == "building" and ((x.get("partitions") or {}).get("built") or 0) >= 1 else None)(area("W")), 120, 0.2)
    stopped = (at.get("partitions") or {}).get("current")
    ctx.dev.adb("shell", "am", "force-stop", fx.PACKAGE, timeout=30)
    ctx.dev.restart()
    ctx.ready()
    ctx.ask("/areas/fixture/graph-stale?ask=1&holdMs=0", "POST")
    hike()
    part = settled("W").get("partitions") or {}
    r["kill"] = {"stoppedAt": stopped, "resumedFrom": part.get("resumedFrom"), "built": status()["pieces"]["built"], "of": part.get("count")}
    r["holes"] = status()["pieces"]["holes"]
    r["png"] = ctx.png("route-pieces")
    ctx.ask("/route/clear", "POST")

    # T578c: the next look at an area after a removal sweeps; a route inside circle E asks for one
    def blocks():
        code, names = ctx.dev.runas(f"ls {status()['pieces']['dir']}", timeout=30)
        return sorted(piece_blocks(names.split()))

    def free(box):
        return own_blocks(box, [m.get("bounds") for m in ctx.ask("/areas/rows").get("rows") or [] if m.get("pack")] + [bounds("E")])

    def bounds(name):
        return next(x for x in ctx.tile_areas() if x["id"] == ids[name]).get("bounds")
    gone, own = next((c for c in SWEEP_CIRCLES if free(circle_box(c))), None) if ctx.maps_here() else None, set()
    if gone:
        if gone not in ids:
            ids[gone] = ctx.download(gone)[0]
            ctx.ask(f"/areas/fixture/graph-stale?id={ids[gone]}&holdMs=0&ask=1", "POST")
        own = free(bounds(gone))
    if not ctx.maps_here():
        r["swept"] = {"setup": "no offline map over Rainier is on the phone, whose tiles make the roads row"}
    elif not own:
        r["swept"] = {"setup": f"every one of the circles {', '.join(SWEEP_CIRCLES)} lies under an offline map, which keeps its pieces"}
    else:
        settled("E")
        settled(gone)
        row = ctx.ask(f"/areas/fixture/roads?pack={urllib.parse.quote(ctx.maps_here()[0])}&country=USA", "POST", 300)["id"]
        had = blocks()
        ctx.ask(f"/areas/{ids[gone]}", "DELETE", 300)
        (c, d) = PIECES_HIKE[1], USE_HIKE[1]
        inside = ctx.ask(f"/route?from={c[0]},{c[1]}&to={d[0]},{d[1]}&mode=hike&wait=300000", "POST", 330)
        settled("E")
        time.sleep(3)
        r["swept"] = {"circle": gone, "own": sorted(own), "row": any(x.get("id") == row for x in ctx.tile_areas()), "before": had, "after": blocks(), "distanceM": (inside.get("route") or {}).get("distanceM")}
        ctx.ask("/route/clear", "POST")
        ctx.ask(f"/areas/{row}", "DELETE", 300)
    bad = pieces_problems(r)
    return {**r, "error": "; ".join(bad) or None, "ok": not bad}
# end T578a


# T578d
# A drive from the road along Lake McDonald, in circle D, to Longmire in circle W, some 1,000 km: the maps do not touch, so it goes over
# the major roads between them.
JOINED_DRIVE = ((48.6000, -113.8890), (46.7500, -121.8120))
JOINED_M = 1_000_600  # its length with every piece, by the same tiles on the PC
JOINED_ROUNDS = 8  # RouteSteps.MOST_ROUNDS
ROADS_Z = 7  # RoadsLayer.ZOOM
ROADS_MARGIN = 0  # RoadsLayer.MARGIN: an area at z7 alone is its box's tiles, listed on the phone and never by the server


def roads_box():
    """The box round circles D and W, whose z7 tiles hold the major roads between the two."""
    a, b = circle_box("D"), circle_box("W")
    return [min(a[0], b[0]), min(a[1], b[1]), max(a[2], b[2]), max(a[3], b[3])]


def roads_tiles():
    """(x0, y0, x1, y1): every z7 tile that the download of [roads_box] may ask for, the app's margin with them."""
    w, s, e, n = roads_box()
    side = 1 << ROADS_Z
    x0, x1 = (int((lon + 180) / 360 * side) for lon in (w, e))
    y0, y1 = (int((1 - math.asinh(math.tan(math.radians(lat))) / math.pi) / 2 * side) for lat in (n, s))
    return x0 - ROADS_MARGIN, y0 - ROADS_MARGIN, x1 + ROADS_MARGIN, y1 + ROADS_MARGIN


def host_fetches(server, fetch=fetched):
    """The tiles [server] has taken from the public map host since it was started, by `GET /stats`; None: it does not say."""
    try:
        return json.loads(fetch(f"{server.replace('//10.0.2.2:', '//127.0.0.1:')}/stats")[1])["openfreemap"]["fetches"]
    except (ValueError, KeyError, TypeError):
        return None


def roads_problems(server, fetch=fetched):
    """The z7 tiles between the circles that [server] lacks, by `GET /live/sources`, which fetches none."""
    x0, y0, x1, y1 = roads_tiles()
    url = f"{server.replace('//10.0.2.2:', '//127.0.0.1:')}/live/sources?bbox={tiles_box(ROADS_Z, x0, y0, x1, y1)}&dz=0&oz={ROADS_Z}"
    status, body, err = fetch(url)
    try:
        held = json.loads(body)["osm"] if status == 200 else None
        of, lacks = sum(held.values()), held.get("pending", 0)
    except (ValueError, KeyError, TypeError, AttributeError):
        return [f"the server does not say which major roads it holds (GET /live/sources: {err or f'HTTP {status}'})"]
    if lacks or of != (x1 - x0 + 1) * (y1 - y0 + 1):
        return [f"the server lacks the major roads between circles D and W: {lacks} of {of} tiles at z{ROADS_Z}"]
    return []


def joined_ground(ctx, fetch=fetched):
    """Why `joined` is skipped here, or None: asked before the part deletes anything. A map in use over circle D would answer for it;
    the maps over Rainier are switched off by setup."""
    lat, lon = CIRCLES["A"]
    on = [m.get("bounds") for m in ctx.ask("/areas/rows").get("rows") or [] if m.get("pack") and not m.get("off")]
    if any(b is None or blocks_under(b) & blocks_under(circle_box("D")) for b in on if b is None or not (b[0] <= lon <= b[2] and b[1] <= lat <= b[3])):
        return "circle D lies under an offline map in use: there is no second circle"
    return "; ".join(ground_problems(ctx.server, ["D", "W"], fetch) or roads_problems(ctx.server, fetch)) or None


def joined_problems(r):
    """What a drive between two areas apart got wrong whose pieces were missing (tools/test_areas_part.py)."""
    whole = r["whole"]
    if not whole["distanceM"] or not str(whole["how"] or "").startswith("joined"):
        return [f"with every piece there: no drive joined over the major roads: {whole}"]
    out = right_problems("with every piece there", whole)
    if abs(whole["distanceM"] - JOINED_M) > JOINED_M * 0.02:
        out.append(f"with every piece there: {whole['distanceM']} m is not the drive meant, some 1,000 km")
    if whole["straight"] is not False:  # a line across the ground where a road was not found
        out.append(f"with every piece there: a straight line stands for a road: {whole.get('handovers')}")
    x0, y0, x1, y1 = roads_tiles()
    if r["roadsTiles"] != (x1 - x0 + 1) * (y1 - y0 + 1):
        out.append(f"the download took {r['roadsTiles']} tiles of the major roads, {(x1 - x0 + 1) * (y1 - y0 + 1)} were looked for")
    if r["hostFetches"] is None:
        out.append("the server does not say how many tiles it took from the public map host (GET /stats)")
    elif r["hostFetches"]:
        out.append(f"the server took {r['hostFetches']} tiles from the public map host")
    if [s for s in whole["plans"] if "asked" in s]:
        out.append(f"with every piece there: pieces asked for: {whole['plans']}")
    for what in ("missing", "again"):
        x = r[what]
        asked = [s for s in x["plans"] if "asked" in s]
        if x["timedOut"]:
            out.append(f"{what}: still at work after {x['s']} s: {x['says'][-1:]}")
        elif not x["distanceM"]:  # the card's last word, with every piece one that can be built
            out.append(f"{what}: no route: {x['end']}")
        elif abs(x["distanceM"] - whole["distanceM"]) > 1:
            out.append(f"{what}: the drive is {x['distanceM']} m, with every piece there {whole['distanceM']} m")
        else:
            out += right_problems(what, x)
        if not asked:  # the ends' own pieces are built before the first plan, and count in `built`
            out.append(f"{what}: no round asked for a piece that a search met: {x['plans']}, {x['built']} built")
        if any(s.get("rule") not in (1, 2, 3) for s in asked):  # RouteSteps: what was met, the route's own blocks, the likeliest others
            out.append(f"{what}: a round by no rule of a joined drive: {x['plans']}")
        plans = [s for s in x["plans"] if "cost" in s]
        if x["distanceM"] and plans and (plans[-1].get("kept") or plans[-1]["cost"] is None):  # RouteSteps: the route of an earlier plan stands
            out.append(f"{what}: the last plan found no way over more pieces, the route of an earlier one is shown: {x['plans']}")
        end = ([s for s in plans if s["cost"] is not None] or [{}])[-1]  # that of the route shown
        if end.get("straight") or end.get("unbuilt"):
            out.append(f"{what}: the last plan still runs over a straight line or blocks that could be built: {end}")
        if len(asked) > JOINED_ROUNDS or any(s.get("last") for s in asked):
            out.append(f"{what}: {len(asked)} rounds, or a last round, which a drive has not: {x['plans']}")
        if any(h == "No route" for h, _ in x["says"]) and x["distanceM"]:
            out.append(f"{what}: the card said that there is no route while pieces were missing: {x['says']}")
    return out


def step_joined(ctx):
    """A drive between two downloaded areas that lie apart, over the major roads: with every piece there; then with the pieces of both
    areas missing, twice, as the first time a piece of changed tiles on the way may have the card plan again by itself. Each time it
    ends at the same length, by the pieces that its search met. No server is set meanwhile: it would plan what the phone cannot."""
    fetches = host_fetches(ctx.server)
    ids = ctx.only("D", "W")
    w, s, e, n = roads_box()
    ring = ";".join(f"{lat:.4f},{lon:.4f}" for lat, lon in ((s, w), (s, e), (n, e), (n, w), (s, w)))
    _, roads = ctx.fetch("the major roads", f"ring={ring}&minZoom={ROADS_Z}&maxZoom={ROADS_Z}&name=T578d%20roads", 300)
    a, b = JOINED_DRIVE

    def status():
        return ctx.ask("/route/status")

    def areas():
        return {x.get("area"): x.get("status") for x in (status().get("areaRouting") or {}).get("areas") or []}

    def card():
        x = ctx.ask("/route?wait=0") or {}
        says = (x.get("ui") or {}).get("says") or {}
        return (x.get("ui") or {}).get("phase"), [says.get("heading"), says.get("line")], x.get("route") or {}

    def drive(limit=600, quiet_s=8):
        """The drive asked, and the card read until neither it nor a build has been at work for [quiet_s]."""
        import threading
        ctx.ask("/route/clear", "POST")
        was, says, t0, rest, over = status()["pieces"]["built"], [], time.time(), None, False
        t = threading.Thread(target=lambda: ctx.dev.call(f"/route?from={a[0]},{a[1]}&to={b[0]},{b[1]}&mode=drive&wait=120000", "POST", 150), daemon=True)
        t.start()
        while time.time() - t0 < limit:
            phase, said, _ = card()
            if phase in ("planning", "failed", "route") and said not in says:
                says.append(said)
            busy = t.is_alive() or phase not in ("route", "failed") or said[0] in ("Route: preparing", "Route: planning") or said[1] in (PLANNING_AGAIN, WAY_PREPARING) or \
                (status()["pieces"].get("ask") or {}).get("status") in ("queued", "waiting", "building", "paused")
            rest = None if busy else rest or time.time()
            if rest and time.time() - rest > quiet_s:
                over = True
                break
            time.sleep(0.3)
        t.join(30)
        _, end, route = card()
        now = status()
        join = (now.get("longRoutes") or {}).get("last") or {}
        return {"distanceM": route.get("distanceM"), "s": round((rest or time.time()) - t0, 1), "timedOut": not over, "end": end, "says": says, "plans": now.get("planSteps") or [],
                "how": join.get("how"), "straight": (join.get("join") or {}).get("straight"), "handovers": (join.get("join") or {}).get("handovers"), "built": now["pieces"]["built"] - was, "areas": sorted(set(areas().values()), key=str)}

    r = {"roadsTiles": roads.get("planned")}
    try:
        ctx.until("the graph of the major roads", lambda: (status().get("roads") or {}).get("state") == "held", 600, 1.0)
        for i in ids.values():
            ctx.ask(f"/areas/fixture/graph-stale?id={i}&holdMs=0&ask=1", "POST")
        ctx.until("the routes of both circles", lambda: all(areas().get(i) == "ready" for i in ids.values()), 900, 1.0)
        ctx.ask("/settings?server=", "POST")  # the direct sources are off: the phone alone
        r["whole"] = drive()
        holes = sorted(set().union(*(blocks_under(x["bounds"]) for x in ctx.tile_areas() if x["id"] in ids.values())))
        for what in ("missing", "again"):
            r["holes"] = ctx.ask(f"/areas/fixture/pieces?do=hole&blocks={','.join(holes)}", "POST")["blocks"]
            r[what] = drive()
            r[what]["png"] = ctx.window(f"joined-{what}")
        r["pieces"] = {k: status()["pieces"].get(k) for k in ("blocks", "files", "holes")}
    finally:
        pin_server(ctx, ctx.server)
        ctx.ask("/route/clear", "POST")
    now = host_fetches(ctx.server)
    r["hostFetches"] = None if fetches is None or now is None else now - fetches
    bad = joined_problems(r)
    return {**r, "error": "; ".join(bad) or None, "ok": not bad}
# end T578d


# T578b
# On foot from the Kautz Creek trailhead (W alone, block 330/722) to the Muir trail above Paradise (E alone, 331/721): the road and
# the trail run through block 331/722, which is the hole on the way. Both ends lie farther from it than an end snaps (300 m).
USE_HIKE = ((46.7365, -121.8563), (46.8105, -121.7270))
USE_IN_W = ((46.7365, -121.8563), (46.7500, -121.8120))  # Kautz Creek to Longmire, over 330/722 and 331/722, both in W
USE_WAY = "331/722"
USE_BLOCKS = "330/722,331/722,331/721"
USE_ENDS = {"330/722", "331/721"}
USE_AREAS = {f"{x}/{y}" for x in (330, 331, 332) for y in (721, 722)}  # the blocks of W (330 and 331) and of E (331 and 332), which their own builds make
USE_HOLD_MS = 3000
PLANNING_AGAIN = "Planning again..."  # RoutesOnUse.kt PLANNING_AGAIN
PREPARING = re.compile(r"^Preparing routes: ([\d,]+) of ([\d,]+) pieces$")  # RoutesOnUse.kt preparingLine
MAP_UPDATED = "Map updated since this was built"  # RoutesOnUse.kt MAP_UPDATED


def by_server(r):
    """The hikes of a step that the server planned: the phone asks it where its own pieces give no route, and the length is the same."""
    return [f"{what}: the server planned the route, not the phone" for what, x in r.items() if isinstance(x, dict) and x.get("server")] + \
        [f"{what}: {t}" for what, x in r.items() if isinstance(x, dict) for t in by_server({k: v for k, v in x.items() if isinstance(v, dict)})]


def beside(blocks):
    """The blocks that share a side with one of [blocks]: the only ones a road of theirs can run into."""
    return {f"{x + i}/{y + j}" for x, y in (map(int, b.split("/")) for b in blocks) for i, j in ((1, 0), (-1, 0), (0, 1), (0, -1))}


def new_step(now, before, steps):
    """Whether [now] ([OnUse.asked]) is a step not seen yet of the route at hand; then it is one of [steps]. [before]: what was there
    before that route. By its place in the plan as well as its blocks: the same blocks asked for twice are two rounds."""
    if not now or before and now[0] == before[0] and not now[1]:
        return False
    step = (now[0][0], *now[0][1])
    if step in steps:
        return False
    steps.add(step)
    return True


def rounds(asks):
    """The rounds of [asks] that the search's own account asked for (RouteSteps.fill): what is left when the ends' blocks go, and the one
    block of the shortest way between them (RouteBlocks.way), which are asked for before any search."""
    rest = [a for a in asks if not set(a) <= USE_ENDS]
    return rest[1:] if rest and rest[0] in ([USE_WAY], ["330/721"]) else rest


def asked_problems(what, x):
    """A hole on the way: its own piece is built first, and with it, in the same round, at most those that the roads of the pieces
    there were (the hike's "had") run into. The app looks for the way through block 330/721 as readily as through the hole (both make the
    shortest chain, and the one with a piece is taken first), finds none, and builds what its search met."""
    out, asks = [], x["asks"]
    if len(rounds(asks)) > 1:
        out.append(f"{what}: pieces asked for in {len(rounds(asks))} rounds, not in one: {asks}")
    if not asks or asks[0][0] != USE_WAY:
        out.append(f"{what}: its own piece is not the first one built: {asks}")
    far = sorted({b for a in asks for b in a} - {USE_WAY} - beside(set(x["had"]) - {USE_WAY}))
    if far:
        out.append(f"{what}: {far} built, which no road the search could follow runs into")
    return out


def plans_problems(r):
    """T578c: once a round's pieces have left a route as long as it was, all that is left is one round and the route is planned once
    more, by `planSteps` of `GET /route/status`: the `cost` of each plan, what each round `asked` between them. A plan with no round
    before it was made for another reason (a map that changed) and is not counted. A drive (`mode`) has no such last round. The
    problems, and a note where no route of [r] had a round without gain, or null: then nothing was checked, which is no pass."""
    out, checked = [], []
    for what, x in r.items():
        cost, asked, flat, more = None, None, False, []
        for s in (x.get("plans") or []) if isinstance(x, dict) else []:
            if "asked" in s:
                asked = s
                if s.get("last") and x.get("mode") == "drive":
                    out.append(f"{what}: a drive with a last round: {x['plans']}")
                continue
            c = s.get("cost")
            if asked is None:
                flat = flat and c == cost  # what was found out holds as long as the route does
            elif flat:
                more.append(asked)
            elif cost and c and c >= cost * (1 - 1e-6) and x.get("mode") != "drive":
                flat = True
                checked.append(what)
            cost, asked = c, None
        if len(more) > 1:
            out.append(f"{what}: planned {len(more)} times more after a round that gained nothing: {x['plans']}")
        elif more and not more[0].get("last"):
            out.append(f"{what}: the round after one that gained nothing is not the last: {x['plans']}")
    return out, None if checked else "no route on foot or by bike had a round that gained nothing: that all that is left is one round was not checked"


def right_problems(what, x):
    """T578c: the card of a route that lacks nothing: under its own name, with no line (`end`: heading and line)."""
    return [] if x["end"] == [None, None] else [f"{what}: the card of the route that is right says {x['end']}"]


def again_problems(r):
    """T578c: "Planning again..." stands under a route while the app plans it again. The problems: no step of [r] had its route planned
    again, by the app's log; and a note where the line was not seen in any that had. The app keeps no list of what its card said, and
    such a plan may be over between two looks at it, so not seen is no fault; `cardSays` has the line's own test (GraphBuildsTest)."""
    seen = {what: x["under"] for what, x in r.items() if isinstance(x, dict) and x.get("replanned")}
    if not seen:
        return ["the app planned no route again under the card's"], None
    return [], None if any([None, PLANNING_AGAIN] in s for s in seen.values()) else f"{PLANNING_AGAIN!r} was not seen under a route that was planned again"


def not_checked(r):
    """T578c: what `pieces-on-use` is to show and did not come to, or None. As the step's `skipped` the sweep's summary names it: green
    is then no proof of it."""
    notes = [n for n in (plans_problems(r)[1], again_problems(r)[1]) if n]
    return "in part: " + "; ".join(notes) if notes else None


def says_problems(what, says):
    """T578c: [says], the heading and the line of each card seen while a route was asked for: its pieces have their own heading."""
    out = []
    if not any(h == "Route: preparing" and PREPARING.match(t or "") for h, t in says):
        out.append(f"{what}: the card's heading while its pieces are built: {says}")
    if any(PREPARING.match(t or "") and h != "Route: preparing" or h == "No route" for h, t in says):
        out.append(f"{what}: the card says that it prepares under another heading, or that there is no route: {says}")
    return out[:1]


def first_problems(asks):
    """The first route asks for its ends' two blocks, for the one between them when the areas have not built it, and then in one round
    for what its search met. Of two blocks that can be the six blocks beside them and no other, so eight in all. (With the last of
    circle E, 332/722, which the areas' own build makes, at most nine pieces are there then: the six of the two circles, and three
    beside them, 329/722, 330/723 and 331/720, where W's tiles go on past its circle.)"""
    out = []
    if len(rounds(asks)) > 1:
        out.append(f"the first route: pieces asked for in {len(rounds(asks))} rounds after its ends and its way, not in one: {asks}")
    far = sorted({b for a in asks for b in a} - USE_ENDS - beside(USE_ENDS))
    if far:
        out.append(f"the first route waited for {far}, which neither its ends nor its way need")
    return out


def on_use_problems(r):
    """What routing pieces built on use got wrong (tools/test_areas_part.py)."""
    out = by_server(r) + plans_problems(r)[0] + again_problems(r)[0]
    first, hole, changed, refreshed, due, removed = (r[k] for k in ("first", "hole", "changed", "refreshed", "due", "removed"))
    length = first["distanceM"]
    if not length:
        return [f"no route while nothing was built: {first}"]
    for what, x in (("the first use", first), ("a hole on the way", hole)):
        if not any(PREPARING.match(t) for t in x["lines"]):
            out.append(f"{what}: the card never said what it waits for: {x['lines']}")
        else:
            out += says_problems(what, x["says"])
    if first["starts"] > 2:
        out.append(f"the first route started its notification {first['starts']} times")
    out += first_problems(first["asks"])
    for what, x in (("a hole on the way", hole), ("a changed map", changed), ("an automatic refresh", refreshed)):
        if not x["distanceM"] or abs(x["distanceM"] - length) > 0.01 * length:
            out.append(f"{what}: the route is {x['distanceM']} m, not {length} m")
    out += asked_problems("a hole on the way", hole)
    if hole["message"]:
        out.append(f"a hole on the way: the card says {hole['message']!r}")
    out += right_problems("a hole on the way", hole)
    for what, x in (("a changed map", changed), ("an automatic refresh", refreshed)):
        if x["message"] != MAP_UPDATED:
            out.append(f"{what}: the card says {x['message']!r}, not {MAP_UPDATED!r}")
    if not changed["builtAfter"] or changed["messageAfter"] == MAP_UPDATED:
        out.append(f"a changed map: its pieces were not built after the route, or the card did not take the new one: {changed}")
    else:
        out += right_problems("a changed map, planned again", changed)
    if refreshed["builtAfter"]:
        out.append(f"an automatic refresh built {refreshed['builtAfter']} pieces less than a day after the last ones")
    if not due["builtAfter"]:
        out.append("an Update by the user built nothing")
    if removed["distanceM"] or not removed["error"]:
        out.append(f"a route over the pieces of an area that was removed: {removed}")
    return out


class OnUse:
    """The hike of USE_HIKE over the circles W and E, and what the app shows and builds meanwhile."""

    def __init__(self, ctx):
        self.ctx, self.ids = ctx, ctx.only("W", "E")
        self.had = set(USE_AREAS)  # the blocks that may have a piece: the areas' own, and each a route asked for

    def fresh(self):
        """No piece on the circles' blocks, nor on those round them, where one an earlier step built may be left and answer again."""
        self.ctx.ask("/route/areas/reset?files=1", "POST", 60)
        self.fixture("hole", ",".join(sorted(USE_AREAS | beside(USE_AREAS) | beside(beside(USE_AREAS)))))

    def pieces(self):
        return self.ctx.ask("/route/status")["pieces"]

    def asked(self):
        """The step a route asked its pieces in last: which of its plan, and the blocks in their order; then whether it is at work. None: no route asked for any."""
        a = self.pieces().get("ask") or {}
        if not a.get("blocks"):
            return None
        return ((a.get("plan") or {}).get("asks"), [b.split("/", 1)[1] for b in a["blocks"]]), a.get("status") in ("queued", "waiting", "building", "paused")

    def card(self):
        return (self.ctx.ask("/route?wait=0") or {}).get("ui") or {}

    def starts(self):
        """How often a build's own notification was started since the app was, by its log. Not `chain.build.runs`: a run that finds a
        download's run at work ends at once and shows nothing, the notification there being the download's."""
        code, out = self.ctx.dev.adb("logcat", "-d", "-s", "DystopoResume:I", timeout=60)
        if code:
            raise RuntimeError(f"reading the log: exit {code} {out.strip()[-200:]}")
        return out.count("build worker in the foreground (the routes of ")

    def replans(self, did=r"(?!held)\w+"):
        """How often the app planned a route again by itself since it was started, or looked whether to, by its log. did: what it did then."""
        code, out = self.ctx.dev.adb("logcat", "-d", "-s", "DystopoRouting:I", timeout=60)
        if code:
            raise RuntimeError(f"reading the log: exit {code} {out.strip()[-200:]}")
        return len(re.findall(r"route waiting for .*: " + did, out))

    def hold(self, ms):
        self.ctx.ask(f"/areas/fixture/graph-stale?holdMs={ms}", "POST")

    def fixture(self, act, blocks=""):
        return self.ctx.ask(f"/areas/fixture/pieces?do={act}&blocks={blocks}", "POST")

    def idle(self, what):
        """No build at work or owed, of a route or an area."""
        def read():
            s = self.ctx.ask("/route/status")
            areas = (s.get("areaRouting") or {}).get("areas") or []
            return (s["pieces"].get("ask") or {}).get("status") not in ("queued", "waiting", "building", "paused") and \
                all(x.get("status") in (None, "ready", "refused", "error", "cancelled") for x in areas if x.get("area") in self.ids.values())
        self.ctx.until(what, read, 600, 1.0)

    def hike(self, shot=None, wait=300000, on_line=None, ends=USE_HIKE):
        """The hike asked, the lines the card showed while it waited, and the pieces built until it was there. on_line: called at the first line."""
        import threading
        (a, b), built, starts, got, lines, says, asks, steps = ends, self.pieces()["built"], self.starts(), {}, [], [], [], set()
        before, had = self.asked(), sorted(self.had)

        def note():
            now = self.asked()
            if new_step(now, before, steps):
                asks.append(now[0][1])
                self.had |= set(now[0][1])

        def go():
            st, j, err = self.ctx.dev.call(f"/route?from={a[0]},{a[1]}&to={b[0]},{b[1]}&mode=hike&wait={wait}", "POST", wait / 1000 + 30)
            got.update(status=st, answer=j or {}, err=err)
        t = threading.Thread(target=go)
        t.start()
        png = None
        while t.is_alive():
            note()
            c = self.card()
            line, said = c.get("waiting"), c.get("says") or {}
            if c.get("phase") in ("planning", "failed") and [said.get("heading"), said.get("line")] not in says and t.is_alive():
                says.append([said.get("heading"), said.get("line")])
            if line and (not lines or lines[-1] != line):
                lines.append(line)
                if len(lines) == 1:
                    png = self.ctx.window(shot) if shot else None
                    if on_line:
                        on_line()
            t.join(0.3)
        note()
        j = got["answer"]
        return {"distanceM": (j.get("route") or {}).get("distanceM"), "server": bool(((j.get("route") or {}).get("memory") or {}).get("remote")), "error": j.get("error") or got["err"], "message": self.card().get("message"), "end": self.said(self.card()), "mode": "hike",
                "failure": j.get("message"), "stop": {k: v for k, v in j.items() if k.startswith("stop")}, "lines": lines, "says": says, "plans": self.ctx.ask("/route/status").get("planSteps"), "built": self.pieces()["built"] - built, "asks": asks, "had": had,
                "starts": self.starts() - starts, "png": png}

    def said(self, card):
        """T578c: the card's heading (None: the route's own name) and its line, as drawn."""
        s = card.get("says") or {}
        return [s.get("heading"), s.get("line")]

    def after(self, x, quiet_s=8):
        """What was built once the route was shown, each card under it until then (`under`), whether the app planned it again (`replanned`), and the card's message then."""
        import threading
        was, plans, under, done, failed = self.pieces()["built"], self.replans("planned"), [], threading.Event(), []

        def look():  # a plan is over in a fraction of a second
            while not done.is_set():
                try:
                    c = self.card()
                except Exception as e:
                    failed.append(f"{type(e).__name__}: {e}")
                    return
                if c.get("phase") == "route" and self.said(c) not in under:
                    under.append(self.said(c))
                done.wait(0.05)
        t = threading.Thread(target=look)
        t.start()
        try:
            time.sleep(quiet_s)
            self.idle("the pieces the route asked for")
            time.sleep(3)  # the card takes the route planned again
        finally:
            done.set()
            t.join(60)
        if failed:
            raise RuntimeError(f"reading the card under a route: {failed[0]}")
        c = self.card()
        return {**x, "under": under, "end": self.said(c), "replanned": bool(x.get("distanceM")) and self.replans("planned") > plans, "builtAfter": self.pieces()["built"] - was, "messageAfter": c.get("message"), "phaseAfter": c.get("phase"), "plans": self.ctx.ask("/route/status").get("planSteps")}


def step_pieces_on_use(ctx):
    """Routing pieces on use: the first route builds its own pieces and those its search met, with their line; a hole on the way is
    built first and crossed; a changed map's old piece answers, says so, and is built after; an automatic refresh's waits a day; the pieces of an
    area that was removed answer nothing (asked with no server set, which would plan it)."""
    u = OnUse(ctx)
    ids, pieces, hold, idle, hike, after = u.ids, u.pieces, u.hold, u.idle, u.hike, u.after

    def fixture(act, blocks):
        return u.fixture(act, blocks)["blocks"]

    r = {}
    try:
        u.fresh()
        hold(USE_HOLD_MS)
        r["first"] = hike("pieces-on-use-preparing")
        hold(0)
        idle("both circles' routes")
        r["blocks"] = pieces()["blocks"]
        ctx.ask("/route/clear", "POST")

        fixture("hole", USE_WAY)
        hold(USE_HOLD_MS)
        r["hole"] = hike()
        hold(0)
        idle("the hole's piece")

        r["changedBlocks"] = fixture("changed", USE_BLOCKS)
        hold(USE_HOLD_MS)  # so the card is read, and seen, before the new pieces are there
        x = hike()
        x["png"] = ctx.window("pieces-on-use-updated")
        hold(0)
        r["changed"] = after(x)

        fixture("refreshed", USE_BLOCKS)
        r["refreshed"] = after(hike())
        fixture("due", USE_BLOCKS)
        r["due"] = after(hike())

        ctx.ask("/route/clear", "POST")
        ctx.ask(f"/areas/{ids['W']}", "DELETE", 300)
        ctx.ask("/settings?server=", "POST")
        r["removed"] = hike()
        r["removed"]["png"] = ctx.window("pieces-on-use-removed")
        r["holes"] = pieces()["holes"]
    finally:
        hold(0)
        pin_server(ctx, ctx.server)
        ctx.ask("/route/clear", "POST")
    bad = on_use_problems(r)
    return {**r, "skipped": not_checked(r), "error": "; ".join(bad) or None, "ok": not bad}


UNFINISHED = re.compile(r"^Preparing routes: [\d,]+ of [\d,]+ pieces; this route is planned once they are ready$")  # RoutesOnUse.kt stillPreparingLine
WAY_PREPARING = "Part of the map is still being prepared; this route is planned again once it is"  # RoutesOnUse.kt
WAY_UNBUILT = "Part of the map was not prepared; this route does without it"  # RoutesOnUse.kt WAY_UNBUILT


def waits_problems(r):
    """What went wrong with the pieces a route waits for, and with those that wait (tools/test_areas_part.py)."""
    out = by_server(r)
    late, same, tapped, cancel, fail = (r[k] for k in ("late", "same", "tapped", "cancel", "fail"))
    said = late["message"] or late["failure"] or ""
    if not UNFINISHED.match(said) and said != WAY_PREPARING:
        out.append(f"a hole past the wait: the card says {said!r}")
    if late["phaseAfter"] != "route" or late["messageAfter"]:
        out.append(f"a hole past the wait: the route was not planned again: {late['phaseAfter']}, {late['messageAfter']!r}")
    else:
        out += right_problems("a hole past the wait, planned again", late)
    if not same["ran"]:
        out.append("no automatic refresh ran: its marks are not shown")
    if same["message"] or same["built"] or same["builtAfter"]:
        out.append(f"an automatic refresh that changed nothing: {same['message']!r}, {same['built'] + same['builtAfter']} pieces built")
    if not tapped["built"] + tapped["builtAfter"]:
        out.append("a tapped Update left the pieces of an automatic refresh to wait")
    if cancel["built"] or cancel["builtAfter"] or "cancelled" not in (cancel["failure"] or cancel["message"] or "") and "not prepared" not in (cancel["failure"] or cancel["message"] or ""):
        out.append(f"Cancel on the route's pieces: {cancel['built'] + cancel['builtAfter']} built, the card says {cancel['failure'] or cancel['message']!r}")
    if not cancel["again"]["distanceM"]:
        out.append(f"the route planned again after Cancel: {cancel['again']}")
    out += asked_problems("the route planned again after Cancel", cancel["again"])
    if [x.get("times") for x in fail["leftOut"]] != [1] or fail["leftOut"][0].get("pauseMs") != 600000:
        out.append(f"a block that fails is not left out once for 10 minutes: {fail['leftOut']}")
    # the search goes round the block, so others it meets are built; the failing one is asked for once, and by the next route not at all
    asked = [b for a in fail["asks"] for b in a]
    if asked.count(USE_WAY) != 1 or fail["built"] > len(set(asked) - {USE_WAY}) or fail["second"]["lines"]:
        out.append(f"a block that failed was built or tried again at once: {fail['built']} built of {fail['asks']}, {fail['second']['lines']}")
    if not fail["mended"]["distanceM"]:
        out.append(f"no route once the block reads: {fail['mended']}")
    # with every piece there the route has one length; without the failing block it is a longer way round, and the same one twice
    way, whole = same["distanceM"], {"after the Update": tapped, "again after Cancel": cancel["again"], "once the block reads": fail["mended"]}
    for what, x in whole.items():
        if not way or x["distanceM"] and abs(x["distanceM"] - way) > 1 or x is tapped and not x["distanceM"]:  # no route is said above for the others
            out.append(f"the route's length {what}: {x['distanceM']} m, not {way} m")
    if not way or not fail["distanceM"] or fail["distanceM"] <= way or fail["second"]["distanceM"] != fail["distanceM"]:
        out.append(f"the way round a block that fails: {fail['distanceM']} m, then {fail['second']['distanceM']} m, with the block {way} m")
    for what in ("message", "failure", "messageAfter"):
        if re.search("is planned again|still being prepared", fail.get(what) or ""):
            out.append(f"a block that fails: the card waits for nothing: {fail[what]!r}")
    for what, x in r["ends"].items():
        if x["replans"] > 1:
            out.append(f"no pieces at the ends ({what}): the route was planned again {x['replans']} times with nothing changed")
        if x["messageAfter"] != WAY_UNBUILT:
            out.append(f"no pieces at the ends ({what}): the card says {x['messageAfter']!r}")
    return out


def step_pieces_waits(ctx):
    """Routing pieces that take longer than the route waits, an automatic refresh that changes nothing, a tapped Update after one,
    Cancel on "Your route", a block whose tiles cannot be read, and ends whose pieces were cancelled, cannot be read or are refused."""
    u = OnUse(ctx)
    r = {}
    try:
        u.fresh()
        u.hike()
        u.idle("both circles' routes")
        ctx.ask("/route/clear", "POST")

        # two ends with pieces and an unbuilt block between, past the wait
        u.fixture("hole", USE_WAY)
        u.hold(USE_HOLD_MS)
        x = u.hike(wait=1000)
        x["png"] = ctx.window("pieces-waits-late")
        r["late"] = u.after(x)
        u.hold(0)

        # an automatic refresh of both circles, their cells marked older, that finds every tile as it is
        ctx.ask("/route/clear", "POST")
        ctx.ask("/settings?keepMapsUpToDate=auto", "POST")  # setup's is tap, under which none runs
        for i in u.ids.values():
            ctx.ask(f"/areas/fixture/older?id={i}&cells=1000", "POST", 120)
        check = ctx.ask("/areas/refresh?now=1", "POST", 300)
        ctx.until("the refresh's end", lambda: ctx.ask("/areas/download").get("state") in (None, "idle", *ENDED), 600, 1.0)
        job = ctx.ask("/areas/download")
        ctx.ask("/settings?keepMapsUpToDate=tap", "POST")
        r["same"] = {"ran": bool(job.get("refresh")), "job": {k: job.get(k) for k in ("name", "state", "fetched", "alreadyCached", "missing", "refresh")}, "check": check.get("check"), **u.after(u.hike())}

        u.fixture("refreshed", USE_BLOCKS)
        for i in u.ids.values():
            ctx.ask(f"/areas/{i}/retry", "POST", 120)
            ctx.until("the Update", lambda: (lambda d: d.get("id") == i and d.get("state") in ENDED)(ctx.ask("/areas/download")), 600, 1.0)
        r["tapped"] = u.after(u.hike())

        ctx.ask("/route/clear", "POST")
        u.fixture("hole", USE_WAY)
        u.hold(USE_HOLD_MS)
        x = u.hike(on_line=lambda: u.fixture("cancel"))
        u.hold(0)
        x["png"] = ctx.window("pieces-waits-cancelled")
        r["cancel"] = u.after(x)
        r["cancel"]["again"] = u.hike()

        ctx.ask("/route/clear", "POST")
        u.fixture("fail", USE_WAY)
        r["fail"] = u.hike()
        r["fail"]["leftOut"] = [x for x in u.pieces()["leftOut"] if x["block"].endswith(USE_WAY)]
        r["fail"]["second"] = u.hike()
        r["fail"]["png"] = ctx.window("pieces-waits-unread")
        u.fixture("mend", USE_WAY)
        r["fail"]["mended"] = u.hike()
        r["fail"]["messageAfter"] = u.after(u.hike())["messageAfter"]

        # no piece at either end and none to come, though the areas are ready: planned once, on the roads near each end
        r["ends"] = {}
        for what in ("cancelled", "unread", "refused"):
            ctx.ask("/route/clear", "POST")
            u.idle("rest before the ends' pieces go")
            u.fixture("fail" if what == "unread" else "hole", USE_BLOCKS)
            if what == "cancelled":
                u.hold(USE_HOLD_MS)
            if what == "refused":
                ctx.ask("/route/guard?maxBytes=1", "POST")
            was = u.replans()
            x = u.after(u.hike(on_line=(lambda: u.fixture("cancel")) if what == "cancelled" else None))
            r["ends"][what] = {**x, "replans": u.replans() - was, "png": ctx.window(f"pieces-waits-ends-{what}")}
            u.hold(0)
            ctx.ask("/route/guard?clear=1", "POST")
            u.fixture("mend", USE_BLOCKS)
            ctx.ask("/route/clear", "POST")
            u.hike()
            u.idle("the pieces again")
    finally:
        u.hold(0)
        ctx.ask("/route/guard?clear=1", "POST")
        u.fixture("mend", USE_BLOCKS)
        ctx.ask("/settings?keepMapsUpToDate=tap", "POST")
        ctx.ask("/route/clear", "POST")
    bad = waits_problems(r)
    return {**r, "error": "; ".join(bad) or None, "ok": not bad}


def counts_of(lines):
    """[(done, total)] of the card's preparing lines."""
    return [tuple(int(g.replace(",", "")) for g in m.groups()) for m in map(PREPARING.match, lines) if m]


def plan_problems(r):
    """What went wrong with a plan of several steps, a Cancel in it, and a route under a download (tools/test_areas_part.py)."""
    out = by_server(r)
    steps, cancel, during = r["steps"], r["cancel"], r["during"]
    counts = counts_of(steps["lines"])
    if not steps["distanceM"] or steps["asks"] < 2:
        out.append(f"no route in several steps: {steps['distanceM']} m in {steps['asks']}")
    if steps["starts"] != 1:
        out.append(f"a plan of several steps started its notification {steps['starts']} times")
    if not counts or counts != sorted(counts) or counts[-1][1] < 3:
        out.append(f"the count does not go on from step to step: {counts}")
    if not cancel["cancelled"]:
        out.append("nothing to cancel between two steps")
    if cancel["builtSince"]:
        out.append(f"{cancel['builtSince']} pieces built after a Cancel between two steps")
    if not during["ran"]:
        out.append("the route was not planned while the download ran")
    if during["builtWhile"]:
        out.append(f"{during['builtWhile']} pieces built for the route while a download went on over them")
    if len(during["routes"]) > 2:
        out.append(f"the route was planned {len(during['routes'])} times under one download")
    if during["messageAfter"]:
        out.append(f"the download is over, the card says {during['messageAfter']!r}")
    return out


def step_pieces_plan(ctx):
    """One plan of several steps (its ends' pieces, then its way's) is one notification whose count goes on; a Cancel between two
    steps holds, for the areas' own builds too; a route planned while a download the user started goes on over its ground keeps its
    old pieces and is planned once more when that has ended."""
    u = OnUse(ctx)
    r = {}
    try:
        u.fresh()
        u.hike()
        u.idle("both circles' routes")

        ctx.ask("/route/clear", "POST")
        u.fixture("hole", USE_BLOCKS)
        u.hold(USE_HOLD_MS)
        r["steps"] = u.hike(shot="pieces-plan-steps")
        r["steps"]["asks"] = ((u.pieces().get("ask") or {}).get("plan") or {}).get("asks") or 0

        ctx.ask("/route/clear", "POST")
        u.idle("the pieces of both circles")
        u.fixture("hole", USE_BLOCKS)
        got = {}

        def between():
            """The Cancel once the ends' two pieces are there, before the way's."""
            ctx.until("the ends' pieces", lambda: (((u.pieces().get("ask") or {}).get("plan") or {}).get("done") or 0) >= 2, 120, 0.1)
            got["cancelled"] = u.fixture("cancel").get("cancelled")
            got["built"] = u.pieces()["built"]
        x = u.hike(on_line=between)
        time.sleep(30)
        r["cancel"] = {**x, "cancelled": got.get("cancelled"), "builtSince": u.pieces()["built"] - got.get("built", 0)}
        u.hold(0)

        ctx.ask("/route/clear", "POST")
        u.hike()
        u.hike(ends=USE_IN_W)
        u.idle("the pieces again")
        ctx.wipe()  # the tiles go, the pieces stay: each tile the Update brings back changes its block, until the last has it as it was
        area = u.ids["W"]
        ctx.ask(f"/areas/{area}/retry", "POST", 120)
        running = lambda: (lambda d: d.get("id") == area and d.get("state") not in ENDED)(ctx.ask("/areas/download"))
        ctx.until("half of circle W", lambda: (lambda d: d.get("id") == area and (d.get("done") or 0) * 2 > (d.get("planned") or 1e9))(ctx.ask("/areas/download")), 300, 0.1)
        ran, was, routes = running(), u.pieces()["built"], []
        first = u.hike(ends=USE_IN_W)
        built = u.pieces()["built"]

        def route():
            i = ((ctx.ask("/route?wait=0") or {}).get("route") or {}).get("id")
            if i and i not in routes:
                routes.append(i)
        while running():
            route()
            built = u.pieces()["built"]
            time.sleep(0.2)
        end = time.time() + 60
        while time.time() < end:
            route()
            time.sleep(0.5)
        r["during"] = {"ran": ran, "first": first, "builtWhile": built - was, "routes": routes, "builtAfter": u.pieces()["built"] - built, "messageAfter": u.card().get("message") if routes else "no route",
                       "png": ctx.window("pieces-plan-download")}
    finally:
        u.hold(0)
        ctx.ask("/route/clear", "POST")
    bad = plan_problems(r)
    return {**r, "error": "; ".join(bad) or None, "ok": not bad}
# end T578b


# T580
SHARDS_NAMES = {"W": "Longmire", "E": "Paradise"}  # each in one circle alone
SHARDS_GONE = "Cougar Falls"  # east of circle E, in no tile of W, whose wide tiles at its edge have all names of circle E itself
SHARDS_ROAD = "Longmire-to-Paradise Road"  # each circle has its own end of it
SHARDS_EDGE = "Tongue Mountain"  # 37 km south of circle W: of all its tiles only a z10 one at the edge has the name
SHARDS_BENCH = 1000
SHARDS_MERGE_MS = 100


def shards_problems(r):
    """What search over the shards got wrong (tools/test_areas_part.py)."""
    out = []
    for when in ("old", "built", "restart"):
        for n, h in r[when]["top"].items():
            if h != SHARDS_NAMES[n]:
                out.append(f"{when}: {SHARDS_NAMES[n]} is not the first hit of its name but {h}")
    for when in ("old", "built"):
        if r[when]["road"] != 1:
            out.append(f"{when}: {SHARDS_ROAD} is listed {r[when]['road']} times")
    if not r["built"]["edge"]:
        out.append(f"the wide tiles at the edge are not read: no {SHARDS_EDGE}")
    if r["old"]["files"] != 2 or r["old"]["rebuilt"]:
        out.append(f"the last release's two index files did not answer by themselves: {r['old']}")
    if r["built"]["files"] or not r["built"]["rebuilt"]:
        out.append(f"the shards did not take the place of the old files: {r['built']}")
    if r["built"]["twice"]:
        out.append(f"places listed twice: {r['built']['twice']}")
    if r["restart"]["rebuilt"]:
        out.append(f"{r['restart']['rebuilt']} shards built again after a start with the same tiles")
    d = r["during"]
    if not d["asked"] or d["missed"]:
        out.append(f"while the shards were built anew {d['missed']} of {d['asked']} queries were not answered")
    if not r["removed"]["before"] or r["removed"]["found"] or not r["removed"]["kept"]:
        out.append(f"after one area was removed: {r['removed']}")
    if r["box"] != SHARDS_NAMES["W"]:
        out.append(f"the search box shows {r['box']}")
    b = r["bench"]
    slow = {k: b[k]["medianMs"] for k in ("one", "every", "none") if b[k]["medianMs"] >= SHARDS_MERGE_MS}
    if slow or not b["one"]["hits"] or b["every"]["hits"] != 20:
        out.append(f"{b['shards']} shards: {slow or b}")
    if r["memory"]["bytes"] > r["memory"]["limitBytes"]:
        out.append(f"more indexes in memory than allowed: {r['memory']}")
    return out


def listed_twice(hits):
    """The names two hits of one kind have within the app's kilometre (MultiPackSearch.DUPLICATE_KM, SearchIndex.distanceKm)."""
    def km(a, b):
        dlon = (b["lon"] - a["lon"]) * math.cos(math.radians((a["lat"] + b["lat"]) / 2))
        return 6371 * math.radians(math.hypot(dlon, b["lat"] - a["lat"]))

    return sorted({a["name"] for i, a in enumerate(hits) for b in hits[i + 1:]
                   if a["name"] == b["name"] and a.get("kind") == b.get("kind") and km(a, b) <= 1.0})


def shard_has(data, name, kind):
    """Whether the index file [data] has an entry of exactly this name and kind code (SearchIndex: length and name, length and other
    name, kind). A hit does not tell: it is the one place that the shards' entries were joined to."""
    key, at = bytes([len(name.encode())]) + name.encode(), -1
    while (at := data.find(key, at + 1)) >= 0:
        alt = at + len(key)
        if alt < len(data) and data[alt] < 128 and data[alt + 1 + data[alt]:][:1] == bytes([kind]):
            return True
    return False


def shard_times(x):
    """What the last look and the builds of this process (the last 20) took."""
    s = x["shards"]
    return {"lookMs": s["lookMs"], "blocks": s["blocks"], "blocksCounted": s["blocksCounted"],
            "builds": [{k: b.get(k) for k in ("shard", "ms", "tiles", "entries")} for b in s["recent"]]}


class Search:
    """Search asked over the routes (T580's steps)."""

    def __init__(self, ctx):
        self.ctx = ctx

    def index(self):
        return self.ctx.ask("/search/status")["index"]

    def query(self, name):
        """The whole answer to [name], or None when there is none (no index yet)."""
        lat, lon = CIRCLES["W"]
        st, j, err = self.ctx.dev.call(f"/search?q={urllib.parse.quote(name)}&lat={lat}&lon={lon}&limit=20", "GET", 60)
        return j if st == 200 and not err else None

    def hits(self, name):
        j = self.query(name)
        return None if j is None else j.get("hits") or []

    def listed(self, name, kind=None):
        """The hits of exactly this name that are not of the map viewed earlier."""
        return [h for h in self.hits(name) or [] if h["name"] == name and h.get("source") != "cache" and kind in (None, h.get("kind"))]

    def holders(self, x, name, kind):
        """The shards of the index [x] whose files have an entry of this name and kind code."""
        out = []
        for shard in [p["shard"] for p in x["shards"]["list"] if p["shard"][0].isdigit()]:
            code, text = self.ctx.dev.runas(f"base64 files/search/shards/{shard.replace('/', '-')}-search.idx", timeout=60)
            if code:
                raise RuntimeError(f"reading the shard {shard}: exit {code} {text.strip()[:200]}")
            if shard_has(base64.b64decode("".join(text.split()), validate=True), name, kind):
                out.append(shard)
        return out

    def top(self, names):
        return {n: ((self.hits(SHARDS_NAMES[n]) or [{}])[0]).get("name") for n in names}

    def twice(self, names):
        """The names that the answer to one query lists twice; two queries may well have a place in common."""
        return sorted({t for n in names for t in listed_twice(self.hits(SHARDS_NAMES[n]) or [])})

    def settled(self, areas=0, maps=0):
        """The index once no run goes on and so many areas and maps are ready."""
        def ready():
            self.hits(SHARDS_NAMES["W"])  # a use: what is due is begun
            x = self.index()
            return x if not x["shards"]["phase"] and [len(x["areas"]), len(x["packs"])] == [areas, maps] and all(a["status"] == "ready" for a in x["areas"] + x["packs"]) else None
        return self.ctx.until("the search shards", ready, 600, 1.0)

    def ran(self, what):
        """The index at the end of the next run, looked for now."""
        was = self.index()["shards"]["runs"]
        self.ctx.ask("/search/recheck", "POST")
        return self.ctx.until(what, lambda: (lambda x: x if x["shards"]["runs"] > was and not x["shards"]["phase"] else None)(self.index()), 600)

    def parts(self):
        """The parts of index files that a write left behind."""
        code, out = self.ctx.dev.runas('find files/search files/areas -name "*.tmp"', timeout=60)
        if code and "No such file" not in out:
            raise RuntimeError(f"listing the index files: exit {code} {out.strip()[:200]}")
        return [n for n in out.split("\n") if n.strip().endswith(".tmp")]

    def area(self, centre, radius):
        """A circle's map tiles down to z14 downloaded whole, with elevation at z8 alone (a name needs none); its id."""
        ctx = self.ctx
        a = ctx.ask(f"/areas/download?parts=before&state=partial&around={centre[0]},{centre[1]}&radiusM={radius}&minZoom=8&maxZoom=14&demMaxZoom=8&name=T580", "POST", 120)["id"]
        ctx.ask(f"/areas/{a}/retry", "POST", 120)  # as Ctx.download: without the country's roads row
        d = ctx.until("the circle's download", lambda: (lambda d: d if d.get("id") == a and d.get("state") in ENDED else None)(ctx.ask("/areas/download")), 900, 1)
        if d["state"] != "done" or d.get("failed"):
            raise RuntimeError(f"the circle: {d['state']}, failed {d.get('failed')}: {d.get('error')}")
        return a

    def as_before(self, *queries):
        """The phone as the last release left it: that index file for each of [queries] (`area=<id>`, `pack=<name>`), no shard."""
        for q in queries:
            self.ctx.ask(f"/search/fixture/old-index?{q}", "POST", 300)


def step_search_shards(ctx):
    """Search over the shards of two downloaded areas: the last release's index files answer while no shard may be built, then the
    shards take their place; a start builds nothing; queries are answered while every shard is built anew; an area removed is no
    longer found. And what a query over a thousand made-up shards takes."""
    ids = ctx.only("W", "E")
    find = Search(ctx)
    index, hits = find.index, find.hits

    def top():
        return find.top(ids)

    def settled():
        return find.settled(len(ids))

    r = {}
    try:
        ctx.ask("/search/guard?maxBytes=1", "POST")
        for a in ids.values():
            ctx.ask(f"/search/fixture/old-index?area={a}", "POST", 300)
        got = top()
        x = index()
        r["old"] = {"top": got, "files": len(x["old"] or []), "rebuilt": x["shards"]["rebuilt"], "road": len(find.listed(SHARDS_ROAD))}
        before = x["shards"]["rebuilt"]
        ctx.until("the refused run's end", lambda: not index()["shards"]["phase"], 120)
    finally:
        ctx.ask("/search/guard?maxBytes=off", "POST")
    ctx.ask("/search/recheck", "POST")
    x = settled()
    s = x["shards"]
    r["built"] = {"top": top(), "files": len(x["old"] or []), "rebuilt": s["rebuilt"] - before, "twice": find.twice(ids),
                  "shards": s["planned"], "bytes": s["bytes"], "entries": s["entries"], "recent": s["recent"], "summaryBytes": s["summaryBytes"],
                  "road": len(find.listed(SHARDS_ROAD)), "edge": len(find.listed(SHARDS_EDGE)), "times": shard_times(x)}

    asked = missed = 0
    ctx.ask("/search/build", "POST")
    t0 = time.time()
    while time.time() - t0 < 300:
        now = index()["shards"]
        if now["rebuilt"] > s["rebuilt"] and not now["phase"]:
            break
        asked += 1
        if not hits(SHARDS_NAMES["W"]):
            missed += 1
    else:
        raise RuntimeError("the shards built anew: not within 300 s")
    r["during"] = {"asked": asked, "missed": missed}

    ctx.dev.restart()
    ctx.ready()
    got = top()
    x = settled()
    r["restart"] = {"top": got, "rebuilt": x["shards"]["rebuilt"], "compared": x["shards"]["compared"], "times": shard_times(x)}
    r["memory"] = x["shards"]["inMemory"]
    ctx.look(12)
    ctx.ask(f"/search/ui?focus=1&q={SHARDS_NAMES['W']}", "POST")
    r["box"] = (ctx.until("the search box's hits", lambda: ctx.ask("/search/status")["ui"]["hits"], 30) or [None])[0]
    time.sleep(1)  # the hits are there before they are drawn
    r["png"] = ctx.window("search-shards")  # the box with its hits, whole
    ctx.ask("/search/clear", "POST")
    ctx.ask("/search/ui?focus=0", "POST")

    def gone():
        return [h["name"] for h in find.listed(SHARDS_GONE)]
    before = gone()
    ctx.ask(f"/areas/{ids.pop('E')}", "DELETE", 300)
    find.ran("the run after an area was removed")  # settled() alone may ask before it has begun
    settled()
    r["removed"] = {"before": before, "found": gone(), "kept": bool(hits(SHARDS_NAMES["W"]))}
    r["bench"] = ctx.ask(f"/search/bench?shards={SHARDS_BENCH}", "GET", 300)
    bad = shards_problems(r)
    return {**r, "error": "; ".join(bad) or None, "ok": not bad}


def detail_problems(r):
    """What search got wrong over an area at Less detail (z13) with one at Full (z14) inside its blocks."""
    out = []
    if r["zooms"] != {"W": 13, "E": 14}:
        out.append(f"the areas' deepest zooms are {r['zooms']}")
    if r["files"]:
        out.append(f"{r['files']} old index files are still there")
    for when in ("old", "built"):
        for n, h in r[when].items():
            if h != SHARDS_NAMES[n]:
                out.append(f"{when}: {SHARDS_NAMES[n]} is not the first hit of its name but {h}")
    if r["twice"]:
        out.append(f"places listed twice: {r['twice']}")
    return out


def step_search_detail(ctx):
    """Two areas of one server in one map block, one at Less detail, one at Full: a name that only the first has is still found when
    the shards have taken the place of the old index files."""
    ctx.clear()
    ids = {"W": ctx.download("W", detail="less")[0], "E": ctx.download("E")[0]}
    find = Search(ctx)
    find.as_before(*(f"area={a}" for a in ids.values()))
    old = find.top(ids)
    x = find.settled(len(ids))
    r = {"old": old, "built": find.top(ids), "files": len(x["old"] or []), "zooms": {n: next(a["deepestZoom"] for a in x["areas"] if a["areaId"] == i) for n, i in ids.items()},
         "twice": find.twice(ids), "shards": x["shards"]["planned"]}
    bad = detail_problems(r)
    return {**r, "error": "; ".join(bad) or None, "ok": not bad}


SHARDS_REST_S = 10


def box_problems(r):
    """What the search box and the shards' builds got wrong when something was short."""
    out = []
    if r["rest"]["hits"] != SHARDS_NAMES["E"]:
        out.append(f"the box shows {r['rest']['hits']}")
    if r["rest"]["reads"]:
        out.append(f"{r['rest']['reads']} indexes read in {SHARDS_REST_S} s with the text left in the box")
    if r["during"]["hits"] != SHARDS_NAMES["W"]:
        out.append(f"the box shows no hit while the shards are built: {r['during']}")
    f = r["full"]
    if not f["failed"] or f["files"] != 2 or f["shards"] or f["top"] != SHARDS_NAMES["W"]:
        out.append(f"with a full storage the old files did not stay and answer: {f}")
    if f["tmp"]:
        out.append(f"parts of files left by the full storage: {f['tmp']}")
    if f["after"]["files"] or f["after"]["failed"]:
        out.append(f"with room again the shards were not built: {f['after']}")
    m = r["memory"]
    if not m["fewer"] or m["files"] != 2:
        out.append(f"with little memory: {m['fewer']} shards of fewer zooms, {m['files']} old files (2 wanted)")
    if m["after"]["fewer"] or m["after"]["files"]:
        out.append(f"with memory again: {m['after']}")
    d = r["damaged"]
    if d["rebuilt"] != 1 or d["top"] != SHARDS_NAMES["W"]:
        out.append(f"a damaged shard was not built again: {d}")
    s = r["restart"]
    if s["rebuilt"] or s["blocksCounted"] or s["cutShort"] or s["top"] != SHARDS_NAMES["W"]:
        out.append(f"after a start: {s}")
    return out


def step_search_box(ctx):
    """The search box with its text left in it, and during a build; then builds with a full storage, with little memory and after a
    damaged file; then the first query after a start."""
    ids = ctx.only("W", "E")
    find = Search(ctx)
    old = [f"area={a}" for a in ids.values()]
    x = find.settled(len(ids))
    r = {}

    def box():
        return (ctx.ask("/search/status")["ui"]["hits"] or [None])[0]

    ctx.look(12)
    try:
        ctx.ask(f"/search/ui?focus=1&q={SHARDS_NAMES['E']}", "POST")
        shows = ctx.until("the search box's hits", box, 30)
        time.sleep(3)
        was = find.index()["shards"]["inMemory"]["reads"]
        time.sleep(SHARDS_REST_S)
        r["rest"] = {"hits": shows, "reads": find.index()["shards"]["inMemory"]["reads"] - was}
        ctx.ask("/search/ui?focus=1&q=", "POST")

        ctx.ask("/search/build", "POST")
        ctx.ask(f"/search/ui?focus=1&q={SHARDS_NAMES['W']}", "POST")
        r["during"] = {"hits": None}
        t0 = time.time()
        while time.time() - t0 < 120:
            s = ctx.ask("/search/status")
            if not s["index"]["shards"]["phase"]:
                break
            if s["ui"]["hits"]:
                r["during"] = {"hits": s["ui"]["hits"][0], "phase": s["index"]["shards"]["phase"], "ms": round((time.time() - t0) * 1000)}
                break
        r["png"] = ctx.window("search-box-building")
    finally:
        ctx.ask("/search/clear", "POST")
        ctx.ask("/search/ui?focus=0", "POST")
    find.settled(len(ids))
    weight = max((b.get("guard") or {}).get("estimateBytes") or 0 for b in find.index()["shards"]["recent"])
    r["peakHeapBytes"] = max(b.get("peakHeapBytes") or 0 for b in find.index()["shards"]["recent"])

    ctx.ask("/search/fixture/full?on=1", "POST")
    try:
        find.as_before(*old)
        x = find.ran("the run with a full storage")
        r["full"] = {"failed": len(x["shards"]["failed"]), "files": len(x["old"] or []), "shards": x["shards"]["files"], "top": find.top("W")["W"], "tmp": find.parts()}
    finally:
        ctx.ask("/search/fixture/full?on=0", "POST")
    find.ran("the run with room")
    x = find.settled(len(ids))
    r["full"]["after"] = {"failed": len(x["shards"]["failed"]), "files": len(x["old"] or [])}

    ctx.ask(f"/search/guard?maxBytes={weight - 1}", "POST")
    try:
        find.as_before(*old)
        x = find.ran("the run with little memory")
        r["memory"] = {"weightBytes": weight, "fewer": x["shards"]["fewerZooms"], "files": len(x["old"] or [])}
    finally:
        ctx.ask("/search/guard?maxBytes=off", "POST")
    find.ran("the run with memory")
    x = find.settled(len(ids))
    r["memory"]["after"] = {"fewer": x["shards"]["fewerZooms"], "files": len(x["old"] or [])}

    was = x["shards"]["rebuilt"]
    ctx.ask(f"/search/fixture/damage?shard={urllib.parse.quote(max(x['shards']['list'], key=lambda p: p['entries'] or 0)['shard'])}", "POST")
    find.hits(SHARDS_NAMES["W"])  # the use that finds it
    x = find.settled(len(ids))
    r["damaged"] = {"rebuilt": x["shards"]["rebuilt"] - was, "top": find.top("W")["W"]}

    ctx.dev.restart()
    ctx.ready()
    first = find.query(SHARDS_NAMES["W"]) or {}
    s = find.settled(len(ids))["shards"]
    r["restart"] = {"top": ((first.get("hits") or [{}])[0]).get("name"), "cutShort": first.get("cutShort"), "queryMs": first.get("queryMs"), "rebuilt": s["rebuilt"],
                    "blocksCounted": s["blocksCounted"], "blocks": s["blocks"], "lookMs": s["lookMs"]}
    bad = box_problems(r)
    return {**r, "error": "; ".join(bad) or None, "ok": not bad}


def typed(ctx, find, old):
    """The place's name typed letter by letter while only the old file of [old] is there and the heap has room for no index: each
    query's time, and that of the box when the letters come faster than it answers."""
    name, r = SHARDS_NAMES["E"].lower(), {"letters": [], "boxMs": None}
    ctx.ask("/search/guard?maxBytes=1", "POST")
    try:
        find.as_before(old)
        ctx.ask("/search/fixture/no-room?on=1", "POST")
        find.ran("the refused run")
        for n in range(1, len(name) + 1):
            j = find.query(name[:n]) or {}
            r["letters"].append({"q": name[:n], "ms": j.get("queryMs"), "cutShort": j.get("cutShort", True), "top": ((j.get("hits") or [{}])[0]).get("name")})
        ctx.look(12)
        for n in range(1, len(name) + 1):
            ctx.ask(f"/search/ui?focus=1&wait=0&q={name[:n]}", "POST")
        t0 = time.time()
        ctx.until("the box's hits", lambda: (ctx.ask("/search/status")["ui"]["hits"] or [None])[0] == SHARDS_NAMES["E"], 30, 0.1)
        r["boxMs"] = round((time.time() - t0) * 1000)
    finally:
        ctx.ask("/search/fixture/no-room?on=0", "POST")
        ctx.ask("/search/guard?maxBytes=off", "POST")
        ctx.ask("/search/clear", "POST")
        ctx.ask("/search/ui?focus=0", "POST")
    return r


def map_problems(r):
    """What search got wrong over an offline map: after the update, and switched off and on under a build."""
    out = []
    f = r["first"]
    if f["cutShort"] or f["top"] != SHARDS_NAMES["E"]:
        out.append(f"the first query after the update: {f}")
    if r["files"]:
        out.append("the map's old index file is still there")
    t = r["typed"]
    slow = [q for q in t["letters"] if q["ms"] is None or q["ms"] > SHARDS_QUERY_MS + SHARDS_SLACK_MS]
    if slow:
        out.append(f"queries that went on past their time: {slow}")
    if t["letters"][-1]["cutShort"] or t["letters"][-1]["top"] != SHARDS_NAMES["E"]:
        out.append(f"the old file read through in {SHARDS_QUERY_MS} ms does not give the place: {t['letters'][-1]}")
    if t["boxMs"] is None or t["boxMs"] > 2 * SHARDS_QUERY_MS:
        out.append(f"the box typed into letter by letter answered after {t['boxMs']} ms")
    a = r["again"]
    if a["blocksCounted"] or not r["blocksCounted"] or a["lookMs"] >= r["lookMs"] or a["rebuilt"]:
        out.append(f"the second start looked at {r['blocksCounted']} blocks in {r['lookMs']} ms again: {a}")
    s = r["switched"]
    if not s["under"] or s["failed"] or s["error"] or s["top"] != SHARDS_NAMES["E"]:
        out.append(f"the map switched off and on under a build: {s}")
    return out


SHARDS_QUERY_MS = 1500  # PlaceSearch.QUERY_MS
SHARDS_SLACK_MS = 500  # the summaries read, and a chunk begun before the time was up


def step_search_map(ctx):
    """The largest offline map here with the index file the last release kept of it: the first query after a start is whole; the file
    read through, as with no memory for it, answers in time at each letter typed; the shards take the file's place; the next start
    counts no block again; and the map switched off and on under a build is searched at its end."""
    ctx.clear()
    lat, lon = CIRCLES["A"]
    rows = [r for r in ctx.ask("/areas/rows").get("rows") or [] if r.get("pack") and isinstance(r.get("bounds"), list) and r["bounds"][0] <= lon <= r["bounds"][2] and r["bounds"][1] <= lat <= r["bounds"][3]]
    if not rows:
        raise RuntimeError("no offline map over Rainier on this phone")
    row = max(rows, key=lambda r: r.get("bytes") or 0)
    pack = urllib.parse.quote(row["pack"])

    def switch(off):
        ctx.ask(f"/areas/rows/off?id=pack:{pack}&off={off}", "POST")
    find = Search(ctx)
    switch(0)
    try:
        find.as_before(f"pack={pack}")
        size = sum(o["bytes"] for o in find.index()["old"] or [])
        ctx.dev.restart()
        ctx.ready()
        first = find.query(SHARDS_NAMES["E"]) or {}
        r = {"map": row["pack"], "mapBytes": row.get("bytes"), "oldIndexBytes": size,
             "first": {"top": ((first.get("hits") or [{}])[0]).get("name"), "cutShort": first.get("cutShort", True), "queryMs": first.get("queryMs"), "rebuilt": find.index()["shards"]["rebuilt"]}}
        x = find.settled(maps=1)
        s = x["shards"]
        r.update({"files": len(x["old"] or []), "shards": s["planned"], "blocks": s["blocks"], "blocksCounted": s["blocksCounted"], "lookMs": s["lookMs"],
                  "peakHeapBytes": max(b.get("peakHeapBytes") or 0 for b in s["recent"])})
        ctx.dev.restart()
        ctx.ready()
        s = find.settled(maps=1)["shards"]
        r["again"] = {k: s[k] for k in ("blocksCounted", "lookMs", "rebuilt")}
        r["typed"] = typed(ctx, find, f"pack={pack}")
        find.ran("the run with memory")
        r["files"] += len(find.settled(maps=1)["old"] or [])
        ctx.ask("/search/build", "POST")
        under = ctx.until("a build", lambda: find.index()["shards"]["building"], 120, 0.1)
        switch(1)
        switch(0)
        x = find.settled(maps=1)
        r["switched"] = {"under": under, "failed": x["shards"]["failed"], "error": x["shards"]["error"], "top": find.top("E")["E"]}
    finally:
        switch(1)
    bad = map_problems(r)
    return {**r, "error": "; ".join(bad) or None, "ok": not bad}


# Lake McDonald in the public area `glacier-park` (areas.json), 15 km long: the side of a z8 tile, 113.906 W, cuts its upper end.
SHARDS_LAKE = "Lake McDonald"
LAKE_CODE = 20  # PlaceKind.LAKE
SHARDS_LAKES = {"border": ((48.580, -113.925), 9000), "edge": ((48.535, -113.985), 3000)}  # the whole lake, and its lower end alone


def lakes_problems(r):
    """What search got wrong about a lake that two shards have, or that the area's edge cuts."""
    out = [f"{case}: {SHARDS_LAKE} is listed {r[case]['listed']} times" for case in SHARDS_LAKES if r[case]["listed"] != 1]
    if len(r["border"]["holders"]) < 2:
        out.append(f"only {r['border']['holders']} of the shards {r['border']['shards']} has the lake: the step shows nothing")
    return out


def step_search_lakes(ctx):
    """A lake cut by the border of two shards, and one cut by the edge of its area: each is listed once."""
    find, r = Search(ctx), {}
    for case, (centre, radius) in SHARDS_LAKES.items():
        ctx.clear()
        find.area(centre, radius)
        x = find.settled(1)
        hits = find.listed(SHARDS_LAKE, "lake")
        r[case] = {"listed": len(hits), "at": [[h["lat"], h["lon"]] for h in hits], "shards": [p["shard"] for p in x["shards"]["list"]],
                   "holders": find.holders(x, SHARDS_LAKE, LAKE_CODE), "times": shard_times(x)}
    bad = lakes_problems(r)
    return {**r, "error": "; ".join(bad) or None, "ok": not bad}


SHARDS_WALK = ((46.7500, -121.8120), (46.7560, -121.8080))  # inside circle W, by the trail at Longmire


def other_problems(r):
    """What an area lost when another server was set."""
    a, b = r["own"], r["other"]
    out = [f"with its own server: no {k}" for k in ("place", "walkM", "peaks") if not a[k]]
    return out + [f"with another server set {k} is {b[k]}, not {a[k]}" for k in a if a[k] and a[k] != b[k]]


def step_search_other_server(ctx):
    """An area fetched from one server, and another one set (--other-server): the same place, walk and peak names. Without the
    option it is passed over."""
    if not ctx.other:
        return {"skipped": "no --other-server", "error": None, "ok": True}
    ctx.only("W")
    find = Search(ctx)
    lat, lon = CIRCLES["W"]
    a, b = SHARDS_WALK

    def seen():
        find.settled(1)
        walk = ctx.ask(f"/route?from={a[0]},{a[1]}&to={b[0]},{b[1]}&mode=hike&wait=300000", "POST", 330)
        names = ((ctx.ask(f"/agree?lat={lat}&lon={lon}", "GET", 120).get("names") or {}).get("horizon") or {})
        ctx.ask("/route/clear", "POST")
        return {"place": find.top("W")["W"], "walkM": (walk.get("route") or {}).get("distanceM"), "peaks": names.get("first")}
    r = {"own": seen()}
    try:
        pin_server(ctx, ctx.other)
        ctx.until("the other server", lambda: (ctx.ask("/online").get("fetcher") or {}).get("server") == ctx.other, 60)
        ctx.dev.restart()
        r["other"] = seen()
    finally:
        pin_server(ctx, ctx.server)
        ctx.ready()
    bad = other_problems(r)
    return {**r, "error": "; ".join(bad) or None, "ok": not bad}
# end T580


STEPS = {
    "circle-full": step_circle_full,  # T571
    "overlap-remove": step_overlap_remove,  # T571
    "held-view": step_held_view,  # T571
    "clear-restart": step_clear_restart,  # T593
    "area-readers": step_area_readers,  # T567
    "route-pieces": step_route_pieces,  # T578a
    "joined": step_joined,  # T578d
    "pieces-on-use": step_pieces_on_use,  # T578b
    "pieces-waits": step_pieces_waits,  # T578b
    "pieces-plan": step_pieces_plan,  # T578b
    "search-shards": step_search_shards,  # T580
    "search-detail": step_search_detail,  # T580
    "search-box": step_search_box,  # T580
    "search-map": step_search_map,  # T580
    "search-lakes": step_search_lakes,  # T580
    "search-other-server": step_search_other_server,  # T580
}


def run(ctx, names):
    rep = {"schema": 1, "part": "areas", "server": ctx.server, "steps": [], "emuReboots": []}
    found = rep["setup"] = {}
    for step, ground in (("route-pieces", lambda: pieces_ground(ctx)), ("joined", lambda: joined_ground(ctx))):  # T578c, T578d: before anything is deleted
        if step not in names:
            continue
        try:
            why = ground()
            no = {"skipped": why, "error": None, "ok": True}  # the sweep's summary names a skipped step with its reason
        except Exception as e:
            why = f"{type(e).__name__}: {e}"[:300]
            no = {"ok": False, "error": f"setup, not the app: {why}; the step was not run"}
        if why:
            rep["steps"].append({"step": step, **no, "seconds": 0})
            names = [n for n in names if n != step]
            if not names:
                rep["restoreProblems"] = []
                return rep
    try:
        setup(ctx, found)
        for name in names:
            t0 = time.time()
            try:
                r = emu_reboot.before(ctx.dev.serial, name)
                if r:
                    rep["emuReboots"].append(r)
                    if r.get("rebooted"):
                        ctx.dev.restart()
                        pin_server(ctx, ctx.server)
                s = STEPS[name](ctx)
            except Exception as e:
                s = {"ok": False, "error": f"{type(e).__name__}: {e}"[:500]}
            if ctx.orphans:
                s["orphans"], ctx.orphans = ctx.orphans, []
            rep["steps"].append({"step": name, **s, "seconds": round(time.time() - t0, 1)})
    except Exception as e:
        rep["error"] = f"setup: {type(e).__name__}: {e}"[:500]
    rep["restoreProblems"] = restore(ctx, found)
    return rep


def main(argv=None):
    ap = argparse.ArgumentParser(description="T571: the offline areas' device steps (the sweep's part areas)")
    ap.add_argument("--serial", required=True)
    ap.add_argument("--port", type=int, default=8696)
    ap.add_argument("--server", required=True, help="the server the phone downloads from, as the phone names it (http://10.0.2.2:<port>)")
    ap.add_argument("--other-server", default="", help="a second server with other tiles, for search-other-server")
    ap.add_argument("--steps", default="", help="comma-separated; default all: " + ", ".join(STEPS))
    ap.add_argument("--circle-runs", type=int, default=1, help="times each download or removal is measured")
    ap.add_argument("--open-runs", type=int, default=3, help="cold openings of the held view")
    ap.add_argument("--out", default=os.path.join("out", "areas", "areas.json"))
    a = ap.parse_args(argv)
    try:
        names = parse_steps(a.steps)
        if not re.fullmatch(r"emulator-\d+", a.serial):
            raise ValueError("emulators only: the part removes the areas it finds")
        if not re.fullmatch(r"http://10\.0\.2\.2:\d+", a.server):
            raise ValueError(f"--server must be the PC's own, http://10.0.2.2:<port>, not {a.server!r}")
        if a.other_server and (not re.fullmatch(r"http://10\.0\.2\.2:\d+", a.other_server) or a.other_server == a.server):
            raise ValueError(f"--other-server must be another of the PC's own, not {a.other_server!r}")
    except ValueError as e:
        ap.error(str(e))
    out_dir = os.path.dirname(os.path.abspath(a.out))
    os.makedirs(out_dir, exist_ok=True)
    try:
        dev = fx.Device(a.serial, a.port)
        attach(dev)
        rep = run(Ctx(dev, a.server, out_dir, a.circle_runs, a.open_runs, a.other_server), names)
    except Exception as e:
        rep = {"schema": 1, "part": "areas", "steps": [], "error": f"{type(e).__name__}: {e}"[:500]}
    rep["ok"] = not rep.get("error") and not rep.get("restoreProblems") and all(s["ok"] for s in rep["steps"])
    if not rep["ok"] and not rep.get("error") and rep.get("restoreProblems") and all(s["ok"] for s in rep["steps"]):
        rep["error"] = "restore: " + "; ".join(rep["restoreProblems"])
    with open(a.out, "w", encoding="utf-8", newline="\n") as fh:
        json.dump(rep, fh, indent=1)
    print(json.dumps(rep))
    return 0 if rep["ok"] else 1


if __name__ == "__main__":
    sys.exit(main())
