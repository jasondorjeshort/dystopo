"""T401: tools/sweep-parts.py and its map tools/sweep-parts.json.

The answers the task's Done when names, on the files of four past merges (kept here, so a shallow clone tests them too;
where the commits are in the history the git-read lists are checked against these): T394's tour tool and two reference
lines answer device-tour alone; T392's launch change names update; T360's coverage panel reaches two-maps; a change to
the app's viewshed/ alone is a narrow set; a file no rule names answers every part (fail closed), on its own and among
docs. Then: check is never in an answer and the gate after a fix adds it with the red parts; a set of every device part
is a whole sweep; the most specific pattern wins; a bad map is refused; the map against sweep.ps1 -ListParts (the same
parts, order, device, build and default; every part named by a rule) on a fake list and on the real one where
PowerShell runs; a fake startup report with a stage over its ceiling is red (exit 1); a unified diff's files. T454c: each shipped
footprint mask answers shared-footprints' parts (shared-sources' but server), not every part; RoutingGraphBuilder.kt and a
devtool file reach roads-fitness; boundaries/regions.txt routes by shared-borders. T528: the record-based ceilings from
-ListParts on tools/sweep-times-fixture.jsonl (table, record, cap, override; the window of three; another label; the parts
that keep the table; -NoRecord and an empty record give the table), and in a throwaway repository with a fake gradlew a
real `-Only server` run: recorded when it passes on its first run, not when it fails, under -NoRecord or with an injected
part; past its table inside its record it finishes ok (-InjectSlow); a hang ends at the cap (-InjectHang).

    python -I tools/test_sweep_parts.py
"""
import importlib.util
import json
import os
import shutil
import subprocess
import sys
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.dirname(HERE)
TOOL = os.path.join(HERE, "sweep-parts.py")
spec = importlib.util.spec_from_file_location("sweep_parts", TOOL)
sp = importlib.util.module_from_spec(spec)
spec.loader.exec_module(sp)

APP = "androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app"
APP_TEST = "androidApp/src/test/kotlin/io/github/jasondorjeshort/dystopo/app"
SHARED = "shared/src/commonMain/kotlin/io/github/jasondorjeshort/dystopo"
DEVTOOL = "devtool/src/main/kotlin/io/github/jasondorjeshort/dystopo/devtool"
FOOTPRINTS = "shared/src/commonMain/resources/footprints"

# git diff --name-only <merge>^1 <merge>, read 2026-11-29.
COMMITS = {
    "1be97a6f": ("T394", ["docs/reference/android-emulator.md", "docs/reference/windows-and-shells.md", "tools/android-check.py",
                          "tools/test_android_check.py"]),
    "55d38f08": ("T392", [f"{APP}/ContourCache.kt", f"{APP}/StartupTrace.kt", f"{APP}/launch/AppLaunch.kt", f"{APP}/launch/LaunchRunner.kt",
                          f"{APP_TEST}/launch/LaunchRunnerTest.kt", "docs/reference/android-app.md", "docs/reference/android-emulator.md",
                          "tools/launch-budget.json"]),
    "e7419f45": ("T360", [f"{APP}/MapLayout.kt", f"{APP}/help/Help.kt", f"{APP}/online/CoveragePanel.kt", f"{APP}/online/OnlineOverlay.kt",
                          f"{APP}/online/OnlineView.kt", f"{APP_TEST}/help/HelpRegistryTest.kt", f"{APP_TEST}/online/CoveragePanelTest.kt",
                          "docs/ideas/2026-11-22-a-coverage-and-source-panel-under-the-status-chip.md", "docs/reference/android-app.md",
                          "docs/reference/android-debug-routes.md", f"{SHARED}/packs/Holdings.kt",
                          "shared/src/commonTest/kotlin/io/github/jasondorjeshort/dystopo/packs/HoldingsTest.kt", "tools/a11y-baseline.json",
                          "tools/android-a11y.py", "tools/sweep.ps1", "tools/test_android_a11y.py"]),
    "21c97112": ("T395", [f"{APP}/terrain/TerrainRead.kt", f"{APP_TEST}/terrain/PointRuleTest.kt",
                          "devtool/src/main/kotlin/io/github/jasondorjeshort/dystopo/devtool/ShadeCommand.kt", "docs/reference/devtool-commands.md",
                          f"{SHARED}/tiles/DemPyramid.kt", "shared/src/commonTest/kotlin/io/github/jasondorjeshort/dystopo/tiles/DemPyramidBoundsTest.kt"]),
}


def real_map():
    return sp.load_map(sp.MAP)


