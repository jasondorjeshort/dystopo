#!/usr/bin/env python3
"""T621: the tile cache of the server that the offline areas' device steps use (tools/areas-part.py; the sweep's part `areas`).

That server is cut off from the public map host, so it gives only what its cache holds of the map's version that the cache's
`openfreemap/planet.json` names. The shared cache's moves on every week, by any server that is not cut off, and then holds almost
nothing of it. So the steps' server has a cache of its own, pinned to one version: `out/areas-cache`, outside git, made here.

    python -I tools/areas-cache.py make  [--dir D] [--from CACHE ...] [--version V] [--no-fetch] [--no-elevation]
    python -I tools/areas-cache.py check [--dir D]
    python -I tools/areas-cache.py render --server http://127.0.0.1:Q [--dir D]        # the server that has D as its tile cache
    python -I tools/areas-cache.py record --port P --to http://127.0.0.1:Q --log F     # between the emulator and a server
    python -I tools/areas-cache.py list --log F [--log F2 ...] [--add]

- `make` copies the tiles that tools/areas-tiles.json lists out of another cache (`--from`, by default DYSTOPO_CACHE, else the main
  checkout's; only read) and asks the public host for what is not there: one request at a time, with the devtool's User-Agent. The
  version is the set's own if there is one, else the one of which the other caches hold the most of the list, else the host's current
  one; so it is too when the host has given up the version and tiles of it are lacking. Run again, it completes the set.
- Rendered elevation (`live/`) is copied where the other cache has it. A tile that is not there is no fault of the set: `render`, before the
  steps, has the server make it, and it stays. The server has the set as its whole cache (DYSTOPO_CACHE too), so it changes nothing in
  the shared one; the label letters and geoid grids (`glyphs/`, `geoids/`) are copied for it.
- A set has `areas-cache.json` in it, which `make` writes first. It changes no other folder: it refuses one that has files but not that one,
  and the shared cache with everything in it. So does `check`, since the steps' server writes into the folder it is given.
- `check` prints `version`, `tiles` (of the list, held), `missing` and `ok`; exit 1 when the set is absent or incomplete, with the command
  to run in `why` and how many tiles that asks the public host for (`toFetch`).
- `record` and `list` make the list again: the steps run against `record`'s port, and `list` keeps each map tile that the server's own
  offline maps did not give whole, and each elevation tile they did not give, asked for or counted before a step. A new step or circle needs this (`--add` keeps the old ones). A map
  tile that the set lacks is answered with an error, and listed for that; then `make` gets it, and the step runs again.

Each command prints one JSON object (`record` one line per request to its log). A link into another cache is never made.
"""
import argparse
import concurrent.futures
import contextlib
import gzip
import http.client
import http.server
import json
import math
import os
import re
import shutil
import subprocess
import sys
import time
import urllib.error
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
LIST = os.path.join(HERE, "areas-tiles.json")
SET = os.path.join(os.path.dirname(HERE), "out", "areas-cache")
HOST = "https://tiles.openfreemap.org/planet"  # sources.json `openfreemap`
AGENT = "dystopo-devtool/0.1 (+https://github.com/jasondorjeshort/dystopo)"
KEPT = ("glyphs", "geoids")  # the label letters it serves and the geoid grids it renders elevation with, about 30 MB
PAUSE_S = 0.2  # between two requests to the public host
MAKE = "python -I tools/areas-cache.py make"
MARK = "areas-cache.json"  # in a folder that this tool made
RENDER_S = 900  # for all the elevation that a set lacks: a set with next to none of it took 193 s


def shared_caches():
    """The caches that other servers use: DYSTOPO_CACHE and the main checkout's."""
    p = subprocess.run(["git", "-C", HERE, "rev-parse", "--path-format=absolute", "--git-common-dir"], capture_output=True, text=True)
    main_one = os.path.join(os.path.dirname(p.stdout.strip()), "cache") if p.returncode == 0 else "cache"
    return [c for c in (os.environ.get("DYSTOPO_CACHE"), main_one) if c]


def refusal(folder):
    """Why nothing may be written in [folder], or None: only a folder that this tool made, or one that is absent or empty, is its own to change."""
    def real(p):
        return os.path.normcase(os.path.realpath(p))
    at = real(folder)
    for c in map(real, shared_caches()):
        if at == c or at.startswith(c.rstrip(os.sep) + os.sep):
            return f"{folder} is the shared tile cache, or lies in it: the areas steps have one of their own"
    if os.path.lexists(folder) and not os.path.isfile(os.path.join(folder, MARK)) and (not os.path.isdir(folder) or os.listdir(folder)):
        return f"{folder} was not made by tools/areas-cache.py (it has no {MARK})"
    return None


