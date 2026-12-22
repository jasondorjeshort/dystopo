"""T154: merge-log.py offline, on a two-task board: the Status line after a middle task's Done-when and after the last
task's, with the file ending in a blank line, in one newline and in none; the log entry and the changelog line; and the
whole script in a scratch git repository, where a refused task leaves every file as it was. T185: an entry that does not start
with the bold date and the task (wave 22's dash entries) is refused with the stated message, every file left as it was.

    python -I tools/test_merge_log.py
"""
import importlib.util
import os
import shutil
import subprocess
import sys
import tempfile

here = os.path.dirname(os.path.abspath(__file__))
spec = importlib.util.spec_from_file_location("merge_log", os.path.join(here, "merge-log.py"))
ml = importlib.util.module_from_spec(spec)
spec.loader.exec_module(ml)

BOARD = ("# Tasks\n\n## Wave 1\n\n"
         "### T1. First task\n**Goal:** one.\n**Owns:** a.\n**Done when:** a works.\n\n"
         "### T2. Second task\n**Goal:** two.\n**Owns:** b.\n**Done when:** b works.")
PLANNING = "# Planning\n\n## Log\n\n**2026-01-01: T0 merged: zero.** Text.\n\n" + ml.LOG_ANCHOR + " and more.\n"
CHANGELOG = "# Changelog\n\n## Unreleased\n\n(nothing yet)\n\n## v0.1.0\n\n- old\n"
S1, S2 = "**Status: merged (aaa1111).** One.", "**Status: merged (bbb2222).** Two."

# A middle task: the Status line goes between its Done-when and the blank line before the next task.
out, title = ml.add_status(BOARD + "\n", "T1", S1)
assert title == "T1. First task", title
assert "**Done when:** a works.\n" + S1 + "\n\n### T2." in out, out
# The last task, the file ending in one newline, in none, and in a blank line (the case that worked before T154).
for ending in ("\n", "", "\n\n"):
    out, title = ml.add_status(BOARD + ending, "T2", S2)
    assert title == "T2. Second task", title
    assert out == BOARD + "\n" + S2 + (ending if ending else "\n"), repr(out[-80:])
# Both in turn, and a second Status refused.
both, _ = ml.add_status(ml.add_status(BOARD, "T2", S2)[0], "T1", S1)
assert both.count("**Status:") == 2 and both.endswith(S2 + "\n"), repr(both[-80:])
for task, status in (("T1", S1), ("T2", S2)):
    try:
        ml.add_status(both, task, status)
        raise SystemExit(f"a second Status line for {task} was not refused")
    except AssertionError:
        pass

# T562: a task written "**Goal, Owns, Done when:**" (T535 and T537, whose Status lines landed under the next task), the
# first with a fenced Checks block; the last task before a "## " heading; one with no blank line before the next heading.
MERGED = ("# Tasks\n\n## Wave 60\n\n"
          "### T535. Sky plot\n**Goal, Owns, Done when:** the idea's Plan. **Checks:**\n```\n{\"checks\":[]}\n```\n\n"
          "### T536. Gap\n**Goal:** g.\n**Done when:** d.\n\n"
          "### T537. Long press\n**Goal, Owns, Done when:** the idea's Plan.\n**Checks:** none, a `**Status:**` line comes later.\n"
          "### T538. Trip card\n**Goal, Owns, Done when:** p.\n\n"
          "## Later\n\n- **Done when:** not a task.\n")
for t, before, after in (("T535", "```", "\n\n### T536. "), ("T536", "**Done when:** d.", "\n\n### T537. "),
                         ("T537", "line comes later.", "\n### T538. "), ("T538", "**Goal, Owns, Done when:** p.", "\n\n## Later\n")):
    out, _ = ml.add_status(MERGED, t, S1)
    assert before + "\n" + S1 + after in out, f"{t}'s Status line is not at the end of its own section:\n{out}"
    assert out.replace("\n" + S1, "") == MERGED, out
every = MERGED
for t in ("T535", "T536", "T537", "T538"):  # one task's Status line does not refuse another's
    every, _ = ml.add_status(every, t, S1)
