"""T564 (ADR 0089 item 2): the map tiles' schemas and the server's id, end to end on a debug emulator.

A `-Scenario` for tools/verify-task.ps1 (it reads VERIFY_SERIAL, VERIFY_PORT, VERIFY_OUT, VERIFY_WT), or by hand:

    python -I tools/tile-schemas-scenario.py --serial emulator-5572 --port 8697 --out <folder> [--server-port 8696]

It starts its own `devtool serve --live` (installed first when absent) in an empty folder with the Rainier packs of the main
checkout's out/, read by absolute path. The public map host is never asked: the server's tile cache is new and its
`planet.json` names a stand-in in this script, which answers every tile with one small water polygon. Then on the phone:

1. the packs on the phone are deleted (their tiles would be read instead) and the server set to 10.0.2.2;
2. an area across the east edge of the Rainier pack downloads; `GET /areas/cells?id=` `schemas` must have outdoors, mixed and
   public at z14 and nothing unknown, and the tile on the edge must say mixed;
3. the same server is set as 127.0.0.1 through `adb reverse`; `GET /online` must give both addresses one id, the file's;
4. the app is stopped and started: the same counts, the same ids.

Nothing goes online: the server's JVM has this script as its proxy for every host but 127.0.0.1, which refuses each request
and fails the run naming the host. Terrain outside the pack is flat, from a small archive this script writes. Boot
the emulator with `-Server http://10.0.2.2:<server port>`: with no server set the app reads the public map host itself, so the
script then stops before it does anything on the phone. Exit 0 when all hold; one JSON object on stdout.
Only what it started is stopped: the server by its PID, its own forward and reverse of the ports. A serial that is no
emulator's is refused before anything is started.
"""
import argparse
import http.server
import importlib.util
import json
import math
import os
import shutil
import struct
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
import zlib

REPO = os.environ.get("VERIFY_WT") or os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
spec = importlib.util.spec_from_file_location("android_debug", os.path.join(REPO, "tools", "android_debug.py"))
debug = importlib.util.module_from_spec(spec)
spec.loader.exec_module(debug)

WEST, SOUTH, EAST, NORTH = -121.47, 46.80, -121.42, 46.83  # the Rainier pack ends at 121.45 W
EDGE_LON, MID_LAT = -121.4501, 46.815
NAME = "Across the edge"


def tile_at(lat, lon, z=14):
    n = 1 << z
    r = math.radians(lat)
    return int((lon + 180) / 360 * n), int((1 - math.asinh(math.tan(r)) / math.pi) / 2 * n)


def water_tile():
    """A vector tile with one polygon in the layer `water`."""
    def field(n, body):
        return bytes([n << 3 | 2, len(body)]) + body
    geometry = bytes([9, 0, 0, 26, 128, 2, 0, 0, 128, 2, 255, 1, 0, 15])  # (0,0) (128,0) (128,128) (0,128), closed
    feature = bytes([3 << 3, 3]) + field(4, geometry)
    layer = bytes([15 << 3, 2]) + field(1, b"water") + field(2, feature) + bytes([5 << 3, 0x80, 0x20])
    return field(3, layer)


def flat_dem(path):
    """A PMTiles archive with one flat terrain tile at 1,000 m, the same for every tile of the world to z15."""
    def chunk(kind, body):
        return struct.pack(">I", len(body)) + kind + body + struct.pack(">I", zlib.crc32(kind + body))
    rows = (b"\0" + bytes([131, 232, 0]) * 256) * 256  # Terrarium: (131 * 256 + 232) - 32768 = 1000
    png = b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", 256, 256, 8, 2, 0, 0, 0)) + chunk(b"IDAT", zlib.compress(rows)) + chunk(b"IEND", b"")

    def varint(n):
        out = b""
        while n > 127:
            out, n = out + bytes([n & 127 | 128]), n >> 7
        return out + bytes([n])
    count = (4 ** 16 - 1) // 3
    root = varint(1) + varint(0) + varint(count) + varint(len(png)) + varint(1)  # one entry: id 0, its run, length, offset + 1
    meta = b"{}"
    head = b"PMTiles\x03" + struct.pack("<11Q", 127, len(root), 127 + len(root), len(meta), 0, 0, 127 + len(root) + len(meta), len(png), count, 1, 1)
    e7 = 10 ** 7
    head += bytes([1, 1, 1, 2, 0, 15]) + struct.pack("<4i", -180 * e7, -85 * e7, 180 * e7, 85 * e7) + bytes([0]) + struct.pack("<2i", 0, 0)
    assert len(head) == 127
    with open(path, "wb") as f:
        f.write(head + root + meta + png)