def packed(tiles):
    """{zoom: "x:y,y0-y1 x:..."} of (z, x, y)."""
    by = {}
    for z, x, y in sorted(set(tiles)):
        runs = by.setdefault(z, {}).setdefault(x, [])
        if runs and runs[-1][1] == y - 1:
            runs[-1][1] = y
        else:
            runs.append([y, y])
    return {str(z): " ".join(f"{x}:" + ",".join(f"{a}" if a == b else f"{a}-{b}" for a, b in runs) for x, runs in xs.items()) for z, xs in by.items()}


def unpacked(by):
    out = []
    for z, text in by.items():
        for column in text.split():
            x, runs = column.split(":")
            for run in runs.split(","):
                a, _, b = run.partition("-")
                out += [(int(z), int(x), y) for y in range(int(a), int(b or a) + 1)]
    return out


def listed(path=LIST):
    """(the map tiles, the elevation tiles) that the steps ask for beside the server's offline maps."""
    with open(path, encoding="utf-8") as f:
        d = json.load(f)
    return unpacked(d["map"]), unpacked(d["elevation"])


def version_of(text):
    """The version a map description names, as the server reads it (LiveTiles.parseOfmTileJson)."""
    template = json.loads(text)["tiles"][0]
    version = template.split("/{z}")[0].rsplit("/", 1)[-1]
    if not re.fullmatch(r"[\w-]+", version) or "{z}" not in template:
        raise ValueError(f"no version in {template}")
    return version


def described(cache):
    """(version, text) of [cache]'s planet.json; (None, None) without a readable one."""
    try:
        with open(os.path.join(cache, "openfreemap", "planet.json"), encoding="utf-8") as f:
            text = f.read()
        return version_of(text), text
    except (OSError, ValueError, KeyError, IndexError, TypeError, AttributeError):
        return None, None


def map_file(cache, version, t):
    return os.path.join(cache, "openfreemap", version, str(t[0]), str(t[1]), f"{t[2]}.pbf")


def unrendered(folder, elevation):
    """Those of [elevation] that [folder] has no rendered tile of."""
    live = os.path.join(folder, "live")
    kinds = os.listdir(live) if os.path.isdir(live) else []
    return [t for t in elevation if not any(os.path.isfile(os.path.join(live, k, str(t[0]), str(t[1]), f"{t[2]}.png")) for k in kinds)]


def state(folder, tiles, elevation=()):
    """What [folder] holds of the list, and in `why` the sentence for one who cannot start: None when it is whole."""
    version, _ = described(folder)
    no = refusal(folder)
    missing = [t for t in tiles if not version or not os.path.isfile(map_file(folder, version, t))]
    why = None
    if not version:
        why = f"there is no set of map tiles for the areas steps in {folder}"
    elif missing:
        why = f"the set of map tiles for the areas steps in {folder} (version {version}) lacks {len(missing)} of {len(tiles)}, such as {'/'.join(map(str, missing[0]))}"
    return {"dir": folder, "version": version, "tiles": len(tiles) - len(missing), "missing": len(missing), "missingTiles": ["/".join(map(str, t)) for t in missing[:10]],
            "elevation": len(elevation) - len(unrendered(folder, elevation)), "elevationListed": len(elevation), "refused": no, "ok": not (no or why), "why": no or why and f"{why}. Make it with: {MAKE}"}


def put(path, data):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    part = f"{path}.{os.getpid()}.part"
    with open(part, "wb") as f:
        f.write(data)
    os.replace(part, path)


