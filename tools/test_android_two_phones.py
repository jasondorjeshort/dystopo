"""T586: what the two-phone script says of its own numbers, offline (no device, no build).  Run: python -I tools/test_android_two_phones.py"""
import copy
import importlib.util
import json
import os

spec = importlib.util.spec_from_file_location("two_phones", os.path.join(os.path.dirname(os.path.abspath(__file__)), "android-two-phones.py"))
tp = importlib.util.module_from_spec(spec)
spec.loader.exec_module(tp)

SRC, NEAR, SENT = "10.0.2.2_8765", "10.0.2.2_8711", "phone-43a24618"


def stage(osm, dem):
    return {"blocks": {"osm": {"versions": osm}, "dem": {"versions": dem}}}


def sets(**files):
    return [{"origin": k.split("_")[0], "layer": k.split("_")[1], "files": n} for k, n in files.items()]


# Two runs on emulators, as recorded. The first is of the app that renewed its own elevation from the phone nearby, which is not the transfer's doing.
renewed = {
    "older": 98,
    "own alone": stage({f"{SRC}/osm@20261227_080001_pt.2546f6be": 344}, {f"{SRC}/dem@best-v2.587c053f": 330}),
    "with the received one": stage({f"{SRC}/osm@20261227_080001_pt.2546f6be": 9, f"{SENT}/osm": 344}, {f"{NEAR}/dem": 431, f"{SENT}/dem": 44}),
    "setsAfterDownload": sets(peer_dem=90, peer_osm=8, source_dem=2),
}
good = {
    "older": 77,
    "own alone": stage({f"{SRC}/osm@20261227_080001_pt.2546f6be": 255, "354091fe60ac": 501}, {f"{SRC}/dem@best-v2.587c053f": 314, "f7deb786205f": 12}),
    "with the received one": stage({f"{NEAR}/osm": 8, "354091fe60ac": 501, f"{SENT}/osm": 341}, {f"{NEAR}/dem": 21, f"{SRC}/dem@0": 21, "f7deb786205f": 12, f"{SENT}/dem": 429}),
    "setsAfterDownload": sets(peer_dem=90, peer_osm=5, file_osm=13, file_dem=31, source_dem=2),
}
assert tp.replaced(good) == [] and tp.fetched_little(good) == []
assert [x[:4] for x in tp.replaced(renewed)] == ["dem:"] and tp.fetched_little(renewed) == []


line = lambda path, status, ts: {"path": path, "status": status, "ts": ts, "bytes": 9, "ms": 1, "pack": None, "route": "x"}
story = tp.tile_story([line("/contours/14/2647/5779.pbf", 503, "a"), line("/health", 200, "b"), line("/contours/14/2647/5779.pbf", 200, "c")])
assert list(story) == ["/contours/14/2647/5779.pbf"] and (story["/contours/14/2647/5779.pbf"]["status"], story["/contours/14/2647/5779.pbf"]["answers"]) == (200, 2)


# The view by the Wonderland Trail at z15, in tile 15/5298/11556.
X, Y = tp.tile_of(tp.UPHILL, 15)
paths = [f"/contours/15/{X}/{Y}.pbf", f"/contours/15/{X}/{Y + 1}.pbf", f"/contours/15/{X - 1}/{Y}.pbf"]
hold = {"held": 3, "left": 0, "ended": 3, "paths": paths}
answers = tp.tile_story([line(p, 200, "a") for p in paths])
late = lambda s=14.2, story=answers, **k: tp.came_late({**hold, **k}, s, story, tp.UPHILL, 15)
assert late() == []
assert late(held=2, left=1, ended=2, paths=paths[:2]) and late(ended=2), "not all three, or one not to the end"
assert late(3.0) and late(90.0), "the map did not wait for them, or for too long"
assert len(late(paths=paths[:2] + ["/contours/11/331/722.pbf"])) == 2, "another zoom's, and not answered"
assert late(story=tp.tile_story([line(p, 503, "a") for p in paths]))

start = "12-29 13:57:34.972  4716  4716 I DystopoServer: listening on 127.0.0.1:40279\n"
assert tp.lost_tiles(start + "12-29 13:57:52.833  1258  1258 D DeviceSearchAlg: search timeout = %d200\n") == []
assert len(tp.lost_tiles(start + """12-29 13:57:52.189  4716  4958 D Mbgl-HttpRequest: Request failed due to a temporary error: timeout
12-29 13:57:52.446  4716  4951 D Mbgl-HttpRequest: Request failed due to a temporary error: Read timed out
12-29 13:57:52.354  4716  4875 E Mbgl    : {RenderThread 91}[Style]: Failed to load tile 11/331/722=>11 for source contours: timeout
""")) == 3
assert len(tp.lost_tiles("")) == 1, "a log without its start proves nothing"


def altered(change):
    o = copy.deepcopy(good)
    change(o)
    return tp.replaced(o), tp.fetched_little(o)


assert altered(lambda o: o.update(older=0))[0], "no block was made older"
assert len(altered(lambda o: o.update({"with the received one": o["own alone"]}))[0]) == 2, "B kept its own: A's lie elsewhere"
beside = altered(lambda o: o["with the received one"]["blocks"]["osm"]["versions"].update({f"{SRC}/osm@0": 255}))
assert len(beside[0]) == 1, "A's beside B's own, which stayed"
assert altered(lambda o: o.update(setsAfterDownload=sets(peer_dem=90, peer_osm=5, source_dem=60, source_osm=17)))[1], "all of it came again"
assert len(altered(lambda o: o.update(setsAfterDownload=sets(source_dem=2)))[1]) == 2, "A's blocks went"

print(json.dumps({"ok": True, "test": "test_android_two_phones"}))
