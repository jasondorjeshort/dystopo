"""T589: what a device step does with the debug build's own maps, now that no map can be switched off (ADR 0089 item 12).

- `Aside`: with the app stopped, everything the phone holds of maps and areas is moved into a folder beside it, so a step starts on a
  phone that holds nothing; `back()` deletes what the step left and moves it back. A run killed in between, or a phone cut off (T635),
  is mended by the next `take()` or `back()`: the list of what was moved is on the disk first.
- `push_fixture`: the map files a step copies tiles from, in a folder the app never opens (`PackManager.fixtureFiles`).
- `import_map`: those files opened as a user opens a file: an area, whose map's name differs from the file's.
- `wait_settled`: until no map is on its way into the blocks any more. The answer of an import, an install or a start comes before that,
  and the maps are opened again when it is done: a view read meanwhile can come back empty (T591).

`adb` is a function (*args, timeout=) -> text, so both android-ui.py's and two-maps-fixture.py's devices fit. Tests: test_device_maps.py.
"""
import os
import time
import urllib.parse

ASIDE = "step-aside"
# What is moved: under files/, these; under no_backup/, all but what is not of maps (WorkManager's own database).
FILES = ("areas", "packs", "routing", "search")
NOT_MOVED = "androidx.work*"
FIXTURE = "rainier"  # the fixture's name in ?pack=


def take_script():
    """Run in the app's data folder with the app stopped. An aside that is there already is never written over. T635: the list ends with `.` and is on the disk
    before anything moves: a sweep's reboot cuts the emulator off, and what was written in the last half minute is gone then while the moves are kept."""
    return (f"[ ! -e {ASIDE} ] && mkdir -p {ASIDE}/files {ASIDE}/no_backup && "
            f"{{ for n in {' '.join(FILES)}; do [ -e files/$n ] && echo files/$n; done; "
            f"for p in no_backup/*; do case $p in no_backup/{NOT_MOVED}) ;; *) [ -e \"$p\" ] && echo \"$p\";; esac; done; echo .; }} > {ASIDE}/list && sync && "
            f"while read -r p; do [ \"$p\" = . ] || mv \"$p\" \"{ASIDE}/$p\" || exit 1; done < {ASIDE}/list && sync && echo taken")


def back_script():
    """The reverse. What is on the list and no longer aside is back already, and stays; anything else of maps is the step's. T635: whatever lies aside comes back,
    listed or not; without a whole list (no `.` at its end) nobody knows whose the rest is, and it stays. The aside goes when what came back is on the disk."""
    return (f"if [ -d {ASIDE} ]; then whole=; grep -qxF . {ASIDE}/list 2>/dev/null && whole=1; "
            f"for p in {' '.join('files/' + n for n in FILES)} no_backup/*; do case $p in no_backup/{NOT_MOVED}) continue;; esac; "
            f"if [ -e \"{ASIDE}/$p\" ] || {{ [ -n \"$whole\" ] && ! grep -qxF \"$p\" {ASIDE}/list; }}; then rm -rf \"$p\"; fi; done; "
            f"for a in {ASIDE}/files/* {ASIDE}/no_backup/*; do if [ -e \"$a\" ]; then mv \"$a\" \"${{a#{ASIDE}/}}\" || exit 1; fi; done; sync; fi; "
            f"rm -rf {ASIDE} && sync && echo back")


class Aside:
    def __init__(self, adb, package):
        self.adb, self.package = adb, package
        self.external = f"/sdcard/Android/data/{package}/files"

    def _run(self, script, word):
        self.adb("shell", "am", "force-stop", self.package, timeout=30)
        time.sleep(1)
        out = self.adb("shell", f"run-as {self.package} sh -c '{script}'", timeout=300)
        if word not in out.split():
            raise RuntimeError(f"the phone's maps, {word}: {out.strip()[-300:]}")

    def take(self):
        self.back()
        self.adb("shell", f"cd {self.external} && mkdir -p packs && mv packs {ASIDE}", timeout=60)
        self._run(take_script(), "taken")

    def back(self):
        self._run(back_script(), "back")
        self.adb("shell", f"cd {self.external} 2>/dev/null && [ -d {ASIDE} ] && rm -rf packs && mv {ASIDE} packs; sync; true", timeout=60)


