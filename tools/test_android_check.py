"""T154: android-check.py's tiles check offline: the viewport's tiles at the zooms MapLibre requests each source at, the
expectation per source from the tiles that overlap the pack's bounds, and the request log's pack-answered tiles that
count when the view's own delta is 0, with the cases that must not count (the online fallback, a tile outside the view,
another zoom or source, an error status, an empty log). T170: a contour delta proven by the view's own pack-answered lines.
T185: Server._open on a local HTTP server: a GET cut short is asked once more, a POST never; a refused port is forwarded
again (a stand-in for adb that starts the listener) and the request sent once more, both counted. T251: the puck's look
against its age. T394: the forward lost in the middle of a request (a body cut short, then a connection dropped or
refused, the port answering seconds after the forward is made again): one answer after GET /health answers, a POST
refused twice never sent a third time, and a port that never answers failing at the end of the wait.

    python -I tools/test_android_check.py
"""
import contextlib
import http.client
import http.server
import importlib.util
import io
import json
import os
import socket
import sys
import tempfile
import threading

here = os.path.dirname(os.path.abspath(__file__))
spec = importlib.util.spec_from_file_location("android_check", os.path.join(here, "android-check.py"))
ac = importlib.util.module_from_spec(spec)
spec.loader.exec_module(ac)

# The z8 view of the tour over the Rainier packs (public; the boxes are the outdoors pack's, docs/reference/machines.md).
VIEW = ac.parse_view("8/46.85/-121.72:region-z8")
BOX = [-122.2, 45.9, -121.2, 47.8]  # a phone-shaped box around that centre at z8: three tiles tall, one wide
PACK = {"bounds": [-121.95, 46.68, -121.45, 46.98], "minZoom": 6, "maxZoom": 14}
DEM = {"bounds": [-121.95, 46.68, -121.45, 46.98], "minZoom": 8, "maxZoom": 14}
STYLE = {"dem": {"type": "raster-dem", "tileSize": 256, "minzoom": 8, "maxzoom": 14},
         "osm": {"type": "vector", "minzoom": 0, "maxzoom": 14}, "contours": {"type": "vector", "minzoom": 8, "maxzoom": 15}}
HEALTH = {"packs": {"dem": DEM, "osm": PACK}}

# Tiles and zooms.
w, s, e, n = ac.tile_box(8, 41, 90)
assert abs(s - 46.07) < 0.01 and abs(n - 47.04) < 0.01, (s, n)
assert ac.viewport_tiles(BOX, 8) == [(8, 41, 89), (8, 41, 90), (8, 41, 91)], ac.viewport_tiles(BOX, 8)
assert ac.viewport_tiles([-121.0, 46.0, -120.9375, 46.5], 8) == [(8, 41, 90), (8, 41, 91)]  # an edge alone is not a tile
assert ac.covering_zooms(8, STYLE["osm"]) == [8] and ac.covering_zooms(8, STYLE["dem"]) == [9]
assert ac.covering_zooms(13.5, STYLE["dem"]) == [14]  # floor(14.5) and round(14.5) = 15, clamped to the maxzoom
assert ac.covering_zooms(16, STYLE["osm"]) == [14] and ac.covering_zooms(7, STYLE["contours"]) == []
assert ac.covering_zooms(8, None) == [8]

# The expectation: one of the three z8 OSM tiles overlaps the pack, so osm is expected, with that tile named.
x = ac.source_expectations(HEALTH, VIEW, BOX, STYLE)
assert x["osm"]["expected"] and x["osm"]["packTiles"] == ["8/41/90"], x["osm"]
assert x["osm"]["reason"] == "1 of 3 viewport tiles at z8 overlap the pack's bounds", x["osm"]["reason"]
assert x["dem"]["expected"] and x["dem"]["packTiles"] == ["9/82/180", "9/83/180"], x["dem"]
assert x["contours"]["expected"]
# A view whose box misses the pack expects nothing from it, though its zoom is in range; a zoom out of range neither.
far = ac.source_expectations(HEALTH, ac.parse_view("8/46.85/-119.5"), [-120.0, 45.9, -119.0, 47.8], STYLE)
assert not far["osm"]["expected"] and far["osm"]["reason"].startswith("0 of "), far["osm"]
low = ac.source_expectations(HEALTH, ac.parse_view("3/46.85/-121.72"), BOX, STYLE)
assert not low["osm"]["expected"] and "outside the pack's 6 to 14" in low["osm"]["reason"], low["osm"]
# No viewBounds (an older app): the centre test, as before T154.
old = ac.source_expectations(HEALTH, VIEW, None, STYLE)
assert old["osm"]["expected"] and "no viewBounds" in old["osm"]["reason"]
# No pack (removed from the phone): nothing expected unless the view asks with |req=, which still names the reason.
gone = ac.source_expectations({"packs": {}}, ac.parse_view("11/46.75/-121.81:longmire-z11|req=dem+osm+contours"), BOX, STYLE)
assert all(gone[s]["expected"] for s in ac.SOURCES) and gone["osm"]["reason"] == "|req= in the view (no pack in /health)", gone


def line(path, pack="rainier", status=200, route=None):
    return {"path": path, "route": route or path.split("/")[1], "pack": pack, "status": status, "ts": "2026-10-27T00:00:00Z"}


def check(served, log, expectation=x):
    tiles = {k: {"served": served, "notFound": 0, "errors": 0} for k in ac.SOURCES}
    ok, missing = ac.tiles_check(tiles, ["osm"], log, expectation)
    return ok, missing, tiles["osm"]


