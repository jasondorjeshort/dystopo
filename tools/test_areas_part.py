#!/usr/bin/env python3
"""T571: offline tests of tools/areas-part.py (the sweep's part areas); no device, no network."""
import base64
import copy
import gzip
import inspect
import hashlib
import importlib.util
import io
import json
import math
import os
import re
import shutil
import struct
import subprocess
import tarfile
import tempfile
import textwrap
import unittest
import urllib.error
import urllib.request
from contextlib import redirect_stderr
from unittest import mock

HERE = os.path.dirname(os.path.abspath(__file__))
spec = importlib.util.spec_from_file_location("areas_part", os.path.join(HERE, "areas-part.py"))
part = importlib.util.module_from_spec(spec)
spec.loader.exec_module(part)


class Store(unittest.TestCase):
    def test_a_listing_goes_in_groups_and_its_find_may_not_fail(self):
        self.assertIn("xargs -r -n 500 stat", part.stat_all("no_backup/tiles"))
        with self.assertRaises(RuntimeError):
            part.listing(0, "find: no_backup/tiles/x: Permission denied\n10 8 no_backup/tiles/y.pbf\n")

    def test_listing(self):
        files = part.parse_store("100 8 no_backup/tiles/a/1.pbf\nstat: gone\n0 0 no_backup/tiles/b c.pbf\n")
        self.assertEqual(files, {"no_backup/tiles/a/1.pbf": (100, 4096), "no_backup/tiles/b c.pbf": (0, 0)})
        self.assertEqual(part.total(files), {"tiles": 2, "bytes": 100, "diskBytes": 4096})

    def test_a_failed_listing_is_no_empty_store(self):
        self.assertEqual(part.listing(0, ""), {})
        self.assertEqual(part.listing(1, "find: no_backup/tiles: No such file or directory\n"), {})
        for out in ("", "error: device offline\n", "100 8 no_backup/tiles/a\nfind: Permission denied\n"):
            with self.assertRaisesRegex(RuntimeError, "listing the tile store: exit 1"):
                part.listing(1, out)

    def test_overlap(self):
        a, b = {"1": (1, 1), "2": (2, 2)}, {"2": (2, 2), "3": (3, 3)}
        both = {**a, **b}
        self.assertEqual(part.overlap_problems(a, both, dict(a)), [])
        self.assertIn("1 tiles of the area kept are gone", part.overlap_problems(a, both, {"1": (1, 1)}))
        self.assertEqual(part.overlap_problems(a, {**both, "4": (4, 4)}, both), [], "a tile left behind is a figure, not a failure")
        self.assertEqual(part.overlap_problems(a, both, both), ["the removal freed nothing"])
        self.assertIn("the second area added no tile", part.overlap_problems(a, a, a))
        self.assertIn("the first area holds nothing", part.overlap_problems({}, b, {}))

    def test_the_area_kept_is_judged_by_what_it_asks_for(self):
        a, both = {"1": (1, 1)}, {"1": (1, 1), "3": (3, 3)}
        whole = {"tiles": 580, "tilesHeld": 580, "missing": 0, "lacking": 0}
        self.assertEqual(part.overlap_problems(a, both, a, {"before": whole, "after it": whole}), [])
        for s in ({**whole, "tilesHeld": 579, "missing": 1}, {**whole, "lacking": 1}, None):
            got = part.overlap_problems(a, both, a, {"before": whole, "after it": s})
            self.assertEqual(len(got), 1, got)
            self.assertIn("after it, the area kept is not whole", got[0])

    def test_the_step_judges_by_the_tiles_asked_for_and_by_the_share(self):
        a, both = {"1": (1, 1)}, {"1": (1, 1), "3": (3, 3)}
        whole = {"tiles": 580, "tilesHeld": 580, "missing": 0, "lacking": 0}
        for last, share, ok in ((whole, 1.0, True), ({**whole, "tilesHeld": 500, "missing": 80}, 1.0, False), (whole, 0.999, False)):
            ctx = mock.Mock(circle_runs=1)
            ctx.only.return_value, ctx.download.return_value = {"A": "a1"}, ("b1", {"fetched": 1})
            ctx.held.side_effect, ctx.everything.return_value = [a, both], a
            ctx.stands.side_effect = [whole, whole, last]
            ctx.ask.side_effect = lambda path, *x, **k: {"coverage": {"share": share}, "ms": 1}
            with mock.patch.object(part, "total", len):
                r = part.step_overlap_remove(ctx)
            self.assertEqual(r["ok"], ok, r["error"])
            self.assertEqual(r["runs"][0]["keptShare"], share)
            self.assertEqual(r["runs"][0]["keptStands"]["after it"], last)

    def test_circles_overlap_in_the_public_area(self):
        with open(os.path.join(os.path.dirname(HERE), "areas.json"), encoding="utf-8") as fh:
            w, s, e, n = json.load(fh)["areas"]["rainier-park"]["bbox"]
        for name, (lat, lon) in part.CIRCLES.items():
            self.assertEqual(name != "D", w <= lon <= e and s <= lat <= n)
        self.assertLess((part.CIRCLES["B"][1] - part.CIRCLES["A"][1]) * 111320 * 0.684, 2 * part.RADIUS_M)


class AreaReaders(unittest.TestCase):
    """T567: what the step area-readers calls wrong."""
    GOOD = {"water": {"state": "ready", "count": 2, "copies": ["k/osm@1"]}, "ends": {"from": "A", "to": "B"}, "press": {"name": "B", "eleM": 2075},
            "scaleBar": {"name": "B"}, "track": {"status": "matched", "summits": [["B", 2075, 4, 2070]]}}

    def test_readers(self):
        self.assertEqual(part.reader_problems(self.GOOD, "k/"), [])
        self.assertEqual(part.reader_problems(self.GOOD, "map:"), ["water was read from ['k/osm@1']"])
        none = {"water": {"state": "ready", "count": 0, "copies": []}, "ends": {}, "press": None, "scaleBar": None, "track": {"status": "outside", "summits": []}}
        self.assertEqual(len(part.reader_problems(none, "k/")), 5)

    def test_the_card_during_a_download(self):
        now = {"summary": "4 water places", "drawnSummary": "4 water places", "waterMarkers": 4, "count": 4}
        self.assertEqual(part.card_problems(now), [])
        self.assertEqual(len(part.card_problems({**now, "drawnSummary": part.NOT_MAPPED})), 1)
        self.assertEqual(len(part.card_problems({**now, "waterMarkers": 0})), 1)
        self.assertEqual(len(part.card_problems({**now, "summary": part.NOT_MAPPED, "drawnSummary": part.NOT_MAPPED, "count": 0, "waterMarkers": 0})), 1)

    def test_credits(self):
        cases = {"area": {"line": "\u00a9 OpenStreetMap contributors", "drawsOsm": True}, "overview": {"line": "Natural Earth", "drawsOsm": False}}
        self.assertEqual(part.credit_problems(cases), [])
        cases["area-no-source"] = {"line": "Dystopo", "drawsOsm": True}
        self.assertEqual(part.credit_problems(cases), ["area-no-source: the credit line reads 'Dystopo'"])

    def test_a_case_with_no_copies_shows_nothing(self):
        line = "\u00a9 OpenStreetMap contributors"
        def of(want, *osm):
            return len(part.credit_problems({"case": {"line": line, "drawsOsm": True, "of": want, "viewCopies": {"osm": list(osm)}}}))
        self.assertEqual((of("k/", "k/osm@1"), of("k/"), of("k/", "map:rainier@1")), (0, 1, 1))
        self.assertEqual((of("", "other/osm"), of(""), of("", "map:rainier@1")), (0, 1, 1))
        self.assertEqual((of("map:", "map:rainier@1"), of("map:", "k/osm@1")), (0, 1))
        self.assertEqual(len(part.credit_problems({"case": {"line": line, "drawsOsm": True, "of": "k/", "viewCopies": None}})), 1)

    def test_the_lines_under_a_trip_of_notes(self):  # T638
        of = lambda before, kept: {"z12": {"before": {"share": before}, "kept": {"share": kept}}}
        self.assertEqual(part.noted_problems(of(0.093, 0.093)), [])
        self.assertEqual(len(part.noted_problems(of(0.093, 0.027))), 1)
        self.assertEqual(len(part.noted_problems(of(0.0, 0.0))), 1)

    def test_a_download_that_goes_on_after_the_network_was_away(self):  # T638
        whole = {"tiles": 522, "tilesHeld": 522, "missing": 0, "lacking": 0}
        of = lambda **k: {"state": "done", "failed": 0, "error": None, "stands": whole, **k}
        for r in (of(), of(failed=9)):  # asked for again by the same run
            self.assertEqual(part.resumed_problems(r), [])
        for r in (of(state="partial", failed=48), of(failed=9, stands={**whole, "tilesHeld": 513, "lacking": 1}), of(stands=None)):
            self.assertEqual(len(part.resumed_problems(r)), 1)

    def test_the_track_is_the_public_fixture(self):
        self.assertTrue(os.path.isfile(part.READERS_TRACK))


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


    def test_only_the_store_answers_a_held_view(self):
        def view(status=200, pack="online:host_1", route="dem", **more):
            lines = [{"ts": "1970-01-01T00:00:02Z", "ms": 1, "route": r, "status": 200, "pack": "online:host_1", "path": f"/{r}/1"} for r in ("dem", "osm")]
            lines.append({"ts": "1970-01-01T00:00:02Z", "ms": 1, "route": route, "status": status, "pack": pack, "path": "/x", **more})
            return part.tiles_of(lines, 0)
        for good in (view(), view(pack="area:T571 A"), view(pack="cache"), view(204, route="contours")):
            self.assertEqual(part.held_problems(good, "host_1", 0), [])
        for bad, says in ((view(204), "dem tiles answered"), (view(204, route="osm"), "osm tiles answered"), (view(404, route="contours"), "tiles answered"),
                          (view(pack="rainier"), "tiles from {'rainier': 1}"), (view(pack=None), "tiles from {'None': 1}"),
                          (view(pack="online:other"), "tiles from"), (view(widerZoom=12), "1 tiles cut from a wider zoom")):
            got = part.held_problems(bad, "host_1", 0)
            self.assertEqual(len(got), 1, got)
            self.assertIn(says, got[0])
        self.assertEqual(part.held_problems(view(), "host_1", 3), ["the network gave 3 tiles"])
        self.assertEqual(part.held_problems(view(), "host_1", None), ["the network gave None tiles"], "a missing count is no proof")
        self.assertEqual(len(part.held_problems(part.tiles_of([], 0), "host_1", 0)), 2)


class ClearRestart(unittest.TestCase):
    def test_what_a_start_after_a_clear_gets_wrong(self):
        good = {"fromSnapshot": True, "planned": 1414, "filesAfter": 1420, "indexEntries": 1420, "leftByClear": 0}
        self.assertEqual(part.clear_restart_problems(good), [])
        self.assertEqual(part.clear_restart_problems({**good, "leftByClear": part.MAP_OWN}), [], "the map on screen asks for its own")
        for more, says in (({"fromSnapshot": False}, "walked the store"), ({"indexEntries": 1}, "the index lists 1 of 1420 files"),
                           ({"filesAfter": 3}, "3 of the 1414 tiles written"),
                           ({"leftByClear": 1417}, "1417 files left by a clear")):
            got = part.clear_restart_problems({**good, **more})
            self.assertEqual(len(got), 1, got)
            self.assertIn(says, got[0])

    def test_the_index_written_in_between_is_tried_again_and_then_red(self):
        def ctx(replayed):
            asked = [""]

            def ask(path, method="GET", timeout=60):
                asked.append(path)
                return {"online": {"entries": 10, "fromSnapshot": True, "snapshot": {"journal": {"load": {"records": replayed.pop(0), "journals": 1}}}}}
            c = FakeCtx()
            c.clear = c.fill = c.save_index = c.look = c.ready = c.still = c.dev.restart = lambda *a: None
            c.store = lambda: {} if asked[-1].startswith("/online/cache/clear") else dict.fromkeys(map(str, range(10)))
            c.ask = lambda path, *a: asked.append(path) or {} if path != "/debug/cache" else ask(path)
            return c
        self.addCleanup(setattr, part, "FILL", part.FILL)
        part.FILL = 10
        r = part.step_clear_restart(ctx([None, 20]))
        self.assertEqual((r["ok"], len(r["runs"]), r["error"]), (True, 2, None))
        r = part.step_clear_restart(ctx([0, 5, 19]))
        self.assertEqual((r["ok"], len(r["runs"])), (False, 3))
        self.assertIn("each time", r["error"])

    @staticmethod
    def index(names, strings=()):
        """`tiles.index` as TileIndexSnapshot.write has it: [names] (prefix, z, x, y, ext), [strings] (folder, name)."""
        def num(v):
            out = b""
            while v > 0x7f:
                out, v = out + bytes([v & 0x7f | 0x80]), v >> 7
            return out + bytes([v])
        utf = lambda s: len(s.encode()).to_bytes(2, "big") + s.encode()
        groups = sorted({(p, e) for p, *_, e in names})
        b = f"DYSTOPO-TILE-INDEX\nformat: 2\ngeneration: 3\nentries: {len(names) + len(strings)}\n\n".encode() + num(len(groups))
        b += b"".join(utf(p) + utf(e) for p, e in groups) + num(len(names) + len(strings))
        for p, z, x, y, e in names:
            b += utf(f"{p}/{z}/{x}") + num(1) + num(groups.index((p, e)) + 1) + num(y) + num(40000) + num(300) + b"\1"
        for folder, name in strings:
            b += utf(folder) + num(1) + num(0) + utf(name) + num(5) + num(1) + b"\0"
        return b + part.zlib.crc32(b).to_bytes(8, "big")

    def test_the_names_in_the_saved_index(self):
        data = self.index([("s/osm@v1", 14, 2650, 5772, "pbf"), ("s/dem", 13, 1, 200, "png")], [("s", "odd"), ("", "top")])
        self.assertEqual(part.index_names(data), {"s/osm@v1/14/2650/5772.pbf", "s/dem/13/1/200.png", "s/odd", "top"})
        for bad, says in ((data[:-1] + bytes([data[-1] ^ 1]), "checksum"), (data.replace(b"format: 2", b"format: 3"), "format 2")):
            with self.assertRaisesRegex(ValueError, says):
                part.index_names(bad)

    def odd(self, more, lists=10, index=None):
        """The step with ten tiles in the store and index, and the files [more] beside them that Clear leaves."""
        own = [f"{part.STORE}/s/osm/14/1/{i}.pbf" for i in range(10)]
        cleared = []
        c = FakeCtx()
        c.clear = c.fill = c.save_index = c.look = c.ready = c.still = c.dev.restart = lambda *a: None
        c.store = lambda: dict.fromkeys(([] if cleared else own) + [f"{part.STORE}/{k}" for k in more])
        c.index = index or (lambda: set(own))

        def ask(path, *a):
            cleared.extend([path] if path.startswith("/online/cache/clear") else [])
            return {"online": {"entries": lists, "fromSnapshot": True, "snapshot": {"journal": {"load": {"records": 20, "journals": 1}}}}}
        c.ask = ask
        self.addCleanup(setattr, part, "FILL", part.FILL)
        part.FILL = 10
        out = part.step_clear_restart(c)
        return out, out["runs"][-1]

    def test_a_file_half_written_at_the_stop_is_a_figure(self):  # T621: 1,471 of 1,472 files, and one left by Clear
        tmp = "s/osm/14/1/77.pbf.412.tmp"
        out, r = self.odd([tmp])
        self.assertTrue(out["ok"], out["error"])
        self.assertEqual([r[k] for k in ("filesAfter", "tmpAfter", "indexLacks", "lacking", "leftByClear", "leftTmp", "left")], [10, 1, 0, [tmp], 0, 1, [tmp]])

    def test_a_whole_file_that_the_index_lacks_is_red_and_named(self):
        out, r = self.odd(["s/osm/14/1/77.pbf"])
        self.assertFalse(out["ok"])
        self.assertIn("the index lists 10 of 11 files", out["error"])
        self.assertIn("the index lacks 1 of the files: s/osm/14/1/77.pbf", out["error"])
        self.assertEqual((r["left"], r["leftByClear"]), (["s/osm/14/1/77.pbf"], 1))
        out, r = self.odd(["s/osm/14/1/77.pbf", "s/osm/14/1/78.pbf.4.tmp"], lists=11)  # the count alone would hide it
        self.assertIn("the index lacks 1 of the files: s/osm/14/1/77.pbf", out["error"])

    def test_names_that_cannot_be_read_do_not_hide_the_count(self):
        def index():
            raise RuntimeError("reading the store's index: exit 1")
        out, r = self.odd(["s/osm/14/1/77.pbf"], index=index)
        self.assertIn("the index lists 10 of 11 files", out["error"])
        self.assertIn("exit 1", r["lackingUnread"])

    def test_nothing_odd_asks_for_no_names(self):
        out, r = self.odd([], index=lambda: self.fail("no difference"))
        self.assertTrue(out["ok"], out["error"])
        self.assertNotIn("left", r)


class Blocks(unittest.TestCase):
    """T572a."""
    # What the routes answer of a whole area: its whole cells hold more than it asks for, and by its standing nothing lacks.
    ROUTE = DEM = {"blocks": 900, "trunkTiles": 59, "whole": 312, "staged": 0, "none": 647, "loose": 0, "tiles": 2100, "inBlocks": 700, "versions": {"s/osm@v1": 700}}
    WHOLE = {"blocks": 312, "missing": 0, "lacking": 0, "newer": 0, "heldBack": 0, "tiles": 1400, "tilesHeld": 1400, "tilesDone": 1400}
    GOOD = {"stop": {"fetched": 170, "there": 170}, "kill": {"fetched": 160, "lost": 0}, "fetchedInAll": 1500, "tiles": 1400,
            "standing": WHOLE, "area": {"osm": ROUTE, "dem": DEM, "blocksOnly": True}, "again": {"fetched": 0}, "offline": {"routeM": part.PIECES_HIKE_M + 20, "found": ["Longmire"]},
            "viewed": {"before": 1, "after": 1}, "lessDetail": {"tilesDeleted": 300, "shallow": 0, "standing": WHOLE}, "disk": {"files": 5, "listed": 5}}

    def test_what_a_download_into_blocks_gets_wrong(self):
        self.assertEqual(part.blocks_problems(self.GOOD), [])
        area = lambda **k: {"area": {"osm": {**self.ROUTE, **k}, "dem": self.DEM, "blocksOnly": True}}
        less_ = lambda **k: {"lessDetail": {**self.GOOD["lessDetail"], **k}}
        for more, says in (({"stop": {"fetched": 170, "there": 169}}, "a stop kept 169 of 170"), ({"kill": {"fetched": 1, "lost": 2}}, "a kill lost 2"),
                           ({"fetchedInAll": 1656}, "came twice"), (area(staged=1), "osm: 1 blocks aside"), ({"standing": {**self.WHOLE, "tilesHeld": 1399}}, "not whole"), ({"standing": None}, "not whole"),
                           ({"standing": {**self.WHOLE, "lacking": 1}}, "not whole"),
                           (area(versions={"a": 1, "b": 1}), "held in the copies"), ({"area": {"osm": self.ROUTE, "dem": self.DEM}}, "no mark"),
                           ({"again": {"fetched": 1}}, "fetched 1 tiles"), ({"offline": {"routeM": None, "found": ["x"]}}, "the hike is None"),
                           ({"offline": {"routeM": part.PIECES_HIKE_M, "found": []}}, "finds nothing"), ({"viewed": {"before": 1, "after": 2}}, "viewing"),
                           (less_(tilesDeleted=0), "less detail"), (less_(shallow=1), "less detail"), (less_(standing={**self.WHOLE, "missing": 1}), "less detail"), ({"disk": {"files": 6, "listed": 5}}, "on disk")):
            got = part.blocks_problems({**self.GOOD, **more})
            self.assertEqual(len(got), 1, (says, got))
            self.assertIn(says, got[0])

    def test_an_area_that_the_loop_has_not_read_yet_is_asked_again(self):
        ctx = mock.Mock(ask=mock.Mock(side_effect=[{"ledger": {}}, {"standing": None}, {"standing": self.WHOLE}]))
        with mock.patch.object(part.time, "sleep"):
            self.assertEqual(part.Ctx.stands(ctx, "a:1"), self.WHOLE)
        self.assertEqual(ctx.ask.call_args.args[0], "/areas/cells?id=a%3A1")

    def test_a_tile_loose_and_in_a_block_is_one(self):
        c = part.Ctx(mock.Mock(), "", "", 1, 1)
        c.dev.call.return_value = (200, {}, None)
        c.store = lambda: {part.STORE + "/s/osm@v1/11/1/2.pbf": (5, 4096), part.STORE + "/x": (1, 512)}
        c.ask = lambda path, *a, **k: {"tiles": {"s/osm@v1/11/1/2.pbf": 5, "s/osm@v1/12/2/4.pbf": 7}}
        self.assertEqual(part.total(c.everything()), {"tiles": 3, "bytes": 13, "diskBytes": 512})

    def test_a_release_from_before_the_blocks_has_loose_tiles_alone(self):
        c = part.Ctx(mock.Mock(), "", "", 1, 1)
        c.store = lambda: {part.STORE + "/s/osm@v1/11/1/2.pbf": (5, 4096)}
        c.dev.call.return_value = (404, None, "HTTP 404")
        self.assertEqual(part.total(c.everything()), {"tiles": 1, "bytes": 5, "diskBytes": 4096})
        c.dev.call.return_value = (500, None, "HTTP 500")
        self.assertRaises(Exception, c.everything)


class Reconcile(unittest.TestCase):
    """T573a: a tap that waits, and what the step reconcile calls wrong."""
    FREED = {"lost": 0, "left": 0, "freed": 900}
    GOOD = {"overlap": {**FREED, "asked": {"got": 0, "none": 0, "failed": 0}},
            "kill": {**FREED, "tiles": 900, "leftAtKill": 500, "seconds": 2.0, "trouble": None, "listed": False}, "map": {"maps": ["rainier"], "state": "done", "fetched": 0}}

    def test_a_tap_that_waits(self):
        d = {"id": "a1", "state": "done", "loop": {"busy": False, "taps": [{"area": "a1"}]}}
        self.assertTrue(part.tapped(d, "a1"))
        self.assertFalse(part.tapped(d, "a2"))
        self.assertFalse(part.tapped({"id": "a1", "state": "done"}, "a1"), "an older release")

    def test_what_the_loop_gets_wrong(self):
        self.assertEqual(part.reconcile_problems(self.GOOD), [])
        self.assertEqual(part.reconcile_problems({**self.GOOD, "map": {"maps": [], "state": None, "fetched": None}}), [], "no map on the phone")
        self.assertEqual(part.reconcile_problems({**self.GOOD, "map": {**self.GOOD["map"], "fetched": 2}}), [], "z6 and z7, which no map has")
        self.assertEqual(part.reconcile_problems({**self.GOOD, "rim": {"state": "done", "fetched": 29}}), [], "a circle at the map's edge is a figure")
        of = lambda what, **k: {**self.GOOD, what: {**self.GOOD[what], **k}}
        for r, says in ((of("overlap", lost=2), "overlap: 2 tiles of the area that stays"), (of("overlap", left=3), "overlap: 3 tiles that no area wants"), (of("overlap", freed=0), "overlap: the removal freed nothing"),
                        (of("overlap", asked={"got": 1, "none": 0, "failed": 0}), "asked the source"), (of("kill", lost=1), "kill: 1 tiles of the area that stays"),
                        (of("kill", leftAtKill=0), "not in the middle"), (of("kill", leftAtKill=900), "not in the middle"), (of("kill", listed=True), "on the list again"),
                        (of("kill", trouble="no room"), "the loop says 'no room'"), (of("map", fetched=part.ABOVE_A_MAP + 1), "3 tiles fetched"), (of("map", fetched=33), "33 tiles fetched"), (of("map", state="partial"), "ground: partial")):
            got = part.reconcile_problems(r)
            self.assertEqual(len(got), 1, (says, got))
            self.assertIn(says, got[0])


