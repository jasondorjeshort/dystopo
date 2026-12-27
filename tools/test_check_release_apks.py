"""T612: the measuring build (androidApp/build.gradle.kts, `measure`: the release's settings, debug routes on) cannot reach a
release: tools/check-release-apks.sh against a stand-in for aapt2, and what the build file and the release workflow say.
Skipped without bash (Git Bash on Windows).  Run: python -I tools/test_check_release_apks.py"""
import importlib.util
import os
import re
import subprocess
import tempfile
import unittest

here = os.path.dirname(os.path.abspath(__file__))
SCRIPT = os.path.join(here, "check-release-apks.sh").replace("\\", "/")
spec = importlib.util.spec_from_file_location("test_ci_apk", os.path.join(here, "test_ci_apk.py"))
ci_apk = importlib.util.module_from_spec(spec)
spec.loader.exec_module(ci_apk)
RELEASE = "io.github.jasondorjeshort.dystopo"


def read(*path):
    with open(os.path.join(here, "..", *path), encoding="utf-8") as f:
        return f.read()


@unittest.skipIf(ci_apk.BASH is None, "no bash")
class Script(unittest.TestCase):
    def check(self, *ids):
        """The exit code and output over a folder of APKs whose application ids are `ids` (None: aapt2 cannot read it)."""
        with tempfile.TemporaryDirectory(prefix="t612-") as d:
            tool = os.path.join(d, "aapt2").replace("\\", "/")
            with open(tool, "w", encoding="utf-8", newline="\n") as f:
                f.write('#!/usr/bin/env bash\n[ "$1 $2" = "dump packagename" ] && [ -s "$3" ] && cat "$3"\n')
            os.chmod(tool, 0o755)
            out = os.path.join(d, "out")
            os.mkdir(out)
            for i, x in enumerate(ids):
                with open(os.path.join(out, f"{i}.apk"), "w", encoding="utf-8", newline="\n") as f:
                    f.write(x + "\n" if x else "")
            r = subprocess.run([ci_apk.BASH, SCRIPT, out.replace("\\", "/")], env=dict(os.environ, AAPT2=tool), capture_output=True, text=True, timeout=60)
            return r.returncode, r.stdout + r.stderr

    def test_the_release_alone_passes(self):
        self.assertEqual(self.check(RELEASE, RELEASE)[0], 0)
        for other in (RELEASE + ".measure", RELEASE + ".debug", RELEASE + "x", "", None):
            code, said = self.check(RELEASE, other)
            self.assertEqual(code, 1, repr(other))
            self.assertIn("1.apk is", said)
        self.assertEqual(self.check()[0], 1, "no APK is no release")


class Sources(unittest.TestCase):
    def test_the_release_workflow_checks_what_it_publishes(self):
        text = read(".github", "workflows", "release.yml")
        at = text.index("bash tools/check-release-apks.sh out/release\n")
        self.assertGreater(at, text.index("- name: Collect artifacts"))
        self.assertLess(at, text.index("gh release create"))
        self.assertNotIn("measure", text.lower())

    def test_the_measuring_build_is_an_app_of_its_own_and_built_alone(self):
        text = read("androidApp", "build.gradle.kts")
        self.assertRegex(text, r'if \(measuring && \(project\.hasProperty\("dystopoVersion"\) \|\| gradle\.startParameter\.taskNames\.any \{ it\.contains\("Release", ignoreCase = true\) \}\)\) \{\n    throw')
        build = re.search(r'if \(measuring\) create\("measure"\) \{\n((?: {12}.*\n)+)', text).group(1)
        self.assertIn('applicationIdSuffix = ".measure"', build)
        self.assertIn('signingConfig = signingConfigs.getByName("debug")', build)
        self.assertEqual(text.count('"measure"'), 1, "the build type is made in one place, under its condition")


if __name__ == "__main__":
    unittest.main()