# The z8 case: delta 0, and the pack answered the overlapping tile at the app's start: counted, and reported.
ok, missing, t = check(0, [line("/osm/7/20/45.pbf"), line("/osm/8/41/90.pbf"), line("/osm/8/41/90.pbf")])
assert ok and missing == [] and t["servedBeforeBaseline"] == 1 and t["beforeBaseline"][0]["tile"] == "8/41/90", t
# A delta of its own needs no log.
ok, _, t = check(2, None)
assert ok and "servedBeforeBaseline" not in t
# The negative cases: nothing a pack answered for this view, so the check fails and says which source.
for log in ([], None,
            [line("/osm/8/41/90.pbf", pack="online:direct://sources")],  # the online fallback
            [line("/osm/8/41/90.pbf", pack=None)],  # nobody answered
            [line("/osm/8/40/90.pbf")],  # a tile outside the view's box
            [line("/osm/8/41/89.pbf")],  # a viewport tile the pack's bounds do not overlap
            [line("/osm/7/20/45.pbf")],  # the view's area at another zoom (MapLibre's prefetch of parents)
            [line("/osm/8/41/90.pbf", status=404)],
            [line("/dem/8/41/90.png")]):  # another source
    ok, missing, t = check(0, log)
    assert not ok and missing == ["osm"] and t["servedBeforeBaseline"] == 0, (log, t)
# Without the view's box nothing before the baseline counts (the centre test cannot place a tile).
assert check(0, [line("/osm/8/41/90.pbf")], old)[:2] == (False, ["osm"])
# The pack removed and the app reloaded in the same process: the log still holds the tile the pack answered, but no
# pack in /health means no overlapping tile, so a view that asks for osm with |req= fails (the negative case).
assert check(0, [line("/osm/8/41/90.pbf")], gone)[:2] == (False, ["osm"])

# T170 (T154's follow-up): a contour delta made over online DEM alone does not prove the pack. The view's own lines of
# the request log decide: a pack-answered contour tile passes, online answers alone fail, no lines read keeps the delta.
def check_contours(served, view_lines, log=None, expectation=x):
    tiles = {k: {"served": served, "notFound": 0, "errors": 0} for k in ac.SOURCES}
    ok, missing = ac.tiles_check(tiles, ["contours"], log, expectation, view_lines)
    return ok, missing, tiles["contours"]


ONLINE = "online:direct://sources"
x["contours"]["packTiles"] = ["9/82/180"]  # the viewport's contour tile over the pack (the rest lie outside its bounds)
ok, _, t = check_contours(3, [line("/contours/9/82/180.pbf"), line("/contours/9/81/180.pbf", pack=ONLINE)])
assert ok and t["servedFromPack"] == 1 and t["servedOnline"] == 1, t
ok, missing, t = check_contours(3, [line("/contours/9/81/180.pbf", pack=ONLINE), line("/contours/9/81/181.pbf", pack=ONLINE)], log=[])
assert not ok and missing == ["contours"] and t["servedFromPack"] == 0 and t["servedOverPack"] == 0 and t["servedOnline"] == 2, t
# The tour's region-z10 case: the tile over the pack's edge is made by the online fallback over both elevations: counted.
ok, _, t = check_contours(3, [line("/contours/9/82/180.pbf", pack=ONLINE), line("/contours/9/81/180.pbf", pack=ONLINE)], log=[])
assert ok and t["servedFromPack"] == 0 and t["servedOverPack"] == 1, t
# The pack removed (no pack in /health, the view asks with |req=): no packTiles, so online answers never count.
assert check_contours(3, [line("/contours/9/82/180.pbf", pack=ONLINE)], log=[], expectation=gone)[:2] == (False, ["contours"])
assert check_contours(3, None)[:2] == (True, [])  # the view's lines not read (an older app, or more than the log keeps)
assert check_contours(3, [line("/osm/8/41/90.pbf")], log=[])[:2] == (False, ["contours"])  # another source's line
assert check_contours(3, [line("/contours/9/82/180.pbf", status=404)], log=[])[:2] == (False, ["contours"])
# Online answers in the view, but the pack answered one of its viewport tiles before the baseline: counted as T154 does.
ok, _, t = check_contours(3, [line("/contours/9/81/180.pbf", pack=ONLINE)], log=[line("/contours/9/82/180.pbf")])
assert ok and t["servedBeforeBaseline"] == 1, t
# dem and osm keep the plain delta (their online answers come only where no pack covers the tile).
tiles = {k: {"served": 1, "notFound": 0, "errors": 0} for k in ac.SOURCES}
assert ac.tiles_check(tiles, ["dem", "osm"], [], x, [line("/dem/9/81/180.png", pack=ONLINE)]) == (True, [])
assert ac.pack_answered([line("/contours/9/82/180.pbf", pack=None), line("/contours/9/82/180.pbf")], "contours") == [line("/contours/9/82/180.pbf")]

# T602: how often a view's tiles are made. The trace of region-z10: ten elevation tiles.
def view(route, ext, n, sizes):
    """Each of n tiles asked for once per entry of sizes, answered with that many bytes."""
    return [dict(line(f"/{route}/11/330/{y}.{ext}?v=1"), bytes=b, ts=f"2026-10-27T00:00:{k:02d}Z") for k, b in enumerate(sizes) for y in range(n)]