class Grant(unittest.TestCase):
    """T573b: what the steps grant and parts-older call wrong, and how they count."""
    ROW = {"state": "66% saved", "detail": ["Map tiles", "Continue (about 1 more tap)", part.PER_TAP], "actions": ["Show on map", "Continue", "Remove"]}
    FOUR = {**ROW, "state": "27% saved", "detail": ["Map tiles", "Continue (about 3 more taps)", part.PER_TAP]}
    QUIET = {"before the first": 0, "after it": 0, "after a restart": 0}
    RUN = {"size": 2000, "wants": 4450, "got": 2950, "atKill": 1010, "asked": 2950, "roads": 0, "bytes": 5_900_000, "view": 0, "untapped": QUIET, "rows": {"after the tap": ROW, "after a restart": ROW}}
    GOOD = {"runs": {"tiles": RUN, "bytes": {**RUN, "size": 40_000, "asked": 1215, "got": 1215, "bytes": 48_600_000, "rows": {"after the tap": FOUR, "after a restart": FOUR}}},
            "rest": {"taps": [2300], "roads": 800, "again": 0, "state": "Saved", "roadsRow": "Saved"}}

    def only(self, problems, says):
        self.assertEqual(len(problems), 1, (says, problems))
        self.assertIn(says, problems[0])

    @staticmethod
    def wrong(r):
        return part.grant_problems(r["runs"]) + part.continue_problems(r["rest"], r["runs"]["tiles"]["rows"].get("after the tap"))

    def test_the_requests_are_counted_at_the_stand_in(self):
        at = lambda z, lat, lon: (z, int((lon + 180) / 360 * (1 << z)), int((1 - part.math.asinh(part.math.tan(part.math.radians(lat))) / part.math.pi) / 2 * (1 << z)))
        path = lambda t: "/planet/made2000/%d/%d/%d.pbf" % t
        area, wide, view = at(14, *part.GRANT_AT), at(8, *part.GRANT_AT), at(8, *part.GRANT_VIEW)
        got = part.grant_asked({"/planet": 3, "/current/n47w122.tif": 9, path(area): 2, path(wide): 1, path(view): 4}, 2000)
        self.assertEqual(got, {"asked": 3, "bytes": 6000, "view": 4, "roads": 0, "tiles": {"%d/%d/%d" % area, "%d/%d/%d" % wide}})
        self.assertEqual(part.grant_asked({}, 2000)["asked"], 0)

    def test_the_tiles_of_the_countrys_roads_are_of_the_same_tap(self):
        got = part.grant_asked({"/planet/made2000/7/20/45.pbf": 1, "/planet/made2000/7/20/52.pbf": 1, "/planet/made2000/8/40/90.pbf": 2}, 2000)
        self.assertEqual({k: got[k] for k in ("asked", "roads", "bytes")}, {"asked": 4, "roads": 2, "bytes": 8000}, "south of the area's north too")

    def test_the_taps_that_what_is_missing_takes(self):
        self.assertEqual([part.taps_for(*x) for x in ((0, 2000), (1, 2000), (3000, 2000), (3001, 2000), (1250, 40_000), (1251, 40_000))], [0, 1, 1, 2, 1, 2])

    def test_what_a_tap_gets_wrong(self):
        self.assertEqual(self.wrong(self.GOOD), [])
        run = lambda **k: {**self.GOOD, "runs": {**self.GOOD["runs"], "tiles": {**self.RUN, **k}}}
        rest = lambda **k: {**self.GOOD, "rest": {**self.GOOD["rest"], **k}}
        row = lambda **k: run(rows={"after the tap": {**self.ROW, **k}})
        said = lambda n: self.ROW["detail"][:1] + [f"Continue (about {n} more taps)", part.PER_TAP]
        self.assertEqual(self.wrong(row(detail=said(2))), [], "within one")
        for r, says in ((run(asked=3001), "asked for 3001 tiles"), (run(asked=2900, bytes=50_000_001), "50000001 bytes"), (run(atKill=2950), "not inside the grant"), (run(atKill=0), "not inside the grant"),
                        (run(asked=1500, bytes=3_000_000), "proves nothing about the limit"), (run(untapped={**self.QUIET, "after a restart": 7}), "7 requests without a tap, after a restart"),
                        (row(state="0% saved"), "the row after the tap"), (row(state="Part saved"), "the row"), (row(actions=["Retry"]), "the row"), (row(detail=[part.PER_TAP]), "the row"), (row(detail=self.ROW["detail"][:2]), "the row"),
                        (row(detail=said(3)), "3 more taps, where 1500 tiles take 1"), (run(roads=4), "4 of the country's roads"),
                        (rest(taps=[]), "no tile asked for"), (rest(taps=[0]), "no tile asked for"), (rest(state="70% saved"), "says '70% saved'"), (rest(taps=[3001]), "one tap asked for 3001"), (rest(again=2), "2 tiles asked for that were on the phone"),
                        (rest(roadsRow="Part saved"), "the country's roads say 'Part saved'"), (rest(roads=0), "no tile of the country's roads"), (rest(taps=[1500, 900, 20]), "3 taps, where the row said about 1")):
            self.only(self.wrong(r), says)

    def test_a_tap_that_nothing_came_of_is_no_success(self):
        self.assertGreater(len(self.wrong({"runs": {"tiles": {**self.RUN, "atKill": 0, "asked": 0, "bytes": 0}}, "rest": {"taps": [], "roads": 0, "again": 0, "state": None, "roadsRow": None}})), 2)

    def test_the_loop_rests_before_nothing_is_counted(self):
        rests = {"waitsFor": None, "busy": False, "building": None}
        self.assertTrue(part.loop_rests(rests))
        for more in ({"waitsFor": "count"}, {"busy": True}, {"building": "pieces"}):
            self.assertFalse(part.loop_rests({**rests, **more}), more)
        self.assertFalse(part.loop_rests(None), "no loop says nothing")
        self.assertGreater(part.GRANT_RESTART_QUIET_S, 30, "AreaLoop.LEDGER_WAIT_MS")

    def test_what_an_area_that_was_really_saved_in_parts_loses(self):
        row = {**self.ROW, "state": "61% saved"}
        good = {"parts": {"count": 2, "saved": 1}, "rows": {"offline": row, "at the source": row, "moved": row}, "untapped": 0, "lost": 0, "changed": 0, "examples": [], "taps": [1700], "again": 0, "state": "Saved",
                "list": {"before": ["area:a1"], "after Continue": ["area:a1"]}, "pressed": {"Update": {"asked": 40, "state": "Saved", "newer": 0}}}
        self.assertEqual(part.public_problems(good), [])
        for more, wrong in (({"rows": {**good["rows"], "moved": {**row, "state": "60% saved"}}}, "not one share"), ({"rows": {"offline": {**row, "actions": ["Remove"]}}}, "the row offline"), ({"rows": {"moved": {**row, "detail": []}}}, "the row moved"),
                            ({"untapped": 3}, "3 requests without a tap"), ({"lost": 2}, "2 tiles gone"), ({"changed": 1}, "1 with other bytes"), ({"taps": [3001]}, "one tap asked for 3001"), ({"taps": []}, "no tile asked for"),
                            ({"list": {"before": ["area:a1"], "after Continue": ["area:a1", "area:a2"]}}, "the list's areas"), ({"list": {"before": []}}, "the list's areas"),
                            ({"pressed": {"Retry": {"asked": 0, "state": "Saved", "newer": 0}}}, "Retry: "), ({"pressed": {"Update": {"asked": 9, "state": "Saved", "newer": 2}}}, "Update: "),
                            ({"again": 5}, "5 tiles asked for that were on the phone"), ({"state": "90% saved"}, "says '90% saved'")):
            self.only(part.public_problems({**good, **more}), wrong)

    def test_what_an_area_saved_in_parts_loses(self):
        says = lambda move, state="31% saved", actions=("Continue", "Remove"): {"move": move, "state": state, "actions": list(actions)}
        kept = {"lost": 0, "changed": 0, "examples": [], "blocks": 150, "loose": 200, "both": 9}
        good = {"says": [says("before", "Part saved"), says("before"), says("held"), says("ended"), says("the next start")], "asked": [{"got": 0, "none": 0}] * 2, "killed": kept, "moved": kept, "state": "Saved"}
        self.assertEqual(part.older_problems(good), [])
        for more, wrong in (({"says": [says("before", "0% saved"), says("before")]}, "not one share"), ({"says": [says("before", "0% saved")]}, "not one share"), ({"says": [says("before", "Part saved"), says("held")]}, "before the mover began"),
                            ({"says": [says("before", actions=["Remove"])]}, "no Continue"), ({"killed": {**kept, "lost": 3}}, "killed: 3 tiles gone"), ({"moved": {**kept, "changed": 1}}, "1 with other bytes"),
                            ({"killed": {**kept, "loose": 0, "both": 0}}, "not in the middle"), ({"asked": [{"got": 4, "none": 0}]}, "without a tap"), ({"state": "31% saved"}, "after Continue")):
            self.only(part.older_problems({**good, **more}), wrong)
        self.assertEqual(len(part.older_problems({**good, "says": []})), 1)

    def test_what_an_unfinished_area_gets_wrong(self):
        route = {"distanceM": 4100, "server": False, "built": 2, "error": None, "message": None}
        half = {"whole": ["330/722", "330/721"], "row": {"state": "44% saved", "detail": ["Zooms z8-15"], "actions": ["Continue"]}, "route": route, "found": "Tumtum Peak"}
        work = {"seconds": 40.0, "runs": 1, "builds": 0}
        wait = lambda *what: {"waits": [{"for": w, "end": "ready", "at": "11:33:13.813"} for w in what]}
        way = {**wait("download:e"), "quietS": 20.4, "shown": [[0.1, "route", 12000.0], [9.0, "route", 12000.6]], "distanceM": 12000.0, "again": 12000.4}
        ready = {"state": "Saved", "detail": ["Routes: ready"], "actions": []}
        good = {"half": half, "work": {"to the Cancel": work}, "way": way, "builds": {"W": 0, "E": 1}, "rows": {"W": ready, "E": ready}}
        self.assertEqual(part.half_problems(good), [])
        self.assertEqual(part.half_problems({**good, "way": {**way, **wait("download:e", "e", "route")}}), [])  # each build once
        for more, wrong in (({"half": {**half, "whole": ["330/722", "331/722"]}}, "not in the middle"), ({"half": {**half, "whole": ["330/721"]}}, "not in the middle"),
                            ({"half": {**half, "row": {"state": "44% saved", "detail": ["Routes: building 4 %"], "actions": []}}}, "the row after the Cancel"),
                            ({"half": {**half, "route": {**route, "distanceM": None, "error": "no way"}}}, "no route over its whole blocks"), ({"half": {**half, "route": {**route, "server": True}}}, "by the server"),
                            ({"half": {**half, "route": {**route, "built": 0}}}, "built no piece"), ({"half": {**half, "found": None}}, "not the first hit"),
                            ({"work": {"x": {**work, "seconds": 4.0}}}, "proves nothing"), ({"work": {"x": {**work, "runs": 8}}}, "8 runs"), ({"work": {"x": {**work, "builds": 2}}}, "built 2 times before"),
                            ({"way": {**way, **wait()}}, "again 0 times"), ({"way": {**way, **wait("download:e", "e", "e")}}, "again 3 times"), ({"way": {**way, **wait("download:e", "e", "route", "w")}}, "again 4 times"),
                            ({"way": {**way, "quietS": 6.0}}, "looked at for 6.0 s"), ({"way": {**way, "shown": []}}, "did not stay"), ({"way": {**way, "shown": [[0.1, "route", 12000.0], [8.0, "planning", None]]}}, "did not stay"),
                            ({"way": {**way, "shown": [[0.1, "route", 12000.0], [8.0, "route", 12900.0]]}}, "did not stay"), ({"way": {**way, "shown": [[0.1, "route", 15000.0]], "distanceM": 15000.0}}, "asked anew"), ({"way": {**way, "distanceM": None}}, "asked anew"),
                            ({"builds": {"W": 2, "E": 1}}, "circle W: its routes were built 2 times"), ({"rows": {"W": {**ready, "detail": []}}}, "circle W: its routes are not ready")):
            self.only(part.half_problems({**good, **more}), wrong)

    def test_what_is_built_for_an_area_and_when(self):
        start, end = "area T571 E: asked for by the user\n", "area T571 E: done (done), 668 fetched\n"
        go, done = "routes for T571 E: build started (stale; heap 43 MB used)\n", "routes for T571 E: 3 pieces, 1387 nodes; built 2, taken over 0\n"
        self.assertEqual(part.built_early(go + start + end + go + end + go + done, "E"), 0)
        self.assertEqual(part.built_early(start + go + end + go, "E"), 1)
        self.assertEqual(part.built_early(start + go + go, "E"), 2)
        self.assertEqual(part.built(start + end + go + go + done + done.replace("E:", "W:"), "E"), 1)
        self.assertEqual(part.built(done + done.replace("built 2", "built 0"), "E"), 1, "a look that finds every piece there")
        served = done.replace("built 2, taken over 0", "built 0, taken over 0, from the server 3")
        self.assertEqual(part.built(served + served.replace("server 3", "server 0"), "E"), 1, "a server that has them ready")

    def test_the_rows_are_read_once_their_routes_are_ready(self):
        ready, yet = {"detail": ["Routes: ready"]}, {"detail": ["Routes: not built"]}
        for says, ends in (([yet, yet, ready], ready), ([yet] * 9, yet)):  # the worker looks for its next build every 2 s; one that never comes is told by its row
            clock = iter(range(0, 900, 30))
            with mock.patch.object(part, "row_of", side_effect=says), mock.patch.object(part.time, "sleep"), mock.patch.object(part.time, "time", side_effect=lambda: next(clock)):
                self.assertEqual(part.row_routes(None, "a1"), ends)

    def test_a_record_gets_its_parts(self):
        other = {"id": "w2", "contentId": "a2", "progress": {"state": "done"}}
        text = json.dumps({"version": 1, "saveCount": 4, "wants": [{"id": "w1", "contentId": "a1", "name": "A", "progress": {"state": "cancelled", "cancelled": True, "cursor": {}, "bytes": 5}}, other]})
        self.assertEqual(json.loads(part.with_parts(text, "a1")), {"version": 1, "saveCount": 4, "wants": [
            {"id": "w1", "contentId": "a1", "name": "A", "progress": {"state": "partial", "bytes": 5, "parts": part.PART_OF}}, other]})
        for none in ("a3", "w1"):
            with self.assertRaises(RuntimeError):
                part.with_parts(text, none)


class EditShape(unittest.TestCase):
    """T575: what the step edit-shape calls wrong."""
    SHOWN = {"downloadTiles": 0, "downloadBytes": 0, "freesBytes": 0}
    GOOD = {"grown": {"shown": {**SHOWN, "downloadTiles": 300, "downloadBytes": 9500}, "came": 300, "fetched": 300, "lost": 0, "freedBytes": 0, "cameBytes": 9000, "stored": 9100, "served": 320},
            "shrunk": {"shown": {**SHOWN, "freesBytes": 1000}, "came": 0, "lost": 300, "freedBytes": 1050, "changed": 0, "stored": -1060, "served": 12},
            "less": {"shown": {**SHOWN, "freesBytes": 500}, "came": 0, "lost": 60, "freedBytes": 500, "shallow": 0, "stored": -510, "served": 0},
            "undone": {"changed": False, "canSave": False, "blocks": 0, "same": True}, "refused": {"status": 409, "why": part.EDIT_TRIP_SAYS}, "sizes": {}}
    ROW = "23 MB downloaded \u00b7 100% on this phone"
    WIDE = {"shown": {"downloadTiles": 548, "downloadMapTiles": 348, "downloadBytes": 15_000_000, "renewsTiles": 348, "renewsLine": "Includes 348 tiles that replace older ones on this phone."},
            "came": 552, "fetched": 548, "cameMap": 350, "cameBytes": 16_000_000, "renewed": 348, "wants": 348, "rowBefore": ROW, "rowAfter": ROW}

    def test_the_sizes_of_a_widened_area(self):
        """T619"""
        self.assertEqual(part.sizes_problems("flat", self.WIDE), [])
        plain = {**self.WIDE, "shown": {**self.WIDE["shown"], "renewsTiles": 0, "renewsLine": None}, "renewed": 0, "wants": 0}
        self.assertEqual(part.sizes_problems("steep", plain), [])
        for more, says in (({"cameBytes": 30_000_000}, "bytes shown"), ({"cameBytes": 0}, "bytes shown"), ({"cameMap": 340}, "340 of the map"), ({"fetched": 440}, "440 fetched"), ({"came": 700}, "700 came"), ({"renewed": 300}, "300 did"),
                           ({"rowBefore": "23 MB downloaded (about 68 MB planned) \u00b7 100% on this phone"}, "finished row"), ({"rowAfter": None}, "finished row"),
                           ({"shown": {**self.WIDE["shown"], "renewsLine": None}}, "card says None")):
            bad = part.sizes_problems("flat", {**self.WIDE, **more})
            self.assertTrue(any(says in b for b in bad), (more, bad))
        self.assertTrue(part.sizes_problems("flat", {**plain, "wants": 348}), "the newer map was not noticed")
        far = {**self.WIDE, "cameBytes": 19_300_000}
        self.assertEqual((len(part.sizes_problems("flat", far)), part.sizes_problems("hills beside", far)), (1, []), "22 % too low")
        self.assertEqual(len(part.sizes_problems("hills beside", {**self.WIDE, "cameBytes": 21_000_000})), 1, "29 % too low, as it was without the floor")
        self.assertEqual(len(part.edit_shape_problems({**self.GOOD, "sizes": {"flat": {**self.WIDE, "cameMap": 1}}})), 1)

    SAYS = "This area is about 46 MB; 0.1 MB of your 40 MB offline budget is in use. Make the area smaller, choose less detail, or raise the budget in Settings \u203a Storage."
    REST = {"state": "partial", "error": SAYS, "came": 0, "lost": 0, "asked": 3}
    GUARD = {"before": 25_000_000, "shown": 12_800_000, "shownFits": True, "budget": 39_000_000, "stopped": {**REST, "came": 90, "asked": 95, "fetched": 90, "over": 2_500_000},
             "waited": REST, "restarted": REST, "retried": REST, "whole": {"state": "done", "error": None, "came": 200, "lost": 0, "asked": 112, "bytes": 60_000_000}}

    def test_the_budget_ends_a_pass(self):
        """T619"""
        self.assertEqual(part.guard_problems(self.GUARD), [])
        for of, more, says in (("budget", 60_000_000, "lie between"), ("shown", 14_500_000, "lie between"), ("shownFits", False, "lie between"), ("stopped", {"state": "done", "error": None}, "ended as done"),
                               ("stopped", {"error": "Stopped: the phone is full"}, "ended as partial"), ("stopped", {"over": 0}, "0 bytes past"), ("stopped", {"over": 30_000_000}, "30000000 bytes past"),
                               ("stopped", {"came": 80}, "90 tiles fetched"), ("stopped", {"came": 200}, "200 kept of 200"), ("waited", {"came": 4}, "waited"), ("restarted", {"asked": 400}, "restarted"),
                               ("retried", {"error": None}, "retried"), ("retried", {"lost": 1}, "retried"), ("whole", {"state": "partial"}, "larger budget"), ("whole", {"asked": 500}, "larger budget")):
            bad = part.guard_problems({**self.GUARD, of: {**self.GUARD[of], **more} if isinstance(more, dict) else more})
            self.assertTrue(any(says in b for b in bad), (of, more, bad))
        self.assertEqual(len(part.edit_shape_problems({**self.GOOD, "guard": {**self.GUARD, "waited": {**self.REST, "came": 4}}})), 1)

    OLD = {"size": 2_000, "aged": 30, "held": 2560, "newer": {"before": 11, "after": 11}, "said": 2, "taps": [3000, 1090], "again": 0, "state": "Update available",
           "shown": {"downloadMapTiles": 4090, "renewsTiles": 0, "renewsLine": None}, "update": {"asked": 2550, "lacks": 0, "newer": 0, "state": "Saved"}}

    def test_tiles_that_are_only_old(self):
        """T625"""
        self.assertEqual(part.old_problems(self.OLD), [])
        for more, says in (({"taps": [3000, 3000, 640]}, "2 taps said and 3 used"), ({"again": 800}, "800 tiles asked for that were"), ({"held": 100}, "proves nothing"), ({"said": None}, "proves nothing"), ({"aged": 0}, "0 blocks made old"),
                           ({"shown": {**self.OLD["shown"], "renewsTiles": 800, "renewsLine": "Includes 800"}}, "Includes 800"), ({"state": "Saved"}, "after them the row"),
                           ({"newer": {"before": 11, "after": 0}}, "0 blocks are old"), ({"update": {**self.OLD["update"], "lacks": 3}}, "the update")):
            bad = part.old_problems({**self.OLD, **more})
            self.assertTrue(any(says in b for b in bad), (more, bad))
        self.assertEqual(len(part.edit_shape_problems({**self.GOOD, "old": {**self.OLD, "again": 1}})), 1)
        square = lambda p: (math.floor((p[1] + 180) / 360 * 2048), math.floor((1 - math.asinh(math.tan(math.radians(p[0]))) / math.pi) / 2 * 2048))
        (x0, y0), (x1, _), (_, y1), south_west = map(square, part.squares_ring(part.OLD_AT, *part.OLD_SQUARES))
        self.assertEqual((x1 - x0 + 1, y1 - y0 + 1, south_west), (*part.OLD_SQUARES, (x0, y1)))
        top = square(part.squares_ring(part.OLD_AT, part.OLD_SQUARES[0], part.OLD_WIDER)[0])
        self.assertEqual((top[0], y1 - top[1] + 1), (x0, part.OLD_WIDER))

    def test_a_larger_tile_is_the_same_picture(self):
        """T619"""
        end = b"\0\0\0\0IEND\xaeB`\x82"
        a, b = (part.padded(b"\x89PNG\r\n\x1a\n" + b"x" * 40 + end, name, 1000) for name in ("/dem/13/1/2.png", "/dem/13/1/3.png"))
        self.assertEqual((len(a), a[-12:], a[:48]), (60 + 1000, end, b"\x89PNG\r\n\x1a\n" + b"x" * 40))
        n = int.from_bytes(a[48:52], "big")
        self.assertEqual((a[52:56], 48 + 12 + n), (b"tEXt", len(a) - 12))
        self.assertEqual(part.zlib.crc32(a[52:56 + n]), int.from_bytes(a[56 + n:60 + n], "big"))
        self.assertNotEqual(a, b)

    def test_each_wrong_is_named(self):
        self.assertEqual(part.edit_shape_problems(self.GOOD), [])
        bytes_ = lambda shown, came: {**self.GOOD, "grown": {**self.GOOD["grown"], "shown": {**self.SHOWN, "downloadTiles": 300, "downloadBytes": shown}, "cameBytes": came, "stored": came}}
        for shown in (3900000, 4286358, 4630000):
            self.assertEqual(part.edit_shape_problems(bytes_(shown, 4286358)), [], shown)
        for shown in (3800000, 4790000):  # T625: 11 % and 12 %
            self.assertEqual(len(part.edit_shape_problems(bytes_(shown, 4286358))), 1, shown)
        for of, more, says in (("grown", {"came": 260, "fetched": 260}, "300 tiles shown and 260 came"), ("grown", {"came": 0, "fetched": 0, "served": 0}, "nothing came"),
                               ("grown", {"shown": {**self.SHOWN, "downloadTiles": 300, "downloadBytes": 7000}}, "7000 bytes shown and 9000 came"), ("grown", {"stored": 4000}, "Storage counts 4000 bytes more"),
                               ("grown", {"served": 900}, "answered 900 tiles for 300"), ("grown", {"served": 200}, "answered 200 tiles for 300"), ("shrunk", {"stored": 0}, "Storage counts 0 bytes fewer"), ("less", {"served": 400}, "less: the server answered 400"),
                                ("grown", {"fetched": 310}, "310 tiles fetched"), ("grown", {"lost": 2}, "2 tiles of the old ground"),
                               ("shrunk", {"freedBytes": 0}, "shrunk: nothing freed"), ("shrunk", {"freedBytes": 2000, "stored": -2000}, "1000 bytes shown and 2000 freed"), ("shrunk", {"changed": 3}, "3 tiles more"),
                               ("less", {"shallow": 1}, "1 tiles gone that Less"), ("less", {"came": 4}, "4 tiles came"), ("undone", {"canSave": True}, "undone"), ("undone", {"same": False}, "undone"),
                               ("refused", {"why": None}, "refused")):
            bad = part.edit_shape_problems({**self.GOOD, of: {**self.GOOD[of], **more}})
            self.assertEqual(len(bad), 1, bad)
            self.assertIn(says, bad[0])

    def test_the_servers_count(self):
        body = json.dumps({"tiles": {"osm": {"cache": {"count": 40}, "missing": {"count": 2}}, "dem": {"pack": {"count": 8}}, "glyphs": {"x": {"count": 9}}}})
        seen = []
        self.assertEqual(part.server_tiles("http://10.0.2.2:8698", lambda url: seen.append(url) or (200, body, None)), 50)
        self.assertEqual(seen, ["http://127.0.0.1:8698/stats"])
        live = json.dumps({"tiles": {"osm": {"live": {"tiles": 7, "cached": 3}}, "dem": {"live": {"tiles": 5, "cached": 5}}}})
        self.assertEqual(part.server_tiles("http://10.0.2.2:8698", lambda url: (200, live, None)), 12)
        with self.assertRaises(RuntimeError):
            part.server_tiles("http://10.0.2.2:8698", lambda url: (0, b"", "refused"))

    def test_the_shape_lies_in_one_square(self):
        ring = [tuple(map(float, p.split(","))) for p in part.block_ring(part.CIRCLES["A"], 0.45, 0.3, 0.8, 0.7).split(";")]
        self.assertEqual(len(ring), 4)
        self.assertEqual({math.floor((lon + 180) / 360 * 2048) for _, lon in ring}, {math.floor((part.CIRCLES["A"][1] + 180) / 360 * 2048)})
        self.assertEqual(max(range(4), key=lambda i: sum(ring[i])), 1, "the second point is the north-east corner")


