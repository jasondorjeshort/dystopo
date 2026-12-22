"""T401: which sweep parts read a set of changed files, from the map tools/sweep-parts.json.

Used three ways (docs/reference/verifying-a-task.md, The parts a change reaches): tools/verify-task.ps1 computes a
verifier's parts from a branch; the gate after a fix to a red closing sweep is this answer for the fix's files plus the red
parts plus check (ADR 0024's amendment of 2026-11-29; --red); and the sweep skill names it.

    python -I tools/sweep-parts.py --commit 1be97a6f            # a commit (a merge: against its first parent)
    python -I tools/sweep-parts.py --range origin/main...HEAD   # a range, as git diff reads it (three dots: from the fork)
    python -I tools/sweep-parts.py --branch task/T401           # origin/main...<branch> (--base to change origin/main)
    python -I tools/sweep-parts.py --diff fix.patch             # the files of a unified diff (- reads stdin)
    python -I tools/sweep-parts.py tools/android-check.py docs/x.md       # files named
    python -I tools/sweep-parts.py --commit <fix> --red update,a11y --rerun-of out\\sweep-<date>   # the gate after a fix
    python -I tools/sweep-parts.py --judge-startup out\\verify-sweep\\startup.json [--budget tools/launch-budget.json]
    python -I tools/sweep-parts.py --check-map [--list-parts <file with sweep.ps1 -ListParts's JSON>]
    python -I tools/sweep-parts.py --unnamed                    # tracked files no rule names (they answer every part)

The answer is one JSON object: `parts` (the default parts the files reach, in the sweep's order; never check, which
every verifier runs and every gate adds), `device`, `every` (every default part: a file no rule names, or a rule marked
every), `everyDevice` (every default device part is in), `unmapped`, `launchPath` (a file that decides when the launch
stages run) and `startup` (whether startup is in), `optIn` (opt-in parts the files reach, never in `parts`), and per
file its rule and parts (`byFile`). With --red: `gate` (the rerun set, whether it means a whole sweep, the command).
The map's rules are in its `rule` text. Exit 0; 1 for --judge-startup on a red budget and --check-map on a mismatch;
2 for bad arguments, a bad map or a git failure.
"""
import argparse
import importlib.util
import json
import os
import re
import shutil
import subprocess
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
MAP = os.path.join(HERE, "sweep-parts.json")
BUILTIN = ("device", "debug", "release", "jvm", "all")


class MapError(Exception):
    pass


def glob_regex(pattern):
    """A path glob as a regex: ** any folders (also none), * any characters inside one segment, ? one."""
    out, i = [], 0
    while i < len(pattern):
        if pattern.startswith("**/", i):
            out.append("(?:.*/)?")
            i += 3
        elif pattern.startswith("**", i):
            out.append(".*")
            i += 2
        elif pattern[i] == "*":
            out.append("[^/]*")
            i += 1
        elif pattern[i] == "?":
            out.append("[^/]")
            i += 1
        else:
            out.append(re.escape(pattern[i]))
            i += 1
    return re.compile("".join(out) + r"\Z")


def specificity(pattern):
    """A pattern with no wildcard beats every glob; among globs, more literal characters win."""
    literal = len(re.sub(r"\*+|\?", "", pattern))
    return (1, literal) if not re.search(r"[*?]", pattern) else (0, literal)


