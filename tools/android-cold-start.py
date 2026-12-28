"""T612: cold starts of the test app over an empty and a full block store, as users have them: what the first tile waits for.

  bash tools/ci-apk.sh <commit> out/measure.apk measure && adb -s <serial> install -r out/measure.apk
  python -I tools/android-cold-start.py --serial emulator-5574                       # the measuring build: the release's settings, debug routes on
  python -I tools/android-cold-start.py --serial emulator-5574 --package debug       # the debug build, about four times slower
  python -I tools/android-cold-start.py --serial emulator-5574 --clear               # only take away what a killed run left

Scenes (`--scenes`), each of `--launches` cold launches: `empty` (the store as found), `full` (`--blocks` in one area) and `many`
(about as many in `--areas` areas); then of the full store `edge`: the map opens on the planted ground's outer corner, and the
tiles there are also asked for, one after the other, as soon as the debug server answers. The blocks and areas are made up, lie from the
Bonneville salt flats on and are planted by the app (`POST /debug/launch/plant`, `ColdStartRoutes.kt`) in its own store: only in a
test app, never the one users have, and nowhere where it holds a block already. What was planted is said on stderr; at the end, also
after a failure or Ctrl+C, it is taken away, the list of files and areas is compared with the one found (`cleared.asFound`), and
the server setting and the camera are put back. For the run the server setting names a port where nothing listens, so that no
tile comes from the network. The screen must be on and unlocked.

Prints one JSON object: per scene `planted`, `launches` and `medians`, in ms since the process started unless named otherwise:
`tilesMs`, `onlineMs`, `pendingMs` (the stages' own length), `classesEndMs`, `firstFrameMs`, `mapDrawnMs`, `listingStartMs`,
`listingEndMs`, `listingMs`, `firstTileMs` (when the first tile of a store was in hand), `firstTileWaitMs` (how long its read took, a
wait for the listing in it), `longestWaitMs` (of the questions asked before the listing was made), `edgeMs` (per route, the request
as the PC sees it). Exit 1 when something planted is left, a launch gave no figures, an edge tile's answer is not 200 with bytes,
`empty` lists more than a handful of files (`HANDFUL`), or a full store lists fewer than were planted or was planted far short of `--blocks`.

`--drop-caches` empties the page cache before each launch (`adb root`, an emulator without Play), as after a reboot. On an
emulator with `-gpu host` run at most six cold launches a boot (`android-startup.py`): one `--scenes` each, and a boot between.
"""
import argparse
import importlib.util
import json
import math
import os
import statistics
import sys
import time
import urllib.error
import urllib.request

here = os.path.dirname(os.path.abspath(__file__))


def _load(name, file):
    spec = importlib.util.spec_from_file_location(name, os.path.join(here, file))
    m = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(m)
    return m


startup = _load("android_startup", "android-startup.py")
android_debug = startup.android_debug  # its own copy: PACKAGE is set in it below
PACKAGES = {"measure": android_debug.MEASURE_PACKAGE, "debug": android_debug.DEBUG_PACKAGE}
SCENES = ("empty", "full", "many", "edge")
NO_SERVER = "http://127.0.0.1:9"  # the discard port: refused at once
STAGES = ("tiles", "online", "pending")
EDGE_ROUTES = ("osm", "dem", "contours")
HANDFUL = 10  # block files an empty store may have
PLANTED_SHARE = 0.8  # of --blocks, which the app plants "about": whole squares of 23 files
FAULTS = (RuntimeError, OSError, ValueError, urllib.error.URLError)


def log(*a):
    print(*a, file=sys.stderr, flush=True)


def package_of(name):
    """The package of `measure` or `debug`, or a whole id of one of them; the app users have is refused."""
    package = PACKAGES.get(name, name)
    if package not in PACKAGES.values():
        raise SystemExit(f"only a test app is measured: {', '.join(PACKAGES)}, not {name}")
    return package


def corner(path):
    """(lat, lon) of the north-west corner of the tile a path like /osm/14/x/y.pbf names."""
    z, x, y = path.strip("/").split("/")[1:4]
    n = 2 ** int(z)
    lon = int(x) / n * 360 - 180
    lat = math.degrees(math.atan(math.sinh(math.pi * (1 - 2 * int(y.split(".")[0]) / n))))
    return round(lat, 6), round(lon, 6)