class StandIn(http.server.BaseHTTPRequestHandler):
    served = 0

    def do_GET(self):
        body = water_tile()
        StandIn.served += 1
        self.send_response(200)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, *a):
        pass


class Refuser(http.server.BaseHTTPRequestHandler):
    """The server's way out: refuses every request and keeps what was asked."""
    asked = []

    def refuse(self):
        Refuser.asked.append(self.path[:200])
        self.send_response(403)
        self.send_header("Content-Length", "0")
        self.end_headers()

    do_CONNECT = do_GET = do_HEAD = do_POST = refuse

    def log_message(self, *a):
        pass


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--serial", default=os.environ.get("VERIFY_SERIAL", ""))
    ap.add_argument("--port", type=int, default=int(os.environ.get("VERIFY_PORT") or 0), help="host port forwarded to the app's debug server")
    ap.add_argument("--server-port", type=int, default=8696)
    ap.add_argument("--out", default=os.environ.get("VERIFY_OUT", ""))
    ap.add_argument("--packs", default="", help="the folder of rainier-dem.pmtiles and rainier-outdoors.pmtiles (default: the main checkout's out/)")
    a = ap.parse_args()
    if not a.serial or not a.port or not a.out:
        ap.error("--serial, --port and --out are needed (or VERIFY_SERIAL, VERIFY_PORT, VERIFY_OUT)")
    if not a.serial.startswith("emulator-"):  # it deletes the packs on the device
        ap.error(f"only an emulator: {a.serial} is not one")
    if not a.packs:
        common = subprocess.run(["git", "-C", REPO, "rev-parse", "--path-format=absolute", "--git-common-dir"], capture_output=True, text=True, check=True).stdout.strip()
        a.packs = os.path.join(os.path.dirname(common), "out")
    exe = debug.adb_path()
    run = os.path.join(os.path.abspath(a.out), "schemas-server")
    if os.path.isdir(run):
        shutil.rmtree(run)
    os.makedirs(os.path.join(run, "out"))

    out, errors = {}, []

    def expect(ok, what):
        if not ok:
            errors.append(what)

    # the server, over the packs and the stand-in
    devtool = os.path.join(REPO, "devtool", "build", "install", "devtool", "bin", "devtool.bat" if os.name == "nt" else "devtool")
    if not os.path.isfile(devtool):
        gradlew = os.path.join(REPO, "gradlew.bat" if os.name == "nt" else "gradlew")
        subprocess.run([gradlew, ":devtool:installDist", "--no-daemon", "-q"], cwd=REPO, check=True, stdout=sys.stderr, timeout=1200)
    standin = http.server.ThreadingHTTPServer(("127.0.0.1", 0), StandIn)
    threading.Thread(target=standin.serve_forever, daemon=True).start()
    tiles = os.path.join(run, "tiles")
    os.makedirs(os.path.join(tiles, "openfreemap"))
    with open(os.path.join(tiles, "openfreemap", "planet.json"), "w", encoding="utf-8") as f:
        json.dump({"tiles": [f"http://127.0.0.1:{standin.server_address[1]}/planet/standin1/{{z}}/{{x}}/{{y}}.pbf"]}, f)
    flat_dem(os.path.join(run, "out", "zz-flat-dem.pmtiles"))
    refuser = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Refuser)
    threading.Thread(target=refuser.serve_forever, daemon=True).start()
    proxy = " ".join(f"-D{p}.proxyHost=127.0.0.1 -D{p}.proxyPort={refuser.server_address[1]}" for p in ("http", "https")) + " -Dhttp.nonProxyHosts=127.0.0.1"
    env = dict(os.environ, JAVA_OPTS=proxy, DYSTOPO_TILE_CACHE=tiles, DYSTOPO_SYNC_DB=os.path.join(run, "peer.db"))
    cmd = [devtool, "serve", "--live", "--no-build-graphs", "--port", str(a.server_port),
           "--dem", os.path.join(a.packs, "rainier-dem.pmtiles"), "--osm", os.path.join(a.packs, "rainier-outdoors.pmtiles")]
    base = f"http://127.0.0.1:{a.server_port}"
    log = open(os.path.join(run, "server.log"), "wb")
    server = subprocess.Popen(cmd, cwd=run, env=env, stdout=log, stderr=subprocess.STDOUT)
    reversed_port = forwarded = False
    app = {}

    def bootstrap():
        nonlocal forwarded
        app["token"] = debug.bootstrap(exe, a.serial, a.port, timeout=60)[1]
        forwarded = True

    def call(method, path, timeout=60):
        req = urllib.request.Request(f"http://127.0.0.1:{a.port}{path}", method=method, headers={"X-Dystopo-Token": app["token"]}, data=b"" if method == "POST" else None)
        try:
            with urllib.request.urlopen(req, timeout=timeout) as r:
                return json.loads(r.read().decode("utf-8") or "null")
        except urllib.error.HTTPError as e:
            raise RuntimeError(f"{method} {path}: {e.code} {e.read().decode('utf-8', 'replace')[:300]}") from None

    def until(what, seconds, probe):
        end = time.time() + seconds
        last = None
        while time.time() < end:
            try:
                last = probe()
                if last:
                    return last
            except (OSError, RuntimeError, ValueError) as e:
                last = e
            time.sleep(1)
        raise RuntimeError(f"{what}: not within {seconds} s (last: {last})")

    def get(path):
        with urllib.request.urlopen(base + path, timeout=120) as r:
            return r.headers, r.read()

    def fetcher(url):
        """The app's fetcher once it reads [url] and has asked its versions."""
        def probe():
            f = call("GET", "/online").get("fetcher") or {}
            s = (f.get("sources") or [{}])[0]
            return f if s.get("url") == url and s.get("serverId") else None
        call("POST", "/settings?server=" + urllib.parse.quote(url, safe=""))
        return until(f"the app at {url}", 60, probe)

    try:
        def version():
            if server.poll() is not None:
                raise SystemExit(f"the server exited ({server.returncode}); see {log.name}")
            return json.loads(get("/version")[1])
        v = until("the server", 180, version)
        with open(os.path.join(run, "out", "server-id.txt"), encoding="utf-8") as f:
            sid = f.read().strip()
        out["serverId"] = {"version": v.get("server"), "file": sid}
        expect(v.get("server") == sid and len(sid) == 32, "/version does not name the id of out/server-id.txt")
        ex, ey = tile_at(MID_LAT, EDGE_LON)
        out["server"] = {f"14/{ex + d}/{ey}": get(f"/osm/14/{ex + d}/{ey}.pbf")[0].get("X-Dystopo-Schema") for d in (-1, 0, 1)}
        expect(list(out["server"].values()) == ["outdoors", "mixed", "public"], f"the server's own answers: {out['server']}")

        bootstrap()
        if not call("GET", "/online").get("server"):
            raise RuntimeError("the app has no server set, so it reads the public map host: boot with -Server http://10.0.2.2:<server port>")
        for p in call("GET", "/packs").get("packs") or []:
            call("POST", "/packs/delete?name=" + urllib.parse.quote(p["name"]))
        first = f"http://10.0.2.2:{a.server_port}"
        fetcher(first)
        until("the cell ledger", 120, lambda: (call("GET", "/areas/cells").get("ledger") or {}).get("state") == "ready")

        ring = ";".join(f"{lat},{lon}" for lat, lon in ((SOUTH, WEST), (SOUTH, EAST), (NORTH, EAST), (NORTH, WEST)))
        call("POST", "/areas/download?" + urllib.parse.urlencode({"ring": ring, "minZoom": 8, "maxZoom": 14, "name": NAME}), timeout=120)

        def done():
            j = call("GET", "/areas/download")
            return j if j.get("name") == NAME and j.get("state") in ("done", "partial", "failed", "refused", "cancelled") else None
        job = until("the download", 600, done)
        out["download"] = {k: job.get(k) for k in ("id", "state", "error", "planned", "done", "fetched", "alreadyCached", "inPacks", "failed", "elapsedMs")}
        expect(job.get("state") == "done" and not job.get("failed"), "the area did not download whole")

        def cells():
            return call("GET", f"/areas/cells?id={urllib.parse.quote(job['id'])}&tile=osm/14/{ex}/{ey}", timeout=120)
        c = cells()
        out["schemas"], out["servedAt"] = c.get("schemas"), c.get("servedAt")
        at14 = ((c.get("schemas") or {}).get("byZoom") or {}).get("14") or {}
        expect(all(at14.get(s) for s in ("outdoors", "mixed", "public")), f"z14 does not show the three schemas: {at14}")
        expect(not ((c.get("schemas") or {}).get("tiles") or {}).get("unknown"), "tiles read unknown")
        expect((c.get("servedAt") or {}).get("schema") == "mixed", "the tile on the edge is not mixed")

        code, text = debug.adb(exe, a.serial, "reverse", f"tcp:{a.server_port}", f"tcp:{a.server_port}")
        if code != 0:
            raise RuntimeError(f"adb reverse: {text.strip()}")
        reversed_port = True
        fetcher(f"http://127.0.0.1:{a.server_port}")
        ids = fetcher(first).get("serverIds")
        out["serverIds"] = ids
        expect([(ids or {}).get(f"{h}_{a.server_port}") for h in ("10.0.2.2", "127.0.0.1")] == [sid, sid], "two addresses of one server do not give its one id")

        debug.adb(exe, a.serial, "shell", "am", "force-stop", debug.DEBUG_PACKAGE)
        debug.adb(exe, a.serial, "shell", "am", "start", "-n", debug.activity(debug.DEBUG_PACKAGE))
        time.sleep(3)
        bootstrap()
        until("the ledger after the restart", 120, lambda: (call("GET", "/areas/cells").get("ledger") or {}).get("state") == "ready")
        c = until("the area after the restart", 60, lambda: (lambda r: r if r.get("schemas") else None)(cells()))
        out["afterRestart"] = {"schemas": c.get("schemas"), "load": (c.get("ledger") or {}).get("load"), "serverIds": (call("GET", "/online").get("fetcher") or {}).get("serverIds")}
        expect(c.get("schemas") == out["schemas"], "the schemas changed over a restart")
        expect(out["afterRestart"]["serverIds"] == ids, "the ids changed over a restart")
        out["standInTiles"] = StandIn.served
    except (RuntimeError, OSError, subprocess.SubprocessError) as e:
        errors.append(str(e))
    finally:
        if reversed_port:
            debug.adb(exe, a.serial, "reverse", "--remove", f"tcp:{a.server_port}")
        if forwarded:
            debug.adb(exe, a.serial, "forward", "--remove", f"tcp:{a.port}")
        if server.poll() is None:  # its own tree, by its PID
            if os.name == "nt":
                subprocess.run(["taskkill", "/PID", str(server.pid), "/T", "/F"], capture_output=True, timeout=30)
            else:
                server.kill()
            server.wait(30)
        standin.shutdown()
        refuser.shutdown()
        log.close()
    out["refusedOnline"] = sorted(set(Refuser.asked))[:20]
    expect(not Refuser.asked, f"the server wanted {len(Refuser.asked)} requests online (all refused)")
    print(json.dumps({"ok": not errors, **out, "errors": errors}, indent=1))
    return 1 if errors else 0


if __name__ == "__main__":
    sys.exit(main())