class Asks(unittest.TestCase):
    """T573c: what the step asks calls wrong."""
    AHEAD = {"segments": 4, "tiles": 90, "fetched": 0, "alreadyCached": 90, "inPacks": 0, "failed": 0, "bytes": 0, "changed": 0, "wants": 0}
    GOOD = {"trips": {"brought": 700, "corridors": 1, "asks": [2, 1], "changed": {"with the second": 0, "with the first deleted": 0, "with both deleted": 0}},
            "depth": {"corridor": 15, "read": 15}, "cut": {"fetched": 40, "corridors": 0, "changed": 0},
            "ahead": {"saved": AHEAD, "beside": {**AHEAD, "fetched": 60, "alreadyCached": 30, "bytes": 900_000}},
            "peaks": {"first": 40, "second": 42, "shared": 20, "freed": 20, "lost": 0, "over": 0, "left": 0, "changed": 0},
            "roads": {"part": {"brought": 60, "lost": 0, "listed": True}, "whole": {"brought": 300, "lost": 0, "listed": True, "isWhole": True}, "left": 0, "came": {"brought": 50, "listed": False, "left": 0}}}

    def problems(self, r):
        return part.trips_problems(r) + part.peaks_problems(r) + part.roads_problems(r)

    def test_each_half_is_judged_by_its_own_figures(self):
        g = self.GOOD
        for judge, keys in ((part.trips_problems, ("trips", "ahead", "cut", "depth")), (part.peaks_problems, ("peaks",)), (part.roads_problems, ("roads",))):
            self.assertEqual(judge({k: g[k] for k in keys}), [])

    def test_what_the_apps_own_asks_get_wrong(self):
        self.assertEqual(self.problems(self.GOOD), [])
        of = lambda kind, **k: {**self.GOOD, kind: {**self.GOOD[kind], **k}}
        ahead = lambda what, **k: of("ahead", **{what: {**self.GOOD["ahead"][what], **k}})
        roads = lambda what, **k: of("roads", **{what: {**self.GOOD["roads"][what], **k}})
        shallow = {**ahead("saved", fetched=30), "depth": {"corridor": 13, "read": 15}}
        for r, says in ((of("trips", brought=0), "trips: the first brought no tile"), (of("trips", asks=[1, 1]), "trips: 1 trips ask"), (of("trips", asks=[2, 2]), "2 with one deleted"),
                        (of("trips", corridors=2), "2 corridors for two trips"), (of("trips", changed={"with both deleted": 3}), "3 tiles more or fewer in blocks with both deleted"),
                        (ahead("saved", fetched=2), "2 tiles asked for on a line that is saved"), (ahead("beside", fetched=0), "nothing asked for"), (ahead("beside", changed=84), "beside: 84 tiles"),
                        (ahead("saved", wants=1), "1 areas more"), (ahead("beside", segments=0), "0 segments"), (ahead("beside", failed=1), "1 tiles failed"),
                        (of("peaks", second=0), "kept 40 and 0"), (of("peaks", freed=0), "freed 0"),
                        (shallow, "saved to z13 and read ahead to z15"), (of("cut", fetched=0), "was not under way"), (of("cut", corridors=1), "1 corridors left"), (of("cut", changed=7), "7 tiles more or fewer in blocks after"), (of("peaks", lost=5), "took 5"), (of("peaks", left=1), "1 tiles left"), (of("peaks", changed=1), "peaks: 1 tiles more"),
                        (roads("part", brought=0), "part: nothing was brought"), (roads("part", listed=False), "part: with the last area removed the row is gone"), (roads("whole", lost=9), "whole: with the last area removed the row is there and 9 of its tiles"),
                        (roads("whole", isWhole=False), "whole: the row was not whole before the area went"),
                        (of("roads", left=2), "2 tiles left after the row's Remove"), (roads("came", brought=0), "came with an area: nothing was brought"), (roads("came", listed=True), "came with an area: the row is there"),
                        (roads("came", left=4), "4 of its tiles left")):
            got = self.problems(r)
            self.assertEqual(len(got), 1, (says, got))
            self.assertIn(says, got[0])

    def test_the_country_whose_roads_are_cut(self):
        o = [{"country": "xa", "tiles": 90}, {"country": "xb", "tiles": 700}]
        self.assertEqual(part.roads_to_cut(o), "xb")
        self.assertEqual(part.roads_to_cut([{"country": "us", "tiles": 331}]), "us")  # the one offered for a circle at Rainier (RoadsLayer.kt MARGIN)
        for few in ([], o[:1]):
            with self.assertRaises(RuntimeError):
                part.roads_to_cut(few)

    def test_a_name_kept_for_a_sky_view(self):
        for key, is_one in (("/s/peaks/12/1/2.pbf", True), ("/s/peaks@v1/12/1/2.pbf", True), ("/s/osm@v1/12/1/2.pbf", False), ("/s/peaks/12/1/2.json", False)):
            self.assertEqual(bool(part.PEAK_TILE.search(part.STORE + key)), is_one, key)


class BlocksMove(unittest.TestCase):
    """T572b: what the steps blocks-move and blocks-move-long call wrong, and the reader of the block files."""
    ROUTE = {"loose": 0}
    TILES = {"finished": {"osm": 650, "dem": 666}, "stopped": {"osm": 778, "dem": 730}}  # as the app said on 2026-12-27
    STAY = {k: {"before": [], "since": [], "elsewhere": [], "own": {"finished": 0, "stopped": 0}, "listed": {"finished": f, "stopped": s}} for k, f, s in (("osm", 650, 778), ("dem", 666, 730))}
    ENDED = {"lost": 0, "changed": 0, "examples": [], "deep": 0, "unseen": 0, "state": "done", "why": None, "left": {}, "stay": STAY,
             "areas": {what: {"blocksOnly": what == "finished", **{k: {"loose": 0, "tiles": n} for k, n in t.items()}} for what, t in TILES.items()}}
    KILL = {"lost": 0, "changed": 0, "examples": [], "blocks": 150, "loose": 900, "both": 40}
    ROWS = [["T571 A", "cancelled"], ["T571 W", "done"]]
    QUIET = {"got": 0, "none": 0, "failed": 0}
    SHOWN = {"areas": {"T571 A": {"state": "Paused", "bytes": 4000, "have": 300, "share": 0.3, "whole": False, "held": 300}, "T571 W": {"state": "Saved", "bytes": 90000, "have": 1600, "share": 1.0, "whole": True, "held": 1600}},
             "views": {"14": {"chip's word": "Offline", "vector holder": "area"}}}
    LEDGER = {"state": "ready", "why": None, "records": 12, "rebuilt": False}
    GOOD = {"before": {"loose": 1900, "blocks": 0}, "kills": [KILL, KILL], "after": ENDED, "again": ENDED, "asked": [QUIET] * 4, "pieces": [0, 0, 0, 0],
            "shown": {"before": SHOWN, "after": SHOWN}, "marks": ["blocksOnly", "moved"], "marksAgain": ["blocksOnly", "moved"],
            "searchHeld": {"rebuilt": 3, "planned": 3}, "searchBuilt": {"rebuilt": 0}, "searchAfter": {"rebuilt": 0}, "routeM": {"before": 5000.0, "after": 5000.0}, "found": "Longmire", "rows": ROWS,
            "frames": [{"when": "after", "zoom": 14, "differs": 0.0, "problems": []}], "older": {"opened": True, "crashes": [], "rows": ROWS, "cells": LEDGER, "marks": [], "fetchedAgain": 1400},
            "twins": {"left": 0, "freed": {"tiles": 1450, "bytes": 9, "diskBytes": 9}}}

    def test_what_a_move_gets_wrong(self):
        self.assertEqual(part.move_problems(self.GOOD), [])
        ended = lambda **k: {"after": {**self.ENDED, **k}}
        area = lambda n, **k: ended(areas={**self.ENDED["areas"], n: {**self.ENDED["areas"][n], **k}})
        for more, says in (({"before": {"loose": 0, "blocks": 0}}, "nothing to move"), ({"kills": [self.KILL, {**self.KILL, "lost": 1}]}, "kill 2: 1 tiles gone"),
                           ({"kills": [{**self.KILL, "blocks": 0}]}, "kill 1 was not in the middle"), ({"kills": [{**self.KILL, "loose": 0, "both": 0}]}, "not in the middle"),
                           (ended(changed=2), "after: 0 tiles gone, 2 with other bytes"), (ended(state="ended", why="the phone is full"), "the phone is full"),
                           (ended(left={"damaged": 1}), "left {'damaged': 1}"),
                           (area("finished", blocksOnly=None), "no mark"), (area("stopped", blocksOnly=True), "marked as whole"), ({"asked": [self.QUIET, {**self.QUIET, "got": 4}]}, "asked for tiles"), ({"asked": [{**self.QUIET, "none": 1}]}, "asked for tiles"), (ended(unseen=2), "does not find 2"),
                           ({"pieces": [0, 1]}, "routing pieces"), ({"searchAfter": {"rebuilt": 2}}, "2 search shards built again at the start"), ({"searchBuilt": {"rebuilt": 1}}, "1 search shards built again by the move"),
                           ({"searchHeld": {"rebuilt": 0, "planned": 0}}, "no search shard before"), ({"marks": ["moved"]}, "the marks after the move"), ({"marksAgain": []}, "after the second upgrade"), ({"routeM": {"before": 5000.0, "after": None}}, "the hike is None"),
                           ({"found": None}, "the search finds None"), ({"frames": [{"when": "after", "zoom": 14, "differs": 0.1, "problems": []}]}, "differs in 10.0%"),
                           ({"frames": [{"when": "after", "zoom": 14, "differs": 0, "problems": ["2 tiles fetched"]}]}, "after, z14: 2 tiles fetched"),
                           ({"older": {**self.GOOD["older"], "crashes": ["FATAL"]}}, "crashes ['FATAL']"), ({"older": {**self.GOOD["older"], "marks": ["blocksOnly"]}}, "kept the marks"),
                           ({"older": {**self.GOOD["older"], "cells": {**self.LEDGER, "state": "failed"}}}, "reads the cell ledger"),
                           ({"older": {**self.GOOD["older"], "rows": []}}, "the older release lists []"), ({"twins": {**self.GOOD["twins"], "left": 7}}, "7 tiles are there twice"),
                           ({"twins": {**self.GOOD["twins"], "freed": {"tiles": 900}}}, "fetched 1400 tiles again"), ({"older": {**self.GOOD["older"], "fetchedAgain": 0}}, "fetched 0 tiles again")):
            got = part.move_problems({**self.GOOD, **more})
            self.assertEqual(len(got), 1, (says, got))
            self.assertIn(says, got[0])

    def test_the_list_of_an_areas_tiles_is_the_apps(self):
        """T583a: as long as the app says its areas are, and what a run of 2026-12-27 fetched for circle W at low zooms is on it, but not the corner cell its round shape does not touch."""
        self.assertEqual({what: {k: len(part.area_tiles(c, k)) for k in ("osm", "dem")} for what, c in part.MOVE_AREAS.items()}, self.TILES)
        w = part.area_tiles("W", "dem")
        self.assertLessEqual({(0, 0, 0), (6, 9, 21), (6, 11, 21), (6, 9, 23), (7, 19, 44), (7, 21, 46), (15, 5288, 11552), (15, 5303, 11559)}, w)
        self.assertFalse({(15, 5287, 11552), (15, 5304, 11559), (16, 10576, 23104)} & w)
        boxes = {(z, x, y) for z in range(part.CELL_Z, 16) for x0, y0, x1, y1 in part.tiles_round("W", z, "dem") for x in range(x0, x1 + 1) for y in range(y0, y1 + 1)}
        self.assertEqual(len(boxes - w), 16)

    def test_a_loose_tile_of_neither_area_is_a_note_with_its_name(self):
        """T583a: beside circle W, whose cells reach from 5288 to 5303, a view had fetched these after the area was made (the run of 2026-12-27)."""
        key = lambda x, y, z=15: f"s/dem@v1/{z}/{x}/{y}.png"
        there = {"loose": "a", "blocks": [], "deep": 0}
        seen = lambda *t: {**self.GOOD, "after": {**self.ENDED, "stay": part.stays(set(), {key(*x): there for x in t})}}
        r = seen((5287, 11550), (5304, 11555), (5305, 11559))
        self.assertEqual((part.move_problems(r), part.move_notes(r)), ([], ["after: 3 dem tiles of neither area stay loose: 15/5287/11550 15/5304/11555 15/5305/11559"]))
        for t in ((5288, 11552), (5303, 11559), (5304, 11551), (9, 21, 6), (0, 0, 0)):  # the last cells of W, A's beside it, and the wide tiles
            bad = part.move_problems(seen(t))
            self.assertIn("after: 1 dem tiles fetched since the stopped area was made are loose", bad[0], t)
            self.assertIn("lie loose, the app says 0", bad[1], t)
            self.assertEqual(part.move_notes(seen(t)), [], t)

    def test_the_step_and_the_app_must_agree_on_an_area(self):
        with_ = lambda what, **k: {**self.GOOD, "after": {**self.ENDED, "areas": {**self.ENDED["areas"], what: {**self.ENDED["areas"][what], "dem": {"loose": 0, "tiles": self.TILES[what]["dem"], **k}}}}}
        self.assertEqual(part.move_problems(with_("stopped", loose=3)), ["after: 0 dem tiles of the stopped area lie loose, the app says 3"])
        self.assertIn("the finished area has 667 dem tiles, not the 666 of this step's list", part.move_problems(with_("finished", tiles=667))[0])

    def test_a_loose_tile_of_the_stopped_area_is_a_note_only_when_it_was_there_before_the_area(self):
        key = lambda i, copy="dem@v1", ext="png": f"s/{copy}/15/{5298 + i}/11541.{ext}"  # in circle A alone
        name = lambda i: f"15/{5298 + i}/11541"
        there = lambda loose, *blocks: {"loose": loose, "blocks": list(blocks), "deep": 0}
        now = {key(1): there("a"), key(2): there("b"), key(3): there(None, "c"), key(4): there("d", "d"), key(5, "contours-v2-m-512@v1", "pbf"): there("e")}
        stay = part.stays({key(1), key(2), key(3)}, now)
        self.assertEqual(stay, {"osm": self.STAY["osm"], "dem": {**self.STAY["dem"], "before": [name(1), name(2)], "own": {"finished": 0, "stopped": 2}}})
        ended = lambda stay, n=2: {**self.GOOD, "after": {**self.ENDED, "stay": stay, "areas": {**self.ENDED["areas"], "stopped": {**self.ENDED["areas"]["stopped"], "dem": {"loose": n, "tiles": 730}}}}}
        self.assertEqual(part.move_problems(ended(stay)), [])
        self.assertEqual(part.move_notes(ended(stay)), [f"after: 2 dem tiles that were on the phone before the stopped area was made stay loose: {name(1)} {name(2)}"])
        self.assertEqual(part.move_notes(self.GOOD), [])
        fetched = part.stays({key(1)}, now)
        self.assertEqual((fetched["dem"]["before"], fetched["dem"]["since"]), ([name(1)], [name(2)]))
        since = f"after: 1 dem tiles fetched since the stopped area was made are loose: ['{name(2)}']"
        for r, says in ((ended(fetched), [since]), (ended(fetched, n=0), [since, "after: 2 dem tiles of the stopped area lie loose, the app says 0"]),
                        (ended(stay, n=3), ["after: 2 dem tiles of the stopped area lie loose, the app says 3"])):
            self.assertEqual(part.move_problems(r), says)
        r = {**self.GOOD, "after": {**self.ENDED, "areas": {**self.ENDED["areas"], "finished": {**self.ENDED["areas"]["finished"], "dem": {"loose": 2, "tiles": 666}}}}}
        self.assertIn("after: 2 dem tiles of the finished area are loose", part.move_problems(r))

    def test_what_the_app_says_otherwise_after_the_move(self):
        self.assertEqual(part.shown_problems(self.SHOWN, self.SHOWN, "after"), [])
        whole = self.SHOWN["areas"]["T571 W"]
        area = lambda **k: {**self.SHOWN, "areas": {**self.SHOWN["areas"], "T571 W": {**whole, **k}}}
        for now, says in ((area(state="Part saved"), "state Part saved, not Saved"), (area(held=1599), "held 1599, not 1600"), (area(whole=False), "whole False, not True"), (area(bytes=80000), "80000 bytes, not 90000"),
                          ({**self.SHOWN, "areas": {"T571 A": self.SHOWN["areas"]["T571 A"]}}, "no row for T571 W"),
                          ({**self.SHOWN, "views": {"14": {"chip's word": "Not on this phone", "vector holder": "area"}}}, "after, z14: the chip's word is Not on this phone, not Offline"),
                          ({**self.SHOWN, "views": {"14": {"chip's word": "Offline", "vector holder": "cache"}}}, "vector holder is cache")):
            got = part.shown_problems(self.SHOWN, now, "after")
            self.assertEqual(len(got), 1, (says, got))
            self.assertIn(says, got[0])
        self.assertEqual(part.shown_problems(self.SHOWN, area(bytes=90900), "after"), [], "a size counted anew")
        self.assertEqual(part.shown_problems(self.SHOWN, area(have=900), "after"), [], "T611: another release counts other tiles")

    def test_the_tiles_of_an_area_that_are_there(self):
        listed = {(k, z, x, y) for k, deepest in part.MOVE_DEEPEST.items() for z in range(8, deepest + 1) for x, y in part.circle_tiles("W", z)}
        names = [f"{part.STORE}/s/{k}@v1/{z}/{x}/{y}.{'pbf' if k == 'osm' else 'png'}" for k, z, x, y in listed]
        self.assertEqual(part.manifest_held("W", names), len(listed))
        self.assertEqual(part.manifest_held("W", names[1:] + [n.replace("@v1", "@v2") for n in names[2:]]), len(listed) - 1, "two versions of a tile are one")
        self.assertEqual(part.manifest_held("W", [f"{part.STORE}/s/contours@v1/12/1/2.pbf", f"{part.STORE}/s/osm@v1/7/20/45.pbf"]), 0)

    def test_other_bytes_in_a_block_are_red_whatever_lies_loose_beside_them(self):
        before = {"a": {"loose": "1", "blocks": [], "deep": 0}, "b": {"loose": "2", "blocks": ["3"], "deep": 0}}
        good = {"a": {"loose": "1", "blocks": ["1"], "deep": 0}, "b": {"loose": None, "blocks": ["3"], "deep": 0}}
        self.assertEqual((part.kept(before, good)["changed"], part.kept(before, good)["lost"]), (0, 0))
        for blocks in (["9"], ["1", "9"]):
            k = part.kept(before, {**good, "a": {"loose": "1", "blocks": blocks, "deep": 0}})
            self.assertEqual((k["changed"], k["examples"]), (1, ["a"]))

    def test_the_stores_read_as_they_come(self):
        out = io.BytesIO()
        with tarfile.open(fileobj=out, mode="w") as t:
            for name, data in ((f"{part.STORE}/s/osm@v1/11/331/722.pbf", b"root"), (f"{part.BLOCKS}/osm/ab/11-331-722_14_2_9.dyb1", self.block({0: b"root"}))):
                m = tarfile.TarInfo(name)
                m.size = len(data)
                t.addfile(m, io.BytesIO(data))
        c = part.Ctx(mock.Mock(exe="adb", serial="emulator-1"), "", "", 1, 1)
        c.dev.runas.return_value = (0, f"{part.STORE}\n{part.BLOCKS}\n")
        mv = part.Move(c)
        root = f"{part.STORE}/s/osm@v1/11/331/722.pbf"
        for listed, code, fine in (([root], 0, True), ([root, f"{part.STORE}/s/osm@v1/12/1/1.pbf"], 0, False), ([root], 1, False)):
            c.store = lambda listed=listed: {k: (4, 4096) for k in listed}
            p = mock.MagicMock(stdout=io.BytesIO(out.getvalue()), returncode=code)
            p.__enter__.return_value = p
            with mock.patch.object(part.subprocess, "Popen", return_value=p):
                if fine:
                    self.assertEqual(mv.disk(whole=False), part.tiles_on_disk(out.getvalue()))
                    self.assertIsNone(mv.tar)
                else:
                    self.assertRaises(RuntimeError, mv.disk, whole=False)

    def test_a_look_for_a_newer_version_is_no_request_for_a_tile(self):
        f = {"fetches": 0, "notFound": 0, "errors": 2, "probeFailures": 1, "recentErrors": ["unreachable: probe: ConnectException: x", "unreachable: version: x"]}
        self.assertEqual(part.asked_of(f), {"got": 0, "none": 0, "failed": 0, "why": []})
        asked = part.asked_of({**f, "errors": 3, "recentErrors": [*f["recentErrors"], "unreachable: connect failed"]})
        self.assertEqual(asked, {"got": 0, "none": 0, "failed": 1, "why": ["unreachable: connect failed"]})
        self.assertEqual(part.asked_of({**f, "recentErrors": []})["failed"], 1)
        self.assertIn("asked for tiles", part.move_problems({**self.GOOD, "asked": [asked]})[0])

    def test_a_viewed_tile_of_an_area_may_be_called_on_this_phone_later(self):
        said = lambda s: {**self.SHOWN, "views": {"14": {**self.SHOWN["views"]["14"], "chip's source": s}}}
        self.assertEqual(part.shown_problems(said("viewed earlier"), said("on this phone"), "after"), [])
        self.assertEqual(len(part.shown_problems(said("on this phone"), said("viewed earlier"), "after")), 1)

    def test_the_loop_has_to_rest_after_the_move(self):
        self.assertTrue(part.at_rest({"state": "idle"}))
        self.assertTrue(part.at_rest({"loop": {"busy": False, "releases": [], "taps": []}}))
        self.assertFalse(part.at_rest({"loop": {"busy": True, "releases": []}}))
        self.assertFalse(part.at_rest({"loop": {"busy": False, "releases": [{"kind": "remove"}]}}))
        got = part.move_problems({**self.GOOD, "again": {**self.ENDED, "loop": {"busy": True}}})
        self.assertEqual(len(got), 1, got)
        self.assertIn("again: the loop did not come to rest", got[0])

    def test_the_marks_of_one_area_are_its_own(self):
        c = part.Ctx(mock.Mock(), "", "", 1, 1)
        c.dev.runas.return_value = (0, '{"wants":[{"name":"T571 W","record":{"bytes":1}},{"name":"T571 A","record":{"moved":true}}]}')
        mv = part.Move(c)
        self.assertEqual((mv.marks(), mv.marks("T571 W"), mv.marks("T571 A")), (["moved"], [], ["moved"]))
        self.assertRaises(RuntimeError, mv.marks, "T571 X")

    def test_a_tile_gone_leaves_the_phone_as_it_is(self):
        with tempfile.TemporaryDirectory() as d:
            c = part.Ctx(None, "", d, 1, 1)
            mv = part.Move(c)
            mv.disk = lambda whole: setattr(mv, "tar", b"the stores") or {"a": {"loose": "1", "blocks": [], "deep": 0}, "b": {"loose": None, "blocks": [], "deep": 1}}
            before = {"a": {"loose": "1", "blocks": [], "deep": 0}}
            self.assertEqual((mv.safe(before, "after")["lost"], c.keep), (0, None))
            self.assertRaises(part.TilesGone, mv.safe, {**before, "b": {"loose": "2", "blocks": [], "deep": 0}}, "kill 1")
            self.assertIn("kill 1: 1 tiles gone (1 of them below", c.keep)
            with open(os.path.join(d, "blocks-move-stores.tar"), "rb") as fh:
                self.assertEqual(fh.read(), b"the stores")
        ran = []
        with mock.patch.multiple(part, setup=lambda *a: None, restore=lambda *a: ran.append("restore") or [], STEPS={"x": lambda c: ran.append("x") or setattr(c, "keep", "gone") or {"ok": False}, "y": lambda c: ran.append("y") or {"ok": True}}), \
                mock.patch.object(part.emu_reboot, "before", lambda *a: None):
            rep = part.run(part.Ctx(mock.Mock(serial="emulator-1"), "", "", 1, 1), ["x", "y"])
        self.assertEqual((ran, rep["keepPhone"]), (["x"], "gone"))

    def test_what_a_long_move_gets_wrong(self):
        watch, tour = {"blocks": 90, "notified": True}, {"count": 40}
        good = {"end": {"state": "done", "why": None, "left": {}}, "area": {"blocksOnly": False, "osm": self.ROUTE, "dem": self.ROUTE}, "kept": {"of": 48000, "lost": 0, "changed": 0, "examples": []}, "unseen": 0, "onScreen": watch, "offScreen": watch,
                "next": {"of": 0}, "during": tour, "after": tour}
        self.assertEqual(part.long_problems(good), [])
        for more, says in (({"end": {"state": "ended", "why": "x", "left": {}}}, "ended as ended"), ({"area": {**good["area"], "blocksOnly": True}}, "marked as whole"), ({"area": {**good["area"], "osm": {"loose": 2}}}, "are loose"), ({"kept": {**good["kept"], "lost": 1}}, "1 are gone"), ({"kept": {**good["kept"], "changed": 3}}, "3 with other bytes"), ({"kept": {**good["kept"], "of": 0}}, "of 0 tiles"),
                           ({"unseen": 2}, "does not find 2"),
                           ({"offScreen": {**watch, "notified": False}}, "no notification"), ({"onScreen": {**watch, "blocks": 0}}, "onScreen: no block"),
                           ({"next": {"of": 5}}, "5 blocks again"), ({"after": {"count": 0}}, "after the move")):
            got = part.long_problems({**good, **more})
            self.assertEqual(len(got), 1, (says, got))
            self.assertIn(says, got[0])

    def test_the_steps_do_not_run_without_their_options(self):
        c = part.Ctx(None, "", "", 1, 1)
        got = [part.STEPS[s](c) for s in ("blocks-move", "blocks-move-long")]
        self.assertEqual([(s["ok"], s["skipped"]) for s in got], [(None, "no --old-apk"), (None, "no --long")])

    def test_a_step_that_did_not_run_turns_the_part_neither_red_nor_silent(self):
        steps = [{"step": "blocks-area", "ok": True}, {"step": "blocks-move", "ok": None, "skipped": "no --old-apk"}]
        for more, code in (([], 0), ([{"step": "x", "ok": False}], 1), ([{"step": "x", "ok": None}], 1)):
            with tempfile.TemporaryDirectory() as d, mock.patch.multiple(part, attach=lambda dev: None, run=lambda ctx, names: {"steps": steps + more}), mock.patch.object(part.fx, "Device"), mock.patch("builtins.print"):
                self.assertEqual(part.main(["--serial", "emulator-1", "--server", "http://10.0.2.2:1", "--out", os.path.join(d, "a.json")]), code)

    def test_a_step_with_an_error_is_red_whatever_else_it_says(self):
        """T583a: pieces-on-use in part, with a fault found in the other part, left the part green."""
        ran = {"step": "blocks-area", "ok": True, "error": None}
        part_way = "in part: no round without a gain was seen"
        for more, code in (({"ok": False, "skipped": part_way, "error": "a hole was not built"}, 1), ({"ok": True, "skipped": part_way, "error": "a hole was not built"}, 1), ({"ok": None, "skipped": "no --long", "error": "x"}, 1),
                           ({"ok": True, "skipped": part_way, "error": None}, 0), ({"ok": True, "skipped": "no --other-server", "error": None}, 0), ({"ok": None, "skipped": "no --long", "error": None}, 0)):
            with self.subTest(more), tempfile.TemporaryDirectory() as d, mock.patch.multiple(part, attach=lambda dev: None, run=lambda ctx, names: {"steps": [ran, {"step": "x", **more}]}), mock.patch.object(part.fx, "Device"), mock.patch("builtins.print"):
                out = os.path.join(d, "a.json")
                self.assertEqual(part.main(["--serial", "emulator-1", "--server", "http://10.0.2.2:1", "--out", out]), code)
                with open(out, encoding="utf-8") as fh:
                    self.assertEqual(json.load(fh)["ok"], code == 0)

    @staticmethod
    def block(tiles, layer=1, z=11, x=331, y=722, version="v1"):
        """A block file by docs/reference/block-format.md: [tiles] by their place, None where the source has none, no entry where absent."""
        count = 1
        while count <= max(tiles):
            count = 4 * count + 1
        meta = json.dumps({"dataset": "s/osm", "origin": "source", **({"version": version} if version else {})}, separators=(",", ":")).encode()
        at, index, body = 64 + 40 * count + len(meta), b"", b""
        for i in range(count):
            b = tiles.get(i)
            state = 0 if i not in tiles else 2 if b is None else 1
            index += struct.pack(">QIIB", at + len(body) if b else 0, len(b or b""), 0, state) + bytes(23)
            body += b or b""
        head = b"DYBK" + struct.pack(">IBBBBIIHHQQIIQII", 1, 1, layer, z, 255, x, y, 2, 40, 9, at + len(body), count, len(meta), 64, 0, 0)
        return head + index + meta + body

    def test_a_block_file_is_read_by_its_format(self):
        copy, tiles = part.block_tiles(self.block({0: b"root", 2: b"north-east", 3: None, 20: b"last"}))
        self.assertEqual(copy, "s/osm@v1")
        self.assertEqual(tiles, [(11, 331, 722, "pbf", b"root"), (12, 663, 1444, "pbf", b"north-east"), (13, 1327, 2891, "pbf", b"last")])
        self.assertEqual(part.block_tiles(self.block({0: b"p"}, layer=2, version=None)), ("s/osm", [(11, 331, 722, "png", b"p")]))
        for bad in (self.block({0: b"root"})[:-1], b"DYBK" + struct.pack(">I", 2) + bytes(60)):
            self.assertRaises(ValueError, part.block_tiles, bad)

    def test_the_bytes_of_the_apps_own_test_are_read(self):
        with open(os.path.join(os.path.dirname(HERE), "shared", "src", "commonTest", "kotlin", "io", "github", "jasondorjeshort", "dystopo", "areas", "BlockFileTest.kt"), encoding="utf-8") as fh:
            text = fh.read()
        text = text[text.index("val metaHex = "):text.index("assertEquals(hex, BlockFile.encode(c)")]
        meta = re.search(r'"""(.*?)"""', text).group(1).encode().hex()
        parts = re.findall(r'"([0-9a-f]+)"|\bmetaHex\b', re.sub(r"//.*", "", text[text.index("val hex = "):].replace("HEAD_CRC", '"00000000"')))
        copy, tiles = part.block_tiles(bytes.fromhex("".join(p or meta for p in parts)))
        self.assertEqual((copy, [t[:4] for t in tiles], b"".join(t[4] for t in tiles)), ("d", [(9, 82, 180, "pbf")], b"123456789"))

    def test_the_two_stores_as_one(self):
        def tar(files):
            out = io.BytesIO()
            with tarfile.open(fileobj=out, mode="w") as t:
                for name, data in files.items():
                    m = tarfile.TarInfo(name)
                    m.size = len(data)
                    t.addfile(m, io.BytesIO(data))
            return out.getvalue()
        loose = {f"{part.STORE}/s/osm@v1/11/331/722.pbf": b"root", f"{part.STORE}/s/osm@v1/12/662/1444.pbf": b"nw", f"{part.STORE}/s/osm@v1/12/663/1444.pbf": b"ne",
                 f"{part.STORE}/s/osm@v1/9/82/180.pbf": b"far", f"{part.STORE}/s/osm@v1/9/82/181.pbf.0.tmp": b"unfinished"}
        before = part.tiles_on_disk(tar(loose))
        self.assertEqual(len(before), 4)
        left = {k: loose[k] for k in list(loose)[2:3]}
        now = part.tiles_on_disk(tar({**left, f"{part.BLOCKS}/osm/ab/11-331-722_n_2_9.dyb1": self.block({0: b"root", 1: b"other", 2: b"ne"}),
                                      f"{part.BLOCKS}/aside/osm_ab_9-82-180_n_2_9.dyb1": b"damaged"}))
        self.assertEqual(part.kept(before, now), {"of": 4, "lost": 1, "changed": 1, "examples": ["s/osm@v1/9/82/180.pbf", "s/osm@v1/12/662/1444.pbf"],
                                                  "loose": 0, "blocks": 2, "both": 1, "deep": 0})


    def test_a_tile_below_the_depth_a_file_names_is_lost_to_the_app(self):
        out = io.BytesIO()
        with tarfile.open(fileobj=out, mode="w") as t:
            for name, tiles in (("11-331-722_12_2_9", {0: b"root", 1: b"nw", 5: b"deep"}), ("11-331-723_n_2_9", {5: b"aside"})):
                data = self.block(tiles, y=int(name.split("_")[0].split("-")[2]))
                m = tarfile.TarInfo(f"{part.BLOCKS}/osm/ab/{name}.dyb1")
                m.size = len(data)
                t.addfile(m, io.BytesIO(data))
        now = part.tiles_on_disk(out.getvalue())
        there = lambda b: {"loose": hashlib.sha256(b).hexdigest(), "blocks": [], "deep": 0}
        got = part.kept({"s/osm@v1/12/662/1444.pbf": there(b"nw"), "s/osm@v1/13/1324/2888.pbf": there(b"deep"), "s/osm@v1/13/1324/2892.pbf": there(b"aside")}, now)
        self.assertEqual([got[k] for k in ("lost", "deep", "changed", "blocks", "examples")], [1, 1, 0, 2, ["s/osm@v1/13/1324/2888.pbf"]])

    def test_a_staged_file_is_read_by_what_it_holds_whatever_depth_it_names(self):
        out = io.BytesIO()
        with tarfile.open(fileobj=out, mode="w") as t:
            data = self.block({0: b"root", 1: b"nw", 5: b"deep"}, y=722)
            m = tarfile.TarInfo(f"{part.BLOCKS}/staging/osm/ab/11-331-722_12_2_9.dyb1")
            m.size = len(data)
            t.addfile(m, io.BytesIO(data))
        before = {"s/osm@v1/13/1324/2888.pbf": {"loose": hashlib.sha256(b"deep").hexdigest(), "blocks": [], "deep": 0}}
        got = part.kept(before, part.tiles_on_disk(out.getvalue()))
        self.assertEqual([got[k] for k in ("lost", "deep", "blocks")], [0, 0, 1])


