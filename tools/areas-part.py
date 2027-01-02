#!/usr/bin/env python3
"""T571: the sweep's part `areas`: the device steps of the offline areas kept as tiles (ADR 0089's wave), debug build.

    python -I tools/areas-part.py --serial emulator-5574 --port 9071 --server http://10.0.2.2:8698 [--steps circle-full,...]
                                  [--circle-runs 3] [--open-runs 3] [--out out/areas/areas.json]
                                  [--old-apk <a debug APK of the last release>] [--long] [--half <half of the one step>]

Prints one JSON object (and writes it to --out): `steps`, each with `step`, `ok`, `error` and its figures. Exit 0 when every
step is ok. Emulators only: the part deletes the area records it finds that are no region map's.

A task adds a step as a function between `# Tnn` and `# end Tnn`, `def step_x(ctx)` returning its dict (`ok` last), and a line
in STEPS. **A step leans on no other**: it calls `ctx.only(...)` for the areas it needs, which fetches what is not there, so
`--steps` runs any one alone and a reboot between two (tools/android_emu_reboot.py) costs nothing but time.

What is pinned, since an earlier part or the clock could move a figure (`setup` in the report says what was found; what can
be is put back at the end):
- the source: --server, the direct sources off (`POST /firstrun/direct?on=0`) before it is set. No server is an error: the
  part never reads the public map host. `grant` (T573b) has them on, each address pointed at a stand-in on this PC before that.
- the phone's own maps and areas are moved aside with the app stopped (T589, tools/device_maps.py: a tile a map holds is not fetched)
  and back at the end, after a run that was killed too (`python -I tools/device_maps.py back --serial S`); a step that needs a map
  opens the fixture's Rainier files (--dem, --osm). The trips' corridor width is 0 (a corridor is a pinned area too); the tile cache is emptied, pinned tiles too, before each circle.
- the clock: an opening may refresh offline maps by itself, by the day's count (`keepMapsUpToDate`), which would fetch or load the
  phone during a figure: set to `tap`. Nothing else in the steps reads the date.
- the ground: `search-lakes` needs the vector tiles of circle D too, at Lake McDonald in the public area `glacier-park`. Before anything is deleted the server is asked which vector
  and elevation tiles it holds for the step's circles (`GET /live/sources`, which fetches none), and when one is lacking that step is
  skipped, with what is lacking as its reason. `server-pieces` (T583a) needs an offline map with elevation on the
  server whose box holds circle S's two blocks whole (that of Rainier, `docs/reference/machines.md`) and its routing pieces built, which the
  server does by itself after its start (not with `--no-build-graphs`) (`GET /route/status` `pieces.packs[].complete`); it is skipped until then.
- the public map host is never asked, so start the server cut off from it, on a tile cache of its own that holds the steps' tiles of one version of the
  public map (T621: `DYSTOPO_CACHE` and `DYSTOPO_TILE_CACHE` both `out/areas-cache`, made by `tools/areas-cache.py make`; the shared cache moves on to a new version every week, of which
  it holds next to nothing). tools/areas-scenario.ps1 starts such a server and runs steps on it. By hand (Windows; DEVTOOL_OPTS is read by devtool.bat):
      DEVTOOL_OPTS=-Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=9 -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=9
        "-Dhttp.nonProxyHosts=localhost|127.*|prd-tnm.s3.amazonaws.com|tnmaccess.nationalmap.gov|copernicus-dem-30m.s3.amazonaws.com|cdn.proj.org"
  (one line): nothing listens on port 9, and only the elevation hosts are reached past it. Ask such a server for `/version` once: it
  then knows from its own copy which build of the vector map it holds, and until then it reports every cached tile as lacking.
- text size, display size and rotation are what tools/sweep.ps1 sets; the day palette is set here (`cmd uimode night no`).
- the block store (T572a): a download's tiles are in blocks, or kept aside; `held()` counts them with the loose ones, by tile. A
  block no area wants after a clear is an orphan too.
- the tile store's own state: files a clear leaves (tiles the index does not list) are deleted with the app stopped (`orphans`
  counts them), and the held view starts from a store made new. Before T593 a clear, the same tiles again and a kill left such
  files; `clear-restart` is that sequence.
- the held view: airplane mode and the process stopped before each opening. The first opening (`first`) also walks the new store
  and makes the view's contours, which the store then keeps, so it stands apart from `runs`. Times are the device's own
  clock and depend on the PC's load: only their presence is asserted.
"""
import argparse
import base64
import functools
import gzip
import hashlib
import http.server
import importlib.util
import io
import itertools
import json
import math
import os
import re
import struct
import subprocess
import sys
import tarfile
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
import zlib

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)  # python -I leaves the script's folder off the path


def _load(name, file):
    spec = importlib.util.spec_from_file_location(name, os.path.join(HERE, file))
    m = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(m)
    return m


fx = _load("two_maps_fixture", "two-maps-fixture.py")
import device_maps  # noqa: E402  (T589)

emu_reboot = _load("android_emu_reboot", "android_emu_reboot.py")
frames = _load("android_check", "android-check.py")  # T572b: its pictures' reader
standin = _load("osm_standin", "osm-standin.py")  # T573b

STORE = "no_backup/tiles"  # the tile cache under the app's data folder (OnlineService.storeDir)
BLOCKS = "no_backup/blocks"  # T572a: the downloads' blocks (BlockStore.DIR)
RADIUS_M = 5000
DETAIL = "full"
# Two circles in the public area `rainier` (areas.json), their centres 3.8 km apart, so they overlap.
CIRCLES = {"A": (46.853, -121.76), "B": (46.853, -121.71),
           "W": (46.755, -121.815), "E": (46.770, -121.715),  # T578a: Longmire, Reflection Lakes; one trail joins them
           "D": (48.580, -113.925),  # T578c: Lake McDonald, in the public area `glacier-park`: ground no map of Rainier covers
           # T583a: Summerland, in two blocks that lie whole inside the Rainier map's box. It fits them by its margin: the circle ends
           # in z15 row 11550, a download's margin of one z15 tile (Blocks.kt MARGIN_ZOOM) is row 11551, the last of block 721. One
           # tile more of margin, or 850 m of radius, makes it four blocks, and `ready` is then red by its count: no fault of the app.
           "S": (46.860, -121.640)}
# T578c: the zooms of a circle that is no map detail: circle D takes the map tiles that pieces are built of and, as the areas of
# `search-lakes`, elevation at z8 alone (a piece needs none), so nobody is asked for elevation there: at 48.58 N Canada's host would be too.
CIRCLE_ZOOMS = {"D": (8, 14, 8)}
PIECES_HIKE = ((46.7500, -121.8120), (46.7690, -121.7270))  # T578a: Longmire, in W alone, to Reflection Lakes, in E alone
PIECES_HIKE_M = 9346  # its length on the Rainier map, by the Wonderland Trail
FILL = 1400  # made-up tiles of clear-restart: about a circle's
MAP_OWN = 100  # more tiles than the map on screen puts in the store by itself (50 the most seen)
TILE_ROUTES = ("dem", "osm", "contours", "shade")
ENDED = ("done", "partial", "failed", "refused", "cancelled")  # a partial would go on by itself minutes later: here it is a failure
LOOP_RESTS_S = 10  # T573a: a tap that waits this long with the loop at rest is one that ended without all it asked for


# ---------- pure helpers (tools/test_areas_part.py) ----------

def parse_store(text):
    """{path: (bytes, allocated bytes)} from `stat -c "%s %b %n"` lines; %b counts 512-byte blocks."""
    out = {}
    for line in text.splitlines():
        m = re.fullmatch(r"(\d+) (\d+) (\S.*)", line.strip())
        if m:
            out[m.group(3)] = (int(m.group(1)), int(m.group(2)) * 512)
    return out


def stat_all(root):
    """The command that lists the files under [root] for [parse_store], in groups: one command line does not hold 80,000 names."""
    return f'find {root} -type f | xargs -r -n 500 stat -c "%s %b %n"'


def listing(code, text):
    """The files of a listing of the tile store. A failed one is an error, never an empty store, unless what is missing is the
    store itself or a file deleted while it ran ("No such file")."""
    if (code != 0 or re.search("^find: ", text, re.M)) and "No such file" not in text:  # the exit is that of xargs
        raise RuntimeError(f"listing the tile store: exit {code}: {text.strip()[-200:]}")
    return parse_store(text)


def total(files):
    """{"tiles", "bytes", "diskBytes"} of a store listing."""
    return {"tiles": len(files), "bytes": sum(b for b, _ in files.values()), "diskBytes": sum(d for _, d in files.values())}


def less(a, b):
    """The files of a that b lacks."""
    return {k: v for k, v in a.items() if k not in b}


def overlap_problems(only_a, both, after, stands=()):
    """What the removal of B did wrong whatever the store's shape: a tile of A gone, nothing freed. What only B held and is
    still there is a figure (`leftBehind`), not a failure: before ADR 0089's blocks a removal deletes the tiles of the
    area's plan and leaves the rest of the whole cells its download fetched to the cache budget, unpinned. [stands]: how the
    area kept stood by the tiles it asks for (`ctx.stands`), {when: standing}."""
    out = [f"{when}, the area kept is not whole by what it asks for: {json.dumps(s)[:300]}" for when, s in dict(stands).items() if not stands_whole(s)]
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


def index_names(data):
    """T621: the paths under the store that the app's saved index ([data], `tiles.index`) lists; its format: TileIndexSnapshot in TileIndex.kt."""
    head, _, body = data.partition(b"\n\n")
    lines = head.decode("utf-8").split("\n")
    if lines[0] != "DYSTOPO-TILE-INDEX" or "format: 2" not in lines:
        raise ValueError(f"not a tile index of format 2: {lines[:2]}")
    if int.from_bytes(body[-8:], "big") != zlib.crc32(data[:-8]):
        raise ValueError("the tile index has a bad checksum")
    at = 0

    def number():
        nonlocal at
        v = shift = 0
        while True:
            b = body[at]
            at += 1
            v |= (b & 0x7f) << shift
            if b < 0x80:
                return v
            shift += 7

    def text():
        nonlocal at
        n = int.from_bytes(body[at:at + 2], "big")
        at += 2 + n
        return body[at - n:at].decode("utf-8")
    ends, out = [(text(), text())[1] for _ in range(number())], set()
    for _ in range(number()):
        folder = text()
        for _ in range(number()):
            tag = number()
            name = f"{number()}.{ends[tag - 1]}" if tag else text()
            number(), number()  # its bytes and its minute
            at += 1  # its flags
            out.add(f"{folder}/{name}" if folder else name)
    if f"entries: {len(out)}" not in lines or at != len(body) - 8:
        raise ValueError(f"{len(out)} entries read of the tile index, which says {[x for x in lines if x.startswith('entries')]}")
    return out


def half_written(name):
    """T621: whether a file of the store is one that TileCache.put was writing (`<name>.<thread>.tmp`, renamed to `<name>` when it is whole): a stop
    then leaves it. The index lists none, so Clear does not delete it; only a start that walks the store does, once it is a minute old."""
    return name.endswith(".tmp")


def clear_restart_problems(r):
    """T593: what a start after a clear, the same tiles again and a stop got wrong. T621: a file half written at the stop is a figure (`tmpAfter`, `leftTmp`), no fault."""
    out = []
    if not r["fromSnapshot"]:
        out.append("the start walked the store: it proves nothing about the journal")
    if r["indexEntries"] < r["filesAfter"]:
        out.append(f"the index lists {r['indexEntries']} of {r['filesAfter']} files")
    if r.get("indexLacks"):
        out.append(f"the index lacks {r['indexLacks']} of the files: {', '.join(k for k in r['lacking'] if not half_written(k))}")
    if r["filesAfter"] < r["planned"]:
        out.append(f"{r['filesAfter']} of the {r['planned']} tiles written are there after the start")
    if r["leftByClear"] > MAP_OWN:
        out.append(f"{r['leftByClear']} files left by a clear")
    return out


# T573a
def tapped(d, area):
    """Whether `GET /areas/download` [d] still holds a tap of [area]: the loop has not begun with it or it brought not everything. Until it
    begins, the job the route gives is the area's last one. An older release, without the loop, has none."""
    return any(t.get("area") == area for t in (d.get("loop") or {}).get("taps") or [])
# end T573a


def parse_steps(text):
    names = [s for s in (text or "").split(",") if s] or list(STEPS)
    bad = [s for s in names if s not in STEPS]
    if bad:
        raise ValueError(f"no step {', '.join(bad)}; the steps are {', '.join(STEPS)}")
    return names


# ---------- the device ----------

SEEN_LOG = re.compile(r"Dystopo(Areas|Loop|Online|Routing|Blocks|Wants|Corridors)\b|AndroidRuntime|FATAL")  # the app's lines on its downloads


class Late(RuntimeError):
    """T573b: a wait that ended without what it waited for; [seen] is what the phone then said (Ctx.seen)."""

    def __init__(self, what, seen):
        super().__init__(what)
        self.seen = seen


class Ctx:
    def __init__(self, dev, server, out_dir, circle_runs, open_runs, other="", old_apk="", long=False):
        self.dev, self.server, self.out_dir, self.circle_runs, self.open_runs = dev, server, out_dir, circle_runs, open_runs
        self.other = other  # T580: a second server, for `search-other-server`
        self.old_apk, self.long = old_apk, long  # T572b: `blocks-move`, `blocks-move-long`
        self.orphans, self.map = [], None  # T589: the area of the map a step opened (add_map)
        self.map_files = {}  # T589: "dem", "osm": the fixture map's files on this PC
        self.aside = dev and device_maps.Aside(self._adb, fx.PACKAGE)
        self.keep = None  # T572b: why the phone must stay as it is
        self.names = dev and fx.ad.NamesOff(dev.exe, dev.serial)  # T573b: off before --old-apk is started (Move.install)
        self.older = False  # --old-apk is the app on the phone
        self.half = ""  # T573b: the one half of a step to run (HALVES); all without it

    def _adb(self, *args, timeout=60):
        return self.dev.adb(*args, timeout=timeout)[1]

    def add_map(self):
        """T589: the fixture's Rainier map opened as a user opens a file, the one map there beside the step's areas (the phone's own are aside,
        setup): its name. It goes with the next [clear], as all areas do."""
        self.drop_map()
        r = device_maps.import_map(lambda m, path, timeout=60: self.dev.call(path, m, timeout)[:2], self.fixture_files())
        self.map = r["area"]
        return r["map"]

    def fixture_files(self):
        missing = [f for f in (self.map_files.get(k) for k in ("dem", "osm")) if not f or not os.path.isfile(f)]
        if missing:
            raise RuntimeError(f"setup, not the app: no map file {missing} on this PC (--dem, --osm)")
        return device_maps.push_fixture(self._adb, fx.PACKAGE, self.map_files["dem"], self.map_files["osm"])

    def drop_map(self):
        if self.map:
            self.dev.call(f"/areas/{self.map}", "DELETE", 300)
            self.until("the map gone", lambda: all(a["id"] != self.map for a in self.ask("/areas/files")["areas"]), 60)
            self.map = None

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
                raise Late(f"{what}: not within {timeout:g} s", self.seen())
            time.sleep(poll)

    def seen(self):
        """T573b: what the phone says of its downloads, each read on its own, for a wait that ended without what it waited for."""
        def ask(path):
            st, j, err = self.dev.call(path, "GET", 15)
            return j if j is not None else {"error": err or f"HTTP {st}"}

        def log():
            lines = self.dev.adb("logcat", "-d", "-t", "4000", timeout=30)[1].splitlines()
            return [ln.strip()[:240] for ln in lines if SEEN_LOG.search(ln)][-40:]
        short = lambda d, *keys: {k: d.get(k) for k in keys if d.get(k) is not None}
        reads = {
            "download": lambda: ask("/areas/download"),
            "rows": lambda: [short(r, "id", "state", "detail", "actions") for r in ask("/areas/rows").get("rows") or [] if not r.get("pack")],
            "records": lambda: [short(a, "id", "name", "state", "error", "parts", "autoResume", "progress", "cancelled") for a in ask("/areas").get("areas") or [] if not a.get("pack")],
            "direct": lambda: short(ask("/firstrun/direct"), "active", "enabled", "osmBase", "demBase", "openFreeMapBuild", "error"),
            "online": lambda: short(ask("/online").get("fetcher") or {}, "server", "state", "lastError"),
            "move": lambda: short(ask("/blocks").get("move") or {}, "state", "why", "held", "movedTiles", "done", "of"),
            "log": log,
        }
        out = {}
        for k, read in reads.items():
            try:
                out[k] = read()
            except Exception as e:
                out[k] = f"{type(e).__name__}: {e}"[:200]
        return out

    def halves(self, r, parts):
        """T573b: each of [parts], a half of a step by its name, run and judged in turn: what one shows stays, whatever the next one does. Its
        function adds what is wrong to the list it is given. An error ends that half alone, and what it had found before stays; a lost tile
        (TilesGone) ends all. What was wrong with any, named."""
        bad, said = [], r.setdefault("halves", {})
        for name, half in parts.items():
            if self.half and name != self.half:
                continue
            t0, wrong = time.time(), []
            try:
                half(wrong)
            except TilesGone:
                raise
            except Exception as e:
                wrong.append(f"{type(e).__name__}: {e}"[:500])
                if isinstance(e, Late):
                    r.setdefault("seen", {})[name] = e.seen
            said[name] = {"ok": not wrong, "wrong": wrong, "seconds": round(time.time() - t0, 1)}
            print(f"half {name}: {json.dumps(said[name])}", file=sys.stderr, flush=True)
            bad += [f"{name}: {x}" for x in wrong]
        return bad

    def store(self):
        return listing(*self.dev.runas(stat_all(STORE), timeout=300))

    def index(self):
        """T621: the files of the store that its index lists, written now, under the names of [store]."""
        self.save_index()
        code, text = self.dev.runas(f"base64 {STORE}.index", timeout=60)
        if code != 0:
            raise RuntimeError(f"reading the store's index: exit {code}: {text.strip()[-200:]}")
        return {f"{STORE}/{k}" for k in index_names(base64.b64decode("".join(text.split()), validate=True))}

    def blocks(self):
        """T572a: the tiles in blocks and kept aside, under the names they would have loose (their bytes; no allocation of their own)."""
        if self.dev.call("/blocks", "GET", 60)[0] == 404:
            return {}  # a release from before the blocks, which held-view times beside this one
        return {f"{STORE}/{k}": (n, 0) for k, n in self.ask("/blocks?tiles=1", timeout=120)["tiles"].items()}

    def everything(self):
        """Every tile on the phone, loose or in a block, once."""
        return {**self.store(), **self.blocks()}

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
        self.indexed()

    def indexed(self):
        self.until("the tile store's index", lambda: (lambda c: c.get("pinsAttached") and (c.get("index") or {}).get("state") == "ready")(
            self.areas().get("cache") or {}), 120)

    def wipe(self):
        """The tile store, its index, its cell ledger and the blocks deleted with the app stopped, and the app started again."""
        self.dev.adb("shell", "am", "force-stop", fx.PACKAGE, timeout=30)
        code, out = self.dev.runas(f"rm -rf {STORE} {STORE}.* {BLOCKS}; ls no_backup", timeout=120)
        if any(n.startswith("tiles") or n == "blocks" for n in out.split()):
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
        for f in (self.dev.call("/areas/files", "GET", 60)[1] or {}).get("areas") or []:  # T585: opened files' areas; an older app has none
            self.dev.call(f"/areas/{f['id']}", "DELETE", 300)
        self.map = None
        self.until("every tile area gone", lambda: not self.tile_areas(), 60)
        self.until("the loop's deletes", lambda: at_rest(self.ask("/areas/download")), 300, 0.5)
        self.ask("/online/cache/clear?pinned=1", "POST", 300)
        left, blocks = len(self.store()), len(self.blocks())
        if left > MAP_OWN or blocks:
            self.orphans.append(left + blocks)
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

    def fill(self, files):
        """[files] made-up tiles put through the tile cache, under a server's name that no map reads."""
        self.ask(f"/debug/cache/fill?files={files}&bytes=2000&sync=1", "POST")

        def full():
            f = self.ask("/debug/cache").get("fill") or {}
            return f if f.get("running") is False else None
        self.until(f"{files} made-up tiles", full, 300)

    def held(self):
        """Every tile with only what an area holds: a tile the map asked for beside the areas is unpinned, and goes first."""
        self.ask("/online/cache/clear", "POST", 300)
        return self.everything()

    def look(self, zoom, name="A"):
        lat, lon = CIRCLES[name]
        self.ask(f"/camera?lat={lat}&lon={lon}&zoom={zoom}", "POST")

    def key(self):
        """The name the pinned server's copies start with."""
        return next(s["key"] for s in (self.ask("/online").get("fetcher") or {}).get("sources") or [] if s.get("url") == self.server) + "/"

    def query(self, name, detail=DETAIL):
        lat, lon = CIRCLES[name]
        zooms = "minZoom={}&maxZoom={}&demMaxZoom={}".format(*CIRCLE_ZOOMS[name]) if name in CIRCLE_ZOOMS else f"detail={detail}"
        return f"around={lat},{lon}&radiusM={RADIUS_M}&{zooms}&name={urllib.parse.quote('T571 ' + name)}"

    def download(self, name, timeout=900, detail=DETAIL):
        """Circle [name] downloaded whole; its area id and the job's report. Recorded first and then started as its Retry: a new
        area's own tap also brings its country's z7 roads row (RoadsRows), which is no part of the circle and hundreds of tiles.
        made=1 (T576): as the app under test makes it; an older app does not know the word."""
        area = self.ask("/areas/download?parts=before&made=1&state=partial&" + self.query(name, detail), "POST", 120)["id"]
        self.ask(f"/areas/{area}/retry", "POST", 120)
        return area, self.whole(area, f"circle {name}", timeout)

    def whole(self, area, what, timeout=900):
        """The job of [area]'s last tap, which brought everything."""
        d = self.ended(area, f"the download of {what}", timeout, 1.0)
        if d["state"] != "done" or d.get("failed"):
            raise RuntimeError(f"{what}: {d['state']}, failed {d.get('failed')}: {d.get('error')}" + self.lacked(area))
        return d

    def lacked(self, area):
        """T619, T621: for the message of a download that failed: the tiles that [area] still needs and the server does not give either ([unanswered])."""
        def off(kind, t):
            return not (self.ask(f"/areas/cells?id={urllib.parse.quote(area)}&tile={kind}/{t[0]}/{t[1]}/{t[2]}", timeout=120).get("servedAt") or {}).get("version")
        try:
            why = unanswered(self.server, needs_of(self.ask(f"/areas/{urllib.parse.quote(area)}/manifest", timeout=120)), off)
        except Exception as e:
            why = f"what the server lacks could not be asked: {type(e).__name__}: {e}"[:300]
        return f" [{why}]" if why else ""

    def stands(self, area, timeout=60):
        """How [area] stands by the blocks it asks for, counted now (`GET /areas/<id>` may answer from an earlier count); None: the loop has none of it."""
        end = time.time() + timeout
        while True:
            s = self.ask("/areas/cells?id=" + urllib.parse.quote(area), timeout=120).get("standing")
            if s or time.time() > end:
                return s
            time.sleep(1.0)

    def ended(self, area, what, timeout, poll=0.5):
        """The job of [area]'s last tap once it is over. One that did not get everything keeps its tap: it is over when the loop rests."""
        rests = [None]

        def read():
            d = self.ask("/areas/download")
            if d.get("id") != area or d.get("state") not in ENDED or tapped(d, area) and d["loop"].get("busy"):
                rests[0] = None
                return None
            rests[0] = rests[0] or time.time()
            return d if not tapped(d, area) or time.time() - rests[0] >= LOOP_RESTS_S else None
        return self.until(what, read, timeout, poll)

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
                  "keepMapsUpToDate": settings.get("keepMapsUpToDate") or "auto", "night": night.strip().rsplit(" ", 1)[-1], "areas": []})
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
    found["areas"] = [r.get("name") for r in ctx.tile_areas()]
    found["aside"] = True  # T589: no map can be switched off: all the phone holds of maps and areas is moved aside, and back at the end
    ctx.aside.take()
    ctx.dev.restart()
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
    if found.get("aside"):  # what the steps left is deleted with it
        tried("the phone's maps and areas", ctx.aside.back)
        tried("the app", ctx.dev.restart)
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
        empty = ctx.everything()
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
        if not r["planned"] or r["store"]["tiles"] < r["planned"]:  # T572a: in blocks, which need no pin
            bad.append(f"run {i + 1}: {r['planned']} tiles planned, {r['store']['tiles']} on disk")
    ctx.look(12)
    ctx.still()  # T593: else the picture may show the wider zoom's contours in some tiles
    return {"runs": runs, "png": ctx.png("circle-full"), "error": "; ".join(bad) or None, "ok": not bad}


def step_overlap_remove(ctx):
    """Two overlapping circles, the second removed: what it freed, what it left behind, and the first still whole."""
    runs, bad = [], []
    for i in range(ctx.circle_runs):
        a = ctx.only("A")["A"]
        only_a, stands = ctx.held(), {"before the second came": ctx.stands(a)}
        b, d = ctx.download("B")
        both, pinned = ctx.held(), ctx.pinned()
        stands["before the removal"] = ctx.stands(a)
        gone = ctx.ask(f"/areas/{b}", "DELETE", 300)
        after = ctx.everything()
        stands["after it"] = ctx.stands(a)
        cov = ctx.ask(f"/areas/{a}").get("coverage") or {}
        problems = overlap_problems(only_a, both, after, stands)
        if cov.get("share") != 1.0:  # T611: of the tiles it asks for; by the manifest it read 0.735
            problems.append(f"the area kept reads {cov.get('share')} of its tiles")
        runs.append({"first": total(only_a), "both": total(both), "after": total(after), "secondAlone": total(less(both, only_a)),
                     "freed": total(less(both, after)), "leftBehind": total(less(after, only_a)), "pinnedBefore": pinned, "pinnedAfter": ctx.pinned(),
                     "secondFetched": d.get("fetched"), "secondAlreadyHeld": d.get("alreadyCached"), "tilesDeleted": gone.get("tilesDeleted"),
                     "removeMs": gone.get("ms"), "keptShare": cov.get("share"), "keptStands": stands})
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
            cam, entries = ctx.ask("/camera"), ((ctx.areas().get("cache") or {}).get("entries") or 0) + len(ctx.blocks())
            online = ctx.ask("/online").get("fetcher") or {}
            source = next((s.get("key") for s in online.get("sources") or [] if s.get("url") == ctx.server), None)
            runs.append({"quiet": quiet.get("quiet"), "kind": w.get("kind"), "firstFrameMs": w.get("firstFrameMs"), "styleLoadedMs": w.get("styleLoadedMs"),
                         "fullyLoadedMs": w.get("fullyLoadedMs"), "zoom": cam.get("zoom"), "indexEntries": entries,
                         "contoursMade": (ctx.ask("/stats").get("contourGeneration") or {}).get("count"),
                         "fetches": online.get("fetches"), **t})
            bad += [f"run {i + 1}: {p}" for p in held_problems(t, source, online.get("fetches"))]
            if entries < planned:
                bad.append(f"run {i + 1}: the stores list {entries} of the area's {planned} tiles")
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
    """Loose tiles, every one cleared, the same tiles again, the process stopped before the index is written, and a start: the
    index lists every file of the store, nothing walked, and a clear then leaves none. Tried again when the app's own write of
    the index (every 5 minutes) fell in between, since the start then reads no clear and proves nothing. T572a: made-up tiles, put
    through the cache as the map's are, since a circle's are in blocks now."""
    runs, bad = [], ["the index was written between the clear and the stop each time"]
    for _ in range(3):
        ctx.clear()
        ctx.fill(FILL)
        ctx.save_index()  # the journal starts here: on a new store there is none yet
        ctx.clear()
        ctx.fill(FILL)
        planned = FILL
        ctx.look(14)
        ctx.still()
        files = ctx.store()
        ctx.dev.restart()
        ctx.ready()
        ctx.still()
        there, cache = ctx.store(), ctx.ask("/debug/cache")["online"]
        after = [k for k in there if not half_written(k)]
        load = cache["snapshot"].get("journal", {}).get("load") or {}
        r = {"planned": planned, "files": len(files), "filesAfter": len(after), "tmpAfter": len(there) - len(after), "indexEntries": cache["entries"], "replayed": load.get("records"),
             "journals": load.get("journals"), "fromSnapshot": cache.get("fromSnapshot")}
        runs.append(r)
        if (r["replayed"] or 0) < 2 * planned:  # a removal and a put for each tile
            continue
        names = lambda ks, half_first: [k.removeprefix(f"{STORE}/") for k in sorted(ks, key=lambda k: (half_written(k) != half_first, k))[:10]]
        if r["tmpAfter"] or r["indexEntries"] < r["filesAfter"]:  # T621: which they are
            try:
                has = ctx.index()
                lacking = [k for k in there if k not in has]
                r.update(indexLacks=sum(not half_written(k) for k in lacking), lacking=names(lacking, False))
            except (RuntimeError, ValueError, IndexError) as e:
                r["lackingUnread"] = f"{type(e).__name__}: {e}"[:300]
        ctx.ask("/online/cache/clear?pinned=1", "POST", 300)
        left = ctx.store()
        r["leftTmp"] = sum(map(half_written, left))
        r["leftByClear"] = len(left) - r["leftTmp"]
        if left:
            r["left"] = names(left, True)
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


# T638: the block of T567 goes on
NOTED_ZOOMS = (12, 14)


def noted_problems(lines):
    """T638: {view: {when: {share}}}: a view has as many contour lines after the trip was kept as before it, to a twentieth."""
    out = []
    for view, by in lines.items():
        was = by["before"]["share"]
        if was < 0.01:
            out.append(f"{view}: no lines to compare, {was} of the samples")
        out += [f"{view}, {when}: {x['share']} of the samples are contour lines, before the trip was kept {was}" for when, x in by.items() if abs(x["share"] - was) > 0.05 * was]
    return out


def resumed_problems(r):
    """T638: what is wrong with a download that went on right after the network came back. By what the area has then: a request that the change of network broke
    is made again by the same run, and still counts in `failed`."""
    if r["state"] == "done" and stands_whole(r["stands"]):
        return []
    return [f"the area: {r['state']}, failed {r['failed']}: {r['error']}; it stands {json.dumps(r['stands'])[:150]}"]


def step_area_readers(ctx):
    """A route's card kept on the screen while tiles come under it. One area at Paradise and no map, offline: water and both end
    names on a route, the known height of a long press and of the scale bar, the summits of the public Skyline loop, each by its debug route; then the same with the phone's own map and no
    area. The credit line, with a frame each, over the area while its download is cut short, offline, with no source set, over
    browsed tiles, the map and the overview; while the camera goes from the map onto the area; of the About page after an offline
    restart; and of a printed sheet of the area while the map's own ground is on the screen. T638: the contour lines of the map under a
    trip kept from a server that has no tile there."""
    dev, bad, credits, readings, card, lines = ctx.dev, [], {}, {}, {}, {}
    resumed = {}  # T638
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
        ctx.whole(area, "the area past the edge")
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

    # T638
    def trip_without_tiles():
        """A trip over the map kept while the server answers 404 to every tile: its area has notes alone, and the map's lines stay as they were."""
        class NoTiles(Slow):
            def __init__(self, ctx):
                super().__init__(ctx, 0)

                class Handler(self.server.RequestHandlerClass):
                    def answer(self, body):
                        if re.match(r"/(osm|dem)/\d+/", self.path):
                            refused.append(self.path)
                            return 404, b"none here", {"Content-Type": "text/plain"}
                        return super().answer(body)
                self.server.RequestHandlerClass = Handler
        contour_share = _load("android_firstrun", "android-firstrun.py").contour_share
        made, refused = None, []

        def measure(when):
            dev.restart()
            for zoom in NOTED_ZOOMS:
                look(READERS, zoom)
                png = ctx.png(f"noted-{when}-z{zoom}")
                with open(png, "rb") as fh:
                    share = contour_share(frames.decode_png(fh.read()))
                lines.setdefault(f"z{zoom}", {})[when] = {"share": round(share, 4), "png": png}
            lines.setdefault("looks", {})[when] = {k: v for k, v in ((ctx.ask("/holdings").get("picks") or {}).get("looks") or {}).items() if k != "recent"}  # the time they took
        fx.network(dev, True)
        pin_server(ctx, ctx.server)
        ctx.ready()
        for r in ctx.tile_areas():  # the area at the map's edge and its elevation
            ctx.ask(f"/areas/{r['id']}", "DELETE", 300)
        ctx.ask("/online/cache/clear?pinned=1", "POST", 300)  # nothing viewed earlier stands in for the map
        fx.network(dev, False)
        measure("before")
        fx.network(dev, True)
        try:
            with NoTiles(ctx):
                made = ctx.ask(f"/routes?points={ALTA_VISTA[0]},{ALTA_VISTA[1]};{PANORAMA[0]},{PANORAMA[1]}&mode=crow&name=T638&wait=60000", "POST", 120)["id"]
                ctx.ask(f"/routes/{made}/corridor?keep=1&wait=300000", "POST", 330)

                def kept():
                    c = [x for x in ctx.ask("/areas/trips?wait=60000", "POST", 90)["corridors"] if made in x["tripIds"]]
                    return c if c and c[0]["state"] == "done" else None
                area = ctx.until("the trip kept", kept, 300, 1.0)[0]["id"]
                lines["notes"] = ctx.ask(f"/areas/{area}")
                fx.network(dev, False)
                measure("kept")
                fx.network(dev, True)
                ctx.ready()
                measure("keptOnline")
        finally:
            fx.network(dev, True)
            if made:
                ctx.ask(f"/routes/{made}", "DELETE", 120)
        lines["refused"] = len(refused)
        if not any(p.startswith("/dem/") for p in refused):
            bad.append("the trip without tiles: the server was asked for no elevation tile, so nothing was noted")
        bad.extend(noted_problems({k: v for k, v in lines.items() if k.startswith("z")}))
    # end T638

    ctx.clear()
    key = ctx.key()  # before a case unsets the source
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
        ctx.until("the first tiles, with water on the route", lambda: (lambda d: d.get("id") == area and (d.get("fetched") or 0) > 60)(ctx.ask("/areas/download")) and water_count(), 120, 0.2)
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
        # T638: with what the phone said of its requests before and after (a tile's request that broke is named; the skips are a count)
        said = lambda: {k: v for k, v in (ctx.ask("/online").get("fetcher") or {}).items() if k in ("errors", "backoffSkips", "fetches", "recentErrors")}
        resumed["before"] = said()
        ctx.ask(f"/areas/{area}/retry", "POST", 120)
        d = ctx.ended(area, "the download of the area", 900, 1.0)
        resumed.update({k: d.get(k) for k in ("state", "fetched", "failed", "error")}, after=said(), stands=ctx.stands(area))
        if resumed_problems(resumed):
            raise RuntimeError(resumed_problems(resumed)[0] + ctx.lacked(area))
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
        opened = ctx.add_map()
        ctx.ask("/settings?server=", "POST")
        look(READERS, 14)
        credit("map", of="map:")
        read("map", "map:")
        map_to_area(opened)
        trip_without_tiles()
    except Exception as e:  # what was read before it stays in the report
        bad.append(f"stopped: {type(e).__name__}: {e}"[:300])
    finally:
        if not fx.network(dev, True)["ok"]:
            bad.append("the network did not come back")
        for what, f in {"the source": lambda: pin_server(ctx, ctx.server), "the route": lambda: ctx.ask("/route/clear", "POST"), "the open Trip details row": lambda: row_open and ctx.ask("/route/details?open=1", "POST"),
                        "the track": lambda: track and ctx.ask(f"/tracks/{track}", "DELETE"),
                        "the summits": lambda: ctx.ask("/beenthere/run?force=1", "POST", 600),
                        "the map": ctx.drop_map}.items():
            try:
                f()
            except Exception as e:
                bad.append(f"{what} not put back: {type(e).__name__}: {e}"[:200])
    bad += credit_problems(credits)
    return {"readings": readings, "credits": credits, "card": card, "resumed": resumed, "lines": lines, "error": "; ".join(bad) or None, "ok": not bad}
# end T567


# T578a
# A hike from circle A's middle to circle B's: the trail crosses the overlap, and the two circles are downloads of their own.
PIECES_HOLD_MS = 1500
PIECES_E = {"331/721", "331/722", "332/721", "332/722"}  # T578c: the blocks of circle E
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
    """T578c: the blocks of an area's [box] that none of [others] touches, whose pieces go with the area. None: a box that is not known,
    which may lie over all of them."""
    if box is None or any(o is None for o in others):
        return set()
    return blocks_under(box) - set().union(*map(blocks_under, others))


def circle_box(name):
    """T578c: the box (west, south, east, north) round circle [name]."""
    lat, lon = CIRCLES[name]
    dy = RADIUS_M / 111_200
    dx = dy / math.cos(math.radians(lat))
    return [lon - dx, lat - dy, lon + dx, lat + dy]


def fetched(url):
    """(HTTP status or None, the body, the error) of one address on this PC."""
    try:
        with urllib.request.urlopen(url, timeout=180) as r:  # a live server renders the elevation when it is first asked
            return r.status, r.read(), None
    except urllib.error.HTTPError as e:
        why = e.read()[:120].decode("utf-8", "replace").strip()
        return e.code, b"", f"HTTP {e.code}" + (f" {why}" if why else "")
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
    """T578c: `west,south,east,north` round the middles of the corner tiles: exactly these tiles are touched by it. T619: never
    without an area, not for one tile either: the server takes such a box for none, and counts nothing."""
    n = 1 << z

    def at(x, y):
        return x / n * 360 - 180, math.degrees(math.atan(math.sinh(math.pi * (1 - 2 * y / n))))
    (w, north), (e, south) = at(x0 + 0.4, y0 + 0.4), at(x1 + 0.6, y1 + 0.6)
    return f"{w:.6f},{south:.6f},{e:.6f},{north:.6f}"


