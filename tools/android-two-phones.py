"""T586: map areas from another phone, on two emulators.

Phone A downloads an area over Longmire (public, Mount Rainier) from the PC's server and opens its Share screen. Phone B, with no map source
of its own, gets the area from A, is stopped once by its user and cut off once by the line, and then, with A no longer sharing and the network
off, draws it, plans a hike on it and finds a place in it. Then B asks as an older app does. One JSON object; the frames beside it: view them.

    python -I tools/android-two-phones.py --a emulator-5660:8710 --b emulator-5662:8712 --server http://10.0.2.2:8765 --out out/two-phones
    ... --old-apk <a published app's APK>    # that app on B asks A and is asked by A (its screens by taps); may be given more than once

Both emulators run this branch's debug app (`tools/android-emu.ps1 -NoPush`: no map file on either); the host port of each is the forward to its debug server. B is told A's
address as the PC's forward to A's share port (`--link`); with its Share screen open it finds A on the emulators' shared Wi-Fi by itself and goes on
there. The transfer is cut at the first address and goes on at the second. As `verify-task.ps1 -Scenario`: A is
VERIFY_SERIAL and VERIFY_PORT, B is TWO_PHONES_B (`<serial>:<port>`), the output VERIFY_OUT. Emulators only: the areas on both are removed.
"""
import argparse
import importlib.util
import json
import os
import re
import sys
import time
import urllib.parse

HERE = os.path.dirname(os.path.abspath(__file__))


def _load(name, file):
    spec = importlib.util.spec_from_file_location(name, os.path.join(HERE, file))
    m = importlib.util.module_from_spec(spec)
    sys.modules[name] = m
    spec.loader.exec_module(m)
    return m


fx = _load("two_maps_fixture", "two-maps-fixture.py")
ui = _load("android_firstrun", "android-firstrun.py")

LONGMIRE = (46.7500, -121.8120)
UPHILL = (46.7672, -121.7926)  # by the Wonderland Trail, inside the area
RADIUS_M = 5000
NAME = "T586 Longmire"
UPDATE_HERE = "Update Dystopo on this phone to get maps from the other one"
UPDATE_THERE = "Update Dystopo on that phone to get maps from this one"
UPDATE_OTHER = "Update Dystopo on the other phone to get maps from it"
OVER = ("done", "stopped", "cancelled", "failed")
RELEASE = "io.github.jasondorjeshort.dystopo"


def phone_of(text):
    m = re.fullmatch(r"(emulator-\d+):(\d+)", text or "")
    if not m:
        raise ValueError(f"a phone is <emulator serial>:<host port>, not {text!r}")
    return m.group(1), int(m.group(2))


class Phone:
    def __init__(self, serial, port, out):
        self.dev, self.taps = fx.Device(serial, port), ui.Device(serial, out)
        self.out = out

    def ask(self, path, method="GET", timeout=60):
        st, j, err = self.dev.call(path, method, timeout)
        if err or j is None:
            raise RuntimeError(f"{self.dev.serial} {method} {path.split('?')[0]}: {err or 'no answer'} {json.dumps(j)[:300] if j else ''}".strip())
        return j

    def areas(self):
        return [r for r in self.ask("/areas").get("areas") or [] if not r.get("pack")]

    def clear(self):
        for r in self.areas():
            self.dev.call(f"/areas/{r['id']}", "DELETE", 300)
        until("the areas gone", lambda: not self.areas(), 120)

    def frame(self, name):
        path = os.path.join(self.out, name + ".png")
        with open(path, "wb") as fh:
            fh.write(self.taps.capture())
        return path.replace("\\", "/")

    def scroll(self, rows):
        """The Share screen at its top, or (rows) at the phones whose maps this one uses."""
        for _ in range(3):
            self.taps.shell("input", "swipe", "540", "900", "540", "2000", "200")
        if rows:
            self.taps.shell("input", "swipe", "540", "1900", "540", "900", "800")
        time.sleep(1)

    def rows(self, what):
        self.scroll(True)
        return self.frame(what)

    def says(self, text, timeout=20):
        return bool(self.taps.wait_for(re.escape(text), timeout)[0])


