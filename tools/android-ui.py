"""Release realism checks (T81): what a user of the release build sees, beyond the map.

    python -I tools/android-ui.py <part> [options]      # one JSON object on stdout, exit 1 when a check failed

Every device part except `routes`, `search` and `bothunits` drives the RELEASE build the way a person would: taps and typing
through adb (`input tap|swipe|text`), on-screen text from `uiautomator dump` (Compose text is in the accessibility
tree), the screen from `adb exec-out screencap`. No debug route is used. Screenshots go under --out: look at them.
The tap helpers are tools/android-firstrun.py's (`Device`), loaded by path. T185: so is the checked capture
(Device.capture: an empty, cut or failed `screencap` is retried after 0.5, 1, 2 and 4 s, never saved as an empty PNG);
every device part's report carries `captureRetries`, the retries that fired in that part (and `captureRetryReasons`).

Parts:
  strings      (no device) every string in the APK (dex string tables, plus printable runs of every other entry:
               resources, assets, native libraries) through tools/PrivacyCheck.java scan. Fails on a private term
               or a coordinate pair inside a local box (devtool.local.json, read by PrivacyCheck itself; this script
               never opens it); the lenient single-value rule is reported, not failed (see `valueRule` in the report).
  features     the release feature pass (R8 has never seen these paths in a test): with the Rainier pack pushed,
               search (type, pick a hit), routing (long-press start and end, the card, T219: its Export GPX through the
               system's save dialog, Save (Keep before T217) as a trip, the Routes list under the route's place names; T91: the long-press card's Route from here; T114: Route to here from the GPS fix, the card's
               "From: Your location"; T243: tapped at its node's centre, no other element's node inside the card), a waypoint with no recording (long-press, Waypoint here,
               the sheet; T399: long-pressed again, renamed and deleted from its card), tracks (Record and the picker's On foot, fixes through `adb emu geo fix`, Pause then Finish (T253; Stop on an older build), the Tracks sheet, T219: a row's Export GPX through the save dialog, the file listed with `adb shell ls`; T272: the second recording ended through its notification, Pause then Resume and Finish read from `dumpsys notification`, and a row's Share GPX opening the system's share sheet), the sync sheet
               (sync with --server when given), the Share screen (a 16-character code), the Settings sheet; T288: the
               `drive` step (drive_step): Settings > Navigation and tracking at Plan drives for and its help pop-up, then a
               drive planned under each value with its card, on --drive-osm/--drive-dem (the montblanc pair, where the
               least-fuel card's fuel line shows; rainier without it); T307, T308: the `horizon` step (horizon_step, `gps`
               before T308): T309: the map's "Map | Horizon" switch opens the Horizon view (Settings > Navigation and
               tracking > Horizon view before; frames `horizon` and `horizon-scrolled`, `gps` and `gps-plot` before T308),
               the view's "Map" segment takes it away; no crash. T311: the `flights` step (flights_step): Settings > Data
               and storage at Flight tracking (T370; Map options before) (frame `flights-row`, the refresh row's "about N requests left today (UTC)";
               T316: its six choices with 2 min and 3 min, ", about N h at this rate", and the refresh help pop-up
               naming how long each choice lasts, frame `flights-refresh-help`),
               its help pop-up (frame `flights-help`), then with airplane mode on, Flight tracking On and the map's
               "Flights: No flight data: offline" (frame `flights-offline`); airplane mode and the setting put back.
               T312: the `horizonflights` step (horizon_flights_step): the Sky range row (frame `sky-range-row`), then
               airplane mode and Flight tracking on, the Horizon view's toggles with Flights (`horizon-flights`) and its
               Flights section offline (`horizon-flights-offline`); both put back.
               T314: in the `flights` step, the Flight tracking: Route lines row (frame `flights-route-lines-row`) and
               its help pop-up (`flights-route-lines-help`), read before Flight tracking is turned on.
               T429: the `position-agree` step (position_agree_step, on the debug build beside the release one): with
               Satellites on and the Horizon view open, a GPS fix at Rainier an hour old (`provider=gps&lagMs=3600000`)
               then a network fix at Mont Blanc (`provider=network&accuracy=3000`): GET /position, the readout, the
               Horizon view, the Panorama, the List, the GNSS summary and the viewshed from the position all name the
               network fix at Mont Blanc, and the sky views' place line reads "Approximate position, ..." (frames
               `position-agree-horizon`, `position-agree-panorama`); then a fresh GPS fix brings every one back to `gps`
               (frame `position-agree-gps`).
               T431: the `settings-mirrors` step (settings_mirrors_step, on the debug build beside the release one): every
               setting shown in two places agrees, flipped from either (ADR 0078 §5, the audit of 2026-12-02): Show flights
               (the Settings row, the map's Flights toggle and the Horizon view's Flights button, each flipped from the
               others; a route's change in the open page; On with Flight tracking off turns it on; frames
               `mirrors-flights-row-before`, `mirrors-flights-row-after`, `mirrors-flights-toggle`, `mirrors-flights-sky`),
               Keep north up and the lock button (flipped from the button), Position button and the buttons drawn, Readout
               bar and the strip, Scale bar: Both units and Show zoom level and the scale bar, Recording: Activity and the
               activity chip, Units and the readout's unit, Sky plot and the Horizon view's choice (flipped there), More
               detail from online changed by the route in the open Sources page. Every value put back.
               T430: the `sky-agree` step (sky_agree_step, on the debug build beside the release one): the view range
               100 km, a GPS fix at Camp Muir (rainier) then the Aiguille du Midi (mont-blanc): the Horizon view sweeps to
               100 km and names peaks beyond 30 km, the Panorama aimed at one names it too, its names read online
               (frames `sky-agree-<place>-horizon`, `sky-agree-<place>-panorama`); GET /agree at each place online, in
               airplane mode with the cache warm, and while Flying 10 km up reads no undocumented disagreement.
               --feature-steps runs only the steps named. T353: --features-half map runs install-map to drive, sky
               install-map then horizon to horizonflights (the sweep's parts `features` and `features-sky`); T473: routes
               install-map then route-build-notified, with --server (the sweep's part `features-routes`; T479: and
               route-screen, the route card compact and expanded at three sizes, the column's fold, the build line).
  flights      (T311, debug build: --serial, --port) the Flights layer on the replay fixture
               (shared/src/commonTest/resources/aircraft/rainier-replay.json, POST /aircraft/replay with an undulation
               for the emulator's fix): the map at Rainier z9 with silhouettes, trails and labels (frame `flights-map`),
               the nearest aircraft tapped (`select`) with its solid track, its dashed route and the card
               (`flights-card`; T316: with its "N m above the ground" line and GET /aircraft's groundM and aboveGroundM), the same with the camera moved so the track and route run clear of the card
               (`flights-track`), the hollow stale one's label read from GET /aircraft, T314: the view widened to its
               origin with the dotted estimated path joining the solid track and the card's "Dotted: estimated path
               from SEA" (`flights-estimated`, Route lines: Selected flight), then Route lines: All flights with the
               faint lines on the other routed flights (`flights-all`; GET /aircraft's routeLinesDrawn, faintLines and
               the faint source's times), put back to Selected; the card at font scale 2.0
               (`flights-card-font2`) and in landscape (`flights-card-landscape`), T316: at a 180 s refresh a minute after
               its poll, every flight filled and moved up past 30 s (`flights-slow`), then the live feed with airplane mode
               on (`flights-offline`); every setting, the font scale, the rotation and the network put back.
               T409: last, the `fix-ahead` step (fix_ahead_step): the activity set to Flying, the synthetic flight past
               Rainier replayed with every fix 3 s late (`lagMs=3000`), GET /readout's `ahead` read (the puck about 690 m
               ahead of its fix) and the frame `fix-ahead` (the puck and the faint fix behind it apart); all put back.
  horizonflights (T312, debug build: --serial, --port) the Horizon view's Flights layer on T311's replay fixture
               from the emulator's fix at Paradise: the plot (frame `horizon-flights-plot`), the list
               (`horizon-flights-list`), a flight's card in the view (`horizon-flights-card`), the list at font scale 2.0
               (`horizon-flights-font2`) and in landscape (`horizon-flights-landscape`); everything put back.
  upgrade      install --prev-apk (the last published release, signed with the same key), push the pack, record a
               track, keep a trip, set units; then `adb install -r` --apk over it and check the track, the trip, the
               pack (no first-run card, contours drawn) and the setting survived. The new APK must carry a higher
               versionCode: the sweep builds it with -PdystopoVersionCode=<commit count> as release.yml does.
               T267: tiles planted as root in the old build's cache/online/tiles are all in no_backup/tiles after it,
               each with its size, and the old tree gone (`tilesMoved`; skipped on an image without su).
               T572b, last, with --server and su: the previous build installed anew, no map pushed, an area around Paradise
               downloaded from the server by taps (`area-previous`), and this build over it (`area-moved`): every tile it held is
               there with its bytes, in blocks but for the few the map fetched for itself, and Offline maps lists the same rows.
               T587, after it, with su: the previous build with eight map files (a pair, one switched off, terrain alone, a map alone, an
               old name, one in the app's own storage, several over the same ground, one truncated; `packs-previous`), no host to be
               found by its name to the end; this build over it on a full disk (`packs-full`), killed five times (`packs-killed`), started
               again until the files are gone (`packs-gone`): every tile of every file is in the block store with its content, the truncated
               file is there and its row says so, the route is the same, and no routing piece or search shard was built again.
  update       (T83) the in-app update by taps: --prev-apk (the published release) with the pack, a track and metric
               units, pointed at a mock releases API from its first start (update-api.txt in the app's external files
               dir; the mock on 127.0.0.1:--mock-port is 10.0.2.2 to the emulator; T99), whose own start-up check
               finds an older release; then --apk (this build) over it. A lower release stays quiet (this build's
               start-up check asks the mock although the previous build checked minutes before, no offer, Settings
               says "Up to date"); a wrong SHA256SUMS.txt and an APK signed with a throwaway key are refused with the
               reason; a good one (--new-apk, a higher versionCode, the same key) is offered on the map ("Update to
               <version>"), Install goes through the system installer (allowing installs from Dystopo the first
               time), and the new build runs with the track, the units and the pack; finally Check for updates against
               the real GitHub API (read only) is quiet. The app's DystopoUpdate log lines go to updater-log.txt.
               T129/T139: the three newer fixtures announce tags derived from --apk's versionName (one, two and
               three patch steps above it), listed in the report's `offeredTags` with `derived`; T143: so do the two
               quiet ones (one patch step below --prev-apk's and below --apk's versionName).
  coldupdate   (T440, debug build: --serial, --port, --mock-port, --cold-runs 10) a cold start with an update check in
               flight, ten times: force-stop, start cold, POST /update/check (wait=0) as soon as the debug server answers,
               against a mock releases API announcing the installed debug APK as newer, so the check downloads and hashes
               it while the first compositions run and the updater is made; it ends refused (not a higher versionCode),
               shown on the map. Each run: the check ended, a refusal is on the map, the process that started is still running, no crash of the
               app since its start (before T440: "Reading a state that was created after the snapshot was taken").
  permissions  fresh installs with no permission granted in advance: location allowed (the dialog's "While using
               the app") and denied ("Don't allow": the app keeps working, "Download the map around me" says why it
               cannot), then notifications at the first recording (API 33+): allowed (the recording notification is
               posted) and denied (recording still works).
  background   Record, press Home, force doze (`dumpsys deviceidle force-idle`), feed fixes for --bg-seconds,
               leave doze, come back, Pause and Finish: the foreground service must have kept recording through doze.
  recenter     (T105, from T93; T176) the map opens on a fix at Paradise at z13, a slow drag moves the puck away, one tap
               on the Recenter button brings it back to where it was (within --recenter-tol px, found by the puck's dot
               colour in raw frames) and zooms in one level to the close zoom 14 (the scale bar's metres per pixel halve);
               a second tap, centred and close, keeps the zoom (a tap never zooms out); screenshots on the fix, panned,
               recentred and after the second tap.
  network      the emulator's network throttled (`emu network speed/delay`) and the server killed mid-download
               (Offline maps > More ways to add a map > From server, a pack from --server's catalog; T235, the Packs
               screen before) and mid-sync (the sync sheet): the app says the
               transfer failed, stays alive, and the retry succeeds once the server is back. Needs --server-cmd
               (how to start the server; the part starts and kills it by PID) and --server.
  matrix       one device configuration (the sweep's -Matrix boots each: minimum API, tablet; and on one boot
               system font scale 2.0, dark mode, a non-English locale): the map renders with contours, the map chips
               (Tracks, Routes, Settings, search box) are on screen, inside it and not overlapping, and the Settings
               sheet's Sources section is reachable. --font-scale/--dark/--locale apply the setting first and undo it.
  routes       (debug build, debug port) the routing tour: tools/routing-tour.txt, each public route planned with
               POST /route; distance and ascent within tolerance and the named trails present. T91: a line with
               `pack=<name>` needs that pack on the phone: <name>-outdoors.pmtiles (and <name>-dem.pmtiles when it
               exists) from --pack-dir (default out/) are pushed to the app's external packs dir, the app reloads
               them, and the ones this run pushed are deleted again at the end; without the outdoors file the line is
               reported `skipped` with the reason and does not fail the part (routesSkipped). T110: a line with `dirs=<n>`
               and/or `turn=<text>` also reads the planned route's turn directions (GET /nav/directions?route=current):
               at least n of them, and one shown direction's text containing <text>. T124: a non-200 answer (the plan's
               or the directions') is recorded with its body (`body`, also in the log line); --forced-404 adds a route
               where no pack is loaded after the tour and checks that the directions' 404 body is recorded (`forced`).
  search       (debug build, debug port) the search tour: tools/search-tour.txt, each query's expected top hit.
  bothunits    (T129; debug builds on two emulators, --serial/--port and --serial2/--port2) the scale bar's Both units
               choice through a sync peer (--server, as the emulators reach it): both phones pointed at it, both set to
               one unit, then A sets both units (POST /scalebar?both=on) and syncs, B syncs and must draw both
               (GET /scalebar's bothUnits, GET /sync/status' settingsSync `synced`); then B back to one unit, to A.
               T139: a screenshot of both phones after each carry under --out; the sweep runs it with -BothUnits.
               T143: the trip corridor's width too (--width-m set on A, read on B, then both put back).
  diagnostics  (T143) Settings > About and advanced, T223's Technical details opened, Diagnostics: every line of the row (the max heap equal to the
               system's large heap), Copy report and Refresh; after a force-stop and a cold start, "Last session"
               says how the app ended (API 30 and up) and the peak it reached.

Privacy: only areas.json places are used (the Rainier pack and the views around it); reports never echo file
contents beyond the counts PrivacyCheck prints.
"""
import argparse
import hashlib
import html
import importlib.util
import io
import json
import math
import os
import re
import struct
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.dirname(HERE)


def _load(name, file):
    spec = importlib.util.spec_from_file_location(name, os.path.join(HERE, file))
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


debug = _load("android_debug", "android_debug.py")
firstrun = _load("android_firstrun", "android-firstrun.py")  # Device, settle_map, contour_share, fresh_install
emu_reboot = _load("android_emu_reboot", "android_emu_reboot.py")  # T492: the reboot at a step boundary
# T303: the release parts drive the release build (its own id); routes, search and bothunits drive the debug build, whose
# id carries the .debug suffix. main() calls use_package for those. The ids live in android_debug.py.
DEBUG_PARTS = ("routes", "search", "bothunits", "flights", "horizonflights", "coldupdate")  # T311: flights; T312: horizonflights; T440: coldupdate
PACKAGE = debug.RELEASE_PACKAGE
ACTIVITY = debug.activity(PACKAGE)
EXTERNAL = f"/sdcard/Android/data/{PACKAGE}/files"


def use_package(package):
    """Points every package-derived name of this module at `package` (the part's build)."""
    global PACKAGE, ACTIVITY, EXTERNAL, STORE_OLD, STORE_NEW, UPDATE_API_FILE
    PACKAGE = package
    ACTIVITY = debug.activity(package)
    EXTERNAL = f"/sdcard/Android/data/{package}/files"
    STORE_OLD = f"/data/data/{package}/cache/online/tiles"
    STORE_NEW = f"/data/data/{package}/no_backup/tiles"
    UPDATE_API_FILE = f"{EXTERNAL}/update-api.txt"
check = firstrun.check  # decode_png, changed_share


# --- report helpers -------------------------------------------------------------------------------------------

class Run:
    """Ordered steps with ok, seconds and a screenshot each; a failed step ends the part unless keep_going. T492: before
    a step named in `reboot_before` (steps that start the app's process themselves), the sweep's emulator is rebooted
    when it is past the sweep's reboot line (reboot_before_step); the reboot's figures go on the step as `emuReboot`,
    outside its seconds."""

    def __init__(self, dev=None, reboot_before=()):
        self.dev = dev
        self.steps = []
        self.reboot_before = frozenset(reboot_before)
        self.no_skips = False  # T587: --no-skips, a step that did not look is red

    def step(self, name, fn, shot=True):
        reboot = reboot_before_step(self.dev, name) if self.dev is not None and name in self.reboot_before else None
        if reboot and not reboot["ok"]:  # the emulator is not back: the step cannot run, and says why
            r = {"step": name, "s": 0.0, "ok": False, "error": f"the emulator's reboot before the step failed: {reboot['note']}", "emuReboot": reboot}
            self.steps.append(r)
            print(f"[ui] {name}: FAILED {r['error']}", file=sys.stderr)
            return False
        t0 = time.time()
        if self.dev is not None:
            dismiss_foreign(self.dev)
        try:
            r = fn() or {}
            r.setdefault("ok", True)
            if self.no_skips and r.get("skipped"):
                r = {**r, "ok": False, "error": "; ".join(filter(None, [r.get("error"), f"not looked at: {r['skipped']}"]))}
                del r["skipped"]
        except Exception as e:  # reported, never raised: the report says which step and why
            r = {"ok": False, "error": f"{type(e).__name__}: {e}"}
            if host_out_of_memory(e):  # T191: say so, and take no screenshot (it would need a process too)
                r.update(error=f"the host could not start a process ({type(e).__name__}: {e}); the paging file is "
                               "probably full (finding 2026-10-31)", hostOutOfMemory=True)
                shot = False
        if self.dev is not None and shot and "png" not in r:
            try:
                r["png"] = self.dev.screencap(name + ("" if r["ok"] or r.get("skipped") else "-failed"))[0]
            except Exception:
                pass
        r = {"step": name, "s": round(time.time() - t0, 1), **r, **({"emuReboot": reboot} if reboot else {})}
        self.steps.append(r)
        print(f"[ui] {name}: {'ok' if r['ok'] else 'skipped: ' + str(r['skipped']) if r.get('skipped') else 'FAILED ' + str(r.get('error'))}", file=sys.stderr)
        return bool(r["ok"] or r.get("skipped"))

    def report(self, **extra):
        ok = bool(self.steps) and all(s["ok"] or s.get("skipped") for s in self.steps)  # T572b: a skipped step is not ok and turns nothing red
        return {"ok": ok, **extra, "steps": self.steps,
                "screenshots": [s["png"] for s in self.steps if s.get("png")]}


def pano_names(pa):
    """T514: the names a `GET /panorama` answer shows on its frame (`names.shown`; before T514 `names` was the list)."""
    n = (pa or {}).get("names")
    return (n.get("shown") or []) if isinstance(n, dict) else (n or [])


def fail(msg, **kw):
    return {"ok": False, "error": msg, **kw}


# T492: the reboot at a step boundary (tools/android_emu_reboot.py says when and how). A no-op unless the sweep set
# DYSTOPO_EMU_REBOOT for this serial and its emulator is past the line: one read of the lock and the qemu process.
def foreground_package(dev):
    """The package of the activity in front, or None."""
    out = dev.shell("dumpsys", "activity", "activities", timeout=60, check_ok=False) or ""
    m = re.search(r"(?:topResumedActivity|mResumedActivity|ResumedActivity)[=:]\s*ActivityRecord\{\S+ \S+ ([\w.]+)/", out)
    return m.group(1) if m else None


def reboot_before_step(dev, name, environ=None, read=None, asker=None):
    """None when no reboot is due; else the sweep's answer ({ok, rebooted, note, seconds, reason, privateGb}) with, after a
    reboot, `relaunched` (the builds that ran before it, started again cold, the one in front last, so the step meets the
    processes the part left; their saved state is on the guest's disk, which the reboot keeps) and the part's last fix
    sent again (`fix`; the boot sends its default). `environ`, `read` and `asker` are the tests'."""
    cfg = emu_reboot.config(environ)
    if cfg is None or cfg.get("serial") != dev.serial:
        return None
    gb = emu_reboot.emulator_private_gb(cfg, dev.serial, read or emu_reboot.private_bytes)
    reason = emu_reboot.decide(cfg, dev.serial, gb)
    if not reason:
        return None
    exe = debug.adb_path()
    running = [p for p in dict.fromkeys((PACKAGE, debug.RELEASE_PACKAGE, debug.DEBUG_PACKAGE)) if debug.app_pid(exe, dev.serial, p)]
    front = foreground_package(dev)
    r = {"step": name, "reason": reason, "privateGb": round(gb, 2), **(asker or emu_reboot.ask)(cfg, name, reason, gb)}
    print(f"[ui] {name}: emulator reboot first ({r['reason']}): {'rebooted' if r.get('rebooted') else 'not rebooted'}, "
          f"{r.get('seconds')} s; {r.get('note')}", file=sys.stderr)
    if r.get("ok") and r.get("rebooted"):
        if getattr(dev, "fix", None):
            lat, lon = dev.fix
            dev.adb("emu", "geo", "fix", str(lon), str(lat), check_ok=False)
            r["fix"] = [lat, lon]
        order = sorted(running, key=lambda p: p == front)
        for p in order:
            dev.shell("am", "start", "-W", "-n", debug.activity(p), timeout=120, check_ok=False)
        r["relaunched"] = order
    return r


def host_out_of_memory(e):
    """T191: the host ran out of commit (WinError 1455, "the paging file is too small", from process or pipe creation) or
    Python out of memory. The 2026-10-31 sweep met it in `record` and `alive`: the step fails at once and says so."""
    return isinstance(e, MemoryError) or (isinstance(e, OSError) and getattr(e, "winerror", None) == 1455)


# --- device helpers -------------------------------------------------------------------------------------------

def device(args, sub):
    out = os.path.abspath(os.path.join(args.out, sub) if sub else args.out)
    os.makedirs(out, exist_ok=True)
    return firstrun.Device(args.serial, out)


def default_apk(dev):
    return firstrun.default_apk(dev)


def sdk_int(dev):
    try:
        return int(dev.shell("getprop", "ro.build.version.sdk").strip())
    except ValueError:
        return 0


def install(dev, apk, grant=True, fresh=True):
    if fresh:
        dev.adb("uninstall", PACKAGE, check_ok=False)
    args = ["install", "-r"] + (["-g"] if grant else []) + [apk]
    for attempt in range(3):
        # Right after a boot (a -change-locale boot restarts once more) the package manager can throw; wait and retry.
        out = dev.adb(*args, timeout=300, check_ok=False)
        if "Success" in out and PACKAGE in dev.shell("pm", "list", "packages", PACKAGE, check_ok=False):
            return out
        time.sleep(15)
    raise RuntimeError(f"install failed: {out.strip()[-300:]}")


def cache_dir():
    """DYSTOPO_CACHE, else this checkout's cache\\, else (a worktree) the main checkout's."""
    if os.environ.get("DYSTOPO_CACHE"):
        return os.environ["DYSTOPO_CACHE"]
    own = os.path.join(REPO, "cache")
    if os.path.isdir(os.path.join(own, "glyphs")):
        return own
    p = debug.run_bounded(["git", "rev-parse", "--path-format=absolute", "--git-common-dir"], 60, cwd=REPO, text=True)
    main = os.path.dirname(p.stdout.strip()) if p.returncode == 0 and p.stdout.strip() else REPO
    return os.path.join(main, "cache")


def push_pack(dev, dem, osm, name="rainier"):
    """The Rainier pack, glyphs and sprites into the app's external files dir, as tools/android-release.ps1 does
    (release builds are not debuggable, so no run-as). The app must have been installed (and started once on
    old images, which create the directory only then)."""
    dev.shell("mkdir", "-p", f"{EXTERNAL}/packs", f"{EXTERNAL}/sprites")
    for src, dst in ((dem, f"{name}-dem.pmtiles"), (osm, f"{name}-outdoors.pmtiles")):
        if src:
            if not os.path.isfile(src):
                raise RuntimeError(f"pack not found: {src}")
            dev.adb("push", src, f"{EXTERNAL}/packs/{dst}", timeout=600)
    glyphs = os.path.join(cache_dir(), "glyphs")
    if not os.path.isfile(os.path.join(glyphs, "Noto Sans Regular", "0-255.pbf")):
        raise RuntimeError(f"no glyphs in {glyphs}; run tools/android-push-pack.ps1 once")
    dev.shell("rm", "-rf", f"{EXTERNAL}/glyphs")
    dev.adb("push", glyphs, f"{EXTERNAL}/", timeout=600)
    for f in ("sprite.json", "sprite.png", "sprite@2x.json", "sprite@2x.png"):
        p = os.path.join(REPO, "out", f)
        if not os.path.isfile(p):
            raise RuntimeError(f"{p} missing; run ./gradlew :devtool:run --args=sprite")
        dev.adb("push", p, f"{EXTERNAL}/sprites/{f}")
    # Directories adb creates on API 30+ belong to shell (mode 2770); open them up. Older sdcardfs refuses chmod and needs none.
    dev.shell(f"chmod a+rwx {EXTERNAL}/packs && chmod -R a+rwX {EXTERNAL}/glyphs {EXTERNAL}/sprites", check_ok=False)


def open_map(dev, lat, lon, z, cold=False):
    """The map at lat/lon/z through the dystopo://map link (every build has it)."""
    if cold:
        dev.shell("am", "force-stop", PACKAGE)
    uri = f"'dystopo://map?lat={lat}&lon={lon}&z={z}'"
    dev.shell("am", "start", "-W", "-a", "android.intent.action.VIEW", "-d", uri, "-n", ACTIVITY,
              *([] if cold else ["--activity-single-top"]), timeout=60)


def answer_dialogs(dev, allow=True, timeout=4):
    """Answers a runtime permission dialog when one shows; returns the button text tapped or None."""
    pat = r"^(While using the app|Only this time|Allow|ALLOW)$" if allow else r"^(Don.t allow|Don’t allow|DENY|Deny)$"
    n, _ = dev.wait_for(pat, timeout)
    if n:
        dev.tap(n)
        return n["text"] or n["desc"]
    return None


def dismiss_foreign(dev):
    """Refuses another app's permission dialog (Gboard on old images asks for the contacts after the first typing)."""
    try:
        nodes = dev.nodes()
        if any(n["pkg"] != PACKAGE and re.match(r"^Allow (?!Dystopo)", n["text"] or "") for n in nodes):
            deny = dev.find(r"^(DENY|Deny|Don.t allow)$", nodes)
            if deny:
                dev.tap(deny)
                return True
    except Exception:
        pass
    return False


def type_text(dev, text):
    """Types like a user, then refuses a keyboard's own permission dialog if one comes up."""
    dev.shell("input", "text", text.replace("&", "\\&"))
    time.sleep(2)
    dismiss_foreign(dev)


def app_pid(dev):
    return debug.app_pid(dev.exe, dev.serial, PACKAGE)


def crash_lines(dev):
    """The crash buffer when it holds a crash of this app (Java: FATAL EXCEPTION with our process; native: our name)."""
    lines = dev.adb("logcat", "-d", "-b", "crash", check_ok=False).splitlines()
    own = re.compile(re.escape(PACKAGE) + r"(?!\.debug)")  # T303: the release id is a prefix of the debug build's
    return lines if any(own.search(l) for l in lines) else []


def crash_reason(lines):
    return next((l.split(": ", 1)[-1].strip() for l in lines if re.search(r"(Error|Exception|signal \d+)", l) and "FATAL EXCEPTION" not in l), None)


def screen(dev):
    m = re.search(r"(\d+)x(\d+)", dev.shell("wm", "size").splitlines()[-1])
    d = re.search(r"(\d+)", dev.shell("wm", "density").splitlines()[-1])
    return int(m.group(1)), int(m.group(2)), int(d.group(1)) / 160.0


def to_screen(lat, lon, clat, clon, z, w, h, density):
    """Screen pixel of lat/lon on a map centred at clat/clon, zoom z (MapLibre: 512 dp tiles)."""
    def merc(la, lo):
        s = math.sin(math.radians(la))
        return (lo + 180) / 360, 0.5 - math.log((1 + s) / (1 - s)) / (4 * math.pi)
    world = 512 * 2 ** z * density
    x0, y0 = merc(clat, clon)
    x1, y1 = merc(lat, lon)
    return int(round(w / 2 + (x1 - x0) * world)), int(round(h / 2 + (y1 - y0) * world))


def long_press(dev, x, y, ms=1200):
    dev.shell("input", "swipe", str(x), str(y), str(x), str(y), str(ms))
    time.sleep(1.0)


def geo_fixes(dev, points, interval=1.0):
    for lat, lon, *ele in points:
        dev.adb("emu", "geo", "fix", str(lon), str(lat), *( [str(ele[0])] if ele else []), check_ok=False)
        time.sleep(interval)


def walk(lat0, lon0, lat1, lon1, n, ele0=1650.0, ele1=1700.0):
    return [(lat0 + (lat1 - lat0) * i / (n - 1), lon0 + (lon1 - lon0) * i / (n - 1), ele0 + (ele1 - ele0) * i / (n - 1)) for i in range(n)]


def close_overlays(dev, times=2):
    for _ in range(times):
        dev.shell("input", "keyevent", "KEYCODE_BACK")
        time.sleep(0.6)


def back_until(dev, pattern, max_backs=3, timeout=4):
    """T310: presses Back only while something of the app is open over what `pattern` names, checking the screen
    before each press: returns as soon as a node matches (no Back at all on a bare map, where Back would leave the app),
    and stops without pressing when the app is no longer in front. Returns (node or None, nodes, Backs pressed)."""
    backs = 0
    while True:
        n, nodes = dev.wait_for(pattern, timeout)
        if n:
            return n, nodes, backs
        in_front = any((x.get("pkg") or "").startswith(PACKAGE) for x in nodes)
        if backs >= max_backs or not in_front:
            return None, nodes, backs
        dev.shell("input", "keyevent", "KEYCODE_BACK")
        backs += 1
        time.sleep(0.8)


def texts_now(dev):
    return dev.texts()


def find_any(dev, patterns, timeout=10):
    """The first node matching any of the patterns within timeout."""
    deadline = time.time() + timeout
    while True:
        nodes = dev.nodes()
        for p in patterns:
            n = dev.find(p, nodes)
            if n:
                return n, nodes
        if time.time() > deadline:
            return None, nodes
        time.sleep(1)


# Paradise (Mount Rainier, areas.json "rainier"): the views and walks below stay inside the Rainier pack.
PARADISE = (46.7864, -121.7366)
PANORAMA = (46.8024, -121.7289)


# --- strings (e) ------------------------------------------------------------------------------------------------

def _uleb(b, i):
    v = s = 0
    while True:
        c = b[i]
        i += 1
        v |= (c & 0x7F) << s
        if c < 0x80:
            return v, i
        s += 7


def dex_strings(b):
    """Every entry of a dex file's string table (MUTF-8 decoded leniently)."""
    if len(b) < 0x70 or not b.startswith(b"dex\n"):
        return []
    n, off = struct.unpack_from("<II", b, 0x38)
    out = []
    for k in range(n):
        (so,) = struct.unpack_from("<I", b, off + 4 * k)
        _, i = _uleb(b, so)
        j = b.find(b"\0", i)
        out.append(b[i:j].decode("utf-8", errors="replace"))
    return out


PRINTABLE = re.compile(rb"[\x20-\x7e]{4,}")
PRINTABLE16 = re.compile(rb"(?:[\x20-\x7e]\x00){4,}")


def blob_strings(b):
    out = [m.group().decode("ascii") for m in PRINTABLE.finditer(b)]
    out += [m.group().decode("utf-16-le") for m in PRINTABLE16.finditer(b)]
    return out


def apk_strings(apk):
    """Every string in the APK, one per line, and the count per top-level entry (classes*.dex, lib, res, assets...)."""
    lines, per = [], {}
    with zipfile.ZipFile(apk) as z:
        for info in z.infolist():
            data = z.read(info)
            s = dex_strings(data) if info.filename.endswith(".dex") else blob_strings(data)
            lines += [" ".join(x.splitlines()) for x in s]  # one string per line
            root = info.filename.split("/")[0]
            per[root] = per.get(root, 0) + len(s)
    return lines, per


def part_strings(args):
    apk = args.apk or os.path.join(REPO, "androidApp", "build", "outputs", "apk", "release", "androidApp-universal-release.apk")
    if not os.path.isfile(apk):
        return fail(f"APK not found: {apk}")
    t0 = time.time()
    lines, per = apk_strings(apk)
    java = os.path.join(os.environ["JAVA_HOME"], "bin", "java") if os.environ.get("JAVA_HOME") else "java"
    p = debug.run_bounded([java, os.path.join("tools", "PrivacyCheck.java"), "scan"], 600, cwd=REPO, input="\n".join(lines),
                          text=True, encoding="utf-8", errors="replace")
    try:
        scan = json.loads(p.stdout.strip().splitlines()[-1])
    except (ValueError, IndexError):
        return fail(f"PrivacyCheck gave no JSON (exit {p.returncode}): {p.stderr.strip()[:300]}")
    hard = scan.get("termHits", 0) + scan.get("coordinatePairHits", 0)
    return {"ok": hard == 0, "apk": os.path.basename(apk), "apkBytes": os.path.getsize(apk), "strings": len(lines),
            "stringsByRoot": per, "scan": scan, "seconds": round(time.time() - t0, 1),
            "privateFile": scan.get("localFile", scan.get("privateTerms", 0) > 0 or scan.get("privateBoxes", 0) > 0),
            # T87: with no devtool.local.json the scan is clean by construction; say so instead of failing on no output.
            "privateTermsConfigured": scan.get("privateTerms", 0), "note": scan.get("note", ""),
            "valueRule": "coordinateValueHits counts single decimals inside a local box's lat or lon range (the commit "
                         "hook's lenient rule); in compiled code and native libraries those are mostly constants, so "
                         "they are reported, not failed (a diagnostic dump's log is scanned with scan --dump, T271)",
            **({"error": f"{hard} private hits in the APK's strings"} if hard else {})}


# --- routes and search tours (h): debug build, debug port ------------------------------------------------------

FORWARD_RESTORES = []  # T185: the debug parts' forwards set up again after a refused connection (reported in main)


class DebugServer:
    def __init__(self, port, serial):
        self.base = f"http://127.0.0.1:{port}"
        self.exe = debug.adb_path()
        self.serial = serial
        self.port = port
        # T335: the launch check reads only crashes since the part took over the app (the clock before its bootstrap),
        # never an earlier launch's crash left in the buffer.
        self.since = debug.device_now(self.exe, serial)
        _, self.token = debug.bootstrap(self.exe, serial, port, since=self.since)

    def call(self, method, path, timeout=180, body=None):
        for attempt in (0, 1):
            req = urllib.request.Request(self.base + path, method=method, headers={"X-Dystopo-Token": self.token}, data=body)  # T311: a body
            try:
                with urllib.request.urlopen(req, timeout=timeout) as r:
                    return r.status, json.loads(r.read().decode("utf-8") or "null")
            except urllib.error.HTTPError as e:
                body = e.read().decode("utf-8", errors="replace")
                try:
                    return e.code, json.loads(body)
                except ValueError:
                    return e.code, {"raw": body[:300]}
            except (urllib.error.URLError, ConnectionRefusedError) as e:
                # T185: refused on the host port, the forward is gone (adb on the second PC drops one now and then):
                # read the endpoint and forward again, once; a refused request never reached the app, so even a POST is safe.
                if attempt or not check.refused(e):
                    raise
                FORWARD_RESTORES.append(f"{time.strftime('%H:%M:%S')} {method} {path.split('?')[0]} on tcp:{self.port}")
                print(f"[ui] {method} {path.split('?')[0]}: connection refused; forwarding tcp:{self.port} again", file=sys.stderr)
                _, self.token = debug.bootstrap(self.exe, self.serial, self.port, since=self.since)


def read_tour(path):
    """Lines `fields...:label|key=value|...`; `#` comments."""
    with open(path, encoding="utf-8") as f:
        return read_tour_lines(f)


def read_tour_lines(lines):
    out = []
    for raw in lines:
        line = raw.split("#", 1)[0].strip()
        if not line:
            continue
        head, *opts = line.split("|")
        spec, sep, label = head.rpartition(":")
        if not sep:
            spec, label = head, ""
        kv = {}
        for o in opts:
            k, _, v = o.partition("=")
            kv[k.strip()] = v.strip()
        out.append({"spec": spec.strip(), "label": label.strip(), "opts": kv})
    return out


def within(actual, expected, tol):
    """tol '5%' (relative) or '30' (absolute)."""
    if actual is None:
        return False
    if tol.endswith("%"):
        return abs(actual - expected) <= abs(expected) * float(tol[:-1]) / 100
    return abs(actual - expected) <= float(tol)


def pack_state(srv, name):
    """The pack `name` as the app's GET /packs lists it, or None."""
    code, r = srv.call("GET", "/packs")
    for p in (r or {}).get("packs") or []:
        if p.get("name") == name:
            return p
    return None


def ensure_route_pack(srv, args, name):
    """T91: makes the pack a routing line asks for (`pack=<name>`) usable on the phone. Returns
    {"ready": bool, "skipped": bool, "pushed": bool, "reason": str, ...}: skipped when its outdoors file is not in
    --pack-dir (the line is then reported, not failed), not ready when it was pushed and the app still does not
    use it (`inUse` in GET /packs; `usable` also needs a DEM, which the Grand Canyon pack does not have). A pack already on the phone is used as it is."""
    src = {role: os.path.join(args.pack_dir, f"{name}-{role}.pmtiles") for role in ("outdoors", "dem")}
    p = pack_state(srv, name)
    if p and (p.get("inUse") or p.get("usable")):
        return {"ready": True, "skipped": False, "pushed": False, "note": "already on the phone"}
    if not os.path.isfile(src["outdoors"]):
        return {"ready": False, "skipped": True, "pushed": False,
                "reason": f"pack {name} not on the phone and {os.path.relpath(src['outdoors'], REPO)} not found "
                          f"(build it with tilebuild, see tools/routing-tour.txt)"}
    exe, ser = srv.exe, srv.serial
    debug.adb(exe, ser, "shell", "mkdir", "-p", f"{EXTERNAL}/packs")
    for role, path in src.items():
        if os.path.isfile(path):
            code, out = debug.adb(exe, ser, "push", path, f"{EXTERNAL}/packs/{name}-{role}.pmtiles", timeout=600)
            if code != 0:
                return {"ready": False, "skipped": False, "pushed": False, "reason": f"adb push {path}: {out.strip()[:200]}"}
    debug.adb(exe, ser, "shell", f"chmod a+rwx {EXTERNAL}/packs", timeout=30)
    srv.call("POST", "/reload")
    deadline = time.time() + 120
    while time.time() < deadline:
        p = pack_state(srv, name)
        if p and (p.get("inUse") or p.get("usable")):  # a vector-only pack (no DEM) is never `usable`, but is `inUse`
            return {"ready": True, "skipped": False, "pushed": True, "bytes": p.get("bytes")}
        time.sleep(2)
    return {"ready": False, "skipped": False, "pushed": True, "reason": f"pack {name} pushed but not usable: {(p or {}).get('errors')}"}


def part_routes(args):
    srv = DebugServer(args.port, args.serial)
    tour = read_tour(args.routes_file)
    res = []
    packs = {}  # pack= lines: name -> ensure_route_pack's answer
    try:
        for v in tour:
            res.append(route_line(srv, args, v, packs))
    finally:
        srv.call("POST", "/route/clear")
        for name, st in packs.items():  # what this run pushed goes again, so later parts see the phone as they left it
            if st.get("pushed"):
                code, _ = srv.call("DELETE", f"/packs/{urllib.parse.quote(name)}")
                st["removed"] = code == 200
    forced = None
    if args.forced_404:
        try:
            forced = forced_404(srv)
        finally:
            srv.call("POST", "/route/clear")
    ran = [x for x in res if not x.get("skipped")]
    return {"ok": bool(ran) and all(x["ok"] for x in ran) and (forced is None or forced["ok"]), "routes": res,
            "routesOk": sum(1 for x in ran if x["ok"]), "routesTotal": len(ran), "routesSkipped": len(res) - len(ran),
            **({"packs": packs} if packs else {}), **({"forced": forced} if forced is not None else {})}


def route_line(srv, args, v, packs):
    """One line of the routing tour: planned and checked; a `pack=<name>` line first makes sure the pack is there."""
    a, b = v["spec"].split(";")[:2]
    mode = v["opts"].get("mode", "hike")
    o = v["opts"]
    if "pack" in o:  # T91: the line needs that pack on the phone
        if o["pack"] not in packs:
            packs[o["pack"]] = ensure_route_pack(srv, args, o["pack"])
        st = packs[o["pack"]]
        if st.get("skipped"):
            print(f"[ui] route {v['label']}: skipped ({st['reason']})", file=sys.stderr)
            return {"label": v["label"], "mode": mode, "pack": o["pack"], "ok": True, "skipped": True, "reason": st["reason"]}
        if not st.get("ready"):
            print(f"[ui] route {v['label']}: FAILED ({st['reason']})", file=sys.stderr)
            return {"label": v["label"], "mode": mode, "pack": o["pack"], "ok": False, "error": st["reason"]}
    t0 = time.time()
    code, r = srv.call("POST", f"/route?from={a}&to={b}&mode={mode}&wait=180000", timeout=240)
    route = (r or {}).get("route") or {}
    dist = route.get("distanceM")
    asc = route.get("ascentM")
    via = [x.get("name") if isinstance(x, dict) else x for x in route.get("via") or (r or {}).get("via") or []]
    if "expect" in o:  # a refusal on purpose: the status and a message naming the nearest trail
        msg = (r or {}).get("message") or ""
        checks = {"status": str(code) == o["expect"], **({"message": o["msg"].lower() in msg.lower()} if "msg" in o else {})}
        out = {"label": v["label"], "mode": mode, "ok": all(checks.values()), "checks": checks, "status": code, "message": msg}
        print(f"[ui] route {v['label']}: {'ok' if out['ok'] else 'FAILED'} {code} {msg}", file=sys.stderr)
        return out
    checks = {"planned": code == 200 and dist is not None}
    if "dist" in o:
        checks["distance"] = within(dist, float(o["dist"]), o.get("distTol", "0.1%"))
    if "ascent" in o:
        checks["ascent"] = within(asc, float(o["ascent"]), o.get("ascentTol", "2%"))
    if "via" in o:
        want = [w.strip() for w in o["via"].split("+") if w.strip()]
        checks["via"] = all(any(w.lower() in (n or "").lower() for n in via) for w in want)
    directions = None
    if code == 200 and ("dirs" in o or "turn" in o):  # T110: the planned route's turn directions (T102)
        dcode, d = srv.call("GET", "/nav/directions?route=current")
        texts = [x.get("text") or "" for x in (d or {}).get("instructions") or []]
        directions = {"status": dcode, "count": (d or {}).get("count"), "shown": (d or {}).get("shown"), "first": texts[:3],
                      **({"body": answer_body(d)} if dcode != 200 else {})}  # T124: why, when it is not there
        checks["directions"] = dcode == 200
        if "dirs" in o:
            checks["directionsCount"] = ((d or {}).get("count") or 0) >= int(o["dirs"])
        if "turn" in o:
            checks["directionsTurn"] = any(o["turn"].lower() in t.lower() for t in texts)
    out = {"label": v["label"], "mode": mode, "ok": all(checks.values()), "checks": checks, "status": code,
           "distanceM": dist, "ascentM": asc, "descentM": route.get("descentM"), "timeS": route.get("timeS"),
           "via": via, "ms": round((time.time() - t0) * 1000),
           **({"directions": directions} if directions is not None else {}),
           **({"error": (r or {}).get("message") or (r or {}).get("error"), "body": answer_body(r)} if code != 200 else {})}
    print(f"[ui] route {v['label']}: {'ok' if out['ok'] else 'FAILED'} {dist} m, +{asc} m, via {via}"
          + (f", {directions['count']} directions ({directions['shown']} shown)" if directions else "")
          + (f"; POST /route {code} body {out['body']}" if code != 200 else "")
          + (f"; GET /nav/directions {directions['status']} body {directions['body']}" if directions and "body" in directions else ""),
          file=sys.stderr)
    return out


def answer_body(r, limit=600):
    """T124 (the T119 follow-up): a non-200 answer's body as the log and the report keep it (JSON, cut at [limit])."""
    text = json.dumps(r, ensure_ascii=False, separators=(",", ":"))
    return text if len(text) <= limit else text[:limit] + "..."


# T124: --forced-404 plans this line after the tour: two public Grand Canyon trailheads (T89's South Kaibab line) with no
# pack= option, so the Grand Canyon pack is never pushed and the phone has nothing loaded there. The plan is refused, and
# the directions of the current route then answer 404: the line checks that the part records that body, and it is
# reported under `forced`, outside routesOk and routesTotal, so the committed tour's count does not change.
FORCED_404 = "36.0530,-112.0836;36.1003,-112.0897:forced-404-no-pack|mode=hike"


def forced_404(srv):
    """T124: the forced failure (--forced-404): a route where no pack is loaded, then GET /nav/directions?route=current."""
    v = read_tour_lines([FORCED_404])[0]
    a, b = v["spec"].split(";")[:2]
    srv.call("POST", "/route/clear")  # no route left from the tour's last line
    code, r = srv.call("POST", f"/route?from={a}&to={b}&mode=hike&wait=30000", timeout=90)
    dcode, d = srv.call("GET", "/nav/directions?route=current")
    out = {"label": v["label"], "route": {"status": code, "body": answer_body(r)},
           "directions": {"status": dcode, "body": answer_body(d)},
           "ok": code != 200 and dcode == 404 and bool((d or {}).get("error"))}
    print(f"[ui] route {v['label']} (forced): POST /route {code} body {out['route']['body']}; "
          f"GET /nav/directions {dcode} body {out['directions']['body']}", file=sys.stderr)
    return out


BOTH_KEY = "app.scaleBar.both"  # sync/SettingsSync.kt: the synced key of the scale bar's Both units choice (T110)


def both_state(srv):
    """What a phone says of the Both units choice: GET /scalebar's bothUnits (what the bar draws) and GET /sync/status'
    settingsSync (`synced` this phone's values, `held` the log's). GET /sync/settings names the peer, not the value."""
    c1, bar = srv.call("GET", "/scalebar")
    c2, st = srv.call("GET", "/sync/status")
    ss = (st or {}).get("settingsSync") or {}
    return {"scalebar": c1, "bothUnits": (bar or {}).get("bothUnits"), "status": c2,
            "synced": (ss.get("synced") or {}).get(BOTH_KEY), "held": (ss.get("held") or {}).get(BOTH_KEY),
            "operations": (st or {}).get("operations"), "digest": (st or {}).get("digest")}


WIDTH_KEY = "app.tripCorridorM"  # sync/SettingsSync.kt: the trip corridor's width, whole metres (T136)


def width_state(srv):
    """What a phone says of the corridor width: GET /settings' tripCorridorM, GET /areas/trips' widthM (what the next
    corridor is made at) and GET /sync/status' settingsSync `synced` value."""
    c1, st = srv.call("GET", "/settings")
    c2, trips = srv.call("GET", "/areas/trips")
    c3, sy = srv.call("GET", "/sync/status")
    ss = (sy or {}).get("settingsSync") or {}
    return {"settings": c1, "tripCorridorM": (st or {}).get("tripCorridorM"), "trips": c2, "widthM": (trips or {}).get("widthM"),
            "status": c3, "synced": (ss.get("synced") or {}).get(WIDTH_KEY)}


def sync_with_peer(srv):
    code, r = srv.call("POST", "/sync")
    r = r or {}
    keep = {k: r[k] for k in ("pulled", "pushed", "settings", "settingsApplied", "conflicts", "ms", "error") if k in r}
    return {"code": code, **keep}


def part_bothunits(args):
    """T129 (T110's follow-up): the scale bar's Both units choice set on one phone reaches a second one through a sync
    peer. Debug builds on two emulators (--serial/--port and --serial2/--port2), both pointed at --server (a standalone
    server or devtool serve the emulators reach, e.g. http://10.0.2.2:8780): A sets both=on and syncs, B syncs and must
    draw both units; then B sets both=off and syncs, A syncs and must draw one. T139: each carry ends with a screenshot of
    both phones under --out (`<nn>-<step>-<phone>.png`, the receiving phone's in the step's `png`), so the sweep's sheet
    shows the bar that was carried. T143 (T136's follow-up): the trip corridor's width the same way (`a-width-to-b`: A sets
    --width-m, B must report it in GET /settings, GET /areas/trips and its synced value; the receiving phone's screenshot
    shows its Offline maps list with the width row; T235, the Offline areas sheet before), then both phones back to the
    width A had (`width-restore`)."""
    if not (args.serial2 and args.port and args.port2 and args.server):
        return fail("bothunits needs --serial, --port, --serial2, --port2 and --server (the peer as the emulators reach it)")
    a = DebugServer(args.port, args.serial)
    b = DebugServer(args.port2, args.serial2)
    run = Run()
    out = os.path.abspath(args.out)
    os.makedirs(out, exist_ok=True)
    shots = {"a": firstrun.Device(args.serial, out), "b": firstrun.Device(args.serial2, out)}
    taken = [0]
    peer = args.server.rstrip("/")
    tok = f"&token={urllib.parse.quote(args.sync_token)}" if args.sync_token else ""

    def set_peer():
        out = {}
        for name, srv in (("a", a), ("b", b)):
            code, r = srv.call("POST", f"/sync/settings?peer={urllib.parse.quote(peer, safe='')}{tok}")
            out[name] = {"code": code, "peer": (r or {}).get("peer")}
        ok = all(v["code"] == 200 and v["peer"] == peer for v in out.values())
        return {"ok": ok, **out, **({} if ok else {"error": f"peer not set to {peer}"})}

    def shoot(step, label):
        # Both phones after the carry; the numbering runs across the two so the files sort in the order taken.
        paths = {}
        for name in (label[1], label[0]):
            dev = shots[name]
            dev.shots = taken[0]
            paths[name] = dev.screencap(f"{step}-{name}")[0]
            taken[0] = dev.shots
        return paths

    def flip(src, dst, value, label):
        step = f"{label[0]}-{value}-to-{label[1]}"

        def fn():
            code, bar = src.call("POST", f"/scalebar?both={value}")
            want = value == "on"
            src_sync = sync_with_peer(src)
            dst_before = both_state(dst)
            dst_sync = sync_with_peer(dst)
            # SettingsSync applies a pulled value on the main thread after the merge; give it a moment.
            t0 = time.time()
            dst_after = both_state(dst)
            while dst_after["bothUnits"] is not want and time.time() - t0 < 10:
                time.sleep(0.5)
                dst_after = both_state(dst)
            src_after = both_state(src)
            checks = {"set": code == 200 and (bar or {}).get("bothUnits") is want,
                      "srcSynced": src_sync["code"] == 200, "dstSynced": dst_sync["code"] == 200,
                      "dstBothUnits": dst_after["bothUnits"] is want, "dstSyncedValue": dst_after["synced"] == value,
                      "srcSyncedValue": src_after["synced"] == value}
            ok = all(checks.values())
            pngs = shoot(step, label)
            return {"ok": ok, "png": pngs[label[1]], "pngs": pngs, "value": value, "from": label[0], "to": label[1], "checks": checks, "srcSync": src_sync,
                    "dstSync": dst_sync, "dstBefore": dst_before, "dstAfter": dst_after, "srcAfter": src_after,
                    **({} if ok else {"error": "not carried: " + ", ".join(k for k, v in checks.items() if not v)})}
        return fn

    def baseline():
        # Both start from one unit, A's choice published last, so the flips below are each the newest write.
        for srv in (b, a):
            srv.call("POST", "/scalebar?both=off")
            sync_with_peer(srv)
        sa, sb = both_state(a), both_state(b)
        ok = sa["bothUnits"] is False and sb["bothUnits"] is False
        return {"ok": ok, "a": sa, "b": sb, **({} if ok else {"error": "a phone still draws both units"})}

    width0 = {}

    def width_carry():
        # T143: the corridor width set on A reaches B (T136 made it a synced setting; this part had no width case).
        before = width_state(a)
        width0["a"] = before["tripCorridorM"]
        want = args.width_m if args.width_m != before["tripCorridorM"] else args.width_m + 500
        code, _ = a.call("POST", f"/settings?tripCorridorM={want}")
        src_sync = sync_with_peer(a)
        dst_sync = sync_with_peer(b)
        t0 = time.time()
        dst = width_state(b)
        while dst["tripCorridorM"] != want and time.time() - t0 < 10:
            time.sleep(0.5)
            dst = width_state(b)
        checks = {"set": code == 200 and width_state(a)["tripCorridorM"] == want, "srcSynced": src_sync["code"] == 200,
                  "dstSynced": dst_sync["code"] == 200, "dstSetting": dst["tripCorridorM"] == want, "dstWidthM": dst["widthM"] == want,
                  "dstSyncedValue": dst["synced"] == str(want)}
        ok = all(checks.values())
        b.call("POST", "/areas/ui?open=1")
        time.sleep(2)
        pngs = shoot("a-width-to-b", ("a", "b"))
        b.call("POST", "/areas/ui?open=0")
        return {"ok": ok, "png": pngs["b"], "pngs": pngs, "value": want, "from": "a", "to": "b", "checks": checks, "before": before,
                "srcSync": src_sync, "dstSync": dst_sync, "dstAfter": dst,
                **({} if ok else {"error": "width not carried: " + ", ".join(k for k, v in checks.items() if not v)})}

    def width_restore():
        w = width0.get("a")
        if w is None:
            return {"ok": True, "skipped": "no width read before"}
        out = {}
        for name, srv in (("b", b), ("a", a)):
            code, _ = srv.call("POST", f"/settings?tripCorridorM={w}")
            out[name] = {"code": code, "sync": sync_with_peer(srv)["code"]}
        sa, sb = width_state(a), width_state(b)
        ok = sa["tripCorridorM"] == w and sb["tripCorridorM"] == w
        return {"ok": ok, "value": w, **out, "a": sa, "b": sb, **({} if ok else {"error": f"a phone is not back at {w} m"})}

    for name, fn in (("peer", set_peer), ("baseline", baseline), ("a-on-to-b", flip(a, b, "on", ("a", "b"))),
                     ("b-off-to-a", flip(b, a, "off", ("b", "a"))), ("a-width-to-b", width_carry), ("width-restore", width_restore)):
        if not run.step(name, fn, shot=False):
            break
    if "a" in width0 and not any(st["step"] == "width-restore" for st in run.steps):
        run.step("width-restore", width_restore, shot=False)  # a failed carry still leaves both phones at their width
    return run.report(serials=[args.serial, args.serial2], peer=peer, out=out)


def part_search(args):
    srv = DebugServer(args.port, args.serial)
    tour = read_tour(args.search_file)
    res = []
    for v in tour:
        q, _, at = v["spec"].partition("@")
        lat, lon = (at.split(",") + [None])[:2] if at else (None, None)
        path = f"/search?q={urllib.parse.quote(q)}&limit=5" + (f"&lat={lat}&lon={lon}" if lat else "")
        code, r = None, None
        for _ in range(60):  # the index may still be building after a launch (503)
            code, r = srv.call("GET", path)
            if code != 503:
                break
            time.sleep(2)
        hits = (r or {}).get("hits") or []
        names = [h.get("name") for h in hits]
        kinds = [h.get("kind") for h in hits]
        o = v["opts"]
        checks = {"answered": code == 200 and bool(hits)}
        if "top" in o:
            checks["top"] = bool(names) and (names[0] or "").lower() == o["top"].lower()
        if "kind" in o:
            checks["kind"] = bool(kinds) and (kinds[0] or "").lower() == o["kind"].lower()
        if "withinKm" in o and hits:
            checks["withinKm"] = (hits[0].get("distanceKm") or 0) <= float(o["withinKm"])
        res.append({"label": v["label"], "query": q, "ok": all(checks.values()), "checks": checks, "top": names[:3],
                    "kinds": kinds[:3], "queryMs": (r or {}).get("queryMs")})
        print(f"[ui] search {q!r}: {'ok' if res[-1]['ok'] else 'FAILED'} {names[:3]}", file=sys.stderr)
    return {"ok": bool(res) and all(x["ok"] for x in res), "queries": res, "queriesOk": sum(1 for x in res if x["ok"]), "queriesTotal": len(res)}


# --- UI flows shared by the release parts -----------------------------------------------------------------------

PTS = re.compile(r"(\d+) pts")
CODE = re.compile(r"^[0-9A-Z]{4}(-[0-9A-Z]{4}){3}$")
# The route card's header and a Routes row: distance, then " · " (T217: "1.8 mi · up 1318 ft · 1:15", a downhill route has no
# "up"; before it, "1.8 mi · +1318 ft").
CARD = r"^[\d.,]+ (mi|km|ft|m) · "
# T262: the Tracks and routes screen's title; T219's Tracks sheet (the published build `upgrade` and `update` record on) had
# "Tracks · N"; before it, the list under the bar showed Sync status.
TRACKS_SCREEN = "^Tracks and routes$"
TRACKS_LIST = r"^(Tracks and routes|Tracks · \d+|Sync status)$"
SAVED_GPX = r"^Saved .* as a GPX file$"
FIRST_RUN = "No map on this phone yet"


def release_with_pack(dev, args, apk=None, grant=True, fresh=True, before_open=None):
    """Installs the release APK (fresh, permissions granted unless grant=False), starts it once so its external
    files dir exists, pushes the Rainier pack, glyphs and sprites, and opens the map at Paradise. [before_open]
    runs just before that cold start (T99: the update part points the build at its mock feed there)."""
    install(dev, apk or args.apk or default_apk(dev), grant=grant, fresh=fresh)
    dev.shell("am", "start", "-W", "-n", ACTIVITY, timeout=60)
    time.sleep(3)
    dev.shell("am", "force-stop", PACKAGE)
    push_pack(dev, args.dem, args.osm)
    if before_open:
        before_open()
    dev.adb("logcat", "-c", check_ok=False)
    dev.adb("logcat", "-c", "-b", "crash", check_ok=False)
    dev.adb("emu", "geo", "fix", str(PARADISE[1]), str(PARADISE[0]), check_ok=False)  # the GPS has a fix before the app starts
    open_map(dev, *PARADISE, 13, cold=True)
    if not grant:
        answer_dialogs(dev, allow=True)


def map_settled(dev, name, timeout=90):
    return firstrun.settle_map(dev, name, 0.002, timeout)


# T253: the unfolded bar's record group: Record, or Pause while recording, or Resume and Finish while paused; Stop on a
# build before T253 (the published release the `upgrade` and `update` parts record on).
RECORD_GROUP = "^(Record|Stop|Pause|Resume|Finish)$"


def close_list(dev, nodes=None):
    """T262: Back while the Tracks and routes screen is up (the bar's chips under it are still in the dump, covered)."""
    if dev.find(TRACKS_SCREEN, nodes if nodes is not None else dev.nodes()):
        close_overlays(dev, 1)


def tracks_bar(dev):
    """The unfolded recording bar (its record group on screen); a tap on the folded chip, "Tracks" or, while recording, the
    red distance ("● 1.2 km"), unfolds it. T262: the Tracks and routes screen is closed first. T557: a dump that still holds
    that screen (its Back not drawn yet, or the screen opened late) is not the bar's, though the bar's chips are in it."""
    close_list(dev)
    for _ in range(4):
        nodes = dev.nodes()
        if dev.find(TRACKS_SCREEN, nodes):  # T557
            nodes = dev.nodes()
            if dev.find(TRACKS_SCREEN, nodes):  # up in two dumps in a row: open, not closing
                close_overlays(dev, 1)
                continue
        if dev.find(RECORD_GROUP, nodes):
            return nodes
        n = dev.find("^Tracks$", nodes) or dev.find("^● ", nodes)
        if not n:
            close_overlays(dev, 1)
            continue
        dev.tap(n)
    raise RuntimeError(f"no recording bar (texts: {dev.texts()[:20]})")


# T557
LIST_COUNT = r"^All · (\d+)$"  # the list's own count of its rows, on its All chip


def list_torn(texts):
    """T557, pure: a dump of the Tracks and routes screen taken while the screen came or went: the All chip counts rows, but the
    dump has neither a row's eye word nor an empty filter's line. A list that is empty in earnest counts 0 there."""
    n = next((int(m.group(1)) for m in (re.match(LIST_COUNT, t) for t in texts) if m), 0)
    return n > 0 and not track_states(texts) and not any(re.match(r"^No [a-z ]+ yet\.", t) for t in texts)


def list_counts(texts):
    """T557: the count chips of the Tracks and routes screen, what the app itself says the list holds."""
    return [t for t in texts if re.match(r"^(All|Tracks|Routes|Summits) · \d+$", t)]


def whole_list(dev, nodes):
    """T557: [nodes], read again (three times at most) while the dump is torn; None when the screen is gone by then."""
    for _ in range(3):
        if not dev.find(TRACKS_SCREEN, nodes) or not list_torn(dev.texts(nodes)):
            break
        nodes = dev.nodes()
    return nodes if dev.find(TRACKS_LIST, nodes) else None
# end T557


def tracks_list(dev):
    """The Tracks and routes screen (T262; T219's Tracks sheet on a build before it; before T219, the list under the bar).
    T557: never a dump of it half drawn or half gone (finding 2026-12-20-wave-59-closing-sweep-reds-ruled-at-release)."""
    nodes = whole_list(dev, dev.nodes())
    if nodes and dev.find(TRACKS_SCREEN, nodes):
        return nodes
    for _ in range(4):
        nodes = tracks_bar(dev)
        if dev.find(TRACKS_LIST, nodes):
            return nodes
        dev.tap(dev.find("^Tracks$", nodes))
        n, nodes = dev.wait_for(TRACKS_LIST, 10)  # T262: tracks_bar would close the screen this opened; T557: 10 s, a busy guest took over 5
        nodes = whole_list(dev, nodes) if n else None
        if nodes:
            return nodes
    raise RuntimeError(f"no tracks list (texts: {dev.texts()[:20]})")


def tracks_more(dev):
    """The Tracks sheet with Sync now, Sync status and Share on screen: under its overflow since T219."""
    nodes = tracks_list(dev)
    if dev.find("^Sync status$", nodes):
        return nodes
    dev.tap(dev.find("^More actions$", nodes))
    n, nodes = dev.wait_for("^Sync status$", 5)
    if not n:
        raise RuntimeError(f"no Sync status under the Tracks sheet's overflow (texts: {dev.texts(nodes)[:20]})")
    return nodes


def close_tracks(dev):
    """Folds the bar: Hide since T253 (a build before it: the bar's "×"); T262: Back first while the list is up."""
    close_list(dev)
    nodes = dev.nodes()
    n = dev.find("^Hide$", nodes) or dev.find("^×$", nodes)
    if n and dev.find(RECORD_GROUP, nodes):
        dev.tap(n)


def notification_actions(dump):
    """T272: the app's recording notification's action labels, in order, from `dumpsys notification --noredact` (the
    record with `pkg=<PACKAGE>` and `id=31`, its `actions={ [0] "Pause" ...}`); None when it is not posted."""
    i = dump.find(f"pkg={PACKAGE} ")
    while i >= 0:
        head = dump[i:dump.find("\n", i)]
        nxt = dump.find("NotificationRecord(", i + 1)
        block = dump[i:nxt if nxt > 0 else len(dump)]
        if " id=31 " in head:
            m = re.search(r"actions=\{(.*?)\n\s*\}", block, re.S)
            return re.findall(r'\[\d+\] "([^"]*)"', m.group(1)) if m else []
        i = dump.find(f"pkg={PACKAGE} ", i + 1)
    return None


def read_notification_actions(dev):
    return notification_actions(dev.shell("dumpsys", "notification", "--noredact", check_ok=False))


def wait_actions(dev, done, timeout=8):
    """T272: the notification's actions once [done] accepts them, or the last read after [timeout] s."""
    deadline = time.time() + timeout
    while True:
        a = read_notification_actions(dev)
        if done(a) or time.time() > deadline:
            return a
        time.sleep(0.5)


def shade_tap(dev, label, timeout=8, title=None):
    """T272: opens the notification shade and taps the action [label]; True when it was found. The shade cannot be dumped
    while the recording's chronometer runs (uiautomator finds it never idle), so a miss is not an error here.
    T578b: with [title], the notification of that title is opened first when it is folded under another app's notice (the
    system's "Set a screen lock", some minutes after a boot): folded, it shows no buttons."""
    dev.shell("cmd", "statusbar", "expand-notifications", check_ok=False)
    time.sleep(1.5)
    n = None
    deadline = time.time() + timeout
    while not n and time.time() < deadline:  # the shade's own button, never the app's chip of the same name under it
        shade = [x for x in dev.nodes() if "systemui" in (x.get("pkg") or "") and x["bounds"]]
        n = next((x for x in shade if x["text"] == label), None)
        if not n:
            own = next((x for x in shade if title and x["text"] == title), None)
            folds = [x for x in shade if x.get("desc") == "Expand"]
            if own and folds:  # the arrow in the title's own row, not another notice's
                mid = lambda x: (x["bounds"][1] + x["bounds"][3]) / 2
                dev.tap(min(folds, key=lambda x: abs(mid(x) - mid(own))))
            time.sleep(1)
    if n:
        dev.tap(n)
        time.sleep(1.5)
    dev.shell("cmd", "statusbar", "collapse", check_ok=False)
    time.sleep(0.8)
    return bool(n)


def finish_from_notification(dev):
    """T272: ends the recording through its notification: it reads Pause alone (no Stop) while recording; Pause (from the
    shade, or from the panel when the shade cannot be read while the chronometer runs); then the notification reads Resume
    and Finish, and Finish in the shade saves. Returns what was read and done; raises when the recording does not end."""
    recording = read_notification_actions(dev)
    paused_via = "notification" if shade_tap(dev, "Pause") else None
    if not paused_via:
        nodes = tracks_bar(dev)
        dev.tap(dev.find("^Pause$", nodes))
        paused_via = "panel"
    paused = wait_actions(dev, lambda a: a == ["Resume", "Finish"])
    finished = shade_tap(dev, "Finish", timeout=10)
    after = wait_actions(dev, lambda a: a is None)
    n, nodes = dev.wait_for("^Record$", 10) if finished else (None, None)
    r = {"recordingActions": recording, "pausedVia": paused_via, "pausedActions": paused, "finishTapped": finished, "afterActions": after}
    if recording != ["Pause"] or paused != ["Resume", "Finish"] or not finished or after is not None:
        raise RuntimeError(f"the notification did not read Pause, then Resume and Finish, or Finish did not end it: {r}")
    if not n:
        tracks_bar(dev)
        n, nodes = dev.wait_for("^Record$", 10)
        if not n:
            raise RuntimeError(f"the recording did not end after the notification's Finish (texts: {dev.texts(nodes)[:20]})")
    return r


def finish_recording(dev, via="panel"):
    """T253: ends the recording as a user does: Pause, then Finish (which saves at once); a build before T253: Stop.
    T272: [via] "notification" does it through the recording notification ([finish_from_notification]).
    Raises when the bar does not come back to Record."""
    if via == "notification":
        return finish_from_notification(dev)
    nodes = tracks_bar(dev)
    if dev.find("^Stop$", nodes):
        dev.tap_text("^Stop$")
    else:
        if dev.find("^Pause$", nodes):
            dev.tap_text("^Pause$")
        dev.tap_text("^Finish$", timeout=10)
    n, nodes = dev.wait_for("^Record$", 10)
    if not n:
        raise RuntimeError(f"the recording did not end: no Record after Finish (texts: {dev.texts(nodes)[:20]})")


def start_recording(dev, allow=True, dialog_timeout=4):
    """Record as a user starts it since T172: Record, then the "Record as" picker's On foot (its first choice; the
    remembered activity is marked, the choice is what counts), then the notification prompt when the app asks (API 33+,
    the first Record of an install; answered with [allow]), then the battery card's "Not now" when it shows (the first
    Record of an install that is not exempt). A build before T172 (the published release `upgrade` and `update` record
    on) starts at Record with no picker (its notification prompt may cover the bar, so neither is a failure here; the
    caller's Stop is the check). Returns the prompt button tapped, or None (T175)."""
    dev.tap_text("^Record$")
    n, nodes = dev.wait_for("^(Record as|Stop|Pause)$", 10)
    if n and dev.find("^Record as$", nodes):
        dev.tap_text("^On foot$")
    asked = answer_dialogs(dev, allow=allow, timeout=dialog_timeout)
    card, _ = dev.wait_for("^Keep recording with the screen off$", 3)  # BatteryExemption.TITLE
    if card:
        dev.tap_text("^Not now$")
    return asked


def record_track(dev, points, interval=1.0, finish_via="panel", out=None, rename=None):
    """Record, feed the fixes, Pause and Finish (T253; Stop before it); returns the points count the panel showed just before.
    T272: [finish_via] "notification" ends it through the notification; what it read goes into [out] (a dict).
    T423: with [rename], halfway through the fixes the recording's name on its panel is tapped and renamed ([rename_recording],
    its findings under `rename` in [out])."""
    lat, lon, *_ = points[0]
    dev.adb("emu", "geo", "fix", str(lon), str(lat), check_ok=False)  # the first fix is already here, not the image's default place
    time.sleep(2)
    nodes = tracks_bar(dev)
    if not dev.find("^Record$", nodes):  # a recording left running: end it first
        finish_recording(dev)
    start_recording(dev, allow=True, dialog_timeout=3)  # the picker, a notification prompt and the battery card, if shown
    if rename:
        half = len(points) // 2
        geo_fixes(dev, points[:half], interval)
        r = rename_recording(dev, rename)
        if out is not None:
            out["rename"] = r
        points = points[half:]
    geo_fixes(dev, points, interval)
    n = dev.find(r"\d+ pts")
    pts = int(PTS.search(n["text"]).group(1)) if n else None
    r = finish_recording(dev, finish_via)
    if out is not None and r:
        out.update(r)
    return pts


def name_bar_field(dev, nodes):
    """T423: the name bar's field: the EditText on the row of its Save (the search box is an EditText too, earlier in the
    tree), or the last EditText on screen."""
    save = dev.find("^Save$", nodes)
    edits = [x for x in nodes if x["cls"] == "android.widget.EditText" and x["bounds"]]
    if save:
        row = [x for x in edits if x["bounds"][1] < save["bounds"][3] and x["bounds"][3] > save["bounds"][1]]
        if row:
            return row[0]
    return edits[-1] if edits else None


def rename_recording(dev, new):
    """T423: the recording panel's name tapped, [new] typed over it (its text selected) and saved, as a user renames a
    recording while it records: the frames `track-naming` (the field with the keyboard up) and `track-renamed` (the panel
    after Save), the points count before and after (the recording goes on: never paused) and the name the panel shows."""
    nodes = tracks_bar(dev)
    before = dev.find(r"\d+ pts", nodes)
    pts0 = int(PTS.search(before["text"]).group(1)) if before else None
    name = next((x for x in nodes if re.match(r"^Track \d{4}-", x["text"] or x["desc"] or "") and x["bounds"]), None)  # the row's clickable node holds it
    if not name:
        return {"ok": False, "error": f"no recording name on the panel (texts: {dev.texts(nodes)[:20]})"}
    old = name["text"] or name["desc"]
    dev.tap(name)
    cancel, nodes = dev.wait_for("^Cancel$", 8)
    field = name_bar_field(dev, nodes)
    if not cancel or not field:
        return {"ok": False, "old": old, "error": f"no name field after tapping the name (texts: {dev.texts(nodes)[:20]})"}
    type_text(dev, new.replace(" ", "%s"))
    keyboard = "mInputShown=true" in dev.shell("dumpsys", "input_method", check_ok=False)
    nodes = dev.nodes()
    save = dev.find("^Save$", nodes)
    field = name_bar_field(dev, nodes)
    png = dev.screencap("track-naming")[0]
    out = {"old": old, "field": field and field["text"], "fieldBounds": field and field["bounds"],
           "saveBounds": save and save["bounds"], "keyboardUp": keyboard, "namingPng": png}
    if not save:
        return {"ok": False, **out, "error": f"no Save beside the name field (texts: {dev.texts(nodes)[:20]})"}
    dev.tap(save)
    hide_keyboard(dev)
    shown, nodes = dev.wait_for("^" + re.escape(new) + "$", 8)
    after = dev.find(r"\d+ pts", nodes)
    out["pts"] = [pts0, int(PTS.search(after["text"]).group(1)) if after else None]
    out["renamedPng"] = dev.screencap("track-renamed")[0]
    out["paused"] = bool(dev.find("^Resume$", nodes))
    ok = bool(shown) and not out["paused"] and out["field"] == new
    return {"ok": ok, **out, **({} if ok else {"error": f"the panel does not read {new!r} after Save, or the recording paused"})}


def parse_track_rows(texts):
    """(name, line) of every track row among [texts]: the line is the date and distance since T219, "12 pts" before; T262:
    the name and the line are two texts, the line led by the activity ("On foot · Nov 3 · 312 ft")."""
    rows = []
    for i, t in enumerate(texts):
        m = re.match(r"^\W*(Track [^\n]+)\n([^\n]+)", t)
        if m:
            rows.append((m.group(1).strip(), m.group(2).strip()))
            continue
        m = re.match(r"^(Track [^\n·]+)$", t)
        if m and i + 1 < len(texts) and " · " in texts[i + 1]:
            rows.append((m.group(1).strip(), texts[i + 1].strip()))
    return rows


def track_states(texts):
    """T262: the eye's words of the list's rows, in order ("Shown", "Hidden")."""
    return [t for t in texts if t in ("Shown", "Hidden")]


def track_rows(dev):
    """(name, line) of every track in the list."""
    return parse_track_rows(dev.texts(tracks_list(dev)))


def same_first_track(before, after):
    """Whether two lists of [track_rows] start with the same track: by name, and by its line when both builds print the
    same kind of line (a build before T219 prints points, one after it the date and distance)."""
    if not before or not after or before[0][0] != after[0][0]:
        return False
    a, b = before[0][1], after[0][1]
    # T262: the list's line leads with the activity, the sheet's had the date first: the shorter line ends the longer.
    return a == b or a.endswith(" · " + b) or b.endswith(" · " + a) or ("pts" in a) != ("pts" in b)


def tap_save_route(dev, name=None, out=None):
    """The route card's way to keep the route: "Keep" before T217 (when "Save" was a file), "Save" since. T423: Save opens a
    name field filled with the automatic name ("A to B"); the step waits for it, types [name] over it when given (the
    field's text is selected, so typing replaces it), screenshots the field (`namingPng`, with the keyboard up) and taps the
    field's Save. What the field held goes into [out] (`field`, `typed`). A build before T423 keeps the route at the first
    Save (`field` None)."""
    nodes = dev.nodes()
    n = dev.find("^Keep$", nodes) or dev.find("^Save$", nodes)
    if not n:
        raise RuntimeError(f"no Save or Keep on the route card (texts: {dev.texts(nodes)[:25]})")
    dev.tap(n)
    out = out if out is not None else {}
    out["field"] = None
    deadline = time.time() + 20
    field = None
    while time.time() < deadline:
        nodes = dev.nodes()
        if dev.find("^Done$", nodes):
            return out  # a build before T423: kept at once, its editor open
        label = dev.find("^Route name$", nodes)
        field = name_bar_field(dev, nodes) if label else None
        if field and field["text"] and field["text"] != "Naming\u2026":
            break
        time.sleep(1)
    if not field:
        raise RuntimeError(f"no name field after the route card's Save (texts: {dev.texts(nodes)[:25]})")
    out["field"] = field["text"]
    if name:
        type_text(dev, name.replace(" ", "%s"))
        out["typed"] = name
        nodes = dev.nodes()
        typed = (name_bar_field(dev, nodes) or {}).get("text")
        out["fieldAfterTyping"] = typed
    out["namingPng"] = dev.screencap("route-naming" + ("-typed" if name else ""))[0]
    out["keyboardUp"] = "mInputShown=true" in dev.shell("dumpsys", "input_method", check_ok=False)
    nodes = dev.nodes()
    save = dev.find("^Save$", nodes)
    if not save:
        raise RuntimeError(f"no Save beside the name field (texts: {dev.texts(nodes)[:25]})")
    dev.tap(save)
    return out


def is_save_button(node):
    """The system's save dialog's button (the documents app's, never the app's own Save)."""
    return "documentsui" in (node.get("pkg") or "") and (node.get("text") or "").strip().lower() == "save" and bool(node.get("bounds"))


def save_dialog(dev, name, folder="/sdcard/Download"):
    """T219: after Export GPX: the system's save dialog in a screenshot, its Save tapped, the app's sentence read, and the
    file in the folder the dialog opened on listed with `adb shell ls` (a dialog that remembers another folder fails here)."""
    deadline = time.time() + 20
    button = None
    while time.time() < deadline and not button:
        nodes = dev.nodes()
        button = next((n for n in nodes if is_save_button(n)), None)
        if not button:
            time.sleep(1)
    if not button:
        return {"ok": False, "error": "no save dialog after Export GPX", "texts": dev.texts()[:25]}
    png = dev.screencap(f"{name}-save-dialog")[0]
    file_name = next((n["text"] for n in nodes if n["cls"].endswith("EditText") and n["text"]), None)
    before = set(dev.shell("ls", folder, check_ok=False).splitlines())
    dev.tap(button)
    line, nodes = dev.wait_for(SAVED_GPX, 15)
    listing = [t.strip() for t in dev.shell("ls", folder, check_ok=False).splitlines() if t.strip()]
    new = [t for t in listing if t not in before and t.endswith(".gpx")]
    ok = bool(line) and bool(new)
    return {"ok": ok, "dialogPng": png, "fileOffered": file_name, "line": line and line["text"], "folder": folder, "newFiles": new,
            **({} if ok else {"error": f"after the dialog's Save: line {bool(line)}, new files {new}", "texts": dev.texts(nodes)[:25]})}


def export_route_card(dev):
    """T219: the route card's overflow, Export GPX, the save dialog. The card stays."""
    card_more(dev)  # T479: the overflow is in the compact card's rest
    dev.tap_text("^More actions$", timeout=10)
    dev.tap_text("^Export GPX$", timeout=10)
    return save_dialog(dev, "route-card")


ROUTE_LINE = (0xe6, 0x61, 0x01)  # routing/RouteOverlay.kt COLOR: the planned route
TRIP_LINE = (0x7b, 0x32, 0x94)  # trips/TripOverlay.kt COLOR: a kept route open in the editor (the Routes chip has it too)


def color_pixels(r, rgb, tol=30, top=0.22, bottom=0.72):
    """Pixels (on a 2 px grid, so about a quarter of them) within tol of rgb in the band of the screen between the
    chips (top) and the cards (bottom)."""
    n = 0
    d = r.data
    for y in range(int(r.h * top), int(r.h * bottom), 2):
        row = y * r.w * 3
        for x in range(0, r.w, 2):
            i = row + x * 3
            if abs(d[i] - rgb[0]) <= tol and abs(d[i + 1] - rgb[1]) <= tol and abs(d[i + 2] - rgb[2]) <= tol:
                n += 1
    return n


def line_frame(dev, name, rgb, timeout=20, min_px=150):
    """T105: the screen once the line of colour rgb is drawn (at least min_px samples) and two frames agree, saved
    as a PNG; returns (png, samples). The features part's route screenshot used to be taken after Keep and Done,
    when the planned line is gone by design (Keep clears it, Done closes the trip's)."""
    deadline = time.time() + timeout
    prev = None
    while True:
        _, r = dev.frame()
        n = color_pixels(r, rgb)
        if (n >= min_px and prev is not None and check.changed_share(prev, r) < 0.002) or time.time() > deadline:
            return dev.save(name, r), n
        prev = r
        time.sleep(0.5)


def plan_and_keep(dev, a=PARADISE, b=PANORAMA, z=13, shots=None, export=False, name=None):
    """Long-press start and end on the map, read the route card, tap Save (Keep before T217); returns the card's numbers
    line. With [shots] (a dict), also screenshots the route card with its line (`routePng`, `routeLinePx`) and the kept
    trip in its editor (`tripPng`, `tripLinePx`) before Done; T219: with [export], first the card's Export GPX through the
    system's save dialog (its result in `shots["export"]`)."""
    c = ((a[0] + b[0]) / 2, (a[1] + b[1]) / 2)  # centred between the two, away from the chips and the card
    open_map(dev, *c, z)
    time.sleep(5)  # the link's camera move ends before the presses
    w, h, d = screen(dev)
    long_press(dev, *to_screen(*a, *c, z, w, h, d))
    # T91: a long-press opens a card (Waypoint here, Route from here, Cancel); the end press goes to the route.
    # Builds before T91 (the upgrade part's previous release) set the start at once: wait for whichever shows.
    first, _ = dev.wait_for("^(Route from here|Long-press the end point)$", 15)
    if first and first["text"] == "Route from here":
        dev.tap(first)
        dev.wait_for("^Long-press the end point$", 10)
    end = to_screen(*b, *c, z, w, h, d)
    long_press(dev, *end)
    card, nodes = dev.wait_for(CARD, 20)
    if not card and (dev.find("^Long-press the end point$", nodes) or dismiss_foreign(dev)):
        # The press went to a dialog that came up meanwhile (or was too short under load): once more.
        dismiss_foreign(dev)
        long_press(dev, *end)
        card, nodes = dev.wait_for(CARD, 60)
    if not card:
        raise RuntimeError(f"no route card after two long-presses (texts: {dev.texts(nodes)[:25]})")
    line = card["text"]
    if card_more(dev):  # T479: the card opens compact; the trails' line is in the rest
        nodes = dev.nodes()
    via = next((t for t in dev.texts(nodes) if t.startswith("via ")), None)
    if shots is not None:
        shots["routePng"], shots["routeLinePx"] = line_frame(dev, "route-card", ROUTE_LINE)
    if export and shots is not None:
        shots["export"] = export_route_card(dev)
    naming = tap_save_route(dev, name)  # T423: the name field, typed over with [name] when given
    if shots is not None:
        shots["naming"] = naming
    hide_keyboard(dev)
    done, _ = dev.wait_for("^Done$", 8)  # Save opens the kept route's editor
    if shots is not None and done:
        shots["tripPng"], shots["tripLinePx"] = line_frame(dev, "route-kept", TRIP_LINE)
    if done:
        dev.tap(done)
        time.sleep(1)
    return line, via


# T243: the long-press card's first line, its coordinates ("46.80241, -121.72892"); its nodes run from it to Cancel.
# T388: or in the Coordinate format setting's form (the app's CoordinateFormat.line: a no-break space inside each part):
# "46.80241° N, 121.72892° W", "46° 48.145' N, 121° 43.735' W", "46° 48' 08.7\" N, 121° 43' 44.1\" W", "10T 596991 5183990".
_CS = r"[ \xa0]"
CARD_COORDS = ("^(?:" + "|".join([
    r"-?\d+\.\d{5}, -?\d+\.\d{5}",  # before T388
    rf"\d+\.\d{{5}}°{_CS}[NS], \d+\.\d{{5}}°{_CS}[EW]",
    rf"\d+°{_CS}\d{{2}}\.\d{{3}}'{_CS}[NS], \d+°{_CS}\d{{2}}\.\d{{3}}'{_CS}[EW]",
    rf"\d+°{_CS}\d{{2}}'{_CS}\d{{2}}\.\d\"{_CS}[NS], \d+°{_CS}\d{{2}}'{_CS}\d{{2}}\.\d\"{_CS}[EW]",
    rf"\d{{1,2}}[C-X]{_CS}\d+ \d+",
]) + ")$")


def card_intruders(nodes):
    """T243: the long-press card's action nodes ({label: bounds}) and the nodes of other elements inside the card
    ([text or description, bounds] each): a node of the app outside the card's run in the dump (its coordinate line to
    the first Cancel after it) whose bounds share a whole pixel each way with the card's and do not hold all of it (the
    window, the map). On 478deae5 the strip's and the scale bar's semantics nodes lay there, drawn elsewhere, and cut the
    card's Route to here node to a sliver above its text, where a tap at the node's centre did nothing."""
    first = next((i for i, n in enumerate(nodes) if re.match(CARD_COORDS, n["text"] or "")), None)
    last = next((i for i in range(first, len(nodes)) if nodes[i]["text"] == "Cancel"), None) if first is not None else None
    if last is None:
        return {}, []
    card = [n for n in nodes[first:last + 1] if n["bounds"]]
    box = [min(n["bounds"][0] for n in card), min(n["bounds"][1] for n in card), max(n["bounds"][2] for n in card), max(n["bounds"][3] for n in card)]
    actions = {n["text"]: n["bounds"] for n in card if n["clickable"] and n["text"] and not re.match(CARD_COORDS, n["text"])}
    intruders = []
    for i, n in enumerate(nodes):
        b = n["bounds"]
        if first <= i <= last or not b or n["pkg"] != PACKAGE:
            continue
        if b[0] <= box[0] and b[1] <= box[1] and b[2] >= box[2] and b[3] >= box[3]:
            continue  # holds the whole card: the window, the map
        if min(b[2], box[2]) - max(b[0], box[0]) >= 1 and min(b[3], box[3]) - max(b[1], box[1]) >= 1:
            intruders.append([n["text"] or n["desc"] or n["cls"], b])
    return actions, intruders


def route_to_here(dev, a=PARADISE, b=PANORAMA, z=13):
    """T114: the GPS fix at a (`adb emu geo fix`), one long-press at b, one tap on Route to here; returns the route
    card's texts (numbers line, From, To), the route line's samples and the screenshot, then taps Clear. T243: the tap
    is at the centre of the Route to here node, as TalkBack activates it; the card's action nodes are reported
    (`actions`) and another element's node inside the card fails the step (`intruders`, card_intruders)."""
    dev.adb("emu", "geo", "fix", str(a[1]), str(a[0]), check_ok=False)  # a fresh fix: one older than 2 min would show its age on From
    c = ((a[0] + b[0]) / 2, (a[1] + b[1]) / 2)
    open_map(dev, *c, z)
    time.sleep(5)
    w, h, d = screen(dev)
    long_press(dev, *to_screen(*b, *c, z, w, h, d))
    to, nodes = dev.wait_for("^Route to here$", 10)
    if not to:
        return {"ok": False, "error": "no Route to here on the long-press card", "texts": dev.texts(nodes)[:20]}
    time.sleep(1)  # T243: the card settled (its sun line comes a moment later and raises it)
    nodes = dev.nodes()
    to = dev.find("^Route to here$", nodes) or to
    actions, intruders = card_intruders(nodes)
    tap_at = [(to["bounds"][0] + to["bounds"][2]) // 2, (to["bounds"][1] + to["bounds"][3]) // 2]
    dev.tap(to)
    card, nodes = dev.wait_for(CARD, 60)
    if card and card_more(dev):  # T479: From and To are in the compact card's rest
        nodes = dev.nodes()
    texts = dev.texts(nodes)
    frm = next((t for t in texts if t.startswith("From: ")), None)
    dest = next((t for t in texts if t.startswith("To: ")), None)
    png, px = line_frame(dev, "route-to", ROUTE_LINE)
    ok = bool(card) and frm == "From: Your location" and px >= 150 and not intruders
    if dev.find("^Clear$"):
        dev.tap_text("^Clear$")
    return {"ok": ok, "card": card and card["text"], "from": frm, "to": dest, "routeLinePx": px, "png": png,
            "tapAt": tap_at, "actions": actions, "intruders": intruders,
            **({} if ok else {"error": f"route to here (tapped at its node's centre {tap_at}): card {bool(card)}, {frm!r}, line {px} samples"
                              + (f"; another element's node inside the long-press card: {intruders}" if intruders else "")})}


# T262: a route row of the Tracks and routes screen: "Hike route · Nov 10 · 1.8 mi · up 1318 ft · 1:15".
ROUTE_ROW = r"^[A-Z][\w ()]* route · [^·]+ · (?=[\d.,]+ (mi|km|ft|m) · )"


# T278: a route row's first word is the trip's kind as its chip names it ("Walk route", "Hike route"); the Trip details row's
# title on the route card. The kinds a kept trip's row can name.
ROUTE_ROW_WORD = r"^(Walk|Hike|Bike|Drive|Line) route · "
TRIP_DETAILS = r"^[▸▾] Trip details(  |$)"  # the summary follows the title in one text when folded


def route_row_words(texts):
    """T278: the word each route row of the Tracks and routes screen starts with ("Walk", "Hike", ...), in order."""
    return [m.group(1) for m in (re.match(ROUTE_ROW_WORD, t) for t in texts) if m]
# end T278


def route_rows(texts):
    """The Routes list's rows among [texts]: (their numbers lines, the name above each). T262: a row of the Tracks and
    routes screen gives its numbers after the mode and date."""
    rows, names = [], []
    for i, t in enumerate(texts):
        m = re.match(ROUTE_ROW, t)
        if re.match(CARD, t) or m:
            rows.append(t[m.end():] if m else t)
            names.append(texts[i - 1] if i else None)
    return rows, names


def routes_list(dev, names=None):
    """Opens the Routes list (T262: the Tracks and routes screen on its Routes filter); returns the rows' numbers lines and the screenshot, and closes it. The rows' names go in
    the list [names] when one is passed."""
    dev.tap_text("^Routes$")
    head, nodes = dev.wait_for(r"^(No routes yet\.|No saved routes yet\.)|" + CARD + "|" + ROUTE_ROW, 10)
    rows, found = route_rows(dev.texts(nodes))
    if names is not None:
        names.extend(found)
    png = dev.screencap("routes-list")[0]
    n = dev.find("^Close$", nodes)
    if n:
        dev.tap(n)
    return rows, png


def find_edit_below(dev, heading, nodes=None):
    nodes = nodes if nodes is not None else dev.nodes()
    h = dev.find(heading, nodes)
    edits = [n for n in nodes if n["cls"] == "android.widget.EditText" and n["bounds"]]
    below = [n for n in edits if h and n["bounds"][1] >= h["bounds"][3]]
    return below[0] if below else None


SETTINGS_GROUPS = ["Data and storage", "Map options", "Units and display", "Navigation and tracking", "Sync and sharing", "About and advanced"]


def open_settings(dev, group="Data and storage", anchor="^Sources$"):
    """T103: Settings opens on its list of groups (the first-run card's Settings opens Data and storage itself): tap the
    group, scrolling the list when large text pushed it below the fold, until its page shows `anchor`."""
    dev.tap_text("^Settings$")
    n, nodes = dev.wait_for(f"{anchor}|^{group}$", 10)
    for _ in range(4):
        if dev.find(anchor, nodes):
            return nodes
        g = dev.find(f"^{group}$", nodes)
        back = dev.find("^‹ Settings$", nodes)  # on another group's page: back to the list
        if g or back:
            dev.tap(g or back)
        else:
            w, h, _d = screen(dev)
            dev.shell("input", "swipe", str(w // 2), str(h * 4 // 5), str(w // 2), str(h // 2), "500")
            time.sleep(1)
        n, nodes = dev.wait_for(anchor, 5)
    raise RuntimeError(f"Settings > {group} has no {anchor} (texts: {dev.texts(nodes)[:25]})")


def top_close(nodes):
    """The Close of the sheet on top: the last in the tree, the one drawn last (T219: the Tracks sheet keeps its Close under the
    Sync status sheet and the Share screen, where a tap on it lands on them and closes nothing)."""
    closes = [n for n in nodes if n.get("text") == "Close" and n.get("bounds")]
    return closes[-1] if closes else None


def close_sheet(dev):
    n = top_close(dev.nodes())
    if n:
        dev.tap(n)


def set_server(dev, url):
    """Settings > Sources: type the server, Save; returns the result line ("Connected: N maps on ...", "N packs" before T237, or the error)."""
    nodes = open_settings(dev)
    edit = find_edit_below(dev, "^Sources$", nodes)
    if not edit:
        raise RuntimeError("no server field in Settings > Sources")
    dev.tap(edit)
    dev.shell("input", "keyevent", "KEYCODE_MOVE_END")
    for _ in range(4):  # clear what is there (40 characters a press)
        dev.shell("input", "keyevent", *(["KEYCODE_DEL"] * 40))
    type_text(dev, url)
    dev.tap_text("^Save$")
    n, nodes = dev.wait_for(r"^(Connected: \d+ (packs?|maps?) on|Test failed|.*(refused|not allowed|failed).*)", 60)
    line = n["text"] if n else None
    close_sheet(dev)
    return line


def set_units(dev, label="Metres"):
    open_settings(dev, "Units and display", "^Units$")
    dev.tap_text(f"^{label}$")
    time.sleep(1)
    close_sheet(dev)


def clear_search(dev):
    """The search box's x (left of the Settings chip, in its row): clears the query, the results and the marker."""
    s = dev.find("^Settings$")
    nodes = dev.nodes()
    for n in nodes:
        if (n["text"] or n["desc"]) == "×" and s and n["bounds"][2] <= s["bounds"][0] and n["bounds"][1] < s["bounds"][3]:
            dev.tap(n)
            time.sleep(1)
            hide_keyboard(dev)
            return True
    hide_keyboard(dev)
    return False


def hide_keyboard(dev):
    """Back closes the soft keyboard when it is up (it would take the long-presses meant for the map)."""
    if "mInputShown=true" in dev.shell("dumpsys", "input_method", check_ok=False):
        dev.shell("input", "keyevent", "KEYCODE_BACK")
        time.sleep(1)


def search_box(dev):
    """The search field: Compose draws its hint without an accessibility node, so tap left of the Settings chip."""
    s = dev.find("^Settings$")
    if not s:
        raise RuntimeError("no Settings chip on the map")
    x0, y0, x1, y1 = s["bounds"]
    return x0 // 2, (y0 + y1) // 2


def alive_and_clean(dev):
    crashes = crash_lines(dev)
    pid = app_pid(dev)
    why = crash_reason(crashes)
    return {"ok": bool(pid) and not crashes, "pid": pid, "crashLines": len(crashes), **({"crash": why} if crashes else {}),
            **({"error": "the app is not running"} if not pid else {"error": f"the app crashed: {why}"} if crashes else {})}


def known(args, key):
    return key in (args.known or "").split(",")


# --- features: a drive under each value of Plan drives for (T288) -------------------------------------------------

# T282 and T285: the Settings row (Navigation and tracking, the last row), its values in the order the row shows them with
# the line under the title each one sets (settings/SettingsPages.kt DRIVE_PREFERENCE_CHOICES), and the help pop-up's start.
DRIVE_ROW = "^Plan drives for$"
DRIVE_PREFS = [("time", "Least time", "The quickest drive, counting the seconds turns cost."),
               ("fuel", "Least fuel", "Favours steady roads and fewer climbs and turns."),
               ("quick", "Quicker planning", "Least time without counting turns.")]
DRIVE_HELP = "^How the phone plans a drive"
DRIVE_CARD_LINE = "^Based on typical driving speeds"  # routing/PaceSettings.kt: the second line of a drive's card
# T285: the card's fuel line ("about 33 % less fuel than the least-time route, under a minute longer") or the server's case.
FUEL_LINE = r"less fuel than the least-time route|^Planned for least time"
FUEL_WAIT_S = 90  # the least-time plan behind the line runs in the background with no working line (T285)
# Public drives (docs/reference/devtool-commands.md, the `route` line): on `montblanc` least fuel takes the valley road and the
# card's fuel line shows (T285: 33 %); on `rainier` the three values take one road and the line stays hidden.
DRIVES = {"montblanc": {"name": "Les Houches to Chamonix", "from": (45.8905, 6.8000), "to": (45.9180, 6.8650)},
          "rainier": {"name": "Paradise to Longmire", "from": (46.7864, -121.7366), "to": (46.7500, -121.8120)}}
EXTENDED_ROW = "^Extended readout$"


DRIVE_BAND = (0.25, 0.52)  # T441: the share of the screen's height both ends of a drive lie in (drive_view)


def drive_view(a, b, w, h, density, share=0.7, band=DRIVE_BAND):
    """T441: the map centre and the zoom (to a tenth, at most 14) that put a and b inside `share` of the screen's width
    and inside the band of its height `band` gives, their midpoint at the band's middle. While the second end is awaited
    the "Route: start set" card covers the lower part and the readout bar sits just above it (y 1352 to 1478 of 2400 on
    a 1080x2400 emulator), and a long-press on the bar opens the figures full screen instead of setting the end. Before,
    the midpoint was centred on the screen (fit_zoom): Paradise to Longmire's end fell on the bar at y 1450, the v0.1.53
    draft sweep's red, the first run of the rainier drive. The band's top clears the search field and the chips."""
    def merc(la, lo):
        s = math.sin(math.radians(la))
        return (lo + 180) / 360, 0.5 - math.log((1 + s) / (1 - s)) / (4 * math.pi)
    (x0, y0), (x1, y1) = merc(*a), merc(*b)
    dx, dy = max(abs(x1 - x0), 1e-9), max(abs(y1 - y0), 1e-9)
    top, bottom = band
    z = min(math.log2(share * w / (dx * 512 * density)), math.log2(share * (bottom - top) * h / (dy * 512 * density)), 14.0)
    z = math.floor(z * 10) / 10
    world = 512 * 2 ** z * density
    yc = (y0 + y1) / 2 + (0.5 - (top + bottom) / 2) * h / world  # the centre lies that many px below the midpoint
    return (math.degrees(math.atan(math.sinh(math.pi * (1 - 2 * yc)))), (a[1] + b[1]) / 2), z


def drive_pack(args):
    """('montblanc', dem, osm) when the drive's vector pack exists, else ('rainier', None, None): the Rainier pack is the
    one the part already pushed."""
    osm = args.drive_osm
    if osm and os.path.isfile(osm):
        dem = args.drive_dem if args.drive_dem and os.path.isfile(args.drive_dem) else None
        return "montblanc", dem, osm
    return "rainier", None, None


def push_packs_only(dev, name, dem, osm):
    """The pair into the app's packs folder under `name` (glyphs and sprites are there from the part's own push)."""
    for src, dst in ((dem, f"{name}-dem.pmtiles"), (osm, f"{name}-outdoors.pmtiles")):
        if src:
            dev.adb("push", src, f"{EXTERNAL}/packs/{dst}", timeout=600)
    dev.shell(f"chmod a+rw {EXTERNAL}/packs/*", check_ok=False)


def scroll_to(dev, pattern, below=None, swipes=30, full_px=0):
    """Swipes the open settings page up until `pattern` and, when given, `below` (a choice under it) are wholly on screen:
    a node the sheet's edge cuts is dumped with its bounds cut, so `below` must be as tall as the tallest help icon on
    screen (a 48 dp target like the choices) or `full_px`."""
    w, h, _d = screen(dev)
    nodes = dev.nodes()
    for _ in range(swipes):
        n = dev.find(pattern, nodes)
        last = dev.find(below, nodes) if below else n
        icons = [x["bounds"][3] - x["bounds"][1] for x in nodes if x["bounds"] and (x["desc"] or "").startswith("Help: ")]
        tall = full_px or max(icons, default=0)
        if n and last and last["bounds"][3] - last["bounds"][1] >= tall - 4 and n["bounds"][1] >= h * 0.25:
            return n, nodes
        if n and n["bounds"][1] < h * 0.25:  # past it: one short swipe back
            dev.shell("input", "swipe", str(w // 2), str(h * 6 // 10), str(w // 2), str(h * 8 // 10), "400")
        else:
            dev.shell("input", "swipe", str(w // 2), str(h * 5 // 6), str(w // 2), str(h * 5 // 12), "400")
        time.sleep(0.8)
        nodes = dev.nodes()
    raise RuntimeError(f"{pattern} not reached on the settings page (texts: {dev.texts(nodes)[:25]})")


def drive_row(dev):
    """Settings > Navigation and tracking, scrolled to Plan drives for with its three values on screen."""
    open_settings(dev, "Navigation and tracking", "^Route snap$|" + DRIVE_ROW)
    return scroll_to(dev, DRIVE_ROW, "^" + DRIVE_PREFS[-1][1] + "$")


def filled(raster, node):
    """Whether a choice is drawn filled (the selected value: dark brown with light text; the others pale): the mean
    luminance of a strip inside the node's left edge, clear of its text."""
    x0, y0, x1, y1 = node["bounds"]
    ys = range(y0 + (y1 - y0) // 3, y0 + 2 * (y1 - y0) // 3)
    xs = range(x0 + 12, min(x1, x0 + 22))
    lum = [0.3 * raster.data[(y * raster.w + x) * 3] + 0.59 * raster.data[(y * raster.w + x) * 3 + 1] + 0.11 * raster.data[(y * raster.w + x) * 3 + 2]
           for y in ys for x in xs]
    return bool(lum) and sum(lum) / len(lum) < 128


def chosen(raster, nodes, labels):
    """{label: filled} for the choices of one row."""
    out = {}
    for label in labels:
        n = next((x for x in nodes if x["text"] == label and x["clickable"] and x["bounds"]), None)
        out[label] = filled(raster, n) if n else None
    return out


def extended_row(dev, nodes):
    """Wave 33's note: the Extended readout row's choices as drawn ({On, Off, Pressure: filled}) when it is on screen
    above Plan drives for (the row just above it); "Off" and "Pressure" are two choices of one row that may show filled
    together (the extended entries off, the pressure entry shown)."""
    head = dev.find(EXTENDED_ROW, nodes)
    if not head:
        return None
    _, r = dev.frame()
    row = [n for n in nodes if n["clickable"] and n["bounds"] and n["text"] in ("On", "Off", "Pressure")
           and head["bounds"][1] < n["bounds"][1] < head["bounds"][1] + 400]
    return chosen(r, row, ("On", "Off", "Pressure"))


def set_drive_pref(dev, key, label, line):
    """Taps the value on the row, reads the line under the title it sets and saves the row; closes the sheet."""
    n, nodes = drive_row(dev)
    dev.tap(dev.find(f"^{label}$", nodes))
    seen, nodes = dev.wait_for("^" + re.escape(line), 8)
    # A longer line (Least fuel's wraps to two) pushes the values down under the sheet's edge, and the dump still gives
    # their old bounds: one swipe up (the row is the page's last, so the page stops at its end), then read again.
    w, h, _d = screen(dev)
    dev.shell("input", "swipe", str(w // 2), str(h * 5 // 6), str(w // 2), str(h * 5 // 12), "400")
    time.sleep(1.0)
    nodes = dev.nodes()
    _, r = dev.frame()
    on = chosen(r, nodes, [p[1] for p in DRIVE_PREFS])
    png = dev.save(f"drive-row-{key}", r)
    close_sheet(dev)
    return {"line": seen and seen["text"], "filled": on, "png": png,
            **({} if seen and on.get(label) else {"error": f"{label}: the row's line {seen and seen['text']!r}, filled {on}"})}


def clear_route(dev):
    n = dev.find("^Clear$")  # T517: Clear is on the compact card and the expanded one alike
    if n:
        dev.tap(n)
        time.sleep(1)


def plan_drive(dev, key, a, b, first=False, fuel_wait=0):
    """The two ends placed by long-presses (Route from here between them), then the Drive chip: the preference is read
    when a plan starts (RoutePlanner), so every value gets a plan of its own. Returns the card's headline, its second
    line, the fuel line (waited for up to `fuel_wait` s) and the frame with the route's line."""
    clear_route(dev)
    w, h, d = screen(dev)
    c, z = drive_view(a, b, w, h, d)  # T441: both ends above the readout bar, which rises over the start-set card
    open_map(dev, *c, z, cold=first)  # the first plan after the push: a cold start loads the new pack
    time.sleep(10 if first else 5)
    t0 = time.time()
    long_press(dev, *to_screen(*a, *c, z, w, h, d))
    start, nodes = dev.wait_for("^Route from here$", 15)
    if not start:
        raise RuntimeError(f"no Route from here after the long-press (texts: {dev.texts(nodes)[:20]})")
    dev.tap(start)
    dev.wait_for("^Long-press the end point$", 10)
    long_press(dev, *to_screen(*b, *c, z, w, h, d))
    # The first plan on a new pack builds the phone's routing graph (1 to 2 minutes cold).
    card, nodes = dev.wait_for(CARD + "|^No route$", 240)
    if not card or card["text"] == "No route":
        raise RuntimeError(f"no route card for the two ends (texts: {dev.texts(nodes)[:25]})")
    t1 = time.time()
    dev.tap_text("^Drive$", timeout=10)
    card_more(dev)  # T479: the basis and fuel lines are in the compact card's rest (it stays open through the re-plan)
    line, nodes = dev.wait_for(DRIVE_CARD_LINE, 240)
    if not line:
        raise RuntimeError(f"no drive card after the Drive chip (texts: {dev.texts(nodes)[:25]})")
    planned = round(time.time() - t1, 1)
    fuel = dev.find(FUEL_LINE, nodes)
    waited = 0.0
    if not fuel and fuel_wait:
        t2 = time.time()
        fuel, nodes = dev.wait_for(FUEL_LINE, fuel_wait)
        waited = round(time.time() - t2, 1)
    head = dev.find(CARD, nodes)
    png, px = line_frame(dev, f"drive-{key}", ROUTE_LINE)
    return {"card": head and head["text"], "second": line["text"], "fuelLine": fuel["text"] if fuel else "absent",
            "zoom": z, "endsS": round(t1 - t0, 1), "driveS": planned, **({"fuelWaitS": waited} if fuel_wait else {}),
            "routeLinePx": px, "png": png}


def drive_value(dev, nodes):
    """T300: the key of the value Plan drives for shows filled on the open row (the one chosen) and {label: filled}; the
    key is None when the frame shows none or more than one filled."""
    _, r = dev.frame()
    on = chosen(r, nodes, [p[1] for p in DRIVE_PREFS])
    keys = [k for k, label, _line in DRIVE_PREFS if on.get(label)]
    return (keys[0] if len(keys) == 1 else None), on


def pack_files(dev):
    """T300: the file names in the app's packs folder (`adb shell ls`; a release build has no run-as)."""
    out = dev.shell("ls", f"{EXTERNAL}/packs", check_ok=False)
    return sorted(x.strip() for x in out.split() if x.strip().endswith(".pmtiles"))


def pack_list(dev, name):
    """T300: Offline maps (the one list) opened by its chip and captured; whether any row names `name`; closed again."""
    dev.tap_text(PACKS_CHIP, timeout=10)
    time.sleep(2)
    nodes = dev.nodes()
    png = dev.screencap("drive-restored-packs")[0]
    texts = [t for t in dev.texts(nodes) if t.strip()]
    close_sheet(dev)
    return {"rows": texts[:30], "names": any(re.search(name, t, re.I) for t in texts), "png": png}


def restore_drive(dev, pack, before, pushed):
    """T300: puts back what the drive step changed, on success and on failure alike: the pack files the step pushed itself
    are removed (`pushed`; a pack that was there before is left), the app cold-started (whatever the step left open is
    gone, and the app reads its packs folder at start), and Plan drives for set back to `before` (the key the row showed
    before the step; nothing is set when it could not be read); then the row opened again and Offline maps, each
    captured and read back: the row filled at `before`, no row naming the pack. Each part is tried whatever the one
    before it did; what failed is in `errors`."""
    out = {"value": before, "removed": [], "errors": []}

    def attempt(what, fn):
        try:
            return fn()
        except Exception as e:  # reported, never raised: the step's report says what was not put back
            out["errors"].append(f"{what}: {type(e).__name__}: {e}")
            return None

    if pushed:
        for f in pushed:
            attempt(f"remove {f}", lambda f=f: dev.shell("rm", "-f", f"{EXTERNAL}/packs/{f}"))
        left = attempt("list the packs", lambda: pack_files(dev))
        out["packFiles"] = left
        out["removed"] = [f for f in pushed if left is not None and f not in left]
        if len(out["removed"]) < len(pushed):
            out["errors"].append(f"pack files not removed: {sorted(set(pushed) - set(out['removed']))}")
    # A cold start whatever the step left open (a card, a sheet, a pop-up); the app reads its packs folder at start.
    attempt("cold start", lambda: (open_map(dev, *PARADISE, 13, cold=True), time.sleep(8)))
    if before:
        label, line = next((lab, ln) for k, lab, ln in DRIVE_PREFS if k == before)
        row = attempt("set the row back", lambda: set_drive_pref(dev, "restore", label, line))
        if row and row.get("error"):
            out["errors"].append(row["error"])
    else:
        out["errors"].append("the row's value before the step was not read: nothing set back")
    if before:
        def read_row():
            _n, nodes = drive_row(dev)
            key, on = drive_value(dev, nodes)
            out["rowAfter"], out["rowFilled"] = key, on
            out["rowPng"] = dev.screencap("drive-restored-row")[0]
            close_sheet(dev)
            if key != before:
                out["errors"].append(f"the row reads {key!r} after the restore, not {before!r} ({on})")
        attempt("read the row", read_row)
    if pushed:
        def read_list():
            lst = pack_list(dev, pack)
            out["packList"], out["packListPng"] = lst["rows"], lst["png"]
            if lst["names"]:
                out["errors"].append(f"Offline maps still lists {pack}")
        attempt("read Offline maps", read_list)
    out["ok"] = not out["errors"]
    return out


def drive_step(dev, args):
    """T288: the sweep opens wave 33's row, help and card line by taps: Settings > Navigation and tracking, the row Plan
    drives for (a frame that also holds the Extended readout row above it) and its help pop-up; then one drive planned
    under each value with the route card captured each time, on the `montblanc` pack (Les Houches to Chamonix, where
    least fuel takes another road and the card's fuel line shows) when --drive-osm exists, else the `rainier` drive
    Paradise to Longmire with `fuelLine: absent` and no failure for that. A missing fuel line is reported, never failed:
    a wave may mean to change the route (the route sheet's rule). T300: the row's value before the step and the pack files
    the step pushed itself are put back in a `finally` (restore_drive), so the steps and parts after it find the phone as
    it was; the report's `restored` says what was set back and removed, and a restore that did not hold fails the step."""
    t0 = time.time()
    pack, dem, osm = drive_pack(args)
    drive = DRIVES[pack]
    out = {"pack": pack, "drive": drive["name"], "frames": {}}
    st = {"before": None, "pushed": []}
    errors = []
    try:
        drive_body(dev, pack, dem, osm, drive, out, st, errors)
    except Exception as e:  # reported like Run.step does, after the restore
        errors.append(f"{type(e).__name__}: {e}")
    finally:
        out["restored"] = restore_drive(dev, pack, st["before"], st["pushed"])
    errors += out["restored"]["errors"]
    fuel = out.get("values", {}).get("fuel", {})
    out["fuelLine"] = fuel.get("fuelLine")
    out["seconds"] = round(time.time() - t0, 1)
    png = fuel.get("png")
    return {"ok": not errors, **out, **({"png": png} if png else {}), **({"error": "; ".join(errors)} if errors else {})}


def drive_body(dev, pack, dem, osm, drive, out, st, errors):
    """drive_step's taps. `st` gets the row's value before the step and the pack files to remove as soon as each is known,
    so a failure part way still has them restored."""
    if osm:
        had = pack_files(dev)
        names = [f"{pack}-{kind}.pmtiles" for kind, src in (("dem", dem), ("outdoors", osm)) if src]
        st["pushed"] = [f for f in names if f not in had]  # set before the push: a push cut short is removed too
        out["packFilesBefore"] = had
        push_packs_only(dev, pack, dem, osm)
    clear_route(dev)
    close_sheet(dev)
    # The row as it stands (least time, the default), the Extended readout row above it, then the help pop-up.
    _n, nodes = drive_row(dev)
    st["before"], out["rowBefore"] = drive_value(dev, nodes)
    out["extendedReadout"] = extended_row(dev, nodes)
    out["frames"]["row"] = dev.screencap("drive-row")[0]
    dev.tap(dev.find("^Help: Plan drives for$", nodes))
    help_text, nodes = dev.wait_for(DRIVE_HELP, 10)
    out["frames"]["help"] = dev.screencap("drive-help")[0]
    out["help"] = help_text and help_text["text"]
    ok_btn = dev.find("^OK$", nodes)
    if ok_btn:
        dev.tap(ok_btn)
    close_sheet(dev)
    if not help_text:
        errors.append("no help pop-up for Plan drives for")
    out["values"] = {}
    for i, (key, label, line) in enumerate(DRIVE_PREFS):
        row = set_drive_pref(dev, key, label, line)
        if row.get("error"):
            errors.append(row["error"])
        r = plan_drive(dev, key, drive["from"], drive["to"], first=(i == 0 and bool(osm)), fuel_wait=FUEL_WAIT_S if key == "fuel" else 0)
        out["values"][key] = {"label": label, **r, "rowPng": row["png"], "rowFilled": row["filled"]}
        out["frames"][f"card-{key}"] = r["png"]
        if not r["card"] or r["routeLinePx"] < 150:
            errors.append(f"{label}: card {r['card']!r}, route line {r['routeLinePx']} samples")
    clear_route(dev)


# --- features: the Horizon view (T307, T308) ----------------------------------------------------------------------

HORIZON_SEGMENT = "^Horizon$"  # app/controls/ViewSwitch.kt: the switch's segments "Map" and "Horizon" (T309)
MAP_SEGMENT = "^Map$"
PANORAMA_SEGMENT = "^Panorama$"  # T326: the third segment
LIST_SEGMENT = "^List$"  # T344: the fourth segment
HORIZON_TOGGLES = "^(✓ )?(Satellites|Peaks|Sun|Flights)$"  # T312: Flights, shown while Flight tracking is on


def horizon_toggles(dev, nodes):
    """T321 (T317's follow-up): the layer toggles' texts, tick and all. A toggle is a button: its text node lies inside a
    clickable node of about its own size (Compose dumps the button without text, its label as a child). The bare pattern
    also matched the Peaks section's heading ("Peaks", in no button), which read as an unticked Peaks."""
    buttons = [n["bounds"] for n in nodes if n.get("clickable") and n.get("bounds")]

    def in_button(b):
        return b is not None and any(c[0] <= b[0] and c[1] <= b[1] and c[2] >= b[2] and c[3] >= b[3]
                                     and (c[3] - c[1]) < 3 * (b[3] - b[1]) + 60 for c in buttons)
    return [n["text"] for n in nodes if n["text"] and re.match(HORIZON_TOGGLES, n["text"]) and in_button(n["bounds"])]


SWITCH_LABEL = "Map, horizon, panorama or list view"  # app/controls/ViewSwitch.kt: the switch's spoken label, its whole rectangle (T315; T326: three segments; T344: four)


def switch_rects(nodes):
    """T315: the bounds of every "Map | Horizon" switch on screen (its group node, by its spoken label): one on the bare
    map, two on the Horizon view (the map's own, drawn under the view, and the view's), all at the same anchor."""
    return [n["bounds"] for n in nodes if n["desc"] == SWITCH_LABEL and n["bounds"]]


def under_switch(nodes, rect, beneath=()):
    """T315: the texts of the nodes, other than the switch's own, whose bounds reach into [rect] by more than a pixel; a
    node that holds the whole switch is what it stands on (the map's view under the Horizon view, a pane), not a row.
    T353: [beneath], the nodes of the map before the view opened: one with the same text within the bounds it had there
    is the map's, still in the tree under the view (the dump clips it to what the view leaves), not the view's: the credit
    line, above the four-segment switch since T344, whose node is Compose's 48 dp touch target and so reaches 3 dp into
    the switch below the plate it draws."""
    def inside(b, o):
        return o[0] <= b[0] and o[1] <= b[1] and b[2] <= o[2] and b[3] <= o[3]

    def the_maps(n):
        t = n["text"] or n["desc"]
        return any((m["text"] or m["desc"]) == t and m["bounds"] and inside(n["bounds"], m["bounds"]) for m in beneath)
    nodes = [n for n in nodes if not n["bounds"] or not the_maps(n)]
    def inter(b):
        return min(b[2], rect[2]) - max(b[0], rect[0]) > 1 and min(b[3], rect[3]) - max(b[1], rect[1]) > 1

    def holds(b):
        return b[0] <= rect[0] and b[1] <= rect[1] and b[2] >= rect[2] and b[3] >= rect[3]
    own = {SWITCH_LABEL, "Map", "Horizon", "Panorama", "List"}
    return [n["text"] or n["desc"] for n in nodes if (n["text"] or n["desc"]) and (n["text"] or n["desc"]) not in own and n["bounds"]
            and inter(n["bounds"]) and not holds(n["bounds"])]


def horizon_step(dev):
    """T307, T308, T309: from the map, the "Horizon" segment of the map's "Map | Horizon" switch tapped (T309; Settings >
    Navigation and tracking > Horizon view before it, a path the step no longer takes): the Horizon view opens over the map
    with the square sky plot at the top (at the left on a phone on its side) and, beside or below it, the heading (the
    title and its help; T325: no Close, the "Map" segment and Back leave), the layer toggles (Satellites, Peaks, Sun), the plot's orientation and each layer's content (the frame
    `horizon`); the area under the heading scrolled once (`horizon-scrolled`: the plot unmoved, the lists below) and then
    to its end (`horizon-end`); the view's "Map" segment takes it away. T315: the switch stands at one anchor in every
    view, the window's bottom-left corner: the step asserts that the switch's rectangle on the view is the map's
    (`switchMapPx`, `switchViewPx`), and that at the end of the scroll no text of the view lies under it (`underSwitch`).
    The emulator's fix at Paradise (inside the pushed Rainier pack) gives the view its terrain horizon, the peaks and the
    sun's path; the satellites' count and the peaks' line are reported (`satellitesLine`, `peaksLine`), never failed,
    since an emulator's GNSS may report none at first and the first sweep on a just-booted emulator can take minutes.
    T317: the view at the fix carries the place line "Your location"; then `sky_from_here` (the frame `horizon-point`,
    opened from the long-press card at Mount Rainier's summit, and "Back to here"). T321: then `horizon_from_switch` (the
    frame `horizon-from-switch`: a long-press card open at the summit, the switch's "Horizon" opens the view there and
    closes the card) and `horizon_from_peak` (the switch with nothing selected opens at the fix, "Your location", the frame
    `horizon-switch-here`; Mount Rainier's row picked (`horizon-peak-picked`), its "View from here": the frame `horizon-from-peak`), all by taps."""
    t0 = time.time()
    n, nodes, backs = back_until(dev, HORIZON_SEGMENT)
    if not n:
        return {"ok": False, "backs": backs, "error": f"no Horizon segment on the map after {backs} Back (texts: {dev.texts(nodes)[:25]})"}
    on_map = switch_rects(nodes)
    map_nodes = nodes  # T353: the map's own nodes, which stay in the tree under the view
    dev.tap(n)
    n, nodes = dev.wait_for(HORIZON_TOGGLES, 15)
    if not n:
        return {"ok": False, "backs": backs, "error": f"no layer toggles after the Horizon segment (texts: {dev.texts(nodes)[:25]})"}
    time.sleep(4)  # a few seconds of the GNSS status, the horizon's sweep and the peaks
    nodes = dev.nodes()
    texts = dev.texts(nodes)
    on_view = switch_rects(nodes)
    png = dev.screencap("horizon")[0]
    toggles = sorted({re.sub(r"^✓ ", "", t) for t in horizon_toggles(dev, nodes)})
    w, h, _d = screen(dev)
    sw = on_map[0] if on_map else (on_view[0] if on_view else None)
    # Scroll inside the area under the heading, above the switch and right of the plot on a phone on its side.
    x = (w * 3 // 4) if w > h else (w // 2)
    y0, y1 = (h * 7 // 10, h * 4 // 10) if w > h else (h * 8 // 10, h * 6 // 10)
    if sw and y0 > sw[1] - 10:
        y0 = sw[1] - 10
    dev.shell("input", "swipe", str(x), str(y0), str(x), str(y1), "700")
    time.sleep(1.5)
    after_nodes = dev.nodes()
    after_texts = dev.texts(after_nodes)
    scrolled = dev.screencap("horizon-scrolled")[0]
    # T315: to the very end of the scroll (no text changes after a swipe), then nothing of the view under the switch.
    end_nodes, swipes = after_nodes, 0
    while swipes < 25:
        dev.shell("input", "swipe", str(x), str(y0), str(x), str(y1), "300")
        time.sleep(0.8)
        swipes += 1
        nxt = dev.nodes()
        same = dev.texts(nxt) == dev.texts(end_nodes)
        end_nodes = nxt
        if same:
            break
    end_png = dev.screencap("horizon-end")[0]
    under = under_switch(end_nodes, sw, beneath=map_nodes) if sw else []
    end_texts = dev.texts(end_nodes)
    sats = next((t for t in texts + after_texts + end_texts if re.search(r"^\d+ used of \d+ in view|^No satellites heard", t)), None)  # the summary's, not the plot's description
    peaks = next((t for t in texts + after_texts + end_texts if re.search(r"just out of sight within|^No named peak|^No peak names|^Finding the peaks", t)), None)
    back = dev.find(MAP_SEGMENT, end_nodes)
    if back:
        dev.tap(back)
    time.sleep(1)
    after = dev.texts(dev.nodes())
    still = back is None or "Horizon view" in after or any(re.match(HORIZON_TOGGLES, t) for t in after)
    missing = [x for x in ("Show:", "Sky plot:", "Follow the phone", "North up") if x not in texts + after_texts + end_texts]
    missing += [x for x in ("Peaks", "Satellites", "Sun") if x not in toggles]
    errors = ([f"missing {missing}"] if missing else []) + (["the Map segment did not close the Horizon view"] if still else [])
    if len(on_map) != 1:
        errors.append(f"{len(on_map)} switches on the map")
    if not on_view or any(r != sw for r in on_view):
        errors.append(f"the switch on the view {on_view} is not the map's {on_map}")
    if under:
        errors.append(f"at the end of the scroll under the switch: {under[:5]}")
    # T317: the view at the fix says so ("Your location"); then the sky from a long-pressed point (sky_from_here).
    if PLACE_HERE not in texts:
        errors.append(f"no {PLACE_HERE!r} line at the fix")
    sky = sky_from_here(dev)
    if sky.get("error"):
        errors.append(sky["error"])
    # T321: the two more ways to another place, by taps: the switch with a long-press card open, a peak's "View from here".
    from_switch = horizon_from_switch(dev)
    if from_switch.get("error"):
        errors.append(from_switch["error"])
    from_peak = horizon_from_peak(dev)
    if from_peak.get("error"):
        errors.append(from_peak["error"])
    frames = {"horizon": png, "scrolled": scrolled, "end": end_png, **sky.pop("frames", {}), **from_switch.pop("frames", {}), **from_peak.pop("frames", {})}
    return {"ok": not errors, "png": png, "frames": frames, "toggles": toggles, "openedBy": "switch", "backs": backs,
            "switchMapPx": on_map, "switchViewPx": on_view, "endSwipes": swipes, "underSwitch": under,
            "satellitesLine": sats, "peaksLine": peaks, "skyFromHere": sky, "fromSwitch": from_switch, "fromPeak": from_peak,
            "seconds": round(time.time() - t0, 1), **({"error": "; ".join(errors)} if errors else {})}


# T317: the sky from a long-pressed point.
SUMMIT = (46.8529, -121.7604)  # Mount Rainier's summit (Columbia Crest), a public place
SKY_FROM_HERE = "^Sky from here$"
BACK_TO_HERE = "^Back to here$"
PLACE_HERE = "Your location"
PLACE_MOVED = r"^(At .+|Near .+|-?\d+\.\d\d, -?\d+\.\d\d)( · .+)*$"  # T531: the place alone (ADR 0085 section 4), no "of you"


def sky_from_here(dev):
    """T317: the map at Mount Rainier's summit, a long-press at its centre, the card's "Sky from here": the Horizon view
    opens for that point (the frame `horizon-point`): the place line under the plot names it ("At Mount Rainier, ... of
    you", or the distance and compass point), "Back to here" beside it, the Satellites (and Flights) toggles shown without
    a tick and disabled, no satellites list. "Back to here" returns to the fix ("Your location"); the view's "Map" segment
    then closes it. The terrain's sweep at the summit is waited for (up to 90 s: a just-booted emulator is slow)."""
    out = {"frames": {}}
    w, h, d = screen(dev)
    open_map(dev, *SUMMIT, 13)
    time.sleep(5)  # the link's camera move ends before the press
    long_press(dev, *to_screen(*SUMMIT, *SUMMIT, 13, w, h, d))
    action, nodes = dev.wait_for(SKY_FROM_HERE, 10)
    if not action:
        return {**out, "error": f"no {SKY_FROM_HERE} on the long-press card (texts: {dev.texts(nodes)[:25]})"}
    dev.tap(action)
    back, nodes = dev.wait_for(BACK_TO_HERE, 20)
    if not back:
        return {**out, "error": f"no 'Back to here' after Sky from here (texts: {dev.texts(nodes)[:25]})"}
    deadline = time.time() + 90
    while time.time() < deadline and any(t.startswith("Working out the terrain horizon") or t.startswith("Finding the peaks") for t in dev.texts(nodes)):
        time.sleep(2)
        nodes = dev.nodes()
    time.sleep(2)
    nodes = dev.nodes()
    texts = dev.texts(nodes)
    out["frames"]["point"] = dev.screencap("horizon-point")[0]
    place = next((t for t in texts if re.match(PLACE_MOVED, t)), None)
    toggles = sorted(horizon_toggles(dev, nodes))
    out.update({"placeLine": place, "toggles": toggles, "satellitesListed": any(re.search(r"^\d+ used of \d+ in view|^No satellites heard", t) for t in texts),
                "movedNote": any(t.startswith("Satellites show only at your location") for t in texts)})  # T531
    errors = []
    if not place:
        errors.append(f"no place line naming the point (texts: {texts[:20]})")
    if "✓ Satellites" in toggles or out["satellitesListed"]:
        errors.append("the satellites show at a chosen point")
    dev.tap(back)
    here, nodes = dev.wait_for("^" + PLACE_HERE + "$", 10)
    out["backReturned"] = bool(here) and dev.find(BACK_TO_HERE, nodes) is None
    if not out["backReturned"]:
        errors.append("Back to here did not return to Your location")
    m = dev.find(MAP_SEGMENT, nodes)
    if m:
        dev.tap(m)
        time.sleep(1)
    return {**out, **({"error": "; ".join(errors)} if errors else {})}


# T321: two more ways to another place.
VIEW_FROM_HERE = "^View from here$"
SUMMIT_PEAK = "Mount Rainier"  # its row in the Peaks list at Paradise, and the place line's name at the summit
LONG_PRESS_CARD = "^(Sky from here|Route to here)$"


def wait_point_ready(dev, nodes, seconds=90):
    """T321: waits for the terrain's sweep and the peaks at the view's point (a just-booted emulator is slow); the nodes."""
    deadline = time.time() + seconds
    while time.time() < deadline and any(t.startswith("Working out the terrain horizon") or t.startswith("Finding the peaks") for t in dev.texts(nodes)):
        time.sleep(2)
        nodes = dev.nodes()
    time.sleep(2)
    return dev.nodes()


def back_to_fix_and_map(dev, out, errors):
    """T321: "Back to here" returns to "Your location"; the view's "Map" segment then closes the view."""
    back = dev.find(BACK_TO_HERE)
    if back:
        dev.tap(back)
    here, nodes = dev.wait_for("^" + PLACE_HERE + "$", 10)
    out["backReturned"] = bool(here) and dev.find(BACK_TO_HERE, nodes) is None
    if not out["backReturned"]:
        errors.append("Back to here did not return to Your location")
    m = dev.find(MAP_SEGMENT, nodes)
    if m:
        dev.tap(m)
        time.sleep(1)


def horizon_from_switch(dev):
    """T321: the map at Mount Rainier's summit, a long-press at its centre (the card opens), then the switch's "Horizon"
    tapped with the card still open: the view opens there (the frame `horizon-from-switch`), the place line naming the
    point ("At Mount Rainier" on the summit's feature) with "Back to here"; "Map" shows the card closed."""
    out = {"frames": {}}
    errors = []
    w, h, d = screen(dev)
    open_map(dev, *SUMMIT, 13)
    time.sleep(5)  # the link's camera move ends before the press
    long_press(dev, *to_screen(*SUMMIT, *SUMMIT, 13, w, h, d))
    card, nodes = dev.wait_for(LONG_PRESS_CARD, 10)
    if not card:
        return {**out, "error": f"no long-press card at the summit (texts: {dev.texts(nodes)[:25]})"}
    seg = dev.find(HORIZON_SEGMENT, nodes)
    if not seg:
        return {**out, "error": f"no Horizon segment beside the long-press card (texts: {dev.texts(nodes)[:25]})"}
    dev.tap(seg)
    back, nodes = dev.wait_for(BACK_TO_HERE, 20)
    if not back:
        return {**out, "error": f"the switch with a long-press card open did not open the view there (texts: {dev.texts(nodes)[:25]})"}
    nodes = wait_point_ready(dev, nodes)
    texts = dev.texts(nodes)
    out["frames"]["fromSwitch"] = dev.screencap("horizon-from-switch")[0]
    place = next((t for t in texts if re.match(PLACE_MOVED, t)), None)
    out.update({"placeLine": place, "toggles": sorted(horizon_toggles(dev, nodes))})
    if not place:
        errors.append(f"no place line naming the point after the switch (texts: {texts[:20]})")
    back_to_fix_and_map(dev, out, errors)
    out["cardClosed"] = dev.find(LONG_PRESS_CARD) is None
    if not out["cardClosed"]:
        errors.append("the long-press card is still open after the switch opened the view there")
    return {**out, **({"error": "; ".join(errors)} if errors else {})}


def horizon_from_peak(dev):
    """T321: with nothing selected the switch's "Horizon" opens the view at the fix ("Your location", the frame
    `horizon-switch-here`); Mount Rainier's row in the Peaks list (scrolled to) picks it, and its "View from here" stands the
    view on the summit (the frame `horizon-from-peak`): the place line "At Mount Rainier", "Back to here"."""
    out = {"frames": {}}
    errors = []
    n, nodes, _b = back_until(dev, HORIZON_SEGMENT)
    if not n:
        return {**out, "error": f"no Horizon segment on the map (texts: {dev.texts(nodes)[:25]})"}
    dev.tap(n)
    here, nodes = dev.wait_for("^" + PLACE_HERE + "$", 15)
    out["atFix"] = bool(here) and dev.find(BACK_TO_HERE, nodes) is None
    if not out["atFix"]:
        errors.append(f"the switch with nothing selected did not open at {PLACE_HERE!r} (texts: {dev.texts(nodes)[:20]})")
    nodes = wait_point_ready(dev, nodes)
    out["frames"]["switchHere"] = dev.screencap("horizon-switch-here")[0]
    w, h, d = screen(dev)
    x = (w * 3 // 4) if w > h else (w // 2)
    y0, y1 = (h * 7 // 10, h * 5 // 10) if w > h else (h * 7 // 10, h * 6 // 10)
    row = None
    for _ in range(30):
        row = next((nd for nd in nodes if nd["text"] == SUMMIT_PEAK and nd["bounds"] and nd["bounds"][3] < y0 + 10), None)
        if row:
            break
        dev.shell("input", "swipe", str(x), str(y0), str(x), str(y1), "1500")  # slow: no fling past the list
        time.sleep(0.8)
        nodes = dev.nodes()
    if not row:
        return {**out, "error": f"no {SUMMIT_PEAK!r} row in the Peaks list at the fix"}
    dev.tap(row)
    vfh, nodes = dev.wait_for(VIEW_FROM_HERE, 10)
    if not vfh:
        return {**out, "error": f"no {VIEW_FROM_HERE} on the picked peak's line (texts: {dev.texts(nodes)[:20]})"}
    t = vfh["bounds"]  # the label; the button is the smallest clickable node around it (Compose dumps it without text)
    b = min((n["bounds"] for n in nodes if n.get("clickable") and n.get("bounds") and n["bounds"][0] <= t[0] and n["bounds"][1] <= t[1]
             and n["bounds"][2] >= t[2] and n["bounds"][3] >= t[3]), key=lambda c: (c[2] - c[0]) * (c[3] - c[1]), default=t)
    out["viewFromHereDp"] = [round((b[2] - b[0]) / d), round((b[3] - b[1]) / d)]
    out["frames"]["peakPicked"] = dev.screencap("horizon-peak-picked")[0]  # the picked peak's line with its button
    # Reported, not failed: the dump clips a node to what it saw drawn (30 dp of the 52 dp button on an API 35 AVD), so
    # the size is android-a11y.py's to judge (screen horizon-elsewhere, by touch bounds).
    dev.tap(vfh)
    back, nodes = dev.wait_for(BACK_TO_HERE, 20)
    if not back:
        return {**out, "error": f"View from here did not move the view (texts: {dev.texts(nodes)[:20]})"}
    nodes = wait_point_ready(dev, nodes)
    texts = dev.texts(nodes)
    out["frames"]["fromPeak"] = dev.screencap("horizon-from-peak")[0]
    place = next((t for t in texts if re.match(PLACE_MOVED, t)), None)
    out["placeLine"] = place
    if not place or not place.startswith(f"At {SUMMIT_PEAK}"):
        errors.append(f"the place line after View from here is {place!r}, not 'At {SUMMIT_PEAK}, ...'")
    back_to_fix_and_map(dev, out, errors)
    return {**out, **({"error": "; ".join(errors)} if errors else {})}


# --- features: the Panorama view (T326) ---------------------------------------------------------------------------

PANORAMA_TITLE = "^Panorama view$"
PANORAMA_PLOT = r"^Panorama from: "  # the plot's spoken label: the place line, then "Facing NNW 343°, 60° across"
ZOOM_IN = "^Zoom in$"
PANORAMA_WORKING = ("Working out the skyline", "Finding the peaks")


def panorama_plot(nodes):
    """T326: the Panorama plot's node (by its spoken label) or None."""
    return next((n for n in nodes if n["desc"] and re.match(PANORAMA_PLOT, n["desc"]) and n["bounds"]), None)


def panorama_facing(desc):
    """T326: (compass and degrees, field of view) from the plot's spoken label, e.g. ("NNW 343°", 60)."""
    m = re.search(r"Facing (\S+ \d+°), (\d+)° across", desc or "")
    return (m.group(1), int(m.group(2))) if m else (None, None)


def wait_panorama_ready(dev, nodes, seconds=120):
    """T326: waits for the skyline and the peaks (the terrain to the view range is read and swept off the main thread;
    a just-booted emulator is slow); the nodes."""
    deadline = time.time() + seconds
    while time.time() < deadline and (any(t.startswith(PANORAMA_WORKING) for t in dev.texts(nodes)) or not panorama_plot(nodes)):
        time.sleep(2)
        nodes = dev.nodes()
    time.sleep(2)
    return dev.nodes()


def panorama_step(dev):
    """T326: the switch's third segment, all by taps and one-finger swipes. From the map with nothing selected, "Panorama"
    opens the Panorama view at the fix (its label "Panorama from: Your location"; the frame `panorama`: T351's lens on the
    whole window, the layered skyline, the level line, the bearing tape, the peaks named, Layers, Follow
    phone and the zoom buttons); T351: "Layers" opens and closes the panel (`panorama-layers`); a sideways
    swipe across the plot turns the view (its spoken label's bearing changes; `panorama-turned`); "Zoom in" twice narrows
    the field of view (`panorama-zoomed`); the view's "Map" segment closes it. Then a long-press at Mount Rainier's summit
    and the segment: the Panorama opens there (the frame `panorama-point`: the amber place line "At Mount Rainier, ... of
    you" with "Back to here"), the switch's "List" opens the List at the same place and "Panorama" returns (T622,
    `panorama-point-list`), "Back to here" returns to the fix, "Map" closes it. T327: before "Map", a tap on Mount
    Rainier's row in the Peaks list turns the view to it (`panorama-target`: facing the bearing its second line gives, T336, within 3 degrees), swipes turn it off the
    view and the edge arrow stands with its line ("Mount Rainier, 40° left"; `panorama-arrow`), and a tap on the arrow turns
    the view back to it (the arrow gone). T426: after the first frame, held sideways with auto-rotate off the view is wide
    (`panorama-sideways`, panorama_sideways)."""
    t0 = time.time()
    out = {"frames": {}}
    errors = []
    n, nodes, backs = back_until(dev, PANORAMA_SEGMENT)
    if not n:
        return {"ok": False, "backs": backs, "error": f"no Panorama segment on the map after {backs} Back (texts: {dev.texts(nodes)[:25]})"}
    on_map = switch_rects(nodes)
    dev.tap(n)
    # T351: the plot fills the window and the heading "Panorama view" is behind Layers: the plot's node says it opened.
    opened, nodes = dev.wait_for(PANORAMA_PLOT, 15)
    if not opened:
        return {"ok": False, "error": f"no Panorama plot after the segment (texts: {dev.texts(nodes)[:25]})"}
    nodes = wait_panorama_ready(dev, nodes)
    nodes = panorama_follow_off(dev, nodes, out, errors, "followAtStart")  # T331: the setting outlives a failed run
    texts = dev.texts(nodes)
    out["frames"]["panorama"] = dev.screencap("panorama")[0]
    panorama_sideways(dev, out, errors)  # T426
    nodes = dev.wait_for(PANORAMA_PLOT, 15)[1]
    plot = panorama_plot(nodes)
    # T351: at the fix the lens shows no place line; the plot's spoken label still starts with it.
    out["atFix"] = (plot or {}).get("desc", "").startswith(f"Panorama from: {PLACE_HERE}") and dev.find(BACK_TO_HERE, nodes) is None
    if not out["atFix"]:
        errors.append(f"the segment with nothing selected did not open at {PLACE_HERE!r}")
    if not plot:
        return {**out, "ok": False, "error": f"no Panorama plot (texts: {texts[:25]})"}
    out["switchMapPx"], out["switchViewPx"] = on_map, switch_rects(nodes)
    facing0 = panorama_facing(plot["desc"])
    out["opening"] = {"facing": facing0[0], "fovDeg": facing0[1], "label": plot["desc"]}
    out["peaksLine"] = next((t for t in texts if re.search(r"just out of sight within|^No named peak|^No peak names", t)), None)
    if facing0[1] != 60:
        errors.append(f"the opening's field of view is {facing0[1]}, not 60")
    # A one-finger swipe across the middle of the plot, right to left: the view turns (to the right).
    b = plot["bounds"]
    y = swipe_row(b)  # T331: clear of "Follow phone" (T330), which stands across the plot's middle row at the right
    dev.shell("input", "swipe", str(b[0] + (b[2] - b[0]) * 3 // 4), str(y), str(b[0] + (b[2] - b[0]) // 4), str(y), "700")
    time.sleep(2)
    nodes = dev.nodes()
    out["frames"]["turned"] = dev.screencap("panorama-turned")[0]
    facing1 = panorama_facing((panorama_plot(nodes) or {}).get("desc"))
    out["turned"] = {"facing": facing1[0], "fovDeg": facing1[1]}
    if facing1[0] is None or facing1[0] == facing0[0]:
        errors.append(f"the swipe did not turn the view ({facing0[0]} then {facing1[0]})")
    # "Zoom in" twice (the pinch's one-finger equal): the field of view narrows; the fine sweep for it is waited for.
    for _ in range(2):
        z = dev.find(ZOOM_IN, nodes)
        if not z:
            errors.append("no 'Zoom in' button on the plot")
            break
        dev.tap(z)
        time.sleep(1.0)
        nodes = dev.nodes()
    nodes = wait_panorama_ready(dev, nodes, 60)
    out["frames"]["zoomed"] = dev.screencap("panorama-zoomed")[0]
    facing2 = panorama_facing((panorama_plot(nodes) or {}).get("desc"))
    out["zoomed"] = {"facing": facing2[0], "fovDeg": facing2[1]}
    if facing2[1] is None or facing1[1] is None or facing2[1] >= facing1[1]:
        errors.append(f"Zoom in did not narrow the view ({facing1[1]} then {facing2[1]})")
    nodes = panorama_layers(dev, out, errors)  # T351
    nodes = panorama_target_and_arrow(dev, out, errors)
    m = dev.find(MAP_SEGMENT, nodes)
    if m:
        dev.tap(m)
        time.sleep(1)
    if panorama_plot(dev.nodes()):
        errors.append("the Map segment did not close the Panorama view")
    # The segment with a long-press card open at Mount Rainier's summit: the Panorama stands there (choice a).
    w, h, d = screen(dev)
    open_map(dev, *SUMMIT, 13)
    time.sleep(5)  # the link's camera move ends before the press
    long_press(dev, *to_screen(*SUMMIT, *SUMMIT, 13, w, h, d))
    card, nodes = dev.wait_for(LONG_PRESS_CARD, 10)
    seg = dev.find(PANORAMA_SEGMENT, nodes) if card else None
    if not seg:
        errors.append(f"no long-press card with the Panorama segment beside it at the summit (texts: {dev.texts(nodes)[:25]})")
    else:
        dev.tap(seg)
        back, nodes = dev.wait_for(BACK_TO_HERE, 20)
        if not back:
            errors.append(f"the segment with a long-press card open did not open the Panorama there (texts: {dev.texts(nodes)[:25]})")
        else:
            nodes = wait_panorama_ready(dev, nodes)
            texts = dev.texts(nodes)
            out["frames"]["point"] = dev.screencap("panorama-point")[0]
            place = next((t for t in texts if re.match(PLACE_MOVED, t)), None)
            out["placeLine"] = place
            out["pointLabel"] = (panorama_plot(nodes) or {}).get("desc")
            # The summit's named feature: Columbia Crest on the Rainier pack (Mount Rainier's own point lies 100 m off).
            if not place or not place.startswith("At "):
                errors.append(f"the place line at the summit is {place!r}, not a named feature's ('At ...')")
            panorama_list_at_point(dev, nodes, place, out, errors)  # T622
        panorama_back_to_fix_and_map(dev, out, errors)  # T351
    panorama_follow(dev, out, errors)  # T331
    frames = out.pop("frames")
    return {"ok": not errors, "png": frames.get("panorama"), "frames": frames, "openedBy": "switch", "backs": backs, **out,
            "seconds": round(time.time() - t0, 1), **({"error": "; ".join(errors)} if errors else {})}


# T351
LAYERS_BUTTON = "^Layers$"  # the lens's control that opens the layers' panel (PanoramaStrings.LAYERS)
LAYER_TOGGLES = ("Satellites", "Peaks", "Sun")  # the panel's toggles ("✓ Peaks" when on; Flights only with Flight tracking on)


def png_size(raw):
    """(width, height) from a PNG's IHDR, or None."""
    if not raw or len(raw) < 24 or raw[12:16] != b"IHDR":
        return None
    return int.from_bytes(raw[16:20], "big"), int.from_bytes(raw[20:24], "big")


def emu_gravity_y(dev):
    """The emulator's simulated acceleration along the phone's long axis (9.81 upright), or None without a console."""
    m = re.search(r"acceleration = ([-\d.e]+):([-\d.e]+):", dev.adb("emu", "sensor", "get", "acceleration", check_ok=False))
    return float(m.group(2)) if m else None


def emu_turn_upright(dev):
    """Quarter turns (`emu rotate`) until the emulator stands upright; the turns made, or None without a console."""
    for turns in range(5):
        g = emu_gravity_y(dev)
        if g is None:
            return None
        if g > 5:
            return turns
        dev.adb("emu", "rotate", check_ok=False)
        time.sleep(1)
    return None


def panorama_sideways(dev, out, errors):
    """T426: the Panorama always wide held sideways, whatever the rotation lock. With auto-rotate off, the emulator turned
    on its side (`emu rotate`): the frame `panorama-sideways` is wider than tall (the view laid out wide, its labels
    upright); turned upright again (the console's quarter turns going round) the frame is taller than wide. The lock is put back as it was. On a device with no emulator console the check is skipped (`sideways.skipped`)."""
    before = dev.shell("settings", "get", "system", "accelerometer_rotation", check_ok=False).strip()
    res = {"lockBefore": before}
    try:
        dev.shell("settings", "put", "system", "accelerometer_rotation", "0")
        if emu_turn_upright(dev) is None:
            res["skipped"] = "no emulator console"
            return res
        dev.adb("emu", "rotate", check_ok=False)
        time.sleep(4)
        path, raw = dev.screencap("panorama-sideways")
        out["frames"]["panorama-sideways"] = path
        res["sidewaysPx"] = png_size(raw)
        res["turnsBack"] = emu_turn_upright(dev)
        time.sleep(3)
        res["uprightPx"] = png_size(dev.capture(png=True))
        w, h = res["sidewaysPx"] or (0, 0)
        if not w > h:
            errors.append(f"the Panorama held sideways with auto-rotate off is not wide ({res['sidewaysPx']})")
        w, h = res["uprightPx"] or (0, 0)
        if not h > w:
            errors.append(f"the Panorama held upright again is not upright ({res['uprightPx']})")
        return res
    finally:
        dev.shell("settings", "put", "system", "accelerometer_rotation", before if before in ("0", "1") else "1", check_ok=False)
        out["sideways"] = res


def panorama_layers(dev, out, errors):
    """T351: "Layers" on the lens opens the layers' panel (frame `panorama-layers`: the heading "Panorama view" with its
    help and "Show:" with the toggles); a second tap on "Layers" closes it (the heading gone). Answers the nodes."""
    b, nodes = dev.wait_for(LAYERS_BUTTON, 5)
    if not b:
        errors.append(f"no 'Layers' button on the lens (texts: {dev.texts(nodes)[:25]})")
        return nodes
    dev.tap(b)
    title, nodes = dev.wait_for(PANORAMA_TITLE, 5)
    out["frames"]["layers"] = dev.screencap("panorama-layers")[0]
    texts = dev.texts(nodes)
    toggles = [l for l in LAYER_TOGGLES if any(t.endswith(l) for t in texts)]
    out["layers"] = {"heading": bool(title), "toggles": toggles}
    if not title or len(toggles) != len(LAYER_TOGGLES):
        errors.append(f"'Layers' did not open the panel with the heading and toggles {LAYER_TOGGLES} (heading {bool(title)}, found {toggles})")
    b = dev.find(LAYERS_BUTTON, nodes)
    if b:
        dev.tap(b)
        time.sleep(1.0)
    nodes = dev.nodes()
    out["layers"]["closed"] = dev.find(PANORAMA_TITLE, nodes) is None
    if not out["layers"]["closed"]:
        errors.append("a second tap on 'Layers' did not close the panel")
    return nodes


def panorama_back_to_fix_and_map(dev, out, errors):
    """T351: "Back to here" returns the Panorama to the fix (the place line gone, the plot's label "Panorama from: Your
    location"); the view's "Map" segment then closes it."""
    back = dev.find(BACK_TO_HERE)
    if back:
        dev.tap(back)
    deadline = time.time() + 10
    nodes = dev.nodes()
    while time.time() < deadline:
        plot = panorama_plot(nodes)
        if plot and plot["desc"].startswith(f"Panorama from: {PLACE_HERE}") and dev.find(BACK_TO_HERE, nodes) is None:
            break
        time.sleep(1)
        nodes = dev.nodes()
    plot = panorama_plot(nodes)
    out["backReturned"] = bool(plot) and plot["desc"].startswith(f"Panorama from: {PLACE_HERE}") and dev.find(BACK_TO_HERE, nodes) is None
    if not out["backReturned"]:
        errors.append("Back to here did not return the Panorama to Your location")
    m = dev.find(MAP_SEGMENT, nodes)
    if m:
        dev.tap(m)
        time.sleep(1)
# end T351


# T327
PANORAMA_TARGET_PEAK = "Mount Rainier"
PANORAMA_ARROW = r"^Mount Rainier, \d+° (left|right|up|down)$"  # the edge arrow's spoken label: its line


def panorama_bearing(desc):
    """T327: the bearing (degrees) in the plot's spoken label, or None."""
    m = re.search(r"Facing \S+ (\d+)°", desc or "")
    return int(m.group(1)) if m else None


def row_bearing(line):
    """T336: the bearing (degrees) a Peaks row's second line gives, "14409 ft · 4.7 mi · NNW 343°" -> 343, or None."""
    m = re.search(r"\b[NSEW]{1,3} (\d{1,3})°", line or "")
    return int(m.group(1)) if m and int(m.group(1)) < 360 else None


def row_second_line(nodes, row):
    """T336: the text of the node just under a Peaks row's name node (its sibling: same left edge, nearest below), or None."""
    rb = row["bounds"]
    below = [x for x in nodes if x["text"] and x is not row and x["bounds"] and abs(x["bounds"][0] - rb[0]) <= 8
             and rb[3] - 4 <= x["bounds"][1] <= rb[3] + (rb[3] - rb[1])]
    return min(below, key=lambda x: x["bounds"][1])["text"] if below else None


def bearing_apart(a, b):
    d = abs(a - b) % 360
    return min(d, 360 - d)


def list_row(dev, nodes, name, top):
    """T344: scrolls the List view's list (slow swipes below [top] px and above the switch, no fling) until the row named
    [name] stands whole in it; (the row's node or None, the nodes)."""
    w = max((x["bounds"][2] for x in nodes if x["bounds"]), default=1080)
    h = max((x["bounds"][3] for x in nodes if x["bounds"]), default=2400)
    row = None
    for _ in range(25):
        row = next((x for x in nodes if x["text"] == name and x["bounds"] and x["bounds"][1] > top and x["bounds"][3] < h * 0.84), None)
        if row:
            break
        y0 = int(top + (h * 0.84 - top) * 0.85)
        dev.shell("input", "swipe", str(w // 2), str(y0), str(w // 2), str(int(y0 - (h * 0.84 - top) * 0.5)), "900")
        time.sleep(0.8)
        nodes = dev.nodes()
    return row, nodes


def panorama_target_and_arrow(dev, out, errors):
    """T327: by taps and one-finger swipes on the Panorama view: Mount Rainier's row in the Peaks list (scrolled to) makes
    it the target and turns the view to it (frame `panorama-target`); two swipes across the plot turn it off the view and
    the edge arrow stands with its line (frame `panorama-arrow`); a tap on the arrow turns the view back (the arrow gone).
    T344: the Peaks list is the List view's: the switch's "List" opens it (T622: the Panorama has no button of its own for
    it), and the row's tap shows the Panorama turned. Answers the nodes."""
    nodes = dev.nodes()
    plot = panorama_plot(nodes)
    if not plot:
        errors.append("no Panorama plot for the target's row")
        return nodes
    pb = plot["bounds"]
    before = panorama_bearing(plot.get("desc"))
    no_list_button(dev, nodes, errors)
    seg = dev.find(LIST_SEGMENT, nodes)
    if not seg:
        errors.append(f"no List segment on the Panorama (texts: {dev.texts(nodes)[:25]})")
        return nodes
    dev.tap(seg)
    title, nodes = dev.wait_for(LIST_TITLE, 10)
    if not title or panorama_plot(nodes):
        errors.append(f"the List segment did not open the List view (texts: {dev.texts(nodes)[:25]})")
        return nodes
    row, nodes = list_row(dev, nodes, PANORAMA_TARGET_PEAK, title["bounds"][3])
    if not row:
        errors.append(f"no {PANORAMA_TARGET_PEAK!r} row in the Peaks list (texts: {dev.texts(nodes)[:30]})")
        return nodes
    line = row_second_line(nodes, row)
    wanted = row_bearing(line)
    out["target"] = {"rowLine": line, "bearingWanted": wanted}
    if wanted is None:
        errors.append(f"the {PANORAMA_TARGET_PEAK!r} row's line has no bearing (line {line!r}); the step reads the bearing wanted from it")
        return nodes
    dev.tap(row)
    time.sleep(2.0)  # the Panorama, the turn's 300 ms and a frame
    nodes = dev.nodes()
    plot = panorama_plot(nodes) or plot
    pb = plot["bounds"]
    out["frames"]["target"] = dev.screencap("panorama-target")[0]
    turned = panorama_bearing((panorama_plot(nodes) or {}).get("desc"))
    out["target"].update({"bearingBefore": before, "bearingAfter": turned})
    if turned is None or bearing_apart(turned, wanted) > 3:
        errors.append(f"the row did not turn the view to {PANORAMA_TARGET_PEAK} (facing {turned}, wanted {wanted} within 3)")
    # Two swipes right to left across the plot: the view turns right, Mount Rainier leaves at the left.
    y = swipe_row(pb)  # T331
    arrow = None
    for _ in range(4):
        dev.shell("input", "swipe", str(pb[0] + (pb[2] - pb[0]) * 7 // 8), str(y), str(pb[0] + (pb[2] - pb[0]) // 8), str(y), "600")
        time.sleep(1.5)
        nodes = dev.nodes()
        arrow = dev.find(PANORAMA_ARROW, nodes)
        if arrow:
            break
    out["frames"]["arrow"] = dev.screencap("panorama-arrow")[0]
    if not arrow:
        errors.append(f"no edge arrow after the swipes (texts: {dev.texts(nodes)[:25]})")
        return nodes
    out["arrow"] = {"line": arrow["desc"] or arrow["text"], "bearing": panorama_bearing((panorama_plot(nodes) or {}).get("desc"))}
    ab = arrow["bounds"]
    out["arrow"]["heightPx"] = ab[3] - ab[1]
    dev.tap(arrow)
    time.sleep(1.5)
    nodes = dev.nodes()
    back = panorama_bearing((panorama_plot(nodes) or {}).get("desc"))
    out["arrowTapped"] = {"bearing": back, "arrowGone": dev.find(PANORAMA_ARROW, nodes) is None}
    if back is None or bearing_apart(back, wanted) > 3 or not out["arrowTapped"]["arrowGone"]:
        errors.append(f"the arrow's tap did not turn the view back to {PANORAMA_TARGET_PEAK} (facing {back}, wanted {wanted} within 3, arrow gone {out['arrowTapped']['arrowGone']})")
    return nodes
# end T327


# T331
FOLLOW_PHONE = "^Follow phone$"  # the plot's third button (T330), a switch flipping the synced setting panoramaSteering
FOLLOWING = "Following the phone"  # in the plot's spoken label while the view follows the phone
CORRECTION_LINE = r"^Compass adjusted \d+°( east| west)?$"  # HeadingCorrection.line
RESET = "^Reset$"
COMPASS_HINT = "^Compass needs calibrating"  # the weak-compass line under the plot (CompassHint.LINE)


def swipe_row(bounds):
    """T331: the row a sideways swipe across the plot runs along: 30 percent down it, above "Follow phone" (T330), which
    stands across the plot's middle row at the right (a swipe along the middle started on the button and turned nothing:
    "the swipe did not turn the view (N 0° then N 0°)" in T331's runs), and under the tape."""
    return bounds[1] + (bounds[3] - bounds[1]) * 3 // 10


def panorama_following(nodes):
    """T331: whether the plot's spoken label says the view follows the phone (None: no plot)."""
    plot = panorama_plot(nodes)
    return None if not plot else FOLLOWING in (plot["desc"] or "")


def panorama_follow_off(dev, nodes, out, errors, key):
    """T331: "Follow phone" tapped off when the view follows the phone (an earlier run may have stopped in Follow: the
    setting is synced and kept); what was found goes in out[key]. Compares with what the screen says, never a stored value."""
    was = panorama_following(nodes)
    out[key] = was
    if not was:
        return nodes
    b = dev.find(FOLLOW_PHONE, nodes)
    if not b:
        errors.append("the view follows the phone and no 'Follow phone' button stands to turn it off")
        return nodes
    dev.tap(b)
    deadline = time.time() + 10
    while time.time() < deadline:
        time.sleep(1)
        nodes = dev.nodes()
        if panorama_following(nodes) is False:
            return nodes
    errors.append(f"'Follow phone' did not turn off (label {(panorama_plot(nodes) or {}).get('desc')!r})")
    return nodes


def panorama_follow(dev, out, errors):
    """T331: the Panorama opened again from the map; "Follow phone" tapped on (frame `panorama-follow`: the emulator's own
    sensor aims the view, the plot's label says "Following the phone"); a sideways one-finger swipe across the plot is the
    heading correction (frame `panorama-offset`: "Compass adjusted N° east|west" with Reset, the facing moved); Reset
    (the line gone, the facing back within 2 degrees); "Follow phone" tapped off (the label without "Following the
    phone"); "Map" closes the view. Whatever fails, the button is left off. The facings compared are read from the
    screen, never written into the script (the emulator's sensor decides where the view faces)."""
    f = out.setdefault("follow", {})
    n, nodes, _ = back_until(dev, PANORAMA_SEGMENT)
    if not n:
        errors.append("no Panorama segment on the map for Follow phone")
        return
    dev.tap(n)
    _plot, nodes = dev.wait_for(PANORAMA_PLOT, 15)  # T351: the plot, not the heading (behind Layers)
    nodes = wait_panorama_ready(dev, nodes, 60)
    try:
        b = dev.find(FOLLOW_PHONE, nodes)
        if not b:
            errors.append(f"no 'Follow phone' button on the plot (texts: {dev.texts(nodes)[:25]})")
            return
        f["buttonHeightPx"] = b["bounds"][3] - b["bounds"][1]
        dev.tap(b)
        time.sleep(2.5)  # the sensor's first samples and the filter's settling
        nodes = dev.nodes()
        plot = panorama_plot(nodes)
        f["label"] = (plot or {}).get("desc")
        f["following"] = panorama_following(nodes)
        f["compassHint"] = next((t for t in dev.texts(nodes) if re.match(COMPASS_HINT, t)), None)
        out["frames"]["follow"] = dev.screencap("panorama-follow")[0]
        if not f["following"]:
            errors.append(f"'Follow phone' did not make the view follow the phone (label {f['label']!r})")
            return
        facing0 = panorama_bearing(f["label"])
        # A slow one-finger swipe right to left across the middle of the plot: the drawing follows the finger (east).
        pb = plot["bounds"]
        y = swipe_row(pb)
        dev.shell("input", "swipe", str(pb[0] + (pb[2] - pb[0]) * 2 // 3), str(y), str(pb[0] + (pb[2] - pb[0]) // 3), str(y), "1200")
        line, nodes = dev.wait_for(CORRECTION_LINE, 8)
        reset = dev.find(RESET, nodes)
        f["line"] = line and line["text"]
        f["resetHeightPx"] = reset and reset["bounds"][3] - reset["bounds"][1]
        facing1 = panorama_bearing((panorama_plot(nodes) or {}).get("desc"))
        f["facing"] = {"before": facing0, "afterSwipe": facing1}
        out["frames"]["offset"] = dev.screencap("panorama-offset")[0]
        if not line or not reset:
            errors.append(f"no correction line with Reset after the swipe in Follow (texts: {dev.texts(nodes)[:25]})")
            return
        m = re.search(r"(\d+)° (east|west)", line["text"])
        if not m or m.group(2) != "east" or facing0 is None or facing1 is None or bearing_apart(facing1, facing0) < 3:
            errors.append(f"the swipe right to left did not turn the view east ({line['text']!r}, facing {facing0} then {facing1})")
        dev.tap(reset)
        time.sleep(1.5)
        nodes = dev.nodes()
        f["lineAfterReset"] = next((t for t in dev.texts(nodes) if re.match(CORRECTION_LINE, t)), None)
        facing2 = panorama_bearing((panorama_plot(nodes) or {}).get("desc"))
        f["facing"]["afterReset"] = facing2
        if f["lineAfterReset"] or facing2 is None or bearing_apart(facing2, facing0) > 2:
            errors.append(f"Reset did not take the correction away (line {f['lineAfterReset']!r}, facing {facing0} then {facing2})")
    finally:
        nodes = panorama_follow_off(dev, dev.nodes(), f, errors, "followingBeforeOff")
        f["followingAtEnd"] = panorama_following(nodes)
        m = dev.find(MAP_SEGMENT, nodes)
        if m:
            dev.tap(m)
            time.sleep(1)
# end T331


# T344
LIST_TITLE = "^List view$"  # the List view's heading (app/skylist/SkyListScreen.kt, SkyListStrings.TITLE)
LIST_SECTIONS = ("Show:", "Peaks", "Sun", "Satellites")  # the pane's sections as the List shows them (T327's order)


def no_list_button(dev, nodes, errors):
    """T622: the Panorama has no "List view" button. Read only while its plot shows: the List's heading is the same words."""
    if panorama_plot(nodes) and dev.find(LIST_TITLE, nodes):
        errors.append("the Panorama still shows a 'List view' button")


def panorama_list_at_point(dev, nodes, place, out, errors):
    """T622: from the Panorama at a chosen place (its line [place], "At Mount Rainier, ...") the switch's "List" opens the
    List at the same place (the frame `panorama-point-list`), and "Panorama" returns to it there."""
    no_list_button(dev, nodes, errors)
    seg = dev.find(LIST_SEGMENT, nodes)
    if not seg:
        errors.append(f"no List segment on the Panorama at a chosen place (texts: {dev.texts(nodes)[:25]})")
        return
    dev.tap(seg)
    title, nodes = dev.wait_for(LIST_TITLE, 10)
    out["frames"]["pointList"] = dev.screencap("panorama-point-list")[0]
    line = next((t for t in dev.texts(nodes) if re.match(PLACE_MOVED, t)), None)
    out["pointListLine"] = line
    if not title or panorama_plot(nodes):
        errors.append(f"the List segment did not open the List at a chosen place (texts: {dev.texts(nodes)[:25]})")
    elif not line or not place or line.split(" · ")[0] != place.split(" · ")[0]:
        errors.append(f"the List's place line is {line!r}, the Panorama's was {place!r}")
    seg = dev.find(PANORAMA_SEGMENT, nodes)
    if seg:
        dev.tap(seg)
    if not seg or not dev.wait_for(PANORAMA_PLOT, 15)[0]:
        errors.append("the Panorama segment did not return from the List")


def panorama_list_step(dev):
    """T344: the List view, the switch's fourth segment, all by taps and one-finger swipes. From the map with nothing
    selected, "List" opens the List at the fix ("Your location"; the frame `panorama-list`: the place line, "List view"
    with its help, "Show:" and the toggles, the terrain line, Peaks, Sun and Satellites), the switch at the map's own
    anchor (`switchMapPx`, `switchViewPx`); the list scrolled to Mount Rainier's row (`panorama-list-row`) and the row
    tapped: the Panorama shows, facing the bearing the row's second line gives within 3 degrees (`panorama-list-shown`);
    the Panorama has no "List view" button (T622), and the switch's "List" opens the List again (`panorama-list-again`); then Back as a user presses it: the pick
    first (the List stays), then the view closes to the map (`panorama-list-back`; `backsToMap`, 2 expected)."""
    t0 = time.time()
    out = {"frames": {}}
    errors = []
    n, nodes, backs = back_until(dev, LIST_SEGMENT)
    if not n:
        return {"ok": False, "backs": backs, "error": f"no List segment on the map after {backs} Back (texts: {dev.texts(nodes)[:25]})"}
    on_map = switch_rects(nodes)
    dev.tap(n)
    title, nodes = dev.wait_for(LIST_TITLE, 15)
    if not title:
        return {"ok": False, "error": f"no 'List view' heading after the segment (texts: {dev.texts(nodes)[:25]})"}
    deadline = time.time() + 120  # the terrain to the view range and the peaks (a just-booted emulator is slow)
    while time.time() < deadline and any(t.startswith(PANORAMA_WORKING) or t.startswith("Working out") for t in dev.texts(nodes)):
        time.sleep(2)
        nodes = dev.nodes()
    texts = dev.texts(nodes)
    out["frames"]["list"] = dev.screencap("panorama-list")[0]
    out["switchMapPx"], out["switchViewPx"] = on_map, switch_rects(nodes)
    if out["switchViewPx"] and on_map and out["switchViewPx"][-1] != on_map[0]:
        errors.append(f"the List's switch {out['switchViewPx']} is not at the map's anchor {on_map}")
    out["atFix"] = PLACE_HERE in texts and dev.find(BACK_TO_HERE, nodes) is None
    if not out["atFix"]:
        errors.append(f"the segment with nothing selected did not open at {PLACE_HERE!r}")
    if panorama_plot(nodes):
        errors.append("the List shows a Panorama plot")
    # The sections, read while the list is scrolled to its end (slow swipes), then back to its top.
    seen = set(texts)
    top = title["bounds"][3]
    hh = max((x["bounds"][3] for x in nodes if x["bounds"]), default=2400)
    ww = max((x["bounds"][2] for x in nodes if x["bounds"]), default=1080)
    y0, y1 = int(top + (hh * 0.84 - top) * 0.85), int(top + (hh * 0.84 - top) * 0.15)
    last = None
    for _ in range(30):
        cur = dev.texts(nodes)
        seen |= set(cur)
        if cur == last:
            break
        last = cur
        dev.shell("input", "swipe", str(ww // 2), str(y0), str(ww // 2), str(y1), "600")
        time.sleep(0.6)
        nodes = dev.nodes()
    for _ in range(30):
        dev.shell("input", "swipe", str(ww // 2), str(y1), str(ww // 2), str(y0), "150")
        time.sleep(0.3)
        nodes = dev.nodes()
        if dev.find("^" + re.escape(LIST_SECTIONS[0]), nodes):
            break
    row, nodes = list_row(dev, nodes, PANORAMA_TARGET_PEAK, top)
    out["sections"] = [s for s in LIST_SECTIONS if any(t == s or t.startswith(s) for t in seen)]
    if not row:
        errors.append(f"no {PANORAMA_TARGET_PEAK!r} row in the List (texts: {dev.texts(nodes)[:30]})")
    else:
        out["frames"]["row"] = dev.screencap("panorama-list-row")[0]
        line = row_second_line(nodes, row)
        wanted = row_bearing(line)
        out["row"] = {"line": line, "bearingWanted": wanted}
        dev.tap(row)
        time.sleep(2.0)
        nodes = dev.nodes()
        if not panorama_plot(nodes):
            nodes = wait_panorama_ready(dev, nodes, 60)
        out["frames"]["shown"] = dev.screencap("panorama-list-shown")[0]
        facing = panorama_bearing((panorama_plot(nodes) or {}).get("desc"))
        out["row"]["bearingShown"] = facing
        if facing is None:
            errors.append(f"the row's tap did not show the Panorama (texts: {dev.texts(nodes)[:25]})")
        elif wanted is None or bearing_apart(facing, wanted) > 3:
            errors.append(f"the row's tap did not turn the Panorama to {PANORAMA_TARGET_PEAK} (facing {facing}, wanted {wanted} within 3)")
        no_list_button(dev, nodes, errors)
        seg = dev.find(LIST_SEGMENT, nodes)
        if not seg:
            errors.append(f"no List segment on the Panorama (texts: {dev.texts(nodes)[:25]})")
        else:
            dev.tap(seg)
            again, nodes = dev.wait_for(LIST_TITLE, 10)
            out["frames"]["again"] = dev.screencap("panorama-list-again")[0]
            out["listAgain"] = bool(again) and not panorama_plot(nodes)
            if not out["listAgain"]:
                errors.append("the List segment on the Panorama did not open the List")
    missing = [s for s in LIST_SECTIONS if s not in out["sections"]]
    if missing:
        errors.append(f"the List lacks {missing}")
    # Back as a user presses it: the pick first, then the view closes; the map's own List segment then stands.
    presses = 0
    while presses < 4 and dev.find(LIST_TITLE):
        dev.shell("input", "keyevent", "KEYCODE_BACK")
        presses += 1
        time.sleep(1.2)
    nodes = dev.nodes()
    out["backsToMap"] = presses
    out["frames"]["back"] = dev.screencap("panorama-list-back")[0]
    if dev.find(LIST_TITLE, nodes) or not dev.find(LIST_SEGMENT, nodes):
        errors.append(f"Back did not return to the map from the List after {presses} presses")
    elif row and presses != 2:
        errors.append(f"Back took {presses} presses to the map, not 2 (the pick, then the view)")
    frames = out.pop("frames")
    return {"ok": not errors, "png": frames.get("list"), "frames": frames, "openedBy": "switch", "backs": backs, **out,
            "seconds": round(time.time() - t0, 1), **({"error": "; ".join(errors)} if errors else {})}
# end T344


# --- features: Flight tracking (T311) ----------------------------------------------------------------------------
# T311

FLIGHTS_ROW = "^Flight tracking$"
# T370: Flight tracking's rows are on Settings > Data and storage, last (Map options before; its anchor the Sources heading).
FLIGHTS_PAGE = ("Data and storage", "^Sources$")
FLIGHTS_OFFLINE = "^Flights: No flight data: offline$"
# T316: with how long the requests last at this rate ("about 3 h", "about 40 min" or "enough for the rest of the day").
FLIGHTS_QUOTA = r"^about \d+ requests left today \(UTC\)(, (about \d+ (h|min)|enough for the rest of the day) at this rate)?$"
FLIGHTS_REFRESH_CHOICES = ("10 s", "20 s", "30 s", "60 s", "2 min", "3 min")  # T316: 2 and 3 minutes
ROUTE_LINES_ROW = "^Flight tracking: Route lines$"  # T314


def airplane(dev, on):
    dev.shell("cmd", "connectivity", "airplane-mode", "enable" if on else "disable", check_ok=False)
    time.sleep(3)


def scroll_row(dev, pattern, swipes=14):
    """(Not scroll_to, the drive row's: a second def of that name once shadowed it, T313.) Swipes the open settings page up until [pattern] shows, its node and the screen's nodes."""
    n, nodes = dev.wait_for(pattern, 3)
    w, h, _d = screen(dev)
    for _ in range(swipes):
        if n and n["bounds"][3] < h * 0.85:
            return n, nodes
        dev.shell("input", "swipe", str(w // 2), str(h * 4 // 5), str(w // 2), str(h * 2 // 5), "600")
        time.sleep(1)
        n, nodes = dev.wait_for(pattern, 2)
    return n, nodes


def row_on(dev, row, nodes, below_pattern):
    """The "On" choice between [row]'s label and the next row's label."""
    stop = dev.find(below_pattern, nodes)
    top = row["bounds"][1]
    bottom = stop["bounds"][1] if stop else 10 ** 6
    ons = [n for n in nodes if n["text"] == "On" and n["bounds"] and top < n["bounds"][1] < bottom]
    return ons[0] if ons else None


def flights_step(dev):
    """T311, in the release build by taps: Settings > Data and storage (T370; Map options before) scrolled to Flight tracking (the frame `flights-row`,
    with the refresh row's requests-left line), its help pop-up (`flights-help`), then airplane mode on before Flight
    tracking is turned On, so no request leaves, and the map's status line "Flights: No flight data: offline"
    (`flights-offline`). Airplane mode off and Flight tracking Off again in a `finally`."""
    t0 = time.time()
    out = {"frames": {}}
    errors = []
    turned_on = False
    try:
        close_sheet(dev)
        open_settings(dev, *FLIGHTS_PAGE)
        row, nodes = scroll_row(dev, FLIGHTS_ROW)
        if not row:
            raise RuntimeError(f"no Flight tracking row on {FLIGHTS_PAGE[0]} (texts: {dev.texts(nodes)[-20:]})")
        _q, nodes = scroll_row(dev, FLIGHTS_QUOTA, swipes=3)
        out["quotaLine"] = next((t for t in dev.texts(nodes) if re.match(FLIGHTS_QUOTA, t)), None)
        # T316: the refresh row's six choices in the frame, 2 min and 3 min the new ones.
        _c, nodes = scroll_row(dev, "^3 min$", swipes=2)
        texts = dev.texts(nodes)
        out["refreshChoices"] = [t for t in FLIGHTS_REFRESH_CHOICES if t in texts]
        out["quotaLine"] = out["quotaLine"] or next((t for t in texts if re.match(FLIGHTS_QUOTA, t)), None)
        out["frames"]["row"] = dev.screencap("flights-row")[0]
        if out["refreshChoices"] != list(FLIGHTS_REFRESH_CHOICES):
            errors.append(f"refresh choices {out['refreshChoices']}")
        if not out["quotaLine"]:
            errors.append(f"no requests-left line matching {FLIGHTS_QUOTA}")
        # T316: the refresh row's help names how long each choice lasts.
        helpn = dev.find("^Help: Flight tracking: Refresh$", nodes)
        if helpn:
            dev.tap(helpn)
            time.sleep(1)
            hn = dev.nodes()
            out["refreshHelp"] = next((t for t in dev.texts(hn) if "a whole day at 3 min" in t), None)
            out["frames"]["refreshHelp"] = dev.screencap("flights-refresh-help")[0]
            if not out["refreshHelp"]:
                errors.append("the refresh help pop-up did not say how long each choice lasts")
            ok = dev.find("^OK$", hn)
            if ok:
                dev.tap(ok)
            else:
                dev.shell("input", "keyevent", "KEYCODE_BACK")
            time.sleep(1)
        else:
            errors.append("no help icon on the Flight tracking: Refresh row")
        w, h, _d = screen(dev)
        for _ in range(3):  # T316: back down to the Flight tracking row if the choices scrolled it away
            if dev.wait_for(FLIGHTS_ROW, 1)[0]:
                break
            dev.shell("input", "swipe", str(w // 2), str(h * 2 // 5), str(w // 2), str(h * 3 // 5), "600")
            time.sleep(1)
        row, nodes = dev.wait_for(FLIGHTS_ROW, 5)
        helpn = dev.find("^Help: Flight tracking$", nodes)
        if not helpn:
            raise RuntimeError("no help icon on the Flight tracking row")
        dev.tap(helpn)
        time.sleep(1)
        hn = dev.nodes()
        out["help"] = next((t for t in dev.texts(hn) if "flight data source" in t), None)
        out["frames"]["help"] = dev.screencap("flights-help")[0]
        if not out["help"]:
            errors.append("the help pop-up did not show its text")
        ok = dev.find("^OK$", hn)
        if ok:
            dev.tap(ok)
        else:
            dev.shell("input", "keyevent", "KEYCODE_BACK")
        time.sleep(1)
        # T314: the Route lines row (its two choices) and its help pop-up, then back up to Flight tracking.
        rl, nodes = scroll_row(dev, ROUTE_LINES_ROW, swipes=4)
        if rl:
            texts = dev.texts(nodes)
            out["routeLinesChoices"] = [t for t in ("Selected flight", "All flights") if t in texts]
            out["frames"]["routeLinesRow"] = dev.screencap("flights-route-lines-row")[0]
            helpn = dev.find("^Help: Flight tracking: Route lines$", nodes)
            if helpn:
                dev.tap(helpn)
                time.sleep(1)
                hn = dev.nodes()
                out["routeLinesHelp"] = next((t for t in dev.texts(hn) if "nothing more is sent" in t), None)
                out["frames"]["routeLinesHelp"] = dev.screencap("flights-route-lines-help")[0]
                if not out["routeLinesHelp"]:
                    errors.append("the Route lines help pop-up did not show its text")
                ok = dev.find("^OK$", hn)
                if ok:
                    dev.tap(ok)
                else:
                    dev.shell("input", "keyevent", "KEYCODE_BACK")
                time.sleep(1)
            else:
                errors.append("no help icon on the Route lines row")
            if len(out["routeLinesChoices"]) != 2:
                errors.append(f"Route lines choices {out['routeLinesChoices']}")
            flights_distance(dev, out, errors)  # T530: the Distance row under Route lines (frame flights-distance-row)
            w, h, _d = screen(dev)
            for _ in range(3):
                if dev.wait_for(FLIGHTS_ROW, 1)[0]:
                    break
                dev.shell("input", "swipe", str(w // 2), str(h * 2 // 5), str(w // 2), str(h * 4 // 5), "600")
                time.sleep(1)
        else:
            errors.append(f"no Route lines row on {FLIGHTS_PAGE[0]} (texts: {dev.texts(nodes)[-20:]})")
        airplane(dev, True)
        row, nodes = scroll_row(dev, FLIGHTS_ROW)
        on = row_on(dev, row, nodes, "^Flight tracking: Refresh$") if row else None
        if not on:
            raise RuntimeError("no On choice on the Flight tracking row")
        dev.tap(on)
        turned_on = True
        close_sheet(dev)
        n, nodes = dev.wait_for(FLIGHTS_OFFLINE, 15)
        out["frames"]["offline"] = dev.screencap("flights-offline")[0]
        out["offlineLine"] = n["text"] if n else None
        if not n:
            errors.append(f"no '{FLIGHTS_OFFLINE}' on the map (texts: {dev.texts(nodes)[:20]})")
    except Exception as e:
        errors.append(f"{type(e).__name__}: {e}")
    finally:
        airplane(dev, False)
        if turned_on:
            try:
                open_settings(dev, *FLIGHTS_PAGE)
                row, nodes = scroll_row(dev, FLIGHTS_ROW)
                off = None
                if row:
                    stop = dev.find("^Flight tracking: Refresh$", nodes)
                    offs = [x for x in nodes if x["text"] == "Off" and x["bounds"] and row["bounds"][1] < x["bounds"][1] < (stop["bounds"][1] if stop else 10 ** 6)]
                    off = offs[0] if offs else None
                if off:
                    dev.tap(off)
                    out["restored"] = "Flight tracking off"
                else:
                    errors.append("could not turn Flight tracking off again")
                close_sheet(dev)
            except Exception as e:
                errors.append(f"restore: {type(e).__name__}: {e}")
    out["seconds"] = round(time.time() - t0, 1)
    png = out["frames"].get("offline")
    return {"ok": not errors, **out, **({"png": png} if png else {}), **({"error": "; ".join(errors)} if errors else {})}


def card_clear(srv, timeout=15.0):
    """Round 3: waits until the flight card is drawn and no map element overlaps it (GET /layout `overlaps`: the bottom
    controls have moved above it); returns (seconds waited, the overlaps left with the card)."""
    t0 = time.time()
    left = None
    while time.time() - t0 < timeout:
        _c, lay = srv.call("GET", "/layout")
        els = {e.get("id"): e for e in (lay or {}).get("elements") or []}
        card = els.get("aircraftCard") or {}
        left = [o for o in (lay or {}).get("overlaps") or [] if "aircraftCard" in (o.get("a"), o.get("b"))]
        if card.get("rectPx") and not left:
            return round(time.time() - t0, 1), []
        time.sleep(0.5)
    return round(time.time() - t0, 1), left


REPLAY_FIXTURE = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "shared", "src", "commonTest", "resources", "aircraft", "rainier-replay.json")
# The EGM2008 undulation at Paradise (devtool aircraft prints it), standing in for an emulator fix that has none.
REPLAY_UNDULATION_M = -18.4


GROUND_LINE = r"^(About )?[\d,]+ (m|ft) above the ground$"  # T316


def part_flights(args):
    """T311 (debug build): the Flights layer on the replay; see the part's line in the module's docstring."""
    srv = DebugServer(args.port, args.serial)
    out_dir = os.path.abspath(args.out)
    os.makedirs(out_dir, exist_ok=True)
    dev = firstrun.Device(args.serial, out_dir)
    run = Run(dev)
    before = {}

    def setup():
        code, st = srv.call("GET", "/settings")
        before["aircraft"] = (st or {}).get("aircraft")
        before["routeLines"] = (st or {}).get("aircraftRouteLines")  # T314
        before["refreshS"] = (st or {}).get("aircraftRefreshS")  # T316
        before["font"] = dev.shell("settings", "get", "system", "font_scale", check_ok=False).strip()
        before["accel"] = dev.shell("settings", "get", "system", "accelerometer_rotation", check_ok=False).strip()
        before["rotation"] = dev.shell("settings", "get", "system", "user_rotation", check_ok=False).strip()
        srv.call("POST", "/camera?lat=46.86&lon=-121.45&zoom=8.6&bearing=0")
        with open(REPLAY_FIXTURE, "rb") as f:
            code, r = srv.call("POST", f"/aircraft/replay?name=rainier-replay&undulationM={REPLAY_UNDULATION_M}&wait=3500", body=f.read())
        time.sleep(4)
        code, r = srv.call("GET", "/aircraft")
        ok = code == 200 and (r or {}).get("count", 0) >= 5
        return {"ok": ok, "count": (r or {}).get("count"), "source": (r or {}).get("source"), **({} if ok else {"error": f"GET /aircraft: {code} {str(r)[:300]}"})}

    def mapview():
        time.sleep(2)
        png = dev.screencap("flights-map")[0]
        code, r = srv.call("GET", "/aircraft")
        a = (r or {}).get("aircraft") or []
        stale = [x for x in a if x.get("stale")]
        plausible = [x for x in a if (x.get("route") or {}).get("plausible")]
        checks = {"drawn": len(a) >= 5, "staleHollow": bool(stale), "plausibleRoutes": len(plausible) >= 3,
                  "geometric": all(x.get("altitudeKind") == "geometric" for x in a if not x.get("onGround")),
                  "labelled": (r or {}).get("labelled") is True}
        return {"ok": all(checks.values()), "png": png, "checks": checks, "count": len(a), "stale": [x.get("label") for x in stale],
                "labels": [x.get("label") for x in a], "angles": [[x.get("callSign"), x.get("distanceKm"), x.get("bearingDeg"), x.get("elevationDeg")] for x in a],
                **({} if all(checks.values()) else {"error": f"checks {checks}"})}

    def card(name="flights-card"):
        def fn():
            code, r = srv.call("POST", "/aircraft?select=c0ffe1&wait=500")
            waited, left = card_clear(srv)  # round 3: the bottom controls above the card, however long a loaded host takes
            code, r = srv.call("GET", "/aircraft")
            png = dev.screencap(name)[0]
            c = (r or {}).get("card") or {}
            nodes = dev.nodes()
            texts = dev.texts(nodes)
            want = ["ASA1670", "From schedule data; may be wrong"]
            missing = [w for w in want if w not in texts]
            # T316: the line under the altitude, "7,660 m above the ground" (GET /aircraft's aboveGroundM, the DEM pack's ground).
            a = next((x for x in (r or {}).get("aircraft") or [] if x.get("hex") == "c0ffe1"), {})
            ground = next((t for t in c.get("lines") or [] if re.match(GROUND_LINE, t)), None)
            if not ground or ground not in texts:
                missing.append(f"a line matching {GROUND_LINE} on the card")
            if a.get("groundM") is None or a.get("aboveGroundM") is None:
                missing.append(f"groundM {a.get('groundM')} aboveGroundM {a.get('aboveGroundM')}")
            onscreen = dev.find("^Close$", nodes) is not None
            ok = code == 200 and bool(c.get("lines")) and not missing and onscreen and not left
            return {"ok": ok, "png": png, "lines": c.get("lines"), "heightPx": c.get("heightPx"), "missing": missing, "clearAfterS": waited,
                    "groundLine": ground, "groundM": a.get("groundM"), "aboveGroundM": a.get("aboveGroundM"), "altitudeM": a.get("altitudeM"),
                    **({} if ok else {"error": f"card {c} missing {missing} close {onscreen} overlaps {left}"})}
        return fn

    def track():
        """Round 2: the tapped aircraft in the upper left of the map, so its solid track and dashed route run clear of the card."""
        code, r = srv.call("POST", "/aircraft?select=c0ffe1&wait=500")
        a = next((x for x in (r or {}).get("aircraft") or [] if x.get("hex") == "c0ffe1"), None)
        if not a:
            return {"ok": False, "error": "c0ffe1 not drawn"}
        srv.call("POST", f"/camera?lat={a['lat'] - 0.12:.4f}&lon={a['lon'] + 0.22:.4f}&zoom=9.2&bearing=0")
        time.sleep(3)
        png = dev.screencap("flights-track")[0]
        code, r = srv.call("GET", "/aircraft")
        a = next((x for x in (r or {}).get("aircraft") or [] if x.get("hex") == "c0ffe1"), {})
        ok = (r or {}).get("selected") == "c0ffe1" and (a.get("route") or {}).get("plausible") is True
        return {"ok": ok, "png": png, "route": a.get("route"), **({} if ok else {"error": f"selected {(r or {}).get('selected')}, route {a.get('route')}"})}

    def estimated():
        """T314: Route lines Selected flight, the view widened to the tapped flight's origin: the dotted estimated path from
        the airport joins the solid track; the card names it."""
        srv.call("POST", "/settings?aircraftRouteLines=selected")
        code, r = srv.call("POST", "/aircraft?select=c0ffe1&wait=800")
        a = next((x for x in (r or {}).get("aircraft") or [] if x.get("hex") == "c0ffe1"), None)
        if not a:
            return {"ok": False, "error": "c0ffe1 not drawn"}
        # Between Seattle's airport and the aircraft, a little south so the card does not cover them.
        srv.call("POST", f"/camera?lat={(47.45 + a['lat']) / 2 - 0.4:.4f}&lon={(-122.31 + a['lon']) / 2:.4f}&zoom=7.3&bearing=0")
        time.sleep(3)
        png = dev.screencap("flights-estimated")[0]
        code, r = srv.call("GET", "/aircraft")
        lines = ((r or {}).get("card") or {}).get("lines") or []
        texts = dev.texts(dev.nodes())
        want = "Dotted: estimated path from SEA"
        checks = {"selected": (r or {}).get("selected") == "c0ffe1", "routeLines": (r or {}).get("routeLines") == "selected",
                  "estimated": (r or {}).get("estimatedPastPoints", 0) >= 16, "from": (r or {}).get("estimatedFrom") == "SEA",
                  "cardLine": want in lines and want in texts, "noFaint": (r or {}).get("faintLines") == 0}
        ok = all(checks.values())
        return {"ok": ok, "png": png, "checks": checks, "estimatedPastPoints": (r or {}).get("estimatedPastPoints"),
                "estimatedPastWhyNot": (r or {}).get("estimatedPastWhyNot"), "remainingPoints": (r or {}).get("remainingPoints"),
                "routeLinesDrawn": (r or {}).get("routeLinesDrawn"), "lines": lines, **({} if ok else {"error": f"checks {checks}"})}

    def all_lines():
        """T314: Route lines All flights: a faint line origin > aircraft > destination on every other routed flight, the
        selected one drawn as before on top; the faint source set on the setting change, not each second."""
        _c, b = srv.call("GET", "/aircraft")
        code, st = srv.call("POST", "/settings?aircraftRouteLines=all")
        time.sleep(2.5)
        _c, r1 = srv.call("GET", "/aircraft")
        time.sleep(3)
        _c, r = srv.call("GET", "/aircraft")
        srv.call("POST", "/camera?lat=46.7&lon=-121.6&zoom=6.6&bearing=0")
        time.sleep(3)
        png = dev.screencap("flights-all")[0]
        _c, r2 = srv.call("GET", "/aircraft")
        plausible = [x for x in (r or {}).get("aircraft") or [] if (x.get("route") or {}).get("plausible") and x.get("hex") != "c0ffe1"]
        checks = {"routeLines": (r or {}).get("routeLines") == "all", "faint": (r or {}).get("faintLines", 0) == min(len(plausible), (r or {}).get("routeLinesCap", 50)),
                  "drawn": (r or {}).get("routeLinesDrawn", 0) == 1 + (r or {}).get("faintLines", 0),
                  "points": 16 <= (r or {}).get("faintPointsMax", 0) <= 32,
                  "builtOnChange": (r1 or {}).get("faintUpdates", 0) > (b or {}).get("faintUpdates", 0),
                  "notEachSecond": (r or {}).get("faintUpdates", 0) - (r1 or {}).get("faintUpdates", 0) <= 1,
                  "selectedStill": (r or {}).get("selected") == "c0ffe1" and (r or {}).get("estimatedPastPoints", 0) > 0}
        srv.call("POST", "/settings?aircraftRouteLines=selected")
        time.sleep(2)
        _c, back = srv.call("GET", "/aircraft")
        checks["putBack"] = (back or {}).get("routeLines") == "selected" and (back or {}).get("faintLines") == 0
        ok = all(checks.values())
        keys = ("routeLines", "routeLinesDrawn", "routeLinesCapped", "faintLines", "faintPointsMax", "faintUpdatedAtMs", "faintPushedAtMs", "faintUpdates", "faintPushes", "pushes")
        return {"ok": ok, "png": png, "checks": checks, "plausibleOthers": len(plausible),
                "after2s": {k: (r1 or {}).get(k) for k in keys}, "after5s": {k: (r or {}).get(k) for k in keys},
                "atFrame": {k: (r2 or {}).get(k) for k in keys}, **({} if ok else {"error": f"checks {checks}"})}

    def font2():
        dev.shell("settings", "put", "system", "font_scale", "2.0")
        time.sleep(3)
        r = card("flights-card-font2")()
        dev.shell("settings", "put", "system", "font_scale", before.get("font") or "1.0")
        time.sleep(2)
        return r

    def landscape():
        dev.shell("settings", "put", "system", "accelerometer_rotation", "0")
        dev.shell("settings", "put", "system", "user_rotation", "1")
        time.sleep(4)
        r = card("flights-card-landscape")()
        dev.shell("settings", "put", "system", "user_rotation", before.get("rotation") if before.get("rotation") not in ("", "null") else "0")
        if before.get("accel") not in ("", "null", None):
            dev.shell("settings", "put", "system", "accelerometer_rotation", before["accel"])
        time.sleep(3)
        return r

    def slow():
        """T316: POST /settings takes 120 and 180; at 180 s, a minute after the poll the setting change made, the flights
        are drawn filled (stale only past 270 s, moved up for up to 180 s) and GET /aircraft reports the interval's times
        and the hours the day's requests last."""
        srv.call("POST", "/aircraft?select=none")
        c120, s120 = srv.call("POST", "/settings?aircraftRefreshS=120")
        c180, s180 = srv.call("POST", "/settings?aircraftRefreshS=180")
        srv.call("POST", "/camera?lat=46.86&lon=-121.45&zoom=8.6&bearing=0")
        _c, r0 = srv.call("GET", "/aircraft")
        time.sleep(60)
        png = dev.screencap("flights-slow")[0]
        _c, r = srv.call("GET", "/aircraft")
        a = (r or {}).get("aircraft") or []
        ages = [x.get("ageS") or 0 for x in a]
        checks = {"accepted120": c120 == 200 and (s120 or {}).get("aircraftRefreshS") == 120,
                  "accepted180": c180 == 200 and (s180 or {}).get("aircraftRefreshS") == 180,
                  "refreshS": (r or {}).get("refreshS") == 180, "staleS": (r or {}).get("staleS") == 270.0,
                  "dropS": (r or {}).get("dropS") == 450.0, "moveCapS": (r or {}).get("moveCapS") == 180.0,
                  "hoursLeft": isinstance((r or {}).get("hoursLeft"), (int, float)),
                  "drawn": len(a) >= 5, "betweenPolls": bool(ages) and min(ages) > 30,
                  "filled": (r or {}).get("stale") == 0, "movedPast30": any((x.get("movedS") or 0) > 30 for x in a)}
        ok = all(checks.values())
        return {"ok": ok, "png": png, "checks": checks, "count": len(a), "ages": ages, "movedS": [x.get("movedS") for x in a],
                "hoursLeft": (r or {}).get("hoursLeft"), "quotaLine": (r or {}).get("quotaLine"), "pollsBefore": (r0 or {}).get("lastResponseMs"),
                **({} if ok else {"error": f"checks {checks}"})}

    def offline():
        srv.call("POST", f"/settings?aircraftRefreshS={before.get('refreshS') or 20}")  # T316: back from 180 s
        srv.call("POST", "/aircraft?select=none")
        _c, b = srv.call("GET", "/aircraft")
        spent_before = (b or {}).get("requests", 0)
        airplane(dev, True)
        srv.call("POST", "/aircraft/replay?stop=1&undulationM=none&wait=4000")
        n, nodes = dev.wait_for(FLIGHTS_OFFLINE, 20)
        png = dev.screencap("flights-offline")[0]
        code, r = srv.call("GET", "/aircraft")
        airplane(dev, False)
        spent = (r or {}).get("requests", 0) - spent_before  # offline spends no request
        ok = n is not None and (r or {}).get("state") == "offline" and spent == 0
        return {"ok": ok, "png": png, "state": (r or {}).get("state"), "message": (r or {}).get("message"), "requestsSpentOffline": spent,
                **({} if ok else {"error": f"offline line {bool(n)}, state {(r or {}).get('state')}, requests spent offline {spent}"})}

    try:
        for name, fn in (("setup", setup), ("map", mapview), ("card", card()), ("track", track), ("estimated", estimated), ("all", all_lines), ("font2", font2), ("landscape", landscape), ("slow", slow), ("offline", offline)):
            run.step(name, fn)
        # T409
        run.step("fix-ahead", lambda: fix_ahead_step(srv, dev))
        # end T409
    finally:
        srv.call("POST", "/aircraft?select=none")
        srv.call("POST", "/aircraft/replay?stop=1&undulationM=none&wait=0")
        srv.call("POST", f"/settings?aircraftRouteLines={before.get('routeLines') or 'selected'}")  # T314
        srv.call("POST", f"/settings?aircraftRefreshS={before.get('refreshS') or 20}")  # T316
        if before.get("aircraft") is not True:
            srv.call("POST", "/settings?aircraft=0")
    return run.report()


# end T311


# --- T409: the fix moved up to now under Flying -------------------------------------------------------------------------
# T409

FLIGHT_FIXTURE = os.path.join(REPO, "shared", "src", "commonTest", "resources", "gpx", "flight-past-rainier.gpx")


def fix_ahead_step(srv, dev):
    """T409 (debug build): the readout's activity set to Flying, the synthetic flight past Rainier (10 km up, 230 m/s east)
    replayed with each fix 3 s old when sent (`lagMs=3000`); GET /readout's `ahead` read: the puck drawn ahead of its fix by
    about 690 m (the age on arrival times the speed), the raw fix's age about 3 s; the camera put on the two marks at z14,
    north up, and the frame `fix-ahead` (the puck, the faint fix behind it and the line between). The replay cancelled,
    the device's fixes, the activity and the camera's follow put back in a `finally`."""
    code, st = srv.call("GET", "/settings")
    before = (st or {}).get("trackActivity") or "foot"
    try:
        srv.call("POST", "/settings?trackActivity=air")
        with open(FLIGHT_FIXTURE, "rb") as f:
            code, r = srv.call("POST", "/location/replay?rate=1&lagMs=3000", body=f.read())
        if code != 200:
            return fail(f"replay: {code} {str(r)[:300]}")
        time.sleep(6)
        code, rd = srv.call("GET", "/readout")
        a = (rd or {}).get("ahead") or {}
        fix, now, puck = a.get("fix") or {}, a.get("now") or {}, a.get("puck") or {}
        if fix and now:
            srv.call("POST", f"/camera?lat={(fix['lat'] + now['lat']) / 2:.6f}&lon={(fix['lon'] + now['lon']) / 2:.6f}&zoom=14&bearing=0")
        time.sleep(1.2)
        png = dev.screencap("fix-ahead")[0]
        code, rd2 = srv.call("GET", "/readout")
        a2 = (rd2 or {}).get("ahead") or {}
        p2 = a2.get("puck") or {}
        checks = {
            "flying": a.get("flying") is True, "moved": a.get("moved") is True,
            "puckAhead": p2.get("ahead") is True,
            "puckNear690": 600 <= (p2.get("extrapolatedM") or 0) <= 800,
            "arrivalAgeNear3s": 2900 <= (p2.get("fixAgeMs") or 0) <= 3500,
            "fixAgeNow": 2900 <= (a2.get("fixAgeMs") or 0) <= 4600,
        }
        ok = all(checks.values())
        return {"ok": ok, "png": png, "checks": checks, "ahead": a2, "fixAges": (rd2 or {}).get("fixAges"),
                **({} if ok else {"error": f"checks {checks}"})}
    finally:
        srv.call("DELETE", "/location/replay")
        srv.call("POST", "/location?device=1")
        srv.call("POST", f"/settings?trackActivity={before}")


# end T409


# --- T312: the Horizon view's Flights layer ----------------------------------------------------------------------------
# T312

SKY_RANGE_ROW = "^Sky range$"
FLIGHTS_TOGGLE = "^(✓ )?Flights$"


def horizon_flights_step(dev):
    """T312, in the release build by taps: Settings > Navigation and tracking scrolled to Sky range (the frame
    `sky-range-row`); then airplane mode on (no request leaves) and Settings > Data and storage > Flight tracking On (T370); the
    map's "Horizon" segment opens the Horizon view, whose toggles now include Flights (the frame `horizon-flights`) and
    whose Flights section says "No flight data: offline" (`horizon-flights-offline`, scrolled to it); the view's "Map"
    segment closes it. Flight tracking Off and airplane mode off again in a `finally`."""
    t0 = time.time()
    out = {"frames": {}}
    errors = []
    turned_on = False
    try:
        close_sheet(dev)
        open_settings(dev, "Navigation and tracking", "^Route snap$")
        row, nodes = scroll_row(dev, SKY_RANGE_ROW, swipes=30)
        if not row:
            raise RuntimeError(f"no Sky range row (texts: {dev.texts(nodes)[-20:]})")
        out["skyRangeChoices"] = [t for t in dev.texts(nodes) if t in ("Overhead", "Near", "All", "✓ Overhead", "✓ Near", "✓ All")]
        out["frames"]["skyRange"] = dev.screencap("sky-range-row")[0]
        close_sheet(dev)
        airplane(dev, True)
        open_settings(dev, *FLIGHTS_PAGE)
        row, nodes = scroll_row(dev, FLIGHTS_ROW)
        on = row_on(dev, row, nodes, "^Flight tracking: Refresh$") if row else None
        if not on:
            raise RuntimeError("no On choice on the Flight tracking row")
        dev.tap(on)
        turned_on = True
        close_sheet(dev)
        n, nodes, backs = back_until(dev, HORIZON_SEGMENT)
        if not n:
            raise RuntimeError(f"no Horizon segment on the map (texts: {dev.texts(nodes)[:25]})")
        dev.tap(n)
        n, nodes = dev.wait_for(FLIGHTS_TOGGLE, 15)
        if not n:
            errors.append(f"no Flights toggle with Flight tracking on (texts: {dev.texts(nodes)[:25]})")
        time.sleep(3)
        nodes = dev.nodes()
        out["toggles"] = sorted({re.sub(r"^✓ ", "", t) for t in horizon_toggles(dev, nodes)})
        out["frames"]["horizon"] = dev.screencap("horizon-flights")[0]
        w, h, _d = screen(dev)
        line = None
        for _ in range(6):
            texts = dev.texts(nodes)
            line = next((t for t in texts if t in ("No flight data: offline", "Getting flight data") or re.match(r"^\d+ flights? ", t)), None)
            if line and dev.find("^Flights$", nodes):
                break
            dev.shell("input", "swipe", str(w // 2), str(h * 8 // 10), str(w // 2), str(h * 6 // 10), "700")
            time.sleep(1.2)
            nodes = dev.nodes()
        out["flightsLine"] = line
        out["frames"]["offline"] = dev.screencap("horizon-flights-offline")[0]
        if not line:
            errors.append("no Flights section line in the Horizon view")
        back = dev.find(MAP_SEGMENT, dev.nodes())
        if back:
            dev.tap(back)
            time.sleep(1)
    except Exception as e:
        errors.append(f"{type(e).__name__}: {e}")
    finally:
        airplane(dev, False)
        if turned_on:
            try:
                close_sheet(dev)
                open_settings(dev, *FLIGHTS_PAGE)
                row, nodes = scroll_row(dev, FLIGHTS_ROW)
                stop = dev.find("^Flight tracking: Refresh$", nodes) if row else None
                offs = [x for x in nodes if row and x["text"] == "Off" and x["bounds"] and row["bounds"][1] < x["bounds"][1] < (stop["bounds"][1] if stop else 10 ** 6)]
                if offs:
                    dev.tap(offs[0])
                    out["restored"] = "Flight tracking off"
                else:
                    errors.append("could not turn Flight tracking off again")
                close_sheet(dev)
            except Exception as e:
                errors.append(f"restore: {type(e).__name__}: {e}")
    out["seconds"] = round(time.time() - t0, 1)
    png = out["frames"].get("horizon")
    return {"ok": not errors, **out, **({"png": png} if png else {}), **({"error": "; ".join(errors)} if errors else {})}


def part_horizonflights(args):
    """T312 (debug build): the Horizon view's Flights layer on T311's replay fixture, from the emulator's fix at
    Paradise: the plot with dots, tails and names (frame `horizon-flights-plot`), the Flights list (`horizon-flights-list`),
    the nearest flight picked as a tap does with its card in the view (`horizon-flights-card`), the list at font scale
    2.0 (`horizon-flights-font2`) and in landscape (`horizon-flights-landscape`); T327: the same flights in the Panorama view
    turned to the closest low in the sky by its target (`panorama-flights`). Checks from GET /horizon: at least five
    flights listed, one hollow or more, the credit shown, the card open. Every setting, the font scale and the rotation
    put back."""
    srv = DebugServer(args.port, args.serial)
    out_dir = os.path.abspath(args.out)
    os.makedirs(out_dir, exist_ok=True)
    dev = firstrun.Device(args.serial, out_dir)
    run = Run(dev)
    before = {}

    def horizon():
        return srv.call("GET", "/horizon")[1] or {}

    def to_list():
        # From the top of the scrolling area, small slow swipes until the Flights section's count line stands high in it.
        srv.call("POST", "/horizon?scroll=0")
        time.sleep(1.0)
        for _ in range(12):
            nodes = dev.nodes()
            # The screen as laid out now (screen() reads the unrotated size; landscape turns it).
            w = max((x["bounds"][2] for x in nodes if x["bounds"]), default=1080)
            h = max((x["bounds"][3] for x in nodes if x["bounds"]), default=2400)
            title = [x for x in nodes if x["text"] == "Horizon view" and x["bounds"]]  # T325: the heading has no Close now
            under = min((x["bounds"][3] for x in title), default=int(h * 0.5))  # the heading's bottom: the scroll area starts there
            # The count line high in the scroll area, so rows show under it (landscape's pane is short above the switch).
            counted = any(re.match(r"^\d+ flights? |^No flight", x["text"] or "") and x["bounds"] and x["bounds"][1] < under + h * 0.25 for x in nodes)
            if counted:
                return
            # Inside the scroll area, above the switch fixed at the pane's bottom (landscape's pane is short); slow: no fling.
            y0 = int(under + (h * 0.78 - under) * 0.8)
            dev.shell("input", "swipe", str(w * 3 // 4), str(y0), str(w * 3 // 4), str(y0 - h * 13 // 100), "1200")
            time.sleep(1.0)

    def setup():
        code, st = srv.call("GET", "/settings")
        before["aircraft"] = (st or {}).get("aircraft")
        before["font"] = dev.shell("settings", "get", "system", "font_scale", check_ok=False).strip()
        before["accel"] = dev.shell("settings", "get", "system", "accelerometer_rotation", check_ok=False).strip()
        before["rotation"] = dev.shell("settings", "get", "system", "user_rotation", check_ok=False).strip()
        with open(REPLAY_FIXTURE, "rb") as f:
            srv.call("POST", f"/aircraft/replay?name=rainier-replay&undulationM={REPLAY_UNDULATION_M}&wait=3500", body=f.read())
        srv.call("POST", "/horizon?flights=1&skyRange=all")
        srv.call("POST", "/horizon/ui?open=1")
        srv.call("GET", "/horizon?wait=180000")
        time.sleep(25)  # some polls, so the tails grow
        r = horizon()
        f = r.get("flights") or {}
        ok = (f.get("listed") or 0) >= 5
        return {"ok": ok, "listed": f.get("listed"), "state": f.get("state"), **({} if ok else {"error": f"flights {str(f)[:300]}"})}

    def plot():
        r = horizon()
        d = r.get("drawn") or {}
        f = r.get("flights") or {}
        png = dev.screencap("horizon-flights-plot")[0]
        checks = {"dots": len(d.get("flightsDrawn") or []) >= 5, "hollow": (f.get("hollow") or 0) >= 1, "named": len(d.get("flightNames") or []) >= 1,
                  "tails": (d.get("flightTailPoints") or 0) >= 10, "credit": bool(d.get("creditShown")), "button": "flights" in (d.get("buttons") or [])}
        ok = all(checks.values())
        return {"ok": ok, "png": png, "checks": checks, "names": d.get("flightNames"), "peaks": d.get("peaksDrawn"),
                "flights": [[a.get("label"), a.get("elevationDeg"), a.get("hidden"), a.get("stale")] for a in f.get("aircraft") or []],
                **({} if ok else {"error": f"checks {checks}"})}

    def listing(name="horizon-flights-list"):
        def fn():
            to_list()
            png = dev.screencap(name)[0]
            texts = dev.texts(dev.nodes())
            line = next((t for t in texts if re.match(r"^\d+ flights? ", t)), None)
            ok = line is not None
            return {"ok": ok, "png": png, "line": line, **({} if ok else {"error": f"no count line (texts: {texts[:25]})"})}
        return fn

    def card():
        f = horizon().get("flights") or {}
        a = (f.get("aircraft") or [{}])[0]
        srv.call("POST", f"/horizon?flight={a.get('hex')}")
        time.sleep(1.5)
        png = dev.screencap("horizon-flights-card")[0]
        d = horizon().get("drawn") or {}
        nodes = dev.nodes()
        ok = d.get("flightCard") is True and dev.find("^Close$", nodes) is not None
        srv.call("POST", "/horizon?flight=none")
        return {"ok": ok, "png": png, "picked": a.get("label"), **({} if ok else {"error": f"card {d.get('flightCard')}"})}

    def panorama():
        # T327: the same flights in the Panorama view, turned to the closest one by its target (its card up): dots, tails
        # and names through the lens, the credit in the plot's corner; then back to the Horizon view for the steps after.
        srv.call("POST", "/horizon/switch?to=panorama")
        srv.call("GET", "/panorama?wait=60000")
        time.sleep(3)
        p = srv.call("GET", "/panorama")[1] or {}
        aircraft = (((p.get("layers") or {}).get("flights") or {}).get("aircraft")) or []
        # The closest flight low in the sky (2 to 30 degrees up), so the view holds the skyline and several flights.
        low = [a for a in aircraft if 2 <= a[3] <= 30] or aircraft
        if low:
            srv.call("POST", f"/panorama?target=flight:{low[0][0]}")
        time.sleep(1.5)
        p = srv.call("GET", "/panorama")[1] or {}
        png = dev.screencap("panorama-flights")[0]
        fl = (p.get("layers") or {}).get("flights") or {}
        t = p.get("target") or {}
        checks = {"listed": (fl.get("listed") or 0) >= 5, "onView": len(fl.get("onView") or []) >= 1, "named": len(fl.get("names") or []) >= 1,
                  "credit": bool(fl.get("credit")), "target": t.get("kind") == "flight" and t.get("onView") is True,
                  "card": ((p.get("drawn") or {}).get("flightCard")) is True, "poller": "horizon" in (p.get("aircraftOwners") or [])}
        ok = all(checks.values())
        srv.call("POST", "/panorama?target=none")
        srv.call("POST", "/horizon/switch?to=horizon")
        time.sleep(2)
        return {"ok": ok, "png": png, "checks": checks, "names": fl.get("names"), "target": t, **({} if ok else {"error": f"checks {checks}"})}

    def font2():
        dev.shell("settings", "put", "system", "font_scale", "2.0")
        time.sleep(3)
        r = listing("horizon-flights-font2")()
        dev.shell("settings", "put", "system", "font_scale", before.get("font") or "1.0")
        time.sleep(2)
        return r

    def landscape():
        dev.shell("settings", "put", "system", "accelerometer_rotation", "0")
        dev.shell("settings", "put", "system", "user_rotation", "1")
        time.sleep(4)
        r = listing("horizon-flights-landscape")()
        dev.shell("settings", "put", "system", "user_rotation", before.get("rotation") if before.get("rotation") not in ("", "null") else "0")
        if before.get("accel") not in ("", "null", None):
            dev.shell("settings", "put", "system", "accelerometer_rotation", before["accel"])
        time.sleep(3)
        return r

    try:
        for name, fn in (("setup", setup), ("plot", plot), ("list", listing()), ("card", card), ("panorama", panorama), ("font2", font2), ("landscape", landscape)):
            run.step(name, fn)
    finally:
        srv.call("POST", "/horizon?flight=none")
        srv.call("POST", "/horizon/ui?open=0")
        srv.call("POST", "/aircraft/replay?stop=1&undulationM=none&wait=0")
        if before.get("aircraft") is not True:
            srv.call("POST", "/settings?aircraft=0")
    return run.report()


# end T312

# --- features (a) -----------------------------------------------------------------------------------------------

# T353: the features part's steps in order, and its two halves (the owner, 2026-11-23: the part had outgrown its 1500 s
# ceiling): --features-half map runs install-map to drive, sky the sky views from horizon on; T473: routes the route build
# under the download's notification (route-build-notified, about 620 s, the sweep's part features-routes: the map half had no
# room under its 2100 s ceiling, and at the sky half's end the emulator's growth over both reached the guard's 12 GB); each
# half starts with install-map, and every other step is in exactly one half (a new step named in neither FEATURES_SKY nor
# FEATURES_ROUTES goes to map).
FEATURE_STEPS = ("install-map", "search", "route-to", "route", "routes-list", "route-name", "waypoint", "track", "two-tracks", "track-pick", "gpx", "share-gpx",
                 "sync", "sync-sheet", "share", "settings", "search-tiles", "area-routes", "search-cache", "roads-row", "long-route", "kept-folder", "cells-resume", "volume-zoom", "settings-from-views", "settings-search", "refresh-limit", "around-held", "open-with", "drive", "horizon", "horizon-down", "panorama", "panorama-list", "flights",
                 "horizonflights", "peaks-tiles", "viewshed", "peaks-online", "peaks-viewed", "position-agree", "settings-mirrors", "sky-agree", "route-build-notified", "drive-names", "route-screen", "background-work", "route-fit", "route-avoided", "route-grade", "route-map-switch", "panorama-camera", "panorama-1x", "view-marker", "peak-names-level", "sky-names", "nav-drive-time", "nav-landscape", "nav-reroute", "summit-log", "sky-first-second", "view-height", "panorama-height", "view-location", "sky-water", "gnss")  # T531: view-location; T535: gnss; T547: sky-water; T515: peak-names-level; T514: sky-names; T507: summit-log; T519: nav-reroute; T518: nav-landscape; T502: route-grade; T516: nav-drive-time; T510: view-marker; T505: open-with (after around-held); T503: settings-search; T500: panorama-1x; T497: panorama-camera; T480: route-avoided; T485: route-fit; T478: background-work; T479: route-screen; T470: settings-from-views; T476: drive-names; T475: around-held; T473: route-build-notified; T430: sky-agree; T377: search-tiles; T380: kept-folder; T422: track-pick; T378: peaks-tiles; T396: viewshed; T403: peaks-online; T408: horizon-down; T425: peaks-viewed; T429: position-agree; T431: settings-mirrors; T432: area-routes; T439: search-cache; T434: roads-row; T448: long-route; T443b: cells-resume; T471: volume-zoom; T443d: refresh-limit
FEATURES_SKY = ("horizon", "horizon-down", "panorama", "panorama-list", "flights", "horizonflights", "peaks-tiles", "viewshed", "peaks-online", "peaks-viewed", "position-agree", "settings-mirrors", "sky-agree", "panorama-camera", "panorama-1x", "view-marker", "peak-names-level", "sky-names", "sky-first-second", "view-height", "panorama-height", "view-location", "sky-water", "gnss")  # T497; T500; T510; T515; T514; T547; T535; T531
FEATURES_ROUTES = ("route-build-notified", "drive-names", "route-screen", "background-work", "route-fit", "route-avoided", "route-grade", "route-map-switch", "nav-drive-time", "nav-landscape", "nav-reroute", "summit-log")  # T473; T476; T479; T478; T485; T480; T502; T516; T518; T519; T507
# T492: the steps that start the app's process themselves (a cold start, or tile_area_fixture's, before anything that leans
# on a process an earlier step left): before each, the sweep's emulator is rebooted when it is past the reboot line
# (Run.step). A step that only taps on what is on screen is never one. A new step that cold-starts a build at its start
# goes here; test_android_ui.py's T492 block checks each name is a step that does.
REBOOT_BEFORE_STEPS = ("search-tiles", "area-routes", "search-cache", "roads-row", "long-route", "cells-resume", "volume-zoom",
                       "settings-from-views", "around-held", "peaks-tiles", "viewshed", "peaks-online", "peaks-viewed",
                       "position-agree", "settings-mirrors", "sky-agree", "route-build-notified", "drive-names", "route-screen",
                       "background-work", "route-fit", "route-avoided", "route-grade", "route-map-switch", "panorama-camera", "panorama-1x", "settings-search", "view-marker", "peak-names-level", "sky-names", "open-with", "nav-drive-time", "nav-landscape", "nav-reroute", "summit-log", "sky-first-second", "view-height", "panorama-height", "view-location", "sky-water", "gnss")  # T531: view-location; T535: gnss; T547: sky-water; T515: peak-names-level; T514: sky-names; T507: summit-log; T502: route-grade; T497: panorama-camera; T500: panorama-1x; T503 (its place in FEATURE_STEPS: after settings-from-views); T510; T505; T516; T518; T519


def feature_half(half):
    """T353: the step names a --features-half runs, in order: all ("" or "all"), "map", "sky" or (T473) "routes"."""
    if half in ("", "all"):
        return FEATURE_STEPS
    if half == "sky":
        return ("install-map",) + FEATURES_SKY
    if half == "routes":
        return ("install-map",) + FEATURES_ROUTES
    if half == "map":
        return tuple(s for s in FEATURE_STEPS if s not in FEATURES_SKY and s not in FEATURES_ROUTES)
    raise ValueError(f"--features-half is all, map, sky or routes, not {half!r}")


def feature_steps_unknown(names, half):
    """T560: the names of a --feature-steps list that are no step of the half: the part would skip each without a word."""
    return [n for n in names.split(",") if n not in feature_half(half)] if names else []


def part_features(args):
    dev = device(args, "")
    run = Run(dev, reboot_before=REBOOT_BEFORE_STEPS)  # T492
    st = {}

    def setup():
        release_with_pack(dev, args)
        r = map_settled(dev, "map")
        return {"ok": r["ok"], "contourShare": r.get("contourShare"), "png": r.get("png"), **({"error": r["error"]} if not r["ok"] else {})}

    def search():
        dev.shell("input", "tap", *map(str, search_box(dev)))
        time.sleep(1)
        type_text(dev, "Panorama")
        hit, nodes = dev.wait_for("^Panorama Point$", 20)
        if not hit:
            return fail("no 'Panorama Point' in the results", texts=dev.texts(nodes)[:20])
        results = [t for t in dev.texts(nodes) if "·" in t and "OpenStreetMap" not in t][:4]
        dev.tap(hit)
        time.sleep(3)
        return {"results": results}

    def route():
        clear_search(dev)
        shots = {}
        line, via = plan_and_keep(dev, shots=shots, export=True)
        st["route"] = line
        # T105: the step's screenshot is the route card with its line (before Save); the kept trip's line is in
        # route-kept. Before, the screenshot came after Done, which closes the trip and its line by design.
        drawn = shots.get("routeLinePx", 0) >= 150 and shots.get("tripLinePx", 0) >= 150
        saved = shots.get("export", {}).get("ok")  # T219: the card's Export GPX, the system's dialog, the file
        field = (shots.get("naming") or {}).get("field")
        st["autoName"] = field  # T423: Save with the field untouched keeps it (routes-list reads it in the list)
        ok = drawn and saved and bool(field and " to " in field)
        return {"ok": ok, "card": line, "via": via, "png": shots.get("routePng"), **shots,
                **({} if ok else {"error": f"route line not drawn (route {shots.get('routeLinePx')}, kept {shots.get('tripLinePx')} samples)" if not drawn
                                  else f"the card's Export GPX: {shots.get('export', {}).get('error')}" if not saved
                                  else f"the name field after Save holds {field!r}, not an automatic 'A to B'"})}

    def route_name():
        # T423: a route kept under a name typed in Save's field lists under that name.
        clear_search(dev)
        hide_keyboard(dev)
        shots = {}
        new = "Paradise ridge walk"
        plan_and_keep(dev, a=PARADISE, b=(46.7950, -121.7330), shots=shots, name=new)
        names = []
        rows, png = routes_list(dev, names)
        naming = shots.get("naming") or {}
        ok = new in names and naming.get("fieldAfterTyping") == new
        return {"ok": ok, "naming": naming, "names": names, "png": naming.get("namingPng"), "listPng": png,
                **({} if ok else {"error": f"{new!r} not in the Routes list's names {names} (field {naming.get('fieldAfterTyping')!r})"})}

    def route_to():
        # T114: Route to here from the GPS fix, one long-press and one tap; the card names "From: Your location". Before
        # the route step: Keep's trip fit leaves its padding on the camera (trips/Trips.kt), which moves the map's
        # centre and so where a long-press lands after it.
        hide_keyboard(dev)
        return route_to_here(dev)

    def trips():
        names = []
        rows, png = routes_list(dev, names)
        # T219: the row prints the card's figures, and the route is called after its two ends.
        ok = any(r.startswith(st.get("route", "?")) for r in rows)
        named = any(n and " to " in n for n in names) and (st.get("autoName") is None or st["autoName"] in names)  # T423: the field's name kept
        return {"ok": ok and named, "rows": rows, "names": names, "png": png,
                **({} if ok and named else {"error": "the kept route is not in the Routes list" if not ok else f"the kept route has no place-to-place name: {names}"})}

    def waypoint():
        # T91: a waypoint with no recording: long-press the map, "Waypoint here", the sheet opens to name it.
        hide_keyboard(dev)
        w, h, _ = screen(dev)
        long_press(dev, w // 2, h * 11 // 20)
        here, nodes = dev.wait_for("^Waypoint here$", 10)
        if not here:
            return fail("no long-press card", texts=dev.texts(nodes)[:20])
        dev.tap(here)
        sheet, nodes = dev.wait_for("^Rename$", 10)
        png = dev.screencap("waypoint")[0]
        name = next((t for t in dev.texts(nodes) if re.match(r"^Waypoint \d+$", t)), None)
        if not sheet:
            return fail("no waypoint sheet after Waypoint here", name=name, png=png)
        dev.tap_text("^Close$")
        time.sleep(1)
        # T399: a long-press on that waypoint opens the card named after it, with its Rename and Delete under the name
        # (the owner found no Delete there); Rename opens the sheet to rename it, Delete removes it. Release build: taps only.
        out = {"name": name, "png": png}

        def card(title):
            long_press(dev, w // 2, h * 11 // 20)
            return dev.wait_for("^" + re.escape(title) + "$", 10)

        title, nodes = card(f"Waypoint, {name}")
        out["longpressPng"] = dev.screencap("waypoint-longpress")[0]
        texts = dev.texts(nodes)
        out["card"] = texts[:12]
        if not title or not dev.find("^Rename$", nodes) or not dev.find("^Delete$", nodes):
            close_overlays(dev, 1)
            return fail(f"the long-press card on {name} does not read 'Waypoint, {name}' with Rename and Delete", **out)
        dev.tap(dev.find("^Rename$", nodes))
        field, nodes = dev.wait_for("^" + re.escape(name) + "$", 10)
        if not field or not dev.find("^Close$", nodes):
            return fail("no waypoint sheet after the card's Rename", **out)
        dev.tap(field)
        dev.shell("input", "keyevent", "KEYCODE_MOVE_END")
        for _ in range(len(name) + 2):
            dev.shell("input", "keyevent", "KEYCODE_DEL")
        new = "Lookout"
        type_text(dev, new)
        hide_keyboard(dev)
        dev.tap_text("^Rename$", timeout=5)
        time.sleep(1)
        dev.tap_text("^Close$", timeout=5)
        time.sleep(1)
        renamed, nodes = card(f"Waypoint, {new}")
        out["renamed"] = bool(renamed)
        if not renamed:
            close_overlays(dev, 1)
            return fail(f"the card does not read 'Waypoint, {new}' after Rename", texts=dev.texts(nodes)[:12], **out)
        dev.tap(dev.find("^Delete$", nodes))
        time.sleep(1.5)
        # Deleted: the same press finds no waypoint (the card opens for the point, named after nothing there).
        again, nodes = card("Waypoint here")
        gone = again is not None and not dev.find(r"^Waypoint, ", nodes)
        out["deleted"] = gone
        out["afterDelete"] = dev.texts(nodes)[:6]
        if again:
            dev.tap_text("^Cancel$", timeout=5)
        return {"ok": gone, **out, **({} if gone else {"error": f"the waypoint is still under the press after Delete: {dev.texts(nodes)[:6]}"})}

    def track():
        # T423: renamed halfway by a tap on its name on the panel; the recording goes on, and the list has the new name.
        rec = {}
        new = "Track at Paradise"  # parse_track_rows reads rows by their "Track " start
        pts = record_track(dev, walk(*PARADISE, 46.7950, -121.7330, 12), out=rec, rename=new)
        rows = track_rows(dev)
        renamed = rec.get("rename") or {}
        listed = bool(rows) and rows[0][0] == new
        ok = bool(rows) and (pts or 0) >= 8 and renamed.get("ok") and listed
        st["track"] = rows[0] if rows else None
        return {"ok": ok, "pointsWhileRecording": pts, "tracks": rows[:3], "rename": renamed, "png": renamed.get("renamedPng"),
                **({} if ok else {"error": "no track with at least 8 points" if (pts or 0) < 8 or not rows
                                  else renamed.get("error") or f"the list's first track is {rows[0][0]!r}, not {new!r}"})}

    def two_tracks():
        # T262: a second recording leaves the first on the map: the list has both, newest first, and both read Shown.
        # T272: this one ends through the notification: Pause, then Resume and Finish; Finish saves.
        notif = {}
        pts = record_track(dev, walk(46.7880, -121.7280, 46.7872, -121.7290, 10), finish_via="notification", out=notif)
        nodes = tracks_list(dev)
        texts = dev.texts(nodes)
        rows = parse_track_rows(texts)
        states = track_states(texts)
        png = dev.screencap("tracks-two-shown")[0]
        ok = len(rows) >= 2 and states[:2] == ["Shown", "Shown"] and "Hidden" not in states
        return {"ok": ok, "pointsWhileRecording": pts, "tracks": rows[:3], "states": states[:3], "png": png, "notification": notif,
                **({} if ok else {"error": "the list does not read two tracks, both Shown"})}

    def track_pick():
        # T422: a saved track picked from Tracks and routes moves the map to it, above its card (frame `track-pick`, the
        # card's "Zoom to track" on screen); the map dragged away (`track-panned`), then "Zoom to track" brings it back
        # (`track-zoom`). Back closes the card. Release build: taps only; the frames are what shows the track whole.
        nodes = tracks_list(dev)
        row = dev.find(r"^\W*Track ", nodes)
        if not row:
            return fail("no track row in Tracks and routes", texts=dev.texts(nodes)[:20])
        name = row["text"].split("\n")[0].strip()
        dev.tap(row)
        button, nodes = dev.wait_for("^Zoom to track$", 10)
        if not button:
            return fail("no 'Zoom to track' on the track's card after the pick", texts=dev.texts(nodes)[:20])
        time.sleep(2)
        out = {"track": name, "png": dev.screencap("track-pick")[0]}
        w, h, _ = screen(dev)
        for _ in range(3):
            dev.shell("input", "swipe", str(w * 4 // 5), str(h // 3), str(w // 5), str(h // 3), "300")
            time.sleep(0.5)
        time.sleep(1)
        out["pannedPng"] = dev.screencap("track-panned")[0]
        button, nodes = dev.wait_for("^Zoom to track$", 5)
        if not button:
            return fail("the card's 'Zoom to track' went away after the drag", **out)
        dev.tap(button)
        time.sleep(2)
        out["zoomPng"] = dev.screencap("track-zoom")[0]
        dev.shell("input", "keyevent", "KEYCODE_BACK")  # T277: Back closes the profile first
        time.sleep(1)
        closed = not dev.find("^Zoom to track$", dev.nodes())
        return {"ok": closed, **out, "closed": closed, **({} if closed else {"error": "Back left the track's card open"})}

    def gpx():
        # T219: a row's overflow, Export GPX, the system's save dialog; "GPX" in the row before it.
        nodes = tracks_list(dev)
        old = dev.find("^GPX$", nodes)
        if old:
            dev.tap(old)
            n, _ = dev.wait_for(r"^Saved .*\.gpx$", 15)
            return {"ok": bool(n), "message": n and n["text"], **({} if n else {"error": "no 'Saved ....gpx' line"})}
        dev.tap(dev.find("^More actions for ", nodes))
        dev.wait_for("^Export GPX$", 5)
        png = dev.screencap("tracks-row-overflow")[0]
        dev.tap_text("^Export GPX$", timeout=5)
        return {**save_dialog(dev, "track"), "png": png}

    def share_gpx():
        # T272: a row's Share GPX opens the system's share sheet on the one file (its chooser screencapped), Back closes it.
        nodes = tracks_list(dev)
        dev.tap(dev.find("^More actions for ", nodes))
        dev.tap_text("^Share GPX$", timeout=5)
        n, nodes = dev.wait_for(r"(?i)^Sharing 1 file$|\.gpx$|^Share GPX$", 15)
        png = dev.screencap("share-gpx-chooser")[0]
        chooser = next((x["pkg"] for x in nodes if x.get("pkg") and x["pkg"] != PACKAGE and "systemui" not in x["pkg"]), None)
        file_name = next((t for t in dev.texts(nodes) if t.endswith(".gpx")), None)
        close_overlays(dev, 1)
        ok = bool(n) and bool(chooser)
        return {"ok": ok, "chooser": chooser, "file": file_name, "png": png,
                **({} if ok else {"error": "no share sheet after Share GPX", "texts": dev.texts(nodes)[:20]})}

    def sync():
        if not args.server:
            return {"ok": True, "skipped": "no --server"}
        close_tracks(dev)
        line = set_server(dev, args.server)
        if not line or not line.startswith("Connected"):
            return fail(f"Settings > Sources: {line}")
        nodes = tracks_more(dev)
        dev.tap(dev.find("^Sync now$", nodes))
        n, nodes = dev.wait_for(r"^(Synced with|Sync failed|.*(failed|error|refused).*)", 60)
        ok = bool(n) and n["text"].startswith("Synced with")
        return {"ok": ok, "settings": line, "result": n and n["text"], **({} if ok else {"error": n["text"] if n else "no sync result"})}

    def sync_sheet():
        nodes = tracks_more(dev)
        dev.tap(dev.find("^Sync status$", nodes))
        n, nodes = dev.wait_for("^This device$", 10)
        texts = dev.texts(nodes)
        line = next((t for t in texts if re.search(r"\d+ operations", t) and "tracks" in t), None)
        close_sheet(dev)
        return {"ok": bool(line), "thisDevice": line, **({} if line else {"error": "no 'This device' line in the sync sheet"})}

    def share():
        nodes = tracks_more(dev)
        dev.tap(dev.find("^Share$", nodes))
        n, nodes = dev.wait_for(CODE.pattern, 20)
        png = dev.screencap("share")[0]
        details = dev.find(r"Details$", nodes)  # T220: the address list folds under "Details"
        if details:
            dev.tap(details)
            nodes = dev.nodes()
        addr = next((t for t in dev.texts(nodes) if t.startswith("Address:")), None)
        close_sheet(dev)
        return {"ok": bool(n), "codeShape": bool(n), "address": bool(addr), "png": png,
                **({} if n else {"error": "no 16-character code on the Share screen"})}

    def settings():
        close_tracks(dev)
        # T103: the sheet opens on its groups; Data and storage holds Sources.
        dev.tap_text("^Settings$")
        _n, nodes = dev.wait_for("^Data and storage$", 10)
        missing = [w for w in SETTINGS_GROUPS if w not in dev.texts(nodes)]
        png = dev.screencap("settings")[0]
        close_sheet(dev)
        if "Sources" not in dev.texts(open_settings(dev)):
            missing.append("Sources")
        close_sheet(dev)
        return {"ok": not missing, "png": png, **({"error": f"missing {missing}"} if missing else {})}

    half = feature_half(getattr(args, "features_half", "all"))  # T353; test_android_ui.py checks FEATURE_STEPS is this list
    for name, fn in (("install-map", setup), ("search", search), ("route-to", route_to), ("route", route), ("routes-list", trips), ("route-name", route_name),  # T423
                     ("waypoint", waypoint), ("track", track), ("two-tracks", two_tracks), ("track-pick", track_pick), ("gpx", gpx), ("share-gpx", share_gpx), ("sync", sync), ("sync-sheet", sync_sheet), ("share", share),
                     ("settings", settings), ("search-tiles", lambda: search_tiles_step(dev, args)),  # T377
                     ("area-routes", lambda: area_routes_step(dev, args)),  # T432
                     ("search-cache", lambda: search_cache_step(dev, args)),  # T439
                     ("roads-row", lambda: roads_row_step(dev, args)),  # T434
                     ("long-route", lambda: long_route_step(dev, args)),  # T448
                     ("kept-folder", lambda: kept_folder_step(dev)),  # T380
                     ("cells-resume", lambda: cells_resume_step(dev, args)),  # T443b
                     ("volume-zoom", lambda: volume_zoom_step(dev, args)),  # T471
                     ("settings-from-views", lambda: settings_from_views_step(dev, args)),  # T470
                     ("settings-search", lambda: settings_search_step(dev, args)),  # T503
                     ("refresh-limit", lambda: refresh_limit_step(dev)),  # T443d
                     ("around-held", lambda: around_held_step(dev, args)),  # T475
                     ("open-with", lambda: open_with_step(dev, args)),  # T505
                     ("drive", lambda: drive_step(dev, args)),
                     ("horizon", lambda: horizon_step(dev)),
                     ("horizon-down", lambda: horizon_down_step_t499(dev, args)),  # T408; T499: the debug build's part after it
                     ("panorama", lambda: panorama_step(dev)),  # T326
                     ("panorama-list", lambda: panorama_list_step(dev)),  # T344
                     ("flights", lambda: flights_step(dev)),  # T311: flights
                     ("horizonflights", lambda: horizon_flights_step(dev)),  # T312
                     ("peaks-tiles", lambda: peaks_tiles_step(dev, args)),  # T378
                     ("viewshed", lambda: viewshed_step(dev, args)),  # T396
                     ("peaks-online", lambda: peaks_online_step(dev, args)),  # T403
                     ("peaks-viewed", lambda: peaks_viewed_step(dev, args)),  # T425
                     ("position-agree", lambda: position_agree_step(dev, args)),  # T429
                     ("settings-mirrors", lambda: settings_mirrors_step(dev, args)),  # T431
                     ("sky-agree", lambda: sky_agree_step(dev, args)),  # T430
                     ("route-build-notified", lambda: route_build_notified_step(dev, args)),  # T473: the routes half
                     ("drive-names", lambda: drive_names_step(dev, args)),  # T476: the routes half
                     ("route-screen", lambda: route_screen_step(dev, args)),  # T479: the routes half
                     ("background-work", lambda: background_work_step(dev, args)),  # T478: the routes half
                     ("route-fit", lambda: route_fit_step(dev, args)),  # T485: the routes half
                     ("route-avoided", lambda: route_avoided_step(dev, args)),  # T480: the routes half
                     ("route-grade", lambda: route_grade_step(dev, args)),  # T502: the routes half
                     ("route-map-switch", lambda: route_map_switch_step(dev, args)),  # T578a: the routes half
                     ("panorama-camera", lambda: panorama_camera_step(dev, args)),  # T497: the sky half
                     ("panorama-1x", lambda: panorama_1x_step(dev, args)),  # T500: the sky half
                     ("view-marker", lambda: view_marker_step(dev, args)),  # T510: the sky half
                     ("peak-names-level", lambda: peak_names_level_step(dev, args)),  # T515: the sky half
                     ("sky-names", lambda: sky_names_step(dev, args)),  # T514: the sky half
                     ("nav-drive-time", lambda: nav_drive_time_step(dev, args)),  # T516: the routes half
                     ("nav-landscape", lambda: nav_landscape_step(dev, args)),  # T518: the routes half
                     ("nav-reroute", lambda: nav_reroute_step(dev, args)),  # T519: the routes half
                     ("summit-log", lambda: summit_log_step(dev, args)),  # T507: the routes half
                     ("sky-first-second", lambda: sky_first_second_step(dev, args)),  # T534: the sky half, before view-height
                     ("view-height", lambda: view_height_step(dev, args)),  # T533: the sky half, before panorama-height
                     ("panorama-height", lambda: panorama_height_step(dev, args)),  # T532: the sky half, before view-location
                     ("view-location", lambda: view_location_step(dev, args)),  # T531: the sky half, before sky-water
                     ("sky-water", lambda: sky_water_step(dev, args)),  # T547: the sky half
                     ("gnss", lambda: gnss_step(dev, args))):  # T535: the sky half
        if name != "install-map" and args.feature_steps and name not in args.feature_steps.split(","):
            continue
        if name not in half:
            continue
        run.step(name, fn)
    run.step("alive", lambda: alive_and_clean(dev))
    return run.report(apk=os.path.basename(args.apk or default_apk(dev)))


# --- upgrade in place (b) ----------------------------------------------------------------------------------------

def version_of(dev):
    out = dev.shell("dumpsys", "package", PACKAGE)
    vc = re.search(r"versionCode=(\d+)", out)
    vn = re.search(r"versionName=(\S+)", out)
    return (int(vc.group(1)) if vc else None), (vn.group(1) if vn else None)


# T267: the online tile store's move (ADR 0060 W2). Tiles in the published build's cache/online/tiles must be in
# no_backup/tiles after the upgrade, every one with its size, and the old tree gone. A release build has no run-as, so the
# store is read and the tiles planted as root (`su 0`, which the google_apis images have); the planted files get the
# cache directory's owner, group and SELinux context, as the app's own would. Without su the check is skipped and says so.
STORE_OLD = f"/data/data/{PACKAGE}/cache/online/tiles"
STORE_NEW = f"/data/data/{PACKAGE}/no_backup/tiles"
PLANT_SERVER = "upgrade.example_1"


def su(dev, cmd, timeout=120):
    """[cmd] as root through the image's su (no single quotes in it)."""
    return dev.shell(f"su 0 sh -c '{cmd}'", timeout=timeout, check_ok=False)


def has_su(dev):
    return su(dev, "id -u").strip() == "0"


def store_listing(dev, root):
    """{key: bytes} of every file under [root] but an unfinished write (.tmp)."""
    out = su(dev, f"[ -d {root} ] && find {root} -type f ! -name \"*.tmp\" -exec stat -c %s:%n {{}} +", timeout=300)
    files = {}
    for line in out.splitlines():
        size, _, path = line.strip().partition(":")
        if size.isdigit() and path.startswith(root + "/"):
            files[path[len(root) + 1:]] = int(size)
    return files


def plant_tiles(dev, n=200):
    """[n] synthetic tiles in the old store, under a server key no source uses, owned as the cache directory is (and with
    the app's modes: setgid directories, files its own)."""
    base = f"{STORE_OLD}/{PLANT_SERVER}/dem@u1/12"
    cache = f"/data/data/{PACKAGE}/cache"
    script = (f"mkdir -p {base} && i=0; while [ $i -lt {n} ]; do x=$((650 + i / 20)); y=$((1400 + i % 20)); mkdir -p {base}/$x; "
              f"head -c $((100 + i)) /dev/zero > {base}/$x/$y.png; i=$((i + 1)); done; "
              f"find {STORE_OLD}/{PLANT_SERVER} -type d -exec chmod 2700 {{}} + && find {STORE_OLD}/{PLANT_SERVER} -type f -exec chmod 600 {{}} + && "
              f"chown -R $(stat -c %u:%g {cache}) {cache}/online && chcon -R $(stat -c %C {cache}) {cache}/online && echo planted")
    return "planted" in su(dev, script, timeout=300)


def names_back(dev, names):
    """T573b: the end of a part, by a red or Ctrl-C too, that has the previous release on the phone: taken off, as it would find the public host again."""
    if names.found is not None:
        dev.adb("uninstall", PACKAGE, check_ok=False)
        print(f"[ui] the previous release was taken off {dev.serial}, before its name lookup was put back", file=sys.stderr)
        names.back()


def part_upgrade(args):
    if not args.prev_apk or not os.path.isfile(args.prev_apk):
        return fail(f"--prev-apk not found: {args.prev_apk!r} (gh release download <previous tag> -p '*x86_64.apk')")
    dev = device(args, "")
    run = Run(dev)
    st = {}
    new_apk = args.apk or default_apk(dev)
    run.no_skips = args.no_skips
    names = debug.NamesOff(dev.exe, dev.serial)  # T573b: off while the previous release is there, which reads the public map with no server set

    def old():
        names.off()
        release_with_pack(dev, args, apk=args.prev_apk)
        st["old"] = version_of(dev)
        r = map_settled(dev, "old-map")
        return {"ok": r["ok"], "version": st["old"], "png": r.get("png"), **({"error": r.get("error")} if not r["ok"] else {})}

    def data():
        # T267: tiles in the old store (planted as root), listed with the rest of it before the upgrade.
        st["su"] = has_su(dev)
        if st["su"]:
            st["planted"] = plant_tiles(dev)
            st["storeBefore"] = store_listing(dev, STORE_OLD)
        set_units(dev, "Metres")
        line, _ = plan_and_keep(dev)
        rows, _ = routes_list(dev)
        pts = record_track(dev, walk(*PARADISE, 46.7950, -121.7330, 10))
        tracks = track_rows(dev)
        close_tracks(dev)
        st.update(route=line, routes=rows, tracks=tracks)
        ok = bool(tracks) and bool(rows) and "km" in line
        return {"ok": ok, "route": line, "routes": rows, "tracks": tracks, "pointsWhileRecording": pts,
                **({} if ok else {"error": "could not create the track, the trip and the metric setting"})}

    def upgrade():
        out = dev.adb("install", "-r", new_apk, timeout=300, check_ok=False)
        if "Success" not in out:
            hint = (" (a local build has versionCode 1: build with -PdystopoVersionCode=<git rev-list --count HEAD>)"
                    if "VERSION_DOWNGRADE" in out else " (signed with another key?)" if "UPDATE_INCOMPATIBLE" in out else "")
            return fail(f"install -r: {out.strip()[-200:]}{hint}")
        names.back()
        st["new"] = version_of(dev)
        dev.adb("logcat", "-c", check_ok=False)
        open_map(dev, *PARADISE, 13, cold=True)
        return {"from": st["old"], "to": st["new"], "ok": bool(st["new"][0] and st["old"][0] and st["new"][0] > st["old"][0])}

    def survived():
        card, _ = dev.wait_for(FIRST_RUN, 6)
        r = map_settled(dev, "new-map")
        texts = dev.texts(tracks_list(dev))
        tracks, states = parse_track_rows(texts), track_states(texts)
        counts = list_counts(texts)  # T557
        close_tracks(dev)
        rows, png = routes_list(dev)
        checks = {"noFirstRunCard": card is None, "contours": r["ok"], "track": same_first_track(st["tracks"], tracks),
                  "trip": len(rows) == len(st["routes"]) and all("km" in x for x in rows), "metric": all("km" in x for x in rows),
                  "tracksShown": bool(states) and all(x == "Shown" for x in states)}  # T262: the migration shows every track
        # T267: every tile of the old store is in the new one with its size, and the old tree is gone.
        store = {"su": st.get("su")}
        if st.get("su"):
            before = st.get("storeBefore") or {}
            deadline = time.time() + 30
            while su(dev, f"[ -e {STORE_OLD} ] && echo left").strip() == "left" and time.time() < deadline:
                time.sleep(1)
            after = store_listing(dev, STORE_NEW)
            lost = sorted(k for k, b in before.items() if after.get(k) != b)
            old_left = su(dev, f"[ -e {STORE_OLD} ] && echo left").strip() == "left"
            store.update(planted=st.get("planted"), before=len(before), beforeBytes=sum(before.values()), after=len(after),
                         afterBytes=sum(after.values()), lost=len(lost), lostExamples=lost[:5], oldTreeLeft=old_left)
            checks["tilesMoved"] = bool(st.get("planted")) and bool(before) and not lost and not old_left
        else:
            store["skipped"] = "no su on this image: the store cannot be read on a release build"
        return {"ok": all(checks.values()), "checks": checks, "tracks": tracks, "states": states, "listCounts": counts, "routes": rows, "png": r.get("png"), "store": store,
                **({} if all(checks.values()) else {"error": "lost in the upgrade: " + ", ".join(k for k, v in checks.items() if not v)})}

    # T444c: the want store's import at the upgrade. Offline maps read by taps (a release build has no debug routes) after the
    # data is made and after the upgrade, frames `upgrade-offline-before` and `upgrade-offline-after`: every line the old build
    # listed without a figure in it (the rows' names, words and lines; sizes and progress may move) is listed again.
    def offline_rows(frame):
        dev.tap_text(PACKS_CHIP, timeout=10)
        time.sleep(2.5)
        nodes = dev.nodes()
        png = dev.screencap(frame)[0]
        texts = [t.strip() for t in dev.texts(nodes) if t.strip()]
        close_sheet(dev)
        return texts, png

    def offline_before():
        st["offline"], png = offline_rows("upgrade-offline-before")
        ok = bool(re.search(r"Your areas|Offline maps", " ".join(st["offline"])))
        return {"ok": ok, "rows": st["offline"][:40], "png": png, **({} if ok else {"error": "Offline maps did not open"})}

    def offline_after():
        texts, png = offline_rows("upgrade-offline-after")
        moving = {"Downloading", "Waiting", "Paused", "Updating", "Building", "Saved", "Update queued"}
        lost = [t for t in st.get("offline") or [] if t not in texts and not re.search(r"\d", t) and t not in moving]
        ok = bool(texts) and not lost
        return {"ok": ok, "rows": texts[:40], "lost": lost, "png": png,
                **({} if ok else {"error": f"Offline maps lost lines at the upgrade: {lost[:5]}"})}
    # end T444c

    try:
        for name, fn in (("install-previous", old), ("create-data", data), ("offline-before", offline_before), ("install-new", upgrade),
                         ("survived", survived), ("offline-after", offline_after)):
            if not run.step(name, fn):
                break
        run.step("alive", lambda: alive_and_clean(dev))
        for name, fn in upgraded_area(dev, args, new_apk, names):  # T572b
            if not run.step(name, fn):
                break
        for name, fn in upgraded_packs(dev, args, new_apk, names):  # T587
            if not run.step(name, fn):
                break
    finally:
        names_back(dev, names)
    return run.report(previous=os.path.basename(args.prev_apk), apk=os.path.basename(new_apk))


# T572b: a downloaded area across the upgrade: its loose tiles go into blocks. Read as root from the files (a release build has no
# run-as), with the reader of tools/areas-part.py. No map is pushed: a tile a map holds is not fetched for an area.
AREA_MOVING = r"^(Downloading|Waiting|Paused|Updating|Building|Preparing)"
AREA_LOOSE = 100  # tiles the map may have fetched for itself: they are no area's and stay loose


def stores_as_root(dev, areas_part):
    """Every tile on the phone (tiles_on_disk), the app stopped."""
    dev.shell("am", "force-stop", PACKAGE)
    data = f"/data/data/{PACKAGE}"
    roots = [d for d in (areas_part.STORE, areas_part.BLOCKS) if su(dev, f"[ -d {data}/{d} ] && echo there").strip() == "there"]
    p = subprocess.run([dev.exe, "-s", dev.serial, "exec-out", f"su 0 tar -cf - -C {data} {' '.join(roots)}"], capture_output=True, timeout=600)
    if p.returncode or not p.stdout or not roots:
        raise RuntimeError(f"reading the stores {roots}: exit {p.returncode} {p.stderr.decode('utf-8', 'replace')[:200]}")
    return areas_part.tiles_on_disk(p.stdout)


AREA_NAME = r"^Around here"  # the area the upgrade part downloads


def sheet_rows(texts):
    """The lines of Offline maps from "Your areas" on: the map behind the sheet has its own, and is another one after the upgrade."""
    return texts[texts.index("Your areas"):] if "Your areas" in texts else texts


def row_size(rows):
    """The size the downloaded area's closed row gives, as its text."""
    name = next((i for i, t in enumerate(rows) if re.match(AREA_NAME, t)), len(rows))
    return next((t for t in rows[name + 1:] if re.fullmatch(r"\d+(?:\.\d+)? (kB|MB|GB)", t)), None)


def told_bytes(opened):
    """(the size an opened area's row gives, as its text; in bytes; whether it says that all of it is here) of "56 MB downloaded (about ...) · 100% on this phone"."""
    for t in opened:
        m = re.match(r"((\d+(?:\.\d+)?) (kB|MB|GB)) downloaded\b", t)
        if m:
            return m[1], float(m[2]) * {"kB": 1 << 10, "MB": 1 << 20, "GB": 1 << 30}[m[3]], "100% on this phone" in t
    return None, None, False


def area_bytes(loose, blocks):
    """The bytes the phone holds for the area: every map and elevation tile in a block, or loose before the move ({path: bytes} of store_listing), but the
    roads for long routes, which are all the map's zoom 7. After the move what lies loose was looked at, and is no area's: [loose] is then empty."""
    n = 0
    for path, size in loose.items():  # <server>/<route>@<version>/<z>/<x>/<y>.<ext>
        p = path.split("/")
        n += size if len(p) == 5 and (p[1].startswith("dem@") or p[1].startswith("osm@") and p[2] != "7") else 0
    for path, size in blocks.items():  # <layer>/<copy>/<z>-<x>-<y>_...
        p = path.split("/")
        n += size if len(p) == 3 and (p[0] == "dem" or p[0] == "osm" and not p[2].startswith("7-")) else 0
    return n


ROW_FOLDS = ("\u25b8", "\u25be")  # a row reads: its name, its state if it has one, this mark, its details, its size


def row_states(before, after):
    """T576: a whole and current row says nothing where it said "Saved". The rows of [before] and [after] (sheet_rows) held to each other by
    name: (what is wrong, [before] without its rows' "Saved", [after] likewise). "Saved" may go when nothing stands in its place; a row that
    says another state than before is wrong."""
    out, gone, seen = [], set(), {}
    for i, t in enumerate(before):
        if t not in ROW_FOLDS or i == 0:
            continue
        saved = before[i - 1] == "Saved" and i > 1
        name = before[i - 2] if saved else before[i - 1]
        if saved:
            gone.add(i - 1)
        seen[name] = nth = seen.get(name, 0) + 1  # two rows of one name: the first held to the first
        at = [j for j, u in enumerate(after) if u == name]
        if len(at) < nth:
            continue  # the row itself is gone: a lost line
        rest = after[at[nth - 1] + 1:]
        fold = next((j for j, u in enumerate(rest) if u in ROW_FOLDS), 1)  # a row the screen's edge cuts: its next line
        now = [u for u in rest[:fold] if u != "Saved"]
        if now:
            out.append(f"the row {name!r} says {', '.join(now)!r}" + (" where it said 'Saved'" if saved else ", and said nothing before"))
    return out, [t for i, t in enumerate(before) if i not in gone], [t for i, t in enumerate(after) if not (t == "Saved" and after[i + 1:i + 2] and after[i + 1] in ROW_FOLDS)]


def without_size(rows, size):
    """[rows] without [size] in the downloaded area's own row alone: from its mark to the next row's."""
    name = next((i for i, t in enumerate(rows) if re.match(AREA_NAME, t)), None)
    folds = [i for i, t in enumerate(rows) if name is not None and i > name and t in ROW_FOLDS] + [len(rows)] * 2
    at = next((i for i in range(folds[0], folds[1]) if rows[i] == size), None)
    return [t for i, t in enumerate(rows) if i != at]


def moved_area_problems(before, now, rows_before, rows_after, sizes=None):
    """What the upgrade did wrong to a downloaded area (tools/test_android_ui.py): [now] is areas-part's `kept`. [sizes]: the area's opened row
    and what the phone holds of it, {"was": text, "says": text, "row": the closed row's size, "bytes": n, "held": n, "whole": bool}."""
    out = []
    rows_before, rows_after = sheet_rows(rows_before), sheet_rows(rows_after)
    if sizes:
        if not sizes["says"]:
            out.append("the area's opened row gives no size")
        elif abs(sizes["bytes"] - sizes["held"]) > 0.05 * sizes["held"]:
            out.append(f"the area's row says {sizes['says']}, the phone holds {sizes['held'] / (1 << 20):.0f} MB for it")
        if sizes["says"] and sizes["row"] != sizes["says"]:
            out.append(f"the area's row says {sizes['row']} closed and {sizes['says']} opened")
        if not sizes["whole"]:
            out.append("the area's opened row does not say 100% on this phone")
        # The area's own size is held to the phone's above, not to the older build's count; another row's of the same text stays.
        rows_before, rows_after = without_size(rows_before, sizes["was"]), without_size(rows_after, sizes["row"])
        states, rows_before, rows_after = row_states(rows_before, rows_after)
        out += states
    if before < 200:
        out.append(f"the previous build holds {before} tiles: no area")
    if now["lost"] or now["changed"]:
        out.append(f"{now['lost']} tiles gone, {now['changed']} with other bytes: {now['examples']}")
    if now["loose"] + now["both"] > AREA_LOOSE or now["blocks"] < before - AREA_LOOSE:
        out.append(f"{now['blocks']} of {before} tiles are in blocks alone, {now['loose'] + now['both']} loose")

    def close(a, b):
        """The same line, but a size, counted anew, may be a tenth or 1 MB off. A share, a count of tiles or a date is the same."""
        size = r"(\d+(?:\.\d+)?)[ \u00a0](kB|MB|GB)\b"  # the app's heading has a no-break space before the unit (T616)
        x, y = ([float(n) * {"kB": 1 / 1024, "MB": 1, "GB": 1024}[u] for n, u in re.findall(size, t)] for t in (a, b))
        return re.sub(size, "#", a) == re.sub(size, "#", b) and all(abs(p - q) <= max(1, 0.1 * p) for p, q in zip(x, y))
    lost = [t for t in rows_before if not any(close(t, u) for u in rows_after)]
    if lost:
        out.append(f"Offline maps lost lines: {lost[:5]}")
    return out


def upgraded_area(dev, args, new_apk, names):
    """The steps of [part_upgrade] for a downloaded area."""
    areas_part = _load("areas_part", "areas-part.py")
    st = {}

    def rows(frame):
        dev.tap_text(PACKS_CHIP, timeout=10)
        time.sleep(2.5)
        nodes = dev.nodes()
        png = dev.screencap(frame)[0]
        texts = [t.strip() for t in dev.texts(nodes) if t.strip()]
        dev.tap_text(AREA_NAME, timeout=5)  # its opened row: the size, and how much of it is here
        time.sleep(1.5)
        opened = [t.strip() for t in dev.texts(dev.nodes()) if t.strip()]
        dev.screencap(frame + "-opened")
        close_sheet(dev)
        return texts, opened, png

    def still(what, read, timeout, quiet=20):
        """[read]'s answer once it has stayed the same for [quiet] seconds."""
        t0, was, since = time.time(), None, time.time()
        while time.time() - t0 < timeout:
            now = read()
            if now != was:
                was, since = now, time.time()
            elif now and time.time() - since >= quiet:
                return now
            time.sleep(2)
        raise RuntimeError(f"{what}: not still within {timeout} s ({was})")

    def previous():
        if not args.server or not has_su(dev):
            st["skip"] = "no --server" if not args.server else "no su on this image: the stores cannot be read on a release build"
            return {"ok": None, "skipped": st["skip"]}
        names.off()  # T573b
        install(dev, args.prev_apk)
        dev.shell("am", "start", "-W", "-n", ACTIVITY, timeout=60)
        dev.tap_text("^Not now$", timeout=15)
        line = set_server(dev, args.server)
        if not line or not line.startswith("Connected"):
            return fail(f"Settings > Sources: {line}")
        open_map(dev, *PARADISE, 13, cold=True)
        card, _ = dev.wait_for("^Not now$", 10)  # "Not now" lasts one session: with no map yet the cold start shows the card again, over the middle
        if card:
            dev.tap(card)
        time.sleep(5)  # the link's camera move ends before the press
        w, h, _ = screen(dev)
        long_press(dev, w // 2, h // 2)
        dev.tap_text("^Download around here$", timeout=15)
        dev.tap_text("^Download$", timeout=60)  # there once the sizes are known
        n = still("the area's tiles", lambda: len(store_listing(dev, STORE_NEW)), 900)
        texts, opened, png = rows("upgrade-area-before")
        if any(re.match(AREA_MOVING, t) for t in texts):
            return fail(f"the area is not finished: {texts[:20]}")
        st.update(before=stores_as_root(dev, areas_part), rows=texts, was=told_bytes(opened)[0])
        held = area_bytes(store_listing(dev, STORE_NEW), store_listing(dev, f"/data/data/{PACKAGE}/{areas_part.BLOCKS}"))
        return {"ok": True, "server": line, "tiles": n, "size": {"says": st["was"], "held": held}, "rows": sheet_rows(texts)[:40], "opened": sheet_rows(opened)[:40], "png": png}

    def moved():
        if st.get("skip"):
            return {"ok": None, "skipped": st["skip"]}
        out = dev.adb("install", "-r", new_apk, timeout=300, check_ok=False)
        if "Success" not in out:
            return fail(f"install -r: {out.strip()[-200:]}")
        names.back()
        dev.adb("logcat", "-c", "-b", "crash", check_ok=False)
        open_map(dev, *PARADISE, 13, cold=True)
        t0 = time.time()
        blocks = f"/data/data/{PACKAGE}/{areas_part.BLOCKS}"
        still("the move", lambda: (len(store_listing(dev, blocks)), len(store_listing(dev, STORE_NEW))) if store_listing(dev, blocks) else None, 900)
        seconds = round(time.time() - t0)
        texts, opened, png = rows("upgrade-area-after")
        now = areas_part.kept(st["before"], stores_as_root(dev, areas_part))
        says, told, whole = told_bytes(opened)
        sizes = {"was": row_size(sheet_rows(st["rows"])), "row": row_size(sheet_rows(texts)), "says": says, "bytes": told, "held": area_bytes({}, store_listing(dev, blocks)), "whole": whole}
        bad = moved_area_problems(len(st["before"]), now, st["rows"], texts, sizes)
        return {"ok": not bad, "tiles": now, "seconds": seconds, "size": sizes, "rows": sheet_rows(texts)[:40], "opened": sheet_rows(opened)[:40], "png": png, **({"error": "; ".join(bad)} if bad else {})}

    def alive():
        """T616: the step before stopped the app to read the stores: started again, over a map that lies in blocks now, it runs, and neither start crashed."""
        if not st.get("skip"):
            open_map(dev, *PARADISE, 13, cold=True)
            time.sleep(5)
        return alive_and_clean(dev)
    return [("area-previous", previous), ("area-moved", moved), ("area-alive", alive)]
# end T572b


# T587: the map files (packs) of the previous release become areas: the tiles of each are hashed on this PC, and after the last file went from the phone read
# out of its block store as root. The phone finds no host by its name all along, so whatever is there after it was not fetched.
PACK_KILLS = (1, 2, 4, 7, 11)  # seconds after a start at which the app is killed, before it is left alone
PACK_CUT = 1000  # bytes the truncated file lacks
PACK_ASKS = 100  # tiles the map may ask for itself after the upgrade that it did not ask for before; a map file brought anew is thousands
PACK_TILE = re.compile(r"/[\w@.-]+/\d+/\d+/\d+(\.\w+)?")


def map_file_head(path):
    """(the header of a map file as hex, its metadata) as this PC reads them."""
    import gzip
    with open(path, "rb") as fh:
        head = fh.read(127)
        at, n = struct.unpack("<QQ", head[24:40])
        fh.seek(at)
        meta = fh.read(n)
    return head.hex(), json.loads(gzip.decompress(meta) if head[97] == 2 else meta)


class AskCount:
    """A tile server for the phone that writes down what it is asked: it passes on what the server [front] says of itself and has no tile, so that nothing
    the app asks for can take the place of what it lost."""

    def __init__(self, front, passed_on):
        import http.server
        import threading
        self.asked, lock = [], threading.Lock()  # (method, path)
        here = re.sub(r"//10\.0\.2\.2\b", "//127.0.0.1", front.rstrip("/"))  # as this PC finds what the emulator is told
        outer = self

        class Handler(http.server.BaseHTTPRequestHandler):
            protocol_version = "HTTP/1.1"

            def log_message(self, *a):
                pass

            def any(self):
                body = self.rfile.read(int(self.headers.get("Content-Length") or 0))
                path = self.path.split("?")[0]
                with lock:
                    outer.asked.append((self.command, path))
                status, got, headers = (404, b"", {}) if self.command != "GET" or PACK_TILE.fullmatch(path) else passed_on(here, "GET", self.path, body, self.headers)
                self.send_response(status)
                for k, v in headers.items():
                    self.send_header(k, v)
                self.send_header("Content-Length", str(len(got)))
                self.end_headers()
                try:
                    self.wfile.write(got)
                except OSError:
                    pass  # the phone went away
            do_GET = do_POST = do_DELETE = any
        self.server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        self.url = f"http://10.0.2.2:{self.server.server_address[1]}"
        threading.Thread(target=self.server.serve_forever, daemon=True).start()

    def take(self):
        """What was asked since the last call."""
        out, self.asked = self.asked, []
        return out


def packs_unlooked(notes, cut, steady, asked):
    """What the steps of the map files could not look at, as sentences: with any, the last step is skipped and not ok (red with --no-skips). [asked]: None, not counted."""
    out = [] if steady else ["the previous release was still building when its pieces and shards were read, so new ones after the upgrade are not judged"]
    if asked is None:
        out.append("the requests were not counted (no --server)")
    bare = sorted({x["copy"].rsplit("/", 1)[-1] for n in notes for x in n["archives"] if not x["metadata"]} - {cut})
    if bare:
        out.append(f"no metadata in the note of {', '.join(bare)}, so it was not compared")
    return out


def asked_problems(before, after):
    """What the app asked its map source for while the map files became areas, that it did not before the upgrade, as problems ([(method, path)] each)."""
    out = []
    other = sorted({f"{m} {p}" for m, p in after if m != "GET"})
    if other:
        out.append(f"the source was asked to make or drop something: {other[:3]}")
    tiles = {p for _, p in after if PACK_TILE.fullmatch(p)} - {p for _, p in before}
    if len(tiles) > PACK_ASKS:
        out.append(f"the source was asked for {len(tiles)} tiles that it was not asked for before: {sorted(tiles)[:3]}")
    files = sorted({p for _, p in after if p.endswith(".pmtiles")})
    if files:
        out.append(f"the source was asked for map files: {files[:3]}")
    return out


def raw_tiles(path, only=None):
    """{the archive's tile number: its bytes} of a map file (PMTiles v3), read here and not by the app; [only]: those numbers alone."""
    import gzip
    with open(path, "rb") as fh:
        data = fh.read()
    if data[:8] != b"PMTiles\x03":
        raise ValueError(f"{path}: no map file")
    root, root_n, _, _, leaves, _, tiles, _ = struct.unpack("<8Q", data[8:72])
    packed = data[97] == 2

    def directory(at, n):
        raw, i = data[at:at + n], 0
        raw = gzip.decompress(raw) if packed else raw

        def number():
            nonlocal i
            v = shift = 0
            while True:
                b = raw[i]
                i += 1
                v |= (b & 127) << shift
                shift += 7
                if b < 128:
                    return v
        count = number()
        ids, last = [], 0
        for _ in range(count):
            last += number()
            ids.append(last)
        runs, sizes, places = [number() for _ in range(count)], [number() for _ in range(count)], []
        for k in range(count):
            v = number()
            places.append(places[-1] + sizes[k - 1] if v == 0 else v - 1)
        return zip(ids, runs, sizes, places)

    out = {}

    def walk(at, n):
        for tile, run, size, place in directory(at, n):
            if run == 0:
                walk(leaves + place, size)
            else:
                out.update((t, data[tiles + place:tiles + place + size]) for t in range(tile, tile + run) if only is None or t in only)
    walk(root, root_n)
    return out


def tile_hash(b):
    """The SHA-256 of a tile's content: unzipped, as the store may pack it anew."""
    import gzip
    return hashlib.sha256(gzip.decompress(b) if b[:2] == b"\x1f\x8b" else b).hexdigest()


def map_file_tiles(path):
    return {t: tile_hash(b) for t, b in raw_tiles(path).items()}


def stored_file_tiles(tar, areas_part):
    """{(the owner's area, layer): {tile number: hash, unzipped}} of what opened and older map files brought into the block store of [tar], its trunk files
    among them (docs/reference/block-format.md)."""
    import tarfile
    out = {}

    def put(meta, layer, tile, b):
        out.setdefault((meta.get("owner"), layer), {})[tile] = tile_hash(b)
    with tarfile.open(fileobj=io.BytesIO(tar), mode="r|") as t:
        for m in t:
            if not m.isfile() or not m.name.endswith((".dyb1", ".dyt1")) or "/staging/" in m.name or "/aside/" in m.name:
                continue
            data = t.extractfile(m).read()
            layer = {1: "osm", 2: "dem"}[data[9]]
            step = struct.unpack(">H", data[22:24])[0]
            entries, record, index = struct.unpack(">IIQ", data[40:56])
            if m.name.endswith(".dyb1"):
                at = index + entries * step
                meta = json.loads(data[at:at + record])
                if meta.get("origin") == "file":
                    for z, x, y, _, b in areas_part.block_tiles(data)[1]:
                        put(meta, layer, areas_part.standin.tile_id(z, x, y), b)
                continue
            meta = json.loads(data[64:64 + record])  # a trunk file: header, record, tiles, index
            for i in range(entries):
                tile, place, size, _, state = struct.unpack(">QQIIB", data[index + i * step:index + i * step + 25])
                if state == 1 and tile < 2 ** 63 - 2:  # the last two are the archive's header and metadata
                    put(meta, layer, tile, data[place:place + size])
    return out


def moved_packs_problems(made, notes, stored, files, cut, heads=None):
    """What the way of the map files did wrong (tools/test_android_ui.py). [made]: {file name: its tiles} of map_file_tiles, without the truncated one. [notes]:
    the areas' notes as the phone has them. [stored]: stored_file_tiles. [files]: the map files still on the phone. [cut]: the truncated file's name.
    [heads]: {file name: map_file_head}."""
    def letters(credit):  # the app keeps it as plain text
        return re.sub(r"\W", "", html.unescape(re.sub(r"<[^>]*>", "", credit)))
    out = []
    by_file = {}
    for n in notes:
        for x in n["archives"]:
            by_file[x["copy"].rsplit("/", 1)[-1]] = (n["id"], x)
    for name, tiles in made.items():
        area, x = by_file.get(name, (None, None))
        if not x:
            out.append(f"{name}: no area")
            continue
        got = stored.get((area, x["layer"]), {})
        lost = [t for t in tiles if t not in got]
        other = [t for t in tiles if t in got and got[t] != tiles[t]]
        if lost or other:
            out.append(f"{name}: {len(lost)} of {len(tiles)} tiles gone, {len(other)} other ones")
        if not x["gone"] or name in files:
            out.append(f"{name}: the file is still there ({x['stays']})")
        if x["first"] and x["second"] and x["first"]["start"] == x["second"]["start"]:
            out.append(f"{name}: both accounts are of one start")
        if heads:
            head, meta = heads[name]
            if x["header"] != head or x["metadata"] and json.loads(x["metadata"]) != meta or letters(x["attribution"]) != letters(meta.get("attribution") or ""):
                out.append(f"{name}: its header, metadata or attribution is not the file's ({x['attribution']!r})")
            box = [v / 1e7 for v in struct.unpack("<4i", bytes.fromhex(head)[102:118])]
            held = next(n["box"] for n in notes if n["id"] == area)
            if not (held[0] <= box[0] + 1e-6 and held[1] <= box[1] + 1e-6 and held[2] >= box[2] - 1e-6 and held[3] >= box[3] - 1e-6):
                out.append(f"{name}: its area does not cover the file's bounds")
    if cut not in files:
        out.append(f"{cut}: the truncated file is gone")
    elif by_file.get(cut, (None, {"stays": None}))[1]["stays"] != "damaged":
        out.append(f"{cut}: its row does not know that it is truncated")
    return out


def upgraded_packs(dev, args, new_apk, names):
    """The steps of [part_upgrade] for the map files."""
    areas_part = _load("areas_part", "areas-part.py")
    st, data = {}, f"/data/data/{PACKAGE}"
    inside, notes_at = f"{data}/files/packs", f"{data}/no_backup/imports"
    cut = "cut-outdoors.pmtiles"
    # On the external storage but "inside": a pair, one switched off, terrain alone, a map alone, an old name; all map files over the same ground.
    files = {"rainier-dem.pmtiles": args.dem, "rainier-outdoors.pmtiles": args.osm, "off-outdoors.pmtiles": args.osm, "paths-outdoors.pmtiles": args.osm, "older-osm.pmtiles": args.osm}

    def skipped():
        return {"ok": None, "skipped": st["skip"]}

    def on_phone():
        """{name: bytes} of the map files in both folders."""
        both = {**store_listing(dev, inside), **store_listing(dev, f"/data/media/0/Android/data/{PACKAGE}/files/packs")}
        return {k: v for k, v in both.items() if k.endswith(".pmtiles")}

    def notes():
        out = []
        for path in su(dev, f"ls {notes_at}/*/area.json 2>/dev/null").split():
            try:
                out.append(json.loads(su(dev, f"cat {path}")))
            except ValueError:
                pass  # being written
        return out

    def built():
        """What was built of the maps: the routing pieces and the search shards, with their sizes and dates."""
        text = su(dev, f"cd {data}/files && find routing/pieces search/shards -type f ! -name stamps.txt ! -name \"*.json\" -exec stat -c %n:%s:%Y {{}} + 2>/dev/null", timeout=300)
        return set(text.split())

    def until(what, done, timeout=900):
        t0 = time.time()
        while time.time() - t0 < timeout:
            if done():
                return round(time.time() - t0)
            time.sleep(3)
        raise RuntimeError(f"{what}: not within {timeout} s; {[(n['name'], [(x['stays'], bool(x['first']), x['gone']) for x in n['archives']]) for n in notes()]}")

    def all_built(quiet=45, timeout=1800):
        """[built] once it has not changed for [quiet] seconds, and whether it came to that: how long the building takes is no fault."""
        t0, was, since = time.time(), built(), time.time()
        while time.time() - t0 < timeout:
            if was and time.time() - since >= quiet:
                return was, True
            time.sleep(5)
            now = built()
            if now != was:
                was, since = now, time.time()
        return was, False

    def pause_at(step):
        """The files' work waits at [step] from the next start on (MapFiles.pauseAt); None: nowhere."""
        at = f"{data}/no_backup/files-pause"
        su(dev, f"echo {step} > {at} && chown $(stat -c %u:%g {data}/files) {at} && chcon $(stat -c %C {data}/files) {at} && chmod 600 {at}" if step else f"rm -f {at}")

    def killed_at(step, there):
        """Starts the app with the work waiting at [step], kills it there, and gives what went wrong; [there]: what is so by then."""
        here = on_phone()
        pause_at(step)
        dev.adb("logcat", "-c", "-b", "main", check_ok=False)  # the crashes stay for the last step
        open_map(dev, *PARADISE, 13, cold=True)
        until(f"the step {step}", lambda: f"waits at the step {step}" in dev.shell("logcat", "-d", "-s", "DystopoFiles:I", timeout=60) and there())
        dev.shell("am", "force-stop", PACKAGE)
        pause_at(None)
        lost = sorted(set(here) - set(on_phone()))
        return [f"killed at the step {step}: {lost} went"] if lost else []

    def aimed():
        """Once, as soon as a file has its first account (it stays until a later start): a start killed before a second account, and one before a delete."""
        if "aimed" not in st and any(x["first"] and not x["second"] and not x["gone"] for n in notes() for x in n["archives"]):
            st["aimed"] = killed_at("second", lambda: True) + killed_at("delete", lambda: any(x["second"] and not x["gone"] for n in notes() for x in n["archives"]))

    def rows(frame):
        dev.tap_text(PACKS_CHIP, timeout=15)
        time.sleep(2.5)
        texts = [t.strip() for t in dev.texts(dev.nodes()) if t.strip()]
        png = dev.screencap(frame)[0]
        close_sheet(dev)
        return texts, png

    def previous():
        if not has_su(dev):
            st["skip"] = "no su on this image: the files cannot be read on a release build"
            return skipped()
        names.off()
        install(dev, args.prev_apk)
        dev.shell("am", "start", "-W", "-n", ACTIVITY, timeout=60)
        time.sleep(3)
        dev.shell("am", "force-stop", PACKAGE)
        push_pack(dev, args.dem, args.osm)
        for name, src in files.items():
            if not name.startswith("rainier-"):
                dev.adb("push", src, f"{EXTERNAL}/packs/{name}", timeout=600)
        small = os.path.join(dev.out, "t587")
        os.makedirs(small, exist_ok=True)
        boxed, _ = square_of(args.dem, small, areas_part)  # a small elevation file of its own ground: terrain alone, in the app's own storage
        with open(args.osm, "rb") as a, open(os.path.join(small, cut), "wb") as b:
            b.write(a.read()[:-PACK_CUT])
        dev.adb("push", os.path.join(small, cut), f"{EXTERNAL}/packs/{cut}", timeout=600)
        dev.shell(f"chmod a+rw {EXTERNAL}/packs/*", check_ok=False)
        dev.adb("push", boxed, "/data/local/tmp/t587.pmtiles", timeout=600)
        own = su(dev, f"mkdir -p {inside} && cp /data/local/tmp/t587.pmtiles {inside}/inside-dem.pmtiles && echo off > {inside}/off && echo rainier > {inside}/active && "
                      f"chown -R $(stat -c %u:%g {data}/files) {inside} && chcon -R $(stat -c %C {data}/files) {inside} && chmod 700 {inside} && chmod 600 {inside}/* && echo there")
        if "there" not in own:
            return fail(f"the app's own packs folder: {own[-200:]}")
        st["made"] = {**{n: map_file_tiles(src) for n, src in files.items()}, "inside-dem.pmtiles": map_file_tiles(boxed)}
        st["cut"] = hashlib.sha256(open(os.path.join(small, cut), "rb").read()).hexdigest()
        open_map(dev, *PARADISE, 13, cold=True)
        r = map_settled(dev, "upgrade-packs-before")
        st["route"], _ = plan_and_keep(dev)
        st["rows"], png = rows("upgrade-packs-list-before")
        st["listed"] = on_phone()
        st["heads"] = {**{n: map_file_head(src) for n, src in files.items()}, "inside-dem.pmtiles": map_file_head(boxed)}
        # What the old build made of the maps, before anything is an area: whatever is made anew after the upgrade shows against it.
        st["built"], steady = all_built()
        if not st["built"]:
            return fail("the previous release built no routing piece and no search shard: nothing to hold the upgrade to")
        st["steady"], line = steady, None
        early = packs_unlooked([], cut, steady, [] if args.server else None)
        if args.no_skips and early:
            return fail(f"not looked at: {'; '.join(early)}")  # the last step would say so an hour later
        if args.server:
            st["asks"] = AskCount(args.server, areas_part.standin.passed_on)
            line = set_server(dev, st["asks"].url)
            if not line or not line.startswith("Connected"):
                return fail(f"Settings > Sources: {line}")
            open_map(dev, *PARADISE, 13, cold=True)
            time.sleep(20)
            dev.shell("am", "force-stop", PACKAGE)
            st["asked"] = st["asks"].take()
        ok = r["ok"] and len(st["listed"]) == len(files) + 2 and bool(re.search(r"\b(km|mi)\b", st["route"]))
        return {"ok": ok, "files": st["listed"], "tiles": {n: len(t) for n, t in st["made"].items()}, "route": st["route"], "built": len(st["built"]), "steady": steady,
                "server": line, "asked": len(st.get("asked", [])), "rows": sheet_rows(st["rows"])[:40], "png": [r.get("png"), png]}

    def full():
        """The new build on a phone without room: every map stays a file and is drawn, and the list says how much it needs."""
        if st.get("skip"):
            return skipped()
        out = dev.adb("install", "-r", new_apk, timeout=300, check_ok=False)
        if "Success" not in out:
            return fail(f"install -r: {out.strip()[-200:]}")
        dev.adb("logcat", "-c", "-b", "crash", check_ok=False)
        free = int(su(dev, "df -k /data | tail -1").split()[3])
        su(dev, f"fallocate -l {max(1, free - 3 * 1024) * 1024} /data/local/tmp/t587.full", timeout=300)
        try:
            open_map(dev, *PARADISE, 13, cold=True)
            until("no room", lambda: any(x["stays"] == "space" for n in notes() for x in n["archives"]), 300)
            texts, png = rows("upgrade-packs-full")
        finally:
            dev.shell("am", "force-stop", PACKAGE)
            su(dev, "rm -f /data/local/tmp/t587.full /data/local/tmp/t587.pmtiles")
        said = [t for t in texts if re.match(r"Needs .* free to finish\. The map works meanwhile\.", t)]
        lost = sorted(set(st["listed"]) - set(on_phone()))
        return {"ok": bool(said) and not lost, "said": said[:2], "lost": lost, "freeKb": free, "png": png}

    def killed():
        """Killed at growing times, then left alone until every file has its first account; no file goes in the start that unpacked it."""
        if st.get("skip"):
            return skipped()
        seen = []
        for s in PACK_KILLS:
            open_map(dev, *PARADISE, 13, cold=True)
            time.sleep(s)
            dev.shell("am", "force-stop", PACKAGE)
            here = on_phone()
            seen.append({"afterS": s, "files": len(here), "first": sum(bool(x["first"]) for n in notes() for x in n["archives"])})
            gone = {x["copy"].rsplit("/", 1)[-1] for n in notes() for x in n["archives"] if x["second"]}
            if set(st["listed"]) - set(here) - gone:
                return fail(f"killed after {s} s: {sorted(set(st['listed']) - set(here) - gone)} went before its second account")
            aimed()
        open_map(dev, *PARADISE, 13, cold=True)
        want = len(st["made"]) + 1
        ends = lambda: (lambda l: len(l) >= want and all(x["first"] or x["stays"] == "damaged" for x in l))([x for n in notes() for x in n["archives"]])
        seconds = until("the first accounts", ends)
        r = map_settled(dev, "upgrade-packs-stored")
        return {"ok": r["ok"], "kills": seen, "seconds": seconds, "png": r.get("png")}

    def gone():
        """The starts after it, one killed before the second account and one before a delete: the files go but the truncated one, every tile is in the store,
        nothing built of the maps is built again, and the source is asked for no map."""
        if st.get("skip"):
            return skipped()
        dev.shell("am", "force-stop", PACKAGE)
        aimed()
        bad = list(st.get("aimed", ["no start was killed at a second account and at a delete"]))
        done = lambda: all(x["gone"] or x["stays"] == "damaged" for n in notes() for x in n["archives"])
        for _ in range(2):
            open_map(dev, *PARADISE, 13, cold=True)
            until("the second accounts", done)
        r = map_settled(dev, "upgrade-packs-after")
        line, _ = plan_and_keep(dev)
        texts, png = rows("upgrade-packs-list-after")
        now, _ = all_built(timeout=600)
        again = sorted(st["built"] - now) + (sorted(now - st["built"]) if st["steady"] else [])
        off = su(dev, f"cat {inside}/off /data/media/0/Android/data/{PACKAGE}/files/packs/off 2>/dev/null").split()
        wants = json.loads(su(dev, f"cat {data}/files/areas/wants.json"))["wants"]
        dev.shell("am", "force-stop", PACKAGE)
        p = subprocess.run([dev.exe, "-s", dev.serial, "exec-out", f"su 0 tar -cf - -C {data} {areas_part.BLOCKS}"], capture_output=True, timeout=600)
        if p.returncode or not p.stdout:
            return fail(f"reading the block store: exit {p.returncode} {p.stderr.decode('utf-8', 'replace')[:200]}")
        here = on_phone()
        bad += moved_packs_problems(st["made"], notes(), stored_file_tiles(p.stdout, areas_part), here, cut, st["heads"])
        mount = next((n["mount"] for n in notes() for x in n["archives"] if x["copy"].endswith("/off-outdoors.pmtiles")), None)
        its = [w for w in wants if w.get("pack") == mount]
        if "off" in off or len(its) != 1 or (its[0].get("flags") or {}).get("off") or any(w.get("pack") == "off" for w in wants):
            bad.append(f"the map that was switched off is not one area that is on: {off}, {its}")
        asked = st["asks"].take() if st.get("asks") else None
        if asked is not None:
            bad += asked_problems(st["asked"], asked)
        if su(dev, f"sha256sum /data/media/0/Android/data/{PACKAGE}/files/packs/{cut}").split(" ")[0] != st["cut"]:
            bad.append(f"{cut}: other bytes than before")
        if not any("is incomplete and cannot be drawn" in t for t in texts):
            bad.append("the list does not say that the truncated file cannot be drawn")
        if line != st["route"]:
            bad.append(f"the route is another one: {line!r}, before {st['route']!r}")
        if again:
            bad.append(f"{len(again)} routing pieces or search shards were built again or went: {again[:4]}")
        if not r["ok"]:
            bad.append("the map is not drawn")
        unlooked = packs_unlooked(notes(), cut, st["steady"], asked)
        return {"ok": False if bad else None if unlooked else True, **({"skipped": "in part: " + "; ".join(unlooked)} if unlooked else {}),
                "tiles": sum(len(t) for t in st["made"].values()), "files": here, "route": line,
                "asked": None if asked is None else {"all": len(asked), "tiles": sum(bool(PACK_TILE.fullmatch(p)) for _, p in asked), "others": sorted({f"{m} {p}" for m, p in asked if not PACK_TILE.fullmatch(p)})}, "rows": sheet_rows(texts)[:40], "png": [r.get("png"), png], **({"error": "; ".join(bad)} if bad else {})}

    def alive():
        if not st.get("skip"):
            open_map(dev, *PARADISE, 13, cold=True)
            time.sleep(5)
            names.back()
        if st.get("asks"):
            st["asks"].server.shutdown()
        return alive_and_clean(dev)
    return [("packs-previous", previous), ("packs-full", full), ("packs-killed", killed), ("packs-gone", gone), ("packs-alive", alive)]


def square_of(src, folder, areas_part):
    """A small map file of the tiles of [src] under the z11 square of Paradise, z8 to z12, and how many."""
    want, out = {}, {}
    n = 1 << 11
    x, y = int((PARADISE[1] + 180) / 360 * n), int((1 - math.asinh(math.tan(math.radians(PARADISE[0]))) / math.pi) / 2 * n)
    for k in areas_part.tiles_under(11, x, y, range(8, 13)):
        want[areas_part.standin.tile_id(*k)] = k
    for tile, b in raw_tiles(src, set(want)).items():
        out[want[tile]] = b
    if not out:
        raise RuntimeError(f"{src} has no tile around Paradise")
    north, south = (math.degrees(math.atan(math.sinh(math.pi * (1 - 2 * (y + k) / n)))) for k in (0, 1))
    path = os.path.join(folder, "inside-dem.pmtiles")
    areas_part.write_map(path, out, {"name": "inside"}, "png", [x / n * 360 - 180, south, (x + 1) / n * 360 - 180, north])
    return path, len(out)
# end T587


# --- permissions (c) -----------------------------------------------------------------------------------------------

def notification_posted(dev):
    out = dev.shell("dumpsys", "notification", "--noredact")
    return f"pkg={PACKAGE}" in out and "FOREGROUND_SERVICE" in out


def granted(dev, perm):
    out = dev.shell("dumpsys", "package", PACKAGE)
    m = re.search(re.escape(perm) + r": granted=(\w+)", out)
    return m and m.group(1) == "true"


def part_permissions(args):
    dev = device(args, "")
    run = Run(dev)
    api = sdk_int(dev)
    apk = args.apk or default_apk(dev)
    known_defects = []

    def deny_location():
        install(dev, apk, grant=False)
        dev.shell("am", "start", "-W", "-n", ACTIVITY, timeout=60)
        tapped = answer_dialogs(dev, allow=False, timeout=12)
        if not tapped:
            return fail("no location dialog on the first launch")
        card, nodes = dev.wait_for(FIRST_RUN, 15)
        return {"ok": bool(card) and not granted(dev, "android.permission.ACCESS_FINE_LOCATION"), "tapped": tapped,
                **({} if card else {"error": "no first-run card after denying location"})}

    def denied_download():
        if not args.server:
            return {"ok": True, "skipped": "no --server (with none set the button opens Settings first)"}
        dev.tap_text("^Not now$")
        line = set_server(dev, args.server)
        if not line or not line.startswith("Connected"):
            return fail(f"Settings > Sources: {line}")
        # The card is back on the next launch ("Not now" lasts a session).
        dev.shell("am", "force-stop", PACKAGE)
        dev.shell("am", "start", "-W", "-n", ACTIVITY, timeout=60)
        answer_dialogs(dev, allow=False, timeout=6)
        dev.tap_text("^Download the map around me$", timeout=20)
        n, nodes = dev.wait_for(r"(?i)location permission is off|permission", 20)
        return {"ok": bool(n), "message": n and n["text"], **({} if n else {"error": "no message saying why", "texts": dev.texts(nodes)[:20]})}

    def allow_location():
        install(dev, apk, grant=False)
        dev.shell("am", "start", "-W", "-n", ACTIVITY, timeout=60)
        tapped = answer_dialogs(dev, allow=True, timeout=12)
        ok = bool(tapped) and granted(dev, "android.permission.ACCESS_FINE_LOCATION")
        dev.tap_text("^Not now$", timeout=15)
        return {"ok": ok, "tapped": tapped, **({} if ok else {"error": "location not granted after 'While using the app'"})}

    def notifications(allow):
        def fn():
            dev.adb("emu", "geo", "fix", str(PARADISE[1]), str(PARADISE[0]), check_ok=False)
            nodes = tracks_bar(dev)
            if not dev.find("^Record$", nodes):
                finish_recording(dev)
            asked = start_recording(dev, allow=allow, dialog_timeout=6 if api >= 33 else 1)
            if api < 33:
                asked = "not needed below API 33"
            geo_fixes(dev, walk(*PARADISE, 46.7900, -121.7350, 6), 1.0)
            n = dev.find(r"\d+ pts")
            pts = int(PTS.search(n["text"]).group(1)) if n else 0
            posted = notification_posted(dev)
            finish_recording(dev)
            r = {"asked": asked, "notificationPosted": posted, "points": pts,
                 "permission": granted(dev, "android.permission.POST_NOTIFICATIONS") if api >= 33 else None}
            checks = {"recorded": pts >= 4}
            if api >= 33:
                checks["prompted"] = bool(asked)  # asked once, at the first recording of an install
            if allow:
                checks["posted"] = posted
            else:
                checks["denied"] = r["permission"] is not True
            r["checks"] = checks
            bad = [k for k, v in checks.items() if not v]
            if api >= 33 and not asked and known(args, "notification-prompt"):
                known_defects.append("notification-prompt: the app never asks for POST_NOTIFICATIONS, so on API 33+ the "
                                     "recording notification is not shown (recording itself works)")
                r["knownDefect"] = "notification-prompt"
                bad = [k for k in bad if k not in ("prompted", "posted")]
            r["ok"] = not bad
            if bad:
                r["error"] = "failed: " + ", ".join(bad)
            return r
        return fn

    run.step("location-denied", deny_location)
    run.step("location-denied-download", denied_download)
    if run.step("location-allowed", allow_location):
        run.step("notifications-allowed", notifications(True))
        # Denied: reinstall so the prompt (when the app has one) can be refused.
        run.step("notifications-denied-install", allow_location)
        run.step("notifications-denied", notifications(False))
    run.step("alive", lambda: alive_and_clean(dev))
    return run.report(api=api, knownDefects=known_defects)


# --- background recording under doze (d) ---------------------------------------------------------------------------

def part_background(args):
    dev = device(args, "")
    run = Run(dev)
    st = {}

    def setup():
        release_with_pack(dev, args)
        return {"ok": True}

    def record():
        dev.adb("emu", "geo", "fix", str(PARADISE[1]), str(PARADISE[0]), check_ok=False)
        time.sleep(2)
        tracks_bar(dev)
        start_recording(dev, allow=True, dialog_timeout=4)
        geo_fixes(dev, [PARADISE] * 3, 1.0)
        n = dev.find(r"\d+ pts")
        st["before"] = int(PTS.search(n["text"]).group(1)) if n else 0
        return {"points": st["before"]}

    def doze():
        dev.shell("input", "keyevent", "KEYCODE_HOME")
        time.sleep(2)
        dev.shell("dumpsys", "battery", "unplug")
        forced = dev.shell("dumpsys", "deviceidle", "force-idle").strip()
        n = max(4, int(args.bg_seconds / 1.5))
        t0 = time.time()
        states = []
        for i, p in enumerate(walk(*PARADISE, 46.7950, -121.7330, n)):
            dev.adb("emu", "geo", "fix", str(p[1]), str(p[0]), str(p[2]), check_ok=False)
            if i % 10 == 0:
                states.append(dev.shell("dumpsys", "deviceidle", "get", "deep").strip())
            time.sleep(1.5)
        dev.shell("dumpsys", "deviceidle", "unforce")
        dev.shell("dumpsys", "battery", "reset")
        st["fed"] = n
        return {"forced": forced, "deepStates": states, "fixesFed": n, "seconds": round(time.time() - t0),
                "ok": any(s == "IDLE" for s in states), **({} if any(s == "IDLE" for s in states) else {"error": "the device never reported deep IDLE"})}

    def back():
        open_map(dev, *PARADISE, 13)
        time.sleep(3)
        n, nodes = dev.wait_for(r"\d+ pts", 10)
        after = int(PTS.search(n["text"]).group(1)) if n else 0
        finish_recording(dev)
        tracks = track_rows(dev)
        close_tracks(dev)
        gained = after - st.get("before", 0)
        ok = gained >= 0.8 * st.get("fed", 0)
        return {"ok": ok, "before": st.get("before"), "after": after, "gained": gained, "fixesFed": st.get("fed"), "tracks": tracks[:1],
                **({} if ok else {"error": f"only {gained} points for {st.get('fed')} fixes fed under doze"})}

    for name, fn in (("install-map", setup), ("record", record), ("home-doze-fixes", doze), ("return-stop", back)):
        if not run.step(name, fn):
            break
    run.step("alive", lambda: alive_and_clean(dev))
    return run.report()


# --- recenter (T105, from T93) ---------------------------------------------------------------------------------------

PUCK_DOT = (0x1a, 0x66, 0xd9)  # LocationPuck.kt: the fix's dot (#1a66d9) inside a white ring


def find_puck(r, cell=8, window=6, tol=28):
    """Screen position (x, y) of the location puck's dot in a frame, or None: the window of window x window cells of
    cell px with the most pixels within tol of the dot's colour (a river or a blue label is thin; the dot is a disc
    of about 15 dp), and the centroid of those pixels."""
    gw, gh = r.w // cell, r.h // cell
    counts = [[0] * gw for _ in range(gh)]
    pts = []
    d = r.data
    for y in range(0, gh * cell, 2):
        row = y * r.w * 3
        for x in range(0, gw * cell, 2):
            i = row + x * 3
            if abs(d[i] - PUCK_DOT[0]) <= tol and abs(d[i + 1] - PUCK_DOT[1]) <= tol and abs(d[i + 2] - PUCK_DOT[2]) <= tol:
                counts[y // cell][x // cell] += 1
                pts.append((x, y))
    ii = [[0] * (gw + 1) for _ in range(gh + 1)]  # summed-area table of the cell counts
    for gy in range(gh):
        acc = 0
        for gx in range(gw):
            acc += counts[gy][gx]
            ii[gy + 1][gx + 1] = ii[gy][gx + 1] + acc
    best, at = 0, None
    for gy in range(gh - window + 1):
        for gx in range(gw - window + 1):
            s = ii[gy + window][gx + window] - ii[gy][gx + window] - ii[gy + window][gx] + ii[gy][gx]
            if s > best:
                best, at = s, (gx, gy)
    if not at or best < 40:  # 40 samples on a 2 px grid: about 160 px of dot
        return None
    x0, y0, x1, y1 = at[0] * cell, at[1] * cell, (at[0] + window) * cell, (at[1] + window) * cell
    inside = [(x, y) for x, y in pts if x0 <= x < x1 and y0 <= y < y1]
    return (round(sum(p[0] for p in inside) / len(inside), 1), round(sum(p[1] for p in inside) / len(inside), 1))


SCALE_UNITS_M = {"m": 1.0, "km": 1000.0, "ft": 0.3048, "mi": 1609.344}


def scale_metres(desc):
    """The first length of the scale bar's description ("Scale 500 ft and 200 m", ScaleBar.kt) in metres, or None."""
    m = re.search(r"([0-9][0-9,]*(?:\.[0-9]+)?)\s*(km|mi|ft|m)\b", desc or "")
    return float(m.group(1).replace(",", "")) * SCALE_UNITS_M[m.group(2)] if m else None


SCALE_PAD_DP = 2  # ScaleBar.kt: the ruler's stroke (the node's bounds lie inside the plate's padding)


ZOOM_LABEL_PAD_DP = 8  # ScaleBar.kt (T346): the zoom label's start padding beside the ruler, inside the bar's node


def zoom_label_node(nodes):
    """T353: the scale bar's zoom label (T346, "Map zoom 13.0"), or None when the option is off."""
    return next((n for n in nodes if re.match(r"^Map zoom -?\d", n["desc"] or "") and n["bounds"]), None)


def zoom_label(nodes):
    """T353: the zoom the scale bar's label reads (cut to a tenth, ScaleBar.kt's zoomLabelText), or None."""
    n = zoom_label_node(nodes)
    return float(n["desc"].split()[-1]) if n else None


def scale_mpp(nodes, density=1.0):
    """Metres per pixel the scale bar shows: its first length over the ruler's width (its node's width less the stroke,
    [density] px per dp; a label wider than the ruler makes it a few percent off), or None. T353: since T346 the node
    also holds the zoom label at the ruler's right; the label and its padding are not the ruler's."""
    n = next((n for n in nodes if (n["desc"] or "").startswith("Scale ") and n["bounds"]), None)
    metres = scale_metres(n["desc"]) if n else None
    right = n["bounds"][2] if n else 0
    z = zoom_label_node(nodes) if n else None
    if z and n["bounds"][0] < z["bounds"][0] <= right:
        right = z["bounds"][0] - ZOOM_LABEL_PAD_DP * density
    w = (right - n["bounds"][0] - SCALE_PAD_DP * density) if n else 0
    return metres / w if metres and w > 0 else None


def zoom_step(mpp_before, mpp_after):
    """Zoom levels gained between two scale readings (log2 of the metres per pixel before over after); None if either
    is missing."""
    if not mpp_before or not mpp_after:
        return None
    return round(math.log2(mpp_before / mpp_after), 2)


RECENTER_OPEN_ZOOM = 13  # release_with_pack opens the map at Paradise at z13 (open_map)
RECENTER_CLOSE_ZOOM = 14  # OrientationRules.DEFAULT_CLOSE_ZOOM, the recenterZoom default (T176)


def part_recenter(args):
    """T93's follow-up, T176's rule: the bullseye button on the release build, by taps. With the Rainier pack and a fix
    at Paradise, the map opens on the fix at z13; a pan moves the puck away; one tap on Recenter brings it back where it
    was (within --recenter-tol px) and zooms in to the close zoom 14, one level (the scale bar reads half the metres per
    pixel, within --zoom-tol levels); a second tap, now centred and close, keeps the zoom (it may turn the map to the
    heading on a phone with a compass; the scale bar does not care). Screenshots of the four moments."""
    dev = device(args, "")
    run = Run(dev)
    st = {}

    def still(name, timeout=30):
        """A frame once two in a row agree (the camera animation over), saved as a PNG; returns (raster, path)."""
        prev = None
        deadline = time.time() + timeout
        while True:
            _, r = dev.frame()
            if prev is not None and (check.changed_share(prev, r) < 0.002 or time.time() > deadline):
                return r, dev.save(name, r)
            prev = r
            time.sleep(0.5)

    def setup():
        release_with_pack(dev, args)
        r = map_settled(dev, "map")
        if not r["ok"]:
            return {"ok": False, "error": r.get("error"), "png": r.get("png")}
        ras, png = still("on-fix")
        st["p0"] = find_puck(ras)
        st["size"] = (ras.w, ras.h)
        st["density"] = screen(dev)[2]
        nodes = dev.nodes()
        st["mpp0"], st["z0"] = scale_mpp(nodes, st["density"]), zoom_label(nodes)
        return {"ok": st["p0"] is not None, "puck": st["p0"], "screen": f"{ras.w}x{ras.h}", "png": png,
                **({} if st["p0"] else {"error": "no location puck on the map (#1a66d9 dot)"})}

    def pan():
        w, h = st["size"]
        # Slow drag, no fling: the map follows the finger, so the puck moves by the drag.
        dev.shell("input", "swipe", str(w // 2), str(h * 3 // 5), str(w // 2 - w // 4), str(h * 3 // 5 - h // 6), "800")
        ras, png = still("panned")
        p = find_puck(ras)
        st["p1"] = p
        nodes = dev.nodes()
        st["mpp1"], st["z1"] = scale_mpp(nodes, st["density"]), zoom_label(nodes)  # a pan keeps the zoom
        moved = math.dist(p, st["p0"]) if p else None
        ok = p is None or moved >= 100  # off screen counts as moved
        return {"ok": ok, "puck": p, "movedPx": round(moved, 1) if moved is not None else None, "png": png,
                **({} if ok else {"error": f"the pan moved the puck only {moved:.0f} px"})}

    def tap():
        n, nodes = dev.wait_for("^Recenter$", 10)
        if not n:
            return fail("no Recenter button on screen", texts=dev.texts(nodes)[:20])
        st["button"] = n["bounds"]
        dev.tap(n)
        time.sleep(1.0)
        ras, png = still("recentred")
        p = find_puck(ras)
        off = math.dist(p, st["p0"]) if p else None
        nodes = dev.nodes()
        st["mpp2"], st["z2"] = scale_mpp(nodes, st["density"]), zoom_label(nodes)
        dz = zoom_step(st.get("mpp1") or st.get("mpp0"), st["mpp2"])
        want = RECENTER_CLOSE_ZOOM - RECENTER_OPEN_ZOOM
        placed = off is not None and off <= args.recenter_tol
        zoomed = dz is not None and abs(dz - want) <= args.zoom_tol
        ok = placed and zoomed
        err = None
        if not placed:
            err = f"after the tap the puck is {off:.1f} px from where the fix was" if p else "no puck after the tap"
        elif not zoomed:
            err = f"the tap zoomed in {dz} levels, not {want} (z{RECENTER_OPEN_ZOOM} to the close zoom z{RECENTER_CLOSE_ZOOM})" if dz is not None else "no scale bar to read the zoom"
        return {"ok": ok, "puck": p, "offsetPx": round(off, 1) if off is not None else None, "button": n["bounds"],
                "zoomStep": dz, "zoomStepWanted": want, "png": png, **({"error": err} if err else {})}

    def tap_again():
        n, nodes = dev.wait_for("^Recenter$", 10)
        if not n:
            return fail("no Recenter button on screen", texts=dev.texts(nodes)[:20])
        dev.tap(n)
        time.sleep(1.0)
        ras, png = still("second-tap")
        nodes = dev.nodes()
        st["mpp3"], st["z3"] = scale_mpp(nodes, st["density"]), zoom_label(nodes)
        dz = zoom_step(st.get("mpp2"), st["mpp3"])
        ok = dz is not None and abs(dz) <= args.zoom_tol
        return {"ok": ok, "zoomStep": dz, "png": png,
                **({} if ok else {"error": f"a tap on a centred, close map changed the zoom by {dz} levels" if dz is not None else "no scale bar to read the zoom"})}

    for name, fn in (("install-map", setup), ("pan", pan), ("tap", tap), ("tap-again", tap_again)):
        if not run.step(name, fn, shot=False):
            break
    run.step("alive", lambda: alive_and_clean(dev), shot=False)
    return run.report(puckBefore=st.get("p0"), puckPanned=st.get("p1"),
                      metresPerPx={k: round(st[k], 3) if st.get(k) else None for k in ("mpp0", "mpp1", "mpp2", "mpp3")},
                      zoomLabels={k: st.get(k) for k in ("z0", "z1", "z2", "z3")})  # T353: what the scale bar's zoom label (T346) read


# --- network (g) -----------------------------------------------------------------------------------------------------

class Server:
    """The server the part kills and restarts: started from --server-cmd, stopped by PID (taskkill /T), never by name."""

    def __init__(self, cmd, url, log_dir):
        self.cmd = json.loads(cmd)
        self.url = url.rstrip("/")
        self.log_dir = log_dir
        self.proc = None
        self.starts = 0

    def start(self, timeout=180):
        self.starts += 1
        log = open(os.path.join(self.log_dir, f"server-{self.starts}.log"), "wb")
        self.proc = subprocess.Popen(self.cmd, cwd=REPO, stdout=log, stderr=subprocess.STDOUT)
        deadline = time.time() + timeout
        while time.time() < deadline:
            if self.proc.poll() is not None:
                raise RuntimeError(f"the server exited (code {self.proc.returncode}); see server-{self.starts}.log")
            try:
                with urllib.request.urlopen(self.url + "/healthz", timeout=5) as r:
                    if r.status == 200:
                        return
            except Exception:
                pass
            time.sleep(1)
        raise RuntimeError(f"the server did not answer {self.url}/healthz within {timeout} s")

    def kill(self):
        if self.proc and self.proc.poll() is None:
            if os.name == "nt":
                try:  # T191: bounded; the server's own tree by its PID (server.bat, then java)
                    debug.run_bounded(["taskkill", "/PID", str(self.proc.pid), "/T", "/F"], 30)
                except (OSError, subprocess.SubprocessError):
                    self.proc.kill()
            else:
                self.proc.kill()
            try:
                self.proc.wait(30)
            except subprocess.TimeoutExpired:
                print(f"[ui] the server (PID {self.proc.pid}) did not exit within 30 s of its kill", file=sys.stderr)
        self.proc = None


class StallProxy:
    """A TCP relay in front of the server (the phone talks to it). Armed with a path prefix, it relays the first
    response to a request for that path only up to its first body byte and then holds it, so the part can kill the
    server while that response is in flight: a sync cut in the middle, every time, whatever the network speed."""

    def __init__(self, listen_port, target_port):
        import socket
        import threading
        self.socket, self.threading = socket, threading
        self.target = ("127.0.0.1", target_port)
        self.srv = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        self.srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        self.srv.bind(("0.0.0.0", listen_port))
        self.srv.listen(16)
        self.armed = None
        self.stalled = threading.Event()
        self.release = threading.Event()
        self.conns = []
        self.closed = False
        self.log = []  # T511: one entry per relayed connection, {at, up, down, error}: what reached the server and the phone
        self.rate = None  # bytes a second to the phone, over every connection; None: no limit
        self.sent = {}  # bytes to the phone by the path asked for (the query left out)
        self.pace, self.free = threading.Lock(), 0.0
        threading.Thread(target=self._accept, daemon=True).start()

    def stats(self, last=8):
        """T511: the connections relayed so far (count) and the last few, each with its bytes up and down."""
        return {"connections": len(self.log), "last": [dict(e) for e in self.log[-last:]]}

    def sent_of(self, prefix):
        """The bytes relayed to the phone for the paths that begin with [prefix]."""
        return sum(n for p, n in list(self.sent.items()) if p.startswith(prefix))

    def _wait_turn(self, n):
        rate = self.rate
        if rate:
            with self.pace:
                self.free = max(self.free, time.time()) + n / rate
                until = self.free
            time.sleep(max(0.0, until - time.time()))

    def arm(self, prefix):
        self.stalled.clear()
        self.release.clear()
        self.armed = prefix

    def _accept(self):
        while not self.closed:
            try:
                c, _ = self.srv.accept()
            except OSError:
                return
            self.threading.Thread(target=self._serve, args=(c,), daemon=True).start()

    def _serve(self, c):
        e = {"at": time.strftime("%H:%M:%S"), "up": 0, "down": 0, "first": None, "error": None}  # T511
        self.log.append(e)
        try:
            u = self.socket.create_connection(self.target, timeout=30)
        except OSError as x:
            e["error"] = f"connect: {x}"
            c.close()
            return
        self.conns += [c, u]
        stall = {"on": False}
        asked = {"path": ""}

        def up():
            try:
                while True:
                    b = c.recv(65536)
                    if not b:
                        break
                    line = b.split(b"\r\n", 1)[0].decode("latin-1", "replace")
                    if e["first"] is None:
                        e["first"] = line[:120]
                    e["up"] += len(b)
                    parts = line.split(" ")
                    if len(parts) >= 3 and parts[2].startswith("HTTP/"):
                        asked["path"] = parts[1].split("?")[0]
                    if self.armed and len(parts) >= 2 and parts[1].startswith(self.armed):
                        stall["on"], self.armed = True, None
                    u.sendall(b)
            except OSError as x:
                e["error"] = e["error"] or f"up: {x}"

        def down():
            try:
                while True:
                    b = u.recv(16384 if self.rate else 65536)
                    if not b:
                        break
                    if stall["on"]:
                        head, sep, body = b.partition(b"\r\n\r\n")
                        c.sendall(head + sep + body[:1])  # the status line, headers and one body byte, then nothing
                        self.stalled.set()
                        self.release.wait()
                        return
                    self._wait_turn(len(b))
                    c.sendall(b)
                    e["down"] += len(b)
                    self.sent[asked["path"]] = self.sent.get(asked["path"], 0) + len(b)
            except OSError as x:
                e["error"] = e["error"] or f"down: {x}"
            finally:
                for s in (c, u):
                    try:
                        s.close()
                    except OSError:
                        pass

        self.threading.Thread(target=up, daemon=True).start()
        down()

    def drop(self):
        """Closes every relayed connection (what the phone sees when the server dies)."""
        self.release.set()
        for s in self.conns:
            try:
                s.close()
            except OSError:
                pass
        self.conns = []

    def close(self):
        self.closed = True
        self.drop()
        if sys.platform.startswith("linux"):  # T595: there close() alone leaves the port held while _accept waits in accept()
            self.srv.shutdown(self.socket.SHUT_RDWR)
        self.srv.close()


def throttle(dev, speed, delay):
    a = dev.adb("emu", "network", "speed", speed, check_ok=False).strip()
    b = dev.adb("emu", "network", "delay", delay, check_ok=False).strip()
    return {"speed": speed, "delay": delay, "accepted": a.startswith("OK") and b.startswith("OK"), "answers": [a[:200], b[:200]]}


DOWNLOAD_BYTES_S = 400_000  # the network part's limit in its own proxy: the emulator's let 109 MB through in seconds


def progress_seen(nodes, height):
    """The texts on screen that tell a download's progress: "Downloading: 3.1 MB of 104.1 MB", "Downloading 3%"."""
    return [n["text"] for n in nodes if re.match(r"^Downloading\b.*\d", n["text"] or "") and n["bounds"] and n["bounds"][3] - n["bounds"][1] >= 20 and n["bounds"][3] <= height]


def progress_moved(reads):
    """Whether a progress on the screen went up between two [reads]: one that stands at "Downloading 0%" is none. MB and percent each to its own kind."""
    was = {}
    for r in reads:
        for t in r["told"]:
            n = re.search(r"\d+(?:\.\d+)?", t)
            kind, v = "%" if "%" in t else "MB", float(n[0])
            if v > was.setdefault(kind, v):
                return True
            was[kind] = min(was[kind], v)
    return False


# T222's "Download stopped: the connection dropped." as well as the older failure lines.
FAILED = r"(?i)(fail|error|could not|couldn.t|interrupted|refused|unreachable|timed out|timeout|reset|stopped)"

# T438: how long the network part's retry may take to leave the kill's "Download stopped" and show "Downloading".
RETRY_START_S = 60

# T235 (ADR 0056 B1b): the one list's labels, each accepting the Packs screen's too until the sweep has passed on both.
PACKS_CHIP = r"^(Packs|Offline maps)$"
ADD_FOLD = r"^[▸▾] More ways to add a map$"
FROM_SERVER = r"^([▸▾] )?From server$"
PACK_PATH = "/out/"  # the server's address of a map's file
ROW_STATE = r"^(Downloading|Waiting|Paused|Saved|Not finished|Download stopped)"


def pack_saved(texts, saved_before=0):
    """A catalog download finished: the catalog row's INSTALLED (or the Packs screen's words), `Saved as` on the first-run
    card, or one more row of the one list reading Saved than before the tap (another map's row may read Saved already)."""
    if any(t in ("INSTALLED", "ACTIVE", "ON MAP", "IN USE") for t in texts):
        return True
    if any(re.match(r"^(Installed|Saved as)", t) for t in texts):
        return True
    return texts.count("Saved") > saved_before


def open_fold_header(dev, pattern, swipes=3):
    """Taps a folded header (`▸ ...`) of the one list open, scrolling the list up to find it; an open one (`▾`) or one
    that is not there (an older APK without the fold) is left. Returns the header's node or None."""
    for i in range(swipes + 1):
        n, nodes = dev.wait_for(pattern, 5 if i else 10)
        if n:
            if n["text"].startswith("▸"):
                dev.tap(n)
            return n
        w, h, _d = screen(dev)
        dev.shell("input", "swipe", str(w // 2), str(h * 4 // 5), str(w // 2), str(h * 2 // 5), "500")
        time.sleep(1)
    return None


def part_network(args):
    if args.server_config and not args.server_cmd:
        exe = os.path.join(REPO, "server", "build", "install", "server", "bin", "server.bat" if os.name == "nt" else "server")
        args.server_cmd = json.dumps([exe, "--config", os.path.abspath(args.server_config)])
    if not args.server or not args.server_cmd:
        return fail("network needs --server (the URL the emulator reaches) and --server-config (the standalone server's "
                    "config; or --server-cmd, a JSON list that starts it)")
    dev = device(args, "")
    run = Run(dev)
    srv = Server(args.server_cmd, args.server, dev.out)
    proxy = None
    target_port = json.load(open(args.server_config, encoding="utf-8-sig")).get("port") if args.server_config else args.target_port
    if args.proxy_port:
        # The phone talks to the proxy (--server names it); the proxy relays to the server's own port.
        proxy = StallProxy(args.proxy_port, int(target_port))
    st = {}

    def setup():
        srv.start()
        install(dev, args.apk or default_apk(dev), grant=True)
        dev.shell("am", "start", "-W", "-n", ACTIVITY, timeout=60)
        n, _ = dev.wait_for(FIRST_RUN, 20)
        if n:
            dev.tap_text("^Not now$")
        line = set_server(dev, args.server)
        m = re.search(r"Connected: (\d+) (pack|map)", line or "")
        ok = bool(m) and int(m.group(1)) >= 1
        return {"ok": ok, "settings": line, **({} if ok else {"error": f"the server's catalog needs a pack: {line}"})}

    def packs_screen():
        # T235 (ADR 0056 B1b): the chip opens the one list; the catalog is under the fold "More ways to add a map" (open by
        # itself on an empty list, at the list's foot otherwise), then "From server". The Packs screen's labels still work.
        dev.tap_text(PACKS_CHIP)
        n, nodes = dev.wait_for(f"{ADD_FOLD}|{FROM_SERVER}", 10)
        if not (n and re.search(FROM_SERVER, n["text"]) and not dev.find(ADD_FOLD, nodes)):  # the Packs screen has no fold
            open_fold_header(dev, ADD_FOLD)
        open_fold_header(dev, FROM_SERVER)
        d, nodes = dev.wait_for("^(Download|Resume|Retry)$", 30)
        return d, nodes

    def kill_mid_download():
        st["throttle"] = throttle(dev, args.net_speed, args.net_delay)
        d, nodes = packs_screen()
        if not d:
            return fail("no Download button in Offline maps > From server", texts=dev.texts(nodes)[:25])
        if proxy:
            proxy.rate = DOWNLOAD_BYTES_S
        saved_before = dev.texts(nodes).count("Saved")
        base = proxy.sent_of(PACK_PATH) if proxy else 0
        height = screen(dev)[1]
        dev.tap(d)
        t0 = time.time()
        seen, reads = None, []  # one read of the screen: seconds from the tap, MB the proxy has relayed of the map, what it says of progress
        got = lambda: round((proxy.sent_of(PACK_PATH) - base) / 1e6, 1) if proxy else None
        while time.time() - t0 < 120:
            nodes = dev.nodes()
            told = progress_seen(nodes, height)
            reads.append({"s": round(time.time() - t0, 1), "mb": got(), "told": told, "rows": [t for t in dev.texts(nodes) if re.match(ROW_STATE, t)][:4]})
            seen = told[0] if told else seen
            if pack_saved(dev.texts(nodes), saved_before):
                return fail("the download ended before the kill: the limit did not hold", throttle=st["throttle"], reads=reads, proxy=proxy and proxy.stats())
            m = re.search(r"^Downloading: ([\d.]+) MB", seen or "")
            if (got() if proxy else float(m.group(1)) if m else 0.0) >= args.kill_after_mb and time.time() - t0 >= 12:
                break
            time.sleep(0.3)
        else:  # T511: the host's and the guest's state while it stalls, before the frame
            return fail(f"the download did not reach {args.kill_after_mb} MB in 120 s (last: {seen}, {got()} MB relayed)", throttle=st["throttle"], reads=reads,
                        proxy=proxy and proxy.stats(), stall=stall_evidence(dev, "download-killed", (args.proxy_port, target_port)))
        srv.kill()
        killed_at, killed_mb = seen, got()
        n, nodes = dev.wait_for(FAILED, args.fail_timeout)
        png = dev.screencap("download-killed")[0]
        alive = app_pid(dev)
        told = progress_moved(reads)  # somewhere on the screen, without a scroll
        ok = bool(n) and bool(alive) and told
        return {"ok": ok, "throttle": st["throttle"], "killedAt": killed_at, "killedMb": killed_mb, "reads": reads, "message": n and n["text"], "png": png,
                **({} if ok else {"error": "the app died" if not alive else "no failure shown after the server died" if not n else f"the download's progress did not go up on the screen (last: {killed_at})",
                                   "texts": dev.texts(nodes)[:25]})}

    def retry_download():
        srv.start()
        throttle(dev, "full", "none")
        if proxy:
            proxy.rate = None
        dev.wait_for("^(Download|Resume|Retry)$", 20)
        # T438: once the area has a row of its own under "Your areas", the catalog's row sits below the sheet's edge: its
        # button is dumped cut to the edge, and a tap at its centre reached nothing, so the retry never started (the red
        # of the v0.1.52 and v0.1.53 sweeps). The list is swiped until the button stands on screen.
        d, nodes = scroll_row(dev, "^(Download|Resume|Retry)$")
        if not d or d["bounds"][3] - d["bounds"][1] < 20:
            return fail("no Download/Retry button on screen after the failure", texts=dev.texts(nodes)[:25])
        label = d["text"]
        saved_before = dev.texts(nodes).count("Saved")
        dev.tap(d)
        t0 = time.time()
        # T438: the rows still read the kill's "Download stopped" (FAILED matches it) until the app takes the tap up, so a
        # failure counts only once the retry has been seen running ("Downloading"); before that the step waits up to
        # RETRY_START_S for the rows to leave the stopped state, and a retry that never starts is its own error.
        started, start_png, stopped_seen = None, None, []
        while time.time() - t0 < 600:
            texts = dev.texts()
            if pack_saved(texts, saved_before):
                break
            running = [t for t in texts if t.startswith("Downloading")]
            failed = [t for t in texts if re.search(FAILED, t) and "rainier" not in t]
            if running and started is None:
                started = round(time.time() - t0, 1)
                start_png = dev.screencap("download-retrying")[0]
            if started is None:
                stopped_seen = failed or stopped_seen
                if time.time() - t0 > RETRY_START_S:
                    png = dev.screencap("download-retry-not-started")[0]
                    return fail(f"the retry did not start in {RETRY_START_S} s (the row still reads {stopped_seen[:2]})",
                                texts=texts[:25], png=png)
            elif not running and failed:
                return fail("the retry failed too", startedS=started, texts=texts[:25], startPng=start_png)
            time.sleep(2)
        else:
            return fail("the retry did not finish in 600 s", startedS=started, startPng=start_png)
        close_sheet(dev)
        open_map(dev, *PARADISE, 13, cold=True)
        r = map_settled(dev, "after-retry")
        return {"ok": r["ok"], "button": label, "seconds": round(time.time() - t0), "startedS": started,
                "startPng": start_png, "contourShare": r.get("contourShare"), "png": r.get("png"),
                **({} if r["ok"] else {"error": "no map after the retried download"})}

    def kill_mid_sync():
        record_track(dev, walk(*PARADISE, 46.7900, -121.7350, 6))
        throttle(dev, args.net_speed, args.net_delay)
        nodes = tracks_more(dev)
        if proxy:
            proxy.arm("/sync")
        dev.tap(dev.find("^Sync now$", nodes))
        if proxy:
            if not proxy.stalled.wait(60):
                return fail("no /sync request reached the server within 60 s")
        else:
            time.sleep(args.sync_kill_ms / 1000)
        srv.kill()
        if proxy:
            proxy.drop()
        n, nodes = dev.wait_for(r"^(Synced with|Sync failed|.*" + FAILED[4:] + ")", args.fail_timeout)
        png = dev.screencap("sync-killed")[0]
        alive = app_pid(dev)
        text = n and n["text"]
        # Either the sync finished before the kill (then the kill was not "mid") or it failed visibly.
        ok = bool(alive) and bool(text) and not text.startswith("Synced with")
        return {"ok": ok, "message": text, "png": png,
                **({} if ok else {"error": ("the sync finished before the kill: raise --net-delay or lower --sync-kill-ms"
                                            if text and text.startswith("Synced") else "no failure shown" if alive else "the app died")})}

    def retry_sync():
        srv.start()
        throttle(dev, "full", "none")
        nodes = tracks_more(dev)
        dev.tap(dev.find("^Sync now$", nodes))
        n, nodes = dev.wait_for(r"^(Synced with|Sync failed)", 60)
        ok = bool(n) and n["text"].startswith("Synced with")
        close_tracks(dev)
        return {"ok": ok, "message": n and n["text"], **({} if ok else {"error": "the sync after the restart failed"})}

    try:
        for name, fn in (("setup", setup), ("download-killed", kill_mid_download), ("download-retry", retry_download),
                         ("sync-killed", kill_mid_sync), ("sync-retry", retry_sync)):
            if not run.step(name, fn):
                break
        run.step("alive", lambda: alive_and_clean(dev))
    finally:
        throttle(dev, "full", "none")
        srv.kill()
        if proxy:
            proxy.close()
    return run.report(proxy=bool(proxy), throttle={"speed": args.net_speed, "delay": args.net_delay})


# --- device matrix (f) -------------------------------------------------------------------------------------------

def overlaps(a, b, slack=4):
    return a[0] + slack < b[2] and b[0] + slack < a[2] and a[1] + slack < b[3] and b[1] + slack < a[3]


def part_matrix(args):
    dev = device(args, args.label or "")
    run = Run(dev)
    api = sdk_int(dev)
    w, h, density = screen(dev)
    config = {"api": api, "screen": f"{w}x{h}", "density": density, "model": dev.shell("getprop", "ro.product.model").strip(),
              "locale": dev.shell("getprop", "persist.sys.locale").strip() or dev.shell("getprop", "ro.product.locale").strip(),
              "fontScale": args.font_scale or None, "dark": args.dark or None}
    undo = []
    known_defects = []

    def apply():
        if args.font_scale:
            dev.shell("settings", "put", "system", "font_scale", str(args.font_scale))
            undo.append(("settings", "put", "system", "font_scale", "1.0"))
        if args.dark:
            dev.shell("cmd", "uimode", "night", "yes")
            undo.append(("cmd", "uimode", "night", "no"))
        release_with_pack(dev, args)
        r = map_settled(dev, "map")
        extra = {}
        why = crash_reason(crash_lines(dev))
        tries = 0
        while not r["ok"] and why and "LocationListener" in why and known(args, "location-listener") and tries < 3:
            # The same known defect, hit at launch (GPS status events below API 30): dismiss the dialog, relaunch.
            tries += 1
            if tries == 1:
                known_defects.append(f"location-listener at launch: {why}")
            extra.update(knownDefect="location-listener", relaunches=tries)
            dev.adb("logcat", "-c", "-b", "crash", check_ok=False)
            dev.shell("am", "broadcast", "-a", "android.intent.action.CLOSE_SYSTEM_DIALOGS", check_ok=False)
            dev.shell("input", "keyevent", "KEYCODE_BACK")
            open_map(dev, *PARADISE, 13, cold=True)
            r = map_settled(dev, "map-relaunched")
            why = crash_reason(crash_lines(dev))
        return {"ok": r["ok"], "contourShare": r.get("contourShare"), "png": r.get("png"), **extra,
                **({"error": r.get("error") + (f" (crash: {why})" if why else "")} if not r["ok"] else {})}

    def chips():
        if not app_pid(dev):
            return fail(f"the app is not running (crash: {crash_reason(crash_lines(dev))})")
        nodes = dev.nodes()
        names = ["search", "Tracks", "Routes", "Settings", "Offline maps"]
        found = {k: dev.find(PACKS_CHIP if k == "Offline maps" else f"^{k}$", nodes) for k in names[1:]}  # T235: "Packs" before
        found["search"] = next((n for n in nodes if n["cls"] == "android.widget.EditText" and n["bounds"] and n["bounds"][3] < h // 4), None)
        missing = [k for k, n in found.items() if not n]
        boxes = {k: n["bounds"] for k, n in found.items() if n}
        outside = [k for k, b in boxes.items() if b[0] < 0 or b[1] < 0 or b[2] > w or b[3] > h]
        clash = [f"{a}/{b}" for i, a in enumerate(names) for b in names[i + 1:] if a in boxes and b in boxes and overlaps(boxes[a], boxes[b])]
        # Chip text must fit: the node is at least as tall as the text needs (an ellipsis or a clipped label shows as a short box).
        short = [k for k, b in boxes.items() if (b[3] - b[1]) < 14 * density * max(1.0, args.font_scale or 1.0) * 0.9]
        bad = missing + outside + clash + short
        knowns = [b for b in bad if known(args, "overlap:" + b) or known(args, b)]
        bad = [b for b in bad if b not in knowns]
        return {"ok": not bad, **({"knownDefects": knowns} if knowns else {}), "chips": boxes, **({"missing": missing} if missing else {}), **({"outside": outside} if outside else {}),
                **({"overlap": clash} if clash else {}), **({"clipped": short} if short else {}),
                **({"error": "map chips: " + ", ".join(missing + outside + clash + short)} if bad else {})}

    def route():
        line, via = plan_and_keep(dev)
        ok = bool(re.match(r"^\d+([.,]\d+)? (mi|km) · \+\d", line))
        return {"ok": ok, "card": line, **({} if ok else {"error": f"route card numbers look wrong: {line!r}"})}

    def settings():
        nodes = open_settings(dev)
        save = dev.find("^Save$", nodes)
        test = dev.find("^Test$", nodes)
        edit = find_edit_below(dev, "^Sources$", nodes)
        on = lambda n: n and n["bounds"][3] <= h and n["bounds"][1] >= 0
        ok = bool(on(save) and on(test) and edit)
        png = dev.screencap("settings")[0]
        close_sheet(dev)
        return {"ok": ok, "png": png, **({} if ok else {"error": "Settings > Sources: field, Save or Test not on screen"})}

    def location_toggle():
        """Location switched off and on with the map open, as a user does from the quick settings: the app's location
        listeners get onProviderDisabled/onProviderEnabled, which are abstract before API 30."""
        pid0 = app_pid(dev)
        if not pid0:
            return fail(f"the app was not running before the toggle (crash: {crash_reason(crash_lines(dev))})")
        dev.adb("logcat", "-c", "-b", "crash", check_ok=False)
        if api >= 30:
            dev.shell("cmd", "location", "set-location-enabled", "false")
            time.sleep(3)
            dev.shell("cmd", "location", "set-location-enabled", "true")
        else:
            dev.shell("settings", "put", "secure", "location_providers_allowed", "-gps")
            time.sleep(3)
            dev.shell("settings", "put", "secure", "location_providers_allowed", "+gps")
        dev.adb("emu", "geo", "fix", str(PARADISE[1]), str(PARADISE[0]), check_ok=False)
        time.sleep(6)
        crashes = crash_lines(dev)
        pid1 = app_pid(dev)
        died = bool(crashes) or pid1 != pid0
        why = crash_reason(crashes)
        r = {"ok": not died, "pidBefore": pid0, "pidAfter": pid1, **({"crash": why} if why else {})}
        if died and known(args, "location-listener"):
            known_defects.append("location-listener: switching location off with the app open crashes it below API 30 "
                                 f"({why}); the listeners implement only onLocationChanged")
            r.update(ok=True, knownDefect="location-listener")
            open_map(dev, *PARADISE, 13, cold=True)  # relaunch for the steps after this one
            time.sleep(4)
        elif died:
            r["error"] = f"the app died when location was switched off and on: {why}"
        return r

    try:
        if run.step("install-map", apply):
            run.step("chips", chips)
            run.step("route", route)
            run.step("settings", settings)
            run.step("location-toggle", location_toggle)
        def alive():
            if known_defects:  # the known crash is in the buffer; only a running app counts now
                dev.adb("logcat", "-c", "-b", "crash", check_ok=False)
            return alive_and_clean(dev)
        run.step("alive", alive)
    finally:
        for u in undo:
            dev.shell(*u, check_ok=False)
    return run.report(config=config, knownDefects=known_defects)


# --- in-app update (T83) -----------------------------------------------------------------------------------------

RELEASES_PATH = "/repos/jasondorjeshort/dystopo/releases"
UPDATE_API_FILE = f"{EXTERNAL}/update-api.txt"


def sha256_file(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for block in iter(lambda: f.read(1 << 20), b""):
            h.update(block)
    return h.hexdigest()


def apk_badging(apk):
    """(versionCode, versionName) through aapt from the newest build-tools."""
    tools = build_tools()
    aapt = os.path.join(tools, "aapt.exe" if os.name == "nt" else "aapt")
    out = debug.run_bounded([aapt, "dump", "badging", apk], 120, text=True).stdout or ""
    m = re.search(r"versionCode='(\d+)' versionName='([^']*)'", out)
    return (int(m.group(1)), m.group(2)) if m else (None, None)


def tag_above(version_name, patches=1):
    """T129: a release tag [patches] patch steps above [version_name] (`0.1.10-dev` -> `v0.1.11-alpha`), read the way
    the app reads a tag without version.json (its leading dotted numbers), so a fixture that must be newer by tag stays
    newer after every release instead of naming a fixed one. T139: the update part's three newer fixtures take one,
    two and three steps, so each announces a tag of its own, all derived from the build under test."""
    m = re.match(r"^[vV]?(\d+(?:\.\d+)+)", (version_name or "").strip())
    if not m:
        raise ValueError(f"no version numbers in {version_name!r}")
    nums = [int(x) for x in m.group(1).split(".")]
    while len(nums) < 3:
        nums.append(0)
    nums[2] += patches
    return "v" + ".".join(str(n) for n in nums) + "-alpha"


def tag_below(version_name, patches=1):
    """T143 (T139's follow-up): a release tag below [version_name], read as [tag_above] reads one: [patches] patch steps
    down, or when the patch number is too small, the lowest non-zero number one down and the ones after it 0
    (`0.1.12-dev` -> `v0.1.11-alpha`, `0.2.0` -> `v0.1.0-alpha`). The update part's quiet fixtures announce it, so a
    lower release stays lower than the build under test after every release instead of naming a fixed one."""
    m = re.match(r"^[vV]?(\d+(?:\.\d+)+)", (version_name or "").strip())
    if not m:
        raise ValueError(f"no version numbers in {version_name!r}")
    nums = [int(x) for x in m.group(1).split(".")]
    while len(nums) < 3:
        nums.append(0)
    if nums[2] >= patches:
        nums[2] -= patches
    else:
        i = max((k for k in range(len(nums)) if nums[k] > 0), default=None)
        if i is None:
            raise ValueError(f"nothing is below {version_name!r}")
        nums[i] -= 1
        nums[i + 1:] = [0] * (len(nums) - i - 1)
    return "v" + ".".join(str(n) for n in nums) + "-alpha"


def build_tools():
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT") or os.path.join(os.path.expanduser("~"), "Android", "sdk")
    root = os.path.join(sdk, "build-tools")
    versions = sorted((v for v in os.listdir(root) if re.match(r"^\d+\.\d+\.\d+$", v)), key=lambda v: [int(x) for x in v.split(".")])
    if not versions:
        raise RuntimeError(f"no build-tools under {root}")
    return os.path.join(root, versions[-1])


def other_key_copy(apk, out_dir):
    """The same APK re-signed with a throwaway key made here (keytool, a new one each run): a wrong certificate for the
    app whichever key the app carries (T99: the release key in the sweep, the debug key in a run of builds made
    without the release key; the debug key used before could not be refused by a debug-signed app)."""
    ks = os.path.join(out_dir, "other-key.p12")
    if os.path.exists(ks):
        os.remove(ks)
    jh = os.environ.get("JAVA_HOME")
    keytool = os.path.join(jh, "bin", "keytool.exe" if os.name == "nt" else "keytool") if jh else ""
    p = debug.run_bounded([keytool if os.path.isfile(keytool) else "keytool", "-genkeypair", "-keystore", ks, "-storetype", "PKCS12",
                           "-storepass", "throwaway", "-keypass", "throwaway", "-alias", "other", "-keyalg", "RSA", "-keysize", "2048",
                           "-validity", "30", "-dname", "CN=Dystopo update test (not the app key)"], 120, text=True)
    if p.returncode != 0:
        raise RuntimeError(f"keytool: {(p.stderr or p.stdout).strip()[-300:]}")
    dst = os.path.join(out_dir, "other-key-signed.apk")
    signer = os.path.join(build_tools(), "apksigner.bat" if os.name == "nt" else "apksigner")
    p = debug.run_bounded([signer, "sign", "--ks", ks, "--ks-pass", "pass:throwaway", "--ks-key-alias", "other",
                           "--key-pass", "pass:throwaway", "--out", dst, apk], 300, text=True)
    if p.returncode != 0:
        raise RuntimeError(f"apksigner: {(p.stderr or p.stdout).strip()[-300:]}")
    return dst


class UpdaterLog:
    """T99: the app's DystopoUpdate log lines while the part runs (`adb logcat -s DystopoUpdate`, started from the
    device's clock now, so earlier parts' lines are not included and `logcat -c` does not cut it), written to
    updater-log.txt under --out: which build checked, when, against which feed, and with what result."""

    def __init__(self, dev):
        self.path = os.path.join(dev.out, "updater-log.txt")
        # The format quoted for the device's shell (adb joins the arguments; unquoted, `date` gets two and fails).
        now = dev.shell("date", "'+%m-%d %H:%M:%S.000'", check_ok=False).strip()
        since = now if re.match(r"^\d\d-\d\d \d\d:\d\d:\d\d\.\d{3}$", now) else None
        cmd = [dev.exe, "-s", dev.serial, "logcat", "-v", "time"] + (["-T", since] if since else []) + ["-s", "DystopoUpdate:V"]
        self.file = open(self.path, "w", encoding="utf-8", errors="replace")
        self.proc = subprocess.Popen(cmd, stdout=self.file, stderr=subprocess.STDOUT)

    def lines(self):
        try:
            with open(self.path, encoding="utf-8", errors="replace") as f:
                return [l.rstrip() for l in f if "DystopoUpdate" in l]
        except OSError:
            return []

    def checks(self):
        """The "update checking" lines so far (one per check that started)."""
        return sum(1 for l in self.lines() if re.search(r"update checking", l))

    def close(self):
        if self.proc.poll() is None:
            self.proc.terminate()  # our own child, by its handle
            try:
                self.proc.wait(timeout=10)
            except subprocess.TimeoutExpired:
                self.proc.kill()
                try:
                    self.proc.wait(timeout=10)  # T191: bounded after the kill too
                except subprocess.TimeoutExpired:
                    pass
        self.file.close()


class MockReleases:
    """A stand-in for the GitHub releases API on 127.0.0.1:<port> (the emulator reaches it as 10.0.2.2): one release
    at a time, in the API's shape, with its assets (the APK, SHA256SUMS.txt, optionally version.json) served from
    here. Requests are counted per path so a part can tell whether the app asked and what it downloaded."""

    def __init__(self, port):
        import http.server
        import threading
        self.port = port
        self.release = None
        self.hits = {}
        mock = self

        class Handler(http.server.BaseHTTPRequestHandler):
            def log_message(self, *a):
                pass

            def do_GET(self):
                path = urllib.parse.urlsplit(self.path).path
                mock.hits[path] = mock.hits.get(path, 0) + 1
                body, ctype = mock.answer(path)
                if body is None:
                    self.send_response(404)
                    self.send_header("Content-Length", "0")
                    self.send_header("Connection", "close")  # T511: the app never reuses a connection the mock lingers on
                    self.end_headers()
                    return
                self.send_response(200)
                self.send_header("Content-Type", ctype)
                self.send_header("Content-Length", str(len(body) if isinstance(body, bytes) else os.path.getsize(body)))
                self.send_header("Connection", "close")  # T511: as above
                self.end_headers()
                if isinstance(body, bytes):
                    self.wfile.write(body)
                else:
                    sent = {"path": path, "at": time.strftime("%H:%M:%S"), "size": os.path.getsize(body), "sent": 0, "error": None}  # T511
                    mock.served.append(sent)
                    try:
                        with open(body, "rb") as f:
                            while True:
                                chunk = f.read(1 << 20)
                                if not chunk:
                                    break
                                self.wfile.write(chunk)
                                sent["sent"] += len(chunk)
                        self.wfile.flush()
                        # T511: the app closes first. Closed from here while the emulator still buffered the APK, the
                        # guest got its end of stream early under host load (wave 57's red, reproduced in T511's loaded run).
                        sent["linger"] = linger_until_closed(self.connection)
                    except OSError as x:
                        sent["error"] = f"{type(x).__name__}: {x}"
                        raise

        self.served = []  # T511: each file served, {path, at, size, sent, error}: did the host side send it all
        self.server = http.server.ThreadingHTTPServer(("127.0.0.1", port), Handler)
        self.server.daemon_threads = True
        self.thread = threading.Thread(target=self.server.serve_forever, daemon=True)
        self.thread.start()

    @property
    def api(self):
        return f"http://10.0.2.2:{self.port}{RELEASES_PATH}"

    def announce(self, tag, apk, code=None, sums_sha=None, version_json=True):
        """One published pre-release `tag` whose universal APK is [apk]; SHA256SUMS.txt says [sums_sha] (default: the
        file's real hash); version.json (when [version_json]) says [code] and the real hash."""
        real = sha256_file(apk)
        name = f"dystopo-{tag}-universal.apk"
        sums = f"{sums_sha or real} *{name}\n{'0' * 64} *NOTICES.md\n".encode()
        files = {name: (apk, "application/vnd.android.package-archive"), "SHA256SUMS.txt": (sums, "text/plain")}
        if version_json:
            files["version.json"] = (json.dumps({"tag": tag, "versionCode": code, "versionName": tag[1:], "apk": name, "sha256": real}).encode(), "application/json")
        self.release = {"tag": tag, "files": files, "apk": name}
        self.hits = {}
        return {"tag": tag, "apk": os.path.basename(apk), "sha256": real[:12], "sumsSha": (sums_sha or real)[:12], "versionJson": version_json, "code": code}

    def answer(self, path):
        r = self.release
        if path == RELEASES_PATH:
            if not r:
                return b"[]", "application/json"
            assets = [{"name": n, "size": len(b) if isinstance(b, bytes) else os.path.getsize(b),
                       "browser_download_url": f"http://10.0.2.2:{self.port}/dl/{r['tag']}/{n}"} for n, (b, _) in r["files"].items()]
            return json.dumps([{"tag_name": r["tag"], "draft": False, "prerelease": True, "assets": assets}]).encode(), "application/json"
        if r and path.startswith(f"/dl/{r['tag']}/"):
            f = r["files"].get(path.rsplit("/", 1)[-1])
            if f:
                return f
        return None, None

    def downloaded_apk(self):
        r = self.release
        return bool(r) and self.hits.get(f"/dl/{r['tag']}/{r['apk']}", 0) > 0

    def asked(self):
        return self.hits.get(RELEASES_PATH, 0)

    def close(self):
        self.server.shutdown()
        self.server.server_close()


# T139: how many patch steps above the build under test each newer fixture of the update part announces (tag_above),
# one tag per fixture as the fixed v0.1.9/10/11-alpha were; the report's offeredTags lists them with `derived`.
ABOVE = {"wrong-checksum": 1, "wrong-certificate": 2, "offer": 3}
# T143: the quiet fixtures, below a build: the previous release's own start-up check (below --prev-apk's versionName)
# and lower-quiet (below --apk's), each one patch step down ([tag_below]).
BELOW = {"install-previous": ("previous", 1), "lower-quiet": ("current", 1)}

# T223: the Updates row's version line, short; the whole build id behind Details ("This build: 0.1.19-alpha", before it the whole id).
VERSION_LINE = r"^(This build: |Up to date · )"
# T305: with the failure sentences of UpdateFailure (Updater.kt) since T301, so a failed check ends the wait at once.
UPDATE_FAILED = r"(Update check failed.*|The update check did not work\..*|GitHub did not answer\..*|No connection\.|The connection was cut\..*|Could not read the release list\.)"
UPDATE_LINE = r"^(Up to date.*|Update to .* (refused|is ready|not installed).*|No release with an APK.*|" + UPDATE_FAILED + r")$"
GITHUB_RATE_LIMIT_URL = "https://api.github.com/rate_limit"  # T305: read without spending the quota it reports


def github_core_quota(timeout=15):
    """T305: GitHub's unauthenticated core quota for this machine's public address ({"remaining", "limit", "reset"}), which
    the emulator shares through its NAT; None when it cannot be read. Read before the real-API step: at 0 the app's check
    is answered 403 "rate limited", which says nothing about the app."""
    req = urllib.request.Request(GITHUB_RATE_LIMIT_URL, headers={"User-Agent": "sweep-check", "Accept": "application/json"})
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r:
            core = json.loads(r.read().decode("utf-8"))["resources"]["core"]
        return {k: core.get(k) for k in ("remaining", "limit", "reset")}
    except (urllib.error.URLError, OSError, ValueError, KeyError, TypeError):
        return None


def rate_limited_skip(line, log_lines, quota):
    """T305: the reason the real-API step is a skip rather than a failure, or None: the app's check failed and its log
    names GitHub's rate limit (HTTP 403 "rate limited"), or the quota read before the check was already spent."""
    if quota and quota.get("remaining") == 0:
        when = time.strftime("%H:%M UTC", time.gmtime(quota["reset"])) if isinstance(quota.get("reset"), int) else "later"
        return f"GitHub's API quota for this network is spent (0 of {quota.get('limit')}, resets {when}); the real check was not asked"
    if line and re.match("^" + UPDATE_FAILED + "$", line) and any("rate limited" in l for l in log_lines[-40:]):
        return f"the app's check was answered by GitHub's rate limit ({line})"
    return None


def derived_tags(offered, names):
    """T139/T143: whether every tag the update part announced is the one derived from its build ([ABOVE] above the
    current build, [BELOW] below the build it names); a step that did not run is left out, none at all is False."""
    def want(step):
        if step in ABOVE:
            return tag_above(names["current"], ABOVE[step])
        build, n = BELOW[step]
        return tag_below(names[build], n)
    return bool(offered) and all(t == want(k) for k, t in offered.items())


def check_for_updates(dev, timeout=240):
    """Settings > About and advanced > Check for updates; returns the result line once the check has finished."""
    nodes = open_settings(dev, "About and advanced", "^Updates$")
    btn = dev.find("^Check for updates$", nodes)
    for _ in range(3):
        if btn:
            break
        w, h, _d = screen(dev)
        dev.shell("input", "swipe", str(w // 2), str(h * 3 // 4), str(w // 2), str(h // 3), "400")
        time.sleep(1)
        btn = dev.find("^Check for updates$")
    if not btn:
        raise RuntimeError(f"no Check for updates in Settings (texts: {dev.texts()[:30]})")
    dev.tap(btn)
    time.sleep(2)
    deadline = time.time() + timeout
    while time.time() < deadline:
        nodes = dev.nodes()
        if not dev.find("^Checking\\.\\.\\.$", nodes):
            n = dev.find(UPDATE_LINE, nodes)
            if n:
                return n["text"], dev.screencap("updates-row")[0]
        time.sleep(2)
    raise RuntimeError(f"no update result within {timeout} s (texts: {dev.texts()[:30]})")


def build_version(dev):
    """Settings > About and advanced: the Updates row's build id: since T223 the short line opened with Details, whose
    "Full build: <id> (<code>)" has what `git describe` adds; before it, the line itself."""
    nodes = open_settings(dev, "About and advanced", "^Updates$")
    line = dev.find(VERSION_LINE, nodes)
    if not line:
        return None
    details = dev.find("^Details$", nodes)
    if not details:
        return line["text"]
    dev.tap(details)
    full, _ = dev.wait_for("^Full build: ", 5)
    return full["text"] if full else line["text"]


def installs_allowed(dev):
    """Whether "install unknown apps" is on for Dystopo (the app op the Settings switch sets)."""
    out = dev.shell("appops", "get", PACKAGE, "REQUEST_INSTALL_PACKAGES", check_ok=False)
    return "allow" in out.lower() and "default" not in out.lower()


def system_install(dev, want_code, timeout=240):
    """Answers the system installer like a user: allow installs from this app the first time (Settings, the switch,
    back), then Update / Install; returns the taps once the package has want_code."""
    taps = []
    toggled = 0
    deadline = time.time() + timeout
    while time.time() < deadline:
        code, _ = version_of(dev)
        if code == want_code:
            return taps
        nodes = dev.nodes()
        texts = dev.texts(nodes)
        switch = dev.find(r"^Allow from this source$", nodes)
        if switch:
            # The Settings page for this app's "install unknown apps". Switch it on once (never off again), then go back
            # only if the page is still up: Android may return to the installer by itself, and Back there cancels it.
            if not installs_allowed(dev):
                if toggled:
                    # T99: one tap only. A tap that did not take (Settings refused the change: logcat AppOps "Cannot
                    # setMode") is not repeated, since a repeat that does take could be the one switching it off again.
                    raise RuntimeError("Allow from this source did not take (logcat: AppOps)")
                toggle = next((n for n in nodes if n["cls"].endswith("Switch") and n["bounds"]), None)
                dev.tap(toggle or switch)
                toggled += 1
                taps.append("Allow from this source")
                for _ in range(4):
                    time.sleep(1.5)
                    if installs_allowed(dev):
                        break
            if installs_allowed(dev) and dev.find(r"^Allow from this source$"):
                dev.shell("input", "keyevent", "KEYCODE_BACK")
                taps.append("back")
                time.sleep(2.5)
            continue
        for pat in (r"^(Update|UPDATE)$", r"^(Install|INSTALL)$", r"^(Settings|SETTINGS)$", r"^(Install anyway|INSTALL ANYWAY)$"):
            n = dev.find(pat, nodes)
            if n and n["pkg"] != PACKAGE:
                dev.tap(n)
                taps.append(n["text"])
                time.sleep(2)
                break
        else:
            time.sleep(2)
    raise RuntimeError(f"the update was not installed within {timeout} s (taps {taps}; texts {dev.texts()[:20]})")


def update_banner(dev, timeout=20):
    n, nodes = dev.wait_for(r"^Update to .*", timeout)
    return n, nodes


def part_update(args):
    """T83: the app's own update path on the release build, by taps. Builds A (--apk) and B (--new-apk, higher
    versionCode, same key) of this branch; the published release (--prev-apk) first, with data on it."""
    for k in ("prev_apk", "new_apk"):
        if not getattr(args, k) or not os.path.isfile(getattr(args, k)):
            return fail(f"--{k.replace('_', '-')} not found: {getattr(args, k)!r}")
    dev = device(args, "")
    run = Run(dev)
    apk = args.apk or default_apk(dev)
    new_code, new_name = apk_badging(args.new_apk)
    cur_code, cur_name = apk_badging(apk)
    prev_code, prev_name = apk_badging(args.prev_apk)
    if not (new_code and cur_code and new_code > cur_code):
        return fail(f"--new-apk must have a higher versionCode than --apk ({new_code} vs {cur_code})")
    bad_apk = other_key_copy(args.new_apk, dev.out)
    mock = MockReleases(args.mock_port)
    log = UpdaterLog(dev)
    st = {}
    names = debug.NamesOff(dev.exe, dev.serial)  # T573b: off while the previous release is there; the mock is asked by its address

    def point_at_mock():
        # update-api.txt in the app's external files dir: kept by `install -r`, removed by an uninstall.
        local = os.path.join(dev.out, "update-api.txt")
        with open(local, "w", encoding="ascii", newline="\n") as f:
            f.write(mock.api + "\n")
        dev.adb("push", local, UPDATE_API_FILE)
        dev.shell("chmod", "a+r", UPDATE_API_FILE, check_ok=False)

    def previous():
        # T99: the previous release is pointed at the mock too (before its first start), with an older release
        # announced, so its own start-up check is quiet and never depends on what GitHub publishes; it still records
        # that check in its preferences, which the current build must not inherit (lower-quiet).
        # T143: the tag derived from the previous build (one patch below it), not a fixed v0.1.2-alpha.
        st["lowerPrev"] = mock.announce(tag_below(prev_name, BELOW["install-previous"][1]), args.prev_apk, code=prev_code)
        st["lowerPrev"]["buildVersionName"] = prev_name
        names.off()
        release_with_pack(dev, args, apk=args.prev_apk, before_open=point_at_mock)
        st["prev"] = version_of(dev)
        r = map_settled(dev, "prev-map")
        return {"ok": r["ok"], "version": st["prev"], "announced": st["lowerPrev"], "png": r.get("png"), **({"error": r.get("error")} if not r["ok"] else {})}

    def data():
        set_units(dev, "Metres")
        record_track(dev, walk(*PARADISE, 46.7950, -121.7330, 8))
        tracks = track_rows(dev)
        close_tracks(dev)
        st["tracks"] = tracks
        # The previous build's start-up check (15 s after its start) must have run before the current build goes on:
        # that is the user's path, and what made the current build's check "not due" before T99.
        t0 = time.time()
        while time.time() - t0 < 45 and not mock.asked():
            time.sleep(2)
        st["prevAsked"] = mock.asked()
        return {"ok": bool(tracks), "tracks": tracks, "previousCheckAsked": st["prevAsked"], "previousCheckLines": log.checks(),
                **({} if tracks else {"error": "no track recorded"})}

    def current():
        # The mock is quiet first (an older release), so the build's own first check (15 s after start) finds nothing.
        # T143: the tag one patch below this build's versionName (the fixed v0.1.2-alpha before), as the newer fixtures derive theirs.
        st["lower"] = mock.announce(tag_below(cur_name, BELOW["lower-quiet"][1]), args.prev_apk, code=prev_code)
        st["lower"]["buildVersionName"] = cur_name
        point_at_mock()
        st["checksBefore"] = log.checks()
        out = dev.adb("install", "-r", "-g", apk, timeout=300, check_ok=False)
        if "Success" not in out:
            return fail(f"install -r: {out.strip()[-200:]}")
        names.back()
        st["cur"] = version_of(dev)
        open_map(dev, *PARADISE, 13, cold=True)
        return {"version": st["cur"], "ok": st["cur"][0] == cur_code}

    def lower_quiet():
        t0 = time.time()
        while time.time() - t0 < 60 and not mock.asked():
            time.sleep(2)
        auto = mock.asked()
        auto_lines = log.checks() - st.get("checksBefore", 0)
        time.sleep(3)
        banner, _ = dev.wait_for(r"^Update to ", 3)
        png = dev.screencap("lower-map")[0]
        line, row_png = check_for_updates(dev)
        close_sheet(dev)
        ok = auto > 0 and banner is None and line.startswith("Up to date") and not mock.downloaded_apk()
        return {"ok": ok, "announced": st["lower"], "dailyCheckAsked": auto, "startupCheckLines": auto_lines, "banner": bool(banner),
                "line": line, "png": png, "rowPng": row_png,
                **({} if ok else {"error": "the lower version was not quiet" if banner or not line.startswith("Up to date") else
                                  f"the start-up check never asked the mock API (previous build asked {st.get('prevAsked')}; updater-log.txt)"})}

    def wrong_checksum():
        # No version.json: the tag decides, one patch above this build's versionName (T129: a fixed tag stopped being
        # newer after each release); SHA256SUMS.txt lies about the APK.
        ann = mock.announce(tag_above(cur_name, ABOVE["wrong-checksum"]), args.new_apk, sums_sha="f" * 64, version_json=False)
        ann["buildVersionName"] = cur_name
        line, png = check_for_updates(dev)
        close_sheet(dev)
        banner, _ = dev.wait_for(r"refused", 6)
        map_png = dev.screencap("checksum-map")[0]
        refused = "refused" in line and "checksum" in line and mock.downloaded_apk()
        ok = refused and banner is not None  # T393: the map says so too, not only the Updates row
        if banner:
            dev.tap_text("^OK$", timeout=5)
        stall = {} if refused else {"served": mock.served[-4:], "stall": stall_evidence(dev, "wrong-checksum", (args.mock_port,))}  # T511
        return {"ok": ok, "announced": ann, "line": line, "rowPng": png, "png": map_png, "mapMessage": bool(banner), **stall,
                **({} if ok else {"error": f"not refused for the checksum: {line}" if not refused else f"no refusal message on the map ({line})"})}

    def wrong_certificate():
        # T139: the tag follows the build as wrong-checksum's does (the fixed v0.1.10-alpha before); version.json's
        # versionCode decides here, the tag is what the refusal line names.
        ann = mock.announce(tag_above(cur_name, ABOVE["wrong-certificate"]), bad_apk, code=new_code)
        ann["buildVersionName"] = cur_name
        line, png = check_for_updates(dev)
        close_sheet(dev)
        banner, _ = dev.wait_for(r"refused", 6)
        map_png = dev.screencap("certificate-map")[0]
        refused = "refused" in line and "certificate" in line and mock.downloaded_apk()
        ok = refused and banner is not None  # T393: the map says so too, not only the Updates row
        if banner:
            dev.tap_text("^OK$", timeout=5)
        return {"ok": ok, "announced": ann, "line": line, "rowPng": png, "png": map_png, "mapMessage": bool(banner),
                **({} if ok else {"error": f"not refused for the certificate: {line}" if not refused else f"no refusal message on the map ({line})"})}

    def offer():
        # T139: derived from the build like the two refusals (the fixed v0.1.11-alpha before), so the offer line names
        # a tag above this build after every release.
        ann = mock.announce(tag_above(cur_name, ABOVE["offer"]), args.new_apk, code=new_code)
        ann["buildVersionName"] = cur_name
        line, png = check_for_updates(dev)
        close_sheet(dev)
        banner, nodes = update_banner(dev)
        map_png = dev.screencap("offer-map")[0]
        notified = "Update to" in dev.shell("dumpsys", "notification", "--noredact", check_ok=False)
        ok = "is ready" in line and banner is not None and dev.find("^Install$", nodes) is not None
        st["offer"] = ann
        return {"ok": ok, "announced": ann, "line": line, "rowPng": png, "png": map_png, "banner": banner["text"] if banner else None,
                "notification": notified, **({} if ok else {"error": f"no update offer on the map ({line})"})}

    def install_step():
        # T99: a Settings process left from an earlier install of the app on this emulator keeps the app's old uid, and
        # its "Allow from this source" switch then fails ("Cannot setMode": the package does not belong to that uid);
        # restarting Settings makes it read the installed package again.
        dev.shell("am", "force-stop", "com.android.settings", check_ok=False)
        dev.tap_text("^Install$")
        taps = system_install(dev, new_code)
        st["new"] = version_of(dev)
        return {"taps": taps, "version": st["new"], "ok": st["new"][0] == new_code}

    def survived():
        open_map(dev, *PARADISE, 13, cold=True)
        card, _ = dev.wait_for(FIRST_RUN, 6)
        r = map_settled(dev, "new-map")
        texts = dev.texts(tracks_list(dev))
        tracks, counts = parse_track_rows(texts), list_counts(texts)  # T557: the list's own counts beside the rows read
        close_tracks(dev)
        nodes = open_settings(dev, "Units and display", "^Units$")
        metric = dev.find("^Metres$", nodes) is not None
        close_sheet(dev)
        version = build_version(dev)
        close_sheet(dev)
        checks = {"noFirstRunCard": card is None, "contours": r["ok"], "track": same_first_track(st["tracks"], tracks),
                  "runningNew": bool(version and new_name in version)}
        ok = all(checks.values())
        return {"ok": ok, "checks": checks, "tracks": tracks, "listCounts": counts, "png": r.get("png"), "versionLine": version,
                **({} if ok else {"error": "after the update: " + ", ".join(k for k, v in checks.items() if not v)})}

    def real_api():
        return real_api_step(dev, log)  # T556

    try:
        for name, fn in (("install-previous", previous), ("create-data", data), ("install-current", current),
                         ("lower-quiet", lower_quiet), ("wrong-checksum", wrong_checksum), ("wrong-certificate", wrong_certificate),
                         ("offer", offer), ("install", install_step), ("survived", survived), ("real-api", real_api)):
            if not run.step(name, fn):
                break
        run.step("alive", lambda: alive_and_clean(dev))
    finally:
        mock.close()
        dev.shell("rm", "-f", UPDATE_API_FILE, check_ok=False)
        log.close()
        names_back(dev, names)
    offered = {s["step"]: (s.get("announced") or {}).get("tag") for s in run.steps if s["step"] in ABOVE or s["step"] in BELOW}
    versions = {"previous": prev_name, "current": cur_name}
    return run.report(previous=os.path.basename(args.prev_apk), apk=os.path.basename(apk), newApk=os.path.basename(args.new_apk),
                      offeredTags={"buildVersionName": cur_name, "previousVersionName": prev_name, **offered,
                                   "derived": derived_tags(offered, versions)},
                      versions={"previous": [prev_code, prev_name], "current": [cur_code, cur_name], "new": [new_code, new_name]},
                      updaterLog=log.path, updaterLines=log.lines()[-60:], served=mock.served)  # T511: each file's bytes and linger


# T556: the `update` part's real-api step, outside part_update so that a test can run it without a device or the network.
# The app's log line for a releases API that answered 404 (Updater.kt, check): "other 404: HTTP 404 from api.github.com".
CHECK_FAILED_LINE = r"update check failed \(attempt \d+\): (.*)$"
RELEASES_404 = r"other 404: HTTP 404 from api\.github\.com\b"


def not_public_skip(line, log_lines):
    """T556: the reason the real-API step is a skip rather than a failure, or None: the app's check failed and the last
    failure in [log_lines] (this check's own) is a 404 of the releases API, GitHub's answer without a token for a
    repository that is not public. Any other failure (a 5xx, a timeout, a body that does not parse, a 404 of another
    host) is None and stays a failure."""
    if not (line and re.match("^" + UPDATE_FAILED + "$", line)):
        return None
    failures = [m.group(1) for m in (re.search(CHECK_FAILED_LINE, l) for l in log_lines) if m]
    if failures and re.match(RELEASES_404, failures[-1]):
        return f"the releases API answered 404: the repository is not public, or not reachable without a token ({line})"
    return None


def real_api_step(dev, log):
    """The real GitHub API, read only: nothing newer than this branch's build is published, so it is quiet.
    T305: GitHub's unauthenticated quota is per public address, shared with every device behind it; spent, the app's
    check is answered 403, so the step is a skip with its reason (`skipped`), never a pass or a failure. T556: so is a
    404, the repository's visibility and not the app."""
    quota = github_core_quota()
    why = rate_limited_skip(None, [], quota)
    if why:
        return {"ok": True, "skipped": why, "quota": quota}
    dev.shell("rm", "-f", UPDATE_API_FILE, check_ok=False)
    before = len(log.lines())
    line, png = check_for_updates(dev, timeout=120)
    close_sheet(dev)
    lines = log.lines()
    why = rate_limited_skip(line, lines, None) or not_public_skip(line, lines[before:])
    if why:
        return {"ok": True, "skipped": why, "line": line, "rowPng": png, "quota": quota}
    banner, _ = dev.wait_for(r"^Update to ", 3)
    ok = line.startswith("Up to date") and banner is None
    return {"ok": ok, "line": line, "rowPng": png, "quota": quota, **({} if ok else {"error": f"real API: {line}"})}
# end T556


# --- a cold start with an update check in flight (T440) ------------------------------------------------------------

COLD_UPDATE_DONE = ("refused", "failed", "up_to_date", "ready")
SNAPSHOT_CRASH = "created after the snapshot was taken"  # finding 2026-12-02-updater-state-read-before-it-exists-crashes-a-cold-start


def part_coldupdate(args):
    """T440 (debug build: --serial, --port, --mock-port; --cold-runs, default 10): a cold start with an update check in
    flight, --cold-runs times. Each run force-stops the app, starts it cold, takes the debug port and token from logcat as
    soon as the server announces them and asks `POST /update/check` at once (`wait=0`) against a mock releases API (as the
    `update` part's) that announces the installed debug APK itself as a newer release, so the check downloads and hashes
    it while the map's first compositions run and the launch's `updater` stage makes the updater; the package check then
    refuses it (not a higher versionCode), and the refusal shows on the map. Before T440 the updater's Compose state made on
    another thread while a composition's snapshot was open crashed that composition ("Reading a state that was created
    after the snapshot was taken", seen once in seven cold starts). A run passes when the check ends (refused, or any
    other end), the process that started is the one still running, and the crash buffer holds nothing of the app since its
    start, and a refusal shows on the map within 10 s (`GET /update` `overlay.shown`). The refusal is acknowledged and the
    updater reset after each run."""
    out_dir = os.path.abspath(args.out)
    os.makedirs(out_dir, exist_ok=True)
    dev = firstrun.Device(args.serial, out_dir)
    exe = debug.adb_path()
    path = dev.shell("pm", "path", PACKAGE, check_ok=False)
    base = next((l.split(":", 1)[1].strip() for l in path.splitlines() if l.startswith("package:") and l.strip().endswith("base.apk")), None)
    if not base:
        return fail(f"the debug build ({PACKAGE}) is not installed on {args.serial}")
    apk = os.path.join(out_dir, "installed-debug.apk")
    want = int((dev.shell("stat", "-c", "%s", base, check_ok=False).strip() or "0").split()[-1])
    for attempt in range(3):  # a pull of the APK was cut short once (exit 1 at 2.6 MB); it is only read here
        dev.adb("pull", base, apk, timeout=300, check_ok=False)
        if os.path.isfile(apk) and os.path.getsize(apk) == want:
            break
        time.sleep(2)
    else:
        return fail(f"could not pull the installed debug APK ({want} bytes) from {args.serial}")
    mock = MockReleases(args.mock_port)
    ann = None
    runs = []
    try:
        for i in range(1, args.cold_runs + 1):
            t0 = time.time()
            # A tag of its own per run: the previous run's "OK" (acknowledgedTag) and the reset after it are both written with
            # SharedPreferences.apply(), and a force-stop between the two writes left the acknowledgement on disk once, which
            # hid the next run's refusal of the same tag (nothingToOffer).
            ann = mock.announce(f"v99.0.{i}-alpha", apk, code=2_000_000_000)
            dev.shell("am", "force-stop", PACKAGE, check_ok=False)
            since = debug.device_now(exe, args.serial)
            dev.shell("am", "start", "-n", ACTIVITY, check_ok=False)
            r = {"run": i}
            try:
                _, token = debug.bootstrap(exe, args.serial, args.port, since=since)
                pid = app_pid(dev)
                r["endpointS"] = round(time.time() - t0, 1)
                base_url = f"http://127.0.0.1:{args.port}"

                def call(method, route):
                    req = urllib.request.Request(base_url + route, method=method, headers={"X-Dystopo-Token": token})
                    with urllib.request.urlopen(req, timeout=60) as resp:
                        return json.loads(resp.read().decode("utf-8") or "null")

                st = call("POST", "/update/check?wait=0&api=" + urllib.parse.quote(mock.api, safe=""))
                r["checkAskedS"] = round(time.time() - t0, 1)
                phases = [((st or {}).get("state") or {}).get("phase")]
                deadline = time.time() + 180
                while time.time() < deadline and phases[-1] not in COLD_UPDATE_DONE:
                    time.sleep(0.5)
                    ph = ((call("GET", "/update") or {}).get("state") or {}).get("phase")
                    if ph != phases[-1]:
                        phases.append(ph)
                upd = {}
                shown_by = time.time() + 10  # the map's offer recomposes with the end of the check
                while time.time() < shown_by:
                    upd = call("GET", "/update") or {}
                    if (upd.get("overlay") or {}).get("shown"):
                        break
                    time.sleep(0.5)
                r.update(phases=phases, message=(upd.get("state") or {}).get("message"), offer=(upd.get("overlay") or {}).get("shown"),
                         offerHiddenBecause=(upd.get("overlay") or {}).get("hiddenBecause"),
                         downloaded=mock.downloaded_apk(), png=dev.screencap(f"cold-{i:02d}")[0])
                call("POST", "/update/ack")
                call("POST", "/update/reset")
                still = app_pid(dev)
                crash = debug.launch_crash(exe, args.serial, since, PACKAGE, out_dir)
                r.update(pid=pid, pidAfter=still)
                problems = []
                if phases[-1] not in COLD_UPDATE_DONE:
                    problems.append(f"the check did not end within 180 s (phases {phases})")
                if phases[-1] == "refused" and not r["offer"]:
                    problems.append(f"the refusal is not shown on the map (hidden because {r['offerHiddenBecause']})")
                if not still or still != pid:
                    problems.append(f"the process that started ({pid}) is not the one running ({still})")
                if crash:
                    problems.append(f"the app crashed: {crash}" + (" (the snapshot read of T440)" if SNAPSHOT_CRASH in crash else ""))
                r["ok"] = not problems
                if problems:
                    r["error"] = "; ".join(problems)
            except Exception as e:
                crash = debug.launch_crash(exe, args.serial, since, PACKAGE, out_dir)
                r.update(ok=False, error=f"{type(e).__name__}: {e}" + (f"; the app crashed: {crash}" if crash else ""))
            r["seconds"] = round(time.time() - t0, 1)
            runs.append(r)
            print(f"[ui] coldupdate run {i}: {'ok' if r['ok'] else r.get('error')} ({r['seconds']} s)", file=sys.stderr)
    finally:
        mock.close()
    passed = sum(1 for r in runs if r["ok"])
    return {"ok": passed == len(runs) and len(runs) == args.cold_runs, "runs": len(runs), "passed": passed, "announced": ann,
            "steps": runs, **({} if passed == len(runs) else {"error": f"{len(runs) - passed} of {len(runs)} cold starts failed"})}

# --- diagnostics (T143) ---------------------------------------------------------------------------------------

DIAG_NOW = ["Max heap", "Heap used now", "Peak since launch", "Native heap", "PSS", "Phone memory free", "Map renders", "Trims",
            "Last memory signal"]
DIAG_LAST = ["Ended", "Peak heap"]


def merge_screens(lines, screen_texts):
    """The texts of a list read screen by screen while it scrolls: [screen_texts] appended to [lines] after the longest
    run at the end of [lines] that the new screen starts with (what both screens show), so nothing is listed twice and
    two equal lines of different sections both stay."""
    best = 0
    for k in range(min(len(lines), len(screen_texts)), 0, -1):
        if lines[-k:] == screen_texts[:k]:
            best = k
            break
    return lines + screen_texts[best:]


def diagnostics_sections(lines):
    """The Diagnostics row's text as {label: value} for the live part (`now`) and under "Last session" (`last`)."""
    out = {"now": {}, "last": {}}
    if "Diagnostics" not in lines:
        return out
    part = "now"
    for t in lines[lines.index("Diagnostics") + 1:]:
        if t == "Last session":
            part = "last"
            continue
        if t in ("Refresh", "Copy report"):
            break
        m = re.match(r"^([A-Z][^:]{1,40}): (.+)$", t)
        if m and m.group(1) not in out[part]:
            out[part][m.group(1)] = m.group(2)
    return out


def mb_of(value):
    m = re.match(r"^(\d+(?:\.\d+)?) MB", value or "")
    return float(m.group(1)) if m else None


def settled(dev, pattern, timeout=10):
    """The node matching [pattern] once two dumps agree on where it is: after a swipe the page can still be moving, and a tap
    at the first dump's place then lands on the row that moved there (T223's longer page: Map data and sources)."""
    deadline = time.time() + timeout
    last = None
    while time.time() < deadline:
        n = dev.find(pattern, dev.nodes())
        if n and last and n["bounds"] == last["bounds"]:
            return n
        last = n
        time.sleep(0.5)
    raise RuntimeError(f"'{pattern}' did not settle on screen within {timeout} s (texts: {dev.texts()[:25]})")


DIAG_FOLD_LINE = r"^How much memory the app uses"  # DiagnosticsRow.kt: the line under the row's own fold heading, open or not


def diagnostics_fold(dev, nodes):
    """T305: the Diagnostics row's own "Technical details" heading: the last one above the row's line DIAG_FOLD_LINE, or
    None while that line is not on screen. The Updates row has a fold of the same name when a check failed (the
    2026-11-18 sweep: GitHub's rate limit, its fold open on "Hide"), and the first heading on the page is that one."""
    line = dev.find(DIAG_FOLD_LINE, nodes)
    if not line:
        return None
    heads = [n for n in nodes if (n["text"] or n["desc"]) == "Technical details" and n["bounds"] and n["bounds"][1] < line["bounds"][1]]
    return max(heads, key=lambda n: n["bounds"][1]) if heads else None


def read_diagnostics(dev, timeout=40):
    """Settings > About and advanced, scrolled down to the Diagnostics row until its Copy report, T223's "Technical
    details" fold opened on the way (a tap on its own heading, diagnostics_fold: the Updates row can have a fold of the
    same name, and "Hide" can show twice on the page, so the fold is never read by that): the row's lines in order (read
    across the scrolls) and the screenshots on the way."""
    open_settings(dev, "About and advanced", "^Updates$")
    dev.wait_for("^Technical details$|^Diagnostics$|^Max heap: ", 5)
    lines, shots = [], []
    w, h, _d = screen(dev)
    deadline = time.time() + timeout
    fold_opened = False
    while time.time() < deadline:
        nodes = dev.nodes()
        if not fold_opened and not dev.find("^Max heap: ", nodes):
            fold = diagnostics_fold(dev, nodes)
            if fold:
                dev.tap(fold)
                fold_opened = True
                time.sleep(1)
                nodes = dev.nodes()
        lines = merge_screens(lines, dev.texts(nodes))
        if dev.find("^Max heap: ", nodes):
            shots.append(dev.screencap("diagnostics")[0])
        # Well inside the page: at the sheet's lower edge its node is taller than what shows, and a tap at the node's centre
        # falls through the sheet's padding to the map's credit line, which opens Map data and sources.
        copy_row = dev.find("^Copy report$", nodes)
        if copy_row and copy_row["bounds"][3] <= h * 9 // 10 and "Max heap" in diagnostics_sections(lines)["now"]:
            return lines, shots, nodes
        dev.shell("input", "swipe", str(w // 2), str(h * 3 // 4), str(w // 2), str(h * 2 // 5), "600")
        time.sleep(1)
    raise RuntimeError(f"no Diagnostics row with Copy report under About and advanced (texts: {lines[-25:]})")


def part_diagnostics(args):
    """T143: Settings > About and advanced > Diagnostics on the RELEASE build, by taps: the row's lines (every label,
    the max heap against the system's `dalvik.vm.heapsize`, since the manifest asks for the large heap), Copy report and
    Refresh, then a force-stop and a cold start, after which "Last session" names how it ended (API 30 and up:
    "force-stopped") and the peak it reached (the persisted mark the row's own reading wrote)."""
    dev = device(args, "")
    run = Run(dev)
    sdk = sdk_int(dev)

    def install_step():
        release_with_pack(dev, args)
        r = map_settled(dev, "map")
        return {"ok": r["ok"], "png": r.get("png"), **({"error": r.get("error")} if not r["ok"] else {})}

    def row():
        lines, shots, _ = read_diagnostics(dev)
        sec = diagnostics_sections(lines)
        heapsize = dev.shell("getprop", "dalvik.vm.heapsize", check_ok=False).strip()
        m = re.match(r"^(\d+)m$", heapsize)
        max_mb = mb_of(sec["now"].get("Max heap"))
        checks = {"nowLabels": all(k in sec["now"] for k in DIAG_NOW), "lastLabels": all(k in sec["last"] for k in DIAG_LAST),
                  "maxHeapIsTheLargeHeap": bool(m and max_mb is not None and abs(max_mb - int(m.group(1))) <= 1.0),
                  "usedBelowMax": (mb_of(sec["now"].get("Heap used now")) or 1e9) < (max_mb or 0)}
        ok = all(checks.values())
        return {"ok": ok, "checks": checks, "heapsize": heapsize, "now": sec["now"], "last": sec["last"], "png": shots[0] if shots else None,
                "pngs": shots, **({} if ok else {"error": "Diagnostics row: " + ", ".join(k for k, v in checks.items() if not v)})}

    def copy():
        dev.tap(settled(dev, "^Copy report$"))
        time.sleep(1.5)
        png = dev.screencap("copied")[0]  # Android 13 and up show their own copy confirmation; below, the app's toast
        return {**alive_and_clean(dev), "png": png}

    def refresh():
        dev.tap(settled(dev, "^Refresh$"))
        # Any live line: with the fold's page scrolled to Refresh, the first of them can be above the screen.
        n, _nodes = dev.wait_for("^(" + "|".join(DIAG_NOW) + "): ", 10)
        return {"ok": n is not None, **({} if n else {"error": "no Diagnostics line after Refresh"})}

    def after_force_stop():
        close_sheet(dev)
        dev.shell("am", "force-stop", PACKAGE)
        time.sleep(2)
        open_map(dev, *PARADISE, 13, cold=True)
        map_settled(dev, "relaunched")
        lines, shots, _ = read_diagnostics(dev)
        sec = diagnostics_sections(lines)
        ended = sec["last"].get("Ended", "")
        checks = {"ended": ended.startswith("force-stopped") if sdk >= 30 else ended.startswith("not reported"),
                  "peakKept": mb_of(sec["last"].get("Peak heap")) is not None}
        ok = all(checks.values())
        close_sheet(dev)
        return {"ok": ok, "checks": checks, "sdk": sdk, "last": sec["last"], "png": shots[-1] if shots else None,
                **({} if ok else {"error": "after the force-stop: " + ", ".join(k for k, v in checks.items() if not v)})}

    for name, fn in (("install", install_step), ("row", row), ("copy", copy), ("refresh", refresh), ("after-force-stop", after_force_stop)):
        if not run.step(name, fn):
            break
    run.step("alive", lambda: alive_and_clean(dev))
    return run.report(apk=os.path.basename(args.apk or default_apk(dev)), sdk=sdk)


PARTS = {"strings": part_strings, "routes": part_routes, "search": part_search, "features": part_features,
         "upgrade": part_upgrade, "update": part_update, "network": part_network, "matrix": part_matrix, "permissions": part_permissions,
         "background": part_background, "recenter": part_recenter, "bothunits": part_bothunits, "diagnostics": part_diagnostics,
         "flights": part_flights,  # T311
         "horizonflights": part_horizonflights,  # T312
         "coldupdate": part_coldupdate}  # T440


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("part", choices=sorted(PARTS))
    ap.add_argument("--serial", default=os.environ.get("ANDROID_SERIAL", ""))
    ap.add_argument("--apk", default="", help="the release APK (default: the build's split for the device's ABI; universal for strings)")
    ap.add_argument("--prev-apk", default="", help="upgrade, update: the previous published release's APK")
    ap.add_argument("--new-apk", default="", help="update: a build of this branch with a higher versionCode than --apk (same key)")
    ap.add_argument("--mock-port", type=int, default=9171, help="update, coldupdate: port of the mock releases API on 127.0.0.1 (the emulator's 10.0.2.2)")
    ap.add_argument("--cold-runs", type=int, default=10, help="coldupdate: cold starts with an update check in flight (T440)")
    ap.add_argument("--dem", default=os.path.join(REPO, "out", "rainier-dem.pmtiles"))
    ap.add_argument("--osm", default=os.path.join(REPO, "out", "rainier-outdoors.pmtiles"))
    ap.add_argument("--drive-dem", default=os.path.join(REPO, "out", "montblanc-dem.pmtiles"), help="features: the drive step's DEM pack (T288)")
    ap.add_argument("--names-osm", default=os.path.join(REPO, "out", "rainieromt-outdoors.pmtiles"),
                    help="features: the drive-names step's OpenMapTiles-schema Rainier pack (`devtool route omt-pack --area rainier-park`); missing: the step drives on the rainier pack (T476)")
    ap.add_argument("--drive-osm", default=os.path.join(REPO, "out", "montblanc-outdoors.pmtiles"),
                    help="features: the drive step's vector pack; when it is missing the step drives on the rainier pack (T288)")
    ap.add_argument("--feature-steps", default="", help="features: only these steps (comma-separated; install-map always runs), for a rerun of one")
    ap.add_argument("--features-half", default="all", choices=("all", "map", "sky", "routes"),
                    help="features (T353): map runs install-map to drive, sky install-map and the sky views from horizon on, "
                         "routes (T473) install-map and route-build-notified")
    ap.add_argument("--server", default="", help="a Dystopo server URL the emulator reaches (the host's LAN address)")
    ap.add_argument("--server-cmd", default="", help="network: JSON list, the command that starts that server")
    ap.add_argument("--server-config", default="", help="network: config file of the standalone server (./gradlew :server:installDist) to start, kill and restart")
    ap.add_argument("--proxy-port", type=int, default=0, help="network: listen here (all interfaces) and relay to the server, "
                    "so a sync can be cut mid-response; --server then names this port")
    ap.add_argument("--target-port", type=int, default=0, help="network: the server's own port when --server-config is not given")
    ap.add_argument("--port", type=int, default=0, help="routes/search/bothunits: host port forwarded to the debug server")
    ap.add_argument("--serial2", default="", help="bothunits: the second emulator")
    ap.add_argument("--port2", type=int, default=0, help="bothunits: host port forwarded to the second emulator's debug server")
    ap.add_argument("--sync-token", default="", help="bothunits: bearer token of a gated sync peer (--server)")
    ap.add_argument("--width-m", type=int, default=2000, help="bothunits: the trip corridor width A sets and B must receive (T143)")
    ap.add_argument("--routes-file", default=os.path.join(HERE, "routing-tour.txt"))
    ap.add_argument("--forced-404", action="store_true", help="routes: after the tour, plan a route where no pack is loaded and "
                    "check that the directions' 404 is recorded with its body (reported under `forced`, not in routesOk)")
    ap.add_argument("--pack-dir", default=os.path.join(REPO, "out"), help="routes: where a `pack=<name>` line finds <name>-outdoors.pmtiles (and -dem)")
    ap.add_argument("--search-file", default=os.path.join(HERE, "search-tour.txt"))
    ap.add_argument("--net-speed", default="umts", help="network: emulator network speed while a transfer is killed (gsm, edge, umts, hsdpa, lte, full, or up:down kbps)")
    ap.add_argument("--net-delay", default="umts", help="network: emulator network latency (gprs, edge, umts, none, or min:max ms)")
    ap.add_argument("--kill-after-mb", type=float, default=3.0, help="network: kill the server once the download shows this many MB")
    ap.add_argument("--sync-kill-ms", type=int, default=300, help="network: kill the server this long after Sync now")
    ap.add_argument("--fail-timeout", type=float, default=90, help="network: seconds for the app to show a failure")
    ap.add_argument("--bg-seconds", type=float, default=60)
    ap.add_argument("--recenter-tol", type=float, default=4.0, help="recenter: px between the puck before the pan and after the tap")
    ap.add_argument("--zoom-tol", type=float, default=0.35, help="recenter: zoom levels the scale bar's reading may be off (T176)")
    ap.add_argument("--font-scale", type=float, default=0)
    ap.add_argument("--dark", action="store_true")
    ap.add_argument("--locale", default="")
    ap.add_argument("--label", default="")
    ap.add_argument("--no-skips", action="store_true", help="upgrade (T587): a step that is skipped, in whole or in part, is red")
    ap.add_argument("--known", default="", help="comma-separated known defects reported but not failed (filed follow-ups)")
    ap.add_argument("--out", default=os.path.join("out", "ui"))
    args = ap.parse_args()
    if args.part == "features" and (unknown := feature_steps_unknown(args.feature_steps, args.features_half)):  # T560
        ap.error(f"--feature-steps: no step {', '.join(map(repr, unknown))} in --features-half {args.features_half} ({', '.join(feature_half(args.features_half))})")
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    sys.stderr.reconfigure(encoding="utf-8", errors="replace")
    if args.part not in ("strings",) and not args.serial:
        ap.error("--serial is required for device parts")
    use_package(debug.DEBUG_PACKAGE if args.part in DEBUG_PARTS else debug.RELEASE_PACKAGE)  # T303
    t0 = time.time()
    since = debug.device_now(debug.adb_path(), args.serial) if args.serial else None
    try:
        report = PARTS[args.part](args)
    except Exception as e:
        report = fail(f"{type(e).__name__}: {e}")
    if args.serial and not report.get("ok"):
        # T86: a launch that died is reported as that, with the exception line, not as "no settled map within N s".
        try:
            crash = debug.launch_crash(debug.adb_path(), args.serial, since, PACKAGE)
        except Exception:
            crash = None
        if crash:
            report = {**report, "launchCrash": crash, "error": f"the app crashed: {crash}; " + str(report.get("error", ""))}
    report = {"part": args.part, **({"label": args.label} if args.label else {}), "seconds": round(time.time() - t0, 1), **report}
    if args.serial:
        report.update(firstrun.capture_report())  # T185
        if FORWARD_RESTORES:
            report.update(forwardRestores=len(FORWARD_RESTORES), forwardRestoreEvents=FORWARD_RESTORES[:20])
    print(json.dumps(report, indent=1))
    sys.exit(0 if report.get("ok") else 1)


# T377
# --- features: search inside an area kept as tiles (T377), and the wave's fixture for one (T378 and T386 reuse it) -------
# The release build has no debug routes, so the step drives the DEBUG build installed beside it on the same emulator (the
# boot installs it and pushes the Rainier pack; its own package id, its own files): it is brought to the front, the
# fixture is seeded through its debug routes, the frames are its screens, and the release build is brought back after.
TILE_AREA_NAME = "Paradise tiles"  # AreaRoutes.seedTileArea's default name
SEARCH_TILES_AT = (46.7865, -121.7353)  # Paradise (the place point), inside the fixture's ring
SEARCH_TILES_LINE = r"^With routing and place search$"  # OfflineMapList.HOLDS_TILES (T432; "Map and place search, no routes" before)
DRAW_HINT_LINE = r"^Tap the map to add a corner\. "  # AreaPicker.DRAW_HINT (T574: the line of what a drawn area is kept as went)
# T391: the server the fixture pins on the debug build for its run: one that never answers (the host's port 9, where nothing
# listens), so the steps read what the phone holds with the online source unreachable, whatever server an earlier part left
# set (the closing sweep of wave 49 found the sweep's device server, stopped after the debug parts, still set there) and
# whatever the sweep's mode. Not "none": the fixture keeps the area's tiles under an online source's keys, as a download does.
# Never a public source, and nothing is fetched (the seeding copies a pack's tiles).
# DYSTOPO_FIXTURE_SERVER overrides it for a run by hand (the two server states compared for the terrain read finding).
FIXTURE_SERVER = os.environ.get("DYSTOPO_FIXTURE_SERVER") or "http://10.0.2.2:9"


def _pin_server(srv, url, timeout=30):
    """T391: sets the debug build's server to [url] with the direct sources off; returns what it found (to restore) and
    whether `GET /online` named [url] as the fetcher's server within [timeout] s."""
    _, st = srv.call("GET", "/settings")
    _, d = srv.call("GET", "/firstrun/direct")
    found = {"server": (st or {}).get("server") or "", "direct": bool((d or {}).get("enabled"))}
    srv.call("POST", "/firstrun/direct?on=0")
    srv.call("POST", "/settings?server=" + urllib.parse.quote(url, safe=""))
    deadline = time.time() + timeout
    while True:
        _, o = srv.call("GET", "/online")
        named = ((o or {}).get("fetcher") or {}).get("server") == url
        if named or time.time() >= deadline:
            return found, named
        time.sleep(0.5)


def _restore_server(srv, found):
    """T391: puts back the server and the direct sources [_pin_server] found."""
    srv.call("POST", "/settings?server=" + urllib.parse.quote(found.get("server") or "", safe=""))
    srv.call("POST", f"/firstrun/direct?on={1 if found.get('direct') else 0}")


def _free_port():
    import socket
    with socket.socket() as s:
        s.bind(("127.0.0.1", 0))
        return s.getsockname()[1]


def _paradise_pack(srv):
    """The name of the pack on the debug build whose box holds Paradise (`GET /areas/rows`), or None."""
    _, rows = srv.call("GET", "/areas/rows")
    lat, lon = SEARCH_TILES_AT
    names = []
    for r in (rows or {}).get("rows") or []:
        b = r.get("bounds")
        if r.get("pack") and isinstance(b, list) and len(b) == 4 and b[0] <= lon <= b[2] and b[1] <= lat <= b[3]:
            names.append(r["pack"])
    return next((n for n in names if n == "rainier"), names[0] if names else None)


def _packs_over(srv, lat, lon):
    """T559: the packs in use (not switched off) whose box holds (lat, lon), from `GET /areas/rows`."""
    _, rows = srv.call("GET", "/areas/rows")
    out = []
    for r in (rows or {}).get("rows") or []:
        b = r.get("bounds")
        if r.get("pack") and r.get("off") is not True and isinstance(b, list) and len(b) == 4 and b[0] <= lon <= b[2] and b[1] <= lat <= b[3]:
            out.append(r["pack"])
    return out


def _switch_packs(srv, packs, off):
    """T559: each of [packs] switched off or on (`POST /areas/rows/off`)."""
    for name in packs:
        srv.call("POST", f"/areas/rows/off?id=pack:{urllib.parse.quote(name)}&off={1 if off else 0}")


def _area_status(srv, area_id, timeout=180):
    """The area's entry of `GET /search/status` once it is no longer busy (or the time is up), and the whole index state."""
    deadline = time.time() + timeout
    entry, index = None, None
    while True:
        _, st = srv.call("GET", "/search/status")
        index = (st or {}).get("index") or {}
        entry = next((a for a in index.get("areas") or [] if a.get("areaId") == area_id), None)
        if entry and entry.get("status") in ("ready", "error", "refused") or time.time() >= deadline:
            return entry, index
        time.sleep(1)


def tile_area_fixture(dev, args, body, skip_open_case=None, seed_query=""):
    """T377: the wave's fixture for "an area kept as tiles", for T378 and T386 too. On the debug build beside the release
    one: brought to the front at Paradise, `body(fx)` runs with the Rainier pack OFF (`POST /areas/rows/off`, T342) and a
    drawn area around Paradise recorded as a finished tile area from the pack's own vector tiles (`POST
    /areas/fixture/tiles`, no network). `fx` is a dict: `srv` (DebugServer), `pack`, `area` (the seeding's answer, `id`
    among it) and `dev`. With `skip_open_case(fx)` given, it runs first with the pack ON and the area seeded as a download
    beside an open map would be (`skipOpen=1`: the tiles the pack answers are left out), before the pack goes off and the
    area is seeded whole. Always after: the area deleted, the pack on again, the debug build stopped if it was not running,
    the release build back at Paradise. Returns body's result. T432: [seed_query] (`&ring=...&detail=full&dem=1`) is added to
    the seeding's query."""
    pkg = debug.DEBUG_PACKAGE
    if pkg not in dev.shell("pm", "list", "packages", pkg, check_ok=False):
        return fail(f"the debug build ({pkg}) is not installed on {args.serial}: the step seeds its fixture through debug routes")
    exe = debug.adb_path()
    was_running = debug.app_pid(exe, args.serial, pkg) is not None
    lat, lon = SEARCH_TILES_AT
    uri = f"'dystopo://map?lat={lat}&lon={lon}&z=13'"
    # A cold start: the part cleared logcat (release_with_pack), so a running debug build's port line is gone.
    dev.shell("am", "force-stop", pkg, check_ok=False)
    dev.shell("am", "start", "-W", "-a", "android.intent.action.VIEW", "-d", uri, "-n", debug.activity(pkg), timeout=60)
    port = args.port or _free_port()
    srv = DebugServer(port, args.serial)
    fx = {"srv": srv, "dev": dev, "pack": None, "area": None}
    pack = None
    result = None
    found = None
    try:
        found, pinned = _pin_server(srv, FIXTURE_SERVER)  # T391: no server state left by an earlier part
        fx["server"] = {"pinned": FIXTURE_SERVER, "found": found["server"], "foundDirect": found["direct"]}
        if not pinned:
            return fail(f"the debug build did not take the fixture's server {FIXTURE_SERVER} (found {found})")
        pack = _paradise_pack(srv)
        if not pack:
            return fail("no pack on the debug build covers Paradise (GET /areas/rows): the fixture copies its tiles")
        fx["pack"] = pack
        if skip_open_case is not None:
            srv.call("POST", f"/areas/rows/off?id=pack:{urllib.parse.quote(pack)}&off=0")
            code, seeded = srv.call("POST", f"/areas/fixture/tiles?pack={urllib.parse.quote(pack)}&skipOpen=1")
            if code != 200:
                return fail(f"POST /areas/fixture/tiles?skipOpen=1: {code} {seeded}")
            fx["area"] = seeded
            r = skip_open_case(fx)
            fx["skipOpenCase"] = r
            if not (r or {}).get("ok", True):
                return r
        code, off = srv.call("POST", f"/areas/rows/off?id=pack:{urllib.parse.quote(pack)}&off=1")
        if code != 200:
            return fail(f"POST /areas/rows/off: {code} {off}")
        code, seeded = srv.call("POST", f"/areas/fixture/tiles?pack={urllib.parse.quote(pack)}{seed_query}", timeout=300)
        if code != 200:
            return fail(f"POST /areas/fixture/tiles: {code} {seeded}")
        fx["area"] = seeded
        result = body(fx)
    finally:
        try:
            if fx.get("area") and fx["area"].get("id"):
                srv.call("DELETE", f"/areas/{fx['area']['id']}")
            if pack:
                srv.call("POST", f"/areas/rows/off?id=pack:{urllib.parse.quote(pack)}&off=0")
                _, rows = srv.call("GET", "/areas/rows")
                fx["packsOffAfter"] = [x.get("pack") for x in (rows or {}).get("rows") or [] if x.get("off") is True]
            srv.call("POST", "/areas/picker/close")
            srv.call("POST", "/areas/ui?open=0")
            srv.call("POST", "/search/clear")
            if found is not None:
                _restore_server(srv, found)  # T391
        except Exception as e:  # the cleanup is reported by the step's own checks; never raised over its result
            print(f"[ui] tile area fixture cleanup: {type(e).__name__}: {e}", file=sys.stderr)
        if not was_running:
            dev.shell("am", "force-stop", pkg, check_ok=False)
        if not args.port:
            dev.adb("forward", "--remove", f"tcp:{port}", check_ok=False)
        open_map(dev, *PARADISE, 13)  # the release build in front again
    if isinstance(result, dict):
        result["packsOffAfter"] = fx.get("packsOffAfter")
        result["server"] = fx.get("server")  # T391
        if fx.get("packsOffAfter"):
            result.update(ok=False, error=f"maps left off after the step: {fx['packsOffAfter']}")
    return result


def search_tiles_step(dev, args):
    """T377: search inside an area kept as tiles. With the pack on and the area seeded as a download beside it (skipOpen),
    `GET /search/status` names the area's tiles missing; then, the pack off and the area seeded whole: `GET /search` at
    Paradise answers `found` from the area, the status shows it ready with no tile missing, a route there no longer answers
    `tiles-only` (T432: it routes on the area's own network; `area-routes` checks the routes); frames of the search box
    (`search-tiles-box`), the Offline maps row (`search-tiles-row`) and Draw an area (`search-tiles-draw`). The pack is on
    again after it."""
    lat, lon = SEARCH_TILES_AT

    def missing_case(fx):
        srv = fx["srv"]
        code, r = srv.call("GET", f"/search?q=Paradise&lat={lat}&lon={lon}")
        entry, _ = _area_status(srv, fx["area"]["id"])
        missing = (entry or {}).get("tilesMissing")
        ok = bool(entry) and (missing or 0) > 0
        return {"ok": ok, "searchCode": code, "reason": (r or {}).get("reason"), "searchFrom": (r or {}).get("searchFrom"),
                "skipped": fx["area"].get("skippedOpenMap"), "status": entry and {k: entry.get(k) for k in (
                    "status", "tilesPlanned", "tilesPresent", "tilesMissing", "missingByZoom", "deepestZoom")},
                **({} if ok else {"error": f"with the pack on, the area seeded beside it names no tiles missing: {entry}"})}

    def body(fx):
        srv, area = fx["srv"], fx["area"]
        aid = area["id"]
        out = {"pack": fx["pack"], "seeded": {k: area.get(k) for k in ("id", "copied", "outsidePack", "bytes", "ms", "network")},
               "missingCase": fx.get("skipOpenCase")}
        errors = []
        code, r = srv.call("GET", f"/search?q=Paradise&lat={lat}&lon={lon}")
        if code == 503:  # no index ready yet: the area's is the only one with the pack off
            time.sleep(2)
        entry, index = _area_status(srv, aid)
        code, r = srv.call("GET", f"/search?q=Paradise&lat={lat}&lon={lon}")
        hits = (r or {}).get("hits") or []
        out["search"] = {"code": code, "reason": (r or {}).get("reason"), "coverage": (r or {}).get("coverage"),
                         "routeCoverage": (r or {}).get("routeCoverage"), "searchFrom": (r or {}).get("searchFrom"),
                         "top": [(h.get("name"), h.get("kind"), h.get("pack")) for h in hits[:3]]}
        out["status"] = entry and {k: entry.get(k) for k in ("status", "buildMs", "loadMs", "entries", "bytes", "peakHeapBytes", "heapStartBytes",
                                                             "tilesPlanned", "tilesPresent", "tilesMissing", "zooms", "deepestZoom", "scanMs")}
        if (r or {}).get("reason") != "found" or not hits or hits[0].get("pack") != TILE_AREA_NAME:
            errors.append(f"GET /search?q=Paradise: {out['search']}")
        if not entry or entry.get("status") != "ready" or entry.get("tilesMissing") != 0:
            errors.append(f"the area's index is not ready with no tile missing: {out['status']}")
        _, cam = srv.call("GET", "/camera")  # T391: the zoom the route's coverage is read at, for a reader of a failure
        out["cameraZoom"] = ((cam or {}).get("camera") or cam or {}).get("zoom")
        code, route = srv.call("POST", f"/route?from={lat},{lon}&to=46.8024,-121.7289&mode=hike")
        out["route"] = {"code": code, "reason": ((route or {}).get("details") or {}).get("reason") or (route or {}).get("reason"),
                        "message": (route or {}).get("message")}
        # T432: an area kept as tiles routes now (its own network); the route never answers tiles-only there.
        if (route or {}).get("error") == "empty_graph" and "tiles-only" in json.dumps(route or {}):
            errors.append(f"a route inside the area still answers tiles-only: {out['route']}")
        out["routePng"] = dev.screencap("search-tiles-route")[0]
        srv.call("POST", "/route/clear")
        # The frames: the search box with its results, the area's row in Offline maps, and Draw an area.
        srv.call("POST", f"/search/ui?focus=1&q=Paradise")
        n, nodes = dev.wait_for("^Paradise$", 15)
        out["box"] = [t for t in dev.texts(nodes) if "Paradise" in t or "Indexing" in t or "Search" in t][:8]
        out["boxPng"] = dev.screencap("search-tiles-box")[0]
        if not n:
            errors.append("the search box lists no 'Paradise'")
        srv.call("POST", "/search/ui?focus=0")
        srv.call("POST", "/search/clear")
        srv.call("POST", f"/areas/ui?open=1&detail=area:{aid}")
        n, nodes = dev.wait_for(SEARCH_TILES_LINE, 15)
        out["row"] = [t for t in dev.texts(nodes) if TILE_AREA_NAME in t or "search" in t.lower()][:8]
        out["rowPng"] = dev.screencap("search-tiles-row")[0]
        if not n:
            errors.append("the area's row does not read 'With routing and place search'")
        # T439: the v0.1.53 draft's red run: Draw an area asked while Offline maps was still closing left the list on screen
        # (`draw` false): wait for it to close, and ask once more after a miss (`drawTries`, `drawCodes`).
        out["drawCodes"] = []
        for out["drawTries"] in (1, 2):
            srv.call("POST", "/areas/picker/close")
            srv.call("POST", "/areas/ui?open=0")
            _wait_gone(dev, "^Offline maps$", 10)
            code, _ = srv.call("POST", "/areas/draw")
            out["drawCodes"].append(code)
            n, nodes = dev.wait_for(DRAW_HINT_LINE, 15)
            if n:
                break
        out["drawPng"] = dev.screencap("search-tiles-draw")[0]
        if not n:
            errors.append("Draw an area does not open the editor")
        srv.call("POST", "/areas/picker/close")
        return {"ok": not errors, **out, "png": out["boxPng"], **({"error": "; ".join(errors)} if errors else {})}

    return tile_area_fixture(dev, args, body, skip_open_case=missing_case)
# end T377


# --- T432: routes inside an area kept as tiles (ADR 0073, layer A) ---------------------------------------------------------

# The fixture's area for routes: a box from Longmire to east of Paradise, copied from the Rainier pack's own tiles at full
# detail with its elevation (no network), the pack off. Paradise to Longmire by car and on foot; a road pair at the area's
# edge (the Nisqually road leaving its south-west corner to the Stevens Canyon road at its east edge; `devtool route area
# --bbox -121.83,46.745,-121.70,46.80 --edge-roads` found the two nodes).
AREA_ROUTES_RING = "46.738,-121.83;46.738,-121.68;46.80,-121.68;46.80,-121.83"
AREA_ROUTES_NAME = "Rainier tiles"
AREA_ROUTES_DENSEST = (331, 722)  # the z11 block of Paradise and Longmire: 48 of the area's 70 tiles
AREA_ROUTES_PAIRS = (
    ("drive", (46.7864, -121.7366), (46.7500, -121.8120)),  # Paradise to Longmire
    ("hike", (46.7864, -121.7366), (46.7500, -121.8120)),
    ("drive", (46.7399, -121.8263), (46.7703, -121.6846)),  # the edge pair
)
DISC_TOO_DENSE = "This end is in a part of the map too dense to route on this phone now; move the end or try again"  # AreaRouting.DISC_TOO_DENSE
# RouteSession.buildEndedLine, a build the heap guard refused; T614: with the way out of a hike (RoutesOnUse's PLAN_CLOSER_OR_DRIVE)
AREA_NEEDS_MEMORY = (f"Routes in {AREA_ROUTES_NAME} need more memory than this phone has free. "
                     "Plan between closer points, or plan it as a drive on the major roads")
AREA_PLAN_AS_DRIVE = "Plan as a drive"  # LongRoutes.PLAN_AS_DRIVE, the card's button
AREA_ROUTES_APART_CAP = 77_000_000  # a guard cap that leaves Paradise and Longmire small discs that do not join
LONG_MISSING = "Long routes need the major roads between here and there. Get them in Offline maps."  # T448: LongRoutes.ROADS_MISSING_SENTENCE
LONG_OFFER = r"^Roads for long routes: Get \(about [\d.]+ (MB|GB)\)$"  # T448: LongRoutes.offerLine


def area_route_ends(status):
    """T432, pure (test_android_ui.py): `GET /route/status`'s last route per end as (layer, radiusM), and the area states."""
    ar = (status or {}).get("areaRouting") or {}
    ends = [(e.get("layer"), e.get("radiusM")) for e in ((ar.get("last") or {}).get("ends") or [])]
    return ends, ar.get("areas") or []


AREA_ROUTES_ASIDE = ((46.7399, -121.8263), (46.7390, -121.8290))  # both in the area's south-west block, none of Paradise's or Longmire's


def area_routes_caps(area):
    """T578d, pure (test_android_ui.py): (one pass's estimate, the densest block's) of an area's state, or None: of a build that measured
    the block of Paradise and Longmire itself. The area measures only what it builds, and a route builds the blocks at its ends."""
    a = area or {}
    size = (((a.get("guard") or {}).get("size")) or {}).get("estimateBytes")
    dense = ((a.get("partitions") or {}).get("measure") or {}).get("densest") or {}
    if a.get("status") != "ready" or (dense.get("x"), dense.get("y")) != AREA_ROUTES_DENSEST or not size or not dense.get("estimateBytes"):
        return None
    return (size, dense["estimateBytes"]) if dense["estimateBytes"] < size else None


def _area_routes_state(srv, aid, wait_s=0):
    """The area's state in `GET /route/status`; with [wait_s], once its build is over (T578b: no route waits for it)."""
    end = time.time() + wait_s
    while True:
        _, st = srv.call("GET", "/route/status")
        a = next((x for x in area_route_ends(st)[1] if x.get("area") == aid), None)
        if (a or {}).get("status") in ("ready", "refused", "error", "cancelled") or time.time() >= end:
            return a
        time.sleep(1)


def line_shown(readings):
    """T614, pure (test_android_ui.py): whether every part of a text in a scrolling card was on the screen, from `readings` of it:
    {"scroll": the card's scroll, "bounds": the text's as clipped (`GET /semantics`), "size": its own, all px}. A part is
    where it lies in the unscrolled card; a text cut at the side is never whole."""
    parts, height = [], 0
    for r in readings:
        (x0, y0, x1, y1), (w, h) = r["bounds"], r["size"]
        if h > 0 and y1 > y0 and x1 - x0 >= w - 1:
            parts.append((r["scroll"] + y0, r["scroll"] + y1))
            height = max(height, h)
    if not parts:
        return False
    parts.sort()
    first, end = parts[0]
    for a, b in parts:
        if a > end + 1:
            return False
        end = max(end, b)
    return end - first >= height - 1


def _card_line_at_font2(dev, args, srv, line, button, shot):
    """T614: the route card's `line` and `button` at font scale 2.0: the card scrolled from where it stands to its end by
    short swipes, a frame at each stop (`<shot>`, `<shot>-2`, ...). Puts the font scale back."""
    font = dev.shell("settings", "get", "system", "font_scale", check_ok=False).strip()
    seen, fixed, out = {line: [], button: []}, [], {"frames": []}
    try:
        dev.shell("settings", "put", "system", "font_scale", "2.0")
        time.sleep(4)
        for i in range(12):
            card = _rs_layout(srv)
            scroll, end = card.get("routeCardScrollPx") or 0, card.get("routeCardScrollMaxPx") or 0
            _, sem = srv.call("GET", "/semantics?tree=merged")
            out["fontScale"] = (sem or {}).get("fontScale")
            for w in (sem or {}).get("windows") or []:
                for n in w.get("merged") or []:
                    if n.get("text") in seen:
                        seen[n["text"]].append({"scroll": scroll, "bounds": n["boundsPx"], "size": n["sizePx"]})
            fixed.append(line_shown(seen[button][-1:]))  # the actions stay in view, or scroll with the rest: whole at one stop
            out["frames"].append(dev.screencap(shot + (f"-{i + 1}" if i else ""))[0])
            out["scroll"] = [scroll, end]
            box = (card.get("routeCard") or {}).get("bodyPx")
            if scroll >= end or not box:
                break
            x, mid, d = box[2] - 6, (box[1] + box[3]) // 2, (box[3] - box[1]) // 4  # at the thumb's edge, half the body a swipe
            dev.shell("input", "swipe", str(x), str(mid + d), str(x), str(mid - d), "800")
            time.sleep(1.5)
    finally:
        dev.shell(debug.screen_restore_command(args.serial, "font_scale", font), check_ok=False)
        time.sleep(4)
    out.update(line=seen[line], lineWhole=line_shown(seen[line]), buttonWhole=any(fixed))
    out["ok"] = out.get("fontScale") == 2.0 and out["lineWhole"] and out["buttonWhole"]
    return out


def area_routes_step(dev, args):
    """T432 (ADR 0073, layer A): routes in an area kept as tiles with no pack (the Rainier pack off, the area seeded from its
    tiles at full detail with its elevation). Paradise to Longmire by car and on foot and the edge pair route on the area's
    own graph (`GET /route/status` `areaRouting.last.ends` layer `area`; the area's `buildMs`, `peakHeapBytes`, `tiles`,
    `nodes`; T472: `build` `partitioned`, read on demand, `partitions`, `peakPartitionBytes`); T472: with `POST
    /route/guard?maxBytes=` one byte under one pass's estimate (`guard.size.estimateBytes`) the graph is still built, by
    partitions (the densest partition's estimate, `peakPartitionBytes`, is admitted) and the drive routes on it in full detail
    (layer `area`); one byte under the densest partition's estimate the drive routes on end discs (layer `disc` with their
    `radiusM`); at AREA_ROUTES_APART_CAP the discs do not join: a drive is joined across B and, with no roads row, says LONG_MISSING with the Get (T448); a hike says that
    the routes are being built, then AREA_NEEDS_MEMORY with its way out (reason `area-not-built`, `ended` `refused`) and the button
    AREA_PLAN_AS_DRIVE, both whole at font scale 2.0 too (T614); with a 1 MB cap the card says DISC_TOO_DENSE. Frames: each route's card
    (`area-routes-drive`, `-hike`, `-edge`, `-partitioned`, `-disc`, `-apart`, `-apart-hike`, `-apart-hike-font2`, `-dense`) and the area's row in Offline maps (`area-routes-row`)."""
    def body(fx):
        srv, area = fx["srv"], fx["area"]
        out = {"pack": fx["pack"], "seeded": {k: area.get(k) for k in ("id", "copied", "outsidePack", "bytes", "ms", "network")}}
        errors = []
        srv.call("POST", "/route/guard?clear=1")
        srv.call("POST", "/route/areas/reset?files=1")  # a build measured now, not a file kept from an earlier run
        routes = []
        for (mode, a, b), shot in zip(AREA_ROUTES_PAIRS, ("drive", "hike", "edge")):
            t0 = time.time()
            code, r = srv.call("POST", f"/route?from={a[0]},{a[1]}&to={b[0]},{b[1]}&mode={mode}", timeout=300)
            ms = round((time.time() - t0) * 1000)
            _, st = srv.call("GET", "/route/status")
            ends, areas = area_route_ends(st)
            rt = (r or {}).get("route") or {}
            row = {"mode": mode, "from": a, "to": b, "code": code, "ms": ms, "planMs": (r or {}).get("planMs"),
                   "distanceM": rt.get("distanceM"), "timeS": rt.get("timeS"), "ends": ends,
                   "error": (r or {}).get("error"), "message": (r or {}).get("message")}
            time.sleep(1.5)
            row["png"] = dev.screencap(f"area-routes-{shot}")[0]
            routes.append(row)
            if code != 200 or [e[0] for e in ends] != ["area", "area"]:
                errors.append(f"{shot}: {row}")
            out["area"] = next(({k: x.get(k) for k in ("status", "tiles", "nodes", "edges", "buildMs", "loadMs", "scanMs", "peakHeapBytes", "heapStartBytes", "guard", "routes",
                                                    "build", "partitions", "peakPartitionBytes", "readsOnDemand")}
                                for x in areas if x.get("area") == area.get("id")), None)
        out["routes"] = routes
        srv.call("POST", "/route/clear")
        mode, a, b = AREA_ROUTES_PAIRS[0]
        # T472: one pass's estimate refused (a cap one byte under it): the area is built by partitions and still routes on A.
        # T578d: the caps come from a build that measured that block: a route aside builds its own block, the area the others.
        srv.call("POST", "/route/areas/reset?files=1")
        (a0, b0) = AREA_ROUTES_ASIDE
        srv.call("POST", f"/route?from={a0[0]},{a0[1]}&to={b0[0]},{b0[1]}&mode=drive", timeout=300)
        whole = _area_routes_state(srv, area.get("id"), 60)
        est, part_est = area_routes_caps(whole) or (None, None)
        out["caps"] = {"onePassBytes": est, "densestBytes": part_est, "status": (whole or {}).get("status"), "partitions": (whole or {}).get("partitions")}
        srv.call("POST", "/route/clear")
        if (out.get("area") or {}).get("build") != "partitioned" or not (out.get("area") or {}).get("readsOnDemand"):
            errors.append(f"the area's graph is not built by partitions and read on demand: {out.get('area')}")
        if est and part_est and part_est < est:
            srv.call("POST", f"/route/guard?maxBytes={est - 1}")
            srv.call("POST", "/route/areas/reset?files=1")
            code, r = srv.call("POST", f"/route?from={a[0]},{a[1]}&to={b[0]},{b[1]}&mode={mode}", timeout=300)
            _, st = srv.call("GET", "/route/status")
            ends, areas = area_route_ends(st)
            rt = (r or {}).get("route") or {}
            ax = next((x for x in areas if x.get("area") == area.get("id")), {}) or {}
            out["partitioned"] = {"capBytes": est - 1, "code": code, "distanceM": rt.get("distanceM"), "timeS": rt.get("timeS"), "ends": ends,
                                  "areaStatus": ax.get("status"), "build": ax.get("build"), "partitions": ax.get("partitions"),
                                  "peakPartitionBytes": ax.get("peakPartitionBytes"), "peakHeapBytes": ax.get("peakHeapBytes"), "buildMs": ax.get("buildMs"),
                                  "error": (r or {}).get("error"), "message": (r or {}).get("message")}
            time.sleep(1.5)
            out["partitioned"]["png"] = dev.screencap("area-routes-partitioned")[0]
            if code != 200 or [e[0] for e in ends] != ["area", "area"] or ax.get("build") != "partitioned":
                errors.append(f"one pass refused, the build by partitions: {out['partitioned']}")
            srv.call("POST", "/route/clear")
        else:
            errors.append(f"no one-pass estimate over the densest partition's: {est}, {part_est}")
        # The forced disc: a cap one byte under the densest partition's estimate refuses the graph; the discs are smaller and fit.
        est = part_est
        if not est:
            errors.append(f"no estimate for the area graph: {out.get('area')}")
        else:
            srv.call("POST", f"/route/guard?maxBytes={est - 1}")
            srv.call("POST", "/route/areas/reset?files=1")
            code, r = srv.call("POST", f"/route?from={a[0]},{a[1]}&to={b[0]},{b[1]}&mode={mode}", timeout=300)
            _, st = srv.call("GET", "/route/status")
            ends, areas = area_route_ends(st)
            ar = (st or {}).get("areaRouting") or {}
            rt = (r or {}).get("route") or {}
            discs = ar.get("discs") or []
            out["disc"] = {"capBytes": est - 1, "code": code, "distanceM": rt.get("distanceM"), "timeS": rt.get("timeS"), "ends": ends,
                           "areaStatus": next((x.get("status") for x in areas if x.get("area") == area.get("id")), None),
                           "discs": [{k: d.get(k) for k in ("tiles", "nodes", "bytes", "buildMs", "peakHeapBytes", "radiiM")} for d in discs],
                           "steps": [[(t.get("radiusM"), t.get("tiles"), t.get("estimateBytes"), t.get("fits"), t.get("major")) for t in p.get("steps") or []]
                                     for d in discs for p in d.get("plans") or []],
                           "error": (r or {}).get("error"), "message": (r or {}).get("message")}
            time.sleep(1.5)
            out["disc"]["png"] = dev.screencap("area-routes-disc")[0]
            if code != 200 or not ends or any(e[0] != "disc" or not e[1] for e in ends):
                errors.append(f"the forced disc route: {out['disc']}")
        # The discs apart (the verifier's FIX): a cap that leaves each end a small disc (1.25 km at 77 MB here, about 6 km
        # apart). T448 (ADR 0073): a drive between them is joined across the major roads, and with no roads row held the card
        # says so and offers the Get (LONG_MISSING with LONG_OFFER on the card; `longRoutes.last` joined, `roads_missing`); a hike between
        # the same discs is never joined and ends with the build that was refused (AREA_NEEDS_MEMORY).
        srv.call("POST", "/route/clear")
        srv.call("POST", f"/route/guard?maxBytes={AREA_ROUTES_APART_CAP}")
        srv.call("POST", "/route/areas/reset?files=1")
        code, r = srv.call("POST", f"/route?from={a[0]},{a[1]}&to={b[0]},{b[1]}&mode={mode}", timeout=300)
        _, st = srv.call("GET", "/route/status")
        ends, _ = area_route_ends(st)
        n, nodes = dev.wait_for("^" + re.escape(LONG_MISSING) + "$", 15)
        lr = (st or {}).get("longRoutes") or {}
        out["apart"] = {"capBytes": AREA_ROUTES_APART_CAP, "code": code, "error": (r or {}).get("error"), "reason": (r or {}).get("reason"),
                        "message": (r or {}).get("message"), "ends": ends, "how": (lr.get("last") or {}).get("how"), "result": (lr.get("last") or {}).get("result"),
                        "offer": (dev.find(LONG_OFFER, nodes) or {}).get("text"), "png": dev.screencap("area-routes-apart")[0]}
        if (r or {}).get("error") != "roads_missing" or (r or {}).get("message") != LONG_MISSING or not n or out["apart"]["how"] not in ("joined", "joined-after-local")                 or out["apart"]["result"] != "roads_missing" or not out["apart"]["offer"]:
            errors.append(f"the discs apart (a drive, joined): {out['apart']}")
        hike = next(x for x in AREA_ROUTES_PAIRS if x[0] == "hike")
        srv.call("POST", "/route/clear")
        srv.call("POST", "/route/areas/reset?files=1")
        code, r = srv.call("POST", f"/route?from={hike[1][0]},{hike[1][1]}&to={hike[2][0]},{hike[2][1]}&mode=hike", timeout=300)
        _, st = srv.call("GET", "/route/status")
        # The answer comes while the area's build goes on, and says so; once that is refused the card says why, and the route is not
        # planned again (GraphBuildsTest: "said, not planned").
        n, nodes = dev.wait_for("^" + re.escape(AREA_NEEDS_MEMORY) + "$", 60)
        first = {"reason": (r or {}).get("reason"), "message": (r or {}).get("message")}
        _, st = srv.call("GET", "/route/status")
        did = (((st or {}).get("areaRouting") or {}).get("replan") or {}).get("card") or {}
        _, now = srv.call("GET", "/route")
        r = (now or {}).get("failure") or {}
        out["apartHike"] = {"code": code, "first": first, "reason": (r or {}).get("reason"), "message": (r or {}).get("message"),
                            "ended": r.get("ended"), "build": did.get("end"), "did": did.get("did"), "shown": bool(n),
                            "button": bool(dev.find("^" + AREA_PLAN_AS_DRIVE + "$", nodes)),
                            "actions": [x.get("id") for x in ((now or {}).get("card") or {}).get("actions") or []],
                            "png": dev.screencap("area-routes-apart-hike")[0]}
        if code != 422 or first["reason"] != "area-building" or (r or {}).get("reason") != "area-not-built" or (r or {}).get("message") != AREA_NEEDS_MEMORY or not n or (did.get("end"), did.get("did")) != ("refused", "said"):
            errors.append(f"the discs apart (a hike): {out['apartHike']}")
        if r.get("ended") != "refused" or not out["apartHike"]["button"] or "planAsDrive" not in out["apartHike"]["actions"]:  # T614
            errors.append(f"the refused hike offers no drive: {out['apartHike']}")
        big = out["apartHike"]["font2"] = _card_line_at_font2(dev, args, srv, AREA_NEEDS_MEMORY, AREA_PLAN_AS_DRIVE, "area-routes-apart-hike-font2")
        if not big["ok"]:
            errors.append(f"the refused hike's card at font scale 2.0: {big}")
        srv.call("POST", "/route/clear")
        srv.call("POST", "/route/guard?maxBytes=1048576")
        srv.call("POST", "/route/areas/reset?files=1")
        code, r = srv.call("POST", f"/route?from={a[0]},{a[1]}&to={b[0]},{b[1]}&mode={mode}", timeout=300)
        n, nodes = dev.wait_for("^" + re.escape(DISC_TOO_DENSE) + "$", 15)
        out["dense"] = {"code": code, "error": (r or {}).get("error"), "message": (r or {}).get("message"), "reason": (r or {}).get("reason"),
                        "card": next((t for t in dev.texts(nodes) if t.startswith("This end")), None), "png": dev.screencap("area-routes-dense")[0]}
        if (r or {}).get("message") != DISC_TOO_DENSE or not n:
            errors.append(f"the refusal at a 1 MB cap: {out['dense']}")
        srv.call("POST", "/route/clear")
        srv.call("POST", "/route/guard?clear=1")
        srv.call("POST", "/route/areas/reset")
        srv.call("POST", f"/areas/ui?open=1&detail=area:{area.get('id')}")
        n, nodes = dev.wait_for(SEARCH_TILES_LINE, 15)
        out["row"] = [t for t in dev.texts(nodes) if AREA_ROUTES_NAME in t or "routing" in t.lower() or "search" in t.lower()][:8]
        out["rowPng"] = dev.screencap("area-routes-row")[0]
        if not n:
            errors.append("the area's row does not read 'With routing and place search'")
        srv.call("POST", "/areas/ui?open=0")
        return {"ok": not errors, **out, "png": routes[0].get("png") if routes else None, **({"error": "; ".join(errors)} if errors else {})}

    q = "&ring=" + urllib.parse.quote(AREA_ROUTES_RING, safe="") + "&detail=full&dem=1&name=" + urllib.parse.quote(AREA_ROUTES_NAME)
    return tile_area_fixture(dev, args, body, seed_query=q)
# end T432



# T380
# --- features: the kept folder, through the system's folder picker by taps ------------------------------------------
# Keep a folder on Tracks and routes opens the system's folder picker (DocumentsUI): the step picks a folder of its own
# under Documents by taps (the roots drawer, the phone's storage, Documents, the folder, Use this folder, Allow), confirms
# the count, then lists the folder with `adb shell ls` after each change: the first write, a recording replayed at
# Paradise, a rename, a delete (a file the app did not write stays), a restart and a second recording; then the folder is
# removed to bring up the lost-folder line, made again and picked again (what waited is written), and Stop keeping leaves
# the files. Frames: the row, the confirm, the kept line, the lost line.
KEPT_DIR = "DystopoKept"
KEPT_PATH = f"/sdcard/Documents/{KEPT_DIR}"
KEPT_NAME = re.compile(r"^\d{4}-\d\d-\d\d \d{4} .+\.gpx$")  # tracks/KeptFolder.kt keptFileName: date first
KEPT_FOREIGN = "notes.txt"
KEPT_ROUTES = "routes"  # tracks/KeptFolder.kt ROUTES_DIR


def kept_listing(dev, sub=""):
    """The kept folder's files (`adb shell ls`), or its routes folder's."""
    out = dev.shell("ls", "-1", KEPT_PATH + (f"/{sub}" if sub else ""), check_ok=False)
    return sorted(t.strip() for t in out.splitlines() if t.strip() and "No such file" not in t)


def kept_wait(dev, pred, timeout=25):
    """The listing once [pred] holds of it (a pass waits 1.5 s for the change to settle), or the last one read."""
    deadline = time.time() + timeout
    while True:
        files = kept_listing(dev)
        if pred(files) or time.time() > deadline:
            return files
        time.sleep(1.5)


def pick_tree(dev, folders):
    """T380: drives the system's folder picker to /sdcard/<folders...> and grants it: the roots drawer, the phone's own
    storage (named after the model), each folder by name, Use this folder, then Allow. Returns the taps made."""
    taps = []
    deadline = time.time() + 20
    nodes = []
    while True:
        nodes = dev.nodes()
        if any("documentsui" in (n.get("pkg") or "") for n in nodes):
            break
        if time.time() > deadline:
            raise RuntimeError(f"no folder picker (texts: {dev.texts(nodes)[:20]})")
        time.sleep(1)
    time.sleep(1)
    nodes = dev.nodes()
    # The picker opens where it was last (the folder itself, from a second pick) or at the storage's top.
    if dev.find("^Files in " + re.escape(folders[-1]) + "$", nodes):
        taps.append(f"(opened in {folders[-1]})")
        folders = []
    elif not dev.find("^" + re.escape(folders[0]) + "$", nodes):
        model = dev.shell("getprop", "ro.product.model").strip()
        roots = dev.find("^Show roots$", nodes)
        if not roots:
            raise RuntimeError(f"no '{folders[0]}' and no roots drawer in the picker (texts: {dev.texts(nodes)[:25]})")
        dev.tap(roots)
        taps.append("Show roots")
        n, nodes = dev.wait_for("^" + re.escape(model) + "$", 10)
        if not n:
            raise RuntimeError(f"no '{model}' among the picker's roots (texts: {dev.texts(nodes)[:25]})")
        dev.tap(n)
        taps.append(model)
    for f in folders:
        n, nodes = dev.wait_for("^" + re.escape(f) + "$", 10)
        if not n:
            raise RuntimeError(f"no folder '{f}' in the picker (texts: {dev.texts(nodes)[:25]})")
        dev.tap(n)
        taps.append(f)
        time.sleep(1)
    n = None
    for _ in range(3):  # a tap while the list still loads is lost: tap again until Allow asks
        use, nodes = dev.wait_for("(?i)^use this folder$", 10)
        if not use:
            raise RuntimeError(f"no 'Use this folder' (texts: {dev.texts(nodes)[:25]})")
        time.sleep(1)
        dev.tap(use)
        taps.append("Use this folder")
        n, nodes = dev.wait_for("(?i)^allow$", 6)
        if n:
            break
    if not n:
        raise RuntimeError(f"no Allow after Use this folder (texts: {dev.texts(nodes)[:25]})")
    dev.tap(n)
    taps.append("Allow")
    return taps


def kept_row_menu(dev, name, action):
    """A track row's dots on Tracks and routes, then [action] ("Rename" or "Delete")."""
    nodes = tracks_list(dev)
    dots = dev.find("^More actions for " + re.escape(name) + "$", nodes)
    if not dots:
        raise RuntimeError(f"no row '{name}' (texts: {dev.texts(nodes)[:25]})")
    dev.tap(dots)
    dev.tap_text("^" + action + "$", timeout=5)


def kept_rename(dev, name, new_name):
    """A row's Rename: the name field tapped (it opens unfocused) and cleared, [new_name] typed, Save."""
    kept_row_menu(dev, name, "Rename")
    field, nodes = None, []
    for _ in range(5):
        nodes = dev.nodes()
        field = next((n for n in nodes if n["cls"].endswith("EditText") and n["bounds"] and n["text"] == name), None)  # not the map's search box under the screen
        if field:
            break
        time.sleep(1)
    if not field:
        raise RuntimeError(f"no name field after Rename (texts: {dev.texts(nodes)[:25]})")
    dev.tap(field)
    dev.shell("input", "keyevent", "KEYCODE_MOVE_END")
    for _ in range(2):
        dev.shell("input", "keyevent", *(["KEYCODE_DEL"] * 40))
    type_text(dev, new_name.replace(" ", "%s"))  # input text: %s is a space
    hide_keyboard(dev)
    dev.tap_text("^Save$", timeout=5)


def newest_track_name(dev):
    rows = track_rows(dev)
    return rows[0][0] if rows else None


def kept_folder_step(dev):
    out = {"listings": {}}
    errors = []
    dev.shell(f"rm -rf {KEPT_PATH} && mkdir -p {KEPT_PATH} && echo foreign > {KEPT_PATH}/{KEPT_FOREIGN}", check_ok=False)

    def ls(label):
        files = kept_listing(dev)
        out["listings"][label] = {"files": files, KEPT_ROUTES: kept_listing(dev, KEPT_ROUTES)}
        return files

    # 1. Keep a folder, the picker, the confirm with its count.
    nodes = tracks_list(dev)
    for _ in range(2):  # a settings sheet left over the screen (seen on a run of this step alone) takes the tap
        if not dev.find("^‹ Settings$", nodes):
            break
        close_sheet(dev)
        nodes = tracks_list(dev)
    keep = dev.find("^Keep a folder$", nodes)
    out["rowPng"] = dev.screencap("kept-folder-row")[0]
    if not keep:
        return fail("no Keep a folder row on Tracks and routes", texts=dev.texts(nodes)[:25])
    dev.tap(keep)
    out["pickerTaps"] = pick_tree(dev, ["Documents", KEPT_DIR])
    n, nodes = dev.wait_for("^Keep this folder$", 15)
    if not n:
        return fail("no confirm after the picker", texts=dev.texts(nodes)[:25], **out)
    texts = dev.texts(nodes)
    out["count"] = next((t for t in texts if re.search(r"will be written to|^Nothing to write", t)), None)
    out["setup"] = next((t for t in texts if t.startswith("Every track and route on this phone")), None)
    out["confirmPng"] = dev.screencap("kept-folder-confirm")[0]
    m = re.match(r"^(?:(\d+) tracks?)?(?: and )?(?:(\d+) routes?)? will be written", out["count"] or "")
    want_t, want_r = (int(m.group(1) or 0), int(m.group(2) or 0)) if m else (0, 0)
    dev.tap(n)
    files = kept_wait(dev, lambda f: len([x for x in f if KEPT_NAME.match(x)]) >= want_t and len(kept_listing(dev, KEPT_ROUTES)) >= want_r)
    files = ls("first")
    kept_line, _ = dev.wait_for("^Kept in " + KEPT_DIR, 10)
    out["keptLine"] = kept_line and kept_line["text"]
    out["keptPng"] = dev.screencap("kept-folder-kept")[0]
    gpx = [x for x in files if KEPT_NAME.match(x)]
    routes = out["listings"]["first"][KEPT_ROUTES]
    if len(gpx) != want_t:
        errors.append(f"first write: {len(gpx)} track files for {want_t} tracks")
    if len([x for x in routes if KEPT_NAME.match(x)]) != want_r:
        errors.append(f"first write: {routes} in routes for {want_r} routes")
    if KEPT_FOREIGN not in files:
        errors.append("the foreign file went at the first write")

    # 2. A recording replayed at Paradise is written when it ends.
    before = set(files)
    record_track(dev, walk(*PARADISE, 46.7890, -121.7340, 10))
    kept_wait(dev, lambda f: len(set(f) - before) == 1)
    files = ls("recorded")
    new = sorted(set(files) - before)
    out["recordedFile"] = new[0] if new else None
    if len(new) != 1 or not KEPT_NAME.match(new[0]):
        errors.append(f"after a recording: new files {new}")
    name = newest_track_name(dev)
    out["recordedTrack"] = name

    # 3. A rename moves the file: the old name gone, one new file, nothing doubled.
    if name and len(new) == 1:
        kept_rename(dev, name, "Kept walk")
        kept_wait(dev, lambda f: any(x.endswith(" Kept walk.gpx") for x in f))
        files = ls("renamed")
        renamed = [x for x in files if x.endswith(" Kept walk.gpx")]
        out["renamedFile"] = renamed[0] if renamed else None
        if len(renamed) != 1 or new[0] in files or len(files) != len(before) + 1:
            errors.append(f"after a rename: {files}")

        # 4. A delete removes the file the app wrote; the foreign file stays.
        kept_row_menu(dev, "Kept walk", "Delete")
        dev.tap_text("^Delete$", timeout=5)
        kept_wait(dev, lambda f: not any(x.endswith(" Kept walk.gpx") for x in f))
        files = ls("deleted")
        if any(x.endswith(" Kept walk.gpx") for x in files) or KEPT_FOREIGN not in files or set(files) != before:
            errors.append(f"after a delete: {files}")

    # 5. A restart, then a second recording is still written.
    close_tracks(dev)
    dev.shell("am", "force-stop", PACKAGE)
    time.sleep(2)
    open_map(dev, *PARADISE, 13, cold=True)
    map_settled(dev, "kept-restarted")
    before = set(kept_listing(dev))
    record_track(dev, walk(46.7880, -121.7280, 46.7872, -121.7290, 10))
    kept_wait(dev, lambda f: len(set(f) - before) == 1)
    files = ls("restarted-recorded")
    new = sorted(set(files) - before)
    if len(new) != 1:
        errors.append(f"after a restart and a recording: new files {new}")
    second = newest_track_name(dev)

    # 6. The folder removed: a change brings the lost line; picked again, what waited is written.
    dev.shell(f"rm -rf {KEPT_PATH}", check_ok=False)
    if second:
        kept_rename(dev, second, "Kept again")
    lost, nodes = dev.wait_for("can't be reached", 20)
    out["lostLine"] = lost and lost["text"]
    out["lostPng"] = dev.screencap("kept-folder-lost")[0]
    if not lost:
        errors.append("no lost-folder line after the folder went")
    else:
        dev.shell(f"mkdir -p {KEPT_PATH}", check_ok=False)
        dev.tap_text("^Pick it again$", timeout=5)
        out["pickerTapsAgain"] = pick_tree(dev, ["Documents", KEPT_DIR])
        n, nodes = dev.wait_for("^Keep this folder$", 15)
        out["countAgain"] = next((t for t in dev.texts(nodes) if "will be written to" in t or t.startswith("Nothing waits")), None)
        if n:
            dev.tap(n)
        kept_wait(dev, lambda f: any(x.endswith(" Kept again.gpx") for x in f))
        files = ls("picked-again")
        if not any(x.endswith(" Kept again.gpx") for x in files):
            errors.append(f"after picking the folder again: {files}")

    # 7. Stop keeping: the line, the files left.
    nodes = tracks_list(dev)
    stop = dev.find("^Stop keeping$", nodes)
    if stop:
        kept_now = kept_listing(dev)
        dev.tap(stop)
        n, _ = dev.wait_for("^Stopped keeping " + KEPT_DIR, 10)
        out["stopLine"] = n and n["text"]
        if not n or kept_listing(dev) != kept_now:
            errors.append("Stop keeping: no line, or the files changed")
    else:
        errors.append("no Stop keeping")
    close_tracks(dev)
    return {"ok": not errors, **out, "png": out.get("confirmPng"), **({"error": "; ".join(errors)} if errors else {})}
# end T380


# T378
# --- features-sky: peak names inside an area kept as tiles (T378), on the wave's fixture (T377's) -----------------------
# The sky views read an area's cached vector tiles for peak names (HorizonData.inDoorOrder), so with the Rainier pack off and
# the area at Paradise kept as tiles, the Horizon view, the Panorama and the List name the peaks of the area's tiles, and
# the names line says the area's name. Like search-tiles, the step drives the debug build beside the release one.
PEAKS_TILES_LINE = r"Names from the downloaded area Paradise tiles( and the map viewed earlier)?\."  # HorizonData.namesFrom on the area's row name (T396: its kind)


def _peaks_of(answer):
    """The peaks summary of a `GET /horizon` answer: the maps and their kinds, the names, the counts and the read's cost."""
    p = (answer or {}).get("peaks") or {}
    return {"reason": p.get("reason"), "maps": p.get("maps"), "sources": p.get("sources"), "candidates": p.get("candidates"),
            "names": [x.get("name") for x in p.get("peaks") or []], "tested": p.get("tested"), "tilesRead": p.get("tilesRead"),
            "areaTilesRead": p.get("areaTilesRead"), "ms": p.get("ms")}


def _open_sky_at(srv, lat, lon, wait_ms=120000):
    """The Horizon view opened at a point as "Sky from here" does, its peaks waited for; `GET /horizon`'s answer."""
    srv.call("POST", "/horizon/ui?open=0")
    srv.call("POST", f"/horizon/ui?open=1&lat={lat}&lon={lon}&radius=1&wait={wait_ms}", timeout=wait_ms // 1000 + 60)
    _, h = srv.call("GET", f"/horizon?wait={wait_ms}", timeout=wait_ms // 1000 + 60)
    return h


PEAKS_TILES_RANGE_KM = 10  # T454b: the View range peaks-tiles pins (Viewshed.RANGES_KM), inside the seeded z8 to z10 tiles


def peaks_tiles_step(dev, args):
    """T378: peak names inside an area kept as tiles. On the fixture (the Rainier pack off, the area at Paradise kept as
    tiles): `GET /horizon` at Paradise names peaks from the area (`maps` the area's name first, then optionally the map
    cache "viewed earlier" (T425), `sources` kind `area` and optionally `cache`), the
    Horizon view's names line reads "Names from the downloaded area Paradise tiles[ and the map viewed earlier]." (`peaks-tiles-horizon`), the Panorama's
    route names the area as its peaks' map (`peaks-tiles-panorama`) and the List names the same peaks
    (`peaks-tiles-list`); then the pack on beside the area: each peak named once, the pack's own count reported. The pack
    is on again after it (the fixture). The area is seeded with its elevation too (`dem=1`) and the reads run in airplane
    mode, so the terrain and the names come from the phone whatever the sweep's server mode; the step first asserts a
    terrain horizon read from the area (`terrainPackOff`). T454b: the View range is pinned to PEAKS_TILES_RANGE_KM for the
    step and put back after (`viewRange`: was, pinned, restored)."""
    lat, lon = SEARCH_TILES_AT

    def body(fx):
        srv = fx["srv"]
        errors = []
        # The terrain from the phone too, never the network (the sweep's live server, direct sources or none, or no network at
        # all): the same area seeded again with the pack's elevation tiles (`dem=1`; same ring, detail and name, so the same id).
        code, area = srv.call("POST", f"/areas/fixture/tiles?pack={urllib.parse.quote(fx['pack'])}&dem=1")
        if code != 200 or not (area or {}).get("demCopied"):
            return fail(f"POST /areas/fixture/tiles?dem=1: {code} {area}")
        fx["area"] = area
        out = {"pack": fx["pack"], "seeded": {k: area.get(k) for k in ("id", "zooms", "copied", "demCopied", "bytes", "network")}}
        # Who holds the elevation at the point (`GET /holdings`' lookup: the elevation tile one zoom under z, so z=12 asks the
        # area's deepest, z13) and what the network could add now, for a reader of a failure.
        _, hd = srv.call("GET", f"/holdings?lat={lat}&lon={lon}&z=12")
        dem = (hd or {}).get("dem") or {}
        out["demHere"] = {"tile": dem.get("tile"), "serves": dem.get("serves"), "members": [m.get("name") for m in dem.get("members") or []],
                          "network": dem.get("network")}
        # The reads below run with no network at all (airplane mode, as the flights steps set it; off again after): the area's
        # own tiles must give the terrain and the names whatever the sweep's server mode.
        _, before = srv.call("GET", "/horizon")
        peaks_was = ((before or {}).get("layers") or {}).get("peaks")
        if peaks_was is not True:
            srv.call("POST", "/horizon?peaks=1")
        # T454b: the View range pinned for the step and put back after, as peaks-online pins its own: at the default 30 km the
        # coarse z10 window reaches past the seeded tiles (finding 2026-12-05-peaks-tiles-window-reaches-past-its-seeded-tiles:
        # 11103 cells missing). 10 km, the View range's nearest choice under 20 (Viewshed.RANGES_KM: 10, 30, 100), keeps it inside.
        _, st0 = srv.call("GET", "/settings")
        out["viewRange"] = {"was": (st0 or {}).get("viewRange"), "pinned": PEAKS_TILES_RANGE_KM}
        code_r, _ = srv.call("POST", f"/settings?viewRange={PEAKS_TILES_RANGE_KM}")
        if code_r != 200:
            errors.append(f"POST /settings?viewRange={PEAKS_TILES_RANGE_KM}: {code_r}")
        try:
            airplane(dev, True)
            # T391: waited for, not slept: the app's one network rule (`GET /online` `chip.network`) reads no network.
            t_net = time.time()
            while True:
                _, o = srv.call("GET", "/online")
                if ((o or {}).get("chip") or {}).get("network") is False or time.time() - t_net > 20:
                    break
                time.sleep(0.5)
            out["networkOff"] = {"read": ((o or {}).get("chip") or {}).get("network") is False, "afterS": round(time.time() - t_net, 1)}

            def fetcher():
                _, o = srv.call("GET", "/online")
                f = (o or {}).get("fetcher") or {}
                d = (o or {}).get("direct") or {}
                return {**{k: f.get(k) for k in ("state", "requests", "cacheHits", "fetches", "notFound", "errors", "probeFailures")},
                        "recentErrors": f.get("recentErrors"),
                        "isDirect": d.get("direct") is True, "directRequests": d.get("requests"), "directOfflineFailures": d.get("offlineFailures")}
            f0 = fetcher()
            h = _open_sky_at(srv, lat, lon)
            f1 = fetcher()
            # What the peaks need first: a complete terrain horizon at the point, read with no network (airplane mode on and the
            # online fetcher's network counters unchanged across the read: every tile it gave came from the phone's cache), where
            # the lookup names the area as the holder of the elevation and the fixture copied the area's elevation tiles. Which
            # reader handed the area's cached tiles to the sweep (the area's own source, or the online source reading the same
            # cache keys, ahead of it by depth while the fetcher reads online: ADR 0066) is reported, not asserted.
            hz = (h or {}).get("horizon") or {}
            terrain = hz.get("terrain") or {}
            net = {k: (f1.get(k) or 0) - (f0.get(k) or 0) for k in ("requests", "cacheHits", "fetches", "notFound", "errors", "probeFailures", "directRequests", "directOfflineFailures")}
            # T391: the probe loop asks the (unreachable) server every few seconds whatever the read does; its own failures
            # (`probeFailures`, counted in `errors` too) are not the read's. A `/version` check or a fetch the read made is.
            net["readErrors"] = net["errors"] - net["probeFailures"]
            out["terrainPackOff"] = {"horizonReason": (h or {}).get("horizonReason"), "source": hz.get("source"),
                                     "maps": terrain.get("maps"), "online": terrain.get("online"), "complete": terrain.get("complete"),
                                     "cells": terrain.get("cells"), "fetcherBefore": f0.get("state"), "fetcherAfter": f1.get("state"),
                                     "fetcherDelta": net, "recentErrors": [e for e in (f1.get("recentErrors") or []) if e not in (f0.get("recentErrors") or [])],
                                     "read": {k: v for k, v in terrain.items() if k not in ("text",)}}
            if not hz:
                errors.append(f"with the pack off and no network, no terrain horizon at Paradise: {out['terrainPackOff']}; {out['demHere']}")
                return {"ok": False, **out, "error": "; ".join(errors)}
            if terrain.get("complete") is not True:
                errors.append(f"with the pack off and no network, the terrain horizon is not complete: {out['terrainPackOff']}")
            # A request to the network: a server's fetch (with a server set a fetch is an HTTP request), any fetch error or miss,
            # or a direct source's HTTP range request or offline failure. With the direct sources a fetch renders a tile from
            # their range blocks kept on the phone, which needs no network, so it is reported, not counted.
            went = {k: net[k] for k in ("notFound", "readErrors", "directRequests", "directOfflineFailures") if net[k]}
            if not f0.get("isDirect") and net["fetches"]:
                went["fetches"] = net["fetches"]
            if went:
                errors.append(f"the terrain read went to the network (airplane mode on): {went} of {net}")
            if TILE_AREA_NAME not in out["demHere"]["members"]:
                errors.append(f"the lookup does not name the area as holding the elevation at Paradise: {out['demHere']}")
            off = _peaks_of(h)
            out["horizonPackOff"] = off
            kinds = {s.get("kind") for s in off.get("sources") or []}
            # T425: the map cache ("viewed earlier", kind "cache") may read beside the area, after it.
            offmaps = off.get("maps") or []
            if offmaps[:1] != [TILE_AREA_NAME] or "area" not in kinds or not kinds <= {"area", "cache"} or not off.get("names"):
                errors.append(f"with the pack off, GET /horizon names no peak from the area: {off}")
            # The Peaks section with its line is below the controls: scrolled to as a swipe would.
            n, nodes = dev.wait_for(PEAKS_TILES_LINE, 3)
            for _ in range(8):
                if n:
                    break
                _, hs = srv.call("GET", "/horizon")
                d = (hs or {}).get("drawn") or {}
                srv.call("POST", f"/horizon?scroll={min((d.get('scrollPx') or 0) + 600, d.get('scrollMaxPx') or 0)}")
                n, nodes = dev.wait_for(PEAKS_TILES_LINE, 3)
            out["horizonLine"] = next((t for t in dev.texts(nodes) if "Names from" in t), None)
            out["horizonPng"] = dev.screencap("peaks-tiles-horizon")[0]
            if not n:
                errors.append(f"the Horizon view does not read {PEAKS_TILES_LINE!r} (texts: {dev.texts(nodes)[:30]})")
            # The Panorama at the same place: its peaks read through the same read.
            srv.call("POST", "/horizon/switch?to=panorama")
            _, pano = srv.call("GET", "/panorama?wait=120000", timeout=200)
            work = ((pano or {}).get("work") or {}).get("peaks") or {}
            out["panorama"] = {"maps": work.get("maps"), "tiles": work.get("tiles"), "read": work.get("read"),
                               "candidates": work.get("candidates"), "ms": work.get("ms"), "peaksLine": (pano or {}).get("peaksLine"),
                               "names": [x.get("name") for x in pano_names(pano)]}
            if (work.get("maps") or [])[:1] != [TILE_AREA_NAME] or not work.get("read"):
                errors.append(f"the Panorama's peaks do not come from the area: {out['panorama']}")
            time.sleep(1.5)
            out["panoramaPng"] = dev.screencap("peaks-tiles-panorama")[0]
            # The List from the Panorama: the rows are the same read's peaks.
            srv.call("POST", "/skylist?open=1")
            _, sl = srv.call("GET", "/skylist?wait=60000", timeout=120)
            drawn = (sl or {}).get("drawn") or {}
            out["list"] = {"open": (sl or {}).get("open"), "peaksLine": drawn.get("peaksLine"), "peaks": drawn.get("peaks")}
            if not drawn.get("peaks"):
                errors.append(f"the List shows no peak row: {out['list']}")
            time.sleep(1.0)
            out["listPng"] = dev.screencap("peaks-tiles-list")[0]
            # The pack on beside the area: one read over both, each peak once, from the source the lookup ranks first.
            srv.call("POST", f"/areas/rows/off?id=pack:{urllib.parse.quote(fx['pack'])}&off=0")
            time.sleep(2)
            on = _peaks_of(_open_sky_at(srv, lat, lon))
            out["horizonPackOn"] = on
            dup = sorted({x for x in on.get("names") or [] if (on.get("names") or []).count(x) > 1})
            if dup:
                errors.append(f"with the pack and the area, peaks named twice: {dup}")
            if fx["pack"] not in (on.get("maps") or []):
                errors.append(f"with the pack on, its peaks are not read: {on}")
            # The pack's own count: the area removed, the pack alone 330 m north (a horizon of its own: a kept horizon keeps
            # its peaks; the fixture's delete then finds none).
            srv.call("DELETE", f"/areas/{area['id']}")
            time.sleep(1)
            alone = _peaks_of(_open_sky_at(srv, lat + 0.003, lon))
            out["horizonPackOnly"] = {k: alone.get(k) for k in ("maps", "candidates", "tested", "tilesRead", "ms")}
            out["counts"] = {"area": len(off.get("names") or []), "packAndArea": len(on.get("names") or []),
                             "packOnly": len(alone.get("names") or []),
                             "areaNamesInPackOnly": len(set(off.get("names") or []) & set(alone.get("names") or []))}
        finally:
            airplane(dev, False)
            srv.call("POST", "/horizon/ui?open=0")
            if peaks_was is False:
                srv.call("POST", "/horizon?peaks=0")
            vr = out["viewRange"]  # T454b: put back and read back
            if vr["was"] is not None:
                srv.call("POST", f"/settings?viewRange={vr['was']}")
            _, st1 = srv.call("GET", "/settings")
            vr["restored"] = (st1 or {}).get("viewRange")
            if vr["was"] is not None and vr["restored"] != vr["was"]:
                errors.append(f"the View range was not put back: {vr}")
        return {"ok": not errors, **out, "png": out.get("horizonPng"), **({"error": "; ".join(errors)} if errors else {})}

    return tile_area_fixture(dev, args, body)
# end T378


# T396
# --- features-sky: "What can I see from here" on a summit with no DEM pack (T396), on the wave's fixture (T377's) -------
# The viewshed reads its names where the Horizon view does (the packs and the areas kept as tiles, HorizonData.readPeaksAt),
# its elevation by the merged read with the online source (TerrainRead, as the Panorama), and a press on a named feature
# stands there under T397's summit rule. With the Rainier pack off: (1) an area around the summit kept as tiles with its
# elevation (`dem=1`, named as the finding's case B): the viewshed at Liberty Cap stands on it, lists peaks from the area
# (Columbia Crest among them) and its sheet says "downloaded area" (frame `viewshed-summit`); (2) no area and the direct
# sources: the viewshed answers from online elevation (its bytes and seconds reported) and (T403) reads the names online
# (frame `viewshed-online`). Like peaks-tiles, the step drives the debug build beside the release one.
VIEWSHED_AT = (46.86302, -121.77489)  # Liberty Cap's node on the Rainier pack (a public summit), where a press stands
VIEWSHED_FEATURE = "Liberty Cap"
VIEWSHED_PEAK = "Columbia Crest"  # in view from Liberty Cap, 1.9 km away
SUMMIT_AREA = "Summit tiles"
SUMMIT_RING = "46.845,-121.790;46.845,-121.745;46.872,-121.745;46.872,-121.790"  # around Liberty Cap and Columbia Crest
VIEWSHED_KM = 30
VIEWSHED_AREA_LINE = r"Names from the downloaded area Summit tiles( and the online map, kept on this phone)?( and the map viewed earlier)?\."  # ViewshedText.readFrom's names sentence (HorizonData.namesFrom); T403: the online map fills the range the area does not cover; T453 (ADR 0077 decision 3): the map viewed earlier is a member online too, after them
VIEWSHED_AREA_KINDS = {"area", "online", "cache"}  # T453: the names' source kinds beside the area (Holdings.Kind words)
VIEWSHED_SEED_WAIT_S = 2.5  # TileService.heldAreas() is a 2 s memo (finding of 2026-11-27, T391's reading): a read sooner may miss the area
VIEWSHED_ONLINE_NAMES = r"Names from the online map, kept on this phone\."  # T403: HorizonText.NAMES_ONLINE (was ViewshedText.NO_PEAK_NAMES)


def _viewshed_of(answer):
    """The summary of a `POST /viewshed` answer: where it stood, the observer, the read, the names and the strings."""
    a = answer or {}
    r = a.get("result") or {}
    v = r.get("viewshed") or {}
    t = r.get("terrain") or {}
    st = a.get("strings") or {}
    return {"error": a.get("error"), "lat": r.get("lat"), "lon": r.get("lon"), "point": r.get("point"), "observer": v.get("observer"),
            "visibleFraction": v.get("visibleFraction"),
            "noDataKm2": v.get("noDataKm2"), "seenWithin300mPct": r.get("seenWithin300mPct"), "nearRingBearings": r.get("nearRingBearings"),
            "timingsMs": r.get("timingsMs"), "demPacks": r.get("demPacks"),
            "terrain": {k: t.get(k) for k in ("text", "maps", "online", "complete", "cells", "tiles", "bytes", "onlineAsked", "onlineTiles", "onlineBytes")},
            "peakTiles": r.get("peakTiles"), "peakMaps": r.get("peakMaps"), "peakSources": r.get("peakSources"),
            "peaksInView": r.get("peaksInView"), "names": [x.get("name") for x in r.get("listed") or []],
            "status": st.get("status"), "read": st.get("read"), "noPeaks": st.get("noPeaks")}


def _viewshed_frame(dev, srv, lat, lon, name):
    """The map over the viewshed's point, the point above the sheet; the frame [name]."""
    srv.call("POST", f"/camera?lat={lat - 0.012}&lon={lon}&zoom=12.6&bearing=0&tilt=0")
    time.sleep(4)
    return dev.screencap(name)[0]


def _use_direct(srv, timeout=30):
    """The direct sources in use (no server): whether `GET /online` reads them within [timeout] s."""
    srv.call("POST", "/firstrun/direct?on=1")
    srv.call("POST", "/settings?server=")
    t0 = time.time()
    while True:
        _, o = srv.call("GET", "/online")
        if ((o or {}).get("direct") or {}).get("direct") is True:
            return True
        if time.time() - t0 > timeout:
            return False
        time.sleep(0.5)


def viewshed_step(dev, args):
    """T396: the viewshed on a summit with no DEM pack. On the fixture (the Rainier pack off): an area around the summit kept
    as tiles with its elevation; `POST /viewshed` near Liberty Cap stands on the named feature (`point.name`, its tag, the
    summit rule on), lists peaks from the area (`peakTiles` > 0, Columbia Crest in view, `peakSources` kind `area`), and the
    sheet reads "Names from the downloaded area Summit tiles." (`viewshed-summit`; the fixture's Paradise area is deleted
    first, so the summit's area alone gives the names). Then
    no area and the direct sources: the viewshed at the same press answers from online elevation (`terrain.online`, its
    `onlineBytes` and `demMs` reported: cold on a fresh emulator) and (T403) reads the names online (`viewshed-online`).
    Watches for the open finding of 2026-11-27 (an area's elevation source missing from a terrain read, its cells served by
    the online member from the same cache keys): `areaInRead` and the elevation sentence are reported, not asserted; the read
    waits VIEWSHED_SEED_WAIT_S after the seed (the area list's memo)."""
    lat, lon = VIEWSHED_AT

    def body(fx):
        srv = fx["srv"]
        errors = []
        out = {"pack": fx["pack"]}
        if fx.get("area") and fx["area"].get("id"):  # the Paradise area: the summit's alone gives the names
            srv.call("DELETE", f"/areas/{fx['area']['id']}")
            fx["area"] = None
        q = urllib.parse.urlencode({"pack": fx["pack"], "dem": 1, "ring": SUMMIT_RING, "name": SUMMIT_AREA})
        code, area = srv.call("POST", f"/areas/fixture/tiles?{q}")
        if code != 200 or not (area or {}).get("demCopied"):
            return fail(f"POST /areas/fixture/tiles (the summit, dem=1): {code} {area}")
        out["seeded"] = {k: area.get(k) for k in ("id", "zooms", "copied", "demCopied", "bytes")}
        summit_id = area.get("id")
        try:
            time.sleep(VIEWSHED_SEED_WAIT_S)
            t0 = time.time()
            code, v = srv.call("POST", f"/viewshed?lat={lat}&lon={lon}&km={VIEWSHED_KM}", timeout=200)
            a = _viewshed_of(v)
            a["wallS"] = round(time.time() - t0, 1)
            out["area"] = a
            point = a.get("point") or {}
            out["areaInRead"] = f"area:{SUMMIT_AREA}" in ((a.get("terrain") or {}).get("maps") or [])
            if code != 200 or a.get("error"):
                errors.append(f"POST /viewshed over the area: {code} {a.get('error')}")
            if point.get("name") != VIEWSHED_FEATURE or point.get("summitRule") is not True:
                errors.append(f"the press did not stand on {VIEWSHED_FEATURE} under the summit rule: {point}")
            if not a.get("peakTiles") or (a.get("names") or [None])[0] != VIEWSHED_PEAK:
                errors.append(f"no peaks from the area, or {VIEWSHED_PEAK} not first: peakTiles {a.get('peakTiles')}, names {a.get('names')}")
            # T403: the area answers its tiles and the online map only the rest of the range (kind `online`), so both may be named.
            # T453 (ADR 0077 decision 3): the map viewed earlier (kind `cache`) is a member too, after them, so it may name the rest.
            if "area" not in {s.get("kind") for s in a.get("peakSources") or []} or {s.get("kind") for s in a.get("peakSources") or []} - VIEWSHED_AREA_KINDS:
                errors.append(f"the names are not the area's (and the online map's or the map viewed earlier's): {a.get('peakSources')}")
            n, nodes = dev.wait_for(VIEWSHED_AREA_LINE, 10)
            out["areaLine"] = next((t for t in dev.texts(nodes) if "downloaded area" in t), None)
            if not n:
                errors.append(f"the sheet does not read {VIEWSHED_AREA_LINE!r} (texts: {dev.texts(nodes)[:30]})")
            out["areaPng"] = _viewshed_frame(dev, srv, lat, lon, "viewshed-summit")
            # No pack and no area: the area deleted, the direct sources (no server; the fixture puts its server back).
            srv.call("POST", "/viewshed/close")
            srv.call("DELETE", f"/areas/{summit_id}")
            summit_id = None
            out["direct"] = _use_direct(srv)
            if not out["direct"]:
                errors.append("the direct sources did not come into use")
            t0 = time.time()
            code, v = srv.call("POST", f"/viewshed?lat={lat}&lon={lon}&km={VIEWSHED_KM}", timeout=200)
            o = _viewshed_of(v)
            o["wallS"] = round(time.time() - t0, 1)
            out["online"] = o
            ter = o.get("terrain") or {}
            if code != 200 or o.get("error"):
                errors.append(f"POST /viewshed online: {code} {o.get('error')}")
            if ter.get("online") is not True or ter.get("maps"):
                errors.append(f"the viewshed did not answer from online elevation alone: {ter}")
            n, nodes = dev.wait_for(VIEWSHED_ONLINE_NAMES, 10)  # T403: the names read online and kept (peaks-online checks the read)
            out["onlineNames"] = {"line": next((t for t in dev.texts(nodes) if "online map" in t), None), "names": o.get("names"), "noPeaks": o.get("noPeaks")}
            if not n:
                errors.append(f"the sheet does not read {VIEWSHED_ONLINE_NAMES!r} (texts: {dev.texts(nodes)[:30]})")
            out["onlinePng"] = _viewshed_frame(dev, srv, lat, lon, "viewshed-online")
            out["cost"] = {"onlineBytes": ter.get("onlineBytes"), "onlineTiles": ter.get("onlineTiles"),
                           "demMs": (o.get("timingsMs") or {}).get("demMs"), "wallS": o.get("wallS")}
        finally:
            srv.call("POST", "/viewshed/close")
            if summit_id:
                srv.call("DELETE", f"/areas/{summit_id}")
        return {"ok": not errors, **out, "png": out.get("areaPng"), **({"error": "; ".join(errors)} if errors else {})}

    return tile_area_fixture(dev, args, body)
# end T396


# T403
# --- features-sky: peak names from the online map, kept as an offline download (T403), on the wave's fixture (T377's) ------
# With no pack and no area, the viewshed and the Horizon view read the names no offline source holds from the online map's
# vector tiles (`mountain_peak`) as a download the press starts (HorizonData.readPeaksAt, OnlinePeaks): at most 4 requests at
# once, the app's User-Agent, counted in the session's data limit, and the tiles kept as an area ("Peak names, 30 km around
# Liberty Cap") that is listed and removed as a download is. Under the direct sources (no server): the first press at Liberty
# Cap reads them (frame `viewshed-online-names`), a second reads 0 bytes, the Horizon view there names the same peaks from the
# kept tiles (`horizon-online-names`), airplane mode on the names still show, 100 km reads its own, the kept areas are listed
# and removed, and with the session's limit reached the press reads nothing and the sheet says why (`viewshed-online-limit`).
PEAKS_ONLINE_PREFIX = ("Seen from the Horizon view, ", "What can I see from here, ", "Seen from the sky views, ")  # OnlinePeaks.View titles, OLD_TITLE (T421)
# T421 (ADR 0075): Offline maps in two sections, the kept reads under the app's; the frame `offline-maps-sections`.
OFFLINE_YOURS = "^Your areas$"  # OfflineMapList.YOUR_AREAS
OFFLINE_BY_APP = r"^Downloaded by the app · [\d.]+\s(kB|MB|GB)$"  # OfflineMapList.appHeading (a no-break space before the unit)
OFFLINE_WORLD = r"^World overview \(built in\)$"  # OfflineMapList.WORLD_OVERVIEW
PEAKS_ONLINE_LINE = r"Names from the online map, kept on this phone\."  # HorizonText.NAMES_ONLINE
PEAKS_ONLINE_LIMIT = r"^No named peaks: the online data limit for this session \(1 MB\) is reached\."  # ViewshedText.noPeaks + Refusal.LIMIT
PEAKS_ONLINE_UA = "dystopo-android/"  # DirectSources.userAgent
PEAKS_ONLINE_FAR_KM = 100


def _peak_records(srv):
    """The Offline maps rows that keep online peak reads (`GET /areas/rows`, the sheet's list, by OnlinePeaks.nameFor's start;
    T421: listed under the app's section): the row's id, name, bytes, state (its word as drawn), section, detail and actions."""
    _, a = srv.call("GET", "/areas/rows", timeout=60)
    return [{k: r.get(k) for k in ("id", "recordId", "name", "bytes", "state", "section", "detail", "actions")}
            for r in (a or {}).get("rows") or [] if str(r.get("name") or "").startswith(PEAKS_ONLINE_PREFIX) and r.get("id")]


def offline_sections(dev, srv, frame="offline-maps-sections"):
    """T421 (ADR 0075): Offline maps opened (`POST /areas/ui?open=1`): the headings "Your areas" and "Downloaded by the app · <total>"
    and the row "World overview (built in)" on the screen (scrolled to while not), the frame `frame`, the rows' sections and the
    budget (`GET /areas/rows` `budget`: the budget in use against the rows that count in it, within 1 MB), no row reading
    "elevation to z0"; the list closed again. Returns (errors, report)."""
    errors, out = [], {}
    srv.call("POST", "/areas/ui?open=1")
    n, nodes = dev.wait_for(OFFLINE_YOURS, 15)
    app_heading = dev.find(OFFLINE_BY_APP, nodes)
    for _ in range(6):
        if app_heading and dev.find(OFFLINE_WORLD, nodes):
            break
        w, h, _d = screen(dev)
        dev.shell("input", "swipe", str(w // 2), str(h * 5 // 6), str(w // 2), str(h * 5 // 12), "400")
        time.sleep(1)
        nodes = dev.nodes()
        app_heading = app_heading or dev.find(OFFLINE_BY_APP, nodes)
    out["png"] = dev.screencap(frame)[0]
    out["yoursHeading"] = bool(n)
    out["appHeading"] = app_heading["text"] if app_heading else None
    out["worldRow"] = bool(dev.find(OFFLINE_WORLD, nodes))
    if not n:
        errors.append(f"Offline maps shows no {OFFLINE_YOURS!r}")
    if not app_heading:
        errors.append(f"Offline maps shows no {OFFLINE_BY_APP!r} (texts: {dev.texts(nodes)[:30]})")
    _, a = srv.call("GET", "/areas/rows", timeout=60)
    rows = (a or {}).get("rows") or []
    out["sections"] = (a or {}).get("sections")
    out["budget"] = b = (a or {}).get("budget") or {}
    out["rows"] = [{k: r.get(k) for k in ("id", "name", "bytes", "section")} for r in rows]
    z0 = [r.get("id") for r in rows if any("elevation to z0" in str(d) for d in r.get("detail") or [])]
    if z0:
        errors.append(f"rows reading 'elevation to z0': {z0}")
    if b.get("diffBytes") is None or abs(b["diffBytes"]) > 1048576:
        errors.append(f"the budget in use is not the rows' sum within 1 MB: {b}")
    if not any(r.get("id") == "app:world" and r.get("section") == "app" for r in rows):
        errors.append("no World overview row in the app's section")
    srv.call("POST", "/areas/ui?open=0")
    return errors, out


def _remove_row(srv, row):
    """Removes an Offline maps row as its Remove does (`POST /areas/rows/action`); the answer's code."""
    code, _ = srv.call("POST", f"/areas/rows/action?id={urllib.parse.quote(row['id'])}&action=Remove", timeout=120)
    return code


def _press(srv, km, lat, lon, timeout=300):
    """`POST /viewshed` at the point and range, asked once more when the connection drops without an answer (seen once, the
    moment airplane mode went on): a press reads what it kept, so asking again changes nothing. (code, answer, retried)."""
    for attempt in (0, 1):
        try:
            code, v = srv.call("POST", f"/viewshed?lat={lat}&lon={lon}&km={km}", timeout=timeout)
            return code, v, attempt
        except (ConnectionError, OSError, __import__("http.client").client.HTTPException) as e:
            if attempt:
                raise
            print(f"[ui] POST /viewshed: {type(e).__name__}: {e}; asked again", file=sys.stderr)
            time.sleep(3)


def _online_of(v):
    """The viewshed answer's online read of the names (`result.peakOnline`), or None when none ran."""
    return ((v or {}).get("result") or {}).get("peakOnline")


def peaks_online_step(dev, args):
    """T403: peak names from the online map, kept. On the fixture with its Paradise area deleted (no pack, no area) and the
    direct sources: (1) `POST /viewshed` at Liberty Cap, 30 km: Columbia Crest listed, the names' source kind `online`, the read
    within the terms (`peakOnline`: `fetched` > 0, `maxInFlight` at most 4, `userAgent` the app's), the sheet's "Names from the
    online map, kept on this phone." (`viewshed-online-names`); (2) the same press again: no bytes read; (3) the Horizon view at
    Liberty Cap names Columbia Crest from the kept tiles (`horizon-online-names`); (4) airplane mode on, the press again: the
    names still show; (5) 100 km: its read's tiles and bytes; (6) the kept areas listed as Offline maps rows (`GET /areas/rows`)
    and removed by their Remove (`POST /areas/rows/action`); (7) the session's limit at 1 MB (spent): the press reads nothing and the sheet says why
    (`viewshed-online-limit`); the limit put back."""
    lat, lon = VIEWSHED_AT

    def body(fx):
        srv = fx["srv"]
        errors = []
        out = {"pack": fx["pack"]}
        if fx.get("area") and fx["area"].get("id"):  # no area: the names come online or not at all
            srv.call("DELETE", f"/areas/{fx['area']['id']}")
            fx["area"] = None
        out["direct"] = _use_direct(srv)
        if not out["direct"]:
            return fail("the direct sources did not come into use")
        for r in _peak_records(srv):  # an earlier step's (T396's online half) or run's kept reads
            _remove_row(srv, r)
        _, d0 = srv.call("GET", "/firstrun/direct")
        mb_was = (d0 or {}).get("sessionMb") or 300
        # T453: the Horizon view reads names to the View range (T430), so (3) holds only at the press's own range: pinned here,
        # put back after (a View range of 100 left by another run made the Horizon view read 100 km beyond the kept 30).
        _, st0 = srv.call("GET", "/settings")
        range_was = (st0 or {}).get("viewRange")
        srv.call("POST", f"/settings?viewRange={VIEWSHED_KM}")
        try:
            # (1) The first press.
            t0 = time.time()
            code, v, _ = _press(srv, VIEWSHED_KM, lat, lon)
            a = _viewshed_of(v)
            a["wallS"] = round(time.time() - t0, 1)
            a["online"] = _online_of(v)
            out["first"] = a
            on = a["online"] or {}
            if code != 200 or a.get("error"):
                errors.append(f"POST /viewshed (first press): {code} {a.get('error')}")
            if VIEWSHED_PEAK not in (a.get("names") or []):
                errors.append(f"the first press lists no {VIEWSHED_PEAK}: {a.get('names')} ({a.get('noPeaks')})")
            if {s.get("kind") for s in a.get("peakSources") or []} != {"online"}:
                errors.append(f"the names are not the online map's: {a.get('peakSources')}")
            if not on.get("fetched") or not on.get("bytes"):
                errors.append(f"the first press fetched nothing: {on}")
            if (on.get("maxInFlight") or 0) > 4:
                errors.append(f"more than 4 requests at once: {on.get('maxInFlight')}")
            if not str(on.get("userAgent") or "").startswith(PEAKS_ONLINE_UA):
                errors.append(f"the requests' User-Agent is not the app's: {on.get('userAgent')!r}")
            n, nodes = dev.wait_for(PEAKS_ONLINE_LINE, 10)
            out["firstLine"] = next((t for t in dev.texts(nodes) if "online map" in t), None)
            if not n:
                errors.append(f"the sheet does not read {PEAKS_ONLINE_LINE!r} (texts: {dev.texts(nodes)[:30]})")
            out["firstPng"] = _viewshed_frame(dev, srv, lat, lon, "viewshed-online-names")
            # (2) The same press again: the kept tiles answer, nothing is read.
            code, v, _ = _press(srv, VIEWSHED_KM, lat, lon)
            again = _viewshed_of(v)
            again["online"] = _online_of(v)
            out["second"] = {k: again.get(k) for k in ("names", "peakSources", "read", "online")}
            if (again["online"] or {}).get("bytes"):
                errors.append(f"the second press read bytes: {again['online']}")
            if VIEWSHED_PEAK not in (again.get("names") or []):
                errors.append(f"the second press lists no {VIEWSHED_PEAK}: {again.get('names')}")
            srv.call("POST", "/viewshed/close")
            # (3) The Horizon view at the same point: the kept tiles name the same peaks.
            _, before = srv.call("GET", "/horizon")
            peaks_was = ((before or {}).get("layers") or {}).get("peaks")
            if peaks_was is not True:
                srv.call("POST", "/horizon?peaks=1")
            h = _open_sky_at(srv, lat, lon)
            hp = _peaks_of(h)
            hp["online"] = ((h or {}).get("peaks") or {}).get("online")
            out["horizon"] = hp
            if VIEWSHED_PEAK not in (hp.get("names") or []) or "online" not in {s.get("kind") for s in hp.get("sources") or []}:
                errors.append(f"the Horizon view names no {VIEWSHED_PEAK} from the online map: {hp}")
            if (hp["online"] or {}).get("bytes"):
                errors.append(f"the Horizon view read bytes after the viewshed kept its tiles: {hp['online']}")
            n, nodes = dev.wait_for(PEAKS_ONLINE_LINE, 3)
            for _ in range(8):
                if n:
                    break
                _, hs = srv.call("GET", "/horizon")
                dd = (hs or {}).get("drawn") or {}
                srv.call("POST", f"/horizon?scroll={min((dd.get('scrollPx') or 0) + 600, dd.get('scrollMaxPx') or 0)}")
                n, nodes = dev.wait_for(PEAKS_ONLINE_LINE, 3)
            out["horizonLine"] = next((t for t in dev.texts(nodes) if "online map" in t), None)
            out["horizonPng"] = dev.screencap("horizon-online-names")[0]
            if not n:
                errors.append(f"the Horizon view does not read {PEAKS_ONLINE_LINE!r} (texts: {dev.texts(nodes)[:30]})")
            srv.call("POST", "/horizon/ui?open=0")
            if peaks_was is False:
                srv.call("POST", "/horizon?peaks=0")
            # (4) No network: the kept tiles still name the peaks.
            try:
                airplane(dev, True)
                t_net = time.time()
                while True:
                    _, o = srv.call("GET", "/online")
                    if ((o or {}).get("chip") or {}).get("network") is False or time.time() - t_net > 20:
                        break
                    time.sleep(0.5)
                code, v, _ = _press(srv, VIEWSHED_KM, lat, lon)
                off = _viewshed_of(v)
                off["online"] = _online_of(v)
                out["offline"] = {k: off.get(k) for k in ("error", "names", "peakSources", "read", "noPeaks", "online")}
                if VIEWSHED_PEAK not in (off.get("names") or []):
                    errors.append(f"with no network the press lists no {VIEWSHED_PEAK}: {out['offline']}")
            finally:
                airplane(dev, False)
                srv.call("POST", "/viewshed/close")
            time.sleep(3)
            # (5) 100 km: its own read (the far band at a coarser zoom), its cost reported.
            t0 = time.time()
            code, v, _ = _press(srv, PEAKS_ONLINE_FAR_KM, lat, lon, timeout=600)
            far = _viewshed_of(v)
            far["online"] = _online_of(v)
            far["wallS"] = round(time.time() - t0, 1)
            out["far"] = {k: far.get(k) for k in ("error", "peaksInView", "peakSources", "read", "timingsMs", "wallS", "online")}
            fo = far["online"] or {}
            if code != 200 or far.get("error"):
                errors.append(f"POST /viewshed at {PEAKS_ONLINE_FAR_KM} km: {code} {far.get('error')}")
            elif (fo.get("maxInFlight") or 0) > 4 or (fo.get("fetched") and not str(fo.get("userAgent") or "").startswith(PEAKS_ONLINE_UA)):
                errors.append(f"the {PEAKS_ONLINE_FAR_KM} km read broke the terms: {fo}")
            srv.call("POST", "/viewshed/close")
            # (6) Listed and removed as a download is. T421: under "Downloaded by the app", the list's frame with both sections.
            kept = _peak_records(srv)
            out["kept"] = kept
            if not kept or any("Remove" not in (r.get("actions") or []) or r.get("section") != "app" for r in kept):
                errors.append(f"the kept reads are not listed in Offline maps' app section with Remove: {kept}")
            sec_errors, out["sections"] = offline_sections(dev, srv)
            errors += sec_errors
            for r in kept:
                code = _remove_row(srv, r)
                if code != 200:
                    errors.append(f"Remove on {r['id']}: {code}")
            deadline = time.time() + 60
            while _peak_records(srv) and time.time() < deadline:
                time.sleep(1)
            out["keptAfterRemove"] = _peak_records(srv)
            if out["keptAfterRemove"]:
                errors.append(f"the kept reads were not removed: {out['keptAfterRemove']}")
            # (7) The session's limit reached: nothing is read, the sheet says why.
            srv.call("POST", "/firstrun/direct?sessionMb=1")
            # T453 (ADR 0077 decision 3): the map viewed earlier is a member of the names online too, so the tiles the map
            # drew here (the frames above) would name the peaks with no read: the case is the phone holding nothing, so the
            # online cache is cleared first (Settings › Storage's Clear, `POST /storage/clear?store=online`; after the limit,
            # so the map's own refetch is refused too).
            code, cleared = srv.call("POST", "/storage/clear?store=online", timeout=120)
            out["cacheCleared"] = {"code": code, **{k: (cleared or {}).get(k) for k in ("tiles", "bytes", "pinnedKept")}}
            if code != 200:
                errors.append(f"POST /storage/clear?store=online: {code} {cleared}")
            code, v, _ = _press(srv, VIEWSHED_KM, lat, lon)
            lim = _viewshed_of(v)
            lim["online"] = _online_of(v)
            out["limit"] = {k: lim.get(k) for k in ("error", "names", "noPeaks", "online")}
            lo = lim["online"] or {}
            if lo.get("refusal") != "limit" or lo.get("bytes") or lo.get("fetched"):
                errors.append(f"with the limit reached the press was not refused before reading: {out['limit']}")
            if not re.search(PEAKS_ONLINE_LIMIT, lim.get("noPeaks") or ""):
                errors.append(f"the no-names line is {lim.get('noPeaks')!r}, not {PEAKS_ONLINE_LIMIT!r}")
            n, nodes = dev.wait_for(PEAKS_ONLINE_LIMIT, 10)
            if not n:
                errors.append(f"the sheet does not read {PEAKS_ONLINE_LIMIT!r} (texts: {dev.texts(nodes)[:30]})")
            out["limitPng"] = _viewshed_frame(dev, srv, lat, lon, "viewshed-online-limit")
            if _peak_records(srv):
                errors.append(f"a refused read kept an area: {_peak_records(srv)}")
        finally:
            airplane(dev, False)
            srv.call("POST", f"/firstrun/direct?sessionMb={mb_was}")
            if range_was is not None:
                srv.call("POST", f"/settings?viewRange={range_was}")  # T453
            srv.call("POST", "/viewshed/close")
            srv.call("POST", "/horizon/ui?open=0")
            for r in _peak_records(srv):
                _remove_row(srv, r)
        out["cost"] = {"30km": {k: (out.get("first") or {}).get("online", {}).get(k) if (out.get("first") or {}).get("online") else None
                                for k in ("wanted", "fetched", "bytes", "maxInFlight", "ms", "userAgent")},
                       f"{PEAKS_ONLINE_FAR_KM}km": {k: ((out.get("far") or {}).get("online") or {}).get(k) for k in ("wanted", "fromCache", "fetched", "bytes", "maxInFlight", "ms")}}
        return {"ok": not errors, **out, "png": out.get("firstPng"), **({"error": "; ".join(errors)} if errors else {})}

    return tile_area_fixture(dev, args, body)
# end T403


# T425
# --- features-sky: the sky views offline from the map viewed earlier (T425), on the wave's fixture (T377's) -----------
# The owner flew offline outside his downloaded areas with the map drawn from tiles viewed earlier and saw no peak names
# and no terrain in the sky views. With the direct sources the map is looked at around the Jungfrau (public, no pack there)
# from z6 to z10 as from the air, then in airplane mode the Horizon view and the Panorama at a point there draw terrain
# "from the map viewed earlier" and name peaks from its cached vector tiles (kind `cache`).
PEAKS_VIEWED_AT = (46.585, 7.961)  # areas.json `jungfrau`'s valley side (Kleine Scheidegg)
PEAKS_VIEWED_LINE = r"Names from the map viewed earlier\."  # HorizonText.NAMES_CACHE


def peaks_viewed_step(dev, args):
    """T425: (1) the direct sources in use, the network on, the map at the point at z6 to z10 (the cache keeps the tiles
    viewed); (2) airplane mode on; (3) the Horizon view at the point: a terrain horizon whose source reads "map viewed
    earlier", peaks named from the cache (`peaks.sources` kind `cache`) and the line "Names from the map viewed earlier."
    (`horizon-viewed-earlier`); (4) the Panorama there: a skyline and names (`panorama-viewed-earlier`); airplane mode off."""
    lat, lon = PEAKS_VIEWED_AT

    def body(fx):
        srv = fx["srv"]
        errors = []
        out = {"direct": _use_direct(srv)}
        if not out["direct"]:
            return fail("the direct sources did not come into use")
        try:
            airplane(dev, False)
            for z in (6, 7, 8, 9, 10):
                srv.call("POST", f"/camera?lat={lat}&lon={lon}&zoom={z}&bearing=0")
                time.sleep(20)
            airplane(dev, True)
            t_net = time.time()
            while True:
                _, o = srv.call("GET", "/online")
                if ((o or {}).get("chip") or {}).get("network") is False or time.time() - t_net > 20:
                    break
                time.sleep(0.5)
            _, before = srv.call("GET", "/horizon")
            if (((before or {}).get("layers") or {}).get("peaks")) is not True:
                srv.call("POST", "/horizon?peaks=1")
            h = _open_sky_at(srv, lat, lon)
            hz = (h or {}).get("horizon") or {}
            hp = _peaks_of(h)
            out["horizon"] = {"source": hz.get("source"), "terrain": {k: (hz.get("terrain") or {}).get(k) for k in ("text", "online", "complete", "onlineZooms", "viewedCellM")},
                              "reason": (h or {}).get("horizonReason"), "peaks": hp, "cacheZooms": ((h or {}).get("peaks") or {}).get("cacheZooms")}
            if not hz or "viewed earlier" not in str(hz.get("source") or ""):
                errors.append(f"the Horizon view's terrain is not from the map viewed earlier: {out['horizon']}")
            if not hp.get("names") or "cache" not in {s.get("kind") for s in hp.get("sources") or []}:
                errors.append(f"the Horizon view names no peak from the map viewed earlier: {hp}")
            n, nodes = dev.wait_for(PEAKS_VIEWED_LINE, 3)
            for _ in range(8):
                if n:
                    break
                _, hs = srv.call("GET", "/horizon")
                dd = (hs or {}).get("drawn") or {}
                srv.call("POST", f"/horizon?scroll={min((dd.get('scrollPx') or 0) + 600, dd.get('scrollMaxPx') or 0)}")
                n, nodes = dev.wait_for(PEAKS_VIEWED_LINE, 3)
            if not n:
                errors.append(f"the Horizon view does not read {PEAKS_VIEWED_LINE!r} (texts: {dev.texts(nodes)[:30]})")
            srv.call("POST", "/horizon?scroll=0")
            out["horizonPng"] = dev.screencap("horizon-viewed-earlier")[0]
            srv.call("POST", "/horizon/switch?to=panorama")
            _, pa = srv.call("GET", "/panorama?wait=120000", timeout=200)
            w = (pa or {}).get("work") or {}
            out["panorama"] = {"text": (w.get("terrain") or {}).get("text"), "reason": w.get("reason"), "names": [x.get("name") for x in pano_names(pa)],
                               "peaks": w.get("peaks")}
            if "viewed earlier" not in str(out["panorama"]["text"] or "") or not out["panorama"]["names"]:
                errors.append(f"the Panorama draws no terrain or names from the map viewed earlier: {out['panorama']}")
            time.sleep(2)
            out["panoramaPng"] = dev.screencap("panorama-viewed-earlier")[0]
        finally:
            airplane(dev, False)
            srv.call("POST", "/horizon/switch?to=map")
            srv.call("POST", "/horizon/ui?open=0")
        return {"ok": not errors, **out, "png": out.get("horizonPng"), **({"error": "; ".join(errors)} if errors else {})}

    return tile_area_fixture(dev, args, body)
# end T425


# T408
# --- features-sky: the Horizon view turned over, looking down from the air (T408), by taps on the release build ---------
HORIZON_LOOK_DOWN = "^Looking down$"  # HorizonText.LOOKING_DOWN (T408): the view's toggle
HORIZON_LOOK_UP = "^Looking up$"  # HorizonText.LOOKING_UP
HORIZON_LOOK_LINE = r"^(From .+ above the ground: the land to .+|No altitude from the GPS yet: .+|Under .+ above the ground: .+|Working out the land below\.\.\.|No elevation data .+|No land data here\.)$"  # HorizonText.lookLine (T424: the sweep's reason when no land)
HORIZON_DOWN_FIX = (46.8500, -121.8400, 10000)
HORIZON_DOWN_COLD = (46.7800, -121.6000, 9000)  # T424: a second place in the rainier box, 20 km on, for the reopening's first frames
HORIZON_SKY_RGB = (0xff, 0xfd, 0xf7)  # GnssPalette.sky by day (#fffdf7): the plot's sky


def plot_sky_share(r, box):
    """T424: the share of 48 samples on a circle at a third of the plot's radius (inside the -60° ring looking down) that
    are the sky's colour: near 1 when the disc is drawn as sky, low when the land fills it."""
    x0, y0, x1, y1 = box
    cx, cy, rad = (x0 + x1) / 2, (y0 + y1) / 2, min(x1 - x0, y1 - y0) / 2 * 0.33
    hits = 0
    for k in range(48):
        x = int(cx + rad * math.cos(2 * math.pi * k / 48))
        y = int(cy + rad * math.sin(2 * math.pi * k / 48))
        i = (y * r.w + x) * 3
        if all(abs(r.data[i + c] - HORIZON_SKY_RGB[c]) <= 6 for c in range(3)):
            hits += 1
    return hits / 48  # T411: 5.4 km west of Mount Rainier's summit (a public place), inside areas.json's rainier box, 10,000 m up (the geo fix's altitude)


def horizon_down_step(dev):
    """T408: the Horizon view looking down. The emulator's fix moved to 5.4 km west of Mount Rainier's summit at 10,000 m (T411: inside the rainier area, so the frame is kept in the diff)
    (`emu geo fix` with an altitude); the map's "Horizon" segment opens the view at the fix, and "Looking down" turns it over
    (the session's override; the activity is left as it is): the plot's spoken label starts with the place and "Looking
    down", the line under the toggles says where the eye stands ("From ..., ... above the ground: the land to ... and the peak
    names to ..."), and the frame `horizon-down` shows the flipped plot (the centre the nadir, the rings "-30°" and "-60°",
    the land inside the skyline, the named peaks below). Then "Looking up" puts the view back, the fix goes back to Paradise
    and the view's "Map" segment takes it away. The peaks line and the look line are reported; the flip and the line fail
    the step when missing (the sweep from 10 km reads up to 200 km of terrain, so the line may still say it is working);
    `peaksLine` is the plot's first names from its spoken label."""
    t0 = time.time()
    lat, lon, alt = HORIZON_DOWN_FIX
    dev.adb("emu", "geo", "fix", str(lon), str(lat), str(alt), check_ok=False)
    time.sleep(2)
    n, nodes, backs = back_until(dev, HORIZON_SEGMENT)
    if not n:
        return {"ok": False, "backs": backs, "error": f"no Horizon segment on the map after {backs} Back (texts: {dev.texts(nodes)[:25]})"}
    dev.tap(n)
    n, nodes = dev.wait_for(HORIZON_LOOK_DOWN, 15)
    if not n:
        return {"ok": False, "error": f"no Looking down toggle on the Horizon view (texts: {dev.texts(nodes)[:25]})"}
    dev.tap(n)
    line, nodes = None, []
    deadline = time.time() + 120
    while time.time() < deadline:
        nodes = dev.nodes()
        line = next((t for t in dev.texts(nodes) if re.search(HORIZON_LOOK_LINE, t)), None)
        named = any(t.startswith("Horizon plot;") and "; Peaks: " in t for t in dev.texts(nodes))  # the plot names peaks
        if line and line.startswith("From ") and named:
            break
        time.sleep(3)
    time.sleep(2)
    nodes = dev.nodes()
    texts = dev.texts(nodes)
    label = next((t for t in texts if t.startswith("Horizon plot;")), None)
    flipped = bool(label and "; Looking down" in label)
    peaks = re.search(r"; Peaks: ([^;]+)", label or "")
    peaks = peaks.group(1) if peaks else None  # the plot's first five names, as its spoken label reads them
    png = dev.screencap("horizon-down")[0]
    # T424 (the owner, 2026-12-02: "starts with the sky view before flipping to the ground ... annoying flash of white"): the
    # view closed, the fix moved 20 km, the view opened again by the switch while still looking down: no frame in its first
    # 1.5 s may show the disc as sky (before T424 the disc was the sky until the land was swept). Frame `horizon-down-first`.
    plot = next((nd for nd in nodes if (nd.get("desc") or nd.get("text") or "").startswith("Horizon plot;") and nd.get("bounds")), None)
    first_frames, sky_frames, first_png = [], 0, None
    m = dev.find(MAP_SEGMENT)
    if m and plot:
        dev.tap(m)
        time.sleep(1.5)
        clat, clon, calt = HORIZON_DOWN_COLD
        dev.adb("emu", "geo", "fix", str(clon), str(clat), str(calt), check_ok=False)
        time.sleep(2)
        n = dev.find(HORIZON_SEGMENT)
        if n:
            dev.tap(n)
            t_tap = time.time()
            while time.time() - t_tap < 1.5:
                at, r = dev.frame()
                share = plot_sky_share(r, plot["bounds"])
                first_frames.append({"ms": round((at - t_tap) * 1000), "skyShare": round(share, 2)})
                sky_frames += share > 0.9
            first_png = dev.screencap("horizon-down-first")[0]
    nodes = dev.nodes()
    up = dev.find(HORIZON_LOOK_UP, nodes)
    if up:
        dev.tap(up)
        time.sleep(1.5)
    back_up = not bool(re.search("; Looking down", next((t for t in dev.texts() if t.startswith("Horizon plot;")), "")))
    dev.adb("emu", "geo", "fix", str(PARADISE[1]), str(PARADISE[0]), "1629", check_ok=False)
    m = dev.find(MAP_SEGMENT)
    if m:
        dev.tap(m)
        time.sleep(1.5)
    closed = dev.find(HORIZON_LOOK_DOWN) is None
    no_flash = bool(first_frames) and sky_frames == 0
    ok = flipped and bool(line) and back_up and closed and no_flash
    return {"ok": ok, "flipped": flipped, "lookLine": line, "peaksLine": peaks, "backUp": back_up, "closed": closed, "png": png,
            "firstFrames": first_frames, "skyFrames": sky_frames, "firstPng": first_png,  # T424
            "seconds": round(time.time() - t0, 1),
            **({} if ok else {"error": "not flipped" if not flipped else "no look line" if not line else "Looking up did not turn it back" if not back_up
                              else "the view did not close" if not closed else "no first frames grabbed" if not first_frames else f"{sky_frames} first frames show the disc as sky"})}
# end T408


# T429
# --- features-sky: one position for every view (T429, ADR 0077 decision 2), on the debug build -----------------------
# The owner after a flight: the map showed the network's position while the Horizon view and the Panorama kept a GPS fix
# an hour old and far away. Public places only (areas.json `rainier`, `montblanc`).
POSITION_GPS_AT = (46.786, -121.736)  # Paradise, Rainier
POSITION_NET_AT = (45.923, 6.869)  # Chamonix, under Mont Blanc
POSITION_APPROX = r"^Approximate position"  # PositionRule.APPROXIMATE


def _views_position(srv):
    """Each view's own report of the position it stands on: `{view: {lat, lon, provider}}` (None where it has none)."""
    out = {}
    _, p = srv.call("GET", "/position")
    out["position"] = (p or {}).get("chosen")
    _, r = srv.call("GET", "/readout")
    out["readout"] = (r or {}).get("position")
    _, g = srv.call("GET", "/gnss")
    out["gnss"] = ((g or {}).get("summary") or {}).get("position")
    _, h = srv.call("GET", "/horizon")
    out["horizon"] = (h or {}).get("positionUsed")
    out["horizonDrawn"] = ((h or {}).get("drawn") or {}).get("position")
    return out, p, h


def position_disagree(views, lat, lon, provider):
    """The views whose position is not ([lat], [lon]) within 1e-5 degrees with [provider]: `{view: what it said}`."""
    bad = {}
    for k, v in views.items():
        if not v or abs((v.get("lat") or 0) - lat) > 1e-5 or abs((v.get("lon") or 0) - lon) > 1e-5 or v.get("provider") != provider:
            bad[k] = v
    return bad


def _sky_positions(srv, views):
    """Adds the Panorama's and the List's positions to [views] (each shown in turn by the switch), then the viewshed's from
    the position (started without waiting, its origin read, closed). Leaves the map showing."""
    srv.call("POST", "/horizon/switch?to=panorama")
    _, pa = srv.call("GET", "/panorama?wait=60000", timeout=120)
    place = (pa or {}).get("place") or {}
    views["panorama"] = place.get("position")
    srv.call("POST", "/horizon/switch?to=list")
    time.sleep(2)
    _, sl = srv.call("GET", "/skylist")
    views["list"] = ((sl or {}).get("drawn") or {}).get("position")
    srv.call("POST", "/horizon/switch?to=map")
    srv.call("POST", "/viewshed?from=position&km=10&wait=0")
    _, vs = srv.call("GET", "/viewshed")
    views["viewshed"] = (vs or {}).get("lastOrigin")
    srv.call("POST", "/viewshed/close")
    return place, ((sl or {}).get("drawn") or {})


def position_agree_step(dev, args):
    """T429: one position for every view. On the debug build (beside the release one) at Paradise: the Horizon view open
    with Satellites on (the GNSS held, the case of 2026-12-02); a GPS fix at Rainier stamped an hour ago
    (`provider=gps&lagMs=3600000`, which also reaches the GNSS view's own fix), then a network fix at Mont Blanc with
    3000 m accuracy. GET /position chooses the network fix (the GPS one rejected as older), and the readout, the GNSS
    summary, the Horizon view, the Panorama, the List and the viewshed from the position name the same place and
    provider; the Horizon view's and the Panorama's place line read "Approximate position, ..." (frames
    `position-agree-horizon`, `position-agree-panorama`). Then a fresh GPS fix at Rainier: every one back to `gps` and the
    line "Your location" (frame `position-agree-gps`). Always after: device fixes again, the views closed, Satellites as
    found, the debug build stopped if it was not running, the release build back at Paradise."""
    t0 = time.time()
    pkg = debug.DEBUG_PACKAGE
    if pkg not in dev.shell("pm", "list", "packages", pkg, check_ok=False):
        return fail(f"the debug build ({pkg}) is not installed on {args.serial}: the step reads the views through debug routes")
    exe = debug.adb_path()
    was_running = debug.app_pid(exe, args.serial, pkg) is not None
    glat, glon = POSITION_GPS_AT
    nlat, nlon = POSITION_NET_AT
    uri = f"'dystopo://map?lat={glat}&lon={glon}&z=12'"
    dev.shell("am", "force-stop", pkg, check_ok=False)
    dev.shell("am", "start", "-W", "-a", "android.intent.action.VIEW", "-d", uri, "-n", debug.activity(pkg), timeout=60)
    port = args.port or _free_port()
    srv = DebugServer(port, args.serial)
    errors = []
    out = {}
    sats_before = None
    try:
        _, h0 = srv.call("GET", "/horizon")
        sats_before = ((h0 or {}).get("layers") or {}).get("satellites")
        srv.call("POST", "/horizon?satellites=1")
        srv.call("POST", "/horizon/ui?open=1")
        time.sleep(2)
        # The stale GPS fix first (the receiver's last before landing), then the network's.
        srv.call("POST", f"/location?lat={glat}&lon={glon}&accuracy=5&provider=gps&lagMs=3600000")
        time.sleep(1.5)
        srv.call("POST", f"/location?lat={nlat}&lon={nlon}&accuracy=3000&provider=network")
        time.sleep(3)
        views, pos, h = _views_position(srv)
        out["held"] = ((h or {}).get("gnss") or {}).get("held")
        if out["held"] is not True:
            errors.append(f"the GNSS is not held with Satellites on (the case needs it): {(h or {}).get('gnss')}")
        out["rejected"] = [{k: r.get(k) for k in ("provider", "listener", "ageMs", "reason")} for r in (pos or {}).get("rejected") or []]
        if not any(r.get("provider") == "gps" and r.get("reason") == "older" for r in out["rejected"]):
            errors.append(f"GET /position does not reject the hour-old GPS fix as older: {out['rejected']}")
        out["note"] = (pos or {}).get("note")
        out["horizonLine"] = ((h or {}).get("placeLine") or {}).get("text")
        if not re.search(POSITION_APPROX, out["horizonLine"] or ""):
            errors.append(f"the Horizon view's place line is not approximate: {out['horizonLine']!r}")
        n, nodes = dev.wait_for(POSITION_APPROX, 8)
        if not n:
            errors.append(f"no 'Approximate position' on the Horizon view's screen (texts: {dev.texts(nodes)[:20]})")
        out["horizonPng"] = dev.screencap("position-agree-horizon")[0]
        srv.call("POST", "/horizon/switch?to=panorama")
        srv.call("GET", "/panorama?wait=60000", timeout=120)
        n, nodes = dev.wait_for(POSITION_APPROX, 8)
        if not n:
            errors.append(f"no 'Approximate position' on the Panorama's screen (texts: {dev.texts(nodes)[:20]})")
        time.sleep(1)
        out["panoramaPng"] = dev.screencap("position-agree-panorama")[0]
        place, listed = _sky_positions(srv, views)
        out["panoramaLine"] = place.get("placeLine")
        out["listLine"] = listed.get("placeLine")
        for k in ("panoramaLine", "listLine"):
            if not re.search(POSITION_APPROX, out[k] or ""):
                errors.append(f"{k} is not approximate: {out[k]!r}")
        out["network"] = views
        bad = position_disagree(views, nlat, nlon, "network")
        if bad:
            errors.append(f"views not on the network fix at Mont Blanc: {bad}")
        # A fresh GPS fix: every view back to GPS, the line "Your location".
        srv.call("POST", f"/location?lat={glat}&lon={glon}&accuracy=5&provider=gps")
        srv.call("POST", "/horizon/ui?open=1")
        time.sleep(3)
        views2, pos2, h2 = _views_position(srv)
        out["gpsPng"] = dev.screencap("position-agree-gps")[0]
        _sky_positions(srv, views2)
        out["gps"] = views2
        out["gpsLine"] = ((h2 or {}).get("placeLine") or {}).get("text")
        out["gpsNote"] = (pos2 or {}).get("note")
        bad = position_disagree(views2, glat, glon, "gps")
        if bad:
            errors.append(f"views not back on the fresh GPS fix: {bad}")
        if out["gpsLine"] != "Your location":
            errors.append(f"the Horizon view's line on a fresh GPS fix is {out['gpsLine']!r}, not 'Your location'")
    finally:
        try:
            srv.call("POST", "/location?device=1")
            srv.call("POST", "/viewshed/close")
            srv.call("POST", "/horizon/switch?to=map")
            srv.call("POST", "/horizon/ui?open=0")
            if sats_before is not None:
                srv.call("POST", f"/horizon?satellites={1 if sats_before else 0}")
        except Exception as e:  # reported by the checks above; never raised over the result
            print(f"[ui] position-agree cleanup: {type(e).__name__}: {e}", file=sys.stderr)
        if not was_running:
            dev.shell("am", "force-stop", pkg, check_ok=False)
        if not args.port:
            dev.adb("forward", "--remove", f"tcp:{port}", check_ok=False)
        open_map(dev, *PARADISE, 13)
    return {"ok": not errors, **out, "png": out.get("horizonPng"), "seconds": round(time.time() - t0, 1),
            **({"error": "; ".join(errors)} if errors else {})}
# end T429


# T430
# --- features-sky: every view reads the same range, names rule and zoom; GET /agree (T430, ADR 0077 decisions 3, 4) -----
# The owner, 2026-12-02, on a plain: no mountains in the Horizon view while the Panorama named peaks 63 miles away. Public
# places only (areas.json `rainier`, `mont-blanc`): Camp Muir on Rainier and the Aiguille du Midi above Chamonix, both with
# peaks beyond 30 km in sight (Adams, St Helens; the Grand Combin, the Matterhorn, Monte Rosa).
SKY_AGREE_AT = {"rainier": (46.8355, -121.7323), "mont-blanc": (45.8786, 6.8874)}
SKY_AGREE_ALOFT = (46.8529, -122.2855, 10000)  # west of Rainier, 10 km up (T408's measuring point)
SKY_AGREE_FAR_M = 30000  # the Horizon view's old reach: a name beyond it is one the view could not draw before T430


def _get_again(srv, path, timeout=60):
    """T453: a GET of the debug server asked once more when its answer breaks off (`IncompleteRead`, a reset: seen once in a
    sweep, the adb forward restored mid-answer); a GET changes nothing, so asking again is safe."""
    import http.client
    try:
        return srv.call("GET", path, timeout=timeout)
    except (http.client.IncompleteRead, http.client.HTTPException, ConnectionError, OSError) as e:
        print(f"[ui] GET {path.split('?')[0]}: {type(e).__name__}: {e}; asked again", file=sys.stderr)
        time.sleep(3)
        return srv.call("GET", path, timeout=timeout)


def _agree(srv, lat, lon, alt=None):
    """`GET /agree` at a point (its answer, the undocumented disagreements as `field: values`)."""
    q = f"/agree?lat={lat}&lon={lon}" + (f"&altM={alt}" if alt is not None else "")
    _, a = _get_again(srv, q, timeout=180)
    bad = [f"{d.get('field')}: {d.get('values')}" for d in (a or {}).get("disagreements") or [] if not d.get("documented")]
    return a or {}, bad


def _agree_brief(a):
    """The summary of a `GET /agree` answer. T454b: with what tells an elevation spread's cases apart (finding
    2026-12-05-sky-agree-flying-spread-over-tolerance-at-one-zoom): the readout's zooms (`unchecked`), its source and zoom
    (`readout`), the Horizon view's elevation zoom and the terrain read's answer (`terrain`: maps, online, complete, counts)."""
    un = a.get("unchecked") or {}
    ro = a.get("readout") or {}
    return {"ok": a.get("ok"), "aloft": a.get("aloft"), "undocumented": a.get("undocumented"), "ms": a.get("ms"),
            "disagreements": [{k: d.get(k) for k in ("field", "values", "reason")} for d in a.get("disagreements") or []],
            "names": {v: {k: (n or {}).get(k) for k in ("count", "tiles", "sources")} for v, n in (a.get("names") or {}).items()},
            "readoutZoom": un.get("readoutZoom"), "readoutHeldZoom": un.get("readoutHeldZoom"),
            "readout": {k: ro.get(k) for k in ("elevationM", "source", "zoom", "heldZoom")} if a.get("readout") else None,
            "horizonZoom": ((a.get("readings") or {}).get("horizon") or {}).get("elevationZoom"),
            "terrain": a.get("terrain")}


def _agree_fields(b):
    """T454b: the four fields of an `_agree_brief` a failure names (readoutZoom, readoutHeldZoom, readout.source, terrain)."""
    return (f"readoutZoom {b.get('readoutZoom')}, readoutHeldZoom {b.get('readoutHeldZoom')}, "
            f"readout.source {(b.get('readout') or {}).get('source')!r}, horizonZoom {b.get('horizonZoom')}, terrain {b.get('terrain')}")


# T453: the Mont Blanc pair is the step's fixture at mont-blanc (T430's verifier had it on the debug build): without it the
# Aiguille du Midi stands on the online DEM alone (z12 there), its far names hidden by the ridge the coarser ground draws, so
# the comparison of far names is not the one written. Found as T441's drive finds it (drive_pack: --drive-osm, by default
# out/montblanc-outdoors.pmtiles, which sweep.ps1 copies there) and pushed to the debug build's packs folder; missing, the
# step warns (`fixtureMissing`, as the sweep's meta.json `driveFixtureMissing`) and reports the mont-blanc far names as a note.
SKY_AGREE_PACK = "montblanc"
SKY_AGREE_FIXTURE = ("montblanc-outdoors.pmtiles", "montblanc-dem.pmtiles")


def sky_agree_fixture(dev, srv, args):
    """T453: the Mont Blanc pair on the debug build: {"pack", "pushed", "ready", "missing", "note"}. A pack already on the phone
    is used as it is; else the pair is pushed to the debug build's packs folder (removed again by sky_agree_fixture_off)."""
    name, dem, osm = drive_pack(args)
    p = pack_state(srv, SKY_AGREE_PACK)
    if p and (p.get("inUse") or p.get("usable")):
        return {"pack": SKY_AGREE_PACK, "pushed": False, "ready": True, "missing": [], "note": "already on the phone"}
    if name != SKY_AGREE_PACK or not dem:
        missing = [f for f, path in zip(SKY_AGREE_FIXTURE, (args.drive_osm, args.drive_dem)) if not (path and os.path.isfile(path))]
        return {"pack": None, "pushed": False, "ready": False, "missing": missing,
                "note": f"missing: {', '.join(missing)} (--drive-osm, --drive-dem; sweep.ps1 copies them into out\)"}
    ext = f"/sdcard/Android/data/{debug.DEBUG_PACKAGE}/files/packs"
    dev.shell("mkdir", "-p", ext, check_ok=False)
    for src, dst in ((osm, SKY_AGREE_FIXTURE[0]), (dem, SKY_AGREE_FIXTURE[1])):
        dev.adb("push", src, f"{ext}/{dst}", timeout=600)
    dev.shell(f"chmod a+rw {ext}/*", check_ok=False)
    srv.call("POST", "/reload")
    deadline = time.time() + 120
    while time.time() < deadline:
        p = pack_state(srv, SKY_AGREE_PACK)
        if p and p.get("usable"):
            return {"pack": SKY_AGREE_PACK, "pushed": True, "ready": True, "missing": [], "bytes": p.get("bytes")}
        time.sleep(2)
    return {"pack": SKY_AGREE_PACK, "pushed": True, "ready": False, "missing": [], "note": f"pushed but not usable: {(p or {}).get('errors')}"}


def sky_agree_fixture_off(dev, srv, fixture):
    """T453: the pair this step pushed removed again (a pack found on the phone stays)."""
    if not (fixture or {}).get("pushed"):
        return
    ext = f"/sdcard/Android/data/{debug.DEBUG_PACKAGE}/files/packs"
    dev.shell("rm", "-f", *[f"{ext}/{f}" for f in SKY_AGREE_FIXTURE], check_ok=False)
    srv.call("POST", "/reload")


def sky_agree_step(dev, args):
    """T430 (debug build, beside the release one): the view range set to 100 km and the device's fix replaced by a GPS fix at
    each place. Online: the Horizon view at the fix sweeps to 100 km (`horizon.rangeM`) and names peaks beyond 30 km; the
    Panorama there, aimed at the farthest of them it also names (a lens of 30, else 15 degrees), names it (frames `sky-agree-<place>-horizon`,
    `sky-agree-<place>-panorama`); its names read online (`work.peaks.purpose` `names`); `GET /agree` reads no undocumented
    disagreement. Then airplane mode (the cache warm from the online pass): `GET /agree` at both places again. Then Flying
    (the readout's activity) with a fix 10 km up west of Rainier: `GET /agree` aloft, every disagreement documented (T408's
    look-down, ADR 0060's limits). Always after: the network, the activity, the view range and the device's fixes put back, the
    views closed, the debug build stopped if it was not running, the release build back at Paradise. T453: the Mont Blanc
    pair pushed to the debug build first (sky_agree_fixture; missing: `fixtureMissing`, a warning, mont-blanc's far names a
    note); the Horizon view's far names are its drawn ones where it draws any, else the far peaks its read lists in sight
    (it draws its best-ranked names: near summits at the Aiguille du Midi), the lens aimed at the highest of them; the online
    names from the direct sources (the server found put back after)."""
    t0 = time.time()
    pkg = debug.DEBUG_PACKAGE
    if pkg not in dev.shell("pm", "list", "packages", pkg, check_ok=False):
        return fail(f"the debug build ({pkg}) is not installed on {args.serial}: the step reads the views through debug routes")
    exe = debug.adb_path()
    was_running = debug.app_pid(exe, args.serial, pkg) is not None
    lat0, lon0 = SKY_AGREE_AT["rainier"]
    uri = f"'dystopo://map?lat={lat0}&lon={lon0}&z=12'"
    dev.shell("am", "force-stop", pkg, check_ok=False)
    dev.shell("am", "start", "-W", "-a", "android.intent.action.VIEW", "-d", uri, "-n", debug.activity(pkg), timeout=60)
    port = args.port or _free_port()
    srv = DebugServer(port, args.serial)
    errors = []
    notes = []  # T453: what the missing fixture turns from an error into a note
    out = {"places": {}}
    before = {}
    direct_turned_on = False
    fixture = None
    try:
        _, st = _get_again(srv, "/settings")
        before = {k: (st or {}).get(k) for k in ("viewRange", "trackActivity")}
        # T453: the online names from the direct sources whatever server an earlier part left set (in a sweep the debug build
        # points at the sweep's live server, stopped by the time features-sky runs: the names read "noAnswer" and nothing past
        # the pack is named); the server and the direct sources found are put back after (T391's _restore_server).
        _, st_d = _get_again(srv, "/firstrun/direct")
        server_was = {"server": (st or {}).get("server") or "", "direct": bool((st_d or {}).get("enabled"))}
        out["direct"] = _use_direct(srv)
        if not out["direct"]:
            errors.append("the direct sources did not come into use")
        direct_turned_on = True
        out["fixture"] = fixture = sky_agree_fixture(dev, srv, args)  # T453
        if not fixture.get("ready"):
            out["fixtureMissing"] = fixture.get("missing") or [fixture.get("note")]
            print(f"[ui] sky-agree: WARNING: the Mont Blanc fixture is not on the debug build ({fixture.get('note')}); "
                  "mont-blanc's far names are a note, not a check", file=sys.stderr)
        srv.call("POST", "/settings?viewRange=100&trackActivity=foot")
        _, h0 = _get_again(srv, "/horizon")
        if (((h0 or {}).get("layers") or {}).get("peaks")) is not True:
            srv.call("POST", "/horizon?peaks=1")
        airplane(dev, False)
        for place, (lat, lon) in SKY_AGREE_AT.items():
            res = {}
            srv.call("POST", f"/location?lat={lat}&lon={lon}&accuracy=5&provider=gps")
            srv.call("POST", "/horizon/ui?open=0")
            srv.call("POST", "/horizon/ui?open=1")
            t1 = time.time()
            _, h = _get_again(srv, "/horizon?wait=240000", timeout=300)
            res["horizonS"] = round(time.time() - t1, 1)
            # T453: the online names unanswered (a fresh emulator's DNS, the source's backoff): the view opened again once,
            # after the fetcher's backoff, reported as `noAnswerRetried`.
            if (((h or {}).get("peaks") or {}).get("online") or {}).get("refusal") == "noAnswer":
                res["noAnswerRetried"] = (((h or {}).get("peaks") or {}).get("online") or {}).get("lastError")
                time.sleep(20)
                srv.call("POST", "/horizon/ui?open=0")
                srv.call("POST", "/horizon/ui?open=1")
                _, h = _get_again(srv, "/horizon?wait=240000", timeout=300)
            for _ in range(30):  # the names the plot drew (`named` is null, then 0, until it drew them)
                if ((h or {}).get("peaks") or {}).get("named"):
                    break
                time.sleep(1)
                _, h = _get_again(srv, "/horizon")
            hz = (h or {}).get("horizon") or {}
            res["rangeM"] = hz.get("rangeM")
            res["terrainLayers"] = hz.get("terrainLayers")
            peaks = (h or {}).get("peaks") or {}
            res["peaksRangeM"] = peaks.get("rangeM")
            far = sorted([p for p in peaks.get("peaks") or [] if p.get("named") and (p.get("distanceM") or 0) > SKY_AGREE_FAR_M],
                         key=lambda p: -(p.get("distanceM") or 0))
            res["horizonFarNamed"] = [(p.get("name"), round((p.get("distanceM") or 0) / 1000, 1), p.get("bearingDeg")) for p in far]
            res["horizonNamed"] = peaks.get("named")
            res["online"] = (peaks.get("online") or {}).get("fetched"), (peaks.get("online") or {}).get("fromCache"), (peaks.get("online") or {}).get("refusal")
            if res["rangeM"] != 100000:
                errors.append(f"{place}: the Horizon view's range is {res['rangeM']}, not the view range 100000")
            # T453: at mont-blanc without its fixture the far names are a note (the step's comparison needs the pack's ground).
            far_errors = notes if place == "mont-blanc" and not (fixture or {}).get("ready") else errors
            # T453: the Horizon view draws its best-ranked names; the check is that its read reaches past 30 km (far peaks listed
            # in sight), and the drawn ones are reported (`horizonFarNamed`).
            if not far and not any(p.get("inSight") and (p.get("distanceM") or 0) > SKY_AGREE_FAR_M for p in peaks.get("peaks") or []):
                far_errors.append(f"{place}: the Horizon view lists no peak in sight beyond {SKY_AGREE_FAR_M} m ({res['horizonNamed']} named)")
            time.sleep(1)
            res["horizonPng"] = dev.screencap(f"sky-agree-{place}-horizon")[0]
            # The Panorama there: the farthest of the Horizon view's far names that it lists too, aimed at.
            srv.call("POST", "/horizon/switch?to=panorama")
            t1 = time.time()
            _, pa = _get_again(srv, "/panorama?wait=240000", timeout=300)
            res["panoramaS"] = round(time.time() - t1, 1)
            work = (pa or {}).get("work") or {}
            res["panoramaPeaks"] = work.get("peaks")
            if ((work.get("peaks") or {}).get("purpose")) != "names":
                errors.append(f"{place}: the Panorama's names purpose is {(work.get('peaks') or {}).get('purpose')!r}, not 'names'")
            target = far[0] if far else None
            named = []
            for p in far:  # aimed at it, the lens narrowed until it has room for the name (a 60 degree lens names five)
                for fov in (30, 15, 8):
                    srv.call("POST", f"/panorama?bearing={p.get('bearingDeg')}&tilt=0&fov={fov}")
                    _, pa = _get_again(srv, "/panorama?wait=60000", timeout=120)
                    named = [n.get("name") for n in pano_names(pa)]
                    if p.get("name") in named:
                        break
                if p.get("name") in named:
                    target = p
                    res["panoramaFov"] = fov
                    break
            res["panoramaTarget"] = target and target.get("name")
            res["panoramaNamed"] = named
            if target is None or target.get("name") not in named:
                # The two views place their names by their own ranking and room (the plot's circle, the lens): where none of
                # the Horizon view's far names is drawn in the lens, a far peak the lens names must be one the Horizon view
                # lists in sight (the same names read), reported as `labelsDiffer`.
                listed = {p.get("name"): p for p in peaks.get("peaks") or [] if p.get("inSight") and (p.get("distanceM") or 0) > SKY_AGREE_FAR_M}
                # T453: where the Horizon view draws no far name (at mont-blanc with its pack it draws the ten best ranked, all
                # within 10 km of the Aiguille du Midi, while its read lists 177 far peaks in sight), the lens is aimed at the
                # highest of the far peaks it lists in sight instead; at most three bearings, a lens of 30 then 15 degrees.
                aims = far[-1:] if far else sorted(listed.values(), key=lambda p: -(p.get("eleM") or 0))[:3]
                lens_far, both, aimed = [], [], None
                for p in aims or [None]:
                    for fov in (30, 15):
                        if p is not None:
                            srv.call("POST", f"/panorama?bearing={p.get('bearingDeg')}&tilt=0&fov={fov}")
                        _, pa = _get_again(srv, "/panorama?wait=60000", timeout=120)
                        lens_far = [n.get("name") for n in pano_names(pa) if (n.get("distanceKm") or 0) * 1000 > SKY_AGREE_FAR_M]
                        both = [n for n in lens_far if n in listed]
                        aimed = p and {"name": p.get("name"), "bearingDeg": p.get("bearingDeg"), "fov": fov}
                        if both or p is None:
                            break
                    if both:
                        break
                res["labelsDiffer"] = {"horizonFarNamed": [p.get("name") for p in far], "horizonFarListed": len(listed), "aimed": aimed,
                                       "lensFar": lens_far, "listedByHorizon": both}
                if not both:
                    far_errors.append(f"{place}: the Panorama names none of the far peaks the Horizon view lists in sight ({len(listed)}; drawn {[p.get('name') for p in far][:6]}; the lens names {lens_far or named})")
            time.sleep(1)
            res["panoramaPng"] = dev.screencap(f"sky-agree-{place}-panorama")[0]
            srv.call("POST", "/horizon/switch?to=map")
            a, bad = _agree(srv, lat, lon)
            res["agreeOnline"] = _agree_brief(a)
            if bad or not a.get("ok"):
                errors.append(f"{place} online: /agree undocumented {bad}")
            out["places"][place] = res
        # Offline, the cache warm from the pass above.
        airplane(dev, True)
        t_net = time.time()
        while time.time() - t_net < 20:
            _, o = _get_again(srv, "/online")
            if ((o or {}).get("chip") or {}).get("network") is False:
                break
            time.sleep(0.5)
        time.sleep(2)  # TerrainRead's epoch reads the network at most once a second
        for place, (lat, lon) in SKY_AGREE_AT.items():
            a, bad = _agree(srv, lat, lon)
            out["places"][place]["agreeOffline"] = _agree_brief(a)
            if bad or not a.get("ok"):
                errors.append(f"{place} offline: /agree undocumented {bad}")
        airplane(dev, False)
        # Flying: the readout's activity and a fix 10 km up.
        alat, alon, alt = SKY_AGREE_ALOFT
        srv.call("POST", "/settings?trackActivity=air")
        srv.call("POST", f"/location?lat={alat}&lon={alon}&accuracy=5&provider=gps&altM={alt}")
        time.sleep(1)
        a, bad = _agree(srv, alat, alon)
        out["agreeFlying"] = _agree_brief(a)
        if a.get("aloft") is not True:
            errors.append(f"Flying: /agree does not stand aloft at {alt} m: {out['agreeFlying']}")
        if bad or not a.get("ok"):
            errors.append(f"Flying: /agree undocumented {bad} ({_agree_fields(out['agreeFlying'])})")  # T454b
    finally:
        try:
            airplane(dev, False)
            srv.call("POST", "/location?device=1")
            srv.call("POST", "/horizon/switch?to=map")
            srv.call("POST", "/horizon/ui?open=0")
            q = "&".join(f"{k}={v}" for k, v in before.items() if v is not None)
            if q:
                srv.call("POST", f"/settings?{q}")
            if direct_turned_on:
                _restore_server(srv, server_was)  # T453
            sky_agree_fixture_off(dev, srv, fixture)  # T453
        except Exception as e:  # reported by the checks above; never raised over the result
            print(f"[ui] sky-agree cleanup: {type(e).__name__}: {e}", file=sys.stderr)
        if not was_running:
            dev.shell("am", "force-stop", pkg, check_ok=False)
        if not args.port:
            dev.adb("forward", "--remove", f"tcp:{port}", check_ok=False)
        open_map(dev, *PARADISE, 13)
    first = next(iter(out["places"].values()), {})
    return {"ok": not errors, **out, "png": first.get("horizonPng"), "seconds": round(time.time() - t0, 1),
            **({"notes": notes} if notes else {}), **({"error": "; ".join(errors)} if errors else {})}
# end T430


# T431
# --- features-sky: settings shown in two places agree (T431, ADR 0078 §5), on the debug build -------------------------
# The owner, 2026-12-02: "The literal button on the settings page didn't update when clicked" (Show flights). For each
# setting the audit of 2026-12-02 found shown or changed in two places, the step flips it in Settings by taps and reads the
# other place, then flips it there (where it is a control) and reads the Settings row; a route's change must show in an
# open Settings page. Every value is put back. The rows and the mirrors are read from GET /semantics (a row's choice by its
# `selected`), the layout and the views' routes.
MIRROR_SETTLE_S = 6.0  # the longest a row or a mirror may take to follow a change (polled every 0.4 s)
SHOW_FLIGHTS_ROW = "Show flights"  # options/MapOptionsSection.kt SHOW_FLIGHTS
ON_OFF = ("On", "Off")
ACTIVITY_LABELS = ("On foot", "Bike", "Car or bus", "Train", "Boat", "Flying")  # tracking/ActivityPicker.kt RecordingProfiles.label
SKY_PLOT_LABELS = ("Follow the phone", "North up")  # gnss/GnssText.kt FOLLOW_PHONE, NORTH_UP


def sem_nodes(srv):
    """The merged semantics of the app's windows in drawn order (`GET /semantics?tree=merged`), and the screen's size. A
    dropped connection (seen once while a sky view was closing) is asked again, twice."""
    for attempt in range(3):
        try:
            _, j = srv.call("GET", "/semantics?tree=merged")
            break
        except (urllib.error.URLError, ConnectionError, OSError) as e:
            if attempt == 2:
                raise
            print(f"[ui] GET /semantics: {type(e).__name__}; asking again", file=sys.stderr)
            time.sleep(1)
    wins = (j or {}).get("windows") or []
    return [n for w in wins for n in (w.get("merged") or [])], (j or {}).get("screenPx") or [1080, 2400]


def row_choices(nodes, label, choices):
    """A Settings row's choices after its label (the node whose text is [label]): `{choice text: node}`, the first node of
    each of [choices] after the label and before the next row's label (a short text that is not clickable and not a
    choice); {} when the label is not in the tree."""
    out = {}
    start = next((i for i, n in enumerate(nodes) if n.get("text") == label), None)
    if start is None:
        return out
    for n in nodes[start + 1:]:
        t = n.get("text")
        if t in choices and t not in out:
            out[t] = n
            if len(out) == len(choices):
                break
        elif t and out and not n.get("clickable") and t not in choices and len(t) < 40:
            break  # the next row's label
    return out


def row_value(nodes, label, choices):
    """The one selected choice of a Settings row, or None (none or two selected, or the row not in the tree)."""
    on = [t for t, n in row_choices(nodes, label, choices).items() if n.get("selected")]
    return on[0] if len(on) == 1 else None


def tagged(nodes, tag):
    """The node carrying test tag [tag] (a `Modifier.control` id), or None."""
    return next((n for n in nodes if n.get("testTag") == tag), None)


def _on_screen(n, screen_px, top=0.0):
    b = n.get("boundsPx") or [0, 0, 0, 0]
    return b[2] > b[0] and b[3] - b[1] >= 60 and b[1] >= screen_px[1] * top and b[3] <= screen_px[1] * 0.97


def tap_node(dev, n):
    b = n["boundsPx"]
    dev.shell("input", "tap", str((b[0] + b[2]) // 2), str((b[1] + b[3]) // 2))


# T490: since T470 Settings is a full-window screen and a page's rows scroll under its header row ("‹ Settings" or
# "Settings", and Close) from just below it; the 0.3 of the screen's height tap_row_choice kept clear was the bottom
# sheet's header, and a page's first row (Display's Units) lies above it and cannot scroll down to it.
SETTINGS_TITLES = ("‹ Settings", "Settings")  # SettingsScreen.kt's header: HeaderLink on a page, the bold title on the list
SHEET_TOP = 0.3  # the bound before T470, kept for a tree with no Settings header


def settings_page_top(nodes, screen_px):
    """The open Settings screen's header bottom (px): its title and the Close on the same row, among the nodes drawn after
    the screen's own (`settingsScreen`, when the tree has it), so neither the map's controls under it nor the gear count.
    [SHEET_TOP] of the screen's height when no header is found. The index of the screen's node (-1 without one) second."""
    start = next((i for i, x in enumerate(nodes) if x.get("testTag") == "settingsScreen"), None)
    mine = nodes[start + 1:] if start is not None else nodes

    def box(x):
        b = x.get("boundsPx") or [0, 0, 0, 0]
        return b if b[2] > b[0] and b[3] > b[1] else None

    titles = [x for x in mine if x.get("text") in SETTINGS_TITLES and x.get("testTag") != "settingsGear" and box(x)
              and box(x)[1] < screen_px[1] * SHEET_TOP]  # the header row is at the top; a card's "Settings" lower down is not it
    if not titles:
        return screen_px[1] * SHEET_TOP, -1 if start is None else start
    tb = min((box(x) for x in titles), key=lambda b: b[1])
    bottom = tb[3]
    for x in mine:
        b = box(x)
        if x.get("text") == "Close" and b and b[1] < tb[3] and tb[1] < b[3]:  # beside the title, on its row
            bottom = max(bottom, b[3])
    return bottom, -1 if start is None else start


def wholly_shown(n, top_px, screen_px):
    """A node wholly on screen below [top_px]: its clipped bounds start at or under it, end above the bottom 3 percent, and
    (where `GET /semantics` gives `sizePx`, the node's unclipped size) its whole height, within 2 px, so a row cut by the
    page's scroll edge does not count; else at least 60 px tall, as [_on_screen]. (The width is not judged: vertical
    swipes cannot bring a choice cut by a row's own horizontal scroll whole, and its drawn part takes the tap.)"""
    b = (n or {}).get("boundsPx") or [0, 0, 0, 0]
    if not (b[2] > b[0] and b[1] >= top_px - 1 and b[3] <= screen_px[1] * 0.97):
        return False
    size = n.get("sizePx")
    if size:
        return abs((b[3] - b[1]) - size[1]) <= 2
    return b[3] - b[1] >= 60
# end T490


def tap_row_choice(dev, srv, label, choices, choice, swipes=24):
    """Scrolls the open Settings page until [label]'s [choice] is wholly on screen below the header, then taps it. True
    when tapped. (T490: the header's bottom from the tree, [settings_page_top], where the sheet's 0.3 of the height was.)"""
    for _ in range(swipes):
        nodes, scr = sem_nodes(srv)
        top, start = settings_page_top(nodes, scr)
        n = row_choices(nodes, label, choices).get(choice)
        if n and wholly_shown(n, top, scr):
            tap_node(dev, n)
            return True
        w, h = scr[0], scr[1]
        b = (n or {}).get("boundsPx") or [0, 0, 0, 0]
        if n and b[2] > b[0] and b[3] > b[1]:
            # Drawn but not whole: in the page's upper half it is under the header or cut by the scroll's top (bring it
            # down a little), in its lower half cut by the bottom (scroll on).
            up = (b[1] + b[3]) / 2 > (top + h) / 2
        else:
            # Not drawn: before the first drawn text (scroll back) or after it (scroll on).
            at = next((i for i, x in enumerate(nodes) if x.get("text") == label), None)
            drawn = [i for i, x in enumerate(nodes) if i > start and (x.get("boundsPx") or [0, 0, 0, 0])[3] > top and x.get("text")]
            up = not (at is not None and drawn and at < drawn[0])
        if up:
            dev.shell("input", "swipe", str(w // 2), str(h * 85 // 100), str(w // 2), str(h * 55 // 100), "400")
        else:
            dev.shell("input", "swipe", str(w // 2), str(h * 55 // 100), str(w // 2), str(h * 85 // 100), "400")
        time.sleep(0.8)
    return False


def _sky_node(nodes, text):
    """The sky view's own clickable node with [text]: not the map's controls, which stay in the tree under a sky view
    (the map's Flights toggle says "✓ Flights" too)."""
    return next((x for x in nodes if x.get("text") == text and x.get("clickable") and x.get("testTag") not in MAP_CHROME_TAGS), None)


MAP_CHROME_TAGS = ("flightsToggle", "activityChip", "routesChip", "trackBar")


def tap_visible_text(dev, srv, text, tries=10):
    """Scrolls the screen (a sky view's page) until its clickable node whose text is [text] ([_sky_node]) is wholly on
    screen, then taps it. True when tapped. (A tap on a node scrolled out of sight lands on whatever is drawn there: a
    plane once, and the map's own toggle sits in the tree under the view.)"""
    for _ in range(tries):
        ns, scr = sem_nodes(srv)
        n = _sky_node(ns, text)
        if n is None:
            return False
        if _on_screen(n, scr, 0.05):
            tap_node(dev, n)
            return True
        b = n.get("boundsPx") or [0, 0, 0, 0]
        w, h = scr[0], scr[1]
        if b[2] > b[0] and b[1] < h * 0.05:
            dev.shell("input", "swipe", str(w // 2), str(h * 6 // 10), str(w // 2), str(h * 8 // 10), "400")
        else:
            dev.shell("input", "swipe", str(w // 2), str(h * 8 // 10), str(w // 2), str(h * 6 // 10), "400")
        time.sleep(0.8)
    return False


def until(read, want, seconds=MIRROR_SETTLE_S):
    """Polls [read]() until it equals [want] or [seconds] pass; the last value read (a read whose connection dropped
    counts as None and is polled again)."""
    def safe():
        try:
            return read()
        except (urllib.error.URLError, ConnectionError, OSError) as e:
            print(f"[ui] settings-mirrors read: {type(e).__name__}: {e}", file=sys.stderr)
            return None
    end = time.time() + seconds
    v = safe()
    while v != want and time.time() < end:
        time.sleep(0.4)
        v = safe()
    return v


def open_group(srv, group):
    srv.call("POST", f"/settings/open?group={group}")
    time.sleep(1.2)


def close_settings(srv):
    srv.call("POST", "/settings/ui?open=0")
    time.sleep(0.8)


def settings_now(srv):
    return srv.call("GET", "/settings")[1] or {}


def _flights_mirrors(dev, srv, out, errors):
    """Show flights: the Settings row, the map's Flights toggle and the sky views' Flights button, each flipped from the
    others; a route's change in the open page; Show on with Flight tracking off turns tracking on. Frames
    `mirrors-flights-row-before` and `-after` (the row before and after a tap on Off), `mirrors-flights-toggle` (the map's
    toggle tapped on), `mirrors-flights-sky` (the Horizon view's button tapped off)."""
    srv.call("POST", "/settings?aircraft=1&mapFlights=1")
    row = lambda: row_value(sem_nodes(srv)[0], SHOW_FLIGHTS_ROW, ON_OFF)
    toggle = lambda: ((srv.call("GET", "/aircraft")[1] or {}).get("toggle") or {}).get("on")
    sky = lambda: (((srv.call("GET", "/horizon")[1] or {}).get("layers")) or {}).get("flights")
    # 1. The Settings row Off by a tap: the row itself at once, then the map's toggle and the sky views.
    open_group(srv, "map")
    if not tap_row_choice(dev, srv, SHOW_FLIGHTS_ROW, ON_OFF, "On"):  # brings the row on screen (On is chosen: no change)
        errors.append("Settings > Map options: the Show flights row was not reached")
        return
    time.sleep(0.8)
    out["flightsRowBefore"] = row()
    out["flightsRowBeforePng"] = dev.screencap("mirrors-flights-row-before")[0]
    t0 = time.time()
    tap_row_choice(dev, srv, SHOW_FLIGHTS_ROW, ON_OFF, "Off")
    got = until(row, "Off")
    out["flightsRowFollowS"] = round(time.time() - t0, 1)
    out["flightsRowAfter"] = got
    out["flightsRowAfterPng"] = dev.screencap("mirrors-flights-row-after")[0]
    if got != "Off":
        errors.append(f"the Show flights row reads {got!r} after a tap on Off")
    if until(toggle, False) is not False:
        errors.append("the map's Flights toggle did not follow the Settings row to off")
    if until(sky, False) is not False:
        errors.append("the sky views' Flights did not follow the Settings row to off")
    close_settings(srv)
    # 2. The map's toggle on by a tap: the row reads On.
    n = None
    end = time.time() + MIRROR_SETTLE_S
    while n is None and time.time() < end:
        n = tagged(sem_nodes(srv)[0], "flightsToggle")
        if n is None:
            time.sleep(0.4)
    if not n:
        errors.append("no Flights toggle on the map while Flight tracking is on")
    else:
        out["flightsToggleOff"] = {k: n.get(k) for k in ("text", "role", "toggle", "stateDescription", "contentDescription", "sizePx")}
        tap_node(dev, n)
        if until(toggle, True) is not True:
            errors.append("the map's Flights toggle did not turn on when tapped")
        time.sleep(0.8)
        n2 = tagged(sem_nodes(srv)[0], "flightsToggle") or {}
        out["flightsToggleOn"] = {k: n2.get(k) for k in ("text", "role", "toggle", "stateDescription", "contentDescription", "sizePx")}
        out["flightsTogglePng"] = dev.screencap("mirrors-flights-toggle")[0]
        open_group(srv, "map")
        if until(row, "On") != "On":
            errors.append("the Show flights row did not follow the map's toggle to on")
        close_settings(srv)
    # 3. The sky views' Flights button off by a tap (the Horizon view): the map's toggle and the row read off.
    srv.call("POST", "/horizon/switch?to=horizon")
    chip = None
    end = time.time() + 8
    while chip is None and time.time() < end:
        time.sleep(1)
        chip = _sky_node(sem_nodes(srv)[0], "✓ Flights")
    if not chip:
        errors.append("no ticked Flights button in the Horizon view")
    elif not tap_visible_text(dev, srv, "✓ Flights"):
        errors.append("the Horizon view's ticked Flights button was not brought on screen")
    else:
        if until(sky, False) is not False:
            errors.append("the Horizon view's Flights button did not turn the key off")
        time.sleep(1)
        out["flightsSkyPng"] = dev.screencap("mirrors-flights-sky")[0]
    srv.call("POST", "/horizon/switch?to=map")
    time.sleep(1.5)
    if until(toggle, False) is not False:
        errors.append("the map's Flights toggle did not follow the sky views' button to off")
    open_group(srv, "map")
    if until(row, "Off") != "Off":
        errors.append("the Show flights row did not follow the sky views' button to off")
    # 4. A route's change shows in the open page.
    srv.call("POST", "/settings?mapFlights=1")
    if until(row, "On") != "On":
        errors.append("POST /settings?mapFlights=1 did not show in the open Settings page")
    srv.call("POST", "/aircraft?map=0&wait=0")
    if until(row, "Off") != "Off":
        errors.append("POST /aircraft?map=0 did not show in the open Settings page")
    # 5. Show on with Flight tracking off: tracking comes on.
    srv.call("POST", "/settings?aircraft=0&mapFlights=1")
    if until(row, "Off") != "Off":
        errors.append("the Show flights row does not read Off with Flight tracking off")
    tap_row_choice(dev, srv, SHOW_FLIGHTS_ROW, ON_OFF, "On")
    if until(lambda: settings_now(srv).get("aircraft"), True) is not True:
        errors.append("Show flights On with Flight tracking off did not turn Flight tracking on")
    if until(row, "On") != "On":
        errors.append("the Show flights row does not read On once it turned Flight tracking on")
    close_settings(srv)


def _row_mirror(dev, srv, out, errors, name, group, label, choices, a, b, mirror, flip=None):
    """One pair: the row [label] in Settings > [group] set to [a] by a tap, and [mirror]() must read [a]; then [b], by
    [flip](b) on the mirror where it is a control, else by a tap on the row, and the row and the mirror read [b]."""
    row = lambda: row_value(sem_nodes(srv)[0], label, choices)
    rec = {"group": group, "row": label}
    open_group(srv, group)
    if not tap_row_choice(dev, srv, label, choices, a):
        errors.append(f"{name}: Settings row {label!r} not reached")
        out[name] = rec
        close_settings(srv)
        return
    rec["rowA"] = until(row, a)
    close_settings(srv)
    rec["mirrorA"] = until(mirror, a)
    if rec["rowA"] != a or rec["mirrorA"] != a:
        errors.append(f"{name}: row {rec['rowA']!r}, mirror {rec['mirrorA']!r} after the row was set to {a!r}")
    if flip:
        flip(b)
        rec["flippedBy"] = "mirror"
    else:
        open_group(srv, group)
        tap_row_choice(dev, srv, label, choices, b)
        close_settings(srv)
        rec["flippedBy"] = "row"
    rec["mirrorB"] = until(mirror, b)
    open_group(srv, group)
    rec["rowB"] = until(row, b)
    close_settings(srv)
    if rec["rowB"] != b or rec["mirrorB"] != b:
        errors.append(f"{name}: row {rec['rowB']!r}, mirror {rec['mirrorB']!r} after it was set to {b!r} from the {rec['flippedBy']}")
    out[name] = rec


# T515: Peak names in its three places, the Settings row, the Horizon pane's line and the Panorama's Layers panel.
PEAK_NAMES_ROW = "Peak names"  # horizon/HorizonScreen.kt PeakNamesText.LABEL
PEAK_NAMES_LABELS = ("Fewer", "Normal", "More")  # PeakNamesText.label, in NameLevel order
PEAK_NAMES_KEYS = ("fewer", "normal", "more")  # NameLevel.key


def peak_names_chosen(nodes):
    """T515, pure: the chosen segment of the Peak names control in [nodes] (`peakNames.<key>` tags, `selected`), as its
    label, or None (none drawn, or not exactly one chosen)."""
    on = [PEAK_NAMES_LABELS[PEAK_NAMES_KEYS.index(k)] for k in PEAK_NAMES_KEYS
          if any(n.get("testTag") == f"peakNames.{k}" and n.get("selected") for n in nodes)]
    return on[0] if len(on) == 1 else None


def tap_tag_visible(dev, srv, tag, tries=10):
    """T515: scrolls the sky view's pane until the node tagged [tag] is wholly on screen ([_on_screen]), then taps it. True
    when tapped."""
    for _ in range(tries):
        ns, scr = sem_nodes(srv)
        n = tagged(ns, tag)
        if n is None:
            return False
        if _on_screen(n, scr, 0.05):
            tap_node(dev, n)
            return True
        b = n.get("boundsPx") or [0, 0, 0, 0]
        w, h = scr[0], scr[1]
        if b[2] > b[0] and b[1] < h * 0.05:
            dev.shell("input", "swipe", str(w // 2), str(h * 6 // 10), str(w // 2), str(h * 8 // 10), "400")
        else:
            dev.shell("input", "swipe", str(w // 2), str(h * 8 // 10), str(w // 2), str(h * 6 // 10), "400")
        time.sleep(0.8)
    return False


def _in_sky(srv, view, fn):
    """T515: [fn]() with sky view [view] open (the Panorama with its Layers panel open), the map back after."""
    srv.call("POST", f"/horizon/switch?to={view}", timeout=30)
    time.sleep(2.5)
    if view == "panorama":
        srv.call("POST", "/panorama?layers=1")
        time.sleep(1.2)
    try:
        return fn()
    finally:
        if view == "panorama":
            srv.call("POST", "/panorama?layers=0")
        srv.call("POST", "/horizon/switch?to=map")
        time.sleep(1.2)


def _peak_names_mirrors(dev, srv, out, errors):
    """T515: Peak names (`skyPeakNames`) agrees in its three places, flipped from each: the Settings row to Fewer (the
    Horizon pane and the Panorama's Layers panel read Fewer), the Horizon pane's More (the row and the panel read More),
    the panel's Normal (the row and the pane read Normal). Peaks on throughout."""
    srv.call("POST", "/settings?horizonPeaks=1")
    row = lambda: row_value(sem_nodes(srv)[0], PEAK_NAMES_ROW, PEAK_NAMES_LABELS)
    horizon = lambda: _in_sky(srv, "horizon", lambda: until(lambda: peak_names_chosen(sem_nodes(srv)[0]), want, 4))
    panorama = lambda: _in_sky(srv, "panorama", lambda: until(lambda: peak_names_chosen(sem_nodes(srv)[0]), want, 4))
    rec = {}
    # 1. The row.
    want = "Fewer"
    open_group(srv, "navigation")
    if not tap_row_choice(dev, srv, PEAK_NAMES_ROW, PEAK_NAMES_LABELS, want):
        errors.append("peakNames: the Settings row was not reached")
        close_settings(srv)
        out["peakNames"] = rec
        return
    rec["row"] = {"row": until(row, want)}
    close_settings(srv)
    rec["row"].update({"horizon": horizon(), "panorama": panorama()})
    # 2. The Horizon pane's control.
    want = "More"
    def tap_in(view, key):
        return _in_sky(srv, view, lambda: (tap_tag_visible(dev, srv, f"peakNames.{key}"), time.sleep(1.2))[0])
    tapped = tap_in("horizon", "more")
    open_group(srv, "navigation")
    rec["horizon"] = {"tapped": tapped, "row": until(row, want)}
    close_settings(srv)
    rec["horizon"]["panorama"] = panorama()
    # 3. The Panorama's Layers panel.
    want = "Normal"
    tapped = tap_in("panorama", "normal")
    open_group(srv, "navigation")
    rec["panorama"] = {"tapped": tapped, "row": until(row, want)}
    close_settings(srv)
    rec["panorama"]["horizon"] = horizon()
    for by, want in (("row", "Fewer"), ("horizon", "More"), ("panorama", "Normal")):
        bad = {k: v for k, v in rec[by].items() if k != "tapped" and v != want}
        if bad or rec[by].get("tapped") is False:
            errors.append(f"peakNames: set to {want} from the {by}, the others read {rec[by]}")
    out["peakNames"] = rec
# end T515


def settings_mirrors_step(dev, args):
    """T431 (ADR 0078 §5): every setting shown in two places agrees, flipped from either (the audit of 2026-12-02). On the
    debug build (beside the release one) at Paradise: Show flights (the Settings row, the map's Flights toggle and the sky
    views' Flights button, each flipped from the others; a route's change in the open page; On with tracking off turns it
    on), Keep north up (the row and the lock button, flipped from the button), Position button (the row and the buttons
    drawn), Readout bar (the row and the strip), Scale bar: Both units and Show zoom level (the rows and the scale bar),
    Recording: Activity (the row and the activity chip), Units (the row and the readout's unit), Sky plot (the row and the
    Horizon view's choice, flipped there), More detail from online (a route's change in the open Sources page), (T515)
    Peak names (the row, the Horizon pane and the Panorama's Layers panel, each flipped from the others) and (T526) Busy
    roads (one place: a route's change in the open page, the row's tap in `GET /settings`) and (T548) Water in the sky
    views (the row and the Water button in the Horizon pane, the Panorama's Layers panel and the List). Red on
    any mismatch; every value put back; the release build back at Paradise."""
    t0 = time.time()
    pkg = debug.DEBUG_PACKAGE
    if pkg not in dev.shell("pm", "list", "packages", pkg, check_ok=False):
        return fail(f"the debug build ({pkg}) is not installed on {args.serial}: the step reads the rows through debug routes")
    exe = debug.adb_path()
    was_running = debug.app_pid(exe, args.serial, pkg) is not None
    lat, lon = PARADISE
    uri = f"'dystopo://map?lat={lat}&lon={lon}&z=13'"
    dev.shell("am", "force-stop", pkg, check_ok=False)
    dev.shell("am", "start", "-W", "-a", "android.intent.action.VIEW", "-d", uri, "-n", debug.activity(pkg), timeout=60)
    port = args.port or _free_port()
    srv = DebugServer(port, args.serial)
    errors, out = [], {}
    keys = ("aircraft", "mapFlights", "orientationLock", "mapControls", "readoutBar", "trackActivity", "skyPlot", "units", "onlineDetail",
            "skyPeakNames", "horizonPeaks", "busyRoads", "skyWater")  # T515; T526; T548
    before = {}
    both_before = zoom_before = None
    try:
        time.sleep(3)
        st = settings_now(srv)
        before = {k: st.get(k) for k in keys}
        _, sb = srv.call("GET", "/scalebar")
        both_before = (sb or {}).get("bothUnits")
        zoom_before = ((sb or {}).get("zoomLabel") or {}).get("on")
        _flights_mirrors(dev, srv, out, errors)
        nodes_of = lambda: sem_nodes(srv)[0]
        # Keep north up and the lock button (three buttons), flipped from the button.
        srv.call("POST", "/settings?mapControls=3")
        lock = lambda: {"Locked": "On", "Unlocked": "Off"}.get((tagged(nodes_of(), "lockButton") or {}).get("stateDescription"))

        def tap_lock(_b):
            n = tagged(nodes_of(), "lockButton")
            if n:
                tap_node(dev, n)
        _row_mirror(dev, srv, out, errors, "orientationLock", "map", "Keep north up", ON_OFF, "On", "Off", lock, tap_lock)
        # Position button: the buttons drawn.
        buttons = ("1 button", "2 buttons", "3 buttons")
        drawn = lambda: buttons[sum(1 for t in ("positionButton", "orientationButton", "lockButton") if tagged(nodes_of(), t)) - 1]
        _row_mirror(dev, srv, out, errors, "mapControls", "map", "Position button", buttons, "2 buttons", "3 buttons", drawn)
        # Readout bar: the strip.
        strip = lambda: "On" if tagged(nodes_of(), "readoutStrip") else "Off"
        _row_mirror(dev, srv, out, errors, "readoutBar", "navigation", "Readout bar", ON_OFF, "Off", "On", strip)
        # Scale bar: Both units and Show zoom level, read from the scale bar.
        both = lambda: "On" if (srv.call("GET", "/scalebar")[1] or {}).get("bothUnits") else "Off"
        _row_mirror(dev, srv, out, errors, "scaleBarBoth", "map", "Scale bar: Both units", ON_OFF, "On", "Off", both)
        zoom = lambda: "On" if any(re.match(r"^z\d", x.get("text") or "") for x in nodes_of()) else "Off"
        _row_mirror(dev, srv, out, errors, "showZoom", "map", "Show zoom level", ON_OFF, "Off", "On", zoom)
        # Recording: Activity and the activity chip.
        chip = lambda: (tagged(nodes_of(), "activityChip") or {}).get("text")
        _row_mirror(dev, srv, out, errors, "trackActivity", "navigation", "Recording: Activity", ACTIVITY_LABELS, "Bike", "On foot", chip)

        # Units and the readout strip's unit.
        def unit():
            m = re.search(r"elevation [\d,.\-]+ (ft|m)\b", (tagged(nodes_of(), "readoutStrip") or {}).get("contentDescription") or "")
            return {"ft": "Feet", "m": "Metres"}.get(m.group(1)) if m else None
        _row_mirror(dev, srv, out, errors, "units", "display", "Units", ("Feet", "Metres"), "Metres", "Feet", unit)

        # Sky plot and the Horizon view's choice, flipped there.
        def in_horizon(fn):
            srv.call("POST", "/horizon/switch?to=horizon")
            time.sleep(2.5)
            try:
                return fn()
            finally:
                srv.call("POST", "/horizon/switch?to=map")
                time.sleep(1.2)

        def sky_read():
            sel = [x.get("text") for x in nodes_of() if x.get("text") in SKY_PLOT_LABELS and x.get("selected") and x.get("clickable")]
            return sel[0] if len(sel) == 1 else None

        def flip_sky(b):
            def tap():
                if tap_visible_text(dev, srv, b):
                    time.sleep(1)
            in_horizon(tap)
        _row_mirror(dev, srv, out, errors, "skyPlot", "navigation", "Sky plot", SKY_PLOT_LABELS, "North up", "Follow the phone",
                    lambda: in_horizon(sky_read), flip_sky)
        # More detail from online: a route's change shows in the open Sources page (Data and storage).
        detail = lambda: row_value(nodes_of(), "More detail from online", ON_OFF)
        open_group(srv, "data")
        for v, want in ((0, "Off"), (1, "On")):
            srv.call("POST", f"/settings?onlineDetail={v}")
            got = until(detail, want)
            out.setdefault("onlineDetail", []).append(got)
            if got != want:
                errors.append(f"POST /settings?onlineDetail={v}: the open Sources page reads {got!r}")
        close_settings(srv)
        _peak_names_mirrors(dev, srv, out, errors)  # T515
        _busy_roads_mirrors(dev, srv, out, errors)  # T526
        _sky_water_mirrors(dev, srv, out, errors)  # T548
        out["night"] = "one place: Settings > Map options (the map's colours follow it; no other control)"
    finally:
        try:
            close_settings(srv)
            srv.call("POST", "/horizon/switch?to=map")
            srv.call("POST", "/aircraft?select=none")
            put = {k: v for k, v in before.items() if v is not None}
            if put:
                q = "&".join(f"{k}={urllib.parse.quote(str(int(v) if isinstance(v, bool) else v), safe='')}" for k, v in put.items())
                srv.call("POST", "/settings?" + q)
            if both_before is not None:
                srv.call("POST", f"/scalebar?both={'on' if both_before else 'off'}")
            if zoom_before is not None:
                srv.call("POST", f"/scalebar?zoom={'on' if zoom_before else 'off'}")
        except Exception as e:  # reported by the checks above; never raised over the result
            print(f"[ui] settings-mirrors cleanup: {type(e).__name__}: {e}", file=sys.stderr)
        if not was_running:
            dev.shell("am", "force-stop", pkg, check_ok=False)
        if not args.port:
            dev.adb("forward", "--remove", f"tcp:{port}", check_ok=False)
        if f"package:{PACKAGE}" in dev.shell("pm", "list", "packages", PACKAGE, check_ok=False).split():
            open_map(dev, *PARADISE, 13)
    return {"ok": not errors, **out, "png": out.get("flightsRowAfterPng"), "seconds": round(time.time() - t0, 1),
            **({"error": "; ".join(errors)} if errors else {})}
# end T431


# T439
# --- features: place search reads the map viewed earlier, the tile cache (T439, ADR 0077; the owner's "Add tiles from browsing") --
# On the wave's fixture (T377's: the Rainier pack off, a drawn area around Paradise kept as tiles, the online source a server that
# never answers): the pack's vector tiles of a box in the north-west of areas.json `rainier`, outside the fixture's area, are put
# in the tile cache as the map keeps the tiles it showed (`POST /search/fixture/viewed`, nothing fetched); in airplane mode
# `GET /search` there finds a place from them with `source: cache` while the coverage stays `tiles-only` (a cache hit does not
# count in search's coverage), `GET /agree` names `cache` among search's members, and the box's row reads "map viewed earlier"
# (`search-cache`); then the tiles are evicted (`DELETE /search/fixture/viewed`) and the index, checked again, no longer finds it.
SEARCH_CACHE_BBOX = "-121.86,46.90,-121.80,46.93"  # Mowich Lake to Spray Park, inside areas.json rainier, north of the fixture's ring
SEARCH_CACHE_AT = (46.913, -121.835)
SEARCH_CACHE_QUERIES = ("Mowich Lake", "Spray Park", "Eunice Lake", "Mowich", "Spray")  # the first whose hit is the cache's
SEARCH_CACHE_ROW = r"map viewed earlier"  # CacheTiles.NAME in a result row


def _wait_gone(dev, pattern, timeout):
    """T439: waits until nothing on screen matches [pattern] (or the time is up); whether it went."""
    deadline = time.time() + timeout
    while True:
        nodes = dev.nodes()
        if not dev.find(pattern, nodes):
            return True
        if time.time() >= deadline:
            return False
        time.sleep(0.5)


def _cache_status(srv, until=None, timeout=120):
    """T439: `GET /search/status` `index.cache` once it is no longer busy and [until] (a predicate on it) holds, or the time is up."""
    deadline = time.time() + timeout
    while True:
        _, st = srv.call("GET", "/search/status")
        c = ((st or {}).get("index") or {}).get("cache") or {}
        if c.get("status") in ("ready", "error", "refused") and (until is None or until(c)) or time.time() >= deadline:
            return c, (st or {}).get("index") or {}
        time.sleep(1)


def _cache_search(srv, q, lat, lon, timeout=60):
    """T439: `GET /search` until it answers 200 (503 while no index is ready)."""
    deadline = time.time() + timeout
    while True:
        code, r = srv.call("GET", f"/search?q={urllib.parse.quote(q)}&lat={lat}&lon={lon}&limit=20")
        if code != 503 or time.time() >= deadline:
            return code, r or {}
        time.sleep(1)


def search_cache_step(dev, args):
    """T439: search finds a place in tiles viewed earlier outside every downloaded area, offline (see the block's comment)."""
    lat, lon = SEARCH_CACHE_AT
    keys = ("status", "tilesPresent", "presentByZoom", "skippedForAreas", "entries", "fingerprint", "indexFingerprint", "buildMs", "loadMs",
            "rebuildReason", "checks", "stale", "indexedZooms", "peakHeapBytes")

    def body(fx):
        srv, pack = fx["srv"], fx["pack"]
        errors = []
        out = {"pack": pack, "area": {k: fx["area"].get(k) for k in ("id", "copied")}}
        code, seeded = srv.call("POST", f"/search/fixture/viewed?pack={urllib.parse.quote(pack)}&bbox={SEARCH_CACHE_BBOX}&zooms=8,9,10,11,12,13,14")
        out["seeded"] = {k: (seeded or {}).get(k) for k in ("copied", "tiles", "bytes", "ms", "prefix")} if code == 200 else {"code": code, "error": seeded}
        if code != 200:
            return fail(f"POST /search/fixture/viewed: {code} {seeded}")
        try:
            airplane(dev, True)
            srv.call("POST", "/search/recheck")
            cache, index = _cache_status(srv, lambda c: (c.get("tilesPresent") or 0) > 0 and c.get("fingerprint") == c.get("indexFingerprint"))
            out["cache"] = {k: cache.get(k) for k in keys}
            out["members"] = index.get("members")
            if "cache" not in (index.get("members") or []):
                errors.append(f"GET /search/status: search's members name no cache: {index.get('members')}")
            if cache.get("status") != "ready" or not cache.get("tilesPresent"):
                errors.append(f"the index of the map viewed earlier is not ready with tiles: {out['cache']}")
            found = None
            tried = []
            for q in SEARCH_CACHE_QUERIES:
                code, r = _cache_search(srv, q, lat, lon)
                hits = r.get("hits") or []
                tried.append({"q": q, "code": code, "top": [(h.get("name"), h.get("kind"), h.get("source")) for h in hits[:3]]})
                hit = next((h for h in hits if h.get("source") == "cache"), None)
                if hit:
                    found = {"q": q, "code": code, "hit": {k: hit.get(k) for k in ("name", "kind", "lat", "lon", "pack", "source", "rank", "minZoom")},
                             "reason": r.get("reason"), "coverage": r.get("coverage"), "searchFrom": r.get("searchFrom"), "sentence": r.get("sentence")}
                    break
            out["tried"] = tried
            out["search"] = found
            if not found:
                errors.append(f"GET /search finds no place from the map viewed earlier ({tried})")
            elif found["coverage"] == "vector" or found["hit"]["pack"] != "map viewed earlier":
                errors.append(f"a cache hit counted in search's coverage or is not named so: {found}")
            code, ag = srv.call("GET", f"/agree?lat={lat}&lon={lon}&names=0")
            sr = (((ag or {}).get("readings") or {}).get("search") or {})
            res = next((x for x in (ag or {}).get("resolver") or [] if x.get("purpose") == "search"), {})
            out["agree"] = {"code": code, "searchMembers": sr.get("namesMembers"), "resolver": res.get("members"), "record": res.get("record"),
                            "searchIndexes": ((ag or {}).get("unchecked") or {}).get("searchIndexes"),
                            "undocumented": (ag or {}).get("undocumented")}
            if "cache" not in (sr.get("namesMembers") or []) or "cache" not in (res.get("members") or []):
                errors.append(f"GET /agree does not report the cache among search's sources: {out['agree']}")
            # The frame: the box at the place with the cache's rows.
            if found:
                srv.call("POST", f"/camera?lat={lat}&lon={lon}&zoom=12&bearing=0")
                srv.call("POST", f"/search/ui?focus=1&q={urllib.parse.quote(found['q'])}")
                n, nodes = dev.wait_for(SEARCH_CACHE_ROW, 20)
                out["box"] = [t for t in dev.texts(nodes) if found["q"].split()[0] in t or "earlier" in t or "Search" in t][:8]
                out["png"] = dev.screencap("search-cache")[0]
                if not n:
                    errors.append(f"no result row reads {SEARCH_CACHE_ROW!r} (texts: {dev.texts(nodes)[:20]})")
                srv.call("POST", "/search/ui?focus=0")
                srv.call("POST", "/search/clear")
            # Eviction: the tiles go, the index is checked again and finds the place no more.
            code, ev = srv.call("DELETE", "/search/fixture/viewed")
            out["evicted"] = ev
            fp = cache.get("fingerprint")
            srv.call("POST", "/search/recheck")
            after, _ = _cache_status(srv, lambda c: c.get("fingerprint") != fp and not c.get("stale"))
            out["afterEviction"] = {k: after.get(k) for k in keys}
            if after.get("fingerprint") == fp:
                errors.append(f"the index was not checked again after the eviction: {out['afterEviction']}")
            if found:
                code, r = _cache_search(srv, found["q"], lat, lon)
                left = [h.get("name") for h in r.get("hits") or [] if h.get("source") == "cache" and h.get("name") == found["hit"]["name"]]
                out["afterSearch"] = {"code": code, "cacheHits": left, "reason": r.get("reason")}
                if left:
                    errors.append(f"after the eviction search still finds {left} from the cache")
        finally:
            airplane(dev, False)
            srv.call("DELETE", "/search/fixture/viewed")
            srv.call("POST", "/search/clear")
        return {"ok": not errors, **out, **({"error": "; ".join(errors)} if errors else {})}

    return tile_area_fixture(dev, args, body)
# end T439

# T434
# --- features: the roads rows and the B file (T434, ADR 0073 "Its data, the roads rows"; ADR 0075) -----------------------------
# On the wave's fixture (T377's: the Rainier pack off, a drawn area around Paradise recorded as a finished tile area, as an area
# held from before T434 is; the online source a server that never answers): (1) Offline maps offers the United States' roads row
# ("Roads for long routes, United States of America" with "Get (about N MB)", frame `roads-row-offer`) and nothing is started
# without that tap (`GET /areas/download` runs nothing, `GET /areas/roads` records no row), `GET /route/status` `roads` reads
# `missing` with the Get's size; (2) the row recorded as downloaded from the pack's own z7 tiles (`POST /areas/fixture/roads`,
# nothing fetched) reads Saved under "Downloaded by the app" (frame `roads-row`), and B is built in the app's process
# (`POST /route/build?roads=1`): `held`, its nodes, build time and peak heap; (3) the row removed, B reads `missing` again; (4) a
# new area's tap (`POST /areas/download`, a disc at Paradise) records the United States' row behind it (`lastAreaStart.started`),
# then the download is stopped and both are removed.
ROADS_TITLE = r"^Roads for long routes, United States of America$"  # OfflineMapList.roadsTitle
ROADS_GET = r"^Get \(about [\d.]+ (MB|GB)\)$"  # OfflineMapList.roadsGet
ROADS_OFFER_SIZE = r"^About [\d.]+ (MB|GB) to get$"  # OfflineMapList.roadsOfferSize
ROADS_LINE = "Major roads (motorways, trunk and primary roads) of the whole country"  # OfflineMapList.ROADS_LINE's start
ROADS_PROBE = "around=46.7864,-121.7366&radiusM=800&detail=less&name=Roads%20probe"  # a disc at Paradise (areas.json rainier)
# T464, T573b: a one-degree box around Rainier at z8 to z14, three taps in direct mode, recorded as its first tap left it at the 50 MB
PART_CAP_AREA = "ring=46.3,-122.3;46.3,-120.8;47.3,-120.8;47.3,-122.3&maxZoom=14&name=Rainier%20by%20taps"
PART_CAP_ACTION = "^Continue$"
PART_CAP_STATE = "^(0% saved|Not finished), Continue for more$"  # T576: OfflineMapList.areaRow's stateLine; Not finished: its share is not counted yet
# end T464


def _roads_rows(srv):
    """T434: `GET /areas/roads` (rows, offers, lastAreaStart)."""
    _, r = srv.call("GET", "/areas/roads", timeout=60)
    return r or {}


def _roads_status(srv):
    """T434: `GET /route/status` `roads`."""
    _, st = srv.call("GET", "/route/status", timeout=60)
    return (st or {}).get("roads") or {}


def _offline_frame(dev, srv, title, frame, detail=None):
    """T434: Offline maps open (the row [detail] opened, `POST /areas/ui?detail=`), scrolled until [title] is on screen (at most
    eight swipes); the frame; the texts near it."""
    srv.call("POST", "/areas/ui?open=1" + (f"&detail={urllib.parse.quote(detail, safe='')}" if detail else ""))
    dev.wait_for(OFFLINE_YOURS, 15)
    nodes = dev.nodes()
    for _ in range(8):
        n = dev.find(title, nodes)
        if n:
            w, h, _d = screen(dev)
            if n["bounds"][1] < h * 0.8:
                break
        w, h, _d = screen(dev)
        dev.shell("input", "swipe", str(w // 2), str(h * 5 // 6), str(w // 2), str(h * 5 // 12), "400")
        time.sleep(1)
        nodes = dev.nodes()
    found = dev.find(title, nodes)
    png = dev.screencap(frame)[0]
    return found, png, dev.texts(nodes)


def roads_row_step(dev, args):
    """T434: the roads rows offered, saved and brought by a new area's tap; B built in the app (see the block's comment)."""
    keys = ("state", "held", "tiles", "rows", "offers", "getBytes", "nodes", "edges", "fileBytes", "buildMs", "loadMs", "peakHeapBytes", "heapStartBytes", "estimateBytes", "error")

    def clear_rows(srv):
        for row in _roads_rows(srv).get("rows") or []:
            srv.call("DELETE", f"/areas/{row['id']}", timeout=120)

    def body(fx):
        srv, pack = fx["srv"], fx["pack"]
        errors, out = [], {}
        probe = None
        try:
            clear_rows(srv)
            # (1) the area held from before: the row offered, nothing started without the tap
            rr = _roads_rows(srv)
            out["offers"] = rr.get("offers")
            out["holders"] = rr.get("holders")
            us = next((o for o in rr.get("offers") or [] if o.get("country") == "USA"), None)
            if not us:
                errors.append(f"the area held offers no United States roads row: {rr.get('offers')}")
            _, dl = srv.call("GET", "/areas/download")
            running = (dl or {}).get("state") in ("starting", "manifest", "tiles", "retry") and (dl or {}).get("running", True)
            out["downloadBefore"] = {k: (dl or {}).get(k) for k in ("id", "name", "state")}
            if rr.get("rows") or (running and (dl or {}).get("name") == "United States of America"):
                errors.append(f"a roads row was started without a tap: rows {rr.get('rows')}, download {out['downloadBefore']}")
            _, a = srv.call("GET", "/areas/rows", timeout=60)
            offer_row = next((x for x in (a or {}).get("rows") or [] if x.get("id") == "app:roads:USA"), None)
            out["offerRow"] = {k: (offer_row or {}).get(k) for k in ("id", "name", "state", "section", "bytes", "detail", "actions")}
            if not offer_row or offer_row.get("section") != "app" or not re.match(ROADS_GET, ((offer_row.get("actions") or [""])[0])):
                errors.append(f"no app row offers Get for the United States: {out['offerRow']}")
            n, png, texts = _offline_frame(dev, srv, ROADS_GET, "roads-row-offer", detail="app:roads:USA")
            out["offerPng"] = png
            if not n or not dev.find(ROADS_TITLE, dev.nodes()) or not dev.find(ROADS_OFFER_SIZE, dev.nodes()):
                errors.append(f"Offline maps shows no {ROADS_TITLE!r} with {ROADS_OFFER_SIZE!r} and, opened, {ROADS_GET!r} (texts: {texts[:40]})")
            srv.call("POST", "/areas/ui?open=0")
            st = _roads_status(srv)
            out["statusMissing"] = {k: st.get(k) for k in keys}
            if st.get("state") != "missing" or not st.get("getBytes"):
                errors.append(f"GET /route/status roads is not missing with a Get size: {out['statusMissing']}")
            # (2) the row as downloaded from the pack's z7 tiles; B built in the app's process
            code, seeded = srv.call("POST", f"/areas/fixture/roads?pack={urllib.parse.quote(pack)}&country=USA", timeout=120)
            out["seeded"] = {k: (seeded or {}).get(k) for k in ("id", "copied", "tilesOfRow", "bytes", "ms")} if code == 200 else {"code": code, "error": seeded}
            if code != 200:
                return fail(f"POST /areas/fixture/roads: {code} {seeded}", **out)
            code, built = srv.call("POST", "/route/build?roads=1&wait=120000", timeout=180)
            out["build"] = {k: (built or {}).get(k) for k in keys} | {"code": code, "detail": (built or {}).get("build")}
            if code != 200 or (built or {}).get("state") != "held" or not (built or {}).get("nodes"):
                errors.append(f"POST /route/build?roads=1 did not leave B held: {out['build']}")
            _, a = srv.call("GET", "/areas/rows", timeout=60)
            row = next((x for x in (a or {}).get("rows") or [] if x.get("recordId") == out["seeded"]["id"]), None)
            out["row"] = {k: (row or {}).get(k) for k in ("id", "name", "state", "section", "bytes", "detail", "actions")}
            if not row or not re.match(ROADS_TITLE, row.get("name") or "") or row.get("section") != "app" or row.get("state") != "Saved" \
                    or not (row.get("detail") or [""])[0].startswith(ROADS_LINE) or "Remove" not in (row.get("actions") or []):
                errors.append(f"the roads row is not listed as the app's, Saved, with its line and Remove: {out['row']}")
            if any(x.get("id") == "app:roads:USA" for x in (a or {}).get("rows") or []):
                errors.append("the United States is still offered with its row on the phone")
            n, png, texts = _offline_frame(dev, srv, ROADS_TITLE, "roads-row")
            out["png"] = png
            if not n:
                errors.append(f"Offline maps shows no {ROADS_TITLE!r} (texts: {texts[:30]})")
            srv.call("POST", "/areas/ui?open=0")
            # T464, T573b: a large area whose first tap stopped at the 50 MB says its share and offers "Continue" (frame part-cap)
            code, capped = srv.call("POST", f"/areas/download?{PART_CAP_AREA}&parts=capped", timeout=120)
            cap_id = (capped or {}).get("id")
            n, out["partCapPng"], texts = _offline_frame(dev, srv, PART_CAP_ACTION, "part-cap", detail=f"area:{cap_id}" if cap_id else None)
            if code not in (200, 202) or not n or not dev.find(PART_CAP_STATE, dev.nodes()):
                errors.append(f"the area stopped at the 50 MB shows no {PART_CAP_STATE!r} with {PART_CAP_ACTION!r} (code {code}, texts: {texts[:30]})")
            srv.call("POST", "/areas/ui?open=0")
            if cap_id:
                srv.call("DELETE", f"/areas/{cap_id}", timeout=120)
            # end T464
            # (3) removed: B has no tiles left
            srv.call("DELETE", f"/areas/{out['seeded']['id']}", timeout=120)
            st = _roads_status(srv)
            out["statusAfterRemove"] = {k: st.get(k) for k in ("state", "tiles", "fileBytes")}
            if st.get("state") != "missing" or st.get("fileBytes"):
                errors.append(f"after the row's Remove B is not missing with no file: {out['statusAfterRemove']}")
            # (4) a new area's tap brings the row, queued behind it
            code, started = srv.call("POST", f"/areas/download?{ROADS_PROBE}", timeout=60)
            probe = ((started or {}).get("download") or {}).get("id") or (started or {}).get("queued")
            out["probe"] = {"code": code, "id": probe}
            deadline = time.time() + 30
            rr = {}
            while time.time() < deadline:
                rr = _roads_rows(srv)
                if (rr.get("lastAreaStart") or {}).get("area") == probe:
                    break
                time.sleep(1)
            out["lastAreaStart"] = rr.get("lastAreaStart")
            out["rowsAfterTap"] = [{k: x.get(k) for k in ("country", "state", "id")} for x in rr.get("rows") or []]
            if "USA" not in ((rr.get("lastAreaStart") or {}).get("started") or []) or not any(x.get("country") == "USA" for x in rr.get("rows") or []):
                errors.append(f"a new area's tap did not bring the United States' row: {out['lastAreaStart']}, rows {out['rowsAfterTap']}")
        finally:
            srv.call("DELETE", "/areas/download")
            if probe:
                srv.call("DELETE", f"/areas/{probe}", timeout=120)
            clear_rows(srv)
            srv.call("POST", "/areas/ui?open=0")
        return {"ok": not errors, **out, **({"error": "; ".join(errors)} if errors else {})}

    return tile_area_fixture(dev, args, body)
# end T434

# T448
# --- features: a long drive across layer B on the phone (T448, ADR 0073 "What the user sees", "Navigation on B") ------------
# On the wave's fixture (T377's: the Rainier pack off, Paradise kept as tiles, no network), the United States' roads row from the
# pack's own z7 tile (T434's fixture) and two more areas kept as tiles from the pack, each on a major road: on SR 706 at the
# Nisqually entrance and on US 12 by the Ohanapecosh junction, about 70 mi apart by road. (1) Nisqually to US 12 is a drive across
# B (`route.layers` has `b`, `GET /route/status` `longRoutes.last.how` one of LONG_HOW): the card's first line is ADR 0073's ("Detailed for
# the first ... In between, major roads from a coarse map: distance and time are approximate."), the overlay draws B dashed
# (`ui.overlayStyles.dashed`; frame `long-route`); (2) US 12 to Paradise, where no major road reaches the Paradise area, takes
# the named straight fallback (`straight` in the layers, the card's "The end is ... from the nearest major road on this map; that
# stretch is a straight line.", drawn dotted; frame `long-route-straight`); (3) navigation started on (1) keeps B's stretch
# (`options.approximateAlongM`) and its 150 m off-route threshold; (4) everything seeded is removed.
LONG_DETAILED = r"^Detailed for the first [\d.]+ (mi|ft|km|m) and the last [\d.]+ (mi|ft|km|m)\. In between, major roads from a coarse map: distance and time are approximate\.$"  # LongRoutes.detailedSentence
LONG_STRAIGHT = r"^The end is [\d.]+ (mi|ft|km|m) from the nearest major road on this map; that stretch is a straight line\.$"  # LongRoutes.straightSentence
LONG_MAPS = (("Nisqually tiles", "46.728,-121.935;46.728,-121.900;46.755,-121.900;46.755,-121.935"),  # SR 706 (primary) in the pack
             ("US 12 tiles", "46.680,-121.595;46.680,-121.560;46.705,-121.560;46.705,-121.595"))  # US 12 (trunk) in the pack
LONG_HOW = ("joined", "joined-after-local")  # T578b: areas whose blocks touch try the one router first, then the major roads
LONG_NISQUALLY = (46.7413, -121.9180)
LONG_US12 = (46.6857, -121.5788)
LONG_PARADISE = (46.7860, -121.7350)


def _long_plan(srv, a, b):
    """T448: a drive from a to b planned (`POST /route`, waiting for the plan), then `GET /route` and `GET /route/status`."""
    code, plan = srv.call("POST", f"/route?from={a[0]},{a[1]}&to={b[0]},{b[1]}&mode=drive&wait=120000", timeout=180)
    time.sleep(2)
    _, ui = srv.call("GET", "/route", timeout=60)
    _, st = srv.call("GET", "/route/status", timeout=60)
    route = (plan or {}).get("route") or {}
    return code, {
        "error": (plan or {}).get("error"), "message": (plan or {}).get("message"),
        "distanceM": route.get("distanceM"), "layers": [x.get("layer") for x in route.get("layers") or []],
        "metersByLayer": route.get("metersByLayer"), "longRoute": ((plan or {}).get("card") or {}).get("longRoute"),
        "overlayStyles": ((ui or {}).get("ui") or {}).get("overlayStyles"), "how": (((st or {}).get("longRoutes") or {}).get("last") or {}).get("how"),
    }


def long_route_step(dev, args):
    """T448: long drives across B on the phone: the card's sentences, B dashed, the straight fallback dotted, navigation's threshold."""

    def clear_rows(srv):
        for row in _roads_rows(srv).get("rows") or []:
            srv.call("DELETE", f"/areas/{row['id']}", timeout=120)

    def body(fx):
        srv, pack = fx["srv"], fx["pack"]
        errors, out, seeded = [], {}, []
        try:
            clear_rows(srv)
            code, roads = srv.call("POST", f"/areas/fixture/roads?pack={urllib.parse.quote(pack)}&country=USA", timeout=120)
            if code != 200:
                return fail(f"POST /areas/fixture/roads: {code} {roads}")
            seeded.append(roads["id"])
            code, built = srv.call("POST", "/route/build?roads=1&wait=120000", timeout=180)
            out["roads"] = {k: (built or {}).get(k) for k in ("state", "tiles", "nodes", "buildMs")}
            if code != 200 or (built or {}).get("state") != "held":
                return fail(f"POST /route/build?roads=1 did not leave B held: {code} {out['roads']}", **out)
            for name, ring in LONG_MAPS:
                code, a = srv.call("POST", f"/areas/fixture/tiles?pack={urllib.parse.quote(pack)}&name={urllib.parse.quote(name)}&ring={ring}", timeout=300)
                if code != 200:
                    return fail(f"POST /areas/fixture/tiles ({name}): {code} {a}", **out)
                seeded.append(a["id"])
            # (1) across B: the detailed sentence and the dashes
            code, r = _long_plan(srv, LONG_NISQUALLY, LONG_US12)
            out["across"] = r
            lines = (r.get("longRoute") or {}).get("lines") or []
            if code != 200 or "b" not in r["layers"] or r["how"] not in LONG_HOW:
                errors.append(f"Nisqually to US 12 is not a drive joined across B: {code} {r}")
            if not lines or not re.match(LONG_DETAILED, lines[0]):
                errors.append(f"the card does not say where the route is detailed: {lines}")
            if not ((r.get("overlayStyles") or {}).get("dashed") or 0) > 0:
                errors.append(f"B's stretch is not drawn dashed: {r.get('overlayStyles')}")
            card_more(dev)  # T479: the sentences whole are in the compact card's rest
            png = dev.screencap("long-route")[0]
            out["png"] = png
            texts = dev.texts(dev.nodes())
            if lines and lines[0] not in texts:
                errors.append(f"the card on screen does not show {lines[0]!r} (texts: {texts[:30]})")
            # (3) navigation on it: B's stretch and the 150 m threshold
            srv.call("POST", "/nav/start?route=current", timeout=60)
            _, nav = srv.call("GET", "/nav", timeout=60)
            opts = (nav or {}).get("options") or {}
            out["nav"] = {k: opts.get(k) for k in ("approximateAlongM", "approximateOffRouteM", "approximateBackOnRouteM", "offRouteMNow")}
            if not opts.get("approximateAlongM") or opts.get("approximateOffRouteM") != 150:
                errors.append(f"navigation does not know B's stretch or its 150 m threshold: {out['nav']}")
            srv.call("POST", "/nav/stop", timeout=60)
            # (2) the named straight fallback: no major road reaches the Paradise area
            code, r = _long_plan(srv, LONG_US12, LONG_PARADISE)
            out["straight"] = r
            lines = (r.get("longRoute") or {}).get("lines") or []
            if code != 200 or "straight" not in r["layers"]:
                errors.append(f"US 12 to Paradise did not take the straight fallback: {code} {r}")
            if not any(re.match(LONG_STRAIGHT, x) for x in lines):
                errors.append(f"the card does not name the straight stretch: {lines}")
            if not ((r.get("overlayStyles") or {}).get("dotted") or 0) > 0:
                errors.append(f"the straight stretch is not drawn dotted: {r.get('overlayStyles')}")
            out["straightPng"] = dev.screencap("long-route-straight")[0]
        finally:
            srv.call("POST", "/nav/stop", timeout=60)
            srv.call("POST", "/route/clear")
            for i in seeded:
                srv.call("DELETE", f"/areas/{i}", timeout=120)
            clear_rows(srv)
        return {"ok": not errors, **out, **({"error": "; ".join(errors)} if errors else {})}

    return tile_area_fixture(dev, args, body)
# end T448

# T443b
def cells_resume_step(dev, args):
    """T443b, T573a (ADR 0089): how an area stands by its blocks, on the debug build over T377's tile area fixture (no network).
    `GET /areas/cells?id=` answers the ledger ready and the area's `standing` (it asks for blocks, and holds the fixture's tiles);
    `POST /areas/fixture/cells?fail=2` holds its map blocks back, two at most (the ring at Paradise lies in one or two), and
    `standing.heldBack` and `heldBack` name them; `GET /areas/resume` carries `chain.refusals`; `GET /debug/cache` has the `ledger`
    block. Frame: Offline maps on the area (`cells-resume`)."""

    def body(fx):
        srv, aid = fx["srv"], fx["area"]["id"]
        errors, out = [], {}
        code, cells = srv.call("GET", f"/areas/cells?id={urllib.parse.quote(aid)}", timeout=120)
        ledger = (cells or {}).get("ledger") or {}
        standing = (cells or {}).get("standing") or {}
        out["ledger"] = {k: ledger.get(k) for k in ("state", "why", "cells", "fileBytes", "head", "rebuild")}
        out["before"] = standing
        if code != 200 or ledger.get("state") != "ready":
            return fail(f"GET /areas/cells: the ledger is not ready: {code} {out['ledger']}", **out)
        if not standing.get("blocks") or not 0 < (standing.get("tilesHeld") or 0) <= (standing.get("tiles") or 0):
            errors.append(f"the area asks for no blocks, or its tiles do not add up: {standing}")
        code, held = srv.call("POST", f"/areas/fixture/cells?id={urllib.parse.quote(aid)}&fail=2", timeout=120)
        out["fixture"] = held
        blocks = sorted((held or {}).get("blocks") or [])
        if code != 200 or not 1 <= len(blocks) <= 2:
            errors.append(f"POST /areas/fixture/cells held no block back: {code} {held}")
        code, after = srv.call("GET", f"/areas/cells?id={urllib.parse.quote(aid)}", timeout=120)
        out["after"] = (after or {}).get("standing") or {}
        out["heldBack"] = named = sorted((after or {}).get("heldBack") or [])
        if out["after"].get("heldBack") != len(blocks) or named != blocks:
            errors.append(f"the area does not hold the {len(blocks)} blocks back: {out['after']} {named}")
        code, resume = srv.call("GET", "/areas/resume", timeout=60)
        out["refusals"] = ((resume or {}).get("chain") or {}).get("refusals")
        if not isinstance(out["refusals"], list):
            errors.append(f"GET /areas/resume: chain.refusals {out['refusals']}")
        code, cache = srv.call("GET", "/debug/cache", timeout=60)
        if ((cache or {}).get("ledger") or {}).get("state") != "ready":
            errors.append(f"GET /debug/cache has no ready ledger block: {(cache or {}).get('ledger')}")
        srv.call("POST", f"/areas/ui?open=1&detail=area:{aid}")
        n, nodes = dev.wait_for(re.escape(TILE_AREA_NAME), 15)
        out["row"] = [t for t in dev.texts(nodes) if TILE_AREA_NAME in t][:4]
        out["png"] = dev.screencap("cells-resume")[0]
        srv.call("POST", "/areas/ui?open=0")
        return {"ok": not errors, **out, **({"error": "; ".join(errors)} if errors else {})}

    return tile_area_fixture(dev, args, body)
# end T443b

# T471
# --- features: the volume keys zoom the map (T471, the idea of 2026-12-07, glove mode) ------------------------------------
VOLUME_ROW = "Volume keys zoom the map"  # SettingsPages.VOLUME_KEYS_ZOOM_LABEL
VOLUME_SETTLE_S = 1.5  # the camera's ease is 300 ms (VolumeKeyZoom.EASE_MS); MapLibre's rest event a little later


def _volume_levels(dev):
    """The music and ring streams' volumes (`cmd media_session volume --stream N --get`), or None where unread."""
    out = {}
    for name, stream in (("music", 3), ("ring", 2)):
        m = re.search(r"volume is (\d+)", dev.shell("cmd", "media_session", "volume", "--stream", str(stream), "--get", check_ok=False) or "")
        out[name] = int(m.group(1)) if m else None
    return out


def volume_zoom_step(dev, args):
    """T471: the volume keys zoom the map, on the debug build (beside the release one) at Paradise z13. Settings > Map
    options: the row "Volume keys zoom the map" set On by a tap (frame `volume-zoom-row`), and a volume key with Settings
    open leaves the zoom; with the map in front `adb shell input keyevent KEYCODE_VOLUME_UP` zooms in one level and
    `KEYCODE_VOLUME_DOWN` one out (`GET /camera` > `zoom` before and after each, settled; frame `volume-zoom` after the
    zoom in), a long press (a key down and its repeat) two, and the system's volumes stay; the setting off
    (`POST /settings?volumeKeysZoom=0`): both keys leave the zoom; on again with the Panorama in front: both keys leave the
    zoom, and (T470) with Settings opened from the Panorama's gear both keys leave the zoom too. The setting put back as it
    was, the release build back at Paradise."""
    t0 = time.time()
    pkg = debug.DEBUG_PACKAGE
    if pkg not in dev.shell("pm", "list", "packages", pkg, check_ok=False):
        return fail(f"the debug build ({pkg}) is not installed on {args.serial}: the step reads the zoom through debug routes")
    exe = debug.adb_path()
    was_running = debug.app_pid(exe, args.serial, pkg) is not None
    lat, lon = PARADISE
    uri = f"'dystopo://map?lat={lat}&lon={lon}&z=13'"
    dev.shell("am", "force-stop", pkg, check_ok=False)
    dev.shell("am", "start", "-W", "-a", "android.intent.action.VIEW", "-d", uri, "-n", debug.activity(pkg), timeout=60)
    port = args.port or _free_port()
    srv = DebugServer(port, args.serial)
    errors, out = [], {}
    before = None
    vol0 = {}

    def zoom():
        _, cam = srv.call("GET", "/camera")
        z = (cam or {}).get("zoom")
        return round(z, 3) if isinstance(z, (int, float)) else None

    def press(key, longpress=False):
        """The key sent by adb, then the zoom once the camera is at rest: (before, after)."""
        z0 = zoom()
        dev.shell("input", "keyevent", *(["--longpress"] if longpress else []), key)
        time.sleep(VOLUME_SETTLE_S)
        return z0, zoom()

    def expect(name, key, delta, longpress=False):
        z0, z1 = press(key, longpress)
        out[name] = {"key": key, "before": z0, "after": z1, **({"longpress": True} if longpress else {})}
        if z0 is None or z1 is None or abs((z1 - z0) - delta) > 0.05:
            errors.append(f"{name}: {key}{' (long press)' if longpress else ''} took the zoom from {z0} to {z1}, not by {delta:+d}")

    try:
        time.sleep(3)
        before = settings_now(srv).get("volumeKeysZoom")
        out["defaultOrBefore"] = before
        srv.call("POST", "/settings?volumeKeysZoom=0")
        # 1. The row On by a tap in Settings > Map options; a key with Settings open is the system's.
        open_group(srv, "map")
        if not tap_row_choice(dev, srv, VOLUME_ROW, ON_OFF, "On"):
            errors.append(f"Settings > Map options: the row {VOLUME_ROW!r} was not reached")
        out["row"] = until(lambda: row_value(sem_nodes(srv)[0], VOLUME_ROW, ON_OFF), "On")
        out["setting"] = until(lambda: settings_now(srv).get("volumeKeysZoom"), True)
        time.sleep(0.6)
        out["rowPng"] = dev.screencap("volume-zoom-row")[0]
        out["rowTexts"] = [t for t in dev.texts(dev.nodes()) if VOLUME_ROW in t or "volume" in t.lower()][:4]
        if out["row"] != "On" or out["setting"] is not True:
            errors.append(f"the row reads {out['row']!r} and volumeKeysZoom {out['setting']!r} after a tap on On")
        expect("settingsOpen", "KEYCODE_VOLUME_UP", 0)
        close_settings(srv)
        srv.call("POST", "/horizon/switch?to=map")
        time.sleep(1)
        # 2. On, the map in front: one level each way, a long press two; the volumes stay.
        vol0 = _volume_levels(dev)
        expect("upOn", "KEYCODE_VOLUME_UP", 1)
        out["png"] = dev.screencap("volume-zoom")[0]
        expect("downOn", "KEYCODE_VOLUME_DOWN", -1)
        expect("upHeld", "KEYCODE_VOLUME_UP", 2, longpress=True)
        expect("downHeld", "KEYCODE_VOLUME_DOWN", -2, longpress=True)
        vol1 = _volume_levels(dev)
        out["volumesOn"] = {"before": vol0, "after": vol1}
        if any(vol0[k] is not None and vol0[k] != vol1[k] for k in vol0):
            errors.append(f"the system's volume changed while the keys zoomed the map: {vol0} to {vol1}")
        # 3. Off: the keys are the system's (up then down, so the volume ends where it was).
        srv.call("POST", "/settings?volumeKeysZoom=0")
        expect("upOff", "KEYCODE_VOLUME_UP", 0)
        expect("downOff", "KEYCODE_VOLUME_DOWN", 0)
        out["volumesOff"] = _volume_levels(dev)  # the system's to move (reported, not checked: its first press may only show the panel)
        # 4. On, the Panorama in front: the keys are the system's.
        srv.call("POST", "/settings?volumeKeysZoom=1")
        srv.call("POST", "/horizon/switch?to=panorama")
        time.sleep(2.5)
        _, pano = srv.call("GET", "/panorama")
        out["panorama"] = {k: (pano or {}).get(k) for k in ("open", "showing")}
        if out["panorama"].get("open") is not True:
            errors.append(f"the Panorama is not in front: {out['panorama']}")
        expect("upPanorama", "KEYCODE_VOLUME_UP", 0)
        expect("downPanorama", "KEYCODE_VOLUME_DOWN", 0)
        # T470: Settings opened from the Panorama's gear: while it is open the keys are the system's too.
        sw, sh, _sd = screen(dev)
        g, _top = settings_gear(dev.nodes(), sw, sh)
        if g:
            dev.tap(g)
            time.sleep(1.5)
        out["settingsFromPanorama"] = (srv.call("GET", "/settings/layout")[1] or {}).get("origin")
        if out["settingsFromPanorama"] != "panorama":
            errors.append(f"the Panorama's gear did not open Settings from it ({out['settingsFromPanorama']})")
        expect("upPanoramaSettings", "KEYCODE_VOLUME_UP", 0)
        expect("downPanoramaSettings", "KEYCODE_VOLUME_DOWN", 0)
        close_settings(srv)
        out["panoramaPng"] = dev.screencap("volume-zoom-panorama")[0]
        srv.call("POST", "/horizon/switch?to=map")
        time.sleep(1.5)
    finally:
        try:
            close_settings(srv)
            srv.call("POST", "/horizon/switch?to=map")
            if before is not None:
                srv.call("POST", f"/settings?volumeKeysZoom={int(bool(before))}")
            for name, stream in (("music", 3), ("ring", 2)):  # the keys the system took (off, the Panorama) moved them
                if vol0.get(name) is not None:
                    dev.shell("cmd", "audio", "set-volume", str(stream), str(vol0[name]), check_ok=False)  # media_session's --set does not take
        except Exception as e:  # reported by the checks above; never raised over the result
            print(f"[ui] volume-zoom cleanup: {type(e).__name__}: {e}", file=sys.stderr)
        if not was_running:
            dev.shell("am", "force-stop", pkg, check_ok=False)
        if not args.port:
            dev.adb("forward", "--remove", f"tcp:{port}", check_ok=False)
        if f"package:{PACKAGE}" in dev.shell("pm", "list", "packages", PACKAGE, check_ok=False).split():
            open_map(dev, *PARADISE, 13)
    return {"ok": not errors, **out, "seconds": round(time.time() - t0, 1), **({"error": "; ".join(errors)} if errors else {})}
# end T471


# T443d
# --- features: the refresh settings on the Storage screen (T443d, ADR 0060's refresh settings) ----------------------------
REFRESH_ROW = "^Keep offline maps up to date$"  # StorageScreen.KEEP_UP_TO_DATE
REFRESH_MODES = ("Automatically", "Only when I tap Update")
LIMIT_ROW = "^Background updates up to$"
LIMIT_CHOICES = ("250 MB", "500 MB", "1 GB", "2 GB", "5 GB", "Unlimited")
LIMIT_LINE = r"^\d+(\.\d)? (MB|GB) used today( of (\S+ (MB|GB)))?, resets at midnight$"  # the section's last line: scrolled to
# whole (a text line, so `full_px`: the chips' 48 dp targets overlap the row below and dump cut)
SHEETS_OPEN = r"^Storage$|^‹ Settings$|^Help: (Keep offline maps up to date|Contours and shading)$"  # the title may be scrolled off
REFRESH_HELPS = (("Keep offline maps up to date", "not refreshed yet"), ("Background updates up to", "never count"))


def _below(dev, nodes, heading):
    """The nodes under the row [heading] (the Storage screen's cache budget above has chips named alike: 1 GB, 2 GB)."""
    h = dev.find(heading, nodes)
    top = h["bounds"][3] if h and h.get("bounds") else 0
    return [n for n in nodes if n.get("bounds") and n["bounds"][1] >= top]


def _refresh_line(dev, nodes):
    return next((t for t in dev.texts(nodes) if re.match(LIMIT_LINE, t)), None)


def _help_popup(dev, nodes, label, needle, shot, out, errors):
    """The row's help icon tapped: its pop-up's text with [needle], a frame, OK."""
    icon = dev.find(f"^Help: {re.escape(label)}$", nodes)
    if not icon:
        errors.append(f"no help icon on {label}")
        return
    dev.tap(icon)
    time.sleep(1)
    hn = dev.nodes()
    text = next((t for t in dev.texts(hn) if needle in t), None)
    out["help"][label] = text
    out["frames"][shot] = dev.screencap(shot)[0]
    if not text:
        errors.append(f"the {label} help pop-up does not say '{needle}'")
    ok = dev.find("^OK$", hn)
    if ok:
        dev.tap(ok)
    else:
        dev.shell("input", "keyevent", "KEYCODE_BACK")
    time.sleep(1)


def refresh_limit_step(dev):
    """T443d: the release build, by taps: Settings > Data and storage > Storage, scrolled to "Keep offline maps up to date"
    (Automatically, Only when I tap Update) and "Background updates up to" (its six choices) with the day's line "N MB used
    today of 1 GB, resets at midnight" (frame `refresh-limit`); 250 MB tapped, the line then "of 250 MB" (frame
    `refresh-limit-250`); each row's help pop-up (the first says packs are not refreshed yet, the second that taps never
    count; frames `refresh-limit-help-keep`, `refresh-limit-help-limit`); the limit put back as it was (1 GB by default)."""
    t0 = time.time()
    out, errors = {"frames": {}, "help": {}}, []
    before = None
    try:
        close_sheet(dev)
        nodes = open_settings(dev, "Data and storage", "^Sources$")
        _n, nodes = scroll_to(dev, "^Storage ›$")
        dev.tap(dev.find("^Storage ›$", nodes))
        dev.wait_for(r"^Storage$|^Cache budget|^Keep offline maps up to date$", 10)
        _n, nodes = scroll_to(dev, REFRESH_ROW, LIMIT_LINE, full_px=30)
        texts = dev.texts(nodes)
        out["modes"] = [t for t in REFRESH_MODES if t in texts]
        out["choices"] = [t for t in LIMIT_CHOICES if t in texts]
        out["line"] = _refresh_line(dev, nodes)
        _, raster = dev.frame()
        out["modeFilled"] = chosen(raster, _below(dev, nodes, REFRESH_ROW), REFRESH_MODES)
        out["limitFilled"] = chosen(raster, _below(dev, nodes, LIMIT_ROW), LIMIT_CHOICES)
        before = next((c for c, on in out["limitFilled"].items() if on), None)
        out["frames"]["rows"] = dev.screencap("refresh-limit")[0]
        if out["modes"] != list(REFRESH_MODES) or not dev.find(LIMIT_ROW, nodes):
            errors.append(f"the rows: {out['modes']} {texts[:30]}")
        if out["choices"] != list(LIMIT_CHOICES):
            errors.append(f"the choices {out['choices']}")
        if not out["line"]:
            errors.append(f"no line matching {LIMIT_LINE}")
        if sum(1 for on in out["limitFilled"].values() if on) != 1 or not any(out["modeFilled"].values()):
            errors.append(f"not one choice drawn filled: {out['modeFilled']} {out['limitFilled']}")
        # 250 MB: the line follows.
        dev.tap(dev.find("^250 MB$", _below(dev, nodes, LIMIT_ROW)))
        n, nodes = dev.wait_for(r"used today of 250 MB, resets at midnight$", 10)
        out["line250"] = n and n["text"]
        out["frames"]["limit250"] = dev.screencap("refresh-limit-250")[0]
        if not n:
            errors.append(f"after 250 MB the line reads {_refresh_line(dev, dev.nodes())!r}")
        for (label, needle), shot in zip(REFRESH_HELPS, ("refresh-limit-help-keep", "refresh-limit-help-limit")):
            _n, nodes = scroll_to(dev, REFRESH_ROW, LIMIT_LINE, full_px=30)
            _help_popup(dev, nodes, label, needle, shot, out, errors)
    except Exception as e:  # reported like Run.step does, after the restore
        errors.append(f"{type(e).__name__}: {e}")
    finally:
        try:  # the limit as it was (the default 1 GB when it read none)
            back = before or "1 GB"
            _n, nodes = scroll_to(dev, REFRESH_ROW, LIMIT_LINE, full_px=30)
            dev.tap(dev.find(f"^{re.escape(back)}$", _below(dev, nodes, LIMIT_ROW)))
            time.sleep(1)
            out["restored"] = _refresh_line(dev, dev.nodes())
            if back != "Unlimited" and f"of {back}," not in (out["restored"] or ""):
                errors.append(f"the limit not put back to {back}: {out['restored']!r}")
        except Exception as e:
            errors.append(f"restore: {type(e).__name__}: {e}")
        for _ in range(3):  # the Storage screen (its back closes it), then the settings sheet under it
            if not dev.find(SHEETS_OPEN, dev.nodes()):
                break
            dev.shell("input", "keyevent", "KEYCODE_BACK")
            time.sleep(1)
    out["seconds"] = round(time.time() - t0, 1)
    png = out["frames"].get("rows")
    return {"ok": not errors, **out, **({"png": png} if png else {}), **({"error": "; ".join(errors)} if errors else {})}
# end T443d


# T473
# --- features: the route network built under the download's notification (T473, ADR 0071; the owner, 2026-12-10) -----------
# On the debug build against the sweep's server (--server), the Paradise pack off so routes in the area use its own graph:
# (1) the public `rainier` box downloaded as a drawn area at Full detail ends with the notification's "Building routes: N of M
# pieces" rising to done (`dumpsys notification` read each second; frame `route-build-notification`, the shade open) and `GET
# /route/status` `build` going running to done; the row reads Building with the line (frame `route-build-row`); logcat has the
# start line and the 5 % lines; (2) the graph dropped (`POST /areas/fixture/graph-stale`), a restart builds it again with no
# route request; (3) Cancel in the shade mid-build leaves `state: cancelled`, a restart does not restart it (frame
# `route-build-cancelled`, the row's "Build routes"), whose tap builds it; (4) a route asked mid-build shows "Building routes
# for <area>: N of M" on the card (frame `route-build-card`) and, past a short `wait=`, the still-being-built line (frame
# `route-build-card-wait`); (5) sent to the background mid-build, the notification stays and the build finishes (frame
# `route-build-background`); (6) a start without a screen: the process killed with a graph owed and the work run by
# JobScheduler with no activity starts no build, posts no notification and leaves nothing enqueued (`GET /areas/resume`
# `chain`, read again a minute later), and opening the app builds it; (7) with the network off the build-only work builds it,
# and the network dropped during a download's own build hands it to the build-only work, which finishes it. A hold before each
# partition (`holdMs`) keeps each build long enough to watch.
RB_RING = "46.78,-121.86;46.78,-121.66;46.93,-121.66;46.93,-121.86"  # areas.json `rainier`'s box, drawn (a box is a region pack)
RB_NAME = "Rainier routes"
RB_HOLD_MS = 2500
RB_ROUTE_HOLD_MS = 10000  # T578b: a piece while a route waits for its own two: past the 5 s it waits and the look at the roads near its ends (7 to 13 s), so the line under it stands for some seconds
RB_LINE = re.compile(r"^Building routes: (\d[\d,]*) of (\d[\d,]*) pieces$")  # DownloadWorker.buildText
RB_CARD = r"^(Building routes for Rainier routes(: \d+ of \d+)?|Preparing routes: \d+ of \d+ pieces)$"  # RouteSession.buildingRoutesLine; T578b: a route's own pieces come first (preparingLine)
RB_STILL = r"still being (built|prepared)|^Preparing routes: .*this route is planned once"  # RouteSession.stillBuildingLine, AREA_BUILDING; T578b: stillPreparingLine, WAY_PREPARING
RB_FROM, RB_TO = (46.7864, -121.7366), (46.8007, -121.7302)  # Paradise to Panorama Point, inside the box


def _rb_parse_notes(dump, keyed=False):
    """T473/T513: the debug package's notification lines in a `dumpsys notification` text: [(title, text)], or with [keyed]
    [(key, title, text)], the key from the record's `key=` (else `id=`) so two notifications are told apart."""
    out, pkg, cur, key = [], None, None, None
    for line in (dump or "").splitlines():
        s = line.strip()
        m = re.match(r"^NotificationRecord\(.*pkg=(\S+)", s)
        if m:
            pkg = m.group(1)
            cur = None
            k = re.search(r"\bkey=(\S+?)(?::|\s|$)", s) or re.search(r"\bid=(\S+)", s)
            key = k.group(1) if k else pkg
        elif pkg == debug.DEBUG_PACKAGE and s.startswith("android.title="):
            cur = re.sub(r"^android\.title=\w+ \((.*)\)$", r"\1", s)
        elif pkg == debug.DEBUG_PACKAGE and s.startswith("android.text="):
            text = re.sub(r"^android\.text=\w+ \((.*)\)$", r"\1", s)
            out.append((key, cur, text) if keyed else (cur, text))
    return out


def _rb_notes(dev, keyed=False):
    """T473: the app's notification lines now: [(title, text)] from `dumpsys notification` for the debug package;
    T513: with [keyed], [(key, title, text)]."""
    return _rb_parse_notes(dev.shell("dumpsys", "notification", "--noredact", check_ok=False), keyed)


def _rb_add_counts(by_key, notes):
    """T513: appends each keyed line's count to its own key's series (only when it changed); [by_key] is changed in place."""
    for key, _t, text in notes:
        m = RB_LINE.match(text or "")
        if m:
            n = int(m.group(1).replace(",", ""))
            c = by_key.setdefault(key, [])
            if not c or c[-1] != n:
                c.append(n)


def _rb_top_series(by_key):
    """T513: the series of the key with the highest count (the longer one on a tie): `counts`' shape for its callers."""
    if not by_key:
        return []
    return list(max(by_key.values(), key=lambda c: (max(c), len(c))))


def _rb_dips(by_key):
    """T513: the keys whose own series does not rise: {key: series}."""
    return {k: c for k, c in by_key.items() if c != sorted(c)}


def _rb_build(srv):
    _, st = srv.call("GET", "/route/status", timeout=60)
    return (st or {}).get("build") or {}


def _rb_watch(dev, srv, until_states=("done",), timeout=240, shot=None, on_running=None, stop_after=False, ident=None):
    """T473: reads `build` and the notification each second until `build.state` is in [until_states] for this area; the
    states seen, the notification's counts, and the frame [shot] (the shade open once the count passes 1). [on_running] is
    called once with the build under way (past its first piece); [stop_after]: the watch ends after it (it killed the app).
    T559: with [ident] (an area's id) the last build of another (a pack's `done`) reads as none yet."""
    seen, by_key, frames = [], {}, {}
    deadline = time.time() + timeout
    b = {}
    while time.time() < deadline:
        b = _rb_build(srv)
        if ident and b.get("area") != ident:
            b = {}
        if not seen or seen[-1] != b.get("state"):
            seen.append(b.get("state"))
        _rb_add_counts(by_key, _rb_notes(dev, keyed=True))
        if on_running and b.get("state") == "running" and (b.get("done") or 0) >= 1:
            on_running(b)
            on_running = None
            if stop_after:
                break
        if shot and b.get("state") == "running" and (b.get("done") or 0) >= 1:
            dev.shell("cmd", "statusbar", "expand-notifications", check_ok=False)
            time.sleep(1.5)
            frames[shot] = dev.screencap("route-build-notification") if shot == "route-build-notification" else dev.screencap("route-build-background")
            dev.shell("cmd", "statusbar", "collapse", check_ok=False)
            shot = None
        if b.get("state") in until_states:
            break
        time.sleep(1)
    return {"states": seen, "counts": _rb_top_series(by_key), "countsByKey": by_key, "last": {k: b.get(k) for k in ("area", "done", "of", "state")}, "frames": {k: v[0] for k, v in frames.items()}}


def _rb_note_line(card, at, phase, line):
    """The card's [phase] and [line], read [at] seconds after the ask, into `lines` when either changed; the first line that says
    its route still waits is `still`."""
    if not card["lines"] or card["lines"][-1][1:] != [phase, line]:
        card["lines"].append([at, phase, line])
    if not card.get("still") and re.search(RB_STILL, line or ""):
        card["still"] = line


def _rb_save_dumpsys(dev, out):
    """T513: `dumpsys notification` and the routing log into the run's out dir on a failed check (T508 reads which id carried the 0)."""
    path = os.path.join(getattr(dev, "out", None) or ".", "route-build-dumpsys-notification.txt")
    try:
        with open(path, "w", encoding="utf-8") as f:
            f.write(dev.shell("dumpsys", "notification", "--noredact", check_ok=False) or "")
            f.write("\n== logcat DystopoRouting\n" + (dev.shell("logcat", "-d", "-s", "DystopoRouting:I", check_ok=False) or ""))
        out["dumpsys"] = path
    except OSError as e:
        out["dumpsys"] = f"not saved: {e}"


def _rb_handed(outcome, log):
    """T578a: whether a download's run handed its build over when the network dropped: by the last run's [outcome], else by the
    [log]. The system starts the stopped job again, and that run, with nothing left to do, is the last one within the second the
    build ends ("done", 9 ms)."""
    return "handed" in (outcome or "") or re.search(r"(?:job|download) worker run .*: stopped: .*build handed to the build-only work", log or "") is not None


def route_build_notified_step(dev, args):
    """T473: the route network built under the download's notification (see the block's comment)."""
    t0 = time.time()
    pkg = debug.DEBUG_PACKAGE
    if pkg not in dev.shell("pm", "list", "packages", pkg, check_ok=False):
        return fail(f"the debug build ({pkg}) is not installed on {args.serial}: the step reads the build through debug routes")
    if not args.server:
        return fail("no --server: the step downloads the rainier area from the sweep's server")
    exe = debug.adb_path()
    was_running = debug.app_pid(exe, args.serial, pkg) is not None
    port = args.port or _free_port()
    lat, lon = PARADISE
    uri = f"'dystopo://map?lat={lat}&lon={lon}&z=12'"

    def launch():
        dev.shell("am", "start", "-W", "-a", "android.intent.action.VIEW", "-d", uri, "-n", debug.activity(pkg), timeout=60)
        time.sleep(3)
        return DebugServer(port, args.serial)

    def launch_now():  # T559: without `-W` or a sleep, so the hold before each piece is set before the build begins
        dev.shell("am", "start", "-a", "android.intent.action.VIEW", "-d", uri, "-n", debug.activity(pkg), timeout=60)
        return DebugServer(port, args.serial)

    def restart():
        dev.shell("am", "force-stop", pkg, check_ok=False)
        time.sleep(1)
        return launch()

    errors, out = [], {"frames": {}}
    srv = restart()
    found, packs, area = None, [], None
    try:
        found, pinned = _pin_server(srv, args.server)
        if not pinned:
            return fail(f"the debug build did not take the server {args.server}")
        # an area of this name left by an earlier run stopped before its cleanup (a guard stop, a ceiling) would add its names,
        # elevation and graph to every later step's reads: remove it first
        _, held = srv.call("GET", "/areas", timeout=60)
        out["leftovers"] = [a.get("id") for a in (held or {}).get("areas") or [] if a.get("name") == RB_NAME]
        for old in out["leftovers"]:
            srv.call("DELETE", f"/areas/{old}", timeout=120)
        # T559: every pack over Paradise, not one: another left on (an interrupted two-maps part's) answers the routes before the area
        packs = _packs_over(srv, *PARADISE)
        out["packsOff"] = packs
        _switch_packs(srv, packs, off=True)
        srv.call("POST", f"/areas/fixture/graph-stale?holdMs={RB_HOLD_MS}")
        dev.shell("logcat", "-c", check_ok=False)

        # (1) the download, then its own build under its notification
        code, started = srv.call("POST", f"/areas/download?ring={RB_RING}&detail=full&name={urllib.parse.quote(RB_NAME)}", timeout=120)
        area = ((started or {}).get("download") or {}).get("id") or (started or {}).get("queued")
        if code not in (200, 202) or not area:
            return fail(f"POST /areas/download: {code} {started}")
        # a graph left by an earlier run's area of the same id (removed areas' graphs are swept lazily) would be current: drop it
        srv.call("POST", f"/areas/fixture/graph-stale?id={area}")
        failed = wait_download_step(dev, srv, area, "route-build-notified", out)
        if failed:
            return failed

        def row_frame(_b):
            srv.call("POST", f"/areas/ui?open=1&detail=area:{area}")
            dev.wait_for(r"^Routes: building \d+ %$", 10)  # T478: the row's status line replaces T473's build line
            out["frames"]["row"] = dev.screencap("route-build-row")[0]
            out["rowTexts"] = [t for t in dev.texts(dev.nodes()) if "routes" in t.lower() or t == "Building"][:6]
            srv.call("POST", "/areas/ui?open=0")

        w = _rb_watch(dev, srv, shot="route-build-notification", on_running=row_frame)
        out["afterDownload"] = w
        out["frames"].update(w.pop("frames"))
        c = w["counts"]
        if w["last"].get("state") != "done" or w["last"].get("area") != area or "running" not in w["states"]:
            errors.append(f"(1) build after the download: {w['states']} {w['last']}")
        dips = _rb_dips(w["countsByKey"])  # T513: each notification's own series (two ids at once read as a dip when merged)
        if not c or dips or c[-1] < 1:
            errors.append(f"(1) the notification's 'Building routes: N of M pieces' did not rise: {c} (by key: {w['countsByKey']})")
            _rb_save_dumpsys(dev, out)
        if "Routes: building" not in " ".join(out.get("rowTexts") or []):
            errors.append(f"(1) the row shows no build line: {out.get('rowTexts')}")
        log = dev.shell("logcat", "-d", "-s", "DystopoRouting:I", check_ok=False) or ""
        out["log"] = {"start": len(re.findall(r"routes for .*: build started", log)), "steps": len(re.findall(r"routes for .*: \d+ of \d+ partitions \(\d+ %\)", log))}
        if not out["log"]["start"] or out["log"]["steps"] < 2:
            errors.append(f"(1) logcat lacks the start line or the 5 % lines: {out['log']}")

        # (2) the graph dropped: a restart builds it again with no route request
        srv.call("POST", f"/areas/fixture/graph-stale?id={area}")
        srv = restart()
        srv.call("POST", f"/areas/fixture/graph-stale?holdMs={RB_HOLD_MS}")
        w = _rb_watch(dev, srv)
        out["restart"] = w
        _, rs = srv.call("GET", "/route/status")
        if w["last"].get("state") != "done" or not w["counts"] or ((rs or {}).get("areaRouting") or {}).get("last"):
            errors.append(f"(2) a restart with the graph dropped: {w['states']} {w['counts']} (a route asked: {bool(((rs or {}).get('areaRouting') or {}).get('last'))})")

        # (3) Cancel mid-build in the shade: cancelled, not restarted, the row's Build builds it
        srv.call("POST", f"/areas/fixture/graph-stale?id={area}&ask=1")
        cancelled = {}

        def cancel(_b):
            cancelled["tapped"] = shade_tap(dev, "Cancel", timeout=14, title=RB_NAME)

        w = _rb_watch(dev, srv, until_states=("cancelled", "done"), on_running=cancel)
        out["cancel"] = {**w, **cancelled}
        if w["last"].get("state") != "cancelled":
            errors.append(f"(3) Cancel did not leave the build cancelled: {cancelled} {w['last']}")
        srv = restart()
        time.sleep(15)
        b = _rb_build(srv)
        out["cancelAfterRestart"] = {k: b.get(k) for k in ("state", "owed", "marks")}
        if b.get("state") != "cancelled" or b.get("owed"):
            errors.append(f"(3) a restart restarted the cancelled build: {out['cancelAfterRestart']}")
        srv.call("POST", f"/areas/ui?open=1&detail=area:{area}")
        dev.wait_for("^Build routes$", 10)
        out["frames"]["cancelled"] = dev.screencap("route-build-cancelled")[0]
        srv.call("POST", "/areas/ui?open=0")
        srv.call("POST", f"/areas/fixture/graph-stale?holdMs={RB_HOLD_MS}")
        code, act = srv.call("POST", f"/areas/rows/action?id=area:{area}&action={urllib.parse.quote('Build routes')}")
        w = _rb_watch(dev, srv)
        out["buildTap"] = {"code": code, "result": (act or {}).get("result"), **w}
        if w["last"].get("state") != "done":
            errors.append(f"(3) the row's Build routes did not build it: {code} {w['last']}")

        # (4) a route asked mid-build: the card's build line, then past a short wait the still-being-built line
        srv.call("POST", f"/areas/fixture/graph-stale?id={area}&ask=1")
        card = {}

        def route(_b):
            import threading
            res = {}
            srv.call("POST", f"/areas/fixture/graph-stale?holdMs={RB_ROUTE_HOLD_MS}")
            card["heldMs"] = RB_ROUTE_HOLD_MS
            t0 = time.time()
            card["lines"] = []  # [seconds after the ask, phase, line] at each change, and `answeredS`: a red run says when the line stood

            def ask():
                res["r"] = srv.call("POST", f"/route?from={RB_FROM[0]},{RB_FROM[1]}&to={RB_TO[0]},{RB_TO[1]}&mode=hike&wait=5000", timeout=120)  # T578b: shorter than its own pieces take, held as each is
                card["answeredS"] = round(time.time() - t0, 1)

            def read():
                ui = (srv.call("GET", "/route?wait=0", timeout=30)[1] or {}).get("ui") or {}
                _rb_note_line(card, round(time.time() - t0, 1), ui.get("phase"), ui.get("message"))
                return ui

            th = threading.Thread(target=ask)
            th.start()
            n, _nodes = dev.wait_for(RB_CARD, 10)
            card["line"] = n and n["text"]
            card["png"] = dev.screencap("route-build-card")[0]
            # the line stands from the route on the roads near each end until its own pieces are there and it is planned again; the ask
            # may be answered before that or after, and before the frame above is stored: the card is read on both sides of the answer
            card["still"] = None
            until = time.time() + 120
            while card["still"] is None and th.is_alive() and time.time() < until:
                read()
                if card["still"]:
                    card["pngWait"] = dev.screencap("route-build-card-wait")[0]
                time.sleep(0.2)
            th.join(150)
            srv.call("POST", f"/areas/fixture/graph-stale?holdMs={RB_HOLD_MS}")
            # and then it goes: the route is planned again on its own pieces, some seconds after the answer when that was the first route
            until = time.time() + 60
            while True:
                ui = read()
                if card["still"] and not card.get("pngWait"):
                    card["pngWait"] = dev.screencap("route-build-card-wait")[0]
                card["after"] = "the ask was not answered" if th.is_alive() else ui.get("message") or (ui.get("phase") != "route" and f"no route: {ui.get('phase')}") or None
                if not card["after"] or time.time() > until:
                    break
                time.sleep(0.5)
            code, body = res.get("r") or (None, None)
            card["route"] = {"code": code, "error": (body or {}).get("error"), "message": ((body or {}).get("ui") or {}).get("message")}
            srv.call("POST", "/route/clear")

        w = _rb_watch(dev, srv, on_running=route)
        out["card"] = {**{k: v for k, v in card.items() if not k.startswith("png")}, "states": w["states"]}
        out["frames"]["card"], out["frames"]["cardWait"] = card.get("png"), card.get("pngWait")
        if not card.get("line") or not card.get("still") or card.get("after"):
            errors.append(f"(4) the card: {card}")

        # (5) sent to the background mid-build: the notification stays and the build finishes
        srv.call("POST", f"/areas/fixture/graph-stale?id={area}&ask=1")
        home = {}

        def go_home(_b):
            dev.shell("input", "keyevent", "KEYCODE_HOME")
            time.sleep(2)
            _, cpu = srv.call("GET", "/debug/cpu")
            home["foreground"] = {k: ((cpu or {}).get("foreground") or {}).get(k) for k in ("started", "workAllowed", "notifiedWork")}

        w = _rb_watch(dev, srv, on_running=go_home, shot="route-build-background")
        out["background"] = {**w, **home}
        out["frames"].update(w.pop("frames"))
        if w["last"].get("state") != "done" or (home.get("foreground") or {}).get("started") is not False or len(w["counts"]) < 2:
            errors.append(f"(5) in the background: {home} {w['states']} {w['counts']}")

        srv = t559_scenarios(dev, srv, area, packs, launch, launch_now, out, errors)  # T559: an upgraded graph's build; a route re-planned when ready

        # (6) a start without a screen: killed with a graph owed, the work run by JobScheduler, no activity
        srv = launch()  # on screen, so the build runs under its notification until the kill (off the screen the ask is refused)
        srv.call("POST", f"/areas/fixture/graph-stale?id={area}&ask=1")
        dead = {}

        def kill(_b):
            dev.shell("input", "keyevent", "KEYCODE_HOME")
            time.sleep(1)
            pid = debug.app_pid(exe, args.serial, pkg)
            dev.shell("run-as", pkg, "kill", "-9", str(pid), check_ok=False)
            time.sleep(3)
            dead["pidBefore"] = pid

        _rb_watch(dev, srv, on_running=kill, stop_after=True, timeout=120, ident=area)
        time.sleep(2)
        # `JOB androidx.work.systemjobscheduler:u0a209/73: 2aeabb8 @...@<pkg>/androidx.work...` (API 35; the namespace before the uid)
        work_jobs = lambda: sorted(set(re.findall(r"JOB (?:(\S+):)?u\d+a\d+/(\d+): \S+ \S*" + re.escape(pkg) + r"/androidx\.work", dev.shell("dumpsys", "jobscheduler", check_ok=False) or "")))
        dead["pidAfterKill"] = debug.app_pid(exe, args.serial, pkg)
        dead["jobs"] = work_jobs()
        for ns, j in dead["jobs"]:  # the work's job run with no activity (the system may already have restarted the process for it)
            dev.shell("cmd", "jobscheduler", "run", "-f", *(["-n", ns] if ns else []), pkg, j, check_ok=False)
        if dead["jobs"]:
            dead["startedBy"] = "the work's job"
        elif dead["pidAfterKill"]:
            dead["startedBy"] = "the system (the killed run's services restarted)"
        else:  # no job left to run: WorkManager's diagnostics receiver starts the process with no activity; its start runs the unfinished work
            dev.shell("am", "broadcast", "-a", "androidx.work.diagnostics.REQUEST_DIAGNOSTICS", "-p", pkg, check_ok=False)
            dead["startedBy"] = "a broadcast (no job left)"
        time.sleep(12)
        dead["pidAfterJob"] = debug.app_pid(exe, args.serial, pkg)

        def bg_read():
            # the device's side (no app needed): the process, its notifications, its pending work jobs; then the app's own if it runs
            # (a process left in the background with nothing to run may be frozen by the system: its reads time out, short, and
            # the device's side stands alone)
            x = {"pid": debug.app_pid(exe, args.serial, pkg), "notes": [t for _x, t in _rb_notes(dev)], "jobs": work_jobs()}
            if x["pid"]:
                try:
                    s2 = DebugServer(port, args.serial)
                    _, rsm = s2.call("GET", "/areas/resume", timeout=20)
                    chain = (rsm or {}).get("chain") or {}
                    bw = chain.get("build") or {}
                    _, st = s2.call("GET", "/route/status", timeout=20)
                    b = (st or {}).get("build") or {}
                    _, cpu = s2.call("GET", "/debug/cpu", timeout=20)
                    x.update({"buildState": b.get("state"), "owed": [o.get("area") for o in b.get("owed") or []],
                              "chainEnqueued": chain.get("enqueued"), "buildEnqueued": bw.get("enqueued"), "buildRunning": bw.get("running"),
                              "buildRuns": bw.get("runs"), "lastOutcome": (bw.get("last") or {}).get("outcome"),
                              "started": ((cpu or {}).get("foreground") or {}).get("started")})
                except Exception as e:
                    x["read"] = f"{type(e).__name__}: {e}"
            return x

        until = time.time() + 90  # WorkManager runs the unfinished work some seconds after the process starts
        while True:
            dead["first"] = bg_read()
            # the outcome is written by the run that refuses, still RUNNING for WorkManager a moment after: wait for it to end
            if (dead["first"].get("lastOutcome") and not dead["first"].get("buildRunning")) or time.time() > until or not dead["first"].get("pid"):
                break
            time.sleep(5)
        time.sleep(60)
        dead["minuteLater"] = bg_read()
        out["noScreen"] = dead
        f, m = dead["first"], dead["minuteLater"]
        quiet = lambda x: x.get("buildState") in (None, "paused") and x.get("started") in (None, False) and not x.get("buildRunning") \
            and not x.get("chainEnqueued") and not any((t or "").startswith("Building routes") for t in x.get("notes") or [])
        refused = "start without a screen" in (f.get("lastOutcome") or "") or not f.get("buildRuns")
        # a minute later nothing is left to run: no work job, nothing enqueued (the first read may still see WorkManager's own job settle)
        settled = not m.get("jobs") and not m.get("buildEnqueued")
        if not dead.get("pidBefore") or not dead["pidAfterJob"] or not refused or not quiet(f) or not quiet(m) or not settled \
                or (f.get("buildRuns") is not None and m.get("buildRuns") is not None and f.get("buildRuns") != m.get("buildRuns")):
            errors.append(f"(6) a start without a screen: {dead}")
        srv = launch()
        w = _rb_watch(dev, srv, ident=area)
        out["noScreenOpened"] = w
        if w["last"].get("state") != "done":
            errors.append(f"(6) opening the app did not build it: {w['last']}")

        # (7) the network off: the build-only work builds; dropped during a download's build: handed over and finished
        net = lambda on: [dev.shell("svc", k, "enable" if on else "disable", check_ok=False) for k in ("wifi", "data")]
        try:
            net(False)
            time.sleep(3)
            srv.call("POST", f"/areas/fixture/graph-stale?id={area}&ask=1")
            w = _rb_watch(dev, srv, ident=area)
            out["offline"] = w
            if w["last"].get("state") != "done":
                errors.append(f"(7) offline: {w['last']}")
            net(True)
            time.sleep(5)
            # T578a: only this download's runs are read below. T578b: by the time, not by clearing the log, which holds the app's own port
            # line: the cleanup could not reach the app then, and left the map off, the area there and the builds held
            since = dev.shell("date", "'+%m-%d %H:%M:%S.000'", check_ok=False).strip()
            srv.call("POST", f"/areas/fixture/graph-stale?id={area}&holdMs={RB_HOLD_MS * 2}")  # owed again, not asked: the download's run builds it
            code, again = srv.call("POST", f"/areas/download?ring={RB_RING}&detail=full&name={urllib.parse.quote(RB_NAME)}", timeout=120)
            drop = {}

            def drop_net(_b):
                net(False)
                drop["at"] = _b.get("done")

            w = _rb_watch(dev, srv, on_running=drop_net, timeout=600, ident=area)
            _, rsm = srv.call("GET", "/areas/resume")
            chain = (rsm or {}).get("chain") or {}
            _, dlj = srv.call("GET", "/areas/download/job")  # T508: on API 34+ the user-initiated job runs the download, not the chain
            ran = max([chain.get("last") or {}, (dlj or {}).get("last") or {}], key=lambda r: r.get("startedAt") or 0)
            out["networkDropped"] = {**w, **drop, "downloadRun": ran.get("outcome"), "runner": ran.get("kind"),
                                     "buildRun": (((chain.get("build") or {}).get("last") or {}).get("outcome"))}
            out["networkDropped"]["handed"] = _rb_handed(ran.get("outcome"), dev.shell("logcat", "-d", "-T", f"'{since}'", "-s", "DystopoResume:I", check_ok=False))
            if w["last"].get("state") != "done" or not out["networkDropped"]["handed"]:
                errors.append(f"(7) the network dropped during the download's build: {out['networkDropped']}")
        finally:
            net(True)
    except Exception as e:
        errors.append(f"{type(e).__name__}: {e}")
    finally:
        try:
            srv = DebugServer(port, args.serial) if debug.app_pid(exe, args.serial, pkg) else launch()
            srv.call("POST", "/areas/fixture/graph-stale?holdMs=0")
            srv.call("POST", "/route/clear")
            if area:
                srv.call("DELETE", f"/areas/{area}", timeout=120)
            for row in _roads_rows(srv).get("rows") or []:  # the country's roads row a new area's tap queues (T434)
                srv.call("DELETE", f"/areas/{row['id']}", timeout=120)
            _switch_packs(srv, packs, off=False)
            if found:
                _restore_server(srv, found)
        except Exception as e:
            print(f"[ui] route-build-notified cleanup: {type(e).__name__}: {e}", file=sys.stderr)
        dev.shell("svc", "wifi", "enable", check_ok=False)
        dev.shell("svc", "data", "enable", check_ok=False)
        if not was_running:
            dev.shell("am", "force-stop", pkg, check_ok=False)
        if not args.port:
            dev.adb("forward", "--remove", f"tcp:{port}", check_ok=False)
        if f"package:{PACKAGE}" in dev.shell("pm", "list", "packages", PACKAGE, check_ok=False).split():
            open_map(dev, *PARADISE, 13)
    png = out["frames"].get("route-build-notification")
    return {"ok": not errors, **out, **({"png": png} if png else {}), "seconds": round(time.time() - t0, 1), **({"error": "; ".join(errors)} if errors else {})}
# end T473


# T559
# --- route-build-notified, T559 (issue #39; the owner's report on v0.1.59): three scenarios added to the step ----------------------
# (a) an upgrade: the area's graph file set to an older version (its header's version byte, 6, with run-as) and its mark to a
# pre-T559 one (no format line), as v0.1.59 found the phone's held areas; opened on screen, the notification "Building routes"
# shows within 5 s of the activity displayed (no route asked) and the build stage's log line names the reason `format` (`GET /route/status`
# `build.owed[].why` reads `format` only until the load drops the mark, then `stale`), the area's `rebuildReason` `unreadable`;
# the time is the system's own on the device's clock, from just before `am start` to the notification record's creation
# (`mCreationTimeMs`): before, it ran to the step's first look, after `am start -W`, a 3 s sleep, the debug server's connection
# and a fixture call. `timelineS` splits it (the start, the activity displayed, the ask, the foreground, the stage), so a red
# says whether the PC's slow cold start or the app after it took the time; sent Home mid-build, `build.state` reads `running` with `/debug/cpu` `foreground.started` false and the
# notification's line quoted from `dumpsys notification` (frame `t559-upgrade-home`, the shade open), and it ends done.
# (b) a route asked mid-build past a short wait (on discs, or failed `area-building`) is planned again on the area's graph once it
# is ready, with no second ask: `areaRouting.last.ends[].layer` both `area`, `areaRouting.replan.last.area` the area (frame
# `t559-replanned`).
# Navigation starts on that route before the build ends: while it runs the route's id, its line, the session file and the camera
# stay as they were (`areaRouting.replan.card.did` `held`); the re-plan comes once it stops.
# (c) as (a) for a pack (none over Paradise fails the step): a pack over Paradise switched on, its graph built and then made old: the opening builds it under the same
# notification, at Home too, and it ends done (`build.area` `pack:<name>`; frame `t559-pack-home`).
# In (a) and (c) no work is left before the force-stop (`leftWork`), and the build must be the opening's own: `asked` present and
# before `foreground`, else a run WorkManager took up again from the process before is what was timed. `pcCpu` is the PC's CPU in
# percent just before the opening and until the notification was seen: it excuses nothing, it says how to read a red.
# The limit runs from `displayed` to the notification's posting: 1.2 to 2.0 s in ten openings, 2.1 and 3.9 s on a loaded PC. The
# launch before it (5.2 to 8.4 s for the debug build, 9.8 and 15.9 s on the loaded PC) is the sweep's `startup` part's to judge:
# the total from `am start` (`notificationAfterS`) is kept, and fails only past T559_TOTAL_S, a start that hangs.
T559_SHOWN_WAIT_S = 5
T559_TOTAL_S = 30
T559_NAV_HOLD_MS = 5000  # before each piece in (b): the route, the fix and the start of navigation come before the build ends
T559_TIMELINE = (
    ("start", r"ActivityTaskManager: START .*{pkg}/"),
    ("displayed", r"ActivityTaskManager: Displayed {pkg}/"),
    ("asked", r"DystopoResume: build-only work (?:start|foreground)\b.*: asked for "),
    ("foreground", r"DystopoResume: \S+ worker in the foreground \(the routes of "),
    ("stage", r"DystopoResume: build stage: routes for "),
)


def t559_timeline(log, opened_s):
    """T559, pure (test_android_ui.py): from a `logcat -v epoch` text, the seconds after [opened_s] (the device's clock) of the
    first line of each of T559_TIMELINE at or after it (absent when there is none), and the reason the first build stage names
    ("build stage: routes for <area> (format), ..."), or None."""
    out, why = {}, None
    pats = [(k, re.compile(p.replace("{pkg}", re.escape(debug.DEBUG_PACKAGE)))) for k, p in T559_TIMELINE]
    for line in (log or "").splitlines():
        m = re.match(r"\s*(\d+\.\d+)\s", line)
        if not m or float(m.group(1)) < opened_s:
            continue
        for k, p in pats:
            if k not in out and p.search(line):
                out[k] = round(float(m.group(1)) - opened_s, 2)
                if k == "stage":
                    w = re.search(r"\((\w+)\), \w+\s*$", line)
                    why = w and w.group(1)
    return out, why


def t559_posted(dump):
    """T559, pure (test_android_ui.py): when the debug build's "Building routes" notification was first posted (its record's
    `mCreationTimeMs`, the device's clock, in seconds) and its text, from a `dumpsys notification` text; (None, None) without
    one, (None, text) where the platform prints no creation time."""
    for rec in re.split(r"(?m)^\s*(?=NotificationRecord\()", dump or ""):
        if not re.match(r"NotificationRecord\(.*pkg=" + re.escape(debug.DEBUG_PACKAGE) + r"\s", rec):
            continue
        t = re.search(r"android\.text=\w+ \((Building routes[^)]*)\)", rec)
        if t:
            c = re.search(r"\bmCreationTimeMs=(\d+)", rec)
            return (int(c.group(1)) / 1000 if c else None), t.group(1)
    return None, None


def _pc_times():
    """T559: the PC's (idle, busy + idle) processor time so far, or None off Windows."""
    try:
        import ctypes
        idle, kernel, user = ctypes.c_ulonglong(), ctypes.c_ulonglong(), ctypes.c_ulonglong()
        if not ctypes.windll.kernel32.GetSystemTimes(ctypes.byref(idle), ctypes.byref(kernel), ctypes.byref(user)):
            return None
        return idle.value, kernel.value + user.value  # the kernel's time holds the idle time
    except (AttributeError, OSError):
        return None


def t559_cpu(a, b):
    """T559, pure (test_android_ui.py): the PC's CPU use in percent between two `_pc_times()`; None without both."""
    if not a or not b or b[1] <= a[1]:
        return None
    return round(100 * (1 - (b[0] - a[0]) / (b[1] - a[1])))


def t559_opening_errors(what, r):
    """T559, pure (test_android_ui.py): what is wrong with an opening's reading [r] (_t559_opening): no time of the
    activity displayed or of the notification's posting, one posted over T559_SHOWN_WAIT_S after the activity was displayed, or
    before it with no ask before the posting, a total from `am start` over T559_TOTAL_S, a stage not for `format`, or a build the opening did not ask for (`asked` absent, or after
    `foreground`: work left by the process before, which measures nothing)."""
    out, t = [], r.get("timelineS") or {}
    posted, shown, total = r.get("postedAfterS"), t.get("displayed"), r.get("notificationAfterS")
    if posted is None or shown is None:
        out.append(f"({what}) no time of the 'Building routes' notification's posting ({posted}) or of the activity displayed ({shown}) at an opening with an old-format graph: {r}")
    elif posted < shown and (t.get("asked") is None or t["asked"] > posted):
        out.append(f"({what}) the notification was posted at {posted} s, before the activity was displayed and with no ask before it: {t}")
    elif posted - shown > T559_SHOWN_WAIT_S:
        out.append(f"({what}) the 'Building routes' notification came {posted - shown:.1f} s after the activity was displayed, over {T559_SHOWN_WAIT_S} s (the PC's CPU: {r.get('pcCpu')}): {r}")
    if total is not None and total > T559_TOTAL_S:
        out.append(f"({what}) the notification came {total} s after `am start`, over {T559_TOTAL_S} s: the start hung (the PC's CPU: {r.get('pcCpu')}): {t}")
    if r.get("stageWhy") != "format":
        out.append(f"({what}) the opening's build stage was not for `format`: {r.get('stageWhy')} {t}")
    if t.get("asked") is None or t.get("foreground") is None or t["asked"] > t["foreground"]:
        out.append(f"({what}) the notified build is not the opening's own (asked, then foreground): {t}")
    return out


def t559_nav_faults(before, after, replan, area):
    """T559, pure (test_android_ui.py): what changed under a running navigation when the build a route waited for ended:
    [before] and [after] are _t559_nav_state's; [replan] is `areaRouting.replan`."""
    out = []
    if before.get("building") is not True or not before.get("routeId") or not before.get("session"):
        return [f"(T559 b) navigation did not start on the disc route while the graph was built (the scenario did not happen): {before}"]
    for k in ("routeId", "line", "session", "navigating"):
        if before.get(k) != after.get(k):
            out.append(f"(T559 b) {k} changed while navigating: {before.get(k)} -> {after.get(k)}")
    b, a = before.get("camera") or {}, after.get("camera") or {}
    for k, tol in (("lat", 2e-4), ("lon", 2e-4), ("zoom", 0.05)):
        if b.get(k) is None or a.get(k) is None or abs(a[k] - b[k]) > tol:
            out.append(f"(T559 b) the camera moved while navigating ({k}): {b} -> {a}")
            break
    card, last = (replan or {}).get("card") or {}, (replan or {}).get("last") or {}
    if last.get("area") not in (area, "route") or last.get("end") != "ready" or card.get("did") != "held" or card.get("routeBefore") != before.get("routeId"):  # T578b: "route" (RouteAsk.ID): its own pieces
        out.append(f"(T559 b) the re-plan was not held for the navigation: {replan}")
    return out


def t559_taken_faults(before_id, rep):
    """T559, pure (test_android_ui.py): whether the card took the re-planned route once navigation stopped: [rep] has
    `replan` (`card.did` `planned`) and the card's `routeId`, another than [before_id]."""
    did, now = ((rep.get("replan") or {}).get("card") or {}).get("did"), rep.get("routeId")
    if did == "planned" and now and now != before_id:
        return []
    return [f"(T559 b) the card did not take the re-planned route after navigation: did {did!r}, route {before_id} -> {now}"]


def _t559_nav_state(dev, srv):
    """T559: what a re-plan would change: the route's id, its line (points, length, styles), the session file's sum, the camera."""
    _, r = srv.call("GET", "/route?wait=0", timeout=60)
    route, u = (r or {}).get("route") or {}, (r or {}).get("ui") or {}
    _, cam = srv.call("GET", "/camera")
    _, nav = srv.call("GET", "/nav/status")
    return {"routeId": route.get("id"), "line": [route.get("distanceM"), u.get("overlayStyles")], "navigating": (nav or {}).get("active"),
            "session": (dev.shell("run-as", debug.DEBUG_PACKAGE, "md5sum", "files/route-session.json", check_ok=False) or "").split(" ")[0].strip(),
            "camera": {k: (cam or {}).get(k) for k in ("lat", "lon", "zoom")}}


def _t559_drain(srv, timeout=120):
    """T559: waits until no build-only work is enqueued or running and no download runs (`GET /areas/resume` `chain`), so a
    force-stop leaves none for the next process to take up before the opening's own ask; what is left, or None."""
    until, left = time.time() + timeout, None
    while time.time() < until:
        _, j = srv.call("GET", "/areas/resume")
        chain = (j or {}).get("chain") or {}
        b = chain.get("build") or {}
        left = {"build": [b.get("enqueued"), b.get("running")], "download": chain.get("running"), "job": chain.get("runningHere")}
        if not b.get("enqueued") and not b.get("running") and not chain.get("running") and not chain.get("runningHere"):
            return None
        time.sleep(1)
    return left


def _t559_opening(dev, srv, launch_now, network):
    """T559: [network]'s graph (`id=<area>` or `pack=<map>`) put back as the last release before the routing pieces left it (T578a's
    fixture: one file of version 8, an area's with its mark, no piece), the app stopped with no work left and opened on screen, then sent Home mid-build. Returns
    (the reading, the server): `notificationAfterS` (the total from `am start`), `postedAfterS` (the same from the record's own time
    only), `timelineS`, `stageWhy`, `pcCpu` (the PC's CPU in percent in the second
    before the opening and until the notification was seen), `upgrade` (the build's watch, and what holds at Home), `frame`."""
    code, old = srv.call("POST", f"/areas/fixture/old-graph?{network}", timeout=300)
    r = {"old": [code, old], "leftWork": _t559_drain(srv)}
    dev.shell("am", "force-stop", debug.DEBUG_PACKAGE, check_ok=False)
    time.sleep(1)
    c0 = _pc_times()
    time.sleep(1)
    c1 = _pc_times()
    t_open, opened_s = time.time(), float((dev.shell("date", "+%s.%N", check_ok=False) or "0").strip() or 0)
    srv = launch_now()
    srv.call("POST", f"/areas/fixture/graph-stale?holdMs={RB_HOLD_MS}")
    first, owed = None, None
    while time.time() - t_open < 40 and first is None:
        posted, text = t559_posted(dev.shell("dumpsys", "notification", "--noredact", check_ok=False))
        if owed is None:
            owed = [o.get("why") for o in _rb_build(srv).get("owed") or []] or None
        if text:
            r["seenAfterS"] = round(time.time() - t_open, 1)  # this loop's look
            first = round(posted - opened_s, 1) if posted else r["seenAfterS"]
            r["postedAfterS"] = round(posted - opened_s, 2) if posted else None
            r["firstLine"] = text
        time.sleep(0.5)
    r["pcCpu"] = {"before": t559_cpu(c0, c1), "during": t559_cpu(c1, _pc_times())}
    r["timelineS"], r["stageWhy"] = t559_timeline(dev.shell("logcat", "-d", "-v", "epoch", "-s", "ActivityTaskManager:I", "DystopoResume:I", check_ok=False), opened_s)
    _, rsm = srv.call("GET", "/areas/resume")
    r.update({"notificationAfterS": first, "owedWhy": owed, "lastAsk": (((rsm or {}).get("chain") or {}).get("build") or {}).get("lastAsk")})
    home = {}

    def go_home(_b):
        dev.shell("input", "keyevent", "KEYCODE_HOME")
        t_home = time.time()
        while True:  # the activity stops once the launcher has drawn: seconds on a busy PC, so waited for, not assumed
            time.sleep(1)
            _, cpu = srv.call("GET", "/debug/cpu")
            home["started"] = ((cpu or {}).get("foreground") or {}).get("started")
            if home["started"] is False or time.time() - t_home > 20:
                break
        home["stoppedAfterS"] = round(time.time() - t_home, 1)
        time.sleep(2)  # what follows holds off the screen, not on the way there
        home["build"] = {k: _rb_build(srv).get(k) for k in ("state", "done", "of")}
        dump = dev.shell("dumpsys", "notification", "--noredact", check_ok=False) or ""
        home["dumpsys"] = [s.strip() for s in dump.splitlines() if "android.text=String (Building routes" in s][:2]

    w = _rb_watch(dev, srv, on_running=go_home, shot="route-build-background", timeout=300)
    r["frame"] = w.pop("frames").get("route-build-background")
    r["upgrade"] = {**w, **home}
    return r, srv


def _t559_check(what, r, ident, errors):
    """T559: an opening's reading judged: its own ask and time, at Home under the notification, done."""
    errors += t559_opening_errors(what, r)
    up = r["upgrade"]
    if r["leftWork"]:
        errors.append(f"({what}) work was left before the opening: {r['leftWork']}")
    if (up.get("build") or {}).get("state") != "running" or up.get("started") is not False or not up.get("dumpsys"):
        errors.append(f"({what}) at Home the build did not go on under its notification: {up}")
    if up["last"].get("state") != "done" or up["last"].get("area") != ident:
        errors.append(f"({what}) the upgraded graph's build did not end done: {up['last']}")


def t559_scenarios(dev, srv, area, packs, launch, launch_now, out, errors):
    """T559: the scenarios (a) to (c) of the block's comment, inside route-build-notified; returns the server to go on with."""
    r = {}
    try:
        # (a) the upgrade: an old-format graph and mark, then an opening on screen
        r, srv = _t559_opening(dev, srv, launch_now, f"id={area}")
        _, st = srv.call("GET", "/route/status")
        r["rebuildReason"] = [a.get("rebuildReason") for a in ((st or {}).get("areaRouting") or {}).get("areas") or [] if a.get("area") == area]
        _t559_check("T559 a", r, area, errors)
        srv = launch()

        # (b) a route mid-build past a short wait, re-planned on the area's graph once it is ready
        srv.call("POST", f"/areas/fixture/graph-stale?id={area}&holdMs={T559_NAV_HOLD_MS}&ask=1")
        asked, nav = {}, {}

        def route(_b):
            code, body = srv.call("POST", f"/route?from={RB_FROM[0]},{RB_FROM[1]}&to={RB_TO[0]},{RB_TO[1]}&mode=hike&wait=2000", timeout=120)
            _, st = srv.call("GET", "/route/status")
            last = ((st or {}).get("areaRouting") or {}).get("last") or {}
            asked.update(code=code, error=(body or {}).get("error"), message=((body or {}).get("ui") or {}).get("message"),
                         layers=[e.get("layer") for e in last.get("ends") or []], why=[e.get("discBecause") for e in last.get("ends") or []])
            start = ((body or {}).get("route") or {}).get("start") or {}
            fix = f"/location?lat={start.get('lat') or RB_FROM[0]}&lon={start.get('lon') or RB_FROM[1]}&speed=0&accuracy=5"
            srv.call("POST", fix)
            nav["startCode"], _s = srv.call("POST", "/nav/start?route=current", timeout=60)
            srv.call("POST", fix)
            time.sleep(4)  # the start's own camera move
            nav["before"] = _t559_nav_state(dev, srv)
            nav["before"]["building"] = _rb_build(srv).get("state") == "running"

        w = _rb_watch(dev, srv, on_running=route, timeout=300, ident=area)
        time.sleep(8)  # a re-plan, its line and its camera fit would have come by now
        nav["after"] = _t559_nav_state(dev, srv)
        _, st = srv.call("GET", "/route/status")
        nav["replan"] = ((st or {}).get("areaRouting") or {}).get("replan")
        nav["frame"] = dev.screencap("t559-navigating")[0]
        r["navigating"] = nav
        errors += t559_nav_faults(nav.get("before") or {}, nav["after"], nav["replan"], area)
        srv.call("POST", "/nav/stop")
        rep = {}
        until = time.time() + 60
        while time.time() < until:
            _, st = srv.call("GET", "/route/status")
            ar = (st or {}).get("areaRouting") or {}
            rep = {"layers": [e.get("layer") for e in (ar.get("last") or {}).get("ends") or []], "replan": ar.get("replan")}
            # the selection is made before the card takes the route: both are waited for
            if rep["layers"] and all(x == "area" for x in rep["layers"]) and ((rep["replan"] or {}).get("card") or {}).get("did") == "planned":
                break
            time.sleep(1)
        _, cur = srv.call("GET", "/route?wait=0")
        rep["routeId"] = ((cur or {}).get("route") or {}).get("id")
        rep["phase"] = ((cur or {}).get("ui") or {}).get("phase")
        rep["message"] = ((cur or {}).get("ui") or {}).get("message")
        r["route"] = {"asked": asked, "built": w["last"], "after": rep}
        time.sleep(6)  # the card is published before the line is drawn and the camera fitted (seconds on a busy PC)
        r["replannedFrame"] = dev.screencap("t559-replanned")[0]
        if not asked.get("layers") or all(x == "area" for x in asked["layers"]):
            errors.append(f"(T559 b) the route asked mid-build was not answered on discs past its wait (the scenario did not happen): {asked}")
        elif not rep["layers"] or any(x != "area" for x in rep["layers"]) or ((rep.get("replan") or {}).get("last") or {}).get("area") not in (area, "route"):
            errors.append(f"(T559 b) the route was not planned again on the area's graph once ready: {r['route']}")
        errors += t559_taken_faults((nav.get("before") or {}).get("routeId"), rep)
        srv.call("POST", "/route/clear")

        if not packs:
            errors.append("(T559 c) no pack on the debug build covers Paradise: a pack's graph was not tried")
        # (c) a pack's graph, as (a): the pack on again, its graph built if it had none, made old, then an opening on screen
        if packs:
            srv.call("POST", "/areas/fixture/graph-stale?holdMs=0")
            _switch_packs(srv, packs[:1], off=False)
            try:
                srv.call("POST", "/route/build", timeout=120)
                entry, until = {}, time.time() + 180
                while time.time() < until and entry.get("status") not in ("ready", "error", "refused"):
                    time.sleep(1)
                    _, st = srv.call("GET", "/route/status")
                    entry = next((p for p in (st or {}).get("packs") or [] if p.get("pack") == packs[0]), {})
                if entry.get("status") != "ready":
                    errors.append(f"(T559 c) the graph of pack {packs[0]} was not built: {entry.get('status')} {entry.get('error')}")
                else:
                    r["pack"], srv = _t559_opening(dev, srv, launch_now, f"pack={packs[0]}")
                    _t559_check("T559 c", r["pack"], f"pack:{packs[0]}", errors)
                    srv = launch()
            finally:
                _switch_packs(srv, packs[:1], off=True)
                srv.call("POST", f"/areas/fixture/graph-stale?holdMs={RB_HOLD_MS}")
    except Exception as e:
        errors.append(f"(T559) {type(e).__name__}: {e}")
    out["t559"] = r
    if r.get("frame"):
        out["frames"]["t559-upgrade-home"] = r["frame"]
    if (r.get("pack") or {}).get("frame"):
        out["frames"]["t559-pack-home"] = r["pack"]["frame"]
    return srv
# end T559


# T475
# --- features: "Download around" hidden for a place the phone already holds (T475, the idea of 2026-12-07) -----------------
AROUND_HELD_TEXT = "Already on this phone"  # search/SearchOverlay.kt AROUND_HELD
AROUND_SETTLE_S = 3.0
AROUND_INSIDE_Q = "Paradise"  # a place well inside the Rainier pack (full detail: vector and elevation to z14)
AROUND_OUTSIDE_Q = "Packwood"  # a village south of the pack's box (its archive's coarser tiles reach it): its circle outside


def _around_select(srv, q, wait_s=90):
    """`POST /search/select?q=` (the box's choice, a tap's camera move and marker), retried while the index loads (503)."""
    t_end = time.time() + wait_s
    while True:
        code, r = srv.call("POST", f"/search/select?q={urllib.parse.quote(q)}", timeout=120)
        if code != 503 or time.time() > t_end:
            return code, r
        time.sleep(2)


def _around_case(dev, srv, q, want_held, shot, out, errors):
    """One chosen result: the line under the box on the screen, `GET /search/status` `ui.offer`, `ui.aroundHeld` and
    `ui.around`, and `GET /search` the hit's own `aroundHeld`; a frame [shot]."""
    code, sel = _around_select(srv, q)
    name = (((sel or {}).get("selected") or {}).get("name")) if code == 200 else None
    case = {"query": q, "selectCode": code, "name": name}
    out[shot] = case
    if not name:
        errors.append(f"{shot}: POST /search/select?q={q}: {code} {str(sel)[:200]}")
        return
    want = AROUND_HELD_TEXT if want_held else f"Download around {name}"
    n, nodes = dev.wait_for("^" + re.escape(want) + "$", 15)
    time.sleep(AROUND_SETTLE_S)  # the map's tiles drawn under the box (a cold start draws them a few seconds late)
    nodes = dev.nodes()
    case["line"] = n and n["text"]
    # Over a held view the map's own button (T343) reads "Already on this phone" too: counted, not the search line's test.
    case["aroundLines"] = [t for t in dev.texts(nodes) if t.startswith("Download around")]
    case["alreadyLines"] = sum(1 for t in dev.texts(nodes) if t == AROUND_HELD_TEXT)
    _, st = srv.call("GET", "/search/status")
    ui = (st or {}).get("ui") or {}
    case.update(offer=ui.get("offer"), offerText=ui.get("offerText"), aroundHeld=ui.get("aroundHeld"), around=ui.get("around"))
    sel_lat, sel_lon = ((sel or {}).get("selected") or {}).get("lat"), ((sel or {}).get("selected") or {}).get("lon")
    _, hits = srv.call("GET", f"/search?q={urllib.parse.quote(q)}&limit=3" + (f"&lat={sel_lat}&lon={sel_lon}" if sel_lat is not None else ""))
    hit = next((h for h in (hits or {}).get("hits") or [] if h.get("name") == name), None)
    case["hitAroundHeld"] = hit and hit.get("aroundHeld")
    case["png"] = dev.screencap(shot)[0]
    if not n or case["aroundLines"] != ([] if want_held else [want]):
        errors.append(f"{shot}: the line under the box is not {want!r}: 'Download around' lines {case['aroundLines']}, {case['alreadyLines']} 'Already on this phone'")
    if case["offer"] != ("held" if want_held else "around") or case["aroundHeld"] is not want_held or case["hitAroundHeld"] is not want_held:
        errors.append(f"{shot}: offer {case['offer']!r}, ui.aroundHeld {case['aroundHeld']!r}, the hit's aroundHeld {case['hitAroundHeld']!r} (want held {want_held})")


def around_held_step(dev, args):
    """T475: on the debug build at Paradise with the Rainier pack on (full detail: vector and elevation to z14), a chosen
    result whose "Download around" circle the pack holds shows the muted "Already on this phone" in the offer's place (frame
    `around-held`), and one outside the pack's box (found in its coarser tiles) shows "Download around <name>" (frame
    `around-held-offer`); `GET /search/status` `ui.offer` held then around, `ui.aroundHeld` and each hit's `GET /search`
    `aroundHeld` true then false. It adds no area; a pack left off by a killed run of another step is turned on first. The
    search box cleared before and after, the debug build stopped if it was not running, the release build back at Paradise."""
    t0 = time.time()
    pkg = debug.DEBUG_PACKAGE
    if pkg not in dev.shell("pm", "list", "packages", pkg, check_ok=False):
        return fail(f"the debug build ({pkg}) is not installed on {args.serial}: the step reads the offer through debug routes")
    exe = debug.adb_path()
    was_running = debug.app_pid(exe, args.serial, pkg) is not None
    lat, lon = PARADISE
    dev.shell("am", "force-stop", pkg, check_ok=False)
    dev.shell("am", "start", "-W", "-a", "android.intent.action.VIEW", "-d", f"'dystopo://map?lat={lat}&lon={lon}&z=13'", "-n", debug.activity(pkg), timeout=60)
    port = args.port or _free_port()
    srv = DebugServer(port, args.serial)
    errors, out = [], {}
    try:
        srv.call("POST", "/search/clear")
        pack = _paradise_pack(srv)
        out["pack"] = pack
        if not pack:
            return fail("no pack on the debug build covers Paradise (GET /areas/rows)")
        _, rows = srv.call("GET", "/areas/rows")
        out["packWasOff"] = any(x.get("pack") == pack and x.get("off") is True for x in (rows or {}).get("rows") or [])
        if out["packWasOff"]:
            srv.call("POST", f"/areas/rows/off?id=pack:{urllib.parse.quote(pack)}&off=0")
        _around_case(dev, srv, AROUND_INSIDE_Q, True, "around-held", out, errors)
        srv.call("POST", "/search/clear")
        _around_case(dev, srv, AROUND_OUTSIDE_Q, False, "around-held-offer", out, errors)
    except Exception as e:  # reported like Run.step does, after the cleanup
        errors.append(f"{type(e).__name__}: {e}")
    finally:
        try:
            srv.call("POST", "/search/clear")
        except Exception as e:
            print(f"[ui] around-held cleanup: {type(e).__name__}: {e}", file=sys.stderr)
        if not was_running:
            dev.shell("am", "force-stop", pkg, check_ok=False)
        if not args.port:
            dev.adb("forward", "--remove", f"tcp:{port}", check_ok=False)
        if f"package:{PACKAGE}" in dev.shell("pm", "list", "packages", PACKAGE, check_ok=False).split():
            open_map(dev, *PARADISE, 13)
    png = (out.get("around-held") or {}).get("png")
    return {"ok": not errors, **out, "seconds": round(time.time() - t0, 1), **({"png": png} if png else {}),
            **({"error": "; ".join(errors)} if errors else {})}
# end T475

# T476
# --- features: drive directions name the road (T476, the idea of 2026-12-10, way b) -------------------------------------------
# A drive on `rainier` from Longmire up the Paradise road to Box Canyon on Stevens Canyon Road (`devtool route` on an
# OpenMapTiles-schema pack: five directions, every one "the road" before T476, every one named after). The pack is
# `devtool route omt-pack --area rainier-park` (out/rainieromt-outdoors.pmtiles, --names-osm): its graph has no names and the
# directions read them from its `transportation_name` layer. Without it the step drives on the part's Rainier pack (names in
# its graph) and says so in `note`.
DRIVE_NAMES_FROM = (46.7500, -121.8120)  # Longmire
DRIVE_NAMES_TO = (46.7663, -121.6370)  # Box Canyon
DRIVE_NAMES_PACK = "rainieromt"
DRIVE_NAMES_FILE = DRIVE_NAMES_PACK + "-outdoors.pmtiles"
CLASS_WORD = re.compile(r"\b(onto|on|stay on) the (road|highway)\b")  # Directions.classWord's road words in a text


def drive_names_texts(directions):
    """T476, pure (test_android_ui.py): `GET /nav/directions`' texts, and those still naming a road by its class word."""
    texts = [x.get("text") or "" for x in (directions or {}).get("instructions") or []]
    return texts, [t for t in texts if CLASS_WORD.search(t)]


def drive_names_step(dev, args):
    """T476: on the debug build, the drive Longmire to Box Canyon planned on the OpenMapTiles-schema Rainier pack (pushed to
    the debug build's packs folder, the part's Rainier pack off so the drive plans on it), and the route card's directions
    list opened (`POST /nav/directions?open=1`, frame `drive-names`): `GET /nav/directions` names every step (no "the road"
    or "the highway"), `GET /route/status` `roadNames` the lookup's counters (lookups, named, tile reads). Without the pack
    (--names-osm) the drive plans on the part's Rainier pack and `note` says so. Always after: the list closed, the route
    cleared, the pushed pack removed, the Rainier pack on again, the debug build stopped if it was not running, the release
    build back at Paradise."""
    t0 = time.time()
    pkg = debug.DEBUG_PACKAGE
    if pkg not in dev.shell("pm", "list", "packages", pkg, check_ok=False):
        return fail(f"the debug build ({pkg}) is not installed on {args.serial}: the step reads the directions through debug routes")
    exe = debug.adb_path()
    was_running = debug.app_pid(exe, args.serial, pkg) is not None
    lat, lon = DRIVE_NAMES_FROM
    dev.shell("am", "force-stop", pkg, check_ok=False)
    dev.shell("am", "start", "-W", "-a", "android.intent.action.VIEW", "-d", f"'dystopo://map?lat={lat}&lon={lon}&z=11'", "-n", debug.activity(pkg), timeout=60)
    port = args.port or _free_port()
    srv = DebugServer(port, args.serial)
    ext = f"/sdcard/Android/data/{pkg}/files/packs"
    osm = getattr(args, "names_osm", None)
    errors, out = [], {"from": DRIVE_NAMES_FROM, "to": DRIVE_NAMES_TO}
    pushed = False
    rainier = None
    try:
        srv.call("POST", "/route/clear")
        rainier = _paradise_pack(srv)
        out["rainierPack"] = rainier
        if osm and os.path.isfile(osm):
            def ready():  # a vector-only pack is in use, never "usable" (that needs its DEM)
                p = pack_state(srv, DRIVE_NAMES_PACK) or {}
                return bool(p.get("usable") or p.get("inUse"))
            if not ready():
                dev.shell("mkdir", "-p", ext, check_ok=False)
                dev.adb("push", osm, f"{ext}/{DRIVE_NAMES_FILE}", timeout=600)
                dev.shell(f"chmod a+rw {ext}/*", check_ok=False)
                pushed = True
                srv.call("POST", "/reload")
            deadline = time.time() + 120
            while not ready() and time.time() < deadline:
                time.sleep(2)
            out["omt"] = ready()
            if not out["omt"]:
                errors.append(f"{DRIVE_NAMES_FILE} pushed but not usable: {pack_state(srv, DRIVE_NAMES_PACK)}")
            elif rainier and rainier != DRIVE_NAMES_PACK:
                srv.call("POST", f"/areas/rows/off?id=pack:{urllib.parse.quote(rainier)}&off=1")
        else:
            out["omt"] = False
            out["note"] = f"no {DRIVE_NAMES_FILE} (--names-osm; `devtool route omt-pack --area rainier-park`): the drive plans on the Rainier pack, whose graph has names"
        a, b = DRIVE_NAMES_FROM, DRIVE_NAMES_TO
        code, r = srv.call("POST", f"/route?from={a[0]},{a[1]}&to={b[0]},{b[1]}&mode=drive&wait=180000", timeout=300)
        rt = (r or {}).get("route") or {}
        out.update(code=code, distanceM=rt.get("distanceM"), error=(r or {}).get("error"))
        _, st = srv.call("GET", "/route/status")
        out["roadNames"] = (st or {}).get("roadNames")
        dcode, d = srv.call("GET", "/nav/directions?route=current")
        texts, class_words = drive_names_texts(d)
        out.update(directionsCode=dcode, texts=texts, classWords=class_words)
        srv.call("POST", "/nav/directions?open=1")
        first = next((x.get("name") for x in ((d or {}).get("instructions") or [])[1:] if x.get("name")), None)  # a named step's road
        n, _nodes = dev.wait_for(re.escape(first), 15) if first else (None, None)
        time.sleep(1.5)
        out["png"] = dev.screencap("drive-names")[0]
        if code != 200 or dcode != 200 or len(texts) < 3:
            errors.append(f"the drive: POST /route {code} {str(r)[:200]}, GET /nav/directions {dcode}, {len(texts)} directions")
        if class_words:
            errors.append(f"directions naming no road: {class_words}")
        if out["omt"] and not ((out["roadNames"] or {}).get("named") or 0) > 0:
            errors.append(f"no name looked up on the OpenMapTiles pack: roadNames {out['roadNames']}")
        if first and not n:
            errors.append(f"the directions list does not show {first!r}")
        out["listed"] = first
    except Exception as e:  # reported like Run.step does, after the cleanup
        errors.append(f"{type(e).__name__}: {e}")
    finally:
        try:
            srv.call("POST", "/nav/directions?open=0")
            srv.call("POST", "/route/clear")
            if pushed:
                dev.shell("rm", "-f", f"{ext}/{DRIVE_NAMES_FILE}", check_ok=False)
                srv.call("POST", "/reload")
            if rainier and rainier != DRIVE_NAMES_PACK:
                srv.call("POST", f"/areas/rows/off?id=pack:{urllib.parse.quote(rainier)}&off=0")
        except Exception as e:
            print(f"[ui] drive-names cleanup: {type(e).__name__}: {e}", file=sys.stderr)
        if not was_running:
            dev.shell("am", "force-stop", pkg, check_ok=False)
        if not args.port:
            dev.adb("forward", "--remove", f"tcp:{port}", check_ok=False)
        if f"package:{PACKAGE}" in dev.shell("pm", "list", "packages", PACKAGE, check_ok=False).split():
            open_map(dev, *PARADISE, 13)
    out["pushed"] = pushed
    out["seconds"] = round(time.time() - t0, 1)
    return {"ok": not errors, **out, **({"error": "; ".join(errors)} if errors else {})}
# end T476


# T470
# --- features: Settings is a screen, opened from a gear on every view (T470, the owner's "screen, not tab") -----------------
SETTINGS_VIEWS = ("map", "horizon", "panorama", "list")
SETTINGS_PAGE_FROM = {"map": None, "horizon": "navigation", "panorama": "navigation", "list": "navigation"}  # choice (4)


def settings_gear(nodes, w, h):
    """T470, pure (test_android_ui.py): the gear (content description "Settings", no text) among `nodes`, the last in the tree
    (the one drawn on top: the map's gear stays in the tree under a sky view), and whether it stands in the top-right quarter
    of a `w` by `h` screen; (None, False) when absent."""
    g = next((n for n in reversed(nodes) if n.get("desc") == "Settings" and not n.get("text") and n.get("bounds")), None)
    if not g:
        return None, False
    x0, y0, x1, y1 = g["bounds"]
    return g, (x0 + x1) / 2 > w / 2 and (y0 + y1) / 2 < h / 2


def settings_view_state(srv, view):
    """T470: what must survive Settings on [view]: the view in front (`GET /panorama` `showing`), the map's camera
    (`GET /camera`, rounded), the Panorama's aim (`GET /panorama` `aim`)."""
    _, p = srv.call("GET", "/panorama")
    p = p or {}
    st = {"showing": p.get("showing")}
    if view == "map":
        _, cam = srv.call("GET", "/camera")
        cam = cam or {}
        st["camera"] = [round(cam[k], 5) if isinstance(cam.get(k), (int, float)) else cam.get(k) for k in ("lat", "lon", "zoom", "bearing")]
    if view == "panorama":
        a = p.get("aim") or {}
        st["aim"] = [a.get("bearingDeg"), a.get("tiltDeg"), a.get("fovDeg")]
    return st


def settings_from_views_step(dev, args):
    """T470: on the debug build (beside the release one) at Paradise z13, for each view (map, Horizon, Panorama with its aim set
    to 123 degrees, List): the gear stands at the view's top right (frame `settings-from-views-<view>-gear`), a tap opens
    Settings from that view (`GET /settings/layout` `origin`; the list from the map, Navigation and tracking from a sky view;
    frame `settings-from-views-<view>-open`), and Back shows the view again with its state (the map's camera and the
    Panorama's aim read before and after). Then Settings › Data and storage › Storage ›, from the map by taps and from the
    Panorama by `POST /settings/open?group=data&origin=panorama`: Back on Storage returns to Settings on its page (frame
    `settings-from-views-storage-back`), Back again to the view. Then the screen at 720 dp (`wm density`: two panes, frame
    `settings-from-views-720dp`) and at font scale 2.0 (frames `settings-from-views-font2-list`, `-font2-navigation`), both
    put back."""
    t0 = time.time()
    pkg = debug.DEBUG_PACKAGE
    if pkg not in dev.shell("pm", "list", "packages", pkg, check_ok=False):
        return fail(f"the debug build ({pkg}) is not installed on {args.serial}: the step reads Settings through debug routes")
    exe = debug.adb_path()
    was_running = debug.app_pid(exe, args.serial, pkg) is not None
    lat, lon = PARADISE
    uri = f"'dystopo://map?lat={lat}&lon={lon}&z=13'"
    dev.shell("am", "force-stop", pkg, check_ok=False)
    dev.shell("am", "start", "-W", "-a", "android.intent.action.VIEW", "-d", uri, "-n", debug.activity(pkg), timeout=60)
    port = args.port or _free_port()
    srv = DebugServer(port, args.serial)
    errors, out = [], {"views": {}}
    before = {}

    def layout():
        _, j = srv.call("GET", "/settings/layout")
        j = j or {}
        return {k: j.get(k) for k in ("open", "group", "origin", "behind", "twoPane")}

    def back():
        dev.shell("input", "keyevent", "KEYCODE_BACK")
        time.sleep(1.5)

    def switch(view):
        srv.call("POST", f"/horizon/switch?to={view}")
        if view == "panorama":
            srv.call("GET", "/panorama?wait=60000")
            srv.call("POST", "/panorama?bearing=123&tilt=2&fov=50")  # an aim of its own, so the check shows it kept
        time.sleep(2)

    try:
        time.sleep(3)
        _, st = srv.call("GET", "/settings")
        before["steering"] = (st or {}).get("panoramaSteering")
        srv.call("POST", "/settings?panoramaSteering=drag")  # the aim stays where set (Follow turns with the phone)
        before["font"] = dev.shell("settings", "get", "system", "font_scale", check_ok=False).strip()
        srv.call("POST", "/settings/ui?open=0")
        w, h, _d = screen(dev)
        # 1. The gear on each view; Back from Settings shows the view as it was.
        for view in SETTINGS_VIEWS:
            r = out["views"][view] = {}
            switch(view)
            st0 = settings_view_state(srv, view)
            nodes = dev.nodes()
            gear, top_right = settings_gear(nodes, w, h)
            r["gear"] = gear and gear["bounds"]
            r["gearPng"] = dev.screencap(f"settings-from-views-{view}-gear")[0]
            if not gear or not top_right:
                errors.append(f"{view}: no Settings gear at the top right ({r['gear']})")
                continue
            dev.tap(gear)
            time.sleep(1.5)
            r["opened"] = lay = layout()
            want = {"open": True, "origin": view, "group": SETTINGS_PAGE_FROM[view]}
            if any(lay.get(k) != v for k, v in want.items()):
                errors.append(f"{view}: the gear opened {lay}, not {want}")
            r["openPng"] = dev.screencap(f"settings-from-views-{view}-open")[0]
            back()
            r["afterBack"] = lay2 = layout()
            st1 = settings_view_state(srv, view)
            r["before"], r["after"] = st0, st1
            if lay2.get("open") is not False:
                errors.append(f"{view}: Back left Settings open ({lay2})")
            if st0 != st1 or st1.get("showing") != view:
                errors.append(f"{view}: Back did not show the view as it was: {st0} then {st1}")
        # 2. A screen Settings opens returns to Settings on Back: Storage from the map (taps) and from the Panorama.
        switch("map")
        sto = out["storage"] = {}
        open_settings(dev, "Data and storage", r"^Storage ›$")
        dev.tap_text(r"^Storage ›$")
        time.sleep(1.5)
        sto["whileOpen"] = layout()  # closed, waiting behind Storage
        if not (sto["whileOpen"].get("open") is False and sto["whileOpen"].get("behind") is True):
            errors.append(f"Storage › did not open Storage with Settings waiting behind it: {sto['whileOpen']}")
        back()
        sto["afterBack"] = lay = layout()
        sto["backPng"] = dev.screencap("settings-from-views-storage-back")[0]
        if not (lay.get("open") is True and lay.get("group") == "data" and lay.get("behind") is False):
            errors.append(f"Back on Storage opened from Settings did not return to Settings > Data and storage: {sto['whileOpen']} then {lay}")
        back()  # the page came from the list: to the list
        back()
        sto["closed"] = layout()
        sto["mapAfter"] = settings_view_state(srv, "map").get("showing")
        if sto["closed"].get("open") is not False or sto["mapAfter"] != "map":
            errors.append(f"Back twice more did not close Settings over the map: {sto['closed']}, {sto['mapAfter']}")
        srv.call("POST", "/settings/open?group=data&origin=panorama")
        time.sleep(1.5)
        dev.tap_text(r"^Storage ›$")
        time.sleep(1.5)
        sto["panoramaStoragePng"] = dev.screencap("settings-from-views-storage-over-panorama")[0]
        back()
        sto["panoramaAfterBack"] = lay = layout()
        back()
        sto["panoramaClosed"] = layout()
        sto["panoramaShowing"] = settings_view_state(srv, "panorama").get("showing")
        if not (lay.get("open") is True and lay.get("origin") == "panorama") or sto["panoramaShowing"] != "panorama":
            errors.append(f"Storage from Settings over the Panorama: Back gave {lay}, then {sto['panoramaClosed']} with {sto['panoramaShowing']} in front")
        switch("map")
        # 3. Two panes at 720 dp (the density lowered so the phone is 720 dp wide), and font scale 2.0.
        wide = out["twoPane"] = {}
        dpi = int(round(w * 160 / 720))
        dev.shell("wm", "density", str(dpi))
        time.sleep(4)
        srv.call("POST", "/settings/open?group=navigation&origin=map")
        time.sleep(2)
        wide["layout"] = layout()
        wide["png"] = dev.screencap("settings-from-views-720dp")[0]
        srv.call("POST", "/settings/ui?open=0")
        dev.shell("wm", "density", "reset")
        time.sleep(4)
        if wide["layout"].get("twoPane") is not True:
            errors.append(f"at 720 dp Settings did not draw two panes: {wide['layout']}")
        big = out["font2"] = {}
        dev.shell("settings", "put", "system", "font_scale", "2.0")
        time.sleep(3)
        switch("map")
        gear, _tr = settings_gear(dev.nodes(), w, h)
        if gear:
            dev.tap(gear)
            time.sleep(1.5)
        big["list"] = layout()
        big["listPng"] = dev.screencap("settings-from-views-font2-list")[0]
        srv.call("POST", "/settings/open?origin=horizon")
        time.sleep(2)
        big["navigation"] = layout()
        big["navigationPng"] = dev.screencap("settings-from-views-font2-navigation")[0]
        if big["list"].get("open") is not True or big["navigation"].get("group") != "navigation":
            errors.append(f"at font 2.0: {big['list']}, {big['navigation']}")
    finally:
        try:
            srv.call("POST", "/settings/ui?open=0")
            dev.shell("wm", "density", "reset", check_ok=False)
            dev.shell("settings", "put", "system", "font_scale", before.get("font") if before.get("font") not in (None, "", "null") else "1.0", check_ok=False)
            srv.call("POST", "/horizon/switch?to=map")
            if before.get("steering"):
                srv.call("POST", f"/settings?panoramaSteering={before['steering']}")
        except Exception as e:  # reported by the checks above; never raised over the result
            print(f"[ui] settings-from-views cleanup: {type(e).__name__}: {e}", file=sys.stderr)
        if not was_running:
            dev.shell("am", "force-stop", pkg, check_ok=False)
        if not args.port:
            dev.adb("forward", "--remove", f"tcp:{port}", check_ok=False)
        if f"package:{PACKAGE}" in dev.shell("pm", "list", "packages", PACKAGE, check_ok=False).split():
            open_map(dev, *PARADISE, 13)
    out["seconds"] = round(time.time() - t0, 1)
    return {"ok": not errors, **out, **({"error": "; ".join(errors)} if errors else {})}
# end T470


# T497
# --- features-sky: the live camera under the Panorama, with the freeze (ADR 0083 pass 1) --------------------------------------
CAMERA_SWITCH = "^Camera$"  # PanoramaStrings.CAMERA
CAMERA_SENTENCE = "^Dystopo uses the camera to show the view behind the names"  # CameraPermission.SENTENCE
CAMERA_BLOCKED = "^Camera access is off for Dystopo"  # CameraPermission.BLOCKED_LINE
CAMERA_FROZEN = "^Frozen: tap the view to go live"  # PanoramaStrings.FROZEN
CAMERA_DENY = r"^Don.t allow$"  # the system's permission dialog (API 35)
CAMERA_AIM = "350,5,0"  # a simulated attitude at Paradise: toward Mount Rainier, 5 degrees up, no roll
CAMERA_STILL_AIM = "350,12,0"  # the still: Mount Rainier's summit (about 12 degrees up from Paradise) near the centre
CAMERA_SUN_AT = "2026-06-21T20:00:00Z"  # the Sun layer pinned to one instant


def camera_still(raster, plot, fov_deg, share=0.5):
    """T497: a still for `POST /panorama?backdrop=<file>` from a frame of the Panorama's own look: the centred 4:3 region
    `share` of the plot's width ([plot] x0, y0, x1, y1 px in the frame), and the angle across its width (the plot spans
    [fov_deg] across). Fitted back in the box upright, the still fills the box's width, so the camera look's lines drawn at
    that angle must lie on the still's skyline. (Raster, angle across)."""
    x0, y0, x1, y1 = plot
    w = int(round((x1 - x0) * share))
    h = int(round(w * 3 / 4))
    cx, cy = (x0 + x1) // 2, (y0 + y1) // 2
    left, top = cx - w // 2, cy - h // 2
    out = check.Raster(w, h)
    for y in range(h):
        i = ((top + y) * raster.w + left) * 3
        out.data[y * w * 3:(y + 1) * w * 3] = raster.data[i:i + w * 3]
    across = math.degrees(2 * math.atan(w / (x1 - x0) * math.tan(math.radians(fov_deg) / 2)))
    return out, across


def panorama_camera_step(dev, args):
    """T497 (ADR 0083 pass 1; `0083-passes-and-debug-surface.md`'s tool step): on the debug build at Paradise, the Panorama
    following a simulated attitude (toward Mount Rainier, so nothing depends on the emulator's sensors; the Sun layer pinned
    to one instant and Satellites off, so nothing depends on the clock or the GNSS), the camera permission reset first (never
    asked). By taps: "Camera" under Follow phone shows the sentence before the system's dialog (`panorama-camera-sentence`),
    "Continue" the system's dialog (`panorama-camera-dialog`), refused once (`panorama-camera-refused-once`: the switch off,
    `permission` denied), asked and refused again, so for good: a tap shows the blocked line with "Open settings"
    (`panorama-camera-refused-for-good`; `backdrop.error` names `adb shell pm grant`). Granted (`pm grant`), a tap turns the
    camera on: `backdrop.frames` rises across two reads 2 s apart and `bound` is true, upright (`panorama-camera-upright`) and
    on its side (`panorama-camera-sideways`), each with the image's share of the box and its centre against the box's; a tap
    on the view freezes it (`panorama-camera-frozen`: the frozen line, the frames still held) and another lets it go;
    Settings over it (`panorama-camera-settings`: `bound` false) and closed (`bound` true again); the QR scanner over it
    (`panorama-camera-scanner`: `bound` false, the scanner's own frames rising) and closed; Home (`panorama-camera-home`, the
    launcher: `bound` false) and back. Last the still: a 4:3 crop (half the width) of the Panorama's own look at the aim raised to
    the summit, set as the backdrop at its known angle (`panorama-camera-still`): the box takes that angle and the camera
    look's crest lines lie on the still's skyline, drawn at twice the scale.
    Always after: the backdrop off, the attitude and the pins let go, the steering and the layers as found, the permission
    granted again (as the install grants it), the debug build stopped if it was not running."""
    t0 = time.time()
    pkg = debug.DEBUG_PACKAGE
    if pkg not in dev.shell("pm", "list", "packages", pkg, check_ok=False):
        return fail(f"the debug build ({pkg}) is not installed on {args.serial}: the step reads the backdrop through debug routes")
    exe = debug.adb_path()
    was_running = debug.app_pid(exe, args.serial, pkg) is not None
    perm = "android.permission.CAMERA"
    # The permission never asked: revoked, its flags cleared, the app's "asked" flag gone (a revoke stops the app).
    dev.shell("pm", "revoke", pkg, perm, check_ok=False)
    dev.shell("pm", "clear-permission-flags", pkg, perm, "user-set", "user-fixed", check_ok=False)
    dev.shell("run-as", pkg, "rm", "-f", "shared_prefs/camera.xml", check_ok=False)
    lat, lon = PARADISE
    dev.shell("am", "force-stop", pkg, check_ok=False)
    dev.shell("am", "start", "-W", "-a", "android.intent.action.VIEW", "-d", f"'dystopo://map?lat={lat}&lon={lon}&z=13'", "-n", debug.activity(pkg), timeout=60)
    port = args.port or _free_port()
    srv = DebugServer(port, args.serial)
    errors, out = [], {"frames": {}}
    before = {}
    w, h, _d = screen(dev)

    def pano(wait=0):
        _, j = srv.call("GET", f"/panorama?wait={wait}" if wait else "/panorama")
        return j or {}

    def bd():
        return pano().get("backdrop") or {}

    def shot(name):
        out["frames"][name] = dev.screencap(name)[0]

    def wait_bd(pred, seconds=10):
        deadline = time.time() + seconds
        while True:
            b = bd()
            if pred(b) or time.time() > deadline:
                return b
            time.sleep(0.5)

    def tap_camera():
        n, _nodes = dev.wait_for(CAMERA_SWITCH, 10)
        if not n:
            errors.append("no Camera switch under Follow phone")
            return False
        dev.tap(n)
        time.sleep(1.0)
        return True

    def ask_and_refuse(label):
        if not tap_camera():
            return
        s, nodes = dev.wait_for(CAMERA_SENTENCE, 8)
        if not s:
            errors.append(f"{label}: no sentence before the system's dialog (texts: {dev.texts(nodes)[:20]})")
            return
        if label == "first":
            shot("panorama-camera-sentence")
        dev.tap_text("^Continue$")
        deny, nodes = dev.wait_for(CAMERA_DENY, 10)
        if label == "first":
            shot("panorama-camera-dialog")
        if not deny:
            errors.append(f"{label}: no system dialog with Don't allow (texts: {dev.texts(nodes)[:20]})")
            return
        dev.tap(deny)
        time.sleep(1.5)

    def framed(label):
        """Two reads 2 s apart: the frames rise and a camera is bound; the image's share and centres."""
        b1 = wait_bd(lambda b: b.get("bound") and (b.get("frames") or 0) > 0, 20)
        time.sleep(2)
        b2 = bd()
        r = {k: b2.get(k) for k in ("bound", "cameraId", "frozen", "streamPx", "streamRotationDeg", "shownPx", "imageShare", "fovDeg", "source")}
        r["framesRise"] = [b1.get("frames"), b2.get("frames")]
        r["viewCentre"] = (b2.get("viewPx") or {}).get("centrePx")
        r["imageCentre"] = (b2.get("previewPx") or {}).get("centrePx")
        r["aimFovDeg"] = (pano().get("aim") or {}).get("fovDeg")
        if not (b2.get("bound") and b2.get("cameraId") and (b2.get("frames") or 0) > (b1.get("frames") or 0)):
            errors.append(f"{label}: the camera gives no frames or is not bound: {r}")
        if r["viewCentre"] and r["imageCentre"] and max(abs(a - c) for a, c in zip(r["viewCentre"], r["imageCentre"])) > 1:
            errors.append(f"{label}: the image's centre {r['imageCentre']} is not the box's {r['viewCentre']}")
        return r

    try:
        time.sleep(3)
        _, st = srv.call("GET", "/settings")
        before["steering"] = (st or {}).get("panoramaSteering")
        before["satellites"] = (st or {}).get("horizonSatellites")
        srv.call("POST", "/settings?panoramaSteering=follow&horizonSatellites=0&panoramaCamera=0")
        srv.call("POST", "/horizon/switch?to=panorama", timeout=30)
        srv.call("POST", f"/panorama?attitude={CAMERA_AIM}&attitudeNoise=0&sunAt={CAMERA_SUN_AT}")
        p = pano(60000)
        out["unasked"] = (p.get("backdrop") or {}).get("permission")
        if out["unasked"] != "unasked":
            errors.append(f"the permission did not start unasked: {out['unasked']}")
        out["switchPx"] = (p.get("backdrop") or {}).get("buttonPx")
        # 1. The sentence and the dialog, refused once.
        ask_and_refuse("first")
        b = bd()
        out["refusedOnce"] = {k: b.get(k) for k in ("on", "permission", "showing", "error")}
        shot("panorama-camera-refused-once")
        if b.get("permission") != "denied" or b.get("on") or b.get("showing"):
            errors.append(f"refused once: the switch is not off with the permission denied: {out['refusedOnce']}")
        # 2. Asked again and refused for good; a tap then shows the blocked line.
        ask_and_refuse("second")
        tap_camera()
        n, nodes = dev.wait_for(CAMERA_BLOCKED, 8)
        b = bd()
        out["refusedForGood"] = {k: b.get(k) for k in ("on", "permission", "error", "line")}
        shot("panorama-camera-refused-for-good")
        if not n or b.get("permission") != "blocked" or "pm grant" not in str(b.get("error")):
            errors.append(f"refused for good: no blocked line or permission {out['refusedForGood']} (texts: {dev.texts(nodes)[:20]})")
        if dev.find("^Open settings$", nodes) is None:
            errors.append("the blocked line has no Open settings")
        not_now = dev.find("^Not now$", nodes)
        if not_now:
            dev.tap(not_now)
        # 3. Granted: the camera on, upright then on its side.
        dev.shell("pm", "grant", pkg, perm)
        tap_camera()
        out["upright"] = framed("upright")
        shot("panorama-camera-upright")
        before["lock"] = dev.shell("settings", "get", "system", "accelerometer_rotation", check_ok=False).strip()
        dev.shell("settings", "put", "system", "accelerometer_rotation", "0")
        if emu_turn_upright(dev) is not None:
            dev.adb("emu", "rotate", check_ok=False)
            time.sleep(4)
            out["sideways"] = framed("sideways")
            shot("panorama-camera-sideways")
            emu_turn_upright(dev)
            time.sleep(3)
        else:
            out["sideways"] = {"skipped": "no emulator console"}
        # 4. A tap on the view freezes it (clear of the names, under the level line), another lets it go.
        wait_bd(lambda b: b.get("bound"), 10)
        p = pano()
        rect = (p.get("plot") or {}).get("rectPx") or [0, 0, w, h]
        boxes = [n.get("box") for n in pano_names(p) if n.get("box")]
        spot = None
        for fy in (0.85, 0.75, 0.65, 0.55):
            for fx in (0.5, 0.35, 0.65):
                x, y = rect[0] + (rect[2] - rect[0]) * fx, rect[1] + (rect[3] - rect[1]) * fy
                if not any(bx[0] - 60 <= x - rect[0] <= bx[2] + 60 and bx[1] - 60 <= y - rect[1] <= bx[3] + 60 for bx in boxes):
                    spot = (int(x), int(y))
                    break
            if spot:
                break
        spot = spot or (rect[0] + (rect[2] - rect[0]) // 2, rect[1] + (rect[3] - rect[1]) * 3 // 4)
        dev.shell("input", "tap", str(spot[0]), str(spot[1]))
        b = wait_bd(lambda b: b.get("frozen"), 5)
        n, _ = dev.wait_for(CAMERA_FROZEN, 5)
        out["frozen"] = {"tapAt": spot, "frozen": b.get("frozen"), "line": b.get("line"), "frozenRaw": (pano().get("heading") or {}).get("frozenRaw")}
        shot("panorama-camera-frozen")
        if not b.get("frozen") or not n:
            errors.append(f"a tap on the view did not freeze it: {out['frozen']}")
        dev.shell("input", "tap", str(spot[0]), str(spot[1]))
        b = wait_bd(lambda b: not b.get("frozen"), 5)
        out["frozen"]["letGo"] = not b.get("frozen")
        if b.get("frozen"):
            errors.append("a second tap did not let the frame go")
        # 5. Settings over it: unbound; closed: bound again.
        srv.call("POST", "/settings/open?origin=panorama")
        b = wait_bd(lambda b: b.get("bound") is False, 8)
        out["settings"] = {"over": b.get("bound"), "error": b.get("error")}
        shot("panorama-camera-settings")
        srv.call("POST", "/settings/ui?open=0")
        b = wait_bd(lambda b: b.get("bound") is True, 10)
        out["settings"]["closed"] = b.get("bound")
        if out["settings"]["over"] is not False or out["settings"]["closed"] is not True:
            errors.append(f"Settings over the Panorama: bound {out['settings']}, not false then true")
        # 6. The scanner over it: the backdrop unbound, the scanner's own frames rising; closed: bound again.
        srv.call("POST", "/share/scan/ui?open=1")
        b = wait_bd(lambda b: b.get("bound") is False, 8)
        time.sleep(2)
        _, s1 = srv.call("GET", "/share/scan")
        time.sleep(2)
        _, s2 = srv.call("GET", "/share/scan")
        out["scanner"] = {"over": b.get("bound"), "scannerFrames": [(s1 or {}).get("frames"), (s2 or {}).get("frames")], "scannerError": (s2 or {}).get("error")}
        shot("panorama-camera-scanner")
        srv.call("POST", "/share/scan/ui?open=0")
        b = wait_bd(lambda b: b.get("bound") is True, 10)
        out["scanner"]["closed"] = b.get("bound")
        if out["scanner"]["over"] is not False or out["scanner"]["closed"] is not True or not ((s2 or {}).get("frames") or 0) > ((s1 or {}).get("frames") or 0):
            errors.append(f"the scanner over the Panorama: {out['scanner']} (bound false then true, its own frames rising)")
        # 7. Home: unbound in the background; back: bound again.
        dev.shell("input", "keyevent", "KEYCODE_HOME")
        b = wait_bd(lambda b: b.get("bound") is False, 8)
        out["home"] = {"bound": b.get("bound"), "error": b.get("error")}
        shot("panorama-camera-home")
        dev.shell("am", "start", "-n", debug.activity(pkg), check_ok=False)
        b = wait_bd(lambda b: b.get("bound") is True, 15)
        out["home"]["back"] = b.get("bound")
        if out["home"]["bound"] is not False or out["home"]["back"] is not True:
            errors.append(f"Home: bound {out['home']}, not false then true")
        # 8. The still: the Panorama's own look, cropped 4:3 and set as the backdrop at its known angle. The aim raised
        # to the summit's height first, so the crop around the centre holds the skyline.
        srv.call("POST", f"/panorama?backdrop=none&attitude={CAMERA_STILL_AIM}&attitudeNoise=0")
        time.sleep(1.5)
        p = pano(30000)
        rect = (p.get("plot") or {}).get("rectPx")
        fov = (p.get("aim") or {}).get("fovDeg")
        raw = dev.capture(png=True)
        still, across = camera_still(check.decode_png(raw), rect, fov)
        local = os.path.join(dev.out, "panorama-camera-still-source.png")
        check.encode_png(still, local)
        dev.adb("push", local, f"/sdcard/Android/data/{pkg}/files/panorama-camera-still.png")
        _, j = srv.call("POST", f"/panorama?backdrop=panorama-camera-still.png&backdropFov={across:.4f}")
        b = (j or {}).get("backdrop") or {}
        out["still"] = {"lookFovDeg": fov, "stillPx": [still.w, still.h], "stillAcrossDeg": round(across, 3), "boxFovDeg": (b.get("fovDeg") or {}).get("box"),
                        "aimFovDeg": ((j or {}).get("aim") or {}).get("fovDeg"), "kind": b.get("kind"), "imageShare": b.get("imageShare")}
        time.sleep(1.5)
        shot("panorama-camera-still")
        # Upright a 4:3 still fills the box's width, so the box spans the still's own angle: the lines are drawn at it.
        if b.get("kind") != "still" or out["still"]["aimFovDeg"] is None or abs(out["still"]["aimFovDeg"] - across) > 0.05:
            errors.append(f"the still at its angle does not set the box to that angle: {out['still']}")
    finally:
        try:
            srv.call("POST", "/panorama?backdrop=none&attitude=none&sunAt=none")
            dev.shell("settings", "put", "system", "accelerometer_rotation", before.get("lock") if before.get("lock") in ("0", "1") else "1", check_ok=False)
            srv.call("POST", "/horizon/switch?to=map")
            if before.get("steering"):
                srv.call("POST", f"/settings?panoramaSteering={before['steering']}")
            if before.get("satellites") is not None:
                srv.call("POST", f"/settings?horizonSatellites={1 if before['satellites'] else 0}")
        except Exception as e:  # reported by the checks above; never raised over the result
            print(f"[ui] panorama-camera cleanup: {type(e).__name__}: {e}", file=sys.stderr)
        dev.shell("pm", "grant", pkg, perm, check_ok=False)
        dev.shell("rm", "-f", f"/sdcard/Android/data/{pkg}/files/panorama-camera-still.png", check_ok=False)
        if not was_running:
            dev.shell("am", "force-stop", pkg, check_ok=False)
        if not args.port:
            dev.adb("forward", "--remove", f"tcp:{port}", check_ok=False)
        if f"package:{PACKAGE}" in dev.shell("pm", "list", "packages", PACKAGE, check_ok=False).split():
            open_map(dev, *PARADISE, 13)
    frames = out.pop("frames")
    out["seconds"] = round(time.time() - t0, 1)
    return {"ok": not errors, "png": frames.get("panorama-camera-upright"), "frames": frames, **out, **({"error": "; ".join(errors)} if errors else {})}
# end T497


# T500
# --- features-sky: "1x", the Panorama zoomed to the camera's arc (ADR 0083 pass 0) ---------------------------------------------
ONE_X = "^1x"  # PanoramaOneX.LABEL (its spoken label starts with it)


def one_x_pressed(before, after, now):
    """T500, pure (test_android_ui.py): the faults of one press of "1x": the field of view [after] the press against the arc
    the route said it takes ([now], `GET /panorama` `oneX.now`), and that it changed from [before]. A list of strings."""
    faults = []
    want = (now or {}).get("fovDeg")
    if after is None or want is None:
        return [f"no field of view after the press ({after}) or no arc ({want})"]
    if abs(after - want) > 0.05:
        faults.append(f"the field of view {after} is not the arc's {want}")
    if before is not None and abs(after - before) < 1:
        faults.append(f"the field of view did not change ({before} to {after})")
    return faults


def panorama_1x_step(dev, args):
    """T500 (ADR 0083 pass 0; the idea of 2026-12-05, its Plan): on the debug build at Paradise, the Panorama in Drag (the Sun
    layer pinned to one instant and Satellites off, so nothing depends on the clock or the GNSS), zoomed out once from the
    opening's 60 degrees: "1x" stands at Zoom in's left, and a tap on it sets `aim.fovDeg` to the arc `oneX.now` gives (the
    first back camera's angle across the display upright: the sensor's short side; `panorama-1x-upright`). Turned on its side
    (`emu rotate`, auto-rotate off), zoomed out and tapped again: the long side's arc (`panorama-1x-sideways`). Then Follow
    phone on a simulated attitude with the camera on (`backdrop=camera`): "1x" and the zoom buttons are gone and
    `POST /panorama?oneX=1` answers 409 (`panorama-1x-camera`). The arc per camera, aspect and axis is in `cameras`; the
    emulator's camera reports made-up figures, so the values only check the arithmetic and the button, not a phone.
    Always after: the camera off, the attitude and the pins let go, the rotation lock, the steering and the layers as found,
    the debug build stopped if it was not running."""
    t0 = time.time()
    pkg = debug.DEBUG_PACKAGE
    if pkg not in dev.shell("pm", "list", "packages", pkg, check_ok=False):
        return fail(f"the debug build ({pkg}) is not installed on {args.serial}: the step presses 1x through debug routes")
    exe = debug.adb_path()
    was_running = debug.app_pid(exe, args.serial, pkg) is not None
    lat, lon = PARADISE
    dev.shell("am", "force-stop", pkg, check_ok=False)
    dev.shell("am", "start", "-W", "-a", "android.intent.action.VIEW", "-d", f"'dystopo://map?lat={lat}&lon={lon}&z=13'", "-n", debug.activity(pkg), timeout=60)
    port = args.port or _free_port()
    srv = DebugServer(port, args.serial)
    errors, out = [], {"frames": {}}
    before = {}

    def pano(wait=0):
        _, j = srv.call("GET", f"/panorama?wait={wait}" if wait else "/panorama")
        return j or {}

    def shot(name):
        out["frames"][name] = dev.screencap(name)[0]

    def press(label):
        """Zoomed out once, then "1x" tapped: the field of view before and after, the arc, the boxes."""
        srv.call("POST", "/panorama?zoom=out")
        time.sleep(1.0)
        p = pano(30000)
        fov0 = (p.get("aim") or {}).get("fovDeg")
        n, nodes = dev.wait_for(ONE_X, 10)
        if not n:
            errors.append(f"{label}: no 1x button (texts: {dev.texts(nodes)[:20]})")
            return {"before": fov0}
        dev.tap(n)
        time.sleep(1.5)
        p = pano(30000)
        o = p.get("oneX") or {}
        boxes = (p.get("overlays") or {}).get("boxes") or {}
        r = {"before": fov0, "after": (p.get("aim") or {}).get("fovDeg"), "now": o.get("now"), "last": o.get("last"),
             "presses": o.get("presses"), "oneXPx": boxes.get("oneX"), "zoomInPx": boxes.get("zoomIn"), "overlap": (p.get("overlays") or {}).get("overlap")}
        errors.extend(f"{label}: {f}" for f in one_x_pressed(r["before"], r["after"], r["now"]))
        x, z = r["oneXPx"], r["zoomInPx"]
        if not (x and z and x[2] <= z[0] and abs(x[1] - z[1]) <= 1 and abs(x[3] - z[3]) <= 1):
            errors.append(f"{label}: 1x {x} does not stand at Zoom in's left {z}")
        if r["overlap"]:
            errors.append(f"{label}: overlays overlap {r['overlap']}")
        return r

    try:
        time.sleep(3)
        _, st = srv.call("GET", "/settings")
        before["steering"] = (st or {}).get("panoramaSteering")
        before["satellites"] = (st or {}).get("horizonSatellites")
        srv.call("POST", "/settings?panoramaSteering=drag&horizonSatellites=0&panoramaCamera=0")
        srv.call("POST", "/horizon/switch?to=panorama", timeout=30)
        srv.call("POST", f"/panorama?sunAt={CAMERA_SUN_AT}&bearing=350&tilt=5")
        p = pano(60000)
        out["openingFovDeg"] = (p.get("aim") or {}).get("fovDeg")
        out["cameras"] = (p.get("oneX") or {}).get("cameras")
        out["fallbackDeg"] = (p.get("oneX") or {}).get("fallbackDeg")
        if not (p.get("oneX") or {}).get("shown"):
            errors.append(f"1x does not stand in Drag: {p.get('oneX')}")
        # 1. Upright.
        out["upright"] = press("upright")
        shot("panorama-1x-upright")
        # 2. On its side.
        before["lock"] = dev.shell("settings", "get", "system", "accelerometer_rotation", check_ok=False).strip()
        dev.shell("settings", "put", "system", "accelerometer_rotation", "0")
        if emu_turn_upright(dev) is not None:
            dev.adb("emu", "rotate", check_ok=False)
            time.sleep(4)
            out["sideways"] = press("sideways")
            shot("panorama-1x-sideways")
            if not (out["sideways"].get("now") or {}).get("sideways"):
                errors.append(f"sideways: the arc is not the sideways one: {out['sideways'].get('now')}")
            up, side = (out["upright"].get("now") or {}).get("acrossDeg"), (out["sideways"].get("now") or {}).get("acrossDeg")
            if up is not None and side is not None and not side > up:
                errors.append(f"the arc on its side ({side}) is not wider than upright ({up}): the axes are not the sensor's long and short sides")
            emu_turn_upright(dev)
            time.sleep(3)
        else:
            out["sideways"] = {"skipped": "no emulator console"}
        # 3. Following with the camera on: 1x leaves with the zoom buttons (ADR 0083 item 6), and its route answers 409.
        srv.call("POST", "/settings?panoramaSteering=follow")
        srv.call("POST", f"/panorama?attitude={CAMERA_AIM}&attitudeNoise=0&backdrop=camera")
        deadline = time.time() + 15
        while time.time() < deadline and not ((pano().get("backdrop") or {}).get("showing")):
            time.sleep(0.5)
        time.sleep(1.5)
        p = pano()
        nodes = dev.nodes()
        code, j = srv.call("POST", "/panorama?oneX=1")
        boxes = (p.get("overlays") or {}).get("boxes") or {}
        out["camera"] = {"showing": (p.get("backdrop") or {}).get("showing"), "shown": (p.get("oneX") or {}).get("shown"),
                         "oneXOnScreen": dev.find(ONE_X, nodes) is not None, "zoomBoxes": [k for k in ("zoomIn", "zoomOut", "oneX") if k in boxes],
                         "post": code, "postError": (j or {}).get("error")}
        shot("panorama-1x-camera")
        if not out["camera"]["showing"]:
            errors.append(f"the camera's look did not show: {p.get('backdrop', {}).get('error')}")
        elif out["camera"]["shown"] or out["camera"]["oneXOnScreen"] or out["camera"]["zoomBoxes"] or code != 409:
            errors.append(f"with the camera on, 1x or the zoom buttons stand, or oneX=1 did not answer 409: {out['camera']}")
    finally:
        try:
            srv.call("POST", "/panorama?backdrop=none&attitude=none&sunAt=none")
            dev.shell("settings", "put", "system", "accelerometer_rotation", before.get("lock") if before.get("lock") in ("0", "1") else "1", check_ok=False)
            srv.call("POST", "/horizon/switch?to=map")
            if before.get("steering"):
                srv.call("POST", f"/settings?panoramaSteering={before['steering']}")
            if before.get("satellites") is not None:
                srv.call("POST", f"/settings?horizonSatellites={1 if before['satellites'] else 0}")
        except Exception as e:  # reported by the checks above; never raised over the result
            print(f"[ui] panorama-1x cleanup: {type(e).__name__}: {e}", file=sys.stderr)
        if not was_running:
            dev.shell("am", "force-stop", pkg, check_ok=False)
        if not args.port:
            dev.adb("forward", "--remove", f"tcp:{port}", check_ok=False)
        if f"package:{PACKAGE}" in dev.shell("pm", "list", "packages", PACKAGE, check_ok=False).split():
            open_map(dev, *PARADISE, 13)
    frames = out.pop("frames")
    out["seconds"] = round(time.time() - t0, 1)
    return {"ok": not errors, "png": frames.get("panorama-1x-upright"), "frames": frames, **out, **({"error": "; ".join(errors)} if errors else {})}
# end T500


# T479
# --- features: the route-planning screen leaves the map visible (T479, the idea of 2026-12-10, first half) -------------------
# On the debug build: a long drive on `rainier` (Paradise to Sunrise) and a short walk (on `montblanc`, Chamonix south along the valley,
# when the Mont Blanc pair is there, as sky-agree finds it; else Paradise to Panorama Point on `rainier`, said in `note`), each
# planned at phone width, at font scale 2.0 and at 720 dp (`wm density`), framed compact (`route-screen-<route>-<config>`) and
# expanded (`...-expanded`, by `POST /route/card?expanded=1`), with the share of the window's height left to the map between the
# top overlays and the card (`mapShare`, from `GET /route` `ui.layout`). At phone width: a chosen search result's offer shows,
# the card folds it away (`ui.layout.card.columnFolded`, the offer's words gone) and it comes back after the compact card's
# own Clear (T517: tapped, `GET /route` phase `idle`); the compact
# card's More and a drag up on its top each expand it, Less and a drag down fold it. Then a route network building: an area of
# the pack's tiles around Paradise (`POST /areas/fixture/tiles`), its graph dropped and held (T473's
# `POST /areas/fixture/graph-stale`), the Rainier pack off, and a walk asked in it: the compact card with "Building routes for
# <area>" (frame `route-screen-building`). A build before T479 (no `ui.layout.card`) only gets the frames and shares, named
# `...-before`, for the before and after pictures. Always after: the font scale and density put back, the area removed, the
# pack on again, the route cleared, the debug build stopped if it was not running.
RS_DRIVE = ("drive", (46.7864, -121.7366), (46.9145, -121.6425), "drive")  # Paradise to Sunrise (devtool-commands.md)
RS_WALK_MB = ("walk", (45.9230, 6.8690), (45.9080, 6.8620), "hike")  # Chamonix south along the valley, 2,301.5 m by devtool route --mode hike (T502: Les Praz, 45.9395 N, lies past the mont-blanc box's north edge, 45.93, so the pack clips it, end_off_network; a pair that runs north and south keeps both ends clear of the right column's chips in route-fit, as the rainier walk does)
RS_WALK_RAINIER = ("walk", PARADISE, PANORAMA, "hike")
RS_AREA = "Route screen tiles"
RS_RING = "46.775,-121.755;46.775,-121.715;46.810,-121.715;46.810,-121.755"  # around Paradise and Panorama Point
RS_BUILDING = r"^(Building routes for Route screen tiles|Preparing routes: )"  # RouteSession.buildingRoutesLine; T578b: preparingLine
RS_MORE, RS_LESS = "^More$", "^Less$"  # RouteCardLayout.MORE, LESS


def card_more(dev):
    """T479: the route card's More tapped when the compact card shows it (the rest: From and To, the trails, the directions,
    Fit, the overflow); nothing on a build before T479 or an expanded card."""
    n = dev.find(RS_MORE)
    if n:
        dev.tap(n)
        time.sleep(1.0)
    return bool(n)


def map_share(layout, h_dp):
    """T479, pure (test_android_ui.py): the share of the window's height [h_dp] the map keeps between the top overlays'
    lowest edge and the route card's top (`ui.layout` of `GET /route`), rounded to a hundredth; None without a card."""
    top = (layout or {}).get("routeCardTopFromWindowTopDp") or 0
    chips = (layout or {}).get("topChipsBottomDp") or 0
    if top <= 0 or not h_dp:
        return None
    return round(max(0.0, top - chips) / h_dp, 2)


def _rs_layout(srv):
    _, j = srv.call("GET", "/route?wait=0", timeout=60)
    return ((j or {}).get("ui") or {}).get("layout") or {}


def _rs_config(dev, font, density):
    """Sets the font scale and the density (None: the device's own) and waits for the activity to settle."""
    dev.shell("settings", "put", "system", "font_scale", str(font), check_ok=False)
    if density:
        dev.shell("wm", "density", str(density), check_ok=False)
    else:
        dev.shell("wm", "density", "reset", check_ok=False)
    time.sleep(5)


def route_screen_step(dev, args):
    """T479: the route-planning screen at three sizes, compact and expanded, the column's fold and the build line (see the
    block's comment)."""
    t0 = time.time()
    pkg = debug.DEBUG_PACKAGE
    if pkg not in dev.shell("pm", "list", "packages", pkg, check_ok=False):
        return fail(f"the debug build ({pkg}) is not installed on {args.serial}: the step reads the card through debug routes")
    exe = debug.adb_path()
    was_running = debug.app_pid(exe, args.serial, pkg) is not None
    lat, lon = PARADISE
    dev.shell("am", "force-stop", pkg, check_ok=False)
    dev.shell("am", "start", "-W", "-a", "android.intent.action.VIEW", "-d", f"'dystopo://map?lat={lat}&lon={lon}&z=12'", "-n", debug.activity(pkg), timeout=60)
    time.sleep(3)
    port = args.port or _free_port()
    srv = DebugServer(port, args.serial)
    font0 = (dev.shell("settings", "get", "system", "font_scale", check_ok=False) or "1.0").strip()
    font0 = font0 if re.match(r"^[\d.]+$", font0) else "1.0"
    w, h, d = screen(dev)
    density720 = int(round(w * 160 / 720))
    errors, notes, out = [], [], {"frames": {}, "mapShare": {}}
    fixture, rainier, area, direct = None, None, None, None
    old = None
    try:
        srv.call("POST", "/route/clear")
        rainier = _paradise_pack(srv)
        out["rainierPack"] = rainier
        if not rainier:
            return fail("no pack on the debug build holds Paradise (the rainier pack)")
        fixture = sky_agree_fixture(dev, srv, args)
        walk = RS_WALK_MB if fixture.get("ready") else RS_WALK_RAINIER
        if not fixture.get("ready"):
            notes.append(f"the walk is on rainier: no Mont Blanc pair ({fixture.get('note')})")
        out["walkOn"] = "montblanc" if fixture.get("ready") else "rainier"
        for cfg, font, dens in (("phone", 1.0, None), ("large", 2.0, None), ("720dp", 1.0, density720)):
            _rs_config(dev, font, dens)
            _w, h_px, dd = screen(dev)
            h_dp = h_px / dd
            for name, a, b, mode in (RS_DRIVE, walk):
                srv.call("POST", "/route/clear")
                time.sleep(1)
                offer = None
                if cfg == "phone" and name == "drive" and old is not False:
                    for _ in range(36):  # the index may still be building: a 503 until it is
                        code, _sel = srv.call("POST", f"/search/select?q=Paradise&lat={a[0]}&lon={a[1]}", timeout=60)
                        if code == 200:
                            break
                        time.sleep(5)
                    time.sleep(2)
                    _, ss = srv.call("GET", "/search/status")
                    offer = ((ss or {}).get("ui") or {}).get("offerText")
                    out["offer"] = {"text": offer, "shownBefore": bool(offer and dev.wait_for(re.escape(offer), 10)[0])}
                code, r = srv.call("POST", f"/route?from={a[0]},{a[1]}&to={b[0]},{b[1]}&mode={mode}&wait=240000", timeout=300)
                if code != 200:
                    errors.append(f"{cfg} {name}: POST /route {code} {str(r)[:200]}")
                    continue
                time.sleep(3)
                layout = _rs_layout(srv)
                card = layout.get("card")
                if old is None:
                    old = card is None
                    out["build"] = "before T479" if old else "T479"
                key = f"{name}-{cfg}"
                suffix = "-before" if old else ""
                out["frames"][key] = dev.screencap(f"route-screen-{key}{suffix}")[0]
                out["mapShare"][key] = map_share(layout, h_dp)
                if old:
                    continue
                if not card.get("compact"):
                    errors.append(f"{key}: the card did not open compact: {card}")
                if card.get("actions") != ["go", "save", "clear", "cardMore"]:  # T517: Clear on the compact card
                    errors.append(f"{key}: the compact card's actions {card.get('actions')}")
                if not card.get("columnFolded"):
                    errors.append(f"{key}: the left column is not folded under the card")
                if offer is not None:
                    gone = not dev.find(re.escape(offer)) if offer else True
                    out["offer"]["hiddenUnderCard"] = gone
                    if not gone:
                        errors.append(f"the offer {offer!r} still shows with the card open")
                srv.call("POST", "/route/card?expanded=1")
                time.sleep(2)
                layout = _rs_layout(srv)
                out["frames"][key + "-expanded"] = dev.screencap(f"route-screen-{key}-expanded")[0]
                out["mapShare"][key + "-expanded"] = map_share(layout, h_dp)
                if (layout.get("card") or {}).get("compact") is not False or not dev.find("^Clear$"):
                    errors.append(f"{key}: expanded shows no Clear: {layout.get('card')}")
                srv.call("POST", "/route/card?expanded=0")
                time.sleep(1)
                if cfg == "phone" and name == "drive":
                    # More (a tap) and a drag up both expand; Less and a drag down fold it
                    taps = {"more": card_more(dev)}
                    taps["moreExpanded"] = (_rs_layout(srv).get("card") or {}).get("expanded")
                    n = dev.find(RS_LESS)
                    taps["less"] = bool(n)
                    if n:
                        dev.tap(n)
                        time.sleep(1)
                    taps["lessFolded"] = (_rs_layout(srv).get("card") or {}).get("expanded") is False
                    drag = (_rs_layout(srv).get("card") or {}).get("dragPx")
                    if drag:
                        x, y = (drag[0] + drag[2]) // 2, (drag[1] + drag[3]) // 2
                        dev.shell("input", "swipe", str(x), str(y), str(x), str(max(0, y - int(160 * dd))), "400", check_ok=False)
                        time.sleep(1.5)
                        taps["dragUpExpanded"] = (_rs_layout(srv).get("card") or {}).get("expanded")
                        drag = (_rs_layout(srv).get("card") or {}).get("dragPx") or drag
                        x, y = (drag[0] + drag[2]) // 2, (drag[1] + drag[3]) // 2
                        dev.shell("input", "swipe", str(x), str(y), str(x), str(y + int(160 * dd)), "400", check_ok=False)
                        time.sleep(1.5)
                        taps["dragDownFolded"] = (_rs_layout(srv).get("card") or {}).get("expanded") is False
                    out["taps"] = taps
                    bad = [k for k in ("more", "moreExpanded", "less", "lessFolded", "dragUpExpanded", "dragDownFolded") if not taps.get(k)]
                    if bad:
                        errors.append(f"More, Less and the drag: {bad} ({taps})")
                if offer is not None:
                    # T517: the compact card's own Clear tapped (no confirm), the phase idle after it
                    cc = _rs_layout(srv).get("card") or {}
                    n = dev.find("^Clear$") if cc.get("compact") else None
                    if n:
                        dev.tap(n)
                    else:
                        srv.call("POST", "/route/clear")
                    time.sleep(2)
                    _, rc = srv.call("GET", "/route?wait=0", timeout=60)
                    out["compactClear"] = {"tapped": bool(n), "compact": cc.get("compact"), "phaseAfter": ((rc or {}).get("ui") or {}).get("phase")}
                    if not n or out["compactClear"]["phaseAfter"] != "idle":
                        errors.append(f"the compact card's Clear: {out['compactClear']}")
                    back = bool(dev.wait_for(re.escape(offer), 10)[0]) if offer else True
                    out["offer"]["backAfterClear"] = back
                    out["frames"]["cleared"] = dev.screencap("route-screen-cleared")[0]
                    if not back or not out["offer"].get("shownBefore"):
                        errors.append(f"the offer before the card and after Clear: {out['offer']}")
                    srv.call("POST", "/search/clear")
        _rs_config(dev, font0, None)
        srv.call("POST", "/route/clear")
        srv.call("POST", "/search/clear")
        if not old:
            # the compact card with T473's build line: an area of the pack's tiles, its graph dropped and held, a walk asked in it
            code, seeded = srv.call("POST", f"/areas/fixture/tiles?pack={urllib.parse.quote(rainier)}&name={urllib.parse.quote(RS_AREA)}&ring={RS_RING}&detail=full", timeout=300)
            if code == 409:  # no online source in use: the direct sources, put back after
                _, dd0 = srv.call("GET", "/firstrun/direct")
                direct = bool((dd0 or {}).get("enabled"))
                srv.call("POST", "/firstrun/direct?on=1")
                code, seeded = srv.call("POST", f"/areas/fixture/tiles?pack={urllib.parse.quote(rainier)}&name={urllib.parse.quote(RS_AREA)}&ring={RS_RING}&detail=full", timeout=300)
            area = (seeded or {}).get("id")
            if code != 200 or not area:
                errors.append(f"POST /areas/fixture/tiles: {code} {str(seeded)[:200]}")
            else:
                srv.call("POST", f"/areas/rows/off?id=pack:{urllib.parse.quote(rainier)}&off=1")
                srv.call("POST", f"/areas/fixture/graph-stale?id={area}&holdMs={RB_HOLD_MS}&ask=1")
                import threading
                res = {}
                a, b = PARADISE, PANORAMA
                th = threading.Thread(target=lambda: res.update(r=srv.call("POST", f"/route?from={a[0]},{a[1]}&to={b[0]},{b[1]}&mode=hike&wait=20000", timeout=120)))
                th.start()
                n, _nodes = dev.wait_for(RS_BUILDING, 30)
                layout = _rs_layout(srv)
                out["building"] = {"line": n and n["text"], "card": layout.get("card")}
                out["frames"]["building"] = dev.screencap("route-screen-building")[0]
                th.join(150)
                if not n or not (layout.get("card") or {}).get("compact"):
                    errors.append(f"the compact card's build line: {out['building']}")
    except Exception as e:  # reported like Run.step does, after the cleanup
        errors.append(f"{type(e).__name__}: {e}")
    finally:
        try:
            _rs_config(dev, font0, None)
            srv.call("POST", "/areas/fixture/graph-stale?holdMs=0")
            srv.call("POST", "/route/clear")
            srv.call("POST", "/search/clear")
            if area:
                srv.call("DELETE", f"/areas/{area}", timeout=120)
            if rainier:
                srv.call("POST", f"/areas/rows/off?id=pack:{urllib.parse.quote(rainier)}&off=0")
            if direct is not None:
                srv.call("POST", f"/firstrun/direct?on={1 if direct else 0}")
            sky_agree_fixture_off(dev, srv, fixture)
        except Exception as e:
            print(f"[ui] route-screen cleanup: {type(e).__name__}: {e}", file=sys.stderr)
        if not was_running:
            dev.shell("am", "force-stop", pkg, check_ok=False)
        if not args.port:
            dev.adb("forward", "--remove", f"tcp:{port}", check_ok=False)
        if f"package:{PACKAGE}" in dev.shell("pm", "list", "packages", PACKAGE, check_ok=False).split():
            open_map(dev, *PARADISE, 13)
    out["notes"] = notes
    out["seconds"] = round(time.time() - t0, 1)
    png = out["frames"].get("drive-phone")
    return {"ok": not errors, **out, **({"png": png} if png else {}), **({"error": "; ".join(errors)} if errors else {})}
# end T479


# T478
# --- features: what the app is doing, said in a release build (T478, the idea of 2026-12-10) ------------------------------
# On the debug build against the sweep's server (--server), the Paradise pack off: the public `rainier` box downloaded as a drawn
# area at Full detail and its route network built (T473's stage); then (1) the row's status line "Routes: ready" (frame
# `background-work-row-ready`) and Settings › Data and storage's "Background work" list (frame `background-work-settings-ready`);
# (2) the graph dropped (`POST /areas/fixture/graph-stale`): "Routes: not built" on the row (`GET /areas/rows`); (3) asked again
# with a hold before each partition: "Routes: building N %" on the row (frame `background-work-row-building`) and "Routes:
# building N % for <area>" in the list (frame `background-work-settings-building`), `GET /diagnostics` `backgroundWork` and the
# dump's `work` section (`GET /debug/dump`) carrying it; (4) built: "Routes: ready" on the row and in the list again (frame
# `background-work-settings-done`). Always after: the area removed, the hold ended, the pack on, the server put back.
BW_NAME = "Rainier work"
BW_HOLD_MS = 4000
BW_ROW_BUILDING = r"^Routes: building \d+ %$"
BW_LIST_BUILDING = r"^Routes: building \d+ % for " + re.escape(BW_NAME)
BW_LIST_READY = r"^Routes: ready for "


def bw_row_line(rows, area):
    """T478, pure (test_android_ui.py): the "Routes: ..." line of [area]'s row in `GET /areas/rows`, or None."""
    for r in (rows or {}).get("rows") or []:
        if r.get("id") == f"area:{area}":
            return next((d for d in r.get("detail") or [] if d.startswith("Routes: ")), None)
    return None


def bw_work_section(text):
    """T478, pure (test_android_ui.py): the dump's `work` section's lines (`== work` to the next empty line)."""
    out, inside = [], False
    for line in (text or "").splitlines():
        if line == "== work":
            inside = True
        elif inside and not line.strip():
            break
        elif inside:
            out.append(line)
    return out


def background_work_step(dev, args):
    """T478: the row's routes line and Settings' Background work list (see the block's comment)."""
    t0 = time.time()
    pkg = debug.DEBUG_PACKAGE
    if pkg not in dev.shell("pm", "list", "packages", pkg, check_ok=False):
        return fail(f"the debug build ({pkg}) is not installed on {args.serial}: the step reads the build through debug routes")
    if not args.server:
        return fail("no --server: the step downloads the rainier area from the sweep's server")
    exe = debug.adb_path()
    was_running = debug.app_pid(exe, args.serial, pkg) is not None
    port = args.port or _free_port()
    lat, lon = PARADISE
    dev.shell("am", "force-stop", pkg, check_ok=False)
    time.sleep(1)
    dev.shell("am", "start", "-W", "-a", "android.intent.action.VIEW", "-d", f"'dystopo://map?lat={lat}&lon={lon}&z=12'", "-n", debug.activity(pkg), timeout=60)
    time.sleep(3)
    srv = DebugServer(port, args.serial)
    errors, out = [], {"frames": {}}
    found, pack, area = None, None, None

    def rows_line():
        return bw_row_line(srv.call("GET", "/areas/rows", timeout=60)[1], area)

    def work():
        _, d = srv.call("GET", "/diagnostics", timeout=60)
        w = (d or {}).get("backgroundWork") or {}
        mine = next((a for a in w.get("routes") or [] if a.get("area") == area), {})
        return {"lines": w.get("lines"), "area": {k: mine.get(k) for k in ("state", "percent", "done", "of", "line")}}

    def row_frame(name, pattern):
        srv.call("POST", f"/areas/ui?open=1&detail=area:{area}")
        n, nodes = dev.wait_for(pattern, 10)
        out["frames"][name] = dev.screencap(f"background-work-{name}")[0]
        srv.call("POST", f"/areas/ui?detail=area:{area}")  # the detail toggles: closed again for the next look
        srv.call("POST", "/areas/ui?open=0")
        return n and n["text"]

    def settings_frame(name, pattern):
        srv.call("POST", "/settings/open?group=data&origin=map")
        n, nodes = dev.wait_for(pattern, 10)
        out["frames"][name] = dev.screencap(f"background-work-{name}")[0]
        listed = [t for t in dev.texts(nodes) if t == "Background work" or re.match(r"^(Routes|Search index|Downloads|Tile cache upkeep): ", t)]
        srv.call("POST", "/settings/ui?open=0")
        return (n and n["text"]), listed

    try:
        found, pinned = _pin_server(srv, args.server)
        if not pinned:
            return fail(f"the debug build did not take the server {args.server}")
        _, held = srv.call("GET", "/areas", timeout=60)
        for old in [a.get("id") for a in (held or {}).get("areas") or [] if a.get("name") == BW_NAME]:
            srv.call("DELETE", f"/areas/{old}", timeout=120)
        pack = _paradise_pack(srv)
        if pack:
            srv.call("POST", f"/areas/rows/off?id=pack:{urllib.parse.quote(pack)}&off=1")
        srv.call("POST", "/areas/fixture/graph-stale?holdMs=0")
        srv.call("DELETE", "/areas/download")  # T489: a download still running from an earlier step would answer 409 'already running'
        code, started = srv.call("POST", f"/areas/download?ring={RB_RING}&detail=full&name={urllib.parse.quote(BW_NAME)}", timeout=120)
        area = ((started or {}).get("download") or {}).get("id") or (started or {}).get("queued")
        if code not in (200, 202) or not area:
            return fail(f"POST /areas/download: {code} {started}")
        # a graph left by an earlier area of the same id (T473's step: removed areas' graphs are swept lazily) would be current
        srv.call("POST", f"/areas/fixture/graph-stale?id={area}")
        failed = wait_download_step(dev, srv, area, "background-work", out)
        if failed:
            return failed
        w = _rb_watch(dev, srv, timeout=300)  # the download's own build (T473)
        out["firstBuild"] = w["last"]
        if w["last"].get("state") != "done" or w["last"].get("area") != area:
            errors.append(f"the build after the download: {w['states']} {w['last']}")

        # (1) built: the row and the list
        out["ready"] = {"rows": rows_line(), "row": row_frame("row-ready", r"^Routes: ready$"), "work": work()}
        out["ready"]["list"], out["ready"]["listed"] = settings_frame("settings-ready", BW_LIST_READY)
        if out["ready"]["rows"] != "Routes: ready" or out["ready"]["row"] != "Routes: ready" or not out["ready"]["list"]:
            errors.append(f"(1) ready: {out['ready']}")
        if out["ready"]["work"]["area"].get("state") != "ready" or len(out["ready"]["listed"]) < 5:
            errors.append(f"(1) GET /diagnostics or the list: {out['ready']['work']} {out['ready']['listed']}")

        # (2) dropped: not built
        srv.call("POST", f"/areas/fixture/graph-stale?id={area}")
        out["dropped"] = {"rows": rows_line(), "work": work()["area"]}
        if out["dropped"]["rows"] != "Routes: not built" or out["dropped"]["work"].get("state") != "not-built":
            errors.append(f"(2) the graph dropped: {out['dropped']}")

        # (3) building, with a hold before each partition
        srv.call("POST", f"/areas/fixture/graph-stale?holdMs={BW_HOLD_MS}")
        srv.call("POST", f"/areas/fixture/graph-stale?id={area}&ask=1")
        seen = {}

        def during(_b):
            seen["rows"] = rows_line()
            seen["row"] = row_frame("row-building", BW_ROW_BUILDING)
            seen["list"], seen["listed"] = settings_frame("settings-building", BW_LIST_BUILDING)
            seen["work"] = work()
            try:
                req = urllib.request.Request(srv.base + "/debug/dump", headers={"X-Dystopo-Token": srv.token})
                with urllib.request.urlopen(req, timeout=120) as r:
                    seen["dump"] = bw_work_section(r.read().decode("utf-8", errors="replace"))
            except Exception as e:
                seen["dump"] = [f"{type(e).__name__}: {e}"]

        w = _rb_watch(dev, srv, on_running=during, timeout=300)
        out["building"] = {**seen, "states": w["states"], "last": w["last"]}
        if not re.match(BW_ROW_BUILDING, seen.get("rows") or "") or not seen.get("row") or not seen.get("list"):
            errors.append(f"(3) building: {seen}")
        if (seen.get("work") or {}).get("area", {}).get("state") not in ("building", "paused"):
            errors.append(f"(3) GET /diagnostics while building: {seen.get('work')}")
        if not any(re.match(r"^routes area=\d+ state=building percent=\d+ done=\d+ of=\d+$", l) for l in seen.get("dump") or []) \
                or not any(l.startswith("line Routes: building") for l in seen.get("dump") or []):
            errors.append(f"(3) the dump's work section: {seen.get('dump')}")

        # (4) built again
        if w["last"].get("state") != "done":
            errors.append(f"(4) the build did not finish: {w['last']}")
        srv.call("POST", "/areas/fixture/graph-stale?holdMs=0")
        out["done"] = {"rows": rows_line(), "work": work()["area"]}
        out["done"]["list"], _l = settings_frame("settings-done", BW_LIST_READY)
        if out["done"]["rows"] != "Routes: ready" or not out["done"]["list"]:
            errors.append(f"(4) ready again: {out['done']}")
    except Exception as e:
        errors.append(f"{type(e).__name__}: {e}")
    finally:
        try:
            srv.call("POST", "/settings/ui?open=0")
            srv.call("POST", "/areas/ui?open=0")
            srv.call("POST", "/areas/fixture/graph-stale?holdMs=0")
            if area:
                srv.call("DELETE", f"/areas/{area}", timeout=120)
            for row in _roads_rows(srv).get("rows") or []:  # the country's roads row a new area's tap queues (T434)
                srv.call("DELETE", f"/areas/{row['id']}", timeout=120)
            if pack:
                srv.call("POST", f"/areas/rows/off?id=pack:{urllib.parse.quote(pack)}&off=0")
            if found:
                _restore_server(srv, found)
        except Exception as e:
            print(f"[ui] background-work cleanup: {type(e).__name__}: {e}", file=sys.stderr)
        if not was_running:
            dev.shell("am", "force-stop", pkg, check_ok=False)
        if not args.port:
            dev.adb("forward", "--remove", f"tcp:{port}", check_ok=False)
        if f"package:{PACKAGE}" in dev.shell("pm", "list", "packages", PACKAGE, check_ok=False).split():
            open_map(dev, *PARADISE, 13)
    png = out["frames"].get("settings-building")
    return {"ok": not errors, **out, **({"png": png} if png else {}), "seconds": round(time.time() - t0, 1), **({"error": "; ".join(errors)} if errors else {})}
# end T478


# T485
# --- features: the route-planning screen, second half: Fit frames the free map, the readout steps aside (T485) ---------------
# On the debug build: T479's long drive on `rainier` (Paradise to Sunrise) and short walk (on `montblanc` when the Mont Blanc
# pair is there, else Paradise to Panorama Point on `rainier`, said in `notes`), each at phone width, font scale 2.0 and 720 dp:
# (1) compact: the plan's own fit (`GET /route` `ui.lastFit`, `via` `plan`) once it lands; (2) expanded (`POST /route/card
# ?expanded=1`), the card's Fit tapped (`via` `fit`; where the expanded card leaves less than the smallest frame below the chips
# the tap folds it to compact first, `folded` from `ui.layout.card.lastFitTap`). Each time the route's two ends on the screen as the camera landed
# (`lastFit.landed.endsPx`) are read against every element `GET /layout` draws (the chips, the search box, the buttons, the
# scale bar, the route card itself), each grown by RF_MARGIN_DP: an end inside one fails the step. Frames
# `route-fit-<route>-<config>` and `...-expanded`. Then the readout (phone width, the drive's card open): fixes at rest
# (`POST /location?...&speed=0`) hide it (`GET /readout` `shown` false, `hiddenBecause` `routePlanning`, frame
# `route-fit-readout-hidden`; T541 first turns the phone on its side, its block at the file's end); moving fixes (`speed=3`, 3 m a second north) show it (frame `route-fit-readout-shown`); at rest
# again with the card cleared it shows. Always after: the font scale and density put back, the route cleared, the device's
# location given back.
RF_MARGIN_DP = 8  # an end's mark is about this far round its point
RF_REST, RF_MOVING = 0.0, 3.0  # m/s: at rest, and over the still rule's 1.5 m/s go on a road (ReadoutTuning.still)


def fit_ends_clear(ends, elements, w, h, margin_px):
    """T485, pure (test_android_ui.py): what each route end ([x, y] px) sits under among `GET /layout`'s drawn `elements` (each
    `rectPx` grown by `margin_px`; hidden ones and those without a rectangle skipped), or outside the `w` by `h` window, as
    lines ("start under routesChip"); empty when both ends are clear. No ends is a line of its own."""
    if not ends or len(ends) < 2:
        return [f"no route ends on the screen ({ends})"]
    out = []
    for name, (x, y) in zip(("start", "end"), ends[:2]):
        if not (0 <= x <= w and 0 <= y <= h):
            out.append(f"{name} off the window at {x},{y}")
            continue
        for e in elements or []:
            r = e.get("rectPx")
            if not r or e.get("state") == "hidden":
                continue
            if r[0] - margin_px <= x <= r[2] + margin_px and r[1] - margin_px <= y <= r[3] + margin_px:
                out.append(f"{name} under {e.get('name') or e.get('id')} at {x},{y} {r}")
    return out


def _rf_last_fit(srv):
    _, j = srv.call("GET", "/route?wait=0", timeout=60)
    return ((j or {}).get("ui") or {}).get("lastFit") or {}


def _rf_fit(srv, via, prev_at, timeout=15):
    """The route's fit made by [via] after the one stamped [prev_at] (`atMs`), once it has landed, or the last seen."""
    fit = {}
    deadline = time.time() + timeout
    while time.time() < deadline:
        fit = _rf_last_fit(srv)
        if fit.get("via") == via and (fit.get("atMs") or 0) > (prev_at or 0) and fit.get("landed"):
            time.sleep(0.5)  # the padding dropped after landing
            return fit
        time.sleep(0.5)
    return fit


def _rf_readout(srv):
    _, j = srv.call("GET", "/readout", timeout=60)
    j = j or {}
    return {"shown": j.get("shown"), "hiddenBecause": j.get("hiddenBecause"), "moving": j.get("moving")}


def _rf_fixes(srv, lat, lon, speed, n):
    """[n] fixes a second at [speed] m/s due north from ([lat], [lon]); the last position."""
    for i in range(n):
        lat_i = lat + i * speed / 111_320.0
        srv.call("POST", f"/location?lat={lat_i:.6f}&lon={lon:.6f}&speed={speed}&bearing=0&accuracy=5&alt=1650")
        time.sleep(1.0)
    return lat + (n - 1) * speed / 111_320.0


def route_fit_step(dev, args):
    """T485: Fit's frame clear of every chip and the card, compact and expanded, at three sizes; the readout hidden at rest
    and shown moving while a card is open (see the block's comment)."""
    t0 = time.time()
    pkg = debug.DEBUG_PACKAGE
    if pkg not in dev.shell("pm", "list", "packages", pkg, check_ok=False):
        return fail(f"the debug build ({pkg}) is not installed on {args.serial}: the step reads the fit through debug routes")
    exe = debug.adb_path()
    was_running = debug.app_pid(exe, args.serial, pkg) is not None
    lat, lon = PARADISE
    dev.shell("am", "force-stop", pkg, check_ok=False)
    dev.shell("am", "start", "-W", "-a", "android.intent.action.VIEW", "-d", f"'dystopo://map?lat={lat}&lon={lon}&z=12'", "-n", debug.activity(pkg), timeout=60)
    time.sleep(3)
    port = args.port or _free_port()
    srv = DebugServer(port, args.serial)
    font0 = (dev.shell("settings", "get", "system", "font_scale", check_ok=False) or "1.0").strip()
    font0 = font0 if re.match(r"^[\d.]+$", font0) else "1.0"
    w, h, d = screen(dev)
    density720 = int(round(w * 160 / 720))
    errors, notes, out = [], [], {"frames": {}, "fits": {}}
    fixture = None
    try:
        srv.call("POST", "/route/clear")
        rainier = _paradise_pack(srv)
        if not rainier:
            return fail("no pack on the debug build holds Paradise (the rainier pack)")
        fixture = sky_agree_fixture(dev, srv, args)
        walk = RS_WALK_MB if fixture.get("ready") else RS_WALK_RAINIER
        if not fixture.get("ready"):
            notes.append(f"the walk is on rainier: no Mont Blanc pair ({fixture.get('note')})")
        out["walkOn"] = "montblanc" if fixture.get("ready") else "rainier"
        for cfg, font, dens in (("phone", 1.0, None), ("large", 2.0, None), ("720dp", 1.0, density720)):
            _rs_config(dev, font, dens)
            for name, a, b, mode in (RS_DRIVE, walk):
                key = f"{name}-{cfg}"
                srv.call("POST", "/route/clear")
                time.sleep(1)
                t_ask = _rf_last_fit(srv).get("atMs")
                code, r = srv.call("POST", f"/route?from={a[0]},{a[1]}&to={b[0]},{b[1]}&mode={mode}&wait=240000", timeout=300)
                if code != 200:
                    errors.append(f"{key}: POST /route {code} {str(r)[:200]}")
                    continue
                for state, via in (("compact", "plan"), ("expanded", "fit")):
                    t_fit = _rf_last_fit(srv).get("atMs")
                    if state == "expanded":
                        srv.call("POST", "/route/card?expanded=1")
                        time.sleep(1.5)
                        n = dev.find("^Fit$")
                        if not n:
                            errors.append(f"{key}: no Fit on the expanded card")
                            continue
                        dev.tap(n)
                    fit = _rf_fit(srv, via, t_ask if state == "compact" else t_fit)
                    time.sleep(1.0)
                    _, lay = srv.call("GET", "/layout", timeout=60)
                    lay = lay or {}
                    win = lay.get("window") or {}
                    dd = win.get("density") or d
                    landed = fit.get("landed") or {}
                    ends = landed.get("endsPx")
                    drawn = [e for e in lay.get("elements") or [] if e.get("rectPx") and e.get("state") != "hidden"]
                    hits = fit_ends_clear(ends, drawn, win.get("widthPx") or w, win.get("heightPx") or h, int(RF_MARGIN_DP * dd))
                    card = next((e.get("rectPx") for e in drawn if e.get("name") == "planningCard" or e.get("id") == "planningCard"), None)
                    k = key if state == "compact" else key + "-expanded"
                    tap = (_rs_layout(srv).get("card") or {}).get("lastFitTap") if state == "expanded" else None
                    out["fits"][k] = {"folded": (tap or {}).get("folded"), "freeBandPx": (tap or {}).get("freeBandPx"),
                        "via": fit.get("via"), "ends": ends, "card": card, "paddingPx": fit.get("paddingPx"), "inView": landed.get("inView"),
                        "zoom": landed.get("zoom"), "clearance": rf_clearance(ends, drawn), "hits": hits,
                    }
                    out["frames"][k] = dev.screencap(f"route-fit-{k}")[0]
                    if hits:
                        errors.append(f"{k}: {'; '.join(hits)}")
                    if state == "expanded":
                        srv.call("POST", "/route/card?expanded=0")
                        time.sleep(1)
        _rs_config(dev, 1.0, None)
        rf_landscape(dev, srv, out, errors, w)  # T541: on its side, the route card, then the navigation card, open
        # The readout: the drive's card open at phone width; fixes at rest hide it, moving fixes show it.
        rd = out["readout"] = {}
        a, b = RS_DRIVE[1], RS_DRIVE[2]
        srv.call("POST", "/route/clear")
        _rf_fixes(srv, a[0], a[1], RF_REST, 3)
        rd["noCardAtRest"] = _rf_readout(srv)
        code, _r = srv.call("POST", f"/route?from={a[0]},{a[1]}&to={b[0]},{b[1]}&mode=drive&wait=240000", timeout=300)
        if code != 200:
            errors.append(f"readout: POST /route {code}")
        _rf_fixes(srv, a[0], a[1], RF_REST, 4)
        time.sleep(1.5)
        rd["cardAtRest"] = _rf_readout(srv)
        out["frames"]["readout-hidden"] = dev.screencap("route-fit-readout-hidden")[0]
        _rf_fixes(srv, a[0], a[1], RF_MOVING, 6)
        time.sleep(1.5)
        rd["cardMoving"] = _rf_readout(srv)
        out["frames"]["readout-shown"] = dev.screencap("route-fit-readout-shown")[0]
        _rf_fixes(srv, a[0], a[1], RF_REST, 6)
        time.sleep(1.5)
        rd["cardAtRestAgain"] = _rf_readout(srv)
        srv.call("POST", "/route/clear")
        time.sleep(2)
        rd["clearedAtRest"] = _rf_readout(srv)
        want = {"noCardAtRest": (True, None), "cardAtRest": (False, "routePlanning"), "cardMoving": (True, None),
                "cardAtRestAgain": (False, "routePlanning"), "clearedAtRest": (True, None)}
        for k, (shown, why) in want.items():
            got = rd.get(k) or {}
            if got.get("shown") is not shown or got.get("hiddenBecause") != why:
                errors.append(f"readout {k}: {got}, wanted shown {shown} hiddenBecause {why}")
    except Exception as e:  # reported like Run.step does, after the cleanup
        errors.append(f"{type(e).__name__}: {e}")
    finally:
        try:
            _rs_config(dev, font0, None)
            srv.call("POST", "/route/clear")
            srv.call("POST", "/location?device=1")
            sky_agree_fixture_off(dev, srv, fixture)
        except Exception as e:
            print(f"[ui] route-fit cleanup: {type(e).__name__}: {e}", file=sys.stderr)
        if not was_running:
            dev.shell("am", "force-stop", pkg, check_ok=False)
        if not args.port:
            dev.adb("forward", "--remove", f"tcp:{port}", check_ok=False)
        if f"package:{PACKAGE}" in dev.shell("pm", "list", "packages", PACKAGE, check_ok=False).split():
            open_map(dev, *PARADISE, 13)
    out["notes"] = notes
    out["seconds"] = round(time.time() - t0, 1)
    png = out["frames"].get("drive-phone")
    return {"ok": not errors, **out, **({"png": png} if png else {}), **({"error": "; ".join(errors)} if errors else {})}


def rf_clearance(ends, elements):
    """T485, pure (test_android_ui.py): each end's distance in px to the nearest drawn element's rectangle (0 inside one),
    for the report; None without ends."""
    if not ends:
        return None

    def dist(x, y, r):
        dx = max(r[0] - x, 0, x - r[2])
        dy = max(r[1] - y, 0, y - r[3])
        return round((dx * dx + dy * dy) ** 0.5)
    return [min((dist(x, y, e["rectPx"]) for e in elements or [] if e.get("rectPx") and e.get("state") != "hidden"), default=None) for x, y in ends[:2]]
# end T485


# T480
# --- features: the route card says which road it avoided (T480, idea 2026-12-10, the first pass) -------------------------
# T525 (the bike and foot weights): US 12 is a trunk road, open to bikes and walkers in the US since T525, so the bike
# route on `rainier` from SR 123 by La Wis Wis to a Forest Road 45 track that T480 showed avoiding it now rides it: the
# card's check (`GET /route` `card.avoided`) does not read `found`, the route is under 10 km (about 7.5 km; 12.0 km over
# the tracks before) and the expanded card (`POST /route/card?expanded=1`) shows no "Avoids" line (frame `route-avoided`).
# The line itself (a motorway, or a trunk road in a country that closes them) is pinned by `AvoidedTest`: no public pack
# holds such a road a bike or foot route keeps off under `Avoided.THRESHOLD` (on `mont-blanc` the trunk runs beside
# open roads, ratios 0.80 to 0.97). Its help `route.avoided` (whose icon sits on the line, so it cannot open here) is
# read from `GET /help` and names motorways. Then a walk Paradise to Panorama Point, where nothing closed is near: no line, the check not `found`.
# Always after: the help closed, the card compact, the route cleared, the debug build stopped if it was not running.
AV_FROM = (46.6947, -121.5786)  # SR 123 by La Wis Wis
AV_TO = (46.7077, -121.5308)  # a Forest Road 45 track
AV_LINE = "Avoids US 12 (closed to bikes here)"  # T480's line here, which T525's open trunk removes
AV_HELP = "route.avoided"
AV_MAX_M = 10000  # T525: the bike rides US 12 (about 7.5 km) instead of the tracks (12.0 km)


def _av_check(srv, timeout=60):
    """T480: `GET /route` `card.avoided` once the check has an outcome (or the time is up)."""
    deadline = time.time() + timeout
    while True:
        _, j = srv.call("GET", "/route?wait=0", timeout=60)
        a = ((j or {}).get("card") or {}).get("avoided")
        if (a or {}).get("outcome") or time.time() > deadline:
            return a
        time.sleep(1)


def route_avoided_step(dev, args):
    """T480: the route card's line naming the closed road a bike route avoided, its help, and no line where none is (see the
    block's comment)."""
    t0 = time.time()
    pkg = debug.DEBUG_PACKAGE
    if pkg not in dev.shell("pm", "list", "packages", pkg, check_ok=False):
        return fail(f"the debug build ({pkg}) is not installed on {args.serial}: the step reads the card through debug routes")
    exe = debug.adb_path()
    was_running = debug.app_pid(exe, args.serial, pkg) is not None
    lat, lon = (AV_FROM[0] + AV_TO[0]) / 2, (AV_FROM[1] + AV_TO[1]) / 2
    dev.shell("am", "force-stop", pkg, check_ok=False)
    dev.shell("am", "start", "-W", "-a", "android.intent.action.VIEW", "-d", f"'dystopo://map?lat={lat}&lon={lon}&z=12'", "-n", debug.activity(pkg), timeout=60)
    time.sleep(3)
    port = args.port or _free_port()
    srv = DebugServer(port, args.serial)
    errors, out = [], {"from": AV_FROM, "to": AV_TO, "frames": {}}
    others = []
    try:
        # T559: the route is planned on one pack: any other in use there joins its network and lengthens the route (each holds its
        # own copy of the roads), so every other one is off for the step
        keep = _paradise_pack(srv)
        others = [p for p in dict.fromkeys(_packs_over(srv, *AV_FROM) + _packs_over(srv, *AV_TO) + _packs_over(srv, *PARADISE)) if p != keep]
        out["pack"], out["packsOff"] = keep, others
        _switch_packs(srv, others, off=True)
        srv.call("POST", "/route/clear")
        a, b = AV_FROM, AV_TO
        code, r = srv.call("POST", f"/route?from={a[0]},{a[1]}&to={b[0]},{b[1]}&mode=bike&wait=240000", timeout=300)
        rt = (r or {}).get("route") or {}
        out["bike"] = {"code": code, "distanceM": rt.get("distanceM"), "error": (r or {}).get("error")}
        if code != 200:
            errors.append(f"the bike route: POST /route {code} {str(r)[:200]}")
        else:
            check = _av_check(srv)
            out["bike"]["avoided"] = check
            if (check or {}).get("outcome") in (None, "found") or (check or {}).get("line"):
                errors.append(f"the bike route's check (US 12 is open to bikes since T525): {check}")
            if not isinstance(rt.get("distanceM"), (int, float)) or rt["distanceM"] > AV_MAX_M:
                errors.append(f"the bike route is {rt.get('distanceM')} m, not under {AV_MAX_M} m on US 12")
            srv.call("POST", "/route/card?expanded=1")
            time.sleep(2)
            shown = dev.find(r"^Avoids ")
            out["bike"]["lineShown"] = bool(shown)
            out["frames"]["line"] = dev.screencap("route-avoided")[0]
            if shown:
                errors.append(f"the expanded card still shows an Avoids line (T480's was {AV_LINE!r})")
            srv.call("POST", "/route/card?expanded=0")
        # The help's icon sits on the line, so with no line it cannot open (`/help/open` answers 409): its text is read.
        _, h = srv.call("GET", "/help")
        text = next((x.get("text") for x in (h or {}).get("help") or [] if isinstance(x, dict) and x.get("key") == AV_HELP), None)
        out["helpText"] = text
        if not text or "motorway" not in text:
            errors.append(f"the help {AV_HELP!r} is missing or does not name motorways: {text!r}")
        srv.call("POST", "/route/clear")
        time.sleep(1)
        a, b = PARADISE, PANORAMA
        code, r = srv.call("POST", f"/route?from={a[0]},{a[1]}&to={b[0]},{b[1]}&mode=hike&wait=240000", timeout=300)
        out["walk"] = {"code": code}
        if code != 200:
            errors.append(f"the walk: POST /route {code} {str(r)[:200]}")
        else:
            check = _av_check(srv)
            out["walk"]["avoided"] = check
            srv.call("POST", "/route/card?expanded=1")
            time.sleep(2)
            shown = dev.find(r"^Avoids ")
            out["walk"]["lineShown"] = bool(shown)
            if (check or {}).get("outcome") in (None, "found") or shown:
                errors.append(f"the walk near Paradise: check {check}, a line shown {bool(shown)}")
    except Exception as e:  # reported like Run.step does, after the cleanup
        errors.append(f"{type(e).__name__}: {e}")
    finally:
        try:
            _switch_packs(srv, others, off=False)
            srv.call("POST", "/help/close")
            srv.call("POST", "/route/card?expanded=0")
            srv.call("POST", "/route/clear")
        except Exception as e:
            print(f"[ui] route-avoided cleanup: {type(e).__name__}: {e}", file=sys.stderr)
        if not was_running:
            dev.shell("am", "force-stop", pkg, check_ok=False)
        if not args.port:
            dev.adb("forward", "--remove", f"tcp:{port}", check_ok=False)
        if f"package:{PACKAGE}" in dev.shell("pm", "list", "packages", PACKAGE, check_ok=False).split():
            open_map(dev, *PARADISE, 13)
    png = out["frames"].get("line")
    return {"ok": not errors, **out, **({"png": png} if png else {}), "seconds": round(time.time() - t0, 1), **({"error": "; ".join(errors)} if errors else {})}
# end T480


# T578a
# --- features: a map switched off, on again and deleted while routes are built ------------------------------------------------
# On the debug build. Any switch opens every map anew and closes the files read so far, so a build under way must go on from the
# new ones. A copy of the Paradise map (MS_NAME, the primary) beside it; every other map off; each piece held MS_HOLD_MS. Round
# `build`: no piece there, the copy's build under way: the copy off (its own build ends, the first map's goes on), on again, and
# deleted. Round `takeover`: both maps with the last release's one graph file (`POST /areas/fixture/old-graph?pack=`), the copy
# deleted while its file is taken over, routes asked one after the other all the while. After each change a route on the map left
# is the one it had before; at the end that map is ready, every piece finished before a change is still there, no more were made
# than its blocks and one in work a change, nothing is built or read again afterwards, and `DystopoRouting` logged no failed build
# and no ClosedChannelException. Other tags' ClosedChannelException lines are listed in `closedElsewhere`, not judged.
MS_NAME = "switch-copy"
MS_HOLD_MS = 700
MS_WAIT_S = 240
MS_DIR = "files/routing/pieces"
MS_CLOSED = "java.nio.channels.ClosedChannelException"


def map_switch_errors(what, r):
    """T578a, pure (test_android_ui.py): what is wrong with one round [r]: `log` (DystopoRouting's lines), `routes` (asked after or
    during a change: code, distanceM), `wantM`, `status` of the map left, `before` (the pieces there at each change), `after`,
    `made` (pieces built and taken over), `changes`, and `later` (the lines logged once all was ready)."""
    out = []
    log = r["log"].splitlines()
    bad = [x for x in log if MS_CLOSED in x or re.search(r"routes for .* failed|area graph for .* failed", x)]
    if bad:
        out.append(f"{what}: a build failed: {bad[:2]}")
    wrong = [x for x in r["routes"] if x.get("code") != 200 or not isinstance(x.get("distanceM"), (int, float)) or abs(x["distanceM"] - r["wantM"]) > 0.01 * r["wantM"]]
    if wrong or len(r["routes"]) < r["changes"]:
        out.append(f"{what}: routes not {r['wantM']} m: {wrong[:3]} of {len(r['routes'])}")
    if r["status"] != "ready":
        out.append(f"{what}: the map left is {r['status']}")
    lost = sorted(set().union(*map(set, r["before"])) - set(r["after"])) if r["before"] else []
    if lost or not all(r["before"]):
        out.append(f"{what}: pieces lost {lost[:3]}, there at each change {[len(b) for b in r['before']]}")
    if r["made"] > len(r["after"]) + r["changes"]:
        out.append(f"{what}: {r['made']} pieces made for {len(r['after'])} and {r['changes']} changes")
    if [x for x in r["later"].splitlines() if re.search(r"built again|read again|build started|pieces, .* nodes; built [1-9]", x)]:
        out.append(f"{what}: still at work after the end: {r['later'][:300]}")
    return out


def route_map_switch_step(dev, args):
    """T578a: maps switched off, on and deleted under a running build (see the block's comment)."""
    import threading
    t0 = time.time()
    pkg = debug.DEBUG_PACKAGE
    if pkg not in dev.shell("pm", "list", "packages", pkg, check_ok=False):
        return fail(f"the debug build ({pkg}) is not installed on {args.serial}: the step reads the build through debug routes")
    was_running = debug.app_pid(debug.adb_path(), args.serial, pkg) is not None
    port = args.port or _free_port()
    a, b = AV_FROM, AV_TO

    def launch():
        dev.shell("am", "start", "-W", "-a", "android.intent.action.VIEW", "-d", f"'dystopo://map?lat={a[0]}&lon={a[1]}&z=12'", "-n", debug.activity(pkg), timeout=60)
        return DebugServer(port, args.serial)

    def sh(*c):
        return dev.shell("run-as", pkg, *c, check_ok=False, timeout=120) or ""

    def pieces():
        return sorted(x for x in sh("ls", MS_DIR).split() if x.endswith(".idx"))

    def log(tag="DystopoRouting"):
        return dev.shell("logcat", "-d", "-s", f"{tag}:*", check_ok=False) or ""

    dev.shell("am", "force-stop", pkg, check_ok=False)
    srv = launch()
    errors, out, others, keep = [], {"from": a, "to": b}, [], None

    def route(wait=MS_WAIT_S):
        t = time.time()
        code, r = srv.call("POST", f"/route?from={a[0]},{a[1]}&to={b[0]},{b[1]}&mode=bike&wait={wait * 1000}", timeout=wait + 30)
        return {"code": code, "distanceM": ((r or {}).get("route") or {}).get("distanceM"), "error": (r or {}).get("error"), "s": round(time.time() - t, 1)}

    def states():
        _, st = srv.call("GET", "/route/status")
        return {p.get("pack"): p for p in (st or {}).get("packs") or []}, (st or {}).get("pieces") or {}

    def made(p):
        return (p.get("built") or 0) + (p.get("adopted") or 0)

    def under_way(n, name):
        """Asks for a route, which begins the build, and waits until [name]'s is at work and [n] pieces are there."""
        end = time.time() + 90
        srv.call("POST", f"/route?from={a[0]},{a[1]}&to={b[0]},{b[1]}&mode=bike&wait=1", timeout=60)
        while time.time() < end:
            st, _ = states()
            if (st.get(name) or {}).get("status") == "building" and len(pieces()) >= n:
                return True
            time.sleep(0.3)
        errors.append(f"no build of {name} with {n} pieces under way: {[(k, v.get('status'), v.get('progress')) for k, v in st.items()]}, {len(pieces())} pieces")
        return False

    def copy_in():
        _, l = srv.call("GET", "/packs")
        files = next((p.get("files") or [] for p in (l or {}).get("packs") or [] if p.get("name") == keep), [])
        for f in files:
            role = "dem" if f.endswith("-dem.pmtiles") or f.endswith("/dem.pmtiles") else "outdoors"
            sh("cp", f, f"files/packs/{MS_NAME}-{role}.pmtiles")
        srv.call("POST", "/reload")
        srv.call("POST", f"/packs/activate?name={MS_NAME}")
        return files

    def finish(name, r, want, made0):
        end = time.time() + MS_WAIT_S
        while time.time() < end:
            st, p = states()
            if (st.get(keep) or {}).get("status") in ("ready", "error", "refused") and all(v.get("status") in ("ready", "error", "refused", "cancelled") for v in st.values()):
                break
            time.sleep(1)
        r["routes"].append(route())
        st, p = states()
        r.update(log=log(), wantM=want, status=(st.get(keep) or {}).get("status"), after=pieces(), made=made(p) - made0, packs=sorted(st))
        r["readAgain"] = len(re.findall(r"read again", r["log"]))
        r["closedElsewhere"] = sorted({x.split("(")[0].split(" ")[-1] for x in (dev.shell("logcat", "-d", check_ok=False) or "").splitlines() if MS_CLOSED in x and "DystopoRouting" not in x})
        dev.shell("logcat", "-c", check_ok=False)
        srv.call("GET", "/route/status")
        time.sleep(6)
        r["later"] = log()
        errors.extend(map_switch_errors(name, r))
        out[name] = {**{k: v for k, v in r.items() if k not in ("log", "later", "before", "after")}, "before": [len(x) for x in r["before"]], "after": len(r["after"]), "log": [x[-170:] for x in r["log"].splitlines() if re.search(r"again|cancelled|failed|pieces,", x)][-12:]}

    try:
        srv.call("POST", f"/packs/delete?name={MS_NAME}")  # left by a run stopped before its cleanup
        on = list(dict.fromkeys(_packs_over(srv, *a) + _packs_over(srv, *PARADISE)))
        keep = "rainier" if "rainier" in on else (on or [None])[0]
        others = [p for p in on if p != keep]
        _switch_packs(srv, others, off=True)
        first = route()
        want = first["distanceM"]
        out["pack"], out["packsOff"], out["alone"] = keep, others, first
        if first["code"] != 200 or not want:
            return fail(f"the bike route on {keep} alone: {first}")

        # Round 1: no piece there, the copy (the primary) is built first
        out["copied"] = copy_in()
        dev.shell("am", "force-stop", pkg, check_ok=False)
        sh("rm", "-rf", MS_DIR)
        srv = launch()
        srv.call("POST", f"/areas/fixture/graph-stale?holdMs={MS_HOLD_MS}")
        dev.shell("logcat", "-c", check_ok=False)
        made0 = made(states()[1])
        r = {"routes": [], "before": [], "changes": 3}
        if under_way(2, MS_NAME):
            r["before"].append(pieces())
            _switch_packs(srv, [MS_NAME], off=True)  # no request holds the maps now: their files close under the build
            asked = threading.Thread(target=lambda: r["routes"].append(route()))  # asked at the moment of the switch
            asked.start()
            if under_way(len(r["before"][-1]) + 2, keep):
                r["before"].append(pieces())
                _switch_packs(srv, [MS_NAME], off=False)
                time.sleep(3 * MS_HOLD_MS / 1000)
                r["before"].append(pieces())
                srv.call("POST", f"/packs/delete?name={MS_NAME}")
            asked.join(MS_WAIT_S + 40)
            r["routes"].append(route())
            finish("build", r, want, made0)

        # Round 2: both maps with the last release's graph, the copy deleted while its own is taken over, routes asked all the while
        copy_in()
        for n in (keep, MS_NAME):
            code, g = srv.call("POST", f"/areas/fixture/old-graph?pack={urllib.parse.quote(n)}", timeout=180)
            if code != 200:
                errors.append(f"old-graph of {n}: {code} {g}")
        dev.shell("logcat", "-c", check_ok=False)
        made0 = made(states()[1])
        r = {"routes": [], "before": [], "changes": 1}
        stop = threading.Event()

        def ask():
            while not stop.is_set():
                r["routes"].append(route())
                time.sleep(0.5)

        had = len(pieces())
        if under_way(had + 2, MS_NAME):
            asker = threading.Thread(target=ask)
            asker.start()
            time.sleep(1.5)
            r["before"].append(pieces())
            srv.call("POST", f"/packs/delete?name={MS_NAME}")
            time.sleep(6)
            stop.set()
            asker.join(MS_WAIT_S + 40)
            finish("takeover", r, want, made0)
        srv.call("POST", "/areas/fixture/graph-stale?holdMs=0")
        out["png"] = dev.screencap("route-map-switch")[0]
    except Exception as e:  # reported like Run.step does, after the cleanup
        errors.append(f"{type(e).__name__}: {e}")
    finally:
        try:
            srv.call("POST", "/areas/fixture/graph-stale?holdMs=0")
            srv.call("POST", f"/packs/delete?name={MS_NAME}")
            if keep:
                srv.call("POST", f"/packs/activate?name={urllib.parse.quote(keep)}")
            _switch_packs(srv, others, off=False)
            srv.call("POST", "/route/clear")
        except Exception as e:
            print(f"[ui] route-map-switch cleanup: {type(e).__name__}: {e}", file=sys.stderr)
        if not was_running:
            dev.shell("am", "force-stop", pkg, check_ok=False)
        if not args.port:
            dev.adb("forward", "--remove", f"tcp:{port}", check_ok=False)
        if f"package:{PACKAGE}" in dev.shell("pm", "list", "packages", PACKAGE, check_ok=False).split():
            open_map(dev, *PARADISE, 13)
    return {"ok": not errors, **out, "seconds": round(time.time() - t0, 1), **({"error": "; ".join(errors)} if errors else {})}
# end T578a


# T489
# --- features: the download poll waits through a resumable partial ---------------------------------------------------------
# The app ends a stalled or paused download `partial` and resumes it on its own (AreaDownload.kt's stall rule, ResumeCheck.kt), so
# `partial` is final only when `done` has not grown for DL_PARTIAL_STALL_S. done, failed, refused and cancelled end the poll at once.
DL_FINAL = ("done", "failed", "refused", "cancelled")
DL_PARTIAL_STALL_S = 90
DL_RESTS_S = 10


def wait_download(call, area, timeout_s=600, stall_s=DL_PARTIAL_STALL_S, poll_s=2, clock=time.time, sleep=time.sleep):
    """Poll GET /areas/download (call(method, path) -> (code, json)) for `area` until a final state or the deadline. Returns
    (dl, ended): ended is "done", "failed", "refused", "cancelled", "partial" (no growth of `done` for stall_s) or "timeout".
    T573a: while `loop.taps` still holds the area's tap, an ended job may be the one of an earlier tap: it counts once the loop has
    rested for DL_RESTS_S."""
    deadline = clock() + timeout_s
    dl = {}
    best, since, rests = None, clock(), None
    while clock() < deadline:
        _, dl = call("GET", "/areas/download")
        dl = dl or {}
        if dl.get("id") == area:
            state, loop = dl.get("state"), dl.get("loop") or {}
            if state in DL_FINAL and any(t.get("area") == area for t in loop.get("taps") or []):
                rests = None if loop.get("busy") else clock() if rests is None else rests
                if rests is None or clock() - rests < DL_RESTS_S:
                    sleep(poll_s)
                    continue
            if state in DL_FINAL:
                return dl, state
            done = dl.get("done") or 0
            if state != "partial" or best is None or done > best:
                since = clock()  # running, or a partial that grew: the app is resuming it
            best = done if best is None else max(best, done)
            if state == "partial" and clock() - since >= stall_s:
                return dl, "partial"
        sleep(poll_s)
    return dl, "timeout"


def download_failure(dev, call, dl, out_dir, name):
    """On a download that did not end done: the whole /areas/download JSON (stalled, stalledByNetwork, pausedBy, lastUnavailable)
    printed and logcat -d saved beside the part's files. Returns the saved path."""
    print(f"[ui] {name}: /areas/download: {json.dumps(dl, sort_keys=True)}", file=sys.stderr)
    path = os.path.join(out_dir, f"{name}-logcat.txt")
    try:
        with open(path, "w", encoding="utf-8", errors="replace") as f:
            f.write(dev.shell("logcat", "-d", check_ok=False) or "")
    except OSError as e:
        print(f"[ui] {name}: logcat not saved: {e}", file=sys.stderr)
    return path


def wait_download_step(dev, srv, area, name, out):
    """The steps' call: wait, record out["download"], and return a failure dict (or None when done)."""
    dl, ended = wait_download(srv.call, area)
    out["download"] = {k: (dl or {}).get(k) for k in ("state", "planned", "done", "error")}
    if ended == "done":
        return None
    out["download"]["ended"] = ended
    out["downloadJson"] = dl
    out["logcat"] = download_failure(dev, srv.call, dl, dev.out, name)
    return fail(f"the rainier download did not end done: {out['download']}", **out)
# end T489


# T503
# --- features: search in Settings (the idea of 2026-12-11) ------------------------------------------------------------------
SEARCH_BOX = "^Search settings$"  # SettingsScreen.kt SEARCH_PLACEHOLDER: the box's description
SEARCH_KEYWORD_HIT = "row:trackFallback"  # "Recording: Network location": found for "gps" by its keyword
SEARCH_TITLE_HIT = "row:navStale"  # "Navigation: GPS fix stale after": found by its title
SEARCH_OPEN_HIT = ("row:trackFallback", "Recording: Network location")  # the keyword hit, its row mid-page: scrolled to the top


class _SearchStop(Exception):
    """T503: the settings-search step stops early (the reason is in its errors)."""


def settings_search_faults(j, title_id=SEARCH_TITLE_HIT, keyword_id=SEARCH_KEYWORD_HIT):
    """T503, pure (test_android_ui.py): the faults of one `GET /settings/search?q=gps` answer [j]: the hits ordered title, then
    keyword, then body, with each kind there; [title_id] among the title hits and [keyword_id] among the keyword hits. A list."""
    hits = (j or {}).get("hits") or []
    if not hits:
        return [f"no hits for {(j or {}).get('query')!r}"]
    faults = []
    order = {"title": 0, "keyword": 1, "body": 2}
    ranks = [order.get(h.get("field"), 9) for h in hits]
    if ranks != sorted(ranks):
        faults.append(f"the hits are not title, then keyword, then body: {[h.get('field') for h in hits]}")
    for kind in order:
        if kind not in {h.get("field") for h in hits}:
            faults.append(f"no {kind} hit")
    by_id = {h.get("id"): h.get("field") for h in hits}
    if by_id.get(title_id) != "title":
        faults.append(f"{title_id} is not a title hit ({by_id.get(title_id)})")
    if by_id.get(keyword_id) != "keyword":
        faults.append(f"{keyword_id} is not a keyword hit ({by_id.get(keyword_id)})")
    if (j or {}).get("count") != len(hits):
        faults.append(f"count {(j or {}).get('count')} is not the {len(hits)} hits")
    return faults


def settings_search_step(dev, args):
    """T503 (the idea of 2026-12-11): on the debug build at Paradise z13. `GET /settings/search?q=gps` answers its hits title,
    then keyword, then body (`navStale` by title, Network location by its keyword GPS; `query` in the result), and in feet
    "miles" finds Spoken water's body ("3 mi") while in metres it does not. Then the screen: Settings opened from the map shows
    the box atop the list of groups (frame `settings-search-box`); a tap on it and "gps" typed (`input text`, the keyboard's
    Enter closing the keyboard) list the hits in place of the groups, the box's state matching the route's hits (frame
    `settings-search-hits`); a tap on Recording: Network location (its keyword hit) opens Navigation and tracking scrolled to that
    row, near the top of the page (`opened`: scrolled by row, on screen; frame `settings-search-opened`; a row near a page's end
    stops where the page ends, `scrollPx` equal to `maxScrollPx`, as the Horizon view's does). Back shows the hits again, Back empties
    the box, Back closes Settings. Last `POST /settings/search/open?id=map.night` opens Map options scrolled to Night's
    question mark (`by` icon). Always after: Settings closed, the debug build stopped if it was not running."""
    t0 = time.time()
    pkg = debug.DEBUG_PACKAGE
    if pkg not in dev.shell("pm", "list", "packages", pkg, check_ok=False):
        return fail(f"the debug build ({pkg}) is not installed on {args.serial}: the step reads Settings' search through debug routes")
    exe = debug.adb_path()
    was_running = debug.app_pid(exe, args.serial, pkg) is not None
    lat, lon = PARADISE
    uri = f"'dystopo://map?lat={lat}&lon={lon}&z=13'"
    dev.shell("am", "force-stop", pkg, check_ok=False)
    dev.shell("am", "start", "-W", "-a", "android.intent.action.VIEW", "-d", uri, "-n", debug.activity(pkg), timeout=60)
    port = args.port or _free_port()
    srv = DebugServer(port, args.serial)
    errors, out, frames = [], {}, {}

    def back():
        dev.shell("input", "keyevent", "KEYCODE_BACK")
        time.sleep(1.5)

    def box_state():
        _, j = srv.call("GET", "/settings/search")
        _, lay = srv.call("GET", "/settings/layout")
        j, lay = j or {}, lay or {}
        return {**(j.get("box") or {}), "group": (lay or {}).get("group"), "open": (lay or {}).get("open"), "opened": j.get("opened")}

    def shot(name):
        frames[name] = dev.screencap(name)[0]

    try:
        time.sleep(3)
        srv.call("POST", "/settings/ui?open=0")
        # 1. The route: its hits in order, and units that match their words.
        code, j = srv.call("GET", "/settings/search?q=gps")
        j = j or {}
        out["route"] = {"code": code, "query": j.get("query"), "units": j.get("units"), "entries": j.get("entries"), "count": j.get("count"),
                        "first": (j.get("hits") or [])[:4], "fields": [h.get("field") for h in j.get("hits") or []]}
        errors += [f"GET /settings/search?q=gps: {f}" for f in settings_search_faults(j)]
        want_ids = [h.get("id") for h in j.get("hits") or []]
        _, ft = srv.call("GET", "/settings/search?q=miles&units=ft")
        _, me = srv.call("GET", "/settings/search?q=miles&units=m")
        water = {u: next((h.get("field") for h in (r or {}).get("hits") or [] if h.get("id") == "row:waterSpoken"), None) for u, r in (("ft", ft), ("m", me))}
        out["units"] = water
        if water != {"ft": "body", "m": None}:
            errors.append(f"'miles' should find Spoken water's body in feet only: {water}")
        # 2. The box atop the list.
        srv.call("POST", "/settings/open?group=list&origin=map")
        n, nodes = dev.wait_for(SEARCH_BOX, 10)
        first_group = dev.find("^Data and storage$", nodes)
        out["box"] = {"bounds": n and n["bounds"], "firstGroup": first_group and first_group["bounds"]}
        shot("settings-search-box")
        if not n or not first_group or n["bounds"][3] > first_group["bounds"][1]:
            errors.append(f"no search box above the list of groups: {out['box']}")
            raise _SearchStop
        # 3. Typed in: the hits in place of the groups.
        dev.tap(n)
        time.sleep(1.0)
        dev.shell("input", "text", "gps")
        time.sleep(1.0)
        dev.shell("input", "keyevent", "KEYCODE_ENTER")  # the keyboard's search key: closes the keyboard
        time.sleep(1.5)
        out["keyboardAfterEnter"] = "mInputShown=true" in dev.shell("dumpsys", "input_method", check_ok=False)
        if out["keyboardAfterEnter"]:
            back()  # the keyboard took Enter as a key of its own: Back closes it (and only it)
        st = out["typed"] = box_state()
        nodes = dev.nodes()
        texts = dev.texts(nodes)
        out["typed"]["groupsShown"] = "Data and storage" in texts
        shot("settings-search-hits")
        if st.get("query") != "gps" or st.get("shown") != want_ids:
            errors.append(f"the box's hits ({st.get('query')!r}: {st.get('shown')}) are not the route's ({want_ids})")
        if "Navigation: GPS fix stale after" not in texts or out["typed"]["groupsShown"]:
            errors.append(f"the hit list does not show in place of the groups: {texts[:20]}")
        # 4. A tap on the Horizon view's hit: its page, scrolled to the row.
        hit = next((h for h in j.get("hits") or [] if h.get("id") == SEARCH_OPEN_HIT[0]), {})
        out["tapped"] = hit
        target = dev.find("^" + re.escape(hit.get("title") or SEARCH_OPEN_HIT[1]) + "$", nodes)
        if not target:
            errors.append(f"no hit {hit.get('title')!r} on screen to tap")
            raise _SearchStop
        dev.tap(target)
        time.sleep(2.5)
        st = out["opened"] = box_state()
        op = st.get("opened") or {}
        _w, h, _d = screen(dev)
        nodes = dev.nodes()
        row = next((x for x in nodes if x["text"] == SEARCH_OPEN_HIT[1] and x["bounds"]), None)
        out["opened"]["rowBounds"] = row and row["bounds"]
        shot("settings-search-opened")
        if st.get("group") != "navigation" or not op.get("scrolled") or op.get("by") != "row" or not op.get("onScreen") or not op.get("scrollPx"):
            errors.append(f"the hit did not open Navigation and tracking scrolled to its row: {st}")
        at_end = bool(op.get("maxScrollPx")) and op.get("scrollPx") == op.get("maxScrollPx")
        if not row or (row["bounds"][1] > h * 0.4 and not at_end):
            errors.append(f"the row is not near the page's top: {out['opened']['rowBounds']} on a {h} px screen")
        # 5. Back: the hits, the empty box, closed.
        back()
        out["back1"] = b1 = box_state()
        back()
        out["back2"] = b2 = box_state()
        back()
        out["back3"] = b3 = box_state()
        if not (b1.get("open") and b1.get("group") is None and b1.get("query") == "gps"):
            errors.append(f"Back from the page did not show the hits: {b1}")
        if not (b2.get("open") and b2.get("query") == ""):
            errors.append(f"Back on the hits did not empty the box: {b2}")
        if b3.get("open") is not False:
            errors.append(f"Back on the list did not close Settings: {b3}")
        # 6. A Map options row by its question mark.
        _, nj = srv.call("POST", "/settings/search/open?id=map.night")
        op = out["night"] = (nj or {}).get("opened") or {}
        if not (op.get("group") == "map" and op.get("scrolled") and op.get("by") == "icon" and op.get("onScreen")):
            errors.append(f"POST /settings/search/open?id=map.night did not scroll Map options to Night's question mark: {op}")
    except _SearchStop:
        pass
    finally:
        try:
            srv.call("POST", "/settings/ui?open=0")
        except Exception as e:  # reported by the checks above; never raised over the result
            print(f"[ui] settings-search cleanup: {type(e).__name__}: {e}", file=sys.stderr)
        if not was_running:
            dev.shell("am", "force-stop", pkg, check_ok=False)
        if not args.port:
            dev.adb("forward", "--remove", f"tcp:{port}", check_ok=False)
        if f"package:{PACKAGE}" in dev.shell("pm", "list", "packages", PACKAGE, check_ok=False).split():
            open_map(dev, *PARADISE, 13)
    out["seconds"] = round(time.time() - t0, 1)
    return {"ok": not errors, "png": frames.get("settings-search-hits"), "frames": frames, **out, **({"error": "; ".join(errors)} if errors else {})}
# end T503


# T511
# --- network and update: what the host and the guest held at a stall ------------------------------------------------------
# The network part's download-killed (0.0 MB in 120 s) and the update part's wrong-checksum ("unexpected end of stream" from
# the mock) went red only inside a full sweep (finding docs/findings/2026-12-13-network-and-update-red-only-inside-a-full-sweep.md),
# and the failed frame shows only "Downloading 0%". At such a failure the part saves, beside its frames: the host's TCP lines
# for its ports (`netstat -ano`), the guest's sockets, doze and background-data state and the app's services, the emulator's
# throttle, and `logcat -d`; the step's JSON names the files and quotes the netstat lines. Never raises.
STALL_GUEST = (
    ("netstat", ("netstat", "-tn")),
    ("proc-net-tcp", ("cat", "/proc/net/tcp", "/proc/net/tcp6")),
    ("deviceidle", ("dumpsys", "deviceidle")),
    ("restrict-background", ("cmd", "netpolicy", "get", "restrict-background")),
    ("app-services", ("dumpsys", "activity", "services", PACKAGE)),
    ("app-jobs", ("dumpsys", "jobscheduler", PACKAGE)),
)


def netstat_lines(text, ports):
    """The lines of Windows' `netstat -ano` whose local or foreign address ends in one of `ports`, spaces squeezed."""
    want = {str(p) for p in ports if p}
    out = []
    for line in (text or "").splitlines():
        f = line.split()
        if len(f) >= 3 and f[0] in ("TCP", "UDP") and any(a.rsplit(":", 1)[-1] in want for a in f[1:3]):
            out.append(" ".join(f))
    return out


def host_netstat(ports, runner=None):
    """(lines for `ports`, the whole output) of the host's `netstat -ano -p TCP`; ([], error text) when it cannot run."""
    try:
        r = (runner or debug.run_bounded)(["netstat", "-ano", "-p", "TCP"], 60)
        text = (r.stdout or b"").decode("utf-8", "replace") if isinstance(r.stdout, bytes) else (r.stdout or "")
    except (OSError, subprocess.SubprocessError) as e:
        return [], f"netstat did not run: {type(e).__name__}: {e}"
    return netstat_lines(text, ports), text


def stall_evidence(dev, name, ports, runner=None):
    """Saves `<name>-netstat.txt` (the host's whole TCP table, the ports' lines first), `<name>-guest.txt` (STALL_GUEST and the
    emulator's `network status`) and `<name>-logcat.txt` in the part's folder. Returns {ports, netstat, files}."""
    lines, text = host_netstat(ports, runner)
    files = {}

    def save(kind, body):
        path = os.path.join(dev.out, f"{name}-{kind}.txt")
        try:
            with open(path, "w", encoding="utf-8", errors="replace") as f:
                f.write(body)
            files[kind] = path
        except OSError as e:
            print(f"[ui] {name}: {kind} not saved: {e}", file=sys.stderr)

    save("netstat", f"# {time.strftime('%Y-%m-%dT%H:%M:%S')} ports {list(ports)}\n" + "\n".join(lines) + "\n\n# the whole table\n" + text)
    guest = []
    for label, cmd in STALL_GUEST:
        try:
            body = dev.shell(*cmd, timeout=60, check_ok=False) or ""
        except Exception as e:  # a guest that does not answer is evidence too
            body = f"{type(e).__name__}: {e}"
        guest.append(f"## {label}: {' '.join(cmd)}\n{body.rstrip()}\n")
    try:
        guest.append(f"## emu network status\n{(dev.adb('emu', 'network', 'status', check_ok=False) or '').rstrip()}\n")
    except Exception as e:
        guest.append(f"## emu network status\n{type(e).__name__}: {e}\n")
    save("guest", "\n".join(guest))
    try:
        save("logcat", dev.shell("logcat", "-d", timeout=120, check_ok=False) or "")
    except Exception as e:
        save("logcat", f"{type(e).__name__}: {e}")
    print(f"[ui] {name}: at the stall, host TCP lines for {list(ports)}: {lines[:12]}", file=sys.stderr)
    return {"ports": list(ports), "netstat": lines[:40], "files": files}


# The update part's red, found: under host load the emulator's user-mode network ended the guest's stream of the 68 MB APK
# early when the mock closed the connection first, though the mock had written every byte (T511's loaded run: `served`
# 68400096 of 68400096, no write error, only TIME_WAIT on the mock's side; "unexpected end of stream" 4 s in). So the mock
# lets the app close first: after a body it reads until the app's end of stream, bounded by MOCK_LINGER_S.
MOCK_LINGER_S = 120


def linger_until_closed(sock, timeout_s=MOCK_LINGER_S, clock=time.time):
    """Waits for the peer to close `sock` (recv returns b"") or a reset, at most timeout_s. A peer that sends more (a request
    on the same connection, though every answer says Connection: close) ends the wait at once: the handler then closes and
    the client sends it again on a new connection. Returns {ended: "peer closed" | "peer sent more" | "reset" | "timeout",
    seconds}."""
    t0 = clock()
    ended = "timeout"
    try:
        while True:
            left = timeout_s - (clock() - t0)
            if left <= 0:
                break
            sock.settimeout(min(left, 5.0))
            try:
                ended = "peer sent more" if sock.recv(65536) else "peer closed"
                break
            except TimeoutError:
                continue
    except OSError:
        ended = "reset"
    return {"ended": ended, "seconds": round(clock() - t0, 1)}
# end T511


# T499
# --- features-sky: flights and the sun below you, and a muted button says why (the idea of 2026-12-07) ----------------------
HORIZON_REASON_UP = "Satellites show only when looking up."  # HorizonPlace.UP_ONLY
HORIZON_REASON_HERE = "Satellites show only at your location: they are the ones your phone hears."  # HorizonPlace.HERE_ONLY (T531)
SATELLITES_MUTED = "^Satellites$"  # a muted toggle: no tick
# 6 km west of Mount Rainier's summit (a public place, inside areas.json's rainier box) at 5,000 m: the summit stands between
# the eye and the low aircraft to its east. The summit is the chosen point for the reasons.
BELOW_FIX = (46.8529, -121.8400, 5000)
BELOW_SUMMIT = (46.8529, -121.7604)
# A synthetic replay (made-up hexes and call signs, no real flight): one below in sight, one low behind the summit, one above.
BELOW_AIRCRAFT = (
    {"hex": "c0ffb1", "flight": "TST1", "lat": 46.9200, "lon": -121.8400, "altM": 2500, "want": "shown"},  # 7.5 km north, 18° down
    {"hex": "c0ffb2", "flight": "TST2", "lat": 46.8529, "lon": -121.6650, "altM": 3000, "want": "hidden"},  # 13 km east, past the summit
    {"hex": "c0ffb3", "flight": "TST3", "lat": 46.8000, "lon": -121.7000, "altM": 9000, "want": "absent"},  # above the level
)
BELOW_SUN_MIN = (5, 8, 11, 14)  # minutes after the flat sunset tried until the sun stands below the level and in view


def below_replay():
    """T499, pure (test_android_ui.py): BELOW_AIRCRAFT as a replay file (T311's format, one frame, geometric heights in feet:
    the step sets the undulation to 0, so they are the heights above EGM2008 the view uses)."""
    ac = [{"hex": a["hex"], "type": "adsb_icao", "lat": a["lat"], "lon": a["lon"], "alt_baro": round(a["altM"] / 0.3048),
           "alt_geom": round(a["altM"] / 0.3048), "gs": 120, "track": 90.0, "baro_rate": 0, "seen_pos": 0.5, "seen": 0.4,
           "flight": a["flight"].ljust(8), "category": "A1", "squawk": "1200"} for a in BELOW_AIRCRAFT]
    return json.dumps({"comment": "T499: synthetic aircraft around Mount Rainier for the look-down view; made up.", "loopS": 0,
                       "frames": [{"t": 0, "ac": ac}]})


def below_flights_faults(h):
    """T499, pure (test_android_ui.py): the faults of GET /horizon looking down at BELOW_FIX against BELOW_AIRCRAFT: the layer
    reported with `down`, each aircraft below the level listed (solid or hollow as it wants), the one above not listed."""
    f = (h or {}).get("flights")
    if not f:
        return [f"no flights block looking down: {(h or {}).get('layers')}"]
    faults = [] if f.get("down") is True else [f"flights.down is {f.get('down')!r}"]
    listed = {a.get("hex"): a for a in f.get("aircraft") or []}
    for a in BELOW_AIRCRAFT:
        got = listed.get(a["hex"])
        if a["want"] == "absent":
            if got:
                faults.append(f"{a['flight']} above the level is listed looking down ({got.get('elevationDeg')}°)")
            continue
        if not got:
            faults.append(f"{a['flight']} below the level is not listed (listed: {sorted(listed)})")
            continue
        if not (got.get("elevationDeg") or 0) < 0:
            faults.append(f"{a['flight']} is not below the level: {got.get('elevationDeg')}°")
        if got.get("hidden") != (a["want"] == "hidden"):
            faults.append(f"{a['flight']} hidden is {got.get('hidden')}, wanted {a['want']}")
    return faults


def below_sun_at(sunset_ms, minutes):
    """T499, pure: the ISO instant `minutes` after the flat sunset (ms), as `POST /horizon?sunAt=` takes it."""
    return time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime(sunset_ms / 1000 + minutes * 60))


def tap_reason(dev, want, frame, out, errors, label, scrolls=0):
    """T499: taps the muted Satellites toggle on the screen as it stands and waits for `want` (the reason's text) in the line
    under the toggles; frame `frame`; a second tap lets the line go. Records out[label] = {seen, gone}. T594: `scrolls`, up to
    so many short swipes up the pane when the line is not on screen after the tap (`scrolled`: how many it took): with the
    height row above the toggles (T533) the line lands under the view bar."""
    n, nodes = dev.wait_for(SATELLITES_MUTED, 15)
    if not n:
        errors.append(f"{label}: no muted Satellites toggle (texts: {dev.texts(nodes)[:25]})")
        out[label] = {"seen": None}
        return
    dev.tap(n)
    r, nodes = dev.wait_for("^" + re.escape(want) + "$", 6)
    scrolled = 0
    while not r and scrolled < scrolls:
        w, h, _ = screen(dev)
        dev.shell("input", "swipe", str(w // 2), str(h * 8 // 10), str(w // 2), str(h * 65 // 100), "400")
        scrolled += 1
        time.sleep(0.8)
        r, nodes = dev.wait_for("^" + re.escape(want) + "$", 3)
    out["frames"][frame] = dev.screencap(frame)[0]
    seen = bool(r)
    gone = None
    if seen:
        n = dev.find(SATELLITES_MUTED, nodes)
        if n:
            dev.tap(n)
            time.sleep(0.8)
            gone = dev.find("^" + re.escape(want) + "$") is None if want != HORIZON_REASON_HERE else None  # T317's line stays at a point
    else:
        errors.append(f"{label}: a tap on the muted Satellites did not say {want!r} (texts: {dev.texts(nodes)[:25]})")
    out[label] = {"seen": seen, "gone": gone, **({"scrolled": scrolled} if scrolls else {})}
    if gone is False:
        errors.append(f"{label}: a second tap did not let the reason go")


def horizon_down_below(dev, args):
    """T499 (the idea of 2026-12-07; the owner: "Clicking on them should tell you", "Should be able to see flights below me
    though"), after T408's part, on the debug build beside the release one. The emulator's fix at BELOW_FIX, 5,000 m up 6 km
    west of Mount Rainier's summit; Flight tracking on with a synthetic replay (BELOW_AIRCRAFT, the undulation 0), Flights and
    Sun on, Sky range All; the Horizon view open looking down. The muted Satellites toggle tapped: "Satellites show only when
    looking up." under the toggles (`horizon-down-reason-here`), a second tap lets it go; GET /horizon `flights` (`down`) lists
    the aircraft below the level, the one past the summit hollow, the one above left out (`horizon-down-flights`). The Sun
    layer pinned a few minutes after the flat sunset until `sunBelow.state` is `shown` (`horizon-down-sun`: the sun and its
    path below the level). Then at the summit as a chosen point, still looking down, the tap says both sentences
    (`horizon-down-reason-point`); the Panorama there, its Layers panel and the tap (`panorama-layers-reason`); the List and
    the tap (`panorama-list-reason`). Always after: the replay stopped, the pins and the look let go, the layers, Sky range
    and Flight tracking as found, the view closed, the fix back at Paradise, the debug build stopped if it was not running."""
    t0 = time.time()
    pkg = debug.DEBUG_PACKAGE
    if pkg not in dev.shell("pm", "list", "packages", pkg, check_ok=False):
        return fail(f"the debug build ({pkg}) is not installed on {args.serial}: the step sets the replay and the sun through debug routes")
    exe = debug.adb_path()
    was_running = debug.app_pid(exe, args.serial, pkg) is not None
    lat, lon, alt = BELOW_FIX
    dev.adb("emu", "geo", "fix", str(lon), str(lat), str(alt), check_ok=False)
    dev.shell("am", "force-stop", pkg, check_ok=False)
    # The map behind the view stays at Paradise, where the other steps hold it: a map shown at the fix would keep online
    # tiles around Liberty Cap that peaks-online's first press counts on fetching.
    dev.shell("am", "start", "-W", "-a", "android.intent.action.VIEW", "-d", f"'dystopo://map?lat={PARADISE[0]}&lon={PARADISE[1]}&z=13'", "-n", debug.activity(pkg), timeout=60)
    port = args.port or _free_port()
    srv = DebugServer(port, args.serial)
    errors, out = [], {"frames": {}}
    before = {}
    try:
        time.sleep(2)
        _, h0 = srv.call("GET", "/horizon")
        before = {"layers": (h0 or {}).get("layers") or {}, "skyRange": (h0 or {}).get("skyRange"), "tracking": (h0 or {}).get("flightTracking")}
        code, r = srv.call("POST", "/aircraft/replay?name=t499-below&undulationM=0&wait=3000", body=below_replay().encode("utf-8"))
        if code != 200:
            return fail(f"replay: {code} {str(r)[:300]}", **out)
        srv.call("POST", "/horizon?flights=1&sun=1&skyRange=all&down=1")
        srv.call("POST", "/horizon/ui?open=1&down=1")
        # From 5,000 m the sweep reads 200 km of terrain (a cold debug build fetches it): wait for it and the peaks.
        _, h = srv.call("GET", "/horizon?wait=240000", timeout=300)
        deadline = time.time() + 30
        while time.time() < deadline and len(((h or {}).get("drawn") or {}).get("flightsDrawn") or []) < 2:
            time.sleep(2)
            _, h = srv.call("GET", "/horizon")
        h = h or {}
        out["look"] = {k: (h.get("look") or {}).get(k) for k in ("down", "altM")}
        out["aloft"] = (h.get("horizon") or {}).get("aloft")
        out["disabled"] = h.get("disabled")
        out["flights"] = [{k: a.get(k) for k in ("label", "elevationDeg", "distanceM", "horizonDeg", "hidden")} for a in (h.get("flights") or {}).get("aircraft") or []]
        out["flightsDrawn"] = (h.get("drawn") or {}).get("flightsDrawn")
        if out["look"].get("down") is not True:
            errors.append(f"the view is not looking down: {out['look']}")
        if (out["disabled"] or {}) != {"satellites": HORIZON_REASON_UP}:
            errors.append(f"looking down at the fix, disabled is {out['disabled']}, not Satellites alone with its reason")
        errors.extend(below_flights_faults(h))
        # 1. The muted Satellites at the fix says why.
        tap_reason(dev, HORIZON_REASON_UP, "horizon-down-reason-here", out, errors, "reasonHere")
        out["frames"]["horizon-down-flights"] = dev.screencap("horizon-down-flights")[0]
        # 2. The sun just after sunset, below the level and still in view from 5,000 m.
        sunset = ((h.get("sun") or {}).get("flatSunsetMs"))
        sun = None
        for m in BELOW_SUN_MIN if sunset else ():
            srv.call("POST", f"/horizon?sunAt={below_sun_at(sunset, m)}")
            _, hs = srv.call("GET", "/horizon")
            sun = (hs or {}).get("sunBelow") or {}
            sun["minutesAfterSunset"] = m
            if sun.get("state") == "shown":
                break
        out["sun"] = sun
        drawn_sun = None
        if not sun or sun.get("state") != "shown":
            errors.append(f"the sun after sunset never stood below the level in view: {sun} (flatSunsetMs {sunset})")
        else:
            line, nodes = dev.wait_for(r"^The sun is .+ below the level, toward ", 8)
            time.sleep(1.0)
            out["frames"]["horizon-down-sun"] = dev.screencap("horizon-down-sun")[0]
            _, hs = srv.call("GET", "/horizon")
            drawn = (hs or {}).get("drawn") or {}
            drawn_sun = {k: drawn.get(k) for k in ("sunBelow", "sunBelowPathDrawn", "sunNowDrawn", "sunAt")}
            if not line or drawn.get("sunBelow") != "shown" or not drawn.get("sunNowDrawn") or not drawn.get("sunBelowPathDrawn"):
                errors.append(f"the sun below the level is not drawn with its line: {drawn_sun} (line {bool(line)})")
        out["sunDrawn"] = drawn_sun
        srv.call("POST", "/horizon?sunAt=none")
        # 3. At a chosen point (the summit), still looking down: both sentences; then the Panorama's Layers panel and the List.
        slat, slon = BELOW_SUMMIT
        srv.call("POST", f"/horizon/ui?lat={slat}&lon={slon}&down=1")
        time.sleep(2)
        tap_reason(dev, f"{HORIZON_REASON_UP} {HORIZON_REASON_HERE}", "horizon-down-reason-point", out, errors, "reasonPoint", scrolls=3)
        srv.call("POST", "/horizon/switch?to=panorama", timeout=30)
        b, nodes = dev.wait_for(LAYERS_BUTTON, 30)
        if not b:
            errors.append(f"no Layers button on the Panorama at the point (texts: {dev.texts(nodes)[:25]})")
        else:
            dev.tap(b)
            dev.wait_for(PANORAMA_TITLE, 5)
            tap_reason(dev, HORIZON_REASON_HERE, "panorama-layers-reason", out, errors, "reasonPanorama")
            b = dev.find(LAYERS_BUTTON)
            if b:
                dev.tap(b)
        srv.call("POST", "/horizon/switch?to=list", timeout=30)
        dev.wait_for(LIST_TITLE, 15)
        tap_reason(dev, HORIZON_REASON_HERE, "panorama-list-reason", out, errors, "reasonList")
    finally:
        try:
            srv.call("POST", "/horizon?sunAt=none&down=auto")
            srv.call("POST", "/aircraft/replay?stop=1&undulationM=none&wait=0")
            srv.call("POST", "/horizon/ui?open=0")
            layers = before.get("layers") or {}
            restore = "&".join(f"{k}={1 if layers[k] else 0}" for k in ("flights", "sun") if k in layers)
            if before.get("skyRange"):
                restore += ("&" if restore else "") + f"skyRange={before['skyRange']}"
            if restore:
                srv.call("POST", f"/horizon?{restore}")
            if before.get("tracking") is False:
                srv.call("POST", "/aircraft?on=0")
        except Exception as e:  # reported by the checks above; never raised over the result
            print(f"[ui] horizon-down (T499) cleanup: {type(e).__name__}: {e}", file=sys.stderr)
        if not was_running:
            dev.shell("am", "force-stop", pkg, check_ok=False)
        if not args.port:
            dev.adb("forward", "--remove", f"tcp:{port}", check_ok=False)
        dev.adb("emu", "geo", "fix", str(PARADISE[1]), str(PARADISE[0]), "1629", check_ok=False)
        if f"package:{PACKAGE}" in dev.shell("pm", "list", "packages", PACKAGE, check_ok=False).split():
            open_map(dev, *PARADISE, 13)
    frames = out.pop("frames")
    out["seconds"] = round(time.time() - t0, 1)
    return {"ok": not errors, "png": frames.get("horizon-down-flights"), "frames": frames, **out, **({"error": "; ".join(errors)} if errors else {})}


def horizon_down_step_t499(dev, args):
    """The step `horizon-down`: T408's part on the release build by taps (horizon_down_step), then T499's on the debug build
    beside it (horizon_down_below). One result: T408's keys, T499's under `below`, ok when both are."""
    res = horizon_down_step(dev)
    below = horizon_down_below(dev, args)
    res["below"] = below
    if not below.get("ok"):
        res["ok"] = False
        res["error"] = "; ".join(e for e in (res.get("error"), f"T499: {below.get('error')}") if e)
    res["seconds"] = round((res.get("seconds") or 0) + (below.get("seconds") or 0), 1)
    return res
# end T499



# T505
# --- features: Open with Dystopo (the idea of 2026-12-11) -------------------------------------------------------------------
OPEN_WITH_DIR = "/sdcard/Download"
OPEN_WITH_GPX = "paradise-out-and-back.gpx"  # the public fixture (shared/src/commonTest/resources/gpx): a route and a track
OPEN_WITH_TEXT = "openwith-notes.txt"  # a file of neither kind
OPEN_WITH_PACK = "openwith-sample.pmtiles"  # the pack's file on the phone: a name of its own, never an installed pack's
OPEN_WITH_PACK_NAME = "openwith-sample"  # the area it becomes (PackManager.importName)
OPEN_WITH_UNSUPPORTED = "Not a GPX file or offline map: openwith-notes.txt"  # OpenWithRule.unsupportedLine
OPEN_WITH_ADDED = "Added 1 route from paradise-out-and-back.gpx"  # ImportText.routes, on the opened route's card
OPEN_WITH_HOLD_MS_PER_MB = 400  # POST /openwith/hold: the 8 MB small pack copies in about 3.5 s, long enough for a frame of its line


def open_with_faults(j, kind, action, name):
    """T505, pure (test_android_ui.py): the faults of one `GET /openwith` answer [j] after a file of [kind] (`gpx`, `pack`,
    `unsupported`) named [name] was opened by [action] (`view` or `send`). A list."""
    j = j or {}
    last = j.get("last") or {}
    faults = [f"{k} {last.get(k)!r}, not {want!r}" for k, want in (("kind", kind), ("action", action), ("name", name)) if last.get(k) != want]
    if kind == "gpx":
        r = last.get("result") or {}
        if not r.get("imported"):
            faults.append(f"no route imported ({r.get('message') or r.get('error')})")
        if last.get("line") is not None:
            faults.append(f"a route that opened says its line on the card, not in a toast ({last.get('line')!r})")
    elif kind == "pack":
        imp = j.get("packImport") or {}
        if imp.get("state") != "done" or imp.get("name") != OPEN_WITH_PACK_NAME:
            faults.append(f"the pack import is {imp.get('state')!r} ({imp.get('name') or imp.get('error')}), not done as {OPEN_WITH_PACK_NAME!r}")
        if not j.get("offlineMapsOpen"):
            faults.append("Offline maps is not open")
    elif kind == "unsupported" and last.get("line") != OPEN_WITH_UNSUPPORTED:
        faults.append(f"the line is {last.get('line')!r}, not {OPEN_WITH_UNSUPPORTED!r}")
    return faults


def media_file_id(dev, name):
    """T505: the MediaStore id of OPEN_WITH_DIR/<name> (indexed as adb writes it; scanned too, so its size is known), or None."""
    dev.shell("am", "broadcast", "-a", "android.intent.action.MEDIA_SCANNER_SCAN_FILE", "-d", f"file://{OPEN_WITH_DIR}/{name}", check_ok=False)
    for _ in range(15):
        text = dev.shell(f"content query --uri content://media/external/file --projection _id:_size --where \"_display_name='{name}'\"", check_ok=False)
        m = re.search(r"_id=(\d+), _size=(\d+)", text)
        if m:
            return m.group(1)
        time.sleep(1)
    return None


def open_with_step(dev, args):
    """T505 (the idea of 2026-12-11; the owner, 2026-12-13, "GPX, packs + generic"): on the debug build, files opened the way
    another app hands them over, from content URIs of files pushed to Downloads (the shell grants the read). (1) With the app
    stopped, `am start -a android.intent.action.VIEW -t application/gpx+xml -d <uri>` of the public paradise-out-and-back.gpx
    starts it and opens the route, the import's sentence on its card (frame `open-with-gpx`; `GET /openwith` kind gpx by its
    content, a route imported, no toast). (2) The route deleted, a SEND of the same file (`application/octet-stream`, the URI
    in EXTRA_STREAM; also as the data, which carries the shell's grant: `am` puts no ClipData) to the running app opens it again
    (frame `open-with-send`). (3) A VIEW of a small public pack (`out/rainier-dem-small.pmtiles`, else --dem) as
    openwith-sample.pmtiles opens Offline maps with the copy's line under way ("Importing openwith-sample.pmtiles: N of 9 MB",
    slowed by `POST /openwith/hold`; frame `open-with-pack-job`), then the pack's row (frame `open-with-pack`; the import done
    as openwith-sample). (4) A VIEW of a text file as `application/octet-stream` shows the unsupported line in a toast (frame
    `open-with-unsupported`). Always after: the routes and the pack it added removed, the files deleted, the debug build
    stopped if it was not running."""
    t0 = time.time()
    pkg = debug.DEBUG_PACKAGE
    if pkg not in dev.shell("pm", "list", "packages", pkg, check_ok=False):
        return fail(f"the debug build ({pkg}) is not installed on {args.serial}: the step reads Open with through debug routes")
    exe = debug.adb_path()
    was_running = debug.app_pid(exe, args.serial, pkg) is not None
    act = debug.activity(pkg)
    gpx_src = os.path.join(REPO, "shared", "src", "commonTest", "resources", "gpx", OPEN_WITH_GPX)
    pack_src = next((p for p in (os.path.join(REPO, "out", "rainier-dem-small.pmtiles"), args.dem) if p and os.path.isfile(p)), None)
    if not pack_src:
        return fail(f"no pack to open: neither out/rainier-dem-small.pmtiles nor {args.dem}")
    port = args.port or _free_port()
    errors, out, frames, routes = [], {"packFile": os.path.basename(pack_src)}, {}, []
    srv = None

    def shot(name):
        frames[name] = dev.screencap(name)[0]

    def uri(name):
        i = media_file_id(dev, name)
        if not i:
            raise _OpenWithStop(f"{name} is not in the media store after its push")
        return f"content://media/external/file/{i}"

    def start(action, mime, u, wait=True):
        extra = ["--eu", "android.intent.extra.STREAM", u] if action == "SEND" else []
        dev.shell("am", "start", *(["-W"] if wait else []), "-a", f"android.intent.action.{action}", "-t", mime, "-d", u, *extra,
                  "--grant-read-uri-permission", "-n", act, timeout=60)

    def last_n(n, timeout=90, done=None):
        """GET /openwith once its `last` is the [n]th file and [done] holds of the answer (or the time is up)."""
        end = time.time() + timeout
        j = {}
        while time.time() < end:
            _, j = srv.call("GET", "/openwith")
            j = j or {}
            last = j.get("last") or {}
            if last.get("n") == n and (done is None or done(j)):
                break
            time.sleep(1)
        return j

    def imported(j):
        return ((j.get("last") or {}).get("result") or {}).get("imported") or []

    try:
        dev.shell("mkdir", "-p", OPEN_WITH_DIR, check_ok=False)
        local_text = os.path.join(dev.out, OPEN_WITH_TEXT)
        with open(local_text, "w", encoding="utf-8") as f:
            f.write("Notes for the trip: water at the trailhead.\n")
        for src, name in ((gpx_src, OPEN_WITH_GPX), (pack_src, OPEN_WITH_PACK), (local_text, OPEN_WITH_TEXT)):
            dev.adb("push", src, f"{OPEN_WITH_DIR}/{name}", timeout=300)
        os.remove(local_text)
        gpx_uri, pack_uri, text_uri = uri(OPEN_WITH_GPX), uri(OPEN_WITH_PACK), uri(OPEN_WITH_TEXT)
        # 1. VIEW of the GPX with the app stopped: it starts, the route opens.
        dev.shell("am", "force-stop", pkg, check_ok=False)
        start("VIEW", "application/gpx+xml", gpx_uri)
        srv = DebugServer(port, args.serial)
        j = out["view"] = last_n(1)  # `last` is written when the import has ended
        errors += [f"VIEW gpx: {f}" for f in open_with_faults(j, "gpx", "view", OPEN_WITH_GPX)]
        routes += imported(j)
        card, _ = dev.wait_for("^" + re.escape(OPEN_WITH_ADDED) + "$", 30)
        shot("open-with-gpx")
        if not card:
            errors.append(f"VIEW gpx: the route's card does not say {OPEN_WITH_ADDED!r}")
        # 2. SEND of the same file, the route deleted first: it opens again.
        for rid in routes:
            srv.call("DELETE", f"/routes/{rid}")
        start("SEND", "application/octet-stream", gpx_uri)
        j = out["send"] = last_n(2)
        errors += [f"SEND gpx: {f}" for f in open_with_faults(j, "gpx", "send", OPEN_WITH_GPX)]
        routes += imported(j)
        card, _ = dev.wait_for("^" + re.escape(OPEN_WITH_ADDED) + "$", 30)
        shot("open-with-send")
        if not card:
            errors.append(f"SEND gpx: the route's card does not say {OPEN_WITH_ADDED!r}")
        for rid in imported(j):
            srv.call("DELETE", f"/routes/{rid}")
        # 3. VIEW of the pack: Offline maps with the copy's line, then the pack's row.
        srv.call("POST", f"/openwith/hold?msPerMb={OPEN_WITH_HOLD_MS_PER_MB}")
        start("VIEW", "application/octet-stream", pack_uri)
        job, _ = dev.wait_for(r"^Importing " + re.escape(OPEN_WITH_PACK) + r": \d+ of \d+ MB$", 20)
        out["packJobLine"] = job and job["text"]
        shot("open-with-pack-job")
        if not job:
            errors.append("VIEW pack: no 'Importing openwith-sample.pmtiles: N of M MB' line on Offline maps while it copied")
        j = out["pack"] = last_n(3, timeout=120, done=lambda a: (a.get("packImport") or {}).get("state") in ("done", "failed"))
        errors += [f"VIEW pack: {f}" for f in open_with_faults(j, "pack", "view", OPEN_WITH_PACK)]
        row, _ = dev.wait_for("^" + re.escape(OPEN_WITH_PACK_NAME) + "$", 30)
        shot("open-with-pack")
        if not row:
            errors.append(f"VIEW pack: no {OPEN_WITH_PACK_NAME!r} row in Offline maps")
        srv.call("DELETE", f"/areas/{(j.get('packImport') or {}).get('area')}")  # T585: an opened file is an area
        srv.call("POST", "/packs/ui?show=false")
        time.sleep(1.5)
        # 4. VIEW of a text file: the line, in a toast (caught at once: a toast lasts 3.5 s).
        start("VIEW", "application/octet-stream", text_uri, wait=False)
        time.sleep(1.2)
        shot("open-with-unsupported")
        j = out["unsupported"] = last_n(4, timeout=30)
        errors += [f"VIEW text: {f}" for f in open_with_faults(j, "unsupported", "view", OPEN_WITH_TEXT)]
    except _OpenWithStop as e:
        errors.append(str(e))
    finally:
        try:
            if srv:
                for rid in routes:
                    srv.call("DELETE", f"/routes/{rid}")
                srv.call("POST", "/packs/ui?show=false")
        except Exception as e:  # reported by the checks above; never raised over the result
            print(f"[ui] open-with cleanup: {type(e).__name__}: {e}", file=sys.stderr)
        dev.shell("rm", "-f", *(f"{OPEN_WITH_DIR}/{n}" for n in (OPEN_WITH_GPX, OPEN_WITH_PACK, OPEN_WITH_TEXT)), check_ok=False)
        if not was_running:
            dev.shell("am", "force-stop", pkg, check_ok=False)
        if not args.port:
            dev.adb("forward", "--remove", f"tcp:{port}", check_ok=False)
        if f"package:{PACKAGE}" in dev.shell("pm", "list", "packages", PACKAGE, check_ok=False).split():
            open_map(dev, *PARADISE, 13)
    out["seconds"] = round(time.time() - t0, 1)
    return {"ok": not errors, "png": frames.get("open-with-gpx"), "frames": frames, **out, **({"error": "; ".join(errors)} if errors else {})}


class _OpenWithStop(Exception):
    """T505: the open-with step stops early (the reason is its message)."""
# end T505

# T510
# --- features-sky: the current view marked on the map (the owner, 2026-12-13) ---------------------------------------------
# Public places only (areas.json `rainier`): the fix at Paradise; the long-pressed point a meadow 1.5 km NNE of it, below
# Panorama Point; the peak Mount Rainier's summit (a candidate of the Horizon view at Paradise); the search "Paradise".
VM_FIX = PARADISE
VM_POINT = (46.7990, -121.7290)
VM_PEAK = "Mount Rainier"
VM_SEARCH = "Myrtle Falls"
VM_MOVE_M = 500  # the fix moved this far north: the pointer moves with it
VM_NEAR_M = 300  # the place this far east of the fix, at z10
VM_PLACE_TOL_M = 150  # "Sky from here" may stand on a named feature within 100 m of the press
VM_DARK = 60  # a pixel of the pointer's fill (#1a1a1a, anti-aliased): every channel under this
VM_DARK_SHARE = 0.5  # of the box inside the fill (vm_pointer_box) at least this share dark
VM_KEYS = ("source", "atFix", "via", "name", "lat", "lon", "drawn", "screenPx", "tipOffsetDp", "layer", "layerIndex", "lastChange")


def vm_offset(lat, lon, north_m=0.0, east_m=0.0):
    """T510, pure: the point north_m and east_m metres from lat, lon (flat-earth step, a few metres at these distances)."""
    return (lat + north_m / 111_195.0, lon + east_m / (111_195.0 * math.cos(math.radians(lat))))


def vm_distance_m(a, b):
    """T510, pure: metres between two (lat, lon) (equirectangular; good to a metre over a few km)."""
    x = math.radians(b[1] - a[1]) * math.cos(math.radians((a[0] + b[0]) / 2))
    y = math.radians(b[0] - a[0])
    return 6_371_000 * math.hypot(x, y)


def vm_brief(m):
    """T510, pure: the marker as the report quotes it (lat/lon to 5 places)."""
    if not m:
        return None
    out = {k: m.get(k) for k in VM_KEYS}
    for k in ("lat", "lon"):
        if isinstance(out.get(k), float):
            out[k] = round(out[k], 5)
    if out.get("drawn"):
        out["drawn"] = {k: round(v, 5) for k, v in out["drawn"].items()}
    return out


def view_marker_faults(m, source, at=None, tol_m=15.0, via=None):
    """T510, pure (test_android_ui.py): the faults of GET /horizon `marker` against what a frame wants: its `source`
    (`here|at`), `atFix` agreeing, near `at` (lat, lon) within tol_m, `via` when given, installed, drawn by the map in its
    layer (at the fix the puck's point, so near `at` too), no layer but the puck's over it and above the search dot's."""
    if not m:
        return [f"no marker (wanted {source})"]
    f = []
    if m.get("source") != source:
        f.append(f"source {m.get('source')!r}, not {source!r}")
    if m.get("atFix") is not (source == "here"):
        f.append(f"atFix {m.get('atFix')!r} with source {m.get('source')!r}")
    if via is not None and m.get("via") != via:
        f.append(f"via {m.get('via')!r}, not {via!r}")
    if not m.get("installedOnStyle"):
        f.append("not installed on the style")
    d = m.get("drawn")
    if not d:
        f.append(f"nothing drawn in {m.get('layer')}")
    if at is not None:
        if m.get("lat") is None or vm_distance_m((m["lat"], m["lon"]), at) > tol_m:
            f.append(f"marker at {m.get('lat')}, {m.get('lon')}, more than {tol_m:.0f} m from {at[0]:.5f}, {at[1]:.5f}")
        if d and source == "at" and vm_distance_m((d["lat"], d["lon"]), at) > tol_m:
            f.append(f"drawn at {d['lat']:.5f}, {d['lon']:.5f}, more than {tol_m:.0f} m from the place")
    li = m.get("layerIndex") or {}
    if li.get("above"):
        f.append(f"layers over the mark: {li['above'][:5]}")
    if (li.get("searchDot") or -1) >= 0 and (li.get("mark") or -1) < li["searchDot"]:
        f.append(f"the mark ({li.get('mark')}) under the search dot ({li['searchDot']})")
    return f


def vm_pointer_box(px, tip_dp, density):
    """T510, pure: the screen box (x0, y0, x1, y1) inside the pointer's fill, above the point px (x, y): 1.5 dp each side of
    the centre line, from 5 to 12 dp above the tip, the tip tip_dp above the point (the fill is 10 by 20 dp, apex down)."""
    x, y = px
    tip = y - tip_dp * density
    return (int(x - 1.5 * density), int(tip - 12 * density), int(x + 1.5 * density) + 1, int(tip - 5 * density) + 1)


def vm_dark_share(raster, box):
    """T510: the share of the box's pixels darker than VM_DARK in every channel (the pointer's fill), or None off screen."""
    x0, y0, x1, y1 = box
    if x0 < 0 or y0 < 0 or x1 > raster.w or y1 > raster.h or x1 <= x0 or y1 <= y0:
        return None
    n = dark = 0
    for yy in range(y0, y1):
        for xx in range(x0, x1):
            r, g, b = raster.px(xx, yy)
            n += 1
            dark += max(r, g, b) < VM_DARK
    return round(dark / n, 2)


def view_marker_step(dev, args):
    """T510 (the idea of 2026-12-13; the owner: "if I do 'sky from here' it shows nothing at the location"), on the debug
    build beside the release one. The fix injected at Paradise (VM_FIX); each frame on the map after `POST
    /horizon/switch?to=map` or system Back, its GET /horizon `marker` quoted and checked (view_marker_faults) and the pointer's
    fill found dark in the frame above the point (vm_pointer_box): at the fix (`view-marker-fix`: the pointer on the dot),
    the fix moved 500 m north (`view-marker-fix-moved`: the pointer moved with it), under Flying (the puck ahead of its fix, `view-marker-flying`); "Sky from here" on a
    long-pressed point (`view-marker-longpress`: the pointer there, the blue dot plain); the switch with nothing selected
    reopening at the kept place (`view-marker-reopen-kept`, the Horizon view's place line) and system Back keeping it
    (`view-marker-system-back`); a peak's "View from here" at z13 and z15 (`view-marker-peak-z13`, `-z15`: the pointer
    and the peak's triangle); a search made after keeping winning the switch (`view-marker-search`: the pointer on the red
    dot); an older search marker losing it to a newer kept place; the place 300 m from the fix at z10 (`view-marker-z10`);
    over the red trail (a planned route's midpoint, the route cleared; `view-marker-trail`), with Flights on beside it
    (`view-marker-flights`), on the night map (`view-marker-night`); the card on the pointer ("Current view, ...", "Back to
    here"; `view-marker-card`) and its "Back to here" tapped (`view-marker-back-to-here`: the pointer back on the dot);
    last, over the grey stale puck (a fix older than the gap rule, its lag inside the emulator's uptime; `view-marker-stale`).
    GET /map/marks: the two layers present, `unnamed` empty. Always after: the place let go, search, route, night,
    activity, flights and the device's fixes put back, the debug build stopped if it was not running."""
    t0 = time.time()
    pkg = debug.DEBUG_PACKAGE
    if pkg not in dev.shell("pm", "list", "packages", pkg, check_ok=False):
        return fail(f"the debug build ({pkg}) is not installed on {args.serial}: the step reads the marker through debug routes")
    exe = debug.adb_path()
    was_running = debug.app_pid(exe, args.serial, pkg) is not None
    dev.adb("emu", "geo", "fix", str(VM_FIX[1]), str(VM_FIX[0]), "1629", check_ok=False)
    dev.shell("am", "force-stop", pkg, check_ok=False)
    dev.shell("am", "start", "-W", "-a", "android.intent.action.VIEW", "-d", f"'dystopo://map?lat={VM_FIX[0]}&lon={VM_FIX[1]}&z=15'", "-n", debug.activity(pkg), timeout=60)
    port = args.port or _free_port()
    srv = DebugServer(port, args.serial)
    density = screen(dev)[2]
    errors, out = [], {"frames": {}, "markers": {}}
    before = {}

    def inject(lat, lon, extra=""):
        srv.call("POST", f"/location?lat={lat:.6f}&lon={lon:.6f}&accuracy=8{extra}")

    def camera(lat, lon, z):
        srv.call("POST", f"/camera?lat={lat:.6f}&lon={lon:.6f}&zoom={z}&bearing=0")
        time.sleep(2.5)

    def marker():
        _, h = srv.call("GET", "/horizon")
        return (h or {}).get("marker")

    def to_map():
        srv.call("POST", "/horizon/switch?to=map", timeout=30)

    def frame(name, label, source, at=None, tol_m=15.0, via=None, pixels=True):
        time.sleep(1.5)
        m = marker()
        path, raw = dev.screencap(name)
        out["frames"][name] = path
        b = vm_brief(m)
        faults = view_marker_faults(m, source, at, tol_m, via)
        if pixels and m and m.get("screenPx"):
            share = vm_dark_share(check.decode_png(raw), vm_pointer_box(m["screenPx"], m.get("tipOffsetDp") or 0, density))
            b["darkShare"] = share
            if share is not None and share < VM_DARK_SHARE:
                faults.append(f"the pointer's fill is not dark in the frame ({share} of the box)")
        out["markers"][label] = b
        errors.extend(f"{label}: {x}" for x in faults)
        return m

    def wait_open(seconds=20):
        deadline = time.time() + seconds
        while time.time() < deadline:
            _, h = srv.call("GET", "/horizon")
            if (h or {}).get("open"):
                return h
            time.sleep(0.5)
        return None

    try:
        time.sleep(2)
        _, st = srv.call("GET", "/settings")
        _, h0 = srv.call("GET", "/horizon")
        before = {"activity": (st or {}).get("trackActivity") or "foot", "night": (st or {}).get("night"),
                  "flights": ((h0 or {}).get("layers") or {}).get("flights"), "tracking": (h0 or {}).get("flightTracking")}
        srv.call("POST", "/horizon/ui?open=0")  # T510: lets any kept place go, so the step starts at the fix
        srv.call("POST", "/search/clear")
        # 1. At the fix: the pointer on the dot; the marks table names both layers.
        inject(*VM_FIX)
        camera(*VM_FIX, 15)
        m1 = frame("view-marker-fix", "fix", "here", VM_FIX)
        _, mk = srv.call("GET", "/map/marks")
        ids = [l.get("id") for l in (mk or {}).get("layers") or []]
        out["mapMarks"] = {"layers": [i for i in ids if i and i.startswith("dystopo-view-place")], "unnamed": (mk or {}).get("unnamed")}
        if "dystopo-view-place-mark" not in ids or "dystopo-view-place-fix" not in ids or (mk or {}).get("unnamed"):
            errors.append(f"GET /map/marks: {out['mapMarks']}")
        # 2. The fix moved 500 m north: the pointer moved with it.
        moved = vm_offset(*VM_FIX, north_m=VM_MOVE_M)
        inject(*moved)
        camera(*moved, 15)
        m2 = frame("view-marker-fix-moved", "fixMoved", "here", moved)
        if m1 and m2 and m1.get("drawn") and m2.get("drawn"):
            dm = vm_distance_m((m1["drawn"]["lat"], m1["drawn"]["lon"]), (m2["drawn"]["lat"], m2["drawn"]["lon"]))
            out["fixMovedM"] = round(dm, 1)
            if abs(dm - VM_MOVE_M) > 20:
                errors.append(f"fixMoved: the drawn pointer moved {dm:.0f} m, not {VM_MOVE_M}")
        # 4. Under Flying: the puck ahead of its fix (60 m/s east, 4 s old), the pointer on the puck.
        srv.call("POST", "/settings?trackActivity=air")
        inject(*VM_FIX, "&speed=60&bearing=90&lagMs=4000&altM=2500")
        time.sleep(1.5)
        _, loc = srv.call("GET", "/location")
        out["flyingAheadM"] = ((loc or {}).get("puck") or {}).get("aheadM")
        camera(*vm_offset(*VM_FIX, east_m=120), 16)
        mf = frame("view-marker-flying", "flying", "here")  # the puck keeps moving east: where it is drawn is checked below
        d = (mf or {}).get("drawn")
        east = vm_distance_m(VM_FIX, (VM_FIX[0], d["lon"])) if d and d["lon"] > VM_FIX[1] else 0.0
        out["flyingDrawnEastM"] = round(east)
        if not (out["flyingAheadM"] or 0) > 0 or east < 100 or abs(d["lat"] - VM_FIX[0]) > 0.0005:
            errors.append(f"flying: the pointer is not on the puck moved ahead of its fix (aheadM {out['flyingAheadM']}, drawn {d})")
        srv.call("POST", f"/settings?trackActivity={before['activity']}")
        inject(*VM_FIX)
        # 5. "Sky from here" on a long-pressed point: the pointer there, the blue dot plain.
        mid = ((VM_FIX[0] + VM_POINT[0]) / 2, (VM_FIX[1] + VM_POINT[1]) / 2)
        camera(*mid, 14)
        srv.call("POST", f"/map/longpress?lat={VM_POINT[0]}&lon={VM_POINT[1]}&wait=0")
        sky, nodes = dev.wait_for("^Sky from here$", 10)
        if not sky:
            errors.append(f"longpress: no 'Sky from here' on the card (texts: {dev.texts(nodes)[:20]})")
        else:
            dev.tap(sky)
            if not wait_open():
                errors.append("longpress: Sky from here did not open the view")
        to_map()
        camera(*mid, 14)
        ml = frame("view-marker-longpress", "longPress", "at", VM_POINT, VM_PLACE_TOL_M, "longPress")
        kept = (ml["lat"], ml["lon"]) if ml and ml.get("lat") is not None else VM_POINT
        if ml and ml.get("layer") != "dystopo-view-place-mark":
            errors.append(f"longPress: drawn in {ml.get('layer')}, not the place's layer (the blue dot not plain)")
        # 6. The switch with nothing selected reopens at the kept place; system Back keeps it.
        _, sw = srv.call("POST", "/horizon/switch?to=horizon", timeout=30)
        out["reopen"] = {"from": (sw or {}).get("from"), "point": (sw or {}).get("point")}
        if (sw or {}).get("from") != "kept" or not (sw or {}).get("point"):
            errors.append(f"reopen: the switch with nothing selected opened from {out['reopen']}, not at the kept place")
        time.sleep(3)
        out["frames"]["view-marker-reopen-kept"] = dev.screencap("view-marker-reopen-kept")[0]
        out["markers"]["reopenKept"] = vm_brief(marker())
        dev.shell("input", "keyevent", "KEYCODE_BACK")
        time.sleep(1.5)
        _, h = srv.call("GET", "/horizon")
        if (h or {}).get("open"):
            errors.append("systemBack: Back did not close the view at the kept place")
        camera(*mid, 14)
        frame("view-marker-system-back", "systemBack", "at", kept, 5, "kept")
        # 7. A peak's "View from here" at z13 and z15: the pointer and the peak's triangle.
        inject(*VM_FIX)  # fresh: a fix a few minutes old hands the puck to the terrain estimate (T203)
        srv.call("POST", "/horizon/ui?open=1")
        _, h = srv.call("GET", "/horizon?wait=180000", timeout=240)
        deadline = time.time() + 120
        while True:  # the peaks of the view at the fix come after the horizon (the kept place's lack the summit)
            names = [x.get("name") for x in (((h or {}).get("peaks") or {}).get("peaks") or [])]
            if VM_PEAK in names and not (h or {}).get("point") or time.time() > deadline:
                break
            time.sleep(2)
            _, h = srv.call("GET", "/horizon")
        out["peakWaitS"] = round(time.time() - deadline + 120, 1)
        code, h = srv.call("POST", f"/horizon?viewFrom={urllib.parse.quote(VM_PEAK)}")  # T542: no other peak in its place
        out["peakTried"] = [f"{VM_PEAK}: {code}"]
        if code != 200:
            _, hd = srv.call("GET", "/horizon")
            pk = (hd or {}).get("peaks") or {}
            out["peakDiag"] = {"point": (hd or {}).get("point"), "reason": pk.get("reason"), "candidates": pk.get("candidates"),
                               "names": [x.get("name") for x in pk.get("peaks") or []][-6:], "puck": (srv.call("GET", "/location")[1] or {}).get("puck")}
            errors.append(f"peak: viewFrom {VM_PEAK}: {code} {str(h)[:200]}")
        to_map()
        pk = (h or {}).get("point") or {}
        peak_at = (pk.get("lat"), pk.get("lon")) if pk.get("lat") is not None else SUMMIT
        out["peak"] = {"name": pk.get("name"), "lat": peak_at[0], "lon": peak_at[1], "tagM": pk.get("tagM")}
        camera(*peak_at, 13)
        frame("view-marker-peak-z13", "peakZ13", "at", peak_at, 5, "peak")
        camera(*peak_at, 15)
        frame("view-marker-peak-z15", "peakZ15", "at", peak_at, 5, "peak")
        # 8. A search made after keeping wins the switch: the views open at the result; the pointer on the red dot.
        deadline = time.time() + 90
        while True:  # 503 while the search index loads
            code, sr = srv.call("POST", f"/search/select?q={urllib.parse.quote(VM_SEARCH)}&i=0")
            if code != 503 or time.time() > deadline:
                break
            time.sleep(2)
        if code != 200:
            errors.append(f"search: select {VM_SEARCH}: {code} {str(sr)[:200]}")
        time.sleep(2)
        _, ss = srv.call("GET", "/search/status")
        _, sw = srv.call("POST", "/horizon/switch?to=horizon", timeout=30)
        out["searchSwitch"] = {"from": (sw or {}).get("from"), "point": (sw or {}).get("point")}
        if (sw or {}).get("from") != "search":
            errors.append(f"search: a search made after keeping did not win the switch: {out['searchSwitch']}")
        to_map()
        sp = (sw or {}).get("point") or {}
        search_at = (sp.get("lat"), sp.get("lon")) if sp.get("lat") is not None else VM_FIX
        camera(*search_at, 15)
        frame("view-marker-search", "search", "at", search_at, 5, "search")
        # 9. A newer kept place beats the older search marker; then 300 m from the fix at z10.
        near = vm_offset(*VM_FIX, east_m=VM_NEAR_M)
        srv.call("POST", f"/horizon/ui?lat={near[0]:.6f}&lon={near[1]:.6f}&radius=1")
        to_map()
        _, sw = srv.call("POST", "/horizon/switch?to=horizon", timeout=30)
        out["keptOverOldSearch"] = {"from": (sw or {}).get("from")}
        if (sw or {}).get("from") != "kept":
            errors.append(f"keptOverOldSearch: the switch opened from {(sw or {}).get('from')!r} with an older search marker, not the kept place")
        to_map()
        srv.call("POST", "/search/clear")
        camera(*VM_FIX, 10)
        frame("view-marker-z10", "z10", "at", near, 5, "kept", pixels=False)  # at z10 the 300 m are ~6 dp: the eye reads the frame
        # 10. Over a red trail: the midpoint of a route planned from Paradise to Panorama Point (on the Skyline Trail).
        code, rt = srv.call("POST", f"/route?from={PARADISE[0]},{PARADISE[1]}&to={PANORAMA[0]},{PANORAMA[1]}&mode=hike&wait=120000", timeout=200)
        trail = vm_route_mid(rt) if code == 200 else None
        srv.call("POST", "/route/clear")
        out["trail"] = {"code": code, "at": trail}
        if not trail:
            errors.append(f"trail: no route midpoint ({code} {str(rt)[:200]})")
            trail = PANORAMA
        srv.call("POST", f"/horizon/ui?lat={trail[0]:.6f}&lon={trail[1]:.6f}&radius=1")
        to_map()
        camera(*trail, 16)
        frame("view-marker-trail", "trail", "at", trail, 5, "debug")
        # 11. Flights on beside it: a synthetic aircraft 400 m east of the place.
        plane = vm_offset(*trail, east_m=400)
        code, r = srv.call("POST", "/aircraft/replay?name=t510-beside&undulationM=0&wait=3000", body=vm_replay(plane).encode("utf-8"))
        srv.call("POST", "/horizon?flights=1")
        time.sleep(4)
        camera(*vm_offset(*trail, east_m=200), 15)
        frame("view-marker-flights", "flights", "at", trail, 5, "debug")
        _, ac = srv.call("GET", "/aircraft")
        out["flightsDrawn"] = (ac or {}).get("count")
        srv.call("POST", "/aircraft/replay?stop=1&undulationM=none&wait=0")
        if before.get("flights") is False:
            srv.call("POST", "/horizon?flights=0")
        # 12. The night map.
        srv.call("POST", "/settings?night=on")
        time.sleep(3)
        camera(*trail, 16)
        frame("view-marker-night", "night", "at", trail, 5, "debug", pixels=False)  # the base is dark too: the halo carries it
        srv.call("POST", f"/settings?night={'on' if before.get('night') in (True, 'on') else 'off'}")
        time.sleep(2)
        # 13. The card on the pointer: its line and "Back to here", tapped: the pointer back on the dot.
        camera(*trail, 16)
        _, lp = srv.call("POST", f"/map/longpress?lat={trail[0]:.6f}&lon={trail[1]:.6f}&wait=0")
        out["card"] = {k: (lp or {}).get(k) for k in ("mark", "markKey", "markActions")}
        b, nodes = dev.wait_for("^Back to here$", 10)
        out["frames"]["view-marker-card"] = dev.screencap("view-marker-card")[0]
        if (lp or {}).get("markKey") != "view" or (lp or {}).get("mark") != "Current view, the sky views look from here" or not b:
            errors.append(f"card: {out['card']} (Back to here shown: {bool(b)})")
        if b:
            dev.tap(b)
            time.sleep(1.5)
        camera(*VM_FIX, 15)
        frame("view-marker-back-to-here", "backToHere", "here", VM_FIX)
        # 14. The grey stale puck, last: a fix older than the gap rule. Its age is stamped in elapsed realtime, which starts at
        # the emulator's boot: a lag past the uptime gave a negative stamp, which the map reads as "now" (fixElapsedMs), so
        # right after a sweep reboot a ten-minute lag showed a fresh blue puck. The lag stays inside the uptime (vm_stale_lag).
        camera(*VM_FIX, 15)
        _, loc = srv.call("GET", "/location")
        stale_after = float(((loc or {}).get("puck") or {}).get("staleAfterS") or 300)
        up = vm_uptime_s(dev.shell("cat", "/proc/uptime", check_ok=False))
        lag_ms, wait_s = vm_stale_lag(up, stale_after)
        out["staleSetup"] = {"uptimeS": up, "staleAfterS": stale_after, "lagMs": lag_ms, "waitedS": wait_s}
        if wait_s:
            time.sleep(wait_s)
        mode = None
        inject(*VM_FIX, f"&lagMs={lag_ms}")
        deadline = time.time() + 10
        while time.time() < deadline:
            _, loc = srv.call("GET", "/location")
            mode = (loc or {}).get("puckMode")
            if mode == "stale":
                break
            time.sleep(1)
        pk = (loc or {}).get("puck") or {}
        out["staleMode"] = mode
        out["stalePuck"] = {k: pk.get(k) for k in ("mode", "source", "ageS", "staleAfterS")}
        if mode != "stale" or not (pk.get("ageS") or 0) > stale_after:
            errors.append(f"stale: the puck is {mode!r} at age {pk.get('ageS')} s, not grey past {stale_after:.0f} s ({out['staleSetup']})")
        frame("view-marker-stale", "stale", "here", VM_FIX)
    finally:
        try:
            srv.call("POST", "/horizon/ui?open=0")
            srv.call("POST", "/search/clear")
            srv.call("POST", "/route/clear")
            srv.call("POST", "/map/longpress/cancel")
            srv.call("POST", "/aircraft/replay?stop=1&undulationM=none&wait=0")
            if before.get("activity"):
                srv.call("POST", f"/settings?trackActivity={before['activity']}")
            if before.get("night") not in (None, True, "on"):
                srv.call("POST", "/settings?night=off")
            if before.get("flights") is False:
                srv.call("POST", "/horizon?flights=0")
            if before.get("tracking") is False:
                srv.call("POST", "/aircraft?on=0")
            srv.call("POST", "/location?device=1")
        except Exception as e:  # reported by the checks above; never raised over the result
            print(f"[ui] view-marker (T510) cleanup: {type(e).__name__}: {e}", file=sys.stderr)
        if not was_running:
            dev.shell("am", "force-stop", pkg, check_ok=False)
        if not args.port:
            dev.adb("forward", "--remove", f"tcp:{port}", check_ok=False)
        dev.adb("emu", "geo", "fix", str(PARADISE[1]), str(PARADISE[0]), "1629", check_ok=False)
        if f"package:{PACKAGE}" in dev.shell("pm", "list", "packages", PACKAGE, check_ok=False).split():
            open_map(dev, *PARADISE, 13)
    frames = out.pop("frames")
    out["seconds"] = round(time.time() - t0, 1)
    return {"ok": not errors, "png": frames.get("view-marker-longpress"), "frames": frames, **out, **({"error": "; ".join(errors)} if errors else {})}


def vm_route_mid(rt):
    """T510, pure (test_android_ui.py): a point on a planned route's line near its middle, from a POST /route answer: the
    turn instruction (each has `lat`, `lon` on the line and `alongM`) nearest half the route's `distanceM`, else None.
    The answer carries no line geometry, only the instructions' points."""
    r = (rt or {}).get("route") if isinstance(rt, dict) else None
    steps = [i for i in (r or {}).get("instructions") or [] if isinstance(i, dict) and i.get("lat") is not None and i.get("alongM") is not None]
    if not steps:
        return None
    half = float(r.get("distanceM") or max(i["alongM"] for i in steps)) / 2
    best = min(steps, key=lambda i: abs(float(i["alongM"]) - half))
    return (float(best["lat"]), float(best["lon"]))


def vm_uptime_s(text):
    """T510, pure: the seconds since boot from `/proc/uptime` (its first number), else None."""
    try:
        return float(str(text).split()[0])
    except (ValueError, IndexError):
        return None


def vm_stale_lag(uptime_s, stale_after_s, margin_s=30.0, want_ms=600000):
    """T510, pure (test_android_ui.py): (lagMs, seconds to wait first) for an injected fix older than the gap rule's
    `stale_after_s` by `margin_s`. A fix's elapsed-realtime stamp cannot be before the boot (a negative one reads as now), so
    the lag stays 5 s inside the uptime: ten minutes when the emulator has been up that long, else the least lag past the
    rule, after waiting until the uptime holds it. An unknown uptime waits the whole least lag."""
    least = (stale_after_s + margin_s) * 1000
    if uptime_s is None:
        return int(least), round(stale_after_s + margin_s + 5, 1)
    room = (uptime_s - 5) * 1000
    if room >= want_ms:
        return int(want_ms), 0.0
    if room >= least:
        return int(room), 0.0
    return int(least), round((least - room) / 1000 + 1, 1)


def vm_replay(at):
    """T510, pure: one synthetic aircraft (a made-up hex and call sign) at `at`, 11,000 ft up (above the ground at Paradise), as T311's replay file."""
    lat, lon = at
    ac = [{"hex": "c0ffd1", "type": "adsb_icao", "lat": lat, "lon": lon, "alt_baro": 11000, "alt_geom": 11000, "gs": 15,
           "track": 45.0, "baro_rate": 0, "seen_pos": 0.5, "seen": 0.4, "flight": "TST510  ", "category": "A1", "squawk": "1200"}]
    return json.dumps({"comment": "T510: a synthetic aircraft beside the current view's mark; made up.", "loopS": 0,
                       "frames": [{"t": 0, "ac": ac}]})
# end T510

# T502
# --- features: the route card names the trail's grade (T502, idea 2026-12-11) --------------------------------------------
# On the debug build, a hike on `rainier` from Reflection Lakes to a point on the Unicorn Peak climbing route (5.25 km by
# `devtool route`: 1.00 km of demanding alpine hiking (T5), 2.68 km poorly visible): with Trip details open (`POST
# /route/details?open=1`) and the card expanded, the line under the terrain line names the grade and the poorly visible
# metres (`GET /route` `tripDetails.grade`; frame `route-grade`), and a tap on it opens its sheet: the metres at each grade,
# what the flags mean, the stretches in route order and that it is no rating of safety (frame `route-grade-sheet`); a
# second tap closes it. Then the same ends by bike: the line names no grade, only the poorly visible metres (frame
# `route-grade-bike`); then Paradise to Panorama Point on foot (T1 only): no line. Always after: Trip details as it was,
# the card compact, the route cleared, the debug build stopped if it was not running.
RG_FROM = (46.7684, -121.7313)  # Reflection Lakes
RG_TO = (46.7500, -121.7065)  # on the Unicorn Peak climbing route
RG_GRADE = "demanding alpine hiking (T5)"
RG_HELP = "This shows the trail's mapped technical grade, not a rating of safety or conditions. Check the route yourself before you go."


def route_grade_faults(grade, mode):
    """T502: what is wrong with `GET /route` `tripDetails.grade` for the step's route: `hike` (the grade and the poorly
    visible metres), `bike` (the poorly visible metres, no grade anywhere) or `none` (no line)."""
    if mode == "none":
        return [] if not (grade or {}).get("line") else [f"a line on a route without one: {grade.get('line')!r}"]
    if not grade:
        return ["no tripDetails.grade"]
    line, totals, rows = grade.get("line") or "", grade.get("totals") or [], grade.get("rows") or []
    f = []
    if "poorly visible" not in line:
        f.append(f"the line {line!r} has no poorly visible metres")
    if not any(t.startswith("Poorly visible: ") and t.endswith("Path hard to see in places") for t in totals):
        f.append(f"no poorly visible total in {totals}")
    if grade.get("help") != RG_HELP:
        f.append(f"the help is {grade.get('help')!r}")
    if mode == "hike":
        if f" of {RG_GRADE}" not in line or not line[:1].isdigit():
            f.append(f"the line {line!r} does not name {RG_GRADE!r}")
        if not totals or not totals[0].startswith("D" + RG_GRADE[1:] + ": "):
            f.append(f"the first total is not the highest grade: {totals[:1]}")
        if len(rows) < 2 or RG_GRADE not in rows[-1]:
            f.append(f"the rows do not end on the {RG_GRADE} stretch: {rows}")
    else:
        shown = [line] + totals + rows
        if any("(T" in t or "hiking" in t for t in shown):
            f.append(f"a grade on a bike: {[t for t in shown if '(T' in t or 'hiking' in t]}")
        if not rows:
            f.append("no poorly visible stretch listed")
    return f


def _rg_grade(srv):
    _, j = srv.call("GET", "/route?wait=0", timeout=60)
    return ((j or {}).get("tripDetails") or {}).get("grade")


def _rg_into_card(dev, pattern, tries=8):
    """The node matching `pattern` once it lies wholly inside the card's scrolling lines ("Route details"), swiping those
    lines up or down to bring it there; None when it never does."""
    for _ in range(tries):
        nodes = dev.nodes()
        n = dev.find(pattern, nodes)
        box = dev.find(r"^Route details", nodes)
        if n and n["bounds"][3] > n["bounds"][1] and (box is None or (n["bounds"][1] >= box["bounds"][1] and n["bounds"][3] <= box["bounds"][3])):
            return n
        if box is None:
            return None
        x = (box["bounds"][0] + box["bounds"][2]) // 2
        y0, y1 = box["bounds"][1], box["bounds"][3]
        lo, hi = y0 + (y1 - y0) // 5, y1 - (y1 - y0) // 5
        above = n is not None and n["bounds"][1] < y0
        a, b = (lo, hi) if above else (hi, lo)  # a drag down shows what is above; up, what is below
        dev.shell("input", "swipe", str(x), str(a), str(x), str(b), "600")
        time.sleep(0.8)
    return None


def route_grade_step(dev, args):
    """T502: the route card's trail-grade line and its sheet on foot, the line without a grade on a bike, and no line on
    an easy walk (see the block's comment)."""
    t0 = time.time()
    pkg = debug.DEBUG_PACKAGE
    if pkg not in dev.shell("pm", "list", "packages", pkg, check_ok=False):
        return fail(f"the debug build ({pkg}) is not installed on {args.serial}: the step reads the card through debug routes")
    exe = debug.adb_path()
    was_running = debug.app_pid(exe, args.serial, pkg) is not None
    lat, lon = (RG_FROM[0] + RG_TO[0]) / 2, (RG_FROM[1] + RG_TO[1]) / 2
    dev.shell("am", "force-stop", pkg, check_ok=False)
    dev.shell("am", "start", "-W", "-a", "android.intent.action.VIEW", "-d", f"'dystopo://map?lat={lat}&lon={lon}&z=13'", "-n", debug.activity(pkg), timeout=60)
    time.sleep(3)
    port = args.port or _free_port()
    srv = DebugServer(port, args.serial)
    errors, out = [], {"from": RG_FROM, "to": RG_TO, "frames": {}}
    details_was = None
    try:
        srv.call("POST", "/route/clear")
        _, r0 = srv.call("GET", "/route?wait=0", timeout=60)
        details_was = ((r0 or {}).get("tripDetails") or {}).get("open")
        a, b = RG_FROM, RG_TO
        for mode in ("hike", "bike"):
            srv.call("POST", "/route/clear")
            code, r = srv.call("POST", f"/route?from={a[0]},{a[1]}&to={b[0]},{b[1]}&mode={mode}&wait=240000", timeout=300)
            rt = (r or {}).get("route") or {}
            g = rt.get("grades") or {}
            out[mode] = {"code": code, "distanceM": rt.get("distanceM"), "maxGrade": g.get("maxGrade"),
                         "metersByGrade": g.get("metersByGrade"), "poorlyVisibleM": g.get("poorlyVisibleM"), "error": (r or {}).get("error")}
            if code != 200:
                errors.append(f"the {mode}: POST /route {code} {str(r)[:200]}")
                continue
            srv.call("POST", "/route/details?open=1")
            srv.call("POST", "/route/card?expanded=1")
            grade = _rg_grade(srv)
            out[mode]["grade"] = grade
            errors += [f"{mode}: {x}" for x in route_grade_faults(grade, mode)]
            line = (grade or {}).get("line")
            if not line:
                continue
            n = _rg_into_card(dev, "^" + re.escape(line) + "$")
            time.sleep(1.0)
            if mode == "hike":
                out["frames"]["line"] = dev.screencap("route-grade")[0]
            else:
                out["frames"]["bike"] = dev.screencap("route-grade-bike")[0]
            if not n:
                errors.append(f"the {mode}'s card does not show {line!r}")
                continue
            if mode != "hike":
                continue
            dev.tap(n)
            time.sleep(1.0)
            opened = _rg_grade(srv) or {}
            out["hike"]["sheetOpen"] = opened.get("open")
            if not opened.get("open"):
                errors.append("a tap on the line did not open its sheet")
            last = (opened.get("rows") or [""])[-1]
            shown = _rg_into_card(dev, re.escape(RG_HELP[:40]))  # the sheet's end: the help under the stretches
            out["hike"]["sheetShown"] = bool(shown) and bool(dev.find(re.escape(last)))
            out["frames"]["sheet"] = dev.screencap("route-grade-sheet")[0]
            if not out["hike"]["sheetShown"]:
                errors.append(f"the open sheet does not show its last stretch {last!r} and its help")
            n = _rg_into_card(dev, "^" + re.escape(line) + "$")
            if n:
                dev.tap(n)
                time.sleep(1.0)
            out["hike"]["sheetClosed"] = not (_rg_grade(srv) or {}).get("open")
            if not out["hike"]["sheetClosed"]:
                errors.append("a second tap on the line did not close its sheet")
        srv.call("POST", "/route/clear")
        time.sleep(1)
        a, b = PARADISE, PANORAMA
        code, r = srv.call("POST", f"/route?from={a[0]},{a[1]}&to={b[0]},{b[1]}&mode=hike&wait=240000", timeout=300)
        g = ((r or {}).get("route") or {}).get("grades") or {}
        out["walk"] = {"code": code, "maxGrade": g.get("maxGrade")}
        if code != 200:
            errors.append(f"the walk: POST /route {code} {str(r)[:200]}")
        else:
            srv.call("POST", "/route/details?open=1")
            grade = _rg_grade(srv)
            out["walk"]["line"] = (grade or {}).get("line")
            errors += [f"walk: {x}" for x in route_grade_faults(grade, "none")]
    except Exception as e:  # reported like Run.step does, after the cleanup
        errors.append(f"{type(e).__name__}: {e}")
    finally:
        try:
            if details_was is not None:
                srv.call("POST", f"/route/details?open={1 if details_was else 0}")
            srv.call("POST", "/route/card?expanded=0")
            srv.call("POST", "/route/clear")
        except Exception as e:
            print(f"[ui] route-grade cleanup: {type(e).__name__}: {e}", file=sys.stderr)
        if not was_running:
            dev.shell("am", "force-stop", pkg, check_ok=False)
        if not args.port:
            dev.adb("forward", "--remove", f"tcp:{port}", check_ok=False)
        if f"package:{PACKAGE}" in dev.shell("pm", "list", "packages", PACKAGE, check_ok=False).split():
            open_map(dev, *PARADISE, 13)
    png = out["frames"].get("line")
    return {"ok": not errors, **out, **({"png": png} if png else {}), "seconds": round(time.time() - t0, 1), **({"error": "; ".join(errors)} if errors else {})}
# end T502


# T516
# --- features: the drive navigation card's time follows the plan (the idea of 2026-12-15) ------------------------------------
# On the debug build and the rainier pack: T479's Paradise to Sunrise drive planned (`POST /route`), its card time read
# (`GET /route` `route.timeS` and `time`), a fix at Paradise, `POST /nav/start?route=current`, then `GET /nav`: the card's
# `ui.endTime` within a minute of the route card's time and `path.plannedTimeS` equal to `routePlanTimeS` (before T516 the card
# ran at a flat 45 km/h, `flatModelS` in the report). Frame `nav-drive-time` (the nav card). Always after: navigation stopped,
# the route cleared, the device's location given back.
NDT_TOLERANCE_S = 60  # the card shows minutes; the plan's own time to within one
NDT_FLAT_KMH = 45.0  # CostModel.DRIVE_SUMMARY_KMH: what the card read for a drive before T516
# The fix round (the verify of 2026-12-16): the part's build (PACKAGE) can lose its process in the background while the
# debug build plans and navigates the 82 km drive; the cleanup's `open_map` then restarts it, and `am start -W` may answer
# before the new process carries its name ("brought to the front"), so `alive` read no pid over a map on screen (the
# task's snapshot). The step waits for the pid after `open_map`, a cold `open_map` once if none comes, and reports it.
NDT_BACK_S = 30  # each wait for the part's build to be running again


def hm_seconds(text):
    """T516, pure (test_android_ui.py): "1:37" (RouteSummary.hm) as seconds, or None."""
    m = re.match(r"^\s*(\d+):(\d\d)\s*$", text or "")
    return (int(m.group(1)) * 60 + int(m.group(2))) * 60 if m else None


def nav_drive_time_faults(route, nav):
    """T516, pure (test_android_ui.py): the faults of a drive's navigation against its route card: [route] is `GET /route`'s
    `route`, [nav] `GET /nav`. A list."""
    route, nav = route or {}, nav or {}
    faults = []
    plan = route.get("timeS")
    if not nav.get("active"):
        return ["navigation is not active"]
    if ((nav.get("options") or {}).get("mode")) != "drive":
        faults.append(f"navigation's mode is {(nav.get('options') or {}).get('mode')!r}, not drive")
    card = hm_seconds((nav.get("ui") or {}).get("endTime"))
    if plan is None or card is None or abs(card - plan) > NDT_TOLERANCE_S:
        faults.append(f"the nav card's End time {(nav.get('ui') or {}).get('endTime')!r} is not the route card's {route.get('time')!r} ({plan} s) within {NDT_TOLERANCE_S} s")
    planned, rpt = (nav.get("path") or {}).get("plannedTimeS"), nav.get("routePlanTimeS")
    if planned is None or rpt is None or abs(planned - rpt) > 1:
        faults.append(f"path.plannedTimeS {planned} is not routePlanTimeS {rpt}")
    return faults


def nav_drive_time_step(dev, args):
    """T516: a drive's navigation card at the start reads the route card's time (see the block's comment)."""
    t0 = time.time()
    pkg = debug.DEBUG_PACKAGE
    if pkg not in dev.shell("pm", "list", "packages", pkg, check_ok=False):
        return fail(f"the debug build ({pkg}) is not installed on {args.serial}: the step reads navigation through debug routes")
    exe = debug.adb_path()
    was_running = debug.app_pid(exe, args.serial, pkg) is not None
    lat, lon = PARADISE
    dev.shell("am", "force-stop", pkg, check_ok=False)
    dev.shell("am", "start", "-W", "-a", "android.intent.action.VIEW", "-d", f"'dystopo://map?lat={lat}&lon={lon}&z=12'", "-n", debug.activity(pkg), timeout=60)
    time.sleep(3)
    port = args.port or _free_port()
    srv = DebugServer(port, args.serial)
    errors, out = [], {}
    try:
        srv.call("POST", "/nav/stop", timeout=60)
        srv.call("POST", "/route/clear")
        if not _paradise_pack(srv):
            return fail("no pack on the debug build holds Paradise (the rainier pack)")
        _name, a, b, mode = RS_DRIVE
        code, r = srv.call("POST", f"/route?from={a[0]},{a[1]}&to={b[0]},{b[1]}&mode={mode}&wait=240000", timeout=300)
        if code != 200:
            return fail(f"POST /route {code} {str(r)[:200]}")
        _, g = srv.call("GET", "/route?wait=0", timeout=60)
        route = (g or {}).get("route") or {}
        dist = route.get("distanceM")
        out["route"] = {"timeS": route.get("timeS"), "time": route.get("time"), "distanceM": dist,
                        "flatModelS": round(dist / (NDT_FLAT_KMH / 3.6)) if dist else None}
        # The fixes on the line's start (the router's snap; Paradise itself is about 60 m off the road, "Leaving the route").
        start = route.get("start") or {}
        fx = (start.get("lat") or a[0], start.get("lon") or a[1])
        for _ in range(3):  # a fix at the start, so navigation starts there (navStartM) and the card has a state
            srv.call("POST", f"/location?lat={fx[0]:.6f}&lon={fx[1]:.6f}&speed=0&accuracy=5&alt=1650")
            time.sleep(1.0)
        code, _s = srv.call("POST", "/nav/start?route=current", timeout=60)
        if code != 200:
            return fail(f"POST /nav/start?route=current {code} {str(_s)[:200]}", **out)
        for _ in range(2):
            srv.call("POST", f"/location?lat={fx[0]:.6f}&lon={fx[1]:.6f}&speed=0&accuracy=5&alt=1650")
            time.sleep(1.0)
        time.sleep(1.5)
        _, nav = srv.call("GET", "/nav", timeout=60)
        nav = nav or {}
        ui_ = nav.get("ui") or {}
        out["nav"] = {"endTime": ui_.get("endTime"), "endDistance": ui_.get("endDistance"),
                      "plannedTimeS": (nav.get("path") or {}).get("plannedTimeS"), "routePlanTimeS": nav.get("routePlanTimeS"),
                      "etaVsPlan": nav.get("etaVsPlan"), "mode": (nav.get("options") or {}).get("mode")}
        errors += nav_drive_time_faults(route, nav)
        out["png"] = dev.screencap("nav-drive-time")[0]
        texts = dev.texts(dev.nodes())
        out["cardShowsEndTime"] = any(ui_.get("endTime") and ui_.get("endTime") in t for t in texts)
        if not out["cardShowsEndTime"]:
            errors.append(f"the nav card on screen does not show {ui_.get('endTime')!r} (texts: {texts[:30]})")
    except Exception as e:  # reported like Run.step does, after the cleanup
        errors.append(f"{type(e).__name__}: {e}")
    finally:
        try:
            srv.call("POST", "/nav/stop", timeout=60)
            srv.call("POST", "/route/clear")
            srv.call("POST", "/location?device=1")
        except Exception as e:
            print(f"[ui] nav-drive-time cleanup: {type(e).__name__}: {e}", file=sys.stderr)
        part_pid_before = app_pid(dev)  # the part's build (the release one in features) before the cleanup
        if not was_running:
            dev.shell("am", "force-stop", pkg, check_ok=False)
        if not args.port:
            dev.adb("forward", "--remove", f"tcp:{port}", check_ok=False)
        if f"package:{PACKAGE}" in dev.shell("pm", "list", "packages", PACKAGE, check_ok=False).split():
            out["partBack"] = ndt_part_back(dev, part_pid_before)
            if not out["partBack"]["pid"]:
                errors.append(f"{PACKAGE} is not running after the cleanup's open_map and a cold one ({out['partBack']})")
    out["seconds"] = round(time.time() - t0, 1)
    return {"ok": not errors, **out, **({"error": "; ".join(errors)} if errors else {})}


def ndt_part_back(dev, pid_before, wait_s=None, opener=None, pid_of=None, clock=None, sleep=None):
    """T516's fix round: the part's build in front at Paradise and its process up before the step hands on: `open_map`,
    then `pidof` polled for up to [wait_s] (NDT_BACK_S); none, a cold `open_map` and the poll again. Returns {pidBefore
    (its pid before the cleanup, None when it had lost its process), pid, waitS, cold}. `opener`, `pid_of`, `clock` and
    `sleep` are the tests'."""
    wait_s = NDT_BACK_S if wait_s is None else wait_s
    opener = opener or (lambda cold: open_map(dev, *PARADISE, 13, cold=cold))
    pid_of, clock, sleep = pid_of or (lambda: app_pid(dev)), clock or time.time, sleep or time.sleep
    t0 = clock()
    for cold in (False, True):
        opener(cold)
        deadline = clock() + wait_s
        while True:
            pid = pid_of()
            if pid or clock() >= deadline:
                break
            sleep(0.5)
        if pid:
            break
    return {"pidBefore": pid_before, "pid": pid, "waitS": round(clock() - t0, 1), "cold": cold}
# end T516


# T518
# --- features: in landscape the navigation card keeps to the start side (the idea of 2026-12-15) --------------------------
# On the debug build and the rainier pack: T479's Paradise to Sunrise drive (RS_DRIVE) planned and its line read (`GET
# /route/gpx`); the phone on its side (`user_rotation` 1, as flights-card-landscape does) and the chips' places read with no
# card (`GET /layout`, at font scale 1.0 and 2.0); navigation started at the line's start. At 1.0 and 2.0: `GET /nav`
# `layout.navCard.side` `start`, its width within NavCardSide's bounds, `tracksClearOfNavCard`, the Tracks and Routes chips
# at their no-card place, `GET /scalebar` `clearOfNavCard`; at 1.0 ten fixes along the line, one a second: `GET /camera`
# `orientation.following` still on and the fix on screen (`orientation.card.fixPx`) right of the card's right edge
# (`layout.navCardPx`). Frames `nav-landscape` and `nav-landscape-font2`, `nav-landscape-offroute` (the fix moved off the
# line until the banner shows), `nav-landscape-portrait` (the rotation put back: side `top`, no camera padding) and
# `nav-landscape-free` (navigation stopped, a track recording: the free-tracking card, `GET /nav/turnaround`, at the start
# side again). Always after: the rotation and the font scale as before, navigation stopped, the recording stopped and its
# track deleted, the route cleared, the device's location given back, the part's build in front again (T516's wait).
NL_SHARE_MIN, NL_SHARE_MAX, NL_MIN_DP = 0.35, 0.45, 280.0  # app/nav/NavCardSide.kt: SHARE, MAX_SHARE, MIN_DP
NL_FIXES = 10  # the fixes along the line the camera must follow
NL_ZOOM = 14  # the camera's zoom as navigation starts: the road and the line ahead legible in the frames
NL_STEP_M = 60.0  # their spacing
NL_OFF_DLAT = 0.0025  # the off-route fix: about 280 m north of the last one on the line (OFF ROUTE past 50 m for 10 s)
NL_OFF_S = 30  # how long the step waits for the banner
NL_CHIP_SLACK_PX = 3  # the chips' tops against their no-card place
NL_CHIPS = ("waypointAndTracks", "routesChip")  # GET /layout names of the Tracks and Routes columns


def gpx_points(text):
    """T518, pure (test_android_ui.py): the (lat, lon) of every trkpt or rtept in a GPX text, in order."""
    return [(float(a), float(b)) for a, b in re.findall(r'<(?:trkpt|rtept)\s+lat="([-0-9.]+)"\s+lon="([-0-9.]+)"', text or "")]


def _metres(a, b):
    dy = (b[0] - a[0]) * 111320.0
    dx = (b[1] - a[1]) * 111320.0 * math.cos(math.radians((a[0] + b[0]) / 2))
    return math.hypot(dx, dy)


def along_line(points, every_m, n, skip_m=0.0):
    """T518, pure (test_android_ui.py): [n] points on the line [points], [every_m] metres apart, from [skip_m] along it
    (interpolated between the line's own points); fewer when the line ends first."""
    out, want, run = [], skip_m, 0.0
    for a, b in zip(points, points[1:]):
        seg = _metres(a, b)
        while seg > 0 and run + seg >= want and len(out) < n:
            t = (want - run) / seg
            out.append((a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t))
            want += every_m
        run += seg
        if len(out) >= n:
            break
    return out


def layout_tops(layout, names=NL_CHIPS):
    """T518, pure: the top (px) of each named element `GET /layout` lists, None while it is hidden."""
    els = {e.get("name"): e for e in (layout or {}).get("elements") or []}
    return {n: ((els.get(n) or {}).get("rectPx") or [None, None])[1] for n in names}


def nav_landscape_faults(nav, layout, scalebar, before_tops, side="start"):
    """T518, pure (test_android_ui.py): the faults of the navigation card's place: [nav] `GET /nav`, [layout] `GET /layout`,
    [scalebar] `GET /scalebar`, [before_tops] the chips' tops with no card (layout_tops), [side] the side expected. A list."""
    nav, layout, scalebar = nav or {}, layout or {}, scalebar or {}
    lay = nav.get("layout") or {}
    card = lay.get("navCard") or {}
    faults = []
    if not nav.get("active"):
        return ["navigation is not active"]
    if card.get("side") != side:
        faults.append(f"layout.navCard.side is {card.get('side')!r}, not {side!r}")
    if side != "start":
        return faults
    w = (layout.get("window") or {}).get("widthDp") or 0
    width = card.get("widthDp") or 0
    lo, hi = min(NL_MIN_DP, w * NL_SHARE_MAX), w * NL_SHARE_MAX
    if not w or not (lo - 0.5 <= width <= hi + 0.5) or width < w * NL_SHARE_MIN - 0.5:
        faults.append(f"the card's width {width} dp is not within {NL_SHARE_MIN:.0%} to {NL_SHARE_MAX:.0%} of {w} dp (at least {NL_MIN_DP:.0f})")
    if lay.get("tracksClearOfNavCard") is not True:
        faults.append(f"layout.tracksClearOfNavCard is {lay.get('tracksClearOfNavCard')!r}")
    now = layout_tops(layout)
    for name, top in (before_tops or {}).items():
        if top is not None and (now.get(name) is None or abs(now[name] - top) > NL_CHIP_SLACK_PX):
            faults.append(f"{name} top {now.get(name)} px is not its no-card place {top} px")
    if not scalebar.get("shown"):  # beside the card (OverlayLayout's start-side line), not hidden under it
        faults.append(f"the scale bar is hidden ({scalebar.get('hiddenBecause')!r}) beside a start-side card")
    elif scalebar.get("clearOfNavCard") is not True:
        faults.append(f"the scale bar's clearOfNavCard is {scalebar.get('clearOfNavCard')!r}")
    return faults


def nav_landscape_camera_faults(cam, nav):
    """T518, pure (test_android_ui.py): [cam] `GET /camera` after the fixes, [nav] `GET /nav`: following still on and the
    fix on screen right of the card's right edge. A list."""
    o = (cam or {}).get("orientation") or {}
    card_px = ((nav or {}).get("layout") or {}).get("navCardPx")
    fix_px = (o.get("card") or {}).get("fixPx")
    faults = []
    if o.get("following") is not True:
        faults.append(f"following stopped: {o.get('lastFollowEnd')}")
    if not card_px or not fix_px or fix_px[0] <= card_px[2]:
        faults.append(f"the fix on screen {fix_px} is not right of the card {card_px}")
    return faults


def _nl_rotate(dev, rotation):
    dev.shell("settings", "put", "system", "accelerometer_rotation", "0")
    dev.shell("settings", "put", "system", "user_rotation", str(rotation))
    time.sleep(4)


def _nl_font(dev, scale):
    dev.shell("settings", "put", "system", "font_scale", str(scale))
    time.sleep(3)


def _nl_gpx(srv):
    """The planned route's GPX text (`GET /route/gpx`; DebugServer.call reads JSON only)."""
    req = urllib.request.Request(srv.base + "/route/gpx", headers={"X-Dystopo-Token": srv.token})
    with urllib.request.urlopen(req, timeout=60) as r:
        return r.read().decode("utf-8")


def _nl_fix(srv, at, speed=0):
    srv.call("POST", f"/location?lat={at[0]:.6f}&lon={at[1]:.6f}&speed={speed}&accuracy=5&alt=1650")


def nav_landscape_step(dev, args):
    """T518: the navigation card at the start side in landscape (see the block's comment)."""
    t0 = time.time()
    pkg = debug.DEBUG_PACKAGE
    if pkg not in dev.shell("pm", "list", "packages", pkg, check_ok=False):
        return fail(f"the debug build ({pkg}) is not installed on {args.serial}: the step reads navigation through debug routes")
    exe = debug.adb_path()
    was_running = debug.app_pid(exe, args.serial, pkg) is not None
    before = {k: dev.shell("settings", "get", "system", k, check_ok=False).strip()
              for k in ("user_rotation", "accelerometer_rotation", "font_scale")}
    lat, lon = PARADISE
    dev.shell("am", "force-stop", pkg, check_ok=False)
    dev.shell("am", "start", "-W", "-a", "android.intent.action.VIEW", "-d", f"'dystopo://map?lat={lat}&lon={lon}&z=12'", "-n", debug.activity(pkg), timeout=60)
    time.sleep(3)
    port = args.port or _free_port()
    srv = DebugServer(port, args.serial)
    errors, out, recorded = [], {"frames": {}, "checks": {}}, None

    def check(name, faults, **seen):
        out["checks"][name] = {"faults": faults, **seen}
        errors.extend(f"{name}: {f}" for f in faults)

    def shot(name):
        time.sleep(1.0)
        out["frames"][name] = dev.screencap(name)[0]

    def card_read(name, before_tops, side="start"):
        _, nav = srv.call("GET", "/nav", timeout=60)
        _, lay = srv.call("GET", "/layout", timeout=60)
        _, sb = srv.call("GET", "/scalebar", timeout=60)
        lay_nav = (nav or {}).get("layout") or {}
        card = lay_nav.get("navCard") or {}
        check(name, nav_landscape_faults(nav, lay, sb, before_tops, side),
              side=card.get("side"), widthDp=card.get("widthDp"), share=card.get("share"), bandDp=card.get("bandDp"),
              windowDp=[(lay or {}).get("window", {}).get("widthDp"), (lay or {}).get("window", {}).get("heightDp")],
              navCardPx=lay_nav.get("navCardPx"), tracksClearOfNavCard=lay_nav.get("tracksClearOfNavCard"),
              chipTops=layout_tops(lay), chipTopsNoCard=before_tops, scaleBarClearOfNavCard=(sb or {}).get("clearOfNavCard"),
              mode=(nav or {}).get("ui", {}).get("offRoute"))
        return nav or {}

    try:
        srv.call("POST", "/nav/stop", timeout=60)
        srv.call("POST", "/route/clear")
        if not _paradise_pack(srv):
            return fail("no pack on the debug build holds Paradise (the rainier pack)")
        _name, a, b, mode = RS_DRIVE
        code, r = srv.call("POST", f"/route?from={a[0]},{a[1]}&to={b[0]},{b[1]}&mode={mode}&wait=240000", timeout=300)
        if code != 200:
            return fail(f"POST /route {code} {str(r)[:200]}")
        line = gpx_points(_nl_gpx(srv))
        out["linePoints"] = len(line)
        if len(line) < 2:
            return fail(f"GET /route/gpx gave {len(line)} points")
        fixes = along_line(line, NL_STEP_M, NL_FIXES + 1, skip_m=20.0)
        _nl_rotate(dev, 1)
        no_card = {}
        for scale in (1.0, 2.0):
            _nl_font(dev, scale)
            no_card[scale] = layout_tops(srv.call("GET", "/layout", timeout=60)[1])
        _nl_font(dev, 1.0)
        out["chipTopsNoCard"] = {str(k): v for k, v in no_card.items()}
        for _ in range(3):  # a fix at the start, so navigation starts there and the card has a state
            _nl_fix(srv, fixes[0])
            time.sleep(1.0)
        srv.call("POST", f"/camera?lat={fixes[0][0]}&lon={fixes[0][1]}&zoom={NL_ZOOM}&bearing=0")  # close enough to see the road
        code, _s = srv.call("POST", "/nav/start?route=current", timeout=60)
        if code != 200:
            return fail(f"POST /nav/start?route=current {code} {str(_s)[:200]}", **out)
        time.sleep(2.0)
        # 1.0: the place, then ten fixes along the line, one a second, and the camera after them.
        card_read("landscape-1.0", no_card[1.0])
        for at in fixes[1:]:
            _nl_fix(srv, at, speed=12)
            time.sleep(1.0)
        time.sleep(1.5)
        _, cam = srv.call("GET", "/camera", timeout=60)
        _, nav = srv.call("GET", "/nav", timeout=60)
        o = (cam or {}).get("orientation") or {}
        check("camera", nav_landscape_camera_faults(cam, nav), following=o.get("following"), card=o.get("card"),
              navCardPx=((nav or {}).get("layout") or {}).get("navCardPx"), followMoves=o.get("followMoves"),
              fixOffsetPx=(cam or {}).get("fixOffsetPx"), lastFollowEnd=o.get("lastFollowEnd"))
        shot("nav-landscape")
        # 2.0: the same place, the card wider.
        _nl_font(dev, 2.0)
        card_read("landscape-2.0", no_card[2.0])
        shot("nav-landscape-font2")
        _nl_font(dev, 1.0)
        # Off the line until the banner shows.
        last = fixes[-1]
        off = (last[0] + NL_OFF_DLAT, last[1])
        deadline, banner = time.time() + NL_OFF_S, None
        while time.time() < deadline:
            _nl_fix(srv, off)
            time.sleep(1.0)
            u = (srv.call("GET", "/nav", timeout=60)[1] or {}).get("ui") or {}
            if u.get("offRoute"):
                banner = u
                break
        out["offRoute"] = {"shown": bool(banner), "rejoin": (banner or {}).get("rejoin")}
        if not banner:
            errors.append(f"no OFF ROUTE banner within {NL_OFF_S} s of the fix {off}")
        time.sleep(1.0)
        nav = card_read("offroute-1.0", no_card[1.0])
        shot("nav-landscape-offroute")
        # Upright again: across the top, no camera padding.
        _nl_rotate(dev, before["user_rotation"] if before["user_rotation"] not in ("", "null") else "0")
        _nl_fix(srv, off)
        time.sleep(1.5)
        card_read("portrait", None, side="top")
        inset = (((srv.call("GET", "/camera", timeout=60)[1] or {}).get("orientation") or {}).get("card") or {}).get("insetPx")
        out["checks"]["portrait"]["cameraInsetPx"] = inset
        if inset != 0:
            errors.append(f"portrait: the camera's card padding is {inset} px, not 0")
        shot("nav-landscape-portrait")
        # The free-tracking card on its side: navigation stopped, a track recording.
        srv.call("POST", "/nav/stop", timeout=60)
        srv.call("POST", "/route/clear")  # no route card under the free card
        _nl_rotate(dev, 1)
        _nl_fix(srv, fixes[0])
        _, rec = srv.call("POST", "/tracks/record?activity=foot", timeout=60)
        recorded = ((rec or {}).get("started") or (rec or {}).get("recording") or {}).get("id") or (rec or {}).get("id")
        srv.call("POST", "/tracks/wayback?on=1", timeout=60)  # T252: the card is off until turned on for the recording
        free, deadline = None, time.time() + 20
        for at in fixes[:6]:
            _nl_fix(srv, at, speed=1.5)
            time.sleep(1.0)
        while time.time() < deadline:
            _, ta = srv.call("GET", "/nav/turnaround", timeout=60)
            if (ta or {}).get("active") and ((ta.get("layout") or {}).get("cardPx")):
                free = ta
                break
            time.sleep(1.0)
        _, lay = srv.call("GET", "/layout", timeout=60)
        o = ((srv.call("GET", "/camera", timeout=60)[1] or {}).get("orientation") or {})
        cpx = ((free or {}).get("layout") or {}).get("cardPx")
        w = ((lay or {}).get("window") or {}).get("widthPx") or 0
        f_faults = []
        if not cpx:
            f_faults.append("no free-tracking card (GET /nav/turnaround layout.cardPx) within 20 s of recording")
        elif not w or cpx[2] > w * NL_SHARE_MAX + 40 or cpx[0] > w * 0.1:
            f_faults.append(f"the free-tracking card {cpx} is not at the start side of a {w} px window")
        check("free", f_faults, cardPx=cpx, windowPx=w, cameraInsetPx=(o.get("card") or {}).get("insetPx"))
        shot("nav-landscape-free")
    except Exception as e:  # reported like Run.step does, after the cleanup
        errors.append(f"{type(e).__name__}: {e}")
    finally:
        try:
            for k in ("user_rotation", "accelerometer_rotation", "font_scale"):
                v = before.get(k)
                if v in ("", "null", None):
                    if k == "font_scale":
                        dev.shell("settings", "delete", "system", k, check_ok=False)
                    elif k == "user_rotation":
                        dev.shell("settings", "put", "system", k, "0", check_ok=False)
                else:
                    dev.shell("settings", "put", "system", k, v, check_ok=False)
            srv.call("POST", "/nav/stop", timeout=60)
            code, j = srv.call("POST", "/tracks/stop", timeout=60)
            tid = recorded or ((j or {}).get("track") or {}).get("id")
            if tid:
                srv.call("DELETE", f"/tracks/{tid}", timeout=60)
            srv.call("POST", "/route/clear")
            srv.call("POST", "/location?device=1")
        except Exception as e:
            print(f"[ui] nav-landscape cleanup: {type(e).__name__}: {e}", file=sys.stderr)
        part_pid_before = app_pid(dev)
        if not was_running:
            dev.shell("am", "force-stop", pkg, check_ok=False)
        if not args.port:
            dev.adb("forward", "--remove", f"tcp:{port}", check_ok=False)
        if f"package:{PACKAGE}" in dev.shell("pm", "list", "packages", PACKAGE, check_ok=False).split():
            out["partBack"] = ndt_part_back(dev, part_pid_before)
            if not out["partBack"]["pid"]:
                errors.append(f"{PACKAGE} is not running after the cleanup's open_map and a cold one ({out['partBack']})")
    out["seconds"] = round(time.time() - t0, 1)
    png = out["frames"].get("nav-landscape")
    return {"ok": not errors, **out, **({"png": png} if png else {}), **({"error": "; ".join(errors)} if errors else {})}
# end T518


# T519
# --- features: Reroute from here on the off-route banner (ADR 0040's frozen-route branch, its Amendment 2026-12-15) ----------
# On the debug build and the rainier pack: T479's Paradise to Sunrise drive (RS_DRIVE) planned, navigation started at the
# line's start, then the fix moved onto the road at Longmire (DRIVES' rainier end, 46.7500,-121.8120) once a second until the
# banner reads OFF ROUTE with Reroute from here (frame `nav-reroute-banner`). The button tapped: `GET /nav` `replanning` polled
# true then false (frame `nav-reroute-replanning`, best effort: the plan may end first), then `reroutes` 1, `replan.outcome`
# `rerouted`, the new `routePlanTimeS` and the card's End against the old, `replanMs`, back on route, and the route card's
# route (`GET /route`) and the kept routes (`GET /routes`) as before (frame `nav-reroute-new`: the new line from the fix).
# The failure: the fix on the summit, far from any road, until off route, the button tapped: `replan.outcome` `failed`, the
# banner's notice, the line as it was (frame `nav-reroute-failed`); `POST /nav/replan?wait=` there the same. On its side at
# font scale 2.0: the banner with its three actions on the start-side card (frame `nav-reroute-landscape-font2`). Then a hike
# (RS_WALK_RAINIER, Paradise to Panorama Point) off route 200 m west of Paradise and `POST /nav/replan?wait=`: its
# `replanMs` (ADR 0040's prediction: a hike replan inside one pack under 2 s). Always after: the rotation and the font scale as
# before, navigation stopped, the route cleared, the device's location given back, the part's build in front (T516's wait).
NR_LONGMIRE = (46.7500, -121.8120)  # DRIVES["rainier"]["to"]: on the road, about 7 km off the Paradise to Sunrise line
NR_SUMMIT = (46.8529, -121.7603)  # Columbia Crest: kilometres from any road
NR_HIKE_OFF = (46.7864, -121.7392)  # about 200 m west of Paradise, off the hike's line
NR_OFF_S = 40  # how long the step waits for OFF ROUTE (10 s of fix time on the line's rule)
NR_REPLAN_S = 300  # how long it waits for a replan to end
NR_ACTIONS = ("Reroute from here", "Quiet until back")  # with "Snooze N min" the banner's three actions
NR_NOTICES = ("No map data here to replan from", "No trail near you to replan from", "No road near you to replan from")  # nav/Reroute


def nav_reroute_faults(before, after, card_before, card_after, kept_before, kept_after):
    """T519, pure (test_android_ui.py): the faults of a reroute: [before] and [after] are `GET /nav` before the tap and after
    the replan, [card_*] `GET /route` `route` (the route card's), [kept_*] the kept routes' count (`GET /routes`). A list."""
    before, after = before or {}, after or {}
    faults = []
    if not after.get("active"):
        return ["navigation is not active after the replan"]
    if after.get("reroutes") != (before.get("reroutes") or 0) + 1:
        faults.append(f"reroutes {after.get('reroutes')}, not {(before.get('reroutes') or 0) + 1}")
    rp = after.get("replan") or {}
    if rp.get("outcome") != "rerouted":
        faults.append(f"replan.outcome {rp.get('outcome')!r} ({rp.get('notice')!r}), not 'rerouted'")
    if not isinstance(after.get("replanMs"), (int, float)):
        faults.append(f"replanMs {after.get('replanMs')!r}")
    if after.get("replanning"):
        faults.append("still replanning")
    old_t, new_t = before.get("routePlanTimeS"), after.get("routePlanTimeS")
    if old_t is None or new_t is None or old_t == new_t:
        faults.append(f"routePlanTimeS {old_t} -> {new_t}: not the new plan's")
    old_end, new_end = (before.get("ui") or {}).get("endTime"), (after.get("ui") or {}).get("endTime")
    if not new_end or old_end == new_end:
        faults.append(f"the card's End {old_end!r} -> {new_end!r}: unchanged")
    if (after.get("ui") or {}).get("offRoute"):
        faults.append("still off route on the new line")
    if (card_before or {}).get("timeS") != (card_after or {}).get("timeS") or (card_before or {}).get("distanceM") != (card_after or {}).get("distanceM"):
        faults.append(f"the route card's route changed: {card_before} -> {card_after}")
    if kept_before != kept_after:
        faults.append(f"the kept routes went from {kept_before} to {kept_after}")
    return faults


def nav_reroute_failure_faults(before, after):
    """T519, pure (test_android_ui.py): a failed replan keeps the old line and the hint with one notice. [before] and [after]
    are `GET /nav` before the tap and after the replan ended. A list."""
    before, after = before or {}, after or {}
    faults = []
    rp = after.get("replan") or {}
    if rp.get("outcome") != "failed":
        faults.append(f"replan.outcome {rp.get('outcome')!r}, not 'failed'")
    u = after.get("ui") or {}
    if u.get("replanNotice") not in NR_NOTICES:
        faults.append(f"the banner's notice {u.get('replanNotice')!r} is not one of {NR_NOTICES}")
    if not u.get("rejoin"):
        faults.append("the rejoin hint is gone")
    if after.get("reroutes") != before.get("reroutes"):
        faults.append(f"reroutes {before.get('reroutes')} -> {after.get('reroutes')} on a failure")
    if (after.get("path") or {}).get("totalM") != (before.get("path") or {}).get("totalM"):
        faults.append(f"the line changed on a failure: {(before.get('path') or {}).get('totalM')} -> {(after.get('path') or {}).get('totalM')} m")
    return faults


def nav_reroute_step(dev, args):
    """T519: Reroute from here (see the block's comment)."""
    t0 = time.time()
    pkg = debug.DEBUG_PACKAGE
    if pkg not in dev.shell("pm", "list", "packages", pkg, check_ok=False):
        return fail(f"the debug build ({pkg}) is not installed on {args.serial}: the step reads navigation through debug routes")
    exe = debug.adb_path()
    was_running = debug.app_pid(exe, args.serial, pkg) is not None
    before_settings = {k: dev.shell("settings", "get", "system", k, check_ok=False).strip()
                       for k in ("user_rotation", "accelerometer_rotation", "font_scale")}
    lat, lon = PARADISE
    dev.shell("am", "force-stop", pkg, check_ok=False)
    dev.shell("am", "start", "-W", "-a", "android.intent.action.VIEW", "-d", f"'dystopo://map?lat={lat}&lon={lon}&z=12'", "-n", debug.activity(pkg), timeout=60)
    time.sleep(3)
    port = args.port or _free_port()
    srv = DebugServer(port, args.serial)
    errors, out = [], {"frames": {}, "checks": {}}

    def check(name, faults, **seen):
        out["checks"][name] = {"faults": faults, **seen}
        errors.extend(f"{name}: {f}" for f in faults)

    def shot(name):
        time.sleep(1.0)
        out["frames"][name] = dev.screencap(name)[0]

    def nav():
        return srv.call("GET", "/nav", timeout=60)[1] or {}

    def off_until_banner(at):
        deadline = time.time() + NR_OFF_S
        while time.time() < deadline:
            _nl_fix(srv, at, speed=10)
            time.sleep(1.0)
            u = nav().get("ui") or {}
            if u.get("offRoute"):
                return u
        return None

    def tap_reroute():
        n, nodes = dev.wait_for("^Reroute from here$", 10)
        if not n:
            raise RuntimeError(f"no Reroute from here on screen (texts: {dev.texts(nodes)[:30]})")
        x0, y0, x1, y1 = n["bounds"]  # no settle after the tap: the poll watches "Replanning..." from the start
        dev.shell("input", "tap", str((x0 + x1) // 2), str((y0 + y1) // 2))

    def poll_replan(prev, frame=None):
        """Until the replan the tap started has ended: [prev] is `GET /nav` `replan` before the tap (a new one has its own
        startedAtMs)."""
        seen, shot_taken, t_tap = False, False, time.time()
        prev_at = (prev or {}).get("startedAtMs")
        deadline = t_tap + NR_REPLAN_S
        while time.time() < deadline:
            j = nav()
            if j.get("replanning"):
                seen = True
                if frame and not shot_taken:
                    out["frames"][frame] = dev.screencap(frame)[0]
                    shot_taken = True
            elif seen or ((j.get("replan") or {}).get("startedAtMs") != prev_at and (j.get("replan") or {}).get("outcome") not in (None, "running")):
                return {"sawReplanning": seen, "waitS": round(time.time() - t_tap, 1)}
            time.sleep(0.2)
        raise RuntimeError(f"the replan did not end within {NR_REPLAN_S} s")

    def kept():
        return len((srv.call("GET", "/routes", timeout=60)[1] or {}).get("routes") or [])

    def card_route():
        r = (srv.call("GET", "/route?wait=0", timeout=60)[1] or {}).get("route") or {}
        return {"timeS": r.get("timeS"), "distanceM": r.get("distanceM")}

    def brief(j):
        u = j.get("ui") or {}
        return {"reroutes": j.get("reroutes"), "replanning": j.get("replanning"), "replanMs": j.get("replanMs"),
                "routePlanTimeS": j.get("routePlanTimeS"), "basePlanTimeS": j.get("basePlanTimeS"), "totalM": (j.get("path") or {}).get("totalM"),
                "endTime": u.get("endTime"), "endDistance": u.get("endDistance"), "offRoute": u.get("offRoute"), "reroute": u.get("reroute"),
                "replanNotice": u.get("replanNotice"), "rejoin": u.get("rejoin"), "replan": j.get("replan"), "etaVsPlan": j.get("etaVsPlan")}

    try:
        srv.call("POST", "/nav/stop", timeout=60)
        srv.call("POST", "/route/clear")
        if not _paradise_pack(srv):
            return fail("no pack on the debug build holds Paradise (the rainier pack)")
        kept_before = kept()
        _name, a, b, mode = RS_DRIVE
        code, r = srv.call("POST", f"/route?from={a[0]},{a[1]}&to={b[0]},{b[1]}&mode={mode}&wait=240000", timeout=300)
        if code != 200:
            return fail(f"POST /route {code} {str(r)[:200]}")
        card_before = card_route()
        line = gpx_points(_nl_gpx(srv))
        fixes = along_line(line, NL_STEP_M, 4, skip_m=20.0)
        if len(fixes) < 2:
            return fail(f"GET /route/gpx gave {len(line)} points")
        for _ in range(3):  # a fix at the start, so navigation starts there and the card has a state
            _nl_fix(srv, fixes[0])
            time.sleep(1.0)
        srv.call("POST", f"/camera?lat={fixes[0][0]}&lon={fixes[0][1]}&zoom=12&bearing=0")
        code, _s = srv.call("POST", "/nav/start?route=current", timeout=60)
        if code != 200:
            return fail(f"POST /nav/start?route=current {code} {str(_s)[:200]}", **out)
        for at in fixes[1:]:
            _nl_fix(srv, at, speed=12)
            time.sleep(1.0)
        # Off route on the road at Longmire: the banner with Reroute from here.
        banner = off_until_banner(NR_LONGMIRE)
        if not banner:
            raise RuntimeError(f"no OFF ROUTE banner within {NR_OFF_S} s of the fix at {NR_LONGMIRE}")
        if not banner.get("reroute"):
            errors.append(f"the banner has no Reroute from here: {banner}")
        shot("nav-reroute-banner")
        before = nav()
        out["before"] = brief(before)
        # The button: replanning true, then false; the new line.
        tap_reroute()
        out["poll"] = poll_replan(before.get("replan"), "nav-reroute-replanning")
        for _ in range(2):  # the next fixes along: on the new line now
            _nl_fix(srv, NR_LONGMIRE, speed=10)
            time.sleep(1.0)
        after = nav()
        out["after"] = brief(after)
        card_after = card_route()
        kept_after = kept()
        check("rerouted", nav_reroute_faults(before, after, card_before, card_after, kept_before, kept_after),
              card=[card_before, card_after], kept=[kept_before, kept_after])
        _, status = srv.call("GET", "/nav/status", timeout=60)
        out["status"] = {"reroutes": (status or {}).get("reroutes"), "replanning": (status or {}).get("replanning"),
                         "replanMs": (status or {}).get("replanMs"), "counts": (status or {}).get("counts")}
        srv.call("POST", f"/camera?lat={NR_LONGMIRE[0]}&lon={NR_LONGMIRE[1]}&zoom=11&bearing=0")
        time.sleep(1.0)
        shot("nav-reroute-new")
        # The failure: the summit, far from any road.
        if not off_until_banner(NR_SUMMIT):
            raise RuntimeError(f"no OFF ROUTE banner within {NR_OFF_S} s of the fix at {NR_SUMMIT}")
        fb = nav()
        tap_reroute()
        out["failurePoll"] = poll_replan(fb.get("replan"))
        time.sleep(1.0)
        fa = nav()
        out["failure"] = brief(fa)
        check("failed", nav_reroute_failure_faults(fb, fa))
        srv.call("POST", f"/camera?lat={NR_SUMMIT[0]}&lon={NR_SUMMIT[1]}&zoom=11&bearing=0")
        shot("nav-reroute-failed")
        code, api = srv.call("POST", "/nav/replan?wait=240000", timeout=300)
        out["apiFailure"] = {"code": code, "replan": (api or {}).get("replan"), "notice": ((api or {}).get("ui") or {}).get("replanNotice")}
        check("api-failed", nav_reroute_failure_faults(fb, api or {}))
        # On its side at font scale 2.0: the banner's three actions on the start-side card.
        _nl_rotate(dev, 1)
        _nl_font(dev, 2.0)
        _nl_fix(srv, NR_SUMMIT, speed=10)
        time.sleep(2.0)
        land = nav()
        # At 2.0 on its side the banner is taller than the card's band and scrolls within it (T212: one dimension): each
        # action is checked on screen at some scroll position, up within the banner as a user does, a frame at each.
        seen, swipes = set(), 0

        def banner_seen():
            nodes = dev.nodes()
            low = dev.find(r"^(Heading up|North up|Recenter|Free rotate)$", nodes)  # the card's bottom row, below its band
            floor = low["bounds"][1] if low else 10 ** 6
            vis = [str(n.get("text") or "") for n in nodes  # whole (not clipped by the band's edges: a line at 2.0 is about 84 px) and above the row
                   if n.get("bounds") and n["bounds"][3] <= floor - 10 and n["bounds"][3] - n["bounds"][1] >= 60]
            got = {t for t in NR_ACTIONS if t in vis} | ({"Snooze N min"} if any(t.startswith("Snooze ") for t in vis) else set())
            new = got - seen
            seen.update(got)
            return new, low

        new, low = banner_seen()
        if new:
            shot("nav-reroute-landscape-font2")
        while len(seen) < 3 and swipes < 6 and low:
            b = low["bounds"]  # from just above the bottom row, up 300 px: the band scrolls about that far
            x, y0 = (b[0] + b[2]) // 2, b[1] - 40
            dev.shell("input", "swipe", str(x), str(y0), str(x), str(max(0, y0 - 300)), "700")
            swipes += 1
            time.sleep(1.0)
            new, low = banner_seen()
            if new:
                shot(f"nav-reroute-landscape-font2-{swipes}")
        out["landscapeSwipes"] = swipes
        missing = sorted((set(NR_ACTIONS) | {"Snooze N min"}) - seen)
        side = ((land.get("layout") or {}).get("navCard") or {}).get("side")
        check("landscape-2.0", ([f"the banner's actions never on screen: {missing}"] if missing else []) + ([] if side == "start" else [f"the card's side {side!r}"]),
              side=side, reroute=(land.get("ui") or {}).get("reroute"), seen=sorted(seen), swipes=swipes)
        _nl_font(dev, 1.0)
        _nl_rotate(dev, before_settings["user_rotation"] if before_settings["user_rotation"] not in ("", "null") else "0")
        # A hike: its replan time.
        srv.call("POST", "/nav/stop", timeout=60)
        _hn, ha, hb, hmode = RS_WALK_RAINIER
        code, r = srv.call("POST", f"/route?from={ha[0]},{ha[1]}&to={hb[0]},{hb[1]}&mode={hmode}&wait=240000", timeout=300)
        if code != 200:
            raise RuntimeError(f"POST /route (the hike) {code} {str(r)[:200]}")
        hline = gpx_points(_nl_gpx(srv))
        _nl_fix(srv, hline[0])
        time.sleep(1.0)
        srv.call("POST", "/nav/start?route=current", timeout=60)
        if not off_until_banner(NR_HIKE_OFF):
            raise RuntimeError(f"no OFF ROUTE banner on the hike within {NR_OFF_S} s of {NR_HIKE_OFF}")
        hb_nav = nav()
        code, hike = srv.call("POST", "/nav/replan?wait=240000", timeout=300)
        hike = hike or {}
        out["hike"] = {"code": code, **brief(hike), "before": {"routePlanTimeS": hb_nav.get("routePlanTimeS"), "totalM": (hb_nav.get("path") or {}).get("totalM")}}
        if (hike.get("replan") or {}).get("outcome") != "rerouted":
            errors.append(f"hike: replan.outcome {(hike.get('replan') or {}).get('outcome')!r} ({(hike.get('replan') or {}).get('notice')!r})")
    except Exception as e:  # reported like Run.step does, after the cleanup
        errors.append(f"{type(e).__name__}: {e}")
    finally:
        try:
            for k in ("user_rotation", "accelerometer_rotation", "font_scale"):
                v = before_settings.get(k)
                if v in ("", "null", None):
                    if k == "font_scale":
                        dev.shell("settings", "delete", "system", k, check_ok=False)
                    elif k == "user_rotation":
                        dev.shell("settings", "put", "system", k, "0", check_ok=False)
                else:
                    dev.shell("settings", "put", "system", k, v, check_ok=False)
            srv.call("POST", "/nav/stop", timeout=60)
            srv.call("POST", "/route/clear")
            srv.call("POST", "/location?device=1")
        except Exception as e:
            print(f"[ui] nav-reroute cleanup: {type(e).__name__}: {e}", file=sys.stderr)
        part_pid_before = app_pid(dev)
        if not was_running:
            dev.shell("am", "force-stop", pkg, check_ok=False)
        if not args.port:
            dev.adb("forward", "--remove", f"tcp:{port}", check_ok=False)
        if f"package:{PACKAGE}" in dev.shell("pm", "list", "packages", PACKAGE, check_ok=False).split():
            out["partBack"] = ndt_part_back(dev, part_pid_before)
            if not out["partBack"]["pid"]:
                errors.append(f"{PACKAGE} is not running after the cleanup's open_map and a cold one ({out['partBack']})")
    out["seconds"] = round(time.time() - t0, 1)
    png = out["frames"].get("nav-reroute-new")
    return {"ok": not errors, **out, **({"png": png} if png else {}), **({"error": "; ".join(errors)} if errors else {})}
# end T519


# T507
# --- features: the summit log on the Tracks page (T506's summit index; the Summits list and a track's summits) -----------
# On the debug build and the rainier pack: three public tracks imported (`POST /tracks/import`): a synthetic climb from Camp
# Muir to Columbia Crest written here (times today, so it is the newest row), and the fixtures skyline-loop and
# paradise-out-and-back (never the flight fixture: T506's follow-up, it "reaches" Mildred Point). An imported track is matched
# at the next return to the screen, so the step runs a pass itself (`POST /beenthere/run`). Then Tracks and routes opened, the
# Summits chip tapped: the list (frame `summit-log`) with Columbia Crest and Panorama Point, each with its height and
# "reached"; Columbia Crest tapped: the tracks that reached it under it (frame `summit-log-summit`); the Height chip: the
# highest first; the Tracks chip: the climb's row with "Reached Columbia Crest" (frame `summit-log-track`). The checks read
# both `GET /tracks/ui` `summits` and the screen's own text (uiautomator). Always after: the imported tracks deleted, a pass
# (the index forgets them), the sort as it was, the screen closed, the part's build in front.
SL_CREST = (46.8529, -121.7603)  # Columbia Crest, Mount Rainier's summit (public)
SL_MUIR = (46.8355, -121.7323)  # Camp Muir (public)
SL_CREST_NAME = "Camp Muir to Columbia Crest (synthetic)"
SL_FIXTURES = ("skyline-loop.gpx", "paradise-out-and-back.gpx")  # public synthetic fixtures; not flight-past-rainier.gpx
SL_EXPECT = {"crest": "Columbia Crest", "skyline-loop.gpx": "Panorama Point"}  # the summit each track must reach (T506's run)


def summit_log_gpx(start_ms, n=24):
    """T507, pure: a synthetic climb from Camp Muir to Columbia Crest, [n] + 1 fixes on a straight line, 5 minutes apart from
    [start_ms] (UTC), heights from 3,070 m to 4,392 m. A GPX 1.1 string."""
    pts = []
    for i in range(n + 1):
        f = i / n
        lat = SL_MUIR[0] + (SL_CREST[0] - SL_MUIR[0]) * f
        lon = SL_MUIR[1] + (SL_CREST[1] - SL_MUIR[1]) * f
        t = time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime(start_ms / 1000 + i * 300))
        pts.append(f'<trkpt lat="{lat:.5f}" lon="{lon:.5f}"><ele>{3070 + 1322 * f:.0f}</ele><time>{t}</time></trkpt>')
    return ('<?xml version="1.0" encoding="UTF-8"?>\n<gpx version="1.1" creator="Dystopo test (synthetic)" '
            'xmlns="http://www.topografix.com/GPX/1/1">\n<trk><name>' + SL_CREST_NAME + '</name><trkseg>\n'
            + "\n".join(pts) + "\n</trkseg></trk>\n</gpx>\n")


def summit_log_faults(index, summits, ids, list_texts, summit_texts, track_texts):
    """T507, pure (test_android_ui.py): the faults of the summit log. [index] is `GET /beenthere`, [summits] `GET /tracks/ui`
    `summits` on the list (with Columbia Crest expanded), [ids] the imported tracks' ids by SL_EXPECT's keys, the *_texts the
    screen's text on the list, with the summit open, and on the Tracks rows. A list."""
    index, summits = index or {}, summits or {}
    faults = []
    by_name = {}
    for s in index.get("summits") or []:
        by_name.setdefault(s.get("name"), s)
    for key, name in SL_EXPECT.items():
        tid = ids.get(key)
        s = by_name.get(name)
        if not s:
            faults.append(f"the index has no {name} (summits {sorted(n for n in by_name if n)})")
        elif tid not in (s.get("trackIds") or []):
            faults.append(f"{name}'s tracks {s.get('trackIds')} lack the imported {key} ({tid})")
    rows = summits.get("rows") or []
    if not summits.get("open"):
        faults.append("the Summits list is not showing")
    if summits.get("chip") != f"Summits · {len(rows)}":
        faults.append(f"the chip {summits.get('chip')!r} for {len(rows)} rows")
    names = [r.get("name") for r in rows]
    for name in SL_EXPECT.values():
        r = next((r for r in rows if r.get("name") == name), None)
        if not r:
            faults.append(f"no {name} row (rows {names})")
            continue
        if " · reached " not in (r.get("line") or ""):
            faults.append(f"{name}'s line {r.get('line')!r} has no ' · reached '")
        if name not in list_texts or r.get("line") not in list_texts:
            faults.append(f"{name} or its line {r.get('line')!r} is not on the screen")
    crest = next((r for r in rows if r.get("name") == "Columbia Crest"), None)
    if crest:
        if summits.get("expanded") != crest.get("key"):
            faults.append(f"expanded {summits.get('expanded')!r}, not Columbia Crest's key")
        if SL_CREST_NAME not in (crest.get("tracks") or []) or SL_CREST_NAME not in summit_texts:
            faults.append(f"the climb {SL_CREST_NAME!r} is not under Columbia Crest (tracks {crest.get('tracks')})")
    line = (summits.get("reached") or {}).get(ids.get("crest"))
    if not line or not line.startswith("Reached ") or "Columbia Crest" not in line:
        faults.append(f"the climb's row line {line!r}")
    elif line not in track_texts:
        faults.append(f"the climb's line {line!r} is not on the Tracks rows")
    return faults


def summit_log_step(dev, args):
    """T507: the summit log (see the block's comment)."""
    t0 = time.time()
    pkg = debug.DEBUG_PACKAGE
    if pkg not in dev.shell("pm", "list", "packages", pkg, check_ok=False):
        return fail(f"the debug build ({pkg}) is not installed on {args.serial}: the step reads the summit index through debug routes")
    exe = debug.adb_path()
    was_running = debug.app_pid(exe, args.serial, pkg) is not None
    lat, lon = PARADISE
    dev.shell("am", "force-stop", pkg, check_ok=False)
    dev.shell("am", "start", "-W", "-a", "android.intent.action.VIEW", "-d", f"'dystopo://map?lat={lat}&lon={lon}&z=12'", "-n", debug.activity(pkg), timeout=60)
    time.sleep(3)
    port = args.port or _free_port()
    srv = DebugServer(port, args.serial)
    errors, out = [], {"frames": {}}
    ids = {}
    sort_before = None

    def shot(name):
        time.sleep(1.0)
        out["frames"][name] = dev.screencap(name)[0]

    def tui():
        return srv.call("GET", "/tracks/ui", timeout=60)[1] or {}

    def on_screen(pattern, swipes=0):
        """The screen's texts once [pattern] shows, swiping the list up at most [swipes] times; raises when it never does."""
        for i in range(swipes + 1):
            n, nodes = dev.wait_for(pattern, 10)
            if n:
                return dev.texts(nodes)
            m = re.search(r"(\d+)x(\d+)", dev.shell("wm", "size", check_ok=False) or "")
            w, h = (int(m.group(1)), int(m.group(2))) if m else (1080, 2400)
            dev.shell("input", "swipe", str(w // 2), str(h * 3 // 4), str(w // 2), str(h // 3), "500")
            time.sleep(1.0)
        raise RuntimeError(f"no {pattern!r} on screen (texts: {dev.texts(nodes)[:30]})")

    try:
        if not _paradise_pack(srv):
            return fail("no pack on the debug build holds Paradise (the rainier pack)")
        sort_before = tui().get("sort")
        gpx = summit_log_gpx(int((time.time() - 6 * 3600) * 1000))
        code, r = srv.call("POST", "/tracks/import?name=" + urllib.parse.quote(SL_CREST_NAME), body=gpx.encode("utf-8"), timeout=120)
        if code != 200 or not (r or {}).get("imported"):
            return fail(f"POST /tracks/import (the climb) {code} {str(r)[:200]}")
        ids["crest"] = r["imported"][0]["id"]
        for fx in SL_FIXTURES:
            with open(os.path.join(REPO, "shared", "src", "commonTest", "resources", "gpx", fx), "rb") as f:
                code, r = srv.call("POST", "/tracks/import?name=" + urllib.parse.quote(fx), body=f.read(), timeout=120)
            if code != 200 or not (r or {}).get("imported"):
                raise RuntimeError(f"POST /tracks/import ({fx}) {code} {str(r)[:200]}")
            ids[fx] = r["imported"][0]["id"]
        out["imported"] = dict(ids)
        # A pass now: an imported track waits for the next return to the screen otherwise (ADR 0071).
        code, bt = srv.call("POST", "/beenthere/run", timeout=600)
        if code != 200:
            raise RuntimeError(f"POST /beenthere/run {code} {str(bt)[:200]}")
        bt = bt or {}
        out["pass"] = bt.get("run")
        out["line"] = bt.get("line")
        out["index"] = [{"name": s.get("name"), "eleM": s.get("eleM"), "first": s.get("first"), "last": s.get("last"), "count": s.get("count"),
                         "ours": [k for k, v in ids.items() if v in (s.get("trackIds") or [])]} for s in bt.get("summits") or []]
        out["tracks"] = {k: next((t.get("status") for t in bt.get("tracks") or [] if t.get("id") == v), None) for k, v in ids.items()}
        # The screen: the Summits chip tapped as a user does.
        srv.call("POST", "/tracks/ui?open=1&filter=tracks&sort=newest", timeout=60)
        time.sleep(1.5)
        dev.tap_text(r"^Summits · \d+$", 15)
        list_texts = on_screen(r"^Columbia Crest$")
        shot("summit-log")
        # Columbia Crest tapped: the tracks that reached it.
        dev.tap_text(r"^Columbia Crest$", 10)
        summit_texts = on_screen("^" + re.escape(SL_CREST_NAME) + "$")
        shot("summit-log-summit")
        summits = tui().get("summits") or {}
        out["summits"] = {k: summits.get(k) for k in ("chip", "line", "expanded", "sorts")}
        out["rows"] = [{k: r.get(k) for k in ("name", "line", "count", "tracks")} for r in summits.get("rows") or []]
        # The Height chip: the highest first.
        dev.tap_text(r"^Height$", 10)
        time.sleep(1.0)
        by_height = [r.get("eleM") for r in (tui().get("summits") or {}).get("rows") or []]
        out["byHeight"] = by_height
        if by_height != sorted(by_height, reverse=True):
            errors.append(f"Height: the rows' heights {by_height} are not the highest first")
        dev.tap_text(r"^Newest$", 10)
        # The Tracks chip: the climb's row names its summit.
        dev.tap_text(r"^Tracks · \d+$", 10)
        track_texts = on_screen(r"^Reached Columbia Crest", swipes=4)
        shot("summit-log-track")
        after = tui()
        out["reached"] = {k: (after.get("summits") or {}).get("reached", {}).get(v) for k, v in ids.items()}
        errors.extend(summit_log_faults(bt, summits, ids, list_texts, summit_texts, track_texts))
    except Exception as e:  # reported like Run.step does, after the cleanup
        errors.append(f"{type(e).__name__}: {e}")
    finally:
        try:
            srv.call("POST", "/tracks/ui?summits=0&summit=none" + (f"&sort={sort_before}" if sort_before else ""), timeout=60)
            srv.call("POST", "/tracks/ui?open=0", timeout=60)
            for v in ids.values():
                srv.call("POST", f"/tracks/ui?menu={urllib.parse.quote(v)}&action=delete&confirm=1", timeout=60)
            if ids:
                time.sleep(1.0)
                _, left = srv.call("POST", "/beenthere/run", timeout=600)
                out["after"] = {"line": (left or {}).get("line"), "summits": len((left or {}).get("summits") or [])}
        except Exception as e:
            print(f"[ui] summit-log cleanup: {type(e).__name__}: {e}", file=sys.stderr)
        part_pid_before = app_pid(dev)
        if not was_running:
            dev.shell("am", "force-stop", pkg, check_ok=False)
        if not args.port:
            dev.adb("forward", "--remove", f"tcp:{port}", check_ok=False)
        if f"package:{PACKAGE}" in dev.shell("pm", "list", "packages", PACKAGE, check_ok=False).split():
            out["partBack"] = ndt_part_back(dev, part_pid_before)
            if not out["partBack"]["pid"]:
                errors.append(f"{PACKAGE} is not running after the cleanup's open_map and a cold one ({out['partBack']})")
    out["seconds"] = round(time.time() - t0, 1)
    png = out["frames"].get("summit-log")
    return {"ok": not errors, **out, **({"png": png} if png else {}), **({"error": "; ".join(errors)} if errors else {})}
# end T507


# T514
# --- features-sky: stable peak names in the sky views ----------------------------------------------------------------------
SKY_NAMES_AIM = (350.0, 5.0)  # toward Mount Rainier from Paradise, 5 degrees up


def sky_names_faults(rows):
    """T514, pure (test_android_ui.py): the faults of the sky-names step's frames, in the order taken. Each row: `label`,
    `layouts` (`names.layouts`), `step` (the peaks' `testedOnStepDeg`), `fov`, `shown` (names on the frame) and `lost` (names
    shown on the row before whose mark stands on this one's view, `leftOut` `no room`), and for a zoom-in row `zoomIn` true.
    A layout made again needs a finer step than the one at the row where the layout count last rose (or at the first row):
    the layout may come a frame after the step went finer (T521, sweep w58: fov 26.5 at 0.25, 17.8 at 0.1, 11.9 laid out
    again at 0.1), but two layouts at one step are a fault; a name is never lost zooming in. A list of strings."""
    faults = []
    base = rows[0].get("step") if rows else None
    for a, b in zip(rows, rows[1:]):
        if (b.get("layouts") or 0) > (a.get("layouts") or 0):
            step = b.get("step")
            finer = step is not None and (base is None or step < base)
            if not finer:
                faults.append(f"{b.get('label')}: laid out again ({a.get('layouts')} to {b.get('layouts')}) with no finer step")
            base = step
        if b.get("zoomIn") and b.get("lost"):
            faults.append(f"{b.get('label')}: zooming in lost {b.get('lost')}")
    return faults


SKY_NAMES_TOWNS_AT = (45.9343, 6.8378)  # Le Brevent, a public summit above Chamonix (the Mont Blanc pair)


def sky_names_step(dev, args):
    """T514: on the debug build at Paradise (the fix there, Drag, the Sun pinned, Satellites off), the Panorama toward Mount
    Rainier: once the place's layout stands (`names.layout`), a full turn (twelve aims 30 degrees apart, then a drag across
    the plot), a zoom from 100 degrees to 10 by the button and back to 100, each frame's `names` read: the layouts made
    (`names.layouts`) change only where a finer sweep step lands, no name shown before is lost zooming in, and the names
    shown at the first aim are shown again there after the turn and the zoom (frames `sky-names-panorama-before`,
    `sky-names-panorama-after`). A name brought under the zoom buttons by turning and tilting the aim (`sky-names-under-button`:
    its box overlaps the button's, drawn under it). The
    round plot North up (`sky-names-round-before`), turned by a simulated heading in its Phone orientation through 0 to 90
    degrees (`sky-names-round-phone`: the names upright, `names.layouts` made again at most once a 30 degree arc), and back
    (`sky-names-round-after`: the same names and places as before the turn, the layouts kept). Follow phone on a simulated
    attitude with the camera on (`sky-names-camera`), turned 20 degrees and rolled -15 to 20 (`sky-names-camera-rolled`):
    every name keeps its offset from its mark and the first aim's names come back. Last, the towns: the Mont Blanc pair
    pushed and the fix on Le Brevent, the Panorama aimed at Chamonix names the town beside the peaks (`sky-names-town`).
    Always after: the camera, the attitude, the heading and the pins let go, the steering, the orientation and the layers as
    found, the device's location back, the debug build stopped if it was not running."""
    t0 = time.time()
    pkg = debug.DEBUG_PACKAGE
    if pkg not in dev.shell("pm", "list", "packages", pkg, check_ok=False):
        return fail(f"the debug build ({pkg}) is not installed on {args.serial}: the step reads the names through debug routes")
    exe = debug.adb_path()
    was_running = debug.app_pid(exe, args.serial, pkg) is not None
    lat, lon = PARADISE
    dev.shell("am", "force-stop", pkg, check_ok=False)
    dev.shell("am", "start", "-W", "-a", "android.intent.action.VIEW", "-d", f"'dystopo://map?lat={lat}&lon={lon}&z=13'", "-n", debug.activity(pkg), timeout=60)
    port = args.port or _free_port()
    srv = DebugServer(port, args.serial)
    errors, out = [], {"frames": {}}
    before = {}
    rows = []

    def pano(wait=0):
        _, j = _get_again(srv, f"/panorama?wait={wait}" if wait else "/panorama", timeout=max(60, wait // 1000 + 60))
        return j or {}

    def shot(name):
        out["frames"][name] = dev.screencap(name)[0]

    def row(label, p, prev=None, zoom_in=False):
        n = p.get("names") or {}
        shown = [x.get("name") for x in n.get("shown") or []]
        no_room = {x.get("name") for x in p.get("leftOut") or [] if x.get("reason") == "no room"}
        r = {"label": label, "layouts": n.get("layouts"), "step": (((p.get("work") or {}).get("peaks") or {}).get("testedOnStepDeg")),
             "fov": round((p.get("aim") or {}).get("fovDeg") or 0, 1), "bearing": round((p.get("aim") or {}).get("bearingDeg") or 0, 1),
             "shown": shown, "zoomIn": zoom_in, "lost": sorted(x for x in (prev or {}).get("shown", []) if x in no_room) if zoom_in else []}
        rows.append(r)
        return r

    def settle(timeout=90):
        """The place's layout once the sweeps asked for are done and no layout lands for 3 s."""
        deadline = time.time() + timeout
        last, since = None, time.time()
        p = pano(120000)
        while time.time() < deadline:
            p = pano()
            n = p.get("names") or {}
            key = (n.get("layouts"), ((p.get("work") or {}).get("peaks") or {}).get("testedOnStepDeg"), tuple((p.get("work") or {}).get("pending") or []))
            if n.get("layout") and not (p.get("work") or {}).get("pending") and key == last and time.time() - since >= 3:
                return p
            if key != last:
                last, since = key, time.time()
            time.sleep(0.5)
        return p

    try:
        time.sleep(3)
        _, st = srv.call("GET", "/settings")
        st = st or {}
        for k in ("panoramaSteering", "horizonSatellites", "skyPlot", "horizonTowns"):
            before[k] = st.get(k)
        srv.call("POST", f"/location?lat={lat}&lon={lon}&accuracy=5&provider=gps")
        srv.call("POST", "/settings?panoramaSteering=drag&horizonSatellites=0&panoramaCamera=0&skyPlot=north&horizonTowns=1")
        srv.call("POST", "/horizon/switch?to=panorama", timeout=30)
        b0, t0_ = SKY_NAMES_AIM
        srv.call("POST", f"/panorama?sunAt={CAMERA_SUN_AT}&bearing={b0}&tilt={t0_}&fov=60")
        p = settle(180)
        first = row("opening", p)
        out["layout"] = (p.get("names") or {}).get("layout")
        out["layoutMs"] = (p.get("names") or {}).get("layoutMs")
        if not out["layout"] or not first["shown"]:
            errors.append(f"no layout or no names at the opening: {p.get('names')}")
        shot("sky-names-panorama-before")
        # A full turn: twelve aims, then a drag across the plot (one gesture).
        turn = []
        for k in range(1, 13):
            srv.call("POST", f"/panorama?bearing={(b0 + 30 * k) % 360}&tilt={t0_}")
            time.sleep(0.6)
            r = row(f"turn {30 * k}", pano())
            turn.append(len(r["shown"]))
        w_px = ((p.get("plot") or {}).get("widthPx")) or 1000
        srv.call("POST", f"/panorama?drag={-int(w_px * 0.8)},0&steps=40")
        time.sleep(0.8)
        row("drag", pano())
        srv.call("POST", f"/panorama?bearing={b0}&tilt={t0_}")
        time.sleep(0.6)
        back = row("turned back", pano())
        out["turn"] = {"namesPerAim": turn, "opening": first["shown"], "back": back["shown"]}
        # The zoom: 100 degrees to 10 by the button, and back out.
        srv.call("POST", f"/panorama?bearing={b0}&tilt={t0_}&fov=100")
        time.sleep(0.8)
        prev = row("fov 100", pano())
        zin, zout = [], []
        for _ in range(30):
            srv.call("POST", "/panorama?zoom=in")
            time.sleep(0.7)
            prev = row("zoom in", pano(), prev, zoom_in=True)
            zin.append((prev["fov"], len(prev["shown"])))
            if prev["fov"] <= 10.05:
                break
        p = settle(120)  # the finer step the zoom asked for lands here
        prev = row("zoomed in, settled", p, prev, zoom_in=True)
        for _ in range(30):
            srv.call("POST", "/panorama?zoom=out")
            time.sleep(0.7)
            prev = row("zoom out", pano())
            zout.append((prev["fov"], len(prev["shown"])))
            if prev["fov"] >= 99.95:
                break
        out["zoom"] = {"in": zin, "out": zout}
        srv.call("POST", f"/panorama?bearing={b0}&tilt={t0_}&fov=60")
        time.sleep(0.8)
        after = row("after", settle(60))
        shot("sky-names-panorama-after")
        missing = [x for x in first["shown"] if x not in after["shown"]]
        if missing:
            errors.append(f"names shown at the opening and gone at the same aim after the turn and the zoom: {missing}")
        out["after"] = after["shown"]
        errors.extend(sky_names_faults(rows))
        out["rows"] = [{k: r[k] for k in ("label", "layouts", "step", "fov", "bearing")} | {"shown": len(r["shown"])} for r in rows]
        # A name under the zoom buttons: the aim turned and tilted so the first name's box lands on Zoom in.
        p = pano()
        boxes = (p.get("overlays") or {}).get("boxes") or {}
        rect = (p.get("plot") or {}).get("rectPx") or [0, 0, 0, 0]
        zi = boxes.get("zoomIn")
        shown = (p.get("names") or {}).get("shown") or []
        aim = p.get("aim") or {}
        if zi and shown:
            n0 = shown[0]
            hit, tries = None, []
            for _ in range(5):  # the lens bends: move the aim by the name's offset from the button and look again
                aim = p.get("aim") or {}
                cur = next((n for n in (p.get("names") or {}).get("shown") or [] if n.get("name") == n0.get("name")), None)
                if not cur or not zi:
                    break
                k = (w_px / 2) / math.tan(math.radians(aim.get("fovDeg", 60) / 2)) * math.pi / 180  # px per degree at the centre
                cx, cy = (zi[0] + zi[2]) / 2 - rect[0], (zi[1] + zi[3]) / 2 - rect[1]
                nx, ny = (cur["box"][0] + cur["box"][2]) / 2, (cur["box"][1] + cur["box"][3]) / 2
                tries.append([round(nx), round(ny)])
                if abs(cx - nx) < 20 and abs(cy - ny) < 20:
                    break
                srv.call("POST", f"/panorama?bearing={(aim['bearingDeg'] - (cx - nx) / k) % 360:.2f}&tilt={aim['tiltDeg'] + (cy - ny) / k:.2f}")
                time.sleep(1.0)
                p = pano()
                boxes = (p.get("overlays") or {}).get("boxes") or {}
                zi = boxes.get("zoomIn")
            for n in (p.get("names") or {}).get("shown") or []:
                b = [n["box"][0] + rect[0], n["box"][1] + rect[1], n["box"][2] + rect[0], n["box"][3] + rect[1]]
                for key, o in boxes.items():
                    if o and b[0] < o[2] and o[0] < b[2] and b[1] < o[3] and o[1] < b[3]:
                        hit = hit or {"name": n.get("name"), "under": key}
            out["underButton"] = {"hit": hit, "zoomInPx": zi, "tries": tries}
            shot("sky-names-under-button")
            if not hit:
                errors.append(f"no name passes under the overlays after the aim was moved to put {n0.get('name')} under Zoom in: {tries}")
        # The round plot: North up, then Phone orientation turned by a simulated heading, then back.
        srv.call("POST", "/horizon/switch?to=horizon", timeout=30)
        time.sleep(2)
        _, h = _get_again(srv, "/horizon?wait=120000", timeout=200)
        for _ in range(20):
            if ((h or {}).get("names") or {}).get("shown"):
                break
            time.sleep(0.5)
            _, h = _get_again(srv, "/horizon")
        hn = (h or {}).get("names") or {}
        out["round"] = {"north": {"layouts": hn.get("layouts"), "shown": hn.get("shown"), "places": hn.get("places"), "layoutMs": hn.get("layoutMs")}}
        shot("sky-names-round-before")
        srv.call("POST", "/settings?skyPlot=phone")
        turns = []
        for deg in range(0, 100, 10):
            srv.call("POST", f"/camera/heading?deg={deg}")
            time.sleep(0.8)
            _, h = _get_again(srv, "/horizon")
            n = (h or {}).get("names") or {}
            turns.append({"deg": deg, "layouts": n.get("layouts"), "turnDeg": n.get("turnDeg"), "shown": len(n.get("shown") or [])})
            if deg == 40:
                shot("sky-names-round-phone")
        out["round"]["phone"] = turns
        made = (turns[-1]["layouts"] or 0) - (turns[0]["layouts"] or 0)
        if made > 4:
            errors.append(f"the round plot was laid out {made} times turning 90 degrees (at most one per 30 degree arc)")
        if not any(t["shown"] for t in turns):
            errors.append(f"no names on the round plot in its Phone orientation: {turns}")
        elif min(t["shown"] for t in turns) < max(t["shown"] for t in turns) - 2:
            errors.append(f"the round plot's names fall as it turns in its Phone orientation: {turns}")
        srv.call("POST", "/settings?skyPlot=north")
        srv.call("POST", "/camera/heading?deg=")
        time.sleep(1.0)
        _, h = _get_again(srv, "/horizon")
        out["round"]["after"] = ((h or {}).get("names") or {}).get("shown")
        out["round"]["afterPlaces"] = ((h or {}).get("names") or {}).get("places")
        # Back North up after the turn: the names and places laid out North up before (the layouts kept, T514).
        if sorted(out["round"]["after"] or []) != sorted(out["round"]["north"]["shown"] or []) or out["round"]["afterPlaces"] != out["round"]["north"]["places"]:
            errors.append(f"the round plot back North up differs from before the turn: {out['round']['north']['shown']} {out['round']['north']['places']} "
                          f"then {out['round']['after']} {out['round']['afterPlaces']}")
        shot("sky-names-round-after")
        # Follow phone with the camera on.
        srv.call("POST", "/horizon/switch?to=panorama", timeout=30)
        srv.call("POST", "/settings?panoramaSteering=follow")
        srv.call("POST", f"/panorama?attitude={CAMERA_AIM}&attitudeNoise=0&backdrop=camera")
        deadline = time.time() + 15
        while time.time() < deadline and not ((pano().get("backdrop") or {}).get("showing")):
            time.sleep(0.5)
        time.sleep(2.0)
        p = pano()
        out["camera"] = {"showing": (p.get("backdrop") or {}).get("showing"), "frames": (p.get("backdrop") or {}).get("frames"),
                         "names": [x.get("name") for x in (p.get("names") or {}).get("shown") or []]}
        shot("sky-names-camera")
        if not out["camera"]["showing"]:
            errors.append(f"the camera's look did not show: {(p.get('backdrop') or {}).get('error')}")
        # Turned and rolled with the camera on: each name keeps its offset from its mark (fixed against the terrain,
        # upright), and back at the first aim the same names show.
        sweep, offsets = [], {}
        cam_aims = [(350, 5, 0), (340, 5, 0), (330, 5, 0), (345, 5, 0), (350, 5, 10), (350, 5, 20), (350, 5, -15), (350, 5, 0)]
        for b_, t_, r_ in cam_aims:
            srv.call("POST", f"/panorama?attitude={b_},{t_},{r_}&attitudeNoise=0")
            time.sleep(1.5)
            p = pano()
            shown = (p.get("names") or {}).get("shown") or []
            sweep.append({"aim": [b_, t_, r_], "names": [x.get("name") for x in shown], "rollDeg": round(((p.get("aimFollow") or {}).get("rollDeg") or 0), 1),
                          "frames": (p.get("backdrop") or {}).get("frames")})
            for x in shown:
                if x.get("markX") is None:
                    continue
                off = (round(x["x"] - x["markX"], 1), round(x["y"] - x["markY"], 1))
                offsets.setdefault(x.get("name"), set()).add(off)
            if (b_, r_) == (350, 20):
                shot("sky-names-camera-rolled")
        moved = {n: sorted(o) for n, o in offsets.items() if max(abs(a[0] - b[0]) + abs(a[1] - b[1]) for a in o for b in o) > 3}
        out["camera"]["sweep"] = sweep
        out["camera"]["moved"] = moved
        if moved:
            errors.append(f"names moved against their marks turning or rolling with the camera on: {moved}")
        if not any(abs(x["rollDeg"]) >= 10 for x in sweep):
            errors.append(f"the camera sweep never rolled the aim: {[x['rollDeg'] for x in sweep]}")
        if sorted(sweep[-1]["names"]) != sorted(sweep[0]["names"]):
            errors.append(f"back at the first aim with the camera on, other names: {sweep[0]['names']} then {sweep[-1]['names']}")
        # The towns beside the fixed names: the Rainier pack has no town in Paradise's reach, so the Mont Blanc pair is
        # pushed (sky-agree's fixture) and the view stands on Le Brevent above Chamonix, its names read online as well (the
        # direct sources, put back after); the Panorama aimed at the first town in sight names it beside the peaks.
        srv.call("POST", "/panorama?backdrop=none&attitude=none")
        srv.call("POST", "/settings?panoramaSteering=drag")
        fixture = sky_agree_fixture(dev, srv, args)
        out["towns"] = {"fixture": {k: fixture.get(k) for k in ("pack", "pushed", "ready", "note")}}
        _, st_s = _get_again(srv, "/settings")
        _, st_d = _get_again(srv, "/firstrun/direct")
        server_was = {"server": (st_s or {}).get("server") or "", "direct": bool((st_d or {}).get("enabled"))}
        try:
            out["towns"]["direct"] = _use_direct(srv)
            srv.call("POST", f"/location?lat={SKY_NAMES_TOWNS_AT[0]}&lon={SKY_NAMES_TOWNS_AT[1]}&accuracy=5&provider=gps")
            srv.call("POST", "/horizon/switch?to=horizon", timeout=30)
            tw, deadline = [], time.time() + 150
            while time.time() < deadline and not tw:
                _, h2 = _get_again(srv, "/horizon?wait=120000", timeout=200)
                tw = [t for t in (((h2 or {}).get("towns") or {}).get("towns") or []) if t.get("inSight")]
                if not tw:
                    time.sleep(3)
            srv.call("POST", "/horizon/switch?to=panorama", timeout=30)
            if tw:
                srv.call("POST", f"/panorama?bearing={tw[0]['bearingDeg']}&tilt={(tw[0].get('angleDeg') or 0) + 3:.1f}&fov=60")
                p = settle(150)
                time.sleep(1.5)
                p = pano()
            towns = (p.get("layers") or {}).get("towns") or {}
            peaks_shown = [x.get("name") for x in (p.get("names") or {}).get("shown") or []]
            out["towns"].update({"at": "Le Brevent", "aimedAt": tw[0].get("name") if tw else None, "named": towns.get("names"),
                                 "listed": towns.get("listed"), "peaks": peaks_shown})
            shot("sky-names-town")
            if not tw:
                errors.append(f"no town in sight from Le Brevent (Mont Blanc pair {out['towns']['fixture']}, online {out['towns'].get('direct')})")
            elif not towns.get("names") or not peaks_shown:
                errors.append(f"the Panorama aimed at {tw[0].get('name')} does not name a town beside the peaks: towns {towns}, peaks {peaks_shown}")
        finally:
            srv.call("POST", f"/location?lat={lat}&lon={lon}&accuracy=5&provider=gps")
            sky_agree_fixture_off(dev, srv, fixture)
            _restore_server(srv, server_was)
    except Exception as e:  # reported like Run.step does, after the cleanup
        errors.append(f"{type(e).__name__}: {e}")
    finally:
        try:
            srv.call("POST", "/panorama?backdrop=none&attitude=none&sunAt=none")
            srv.call("POST", "/camera/heading?deg=")
            srv.call("POST", "/horizon/switch?to=map")
            sets = "&".join(f"{k}={('1' if v else '0') if isinstance(v, bool) else v}" for k, v in before.items() if v is not None)
            if sets:
                srv.call("POST", f"/settings?{sets}")
            srv.call("POST", "/location?device=1")
        except Exception as e:  # reported by the checks above; never raised over the result
            print(f"[ui] sky-names cleanup: {type(e).__name__}: {e}", file=sys.stderr)
        if not was_running:
            dev.shell("am", "force-stop", pkg, check_ok=False)
        if not args.port:
            dev.adb("forward", "--remove", f"tcp:{port}", check_ok=False)
        if f"package:{PACKAGE}" in dev.shell("pm", "list", "packages", PACKAGE, check_ok=False).split():
            open_map(dev, *PARADISE, 13)
    frames = out.pop("frames")
    out["seconds"] = round(time.time() - t0, 1)
    return {"ok": not errors, "png": frames.get("sky-names-panorama-before"), "frames": frames, **out, **({"error": "; ".join(errors)} if errors else {})}
# end T514


# T515
# --- features-sky: Peak names, Fewer / Normal / More, in both sky views and Settings ------------------------------------
def peak_names_level_faults(changes):
    """T515, pure (test_android_ui.py): the faults of the peak-names-level step's level changes, in order. Each change:
    `view` (horizon or panorama), `to` (the level posted), `level` (the view's `names.level` after), `before` and `after`
    (`names.layouts`), `stepBefore` and `stepAfter` (the sweep step the peaks were tested on; a finer step landing between
    may add a layout). A view must follow to the level, its layouts up by exactly one (at least one across a finer step)."""
    faults = []
    for c in changes:
        where = f"{c.get('view')} to {c.get('to')}"
        if c.get("level") != c.get("to"):
            faults.append(f"{where}: names.level reads {c.get('level')!r}")
        d = (c.get("after") or 0) - (c.get("before") or 0)
        finer = c.get("stepAfter") != c.get("stepBefore")
        if d < 1 or (d != 1 and not finer):
            faults.append(f"{where}: layouts {c.get('before')} to {c.get('after')} (one per change)")
    return faults


def peak_names_level_step(dev, args):
    """T515: on the debug build at Paradise (the fix there, Drag, North up, Satellites off, Peaks on). The Horizon view, then
    the Panorama toward Mount Rainier with its Layers panel open: from Normal, `POST /settings?skyPeakNames=` fewer, more and
    normal; each time the view's `names.level` follows and `names.layouts` goes up by one (frames
    `peak-names-<view>-<level>`, the control showing the level, the names drawn). Peaks off: the control muted, a tap on
    More says why (`peakNamesReason`) and changes nothing (`peak-names-<view>-off`). `GET /settings/search?q=peak` finds the
    row; the row in Settings › Navigation and tracking (`peak-names-settings-row`) and its help (`peak-names-settings-help`).
    Always after: the pins let go, the settings as found, the device's location back, the debug build stopped if it was not
    running."""
    t0 = time.time()
    pkg = debug.DEBUG_PACKAGE
    if pkg not in dev.shell("pm", "list", "packages", pkg, check_ok=False):
        return fail(f"the debug build ({pkg}) is not installed on {args.serial}: the step reads the names through debug routes")
    exe = debug.adb_path()
    was_running = debug.app_pid(exe, args.serial, pkg) is not None
    lat, lon = PARADISE
    dev.shell("am", "force-stop", pkg, check_ok=False)
    dev.shell("am", "start", "-W", "-a", "android.intent.action.VIEW", "-d", f"'dystopo://map?lat={lat}&lon={lon}&z=13'", "-n", debug.activity(pkg), timeout=60)
    port = args.port or _free_port()
    srv = DebugServer(port, args.serial)
    errors, out, frames, changes = [], {}, {}, []
    before = {}

    def shot(name):
        frames[name] = dev.screencap(name)[0]

    def names_of(view, wait=0):
        path = f"/{view}?wait={wait}" if wait else f"/{view}"
        _, j = _get_again(srv, path, timeout=max(60, wait // 1000 + 60))
        j = j or {}
        step = (((j.get("work") or {}).get("peaks") or {}).get("testedOnStepDeg")) if view == "panorama" else None
        return j.get("names") or {}, step, j

    def settle(view, timeout=120):
        """The view's names once no layout lands for 3 s (and, in the Panorama, no sweep is pending)."""
        deadline = time.time() + timeout
        last, since = None, time.time()
        n, step, j = names_of(view, 120000)
        while time.time() < deadline:
            n, step, j = names_of(view)
            pending = (j.get("work") or {}).get("pending") if view == "panorama" else None
            key = (n.get("layouts"), n.get("level"), step, tuple(pending or []))
            if key == last and not pending and time.time() - since >= 3:
                break
            if key != last:
                last, since = key, time.time()
            time.sleep(0.5)
        return n, step

    def levels(view):
        n, step = settle(view)
        out[view] = {"opening": {"level": n.get("level"), "layouts": n.get("layouts"), "shown": len(n.get("shown") or [])}}
        for to in ("fewer", "more", "normal"):
            b, sb = settle(view, 30)
            srv.call("POST", f"/settings?skyPeakNames={to}")
            end = time.time() + 20
            n = b
            while time.time() < end:
                n, _, _ = names_of(view)
                if n.get("level") == to and (n.get("layouts") or 0) > (b.get("layouts") or 0):
                    break
                time.sleep(0.4)
            n, sa = settle(view, 30)
            time.sleep(1.0)
            n, sa, _ = names_of(view)
            shown = [x.get("name") if isinstance(x, dict) else x for x in n.get("shown") or []]
            changes.append({"view": view, "to": to, "level": n.get("level"), "before": b.get("layouts"), "after": n.get("layouts"),
                            "stepBefore": sb, "stepAfter": sa, "shown": len(shown), "names": shown,
                            "chosen": peak_names_chosen(sem_nodes(srv)[0])})
            if changes[-1]["chosen"] != PEAK_NAMES_LABELS[PEAK_NAMES_KEYS.index(to)]:
                errors.append(f"{view}: the control shows {changes[-1]['chosen']!r} at {to}")
            shot(f"peak-names-{view}-{to}")
        # Peaks off: muted, a tap says why and changes nothing.
        srv.call("POST", "/settings?horizonPeaks=0")
        time.sleep(1.5)
        tapped = tap_tag_visible(dev, srv, "peakNames.more")
        time.sleep(1.0)
        ns = sem_nodes(srv)[0]
        reason = (tagged(ns, "peakNamesReason") or {}).get("text")
        seg = tagged(ns, "peakNames.more") or {}
        level_now = (settings_now(srv) or {}).get("skyPeakNames")
        out[view]["peaksOff"] = {"tapped": tapped, "reason": reason, "state": seg.get("stateDescription"), "level": level_now}
        shot(f"peak-names-{view}-off")
        if not reason or level_now != "normal" or not seg.get("stateDescription"):
            errors.append(f"{view}, Peaks off: reason {reason!r}, state {seg.get('stateDescription')!r}, level {level_now!r} after a tap on More")
        srv.call("POST", "/settings?horizonPeaks=1")
        time.sleep(1.0)

    try:
        time.sleep(3)
        st = settings_now(srv)
        for k in ("panoramaSteering", "horizonSatellites", "skyPlot", "horizonPeaks", "skyPeakNames"):
            before[k] = st.get(k)
        srv.call("POST", f"/location?lat={lat}&lon={lon}&accuracy=5&provider=gps")
        srv.call("POST", "/settings?panoramaSteering=drag&horizonSatellites=0&panoramaCamera=0&skyPlot=north&horizonPeaks=1&skyPeakNames=normal")
        # The Horizon view.
        srv.call("POST", "/horizon/switch?to=horizon", timeout=30)
        srv.call("POST", f"/horizon?sunAt={CAMERA_SUN_AT}")
        levels("horizon")
        # The Panorama with its Layers panel open.
        srv.call("POST", "/horizon/switch?to=panorama", timeout=30)
        b0, t0_ = SKY_NAMES_AIM
        srv.call("POST", f"/panorama?sunAt={CAMERA_SUN_AT}&bearing={b0}&tilt={t0_}&fov=60")
        settle("panorama", 180)
        srv.call("POST", "/panorama?layers=1")
        time.sleep(1.2)
        levels("panorama")
        srv.call("POST", "/panorama?layers=0")
        srv.call("POST", "/horizon/switch?to=map")
        time.sleep(1.2)
        errors.extend(peak_names_level_faults(changes))
        # Settings: search, the row and its help.
        _, sj = _get_again(srv, "/settings/search?q=peak")
        hits = [h for h in (sj or {}).get("hits") or [] if "skyPeakNames" in str(h.get("id")) or h.get("row") == "skyPeakNames"]
        out["search"] = {"count": (sj or {}).get("count"), "hits": [{k: h.get(k) for k in ("id", "field", "title", "where")} for h in hits]}
        if not hits:
            errors.append(f"search for 'peak' does not find Peak names: {[h.get('id') for h in (sj or {}).get('hits') or []]}")
        open_group(srv, "navigation")
        if not tap_row_choice(dev, srv, PEAK_NAMES_ROW, PEAK_NAMES_LABELS, "Normal"):
            errors.append("the Peak names row was not reached in Settings › Navigation and tracking")
        time.sleep(0.8)
        out["row"] = row_value(sem_nodes(srv)[0], PEAK_NAMES_ROW, PEAK_NAMES_LABELS)
        shot("peak-names-settings-row")
        srv.call("POST", "/help/open?key=settings.skyPeakNames", timeout=30)
        time.sleep(1.2)
        _, hj = _get_again(srv, "/help")
        out["help"] = (hj or {}).get("open")
        shot("peak-names-settings-help")
        if out["help"] != "settings.skyPeakNames":
            errors.append(f"the Peak names help did not open: {out['help']!r}")
        srv.call("POST", "/help/close")
        close_settings(srv)
    except Exception as e:  # reported like Run.step does, after the cleanup
        errors.append(f"{type(e).__name__}: {e}")
    finally:
        try:
            srv.call("POST", "/help/close")
            close_settings(srv)
            srv.call("POST", "/panorama?layers=0&sunAt=none")
            srv.call("POST", "/horizon?sunAt=none")
            srv.call("POST", "/horizon/switch?to=map")
            sets = "&".join(f"{k}={('1' if v else '0') if isinstance(v, bool) else v}" for k, v in before.items() if v is not None)
            if sets:
                srv.call("POST", f"/settings?{sets}")
            srv.call("POST", "/location?device=1")
        except Exception as e:  # reported by the checks above; never raised over the result
            print(f"[ui] peak-names-level cleanup: {type(e).__name__}: {e}", file=sys.stderr)
        if not was_running:
            dev.shell("am", "force-stop", pkg, check_ok=False)
        if not args.port:
            dev.adb("forward", "--remove", f"tcp:{port}", check_ok=False)
        if f"package:{PACKAGE}" in dev.shell("pm", "list", "packages", PACKAGE, check_ok=False).split():
            open_map(dev, *PARADISE, 13)
    out["changes"] = changes
    out["seconds"] = round(time.time() - t0, 1)
    return {"ok": not errors, "png": frames.get("peak-names-horizon-more"), "frames": frames, **out, **({"error": "; ".join(errors)} if errors else {})}
# end T515



# T526: Busy roads, shown in one place (Settings > Navigation and tracking, the page's last row): a route's change reads in
# the open page and a tap on the row reads in `GET /settings`, as More detail from online is checked.
BUSY_ROADS_ROW = "Busy roads"  # settings/SettingsPages.kt BUSY_ROADS_LABEL
BUSY_ROADS_LABELS = ("Avoid", "Balanced", "Prefer")  # BUSY_ROADS_CHOICES, in BusyRoads order
BUSY_ROADS_KEYS = ("avoid", "balanced", "prefer")  # BusyRoads.key


def _busy_roads_mirrors(dev, srv, out, errors):
    """T526: Busy roads (`busyRoads`): the row brought on screen by a tap on Balanced; `POST /settings?busyRoads=avoid` with
    the page open, the row reads Avoid; a tap on Prefer, `GET /settings` reads prefer and the row Prefer. Frame
    `mirrors-busy-roads-row` (the row after the tap on Prefer). The value is put back by the step's cleanup."""
    rec = {}
    row = lambda: row_value(sem_nodes(srv)[0], BUSY_ROADS_ROW, BUSY_ROADS_LABELS)
    open_group(srv, "navigation")
    if not tap_row_choice(dev, srv, BUSY_ROADS_ROW, BUSY_ROADS_LABELS, "Balanced"):
        errors.append("busyRoads: the Settings row was not reached")
        close_settings(srv)
        out["busyRoads"] = rec
        return
    rec["tappedBalanced"] = {"row": until(row, "Balanced"), "settings": until(lambda: settings_now(srv).get("busyRoads"), "balanced")}
    srv.call("POST", "/settings?busyRoads=avoid")
    rec["postedAvoid"] = {"row": until(row, "Avoid")}
    tapped = tap_row_choice(dev, srv, BUSY_ROADS_ROW, BUSY_ROADS_LABELS, "Prefer")
    rec["tappedPrefer"] = {"tapped": tapped, "settings": until(lambda: settings_now(srv).get("busyRoads"), "prefer"), "row": until(row, "Prefer")}
    time.sleep(0.8)
    rec["png"] = dev.screencap("mirrors-busy-roads-row")[0]
    close_settings(srv)
    for by, want in (("tappedBalanced", {"row": "Balanced", "settings": "balanced"}), ("postedAvoid", {"row": "Avoid"}),
                     ("tappedPrefer", {"tapped": True, "row": "Prefer", "settings": "prefer"})):
        bad = {k: rec[by].get(k) for k, v in want.items() if rec[by].get(k) != v}
        if bad:
            errors.append(f"busyRoads: {by} read {rec[by]}")
    out["busyRoads"] = rec
# end T526


# T548: Water in the sky views (`skyWater`) in its four places: the Settings row (Navigation and tracking, the page's last),
# and the Water button with the layer toggles in the Horizon pane, the Panorama's Layers panel and the List. Each flipped
# from another, the rest read back.
SKY_WATER_ROW = "Water in the sky views"  # horizon/SkyViewSections.kt WaterText.SETTINGS_LABEL
SKY_WATER_TAG = "horizonLayer.water"  # WaterToggle's tag, as the layer buttons' `horizonLayer.<key>`


def sky_water_button(nodes):
    """T548, pure: the Water button in [nodes] as "On" (selected) or "Off", or None when not drawn."""
    n = tagged(nodes, SKY_WATER_TAG)
    return None if n is None else ("On" if n.get("selected") else "Off")


def _sky_water_mirrors(dev, srv, out, errors):
    """T548: Water in the sky views agrees in its four places, flipped from three: the Settings row to Off (the Horizon
    pane's, the Panorama panel's and the List's Water buttons read Off; frame `mirrors-sky-water-row`), the Horizon pane's
    button to On (the row and the panel read On; frame `mirrors-sky-water-horizon`), the Panorama panel's button to Off
    (the row and the List read Off; frame `mirrors-sky-water-panorama`), then `POST /settings?skyWater=1` (the List reads
    On; frame `mirrors-sky-water-list`). The value is put back by the step's cleanup."""
    rec, frames = {}, {}
    row = lambda: row_value(sem_nodes(srv)[0], SKY_WATER_ROW, ON_OFF)
    button = lambda: sky_water_button(sem_nodes(srv)[0])

    def read_in(view, want, frame=None):
        def fn():
            got = until(button, want, 4)
            if frame:
                time.sleep(0.6)
                frames[frame] = dev.screencap(frame)[0]
            return got
        return _in_sky(srv, view, fn)

    def tap_in(view, want, frame):
        def fn():
            tapped = tap_tag_visible(dev, srv, SKY_WATER_TAG)
            got = until(button, want, 4)
            time.sleep(0.6)
            frames[frame] = dev.screencap(frame)[0]
            return tapped and got == want
        return _in_sky(srv, view, fn)

    srv.call("POST", "/settings?skyWater=1")
    # 1. The row to Off.
    open_group(srv, "navigation")
    if not tap_row_choice(dev, srv, SKY_WATER_ROW, ON_OFF, "Off"):
        errors.append("skyWater: the Settings row was not reached")
        close_settings(srv)
        out["skyWater"] = rec
        return
    rec["row"] = {"row": until(row, "Off"), "settings": until(lambda: settings_now(srv).get("skyWater"), False)}
    time.sleep(0.6)
    frames["mirrors-sky-water-row"] = dev.screencap("mirrors-sky-water-row")[0]
    close_settings(srv)
    rec["row"].update({"horizon": read_in("horizon", "Off"), "panorama": read_in("panorama", "Off"), "list": read_in("list", "Off")})
    # 2. The Horizon pane's button to On.
    rec["horizon"] = {"tapped": tap_in("horizon", "On", "mirrors-sky-water-horizon")}
    open_group(srv, "navigation")
    rec["horizon"]["row"] = until(row, "On")
    close_settings(srv)
    rec["horizon"]["panorama"] = read_in("panorama", "On")
    # 3. The Panorama panel's button to Off.
    rec["panorama"] = {"tapped": tap_in("panorama", "Off", "mirrors-sky-water-panorama")}
    open_group(srv, "navigation")
    rec["panorama"]["row"] = until(row, "Off")
    close_settings(srv)
    rec["panorama"]["list"] = read_in("list", "Off")
    # 4. A route's change, read in the List.
    srv.call("POST", "/settings?skyWater=1")
    rec["posted"] = {"list": read_in("list", "On", "mirrors-sky-water-list"), "settings": settings_now(srv).get("skyWater")}
    for by, want in (("row", "Off"), ("horizon", "On"), ("panorama", "Off"), ("posted", "On")):
        bad = {k: v for k, v in rec[by].items() if k not in ("tapped", "settings") and v != want}
        if bad or rec[by].get("tapped") is False:
            errors.append(f"skyWater: set to {want} from the {by}, the others read {rec[by]}")
    if rec["row"].get("settings") is not False or rec["posted"].get("settings") is not True:
        errors.append(f"skyWater: GET /settings read {rec['row'].get('settings')!r} after the row's Off, {rec['posted'].get('settings')!r} after the POST")
    rec["frames"] = frames
    out["skyWater"] = rec
# end T548


# T547: water in both sky views (ADR 0087; T546's build), at T546's two Rainier places inside the emulator's pack.
# --- features-sky: sky-water ---------------------------------------------------------------------------------------------
SKY_WATER_SUMMIT_AIM = (72.0, -6.0, 30.0)  # from Columbia Crest (SUMMIT): lakes 15 to 19 km out, 8 to 10 degrees down
SKY_WATER_POND = (46.9449, -121.8719)  # above a pond 0.6 km to the west-north-west, the park's north-west side
SKY_WATER_POND_AIM = (298.0, -4.0, 40.0)
# What the step pins, so no clock and no earlier step changes a frame: the Sun, Satellites, Towns and the camera off
# (Flights hidden while Flight tracking is on), the map's night style off, Drag, North up, the view range 100 km, water on
# with the water classes and the default tint; the places stand through `POST /horizon/ui` (no fix). All put back after.
SKY_WATER_PINS = {"viewRange": "100", "panoramaSteering": "drag", "horizonSatellites": "0", "horizonTowns": "0",
                  "horizonPeaks": "1", "horizonSun": "0", "panoramaCamera": "0", "skyPlot": "north", "night": "off",
                  "skyWater": "1"}  # T548's setting, which writes SkyWater.on


def sky_water_faults(rows):
    """T547, pure (test_android_ui.py): the faults of the sky-water step's views, in order. Each row: `label`, `view`
    (panorama or horizon), `want` (`drawn`: spans and quads drawn; `off`: reason `off`, none drawn) and the view's `water`
    (`GET /panorama` or `GET /horizon`). A list of strings."""
    faults = []
    for r in rows:
        w = r.get("water") or {}
        if r.get("want") == "off":
            if w.get("reason") != "off" or (w.get("drawn") or 0) > 0:
                faults.append(f"{r.get('label')}: water off reads reason {w.get('reason')!r}, drawn {w.get('drawn')}")
        elif not (w.get("spans") or 0) > 0 or not (w.get("drawn") or 0) > 0:
            faults.append(f"{r.get('label')}: water spans {w.get('spans')}, drawn {w.get('drawn')} (reason {w.get('reason')!r})")
    return faults


def sky_water_value(key, v):
    """T547, pure: a value `GET /settings` read, as `POST /settings` takes it back (`night` on|off, other switches 1|0)."""
    if isinstance(v, bool):
        return ("on" if v else "off") if key == "night" else ("1" if v else "0")
    return v


def sky_water_step(dev, args):
    """T547: on the debug build with the Rainier pack (the pins in SKY_WATER_PINS), water in both sky views at T546's two
    places: Columbia Crest, the Panorama aimed at the lakes 15 to 19 km out (`sky-water-panorama-summit`) and the Horizon
    view's round plot (`sky-water-horizon-summit`); above the pond on the park's north-west side, the Panorama aimed at it
    (`sky-water-panorama-pond`), then `water=0` there (`sky-water-panorama-off`: reason `off`, nothing drawn). Each view's
    `water` read once its spans have landed (`spans` and `drawn` over 0). Always after: water on, the classes and tint
    reset, the place let go, the settings as found, the debug build stopped if it was not running."""
    t0 = time.time()
    pkg = debug.DEBUG_PACKAGE
    if pkg not in dev.shell("pm", "list", "packages", pkg, check_ok=False):
        return fail(f"the debug build ({pkg}) is not installed on {args.serial}: the step reads the water through debug routes")
    exe = debug.adb_path()
    was_running = debug.app_pid(exe, args.serial, pkg) is not None
    lat, lon = SUMMIT
    dev.shell("am", "force-stop", pkg, check_ok=False)
    dev.shell("am", "start", "-W", "-a", "android.intent.action.VIEW", "-d", f"'dystopo://map?lat={lat}&lon={lon}&z=12'", "-n", debug.activity(pkg), timeout=60)
    port = args.port or _free_port()
    srv = DebugServer(port, args.serial)
    errors, rows, out = [], [], {"frames": {}}
    before = {}

    def view_water(view, timeout_s=240):
        """GET /<view> once its water has landed (spans, or a reason other than waiting) and no sweep is pending."""
        deadline = time.time() + timeout_s
        _, j = _get_again(srv, f"/{view}?wait=180000", timeout=timeout_s)
        j = j or {}
        while time.time() < deadline:
            w = j.get("water") or {}
            landed = w.get("reason") not in ("waiting", None) or ((w.get("spans") or 0) > 0 and w.get("drawn") is not None)
            if landed and not (j.get("work") or {}).get("pending"):
                time.sleep(1.0)  # the frame that draws it
                return _get_again(srv, f"/{view}")[1] or j
            time.sleep(0.5)
            j = _get_again(srv, f"/{view}")[1] or {}
        return j

    def look(label, view, want="drawn"):
        j = view_water(view)
        w = j.get("water") or {}
        out["frames"][label] = dev.screencap(label)[0]
        rows.append({"label": label, "view": view, "want": want,
                     "water": {k: w.get(k) for k in ("on", "classes", "reason", "spans", "spansByClass", "nearestKmByClass", "farthestKmByClass", "drawn", "quadsOnView")},
                     "afterReadMs": (w.get("ms") or {}).get("afterRead")})

    def aim(a):
        b, t, f = a
        srv.call("POST", f"/panorama?bearing={b}&tilt={t}&fov={f}")

    try:
        time.sleep(3)
        st = settings_now(srv)
        pins = dict(SKY_WATER_PINS)
        if st.get("aircraft") in (True, "1", 1) and st.get("mapFlights") not in (False, "0", 0):
            pins["mapFlights"] = "0"  # Flights draw only with Flight tracking on; put back on with tracking on, no side effect
        before = {k: st.get(k) for k in pins}
        code, r = srv.call("POST", "/settings?" + "&".join(f"{k}={v}" for k, v in pins.items()))
        if code != 200:
            raise RuntimeError(f"the pins were refused ({code}): {str(r)[:200]}")
        srv.call("POST", "/panorama?water=1&classes=water&tint=reset")
        # Columbia Crest: the Panorama, then the Horizon view.
        srv.call("POST", f"/horizon/ui?lat={lat}&lon={lon}", timeout=60)
        srv.call("POST", "/horizon/switch?to=panorama", timeout=60)
        aim(SKY_WATER_SUMMIT_AIM)
        look("sky-water-panorama-summit", "panorama")
        srv.call("POST", "/horizon/switch?to=horizon", timeout=60)
        look("sky-water-horizon-summit", "horizon")
        # Above the pond: the Panorama, then water off.
        srv.call("POST", f"/horizon/ui?lat={SKY_WATER_POND[0]}&lon={SKY_WATER_POND[1]}", timeout=60)
        srv.call("POST", "/horizon/switch?to=panorama", timeout=60)
        aim(SKY_WATER_POND_AIM)
        look("sky-water-panorama-pond", "panorama")
        srv.call("POST", "/panorama?water=0")
        look("sky-water-panorama-off", "panorama", "off")
        errors.extend(sky_water_faults(rows))
    except Exception as e:  # reported like Run.step does, after the cleanup
        errors.append(f"{type(e).__name__}: {e}")
    finally:
        try:
            srv.call("POST", "/panorama?water=1&classes=water&tint=reset")
            srv.call("POST", "/horizon/ui?open=0")
            srv.call("POST", "/horizon/switch?to=map")
            sets = "&".join(f"{k}={sky_water_value(k, v)}" for k, v in before.items() if v is not None and not isinstance(v, (dict, list)))
            if sets:
                srv.call("POST", f"/settings?{sets}")
        except Exception as e:  # reported by the checks above; never raised over the result
            print(f"[ui] sky-water cleanup: {type(e).__name__}: {e}", file=sys.stderr)
        if not was_running:
            dev.shell("am", "force-stop", pkg, check_ok=False)
        if not args.port:
            dev.adb("forward", "--remove", f"tcp:{port}", check_ok=False)
        if f"package:{PACKAGE}" in dev.shell("pm", "list", "packages", PACKAGE, check_ok=False).split():
            open_map(dev, *PARADISE, 13)
    out["rows"] = rows
    out["seconds"] = round(time.time() - t0, 1)
    return {"ok": not errors, "png": out["frames"].get("sky-water-panorama-summit"), **out, **({"error": "; ".join(errors)} if errors else {})}
# end T547


# T530
# --- features: Flight tracking: Distance (ADR 0085's amendment section 7), on the Data and storage page under Route lines ----
FLIGHTS_DISTANCE_ROW = "^Flight tracking: Distance$"
FLIGHTS_DISTANCE_CHOICES = {"m": ("25 km", "50 km", "100 km", "200 km", "Off"), "ft": ("16 mi", "31 mi", "62 mi", "124 mi", "Off")}
FLIGHTS_DISTANCE_LINE = "after the view moves this far"  # the line under the title (SettingsPages.kt AIRCRAFT_DISTANCE_LINE)


def flights_distance_faults(texts):
    """T530, pure: the faults of the Distance row's on-screen texts: its line, and its five choices in one unit system."""
    faults = []
    if not any(FLIGHTS_DISTANCE_LINE in t for t in texts):
        faults.append("no line under the Distance row's title")
    if not any(all(c in texts for c in choices) for choices in FLIGHTS_DISTANCE_CHOICES.values()):
        shown = [t for t in texts if re.match(r"^(\d+ (km|mi)|Off)$", t)]
        faults.append(f"the Distance row's choices are not all shown: {shown}")
    return faults


def flights_distance(dev, out, errors):
    """T530, inside the `flights` step with Data and storage open at Route lines: scrolls to Flight tracking: Distance (the
    page's last row), reads its line and five choices (25, 50, 100, 200 km or Off; miles in feet), frames it
    (`flights-distance-row`), then swipes back up once so the step's own way back to Flight tracking finds it."""
    row, nodes = scroll_row(dev, FLIGHTS_DISTANCE_ROW, swipes=4)
    if not row:
        errors.append(f"no Flight tracking: Distance row on {FLIGHTS_PAGE[0]} (texts: {dev.texts(nodes)[-20:]})")
        return
    _c, nodes = scroll_row(dev, "^(200 km|124 mi)$", swipes=2)
    texts = dev.texts(nodes)
    out["distanceChoices"] = [t for v in FLIGHTS_DISTANCE_CHOICES.values() for t in v if t in texts and t != "Off"] + (["Off"] if "Off" in texts else [])
    out["distanceLine"] = next((t for t in texts if FLIGHTS_DISTANCE_LINE in t), None)
    out["frames"]["distanceRow"] = dev.screencap("flights-distance-row")[0]
    errors.extend(flights_distance_faults(texts))
    w, h, _d = screen(dev)
    dev.shell("input", "swipe", str(w // 2), str(h * 2 // 5), str(w // 2), str(h * 4 // 5), "600")
    time.sleep(1)
# end T530


# T531
# --- features-sky: the view location at a chosen point (ADR 0085 stage 1): flights polled there, the place line in each view --
# Public places only (areas.json `rainier`): the fix at Paradise; the chosen point Mount Rainier's summit (its named feature);
# the hops north of it, 22 to 33 km apart (the last 100 km from the answered centre, past the 50 km distance), within about 4 s.
VL_FIX = PARADISE
VL_POINT = (46.8529, -121.7604)
VL_HOPS = ((47.05, -121.76), (47.25, -121.76), (47.45, -121.76), (47.75, -121.76))  # the last 100 km north: past the rule's 50 km
VL_REASON = "Satellites show only at your location: they are the ones your phone hears."  # HorizonPlace.HERE_ONLY
VL_AS_OF = re.compile(r"Flights as of \d{1,2}:\d\d(\s[AP]M)? UTC([+-]\d+(:\d\d)?)?")  # the phone's 12/24-hour form; bare UTC at zero


def view_location_faults(vl, line, want_as_of=True):
    """T531, pure (test_android_ui.py): the faults of GET /viewlocation `vl` and a view's place line `line` at a chosen point:
    the source `at`, Satellites off with their reason and Flights not off, the flights' centre the place's (0.1 degree),
    the view asking (`horizon` among the owners), and the line the place alone (PLACE_MOVED, no "of you"), with "Flights as
    of <time> UTC<offset>" when `want_as_of`."""
    f = []
    if not vl:
        return ["no GET /viewlocation answer"]
    if (vl.get("source") or {}).get("kind") != "at":
        f.append(f"source {(vl.get('source') or {}).get('kind')!r}, not 'at'")
    off = vl.get("layersOff") or {}
    if off.get("satellites") != VL_REASON:
        f.append(f"satellites not off with their reason: {off}")
    if "flights" in off:
        f.append("flights off at a chosen point")
    fx = vl.get("fix") or {}
    c = ((vl.get("flights") or {}).get("centre")) or {}
    if fx.get("lat") is None or c.get("lat") is None or abs(c["lat"] - fx["lat"]) > 0.06 or abs(c["lon"] - fx["lon"]) > 0.06:
        f.append(f"the flights' centre {c} is not the place's ({fx.get('lat')}, {fx.get('lon')})")
    if "horizon" not in ((vl.get("flights") or {}).get("owners") or []):
        f.append("the sky view does not ask for flights at the place")
    if not line or not re.match(PLACE_MOVED, line):
        f.append(f"the place line {line!r} is not the place alone")
    elif "of you" in line:
        f.append(f"the place line {line!r} names a distance from the phone")
    if want_as_of and line and not VL_AS_OF.search(line):
        f.append(f"the place line {line!r} has no 'Flights as of <time> UTC<offset>'")
    return f


def view_location_step(dev, args):
    """T531 (ADR 0085 stage 1, its specification sections 1 and 4), on the debug build beside the release one. The fix at
    Paradise; Flight tracking on with the replay fixture; the views stood at Mount Rainier's summit (`POST /viewlocation
    ?source=at`). In each sky view, after the flights there answered: the Horizon view (`view-location-horizon`), the Panorama
    (`view-location-panorama`) and the List (`view-location-list`, its feed credit under Flights): the place line read on screen
    and from the view's route, GET /viewlocation checked (view_location_faults). Then the prediction (ADR 0085): four centre
    changes within about 4 s (VL_HOPS) make one poll: `GET /aircraft` `polls` before and 16 s after (a replay makes no live request). Last, a height
    (`msl:6000`): the line says it over the skyline swept there (`view-location-height`; T532: after GET /horizon?wait answers
    with the sweep at 6000 m, not a fixed wait: the frame before it was an unfinished sweep). Always after: the place let go, the replay stopped, the layers
    and Flight tracking put back, the debug build stopped if it was not running."""
    t0 = time.time()
    pkg = debug.DEBUG_PACKAGE
    if pkg not in dev.shell("pm", "list", "packages", pkg, check_ok=False):
        return fail(f"the debug build ({pkg}) is not installed on {args.serial}: the step sets the place through debug routes")
    exe = debug.adb_path()
    was_running = debug.app_pid(exe, args.serial, pkg) is not None
    dev.adb("emu", "geo", "fix", str(VL_FIX[1]), str(VL_FIX[0]), "1629", check_ok=False)
    dev.shell("am", "force-stop", pkg, check_ok=False)
    dev.shell("am", "start", "-W", "-a", "android.intent.action.VIEW", "-d", f"'dystopo://map?lat={VL_FIX[0]}&lon={VL_FIX[1]}&z=13'", "-n", debug.activity(pkg), timeout=60)
    port = args.port or _free_port()
    srv = DebugServer(port, args.serial)
    errors, out = [], {"frames": {}, "lines": {}}
    before = {}

    def vl():
        return srv.call("GET", "/viewlocation")[1] or {}

    def on_screen():
        return next((t for t in dev.texts(dev.nodes()) if re.match(PLACE_MOVED, t)), None)

    def answered(seconds=60):
        deadline = time.time() + seconds
        while time.time() < deadline:
            v = vl()
            if (v.get("flights") or {}).get("answered"):
                return v
            time.sleep(2)
        return vl()

    try:
        time.sleep(3)
        srv.call("POST", f"/location?lat={VL_FIX[0]:.6f}&lon={VL_FIX[1]:.6f}&accuracy=8")
        _, h0 = srv.call("GET", "/horizon")
        before = {"layers": (h0 or {}).get("layers") or {}, "skyRange": (h0 or {}).get("skyRange")}
        with open(REPLAY_FIXTURE, "rb") as f:
            srv.call("POST", f"/aircraft/replay?name=rainier-replay&undulationM={REPLAY_UNDULATION_M}&wait=3500", body=f.read())
        srv.call("POST", "/horizon?flights=1&skyRange=all")
        _, v = srv.call("POST", f"/viewlocation?source=at&lat={VL_POINT[0]}&lon={VL_POINT[1]}")
        out["set"] = {k: (v or {}).get(k) for k in ("source", "height", "fix")}
        srv.call("POST", "/horizon/switch?to=horizon", timeout=60)
        srv.call("GET", "/horizon?wait=120000", timeout=180)
        # Each frame's name written out, so sweep-diff.py --check-first finds its writer.
        shots = {"horizon": lambda: dev.screencap("view-location-horizon"), "panorama": lambda: dev.screencap("view-location-panorama"),
                 "list": lambda: dev.screencap("view-location-list")}
        for view, frame, route in (("horizon", "view-location-horizon", "/horizon"), ("panorama", "view-location-panorama", "/panorama"), ("list", "view-location-list", "/skylist")):
            if view != "horizon":
                srv.call("POST", f"/horizon/switch?to={view}", timeout=60)
            v = answered()
            if view == "panorama":
                wait_panorama_ready(dev, dev.nodes())  # the skyline drawn before the frame
            time.sleep(3)
            line = on_screen()
            _, r = srv.call("GET", route)
            drawn = (r or {}).get("drawn") or {}
            pl = (r or {}).get("placeLine")
            route_line = drawn.get("placeLine") or (pl.get("text") if isinstance(pl, dict) else pl)
            out["frames"][frame] = shots[view]()[0]
            out["lines"][view] = {"screen": line, "route": route_line, "credit": drawn.get("creditShown"), "flightsListed": drawn.get("flightsListed")}
            errors.extend(f"{view}: {x}" for x in view_location_faults(v, line))
            if view == "list" and (drawn.get("flightsListed") or 0) > 0 and not drawn.get("creditShown"):
                errors.append("list: flights listed with no feed credit")
        out["viewlocation"] = {k: vl().get(k) for k in ("source", "height", "fix", "layersOff", "flights", "placeLine")}
        # The prediction: four centre changes within about 4 s make one poll (the rule's settle and floor).
        srv.call("POST", "/horizon/switch?to=horizon", timeout=60)
        # Just after a poll, then past the 10 s floor and before the 20 s interval: the hops' one poll is the distance's.
        _, a = srv.call("GET", "/aircraft")
        last = max([e.get("atMs") or 0 for e in (a or {}).get("pollLog") or []] or [0])
        deadline = time.time() + 30
        while time.time() < deadline:
            time.sleep(0.5)
            _, a = srv.call("GET", "/aircraft")
            if max([e.get("atMs") or 0 for e in (a or {}).get("pollLog") or []] or [0]) > last:
                break
        time.sleep(10.5)
        _, a0 = srv.call("GET", "/aircraft")
        r0, p0 = (a0 or {}).get("requests"), (a0 or {}).get("polls")  # requests: the live feed's; polls: every poll the rule made, a replay's too
        h0t = time.time()
        for lat, lon in VL_HOPS:
            srv.call("POST", f"/viewlocation?source=at&lat={lat}&lon={lon}&radius=0")
            time.sleep(0.7)
        out["hopsS"] = round(time.time() - h0t, 1)
        time.sleep(16)  # inside one 20 s interval from the first hop
        _, a1 = srv.call("GET", "/aircraft")
        p1 = (a1 or {}).get("polls")
        made = [e for e in (a1 or {}).get("pollLog") or [] if (e.get("atMs") or 0) >= h0t * 1000 - 1000]
        out["prediction"] = {"requestsBefore": r0, "requestsAfter": (a1 or {}).get("requests"), "pollsBefore": p0, "pollsAfter": p1,
                             "hops": len(VL_HOPS), "made": made}
        if p0 is not None and p1 is not None and p1 - p0 != 1:
            errors.append(f"four centre changes made {p1 - p0} polls, not one")
        elif made and (made[-1].get("why") != "distance" or abs((made[-1].get("lat") or 0) - VL_HOPS[-1][0]) > 0.1):
            errors.append(f"the hops' poll was not the distance's at the last hop: {made[-1]}")
        srv.call("POST", f"/viewlocation?source=at&lat={VL_POINT[0]}&lon={VL_POINT[1]}")  # back on the summit, named
        # A height at the place: the line says it.
        srv.call("POST", "/viewlocation?height=msl:6000")
        out["heightSweep"], bad = await_height_sweep(srv, 6000)
        errors.extend(bad)
        time.sleep(2)  # the frame that draws it
        out["lines"]["height"] = on_screen()
        out["frames"]["view-location-height"] = dev.screencap("view-location-height")[0]
        if not out["lines"]["height"] or "above sea level" not in out["lines"]["height"]:
            errors.append(f"the line at 6000 m does not say the height: {out['lines']['height']!r}")
    except Exception as e:  # reported like Run.step does, after the cleanup
        errors.append(f"{type(e).__name__}: {e}")
    finally:
        try:
            srv.call("POST", "/viewlocation?source=here")
            srv.call("POST", "/aircraft/replay?stop=1&undulationM=none&wait=0")
            srv.call("POST", "/horizon/ui?open=0")
            srv.call("POST", "/horizon/switch?to=map")
            layers = before.get("layers") or {}
            if "flights" in layers and not isinstance(layers["flights"], (dict, list)):
                srv.call("POST", f"/horizon?flights={1 if layers['flights'] else 0}" + (f"&skyRange={before['skyRange']}" if before.get("skyRange") else ""))
        except Exception as e:  # never raised over the result
            print(f"[ui] view-location cleanup: {type(e).__name__}: {e}", file=sys.stderr)
        if not was_running:
            dev.shell("am", "force-stop", pkg, check_ok=False)
        if not args.port:
            dev.adb("forward", "--remove", f"tcp:{port}", check_ok=False)
    out["seconds"] = round(time.time() - t0, 1)
    return {"ok": not errors, "png": out["frames"].get("view-location-horizon"), **out, **({"error": "; ".join(errors)} if errors else {})}
# end T531


# --- T532: features-sky: the Panorama at the view location's height (ADR 0085 stage 2) ---
# Public places only: Mount Rainier's summit (VL_POINT), and a cruise leg eastward past it at 10,000 m from SKY_AGREE_ALOFT's side.
PH_LAND = re.compile(r"Land drawn to [\d.]+ (km|mi)")
PH_LEG = {"lat": 46.8529, "lon": -122.2, "altM": 10000, "speed": 250, "seconds": 75}
PH_PLACES_A_MINUTE = 5  # ADR 0085's prediction


def height_sweep_faults(h, alt):
    """T532, pure (test_android_ui.py): the faults of GET /horizon's `horizon` `h` for a view at `alt` m above the sea in the
    air: a sweep, made for that altitude, aloft, every bearing with land."""
    if not h:
        return [f"no sweep at {alt} m"]
    f = []
    if h.get("altM") != alt or h.get("aloft") is not True:
        f.append(f"the sweep stands at {h.get('altM')} m (aloft {h.get('aloft')}), not {alt}")
    if h.get("bearingsWithoutData"):
        f.append(f"{h['bearingsWithoutData']} bearings without land at {alt} m")
    return f


def await_height_sweep(srv, alt, seconds=300):
    """T532: waits for the Horizon view's sweep at `alt` m (GET /horizon?wait), a cold read of 200 km taking minutes: the
    sweep in short and its faults."""
    deadline = time.time() + seconds
    h, bad = None, []
    while True:
        _, r = srv.call("GET", "/horizon?wait=60000", timeout=180)
        h = (r or {}).get("horizon")
        bad = height_sweep_faults(h, alt)
        if not bad or time.time() > deadline:
            break
        time.sleep(1)
    return {k: (h or {}).get(k) for k in ("altM", "aloft", "ms", "rangeM", "highestDeg", "bearingsWithoutData")}, bad


def panorama_height_faults(p, alt, land_km=200, record=True):
    """T532, pure (test_android_ui.py): the faults of GET /panorama `p` standing at `alt` m above the sea: the place's height
    and reach (`work.height`), a skyline drawn, and (`record`) the water worked out on its record."""
    f = []
    w = (p or {}).get("work") or {}
    h = w.get("height") or {}
    if h.get("altM") != alt or h.get("aloft") is not True:
        f.append(f"the Panorama stands at {h.get('altM')} m (aloft {h.get('aloft')}), not {alt}")
    if h.get("landKm") != land_km:
        f.append(f"at {alt} m the land reaches {h.get('landKm')} km, not {land_km}")
    if not (p or {}).get("layersDrawn"):
        f.append(f"no land drawn at {alt} m")
    water = (p or {}).get("water") or {}
    if record and (not water.get("record") or water.get("reason") == "waiting"):
        f.append(f"water does not answer at {alt} m: {water.get('reason')!r}, record {water.get('record')}")
    return f


def panorama_height_step(dev, args):
    """T532 (ADR 0085 stage 2), on the debug build beside the release one, no control: the heights by debug routes. At Mount
    Rainier's summit at 6,000 m: with the far window held (`POST /panorama?farHold=1`) the time cap bites and the line says how
    far the land is drawn (`panorama-height-land`), released the land reaches 200 km and the line goes (`panorama-height`),
    and GET /agree has one height over the three views, nothing undocumented; the List at the same height
    (`panorama-height-list`). At 10,000 and 3,000 m over a point off the summit the water answers (GET /panorama `water`).
    Last a cruise leg (PH_LEG) replayed a fix a second while Flying: at most 5 places a minute (`pacing.fixPlaces`).
    Flight tracking is off meanwhile. Always after: the hold off, the tracking back, the place let go, the activity and the fix put back."""
    t0 = time.time()
    pkg = debug.DEBUG_PACKAGE
    if pkg not in dev.shell("pm", "list", "packages", pkg, check_ok=False):
        return fail(f"the debug build ({pkg}) is not installed on {args.serial}: the step sets the height through debug routes")
    was_running = debug.app_pid(debug.adb_path(), args.serial, pkg) is not None
    dev.adb("emu", "geo", "fix", str(VL_FIX[1]), str(VL_FIX[0]), "1629", check_ok=False)
    dev.shell("am", "force-stop", pkg, check_ok=False)
    dev.shell("am", "start", "-W", "-a", "android.intent.action.VIEW", "-d", f"'dystopo://map?lat={VL_FIX[0]}&lon={VL_FIX[1]}&z=13'", "-n", debug.activity(pkg), timeout=60)
    port = args.port or _free_port()
    srv = DebugServer(port, args.serial)
    errors, frames, out = [], {}, {}
    activity, tracking = None, False

    def pano(wait=240000):
        return srv.call("GET", f"/panorama?wait={wait}", timeout=300)[1] or {}

    def brief(p):
        w = p.get("work") or {}
        return {"height": w.get("height"), "sweeps": w.get("sweeps"), "terrainMs": (w.get("terrain") or {}).get("ms"), "placeLine": (p.get("drawn") or {}).get("placeLine"),
                "water": {k: (p.get("water") or {}).get(k) for k in ("reason", "spans", "rangeKm")}}

    try:
        time.sleep(3)
        activity = (srv.call("GET", "/settings")[1] or {}).get("trackActivity")
        tracking = bool((srv.call("GET", "/horizon")[1] or {}).get("flightTracking"))
        srv.call("POST", "/settings?aircraft=0")  # no live flights in the frames, no request to their source
        srv.call("POST", f"/location?lat={VL_FIX[0]:.6f}&lon={VL_FIX[1]:.6f}&accuracy=8")
        srv.call("POST", "/panorama?farHold=1")
        srv.call("POST", f"/viewlocation?source=at&lat={VL_POINT[0]}&lon={VL_POINT[1]}&height=msl:6000")
        srv.call("POST", "/horizon/switch?to=panorama", timeout=60)
        # The cap: the near land drawn, the line naming how far.
        p = pano()
        time.sleep(1)
        p = pano(0)
        out["capped"] = brief(p)
        errors.extend(panorama_height_faults(p, 6000, land_km=60, record=False))
        line = next((t for t in dev.texts(dev.nodes()) if PH_LAND.search(t)), None)
        out["capped"]["screen"] = line
        frames["land"] = dev.screencap("panorama-height-land")[0]
        if not line:
            errors.append("the far land held: no line on the screen says how far the land is drawn")
        # Released: the whole land, the line gone.
        srv.call("POST", "/panorama?farHold=0")
        p = pano()
        time.sleep(1)
        p = pano(0)
        out["whole"] = brief(p)
        errors.extend(panorama_height_faults(p, 6000))
        frames["whole"] = dev.screencap("panorama-height")[0]
        if PH_LAND.search((p.get("drawn") or {}).get("placeLine") or ""):
            errors.append(f"the whole land drawn, yet the line is {(p.get('drawn') or {}).get('placeLine')!r}")
        a, bad = _agree(srv, *VL_POINT)
        out["heights"] = {v: r.get("viewHeightM") for v, r in ((a or {}).get("readings") or {}).items() if "viewHeightM" in r}
        if set(out["heights"]) != {"viewlocation", "horizon", "panorama", "list"} or set(out["heights"].values()) != {6000}:
            errors.append(f"/agree does not have one height of 6000 m: {out['heights']}")
        if bad:
            errors.append(f"/agree undocumented {bad}")
        srv.call("POST", "/horizon/switch?to=list", timeout=60)
        time.sleep(3)
        frames["list"] = dev.screencap("panorama-height-list")[0]
        srv.call("POST", "/horizon/switch?to=panorama", timeout=60)
        for alt in (10000, 3000):
            srv.call("POST", f"/viewlocation?source=at&lat={VL_FIX[0]}&lon={VL_FIX[1] - 0.2}&radius=0&height=msl:{alt}")
            p = pano()
            deadline = time.time() + 30  # the water is worked out after the names
            while time.time() < deadline and panorama_height_faults(p, alt):
                time.sleep(1)
                p = pano(0)
            out[f"at{alt}"] = brief(p)
            errors.extend(panorama_height_faults(p, alt))
        # The cruise leg.
        srv.call("POST", "/viewlocation?source=here")
        srv.call("POST", "/settings?trackActivity=air")

        def fly(t):
            lon = PH_LEG["lon"] + PH_LEG["speed"] * t / (111195.0 * math.cos(math.radians(PH_LEG["lat"])))
            srv.call("POST", f"/location?lat={PH_LEG['lat']}&lon={lon:.6f}&accuracy=5&provider=gps&altM={PH_LEG['altM']}&bearing=90&speed={PH_LEG['speed']}")

        fly(0)
        pano()
        start = time.time()
        first = (pano(0).get("pacing") or {})
        swept, blank = [], 0
        while time.time() - start < PH_LEG["seconds"]:
            t = time.time() - start
            fly(t)
            p = pano(0)
            n = (p.get("pacing") or {}).get("fixPlaces")
            if n is not None and (not swept or n != swept[-1][1]):
                swept.append((round(t, 1), n))
            blank += not p.get("layersDrawn")
            time.sleep(max(0, 1 - (time.time() - start - t)))
        last = (p.get("pacing") or {})
        made = [t for t, _ in swept[1:]]
        most = max([sum(1 for x in made if a0 <= x < a0 + 60) for a0 in made] or [0])
        out["cruise"] = {"seconds": round(time.time() - start, 1), "placesAt": made, "mostInAMinute": most, "blankFrames": blank,
                         "sweepsRun": (last.get("sweepsRun") or 0) - (first.get("sweepsRun") or 0), "capped": (last.get("capped") or 0) - (first.get("capped") or 0),
                         "lastPlaceMs": last.get("lastPlaceMs"), "intervalMs": last.get("intervalMs"), "thresholdM": last.get("thresholdM")}
        if most > PH_PLACES_A_MINUTE:
            errors.append(f"{most} Panorama sweeps in a minute at 10,000 m, more than {PH_PLACES_A_MINUTE}")
        if len(made) < 2:
            errors.append(f"the Panorama does not follow the cruise: places at {made}")
        if blank:
            errors.append(f"{blank} seconds of the cruise with no land drawn")
    except Exception as e:  # reported like Run.step does, after the cleanup
        errors.append(f"{type(e).__name__}: {e}")
    finally:
        try:
            srv.call("POST", "/panorama?farHold=0")
            srv.call("POST", "/viewlocation?source=here")
            srv.call("POST", "/location?device=1")
            if tracking:
                srv.call("POST", "/settings?aircraft=1")
            if activity:
                srv.call("POST", f"/settings?trackActivity={activity}")
            srv.call("POST", "/horizon/switch?to=map")
            srv.call("POST", "/horizon/ui?open=0")
        except Exception as e:  # never raised over the result
            print(f"[ui] panorama-height cleanup: {type(e).__name__}: {e}", file=sys.stderr)
        if not was_running:
            dev.shell("am", "force-stop", pkg, check_ok=False)
        if not args.port:
            dev.adb("forward", "--remove", f"tcp:{port}", check_ok=False)
    return {"ok": not errors, "png": frames.get("whole"), "frames": frames, **out, "seconds": round(time.time() - t0, 1), **({"error": "; ".join(errors)} if errors else {})}
# end T532


# T533
# --- features-sky: the height control in the Horizon view and the Panorama (ADR 0085 stage 2, its specification section 2) ---
# Public places only: Paradise and the summit (VL_FIX, VL_POINT), T546's pond (SKY_WATER_POND), Everest (areas.json).
VH_ENTRIES = {"ground": "Ground", "agl": "Above ground", "msl": "Above sea level", "air": "In the air"}  # HorizonText.heightEntry
VH_NO_MAP = (27.9881, 86.925)  # Everest: outside the emulator's packs, and no other step reads a map online there (a read is kept, and then drawn aloft)
VH_IN_BAND = (3000, 3025)  # m above the sea over Paradise: 25 m apart, inside the fix's band (LookDown.sameHeight: 70 m at 1,400 m up)
VH_REFUSED = re.compile(r"^That is not a height\. Type a height such as .+FL350\.")
VH_SUN = re.compile(r"^Now in view, [\d.]+° below the level, toward [NESW]{1,3}\.$")


def view_height_faults(nodes, vl, entry, line=None):
    """T533, pure (test_android_ui.py): the faults of the height control in the semantics `nodes` against GET /viewlocation
    `vl`: its four entries drawn, only `entry` filled, the route on the same entry, the line under it matching `line` (a
    compiled pattern; None: not read)."""
    f = []
    for k, label in VH_ENTRIES.items():
        n = tagged(nodes, f"viewHeight.{k}")
        if n is None:
            f.append(f"no {label!r} entry")
        elif bool(n.get("selected")) != (k == entry):
            f.append(f"{label!r} is {'filled' if n.get('selected') else 'not filled'} at {entry}")
    got = ((vl or {}).get("height") or {}).get("entry")
    if got != entry:
        f.append(f"GET /viewlocation is at {got!r}, not {entry!r}")
    if line is not None:
        t = node_text(tagged(nodes, "viewHeightLine"))
        if not t or not line.search(t):
            f.append(f"the line under the control reads {t!r}")
    return f


def node_text(n):
    """T533, pure: a semantics node's text (`text` a string or a list), or None."""
    t = (n or {}).get("text")
    return " ".join(t) if isinstance(t, list) else t


def view_height_step(dev, args):
    """T533 (ADR 0085 stage 2), on the debug build beside the release one, the control driven by taps and typing. At Mount
    Rainier's summit in the Horizon view: Ground filled (`view-height-ground`); "In the air" tapped (`view-height-air`: 3,000 m
    above the ground, swept there); `FL350` typed under Above sea level (`view-height-level`: "About" on the place line);
    `high` typed (`view-height-refused`: the line names the forms, the height as it was). Over Paradise, two heights typed 25 m apart
    (VH_IN_BAND) keep two horizons: each swept at its own altitude, the first back with no new sweep. The Panorama's Layers panel has the
    same height (`view-height-panorama`), and GET /agree one height over the views. The sun between the level and the
    land's edge from 10,000 m reads "Now in view, ..." (`view-height-sun`, `sunAt` after the flat sunset). 3,000 m above a pond the water of
    the offline map is drawn in both views (`view-height-water-horizon`, `-panorama`); at 12,000 m over Everest, no map there, the
    line under the Water button says why (`view-height-no-water`; the elevation there from the public sources, T594: the server
    found is taken out and put back). Last the control at font 2.0 in both views
    (`view-height-font2`, `view-height-font2-panorama`). Flight tracking is off meanwhile. Always after: the font, the settings and the
    tracking back, the place let go."""
    t0 = time.time()
    pkg = debug.DEBUG_PACKAGE
    if pkg not in dev.shell("pm", "list", "packages", pkg, check_ok=False):
        return fail(f"the debug build ({pkg}) is not installed on {args.serial}: the step reads the views through debug routes")
    was_running = debug.app_pid(debug.adb_path(), args.serial, pkg) is not None
    dev.adb("emu", "geo", "fix", str(VL_FIX[1]), str(VL_FIX[0]), "1629", check_ok=False)
    dev.shell("am", "force-stop", pkg, check_ok=False)
    dev.shell("am", "start", "-W", "-a", "android.intent.action.VIEW", "-d", f"'dystopo://map?lat={VL_FIX[0]}&lon={VL_FIX[1]}&z=13'", "-n", debug.activity(pkg), timeout=60)
    port = args.port or _free_port()
    srv = DebugServer(port, args.serial)
    errors, frames, out = [], {}, {}
    before, layers, tracking = {}, {}, False
    server_was = None
    font = dev.shell("settings", "get", "system", "font_scale", check_ok=False).strip()

    def vl():
        return srv.call("GET", "/viewlocation")[1] or {}

    def clear():
        """Closes another app's "isn't responding" dialog, which covers the view (Messages after a boot)."""
        try:
            if dev.close_other_anr(dev.nodes()):
                time.sleep(1)
        except Exception:  # no dump on a busy guest: the step's own checks say what is wrong
            pass

    def frame(name):
        clear()
        return dev.screencap(f"view-height-{name}")[0]

    def tap(tag):
        clear()
        if not tap_tag_visible(dev, srv, tag):
            raise RuntimeError(f"no {tag} to tap")
        time.sleep(0.8)

    def type_height(entry, text):
        """The entry's field opened, `text` typed over what it holds, Set tapped."""
        if not tagged(sem_nodes(srv)[0], f"viewHeight.{entry}").get("selected"):
            tap(f"viewHeight.{entry}")
        tap("viewHeightField")
        dev.shell("input", "keyevent", "KEYCODE_MOVE_END")
        dev.shell("input", "keyevent", *(["KEYCODE_DEL"] * 20))
        type_text(dev, text.replace(" ", "%s"))
        tap("viewHeightSet")

    def until(entry, value=None, seconds=20):
        """GET /viewlocation once the height stands under `entry` (at `value` m)."""
        deadline = time.time() + seconds
        while True:
            v = vl()
            h = v.get("height") or {}
            if (h.get("entry") == entry and (value is None or abs((h.get("valueM") or -1e9) - value) < 0.5)) or time.time() > deadline:
                return v
            time.sleep(0.3)

    def show(tag, tries=8):
        """Scrolls the pane until the node tagged `tag` is wholly on screen."""
        for _ in range(tries):
            ns, scr = sem_nodes(srv)
            n = tagged(ns, tag)
            b = (n or {}).get("boundsPx") or [0, 0, 0, 0]
            if n is None or (b[1] >= scr[1] * 0.05 and b[3] <= scr[1] * 0.93):
                return ns
            dev.shell("input", "swipe", str(scr[0] // 2), str(scr[1] * 8 // 10), str(scr[0] // 2), str(scr[1] * 65 // 100), "400")
            time.sleep(0.8)
        return sem_nodes(srv)[0]

    def check(label, entry, line=None):
        ns = show("viewHeightLine")
        v = vl()
        errors.extend(f"{label}: {x}" for x in view_height_faults(ns, v, entry, line))
        out[label] = {"height": v.get("height"), "placeLine": v.get("placeLine"), "line": node_text(tagged(ns, "viewHeightLine"))}
        return v

    def water(view, want_reason=None, seconds=240):
        """GET /<view> `water` once it has landed at the height."""
        deadline = time.time() + seconds
        while True:
            j = _get_again(srv, f"/{view}?wait=180000", timeout=300)[1] or {}
            w = j.get("water") or {}
            if ((w.get("spans") or 0) > 0 and (w.get("drawn") or 0) > 0 and want_reason is None) or (want_reason and w.get("reason") == want_reason) or time.time() > deadline:
                time.sleep(1)
                return j
            time.sleep(1)

    try:
        time.sleep(3)
        st = settings_now(srv)
        # T594: the elevation over Everest is read online, from the public sources whatever server an earlier part left set (in
        # a sweep the debug build points at the sweep's serve --live, stopped before features-sky: "No land data here", and
        # no line for the water). As sky-agree does (T453); put back after.
        _, st_d = _get_again(srv, "/firstrun/direct")
        server_was = {"server": (st or {}).get("server") or "", "direct": bool((st_d or {}).get("enabled"))}
        out["serverFound"] = server_was
        if not _use_direct(srv):
            errors.append("the direct sources did not come into use")
        _, h0 = srv.call("GET", "/horizon")
        layers, tracking = (h0 or {}).get("layers") or {}, bool((h0 or {}).get("flightTracking"))
        pins = {k: v for k, v in SKY_WATER_PINS.items() if k not in ("horizonSun", "horizonSatellites")}
        before = {k: st.get(k) for k in pins}
        srv.call("POST", "/settings?" + "&".join(f"{k}={v}" for k, v in {**pins, "aircraft": "0"}.items()))
        srv.call("POST", f"/location?lat={VL_FIX[0]:.6f}&lon={VL_FIX[1]:.6f}&accuracy=8")
        srv.call("POST", f"/viewlocation?source=at&lat={VL_POINT[0]}&lon={VL_POINT[1]}")
        srv.call("POST", "/horizon/switch?to=horizon", timeout=60)
        srv.call("GET", "/horizon?wait=120000", timeout=180)
        time.sleep(1)
        # 1. The control at the chosen point, on the ground.
        check("ground", "ground")
        frames["ground"] = frame("ground")
        # 2. In the air: 3,000 m above the ground at one tap.
        tap("viewHeight.air")
        v = until("air", 3000)
        alt = round(((v.get("fix") or {}).get("altM")) or 0)
        out["airSweep"], bad = await_height_sweep(srv, alt)
        errors.extend(bad)
        time.sleep(1)
        check("air", "air", re.compile(r"^That is \d+ (m|ft) above sea level here\.$"))
        frames["air"] = frame("air")
        # 3. A flight level typed.
        type_height("msl", "FL350")
        until("msl", 10668)
        out["levelSweep"], bad = await_height_sweep(srv, 10668)
        errors.extend(bad)
        time.sleep(1)
        v = check("level", "msl", re.compile(r"^FL350 is about \d+ (m|ft) above sea level, \d+ (m|ft) above the ground here\.$"))
        frames["level"] = frame("level")
        if (v.get("height") or {}).get("flightLevel") != 350 or "About " not in (v.get("placeLine") or ""):
            errors.append(f"FL350 is not said with About: {v.get('placeLine')!r}")
        # The map and back: the kept place reopens at the height it was left at.
        srv.call("POST", "/horizon/switch?to=map", timeout=60)
        srv.call("POST", "/horizon/switch?to=horizon", timeout=60)
        out["reopened"] = {k: (vl().get("height") or {}).get(k) for k in ("entry", "valueM", "flightLevel")}
        if out["reopened"] != {"entry": "msl", "valueM": 10668, "flightLevel": 350}:
            errors.append(f"the map and back did not keep FL350: {out['reopened']}")
        # 4. What is no height changes nothing and names the forms.
        type_height("msl", "high")
        time.sleep(1)
        v = check("refused", "msl", VH_REFUSED)
        frames["refused"] = frame("refused")
        if abs(((v.get("height") or {}).get("valueM") or 0) - 10668) > 0.5:
            errors.append(f"a refused text changed the height: {v.get('height')}")
        # 5. Two typed heights inside the fix's band keep two horizons.
        srv.call("POST", "/location?lat=46.70&lon=-121.90&accuracy=8")  # the fix away from Paradise, so the place is a chosen one
        srv.call("POST", f"/viewlocation?source=at&lat={VL_FIX[0]}&lon={VL_FIX[1]}")
        sweeps = []
        for m in (VH_IN_BAND[0], VH_IN_BAND[1], VH_IN_BAND[0]):
            type_height("msl", f"{m} m")
            until("msl", m)
            _, bad = await_height_sweep(srv, m)
            errors.extend(bad)
            sweeps.append((srv.call("GET", "/horizon")[1] or {}).get("horizonSweeps"))
        out["inBand"] = {"heights": list(VH_IN_BAND) + [VH_IN_BAND[0]], "sweeps": sweeps}
        if None in sweeps or sweeps[1] - sweeps[0] != 1 or sweeps[2] != sweeps[1]:
            errors.append(f"heights 25 m apart do not keep two horizons: sweeps {sweeps}")
        # 6. The Panorama's panel: the same height, one in /agree.
        srv.call("POST", "/horizon/switch?to=panorama", timeout=60)
        srv.call("GET", "/panorama?wait=240000", timeout=300)
        srv.call("POST", "/panorama?layers=1")
        time.sleep(1.5)
        check("panorama", "msl", re.compile(r"^That is \d+ (m|ft) above the ground here\.$"))
        frames["panorama"] = frame("panorama")
        type_height("agl", "500 m")
        until("air", 500)
        srv.call("GET", "/panorama?wait=240000", timeout=300)
        check("panoramaTyped", "air")
        a, bad = _agree(srv, *VL_FIX)
        out["heights"] = {k: r.get("viewHeightM") for k, r in ((a or {}).get("readings") or {}).items() if "viewHeightM" in r}
        if len(out["heights"]) != 4 or None in out["heights"].values() or max(out["heights"].values()) - min(out["heights"].values()) > 1:
            errors.append(f"/agree does not have one height: {out['heights']}")
        srv.call("POST", "/panorama?layers=0")
        # 7. The sun under the level, over the land's edge, from 10,000 m, looking up.
        srv.call("POST", "/horizon?sun=1&down=0")
        srv.call("POST", f"/viewlocation?source=at&lat={VL_FIX[0]}&lon={VL_FIX[1]}&height=msl:10000")
        srv.call("POST", "/horizon/switch?to=horizon", timeout=60)
        _, bad = await_height_sweep(srv, 10000)
        errors.extend(bad)
        _, h = srv.call("GET", "/horizon")
        sunset = ((h or {}).get("sun") or {}).get("flatSunsetMs")
        line = None
        for m in BELOW_SUN_MIN if sunset else ():
            srv.call("POST", f"/horizon?peaks=0&towns=0&satellites=0&sunAt={below_sun_at(sunset, m)}")
            time.sleep(1.5)
            line = next((node_text(n) for n in sem_nodes(srv)[0] if VH_SUN.match(node_text(n) or "")), None)
            if line:
                out["sun"] = {"minutesAfterSunset": m, "line": line}
                break
        if not line:
            errors.append(f"the sun over the land's edge never read as in view (flatSunsetMs {sunset})")
        srv.call("POST", "/horizon?scroll=4000")
        time.sleep(1.5)
        frames["sun"] = frame("sun")
        out.setdefault("sun", {})["drawn"] = ((srv.call("GET", "/horizon")[1] or {}).get("drawn") or {}).get("sunNowDrawn")
        if not out["sun"]["drawn"]:
            errors.append("the sun in view under the level is not drawn")
        srv.call("POST", "/horizon?sunAt=none&peaks=1&scroll=0")
        # 8. Water at 3,000 m above a pond, from the offline map, in both views; then where no map is held.
        srv.call("POST", f"/viewlocation?source=at&lat={SKY_WATER_POND[0]}&lon={SKY_WATER_POND[1]}&radius=0&height=agl:3000")
        j = water("horizon")
        out["waterHorizon"] = {k: (j.get("water") or {}).get(k) for k in ("reason", "spans", "drawn")}
        frames["water-horizon"] = frame("water-horizon")
        srv.call("POST", "/horizon/switch?to=panorama", timeout=60)
        b, t, fov = SKY_WATER_POND_AIM
        srv.call("POST", f"/panorama?bearing={b + 16}&tilt=-30&fov=60")  # the pond clear of the zoom buttons
        j = water("panorama")
        out["waterPanorama"] = {k: (j.get("water") or {}).get(k) for k in ("reason", "spans", "drawn")}
        frames["water-panorama"] = frame("water-panorama")
        for k in ("waterHorizon", "waterPanorama"):
            if not (out[k].get("spans") or 0) > 0 or not (out[k].get("drawn") or 0) > 0:
                errors.append(f"{k} at 3,000 m above the pond: {out[k]}")
        # Set from the map, and above sea level: over ground not held yet, "above ground" stands at eye height first, where the map is read online.
        srv.call("POST", "/horizon/switch?to=map", timeout=60)
        srv.call("POST", f"/viewlocation?source=at&lat={VH_NO_MAP[0]}&lon={VH_NO_MAP[1]}&radius=0&height=msl:12000")
        srv.call("POST", "/horizon/switch?to=horizon", timeout=60)
        j = water("horizon", "aloft")
        ns = show("skyWaterLine")
        out["noWater"] = {"reason": (j.get("water") or {}).get("reason"), "line": node_text(tagged(ns, "skyWaterLine"))}
        frames["no-water"] = frame("no-water")
        if out["noWater"]["reason"] != "aloft" or not (out["noWater"]["line"] or "").startswith("In the air, water comes from downloaded maps only"):
            errors.append(f"aloft with no map, the water's line: {out['noWater']}")
        # 9. Font scale 2.0: the control in both views.
        srv.call("POST", f"/viewlocation?source=at&lat={VL_POINT[0]}&lon={VL_POINT[1]}&typed=FL350")
        dev.shell("settings", "put", "system", "font_scale", "2.0")
        time.sleep(4)
        srv.call("POST", "/horizon/switch?to=horizon", timeout=60)
        srv.call("POST", "/horizon?scroll=0")
        await_height_sweep(srv, 10668)
        time.sleep(1)
        check("font2", "msl", re.compile(r"^FL350 is about "))
        frames["font2"] = frame("font2")
        srv.call("POST", "/horizon/switch?to=panorama", timeout=60)
        srv.call("GET", "/panorama?wait=240000", timeout=300)
        srv.call("POST", "/panorama?layers=1")
        time.sleep(1.5)
        check("font2Panorama", "msl", re.compile(r"^FL350 is about "))
        frames["font2-panorama"] = frame("font2-panorama")
    except Exception as e:  # reported like Run.step does, after the cleanup
        errors.append(f"{type(e).__name__}: {e}")
    finally:
        dev.shell("settings", "put", "system", "font_scale", debug.screen_restore(args.serial, "font_scale", font), check_ok=False)  # T594
        try:
            if server_was is not None:
                _restore_server(srv, server_was)  # T594
            srv.call("POST", "/panorama?layers=0")
            srv.call("POST", "/horizon?sunAt=none&down=auto&scroll=0")
            srv.call("POST", "/viewlocation?source=here")
            srv.call("POST", "/location?device=1")
            srv.call("POST", "/horizon/switch?to=map")
            srv.call("POST", "/horizon/ui?open=0")
            on = "&".join(f"{k}={1 if layers[k] else 0}" for k in ("sun", "peaks", "towns", "satellites") if isinstance(layers.get(k), bool))
            if on:
                srv.call("POST", f"/horizon?{on}")
            sets = "&".join(f"{k}={sky_water_value(k, v)}" for k, v in before.items() if v is not None and not isinstance(v, (dict, list)))
            if sets or tracking:
                srv.call("POST", f"/settings?{sets}{'&' if sets and tracking else ''}{'aircraft=1' if tracking else ''}")
        except Exception as e:  # never raised over the result
            print(f"[ui] view-height cleanup: {type(e).__name__}: {e}", file=sys.stderr)
        if not was_running:
            dev.shell("am", "force-stop", pkg, check_ok=False)
        if not args.port:
            dev.adb("forward", "--remove", f"tcp:{port}", check_ok=False)
    return {"ok": not errors, "png": frames.get("air"), "frames": frames, **out, "seconds": round(time.time() - t0, 1), **({"error": "; ".join(errors)} if errors else {})}
# end T533


# T535: the Horizon view's Satellites layer (the GNSS screen), which no other step opened.
# --- features-sky: gnss --------------------------------------------------------------------------------------------------
# What the step pins, so no clock and no fix changes the frames: the Satellites layer on, the Peaks, Sun and Towns off
# (Flights hidden while Flight tracking is on), North up, the map's day style. All put back after.
GNSS_PINS = {"horizonSatellites": "1", "horizonPeaks": "0", "horizonSun": "0", "horizonTowns": "0", "skyPlot": "north", "night": "off"}


def gnss_faults(rows):
    """T535, pure: the faults of the gnss step's frames. Each row: `label`, `case`, `want` (the count
    the plot's "Hearing 0 of N satellites" line says, or None for no line) and `drawn` (`GET /gnss` `drawn`). A list."""
    faults = []
    for r in rows:
        d = r.get("drawn") or {}
        if not d.get("layer"):
            faults.append(f"{r.get('label')}: the Satellites layer did not draw ({d})")
        elif d.get("unheard") != r.get("want"):
            faults.append(f"{r.get('label')}: case {r.get('case')} drew unheard {d.get('unheard')!r}, wanted {r.get('want')!r} (of {d.get('satellites')} drawn)")
    return faults


def gnss_step(dev, args):
    """T535: on the debug build (the pins in GNSS_PINS), the Horizon view's Satellites layer fed synthetic statuses
    (`POST /gnss?case=`): `unheard`, thirty listed and none heard, the plot's "Hearing 0 of 30 satellites" line and the
    numbers clear of the ring labels and N (frame `gnss`); then `open`, every satellite heard and no line (`gnss-open`).
    `GET /gnss` `drawn.unheard` read for each. Always after: the phone's own status, the view closed, the settings as
    found, the debug build stopped if it was not running."""
    t0 = time.time()
    pkg = debug.DEBUG_PACKAGE
    if pkg not in dev.shell("pm", "list", "packages", pkg, check_ok=False):
        return fail(f"the debug build ({pkg}) is not installed on {args.serial}: the step feeds the plot through debug routes")
    exe = debug.adb_path()
    was_running = debug.app_pid(exe, args.serial, pkg) is not None
    lat, lon = PARADISE
    dev.shell("am", "force-stop", pkg, check_ok=False)
    dev.shell("am", "start", "-W", "-a", "android.intent.action.VIEW", "-d", f"'dystopo://map?lat={lat}&lon={lon}&z=12'", "-n", debug.activity(pkg), timeout=60)
    port = args.port or _free_port()
    srv = DebugServer(port, args.serial)
    errors, rows, frames = [], [], {}
    before = {}

    def look(label, case, want):
        code, j = srv.call("POST", f"/gnss?case={case}")
        if code != 200:
            raise RuntimeError(f"case {case} was refused ({code}): {str(j)[:200]}")
        drawn = {}
        deadline = time.time() + 20
        while time.time() < deadline:  # the next composition notes what it drew
            time.sleep(1.0)
            drawn = (_get_again(srv, "/gnss")[1] or {}).get("drawn") or {}
            if drawn.get("unheard") == want and drawn.get("satellites"):
                break
        time.sleep(1.0)  # the frame that draws it
        frames[label] = dev.screencap(label)[0]
        rows.append({"label": label, "case": case, "want": want,
                     "drawn": {k: drawn.get(k) for k in ("layer", "satellites", "tracked", "used", "unheard", "orientation", "rotationDeg")}})

    try:
        time.sleep(3)
        st = settings_now(srv)
        pins = dict(GNSS_PINS)
        if st.get("aircraft") in (True, "1", 1) and st.get("mapFlights") not in (False, "0", 0):
            pins["mapFlights"] = "0"
        before = {k: st.get(k) for k in pins}
        code, r = srv.call("POST", "/settings?" + "&".join(f"{k}={v}" for k, v in pins.items()))
        if code != 200:
            raise RuntimeError(f"the pins were refused ({code}): {str(r)[:200]}")
        srv.call("POST", "/gnss/ui?open=1", timeout=60)
        look("gnss", "unheard", 30)
        look("gnss-open", "open", None)
        errors.extend(gnss_faults(rows))
    except Exception as e:  # reported like Run.step does, after the cleanup
        errors.append(f"{type(e).__name__}: {e}")
    finally:
        try:
            srv.call("POST", "/gnss?clear=1")
            srv.call("POST", "/gnss/ui?open=0")
            sets = "&".join(f"{k}={sky_water_value(k, v)}" for k, v in before.items() if v is not None and not isinstance(v, (dict, list)))
            if sets:
                srv.call("POST", f"/settings?{sets}")
        except Exception as e:  # never raised over the result
            print(f"[ui] gnss cleanup: {type(e).__name__}: {e}", file=sys.stderr)
        if not was_running:
            dev.shell("am", "force-stop", pkg, check_ok=False)
        if not args.port:
            dev.adb("forward", "--remove", f"tcp:{port}", check_ok=False)
        if f"package:{PACKAGE}" in dev.shell("pm", "list", "packages", PACKAGE, check_ok=False).split():
            open_map(dev, *PARADISE, 13)
    return {"ok": not errors, "png": frames.get("gnss"), "frames": frames, "rows": rows, "seconds": round(time.time() - t0, 1),
            **({"error": "; ".join(errors)} if errors else {})}
# end T535


# T541
# --- features, route-fit on its side: the route clear of the card at the side it stands (T518's follow-up) ------------------
# Called by route_fit_step: the phone on its side, the drive (RS_DRIVE) planned with the route card open (`fits`
# `drive-landscape`), then navigation on the short Rainier walk started and the drive planned again, whose fit runs with the
# navigation card at the start side, at the phone's own display size and font scale 1.0 (`drive-landscape-nav`) and at font 2.0
# on a large display size, RF_LARGE_DP wide upright (`drive-landscape-nav-large`: the columns leave no 160 dp between them there,
# and before T541 the route was framed under the card). `GET /route` `ui.lastFit.landed.boxPx`, the whole line's box on the
# screen, must not meet the card's rectangle in `GET /layout`. Frames `route-fit-<name>`; the rotation, the font scale and the
# display size are put back.
RF_LARGE_DP = 332  # the display size at which the navigation card and the chips leave under 160 dp between them


def fit_box_clear(fit, elements, name, prev_at=None):
    """T541, pure (test_android_ui.py): the faults of a landed `fit` (`GET /route` `ui.lastFit`) against the drawn element
    `name` of `GET /layout`'s `elements`: no landing, no such element drawn, or the line's box over its rectangle. T557: a
    fit no newer than the one stamped `prev_at` (`_rf_fit` gives the last seen when it times out, and that one has landed),
    and one whose box is not inside its own frame (`landed.inView`), which off the screen also meets no card."""
    if ((fit or {}).get("atMs") or 0) <= (prev_at or 0) and prev_at is not None:
        return [f"no new fit: the last is still the one of before the plan (via {(fit or {}).get('via')}, atMs {(fit or {}).get('atMs')})"]
    landed = (fit or {}).get("landed") or {}
    box = landed.get("boxPx")
    if not box:
        return ["the fit did not land"]
    if landed.get("inView") is not True:
        return [f"the route's box {box} is not inside the fit's frame {landed.get('framePx')} (inView {landed.get('inView')})"]
    r = next((e.get("rectPx") for e in elements or [] if e.get("name") == name and e.get("rectPx") and e.get("state") != "hidden"), None)
    if not r:
        return [f"no {name} drawn"]
    return [f"the route's box {box} is over {name} {r}"] if box[0] < r[2] and r[0] < box[2] and box[1] < r[3] and r[1] < box[3] else []


def rf_landscape(dev, srv, out, errors, width_px):
    """T541: the route's fit on the phone's side with the route card, then the navigation card, open (the block's comment)."""
    before = {k: dev.shell("settings", "get", "system", k, check_ok=False).strip() for k in ("user_rotation", "accelerometer_rotation")}

    def fit_drive(name, card):
        prev = _rf_last_fit(srv).get("atMs") or 0  # T557: 0, not None, so a fit is always asked to be newer
        _n, a, b, mode = RS_DRIVE
        code, r = srv.call("POST", f"/route?from={a[0]},{a[1]}&to={b[0]},{b[1]}&mode={mode}&wait=240000", timeout=300)
        if code != 200:
            errors.append(f"{name}: POST /route {code} {str(r)[:200]}")
            return
        fit = _rf_fit(srv, "plan", prev)
        time.sleep(1.0)
        _, lay = srv.call("GET", "/layout", timeout=60)
        els = (lay or {}).get("elements") or []
        faults = fit_box_clear(fit, els, card, prev)
        landed = fit.get("landed") or {}
        out["fits"][name] = {"card": next((e.get("rectPx") for e in els if e.get("name") == card), None), "box": landed.get("boxPx"),
                             "ends": landed.get("endsPx"), "paddingPx": fit.get("paddingPx"), "beside": fit.get("beside"),
                             "inView": landed.get("inView"), "zoom": landed.get("zoom"), "hits": faults}
        out["frames"][name] = dev.screencap(f"route-fit-{name}")[0]
        errors.extend(f"{name}: {f}" for f in faults)

    try:
        srv.call("POST", "/route/clear")
        _nl_rotate(dev, 1)
        fit_drive("drive-landscape", "planningCard")
        srv.call("POST", "/route/clear")
        _n, a, b, mode = RS_WALK_RAINIER
        srv.call("POST", f"/location?lat={a[0]}&lon={a[1]}&speed=0&accuracy=5&alt=1650")
        code, r = srv.call("POST", f"/route?from={a[0]},{a[1]}&to={b[0]},{b[1]}&mode={mode}&wait=240000", timeout=300)
        if code == 200:
            code, r = srv.call("POST", "/nav/start?route=current", timeout=60)
        if code != 200:
            errors.append(f"landscape: navigation on the walk did not start: {code} {str(r)[:200]}")
            return
        time.sleep(2.0)
        fit_drive("drive-landscape-nav", "navigationCard")
        _rs_config(dev, 2.0, int(round(width_px * 160 / RF_LARGE_DP)))
        fit_drive("drive-landscape-nav-large", "navigationCard")
    finally:
        srv.call("POST", "/nav/stop", timeout=60)
        srv.call("POST", "/route/clear")
        _rs_config(dev, 1.0, None)
        for k in ("user_rotation", "accelerometer_rotation"):
            v = before[k] if before[k] not in ("", "null") else "0"
            dev.shell("settings", "put", "system", k, v, check_ok=False)
        time.sleep(4)
# end T541


# T534
# --- features-sky: sky-first-second ---------------------------------------------------------------------------------------
# (label, view, looking down, altitude m, where to, the move while open): the fix at Paradise, the view left, the fix moved, the view opened again.
# The `-open` ones are opened again at Paradise and the fix moved at once, the view staying open. 3.6 km on: within the ground's
# stand-in reach (5 km); 15 km on: within it aloft (50 km); 75 km on (Mount St. Helens): past it aloft too.
SFS_NEAR = (46.8100, -121.7700)
SFS_FAR = (46.9145, -121.6425)
SFS_BEYOND = (46.1912, -122.1944)
SFS_CASES = (("up", "horizon", 0, None, SFS_NEAR, False), ("down", "horizon", 1, 5000, SFS_FAR, False),
             ("panorama", "panorama", 0, None, SFS_NEAR, False), ("up-open", "horizon", 0, None, SFS_NEAR, True),
             ("panorama-open", "panorama", 0, None, SFS_NEAR, True), ("down-beyond-open", "horizon", 1, 5000, SFS_BEYOND, True))
SFS_UNREAD = (46.70, -121.90)
SFS_BACK = (46.7700, -121.7000)  # 3.3 km from Paradise, where no other case sweeps: its own land, held, would answer `return` at once
SFS_AIR_REACH_M = 50000  # SweepPacing.STAND_IN_ALOFT_M
SFS_OWN_M = 2000  # nearer than this the land may be the place's own (LookDown.moveThresholdM: 30 % of the height above the ground)
SFS_LINE = re.compile(r"^FL350 is about \d+ (m|ft) above sea level, \d+ (m|ft) above the ground here\.$")


def first_second_brief(frames):
    """T534, pure (test_android_ui.py): `firstFrames` in short: how many, the first one's land and water, how long land swept
    more than 1 km from the view's place stayed (`oldUntilMs`, None: never drawn; `replaced` whether it went within the frames)."""
    old = [f for f in frames if (f.get("fromM") or 0) > 1000]
    return {"frames": len(frames), "firstMs": frames[0]["ms"] if frames else None, "firstFromM": frames[0].get("fromM") if frames else None,
            "firstWaterSpans": frames[0].get("waterSpans") if frames else None, "namesFromM": max((f.get("namesFromM") or 0 for f in frames), default=0), "oldUntilMs": old[-1]["ms"] if old else None,
            "replaced": bool(old) and any(f["ms"] > old[-1]["ms"] and f.get("fromM") is not None for f in frames)}


def first_second_faults(label, view, frames, moved_open=False, stands=True, opened=None):
    """T534, pure (the owner, 2026-12-22: empty, then the right land): what no first second may show. No frame noted; water with no
    land under it; opened after a move, another place's land or names. `moved_open`, opened where it was and moved while open:
    its own land missing from the first frame; where the stand-in reaches (`stands`) a later frame without land; land swept
    past the 50 km a stand-in may ever reach. `opened`: the view's `openings` before and after, for a view opened again in place:
    no more of them, and `frames` are an earlier opening's."""
    f = []
    if opened and not (opened[1] or 0) > (opened[0] or 0):
        f.append(f"{label}: not taken for an opening")
    if not frames:
        f.append(f"{label}: no first frames noted")
    far, names = (max((x.get(k) or 0 for x in frames), default=0) for k in ("fromM", "namesFromM"))
    if not moved_open:
        if far > SFS_OWN_M:
            f.append(f"{label}: opened after a move, land swept {far} m away drawn")
        if names > SFS_OWN_M:
            f.append(f"{label}: opened after a move, names read {names} m away drawn")
    else:
        if frames and (not frames[0].get("land") or (frames[0].get("fromM") or 0) > SFS_OWN_M):
            f.append(f"{label}: opened where it was, its own land not in the first frame")
        if stands and any(not x.get("land") for x in frames[1:]):
            f.append(f"{label}: blank while open and moving")
        if far > SFS_AIR_REACH_M:
            f.append(f"{label}: land swept {far} m away drawn, past {SFS_AIR_REACH_M} m")
    if any(x.get("waterSpans") and not x.get("land") for x in frames):
        f.append(f"{label}: water drawn with no land")
    return f


def sky_first_second_step(dev, args):
    """T534 (the owner, 2026-12-02: "the first second of display is weird. Some very old cached data?"), on the debug build. Each
    of SFS_CASES: the view open at Paradise until its land is swept there, left for the map, the fix moved, the view opened
    again (or opened again first and moved while open): `firstFrames` of GET /horizon or /panorama says how far away the land each frame draws was swept (`fromM`) and its
    water (`waterSpans`), and the same of its names (`namesFromM`); a frame `sky-first-second-<label>` as soon as it is up. Another place's land, names or water after an
    opening fails the step, as does an open view that blanks (`first_second_faults`); then its own land must come. The same after "Back to here" from a chosen place in the air
    (`back-here`) and after the app was left for the home screen and brought back (`return`). Then T533's note: at Mount Rainier's summit at FL350, the font changed to 2.0 before the view
    ever swept there, the line under the height field says the height above the ground there, as GET /viewlocation does (`sky-first-second-height`). Always after: the
    font, the settings, the look and the tracking back, the place let go."""
    t0 = time.time()
    pkg = debug.DEBUG_PACKAGE
    if pkg not in dev.shell("pm", "list", "packages", pkg, check_ok=False):
        return fail(f"the debug build ({pkg}) is not installed on {args.serial}: the step reads the views through debug routes")
    was_running = debug.app_pid(debug.adb_path(), args.serial, pkg) is not None
    dev.shell("am", "force-stop", pkg, check_ok=False)
    dev.shell("am", "start", "-W", "-a", "android.intent.action.VIEW", "-d", f"'dystopo://map?lat={PARADISE[0]}&lon={PARADISE[1]}&z=13'", "-n", debug.activity(pkg), timeout=60)
    port = args.port or _free_port()
    srv = DebugServer(port, args.serial)
    errors, frames, out = [], {}, {}
    before, layers, tracking = {}, {}, False
    font = dev.shell("settings", "get", "system", "font_scale", check_ok=False).strip()

    def fix(at, alt):
        srv.call("POST", f"/location?lat={at[0]}&lon={at[1]}&accuracy=8" + (f"&altM={alt}" if alt else ""))

    def settled(view, at, seconds=300):
        """Waits until the view draws land swept at [at]."""
        deadline = time.time() + seconds
        while time.time() < deadline:
            _, j = _get_again(srv, f"/{view}?wait=60000", timeout=180)
            j = j or {}
            if view == "horizon":
                d = (j.get("look") or {}).get("sweptFromViewM")
                if d is not None and d < 100 and j.get("horizon"):
                    return True
            elif any(k.get("fix") and k.get("steps") and abs(k["lat"] - at[0]) < 1e-3 and abs(k["lon"] - at[1]) < 1e-3 for k in (j.get("kept") or [])[:1]):
                return True
            time.sleep(1)
        return False

    try:
        time.sleep(3)
        st = settings_now(srv)
        _, h0 = srv.call("GET", "/horizon")
        layers, tracking = (h0 or {}).get("layers") or {}, bool((h0 or {}).get("flightTracking"))
        before = {k: st.get(k) for k in SKY_WATER_PINS}
        srv.call("POST", "/settings?" + "&".join(f"{k}={v}" for k, v in {**SKY_WATER_PINS, "aircraft": "0"}.items()))
        for label, view, down, alt, to, moved_open in SFS_CASES:
            srv.call("POST", f"/horizon?down={down}")
            fix(PARADISE, alt)
            time.sleep(1)
            srv.call("POST", f"/horizon/switch?to={view}", timeout=60)
            if not settled(view, PARADISE):
                errors.append(f"{label}: no land swept at Paradise in 300 s")
                continue
            time.sleep(3)  # its names and its water
            srv.call("POST", "/horizon/switch?to=map", timeout=60)
            fix(PARADISE if moved_open else to, alt)
            time.sleep(1)
            srv.call("POST", f"/horizon/switch?to={view}", timeout=60)
            if moved_open:
                fix(to, alt)
            frames[label] = dev.screencap(f"sky-first-second-{label}")[0]
            time.sleep(3)
            _, j = _get_again(srv, f"/{view}")
            ff = (((j or {}).get("drawn") or {}) if view == "horizon" else (j or {})).get("firstFrames") or []
            out[label] = first_second_brief(ff)
            errors.extend(first_second_faults(label, view, ff, moved_open, stands=to != SFS_BEYOND))
            if to != SFS_BEYOND and not settled(view, to):  # St. Helens is outside the Rainier pack
                errors.append(f"{label}: its own land not swept in 300 s")
            srv.call("POST", "/horizon/switch?to=map", timeout=60)
        # Two more openings, the view on screen all along. "Back to here": from a chosen place in the air, the fix 15 km off.
        def openings():
            return (((_get_again(srv, "/horizon")[1] or {}).get("drawn")) or {}).get("openings")

        def again(label, was):
            time.sleep(3)
            _, j = _get_again(srv, "/horizon")
            ff = ((j or {}).get("drawn") or {}).get("firstFrames") or []
            out[label] = first_second_brief(ff)
            errors.extend(first_second_faults(label, "horizon", ff, opened=(was, ((j or {}).get("drawn") or {}).get("openings"))))

        t1 = time.time()
        fix(SFS_NEAR, 5000)
        srv.call("POST", f"/horizon/ui?lat={SFS_FAR[0]}&lon={SFS_FAR[1]}&altM=5000&down=1", timeout=60)
        _, j = _get_again(srv, "/horizon?wait=60000", timeout=180)
        if not (j or {}).get("horizon"):
            errors.append("back-here: no land swept at the chosen place")
        time.sleep(2)
        was = openings()
        srv.call("POST", "/horizon/ui?back=1", timeout=60)
        again("back-here", was)
        # The app left for the home screen with the view open, the fix moved, the app brought back.
        srv.call("POST", "/horizon?down=0")
        fix(PARADISE, None)
        if not settled("horizon", PARADISE):
            errors.append("return: no land swept at Paradise in 300 s")
        was = openings()
        dev.shell("input", "keyevent", "KEYCODE_HOME")
        stopped = time.time() + 20
        while time.time() < stopped and ((srv.call("GET", "/debug/cpu")[1] or {}).get("foreground") or {}).get("started") is not False:
            time.sleep(1)
        fix(SFS_BACK, None)
        dev.shell("am", "start", "-W", "-n", debug.activity(pkg), timeout=60)
        again("return", was)
        out["againSeconds"] = round(time.time() - t1, 1)
        srv.call("POST", "/horizon/switch?to=map", timeout=60)
        # T533's note: the control first drawn with no ground known here, then the sweep's.
        # The fix where no ground was read: neither place's is held.
        srv.call("POST", "/horizon?down=auto")
        fix(SFS_UNREAD, None)
        srv.call("POST", f"/viewlocation?source=at&lat={VL_POINT[0]}&lon={VL_POINT[1]}&typed=FL350")
        dev.shell("settings", "put", "system", "font_scale", "2.0")
        time.sleep(4)
        srv.call("POST", "/horizon/switch?to=horizon", timeout=60)
        _, bad = await_height_sweep(srv, 10668)
        errors.extend(bad)
        time.sleep(2)
        out["heightLine"] = node_text(tagged(sem_nodes(srv)[0], "viewHeightLine"))
        for _ in range(16):  # the line on screen for the frame
            ns, scr = sem_nodes(srv)
            b = (tagged(ns, "viewHeightLine") or {}).get("boundsPx") or [0, 0, 0, 0]
            if b[3] > b[1] and b[3] <= scr[1] * 0.9:
                break
            dev.shell("input", "swipe", str(scr[0] // 2), str(scr[1] * 8 // 10), str(scr[0] // 2), str(scr[1] * 73 // 100), "900")
            time.sleep(0.8)
        frames["height"] = dev.screencap("sky-first-second-height")[0]
        out["heightLineRoute"] = (((srv.call("GET", "/viewlocation")[1] or {}).get("height")) or {}).get("line")
        if not SFS_LINE.search(out["heightLine"] or "") or out["heightLine"] != out["heightLineRoute"]:
            errors.append(f"the line under the height field reads {out['heightLine']!r}, GET /viewlocation {out['heightLineRoute']!r}")
    except Exception as e:  # reported like Run.step does, after the cleanup
        errors.append(f"{type(e).__name__}: {e}")
    finally:
        dev.shell("settings", "put", "system", "font_scale", font if re.match(r"^\d", font) else "1.0", check_ok=False)
        try:
            srv.call("POST", "/horizon?down=auto")
            srv.call("POST", "/viewlocation?source=here")
            srv.call("POST", "/location?device=1")
            srv.call("POST", "/horizon/ui?open=0")
            on = "&".join(f"{k}={1 if layers[k] else 0}" for k in ("sun", "peaks", "towns", "satellites") if isinstance(layers.get(k), bool))
            if on:
                srv.call("POST", f"/horizon?{on}")
            sets = "&".join(f"{k}={sky_water_value(k, v)}" for k, v in before.items() if v is not None and not isinstance(v, (dict, list)))
            if sets or tracking:
                srv.call("POST", f"/settings?{sets}{'&' if sets and tracking else ''}{'aircraft=1' if tracking else ''}")
        except Exception as e:  # never raised over the result
            print(f"[ui] sky-first-second cleanup: {type(e).__name__}: {e}", file=sys.stderr)
        if not was_running:
            dev.shell("am", "force-stop", pkg, check_ok=False)
        if not args.port:
            dev.adb("forward", "--remove", f"tcp:{port}", check_ok=False)
    return {"ok": not errors, "png": frames.get("up"), "frames": frames, **out, "seconds": round(time.time() - t0, 1), **({"error": "; ".join(errors)} if errors else {})}
# end T534


if __name__ == "__main__":
    main()
