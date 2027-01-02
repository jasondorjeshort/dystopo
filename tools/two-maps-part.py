"""T339: the sweep's part `two-maps`: what the phone says about its maps at four places, the network off and on.

On the two-maps fixture (tools/two-maps-fixture.py: a wide coarse map of Rainier and a fine one inside it) this reads, at
each of the fixture's four places (inside both, inside the wide one only, outside both, near the fine one's edge) and with
the network off and then on, what the phone answers:
- the map at the place (`POST /camera?lat=&lon=&zoom=`, then the settle): `GET /firstrun` (the no-map rule's inputs and its
  message), `GET /online` (the status chip and the Download button's rule, `offerDownload`), `GET /areas/rows` (the Offline
  maps list), `GET /packs` and `GET /debug/startup` (the maps open, the start trace's count of maps);
- "Sky from here" at the place (`POST /horizon/ui?lat=&lon=`): `GET /horizon` at once and with `?wait=`;
- the Panorama from there (`POST /horizon/switch?to=panorama`): `GET /panorama` at once and with `?wait=`;
and writes one JSON table of eight rows (`--out`, default out/two-maps/table.json) with every answer in full beside it
(`<out folder>/raw/<row>-<read>.json`). Each row's `summary` is the few fields the family's reports turn on.
T352 adds `t352`, a row inside both maps with the network off after the eight: the fine map removed and opened again while the
Panorama is open (`t352_rows`, whose docstring says what it pins).
T589: a map is an area made of a file (its map's name then ends in " (file)"), and there is no switch and no first map any more:
where a collector needs a map gone, its area is removed and its file opened again (`map_out`, `map_in`).

T591: every step waits for the state it needs, with a limit (the table's `waits`; its block, below).

It fails only on a row it could not read (a route that did not answer, or answered an error): the rows are the reports'
evidence, not a verdict. Each task that fixes a row (T340 to T343) adds its own assertion in a block at the end of this file.

State it pins, so a row does not depend on what ran before it:
- the maps: the fixture's install takes the phone's own maps and areas aside (device_maps.Aside) and its restore puts them back, so only
  the pair is open;
- the online tile cache is emptied first (`POST /online/cache/clear`), and the direct sources' block cache (`cache/sources/`,
  with the app stopped): an earlier part's cached tiles or blocks would answer offline;
- each network phase starts with a cold start of the app, so a horizon or a Panorama place kept from the phase before
  (the views keep them, `horizonsKept`, `kept`) is not this phase's; the network-off phase runs first, on the empty cache;
- the clock: the table leaves out the Sun, Satellites and Flights layers, the parts of the answers that move with it; what
  remains (terrain, peaks, the maps, the chip) does not depend on the time of day;
- not pinned: the synced settings (the view range, the layers, the server) are read and written into the table's `settings`.
At the end the fixture is removed, the other maps put back, the network on and the app restarted (`--keep` leaves the
fixture installed and the network as the last phase left it, on). T454: a run killed by PID never gets there, so the sweep
runs `two-maps-fixture.py restore` before and after the part as well.

T454, the memory trace: `memory` in the table, one line after the start, the install, each network phase's rows and each
collector (and the restore): `after`, `seconds`, the emulator's qemu private bytes in GB (`privateGb`, from the PID in its
lock, the figure the emulator guard stops it on) and the app's `dumpsys meminfo` TOTAL PSS (`appPssMb`); each line is also
printed to stderr as it is taken, for a run the sweep killed. A trace only: no figure fails the part.

    python -I tools/two-maps-part.py --serial emulator-5572 --port 8696 [--out out/two-maps/table.json] [--from <dir>]

One JSON object on stdout (the table without the raw answers); exit 0 when every row was read, 1 otherwise.
"""
import argparse
import importlib.util
import json
import math
import os
import re
import sys
import time
import urllib.parse

HERE = os.path.dirname(os.path.abspath(__file__))
_spec = importlib.util.spec_from_file_location("two_maps_fixture", os.path.join(HERE, "two-maps-fixture.py"))
fx = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(fx)
_spec = importlib.util.spec_from_file_location("android_emu_reboot", os.path.join(HERE, "android_emu_reboot.py"))
emu_reboot = importlib.util.module_from_spec(_spec)  # T492: the reboot between collectors
_spec.loader.exec_module(emu_reboot)

sys.path.insert(0, HERE)  # python -I leaves the script's folder off the path
import device_maps  # noqa: E402  (T589)

ZOOM = 12  # the map's zoom at each place: inside both maps' vector zooms (z8 to z13), where the chip and the button speak
PHASES = ["off", "on"]  # the order the phases run in (the module's docstring says why off is first)


def get(d, *path):
    """d[path[0]][path[1]]..., None where any step is missing."""
    for k in path:
        if not isinstance(d, dict):
            return None
        d = d.get(k)
    return d


def summarize(reads):
    """The fields the reports turn on, from one row's answers (`reads`: read name -> parsed JSON or None)."""
    fr, on, rows, maps = reads.get("firstrun"), reads.get("online"), reads.get("areasRows"), reads.get("maps")
    h0, h, p0, p = reads.get("horizonFirst"), reads.get("horizon"), reads.get("panoramaFirst"), reads.get("panorama")

    def horizon(x):
        return {"source": get(x, "horizon", "source"), "zoom": get(x, "horizon", "zoom"),
                "highestDeg": get(x, "horizon", "highestDeg"), "bearingsWithoutData": get(x, "horizon", "bearingsWithoutData"),
                "reason": get(x, "horizonReason"), "peaksListed": len(get(x, "peaks", "visible") or []) if isinstance(get(x, "peaks", "visible"), list) else get(x, "peaks", "visible"),
                "placeLine": get(x, "placeLine", "text"),
                "terrain": get(x, "horizon", "terrain", "cells"),  # T340: the merged read's cells by source
                "peakCandidates": get(x, "peaks", "candidates"), "peakTiles": get(x, "peaks", "tilesRead"),  # T352: the peak read
                "peakMaps": get(x, "peaks", "maps"), "peaksReason": get(x, "peaks", "reason")}

    def panorama(x):
        work = get(x, "work") or {}
        return {"showing": get(x, "showing"), "reason": work.get("reason"), "demPacks": get(work, "terrain", "demPacks"),
                "tiles": get(work, "terrain", "tiles"), "network": get(work, "terrain", "network"),
                "sweeps": len(work.get("sweeps") or []), "stepDrawn": get(x, "stepDrawn"), "candidates": get(x, "candidates"),
                "names": len(get(x, "names", "shown") or []), "firstSkylineMs": get(x, "firstSkylineMs"), "placeLine": get(x, "place", "placeLine"),
                "source": get(work, "terrain", "text"), "terrain": get(work, "terrain", "cells"),  # T340: what answered, as the Horizon's `source`
                "peaksLine": get(x, "peaksLine"), "waiting": get(x, "waiting"),
                "peakTiles": get(work, "peaks", "tiles"), "peakMaps": get(work, "peaks", "maps")}  # T352

    return {
        "map": {"noPack": get(fr, "noPack"), "mapMessage": get(fr, "mapMessage"), "viewInside": get(fr, "viewInside"),
                "textShown": get(fr, "textShown"), "actionShown": get(fr, "actionShown"), "cardVisible": get(fr, "cardVisible"),
                "mapHolds": get(fr, "mapHolds"), "blank": get(fr, "blank")},  # T418: nothing draws but the overview
        "chip": {"text": get(on, "chip", "text"), "source": get(on, "chip", "source"), "dot": get(on, "chip", "dot"),
                 "hidden": get(on, "chip", "hidden"), "offerDownload": get(on, "offerDownload"), "state": get(on, "state")},
        "rows": [{"id": r.get("id"), "state": r.get("state"), "detail": [d for d in (r.get("detail") or []) if isinstance(d, str) and len(d) <= 60]}
                 for r in (get(rows, "rows") or []) if isinstance(r, dict)],
        "direct": {"sessionBytes": get(on, "direct", "sessionBytes"), "requests": get(on, "direct", "requests"),
                   "offlineFailures": get(on, "direct", "offlineFailures"), "demRendered": get(on, "direct", "demRendered")},
        "maps": {"packs": get(maps, "packs"), "inUse": get(maps, "inUse"), "startupPacks": get(maps, "startupPacks")},
        "horizonFirst": horizon(h0), "horizon": horizon(h),
        "panoramaFirst": panorama(p0), "panorama": panorama(p),
    }


# --- T591: a step waits for the state it needs -------------------------------------------------------------------------
# Each wait has a limit and is a line of the table's `waits`: `what`, `ok`, `seconds` and, where the state did not come, `reason`. What a step
# asserts is judged on what stands then. A `needed` wait that ran out is a failure of its own (nothing after it is about what it says it
# is); any other is named beside the failures of a red run.

def wait_until(dev, what, lacks, limit, needed=False, every=1.0):
    """Asks [lacks] () until it answers None, or [limit] seconds: a reason, what is still missing."""
    t0 = time.time()
    while True:
        why = lacks()
        if not why or time.time() - t0 >= limit:
            break
        time.sleep(every)
    return noted(dev, what, why, time.time() - t0, needed)


def noted(dev, what, why, seconds, needed=False):
    line = {"what": what, "ok": not why, "seconds": round(seconds, 1)}
    if why:
        line["reason"] = why
        if needed:
            line["needed"] = True
        print(f"[two-maps] did not come in {seconds:.0f} s, {what}: {why}", file=sys.stderr, flush=True)
    dev.__dict__.setdefault("waits", []).append(line)
    return not why


def maps_ready(dev, after):
    """No map is unpacked, moved or tidied any more (device_maps.wait_settled): each of those opens the maps again under a view."""
    w = device_maps.wait_settled(lambda method, path, timeout=60: dev.call(path, method, timeout=timeout)[:2])
    return noted(dev, f"the maps settled after {after}", w["reason"], w["seconds"], needed=True)


def cold(dev, why):
    """A cold start of the app, with its maps settled: the start after an import reads every map once more and deletes its copy."""
    dev.restart()
    maps_ready(dev, f"the start for {why}")


def behind_busy(on):
    """What the fetches behind the view still do, or None (`GET /online` `behind`)."""
    b = get(on, "behind") or {}
    d = b.get("dem") or {}
    for name, n in (("in flight", d.get("inFlight")), ("waiting", d.get("waiting")), ("refreshing", b.get("refreshing")), ("deferred", b.get("deferred")), ("to ask for again", b.get("again"))):
        if n:
            return f"the fetches behind the view: {name} {n}"
    return None


def view_ready(dev, what, at, net=None, quiet=False, lacks=None, limit=30.0):
    """The map at [at] (lat, lon, zoom) as `GET /online` and `GET /health` have it: that view's, the chip's network test [net], the chip and the
    button equal in two looks a second apart with the map idle (in four with no tile pending: MapLibre can go on saying "not fully loaded" for a
    view that has a hole). [quiet]: nothing fetched behind it either. [lacks] (the answer of /online): what else the step needs, or None."""
    seen = [None, 0]

    def look():
        _, h, _ = dev.call("/health")
        _, on, _ = dev.call("/online")
        v, chip, m = get(on, "view") or {}, get(on, "chip") or {}, get(h, "map") or {}
        off = [abs((v.get(k) if v.get(k) is not None else 999.0) - x) for k, x in zip(("lat", "lon", "zoom"), at)]
        why = None
        if off[0] > 0.01 or off[1] > 0.01 or off[2] > 0.1:
            why = f"the chip is of the view {v.get('lat')}, {v.get('lon')}, z{v.get('zoom')}"
        elif not chip.get("text"):
            why = "the chip says nothing"
        elif net is not None and chip.get("network") is not net:
            why = f"the chip's network test is {chip.get('network')}"
        else:
            why = (behind_busy(on) if quiet else None) or (lacks(on) if lacks else None)
        key = json.dumps([chip.get(k) for k in ("text", "source", "download", "held", "served")], sort_keys=True)
        seen[1] = 0 if why else seen[1] + 1 if key == seen[0] else 1
        seen[0] = key
        if why:
            return why
        if seen[1] >= (2 if m.get("idle") else 4) and not (m.get("pendingTiles") and not m.get("idle")):
            return None
        return f"the chip changes, or the map is not idle: {m.get('notIdleBecause')}, {m.get('pendingTiles')} tiles pending"

    time.sleep(1.0)  # the camera's move
    return wait_until(dev, f"the view of {what}", look, limit)


def camera_still(dev, what, limit=15.0):
    """The camera equal in two looks a second apart (an editor fits it to its shape). The last answer of `GET /camera`."""
    last = [None]

    def look():
        _, c, _ = dev.call("/camera")
        same = c is not None and [get(c, k) for k in ("lat", "lon", "zoom")] == [get(last[0], k) for k in ("lat", "lon", "zoom")]
        moved, last[0] = last[0] is not None, c
        return None if same else "the camera moves" if moved else "read once only"
    wait_until(dev, f"the camera of {what}", look, limit)
    return last[0]


def source_ready(dev, url, what):
    """The server just set answers the app: a download asked for before is refused, or waits for the next probe."""
    def look():
        _, on, _ = dev.call("/online")
        if get(on, "fetcher", "server") != url or get(on, "fetcher", "state") != "online":  # the fetcher, not the setting: it follows
            return f"the source is {get(on, 'fetcher', 'server')}, {get(on, 'fetcher', 'state')}: {get(on, 'fetcher', 'lastError')}"
    return wait_until(dev, f"the server of {what}", look, 45.0, needed=True)


def card_shows(dev, what):
    """No map on the phone: the first-run card comes a moment after the last one goes."""
    return wait_until(dev, f"the first-run card, {what}", lambda: None if get(dev.call("/firstrun")[1], "cardVisible") else "it does not show", 20.0)


HORIZON_WORKING = "Working out the terrain horizon..."  # GnssText.HORIZON_WORKING
PEAKS_WORKING = "Finding the peaks in view..."


def horizon_lacks(h):
    reason = get(h, "horizonReason")
    if reason and reason != HORIZON_WORKING:
        return None  # it says why there is none
    if not get(h, "horizon", "source"):
        return "no horizon yet"
    return None if get(h, "peaks", "candidates") is not None or get(h, "peaks", "reason") else "its peaks are not read"


def panorama_lacks(p):
    if get(p, "work", "reason"):
        return None  # it says why there is none
    if not get(p, "work", "sweeps"):
        return f"no skyline yet: {get(p, 'waiting')}"
    return "its peaks are not read" if get(p, "candidates") is None or get(p, "peaksLine") == PEAKS_WORKING else None


