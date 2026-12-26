"""T86: launch-crash parsing of android_debug.py; T105: device_now.  Run: python -I tools/test_android_debug.py"""
import contextlib
import importlib.util
import io
import os
import shlex
import time

here = os.path.dirname(os.path.abspath(__file__))
spec = importlib.util.spec_from_file_location("android_debug", os.path.join(here, "android_debug.py"))
m = importlib.util.module_from_spec(spec)
spec.loader.exec_module(m)

SAMPLE = """--------- beginning of crash
E/AndroidRuntime( 6796): FATAL EXCEPTION: main
E/AndroidRuntime( 6796): Process: io.github.jasondorjeshort.dystopo, PID: 6796
E/AndroidRuntime( 6796): java.lang.IllegalStateException: Reading a state that was created after the snapshot was taken
E/AndroidRuntime( 6796): 	at androidx.compose.runtime.snapshots.SnapshotKt.readError(Snapshot.kt:2109)
"""
got = m.parse_crash(SAMPLE, m.RELEASE_PACKAGE)
assert got and got.startswith("java.lang.IllegalStateException: Reading a state") and "PID: 6796" in got, got
assert m.parse_crash(SAMPLE.replace("io.github.jasondorjeshort.dystopo", "com.other")) is None
# T303: the debug build is <release id>.debug; each id matches only its own process, never the other's by prefix.
assert m.DEBUG_PACKAGE == m.RELEASE_PACKAGE + ".debug" and m.PACKAGE == m.DEBUG_PACKAGE
REL = SAMPLE.replace("io.github.jasondorjeshort.dystopo,", m.RELEASE_PACKAGE + ",")
DBG = SAMPLE.replace("io.github.jasondorjeshort.dystopo,", m.DEBUG_PACKAGE + ",")
assert m.parse_crash(REL) is None and m.parse_crash(DBG) is not None
assert m.parse_crash(REL, m.RELEASE_PACKAGE) is not None and m.parse_crash(DBG, m.RELEASE_PACKAGE) is None
assert m.activity(m.DEBUG_PACKAGE) == "io.github.jasondorjeshort.dystopo.debug/io.github.jasondorjeshort.dystopo.app.MainActivity"
assert m.parse_crash("") is None

# T328: the whole block is kept (the FATAL line through that PID's last line, other processes' lines left out, the
# "Caused by" chain in), the last crash of our package is the one reported, and launch_crash writes the block to a
# file whose path ends the string it returns (so LaunchCrash's message names it).
import tempfile as _tf

FRAMES = "".join(f"E/AndroidRuntime( 3278): \tat kotlin.io.FileTreeWalk$Frame{k}.step(FileTreeWalk.kt:{k})\n" for k in range(60))
CUT = FRAMES.index("\n", 200) + 1  # between two frame lines
TWO = (SAMPLE
       + "--------- beginning of crash\n"
       + "E/AndroidRuntime( 3278): FATAL EXCEPTION: DefaultDispatcher-worker-2\n"
       + f"E/AndroidRuntime( 3278): Process: {m.DEBUG_PACKAGE}, PID: 3278\n"
       + "E/AndroidRuntime( 3278): java.lang.AssertionError: rootDir must be verified to be directory beforehand\n"
       + FRAMES[:CUT]
       + "E/libc    ( 1999): an unrelated line of another process\n"
       + FRAMES[CUT:]
       + "E/AndroidRuntime( 3278): Caused by: java.io.IOException: gone\n"
       + "E/AndroidRuntime( 3278): \tat io.github.jasondorjeshort.dystopo.app.storage.Storage.walk(Storage.kt:12)\n")
blk = m.crash_block(TWO)
assert blk[0].endswith("FATAL EXCEPTION: DefaultDispatcher-worker-2") and len(blk) == 2 + 1 + 60 + 2, len(blk)
assert not any("another process" in b for b in blk) and blk[-1].endswith("Storage.walk(Storage.kt:12)")
assert m.parse_crash(TWO).startswith("java.lang.AssertionError: rootDir must be verified")
assert m.parse_crash(TWO, m.RELEASE_PACKAGE).startswith("java.lang.IllegalStateException")  # each package its own block
LONG = TWO.replace(FRAMES[CUT:], FRAMES[CUT:] * 10)
assert len(m.crash_block(LONG)) == m.CRASH_BLOCK_MAX


def crash_adb(exe, serial, *args, timeout=120):
    assert args[:4] == ("logcat", "-d", "-b", "crash"), args
    return 0, TWO


