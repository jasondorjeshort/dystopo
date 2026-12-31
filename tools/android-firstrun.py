"""First run of a release install, driven like a user (T79): taps and typing through adb, nothing else.

    python -I tools/android-firstrun.py --serial emulator-5652 --server http://192.168.1.20:9021 [--apk <apk>]
                                        [--lat 46.786 --lon -121.736] [--import out/rainier-dem.pmtiles,out/rainier-outdoors.pmtiles]
                                        [--choose-pack rainier] [--font-scale 2.0] [--out out/firstrun]

The release build has no debug routes, so this script only uses what a person on the phone has: it finds
on-screen text with `uiautomator dump` (Compose text is in the accessibility tree), taps with `adb shell
input tap`, types with `adb shell input text`, and judges the map from `adb exec-out screencap` PNGs.
Every screenshot is saved under --out: look at them.
T185: every capture goes through Device.capture, which checks the exit code and the bytes (a whole PNG, or a raw
frame whose length matches its header), retries a bad one after 0.5, 1, 2 and 4 s and never writes an empty file;
the report's `captureRetries` says how many retries fired (with `captureRetryReasons`).

Flow (each step is one entry in the JSON report, with the screenshot it took):
  install     uninstall the app, install --apk (default: the release split for the device's ABI), no pack,
              no glyphs, no sprites, no permissions granted in advance
  location    `adb emu geo fix` at --lat/--lon (the emulator's GPS; default Paradise, Mount Rainier)
  launch      start the app; answer the location dialog with "While using the app"
  card        the first-run card shows ("No map on this phone yet")
  choices     T220: every choice of the card with its sentence, scrolling the card when the font scale outgrows the
              screen, each page a screenshot (`labels`, `sentences`, `pngs`, `missing`, `scrolls`)
  settings    tap Settings, type --server into Settings > Sources, Save; the sheet must say "Connected: N maps" ("N packs" before T237)
  test        tap Test; again "Connected: N maps on <server>" (N is reported)
  choices-server  T220: close Settings; the same with a server set, "Choose from server" among them
  download    tap "Download the map around me"; wait until the card is gone and the area is on the map (T589: an area
              of tiles, up to --timeout seconds)
  choose      T220, with --choose-pack instead of download: tap "Choose from server", Download on that pack's row, wait
              for it to be installed, Close; the card is gone (the server builds nothing)
  map         raw frames (`screencap` without -p, T105) until contour brown covers at least --contour-min of the map
              area (the rule tools/android-release.ps1 uses: contours #8c5523 over paper or hillshade) and the screen
              holds still for 2 s; the settled frame is saved as a PNG
With --import (files on the host): uninstall and install again, push the files to the phone's Download folder,
tap "Import" on the card ("Import pack files" before T237), pick them in the system file picker, and wait for the map the same way
(`import` and `import-map` steps). Exit 0 when every step passed; one JSON object on stdout.

T220, --font-scale: the system font scale for the whole run (`settings put system font_scale`), put back at the end;
`fontScale` and `fontScaleBefore` in the report. --until stops after a step, so the card alone at 2.0 is
`--font-scale 2.0 --until choices-server` (server) or `--direct --font-scale 2.0 --until show-rainier`.

T80, --direct (no --server): the release install with no server and no pack reads the public sources itself.
  install          fresh install (network on)
  show-rainier     geo fix at Rainier, launch, the card and its choices (T220), "Just look at the map": seconds from the tap, by raw frames
                   (T105), to the first contours (`firstContoursS`: MapLibre's coarse fallback lines count), to the
                   view's own lines (`fullContoursS`: the first frame with half the settled contour share) and to a
                   screen that then holds still for 5 s (`settledS`); a settle over --direct-budget (90 s) fails the
                   step. PNGs of those three frames only.
  show-mont-blanc  the same at Mont Blanc (Copernicus and swissALTI3D) after a restart (the card is back)
  mobile-data      T83 (no Wi-Fi gates): wifi off, mobile data on, "Just look at the map" at Paradise renders from
                   the sources, and no screen text asks for Wi-Fi or mentions mobile data; wifi back on
  download         "Download the map around me" at --download-at: an area of tiles from the public sources
  offline          wifi and mobile data off, restart: the downloaded place renders with contours; network back on
"""
import argparse
import importlib.util
import json
import os
import re
import struct
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
import zlib

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.dirname(HERE)


def _load(name, file):
    spec = importlib.util.spec_from_file_location(name, os.path.join(HERE, file))
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


debug = _load("android_debug", "android_debug.py")
check = _load("android_check", "android-check.py")  # decode_png, changed_share
PACKAGE = debug.RELEASE_PACKAGE  # T303: the release build, driven by taps (the ids live in android_debug.py)
ACTIVITY = debug.activity(PACKAGE)


PNG_SIGNATURE = b"\x89PNG\r\n\x1a\n"
CAPTURE_WAITS = (0.5, 1, 2, 4)  # T185: seconds before each retry of a capture that came back empty, cut short or failed
RAW_BYTES_PER_PIXEL = {1: 4, 2: 4, 3: 3, 4: 2}  # Android PixelFormat: RGBA_8888, RGBX_8888, RGB_888, RGB_565
# T185: every capture of this process (a part of android-ui.py is one process): how many retries fired and why.
CAPTURE_STATS = {"captures": 0, "retries": 0, "failures": 0, "reasons": []}


def capture_report():
    """T185: the report fields of CAPTURE_STATS: `captureRetries` always, the reasons and failures when there were any."""
    st = CAPTURE_STATS
    return {"captureRetries": st["retries"], **({"captureRetryReasons": st["reasons"]} if st["reasons"] else {}),
            **({"captureFailures": st["failures"]} if st["failures"] else {})}


class CaptureError(RuntimeError):
    """A screen capture that was still empty, short or failing after every retry (the message names each attempt)."""


