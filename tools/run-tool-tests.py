"""T345: run the tools' own tests, each in its own process, and print one JSON object.

Every `tools/test_*.py` runs as `python -I <file>` from the repo root (one file's failure hides no other file), then
`node .claude/hooks/test-hooks.js` in HOOK_PARTS parts (`--part 1/4` to `4/4`, T561), side by side and beside the
Python files, because run whole they take over half an hour. The parts are the harness's own table (CASE_PARTS there);
this runner checks that together they ran every case once: a case one part left to another that ran in none, or one
that ran in two, fails the row `.claude/hooks/test-hooks.js` (`faults`), whose `cases` is the parts' sum. With --out
each part's whole output is kept beside the report (`<report>-hooks-1.log` to `-4.log`). A file that needs a program
this machine lacks is skipped with a named reason (`SKIP_WITHOUT`; a missing PowerShell only off Windows, on Windows it
is a failure; the hooks without `node` or `bash`, and off
Windows, `HOOKS_OFF_WINDOWS`, unless RUN_TOOL_TESTS_HOOKS_ANYWHERE is set), never failed. A test that skips itself inside
a file that ran is named too (T595): `skippedCases` on the file's row and in the report, and a line on stderr; for that
a file ending in a plain `unittest.main()` is run with `-v`. The hook tests get Git Bash
ahead on their PATH on Windows, where a PowerShell session lacks it. The report: per file `ok`, `seconds` and, on a
failure, the last lines of its output (`tail`) and its FAIL/ERROR lines (`failLines`), and the same per part of the
hook tests (`.claude/hooks/test-hooks.js 1/4`), with its `cases`; a skipped file carries `skipped` with the reason.
Exit 0 when nothing failed, 1 otherwise.

Usage: python -I tools/run-tool-tests.py [--out report.json] [--root <repo>] [--no-hooks] [--jobs 2]
`./gradlew check` runs it as `toolsTest` (root build.gradle.kts), up to date while its inputs are unchanged.
"""
import argparse
import glob
import json
import os
import re
import shutil
import subprocess
import sys
import threading
import time

# A file that needs a program to run at all: the program and the reason a machine without it skips the file.
SKIP_WITHOUT = {
    "test_android_emu_boot.py": ("powershell", "needs Windows PowerShell (powershell) to run tools/android-emu.ps1"),
    "test_android_emu_guard.py": ("powershell", "needs Windows PowerShell (powershell) to run tools/android-emu-guard.ps1"),
    "test_android_emu_wait.py": ("powershell", "needs Windows PowerShell (powershell) to run tools/android-emu.ps1"),
    "test_pc_load.py": ("powershell", "needs Windows PowerShell (powershell) to run tools/pc-load.ps1"),
    "test_sweep_fixes.py": ("powershell", "needs Windows PowerShell (powershell) to run tools/sweep.ps1"),
    "test_sweep_from_draft.py": ("powershell", "needs Windows PowerShell (powershell) to run tools/sweep.ps1"),
    "test_verify_task.py": ("powershell", "needs Windows PowerShell (powershell) to run tools/verify-task.ps1"),
    "test_worktree_remove.py": ("powershell", "needs Windows PowerShell (powershell) to run tools/worktree-remove.ps1"),
    "test_privacy_check.py": ("java", "needs java (JAVA_HOME or on PATH) to run tools/PrivacyCheck.java"),
    "test_roads_fitness.py": ("java", "needs java (JAVA_HOME or on PATH) to run the installed devtool's roads-survey"),  # T436
    "test_sweep_diff.py": ("python:playwright", "needs the Python module playwright (tools/sweep-diff.py draws with it)"),
}
HOOKS = os.path.join(".claude", "hooks", "test-hooks.js")
HOOKS_NAME = HOOKS.replace(os.sep, "/")
HOOK_PARTS = 4  # the length of CASE_PARTS in test-hooks.js, which refuses another number
# The hook tests assume Windows: on Linux (CI, 2026-11-23) seven cases failed, the emulator-stop group's fake
# emulators among them, and the Gradle run after them hung until the job's timeout.
HOOKS_OFF_WINDOWS = "the hook tests assume Windows (on Linux seven cases fail and the build after them hangs)"
TAIL_LINES = 25
FAIL_LINES = 30
# T496: a file's ceiling. The hook tests took 583 s (T493), 665 s (T496, a loaded PC), 742 s and 941 s (T491, inside
# `gradlew check` beside two other lanes); 900 s failed the last. 1800 s is about twice the worst of them.
# The base update to ec46b51 brought the hook tests to about 2050 s and 1980 s on a loaded PC, so 3600 s is again
# about twice the worst. T561: whole they took 3720 s on 2026-12-21 (green, other lanes running), past this ceiling; in
# four parts the longest took 1338 s beside a second whole run, so 3600 s is over twice the worst again.
TIMEOUT_S = 3600