saved_adb = m.adb
m.adb = crash_adb
tmp = _tf.mkdtemp(prefix="t328-")
msg = m.launch_crash("adb", "emulator-5572", None, None, out_dir=tmp)
assert msg.startswith("java.lang.AssertionError: rootDir must be verified") and "(stack: " in msg, msg
path = msg.rsplit("(stack: ", 1)[1].rstrip(")")
assert os.path.basename(path).startswith("launch-crash-emulator-5572-") and path.endswith(".txt"), path
text = open(path, encoding="utf-8").read()
assert "FATAL EXCEPTION" in text and "Storage.walk(Storage.kt:12)" in text and text.count("\n") == len(blk)
msg2 = m.launch_crash("adb", "emulator-5572", None, None, out_dir=tmp)  # a second crash in the same second: its own file
assert msg2.rsplit("(stack: ", 1)[1] != msg.rsplit("(stack: ", 1)[1]
try:
    m.raise_if_crashed("adb", "emulator-5572")  # the default directory: out/launch-crashes under the working directory
    raise AssertionError("not raised")
except m.LaunchCrash as e:
    assert "rootDir must be verified" in str(e) and "launch-crashes/launch-crash-emulator-5572-" in str(e), e
    p = str(e).rsplit("(stack: ", 1)[1].rstrip(")")
    os.remove(p)
m.adb = lambda *a, **k: (0, SAMPLE.replace("io.github.jasondorjeshort.dystopo,", "com.other,"))
assert m.launch_crash("adb", "emulator-5572", out_dir=tmp) is None
m.adb = saved_adb
print("crash block ok")


# T335: a launch check reads only crashes since its launch. The crash buffer holds an earlier launch's crash; the
# launch that is checked fails without one (no debug-server line). With the `since` taken before the launch, logcat gets
# `-t <since>` and the old crash is not reported as this launch's; without one it still is (the reason for the change).
OLD_CRASH_AT = "11-22 08:00:00.000"


def clock_adb(exe, serial, *args, timeout=120):
    if args[:2] == ("shell", "pidof"):
        return 1, ""  # the app is not running: no debug-server line comes
    if args[:2] == ("shell", "date"):
        return 0, "11-22 09:00:00.000\n"
    if args[:4] == ("logcat", "-d", "-b", "crash"):
        since = args[args.index("-t") + 1] if "-t" in args else None
        seen.append(since)
        return 0, ("" if since and since > OLD_CRASH_AT else DBG)  # the old crash is before any later clock
    if args[0] == "forward":
        return 0, ""
    raise AssertionError(args)


seen = []
m.adb = clock_adb
try:
    since = m.device_now("adb", "emulator-5650")
    assert since == "11-22 09:00:00.000", since
    try:
        m.bootstrap("adb", "emulator-5650", 8700, timeout=0, since=since)
        raise AssertionError("no endpoint: must raise")
    except m.LaunchCrash as e:
        raise AssertionError(f"an earlier launch's crash reported as this one's: {e}")
    except RuntimeError as e:
        assert "no 'debug server on port' line" in str(e), e
    assert seen == [since], seen
    seen.clear()
    try:
        m.bootstrap("adb", "emulator-5650", 8700, timeout=0)
        raise AssertionError("must raise")
    except m.LaunchCrash as e:
        assert "Reading a state" in str(e) and seen == [None], (e, seen)  # no since: the whole buffer
        os.remove(str(e).rsplit("(stack: ", 1)[1].rstrip(")"))
finally:
    m.adb = saved_adb
print("launch since ok")


# T105: device_now() through a stand-in for `adb shell`, which joins its arguments with spaces and hands the line to
# the device's shell, which splits it again: that split is what gave `date` the unquoted format as two arguments.
def fake_adb(exe, serial, *args, timeout=120):
    assert args[0] == "shell", args
    argv = shlex.split(" ".join(args[1:]))
    if argv[0] != "date":
        return 127, f"/system/bin/sh: {argv[0]}: inaccessible or not found\n"
    if len(argv) != 2 or not argv[1].startswith("+"):
        return 1, f"date: bad date '{argv[-1]}'\n"
    return 0, time.strftime(argv[1][1:]) + "\n"


m.adb = fake_adb
now = m.device_now("adb", "emulator-5650")
assert now is not None and len(now) == len("10-14 21:03:07.000") and now.endswith(".000"), now
# The call before T105, for the record: the device's shell splits the unquoted format and `date` refuses it.
assert fake_adb("adb", "emulator-5650", "shell", "date", "+%m-%d %H:%M:%S.000")[0] != 0