def needs_of(manifest):
    """T621: what an area asks for, of its manifest's tiles: per layer (the z11 blocks under them, the deepest zoom). Its download takes these whole,
    and the tiles over them."""
    out = {}
    for item in manifest.get("items") or []:
        zooms = {int(z): rows for z, rows in (item.get("tiles") or {}).items() if rows} if item.get("route") in ("osm", "dem") else {}
        if zooms:
            z = max(zooms)
            up = max(0, z - 11)
            out[item["route"]] = ({(x, y >> up) for y, x0, x1 in zooms[z] for x in range(x0 >> up, (x1 >> up) + 1)} if z >= 11 else set(), z)
    return out


def unanswered(server, needs, off=lambda kind, t: True, fetch=fetched, most=6):
    """T619, T621: the tiles of [needs] ([needs_of]) that are [off] the phone and that [server] (as the phone names it) does not give either, each with its answer, as
    a sentence; "" when there are none. Those that `GET /live/sources` counts as pending are asked for, [most] of a layer at the most. A fact about the
    server, seen after the failure: it is no proof that these tiles caused it."""
    base = server.replace("//10.0.2.2:", "//127.0.0.1:")

    def pending(kind, z, box):
        q = f"dz={z if kind == 'dem' else 0}&oz={z if kind == 'osm' else 0}"
        status, body, err = fetch(f"{base}/live/sources?bbox={tiles_box(z, *box)}&{q}")
        if status != 200:
            raise RuntimeError(f"GET /live/sources: {err or f'HTTP {status}'}")
        if not json.loads(body)[kind].get("pending"):
            return
        a, b, c, d = box
        if (a, b) == (c, d):
            yield z, a, b
        elif c - a >= d - b:
            yield from pending(kind, z, (a, b, (a + c) // 2, d))
            yield from pending(kind, z, ((a + c) // 2 + 1, b, c, d))
        else:
            yield from pending(kind, z, (a, b, c, (b + d) // 2))
            yield from pending(kind, z, (a, (b + d) // 2 + 1, c, d))

    def wanted(kind, zooms):
        blocks, deepest = needs.get(kind) or ((), 0)
        for z in (z for z in zooms if z <= deepest):
            up, down = max(0, 11 - z), max(0, z - 11)
            for x, y in sorted({(x >> up, y >> up) for x, y in blocks}):
                yield from pending(kind, z, (x << down, y << down, (x + 1 << down) - 1, (y + 1 << down) - 1))
    out = []
    try:
        for kind, word, zooms, ext in (("osm", "map", GROUND_ZOOMS, "pbf"), ("dem", "elevation", GROUND_DEM_ZOOMS, "png")):
            for t in itertools.islice((t for t in wanted(kind, zooms) if off(kind, t)), most):
                status, _, err = fetch(f"{base}/{kind}/{t[0]}/{t[1]}/{t[2]}.{ext}")
                if status not in (200, 204, 404):
                    out.append(f"{word} tile {t[0]}/{t[1]}/{t[2]}: {err or f'HTTP {status}'}")
        if not out:
            return ""
        build = (json.loads(fetch(f"{base}/stats")[1]).get("openfreemap") or {}).get("build")
    except (RuntimeError, ValueError, KeyError, TypeError, AttributeError) as e:
        return f"what the server lacks could not be asked: {e}"[:300]
    return f"the server also lacks, of what this area still needs, {'; '.join(out)}; its public map is of {build}"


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
    return "; ".join(ground_problems(ctx.server, ["E", "W"], fetch)) or None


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


def made(p):
    """T583a: the pieces that came to be, of the app's figures [p]: a server that has them ready gives them, else the phone builds them."""
    return (p.get("built") or 0) + (p.get("fetched") or 0)


def step_route_pieces(ctx):
    """One routing piece a map block, shared: a hike from one downloaded area into another; the last release's graph taken over
    with no piece built; a stop in the middle of a build, which loses at most the piece in work; and one circle removed with the
    country's roads row on the phone (T578c): its pieces go, those of the other stay. T589: no offline map lies over them (setup puts
    the phone's own aside). The server must hold the circles' vector tiles: [pieces_ground] looks before setup, without a request that
    could make it fetch one from the public map host (the head's `the public map host` says how to start it)."""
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
    before = made(status()["pieces"])
    distance, layers = hike()
    each = [(settled(n).get("partitions") or {}).get("count") or 0 for n in ids]
    p = status()["pieces"]
    r = {"distanceM": distance, "layers": layers, "blocksOfEach": each, "buildsAfterBoth": made(p) - before, "bytes": p["bytes"], "builtMs": p["builtMs"]}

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
    at = ctx.until("a piece built", lambda: (lambda x: x if x.get("status") == "building" and made(x.get("partitions") or {}) >= 1 else None)(area("W")), 120, 0.2)
    stopped = (at.get("partitions") or {}).get("current")
    ctx.dev.adb("shell", "am", "force-stop", fx.PACKAGE, timeout=30)
    ctx.dev.restart()
    ctx.ready()
    ctx.ask("/areas/fixture/graph-stale?ask=1&holdMs=0", "POST")
    hike()
    part = settled("W").get("partitions") or {}
    r["kill"] = {"stoppedAt": stopped, "resumedFrom": part.get("resumedFrom"), "built": made(status()["pieces"]), "of": part.get("count")}
    r["holes"] = status()["pieces"]["holes"]
    r["png"] = ctx.png("route-pieces")
    ctx.ask("/route/clear", "POST")

    # T578c: the next look at an area after a removal sweeps; a route inside circle E asks for one
    def blocks():
        code, names = ctx.dev.runas(f"ls {status()['pieces']['dir']}", timeout=30)
        return sorted(piece_blocks(names.split()))

    def bounds(name):
        return next(x for x in ctx.tile_areas() if x["id"] == ids[name]).get("bounds")
    gone, own = "W", own_blocks(bounds("W"), [bounds("E")])
    ctx.fixture_files()
    settled("E")
    settled(gone)
    row = ctx.ask(f"/areas/fixture/roads?pack={device_maps.FIXTURE}&country=USA", "POST", 300)["id"]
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

    def __init__(self, ctx, ids=None):
        self.ctx, self.ids = ctx, ids or ctx.only("W", "E")
        self.had = set(USE_AREAS)  # the blocks that may have a piece: the areas' own, and each a route asked for

    def fresh(self):
        """No piece on the circles' blocks, nor on those round them, where one an earlier step built may be left and answer again."""
        self.ctx.ask("/route/areas/reset?files=1", "POST", 60)
        self.fixture("hole", ",".join(sorted(USE_AREAS | beside(USE_AREAS) | beside(beside(USE_AREAS)))))

    def pieces(self):
        """The app's figures of its pieces; `built` counts those a server had ready too ([made])."""
        p = self.ctx.ask("/route/status")["pieces"]
        return {**p, "built": made(p)}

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

    def waits(self):
        """Each route planned again by itself since the app was started, by its log: what it had waited for (a download, an area's
        routes, a route's own pieces), how that ended, and when (the phone's clock)."""
        code, out = self.ctx.dev.adb("logcat", "-d", "-v", "threadtime", "-s", "DystopoRouting:I", timeout=60)
        if code:
            raise RuntimeError(f"reading the log: exit {code} {out.strip()[-200:]}")
        return [{"for": m[2], "end": m[3], "at": m[1]} for m in re.finditer(r"^\S+ (\S+) .*route waiting for (.*) \((\w+)\): planned", out, re.M)]

    def shown(self, x, stop):
        """[x], the route on the card, is looked at until [stop]: each change of the card's phase or of the route's length, with the
        seconds since the start. A look that fails is one of them."""
        began = time.time()
        while not stop.is_set():
            try:
                j = self.ctx.ask("/route?wait=0") or {}
                now = [(j.get("ui") or {}).get("phase"), (j.get("route") or {}).get("distanceM")]
            except Exception as e:
                now = [f"{type(e).__name__}: {e}"[:200], None]
            if not x or x[-1][1:] != now:
                x.append([round(time.time() - began, 1), *now])
            stop.wait(0.1)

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

    def no_worker(self):
        """T583a: no worker is left of a build or a download. One stays up to 2 s for more (DownloadWorker.WATCH_MS) and would take the next
        route's pieces under the notification it already shows, so that [starts] counts none."""
        def read():
            c = self.ctx.ask("/areas/resume")["chain"]
            return not c["running"] and not c["build"]["running"]
        self.ctx.until("the end of the builds' worker", read, 120, 0.5)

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
UNREAD = "Part of the map could not be read"  # the end of a failure's line where a block's tiles cannot be read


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
    if not tapped["built"] + tapped["builtAfter"] + (tapped.get("brought") or 0):  # brought: by the areas' own builds at the Update's end
        out.append("a tapped Update left the pieces of an automatic refresh to wait")
    if cancel["built"] or cancel["builtAfter"] or "cancelled" not in (cancel["failure"] or cancel["message"] or "") and "not prepared" not in (cancel["failure"] or cancel["message"] or ""):
        out.append(f"Cancel on the route's pieces: {cancel['built'] + cancel['builtAfter']} built, the card says {cancel['failure'] or cancel['message']!r}")
    if not cancel["again"]["distanceM"]:
        out.append(f"the route planned again after Cancel: {cancel['again']}")
    out += asked_problems("the route planned again after Cancel", cancel["again"])
    if [x.get("times") for x in fail["leftOut"]] != [1] or fail["leftOut"][0].get("pauseMs") != 600000:
        out.append(f"a block that fails is not left out once for 10 minutes: {fail['leftOut']}")
    # the search goes round the block, so others it meets are built; the failing one is tried once (`leftOut`; it can be over before the
    # first look at what is asked for), and by the next route not at all
    asked = [b for a in fail["asks"] for b in a]
    if asked.count(USE_WAY) > 1 or fail["built"] > len(set(asked) - {USE_WAY}) or fail["second"]["lines"] or fail["second"].get("asks"):
        out.append(f"a block that failed was built or tried again at once: {fail['built']} built of {fail['asks']}, {fail['second']['lines']}")
    if not fail["mended"]["distanceM"]:
        out.append(f"no route once the block reads: {fail['mended']}")
    # with every piece there the route has one length; without the failing block it is a longer way round, and the same one twice
    way, whole = same["distanceM"], {"after the Update": tapped, "again after Cancel": cancel["again"], "once the block reads": fail["mended"]}
    for what, x in whole.items():
        if not way or x["distanceM"] and abs(x["distanceM"] - way) > 1 or x is tapped and not x["distanceM"]:  # no route is said above for the others
            out.append(f"the route's length {what}: {x['distanceM']} m, not {way} m")
    # T583a: with one z15 tile of margin (ADR 0089) no block round it may be held: then there is no route, and the card says why, twice
    told = all(not x["distanceM"] and UNREAD in (x.get("failure") or "") for x in (fail, fail["second"]))
    if not way or not told and (not fail["distanceM"] or fail["distanceM"] <= way or fail["second"]["distanceM"] != fail["distanceM"]):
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
            ctx.ask(f"/areas/fixture/older?id={i}&blocks=1000", "POST", 120)
        check = ctx.ask("/areas/refresh?now=1", "POST", 300)

        def renewed():
            d = ctx.ask("/areas/download")
            over = d.get("refresh") and d.get("state") in ENDED and not (d.get("loop") or {}).get("busy")
            return d if over and all((ctx.ask(f"/areas/{i}").get("standing") or {}).get("newer") == 0 for i in u.ids.values()) else None
        job = ctx.until("the refresh's end", renewed, 600, 1.0)
        ctx.ask("/settings?keepMapsUpToDate=tap", "POST")
        r["same"] = {"ran": bool(job.get("refresh")), "job": {k: job.get(k) for k in ("name", "state", "fetched", "alreadyCached", "missing", "refresh")}, "check": check.get("check"), **u.after(u.hike())}

        u.fixture("refreshed", USE_BLOCKS)
        was = u.pieces()["built"]
        for i in u.ids.values():
            ctx.ask(f"/areas/{i}/retry", "POST", 120)
            ctx.ended(i, "the Update", 600, 1.0)
        brought = u.pieces()["built"] - was
        r["tapped"] = {**u.after(u.hike()), "brought": brought}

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
        r["fail"]["second"] = u.hike()
        r["fail"]["leftOut"] = [x for x in u.pieces()["leftOut"] if x["block"].endswith(USE_WAY)]  # after both: `times` is 2 if the second tried it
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


def built_under(count, running, stop, pause=0.1):
    """T578e: the last [count] of pieces built while the download was [running], looked at until it has ended or [stop] is set; None: it had ended before."""
    last = None
    while not stop.is_set():
        n = count()  # before the state: one read after it can have a build in it that began once the download was over
        if not running():
            break
        last = n
        stop.wait(pause)
    return last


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
        u.no_worker()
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
        import concurrent.futures
        import threading
        stop, look = threading.Event(), concurrent.futures.ThreadPoolExecutor(1)
        try:  # T578e: counted from the start on, beside the hike, which may outlast the download
            under = look.submit(built_under, lambda: u.pieces()["built"], running, stop)
            first = u.hike(ends=USE_IN_W)

            def route():
                i = ((ctx.ask("/route?wait=0") or {}).get("route") or {}).get("id")
                if i and i not in routes:
                    routes.append(i)
            while running():
                route()
                time.sleep(0.2)
            built = under.result(120)
        finally:
            stop.set()
            look.shutdown()
        built = was if built is None else built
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
SHARDS_EDGE = "Skate Mountain"  # 12 km south-east of W's middle, in block 331/723 that neither circle holds: of their tiles only z10 165/361 has the name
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
        ctx.whole(a, "the circle")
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
    """What search got wrong over an offline map: after the update, and removed and added again under a build."""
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
    # The counts alone: the first look runs in the process that opened the map, warm, so its time says nothing beside a cold start's (T589).
    if a["blocksCounted"] or not r["blocksCounted"] or a["rebuilt"]:
        out.append(f"the second start looked at {r['blocksCounted']} blocks again: {a}")
    s = r["switched"]
    if not s["under"] or s["failed"] or s["error"] or s["top"] != SHARDS_NAMES["E"]:
        out.append(f"the map removed and added under a build: {s}")
    return out


SHARDS_QUERY_MS = 1500  # PlaceSearch.QUERY_MS
SHARDS_SLACK_MS = 500  # the summaries read, and a chunk begun before the time was up


def step_search_map(ctx):
    """An offline map (T589: a file opened, the only map there) with the index file the last release kept of it: the first query over
    that file is whole; the file read through, as with no memory for it, answers in time at each letter typed; the shards take the
    file's place; the next start counts no block again; and the map removed and added again under a build is searched at its end. The
    file lies beside the map's copy, which goes at the next start: so both are asked in the process that opened the map."""
    ctx.clear()
    name = ctx.add_map()
    find = Search(ctx)
    try:
        find.as_before(f"pack={urllib.parse.quote(name)}")
        size = sum(o["bytes"] for o in find.index()["old"] or [])
        first = find.query(SHARDS_NAMES["E"]) or {}
        r = {"map": name, "mapBytes": os.path.getsize(ctx.map_files["osm"]), "oldIndexBytes": size,
             "first": {"top": ((first.get("hits") or [{}])[0]).get("name"), "cutShort": first.get("cutShort", True), "queryMs": first.get("queryMs"), "rebuilt": find.index()["shards"]["rebuilt"]}}
        x = find.settled(maps=1)
        s = x["shards"]
        r.update({"files": len(x["old"] or []), "shards": s["planned"], "blocks": s["blocks"], "blocksCounted": s["blocksCounted"], "lookMs": s["lookMs"],
                  "peakHeapBytes": max(b.get("peakHeapBytes") or 0 for b in s["recent"])})
        ctx.dev.restart()
        ctx.ready()
        s = find.settled(maps=1)["shards"]
        r["again"] = {k: s[k] for k in ("blocksCounted", "lookMs", "rebuilt")}
        name = ctx.add_map()  # opened anew: its copy is there again for the old file
        find.settled(maps=1)
        r["typed"] = typed(ctx, find, f"pack={urllib.parse.quote(name)}")
        find.ran("the run with memory")
        r["files"] += len(find.settled(maps=1)["old"] or [])
        ctx.ask("/search/build", "POST")
        under = ctx.until("a build", lambda: find.index()["shards"]["building"], 120, 0.1)
        ctx.add_map()  # the one there removed first
        x = find.settled(maps=1)
        r["switched"] = {"under": under, "failed": x["shards"]["failed"], "error": x["shards"]["error"], "top": find.top("E")["E"]}
    finally:
        ctx.drop_map()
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
        return {"skipped": "no --other-server", "error": None, "ok": None}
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


# T572a
OPEN_TILES = 3 * 85  # what a kill may lose: the three blocks in memory at once
STOP_AT = 150  # tiles fetched before the stop and before the kill


# Of a 5 km circle, the tiles below its own zooms (map 0 to 7, elevation 0 to 5): `GET /blocks?area=` counts them as wanted and `none`, as
# the pins hold them when a view brought them; no download asks for them. T572b: those of a view lie loose, or the mover put them in blocks.
def stands_whole(s):
    """Whether an area's standing (`GET /areas/cells?id=`) says that every tile it asks for is on the phone, in one version."""
    return bool(s) and bool(s.get("tiles")) and s.get("tilesHeld") == s["tiles"] and not any(s.get(k) for k in ("missing", "lacking", "newer", "heldBack"))


def blocks_problems(r):
    """What a stopped, killed and finished download left wrong in its blocks."""
    out = []
    if r["stop"]["there"] < r["stop"]["fetched"]:
        out.append(f"a stop kept {r['stop']['there']} of {r['stop']['fetched']} tiles fetched")
    if r["kill"]["lost"]:
        out.append(f"a kill lost {r['kill']['lost']} tiles that were in the store")
    if r["fetchedInAll"] - r["tiles"] > OPEN_TILES:
        out.append(f"{r['fetchedInAll']} tiles fetched for {r['tiles']}: more than a kill loses came twice")
    for route in ("osm", "dem"):
        a = r["area"].get(route) or {}
        if a.get("staged"):
            out.append(f"{route}: {a['staged']} blocks aside")
        if len(a.get("versions") or {}) != 1:
            out.append(f"{route}: held in the copies {sorted(a.get('versions') or {})}")
    if not stands_whole(r["standing"]):  # the whole cells of /blocks?area= are more than the loop asks for (T573a)
        out.append(f"the area is not whole: {json.dumps(r['standing'])}")
    if r["area"].get("blocksOnly") is not True:
        out.append("the area has no mark of being in blocks alone")
    if r["again"].get("fetched") != 0:
        out.append(f"the same area again fetched {r['again'].get('fetched')} tiles")
    if abs((r["offline"]["routeM"] or 0) - PIECES_HIKE_M) > 0.02 * PIECES_HIKE_M:
        out.append(f"with no network the hike is {r['offline']['routeM']} m, not {PIECES_HIKE_M}")
    if not r["offline"]["found"]:
        out.append("with no network the search finds nothing")
    if r["viewed"]["before"] != r["viewed"]["after"]:
        out.append("viewing inside the area changed what is used there")
    less_ = r["lessDetail"]
    if not less_["tilesDeleted"] or less_["shallow"] or not stands_whole(less_["standing"]):
        out.append(f"less detail: {json.dumps(less_)}")
    if r["disk"]["listed"] != r["disk"]["files"]:
        out.append(f"the blocks are {r['disk']['files']} bytes on disk and listed as {r['disk']['listed']}")
    return out


def step_blocks_area(ctx):
    """An area downloaded into blocks, stopped and killed on the way: nothing fetched twice but what was in memory, everything of it in
    blocks at the end; drawn, routed and searched with no network; viewing in it changes nothing; less detail cuts the blocks."""
    dev = ctx.dev
    ctx.clear()
    area = ctx.ask("/areas/download?parts=before&made=1&state=partial&" + ctx.query("W"), "POST", 120)["id"]

    def job():
        d = ctx.ask("/areas/download")
        return d if d.get("id") == area and not (d.get("state") in ENDED and tapped(d, area)) else {}

    def going():
        d = job()
        if d.get("state") in ENDED:
            raise RuntimeError(f"the download ended before the stop: {d.get('state')} {d.get('error')}")
        return d if (d.get("fetched") or 0) >= STOP_AT else None

    def start():
        _, _, err = dev.call(f"/areas/{area}/retry", "POST", 120)
        if err and not job():  # after a start the app may go on by itself in between
            raise RuntimeError(f"the download's start: {err}")

    def ended():
        return ctx.ended(area, "the download's end", 900)

    start()
    ctx.until("the first tiles", going, 180, 0.2)
    ctx.ask("/areas/download", "DELETE")
    first = ended()
    stop = {"state": first["state"], "fetched": first["fetched"], "there": len(ctx.blocks())}

    start()
    ctx.until("more tiles", going, 180, 0.2)
    seen, last = ctx.blocks(), job()
    dev.adb("shell", "am", "force-stop", fx.PACKAGE, timeout=30)
    dev.restart()
    ctx.ready()
    kill = {"fetched": last["fetched"], "lost": len(less(seen, ctx.blocks()))}
    if not job():  # else the app went on by itself
        start()
    done = ended()
    if done["state"] != "done" or done.get("failed"):
        raise RuntimeError(f"after the kill: {done['state']}, failed {done.get('failed')}: {done.get('error')}")
    r = {"stop": stop, "kill": kill, "fetchedInAll": first["fetched"] + last["fetched"] + done["fetched"], "tiles": len(ctx.blocks()), "standing": ctx.stands(area),
         "area": ctx.ask(f"/blocks?area={area}", timeout=120)["area"]}
    start()
    r["again"] = {k: v for k, v in ended().items() if k in ("state", "fetched", "alreadyCached", "error")}

    ctx.download("E")
    a, b = PIECES_HIKE
    net = fx.network(dev, False)
    if not net["ok"]:
        raise RuntimeError(f"the network is not off: {net}")
    try:
        ctx.ask(f"/camera?lat={a[0]}&lon={a[1]}&zoom=13", "POST")
        ctx.still()
        png = ctx.png("blocks-area")
        j = ctx.ask(f"/route?from={a[0]},{a[1]}&to={b[0]},{b[1]}&mode=hike&wait=300000", "POST", 330)
        hits = ctx.until("a place found", lambda: (dev.call(f"/search?q=Longmire&lat={a[0]}&lon={a[1]}", "GET", 60)[1] or {}).get("hits"), 120, 2.0)  # 503 while the areas' index loads
        r["offline"] = {"routeM": (j.get("route") or {}).get("distanceM"), "found": [h.get("name") for h in hits][:3]}
        ctx.ask("/route/clear", "POST")
    finally:
        on = fx.network(dev, True)
    if not on["ok"]:
        raise RuntimeError("the network did not come back")
    ctx.ready()

    def used():
        h = ctx.ask(f"/holdings?z=14&lat={a[0]}&lon={a[1]}")
        return {k: [(h.get(k) or {}).get("serves"), ((h.get(k) or {}).get("pick") or {}).get("copy")] for k in ("vector", "dem")}, (ctx.ask("/route/status").get("pieces") or {}).get("built")
    before = used()
    for zoom in (15, 14, 12):
        ctx.ask(f"/camera?lat={a[0]}&lon={a[1]}&zoom={zoom}", "POST")
        ctx.still()
    r["viewed"] = {"before": before, "after": used()}

    files = sum(n for n, _ in listing(*dev.runas(stat_all(BLOCKS), timeout=120)).values())
    s = ctx.ask("/blocks")
    r["disk"] = {"files": files, "listed": s["osm"]["bytes"] + s["dem"]["bytes"] + s["staged"]["bytes"]}

    had = ctx.blocks()
    ctx.ask(f"/areas/{area}/edit?wait=60000", "POST", 120)  # T576: the row's Edit shape is the one way to change its detail
    ctx.ask("/areas/picker?detail=less&wait=60000", "POST", 120)
    cut = ctx.ask("/areas/picker/download", "POST", 600)
    gone = less(had, ctx.blocks())
    r["lessDetail"] = {"tilesDeleted": len(gone), "shallow": sum(1 for k in gone if int(k.rsplit("/", 3)[1]) <= 13), "standing": ctx.stands(cut.get("id") or area)}
    bad = blocks_problems(r)
    return {**r, "png": png, "error": "; ".join(bad) or None, "ok": not bad}
# end T572a


# T572b
MOVE_HOLD = 150  # loose tiles gone when the mover is held in the middle of a block, for a kill -9
MOVE_VIEWS = (14, 13)  # the frames' zooms at circle W's centre: each view lies inside the circle
MOVE_MARKS = ["blocksOnly", "moved"]  # of an area's record, once its tiles are in blocks
MOVE_BYTES_SHARE = 0.02  # of an area's size that Offline maps may show otherwise after the move
MOVE_FRAME_SHARE = 0.002  # of a frame's sampled points that may differ while the same tiles draw it
MOVE_LONG = 5000  # blocks of the long step
MOVE_WATCH_S = 120  # how long it is watched on and off the screen
MOVED = ("done", "ended", "off", "failed")  # GET /blocks move.state: it does no more by itself


def block_tiles(data):
    """The tiles of a block file (docs/reference/block-format.md), read here and not by the app: [(z, x, y, ext, bytes)] and the copy's name."""
    magic, version, kind, layer, z0, _, x0, y0 = struct.unpack(">4sIBBBBII", data[:20])
    if magic != b"DYBK" or version != 1 or kind != 1:
        raise ValueError(f"no block of version 1: {magic!r} {version} {kind}")
    entry = struct.unpack(">H", data[22:24])[0]
    length, entries, record, index = struct.unpack(">QIIQ", data[32:56])
    if length != len(data):
        raise ValueError(f"{len(data)} bytes of {length}")
    meta = json.loads(data[index + entries * entry:index + entries * entry + record])
    copy = meta["dataset"] + (f"@{meta['version']}" if meta.get("version") else "")
    out, n, z = [], 0, z0
    while n < entries:
        side = 1 << (z - z0)
        for i in range(side * side):
            at, size, _, state = struct.unpack(">QIIB", data[index + (n + i) * entry:index + (n + i) * entry + 17])
            if state == 1:
                out.append((z, x0 * side + i % side, y0 * side + i // side, {1: "pbf", 2: "png"}[layer], data[at:at + size]))
        n, z = n + side * side, z + 1
    return copy, out


def tiles_on_disk(tar):
    """Every tile of a tar of the two stores (its bytes, or a stream of them) by the name it has loose: {key: {"loose": hash or None, "blocks": [hashes], "deep": n}}.
    `deep` counts block files that have it below the depth their name says: the app does not read it there.
    A staged file is read by its own index, whatever depth it names: it may hold tiles below it."""
    out = {}

    def at(key):
        return out.setdefault(key, {"loose": None, "blocks": [], "deep": 0})
    with tarfile.open(fileobj=io.BytesIO(tar) if isinstance(tar, bytes) else tar, mode="r|") as t:
        for m in t:
            if not m.isfile() or m.name.endswith(".tmp"):
                continue
            data = t.extractfile(m).read()
            if m.name.startswith(STORE + "/"):
                at(m.name[len(STORE) + 1:])["loose"] = hashlib.sha256(data).hexdigest()
            elif m.name.startswith(BLOCKS + "/") and "/aside/" not in m.name and m.name.endswith(".dyb1"):
                copy, tiles = block_tiles(data)
                depth = m.name.rsplit("/", 1)[-1].split("_")[1]  # n: kept aside, read by what it holds
                for z, x, y, ext, b in tiles:
                    tile = at(f"{copy}/{z}/{x}/{y}.{ext}")
                    if "/staging/" not in m.name and depth != "n" and z > int(depth):
                        tile["deep"] += 1
                    else:
                        tile["blocks"].append(hashlib.sha256(b).hexdigest())
    return out


def kept(before, now):
    """What became of the tiles [before] a move: gone, changed (other bytes alone, or any other bytes in a block, whatever lies loose beside
    it: the app reads the block), where they are, and how many of those gone lie in a block below the depth its name says (`deep`): on the
    disk, and lost to the app."""
    lost, changed, loose, blocks, both, deep = [], [], 0, 0, 0, 0
    for k, b in before.items():
        want = {b["loose"], *b["blocks"]} - {None}
        n = now.get(k) or {"loose": None, "blocks": []}
        here = {n["loose"], *n["blocks"]} - {None}
        if not here:
            lost.append(k)
            deep += bool(n.get("deep"))
        elif not want & here or set(n["blocks"]) - want:
            changed.append(k)
        loose += n["loose"] is not None and not n["blocks"]
        blocks += bool(n["blocks"]) and n["loose"] is None
        both += bool(n["blocks"]) and n["loose"] is not None
    return {"of": len(before), "lost": len(lost), "changed": len(changed), "examples": (lost + changed)[:5], "loose": loose, "blocks": blocks, "both": both, "deep": deep}


MOVE_AREAS = {"finished": "W", "stopped": "A"}  # blocks-move's areas, each a circle
MOVE_DEEPEST = {"osm": 14, "dem": 15}


def circle_tiles(name, z):
    """The tiles (x, y) of zoom [z] within RADIUS_M of the middle of circle [name], and one more on each side (shared TileCover.kt)."""
    n, (lat, lon) = 1 << z, CIRCLES[name]
    cx, cy = (lon + 180) / 360 * n, (1 - math.asinh(math.tan(math.radians(lat))) / math.pi) / 2 * n
    r = RADIUS_M * n / (2 * math.pi * 6378137.0 * math.cos(math.radians(lat)))
    near = {(x, y) for x in range(math.floor(cx - r), math.floor(cx + r) + 1) for y in range(math.floor(cy - r), math.floor(cy + r) + 1)
            if math.hypot(max(x - cx, 0, cx - x - 1), max(y - cy, 0, cy - y - 1)) <= r}
    return {(x + i, y + j) for x, y in near for i in (-1, 0, 1) for j in (-1, 0, 1) if 0 <= x + i < n and 0 <= y + j < n}


def area_tiles(name, kind):
    """T583a: every tile, (z, x, y), that a download of circle [name] is made of, by the app's rule (shared TileCover.kt, Cells.kt): from zoom 0
    those within RADIUS_M of its middle and one more on each side, and from CELL_Z whole cells. Made here, not asked of the app: [move_problems]
    holds the app's own numbers against it."""
    out = set()
    for z in range(MOVE_DEEPEST[kind] + 1):
        got = circle_tiles(name, z)
        if z >= CELL_Z:
            c = CELL[kind]
            got = {(x // c * c + i, y // c * c + j) for x, y in got for i in range(c) for j in range(c)}
        out |= {(z, x, y) for x, y in got}
    return out


def stays(viewed, now):
    """The map and elevation tiles that lie loose and in no block, by route, as `z/x/y`: those the phone had `before` the stopped area was made
    ([viewed], names as [tiles_on_disk] has them), those that came `since`, and those `elsewhere`, on neither area's list ([area_tiles]): the map
    fetched them for a view across an edge. `own`: how many of them are on each area's list. The mover takes a stopped area's tiles where its
    download fetched them; one that the map had fetched for a view stays loose. Contour tiles are no area's."""
    lists = {k: {what: area_tiles(c, k) for what, c in MOVE_AREAS.items()} for k in ("osm", "dem")}
    out = {k: {"before": [], "since": [], "elsewhere": [], "own": {what: 0 for what in MOVE_AREAS}, "listed": {what: len(t) for what, t in lists[k].items()}} for k in lists}
    for k, t in now.items():
        if not t["loose"] or t["blocks"] or k.split("/")[-4].startswith("contours"):
            continue
        route, name = "dem" if k.endswith(".png") else "osm", "/".join(k.rsplit(".", 1)[0].split("/")[-3:])
        owners = [what for what, t in lists[route].items() if tuple(int(n) for n in name.split("/")) in t]
        for what in owners:
            out[route]["own"][what] += 1
        out[route]["elsewhere" if not owners else "before" if k in viewed else "since"].append(name)
    return out


def manifest_held(name, names):
    """T611: how many tiles that an older app's manifest of circle [name] lists are among [names] (as Ctx.everything has them): a release says its own
    coverage of its own count of tiles, so two are compared by this."""
    there = set()
    for n in names:
        copy, *at = n.rsplit(".", 1)[0].split("/")[-4:]
        if copy.startswith(("osm", "dem")):
            there.add((copy[:3], *(int(i) for i in at)))
    return sum((k, z, x, y) in there for k, deepest in MOVE_DEEPEST.items() for z in range(8, deepest + 1) for x, y in circle_tiles(name, z))


def shown_problems(was, now, when):
    """What the app says of the areas otherwise than the earlier release did: their rows, whether all of an area is there, and the chip and holders
    offline; and how many of their tiles are there. Two releases count an area's tiles each their own way, so `have` and `share` are figures."""
    out = []
    for name, a in was["areas"].items():
        b = now["areas"].get(name)
        if b is None:
            out.append(f"{when}: no row for {name}")
            continue
        out += [f"{when}: {name}: {k} {b.get(k)}, not {a.get(k)}" for k in ("state", "held", "whole") if b.get(k) != a.get(k)]
        if abs((b.get("bytes") or 0) - (a.get("bytes") or 0)) > MOVE_BYTES_SHARE * max(1, a.get("bytes") or 0):
            out.append(f"{when}: {name}: {b.get('bytes')} bytes, not {a.get('bytes')}")
    for zoom, a in was["views"].items():
        b = now["views"].get(zoom) or {}
        # the process that fetched an area's tile for a view calls it "viewed earlier" until it ends; the next one says where it is
        out += [f"{when}, z{zoom}: the {k} is {b.get(k)}, not {a.get(k)}" for k in a if b.get(k) != a.get(k) and (k, a.get(k), b.get(k)) != ("chip's source", "viewed earlier", "on this phone")]
    return out


def move_problems(r):
    """What the move of an earlier release's tiles got wrong (tools/test_areas_part.py)."""
    out, o = [], r["older"]
    if not r["before"]["loose"] or r["before"]["blocks"]:
        out.append(f"the earlier release left {r['before']}: nothing to move")
    for i, k in enumerate(r["kills"]):
        if k["lost"] or k["changed"]:
            out.append(f"kill {i + 1}: {k['lost']} tiles gone, {k['changed']} with other bytes: {k['examples']}")
        if not k["blocks"] or not k["loose"] + k["both"]:
            out.append(f"kill {i + 1} was not in the middle: {k['blocks']} tiles in blocks, {k['loose'] + k['both']} loose")
    for when in ("after", "again"):
        a = r[when]
        if a["lost"] or a["changed"]:
            out.append(f"{when}: {a['lost']} tiles gone, {a['changed']} with other bytes: {a['examples']}")
        if a["unseen"]:
            out.append(f"{when}: the app does not find {a['unseen']} of the tiles")
        if a["state"] != "done" or a["left"]:
            out.append(f"{when}: the move ended as {a['state']} ({a['why']}), left {a['left']}")
        if a.get("loop"):
            out.append(f"{when}: the loop did not come to rest after the move: {a['loop']}")
        for route in ("osm", "dem"):
            if a["areas"]["finished"][route]["loose"]:
                out.append(f"{when}: {a['areas']['finished'][route]['loose']} {route} tiles of the finished area are loose")
            s = a["stay"][route]
            if s["since"]:
                out.append(f"{when}: {len(s['since'])} {route} tiles fetched since the stopped area was made are loose: {s['since'][:3]}")
            for what, own in s["own"].items():  # T583a: the files by the step's own list, and what the app says of the same area
                says = a["areas"][what][route]
                if own != says["loose"]:
                    out.append(f"{when}: {own} {route} tiles of the {what} area lie loose, the app says {says['loose']}")
                if s["listed"][what] != says["tiles"]:
                    out.append(f"{when}: the {what} area has {says['tiles']} {route} tiles, not the {s['listed'][what]} of this step's list: it does not tell whose a loose tile is")
        if a["areas"]["finished"]["blocksOnly"] is not True:
            out.append(f"{when}: the finished area has no mark of being in blocks alone")
        if a["areas"]["stopped"]["blocksOnly"] is True:
            out.append(f"{when}: the area stopped part way is marked as whole")
    for when, now in r["shown"].items():
        out += shown_problems(r["shown"]["before"], now, when)
    if any(any(n.values()) for n in r["asked"]):
        out.append(f"the phone asked for tiles after the upgrade: {r['asked']}, a process each")
    if any(r["pieces"]):
        out.append(f"routing pieces were built: {r['pieces']}, a process each")
    if not r["searchHeld"]["planned"]:
        out.append("no search shard before the move's end: it proves nothing of them")
    for k, says in (("searchBuilt", "by the move"), ("searchAfter", "at the start after it")):
        if r[k]["rebuilt"]:
            out.append(f"{r[k]['rebuilt']} search shards built again {says}")
    if not o["fetchedAgain"] or r["twins"]["freed"]["tiles"] < 0.9 * o["fetchedAgain"]:  # a view may load a few
        out.append(f"the older release fetched {o['fetchedAgain']} tiles again, {r['twins']['freed']} went")
    if r["twins"]["left"]:
        out.append(f"{r['twins']['left']} tiles are there twice at the end")
    for when, m in r["routeM"].items():
        if not m or abs(m - r["routeM"]["before"]) > 1:
            out.append(f"{when}: the hike is {m} m, not {r['routeM']['before']}")
    if r["found"] != SHARDS_NAMES["W"]:
        out.append(f"the search finds {r['found']}, not {SHARDS_NAMES['W']}")
    for f in r["frames"]:
        if f["differs"] > MOVE_FRAME_SHARE:
            out.append(f"{f['when']}: the frame at z{f['zoom']} differs in {f['differs']:.1%} of its points")
        out += [f"{f['when']}, z{f['zoom']}: {p}" for p in f["problems"]]
    if o["crashes"] or not o["opened"]:
        out.append(f"the older release over it: opened {o['opened']}, crashes {o['crashes'][:2]}")
    if o["rows"] != r["rows"]:
        out.append(f"the older release lists {o['rows']}, not {r['rows']}")
    if o["cells"]["state"] != "ready" or not o["cells"]["records"]:
        out.append(f"the older release reads the cell ledger as {o['cells']}")
    if o["marks"]:
        out.append(f"the older release's save kept the marks {o['marks']}: what it fetches would not be looked for")
    for k, when in (("marks", "after the move"), ("marksAgain", "after the second upgrade")):
        if r[k] != MOVE_MARKS:
            out.append(f"the marks {when} are {r[k]}, not {MOVE_MARKS}")
    return out


def asked_of(f):
    """What a process asked the source for ([f]: `GET /online` `fetcher`), by how it was answered, and `why` it failed. The looks whether the
    source is there, or has a newer version, are no request for a tile."""
    why = [e for e in f.get("recentErrors") or [] if not e.startswith(("unreachable: probe:", "unreachable: version:"))]
    versions = sum(1 for e in f.get("recentErrors") or [] if e.startswith("unreachable: version:"))
    return {"got": f["fetches"], "none": f["notFound"], "failed": max(0, f["errors"] - f["probeFailures"] - versions), "why": why}


def at_rest(d):
    """T573a: whether the loop that fetches and deletes ([d]: `GET /areas/download`) has nothing under way. An older release has no loop."""
    loop = d.get("loop") or {}
    return not loop.get("busy") and not loop.get("releases")


def move_notes(r):
    """What is no fault and worth a line: the viewed tiles in the stopped area, and those of neither area, that the mover leaves loose ([stays])."""
    return [f"{when}: {len(s[k])} {route} tiles {says} stay loose: {' '.join(s[k])}" for when in ("after", "again") for route, s in r[when]["stay"].items()
            for k, says in (("before", "that were on the phone before the stopped area was made"), ("elsewhere", "of neither area")) if s[k]]


class TilesGone(Exception):
    """A tile the phone had is gone or has other bytes: the phone stays as it is, for whoever looks into it."""


class Move:
    """The mover, asked over the routes, and the phone's files, read past the app."""

    def __init__(self, ctx):
        self.ctx, self.dev, self.tar, self.twins, self.tiles = ctx, ctx.dev, None, None, None

    def safe(self, before, when, whole=True):
        """[kept] now, the app stopped. Where a tile is gone or changed the stores go to the PC, nothing on the phone is touched any more
        (Ctx.keep) and the step ends."""
        self.tiles = self.disk(whole)
        k = kept(before, self.tiles)
        if k["lost"] or k["changed"]:
            self.ctx.keep = f"{when}: {k['lost']} tiles gone ({k['deep']} of them below their file's depth), {k['changed']} with other bytes: {k['examples']}"
            if self.tar:
                path = os.path.join(self.ctx.out_dir, "blocks-move-stores.tar")
                with open(path, "wb") as fh:
                    fh.write(self.tar)
                self.ctx.keep += f"; the stores: {path}"
            raise TilesGone(self.ctx.keep)
        return k

    def unseen(self, before):
        """How many of the tiles the app itself does not list, loose or in a block."""
        there = self.ctx.everything()
        return sum(1 for k in before if f"{STORE}/{k}" not in there)

    def areas(self):
        """The areas as Offline maps and their coverage show them, and how many of their tiles are there."""
        there, circles = self.ctx.everything(), {f"T571 {c}": c for c in MOVE_AREAS.values()}
        rows = {x.get("name"): x for x in self.ctx.ask("/areas/rows").get("rows") or [] if not x.get("pack")}
        out = {}
        for a in self.ctx.tile_areas():
            c, x = a.get("coverage") or {}, rows.get(a.get("name")) or {}
            out[a.get("name")] = {"state": x.get("state"), "detail": x.get("detail"), "bytes": x.get("bytes"), "have": c.get("have"), "share": c.get("share"),
                                   "whole": c.get("share") == 1.0, "held": manifest_held(circles[a["name"]], there) if a.get("name") in circles else None}
        return out

    def view(self, lat, lon, zoom):
        """What the chip says of the view on the screen, and which kind of map answers for its middle."""
        chip = self.ctx.ask("/online").get("chip") or {}
        h = self.ctx.ask(f"/holdings?z={zoom}&lat={lat}&lon={lon}")
        return {**{f"chip's {k}": chip.get(k) for k in ("word", "source", "dot")}, **{f"{k} holder": (h.get(k) or {}).get("servesKind") for k in ("vector", "dem")}}

    def marks(self, area=None):
        """Which marks any area has in the files of the list, or those of [area] (its name) alone, read past the app."""
        if area:
            code, out = self.dev.runas("cat files/areas/wants.json", timeout=60)
            wants = [] if code else [w for w in json.loads(out).get("wants") or [] if w.get("name") == area]
            if len(wants) != 1:
                raise RuntimeError(f"{len(wants)} areas named {area} in wants.json, exit {code}")
            return sorted(set(re.findall(r'"(blocksOnly|moved)": true', json.dumps(wants[0]))))
        code, out = self.dev.runas("cat files/areas/*.json", timeout=60)
        if code:
            raise RuntimeError(f"reading the areas' files: {out.strip()[:200]}")
        return sorted(set(re.findall(r'"(blocksOnly|moved)"\s*:\s*true', out)))

    def now(self):
        return self.ctx.ask("/blocks").get("move") or {}

    def ended(self, timeout=1800):
        return self.ctx.until("the move's end", lambda: (lambda m: m if m.get("state") in MOVED else None)(self.now()), timeout, 1.0)

    def rested(self, timeout=120):
        """T573a: the loop waits for the move and then looks at the areas: None once it rests, else what it is at after [timeout] seconds."""
        end = time.time() + timeout
        while True:
            d = self.ctx.ask("/areas/download")
            if at_rest(d):
                return None
            if time.time() > end:
                return d["loop"]
            time.sleep(0.5)

    def disk(self, whole=True):
        """[tiles_on_disk], the app stopped: nothing may be written meanwhile. [whole]: the tar is kept, in memory; else it is read as it comes."""
        self.dev.adb("shell", "am", "force-stop", fx.PACKAGE, timeout=30)
        _, out = self.dev.runas(f"for d in {STORE} {BLOCKS}; do [ -d $d ] && echo $d; done", timeout=30)
        roots = [d for d in (STORE, BLOCKS) if d in out.split()]
        if STORE not in roots:
            raise RuntimeError(f"no tile store on the phone: {out.strip()[:200]}")
        cmd = [self.dev.exe, "-s", self.dev.serial, "exec-out", f"run-as {fx.PACKAGE} tar -cf - {' '.join(roots)}"]
        if not whole:
            self.tar, listed = None, self.ctx.store()
            with subprocess.Popen(cmd, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL) as p:
                now = tiles_on_disk(p.stdout)
                p.stdout.read()  # what the tar pads its end with
            short = [k for k in listed if (now.get(k[len(STORE) + 1:]) or {}).get("loose") is None]
            if p.returncode or short:
                raise RuntimeError(f"reading the stores: exit {p.returncode}, {len(short)} files of the list did not come: {short[:3]}")
            return now
        p = subprocess.run(cmd, capture_output=True, timeout=600)
        if p.returncode or not p.stdout:
            raise RuntimeError(f"reading the stores: exit {p.returncode} {p.stderr.decode('utf-8', 'replace')[:200]}")
        self.tar = p.stdout
        now = tiles_on_disk(p.stdout)
        self.twins = sum(1 for t in now.values() if t["loose"] and (t["blocks"] or t["deep"]))
        return now

    def install(self, apk):
        """[apk] over what is there, a lower version too, and started. The data stays. The older release only where no public host can be found
        from the phone (T573b): it asks the public map's host for its description whatever address it was given."""
        older = apk == self.ctx.old_apk
        if older:
            self.ctx.names.off()
            self.ctx.older = True
        code, out = self.dev.adb("install", "-r", "-d", apk, timeout=600)
        if code or "Success" not in out:
            raise RuntimeError(f"installing {os.path.basename(apk)}: {out.strip()[-300:]}")
        self.ctx.older = older
        self.dev.restart()

    def installed(self):
        """The APK on the phone, copied to the PC."""
        _, out = self.dev.shell(f"pm path {fx.PACKAGE}", timeout=30)
        paths = [ln[8:].strip() for ln in out.splitlines() if ln.startswith("package:")]
        if len(paths) != 1:
            raise RuntimeError(f"the installed APK: {out.strip()[:200]}")
        apk = os.path.join(self.ctx.out_dir, "installed.apk")
        code, out = self.dev.adb("pull", paths[0], apk, timeout=300)
        if code:
            raise RuntimeError(f"copying the installed APK: {out.strip()[-200:]}")
        return apk

    def hold(self):
        """Held in the middle of a block."""
        def asked():
            st, j, err = self.dev.call(f"/blocks/move?holdAfter={MOVE_HOLD}", "POST", 30)
            return j if st == 200 else None  # 409 before the first screen
        self.ctx.until("the mover", asked, 60, 0.2)

        def held():
            m = self.now()
            if m.get("state") in MOVED:
                raise RuntimeError(f"the move was over before it was held: {m.get('state')} {m.get('why')}")
            return m if m.get("held") else None
        return self.ctx.until("the mover held", held, 600, 0.5)

    def kill(self):
        self.dev.runas(f"kill -9 $(pidof {fx.PACKAGE})", timeout=30)
        self.ctx.until("the process gone", lambda: not fx.ad.app_pid(self.dev.exe, self.dev.serial, fx.PACKAGE), 20)

    def used(self):
        """What this process asked the source for, by how it was answered (the look whether it is there is no request for a tile), and the pieces it built."""
        f, s = self.ctx.ask("/online").get("fetcher") or {}, self.ctx.ask("/route/status").get("pieces") or {}
        return asked_of(f), s.get("built")

    def tiles_since(self, ms):
        """The map's own tile requests from the phone's clock [ms] on."""
        lines = self.ctx.ask("/stats/requests?limit=4096").get("lines") or []
        return [ln for ln in lines if ln.get("route") in ("dem", "osm") and iso_ms(ln["ts"]) >= ms]

    def clock(self):
        return int(self.dev.shell("date +%s%N", timeout=30)[1].strip()) / 1e6

    def rows(self):
        return sorted([r.get("name"), r.get("state")] for r in self.ctx.tile_areas())

    def of(self, area):
        a = self.ctx.ask(f"/blocks?area={area}", timeout=300)["area"]
        return {"blocksOnly": a["blocksOnly"], **{k: {n: a[k].get(n) for n in ("tiles", "inBlocks", "aside", "loose", "whole", "staged", "none", "blocks", "trunkTiles")} for k in ("osm", "dem")}}


def step_blocks_move(ctx):
    """The tiles an earlier release (--old-apk, a debug build) left loose, into blocks: a finished area and one stopped part way, its
    app upgraded, the process killed twice in the middle of a block. Every tile is there afterwards with its bytes, read from the files;
    nothing is asked for, no routing piece built, no search index built again; the same frames, chip, rows and coverage. Then that release
    over it, which drops the marks, and the upgrade once more. Without the option it does not run. A tile gone or changed ends the part,
    and the phone is left as it is."""
    if not ctx.old_apk:
        return {"skipped": "no --old-apk", "error": None, "ok": None}
    dev, mv = ctx.dev, Move(ctx)
    lat, lon = CIRCLES["W"]
    a, b = USE_IN_W

    def look(zoom):
        ctx.ask(f"/camera?lat={lat}&lon={lon}&zoom={zoom}", "POST")
        ctx.still()

    def hike():
        j = ctx.ask(f"/route?from={a[0]},{a[1]}&to={b[0]},{b[1]}&mode=hike&wait=300000", "POST", 330)
        ctx.ask("/route/clear", "POST")
        return (j.get("route") or {}).get("distanceM")

    ctx.clear()
    ctx.wipe()
    new = mv.installed()
    r = {"kills": [], "asked": [], "pieces": [], "frames": [], "routeM": {}, "shown": {}}
    first = {}

    def pictures(when):
        """The views with no network: against the first ones the new app drew, and every tile from the phone. The earlier release may draw
        them otherwise, so its frames are kept to be looked at; what it says of the areas is what must stay ([shown_problems])."""
        shown = r["shown"][when] = {"areas": mv.areas(), "views": {}}
        net = fx.network(dev, False)
        if not net["ok"]:
            raise RuntimeError(f"the network is not off: {net}")
        try:
            for zoom in MOVE_VIEWS:
                was = (ctx.ask("/online").get("fetcher") or {}).get("fetches")
                since, t0 = mv.clock(), time.time()
                look(zoom)
                path = ctx.png(f"blocks-move-{when}-z{zoom}")
                with open(path, "rb") as fh:
                    shot = frames.decode_png(fh.read())
                differs = 0.0 if when == "before" else frames.changed_share(first.setdefault(zoom, shot), shot)
                shown["views"][str(zoom)] = mv.view(lat, lon, zoom)
                now = (ctx.ask("/online").get("fetcher") or {}).get("fetches")
                bad = {}
                for ln in mv.tiles_since(since):
                    if str(ln.get("status")) != "200" or ln.get("widerZoom") is not None:
                        bad[ln.get("path")] = ln.get("status")
                r["frames"].append({"when": when, "zoom": zoom, "differs": differs, "png": path, "ms": round((time.time() - t0) * 1000),
                                    "problems": ([f"tiles not answered whole: {dict(list(bad.items())[:3])}"] if bad else []) + ([f"{now - was} tiles fetched"] if now != was else [])})
            look(MOVE_VIEWS[0])
        finally:
            on = fx.network(dev, True)
        if not on["ok"]:
            raise RuntimeError("the network did not come back")

    def count():
        asked, built = mv.used()
        r["asked"].append(asked)
        r["pieces"].append(built)

    def ledger():
        """The cell ledger as the older release reads the one the new app wrote."""
        c = ctx.until("the older release's cell ledger", lambda: (lambda c: c if c["state"] not in ("loading", "building") else None)(ctx.ask("/areas/cells")["ledger"]), 120)
        return {"state": c["state"], "why": c.get("why"), "records": c.get("records"), "rebuilt": bool(c.get("rebuild"))}

    def end(ids):
        m = mv.ended()
        loop = mv.rested()
        out = {**{k: m.get(k) for k in ("state", "why", "left", "movedTiles", "saved", "staged", "lookMs", "p50Ms", "p95Ms", "maxMs", "largestBytes")},
               "loop": loop, "areas": {n: mv.of(i) for n, i in ids.items()}}
        return out

    find = Search(ctx)
    try:
        mv.install(ctx.old_apk)
        ctx.ready()
        look(MOVE_VIEWS[0])
        ids = {"finished": ctx.download("W")[0]}
        viewed = {k[len(STORE) + 1:] for k in ctx.store()}  # just before the area that is stopped: its download fetches none of these
        area = ctx.ask("/areas/download?parts=before&state=partial&" + ctx.query("A"), "POST", 120)["id"]
        ctx.ask(f"/areas/{area}/retry", "POST", 120)

        def job():
            d = ctx.ask("/areas/download")
            return d if d.get("id") == area else {}

        def going():
            d = job()
            if d.get("state") in ENDED:
                raise RuntimeError(f"the second download ended before the stop: {d.get('state')} {d.get('error')}")
            return (d.get("fetched") or 0) >= 2 * STOP_AT
        ctx.until("tiles of the second circle", going, 180, 0.2)
        ctx.ask("/areas/download", "DELETE")
        ctx.until("the stop", lambda: job().get("state") in ENDED, 60)
        ids["stopped"] = area
        r["routeM"]["before"] = hike()
        look(MOVE_VIEWS[0])
        r["rows"] = mv.rows()
        if len(r["rows"]) != 2:
            raise RuntimeError(f"the earlier release has the areas {r['rows']}, not two")
        pictures("before")
        before = mv.disk()
        r["before"] = {"loose": sum(1 for t in before.values() if t["loose"]), "blocks": sum(1 for t in before.values() if t["blocks"])}

        mv.install(new)
        for i in range(2):
            m = mv.hold()
            if i == 0:
                pictures("held")
                x = find.ran("the search shards with the move half done")  # the earlier release has none
                r["searchHeld"] = {k: x["shards"][k] for k in ("rebuilt", "planned")}
            r["routeM"][f"kill {i + 1}"] = hike()
            count()
            mv.kill()
            r["kills"].append({**{k: m.get(k) for k in ("done", "of", "movedTiles")}, **mv.safe(before, f"kill {i + 1}")})
            dev.restart()
        ctx.ready()
        r["after"] = end(ids)
        pictures("after")
        r["routeM"]["after"] = hike()
        x = find.ran("the search index after the move")
        r["searchBuilt"] = {"rebuilt": x["shards"]["rebuilt"], "planned": x["shards"]["planned"]}
        count()
        r["after"]["unseen"] = mv.unseen(before)
        r["after"].update(mv.safe(before, "after"))
        r["after"]["stay"] = stays(viewed, mv.tiles)
        dev.restart()  # a start with everything in blocks builds nothing
        ctx.ready()
        x = find.ran("the search index at the next start")
        r["searchAfter"] = {"rebuilt": x["shards"]["rebuilt"], "compared": x["shards"]["compared"]}
        r["found"] = find.top("W")["W"]
        r["secondLook"] = {k: mv.ended().get(k) for k in ("state", "of", "lookMs")}
        count()
        r["marks"] = mv.marks()

        dev.adb("logcat", "-b", "crash", "-c", timeout=30)
        mv.install(ctx.old_apk)
        ctx.ready()
        look(MOVE_VIEWS[0])
        _, crash = dev.adb("logcat", "-b", "crash", "-d", timeout=60)
        r["older"] = {"opened": bool(ctx.ask("/health").get("map")), "rows": mv.rows(), "crashes": [ln for ln in crash.splitlines() if "FATAL" in ln or fx.PACKAGE in ln],
                      "cells": ledger(), "png": ctx.window("blocks-move-older")}
        ctx.ask(f"/areas/{ids['finished']}/pin?on=1", "POST")  # a save of its list
        r["older"]["marks"] = mv.marks("T571 W")  # the area it saved: one that it does not change keeps what it does not know
        ctx.ask(f"/areas/{ids['finished']}/retry", "POST", 120)  # the area is on its list: a new one of that shape is refused
        r["older"]["fetchedAgain"] = ctx.whole(ids["finished"], "circle W by the older release").get("fetched")  # it sees no block: every tile of the area is then there twice
        doubled = total(ctx.store())
        mv.install(new)
        ctx.ready()
        r["again"] = end(ids)
        r["marksAgain"] = mv.marks()
        pictures("again")
        r["routeM"]["again"] = hike()
        r["again"]["unseen"] = mv.unseen(before)
        r["asked"].append(mv.used()[0])
        r["again"].update(mv.safe(before, "again"))
        r["again"]["stay"] = stays(viewed, mv.tiles)
        dev.restart()
        ctx.ready()
        left = total(ctx.store())
        r["twins"] = {"left": mv.twins, "freed": {k: doubled[k] - left[k] for k in doubled}}
    except TilesGone as e:
        return {**r, "error": str(e), "ok": False}
    except Exception as e:  # what was measured until then stays in the report
        return {**r, "error": f"{type(e).__name__}: {e}"[:500], "ok": False}
    finally:
        if not ctx.keep:
            mv.install(new)  # whatever else happened, the build under test is what the next step finds
            os.remove(new)
            ctx.ready()
    bad = move_problems(r)
    return {**r, "notes": move_notes(r), "error": "; ".join(bad) or None, "ok": not bad}


def spread(values):
    v = sorted(values)
    at = lambda q: v[int(q * (len(v) - 1))] if v else None
    return {"count": len(v), "p50Ms": at(0.5), "p95Ms": at(0.95), "maxMs": v[-1] if v else None}


def long_problems(r):
    """What is wrong with a long move, beside its figures (tools/test_areas_part.py)."""
    out = []
    if r["end"]["state"] != "done" or r["end"]["left"]:
        out.append(f"the move ended as {r['end']['state']} ({r['end']['why']}), left {r['end']['left']}")
    k = r["kept"]
    if not k["of"] or k["lost"] or k["changed"]:
        out.append(f"of {k['of']} tiles {k['lost']} are gone, {k['changed']} with other bytes: {k['examples']}")
    if r["unseen"]:
        out.append(f"the app does not find {r['unseen']} of the tiles")
    if r["area"]["blocksOnly"] is True:
        out.append("an area that lacks a tile is marked as whole")
    if r["area"]["osm"]["loose"] or r["area"]["dem"]["loose"]:
        out.append(f"tiles of the area are loose: {r['area']}")
    if not r["offScreen"]["notified"]:
        out.append("no notification off the screen")
    for k in ("onScreen", "offScreen"):
        if not r[k]["blocks"]:
            out.append(f"{k}: no block moved in {MOVE_WATCH_S} s")
    if r["next"]["of"]:
        out.append(f"the next opening looked at {r['next']['of']} blocks again")
    for k in ("during", "after"):
        if not r[k]["count"]:
            out.append(f"no tile was asked for {k} the move")
    return out


def step_blocks_move_long(ctx):
    """5,000 made-up blocks (--long): what a look costs at an opening, blocks a second on the screen and off it, memory, how fast the
    map's tiles are answered while it moves and after, the largest file. One tile is taken away first, so the area never gets its mark and
    `next` is what every later opening costs. Without the option it does not run."""
    if not ctx.long:
        return {"skipped": "no --long", "error": None, "ok": None}
    dev, mv = ctx.dev, Move(ctx)
    ctx.clear()
    ctx.wipe()
    dev.shell(f"pm grant {fx.PACKAGE} android.permission.POST_NOTIFICATIONS", timeout=30)
    r = {"planted": ctx.ask(f"/blocks/move?plant={MOVE_LONG}", "POST", 1800)["planted"], "heapMb": 0}
    dev.adb("shell", "am", "force-stop", fx.PACKAGE, timeout=30)
    side = max(1, int(math.sqrt(MOVE_LONG / 17)))
    # one of the planted ground, where no view of the tour looks: the store has the map's own tiles of another place too
    _, out = dev.runas(f'find {STORE} -path "*/osm*/14/{(376 + side - 1) * 8 + 4}/{(767 + side // 2) * 8 + 4}.pbf"', timeout=120)
    hole = r["hole"] = out.strip()
    if not hole.startswith(STORE + "/") or dev.runas(f"rm {hole}", timeout=30)[0]:
        raise RuntimeError(f"no tile to take away: {hole[:200]}")
    before = mv.disk(whole=False)

    def tour():
        """How long the tiles of twelve views in the planted ground took to be answered."""
        since = mv.clock()
        for i in range(12):
            w, s, e, n = fx.tile_bounds(11, 376 + i % side, 767 + (5 * i) % side)
            ctx.ask(f"/camera?lat={(s + n) / 2}&lon={(w + e) / 2}&zoom=13", "POST")
            time.sleep(3)
            r["heapMb"] = max(r["heapMb"], round(ctx.ask("/stats")["memory"]["javaHeapUsedBytes"] / 1e6))
        return spread([ln.get("ms", 0) for ln in mv.tiles_since(since)])

    def moving():
        m = mv.now()
        if m.get("state") in MOVED:
            raise RuntimeError(f"the move was over before it was watched: {m.get('state')} {m.get('why')}")
        return m if m.get("state") == "moving" and m.get("done") else None

    def watch():
        a, t0 = mv.now(), time.time()
        time.sleep(MOVE_WATCH_S)
        b = mv.now()
        n, s = (b.get("done") or 0) - (a.get("done") or 0), time.time() - t0
        return {"blocks": n, "seconds": round(s, 1), "perSecond": round(n / s, 2), "state": b.get("state"), "why": b.get("why"), "notified": b.get("notified")}

    dev.restart()
    ctx.ready()
    m = ctx.until("the first blocks", moving, 600)
    r["lookMs"] = m["lookMs"]
    r["startMs"] = (ctx.ask("/debug/startup").get("window") or {}).get("firstFrameMs")
    r["onScreen"] = watch()
    r["during"] = tour()
    ctx.window("blocks-move-long")
    dev.shell("input keyevent KEYCODE_HOME", timeout=30)
    time.sleep(5)
    r["offScreen"] = watch()
    dev.shell("cmd statusbar expand-notifications", timeout=30)
    time.sleep(2)
    r["notification"] = ctx.window("blocks-move-notification")
    dev.shell("cmd statusbar collapse", timeout=30)
    dev.adb("shell", "am", "start", "-W", "-n", fx.ad.activity(fx.PACKAGE), timeout=60)
    t0 = time.time()
    m = mv.ended(3600)
    r["end"] = {**{k: m.get(k) for k in ("state", "why", "left", "movedTiles", "blocks", "saved", "staged", "p50Ms", "p95Ms", "maxMs", "largestBytes", "offScreenMs")}, "restSeconds": round(time.time() - t0)}
    r["area"] = mv.of(r["planted"]["id"])
    listed = {*ctx.store(), *(f"{STORE}/{k}" for k in ctx.ask("/blocks?tiles=1", timeout=1800)["tiles"])}
    r["unseen"] = sum(1 for k in before if f"{STORE}/{k}" not in listed)
    try:
        r["kept"] = mv.safe(before, "after the long move", whole=False)
    except TilesGone as e:
        return {**r, "error": str(e), "ok": False}
    dev.restart()
    ctx.ready()
    r["nextStartMs"] = (ctx.ask("/debug/startup").get("window") or {}).get("firstFrameMs")
    r["next"] = {k: mv.ended().get(k) for k in ("state", "of", "lookMs")}
    r["after"] = tour()
    ctx.clear()
    bad = long_problems(r)
    return {**r, "error": "; ".join(bad) or None, "ok": not bad}
# end T572b


# T573a
RECONCILE_SLOW_MS = 400  # the Remove's wait after each group of deletes, so that the kill lands in the middle


ABOVE_A_MAP = 2  # the server has elevation from z6 and an offline map from z8: over circle S one tile of z6 and one of z7


def reconcile_problems(r):
    """What the one loop got wrong: a removal, a removal cut by a kill, and an area on the ground of an offline map."""
    out = []
    for what in ("overlap", "kill"):
        x = r[what]
        if x["lost"]:
            out.append(f"{what}: {x['lost']} tiles of the area that stays are gone")
        if x["left"]:
            out.append(f"{what}: {x['left']} tiles that no area wants are still in blocks")
        if not x["freed"]:
            out.append(f"{what}: the removal freed nothing")
    if any(r["overlap"]["asked"].values()):
        out.append(f"overlap: the removal asked the source: {r['overlap']['asked']}")
    k = r["kill"]
    if not 0 < k["leftAtKill"] or k["leftAtKill"] >= k["tiles"]:
        out.append(f"kill: not in the middle of the removal: {k['leftAtKill']} of {k['tiles']} tiles were left to delete")
    if k["listed"]:
        out.append("kill: the removed area is on the list again")
    if k["trouble"]:
        out.append(f"kill: the loop says {k['trouble']!r}")
    m = r["map"]
    if m["maps"] and (m["state"] != "done" or m["fetched"] > ABOVE_A_MAP):
        out.append(f"on an offline map's ground: {m['state']}, {m['fetched']} tiles fetched")
    return out


def step_reconcile(ctx):
    """What the loop deletes and what it leaves (ADR 0089): of two overlapping circles one is removed, then again with a kill in the
    middle, which the next start finishes; and an area on the ground of an offline map asks the source for nothing that a map of its zooms could have.
    That is circle S, whose blocks lie whole in the Rainier map's box. Circle A's reach over the box, and a block is asked for whole (ADR 0089 item 3):
    what it fetches (`rim`; 29 tiles by T611's count) is a figure, not judged."""
    dev = ctx.dev

    def got():
        f = ctx.ask("/online").get("fetcher") or {}
        return {"got": f["fetches"], "none": f["notFound"], "failed": max(0, f["errors"] - f["probeFailures"])}

    def loop():
        return ctx.ask("/areas/download").get("loop") or {}
    a = ctx.only("A")["A"]
    alone = ctx.blocks()
    b, _ = ctx.download("B")
    both, was = ctx.blocks(), got()
    gone = ctx.ask(f"/areas/{b}", "DELETE", 300)
    after, now = ctx.blocks(), got()
    r = {"overlap": {"lost": len(less(alone, after)), "left": len(less(after, alone)), "freed": len(less(both, after)), "ms": gone.get("ms"), "asked": {k: now[k] - was[k] for k in now}}}

    b, _ = ctx.download("B")
    both = ctx.blocks()
    threading.Thread(target=lambda: dev.call(f"/areas/{b}?chunkDelayMs={RECONCILE_SLOW_MS}", "DELETE", 300), daemon=True).start()
    at_kill = ctx.until("the removal at work", lambda: (lambda t: t if len(t) < len(both) else None)(ctx.blocks()), 60, 0.05)
    dev.adb("shell", "am", "force-stop", fx.PACKAGE, timeout=30)
    dev.restart()
    t0 = time.time()
    ctx.ready()
    ctx.until("the removal finished by the next start", lambda: not loop().get("releases"), 120, 0.5)
    seconds, after = round(time.time() - t0, 1), ctx.blocks()
    r["kill"] = {"tiles": len(less(both, alone)), "leftAtKill": len(less(at_kill, alone)), "lost": len(less(alone, after)), "left": len(less(after, alone)), "freed": len(less(both, after)),
                 "seconds": seconds, "trouble": loop().get("trouble"), "listed": any(x["id"] == b for x in ctx.tile_areas()), "keptShare": (ctx.ask(f"/areas/{a}").get("coverage") or {}).get("share")}

    r["map"] = {"maps": [], "state": None, "fetched": None}
    def on_the_map(name):
        ctx.clear()
        r["map"]["maps"] = [ctx.add_map()]
        ctx.look(14, name)
        ctx.still()
        area = ctx.ask("/areas/download?parts=before&made=1&state=partial&" + ctx.query(name, "less"), "POST", 120)["id"]
        ctx.ask(f"/areas/{area}/retry", "POST", 120)
        d = ctx.ended(area, f"circle {name} on the map's ground", 300)
        return {**{k: d.get(k) for k in ("state", "fetched", "planned", "missing", "error")}, "share": (ctx.ask(f"/areas/{area}").get("coverage") or {}).get("share")}
    r["map"].update(on_the_map("S"))
    r["rim"] = on_the_map("A")
    ctx.drop_map()
    bad = reconcile_problems(r)
    return {**r, "error": "; ".join(bad) or None, "ok": not bad}
# end T573a


# T573b
GRANT_AT = (46.83, -121.70)  # the middle of an area around the public Rainier, some 55 km wide: more than one tap brings
GRANT_WANTS = 4500  # the map tiles its download takes, whole blocks with their overview
GRANT_VIEW = (40.75, -113.87)  # Bonneville: the map on the screen, so far off that its own requests are not the area's
GRANT_NORTH = 44.0  # the area's tiles lie north of this, the view's south of it
GRANT_TILES, GRANT_BYTES = 3_000, 50_000_000  # AreaLimit.DIRECT_MAX_TILES, DIRECT_MAX_BYTES
GRANT_USED = {"tiles": 2_800, "bytes": 47_000_000}  # of these at least one is reached: a kill may lose a hundred requests, or two megabytes
GRANT_RUNS = {"tiles": (2_000, 1_000), "bytes": (40_000, 400)}  # by what ends the tap: the size of a map tile, and the requests before the restart
GRANT_QUIET_S = 10  # how long nothing may be asked without a tap
GRANT_RESTART_QUIET_S = 45  # the same after a start: the loop may wait 30 s for the ledger by cell first (AreaLoop.LEDGER_WAIT_MS)
GRANT_ROADS_Z = 7  # RoadsLayer.ZOOM: the row of the country's roads, which the tap on a new area brings; the area itself begins at z8
SHARE = re.compile(r"^(\d{1,2})% saved$")  # OfflineMapList.savedShare
TAPS_LINE = re.compile(r"^Continue \(about (\d+) more taps?\)$")  # OfflineMapList.tapsLine
PER_TAP = "The public map source allows 3,000 tiles or 50 MB per tap."  # OfflineMapList.PER_TAP
LIST = "files/areas/wants.json"  # the list of areas, in the last release too (WantFiles)
PART_OF = {"count": 3, "saved": 1, "started": False, "updating": False}  # how the last release records an area saved in parts, one of three there


def grant_asked(paths, size):
    """What the stand-in was asked for ({path: times}), map tiles of [size] bytes each: the taps' (of them `roads`, the country's) and the view's
    apart. A tile asked for twice is two requests."""
    out = {"asked": 0, "bytes": 0, "view": 0, "roads": 0, "tiles": set()}
    for path, n in paths.items():
        m = re.fullmatch(r"/planet/[^/]+/(\d+)/(\d+)/(\d+)\.pbf", path)
        if not m:
            continue  # the source's description, an elevation file
        z, x, y = map(int, m.groups())
        if z == GRANT_ROADS_Z:
            out["roads"] += n
        elif math.degrees(math.atan(math.sinh(math.pi * (1 - 2 * (y + 0.5) / (1 << z))))) < GRANT_NORTH:
            out["view"] += n
            continue
        out["asked"] += n
        out["bytes"] += n * size
        out["tiles"].add(f"{z}/{x}/{y}")
    return out


def share_of(row):
    m = SHARE.match((row or {}).get("state") or "")
    return int(m.group(1)) if m else None


def taps_for(tiles, size):
    """How many taps bring so many map tiles of [size] bytes."""
    return max(-(-tiles // GRANT_TILES), -(-tiles * size // GRANT_BYTES))


def loop_rests(loop):
    """Whether `GET /areas/download` `loop` waits for nothing and does nothing: only then is no request a proof."""
    return bool(loop) and not (loop.get("waitsFor") or loop.get("busy") or loop.get("building"))


def capped_row(row):
    """The taps that the row of an area which waits for one names; None where it is no such row."""
    taps = [m for m in map(TAPS_LINE.match, row["detail"]) if m]
    return int(taps[0].group(1)) if share_of(row) and "Continue" in row["actions"] and taps and PER_TAP in row["detail"] else None


def grant_problems(runs):
    """What a tap on the public host got wrong, by what its stand-in was asked."""
    out = []
    for what, x in runs.items():
        if not 0 < x["atKill"] < x["asked"]:
            out.append(f"{what}: the restart was not inside the grant: {x['atKill']} requests before it, {x['asked']} in all")
        if x["asked"] > GRANT_TILES or x["bytes"] > GRANT_BYTES:
            out.append(f"{what}: one tap asked for {x['asked']} tiles, {x['bytes']} bytes")
        if x["asked"] < GRANT_USED["tiles"] and x["bytes"] < GRANT_USED["bytes"]:
            out.append(f"{what}: the tap ended at {x['asked']} tiles, {x['bytes']} bytes: it proves nothing about the limit")
        out += [f"{what}: {n} requests without a tap, {when}" for when, n in x["untapped"].items() if n]
        left = x["wants"] - x["got"]
        for when, row in x["rows"].items():
            said = capped_row(row)
            if said is None:
                out.append(f"{what}: the row {when}: {row}")
            elif abs(said - taps_for(left, x["size"])) > 1:
                out.append(f"{what}: the row {when} says about {said} more taps, where {left} tiles take {taps_for(left, x['size'])}")
        if x["roads"]:
            out.append(f"{what}: {x['roads']} of the country's roads were asked for before the area had its own")
    return out


def continue_problems(rest, row):
    """What the taps after the first got wrong; [row]: what the area's row said before them."""
    out, said = [], capped_row(row or {"detail": [], "actions": []})
    if not any(rest["taps"]):
        out.append("Continue: no tile asked for")
    if rest["state"] != "Saved":
        out.append(f"Continue: the row says {rest['state']!r} after it")
    out += [f"Continue: one tap asked for {n} tiles" for n in rest["taps"] if n > GRANT_TILES]
    if said and len(rest["taps"]) > said + 1:
        out.append(f"Continue: {len(rest['taps'])} taps, where the row said about {said}")
    if not rest["roads"]:
        out.append("Continue: no tile of the country's roads, which the area's tap brings")
    elif rest["roadsRow"] != "Saved":
        out.append(f"Continue: the country's roads say {rest['roadsRow']!r}")
    if rest["again"]:
        out.append(f"Continue: {rest['again']} tiles asked for that were on the phone")
    return out


PLANTED = "cache/sources/openfreemap/planet.json"  # DirectSources.openFreeMap


class StandIn:
    """The public vector source's stand-in on this PC, and the phone's direct mode pointed at it: nothing asks the source itself. The elevation
    sources' reads go to it too, over a restart, and are told that there is no such file: the ground is then flat."""

    def __init__(self, ctx, size, older=False):
        self.ctx, self.made, self.build = ctx, standin.Made(size), f"made{size}"
        self.read, self.older = False, older  # [older]: the app on the phone is a release that asks the public host alone for the source's description
        self.server = standin.server(self.made, self.build, 0, other=410)
        self.port = self.server.server_address[1]
        self.url = f"http://10.0.2.2:{self.port}"

    def __enter__(self):
        ctx = self.ctx
        threading.Thread(target=self.server.serve_forever, daemon=True).start()
        try:
            if self.older:
                self.plant()
            self.point()
            ctx.ask("/settings?server=", "POST")
            ctx.ask("/firstrun/direct?on=1", "POST")
            ctx.until("direct mode", self.pointed, 60)
            self.view()  # a map over what is on the phone asks for no tile, and the build is known from the first one
            self.ready()
        except BaseException:
            self.__exit__()
            raise
        return self

    def __exit__(self, *_):
        ctx = self.ctx
        try:
            attach(ctx.dev)
            pin_server(ctx, ctx.server)  # before the sources have their own addresses again
            if self.older:  # no app may take this for the public source's own
                ctx.dev.runas(f"rm -f {PLANTED}", timeout=30)
                if PLANTED in ctx.dev.runas(f"ls {PLANTED}", timeout=30)[1].splitlines():
                    raise RuntimeError(f"{PLANTED} is still on the phone")
            for route in ("osm-base", "dem-base"):
                ctx.ask(f"/firstrun/direct/{route}?url=default", "POST")
        finally:
            self.server.shutdown()
            self.server.server_close()

    def plant(self):
        """The source's description, as the release keeps the host's for a day: it then asks for none."""
        text = base64.b64encode(standin.answer(self.made, self.build, "/planet", f"10.0.2.2:{self.port}")[1]).decode()
        code, out = self.ctx.dev.runas(f"mkdir -p {os.path.dirname(PLANTED)} && echo {text} | base64 -d > {PLANTED}", timeout=30)
        if code:
            raise RuntimeError(f"writing {PLANTED}: {out.strip()[-200:]}")

    def point(self):
        """Both sources' addresses are here. A release before `keep` forgets the elevation's at its end."""
        self.ctx.ask("/firstrun/direct/osm-base?url=" + urllib.parse.quote(self.url + "/planet", safe=""), "POST")
        self.ctx.ask("/firstrun/direct/dem-base?keep=1&url=" + urllib.parse.quote(self.url, safe=""), "POST")

    def pointed(self):
        """What the phone says of direct mode once it is on; an error where it reads elsewhere than here."""
        d = self.ctx.ask("/firstrun/direct")
        if d.get("active") and (d.get("osmBase"), d.get("demBase")) != (self.url + "/planet", self.url):
            raise RuntimeError(f"direct mode reads elsewhere: {d.get('osmBase')} {d.get('demBase')}")
        return d if d.get("active") else None

    def ready(self):
        """The phone reads its sources here, elevation too, and its tile store's index is whole. The build is known from the first tile asked
        for on: a process that rightly asks for nothing, after a restart with its view on the phone, knows none."""
        def there():
            d = self.pointed() or {}
            build = d.get("openFreeMapBuild")
            self.read = self.read or build == self.build
            return d.get("active") and self.read and build in (None, self.build)
        self.ctx.until("direct mode at the stand-in", there, 90)
        self.ctx.indexed()

    def view(self):
        self.ctx.ask(f"/camera?lat={GRANT_VIEW[0]}&lon={GRANT_VIEW[1]}&zoom=8", "POST")
        self.ctx.still()

    def log(self, clear=False):
        q = urllib.request.Request(f"http://127.0.0.1:{self.port}/_log" + ("/clear" if clear else ""), method="POST" if clear else "GET")
        with urllib.request.build_opener(urllib.request.ProxyHandler({})).open(q, timeout=10) as a:
            return json.loads(a.read())

    def asked(self):
        return grant_asked(self.log()["paths"], self.made.size)

    def untapped(self, seconds=GRANT_QUIET_S):
        """The requests for the area in a while in which nobody taps, the loop at rest at both ends of it: held up, it would ask for nothing either."""
        rests = lambda: loop_rests(self.ctx.ask("/areas/download").get("loop"))
        n = self.asked()["asked"]
        self.ctx.until("the loop at rest", rests, 120)
        time.sleep(seconds)
        self.ctx.until("the loop at rest after the while", rests, 60)
        return self.asked()["asked"] - n

    def settled(self, area):
        """The tap on [area] is over, with all that it brought: the loop at rest and nothing asked for, three looks long."""
        looks = []

        def over():
            d = self.ctx.ask("/areas/download")
            looks.append((loop_rests(d.get("loop")) and not tapped(d, area), self.asked()["asked"]))
            return len(looks) > 2 and all(r for r, _ in looks[-3:]) and len({n for _, n in looks[-3:]}) == 1
        self.ctx.until("the end of the tap", over, 600, 2.0)


def row_of(ctx, area):
    r = next((x for x in ctx.ask("/areas/rows").get("rows") or [] if x.get("id") == f"area:{area}"), None) or {}
    return {"state": r.get("state"), "detail": r.get("detail") or [], "actions": r.get("actions") or []}


def row_built(ctx, area):
    """The row's state once the routes over [area] are built: with all its tiles there it reads as "Building" for these seconds, not yet as saved."""
    return ctx.until("the end of the routes' build", lambda: (s := row_of(ctx, area)["state"]) != "Building" and (s or "no row"), 300)


def row_routes(ctx, area, timeout=120):
    """T583a: the row of [area] once it says that its routes are ready, else its last after [timeout] s: a download's end hands the area to
    the build worker, which looks every 2 s (DownloadWorker.WATCH_MS), and until then the row says "Routes: not built"."""
    end = time.time() + timeout
    while True:
        r = row_of(ctx, area)
        if "Routes: ready" in r["detail"] or time.time() >= end:
            return r
        time.sleep(1)


def on_phone(ctx):
    """The map tiles of every block, z/x/y."""
    return {"/".join(k.rsplit("/", 3)[1:])[:-4] for k in ctx.blocks() if k.endswith(".pbf")}


def continued(ctx, at, area):
    """Continue on [area]'s row until it reads as saved or a tap brings nothing, three times at most: what each tap asked the stand-in for."""
    out = {"taps": [], "roads": 0, "again": 0}
    while len(out["taps"]) < 3:
        have = on_phone(ctx)
        at.log(clear=True)
        ctx.ask(f"/areas/rows/action?id=area:{area}&action=Continue", "POST", 120)
        at.settled(area)
        got = at.asked()
        out["taps"].append(got["asked"])
        out["roads"] += got["roads"]
        out["again"] += len(got["tiles"] & have)
        out["state"] = row_built(ctx, area)
        if out["state"] == "Saved" or not got["asked"]:
            break
    return out


def area_rows(ctx):
    """The ids of the list's rows of areas; a country's roads, which come and go with an area, are none."""
    return sorted(x["id"] for x in ctx.ask("/areas/rows").get("rows") or [] if str(x.get("id")).startswith("area:") and not str(x.get("name")).startswith(ROADS_TITLE))


def pressed(ctx, at, area):
    """Update and Retry on [area]'s row, a whole one: some of its blocks are made older, then some that three runs failed to renew. What each
    press asked the stand-in for, and what the row says after it."""
    out = {}
    for action, fixture in (("Update", "older?blocks=2"), ("Retry", "cells?fail=2")):
        ctx.ask(f"/areas/fixture/{fixture}&id={area}", "POST", 120)
        offered = ctx.until(f"{action} on the row", lambda: (lambda a: action in a and a)(row_of(ctx, area)["actions"]), 60)
        at.log(clear=True)
        ctx.ask(f"/areas/rows/action?id=area:{area}&action={action}", "POST", 120)
        at.settled(area)
        out[action] = {"offered": offered, "asked": at.asked()["asked"], "state": row_built(ctx, area), "newer": (ctx.ask(f"/areas/{area}").get("standing") or {}).get("newer")}
    return out


def step_grant(ctx):
    """What one tap may ask the public vector source for: 3,000 map tiles and 50 MB, over a restart in the middle of it, then nothing without
    another tap, over a restart too; the next tap brings the rest alone. The source is a stand-in on this PC, and it is the one that counts.
    Its halves: once with small tiles, whose number ends the tap (`tiles`), once with large ones (`bytes`). The first area is a new one, whose
    tap brings its country's roads too, out of the same grant and after the area."""
    dev, r = ctx.dev, {"runs": {}}

    def capped(area):
        a = ctx.ask(f"/areas/{area}")
        return (a.get("autoResume") or {}).get("stopped") == "cap" and not tapped(ctx.ask("/areas/download"), area)

    def tap(area):
        ctx.ask(f"/areas/rows/action?id=area:{area}&action=Continue", "POST", 120)

    def half(what, bad):
        size, kill_at = GRANT_RUNS[what]
        ctx.clear()
        with StandIn(ctx, size) as at:
            shape = lambda m: f"around={GRANT_AT[0]},{GRANT_AT[1]}&radiusM={m}&minZoom=8&maxZoom=14&demMaxZoom=8&name=T573b%20{what}"
            wants = lambda m: ctx.ask("/areas/plan?" + shape(m), "POST", 120)["cap"]["fetchTiles"]
            low, high = 10_000, 90_000
            while high - low > 500:
                mid = (low + high) // 2
                low, high = (mid, high) if wants(mid) <= GRANT_WANTS else (low, mid)
            new = what == "tiles"
            x = r["runs"][what] = {"radiusM": low, "size": at.made.size, "wants": wants(low), "untapped": {}, "rows": {}}
            if new:
                area = ctx.ask("/areas/plan?" + shape(low), "POST", 120)["id"]
            else:
                area = ctx.ask("/areas/download?parts=before&state=partial&" + shape(low), "POST", 120)["id"]
                dev.restart()  # such a record is there at an app's start, when the loop looks at it: writing it wakes nothing
                at.ready()
                ctx.until("the row that waits for a tap", lambda: capped(area), 60)
            at.log(clear=True)
            x["untapped"]["before the first"] = at.untapped()
            if new:
                ctx.ask("/areas/download?" + shape(low), "POST", 120)
            else:
                tap(area)

            def going():
                n = at.asked()["asked"]
                if not n and capped(area):
                    raise RuntimeError(f"the tap brought nothing: {row_of(ctx, area)}")
                return n if n >= kill_at else None
            ctx.until("the first requests", going, 180, 0.1)
            dev.adb("shell", "am", "force-stop", fx.PACKAGE, timeout=30)
            x["atKill"] = at.asked()["asked"]
            dev.restart()
            at.ready()
            t0 = time.time()
            ctx.until("the end of the tap", lambda: capped(area), 600, 1.0)
            x["seconds"] = round(time.time() - t0, 1)
            x["untapped"]["after it"] = at.untapped()
            x["rows"]["after the tap"] = row_of(ctx, area)
            dev.restart()
            at.ready()
            x["untapped"]["after a restart"] = at.untapped(GRANT_RESTART_QUIET_S)
            x["rows"]["after a restart"] = row_of(ctx, area)
            got = at.asked()
            x.update({k: got[k] for k in ("asked", "bytes", "view", "roads")}, got=len(got["tiles"]), twice=got["asked"] - len(got["tiles"]))
            bad += grant_problems({what: x})
            if new:
                r["png"] = ctx.png("grant")
                roads = next((x["id"] for x in ctx.ask("/areas/roads").get("rows") or []), None)
                r["rest"] = {**continued(ctx, at, area), "roadsRow": row_of(ctx, roads)["state"]}
                bad += continue_problems(r["rest"], x["rows"]["after the tap"])
    bad = ctx.halves(r, {what: functools.partial(half, what) for what in GRANT_RUNS})
    ctx.clear()
    return {**r, "error": "; ".join(bad) or None, "ok": not bad}


def older_problems(r):
    """What an area that the last release saved in parts lost at the update, or said wrong."""
    out = []
    says = [s for s in r["says"] if s["state"] != "Part saved"]  # while the share is not counted yet
    shares = {share_of(s) for s in says}
    if len(shares) != 1 or not shares - {None, 0}:
        out.append(f"the row said {[s['state'] for s in r['says']]}, not one share")
    if r["says"] and "before" not in {s["move"] for s in says}:
        out.append("no share was read before the mover began")
    if any("Continue" not in s["actions"] for s in says):
        out.append(f"no Continue: {says}")
    for when in ("killed", "moved"):
        k = r[when]
        if k["lost"] or k["changed"]:
            out.append(f"{when}: {k['lost']} tiles gone, {k['changed']} with other bytes: {k['examples']}")
    if not r["killed"]["blocks"] or not r["killed"]["loose"] + r["killed"]["both"]:
        out.append(f"the kill was not in the middle: {r['killed']['blocks']} tiles in blocks, {r['killed']['loose']} loose")
    if any(any(a.values()) for a in r["asked"]):
        out.append(f"tiles asked for without a tap: {r['asked']}")
    if r["state"] != "Saved":
        out.append(f"after Continue the row says {r['state']!r}")
    return out


def step_parts_older(ctx):
    """An area that the last release (--old-apk) left with one of three parts saved, its tiles loose: after the update it reads as its share
    saved, the same before the mover has begun, while it works, over a kill in the middle of it and after it; every tile stays, nothing is
    asked for without a tap, and Continue brings the rest (`moved`). The release cut an area in parts for the public source alone: this
    area's tiles are the server's, and the record is given the parts in its file. The other half, `public`: an area that the release did save
    in parts, from a stand-in for that source ([older_public])."""
    if not ctx.old_apk:
        return {"skipped": "no --old-apk", "error": None, "ok": None}
    dev, mv = ctx.dev, Move(ctx)
    new = mv.installed()
    r = {"says": [], "asked": []}

    def moved(bad):
        def says(move):
            r["says"].append({"move": move, **{k: v for k, v in row_of(ctx, area).items() if k != "detail"}})
        ctx.clear()
        ctx.wipe()
        mv.install(ctx.old_apk)
        ctx.ready()
        ctx.still()  # what the map over the area shows is on the phone: else the update's map asks for it, and no tap did
        area = ctx.ask("/areas/download?parts=before&state=partial&" + ctx.query("A"), "POST", 120)["id"]
        ctx.ask(f"/areas/{area}/retry", "POST", 120)

        def job():
            d = ctx.ask("/areas/download")
            return d if d.get("id") == area else {}

        def going():
            d = job()
            if d.get("state") in ENDED:
                raise RuntimeError(f"the download ended before the stop: {d.get('state')} {d.get('error')}")
            return (d.get("fetched") or 0) >= 2 * STOP_AT
        ctx.until("tiles of the area", going, 180, 0.2)
        ctx.ask("/areas/download", "DELETE")
        ctx.until("the stop", lambda: job().get("state") in ENDED, 60)
        before = mv.disk()  # the app is stopped from here on
        put_parts(dev, area)
        mv.install(new)

        def counted():
            """The mover switched off as soon as there is one, and the row read from the first moment on until its share is known."""
            r["switch"] = dev.call("/blocks/move?on=0", "POST", 30)[0]  # 409 before the first screen
            says("at work" if mv.now().get("movedTiles") else "before")
            return r["switch"] == 200 and share_of(r["says"][-1]) is not None
        ctx.until("the share of the area after the update", counted, 120, 0.2)
        ctx.ask(f"/blocks/move?on=1&holdAfter={MOVE_HOLD}", "POST")
        r["held"] = {k: mv.hold().get(k) for k in ("done", "of", "movedTiles")}
        says("held")
        r["asked"].append(mv.used()[0])
        mv.kill()
        r["killed"] = mv.safe(before, "killed")
        dev.restart()
        ctx.ready()
        r["move"] = {k: mv.ended().get(k) for k in ("state", "why", "left", "movedTiles")}
        says("ended")
        r["asked"].append(mv.used()[0])
        r["moved"] = mv.safe(before, "moved")
        dev.restart()
        ctx.ready()
        says("the next start")
        ctx.ask(f"/areas/rows/action?id=area:{area}&action=Continue", "POST", 120)
        ctx.whole(area, "the rest of the area")
        r["state"] = row_built(ctx, area)
        bad += older_problems(r)

    def public(bad):
        if ctx.older:  # the other half ended before its update
            mv.install(new)
        ctx.clear()
        ctx.wipe()
        r["public"] = {"rows": {}}
        older_public(ctx, mv, new, r["public"])
        bad += public_problems(r["public"])

    try:
        bad = ctx.halves(r, {"moved": moved, "public": public})
    except TilesGone as e:
        return {**r, "error": str(e), "ok": False}
    finally:
        if not ctx.keep:
            mv.install(new)
            os.remove(new)
            ctx.ready()
    return {**r, "error": "; ".join(bad) or None, "ok": not bad}


def public_problems(r):
    """What the update did to an area that the last release saved the first part of from the public source."""
    out = []
    for when, row in r["rows"].items():
        if not share_of(row) or "Continue" not in row["actions"] or when == "moved" and capped_row(row) is None:  # the taps left, once its tiles are in blocks
            out.append(f"the row {when}: {row}")
    if len({share_of(row) for row in r["rows"].values()}) != 1:
        out.append(f"the row said {[row['state'] for row in r['rows'].values()]}, not one share")
    if r["untapped"]:
        out.append(f"{r['untapped']} requests without a tap")
    if r["lost"]:
        out.append(f"{r['lost']} tiles gone: {r['examples']}")
    if r["changed"]:
        out.append(f"{r['changed']} with other bytes: {r['examples']}")
    if not any(r["taps"]):
        out.append("Continue: no tile asked for")
    out += [f"Continue: one tap asked for {n} tiles" for n in r["taps"] if n > GRANT_TILES]
    if r["again"]:
        out.append(f"Continue: {r['again']} tiles asked for that were on the phone")
    if r["state"] != "Saved":
        out.append(f"Continue: the row says {r['state']!r} after it")
    for action, x in r["pressed"].items():
        if x["state"] != "Saved" or x["newer"] or not x["asked"]:
            out.append(f"{action}: {x}")
    if len({tuple(ids) for ids in r["list"].values()}) != 1 or len(r["list"]["before"]) != 1:  # T573c: a release's row may have an id that its area does not have
        out.append(f"the list's areas: {r['list']}")
    return out


def older_public(ctx, mv, new, r):
    """The release's own first part of an area over the cap, from the stand-in; then the update; all into [r]. The release does not keep the
    elevation's address over a start, so the update's first start is made offline, until the stand-in has both addresses again: nothing asks a
    public host."""
    mv.install(ctx.old_apk)
    ctx.ready()
    with StandIn(ctx, GRANT_RUNS["tiles"][0], older=True) as at:
        shape = lambda m: f"around={GRANT_AT[0]},{GRANT_AT[1]}&radiusM={m}&minZoom=8&maxZoom=14&demMaxZoom=8&name=T573b%20parts"
        wants = lambda m: ctx.ask("/areas/plan?" + shape(m), "POST", 120)["perRoute"]["osm"]["tiles"]
        low, high = 10_000, 90_000
        while high - low > 500:
            mid = (low + high) // 2
            low, high = (mid, high) if wants(mid) <= GRANT_WANTS else (low, mid)
        area = ctx.ask("/areas/download?parts=before&state=partial&" + shape(low), "POST", 120)["id"]
        ctx.ask(f"/areas/{area}/retry", "POST", 120)
        ctx.until("the first part's end", lambda: (lambda d: d.get("id") == area and d.get("state") in ENDED)(ctx.ask("/areas/download")), 900, 1.0)
        parts = ctx.ask(f"/areas/{area}").get("parts") or {}
        r.update(parts={k: parts.get(k) for k in ("count", "saved")}, asked=at.asked()["asked"])
        if parts.get("saved") != 1 or parts.get("started"):
            raise RuntimeError(f"the release did not save the first part alone: {parts} {ctx.ask('/areas/download').get('error')}")
        before = mv.disk()  # the app is stopped from here on
        fx.network(ctx.dev, False)
        try:
            mv.install(new)
            ctx.indexed()
            at.point()
            ctx.until("the row after the update", lambda: share_of(row_of(ctx, area)), 120)
            r["rows"]["offline"] = row_of(ctx, area)
        finally:
            fx.network(ctx.dev, True)
        at.log(clear=True)
        at.ready()
        r["rows"]["at the source"] = row_of(ctx, area)
        r["untapped"] = at.untapped(GRANT_RESTART_QUIET_S)
        mv.ended()
        r["rows"]["moved"] = row_of(ctx, area)
        kept_now = mv.safe(before, "public")
        r.update({k: kept_now[k] for k in ("lost", "changed", "examples")})
        ctx.dev.restart()
        at.ready()
        r["list"] = {"before": area_rows(ctx)}
        r.update(continued(ctx, at, area))
        r["list"]["after Continue"] = area_rows(ctx)
        r["pressed"] = pressed(ctx, at, area) if r["state"] == "Saved" else {}
        r["list"]["after Update and Retry"] = area_rows(ctx)


def with_parts(text, area):
    """The text of the list ([LIST]), the area whose record has the id [area] in it recorded as between two parts."""
    doc = json.loads(text)
    mine = [w for w in doc.get("wants") or [] if w.get("contentId") == area]
    if len(mine) != 1:
        raise RuntimeError(f"{len(mine)} areas {area} in {LIST}")
    got = mine[0].setdefault("progress", {})
    for k in ("cancelled", "error", "cursor", "autoResume"):
        got.pop(k, None)
    got.update(state="partial", parts=PART_OF)
    return json.dumps(doc, separators=(",", ":"))


def put_parts(dev, area):
    """[with_parts] in the phone's list, the app stopped. The files beside it (areas.json, areas2.json) are for older apps: no area is read from them."""
    code, out = dev.runas(f"base64 {LIST}", timeout=30)
    if code:
        raise RuntimeError(f"reading {LIST}: {out.strip()[-200:]}")
    text = with_parts(base64.b64decode("".join(out.split())).decode("utf-8"), area)
    code, out = dev.runas(f"echo {base64.b64encode(text.encode('utf-8')).decode()} | base64 -d > {LIST}", timeout=30)
    if code:
        raise RuntimeError(f"writing {LIST}: {out.strip()[-200:]}")


ROADS_TITLE = "Roads for long routes"  # OfflineMapList: a country's row
HALF_DELAY_S = 0.6  # before each tile's answer: a whole circle then takes about two minutes, and what is left of W after its Cancel over 15 s
HALF_AT_WORK_S = 15  # an unfinished area's blocks are looked through every 5 s (WholeBlocks.EVERY_MS)
HALF_REPLANS = 3  # the download's end, the area's routes, the route's own pieces: each at most once
HALF_QUIET_S = 20  # and none for this long after the last
HALF_REST_S = 60  # what changed is looked for in the search shards this long after the last look (PlaceSearch.RECHECK_MS)
HALF_WHOLE, HALF_LEFT = "330/722", "331/722"  # the halves of circle W: the one under the map comes first and is what the Cancel waits for
HALF_W = (HALF_WHOLE, HALF_LEFT, "330/721", "331/721")  # with the slivers of its northern edge
HALF_HIKE, HALF_NAME = ((46.7365, -121.8563), (46.7336, -121.8384)), "Tumtum Peak"  # Kautz Creek to Twin Firs, and a place: in HALF_WHOLE alone
HALF_WAY = ((46.7684, -121.7313), (46.8105, -121.7270))  # Reflection Lakes and north, in circle E, over 331/722 and 331/721
HALF_EAST = (46.75, -121.63)  # over the eastern edge of circle E: with the map there, 331/721 comes last


def half_problems(r):
    """What an area gave, and what was built for it, while it was not finished; then what its end brought (tools/test_areas_part.py)."""
    out, h, way = [], r["half"], r["way"]
    if HALF_WHOLE not in h["whole"] or HALF_LEFT in h["whole"]:
        out.append(f"the Cancel was not in the middle: the whole map blocks are {h['whole']}")
    if h["row"]["state"] in (None, "Saved") or any(d.startswith("Routes:") for d in h["row"]["detail"]):
        out.append(f"the row after the Cancel: {h['row']}")
    if not h["route"]["distanceM"] or h["route"]["server"]:
        out.append(f"no route over its whole blocks: {h['route']['error'] or h['route']['message']!r}, by the server: {h['route']['server']}")
    elif not h["route"]["built"]:
        out.append("the route built no piece: they were there before anyone wanted them")
    if h["found"] != HALF_NAME:
        out.append(f"{HALF_NAME}, in a whole block of it, is not the first hit of its name but {h['found']}")
    for what, w in r["work"].items():
        if w["seconds"] < HALF_AT_WORK_S:
            out.append(f"{what}: over in {w['seconds']} s: it proves nothing about what a download starts")
        if w["runs"] > 2 + w["seconds"] / HALF_REST_S:  # its end has one of its own
            out.append(f"{what}: {w['runs']} runs over the search shards in {w['seconds']} s")
        if w["builds"]:
            out.append(f"{what}: the area's routes were built {w['builds']} times before it was finished")
    # T578b answers early on the roads near the ends, and plans once more for each build that the answer waited for.
    waits = [w["for"] for w in way["waits"]]
    if not 1 <= len(waits) <= HALF_REPLANS or len(set(waits)) != len(waits):
        out.append(f"a route over ground that a download brought was planned again {len(waits)} times at its end, after {waits}")
    if way["quietS"] < HALF_QUIET_S:
        out.append(f"that route was looked at for {way['quietS']} s after its last plan, not {HALF_QUIET_S}")
    gone = [s for s in way["shown"] if s[1] != "route" or not s[2] or (way["distanceM"] and abs(s[2] - way["distanceM"]) > 1)]
    if gone or not way["shown"]:
        out.append(f"that route did not stay on the card as it was: {gone[:4]}")
    if not way["distanceM"] or not way["again"] or abs(way["distanceM"] - way["again"]) > 1:
        out.append(f"that route is then {way['distanceM']} m long, and asked anew {way['again']} m")
    out += [f"circle {n}: its routes were built {b} times once it was finished" for n, b in r["builds"].items() if b > 1]
    out += [f"circle {n}: its routes are not ready at the end: {x['detail']}" for n, x in r["rows"].items() if "Routes: ready" not in x["detail"]]
    return out


class Slow:
    """The pinned server behind a port of this PC that lets each tile wait, so that a download can be met at work. The phone's server while it is open."""

    def __init__(self, ctx, delay_s):
        self.ctx, self.back, self.delay_s = ctx, ctx.server, delay_s
        slow, back = self, ctx.server.replace("10.0.2.2", "127.0.0.1")

        class Handler(http.server.BaseHTTPRequestHandler):
            protocol_version = "HTTP/1.1"

            def log_message(self, *_):
                pass

            def go(self):
                body = self.rfile.read(int(self.headers.get("Content-Length") or 0))
                if re.match(r"/(osm|dem)/\d+/", self.path):
                    time.sleep(slow.delay_s)
                status, data, headers = self.answer(body)
                try:
                    self.send_response(status)
                    for k, v in headers.items():
                        self.send_header(k, v)
                    self.send_header("Content-Length", str(len(data)))
                    self.end_headers()
                    self.wfile.write(data)
                except OSError:
                    self.close_connection = True  # the phone went away
            do_GET = do_POST = go

            def answer(self, body):
                return standin.passed_on(back, self.command, self.path, body, self.headers)

        class Server(http.server.ThreadingHTTPServer):
            daemon_threads, request_queue_size = True, 128
        self.server = Server(("127.0.0.1", 0), Handler)

    def __enter__(self):
        threading.Thread(target=self.server.serve_forever, daemon=True).start()
        try:
            self.ctx.server = f"http://10.0.2.2:{self.server.server_address[1]}"
            pin_server(self.ctx, self.ctx.server)
            self.ctx.ready()
        except BaseException:
            self.__exit__()
            raise
        return self

    def __exit__(self, *_):
        self.ctx.server = self.back
        try:
            attach(self.ctx.dev)
            pin_server(self.ctx, self.back)
        finally:
            self.server.shutdown()
            self.server.server_close()


class Gave(Slow):
    """The pinned server behind a port of this PC that keeps the names of the tiles it handed out since [begin]."""

    def __init__(self, ctx):
        super().__init__(ctx, 0)
        self.given, self.lock = [], threading.Lock()
        front = self

        class Handler(self.server.RequestHandlerClass):
            def answer(self, body):
                status, data, headers = super().answer(body)
                t = re.match(r"/((?:osm|dem)/\d+/\d+/\d+)", self.path)
                if t and status == 200:
                    with front.lock:
                        front.given.append(t[1])
                return status, data, headers
        self.server.RequestHandlerClass = Handler

    def begin(self):
        with self.lock:
            self.given = []

    def tiles(self):
        with self.lock:
            return list(self.given)


def built_early(log, name):
    """How often a build of circle [name]'s own routes began between its last tap and its download's end, by the app's log."""
    rest = log.rpartition(f"area T571 {name}: asked for by the user")[2]
    return re.split(rf"area T571 {name}: (?:done|cancelled)", rest)[0].count(f"routes for T571 {name}: build started")


def built(log, name):
    """How often circle [name]'s own routes were made to the end with a piece built, or brought by a server that had it ready: a look that
    finds every piece there makes none. A build that a route's own pieces go before starts again where it stopped."""
    return len(re.findall(rf"routes for T571 {name}: \d+ pieces, [^\n]*; (?:built [1-9]|[^\n]*from the server [1-9])", log))


def step_unfinished(ctx):
    """An area whose download was cancelled in the middle is used by its whole blocks: a route builds the pieces it wants there, and a place is
    found. While a download runs, nothing is built for its area and the search shards are not gone through each time a block comes in; a route
    over ground that it still brings is planned again at its end, once for each build the answer waited for, and stays on the card. The area's own routes are built once, when it is finished."""
    ctx.clear()
    find, r = Search(ctx), {"work": {}, "builds": {}}
    began = ctx.dev.shell("date +%s", timeout=30)[1].strip()

    def log():  # T620: from this step's start on: a step before it may have built the routes of a circle of the same name
        code, out = ctx.dev.adb("logcat", "-d", "-T", f"{began}.000", "-s", "DystopoRouting:I", "DystopoLoop:I", timeout=60)
        if code:
            raise RuntimeError(f"reading the log: exit {code} {out.strip()[-200:]}")
        return out

    def at_work(name, over, do=lambda: None):
        """What is built and looked through from circle [name]'s tap until [over], a user searching all the while."""
        was, t0 = find.index()["shards"]["runs"], time.time()
        ctx.ask(f"/areas/{ids[name]}/retry", "POST", 120)
        do()

        def going():
            find.hits(SHARDS_NAMES[name])
            return over()
        got = ctx.until(f"the download of circle {name}", going, 600, 0.3)
        return got, {"seconds": round(time.time() - t0, 1), "runs": find.index()["shards"]["runs"] - was, "builds": built_early(log(), name)}

    def whole(b):
        """Whether map block [b] is saved with the heights over it that a road is given: what makes it whole for a route and a search."""
        x, y = map(int, b.split("/"))
        keys = [(f"osm/11/{b}", 14)] + [(f"dem/13/{4 * x + i}/{4 * y + j}", 13) for i in range(4) for j in range(4)]
        return all(any((c.get("depth") or 0) >= d for c in ctx.ask(f"/blocks?key={k}")["copies"]) for k, d in keys)

    def ended(name):
        d = ctx.ask("/areas/download")
        return d if d.get("id") == ids[name] and d.get("state") in ENDED and not tapped(d, ids[name]) else None

    def unfinished(name):
        """Circle [name] on the phone with nothing fetched. One that is there without a cancel is begun by the loop itself at the next end of a run."""
        ids[name] = ctx.ask("/areas/download?parts=before&state=partial&" + ctx.query(name), "POST", 120)["id"]

    with Slow(ctx, HALF_DELAY_S):
        ids, stop, look = {}, threading.Event(), None
        unfinished("W")
        u = OnUse(ctx, ids)
        try:
            u.fresh()  # the reset alone leaves an unfinished area's pieces, which an earlier step may have built of the same tiles
            ctx.ask(f"/camera?lat={HALF_HIKE[0][0]}&lon={HALF_HIKE[0][1]}&zoom=13", "POST")
            ctx.still()
            _, r["work"]["to the Cancel"] = at_work("W", lambda: whole(HALF_WHOLE))
            ctx.ask("/areas/download", "DELETE")
            ctx.until("the Cancel", lambda: ctx.ask(f"/areas/{ids['W']}").get("state") == "cancelled", 60)
            time.sleep(HALF_AT_WORK_S)
            h = r["half"] = {"whole": [b for b in HALF_W if whole(b)]}
            h["row"] = row_of(ctx, ids["W"])
            h["route"] = u.hike(ends=HALF_HIKE)
            find.ran("the shards of the whole blocks")
            h["found"] = ((find.listed(HALF_NAME) or [{}])[0]).get("name")
            h["png"] = ctx.window("unfinished-route")
            ctx.ask("/route/clear", "POST")

            ctx.ask(f"/camera?lat={HALF_EAST[0]}&lon={HALF_EAST[1]}&zoom=13", "POST")
            ctx.still()
            unfinished("E")
            planned = len(u.waits())

            def on_the_way():
                nonlocal look
                ctx.until("circle E at work", lambda: (lambda x: x.get("id") == ids["E"] and (x.get("done") or 0) > 20)(ctx.ask("/areas/download")), 120, 0.2)
                r["way"] = {"first": u.hike(ends=HALF_WAY), "shown": []}
                look = threading.Thread(target=u.shown, args=(r["way"]["shown"], stop))
                look.start()
            _, r["work"]["circle E"] = at_work("E", lambda: ended("E"), on_the_way)
            r["way"]["after"] = u.after(r["way"]["first"])
            r["way"]["waits"], last = u.waits()[planned:], time.time()
            while len(r["way"]["waits"]) <= HALF_REPLANS and time.time() - last < HALF_QUIET_S:
                time.sleep(2)
                now = u.waits()[planned:]
                if len(now) != len(r["way"]["waits"]):
                    r["way"]["waits"], last = now, time.time()
            r["way"]["quietS"] = round(time.time() - last, 1)
            stop.set()
            look.join(60)
            r["way"]["distanceM"] = ((ctx.ask("/route?wait=0") or {}).get("route") or {}).get("distanceM")
            r["way"]["png"] = ctx.window("unfinished-way")
            ctx.ask("/route/clear", "POST")
            r["way"]["again"] = u.hike(ends=HALF_WAY)["distanceM"]
            ctx.ask("/route/clear", "POST")

            _, r["work"]["to the end"] = at_work("W", lambda: ended("W"))
            u.idle("the routes of both circles")
            r["rows"] = {n: row_routes(ctx, i) for n, i in ids.items()}
            r["builds"] = {n: built(log(), n) for n in ids}
        finally:
            stop.set()
            ctx.ask("/route/clear", "POST")
            ctx.clear()
    bad = half_problems(r)
    return {**r, "error": "; ".join(bad) or None, "ok": not bad}
# end T573b


# T573c
ASKS_LINE = "46.853,-121.80;46.853,-121.90"  # from inside circle A to the west of it, over the public Rainier
ASKS_BESIDE = "46.750,-121.812;46.786,-121.735"  # Longmire to Paradise, south of the circle and of the corridor
ASKS_PEAKS = ((46.853, -121.76), (46.853, -121.60))  # two sky views whose discs overlap
ASKS_PEAKS_KM = 10
ASKS_CUT_AT = 20  # tiles of a download that is stopped in the middle
ASKS_ROADS_LEAST = 300  # tiles of the country whose roads are cut (the United States have 331): fewer may all be here before the cancel comes
PEAK_TILE = re.compile(r"/peaks(@[^/]+)?/\d+/\d+/\d+\.pbf$")  # OnlinePeaks.ROUTE


def trips_problems(r):
    """What the app's own asks got wrong with two trips on one line, the reads ahead of a navigation, and a trip deleted while its corridor came."""
    out = []
    t = r["trips"]
    if not t["brought"]:
        out.append("trips: the first brought no tile")
    if t["asks"] != [2, 1]:
        out.append(f"trips: {t['asks'][0]} trips ask for the corridor with both there, {t['asks'][1]} with one deleted")
    if t["corridors"] != 1:
        out.append(f"trips: {t['corridors']} corridors for two trips on one line")
    out += [f"trips: {n} tiles more or fewer in blocks {when}" for when, n in t["changed"].items() if n]
    for what, x in r["ahead"].items():
        if not x["segments"] or x["failed"]:
            out.append(f"ahead, {what}: {x['segments']} segments, {x['failed']} tiles failed")
        if x["changed"]:
            out.append(f"ahead, {what}: {x['changed']} tiles more or fewer in blocks")
        if x["wants"]:
            out.append(f"ahead, {what}: {x['wants']} areas more or fewer")
    c = r["cut"]
    if not c["fetched"]:
        out.append("cut: the corridor was not under way when its trip was deleted")
    if c["corridors"]:
        out.append(f"cut: {c['corridors']} corridors left of a trip deleted while its corridor came")
    if c["changed"]:
        out.append(f"cut: {c['changed']} tiles more or fewer in blocks after a trip was deleted while its corridor came")
    if r["depth"]["corridor"] < r["depth"]["read"]:
        out.append(f"ahead, saved: the line is saved to z{r['depth']['corridor']} and read ahead to z{r['depth']['read']}: it proves nothing of a line that is saved")
    elif r["ahead"]["saved"]["fetched"]:
        out.append(f"ahead, saved: {r['ahead']['saved']['fetched']} tiles asked for on a line that is saved")
    if not r["ahead"]["beside"]["fetched"]:
        out.append("ahead, beside: nothing asked for on a line that is not saved")
    return out


def peaks_problems(r):
    """The same of two sky views' names."""
    out, k = [], r["peaks"]
    if not k["first"] or not k["second"]:
        out.append(f"peaks: the reads kept {k['first']} and {k['second']} tiles")
    if not k["freed"] or k["lost"]:
        out.append(f"peaks: the first's Remove freed {k['freed']} tiles and took {k['lost']} that the second holds")
    if k["over"]:
        out.append(f"peaks: {k['over']} tiles left of the first's after its Remove that the second does not hold")
    if k["left"]:
        out.append(f"peaks: {k['left']} tiles left after both were removed")
    if k["changed"]:
        out.append(f"peaks: {k['changed']} tiles more or fewer in blocks")
    return out


def roads_problems(r):
    """The same of a country's roads."""
    out, d = [], r["roads"]
    for what in ("part", "whole"):
        x = d[what]
        if not x["brought"]:
            out.append(f"roads by Get, {what}: nothing was brought")
        if not x["listed"] or x["lost"]:
            out.append(f"roads by Get, {what}: with the last area removed the row is {'there' if x['listed'] else 'gone'} and {x['lost']} of its tiles are")
    if not d["whole"]["isWhole"]:
        out.append("roads by Get, whole: the row was not whole before the area went")
    if d["left"]:
        out.append(f"roads by Get: {d['left']} tiles left after the row's Remove")
    x = d["came"]
    if not x["brought"]:
        out.append("roads that came with an area: nothing was brought")
    if x["listed"] or x["left"]:
        out.append(f"roads that came with an area: the row is {'there' if x['listed'] else 'gone'} with the last area, {x['left']} of its tiles left")
    return out


def roads_to_cut(offers):
    """The country of [offers] with the most tiles; an error where its download would be over before it can be cut."""
    o = max(offers, key=lambda o: o["tiles"], default=None)
    if not o or o["tiles"] < ASKS_ROADS_LEAST:
        raise RuntimeError(f"no country with {ASKS_ROADS_LEAST} tiles of roads is offered for the circle: {offers}")
    return o["country"]


def step_asks(ctx):
    """What the app asks for by itself, each kind made and ended (ADR 0089 item 7), beside a circle the user has: its end frees what no other
    ask wants, and nothing else. Two trips on one line share a corridor, and one deleted while its corridor comes leaves nothing; a navigation
    reads ahead what is not on the phone, outside the blocks; two sky views overlap, the second keeping only what the first does not; a country's roads asked for by Get stay
    when its last area goes, a part of them too, until their own Remove, and a part of those that came with an area goes with it."""
    r, trips, made = {}, [], []
    apart = lambda a, b: len(less(a, b)) + len(less(b, a))
    names = lambda: {k: v for k, v in ctx.store().items() if PEAK_TILE.search(k)}
    wants = lambda: {w["id"]: w for w in ctx.ask("/wants")["wants"]}

    def trip(name, line):
        t = ctx.ask(f"/routes?points={line}&mode=crow&name={name}&wait=60000", "POST", 120)["id"]
        trips.append(t)
        made.append(t)
        return t

    def keep(t):
        """Keep offline on the trip's card: its corridor, at the default width."""
        ctx.ask(f"/routes/{t}/corridor?keep=1&wait=300000", "POST", 330)
        return corridors()

    def corridors():
        """This step's trips' areas once their thread is done and the loop rests. The corridors stay off (setup): other trips on the phone get none."""
        def settled():
            c = [x for x in ctx.ask("/areas/trips?wait=60000", "POST", 90)["corridors"] if set(x["tripIds"]) & set(made)]
            return c or [None] if loop_rests(ctx.ask("/areas/download").get("loop")) and all(x["state"] == "done" for x in c) else None
        return [x for x in ctx.until("the trips' corridors", settled, 600, 1.0) if x]

    def end(t):
        ctx.ask(f"/routes/{t}", "DELETE", 120)
        trips.remove(t)
        return corridors()

    def asked_by(area):
        return sorted(a.get("tripId") or "" for w in wants().values() if w.get("recordId") == area for a in w["asks"] if a.get("reason") == "trip")

    def ahead(t, at):
        """A navigation along the trip [t] from [at], until the next three kilometres are read."""
        blocks, was = ctx.blocks(), set(wants())
        ctx.ask(f"/location?lat={at[0]}&lon={at[1]}&accuracy=5", "POST")
        ctx.ask(f"/nav/start?route={t}", "POST")
        try:
            polls = ctx.ask("/areas/prefetch")["polls"]

            def read():
                a = ctx.ask("/areas/prefetch")
                return a if a["navigating"] and a["segments"] and a["polls"] >= polls + 2 else None
            a = ctx.until("the reads ahead", read, 180, 1.0)["segments"]
        finally:
            ctx.ask("/nav/stop", "POST")
        ctx.until("the end of the reads ahead", lambda: not ctx.ask("/areas/prefetch")["navigating"], 60)
        n = lambda k: sum(s[k] for s in a)
        return {"segments": len(a), **{k: n(k) for k in ("tiles", "fetched", "alreadyCached", "inPacks", "failed", "bytes")},
                "changed": apart(blocks, ctx.blocks()), "wants": len(was ^ set(wants()))}

    def under_way(its, what):
        """How many tiles the download of area [its]() has brought, some and not all; 0: it was over before it was seen at work."""
        def read():
            d = ctx.ask("/areas/download")  # a country's roads that come with an area stand beside its job
            of = its()
            d = next((j for j in (d, d.get("roadsRow") or {}) if of and j.get("id") == of), None)
            if d is None:
                return None
            return [0] if d.get("state") in ENDED else [d["fetched"]] if (d.get("fetched") or 0) >= ASKS_CUT_AT else None
        return ctx.until(f"{what} at work", read, 600, 0.05)[0]

    def cut_roads(row):
        """The download of the roads row [row] cancelled in the middle; its tiles that are here."""
        n = under_way(lambda: row, "the country's roads")
        ctx.ask("/areas/download", "DELETE")
        ctx.until("the roads' stop", lambda: loop_rests(ctx.ask("/areas/download").get("loop")), 120)
        its = less(ctx.blocks(), alone)
        a = next((a for a in ctx.tile_areas() if a["id"] == row), {})
        if not n or not its or a.get("state") == "done":
            raise RuntimeError(f"the country's roads were not cut in the middle: {n} fetched, {len(its)} here, {a.get('state')}")
        return its

    def without_area(a, its, row):
        """The last area [a] removed: what is left of the roads row [row] that had [its] tiles."""
        ctx.ask(f"/areas/{a}", "DELETE", 300)
        after = ctx.blocks()
        return {"brought": len(its), "lost": len(less(its, after)), "listed": any(x["id"] == row for x in ctx.tile_areas())}, len(after)

    def the_trips(bad):
        nonlocal alone
        # A corridor kept by a tap brings the country's roads as any area of the user's does, and they stay with the circle: here before it.
        row = ctx.ask(f"/areas/roads/get?country={roads_to_cut(ctx.ask('/areas/roads')['offers'])}", "POST", 120)["id"]
        ctx.whole(row, "the country's roads")
        alone = ctx.blocks()
        beside_a = lambda: next({k: a.get(k) for k in ("blocksOnly", "byBlocks")} for a in ctx.tile_areas() if a["name"] == "T571 A")
        try:
            one = trip("T573c%20one", ASKS_LINE)
            c = keep(one)
            if len(c) != 1:
                raise RuntimeError(f"the first trip has {len(c)} corridors: {ctx.ask('/areas/trips').get('notes')}")
            area, with_one = c[0]["id"], ctx.blocks()
            r["depth"] = {"corridor": next(a["zooms"][1] for a in ctx.tile_areas() if a["id"] == area), "read": ctx.ask("/areas/prefetch")["zooms"][1]}
            two = trip("T573c%20two", ASKS_LINE)
            c = keep(two)
            x = r["trips"] = {"brought": len(less(with_one, alone)), "corridors": len(c), "asks": [len(asked_by(area))], "changed": {"with the second": apart(with_one, ctx.blocks())}}
            r["ahead"] = {"saved": ahead(two, ASKS_LINE.split(";")[0].split(","))}
            end(one)
            x["asks"].append(len(asked_by(area)))
            x["changed"]["with the first deleted"] = apart(with_one, ctx.blocks())
            x["circle"] = beside_a()
            end(two)
            x["changed"]["with both deleted"] = apart(alone, ctx.blocks())
            beside = trip("T573c%20beside", ASKS_BESIDE)
            r["ahead"]["beside"] = ahead(beside, ASKS_BESIDE.split(";")[0].split(","))
            ctx.ask(f"/routes/{beside}/corridor?keep=1", "POST", 120)
            n = under_way(lambda: next((x["id"] for x in ctx.ask("/areas/trips")["corridors"] if beside in x["tripIds"]), None), "the corridor of the trip beside")
            circle = beside_a()
            r["cut"] = {"fetched": n, "circle": circle, "corridors": len(end(beside))}
            r["cut"]["changed"] = apart(alone, ctx.blocks())
        finally:
            for t in list(trips):
                ctx.ask(f"/routes/{t}", "DELETE", 120)
            ctx.ask(f"/areas/{row}", "DELETE", 300)
        bad += trips_problems(r)

    def the_peaks(bad):
        nonlocal alone
        alone = ctx.blocks()
        kept, rows = [], []

        def remove(i, what):
            """Remove on the row; it is gone once its tiles are."""
            row_of = lambda: next((x["id"] for x in ctx.ask("/areas/rows")["rows"] if x.get("recordId") == rows[i]["area"]), None)
            ctx.ask(f"/areas/rows/action?id={urllib.parse.quote(row_of())}&action=Remove", "POST", 120)
            ctx.until(f"the {what}'s Remove", lambda: not row_of(), 60)
            return names()
        try:
            for lat, lon in ASKS_PEAKS:
                on = (ctx.ask(f"/viewshed?lat={lat}&lon={lon}&km={ASKS_PEAKS_KM}", "POST", 300).get("result") or {}).get("peakOnline") or {}
                ctx.ask("/viewshed/close", "POST")
                if not on.get("area"):
                    raise RuntimeError(f"no names kept: {json.dumps(on)[:300]}")
                rows.append(on)
                kept.append(names())
            shared = rows[1]["keptTiles"] - len(less(kept[1], kept[0]))
            first = remove(0, "first")
            over = len(first) - rows[1]["keptTiles"]
            r["peaks"] = {"first": len(kept[0]), "second": rows[1]["keptTiles"], "shared": shared, "freed": len(less(kept[1], first)), "lost": max(0, -over), "over": max(0, over)}
            remove(1, "second")
            r["peaks"].update(left=len(names()), changed=apart(alone, ctx.blocks()))
        finally:
            here = {a["id"] for a in ctx.tile_areas()}
            for on in rows:
                if on["area"] in here:
                    ctx.ask(f"/areas/{on['area']}", "DELETE", 300)
        bad += peaks_problems(r)

    def the_roads(bad):
        nonlocal alone
        circle = ctx.only("A")["A"]
        alone = ctx.blocks()
        offer = roads_to_cut(ctx.ask("/areas/roads")["offers"])
        row = ctx.ask(f"/areas/roads/get?country={offer}", "POST", 120)["id"]
        d = r["roads"] = {"part": without_area(circle, cut_roads(row), row)[0]}
        ctx.ask(f"/areas/{row}/retry", "POST", 120)
        ctx.whole(row, "the country's roads")
        circle = ctx.download("A")[0]
        a = ctx.ask(f"/areas/{row}")
        whole = a.get("state") == "done" and (a.get("coverage") or {}).get("share") == 1.0
        d["whole"] = {**without_area(circle, less(ctx.blocks(), alone), row)[0], "isWhole": whole}
        ctx.ask(f"/areas/{row}", "DELETE", 300)
        d["left"] = len(ctx.blocks())
        circle = ctx.ask("/areas/download?" + ctx.query("A"), "POST", 120)["download"]["id"]  # as its sheet's Download: the country's roads come with it
        x, left = without_area(circle, cut_roads(row), row)
        d["came"] = {"brought": x["brought"], "listed": x["listed"], "left": left}
        bad += roads_problems(r)

    alone = {}
    ctx.only("A")
    bad = ctx.halves(r, {"trips": the_trips, "peaks": the_peaks, "roads": the_roads})
    return {**r, "error": "; ".join(bad) or None, "ok": not bad}
# end T573c

# T625
OLD_SIZE = 2_000  # the bytes of a map tile: the taps go by the tiles, 85 of a z11 square
OLD_SQUARES, OLD_WIDER = (6, 5), 13  # the z11 squares, east by north, whose tiles are made old in one tap; how many north once widened: two taps, and three with the old ones
OLD_AT, OLD_VIEW = (46.55, -121.70), (46.55, -121.70, 5.9)  # the middle of its southern side, south of the public Rainier; the camera that has the wider one above the card
OLD_SAID = re.compile(r"so it takes about (\d+) taps\. ")


def old_problems(o):
    """An area of the public source whose map tiles are only old by age, widened, and then updated ([edit_old])."""
    bad, shown = [], o["shown"]
    if not o["aged"] or not o["newer"]["before"]:
        bad.append(f"{o['aged']} blocks made old, and {o['newer']['before']} are")
    if not o["said"] or o["said"] < 2 or taps_for(shown["downloadMapTiles"] + o["held"], o["size"]) <= o["said"]:
        bad.append(f"{o['said']} taps said for {shown['downloadMapTiles']} tiles beside {o['held']}: it proves nothing about the old ones")
    if shown["renewsTiles"] or shown["renewsLine"]:
        bad.append(f"the card says {shown['renewsLine']!r}, {shown['renewsTiles']} tiles")
    if len(o["taps"]) != o["said"]:
        bad.append(f"{o['said']} taps said and {len(o['taps'])} used: {o['taps']}")
    if o["again"]:
        bad.append(f"{o['again']} tiles asked for that were on the phone")
    if o["state"] != "Update available" or not o["newer"]["after"]:
        bad.append(f"after them the row says {o['state']!r}, and {o['newer']['after']} blocks are old")
    u = o["update"]
    if u["lacks"] or u["newer"] or u["state"] != "Saved":
        bad.append(f"the update: {json.dumps(u)}")
    return ["old tiles: " + b for b in bad]


def squares_ring(at, east, north):
    """A rectangle's corners (lat, lon) inside the outer ones of [east] by [north] z11 squares, the southernmost row through [at], which is in the middle
    from west to east: north-west, north-east, south-east, south-west."""
    n = 1 << 11
    x = math.floor((at[1] + 180) / 360 * n) - east // 2
    y = math.floor((1 - math.asinh(math.tan(math.radians(at[0]))) / math.pi) / 2 * n)
    p = lambda px, py: (round(math.degrees(math.atan(math.sinh(math.pi * (1 - 2 * py / n)))), 6), round(px / n * 360 - 180, 6))
    west, far, top, foot = x + 0.3, x + east - 0.3, y - north + 1.3, y + 0.7
    return [p(west, top), p(far, top), p(far, foot), p(west, foot)]


def edit_old(ctx, frames):
    """T625: a rectangle around the public Rainier from the stand-in of the public source, whose map tiles are then made old; they have no version. Its
    northern corners dragged on, it asks for the new ground alone, in as many taps as the card said, Save and Continue; Update then asks for the old ones."""
    newer = lambda area: ctx.ask(f"/areas/cells?id={urllib.parse.quote(area)}", timeout=120)["standing"]["newer"]
    act = lambda area, action: ctx.ask(f"/areas/rows/action?id=area:{area}&action={urllib.parse.quote(action)}", "POST", 120)
    ctx.clear()
    with StandIn(ctx, OLD_SIZE) as at:
        ring = ";".join("%s,%s" % p for p in squares_ring(OLD_AT, *OLD_SQUARES))
        q = f"ring={urllib.parse.quote(ring)}&minZoom=8&maxZoom=14&demMaxZoom=8&name=T625%20old"  # the stand-in has no elevation to give
        area = ctx.ask("/areas/download?parts=before&made=1&state=partial&" + q, "POST", 120)["id"]
        ctx.ask(f"/areas/{area}/retry", "POST", 120)
        ctx.whole(area, "the area whose tiles get old")
        row_built(ctx, area)
        aged = ctx.ask(f"/areas/fixture/older?id={urllib.parse.quote(area)}&blocks=1000&version=none", "POST", 300)["blocks"]
        o = {"size": at.made.size, "aged": len(aged), "newer": {"before": newer(area)}}
        act(area, "Edit shape")
        j = ctx.ask("/areas/picker?wait=60000", timeout=120)
        had = on_phone(ctx)
        o["held"] = len(had)
        ctx.ask(f"/camera?lat={OLD_VIEW[0]}&lon={OLD_VIEW[1]}&zoom={OLD_VIEW[2]}", "POST")
        ctx.still()
        corners = j["drawing"]["ring"]
        top = squares_ring(OLD_AT, OLD_SQUARES[0], OLD_WIDER)[:2]
        for i in sorted(range(len(corners)), key=lambda i: -corners[i][0])[:2]:
            to = min(top, key=lambda p: abs(p[1] - corners[i][1]))
            j = ctx.ask(f"/areas/draw/touch?op=drag&index={i}&to={to[0]},{to[1]}&wait=60000", "POST", 120)
        ctx.still()
        frames.append(ctx.window("edit-old-widened"))
        said = OLD_SAID.search(j["tapsLine"] or "")
        o.update(said=int(said[1]) if said else None, tapsLine=j["tapsLine"], shown={k: j["editing"].get(k) for k in ("downloadTiles", "downloadMapTiles", "downloadBytes", "renewsTiles", "renewsLine")})
        at.log(clear=True)
        area = ctx.ask("/areas/picker/download", "POST", 600)["id"]
        at.settled(area)
        got = at.asked()
        o.update(taps=[got["asked"]], again=len(got["tiles"] & had), rowBetween=row_of(ctx, area), state=row_built(ctx, area))
        ctx.ask(f"/areas/ui?show=true&detail=area:{area}", "POST")
        time.sleep(1.5)
        frames.append(ctx.window("edit-old-continue"))
        while "Continue" in row_of(ctx, area)["actions"] and len(o["taps"]) < 5:  # not [continued]: with its old tiles the finished row never says "Saved"
            have = on_phone(ctx)
            at.log(clear=True)
            act(area, "Continue")
            at.settled(area)
            got = at.asked()
            o.update(taps=o["taps"] + [got["asked"]], again=o["again"] + len(got["tiles"] & have), state=row_built(ctx, area))
        time.sleep(1.5)
        frames.append(ctx.window("edit-old-saved"))
        ctx.ask("/packs/ui?show=false", "POST")
        o["newer"]["after"] = newer(area)
        o["row"] = row_of(ctx, area)
        at.log(clear=True)
        act(area, "Update")
        at.settled(area)
        # the blocks made old: z11 with the zooms under it, and the overview's single tiles
        old = {"/".join(k.split("/")[1:]) for k in aged}

        def was_aged(t):
            z, x, y = map(int, t.split("/"))
            d = max(z - 11, 0)
            return f"{z - d}/{x >> d}/{y >> d}" in old
        asked = at.asked()["tiles"]
        o["update"] = {"asked": len(asked), "lacks": len([t for t in had if was_aged(t) and t not in asked]), "newer": newer(area), "state": row_built(ctx, area), "actions": row_of(ctx, area)["actions"]}
    ctx.clear()
    return o
# end T625

# T575
EDIT_OFF = 0.10  # how far the line shown before Save may be from what came and went
# T619: circles of 5 km, widened to twice their size: where, and how far the bytes shown may be from those that come. Mount Rainier; the North Slope plain; and
# Bonneville, whose circle holds salt flats and widens into the hills beside them, which its own tiles cannot tell (BONNEVILLE).
EDIT_AT = {"steep": (46.853, -121.76, 0.20), "flat": (69.95, -149.20, 0.20), "hills beside": (40.75, -113.87, 0.25)}
EDIT_RENEWS = "hills beside"  # this one while the source has a newer map
GUARD_PAD = 150_000  # bytes more in each elevation tile of the ground beyond, as if it were far steeper: what comes is then over three times what was shown
GUARD_DELAY_S = 0.6  # each tile's wait: the budget is looked at once a second
# What the budget has more than what is shown needs: from Save on the area's size counts the loose tiles too that the map screen fetched on the new
# ground (Areas.countBytes), 0.3 and 2.8 MB in two runs, though the blocks still bring them.
GUARD_ROOM_MB = 8
GUARD_WAITS_S = 8  # that it does not go on by itself
GUARD_OVER = 15_000_000  # bytes past the budget at most: what comes in a second, and the blocks under way
GUARD_SAYS = re.compile(r"This area is about [\d.,]+ [kMG]B; [\d.,]+ [kMG]B of your [\d.,]+ [kMG]B offline budget is in use\. ")
EDIT_TRIP_SAYS = "This area follows a trip. Change the trip's route or its width instead."


def block_ring(at, x0, y0, x1, y1):
    """A polygon in the z11 square that holds [at] (lat, lon), its sides in shares of that square: `lat,lon;...` from the north-west, clockwise."""
    n = 1 << 11
    lat, lon = at
    x = math.floor((lon + 180) / 360 * n)
    y = math.floor((1 - math.asinh(math.tan(math.radians(lat))) / math.pi) / 2 * n)
    p = lambda fx, fy: "{:.6f},{:.6f}".format(math.degrees(math.atan(math.sinh(math.pi * (1 - 2 * (y + fy) / n)))), (x + fx) / n * 360 - 180)
    return ";".join((p(x0, y0), p(x1, y0), p(x1, y1), p(x0, y1)))


def server_tiles(server, fetch=None):
    """How many vector and elevation tiles [server] (as the phone names it) has answered since it started, by its own `GET /stats`
    (`count` by source; the live server calls it `tiles`)."""
    status, body, err = (fetch or fetched)(server.replace("//10.0.2.2:", "//127.0.0.1:") + "/stats")
    if status != 200:
        raise RuntimeError(f"GET /stats of the server: {err or f'HTTP {status}'}")
    tiles = json.loads(body)["tiles"]
    return sum(t["count"] if "count" in t else t["tiles"] for route in ("osm", "dem") for t in (tiles.get(route) or {}).values())


def padded(png, name, n):
    """[png] with [n] bytes more, in a text chunk of its own before its end; [name]: no two are the same."""
    text = b"tEXt" + b"T619\0" + name.encode().ljust(n - 17, b".")
    return png[:-12] + struct.pack(">I", len(text) - 4) + text + struct.pack(">I", zlib.crc32(text)) + png[-12:]


class FlatMap(Slow):
    """T619: the pinned server behind a port of this PC, whose map tiles outside its archive of Mount Rainier are made ones: nothing is built or fetched for them.
    [renew]: from now on it has a newer version of the map, with other tiles. [asked]: the tiles that it was asked for, by route. [pad]: so many bytes more
    in each elevation tile from z13 on, which draws as before."""

    def __init__(self, ctx):
        super().__init__(ctx, 0)
        self.made, self.version, self.asked, self.pad = standin.Made(6000), None, {"osm": 0, "dem": 0}, 0
        front, lock = self, threading.Lock()

        class Handler(self.server.RequestHandlerClass):
            def answer(self, body):
                if self.path.startswith("/blocks"):
                    return 404, b"not found", {"Content-Type": "text/plain"}  # T583b: the server behind lists its own tiles, not the made ones
                m = re.match(r"/(osm|dem)/(\d+)/(\d+)/(\d+)", self.path)
                if m:
                    with lock:
                        front.asked[m[1]] += 1
                    z, x, y = (int(v) for v in m.groups()[1:])
                    if m[1] == "osm" and z >= 8 and not -122.2 < (x + 0.5) / (1 << z) * 360 - 180 < -121.2:
                        one = front.made.plain.replace(b"x" * 24, f"{z}/{x}/{y}".ljust(24).encode(), 1)  # each another: a block keeps equal tiles once
                        return 200, gzip.compress(one), {"Content-Type": "application/x-protobuf", "Content-Encoding": "gzip"}
                    if m[1] == "dem" and z <= 9 and (y + 0.5) / (1 << z) < 0.29:  # over the North Slope these few take a source that is often out of reach
                        self.path = "/dem/%d/%d/%d.png" % (z, *(int(v * (1 << z)) for v in (0.1837, 0.3759)))  # Bonneville's do as well
                status, data, headers = super().answer(body)
                if front.pad and m and m[1] == "dem" and int(m[2]) >= 13 and status == 200:
                    data = padded(data, self.path, front.pad)
                if front.version and status == 200 and self.path.split("?")[0] == "/version":
                    data = json.dumps({**json.loads(data), "osm": front.version}).encode()
                if front.version and m and m[1] == "osm":  # a tile's header names its version too, and the app goes by the last it heard
                    headers = {**{k: v for k, v in headers.items() if k.lower() != "x-dystopo-version"}, "X-Dystopo-Version": front.version}
                return status, data, headers
        self.server.RequestHandlerClass = Handler

    def renew(self):
        self.made, self.version = standin.Made(6400), "20990101_000000_pt.00000000"


def sizes_problems(name, x):
    """T619: what Edit shape said of the area [name], widened to twice its size, against what came, and what its finished row says of its size."""
    bad, shown = [], x["shown"]
    if not x["cameBytes"] or abs(shown["downloadBytes"] - x["cameBytes"]) > EDIT_AT[name][2] * x["cameBytes"]:
        bad.append(f"{name}: {shown['downloadBytes']} bytes shown and {x['cameBytes']} came")
    # What the map on the screen had fetched before comes from the phone; what it fetches between the count and Save is shown all the same.
    if not 0 <= shown["downloadTiles"] - x["fetched"] <= MAP_OWN or not 0 <= x["cameMap"] - shown["downloadMapTiles"] <= x["came"] - shown["downloadTiles"] <= MAP_OWN:
        bad.append(f"{name}: {shown['downloadTiles']} tiles shown, {shown['downloadMapTiles']} of the map, {x['fetched']} fetched, and {x['came']} came, {x['cameMap']} of the map")
    if shown["renewsTiles"] != x["renewed"] or x["renewed"] != x["wants"] and (not x["wants"] or not x["renewed"]):
        bad.append(f"{name}: {shown['renewsTiles']} tiles said to replace older ones, and {x['renewed']} did")
    if (shown["renewsLine"] or "") != (f"Includes {x['renewed']:,} tiles that replace older ones on this phone." if x["renewed"] else ""):
        bad.append(f"{name}: the card says {shown['renewsLine']!r} of {x['renewed']} tiles that replace older ones")
    for when in ("rowBefore", "rowAfter"):
        if not re.fullmatch(r"[\d.]+ [kMG]B downloaded \u00b7 100% on this phone", x[when] or ""):
            bad.append(f"{name}: the finished row says {x[when]!r}")
    return bad


def edit_sizes(ctx, frames, r):
    """T619: the circles of [EDIT_AT], each widened to twice its size; [EDIT_RENEWS] while the source has a newer map, whose tiles come again. Then, into [r], [edit_guard]."""
    out = {}

    def size_line(area):
        row = next(x for x in ctx.ask("/areas/rows")["rows"] if x.get("recordId") == area)
        return row["id"], next((d for d in row["detail"] if " downloaded" in d), None)

    with FlatMap(ctx) as front:
        for name, (lat, lon, _) in EDIT_AT.items():
            ctx.clear()
            q = f"around={lat},{lon}&radiusM=5000&detail=full&name=T619%20{urllib.parse.quote(name)}"
            area = ctx.ask("/areas/download?parts=before&made=1&state=partial&" + q, "POST", 120)["id"]
            ctx.ask(f"/areas/{area}/retry", "POST", 120)
            ctx.whole(area, f"the {name} area")
            row, before = size_line(area)
            ctx.ask("/areas/ui?show=true&detail=" + urllib.parse.quote(row), "POST")
            time.sleep(1.5)
            frames.append(ctx.window(f"edit-sizes-{name.split()[0]}-row"))
            ctx.ask("/packs/ui?show=false", "POST")
            if name == EDIT_RENEWS:
                front.renew()
                ctx.dev.restart()
                ctx.ready()
                ctx.until("the newer map known", lambda: "osm" in (ctx.ask(f"/areas/cells?id={area}", timeout=120).get("olderThanSource") or []), 120)
            ctx.ask(f"/areas/rows/action?id={urllib.parse.quote(row)}&action={urllib.parse.quote('Edit shape')}", "POST", 120)
            ctx.ask("/areas/picker?wait=60000", timeout=120)
            frames.append(ctx.window(f"edit-sizes-{name.split()[0]}-opened"))
            j = ctx.ask("/areas/picker?radiusM=7100&wait=60000", "POST", 120)
            time.sleep(2)  # the new circle drawn
            frames.append(ctx.window(f"edit-sizes-{name.split()[0]}-widened"))
            had, asked = ctx.blocks(), dict(front.asked)
            s = ctx.ask("/areas/picker/download", "POST", 600)
            job = ctx.whole(s["id"], f"the {name} area, widened")
            has = ctx.blocks()
            tile = lambda k: re.sub(r"@[^/]*", "", k)
            came, old = less(has, had), {tile(k) for k in had}
            again = [k for k in came if tile(k) in old]
            out[name] = {"shown": {**{k: j["editing"].get(k) for k in ("downloadTiles", "downloadMapTiles", "downloadBytes", "freesBytes", "renewsTiles", "renewsLine")}, "line": j["fetchLine"]},
                         "came": len(came), "cameMap": sum(k.endswith(".pbf") for k in came), "cameBytes": sum(v[0] for v in came.values()), "renewed": len(again), "fetched": job.get("fetched"),
                         "wants": 0 if name != EDIT_RENEWS else sum(1 for k in had if k.endswith(".pbf")), "asked": {k: front.asked[k] - asked[k] for k in asked}, "rowBefore": before, "rowAfter": size_line(s["id"])[1]}
        r["guard"] = edit_guard(ctx, front, frames)
    return out


def guard_problems(g):
    """T619: a widening whose ground beyond is steeper than was shown, with a budget between the two ([edit_guard])."""
    bad, stop = [], g["stopped"]
    if g["shownFits"] is not True or not g["whole"]["bytes"] - g["before"] > g["budget"] - g["before"] > g["shown"]:
        bad.append(f"the budget of {g['budget']} bytes does not lie between what was shown ({g['shown']}, saved {g['shownFits']}) and what came ({g['whole']['bytes'] - g['before']})")
    if stop["state"] != "partial" or not GUARD_SAYS.match(stop["error"] or ""):
        bad.append(f"the pass ended as {stop['state']}: {stop['error']!r}")
    if not 0 < stop["over"] <= GUARD_OVER:
        bad.append(f"it ended {stop['over']} bytes past the budget")
    if not 0 < stop["came"] < g["whole"]["came"] or stop["came"] < stop["fetched"]:
        bad.append(f"{stop['fetched']} tiles fetched before it ended, {stop['came']} kept of {g['whole']['came']}")
    for name in ("waited", "restarted", "retried"):
        x = g[name]
        if x["came"] or x["lost"] or x["asked"] > MAP_OWN or x["state"] != "partial" or not GUARD_SAYS.match(x["error"] or ""):
            bad.append(f"{name}: {json.dumps(x)[:300]}")
    w = g["whole"]
    if w["state"] != "done" or w["error"] or w["lost"] or w["asked"] > w["came"] - stop["came"] + MAP_OWN:
        bad.append(f"with a larger budget: {json.dumps(w)[:300]}")
    return ["the budget: " + b for b in bad]


def edit_guard(ctx, front, frames):
    """T619: Bonneville's circle widened once more, over ground made steeper than its own tiles say, with a budget that what is shown fits and what comes does
    not. The pass ends at the budget and keeps what came; it does not go on by itself, nor after a restart, nor by Retry; with a larger budget it is finished."""
    lat, lon, _ = EDIT_AT[EDIT_RENEWS]
    mb, old = 1 << 20, ctx.ask("/settings")["pinnedCacheMb"]
    in_use = lambda: ctx.ask("/areas/rows")["budget"]["inUseBytes"]

    def settled():
        """The bytes in use once they stay the same for 5 s: after a clear the app fetches the world's overview again, which counts too."""
        last = [None, 0.0]

        def read():
            n = in_use()
            if n != last[0]:
                last[:] = [n, time.time()]
            return n if time.time() - last[1] >= 5 else None
        return ctx.until("the budget's use at rest", read, 180, 1.0)
    ctx.clear()
    area = ctx.ask(f"/areas/download?parts=before&made=1&state=partial&around={lat},{lon}&radiusM=5000&detail=full&name=T619%20budget", "POST", 120)["id"]
    ctx.ask(f"/areas/{area}/retry", "POST", 120)
    ctx.whole(area, "the area before the budget")
    row = lambda: next(x for x in ctx.ask("/areas/rows")["rows"] if x.get("recordId") == area)
    ctx.ask(f"/areas/rows/action?id={urllib.parse.quote(row()['id'])}&action={urllib.parse.quote('Edit shape')}", "POST", 120)
    ctx.ask("/areas/picker?wait=60000", timeout=120)
    j = ctx.ask("/areas/picker?radiusM=7100&wait=60000", "POST", 120)
    before, shown, had = settled(), j["editing"]["downloadBytes"] - j["editing"]["freesBytes"], ctx.blocks()
    budget = math.ceil((before + shown) / mb) + GUARD_ROOM_MB
    g = {"before": before, "shown": shown, "budget": budget * mb}
    asked = [sum(front.asked.values())]

    def now(since):
        """How it stands at rest, against the tiles [since]."""
        ctx.until("the loop at rest", lambda: at_rest(ctx.ask("/areas/download")), 60)
        has, rec = ctx.blocks(), next(a for a in ctx.tile_areas() if a["id"] == area)
        asked.append(sum(front.asked.values()))
        return {"state": rec["state"], "error": rec.get("error"), "came": len(less(has, since)), "lost": len(less(since, has)), "asked": asked[-1] - asked[-2]}, has
    try:
        front.pad, front.delay_s = GUARD_PAD, GUARD_DELAY_S
        ctx.ask(f"/settings?pinnedCacheMb={budget}", "POST")
        s = ctx.ask("/areas/picker/download", "POST", 600)
        area, g["shownFits"] = s["id"], s.get("started")
        if not g["shownFits"]:
            raise RuntimeError(f"what is shown does not fit the budget made for it: {json.dumps(g)}, {json.dumps(s)[:600]}")
        job = ctx.ended(area, "the pass that the budget ends", 600)
        stop, has = now(had)
        g["stopped"] = {**stop, "fetched": job.get("fetched"), "over": in_use() - budget * mb}
        ctx.ask("/areas/ui?show=true&detail=" + urllib.parse.quote(row()["id"]), "POST")
        time.sleep(1.5)
        frames.append(ctx.window("edit-guard-row"))
        g["row"] = {k: row().get(k) for k in ("state", "stateLine", "detail", "actions")}
        ctx.ask("/packs/ui?show=false", "POST")
        time.sleep(GUARD_WAITS_S)
        g["waited"], _ = now(has)
        ctx.dev.restart()
        ctx.ready()
        time.sleep(GUARD_WAITS_S)
        g["restarted"], _ = now(has)
        st, x, err = ctx.dev.call(f"/areas/{area}/retry", "POST", 120)
        time.sleep(3)
        g["retried"] = {**now(has)[0], "status": st, "answer": err or json.dumps(x)[:200]}
        front.delay_s = 0
        ctx.ask(f"/settings?pinnedCacheMb={old}", "POST")
        ctx.until("the area whole", lambda: next(a for a in ctx.tile_areas() if a["id"] == area)["state"] == "done", 600)
        x, _ = now(had)
        g["whole"] = {**x, "bytes": in_use()}
        g["rowAfter"] = {k: row().get(k) for k in ("state", "stateLine", "detail", "actions")}
    finally:
        front.pad = front.delay_s = 0
        ctx.ask(f"/settings?pinnedCacheMb={old}", "POST")
    return g


def edit_shape_problems(r):
    """What the edits of step edit-shape did wrong: the line shown before Save (typical bytes for what comes, the files' own for what goes) against the tiles
    in the blocks before and after, the bytes that Storage counts (`stored`) and the tiles that the server answered (`served`; the map on screen may ask for some)."""
    bad = []
    off = lambda a, b: abs(a - b) > EDIT_OFF * abs(b)
    grown, shrunk, less_ = r["grown"], r["shrunk"], r["less"]
    if not grown["came"] or not grown["shown"]["downloadTiles"]:
        bad.append("grown: nothing came")
    elif abs(grown["came"] - grown["shown"]["downloadTiles"]) > EDIT_OFF * grown["came"]:
        bad.append(f"grown: {grown['shown']['downloadTiles']} tiles shown and {grown['came']} came")
    if off(grown["shown"]["downloadBytes"], grown["cameBytes"]):
        bad.append(f"grown: {grown['shown']['downloadBytes']} bytes shown and {grown['cameBytes']} came")
    if off(grown["stored"], grown["cameBytes"] - grown["freedBytes"]):
        bad.append(f"grown: Storage counts {grown['stored']} bytes more, and {grown['cameBytes']} came")
    if grown["served"] < grown["fetched"] or grown["served"] > (1 + EDIT_OFF) * grown["came"] + MAP_OWN:
        bad.append(f"grown: the server answered {grown['served']} tiles for {grown['came']} new ones")
    if grown["lost"] or grown["fetched"] > grown["came"]:
        bad.append(f"grown: {grown['lost']} tiles of the old ground lost, {grown['fetched']} tiles fetched for {grown['came']} new ones")
    for name, d in (("shrunk", shrunk), ("less", less_)):
        if not d["freedBytes"]:
            bad.append(f"{name}: nothing freed")
        elif abs(d["freedBytes"] - d["shown"]["freesBytes"]) > EDIT_OFF * d["freedBytes"]:
            bad.append(f"{name}: {d['shown']['freesBytes']} bytes shown and {d['freedBytes']} freed")
        if d["freedBytes"] and off(-d["stored"], d["freedBytes"]):
            bad.append(f"{name}: Storage counts {-d['stored']} bytes fewer, and {d['freedBytes']} were freed")
        if d["came"] or d["shown"]["downloadTiles"]:
            bad.append(f"{name}: {d['came']} tiles came")
        if d["served"] > MAP_OWN:
            bad.append(f"{name}: the server answered {d['served']} tiles")
    if shrunk["changed"]:
        bad.append(f"shrunk: {shrunk['changed']} tiles more or fewer than before it was grown")
    if less_["shallow"]:
        bad.append(f"less: {less_['shallow']} tiles gone that Less detail keeps")
    u = r["undone"]
    if u["changed"] or u["canSave"] or u["blocks"] or not u["same"]:
        bad.append(f"undone: {json.dumps(u)}")
    if r["refused"].get("why") != EDIT_TRIP_SAYS:
        bad.append(f"refused: {json.dumps(r['refused'])[:200]}")
    for name, x in r["sizes"].items():
        bad += sizes_problems(name, x)
    return bad + (guard_problems(r["guard"]) if "guard" in r else []) + (old_problems(r["old"]) if "old" in r else [])


def step_edit_shape(ctx):
    """T575: an area at Mount Rainier edited as its row's Edit shape does: a corner taken into the next square by the card's point controls and
    back again, then Less detail, each saved and compared with the line shown before; an edit undone; a trip's corridor refused. T619: then
    the sizes shown of a steep and a flat area that are widened ([edit_sizes]), and one that the budget stops ([edit_guard]). T625: one whose
    tiles are only old by age ([edit_old]). Outside Mount Rainier the map
    tiles are made ones, all of one size ([FlatMap]): the North Slope and Bonneville test the price of the elevation, and of the map only the count."""
    r = {"frames": []}
    ctx.only()
    q = "ring=" + urllib.parse.quote(block_ring(CIRCLES["A"], 0.45, 0.3, 0.8, 0.7)) + "&detail=medium&name=" + urllib.parse.quote("T575 area")
    area = ctx.ask("/areas/download?parts=before&made=1&state=partial&" + q, "POST", 120)["id"]
    ctx.ask(f"/areas/{area}/retry", "POST", 120)
    ctx.whole(area, "the area to edit")
    first = ctx.blocks()

    def opened():
        """The row's Edit shape, as a tap; the card once it has counted."""
        row = next(x["id"] for x in ctx.ask("/areas/rows")["rows"] if x.get("recordId") == area)
        ctx.ask(f"/areas/rows/action?id={urllib.parse.quote(row)}&action={urllib.parse.quote('Edit shape')}", "POST", 120)
        return ctx.ask("/areas/picker?wait=60000", timeout=120)

    def corner(side, over):
        """The north-east corner, wherever the record's ring has it, in steps to [side] until its longitude is [over]; the card once it has counted."""
        j = ctx.ask("/areas/draw/point?go=next", "POST")
        ring = j["drawing"]["ring"]
        ne = max(range(len(ring)), key=lambda i: sum(ring[i]))
        while j["drawing"]["point"] != ne + 1:
            j = ctx.ask("/areas/draw/point?go=next", "POST")
        for _ in range(80):
            if over(j["drawing"]["ring"][ne][1]):
                return ctx.ask("/areas/picker?wait=60000", timeout=120)
            j = ctx.ask(f"/areas/draw/point?go={side}", "POST")
        raise RuntimeError(f"80 steps {side} did not take the corner over: {j['drawing']['pointLine']}")

    def storage():
        """The bytes of the areas' blocks as Settings › Storage has them."""
        s = ctx.ask("/storage", timeout=120)["stores"]["pinned"]
        return s["blocksBytes"] + s["stagedBytes"]

    def saved(j, name):
        """Save, and the download it starts: what the card showed, what came and what went, by the phone's own count and the server's."""
        nonlocal area
        r["frames"].append(ctx.window(name))
        before, shown = ctx.blocks(), {**j["editing"], "line": j["fetchLine"]}
        stored, served = storage(), server_tiles(ctx.server)
        s = ctx.ask("/areas/picker/download", "POST", 600)
        area = s["id"]
        fetched = (ctx.whole(area, "the edited area").get("fetched") or 0) if s.get("started") else 0
        after = ctx.blocks()
        gone = less(before, after)
        return {"shown": {k: shown.get(k) for k in ("line", "downloadTiles", "downloadBytes", "freesBytes", "heldSquares")}, "came": len(less(after, before)), "fetched": fetched, "lost": len(gone),
                "cameBytes": sum(v[0] for v in less(after, before).values()), "freedBytes": sum(v[0] for v in gone.values()),
                "stored": storage() - stored, "served": server_tiles(ctx.server) - served}, before, after

    j = opened()
    east = max(p[1] for p in j["drawing"]["ring"])
    edge = math.floor((CIRCLES["A"][1] + 180) / 360 * 2048 + 1) / 2048 * 360 - 180  # where the next square begins
    j = corner("east", lambda lon: lon > edge + 0.03)
    r["grown"], _, _ = saved(j, "edit-shape-grow")

    opened()
    j = corner("west", lambda lon: lon <= east + 0.01)
    r["shrunk"], _, after = saved(j, "edit-shape-shrink")
    r["shrunk"]["changed"] = len(less(first, after)) + len(less(after, first))

    j = opened()
    j = ctx.ask("/areas/picker?detail=less&wait=60000", "POST", 120)
    r["less"], before, after = saved(j, "edit-shape-less")
    r["less"]["shallow"] = sum(1 for k in less(before, after) if int(k.rsplit("/", 3)[1]) <= 13)

    before = ctx.blocks()
    opened()
    ctx.ask("/areas/draw/point?go=next", "POST")
    ctx.ask("/areas/draw/point?go=north", "POST")
    j = ctx.ask("/areas/draw/undo?wait=60000", "POST", 120)
    r["frames"].append(ctx.window("edit-shape-undone"))
    r["undone"] = {"changed": j["editing"]["changed"], "canSave": j["canDownload"], "line": j["fetchLine"]}
    ctx.ask("/areas/picker/cancel", "POST")
    r["undone"].update(blocks=len(less(before, ctx.blocks())), same=any(a["id"] == area for a in ctx.tile_areas()))

    line = ctx.ask("/areas/download?parts=before&state=partial&bufferM=500&detail=less&name=T575%20line&line=46.78,-121.74;46.80,-121.72", "POST", 120)["id"]
    try:
        row = next(x["id"] for x in ctx.ask("/areas/rows")["rows"] if x.get("recordId") == line)
        ctx.ask("/areas/ui?show=true&detail=" + urllib.parse.quote(row), "POST")
        st, j, err = ctx.dev.call(f"/areas/rows/action?id={urllib.parse.quote(row)}&action={urllib.parse.quote('Edit shape')}", "POST", 60)
        r["refused"] = {"status": st, "why": (j or {}).get("error") or err}
        time.sleep(1.5)
        r["frames"].append(ctx.window("edit-shape-refused"))
    finally:
        ctx.ask(f"/areas/{line}", "DELETE", 120)
        ctx.ask("/packs/ui?show=false", "POST")
    r["sizes"] = edit_sizes(ctx, r["frames"], r)
    r["old"] = edit_old(ctx, r["frames"])  # T625
    bad = edit_shape_problems(r)
    return {**r, "error": "; ".join(bad) or None, "ok": not bad}
# end T575


# T576
LIST_SAYS = {  # as= of the fixture: what the closed row says of an area a download that ended so left
    "full": r"Stopped: the phone is full", "network": r"Paused: the network stopped answering", "closed": r"Paused at \d\d?%|Not finished",
    "failing": r"Stopped: it kept failing", "budget": r"Stopped: over the storage budget", "nosource": r"Stopped: no map source",
    "cap": r"(\d\d?% saved|Not finished), Continue for more", "raise": r"Map ready, detail not added", "done": None,
}
LIST_DOWNLOAD = re.compile(r"(Waiting|Downloading(: \d\d?%)?)$")
LIST_HELD_BACK = 3
LIST_CUT_BYTES = 0.002  # a block cut shorter is written anew, its index a few bytes shorter


def list_problems(r):
    """What the rows, the question of Remove and Storage's line said that was not so."""
    bad = []
    for name, want in LIST_SAYS.items():
        got = r["states"].get(name, "not asked")
        if got != want if want is None or got is None else not re.fullmatch(want, got):
            bad.append(f"{name}: the row says {got!r}")
    odd = [s for s in r["downloading"] if s and not LIST_DOWNLOAD.match(s)]
    if not any("%" in s for s in r["downloading"] if s) or odd:
        bad.append(f"a download under way: {r['downloading']}")
    if list(r["mark"].values()) != [True] * 3:
        bad.append(f"an area made by this app is not in blocks alone: {json.dumps(r['mark'])}")
    h = r["heldBack"]
    if h["line"] != f"{h['blocks']} place{'s' if h['blocks'] != 1 else ''} could not be fetched" or h["blocks"] < 1 or not h["squares"]:
        bad.append(f"held back: {json.dumps(h)}")
    if r["older"]["madeInBlocks"] or r["older"]["lost"]:
        bad.append(f"beside an area of an older app: {json.dumps(r['older'])}")
    if not r["own"]["tiles"] or r["own"]["tiles"] != r["own"]["asked"]:
        bad.append(f"the neighbour's own tiles are not known, so none of them can be missed: {json.dumps(r['own'])}")
    for what in ("beside", "alone", "older"):
        x = r["removed"][what]
        if x["unreadable"] or not x["frees"] or abs(x["frees"] - x["freed"]) > LIST_CUT_BYTES * x["freed"]:
            bad.append(f"Remove, {what}: {x['frees']} bytes said and {x['freed']} freed")
        if abs(x["frees"] - x["storage"]) > LIST_CUT_BYTES * x["freed"]:
            bad.append(f"Remove, {what}: {x['frees']} bytes said and Storage has {x['storage']} less")
        if x["neighbourLost"]:
            bad.append(f"Remove, {what}: {x['neighbourLost']} tiles of another area lost")
    if not r["removed"]["beside"]["shared"]:
        bad.append("Remove, beside: nothing stays for the other area")
    u = r["unused"]
    if not u["counted"] or u["counted"] != u["freed"] or u["left"] or u["neighbourLost"]:
        bad.append(f"maps no saved area uses: {json.dumps(u)}")
    return bad


def counted_together(figure, count, tries=10, pause=1.0):
    """[figure] and the [count] of the files of one moment: the same count before it and after. The map view may still fetch a tile, which then goes with
    the area and was in no figure asked before it came."""
    before = count()
    for _ in range(tries):
        f, now = figure(), count()
        if now == before:
            return f, now
        before = now
        time.sleep(pause)
    raise RuntimeError(f"the tiles on the phone did not rest over {tries} counts")


def went(before, after, server, given):
    """T636: what a removal freed between two counts of step_list_states' on_disk. The map view fetches a loose tile that it draws anew as soon as it is
    deleted: one that [server] has [given] since the removal began (`Gave`) was not on the phone then, so its bytes, back by now, were freed.
    One that is still there and was not given was never deleted, and is not; nor is a copy from another server, which lies in a folder of its own."""
    given, folder = set(given), server.split("//")[1].replace(":", "_")

    def name(k):
        m = re.search(rf"/{re.escape(folder)}/(osm|dem)(?:@[^/]*)?/(\d+/\d+/\d+)\.\w+$", k)
        return m and f"{m[1]}/{m[2]}"
    again = [n for k, n in after["loose"].items() if name(k) in given]
    return {**{to: before[k] - (after[k] - sum(again)) for to, k in (("freed", "files"), ("storage", "storage"))}, "again": len(again)}


def step_list_states(ctx):
    with Gave(ctx) as front:
        return list_states(ctx, front)


def list_states(ctx, front):
    """T576: what Offline maps and Storage say, against the phone: the closed row's line for each way a download ends, planted; a new area in
    blocks alone whatever a view left loose beside it; blocks that could not be fetched, on the row and on the map; the figure of Remove against what went, beside another area and alone; maps no saved area uses."""
    r = {"frames": [], "states": {}, "downloading": [], "removed": {}}
    ctx.only()

    def rows():
        return {x.get("recordId"): x for x in ctx.ask("/areas/rows", timeout=120)["rows"] if x.get("recordId")}

    def put(name, x0, x1, made="&made=1", south=0):
        """An area in the square of circle A, its sides at the shares [x0] and [x1] of it, or [south] squares south of it, downloaded; what its row said meanwhile. [made] empty: as an older app recorded it."""
        q = "ring=" + urllib.parse.quote(block_ring(CIRCLES["A"], x0, south + 0.3, x1, south + 0.7)) + "&detail=medium&name=" + urllib.parse.quote(name)
        area = ctx.ask(f"/areas/download?parts=before{made}&state=partial&" + q, "POST", 120)["id"]
        ctx.ask(f"/areas/{area}/retry", "POST", 120)
        said = set()

        def over():
            d = ctx.ask("/areas/download")
            row = rows().get(area) or {}
            again = ctx.ask("/areas/download")
            if d.get("state") not in ENDED and again.get("state") not in ENDED and d.get("id") == again.get("id") == area:
                said.add(row.get("stateLine"))
            return d.get("id") == area and d.get("state") in ENDED
        ctx.until(f"the download of {name}", over, 900, 0.3)
        ctx.whole(area, name)
        r["downloading"] = sorted(set(r["downloading"]) | {s for s in said if s})
        return area

    def on_disk():
        """The bytes of every tile and block file, as the phone's own count of its files has them, and Storage's."""
        b = ctx.ask("/blocks", timeout=120)
        s = ctx.ask("/storage", timeout=120)
        loose = {k: v[0] for k, v in ctx.store().items()}
        return {"files": sum(b[k]["bytes"] for k in ("osm", "dem", "staged")) + sum(loose.values()), "loose": loose, "storage": sum(s["stores"][k]["bytes"] for k in ("pinned", "online"))}

    def removed(area, stays, name):
        """The question on the row, a frame of it, the Remove, and what went; [stays]: the tiles in blocks that another area keeps."""
        ctx.still()
        ctx.ask("/packs/ui?show=true", "POST")
        ctx.ask(f"/areas/ui?remove={area}", "POST")
        time.sleep(2.0)
        r["frames"].append(ctx.window(name))
        f, before = counted_together(lambda: ctx.ask(f"/areas/{area}/remove", timeout=120), on_disk)
        front.begin()
        ctx.ask(f"/areas/{area}", "DELETE", 300)
        lost = less(stays, ctx.blocks())  # by the tiles and at once: a count of them is made good by a tile that the map view fetches anew
        after = counted_together(lambda: None, on_disk)[1]
        return {**{k: f.get(k) for k in ("frees", "shared", "beside", "ofFile", "unreadable", "line")}, **went(before, after, ctx.server, front.tiles()), "neighbourLost": len(lost)}

    b = put("T576 east", 0.45, 0.85)  # its margin stays in this square, so that all of the far one is its own
    own = ctx.blocks()  # it alone is there: the tiles that it asks for
    r["own"] = {"tiles": len(own), "asked": (ctx.stands(b) or {}).get("tiles")}
    a = put("T576 west", 0.05, 0.55)
    marked = lambda: ctx.ask(f"/blocks?area={b}", timeout=120)["area"]["blocksOnly"]
    r["mark"] = {"made": marked()}  # the map lay over it meanwhile, and left tiles loose beside its blocks
    for zoom in range(8, 15):
        ctx.look(zoom)
        ctx.still()
    r["mark"]["looked around"] = marked()
    ctx.ask(f"/areas/{b}/retry", "POST", 120)
    ctx.whole(b, "the update after a look around")
    r["mark"]["updated"] = marked()
    ctx.ask("/packs/ui?show=true", "POST")
    for name in LIST_SAYS:
        ctx.ask(f"/areas/fixture/state?id={a}&as={name}", "POST", 120)
        row = rows()[a]  # counted
        r["states"][name] = row.get("stateLine")
        ctx.until(f"the sheet to say {name}", lambda: (ctx.ask("/areas/opens")["openings"][-1]["said"].get("area:" + a) or [None])[-1] == (row.get("stateLine") or row["state"]), 60)  # T618: it draws the rows before their count
        time.sleep(1.0)
        r["frames"].append(ctx.window("list-" + name))

    got = ctx.ask(f"/areas/fixture/cells?id={a}&fail={LIST_HELD_BACK}", "POST", 120)
    ctx.ask("/areas/ui?detail=area:" + a, "POST")
    time.sleep(2.0)
    r["frames"].append(ctx.window("list-held-back"))
    r["heldBack"] = {"blocks": len(got.get("blocks") or []), "line": rows()[a].get("stateLine"), "squares": (ctx.areas().get("outline") or {}).get("heldSquares")}
    ctx.ask(f"/areas/{a}/retry", "POST", 120)
    ctx.whole(a, "the area whose blocks were held back")

    r["removed"]["beside"] = removed(a, own, "list-remove-beside")
    c = put("T576 far", 1.3, 1.7)
    r["removed"]["alone"] = removed(c, own, "list-remove-alone")

    d = put("T576 older", 1.1, 1.5, made="")
    r["older"] = {k: v for k, v in ctx.ask(f"/blocks?area={d}", timeout=120)["area"].items() if k in ("blocksOnly", "madeInBlocks")}
    was = ctx.blocks()
    c = put("T576 far", 1.3, 1.7, south=1)  # deeper there than the older one's whole cells, which keep what is in them
    r["removed"]["older"] = removed(c, was, "list-remove-older")
    now = ctx.blocks()
    r["older"].update(lost=len(less(was, now)), leftBeside=len(less(now, was)))  # Known: what stays beside an older area goes with its own Remove
    ctx.ask(f"/areas/{d}", "DELETE", 300)

    c = put("T576 far", 1.3, 1.7)
    ctx.ask(f"/areas/fixture/unused?id={c}", "POST", 120)
    ctx.ask("/packs/ui?show=false", "POST")
    ctx.ask("/storage/ui?open=1&unused=1", "POST")
    time.sleep(2.0)
    r["frames"].append(ctx.window("storage-unused"))
    before, line = on_disk(), (ctx.ask("/storage", timeout=120).get("unusedMaps") or {}).get("line")
    front.begin()
    x = ctx.ask("/storage/clear?store=unused", "POST", 300)
    lost = less(own, ctx.blocks())
    r["unused"] = {"line": line, "said": x.get("line"), "counted": x["counted"], "freed": went(before, counted_together(lambda: None, on_disk)[1], ctx.server, front.tiles())["freed"],
                   "left": ctx.ask("/storage", timeout=120).get("unusedMaps"), "neighbourLost": len(lost)}
    time.sleep(1.0)
    r["frames"].append(ctx.window("storage-unused-removed"))
    ctx.ask("/storage/ui?open=0", "POST")
    bad = list_problems(r)
    return {**r, "error": "; ".join(bad) or None, "ok": not bad}
# end T576


# T583a
PIECES_S = {"331/721", "332/721"}  # the blocks of circle S
ASK_MARGIN_ZOOM = 15  # shared Blocks.kt MARGIN_ZOOM: the margin of what an area asks for is one tile of this zoom
PIECES_ROUTES = {"S": ((46.8880, -121.6110), (46.8655, -121.6586)),  # Fryingpan Creek to Summerland, over both blocks
                 "E": (PIECES_HIKE[1], USE_HIKE[1])}  # Reflection Lakes to the Muir trail above Paradise, from 722 into 721
PIECES_ASKS_MOST = 2  # PieceAsks.MOST: asks under way at a server at once, of an area's build and a route's
PIECES_SILENT_MOST_S = 40  # a silent server costs an area's build 5 s, a route 5 s, and once more after a minute


def asked_blocks(name):
    """The map blocks (z11) that a download of circle [name] asks for as this app makes it: those its shape and margin reach (shared Blocks.kt
    `reach`). Fewer than the older apps' wider margin touched, which the area's own `partitions.count` still names."""
    up = ASK_MARGIN_ZOOM - 11
    return {f"{x >> up}/{y >> up}" for x, y in circle_tiles(name, ASK_MARGIN_ZOOM)}


def tiles_in(names, blocks):
    """The map tiles `z/x/y` among the files [names] that lie in one of [blocks]."""
    out = set()
    for m in (re.search(r"/osm@[^/]*/(\d+)/(\d+)/(\d+)\.pbf$", n) for n in names):
        z, x, y = map(int, m.groups()) if m else (0, 0, 0)
        if z >= 11 and f"{x >> z - 11}/{y >> z - 11}" in blocks:
            out.add(f"{z}/{x}/{y}")
    return sorted(out)


def on_pc(server):
    return server.replace("//10.0.2.2:", "//127.0.0.1:")


def whole_under(box, blocks):
    """Whether every z14 tile of [blocks] lies inside [box], an offline map's bounds. For a tile that sticks out of it, however little,
    the server gives the public tile with the map's own layers added, so a phone's block with such a tile is not the map's (PieceRoutes.kt `inside`)."""
    if not isinstance(box, list) or len(box) != 4:
        return False
    n = 1 << 14
    x0, x1 = ((lon + 180) / 360 * n for lon in (box[0], box[2]))
    y0, y1 = ((1 - math.asinh(math.tan(math.radians(lat))) / math.pi) / 2 * n for lat in (box[3], box[1]))
    e = 1e-5  # a box that ends at a tile's side, as written with 7 decimals
    return all(x0 - e <= x * 8 and x * 8 + 8 <= x1 + e and y0 - e <= y * 8 and y * 8 + 8 <= y1 + e for x, y in (map(int, b.split("/")) for b in blocks))


def pieces_map(server, fetch=fetched):
    """(the server's offline map, as its catalog has it, with circle S's blocks whole and its routing pieces all ready, None), or (None, why there is none)."""
    try:
        maps = json.loads(fetch(f"{on_pc(server)}/catalog")[1])["packs"]
        pieces = json.loads(fetch(f"{on_pc(server)}/route/status")[1]).get("pieces")
    except (ValueError, KeyError, TypeError, AttributeError) as e:
        return None, f"the server does not say which offline maps it has: {type(e).__name__}"
    if not pieces or not pieces.get("enabled"):
        return None, "the server gives no routing pieces"
    ready = {x.get("vector") for x in pieces.get("packs") or [] if x.get("complete") and x.get("pieces")}
    over = [m for m in maps if whole_under(m.get("bounds"), PIECES_S) and {f.get("role") for f in m.get("files") or []} >= {"dem", "outdoors"}]  # PackRole's labels
    if not over:
        return None, "the server has no offline map with elevation over the whole of circle S's blocks"
    for m in over:
        if ready & {f.get("file") for f in m["files"]}:
            return m, None
    return None, "the server's routing pieces of circle S are not all built yet"


def host_fetches(server, fetch=fetched):
    """The tiles [server] has taken from the public map host since it was started, by `GET /stats`; None: it does not say."""
    try:
        return json.loads(fetch(f"{server.replace('//10.0.2.2:', '//127.0.0.1:')}/stats")[1])["openfreemap"]["fetches"]
    except (ValueError, KeyError, TypeError):
        return None


def server_pieces_ground(ctx, fetch=fetched):
    """Why `server-pieces` is skipped here, or None: asked before the part deletes anything."""
    return pieces_map(ctx.server, fetch)[1] or "; ".join(ground_problems(ctx.server, ["E", "S"], fetch)) or None


def server_pieces_problems(r):
    """What the server's ready routing pieces got wrong (tools/test_areas_part.py)."""
    out = []
    for what in ("ready", "edge", "older", "silent"):
        x = r[what]
        if not x["distanceM"]:
            out.append(f"{what}: no route inside the circle: {x['error']}")
        elif x["byServer"]:
            out.append(f"{what}: the server planned the route, not the phone")
        elif what != "edge" and r["ready"]["distanceM"] and abs(x["distanceM"] - r["ready"]["distanceM"]) > 1:
            out.append(f"{what}: the route is {x['distanceM']} m, with the server's pieces {r['ready']['distanceM']} m")
        if x["areaStatus"] != "ready":
            out.append(f"{what}: the circle's routes are {x['areaStatus']}")
        if x["holes"]:
            out.append(f"{what}: holes: {x['holes']}")
        want = sorted(r["inside"][what])  # the blocks the server has the very tiles of
        needs = sorted(r["blocks"][what])
        if x["fetched"] != want or x["built"] != sorted(set(needs) - set(want)):
            out.append(f"{what}: pieces from the server for {x['fetched']} and built on the phone for {x['built']}; the circle asks for {needs}, the server has {want}")
        if x["held"] != needs:
            out.append(f"{what}: the phone holds the pieces of {x['held']}, the circle asks for {needs}")
    if r["ready"]["areaBuilt"]:
        out.append(f"ready: the circle's own build made {r['ready']['areaBuilt']} pieces")
    if r["edge"]["refused"] < len(r["blocks"]["edge"] - r["inside"]["edge"]):
        out.append(f"edge: the server said of {r['edge']['refused']} blocks that its piece is of other tiles")  # since the app started: it asks once for each
    if not 1 <= r["older"]["asks"] <= PIECES_ASKS_MOST:
        out.append(f"older: a server without pieces was asked {r['older']['asks']} times")
    if not r["silent"]["asks"]:
        out.append("silent: the server was not asked: nothing was shown")
    late = r["silent"]["routeS"] - r["older"]["routeS"] if r["silent"]["routeS"] and r["older"]["routeS"] else 0
    if late > PIECES_SILENT_MOST_S:
        out.append(f"silent: the first route came {late:.0f} s later than with a server without pieces")
    p = r["pack"]
    if not p.get("skipped") and (not p["distanceM"] or p["byServer"]):
        out.append(f"pack: no route on the phone over the offline map of the same ground: {p}")
    if r["hostFetches"] is None:
        out.append("the server does not say how many tiles it took from the public map host (GET /stats)")
    elif r["hostFetches"]:
        out.append(f"the server took {r['hostFetches']} tiles from the public map host")
    return out


class PieceFront(Slow):
    """T583a: the pinned server behind a port of this PC, all but its routing pieces: asked for one it answers as a server from before
    they were (`older`), or never (`silent`). [asks]: how often it was asked for one."""

    def __init__(self, ctx, how):
        super().__init__(ctx, 0)
        front, self.asks, self.over = self, 0, threading.Event()

        class Handler(self.server.RequestHandlerClass):
            def do_GET(self):
                if self.path.split("?")[0] != "/route/piece":
                    return self.go()
                front.asks += 1
                if how == "silent":
                    front.over.wait(120)
                    self.close_connection = True
                    return
                body = b'{"error": "no such route: /route/piece"}'
                self.send_response(404)
                self.send_header("Content-Type", "application/json")
                self.send_header("Content-Length", str(len(body)))
                self.end_headers()
                self.wfile.write(body)
        self.server.RequestHandlerClass = Handler

    def __exit__(self, *_):
        self.over.set()
        super().__exit__()


def step_server_pieces(ctx):
    """A circle downloaded from a server that has the routing pieces of its ground ready: they come from there and none is built, and
    the time from the tap to the first route is taken, and beside it that of the offline map of the same ground from the same server.
    Then one at the edge of that map: the pieces of the blocks inside it come, those of the blocks it cuts are built, and a route goes
    from one into the other. Then the first circle with a server from before the pieces, and with one that never answers an ask for
    one: the phone builds."""
    fetches = host_fetches(ctx.server)
    over, why = pieces_map(ctx.server)
    if not over:
        raise RuntimeError(why)
    name = over["id"]
    s, e = asked_blocks("S"), asked_blocks("E")
    inside = {b for b in e if whole_under(over["bounds"], {b})}
    r = {"map": name, "blocks": {"ready": s, "edge": e, "older": s, "silent": s}, "inside": {"ready": s, "edge": inside, "older": set(), "silent": set()}}

    def status():
        return ctx.ask("/route/status")

    def fresh():
        ctx.clear()
        ctx.ask("/route/clear", "POST")
        ctx.ask("/route/areas/reset?files=1", "POST", 60)
        ctx.ask(f"/areas/fixture/pieces?do=hole&blocks={','.join(sorted(PIECES_E | PIECES_S))}", "POST", 60)  # the reset deletes those of areas that are there

    def route(t0, circle="S", limit=600):
        """The first route the phone finds in [circle], and the seconds since the tap at [t0]."""
        a, b = PIECES_ROUTES[circle]
        while True:
            _, j, err = ctx.dev.call(f"/route?from={a[0]},{a[1]}&to={b[0]},{b[1]}&mode=hike&wait=120000", "POST", 150)
            got = (j or {}).get("route") or {}
            if got.get("distanceM") or time.time() - t0 > limit:
                return {"distanceM": got.get("distanceM"), "byServer": bool((got.get("memory") or {}).get("remote")), "routeS": round(time.time() - t0, 1), "error": (j or {}).get("message") or (j or {}).get("error") or err}
            time.sleep(0.5)

    def circle(what, name="S"):
        fresh()
        was = status()["pieces"]
        others = piece_blocks(ctx.dev.runas(f"ls {was['dir']}", timeout=30)[1].split())  # of the offline map before it, of no block of a circle
        area = ctx.ask("/areas/download?parts=before&made=1&state=partial&" + ctx.query(name), "POST", 120)["id"]  # as [Ctx.download] makes it
        t0 = time.time()
        ctx.ask(f"/areas/{area}/retry", "POST", 120)
        ctx.whole(area, f"circle {name} ({what})")
        tiles = round(time.time() - t0, 1)
        x = route(t0, name)

        def own():
            return next((y for y in (status().get("areaRouting") or {}).get("areas") or [] if y.get("area") == area), {})
        end = ctx.until(f"the routes of circle {name} ({what})", lambda: (lambda y: y if y.get("status") in ("ready", "refused", "error", "cancelled") else None)(own()), 600, 0.5)
        now, parts = status()["pieces"], end.get("partitions") or {}

        def new(count, last):
            """The blocks the app names last, of the pieces since [was]."""
            n = now[count] - was[count]
            return sorted({b.split("/", 1)[1] for b in now[last][-n:]}) if n else []
        files = piece_blocks(ctx.dev.runas(f"ls {now['dir']}", timeout=30)[1].split())
        loose = ctx.dev.runas("find no_backup/tiles -name '*.pbf'", timeout=60)[1].split()
        x.update({"tilesS": tiles, "areaReadyS": round(time.time() - t0, 1), "areaStatus": end.get("status"), "held": sorted(files - (others - PIECES_E - PIECES_S)), "areaBuilt": parts.get("built") or 0,
                  "besideIt": tiles_in(loose, PIECES_E - r["blocks"][what]),  # what a view left in a block the circle does not ask for: no piece is made of it
                  "areaFetched": parts.get("fetched") or 0, "fetched": new("fetched", "lastFetched"), "built": new("built", "lastBuilt"), **{k: now[k] - was[k] for k in ("fetchedMs", "builtMs")},
                  "refused": ((now.get("server") or {}).get("asks") or {}).get("key") or 0, "server": now["server"], "holes": now["holes"]})
        x["png"] = ctx.window(f"server-pieces-{what}")
        return x

    def pack():
        """The offline map [name] from the same server, unless one of its name is on the phone, which is not ours to delete. T590: it is an area soon after it came."""
        def files():
            return fx.pack_names(ctx.ask("/packs"))[0]

        def areas():
            return [a["id"] for a in ctx.ask("/areas/files")["areas"] if any(re.split(r"[\\/]", x["copy"])[-1].startswith((f"{name}-dem.", f"{name}-outdoors.")) for x in a["archives"])]
        if name in files() or areas():
            return {"skipped": f"an offline map of the name {name} is on the phone"}
        fresh()
        ctx.ask("/packs/catalog/refresh", "POST", 120)
        try:
            t0 = time.time()
            ctx.ask(f"/packs/catalog/download?id={urllib.parse.quote(name)}", "POST", 120)

            def job():
                j = next((x for x in ctx.ask("/packs/download").get("jobs") or [] if x.get("name") == name), {})
                return j if j.get("state") in ("done", "failed", "cancelled") else None
            j = ctx.until(f"the offline map {name}", job, 900, 0.5)
            if j["state"] != "done":
                raise RuntimeError(f"the offline map {name}: {j['state']}: {j.get('error')}")
            down = round(time.time() - t0, 1)
            return {"downloadS": down, "bytes": j.get("bytesTotal"), **route(t0)}
        finally:
            try:
                ctx.until(f"the offline map {name} an area", lambda: name not in files(), 300)
            except Late:
                ctx.ask(f"/packs/delete?name={urllib.parse.quote(name)}", "POST", 120)
            for a in areas():
                ctx.ask(f"/areas/{a}", "DELETE", 300)

    try:
        r["ready"] = circle("ready")
        r["pack"] = pack()
        r["edge"] = circle("edge", "E")
        for how in ("older", "silent"):
            with PieceFront(ctx, how) as front:
                r[how] = circle(how)
                r[how]["asks"] = front.asks
    finally:
        ctx.ask("/route/clear", "POST")
    now = host_fetches(ctx.server)
    r["hostFetches"] = None if fetches is None or now is None else now - fetches
    bad = server_pieces_problems(r)
    r.update({k: {what: sorted(b) for what, b in r[k].items()} for k in ("blocks", "inside")})
    return {**r, "error": "; ".join(bad) or None, "ok": not bad}
# end T583a


# T585
IMPORT_NAME = "t585"  # the map's name in the files' own names
IMPORT_BY = {"dem": "T585 survey of the heights", "outdoors": "T585 survey of the paths"}  # who the made files name as their source, and nobody else does
IMPORT_ZOOMS = {"dem": range(8, 14), "outdoors": range(8, 15)}  # elevation to z13, so that "Update from" has more to bring than it loses
IMPORT_TRUNK = {"dem": 12, "outdoors": 10}  # down to these a file's tiles lie in its trunk file, which `/blocks?tiles=1` does not list
IMPORT_DATE = "2026-11-05T00:00:00Z"
IMPORT_HIKE = ((46.8890, -121.6990), (46.8985, -121.6600))  # the Glacier Basin trail, both ends inside the files' square
IMPORT_PART = "Some of its map detail is missing. The rest still works. Open the files again to have it back."  # its area is made of two
IMPORT_ADDING = re.compile(r"Adding the file(: \d+%)?")


def tiles_under(z, x, y, zooms):
    """The tiles of [zooms] over the square of tile z/x/y: those that hold it, itself, those in it."""
    out = []
    for w in zooms:
        k = 1 << max(0, w - z)
        x0, y0 = (x >> z - w, y >> z - w) if w <= z else (x * k, y * k)
        out += [(w, x0 + i, y0 + j) for i in range(k) for j in range(k)]
    return out


def write_map(path, tiles, meta, kind, box):
    """A map file (PMTiles v3, one directory) of {(z, x, y): bytes}, stored as they are; [kind]: `mvt` or `png`."""
    def varints(numbers):
        out = bytearray()
        for n in numbers:
            while n > 127:
                out.append(n & 127 | 128)
                n >>= 7
            out.append(n)
        return bytes(out)
    rows = sorted((standin.tile_id(*k), v) for k, v in tiles.items())
    ids = [i for i, _ in rows]
    root = gzip.compress(varints([len(rows)] + [b - a for a, b in zip([0] + ids, ids)] + [1] * len(rows) + [len(v) for _, v in rows] +
                                 [1] + [0] * (len(rows) - 1)), mtime=0)  # each tile right after the one before
    text, data = gzip.compress(json.dumps(meta).encode(), mtime=0), b"".join(v for _, v in rows)
    at, zooms, e7 = 127, sorted({k[0] for k in tiles}), [round(v * 1e7) for v in box]
    head = b"PMTiles\x03" + struct.pack("<11Q", at, len(root), at + len(root), len(text), 0, 0, at + len(root) + len(text), len(data), *[len(rows)] * 3)
    head += bytes([1, 2, *((1, 2) if kind == "png" else (2, 1)), zooms[0], zooms[-1]]) + struct.pack("<4i", *e7)  # a PNG as it is, a map tile gzipped
    head += bytes([zooms[-1]]) + struct.pack("<2i", (e7[0] + e7[2]) // 2, (e7[1] + e7[3]) // 2)
    with open(path, "wb") as fh:
        fh.write(head + root + text + data)


def import_files(server, folder, fetch=fetched):
    """The two files of one map over circle A's z11 square, made of the server's own tiles, and a second map file of the same name and another date;
    {role: path}, and the square's box."""
    lat, lon = CIRCLES["A"]
    n = 1 << 11
    x, y = math.floor((lon + 180) / 360 * n), math.floor((1 - math.asinh(math.tan(math.radians(lat))) / math.pi) / 2 * n)
    north, south = (math.degrees(math.atan(math.sinh(math.pi * (1 - 2 * (y + k) / n)))) for k in (0, 1))
    box = [x / n * 360 - 180, south, (x + 1) / n * 360 - 180, north]
    out = {}
    for role, route, ext, kind in (("dem", "dem", "png", "png"), ("outdoors", "osm", "pbf", "mvt")):
        tiles = {}
        for z, i, j in tiles_under(11, x, y, IMPORT_ZOOMS[role]):
            status, body, err = fetch(f"{on_pc(server)}/{route}/{z}/{i}/{j}.{ext}")
            if status != 200 or not body:
                raise RuntimeError(f"the server's {route} tile of z{z}: {err or f'HTTP {status}, {len(body)} bytes'}")
            tiles[z, i, j] = body if kind == "png" or body[:2] == b"\x1f\x8b" else gzip.compress(body, mtime=0)
        meta = {"name": IMPORT_NAME, "attribution": IMPORT_BY[role], "planetiler:osm:osmosisreplicationtime": IMPORT_DATE}
        out[role] = os.path.join(folder, f"{IMPORT_NAME}-{role}.pmtiles")
        write_map(out[role], tiles, meta, kind, box)
        if kind == "mvt":
            os.makedirs(os.path.join(folder, "other"), exist_ok=True)
            out["other"] = os.path.join(folder, "other", os.path.basename(out[role]))
            write_map(out["other"], tiles, {**meta, "planetiler:osm:osmosisreplicationtime": IMPORT_DATE.replace("11-05", "11-06")}, kind, box)
    out["cut"] = os.path.join(folder, "cut", os.path.basename(out["dem"]))
    os.makedirs(os.path.dirname(out["cut"]), exist_ok=True)
    with open(out["dem"], "rb") as a, open(out["cut"], "wb") as b:
        b.write(a.read()[:-1000])
    return out, box


class NoHeights:
    """A server between the phone and [server] that refuses its elevation tiles: a download over the files' square then ends halfway, whatever the time."""

    def __init__(self, server):
        upstream = on_pc(server)

        class Handler(http.server.BaseHTTPRequestHandler):
            protocol_version = "HTTP/1.1"

            def do_GET(self):
                if self.path.startswith("/dem/"):
                    status, kind, body = 503, "text/plain", b"no heights here"
                else:
                    try:
                        with urllib.request.urlopen(upstream + self.path, timeout=60) as r:
                            status, kind, body = r.status, r.headers.get("Content-Type"), r.read()
                    except urllib.error.HTTPError as e:
                        status, kind, body = e.code, e.headers.get("Content-Type"), e.read()
                    except OSError as e:
                        status, kind, body = 502, "text/plain", str(e).encode()
                self.send_response(status)
                self.send_header("Content-Type", kind or "application/octet-stream")
                self.send_header("Content-Length", str(len(body)))
                self.end_headers()
                self.wfile.write(body)

            def log_message(self, *_):
                pass
        self.server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        self.url = f"http://10.0.2.2:{self.server.server_address[1]}"

    def __enter__(self):
        threading.Thread(target=self.server.serve_forever, daemon=True).start()
        return self

    def __exit__(self, *_):
        self.server.shutdown()
        self.server.server_close()


def import_area_problems(r):
    """What step import-area found that was not so."""
    bad = []
    f, again, other, cut = r["first"], r["again"], r["other"], r["cut"]
    if f["accounts"] != [True, True] or f["copies"] != 2 or f["tiles"] != f["asked"] or f["trunks"] != 2:
        bad.append(f"after the import: {json.dumps(f)}")
    if [s for s in f["said"] if s and not IMPORT_ADDING.fullmatch(s)]:
        bad.append(f"while the file was added the row said {f['said']}")
    if not again["again"] or again["area"] != f["area"] or again["areas"] != 1:
        bad.append(f"the same file twice: {json.dumps(again)}")
    if other["area"] == f["area"] or other["names"] != [IMPORT_NAME, IMPORT_NAME + " 2"]:
        bad.append(f"another file of the same name: {json.dumps(other)}")
    if other["firstTiles"] != f["tiles"]:
        bad.append(f"after the other file's area was removed the first has {other['firstTiles']} of {f['tiles']} tiles")
    if cut["status"] != 400 or "incomplete" not in (cut["error"] or "") or not cut["kept"] or cut["areas"] != 1:
        bad.append(f"a truncated file: {json.dumps(cut)}")
    for when in ("later", "lost"):
        x = r[when]
        if x["copies"] or x["gone"] != [True, True] or x["tiles"] != f["tiles"] or x["trunks"] != 2:
            bad.append(f"{when}: {json.dumps(x)}")
        if x["area"] != f["area"] or x["names"] != [IMPORT_NAME] or x["line"] is not None:
            bad.append(f"{when}: the list has {x['names']}, its line {x['line']!r}")
    if not r["lost"]["storeLost"]:
        bad.append(f"the area list lost: {json.dumps(r['lost'])}")
    v = r["offline"]
    if set(v["statuses"]) - {"200", "204"} or not {"dem", "osm"} <= set(v["answers"]) or v["fetches"]:
        bad.append(f"offline, without the copies: {json.dumps(v)}")
    for who in IMPORT_BY.values():
        if who not in r["credits"]["row"] or who not in r["credits"]["map"]:
            bad.append(f"{who!r} is not named: {json.dumps(r['credits'])}")
    if r["asked"] != 0:
        bad.append(f"the server answered {r['asked']} tiles while the file's area was added again, looked at by the refresh, asked anew and restarted")
    if not r["original"]:
        bad.append("the user's own file is not what it was")
    if not v["route"].get("distanceM"):
        bad.append(f"no route over the file's area without its copy: {json.dumps(v['route'])}")
    h = r["halfway"]
    if not 0 < h["left"] < f["tiles"] or "gone for good" not in (h["question"] or ""):
        bad.append(f"the new area halfway: {json.dumps(h)}")
    b = h["back"]
    if b["tiles"] != h["left"] or b["names"] != [IMPORT_NAME] or b["line"] != IMPORT_PART:
        bad.append(f"after the new area was removed halfway: {json.dumps(b)}")
    a = h["again"]
    if a["area"] != f["area"] or a["tiles"] != f["tiles"] or a["trunks"] != 2 or a["copies"] or a["line"] is not None:
        bad.append(f"the file opened again after that: {json.dumps(a)}")
    s = r["shared"]
    if s["before"] != s["after"] or s["before"]["tiles"] != f["tiles"] or not s["before"]["files"]:
        bad.append(f"Update from took of the other area of the same terrain file: {json.dumps(s)}")
    u = r["update"]
    if u["left"] or u["old"] or u["files"] or u["names"] != [IMPORT_NAME] or not u["fetched"] or not u["whole"]:
        bad.append(f"Update from: {json.dumps(u)}")
    if u["least"] < 1:
        bad.append("Update from: the ground had no map for a moment")
    return bad


def step_import_area(ctx):
    """T585: a map file of the user's, made here of the server's own tiles, becomes an area: added, added again, another of its name beside it and gone
    again, a truncated one refused; drawn from the store alone after a later start, offline; left alone by a refresh and a Retry, with no tile asked
    of the server; back by its name after the area list was lost; back as far as it is left when the area in its place is removed halfway, and whole
    once the file is opened again; and replaced by "Update from your server", which takes nothing of a second area of the same terrain file."""
    dev, r = ctx.dev, {"frames": []}
    folder = os.path.join(ctx.out_dir, "import")
    os.makedirs(folder, exist_ok=True)
    ctx.only()
    files, box = import_files(ctx.server, folder)
    there = f"{fx.EXTERNAL}/t585"
    dev.shell(f"rm -rf {there}; mkdir -p {there}/other {there}/cut", timeout=30)
    for role, path in files.items():
        sub = role + "/" if role in ("other", "cut") else ""
        dev.adb("push", path, f"{there}/{sub}{os.path.basename(path)}", timeout=120)
    sums = lambda: dev.shell(f"md5sum {there}/*.pmtiles {there}/*/*.pmtiles; ls -l {there}", timeout=60)[1]
    was = sums()
    at = lambda role, sub="": f"t585/{sub}{IMPORT_NAME}-{role}.pmtiles"

    def put(dem, osm=None):
        return dev.call("/packs/import?" + urllib.parse.urlencode({"dem": dem, **({"osm": osm} if osm else {})}), "POST", 120)

    def note(area):
        return next((a for a in ctx.ask("/areas/files")["areas"] if a["id"] == area), None)

    def rows():
        """The user's own areas; not the country's roads, which come with a new download."""
        return sorted((x for x in ctx.ask("/areas/rows", timeout=120)["rows"] if x.get("recordId") and x.get("section") == "yours"), key=lambda x: x["name"])

    def tiles(area):
        """The tiles that the store has in blocks of the area's files."""
        of = {s["dataset"] for s in ctx.ask("/blocks", timeout=120)["sets"] if s["owner"] == area}
        return sum(1 for k in ctx.blocks() if any(f"/{d}/" in k for d in of))

    def trunks():
        b = ctx.ask("/blocks", timeout=120)
        return sum(b[layer]["trunkFiles"] for layer in ("dem", "osm"))

    def added(area, what):
        """Waits for the first account of all its files; what its row said meanwhile."""
        said = set()

        def done():
            row = next((x for x in rows() if x["recordId"] == area), {})
            n = note(area)
            if not all(x["first"] for x in n["archives"]):
                said.add(row.get("stateLine"))
                return None
            return n
        return ctx.until(what, done, 180, 0.3), sorted(s for s in said if s)

    def holds(area):
        """What the store has of an area, its own files alone."""
        return {"tiles": tiles(area), "files": sum(s["files"] for s in ctx.ask("/blocks", timeout=120)["sets"] if s["owner"] == area)}

    def update_from(area):
        """The row's action; the area that comes in the file's place."""
        others = {x["recordId"] for x in rows()}
        action = next(a for x in rows() if x["recordId"] == area for a in x["actions"] if a.startswith("Update from "))
        ctx.ask(f"/areas/rows/action?id=area:{area}&action={urllib.parse.quote(action)}", "POST", 120)
        return action, ctx.until("the area in the file's place", lambda: next((x["recordId"] for x in rows() if x["recordId"] not in others), None), 60)

    def stands(area):
        n = note(area)
        row = next((x for x in rows() if x["recordId"] == area), {})
        return {"area": area, "copies": n["copies"], "gone": [x["gone"] for x in n["archives"]], "tiles": tiles(area), "trunks": trunks(), "names": [x["name"] for x in rows()],
                "line": row.get("stateLine")}

    def later(what, area):
        """A start of the app after this one, the work on the files over."""
        dev.restart()
        ctx.ready()
        ctx.until(what, lambda: all(x["gone"] for x in (note(area) or {"archives": [{"gone": False}]})["archives"]), 180, 0.5)

    try:
        ctx.look(13)
        status, got, err = put(at("dem"), at("outdoors"))
        if status != 200:
            raise RuntimeError(f"the import: {err}")
        area = got["area"]
        n, said = added(area, "the file's first account")
        r["first"] = {"area": area, "accounts": [bool(x["first"]) for x in n["archives"]], "copies": n["copies"], "said": said, "tiles": tiles(area), "trunks": trunks(),
                      "asked": sum(len(tiles_under(11, 0, 0, [z for z in zooms if z > IMPORT_TRUNK[role]])) for role, zooms in IMPORT_ZOOMS.items())}
        ctx.look(13)
        ctx.still()
        time.sleep(3)  # the credit line narrows 1.5 s after the camera's rest
        ctx.ask("/packs/ui?show=true", "POST")
        ctx.ask("/areas/ui?detail=area:" + area, "POST")
        time.sleep(2.0)
        r["frames"].append(ctx.window("import-row"))
        row = next(x for x in rows() if x["recordId"] == area)
        r["credits"] = {"row": json.dumps(row["detail"]), "map": json.dumps(ctx.ask("/attribution"))}
        ctx.ask("/packs/ui?show=false", "POST")

        _, got, _ = put(at("dem"), at("outdoors"))
        r["again"] = {"again": got.get("again"), "area": got.get("area"), "areas": len(rows())}
        status, got, err = put(at("dem", "cut/"))
        size = dev.shell(f"stat -c %s {there}/cut/{IMPORT_NAME}-dem.pmtiles", timeout=30)[1].strip()
        r["cut"] = {"status": status, "error": (got or {}).get("error") or err, "kept": size == str(os.path.getsize(files["cut"])), "areas": len(rows())}
        _, got, _ = put(at("dem"), at("outdoors", "other/"))
        second = got["area"]
        added(second, "the other file's first account")
        r["other"] = {"area": second, "names": [x["name"] for x in rows()]}
        ctx.ask("/packs/ui?show=true", "POST")
        time.sleep(1.0)
        r["frames"].append(ctx.window("import-two"))
        ctx.ask("/packs/ui?show=false", "POST")
        ctx.ask(f"/areas/{second}", "DELETE", 300)
        ctx.until("the other file's removal", lambda: note(second) is None and at_rest(ctx.ask("/areas/download")), 120)
        r["other"]["firstTiles"] = tiles(area)

        # From here the map asks nothing new: the view stays, and what is beside the file is in the cache.
        ctx.look(13)
        ctx.still()
        before = server_tiles(ctx.server)
        later("the copies' delete at a later start", area)
        r["later"] = stands(area)
        dev.call(f"/areas/{area}/retry", "POST", 120)  # whatever it answers, nothing may come of it
        ctx.ask(f"/areas/refresh?now=1&clockMs={int((time.time() + 90 * 86400) * 1000)}", "POST", 120)
        time.sleep(5.0)
        ctx.until("the loop's rest", lambda: at_rest(ctx.ask("/areas/download")), 120)
        ctx.ask("/areas/refresh?clockMs=0", "POST", 60)
        ctx.still()
        r["asked"] = server_tiles(ctx.server) - before
        r["refreshed"] = stands(area) == r["later"]

        net = fx.network(dev, False)
        if not net["ok"]:
            raise RuntimeError(f"the network is not off: {net}")
        try:
            dev.restart()
            ctx.indexed()
            ctx.look(14)
            time.sleep(2.0)
            ctx.still()
            t = tiles_of(ctx.ask("/stats/requests?limit=4096").get("lines") or [], 0)
            r["offline"] = {"statuses": t["statuses"], "answers": t["answers"], "from": t["from"], "fetches": (ctx.ask("/online").get("fetcher") or {}).get("fetches")}
            a, b = IMPORT_HIKE
            j = ctx.ask(f"/route?from={a[0]},{a[1]}&to={b[0]},{b[1]}&mode=hike&wait=120000", "POST", 150)
            ends = ((ctx.ask("/route/status").get("areaRouting") or {}).get("last") or {}).get("ends") or []
            r["offline"]["route"] = {"distanceM": (j.get("route") or {}).get("distanceM"), "layers": [e.get("layer") for e in ends], "error": j.get("error")}
            r["frames"].append(ctx.png("import-offline"))
            ctx.ask("/route/clear", "POST")
        finally:
            on = fx.network(dev, True)
            if not on["ok"]:
                raise RuntimeError("the network did not come back")

        ctx.ready()
        ctx.ask("/wants/fixture/unreadable?lose=1", "POST", 60)
        dev.restart()
        ctx.ready()
        lost = ctx.ask("/wants", timeout=60).get("storeLost")
        ctx.until("the file's area back on the list", lambda: any(x["recordId"] == area for x in rows()), 60)
        r["lost"] = {**stands(area), "storeLost": lost}

        # The area in its place comes from a server without elevation, so the map's block is replaced and the terrain's is not: halfway, however fast.
        with NoHeights(ctx.server) as half:
            pin_server(ctx, half.url)
            ctx.until("the server without heights", lambda: (lambda f: f.get("server") == half.url and f.get("state") == "online")(ctx.ask("/online").get("fetcher") or {}), 60)
            _, new = update_from(area)
            ctx.until("a block of the file replaced", lambda: tiles(area) < r["first"]["tiles"], 180)
            r["halfway"] = {"left": tiles(area)}
            ctx.ask("/packs/ui?show=true", "POST")
            ctx.ask("/areas/ui?remove=" + new, "POST")
            time.sleep(2.0)
            r["frames"].append(ctx.window("import-halfway-remove"))
            r["halfway"]["question"] = ctx.ask(f"/areas/{new}/remove", timeout=60)["line"]
            ctx.ask(f"/areas/{new}", "DELETE", 300)
            ctx.until("the file's area back in its place", lambda: [x["recordId"] for x in rows()] == [area] and note(area)["updating"] is None and
                      rows()[0].get("stateLine") == IMPORT_PART, 60)
            r["halfway"]["back"] = stands(area)
            time.sleep(1.0)
            r["frames"].append(ctx.window("import-halfway-back"))
            ctx.ask("/packs/ui?show=false", "POST")
            pin_server(ctx, ctx.server)
        dev.restart()  # T590: the start that lost the area list unpacks no file (T587); the map is drawn from its copy until this one
        ctx.ready()
        put(at("dem"), at("outdoors"))
        added(area, "the file's first account after it was opened again")
        later("the copies' delete after that", area)
        r["halfway"]["again"] = stands(area)
        _, got, _ = put(at("dem"), at("outdoors", "other/"))
        second = got["area"]
        added(second, "the first account of the second area of the terrain file")
        r["original"] = sums() == was
        r["shared"] = {"before": holds(second)}

        ctx.ask("/packs/ui?show=true", "POST")
        ctx.ask("/areas/ui?updateFrom=" + area, "POST")
        time.sleep(2.0)
        r["frames"].append(ctx.window("import-update-from"))
        before, least = server_tiles(ctx.server), []
        action, new = update_from(area)

        def replaced():
            """The new area whole and the file's gone, but for the overview: at the files' edge neither area's copy of the shallow tiles is whole, so
            the first's stays until the new area has its own, which it asks for once the second area is gone too. By the row: the last job is the country's roads by then."""
            row = next((x for x in rows() if x["recordId"] == new), {})
            least.append(len(ctx.blocks()))
            return row if row.get("state") == "Saved" and note(area) is None else None
        ctx.until("the new area in the file's place, whole", replaced, 600, 0.5)
        time.sleep(3.0)
        r["shared"]["after"] = holds(second)
        ctx.ask(f"/areas/{second}", "DELETE", 300)
        ctx.until("the second area's removal", lambda: note(second) is None, 120)
        ctx.until("the new area's Update", lambda: any("Update" in x["actions"] for x in rows() if x["recordId"] == new), 120)
        ctx.ask(f"/areas/rows/action?id=area:{new}&action=Update", "POST", 120)
        row = ctx.until("the new area whole by itself, and nothing left of the file", lambda: holds(area)["files"] == 0 and replaced(), 600, 0.5)
        r["update"] = {"action": action, "whole": row["stateLine"] is None, "left": note(area), "old": tiles(area), "files": holds(area)["files"], "names": [x["name"] for x in rows()], "least": min(least),
                       "fetched": server_tiles(ctx.server) - before, "tiles": len(ctx.blocks())}
        time.sleep(1.0)
        r["frames"].append(ctx.window("import-updated"))
        ctx.ask("/packs/ui?show=false", "POST")
    finally:
        dev.shell(f"rm -rf {there}", timeout=30)
    bad = import_area_problems(r)
    if not r["refreshed"]:
        bad.append("a refresh or a Retry changed the file's area")
    return {**r, "error": "; ".join(bad) or None, "ok": not bad}
# end T585


# T583b
DIFFERENCE_WEST = -118.0  # circle A's tiles lie west of this, those of the view at Lake McDonald east of it
DIFFERENCE_VERSIONS = tuple(f"2099010{i}_000000_pt.00000000" for i in range(1, 5))  # the map's route-wide version, as the phone hears it, before each refresh
DIFFERENCE_LAYER = b"\x1a\x09\x0a\x05T583b\x78\x02"  # a vector tile's layer without a feature


def another_hash(h):
    """A tile's or a block's hash of the same definition as [h] and of other content."""
    return h[:-1] + ("0" if h[-1] != "0" else "1")


def listing_with(answer, block):
    """`POST /blocks`' [answer] with another hash for one map block: [block], or where that is None the first that lies at z11; and which it is."""
    if answer.get("layer") != "osm":
        return answer, block
    block = block or next((b for g in answer["groups"] for b in sorted(g["hashes"]) if b.startswith("11/")), None)
    groups = [{**g, "hashes": {b: another_hash(h) if b == block else h for b, h in g["hashes"].items()}} for g in answer["groups"]]
    return {**answer, "groups": groups}, block


def listing_past(answer):
    """`POST /blocks`' [answer] with other tiles for every map block, all of an older date than any."""
    if answer.get("layer") != "osm":
        return answer
    return {**answer, "groups": [{**g, "version": "past", "dataMs": 1, "hashes": {b: another_hash(h) for b, h in g["hashes"].items()}} for g in answer["groups"]]}


def tiles_with(answer, tile):
    """`GET /blocks/osm/...`' [answer] with another hash for one tile: [tile], or where that is None the first at z14; and which it is."""
    tile = tile or next((t for t in sorted(answer["tiles"]) if t.startswith("14/")), None)
    return {**answer, "hash": answer["hash"] and another_hash(answer["hash"]), "tiles": {t: another_hash(h) if t == tile else h for t, h in answer["tiles"].items()}}, tile


def tile_with(data, packed):
    """The vector tile [data] with one more layer, which draws nothing; [packed]: it is gzip, and stays so."""
    plain = (gzip.decompress(data) if packed else data) + DIFFERENCE_LAYER
    return gzip.compress(plain) if packed else plain


def in_the_west(z, x):
    return (x + 0.5) / (1 << z) * 360 - 180 < DIFFERENCE_WEST


def of_the_area(name):
    """Whether the stored tile [name] is one of the map that [OneChanged] counts: not the overview above the area, nor the view's."""
    m = re.search(r"osm/(\d+)/(\d+)/\d+\.pbf$", name)
    return bool(m) and int(m[1]) >= 8 and in_the_west(int(m[1]), int(m[2]))


class OneChanged(Slow):
    """The pinned server behind a port of this PC, of whose map one tile is another once [renew] was called: in its listing of the blocks, in that of the
    block's tiles, and in the tile. The server, its cache and its set of tiles are as they were. [older]: it has no listings; [past]: they say
    that all of its map is of an older date than the phone's; [same]: they are the server's own. It counts what it is asked for:
    [tiles] and [dem] of the area's ground, [low] of the zooms under 8, whose tiles are everybody's, [pending] the listings that name a block still being worked out."""

    def __init__(self, ctx):
        super().__init__(ctx, 0)
        self.version, self.older, self.past, self.same, self.block, self.tile, self.lock = None, False, False, False, None, None, threading.Lock()
        self.count()
        front = self

        class Handler(self.server.RequestHandlerClass):
            def answer(self, body):
                path = self.path.split("?")[0]
                t = re.match(r"/(osm|dem)/(\d+)/(\d+)/(\d+)", path)
                m = t if t and t[1] == "osm" else None
                name = "/".join(t.groups()[1:]) if t else None
                with front.lock:
                    if t and int(t[2]) < 8:
                        front.low.append(f"{t[1]}/{name}")
                    elif t and in_the_west(int(t[2]), int(t[3])):
                        (front.tiles if m else front.dem).append(name)
                    if path == "/blocks":
                        front.listings += 1
                    elif path.startswith("/blocks/"):
                        front.blocks.append(path)
                if t and t[1] == "dem" and int(t[2]) > 8 and not in_the_west(int(t[2]), int(t[3])):
                    return 404, b"none here", {"Content-Type": "text/plain"}  # the view's: the pinned set has no elevation there (CIRCLE_ZOOMS), and the map would ask for ever
                if front.older and path.startswith("/blocks"):
                    return 404, b"not found", {"Content-Type": "text/plain"}
                status, data, headers = super().answer(body)
                if not front.version or status != 200:
                    return status, data, headers
                with front.lock:
                    if path == "/version":
                        data = json.dumps({**json.loads(data), "osm": front.version}).encode()
                    elif path == "/blocks" and self.command == "POST":
                        got = json.loads(data)
                        if front.past:
                            got = listing_past(got)
                        elif not front.same:
                            got, front.block = listing_with(got, front.block)
                        data = json.dumps(got).encode()
                        front.pending += any(g.get("pending") for g in got["groups"])
                    elif front.block and path == f"/blocks/osm/{front.block}":
                        got, front.tile = tiles_with(json.loads(data), front.tile)
                        data = json.dumps(got).encode()
                    elif m:
                        if name == front.tile:
                            data = tile_with(data, data[:2] == b"\x1f\x8b")
                        headers = {**{k: v for k, v in headers.items() if k.lower() != "x-dystopo-version"}, "X-Dystopo-Version": front.version}
                return status, data, headers
        self.server.RequestHandlerClass = Handler

    def count(self):
        self.listings, self.pending, self.blocks, self.tiles, self.dem, self.low = 0, 0, [], [], [], []

    def renew(self, version):
        with self.lock:
            self.version = version
            self.count()


def difference_problems(r):
    """What a refresh fetched beside what had changed, and what it lost."""
    out, same, one, past, old = [], r["same"], r["one"], r["past"], r["older"]
    above = [t for t in same["tiles"] if int(t.split("/")[0]) < 11]
    if same["listings"] != 1 + min(same["pending"], 3) or len(same["blocks"]) != len(above):
        out.append(f"nothing changed: the listing was asked for {same['listings']} times ({same['pending']} answers with a block pending), the tiles of {len(same['blocks'])} blocks")
    if same["tiles"] != above or same["fetched"] != len(above):  # a shallower tile that the map on the screen had fetched came without a word on what it is made from, and is fetched once
        out.append(f"nothing changed: {len(same['tiles'])} map tiles were asked for, {len(above)} of them over z11, the app counts {same['fetched']} fetched")
    if one["listings"] != 1 + min(one["pending"], 3) or len(one["blocks"]) != 1:  # asked again only for what the server was still working out
        out.append(f"one tile changed: the listing was asked for {one['listings']} times ({one['pending']} answers with a block pending), the tiles of {len(one['blocks'])} blocks")
    if not one["changed"] or one["tiles"] != [one["changed"]]:
        out.append(f"one tile changed, {one['changed']}: {len(one['tiles'])} were asked for: {one['tiles'][:5]}")
    if one["fetched"] != 1:
        out.append(f"one tile changed: the app counts {one['fetched']} fetched")
    if one["servedAt"] != DIFFERENCE_VERSIONS[1]:
        out.append(f"the changed tile is read at {one['servedAt']}")
    if one["grown"] != len(DIFFERENCE_LAYER) or not one["marked"]:
        out.append(f"the phone has not got the changed tile's bytes: grown by {one['grown']}, what was added {'is' if one['marked'] else 'is not'} in what it gives the map")
    for name, x in (("only older data at the server", past), ("asked again of older data", past["again"])):
        if x["listings"] != 1 + min(x["pending"], 3) or x["blocks"]:
            out.append(f"{name}: the listing was asked for {x['listings']} times ({x['pending']} answers with a block pending), the tiles of {len(x['blocks'])} blocks")
        if x["tiles"] or x["low"] or x["dem"] or x["fetched"]:
            out.append(f"{name}: {len(x['tiles'])} map tiles, {len(x['dem'])} of elevation and {len(x['low'])} under z8 were asked for, the app counts {x['fetched']} fetched")
        if x["moved"] or x["newer"] != 0:
            out.append(f"{name}: {x['moved']} tiles of the store are others, {x['newer']} blocks still older")
        if x["row"]["state"] != "Saved" or "Download again" not in x["row"]["actions"] or "Update" in x["row"]["actions"]:
            out.append(f"{name}: the row reads {x['row']['state']}, with {x['row']['actions']}")
    if old["listings"] != 1 or old["blocks"]:
        out.append(f"an older server: its listing was asked for {old['listings']} times, the tiles of {len(old['blocks'])} blocks")
    if not old["wants"] or old["asked"] != old["wants"]:
        out.append(f"an older server: {old['asked']} map tiles asked for of the area's {old['wants']}")
    if old["fetched"] != old["asked"] + len(set(old["low"])):
        out.append(f"an older server: the app counts {old['fetched']} fetched, the server {old['asked']} and {len(set(old['low']))} under z8")
    for name, x in (("nothing changed", same), ("one tile changed", one)):
        if x["low"]:
            out.append(f"{name}: {len(x['low'])} tiles under z8 were asked for: {x['low'][:5]}")
    for name, x in (("nothing changed", same), ("one tile changed", one), ("an older server", old)):
        if x["dem"]:
            out.append(f"{name}: {len(x['dem'])} elevation tiles were asked for: {x['dem'][:5]}")
        if x["lost"] or x["newer"] != 0:
            out.append(f"{name}: {x['lost']} tiles lost, {x['newer']} blocks still older")
    return out


DEM_DEEPEST = 15  # PointRule.MAX_ZOOM


def under_the_phone(dem, at, had):
    """T636: the elevation tiles [dem] asked for, without those that the readout asks for by itself, and these: the ground where the phone is ([at], its last
    fix) at the deepest zoom, which PointRead (TerrainRead.kt) fetches behind once after a start. Once, and only a tile that the area ([had]) does not hold: that one nobody has to fetch."""
    left, own = list(dem), []
    if at:
        n, side = math.radians(at["lat"]), 1 << DEM_DEEPEST
        t = f"{DEM_DEEPEST}/{int((at['lon'] + 180) / 360 * side)}/{int((1 - math.asinh(math.tan(n)) / math.pi) / 2 * side)}"
        if t in left and not any("/dem" in k and k.endswith(f"/{t}.png") for k in had):
            left.remove(t)
            own.append(t)
    return left, own


def stored_size(names, tile, version=""):
    """The bytes of map tile [tile] among [names] (`Ctx.blocks`), of [version] where that is given; None: it is not there."""
    return next((n for k, (n, _) in names.items() if k.endswith(f"/{tile}.pbf") and "/osm" in k and (not version or f"@{version}/" in k)), None)


def step_refresh_difference(ctx):
    """An Update asks the server what changed (T583b): with nothing changed it fetches no tile of a block, with one tile of the map changed it fetches that tile alone, and has its bytes; where the server has only older data, nothing, and the row says "Saved"; from a server without the listing, all of the map."""
    bare = lambda names: {re.sub(r"@[^/]*", "", k) for k in names}
    r = {}

    def seen(front, job, had, area):
        """What the server was asked for since the last count, and what the phone has now."""
        has = ctx.blocks()
        with front.lock:
            x = {"listings": front.listings, "pending": front.pending, "blocks": list(front.blocks), "tiles": sorted(front.tiles), "dem": sorted(front.dem), "low": sorted(front.low), "changed": front.tile}
        x["dem"], x["underThePhone"] = under_the_phone(x["dem"], ctx.ask("/location").get("last"), had)
        x.update({"fetched": job.get("fetched"), "ms": job.get("elapsedMs"), "asked": len(set(x["tiles"])), "wants": sum(map(of_the_area, bare(had))), "lost": len(bare(had) - bare(has)),
                  "newer": (ctx.stands(area) or {}).get("newer"), "moved": len(set(had.items()) ^ set(has.items()))})
        return x, has

    def row(area):
        row_built(ctx, area)
        ctx.stands(area)
        try:
            return ctx.until("the row's word", lambda: (lambda x: x["state"] == "Saved" and x)(row_of(ctx, area)), 60)
        except RuntimeError:
            return row_of(ctx, area)

    with OneChanged(ctx) as front:
        area = ctx.only("A")["A"]
        for what, version in zip(("same", "one", "past", "older"), DIFFERENCE_VERSIONS):
            ctx.look(14, "D")  # what the map on the screen asks for is not the area's
            time.sleep(2)  # before the new view asks for its tiles, still() is true of the old one
            ctx.still()
            had = ctx.blocks()
            front.older, front.past, front.same = what == "older", what == "past", what == "same"
            front.renew(version)
            ctx.dev.restart()
            ctx.ready()
            ctx.until("the newer map known", lambda: "osm" in (ctx.ask(f"/areas/cells?id={area}", timeout=120).get("olderThanSource") or []), 120)
            time.sleep(2)
            ctx.still()
            with front.lock:
                front.low = []  # the map's own since the restart
            ctx.ask(f"/areas/{area}/retry", "POST", 120)
            job = ctx.whole(area, f"circle A renewed ({what})")
            x, has = seen(front, job, had, area)
            if what == "past":
                x["row"] = row(area)
                ctx.ask(f"/packs/ui?show=true&detail=area:{area}", "POST")
                time.sleep(3)
                x["frame"] = ctx.window("difference-older-data")
                with front.lock:
                    front.count()
                ctx.ask(f"/areas/rows/action?id=area:{area}&action={urllib.parse.quote('Download again')}", "POST", 120)
                x["again"] = seen(front, ctx.whole(area, "circle A asked for again"), had, area)[0]
                x["again"]["row"] = row(area)
                ctx.ask("/packs/ui?show=false&detail=", "POST")
            elif x["changed"]:
                x["servedAt"] = (ctx.ask(f"/areas/cells?id={area}&tile=osm/{x['changed']}", timeout=120).get("servedAt") or {}).get("version")
                x["grown"] = (stored_size(has, x["changed"], version) or 0) - (stored_size(had, x["changed"]) or 0)
                with urllib.request.urlopen(f"http://127.0.0.1:{ctx.dev.port}/osm/{x['changed']}.pbf?t={ctx.dev.token}", timeout=60) as a:
                    data = a.read()
                x["marked"] = DIFFERENCE_LAYER in (gzip.decompress(data) if data[:2] == b"\x1f\x8b" else data)
            r[what] = {"servedAt": None, "grown": None, "marked": False, **x}
        ctx.look(14)  # the pinned server itself has no elevation at the view's place
    bad = difference_problems(r)
    for k in ("tiles", "low"):
        r["older"][k] = r["older"][k][:5]
    return {**r, "error": "; ".join(bad) or None, "ok": not bad}
# end T583b


# T618
OPENS_BLOCKS = 12000  # asked of the fixture, which rounds up to a square of ground and its margin
OPENS_LEAST = 15000  # the blocks the store then holds at least
OPENS_ROWS_MS = 1000
OPENS_COUNTED_MS = 20000  # until every row is counted: 3 to 5 s; asking for the whole blocks of the large area as well took over a minute
OPENS_SHARE = 0.1  # of the time the sheet is open, for the counts
OPENS_COUNTING = "Counting the map tiles"
OPENS_BUILDING = "Building"
OPENS_REMOVED = 12  # finished areas removed while the sheet is open, one every OPENS_PAUSE_S: each takes blocks away
OPENS_PAUSE_S = 4
OPENS_DELAY_S = 0.4  # before each tile's answer: circle W then takes over a minute
OPENS_HELD_FROM = 60  # percent of that download from which every count is held back, so that its end is met by a slow one
OPENS_STILL_S = 15  # the longest that its row may say one percent; a round of counts over this store rests for about a minute


def opens_problems(r):
    """What was wrong with the openings of Offline maps over a large store."""
    bad = []
    if r["made"]["blocks"] < OPENS_LEAST:
        bad.append(f"the store holds {r['made']['blocks']} blocks")
    for name, o in r["openings"].items():
        if o["rowsMs"] is None or o["rowsMs"] >= OPENS_ROWS_MS:
            bad.append(f"{name}: the first rows after {o['rowsMs']} ms")
        if o["countedMs"] is None:
            bad.append(f"{name}: never counted to the end")
        elif o["countedMs"] >= OPENS_COUNTED_MS:
            bad.append(f"{name}: all counted after {o['countedMs']} ms")
        for row, said in o["said"].items():
            if name == "busy" and row not in r["final"]:
                continue  # it says that it is being removed
            want = r["final"].get(row, r["before"].get(row))
            said = [s for s in said if s != OPENS_BUILDING]  # its routes are made after a start and as a neighbour goes: work that runs, not a count
            if not said or said[-1] != want or set(said) - {want, OPENS_COUNTING}:
                bad.append(f"{name}: {row} said {said}, and its finished count says {want!r}")
    if OPENS_COUNTING not in r["openings"]["first"]["said"].get(r["large"], []):
        bad.append("first: the large area did not say that it was being counted")
    if OPENS_COUNTING in r["openings"]["second"]["said"].get(r["large"], []):
        bad.append("second: the large area's count was not remembered")
    busy = r["openings"]["busy"]
    if busy["countMs"] >= OPENS_SHARE * busy["openMs"]:
        bad.append(f"busy: counts took {busy['countMs']} of {busy['openMs']} ms")
    if len(r["before"]) - len(r["final"]) != OPENS_REMOVED:
        bad.append(f"busy: {len(r['before'])} rows before the removals and {len(r['final'])} after")
    return bad + percent_problems(r["running"])


def percent_problems(run):
    """What was wrong with the percent of a download's row: [run] `figures`, [seconds, percent] whenever it changed, and `end`, when it was last read."""
    at, figures = [s for s, _ in run["figures"]], [p for _, p in run["figures"]]
    bad = []
    if len(figures) < 5:
        bad.append(f"running: the row said only {figures}")
    if any(b < a for a, b in zip(figures, figures[1:])):
        bad.append(f"running: the percent fell back: {figures}")
    still = max((b - a for a, b in zip(at, at[1:] + [run["end"]])), default=0)
    if still >= OPENS_STILL_S:
        bad.append(f"running: the percent stood still for {still:.0f} s: {run['figures']}")
    if run["countMs"] >= OPENS_SHARE * run["openMs"]:
        bad.append(f"running: counts took {run['countMs']} of {run['openMs']} ms")
    # From the first percent on: Downloading, then only Saved and Building. It is saved for a moment before its routes are begun: the run that builds them looks now and then.
    loads = [s.startswith("Downloading") for s in run["said"]]
    said = run["said"][loads.index(True):] if any(loads) else []
    after = said[next((i for i, s in enumerate(said) if not s.startswith("Downloading")), len(said)):]
    if run["state"] != "done" or not run["held"] or after[-1:] != ["Saved"] or set(after) - {"Saved", OPENS_BUILDING}:
        bad.append(f"running: ended {run['state']} (counts held: {run['held']}), and after its percents the row said {after}")
    return bad


def step_list_opens(ctx):
    """T618: Offline maps over a store of many blocks with one very large unfinished area and twenty small finished ones, all made up on the phone: the
    first rows on a first and a second opening, by the phone's clock; what each row said until it was counted, against its finished count; and what the
    counts take while blocks go, as areas are removed under the open sheet; and the percent of a slow download's row. The first opening is of an app just started, its index whole; for the frame of
    the rows that wait, another first one has its counts held back, so no time is read of it."""
    r = {"frames": [], "openings": {}}
    ctx.only()

    def rows():
        def still():
            now = {x["id"]: x.get("stateLine") or x["state"] for x in ctx.ask("/areas/rows", timeout=600)["rows"] if x["section"] == "yours"}
            return None if OPENS_BUILDING in now.values() else now
        return ctx.until("no routes being made", still, 180, 2)

    def newest():
        return ctx.ask("/areas/opens")["openings"][-1]

    def opened(name, meanwhile=None, held_ms=0):
        ctx.ask(f"/areas/counts?holdMs={held_ms}", "POST")
        ctx.ask("/packs/ui?show=true", "POST")
        ctx.until("the rows", lambda: newest()["rowsMs"] is not None, 120)
        if held_ms:
            time.sleep(1.0)
            r["frames"].append(ctx.window("list-opens-" + name))
            ctx.ask("/areas/counts?holdMs=0", "POST")
        ctx.until("the counts", lambda: newest()["countedMs"] is not None, 300)
        if meanwhile:
            meanwhile()
        time.sleep(3.0)
        r["frames"].append(ctx.window(f"list-opens-{name}-counted"))
        o = newest()
        ctx.ask("/packs/ui?show=false", "POST")
        r["openings"][name] = {k: o[k] for k in ("rowsMs", "countedMs", "openMs", "reads", "readMs", "countMs", "said", "first")}

    def running():
        """A circle's slow download under the open sheet: the percent its row says, by this PC's clock."""
        with Slow(ctx, OPENS_DELAY_S):
            area = ctx.ask("/areas/download?parts=before&made=1&state=partial&" + ctx.query("W"), "POST", 120)["id"]
            ctx.ask("/packs/ui?show=true", "POST")
            ctx.until("the counts", lambda: newest()["countedMs"] is not None, 300)
            ctx.ask(f"/areas/{area}/retry", "POST", 120)
            t0, end, figures, held = time.time(), None, [], False
            while time.time() - t0 < 600:
                d = ctx.ask("/areas/download")
                said = newest()["said"].get("area:" + area) or [""]
                now = round(time.time() - t0, 1)
                m = re.fullmatch(r"Downloading: (\d+)%", said[-1])
                if m:
                    end = now
                    if not figures or figures[-1][1] != int(m[1]):
                        figures.append([now, int(m[1])])
                        if len(figures) == 5:
                            r["frames"].append(ctx.window("list-opens-running"))
                if figures and figures[-1][1] >= OPENS_HELD_FROM and not held:
                    held = ctx.ask("/areas/counts?holdMs=3000", "POST")  # a count of the finished area takes this long at least, as a very large one's does
                if d.get("id") == area and d.get("state") in ENDED:
                    break
                time.sleep(0.5)
            else:
                raise RuntimeError(f"the slow download did not end: {figures}")
            time.sleep(8.0)  # twice what a held count takes and more
            r["frames"].append(ctx.window("list-opens-ended"))
            o = newest()
            ctx.ask("/areas/counts?holdMs=0", "POST")
            ctx.ask("/packs/ui?show=false", "POST")
            return {"held": bool(held), "figures": figures, "end": end or 0, "state": d["state"], "said": o["said"].get("area:" + area), "openMs": o["openMs"], "countMs": o["countMs"], "readMs": o["readMs"]}

    made = ctx.ask(f"/areas/fixture/large?blocks={OPENS_BLOCKS}&part=85&small=20", "POST", 900)
    r["made"] = {"blocks": made["blocks"], "asked": made["large"]["asked"], "ms": made["ms"]}
    r["large"] = "area:" + made["large"]["id"]
    ctx.dev.restart()
    ctx.until("the tiles listed", lambda: ctx.ask("/areas/opens")["listed"], 120)  # not ctx.ready(): GET /areas counts every area, and the opening were no first one
    time.sleep(5.0)  # the start's other work
    opened("first")
    opened("second")
    ctx.ask("/areas/counts?forget=1", "POST")
    opened("counting", held_ms=3000)
    r["before"] = rows()

    def remove():
        for area in made["small"][:OPENS_REMOVED]:
            ctx.ask(f"/areas/{area}", "DELETE", 300)
            time.sleep(OPENS_PAUSE_S)
    opened("busy", remove)
    r["final"] = rows()
    r["running"] = running()
    ctx.clear()
    bad = opens_problems(r)
    return {**r, "error": "; ".join(bad) or None, "ok": not bad}
# end T618


# T620
WHOLE_BLOCKS = 27000  # asked of the fixture; the store then holds 85 of 100 of its area's blocks beside circles W and E
WHOLE_LEAST = 20000
WHOLE_WAIT_MS = 1000  # for one route or one query, in `WholeBlocks`
WHOLE_BEHIND = {"dystopo-whole-blocks", "dystopo-search", "dystopo-area-routing"}  # threads nobody waits for: they count and build beside the asks
WHOLE_MADE = (376 + 20, 767 + 12)  # a z11 square far inside the made-up area (`ManyBlocks`), whole
WHOLE_DELAY_S = 0.6  # before each tile's answer, so that circle E is on its way for a minute and more
WHOLE_LANDING = 4  # rounds of asks while tiles land
WHOLE_ROUNDS = 12  # and as many at most, as a round can be over before the next tile is counted
WHOLE_MORE = 4  # map blocks of the made-up area that land at once before the slow download; one more does while it runs
WHOLE_LOOKS = 100  # at most, for those: it has some 1,600
WHOLE_BOX_S = 40  # for the search box to know what it has
WHOLE_DENIED = ("tiles-only", "no-map")  # `MapCoverage` of a place that the phone has no map of


def tile_point(x, y, z=11):
    """The latitude and longitude of tile coordinates, which may lie inside a tile."""
    n = 1 << z
    return math.degrees(math.atan(math.sinh(math.pi * (1 - 2 * y / n)))), x / n * 360 - 180


def waited(before, after):
    """The ms that threads somebody waits for were in `WholeBlocks` between two reads of `picks.whole` of `GET /holdings`; None: an app from before T620, which does not say."""
    if before is None or after is None:
        return None
    ms = lambda w: {k: v["ms"] for k, v in w["waits"].items() if k not in WHOLE_BEHIND}
    was = ms(before)
    return round(sum(v - was.get(k, 0) for k, v in ms(after).items()), 1)


def route_answer(j):
    """What a route answers over made-up tiles, which have no path; None where it says that there is no map or only its tiles (`routeSentence`): T620's fault itself."""
    if j.get("route"):
        return "a route"
    said = j.get("message") or j.get("error")
    return None if j.get("reason") in WHOLE_DENIED or re.search(r"need an offline map|no( offline)? map", said or "", re.I) else said


def whole_problems(r):
    """What was wrong with the routes and queries over a large unfinished area. An app that does not tell its waits is judged by the asks' own times."""
    bad = []
    if r["made"]["blocks"] < WHOLE_LEAST:
        bad.append(f"the store holds {r['made']['blocks']} blocks")
    for a in r["asks"]:
        what = f"{a['when']}: the {a['what']}"
        if a["waitMs"] is not None and a["waitMs"] >= WHOLE_WAIT_MS:
            bad.append(f"{what} waited {a['waitMs']} ms for the whole blocks")
        if a["waitMs"] is None and a["ms"] >= WHOLE_WAIT_MS * 10:
            bad.append(f"{what} took {a['ms']} ms, and this app does not tell its wait for the whole blocks")
        if a["got"] is None:
            bad.append(f"{what} found nothing")
    for when in ("start", "landing"):
        lacks = {"route", "place", "route in the large area", "query in the large area"} - {a["what"] for a in r["asks"] if a["when"] == when}
        if lacks:
            bad.append(f"{when}: not asked: {', '.join(sorted(lacks))}")
    if r["landed"] < WHOLE_LANDING:
        bad.append(f"tiles landed between {r['landed']} of the asks only")
    for name in ("W", "large"):
        codes = [code for _, code in r["box"].get(name) or []]
        if set(codes) & set(WHOLE_DENIED) or codes[-1:] != ["vector"]:
            bad.append(f"the search box over the area {name} said {codes} after the start")
    if r["tells"]:
        rest = [x for x in r["inside"] if x["when"] == "rest"]
        if not rest:
            bad.append("no tile landed inside the large area")
        for x in r["inside"]:
            if x["squares"] < 1 or x["whole"][1] - x["whole"][0] != x["squares"]:
                bad.append(f"{x['when']}: {x['squares']} blocks landed inside the large area, and its whole ones went {x['whole']}")
        for x in rest:
            if not x["squares"] <= x["looks"][1] - x["looks"][0] <= WHOLE_LOOKS:
                bad.append(f"{x['squares']} blocks landed inside the large area, and the looks went {x['looks']}")
        for when in ("start", "landing"):
            if (((r["whole"].get(when) or {}).get("counted") or {}).get(r["made"]["id"]) or {}).get("tookMs") is None:
                bad.append(f"{when}: the count of the large area does not tell its time")
    return bad


def step_whole_blocks(ctx):
    """T620: a store with one very large unfinished area (made up, as `list-opens` has it) and circle W, all there but not finished either: a route inside W, a
    place of W, and a route and a query inside the large area, each asked first of all after a start and again while the tiles of circle E land. Of each its time and
    how long it was in `WholeBlocks`, with all that this tells (`picks.whole`) after it. What the search box says over W and over the large area from the start on. And
    blocks that land inside the large area: how many of its blocks are looked at again. Runs against an app from before T620 too: then `waitMs` is null and nothing lands inside."""
    r, find = {"asks": [], "box": {}, "looking": {}, "png": {}, "landed": 0, "whole": {}, "inside": []}, Search(ctx)
    a, b = USE_IN_W
    x, y = WHOLE_MADE
    c, d = tile_point(x + 0.3, y + 0.3), tile_point(x + 0.7, y + 0.7)

    def whole():
        return ctx.ask("/holdings", timeout=300)["picks"].get("whole")

    def restarted():
        ctx.dev.restart()
        ctx.until("the tiles listed", lambda: ctx.ask("/areas/opens")["listed"], 120, 0.2)  # not ctx.ready(): GET /areas counts every area

    def asked(when, what, path, method, read):
        was, t0 = whole(), time.time()
        st, j, err = ctx.dev.call(path, method, 330)
        ms = round((time.time() - t0) * 1000)
        now = whole()
        one = {"when": when, "what": what, "ms": ms, "waitMs": waited(was, now), "status": st, "got": read(j or {}), "error": err}
        if now:
            one["looks"], one["whole"] = now["looks"] - was["looks"], now
        r["asks"].append(one)
        return one

    def route(when, name, p, q, read):
        out = asked(when, name, f"/route?from={p[0]:.5f},{p[1]:.5f}&to={q[0]:.5f},{q[1]:.5f}&mode=hike&wait=300000", "POST", read)
        ctx.ask("/route/clear", "POST")
        return out

    def in_w(when):
        return route(when, "route", a, b, lambda j: (j.get("route") or {}).get("distanceM"))

    def in_large(when):  # the made-up tiles have no path and no name: the answer is that there is none, never that there is no map
        return route(when, "route in the large area", c, d, route_answer)

    def place(when):
        lat, lon = CIRCLES["W"]
        return asked(when, "place", f"/search?q={SHARDS_NAMES['W']}&lat={lat}&lon={lon}&limit=20", "GET",
                     lambda j: next((h["name"] for h in j.get("hits") or [] if h["name"] == SHARDS_NAMES["W"] and h.get("source") != "cache"), None))

    def query(when):
        return asked(when, "query in the large area", f"/search?q={SHARDS_NAMES['W']}&lat={c[0]:.5f}&lon={c[1]:.5f}&limit=20", "GET",
                     lambda j: j.get("coverage") if j.get("coverage") == "vector" else None)

    def box(name, at):
        """What the search box says over [at] from the start of the app on, each code with its second, and its look while it says that it is still looking."""
        def camera():
            return ctx.dev.call(f"/camera?lat={at[0]:.5f}&lon={at[1]:.5f}&zoom=13", "POST", 30)[0] == 200
        coverage = lambda: ctx.ask("/search/status")["ui"]["coverage"]
        ctx.until("the camera", camera, 60)
        ctx.dev.restart()
        t0, said = time.time(), []
        ctx.until("the camera after the start", camera, 60, 0.1)
        ctx.ask("/search/ui?focus=1&q=&wait=0", "POST")
        while time.time() - t0 < WHOLE_BOX_S:
            code = coverage()
            if code and (not said or said[-1][1] != code):
                said.append([round(time.time() - t0, 1), code])
            if code == "looking" and name not in r["looking"]:
                path = ctx.window(f"whole-blocks-looking-{name}")
                r["looking"][name] = path if coverage() == "looking" else f"over before the frame was taken: {path}"
            if code == "vector":
                break
            time.sleep(0.1)
        r["box"][name] = said
        r["looking"].setdefault(name, "the look ended too soon to be caught" if said else "the box said nothing")
        r["png"][name] = ctx.window(f"whole-blocks-box-{name}")
        ctx.ask("/search/ui?focus=0", "POST")

    def inside(when, squares):
        """Blocks land inside the large area; an app from before T620 has no such route."""
        if r["tells"]:
            r["inside"].append({"when": when, **ctx.ask(f"/areas/fixture/large?id={made['large']['id']}&more={squares}", "POST", 330)})
            r["whole"][f"{when}, inside"] = whole()

    ids = ctx.only("W")
    ctx.ask(f"/camera?lat={CIRCLES['W'][0]}&lon={CIRCLES['W'][1]}&zoom=13", "POST")
    ctx.ask(f"/areas/fixture/state?id={ids['W']}&as=closed", "POST")
    made = ctx.ask(f"/areas/fixture/large?blocks={WHOLE_BLOCKS}&part=85", "POST", 900)
    r["made"] = {"id": made["large"]["id"], "blocks": made["blocks"], "asked": made["large"]["asked"], "ms": made["ms"]}
    r["tells"] = whole() is not None
    try:
        # What is made once, the pieces under the route and the shards of the names, is there before anything is measured.
        ctx.until("the place in the shards", lambda: find.listed(SHARDS_NAMES["W"]), 900, 2)
        in_w("before")
        in_large("before")
        r["asks"].clear()

        box("W", CIRCLES["W"])
        box("large", tile_point(x + 0.5, y + 0.5))
        restarted()  # each first ask is of an app just started
        in_w("start")
        restarted()
        place("start")
        restarted()
        in_large("start")
        restarted()
        query("start")
        if r["tells"]:
            ctx.ask(f"/areas/fixture/large?id={made['large']['id']}&more=0", "POST", 330)  # the whole area counted, by whoever began it
            r["whole"]["start"] = whole()
            inside("rest", WHOLE_MORE)

        with Slow(ctx, WHOLE_DELAY_S):
            area = ctx.ask("/areas/download?parts=before&made=1&state=partial&" + ctx.query("E"), "POST", 120)["id"]
            ctx.ask(f"/areas/{area}/retry", "POST", 120)

            def done():
                j = ctx.ask("/areas/download")
                return (j.get("done") or 0) if j.get("id") == area and j.get("state") not in ENDED else None
            at = ctx.until("circle E at work", lambda: (lambda n: n if n and n > 5 else None)(done()), 120, 0.2)
            r["progress"] = [at]
            while r["landed"] < WHOLE_LANDING and len(r["progress"]) <= WHOLE_ROUNDS and at is not None:
                for ask in (in_w, place, in_large, query):
                    ask("landing")
                now = done()
                r["landed"] += now is not None and now > at
                at = now
                r["progress"].append(now)
            r["whole"]["landing"] = whole()
            inside("landing", 1)  # after the asks: it looks at every block of the area, which they would find done
            if r["inside"]:
                r["inside"][-1]["circleE"] = [at, done()]
            if done() is not None:
                ctx.ask("/areas/download", "DELETE")
                ctx.until("the Cancel", lambda: done() is None, 120)
    finally:
        ctx.ask("/route/clear", "POST")
        ctx.ask("/search/clear", "POST")
        ctx.clear()
    bad = whole_problems(r)
    return {**r, "error": "; ".join(bad) or None, "ok": not bad}
# end T620


# T578e
# A drive from the road along Lake McDonald, in circle D, to Longmire in circle W, some 1,000 km: the maps do not touch, so it goes over
# the major roads between them.
JOINED_DRIVE = ((48.6000, -113.8890), (46.7500, -121.8120))
JOINED_M = 1_000_600  # its length with every piece, by the same tiles on the PC
JOINED_ROUNDS = 8  # RouteSteps.MOST_ROUNDS
JOINED_COLLECTIONS = 32  # PlanHeap.MOST_COLLECTIONS
JOINED_GOES = 4  # how often the drive is asked until it asks for no piece
ROADS_Z = 7  # RoadsLayer.ZOOM
ROADS_MARGIN = 0  # RoadsLayer.MARGIN: an area at z7 alone is its box's tiles, listed on the phone and never by the server


def between_box():
    """The box round circles D and W, whose z7 tiles hold the major roads between the two."""
    a, b = circle_box("D"), circle_box("W")
    return [min(a[0], b[0]), min(a[1], b[1]), max(a[2], b[2]), max(a[3], b[3])]


def between_tiles():
    """(x0, y0, x1, y1): every z7 tile that the download of [between_box] may ask for, the app's margin with them."""
    w, s, e, n = between_box()
    side = 1 << ROADS_Z
    x0, x1 = (int((lon + 180) / 360 * side) for lon in (w, e))
    y0, y1 = (int((1 - math.asinh(math.tan(math.radians(lat))) / math.pi) / 2 * side) for lat in (n, s))
    return x0 - ROADS_MARGIN, y0 - ROADS_MARGIN, x1 + ROADS_MARGIN, y1 + ROADS_MARGIN


def between_problems(server, fetch=fetched):
    """The z7 tiles between the circles that [server] lacks, by `GET /live/sources`, which fetches none."""
    x0, y0, x1, y1 = between_tiles()
    url = f"{on_pc(server)}/live/sources?bbox={tiles_box(ROADS_Z, x0, y0, x1, y1)}&dz=0&oz={ROADS_Z}"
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
    """Why `joined` is skipped here, or None: asked before the part deletes anything."""
    return "; ".join(ground_problems(ctx.server, ["D", "W"], fetch) or between_problems(ctx.server, fetch)) or None


def areas_routing(status):
    """{area id: how its routes are}, of the app's `GET /route/status`."""
    return {x.get("area"): x.get("status") for x in (status.get("areaRouting") or {}).get("areas") or []}


def long_drive(ctx, a, b, limit=600, quiet_s=8):
    """The drive asked, and the card read until neither it nor a build has been at work for [quiet_s]."""
    def status():
        return ctx.ask("/route/status")

    def card():
        x = ctx.ask("/route?wait=0") or {}
        says = (x.get("ui") or {}).get("says") or {}
        return (x.get("ui") or {}).get("phase"), [says.get("heading"), says.get("line")], x.get("route") or {}

    import threading
    ctx.ask("/route/clear", "POST")
    was, says, t0, rest, over = made(status()["pieces"]), [], time.time(), None, False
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
            "how": join.get("how"), "hope": join.get("hope"), "routeMs": join.get("routeMs"), "room": join.get("room"), "straight": (join.get("join") or {}).get("straight"), "handovers": (join.get("join") or {}).get("handovers"), "built": made(now["pieces"]) - was, "areas": sorted(set(areas_routing(now).values()), key=str)}


def joined_heap(x):
    """How near a drive's last plan came to the end of the heap: past [JOINED_COLLECTIONS] the app counts and collects no more."""
    room = x.get("room") or {}
    return {"collections": room.get("collections"), "limit": JOINED_COLLECTIONS, "refusedBytes": room.get("refusedBytes")}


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
    x0, y0, x1, y1 = between_tiles()
    if r["roadsTiles"] != (x1 - x0 + 1) * (y1 - y0 + 1):
        out.append(f"the download took {r['roadsTiles']} tiles of the major roads, {(x1 - x0 + 1) * (y1 - y0 + 1)} were looked for")
    if r["hostFetches"] is None:
        out.append("the server does not say how many tiles it took from the public map host (GET /stats)")
    elif r["hostFetches"]:
        out.append(f"the server took {r['hostFetches']} tiles from the public map host")
    if [s for s in whole["plans"] if "asked" in s]:  # else two unfinished drives are held against each other
        out.append(f"with every piece there: the drive still asked for pieces after {r['goes']} goes: {whole['plans']}")
    if r["left"]:
        out.append(f"{r['left']} pieces were left when all were to be gone")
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
        elif not any(s.get("rule") == 4 for s in asked):  # the second search, over the missing blocks, named none, or was not made
            out.append(f"{what}: no round was of the blocks of the way hoped for (rule 4): {x['plans']}")
        if any(s.get("rule") not in (1, 2, 3, 4) for s in asked):  # RouteSteps: what was met, the route's own blocks, the likeliest others, those of the way hoped for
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


def joined_ready(ctx, *names):
    """Circles [names] and the major roads between D and W on the phone, their routes ready, and no server set from here on: ({name: area id}, the tiles of the roads)."""
    ids = ctx.only(*names)
    w, s, e, n = between_box()
    ring = ";".join(f"{lat:.4f},{lon:.4f}" for lat, lon in ((s, w), (s, e), (n, e), (n, w), (s, w)))
    area = ctx.ask(f"/areas/download?parts=before&state=partial&ring={ring}&minZoom={ROADS_Z}&maxZoom={ROADS_Z}&name=T578e%20roads", "POST", 120)["id"]
    ctx.ask(f"/areas/{area}/retry", "POST", 120)
    roads = ctx.whole(area, "the major roads", 300)
    ctx.ask("/route/areas/reset?files=1", "POST", 60)  # a piece of an earlier step would answer too
    ctx.until("the graph of the major roads", lambda: (ctx.ask("/route/status").get("roads") or {}).get("state") == "held", 600, 1.0)
    for i in ids.values():
        ctx.ask(f"/areas/fixture/graph-stale?id={i}&holdMs=0&ask=1", "POST")
    ctx.until("the routes of both circles", lambda: all(areas_routing(ctx.ask("/route/status")).get(i) == "ready" for i in ids.values()), 900, 1.0)
    ctx.ask("/settings?server=", "POST")  # the direct sources are off: the phone alone
    return ids, roads.get("planned")


def joined_holes(ctx, ids):
    """Every piece that a drive between the circles [ids] can meet deleted: (how many blocks, how many pieces were left all the same)."""
    own = set().union(*(blocks_under(x["bounds"]) for x in ctx.tile_areas() if x["id"] in ids.values()))
    holes = sorted(own | beside(own) | beside(beside(own)))
    n = ctx.ask(f"/areas/fixture/pieces?do=hole&blocks={','.join(holes)}", "POST")["blocks"]
    return n, ctx.ask("/route/status")["pieces"]["blocks"]


def step_joined(ctx):
    """A drive between two downloaded areas that lie apart, over the major roads: with every piece there that it can meet, which is so once
    a go of it asks for none; then with all of them missing, twice, as the first time a piece of changed tiles on the way may have the card
    plan again by itself. Each time it ends at the same length. No server is set meanwhile: it would plan what the phone cannot."""
    fetches = host_fetches(ctx.server)
    a, b = JOINED_DRIVE
    r = {"left": 0}
    try:
        ids, r["roadsTiles"] = joined_ready(ctx, "D", "W")
        for go in range(1, JOINED_GOES + 1):
            r["whole"], r["goes"] = long_drive(ctx, a, b), go
            if not [s for s in r["whole"]["plans"] if "asked" in s]:
                break
        for what in ("missing", "again"):
            r["holes"], left = joined_holes(ctx, ids)
            r["left"] = max(r["left"], left)
            r[what] = long_drive(ctx, a, b)
            r[what]["png"] = ctx.window(f"joined-{what}")
        r["heap"] = {what: joined_heap(r[what]) for what in ("whole", "missing", "again")}
        r["pieces"] = {k: ctx.ask("/route/status")["pieces"].get(k) for k in ("blocks", "files", "holes")}
    finally:
        pin_server(ctx, ctx.server)
        ctx.ask("/route/clear", "POST")
    now = host_fetches(ctx.server)
    r["hostFetches"] = None if fetches is None or now is None else now - fetches
    bad = joined_problems(r)
    return {**r, "error": "; ".join(bad) or None, "ok": not bad}
# end T578e


# T628
class FaultyServer:
    """A server on this PC that misbehaves, for the phone at [url]. how(path) says what becomes of a request: "silent", accepted and never
    answered, until the phone closes it; "refuse", closed at once without an answer; anything else, answered as [server] does. It may be
    replaced while this runs, as for a server that is away for some seconds. [log]: each request, its time, and when the phone gave it up."""

    def __init__(self, how=lambda path: "silent", server=None, port=0):
        self.how, self.log, upstream, me = how, [], server and on_pc(server), self

        class Handler(http.server.BaseHTTPRequestHandler):
            protocol_version = "HTTP/1.1"

            def do_GET(self):
                at = {"path": self.path, "at": time.time(), "how": me.how(self.path), "closed": None}
                me.log.append(at)
                if at["how"] in ("silent", "refuse"):
                    self.close_connection = True
                    if at["how"] == "silent":
                        try:
                            self.connection.recv(1)  # a GET sends no more: this ends when the phone closes the connection, or [__exit__] does
                        except OSError:
                            pass
                        at["closed"] = time.time()
                    return
                try:
                    with urllib.request.urlopen((upstream or "http://127.0.0.1:0") + self.path, timeout=90) as r:
                        status, kind, body = r.status, r.headers.get("Content-Type"), r.read()
                except urllib.error.HTTPError as e:
                    status, kind, body = e.code, e.headers.get("Content-Type"), e.read()
                except OSError as e:
                    status, kind, body = 502, "text/plain", str(e).encode()
                self.send_response(status)
                self.send_header("Content-Type", kind or "application/octet-stream")
                self.send_header("Content-Length", str(len(body)))
                self.end_headers()
                self.wfile.write(body)

            def log_message(self, *_):
                pass

        class Server(http.server.ThreadingHTTPServer):
            daemon_threads, block_on_close = True, False

            def handle_error(self, request, address):  # the phone closed a connection while it was written to
                pass
        self.server = Server(("127.0.0.1", port), Handler)
        self.url = f"http://10.0.2.2:{self.server.server_address[1]}"

    def asked(self, path="/route?"):
        return [x for x in self.log if x["path"].startswith(path)]

    def __enter__(self):
        threading.Thread(target=self.server.serve_forever, daemon=True).start()
        return self

    def __exit__(self, *_):
        self.server.shutdown()
        self.server.server_close()


BLINK_AT = 100  # tiles the phone was given before its server goes: a download at work, and most of circle A is still to come
BLINK_AWAY_S = 2.0
OUTAGE_AWAY_S = 4.0  # at least, and then until the phone has marked its server down: a connect to a closed port takes it 2 to 3 s to fail, so no fixed time is sure to bring the mark
OUTAGE_MOST_S = 20.0  # no mark by then: the server comes back and the step is red
AWAY_MOST_S = 75  # Reconciler.MOST_AWAY_MS, 60 s, and the last tries: a connect may take 3 s
AWAY_LEAST_S = 20  # sooner, and the phone did not wait for its server
AWAY_LINE = "Paused: the network stopped answering"  # OfflineMapList.stopLine


def tiles_asked(stub):
    return [x for x in stub.log if re.match(r"/(osm|dem)/\d+/", x["path"])]


def blink_problems(r):
    """What the downloads got wrong whose server was away for some seconds, and one whose server did not come back (tools/test_areas_part.py)."""
    out, g = [], r["gone"]
    for what in ("blink", "outage"):
        b = r[what]
        if not b["after"]:
            out.append(f"{what}: no tile was asked for after the server was back: it was not away in the middle of the download")
        if not b["errors"]:
            out.append(f"{what}: the phone did not notice that its server was away")
        if b["state"] != "done":
            out.append(f"{what}: the download ended {b['state']}, {b['endS']} s after the server went: {b['error']}")
        elif not stands_whole(b["stands"]):
            out.append(f"{what}: the area is not whole: {json.dumps(b['stands'])[:300]}")
        if AWAY_LINE in b["says"]:
            out.append(f"{what}: the row said {AWAY_LINE!r}")
    if not r["outage"]["backoffSkips"]:
        out.append(f"outage: the phone did not mark its server down in {r['outage'].get('awayS')} s, so nothing waited for it")
    if g["state"] != "partial" or g["line"] != AWAY_LINE:
        out.append(f"gone: the download ended {g['state']}, its row {g['line']!r}: {g['error']}")
    if not AWAY_LEAST_S <= g["endS"] <= AWAY_MOST_S:
        out.append(f"gone: it paused {g['endS']} s after the server went, not within {AWAY_LEAST_S} to {AWAY_MOST_S} s")
    return out


def step_net_blink(ctx):
    """A download whose server is away for 2 s in its middle, or until the phone has marked it down, ends whole, without a pause; one whose server does not come back
    pauses a minute later, with the words it always had."""
    def line(area):
        return next((x.get("stateLine") or x.get("state") for x in ctx.ask("/areas/rows", timeout=120)["rows"] if x.get("recordId") == area), None)

    def counts():
        f = ctx.ask("/online").get("fetcher") or {}
        return {k: f.get(k) or 0 for k in ("errors", "backoffSkips")}

    def run(what, away_s, marked_by=None):
        """Circle A while its server goes at [BLINK_AT] tiles; it is back [away_s] s later, never where None. With [marked_by] it stays away
        until a tile has waited for its mark, [marked_by] s at most."""
        ctx.clear()
        first = FaultyServer(lambda path: "relay", ctx.server)
        port = first.server.server_address[1]
        again = None
        try:
            with first:
                pin_server(ctx, first.url)
                ctx.until("the server behind a port online", lambda: (lambda f: f.get("server") == first.url and f.get("state") == "online")(ctx.ask("/online").get("fetcher") or {}), 60)
                area = ctx.ask("/areas/download?parts=before&made=1&state=partial&" + ctx.query("A"), "POST", 120)["id"]
                before = counts()
                ctx.ask(f"/areas/{area}/retry", "POST", 120)
                ctx.until(f"{BLINK_AT} tiles", lambda: len(tiles_asked(first)) >= BLINK_AT, 120, 0.02)
                went, given = time.time(), len(tiles_asked(first))
                first.how = lambda path: "refuse"  # the connections the phone holds open outlive the port: they end with their next request
            # the port is closed: a connect is refused
            if away_s is not None:
                time.sleep(away_s)
                while marked_by and time.time() - went < marked_by and counts()["backoffSkips"] <= before["backoffSkips"]:
                    time.sleep(0.2)
                again = FaultyServer(lambda path: "relay", ctx.server, port)
                again.__enter__()
            back = time.time()
            says, png = [], None

            def over():
                nonlocal png
                d, now = ctx.ask("/areas/download"), line(area)
                if now not in says:
                    says.append(now)
                if not png and time.time() - went > 12:
                    png = frame(f"net-blink-{what}-waiting")
                return d if d.get("id") == area and d.get("state") in ENDED else None
            d = ctx.until(f"the end of the download, {what}", over, 600, 0.5)
            ended = time.time()
            n = counts()
            x = {"before": given, "after": len(tiles_asked(again)) if again else 0, "awayS": round(back - went, 1), "state": d["state"], "error": d.get("error"),
                 "failed": d.get("failed"), "endS": round(ended - went, 1), "says": says, "line": line(area), "stands": ctx.stands(area), "waitingPng": png,
                 **{k: n[k] - before[k] for k in n}, "recentErrors": (ctx.ask("/online").get("fetcher") or {}).get("recentErrors")}
            x["png"] = frame(f"net-blink-{what}-end", 0.0 if png else 1.5)  # the sheet is open by then: a paused row may go on soon
            return x
        finally:
            if again:
                again.__exit__()
            ctx.ask("/packs/ui?show=false", "POST")
            pin_server(ctx, ctx.server)

    def frame(name, settle_s=1.5):
        ctx.ask("/packs/ui?show=true", "POST")
        time.sleep(settle_s)
        return ctx.window(name)

    r = {"blink": run("blink", BLINK_AWAY_S), "outage": run("outage", OUTAGE_AWAY_S, OUTAGE_MOST_S), "gone": run("gone", None)}
    bad = blink_problems(r)
    return {**r, "error": "; ".join(bad) or None, "ok": not bad}
# end T628


STEPS = {
    "circle-full": step_circle_full,  # T571
    "overlap-remove": step_overlap_remove,  # T571
    "held-view": step_held_view,  # T571
    "clear-restart": step_clear_restart,  # T593
    "blocks-area": step_blocks_area,  # T572a
    "blocks-move": step_blocks_move,  # T572b
    "blocks-move-long": step_blocks_move_long,  # T572b
    "reconcile": step_reconcile,  # T573a
    "grant": step_grant,  # T573b
    "parts-older": step_parts_older,  # T573b
    "unfinished": step_unfinished,  # T573b
    "asks": step_asks,  # T573c
    "edit-shape": step_edit_shape,  # T575
    "list-states": step_list_states,  # T576
    "list-opens": step_list_opens,  # T618
    "whole-blocks": step_whole_blocks,  # T620
    "import-area": step_import_area,  # T585
    "refresh-difference": step_refresh_difference,  # T583b
    "area-readers": step_area_readers,  # T567
    "route-pieces": step_route_pieces,  # T578a
    "server-pieces": step_server_pieces,  # T583a
    "pieces-on-use": step_pieces_on_use,  # T578b
    "pieces-waits": step_pieces_waits,  # T578b
    "pieces-plan": step_pieces_plan,  # T578b
    "joined": step_joined,  # T578e
    "net-blink": step_net_blink,  # T628
    "search-shards": step_search_shards,  # T580
    "search-detail": step_search_detail,  # T580
    "search-box": step_search_box,  # T580
    "search-map": step_search_map,  # T580
    "search-lakes": step_search_lakes,  # T580
    "search-other-server": step_search_other_server,  # T580
}


HALVES = {"grant": ("tiles", "bytes"), "parts-older": ("moved", "public"), "asks": ("trips", "peaks", "roads")}  # what --half runs alone


def names_home(ctx):
    """The end of a run, by an error or Ctrl-C too: name lookup as it was; it stays off while the older app is on the phone, and the line that says so."""
    if ctx.names.found is None:
        return None
    if not ctx.older:
        ctx.names.back()
        return None
    line = f"the older app is still on {ctx.dev.serial}, so its name lookup stays off: that app would read the public map. Install another build or take it off first. {fx.ad.names_on(ctx.dev.serial)}"
    print(line, file=sys.stderr, flush=True)
    return line


def run(ctx, names):
    """The steps [names], and name lookup put back whatever ends them ([names_home])."""
    rep = {}
    try:
        rep = run_steps(ctx, names)
    finally:
        left = names_home(ctx)
        if left:
            rep["namesOff"] = left
    return rep


def run_steps(ctx, names):
    rep = {"schema": 1, "part": "areas", "server": ctx.server, "steps": [], "emuReboots": []}
    found = rep["setup"] = {}
    for step, ground in (("route-pieces", lambda: pieces_ground(ctx)), ("server-pieces", lambda: server_pieces_ground(ctx)), ("joined", lambda: joined_ground(ctx))):  # T578c, T583a, T578e: before anything is deleted
        if step not in names:
            continue
        try:
            why = ground()
            no = {"skipped": why, "error": None, "ok": None}  # the sweep's summary names a skipped step with its reason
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
                s = {"ok": False, "error": f"{type(e).__name__}: {e}"[:500], **({"seen": e.seen} if isinstance(e, Late) else {})}
            if ctx.orphans:
                s["orphans"], ctx.orphans = ctx.orphans, []
            rep["steps"].append({"step": name, **s, "seconds": round(time.time() - t0, 1)})
            if ctx.keep:  # T572b: a tile gone: nothing more is done to this phone, the restore's clear least of all
                return {**rep, "keepPhone": ctx.keep, "restoreProblems": []}
            if ctx.older:  # it would find the public host again
                raise RuntimeError(f"{name} left the older app on the phone, which finds no host by its name until another one is installed")
            ctx.names.back()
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
    ap.add_argument("--old-apk", default="", help="a debug APK of the last published release, for blocks-move and parts-older")
    repo_out = os.path.join(os.path.dirname(HERE), "out")
    ap.add_argument("--dem", default=os.path.join(repo_out, "rainier-dem.pmtiles"), help="T589: the map file the steps over an offline map open, its elevation")
    ap.add_argument("--osm", default=os.path.join(repo_out, "rainier-outdoors.pmtiles"), help="its map tiles")
    ap.add_argument("--long", action="store_true", help="run blocks-move-long too (half an hour)")
    ap.add_argument("--steps", default="", help="comma-separated; default all: " + ", ".join(STEPS))
    ap.add_argument("--half", default="", help="with one step of " + ", ".join(HALVES) + ": the one half of it to run: " + "; ".join(f"{k}: {', '.join(v)}" for k, v in HALVES.items()))
    ap.add_argument("--circle-runs", type=int, default=1, help="times each download or removal is measured")
    ap.add_argument("--open-runs", type=int, default=3, help="cold openings of the held view")
    ap.add_argument("--out", default=os.path.join("out", "areas", "areas.json"))
    a = ap.parse_args(argv)
    try:
        names = parse_steps(a.steps)
        if a.half and (len(names) != 1 or a.half not in HALVES.get(names[0], ())):
            raise ValueError(f"--half {a.half}: no half of --steps {a.steps or '(all)'}")
        if not re.fullmatch(r"emulator-\d+", a.serial):
            raise ValueError("emulators only: the part removes the areas it finds")
        if not re.fullmatch(r"http://10\.0\.2\.2:\d+", a.server):
            raise ValueError(f"--server must be the PC's own, http://10.0.2.2:<port>, not {a.server!r}")
        if a.other_server and (not re.fullmatch(r"http://10\.0\.2\.2:\d+", a.other_server) or a.other_server == a.server):
            raise ValueError(f"--other-server must be another of the PC's own, not {a.other_server!r}")
        if a.old_apk and not os.path.isfile(a.old_apk):
            raise ValueError(f"--old-apk: no file {a.old_apk!r}")
    except ValueError as e:
        ap.error(str(e))
    out_dir = os.path.dirname(os.path.abspath(a.out))
    os.makedirs(out_dir, exist_ok=True)
    try:
        dev = fx.Device(a.serial, a.port)
        attach(dev)
        ctx = Ctx(dev, a.server, out_dir, a.circle_runs, a.open_runs, a.other_server, a.old_apk, a.long)
        ctx.half = a.half
        ctx.map_files = {"dem": a.dem, "osm": a.osm}
        rep = run(ctx, names)
    except Exception as e:
        rep = {"schema": 1, "part": "areas", "steps": [], "error": f"{type(e).__name__}: {e}"[:500]}
    # T572b: a skipped step is not ok and turns nothing red. T583a: one with an error does, also where it was skipped in part.
    good = all(not s.get("error") and (s["ok"] or s.get("skipped")) for s in rep["steps"])
    rep["ok"] = not rep.get("error") and not rep.get("restoreProblems") and good
    if not rep["ok"] and not rep.get("error") and rep.get("restoreProblems") and good:
        rep["error"] = "restore: " + "; ".join(rep["restoreProblems"])
    with open(a.out, "w", encoding="utf-8", newline="\n") as fh:
        json.dump(rep, fh, indent=1)
    print(json.dumps(rep))
    return 0 if rep["ok"] else 1


if __name__ == "__main__":
    sys.exit(main())