class RoutePieces(unittest.TestCase):
    def test_what_search_over_the_shards_gets_wrong(self):
        names = {"W": "Longmire", "E": "Paradise"}
        good = {"old": {"top": names, "files": 2, "rebuilt": 0, "road": 1}, "built": {"top": names, "files": 0, "rebuilt": 1, "twice": [], "road": 1, "edge": 1}, "restart": {"top": names, "rebuilt": 0},
                "during": {"asked": 4, "missed": 0}, "removed": {"before": ["Cougar Falls"], "found": [], "kept": True}, "box": "Longmire", "memory": {"bytes": 1, "limitBytes": 2},
                "bench": {"shards": 1000, "one": {"medianMs": 9, "hits": 1}, "every": {"medianMs": 60, "hits": 20}, "none": {"medianMs": 80, "hits": 0}}}
        self.assertEqual(part.shards_problems(good), [])
        for more, says in (({"old": {**good["old"], "rebuilt": 1}}, "did not answer by themselves"), ({"old": {**good["old"], "top": {**names, "E": None}}}, "old: Paradise is not"),
                           ({"built": {**good["built"], "files": 1}}, "did not take the place"), ({"built": {**good["built"], "twice": ["Longmire"]}}, "listed twice"),
                           ({"restart": {"top": names, "rebuilt": 2}}, "2 shards built again"), ({"during": {"asked": 4, "missed": 1}}, "1 of 4 queries"),
                           ({"during": {"asked": 0, "missed": 0}}, "0 of 0 queries"), ({"removed": {**good["removed"], "found": ["Cougar Falls"]}}, "one area was removed"), ({"removed": {**good["removed"], "before": []}}, "one area was removed"),
                           ({"box": None}, "the search box"), ({"memory": {"bytes": 3, "limitBytes": 2}}, "more indexes in memory"),
                           ({"old": {**good["old"], "road": 2}}, "old: Longmire-to-Paradise Road is listed 2 times"), ({"built": {**good["built"], "road": 0}}, "built: Longmire-to-Paradise Road is listed 0 times"),
                           ({"built": {**good["built"], "edge": 0}}, "the wide tiles at the edge are not read"),
                           ({"bench": {**good["bench"], "one": {"medianMs": 101, "hits": 1}}}, "1000 shards: {'one': 101}"),
                           ({"bench": {**good["bench"], "every": {"medianMs": 107.3, "hits": 20}}}, "1000 shards: {'every': 107.3}"),
                           ({"bench": {**good["bench"], "none": {"medianMs": 100, "hits": 0}}}, "1000 shards: {'none': 100}")):
            got = part.shards_problems({**good, **more})
            self.assertTrue(len(got) == 1 and says in got[0], f"{says}: {got}")

    def reds(self, problems, good, cases):
        self.assertEqual(problems(good), [])
        for more, says in cases:
            got = problems({**good, **more})
            self.assertTrue(len(got) == 1 and says in got[0], f"{says}: {got}")

    def test_what_search_at_two_details_gets_wrong(self):
        names = {"W": "Longmire", "E": "Paradise"}
        self.reds(part.detail_problems, {"zooms": {"W": 13, "E": 14}, "files": 0, "old": names, "built": names, "twice": []}, (
            ({"built": {**names, "W": None}}, "built: Longmire is not"), ({"old": {**names, "W": None}}, "old: Longmire is not"), ({"files": 1}, "old index files"),
            ({"zooms": {"W": 14, "E": 14}}, "deepest zooms"), ({"twice": ["Paradise"]}, "listed twice")))

    def test_what_the_search_box_gets_wrong(self):
        good = {"rest": {"hits": "Paradise", "reads": 0}, "during": {"hits": "Longmire"}, "full": {"failed": 1, "files": 2, "shards": 0, "top": "Longmire", "tmp": [], "after": {"files": 0, "failed": 0}},
                "memory": {"fewer": 1, "files": 2, "after": {"fewer": 0, "files": 0}}, "damaged": {"rebuilt": 1, "top": "Longmire"},
                "restart": {"rebuilt": 0, "blocksCounted": 0, "cutShort": False, "top": "Longmire"}}
        self.reds(part.box_problems, good, (
            ({"rest": {"hits": "Paradise", "reads": 5}}, "5 indexes read"), ({"rest": {"hits": None, "reads": 0}}, "the box shows None"), ({"during": {"hits": None}}, "no hit while"),
            ({"full": {**good["full"], "files": 1}}, "a full storage"), ({"full": {**good["full"], "failed": 0}}, "a full storage"), ({"full": {**good["full"], "tmp": ["files/search/shards/8-41-90-search.idx.tmp"]}}, "parts of files"), ({"full": {**good["full"], "after": {"files": 0, "failed": 1}}}, "room again"),
            ({"memory": {**good["memory"], "files": 0}}, "0 old files"), ({"memory": {**good["memory"], "after": {"fewer": 1, "files": 0}}}, "memory again"),
            ({"damaged": {"rebuilt": 0, "top": None}}, "damaged"), ({"restart": {**good["restart"], "cutShort": True}}, "after a start"), ({"restart": {**good["restart"], "blocksCounted": 9}}, "after a start")))

    def test_what_search_over_a_map_gets_wrong(self):
        good = {"first": {"top": "Paradise", "cutShort": False, "rebuilt": 0}, "files": 0, "switched": {"under": {"shard": "8/41/90"}, "failed": {}, "error": None, "top": "Paradise"},
                "blocksCounted": 40, "lookMs": 900, "again": {"blocksCounted": 0, "lookMs": 200, "rebuilt": 0},
                "typed": {"letters": [{"q": "p", "ms": 700, "cutShort": True, "top": None}, {"q": "paradise", "ms": 700, "cutShort": False, "top": "Paradise"}], "boxMs": 900}}
        p, paradise = good["typed"]["letters"]
        self.reds(part.map_problems, good, (
            ({"first": {**good["first"], "cutShort": True}}, "first query"), ({"files": 1}, "old index file"), ({"switched": {**good["switched"], "top": None}}, "removed and added"),
            ({"switched": {**good["switched"], "error": "closed"}}, "removed and added"), ({"again": {"blocksCounted": 3, "lookMs": 200, "rebuilt": 0}}, "second start"),
            ({"again": {"blocksCounted": 0, "lookMs": 200, "rebuilt": 1}}, "second start"), ({"typed": {"letters": [{**p, "ms": 2600}, paradise], "boxMs": 900}}, "past their time"),
            ({"typed": {"letters": [p, {**paradise, "cutShort": True}], "boxMs": 900}}, "does not give the place"), ({"typed": {"letters": [p, paradise], "boxMs": 9000}}, "letter by letter")))

    def test_what_search_gets_wrong_about_a_lake(self):
        both = ["8/46/88", "8/47/88"]
        good = {"border": {"listed": 1, "shards": both, "holders": both}, "edge": {"listed": 1, "shards": both, "holders": both[:1]}}
        self.reds(part.lakes_problems, good, (({"border": {**good["border"], "listed": 2}}, "border: Lake McDonald is listed 2 times"), ({"edge": {**good["edge"], "listed": 0}}, "edge: Lake McDonald is listed 0"),
                                              ({"border": {**good["border"], "holders": both[:1]}}, "only ['8/46/88'] of the shards")))
        with open(os.path.join(os.path.dirname(HERE), "areas.json"), encoding="utf-8") as fh:
            w, s, e, n = json.load(fh)["areas"]["glacier-park"]["bbox"]
        side = 47 / 256 * 360 - 180
        for (lat, lon), radius in part.SHARDS_LAKES.values():
            self.assertTrue(w <= lon <= e and s <= lat <= n)
        (_, lon), radius = part.SHARDS_LAKES["border"]
        self.assertLess(abs(side - lon) * 111320 * 0.66, radius, "the border runs through it")
        (_, lon), radius = part.SHARDS_LAKES["edge"]
        self.assertGreater((side - lon) * 111320 * 0.66, radius, "one shard alone")

    def test_which_shards_have_the_lake(self):
        def entry(name, alt, kind):
            return b"".join(bytes([len(t.encode())]) + t.encode() for t in (name, alt)) + bytes([kind]) + b"\0" * 11
        lake, code = part.SHARDS_LAKE, part.LAKE_CODE
        files = {"8/46/88": entry("Apgar", "", 5) + entry(lake, "", code), "8/47/88": entry(lake, "Lac McDonald", code),
                 "8/45/88": entry(lake + " Lodge", "", code) + entry(lake, "", 41)}

        class Dev:
            def runas(self, script, timeout=0):
                shard = script.split("/")[-1].removesuffix("-search.idx").replace("-", "/")
                return 0, "\n".join(textwrap.wrap(base64.b64encode(files[shard]).decode(), 76)) + "\n"
        find = part.Search(type("C", (), {"dev": Dev()}))
        x = {"shards": {"list": [{"shard": s} for s in (*files, "overview")]}}
        self.assertEqual(find.holders(x, lake, code), ["8/46/88", "8/47/88"])
        self.assertFalse(part.shard_has(entry(lake, "", code)[:14], lake, code), "a file cut after the name")

    def test_what_another_server_takes_away(self):
        own = {"place": "Longmire", "walkM": 900, "peaks": ["Mount Ararat"]}
        self.reds(part.other_problems, {"own": own, "other": own}, (({"other": {**own, "walkM": None}}, "walkM is None, not 900"), ({"other": {**own, "peaks": []}}, "peaks is []")))
        self.assertIn("with its own server: no walkM", part.other_problems({"own": {**own, "walkM": None}, "other": own}))
        self.assertIsNone(part.step_search_other_server(type("C", (), {"other": ""}))["ok"])

    def test_a_place_listed_twice(self):
        a = {"name": "Longmire", "kind": "village", "lat": 46.75, "lon": -121.81}
        self.assertEqual(part.listed_twice([a, {**a, "lat": 46.751}]), ["Longmire"])
        self.assertEqual(part.listed_twice([a, {**a, "lat": 46.9}, {**a, "kind": "peak"}, {**a, "name": "Paradise"}]), [])
        # The app takes two of one name for one place within 1.0 km (MultiPackSearch.DUPLICATE_KM), not within a square of that side.
        self.assertEqual(part.listed_twice([a, {**a, "lat": 46.758, "lon": -121.80}]), [], "1.17 km apart")
        self.assertEqual(part.listed_twice([a, {**a, "lon": -121.7975}]), ["Longmire"], "0.95 km apart")

    def test_a_place_that_two_queries_find_is_not_listed_twice(self):
        road, other = {"name": "Longmire-to-Paradise Road", "kind": "road", "lat": 46.77, "lon": -121.77}, {"name": "Longmire", "kind": "hamlet", "lat": 46.75, "lon": -121.81}
        find = part.Search(None)
        find.hits = {"Longmire": [other, road], "Paradise": [road]}.get
        self.assertEqual(find.twice(("W", "E")), [])
        find.hits = {"Longmire": [other, road], "Paradise": [road, {**road, "lon": -121.771}]}.get
        self.assertEqual(find.twice(("W", "E")), ["Longmire-to-Paradise Road"])

    def test_what_the_shared_pieces_get_wrong(self):
        good = {"distanceM": 9346.2, "layers": ["area", "area"], "blocksOfEach": [4, 4], "buildsAfterBoth": 6, "holes": [],
                "upgrade": {"built": 0, "adopted": 3, "distanceM": 9346.2, "oldFileLeft": False},
                "kill": {"stoppedAt": 1, "resumedFrom": 1, "built": 2, "of": 3},
                "swept": {"circle": "W", "own": ["330/722"], "row": True, "before": ["330/721", "330/722", "331/721", "331/722", "332/721", "332/722"], "after": ["331/721", "331/722", "332/721", "332/722"], "distanceM": 6000.0}}
        self.assertEqual(part.pieces_problems(good), [])
        self.assertEqual(part.pieces_problems({**good, "kill": {**good["kill"], "resumedFrom": 2, "built": 1}}), [], "the piece in work was done after all")
        for more, says in (({"layers": ["area", "disc"]}, "no route across"), ({"buildsAfterBoth": 8}, "8 pieces built for areas of [4, 4] blocks"), ({"buildsAfterBoth": 3}, "3 pieces built"),
                           ({"distanceM": 29016.3, "upgrade": {**good["upgrade"], "distanceM": 29016.3}}, "not the trail's 9346 m"),
                           ({"upgrade": {**good["upgrade"], "built": 1}}, "not taken over"), ({"upgrade": {**good["upgrade"], "distanceM": None}}, "not taken over"),
                           ({"upgrade": {**good["upgrade"], "oldFileLeft": True}}, "file is still there"),
                           ({"kill": {**good["kill"], "resumedFrom": 0, "built": 3}}, "lost more than"), ({"holes": ["11/1/1: gone"]}, "holes"),
                           ({"swept": {"setup": "every circle lies under an offline map"}}, "setup, not the app: every circle lies under an offline map"),
                           ({"swept": {**good["swept"], "row": False}}, "nothing to sweep"), ({"swept": {**good["swept"], "own": ["663/802"]}}, "nothing to sweep"),
                           ({"swept": {**good["swept"], "after": good["swept"]["before"]}}, "roads row: ['330/722']"),
                           ({"swept": {**good["swept"], "after": ["331/721", "331/722", "332/722"]}}, "['332/721']"), ({"swept": {**good["swept"], "distanceM": None}}, "of None m")):
            got = part.pieces_problems({**good, **more})
            self.assertEqual(len(got), 1, got)
            self.assertIn(says, got[0])

    def test_own_blocks(self):  # T578c: a map keeps the pieces under its box, switched off or not
        w, e, rainier = [-121.881, 46.710, -121.749, 46.800], [-121.781, 46.725, -121.649, 46.815], [-121.95, 46.68, -121.45, 46.98]
        self.assertEqual(part.blocks_under(w), {"330/722", "331/722"})
        self.assertEqual(part.own_blocks(w, [e]), {"330/722"})
        self.assertEqual(part.own_blocks(w, [e, rainier]), set(), "the sweep's own map lies over both circles")
        self.assertEqual(part.own_blocks(w, [e, None]), set(), "a map whose box is not known")
        self.assertEqual(part.own_blocks(None, [e]), set())
        lat, lon = part.CIRCLES["D"]
        d = [lon - 0.056, lat - 0.045, lon + 0.056, lat + 0.045]
        self.assertEqual(part.own_blocks(d, [e, rainier]), part.blocks_under(d))
        with open(os.path.join(os.path.dirname(HERE), "areas.json"), encoding="utf-8") as fh:
            west, south, east, north = json.load(fh)["areas"]["glacier-park"]["bbox"]
        self.assertTrue(west < lon < east and south < lat < north, "a public area of areas.json")

    def test_the_tiles_round_a_circle(self):  # T578c
        self.assertEqual(part.tiles_round("D", 8), [(45, 87, 48, 89)])  # the z8 side at 113.906 W runs through the circle
        self.assertEqual(part.tiles_round("D", 14), [(x, y, x + 7, y + 7) for x in (3000, 3008) for y in (5648, 5656)], "whole cells, as a download takes them")
        self.assertEqual(part.tiles_round("D", 10), [(184, 352, 191, 359)])
        for name in part.CIRCLES:
            for z in part.GROUND_ZOOMS:
                for x0, y0, x1, y1 in part.tiles_round(name, z):
                    self.assertLess((x1 - x0 + 1) * (y1 - y0 + 1), 400, "what GET /live/sources counts at most")
                    self.assertEqual(FakeServer.touched(part.tiles_box(z, x0, y0, x1, y1), z), [(x, y) for x in range(x0, x1 + 1) for y in range(y0, y1 + 1)])

    def test_the_ground_a_server_must_have(self):  # T578c
        at = "http://10.0.2.2:8816"
        whole = FakeServer()
        self.assertEqual(part.ground_problems(at, ["W", "E", "D"], whole), [])
        x, y = 1503, 2827
        self.assertIn(f"http://127.0.0.1:8816/dem/8/{x >> 5}/{y >> 5}.png", whole.asked, "circle D has elevation at z8 alone")
        self.assertIn("http://127.0.0.1:8816/dem/13/1324/2889.png", whole.asked)
        self.assertIn("&minZoom=8&maxZoom=14&demMaxZoom=8&", part.Ctx.query(None, "D"))
        self.assertIn("&detail=full&", part.Ctx.query(None, "W"))
        self.assertEqual({u.split("8816/")[1].split("?")[0].split("/")[0] for u in whole.asked}, {"live", "dem"}, "no vector tile is asked for, which the server would fetch")
        lacking = FakeServer(lacks={(14, 2 * x, 2 * y), (14, 2 * x + 1, 2 * y), (8, 45, 87)})
        self.assertEqual(part.ground_problems(at, ["W", "D"], lacking), ["the server lacks vector tiles for circle D: 1 of 12 at z8, 2 of 256 at z14"])
        self.assertFalse([u for u in lacking.asked if "/dem/" in u], "nothing is rendered for a step that is not run")
        flat = FakeServer(flat={(8, x >> 5, y >> 5), (12, x >> 1, y >> 1), (13, 1324, 2889), (13, 1324, 2888)})
        self.assertEqual(part.ground_problems(at, ["W", "D"], flat), ["the server lacks elevation tiles for circle W: 2 of 64 at z13", "the server lacks elevation tiles for circle D: 1 of 12 at z8"],
                         "a server without the elevation is not made to ask its hosts for it; circle D takes none below z8")
        self.assertFalse([u for u in flat.asked if "/dem/" in u])
        blind = part.ground_problems(at, ["W"], FakeServer(lacks={(14, 2648, 5778)}, build=None))
        self.assertEqual(len(blind), 2)
        self.assertIn("ask it for /version", blind[1])
        self.assertIn("not a serve --live", part.ground_problems(at, ["W"], lambda url: (404, b"", "HTTP 404"))[0])
        self.assertIn("not a serve --live", part.ground_problems(at, ["W"], lambda url: (200, b"[]", None))[0])
        self.assertIn("answered for 0 of 9 vector tiles", part.ground_problems(at, ["W"], lambda url: (200, b'{"osm": {}}', None))[0])
        self.assertIn("no elevation tile 13/", part.ground_problems(at, ["W"], FakeServer(dem=(200, b"", None)))[0])
        self.assertIn("HTTP 502", part.ground_problems(at, ["W"], FakeServer(dem=(502, b"", "HTTP 502")))[0])

    def test_the_tiles_a_failed_download_lacked(self):  # T619: a new build of the public map, of which a server that is cut off holds less
        at, needs = "http://10.0.2.2:8816", {"osm": ({(332, 721)}, 14), "dem": ({(332, 721)}, 13)}
        self.assertEqual(part.unanswered(at, needs, fetch=FakeServer()), "")
        server = FakeServer(lacks={(9, 83, 180), (10, 166, 360), (11, 333, 721), (14, 0, 0)}, flat={(13, 1328, 2884), (14, 2656, 5768)})
        refuses = lambda url: (500, b"", "HTTP 500 java.net.ConnectException") if "/osm/" in url else server(url)
        self.assertEqual(part.unanswered(at, needs, fetch=refuses),
                         "the server also lacks, of what this area still needs, map tile 9/83/180: HTTP 500 java.net.ConnectException; map tile 10/166/360: HTTP 500 "
                         "java.net.ConnectException; its public map is of 20260101_000000_pt", "not the neighbour's 11/333/721, nor an elevation tile that is only not made yet")
        self.assertEqual(part.unanswered(at, needs, lambda kind, t: t[0] == 14, refuses), "", "T621: those are on the phone")
        said = part.unanswered(at, needs, fetch=FakeServer(flat={(13, 1328, 2884), (14, 2656, 5768)}, dem=(502, b"", "HTTP 502")))
        self.assertIn("elevation tile 13/1328/2884: HTTP 502; its", said, "T621: z14 is deeper than the area goes")
        many = FakeServer(lacks={(14, x, 5770) for x in range(2656, 2664)})
        self.assertEqual(part.unanswered(at, needs, fetch=lambda url: (500, b"", None) if "/osm/" in url else many(url)).count("map tile"), 6)
        self.assertIn("could not be asked: GET /live/sources: HTTP 404", part.unanswered(at, needs, fetch=lambda url: (404, b"", "HTTP 404")))

    def test_what_an_area_needs(self):  # T621
        tiles = {"11": [[721, 332, 332]], "14": [[5768, 2656, 2671], [5776, 2656, 2657]]}
        self.assertEqual(part.needs_of({"items": [{"kind": "tiles", "route": "osm", "tiles": tiles}, {"kind": "graph"}, {"kind": "tiles", "route": "dem", "tiles": {"13": [[2884, 1328, 1328]]}}]}),
                         {"osm": ({(332, 721), (333, 721), (332, 722)}, 14), "dem": ({(332, 721)}, 13)})
        self.assertEqual(part.needs_of({}), {})

    def test_which_circles_the_ground_is_asked_for(self):  # T578c, T589
        ctx = type("C", (), {"server": "http://10.0.2.2:8816"})()
        self.assertIsNone(part.pieces_ground(ctx, FakeServer({(14, 3006, 5656)})), "nothing of the lake is needed")

    def test_piece_blocks(self):
        self.assertEqual(part.piece_blocks(["330-722-p1-1f.idx", "330-722-p1-2a.idx", "331-721-p1-1f.idx", "332-721-p1-1f.idx.tmp", "stamps.json"]), {"330/722", "331/721"})