def run_tool(*args, stdin=None):
    p = subprocess.run([sys.executable, "-I", TOOL, *args], capture_output=True, text=True, encoding="utf-8", input=stdin, timeout=300)
    try:
        return p.returncode, json.loads(p.stdout)
    except ValueError:
        return p.returncode, {"raw": p.stdout + p.stderr}


def has_commit(sha):
    try:
        return subprocess.run(["git", "-C", REPO, "cat-file", "-e", sha + "^{commit}"], capture_output=True, timeout=60).returncode == 0
    except (OSError, subprocess.SubprocessError):
        return False


class DoneWhen(unittest.TestCase):
    def setUp(self):
        self.pm = real_map()

    def test_t394_answers_device_tour_alone(self):
        a = self.pm.answer(COMMITS["1be97a6f"][1])
        self.assertEqual(a["parts"], ["device-tour"])
        self.assertEqual(a["optIn"], ["phone-tour"])  # the phone's tour reads the same tool, opt-in, never in parts
        self.assertFalse(a["every"] or a["launchPath"] or a["unmapped"])

    def test_t392_names_update_and_judges_startup(self):
        a = self.pm.answer(COMMITS["55d38f08"][1])
        for p in ("update", "startup", "device-tour"):
            self.assertIn(p, a["parts"])
        self.assertTrue(a["launchPath"] and a["startup"])
        self.assertFalse(a["every"] or a["everyDevice"])
        self.assertIn(f"{APP}/launch/AppLaunch.kt", a["launchFiles"])

    def test_t360_includes_two_maps(self):
        files = COMMITS["e7419f45"][1]
        a = self.pm.answer(files)
        self.assertIn("two-maps", a["parts"])
        self.assertEqual(a["everyBecause"], ["tools/sweep.ps1"])  # one file that runs every part
        narrow = self.pm.answer([f for f in files if f != "tools/sweep.ps1"])  # and without it, from the online column
        self.assertIn("two-maps", narrow["parts"])
        self.assertFalse(narrow["every"])

    def test_viewshed_alone_is_narrow(self):
        a = self.pm.answer([f"{APP}/viewshed/ViewshedSession.kt", f"{APP}/viewshed/ViewshedText.kt"])
        self.assertEqual(a["parts"], ["a11y", "features-sky", "apk-strings"])
        self.assertFalse(a["every"] or a["everyDevice"] or a["launchPath"])

    def test_an_unmapped_file_answers_every_part(self):
        every = self.pm.builtin["all"]
        for f in ("somewhere/new-tool.txt", f"{APP}/NewRootFile.kt", f"{APP}/newpackage/Thing.kt"):
            a = self.pm.answer([f])
            self.assertEqual(a["parts"], every, f)
            self.assertEqual((a["every"], a["everyDevice"], a["unmapped"], a["launchPath"]), (True, True, [f], True), f)
        a = self.pm.answer(["docs/reference/x.md", "README.md", "brand/new.cfg"])  # among files that answer nothing
        self.assertEqual((a["parts"], a["unmapped"]), (every, ["brand/new.cfg"]))
        self.assertNotIn("check", every)
        self.assertNotIn("matrix", every)

    def test_t395_merge_reads_its_parts(self):
        a = self.pm.answer(COMMITS["21c97112"][1])
        self.assertIn("two-maps", a["parts"])
        self.assertFalse(a["every"])

    def test_git_lists_match_where_the_commits_are_here(self):
        for sha, (task, files) in COMMITS.items():
            if not has_commit(sha):
                continue
            with self.subTest(task=task):
                self.assertEqual(sorted(sp.commit_files(REPO, sha)), sorted(files))
                code, j = run_tool("--commit", sha, "--brief", "--repo", REPO)
                self.assertEqual(code, 0, j)
                self.assertEqual(j["parts"], self.pm.answer(files)["parts"])


