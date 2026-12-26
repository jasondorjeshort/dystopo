#!/usr/bin/env python3
"""T571: offline tests of tools/areas-part.py (the sweep's part areas); no device, no network."""
import base64
import importlib.util
import io
import json
import math
import os
import re
import shutil
import subprocess
import tempfile
import textwrap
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
        good = {"fromSnapshot": True, "planned": 1414, "filesAfter": 1420, "indexEntries": 1420, "pinnedAfter": {"tiles": 1420}, "leftByClear": 0}
        self.assertEqual(part.clear_restart_problems(good), [])
        self.assertEqual(part.clear_restart_problems({**good, "leftByClear": part.MAP_OWN}), [], "the map on screen asks for its own")
        for more, says in (({"fromSnapshot": False}, "walked the store"), ({"indexEntries": 1}, "the index lists 1 of 1420 files"),
                           ({"pinnedAfter": {"tiles": 3}}, "3 of the area's 1414 tiles pinned"), ({"pinnedAfter": {"tiles": None}}, "None of the area's"),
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
            c.only = lambda *a: None
            c.clear = c.save_index = c.look = c.ready = c.still = c.dev.restart = lambda *a: None
            c.download = lambda name: ("id", {"planned": 10})
            c.pinned = lambda: {"tiles": 10}
            c.store = lambda: {} if asked[-1].startswith("/online/cache/clear") else dict.fromkeys(range(10))
            c.ask = lambda path, *a: asked.append(path) or {} if path != "/debug/cache" else ask(path)
            return c
        r = part.step_clear_restart(ctx([None, 20]))
        self.assertEqual((r["ok"], len(r["runs"]), r["error"]), (True, 2, None))
        r = part.step_clear_restart(ctx([0, 5, 19]))
        self.assertEqual((r["ok"], len(r["runs"])), (False, 3))
        self.assertIn("each time", r["error"])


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
            ({"first": {**good["first"], "cutShort": True}}, "first query"), ({"files": 1}, "old index file"), ({"switched": {**good["switched"], "top": None}}, "switched off and on"),
            ({"switched": {**good["switched"], "error": "closed"}}, "switched off and on"), ({"again": {"blocksCounted": 3, "lookMs": 200, "rebuilt": 0}}, "second start"),
            ({"again": {"blocksCounted": 0, "lookMs": 900, "rebuilt": 0}}, "second start"), ({"typed": {"letters": [{**p, "ms": 2600}, paradise], "boxMs": 900}}, "past their time"),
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
        self.assertTrue(part.step_search_other_server(type("C", (), {"other": ""}))["ok"])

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

    def test_which_circles_the_ground_is_asked_for(self):  # T578c
        rainier = {"pack": "rainier", "off": True, "bounds": [-121.95, 46.68, -121.45, 46.98]}
        no_lake = {(14, 3006, 5656)}

        def ctx(*rows):
            return type("C", (), {"server": "http://10.0.2.2:8816", "ask": lambda self, path: {"rows": list(rows)}})()
        self.assertIsNone(part.pieces_ground(ctx({"id": "a1", "bounds": None}), FakeServer(no_lake)), "circle W is free: nothing of the lake is needed")
        self.assertIn("for circle D", part.pieces_ground(ctx(rainier), FakeServer(no_lake)))
        self.assertIsNone(part.pieces_ground(ctx(rainier), FakeServer()))
        self.assertIn("lies under an offline map", part.pieces_ground(ctx(rainier, {**rainier, "bounds": None}), FakeServer()))

    def test_piece_blocks(self):
        self.assertEqual(part.piece_blocks(["330-722-p1-1f.idx", "330-722-p1-2a.idx", "331-721-p1-1f.idx", "332-721-p1-1f.idx.tmp", "stamps.json"]), {"330/722", "331/721"})


class Joined(unittest.TestCase):  # T578d
    AT = "http://10.0.2.2:8816"

    def ctx(self, *rows):
        return type("C", (), {"server": self.AT, "ask": lambda self, path: {"rows": list(rows)}})()

    def test_the_ground_of_the_drive(self):
        self.assertIsNone(part.joined_ground(self.ctx(), FakeServer()))
        self.assertIn("vector tiles for circle D: 1 of ", part.joined_ground(self.ctx(), FakeServer({(14, 3006, 5656)})))
        self.assertIn("vector tiles for circle W: 1 of ", part.joined_ground(self.ctx(), FakeServer({(14, 2648, 5778)})), "both ends are needed")
        self.assertIn("major roads between circles D and W: 2 of 8 tiles at z7", part.joined_ground(self.ctx(), FakeServer({(7, 21, 45), (7, 22, 44)})))
        self.assertIn("does not say which major roads", part.roads_problems(self.AT, lambda url: (404, b"", "HTTP 404"))[0])
        server = FakeServer()
        part.joined_ground(self.ctx(), server)
        self.assertEqual({u.split("8816/")[1].split("?")[0].split("/")[0] for u in server.asked}, {"live", "dem"}, "no vector tile is asked for, which the server would fetch")

    def test_a_map_over_the_second_circle(self):
        rainier = {"pack": "rainier", "off": False, "bounds": [-121.95, 46.68, -121.45, 46.98]}
        lake = {"pack": "lake", "off": False, "bounds": [-114.0, 48.5, -113.8, 48.7]}
        self.assertIsNone(part.joined_ground(self.ctx(rainier, {"id": "a1", "bounds": None}), FakeServer()))
        self.assertIsNone(part.joined_ground(self.ctx({**lake, "off": True}), FakeServer()))
        for m in (lake, {**lake, "bounds": None}):
            self.assertIn("no second circle", part.joined_ground(self.ctx(m), FakeServer()))

    def test_the_drive_starts_and_ends_in_its_circles(self):
        for (lat, lon), name in zip(part.JOINED_DRIVE, "DW"):
            w, s, e, n = part.circle_box(name)
            self.assertTrue(w < lon < e and s < lat < n)

    def test_joined_problems(self):
        last = {"cost": 1399670.0, "straight": False, "unbuilt": 0}
        met = [{"cost": None}, {"asked": 1, "rule": 1}, {**last, "cost": 1450000.0, "unbuilt": 2}, {"asked": 2, "rule": 2}, last]
        said = [["Route: planning", "Planning the route..."], ["Route: preparing", "Preparing routes: 0 of 3 pieces"], [None, None]]
        x = {"distanceM": 1000600.0, "s": 20.0, "timedOut": False, "end": [None, None], "says": said, "plans": met, "how": "joined", "straight": False, "built": 7, "areas": ["ready"]}
        good = {"roadsTiles": 8, "hostFetches": 0, "whole": {**x, "plans": [{"cost": 1399670.0}], "built": 0}, "missing": x, "again": x}
        self.assertEqual(part.joined_problems(good), [])
        for key, more, says in (("whole", {"distanceM": None}, "no drive joined"), ("whole", {"how": "one map"}, "no drive joined"), ("whole", {"plans": met}, "every piece there: pieces asked for"),
                                ("whole", {"straight": True}, "with every piece there: a straight line"), ("whole", {"straight": None}, "with every piece there: a straight line"),
                                ("missing", {"distanceM": 1185674.0}, "missing: the drive is 1185674.0 m"), ("again", {"distanceM": None, "end": ["No route", "no route across the major roads"]}, "again: no route: ['No route'"),
                                ("again", {"timedOut": True}, "still at work"), ("missing", {"end": [None, part.WAY_UNBUILT]}, "is right says"), ("missing", {"plans": [last], "built": 0}, "no round"), ("again", {"plans": [last]}, "again: no round"),
                                ("missing", {"plans": met + [{"asked": 9, "rule": 3, "last": True}, last]}, "or a last round"), ("again", {"plans": [{"asked": 1, "rule": 3}] * 9}, "9 rounds"),
                                ("missing", {"plans": met[:3] + [{"asked": 2}, last]}, "missing: a round by no rule of a joined drive"),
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
        for key, value, says in (("roadsTiles", 24, "24 tiles of the major roads, 8 were looked for"), ("hostFetches", 3, "3 tiles from the public map host"), ("hostFetches", None, "does not say")):
            got = part.joined_problems({**good, key: value})
            self.assertEqual(len(got), 1, got)
            self.assertIn(says, got[0])

    def test_the_major_roads_a_download_takes(self):
        """Every z7 tile that the download may ask the server for is looked for first: the box's, and the margin the app takes with them."""
        with open(os.path.join(part.HERE, "..", "shared", "src", "commonMain", "kotlin", "io", "github", "jasondorjeshort", "dystopo", "routing", "RoadsLayer.kt"), encoding="utf-8") as f:
            self.assertEqual(part.ROADS_MARGIN, int(re.search(r"const val MARGIN = (\d+)", f.read()).group(1)))
        x0, y0, x1, y1 = part.roads_tiles()
        self.assertEqual((x0, y0, x1, y1), (20, 44, 23, 45))
        kept = part.ROADS_MARGIN
        try:
            part.ROADS_MARGIN = 1
            self.assertEqual(part.roads_tiles(), (19, 43, 24, 46))
            self.assertIn("1 of 24 tiles at z7", part.roads_problems(self.AT, FakeServer({(7, 19, 43)}))[0])
        finally:
            part.ROADS_MARGIN = kept

    def test_without_its_ground_the_step_is_skipped(self):
        kept, steps = part.joined_ground, dict(part.STEPS)
        try:
            part.joined_ground = lambda ctx: "no second circle"
            rep = part.run(FakeCtx(), ["joined"])
            self.assertEqual(rep["steps"], [{"step": "joined", "skipped": "no second circle", "error": None, "ok": True, "seconds": 0}])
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

    def test_without_its_ground_a_step_is_skipped_before_anything_is_deleted(self):  # T578c
        kept, seen = part.pieces_ground, []
        part.setup = lambda c, f: seen.append("setup")
        part.STEPS.update({"route-pieces": lambda ctx: {"ok": True}, "held-view": lambda ctx: {"ok": True}})
        try:
            part.pieces_ground = lambda ctx: "the server has no osm tile"
            rep = part.run(FakeCtx(), ["route-pieces"])
            self.assertEqual((seen, rep["restoreProblems"], rep["steps"]), ([], [], [{"step": "route-pieces", "skipped": "the server has no osm tile", "error": None, "ok": True, "seconds": 0}]))
            rep = part.run(FakeCtx(), ["route-pieces", "held-view"])
            self.assertEqual((seen, [(s["step"], s["ok"]) for s in rep["steps"]]), (["setup"], [("route-pieces", True), ("held-view", True)]))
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


if __name__ == "__main__":
    unittest.main()