def view_answer(dev, path, wait_ms, what, lacks=None):
    """`GET /horizon` or `GET /panorama` with `?wait=`, asked again (for twice the wait at most) while its answer is not a finished view: the
    route's own wait ends on the place it looks at, and maps opened again in that moment begin another. (status, body, error) of the last."""
    lacks = lacks or (horizon_lacks if path == "/horizon" else panorama_lacks)
    t0 = time.time()
    while True:
        r = dev.call(f"{path}?wait={wait_ms}", timeout=wait_ms / 1000 + 60)
        why = r[2] or lacks(r[1])
        if not why or r[2] or time.time() - t0 >= 2 * wait_ms / 1000:
            break
        time.sleep(0.5)
    noted(dev, f"{path} of {what}", why, time.time() - t0)
    return r
# end T591


def read_row(dev, place, net, wait_ms, raw_dir, phone_empty=False):
    """One row: the reads at `place` with the network `net` (a phase, or a collector's case with the network off); `unread` lists
    each read that did not answer. `phone_empty`: the phone holds no map, so the first-run card is waited for."""
    row = {"place": place["id"], "lat": place["lat"], "lon": place["lon"], "inside": place["inside"], "network": net}
    reads, unread, t0 = {}, [], time.time()
    lat, lon = place["lat"], place["lon"]

    def do(name, path, method="GET", timeout=60, keep=True, view=False):
        st, body, err = view_answer(dev, path, wait_ms, f"{net}/{place['id']}") if view else dev.call(path, method, timeout=timeout)
        if err or body is None:
            unread.append({"read": name, "path": path.split("?")[0], "status": st, "error": err or "no JSON body"})
        if keep:
            reads[name] = body
            if raw_dir:
                with open(os.path.join(raw_dir, f"{net}-{place['id']}-{name}.json"), "w", encoding="utf-8", newline="\n") as fh:
                    json.dump({"path": path, "status": st, "error": err, "body": body}, fh, indent=1)
        return body

    do("camera", f"/camera?lat={lat}&lon={lon}&zoom={ZOOM}&bearing=0", "POST", keep=False)
    view_ready(dev, f"{net}/{place['id']}", (lat, lon, ZOOM), net == "on")
    if phone_empty:
        card_shows(dev, f"{net}/{place['id']}")
    do("firstrun", "/firstrun")
    do("online", "/online")
    do("areasRows", "/areas/rows")
    reads["maps"] = fx.read_maps(dev)
    for e in reads["maps"]["errors"]:
        unread.append({"read": "maps", "error": e})
    do("horizonOpen", f"/horizon/ui?lat={lat}&lon={lon}", "POST", keep=False)
    do("horizonFirst", "/horizon")
    do("horizon", "/horizon", view=True)
    do("panoramaOpen", "/horizon/switch?to=panorama", "POST", keep=False)
    do("panoramaFirst", "/panorama")
    do("panorama", "/panorama", view=True)
    do("mapBack", "/horizon/switch?to=map", "POST", keep=False)
    row["summary"] = summarize(reads)
    row["unread"] = unread
    row["ok"] = not unread
    row["seconds"] = round(time.time() - t0, 1)
    return row


def by_file_name(x):
    """T589: the answer [x] with the fixture's maps under their files' names: an area made of a file opens as "<name> (file)"."""
    return json.loads(re.sub(r"\b(" + "|".join(m["name"] for m in fx.MAPS) + r") \(file(?: \d+)?\)", r"\1", json.dumps(x)))


def named_by_file(dev):
    """[dev] with every answer read so."""
    raw = dev.call

    def call(*a, **k):
        st, body, err = raw(*a, **k)
        return st, by_file_name(body), err
    dev.call = call


def map_out(dev, name):
    """T589: the fixture's map [name] removed, as its area's Remove does, and no longer in use: {"name", "ok", "inUse", "seconds"}."""
    t0 = time.time()
    ask = lambda method, path, timeout=60: dev.call(path, method, timeout)[:2]
    out = {"name": name, "error": None}
    try:
        for a in device_maps.files_of(ask):
            if name in (a.get("name"), a.get("mount")):
                device_maps.remove_map(ask, a["id"])
    except RuntimeError as e:
        out["error"] = str(e)
    out.update(in_use(dev, name, False))
    maps_ready(dev, f"{name} was removed")
    return {**out, "seconds": round(time.time() - t0, 1)}


def map_in(dev, name):
    """T589: the fixture's file opened as a map again; as [map_out]."""
    t0 = time.time()
    m = next(m for m in fx.MAPS if m["name"] == name)
    out = {"name": name, "error": None}
    try:
        files = {k: os.path.join(fx.REPO, fx.OUT_DIR, f) for k, f in fx.files_of(m).items()}
        on_phone = device_maps.push_fixture(lambda *a, timeout=60: dev.adb(*a, timeout=timeout)[1], fx.PACKAGE, files["dem"], files["vector"], name)
        device_maps.import_map(lambda method, path, timeout=60: dev.call(path, method, timeout)[:2], on_phone)
    except RuntimeError as e:
        out["error"] = str(e)
    out.update(in_use(dev, name, True))
    maps_ready(dev, f"{name} was opened")  # the import answers when the map is on the list; its tiles go on into the blocks
    return {**out, "seconds": round(time.time() - t0, 1)}


def in_use(dev, name, want, timeout_s=60.0):
    end = time.time() + timeout_s
    while True:
        maps = fx.read_maps(dev)["inUse"]
        if (name in maps) == want or time.time() > end:
            return {"inUse": maps, "ok": (name in maps) == want}
        time.sleep(1.0)


def t352_rows(dev, wait_ms, raw_dir):
    """T352: inside both maps, the fine map removed and opened again while the Panorama is open (the Panorama read before and after,
    the Horizon after, and logcat's `Dystopo` lines in between for `ClosedChannelException` and the failed reads). T589: a map
    activated did that until no map could be the first; the two rows with each map as the first went with the choice.

    State it pins: the network off, with the online tile cache and the direct sources' block cache emptied (the app stopped
    for the second): the block cache answers offline and `/online/cache/clear` leaves it, so an "offline" row could name the
    online source. Nothing here reads the clock but the waits."""
    place = fx.PLACES[0]  # inside both maps
    out = {"place": place["id"], "network": fx.network(dev, False), "rows": []}
    dev.adb("shell", "am", "force-stop", fx.PACKAGE, timeout=30)
    dev.runas("rm -rf cache/sources; true")
    cold(dev, "t352")
    st, cleared, err = dev.call("/online/cache/clear", "POST", timeout=120)
    out["onlineCacheCleared"] = not err
    fine = fx.MAPS[1]["name"]
    try:
        t0 = time.time()
        row = {"kind": "reopened-open", "place": place["id"], "network": "off", "reopened": fine, "unread": []}
        reads = {}

        def do(name, path, method="GET", timeout=60, lacks=None):
            st, body, err = view_answer(dev, path, wait_ms, f"t352, {name}", lacks) if lacks else dev.call(path, method, timeout=timeout)
            if err or body is None:
                row["unread"].append({"read": name, "path": path.split("?")[0], "status": st, "error": err or "no JSON body"})
            reads[name] = body
            if raw_dir:
                with open(os.path.join(raw_dir, f"off-reopened-open-{name}.json"), "w", encoding="utf-8", newline="\n") as fh:
                    json.dump({"path": path, "status": st, "error": err, "body": body}, fh, indent=1)
            return body

        do("camera", f"/camera?lat={place['lat']}&lon={place['lon']}&zoom={ZOOM}&bearing=0", "POST")
        view_ready(dev, "t352", (place["lat"], place["lon"], ZOOM), False)
        do("horizonOpen", f"/horizon/ui?lat={place['lat']}&lon={place['lon']}", "POST")
        do("panoramaOpen", "/horizon/switch?to=panorama", "POST")
        do("panoramaBefore", "/panorama", lacks=panorama_lacks)
        dev.adb("logcat", "-c", timeout=30)
        row["out"], row["in"] = map_out(dev, fine), map_in(dev, fine)
        # T589: removed and opened again are two changes of the map set, and an answer may fall between the view read for the first
        # and the one read for the second: read until the opened map is in it, or the time is up (then what stands is judged).
        do("panorama", "/panorama", lacks=lambda p: panorama_lacks(p) or (
            None if fine in (get(p, "work", "terrain", "demPacks") or []) else f"{fine} is not in it"))
        do("horizon", "/horizon", lacks=horizon_lacks)
        _, log = dev.adb("logcat", "-d", "-s", "Dystopo", timeout=60)
        do("mapBack", "/horizon/switch?to=map", "POST")
        lines = log.splitlines()
        row["logcat"] = {"lines": len(lines), "closedChannel": sum("ClosedChannelException" in ln for ln in lines),
                         "failed": [ln.strip()[-200:] for ln in lines if " failed" in ln][:10]}
        sm = summarize({"panoramaFirst": reads.get("panoramaBefore"), "panorama": reads.get("panorama"), "horizon": reads.get("horizon")})
        row["summary"] = {k: sm[k] for k in ("horizon", "panoramaFirst", "panorama")}
        row["ok"] = not row["unread"] and row["out"]["ok"] and row["in"]["ok"]
        row["seconds"] = round(time.time() - t0, 1)
        out["rows"].append(row)
    finally:
        if fine not in fx.read_maps(dev)["inUse"]:
            map_in(dev, fine)
    return out


def settings(dev):
    st, body, err = dev.call("/settings")
    if not isinstance(body, dict):
        return {"error": err}
    words = ("server", "range", "horizon", "units", "mobile", "online", "direct", "limit")
    return {k: v for k, v in body.items() if any(w in k.lower() for w in words) and not isinstance(v, (dict, list))}


# --- T454: the emulator's memory after each collector (a trace only, never a verdict) ---------------------------------

def emu_lock(serial, repo=os.path.dirname(HERE)):
    """The emulator cap's lock of `serial` (android-emu.ps1: <lockDir>/emulator-<console port>.json, lockDir from the
    emulators block of .claude/hooks/policy.json, default ~/.dystopo/emulators), or None."""
    port = serial.rsplit("-", 1)[-1] if serial and serial.startswith("emulator-") else ""
    if not port.isdigit():
        return None
    d = "~/.dystopo/emulators"
    try:
        with open(os.path.join(repo, ".claude", "hooks", "policy.json"), encoding="utf-8") as fh:
            d = (json.load(fh).get("emulators") or {}).get("lockDir") or d
    except (OSError, ValueError):
        pass
    try:
        with open(os.path.join(os.path.expanduser(d), f"emulator-{port}.json"), encoding="utf-8-sig") as fh:
            lock = json.load(fh)
    except (OSError, ValueError):
        return None
    return lock if isinstance(lock, dict) and lock.get("serial") == serial else None


def private_bytes(pid):
    """A process's private bytes (Windows: PROCESS_MEMORY_COUNTERS_EX.PrivateUsage, the figure the guard and the sweep
    read as PrivateMemorySize64) and its image's file name; (None, None) elsewhere or when it cannot be read."""
    if os.name != "nt" or not pid:
        return None, None
    import ctypes
    from ctypes import wintypes

    class Counters(ctypes.Structure):
        _fields_ = [("cb", wintypes.DWORD), ("PageFaultCount", wintypes.DWORD)] + [(n, ctypes.c_size_t) for n in (
            "PeakWorkingSetSize", "WorkingSetSize", "QuotaPeakPagedPoolUsage", "QuotaPagedPoolUsage", "QuotaPeakNonPagedPoolUsage",
            "QuotaNonPagedPoolUsage", "PagefileUsage", "PeakPagefileUsage", "PrivateUsage")]
    k32 = ctypes.WinDLL("kernel32", use_last_error=True)
    k32.OpenProcess.restype = wintypes.HANDLE
    h = k32.OpenProcess(0x1000, False, int(pid))  # PROCESS_QUERY_LIMITED_INFORMATION
    if not h:
        return None, None
    try:
        c = Counters()
        c.cb = ctypes.sizeof(c)
        if not ctypes.WinDLL("psapi").GetProcessMemoryInfo(wintypes.HANDLE(h), ctypes.byref(c), c.cb):
            return None, None
        buf = ctypes.create_unicode_buffer(1024)
        size = wintypes.DWORD(len(buf))
        image = os.path.basename(buf.value) if k32.QueryFullProcessImageNameW(wintypes.HANDLE(h), 0, buf, ctypes.byref(size)) else None
        return int(c.PrivateUsage), image
    finally:
        k32.CloseHandle(wintypes.HANDLE(h))


def app_pss_kb(dev):
    """The app's TOTAL PSS in kB from `dumpsys meminfo`, or None (the app not running, adb failed)."""
    code, out = dev.adb("shell", "dumpsys", "meminfo", fx.PACKAGE, timeout=60)
    if code != 0:
        return None
    for line in (out or "").splitlines():
        head, _, rest = line.strip().partition(":")
        if head.strip() == "TOTAL PSS" and rest.split() and rest.split()[0].isdigit():
            return int(rest.split()[0])
    return None


def memory_point(dev, after, t0):
    """One line of `memory`: the collector it follows, the seconds since the part began, the emulator's qemu private bytes
    in GB (from the PID in its lock: what the guard stops it on) and the app's PSS in MB on the guest."""
    point = {"after": after, "seconds": round(time.time() - t0, 1), "privateGb": None, "appPssMb": None}
    try:
        lock = emu_lock(dev.serial)
        b, image = private_bytes((lock or {}).get("pid"))
        if b is not None and image and ("qemu" in image.lower() or "emulator" in image.lower()):
            point["privateGb"] = round(b / (1 << 30), 2)
        pss = app_pss_kb(dev)
        point["appPssMb"] = round(pss / 1024, 1) if pss is not None else None
    except Exception as e:  # a trace: never fails the part
        point["error"] = f"{type(e).__name__}: {e}"[:200]
    return point
# end T454