class Answers(unittest.TestCase):
    def setUp(self):
        self.pm = real_map()

    def test_docs_and_tests_answer_nothing(self):
        a = self.pm.answer(["docs/TASKS.md", "CLAUDE.md", ".claude/skills/wave/SKILL.md", f"{APP_TEST}/x/YTest.kt", "tools/test_sweep_parts.py"])
        self.assertEqual((a["parts"], a["every"], a["launchPath"]), ([], False, False))

    def test_check_is_never_an_answer_and_the_gate_adds_it(self):
        a = self.pm.answer(["tools/android-check.py"])
        self.assertNotIn("check", a["parts"])
        g = self.pm.gate(a, ["update", "a11y"], "out\\sweep-x")
        self.assertEqual(g["parts"], ["check", "device-tour", "a11y", "update"])
        self.assertFalse(g["wholeSweep"])
        self.assertIn("-Only check,device-tour,a11y,update -RerunOf out\\sweep-x", g["command"])
        g = self.pm.gate(self.pm.answer(["tools/sweep.ps1"]), ["update"])
        self.assertTrue(g["wholeSweep"])
        self.assertIsNone(g["command"])
        with self.assertRaises(sp.MapError):
            self.pm.gate(a, ["nope"])

    def test_cli_gate_and_errors(self):
        code, j = run_tool("tools/android-check.py", "--red", "update", "--brief")
        self.assertEqual(code, 0, j)
        self.assertEqual(j["gate"]["parts"], ["check", "device-tour", "update"])
        code, j = run_tool("tools/android-check.py", "--red", "nope")
        self.assertEqual(code, 2)
        self.assertIn("no sweep part", j["error"])

    def test_paths_are_normalised(self):
        a = self.pm.answer(["./tools\\android-check.py"])
        self.assertEqual(a["parts"], ["device-tour"])

    def test_opt_in_parts_stay_apart(self):
        a = self.pm.answer([f"{APP}/MapLayout.kt"])
        self.assertIn("matrix", a["optIn"])
        self.assertNotIn("matrix", a["parts"])

    def test_diff_files(self):
        text = ("diff --git a/tools/android-check.py b/tools/android-check.py\nindex 1..2 100644\n--- a/tools/android-check.py\n"
                "+++ b/tools/android-check.py\n@@ -1 +1 @@\n-a\n+b\ndiff --git a/docs/old.md b/docs/new.md\nsimilarity index 90%\n"
                "--- /dev/null\n+++ b/docs/added.md\n")
        self.assertEqual(sp.files_of_diff(text), ["docs/added.md", "docs/new.md", "docs/old.md", "tools/android-check.py"])
        code, j = run_tool("--diff", "-", "--brief", stdin=text)
        self.assertEqual((code, j["parts"]), (0, ["device-tour"]))


class BranchRef(unittest.TestCase):
    """T560: --branch task/Tnn where only origin/task/Tnn exists (the main checkout, a task branch another worktree pushed)."""

    def setUp(self):
        self.repo = tempfile.mkdtemp(prefix="sweep-parts-branch-")
        self.addCleanup(shutil.rmtree, self.repo, ignore_errors=True)
        self.git("init", "-q")
        self.commit("README.md")
        self.git("update-ref", "refs/remotes/origin/main", "HEAD")
        self.commit("tools/android-check.py")
        self.git("update-ref", "refs/remotes/origin/task/T9", "HEAD")

    def git(self, *args):
        subprocess.run(["git", "-C", self.repo, "-c", "core.hooksPath=", "-c", "user.name=t560", "-c", "user.email=t560@example.invalid", *args],
                       check=True, capture_output=True, timeout=60)

    def commit(self, file):
        path = os.path.join(self.repo, *file.split("/"))
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(path, "w", encoding="ascii") as f:
            f.write("x\n")
        self.git("add", "-A")
        self.git("commit", "-q", "-m", file)

    def test_falls_back_to_origin_and_a_local_branch_wins(self):
        code, j = run_tool("--branch", "task/T9", "--repo", self.repo)
        self.assertEqual((code, j["source"]["range"]), (0, "origin/main...origin/task/T9"), j)
        self.assertEqual([x["file"] for x in j["byFile"]], ["tools/android-check.py"])
        self.git("branch", "task/T9", "origin/main")
        code, j = run_tool("--branch", "task/T9", "--repo", self.repo)
        self.assertEqual((code, j["source"]["range"], j["files"]), (0, "origin/main...task/T9", 0), j)
        code, j = run_tool("--branch", "task/T8", "--repo", self.repo)
        self.assertEqual(code, 2)
        self.assertIn("origin/main...task/T8", j["error"])