def until(what, read, timeout, poll=0.5):
    t0 = time.time()
    while True:
        v = read()
        if v:
            return v
        if time.time() - t0 >= timeout:
            raise RuntimeError(f"{what}: not within {timeout:g} s")
        time.sleep(poll)


def attach(p, server):
    try:
        p.dev.connect()
    except RuntimeError:
        p.dev.restart()
    files = p.taps.shell("run-as", fx.PACKAGE, "ls", "files/packs") or ""
    if ".pmtiles" in files:  # B would draw from it, and A would not download what it holds
        raise RuntimeError(f"{p.dev.serial} has a map file ({' '.join(files.split())}): boot it with android-emu.ps1 -NoPush")
    net = fx.network(p.dev, True)
    if not net["ok"]:
        raise RuntimeError(f"{p.dev.serial}: the network is not up: {net}")
    # Some boots never get their Wi-Fi (docs/findings/2026-10-10-emulator-share-direct-connect.md): such a phone finds no other.
    until(f"{p.dev.serial}'s Wi-Fi (without it a phone finds no other: boot it again)", lambda: "inet " in (p.taps.shell("ip", "-4", "addr", "show", "wlan0") or ""), 60, 2)
    p.ask("/firstrun/direct?on=0", "POST")
    p.ask("/settings?server=" + urllib.parse.quote(server, safe=""), "POST")
    p.ask("/share/stop", "POST")
    p.clear()


class Link:
    """The way from B to A through the PC: B says 10.0.2.2:<port>, the PC forwards it to A's share port."""

    def __init__(self, a, port):
        self.a, self.port, self.addr = a, port, f"10.0.2.2:{port}"

    def up(self):
        to = self.a.ask("/share/status").get("port")
        code, out = self.a.dev.adb("forward", f"tcp:{self.port}", f"tcp:{to}", timeout=30)
        if code:
            raise RuntimeError(f"the forward to the share port: {out.strip()}")

    def down(self):
        self.a.dev.adb("forward", "--remove", f"tcp:{self.port}", timeout=30)


def share(a, link):
    a.ask("/share/start", "POST")
    s = until("the share port", lambda: (lambda s: s if s.get("port") and s.get("code") else None)(a.ask("/share/status")), 30)
    link.up()
    return s["code"]


def transfer(b):
    t = b.ask("/share/peers").get("transfers") or []
    return t[-1] if t else {}


def passing(a, b, link, r):
    """The area from A to B: a stop by the user, a cut of the line, the end."""
    code = share(a, link)
    peer = b.ask(f"/share/peers/add?addr={link.addr}&code={code}", "POST")
    r["offered"] = peer.get("areas")
    b.ask("/share/start", "POST")
    r["frames"].append(b.rows("b-offer"))
    r["namesNothing"] = NAME not in json.dumps(peer) and "Longmire" not in json.dumps(peer)
    rows = peer.get("areas") or []
    if len(rows) != 1:
        raise RuntimeError(f"A offers {len(rows)} areas, not 1")
    get = f"/share/peers/area?peer={urllib.parse.quote(peer['device'])}&id={rows[0]['id']}"  # by the phone: its address changes

    b.ask(get, "POST")
    until("the first blocks", lambda: (transfer(b).get("written") or 0) >= 3 or transfer(b).get("state") in OVER, 120, 0.05)
    b.ask(get, "DELETE")
    r["stopped"] = until("the stop", lambda: (lambda t: t if t.get("state") in OVER else None)(transfer(b)), 60)
    r["frames"].append(b.rows("b-stopped"))

    # Again, at the PC's address, with no Share screen open. The way there is cut; the open screen then finds A at its own address.
    b.ask("/share/stop", "POST")
    b.ask(f"/share/peers/add?addr={link.addr}&code={code}", "POST")
    b.ask(get, "POST")
    had = r["stopped"].get("written") or 0
    until("more blocks", lambda: (transfer(b).get("written") or 0) >= 3 or transfer(b).get("state") in OVER, 120, 0.05)
    link.down()
    r["cut"] = until("the wait for the other phone", lambda: (lambda t: t if t.get("state") in ("waiting",) + OVER else None)(transfer(b)), 60, 0.1)
    time.sleep(6)
    b.ask("/share/start", "POST")
    r["frames"].append(b.rows("b-waiting"))
    end = r["end"] = until("the transfer's end", lambda: (lambda t: t if t.get("state") in OVER else None)(transfer(b)), 600)
    r["frames"] += [b.rows("b-done"), a.frame("a-serving")]
    r["moved"] = [r["cut"].get("peer"), end.get("peer")]
    r["serving"] = a.ask("/share/status").get("serving")
    bad = []
    if r["stopped"].get("state") != "cancelled":
        bad.append(f"the stopped transfer is {r['stopped'].get('state')}")
    if (end.get("held") or 0) < had:
        bad.append(f"the second Get found {end.get('held')} blocks here, not the first one's {had}")
    if r["cut"].get("state") != "waiting":
        bad.append(f"the cut transfer was {r['cut'].get('state')}, not waiting")
    if end.get("state") != "done" or not end.get("whole") or end.get("bad") or end.get("missing") or not end.get("cuts"):
        bad.append(f"the transfer ended {json.dumps({k: end.get(k) for k in ('state', 'whole', 'bad', 'missing', 'cuts', 'error')})}")
    if r["moved"][0] == r["moved"][1]:
        bad.append(f"the transfer went on at the same address, {r['moved'][0]}: following a phone to another one was not seen")
    if not r["namesNothing"]:
        bad.append("the list named the area")
    return bad


