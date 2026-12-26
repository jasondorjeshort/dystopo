#!/usr/bin/env python3
"""T572a: a stand-in for the public vector tile host, on this PC, over a PMTiles archive: for a device step that needs direct mode's
own rules (its cap, four requests at once) without asking the public host.

    python -I tools/osm-standin.py <archive.pmtiles> [--port 8829] [--build standin1] [--delay-ms 0] [--everywhere] [--front http://127.0.0.1:8828]

The phone (debug build): `POST /firstrun/direct/osm-base?url=http://10.0.2.2:<port>/planet`; `default` goes back.

- `GET /planet`: the source's description, its tile address on the host the phone asked, its version `--build`.
- `GET /planet/<build>/<z>/<x>/<y>.pbf`: the archive's tile; 200 with no bytes inside the archive's box where it has none (the source
  has a tile there, an empty one), 404 outside the box; with `--everywhere` the box is repeated over the world, for an area larger than
  the archive.
- `GET /_log`: requests answered, by status, `planet` and `tiles`; `most` open at once; `paths` (each path asked for, with how often).
  `POST /_log/clear`.
- `POST /_build?name=<build>`: from now on the source is at that version, and the one before is gone.
- With `--front`, every other path is asked of that tile server and passed on as it answers: a phone with `http://10.0.2.2:<port>` as its
  server. `POST /_fault?route=dem&what=page|cut|sea&every=n`: from now on every n-th tile of that route is a page with status 200, its
  bytes without the last ones, or the picture the tile server draws where it has no elevation (0 m all over); `what=none` ends it. `faults` in the log counts them.
"""
import argparse
import gzip
import http.server
import json
import math
import struct
import sys
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
import zlib

PAGE = b"<!DOCTYPE html><html><head><title>Sign in</title></head><body>Sign in to this network</body></html>"


class Archive:
    """A PMTiles v3 file, read tile by tile."""

    def __init__(self, path):
        self.file, self.lock, self.dirs = open(path, "rb"), threading.Lock(), {}
        h = self.file.read(127)
        if h[:8] != b"PMTiles\x03":
            raise ValueError(f"{path} is no PMTiles v3 archive")
        self.root, self.root_n, self.meta, self.meta_n, self.leaf, _, self.data, _ = struct.unpack("<8Q", h[8:72])
        self.gzipped, self.tiles_gzipped = h[97] == 2, h[98] == 2
        self.min_zoom, self.max_zoom = h[100], h[101]
        self.box = [v / 1e7 for v in struct.unpack("<4i", h[102:118])]

    def _at(self, offset, n):
        with self.lock:
            self.file.seek(offset)
            return self.file.read(n)

    def _unpacked(self, b):
        return gzip.decompress(b) if self.gzipped else b

    def metadata(self):
        return json.loads(self._unpacked(self._at(self.meta, self.meta_n)))

    def _dir(self, offset, n):
        if (offset, n) in self.dirs:
            return self.dirs[offset, n]
        numbers, value, shift = [], 0, 0
        for c in self._unpacked(self._at(offset, n)):
            value |= (c & 127) << shift
            shift += 7
            if c < 128:
                numbers.append(value)
                value = shift = 0
        k = numbers[0]
        deltas, runs, lengths, offsets = (numbers[1 + i * k:1 + (i + 1) * k] for i in range(4))
        out, tid, at = [], 0, 0
        for i in range(k):
            tid += deltas[i]
            at = at + lengths[i - 1] if offsets[i] == 0 and i else offsets[i] - 1
            out.append((tid, runs[i], lengths[i], at))
        self.dirs[offset, n] = out
        return out

    def tile(self, z, x, y):
        """The stored bytes of a tile, null for none."""
        want = tile_id(z, x, y)
        offset, n = self.root, self.root_n
        for _ in range(4):
            entry = None
            for e in self._dir(offset, n):
                if e[0] > want:
                    break
                entry = e
            if entry is None:
                return None
            if entry[1] == 0:
                offset, n = self.leaf + entry[3], entry[2]
                continue
            return self._at(self.data + entry[3], entry[2]) if want < entry[0] + entry[1] else None
        return None

    def inside(self, z, x, y):
        return self.min_zoom <= z <= self.max_zoom and in_box(self.box, z, x, y)