class Wave55Rules(unittest.TestCase):
    """T454c: the rules for wave 55's resource folders and T436's roads-fitness."""

    def setUp(self):
        self.pm = real_map()

    def rule(self, rid):
        return next(r for r in self.pm.rules if r["id"] == rid)

    def footprint_files(self):
        names = sorted(n for n in os.listdir(os.path.join(REPO, FOOTPRINTS)) if n.endswith(".txt"))
        self.assertTrue(names, "no shipped footprint mask to test")
        return [f"{FOOTPRINTS}/{n}" for n in names] + [f"{FOOTPRINTS}/a-new-mask.txt"]

    def test_a_footprint_mask_answers_its_rule_not_every_part(self):
        want = [p for p in self.rule("shared-sources")["parts"] if p != "server"]  # the gate is in the sources; server only installs
        self.assertEqual(self.rule("shared-footprints")["parts"], want)
        for f in self.footprint_files():
            with self.subTest(file=f):
                self.assertEqual(self.pm.rule_for(f)["id"], "shared-footprints")
                a = self.pm.answer([f])
                self.assertEqual(a["parts"], want)
                self.assertFalse(a["every"] or a["unmapped"] or a["launchPath"])
                for p in ("two-maps", "features-sky", "apk-strings"):
                    self.assertIn(p, a["parts"])
                self.assertNotIn("roads-fitness", a["parts"])
        code, j = run_tool(f"{FOOTPRINTS}/3dep.txt", "--brief")
        self.assertEqual((code, j["parts"], j["every"]), (0, want, False))

    def test_routing_graph_builder_reaches_roads_fitness(self):
        f = f"{SHARED}/routing/RoutingGraphBuilder.kt"
        self.assertTrue(os.path.isfile(os.path.join(REPO, f)), f)  # the path the rule assumes
        self.assertEqual(self.pm.rule_for(f)["id"], "shared-routing")
        a = self.pm.answer([f])
        for p in ("roads-fitness", "routes", "route-sheet"):
            self.assertIn(p, a["parts"])
        self.assertFalse(a["every"])

    def test_a_devtool_file_reaches_roads_fitness(self):
        self.assertIn("roads-fitness", self.pm.expand(["@devtool"], "test"))
        for f in (f"{DEVTOOL}/Main.kt", f"{DEVTOOL}/footprints/Catalogue.kt", "devtool/build.gradle.kts"):
            with self.subTest(file=f):
                self.assertEqual(self.pm.rule_for(f)["id"], "devtool")
                a = self.pm.answer([f])
                self.assertIn("roads-fitness", a["parts"])
                self.assertFalse(a["every"])
        self.assertEqual(self.pm.answer([f"{DEVTOOL}/RoadsSurvey.kt"])["parts"], ["roads-fitness"])  # T436's own rule stays narrow

    def test_regions_route_by_shared_borders(self):
        f = "shared/src/commonMain/resources/boundaries/regions.txt"
        self.assertTrue(os.path.isfile(os.path.join(REPO, f)), f)
        self.assertEqual(self.pm.rule_for(f)["id"], "shared-borders")
        a = self.pm.answer([f])
        self.assertEqual((a["parts"], a["every"]), (["search", "features", "apk-strings"], False))


def tiny_map(rules, parts=None, groups=None):
    parts = parts or [{"name": "check", "device": False, "build": None, "default": True},
                      {"name": "a", "device": False, "build": None, "default": True},
                      {"name": "b", "device": True, "build": "debug", "default": True},
                      {"name": "c", "device": True, "build": "release", "default": True},
                      {"name": "m", "device": True, "build": "release", "default": False}]
    return sp.PartsMap({"schema": 1, "roots": {"r": "x/y"}, "parts": parts, "groups": groups or {}, "rules": rules})


class Matching(unittest.TestCase):
    def test_the_most_specific_pattern_wins(self):
        pm = tiny_map([{"id": "all", "files": ["x/**"], "parts": ["a"]},
                       {"id": "deep", "files": ["x/y/**"], "parts": ["b"]},
                       {"id": "kt", "files": ["{r}/*.kt"], "parts": ["c"]},
                       {"id": "one", "files": ["x/y/Z.kt"], "parts": []},
                       {"id": "tie1", "files": ["q/*.a"], "parts": ["a"]},
                       {"id": "tie2", "files": ["q/a.*"], "parts": ["b"]}])
        for f, rule in (("x/k.txt", "all"), ("x/y/k.txt", "deep"), ("x/y/k/l.kt", "deep"), ("x/y/W.kt", "kt"), ("x/y/Z.kt", "one"), ("q/a.a", "tie1")):
            self.assertEqual(pm.rule_for(f)["id"], rule, f)
        self.assertIsNone(pm.rule_for("z/w"))

    def test_groups_and_every(self):
        pm = tiny_map([{"id": "g", "files": ["g/**"], "parts": ["@grp"]}, {"id": "e", "files": ["e"], "every": True, "parts": []},
                       {"id": "d", "files": ["d"], "parts": ["@device", "m"]}], groups={"grp": ["a", "@release"]})
        self.assertEqual(pm.answer(["g/1"])["parts"], ["a", "c"])
        a = pm.answer(["e"])
        self.assertEqual((a["parts"], a["every"], a["everyBecause"]), (["a", "b", "c"], True, ["e"]))
        a = pm.answer(["d"])
        self.assertEqual((a["parts"], a["optIn"], a["everyDevice"]), (["b", "c"], ["m"], True))

    def test_a_bad_map_is_refused(self):
        for rules, groups, needle in (([{"files": ["a"], "parts": ["nope"]}], {}, "not a sweep part"),
                                      ([{"files": ["a"], "parts": ["check"]}], {}, "names check"),
                                      ([{"files": ["a"], "parts": ["@nope"]}], {}, "no group"),
                                      ([{"files": [], "parts": []}], {}, "names no files"),
                                      ([{"files": ["{q}/a"], "parts": []}], {}, "no root"),
                                      ([{"files": ["a"], "parts": ["@g"]}], {"g": ["@g"]}, "contains itself"),
                                      ([{"files": ["a"], "parts": []}], {"device": ["a"]}, "shadows")):
            with self.assertRaises(sp.MapError) as cm:
                tiny_map(rules, groups=groups)
            self.assertIn(needle, str(cm.exception))