def have(program):
    if program.startswith("python:"):
        import importlib.util
        return importlib.util.find_spec(program[len("python:"):]) is not None
    if program == "java":
        home = os.environ.get("JAVA_HOME")
        if home and any(os.path.isfile(os.path.join(home, "bin", n)) for n in ("java", "java.exe")):
            return True
    return shutil.which(program) is not None


def bash_dir():
    """The folder whose bash the hook tests should spawn: Git Bash on Windows (found from git's exec path, ahead of
    the WSL launcher, and absent from PATH in a PowerShell session), else the one on PATH; None when there is none."""
    if os.name != "nt":
        b = shutil.which("bash")
        return os.path.dirname(b) if b else None
    try:
        d = subprocess.run(["git", "--exec-path"], capture_output=True, text=True, timeout=30).stdout.strip()
    except (OSError, subprocess.SubprocessError):
        d = ""
    d = os.path.normpath(d) if d else ""
    for _ in range(5 if d else 0):
        if os.path.isfile(os.path.join(d, "bin", "bash.exe")):
            return os.path.join(d, "bin")
        d = os.path.dirname(d)
    return None


def read_part(out):
    """A hook part's output: the ids of the cases it ran (in order), those it left to other parts, its own total."""
    ran = re.findall(r"^(?:PASS|FAIL|SKIP) (\S+)", out, re.M)
    left = re.findall(r"^elsewhere:(.*)$", out, re.M)
    total = re.findall(r"^\d+ passed, .*?(\d+) total\s*$", out, re.M)
    return {"ran": ran, "left": left[-1].split() if left else None, "total": int(total[-1]) if total else None}


def split_faults(parts, green):
    """What says that the parts did not run every case once; `parts` as read_part gives them, by name. A red part's
    output can quote a nested run's case lines, so the counts and the doubles are read only when all are green."""
    faults = []
    ran = {}
    for name, p in parts.items():
        if p["left"] is None or p["total"] is None:
            faults.append(f"part {name} did not reach its end")
        elif green and p["total"] != len(p["ran"]):
            faults.append(f"part {name} counts {p['total']} cases and lists {len(p['ran'])}")
        for case in set(p["ran"]):
            ran.setdefault(case, []).append(name)
    if green:
        faults += [f"{case} ran in parts {' and '.join(names)}" for case, names in sorted(ran.items()) if len(names) > 1]
    # Ids are compared whole (T562: GO190 does not stand for GO19). An id that ends in its number may be a family's (a
    # block's gate names GW27, its cases are GW27a, GW27b); where such an id is a case too (CB1), its family hides it.
    families = {m.group(1) for m in (re.match(r"([A-Za-z]+\d+)[^\d]", r) for r in ran) if m}
    for case in sorted({c for p in parts.values() for c in p["left"] or []}):
        if case not in ran and case not in families:
            faults.append(f"{case} ran in no part")
    return faults