class ServerPieces(unittest.TestCase):  # T583a
    BOX = [-121.95, 46.68, -121.45, 46.98]  # the Rainier map's (docs/reference/machines.md)

    with open(os.path.join(part.HERE, "test-areas-server.json"), encoding="utf-8") as f:
        SAID = json.load(f)  # a real server's own answers

    def server(self, box=None, pieces=True, without=None, **more):
        """What a real server answers, its map with another [box], [without] the file of a role, its pieces as [more] says or none."""
        ground, said = FakeServer(), copy.deepcopy(self.SAID)
        for m in said["/catalog"]["packs"]:
            m.update(bounds=box or m["bounds"], files=[f for f in m["files"] if f["role"] != without])
        for p in said["/route/status"]["pieces"]["packs"]:
            p.update(more)
        status = said["/route/status"] if pieces else {"pieces": None} if pieces is not None else {}

        def fetch(url):
            self.assertTrue(url.startswith("http://127.0.0.1:8816/"), url)
            for path, body in (("/catalog", said["/catalog"]), ("/route/status", status), ("/stats", said["/stats"])):
                if url.endswith(path):
                    return 200, json.dumps(body).encode(), None
            return ground(url)
        return fetch

    def test_the_ground_of_the_step(self):
        ctx = type("C", (), {"server": "http://10.0.2.2:8816"})()
        self.assertIsNone(part.server_pieces_ground(ctx, self.server()))
        for fetch, says in ((self.server(complete=False), "not all built yet"), (self.server(pieces=False), "gives no routing pieces"), (self.server(pieces=None), "gives no routing pieces"),
                            (self.server(box=[-121.78, 46.68, -121.45, 46.98]), "no offline map"), (self.server(box=[-121.95, 46.81, -121.45, 46.98]), "no offline map"), (self.server(without="dem"), "no offline map"), (self.server(without="outdoors"), "no offline map"), (lambda url: (None, b"", "refused"), "does not say")):
            self.assertIn(says, part.server_pieces_ground(ctx, fetch))
        self.assertEqual(part.pieces_map(ctx.server, self.server())[0]["id"], "rainier")
        self.assertEqual(part.host_fetches(ctx.server, self.server()), 0)

    def test_the_answers_kept_are_what_a_server_says_now(self):
        """The names this step reads, where the server and the app write them."""
        def src(*p):
            with open(os.path.join(part.HERE, "..", *p), encoding="utf-8") as f:
                return f.read()
        kt = ("src", "main", "kotlin", "io", "github", "jasondorjeshort", "dystopo")
        roles = set(re.findall(r'^    (?:DEM|VECTOR)\("(\w+)"\)', src("shared", "src", "commonMain", *kt[2:], "packs", "PackNames.kt"), re.M))
        self.assertEqual(roles, {f["role"] for m in self.SAID["/catalog"]["packs"] for f in m["files"]})
        server = src("serverlib", *kt, "server", "PieceRoutes.kt")
        for name in (*self.SAID["/route/status"]["pieces"], *self.SAID["/route/status"]["pieces"]["packs"][0]):
            self.assertIn(f'"{name}" to', server)
        self.assertIn('none(ex, square, "key"', server)  # the count `refused` is of
        app = src("androidApp", *kt, "app", "routing", "RoutePieces.kt") + src("androidApp", *kt, "app", "routing", "AreaRouting.kt")
        for name in ("fetched", "fetchedMs", "lastFetched", "built", "builtMs", "lastBuilt", "holes", "server", "asks", "partitions", "dir", "area", "status"):
            self.assertIn(f'"{name}" to', app)
        self.assertIn(f"private const val MARGIN_ZOOM = {part.ASK_MARGIN_ZOOM}\n", src("shared", "src", "commonMain", *kt[2:], "areas", "Blocks.kt"))
        self.assertIn("&made=1&", inspect.getsource(part.step_server_pieces), "a circle as this app makes one, not as an older app's")

    def test_the_blocks_a_circle_asks_for(self):
        """On 2026-12-27 the step wished for a piece of 332/721 in circle E: the older apps' margin touches that block, the circle does not ask for it."""
        self.assertEqual({c: part.asked_blocks(c) for c in "SEW"}, {"S": part.PIECES_S, "E": part.PIECES_E - {"332/721"}, "W": {"330/721", "330/722", "331/721", "331/722"}})
        at = "no_backup/tiles/10.0.2.2_8861/"
        names = [at + n for n in ("osm@v1/14/2656/5775.pbf", "osm@v1/11/332/721.pbf", "osm@v1/14/2655/5775.pbf", "osm@v1/10/166/360.pbf", "contours-v2-m-512@v1/14/2656/5775.pbf", "dem@v1/13/1328/2887.png")]
        self.assertEqual(part.tiles_in(names, {"332/721"}), ["11/332/721", "14/2656/5775"])

    def test_the_route_lies_in_its_circle_and_a_map_over_it(self):
        for name, blocks in (("S", part.PIECES_S), ("E", part.PIECES_E)):
            w, s, e, n = part.circle_box(name)
            ends = set()
            for lat, lon in part.PIECES_ROUTES[name]:
                self.assertTrue(w < lon < e and s < lat < n)
                ends |= part.blocks_under([lon, lat, lon, lat])
            self.assertEqual(len(ends & blocks), 2, "from one block into another")
            d = 360 / (1 << 15)  # a download's margin: one z15 tile
            self.assertEqual(part.blocks_under([w - d, s - d * 0.69, e + d, n + d * 0.69]), blocks)
            self.assertLessEqual(ends, part.asked_blocks(name))
        self.assertTrue(part.whole_under(self.BOX, part.PIECES_S))
        # Its south side cuts the last row of z14 tiles of the blocks in row 722 by 0.03 of a tile.
        self.assertEqual({b for b in part.PIECES_E if part.whole_under(self.BOX, {b})}, part.PIECES_S)
        self.assertTrue(part.whole_under([-121.81640625, 46.8000594, -121.46484375, 46.9202553], part.PIECES_S), "a box that ends where they do")
        self.assertFalse(part.whole_under([-121.81640625, 46.8010, -121.46484375, 46.9202553], part.PIECES_S))
        self.assertFalse(part.whole_under(None, part.PIECES_S))

    def test_pieces_a_server_had_ready_count_as_built(self):
        self.assertEqual(part.made({"built": 2, "fetched": 3}), 5)
        self.assertEqual(part.made({"built": 2}), 2, "an app from before T583a")
        self.assertEqual(part.made({}), 0)
        u = part.OnUse(type("C", (), {"ask": lambda self, path: {"pieces": {"built": 1, "fetched": 1, "files": 9}}})(), {"W": "1"})
        self.assertEqual(u.pieces(), {"built": 2, "fetched": 1, "files": 9})

    def test_the_figures_the_app_uses(self):
        with open(os.path.join(part.HERE, "..", "androidApp", "src", "main", "kotlin", "io", "github", "jasondorjeshort", "dystopo", "app", "routing", "RoutePieces.kt"), encoding="utf-8") as f:
            self.assertEqual(part.PIECES_ASKS_MOST, int(re.search(r"const val MOST = (\d+)", f.read()).group(1)))

    def test_server_pieces_problems(self):
        s, north, south = sorted(part.PIECES_S), ["331/721"], ["331/722", "332/722"]
        x = {"distanceM": 5000.0, "byServer": False, "routeS": 20.0, "error": None, "areaStatus": "ready", "held": s, "areaBuilt": 0, "fetched": s, "built": [], "refused": 0, "holes": []}
        built = {**x, "fetched": [], "built": s, "areaBuilt": 1, "asks": 1, "routeS": 30.0}
        sets = {"blocks": {"ready": part.PIECES_S, "edge": part.asked_blocks("E"), "older": part.PIECES_S, "silent": part.PIECES_S}, "inside": {"ready": part.PIECES_S, "edge": set(north), "older": set(), "silent": set()}}
        good = {**sets, "ready": x, "edge": {**x, "distanceM": 7000.0, "held": north + south, "fetched": north, "built": south, "areaBuilt": 2, "refused": 2}, "older": built, "silent": {**built, "routeS": 36.0}, "pack": {"distanceM": 5100.0, "byServer": False}, "hostFetches": 0}
        self.assertEqual(part.server_pieces_problems(good), [])
        self.assertEqual(part.server_pieces_problems({**good, "pack": {"skipped": "there"}}), [])
        for key, more, says in (("ready", {"fetched": s[:1], "built": s[1:]}, "built on the phone for ['332/721']; the circle asks for"), ("ready", {"fetched": s[:1]}, "ready: pieces from the server for ['331/721']"), ("ready", {"byServer": True}, "the server planned"),
                                ("ready", {"held": s[:1]}, "ready: the phone holds the pieces of ['331/721'], the circle asks for ['331/721', '332/721']"), ("edge", {"held": sorted(north + south + ["332/721"])}, "edge: the phone holds the pieces of"), ("ready", {"areaBuilt": 1}, "own build made 1 pieces"),
                                ("edge", {"distanceM": None}, "edge: no route"), ("edge", {"refused": 1}, "edge: the server said of 1 blocks"), ("edge", {"built": sorted(south + ["332/721"])}, "edge: pieces"), ("edge", {"fetched": north + south, "built": []}, "edge: pieces from the server for"), ("edge", {"built": south[:1]}, "edge: pieces"),
                                ("older", {"distanceM": None, "error": "none"}, "older: no route"), ("older", {"distanceM": 4000.0}, "older: the route is 4000.0 m"), ("older", {"asks": 3}, "asked 3 times"), ("older", {"asks": 0}, "asked 0 times"),
                                ("older", {"built": s[1:]}, "older: pieces from the server for []"), ("silent", {"fetched": s[:1]}, "silent: pieces from the server for ['331/721']"), ("silent", {"asks": 0}, "not asked"), ("silent", {"routeS": 80.0}, "50 s later"), ("silent", {"areaStatus": "error"}, "routes are error"),
                                ("silent", {"holes": ["11/331/721: cut"]}, "holes"), ("pack", {"distanceM": None}, "pack: no route")):
            got = part.server_pieces_problems({**good, key: {**good[key], **more}})
            self.assertEqual(len(got), 1, got)
            self.assertIn(says, got[0])
        for n, says in ((2, "2 tiles from the public map host"), (None, "does not say")):
            self.assertIn(says, part.server_pieces_problems({**good, "hostFetches": n})[0])

    def test_the_front_answers_for_the_pieces_alone(self):
        """A server of this PC behind it; the phone's calls stand still."""
        class Back(part.http.server.BaseHTTPRequestHandler):
            def log_message(self, *_):
                pass

            def do_GET(self):
                self.send_response(200)
                self.send_header("Content-Length", "2")
                self.end_headers()
                self.wfile.write(b"ok")
        back = part.http.server.ThreadingHTTPServer(("127.0.0.1", 0), Back)
        part.threading.Thread(target=back.serve_forever, daemon=True).start()
        ctx = type("C", (), {"server": f"http://10.0.2.2:{back.server_address[1]}", "dev": None, "ready": lambda self: None})()
        kept, part.pin_server, attach, part.attach = part.pin_server, (lambda c, u: None), part.attach, (lambda d: None)
        try:
            for how in ("older", "silent"):
                with part.PieceFront(ctx, how) as front:
                    at = part.on_pc(ctx.server)
                    self.assertEqual(part.fetched(at + "/osm/14/1/1.pbf")[:2], (200, b"ok"))
                    if how == "older":
                        self.assertEqual(part.fetched(at + "/route/piece?x=1&y=2&key=k")[0], 404)
                    else:
                        with self.assertRaises(OSError):
                            part.urllib.request.urlopen(at + "/route/piece?x=1&y=2&key=k", timeout=0.5)
                    self.assertEqual(front.asks, 1)
            self.assertEqual(ctx.server, f"http://10.0.2.2:{back.server_address[1]}")
        finally:
            part.pin_server, part.attach = kept, attach
            back.shutdown()
            back.server_close()

    def test_without_its_ground_the_step_is_skipped_by_its_own_name(self):
        kept = part.pieces_ground, part.server_pieces_ground
        try:
            part.pieces_ground, part.server_pieces_ground = lambda ctx: None, lambda ctx: "no map there"
            rep = part.run(FakeCtx(), ["server-pieces"])
            self.assertEqual(rep["steps"], [{"step": "server-pieces", "skipped": "no map there", "error": None, "ok": None, "seconds": 0}])
        finally:
            part.pieces_ground, part.server_pieces_ground = kept


