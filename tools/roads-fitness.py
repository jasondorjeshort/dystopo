"""T436 (ADR 0073, task 5): layer B's fitness line, the sweep part `roads-fitness`.

`devtool roads-survey` surveys one z7 region of the public OpenMapTiles-schema source under its build stamp (the planet
build id in the TileJSON's tile URL): the classes the `transportation` layer carries, layer B's coarse graph (km per
class), its interior dead ends and the Seattle to Yakima drive. This script judges that survey against the committed
baseline `tools/roads-b-baseline.json` and prints one JSON object (the part's report):

  run    python -I tools/roads-fitness.py run --devtool <devtool.bat> --out <dir> [--baseline <file>] [--rebaseline]
         [--build <id>] [--tiles <dir>] [--from lat,lon] [--to lat,lon] [--box w,s,e,n]
         runs the survey (<dir>/roads-fitness-survey.json), then judges it; --rebaseline writes the survey as the new
         baseline (keeping its tolerance) and judges nothing.
  judge  python -I tools/roads-fitness.py judge --survey <file> [--baseline <file>]

Verdicts and exit codes:
  ok                         0  every figure inside its band, same build stamp as the baseline
  ok: new build              0  a build stamp other than the baseline's, every figure inside its band
  regression                 1  a figure outside its band on the baseline's own build stamp: our code (the builder, the
                                survey) or the cached tiles changed, not the source
  new build: re-baseline     1  a figure outside its band under a new build stamp: the source's generalisation changed;
                                look at the changes, then re-baseline (run --rebaseline) if B still routes well. This is
                                the failure ADR 0073's trigger for 4d counts (twice in a quarter).
  error                      2  no survey (the source unreachable, a bad argument) or a survey of another region

The bands (the baseline's `tolerance`, set from five builds of 2026-10-04 to 2026-11-22, T436):
  classes          motorway, trunk and primary (as the baseline has them) must stay in the tiles and in the graph;
                   any other class of the layer may not appear or vanish, except `*_construction` (roads under construction come and go)
  km               the graph's total km within 3 % (seen: 0.1 %)
  kmByClass        each class within 15 % (seen: motorway 0.4 %; trunk -9.8 % and primary +5.2 % when the source
                   reclassified about 270 km of trunk as primary between the builds of 2026-11-01 and 2026-11-15)
  deadEnds         interior dead ends within max(5, 5 %) of the baseline (seen: 121 to 125)
  drive            found, within 2 % of the baseline's km (seen: 227.2 km in every build) and within ADR 0073's 5 % of
                   the reference (229.3 km)
"""
import argparse
import json
import os
import subprocess
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.dirname(HERE)
DEFAULT_BASELINE = os.path.join(HERE, "roads-b-baseline.json")
B_CLASSES = ("motorway", "trunk", "primary")
DEFAULT_TOLERANCE = {
    "kmPercent": 3.0,
    "kmByClassPercent": 15.0,
    "deadEndsAbs": 5,
    "deadEndsPercent": 5.0,
    "drivePercent": 2.0,
    "refPercent": 5.0,
    "ignoreClassSuffixes": ["_construction"],
}
EXIT = {"ok": 0, "ok: new build": 0, "regression": 1, "new build: re-baseline": 1, "error": 2}


def baseline_of(survey, tolerance=None, about=None):
    """The figures of a survey the judge reads, with the tolerance: what tools/roads-b-baseline.json holds."""
    g, d, dr = survey["graph"], survey["deadEnds"], survey["drive"]
    return {
        "about": about or "T436: layer B's fitness baseline (tools/roads-fitness.py judges a survey against it; "
                          "re-baseline with run --rebaseline after a reviewed change).",
        "schema": survey.get("schema", 1),
        "build": survey["build"],
        "box": survey["box"], "tileRange": survey["tileRange"], "tiles": survey["tiles"],
        "classes": survey["classes"],
        "graph": {"classes": g["classes"], "km": g["km"], "kmByClass": g["kmByClass"], "nodes": g["nodes"], "edges": g["edges"], "healed": g["healed"]},
        "deadEnds": {"interior": d["interior"], "border": d["border"], "marginKm": d["marginKm"], "interiorByClass": d.get("interiorByClass", {})},
        "drive": {"name": dr["name"], "found": dr["found"], "distanceKm": dr.get("distanceKm"), "refKm": dr.get("refKm")},
        "tolerance": tolerance or dict(DEFAULT_TOLERANCE),
    }


