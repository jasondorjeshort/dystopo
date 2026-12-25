"""T607: tools/ci-apk.sh and the input check of .github/workflows/debug-apk.yml, offline: a scratch clone with a bare
origin named on github.com, a stand-in for gh (a folder of files says which runs there are, how they end and what their
artifact holds) and one for apksigner. Good: a finished run is taken, a missing one is started with the full hash, a run
of another commit is not taken. Bad, each with its exit code and no APK, an older one deleted: a wrong commit, one that is
not pushed, a red run, a missing artifact, a wrong sha256, an artifact of another commit, a failed signature. Needs Git
Bash on Windows (found beside git) or bash elsewhere; skipped without one.

    python -I tools/test_ci_apk.py
"""
import hashlib
import os
import re
import shutil
import stat
import subprocess
import tempfile
import unittest

here = os.path.dirname(os.path.abspath(__file__))
SCRIPT = os.path.join(here, "ci-apk.sh").replace("\\", "/")
WORKFLOW = os.path.join(here, "..", ".github", "workflows", "debug-apk.yml")

# The state folder: runs ("<id> <commit> <status> <conclusion>" a line, newest first), artifact/ (what a download gives;
# none: no artifact), next (the line a start adds), asked (every call).
GH = r'''#!/usr/bin/env bash
d=$(dirname "$0")/state
echo "$*" >> "$d/asked"
case "$1 $2" in
  "run list")
    want=$(printf '%s' "$*" | sed -nE 's/.*debug APK ([0-9a-f]{40}).*/\1/p')
    while read -r id commit status conclusion; do [ "$commit" = "$want" ] && echo "$id $status $conclusion"; done < "$d/runs"; exit 0 ;;
  "workflow run") cat "$d/runs" >> "$d/next"; mv "$d/next" "$d/runs" ;;
  "run view") case "$*" in *--log-failed*) echo "build	step	it broke" ;; *) grep "^$3 " "$d/runs" | cut -d' ' -f3- ;; esac ;;
  "run download") [ -d "$d/artifact" ] || exit 1
    while [ "$1" != -D ]; do shift; done; cp "$d/artifact/"* "$2/" ;;
  "api "*) if [ -d "$d/artifact" ]; then echo 1; fi ;;
  *) exit 9 ;;
esac
'''
SIGNER = r'''#!/usr/bin/env bash
d=$(dirname "$0")/state
if [ "$1" = verify ]; then [ ! -e "$d/badsign" ] || exit 1; echo "Signer #1 certificate SHA-256 digest: 00"; exit 0; fi
while [ "$1" != --out ]; do shift; done
{ cat "$3"; echo signed; } > "$2"
'''


def find_bash():
    if os.name != "nt":
        return shutil.which("bash")
    # Git Bash, not the WSL launcher in System32 (as test_main_news.py).
    try:
        d = os.path.normpath(subprocess.run(["git", "--exec-path"], capture_output=True, text=True, timeout=30).stdout.strip())
    except (OSError, subprocess.SubprocessError):
        return None
    for _ in range(5):
        if os.path.isfile(os.path.join(d, "bin", "bash.exe")):
            return os.path.join(d, "bin", "bash.exe")
        d = os.path.dirname(d)
    return None


def rmtree(path):
    def again(func, p, _):
        os.chmod(p, stat.S_IWRITE)
        func(p)
    shutil.rmtree(path, onerror=again)


BASH = find_bash()


