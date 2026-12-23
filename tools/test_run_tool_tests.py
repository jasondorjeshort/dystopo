"""T345: tools/run-tool-tests.py on a fixture tree (--root), never on this repo's own tests (it would run itself).

One passing file, one failing at its first assert with a later file still run and reported, a file that needs a
program the fixture's PATH lacks (skipped by name, not failed), the hook tests absent and then without node, the
report written by --out, and the exit codes. T561: the hook tests' four parts (a fake test-hooks.js that prints each
part's lines), and the part selector of the real one on a copy.
"""
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import unittest

here = os.path.dirname(os.path.abspath(__file__))
RUNNER = os.path.join(here, "run-tool-tests.py")
HOOKS = ".claude/hooks/test-hooks.js"


def write(path, text):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8") as f:
        f.write(text)


class RunToolTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = self.tmp.name
        write(os.path.join(self.root, "tools", "test_a.py"), "print('a fine')\n")
        write(os.path.join(self.root, "tools", "test_b.py"), "print('before')\nassert 1 == 2, 'b broke'\n")
        write(os.path.join(self.root, "tools", "test_c.py"), "import os\nassert os.path.isdir('tools')  # cwd is the root\n")
        write(os.path.join(self.root, "tools", "test_verify_task.py"), "raise SystemExit(3)\n")
        write(os.path.join(self.root, "tools", "helper.py"), "raise SystemExit(5)  # not a test file\n")

    def tearDown(self):
        self.tmp.cleanup()

    def run_runner(self, *args, path=None, extra=None):
        env = dict(os.environ)
        env.pop("RUN_TOOL_TESTS_HOOKS_ANYWHERE", None)
        env.update(extra or {})
        if path is not None:
            env["PATH"] = path
        p = subprocess.run([sys.executable, "-I", RUNNER, "--root", self.root, *args], capture_output=True, text=True,
                           env=env, timeout=120)
        return p.returncode, json.loads(p.stdout), p.stderr

    def test_a_failure_hides_no_other_file_and_a_missing_program_skips(self):
        code, rep, err = self.run_runner(path=os.path.join(self.root, "empty"))
        self.assertEqual(code, 1, err)
        files = {r["file"]: r for r in rep["files"]}
        self.assertEqual(list(files), ["tools/test_a.py", "tools/test_b.py", "tools/test_c.py", "tools/test_verify_task.py",
                                       ".claude/hooks/test-hooks.js"])
        self.assertTrue(files["tools/test_a.py"]["ok"])
        self.assertTrue(files["tools/test_c.py"]["ok"], files["tools/test_c.py"])
        b = files["tools/test_b.py"]
        self.assertFalse(b["ok"])
        self.assertEqual(b["exit"], 1)
        self.assertIn("AssertionError: b broke", b["tail"][-1])
        self.assertIn("before", b["tail"])
        # No PowerShell: a named skip off Windows, a failure on it (every Windows PC has one).
        verify = files["tools/test_verify_task.py"]
        lacks = ["tools/test_verify_task.py"] if os.name == "nt" else []
        self.assertIn("needs Windows PowerShell", verify["tail"][-1] if lacks else verify["skipped"])
        self.assertEqual(verify["ok"], not lacks)
        self.assertIn("no .claude/hooks/test-hooks.js", files[".claude/hooks/test-hooks.js"]["skipped"])
        self.assertEqual((rep["ok"], rep["failed"], rep["passed"]), (False, ["tools/test_b.py", *lacks], 2))
        self.assertEqual(set(rep["skipped"]), {"tools/test_verify_task.py", ".claude/hooks/test-hooks.js"} - set(lacks))
        self.assertIn("tools/test_b.py FAILED", err)

    def test_a_test_skipped_inside_a_file_is_named_with_its_reason(self):
        # T595: a file that ran and skipped some of its tests said nothing of them.
        write(os.path.join(self.root, "tools", "test_d.py"),
              "import unittest\n\n\n@unittest.skipUnless(False, 'needs a \"moon\"')\nclass Whole(unittest.TestCase):\n    def test_x(self):\n        pass\n\n\n"
              "class Part(unittest.TestCase):\n    def test_y(self):\n        \"\"\"A line of its own.\"\"\"\n        self.skipTest('not today')\n\n"
              "    def test_z(self):\n        pass\n\n\nif __name__ == '__main__':\n    unittest.main()\n")
        write(os.path.join(self.root, "tools", "test_e.py"), "print('Ran 3 tests')\nprint()\nprint('OK (skipped=2)')\n")
        # Exits 0 as the files that skip themselves do: on Windows without PowerShell it is failed all the same.
        write(os.path.join(self.root, "tools", "test_pc_load.py"), "print('skipped')\n")
        _, rep, err = self.run_runner(path=os.path.join(self.root, "empty"))
        want = {"Whole.test_x": 'needs a "moon"', "Part.test_y": "not today"}
        self.assertEqual(rep["skippedCases"], {"tools/test_d.py": want, "tools/test_e.py": {"(unnamed)": "2 skipped without a line of their own"}})
        if os.name == "nt":
            self.assertEqual(rep["failed"], ["tools/test_b.py", "tools/test_pc_load.py", "tools/test_verify_task.py"])
        else:
            self.assertEqual(rep["failed"], ["tools/test_b.py"])
            self.assertIn("run-tool-tests: tools/test_pc_load.py skipped: needs Windows PowerShell", err)
        self.assertIn("run-tool-tests: tools/test_d.py Part.test_y skipped: not today", err)

    def test_green_tree_exits_0_and_writes_the_report(self):
        for name in ("test_b.py", "test_verify_task.py"):
            os.remove(os.path.join(self.root, "tools", name))
        out = os.path.join(self.root, "build", "report.json")
        code, rep, _ = self.run_runner("--out", out, "--no-hooks", path=os.path.join(self.root, "empty"))
        self.assertEqual(code, 0)
        self.assertTrue(rep["ok"])
        with open(out, encoding="utf-8") as f:
            self.assertEqual(json.load(f)["files"], rep["files"])
        self.assertNotIn(".claude/hooks/test-hooks.js", [r["file"] for r in rep["files"]])

    def test_hooks_without_node_skip_by_name(self):
        write(os.path.join(self.root, ".claude", "hooks", "test-hooks.js"), "process.exit(1)\n")
        code, rep, _ = self.run_runner(path=os.path.join(self.root, "empty"))
        hooks = [r for r in rep["files"] if r["file"] == ".claude/hooks/test-hooks.js"][0]
        self.assertEqual(hooks["skipped"], "needs node to run the hook tests")
        self.assertTrue(hooks["ok"])
        self.assertEqual(code, 1)  # test_b.py still fails

    def run_parts(self, parts):
        """The runner on a fake test-hooks.js that prints parts[k - 1] for --part k/4; its rows by name."""
        if not shutil.which("node"):
            self.skipTest("no node")
        write(os.path.join(self.root, ".claude", "hooks", "test-hooks.js"),
              f"const parts = {json.dumps(parts)};\nconst [a, p] = process.argv.slice(2);\n"
              "if (a !== '--part' || !/^[1-4]\\/4$/.test(p)) process.exit(2);\n"
              "const t = parts[p[0] - 1]; console.log(t); process.exit(/^FAIL/m.test(t) ? 1 : 0);\n")
        for name in ("test_b.py", "test_verify_task.py"):
            path = os.path.join(self.root, "tools", name)
            if os.path.exists(path):
                os.remove(path)
        # Off Windows the hook tests are skipped by name; the override runs them anywhere.
        if os.name != "nt":
            code, rep, _ = self.run_runner()
            self.assertIn("assume Windows", rep["skipped"][HOOKS])
            self.assertEqual(code, 0)
        code, rep, _ = self.run_runner("--out", os.path.join(self.root, "build", "r.json"),
                                       extra={"RUN_TOOL_TESTS_HOOKS_ANYWHERE": "1"})
        return code, rep, {r["file"]: r for r in rep["files"]}

    @staticmethod
    def part(ran, left, fail=()):
        lines = [f"{'FAIL' if c in fail else 'PASS'} {c} a case" for c in ran]
        return "\n".join(lines + [f"elsewhere: {' '.join(left)}", "", f"{len(ran) - len(fail)} passed, {len(fail)} failed, {len(ran)} total"])

    def test_the_hook_parts_each_have_a_row_and_sum_to_the_whole(self):
        code, rep, files = self.run_parts([self.part(["A1", "A2"], ["B1", "C1"]), self.part(["B1"], ["A1", "A2", "D1"]),
                                           self.part(["C1a", "C1b"], ["A1"]), self.part(["D1"], [])])
        self.assertEqual((code, rep["failed"]), (0, []), rep)
        self.assertEqual([files[f"{HOOKS} {k}/4"]["cases"] for k in (1, 2, 3, 4)], [2, 1, 2, 1])
        whole = files[HOOKS]
        self.assertEqual((whole["ok"], whole["cases"], whole["parts"]), (True, 6, 4))
        self.assertNotIn("faults", whole)
        with open(os.path.join(self.root, "build", "r-hooks-3.log"), encoding="utf-8") as f:
            self.assertIn("PASS C1b a case", f.read())

    def test_a_failed_case_is_named_in_its_part(self):
        code, rep, files = self.run_parts([self.part(["A1"], []), self.part(["B1", "B2"], [], fail=["B2"]),
                                           self.part(["C1"], []), self.part(["D1"], [])])
        self.assertEqual((code, rep["failed"]), (1, [f"{HOOKS} 2/4"]))
        row = files[f"{HOOKS} 2/4"]
        self.assertEqual((row["ok"], row["exit"], row["failLines"]), (False, 1, ["FAIL B2 a case"]))

    def test_a_case_in_no_part_or_in_two_or_a_part_cut_short_fails_the_whole(self):
        ok = [self.part(["B1"], []), self.part(["C1"], []), self.part(["D1"], [])]
        for first, fault in ((self.part(["A1"], ["Z9"]), "Z9 ran in no part"),
                             # T562: GO19 is not a family of GO190, nor GW20a one of GW20ab; GW20 is one of GW20ab.
                             (self.part(["A1", "GO190"], ["GO19"]), "GO19 ran in no part"),
                             (self.part(["A1", "GW20ab"], ["GW20", "GW20a"]), "GW20a ran in no part"),
                             (self.part(["A1", "B1"], []), "B1 ran in parts 1/4 and 2/4"),
                             (self.part(["A1"], []).replace("1 total", "2 total"), "part 1/4 counts 2 cases and lists 1"),
                             ("PASS A1 a case", "part 1/4 did not reach its end")):
            code, rep, files = self.run_parts([first] + ok)
            self.assertEqual((code, rep["failed"], files[HOOKS].get("faults")), (1, [HOOKS], [fault]))