class MapAgainstListParts(unittest.TestCase):
    def listed(self, pm):
        return {"schema": 1, "parts": [dict(order=i + 1, ceilingS=900, phone=n.startswith("phone-"), **p) for i, (n, p) in
                                       enumerate((p["name"], p) for p in pm.parts)]}

    def test_a_fake_list(self):
        pm = real_map()
        good = self.listed(pm)
        self.assertEqual(sp.check_map(pm, good), [])
        missing = {"parts": [p for p in good["parts"] if p["name"] != "two-maps"]}
        self.assertIn("the map names two-maps, sweep.ps1 -ListParts does not", sp.check_map(pm, missing))
        extra = {"parts": good["parts"] + [{"name": "lanes", "device": True, "build": "debug", "default": True}]}
        self.assertIn("sweep.ps1 -ListParts has lanes, the map does not", sp.check_map(pm, extra))
        flipped = json.loads(json.dumps(good))
        flipped["parts"][1]["device"] = True
        self.assertTrue(any(x.startswith("server:") for x in sp.check_map(pm, flipped)))
        swapped = json.loads(json.dumps(good))
        swapped["parts"][1], swapped["parts"][2] = swapped["parts"][2], swapped["parts"][1]
        self.assertTrue(any("order differs" in x for x in sp.check_map(pm, swapped)))

    def test_every_part_is_named_by_a_rule(self):
        pm = tiny_map([{"files": ["a"], "parts": ["a", "b"]}])
        self.assertEqual(sp.check_map(pm, self.listed(pm)), ["no rule names c: only an unmapped file would reach it",
                                                            "no rule names m: only an unmapped file would reach it"])

    @unittest.skipUnless(shutil.which("powershell") or shutil.which("pwsh"), "needs PowerShell to run tools/sweep.ps1 -ListParts")
    def test_the_real_list(self):
        code, j = run_tool("--check-map")
        self.assertEqual(code, 0, j)
        self.assertEqual(j["problems"], [])


class JudgeStartup(unittest.TestCase):
    BUDGET = {"frames": {"firstFrameMs": {"ceilingMs": 5000}}, "stages": {"packs": {"ceilingMs": 87}, "updater": {"ceilingMs": 31}}}

    def setUp(self):
        self.dir = tempfile.mkdtemp(prefix="sweep-parts-test-")
        self.budget = os.path.join(self.dir, "budget.json")
        with open(self.budget, "w", encoding="utf-8") as f:
            json.dump(self.BUDGET, f)

    def tearDown(self):
        shutil.rmtree(self.dir, ignore_errors=True)

    def report(self, packs, updater):
        path = os.path.join(self.dir, "startup.json")
        with open(path, "w", encoding="utf-8") as f:
            json.dump({"medians": {"firstFrameMs": 3900}, "stageMedians": [{"name": "packs", "medianMs": packs}, {"name": "updater", "medianMs": updater}],
                       "undeclared": []}, f)
        return path

    def test_within_the_budget(self):
        code, j = run_tool("--judge-startup", self.report(60, 12), "--budget", self.budget)
        self.assertEqual(code, 0, j)
        self.assertEqual((j["red"], j["stages"], j["over"]), (False, 2, []))
        self.assertEqual(j["closest"]["name"], "firstFrameMs")

    def test_a_stage_over_its_ceiling_is_red(self):
        code, j = run_tool("--judge-startup", self.report(60, 40), "--budget", self.budget)
        self.assertEqual(code, 1, j)
        self.assertTrue(j["red"])
        self.assertEqual([r["name"] for r in j["over"]], ["updater"])
        self.assertIn("stage updater: median 40 ms over its ceiling of 31 ms", j["reasons"])

    def test_against_the_real_budget(self):
        with open(os.path.join(HERE, "launch-budget.json"), encoding="utf-8") as f:
            b = json.load(f)
        path = os.path.join(self.dir, "real.json")
        with open(path, "w", encoding="utf-8") as f:
            json.dump({"medians": {k: v["ceilingMs"] - 1 for k, v in b["frames"].items()},
                       "stageMedians": [{"name": k, "medianMs": v["ceilingMs"] + (5 if k == "packs" else -1)} for k, v in b["stages"].items()]}, f)
        code, j = run_tool("--judge-startup", path)
        self.assertEqual((code, [r["name"] for r in j["over"]]), (1, ["packs"]))

    def test_no_report(self):
        code, j = run_tool("--judge-startup", os.path.join(self.dir, "none.json"))
        self.assertEqual(code, 2)
        self.assertIn("no startup report", j["error"])