d, bad = ac.draws_check(view("dem", "png", 10, [5]) + view("contours", "pbf", 5, [5]) + view("osm", "pbf", 4, [5]))
assert bad == [] and d["dem"] == {"tiles": 10, "made": 10, "times": 1, "limit": 1} and "shade" not in d, (d, bad)
d, bad = ac.draws_check(view("dem", "png", 10, [5, 5, 5]) + view("contours", "pbf", 5, [5, 5, 5]) + view("osm", "pbf", 4, [5]))
assert [b.split(":")[0] for b in bad] == ["dem", "contours"] and "no tile came with other bytes" in bad[0], bad  # the triple draw, whatever the app says landed
changed = [dict(line("/dem/11/330/99.png"), bytes=b, ts=f"2026-10-27T00:00:{k:02d}Z") for k, b in enumerate([5, 9, 9])]
d, bad = ac.draws_check(view("dem", "png", 10, [5, 5, 5]) + view("contours", "pbf", 5, [5, 5, 5]) + changed)
assert bad == [] and d["dem"]["changed"] == ["dem/11/330/99"] and d["contours"]["limit"] == 3, (d, bad)  # one that drew a tile; its lines come with it
d, bad = ac.draws_check(view("dem", "png", 10, [5] * 5) + changed)
assert len(bad) == 1 and "beside the refresh that drew dem/11/330/99" in bad[0], bad  # a second does not hide behind it
d, bad = ac.draws_check(view("dem", "png", 10, [5, 5, 5]) + view("osm", "pbf", 4, [5, 9]))
assert [b.split(":")[0] for b in bad] == ["dem"], bad  # nor the elevation's behind the vector tiles'
assert ac.draws_check(view("osm", "pbf", 4, [5, 9, 9]))[1] == []  # copies changed: a source ahead, then the source
assert len(ac.draws_check(view("osm", "pbf", 4, [5, 9, 9, 9]))[1]) == 1  # its own refresh and that one, as before T602
d, bad = ac.draws_check(view("dem", "png", 10, [5]) + view("dem", "png", 2, [5]) + [line("/dem/11/330/0.png", status=304)] * 9)
assert bad == [] and d["dem"]["made"] == 12, d  # a tile or two asked for again, and answers without a body, are no redraw
assert ac.refresh_pending({"behind": {"dem": {"inFlight": 0, "waiting": 0}, "refreshing": False}, "coming": {"elevation": False, "vector": False}}, {"picks": {"served": {"waiting": False}}}) == []
assert ac.refresh_pending({"behind": {"dem": {"waiting": 2}}}, None) == ["waiting"] and ac.refresh_pending({}, {}) == []  # an older app
assert ac.refresh_pending({"coming": {"elevation": False, "vector": True}}, {"picks": {"served": {"waiting": True}}}) == ["coming:vector", "served.waiting"]


class Quiet:
    """Answers /online from a list of `coming` (its last one from then on), and notes what was asked."""
    def __init__(self, coming, waiting=()):
        self.coming, self.waiting, self.asked = list(coming), list(waiting), []

    def json(self, path, timeout=0):
        self.asked.append(path)
        if path == "/holdings":
            return {"picks": {"served": {"waiting": self.waiting.pop(0) if self.waiting else False}}}
        return {"coming": {"vector": self.coming.pop(0) if len(self.coming) > 1 else self.coming[0]}}


slept, real_sleep = [], ac.time.sleep
ac.time.sleep = slept.append
try:
    q = Quiet([False])
    assert ac.behind_wait(q) == (0, False) and q.asked == ["/online"] and slept == []  # inside a timed view: one light question
    q = Quiet([False])
    assert ac.behind_wait(q, look_s=2.5) == (0, False) and q.asked == ["/online", "/online", "/holdings"] and slept == [2.5]
    q, slept[:] = Quiet([False, True, False]), []
    assert ac.behind_wait(q, look_s=2.5)[1] is False and slept == [2.5, 0.5, 2.5], slept  # a refresh the look found is this view's
    q, slept[:] = Quiet([False], [True]), []
    assert ac.behind_wait(q, look_s=2.5)[1] is False and slept == [2.5, 0.5, 2.5], slept
finally:
    ac.time.sleep = real_sleep
assert ac.behind_wait(Quiet([True]), max_s=0)[1] is True
asked = [dict(line("/camera?lat=1&lon=2"), method="POST", ts="2026-10-27T00:00:01.000Z", ms=9, route="/camera"),
         dict(line("/dem/11/330/1.png"), ts="2026-10-27T00:00:01.500Z", ms=100), dict(line("/contours/10/1/2.pbf"), ts="2026-10-27T00:00:02.000Z", ms=1500),
         dict(line("/osm/10/1/2.pbf", status=503), ts="2026-10-27T00:00:01.100Z", ms=5), dict(line("/osm/10/1/2.pbf"), ts="2026-10-27T00:00:02.100Z", ms=5)]
again = [dict(ln, ts=str(ln["ts"]).replace("00:00:0", "00:00:1")) for ln in asked[1:]]
assert ac.whole_seconds(asked) == (2.5, "contours/10/1/2") == ac.whole_seconds(asked + again), ac.whole_seconds(asked + again)  # a refresh after it adds nothing
kept = dict(line("/osm/10/1/3.pbf"), ts="2026-10-27T00:00:12.000Z", ms=9)  # on the map from the view before: only the refresh asks for it
assert ac.whole_seconds(asked + again + [kept], {"osm/10/1/3"}) == (2.5, "contours/10/1/2"), ac.whole_seconds(asked + again + [kept], {"osm/10/1/3"})
assert ac.whole_seconds(asked + again + [kept]) == (11.0, "osm/10/1/3")  # never asked for before: a hole until then
assert ac.whole_seconds(asked, {"contours/10/1/2"}) == (2.5, "contours/10/1/2")  # asked for with the view's own, no refresh
assert ac.whole_seconds(asked[1:]) == (None, None) == ac.whole_seconds(asked[:1]) == ac.whole_seconds(None)
assert ac.refreshes_made({}) == ac.refreshes_made(None)
o = {"behind": {"dem": {"refreshes": 1}}, "stalledOsm": {"sourceRefreshes": 2, "lastSourceRefresh": {"at": 5}}}
assert ac.refreshes_made(o) == ac.refreshes_made(json.loads(json.dumps(o)))
assert ac.refreshes_made(o) != ac.refreshes_made({**o, "stalledOsm": {"sourceRefreshes": 2, "lastSourceRefresh": {"at": 9}}})  # changed copies: only the time tells