def middle(planted_blocks, areas, edge):
    """(lat, lon) inside the planted ground: of one area its middle, of many the first one's square, from the edge tile's place."""
    z, x, y = edge.strip("/").split("/")[1:4]
    side = max(1, round(math.sqrt(planted_blocks / 23.0 / areas)))
    step = side * 4  # half of `side` z11 squares, each eight z14 tiles wide
    return corner(f"/osm/{z}/{int(x) + step}/{int(y.split('.')[0]) + step}.pbf")


def line_of(am, trace, launch, cold, edge=None):
    """One launch's figures from `am start -W` and the three routes."""
    stages = {s["name"]: s.get("ms") for s in startup.parse_launch(launch)}
    w = (trace or {}).get("window") or {}
    cold = cold or {}
    listing, classes, tile = cold.get("listing") or {}, cold.get("classes") or {}, cold.get("firstTile") or {}
    waits = [x.get("ms") for x in cold.get("waits") or [] if x.get("ms") is not None]
    out = {"amTotalMs": am.get("amTotalMs"), "launchState": am.get("launchState")}
    out.update({f"{n}Ms": stages.get(n) for n in STAGES})
    out.update({
        "classesEndMs": classes.get("endMs"), "firstFrameMs": w.get("firstFrameMs"), "mapDrawnMs": w.get("fullyLoadedMs"),
        "listingStartMs": listing.get("startMs"), "listingEndMs": listing.get("endMs"), "listingMs": listing.get("ms"), "files": listing.get("files"),
        "firstTileMs": tile["atMs"] + tile["ms"] if tile.get("atMs") is not None and tile.get("ms") is not None else None,
        "firstTileWaitMs": tile.get("ms"), "firstTile": tile.get("tile"), "firstTileThread": tile.get("thread"),
        "longestWaitMs": max(waits) if waits else None, "waits": cold.get("waits") or [], "firstRead": cold.get("firstRead"), "edge": edge,
    })
    return out


def medians(lines):
    """The median of every figure in ms over the launches that have it, and of the edge tiles' by route."""
    keys = [k for k in (lines[0] if lines else {}) if k.endswith("Ms")]
    out = {k: startup.median(ln.get(k) for ln in lines) for k in keys}
    edge = {}
    for r in EDGE_ROUTES:
        v = [ln["edge"][r]["ms"] for ln in lines if (ln.get("edge") or {}).get(r)]
        if v:
            edge[r] = round(statistics.median(v), 1)
    if edge:
        out["edgeMs"] = edge
    return out


def wrong_store(name, planted, files, asked):
    """Why a launch did not start over the store its scene names, by the files its listing found: its times then say nothing."""
    if name == "empty":
        return [f"the store lists {files} files, not an empty one"] if (files or 0) > HANDFUL else []
    want = (planted or {}).get("files") or 0
    out = []
    if want < (asked or 0) * PLANTED_SHARE or not want:
        out.append(f"{want} files were planted of about {asked}")
    if (files or 0) < want:
        out.append(f"the store lists {files} files of the {want} planted")
    return out


def problems(report):
    """What makes the run red: a launch without its figures, something planted that is left, a setting not put back."""
    out = []
    for name, s in report["scenes"].items():
        for i, ln in enumerate(s["launches"], 1):
            lacks = [k for k in ("tilesMs", "pendingMs", "firstFrameMs", "listingMs") if ln.get(k) is None]
            if name != "empty" and ln.get("firstTileMs") is None:
                lacks.append("firstTileMs")
            if lacks:
                out.append(f"{name}, launch {i}: no {', '.join(lacks)}")
            out += [f"{name}, launch {i}: {p}" for p in wrong_store(name, s.get("planted"), ln.get("files"), report.get("blocks"))]
            if name == "edge":
                for r in EDGE_ROUTES:
                    a = (ln.get("edge") or {}).get(r) or {}
                    if a.get("status") != 200 or not a.get("bytes"):
                        out.append(f"{name}, launch {i}: the {r} tile's answer is {a.get('status')} with {a.get('bytes')} bytes")
    for c in report["cleared"]:
        if c.get("asFound") is not True:
            out.append(f"what was planted is not all gone, or the store is not as found: {json.dumps(c)}")
    if report.get("error"):
        out.append(report["error"])
    if not report.get("restored"):
        out.append("the server setting and the camera were not put back")
    return out