def older_ask(a, b, link, r):
    """What an app from before the blocks gets, asked by this one."""
    ask = lambda path: b.ask(f"/share/peers/ask?path={urllib.parse.quote(path, safe='')}")
    r["olderAsk"] = {p: ask(p) for p in ("/peer/areas", "/peer/catalog")}
    r["olderSaidHere"] = a.says(UPDATE_THERE)
    r["frames"].append(a.frame("a-older-asked"))
    bad = []
    rows = json.loads(r["olderAsk"]["/peer/areas"]["text"] or "{}").get("areas") or []
    if [x.get("name") for x in rows] != [UPDATE_HERE]:
        bad.append(f"an older app's list is {rows}")
    if not r["olderSaidHere"]:
        bad.append("the sharing phone's screen does not say that the other app is older")
    return bad


def using(a, b, link, r):
    """B alone with what it got."""
    a.ask("/share/stop", "POST")
    link.down()
    b.ask("/share/stop", "POST")
    net = fx.network(b.dev, False)
    if not net["ok"]:
        raise RuntimeError(f"B's network is not off: {net}")
    b.dev.restart()  # nothing kept in memory from A
    bad = []
    try:
        rec = next((x for x in b.areas() if x.get("name") == NAME), None)
        r["record"] = rec and {k: rec.get(k) for k in ("name", "state", "error", "bytes", "source")}
        if rec and (rec.get("source") or "").startswith("peer:"):
            bad.append("A is named as the area's own map source on B")
        if rec and abs((rec.get("bytes") or 0) - r["end"]["totalBytes"]) > 0.02 * r["end"]["totalBytes"]:
            bad.append(f"the area on B counts {rec.get('bytes')} bytes, {r['end']['totalBytes']} came")
        h = b.ask(f"/holdings?z=14&lat={LONGMIRE[0]}&lon={LONGMIRE[1]}")
        r["serves"] = {k: [(h.get(k) or {}).get("serves"), ((h.get(k) or {}).get("pick") or {}).get("copy")] for k in ("vector", "dem")}
        for z in (15, 13):
            b.ask(f"/camera?lat={LONGMIRE[0]}&lon={LONGMIRE[1]}&zoom={z}", "POST")
            until("the map drawn", lambda: (b.ask("/health").get("map") or {}).get("idle"), 90)
            time.sleep(2)
            r["frames"].append(b.frame(f"b-map-z{z}"))
        j = b.ask(f"/route?from={LONGMIRE[0]},{LONGMIRE[1]}&to={UPHILL[0]},{UPHILL[1]}&mode=hike&wait=300000", "POST", 330)
        r["hikeM"] = (j.get("route") or {}).get("distanceM")
        time.sleep(2)
        r["frames"].append(b.frame("b-hike"))
        hits = until("a place found", lambda: (b.dev.call(f"/search?q=Longmire&lat={LONGMIRE[0]}&lon={LONGMIRE[1]}", "GET", 60)[1] or {}).get("hits"), 120, 2.0)
        r["found"] = [x.get("name") for x in hits][:3]
        b.ask("/route/clear", "POST")
        b.ask("/areas/ui?open=1", "POST")
        time.sleep(2)
        r["frames"].append(b.frame("b-offline-maps"))
        b.ask("/areas/ui?open=0", "POST")
    finally:
        fx.network(b.dev, True)
    if not rec or rec.get("state") != "done":
        bad.append(f"the area's record on B: {r['record']}")
    if not r.get("hikeM") or not 1500 < r["hikeM"] < 8000:
        bad.append(f"the hike is {r.get('hikeM')} m")
    if any(not v[1] for v in r["serves"].values()):
        bad.append(f"no copy serves the place: {r['serves']}")
    return bad