# T185: the HTTP retries, against a local server whose /cut answers announce 100 bytes and send 10 the first `cuts` times.
class Handler(http.server.BaseHTTPRequestHandler):
    seen = []
    cuts = 0

    def answer(self):
        Handler.seen.append((self.command, self.path))
        cut = self.path.startswith("/cut") and Handler.cuts > 0
        if cut:
            Handler.cuts -= 1
        self.send_response(200)
        self.send_header("Content-Length", "100")
        self.end_headers()
        self.wfile.write(b"x" * (10 if cut else 100))
        self.close_connection = True

    do_GET = do_POST = answer

    def log_message(self, *a):
        pass


def listen(port=0):
    srv = http.server.ThreadingHTTPServer(("127.0.0.1", port), Handler)
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    return srv


def server_on(port):
    s = ac.Server(port, exe="adb-fake", serial="emulator-5999")
    s.token, s.device_port = "t", 41000  # no logcat read: the token is known
    return s


httpd = listen()
try:
    port = httpd.server_address[1]
    s = server_on(port)
    Handler.cuts, Handler.seen = 1, []
    assert s.get("/cut?wait=1") == b"x" * 100 and s.counters["incompleteReadRetries"] == 1 and len(Handler.seen) == 2
    Handler.cuts, Handler.seen = 2, []
    try:
        s.get("/cut")
        raise AssertionError("a GET cut short twice must raise")
    except http.client.IncompleteRead:
        assert len(Handler.seen) == 2, Handler.seen
    Handler.cuts, Handler.seen = 1, []
    try:
        s._open("/cut", "POST")
        raise AssertionError("a POST cut short must raise, not be sent again")
    except http.client.IncompleteRead:
        assert Handler.seen == [("POST", "/cut")], Handler.seen
    assert {k: v for k, v in s.counters.items() if v} == {"incompleteReadRetries": 2}, s.counters
finally:
    httpd.shutdown()
    httpd.server_close()

# The forward gone: nothing listens on the port, so the connection is refused; restore_forward (adb's stand-in) brings
# the listener back, GET /health answers (T394) and the request goes through, counted. With no way to forward, the logcat
# path is taken (fetch_token); a port that stays refused then fails at the end of the wait (T394), not at once.
probe = socket.socket()
probe.bind(("127.0.0.1", 0))
free = probe.getsockname()[1]
probe.close()
s = server_on(free)
started = []


def restore():
    started.append(listen(free))
    return True


s.restore_forward = restore
Handler.cuts, Handler.seen = 0, []
try:
    assert s._open("/screenshot?wait=1", "POST") == b"x" * 100 and s.counters["forwardRestores"] == 1, s.counters
    assert Handler.seen == [("GET", "/health"), ("POST", "/screenshot?wait=1")], Handler.seen
    assert "connection refused; forwarded" in s.events[0] and s.counters["recovered"] == 1, (s.events, s.counters)
finally:
    for h in started:
        h.shutdown()
        h.server_close()
s = server_on(free)
s.restore_forward = lambda **kw: False
s.port_wait_s = 1.0
fetched = []
s.fetch_token = lambda timeout=10.0: fetched.append(timeout) or setattr(s, "token", "t2")
try:
    s.get("/health")
    raise AssertionError("still refused after the logcat path must raise")
except Exception as e:
    assert "did not answer GET /health within 1 s" in str(e) and fetched, (e, fetched)
    assert s.counters["forwardRestores"] == 0 and s.counters["logcatRereads"] == 1 and s.counters["unrecovered"] == 1, s.counters
assert ac.refused(ConnectionRefusedError()) and not ac.refused(ConnectionResetError())

# T394: the forward lost in the middle of a request, in the orders the third closing sweep's second runs showed, against
# a stand-in for adb's host forward on a fixed port. adb drops a device's forwards when the emulator's transport closes
# (adb.log: "emulator-5640: connection terminated: read failed"), and the port answers again about 2 s later.
import time
import urllib.error
import urllib.request


class Forward:
    """A fixed local port that listens (`up`) or not (`down`: a connection is refused). Each request other than /health
    takes the next action of `script`, each /health request the next of `health` ('ok' when empty): 'ok' a whole answer,
    'cut' a body announced as 100 bytes of which 10 arrive, 'drop' the connection closed with no answer (adb's listener
    with no transport behind it); a trailing '!' takes the port down with the action (the transport gone): it stops
    listening before it answers, so whatever the client sends next is refused."""

    def __init__(self):
        p = socket.socket()
        p.bind(("127.0.0.1", 0))
        self.port = p.getsockname()[1]
        p.close()
        self.sock, self.script, self.health, self.seen = None, [], [], []

    def up(self):
        if self.sock is None:
            self.sock = socket.socket()
            if os.name != "nt":
                # T595: the port was used a moment ago (connections this side closed first, in TIME_WAIT): off Windows a
                # second bind then fails with "Address already in use" and the port never comes back. On Windows the
                # bind succeeds as it is, and this option would let two sockets hold one port.
                self.sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
            self.sock.bind(("127.0.0.1", self.port))
            self.sock.listen(8)
            threading.Thread(target=self.serve, args=(self.sock,), daemon=True).start()
        return True

    def down(self):
        sock, self.sock = self.sock, None
        if sock is not None:
            if sys.platform.startswith("linux"):  # close() alone keeps listening while serve() waits in accept()
                sock.shutdown(socket.SHUT_RDWR)
            sock.close()

    def up_after(self, seconds):
        threading.Timer(seconds, self.up).start()
        return True

    def serve(self, sock):
        while True:
            try:
                conn, _ = sock.accept()
            except OSError:
                return
            data = b""
            while b"\r\n\r\n" not in data:
                chunk = conn.recv(4096)
                if not chunk:
                    break
                data += chunk
            method, path = data.split(b" ")[:2] if data.count(b" ") >= 2 else (b"?", b"?")
            method, path = method.decode(), path.decode()
            queue = self.health if path.startswith("/health") else self.script
            action = queue.pop(0) if queue else "ok"
            self.seen.append((method, path.split("?")[0], action))
            gone = action.endswith("!")
            action = action.rstrip("!")
            if gone:
                # Before the answer, not after it: a client that has its answer sends the next request at once, and one
                # that reached a listener about to close was reset, not refused (CI run 51442549348).
                self.down()
            try:
                if action in ("ok", "cut"):
                    conn.sendall(b"HTTP/1.1 200 OK\r\nContent-Length: 100\r\nConnection: close\r\n\r\n" + b"x" * (10 if action == "cut" else 100))
            finally:
                conn.close()
            if gone:
                return

    def requests(self, path):
        return [a for m, p, a in self.seen if p == path]