class Made:
    """T573b: in an archive's place, one tile of [size] bytes, unpacked, over the whole world at z0 to z14: a layer without a feature, with a name
    that fills it. For a step that counts what a phone asks for, and how many bytes that is."""
    min_zoom, max_zoom, box, tiles_gzipped = 0, 14, [-180.0, -85.0, 180.0, 85.0], True

    def __init__(self, size):
        def field(tag, data):
            n, out = len(data), bytearray([tag])
            while n > 127:
                out.append(n & 127 | 128)
                n >>= 7
            return bytes(out) + bytes([n]) + data
        layer = lambda pad: field(0x1A, field(0x0A, b"made") + field(0x1A, b"x" * pad) + b"\x28\x80\x20\x78\x02")
        self.plain = layer(max(0, size - (len(layer(size)) - size)))
        self.size, self.packed = len(self.plain), gzip.compress(self.plain)

    def metadata(self):
        return {"vector_layers": [{"id": "made", "fields": {}}]}

    def tile(self, z, x, y):
        return self.packed

    def inside(self, z, x, y):
        return self.min_zoom <= z <= self.max_zoom


def tile_id(z, x, y):
    """The archive's number of a tile: the zooms in turn, each along its Hilbert curve."""
    d, a, b, half = 0, x, y, (1 << z) >> 1
    while half:
        rx, ry = int(bool(a & half)), int(bool(b & half))
        d += half * half * ((3 * rx) ^ ry)
        if ry == 0:
            if rx:
                a, b = (1 << z) - 1 - a, (1 << z) - 1 - b
            a, b = b, a
        half >>= 1
    return ((1 << 2 * z) - 1) // 3 + d


def in_box(box, z, x, y):
    n = 1 << z
    row = lambda lat: (1 - math.asinh(math.tan(math.radians(lat))) / math.pi) / 2 * n
    west, east = ((lon + 180) / 360 * n for lon in (box[0], box[2]))
    return x + 1 > west and x < east and y + 1 > row(box[3]) and y < row(box[1])


def repeated(box, z, x, y):
    """The tile of the box that lies at x, y when the box's tiles are laid side by side over the world."""
    n = 1 << z
    row = lambda lat: int((1 - math.asinh(math.tan(math.radians(lat))) / math.pi) / 2 * n)
    x0, x1, y0, y1 = int((box[0] + 180) / 360 * n), int((box[2] + 180) / 360 * n), row(box[3]), row(box[1])
    return x0 + (x - x0) % (x1 - x0 + 1), y0 + (y - y0) % (y1 - y0 + 1)


def description(host, build, layers):
    return {"tilejson": "3.0.0", "tiles": [f"http://{host}/planet/{build}/{{z}}/{{x}}/{{y}}.pbf"], "minzoom": 0, "maxzoom": 14, "vector_layers": layers}


def answer(archive, build, path, host, everywhere=False, other=404):
    """(status, body, headers) of a GET. [other]: the status of whatever is no path of the source."""
    parts = path.split("?")[0].strip("/").split("/")
    if parts == ["planet"]:
        return 200, json.dumps(description(host, build, archive.metadata().get("vector_layers") or [])).encode(), {"Content-Type": "application/json"}
    if len(parts) == 5 and parts[0] == "planet" and parts[1] == build and parts[4].endswith(".pbf"):
        try:
            z, x, y = int(parts[2]), int(parts[3]), int(parts[4][:-4])
        except ValueError:
            return 404, b"", {}
        if everywhere and archive.min_zoom <= z <= archive.max_zoom:
            x, y = repeated(archive.box, z, x, y)
        elif not archive.inside(z, x, y):
            return 404, b"", {}
        b = archive.tile(z, x, y)
        head = {"Content-Type": "application/x-protobuf"}
        return 200, b or b"", {**head, "Content-Encoding": "gzip"} if b and archive.tiles_gzipped else head
    return 404 if parts[0] == "planet" else other, b"", {}


def passed_on(front, method, path, body, headers):
    """(status, body, headers) of the tile server behind this one."""
    keep = {k: v for k, v in headers.items() if k.lower() not in ("host", "connection", "content-length", "transfer-encoding")}
    q = urllib.request.Request(front + path, data=body if method == "POST" else None, headers=keep, method=method)
    try:
        with urllib.request.build_opener(urllib.request.ProxyHandler({})).open(q, timeout=300) as a:
            status, got, back = a.status, a.read(), a.headers
    except urllib.error.HTTPError as e:
        status, got, back = e.code, e.read(), e.headers
    except OSError as e:
        return 502, str(e).encode(), {}
    return status, got, {k: v for k, v in back.items() if k.lower() not in ("connection", "content-length", "transfer-encoding", "date", "server")}


