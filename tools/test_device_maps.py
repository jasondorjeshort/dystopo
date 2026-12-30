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
    with tempfile.TemporaryDirectory() as d:  # a phone with nothing
        write(d, KEPT)
        assert sh(d, dm.take_script()) == ["taken"]
        write(d, STEP)
        assert sh(d, dm.back_script()) == ["back"] and read(d) == KEPT, read(d)
assert "'" not in dm.take_script() + dm.back_script(), "the scripts go to run-as in single quotes"

ANSWERS = {"/areas/files": {"areas": [{"id": "a1", "mount": "rainier (file)", "box": [-122, 46, -121, 47]}, {"id": "a2", "mount": "gone (file)", "box": [-122, 46, -121, 47], "removed": True},
                                      {"id": "a3", "mount": "far (file)", "box": [6, 45, 7, 46]}]},
           "/areas/rows": {"rows": [{"pack": "wide", "bounds": [-123, 45, -120, 48]}, {"id": "area:a1", "bounds": [-122, 46, -121, 47]}, {"pack": "x", "bounds": None}]}}
assert dm.maps_over(lambda m, p, **k: (200, ANSWERS[p]), 46.78, -121.73) == ["rainier (file)", "wide"]
print("test_device_maps: ok" + ("" if SH else " (no sh here: the scripts were not run)"))