class HarnessParts(unittest.TestCase):
    """--part of the real test-hooks.js, on a copy of the hooks and its cheapest groups."""

    @classmethod
    def setUpClass(cls):
        if not shutil.which("node") or not shutil.which("git"):
            raise unittest.SkipTest("needs node and git")
        cls.tmp = tempfile.TemporaryDirectory()
        cls.hooks = os.path.join(cls.tmp.name, ".claude", "hooks")
        shutil.copytree(os.path.join(os.path.dirname(here), ".claude", "hooks"), cls.hooks)
        with open(os.path.join(cls.hooks, "test-hooks.js"), encoding="utf-8") as f:
            cls.text = f.read()

    @classmethod
    def tearDownClass(cls):
        cls.tmp.cleanup()

    def harness(self, text, *args):
        write(os.path.join(self.hooks, "test-hooks.js"), text)
        p = subprocess.run(["node", os.path.join(self.hooks, "test-hooks.js"), *args], capture_output=True, text=True,
                           encoding="utf-8", timeout=300)
        return p.returncode, p.stdout, p.stderr

    def test_parts_run_each_case_of_a_group_once(self):
        whole = re.findall(r"^PASS (\S+)", self.harness(self.text, "--only", "LV")[1], re.M)
        self.assertGreater(len(whole), 2)
        ran = []
        for k in range(1, 5):
            _, out, _ = self.harness(self.text, "--part", f"{k}/4", "--only", "LV")
            ran += re.findall(r"^PASS (\S+)", out, re.M)
        self.assertEqual(ran, whole)

    def test_a_group_in_no_part_or_in_two_fails(self):
        self.assertEqual(len(re.findall(r"\bLV\b", self.text[:self.text.index("const partOf")])), 1)
        head, tail = self.text.split("const partOf", 1)
        for doctored, says in ((re.sub(r" LV\b", "", head), "FAIL LV01 is in no part of CASE_PARTS"),
                               (re.sub(r" LV\b", " LV:1-1 LV:3", head), "FAIL LV02 is in no part of CASE_PARTS"),
                               (re.sub(r" LV\b", " LV", head).replace("const CASE_PARTS = [\n  '", "const CASE_PARTS = [\n  'LV "),
                                "FAIL LV01 is in parts 1 and ")):
            code, out, err = self.harness(doctored + "const partOf" + tail, "--part", "1/4", "--only", "LV")
            self.assertEqual(code, 1, out + err)
            self.assertIn(says, out)

    def test_a_part_that_is_not_there_is_a_usage_error(self):
        for part in ("0/4", "5/4", "1/3", "x"):
            self.assertEqual(self.harness(self.text, "--part", part)[0], 2, part)


if __name__ == "__main__":
    unittest.main()