def of_files(p):
    """What the block store has of opened files: {owner layer: files}."""
    return {f"{g['owner']} {g['layer']}": g.get("files") for g in p.ask("/blocks").get("sets") or [] if g.get("origin") == "file"}


def opened(a, b, link, r, files):
    """T585: both phones open the same map file, whose area is not the other phone's to have; on B it lies where the area arrives again."""
    out = r["opened"] = {}
    bad = []
    for key, p in (("a", a), ("b", b)):
        folder = f"/sdcard/Android/data/{fx.PACKAGE}/files/two-phones"
        p.dev.shell(f"mkdir -p {folder}")
        names = []
        for f in files:
            code, said = p.dev.adb("push", f, f"{folder}/{os.path.basename(f)}", timeout=120)
            if code:
                raise RuntimeError(f"push: {said.strip()[-300:]}")
            names.append(f"two-phones/{os.path.basename(f)}")
        p.ask("/packs/import?" + urllib.parse.urlencode({"dem": names[0], "osm": names[1], "name": "T586-opened"}), "POST", 180)

        def unpacked():
            l = p.ask("/areas/files").get("areas") or []
            return l if l and all(x.get("first") for y in l for x in y["archives"]) else None
        until("the file unpacked", unpacked, 300, 2.0)
        p.dev.shell(f"rm -r {folder}")
        out[key] = of_files(p)
    b.clear()
    until("the first copy of the area gone", lambda: not any(g.get("origin") == "peer" for g in b.ask("/blocks").get("sets") or []), 120)
    out["afterRemove"] = of_files(b)
    code = share(a, link)
    peer = b.ask(f"/share/peers/add?addr={link.addr}&code={code}", "POST")
    rows = peer.get("areas") or []
    out["offered"] = len(rows)
    b.ask(f"/share/peers/area?peer={urllib.parse.quote(peer['device'])}&id={rows[0]['id']}", "POST")
    end = until("the second transfer's end", lambda: (lambda t: t if t.get("state") in OVER else None)(transfer(b)), 600)
    out["end"] = {k: end.get(k) for k in ("state", "whole", "blocks", "written", "held", "bad", "missing", "error")}
    out["after"] = of_files(b)
    out["records"] = [{k: x.get(k) for k in ("name", "state", "pack", "source", "error")} for x in b.ask("/areas").get("areas") or []]
    b.ask("/areas/ui?open=1", "POST")
    time.sleep(3)
    r["frames"].append(b.frame("b-beside-a-file"))
    b.ask("/areas/ui?open=0", "POST")
    if not out["b"] or not out["a"]:
        bad.append("an opened file has no blocks")
    if out["offered"] != 1:
        bad.append(f"A offers {out['offered']} areas, not the downloaded one alone")
    if not out["b"] == out["afterRemove"] == out["after"]:
        bad.append(f"the opened file's blocks on B changed: {out['b']}, {out['afterRemove']}, {out['after']}")
    if end.get("state") != "done" or not end.get("whole") or not end.get("written") or end.get("bad") or end.get("missing"):
        bad.append(f"beside an opened file the transfer ended {out['end']}")
    return bad