@unittest.skipIf(BASH is None, "no bash")
class CiApk(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.mkdtemp(prefix="t607-apk-")
        self.addCleanup(rmtree, self.tmp)
        self.bin = os.path.join(self.tmp, "bin")
        self.state = os.path.join(self.bin, "state")
        hooks = os.path.join(self.tmp, "nohooks")
        for d in (self.state, hooks, os.path.join(self.tmp, "home", ".android"), os.path.join(self.tmp, "out")):
            os.makedirs(d)
        self.write(os.path.join(self.bin, "gh"), GH, 0o755)
        self.write(os.path.join(self.bin, "signer"), SIGNER, 0o755)
        self.write(os.path.join(self.tmp, "home", ".android", "debug.keystore"), "a key")
        origin = os.path.join(self.tmp, "origin.git").replace("\\", "/")
        url = "https://github.com/example/repo.git"
        cfg = {"core.hooksPath": hooks.replace("\\", "/"), "commit.gpgsign": "false", "user.name": "Test",
               "user.email": "test@example.invalid", f"url.{origin}.insteadOf": url}
        self.env = dict(os.environ, HOME=os.path.join(self.tmp, "home").replace("\\", "/"), CI_APK_POLL_S="0",
                        CI_APK_SIGNER=os.path.join(self.bin, "signer").replace("\\", "/"),
                        PATH=self.bin + os.pathsep + os.environ["PATH"], GIT_CONFIG_COUNT=str(len(cfg)))
        for i, (k, v) in enumerate(cfg.items()):
            self.env[f"GIT_CONFIG_KEY_{i}"], self.env[f"GIT_CONFIG_VALUE_{i}"] = k, v
        self.env.pop("GIT_DIR", None)
        self.env.pop("GIT_WORK_TREE", None)
        self.repo = os.path.join(self.tmp, "repo")
        self.git(self.tmp, "init", "-q", "--bare", "-b", "main", origin)
        self.git(self.tmp, "init", "-q", "-b", "main", self.repo)
        self.git(self.repo, "remote", "add", "origin", url)
        self.other = self.commit("one")
        self.sha = self.commit("two")
        self.git(self.repo, "push", "-q", "origin", "main")
        self.out = os.path.join(self.tmp, "out", "a.apk").replace("\\", "/")
        self.write(self.out, "an older APK")
        self.runs()
        self.artifact(self.sha)

    def write(self, path, text, mode=None):
        with open(path, "w", encoding="utf-8", newline="\n") as f:
            f.write(text)
        if mode:
            os.chmod(path, mode)

    def git(self, cwd, *args):
        r = subprocess.run(["git", *args], cwd=cwd, env=self.env, capture_output=True, text=True, timeout=60)
        self.assertEqual(r.returncode, 0, f"git {args}: {r.stderr}")
        return r.stdout.strip()

    def commit(self, message):
        self.git(self.repo, "commit", "-q", "--allow-empty", "-m", message)
        return self.git(self.repo, "rev-parse", "HEAD")

    def runs(self, *lines, start=None):
        self.write(os.path.join(self.state, "runs"), "".join(l + "\n" for l in lines))
        self.write(os.path.join(self.state, "next"), (start or f"99 {self.sha} completed success") + "\n")

    def artifact(self, commit, sha256=None):
        d = os.path.join(self.state, "artifact")
        os.makedirs(d, exist_ok=True)
        self.write(os.path.join(d, "app.apk"), "apk\n")
        self.write(os.path.join(d, "app.apk.sha256"), (sha256 or hashlib.sha256(b"apk\n").hexdigest()) + "  app.apk\n")
        self.write(os.path.join(d, "commit.txt"), commit + "\n")

    def run_script(self, *args):
        r = subprocess.run([BASH, SCRIPT, *(args or (self.sha, self.out))], cwd=self.repo, env=self.env, capture_output=True,
                           text=True, timeout=120)
        return r.returncode, r.stdout + r.stderr

    def asked(self):
        path = os.path.join(self.state, "asked")
        if not os.path.isfile(path):
            return ""
        with open(path, encoding="utf-8") as f:
            return f.read()

    def fails(self, code, text, *args):
        got, said = self.run_script(*args)
        self.assertEqual(got, code, said)
        self.assertIn(text, said)
        self.assertIn("no APK written", said)
        self.assertEqual(os.listdir(os.path.join(self.tmp, "out")), [], said)

    def succeeds(self, run, *args):
        code, said = self.run_script(*args)
        self.assertEqual(code, 0, said)
        self.assertIn(f"run {run}", said)
        with open(self.out, "rb") as f:
            data = f.read()
        self.assertEqual(data, b"apk\nsigned\n")
        with open(self.out + ".sha256", encoding="utf-8") as f:
            self.assertEqual(f.read(), hashlib.sha256(data).hexdigest() + "  a.apk\n")
        self.assertEqual(sorted(os.listdir(os.path.join(self.tmp, "out"))), ["a.apk", "a.apk.sha256"])

    def test_a_finished_run_of_the_commit_is_taken(self):
        self.runs(f"8 {self.other} completed success", f"7 {self.sha} completed success")
        self.succeeds(7)
        self.assertNotIn("workflow run", self.asked())

    def test_a_run_is_started_when_there_is_none_but_a_red_one_or_another_commits(self):
        self.runs(f"8 {self.other} in_progress ", f"7 {self.sha} completed failure")
        self.succeeds(99, "main", self.out)  # a branch name is resolved to its full hash
        self.assertIn(f"workflow run debug-apk.yml -R example/repo --ref main -f commit={self.sha}", self.asked())

    def test_a_wrong_commit(self):
        self.fails(2, "names no commit", "0" * 40, self.out)
        self.write(self.out, "an older APK")
        local = self.commit("not pushed")
        self.fails(2, "push it first", local, self.out)
        self.assertEqual(self.asked(), "")

    def test_bad_arguments_delete_nothing(self):
        for args in ((self.sha,), (self.out, self.sha)):
            self.assertEqual(self.run_script(*args)[0], 2)
        self.assertTrue(os.path.isfile(self.out))

    def test_a_red_run(self):
        self.runs(start=f"99 {self.sha} completed failure")
        self.fails(3, "it broke")

    def test_a_missing_artifact(self):
        shutil.rmtree(os.path.join(self.state, "artifact"))
        self.fails(4, "could not be downloaded")

    def test_a_missing_file_in_the_artifact(self):
        os.remove(os.path.join(self.state, "artifact", "commit.txt"))
        self.fails(4, "holds no commit.txt")

    def test_a_wrong_sha256(self):
        self.artifact(self.sha, sha256="0" * 64)
        self.fails(4, "sha256")

    def test_an_artifact_of_another_commit(self):
        self.artifact(self.other)
        self.fails(4, f"of commit '{self.other}'")

    def test_a_signature_that_does_not_verify(self):
        self.write(os.path.join(self.state, "badsign"), "")
        self.fails(5, "does not verify")


class Workflow(unittest.TestCase):
    def setUp(self):
        with open(WORKFLOW, encoding="utf-8") as f:
            self.text = f.read()

    @unittest.skipIf(BASH is None, "no bash")
    def test_the_input_check_takes_a_full_hash_only(self):
        steps = self.text.split("    steps:\n", 1)[1]
        self.assertTrue(steps.startswith("      - name: Check the commit\n        run: |\n"), "not the first step")
        script = re.match(r"(?:.*\n){2}((?: {10}.*\n)+)", steps).group(1)
        script = re.sub(r"(?m)^ {10}", "", script)
        good = "0123456789abcdef0123456789abcdef01234567"
        for commit, ok in ((good, True), ("", False), (good[:39], False), (good + "0", False), (good.upper(), False),
                           ("main", False), (good + "\n" + good, False), ("x\n" + good, False), (good + "; true", False)):
            r = subprocess.run([BASH, "-e", "-c", script], env=dict(os.environ, COMMIT=commit), capture_output=True, text=True, timeout=60)
            self.assertEqual(r.returncode == 0, ok, repr(commit))

    def test_no_script_holds_an_expression_and_no_secret_is_used(self):
        for block in re.findall(r"(?m)^( +)run: (\|\n(?:\1 +.*\n|\n)+|.*\n)", self.text):
            self.assertNotIn("${{", block[1])
        self.assertNotIn("secrets", self.text)
        self.assertIn("permissions:\n  contents: read\n", self.text)


if __name__ == "__main__":
    unittest.main()