def between(dev, table, nxt):
    """T492: before collector `nxt`, the sweep's emulator rebooted when past its reboot line (tools/android_emu_reboot.py;
    a no-op otherwise), then the build started again with a fresh token and forward; each reboot is a line of
    `emuReboots`. Every collector sets its own camera, network and views, so none leans on the process before it."""
    r = emu_reboot.before(dev.serial, nxt)
    if not r:
        return
    if r.get("ok") and r.get("rebooted"):
        dev.token = None
        try:
            cold(dev, f"{nxt}, the emulator rebooted")
        except Exception as e:
            r["restartError"] = f"{type(e).__name__}: {e}"[:200]
    table.setdefault("emuReboots", []).append(r)
    print(f"[two-maps] emulator reboot before {nxt}: {json.dumps(r)}", file=sys.stderr, flush=True)


def run(dev, out_path, wait_ms, from_dir=None, keep=False):
    t0 = time.time()
    out_dir = os.path.dirname(out_path) or "."
    raw_dir = os.path.join(out_dir, "raw")
    os.makedirs(raw_dir, exist_ok=True)
    table = {"schema": 1, "part": "two-maps", "serial": dev.serial, "fixtureKey": fx.recipe_key(), "maps": fx.MAPS,
             "places": fx.PLACES, "phases": PHASES, "zoom": ZOOM, "waitMs": wait_ms, "rows": [], "waits": [], "memory": []}

    def mark(after):  # T454: the memory trace, also on stderr as it goes (a killed run writes no table)
        p = memory_point(dev, after, t0)
        table["memory"].append(p)
        print(f"[two-maps] memory after {after}: {json.dumps(p)}", file=sys.stderr, flush=True)

    named_by_file(dev)
    dev.waits = table["waits"]
    try:
        mark("start")
        built = fx.build(from_dir)
        table["build"] = built
        if not built.get("ok"):
            table.update(ok=False, error=built.get("error"))
            return table
        inst = fx.install(dev)
        table["install"] = inst
        if not inst.get("ok"):
            table.update(ok=False, error=f"the fixture did not install: {inst.get('error') or inst.get('packs')}")
            return table
        maps_ready(dev, "the install")
        mark("install")
        st, cleared, err = dev.call("/online/cache/clear", "POST", timeout=120)
        table["onlineCacheCleared"] = cleared if not err else {"error": err}
        table["settings"] = settings(dev)
        table["network"] = []
        for i, net in enumerate(PHASES):
            sw = fx.network(dev, net == "on")
            table["network"].append(sw)
            if i == 0:  # the direct sources' block cache too, with the app stopped: it answers offline as the tile cache does
                dev.adb("shell", "am", "force-stop", fx.PACKAGE, timeout=30)
                _, du = dev.runas("du -sk cache/sources 2>/dev/null; rm -rf cache/sources; true")
                table["sourceCacheClearedKb"] = int(du.split()[0]) if du.split() and du.split()[0].isdigit() else 0
            cold(dev, f"rows-{net}")
            if i == 0:  # T467: the tile cache again, now the network is off: the clear above runs while the app is online,
                # and a tile it fetched meanwhile (a fresh emulator's map) answered the off rows as "the map viewed earlier"
                _, cleared_off, err_off = dev.call("/online/cache/clear", "POST", timeout=120)
                table["onlineCacheClearedOff"] = cleared_off if not err_off else {"error": err_off}
            for place in fx.PLACES:
                table["rows"].append(read_row(dev, place, net, wait_ms, raw_dir))
            mark(f"rows-{net}")
        between(dev, table, "t352")
        table["t352"] = t352_rows(dev, wait_ms, raw_dir)
        mark("t352")
        between(dev, table, "t342")
        table["t342"] = t342_collect(dev, wait_ms, raw_dir)  # T342: the rows with a map removed and opened again (its block, below)
        mark("t342")
        between(dev, table, "t343")
        table["t343"] = t343_collect(dev, raw_dir)  # T343: the Download card at three places (its block, below)
        table["t574"] = t574_collect(dev, raw_dir)  # T574: the editor's four entrances and a drag that moves its line (its block, below)
        mark("t343")
        between(dev, table, "t341")
        table["t341"] = t341_collect(dev, raw_dir)  # T341: GET /why and the chip at the overview's zooms (its block, below)
        mark("t341")
        between(dev, table, "t354")
        table["t354"] = t354_collect(dev, wait_ms, raw_dir)  # T354: GET /holdings against /why and the sky views (its block, below)
        mark("t354")
        between(dev, table, "t356")
        table["t356"] = t356_collect(dev, raw_dir)  # T356: an area's z15 cells inside the coarse map, offline and with no source (its block, below)
        mark("t356")
        between(dev, table, "t368")
        table["t368"] = t368_collect(dev, raw_dir)  # T368: the network's deeper elevation fetched behind the coarse map, the setting on and off (its block, below)
        mark("t368")
        between(dev, table, "t359")
        table["t359"] = t359_collect(dev, raw_dir)  # T359: the chip, the button, search and the first-run rule against GET /holdings, the network off and on (its block, below)
        mark("t359")
        between(dev, table, "edge-trails")
        table["edgeTrails"] = t600_collect(dev, raw_dir)  # T600: an area over the fine map's edge: its tile, with the map's trails (its block, below)
        mark("edge-trails")
    except Exception as e:
        table["error"] = f"{type(e).__name__}: {e}"[:500]
    finally:
        if not keep:
            try:
                table["restore"] = fx.restore(dev)
            except Exception as e:
                table["restore"] = {"ok": False, "error": f"{type(e).__name__}: {e}"[:300]}
            mark("restore")
        table["seconds"] = round(time.time() - t0, 1)
    return table


def verdict(table):
    """The part's failures: a row not read, fewer than eight rows, the fixture or the restore not done; then the tasks'
    assertions (below)."""
    failed = []
    if table.get("error"):
        failed.append({"what": "error", "error": table["error"]})
    want = len(fx.PLACES) * len(PHASES)
    if len(table.get("rows") or []) != want:
        failed.append({"what": "rows", "error": f"{len(table.get('rows') or [])} of {want} rows"})
    for r in table.get("rows") or []:
        if not r.get("ok"):
            failed.append({"what": "unread", "row": f"{r['network']}/{r['place']}", "unread": r.get("unread")})
    if table.get("restore") is not None and not table["restore"].get("ok"):
        failed.append({"what": "restore", "error": table["restore"]})
    failed += assertions(table)
    # T591: a state that did not come. Alone, a view that was not at rest within its limit fails nothing: every assertion held all the same.
    late = [w for w in table.get("waits") or [] if not w.get("ok")]
    return failed + [{"what": "wait", "for": w["what"], "reason": w.get("reason"), "seconds": w.get("seconds")} for w in late if failed or w.get("needed")]


def assertions(table):
    """The fixing tasks' assertions over the eight rows, each a list of {"what": "<task>:<name>", "row", ...}."""
    out = []
    # --- T340 to T343: one assertion block per fixing task below, each opened by a comment naming the task and closed by
    # `# end Tnn` (docs/TASKS.md, wave 47's ownership paragraph). Nothing above this line asserts a row. ---
    # T340: the Horizon view and the Panorama read terrain one way. In every row both name the same source (the terrain
    # line's words, None for none) and, where there is none, the same sentence; the Panorama never waits on an empty lens
    # (a skyline or a sentence) and its Peaks line is never "Finding the peaks..." once the wait is over; online, outside
    # both maps, it draws a skyline from the online source.
    for r in table.get("rows") or []:
        sm = r.get("summary")
        if not isinstance(sm, dict):
            continue
        row = f"{r.get('network')}/{r.get('place')}"
        h, p = sm.get("horizon") or {}, sm.get("panorama") or {}
        if h.get("source") != p.get("source"):
            out.append({"what": "T340:same-source", "row": row, "horizon": h.get("source"), "panorama": p.get("source")})
        if h.get("source") is None and h.get("reason") != p.get("reason"):
            out.append({"what": "T340:same-sentence", "row": row, "horizon": h.get("reason"), "panorama": p.get("reason")})
        if not p.get("sweeps") and not p.get("reason"):
            out.append({"what": "T340:panorama-empty", "row": row, "waiting": p.get("waiting")})
        if p.get("peaksLine") == "Finding the peaks in view...":
            out.append({"what": "T340:peaks-unfinished", "row": row})
        if r.get("place") == "outside" and r.get("network") == "on" and not (p.get("sweeps") and "online source" in (p.get("source") or "")):
            out.append({"what": "T340:outside-online", "row": row, "panorama": p.get("source"), "reason": p.get("reason")})
    # end T340
    # T352: peaks in every row inside a map and the Panorama a skyline there; a map
    # removed and opened again with the Panorama open leaves it a skyline and peaks, with no ClosedChannelException in logcat.
    rows = table.get("rows") or []
    for r in rows:
        sm = r.get("summary")
        if not isinstance(sm, dict) or not r.get("inside"):
            continue
        row = f"{r.get('network')}/{r.get('place')}"
        h, p = sm.get("horizon") or {}, sm.get("panorama") or {}
        if not h.get("peakCandidates"):
            out.append({"what": "T352:horizon-peaks", "row": row, "reason": h.get("peaksReason"), "tiles": h.get("peakTiles")})
        if not p.get("candidates") or not p.get("sweeps"):
            out.append({"what": "T352:panorama-peaks", "row": row, "candidates": p.get("candidates"), "sweeps": p.get("sweeps"), "reason": p.get("reason")})
    t = table.get("t352")
    if t is None:
        if (table.get("install") or {}).get("ok") and not table.get("error"):  # a run that installed the fixture and did not stop early
            out.append({"what": "T352:rows-missing"})
    else:
        extra = t.get("rows") or []
        if [x.get("kind") for x in extra] != ["reopened-open"]:
            out.append({"what": "T352:rows", "kinds": [x.get("kind") for x in extra]})
        for x in extra:
            row = f"t352/{x.get('kind')}/{x.get('reopened')}"
            if not x.get("ok"):
                out.append({"what": "T352:unread", "row": row, "unread": x.get("unread"), "out": x.get("out"), "in": x.get("in")})
            sm = x.get("summary") or {}
            h, p = sm.get("horizon") or {}, sm.get("panorama") or {}
            if not h.get("peakCandidates"):
                out.append({"what": "T352:horizon-peaks", "row": row, "reason": h.get("peaksReason")})
            if not p.get("candidates") or not p.get("sweeps"):
                out.append({"what": "T352:panorama-peaks", "row": row, "candidates": p.get("candidates"), "sweeps": p.get("sweeps")})
            if (x.get("logcat") or {}).get("closedChannel"):
                out.append({"what": "T352:closed-channel", "row": row, "logcat": x.get("logcat")})
    # end T352
    # T342
    out += t342_assertions(table)
    # end T342
    # T343
    out += t343_assertions(table)
    out += t574_assertions(table)  # T574
    # end T343
    # T341
    out += t341_assertions(table)
    # end T341
    out += t354_assertions(table)  # T354
    out += t356_assertions(table)  # T356
    out += t368_assertions(table)  # T368
    out += t359_assertions(table)  # T359
    out += t600_assertions(table)  # T600
    return out


# T342: a map removed and opened again (T589: it was switched off and on, until the switch went). After the eight rows, with the
# network off and a cold start (so nothing kept from the phases answers): the place inside both maps read with the fine map
# removed, then with its file opened again and no restart (the app's pid the same), then with both maps removed; both are opened
# again at the end, whatever failed. With the fine map gone every reader is on the wide one (the maps in use, the Horizon's and
# the Panorama's terrain); opened again it is read again; both gone, the phone holds no map and the first-run card shows (with the
# online sources off as well, put back at the end: the network off alone leaves the phone's own reading of the sources counted
# as drawing). Depends on nothing an earlier part leaves: it switches the network off and restarts the app itself; it needs only
# the fixture this part installed.
T342_CASES = ["fine-removed", "fine-opened-again", "both-removed"]


def t342_collect(dev, wait_ms, raw_dir):
    place = next(p for p in fx.PLACES if p["id"] == "inside-both")
    wide, fine = fx.MAPS[0]["name"], fx.MAPS[1]["name"]
    out = {"changes": [], "rows": []}

    def change(how, name):
        out["changes"].append(how(dev, name))

    def read(case):
        row = read_row(dev, place, f"t342-{case}", wait_ms, raw_dir, phone_empty=case == "both-removed")
        raw = {}
        for name in ("horizon", "panorama"):
            try:
                with open(os.path.join(raw_dir, f"t342-{case}-{place['id']}-{name}.json"), encoding="utf-8") as fh:
                    raw[name] = json.load(fh).get("body")
            except (OSError, ValueError):
                raw[name] = None
        row.update(case=case, pid=fx.ad.app_pid(dev.exe, dev.serial),
                   horizonMaps=get(raw["horizon"], "horizon", "terrain", "maps"), panoramaMaps=get(raw["panorama"], "work", "terrain", "maps"))
        out["rows"].append(row)

    try:
        out["network"] = fx.network(dev, False)
        cold(dev, "t342")
        change(map_out, fine)
        read("fine-removed")
        change(map_in, fine)
        read("fine-opened-again")
        change(map_out, fine)
        change(map_out, wide)
        # No online source either (the server and the phone's own reading of the sources, as a11y's map-outside does): with
        # direct reading on, the map counts an online source as drawing the view even with the network off (T332's rule).
        _, st, _ = dev.call("/settings")
        _, d, _ = dev.call("/firstrun/direct")
        out["onlineBefore"] = {"server": (st or {}).get("server") or "", "direct": bool((d or {}).get("enabled", True))}
        dev.call("/settings?server=", "POST")
        dev.call("/firstrun/direct?on=0", "POST")
        read("both-removed")
    except Exception as e:
        out["error"] = f"{type(e).__name__}: {e}"[:300]
    finally:
        for name in (wide, fine):
            if name not in fx.read_maps(dev)["inUse"]:
                change(map_in, name)
        before = out.get("onlineBefore")
        if before:
            dev.call("/settings?server=" + urllib.parse.quote(before["server"], safe=""), "POST")
            dev.call(f"/firstrun/direct?on={1 if before['direct'] else 0}", "POST")
    return out