SWEEP = os.path.join(HERE, "sweep.ps1")
PS = shutil.which("powershell") or shutil.which("pwsh")
FIXTURE = os.path.join(HERE, "sweep-times-fixture.jsonl")


def sweep_env(machine="fixture-pc", **extra):
    env = {k: v for k, v in os.environ.items() if k not in ("DYSTOPO_MACHINE", "DYSTOPO_SWEEP_TIMES")}
    if machine is not None:
        env["DYSTOPO_MACHINE"] = machine
    env.update(extra)
    return env


def list_parts(*args, env=None, script=SWEEP, cwd=REPO):
    p = subprocess.run([PS, "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", script, "-ListParts", *args], capture_output=True,
                       text=True, timeout=300, env=env or sweep_env(), cwd=cwd)
    assert p.returncode == 0, (p.stdout, p.stderr)
    j = json.loads(p.stdout[p.stdout.index("{"):])
    return j, {q["name"]: q for q in j["parts"]}


@unittest.skipUnless(PS, "needs PowerShell to run tools/sweep.ps1")
class RecordCeilings(unittest.TestCase):
    """T528: ceiling = min(2 x table, max(table, 1.5 x R)), R the largest counted time of the part's last three eligible runs
    on this machine label; -ListParts gives each part's ceilingS and source (table, record, cap, override)."""

    def test_the_fixture_record(self):
        j, by = list_parts("-TimesFile", FIXTURE, "-PartTimeouts", "server=30")
        self.assertEqual(j["machine"], "fixture-pc")
        want = {
            "check": (3000, "record"),         # R 2000: 1.5 R over the table of 2400, under its cap
            "notices": (900, "table"),         # R 300: under the table, the table shows
            "tour": (1200, "record"),          # R 800 of 700, 800, 600.5
            "demo-static": (900, "table"),     # the window: 1000 is older than the last three (R 300)
            "live": (1800, "cap"),             # R 1500: over the cap, the cap shows
            "sync-sim": (900, "table"),        # another machine's line
            "route-sheet": (750, "record"),    # lines that are not JSON, or carry no number, are passed over
            "a11y": (1950, "record"),          # over this label's table (1800, no per-machine entry)
            "server": (30, "override"),        # -PartTimeouts wins over the record
            "demo-serve": (900, "table"),      # no record: the table
            "device-boot": (by["device-boot"]["tableS"], "table"),  # not record-based (R 5000)
            "device-tour": (2400, "table"),    # not record-based (R 3000)
        }
        for name, (ceiling, source) in want.items():
            with self.subTest(part=name):
                self.assertEqual((by[name]["ceilingS"], by[name]["source"]), (ceiling, source), by[name])
        self.assertEqual(by["tour"]["recordS"], 800)
        self.assertIsNone(by["demo-serve"]["recordS"])
        for name in ("device-boot", "bothunits", "matrix", "device-tour"):
            self.assertFalse(by[name]["recordBased"], name)
        self.assertTrue(by["features"]["recordBased"])

    def test_no_record_and_an_empty_one_are_the_table(self):
        _, table = list_parts("-NoRecord", "-TimesFile", FIXTURE)
        self.assertEqual({q["source"] for q in table.values()}, {"table"})
        self.assertTrue(all(q["ceilingS"] == q["tableS"] and q["recordS"] is None for q in table.values()))
        tmp = tempfile.mkdtemp(prefix="t528-empty-")
        try:
            j, empty = list_parts("-TimesFile", os.path.join(tmp, "none.jsonl"))
            self.assertEqual({n: q["ceilingS"] for n, q in empty.items()}, {n: q["ceilingS"] for n, q in table.items()})
            self.assertEqual({q["source"] for q in empty.values()}, {"table"})
        finally:
            shutil.rmtree(tmp, ignore_errors=True)
        # DYSTOPO_SWEEP_TIMES is read when no -TimesFile is given; another label reads none of the fixture's lines
        _, by = list_parts(env=sweep_env(DYSTOPO_SWEEP_TIMES=FIXTURE))
        self.assertEqual((by["live"]["ceilingS"], by["live"]["source"]), (1800, "cap"))
        _, other = list_parts("-TimesFile", FIXTURE, env=sweep_env("another-pc"))
        self.assertEqual({q["source"] for q in other.values()}, {"table"})

    def test_the_upgrade_part_has_room(self):
        """T587b: with no record and with the counted times of its whole runs, the limit is past 1.5 times the slowest."""
        tmp = tempfile.mkdtemp(prefix="t587b-upgrade-")
        try:
            f = os.path.join(tmp, "times.jsonl")
            for _ in range(2):  # the first look finds no record
                q = list_parts("-TimesFile", f)[1]["upgrade"]
                self.assertEqual((q["ceilingS"], q["source"]), (4000, "table"), q)
                self.assertGreaterEqual(q["ceilingS"], 1.5 * 2613.2)
                with open(f, "w", encoding="utf-8") as fh:
                    for s in (1009.9, 2307.7, 2613.2):
                        fh.write(json.dumps({"part": "upgrade", "machine": "fixture-pc", "countedS": s, "commit": "x", "date": "2026-12-30T00:00:00"}) + "\n")
        finally:
            shutil.rmtree(tmp, ignore_errors=True)

    def test_the_window_slides(self):
        tmp = tempfile.mkdtemp(prefix="t528-window-")
        try:
            f = os.path.join(tmp, "times.jsonl")

            def add(s):
                with open(f, "a", encoding="utf-8") as fh:
                    fh.write(json.dumps({"part": "notices", "machine": "fixture-pc", "countedS": s, "commit": "x", "date": "2026-12-01T00:00:00"}) + "\n")

            for s in (1000, 100, 100):
                add(s)
            self.assertEqual(list_parts("-TimesFile", f)[1]["notices"]["ceilingS"], 1500)
            add(100)  # the 1000 s run leaves the window; the ceiling falls back to the table, never under it
            self.assertEqual((list_parts("-TimesFile", f)[1]["notices"]["ceilingS"], list_parts("-TimesFile", f)[1]["notices"]["source"]), (900, "table"))
        finally:
            shutil.rmtree(tmp, ignore_errors=True)