def forward_server(fwd, wait_s=15.0):
    s = server_on(fwd.port)
    if hasattr(s, "port_wait_s"):
        s.port_wait_s = wait_s
    return s


sends = []
real_urlopen = urllib.request.urlopen


def counting_urlopen(req, *a, **kw):
    sends.append((req.get_method(), req.full_url.split("?")[0].rsplit("/", 1)[-1]) if hasattr(req, "get_method") else ("GET", req))
    return real_urlopen(req, *a, **kw)


# 1. The rerun's order (tour2's background step): the screenshot's body cut short, the next try's connection accepted and
# closed with no answer as the transport closed, the listener gone with it; the logcat read forwards the port again but
# the port answers only 1.5 s later. Recovered: one answer, and the counters and events say what happened.
fwd = Forward()
fwd.up()
fwd.script = ["cut", "drop!"]
s = forward_server(fwd)
logcat = []
s.fetch_token = lambda timeout=10.0: logcat.append(timeout) or setattr(s, "token", "t") or fwd.up_after(4.0)
s.restore_forward = lambda **kw: False  # adb refuses while the transport is away
t0 = time.time()
try:
    body = s.get("/screenshot?wait=15000", timeout=30)
    assert body == b"x" * 100, body
    assert fwd.requests("/screenshot") == ["cut", "drop!", "ok"], fwd.seen
    assert s.counters["incompleteReadRetries"] == 1 and s.counters["logcatRereads"] == 1 and s.counters["resent"] == 1, s.counters
    assert s.counters["recovered"] == 1 and s.counters["unrecovered"] == 0 and 3.0 <= s.counters["portWaitMaxS"] <= 15, s.counters
    assert any("dropped" in e and "logcat" in e and "answered GET /health after" in e for e in s.events), s.events
finally:
    fwd.down()

# 2. The task's order: a body cut short and the port gone with it, so the next try is refused; adb forwards it again but
# the port answers 5 s later (longer than the retries of the code before T394 took, whatever a refusal costs).
fwd = Forward()
fwd.up()
fwd.script = ["cut!"]
s = forward_server(fwd)
restores = []
s.restore_forward = lambda **kw: restores.append(1) or (len(restores) > 1 or fwd.up_after(5.0))
s.fetch_token = lambda timeout=10.0: setattr(s, "token", "t")
try:
    assert s.get("/screenshot?wait=15000", timeout=30) == b"x" * 100
    assert fwd.requests("/screenshot") == ["cut!", "ok"], fwd.seen  # one request answered, sent twice in all
    assert s.counters["forwardRestores"] >= 1 and s.counters["recovered"] == 1 and s.counters["logcatRereads"] == 0, s.counters
    assert 4.0 <= s.counters["portWaitMaxS"] <= 15, s.counters
    assert any("connection refused; forwarded tcp:" in e and "answered GET /health after" in e for e in s.events), s.events
finally:
    fwd.down()

# 3. A POST refused, forwarded again (the port answers /health) and refused again is not sent a third time.
fwd = Forward()
fwd.health = ["ok!"]  # answered, then the forward lost again
s = forward_server(fwd)
scheduled = []
s.restore_forward = lambda **kw: scheduled.append(1) or (len(scheduled) > 1 or fwd.up_after(0.3))  # the port back once
s.fetch_token = lambda timeout=10.0: setattr(s, "token", "t")
sends.clear()
urllib.request.urlopen = counting_urlopen
try:
    s._open("/camera?zoom=9", "POST")
    raise AssertionError("a POST refused twice must raise")
except AssertionError:
    raise
except Exception as e:
    assert ac.refused(e), e
    assert [m for m, p in sends if p == "camera"] == ["POST", "POST"], sends
    assert s.counters["unrecovered"] == 1, s.counters
finally:
    urllib.request.urlopen = real_urlopen
    fwd.down()

# 4. A port that never answers again fails within the bound and says so.
fwd = Forward()
s = forward_server(fwd, wait_s=3.0)
s.restore_forward = lambda **kw: True  # adb says yes, but nothing comes back
s.fetch_token = lambda timeout=10.0: setattr(s, "token", "t")
t0 = time.time()
try:
    s.get("/features")
    raise AssertionError("a port that never answers must raise")
except AssertionError:
    raise
except Exception as e:
    took = time.time() - t0
    assert "did not answer GET /health within 3 s" in str(e), e
    assert took < 3.0 * 3 + 10, took  # the bound per recovery, each poll's refusal (about 2 s on Windows) and the adb stand-ins
    assert s.counters["unrecovered"] == 1 and any("did not answer" in ev for ev in s.events), (s.counters, s.events)