def t342_assertions(table):
    out = []
    # T418: outside every map the line shows only where nothing draws but the overview (`blank`); where tiles viewed earlier draw,
    # none. Read in the eight rows (T589: with both maps switched off the message was the outside one too; both removed, it is the card).
    for r in table.get("rows") or []:
        m = get(r, "summary", "map") or {}
        if m.get("mapMessage") == "outside" and bool(m.get("actionShown")) != (m.get("blank") is not False):
            out.append({"what": "T342:outside-line", "row": f"{r.get('network')}/{r.get('place')}", "map": m})
    t = table.get("t342")
    if not isinstance(t, dict):
        return out  # not run: the phases failed before it (the table's error says why), or a table from before T342
    wide, fine = fx.MAPS[0]["name"], fx.MAPS[1]["name"]
    if t.get("error"):
        out.append({"what": "T342:error", "error": t["error"]})
    for c in t.get("changes") or []:
        if not c.get("ok") or c.get("error"):
            out.append({"what": "T342:change", "change": c})
    rows = {r.get("case"): r for r in t.get("rows") or []}
    for case in T342_CASES:
        r = rows.get(case)
        if r is None:
            out.append({"what": "T342:missing", "case": case})
            continue
        if not r.get("ok"):
            out.append({"what": "T342:unread", "case": case, "unread": r.get("unread")})
        sm = r.get("summary") or {}
        in_use = [n for n in get(sm, "maps", "inUse") or [] if n != "world"]  # the built-in world overview is no map of the list
        if case == "fine-removed":
            for what, maps in (("inUse", in_use), ("horizon", r.get("horizonMaps")), ("panorama", r.get("panoramaMaps"))):
                if list(maps or []) != [wide]:
                    out.append({"what": f"T342:fine-removed-{what}", "maps": maps})
        if case == "fine-opened-again":
            for what, maps in (("inUse", in_use), ("horizon", r.get("horizonMaps")), ("panorama", r.get("panoramaMaps"))):
                if fine not in (maps or []):
                    out.append({"what": f"T342:opened-again-{what}", "maps": maps})
            before = rows.get("fine-removed", {}).get("pid")
            if not before or r.get("pid") != before:
                out.append({"what": "T342:restarted", "pids": [before, r.get("pid")]})
        if case == "both-removed":
            m = sm.get("map") or {}
            if in_use or m.get("mapMessage") != "nothingHeld" or not m.get("cardVisible") or m.get("actionShown"):
                out.append({"what": "T342:both-removed-message", "inUse": in_use, "map": m})
    return out
# end T342


# T343
# The status chip, the map's "Download this area" button and the Download card follow one rule (HeldHere over the box of the polygon the card opens with at
# the detail the card opens at). In every one of the eight rows, from its `GET /online` answer: a button that reads "Already on
# this phone" goes with the chip's "on this phone", and a chip that says the view is not on the phone goes with a button that
# offers the download. Then, with the network on and a cold start (whatever the phases and T342's rows left), the card is opened
# as the button opens it (T574: the polygon editor on the view, `POST /areas/draw?map=1`) at three views and its lines read (`GET /areas/picker`): the wide map only at z12 (held coarser: the
# card says what is held and offers Download), the summit at z13 inside the fine map (held whole: the button says "Already on this
# phone"; the card, opened all the same, says so and offers Download, since an area keeps what it names whatever becomes of the map) and outside both (nothing held: no line, Download). Depends on nothing an earlier part leaves: it switches the
# network on and restarts the app itself, and the maps T342 removed are back by then.
T343_VIEWS = [("wide-only", 12, "coarser"), ("inside-both", 13, "held"), ("outside", 12, "nothing")]


def t343_collect(dev, raw_dir):
    out = {"cards": [], "rawDir": raw_dir}  # rawDir: where the assertions read each row's GET /online answer
    try:
        out["network"] = fx.network(dev, True)
        cold(dev, "t343")
        for pid, zoom, case in T343_VIEWS:
            place = next(p for p in fx.PLACES if p["id"] == pid)
            dev.call("/areas/picker/close", "POST")
            dev.call(f"/camera?lat={place['lat']}&lon={place['lon']}&zoom={zoom}&bearing=0", "POST")
            view_ready(dev, f"t343/{case}", (place["lat"], place["lon"], zoom), True)
            _, on, err1 = dev.call("/online")
            _, opened, err2 = dev.call("/areas/draw?map=1&wait=60000", "POST", timeout=120)
            _, pk, err3 = dev.call("/areas/picker")
            card = {"case": case, "place": pid, "zoom": zoom, "errors": [e for e in (err1, err2, err3) if e],
                    "chip": get(on, "chip", "text"), "source": get(on, "chip", "source"), "button": get(on, "chip", "download"),
                    "verdict": get(on, "chip", "held", "verdict")}
            card.update({k: (pk or {}).get(k) for k in ("shape", "detail", "heldLine", "nothingNew", "canDownload", "fetchLine")})
            if raw_dir:
                with open(os.path.join(raw_dir, f"t343-{case}.json"), "w", encoding="utf-8", newline="\n") as fh:
                    json.dump({"online": on, "picker": pk}, fh, indent=1)
            out["cards"].append(card)
    except Exception as e:
        out["error"] = f"{type(e).__name__}: {e}"[:300]
    finally:
        dev.call("/areas/picker/close", "POST")
    return out


def t343_assertions(table):
    out = []
    # One rule in every row: "Already on this phone" only where the chip says on this phone; a view the chip says is not on
    # the phone always offered for download.
    for r in table.get("rows") or []:
        chip = get(r, "summary", "chip") or {}
        row = f"{r.get('network')}/{r.get('place')}"
        raw = None
        try:
            with open(os.path.join(get(table, "t343", "rawDir") or "", f"{r.get('network')}-{r.get('place')}-online.json"), encoding="utf-8") as fh:
                raw = json.load(fh).get("body")
        except (OSError, ValueError, TypeError):
            pass
        button = get(raw, "chip", "download") if raw is not None else None
        if not isinstance(button, dict):
            continue  # a table read without the raw answers (or from before T343): the cards below still assert
        if str(button.get("text") or "").startswith("Already on this phone") and chip.get("source") != "on this phone":
            out.append({"what": "T343:already-not-on-phone", "row": row, "chip": chip.get("text"), "button": button})
        if chip.get("source") not in ("on this phone", None) and button.get("shown") and not button.get("enabled"):
            out.append({"what": "T343:off-phone-not-offered", "row": row, "chip": chip.get("text"), "button": button})
    t = table.get("t343")
    if not isinstance(t, dict):
        return out
    if t.get("error"):
        out.append({"what": "T343:error", "error": t["error"]})
    cards = {c.get("case"): c for c in t.get("cards") or []}
    for _pid, _z, case in T343_VIEWS:
        c = cards.get(case)
        if c is None:
            out.append({"what": "T343:missing", "case": case})
            continue
        if c.get("errors"):
            out.append({"what": "T343:unread", "case": case, "errors": c["errors"]})
        if case == "coarser" and not (c.get("heldLine") and c.get("canDownload") and c.get("button", {}).get("enabled")):
            out.append({"what": "T343:coarser", "card": c})
        if case == "held" and not (str(c.get("heldLine") or "").startswith("On this phone at full detail") and c.get("canDownload") and not c.get("nothingNew")
                                  and c.get("source") == "on this phone" and (c.get("button") or {}).get("enabled") is False):
            out.append({"what": "T343:held", "card": c})
        if case == "nothing" and (c.get("heldLine") or c.get("nothingNew") or not c.get("canDownload")):
            out.append({"what": "T343:nothing", "card": c})
    return out
# end T343


# T574
# One editor behind four entrances (ADR 0089 item 12), read at the place outside both maps with the network on: the map's button
# (`POST /areas/draw?map=1`: a polygon on the view), "Download around here" (`POST /areas/around?at=`: a circle), a search result
# (the same with its name, which the title says) and a country (`POST /areas/country`: its outline, at main roads only, so it is
# measured in a moment). Then the circle's handle is dragged in from 4 km to 2.5 km, and stepped up once as TalkBack does: the radius
# and the live line follow each. The view's polygon is what the user saw: wider than the card leaves room for, so the camera goes out
# (`camera.handlesInReach`), and Cancel (`POST /areas/picker/cancel`) puts it back. Nothing is downloaded. Saves the reads under `<raw>/t574-<entrance>.json`.
T574_ENTRANCES = [("view", "polygon"), ("around", "circle"), ("search", "circle"), ("country", "country")]
T574_NAME = "Goat Rocks"  # a public place's name for the search result's entrance


def t574_collect(dev, raw_dir):
    out = {"entrances": []}
    place = next(p for p in fx.PLACES if p["id"] == "outside")
    at = f"{place['lat']},{place['lon']}"
    paths = {"view": "/areas/draw?map=1&wait=60000", "around": f"/areas/around?at={at}&radiusM=4000&wait=60000",
             "search": f"/areas/around?at={at}&name={T574_NAME.replace(' ', '%20')}&wait=60000", "country": "/areas/country?code=LIE&detail=roads&wait=60000"}

    def read(j):
        return {k: (j or {}).get(k) for k in ("shape", "title", "detail", "fetchLine", "fetch", "canDownload", "refusal", "error", "circle", "camera")}

    try:
        out["network"] = fx.network(dev, True)
        for name, _shape in T574_ENTRANCES:
            dev.call("/areas/picker/close", "POST")
            dev.call(f"/camera?lat={place['lat']}&lon={place['lon']}&zoom=12&bearing=0", "POST")
            view_ready(dev, f"t574/{name}", (place["lat"], place["lon"], 12), True)
            _, j, err = dev.call(paths[name], "POST", timeout=120)
            row = {"entrance": name, "err": err, **read(j)}
            if name == "view":
                there = camera_still(dev, "the view's polygon")
                dev.call("/areas/picker/cancel?wait=5000", "POST")
                back = camera_still(dev, "the view after Cancel")
                row["zooms"] = [12, (there or {}).get("zoom"), (back or {}).get("zoom")]
                row["backLatLon"] = [(back or {}).get("lat"), (back or {}).get("lon"), place["lat"], place["lon"]]
            if raw_dir:
                with open(os.path.join(raw_dir, f"t574-{name}.json"), "w", encoding="utf-8", newline="\n") as fh:
                    json.dump(j, fh, indent=1)
            if name == "around":
                camera_still(dev, "the circle")  # its fit: the handle and the target on screen
                lon = place["lon"] + 2500 / (111195 * math.cos(math.radians(place["lat"])))
                _, d, e1 = dev.call(f"/areas/draw/touch?op=drag&to={place['lat']},{lon:.6f}&wait=60000", "POST", timeout=120)
                _, s, e2 = dev.call("/areas/picker?step=up&wait=60000", "POST", timeout=120)
                row.update(dragged={"err": e1, **read(d)}, stepped={"err": e2, **read(s)})
            out["entrances"].append(row)
    except Exception as e:
        out["error"] = f"{type(e).__name__}: {e}"[:300]
    finally:
        dev.call("/areas/picker/close", "POST")
    return out


def t574_assertions(table):
    t = table.get("t574")
    if not isinstance(t, dict):
        return []
    out = [{"what": "T574:error", "error": t["error"]}] if t.get("error") else []
    rows = {r.get("entrance"): r for r in t.get("entrances") or []}
    for name, shape in T574_ENTRANCES:
        r = rows.get(name)
        if r is None:
            out.append({"what": "T574:missing", "entrance": name})
        elif r.get("shape") != shape or not r.get("fetchLine") or (name == "search" and T574_NAME not in str(r.get("title"))):
            out.append({"what": "T574:entrance", "entrance": name, "row": r})
    v = rows.get("view")
    if v:
        z, at = v.get("zooms") or [], v.get("backLatLon") or []
        if get(v, "camera", "handlesInReach") is not True or len(z) != 3 or None in z or not z[1] < z[0] - 0.5:
            out.append({"what": "T574:frame", "zooms": z, "camera": v.get("camera")})
        elif abs(z[2] - z[0]) > 0.02 or None in at or abs(at[0] - at[2]) > 1e-3 or abs(at[1] - at[3]) > 1e-3:
            out.append({"what": "T574:cancel", "zooms": z, "at": at})
    a = rows.get("around")
    if a:
        def radius(x):
            return get(x, "circle", "radiusM") or 0

        def tiles(x):
            return get(x, "fetch", "areaTiles") or 0
        d, s = a.get("dragged") or {}, a.get("stepped") or {}
        if not (2300 <= radius(d) <= 2700 and 0 < tiles(d) < tiles(a) and d.get("fetchLine") != a.get("fetchLine")):
            out.append({"what": "T574:drag", "before": a.get("fetchLine"), "after": d})
        if not radius(s) > radius(d):
            out.append({"what": "T574:step", "before": radius(d), "after": s})
    return out
# end T574


# T341
# Why a view is sparse (`GET /why`) and More detail from online at the world overview's zooms. Inside both maps, with the
# network off and then on (the online tile cache and the direct sources' block cache emptied first, with the app stopped, so
# nothing kept answers offline), the camera at z5.5 (the overview's own zooms), z6.5 (above the overview, below the maps'
# first zoom) and z12 (inside the maps), `GET /why` and `GET /online` are read once the view is
# at rest, the fetches behind it are done and, where the lookup sends the vector tile to the network, one was asked for (`lastVector`: `cause`
# goes by it; a view just moved to has none, and reads "no data here"). Asserted: every read has a `cause`; offline the
# overview answers z5.5 at once (`vector.serves` overview, the chip "from the world overview") and z6.5 is cut from it; online
# z5.5 is the online tile (kept, or fetching behind the overview) and the chip is not "no data here" at z6.5; at z12 a map
# answers (`cause` none). Saves the reads under `<raw>/t341-<net>-z<zoom>.json`.
T341_ZOOMS = [5.5, 6.5, 12]


def t341_lacks(why, net, zoom):
    """What `GET /why` does not have yet of a view just moved to, or None."""
    v = get(why, "online", "vector") or {}
    if v.get("serves") == "network" and not get(why, "online", "lastVector"):
        return "no vector tile of the view was asked for yet"
    if net == "on" and zoom < 6 and v.get("serves") != "cache" and not v.get("fetchBehind"):
        return f"the vector tile online is neither kept nor on its way: {v}"
    return None


