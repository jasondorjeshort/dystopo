#!/usr/bin/env python3
"""T571: offline tests of tools/areas-part.py (the sweep's part areas); no device, no network."""
import importlib.util
import io
import json
import os
import re
import tempfile
import unittest
from contextlib import redirect_stderr

HERE = os.path.dirname(os.path.abspath(__file__))
spec = importlib.util.spec_from_file_location("areas_part", os.path.join(HERE, "areas-part.py"))
part = importlib.util.module_from_spec(spec)
spec.loader.exec_module(part)


class Store(unittest.TestCase):
    def test_listing(self):
        files = part.parse_store("100 8 no_backup/tiles/a/1.pbf\nstat: gone\n0 0 no_backup/tiles/b c.pbf\n")
        self.assertEqual(files, {"no_backup/tiles/a/1.pbf": (100, 4096), "no_backup/tiles/b c.pbf": (0, 0)})
        self.assertEqual(part.total(files), {"tiles": 2, "bytes": 100, "diskBytes": 4096})

    def test_overlap(self):
        a, b = {"1": (1, 1), "2": (2, 2)}, {"2": (2, 2), "3": (3, 3)}
        both = {**a, **b}
        self.assertEqual(part.overlap_problems(a, both, dict(a)), [])
        self.assertIn("1 tiles of the area kept are gone", part.overlap_problems(a, both, {"1": (1, 1)}))
        self.assertEqual(part.overlap_problems(a, {**both, "4": (4, 4)}, both), [], "a tile left behind is a figure, not a failure")
        self.assertEqual(part.overlap_problems(a, both, both), ["the removal freed nothing"])
        self.assertIn("the second area added no tile", part.overlap_problems(a, a, a))
        self.assertIn("the first area holds nothing", part.overlap_problems({}, b, {}))

    def test_circles_overlap_in_the_public_area(self):
        with open(os.path.join(os.path.dirname(HERE), "areas.json"), encoding="utf-8") as fh:
            w, s, e, n = json.load(fh)["areas"]["rainier"]["bbox"]
        for lat, lon in part.CIRCLES.values():
            self.assertTrue(w <= lon <= e and s <= lat <= n)
        self.assertLess((part.CIRCLES["B"][1] - part.CIRCLES["A"][1]) * 111320 * 0.684, 2 * part.RADIUS_M)


class HeldView(unittest.TestCase):
    def test_process_start(self):
        stat = "77 (a (b) c) S " + " ".join(["0"] * 18) + " 5000 1 2"  # started 50 s after the boot
        self.assertAlmostEqual(part.process_start_ms(stat, "60.00 9.9", "1000000000000"), 990_000, places=3)

    def test_instants(self):
        self.assertEqual(part.iso_ms("1970-01-01T00:00:02Z"), 2000)
        self.assertEqual(part.iso_ms("1970-01-01T00:00:02.250Z"), 2250)
        self.assertRaises(ValueError, part.iso_ms, "yesterday")

    def test_last_tile_is_the_last_answered(self):
        lines = [{"ts": "1970-01-01T00:00:02Z", "ms": 900, "route": "dem", "status": 200, "pack": "cache", "path": "/dem/1"},
                 {"ts": "1970-01-01T00:00:02.500Z", "ms": 10, "route": "osm", "status": 200, "pack": "cache", "path": "/osm/1"},
                 {"ts": "1970-01-01T00:00:09Z", "ms": 1, "route": "/health", "status": 200, "path": "/health"}]
        t = part.tiles_of(lines, 1000)
        self.assertEqual((t["tiles"], t["firstAskedMs"], t["lastTileMs"], t["lastTile"]), (2, 1000, 1900, "/dem/1"))
        self.assertEqual(t["tilesMs"], 900)
        self.assertEqual((t["routes"], t["statuses"], t["from"]), ({"dem": 1, "osm": 1}, {"200": 2}, {"cache": 2}))
        self.assertIsNone(part.tiles_of([], 0)["lastTileMs"])


class FakeCtx:
    """The steps' own calls, with no device behind them."""
    server = "http://10.0.2.2:1"

    def __init__(self):
        self.orphans = []
        self.dev = type("Dev", (), {"serial": "emulator-1"})()


class Run(unittest.TestCase):
    def setUp(self):
        self.kept = part.setup, part.restore, dict(part.STEPS), part.emu_reboot.before
        part.setup, part.restore, part.emu_reboot.before = (lambda c, f: f.update(maps=[])), (lambda c, f: []), (lambda *a: None)

    def tearDown(self):
        part.setup, part.restore, steps, part.emu_reboot.before = self.kept
        part.STEPS.clear()
        part.STEPS.update(steps)

    def test_a_step_that_raises_is_red_and_the_next_still_runs(self):
        def boom(ctx):
            raise RuntimeError("no")
        part.STEPS.update({"circle-full": boom, "held-view": lambda ctx: {"ok": True}})
        rep = part.run(FakeCtx(), ["circle-full", "held-view"])
        self.assertEqual([(s["step"], s["ok"], s.get("error")) for s in rep["steps"]],
                         [("circle-full", False, "RuntimeError: no"), ("held-view", True, None)])

    def test_a_failed_setup_runs_no_step_and_still_restores(self):
        def bad(ctx, found):
            found["server"] = "before"
            raise RuntimeError("no server")
        seen = []
        part.setup, part.restore = bad, lambda c, f: seen.append(f) or []
        rep = part.run(FakeCtx(), ["circle-full"])
        self.assertEqual((rep["steps"], rep["error"], seen), ([], "setup: RuntimeError: no server", [{"server": "before"}]))


class Arguments(unittest.TestCase):
    def test_steps(self):
        self.assertEqual(part.parse_steps(""), list(part.STEPS))
        self.assertEqual(part.parse_steps("held-view"), ["held-view"])
        self.assertRaises(ValueError, part.parse_steps, "held-view,nothing")

    def test_never_a_phone_nor_a_public_server(self):
        for argv in (["--serial", "R5CT", "--server", "http://10.0.2.2:8698"], ["--serial", "emulator-5574", "--server", "https://example.org"],
                     ["--serial", "emulator-5574", "--server", "none"]):
            with redirect_stderr(io.StringIO()), self.assertRaises(SystemExit) as e:
                part.main(argv + ["--out", os.path.join(tempfile.gettempdir(), "never.json")])
            self.assertEqual(e.exception.code, 2)


class Sweep(unittest.TestCase):
    def test_the_part_is_in_the_sweep_after_two_maps(self):
        with open(os.path.join(HERE, "sweep.ps1"), encoding="utf-8-sig") as fh:
            text = fh.read()
        self.assertRegex(text, r"\$runOrder = .*'two-maps', 'areas', 'release'")
        self.assertRegex(text, r"\$ceilings\['areas'\] = \d+")
        body = text[text.index("$null = Part 'areas'"):]
        self.assertIn("tools/areas-part.py", body[:900])
        self.assertLess(text.index("$null = Part 'areas'"), text.index("Stop-Server 'device-server' # T105: the debug parts are done"))

    def test_every_step_sits_in_its_tasks_block(self):
        with open(os.path.join(HERE, "areas-part.py"), encoding="utf-8") as fh:
            text = fh.read()
        opened = None
        for line in text.splitlines():
            m = re.fullmatch(r"# (end )?(T\d+[a-z]?)", line)
            if m:
                self.assertEqual(opened, m.group(2) if m.group(1) else None)
                opened = None if m.group(1) else m.group(2)
            if line.startswith("def step_"):
                self.assertIsNotNone(opened, line)
        self.assertIsNone(opened)


if __name__ == "__main__":
    unittest.main()