# T191: run_bounded. A plain run, then a child that times out while a grandchild holds its pipes open (as an adb server
# holding an inherited handle can): subprocess.run would kill the child and then read the pipes until the grandchild
# exits (60 s here); run_bounded raises TimeoutExpired after the timeout plus the grace. The grandchild is ended by its
# PID afterwards (written by the child to a file).
import subprocess
import sys
import tempfile

p = m.run_bounded([sys.executable, "-I", "-c", "print('hi')"], 30, text=True)
assert p.returncode == 0 and p.stdout.strip() == "hi", p
pidfile = os.path.join(tempfile.mkdtemp(prefix="t191-"), "grandchild.pid")
child = ("import subprocess, sys, time\n"
         "g = subprocess.Popen([sys.executable, '-I', '-c', 'import time; time.sleep(60)'], stdout=sys.stdout, stderr=sys.stderr)\n"
         f"open({pidfile!r}, 'w').write(str(g.pid))\n"
         "time.sleep(60)\n")
t0 = time.time()
try:
    m.run_bounded([sys.executable, "-I", "-c", child], 2, grace=2)
    raise AssertionError("the sleeping child must time out")
except subprocess.TimeoutExpired as e:
    took = time.time() - t0
    assert e.timeout == 2 and took < 15, took
finally:
    if os.path.exists(pidfile):
        gpid = int(open(pidfile).read())
        try:
            os.kill(gpid, 9)  # our own grandchild, by its PID
        except OSError:
            pass
# A program that cannot be started fails at once (OSError), never a wait.
t0 = time.time()
try:
    m.run_bounded([os.path.join(here, "no-such-program.exe")], 30)
    raise AssertionError("a missing program must raise")
except OSError:
    assert time.time() - t0 < 2
print("ok")


# T303: the phone guard refuses installs, uninstalls, pm clear and anything naming the release package, on the guarded
# serial only; the debug package's calls pass.
os.environ.pop(m.GUARD_ENV, None)
assert m.guard_problem("phone1", ["uninstall", m.RELEASE_PACKAGE]) is None  # no guard set
os.environ[m.GUARD_ENV] = "phone1"
try:
    assert m.guard_problem("emulator-5570", ["uninstall", m.RELEASE_PACKAGE]) is None  # another serial
    for bad in (["uninstall", m.DEBUG_PACKAGE], ["install", "-r", "x.apk"], ["shell", "pm", "clear", m.DEBUG_PACKAGE],
                ["shell", "am", "force-stop", m.RELEASE_PACKAGE], ["shell", "run-as", m.RELEASE_PACKAGE, "ls"],
                ["shell", "am", "start", "-n", m.activity(m.RELEASE_PACKAGE)],
                ["shell", f"ls /sdcard/Android/data/{m.RELEASE_PACKAGE}/files"], ["shell", f"run-as {m.RELEASE_PACKAGE} ls"]):
        assert m.guard_problem("phone1", bad), bad
    for good in (["shell", "am", "force-stop", m.DEBUG_PACKAGE], ["shell", "run-as", m.DEBUG_PACKAGE, "ls", "files/packs"],
                 ["shell", "am", "start", "-W", "-n", m.activity(m.DEBUG_PACKAGE)], ["forward", "tcp:8700", "tcp:41237"],
                 ["shell", "pidof", m.DEBUG_PACKAGE], ["logcat", "-d", "-b", "crash"],
                 ["shell", f"ls /sdcard/Android/data/{m.DEBUG_PACKAGE}/files"]):
        assert m.guard_problem("phone1", good) is None, good
    fresh = importlib.util.module_from_spec(spec)  # the module's own adb (the tests above replaced m.adb)
    spec.loader.exec_module(fresh)
    try:
        fresh.adb("adb-not-run", "phone1", "uninstall", m.RELEASE_PACKAGE)
        raise AssertionError("not refused")
    except fresh.PhoneGuardRefused as e:
        assert "phone guard" in str(e)
finally:
    os.environ.pop(m.GUARD_ENV, None)
print("guard ok")


