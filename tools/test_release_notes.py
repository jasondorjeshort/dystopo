"""T297: tools/release-notes.py from a fixture draft, offline (no gh): the assets and checksums of a synthetic draft, a
sweep folder whose summary.json carries `changes`, `failed` and T292's `retried`, a rebuilt changes.json with a
left-out list (T295's, by name), a CHANGELOG section and the previous notes' Known limits.

The cases: the notes are written with the two marked blocks and everything else whole (checksums verbatim, the Files
lines, the install steps, the sheet's counts from --changes over the summary, the limits carried with "Still from");
absent `retried` and left-out lists are tolerated; no changes at all gives the no-sheet line; `--check` passes finished
notes that differ only inside the blocks and refuses a change outside them or a marker left in; a checksum that
disagrees with the draft's digest exits 3; a planted synthetic private term (PrivacyCheck's --local fixture file, never
a real term) exits 1. T549: an operator folder with a test-on-the-phone entry puts the `to-test` block at the top (an
entry for a later release and a plain operator step left out), an empty folder gives none, and `--check` passes on
finished notes of either.

    python -I tools/test_release_notes.py
"""
import importlib.util
import io
import json
import os
import shutil
import sys
import tempfile
import unittest
from contextlib import redirect_stderr, redirect_stdout

here = os.path.dirname(os.path.abspath(__file__))
spec = importlib.util.spec_from_file_location("release_notes", os.path.join(here, "release-notes.py"))
rn = importlib.util.module_from_spec(spec)
spec.loader.exec_module(rn)

TAG, PREV = "v0.9.5-alpha", "v0.9.4-alpha"
TERM = "Qqvorbleplace"  # synthetic: in the fixture local file only
LOCAL = {"areas": {"stand-in": {"bbox": [-121.86, 46.78, -121.66, 46.93]}}, "privateTerms": [TERM]}
H = {n: (c * 64) for n, c in (("NOTICES.md", "a"), (f"dystopo-devtool-{TAG}.zip", "b"), (f"dystopo-server-{TAG}.zip", "c"),
                              (f"dystopo-{TAG}-universal.apk", "d"), ("version.json", "e"),
                              (f"dystopo-{TAG}-world-tour.png", "f"))}
SUMS = "".join(f"{h}  {n}\n" for n, h in H.items())
ASSETS = [{"name": n, "digest": "sha256:" + h} for n, h in H.items()] + [
    {"name": "SHA256SUMS.txt", "digest": "sha256:" + "0" * 64}, {"name": f"dystopo-{TAG}-changes.png", "digest": None}]
CHANGELOG = f"""# Changelog

## Unreleased

## {TAG} (2026-01-02)

### 2026-01-02

- T901: The map's scale bar reads in the chosen units on Mount Rainier
- T902: Tooling: the sweep draws one more sheet

## {PREV} (2026-01-01)

- T900: older
"""
PREV_NOTES = """Dystopo 0.9.4 alpha. Intro.

## Known limits in this build

- A trail without a grade reads Walk.
- Still from 0.9.2: in landscape the profile panel runs under the cutout.
- Tested on emulators and verified from this draft on an emulator; the real-phone checks are still to come.

## Files
"""