def sea():
    """An elevation tile as `serve --live` draws it where no source has ground: 256 by 256 pixels of 0 m."""
    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))
    rows = (b"\0" + b"\x80\0\0" * 256) * 256
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", 256, 256, 8, 2, 0, 0, 0)) + chunk(b"IDAT", zlib.compress(rows, 9)) + chunk(b"IEND", b"")


def spoiled(what, body, headers):
    """Another answer than the tile: a page, the tile without its last bytes, or ground without elevation."""
    if what == "sea":
        return sea(), headers
    if what == "page":
        return PAGE, {"Content-Type": "text/html"}
    return body[:-min(20, len(body) // 2)], headers


def server(archive, build, port, delay_s=0.0, everywhere=False, front=None, other=404):
    log, lock = {"planet": 0, "tiles": 0, "status": {}, "open": 0, "most": 0, "faults": 0, "paths": {}}, threading.Lock()
    now = {"build": build, "fault": None, "seen": 0}

    class Handler(http.server.BaseHTTPRequestHandler):
        protocol_version = "HTTP/1.1"

        def log_message(self, *a):
            pass

        def reply(self, status, body, headers):
            self.send_response(status)
            for k, v in headers.items():
                self.send_header(k, v)
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)

        def do_POST(self):
            body = self.rfile.read(int(self.headers.get("Content-Length") or 0))
            path, q = self.path.split("?")[0], dict(urllib.parse.parse_qsl(self.path.partition("?")[2]))
            if front and not path.startswith("/_"):
                return self.reply(*passed_on(front, "POST", self.path, body, self.headers))
            known = True
            with lock:
                if path == "/_log/clear":
                    log.update({"planet": 0, "tiles": 0, "status": {}, "most": log["open"], "faults": 0, "paths": {}})
                elif path == "/_build" and q.get("name"):
                    now["build"] = q["name"]
                elif path == "/_fault" and q.get("what") in ("page", "cut", "sea", "none"):
                    now["fault"], now["seen"] = None if q["what"] == "none" else (q.get("route", "dem"), q["what"], max(1, int(q.get("every", 1)))), 0
                else:
                    known = False
            self.reply(200 if known else 404, b"{}", {"Content-Type": "application/json"})

        def answered(self):
            path = self.path.split("?")[0]
            if not front or path.startswith("/planet"):
                return answer(archive, now["build"], self.path, self.headers.get("Host") or f"127.0.0.1:{port}", everywhere, other)
            status, body, headers = passed_on(front, "GET", self.path, None, self.headers)
            fault = now["fault"]
            if fault and status == 200 and body and path.startswith(f"/{fault[0]}/") and len(path.split("/")) == 5:
                with lock:
                    now["seen"] += 1
                    hit = now["seen"] % fault[2] == 0
                    log["faults"] += hit
                if hit:
                    body, headers = spoiled(fault[1], body, headers)
            return status, body, headers

        def do_GET(self):
            if self.path == "/_log":
                with lock:
                    return self.reply(200, json.dumps(log).encode(), {"Content-Type": "application/json"})
            with lock:
                log["open"] += 1
                log["most"] = max(log["most"], log["open"])
            try:
                if delay_s:
                    time.sleep(delay_s)
                status, body, headers = self.answered()
            finally:
                with lock:
                    log["open"] -= 1
            with lock:
                log["planet" if self.path.split("?")[0] == "/planet" else "tiles"] += 1
                log["paths"][self.path.split("?")[0]] = log["paths"].get(self.path.split("?")[0], 0) + 1
                log["status"][str(status)] = log["status"].get(str(status), 0) + 1
            try:
                self.reply(status, body, headers)
            except OSError:
                pass  # the phone went away

    return http.server.ThreadingHTTPServer(("127.0.0.1", port), Handler)


def main(argv=None):
    ap = argparse.ArgumentParser(description="T572a: a stand-in for the public vector tile host, over a PMTiles archive")
    ap.add_argument("archive")
    ap.add_argument("--port", type=int, default=8829)
    ap.add_argument("--build", default="standin1", help="the version it says it has")
    ap.add_argument("--delay-ms", type=int, default=0, help="before each answer")
    ap.add_argument("--everywhere", action="store_true", help="repeat the archive's box over the world")
    ap.add_argument("--front", help="a tile server that every other path is passed on to")
    a = ap.parse_args(argv)
    s = server(Archive(a.archive), a.build, a.port, a.delay_ms / 1000, a.everywhere, a.front)
    print(json.dumps({"port": a.port, "build": a.build, "url": f"http://10.0.2.2:{a.port}/planet"}), flush=True)
    s.serve_forever()


if __name__ == "__main__":
    sys.exit(main())