def png_problem(raw):
    """None for a whole PNG; otherwise what is wrong: empty, not a PNG, or cut short (no IEND chunk at the end)."""
    if not raw:
        return "empty"
    if raw[:8] != PNG_SIGNATURE:
        return f"not a PNG ({len(raw)} bytes, starting {raw[:8]!r})"
    if len(raw) < 20 or raw[-8:-4] != b"IEND":
        return f"cut short ({len(raw)} bytes, no IEND chunk at the end)"
    return None


def raw_problem(raw):
    """None for a raw `screencap` whose length matches its header (width x height x bytes per pixel plus a 12 or 16 byte
    header); otherwise what is wrong. A pixel format this table does not know passes: raw_raster refuses it and
    Device.frame falls back to PNG frames, without retrying a capture that was fine."""
    if not raw:
        return "empty"
    if len(raw) < 16:
        return f"short ({len(raw)} bytes, less than a header)"
    w, h, fmt = struct.unpack_from("<III", raw, 0)
    if not (0 < w <= 20000 and 0 < h <= 20000):
        return f"bad header ({w}x{h}, format {fmt}, {len(raw)} bytes)"
    bpp = RAW_BYTES_PER_PIXEL.get(fmt)
    if bpp and len(raw) - w * h * bpp not in (12, 16):
        return f"cut short ({len(raw)} bytes for {w}x{h} at {bpp} bytes a pixel)"
    return None


