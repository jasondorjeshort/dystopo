"""T400: tools/sweep.ps1 -FromDraft's refusals, offline (-DraftDir stands for the download; no gh, no device, no build).

A draft's APK with one byte changed is refused by its SHA256SUMS.txt line before any part runs (apks.json says which and
why, steps.tsv holds no line); an APK the file lists under no line is refused the same way; the unchanged copy passes the
check and is recorded as published (from, sha256, expected, verified, never re-signed); `-Only update` with a draft, both
sources at once, and an AVD that exists already are refused before any sweep folder is made; -ListParts prints the same
with -FromDraft as without. Skipped (exit 0, said on stdout) where Windows PowerShell is missing.
"""
import hashlib
import json
import os
import shutil
import subprocess
import sys
import tempfile
import unittest

here = os.path.dirname(os.path.abspath(__file__))
repo = os.path.dirname(here)
SWEEP = os.path.join(here, "sweep.ps1")
TAG = "v9.9.9-alpha"
APK = f"dystopo-{TAG}-universal.apk"


def sweep(*args, timeout=600):
    p = subprocess.run(["powershell", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", SWEEP, *args],
                       capture_output=True, text=True, timeout=timeout, cwd=repo)
    return p.returncode, " ".join((p.stdout + p.stderr).split())  # the console wraps long error lines


class FromDraft(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.mkdtemp(prefix="sweep-from-draft-")
        self.outs = []
        self.body = bytes((i * 7 + 3) % 256 for i in range(8192))  # not an APK: the check reads bytes only

    def tearDown(self):
        shutil.rmtree(self.tmp, ignore_errors=True)
        for o in self.outs:
            shutil.rmtree(os.path.join(repo, o), ignore_errors=True)

    def draft(self, name, body, sums_for=None):
        d = os.path.join(self.tmp, name)
        os.makedirs(d)
        with open(os.path.join(d, APK), "wb") as f:
            f.write(body)
        listed = sums_for if sums_for is not None else APK
        with open(os.path.join(d, "SHA256SUMS.txt"), "w", encoding="ascii") as f:
            f.write(f"{hashlib.sha256(self.body).hexdigest()}  {listed}\n")
        return d

    def out(self, name):
        o = os.path.join("out", f"test-from-draft-{os.getpid()}-{name}")
        self.outs.append(o)
        return o

    def apks(self, o):
        with open(os.path.join(repo, o, "apk", "apks.json"), encoding="ascii") as f:
            return json.load(f)

    def test_one_byte_changed_is_refused(self):
        changed = bytearray(self.body)
        changed[4000] ^= 0x01
        d = self.draft("changed", bytes(changed))
        o = self.out("changed")
        code, text = sweep("-FromDraft", TAG, "-DraftDir", d, "-NoDevice", "-Out", o)
        self.assertNotEqual(code, 0, text)
        self.assertIn("refused", text)
        self.assertIn(f"SHA256SUMS.txt says {hashlib.sha256(self.body).hexdigest()}", text)
        a = self.apks(o)
        self.assertEqual(a["from"], f"draft {TAG}")
        self.assertEqual(a["apks"][0]["sha256"], hashlib.sha256(bytes(changed)).hexdigest())
        self.assertIs(a["apks"][0]["verified"], False)
        with open(os.path.join(repo, o, "steps.tsv"), encoding="utf-8") as f:
            self.assertEqual(f.read().strip(), "", "no part may run after a refusal")
        self.assertFalse(os.path.exists(os.path.join(repo, o, "summary.json")))

    def test_no_line_is_refused(self):
        d = self.draft("unlisted", self.body, sums_for="some-other.apk")
        o = self.out("unlisted")
        code, text = sweep("-FromDraft", TAG, "-DraftDir", d, "-NoDevice", "-Out", o)
        self.assertNotEqual(code, 0, text)
        self.assertIn(f"has no line for {APK}", text)

    def test_unchanged_passes_the_check(self):
        d = self.draft("good", self.body)
        o = self.out("good")
        # -Only and -Skip name the same part: the check runs, then no part does (the summary still runs).
        code, text = sweep("-FromDraft", TAG, "-DraftDir", d, "-NoDevice", "-Only", "apk-strings", "-Skip", "apk-strings", "-Out", o)
        self.assertNotIn("refused", text)
        self.assertIn("(matches SHA256SUMS.txt)", text)
        a = self.apks(o)
        e = a["apks"][0]
        self.assertEqual((a["from"], a["tag"], e["file"], e["verified"]), (f"draft {TAG}", TAG, APK, True), a)
        self.assertEqual(e["sha256"], hashlib.sha256(self.body).hexdigest())
        self.assertEqual(e["signedBy"], "as published (not re-signed)")
        with open(os.path.join(repo, o, "apk", APK), "rb") as f:
            self.assertEqual(f.read(), self.body, "the copy installed is the file as published")
        with open(os.path.join(repo, o, "meta.json"), encoding="utf-8-sig") as f:
            self.assertEqual(json.load(f)["apkFrom"], f"draft {TAG}")
        with open(os.path.join(repo, o, "steps.tsv"), encoding="utf-8") as f:
            codes = {line.split("\t")[0]: line.split("\t")[1] for line in f.read().splitlines() if line}
        self.assertEqual(codes.get("apk-strings"), "skip", codes)  # every part is a skip line: none was selected
        self.assertEqual(set(codes.values()), {"skip"}, codes)

    def test_refusals_before_any_folder(self):
        d = self.draft("refusals", self.body)
        for args, words in [
            (["-FromDraft", TAG, "-DraftDir", d, "-Only", "update", "-NoDevice"], "refused: -Only update"),
            (["-FromDraft", TAG, "-Apk", os.path.join(d, APK), "-NoDevice"], "-FromDraft and -Apk together"),
            (["-DraftDir", d, "-NoDevice"], "-DraftDir is the folder of a -FromDraft download"),
        ]:
            o = self.out("refusal")
            code, text = sweep(*args, "-Out", o)
            self.assertNotEqual(code, 0, (args, text))
            self.assertIn(words, text)
            self.assertFalse(os.path.exists(os.path.join(repo, o)), (args, "no sweep folder"))
        avds = os.path.join(self.tmp, "avd")
        os.makedirs(avds)
        open(os.path.join(avds, "dystopo35-kept.ini"), "w").close()
        o = self.out("kept-avd")
        code, text = sweep("-FromDraft", TAG, "-DraftDir", d, "-Avd", "dystopo35-kept", "-AvdHome", avds, "-Out", o)
        self.assertNotEqual(code, 0, text)
        self.assertIn("refused: the AVD dystopo35-kept exists already", text)
        self.assertFalse(os.path.exists(os.path.join(repo, o)))

    def test_list_parts_unchanged(self):
        plain = sweep("-ListParts")
        drafted = sweep("-ListParts", "-FromDraft", TAG)
        self.assertEqual(plain[0], 0, plain[1])
        self.assertEqual(plain, drafted)


if __name__ == "__main__":
    if not shutil.which("powershell"):
        print("skipped: needs Windows PowerShell (powershell) to run tools/sweep.ps1")
        sys.exit(0)
    unittest.main()
