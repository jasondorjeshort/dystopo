"""T612: tools/android-cold-start.py with a stand-in for the app: the figures it reads, that only a test app is measured, and that
what it planted and set is put back, also after a fault.  Run: python -I tools/test_android_cold_start.py"""
import argparse
import importlib.util
import os
import unittest

here = os.path.dirname(os.path.abspath(__file__))
spec = importlib.util.spec_from_file_location("android_cold_start", os.path.join(here, "android-cold-start.py"))
m = importlib.util.module_from_spec(spec)
spec.loader.exec_module(m)
m.log = lambda *a: None
m.time.sleep = lambda s: None

COLD = {
    "build": "measure", "classes": {"loaded": 24, "startMs": 20.0, "endMs": 61.5, "failure": None},
    "listing": {"startMs": 300.0, "endMs": 1000.0, "ms": 700.0, "files": 5012},
    "waits": [{"thread": "a", "atMs": 400.0, "ms": 600.0}, {"thread": "b", "atMs": 900.0, "ms": 100.0}],
    "firstRead": {"tile": "s/osm/13/1/1.pbf", "thread": "a", "atMs": 400.0, "ms": 601.0, "found": False},
    "firstTile": {"tile": "s/osm/13/1/2.pbf", "thread": "b", "atMs": 900.0, "ms": 102.0, "found": True},
}
TRACE = {"window": {"firstFrameMs": 800, "fullyLoadedMs": 2500}}
LAUNCH = {"stages": [{"name": "tiles", "ms": 30}, {"name": "online", "ms": 12}, {"name": "pending", "ms": 9}]}
EDGE = {"osm": "/osm/14/3008/6136.pbf", "dem": "/dem/14/3008/6136.png", "contours": "/contours/14/3008/6136.pbf"}


class Fake(m.App):
    """The app without a device: keeps what is planted and set, and fails where it is told to."""

    def __init__(self, planted=None, server="http://10.0.2.2:8765", fail=None, keep=False):
        self.package, self.planted, self.server, self.fail, self.keep = "x.measure", planted, server, fail, keep
        self.asked, self.launches = [], 0

    def adb(self, *args, timeout=120):
        return 0, ""

    def stop(self):
        self.asked.append("stop")

    def start(self):
        return {"amTotalMs": 900, "launchState": "COLD"}

    def up(self):
        pass

    def call(self, path, method="GET", timeout=60.0):
        self.asked.append(f"{method} {path}")
        if path.startswith("/debug/launch/plant?"):
            if self.planted:
                raise RuntimeError("409")
            self.planted = path
            if self.fail == "plant":
                raise OSError("gone")
            return {"found": {"files": "0:0", "areas": "0:0"}, "planted": {"files": 5012, "blocks": 3700}, "edge": EDGE}
        if method == "DELETE":
            if not self.keep:
                self.planted = None
            return {"removed": {}, "stillThere": 1 if self.keep else 0, "asFound": not self.keep}
        if path == "/debug/launch/cold":
            return dict(COLD, planted=self.planted)
        if path == "/settings":
            return {"server": self.server}
        if path.startswith("/settings?server="):
            self.server = path.split("=", 1)[1]
        if path == "/camera":
            return {"lat": 46.85, "lon": -121.76, "zoom": 11}
        return {}

    def cold_launch(self, edge=None):
        self.launches += 1
        if self.fail == self.launches:
            raise OSError("the device went away")
        cold = COLD if self.planted else dict(COLD, listing=dict(COLD["listing"], files=0))
        return m.line_of({"amTotalMs": 900, "launchState": "COLD"}, TRACE, LAUNCH, cold,
                         {r: {"status": 200, "bytes": 5, "ms": 100.0 + self.launches} for r in m.EDGE_ROUTES} if edge else None)


def args(scenes="empty,full,many,edge", launches=2):
    return argparse.Namespace(scenes=scenes.split(","), launches=launches, blocks=5000, areas=200, settle=0)