class PartsMap:
    def __init__(self, data):
        if data.get("schema") != 1:
            raise MapError("schema is not 1")
        self.parts = data.get("parts") or []
        self.names = [p["name"] for p in self.parts]
        if len(set(self.names)) != len(self.names):
            raise MapError("a part is listed twice")
        self.meta = {p["name"]: p for p in self.parts}
        self.default = [n for n in self.names if self.meta[n].get("default")]
        self.opt_in = [n for n in self.names if not self.meta[n].get("default")]
        self.always = ["check"]
        dflt = [n for n in self.default if n not in self.always]
        self.builtin = {
            "device": [n for n in dflt if self.meta[n].get("device")],
            "debug": [n for n in dflt if self.meta[n].get("device") and self.meta[n].get("build") == "debug"],
            "release": [n for n in dflt if self.meta[n].get("device") and self.meta[n].get("build") == "release"],
            "jvm": [n for n in dflt if not self.meta[n].get("device") and n != "apk-strings"],
            "all": dflt,
        }
        self.groups = data.get("groups") or {}
        for g in self.groups:
            if g in BUILTIN:
                raise MapError(f"group {g} shadows a built-in group")
        self.roots = data.get("roots") or {}
        self.rules = []
        ids = set()
        for i, r in enumerate(data.get("rules") or []):
            rid = r.get("id") or f"rule{i + 1}"
            if rid in ids:
                raise MapError(f"rule id {rid} used twice")
            ids.add(rid)
            files = r.get("files") or []
            if not files:
                raise MapError(f"rule {rid} names no files")
            pats = []
            for f in files:
                pat = re.sub(r"\{(\w+)\}", lambda m: self._root(m.group(1), rid), f)
                pats.append((pat, glob_regex(pat), specificity(pat)))
            parts = self.expand(r.get("parts") or [], f"rule {rid}")
            if "check" in parts:
                raise MapError(f"rule {rid} names check, which every run has anyway")
            self.rules.append({"id": rid, "order": i, "patterns": pats, "parts": parts, "every": bool(r.get("every")),
                               "launch": bool(r.get("launch")), "why": r.get("why", "")})

    def _root(self, name, rid):
        if name not in self.roots:
            raise MapError(f"rule {rid}: no root {{{name}}}")
        return self.roots[name].rstrip("/")

    def expand(self, items, where, seen=()):
        out = []
        for it in items:
            if it.startswith("@"):
                g = it[1:]
                if g in self.builtin:
                    out += self.builtin[g]
                elif g in self.groups:
                    if g in seen:
                        raise MapError(f"{where}: group {g} contains itself")
                    out += self.expand(self.groups[g], f"group {g}", seen + (g,))
                else:
                    raise MapError(f"{where}: no group {it}")
            elif it in self.meta:
                out.append(it)
            else:
                raise MapError(f"{where}: {it} is not a sweep part")
        return [n for n in self.names if n in set(out)]

    def rule_for(self, path):
        best, key = None, None
        for r in self.rules:
            for pat, rx, spec in r["patterns"]:
                if rx.match(path):
                    k = (spec, -r["order"])
                    if key is None or k > key:
                        best, key = r, k
        return best

    def ordered(self, names):
        s = set(names)
        return [n for n in self.names if n in s]

    def answer(self, files):
        files = sorted({re.sub(r"^(\./)+", "", f.strip().replace("\\", "/")) for f in files if f.strip()})
        by_file, reached, unmapped, every_by, launch = [], set(), [], [], []
        for f in files:
            r = self.rule_for(f)
            if r is None:
                unmapped.append(f)
                by_file.append({"file": f, "rule": None, "parts": "every (no rule names it)"})
                continue
            if r["every"]:
                every_by.append(f)
                by_file.append({"file": f, "rule": r["id"], "parts": "every"})
            else:
                by_file.append({"file": f, "rule": r["id"], "parts": r["parts"]})
            reached.update(r["parts"])
            if r["launch"]:
                launch.append(f)
        every = bool(unmapped or every_by)
        dflt = self.builtin["all"]
        if every:
            reached.update(dflt)
        parts = [n for n in dflt if n in reached]
        device = [n for n in parts if self.meta[n].get("device")]
        return {
            "files": len(files),
            "parts": parts,
            "device": device,
            "nonDevice": [n for n in parts if n not in device],
            "every": every,
            "everyDevice": set(self.builtin["device"]) <= set(parts),
            "unmapped": unmapped,
            "everyBecause": every_by,
            # Fail closed: a file no rule names may be on the launch path too.
            "launchPath": bool(launch or unmapped),
            "launchFiles": launch,
            "startup": "startup" in parts,
            "optIn": [n for n in self.opt_in if n in reached],
            "always": self.always,
            "byFile": by_file,
        }

    def gate(self, ans, red, rerun_of=""):
        """ADR 0024's amendment of 2026-11-29: the rerun set after a fix is the fix's answer, every red part and check."""
        bad = [p for p in red if p not in self.meta]
        if bad:
            raise MapError(f"--red names no sweep part: {', '.join(bad)}")
        parts = self.ordered(set(ans["parts"]) | set(red) | set(self.always))
        whole = ans["everyDevice"]
        cmd = "powershell -ExecutionPolicy Bypass -File tools\\sweep.ps1 -Only " + ",".join(parts)
        if rerun_of:
            cmd += f" -RerunOf {rerun_of}"
        return {"parts": parts, "red": self.ordered(red), "wholeSweep": whole,
                "note": ("the fix's set is every device part: a whole sweep again (ADR 0024's amendment)" if whole else
                         "a counted rerun of these parts on the new main; reruns chain at most twice (ADR 0024's amendment)"),
                "command": None if whole else cmd}

    def named(self, files):
        return [f for f in files if self.rule_for(f) is None]