def older_app(a, b, link, apk):
    """A published app on B beside the debug one, by taps: it asks A, and A asks it."""
    name = re.sub(r"[^a-z0-9.]+", "-", os.path.basename(apk).lower()).removesuffix(".apk")
    o, bad = {"apk": name, "frames": []}, []
    t, names = b.taps, fx.ad.NamesOff(b.dev.exe, b.dev.serial)
    b.dev.shell(f"am force-stop {fx.PACKAGE}")
    names.off()  # a published app asks the public map's host by itself
    try:
        t.adb("uninstall", RELEASE, check_ok=False)
        if "Success" not in t.adb("install", apk, timeout=300):
            raise RuntimeError(f"{name} was not installed")
        code = share(a, link)
        t.adb("logcat", "-c")
        t.shell("am", "start", "-n", fx.ad.activity(RELEASE))
        n, _ = t.wait_for(r"^(While using the app|Only this time|Allow)$", 30)
        if n:
            t.tap(n)
        t.shell("am", "start", "-n", fx.ad.activity(RELEASE), "-a", "android.intent.action.VIEW", "-d", f"'dystopo://share?addr={link.addr}&code={code}'")

        def see(pattern, swipes=6):
            for i in range(swipes + 1):
                n, nodes = t.wait_for(pattern, 4)
                if n and n["bounds"] and n["bounds"][3] < 2100:  # clear of the buttons at the screen's end
                    return n
                t.shell("input", "swipe", "540", "1700", "540", "1100", "500")
            raise RuntimeError(f"{name} does not show {pattern!r} (texts: {t.texts(nodes)[:40]})")

        def frame(what):
            o["frames"].append(b.frame(f"{name}-{what}"))

        t.wait_for(r"^Close$", 30)
        frame("share-screen")
        own = " ".join(t.texts())
        t.tap(see(r"^Use its maps$"))
        see("^" + re.escape(UPDATE_HERE), 8)
        frame("asks-new")
        o["sees"] = [x for x in t.texts() if "Dystopo" in x or "map" in x.lower()]
        nodes = t.nodes()
        row = t.find("^" + re.escape(UPDATE_HERE), nodes)
        gets = [x for x in nodes if x["text"] == "Get" and x["bounds"] and abs(x["bounds"][1] - row["bounds"][1]) < 200]
        if gets:
            t.tap(gets[0])
            time.sleep(3)
            frame("tapped-get")
            o["afterGet"] = [x for x in t.texts() if "area" in x.lower() or "Update" in x or "HTTP" in x]
        a.scroll(False)
        o["newSays"] = a.says(UPDATE_THERE)
        o["frames"].append(a.frame(f"new-asked-by-{name}"))

        # The other way round: the older app shares, the new one asks.
        link.down()
        a.ask("/share/stop", "POST")
        m = re.search(r"\b([0-9A-Z]{4})[ -]?([0-9A-Z]{4})[ -]?([0-9A-Z]{4})[ -]?([0-9A-Z]{4})\b", own)
        if not m:
            raise RuntimeError(f"no code on {name}'s Share screen: {own[:400]}")
        t.adb("forward", f"tcp:{link.port}", "tcp:8841")
        peer = a.ask(f"/share/peers/add?addr={link.addr}&code={''.join(m.groups())}", "POST")
        o["newAsks"] = {k: peer.get(k) for k in ("state", "older", "areas", "error")}
        a.ask("/share/start", "POST")
        o["newShows"] = a.says(UPDATE_OTHER, 4)
        for _ in range(5):
            if o["newShows"]:
                break
            a.taps.shell("input", "swipe", "540", "1700", "540", "900", "300")
            o["newShows"] = a.says(UPDATE_OTHER, 4)
        o["frames"].append(a.frame(f"new-asks-{name}"))
        crash = t.adb("logcat", "-d", "-b", "crash", check_ok=False)
        o["crashed"] = "FATAL" in crash or not fx.ad.app_pid(b.dev.exe, b.dev.serial, RELEASE)
        if o["crashed"]:
            bad.append(f"{name} crashed: {crash[-400:]}")
        if not o["newSays"]:
            bad.append(f"the new app's screen does not say that {name} is older")
        if peer.get("older") is not True or not o["newShows"]:
            bad.append(f"the new app does not say that {name} is older when it asks it")
    except Exception as e:
        bad.append(f"{type(e).__name__}: {e}"[:600])
        o["frames"].append(b.frame(f"{name}-failed"))
    finally:
        t.adb("forward", "--remove", f"tcp:{link.port}", check_ok=False)
        t.adb("uninstall", RELEASE, check_ok=False)
        names.back()
    return o, bad


