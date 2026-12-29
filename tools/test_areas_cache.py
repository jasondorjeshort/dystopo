"""Tests of tools/areas-cache.py (T621), with made-up caches and a made-up public host. Run: python -m unittest test_areas_cache"""
import contextlib
import gzip
import importlib.util
import io
import json
import os
import re
import shutil
import tempfile
import threading
import time
import unittest
import urllib.error
import urllib.request
from unittest import mock

here = os.path.dirname(os.path.abspath(__file__))
spec = importlib.util.spec_from_file_location("areas_cache", os.path.join(here, "areas-cache.py"))
cache = importlib.util.module_from_spec(spec)
spec.loader.exec_module(cache)

OLD, NEW = "20260101_000000_pt", "20260108_000000_pt"
TILES = [(11, 332, 721), (12, 664, 1442), (12, 664, 1443)]


def planet(v):
    return json.dumps({"tiles": [f"https://tiles.example/planet/{v}/{{z}}/{{x}}/{{y}}.pbf"]})


class FakeHost:
    """Names [current] and gives the tiles of [serves], gzipped; 404 for the rest."""

    def __init__(self, current, serves, none=()):
        self.current, self.serves, self.none, self.asked = current, serves, none, []

    def __call__(self, req, timeout):
        self.asked.append(req.full_url)
        assert req.get_header("User-agent") == cache.AGENT
        m = re.search(r"/planet/(\w+)/(\d+)/(\d+)/(\d+)\.pbf$", req.full_url)
        if not m:
            data = planet(self.current).encode()
        elif m.group(1) not in self.serves or tuple(map(int, m.groups()[1:])) in self.none:
            raise urllib.error.HTTPError(req.full_url, 404, "no", {}, None)
        else:
            data = gzip.compress(b"tile")
        r = io.BytesIO(data)
        r.status = 200
        return r