def load_map(path):
    try:
        with open(path, encoding="utf-8") as f:
            return PartsMap(json.load(f))
    except (OSError, ValueError) as e:
        raise MapError(f"{path}: {e}")


def git(repo, *args):
    p = subprocess.run(["git", "-C", repo, *args], capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=120)
    if p.returncode != 0:
        raise MapError(f"git {' '.join(args)}: exit {p.returncode}: {p.stderr.strip()[:300]}")
    return p.stdout


def diff_names(repo, spec):
    """The paths a git diff spec changes, renames as a delete and an add (both paths count)."""
    return [l for l in git(repo, "diff", "--name-only", "--no-renames", *spec).splitlines() if l.strip()]


def branch_ref(repo, name):
    """[name], or origin/[name] when this checkout has no ref of that name (T560: a task branch only its worktree made)."""
    for ref in (name, "origin/" + name):
        try:
            git(repo, "rev-parse", "--verify", "--quiet", ref + "^{commit}")
            return ref
        except MapError:
            pass
    return name  # neither: the diff's own error names it


def commit_files(repo, sha):
    parents = git(repo, "rev-list", "--parents", "-n", "1", sha).split()
    if len(parents) < 2:  # a root commit: every file it adds
        return [l for l in git(repo, "show", "--name-only", "--format=", sha).splitlines() if l.strip()]
    return diff_names(repo, [parents[1], parents[0]])


def files_of_diff(text):
    out = []
    for line in text.splitlines():
        m = re.match(r"diff --git a/(.+?) b/(.+)$", line)
        if m:
            out += [m.group(1), m.group(2)]
            continue
        m = re.match(r"(?:\+\+\+|---) (?:[ab]/)?(.+?)(?:\t.*)?$", line)
        if m and m.group(1) != "/dev/null":
            out.append(m.group(1))
    return sorted(set(out))


def list_parts_json(repo):
    """tools/sweep.ps1 -ListParts's JSON, from the checkout's own script; None where no PowerShell runs here."""
    shell = shutil.which("powershell") or shutil.which("pwsh")
    if not shell:
        return None
    p = subprocess.run([shell, "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", os.path.join(repo, "tools", "sweep.ps1"), "-ListParts"],
                       capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=180, cwd=repo)
    if p.returncode != 0:
        raise MapError(f"sweep.ps1 -ListParts exit {p.returncode}: {(p.stdout + p.stderr).strip()[:300]}")
    return json.loads(p.stdout[p.stdout.index("{"):])


def check_map(pm, listed):
    """The map against sweep.ps1 -ListParts: the same parts in the same order with the same device, build and default; and
    every part but check named by some rule, so none is reached only through the fail-closed fallback."""
    problems = []
    lp = [{"name": p["name"], "device": bool(p.get("device")), "build": p.get("build"), "default": bool(p.get("default"))}
          for p in listed.get("parts") or []]
    mine = [{"name": p["name"], "device": bool(p.get("device")), "build": p.get("build"), "default": bool(p.get("default"))} for p in pm.parts]
    ln, mn = [p["name"] for p in lp], [p["name"] for p in mine]
    for n in ln:
        if n not in mn:
            problems.append(f"sweep.ps1 -ListParts has {n}, the map does not")
    for n in mn:
        if n not in ln:
            problems.append(f"the map names {n}, sweep.ps1 -ListParts does not")
    if not problems and ln != mn:
        problems.append(f"the order differs: -ListParts {ln}")
    by = {p["name"]: p for p in lp}
    for p in mine:
        q = by.get(p["name"])
        if q and q != p:
            problems.append(f"{p['name']}: the map says {p}, -ListParts {q}")
    named = set()
    for r in pm.rules:
        named.update(r["parts"])
    for n in pm.names:
        if n not in pm.always and n not in named:
            problems.append(f"no rule names {n}: only an unmapped file would reach it")
    return problems