# T224: the tour file's rotation, the forbidden pairs of GET /layout, and the strip's plate against its rectangle.
step = ac.parse_cards("@cards 46.7864,-121.7366;46.8024,-121.7289 scale=2.0 rotation=1")
assert step["rotation"] == "1" and step["scale"] == "2.0", step
assert ac.parse_cards("@cards 1,2;3,4")["rotation"] == "0"
forbidden = [{"a": "M99", "b": "M11"}, {"a": "M41", "b": "M99"}, {"a": "M8", "b": "M99"}, {"a": "M98", "b": "M11"}, {"a": "M41", "b": "M98"}]
assert ac.layout_forbidden(forbidden) == forbidden
assert ac.layout_forbidden([{"a": "M85", "b": "M11"}, {"a": "M59", "b": "M92"}]) == []
assert ac.layout_forbidden(None) == []
assert ac.pair_names([{"a": "M85", "b": "M59", "aName": "navigationCard", "bName": "planningCard"}]) == ["navigationCard x planningCard"]
ras = ac.Raster(60, 40)
ac.fill(ras, 0, 0, 60, 40, (90, 110, 70))
ac.fill(ras, 20, 10, 25, 20, (0xF6, 0xF1, 0xE4))  # the plate: x 20 to 45, y 10 to 30
ac.fill(ras, 28, 16, 8, 8, (0x2B, 0x24, 0x20))  # its text, which the scan must not reach
assert ac.plate_edges(ras, [20, 10, 45, 30], (0xF6, 0xF1, 0xE4)) == [20, 10, 45, 30]
assert ac.plate_edges(ras, [21, 10, 45, 29], (0xF6, 0xF1, 0xE4)) == [20, 10, 45, 30], "the drawn edges, not the rectangle's"
assert ac.plate_edges(ras, [0, 0, 5, 5], (0xF6, 0xF1, 0xE4)) == [None, None, None, None], "no plate near this rectangle"
ac.fill(ras, 17, 18, 3, 2, (0xF6, 0xF1, 0xE4))  # a patch of map the plate's colour beside one line of its left side
assert ac.plate_edges(ras, [20, 10, 45, 30], (0xF6, 0xF1, 0xE4))[0] == 20, "the innermost over the lines"

# T241: --layout-baseline compares GET /layout's rectangles place by place.
base = {"views": [{"label": "summit-z12", "layout": {"rects": {"M1": [800, 66, 1059, 160], "M3": [21, 66, 593, 192]}}},
                  {"label": "gone-z9", "layout": {"error": "timed out"}}],
        "cardsStep": {"steps": [{"scale": "2.0", "rotation": "1", "layout": {"planning": {"rects": {"M59": [10, 300, 900, 1000]}}}}]}}
now = {"views": [{"label": "summit-z12", "layout": {"rects": {"M1": [801, 66, 1059, 161], "M3": [21, 66, 596, 192], "onlineCard": [21, 278, 704, 563]}}}],
       "cardsStep": {"steps": [{"scale": "2.0", "rotation": "1", "layout": {"planning": {"rects": {}}}}]}}
cmp = ac.layout_compare(base, now, 1)
assert (cmp["places"], cmp["compared"], cmp["within"]) == (2, 2, 1), cmp
assert [(d["place"], d["id"], d["maxDiffPx"]) for d in cmp["differs"]] == [("view summit-z12", "M3", 3)], cmp
assert [(d["place"], d["id"]) for d in cmp["onlyNow"]] == [("view summit-z12", "onlineCard")], cmp
assert [(d["place"], d["id"]) for d in cmp["onlyBase"]] == [("cards 2.0/1 planning", "M59")], cmp
assert cmp["placesOnlyBase"] == [] and cmp["placesOnlyNow"] == [], "a view whose read failed is no place"
assert ac.layout_compare(base, now, 3)["differs"] == []

# T251: the puck's look against its age and the gap rule.
assert ac.puck_ok(None), "an app without the puck's state"
assert ac.puck_ok({"mode": "gps", "ageS": 3.0, "staleAfterS": 300.0})
assert ac.puck_ok({"mode": "stale", "ageS": 301.0, "staleAfterS": 300.0})
assert ac.puck_ok({"mode": "gps", "ageS": None, "staleAfterS": 300.0}), "no fix yet"
assert not ac.puck_ok({"mode": "gps", "ageS": 400.0, "staleAfterS": 300.0}), "blue well past the gap rule"
assert not ac.puck_ok({"mode": "stale", "ageS": 20.0, "staleAfterS": 300.0}), "grey before it"
assert ac.puck_ok({"mode": "lost", "ageS": 20.0, "staleAfterS": 300.0}), "the estimate's give-up is grey at any age"
assert not ac.puck_ok({"mode": "blue", "ageS": 1.0, "staleAfterS": 300.0}) and not ac.puck_ok({"error": "timed out"})