class App:
    """The app on the device: launches, routes."""

    def __init__(self, exe, serial, port, package, wait, drop):
        android_debug.PACKAGE = package
        self.exe, self.serial, self.package, self.wait, self.drop = exe, serial, package, wait, drop
        self.trace = startup.Trace(exe, serial, port)

    def adb(self, *args, timeout=120):
        return android_debug.adb(self.exe, self.serial, *args, timeout=timeout)

    def call(self, path, method="GET", timeout=60.0):
        try:
            return self.trace.call(path, method=method, timeout=timeout)
        except urllib.error.HTTPError as e:
            raise RuntimeError(f"{method} {path}: {e.code} {e.read().decode('utf-8', 'replace')[:300]}") from None

    def stop(self):
        self.adb("shell", "am", "force-stop", self.package)
        self.trace.reset()
        time.sleep(1.0)

    def start(self):
        code, out = self.adb("shell", "am", "start", "-W", "-n", android_debug.activity(self.package), timeout=180)
        am = startup.parse_am_start(out)
        if am["amTotalMs"] is None:
            raise RuntimeError(f"{self.package} did not start: {out.strip()[:300]}")
        return am

    def up(self):
        """Running, with its debug server answering."""
        self.start()
        self.trace.wait_frame(self.wait)
        self.call("/debug/launch/cold")

    def ask_edge(self, paths):
        """Each edge tile by its route, one after the other: the status, the bytes and the ms the PC saw."""
        out = {}
        for r in EDGE_ROUTES:
            t0 = time.perf_counter()
            req = urllib.request.Request(f"http://127.0.0.1:{self.trace.port}{paths[r]}", headers={"X-Dystopo-Token": self.trace.token})
            try:
                with urllib.request.urlopen(req, timeout=120) as a:
                    status, n = a.status, len(a.read())
            except urllib.error.HTTPError as e:
                status, n = e.code, len(e.read())
            out[r] = {"status": status, "bytes": n, "ms": round((time.perf_counter() - t0) * 1000, 1)}
        return out

    def cold_launch(self, edge=None):
        self.stop()
        if self.drop:
            code, out = self.adb("shell", "sync; echo 3 > /proc/sys/vm/drop_caches")
            if code != 0 or "denied" in out:
                raise RuntimeError(f"the page cache was not dropped (adb root first): {out.strip()[:200]}")
        am = self.start()
        asked = None
        if edge:
            _, self.trace.token = android_debug.bootstrap(self.exe, self.serial, self.trace.port, timeout=30.0)
            asked = self.ask_edge(edge)
        trace, launch = self.trace.wait_launch(self.wait)
        if trace is None:
            trace = self.trace.wait_frame(5.0)
        if launch is None:  # the map never came to rest: the stages are there all the same
            launch = self.call("/debug/launch")
        return line_of(am, trace, launch, self.call("/debug/launch/cold"), asked)

    def look_at(self, lat, lon, zoom=13):
        self.call(f"/camera?lat={lat}&lon={lon}&zoom={zoom}", "POST")
        time.sleep(2.0)
        self.adb("shell", "input", "keyevent", "HOME")  # the app keeps its view as it goes to the back
        time.sleep(2.0)


def clear(app):
    c = app.call("/debug/launch/plant", "DELETE", timeout=300)
    log(f"taken away: {json.dumps(c.get('removed'))}, as found: {c.get('asFound')}")
    return c