class Device:
    def __init__(self, serial, out, exe=None, run=None, sleep=None):
        self.exe = exe or debug.adb_path()
        if not self.exe:
            raise SystemExit("adb not found (ANDROID_HOME)")
        self.serial = serial
        self.out = out
        self.shots = 0
        self.dismissed = []  # other apps' ANR dialogs closed (close_other_anr)
        self.run = run or debug.run_bounded  # T185: the tests pass a fake adb here; T191: every wait bounded
        self.sleep = sleep or time.sleep
        self.raw_frames = True  # False once the device's raw format turned out to be one raw_raster cannot read
        self.capture_retries = 0
        self.captured_at = None  # time.time() when the last good capture was started
        self.fix = None  # T295: the last (lat, lon) sent with `adb emu geo fix`, for a frame's sidecar; never written
        self.endpoints = {}  # T295: {app pid: (debug port, token) or None}, for a frame's GET /camera

    def adb(self, *args, timeout=120, check_ok=True):
        if args[:3] == ("emu", "geo", "fix") and len(args) >= 5:  # T295: geo fix <lon> <lat> [alt]
            try:
                self.fix = (float(args[4]), float(args[3]))
            except ValueError:
                pass
        code, text = debug.adb(self.exe, self.serial, *args, timeout=timeout)
        if check_ok and code != 0:
            raise RuntimeError(f"adb {' '.join(args)}: {text.strip()[:300]}")
        return text

    def shell(self, *args, **kw):
        return self.adb("shell", *args, **kw)

    def capture(self, png=True, timeout=60):
        """T185: the bytes of one `adb exec-out screencap` (`-p` for a PNG, else raw), checked: the exit code, then the PNG
        signature and IEND (png_problem) or the raw header against the length (raw_problem). On the second PC a capture
        right after a fresh install came back empty, and one under a parallel build cut short, so a bad capture is
        retried after 0.5, 1, 2 and 4 s (CAPTURE_WAITS), each attempt's code and stderr logged to stderr, and counted in
        CAPTURE_STATS (the parts' `captureRetries`). When every attempt failed, raises CaptureError naming them all."""
        cmd = [self.exe, "-s", self.serial, "exec-out", "screencap"] + (["-p"] if png else [])
        kind = "screencap -p" if png else "screencap (raw)"
        attempts = []
        CAPTURE_STATS["captures"] += 1
        for i, wait in enumerate((0,) + CAPTURE_WAITS):
            if wait:
                self.capture_retries += 1
                CAPTURE_STATS["retries"] += 1
                self.sleep(wait)
            t = time.time()
            try:
                p = self.run(cmd, capture_output=True, timeout=timeout)
                code, raw, err = p.returncode, p.stdout or b"", p.stderr or b""
            except subprocess.TimeoutExpired:
                code, raw, err = None, b"", f"no answer within {timeout} s".encode()
            problem = (f"exit {code}" if code != 0 else None) or (png_problem(raw) if png else raw_problem(raw))
            if problem is None:
                self.captured_at = t
                return raw
            stderr = err.decode("utf-8", "replace").strip()[:200]
            attempts.append(f"{i + 1}: {problem}" + (f" ({stderr})" if stderr else ""))
            if len(CAPTURE_STATS["reasons"]) < 20:
                CAPTURE_STATS["reasons"].append(f"{kind} {attempts[-1]}")
            print(f"[capture] {self.serial} {kind} attempt {attempts[-1]}", file=sys.stderr)
        CAPTURE_STATS["failures"] += 1
        raise CaptureError(f"{kind} on {self.serial} failed {len(attempts)} times: " + "; ".join(attempts))

    def screencap(self, name):
        """The screen as the next numbered PNG under --out; (path, bytes). Never writes an empty or partial file: the
        capture is checked (and retried) first, and a capture that never came good raises CaptureError instead."""
        raw = self.capture(png=True)
        self.shots += 1
        path = os.path.join(self.out, f"{self.shots:02d}-{name}.png")
        with open(path, "wb") as f:
            f.write(raw)
        self.place(path)
        return path, raw

    def place(self, path):
        """T295: the frame's sidecar (android-check.py's write_place): the area the debug build's camera shows, or the
        area of the fix the part set; a name, never a coordinate."""
        check.write_place(path, *check.device_place(self.exe, self.serial, self.fix, self.endpoints))

    def frame(self):
        """T105 (T88's follow-up): (time grabbed, Raster) from a raw `screencap` (no -p): no PNG encoding on the device
        and none to decode here, so a frame takes a fraction of a second instead of 1 to 4 s and its time is the
        moment it was grabbed. Falls back to PNG frames when the raw format is not RGBA or RGBX. T185: both through
        capture(), so an empty or cut capture is retried there instead of failing the step."""
        if self.raw_frames:
            raw = self.capture(png=False)
            try:
                return self.captured_at, raw_raster(raw)
            except ValueError:
                self.raw_frames = False  # the device's format: PNG frames from now on
        raw = self.capture(png=True)
        return self.captured_at, check.decode_png(raw)

    def save(self, name, raster):
        """A frame from frame() as the next numbered PNG under --out."""
        self.shots += 1
        path = os.path.join(self.out, f"{self.shots:02d}-{name}.png")
        check.encode_png(raster, path)
        self.place(path)  # T295
        return path

    def nodes(self):
        """Every node of the current screen: text, desc, class, clickable, bounds (x0, y0, x1, y1)."""
        for _ in range(3):
            self.shell("uiautomator", "dump", "/sdcard/firstrun-ui.xml", check_ok=False, timeout=60)
            xml = self.shell("cat", "/sdcard/firstrun-ui.xml", check_ok=False)
            start = xml.find("<?xml")
            if start < 0:
                time.sleep(1)
                continue
            try:
                root = ET.fromstring(xml[start:].strip())
            except ET.ParseError:
                time.sleep(1)
                continue
            out = []
            for n in root.iter("node"):
                b = [int(v) for v in re.findall(r"-?\d+", n.get("bounds", ""))]
                out.append({"text": n.get("text", ""), "desc": n.get("content-desc", ""), "cls": n.get("class", ""),
                            "res": n.get("resource-id", ""), "clickable": n.get("clickable") == "true",
                            "pkg": n.get("package", ""), "bounds": b if len(b) == 4 else None})
            return out
        return []

    def texts(self, nodes=None):
        return [n["text"] or n["desc"] for n in (nodes if nodes is not None else self.nodes()) if n["text"] or n["desc"]]

    def find(self, pattern, nodes=None, exact=False):
        rx = re.compile(pattern)
        for n in nodes if nodes is not None else self.nodes():
            for t in (n["text"], n["desc"]):
                if t and ((exact and t == pattern) or (not exact and rx.search(t))):
                    if n["bounds"]:
                        return n
        return None

    def wait_for(self, pattern, timeout, exact=False):
        deadline = time.time() + timeout
        while True:
            nodes = self.nodes()
            n = self.find(pattern, nodes, exact)
            if n or time.time() > deadline:
                return n, nodes
            self.close_other_anr(nodes)
            time.sleep(1)

    def close_other_anr(self, nodes):
        """T105: closes another app's "isn't responding" dialog (Messages on a loaded emulator, 2026-10-14), which
        covers the screen until answered; one about Dystopo is left for the step to report. Each one closed is listed
        in `dismissed`."""
        anr = next((n for n in nodes if re.search(r"isn.t responding$", n["text"] or "") and not n["text"].startswith("Dystopo")), None)
        close = self.find(r"^Close app$", nodes) if anr else None
        if close:
            self.dismissed.append(anr["text"])
            self.tap(close)
            return True
        return False

    def tap(self, node):
        x0, y0, x1, y1 = node["bounds"]
        self.shell("input", "tap", str((x0 + x1) // 2), str((y0 + y1) // 2))
        time.sleep(0.8)

    def tap_text(self, pattern, timeout=15, exact=False):
        n, nodes = self.wait_for(pattern, timeout, exact)
        if not n:
            raise RuntimeError(f"no '{pattern}' on screen (texts: {self.texts(nodes)[:25]})")
        self.tap(n)
        return n


# T220: the first-run card's choices and how each one's sentence starts (the survey first-run-and-share.md). The labels
# accept the app before T220 too ("Show the map around me"), so this tool can still drive an older APK.
LOOK = r"^(Just look at the map|Show the map around me)$"
CARD_CHOICES = [
    ("Download the map around me", r"^Saves about \d+ (km|mi) around you on this phone so it works without signal\."),
    ("Just look at the map", r"^Moves the map to where you are\."),
    ("Choose from server", r"^Pick from the maps your server already has\."),
    ("Import|Import pack files|Import map files", r"^Use map files you already have\."),  # T237 (ADR 0056): "Import"
]


# The card's title, and its titles while the first map downloads or is imported ("Download the map around me" is hidden meanwhile).
CARD_TITLES = ("No map on this phone yet", "Downloading your first map", "Importing your first map")


def card_up(texts):
    """Whether the first-run card is among the texts on screen."""
    return any(t in texts for t in CARD_TITLES)


def scroll_card(dev, nodes, up=True):
    """One swipe inside what scrolls: up shows what is below. On the first-run card that is above its pinned links (a swipe
    below them lands on the map, or on an update card); on a sheet, the screen's middle."""
    box = next((n["bounds"] for n in nodes if n["bounds"] and n["bounds"][1] == 0 and n["bounds"][0] == 0), None)
    w, h = (box[2], box[3]) if box else (1080, 2400)
    links = dev.find("^Not now$", nodes)
    low = links["bounds"][1] - h * 3 // 100 if links else h * 62 // 100
    high = low - h * 22 // 100
    a, b = (low, high) if up else (high, low)
    dev.shell("input", "swipe", str(w // 2), str(a), str(w // 2), str(b), "500")
    time.sleep(0.8)


def read_card(dev, name, expected):
    """T220: walks the card from its top and notes each of `expected`'s choices and sentences on screen, a screenshot per
    page. At font scale 2.0 the choices can outgrow the screen; the card scrolls and the walk follows it, and goes back up."""
    labels, sentences, pngs = {}, {}, []
    scrolls = 0
    for page in range(5):
        nodes = dev.nodes()
        for label, sentence in expected:
            if dev.find("^(" + label + ")$", nodes):  # a label may list the old and new words (T237)
                labels[label] = True
            n = dev.find(sentence, nodes)
            if n:
                sentences[label] = n["text"] or n["desc"]
        pngs.append(dev.screencap(f"{name}-{page + 1}")[0])
        if len(labels) == len(expected) and len(sentences) == len(expected):
            break
        scroll_card(dev, nodes)
        scrolls += 1
    for _ in range(scrolls):
        scroll_card(dev, dev.nodes(), up=False)
    missing = [label for label, _ in expected if label not in labels or label not in sentences]
    return {"ok": not missing, "labels": sorted(labels), "sentences": sentences, "pngs": pngs, "png": pngs[0], "scrolls": scrolls,
            "missing": missing, **({"error": f"not on the card: {missing}"} if missing else {})}


def hide_keyboard(dev):
    """T220: Back, only while the keyboard is up (with it down, Back would close the sheet). At font scale 2.0 the
    keyboard covers Save, whose node stays in the tree, so a tap there landed on the keyboard."""
    if "mInputShown=true" in dev.shell("dumpsys", "input_method", check_ok=False):
        dev.shell("input", "keyevent", "4")
        time.sleep(0.8)


def tap_choice(dev, pattern, timeout=15):
    """Taps a choice on the card or a row of a sheet (T220), scrolling when the font scale has pushed it out of view."""
    n, nodes = dev.wait_for(pattern, timeout)
    for up in (True, True, True, False, False, False, False):
        if n:
            break
        scroll_card(dev, nodes, up)
        nodes = dev.nodes()
        n = dev.find(pattern, nodes)
    if not n:
        raise RuntimeError(f"no '{pattern}' on the card (texts: {dev.texts(nodes)[:25]})")
    dev.tap(n)
    return n


def raw_raster(raw):
    """A raw `screencap` (little-endian width, height, pixel format, and since API 28 a colour space, then 4 bytes a
    pixel) as an RGB Raster."""
    if len(raw) < 16:
        raise ValueError("short raw screencap")
    w, h, fmt = struct.unpack_from("<III", raw, 0)
    head = len(raw) - w * h * 4
    if head not in (12, 16) or fmt not in (1, 2):  # 1 RGBA_8888, 2 RGBX_8888
        raise ValueError(f"unsupported raw screencap: format {fmt}, {len(raw)} bytes for {w}x{h}")
    px = raw[head:]
    rgb = bytearray(w * h * 3)
    rgb[0::3] = px[0::4]
    rgb[1::3] = px[1::4]
    rgb[2::3] = px[2::4]
    return check.Raster(w, h, rgb)


def contour_share(r):
    """Share of sampled map pixels (top 12% and bottom 8% skipped) in contour brown, as tools/android-release.ps1 counts it."""

    w, h, px = r.w, r.h, r.data
    n = hits = 0
    for y in range(h * 12 // 100, h * 92 // 100, 6):
        for x in range(0, w, 6):
            i = (y * w + x) * 3
            rr, gg, bb = px[i], px[i + 1], px[i + 2]
            if rr - bb >= 60 and rr - gg >= 25 and gg > bb:
                hits += 1
            n += 1
    return hits / max(1, n)


def watch_map(dev, name, contour_min, timeout, t0=None, hold=2.0):
    """T105: raw frames (Device.frame) from t0 (default now; the tap for a timed view) until the map shows contours
    and stays unchanged (under 0.002 of the samples against the first frame of the run) for `hold` seconds. Reports,
    in seconds from t0 by when each frame was grabbed:
      firstContoursS  the first frame with contour pixels (MapLibre's coarse fallback lines already count)
      fullContoursS   the first frame with at least half the settled frame's contour share (the view's own lines)
      settledS        the first frame of the run that then held still, with contours
    Before T105 frames were PNGs decoded here (1 to 4 s each without Pillow, the clock late by that), and two frames
    in a row that agreed counted as settled, which a map holding only the coarse lines while the fine tiles render
    passed. Saves the settled frame (`png`) and the first-contours and full-contours frames (`firstPng`, `fullPng`)."""
    t0 = time.time() if t0 is None else t0
    deadline = t0 + timeout
    run = None  # (seconds, raster) of the first frame of the current unchanged run
    best = 0.0
    rising = []  # frames that set a new highest contour share: (seconds, share, w, h, compressed RGB)
    first = None
    frames = 0
    ras, share, settled = None, 0.0, False
    while time.time() < deadline:
        t, ras = dev.frame()
        frames += 1
        rel = round(t - t0, 1)
        share = contour_share(ras)
        if share > best:
            best = share
            rising.append((rel, share, ras.w, ras.h, zlib.compress(bytes(ras.data), 1)))
        if first is None and share >= contour_min:
            first = rel
        if run is None or check.changed_share(run[1], ras) >= 0.002:
            run = (rel, ras)
        elif share >= contour_min and rel - run[0] >= hold:
            settled = True
            break
        time.sleep(0.3)
    out = {"contourShare": round(share, 4), "frames": frames, "firstContoursS": first}
    goal = (share if settled else best) / 2
    full = next((r for r in rising if r[1] >= max(goal, contour_min)), None)
    out["fullContoursS"] = full[0] if full else None
    saved = set()
    for key, fr in (("firstPng", next((r for r in rising if r[1] >= contour_min), None)), ("fullPng", full)):
        # In time order, each frame once; one already inside the settled run is the settled frame's picture.
        if fr and fr[0] not in saved and not (settled and fr[0] >= run[0]):
            saved.add(fr[0])
            out[key] = dev.save(f"{name}-{key[:-3]}", check.Raster(fr[2], fr[3], bytearray(zlib.decompress(fr[4]))))
    if ras is not None:
        out["png"] = dev.save(name, ras)
    if settled:
        return dict(ok=True, settledS=run[0], **out)
    return dict(ok=False, error=f"no settled map with contours within {timeout:g} s", **out)


def settle_map(dev, name, contour_min, timeout):
    """A map with contours that holds still (watch_map from now); returns the step."""
    return watch_map(dev, name, contour_min, timeout)


def default_apk(dev):
    abi = dev.shell("getprop", "ro.product.cpu.abi").strip()
    return os.path.join(REPO, "androidApp", "build", "outputs", "apk", "release", f"androidApp-{abi}-release.apk")


def fresh_install(dev, apk):
    dev.adb("uninstall", PACKAGE, check_ok=False)
    out = dev.adb("install", apk, timeout=300)
    if "Success" not in out:
        raise RuntimeError(f"install failed: {out.strip()[:300]}")


def launch(dev):
    dev.shell("am", "start", "-n", ACTIVITY)
    # The location dialog (no -g at install: a user sees it too). T191: up to 30 s; on the loaded second PC it came 22 s
    # after the start and covered the first-run card when the wait was 12 s (T191's full sweep, 2026-10-31).
    n, _ = dev.wait_for(r"^(While using the app|Only this time|Allow)$", 30)
    if n:
        dev.tap(n)
    return bool(n)


def run(args):
    out = os.path.abspath(args.out)
    os.makedirs(out, exist_ok=True)
    dev = Device(args.serial, out)
    steps = []
    report = {"serial": args.serial, "server": args.server, "steps": steps, "out": out}

    def step(name, fn):
        t0 = time.time()
        try:
            r = fn() or {}
            r.setdefault("ok", True)
        except Exception as e:  # one failed step ends the run; the report says which
            r = {"ok": False, "error": f"{type(e).__name__}: {e}"}
            try:
                r["png"] = dev.screencap(name + "-failed")[0]
            except Exception:
                pass
        r = {"step": name, "s": round(time.time() - t0, 1), **r}
        steps.append(r)
        print(f"[firstrun] {name}: {'ok' if r['ok'] else 'FAILED ' + str(r.get('error'))}", file=sys.stderr)
        return r["ok"]

    apk = args.apk or default_apk(dev)
    report["apk"] = apk

    def install():
        fresh_install(dev, apk)
        return {"apk": os.path.basename(apk)}

    def location():
        dev.adb("emu", "geo", "fix", str(args.lon), str(args.lat))
        return {"lat": args.lat, "lon": args.lon}

    def start():
        answered = launch(dev)
        return {"permissionDialog": answered}

    def card():
        n, nodes = dev.wait_for("No map on this phone yet", 20)
        path, _ = dev.screencap("card")
        if not n:
            return {"ok": False, "error": "no first-run card", "texts": dev.texts(nodes)[:30], "png": path}
        return {"png": path, "texts": [t for t in dev.texts(nodes) if "server" in t.lower() or "map" in t.lower()][:6]}

    def choices():
        # With no server set the release reads the public sources: no "Choose from server" yet.
        return read_card(dev, "choices", [c for c in CARD_CHOICES if c[0] != "Choose from server"])

    def choices_server():
        tap_choice(dev, "^Close$", timeout=3)
        n, nodes = dev.wait_for("No map on this phone yet", 20)
        if not n:
            return {"ok": False, "error": "no first-run card after Settings", "texts": dev.texts(nodes)[:30]}
        time.sleep(1)
        return read_card(dev, "choices-server", CARD_CHOICES)

    def connected(timeout):
        # T220: at a large font scale the line can be below the sheet's fold.
        deadline = time.time() + timeout
        while True:
            n, nodes = dev.wait_for(r"^(Connected: \d+ (packs?|maps?) on|Test failed)", 8)
            if n or time.time() > deadline:
                break
            if args.font_scale > 1:
                scroll_card(dev, nodes)
        if not n or n["text"].startswith("Test failed"):
            return None, (n["text"] if n else f"no result (texts: {dev.texts(nodes)[:30]})")
        return n["text"], None

    def settings():
        dev.tap_text("^Settings$", exact=False)
        field, nodes = dev.wait_for(r"^(http://host:port|https?://.*)$", 10)
        # The Sources field, not the search box: the text field below the "Sources" heading.
        heading = dev.find("^Sources$", nodes)
        edits = [n for n in nodes if n["cls"] == "android.widget.EditText" and n["bounds"]]
        below = [n for n in edits if heading and n["bounds"][1] >= heading["bounds"][3]]
        edit = (below[0] if below else None) or field
        if not edit:
            return {"ok": False, "error": "no server field in Settings", "texts": dev.texts(nodes)[:30]}
        dev.tap(edit)
        dev.shell("input", "text", args.server.replace("&", "\\&"))
        time.sleep(0.5)
        path_typed, _ = dev.screencap("server-typed")
        hide_keyboard(dev)
        tap_choice(dev, "^Save$", timeout=3)
        text, err = connected(60)
        path, _ = dev.screencap("saved")
        if err:
            return {"ok": False, "error": err, "png": path, "typedPng": path_typed}
        return {"result": text, "png": path, "typedPng": path_typed}

    def test():
        tap_choice(dev, "^Test$", timeout=3)
        time.sleep(1)
        text, err = connected(60)
        path, _ = dev.screencap("tested")
        m = re.search(r"Connected: (\d+) (pack|map)", text or "")
        return {"ok": err is None, "result": text, "error": err, "packs": int(m.group(1)) if m else None, "png": path}

    def choose():
        # T220: the server flow's entry: the pack list with "From server" open, the pack's Download, Close.
        tap_choice(dev, "^Choose from server$")
        name, nodes = dev.wait_for(re.escape(args.choose_pack), 30)
        list_png = dev.screencap("choose-list")[0]
        if not name:
            return {"ok": False, "error": f"no pack {args.choose_pack} under From server", "texts": dev.texts(nodes)[:30], "png": list_png}
        below = [n for n in nodes if n["text"] == "Download" and n["bounds"] and n["bounds"][1] >= name["bounds"][1]]
        if not below:
            return {"ok": False, "error": "no Download on the pack's row", "texts": dev.texts(nodes)[:30], "png": list_png}
        dev.tap(below[0])
        t0 = time.time()
        while time.time() - t0 < args.timeout:
            nodes = dev.nodes()
            if dev.find("^(Delete$|On this phone as )", nodes) and not dev.find("^Downloading", nodes):
                break
            failed = next((t for t in dev.texts(nodes) if "failed" in t.lower()), None)
            if failed:
                return {"ok": False, "error": failed, "png": dev.screencap("choose-failed")[0], "listPng": list_png}
            time.sleep(2)
        else:
            return {"ok": False, "error": f"not installed after {args.timeout} s", "png": dev.screencap("choose-timeout")[0], "listPng": list_png}
        wait = round(time.time() - t0, 1)
        done_png = dev.screencap("choose-installed")[0]
        dev.tap_text("^Close$")
        time.sleep(2)
        texts = dev.texts()
        if card_up(texts):
            return {"ok": False, "error": "the card is still up after the pack was installed", "png": dev.screencap("choose-card")[0], "listPng": list_png}
        return {"pack": args.choose_pack, "waitS": wait, "listPng": list_png, "png": done_png}

    def download():
        tap_choice(dev, "^Download the map around me$")
        t0 = time.time()
        seen = []
        while time.time() - t0 < args.timeout:
            nodes = dev.nodes()
            texts = dev.texts(nodes)
            prog = [t for t in texts if re.search(r"^(Downloading|Finding your location|Download failed)|: Waiting$", t)]
            for p in prog:
                if not seen or seen[-1] != p:
                    seen.append(p)
            fail = next((t for t in texts if t.startswith("Download failed") or "permission is off" in t or t.startswith("No location yet")), None)
            if fail:
                return {"ok": False, "error": fail, "progress": seen[-12:], "png": dev.screencap("download-failed")[0]}
            if not card_up(texts) and not prog:
                return {"progress": seen[-12:], "waitS": round(time.time() - t0, 1), "png": dev.screencap("downloaded")[0]}
            time.sleep(2)
        return {"ok": False, "error": f"the card was still up after {args.timeout} s", "progress": seen[-12:], "png": dev.screencap("download-timeout")[0]}

    def map_step(name):
        return lambda: settle_map(dev, name, args.contour_min, args.settle_timeout)

    flow = [("install", install), ("location", location), ("launch", start), ("card", card), ("choices", choices), ("settings", settings),
            ("test", test), ("choices-server", choices_server), ("choose", choose) if args.choose_pack else ("download", download), ("map", map_step("map"))]
    if args.until:
        names = [n for n, _ in flow]
        if args.until in names:
            flow = flow[:names.index(args.until) + 1]
    ok = all(step(n, fn) for n, fn in flow)  # all() stops at the first failure

    if args.import_files and (ok or args.import_anyway):
        files = [f for f in args.import_files.split(",") if f]

        def import_install():
            fresh_install(dev, apk)
            dev.shell("mkdir", "-p", "/sdcard/Download")
            names = []
            for f in files:
                name = os.path.basename(f)
                dev.adb("push", f, f"/sdcard/Download/{name}", timeout=300)
                names.append(name)
            # Make them known to the media store (the picker's Downloads root lists media-store downloads).
            for name in names:
                dev.shell("content", "call", "--uri", "content://media", "--method", "scan_file", "--arg", f"/sdcard/Download/{name}", check_ok=False)
            launch(dev)
            n, nodes = dev.wait_for("No map on this phone yet", 20)
            return {"ok": bool(n), "files": names, "png": dev.screencap("import-card")[0]}

        def import_pick():
            names = [os.path.basename(f) for f in files]
            tap_choice(dev, "^(Import pack files|Import|Import map files)$")
            time.sleep(2)
            first, nodes = dev.wait_for(re.escape(names[0]), 8)
            if not first:
                # Not in the recent list: open the roots drawer and go to Downloads.
                menu = dev.find("Show roots", nodes) or dev.find("Navigate up", nodes)
                if menu:
                    dev.tap(menu)
                    dev.tap_text("^Downloads$", timeout=8)
                first, nodes = dev.wait_for(re.escape(names[0]), 10)
            if not first:
                return {"ok": False, "error": "the files are not in the picker", "texts": dev.texts(nodes)[:40], "png": dev.screencap("picker")[0]}
            picker_png = dev.screencap("picker")[0]
            if len(names) > 1:
                x0, y0, x1, y1 = first["bounds"]
                cx, cy = (x0 + x1) // 2, (y0 + y1) // 2
                dev.shell("input", "swipe", str(cx), str(cy), str(cx), str(cy), "900")  # long press: select mode
                time.sleep(1)
                dev.tap_text(re.escape(names[1]), timeout=8)
                dev.tap_text("^(Select|SELECT|Open|OPEN)$", timeout=8)
            else:
                dev.tap(first)
            t0 = time.time()
            while time.time() - t0 < 180:
                texts = dev.texts()
                msg = next((t for t in texts if t.startswith(("Added ", "This file is on the phone already", "Import failed"))), None)
                if msg and msg.startswith("Import failed"):
                    return {"ok": False, "error": msg, "png": dev.screencap("import-failed")[0]}
                if not card_up(texts) and "Importing" not in " ".join(texts):
                    return {"message": msg, "pickerPng": picker_png, "png": dev.screencap("imported")[0], "waitS": round(time.time() - t0, 1)}
                time.sleep(2)
            return {"ok": False, "error": "the card was still up after the import", "png": dev.screencap("import-timeout")[0]}

        ok = step("import-install", import_install) and step("import", import_pick) and step("import-map", map_step("import-map")) and ok

    report["ok"] = ok and all(s["ok"] for s in steps)
    report["screenshots"] = [s.get("png") for s in steps if s.get("png")]
    if dev.dismissed:
        report["otherAppDialogsClosed"] = dev.dismissed
    return report


def timed_map(dev, name, contour_min, timeout, t0, hold=5.0):
    """watch_map timed from [t0] (the tap), with a longer hold: a cold view's fine tiles can take several seconds after
    the coarse lines, so the first two frames that agree are not yet the settled view."""
    return watch_map(dev, name, contour_min, timeout, t0=t0, hold=hold)


# T80: the places the direct-sources flow shows (public areas from areas.json).
DIRECT_PLACES = {"rainier": (46.853, -121.76), "mont-blanc": (45.8326, 6.8652), "paradise": (46.7864, -121.7366)}


def run_direct(args):
    """T80: a release install with no server and no pack, by taps only: the map read straight from the public
    sources at Rainier (3DEP) and Mont Blanc (Copernicus, swissALTI3D), then "Download the map around me" at
    --download-at and the same place again with the network off (wifi and mobile data disabled)."""
    out = os.path.abspath(args.out)
    os.makedirs(out, exist_ok=True)
    dev = Device(args.serial, out)
    steps = []
    report = {"serial": args.serial, "mode": "direct", "steps": steps, "out": out}

    def step(name, fn):
        t0 = time.time()
        try:
            r = fn() or {}
            r.setdefault("ok", True)
        except Exception as e:
            r = {"ok": False, "error": f"{type(e).__name__}: {e}"}
            try:
                r["png"] = dev.screencap(name + "-failed")[0]
            except Exception:
                pass
        r = {"step": name, "s": round(time.time() - t0, 1), **r}
        steps.append(r)
        print(f"[firstrun] {name}: {'ok' if r['ok'] else 'FAILED ' + str(r.get('error'))}", file=sys.stderr)
        return r["ok"]

    apk = args.apk or default_apk(dev)
    report["apk"] = apk

    def network(on):
        for what in ("wifi", "data"):
            dev.shell("svc", what, "enable" if on else "disable", check_ok=False)
        time.sleep(3 if on else 2)

    def install():
        network(True)
        fresh_install(dev, apk)
        return {"apk": os.path.basename(apk)}

    def show(place, first):
        def fn():
            lat, lon = DIRECT_PLACES[place]
            dev.adb("emu", "geo", "fix", str(lon), str(lat))
            if not first:
                dev.shell("am", "force-stop", PACKAGE)
                time.sleep(1)
            launched = launch(dev) if first else (dev.shell("am", "start", "-n", ACTIVITY) and False)
            n, nodes = dev.wait_for("No map on this phone yet", 25)
            if not n:
                return {"ok": False, "error": "no first-run card", "texts": dev.texts(nodes)[:30]}
            card_png = dev.screencap(f"{place}-card")[0]
            texts = dev.texts(nodes)
            if any("server" in t.lower() and "No server set" in t for t in texts):
                return {"ok": False, "error": "the card asks for a server (no direct sources)", "texts": texts[:20]}
            time.sleep(2)  # a fix to arrive after the location dialog
            card = read_card(dev, f"{place}-choices", [c for c in CARD_CHOICES if c[0] != "Choose from server"])
            if args.until == f"show-{place}" and not card["ok"]:
                return {**card, "place": place, "cardPng": card_png}
            if args.until == f"show-{place}":
                return {**card, "place": place, "cardPng": card_png, "stoppedBefore": "the tap"}
            tap_choice(dev, LOOK)
            t0 = time.time()
            r = timed_map(dev, place, args.contour_min, args.direct_timeout, t0)
            r.update(place=place, cardPng=card_png, permissionDialog=launched, choices={k: card[k] for k in ("sentences", "missing", "pngs", "scrolls")})
            if not card["ok"]:
                r.update(ok=False, error=card["error"])
            if r["ok"] and r.get("settledS") is not None and r["settledS"] > args.direct_budget:
                r.update(ok=False, error=f"settled after {r['settledS']} s, over the {args.direct_budget} s budget")
            return r
        return fn

    def mobile_data():
        # T83 (owner's rule: no Wi-Fi gates): Wi-Fi off, mobile data on, a third place shown straight from the sources.
        # Before T83 the map said "Online map needs Wi-Fi" here and fetched nothing.
        dev.shell("svc", "wifi", "disable", check_ok=False)
        dev.shell("svc", "data", "enable", check_ok=False)
        time.sleep(6)
        try:
            # API 35 x86_64 emulators have only wlan0: with Wi-Fi off there is no network at all, and the map would
            # pass from its cache without proving anything. Then the step says so instead of passing.
            conn = dev.shell("dumpsys", "connectivity", check_ok=False)
            m = re.search(r"Active default network: (\S+)", conn)
            if not m or m.group(1) == "none":
                return {"ok": True, "skipped": "no cellular network on this device with Wi-Fi off (emulator images since API 30 have only wlan0); run on a phone with a SIM"}
            lat, lon = DIRECT_PLACES["paradise"]
            dev.adb("emu", "geo", "fix", str(lon), str(lat))
            dev.shell("am", "force-stop", PACKAGE)
            time.sleep(1)
            dev.shell("am", "start", "-n", ACTIVITY)
            n, nodes = dev.wait_for("No map on this phone yet", 25)
            if not n:
                return {"ok": False, "error": "no first-run card", "texts": dev.texts(nodes)[:30]}
            time.sleep(2)
            tap_choice(dev, LOOK)
            t0 = time.time()
            r = timed_map(dev, "mobile-data", args.contour_min, args.direct_timeout, t0)
            gated = [t for t in dev.texts() if "Wi-Fi" in t or "mobile data" in t.lower()]
            r.update(place="paradise", network="mobile data only (wifi disabled)", gateMessages=gated)
            if gated:
                r.update(ok=False, error=f"a network-type message on mobile data: {gated[0]}")
            return r
        finally:
            network(True)

    def download():
        lat, lon = DIRECT_PLACES[args.download_at]
        dev.adb("emu", "geo", "fix", str(lon), str(lat))
        dev.shell("am", "force-stop", PACKAGE)
        time.sleep(1)
        dev.shell("am", "start", "-n", ACTIVITY)
        n, nodes = dev.wait_for("No map on this phone yet", 25)
        if not n:
            return {"ok": False, "error": "no first-run card", "texts": dev.texts(nodes)[:30]}
        time.sleep(2)
        tap_choice(dev, "^Download the map around me$")
        t0 = time.time()
        seen = []
        while time.time() - t0 < args.timeout:
            texts = dev.texts()
            prog = [t for t in texts if re.search(r"^(Downloading|Finding your location|Download failed)|: Waiting$", t)]
            for p in prog:
                if not seen or seen[-1] != p:
                    seen.append(p)
            fail = next((t for t in texts if t.startswith("Download failed") or "permission is off" in t or t.startswith("No location yet")), None)
            if fail:
                return {"ok": False, "error": fail, "progress": seen[-12:], "png": dev.screencap("download-failed")[0]}
            if not card_up(texts) and not prog:
                return {"progress": seen[-12:], "waitS": round(time.time() - t0, 1), "png": dev.screencap("downloaded")[0]}
            time.sleep(2)
        return {"ok": False, "error": f"the card was still up after {args.timeout} s", "progress": seen[-12:], "png": dev.screencap("download-timeout")[0]}

    def offline():
        network(False)
        try:
            dev.shell("am", "force-stop", PACKAGE)
            time.sleep(1)
            # T105: -W, so the clock starts with the app on screen: the launcher's wallpaper behind a cold start has specks
            # the contour rule counts (firstContoursS 0.0 in the first raw-frame runs).
            dev.shell("am", "start", "-W", "-n", ACTIVITY, timeout=60)
            t0 = time.time()
            r = timed_map(dev, "offline", args.contour_min, args.settle_timeout, t0)
            r["network"] = "wifi and data disabled"
            return r
        finally:
            network(True)

    flow = [("install", install), ("show-rainier", show("rainier", True)), ("show-mont-blanc", show("mont-blanc", False)),
            ("mobile-data", mobile_data), ("download", download), ("offline", offline)]
    if args.until:
        names = [n for n, _ in flow]
        if args.until in names:
            flow = flow[:names.index(args.until) + 1]
    ok = all(step(n, fn) for n, fn in flow)
    report["ok"] = ok and all(s["ok"] for s in steps)
    report["screenshots"] = [s.get("png") for s in steps if s.get("png")]
    if dev.dismissed:
        report["otherAppDialogsClosed"] = dev.dismissed
    return report


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--serial", required=True)
    ap.add_argument("--server", default="", help="the server URL typed into Settings > Sources (use the host's LAN address, not 10.0.2.2)")
    ap.add_argument("--direct", action="store_true", help="T80: no server: the map straight from the sources, then a download and the network off")
    ap.add_argument("--direct-budget", type=float, default=90, help="seconds from the tap to a settled map with contours (--direct); T80 measured 60 to 70 s cold on an emulator (docs/PLANNING.md)")
    ap.add_argument("--direct-timeout", type=float, default=120)
    ap.add_argument("--download-at", choices=sorted(DIRECT_PLACES), default="rainier")
    ap.add_argument("--apk", default="")
    ap.add_argument("--lat", type=float, default=46.786)
    ap.add_argument("--lon", type=float, default=-121.736)
    ap.add_argument("--import", dest="import_files", default="", help="comma-separated pack files on the host to import through the picker")
    ap.add_argument("--import-anyway", action="store_true", help="run the import flow even when the server flow failed")
    ap.add_argument("--until", choices=["card", "choices", "settings", "test", "choices-server", "choose", "download", "show-rainier"], default="",
                    help="stop after this step (e.g. test: only read a server's catalog, never ask it to build; with --direct, show-rainier stops at the card, before the tap)")
    ap.add_argument("--choose-pack", default="", help="T220: the server flow through \"Choose from server\": download this pack from the list instead of \"Download the map around me\" (the server builds nothing)")
    ap.add_argument("--font-scale", type=float, default=0, help="T220: the system font scale for the run (1.0, 2.0), put back at the end")
    ap.add_argument("--timeout", type=float, default=300, help="seconds for the download")
    ap.add_argument("--settle-timeout", type=float, default=90)
    ap.add_argument("--contour-min", type=float, default=0.002)
    ap.add_argument("--out", default=os.path.join("out", "firstrun"))
    args = ap.parse_args()
    if not args.direct and not args.server:
        ap.error("--server is required unless --direct")
    dev = Device(args.serial, os.path.abspath(args.out))
    before = None
    if args.font_scale:
        before = dev.shell("settings", "get", "system", "font_scale", check_ok=False).strip()
        dev.shell("settings", "put", "system", "font_scale", str(args.font_scale))
    try:
        report = run_direct(args) if args.direct else run(args)
    finally:
        if args.font_scale:
            dev.shell("settings", "put", "system", "font_scale", before if before and before != "null" else "1.0", check_ok=False)
    if args.font_scale:
        report.update(fontScale=args.font_scale, fontScaleBefore=before)
    report.update(capture_report())
    print(json.dumps(report, indent=1))
    sys.exit(0 if report["ok"] else 1)


if __name__ == "__main__":
    main()