def pct(a, b):
    return None if not b else round((a - b) / b * 100, 1)


def judge(survey, base):
    """The verdict of a survey against a baseline: (report, exit code)."""
    tol = dict(DEFAULT_TOLERANCE)
    tol.update(base.get("tolerance") or {})
    changes = []  # each {"figure", "baseline", "now", "band", "why"}
    notes = []

    def change(figure, was, now, band, why):
        changes.append({"figure": figure, "baseline": was, "now": now, "band": band, "why": why})

    # The same region, or the comparison means nothing.
    for k in ("tileRange",):
        if survey.get(k) != base.get(k):
            return verdict("error", survey, base, [], [f"the survey's {k} {survey.get(k)} is not the baseline's {base.get(k)}"]), EXIT["error"]
    if survey["deadEnds"].get("marginKm") != base["deadEnds"].get("marginKm"):
        return verdict("error", survey, base, [], ["the survey's dead-end margin is not the baseline's"]), EXIT["error"]

    ignore = tuple(tol.get("ignoreClassSuffixes") or ())
    def kept(classes):
        return sorted(c for c in classes if not c.endswith(ignore))
    raw_now, raw_was = set(kept(survey["classes"])), set(kept(base["classes"]))
    for c in B_CLASSES:  # each of B's classes the baseline has (the committed one has all three)
        if c in base["classes"] and c not in survey["classes"]:
            change(f"classes.{c}", "present", "absent", "present", f"B reads {c}; the tiles no longer carry it")
        if c in base["graph"]["classes"] and c not in survey["graph"]["classes"]:
            change(f"graph.classes.{c}", "present", "absent", "present", f"layer B's graph has no {c}")
    for c in sorted(raw_now - raw_was):
        change(f"classes.{c}", "absent", "present", "the baseline's classes", "a class the layer did not carry at z7")
    for c in sorted(raw_was - raw_now):
        if c not in B_CLASSES:
            change(f"classes.{c}", "present", "absent", "the baseline's classes", "a class the layer no longer carries at z7")
    skipped = sorted((set(survey["classes"]) ^ set(base["classes"])) - (raw_now ^ raw_was))
    if skipped:
        notes.append(f"classes outside the comparison changed: {', '.join(skipped)}")

    g, bg = survey["graph"], base["graph"]
    p = pct(g["km"], bg["km"])
    if p is None or abs(p) > tol["kmPercent"]:
        change("graph.km", bg["km"], g["km"], f"{tol['kmPercent']} %", f"{p} %")
    for c in sorted(set(bg["kmByClass"]) | set(g["kmByClass"])):
        was, now = bg["kmByClass"].get(c, 0.0), g["kmByClass"].get(c, 0.0)
        p = pct(now, was)
        if p is None or abs(p) > tol["kmByClassPercent"]:
            change(f"graph.kmByClass.{c}", was, now, f"{tol['kmByClassPercent']} %", f"{p} %")

    was, now = base["deadEnds"]["interior"], survey["deadEnds"]["interior"]
    band = max(tol["deadEndsAbs"], round(was * tol["deadEndsPercent"] / 100))
    if abs(now - was) > band:
        change("deadEnds.interior", was, now, f"+-{band}", f"{now - was:+d}")

    d, bd = survey["drive"], base["drive"]
    if not d.get("found"):
        change("drive.found", True, False, "found", (d.get("failure") or {}).get("reason") or "no route")
    else:
        p = pct(d["distanceKm"], bd.get("distanceKm"))
        if p is None or abs(p) > tol["drivePercent"]:
            change("drive.distanceKm", bd.get("distanceKm"), d["distanceKm"], f"{tol['drivePercent']} %", f"{p} %")
        ref = d.get("refKm")
        if ref:
            p = pct(d["distanceKm"], ref)
            if abs(p) > tol["refPercent"]:
                change("drive.offRefPercent", 0.0, p, f"{tol['refPercent']} % (ADR 0073)", f"{d['distanceKm']} km against the reference {ref} km")

    same = survey["build"] == base["build"]
    if not changes:
        name = "ok" if same else "ok: new build"
    else:
        name = "regression" if same else "new build: re-baseline"
    return verdict(name, survey, base, changes, notes), EXIT[name]