def skipped_cases(out):
    """T595: the tests a unittest file skipped itself, name to reason, from its verbose output ("test_x (__main__.C.test_x)
    ... skipped 'why'", a docstring's first line between the two). Those its "OK (skipped=N)" counts and no line names (a
    whole class skipped in setUpClass, or a file run without -v) are one entry, so none goes unsaid."""
    found = {}
    for m in re.finditer(r"^(\w+) \((?:__main__\.)?([\w.]+)\)(?:\n[^\n]*)? \.\.\. skipped (['\"])(.*)\3$", out, re.M):
        name, where = m.group(1), m.group(2)
        found[where if where.split(".")[-1] == name else f"{where}.{name}"] = m.group(4)
    counts = re.findall(r"^(?:OK|FAILED) \(.*?\bskipped=(\d+)", out, re.M)
    more = (int(counts[-1]) if counts else 0) - len(found)
    if more > 0:
        found["(unnamed)"] = f"{more} skipped without a line of their own"
    return found


def run_one(name, cmd, root, env=None, parts=None, log=None):
    t0 = time.monotonic()
    try:
        p = subprocess.run(cmd, cwd=root, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, stdin=subprocess.DEVNULL,
                           timeout=TIMEOUT_S, env=env)
        code, out = p.returncode, p.stdout.decode("utf-8", "replace")
    except subprocess.TimeoutExpired as e:
        code, out = "timeout", (e.stdout or b"").decode("utf-8", "replace") + f"\n(timed out after {TIMEOUT_S} s)"
    except OSError as e:
        code, out = "error", f"{type(e).__name__}: {e}"
    r = {"file": name, "ok": code == 0, "seconds": round(time.monotonic() - t0, 1)}
    if parts is not None and name.startswith(HOOKS_NAME + " "):
        parts[name.split(" ")[-1]] = p = read_part(out.replace("\r\n", "\n"))
        r["cases"] = p["total"]
        if log:
            with open(log + "-hooks-" + name[-3] + ".log", "w", encoding="utf-8") as f:
                f.write(out)
    else:
        cases = skipped_cases(out.replace("\r\n", "\n"))
        if cases:
            r["skippedCases"] = cases
    if code != 0:
        r["exit"] = code
        lines = out.replace("\r\n", "\n").rstrip("\n").split("\n")
        r["tail"] = lines[-TAIL_LINES:]
        # The failed cases by name, wherever they are in the output: unittest's FAIL:/ERROR: headers, the hook tests' FAIL lines.
        fails = [x for x in lines if x.startswith(("FAIL", "ERROR:"))]
        if fails:
            r["failLines"] = fails[:FAIL_LINES]
    return r


def plan(root, hooks=True):
    """The runs in order: (name, command or None, skip reason or None, environment or None)."""
    runs = []
    for path in sorted(glob.glob(os.path.join(root, "tools", "test_*.py"))):
        name = os.path.basename(path)
        need = SKIP_WITHOUT.get(name)
        if need and need[0] == "powershell" and os.name == "nt" and not have(need[0]):
            # Every Windows PC has it: missing there is a broken PATH, not a machine without it. Failed here, since some of
            # these files, run by hand, skip themselves and exit 0.
            runs.append(("tools/" + name, [sys.executable, "-I", "-c", f"raise SystemExit({'on Windows, yet no powershell on PATH: ' + need[1]!r})"], None, None))
        elif need and not have(need[0]):
            runs.append(("tools/" + name, None, need[1], None))
        else:
            with open(path, encoding="utf-8") as f:
                verbose = ["-v"] if re.search(r"^\s*unittest\.main\(\)", f.read(), re.M) else []  # names its skipped tests
            runs.append(("tools/" + name, [sys.executable, "-I", os.path.join("tools", name), *verbose], None, None))
    if hooks:
        name = HOOKS_NAME
        if not os.path.isfile(os.path.join(root, HOOKS)):
            runs.append((name, None, "no " + name + " in this tree", None))
        elif not have("node"):
            runs.append((name, None, "needs node to run the hook tests", None))
        elif os.name != "nt" and not os.environ.get("RUN_TOOL_TESTS_HOOKS_ANYWHERE"):
            runs.append((name, None, HOOKS_OFF_WINDOWS, None))
        else:
            # The hook tests spawn `bash`; a PowerShell session (tools/verify-task.ps1) has Git Bash off its PATH.
            b = bash_dir()
            if b is None:
                runs.append((name, None, "needs bash (Git Bash on Windows) to run the hook tests", None))
            else:
                env = dict(os.environ)
                env["PATH"] = b + os.pathsep + env.get("PATH", "")
                for k in range(1, HOOK_PARTS + 1):
                    part = f"{k}/{HOOK_PARTS}"
                    runs.append((f"{name} {part}", ["node", HOOKS, "--part", part], None, env))
    return runs


