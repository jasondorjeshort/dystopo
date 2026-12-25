#!/usr/bin/env python3
"""T572a: a stand-in for the public vector tile host, on this PC, over a PMTiles archive: for a device step that needs direct mode's
own rules (its cap, four requests at once) without asking the public host.

    python -I tools/osm-standin.py <archive.pmtiles> [--port 8829] [--build standin1] [--delay-ms 0] [--everywhere]

The phone (debug build): `POST /firstrun/direct/osm-base?url=http://10.0.2.2:<port>/planet`; `default` goes back.

- `GET /planet`: the source's description, its tile address on the host the phone asked, its version `--build`.
- `GET /planet/<build>/<z>/<x>/<y>.pbf`: the archive's tile; 200 with no bytes inside the archive's box where it has none (the source
  has a tile there, an empty one), 404 outside the box; with `--everywhere` the box is repeated over the world, for an area larger than
  the archive.
- `GET /_log`: requests answered, by status, `planet` and `tiles`; `most` open at once. `POST /_log/clear`.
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


def answer(archive, build, path, host, everywhere=False):
    """(status, body, headers) of a GET."""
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
    return 404, b"", {}


def server(archive, build, port, delay_s=0.0, everywhere=False):
    log, lock = {"planet": 0, "tiles": 0, "status": {}, "open": 0, "most": 0}, threading.Lock()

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
            with lock:
                log.update({"planet": 0, "tiles": 0, "status": {}, "most": log["open"]})
            self.reply(200 if self.path == "/_log/clear" else 404, b"{}", {"Content-Type": "application/json"})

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
                status, body, headers = answer(archive, build, self.path, self.headers.get("Host") or f"127.0.0.1:{port}", everywhere)
            finally:
                with lock:
                    log["open"] -= 1
            with lock:
                log["planet" if self.path.split("?")[0] == "/planet" else "tiles"] += 1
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
    a = ap.parse_args(argv)
    s = server(Archive(a.archive), a.build, a.port, a.delay_ms / 1000, a.everywhere)
    print(json.dumps({"port": a.port, "build": a.build, "url": f"http://10.0.2.2:{a.port}/planet"}), flush=True)
    s.serve_forever()


if __name__ == "__main__":
    sys.exit(main())