class Joined(unittest.TestCase):  # T578e
    AT = "http://10.0.2.2:8816"

    def ctx(self, *rows):
        return type("C", (), {"server": self.AT, "ask": lambda self, path: {"rows": list(rows)}})()

    def test_the_ground_of_the_drive(self):
        self.assertIsNone(part.joined_ground(self.ctx(), FakeServer()))
        self.assertIn("vector tiles for circle D: 1 of ", part.joined_ground(self.ctx(), FakeServer({(14, 3006, 5656)})))
        self.assertIn("vector tiles for circle W: 1 of ", part.joined_ground(self.ctx(), FakeServer({(14, 2648, 5778)})), "both ends are needed")
        self.assertIn("major roads between circles D and W: 2 of 8 tiles at z7", part.joined_ground(self.ctx(), FakeServer({(7, 21, 45), (7, 22, 44)})))
        self.assertIn("does not say which major roads", part.between_problems(self.AT, lambda url: (404, b"", "HTTP 404"))[0])
        server = FakeServer()
        part.joined_ground(self.ctx(), server)
        self.assertEqual({u.split("8816/")[1].split("?")[0].split("/")[0] for u in server.asked}, {"live", "dem"}, "no vector tile is asked for, which the server would fetch")

    def test_the_drive_starts_and_ends_in_its_circles(self):
        for (lat, lon), name in zip(part.JOINED_DRIVE, "DW"):
            w, s, e, n = part.circle_box(name)
            self.assertTrue(w < lon < e and s < lat < n)

    def test_joined_problems(self):
        last = {"cost": 1399670.0, "straight": False, "unbuilt": 0}
        met = [{"cost": None}, {"asked": 1, "rule": 1}, {**last, "cost": 1450000.0, "unbuilt": 2}, {"asked": 2, "rule": 4}, last]
        said = [["Route: planning", "Planning the route..."], ["Route: preparing", "Preparing routes: 0 of 3 pieces"], [None, None]]
        x = {"distanceM": 1000600.0, "s": 20.0, "timedOut": False, "end": [None, None], "says": said, "plans": met, "how": "joined", "straight": False, "built": 7, "areas": ["ready"]}
        good = {"roadsTiles": 8, "hostFetches": 0, "goes": 2, "left": 0, "whole": {**x, "plans": [{"cost": 1399670.0}], "built": 0}, "missing": x, "again": x}
        self.assertEqual(part.joined_problems(good), [])
        for key, more, says in (("whole", {"distanceM": None}, "no drive joined"), ("whole", {"how": "one map"}, "no drive joined"), ("whole", {"plans": met}, "still asked for pieces after 2 goes"),
                                ("whole", {"straight": True}, "with every piece there: a straight line"), ("whole", {"straight": None}, "with every piece there: a straight line"),
                                ("missing", {"distanceM": 1185674.0}, "missing: the drive is 1185674.0 m"), ("again", {"distanceM": None, "end": ["No route", "no route across the major roads"]}, "again: no route: ['No route'"),
                                ("again", {"timedOut": True}, "still at work"), ("missing", {"end": [None, part.WAY_UNBUILT]}, "is right says"), ("missing", {"plans": [last], "built": 0}, "no round"), ("again", {"plans": [last]}, "again: no round"),
                                ("missing", {"plans": met + [{"asked": 9, "rule": 3, "last": True}, last]}, "or a last round"), ("again", {"plans": [{"asked": 1, "rule": 4}] * 9}, "9 rounds"),
                                ("missing", {"plans": [{"cost": None}, {"asked": 1, "rule": 1}, last]}, "missing: no round was of the blocks of the way hoped for"),
                                ("again", {"plans": [{"cost": None}, {"asked": 1, "rule": 1}, last]}, "again: no round was of the blocks of the way hoped for"),
                                ("missing", {"plans": met + [{"asked": 2}, last]}, "missing: a round by no rule of a joined drive"),
                                ("missing", {"plans": met[:4] + [{**last, "unbuilt": 1}]}, "missing: the last plan still runs over"), ("again", {"plans": met[:4] + [{**last, "straight": True}]}, "again: the last plan still runs over"),
                                # A last round found no way, so the route of the plan before it stands: that is the lost drive, not a good end.
                                ("missing", {"plans": met + [{"asked": 1, "rule": 3}, {"cost": None}, {**last, "kept": True}]}, "missing: the last plan found no way"),
                                ("again", {"plans": met + [{"asked": 1, "rule": 3}, {"cost": None}]}, "again: the last plan found no way"),
                                ("missing", {"says": said + [["No route", None]]}, "no route while pieces were missing")):
            got = part.joined_problems({**good, key: {**good[key], **more}})
            self.assertEqual(len(got), 1, got)
            self.assertIn(says, got[0])
        # What is judged is the route shown: one that stands over a straight line is that too, whatever the plan after it came to.
        got = part.joined_problems({**good, "missing": {**x, "plans": met + [{"asked": 1, "rule": 3}, {"cost": None}, {**last, "straight": True, "kept": True}]}})
        self.assertEqual(len(got), 2, got)
        # A failed plan on the way does no harm where a later one found the drive.
        self.assertEqual(part.joined_problems({**good, "missing": {**x, "plans": met + [{"asked": 1, "rule": 3}, {"cost": None}, {"asked": 1, "rule": 1}, last]}}), [])
        # Another drive than the one meant, however well both passes come to it again.
        other = part.joined_problems({**good, **{k: {**good[k], "distanceM": 901641.0} for k in ("whole", "missing", "again")}})
        self.assertEqual(len(other), 1, other)
        self.assertIn("some 1,000 km", other[0])
        for key, value, says in (("left", 3, "3 pieces were left"), ("roadsTiles", 24, "24 tiles of the major roads, 8 were looked for"), ("hostFetches", 3, "3 tiles from the public map host"), ("hostFetches", None, "does not say")):
            got = part.joined_problems({**good, key: value})
            self.assertEqual(len(got), 1, got)
            self.assertIn(says, got[0])

    def test_a_drive_is_read_to_its_end(self):
        """`long_drive` itself, on a phone that is played: the drive asked, planned, and at rest."""
        plans, calls, built = [{"cost": None}, {"asked": 2, "rule": 4}, {"cost": 5.0}], [], iter([3])
        cards = iter([{"ui": {"phase": "planning", "says": {"heading": "Route: planning", "line": "Planning the route..."}}}])
        room = {"collections": 5, "refusedBytes": None}

        def ask(path, method="GET", timeout=0):
            if path == "/route/status":
                return {"pieces": {"built": next(built, 7), "fetched": 1, "ask": None}, "planSteps": plans, "areaRouting": {"areas": [{"area": "a", "status": "ready"}, {"area": "b", "status": "ready"}]},
                        "longRoutes": {"last": {"how": "joined", "routeMs": 1200, "room": room, "hope": {"ms": 9}, "join": {"straight": False, "handovers": []}}}}
            if path == "/route?wait=0":
                return next(cards, {"ui": {"phase": "route", "says": {"heading": None, "line": None}}, "route": {"distanceM": 1000600.0}})
            calls.append((path, method))
        ctx = type("C", (), {"ask": staticmethod(ask), "dev": type("D", (), {"call": staticmethod(lambda *a: calls.append(a[:2]))})()})()
        x = part.long_drive(ctx, *part.JOINED_DRIVE, limit=20, quiet_s=0)
        self.assertEqual(calls[0], ("/route/clear", "POST"))
        self.assertEqual(calls[1:], [("/route?from=48.6,-113.889&to=46.75,-121.812&mode=drive&wait=120000", "POST")])
        self.assertLess(x.pop("s"), 20)
        self.assertEqual(x, {"distanceM": 1000600.0, "timedOut": False, "end": [None, None], "says": [["Route: planning", "Planning the route..."], [None, None]], "plans": plans, "how": "joined",
                             "hope": {"ms": 9}, "routeMs": 1200, "room": room, "straight": False, "handovers": [], "built": 4, "areas": ["ready"]})

    def test_how_near_the_heap_s_end_a_drive_came(self):
        self.assertEqual(part.joined_heap({"room": {"questions": 900, "collections": 5, "freeBytes": 1, "refusedBytes": None}}), {"collections": 5, "limit": 32, "refusedBytes": None})
        self.assertEqual(part.joined_heap({"room": None}), {"collections": None, "limit": 32, "refusedBytes": None})
        with open(os.path.join(part.HERE, "..", "shared", "src", "commonMain", "kotlin", "io", "github", "jasondorjeshort", "dystopo", "routing", "PlanHeap.kt"), encoding="utf-8") as f:
            self.assertEqual(part.JOINED_COLLECTIONS, int(re.search(r"const val MOST_COLLECTIONS = (\d+)", f.read()).group(1)))

    def test_the_major_roads_a_download_takes(self):
        """Every z7 tile that the download may ask the server for is looked for first: the box's, and the margin the app takes with them."""
        with open(os.path.join(part.HERE, "..", "shared", "src", "commonMain", "kotlin", "io", "github", "jasondorjeshort", "dystopo", "routing", "RoadsLayer.kt"), encoding="utf-8") as f:
            self.assertEqual(part.ROADS_MARGIN, int(re.search(r"const val MARGIN = (\d+)", f.read()).group(1)))
        x0, y0, x1, y1 = part.between_tiles()
        self.assertEqual((x0, y0, x1, y1), (20, 44, 23, 45))
        kept = part.ROADS_MARGIN
        try:
            part.ROADS_MARGIN = 1
            self.assertEqual(part.between_tiles(), (19, 43, 24, 46))
            self.assertIn("1 of 24 tiles at z7", part.between_problems(self.AT, FakeServer({(7, 19, 43)}))[0])
        finally:
            part.ROADS_MARGIN = kept

    def test_without_its_ground_the_step_is_skipped(self):
        kept, steps = part.joined_ground, dict(part.STEPS)
        try:
            part.joined_ground = lambda ctx: "no second circle"
            rep = part.run(FakeCtx(), ["joined"])
            self.assertEqual(rep["steps"], [{"step": "joined", "skipped": "no second circle", "error": None, "ok": None, "seconds": 0}])
        finally:
            part.joined_ground = kept
            part.STEPS.update(steps)


class PiecesOnUse(unittest.TestCase):  # T578b
    def test_plans_problems(self):  # T578c
        bike = [{"cost": 200.0}, {"asked": 2, "last": False}, {"cost": 145.0}, {"asked": 8, "last": False}, {"cost": 145.0}]
        last = [{"asked": 30, "last": True}, {"cost": 145.0}]
        for more, bad in (([], 0), (last, 0), (last + [{"cost": 145.0}, {"cost": 145.0}], 0), ([{"cost": 145.0}] + last, 0), ([{"asked": 14, "last": False}, {"cost": 145.0}], 1),
                          (last + [{"asked": 11, "last": True}, {"cost": 145.0}], 1), ([{"cost": 140.0}, {"asked": 3, "last": False}, {"cost": 130.0}], 0)):
            problems, note = part.plans_problems({"hole": {"plans": bike + more}, "blocks": 9, "due": {"plans": None}})
            self.assertEqual((len(problems), note), (bad, None), more)
        # Nothing was checked, and that is said.
        for plans in (None, [], bike[:3], [{"cost": None}, {"asked": 1}, {"cost": None}, {"asked": 1}, {"cost": 9.0}, {"cost": 9.0}, {"cost": 9.0}]):
            problems, note = part.plans_problems({"first": {"plans": plans}})
            self.assertEqual(problems, [], "no route, then one planned again for another reason")
            self.assertIn("not checked", note)
        # A drive goes on by the blocks it meets.
        rounds = bike + [{"asked": 14, "last": False}, {"cost": 145.0}, {"asked": 11, "last": False}, {"cost": 145.0}]
        self.assertEqual(part.plans_problems({"drive": {"mode": "drive", "plans": rounds}})[0], [])
        self.assertIn("a drive with a last round", part.plans_problems({"drive": {"mode": "drive", "plans": bike + last}})[0][0])

    def test_what_the_card_says_under_a_route(self):  # T578c
        self.assertEqual(part.right_problems("x", {"end": [None, None]}), [])
        self.assertEqual(len(part.right_problems("x", {"end": [None, part.WAY_UNBUILT]})), 1)
        self.assertEqual(len(part.right_problems("x", {"end": ["No route", None]})), 1)
        changed = {"replanned": True, "under": [[None, part.MAP_UPDATED], [None, "Planning again..."], [None, None]]}
        still = {"replanned": False, "under": [[None, None]]}
        self.assertEqual(part.again_problems({"changed": changed, "refreshed": still, "blocks": 9}), ([], None))
        problems, note = part.again_problems({"changed": {**changed, "under": changed["under"][:1]}, "refreshed": still})
        self.assertEqual(problems, [], "a plan shorter than the look at the card is no fault")
        self.assertIn("was not seen", note)
        self.assertIn("planned no route again", part.again_problems({"refreshed": still})[0][0])
        # What was not checked is what the step was passed over for: the sweep's summary shows it.
        plans = [{"cost": 200.0}, {"asked": 2, "last": False}, {"cost": 200.0}, {"asked": 3, "last": True}, {"cost": 200.0}]
        self.assertIsNone(part.not_checked({"changed": {**changed, "plans": plans}}))
        self.assertIn("not checked", part.not_checked({"changed": {**changed, "plans": plans[:1]}}))
        self.assertIn("was not seen", part.not_checked({"changed": {**changed, "under": [], "plans": plans}}))

    def test_says_problems(self):  # T578c
        good = [["Route: planning", "Planning the route..."], ["Route: preparing", "Preparing routes: 0 of 2 pieces"]]
        self.assertEqual(part.says_problems("x", good), [])
        for says in (good[:1], good + [["No route", "Preparing routes: 0 of 2 pieces; this route is planned once they are ready"]], good + [["Route: planning", "Preparing routes: 1 of 2 pieces"]]):
            self.assertEqual(len(part.says_problems("x", says)), 1, says)

    def test_new_step(self):
        steps, old = set(), ((2, ["1/1"]), False)
        seen = [part.new_step(n, old, steps) for n in (None, old, ((1, ["1/1"]), True), ((1, ["1/1"]), False), ((2, ["1/2", "1/3"]), True), ((3, ["1/2", "1/3"]), True), ((3, ["1/2", "1/3"]), False))]
        self.assertEqual(seen, [False, False, True, False, True, True, False], "the same blocks again in a later round count")

    def test_on_use_problems(self):
        up, said = part.MAP_UPDATED, [["Route: preparing", "Preparing routes: 0 of 2 pieces"]]
        ends, met, ring = ["330/722", "331/721"], ["331/722", "332/721", "329/722", "330/723", "331/720"], ["331/722", "329/721", "328/722", "331/723", "330/720"]  # as on the emulator
        good = {"blocks": 9, "first": {"distanceM": 14000.0, "lines": ["Preparing routes: 0 of 2 pieces", "Preparing routes: 2 of 7 pieces"], "says": said, "built": 9, "starts": 1, "asks": [ends, met]},
                "hole": {"distanceM": 14000.0, "lines": ["Preparing routes: 0 of 5 pieces"], "says": said, "built": 5, "message": None, "end": [None, None], "asks": [ring], "had": sorted(part.USE_AREAS | set(met))},
                "changed": {"distanceM": 14000.0, "message": up, "builtAfter": 3, "messageAfter": None, "end": [None, None], "replanned": True, "under": [[None, up], [None, "Planning again..."], [None, None]]},
                "refreshed": {"distanceM": 14000.0, "message": up, "builtAfter": 0, "messageAfter": up},
                "due": {"builtAfter": 3}, "removed": {"distanceM": None, "error": "not_connected"}}
        self.assertEqual(part.on_use_problems(good), [])
        self.assertEqual(part.on_use_problems({**good, "first": {**good["first"], "asks": [ends, met[:1]]}, "hole": {**good["hole"], "asks": [ring[:1]]}}), [], "the hole alone")
        self.assertEqual(part.on_use_problems({**good, "first": {**good["first"], "asks": [ends, met[:1], ["330/721"]]}}), [], "the way's block first, then one round")
        for key, more, says in (("first", {"distanceM": None}, "no route while"), ("first", {"lines": ["Building routes for T571 W: 1 of 4"]}, "never said"), ("first", {"asks": [ends, met + ["330/720"]]}, "['330/720']"), ("first", {"asks": [ends, met[:1], met[1:3], met[3:]]}, "2 rounds after"), ("first", {"starts": 3}, "notification 3 times"),
                                ("hole", {"distanceM": None}, "a hole on the way: the route is None"), ("hole", {"asks": [ring[1:] + ring[:1]]}, "not the first one"), ("hole", {"asks": [ring + ["327/722"]]}, "['327/722']"),
                                ("hole", {"asks": [ring[:1], ring[1:3], ring[3:]]}, "in 2 rounds"), ("hole", {"message": part.WAY_UNBUILT}, "a hole on the way: the card says"),
                                ("changed", {"message": None}, "a changed map: the card says None"), ("changed", {"builtAfter": 0}, "were not built after"), ("changed", {"messageAfter": up}, "did not take"),
                                ("changed", {"replanned": False}, "planned no route again"), ("changed", {"end": [None, part.WAY_UNBUILT]}, "planned again: the card of the route that is right"), ("hole", {"end": ["No route", None]}, "is right says ['No route'"),
                                ("refreshed", {"builtAfter": 1}, "less than a day"), ("due", {"builtAfter": 0}, "built nothing"), ("removed", {"distanceM": 14000.0}, "was removed"), ("hole", {"server": True}, "hole: the server planned")):
            got = part.on_use_problems({**good, key: {**good[key], **more}})
            self.assertEqual(len(got), 1, got)
            self.assertIn(says, got[0])

    def test_a_run_that_shows_no_notification_is_no_start(self):
        log = ("I DystopoResume: build worker run 1: a download's run is active: it builds after its downloads (0 ms, watched [], builds [], foreground null)\n"
               "I DystopoResume: build worker in the foreground (the routes of Your route)\nI DystopoResume: build worker run 2: builds done (4104 ms, foreground true)\n")
        u = part.OnUse.__new__(part.OnUse)
        u.ctx = type("C", (), {"dev": type("D", (), {"adb": lambda self, *a, **k: (0, log)})()})()
        self.assertEqual(u.starts(), 1)

    def test_waits_problems(self):
        quiet = {"message": None, "built": 0, "builtAfter": 0}
        good = {"late": {"message": None, "failure": "Preparing routes: 0 of 1 pieces; this route is planned once they are ready", "phaseAfter": "route", "messageAfter": None, "end": [None, None]},
                "same": {"ran": True, **quiet, "distanceM": 14000.0}, "tapped": {"built": 0, "builtAfter": 3, "distanceM": 14000.0},
                "cancel": {**quiet, "failure": "Preparing routes was cancelled; plan the route again to go on", "again": {"distanceM": 14000.0, "asks": [["331/722"]], "had": []}},
                "fail": {"distanceM": 60000.0, "built": 2, "asks": [["331/722", "332/720"], ["333/720"]], "leftOut": [{"block": "11/331/722", "times": 1, "pauseMs": 600000}], "second": {"distanceM": 60000.0, "lines": []}, "mended": {"distanceM": 14000.0}},
                "ends": {k: {"replans": 0, "messageAfter": part.WAY_UNBUILT} for k in ("cancelled", "unread", "refused")}}
        self.assertEqual(part.waits_problems(good), [])
        self.assertEqual(part.waits_problems({**good, "late": {**good["late"], "message": part.WAY_PREPARING, "failure": None}}), [], "one round it is shown meanwhile")
        # T583a, as on the emulator: no block round the failing one is held, and its one try is over before the first look at it
        none = {"distanceM": None, "failure": "No route yet: the trails and roads to the end begin near Glacier Vista, 7.2 mi from the start. Part of the map could not be read."}
        alone = {**good["fail"], **none, "built": 0, "asks": [], "second": {**none, "lines": [], "asks": []}}
        self.assertEqual(part.waits_problems({**good, "fail": alone}), [])
        self.assertEqual(part.waits_problems({**good, "tapped": {"built": 0, "builtAfter": 0, "brought": 3, "distanceM": 14000.0}}), [], "built at the Update's end, before the route")
        for more, says in (({"failure": "no way"}, "the way round"), ({"second": {**alone["second"], "failure": "no way"}}, "the way round"), ({"second": {**alone["second"], "distanceM": 14000.0}}, "the way round"),
                           ({"second": {**alone["second"], "asks": [[part.USE_WAY]]}}, "tried again at once"), ({"asks": [[part.USE_WAY], [part.USE_WAY]]}, "tried again at once")):
            got = part.waits_problems({**good, "fail": {**alone, **more}})
            self.assertTrue(len(got) == 1 and says in got[0], got)
        for key, more, says in (("late", {"failure": "the trail network is still being built (ready); try again in a moment"}, "past the wait: the card says"), ("late", {"phaseAfter": "failed"}, "not planned again"), ("late", {"end": [None, "Planning again..."]}, "is right says"),
                                ("same", {"ran": False}, "no automatic refresh ran"), ("same", {"message": part.MAP_UPDATED}, "changed nothing"), ("tapped", {"builtAfter": 0}, "tapped Update"),
                                ("cancel", {"builtAfter": 1}, "1 built"), ("cancel", {"failure": "no way"}, "says 'no way'"), ("cancel", {"again": {"distanceM": None, "asks": [["331/722"]], "had": []}}, "after Cancel"), ("cancel", {"again": {"distanceM": 14000.0, "asks": [["331/722", "330/720"]], "had": []}}, "after Cancel"), ("cancel", {"again": {"distanceM": 14000.0, "asks": [["331/722"]], "had": [], "server": True}}, "cancel: again: the server planned"),
                                ("fail", {"leftOut": []}, "left out once"), ("fail", {"leftOut": [{"times": 2, "pauseMs": 1200000}]}, "left out once"), ("fail", {"second": {"distanceM": 60000.0, "lines": ["Preparing routes: 0 of 1 pieces"]}}, "tried again at once"), ("fail", {"built": 3}, "tried again at once"), ("tapped", {"distanceM": 14500.0}, "length after the Update"), ("tapped", {"distanceM": None}, "length after the Update"), ("fail", {"mended": {"distanceM": 14500.0}}, "length once the block reads"), ("fail", {"second": {"distanceM": 61000.0, "lines": []}}, "way round"), ("fail", {"distanceM": 14000.0}, "way round"), ("fail", {"asks": [["331/722", "332/720"], ["331/722", "333/720"]]}, "tried again at once"),
                                ("fail", {"mended": {"distanceM": None}}, "once the block reads"),
                                ("fail", {"messageAfter": part.WAY_PREPARING}, "waits for nothing"),
                                ("ends", {"refused": {"replans": 30, "messageAfter": part.WAY_UNBUILT}}, "again 30 times"),
                                ("ends", {"unread": {"replans": 0, "messageAfter": "Routes in T571 W are still being built; this route uses the roads near each end"}}, "still being built")):
            got = part.waits_problems({**good, key: {**good[key], **more}})
            self.assertEqual(len(got), 1, got)
            self.assertIn(says, got[0])


    def test_no_worker_is_left_from_the_build_before(self):  # T583a: it looks for more for 2 s and would take the next route under its own notification
        chains = [{"running": False, "build": {"running": True}}, {"running": True, "build": {"running": False}}, {"running": False, "build": {"running": False}}]
        asked = []

        class Ctx:
            def ask(self, path):
                asked.append(path)
                return {"chain": chains[len(asked) - 1]}

            def until(self, what, read, timeout, poll=0.5):
                while not read():
                    pass
        u = part.OnUse.__new__(part.OnUse)
        u.ctx = Ctx()
        u.no_worker()
        self.assertEqual(asked, ["/areas/resume"] * 3)

    def test_a_build_that_starts_as_the_download_ends_is_not_one_under_it(self):  # T578e
        import threading
        for ends_at, builds_at, says in ((5, 6, 0), (5, 5, 0), (9, 3, 1), (0, 1, None)):
            now = [0]  # each look at the app is a moment later than the one before

            def look(f):
                now[0] += 1
                return f(now[0])
            got = part.built_under(lambda: look(lambda at: int(at > builds_at)), lambda: look(lambda at: at <= ends_at), threading.Event(), 0)
            self.assertEqual(got, says, (ends_at, builds_at))

    def test_plan_problems(self):
        good = {"steps": {"distanceM": 14000.0, "asks": 2, "starts": 1, "lines": ["Preparing routes: 0 of 2 pieces", "Preparing routes: 1 of 2 pieces", "Preparing routes: 2 of 3 pieces"]},
                "cancel": {"cancelled": True, "builtSince": 0}, "during": {"ran": True, "builtWhile": 0, "routes": ["r1", "r2"], "messageAfter": None}}
        self.assertEqual(part.plan_problems(good), [])
        for key, more, says in (("steps", {"asks": 1}, "several steps"), ("steps", {"starts": 2}, "2 times"), ("steps", {"server": True}, "the server planned"), ("steps", {"lines": good["steps"]["lines"][:2] + ["Preparing routes: 0 of 1 pieces"]}, "does not go on"),
                                ("cancel", {"cancelled": False}, "nothing to cancel"), ("cancel", {"builtSince": 1}, "after a Cancel"), ("during", {"ran": False}, "while the download ran"),
                                ("during", {"builtWhile": 4}, "4 pieces"), ("during", {"routes": ["r1", "r2", "r3"]}, "3 times"), ("during", {"messageAfter": part.MAP_UPDATED}, "is over")):
            got = part.plan_problems({**good, key: {**good[key], **more}})
            self.assertEqual(len(got), 1, got)
            self.assertIn(says, got[0])


