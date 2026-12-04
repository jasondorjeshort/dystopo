"""T436: layer B's fitness line (tools/roads-fitness.py, devtool roads-survey) fails on a doctored tile, offline.

End to end: two synthetic z7 tiles (a motorway across both, a primary crossing it in each) written here as MVT, surveyed
by the installed devtool (`roads-survey --tiles`), made the baseline; the same tiles under the same stamp judge ok, and
under another stamp "ok: new build". One tile doctored (its motorway feature dropped by `drop_class`, the feature-level
rewrite this file also applies to real tiles) judges "regression" (exit 1) under the baseline's stamp and "new build:
re-baseline" (exit 1) under another. Then the judge alone on edited surveys: each band at its edge and past it, the
construction classes ignored, a new class failing, another region an error.

The devtool comes from `devtool/build/install/devtool` (`./gradlew check` builds it first: toolsTest depends on
:devtool:installDist); run alone without it, this file builds it with `gradlew :devtool:installDist --no-daemon`.
"""
import copy
import importlib.util
import json
import math
import os
import subprocess
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.dirname(HERE)
spec = importlib.util.spec_from_file_location("roads_fitness", os.path.join(HERE, "roads-fitness.py"))
rf = importlib.util.module_from_spec(spec)
spec.loader.exec_module(rf)

Z = 7
EXTENT = 4096
X0, X1, Y = 20, 21, 44
# Inside the z7 tiles x 20 to 21, y 44 only (Washington; no tile of y 45).
BOX = "-122.5,47.3,-119.6,48.6"


# ---- a minimal MVT writer and a feature-level rewrite --------------------------------------------------------------
def varint(n):
    out = bytearray()
    while True:
        b = n & 0x7F
        n >>= 7
        if n:
            out.append(b | 0x80)
        else:
            out.append(b)
            return bytes(out)


def key(num, wire):
    return varint((num << 3) | wire)


def ld(num, payload):
    return key(num, 2) + varint(len(payload)) + payload


def zz(v):
    return (v << 1) ^ (v >> 31)


def feature(tags, line):
    geom = [(1 & 7) | (1 << 3), zz(line[0][0]), zz(line[0][1]), (2 & 7) | ((len(line) - 1) << 3)]
    px, py = line[0]
    for x, y in line[1:]:
        geom += [zz(x - px), zz(y - py)]
        px, py = x, y
    return ld(2, b"".join(varint(t) for t in tags)) + key(3, 0) + varint(2) + ld(4, b"".join(varint(g) for g in geom))


def tile(lines):
    """A tile with one `transportation` layer: lines as (class, [(x, y), ...]) in tile units."""
    classes = sorted({c for c, _ in lines})
    body = ld(1, b"transportation")
    for c, pts in lines:
        body += ld(2, feature([0, classes.index(c)], pts))
    body += ld(3, b"class")
    for c in classes:
        body += ld(4, ld(1, c.encode()))
    body += key(5, 0) + varint(EXTENT) + key(15, 0) + varint(2)
    return ld(3, body)


def fields(buf):
    """(number, wire type, raw field bytes, payload) for each field of a message."""
    i, out = 0, []
    while i < len(buf):
        start = i
        k, i = read_varint(buf, i)
        num, wire = k >> 3, k & 7
        if wire == 0:
            v, i = read_varint(buf, i)
            payload = v
        elif wire == 1:
            payload, i = buf[i:i + 8], i + 8
        elif wire == 2:
            n, i = read_varint(buf, i)
            payload, i = buf[i:i + n], i + n
        elif wire == 5:
            payload, i = buf[i:i + 4], i + 4
        else:
            raise ValueError(f"wire type {wire}")
        out.append((num, wire, buf[start:i], payload))
    return out


def read_varint(buf, i):
    shift = n = 0
    while True:
        b = buf[i]
        i += 1
        n |= (b & 0x7F) << shift
        if not b & 0x80:
            return n, i
        shift += 7


def drop_class(mvt, cls, layer_name="transportation"):
    """The tile with every feature of [cls] in [layer_name] removed (other bytes kept as they are): the doctor."""
    out = bytearray()
    for num, wire, raw, payload in fields(mvt):
        if num != 3:
            out += raw
            continue
        lf = fields(payload)
        name = next(p for n, w, r, p in lf if n == 1).decode()
        if name != layer_name:
            out += raw
            continue
        keys = [p.decode() for n, w, r, p in lf if n == 3]
        values = []
        for n, w, r, p in lf:
            if n == 4:
                s = [q for m, _, _, q in fields(p) if m == 1]
                values.append(s[0].decode() if s else None)
        body = bytearray()
        for n, w, r, p in lf:
            if n == 2:
                tags = []
                for m, _, _, q in fields(p):
                    if m == 2:
                        j = 0
                        while j < len(q):
                            t, j = read_varint(q, j)
                            tags.append(t)
                props = {keys[tags[k]]: values[tags[k + 1]] for k in range(0, len(tags) - 1, 2)}
                if props.get("class") == cls:
                    continue
            body += r
        out += ld(3, bytes(body))
    return bytes(out)


