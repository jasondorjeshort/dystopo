#!/usr/bin/env python3
"""T572a: offline tests of tools/osm-standin.py over a made-up archive; loopback only."""
import gzip
import http.server
import importlib.util
import json
import os
import struct
import tempfile
import threading
import unittest
import urllib.error
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
spec = importlib.util.spec_from_file_location("osm_standin", os.path.join(HERE, "osm-standin.py"))
standin = importlib.util.module_from_spec(spec)
spec.loader.exec_module(standin)


def varints(*numbers):
    out = bytearray()
    for n in numbers:
        while n > 127:
            out.append(n & 127 | 128)
            n >>= 7
        out.append(n)
    return bytes(out)


def archive(path, tiles, box=(-122.0, 46.7, -121.5, 47.0)):
    """A small archive of {(z, x, y): bytes}, Mount Rainier's box."""
    rows = sorted((standin.tile_id(*k), gzip.compress(v)) for k, v in tiles.items())
    ids = [i for i, _ in rows]
    root = gzip.compress(varints(len(rows), *[b - a for a, b in zip([0] + ids, ids)], *[1] * len(rows), *[len(b) for _, b in rows], *[1] + [0] * (len(rows) - 1)))
    meta = gzip.compress(json.dumps({"vector_layers": [{"id": "peak"}]}).encode())
    data = b"".join(b for _, b in rows)
    at = 127
    head = b"PMTiles\x03" + struct.pack("<8Q", at, len(root), at + len(root), len(meta), 0, 0, at + len(root) + len(meta), len(data))
    head += struct.pack("<3Q", len(rows), len(rows), len(rows)) + bytes([1, 2, 2, 1, 0, 14]) + struct.pack("<4i", *(round(v * 1e7) for v in box))
    with open(path, "wb") as fh:
        fh.write(head.ljust(127, b"\0") + root + meta + data)