class ColdStart(unittest.TestCase):
    def test_only_a_test_app_is_measured(self):
        self.assertEqual(m.package_of("measure"), "io.github.jasondorjeshort.dystopo.measure")
        self.assertEqual(m.package_of("debug"), "io.github.jasondorjeshort.dystopo.debug")
        for name in ("release", "io.github.jasondorjeshort.dystopo", ""):
            with self.assertRaises(SystemExit):
                m.package_of(name)

    def test_the_figures_of_one_launch(self):
        ln = m.line_of({"amTotalMs": 900, "launchState": "COLD"}, TRACE, LAUNCH, COLD)
        self.assertEqual((ln["tilesMs"], ln["onlineMs"], ln["pendingMs"]), (30, 12, 9))
        self.assertEqual((ln["firstFrameMs"], ln["mapDrawnMs"], ln["listingMs"], ln["files"]), (800, 2500, 700.0, 5012))
        self.assertEqual((ln["firstTileMs"], ln["firstTileWaitMs"], ln["longestWaitMs"], ln["classesEndMs"]), (1002.0, 102.0, 600.0, 61.5))
        nothing = m.line_of({"amTotalMs": None, "launchState": None}, None, None, None)
        self.assertTrue(all(nothing[k] is None for k in nothing if k.endswith("Ms")))

    def test_places(self):
        lat, lon = m.corner("/osm/14/3008/6136.pbf")
        self.assertAlmostEqual(lon, 3008 / 16384 * 360 - 180, 5)
        self.assertTrue(40 < lat < 42, lat)
        inside = m.middle(5000, 1, EDGE["osm"])
        self.assertTrue(inside[0] < lat and inside[1] > lon, inside)

    def test_all_scenes_and_the_way_back(self):
        app = Fake()
        r = m.run(args(), app)
        self.assertEqual(m.problems(r), [])
        self.assertEqual({k: len(v["launches"]) for k, v in r["scenes"].items()}, {"empty": 2, "full": 2, "many": 2, "edge": 2})
        self.assertIsNone(r["scenes"]["empty"]["planted"])
        self.assertEqual(r["scenes"]["edge"]["medians"]["edgeMs"]["contours"], 107.5)
        self.assertNotIn("edgeMs", r["scenes"]["full"]["medians"])
        plants = [a for a in app.asked if "plant" in a]
        # one area, then many, then one again for the edge; each taken away before the next and at the end
        self.assertEqual([a.split("areas=")[-1] for a in plants], ["1", "DELETE /debug/launch/plant", "200", "DELETE /debug/launch/plant", "1", "DELETE /debug/launch/plant"])
        self.assertIsNone(app.planted)
        self.assertEqual(app.server, "http://10.0.2.2:8765")

    def test_the_edge_after_the_full_store_plants_once(self):
        app = Fake()
        m.run(args("full,edge"), app)
        self.assertEqual(sum("POST /debug/launch/plant" in a for a in app.asked), 1)

    def test_after_a_fault_all_is_put_back(self):
        for fail in ("plant", 2):  # the answer to the planting lost; a launch
            with self.subTest(fail):
                app = Fake(fail=fail)
                r = m.run(args("full"), app)
                self.assertIsNone(app.planted)
                self.assertEqual(app.server, "http://10.0.2.2:8765")
                self.assertIn("OSError", " ".join(m.problems(r)))

    def test_a_killed_runs_plant_goes_first_and_its_server_is_not_kept(self):
        app = Fake(planted="old", server=m.NO_SERVER)
        r = m.run(args("empty"), app)
        self.assertEqual(m.problems(r), [])
        self.assertIsNone(app.planted)
        self.assertEqual(app.server, "")

    def test_what_is_left_is_red(self):
        r = m.run(args("full"), Fake(keep=True))
        self.assertIn("not all gone", " ".join(m.problems(r)))

    def test_a_launch_without_its_figures_is_red(self):
        r = m.run(args("full", 1), Fake())
        r["scenes"]["full"]["launches"][0]["firstTileMs"] = None
        self.assertEqual(m.problems(r), ["full, launch 1: no firstTileMs"])

    def test_an_edge_tile_that_is_no_tile_is_red(self):
        r = m.run(args("edge", 1), Fake())
        ln = r["scenes"]["edge"]["launches"][0]
        ln["edge"]["dem"] = {"status": 404, "bytes": 9, "ms": 3.0}
        ln["edge"]["contours"] = {"status": 200, "bytes": 0, "ms": 3.0}
        self.assertEqual(m.problems(r), ["edge, launch 1: the dem tile's answer is 404 with 9 bytes",
                                         "edge, launch 1: the contours tile's answer is 200 with 0 bytes"])
        ln["edge"] = None
        self.assertEqual(len(m.problems(r)), 3)

    def test_an_empty_store_that_holds_files_is_red(self):
        r = m.run(args("empty", 1), Fake())
        ln = r["scenes"]["empty"]["launches"][0]
        ln["files"] = m.HANDFUL
        self.assertEqual(m.problems(r), [])
        ln["files"] = m.HANDFUL + 1
        self.assertEqual(m.problems(r), ["empty, launch 1: the store lists 11 files, not an empty one"])

    def test_a_full_store_that_lists_fewer_than_planted_is_red(self):
        for name in ("full", "many"):
            with self.subTest(name):
                r = m.run(args(name, 1), Fake())
                self.assertEqual(m.problems(r), [])
                r["scenes"][name]["launches"][0]["files"] = 5011
                self.assertEqual(m.problems(r), [f"{name}, launch 1: the store lists 5011 files of the 5012 planted"])

    def test_a_planting_far_short_of_the_asked_is_red(self):
        r = m.run(args("full", 1), Fake())
        r["scenes"]["full"]["planted"] = {"files": 500}
        self.assertEqual(m.problems(r), ["full, launch 1: 500 files were planted of about 5000"])


if __name__ == "__main__":
    unittest.main()