class Host:
    """The public map host: one request at a time, each counted. As the server does (LiveTiles.httpGet): 204 and 404 are "no tile there"."""

    def __init__(self, open_url=urllib.request.urlopen, pause_s=PAUSE_S):
        self.open, self.pause_s, self.requests, self.bytes = open_url, pause_s, 0, 0

    def get(self, url):
        if self.requests:
            time.sleep(self.pause_s)
        self.requests += 1
        try:
            with self.open(urllib.request.Request(url, headers={"User-Agent": AGENT, "Accept-Encoding": "gzip"}), timeout=60) as r:
                data = r.read() if r.status == 200 else None
        except urllib.error.HTTPError as e:
            if e.code != 404:
                raise
            data = None
        self.bytes += len(data or b"")
        return gzip.decompress(data) if data and data[:2] == b"\x1f\x8b" else data

    def current(self):
        text = (self.get(HOST) or b"").decode("utf-8")
        return version_of(text), text

    def tile(self, text, z, x, y):
        return self.get(json.loads(text)["tiles"][0].replace("{z}", str(z)).replace("{x}", str(x)).replace("{y}", str(y)))


def best(folder, sources, tiles):
    """The version to go on with: the set's own, else the one of which [sources] hold the most of [tiles]; None when they hold none."""
    held = {}
    for s in sources:
        top = os.path.join(s, "openfreemap")
        for v in os.listdir(top) if os.path.isdir(top) else []:
            if os.path.isdir(os.path.join(top, v)):
                held[v] = sum(any(os.path.isfile(map_file(a, v, t)) for a in sources) for t in tiles)
    return described(folder)[0] or max((v for v in held if held[v]), key=lambda v: (held[v], v), default=None)


def nowhere(folder, sources, tiles, version):
    """The tiles that no cache here has of [version]: what make asks the public host for."""
    return [t for t in tiles if not version or not any(os.path.isfile(map_file(a, version, t)) for a in [folder, *sources])]


def make(folder, sources, tiles, elevation=(), version=None, host=None):
    """Makes or completes the set in [folder]; [host] None: nothing is fetched. What it did. A [refusal] comes before anything is asked, written or deleted."""
    no = refusal(folder)
    if no:
        raise RuntimeError(f"refused: {no}")
    sources = [s for s in sources if os.path.isdir(s) and os.path.realpath(s) != os.path.realpath(folder)]
    own, _ = described(folder)
    text, gone = None, None
    version = version or best(folder, sources, tiles)
    for cache in [folder, *sources]:  # a description of any version, with the wanted one's name put in: they differ in it alone for the server
        v, said = described(cache)
        if v and version:
            text = said.replace(v, version)
            break
    if host and (not version or not text):
        now, said = host.current()
        text = said.replace(now, version) if version else said
        version = version or now
    if not version or not text:
        raise RuntimeError("no cache here has a version of the public map, and nothing may be fetched")
    if host and nowhere(folder, sources, tiles, version) and not host.tile(text, 0, 0, 0):  # the whole world's tile: every version has one
        gone = version
        version, text = host.current()
        if version == gone:
            raise RuntimeError(f"the public host names {gone} but does not give its tiles")
    copied = fetched = 0
    put(os.path.join(folder, MARK), b'{"madeBy": "tools/areas-cache.py"}\n')  # first, so that a make that is cut off can go on
    if own != version:  # until the end it is no set
        with contextlib.suppress(FileNotFoundError):
            os.remove(os.path.join(folder, "openfreemap", "planet.json"))
    for t in tiles:
        to = map_file(folder, version, t)
        if os.path.isfile(to):
            continue
        at = next((p for p in (map_file(s, version, t) for s in sources) if os.path.isfile(p)), None)
        if at:
            with open(at, "rb") as f:
                put(to, f.read())
            copied += 1
        elif host:
            put(to, host.tile(text, *t) or b"")  # an empty file says that the host has none
            fetched += 1
    heights = 0
    for s in sources:
        live = os.path.join(s, "live")
        for kind in os.listdir(live) if elevation and os.path.isdir(live) else []:
            for z, x, y in elevation:
                name = os.path.join(kind, str(z), str(x), str(y))
                if os.path.isfile(os.path.join(live, f"{name}.png")) and os.path.isfile(os.path.join(live, f"{name}.src")) and not os.path.isfile(os.path.join(folder, "live", f"{name}.png")):
                    for ext in ("src", "png"):
                        with open(os.path.join(live, f"{name}.{ext}"), "rb") as f:
                            put(os.path.join(folder, "live", f"{name}.{ext}"), f.read())
                    heights += 1
    kept = 0
    for s in sources:  # the server's other files: it has [folder] as its whole cache, so that it writes nothing into the shared one
        for top, _, names in (w for name in KEPT for w in os.walk(os.path.join(s, name))):
            for name in names:
                to = os.path.join(folder, os.path.relpath(os.path.join(top, name), s))
                if not os.path.isfile(to):
                    with open(os.path.join(top, name), "rb") as f:
                        put(to, f.read())
                    kept += 1
    put(os.path.join(folder, "openfreemap", "planet.json"), text.encode("utf-8"))
    if own and own != version:
        shutil.rmtree(os.path.join(folder, "openfreemap", own), ignore_errors=True)
    return {"copied": copied, "fetched": fetched, "requests": host.requests if host else 0, "fetchedBytes": host.bytes if host else 0, "elevationCopied": heights, "filesCopied": kept,
            "versionGone": gone}