def push_fixture(adb, package, dem, osm, name=FIXTURE):
    """The pair [dem], [osm] as `name` in the fixture folder (left there: 109 MB once for all the steps); {"dem", "osm"}: their paths on the device."""
    folder = f"/sdcard/Android/data/{package}/files/fixture/packs"
    adb("shell", f"mkdir -p {folder}", timeout=30)
    out = {}
    for role, src, dst in (("dem", dem, f"{name}-dem.pmtiles"), ("osm", osm, f"{name}-outdoors.pmtiles")):
        if not src:
            continue
        path = f"{folder}/{dst}"
        if adb("shell", f"stat -c %s {path} 2>/dev/null; true", timeout=30).strip() != str(os.path.getsize(src)):
            adb("push", src, path, timeout=900)
        out[role] = path
    adb("shell", f"chmod a+rw {folder}/*", timeout=30)
    return out


def import_map(call, paths, name=None, timeout=300):
    """`POST /packs/import`: the answer with `area` (its id) and `map` (its map's name, as the readers give it)."""
    q = "&".join(f"{k}={urllib.parse.quote(v, safe='')}" for k, v in {**paths, **({"name": name} if name else {})}.items())
    code, r = call("POST", f"/packs/import?{q}", timeout=timeout)
    if code != 200 or not (r or {}).get("area") or not r.get("map"):
        raise RuntimeError(f"POST /packs/import: {code} {str(r)[:300]}")
    return r


def remove_map(call, area, timeout=60):
    """The imported map's area deleted, and gone from the maps in use."""
    code, r = call("DELETE", f"/areas/{area}", timeout=300)
    if code != 200:
        raise RuntimeError(f"DELETE /areas/{area}: {code} {str(r)[:200]}")
    end = time.time() + timeout
    while any(a.get("id") == area for a in files_of(call)):
        if time.time() > end:
            raise RuntimeError(f"the map of {area} is still there {timeout} s after its area was deleted")
        time.sleep(0.5)


def files_of(call):
    return (call("GET", "/areas/files")[1] or {}).get("areas") or []


def unsettled(files, rows):
    """What the maps still wait for, from `GET /areas/files` and `GET /areas/rows`: (the reason or None, whether waiting longer is of no use)."""
    if not isinstance(files, dict) or not isinstance((rows or {}).get("rows"), list):
        return "GET /areas/files or GET /areas/rows gave no answer", False
    for a in files.get("areas") or []:
        for x in a.get("archives") or []:
            if not (x.get("first") or x.get("gone") or a.get("removed") or a.get("updating")):
                what = f"the {x.get('layer')} file of {a.get('name')} is not in the blocks"
                return (f"{what}: {x['stays']}", True) if x.get("stays") else (what, False)
    p = files.get("progress")
    if p:
        return f"{p.get('id')} is being read: {p.get('percent')} %", False
    if files.get("working"):
        return "a map's file is being worked on", False
    if (files.get("packs") or {}).get("hashing"):
        return f"the map file {files['packs']['hashing']} is being read through", False
    waits = [r["id"] for r in rows["rows"] if str(r.get("id")).startswith("pack:") and r.get("section") != "app"]
    return (f"{', '.join(waits)}: no area yet" if waits else None), False


def wait_settled(call, timeout=300.0):
    """Waits until every map is in the blocks and nothing is read, moved or tidied, in two looks a second apart: {"ok", "reason", "seconds"}."""
    t0, good = time.time(), 0
    while True:
        why, final = unsettled(call("GET", "/areas/files", timeout=30)[1], call("GET", "/areas/rows", timeout=30)[1])
        good = 0 if why else good + 1
        if good == 2 or final or time.time() - t0 >= timeout:
            return {"ok": good == 2, "reason": why or (None if good == 2 else "seen once only"), "seconds": round(time.time() - t0, 1)}
        time.sleep(1.0)


def maps_over(call, lat, lon):
    """The names of the maps in use whose box holds (lat, lon): the areas made of files (T585, T587), then the packs not moved yet."""
    def holds(b):
        return isinstance(b, list) and len(b) == 4 and b[0] <= lon <= b[2] and b[1] <= lat <= b[3]
    areas = [a["mount"] for a in files_of(call) if holds(a.get("box")) and not a.get("removed") and not a.get("updating")]
    rows = (call("GET", "/areas/rows")[1] or {}).get("rows") or []
    return list(dict.fromkeys(areas + [r["pack"] for r in rows if r.get("pack") and holds(r.get("bounds"))]))


def main(argv=None):
    """`back --serial S`: the phone's maps and areas back after a run that was killed."""
    import argparse
    import sys
    sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
    import android_debug as ad
    ap = argparse.ArgumentParser(description=main.__doc__)
    ap.add_argument("cmd", choices=["back"])
    ap.add_argument("--serial", required=True)
    a = ap.parse_args(argv)
    Aside(lambda *x, timeout=60: ad.adb(ad.adb_path(), a.serial, *x, timeout=timeout)[1], ad.DEBUG_PACKAGE).back()
    print('{"ok": true}')


if __name__ == "__main__":
    main()