class FakeServer:
    """T578c: a serve --live as the ground check asks it: `lacks` the vector tiles (z, x, y) it does not hold, `flat` the elevation tiles."""

    def __init__(self, lacks=(), build="20260101_000000_pt", dem=(200, b"png", None), flat=()):
        self.lacks, self.build, self.dem, self.asked = {"osm": set(lacks), "dem": set(flat)}, build, dem, []

    @staticmethod
    def touched(bbox, z):
        n = 1 << z
        w, s, e, north = map(float, bbox.split(","))
        if w >= e or s >= north:
            return []  # T619: as the server does, to which a box without an area is none
        xs = [math.floor((lon + 180) / 360 * n) for lon in (w, e)]
        ys = [math.floor((1 - math.log(math.tan(math.pi / 4 + math.radians(lat) / 2)) / math.pi) / 2 * n) for lat in (north, s)]
        return [(x, y) for x in range(xs[0], xs[1] + 1) for y in range(ys[0], ys[1] + 1)]

    def __call__(self, url):
        self.asked.append(url)
        if "/dem/" in url:
            return self.dem
        if url.endswith("/stats"):
            return 200, json.dumps({"openfreemap": {"build": self.build}}).encode(), None
        bbox, dz, oz = re.search(r"/live/sources\?bbox=([^&]+)&dz=(\d+)&oz=(\d+)$", url).groups()
        rep = {}
        for kind, z in (("dem", int(dz)), ("osm", int(oz))):
            got = ["pending" if (z, x, y) in self.lacks[kind] else "held" for x, y in self.touched(bbox, z)]
            rep[kind] = {k: got.count(k) for k in set(got)}
        return 200, json.dumps(rep).encode(), None


class FakeNames:
    """Name lookup switched off by an older app's step (areas-part.py's Ctx.names)."""

    def __init__(self):
        self.found, self.backs = {"private_dns_mode": "null"}, 0

    def back(self):
        self.backs += self.found is not None
        self.found = None