def t341_collect(dev, raw_dir):
    out = {"reads": []}
    place = next(p for p in fx.PLACES if p["id"] == "inside-both")
    try:
        for net in ("off", "on"):
            out.setdefault("network", []).append(fx.network(dev, net == "on"))
            dev.call("/online/cache/clear", "POST", timeout=120)
            dev.adb("shell", "am", "force-stop", fx.PACKAGE, timeout=30)
            dev.runas("rm -rf cache/sources; true")
            cold(dev, f"t341/{net}")
            for z in T341_ZOOMS:
                dev.call(f"/camera?lat={place['lat']}&lon={place['lon']}&zoom={z}&bearing=0", "POST")
                view_ready(dev, f"t341/{net}/z{z}", (place["lat"], place["lon"], z), net == "on", quiet=True, limit=60.0,
                           lacks=lambda _on, z=z, net=net: t341_lacks(dev.call("/why")[1], net, z))
                _, why, e1 = dev.call("/why")
                _, on, e2 = dev.call("/online")
                r = {"network": net, "zoom": z, "errors": [e for e in (e1, e2) if e], "cause": get(why, "cause"),
                     "vector": get(why, "online", "vector"), "lastVector": get(why, "online", "lastVector"),
                     "chip": get(on, "chip", "text"), "column": get(on, "chip", "column"),
                     "bytesLanded": get(why, "online", "bytesLanded")}
                if raw_dir:
                    with open(os.path.join(raw_dir, f"t341-{net}-z{z}.json"), "w", encoding="utf-8", newline="\n") as fh:
                        json.dump({"why": why, "online": on}, fh, indent=1)
                out["reads"].append(r)
    except Exception as e:
        out["error"] = f"{type(e).__name__}: {e}"[:300]
    return out


def t341_assertions(table):
    out = []
    t = table.get("t341")
    if not t:
        return out  # not run: the phases failed before it, or a table from before T341
    if t.get("error"):
        out.append({"what": "T341:error", "error": t["error"]})
    for r in t.get("reads") or []:
        row = f"{r['network']}/z{r['zoom']}"
        serves = (r.get("vector") or {}).get("serves")
        if r.get("errors") or not r.get("cause"):
            out.append({"what": "T341:unread", "row": row, "errors": r.get("errors")})
            continue
        if r["network"] == "off" and r["zoom"] < 6 and (serves != "overview" or r.get("column") != "world"):
            out.append({"what": "T341:overview-offline", "row": row, "serves": serves, "chip": r.get("chip")})
        if r["network"] == "off" and 6 <= r["zoom"] < 8 and r.get("cause") != "above-overview-top":
            out.append({"what": "T341:cut-from-overview", "row": row, "cause": r.get("cause")})
        if r["network"] == "on" and r["zoom"] < 6 and not (serves == "cache" or (r.get("vector") or {}).get("fetchBehind")):
            out.append({"what": "T341:overview-online", "row": row, "vector": r.get("vector")})
        if r["network"] == "on" and 6 <= r["zoom"] < 8 and r.get("column") == "no_data":
            out.append({"what": "T341:chip-no-data", "row": row, "chip": r.get("chip"), "lastVector": r.get("lastVector")})
        if r["zoom"] >= 8 and r.get("cause") not in ("none", "relief-off"):
            out.append({"what": "T341:map-cause", "row": row, "cause": r.get("cause")})
    return out
# end T341


# T354
# ADR 0066's lookup (`GET /holdings`) against what `/why`, `/horizon` and `/panorama` name, at all four places. With the network off and a cold start (the online tile cache and the direct sources'
# block cache emptied first, the app stopped for the second), so only the two maps answer: at each place the camera at ZOOM, then `GET /holdings` and `GET /why` (both for that point and zoom), "Sky from here" and
# the Panorama with `?wait=`. Asserted per row: every read answered; `/why`'s `answersVector` and `answersDem` name the
# lookup's `tilePathServes`, which (no cache, no area here) is its `serves`; the lookup's elevation members agree with the
# order the Horizon view's and the Panorama's terrain read took its maps in (the maps both name, in the same order); where
# a map's box holds the place, the lookup's `readZoom` is the Horizon's zoom; T565b (ADR 0089 item 5): inside both maps the
# pick of the elevation's block (a z13 tile, inside the fine map's box) is the fine map, which is complete to z14 there, and
# that of the map's block (a z11 tile, wider than the fine map, so only the wide one holds all of it) the wide map; the copy
# picked is the one that serves, with the step that chose it named. T589: until no map could be the first, each was in turn. Nothing here reads the clock but the waits; it depends on no earlier part's state (it switches the network off,
# empties the caches and restarts itself), only on the fixture this part installed.
def t354_collect(dev, wait_ms, raw_dir):
    out = {"rows": []}
    try:
        out["network"] = fx.network(dev, False)
        dev.adb("shell", "am", "force-stop", fx.PACKAGE, timeout=30)
        dev.runas("rm -rf cache/sources; true")
        cold(dev, "t354")
        _, _, err = dev.call("/online/cache/clear", "POST", timeout=120)
        out["onlineCacheCleared"] = not err
        for place in fx.PLACES:
            lat, lon = place["lat"], place["lon"]
            row = {"place": place["id"], "inside": place["inside"], "errors": []}
            reads = {}

            def do(name, path, method="GET", timeout=60, keep=True, view=False):
                st, body, err = view_answer(dev, path, wait_ms, f"t354/{place['id']}") if view else dev.call(path, method, timeout=timeout)
                if err or body is None:
                    row["errors"].append({"read": name, "path": path.split("?")[0], "status": st, "error": err or "no JSON body"})
                if keep:
                    reads[name] = body
                    if raw_dir:
                        with open(os.path.join(raw_dir, f"t354-{place['id']}-{name}.json"), "w", encoding="utf-8", newline="\n") as fh:
                            json.dump({"path": path, "status": st, "error": err, "body": body}, fh, indent=1)
                return body

            do("camera", f"/camera?lat={lat}&lon={lon}&zoom={ZOOM}&bearing=0", "POST", keep=False)
            view_ready(dev, f"t354/{place['id']}", (lat, lon, ZOOM), False)
            h = do("holdings", f"/holdings?z={ZOOM}&lat={lat}&lon={lon}")
            w = do("why", f"/why?z={ZOOM}&lat={lat}&lon={lon}")
            do("horizonOpen", f"/horizon/ui?lat={lat}&lon={lon}", "POST", keep=False)
            hz = do("horizon", "/horizon", view=True)
            do("panoramaOpen", "/horizon/switch?to=panorama", "POST", keep=False)
            pn = do("panorama", "/panorama", view=True)
            do("mapBack", "/horizon/switch?to=map", "POST", keep=False)

            def role(r):
                return {"serves": get(h, r, "serves"), "tilePathServes": get(h, r, "tilePathServes"), "depth": get(h, r, "depth"),
                        "members": [x.get("name") for x in get(h, r, "members") or [] if isinstance(x, dict)],
                        "holds": [x.get("holds") for x in get(h, r, "members") or [] if isinstance(x, dict)],
                        "networkAdds": get(h, r, "network", "adds"),
                        "pick": {"copy": get(h, r, "pick", "copy"), "step": get(h, r, "pick", "step")}}  # T565b
            row.update(
                vector=role("vector"), dem=role("dem"), readZoom=get(h, "readZoom"),
                whyVector=[x.get("name") for x in get(w, "maps") or [] if isinstance(x, dict) and x.get("answersVector")],
                whyDem=[x.get("name") for x in get(w, "maps") or [] if isinstance(x, dict) and x.get("answersDem")],
                horizonMaps=get(hz, "horizon", "terrain", "maps"), horizonZoom=get(hz, "horizon", "zoom"),
                panoramaMaps=get(pn, "work", "terrain", "maps"),
            )
            out["rows"].append(row)
    except Exception as e:
        out["error"] = f"{type(e).__name__}: {e}"[:300]
    return out


def t354_assertions(table):
    out = []
    t = table.get("t354")
    if not isinstance(t, dict):
        return out  # not run: the phases failed before it, or a table from before T354
    if t.get("error"):
        out.append({"what": "T354:error", "error": t["error"]})
    rows = t.get("rows") or []
    if len(rows) != len(fx.PLACES):
        out.append({"what": "T354:rows", "rows": len(rows)})
    wide, fine = fx.MAPS[0]["name"], fx.MAPS[1]["name"]
    for r in rows:
        row = f"t354/{r.get('place')}"
        if r.get("errors"):
            out.append({"what": "T354:unread", "row": row, "errors": r.get("errors")})
            continue
        v, d = r.get("vector") or {}, r.get("dem") or {}
        for name, x in (("vector", v), ("dem", d)):
            if x.get("serves") != x.get("tilePathServes"):
                out.append({"what": f"T354:{name}-serves-tile-path", "row": row, "serves": x.get("serves"), "tilePath": x.get("tilePathServes")})
        if r.get("whyVector") != [m for m in [v.get("tilePathServes")] if m and m != "world"]:
            out.append({"what": "T354:why-vector", "row": row, "why": r.get("whyVector"), "holdings": v.get("tilePathServes")})
        if r.get("whyDem") != [m for m in [d.get("tilePathServes")] if m]:
            out.append({"what": "T354:why-dem", "row": row, "why": r.get("whyDem"), "holdings": d.get("tilePathServes")})
        members = d.get("members") or []
        for view in ("horizon", "panorama"):
            maps = r.get(f"{view}Maps") or []
            if [m for m in maps if m in members] != [m for m in members if m in maps]:
                out.append({"what": f"T354:{view}-order", "row": row, view: maps, "holdings": members})
        if r.get("inside") and r.get("readZoom") != r.get("horizonZoom"):
            out.append({"what": "T354:read-zoom", "row": row, "holdings": r.get("readZoom"), "horizon": r.get("horizonZoom")})
        if r.get("place") == "inside-both" and (v.get("serves") != wide or d.get("serves") != fine):  # T565b: was the fine map for both
            out.append({"what": "T354:fine-inside", "row": row, "vector": v.get("serves"), "dem": d.get("serves")})
        if r.get("place") == "inside-both":  # T565b
            for name, x in (("vector", v), ("dem", d)):
                p = x.get("pick") or {}
                if not str(p.get("copy")).startswith(f"map:{x.get('serves')}@") or not p.get("step"):
                    out.append({"what": f"T354:{name}-pick", "row": row, "serves": x.get("serves"), "pick": p})
    return out
# end T354


# T356
# What the phone holds, ranked by depth (ADR 0066 decision 1), in the tile paths and the downloads' skip. A local stub
# server (this script, on the host, reached as 10.0.2.2) serves synthetic elevation tiles (a smooth made-up surface, no
# place's data) and no vector tiles; the phone's server is set to it, and a corridor at `wide-only` (inside the coarse map,
# whose elevation stops at z11) is downloaded at z10 to z15. Asserted: the download fetched its z12 to z15 elevation from
# the stub (before T356 a map's overzoom skipped it); then, in airplane mode with the
# server still set and again with no source set (server cleared, direct reading off), after a cold start: `GET /holdings` at
# the place names the area as what serves the z15 elevation tile and as the tile path's (`tilePathServes`); with the camera
# at z15 the request log names the area (`area:<name>`) for the elevation and contour tiles there, and no z15 tile of the
# place is a 404. Pinned: the online tile cache is emptied first; the settings it changes (server, direct reading, the
# network) are read first and put back, and the area is deleted, at the end; nothing reads the clock but the waits. It
# depends on no earlier part, only on the fixture this part installed.
T356_AREA = "t356-held"
T356_LINE = "46.726,-121.566;46.734,-121.554"  # at the fixture's wide-only place, inside the coarse map only