def judge_startup(report_path, budget_path):
    """A startup report's medians against the budget's ceilings, by android-startup.py's own check_budget (one rule)."""
    spec = importlib.util.spec_from_file_location("android_startup", os.path.join(HERE, "android-startup.py"))
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    with open(report_path, encoding="utf-8") as f:
        report = json.load(f)
    with open(budget_path, encoding="utf-8") as f:
        budget = json.load(f)
    b = mod.check_budget(report, budget)
    rows = b["rows"]
    over = [r for r in rows if r["status"] == "over"]
    measured = [r for r in rows if r["status"] in ("ok", "over")]
    closest = max((r for r in measured if r.get("ceilingMs")), key=lambda r: r["medianMs"] / r["ceilingMs"], default=None)
    return {"report": report_path, "budget": budget_path, "red": b["red"], "reasons": b["reasons"],
            "stages": len([r for r in measured if r["kind"] == "stage"]), "over": over,
            "missing": [r["name"] for r in rows if r["status"] == "missing"],
            "closest": closest and {"name": closest["name"], "medianMs": closest["medianMs"], "ceilingMs": closest["ceilingMs"],
                                    "pct": round(100.0 * closest["medianMs"] / closest["ceilingMs"])},
            "rows": rows}


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__.split("\n\n")[0], formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("files", nargs="*", help="changed files, relative to the repo root")
    src = ap.add_mutually_exclusive_group()
    src.add_argument("--commit", help="a commit's files (a merge's against its first parent)")
    src.add_argument("--range", dest="range_", metavar="RANGE", help="a git diff range (A..B, or A...B from their fork)")
    src.add_argument("--branch", help="<base>...<branch>, or origin/<branch> when there is no local one")
    src.add_argument("--diff", help="a unified diff's files (- for stdin)")
    ap.add_argument("--base", default="origin/main", help="--branch's base (origin/main)")
    ap.add_argument("--repo", default=os.path.dirname(HERE), help="the checkout git reads (this script's)")
    ap.add_argument("--map", default=MAP, help="the map (tools/sweep-parts.json beside this script)")
    ap.add_argument("--red", default="", help="the red parts of a closing sweep: adds the gate after a fix")
    ap.add_argument("--rerun-of", default="", help="the red sweep's folder, for the gate's command")
    ap.add_argument("--brief", action="store_true", help="leave byFile out")
    ap.add_argument("--judge-startup", metavar="STARTUP_JSON", help="judge a startup report against the launch budget")
    ap.add_argument("--budget", default=os.path.join(HERE, "launch-budget.json"))
    ap.add_argument("--check-map", action="store_true", help="the map against sweep.ps1 -ListParts")
    ap.add_argument("--list-parts", help="a file holding -ListParts's JSON (else sweep.ps1 is run)")
    ap.add_argument("--unnamed", action="store_true", help="tracked files no rule names")
    a = ap.parse_args(argv)

    def out(obj, code=0):
        print(json.dumps(obj, indent=1))
        return code

    try:
        if a.judge_startup:
            if not os.path.isfile(a.judge_startup):
                return out({"error": f"no startup report {a.judge_startup}"}, 2)
            j = judge_startup(a.judge_startup, a.budget)
            return out(j, 1 if j["red"] else 0)
        pm = load_map(a.map)
        if a.check_map:
            if a.list_parts:
                with open(a.list_parts, encoding="utf-8") as f:
                    raw = f.read()
                listed = json.loads(raw[raw.index("{"):])
            else:
                listed = list_parts_json(a.repo)
                if listed is None:
                    return out({"error": "no PowerShell here to run sweep.ps1 -ListParts (pass --list-parts)"}, 2)
            problems = check_map(pm, listed)
            return out({"ok": not problems, "problems": problems, "parts": len(pm.names), "rules": len(pm.rules)}, 1 if problems else 0)
        if a.unnamed:
            files = [l for l in git(a.repo, "ls-files").splitlines() if l.strip()]
            un = pm.named(files)
            return out({"tracked": len(files), "unnamed": len(un), "files": un})
        if a.commit:
            files, source = commit_files(a.repo, a.commit), {"commit": a.commit}
        elif a.range_:
            files, source = diff_names(a.repo, [a.range_]), {"range": a.range_}
        elif a.branch:
            rng = f"{a.base}...{branch_ref(a.repo, a.branch)}"
            files, source = diff_names(a.repo, [rng]), {"range": rng}
        elif a.diff:
            text = sys.stdin.read() if a.diff == "-" else open(a.diff, encoding="utf-8", errors="replace").read()
            files, source = files_of_diff(text), {"diff": a.diff}
        elif a.files:
            files, source = a.files, {"files": "named"}
        else:
            ap.error("name the changes: files, --commit, --range, --branch or --diff")
        ans = pm.answer(files)
        ans = {"source": source, **ans}
        if a.red:
            ans["gate"] = pm.gate(ans, [p.strip() for p in a.red.split(",") if p.strip()], a.rerun_of)
        if a.brief:
            ans.pop("byFile")
        return out(ans)
    except MapError as e:
        return out({"error": str(e)}, 2)


if __name__ == "__main__":
    sys.exit(main())