class ReleaseNotes(unittest.TestCase):
    def setUp(self):
        self.d = tempfile.mkdtemp(prefix="t297-")
        self.addCleanup(shutil.rmtree, self.d, True)
        self.files = {}
        for name, text in (("release.json", json.dumps({"assets": ASSETS})), ("SHA256SUMS.txt", SUMS),
                           ("CHANGELOG.md", CHANGELOG), ("prev.md", PREV_NOTES), ("local.json", json.dumps(LOCAL))):
            self.files[name] = self.write(name, text)
        self.sweep = os.path.join(self.d, "sweep")
        os.makedirs(self.sweep)
        self.summary({"ok": False, "failed": ["a11y"], "changes": {"count": 9, "paired": 100, "timing": 2, "added": 0},
                      "retried": [{"part": "features", "reason": "emulator-gone", "log": "device offline"}]})
        self.operator = os.path.join(self.d, "operator")
        os.makedirs(self.operator)
        self.write("operator/README.md", "# Steps only the owner can take\n\n**Not an entry.**\n")
        self.changes = self.write("changes.json", json.dumps(
            {"count": 7, "paired": 90, "timing": ["a", "b", "c"], "added": ["n1"], "leftOut": ["x1", "x2"]}))

    def write(self, name, text):
        p = os.path.join(self.d, name)
        with open(p, "w", encoding="utf-8", newline="\n") as f:
            f.write(text)
        return p

    def summary(self, data):
        with open(os.path.join(self.sweep, "summary.json"), "w", encoding="utf-8") as f:
            json.dump(data, f)

    def run_script(self, *extra, changelog=None, sums=None, release=None):
        args = [TAG, "--sweep", self.sweep, "--prev", PREV, "--prev-notes", self.files["prev.md"],
                "--release-json", release or self.files["release.json"], "--sums", sums or self.files["SHA256SUMS.txt"],
                "--changelog", changelog or self.files["CHANGELOG.md"], "--privacy-local", self.files["local.json"],
                "--operator", self.operator, *extra]
        out, err = io.StringIO(), io.StringIO()
        with redirect_stdout(out), redirect_stderr(err):
            code = rn.main(args)
        return code, out.getvalue(), err.getvalue()

    def test_notes_written_with_two_blocks(self):
        code, notes, err = self.run_script("--changes", self.changes)
        self.assertEqual(code, 0, err)
        for name in rn.BLOCKS:
            self.assertEqual(notes.count(f"<!-- BEGIN {name}"), 1)
            self.assertEqual(notes.count(f"<!-- END {name} -->"), 1)
        self.assertTrue(notes.startswith("Dystopo 0.9.5 alpha. Offline-first"))
        self.assertIn("Installs over 0.9.4 and keeps your data", notes)
        self.assertIn("```\n" + SUMS + "```", notes)  # verbatim, in the file's order
        self.assertIn(f"(7 of 90 paired screenshots changed, 3 more only by timing, 1 new)", notes)
        self.assertIn(f"releases/download/{TAG}/dystopo-{TAG}-changes.png", notes)
        self.assertIn("- T901: The map's scale bar reads in the chosen units on Mount Rainier", notes)
        self.assertIn("- Still from 0.9.4: a trail without a grade reads Walk.", notes)
        self.assertIn("- Still from 0.9.2: in landscape", notes)
        self.assertNotIn("Still from 0.9.4: Tested", notes)
        self.assertIn("hint: the sweep retried features (emulator-gone)", notes)
        self.assertIn("hint: the sweep's red parts: a11y", notes)
        self.assertIn("hint: 2 pairs left out of the sheet", notes)
        self.assertIn(f"- `dystopo-{TAG}-universal.apk`: the Android app", notes)
        self.assertIn(f"- `dystopo-{TAG}-changes.png`: the before-and-after sheet", notes)
        self.assertIn(f"- `dystopo-{TAG}-world-tour.png`: world tour contact sheet (z9).", notes)
        self.assertIn('wait for "Update to 0.9.5-alpha"', notes)
        self.assertLess(notes.index("## Install on a phone"), notes.index("## Known limits in this build"))
        self.assertLess(notes.index("## Known limits"), notes.index("## Files"))
        self.assertLess(notes.index("## Files"), notes.index("## Checksums and licences"))

    def test_old_limits_listed_below_the_marker(self):
        """T482: limits from six releases: the last five stay in the block, the sixth goes to older-limits."""
        body = "## Known limits in this build\n\n" + "".join(
            f"- Still from 0.9.{n}: limit {n}.\n" for n in (9, 8, 7, 6, 5, 4)) + \
            "- Tested on emulators.\n\n## Files\n"
        prev = self.write("prev6.md", body)
        code, notes, err = self.run_script("--changes", self.changes, "--prev", "v0.9.9-alpha", "--prev-notes", prev)
        self.assertEqual(code, 0, err)
        block = notes[notes.index("<!-- BEGIN known-limits"):notes.index("<!-- END known-limits -->")]
        for n in (9, 8, 7, 6, 5):
            self.assertIn(f"- Still from 0.9.{n}: limit {n}.", block)
        self.assertNotIn("0.9.4", block)
        older = notes[notes.index("<!-- BEGIN older-limits"):notes.index("<!-- END older-limits -->")]
        self.assertIn("- Still from 0.9.4: limit 4.", older)
        self.assertEqual(older.count("- Still from"), 1)
        self.assertGreater(notes.index("<!-- BEGIN older-limits"), notes.index("<!-- END known-limits -->"))
        self.assertIn('"carriedLimits": 5', err)
        self.assertIn('"olderLimits": 1', err)
        self.assertNotIn("older-limits", self.run_script("--changes", self.changes)[1])

    def test_summary_counts_and_absent_fields(self):
        self.summary({"ok": True, "changes": {"count": 9, "paired": 100, "timing": 0, "added": 0}})
        code, notes, err = self.run_script()
        self.assertEqual(code, 0, err)
        self.assertIn("(9 of 100 paired screenshots changed)", notes)
        self.assertNotIn("hint:", notes)

    def test_no_sheet(self):
        self.summary({"ok": True})
        code, notes, err = self.run_script()
        self.assertEqual(code, 0, err)
        self.assertIn("There is no before-and-after sheet", notes)

    def test_check_finished_notes(self):
        code, notes, _ = self.run_script("--changes", self.changes)
        self.assertEqual(code, 0)
        b = notes.index("<!-- BEGIN what-changed")
        e = notes.index("<!-- END what-changed -->") + len("<!-- END what-changed -->")
        finished = notes[:b].rstrip("\n") + " The scale bar follows your units.\n\n## What changed since 0.9.4\n\n- Hand.\n" + notes[e:]
        b = finished.index("<!-- BEGIN known-limits")
        e = finished.index("<!-- END known-limits -->") + len("<!-- END known-limits -->")
        finished = finished[:b] + "- One limit, by hand.\n" + finished[e:]
        code, out, err = self.run_script("--changes", self.changes, "--check", self.write("done.md", finished))
        self.assertEqual(code, 0, out + err)
        self.assertTrue(json.loads(out)["matchesOutsideBlocks"])
        outside = finished.replace("## Checksums and licences", "## Checksums")
        code, out, _ = self.run_script("--changes", self.changes, "--check", self.write("bad.md", outside))
        self.assertEqual(code, 4)
        self.assertFalse(json.loads(out)["matchesOutsideBlocks"])
        code, out, _ = self.run_script("--changes", self.changes, "--check", self.write("raw.md", notes))
        self.assertEqual(code, 4)
        self.assertTrue(json.loads(out)["markersLeft"])

    def entries(self):
        self.write("operator/2026-01-01-test-panning.md",
                   "**Test on the phone: panning far from a pack (T901).** Only a phone ran out.\n\n"
                   "Do: pan for a minute far from any pack, then send diagnostics.\n"
                   "Expect: no freeze and no crash.\nRelease: v0.9.5-alpha\n\n```\nDo: not this one\n```\n")
        self.write("operator/2026-01-02-test-later.md",
                   "**Test on the phone: a later change.**\n\nDo: later.\nExpect: later.\nRelease: v0.9.6-alpha\n")
        self.write("operator/2026-01-03-test-next.md",
                   "**Test on the phone: the next alpha's.**\n\nDo: tap Settings.\nExpect: it opens.\nRelease: next alpha\n")
        self.write("operator/2026-01-04-key.md", "**Install the key.** Waits on the owner.\n\n```\nDo: x\n```\n")

    def test_to_test_block_from_entries(self):
        self.entries()
        code, notes, err = self.run_script("--changes", self.changes)
        self.assertEqual(code, 0, err)
        self.assertTrue(notes.startswith("<!-- BEGIN to-test"))
        block = notes[:notes.index("<!-- END to-test -->")]
        self.assertIn("- pan for a minute far from any pack, then send diagnostics. Expect: no freeze and no crash.", block)
        self.assertIn("- tap Settings. Expect: it opens.", block)
        self.assertNotIn("later", block)
        self.assertNotIn("Install the key", block)
        self.assertNotIn("not this one", block)
        self.assertIn("hint: from docs/operator/2026-01-01-test-panning.md", block)
        self.assertIn('"toTest": 2', err)
        self.assertLess(notes.index("<!-- END to-test -->"), notes.index("Dystopo 0.9.5 alpha."))
        self.assertTrue(os.path.isfile(os.path.join(self.operator, "2026-01-01-test-panning.md")))  # never deleted

    def test_no_to_test_block_without_entries(self):
        code, notes, err = self.run_script("--changes", self.changes)
        self.assertEqual(code, 0, err)
        self.assertNotIn("to-test", notes)
        self.assertIn('"toTest": 0', err)

    def finish(self, notes):
        """The coordinator's hand: every block filled, every marker and hint gone."""
        out = notes
        for name, text in (("to-test", "**To test on a phone:**\n\n- Pan far from a pack; expect no crash.\n"),
                           ("what-changed", " Hand.\n\n## What changed since 0.9.4\n\n- Hand.\n"),
                           ("known-limits", "- One limit, by hand.\n")):
            if f"<!-- BEGIN {name}" in out:
                b = out.index(f"<!-- BEGIN {name}")
                e = out.index(f"<!-- END {name} -->") + len(f"<!-- END {name} -->")
                out = out[:b] + text + out[e:]
        return out

    def test_check_with_and_without_to_test(self):
        code, plain_notes, _ = self.run_script("--changes", self.changes)
        self.entries()
        code, notes, _ = self.run_script("--changes", self.changes)
        done = self.write("done-test.md", self.finish(notes))
        code, out, err = self.run_script("--changes", self.changes, "--check", done)
        self.assertEqual(code, 0, out + err)
        self.assertEqual(json.loads(out)["blockLines"]["to_test"], 2)
        code, out, _ = self.run_script("--changes", self.changes, "--check", self.write("raw-test.md", notes))
        self.assertEqual(code, 4)
        self.assertTrue(json.loads(out)["markersLeft"])
        for n in os.listdir(self.operator):
            if n != "README.md":
                os.remove(os.path.join(self.operator, n))
        code, out, err = self.run_script("--changes", self.changes, "--check",
                                         self.write("done-plain.md", self.finish(plain_notes)))
        self.assertEqual(code, 0, out + err)
        self.assertNotIn("to_test", json.loads(out)["blockLines"])

    def test_checksum_disagrees(self):
        bad = self.write("bad-sums.txt", SUMS.replace("d" * 64, "9" * 64))
        code, _, err = self.run_script(sums=bad)
        self.assertEqual(code, 3)
        self.assertIn("disagrees", err)

    def test_planted_private_term_exits_nonzero(self):
        planted = self.write("planted.md", CHANGELOG.replace("Mount Rainier", "Mount Rainier and " + TERM))
        code, notes, err = self.run_script(changelog=planted)
        self.assertEqual(code, 1, err)
        self.assertIn("PRIVACY", err)
        self.assertNotIn(TERM, err)
        code, out, _ = self.run_script("--check", planted)
        self.assertEqual(code, 1)


if __name__ == "__main__":
    unittest.main(verbosity=2)