def t356_png(z, x, y, size=256):
    """A synthetic Terrarium tile: a smooth surface of global pixel position (no place's data), the same across zooms."""
    import math
    import struct
    import zlib
    rows = []
    scale = 2.0 ** (15 - z)
    for j in range(size):
        gy = (y * size + j) * scale
        row = bytearray([0])
        for i in range(size):
            gx = (x * size + i) * scale
            e = 1200.0 + 250.0 * math.sin(gx / 700.0) * math.cos(gy / 900.0)
            v = e + 32768.0
            row += bytes((int(v // 256) & 255, int(v) & 255, int((v - int(v)) * 256) & 255))
        rows.append(bytes(row))

    def chunk(t, d):
        return struct.pack(">I", len(d)) + t + d + struct.pack(">I", zlib.crc32(t + d) & 0xffffffff)
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", size, size, 8, 2, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(b"".join(rows), 6)) + chunk(b"IEND", b""))


def t356_stub():
    """The stub server on a free host port: `/live/info`, `/dem/z/x/y.png` (synthetic), 404 for the rest; (server, port, log)."""
    import re
    import threading
    from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
    log = []

    class H(BaseHTTPRequestHandler):
        def log_message(self, *a):
            pass

        def reply(self, code, body=b"", ctype="application/octet-stream"):
            self.send_response(code)
            self.send_header("Content-Type", ctype)
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            if body:
                self.wfile.write(body)
            log.append({"path": self.path.split("?")[0], "status": code})

        def do_POST(self):  # no /area manifest: the phone makes it
            self.reply(404)

        def do_GET(self):
            p = self.path.split("?")[0]
            if p == "/live/info":
                return self.reply(200, json.dumps({"demMinZoom": 6, "demMaxZoom": 15, "osmMaxZoom": 14}).encode(), "application/json")
            m = re.match(r"^/dem/(\d+)/(\d+)/(\d+)\.png$", p)
            if m and 6 <= int(m.group(1)) <= 15:
                return self.reply(200, t356_png(*(int(g) for g in m.groups())), "image/png")
            return self.reply(404)

    class Stub(ThreadingHTTPServer):
        # The map asks for a view's tiles at once; with the default queue of 5 a connect waited up to 1.6 s on a quiet PC, and the app
        # gives a connect 3 s, then skips the server for 5 s and fails every fetch that waits.
        daemon_threads, request_queue_size = True, 128

    srv = Stub(("127.0.0.1", 0), H)
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    return srv, srv.server_address[1], log


def t356_tile(z, lat, lon):
    import math
    n = 2 ** z
    return z, int((lon + 180.0) / 360.0 * n), int((1.0 - math.asinh(math.tan(math.radians(lat))) / math.pi) / 2.0 * n)


def t356_here(lines, total_before, total_after, lat, lon):
    """The request log's lines since `total_before` for the elevation, contour and shade tiles at z15 within one tile of the place."""
    new = lines[-(total_after - total_before):] if total_after > total_before else []
    _, cx, cy = t356_tile(15, lat, lon)
    here = []
    for line in new:
        parts = line.get("path", "").split("/")
        if len(parts) > 4 and parts[1] in ("dem", "contours", "shade") and parts[2] == "15":
            tx, ty = int(parts[3]), int(parts[4].split(".")[0])
            if abs(tx - cx) <= 1 and abs(ty - cy) <= 1:
                here.append({"kind": parts[1], "tile": f"15/{tx}/{ty}", "pack": line.get("pack"), "status": line.get("status")})
    return here


def t356_collect(dev, raw_dir):
    out = {"phases": []}
    place = next(p for p in fx.PLACES if p["id"] == "wide-only")
    lat, lon = place["lat"], place["lon"]
    _, s0, _ = dev.call("/settings")
    _, d0, _ = dev.call("/firstrun/direct")
    server0 = (s0 or {}).get("server") or ""
    direct0 = bool((d0 or {}).get("enabled"))
    out["before"] = {"serverSet": bool(server0), "direct": direct0}
    srv, port, log = t356_stub()
    area_id = None

    def save(name, body):
        if raw_dir:
            with open(os.path.join(raw_dir, f"t356-{name}.json"), "w", encoding="utf-8", newline="\n") as fh:
                json.dump(body, fh, indent=1)

    try:
        fx.network(dev, True)
        dev.call("/online/cache/clear", "POST", timeout=120)
        dev.call("/settings?server=" + urllib.parse.quote(f"http://10.0.2.2:{port}", safe=""), "POST")
        source_ready(dev, f"http://10.0.2.2:{port}", "t356")
        _, started, err = dev.call(f"/areas/download?line={T356_LINE}&bufferM=300&minZoom=10&maxZoom=15&name={T356_AREA}", "POST", timeout=60)
        area_id = get(started, "download", "id") or get(started, "queued")
        t0, dl = time.time(), None
        while time.time() - t0 < 300:
            _, dl, _ = dev.call("/areas/download")  # T573a: until the loop begins, the job there is another area's
            if get(dl, "id") == area_id and get(dl, "state") in ("done", "failed", "partial", "cancelled"):
                break
            time.sleep(2.0)
        save("download", dl)
        dem = [z for z, x, y in (map(int, e["path"][5:-4].split("/")) for e in list(log) if e["path"].startswith("/dem/") and e["status"] == 200)
               if abs(x - t356_tile(z, lat, lon)[1]) <= 2 and abs(y - t356_tile(z, lat, lon)[2]) <= 2]  # the corridor's, not a view's elsewhere
        out["download"] = {"error": err, "id": area_id, "state": get(dl, "state"), "planned": get(dl, "planned"), "fetched": get(dl, "fetched"),
                           "failed": get(dl, "failed"),
                           "demFetchedByZoom": {str(z): dem.count(z) for z in sorted(set(dem))}}
        for name, source in (("airplane", True), ("no-source", False)):
            fx.network(dev, False)
            if not source:
                dev.call("/settings?server=", "POST")
                dev.call("/firstrun/direct?on=0", "POST")
            cold(dev, f"t356/{name}")
            ph = {"phase": name}
            _, h, e1 = dev.call(f"/holdings?z=14.5&lat={lat}&lon={lon}")
            save(f"{name}-holdings", h)
            ph["dem"] = {"serves": get(h, "dem", "serves"), "tilePathServes": get(h, "dem", "tilePathServes"), "tile": get(h, "dem", "tile")}
            dev.call(f"/camera?lat={lat + 0.3}&lon={lon}&zoom=10&bearing=0", "POST")
            view_ready(dev, f"t356/{name}, away", (lat + 0.3, lon, 10), False)
            _, pre, _ = dev.call("/stats/requests?limit=1")
            dev.call(f"/camera?lat={lat}&lon={lon}&zoom=15&bearing=0", "POST")

            def here(req):
                return t356_here((req or {}).get("lines") or [], (pre or {}).get("total", 0), (req or {}).get("total", 0), lat, lon)

            def tiles(_on):
                kinds = {x["kind"] for x in here(dev.call("/stats/requests?limit=1500")[1])}
                return None if {"dem", "contours"} <= kinds else f"of the z15 tiles there only {sorted(kinds)} came"
            view_ready(dev, f"t356/{name}", (lat, lon, 15), False, lacks=tiles, limit=60.0)
            _, req, e2 = dev.call("/stats/requests?limit=1500")
            ph["errors"] = [e for e in (e1, e2) if e]
            ph["z15Here"] = here(req)
            save(f"{name}-z15", ph["z15Here"])
            out["phases"].append(ph)
    except Exception as e:
        out["error"] = f"{type(e).__name__}: {e}"[:300]
    finally:
        try:
            if area_id:
                dev.call(f"/areas/{area_id}", "DELETE")
            fx.network(dev, True)
            dev.call("/settings?server=" + urllib.parse.quote(server0, safe=""), "POST")
            dev.call(f"/firstrun/direct?on={1 if direct0 else 0}", "POST")
        except Exception as e:
            out["restoreError"] = f"{type(e).__name__}: {e}"[:300]
        srv.shutdown()
    return out


def t356_assertions(table):
    out = []
    t = table.get("t356")
    if not isinstance(t, dict):
        return out  # not run: the phases failed before it, or a table from before T356
    for k in ("error", "restoreError"):
        if t.get(k):
            out.append({"what": f"T356:{k}", "error": t[k]})
    d = t.get("download") or {}
    by = {int(z): n for z, n in (d.get("demFetchedByZoom") or {}).items()}
    if d.get("state") != "done" or any(by.get(z, 0) == 0 for z in (12, 13, 14, 15)):
        out.append({"what": "T356:download-skip", "download": d})
    for ph in t.get("phases") or []:
        row = f"t356/{ph.get('phase')}"
        if ph.get("errors"):
            out.append({"what": "T356:unread", "row": row, "errors": ph["errors"]})
            continue
        dem = ph.get("dem") or {}
        if dem.get("serves") != T356_AREA or dem.get("tilePathServes") != T356_AREA:
            out.append({"what": "T356:holdings", "row": row, "dem": dem})
        here = ph.get("z15Here") or []
        kinds = {h["kind"] for h in here if h.get("pack") == f"area:{T356_AREA}" and h.get("status") == 200}
        if "dem" not in kinds or "contours" not in kinds:
            out.append({"what": "T356:request-log", "row": row, "z15": here[:12]})
        if any(h.get("status") == 404 for h in here):
            out.append({"what": "T356:z15-404", "row": row, "z15": [h for h in here if h.get("status") == 404][:6]})
    if len(t.get("phases") or []) != 2 and not t.get("error"):
        out.append({"what": "T356:phases", "phases": len(t.get("phases") or [])})
    return out
# end T356


# T368
# The network where it is finer, behind what the phone holds (ADR 0066 decision 2). T356's stub (synthetic elevation to z15,
# declaring demMaxZoom 15; no vector tiles) is set as the server, the online tile cache emptied and the app restarted, then
# the camera put at z14 at `wide-only` (inside the coarse map, whose elevation stops at z11), with More detail from online on
# and then off (each after a cold start). Asserted with it on: elevation tiles were fetched behind the map (`GET /online`
# `behind.dem`: started, all landed or failed, none in flight at the end), at least one refresh was made and none ended
# early or was skipped, `GET /holdings` names the cache as what serves the z14 point's elevation tile, and the request log
# has z15 elevation tiles of the place answered from the map first and then from `cache` (the refresh). With it off: nothing
# was fetched behind and the coarse map serves. Pinned: the cache emptied and a cold start per phase, the camera moved away
# before each restart (the view kept at rest is not the one read); the settings it changes (server, direct reading,
# onlineDetail) read first and put back. It reads the clock only in its waits (the refresh is held until the camera rests and
# the batch settles: up to 60 s for `behind.dem` to show nothing in flight or waiting and no refresh running); it depends on
# no earlier part, only on the fixture this part installed.
# T628: in the phase with it on, the first connect for a z15 elevation tile takes 4 s (`POST /debug/online/slow-connect`: the stub's system accepts
# every connection at once, so it cannot hold one back). Asserted: it was met, that one fetch failed, every one that failed was asked for again,
# and the rest landed: no tile is lost, and the point's tile is the finer one as above.
# When a check of a phase fails, the phase keeps why its fetches did (`fetcher`: `lastError`, `recentErrors`, `backoffSkips`; `failures`:
# when the app noted a failed request, read once a second) and the emulator's log since the phase's restart (raw/t368-detail<n>-logcat.txt).
def t368_failure(seen, on, now):
    """Adds to `seen` the failed request `/online`'s answer `on` tells of, if it is a new one: the PC's time of it, the text, the counts."""
    f = get(on, "fetcher") or {}
    if f.get("msSinceFailure") is None or (seen and seen[-1]["errors"] == f.get("errors")):
        return
    seen.append({"at": round(now - f["msSinceFailure"] / 1000.0, 1), "errors": f.get("errors"), "lastError": f.get("lastError"),
                 "backoffMs": f.get("backoffMs"), "backoffSkips": f.get("backoffSkips")})


def t368_behind(dev, what, max_s=60.0, failures=None):
    """The fetches behind the view at rest, 8 s after the move at the earliest: `GET /online`'s `behind`."""
    t0, b, why = time.time(), None, None
    while time.time() - t0 < max_s:
        _, on, _ = dev.call("/online")
        if failures is not None:
            t368_failure(failures, on, time.time())
        b, why = get(on, "behind") or {}, behind_busy(on)
        # T467: and none deferred (`deferred`: fetches waiting for the launch's map to be fully loaded); on a busy host the map took
        # past 8 s (8 tiles pending at 8.3 s), so the read ended before any fetch started (started 0, deferred 39)
        if not why and time.time() - t0 > 8.0:
            break
        time.sleep(1.0)
    noted(dev, f"the fetches behind the view, {what}", why, time.time() - t0)
    return b


T368_SLOW_MS = 4000  # T628: past the 3 s the app gives a connect


def t368_collect(dev, raw_dir):
    out = {"phases": []}
    place = next(p for p in fx.PLACES if p["id"] == "wide-only")
    lat, lon = place["lat"], place["lon"]
    _, s0, _ = dev.call("/settings")
    _, d0, _ = dev.call("/firstrun/direct")
    server0 = (s0 or {}).get("server") or ""
    direct0 = bool((d0 or {}).get("enabled"))
    detail0 = (s0 or {}).get("onlineDetail")
    srv, port, log = t356_stub()
    try:
        fx.network(dev, True)
        dev.call("/firstrun/direct?on=0", "POST")
        dev.call("/settings?server=" + urllib.parse.quote(f"http://10.0.2.2:{port}", safe=""), "POST")
        source_ready(dev, f"http://10.0.2.2:{port}", "t368")
        for detail in (1, 0):
            dev.call(f"/settings?onlineDetail={detail}", "POST")
            dev.call("/camera?lat=46.85&lon=-121.76&zoom=9&bearing=0", "POST")
            view_ready(dev, f"t368/{detail}, away", (46.85, -121.76, 9))
            dev.call("/online/cache/clear", "POST", timeout=120)
            since = fx.ad.device_now(dev.exe, dev.serial)
            cold(dev, f"t368/{detail}")
            before = t368_behind(dev, f"t368/{detail}, the start's view").get("dem") or {}  # its own fetches are not the ones counted
            _, pre, _ = dev.call("/stats/requests?limit=1")
            asked0 = get(dev.call("/online")[1], "behind", "askedAgain") or 0
            if detail:
                dev.call(f"/debug/online/slow-connect?ms={T368_SLOW_MS}&path=/dem/15/", "POST")
            dev.call(f"/camera?lat={lat}&lon={lon}&zoom=14&bearing=0", "POST")
            failures = []
            b = t368_behind(dev, f"t368/{detail}", failures=failures)
            slow = dev.call("/debug/online/slow-connect")[1] if detail else None
            _, on1, _ = dev.call("/online")
            _, req, e1 = dev.call("/stats/requests?limit=1500")
            _, h, e2 = dev.call(f"/holdings?z=14&lat={lat}&lon={lon}")
            d = (b or {}).get("dem") or {}
            ph = {"onlineDetail": detail, "errors": [e for e in (e1, e2) if e],
                  "started": (d.get("started") or 0) - (before.get("started") or 0), "landed": (d.get("landed") or 0) - (before.get("landed") or 0),
                  "failed": (d.get("failed") or 0) - (before.get("failed") or 0), "inFlight": d.get("inFlight"), "waiting": d.get("waiting"),
                  "refreshes": (d.get("refreshes") or 0) - (before.get("refreshes") or 0),
                  "recent": [r for r in ((b or {}).get("recent") or []) if r.get("ended") or r.get("skipped")][-4:],
                  "askedAgain": (get(b, "askedAgain") or 0) - asked0, "slow": get(slow, "met"),
                  "serves": get(h, "dem", "serves"), "failures": failures,
                  "fetcher": {k: get(on1, "fetcher", k) for k in ("errors", "backoffSkips", "lastError", "recentErrors")}}
            req = req or {}
            new = (req.get("lines") or [])[-max(0, req.get("total", 0) - (pre or {}).get("total", 0)):]
            _, cx, cy = t356_tile(15, lat, lon)
            seen = {}
            for line in new:
                parts = line.get("path", "").split("?")[0].split("/")
                if len(parts) > 4 and parts[1] == "dem" and parts[2] == "15" and line.get("status") == 200:
                    tx, ty = int(parts[3]), int(parts[4].split(".")[0])
                    if abs(tx - cx) <= 2 and abs(ty - cy) <= 3:
                        seen.setdefault(f"{tx}/{ty}", []).append(line.get("pack"))
            ph["z15"] = seen
            ph["upgraded"] = sum(1 for v in seen.values() if v and v[0] != "cache" and "cache" in v[1:])
            if raw_dir:
                with open(os.path.join(raw_dir, f"t368-detail{detail}.json"), "w", encoding="utf-8", newline="\n") as fh:
                    json.dump({"behind": b, "holdings": h, "z15": seen}, fh, indent=1)
            out["phases"].append(ph)
            if raw_dir and t368_phase_red(ph):
                _, text = dev.adb("logcat", "-d", "-v", "time", *(("-t", since) if since else ()), timeout=60)
                ph["logcat"] = f"t368-detail{detail}-logcat.txt"
                with open(os.path.join(raw_dir, ph["logcat"]), "w", encoding="utf-8", newline="\n") as fh:
                    fh.write(text)
    except Exception as e:
        out["error"] = f"{type(e).__name__}: {e}"[:300]
    finally:
        try:
            dev.call("/debug/online/slow-connect?ms=0", "POST")
            dev.call("/settings?server=" + urllib.parse.quote(server0, safe=""), "POST")
            dev.call(f"/firstrun/direct?on={1 if direct0 else 0}", "POST")
            dev.call(f"/settings?onlineDetail={0 if detail0 in (False, 0, '0') else 1}", "POST")
        except Exception as e:
            out["restoreError"] = f"{type(e).__name__}: {e}"[:300]
        srv.shutdown()
    return out


def t368_phase_red(ph):
    """True when a check of this one phase fails (the other phase's absence is none of its own)."""
    return any(f["what"] != "T368:phases" for f in t368_assertions({"t368": {"phases": [ph]}}))


def t368_assertions(table):
    out = []
    t = table.get("t368")
    if not isinstance(t, dict):
        return out  # not run: the phases failed before it, or a table from before T368
    for k in ("error", "restoreError"):
        if t.get(k):
            out.append({"what": f"T368:{k}", "error": t[k]})
    phases = {p.get("onlineDetail"): p for p in t.get("phases") or []}
    if set(phases) != {0, 1} and not t.get("error"):
        out.append({"what": "T368:phases", "phases": sorted(phases)})
    on, off = phases.get(1), phases.get(0)
    for p in (on, off):
        if p and p.get("errors"):
            out.append({"what": "T368:unread", "onlineDetail": p["onlineDetail"], "errors": p["errors"]})
    if on:
        if not on.get("started") or on.get("landed", 0) + on.get("failed", 0) != on.get("started") or on.get("inFlight") or on.get("waiting"):
            out.append({"what": "T368:fetch-behind", "on": {k: on.get(k) for k in ("started", "landed", "failed", "inFlight", "waiting")}})
        if not on.get("slow"):
            out.append({"what": "T628:no-slow-connect"})
        elif not on.get("failed") or on["failed"] != on.get("askedAgain"):
            out.append({"what": "T628:tiles-lost", "on": {k: on.get(k) for k in ("slow", "failed", "askedAgain", "failures")}})
        if not on.get("refreshes") or on.get("recent"):
            out.append({"what": "T368:refresh", "refreshes": on.get("refreshes"), "endedOrSkipped": on.get("recent")})
        if on.get("serves") != "cache":
            out.append({"what": "T368:holdings-on", "serves": on.get("serves")})
        if not on.get("upgraded"):
            out.append({"what": "T368:upgraded", "z15": dict(list((on.get("z15") or {}).items())[:6])})
    if off:
        if off.get("started"):
            out.append({"what": "T368:setting-off-fetched", "started": off.get("started")})
        if off.get("serves") != "rainier-wide":
            out.append({"what": "T368:holdings-off", "serves": off.get("serves")})
    return out
# end T368


# T359
# The coverage readers take the lookup (ADR 0066 build task 5): the status chip, the map's "Download this area" button, search's
# coverage and the first-run rule, against `GET /holdings` (`tilePathServes`, what the tile paths serve). With the network off
# (airplane mode) and then on, each after the online tile cache and the direct sources' block cache are emptied with the app
# stopped (so nothing kept answers), at the four places at z12 (inside the maps' zooms) and z7.5 (the elevation from the maps,
# the map's roads below their first zoom), read `GET /online`, `GET /holdings` and `GET /firstrun`. Asserted per row: the
# chip's network test (`chip.network`) is the phase's (false in airplane mode); the chip says "on this phone" only where no
# tile is served by the cache and, online, a map serves the vector tile; where the cache serves a tile the chip does not say
# "on this phone"; online, where nothing on the phone serves the vector tile, the chip names the network (T341's z7.5 and
# T339's outside), and offline outside both maps it says "no data here"; the button is shown only online, and reads "Already
# on this phone" only where the chip says "on this phone"; the first-run card shows nowhere there, and the map's message is
# "outside" only offline outside both maps at z12 (`none` elsewhere; at z7.5 the view reaches the maps). The chip's word while a deeper tile is fetched behind a map:
# the map serves now, so the map's (`OnlineView.sourceOf`); a cached elevation tile at a zoom a map stores is the map's too
# (T368's rule; `GET /holdings` names the cache there, ranking it by the source's depth: T368's follow-up). Then search (`GET /search`, the index built first) for a name in
# the coarse map from a point inside it only (found, `vector`) and from outside both (a sentence, no `vector`), each phase.
# Last, offline with no server and the phone's own reading of the sources on (T342's and T332's follow-up): both maps removed,
# the phone holds no map: the first-run card shows. Pinned: it switches
# the network and restarts the app itself and empties the caches; the server and direct reading are read first and put back, the maps opened again; the clock only in its waits. It depends on no earlier part, only on the fixture this part installed.
T359_ZOOMS = [12, 7.5]
T359_SEARCH = "Longmire"  # in the coarse map's index (a public place in the Rainier fixture)


def t359_row(dev, place, net, zoom, raw_dir):
    lat, lon = place["lat"], place["lon"]
    dev.call(f"/camera?lat={lat}&lon={lon}&zoom={zoom}&bearing=0", "POST")
    view_ready(dev, f"t359/{net}/{place['id']}/z{zoom}", (lat, lon, zoom), net == "on", quiet=net == "on")
    if net == "no-map":
        card_shows(dev, "t359/no-map")
    _, on, e1 = dev.call("/online")
    _, h, e2 = dev.call(f"/holdings?z={zoom}&lat={lat}&lon={lon}")
    _, fr, e3 = dev.call("/firstrun")
    if raw_dir:
        with open(os.path.join(raw_dir, f"t359-{net}-{place['id']}-z{zoom}.json"), "w", encoding="utf-8", newline="\n") as fh:
            json.dump({"online": on, "holdings": h, "firstrun": fr}, fh, indent=1)
    c = get(on, "chip") or {}
    return {"network": net, "place": place["id"], "inside": place["inside"], "zoom": zoom, "errors": [e for e in (e1, e2, e3) if e],
            "chip": c.get("text"), "source": c.get("source"), "column": c.get("column"), "chipNetwork": c.get("network"),
            "served": c.get("served"),
            "button": {k: get(c, "download", k) for k in ("shown", "text", "enabled")}, "verdict": get(c, "held", "verdict"),
            "holdings": {r: {"serves": get(h, r, "serves"), "tilePathServes": get(h, r, "tilePathServes")} for r in ("vector", "dem")},
            "allowed": get(h, "online", "allowed"), "mapMessage": get(fr, "mapMessage"), "cardVisible": get(fr, "cardVisible"),
            "noPack": get(fr, "noPack")}


def t359_search(dev, net):
    dev.call("/search/build", "POST", timeout=120)

    def lacks():
        st = dev.call("/search/status")[1]
        return None if get(st, "index", "status") == "ready" else f"the index is {get(st, 'index', 'status')}"
    wait_until(dev, f"the search index, t359/{net}", lacks, 120.0)
    out = []
    for pid in ("wide-only", "outside"):
        p = next(x for x in fx.PLACES if x["id"] == pid)
        _, b, err = dev.call(f"/search?q={T359_SEARCH}&lat={p['lat']}&lon={p['lon']}&limit=3", timeout=120)
        out.append({"network": net, "place": pid, "error": err, "reason": get(b, "reason"), "coverage": get(b, "coverage"),
                    "sentence": get(b, "sentence"), "hits": [x.get("name") for x in (get(b, "hits") or []) if isinstance(x, dict)][:3]})
    return out


def t359_collect(dev, raw_dir):
    out = {"rows": [], "search": [], "noMap": []}
    wide, fine = fx.MAPS[0]["name"], fx.MAPS[1]["name"]
    _, s0, _ = dev.call("/settings")
    _, d0, _ = dev.call("/firstrun/direct")
    server0 = (s0 or {}).get("server") or ""
    direct0 = bool((d0 or {}).get("enabled"))
    try:
        for net in ("off", "on"):
            fx.network(dev, net == "on")
            dev.call("/online/cache/clear", "POST", timeout=120)
            dev.adb("shell", "am", "force-stop", fx.PACKAGE, timeout=30)
            dev.runas("rm -rf cache/sources; true")
            cold(dev, f"t359/{net}")
            for place in fx.PLACES:
                for z in T359_ZOOMS:
                    out["rows"].append(t359_row(dev, place, net, z, raw_dir))
            out["search"] += t359_search(dev, net)
        # Offline, no server, the phone's own reading on, both maps removed.
        fx.network(dev, False)
        dev.call("/settings?server=", "POST")
        dev.call("/firstrun/direct?on=1", "POST")
        out["removed"] = [map_out(dev, name) for name in (fine, wide)]
        cold(dev, "t359/no-map")
        out["noMap"].append(t359_row(dev, next(p for p in fx.PLACES if p["id"] == "outside"), "no-map", ZOOM, raw_dir))
    except Exception as e:
        out["error"] = f"{type(e).__name__}: {e}"[:300]
    finally:
        try:
            for name in (wide, fine):
                if name not in fx.read_maps(dev)["inUse"]:
                    map_in(dev, name)
            dev.call("/settings?server=" + urllib.parse.quote(server0, safe=""), "POST")
            dev.call(f"/firstrun/direct?on={1 if direct0 else 0}", "POST")
            fx.network(dev, True)
        except Exception as e:
            out["restoreError"] = f"{type(e).__name__}: {e}"[:300]
    return out


T359_PHONE = ("on this phone",)
T359_NETWORK = ("from your server", "from public sources", "from a nearby phone", "viewed earlier")


def t359_assertions(table):
    out = []
    t = table.get("t359")
    if not isinstance(t, dict):
        return out  # not run: the phases failed before it, or a table from before T359
    for k in ("error", "restoreError"):
        if t.get(k):
            out.append({"what": f"T359:{k}", "error": t[k]})
    rows = t.get("rows") or []
    if len(rows) != 2 * len(fx.PLACES) * len(T359_ZOOMS) and not t.get("error"):
        out.append({"what": "T359:rows", "rows": len(rows)})
    for r in rows:
        row = f"t359/{r['network']}/{r['place']}/z{r['zoom']}"
        if r.get("errors"):
            out.append({"what": "T359:unread", "row": row, "errors": r["errors"]})
            continue
        on = r["network"] == "on"
        hv, hd = (r.get("holdings") or {}).get("vector") or {}, (r.get("holdings") or {}).get("dem") or {}
        # A cached elevation tile at a zoom a map stores is the map's to the chip (T368's rule, `served.demSameDepth`).
        cache = hv.get("tilePathServes") == "cache" or (hd.get("tilePathServes") == "cache" and not (r.get("served") or {}).get("demSameDepth"))
        src, btn = r.get("source"), r.get("button") or {}
        if r.get("chipNetwork") is not on or r.get("allowed") is not on:
            out.append({"what": "T359:network-test", "row": row, "chip": r.get("chipNetwork"), "holdingsAllowed": r.get("allowed")})
        if src in T359_PHONE and (cache or (on and hv.get("tilePathServes") is None)):
            out.append({"what": "T359:on-phone-not-served", "row": row, "chip": r.get("chip"), "holdings": r.get("holdings")})
        if on and hv.get("tilePathServes") is None and src not in T359_NETWORK:
            out.append({"what": "T359:network-not-named", "row": row, "chip": r.get("chip"), "holdings": r.get("holdings")})
        outside = r["place"] == "outside" and r["zoom"] >= 8  # at z7.5 the view reaches the maps (the message says nothing then)
        if not on and outside and src != "no data here":
            out.append({"what": "T359:outside-offline", "row": row, "chip": r.get("chip")})
        if btn.get("shown") and not on:
            out.append({"what": "T359:button-offline", "row": row, "button": btn})
        if str(btn.get("text") or "").startswith("Already") and btn.get("shown") and src not in T359_PHONE:
            out.append({"what": "T359:already-not-on-phone", "row": row, "chip": r.get("chip"), "button": btn, "holdings": r.get("holdings")})
        want = "outside" if (not on and outside) else "none"
        if r.get("cardVisible") or r.get("noPack") or r.get("mapMessage") != want:
            out.append({"what": "T359:map-message", "row": row, "mapMessage": r.get("mapMessage"), "want": want, "card": r.get("cardVisible")})
    for s in t.get("search") or []:
        row = f"t359/search/{s['network']}/{s['place']}"
        if s.get("error"):
            out.append({"what": "T359:search-unread", "row": row, "error": s["error"]})
        elif s["place"] == "wide-only" and (s.get("reason") != "found" or T359_SEARCH not in (s.get("hits") or [])):
            out.append({"what": "T359:search-inside", "row": row, "search": s})
        elif s["place"] == "outside" and (s.get("coverage") == "vector" or not s.get("sentence")):
            out.append({"what": "T359:search-outside", "row": row, "search": s})
    if not t.get("error"):
        o = (t.get("noMap") or [{}])[0]
        if any(not x.get("ok") for x in t.get("removed") or [{}]):
            out.append({"what": "T359:not-removed", "removed": t.get("removed")})
        if o.get("mapMessage") != "nothingHeld" or not o.get("cardVisible"):
            out.append({"what": "T359:no-map-message", "mapMessage": o.get("mapMessage"), "card": o.get("cardVisible")})
    return out
# end T359


# T600
# The step `edge-trails`: an area kept as public tiles over the fine map's west edge (ADR 0089 item 5, for the map view alone).
# A stub server (this script, on the host, reached as 10.0.2.2) serves one made-up elevation tile everywhere and vector tiles of the public schema that
# hold one numbered road and no trail, at the version it is told; the wide map is removed, so the fine one and the area are the two
# copies. Read as the map reads them (`GET /osm/z/x/y.pbf`), offline, at the edge tiles of the place at z10, z12 and z14: each
# holds the area's road and the map's `path`, is `edge:rainier-fine+area:<name>` in the request log, and `GET /holdings` names the
# area for the tile there. The z14 tile east of it is the map's own: no road of the area's, though the map is smaller than a z11
# tile. "Download again" with nothing changed fetches 0 bytes. Then the stub's version changes and the area is downloaded again,
# slowly, while the z12 edge tile is asked for with the tag it got: 304 while nothing changed, one 200 with another tag and the
# new road once the area's tile came, 304 again. Pinned: the online cache emptied first; what it changes (server, direct
# reading, the wide map's switch, the network) read first and put back, the area deleted.
T600_AREA = "edge-trails"
T600_AT = (46.8076, -121.82)  # on rainier-fine's west edge, where a trail runs beside it
T600_RING = "46.795,-121.85;46.795,-121.80;46.825,-121.80;46.825,-121.85"
T600_ZOOMS = (10, 12, 14)


def t600_varint(n):
    out = bytearray()
    while n > 127:
        out.append(n & 127 | 128)
        n >>= 7
    return bytes(out + bytes([n]))


def t600_field(n, body):
    return t600_varint(n << 3 | 2) + t600_varint(len(body)) + body


def t600_tile(y, ref):
    """A vector tile of the public schema with one road, `ref`, straight across it at y."""
    zig = lambda v: v << 1 if v >= 0 else (-v << 1) - 1
    line = b"".join(t600_varint(v) for v in (9, zig(0), zig(y), 10, zig(4096), zig(0)))
    feature = t600_field(2, bytes([0, 0, 1, 1])) + b"\x18\x02" + t600_field(4, line)
    layer = t600_field(1, b"transportation") + t600_field(2, feature) + b"".join(t600_field(3, k) for k in (b"class", b"ref")) \
        + b"".join(t600_field(4, t600_field(1, v)) for v in (b"primary", ref.encode())) + b"\x28\x80\x20\x78\x02"
    return t600_field(3, layer)


def t600_fields(b):
    """(field, value) of a protobuf message: an int, or the bytes of a length-delimited field."""
    i = 0

    def varint():
        nonlocal i
        n = shift = 0
        while True:
            c = b[i]
            i += 1
            n |= (c & 127) << shift
            shift += 7
            if c < 128:
                return n
    while i < len(b):
        k = varint()
        if k & 7 == 0:
            yield k >> 3, varint()
        elif k & 7 == 2:
            n = varint()
            i += n
            yield k >> 3, b[i - n:i]
        else:
            i += {1: 8, 5: 4}[k & 7]


def t600_roads(tile):
    """What a vector tile's `transportation` layer holds: {class: features} and the refs."""
    classes, refs = {}, set()
    for f, layer in t600_fields(tile):
        parts = list(t600_fields(layer))
        if f != 3 or (1, b"transportation") not in parts:
            continue
        keys = [v.decode() for n, v in parts if n == 3]
        values = [next((x.decode() for m, x in t600_fields(v) if m == 1), None) for n, v in parts if n == 4]
        for n, feature in parts:
            if n != 2:
                continue
            tags = next((t600_varints(v) for m, v in t600_fields(feature) if m == 2), [])
            p = {keys[a]: values[c] for a, c in zip(tags[::2], tags[1::2])}
            classes[p.get("class")] = classes.get(p.get("class"), 0) + 1
            refs |= {p["ref"]} if p.get("ref") else set()
    return {"classes": classes, "refs": sorted(refs)}


def t600_varints(b):
    """The numbers of a packed field."""
    out, n, shift = [], 0, 0
    for c in b:
        n |= (c & 127) << shift
        shift += 7
        if c < 128:
            out.append(n)
            n = shift = 0
    return out


def t600_stub():
    """T356's stub with vector tiles, `/version` and a delay: (server, port, state); `state` is read at each request. Every
    elevation tile is the same made-up one (made once: a tile made for each kept a busy PC past the phone's timeout)."""
    import re
    srv, port, log = t356_stub()
    dem = t356_png(10, 0, 0)
    base = srv.RequestHandlerClass
    state = {"version": "a", "y": 1000, "ref": "S1", "delay": 0.0, "osm": 0, "t0": time.time(), "log": []}  # log: each request, seconds and path

    class H(base):
        def do_GET(self):
            p = self.path.split("?")[0]
            state["log"].append([round(time.time() - state["t0"], 2), p])
            if p == "/version":
                return self.reply(200, json.dumps({"dem": "1", "osm": state["version"]}).encode(), "application/json")
            if re.match(r"^/osm/\d+/\d+/\d+\.pbf$", p):
                time.sleep(state["delay"])
                state["osm"] += 1
                return self.reply(200, t600_tile(state["y"], state["ref"]), "application/x-protobuf")
            return self.reply(200, dem, "image/png") if p.startswith("/dem/") else base.do_GET(self)

    srv.RequestHandlerClass = H
    return srv, port, state


def t600_ask(dev, z, x, y, tag=None):
    """The map's own request for a vector tile: (status, body, ETag)."""
    import urllib.error
    import urllib.request
    req = urllib.request.Request(f"http://127.0.0.1:{dev.port}/osm/{z}/{x}/{y}.pbf?t={dev.token}", headers={"If-None-Match": tag} if tag else {})
    try:
        with urllib.request.urlopen(req, timeout=60) as r:
            return r.status, r.read(), r.headers.get("ETag")
    except urllib.error.HTTPError as e:
        return e.code, b"", e.headers.get("ETag")


def t600_default(dumpsys):
    """The phone's default network in `dumpsys connectivity`: (its number, its transport, whether it is validated); None without one."""
    import re
    m = re.search(r"Active default network: (\d+)", dumpsys)
    if not m:
        return None
    line = next((s for s in dumpsys.splitlines() if "NetworkAgentInfo{" in s and re.search(rf"network\{{{m.group(1)}\}}", s)), "")
    return m.group(1), "wifi" if re.search(r"ni\{WIFI|Transports: WIFI", line) else "other", "VALIDATED" in line


def t600_settled(dev, stub, wait_s=90.0):
    """Waits until the phone's network stands still: Wi-Fi (the emulator's own) the validated default for 5 s, and one tile request of the
    app at the stub since. A download that starts as Android goes over from mobile data to Wi-Fi is paused by the app within half a second."""
    t0, since, last, n = time.time(), None, None, 0
    while time.time() - t0 < wait_s:
        _, out = dev.shell("dumpsys connectivity", timeout=30)
        last = t600_default(out)
        if not last or last[1:] != ("wifi", True):
            since = None
        elif since is None or since[0] != last[0]:
            since = (last[0], time.time())
        elif time.time() - since[1] >= 5.0:
            before, n = stub["osm"], n + 1
            dev.call("/online/retry", "POST")
            t600_ask(dev, 14, 100, 5000 + n + int(t0) % 3000)  # far from the area, another tile each time
            if stub["osm"] > before:
                return {"ok": True, "network": last, "seconds": round(time.time() - t0, 1)}
        time.sleep(1.0)
    return {"ok": False, "network": last, "seconds": round(time.time() - t0, 1)}


def t600_collect(dev, raw_dir):
    out = {"tiles": [], "asks": []}
    lat, lon = T600_AT
    wide = fx.MAPS[0]["name"]
    _, s0, _ = dev.call("/settings")
    _, d0, _ = dev.call("/firstrun/direct")
    server0, direct0 = (s0 or {}).get("server") or "", bool((d0 or {}).get("enabled"))
    srv, port, stub = t600_stub()
    area_id, last = None, [None]  # the area, and how long its last download took: a new one starts a moment after it is asked for

    def ended(each=None):
        t0, dl = time.time(), None
        while time.time() - t0 < 300:
            if each:
                each()
            _, dl, _ = dev.call("/areas/download")
            # The app may put a country's rows of its own before or after it: ours is the one with the id.
            dl = next((d for d in [dl or {}] + list(get(dl, "recent") or []) if d.get("id") == area_id), None)
            took = get(dl, "elapsedMs") or get(dl, "ms")
            if get(dl, "state") in ("done", "failed", "partial", "cancelled") and took != last[0]:
                last[0] = took
                break
            time.sleep(0.3)
        return {k: get(dl, k) for k in ("state", "fetched", "bytes", "failed", "error")}

    def again():
        _, rows, _ = dev.call("/areas/rows")
        actions = next((r.get("actions") or [] for r in get(rows, "rows") or [] if r.get("recordId") == area_id), [])
        action = "Update" if "Update" in actions else "Download again"
        _, _, err = dev.call(f"/areas/rows/action?id=area:{area_id}&action={urllib.parse.quote(action)}", "POST")
        time.sleep(0.5)
        return {"action": action, "error": err}

    try:
        fx.network(dev, True)
        out["wideOut"] = map_out(dev, wide)
        if not out["wideOut"]["ok"]:
            raise RuntimeError(f"the wide map is still there: {out['wideOut']}")
        dev.call("/online/cache/clear", "POST", timeout=120)
        dev.call("/settings?server=" + urllib.parse.quote(f"http://10.0.2.2:{port}", safe=""), "POST")
        source_ready(dev, f"http://10.0.2.2:{port}", "edge-trails")
        out["settled"] = [t600_settled(dev, stub)]
        _, started, err = dev.call(f"/areas/download?ring={T600_RING}&detail=full&name={T600_AREA}", "POST", timeout=60)
        area_id = get(started, "download", "id") or get(started, "queued")
        out["download"] = dict(ended(), id=area_id, startError=err)
        fx.network(dev, False)
        for z in T600_ZOOMS + ("own",):
            own = z == "own"
            z, x, y = t356_tile(14 if own else z, lat, lon)
            x += own
            status, body, _ = t600_ask(dev, z, x, y)
            _, req, _ = dev.call("/stats/requests?limit=50")
            line = next((q for q in reversed((req or {}).get("lines") or []) if q.get("path") == f"/osm/{z}/{x}/{y}.pbf"), {})
            row = dict(t600_roads(body), tile=f"{z}/{x}/{y}", own=own, status=status, log=line.get("pack"))
            if not own:
                _, h, _ = dev.call(f"/holdings?z={z}&lat={lat}&lon={lon}")
                row["tilePathServes"] = get(h, "vector", "tilePathServes")
            out["tiles"].append(row)
        fx.network(dev, True)
        out["settled"].append(t600_settled(dev, stub))
        out["unchanged"] = dict(again(), **ended())
        # The area's tiles change, one every 0.2 s, while the edge tile is asked for with the tag it got.
        stub.update(version="b", y=3000, ref="S2", delay=0.2)
        cold(dev, "edge-trails")  # the source's version is read at the start
        source_ready(dev, f"http://10.0.2.2:{port}", "edge-trails, its new version")
        out["settled"].append(t600_settled(dev, stub))
        z, x, y = t356_tile(12, lat, lon)
        tag = [None]

        def ask():
            status, body, got = t600_ask(dev, z, x, y, tag[0])
            tag[0] = got or tag[0]
            out["asks"].append({"status": status, "tag": got, "refs": t600_roads(body)["refs"]})
        out["changed"] = dict(again(), **ended(ask))
    except Exception as e:
        out["error"] = f"{type(e).__name__}: {e}"[:300]
    finally:
        try:
            if area_id:
                dev.call(f"/areas/{area_id}", "DELETE")
            map_in(dev, wide)
            fx.network(dev, True)
            dev.call("/settings?server=" + urllib.parse.quote(server0, safe=""), "POST")
            dev.call(f"/firstrun/direct?on={1 if direct0 else 0}", "POST")
        except Exception as e:
            out["restoreError"] = f"{type(e).__name__}: {e}"[:300]
        srv.shutdown()
    out["requests"] = stub["log"]
    if raw_dir:
        with open(os.path.join(raw_dir, "edge-trails.json"), "w", encoding="utf-8", newline="\n") as fh:
            json.dump(out, fh, indent=1)
    return out


def t600_assertions(table):
    out = []
    t = table.get("edgeTrails")
    if not isinstance(t, dict):
        return out  # not run: the phases failed before it, or a table from before T600
    for k in ("error", "restoreError"):
        if t.get(k):
            out.append({"what": f"T600:{k}", "error": t[k]})
    if t.get("error"):
        return out
    for s in t.get("settled") or []:
        if not s.get("ok"):
            out.append({"what": "T600:network-unsettled", "settled": s})
    if get(t, "download", "state") != "done":
        out.append({"what": "T600:download", "download": t.get("download")})
    fine = fx.MAPS[1]["name"]
    if [r.get("own") for r in t.get("tiles") or []] != [False] * len(T600_ZOOMS) + [True]:
        out.append({"what": "T600:tiles", "tiles": len(t.get("tiles") or [])})
    for r in t.get("tiles") or []:
        has = "S1" in (r.get("refs") or []), bool((r.get("classes") or {}).get("path"))
        if r.get("own"):
            if r.get("status") != 200 or has[0] or r.get("log") != fine:
                out.append({"what": "T600:own-tile", "row": r})
        elif r.get("status") != 200 or has != (True, True) or r.get("log") != f"edge:{fine}+area:{T600_AREA}" or r.get("tilePathServes") != T600_AREA:
            out.append({"what": "T600:edge-tile", "row": r})
    if get(t, "unchanged", "state") != "done" or get(t, "unchanged", "bytes") != 0:
        out.append({"what": "T600:unchanged-fetched", "unchanged": t.get("unchanged")})
    asks = t.get("asks") or []
    drawn = [a for a in asks if a.get("status") == 200]
    same = [i for i, a in enumerate(asks) if a.get("status") == 304]
    second = next((i for i, a in enumerate(asks) if a.get("refs") == ["S2"]), None)
    if get(t, "changed", "state") != "done" or [a.get("refs") for a in drawn if a.get("tag")][:2] != [["S1"], ["S2"]] or second is None \
            or not any(i < second for i in same) or not any(i > second for i in same):
        out.append({"what": "T600:redraw", "changed": t.get("changed"), "asks": asks[:40]})
    return out
# end T600


def main(argv=None):
    ap = argparse.ArgumentParser(description="T339: the two-maps table (the sweep's part two-maps)")
    ap.add_argument("--serial", required=True)
    ap.add_argument("--port", type=int, default=8696)
    ap.add_argument("--out", default=os.path.join("out", "two-maps", "table.json"))
    ap.add_argument("--from", dest="from_dir", default="", help="a folder with the fixture built from the same recipe, copied instead of a build")
    ap.add_argument("--wait-ms", type=int, default=30000,
                    help="each view's ?wait= (default 30000: the online horizon outside both maps took 15 to 30 s on a task emulator)")
    ap.add_argument("--keep", action="store_true", help="leave the fixture installed at the end")
    a = ap.parse_args(argv)
    try:
        dev = fx.Device(a.serial, a.port)
        dev.connect()
        table = run(dev, a.out, a.wait_ms, a.from_dir or None, a.keep)
    except Exception as e:
        table = {"schema": 1, "part": "two-maps", "rows": [], "error": f"{type(e).__name__}: {e}"[:500]}
    table["failed"] = verdict(table)
    table["ok"] = not table["failed"]
    os.makedirs(os.path.dirname(a.out) or ".", exist_ok=True)
    with open(a.out, "w", encoding="utf-8", newline="\n") as fh:
        json.dump(table, fh, indent=1)
    print(json.dumps(table))
    return 0 if table["ok"] else 1


if __name__ == "__main__":
    sys.exit(main())