def main(argv=None):
    env = os.environ
    ap = argparse.ArgumentParser(description="T586: map areas from one emulator to another")
    ap.add_argument("--a", default=f"{env.get('VERIFY_SERIAL', '')}:{env.get('VERIFY_PORT', '')}", help="the sharing phone, <serial>:<host port>")
    ap.add_argument("--b", default=env.get("TWO_PHONES_B", ""), help="the receiving phone, <serial>:<host port>")
    ap.add_argument("--server", default="http://10.0.2.2:8765", help="the server A downloads from, as the phone names it")
    ap.add_argument("--link", type=int, default=0, help="the host port of the way between them (default: A's port + 1)")
    ap.add_argument("--out", default=env.get("VERIFY_OUT") or os.path.join("out", "two-phones"))
    ap.add_argument("--old-apk", action="append", default=[], help="a published app's APK, to ask A and be asked by it; may be given more than once")
    ap.add_argument("--open-dem", help="an elevation file over Longmire (rainier-dem-small.pmtiles) both phones open, with --open-osm (rainier-outdoors.pmtiles)")
    ap.add_argument("--open-osm")
    ap.add_argument("--only-older", action="store_true", help="the --old-apk part alone")
    ap.add_argument("--keep-area", action="store_true", help="A's area of an earlier run is used again")
    args = ap.parse_args(argv)
    try:
        (sa, pa), (sb, pb) = phone_of(args.a), phone_of(args.b)
        if sa == sb:
            raise ValueError("two phones, not one")
        if not re.fullmatch(r"http://10\.0\.2\.2:\d+", args.server):
            raise ValueError(f"--server must be the PC's own, http://10.0.2.2:<port>, not {args.server!r}")
        if bool(args.open_dem) != bool(args.open_osm) or args.open_dem and not (os.path.isfile(args.open_dem) and os.path.isfile(args.open_osm)):
            raise ValueError("--open-dem and --open-osm: two files that are there")
        for apk in args.old_apk:
            if not os.path.isfile(apk):
                raise ValueError(f"--old-apk: no file {apk!r}")
    except ValueError as e:
        ap.error(str(e))
    os.makedirs(args.out, exist_ok=True)
    r = {"schema": 1, "part": "two-phones", "frames": [], "problems": []}
    a, b = Phone(sa, pa, args.out), Phone(sb, pb, args.out)
    link = Link(a, args.link or pa + 1)
    try:
        if args.keep_area:
            a.dev.connect()
        else:
            attach(a, args.server)
        attach(b, "")
        if not any(x.get("name") == NAME and x.get("state") == "done" for x in a.areas()):
            q = f"around={LONGMIRE[0]},{LONGMIRE[1]}&radiusM={RADIUS_M}&detail=full&name={urllib.parse.quote(NAME)}"
            a.ask(f"/areas/download?{q}", "POST", 120)
            until("A's download", lambda: any(x.get("name") == NAME and x.get("state") == "done" for x in a.areas()), 900, 2.0)
        if not args.only_older:
            r["problems"] += passing(a, b, link, r)
            r["problems"] += older_ask(a, b, link, r)
            r["problems"] += using(a, b, link, r)
            if args.open_dem:
                r["problems"] += opened(a, b, link, r, [args.open_dem, args.open_osm])
        for apk in args.old_apk:
            o, bad = older_app(a, b, link, apk)
            r.setdefault("olderApps", []).append(o)
            r["problems"] += bad
    except Exception as e:
        r["error"] = f"{type(e).__name__}: {e}"[:600]
    finally:
        for step in (link.down, lambda: a.dev.call("/share/stop", "POST"), lambda: b.dev.call("/share/stop", "POST")):
            try:
                step()
            except Exception:
                pass
    r["ok"] = not r.get("error") and not r["problems"]
    with open(os.path.join(args.out, "two-phones.json"), "w", encoding="utf-8", newline="\n") as fh:
        json.dump(r, fh, indent=1)
    print(json.dumps(r))
    return 0 if r["ok"] else 1


if __name__ == "__main__":
    sys.exit(main())