class Folders(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.mkdtemp(prefix="t621-")
        self.addCleanup(shutil.rmtree, self.tmp, True)
        self.shared, self.set = os.path.join(self.tmp, "shared"), os.path.join(self.tmp, "set")
        env = mock.patch.dict(os.environ, {"DYSTOPO_CACHE": self.shared})
        env.start()
        self.addCleanup(env.stop)

    def fill(self, folder, version, tiles, names=None):
        if folder == self.set:
            cache.put(os.path.join(folder, cache.MARK), b"{}")
        cache.put(os.path.join(folder, "openfreemap", "planet.json"), planet(names or version).encode())
        for t in tiles:
            cache.put(cache.map_file(folder, version, t), b"held")

    def listing(self, folder):
        return sorted((os.path.join(d, f), os.path.getmtime(os.path.join(d, f))) for d, _, fs in os.walk(folder) for f in fs)


class Make(Folders):
    def test_the_version_most_is_held_of_and_only_the_rest_is_fetched(self):
        self.fill(self.shared, OLD, TILES[:2], names=NEW)  # the shared cache has moved on to a version of which it holds nothing
        before = self.listing(self.shared)
        web = FakeHost(NEW, {OLD, NEW})
        did = cache.make(self.set, [self.shared], TILES, host=cache.Host(web, 0))
        self.assertEqual((did["copied"], did["fetched"], did["requests"]), (2, 1, 2), "one tile, and the question whether the host still gives the version")
        s = cache.state(self.set, TILES)
        self.assertEqual((s["version"], s["tiles"], s["missing"], s["ok"], s["why"]), (OLD, 3, 0, True, None))
        with open(cache.map_file(self.set, OLD, TILES[2]), "rb") as f:
            self.assertEqual(f.read(), b"tile", "unzipped, as the server keeps it")
        self.assertEqual(self.listing(self.shared), before, "the shared cache is read only")
        self.assertEqual(cache.make(self.set, [self.shared], TILES, host=cache.Host(web, 0))["requests"], 0, "a whole set asks for nothing")

    def test_a_fresh_checkout_takes_the_current_one(self):
        did = cache.make(self.set, [self.shared], TILES, host=cache.Host(FakeHost(NEW, {NEW}, none=TILES[:1]), 0))
        self.assertEqual((did["fetched"], cache.state(self.set, TILES)["version"]), (3, NEW))
        self.assertEqual(os.path.getsize(cache.map_file(self.set, NEW, TILES[0])), 0, "an empty file: the host has none there")

    def test_a_version_the_host_gave_up(self):
        self.fill(self.set, OLD, TILES[:2])
        did = cache.make(self.set, [], TILES, host=cache.Host(FakeHost(NEW, {NEW}), 0))
        self.assertEqual((did["versionGone"], did["fetched"]), (OLD, 3))
        self.assertEqual((cache.state(self.set, TILES)["version"], cache.state(self.set, TILES)["ok"]), (NEW, True))
        self.assertFalse(os.path.isdir(os.path.join(self.set, "openfreemap", OLD)))

    def test_a_whole_set_stays_when_the_host_gave_its_version_up(self):
        self.fill(self.set, OLD, TILES)
        web = FakeHost(NEW, {NEW})
        cache.make(self.set, [], TILES, host=cache.Host(web, 0))
        self.assertEqual((cache.state(self.set, TILES)["version"], web.asked), (OLD, []))

    def test_nothing_is_fetched_when_told_so(self):
        self.fill(self.shared, OLD, TILES[:2])
        did = cache.make(self.set, [self.shared], TILES)
        self.assertEqual((did["copied"], did["fetched"]), (2, 0))
        self.assertEqual(cache.state(self.set, TILES)["missingTiles"], ["12/664/1443"])
        with self.assertRaises(RuntimeError):
            cache.make(os.path.join(self.tmp, "other"), [], TILES)

    def test_elevation_is_copied_with_its_source_where_there_is_some(self):
        self.fill(self.shared, OLD, TILES)
        for ext in ("png", "src"):
            cache.put(os.path.join(self.shared, "live", "best-v2", "13", "1328", f"2884.{ext}"), b"x")
        did = cache.make(self.set, [self.shared], TILES, [(13, 1328, 2884), (13, 1328, 2885)])
        self.assertEqual(did["elevationCopied"], 1)
        s = cache.state(self.set, TILES, [(13, 1328, 2884), (13, 1328, 2885)])
        self.assertEqual((s["elevation"], s["ok"]), (1, True), "what is not there is rendered")

    def test_the_servers_other_files_come_along(self):
        self.fill(self.shared, OLD, TILES)
        cache.put(os.path.join(self.shared, "geoids", "us", "a.bin"), b"x")
        cache.put(os.path.join(self.shared, "3dep13", "n47", "a.bin"), b"x")
        self.assertEqual([cache.make(self.set, [self.shared], TILES)["filesCopied"] for _ in range(2)], [1, 0])
        self.assertEqual((os.path.isfile(os.path.join(self.set, "geoids", "us", "a.bin")), os.path.isdir(os.path.join(self.set, "3dep13"))), (True, False))


    def test_the_elevation_that_is_not_there_is_asked_of_the_server(self):
        cache.put(os.path.join(self.set, "live", "best-v2", "13", "1", "2.png"), b"x")
        urls = []

        def get(url, timeout):
            urls.append(url)
            if url.endswith("/13/1/4.png"):
                raise urllib.error.HTTPError(url, 500, "no", {}, None)
            r = io.BytesIO(b"png")
            r.status = 200
            return r
        r = cache.render(self.set, "http://s", [(13, 1, 2), (13, 1, 3), (13, 1, 4)], get)
        self.assertEqual((sorted(urls), r["asked"], r["rendered"], r["notGiven"]), (["http://s/dem/13/1/3.png", "http://s/dem/13/1/4.png"], 2, 1, ["13/1/4"]))


    def test_the_time_for_the_elevation_is_limited(self):
        def get(url, timeout):
            self.assertLessEqual(timeout, 0.2)
            time.sleep(0.3)
            raise TimeoutError
        r = cache.render(self.set, "http://s", [(13, 1, y) for y in range(9)], get, at_once=2, limit_s=0.2)
        self.assertEqual((r["asked"], r["rendered"], r["notAsked"], len(r["notGiven"]), r["limitS"]), (9, 0, 7, 9, 0.2))


class Refused(Folders):
    """What is not this tool's to change stays as it was: `make --dir` on the shared cache would rewrite its planet.json and delete its version."""

    def refused(self, folder, says, sources=()):
        web, before = FakeHost(NEW, {NEW}), self.listing(self.tmp)
        with self.assertRaisesRegex(RuntimeError, says):
            cache.make(folder, list(sources), TILES, version=NEW, host=cache.Host(web, 0))
        self.assertEqual((self.listing(self.tmp), web.asked), (before, []), "nothing written, deleted or asked for")
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            self.assertEqual(cache.main(["make", "--dir", folder, "--no-fetch"]), 1)
            self.assertEqual(cache.main(["check", "--dir", folder]), 1)
        self.assertEqual(self.listing(self.tmp), before)
        check = json.loads(out.getvalue().splitlines()[1])
        self.assertRegex(check["refused"], says)
        self.assertEqual(check["why"], check["refused"], "not the advice to make it there")

    def test_the_shared_cache_and_what_lies_in_it(self):
        self.fill(self.shared, OLD, TILES)
        self.refused(self.shared, "is the shared tile cache")
        self.refused(os.path.join(self.shared, "openfreemap", ".."), "is the shared tile cache", [self.shared])
        self.refused(os.path.join(self.shared, "areas"), "or lies in it")
        cache.put(os.path.join(self.shared, cache.MARK), b"{}")
        self.refused(self.shared, "is the shared tile cache")

    def test_the_main_checkouts_cache_whatever_the_environment_says(self):
        with mock.patch.object(cache.subprocess, "run", return_value=mock.Mock(returncode=0, stdout=os.path.join(self.tmp, "main", ".git") + "\n")):
            self.fill(os.path.join(self.tmp, "main", "cache"), OLD, TILES)
            self.refused(os.path.join(self.tmp, "main", "cache"), "is the shared tile cache")

    def test_a_folder_that_the_tool_did_not_make(self):
        other = os.path.join(self.tmp, "other")
        self.fill(other, OLD, TILES)
        self.refused(other, "was not made by tools/areas-cache.py")
        self.refused(os.path.join(other, "openfreemap", "planet.json"), "was not made by")

    def test_an_absent_or_empty_folder_is_taken_and_a_cut_off_make_goes_on(self):
        os.makedirs(self.set)

        class Cut(FakeHost):
            def __call__(self, req, timeout):
                if len(self.asked) > 2:
                    raise urllib.error.URLError("cut off")
                return super().__call__(req, timeout)
        with self.assertRaises(OSError):
            cache.make(self.set, [], TILES, host=cache.Host(Cut(NEW, {NEW}), 0))
        self.assertTrue(os.listdir(self.set))
        cache.make(self.set, [], TILES, host=cache.Host(FakeHost(NEW, {NEW}), 0))
        self.assertTrue(cache.state(self.set, TILES)["ok"])


class Check(Folders):
    def said(self, *argv):
        out = io.StringIO()
        with contextlib.redirect_stdout(out), mock.patch.dict(os.environ, {"DYSTOPO_CACHE": self.shared}):
            code = cache.main([*argv])
        return code, json.loads(out.getvalue())

    def test_absent_and_incomplete_name_the_command(self):
        path = os.path.join(self.tmp, "list.json")
        with open(path, "w", encoding="utf-8") as f:
            json.dump({"map": cache.packed(TILES), "elevation": {}}, f)
        code, s = self.said("check", "--dir", self.set, "--list", path)
        self.assertEqual((code, s["ok"], s["version"], s["missing"]), (1, False, None, 3))
        self.assertIn("there is no set", s["why"])
        self.assertIn("python -I tools/areas-cache.py make", s["why"])
        self.assertIn("asks the public map host for 3 tiles, once", s["why"], "a fresh checkout with no cache")
        self.fill(self.shared, OLD, TILES[:2], names=NEW)
        self.assertEqual(self.said("check", "--dir", self.set, "--list", path)[1]["toFetch"], 1)
        self.fill(self.set, OLD, TILES[1:])
        code, s = self.said("check", "--dir", self.set, "--list", path)
        self.assertEqual((code, s["tiles"], s["missing"]), (1, 2, 1))
        self.assertIn(f"(version {OLD}) lacks 1 of 3, such as 11/332/721. Make it with: python -I tools/areas-cache.py make", s["why"])
        self.fill(self.set, OLD, TILES)
        self.assertEqual(self.said("check", "--dir", self.set, "--list", path)[0], 0)

    def test_the_list_in_the_repo(self):
        osm, dem = cache.listed()
        self.assertGreater(len(osm), 600)
        self.assertEqual((len(osm), len(dem)), (len(set(osm)), len(set(dem))))
        self.assertEqual(cache.unpacked(cache.packed(osm)), sorted(osm))


class Listing(unittest.TestCase):
    def test_what_the_offline_maps_did_not_give(self):
        lines = ["10:00:00 200 GET /osm/14/1/2.pbf?k=1 pack 10", "10:00:00 200 GET /osm/14/1/3.pbf pack+openfreemap 10", "10:00:00 500 GET /osm/14/1/4.pbf - b'x'",
                 "10:00:00 200 GET /dem/13/5/6.png 3dep13 9", "10:00:00 404 GET /dem/13/5/7.png none 9", "10:00:00 200 POST /areas - 9", "10:00:00 200 GET /version - 9"]
        self.assertEqual(cache.asked(lines), ({(14, 1, 3), (14, 1, 4)}, {(13, 5, 6)}))

    def test_what_is_counted_before_a_step(self):  # route-pieces and server-pieces were skipped, and green, for want of these
        spec = importlib.util.spec_from_file_location("areas_part_for_cache", os.path.join(here, "areas-part.py"))
        part = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(part)
        box = part.tiles_box(11, 330, 720, 331, 721)
        lines = [f"10:00:00 200 GET /live/sources?bbox={box}&dz=0&oz=11 - 9", "10:00:00 200 GET /osm/11/330/720.pbf pack 10"]
        self.assertEqual(cache.asked(lines), ({(11, 330, 721), (11, 331, 720), (11, 331, 721)}, set()), "not what an offline map gives whole")
        self.assertEqual(cache.asked([f"10:00:00 200 GET /live/sources?bbox={box}&dz=11&oz=0 - 9"])[1], {(11, x, y) for x in (330, 331) for y in (720, 721)})
        self.assertEqual(cache.asked([f"10:00:00 200 GET /live/sources?bbox={box}&dz=12&oz=11 - 9"]), (set(), set()), "the app's own question about a view")

    def test_packed(self):
        self.assertEqual(cache.packed([(14, 2, 7), (14, 2, 5), (14, 2, 6), (14, 3, 9), (11, 0, 0)]), {"11": "0:0", "14": "2:5-7 3:9"})

    def test_the_recorder_hands_on_and_writes_down(self):
        class Inner(cache.http.server.BaseHTTPRequestHandler):
            def do_GET(self):
                self.send_response(200)
                self.send_header("X-Dystopo-Source", "openfreemap")
                self.send_header("Content-Length", "3")
                self.end_headers()
                self.wfile.write(b"abc")

            def do_HEAD(self):
                self.send_response(200)
                self.send_header("Content-Length", "77")
                self.end_headers()

            def log_message(self, *a):
                pass
        inner = cache.http.server.ThreadingHTTPServer(("127.0.0.1", 0), Inner)
        log = io.StringIO()
        relay = cache.recorder(0, f"http://127.0.0.1:{inner.server_port}", log)
        for s in (inner, relay):
            threading.Thread(target=s.serve_forever, daemon=True).start()
            self.addCleanup(s.server_close)
            self.addCleanup(s.shutdown)
        at = f"http://127.0.0.1:{relay.server_port}/osm/14/1/3.pbf"
        with urllib.request.urlopen(at, timeout=10) as r:
            self.assertEqual(r.read(), b"abc")
        with urllib.request.urlopen(urllib.request.Request(at, method="HEAD"), timeout=10) as r:
            self.assertEqual(r.headers["Content-Length"], "77")
        self.assertRegex(log.getvalue().splitlines()[0], r"^\S+ 200 GET /osm/14/1/3\.pbf openfreemap 3$")


if __name__ == "__main__":
    unittest.main()