def main(argv=None):
    ap = argparse.ArgumentParser(description="Run every tools/test_*.py and the hook tests; one JSON report.")
    ap.add_argument("--root", default=os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
    ap.add_argument("--out", help="also write the report to this file")
    ap.add_argument("--no-hooks", action="store_true", help="leave out node .claude/hooks/test-hooks.js")
    ap.add_argument("--jobs", type=int, default=2, help="2 runs the hook tests' parts beside each other and the Python files; 1 runs all in turn")
    a = ap.parse_args(argv)
    root = os.path.abspath(a.root)
    t0 = time.monotonic()
    runs = plan(root, hooks=not a.no_hooks)
    results = {}
    parts = {}
    log = os.path.splitext(os.path.abspath(a.out))[0] if a.out else None
    if log:
        os.makedirs(os.path.dirname(log), exist_ok=True)
    for name, cmd, why, _ in runs:
        if cmd is None:
            results[name] = {"file": name, "ok": True, "seconds": 0.0, "skipped": why}
            print(f"run-tool-tests: {name} skipped: {why}", file=sys.stderr, flush=True)

    def lane(items):
        for name, cmd, _, env in items:
            results[name] = run_one(name, cmd, root, env, parts, log)
            r = results[name]
            print(f"run-tool-tests: {name} {'ok' if r['ok'] else 'FAILED'} {r['seconds']} s", file=sys.stderr, flush=True)
            for case, why in r.get("skippedCases", {}).items():
                print(f"run-tool-tests: {name} {case} skipped: {why}", file=sys.stderr, flush=True)

    todo = [r for r in runs if r[1] is not None]
    slow = [r for r in todo if r[0].startswith(HOOKS_NAME)] if a.jobs > 1 else []
    rest = [r for r in todo if r not in slow]
    threads = [threading.Thread(target=lane, args=(items,)) for items in [[r] for r in slow] + [rest] if items]
    for t in threads:
        t.start()
    for t in threads:
        t.join()

    files = [results[name] for name, *_ in runs]
    if parts:
        rows = [r for r in files if r["file"].startswith(HOOKS_NAME + " ")]
        faults = split_faults(dict(sorted(parts.items())), all(r["ok"] for r in rows))
        files.append({"file": HOOKS_NAME, "ok": not faults, "seconds": max(r["seconds"] for r in rows),
                      "cases": sum(r["cases"] or 0 for r in rows), "parts": len(rows)})
        if faults:
            files[-1]["faults"] = faults[:FAIL_LINES]
    failed = [r["file"] for r in files if not r["ok"]]
    report = {"ok": not failed, "files": files, "passed": sum(1 for r in files if r["ok"] and "skipped" not in r),
              "failed": failed, "skipped": {r["file"]: r["skipped"] for r in files if "skipped" in r},
              "skippedCases": {r["file"]: r["skippedCases"] for r in files if "skippedCases" in r},
              "seconds": round(time.monotonic() - t0, 1)}
    text = json.dumps(report, indent=1)
    if a.out:
        with open(a.out, "w", encoding="utf-8") as f:
            f.write(text + "\n")
    print(text)
    return 0 if not failed else 1


if __name__ == "__main__":
    sys.exit(main())