assert every.count(S1) == 4, every

# The log entry before the anchor; the same task refused twice.
entry = "**2026-10-27: T2 merged: second task.** Did it."
log = ml.add_log(PLANNING, "T2", entry)
assert entry + "\n\n" + ml.LOG_ANCHOR in log, log
try:
    ml.add_log(log, "T2", entry)
    raise SystemExit("a second log entry for T2 was not refused")
except AssertionError:
    pass

# The changelog line under a new date heading, then a second line under the same heading, newest first.
cl, line = ml.add_changelog(CHANGELOG, "T2", "T2. Second task", entry)
assert line == "- T2: Second task", line
assert "## Unreleased\n\n### 2026-10-27\n\n- T2: Second task\n\n## v0.1.0" in cl, cl
cl, _ = ml.add_changelog(cl, "T1", "T1. First task", "**2026-10-27: T1 merged: first.** x", "12")
assert "### 2026-10-27\n\n- T1: First task (#12)\n- T2: Second task\n" in cl, cl

# T562: a release cut renames `## Unreleased` to the release (v0.1.58, v0.1.59): the section comes back above it.
CUT = CHANGELOG.replace("## Unreleased\n\n(nothing yet)", "## v0.1.1 (2026-10-26)\n\n### 2026-10-26\n\n- T0: Zero")
cl, _ = ml.add_changelog(CUT, "T2", "T2. Second task", entry)
assert cl == CUT.replace("## v0.1.1", "## Unreleased\n\n### 2026-10-27\n\n- T2: Second task\n\n## v0.1.1"), cl
cl, _ = ml.add_changelog("# Changelog\n", "T2", "T2. Second task", entry)
assert cl == "# Changelog\n\n## Unreleased\n\n### 2026-10-27\n\n- T2: Second task\n\n", repr(cl)

# T185: the opening checked; a dash entry, an undated one, another task's and one with no closing bold are refused.
assert ml.check_entry("T2", entry) == "2026-10-27"
assert ml.check_entry("T126", "**2026-10-23: T126 merged (PR #19): spoken turn directions, off by default.** x") == "2026-10-23"
assert ml.check_entry("T2", "**2026-10-27: T2 merged: `shared`'s v0.1.15 part, done.** More.") == "2026-10-27"
for bad, says in (("- 2026-10-27: T2 merged: second task. Did it.", "must start with the bold date"),
                  ("- **2026-10-27: T2 merged: second task.** Did it.", "must start with the bold date"),
                  ("**T2 merged: second task.** Did it.", "must start with the bold date"),
                  ("**2026-10-27: T2 merged: second task. Did it.", "must start with the bold date"),
                  ("**2026-10-27: T3 merged: third task.** Did it.", "is for T3, not T2")):
    try:
        ml.check_entry("T2", bad)
        raise SystemExit(f"{bad!r} was not refused")
    except ValueError as e:
        assert says in str(e) and "nothing was written" in str(e), str(e)

# T452: a lettered task beside its unlettered sibling (and the reverse): each id matched whole, each its own lines.
LB = ("# Tasks\n\n### T43. Short\n**Goal:** g.\n**Done when:** d.\n\n"
      "### T443. Cells\n**Goal:** g.\n**Done when:** d.\n\n"
      "### T443b. Cells walk\n**Goal:** g.\n**Done when:** d.\n")
for order in (("T443", "T443b"), ("T443b", "T443")):
    tb, pl, cl = LB, PLANNING, CHANGELOG
    for t in order:
        e = f"**2026-12-04: {t} merged: {t} done.** x"
        assert ml.check_entry(t, e) == "2026-12-04"
        pl = ml.add_log(pl, t, e)
        tb, title = ml.add_status(tb, t, f"**Status: merged ({t}).** s")
        cl, line = ml.add_changelog(cl, t, title, e)
        assert line.startswith(f"- {t}: "), line
    for t in ("T443", "T443b"):
        assert tb.count(f"**Status: merged ({t}).**") == 1
        assert f"- {t}: " in cl and pl.count(f"{t} merged:") == 1, (t, cl)
    h0, h1, h2 = tb.index("### T43. "), tb.index("### T443. "), tb.index("### T443b. ")
    assert "**Status:" not in tb[h0:h1]  # T43 untouched
    assert "(T443)" in tb[h1:h2] and "(T443b)" not in tb[h1:h2]
    assert "(T443b)" in tb[h2:] and "(T443)" not in tb[h2:]