ASKED = re.compile(r"^\S+ (\d+) GET /(osm|dem)/(\d+)/(\d+)/(\d+)\.(?:pbf|png)\S* (\S+)")


def render(folder, server, elevation, get=urllib.request.urlopen, at_once=4, limit_s=RENDER_S):
    """Asks [server], whose tile cache is [folder], for the listed elevation that is not rendered yet, for [limit_s] at the most: what was not
    asked for by then is `notAsked`, and part of `notGiven`. A step counts such a tile as lacking."""
    todo, start, late = unrendered(folder, elevation), time.time(), []

    def one(t):
        left = min(limit_s, start + limit_s - time.time())
        if left <= 0:
            late.append(t)
            return False
        try:
            with get(f"{server}/dem/{t[0]}/{t[1]}/{t[2]}.png", timeout=left) as r:
                return r.status == 200 and bool(r.read())
        except (OSError, http.client.HTTPException):
            return False
    with concurrent.futures.ThreadPoolExecutor(at_once) as pool:
        given = list(pool.map(one, todo))
    return {"asked": len(todo), "rendered": sum(given), "notGiven": ["/".join(map(str, t)) for t, ok in zip(todo, given) if not ok][:20], "notAsked": len(late),
            "seconds": round(time.time() - start, 1), "limitS": limit_s}


COUNTED = re.compile(r"^\S+ 200 GET /live/sources\?bbox=([-\d.]+),([-\d.]+),([-\d.]+),([-\d.]+)&dz=(\d+)&oz=(\d+) ")


def boxed(z, w, s, e, n):
    """The tiles of zoom [z] that a box touches."""
    def at(lon, lat):
        return int((lon + 180) / 360 * (1 << z)), int((1 - math.asinh(math.tan(math.radians(lat))) / math.pi) / 2 * (1 << z))
    (x0, y0), (x1, y1) = at(w, n), at(e, s)
    return {(z, x, y) for x in range(x0, x1 + 1) for y in range(y0, y1 + 1)}


def asked(lines):
    """({map tiles}, {elevation tiles}) of a record's [lines] that the server's own offline maps did not give whole. With them those that areas-part.py
    counts before a step (`GET /live/sources` for one layer alone; the app asks for both): a step is skipped, and green, when one of them is lacking."""
    out, whole = {"osm": set(), "dem": set()}, {"osm": set(), "dem": set()}
    for line in lines:
        m, c = ASKED.match(line), COUNTED.match(line)
        if m and not (m.group(2) == "dem" and m.group(6) == "none"):
            (whole if m.group(6) == "pack" else out)[m.group(2)].add(tuple(int(m.group(i)) for i in (3, 4, 5)))
        if c and "0" in c.groups()[4:]:
            for kind, z in (("dem", int(c.group(5))), ("osm", int(c.group(6)))):
                if z:
                    out[kind] |= boxed(z, *(float(v) for v in c.groups()[:4]))
    return out["osm"] - whole["osm"], out["dem"] - whole["dem"]