class StandIn(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        path = os.path.join(self.dir.name, "a.pmtiles")
        self.tiles = {(0, 0, 0): b"world", (13, 1326, 2889): b"summit", (14, 2652, 5778): b"deeper"}
        archive(path, self.tiles)
        self.archive = standin.Archive(path)
        self.server = standin.server(self.archive, "b7", 0)
        self.url = f"http://127.0.0.1:{self.server.server_address[1]}"
        threading.Thread(target=self.server.serve_forever, daemon=True).start()

    def tearDown(self):
        self.server.shutdown()
        self.server.server_close()
        self.archive.file.close()
        self.dir.cleanup()

    def get(self, path, method="GET"):
        try:
            with urllib.request.urlopen(urllib.request.Request(self.url + path, method=method), timeout=10) as r:
                return r.status, r.read(), r.headers
        except urllib.error.HTTPError as e:
            with e:
                return e.code, e.read(), e.headers

    def test_the_curve_numbers_as_the_format_says(self):
        self.assertEqual([standin.tile_id(*t) for t in ((0, 0, 0), (1, 0, 0), (1, 0, 1), (1, 1, 1), (1, 1, 0), (2, 0, 0))], [0, 1, 2, 3, 4, 5])

    def test_it_answers_as_the_source_does(self):
        doc = json.loads(self.get("/planet")[1])
        self.assertEqual(doc["tiles"], [self.url + "/planet/b7/{z}/{x}/{y}.pbf"], "on the host the phone asked")
        self.assertEqual(doc["vector_layers"], [{"id": "peak"}])
        for (z, x, y), b in self.tiles.items():
            status, body, headers = self.get(f"/planet/b7/{z}/{x}/{y}.pbf")
            self.assertEqual((status, gzip.decompress(body), headers["Content-Encoding"]), (200, b, "gzip"))
        self.assertEqual(self.get("/planet/b7/14/2653/5778.pbf")[:2], (200, b""), "in the box: an empty tile")
        self.assertEqual(self.get("/planet/b7/14/100/100.pbf")[0], 404, "outside it")
        self.assertEqual(self.get("/planet/other/0/0/0.pbf")[0], 404, "another version")
        self.assertEqual(self.get("/planet/b7/0/x/0.pbf")[0], 404)

    def test_the_box_is_repeated_when_asked_to_be(self):
        box = self.archive.box
        self.assertEqual(standin.repeated(box, 14, 2652, 5778), (2652, 5778))
        for x, y in ((0, 0), (16383, 16383), (2652 + 500, 5778 - 300)):
            self.assertTrue(self.archive.inside(14, *standin.repeated(box, 14, x, y)))
        self.assertEqual(standin.answer(self.archive, "b7", "/planet/b7/14/100/100.pbf", "h", everywhere=True)[0], 200)

    def test_the_log_counts_what_was_asked(self):
        self.get("/planet")
        self.get("/planet/b7/0/0/0.pbf")
        self.get("/planet/b7/14/100/100.pbf")
        log = json.loads(self.get("/_log")[1])
        self.assertEqual((log["planet"], log["tiles"], log["status"], log["most"]), (1, 2, {"200": 2, "404": 1}, 1))
        self.get("/_log/clear", "POST")
        self.assertEqual(json.loads(self.get("/_log")[1])["tiles"], 0)

    def test_a_made_source_has_one_tile_everywhere(self):
        for size in (2_000, 40_000):
            made = standin.Made(size)
            status, body, headers = standin.answer(made, "b7", "/planet/b7/14/2652/5778.pbf", "h")
            self.assertEqual((status, headers["Content-Encoding"], gzip.decompress(body)), (200, "gzip", made.plain))
            self.assertLessEqual(abs(made.size - size), 2)
            self.assertEqual((made.plain[0], self.fields(made.plain)), (0x1A, [3]), "one layer, to the last byte")
            self.assertEqual(self.fields(made.plain[made.plain.index(b"\x0a\x04made"):]), [1, 3, 5, 15], "name, one key, extent, version")
        self.assertEqual(standin.answer(made, "b7", "/planet/b7/15/0/0.pbf", "h")[0], 404)
        self.assertEqual([standin.answer(made, "b7", p, "h", other=410)[0] for p in ("/a/b.tif", "/planet/b8/0/0/0.pbf")], [410, 404], "another host's file, and a version that is gone")

    @staticmethod
    def fields(b):
        """The numbers of a message's fields, the last one ending with it."""
        out, at = [], 0

        def number():
            nonlocal at
            n = shift = 0
            while True:
                c, at = b[at], at + 1
                n |= (c & 127) << shift
                shift += 7
                if c < 128:
                    return n
        while at < len(b):
            tag = number()
            out.append(tag >> 3)
            n = number()
            at += n if tag & 7 == 2 else 0
        assert at == len(b)
        return out

    def test_the_source_moves_on_to_another_version(self):
        self.assertEqual(self.get("/_build?name=b8", "POST")[0], 200)
        self.assertIn("/planet/b8/", json.loads(self.get("/planet")[1])["tiles"][0])
        self.assertEqual([self.get(f"/planet/{b}/0/0/0.pbf")[0] for b in ("b7", "b8")], [404, 200])
        self.assertEqual(self.get("/_nothing", "POST")[0], 404)

    def test_in_front_of_a_tile_server_it_passes_on_and_spoils_what_it_is_told_to(self):
        tile = b"\x89PNG" + bytes(200)

        class Behind(http.server.BaseHTTPRequestHandler):
            def log_message(self, *a):
                pass

            def do_GET(self):
                body = tile if self.path.startswith("/dem/") else b"{}"
                self.send_response(200 if self.path != "/dem/9/9/9.png" else 404)
                self.send_header("X-Kept", "yes")
                self.send_header("Content-Length", str(len(body)))
                self.end_headers()
                self.wfile.write(body)

            def do_POST(self):
                body = self.rfile.read(int(self.headers["Content-Length"]))[::-1]
                self.send_response(201)
                self.send_header("Content-Length", str(len(body)))
                self.end_headers()
                self.wfile.write(body)

        behind = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Behind)
        threading.Thread(target=behind.serve_forever, daemon=True).start()
        s = standin.server(self.archive, "b7", 0, front=f"http://127.0.0.1:{behind.server_address[1]}")
        threading.Thread(target=s.serve_forever, daemon=True).start()
        self.url = f"http://127.0.0.1:{s.server_address[1]}"
        try:
            status, body, headers = self.get("/dem/13/1/2.png?v=1")
            self.assertEqual((status, body, headers["X-Kept"]), (200, tile, "yes"))
            self.assertEqual(self.get("/dem/9/9/9.png")[0], 404)
            self.assertEqual(self.get("/planet/b7/0/0/0.pbf")[0], 200, "the vector source beside it")
            with urllib.request.urlopen(urllib.request.Request(self.url + "/area", data=b"abc", method="POST"), timeout=10) as r:
                self.assertEqual((r.status, r.read()), (201, b"cba"))
            self.get("/_fault?route=dem&what=page&every=2", "POST")
            self.assertEqual([self.get(f"/dem/13/{x}/2.png")[1] for x in range(4)], [tile, standin.PAGE, tile, standin.PAGE])
            self.assertEqual(self.get("/version")[1], b"{}", "no tile of that route")
            self.get("/_fault?what=cut", "POST")
            self.assertEqual(self.get("/dem/13/1/2.png")[1], tile[:-20])
            log = json.loads(self.get("/_log")[1])
            self.assertEqual((log["faults"], log["paths"]["/dem/13/1/2.png"]), (3, 3))
            self.get("/_fault?what=sea", "POST")
            self.assertEqual(self.get("/dem/13/1/2.png")[1], standin.sea())
            self.assertEqual((standin.sea()[:8], standin.sea()[-8:-4]), (b"\x89PNG\r\n\x1a\n", b"IEND"))
            self.get("/_fault?what=none", "POST")
            self.assertEqual(self.get("/dem/13/1/2.png")[1], tile)
        finally:
            for x in (s, behind):
                x.shutdown()
                x.server_close()


if __name__ == "__main__":
    unittest.main()