try:
    ml.add_log(ml.add_log(PLANNING, "T443b", "**2026-12-04: T443b merged: x.** y"), "T443b", "z")
    raise SystemExit("a second T443b entry was not refused")
except AssertionError:
    pass
assert ml.check_entry("T443b", "**2026-12-04: T443b merged: x.** y") == "2026-12-04"
for t, e in (("T443", "**2026-12-04: T443b merged: x.** y"), ("T443b", "**2026-12-04: T443 merged: x.** y")):
    try:
        ml.check_entry(t, e)
        raise SystemExit(f"{t} accepted {e!r}")
    except ValueError as ex:
        assert "is for" in str(ex)
for bad in ("T443B", "T443bc", "443b", "T"):
    try:
        ml.check_entry(bad, "**2026-12-04: T443b merged: x.** y")
        raise SystemExit(f"{bad!r} accepted")
    except ValueError as ex:
        assert "not a task id" in str(ex)

# The script end to end in a scratch repository, on the last task of a board that ends without a blank line.
d = tempfile.mkdtemp(prefix="t154-merge-log-")
try:
    def write(rel, text):
        p = os.path.join(d, rel)
        os.makedirs(os.path.dirname(p), exist_ok=True)
        with open(p, "w", encoding="utf-8", newline="\n") as f:
            f.write(text)
        return p

    def read(rel):
        with open(os.path.join(d, rel), encoding="utf-8") as f:
            return f.read()

    write("docs/TASKS.md", BOARD + "\n")
    write("docs/PLANNING.md", PLANNING)
    write("CHANGELOG.md", CHANGELOG)
    subprocess.run(["git", "init", "-q", d], check=True)
    ef, sf = write("entry.txt", entry + "\n"), write("status.txt", S2 + "\n")
    script = os.path.join(here, "merge-log.py")
    r = subprocess.run([sys.executable, "-I", script, "T2", ef, sf], cwd=d, capture_output=True, text=True)
    assert r.returncode == 0, r.stderr
    assert r.stdout.startswith("ok T2 | changelog: - T2: Second task"), r.stdout
    assert read("docs/TASKS.md") == BOARD + "\n" + S2 + "\n"
    assert entry + "\n\n" + ml.LOG_ANCHOR in read("docs/PLANNING.md")
    assert "- T2: Second task" in read("CHANGELOG.md")
    # Run again: the log refuses T2, and no file changes (all three are computed before any is written).
    before = [read(p) for p in ("docs/TASKS.md", "docs/PLANNING.md", "CHANGELOG.md")]
    r = subprocess.run([sys.executable, "-I", script, "T2", ef, sf], cwd=d, capture_output=True, text=True)
    assert r.returncode != 0 and "already logged" in r.stderr, (r.returncode, r.stderr[-300:])
    assert before == [read(p) for p in ("docs/TASKS.md", "docs/PLANNING.md", "CHANGELOG.md")]
    # T185: a dash entry for the board's other task is refused with the message, and still no file changes.
    df, sf1 = write("dash.txt", "- 2026-10-27: T1 merged: first task. Did it.\n"), write("status1.txt", S1 + "\n")
    r = subprocess.run([sys.executable, "-I", script, "T1", df, sf1], cwd=d, capture_output=True, text=True)
    assert r.returncode != 0 and "refused: the entry must start with the bold date, **YYYY-MM-DD: T1 merged: <title>.**" in r.stderr, \
        (r.returncode, r.stderr[-300:])
    assert r.stdout == "", r.stdout  # no changelog line printed for a line never written
    assert before == [read(p) for p in ("docs/TASKS.md", "docs/PLANNING.md", "CHANGELOG.md")]
finally:
    shutil.rmtree(d, ignore_errors=True)

print("test_merge_log: ok")