def scene(app, name, args, report, state):
    planted = None
    if name != "empty":
        areas = args.areas if name == "many" else 1
        if state.get("areas") != areas:
            if state.get("areas"):
                app.up()
                report["cleared"].append(clear(app))
                state["areas"] = None
            app.up()
            state["areas"] = areas  # from here on something may be planted
            planted = app.call(f"/debug/launch/plant?blocks={args.blocks}&areas={areas}", "POST", timeout=600)
            log(f"planted in {app.package}: {json.dumps(planted['planted'])}; found {json.dumps(planted['found'])}")
            state["planted"] = planted
        planted = state["planted"]
        edge = planted["edge"]
        app.start()
        app.look_at(*(corner(edge["osm"]) if name == "edge" else middle(args.blocks, areas, edge["osm"])))
    lines = []
    report["scenes"][name] = {"planted": (planted or {}).get("planted"), "launches": lines, "medians": {}}
    for i in range(args.launches):
        lines.append(app.cold_launch(planted["edge"] if name == "edge" else None))
        report["scenes"][name]["medians"] = medians(lines)
        ln = lines[-1]
        log(f"{name} {i + 1}: tiles {ln['tilesMs']}, pending {ln['pendingMs']}, first frame {ln['firstFrameMs']}, listing {ln['listingMs']} of {ln['files']} files, "
            f"first tile at {ln['firstTileMs']} after a wait of {ln['firstTileWaitMs']} ms")
        time.sleep(args.settle)


def run(args, app):
    """The scenes, and in every case the way back."""
    report = {"package": app.package, "blocks": args.blocks, "scenes": {}, "cleared": [], "restored": False}
    state = {}
    before = camera = None
    try:
        app.up()
        if app.call("/debug/launch/cold").get("planted"):
            log("a killed run left something planted")
            report["cleared"].append(clear(app))
        report["build"] = app.call("/debug/launch/cold").get("build")
        before, camera = app.call("/settings").get("server") or "", app.call("/camera")
        if before == NO_SERVER:
            before = ""  # a killed run's
        app.call(f"/settings?server={NO_SERVER}", "POST")
        for name in args.scenes:
            scene(app, name, args, report, state)
    except (KeyboardInterrupt, *FAULTS) as e:
        report["error"] = f"{type(e).__name__}: {e}"[:400]
    finally:
        try:
            app.stop()
            app.up()
            if state.get("areas"):
                report["cleared"].append(clear(app))
            if before is not None:
                app.call(f"/settings?server={before}", "POST")
                if camera and camera.get("lat") is not None:
                    app.look_at(camera["lat"], camera["lon"], camera.get("zoom") or 10)
            report["restored"] = before is not None
            app.stop()
        except FAULTS as e:
            report["restored"] = False
            log(f"the way back failed: {e}; run it again with --clear")
    return report


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--serial", required=True)
    ap.add_argument("--package", default="measure", help="measure (default) or debug")
    ap.add_argument("--scenes", default="empty,full,many,edge", help="some of empty, full, many, edge, in this order")
    ap.add_argument("--launches", type=int, default=3, help="cold launches of each scene")
    ap.add_argument("--blocks", type=int, default=5000, help="files planted, about: blocks and the single tiles above them")
    ap.add_argument("--areas", type=int, default=200, help="areas of the scene `many`")
    ap.add_argument("--drop-caches", action="store_true")
    ap.add_argument("--port", type=int, default=8699, help="host port forwarded to the app's debug server")
    ap.add_argument("--wait", type=float, default=60.0, help="seconds to wait for a launch's map")
    ap.add_argument("--settle", type=float, default=3.0)
    ap.add_argument("--clear", action="store_true", help="only take away what a killed run planted, and leave no server set if it was that run's")
    ap.add_argument("--adb", help="adb's path (default: from ANDROID_HOME)")
    args = ap.parse_args(argv)
    package = package_of(args.package)
    args.scenes = [s for s in args.scenes.split(",") if s]
    if not args.scenes or any(s not in SCENES for s in args.scenes):
        ap.error("--scenes: some of " + ", ".join(SCENES))
    exe = args.adb or android_debug.adb_path()
    if not exe:
        raise SystemExit("adb not found (set ANDROID_HOME)")
    app = App(exe, args.serial, args.port, package, args.wait, args.drop_caches)
    if args.clear:
        app.up()
        c = clear(app)
        if (app.call("/settings").get("server") or "") == NO_SERVER:
            app.call("/settings?server=", "POST")
        print(json.dumps(c, indent=1))
        return 1 if c.get("stillThere") else 0
    report = run(args, app)
    report["problems"] = problems(report)
    for p in report["problems"]:
        log("RED: " + p)
    print(json.dumps(report, indent=1))
    return 1 if report["problems"] else 0


if __name__ == "__main__":
    sys.exit(main())