class FakeRepo:
    """A git repository of its own holding tools/sweep.ps1 and a gradlew.bat that exits with FAKE_GRADLE_EXIT, so `-Only
    server` is a real part run (Part, its deadline, the record) with no build; its record is the repository's own
    sweep-times.local.json, never this checkout's."""

    def __init__(self):
        self.tmp = tempfile.mkdtemp(prefix="t528-sweep-")
        self.repo = os.path.join(self.tmp, "repo")
        self.data = os.path.join(self.tmp, "data")
        os.makedirs(os.path.join(self.repo, "tools"))
        os.makedirs(self.data)
        shutil.copy(SWEEP, os.path.join(self.repo, "tools", "sweep.ps1"))
        with open(os.path.join(self.repo, "gradlew.bat"), "w", encoding="ascii") as f:
            f.write("@echo off\r\necho fake gradle %*\r\nexit /b %FAKE_GRADLE_EXIT%\r\n")
        subprocess.run(["git", "init", "-q", self.repo], check=True, capture_output=True)
        subprocess.run(["git", "-C", self.repo, "-c", "core.hooksPath=", "-c", "user.name=t528", "-c", "user.email=t528@example.invalid",
                        "commit", "-q", "--allow-empty", "-m", "t528"], check=True, capture_output=True)
        self.record = os.path.join(self.repo, "sweep-times.local.json")
        self.runs = 0

    def write_record(self, *lines):
        with open(self.record, "w", encoding="utf-8") as f:
            f.writelines(json.dumps(l) + "\n" for l in lines)

    def lines(self, path=None):
        path = path or self.record
        if not os.path.exists(path):
            return []
        with open(path, encoding="utf-8") as f:
            return [json.loads(l) for l in f if l.strip()]

    def sweep(self, *args, gradle_exit=0, env=None):
        self.runs += 1
        out = f"out\\sweep-t528-{self.runs}"
        e = dict(env or sweep_env(), DYSTOPO_CACHE=os.path.join(self.tmp, "cache"), FAKE_GRADLE_EXIT=str(gradle_exit))
        p = subprocess.run([PS, "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", os.path.join(self.repo, "tools", "sweep.ps1"),
                            "-DataDir", self.data, "-NoDevice", "-Only", "server", "-Out", out, *args],
                           capture_output=True, text=True, timeout=300, cwd=self.repo, env=e)
        steps = os.path.join(self.repo, out, "steps.tsv")
        with open(steps, encoding="utf-8-sig") as f:
            line = next(l.rstrip("\r\n").split("\t") for l in f if l.startswith("server\t"))
        return line, " ".join((p.stdout + p.stderr).split())

    def close(self):
        shutil.rmtree(self.tmp, ignore_errors=True)