def recorder(port, to, log):
    """A server that hands every request on to [to] and writes `<time> <status> <method> <path> <what gave it> <bytes>` to [log]."""
    host = to.split("//")[1].rstrip("/")

    class Handler(http.server.BaseHTTPRequestHandler):
        protocol_version = "HTTP/1.1"

        def handled(self):
            n = int(self.headers.get("Content-Length") or 0)
            body = self.rfile.read(n) if n else None
            c = http.client.HTTPConnection(host, timeout=180)
            try:
                c.request(self.command, self.path, body, {k: v for k, v in self.headers.items() if k.lower() not in ("connection", "content-length")})
                r = c.getresponse()
                data = r.read()
            except (OSError, http.client.HTTPException) as e:
                log.write(f"{time.strftime('%H:%M:%S')} 502 {self.command} {self.path} error {type(e).__name__}\n")
                self.close_connection = True
                return
            finally:
                c.close()
            log.write(f"{time.strftime('%H:%M:%S')} {r.status} {self.command} {self.path} {r.getheader('X-Dystopo-Source') or '-'} {data[:120] if r.status >= 400 else len(data)}\n")
            self.send_response_only(r.status)
            for k, v in r.getheaders():
                if k.lower() not in ("transfer-encoding", "connection", "content-length"):
                    self.send_header(k, v)
            if r.status not in (204, 304):
                self.send_header("Content-Length", (self.command == "HEAD" and r.getheader("Content-Length")) or str(len(data)))
            self.end_headers()
            if self.command != "HEAD":
                self.wfile.write(data)
        do_GET = do_POST = do_HEAD = do_PUT = do_DELETE = handled

        def log_message(self, *a):
            pass

    class Server(http.server.ThreadingHTTPServer):
        daemon_threads, request_queue_size = True, 64
    return Server(("127.0.0.1", port), Handler)


def shared():
    """The cache to copy from: DYSTOPO_CACHE, else the main checkout's."""
    return shared_caches()[0]


def main(argv=None):
    a = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    sub = a.add_subparsers(dest="cmd", required=True)
    for name in ("make", "check", "render"):
        s = sub.add_parser(name)
        s.add_argument("--dir", default=SET)
        s.add_argument("--list", default=LIST)
    sub.choices["render"].add_argument("--server", required=True)
    sub.choices["render"].add_argument("--limit-s", type=float, default=RENDER_S, help="stop asking after this many seconds (default %(default)s)")
    s = sub.choices["make"]
    s.add_argument("--from", dest="sources", action="append", help="a tile cache to copy from (default: the shared one); may be given again")
    s.add_argument("--version", help="the public map's version to pin")
    s.add_argument("--no-fetch", action="store_true", help="ask the public host for nothing")
    s.add_argument("--no-elevation", action="store_true", help="copy no rendered elevation: the server renders it")
    s = sub.add_parser("record")
    s.add_argument("--port", type=int, required=True)
    s.add_argument("--to", required=True)
    s.add_argument("--log", required=True)
    s = sub.add_parser("list")
    s.add_argument("--log", action="append", required=True)
    s.add_argument("--add", action="store_true")
    s.add_argument("--list", default=LIST)
    o = a.parse_args(argv)
    if o.cmd == "record":
        with open(o.log, "a", encoding="utf-8", buffering=1) as log:
            recorder(o.port, o.to, log).serve_forever()
    if o.cmd == "list":
        osm, dem = (set(x) for x in listed(o.list)) if o.add else (set(), set())
        for path in o.log:
            with open(path, encoding="utf-8", errors="replace") as f:
                more = asked(f)
            osm, dem = osm | more[0], dem | more[1]
        with open(o.list, "w", encoding="utf-8", newline="\n") as f:
            json.dump({"note": "T621: the map and elevation tiles that the steps of tools/areas-part.py ask their server for beside its offline maps, by zoom, as column:rows. Made by tools/areas-cache.py list.",
                       "map": packed(osm), "elevation": packed(dem)}, f, indent=1)
            f.write("\n")
        print(json.dumps({"map": len(osm), "elevation": len(dem), "list": o.list}))
        return 0
    tiles, elevation = listed(o.list)
    o.dir, did = os.path.abspath(o.dir), {}
    if o.cmd == "render":
        print(json.dumps(render(o.dir, o.server, elevation, limit_s=o.limit_s)))
        return 0
    if o.cmd == "make":
        try:
            did = make(o.dir, o.sources or [shared()], tiles, () if o.no_elevation else elevation, o.version, None if o.no_fetch else Host())
        except (RuntimeError, OSError, ValueError) as e:
            did = {"error": f"{type(e).__name__}: {e}"}
    r = {**did, **state(o.dir, tiles, elevation)}
    if o.cmd == "check" and not r["ok"] and not r["refused"]:
        r["toFetch"] = len(nowhere(o.dir, [shared()], tiles, best(o.dir, [shared()], tiles)))
        r["why"] += f" (it copies from {shared()} and asks the public map host for {r['toFetch']} tiles, once)"
    print(json.dumps(r))
    return 0 if r["ok"] and "error" not in did else 1


if __name__ == "__main__":
    sys.exit(main())