# ---- the synthetic region -------------------------------------------------------------------------------------
def lonlat(tx, ty, u, v):
    n = 1 << Z
    x = (tx + u / EXTENT) / n
    y = (ty + v / EXTENT) / n
    return math.degrees(math.atan(math.sinh(math.pi * (1 - 2 * y)))), x * 360 - 180


def write_tiles(root, doctored=False):
    a = tile([("motorway", [(0, 2048), (4096, 2048)]), ("primary", [(2048, 500), (2048, 3600)]), ("primary_construction", [(100, 100), (900, 100)])])
    b = tile([("motorway", [(0, 2048), (3000, 2048)]), ("primary", [(1500, 500), (1500, 3600)])])
    if doctored:
        b = drop_class(b, "motorway")
    for tx, data in ((X0, a), (X1, b)):
        d = os.path.join(root, str(Z), str(tx))
        os.makedirs(d, exist_ok=True)
        with open(os.path.join(d, f"{Y}.pbf"), "wb") as f:
            f.write(data)


def devtool():
    name = "devtool.bat" if os.name == "nt" else "devtool"
    path = os.path.join(REPO, "devtool", "build", "install", "devtool", "bin", name)
    if not os.path.exists(path):
        gradlew = os.path.join(REPO, "gradlew.bat" if os.name == "nt" else "gradlew")
        subprocess.run([gradlew, ":devtool:installDist", "--no-daemon", "-q"], cwd=REPO, check=True)
    return path


def run_part(tiles, out, baseline, build, rebaseline=False):
    frm = "%.5f,%.5f" % lonlat(X0, Y, 300, 2048)
    to = "%.5f,%.5f" % lonlat(X1, Y, 2800, 2048)
    argv = [sys.executable, "-I", os.path.join(HERE, "roads-fitness.py"), "run", "--devtool", devtool(), "--out", out,
            "--baseline", baseline, "--tiles", tiles, "--build", build, "--box=" + BOX, "--from=" + frm, "--to=" + to]
    if rebaseline:
        argv.append("--rebaseline")
    p = subprocess.run(argv, cwd=REPO, capture_output=True, text=True)
    assert p.stdout.strip(), (p.returncode, p.stderr)
    return p.returncode, json.loads(p.stdout)


def end_to_end():
    with tempfile.TemporaryDirectory() as d:
        clean, bad, out = os.path.join(d, "clean"), os.path.join(d, "doctored"), os.path.join(d, "out")
        write_tiles(clean)
        write_tiles(bad, doctored=True)
        # The doctor removed the motorway feature and nothing else.
        with open(os.path.join(clean, "7", "21", "44.pbf"), "rb") as f:
            whole = f.read()
        with open(os.path.join(bad, "7", "21", "44.pbf"), "rb") as f:
            cut = f.read()
        assert len(cut) < len(whole) and drop_class(whole, "nothing") == whole, (len(cut), len(whole))
        baseline = os.path.join(d, "baseline.json")
        code, r = run_part(clean, out, baseline, "synthetic-1", rebaseline=True)
        assert code == 0 and r["verdict"] == "rebaselined", r
        with open(baseline, encoding="utf-8") as f:
            base = json.load(f)
        assert base["build"] == "synthetic-1" and base["drive"]["found"] and base["deadEnds"]["interior"] == 5, base
        assert base["classes"] == ["motorway", "primary", "primary_construction"] and base["graph"]["classes"] == ["motorway", "primary"], base

        code, r = run_part(clean, out, baseline, "synthetic-1")
        assert code == 0 and r["verdict"] == "ok" and r["changes"] == [], r
        code, r = run_part(clean, out, baseline, "synthetic-2")
        assert code == 0 and r["verdict"] == "ok: new build" and r["newBuild"] and not r["counts4d"], r

        code, r = run_part(bad, out, baseline, "synthetic-1")
        figures = {c["figure"] for c in r["changes"]}
        assert code == 1 and r["verdict"] == "regression" and not r["counts4d"], r
        assert {"drive.found", "graph.kmByClass.motorway", "graph.km"} <= figures, figures  # the dead ends: one moved, none added
        with open(os.path.join(out, "roads-fitness-verdict.json"), encoding="utf-8") as f:
            assert json.load(f)["verdict"] == "regression"
        code, r = run_part(bad, out, baseline, "synthetic-2")
        assert code == 1 and r["verdict"] == "new build: re-baseline" and r["counts4d"], r

        # No tiles at all: the survey runs, B's classes are absent; a missing devtool input is an error, not a pass.
        code, r = run_part(os.path.join(d, "empty-does-not-exist"), out, baseline, "synthetic-1")
        assert code == 2 and r["verdict"] == "error", r