# Not PowerShell alone: these run a part of the sweep itself, which starts gradlew.bat and ends a hang with taskkill (T595).
@unittest.skipUnless(PS and os.name == "nt", "needs Windows: tools/sweep.ps1 runs gradlew.bat and stops a hang with taskkill")
class TheRecord(unittest.TestCase):
    def setUp(self):
        self.f = FakeRepo()

    def tearDown(self):
        self.f.close()

    def test_an_eligible_run_is_recorded_and_others_are_not(self):
        line, text = self.f.sweep()
        self.assertEqual(line[1], "0", text)
        self.assertIn("ceiling 900 s (table), counted", line[3])
        rec = self.f.lines()
        self.assertEqual(len(rec), 1, text)
        head = subprocess.run(["git", "-C", self.f.repo, "rev-parse", "--short", "HEAD"], capture_output=True, text=True).stdout.strip()
        self.assertEqual((rec[0]["part"], rec[0]["machine"], rec[0]["commit"]), ("server", "fixture-pc", head))
        self.assertGreater(rec[0]["countedS"], 0)
        self.assertLessEqual(rec[0]["countedS"], float(line[2]) + 0.1)
        self.assertRegex(rec[0]["date"], r"^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d$")
        # a failed run, a -NoRecord run and an injected run write nothing
        line, text = self.f.sweep(gradle_exit=1)
        self.assertEqual(line[1], "1", text)
        line, text = self.f.sweep("-NoRecord")
        self.assertEqual(line[1], "0", text)
        line, text = self.f.sweep("-InjectSlow", "server", "-InjectSlowS", "1")
        self.assertEqual(line[1], "0", text)
        self.assertEqual(len(self.f.lines()), 1, self.f.lines())
        # DYSTOPO_SWEEP_TIMES takes the line elsewhere
        other = os.path.join(self.f.tmp, "shared-times.jsonl")
        line, text = self.f.sweep(env=sweep_env(DYSTOPO_SWEEP_TIMES=other))
        self.assertEqual((line[1], len(self.f.lines(other)), len(self.f.lines())), ("0", 1, 1), text)

    def test_past_the_table_inside_the_record_finishes_ok_and_is_not_recorded(self):
        before = {"part": "server", "machine": "fixture-pc", "countedS": 6, "commit": "x", "date": "2026-12-01T00:00:00"}
        self.f.write_record(before)
        line, text = self.f.sweep("-InjectSlow", "server", "-InjectSlowS", "7", "-PartTimeout", "5")
        self.assertEqual(line[1], "0", text)
        self.assertGreater(float(line[2]), 5)
        self.assertIn("ceiling 9 s (record)", line[3])
        self.assertEqual(self.f.lines(), [before])

    def test_a_hang_ends_at_the_cap(self):
        before = {"part": "server", "machine": "fixture-pc", "countedS": 100, "commit": "x", "date": "2026-12-01T00:00:00"}
        self.f.write_record(before)
        line, text = self.f.sweep("-InjectHang", "server", "-PartTimeout", "3")
        self.assertEqual(line[1], "timeout", text)
        self.assertIn("timed out at its ceiling of 6 s", line[3])
        self.assertIn("ceiling 6 s (cap)", line[3])
        self.assertLess(float(line[2]), 40)
        self.assertEqual(self.f.lines(), [before])


class CountedSeconds(unittest.TestCase):
    """T528: the time a part's deadline is moved on (a reboot inside it, the release build) is not counted."""

    def test_each_move_of_the_deadline_is_counted_out(self):
        with open(SWEEP, encoding="utf-8") as f:
            src = f.read()
        moves = [l for l in src.splitlines() if "$script:partDeadline = $" in l and "+ $moved" in l]
        self.assertEqual(len(moves), 2, moves)  # Ensure-EmulatorBetween and Build-Release
        self.assertTrue(all("$script:partMovedS += $moved.TotalSeconds" in l for l in moves), moves)
        others = [l for l in src.splitlines() if "$script:partDeadline = $script:partDeadline +" in l or "$script:partDeadline = $savedDeadline +" in l]
        self.assertEqual(others, moves, "every move of the deadline is one of the counted-out ones")
        part = src[src.index("function Part("):src.index("function Test-StaleCompile")]
        self.assertIn("$countedS = [math]::Max(0.0, $bodyS - $script:partMovedS)", part)
        self.assertLess(part.index("$script:partMovedS = 0.0"), part.index("if ($InjectHang -eq $name)"))
        self.assertLess(part.index("Step $name $code $sw.Elapsed.TotalSeconds ((@($note, $ceilingNote)"), part.index("Add-TimesRecord $name $countedS"))


if __name__ == "__main__":
    unittest.main()
