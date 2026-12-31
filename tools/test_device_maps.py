"""T589: tests of device_maps.py: the two shell scripts run in a folder made like the app's, no device needed."""
import os
import shutil
import subprocess
import sys
import tempfile

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import device_maps as dm  # noqa: E402

SH = shutil.which("sh") or shutil.which("bash")


def write(root, files):
    for p, text in files.items():
        os.makedirs(os.path.dirname(os.path.join(root, p)), exist_ok=True)
        with open(os.path.join(root, p), "w", encoding="utf-8") as f:
            f.write(text)


def read(root):
    out = {}
    for d, _, names in os.walk(root):
        for n in names:
            p = os.path.join(d, n)
            with open(p, encoding="utf-8") as f:
                out[os.path.relpath(p, root).replace("\\", "/")] = f.read()
    return out


def sh(root, script):
    return subprocess.run([SH, "-c", script], cwd=root, capture_output=True, text=True).stdout.split()


PHONE = {"files/areas/wants.json": "w", "files/packs/off": "o", "files/routes/kept.gpx": "r", "no_backup/blocks/a": "b", "no_backup/tiles.index": "i",
         "no_backup/androidx.work.workdb": "db"}
KEPT = {"files/routes/kept.gpx": "r", "no_backup/androidx.work.workdb": "db"}
STEP = {"files/areas/wants.json": "step", "files/search/shards/s": "step", "no_backup/blocks/z": "step", "no_backup/imports/q/area.json": "step"}
if SH:
    with tempfile.TemporaryDirectory() as d:
        write(d, PHONE)
        assert sh(d, dm.take_script()) == ["taken"]
        assert {k: v for k, v in read(d).items() if not k.startswith(dm.ASIDE)} == KEPT
        write(d, STEP)
        assert sh(d, dm.take_script()) == [], "an aside is written over"
        assert sh(d, dm.back_script()) == ["back"] and read(d) == PHONE, read(d)
        assert sh(d, dm.back_script()) == ["back"] and read(d) == PHONE, "a second time changes nothing"
        # killed while taking: the list is written, one thing is moved, the rest lies where it was
        sh(d, dm.take_script())
        os.replace(os.path.join(d, dm.ASIDE, "files", "areas"), os.path.join(d, "files", "areas"))
        assert sh(d, dm.back_script()) == ["back"] and read(d) == PHONE, read(d)
        # killed while putting back: one thing is back, the step's others are still there
        sh(d, dm.take_script())
        write(d, STEP)
        shutil.rmtree(os.path.join(d, "no_backup", "blocks"))
        os.replace(os.path.join(d, dm.ASIDE, "no_backup", "blocks"), os.path.join(d, "no_backup", "blocks"))
        assert sh(d, dm.back_script()) == ["back"] and read(d) == PHONE, read(d)
        # T635: the emulator was cut off within half a minute of the taking, before the list's text was on its disk: the moves are there, the list is empty or not there.
        for lost in (lambda f: open(f, "w").close(), os.remove):
            sh(d, dm.take_script())
            lost(os.path.join(d, dm.ASIDE, "list"))
            write(d, STEP)
            assert sh(d, dm.back_script()) == ["back"], "the maps aside must come back whatever the list says"
            assert {k: v for k, v in read(d).items() if k in PHONE} == PHONE and dm.ASIDE not in os.listdir(d), read(d)
            shutil.rmtree(d, ignore_errors=True)
            write(d, PHONE)
    with tempfile.TemporaryDirectory() as d:  # a phone with nothing
        write(d, KEPT)
        assert sh(d, dm.take_script()) == ["taken"]
        write(d, STEP)
        assert sh(d, dm.back_script()) == ["back"] and read(d) == KEPT, read(d)
take, back = dm.take_script(), dm.back_script()
assert take.index("sync") < take.index("mv ") and take.rindex("sync") > take.index("mv "), "the list is on the disk before anything moves, and the moves before the step begins"
assert back.index("mv ") < back.index("sync") < back.rindex(f"rm -rf {dm.ASIDE}") < back.rindex("sync"), "what came back is on the disk before the list goes"
assert "'" not in dm.take_script() + dm.back_script(), "the scripts go to run-as in single quotes"

ANSWERS = {"/areas/files": {"areas": [{"id": "a1", "mount": "rainier (file)", "box": [-122, 46, -121, 47]}, {"id": "a2", "mount": "gone (file)", "box": [-122, 46, -121, 47], "removed": True},
                                      {"id": "a3", "mount": "far (file)", "box": [6, 45, 7, 46]}]},
           "/areas/rows": {"rows": [{"pack": "wide", "bounds": [-123, 45, -120, 48]}, {"id": "area:a1", "bounds": [-122, 46, -121, 47]}, {"pack": "x", "bounds": None}]}}
assert dm.maps_over(lambda m, p, **k: (200, ANSWERS[p]), 46.78, -121.73) == ["rainier (file)", "wide"]

# T591: the waiting for the maps: each state that opens them again, then two good looks; a file that stays out ends it at once.
AREA = {"id": "a1", "name": "Rainier", "archives": [{"layer": "dem", "first": {"at": 1}}, {"layer": "osm", "first": {"at": 1}}]}
REST = {"progress": None, "working": False, "packs": {"hashing": None}, "areas": [AREA, {"name": "gone", "removed": True, "archives": [{"layer": "dem"}]}]}
STATES = [(None, {"rows": []}), (dict(REST, packs={"hashing": "wide"}), {"rows": [{"id": "pack:wide"}]}), (dict(REST, areas=[]), {"rows": [{"id": "pack:fine"}]}),
          (dict(REST, areas=[dict(AREA, archives=[{"layer": "osm"}])]), {"rows": []}), (dict(REST, working=True), {"rows": []}),
          (dict(REST, progress={"id": "a1", "percent": 65}), {"rows": []})]
SAID = ["no answer", "hashing", "pack:fine: no area yet", "the osm file of Rainier is not in the blocks", "worked on", "65 %"]
for (files, rows), said in zip(STATES, SAID):
    why = dm.unsettled(files, rows)
    assert (said in why[0] or said == "hashing" and "wide" in why[0]) and why[1] is False, (said, why)
assert dm.unsettled(REST, {"rows": [{"id": "pack:world", "section": "app"}, {"id": "area:a1"}]}) == (None, False)


def settled(looks, timeout=300):
    now, real, i = [0.0], (dm.time.time, dm.time.sleep), [0]
    dm.time.time, dm.time.sleep = (lambda: now[0]), (lambda s: now.__setitem__(0, now[0] + s))

    def call(_method, path, **_k):
        files, rows = looks[min(i[0], len(looks) - 1)]
        i[0] += path == "/areas/rows"
        return 200, files if path == "/areas/files" else rows
    try:
        return dm.wait_settled(call, timeout)
    finally:
        dm.time.time, dm.time.sleep = real


GOOD = (REST, {"rows": []})
assert settled(STATES + [GOOD]) == {"ok": True, "reason": None, "seconds": 7.0}
assert settled([GOOD, STATES[5], GOOD])["seconds"] == 3.0, "one good look between two changes is not rest"
assert settled([STATES[5]], 20) == {"ok": False, "reason": "a1 is being read: 65 %", "seconds": 20.0}
assert settled([(dict(REST, areas=[dict(AREA, archives=[{"layer": "dem", "stays": "damaged"}])]), {"rows": []})]) == {
    "ok": False, "reason": "the dem file of Rainier is not in the blocks: damaged", "seconds": 0.0}
print("test_device_maps: ok" + ("" if SH else " (no sh here: the scripts were not run)"))