# T554: the app going away ends the quiet wait and says so (it read as an app at rest); app_death takes the reason from the
# system's record for that pid. Entry #1 is an emulator run's of 2026-12-22; #0 is made up in its shape for a kill logcat had.
EXIT_INFO = f"""ACTIVITY MANAGER PROCESS EXIT INFO (dumpsys activity exit-info)
  package: {m.DEBUG_PACKAGE}
    Historical Process Exit for uid=10209
        ApplicationExitInfo #0:
          timestamp=2026-12-22 05:20:40.250 pid=3725 realUid=10209 packageUid=10209 definingUid=10209 user=0
          process={m.DEBUG_PACKAGE} reason=6 (ANR) subreason=0 (UNKNOWN) status=0
          importance=100 pss=0.00 rss=0.00 description=bg anr state=empty trace=null
        ApplicationExitInfo #1:
          timestamp=2026-12-22 05:19:44.828 pid=3038 realUid=10209 packageUid=10209 definingUid=10209 user=0
          process={m.DEBUG_PACKAGE} reason=10 (USER REQUESTED) subreason=21 (FORCE STOP) status=0
          importance=100 pss=0.00 rss=0.00 description=stop {m.DEBUG_PACKAGE} due to from pid 3617 state=empty trace=null
"""
DEATH_LOG = f"""12-22 05:20:30.474   597  3817 I am_kill : [0,3345,com.google.android.gms.persistent,0,bg anr,156300]
12-22 05:20:39.837   597  3891 E ActivityManager: ANR in {m.DEBUG_PACKAGE}
12-22 05:20:40.250   597  3891 I am_kill : [0,3725,{m.DEBUG_PACKAGE},0,bg anr,203764]
"""
why = m.parse_death(EXIT_INFO, DEATH_LOG, 3725)
assert why.startswith("reason=6 (ANR) subreason=0 (UNKNOWN) status=0; bg anr | ") and "ANR in" in why and "gms" not in why, why
assert "FORCE STOP" in m.parse_death(EXIT_INFO, "", 3038) and "due to from pid 3617" in m.parse_death(EXIT_INFO, "", 3038)
assert m.parse_death("", "", 1) == "no exit-info entry"


def quiet_adb(exe, serial, *args, timeout=120):
    k = quiet_adb.n = quiet_adb.n + 1
    stat = f"cpu  {100 * k} 0 0 {1100 * k} 0 0 0 0\n" + "".join(f"cpu{c} 0 0 0 0 0 0 0 0\n" for c in range(4))
    alive = f"3725 (dystopo.debug) S {'0 ' * 10}{50 * k} 0 0\n" if k < quiet_adb.dies else "cat: /proc/3725/stat: No such file or directory\n"
    return 0, stat + alive


for dies, pid, gone in ((2, 3725, True), (99, 3725, False), (0, None, False)):
    quiet_adb.n, quiet_adb.dies = 0, dies
    m.adb = quiet_adb
    try:
        q = m.wait_quiet("adb", "emulator-5650", pid, window=0.0)
    finally:
        m.adb = saved_adb
    assert bool(q.get("appGone")) == gone and q["quiet"] is (None if gone else True), (dies, q)
print("app gone ok")


# T557: adb with no answer (the guard stopped the emulator): raise_if_crashed raises a DeviceSilent that says so, app_death
# names it in its string; neither lets the TimeoutExpired out. A device that answers one of the two reads still gives that one.
def silent_adb(*mute):
    def run(exe, serial, *args, timeout=120):
        kind = "dumpsys" if "dumpsys" in args else "logcat"
        if kind in mute:
            raise m.subprocess.TimeoutExpired([exe, *args], timeout)
        return 0, EXIT_INFO if kind == "dumpsys" else DEATH_LOG
    return run


with tempfile.TemporaryDirectory() as tmp:
    kept_log = os.path.join(tmp, "gone.txt")
    try:
        m.adb = silent_adb("logcat", "dumpsys")
        try:
            m.raise_if_crashed("adb", "emulator-5604")
            raise AssertionError("a silent device passed for one without a crash")
        except m.DeviceSilent as e:
            assert isinstance(e, RuntimeError) and "emulator-5604 did not answer adb logcat within 60 s" in str(e), e
        why = m.app_death("adb", "emulator-5604", 3725, kept_log)
        assert why == ("emulator-5604 did not answer adb logcat within 120 s; emulator-5604 did not answer adb dumpsys within 60 s"), why
        assert not os.path.exists(kept_log)
        m.adb = silent_adb("logcat")
        why = m.app_death("adb", "emulator-5604", 3725, kept_log)
        assert "did not answer adb logcat" in why and "reason=6 (ANR)" in why and "(logcat:" not in why, why
        m.adb = silent_adb("dumpsys")
        why = m.app_death("adb", "emulator-5604", 3725, kept_log)
        assert "did not answer adb dumpsys" in why and "am_kill" in why and why.endswith(f"(logcat: {kept_log})"), why
    finally:
        m.adb = saved_adb
print("device silent ok")