class FakeCtx:
    """The steps' own calls, with no device behind them."""
    server = "http://10.0.2.2:1"

    def __init__(self):
        self.orphans, self.keep, self.older, self.names = [], None, False, FakeNames()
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

    def test_without_its_ground_a_step_is_skipped_before_anything_is_deleted(self):  # T578c
        kept, seen = part.pieces_ground, []
        part.setup = lambda c, f: seen.append("setup")
        part.STEPS.update({"route-pieces": lambda ctx: {"ok": True}, "held-view": lambda ctx: {"ok": True}})
        try:
            part.pieces_ground = lambda ctx: "the server has no osm tile"
            rep = part.run(FakeCtx(), ["route-pieces"])
            self.assertEqual((seen, rep["restoreProblems"], rep["steps"]), ([], [], [{"step": "route-pieces", "skipped": "the server has no osm tile", "error": None, "ok": None, "seconds": 0}]))
            rep = part.run(FakeCtx(), ["route-pieces", "held-view"])
            self.assertEqual((seen, [(s["step"], s["ok"]) for s in rep["steps"]]), (["setup"], [("route-pieces", None), ("held-view", True)]))
            part.pieces_ground = lambda ctx: {}["rows"]
            rep = part.run(FakeCtx(), ["route-pieces"])
            self.assertEqual([s["ok"] for s in rep["steps"]], [False], "a phone that does not answer is no reason to skip")
            self.assertIn("setup, not the app: KeyError", rep["steps"][0]["error"])
            part.pieces_ground = lambda ctx: None
            self.assertEqual([s["ok"] for s in part.run(FakeCtx(), ["route-pieces"])["steps"]], [True])
        finally:
            part.pieces_ground = kept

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

    def test_a_half_belongs_to_the_one_step(self):  # T573b
        for steps, half in (("grant", "public"), ("grant,parts-older", "tiles"), ("", "tiles"), ("held-view", "tiles")):
            with redirect_stderr(io.StringIO()) as said, self.assertRaises(SystemExit):
                part.main(["--serial", "emulator-5574", "--server", "http://10.0.2.2:8698", "--steps", steps, "--half", half, "--out", os.path.join(tempfile.gettempdir(), "never.json")])
            self.assertIn(f"--half {half}: no half of", said.getvalue())
        self.assertEqual(part.HALVES["grant"], tuple(part.GRANT_RUNS))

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

    @unittest.skipUnless(shutil.which("powershell"), "Windows PowerShell")
    def test_the_network_comes_back_after_the_part_however_it_ended(self):
        with open(os.path.join(HERE, "sweep.ps1"), encoding="utf-8-sig") as fh:
            text = fh.read().replace("\r\n", "\n")
        body = text[text.index("$null = Part 'areas'"):]
        self.assertIn("} -After { param($code) Restore-AreasNetwork $code }", body[:body.index("# end T571")])
        start = text.index("        function Restore-AreasNetwork")
        function = text[start:text.index("\n        }\n", start) + 11]
        stubs = """$serial = 'emulator-1'; $py = 'python'; $Out = 'C:\\none'; $script:did = @()
function Read-EmuPrivate { if ($script:alive) { 1 } else { $null } }
function Ensure-Emulator($why) { $script:did += 'boot'; @{ Ok = $script:boots; Note = 'a reboot' } }
function Run($exe, $a, $o, $e, [switch]$Cleanup, $TimeoutS) { $script:did += ($a[1..9] -join ' '); $script:exit }
function Try-It($code, $alive, $boots, $exit) { $script:did = @(); $script:alive = $alive; $script:boots = $boots; $script:exit = $exit
  $r = Restore-AreasNetwork $code; "$($r.Ok)|$($script:did -join ',')|$($r.Note)" }
"""
        calls = "\n".join(["Try-It 'timeout' $true $true 0", "Try-It 'guard-stop' $false $true 0", "Try-It 'guard-stop' $false $false 0", "Try-It '0' $true $true 1", "Try-It 'skip' $true $true 0"])
        with tempfile.TemporaryDirectory() as d:
            script = os.path.join(d, "t.ps1")
            with open(script, "w", encoding="utf-8-sig") as fh:
                fh.write(stubs + function + calls)
            p = subprocess.run(["powershell", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", script], capture_output=True, text=True, timeout=120)
        on = "tools/two-maps-fixture.py network --serial emulator-1 on"
        self.assertEqual(p.stdout.splitlines(), [
            f"True|{on}|areas network restore: ok", f"True|boot,{on}|areas network restore: ok after a reboot",
            "False|boot|areas network restore: no emulator (a reboot)", f"False|{on}|areas network restore: failed (exit 1, areas-network.log)", "True||"], p.stderr)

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


class Halves(unittest.TestCase):
    """T573b: what a step shows before it stops is kept, and what it waited for in vain is told."""

    def ctx(self, answers=None):
        dev = mock.Mock(serial="emulator-1", exe="adb")
        dev.call.side_effect = lambda path, *a: (200, (answers or {}).get(path, {}), None)
        dev.adb.return_value = (0, "I DystopoLoop: area T571 A: cancelled\nI Other: nothing\n")
        return part.Ctx(dev, "http://10.0.2.2:1", "", 1, 1, old_apk="old.apk")

    def run_halves(self, ctx, **parts):
        r = {}
        with redirect_stderr(io.StringIO()) as said:
            return ctx.halves(r, parts), r, said.getvalue()

    def test_one_half_that_stops_takes_nothing_from_the_others(self):
        ctx = self.ctx({"/areas/rows": {"rows": [{"id": "area:a1", "state": "Waiting", "detail": ["x"], "name": "A"}, {"id": "pack:p", "pack": "p"}]}})

        def first(bad):
            bad.append("3001 tiles")
            ctx.until("the row", lambda: None, 0)
        bad, r, said = self.run_halves(ctx, tiles=first, bytes=lambda bad: None)
        self.assertEqual(bad, ["tiles: 3001 tiles", "tiles: Late: the row: not within 0 s"])
        self.assertEqual([h["ok"] for h in r["halves"].values()], [False, True])
        self.assertEqual((r["seen"]["tiles"]["rows"], r["seen"]["tiles"]["log"]), ([{"id": "area:a1", "state": "Waiting", "detail": ["x"]}], ["I DystopoLoop: area T571 A: cancelled"]))
        self.assertIn("half tiles: ", said)

    def test_a_lost_tile_stops_all_and_one_half_runs_alone(self):
        ctx, ran = self.ctx(), []

        def gone(bad):
            raise part.TilesGone("1 tile gone")
        self.assertRaises(part.TilesGone, self.run_halves, ctx, moved=gone, public=ran.append)
        ctx.half = "public"
        self.assertEqual(self.run_halves(ctx, moved=gone, public=ran.append)[0], [])
        self.assertEqual(len(ran), 1)

    def test_a_phone_that_says_nothing_still_ends_the_wait(self):
        ctx = self.ctx()
        ctx.dev.call.side_effect = OSError("gone")
        with self.assertRaises(part.Late) as e:
            ctx.until("the row", lambda: 0, 0)
        self.assertEqual(e.exception.seen["download"], "OSError: gone")


class AnOlderAppFindsNoPublicHost(unittest.TestCase):  # T573b
    def mover(self):
        ctx = part.Ctx(mock.Mock(serial="emulator-1", exe="adb"), "http://10.0.2.2:1", "", 1, 1, old_apk="old.apk")
        ctx.names, ctx.dev.adb.return_value = mock.Mock(), (0, "Success")
        return ctx, part.Move(ctx)

    def test_names_are_off_before_it_is_installed(self):
        ctx, mv = self.mover()
        ctx.names.off.side_effect = RuntimeError("the older app was not started: the phone can find the public map's host")
        self.assertRaises(RuntimeError, mv.install, "old.apk")
        ctx.dev.adb.assert_not_called()
        ctx.dev.restart.assert_not_called()
        ctx.names.off.side_effect = None
        mv.install("old.apk")
        self.assertTrue(ctx.older)
        mv.install("new.apk")
        self.assertEqual((ctx.older, ctx.names.off.call_count), (False, 2), "none for the new one")

    def test_an_update_that_failed_is_still_the_older_app(self):
        ctx, mv = self.mover()
        mv.install("old.apk")
        ctx.dev.adb.return_value = (1, "Failure")
        self.assertRaises(RuntimeError, mv.install, "new.apk")
        self.assertTrue(ctx.older)

    def test_names_come_back_after_a_step_but_not_with_the_older_app_there(self):
        kept = part.setup, part.restore, part.emu_reboot.before, part.STEPS["held-view"]
        part.setup, part.restore, part.emu_reboot.before = (lambda c, f: None), (lambda c, f: []), (lambda *a: None)
        try:
            for older, keep, backs, error in ((False, None, 1, False), (True, None, 0, True), (False, "a tile gone", 1, False), (True, "a tile gone", 0, False)):
                ctx, said = FakeCtx(), io.StringIO()
                part.STEPS["held-view"] = lambda c: (setattr(c, "older", older), setattr(c, "keep", keep), {"ok": True})[-1]
                with redirect_stderr(said):
                    rep = part.run(ctx, ["held-view"])
                self.assertEqual((ctx.names.backs, "older app" in rep.get("error", "")), (backs, error))
                for text in (said.getvalue(), rep.get("namesOff", "")):  # which app, and the command that puts it back
                    self.assertEqual("network --serial emulator-1 on" in text and "the older app is still on emulator-1" in text, older, text)

            def stopped(c):
                raise KeyboardInterrupt
            part.STEPS["held-view"] = stopped
            ctx = FakeCtx()
            self.assertRaises(KeyboardInterrupt, part.run, ctx, ["held-view"])
            self.assertEqual(ctx.names.backs, 1, "Ctrl-C")
        finally:
            part.setup, part.restore, part.emu_reboot.before, part.STEPS["held-view"] = kept


class ListStates(unittest.TestCase):
    """T576."""
    GONE = {"frees": 5000, "shared": 900, "ofFile": 0, "unreadable": False, "freed": 5000, "storage": 5000, "neighbourLost": 0}
    GOOD = {"states": {"full": "Stopped: the phone is full", "network": "Paused: the network stopped answering", "closed": "Paused at 99%", "failing": "Stopped: it kept failing",
                       "budget": "Stopped: over the storage budget", "nosource": "Stopped: no map source", "cap": "99% saved, Continue for more",
                       "raise": "Map ready, detail not added", "done": None},
            "downloading": ["Downloading: 4%", "Downloading: 60%", "Waiting"], "mark": {"made": True, "looked around": True, "updated": True}, "heldBack": {"blocks": 1, "line": "1 place could not be fetched", "squares": 1},
            "removed": {"beside": GONE, "alone": {**GONE, "shared": 0}, "older": GONE}, "older": {"blocksOnly": False, "madeInBlocks": False, "lost": 0, "leftBeside": 8}, "own": {"tiles": 700, "asked": 700}, "unused": {"counted": 7000, "freed": 7000, "left": None, "neighbourLost": 0}}

    def test_what_the_list_and_storage_get_wrong(self):
        self.assertEqual(part.list_problems(self.GOOD), [])
        self.assertEqual(sorted(self.GOOD["states"]), sorted(part.LIST_SAYS))
        states = lambda **k: {"states": {**self.GOOD["states"], **k}}
        gone = lambda which, **k: {"removed": {**self.GOOD["removed"], which: {**self.GOOD["removed"][which], **k}}}
        for more, says in ((states(done="Saved"), "done: the row says 'Saved'"), (states(full=None), "full: the row says None"), (states(closed="Paused at 100%"), "Paused at 100%"),
                           ({"mark": {"made": True, "looked around": True, "updated": False}}, "not in blocks alone"),
                           ({"older": {**self.GOOD["older"], "lost": 1}}, "of an older app"), ({"older": {**self.GOOD["older"], "madeInBlocks": True}}, "of an older app"),
                           (gone("older", neighbourLost=1), "1 tiles of another area lost"), ({"downloading": ["Waiting"]}, "under way"), ({"downloading": ["Downloading: 4%", "Part saved"]}, "under way"),
                           ({"heldBack": {"blocks": 3, "line": "3 place could not be fetched", "squares": 1}}, "held back"),
                           ({"heldBack": {"blocks": 3, "line": "3 places could not be fetched", "squares": 0}}, "held back"),
                           (gone("alone", freed=5100, storage=5000), "5000 bytes said and 5100 freed"), (gone("alone", storage=0), "Storage has 0 less"),
                           (gone("beside", neighbourLost=2), "2 tiles of another area lost"), (gone("beside", shared=0), "nothing stays"),
                           ({"unused": {**self.GOOD["unused"], "freed": 6999}}, "no saved area uses"), ({"unused": {**self.GOOD["unused"], "neighbourLost": 1}}, "no saved area uses"),
                           ({"own": {"tiles": 699, "asked": 700}}, "own tiles are not known"), ({"own": {"tiles": 0, "asked": None}}, "own tiles are not known")):
            got = part.list_problems({**self.GOOD, **more})
            self.assertEqual(len(got), 1, (says, got))
            self.assertIn(says, got[0])


class ListOpens(unittest.TestCase):
    """T618."""
    WAIT = part.OPENS_COUNTING
    FINAL = {"area:big": "Paused at 84%", "area:s1": "Saved"}
    REMOVED = {f"area:r{i}": "Saved" for i in range(part.OPENS_REMOVED)}

    RUN = {"figures": [[2, 0], [9, 4], [16, 9], [23, 15], [30, 40]], "end": 40, "openMs": 60000, "countMs": 3000, "state": "done", "held": True, "said": ["Waiting", "Downloading: 40%", "Building", "Saved"]}

    def opening(self, **k):
        return {"rowsMs": 300, "countedMs": 2500, "openMs": 60000, "countMs": 2000, "said": {"area:big": ["Paused at 84%"], "area:s1": ["Saved"]}, **k}

    def good(self, **openings):
        first = self.opening(said={"area:big": [self.WAIT, "Paused at 84%"], "area:s1": [self.WAIT, "Saved"]})
        busy = self.opening(said={**self.opening()["said"], "area:r1": ["Saved", "Removing"], "area:s1": ["Saved", "Building"]})
        return {"made": {"blocks": 16000}, "large": "area:big", "before": {**self.FINAL, **self.REMOVED}, "final": self.FINAL,
                "openings": {"first": first, "second": self.opening(), "counting": first, "busy": busy, **openings}, "running": self.RUN}

    def test_what_an_opening_gets_wrong(self):
        self.assertEqual(part.opens_problems(self.good()), [])
        big = lambda *said: self.opening(said={"area:big": list(said), "area:s1": ["Saved"]})
        for made, says in ((self.good(second=self.opening(rowsMs=1000)), "second: the first rows after 1000 ms"), (self.good(second=self.opening(rowsMs=None)), "after None ms"),
                           (self.good(counting=self.opening(countedMs=None)), "counting: never counted"), (self.good(first={**self.good()["openings"]["first"], "countedMs": 62000}), "first: all counted after 62000 ms"), (self.good(counting=big("Part saved", "Paused at 84%")), "said ['Part saved'"),
                           (self.good(counting=big(self.WAIT)), "its finished count says 'Paused at 84%'"), (self.good(second=self.opening(said={"area:big": ["Paused at 84%"], "area:s1": ["Update available", "Saved"]})), "said ['Update available'"),
                           (self.good(first=self.opening()), "did not say that it was being counted"),
                           (self.good(second=big(self.WAIT, "Paused at 84%")), "was not remembered"), (self.good(busy=self.opening(countMs=6000)), "counts took 6000 of 60000 ms"),
                           ({**self.good(), "made": {"blocks": 14999}}, "holds 14999 blocks"), ({**self.good(), "before": self.FINAL}, "2 rows before the removals and 2 after")):
            got = part.opens_problems(made)
            self.assertIn(says, " ".join(got))
            self.assertEqual(len(got), 1, got)

    def test_a_percent_that_stands_still_or_falls_back(self):
        for run, says in (({"figures": [[2, 0], [9, 4], [16, 9], [23, 15], [30, 14]]}, "fell back"), ({"end": 90}, "stood still for 60 s"), ({"figures": [[2, 0], [9, 4], [24, 9], [29, 15], [30, 40]]}, "stood still for 15 s"),
                          ({"figures": [[30, 40]]}, "said only [40]"), ({"countMs": 6000}, "counts took 6000 of 60000 ms"),
                          ({"state": "partial"}, "ended partial"), ({"held": False}, "counts held: False")):
            got = part.opens_problems({**self.good(), "running": {**self.RUN, **run}})
            self.assertEqual(len(got), 1, got)
            self.assertIn(says, got[0])

    def test_what_a_row_says_as_its_download_ends(self):
        def problems(*said):
            return part.opens_problems({**self.good(), "running": {**self.RUN, "said": list(said)}})
        load, last = "Downloading: 94%", "Downloading: 97%"
        for after in (["Saved"], ["Building", "Saved"], ["Saved", "Building", "Saved"]):
            self.assertEqual(problems(self.WAIT, "Paused at 0%", "Waiting", load, last, *after), [], after)
        for after in ([self.WAIT, "Saved"], ["Saved", self.WAIT, "Saved"], ["Updating: 97%", "Saved"], ["Saved", "Updating: 97%", "Saved"], ["Paused at 97%", "Saved"], ["Building", "Paused at 97%", "Saved"],
                      ["Saved", last, "Saved"], ["Building", last, "Saved"], ["Saved", "Building"], [self.WAIT], []):
            got = problems(load, last, *after)
            self.assertEqual(len(got), 1, (after, got))
            self.assertIn("after its percents the row said", got[0])
        self.assertEqual(len(problems("Waiting", "Saved")), 1, "it never said that it downloads")


class WholeBlocks(unittest.TestCase):
    """T620."""
    ASKS = ("route", "place", "route in the large area", "query in the large area")

    def good(self, **k):
        counted = {"counted": {"a1": {"whole": 1300, "tookMs": 900}}}
        return {"made": {"id": "a1", "blocks": 24000}, "landed": part.WHOLE_LANDING, "box": {"W": [[0.4, "vector"]], "large": [[0.3, "looking"], [1.2, "vector"]]}, "tells": True,
                "inside": [{"when": "rest", "squares": 4, "whole": [1300, 1304], "looks": [1700, 1705]}, {"when": "landing", "squares": 1, "whole": [1304, 1305], "looks": [1705, 3400]}],
                "whole": {"start": counted, "landing": counted},
                "asks": [{"when": w, "what": a, "ms": 1500, "waitMs": 60.0, "got": "something"} for w in ("start", "landing") for a in self.ASKS], **k}

    def test_what_the_step_finds_wrong(self):
        self.assertEqual(part.whole_problems(self.good()), [])
        first = lambda **k: self.good(asks=[{**self.good()["asks"][0], **k}] + self.good()["asks"][1:])
        self.assertEqual(part.whole_problems(first(waitMs=None)), [], "an app that does not tell its wait, and is quick")
        self.assertEqual(part.whole_problems(self.good(tells=False, inside=[], whole={})), [], "an app from before T620")
        box = self.good()["box"]
        rest = lambda **k: self.good(inside=[{**self.good()["inside"][0], **k}])
        for r, says in ((first(waitMs=1000), "start: the route waited 1000 ms"), (first(waitMs=None, ms=74000), "start: the route took 74000 ms"), (first(got=None), "start: the route found nothing"),
                        (self.good(made={"id": "a1", "blocks": 19999}), "holds 19999 blocks"), (self.good(asks=self.good()["asks"][:-1]), "landing: not asked: query in the large area"),
                        (self.good(landed=1), "between 1 of the asks"), (self.good(box={**box, "W": [[0.2, "tiles-only"], [0.9, "vector"]]}), "area W said ['tiles-only'"), (self.good(box={**box, "large": [[0.2, "no-map"], [0.9, "vector"]]}), "area large said ['no-map'"),
                        (self.good(box={"W": box["W"]}), "area large said []"), (self.good(box={**box, "large": [[0.2, "looking"]]}), "area large said ['looking']"),
                        (self.good(inside=[]), "no tile landed inside"), (rest(whole=[1300, 1300]), "its whole ones went [1300, 1300]"), (rest(looks=[1700, 3300]), "the looks went [1700, 3300]"),
                        (rest(looks=[1700, 1700]), "the looks went [1700, 1700]"), (self.good(whole={"start": self.good()["whole"]["start"], "landing": {"counted": {}}}), "landing: the count")):
            got = part.whole_problems(r)
            self.assertEqual(len(got), 1, (says, got))
            self.assertIn(says, got[0])

    def test_a_route_that_denies_the_map_is_no_answer(self):
        for line, reason in (("Routes need an offline map or a downloaded area here", "no-map"), ("Routes need an offline map or a downloaded area here; this view has map tiles only", "tiles-only")):
            for j in ({"error": "empty_graph", "message": line}, {"error": "empty_graph", "message": "x", "reason": reason}):
                self.assertIsNone(part.route_answer(j), j)
        self.assertIsNone(part.route_answer({"error": "No map here"}))
        self.assertIsNone(part.route_answer({}))
        self.assertEqual(part.route_answer({"error": "empty_graph", "message": "No path near the start", "reason": "vector"}), "No path near the start")
        self.assertEqual(part.route_answer({"route": {"distanceM": 5}}), "a route")

    def test_the_wait_is_of_the_threads_that_somebody_waits_for(self):
        read = lambda **ms: {"looks": 1, "waits": {k.replace("_", "-"): {"times": 1, "ms": v, "longestMs": v} for k, v in ms.items()}}
        self.assertEqual(part.waited(read(dystopo_route_plan=5.0, dystopo_search=10.0), read(dystopo_route_plan=9.5, dystopo_http_debug=2.0, dystopo_search=70000.0, dystopo_whole_blocks=8.0)), 6.5)
        self.assertEqual(part.waited(read(), read()), 0)
        self.assertIsNone(part.waited(None, None))

    def test_a_point_of_the_made_up_area(self):
        lat, lon = part.tile_point(376, 767)
        self.assertTrue(40 < lat < 42 and -115 < lon < -113, "the Bonneville Salt Flats")


class ImportArea(unittest.TestCase):
    """T585: the made map files, and what step import-area finds wrong."""
    STANDS = {"area": "a1", "copies": 0, "gone": [True, True], "tiles": 101, "trunks": 2, "names": ["t585"], "line": None}
    GOOD = {"first": {"area": "a1", "accounts": [True, True], "copies": 2, "said": ["Adding the file", "Adding the file: 40%"], "tiles": 101, "trunks": 2, "asked": 101},
            "again": {"again": True, "area": "a1", "areas": 1}, "other": {"area": "a2", "names": ["t585", "t585 2"], "firstTiles": 101},
            "cut": {"status": 400, "error": "t585-dem.pmtiles: 9 bytes, but its header needs 1009 (an incomplete copy?)", "kept": True, "areas": 1},
            "later": STANDS, "lost": {**STANDS, "storeLost": True}, "offline": {"statuses": {"200": 9, "204": 1}, "answers": {"dem": {"200": 4}, "osm": {"200": 5}}, "fetches": 0, "route": {"distanceM": 4000}},
            "credits": {"row": "T585 survey of the heights, T585 survey of the paths", "map": "T585 survey of the paths, T585 survey of the heights"}, "asked": 0, "original": True,
            "halfway": {"left": 20, "question": "The map from your file comes back, but some of its map detail was replaced and is gone for good", "back": {**STANDS, "tiles": 20, "trunks": 1, "line": part.IMPORT_PART}, "again": STANDS},
            "shared": {"before": {"tiles": 101, "files": 4}, "after": {"tiles": 101, "files": 4}},
            "update": {"left": None, "old": 0, "names": ["t585"], "files": 0, "fetched": 300, "whole": True, "least": 40}}

    def test_what_the_step_finds_wrong(self):
        self.assertEqual(part.import_area_problems(self.GOOD), [])
        of = lambda what, **k: {what: {**self.GOOD[what], **k}}
        for more, says in ((of("first", asked=112), "after the import"), (of("first", accounts=[True, False]), "after the import"), (of("first", said=["Saved"]), "the row said"),
                           (of("again", areas=2), "twice"), (of("again", again=False), "twice"), (of("other", names=["t585"]), "of the same name"),
                           (of("other", firstTiles=90), "the first has 90 of 101"), (of("cut", kept=False), "truncated"), (of("cut", status=200), "truncated"),
                           (of("later", copies=1), "later"), (of("later", tiles=100), "later"), (of("later", trunks=1), "later"), (of("lost", names=["T585 lost"]), "lost"), (of("lost", storeLost=False), "list lost"),
                           (of("offline", fetches=2), "offline"), (of("offline", answers={"osm": {"200": 5}}), "offline"), (of("offline", statuses={"200": 9, "503": 1}), "offline"),
                           (of("credits", map="T585 survey of the paths"), "heights"), ({"asked": 3}, "answered 3 tiles"), ({"original": False}, "own file"),
                           (of("offline", route={"distanceM": None}), "no route"), (of("halfway", left=101, back={**self.GOOD["halfway"]["back"], "tiles": 101}), "halfway"), (of("halfway", question="Frees 1 MB."), "halfway"),
                           (of("halfway", back={**self.STANDS, "tiles": 20}), "removed halfway"), (of("halfway", again={**self.STANDS, "tiles": 20}), "opened again"),
                           (of("shared", after={"tiles": 88, "files": 2}), "took of the other"),
                           (of("update", old=4), "Update from"), (of("update", files=1), "Update from"), (of("update", fetched=0), "Update from"), (of("update", least=0), "no map for a moment")):
            got = part.import_area_problems({**self.GOOD, **more})
            self.assertEqual(len(got), 1, (says, got))
            self.assertIn(says, got[0])

    def test_the_files_hold_the_servers_tiles_over_one_square(self):
        def fetch(url):
            return 200, url.encode() * 40, None
        with tempfile.TemporaryDirectory() as d:
            files, box = part.import_files("http://10.0.2.2:1", d, fetch)
            self.assertTrue(box[0] < part.CIRCLES["A"][1] < box[2] and box[1] < part.CIRCLES["A"][0] < box[3])
            for role, zooms in part.IMPORT_ZOOMS.items():
                a = part.standin.Archive(files[role])
                with a.file:
                    x, y = (331, 721)
                    want = part.tiles_under(11, x, y, zooms)
                    self.assertEqual(len(want), 24 if role == "dem" else 88)
                    for t in want:
                        body = a.tile(*t)
                        text = (body if role == "dem" else gzip.decompress(body)).decode()
                        self.assertIn("/{}/{}/{}.".format(*t), text)
                    self.assertIsNone(a.tile(14, 0, 0))
                    self.assertEqual(a.metadata()["attribution"], part.IMPORT_BY[role])
            read = lambda k: open(files[k], "rb")
            with read("outdoors") as a, read("other") as b, read("dem") as c, read("cut") as e:
                self.assertNotEqual(a.read(), b.read())
                self.assertEqual(c.read()[:-1000], e.read())


class RefreshDifference(unittest.TestCase):  # T583b
    HASH = "01" + "0a" * 15
    ONE = {"listings": 1, "blocks": ["/blocks/osm/11/331/721"], "tiles": ["14/2648/5768"], "changed": "14/2648/5768", "servedAt": part.DIFFERENCE_VERSIONS[1], "asked": 1, "wants": 340, "lost": 0, "newer": 0,
           "pending": 0, "dem": [], "low": [], "fetched": 1, "grown": 11, "marked": True}
    OLDER = {**ONE, "blocks": [], "tiles": ["8/41/90"] * 340, "asked": 340, "low": ["osm/7/20/45"] * 2, "fetched": 341}

    NONE = {**ONE, "blocks": [], "tiles": [], "fetched": 0, "moved": 0, "row": {"state": "Saved", "actions": ["Download again", "Remove"]}}
    PAST = {**NONE, "again": NONE}
    SAME = {**NONE, "blocks": ["/blocks/osm/10/165/360"], "tiles": ["10/165/360"], "fetched": 1}

    def test_what_is_wrong(self):
        self.assertEqual(part.difference_problems({"same": self.SAME, "one": self.ONE, "past": self.PAST, "older": self.OLDER}), [])
        for more, says in (({"tiles": ["8/41/90"]}, "1 map tiles"), ({"fetched": 3}, "counts 3"), ({"moved": 2}, "2 tiles of the store"), ({"newer": 4}, "4 blocks still older"), ({"blocks": ["a"]}, "of 1 blocks"),
                           ({"row": {"state": "Update available", "actions": ["Update"]}}, "reads Update available")):
            for past in ({**self.PAST, **more}, {**self.PAST, "again": {**self.NONE, **more}}):
                bad = part.difference_problems({"same": self.SAME, "one": self.ONE, "past": past, "older": self.OLDER})
                self.assertEqual(len(bad), 1, bad)
                self.assertIn(says, bad[0])
        for more, says in (({"tiles": ["10/165/360", "11/331/721"], "fetched": 2}, "1 of them over z11"), ({"fetched": 2}, "counts 2"), ({"blocks": []}, "of 0 blocks"), ({"low": ["osm/7/20/45"]}, "under z8"), ({"lost": 1}, "1 tiles lost")):
            bad = part.difference_problems({"same": {**self.SAME, **more}, "one": self.ONE, "past": self.PAST, "older": self.OLDER})
            self.assertEqual(len(bad), 1, bad)
            self.assertIn(says, bad[0])
        for of, more, says in (("one", {"tiles": []}, "0 were asked for"), ("one", {"tiles": ["14/2648/5768", "14/2648/5769"]}, "2 were asked for"), ("one", {"listings": 2}, "2 times"), ("one", {"listings": 1, "pending": 1}, "1 answers with"), ("one", {"fetched": 2}, "counts 2 fetched"),
                               ("one", {"grown": 0}, "grown by 0"), ("one", {"marked": False}, "is not in what"), ("one", {"low": ["osm/7/20/45"]}, "1 tiles under z8"), ("one", {"dem": ["13/1/1"]}, "1 elevation"),
                               ("older", {"dem": ["13/1/1"]}, "1 elevation"), ("older", {"fetched": 340}, "340 and 1 under z8"), ("one", {"blocks": ["a", "b"]}, "of 2 blocks"), ("one", {"blocks": []}, "of 0 blocks"),
                               ("one", {"servedAt": "20261220"}, "is read at"), ("one", {"lost": 1}, "1 tiles lost"), ("older", {"newer": 2}, "2 blocks still older"),
                               ("older", {"asked": 339, "fetched": 340}, "339 map tiles"), ("older", {"listings": 0}, "0 times")):
            bad = part.difference_problems({"same": self.SAME, "one": self.ONE, "past": self.PAST, "older": self.OLDER, of: {**(self.ONE if of == "one" else self.OLDER), **more}})
            self.assertEqual(len(bad), 1, bad)
            self.assertIn(says, bad[0])
        self.assertEqual(part.difference_problems({"same": self.SAME, "one": {**self.ONE, "listings": 3, "pending": 2}, "past": self.PAST, "older": self.OLDER}), [], "what the server was working out is asked for again")

    def test_the_bytes_of_a_tile_in_the_store(self):
        names = {"no_backup/tiles/k/osm@a/14/2648/5768.pbf": (100, 0), "no_backup/tiles/k/osm@b/14/2648/5768.pbf": (111, 0), "no_backup/tiles/k/dem@b/14/2648/5768.png": (9, 0)}
        self.assertEqual([part.stored_size(names, "14/2648/5768", v) for v in ("a", "b", "c")], [100, 111, None])

    def test_one_block_and_one_tile_of_it_are_said_to_be_others(self):
        groups = [{"version": "a", "hashes": {"9/82/180": self.HASH}}, {"version": "b", "hashes": {"11/332/721": self.HASH, "11/331/721": self.HASH}, "unknown": ["11/330/721"]}]
        got, block = part.listing_with({"layer": "osm", "groups": groups}, None)
        self.assertEqual(block, "11/331/721")
        self.assertEqual([h for g in got["groups"] for h in g["hashes"].values()].count(self.HASH), 2)
        self.assertRegex(got["groups"][1]["hashes"][block], "^01[0-9a-f]{30}$")
        self.assertEqual(part.listing_with({"layer": "dem", "groups": groups}, None), ({"layer": "dem", "groups": groups}, None))
        self.assertEqual(part.listing_with({"layer": "osm", "groups": groups}, "11/332/721")[1], "11/332/721")
        got = part.listing_past({"layer": "osm", "groups": groups})["groups"]
        self.assertEqual({(g["version"], g["dataMs"]) for g in got}, {("past", 1)})
        self.assertNotIn(self.HASH, [h for g in got for h in g["hashes"].values()])
        got, tile = part.tiles_with({"hash": None, "tiles": {"11/331/721": self.HASH, "14/2648/5768": self.HASH}}, None)
        self.assertEqual((tile, got["hash"], got["tiles"]["11/331/721"]), ("14/2648/5768", None, self.HASH))
        self.assertNotEqual(got["tiles"][tile], self.HASH)

    def test_which_tiles_are_the_areas(self):
        names = ["no_backup/tiles/k/osm/14/2648/5768.pbf", "no_backup/tiles/k/osm/7/20/45.pbf", "no_backup/tiles/k/osm/14/3008/5662.pbf", "no_backup/tiles/k/dem/14/2648/5768.png"]
        self.assertEqual([n for n in names if part.of_the_area(n)], names[:1])

    def test_the_ground_under_the_phone_is_not_the_refreshs(self):
        """T636: the readout reads the height where the phone is; the emulator's place, Paradise, lies south of circle A."""
        at, had = {"lat": 46.7864, "lon": -121.7366}, {"no_backup/tiles/k/dem@d/15/5302/11544.png": (9, 0)}
        self.assertEqual(part.under_the_phone(["11/331/722", "14/2651/5776", "15/5303/11553"], at, had), (["11/331/722", "14/2651/5776"], ["15/5303/11553"]), "at the deepest zoom alone")
        self.assertEqual(part.under_the_phone(["15/5302/11553", "15/5303/11552"], at, had), (["15/5302/11553", "15/5303/11552"], []), "the tiles beside it are nobody's")
        self.assertEqual(part.under_the_phone(["15/5303/11553"], at, {"no_backup/tiles/k/dem@d/15/5303/11553.png": (9, 0)}), (["15/5303/11553"], []), "the area's own")
        self.assertEqual(part.under_the_phone(["15/5303/11553"] * 2, at, had), (["15/5303/11553"], ["15/5303/11553"]), "asked for once more than by the readout")
        self.assertEqual(part.under_the_phone(["15/5303/11553"], None, had), (["15/5303/11553"], []))

    def test_a_tile_with_a_layer_more(self):
        self.assertEqual(part.tile_with(b"\x1a\x02\x08\x01", False)[:4], b"\x1a\x02\x08\x01")
        more = gzip.decompress(part.tile_with(gzip.compress(b""), True))
        self.assertEqual((more[0], more[1]), (0x1a, len(more) - 2))

    def test_the_stand_in_passes_all_on_until_it_is_renewed(self):
        ctx, hashes = mock.Mock(server="http://10.0.2.2:1"), {"11/331/721": self.HASH}
        behind = {"/version": {"osm": "old", "dem": "d"}, "/blocks": {"layer": "osm", "groups": [{"hashes": hashes}]},
                  "/blocks/osm/11/331/721": {"hash": self.HASH, "tiles": {"14/2648/5768": self.HASH, "14/2648/5769": self.HASH}}}
        said = lambda front, method, path, body, headers: (200, json.dumps(behind[path.split("?")[0]]).encode() if path.split("?")[0] in behind else b"", {"X-Dystopo-Version": "old"})
        with mock.patch.object(part, "attach"), mock.patch.object(part.standin, "passed_on", side_effect=said), part.OneChanged(ctx) as at:
            base = f"http://127.0.0.1:{at.server.server_address[1]}"

            def ask(path, body=None):
                with urllib.request.build_opener(urllib.request.ProxyHandler({})).open(base + path, data=body, timeout=20) as a:
                    return a.read(), a.headers["X-Dystopo-Version"]
            self.assertEqual(json.loads(ask("/blocks", b"{}")[0]), behind["/blocks"])
            at.renew("new")
            self.assertEqual(json.loads(ask("/version")[0]), {"osm": "new", "dem": "d"})
            self.assertNotEqual(json.loads(ask("/blocks", b"{}")[0]), behind["/blocks"])
            ask("/blocks/osm/11/331/721?depth=14")
            self.assertEqual(at.tile, "14/2648/5768")
            self.assertEqual([ask(f"/osm/14/2648/{y}.pbf") for y in (5768, 5769)], [(part.tile_with(b"", False), "new"), (b"", "new")])
            with self.assertRaisesRegex(urllib.error.HTTPError, "404"):  # the pinned set has none there
                ask("/dem/14/3008/5662.png")
            for path in ("/osm/14/3008/5662.pbf", "/dem/14/2648/5768.png", "/dem/7/20/45.png", "/osm/3/7/2.pbf"):  # the view's, and what no refresh should ask for
                ask(path)
            self.assertEqual((at.listings, at.pending, len(at.blocks), at.tiles, at.dem, at.low), (1, 0, 1, ["14/2648/5768", "14/2648/5769"], ["14/2648/5768"], ["dem/7/20/45", "osm/3/7/2"]))
            hashes.clear()
            behind["/blocks"]["groups"][0]["pending"] = ["11/331/721"]
            ask("/blocks", b"{}")
            self.assertEqual((at.listings, at.pending), (2, 1))
            at.older = True
            with self.assertRaises(urllib.error.HTTPError) as e:
                ask("/blocks", b"{}")
            self.assertEqual(e.exception.code, 404)
            e.exception.close()


class CountedTogether(unittest.TestCase):
    """T576: the figure of a Remove and the count that it is held against are of one moment."""

    def test_a_tile_that_comes_after_the_figure_asks_it_again(self):
        disk = iter([100, 180, 180])
        figures = iter([100, 180])
        with mock.patch.object(part.time, "sleep"):
            self.assertEqual(part.counted_together(lambda: next(figures), lambda: next(disk)), (180, 180))

    def test_a_tile_that_the_map_fetched_again_was_freed(self):
        """T636: wave 62's sweep: Remove deleted two loose tiles, the map fetched both again before the store was listed, one of them before Storage was asked."""
        k = "no_backup/tiles/10.0.2.2_1/dem@d/10/"
        loose = {k + "164/359.png": 153883, k + "165/361.png": 170716}
        before = {"files": 4637453, "storage": 4637453, "loose": loose}
        after = {"files": 324599, "storage": 324599, "loose": loose}
        self.assertEqual(part.went(before, after, "http://10.0.2.2:1", ["dem/10/164/359", "dem/10/165/361", "dem/10/9/9"]), {"freed": 4637453, "storage": 4637453, "again": 2})
        self.assertEqual(part.went(before, after, "http://10.0.2.2:1", ["dem/10/165/361"]), {"freed": 4637453 - 153883, "storage": 4637453 - 153883, "again": 1}, "left behind, and nobody fetched it")
        self.assertEqual(part.went(before, after, "http://10.0.2.2:1", ["osm/10/164/359", "dem/10/165/36"]), {"freed": 4312854, "storage": 4312854, "again": 0})
        other = {**after, "files": 495315, "storage": 495315, "loose": {**loose, k.replace("_1/", "_12/") + "165/361.png": 170716}}
        self.assertEqual(part.went({**before, "loose": other["loose"]}, other, "http://10.0.2.2:1", ["dem/10/164/359", "dem/10/165/361"])["freed"], 4637453 - 170716, "another server's copy of it stayed")

    def test_the_stand_in_names_the_tiles_it_gave(self):
        said = lambda front, method, path, body, headers: (404 if "/9/" in path else 200, b"x", {})
        with mock.patch.object(part, "attach"), mock.patch.object(part.standin, "passed_on", side_effect=said), part.Gave(mock.Mock(server="http://10.0.2.2:1")) as at:
            base = f"http://127.0.0.1:{at.server.server_address[1]}"
            for path in ("/version", "/dem/10/164/359.png?v=1", "/osm/10/9/1.pbf", "/osm/10/165/360.pbf"):
                try:
                    urllib.request.build_opener(urllib.request.ProxyHandler({})).open(base + path, timeout=20).close()
                except urllib.error.HTTPError as e:
                    e.close()
            self.assertEqual(at.tiles(), ["dem/10/164/359", "osm/10/165/360"])
            at.begin()
            self.assertEqual(at.tiles(), [])

    def test_a_store_that_never_rests_is_said(self):
        n = iter(range(100))
        with mock.patch.object(part.time, "sleep"), self.assertRaisesRegex(RuntimeError, "did not rest"):
            part.counted_together(lambda: 0, lambda: next(n))


class TheStandInIsRead(unittest.TestCase):
    def test_a_release_that_asks_the_host_for_the_description_has_it_already(self):  # T573b
        ctx, ran = mock.Mock(server="http://10.0.2.2:1"), []
        ctx.dev.runas.side_effect = lambda cmd, **k: ran.append(cmd) or (0, "")
        ctx.ask.side_effect = lambda path, *a: ran.append(path) or {}
        with mock.patch.object(part, "attach"), part.StandIn(ctx, 100, older=True) as at:
            text = re.search(r"echo (\S+) \| base64 -d > " + re.escape(part.PLANTED), ran[0]).group(1)
            self.assertEqual(json.loads(base64.b64decode(text))["tiles"], [at.url + "/planet/made100/{z}/{x}/{y}.pbf"])
            self.assertTrue(any("on=1" in x for x in ran[1:]), "there before direct mode is on")
        gone, back = (next(i for i, x in enumerate(ran) if s in x) for s in (f"rm -f {part.PLANTED}", "osm-base?url=default"))
        self.assertLess(gone, back)
        ran.clear()
        with mock.patch.object(part, "attach"), part.StandIn(ctx, 100):
            pass
        self.assertFalse([x for x in ran if part.PLANTED in x], "the app itself asks the stand-in")

    def test_a_restart_that_asks_for_nothing_knows_no_build(self):
        ctx = mock.Mock()
        at = part.StandIn(ctx, 100)
        try:
            here = {"active": True, "osmBase": at.url + "/planet", "demBase": at.url}
            seen = []
            ctx.until.side_effect = lambda what, there, *_: seen.append(bool(there()))
            for build in (None, at.build, None, "20261201"):
                ctx.ask.return_value = {**here, "openFreeMapBuild": build}
                at.ready()
            self.assertEqual(seen, [False, True, True, False])
            ctx.ask.return_value = {**here, "osmBase": None}
            self.assertRaises(RuntimeError, at.ready)
        finally:
            at.server.server_close()


class NetBlink(unittest.TestCase):  # T628
    WHOLE = {"tiles": 900, "tilesHeld": 900, "missing": 0, "lacking": 0, "newer": 0, "heldBack": 0}
    BACK = {"before": 101, "after": 800, "errors": 3, "backoffSkips": 0, "state": "done", "error": None, "endS": 40.0, "says": ["Downloading 12%", "Saved"], "stands": WHOLE}
    GOOD = {"blink": BACK, "outage": {**BACK, "backoffSkips": 9},
            "gone": {"state": "partial", "error": "x", "line": part.AWAY_LINE, "endS": 63.0}}

    def test_what_a_blink_may_not_do(self):
        self.assertEqual(part.blink_problems(self.GOOD), [])
        for run, more, said in (("blink", {"state": "partial", "endS": 0.5}, "ended partial, 0.5 s"), ("blink", {"after": 0}, "not away in the middle"),
                                ("blink", {"errors": 0}, "did not notice"), ("outage", {"backoffSkips": 0}, "did not mark"), ("outage", {"state": "partial"}, "outage: the download ended partial"), ("blink", {"stands": {**self.WHOLE, "tilesHeld": 899}}, "not whole"),
                                ("blink", {"says": [part.AWAY_LINE]}, "the row said"), ("gone", {"endS": 0.6}, "paused 0.6 s"), ("gone", {"endS": 90.0}, "paused 90.0 s"),
                                ("gone", {"line": "Saved"}, "its row 'Saved'"), ("gone", {"state": "done"}, "ended done")):
            got = part.blink_problems({**self.GOOD, run: {**self.GOOD[run], **more}})
            self.assertEqual(len(got), 1, got)
            self.assertIn(said, got[0])

    def test_a_server_that_goes_and_comes_back_on_its_port(self):
        first = part.FaultyServer(lambda path: "refuse")
        port = first.server.server_address[1]
        with first:
            with self.assertRaises(OSError):
                urllib.request.urlopen(f"http://127.0.0.1:{port}/osm/14/1/2.pbf", timeout=10)
        self.assertEqual([x["path"] for x in part.tiles_asked(first)], ["/osm/14/1/2.pbf"])
        with part.FaultyServer(lambda path: "refuse", port=port) as again:
            self.assertEqual(again.url, first.url)


if __name__ == "__main__":
    unittest.main()