def judge_alone():
    survey = {
        "survey": "roads-fitness", "schema": 1, "build": "b1", "box": [0, 0, 1, 1], "tileRange": {"x": [20, 21], "y": [44, 45]}, "tiles": 4,
        "classes": ["ferry", "motorway", "motorway_construction", "primary", "trunk"],
        "graph": {"nodes": 10, "edges": 12, "healed": 3, "classes": ["motorway", "primary", "trunk"], "km": 1000.0,
                  "kmByClass": {"motorway": 300.0, "primary": 500.0, "trunk": 200.0}},
        "deadEnds": {"interior": 121, "border": 40, "marginKm": 10.0, "interiorByClass": {}},
        "drive": {"name": "seattle-yakima", "found": True, "distanceKm": 227.2, "refKm": 229.3},
    }
    base = rf.baseline_of(survey)

    def verdict(edit, build="b1"):
        s = copy.deepcopy(survey)
        s["build"] = build
        edit(s)
        r, code = rf.judge(s, base)
        assert code == rf.EXIT[r["verdict"]], r
        return r

    assert verdict(lambda s: None)["verdict"] == "ok"
    # Dead ends: max(5, 5 % of 121 = 6) either way.
    assert verdict(lambda s: s["deadEnds"].update(interior=127))["verdict"] == "ok"
    assert verdict(lambda s: s["deadEnds"].update(interior=115))["verdict"] == "ok"
    r = verdict(lambda s: s["deadEnds"].update(interior=128))
    assert r["verdict"] == "regression" and r["changes"][0]["figure"] == "deadEnds.interior", r
    assert verdict(lambda s: s["deadEnds"].update(interior=128), build="b2")["verdict"] == "new build: re-baseline"
    # The total km within 3 %, a class within 15 % (a reclassification of trunk as primary passes).
    def reclass(s):
        s["graph"]["kmByClass"].update(trunk=175.0, primary=525.0)
    assert verdict(reclass)["verdict"] == "ok"
    def shrink(s):
        s["graph"]["kmByClass"].update(trunk=160.0)
        s["graph"]["km"] = 960.0
    figs = {c["figure"] for c in verdict(shrink)["changes"]}
    assert figs == {"graph.kmByClass.trunk", "graph.km"}, figs
    # B's classes must be there; a construction class may come and go; another class may not.
    def no_trunk(s):
        s["classes"].remove("trunk")
        s["graph"]["classes"].remove("trunk")
    figs = {c["figure"] for c in verdict(no_trunk)["changes"]}
    assert {"classes.trunk", "graph.classes.trunk"} <= figs, figs
    r = verdict(lambda s: s["classes"].remove("motorway_construction"))
    assert r["verdict"] == "ok" and r["notes"], r
    assert verdict(lambda s: s["classes"].append("primary_construction"))["verdict"] == "ok"
    assert verdict(lambda s: s["classes"].append("secondary"))["verdict"] == "regression"
    assert verdict(lambda s: s["classes"].remove("ferry"))["verdict"] == "regression"
    # The drive: found, within 2 % of the baseline and 5 % of the reference.
    assert verdict(lambda s: s["drive"].update(distanceKm=231.7))["verdict"] == "ok"
    assert verdict(lambda s: s["drive"].update(distanceKm=232.0))["verdict"] == "regression"
    assert verdict(lambda s: s["drive"].update(found=False, distanceKm=None))["changes"][0]["figure"] == "drive.found"
    # Another region (or margin) is an error, not a verdict on the roads.
    assert verdict(lambda s: s.update(tileRange={"x": [20, 22], "y": [44, 46]}))["verdict"] == "error"
    assert verdict(lambda s: s["deadEnds"].update(marginKm=5.0))["verdict"] == "error"


def committed_baseline():
    """tools/roads-b-baseline.json judges itself ok and carries the bands this file and the docs name."""
    with open(rf.DEFAULT_BASELINE, encoding="utf-8") as f:
        base = json.load(f)
    assert base["tolerance"] == rf.DEFAULT_TOLERANCE, base["tolerance"]
    assert set(rf.B_CLASSES) <= set(base["graph"]["classes"]) and base["drive"]["found"], base
    s = copy.deepcopy(base)
    s["graph"]["kmByClass"] = dict(base["graph"]["kmByClass"])
    r, code = rf.judge(s, base)
    assert code == 0 and r["verdict"] == "ok", r


if __name__ == "__main__":
    judge_alone()
    committed_baseline()
    end_to_end()
    print("test_roads_fitness: ok")