# T305: a cut-short adb screencap is asked again; none whole leaves no file; a frame that does not decode leaves the
# cards sheet instead of failing the run (the 2026-11-18 sweep's tour2).
import shutil
import subprocess
import tempfile
tmp = tempfile.mkdtemp()
real_write_place = ac.write_place
try:
    ac.encode_png(ac.Raster(4, 3), os.path.join(tmp, "whole.png"))
    with open(os.path.join(tmp, "whole.png"), "rb") as f:
        WHOLE = f.read()
    assert ac.png_whole(WHOLE) and not ac.png_whole(WHOLE[:-12]) and not ac.png_whole(b"") and not ac.png_whole(b"x" * 40)
    answers = [(0, WHOLE[: len(WHOLE) // 2]), (1, b""), (0, WHOLE)]
    calls, places = [], []

    def fake_run(cmd, **kw):
        code, out = answers[len(calls)]
        calls.append(cmd)
        return subprocess.CompletedProcess(cmd, code, out, b"")

    ac.write_place = lambda path, *a: places.append(path)
    shot = os.path.join(tmp, "t-cards-a.png")
    got = ac.screencap("adb", "emulator-1", shot, run=fake_run, sleep=lambda s: None)
    assert got == shot and len(calls) == 3 and ac.SCREENCAP_STATS["retries"] == 2 and places == [shot], (calls, ac.SCREENCAP_STATS)
    with open(shot, "rb") as f:
        assert f.read() == WHOLE
    assert "cut short" in ac.SCREENCAP_STATS["reasons"][0], ac.SCREENCAP_STATS
    calls.clear()
    answers = [(0, WHOLE[:30])] * 4
    gone = os.path.join(tmp, "t-cards-b.png")
    assert ac.screencap("adb", "emulator-1", gone, run=fake_run, sleep=lambda s: None) is None and not os.path.exists(gone)
    assert ac.SCREENCAP_STATS["failures"] == 1 and ac.SCREENCAP_STATS["retries"] == 5, ac.SCREENCAP_STATS
    cut = os.path.join(tmp, "t-cards-c.png")
    with open(cut, "wb") as f:
        f.write(WHOLE[:-20])
    sheet = ac.cards_sheet([{"scale": 1.0, "rotation": 0, "ok": True, "shots": {"glance": shot, "planning": cut, "none": None}}],
                           os.path.join(tmp, "t-cards-sheet.png"))
    assert sheet and os.path.exists(sheet), sheet
finally:
    ac.write_place = real_write_place
    shutil.rmtree(tmp, ignore_errors=True)

# T490: the cards step's strip check against T485's hide rule. W57 is wave 57's closing sweep record as saved
# (`device/tour1.json` cardsStep steps[0], planning.strip; the same in all eight steps of both tours), which predates
# `moving` in the record: the step plans at rest, and the readout's `moving` was false.
W57 = {"shown": False, "hiddenBecause": "routePlanning", "boundsPx": None, "drawnItems": 3, "droppedItems": [], "placement": None}
assert ac.plan_strip_ok(W57, None) and ac.plan_strip_ok(W57, False)
assert not ac.plan_strip_ok(W57, True)  # moving, the bar must be drawn
for other in ("noRoomBesideChips", "noRoomBelowWarningCard", "off", "notComposed", "noRoom", None):
    assert not ac.plan_strip_ok(dict(W57, hiddenBecause=other), False), other  # hidden for another reason
assert not ac.plan_strip_ok(dict(W57, drawnItems=0), False) and not ac.plan_strip_ok(dict(W57, drawnItems=None), False)
assert not ac.plan_strip_ok(dict(W57, shown=True, hiddenBecause=None), False)  # drawn at rest: the rule did not hold
assert not ac.plan_strip_ok({}, False) and not ac.plan_strip_ok(None, None)
DRAWN = {"shown": True, "hiddenBecause": None, "boundsPx": [20, 2000, 400, 2060], "drawnItems": 2}
assert ac.plan_strip_ok(DRAWN, True) and not ac.plan_strip_ok(dict(DRAWN, clearOfBottomPanels=False), True)
assert not ac.plan_strip_ok(dict(DRAWN, drawnItems=0), True)
assert "planElevationAsRule" not in ac.UPRIGHT_ONLY and "planElevationShown" not in ac.UPRIGHT_ONLY

# T554: just after a style reload GET /features counts 0 of a layer that is drawn again within a second (or answers `ready:
# false`): read again, not taken as nothing drawn; a layer that never comes still reads 0.
class FeatureServer:
    def __init__(self, *answers):
        self.answers = list(answers)

    def json(self, path, **kw):
        assert path == "/features", path
        return self.answers.pop(0) if len(self.answers) > 1 else self.answers[0]


n, seen = ac.features_drawn(FeatureServer({"ready": False}, {"ready": True, "layers": {"water": 0}}, {"ready": True, "layers": {"water": 4}}), ("water",))
assert n == {"water": 4} and seen["notReadyAnswers"] == 1, (n, seen)
n, seen = ac.features_drawn(FeatureServer({"ready": True, "layers": {"water": 0, "roads": 9}}), ("water",), max_s=0.6)
assert n == {"water": 0} and seen["notReadyAnswers"] == 0 and seen["waitedS"] >= 0.6, (n, seen)

# T557: a tour that cannot go on (the app crashed, the emulator is gone) still writes its <stem>.json, not ok, with the reason
# there and on the view it was at; before, the TimeoutExpired or LaunchCrash ended in a traceback with no report.
class _Srv:
    counters, events = {"unrecovered": 1}, ["12:00:00 GET /stats: connection refused"]


_views = [ac.parse_view("8/46.85/-121.72:one"), ac.parse_view("9/46.85/-121.72:two"), ac.parse_view("10/46.85/-121.72:three")]
_kept = ac.tour
with tempfile.TemporaryDirectory() as _tmp:
    _stem = os.path.join(_tmp, "tour")
    for _e, _done in ((ac.android_debug.DeviceSilent("emulator-5604 did not answer adb logcat within 60 s"), 1),
                      (ac.subprocess.TimeoutExpired(["adb", "shell", "pidof"], 30), 3)):
        def _tour(state):
            state.update(stem=_stem, summary={"port": 1}, server=_Srv(), planned=_views,
                         reports=[{"label": v["label"], "ok": True, "failed": []} for v in _views[:_done]])
            raise _e
        ac.tour = _tour
        try:
            with contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()):
                _code = ac.main()
        finally:
            ac.tour = _kept
        with open(_stem + ".json", encoding="utf-8") as _f:
            _j = json.load(_f)
        assert _code == 1 and _j["ok"] is False and _j["error"] == f"the tour stopped: {_e}", _j
        assert (_j["viewsOk"], _j["viewsTotal"], len(_j["views"])) == (_done, 3, min(_done + 1, 3)), _j
        assert _done == 3 or (_j["views"][-1]["label"] == "two" and str(_e) in _j["views"][-1]["failed"][0]), _j
    ac.tour = lambda state: (_ for _ in ()).throw(RuntimeError("before any report"))
    try:
        ac.main()
        raise AssertionError("an error with no summary was swallowed")
    except RuntimeError as _e:
        assert "before any report" in str(_e)
    finally:
        ac.tour = _kept
# end T557

# T595: what the cards step puts back. A phone's own numbers; a setting it had never set is unset again, not set to a value;
# a read that failed (no text, or adb's own words) is never written, the normal value is. An emulator: the normal ones.
_sent = []
_kept = ac.adb
ac.adb = lambda exe, serial, *args, **kw: _sent.append(args[-1]) or (0, "")
try:
    for _serial, _before, _density, _want in (
            ("a-phone", {"font_scale": "1.3\n", "user_rotation": "1\n", "accelerometer_rotation": "0\n"}, "540",
             ["settings put system font_scale 1.3", "settings put system user_rotation 1", "settings put system accelerometer_rotation 0", "wm density 540"]),
            ("a-phone", {"font_scale": "null\n", "user_rotation": "null\n", "accelerometer_rotation": "null\n"}, None,
             ["settings delete system font_scale", "settings delete system user_rotation", "settings delete system accelerometer_rotation"]),
            ("a-phone", {"font_scale": "", "user_rotation": "error: device offline", "accelerometer_rotation": "adb: device 'x' not found\n"}, "offline",
             ["settings put system font_scale 1.0", "settings put system user_rotation 0", "settings put system accelerometer_rotation 1", "wm density reset"]),
            ("emulator-5999", {"font_scale": "2.0", "user_rotation": "null", "accelerometer_rotation": "0"}, "540",
             ["settings put system font_scale 1.0", "settings put system user_rotation 0", "settings put system accelerometer_rotation 1", "wm density reset"])):
        _sent.clear()
        ac.restore_screen("adb", _serial, _before, _density)
        assert _sent == _want, (_serial, _sent)
finally:
    ac.adb = _kept
# end T595


# T583a: the offline step's store and its second clear, against a stand-in for the phone. A tile fetched behind the overview lands
# after the first clear (late), and the wide view over it then reads "viewed earlier" unless it is cleared again, offline.
class _OfflinePhone:
    def __init__(self, folder="no_backup/tiles", late="s/osm@v/5/16/11.pbf", written=None):
        self.folder, self.late, self.written = folder, late, written
        self.files, self.said, self.lines, self.air, self.cam = {"s/osm@v/14/1/1.pbf"}, [], [], False, None

    def adb(self, exe, serial, *args, timeout=0, **kw):
        assert args[:3] == ("shell", "run-as", ac.PACKAGE), args
        if f"cd {self.folder} " not in args[-1]:
            return 1, ""
        return 0, "".join(f"./{f}\n" for f in sorted(self.files))

    def airplane(self, exe, serial, on):
        self.air = on
        self.said.append("airplane on" if on else "airplane off")
        return True

    def json(self, path, method="GET", **kw):
        if path == "/online/cache/clear":
            self.said.append("clear")
            self.files.clear()
            return {"deleted": 1}
        if path.startswith("/camera"):
            self.cam = path.split("zoom=")[1].split("&")[0]
            self.said.append(f"camera z{self.cam}")
            if self.cam == "9":
                self.files |= {"s/osm@v/9/265/182.pbf", self.late}
            if self.cam == "14":
                self.lines.append({"route": "osm", "path": "/osm/14/8508/5838.pbf", "status": 200, "widerZoom": 9})
                if self.written:
                    self.files.add(self.written)
            return {}
        if path == "/features":
            return {"layers": {next(iter(ac.ROAD_LAYERS)): 3}}
        if path == "/online":
            return {"chip": {"source": "viewed earlier" if self.late in self.files else "from the world overview"}}
        return {"lines": self.lines}

    def get(self, path, **kw):
        return b"png"


def _offline(phone):
    def world(server, wait_ms, shot):
        server.json("/camera?lat=48&lon=9&zoom=5", method="POST")
        chip = server.json("/online")["chip"]["source"]
        return {"ok": chip == "from the world overview", "chip": chip}
    want = f"9/{int(ac.lon_to_x(6.865, 9))}/{int(ac.lat_to_y(45.865, 9))}"
    stand = {"adb": phone.adb, "airplane": phone.airplane, "loopback_quiet": lambda s, w: True, "request_log_total": lambda s: len(phone.lines),
             "online_tiles_fetched": lambda s, base, z, w, t=None: {want}, "place_server": lambda *a: None, "world_views": world}
    kept = {k: getattr(ac, k) for k in stand}
    slept = ac.time.sleep
    try:
        for k, v in stand.items():
            setattr(ac, k, v)
        ac.time.sleep = lambda s: None
        view = lambda z: {"view": f"{z}/45.865/6.865", "z": str(z), "lat": 45.865, "lon": 6.865}
        with tempfile.TemporaryDirectory() as d:
            return ac.offline_attempt(phone, "adb", "x", {"online": view(9), "offline": view(14)}, 1, 1, os.path.join(d, "a.png"))
    finally:
        ac.time.sleep = slept
        for k, v in kept.items():
            setattr(ac, k, v)


_p = _OfflinePhone()
_r = _offline(_p)
assert _r["world"]["chip"] == "from the world overview" and _r["ok"], _r
assert _p.said == ["airplane off", "clear", "camera z9", "airplane on", "camera z14", "clear", "camera z5", "airplane off"], _p.said
assert _r["cacheWritesOffline"]["files"] == 0, _r
_r = _offline(_OfflinePhone(written="s/osm@v/14/8508/5838.pbf"))
assert _r["failed"] == ["cutTilesCached"], _r
_r = _offline(_OfflinePhone(folder="somewhere/else"))
assert _r["failed"] == ["onlineStoreNotRead"], _r
# end T583a

print("test_android_check: ok")