# T594: what a tool puts back after a step that set the text size, display size or rotation: an emulator's normal values
# whatever was found, a phone's own.
assert [m.screen_is_normal("font_scale", v) for v in ("1.0", "1\n", "null", "", None, "2.0", "1.3")] == [True] * 5 + [False] * 2
assert m.screen_is_normal("density", "reset") and not m.screen_is_normal("density", "540")
for key, found, want in (("font_scale", "2.0", "1.0"), ("density", "540", "reset"), ("user_rotation", "1", "0"), ("accelerometer_rotation", "0", "1")):
    assert m.screen_restore("emulator-5604", key, found) == want, key
    assert m.screen_restore("a-phone", key, found) == found, key
assert m.screen_restore("a-phone", "font_scale", "null\n") == "1.0"
# T595: a read that failed is never put back; a phone's unset setting is unset again, an emulator's is set to normal.
for found in ("", None, "error: device offline", "-1", "nan", "1 2"):
    assert m.screen_restore("a-phone", "user_rotation", found) == "0" and m.screen_restore("a-phone", "density", found) == "reset", found
    assert m.screen_restore_command("a-phone", "accelerometer_rotation", found) == "settings put system accelerometer_rotation 1", found
assert m.screen_restore("a-phone", "density", "reset") == "reset"
assert m.screen_restore_command("a-phone", "accelerometer_rotation", "null\n") == "settings delete system accelerometer_rotation"
assert m.screen_restore_command("emulator-5604", "accelerometer_rotation", "null\n") == "settings put system accelerometer_rotation 1"
assert m.screen_restore_command("a-phone", "accelerometer_rotation", "0\n") == "settings put system accelerometer_rotation 0"
print("screen settings ok")


# T573b: a phone that finds no host by its name, for an older app; what it had is put back, and a host that is still found is an error.
class DnsPhone:
    def __init__(self, found, resolves=False, fails=()):
        self.values, self.resolves, self.fails, self.pings = dict(found), resolves, fails, 0

    def __call__(self, exe, serial, *args, timeout=120):
        assert args[0] == "shell", args
        w = args[1].split()
        if any(f in args[1] for f in self.fails):
            return 1, "error: device offline"
        if w[0] == "ping":
            self.pings += 1
            assert "-t 1" in args[1], args[1]  # one packet, one hop: never as far as the host
            on = self.values.get("private_dns_mode") != "hostname" or self.resolves
            return (1, f"PING {m.PUBLIC_MAP_HOST} (192.0.2.1)") if on else (2, f"ping: unknown host {m.PUBLIC_MAP_HOST}")
        if w[1] == "get":
            return 0, self.values.get(w[3], "null") + "\n"
        if w[1] == "delete":
            self.values.pop(w[3], None)
        else:
            self.values[w[3]] = w[4]
        return 0, ""


try:
    for found in ({}, {"private_dns_mode": "opportunistic"}, {"private_dns_mode": "hostname", "private_dns_specifier": "dns.example"}, m.NAMES_OFF):
        m.adb = phone = DnsPhone(found)
        names = m.NamesOff("adb", "emulator-5604")
        names.off()
        names.off()  # a second older app of the same step
        assert phone.values == m.NAMES_OFF and phone.pings == 2, phone.values
        names.back()
        names.back()
        assert phone.values == dict(found), (found, phone.values)
        m.adb = phone = DnsPhone(found, resolves=True)
        try:
            m.NamesOff("adb", "emulator-5604").off(wait_s=0)
            raise AssertionError("a phone that finds the host passed for one that does not")
        except RuntimeError as e:
            assert "the older app was not started" in str(e) and phone.values == dict(found), (e, phone.values)
    m.adb = phone = DnsPhone({"private_dns_mode": "opportunistic"}, fails=("settings get",))
    try:
        m.NamesOff("adb", "emulator-5604").off(wait_s=0)
        raise AssertionError("a failed read passed for a setting")
    except RuntimeError as e:
        assert "device offline" in str(e) and phone.values == {"private_dns_mode": "opportunistic"}, (e, phone.values)
    m.adb = phone = DnsPhone(m.NAMES_OFF)
    assert m.names_left_off("adb", "emulator-5604") and phone.values == {"private_dns_mode": "opportunistic"}, phone.values
    assert not m.names_left_off("adb", "emulator-5604")
    phone.values = dict(m.NAMES_OFF)  # as a run that was killed left it: said, and left so
    with contextlib.redirect_stderr(io.StringIO()) as said:
        already = m.NamesOff("adb", "emulator-5604")
        already.off()
        already.back()
    assert phone.values == m.NAMES_OFF and "already off" in said.getvalue() and "network --serial emulator-5604 on" in said.getvalue(), said.getvalue()
finally:
    m.adb = saved_adb
print("names off ok")