def verdict(name, survey, base, changes, notes):
    return {
        "part": "roads-fitness", "verdict": name, "ok": EXIT[name] == 0,
        "build": survey.get("build"), "baselineBuild": base.get("build"), "newBuild": survey.get("build") != base.get("build"),
        "counts4d": name == "new build: re-baseline",
        "changes": changes, "notes": notes,
        "figures": {
            "classes": survey.get("classes"), "km": survey["graph"]["km"], "kmByClass": survey["graph"]["kmByClass"],
            "interiorDeadEnds": survey["deadEnds"]["interior"], "driveKm": survey["drive"].get("distanceKm"),
            "fetched": survey.get("fetched"), "surveyMs": survey.get("ms"),
        } if "graph" in survey else None,
    }


def load(path):
    with open(path, encoding="utf-8") as f:
        return json.load(f)


def write_json(path, obj):
    with open(path, "w", encoding="utf-8", newline="\n") as f:
        json.dump(obj, f, indent=1)
        f.write("\n")


def run(args):
    os.makedirs(args.out, exist_ok=True)
    survey_path = os.path.join(args.out, "roads-fitness-survey.json")
    argv = [os.path.abspath(args.devtool), "roads-survey", "--out", survey_path]
    for opt in ("build", "tiles", "from_", "to", "box"):
        v = getattr(args, opt)
        if v:
            argv.append("--%s=%s" % (opt.rstrip("_"), v))  # one word: a value may start with a minus
    if os.path.exists(survey_path):
        os.remove(survey_path)
    p = subprocess.run(argv, cwd=REPO, capture_output=True, text=True)
    if p.returncode != 0 or not os.path.exists(survey_path):
        tail = (p.stderr or p.stdout or "").strip().splitlines()[-5:]
        out = {"part": "roads-fitness", "verdict": "error", "ok": False, "notes": [f"roads-survey exited {p.returncode}"] + tail}
        print(json.dumps(out, indent=1))
        return EXIT["error"]
    survey = load(survey_path)
    if args.rebaseline:
        old = load(args.baseline) if os.path.exists(args.baseline) else {}
        write_json(args.baseline, baseline_of(survey, old.get("tolerance"), old.get("about")))
        print(json.dumps({"part": "roads-fitness", "verdict": "rebaselined", "ok": True, "build": survey["build"], "baseline": args.baseline}, indent=1))
        return 0
    report, code = judge(survey, load(args.baseline))
    report["survey"] = os.path.relpath(survey_path, REPO) if os.path.abspath(survey_path).startswith(REPO) else survey_path
    write_json(os.path.join(args.out, "roads-fitness-verdict.json"), report)
    print(json.dumps(report, indent=1))
    return code


def main(argv=None):
    ap = argparse.ArgumentParser(description="T436: layer B's fitness line (ADR 0073 task 5)")
    sub = ap.add_subparsers(dest="cmd", required=True)
    r = sub.add_parser("run")
    r.add_argument("--devtool", required=True)
    r.add_argument("--out", required=True)
    r.add_argument("--baseline", default=DEFAULT_BASELINE)
    r.add_argument("--rebaseline", action="store_true")
    r.add_argument("--build")
    r.add_argument("--tiles")
    r.add_argument("--from", dest="from_")
    r.add_argument("--to")
    r.add_argument("--box")
    j = sub.add_parser("judge")
    j.add_argument("--survey", required=True)
    j.add_argument("--baseline", default=DEFAULT_BASELINE)
    a = ap.parse_args(argv)
    if a.cmd == "run":
        return run(a)
    report, code = judge(load(a.survey), load(a.baseline))
    print(json.dumps(report, indent=1))
    return code


if __name__ == "__main__":
    sys.exit(main())
