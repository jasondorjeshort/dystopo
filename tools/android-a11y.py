"""The accessibility part (T270): every control's size, label and place on the app's screens, at two font scales.

    python -I tools/android-a11y.py --serial emulator-5574 --port 8698 [--font-scales 1.0,2.0] [--baseline tools/a11y-baseline.json]
                                    [--screens map,route,...] [--dem out/rainier-dem.pmtiles --osm out/rainier-outdoors.pmtiles]
                                    [--no-first-run] [--out out/a11y]
    python -I tools/android-a11y.py --replay out/sweep-<date>/a11y.json --baseline tools/a11y-baseline.json   # T319, no device

Drives the debug build through its debug routes (the tour's own steps: no taps to get anywhere) to each screen of SCREENS
(the map with each card up, a track's profile, the Activity and Record-as pickers, the recording panel, the Tracks and routes
screen, Offline maps, Settings and each of its pages, the Horizon view, the share screen, the first-run card, T311 the flight card, T312 the Horizon view's Flights), at each font scale (the system's,
`settings put system font_scale`, put back at the end), and at each screen takes a raw screencap, `uiautomator dump` and the
app's own semantics (`GET /semantics`, `debug/SemanticsRoutes.kt`: Compose's merged and unmerged trees with each node's
bounds and touch bounds; no outside tool reads the touch bounds, and Compose stretches a small `clickable` to a 48 dp touch
area its dumped bounds do not show, so a size check from the dump alone flags wrongly: the dump's count is reported beside it
as `dumpUnder48`). Per screen it lists, by kind:

  under48      a clickable node whose touch bounds are under 48 dp in either side (Android's and Material's figure;
               `under24` true below WCAG 2.5.8's 24 px floor). The 8 dp spacing is not checked.
  unlabelled   a clickable node with no text, no content description and no descendant text.
  duplicate    two clickable nodes with the same bounds; overlap: two whose bounds intersect, neither holding the other.
  textOutside  a text node whose rectangle holds none of its own text's pixels (one colour throughout: T243's case), and
               `GET /layout` `semanticsAway` on the map screens (an element whose semantics are not where it is drawn).
  contrast     text under 4.5:1 (3:1 for large text: 24 dp, or 18.66 dp bold, from the node's text layout): the dominant colour
               of the node's rectangle against the colour farthest from it (a colour with at least 1% of the rectangle),
               WCAG's relative luminance; `advisory` true where the dominant colour covers under 45% of the rectangle (text
               over map imagery) or on a live readout (DYNAMIC_TAGS: the strip dims a stale value), and advisory rows
               never turn the part red nor enter the baseline.
  tapMissed    a node tapped at its centre (only where the tour knows the effect to read back, TAPS) without that effect.
  covered      on a screen or sheet opened over the map: the map's own controls (the test tags the bare map shows) still in
               the tree where the screen's controls are drawn, so TalkBack reaches them under it; one finding a screen with
               `count` and `labels`, and those nodes are left out of the other checks (they were checked on the map).

A node cut by its list's edge (`sizePx` larger than its drawn rectangle) is left out of the size check: it is measured where
it shows whole. Nodes drawn at alpha 0 (`transparent`) or hidden from accessibility are left out of every check.

The MapLibre view is one opaque node: only the Compose overlays are checked. Each screen's frame is saved with its offending
nodes outlined (`<n>-<screen>-<scale>.png`, colours in KIND_COLOURS) and all of them on `a11y-sheet.png`. The report (stdout,
one JSON object) has per screen the counts and the findings; with `--baseline`, a finding is keyed by screen (with the font
scale), kind and text or description (digits read as `#`). T319: a key alone on its screen on both sides matches its line
wherever it sits; where a key occurs more than once (twins) the pairs go nearest first, and an unlabelled line (`-`) matches
by place only (left, right and height within MATCH_DP, the top within MATCH_Y_DP). A pair past those tolerances is listed
in `baseline.moved` (with `wasDp`) and never makes the part red. The part is red only on a finding the baseline does not
list (`baseline.new`; a new label, or a kind that changed); `baseline.gone` lists entries no longer seen (strike them);
`counts` has new, moved, gone and matched. `--replay <a11y.json> --baseline <file>` makes the same comparison from a saved
run's report with no device (no --serial or --port), prints it, and exits 1 when anything is new, as a live run does;
T491: with `--prune` it also strikes the gone entries and re-records the moved ones in the baseline file (new ones stay red).
T541: a line with a `comesAndGoes` reason (seen in some runs only) is never listed as gone, so --prune keeps it.
Every run writes `baseline-candidate.json` in --out, the file's format, from its non-advisory findings. A screen whose setup
fails is `skipped` with the reason (red unless --allow-skips). Exit 0 when nothing is new (or no --baseline and no error).

`--dem`/`--osm` copy the packs into `files/packs/` first when the phone's copy differs (as the startup part does), and a
synthetic track over Rainier is imported for the profile and navigation screens (android-startup.py's first seed track).
"""
import argparse
import importlib.util
import json
import os
import re
import sys
import time
import urllib.error
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.dirname(HERE)


def _load(name, file):
    spec = importlib.util.spec_from_file_location(name, os.path.join(HERE, file))
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


firstrun = _load("android_firstrun", "android-firstrun.py")  # Device (captures, dump), raw frames
check = firstrun.check  # Raster, encode_png, fill, draw_text, contact_sheet, changed_share
debug = firstrun.debug
startup = _load("android_startup", "android-startup.py")  # seed_gpx, push_pack

PACKAGE = debug.DEBUG_PACKAGE  # T303: the debug build's own id; firstrun's ACTIVITY is the release's
ACTIVITY = debug.activity(PACKAGE)

MIN_DP = 48.0  # Android's and Material's touch target
FLOOR_DP = 24.0  # WCAG 2.5.8 (AA)
CONTRAST = 4.5  # WCAG 1.4.3
CONTRAST_LARGE = 3.0
LARGE_DP = 24.0  # 18 pt
LARGE_BOLD_DP = 18.66  # 14 pt bold
FG_SHARE = 0.003  # a foreground colour holds at least this share of the rectangle (a thin "-" in its button: 0.8%)
NO_INK_RATIO = 1.2  # a foreground this close to the background is no text of its own: textOutside, not contrast
BUSY_SHARE = 0.45  # under this dominant share, the background is imagery: advisory
INK_DIST = 16  # a pixel this far (largest channel) from the dominant colour is ink (low-contrast text included)
# Live readouts whose words change and dim with the fix's age and the climb's certainty (by design: a dimmed value is a
# stale one): their text rows are advisory, as they differed between two sweeps of one emulator with nothing changed.
DYNAMIC_TAGS = {"readoutStrip"}
MATCH_DP = 6.0  # a baseline entry matches a finding whose left and right edges and height are within this many dp
MATCH_Y_DP = 48.0  # and whose top within this many: a card's place moves with what is above it (the Record-as
# picker's Cancel sat 35 dp apart in two runs on one emulator)
KINDS = ("under48", "unlabelled", "duplicate", "overlap", "textOutside", "contrast", "tapMissed", "covered")
KIND_COLOURS = {"under48": (255, 140, 0), "unlabelled": (230, 0, 230), "duplicate": (0, 200, 255), "overlap": (0, 200, 255),
                "textOutside": (255, 230, 0), "contrast": (40, 90, 255), "tapMissed": (255, 0, 0), "covered": (120, 120, 120)}

RAINIER_VIEW = (46.80, -121.735, 13.0)
PARADISE = (46.7864, -121.7366)
PANORAMA = (46.8024, -121.7289)


# ---------------------------------------------------------------------------------------------------
# The checks (pure; tools/test_android_a11y.py)

def width(r):
    return r[2] - r[0]


def height(r):
    return r[3] - r[1]


def area(r):
    return max(0, width(r)) * max(0, height(r))


def contains(a, b, slack=1):
    """Whether rectangle a holds b (within `slack` px)."""
    return a[0] - slack <= b[0] and a[1] - slack <= b[1] and a[2] + slack >= b[2] and a[3] + slack >= b[3]


def intersect(a, b):
    return [max(a[0], b[0]), max(a[1], b[1]), min(a[2], b[2]), min(a[3], b[3])]


def label_of(n):
    return (n.get("text") or n.get("contentDescription") or n.get("editableText") or "").strip()


def key_label(text):
    """The label a baseline keys by: a number (digits, a decimal point) read as #, a byte unit after it (B, kB, KB,
    MB, GB, TB) read as B, white space folded, at most 60 characters ("30 MB", "3.4 MB" and "840 kB" key alike as
    "# B", so a size that crosses a unit keeps its baseline line). T343: a reading's no-value mark before its unit ("?" or a dash,
    "pressure – mbar", "climb ? ft/h": the readout before the barometer or the climb has a reading) is read as # too, so a line
    holds whether the reading has come yet or not."""
    folded = re.sub(r"\d+(?:[.,]\d+)*", "#", text or "")
    folded = re.sub(r"(?<!\S)[?–—-](?=\s+(?:ft/h|m/h|ft|m|mbar|hPa|inHg|mmHg|mi|km)(?![A-Za-z]))", "#", folded)  # T343
    folded = re.sub(r"#\s*(?:B|kB|KB|MB|GB|TB)(?![A-Za-z])", "# B", folded)
    return re.sub(r"\s+", " ", folded).strip()[:60] or "-"


def visible(n, screen):
    """A node drawn on the screen: placed, not hidden, a rectangle of some size inside the screen."""
    b = n.get("boundsPx") or [0, 0, 0, 0]
    return n.get("placed", True) and not n.get("hidden") and not n.get("transparent") and width(b) > 0 and height(b) > 0 and \
        b[2] > 0 and b[3] > 0 and b[0] < screen[0] and b[1] < screen[1]


def clickables(nodes, screen):
    """The merged tree's clickable nodes (a click or a long click, enabled) drawn on the screen."""
    return [n for n in nodes if (n.get("clickable") or n.get("longClickable")) and n.get("enabled", True) and visible(n, screen)]


def children_of(nodes):
    kids = {}
    for n in nodes:
        kids.setdefault(n.get("parent"), []).append(n)
    return kids


def descendants(n, kids):
    out, stack = [], list(kids.get(n["id"], []))
    while stack:
        c = stack.pop()
        out.append(c)
        stack.extend(kids.get(c["id"], []))
    return out


def ancestors(n, by_id):
    out, p = set(), n.get("parent")
    while p is not None and p not in out:
        out.add(p)
        p = (by_id.get(p) or {}).get("parent")
    return out


def finding(kind, n, density, **extra):
    b = n["boundsPx"]
    return {"kind": kind, "label": label_of(n), "boundsPx": list(b), "boundsDp": [round(v / density, 1) for v in b], **extra}


def clipped(n, slack=1):
    """A node cut by its list's or the screen's edge (its drawn rectangle smaller than its own size): its size is read where
    it shows whole."""
    s, b = n.get("sizePx"), n["boundsPx"]
    return bool(s) and (width(b) < s[0] - slack or height(b) < s[1] - slack)


def size_findings(nodes, screen, density):
    out = []
    for n in clickables(nodes, screen):
        if clipped(n):
            continue
        t = n.get("touchBoundsPx") or n["boundsPx"]
        w, h = width(t) / density, height(t) / density
        if min(w, h) < MIN_DP:
            out.append(finding("under48", n, density, touchDp=[round(w, 1), round(h, 1)],
                               layoutDp=[round(width(n["boundsPx"]) / density, 1), round(height(n["boundsPx"]) / density, 1)],
                               under24=min(w, h) < FLOOR_DP))
    return out


def unlabelled_findings(nodes, screen, density):
    kids = children_of(nodes)
    out = []
    for n in clickables(nodes, screen):
        if label_of(n):
            continue
        if any(label_of(d) for d in descendants(n, kids)):
            continue
        out.append(finding("unlabelled", n, density, role=n.get("role"), editable="editableText" in n))
    return out


def overlap_findings(nodes, screen, density, slack=1):
    """Pairs of clickable nodes with the same bounds (duplicate) or crossing bounds, neither holding the other (overlap)."""
    by_id = {n["id"]: n for n in nodes}
    cs = clickables(nodes, screen)
    out = []
    for i, a in enumerate(cs):
        for b in cs[i + 1:]:
            ba, bb = a["boundsPx"], b["boundsPx"]
            if all(abs(x - y) <= slack for x, y in zip(ba, bb)):
                out.append(finding("duplicate", a, density, other=label_of(b), otherBoundsPx=list(bb)))
                continue
            x = intersect(ba, bb)
            if width(x) <= slack or height(x) <= slack:
                continue
            if contains(ba, bb, slack) or contains(bb, ba, slack) or a["id"] in ancestors(b, by_id) or b["id"] in ancestors(a, by_id):
                continue
            out.append(finding("overlap", a, density, other=label_of(b), otherBoundsPx=list(bb), sharedPx=list(x)))
    return out


def luminance(c):
    def ch(v):
        v /= 255.0
        return v / 12.92 if v <= 0.03928 else ((v + 0.055) / 1.055) ** 2.4
    return 0.2126 * ch(c[0]) + 0.7152 * ch(c[1]) + 0.0722 * ch(c[2])


def contrast_ratio(a, b):
    la, lb = luminance(a), luminance(b)
    hi, lo = max(la, lb), min(la, lb)
    return (hi + 0.05) / (lo + 0.05)


def region_colours(r, rect, step=1):
    """The colours of `rect` (clipped to the raster) in buckets of 8 levels a channel: {bucket: [count, sum r, g, b]}, and
    the pixel count."""
    x0, y0 = max(0, rect[0]), max(0, rect[1])
    x1, y1 = min(r.w, rect[2]), min(r.h, rect[3])
    buckets, n = {}, 0
    data, w = r.data, r.w
    for y in range(y0, y1, step):
        row = y * w * 3
        for x in range(x0, x1, step):
            i = row + x * 3
            c0, c1, c2 = data[i], data[i + 1], data[i + 2]
            k = (c0 >> 5, c1 >> 5, c2 >> 5)
            e = buckets.get(k)
            if e is None:
                buckets[k] = [1, c0, c1, c2]
            else:
                e[0] += 1
                e[1] += c0
                e[2] += c1
                e[3] += c2
            n += 1
    return buckets, n


def colour_read(r, rect):
    """(background, foreground, dominant share, ink share, ratio) of `rect`: the dominant bucket's mean colour against the
    bucket of at least FG_SHARE (and 4 pixels) farthest from it in contrast; ink is the share of pixels INK_DIST or more from the background.
    None for an empty rectangle."""
    step = 1 if area(rect) <= 120_000 else 2
    buckets, n = region_colours(r, rect, step)
    if not n:
        return None
    mean = {k: (e[1] / e[0], e[2] / e[0], e[3] / e[0]) for k, e in buckets.items()}
    dom = max(buckets, key=lambda k: buckets[k][0])
    bg = mean[dom]
    fg, best = bg, 1.0
    ink = 0
    for k, e in buckets.items():
        c = mean[k]
        if max(abs(c[0] - bg[0]), abs(c[1] - bg[1]), abs(c[2] - bg[2])) >= INK_DIST:
            ink += e[0]
        if k == dom or e[0] < max(4, FG_SHARE * n):
            continue
        ratio = contrast_ratio(bg, c)
        if ratio > best:
            fg, best = c, ratio
    return {"bg": [round(v) for v in bg], "fg": [round(v) for v in fg], "dominantShare": round(buckets[dom][0] / n, 3),
            "inkShare": round(ink / n, 4), "ratio": round(best, 2)}


def is_large(n):
    st = n.get("textStyle") or {}
    size = st.get("sizeDp")
    if size is None:
        return False
    return size >= LARGE_DP or (st.get("bold") and size >= LARGE_BOLD_DP)


def text_findings(unmerged, screen, density, raster):
    """textOutside and contrast over the unmerged tree's text nodes drawn on the screen; nodes under a disabled control
    (WCAG exempts an inactive component), nodes cut by their list's edge and fields' editable text are left out."""
    by_id = {n["id"]: n for n in unmerged}
    live = in_layer(unmerged, DYNAMIC_TAGS)
    out, read = [], 0
    for n in unmerged:
        if not n.get("text") or not visible(n, screen) or clipped(n):
            continue
        if not n.get("enabled", True) or any(not (by_id.get(a) or {}).get("enabled", True) for a in ancestors(n, by_id)):
            continue
        b = n["boundsPx"]
        rect = [max(0, b[0]), max(0, b[1]), min(raster.w, b[2]), min(raster.h, b[3])]
        if area(rect) <= 0:
            continue
        c = colour_read(raster, rect)
        read += 1
        if c is None:
            continue
        if c["inkShare"] < 0.002 or c["ratio"] < NO_INK_RATIO:
            out.append(finding("textOutside", n, density, source="pixels", colours=c,
                               **({"advisory": True, "dynamic": True} if n["id"] in live else {})))
            continue
        need = CONTRAST_LARGE if is_large(n) else CONTRAST
        if c["ratio"] < need:
            out.append(finding("contrast", n, density, ratio=c["ratio"], need=need, large=is_large(n), colours=c,
                               advisory=c["dominantShare"] < BUSY_SHARE or n["id"] in live, dynamic=n["id"] in live,
                               textStyle=n.get("textStyle")))
    return out, read


# T353: the map's own overlays that the bare map (Flights off) does not show, so its tags miss them: the Flights layer's
# status line ("Flights: Getting flight data" while the feed loads, AircraftCard.kt). On a sky view with Flights on, the
# line lay in the tree under the view, and its contrast was read on the view's pixels (2.22: the plot, not the line).
MAP_OVERLAY_TAGS = frozenset({"flightsStatus"})


def map_tags(nodes):
    """The test tags of the map's own controls (the map screen with nothing open): the layer a screen opens over; T353:
    with the map's overlays that only a layer turned on shows ([MAP_OVERLAY_TAGS])."""
    return {n["testTag"] for n in nodes if n.get("testTag")} | MAP_OVERLAY_TAGS


def in_layer(nodes, tags):
    """The ids of the nodes that carry one of `tags` or lie under a node that does."""
    by_id = {n["id"]: n for n in nodes}
    tagged = {n["id"] for n in nodes if n.get("testTag") in tags}
    return {n["id"] for n in nodes if n["id"] in tagged or ancestors(n, by_id) & tagged}


def union(rects):
    rects = [r for r in rects if area(r) > 0]
    if not rects:
        return None
    return [min(r[0] for r in rects), min(r[1] for r in rects), max(r[2] for r in rects), max(r[3] for r in rects)]


def covered_finding(merged, layer_ids, screen, density):
    """On a screen opened over the map: the map's controls that are still in the tree (TalkBack reaches them) where the
    screen's own controls are drawn, as one finding (`count`, `labels`), its rectangle the screen's controls' extent."""
    own = [n for n in merged if n["id"] not in layer_ids and visible(n, screen) and (n.get("clickable") or label_of(n))]
    area_ = union([n["boundsPx"] for n in own])
    if not area_:
        return None
    under = [n for n in merged if n["id"] in layer_ids and visible(n, screen) and (n.get("clickable") or label_of(n))
             and width(intersect(n["boundsPx"], area_)) > 0 and height(intersect(n["boundsPx"], area_)) > 0]
    if not under:
        return None
    # Keyed by the whole screen: the screen's extent moves with its content (a longer track list).
    return finding("covered", {"text": "map controls under the screen", "boundsPx": [0, 0, screen[0], screen[1]]}, density,
                   count=len(under), areaPx=area_, labels=[label_of(n)[:40] for n in under][:12])


def layout_away(layout, density):
    """`GET /layout` `semanticsAway` as textOutside findings (the layout rule's elements whose semantics are not where drawn)."""
    out = []
    for a in (layout or {}).get("semanticsAway") or []:
        rect = a.get("semanticsPx") or a.get("rectPx") or a.get("drawnPx") or [0, 0, 0, 0]
        n = {"text": a.get("name") or a.get("id") or "", "boundsPx": [round(v) for v in rect]}
        out.append(finding("textOutside", n, density, source="layout", away=a))
    return out


def dump_counts(nodes, density):
    """The `uiautomator dump`'s clickable nodes and how many a check from the dump alone would call under 48 dp."""
    cl = [n for n in nodes if n.get("clickable") and n.get("bounds") and n.get("pkg", PACKAGE) == PACKAGE]
    small = [n for n in cl if min(width(n["bounds"]), height(n["bounds"])) / density < MIN_DP]
    return {"clickable": len(cl), "under48ByDump": len(small)}


def entry_of(screen, f):
    return {"screen": screen, "kind": f["kind"], "label": key_label(f["label"]), "boundsDp": [round(v) for v in f["boundsDp"]]}


def same_key(e, f_entry):
    """The same screen (with its font scale), kind and label."""
    return e["screen"] == f_entry["screen"] and e["kind"] == f_entry["kind"] and e["label"] == f_entry["label"]


def matches(e, f_entry, tol=MATCH_DP, tol_y=MATCH_Y_DP):
    """The same key and the same place: left, right and height within `tol`, the top within `tol_y`. T319: compare() pairs
    a label that is alone on its screen whatever this says (a place past it is `moved`); this pairs twins and unlabelled
    lines."""
    if not same_key(e, f_entry):
        return False
    a, b = e["boundsDp"], f_entry["boundsDp"]
    return abs(a[0] - b[0]) <= tol and abs(a[2] - b[2]) <= tol and abs(a[1] - b[1]) <= tol_y and \
        abs((a[3] - a[1]) - (b[3] - b[1])) <= tol


def distance(e, f_entry):
    """How far apart two lines' bounds are in dp (the sum over the four edges): the nearest pair first among twins."""
    return sum(abs(x - y) for x, y in zip(e["boundsDp"], f_entry["boundsDp"]))


def compare(baseline, entries):
    """(new, gone, matched, moved): each finding entry against the baseline's entries, one to one (T319).

    Lines are grouped by (screen, kind, label). A key that occurs once among the findings and once in the baseline is a
    match wherever the finding sits: a card that grows a row moves every line under it, and the accepted finding is still
    the same one. Where a key occurs more than once on a side (twins, the two "‹ Settings" of a settings page), the pairs
    go nearest first, a pair within the tolerances (matches()) before any pair past them. An unlabelled line (label "-")
    is matched by place only, as before T319: first a finding in order, then the first baseline line within the
    tolerances. A new label, or a kind that changed, has no line of its key: new. `matched` counts every pair; `moved`
    lists the pairs past the tolerances (each the finding with `wasDp`, the baseline line's bounds), which never make the
    part red."""
    def key(e):
        return e["screen"], e["kind"], e["label"]

    base_by, found_by = {}, {}
    for i, e in enumerate(baseline):
        base_by.setdefault(key(e), []).append(i)
    for j, f in enumerate(entries):
        found_by.setdefault(key(f), []).append(j)
    paired = {}  # finding index -> baseline index
    for k, js in found_by.items():
        is_ = base_by.get(k) or []
        if not is_:
            continue
        if k[2] == "-":
            left = list(is_)
            for j in js:
                hit = next((i for i in left if matches(baseline[i], entries[j])), None)
                if hit is not None:
                    left.remove(hit)
                    paired[j] = hit
        elif len(is_) == 1 and len(js) == 1:
            paired[js[0]] = is_[0]
        else:
            ranked = sorted((not matches(baseline[i], entries[j]), distance(baseline[i], entries[j]), j, i)
                            for i in is_ for j in js)
            used_i, used_j = set(), set()
            for _far, _d, j, i in ranked:
                if i in used_i or j in used_j:
                    continue
                used_i.add(i)
                used_j.add(j)
                paired[j] = i
    new = [f for j, f in enumerate(entries) if j not in paired]
    taken = set(paired.values())
    # T541: a line with `comesAndGoes` (a finding seen in some runs and not in others) is never gone, so --prune keeps it.
    gone = [e for i, e in enumerate(baseline) if i not in taken and not e.get("comesAndGoes")]
    moved = [dict(entries[j], wasDp=list(baseline[i]["boundsDp"])) for j, i in sorted(paired.items())
             if not matches(baseline[i], entries[j])]
    return new, gone, len(paired), moved


def replay(a11y_json, baseline_path):
    """T319: a saved run (the sweep's a11y.json, the report this tool prints) against a baseline file, with no device: the
    same comparison a live run makes, from the run's non-advisory findings."""
    with open(a11y_json, encoding="utf-8") as f:
        run_report = json.load(f)
    entries = [entry_of(s["screen"], f) for s in run_report.get("screens") or [] for f in s.get("findings") or []
               if not f.get("advisory")]
    missing = not os.path.isfile(baseline_path)
    base = [] if missing else load_baseline(baseline_path)
    new, gone, matched, moved = compare(base, entries)
    return {"part": "a11y", "replay": a11y_json, "ok": not new,
            "counts": {"findings": len(entries), "entries": len(base), "matched": matched, "moved": len(moved),
                       "new": len(new), "gone": len(gone)},
            "baseline": {"file": baseline_path, "entries": len(base), "matched": matched, "new": new, "moved": moved,
                         "gone": gone, **({"missing": True} if missing else {})}}


BASELINE_ABOUT = ("T270: the accessibility part's known findings (tools/android-a11y.py, sweep part a11y). One line per "
                  "finding: screen:font scale, kind, text or description (digits as #) and bounds in dp. A finding matches the "
                  "line of its screen, kind and label wherever it sits when that label is alone there on both sides (listed as "
                  "moved past the tolerances); twins pair nearest first, and unlabelled lines (-) by place only (left, right and "
                  "height within 6 dp, the top within 48). The part is red only on a finding no line lists. A task that fixes a "
                  "node strikes its line; a new line only with the reason in the dated log.")


def baseline_text(entries, about=BASELINE_ABOUT, taken=None, keep_order=False):
    """The baseline file: one entry a line, sorted, so a later task strikes one line."""
    rows = list(entries) if keep_order else sorted(entries, key=lambda e: (e["screen"], e["kind"], e["label"], e["boundsDp"]))
    head = json.dumps({"about": about, "taken": taken}, ensure_ascii=False)[:-1]
    lines = [json.dumps(e, ensure_ascii=False) for e in rows]
    return head + ', "entries": [\n' + ",\n".join(lines) + "\n]}\n"


def load_baseline(path):
    with open(path, encoding="utf-8") as f:
        return json.load(f).get("entries") or []


# ---------------------------------------------------------------------------------------------------
# The sheet

def outline(r, rect, colour, w=4):
    x0, y0, x1, y1 = [int(v) for v in rect]
    x0, y0 = max(0, x0), max(0, y0)
    x1, y1 = min(r.w, x1), min(r.h, y1)
    if x1 <= x0 or y1 <= y0:
        return
    check.fill(r, x0, y0, x1 - x0, min(w, y1 - y0), colour)
    check.fill(r, x0, max(y0, y1 - w), x1 - x0, min(w, y1 - y0), colour)
    check.fill(r, x0, y0, min(w, x1 - x0), y1 - y0, colour)
    check.fill(r, max(x0, x1 - w), y0, min(w, x1 - x0), y1 - y0, colour)


def mark(raster, findings):
    """A copy of the frame with each finding's node outlined in its kind's colour (advisory ones thin)."""
    r = check.Raster(raster.w, raster.h, bytearray(raster.data))
    for f in findings:
        outline(r, f["boundsPx"], KIND_COLOURS.get(f["kind"], (255, 0, 0)), 2 if f.get("advisory") else 5)
    return r


# ---------------------------------------------------------------------------------------------------
# The device

def log(*a):
    print("[a11y]", *a, file=sys.stderr, flush=True)


class Srv:
    """The app's debug server through the forwarded host port, with the token from logcat; re-reads it after a restart."""

    def __init__(self, exe, serial, port):
        self.exe, self.serial, self.port, self.token = exe, serial, port, None
        # T335: the launch check reads only crashes since this launch: the device clock when the tool took over the app
        # (the sweep launched it), and from restart_app the clock before its force-stop (a `since` of None reads the
        # whole crash buffer, where an earlier launch's crash would be reported as this one's).
        self.since = self.device_now()

    def device_now(self):
        return debug.device_now(self.exe, self.serial)

    def reset(self, since=None):
        """The token read again at the next call; `since` (the clock before a launch) when the app was launched again."""
        self.token = None
        if since is not None:
            self.since = since

    def call(self, method, path, body=None, timeout=60.0, ctype="application/json"):
        """(status, JSON or None)."""
        for attempt in range(3):
            if self.token is None:
                _, self.token = debug.bootstrap(self.exe, self.serial, self.port, timeout=60.0, since=self.since)
            req = urllib.request.Request(f"http://127.0.0.1:{self.port}{path}", data=body, method=method,
                                         headers={"X-Dystopo-Token": self.token, "Content-Type": ctype})
            try:
                with urllib.request.urlopen(req, timeout=timeout) as r:
                    raw = r.read()
                    code = r.status
            except urllib.error.HTTPError as e:
                raw, code = e.read(), e.code
                if code == 401 and attempt < 2:
                    self.token = None
                    continue
            except (OSError, urllib.error.URLError):
                if attempt == 2:
                    raise
                self.token = None
                time.sleep(1.0)
                continue
            try:
                return code, json.loads(raw.decode("utf-8")) if raw else None
            except ValueError:
                return code, None
        return None, None

    def ok(self, method, path, **kw):
        code, j = self.call(method, path, **kw)
        if code is None or code >= 400:
            raise RuntimeError(f"{method} {path}: {code} {json.dumps(j)[:300] if j is not None else ''}")
        return j


def settle(dev, timeout=8.0, quiet=0.002):
    """Raw frames until two in a row 0.6 s apart agree (changed share under `quiet`), or `timeout`; the last frame."""
    deadline = time.time() + timeout
    _, prev = dev.frame()
    while True:
        time.sleep(0.6)
        _, cur = dev.frame()
        if check.changed_share(prev, cur, samples=120) <= quiet or time.time() > deadline:
            return cur
        prev = cur


def set_font_scale(dev, srv, scale, timeout=20.0):
    dev.shell("settings", "put", "system", "font_scale", f"{scale}")
    deadline = time.time() + timeout
    while time.time() < deadline:
        try:
            code, j = srv.call("GET", "/semantics?tree=merged", timeout=15)
            if code == 200 and abs((j or {}).get("fontScale", 0) - scale) < 0.01:
                return True
        except (OSError, RuntimeError):
            srv.reset()
        time.sleep(1.0)
    return False


def close_all(srv):
    """Every overlay the screens open, closed (each call may answer an error when there is nothing to close), and a fresh
    fix at Paradise, so the readout strip never reads a stale fix's age. T373: the track bar's panel folded (`bar=0`, as its
    Hide does): opening the Tracks and routes screen unfolds it and closing the screen leaves it so, which gave every screen
    after `tracks-routes:1.0` (and all of the 2.0 pass) another layout than a hand run of the same screen."""
    for method, path in (("POST", f"/location?lat={PARADISE[0]}&lon={PARADISE[1]}&accuracy=8"), ("POST", "/settings/ui?open=0"), ("POST", "/packs/ui?show=false"), ("POST", "/tracks/ui?open=0"),
                         ("POST", "/tracks/ui?bar=0"),
                         ("POST", "/tracks/picker?open=close"), ("POST", "/tracks/close"), ("POST", "/map/longpress/cancel"),
                         ("POST", "/nav/stop"), ("POST", "/route/details?open=0"), ("POST", "/route/clear"),
                         ("POST", "/online/chip?open=0"), ("POST", "/help/close"), ("POST", "/gnss/ui?open=0")):
        try:
            srv.call(method, path, timeout=20)
        except (OSError, RuntimeError):
            pass


def plan_route(srv, timeout=400):
    """POST /route Paradise to Panorama, waiting out a graph still building (503) up to `timeout` s."""
    deadline = time.time() + timeout
    while True:
        code, j = srv.call("POST", f"/route?from={PARADISE[0]},{PARADISE[1]}&to={PANORAMA[0]},{PANORAMA[1]}&mode=hike&wait=60000", timeout=120)
        if code == 200:
            return j
        if code != 503 or time.time() > deadline:
            raise RuntimeError(f"POST /route: {code} {json.dumps(j)[:200]}")
        time.sleep(5)


class Ctx:
    def __init__(self, dev, srv, args):
        self.dev, self.srv, self.args = dev, srv, args
        self.track_id = None
        self.recorded = None
        self.packs_aside = False
        self.best_start = None


def scr_map(c):
    pass


def scr_longpress(c, timeout=30.0):
    # T334: the card's sight line stands on the fresh fix at Paradise that close_all injects; the press waits for it
    # (`wait=`, the route's own bound), then the card is polled until the line is worked out, at most `timeout` s.
    j = c.srv.ok("POST", f"/map/longpress?lat={RAINIER_VIEW[0]}&lon={RAINIER_VIEW[1]}&wait=20000") or {}
    deadline = time.time() + timeout
    while ((j.get("sight") or {}).get("state") == "working") and time.time() < deadline:
        time.sleep(0.5)
        j = c.srv.ok("GET", "/map/longpress") or {}


def scr_online(c):
    c.srv.ok("POST", "/online/chip?open=1")


# T280: Trip details' start-time line is there or not by the clock. Planned at 5:19 PM Eastern on a November day (the
# closing sweep of wave 32) every start ties (`bestStart` kind `any`) and the card draws no line; at 6:18 PM it reads
# "Start at 11:45 AM tomorrow for the most sun", at 3:00 PM "Your start time is the sunniest". Without the line the card
# was 54 dp shorter and the four lines above it 54 dp lower than the baseline's. The route screens plan at a fixed
# instant (the debug clock of `POST /nav/shade`, which the start-time sweep reads: 8:00 AM at Rainier on a past date, so
# no answer the app cached for today's date is reused) and a fixed air temperature (the sun aim, whatever a weather
# station says), wait for the line to be worked out ("Start at 11:30 AM for the most sun"), and put the clock back after.
BEST_START_AT = "2026-11-09T16:00:00Z"
BEST_START_TEMP_C = 5


def pin_clock(c):
    c.srv.ok("POST", f"/nav/shade?at={BEST_START_AT}&tempC={BEST_START_TEMP_C}")


def unpin_clock(c):
    c.srv.call("POST", "/nav/shade?at=now&tempC=", timeout=20)


def wait_best_start(c, timeout=120.0):
    """The card's start-time line once it is worked out (`card.lines.bestStart` no longer `working`): its state and text,
    with the sweep's answer from `GET /route` `bestStart` (`state`, `kind`, `now`, the temperature's source, any error), so
    a frame taken without the line says why."""
    deadline = time.time() + timeout
    line = {}
    while time.time() < deadline:
        j = c.srv.ok("GET", "/route?wait=0") or {}
        line = ((j.get("card") or {}).get("lines") or {}).get("bestStart") or {}
        if line.get("state") not in (None, "working"):
            b = j.get("bestStart") or {}
            return {"state": line.get("state"), "text": line.get("text"), "answer": b.get("state"), "kind": b.get("kind"),
                    "now": b.get("now"), "tempSource": (b.get("temperature") or {}).get("source"), "error": b.get("error")}
        time.sleep(1.0)
    raise RuntimeError(f"the start-time line still working after {timeout:.0f} s: {json.dumps(line)[:200]}")


def scr_route(c):
    pin_clock(c)
    plan_route(c.srv)
    c.srv.ok("POST", "/route/details?open=0")
    c.srv.ok("POST", "/route/card?expanded=1")  # T479: the card's rest (From, To, the directions, Trip details); compact: route-card-compact


def scr_route_details(c):
    pin_clock(c)
    plan_route(c.srv)
    c.srv.ok("POST", "/route/details?open=1")
    c.srv.ok("POST", "/route/card?expanded=1")  # T479
    c.best_start = wait_best_start(c)


# T300: the navigation screen read what the parts before it left. The off-route line adds the way to turn when the app has
# a heading ("Head NW 3.7 mi to rejoin (behind-right)", a line taller than the baseline's), and the app keeps one: a
# simulated heading (`/camera/heading`, `/location?bearing=`), the course between the last two fixes 5 m to 2 km apart
# (controls/Heading.kt keeps it, however old, until a jump), or the compass while facing; the device tour's replay left a
# course when a11y ran next to it, and a startup part's cold launches cleared it. The camera button reads "Heading up"
# in north-up and "North up" in facing, which persists across restarts. So the screen's setup pins all three: no
# simulated heading, north-up, and a fix 7 km off (a jump, which drops the course) before the fix at Paradise again;
# then checks the started navigation has no heading and the map is north-up, and skips the screen with the reason when not.
NAV_JUMP = (46.7500, -121.8120)  # Longmire, about 7 km from Paradise: farther than Heading.JUMP_M (2 km)
NAV_PIN_S = 6.0  # how long the started navigation may take to read the pinned state


def pin_nav_state(c):
    """What the screen found (logged: the orientation and the app's heading, `GET /camera`), then the pin."""
    o = (c.srv.ok("GET", "/camera") or {}).get("orientation") or {}
    log(f"navigation: found orientation {o.get('mode')}, heading {json.dumps(o.get('heading'))[:300]}")
    c.srv.ok("POST", "/camera/heading")
    c.srv.ok("POST", "/camera/orientation?mode=north-up")
    for lat, lon in (NAV_JUMP, PARADISE):
        c.srv.ok("POST", f"/location?lat={lat}&lon={lon}&accuracy=8")
        time.sleep(0.5)


def nav_state(c, timeout=None):
    """(heading, orientation) once navigation reads no heading and the map is north-up, else after `timeout`: the
    navigation's heading (`GET /nav` `heading`) and the map's orientation mode (`GET /camera`)."""
    deadline = time.time() + (NAV_PIN_S if timeout is None else timeout)
    while True:
        heading = (c.srv.ok("GET", "/nav") or {}).get("heading") or {}
        mode = ((c.srv.ok("GET", "/camera") or {}).get("orientation") or {}).get("mode")
        if (heading.get("deg") is None and mode == "north-up") or time.time() > deadline:
            return heading, mode
        time.sleep(0.5)


def scr_nav(c):
    pin_nav_state(c)
    c.srv.ok("POST", f"/nav/start?track={c.track_id}")
    heading, mode = nav_state(c)
    log(f"navigation: heading {json.dumps(heading)}, orientation {mode}")
    if heading.get("deg") is not None or mode != "north-up":
        raise RuntimeError(f"the pinned state did not hold: heading {json.dumps(heading)}, orientation {mode}")


def scr_profile(c):
    c.srv.ok("POST", f"/tracks/{c.track_id}/profile")


def scr_activity(c):
    c.srv.ok("POST", "/tracks/picker?open=mode")


def scr_record_as(c):
    chip = (c.srv.ok("GET", "/tracks/picker").get("chip") or {})
    if not chip.get("askOnRecord", True):
        raise RuntimeError("recordAskActivity is off: Record starts at once, no picker")
    c.srv.ok("POST", "/tracks/picker?open=new")


def scr_recording(c):
    c.srv.ok("POST", f"/location?lat={PARADISE[0]}&lon={PARADISE[1]}&accuracy=8")
    j = c.srv.ok("POST", "/tracks/record?activity=foot")
    c.recorded = ((j or {}).get("recording") or {}).get("id") or (j or {}).get("id")
    c.srv.ok("POST", "/tracks/ui?bar=1")  # T373: the panel unfolded (it was the Activity picker's, left by close_all)


def end_recording(c):
    code, j = c.srv.call("POST", "/tracks/stop")
    tid = c.recorded or ((j or {}).get("track") or {}).get("id") or (j or {}).get("id")
    if tid:
        c.srv.call("DELETE", f"/tracks/{tid}")
    c.recorded = None


def scr_tracks(c):
    c.srv.ok("POST", "/tracks/ui?open=1")


def scr_packs(c):
    c.srv.ok("POST", "/packs/ui?show=true")


def settings_page(group):
    def fn(c):
        c.srv.ok("POST", f"/settings/open?group={group}")
        if group == "navigation":
            scroll_to_whole(c, STEERING_ROW_TEXTS)  # T330: the page's last row, Panorama steering, with its help and choices
    return fn


# T330
STEERING_ROW_TEXTS = ("Panorama steering", "Follow phone")


def scroll_to_whole(c, texts, swipes=14):
    """T330: swipes the open settings page up (adb input swipe on its lower half) until every text of [texts] is drawn
    whole on the screen (its node's bounds as tall as its size), at most [swipes] times; the page is a plain scrolling
    column, so the rows below the fold are in the tree but clipped to nothing."""
    for _ in range(swipes + 1):
        sem = c.srv.ok("GET", "/semantics") or {}
        screen_h = (sem.get("screenPx") or [0, 2400])[1]
        whole = set()
        for w in sem.get("windows") or []:
            for n in w.get("merged") or []:
                t = (n.get("text") or "").replace("✓ ", "")
                b, s = n.get("boundsPx") or [0, 0, 0, 0], n.get("sizePx") or [0, 0]
                if t in texts and s[1] > 0 and b[3] - b[1] >= s[1] - 1:
                    whole.add(t)
        if whole >= set(texts):
            time.sleep(0.5)
            return True
        c.dev.shell("input", "swipe", "540", str(int(screen_h * 0.85)), "540", str(int(screen_h * 0.45)), "300")
        time.sleep(0.8)
    return False
# end T330


def scr_help_drive(c):
    """T288: an open help pop-up (the list had none): Plan drives for's, over its settings page (`POST /help/open` brings the
    page up; close_all's `/help/close` closes both)."""
    c.srv.ok("POST", "/help/open?key=settings.drivePreference")


def scr_horizon(c):
    """T307, T308: the Horizon view (Settings > Navigation and tracking > Horizon view; the GPS view, screen `gps`, before
    T308), over the map, with its layers as set (all on by default): the emulator's satellites, the terrain's skyline, the
    peaks on it and the sun's path at Paradise."""
    c.srv.ok("POST", "/horizon/ui?open=1")
    time.sleep(3.0)  # the first status, the horizon's sweep and the peaks


def end_horizon(c):
    c.srv.call("POST", "/horizon/ui?open=0")


# T321
SUMMIT = (46.8529, -121.7604)  # Mount Rainier's summit (a public place)


def scr_horizon_elsewhere(c):
    """T321 (T317's follow-up): the Horizon view at a chosen point, Mount Rainier's summit, as "Sky from here" opens it
    (the amber place line with "Back to here", Satellites and Flights disabled, their note), with the first peak of its
    list picked (its line under the heading and its "View from here")."""
    c.srv.ok("POST", f"/horizon/ui?lat={SUMMIT[0]}&lon={SUMMIT[1]}&wait=90000", timeout=150.0)
    peaks = ((c.srv.ok("GET", "/horizon?wait=30000", timeout=90.0) or {}).get("peaks") or {}).get("peaks") or []
    if peaks:
        c.srv.ok("POST", "/horizon?select=" + urllib.parse.quote(peaks[0]["name"]))
    time.sleep(1.0)
# end T321


# T326
def scr_panorama(c):
    """T326: the Panorama view at the fix (Paradise), opened by the switch's route as a tap on its third segment does, its
    skyline swept to the view range and its peaks named: the plot (its spoken label and four actions), the zoom buttons, the
    pane's place line, heading, Peaks toggle and list. T351: the lens fills the window; on it Layers, List view, Follow phone
    and the zoom buttons (the heading and toggles are behind Layers: panorama-layers)."""
    c.srv.ok("POST", "/settings?aircraft=1")  # T327: Flight tracking on, so "Show:" has its four toggles
    # T330: the view in Drag (its four actions, "Follow phone" off) whatever an earlier run left; put back at the end.
    c.steering_found = (c.srv.ok("GET", "/settings") or {}).get("panoramaSteering")
    c.srv.ok("POST", "/settings?panoramaSteering=drag")
    c.srv.ok("POST", "/horizon/switch?to=panorama", timeout=30.0)
    c.srv.ok("GET", "/panorama?wait=60000", timeout=120.0)
    time.sleep(1.0)


def end_panorama(c):
    c.srv.call("POST", "/horizon/switch?to=map")
    c.srv.call("POST", "/settings?aircraft=0")  # T327
    found = getattr(c, "steering_found", None)  # T330: the steering setting as it was found
    if found:
        c.srv.call("POST", f"/settings?panoramaSteering={found}")
# end T326


# T327
def scr_panorama_flights(c):
    """T327: the Panorama view with the Flights layer on T311's replay fixture, turned to the closest flight low in the sky (dots, tails
    and names through the lens, the credit in the plot's corner). T344: the Flights list is the List view's now
    (`panorama-list`), so no scroll."""
    with open(FLIGHTS_REPLAY, "rb") as f:
        c.srv.ok("POST", "/aircraft/replay?name=a11y&undulationM=-18.4&wait=3500", body=f.read())
    c.srv.ok("POST", "/horizon?flights=1&skyRange=all")
    c.srv.ok("POST", "/horizon/switch?to=panorama", timeout=30.0)
    c.srv.ok("GET", "/panorama?wait=60000", timeout=120.0)
    time.sleep(4.0)  # a poll
    j = c.srv.ok("GET", "/panorama") or {}
    aircraft = (((j.get("layers") or {}).get("flights") or {}).get("aircraft")) or []
    low = [a for a in aircraft if 2 <= a[3] <= 30] or aircraft  # the closest low in the sky: the skyline and several flights in view
    if low:
        c.srv.ok("POST", f"/panorama?bearing={low[0][2]}")
    time.sleep(1.0)


def end_panorama_flights(c):
    c.srv.call("POST", "/horizon?flight=none")
    c.srv.call("POST", "/horizon/switch?to=map")
    c.srv.call("POST", "/aircraft/replay?stop=1&undulationM=none&wait=0")
    c.srv.call("POST", "/settings?aircraft=0")
# end T327


# T311
FLIGHTS_REPLAY = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "shared", "src", "commonTest", "resources", "aircraft", "rainier-replay.json")


def scr_flights(c):
    """T311: the Flights layer on the replay fixture with the nearest aircraft's card up (its title, Close and help icon,
    its lines), over the map at the Rainier pack."""
    c.srv.ok("POST", "/camera?lat=46.86&lon=-121.45&zoom=8.6&bearing=0")
    with open(FLIGHTS_REPLAY, "rb") as f:
        c.srv.ok("POST", "/aircraft/replay?name=a11y&undulationM=-18.4&wait=3500", body=f.read())
    c.srv.ok("POST", "/aircraft?select=c0ffe1&wait=1500")


def end_flights(c):
    c.srv.call("POST", "/aircraft?select=none&wait=0")
    c.srv.call("POST", "/aircraft/replay?stop=1&undulationM=none&wait=0")
    c.srv.call("POST", "/settings?aircraft=0")
# end T311


# T312
def scr_horizon_flights(c):
    """T312: the Horizon view with the Flights layer on T311's replay fixture (dots, tails and names on the plot, its
    toggle) and the area under the heading scrolled to the Flights list (each row a button)."""
    with open(FLIGHTS_REPLAY, "rb") as f:
        c.srv.ok("POST", "/aircraft/replay?name=a11y&undulationM=-18.4&wait=3500", body=f.read())
    c.srv.ok("POST", "/horizon?flights=1&skyRange=all")
    c.srv.ok("POST", "/horizon/ui?open=1")
    time.sleep(4.0)  # the horizon's sweep, the peaks and a poll
    c.srv.ok("POST", "/horizon?scroll=450")


def end_horizon_flights(c):
    c.srv.call("POST", "/horizon?flight=none")
    c.srv.call("POST", "/horizon/ui?open=0")
    c.srv.call("POST", "/aircraft/replay?stop=1&undulationM=none&wait=0")
    c.srv.call("POST", "/settings?aircraft=0")
# end T312


def scr_share(c):
    c.srv.ok("POST", "/share/start")


def end_share(c):
    c.srv.call("POST", "/share/stop")


def restart_app(c):
    since = c.srv.device_now()  # T335: before the launch, for its launch check
    c.dev.shell("am", "force-stop", PACKAGE)
    time.sleep(1.0)
    c.dev.shell("am", "start", "-W", "-n", ACTIVITY, timeout=180)
    c.srv.reset(since)
    deadline = time.time() + 90
    while True:
        try:
            code, j = c.srv.call("GET", "/health", timeout=15)
            if code == 200:
                break
        except (OSError, RuntimeError):
            c.srv.reset()
        if time.time() > deadline:
            raise RuntimeError("the app's debug server did not answer after a restart")
        time.sleep(1.0)
    time.sleep(3.0)


def scr_first_run(c):
    """The packs moved aside in files/packs (run-as), the app restarted: the card shows; put back by end_first_run."""
    c.dev.shell(f"run-as {PACKAGE} sh -c 'mkdir -p files/a11y-aside && mv files/packs/*.pmtiles files/a11y-aside/'", timeout=120)
    c.packs_aside = True
    restart_app(c)
    c.srv.call("POST", "/firstrun/dismiss?undo=1")
    deadline = time.time() + 30
    while time.time() < deadline:
        if (c.srv.ok("GET", "/firstrun") or {}).get("cardVisible"):
            return
        time.sleep(1.0)
    raise RuntimeError("the first-run card did not show with no pack")


def end_first_run(c):
    if c.packs_aside:
        c.dev.shell(f"run-as {PACKAGE} sh -c 'mv files/a11y-aside/*.pmtiles files/packs/ && rmdir files/a11y-aside'", timeout=120)
        c.packs_aside = False
        restart_app(c)
        c.srv.call("POST", f"/camera?lat={RAINIER_VIEW[0]}&lon={RAINIER_VIEW[1]}&zoom={RAINIER_VIEW[2]}")


# T332
# T418: Aconcagua (a public area of areas.json), outside the Rainier pack and loaded by no other part, so nothing draws there
# but the world overview and the line shows; Mont Blanc (before) is loaded online by the tour, and since T418 a map drawn
# from tiles viewed earlier has no line (the status chip says it).
OUTSIDE_VIEW = (-32.653, -70.011, 10)


def scr_map_outside(c):
    """T332: the phone holds the Rainier pack and the view is at Aconcagua with no online source and nothing drawn there but
    the overview: "No offline map here · Offline maps" (T418: a small notice above the bottom controls), Recentre, the scale bar and the switch kept. The online sources (the server
    and the phone's own reading of the public sources) are turned off and put back by end_map_outside."""
    s = c.srv.ok("GET", "/settings") or {}
    d = c.srv.ok("GET", "/firstrun/direct") or {}
    c.online_before = (s.get("server") or "", bool(d.get("enabled", True)))
    c.srv.ok("POST", "/settings?server=")
    c.srv.ok("POST", "/firstrun/direct?on=0")
    c.srv.ok("POST", f"/camera?lat={OUTSIDE_VIEW[0]}&lon={OUTSIDE_VIEW[1]}&zoom={OUTSIDE_VIEW[2]}&bearing=0")
    deadline = time.time() + 30
    while True:
        j = c.srv.ok("GET", "/firstrun") or {}
        if j.get("mapMessage") == "outside" and j.get("actionShown"):
            break
        if time.time() > deadline:
            raise RuntimeError(f"the outside line did not show: mapMessage {j.get('mapMessage')}, mapHolds {json.dumps(j.get('mapHolds'))}")
        time.sleep(0.5)
    time.sleep(1.0)


def end_map_outside(c):
    server, direct = getattr(c, "online_before", ("", True))
    c.srv.call("POST", "/settings?server=" + urllib.parse.quote(server, safe=""))
    c.srv.call("POST", f"/firstrun/direct?on={1 if direct else 0}")
    c.srv.call("POST", f"/camera?lat={RAINIER_VIEW[0]}&lon={RAINIER_VIEW[1]}&zoom={RAINIER_VIEW[2]}")
# end T332


# T333
WEAK_HOLD_S = 10  # the weak run the screen asks for in place of five minutes (POST /tracks/weak?holdS=)


def scr_recording_weak(c):
    """T333: a recording at Paradise under the simulated `fault` sky (every satellite weak, many above the rim) with the
    watch's five minutes shortened to WEAK_HOLD_S: the recording panel unfolded with "GPS signal unusually weak", its tap
    and its help icon. State it leaves, each put back by end_recording_weak (also after a failed step): the recording
    (stopped and deleted), the injected sky (`POST /gnss?clear=1`) and the shortened time (`holdS=default`). Fixes are
    injected while it waits, so the state line never reads "Waiting for GPS"."""
    c.srv.ok("POST", "/gnss?case=fault")
    c.srv.ok("POST", f"/tracks/weak?holdS={WEAK_HOLD_S}")
    j = c.srv.ok("POST", "/tracks/record?source=injected&activity=foot")
    c.recorded = ((j or {}).get("started") or {}).get("id")
    c.srv.ok("POST", "/tracks/ui?bar=1")
    deadline = time.time() + 60
    k = 0
    while True:
        c.srv.ok("POST", f"/location?lat={PARADISE[0] + k * 0.00003:.6f}&lon={PARADISE[1]}&accuracy=5")
        k += 1
        w = c.srv.ok("GET", "/tracks/weak") or {}
        if w.get("shown"):
            break
        if time.time() > deadline:
            raise RuntimeError(f"the weak-signal line did not show: {json.dumps(w)[:300]}")
        time.sleep(2.0)
    time.sleep(1.0)


def end_recording_weak(c):
    code, j = c.srv.call("POST", "/tracks/stop")
    tid = c.recorded or ((j or {}).get("track") or {}).get("id") or (j or {}).get("id")
    if tid:
        c.srv.call("DELETE", f"/tracks/{tid}")
    c.recorded = None
    c.srv.call("POST", "/tracks/weak?holdS=default")
    c.srv.call("POST", "/gnss?clear=1")
# end T333


# T331
# The Panorama following the phone with everything Follow adds on screen: a simulated attitude (true bearing 60, 20
# degrees down, rolled 25) so nothing depends on the emulator's sensor; Mount Rainier the target, off the view to the
# left (the arrow a sign, no edge and no tap); a heading correction of 4 degrees (its line and Reset at the lower left);
# a simulated accuracy status of 1 (low), so the weak-compass line stands under the plot after its 2 s. Flight tracking
# is left as it is. Each pin is put back by end_panorama_attitude, also after a failed setup (the steering setting as
# found, the simulated attitude and status cleared, the target and the correction let go).
PANORAMA_ATTITUDE = "60,-20,25"


def scr_panorama_attitude(c):
    c.attitude_steering_found = (c.srv.ok("GET", "/settings") or {}).get("panoramaSteering")
    c.srv.ok("POST", "/settings?panoramaSteering=follow")
    c.srv.ok("POST", "/horizon/switch?to=panorama", timeout=30.0)
    c.srv.ok("GET", "/panorama?wait=60000", timeout=120.0)
    c.srv.ok("POST", f"/panorama?attitude={PANORAMA_ATTITUDE}&attitudeNoise=0")
    c.srv.ok("POST", "/panorama?target=" + urllib.parse.quote("peak:Mount Rainier"))
    c.srv.ok("POST", "/panorama?correction=4&compassStatus=1")
    deadline = time.time() + 10
    while True:
        j = c.srv.ok("GET", "/panorama") or {}
        if (j.get("hint") or {}).get("shown") and j.get("arrow") and j.get("correctionDeg") is not None:
            break
        if time.time() > deadline:
            raise RuntimeError(f"Follow's screen did not stand: hint {json.dumps(j.get('hint'))}, arrow {json.dumps(j.get('arrow'))}, correction {j.get('correctionDeg')}")
        time.sleep(0.5)
    time.sleep(1.0)


def end_panorama_attitude(c):
    c.srv.call("POST", "/panorama?compassStatus=none&correction=none&target=none&attitude=none")
    c.srv.call("POST", "/horizon/switch?to=map")
    found = getattr(c, "attitude_steering_found", None)
    c.srv.call("POST", f"/settings?panoramaSteering={found or 'drag'}")
# end T331


# T497
# The Panorama with the camera behind it (ADR 0083 pass 1): following a simulated attitude (as panorama-attitude), the
# backdrop on (the debug build is installed with its permissions granted) and the frame held, so the Camera switch, the
# frozen frame's line and the camera's look stand together; the zoom buttons are gone. Put back by end_panorama_camera,
# also after a failed setup (the freeze let go, the backdrop off, the attitude cleared, the steering as found).
def scr_panorama_camera(c):
    c.camera_steering_found = (c.srv.ok("GET", "/settings") or {}).get("panoramaSteering")
    c.srv.ok("POST", "/settings?panoramaSteering=follow")
    c.srv.ok("POST", "/horizon/switch?to=panorama", timeout=30.0)
    c.srv.ok("GET", "/panorama?wait=60000", timeout=120.0)
    c.srv.ok("POST", f"/panorama?attitude={PANORAMA_ATTITUDE}&attitudeNoise=0")
    c.srv.ok("POST", "/panorama?backdrop=camera", timeout=30.0)
    deadline = time.time() + 15
    while True:
        b = (c.srv.ok("GET", "/panorama") or {}).get("backdrop") or {}
        if b.get("bound") and (b.get("frames") or 0) > 0:
            break
        if time.time() > deadline:
            raise RuntimeError(f"the camera did not come on: {json.dumps({k: b.get(k) for k in ('on', 'permission', 'bound', 'frames', 'error')})}")
        time.sleep(0.5)
    c.srv.ok("POST", "/panorama?freeze=1")
    time.sleep(1.5)


def end_panorama_camera(c):
    c.srv.call("POST", "/panorama?freeze=0")
    c.srv.call("POST", "/panorama?backdrop=none&attitude=none")
    c.srv.call("POST", "/horizon/switch?to=map")
    found = getattr(c, "camera_steering_found", None)
    c.srv.call("POST", f"/settings?panoramaSteering={found or 'drag'}")
# end T497


# T340
def scr_panorama_elsewhere(c):
    """T340: the Panorama at a chosen point, Mount Rainier's summit, as "Sky from here" and then the switch's Panorama open
    it (the amber place line with "Back to here", the terrain line naming what answered: T340's merged read), its skyline
    and peaks drawn."""
    c.elsewhere_steering_found = (c.srv.ok("GET", "/settings") or {}).get("panoramaSteering")
    c.srv.ok("POST", "/settings?panoramaSteering=drag")
    c.srv.ok("POST", f"/horizon/ui?lat={SUMMIT[0]}&lon={SUMMIT[1]}&wait=90000", timeout=150.0)
    c.srv.ok("POST", "/horizon/switch?to=panorama", timeout=30.0)
    c.srv.ok("GET", "/panorama?wait=90000", timeout=150.0)
    time.sleep(1.0)


def end_panorama_elsewhere(c):
    c.srv.call("POST", "/horizon/switch?to=map")
    c.srv.call("POST", "/horizon/ui?open=0")
    found = getattr(c, "elsewhere_steering_found", None)
    if found:
        c.srv.call("POST", f"/settings?panoramaSteering={found}")
# end T340


# T342
def scr_offline_maps_off(c):
    """T342: the Offline maps list with a map switched off: the first row with a "Use on this phone" switch turned off
    (`POST /areas/rows/off`), so the row draws the switch off and its line "Off: not used. ..."; put back on by
    end_offline_maps_off, also after a failed setup."""
    rows = (c.srv.ok("GET", "/areas/rows") or {}).get("rows") or []
    row = next((r for r in rows if r.get("off") is not None), None)
    if row is None:
        raise RuntimeError("no row with a \"Use on this phone\" switch (no map on the phone)")
    c.offline_off_id = row["id"]
    c.srv.ok("POST", "/areas/rows/off?off=1&id=" + urllib.parse.quote(row["id"]), timeout=60.0)
    c.srv.ok("POST", "/packs/ui?show=true")
    time.sleep(2.0)  # the list's poll reads the rows again


def end_offline_maps_off(c):
    rid = getattr(c, "offline_off_id", None)
    if rid:
        c.srv.call("POST", "/areas/rows/off?off=0&id=" + urllib.parse.quote(rid))
    c.srv.call("POST", "/packs/ui?show=false")
# end T342


# T348
STALE_AGE_H = 72  # the age the screen gives the recording's last fix (POST /tracks/stale?lastFixAgeH=)
STALE_DARK = 90  # T373: the track bar's chips are drawn dark (43, 36, 32): no channel of their fill above this


def scr_recording_stale(c):
    """T348: a recording at Paradise whose last fix reads three days old (the debug age, held against the fixes the part injects; no clock moved): the question
    card at the bottom ("This recording stopped getting location updates 3 days ago. ...", Finish it, Keep recording) and
    the turn-back chip on, whose card says "No turn-back time" and how old the last
    location update is. State it leaves, put back by end_recording_stale (also after a failed step): the recording
    (stopped and deleted; its end forgets the debug age).

    T373: the track bar folded ("● 73 ft" and Waypoint; the panel's lines are the `recording` screen's). Unfolded, at font
    2.0 with the sweep's server up (the online column holding its chip and "Already on this phone") this scene never
    settles: at every relayout (the panel's clock ticking is enough; with no fix, no feed, no server or the readout bar off
    it still does) the layout flips, every one to four seconds, between the online column shown with the bar a row under
    it ("Hide" 93 dp from the left) and the column hidden with the bar a column at the right (Hide at 350 dp), the strip
    dropping and restoring its climb with it; and the drawing lags a flip, so the frame showed one arrangement and the
    semantics the other ("Hide" and "Waypoint" read on the map at 2.42 to 2.69: the red sweeps; a caption's box with none
    of its text: "ft/h"), and a tap where Hide was drawn missed it in two of four tries. A fault of the layout rule, left to
    a follow-up. Folded, the layout held for 20 s. The screen also gives snapshot() a check of its frame (stale_drawn:
    the bar's dark chips where the semantics put them), so a frame in another arrangement than its semantics is taken
    again rather than read."""
    c.drawn_check = stale_drawn
    c.srv.ok("POST", f"/location?lat={PARADISE[0]}&lon={PARADISE[1]}&accuracy=8")
    j = c.srv.ok("POST", "/tracks/record?source=injected&activity=foot")
    c.recorded = ((j or {}).get("started") or {}).get("id")
    c.srv.ok("POST", f"/location?lat={PARADISE[0] + 0.0002:.6f}&lon={PARADISE[1]}&accuracy=5")
    c.srv.ok("POST", f"/tracks/stale?lastFixAgeH={STALE_AGE_H}&hold=1")
    c.srv.ok("POST", "/tracks/wayback?on=1")
    c.srv.ok("POST", "/tracks/ui?bar=0")
    deadline = time.time() + 30
    while True:
        s = c.srv.ok("GET", "/tracks/stale") or {}
        if s.get("shown"):
            break
        if time.time() > deadline:
            raise RuntimeError(f"the stale recording's question did not show: {json.dumps(s)[:300]}")
        time.sleep(1.0)
    time.sleep(1.0)


def stale_drawn(raster, sem):
    """T373: None when the track bar's chips are drawn where the semantics put them (each one's rectangle dark, STALE_DARK),
    else which are not."""
    off = []
    for w in sem.get("windows") or []:
        for n in w.get("unmerged") or []:
            if label_of(n) in ("Hide", "Waypoint", "Tracks") and visible(n, sem.get("screenPx") or [raster.w, raster.h]):
                b = n["boundsPx"]
                c = colour_read(raster, [max(0, b[0]), max(0, b[1]), min(raster.w, b[2]), min(raster.h, b[3])]) or {}
                if max(c.get("bg") or [255]) > STALE_DARK:
                    off.append(label_of(n))
    return f"drawn away from its semantics: {', '.join(off)}" if off else None


def end_recording_stale(c):
    code, j = c.srv.call("POST", "/tracks/stop")
    tid = c.recorded or ((j or {}).get("track") or {}).get("id") or (j or {}).get("id")
    if tid:
        c.srv.call("DELETE", f"/tracks/{tid}")
    c.recorded = None
# end T348


# T343
def scr_download_card(c):
    """T343: the Download card ("Download this area", the polygon editor on the view: `POST /areas/draw?map=1`) over the view at Mount Rainier's summit at z13: the
    card opens with what the phone holds there (its first line, `GET /areas/picker` `heldLine`), over the
    live line and Download; closed by end_download_card. The readout strip
    under the card is one overlap line of the baseline: its climb is pinned to no reading (`POST /readout/reset`, then a fresh
    fix at Paradise), since a climb left by an earlier screen's fixes ("climb ↓1.2k ft/h") keyed apart; the pressure keys alike
    with a reading or without ("pressure – mbar", key_label)."""
    c.srv.ok("POST", "/readout/reset")
    c.srv.ok("POST", f"/location?lat={PARADISE[0]}&lon={PARADISE[1]}&accuracy=8")
    c.srv.ok("POST", f"/camera?lat={SUMMIT[0]}&lon={SUMMIT[1]}&zoom=13&bearing=0")
    time.sleep(2.0)
    c.srv.ok("POST", "/areas/draw?map=1&wait=60000", timeout=120.0)
    fix_feed_start(c)  # T360: the strip's caption held at "elevation" through the frame and the semantics
    time.sleep(1.5)


def end_download_card(c):
    fix_feed_stop(c)  # T360
    c.srv.call("POST", "/areas/picker/close")
    c.srv.call("POST", f"/camera?lat={RAINIER_VIEW[0]}&lon={RAINIER_VIEW[1]}&zoom={RAINIER_VIEW[2]}")
# end T343


# T574
def scr_around_circle(c):
    """T574: "Download around here" at Mount Rainier's summit: the editor with a circle of 5 km, its handle on the map and its radius
    as an adjustable line on the card (checked: `circle`). Pinned and closed as download-card is."""
    c.srv.ok("POST", "/readout/reset")
    c.srv.ok("POST", f"/location?lat={PARADISE[0]}&lon={PARADISE[1]}&accuracy=8")
    j = c.srv.ok("POST", f"/areas/around?at={SUMMIT[0]},{SUMMIT[1]}&radiusM=5000&wait=60000", timeout=120.0) or {}
    if j.get("shape") != "circle" or not j.get("circle"):
        raise RuntimeError(f"no circle on the card: shape {j.get('shape')}, circle {j.get('circle')}, error {j.get('error')}")
    fix_feed_start(c)
    time.sleep(1.5)
# end T574


# T344
def scr_panorama_list(c):
    """T344: the List view, the switch's fourth segment, at the fix (Paradise) with the Flights layer on T311's replay
    fixture, opened by the switch's route as a tap on its segment does: the place line, "List view" with its help, "Show:"
    and the four toggles, the terrain line, the Flights list (each row a button), the Peaks list (each row a button), Sun
    and Satellites below. State it leaves, put back by end_panorama_list: the replay and Flight tracking (as
    end_panorama_flights puts them back)."""
    with open(FLIGHTS_REPLAY, "rb") as f:
        c.srv.ok("POST", "/aircraft/replay?name=a11y&undulationM=-18.4&wait=3500", body=f.read())
    c.srv.ok("POST", "/horizon?flights=1&skyRange=all")
    c.srv.ok("POST", "/horizon/switch?to=list", timeout=30.0)
    c.srv.ok("GET", "/skylist?wait=60000", timeout=120.0)
    time.sleep(4.0)  # a poll


def end_panorama_list(c):
    end_panorama_flights(c)
# end T344


# T351
def scr_panorama_layers(c):
    """T351: the Panorama view at the fix (Paradise) with the layers' panel open (POST /panorama?layers=1, as a tap on
    "Layers" does): the heading "Panorama view" with its help, "Show:" and the toggles (Satellites, Peaks, Sun, and
    Flights with Flight tracking on) over the lens, the lens's own controls under the panel. State it leaves, put back by
    end_panorama_layers: the panel closed, Flight tracking off, the steering setting as found."""
    c.srv.ok("POST", "/settings?aircraft=1")  # Flight tracking on, so the panel has its four toggles
    c.layers_steering_found = (c.srv.ok("GET", "/settings") or {}).get("panoramaSteering")
    c.srv.ok("POST", "/settings?panoramaSteering=drag")
    c.srv.ok("POST", "/horizon/switch?to=panorama", timeout=30.0)
    c.srv.ok("GET", "/panorama?wait=60000", timeout=120.0)
    c.srv.ok("POST", "/panorama?layers=1")
    time.sleep(1.0)


def end_panorama_layers(c):
    c.srv.call("POST", "/panorama?layers=0")
    end_panorama(c)
    found = getattr(c, "layers_steering_found", None)
    if found:
        c.srv.call("POST", f"/settings?panoramaSteering={found}")
# end T351


# T363
def readout_gap(c, jump=False):
    """T363: the readout bar in states that are not plain figures: the barometer set to Never (else the emulator's fixed
    sea-level pressure takes over the height 10 s after the last fix), the readout reset, four fixes at Paradise a second
    apart, [jump] then a network fix 3 km north with no height and one back, then 8 s with none: the values dimmed with
    "no fix 8 s" and the bar's "?" marks. snapshot()'s fresh fix just before the frame makes it "resuming" (still dimmed,
    still marked: the dim leaves on the second fix of a run). The barometer's setting as found is put back by
    end_readout_states.

    T372: the pressure entry is switched off for these two screens (put back by end_readout_states): the emulator's
    barometer reaches the readout only 10 s after the last injected fix, so the entry read 1013 mbar in one run and a dash
    with its reason line in the next, a line more or less in the glance view, which moved every line under it."""
    found = c.srv.ok("GET", "/settings") or {}
    c.readout_baro_found = found.get("readoutBarometer")
    c.readout_pressure_found = pressure_shown((found.get("readout") or {}).get("pressure"))
    c.srv.ok("POST", "/settings?readoutBarometer=never")
    c.srv.ok("POST", "/settings?readout.pressure=shown=0")
    c.srv.ok("POST", "/readout/reset")
    for k in range(4):
        c.srv.ok("POST", f"/location?lat={PARADISE[0] + k * 0.00002:.6f}&lon={PARADISE[1]}&accuracy=8&ele=1650")
        time.sleep(1.0)
    if jump:
        c.srv.ok("POST", f"/location?lat={PARADISE[0] + 0.027:.6f}&lon={PARADISE[1]}&accuracy=40&provider=network")
        time.sleep(1.0)
        c.srv.ok("POST", f"/location?lat={PARADISE[0]:.6f}&lon={PARADISE[1]}&accuracy=8&ele=1650")
    time.sleep(8.0)


def pressure_shown(option):
    """T372: the pressure entry's `shown` as `GET /settings` `readout.pressure` has it ("shown=1;pace=0;..."): "1" or "0",
    None when not read."""
    m = re.search(r"(?:^|;)shown=([01])", option or "")
    return m.group(1) if m else None


def scr_readout_states(c):
    """T363: the map with the readout bar dimmed in a gap of the fixes, its values marked with the small "?"."""
    readout_gap(c)
    j = c.srv.ok("GET", "/readout") or {}
    if not any(f.get("mark") for f in ((j.get("bar") or {}).get("fields") or [])):
        raise RuntimeError(f"no value marked: {json.dumps((j.get('bar') or {}).get('fields'))[:300]}")


def end_readout_states(c):
    c.srv.call("POST", "/readout/glance?open=0")
    found = getattr(c, "readout_baro_found", None)
    c.srv.call("POST", f"/settings?readoutBarometer={found or 'auto'}")
    shown = getattr(c, "readout_pressure_found", None)  # T372
    c.srv.call("POST", f"/settings?readout.pressure=shown={shown or '1'}")


# T372: the glance view's scene, as GET /readout/glance reads it once the view holds: the elevation and the climb
# "resuming" (dimmed, the first fix after the gap), and in the last minute the one gap and the two jumps.
GLANCE_SCENE = {"resuming": ("elevation", "climb"), "gaps": 1, "jumps": 2}
GLANCE_TRIES = 3


def glance_scene(g):
    """T372: what is wrong with the held glance view's scene (`GET /readout/glance`), or None when it is GLANCE_SCENE."""
    if not g.get("holding"):
        return "the view does not hold"
    lines = {l.get("kind"): l for l in g.get("lines") or []}
    for kind in GLANCE_SCENE["resuming"]:
        if (lines.get(kind) or {}).get("reasonCode") != "resuming":
            return f"{kind} reads {(lines.get(kind) or {}).get('reasonCode')!r}, not resuming"
    recent = (g.get("notes") or {}).get("recent") or []
    gaps = sum(1 for r in recent if r.startswith("GPS lost"))
    jumps = sum(1 for r in recent if r.startswith("Position jumped"))
    if (gaps, jumps, len(recent)) != (GLANCE_SCENE["gaps"], GLANCE_SCENE["jumps"], gaps + jumps):
        return f"the last minute reads {recent}"
    return None


def scr_glance(c):
    """T363: the glance view (POST /readout/glance?open=1, as a tap on the bar opens it) after a jump and an 8 s gap that a
    fix ended: a line under each value that is not a plain figure (the climb's window filling after the reset) and "In the
    last minute" with the gap and the jumps.

    T372: the view is opened held (`&hold=1`): it stops refreshing once it has drawn the readout, so the frame and the
    semantics read one scene however long the frame and the semantics take (a slow capture let the elevation's caption turn
    to "no fix 6 s" between them, and the fix that snapshot() sends 5 s after the gap ended counted a second gap). The
    scene is read back and made again, up to GLANCE_TRIES times, when it is not GLANCE_SCENE (a step so slow that the
    gap-ending fix was 5 s old when the view drew)."""
    why = None
    for _ in range(GLANCE_TRIES):
        readout_gap(c, jump=True)
        c.srv.ok("POST", f"/location?lat={PARADISE[0]:.6f}&lon={PARADISE[1]}&accuracy=8&ele=1650")
        time.sleep(0.5)
        g = c.srv.ok("POST", "/readout/glance?open=1&hold=1") or {}
        why = glance_scene(g)
        if why is None:
            log(f"glance: scene held: {json.dumps((g.get('notes') or {}).get('recent'))}")
            return
        c.srv.call("POST", "/readout/glance?open=0")
    raise RuntimeError(f"the glance view's scene not made in {GLANCE_TRIES} tries: {why}")
# end T363


# T364
def scr_map_flights_hidden(c):
    """T364: the map with Flight tracking on and "Show flights" off (POST /aircraft?map=0, as its row in Map options sets
    it) on T311's replay fixture: no aircraft, no flights status line, and the map asks for none (checked)."""
    c.srv.ok("POST", "/camera?lat=46.86&lon=-121.45&zoom=8.6&bearing=0")
    with open(FLIGHTS_REPLAY, "rb") as f:
        c.srv.ok("POST", "/aircraft/replay?name=a11y&undulationM=-18.4&wait=3500", body=f.read())
    j = c.srv.ok("POST", "/aircraft?map=0&wait=2500") or {}
    if j.get("mapAsksBecause") != "hidden" or j.get("count"):
        raise RuntimeError(f"the map still shows flights: mapAsksBecause {j.get('mapAsksBecause')}, count {j.get('count')}")


def end_map_flights_hidden(c):
    c.srv.call("POST", "/aircraft?map=1&wait=0")
    c.srv.call("POST", "/aircraft/replay?stop=1&undulationM=none&wait=0")
    c.srv.call("POST", "/settings?aircraft=0")
# end T364


# T369
OVER_CAP_BOX = "-122.26,46.35,-121.26,47.35"  # a 1 degree box at Mount Rainier (public): about 4,700 vector tiles at z8 to z14


def direct_mode(c):
    """T369: the phone reads the public sources itself (no server set, its own reading on), as found put back by
    direct_mode_back. The cap is direct mode's only."""
    s = c.srv.ok("GET", "/settings") or {}
    d = c.srv.ok("GET", "/firstrun/direct") or {}
    c.cap_online_before = (s.get("server") or "", bool(d.get("enabled", True)))
    c.srv.ok("POST", "/settings?server=")
    c.srv.ok("POST", "/firstrun/direct?on=1")


def direct_mode_back(c):
    server, direct = getattr(c, "cap_online_before", ("", True))
    c.srv.call("POST", "/settings?server=" + urllib.parse.quote(server, safe=""))
    c.srv.call("POST", f"/firstrun/direct?on={1 if direct else 0}")


def box_ring(bbox):
    """`west,south,east,north` as the `ring=` of its four corners (lat,lon, counter-clockwise from the south-west)."""
    w, s, e, n = bbox.split(",")
    return f"{s},{w};{s},{e};{n},{e};{n},{w}"


def scr_download_card_over(c):
    """T369, T574: the Download card in direct mode over a 1 degree box at Mount Rainier (`POST /areas/draw?ring=`) at Medium
    (at Full its 2.8 GB of whole blocks is past the 2 GB offline budget, whose refusal stands in the sentence's place),
    over the public map source's 3,000 tiles per tap: the sentence that says how many taps it takes, over Download
    (checked: `GET /areas/picker` `taps`, `tapsLine`). Planned only, nothing fetched. Pinned as download-card's: the
    readout reset and a fresh fix at Paradise (no climb left by an earlier screen's fixes); the server and the phone's own
    reading as found are put back by end_download_card_over."""
    direct_mode(c)
    c.srv.ok("POST", "/readout/reset")
    c.srv.ok("POST", f"/location?lat={PARADISE[0]}&lon={PARADISE[1]}&accuracy=8")
    c.srv.ok("POST", f"/areas/draw?ring={box_ring(OVER_CAP_BOX)}&map=1&wait=60000", timeout=120.0)
    j = c.srv.ok("POST", "/areas/picker?detail=medium&wait=60000", timeout=120.0) or {}
    if (j.get("taps") or 1) < 2 or not j.get("tapsLine") or not j.get("canDownload"):
        raise RuntimeError(f"the card is not over the cap: taps {j.get('taps')}, button {j.get('button')}, refusal {j.get('refusal')}, cap {json.dumps(j.get('cap'))}")
    time.sleep(1.5)


def end_download_card_over(c):
    c.srv.call("POST", "/areas/picker/close")
    direct_mode_back(c)
    c.srv.call("POST", f"/camera?lat={RAINIER_VIEW[0]}&lon={RAINIER_VIEW[1]}&zoom={RAINIER_VIEW[2]}")


def scr_trip_offer(c):
    """T369: a trip planned in direct mode (Paradise to Panorama Point as the crow flies, `POST /routes?mode=crow`, no graph
    needed), open in the editor: its corridor line reads "Ready to download, ... about N MB" over "Download for offline"
    (checked: `GET /areas/trips` `offers`), nothing downloaded. The clock is pinned (pin_clock, as the route screens); the
    trip's name is fixed. Its end deletes the trip and puts the server and the phone's own reading back."""
    direct_mode(c)
    pin_clock(c)
    c.srv.ok("POST", "/readout/reset")
    c.srv.ok("POST", f"/location?lat={PARADISE[0]}&lon={PARADISE[1]}&accuracy=8")
    p = c.srv.ok("POST", f"/routes?points={PARADISE[0]},{PARADISE[1]};{PANORAMA[0]},{PANORAMA[1]}&mode=crow&name=a11y%20trip&wait=60000", timeout=120.0) or {}
    c.offer_trip = p.get("id")
    if not c.offer_trip:
        raise RuntimeError(f"no trip: {json.dumps(p)[:200]}")
    deadline = time.time() + 60
    while True:
        t = c.srv.ok("POST", "/areas/trips?wait=30000", timeout=60.0) or {}
        if c.offer_trip in (t.get("offers") or {}):
            break
        if time.time() > deadline:
            raise RuntimeError(f"no offer: offers {json.dumps(t.get('offers'))}, notes {json.dumps(t.get('notes'))}, lastRun {json.dumps(t.get('lastRun'))[:300]}")
        time.sleep(1.0)
    if any(x.get("tripId") == c.offer_trip for x in t.get("corridors") or []):
        raise RuntimeError(f"the corridor was recorded without the tap: {json.dumps(t.get('corridors'))[:300]}")
    time.sleep(2.0)


def end_trip_offer(c):
    tid = getattr(c, "offer_trip", None)
    if tid:
        c.srv.call("DELETE", f"/routes/{tid}")
    c.offer_trip = None
    unpin_clock(c)
    direct_mode_back(c)
# end T369


# T360
FIX_FEED_S = 1.0  # a fix this often: the strip's caption turns to "no fix N s" only after a gap of several seconds


class FixFeed:
    """T360: a fresh fix at Paradise every FIX_FEED_S seconds on a thread of its own, from a screen's setup to its end, so
    the readout strip's caption reads "elevation" in the frame and in the semantics however long the two take (on a loaded
    PC the semantics came more than 5 s after snapshot()'s one fix, and the overlap line of the strip under the Download
    card was keyed "no fix N s" in one sweep and "elevation" in the next). The same place and accuracy as every other fix
    of the tool, so the values beside the caption stay those of a fix standing still."""

    def __init__(self, srv):
        import threading
        self.srv, self.stop_event = srv, threading.Event()
        self.thread = threading.Thread(target=self.run, name="a11y-fix-feed", daemon=True)

    def run(self):
        while not self.stop_event.wait(FIX_FEED_S):
            try:
                self.srv.call("POST", f"/location?lat={PARADISE[0]}&lon={PARADISE[1]}&accuracy=8", timeout=10)
            except (OSError, RuntimeError):
                pass

    def stop(self):
        self.stop_event.set()
        self.thread.join(timeout=15)


def fix_feed_start(c):
    fix_feed_stop(c)
    c.fix_feed = FixFeed(c.srv)
    c.fix_feed.thread.start()


def fix_feed_stop(c):
    feed = getattr(c, "fix_feed", None)
    if feed:
        feed.stop()
    c.fix_feed = None


COVERAGE_TRIES = 20  # one a second: the chip's snapshot (and the panel with it) is made once a second


def coverage_scene(chip):
    """T360: what is wrong with the panel `GET /online` `chip.coverage` reports for the scene, or None: the card open, the
    section's lines read, and the first naming an offline map that is shown ("<map> · <level> · shown")."""
    cov = (chip or {}).get("coverage") or {}
    lines = cov.get("shown") or []
    if not (chip or {}).get("open"):
        return "the card is not open"
    if not lines:
        return "no panel lines"
    if not re.search(r" · (Low|Less|Medium|Full) detail · shown$", lines[0]):
        return f"the first line is {lines[0]!r}, not an offline map shown"
    return None


def scr_coverage_panel(c):
    """T360: the status chip's card open over Mount Rainier's summit at z13 with its coverage panel ("At the centre of the
    view", the help icon, the lines from the lookup: the seeded Rainier map shown, then the network's line). The camera, the
    card and the panel are checked (`GET /online` `chip.coverage`, read twice alike a second apart) before the frame.
    What it depends on, and how it is pinned and put back:
    - the clock: the readout strip's caption follows the time since the last fix: a fix every second (FixFeed) from here to
      end_coverage_panel, after a reset (no climb left by an earlier screen's fixes);
    - the maps on the phone: the seeded Rainier map, which must be the first line, shown (checked, else the screen fails);
    - the online tile cache: a terrain tile an earlier screen left there (offline-maps-off views the summit with the map
      off, so the server's tiles are cached) is ranked by the server's stored depth, z15, ahead of the map's z14, and the
      scene became "<map> · roads shown", "Viewed earlier · terrain shown" (the verifier's sweep). Pinned by emptying the
      cache's tiles first (`POST /online/cache/clear`; the offline areas' pinned tiles are kept): with the map on, a view
      at z13 over the map fetches nothing (the map stores the tiles the view asks), so the scene stays the map's. Not put
      back (cached tiles cannot be): every later screen meets an empty cache, as on a fresh boot, refilled by its views;
    - the network and the server word the network's line; neither is changed here, both are written to the log;
    - the card: closed again by end_coverage_panel (close_all also closes it before every screen)."""
    c.srv.ok("POST", "/online/cache/clear")
    c.srv.ok("POST", "/readout/reset")
    c.srv.ok("POST", f"/location?lat={PARADISE[0]}&lon={PARADISE[1]}&accuracy=8")
    c.srv.ok("POST", f"/camera?lat={SUMMIT[0]}&lon={SUMMIT[1]}&zoom=13&bearing=0")
    c.srv.ok("POST", "/online/chip?open=1")
    fix_feed_start(c)
    last, why = None, None
    for _ in range(COVERAGE_TRIES):
        time.sleep(1.0)
        chip = (c.srv.ok("GET", "/online") or {}).get("chip") or {}
        why = coverage_scene(chip)
        lines = ((chip.get("coverage") or {}).get("lines"))
        if why is None and lines == last:
            log(f"coverage-panel: {json.dumps(lines)} (chip {chip.get('text')!r})")
            return
        last = lines
    raise RuntimeError(f"the coverage panel not steady in {COVERAGE_TRIES} s: {why or 'its lines kept changing'}")


def end_coverage_panel(c):
    fix_feed_stop(c)
    c.srv.call("POST", "/online/chip?open=0")
    c.srv.call("POST", f"/camera?lat={RAINIER_VIEW[0]}&lon={RAINIER_VIEW[1]}&zoom={RAINIER_VIEW[2]}")
# end T360


# T384
GLANCE_GPS_CASE = "indoors"  # GnssCases: four satellites heard, none used, 17 to 23 dB-Hz
GLANCE_GPS_SEEN = 4
GLANCE_SEARCH_WAIT_S = 11.0  # past the readout's 5 s gap with no GPS fix, the GPS searching; T438: and past PositionRule.GPS_PRECEDENCE_MS (10 s, T429), so the network fix is the position


def glance_gps_settings(c):
    """T384: the glance view's lines for the two screens: the barometer Never and the pressure off (T372's reasons: the
    emulator's barometer comes and goes), the GPS accuracy and the fix age on (the GPS area's own rows), the readout reset.
    Every setting as found is put back by end_glance_gps."""
    found = c.srv.ok("GET", "/settings") or {}
    r = found.get("readout") or {}
    c.glance_gps_found = {"readoutBarometer": found.get("readoutBarometer"), "pressure": pressure_shown(r.get("pressure")),
                          "accuracy": pressure_shown(r.get("accuracy")), "fixAge": pressure_shown(r.get("fixAge"))}
    c.srv.ok("POST", "/settings?readoutBarometer=never")
    c.srv.ok("POST", "/settings?readout.pressure=shown=0")
    c.srv.ok("POST", "/settings?readout.accuracy=shown=1")
    c.srv.ok("POST", "/settings?readout.fixAge=shown=1")
    c.srv.ok("POST", "/readout/reset")


def scr_glance_searching(c):
    """T384: the glance view while the GPS searches: the satellites of GnssCases' `indoors` sky (four heard, none used), no
    GPS fix for longer than the readout's gap, and a network position at Paradise (`provider=network`, no height, 38 m):
    "GPS searching for ...: 4 seen, none used." and the best signal in the accuracy's and the fix age's rows, the
    position marked "Not GPS". Opened held (T372), so the running times read one scene in the frame and the semantics."""
    glance_gps_settings(c)
    c.srv.ok("POST", f"/gnss?case={GLANCE_GPS_CASE}")
    c.srv.ok("POST", f"/location?lat={PARADISE[0]:.6f}&lon={PARADISE[1]}&accuracy=38&provider=network")
    time.sleep(GLANCE_SEARCH_WAIT_S)
    c.srv.ok("POST", f"/location?lat={PARADISE[0]:.6f}&lon={PARADISE[1]}&accuracy=38&provider=network")
    time.sleep(0.5)
    g = c.srv.ok("POST", "/readout/glance?open=1&hold=1") or {}
    why = glance_gps_scene(g, searching=True)
    if why:
        raise RuntimeError(f"the glance view does not show the search: {why}")


def scr_glance_position(c):
    """T384: the glance view with a GPS fix (injected fixes at Paradise stand in for GPS ones): the position line in decimal
    degrees with "From GPS, 0 s ago." under it, the GPS not searching. Opened held (T372)."""
    glance_gps_settings(c)
    for k in range(4):
        c.srv.ok("POST", f"/location?lat={PARADISE[0] + k * 0.00002:.6f}&lon={PARADISE[1]}&accuracy=5&ele=1650")
        time.sleep(1.0)
    g = c.srv.ok("POST", "/readout/glance?open=1&hold=1") or {}
    why = glance_gps_scene(g, searching=False)
    if why:
        raise RuntimeError(f"the glance view does not show the GPS position: {why}")


def glance_gps_scene(g, searching):
    """T384: what is wrong with the held glance view's GPS state (`GET /readout/glance`), or None when it is the screen's."""
    if not g.get("holding"):
        return "the view does not hold"
    gps = g.get("gps") or {}
    pos = g.get("position") or {}
    lines = [l.get("kind") for l in g.get("lines") or []]
    if not lines or lines[-1] != "position":
        return f"no position line last: {lines}"
    if bool(gps.get("searching")) != searching:
        return f"gps.searching {gps.get('searching')!r}"
    if searching and (gps.get("seen"), gps.get("used")) != (GLANCE_GPS_SEEN, 0):
        return f"satellites seen {gps.get('seen')!r}, used {gps.get('used')!r}"
    want = "network" if searching else "gps"
    if pos.get("source") != want:
        return f"position.source {pos.get('source')!r}, not {want}"
    return None


def end_glance_gps(c):
    c.srv.call("POST", "/readout/glance?open=0")
    c.srv.call("POST", "/gnss?clear=1")
    found = getattr(c, "glance_gps_found", None) or {}
    c.srv.call("POST", f"/settings?readoutBarometer={found.get('readoutBarometer') or 'auto'}")
    for entry, default in (("pressure", "1"), ("accuracy", "0"), ("fixAge", "0")):
        c.srv.call("POST", f"/settings?readout.{entry}=shown={found.get(entry) or default}")
# end T384


# T381
HOLD_S = 8.0  # the layout must stand still this long (GET /layout read every HOLD_STEP_S) before the frame
HOLD_STEP_S = 0.5
HOLD_DEADLINE_S = 40.0  # past this without HOLD_S of stillness the screen fails (setup raises: the part is red)


def layout_places(srv):
    """T381: what moves when the map's layout flips: the rule's rectangles of the track bar, the online column, the Routes
    chip, the activity chip and the readout strip (`GET /layout` `elements`), and "Hide" where the semantics put it
    while it is drawn."""
    lay = srv.ok("GET", "/layout") or {}
    out = {e.get("name"): e.get("rectPx") for e in lay.get("elements") or []
           if e.get("name") in ("waypointAndTracks", "onlineIndicator", "routesChip", "activityChip", "readoutStrip")}
    sem = srv.ok("GET", "/semantics") or {}
    for w in sem.get("windows") or []:
        for n in w.get("merged") or []:
            # Only a Hide drawn on the screen: a hidden bar's node stays in the tree, unplaced, wherever its parent put it.
            if label_of(n) == "Hide" and n.get("clickable") and visible(n, sem.get("screenPx") or [1 << 30, 1 << 30]):
                out["Hide"] = n.get("boundsPx")
    return out


def hold_layout(c, name):
    """T381: wait until the layout stood still for HOLD_S (every element of layout_places at the same place in every read),
    else fail the screen after HOLD_DEADLINE_S with what moved. Logs how long it took and how many changes it saw."""
    t0 = time.time()
    last, since, changes, moved = layout_places(c.srv), time.time(), 0, set()
    while time.time() - since < HOLD_S:
        if time.time() - t0 > HOLD_DEADLINE_S:
            raise RuntimeError(f"{name}: the layout did not hold for {HOLD_S:.0f} s in {HOLD_DEADLINE_S:.0f} s "
                               f"({changes} changes: {', '.join(sorted(moved))})")
        time.sleep(HOLD_STEP_S)
        cur = layout_places(c.srv)
        if cur != last:
            changes += 1
            moved |= {k for k in set(cur) | set(last) if cur.get(k) != last.get(k)}
            last, since = cur, time.time()
    log(f"{name}: the layout held {HOLD_S:.0f} s after {time.time() - t0:.1f} s ({changes} changes before)")


def scr_recording_stale_unfolded(c):
    """T381: the finding of 2026-11-25's scene, which T373 left folded: scr_recording_stale's recording (its last fix
    three days old, the debug age held; the question card at the bottom; the turn-back chip on, its card "No turn-back
    time" at the top) with the track bar's panel unfolded. Before T381 this flipped at font 2.0 between the online column
    shown with the bar a row under it and the column hidden with the bar a column at the right, each frame (the row's
    width read the online column's drawn edge). The screen fails unless the layout holds HOLD_S (hold_layout), and keeps
    T373's frame check (stale_drawn). What it depends on and how it is pinned: the clock: the strip's caption follows the
    time since the last fix (FixFeed: a fix every second at Paradise, from here to the end), the recording's age is the
    held debug age (no clock moved), and the panel's time counts up from the recording's start (digits only, the same
    width); the server and the network word the online column's chip, written to the log, not changed."""
    scr_recording_stale(c)
    c.srv.ok("POST", "/tracks/ui?bar=1")
    fix_feed_start(c)
    chip = ((c.srv.ok("GET", "/online") or {}).get("chip") or {}).get("text")
    log(f"recording-stale-unfolded: the online chip reads {chip!r}")
    hold_layout(c, "recording-stale-unfolded")


def end_recording_stale_unfolded(c):
    fix_feed_stop(c)
    end_recording_stale(c)


def scr_activity_covered(c):
    """T381: the activity picker opened from the activity chip (`POST /tracks/picker?open=mode`) over coverage-panel's
    scene (the status chip's card open with its coverage section, scr_coverage_panel: the seeded Rainier map, a fix every
    second, the online cache emptied first). The owner's frame of 2026-11-24: the picker under the right-hand column, the map
    showing through it. Since T381 the picker's paper is opaque and the rule gives the bar's column (the picker in it) its
    box, which the Routes chip, the activity chip and the compass stand under or yield to. Fails unless the layout holds
    HOLD_S. Pinned as scr_coverage_panel pins it; put back by end_activity_covered (close_all closes the picker)."""
    scr_coverage_panel(c)
    c.srv.ok("POST", "/tracks/picker?open=mode")
    hold_layout(c, "activity-covered")


def end_activity_covered(c):
    c.srv.call("POST", "/tracks/picker?open=close")
    end_coverage_panel(c)
# end T381


# T385
GLANCE_CLOCK_FIXES = 4  # device fixes, a second apart: two flagged in a row begin the fault
GLANCE_CLOCK_QUIET_S = 11.0  # past the readout's 10 s precedence of injected fixes over the device's


def geo_fix(c, lat, lon, ele):
    """T385: one device fix through the emulator's console (the path a real receiver's fixes take, unlike POST /location)."""
    debug.adb(c.srv.exe, c.srv.serial, "emu", "geo", "fix", f"{lon:.6f}", f"{lat:.6f}", str(ele), timeout=30)


def scr_glance_clock(c):
    """T385: the glance view while the GPS clock is unreliable: device fixes at Paradise whose own time the debug skew puts
    1024 weeks back (a receiver at the week rollover), so the accuracy's row reads "GPS clock unreliable" while the fixes
    are still used. Opened held (T372) straight after the last fix, before the GPS could read as searching; the clock log
    is cleared before and after, so no other screen sees the fault."""
    glance_gps_settings(c)
    c.srv.ok("POST", "/location?device=1")
    c.srv.ok("POST", "/readout/skew?rollover=1&forS=120&clearLog=1")
    time.sleep(GLANCE_CLOCK_QUIET_S)
    for k in range(GLANCE_CLOCK_FIXES):
        geo_fix(c, PARADISE[0] + k * 0.00002, PARADISE[1], 1650)
        time.sleep(1.0)
    g = c.srv.ok("POST", "/readout/glance?open=1&hold=1") or {}
    why = glance_clock_scene(g)
    if why:
        raise RuntimeError(f"the glance view does not show the GPS clock: {why}")


def glance_clock_scene(g):
    """T385: what is wrong with the held glance view's GPS clock state (`GET /readout/glance`), or None when it is the screen's."""
    if not g.get("holding"):
        return "the view does not hold"
    if (g.get("gps") or {}).get("searching"):
        return "the GPS reads as searching"
    clock = g.get("clock") or {}
    if clock.get("kind") != "unreliable":
        return f"clock {clock!r}"
    acc = next((l for l in g.get("lines") or [] if l.get("kind") == "accuracy"), {})
    if acc.get("reasonCode") != "gps clock":
        return f"the accuracy's row reads {acc.get('reason')!r}"
    return None


def end_glance_clock(c):
    c.srv.call("POST", "/readout/skew?ms=0&clearLog=1")
    end_glance_gps(c)
# end T385


# T386
def paradise_pack(c):
    """T386: the name of a pack on the phone whose bounds hold Paradise (`GET /areas/rows`), or None."""
    for r in (c.srv.ok("GET", "/areas/rows") or {}).get("rows") or []:
        b = r.get("bounds") or []
        if r.get("pack") and len(b) == 4 and b[0] <= PARADISE[1] <= b[2] and b[1] <= PARADISE[0] <= b[3]:
            return r["pack"]
    return None
# end T386


# T383: the long-press screen reads GET /map/marks first: a circle or symbol layer of ours that nothing names (no mark in
# the app's MapMarks table, no rule for another card's layers) fails the screen, and with it the sweep's a11y part. A new
# overlay's author meets it by naming the layer in MapMarks (androidApp .../app/tracking/MapMarks.kt) and MapMarksTest.
def unnamed_marks(srv):
    """The ids GET /map/marks lists as `unnamed`; an answer with no `layers` is an error, not a pass."""
    j = srv.ok("GET", "/map/marks") or {}
    if "layers" not in j:
        raise RuntimeError(f"GET /map/marks answered no layers: {json.dumps(j)[:200]}")
    return list(j.get("unnamed") or [])


def scr_longpress_named(c, timeout=30.0):
    missing = unnamed_marks(c.srv)
    if missing:
        raise RuntimeError(f"longpress: map layers that draw a point with no name: {', '.join(missing)}")
    scr_longpress(c, timeout)
# end T383


# T380
KEPT_TREE = "content://com.android.externalstorage.documents/tree/primary%3ADocuments%2FDystopoKept"


def scr_kept_folder(c):
    """T380: Tracks and routes with the kept folder's row on its confirm, as after a pick: the setup sentence, the count and
    Keep this folder (`POST /tracks/keptfolder?ask=`, a tree the debug call stages with no grant: nothing is written).
    end_kept_folder answers Cancel and closes the screen."""
    c.srv.ok("POST", "/tracks/ui?open=1&filter=all")
    k = c.srv.ok("POST", "/tracks/keptfolder?ask=" + urllib.parse.quote(KEPT_TREE, safe="")) or {}
    if not (k.get("ask") or {}).get("count"):
        raise RuntimeError(f"no confirm on the kept folder's row: {json.dumps(k)[:300]}")
    time.sleep(1)


def end_kept_folder(c):
    c.srv.call("POST", "/tracks/keptfolder?confirm=0")
    c.srv.call("POST", "/tracks/ui?open=0")
# end T380


# (name, setup, teardown or None, layer): "map" for the map with a card up (its controls checked, GET /layout's semanticsAway
# applies), "screen" for a screen or sheet opened over it (the map's controls under it are one `covered` finding).
# close_all runs before every screen; a teardown is for what it does not close.
SCREENS = [
    ("map", scr_map, None, "map"),
    ("longpress", scr_longpress, None, "map"),
    ("online-card", scr_online, None, "map"),
    ("route", scr_route, unpin_clock, "map"),
    ("route-details", scr_route_details, unpin_clock, "map"),
    ("navigation", scr_nav, None, "map"),
    ("profile", scr_profile, None, "map"),
    ("activity-picker", scr_activity, None, "map"),
    ("record-as", scr_record_as, None, "map"),
    ("recording", scr_recording, end_recording, "map"),
    ("tracks-routes", scr_tracks, None, "screen"),
    ("offline-maps", scr_packs, None, "screen"),
    ("settings", settings_page("list"), None, "screen"),
] + [(f"settings-{g}", settings_page(g), None, "screen") for g in ("data", "map", "display", "navigation", "sync", "about")] + [
    ("help-drive", scr_help_drive, None, "screen"),
    ("horizon", scr_horizon, end_horizon, "screen"),
    ("share", scr_share, end_share, "screen"),
    ("first-run", scr_first_run, end_first_run, "map"),
    # T311
    ("flights-card", scr_flights, end_flights, "map"),
    # end T311
    # T312
    ("horizon-flights", scr_horizon_flights, end_horizon_flights, "screen"),
    # end T312
    ("horizon-elsewhere", scr_horizon_elsewhere, end_horizon, "screen"),  # T321
    ("panorama", scr_panorama, end_panorama, "screen"),  # T326
    ("panorama-flights", scr_panorama_flights, end_panorama_flights, "screen"),  # T327
    # T332
    ("map-outside", scr_map_outside, end_map_outside, "map"),
    # end T332
    # T333
    ("recording-weak", scr_recording_weak, end_recording_weak, "map"),
    # end T333
    # T331
    ("panorama-attitude", scr_panorama_attitude, end_panorama_attitude, "screen"),
    # end T331
    # T340
    ("panorama-elsewhere", scr_panorama_elsewhere, end_panorama_elsewhere, "screen"),
    # end T340
    # T497
    ("panorama-camera", scr_panorama_camera, end_panorama_camera, "screen"),
    # end T497
    # T342
    ("offline-maps-off", scr_offline_maps_off, end_offline_maps_off, "screen"),
    # end T342
    # T348
    ("recording-stale", scr_recording_stale, end_recording_stale, "map"),
    # end T348
    # T343
    ("download-card", scr_download_card, end_download_card, "map"),
    # end T343
    # T574
    ("around-circle", scr_around_circle, end_download_card, "map"),
    # end T574
    # T344
    ("panorama-list", scr_panorama_list, end_panorama_list, "screen"),
    # end T344
    # T351
    ("panorama-layers", scr_panorama_layers, end_panorama_layers, "screen"),
    # end T351
    # T363
    ("readout-states", scr_readout_states, end_readout_states, "map"),
    ("glance", scr_glance, end_readout_states, "screen"),
    # end T363
    # T364
    ("map-flights-hidden", scr_map_flights_hidden, end_map_flights_hidden, "map"),
    # end T364
    # T369
    ("download-card-over", scr_download_card_over, end_download_card_over, "map"),
    ("trip-offer", scr_trip_offer, end_trip_offer, "map"),
    # end T369
    # T360
    ("coverage-panel", scr_coverage_panel, end_coverage_panel, "map"),
    # end T360
    # T384
    ("glance-searching", scr_glance_searching, end_glance_gps, "screen"),
    ("glance-position", scr_glance_position, end_glance_gps, "screen"),
    # end T384
    # T381
    ("recording-stale-unfolded", scr_recording_stale_unfolded, end_recording_stale_unfolded, "map"),
    ("activity-covered", scr_activity_covered, end_activity_covered, "map"),
    # end T381
    # T385
    ("glance-clock", scr_glance_clock, end_glance_clock, "screen"),
    # end T385
    # T386
    # end T386
    # T380
    ("kept-folder", scr_kept_folder, end_kept_folder, "screen"),
    # end T380
]
# T383: the long-press screen checks that every point layer is named first (scr_longpress_named).
SCREENS = [(n, scr_longpress_named if f is scr_longpress else f, t, l) for n, f, t, l in SCREENS]
# end T383


# T388: Settings > Units and display with the Coordinate format row (its four choices) and the row's help open (`POST
# /help/open` brings the page up; close_all's `/help/close` closes both). The sweep's settings step reads the row too.
def scr_coordinate_format(c):
    c.srv.ok("POST", "/settings/open?group=display")
    c.srv.ok("POST", "/help/open?key=settings.coordinateFormat")


SCREENS = SCREENS + [("coordinate-format", scr_coordinate_format, None, "screen")]
# end T388


# T423: the name bar on the keyboard: a recording's (its name tapped on the panel, `POST /tracks/name?open=1`) and a route's
# (the card's Save, `POST /route/savename?open=1`), each closed again by its Cancel's route.
def scr_recording_naming(c):
    scr_recording(c)
    c.srv.ok("POST", "/tracks/name?open=1")
    time.sleep(1.5)


def end_recording_naming(c):
    c.srv.call("POST", "/tracks/name?open=0")
    end_recording(c)


def scr_route_naming(c):
    pin_clock(c)
    plan_route(c.srv)
    c.srv.ok("POST", "/route/savename?open=1")
    time.sleep(2.0)


def end_route_naming(c):
    c.srv.call("POST", "/route/savename?open=0")
    unpin_clock(c)


SCREENS = SCREENS + [("recording-naming", scr_recording_naming, end_recording_naming, "map"),
                     ("route-naming", scr_route_naming, end_route_naming, "map")]
# end T423


# T444c: the Offline maps row of a stub adopted after the want store was lost (`POST /wants/fixture/unreadable`: an area near
# Paradise kept by its box, its details gone), opened (`POST /areas/ui?detail=`), so its line "This area's details could not be
# read. Its tiles are kept." shows with its Show on map and Remove (at each font scale); end_area_unreadable removes it and closes
# the list.
def scr_area_unreadable(c):
    f = c.srv.ok("POST", "/wants/fixture/unreadable", timeout=60.0) or {}
    c.unreadable_area = f.get("id")
    if not c.unreadable_area or not f.get("detailsLost"):
        raise RuntimeError(f"no stub adopted: {json.dumps(f)[:200]}")
    c.srv.ok("POST", "/packs/ui?show=true")

    def row():
        rows = (c.srv.ok("GET", "/areas/rows", timeout=60.0) or {}).get("rows") or []
        return next((r for r in rows if r.get("id") == f.get("row")), None) or {}
    if not row().get("detailOpen"):  # `detail=` toggles: the row stays open from the screen's run at the other font scale
        c.srv.ok("POST", "/areas/ui?detail=" + urllib.parse.quote(f.get("row") or ""))
    time.sleep(2.0)
    r = row()
    if "This area's details could not be read. Its tiles are kept." not in (r.get("detail") or []) or not r.get("detailOpen"):
        raise RuntimeError(f"the row is not open on the lost line: {json.dumps(r)[:300]}")


def end_area_unreadable(c):
    aid = getattr(c, "unreadable_area", None)
    if aid:
        c.srv.call("DELETE", f"/areas/{aid}")
    c.unreadable_area = None
    c.srv.call("POST", "/packs/ui?show=false")


SCREENS = SCREENS + [("area-unreadable", scr_area_unreadable, end_area_unreadable, "screen")]
# end T444c


# T576: a saved area's row in Offline maps. area-held-back: blocks that three runs could not fetch: the closed words under the size, and the row
# open on its Retry. Its area around Paradise is downloaded from the phone's server with the maps off: a row goes by its blocks only once a download
# has left them (T377's fixture does not say so while a tile of a view lies loose there), and a map over a block leaves nothing to fetch.
# want-remove-confirm: the row's Remove asked, with what it frees and what stays, over T377's fixture (the Rainier pack's own tiles, no network).
# Each removes its area, puts the maps back and closes the list.
HELD_RING = "46.781,-121.752;46.781,-121.718;46.797,-121.718;46.797,-121.752"  # T377's ring around Paradise


def listed_area(c, name):
    pack = paradise_pack(c)
    if not pack:
        raise RuntimeError("no pack on the phone covers Paradise: the fixture copies its tiles")
    seeded = c.srv.ok("POST", "/areas/fixture/tiles?pack=" + urllib.parse.quote(pack) + "&name=" + urllib.parse.quote(name), timeout=120.0) or {}
    c.listed_area = seeded.get("id")
    if not c.listed_area:
        raise RuntimeError(f"no area seeded: {json.dumps(seeded)[:200]}")
    return c.listed_area


def listed_row(c):
    rows = (c.srv.ok("GET", "/areas/rows", timeout=60.0) or {}).get("rows") or []
    return next((r for r in rows if r.get("recordId") == c.listed_area), None) or {}


def in_blocks_area(c, name, timeout=180.0):
    """An area around Paradise that a download left whole in its blocks, with the maps off (end_listed_area puts them back)."""
    c.maps_off = [r["id"] for r in (c.srv.ok("GET", "/areas/rows", timeout=60.0) or {}).get("rows") or [] if r.get("pack") and r.get("off") is False]
    for m in c.maps_off:
        c.srv.ok("POST", "/areas/rows/off?off=1&id=" + urllib.parse.quote(m), timeout=60.0)
    c.listed_area = (c.srv.ok("POST", f"/areas/download?parts=before&made=1&state=partial&ring={HELD_RING}&detail=medium&name=" + urllib.parse.quote(name), timeout=120.0) or {}).get("id")
    if not c.listed_area:
        raise RuntimeError("no area was planted")
    c.srv.ok("POST", f"/areas/{c.listed_area}/retry", timeout=120.0)
    end = time.time() + timeout
    while True:
        got = c.srv.ok("GET", f"/areas/cells?id={c.listed_area}", timeout=60.0) or {}
        s = got.get("standing") or {}
        if got.get("state") == "done" and s.get("speaks") and s.get("tiles") and not any(s.get(k) for k in ("missing", "newer", "heldBack")):
            return c.listed_area
        if time.time() > end:
            raise RuntimeError(f"the area did not come whole from the server: {got.get('state')}, {json.dumps(s)[:300]}")
        time.sleep(1.0)


def scr_area_held_back(c):
    aid = in_blocks_area(c, "Paradise, not whole")
    got = c.srv.ok("POST", f"/areas/fixture/cells?id={aid}&fail=2", timeout=60.0) or {}
    n = len(got.get("blocks") or [])
    if not n or sorted(got.get("heldBack") or []) != sorted(got["blocks"]):
        raise RuntimeError(f"the fixture holds nothing back, or not what it made older: {json.dumps({k: got.get(k) for k in ('blocks', 'heldBack', 'standing')})[:400]}")
    c.srv.ok("POST", "/packs/ui?show=true")
    if not listed_row(c).get("detailOpen"):  # `detail=` toggles
        c.srv.ok("POST", "/areas/ui?detail=area:" + aid)
    time.sleep(2.0)
    r = listed_row(c)
    if r.get("stateLine") != f"{n} {'place' if n == 1 else 'places'} could not be fetched" or "Retry" not in (r.get("actions") or []):
        raise RuntimeError(f"the row does not say what could not be fetched: {json.dumps(r)[:300]}")


def scr_want_remove_confirm(c):
    aid = listed_area(c, "Paradise")
    f = c.srv.ok("GET", f"/areas/{aid}/remove", timeout=60.0) or {}
    if not (f.get("line") or "").startswith("Frees ") or not f.get("frees"):
        raise RuntimeError(f"Remove frees nothing of the area: {json.dumps(f)[:200]}")
    c.srv.ok("POST", "/packs/ui?show=true")
    c.srv.ok("POST", f"/areas/ui?remove={aid}")
    time.sleep(2.5)  # the figure is worked out off the UI thread


def end_listed_area(c):
    c.srv.call("POST", "/areas/ui?remove=0")
    aid = getattr(c, "listed_area", None)
    if aid:
        c.srv.call("DELETE", f"/areas/{aid}")
    c.listed_area = None
    for m in getattr(c, "maps_off", None) or []:
        c.srv.call("POST", "/areas/rows/off?off=0&id=" + urllib.parse.quote(m))
    c.maps_off = []
    c.srv.call("POST", "/packs/ui?show=false")


SCREENS = SCREENS + [("area-held-back", scr_area_held_back, end_listed_area, "screen"), ("want-remove-confirm", scr_want_remove_confirm, end_listed_area, "screen")]
# end T576


# T575: "Edit shape". area-edit: the editor on an area's stored polygon, a corner chosen, so that the four steps and the spoken line show; the
# record is planted and nothing is fetched. area-edit-refused: the open row of a line's corridor with the sentence that says what to do instead.
def edit_plant(c, shape):
    c.edited_area = (c.srv.ok("POST", "/areas/download?parts=before&state=partial&" + shape, timeout=60.0) or {}).get("id")
    if not c.edited_area:
        raise RuntimeError("no area was planted")
    return c.edited_area


def scr_area_edit(c):
    lat, lon = SUMMIT
    ring = ";".join(f"{lat + a * 0.02},{lon + b * 0.03}" for a, b in ((1, -1), (1, 1), (-1, 1), (-1, -1)))
    aid = edit_plant(c, f"ring={ring}&detail=medium&name=Summit")
    c.srv.ok("POST", "/readout/reset")
    c.srv.ok("POST", f"/location?lat={PARADISE[0]}&lon={PARADISE[1]}&accuracy=8")
    c.srv.ok("POST", f"/areas/{aid}/edit?wait=60000", timeout=120.0)
    j = c.srv.ok("POST", "/areas/draw/point?go=next&wait=60000", timeout=120.0) or {}
    if (j.get("editing") or {}).get("id") != aid or (j.get("drawing") or {}).get("pointLine") != "Point 1 of 4":
        raise RuntimeError(f"the editor is not on the area with a corner chosen: {json.dumps(j)[:300]}")
    fix_feed_start(c)
    time.sleep(1.5)


def scr_area_edit_refused(c):
    aid = edit_plant(c, "line=46.78,-121.74;46.80,-121.72&bufferM=500&detail=less&name=Skyline")
    c.srv.ok("POST", "/packs/ui?show=true")
    row = "area:" + aid
    c.srv.ok("POST", "/areas/ui?detail=" + urllib.parse.quote(row))
    c.srv.call("POST", f"/areas/rows/action?id={urllib.parse.quote(row)}&action={urllib.parse.quote('Edit shape')}")  # 409, with the sentence
    time.sleep(2.0)
    j = c.srv.ok("GET", "/areas/picker") or {}
    if "This area follows a trip" not in (j.get("editRefused") or ""):
        raise RuntimeError(f"the row does not say why: {j.get('editRefused')}")


def end_area_edit(c):
    end_download_card(c)
    c.srv.call("POST", "/packs/ui?show=false")
    aid = getattr(c, "edited_area", None)
    if aid:
        c.srv.call("DELETE", f"/areas/{aid}")
    c.edited_area = None


SCREENS = SCREENS + [("area-edit", scr_area_edit, end_area_edit, "map"), ("area-edit-refused", scr_area_edit_refused, end_area_edit, "screen")]
# end T575


# T573a
def standing_blocks(c, area):
    """The blocks [area] asks for (`GET /areas/cells`), two at least."""
    n = ((c.srv.ok("GET", f"/areas/cells?id={area}", timeout=60.0) or {}).get("standing") or {}).get("blocks") or 0
    if n < 2:
        raise RuntimeError(f"the area asks for {n} blocks (is the tile store read?)")
    return n


# T443c, T573a: the Offline maps row of an area held at two versions, as an Update cut short at half leaves it: an area around Paradise
# kept as tiles from the Rainier pack's own (T377's fixture, no network), then half its blocks marked older (`POST
# /areas/fixture/older?blocks=`), opened, so it reads Update available with the line "N of M places current" (at each font scale). The
# pack is switched off for the screen: what a map holds is not older for the area. end_area_refreshing removes the area, puts the pack
# back and closes the list.
def scr_area_refreshing(c):
    pack = paradise_pack(c)
    if not pack:
        raise RuntimeError("no pack on the phone covers Paradise: the fixture copies its tiles")
    c.srv.ok("POST", "/areas/rows/off?off=1&id=" + urllib.parse.quote("pack:" + pack), timeout=60.0)
    c.refreshing_pack = pack
    seeded = c.srv.ok("POST", "/areas/fixture/tiles?dem=1&pack=" + urllib.parse.quote(pack) + "&name=" + urllib.parse.quote("Paradise, refreshing"), timeout=120.0) or {}
    c.refreshing_area = seeded.get("id")
    if not c.refreshing_area:
        raise RuntimeError(f"no area seeded: {json.dumps(seeded)[:200]}")
    blocks = standing_blocks(c, c.refreshing_area)
    marked = c.srv.ok("POST", f"/areas/fixture/older?id={c.refreshing_area}&blocks={blocks // 2}", timeout=60.0) or {}
    cur = marked.get("current") or {}
    line = f"{cur.get('current')} of {cur.get('cells')} places current"
    c.srv.ok("POST", "/packs/ui?show=true")
    row_id = "area:" + c.refreshing_area

    def row():
        rows = (c.srv.ok("GET", "/areas/rows", timeout=60.0) or {}).get("rows") or []
        return next((r for r in rows if r.get("id") == row_id), None) or {}
    if not row().get("detailOpen"):  # `detail=` toggles: the row stays open from the screen's run at the other font scale
        c.srv.ok("POST", "/areas/ui?detail=" + urllib.parse.quote(row_id))
    time.sleep(2.0)
    r = row()
    if line not in (r.get("detail") or []) or r.get("state") != "Update available" or not r.get("detailOpen"):
        raise RuntimeError(f"the row does not read Update available with '{line}': {json.dumps(r)[:400]}")


def end_area_refreshing(c):
    pack = getattr(c, "refreshing_pack", None)
    if pack:
        c.srv.call("POST", "/areas/rows/off?off=0&id=" + urllib.parse.quote("pack:" + pack))
    c.refreshing_pack = None
    aid = getattr(c, "refreshing_area", None)
    if aid:
        c.srv.call("DELETE", f"/areas/{aid}")
    c.refreshing_area = None
    c.srv.call("POST", "/packs/ui?show=false")


SCREENS = SCREENS + [("area-refreshing", scr_area_refreshing, end_area_refreshing, "screen")]
# end T443c


# T443d: the Storage screen scrolled to its two refresh rows ("Keep offline maps up to date", "Background updates up to" with its
# six choices and the day's line); end_storage_refresh closes it.
REFRESH_ROWS_TEXTS = ("Keep offline maps up to date", "Unlimited")


def scr_storage_refresh(c):
    c.srv.ok("POST", "/storage/ui?open=1")
    time.sleep(1.5)
    scroll_to_whole(c, REFRESH_ROWS_TEXTS)


def end_storage_refresh(c):
    c.srv.call("POST", "/storage/ui?open=0")


# T443d: the Offline maps row of an area whose automatic refresh goes on over days: T377's fixture (an area around Paradise kept
# as tiles from the Rainier pack's tiles, its vector tiles at an older version, `older=osm`), then the opening's refresh planned with nothing
# started (`POST /areas/refresh?now=1&start=0&asServer=1`) under a debug limit of about a third of its bytes, so the row reads
# "Updating over about N days" with Update now. The pack is switched off for the screen (`POST /areas/rows/off`): a pack in use
# covers the area, and the plan leaves what a pack covers to it; end_area_refresh_waiting puts the limit and the pack back and
# removes the area.
def scr_area_refresh_waiting(c):
    pack = paradise_pack(c)
    if not pack:
        raise RuntimeError("no pack on the phone covers Paradise: the fixture copies its tiles")
    c.srv.ok("POST", "/areas/rows/off?off=1&id=" + urllib.parse.quote("pack:" + pack), timeout=60.0)
    c.waiting_pack = pack
    seeded = c.srv.ok("POST", "/areas/fixture/tiles?older=osm&pack=" + urllib.parse.quote(pack) + "&name=" + urllib.parse.quote("Paradise, updating"), timeout=120.0) or {}
    c.waiting_area = seeded.get("id")
    if not c.waiting_area:
        raise RuntimeError(f"no area seeded: {json.dumps(seeded)[:200]}")
    standing_blocks(c, c.waiting_area)
    planned = c.srv.ok("POST", "/areas/refresh?now=1&start=0&asServer=1&limitBytes=0", timeout=60.0) or {}
    total = (((planned.get("check") or {}).get("plan") or {}).get("automatic") or {}).get("bytes") or 0
    if total < 3:
        raise RuntimeError(f"nothing planned for the area: {json.dumps(planned.get('check'))[:400]}")
    planned = c.srv.ok("POST", f"/areas/refresh?now=1&start=0&asServer=1&limitBytes={max(1, total // 3)}", timeout=60.0) or {}
    row_id = "area:" + c.waiting_area
    c.srv.ok("POST", "/packs/ui?show=true")

    def row():
        rows = (c.srv.ok("GET", "/areas/rows", timeout=60.0) or {}).get("rows") or []
        return next((r for r in rows if r.get("id") == row_id), None) or {}
    if not row().get("detailOpen"):
        c.srv.ok("POST", "/areas/ui?detail=" + urllib.parse.quote(row_id))
    time.sleep(2.0)
    r = row()
    if not any(str(t).startswith("Updating over about") for t in r.get("detail") or []) or "Update now" not in (r.get("actions") or []):
        raise RuntimeError(f"the row does not read Updating over about N days with Update now: {json.dumps(r)[:400]} {json.dumps(planned.get('days'))[:200]}")


def end_area_refresh_waiting(c):
    c.srv.call("POST", "/areas/refresh?limitBytes=0")
    pack = getattr(c, "waiting_pack", None)
    if pack:
        c.srv.call("POST", "/areas/rows/off?off=0&id=" + urllib.parse.quote("pack:" + pack))
    c.waiting_pack = None
    aid = getattr(c, "waiting_area", None)
    if aid:
        c.srv.call("DELETE", f"/areas/{aid}")
    c.waiting_area = None
    c.srv.call("POST", "/packs/ui?show=false")


SCREENS = SCREENS + [("storage-refresh", scr_storage_refresh, end_storage_refresh, "screen"),
                     ("area-refresh-waiting", scr_area_refresh_waiting, end_area_refresh_waiting, "screen")]
# end T443d


# T479: the route card as it opens, compact (the headline, the chips with their ?, Go, Save, Clear and More), the left column folded
# to the search box; the same route as the route screens (Paradise to Panorama Point, the clock pinned).
def scr_route_card_compact(c):
    pin_clock(c)
    plan_route(c.srv)
    c.srv.ok("POST", "/route/card?expanded=0")
    time.sleep(1.0)


SCREENS = SCREENS + [("route-card-compact", scr_route_card_compact, unpin_clock, "map")]
# end T479

# T491: `--prune` with --replay: the baseline file brought to the replay, in place.
def prune_baseline(baseline_path, report, today=None):
    """Strike the replay's `gone` entries and re-record its `moved` ones (new bounds) in the baseline file; `new` is never
    added (a new entry needs its reason). Twins that are equal strike one line each. Returns (struck, rerecorded)."""
    with open(baseline_path, encoding="utf-8") as f:
        doc = json.load(f)
    rows = list(doc.get("entries") or [])
    struck = rerecorded = 0
    for g in report["baseline"]["gone"]:
        if g in rows:
            rows.remove(g)
            struck += 1
    for m in report["baseline"]["moved"]:
        was = {"screen": m["screen"], "kind": m["kind"], "label": m["label"], "boundsDp": m["wasDp"]}
        if was in rows:
            rows[rows.index(was)] = {k: m[k] for k in ("screen", "kind", "label", "boundsDp")}
            rerecorded += 1
    with open(baseline_path, "w", encoding="utf-8", newline="") as f:
        f.write(baseline_text(rows, about=doc.get("about") or BASELINE_ABOUT, taken=today or doc.get("taken"), keep_order=True))
    return struck, rerecorded
# end T491


# T503: search in Settings: the box with "gps" typed (`POST /settings/search?q=`, which opens Settings on its list), the hits in
# place of the groups (title hits, then keyword, then body), the keyboard not up.
def scr_settings_search(c):
    c.srv.ok("POST", "/settings/search?q=gps")
    time.sleep(1.0)


SCREENS = SCREENS + [("settings-search", scr_settings_search, None, "screen")]
# end T503


# T518: the navigation screen on a phone on its side: the card at the start side (a share of the width), the chips at their
# own place beside it. The rotation as android-ui.py's flights-card-landscape sets it (`user_rotation` 1, auto-rotate off),
# put back in the teardown; the navigation as the navigation screen pins it (scr_nav).
def scr_nav_landscape(c):
    c.rotation_before = {k: (c.dev.shell("settings", "get", "system", k, check_ok=False) or "").strip()
                         for k in ("user_rotation", "accelerometer_rotation")}
    c.dev.shell("settings", "put", "system", "accelerometer_rotation", "0")
    c.dev.shell("settings", "put", "system", "user_rotation", "1")
    time.sleep(4.0)
    scr_nav(c)
    side = (((c.srv.ok("GET", "/nav") or {}).get("layout") or {}).get("navCard") or {}).get("side")
    if side != "start":
        raise RuntimeError(f"the navigation card is not at the start side on its side: {side!r}")


def end_nav_landscape(c):
    c.srv.call("POST", "/nav/stop")
    before = getattr(c, "rotation_before", None) or {}
    for key in ("user_rotation", "accelerometer_rotation"):  # T594: an emulator's normal ones
        c.dev.shell("settings", "put", "system", key, debug.screen_restore(c.dev.serial, key, before.get(key)), check_ok=False)
    time.sleep(3.0)


SCREENS = SCREENS + [("navigation-landscape", scr_nav_landscape, end_nav_landscape, "map")]
# end T518


# T519: the navigation card off route on a route planned on the phone, not a loop: the red banner with Reroute from here,
# Snooze and Quiet until back. The route: a hike from Glacier Vista over Panorama Point to the Golden Gate Trail junction
# (the Skyline Trail fixture's waypoints), about 1.7 km from Paradise, where every fix of this tool is (snapshot() sends one
# before the frame), so the walker stays off route through the frame; the fixes at Paradise once a second until
# `GET /nav` `ui.offRoute` (off route after 10 s of fix time).
NAV_OFF_FROM = (46.8016, -121.7355)  # Glacier Vista
NAV_OFF_TO = (46.7989, -121.7227)  # the Golden Gate Trail junction
NAV_OFF_S = 40.0  # how long the screen waits for the banner


def scr_nav_offroute(c):
    pin_nav_state(c)
    a, b = NAV_OFF_FROM, NAV_OFF_TO
    deadline = time.time() + 400
    while True:  # as plan_route: a graph still building answers 503
        code, j = c.srv.call("POST", f"/route?from={a[0]},{a[1]}&to={b[0]},{b[1]}&mode=hike&wait=60000", timeout=120)
        if code == 200:
            break
        if code != 503 or time.time() > deadline:
            raise RuntimeError(f"POST /route: {code} {json.dumps(j)[:200]}")
        time.sleep(5)
    c.srv.ok("POST", "/nav/start?route=current")
    deadline, u = time.time() + NAV_OFF_S, {}
    while time.time() < deadline:
        c.srv.ok("POST", f"/location?lat={PARADISE[0]}&lon={PARADISE[1]}&accuracy=8")
        time.sleep(1.0)
        u = (c.srv.ok("GET", "/nav") or {}).get("ui") or {}
        if u.get("offRoute"):
            break
    if not u.get("offRoute") or not u.get("reroute"):
        raise RuntimeError(f"no off-route banner with Reroute from here within {NAV_OFF_S:.0f} s: {json.dumps(u)[:300]}")
    time.sleep(1.0)

def end_nav_offroute(c):
    c.srv.call("POST", "/nav/stop")
    c.srv.call("POST", "/route/clear")
    c.srv.call("POST", f"/location?lat={PARADISE[0]}&lon={PARADISE[1]}&accuracy=8")


SCREENS = SCREENS + [("navigation-offroute", scr_nav_offroute, end_nav_offroute, "map")]
# end T519


# T507: Tracks and routes on the Summits list with a row: the public Skyline Trail fixture imported (it reaches Panorama
# Point), a pass of the summit index run (`POST /beenthere/run`), then the Summits chip (`POST /tracks/ui?summits=1`) and
# the row opened, its track listed under it. end_tracks_summits deletes the track and runs a pass, so the index forgets it.
SUMMITS_FIXTURE = os.path.join(REPO, "shared", "src", "commonTest", "resources", "gpx", "skyline-loop.gpx")
_summits_track = []


def scr_tracks_summits(c):
    with open(SUMMITS_FIXTURE, "rb") as f:
        code, r = c.srv.call("POST", "/tracks/import?name=Skyline", body=f.read())
    if code != 200 or not (r or {}).get("imported"):
        raise RuntimeError(f"POST /tracks/import: {code} {json.dumps(r)[:200]}")
    _summits_track.append(r["imported"][0]["id"])
    bt = c.srv.ok("POST", "/beenthere/run") or {}
    s = c.srv.ok("POST", "/tracks/ui?open=1&filter=tracks&summits=1") or {}
    rows = (s.get("summits") or {}).get("rows") or []
    if rows:
        c.srv.ok("POST", "/tracks/ui?summit=" + urllib.parse.quote(rows[0]["key"], safe=""))
    elif (bt.get("summits") or []):
        raise RuntimeError(f"the index has summits but the list has none: {json.dumps(s.get('summits'))[:300]}")
    time.sleep(1)


def end_tracks_summits(c):
    c.srv.call("POST", "/tracks/ui?summits=0&summit=none&open=0")
    while _summits_track:
        c.srv.call("POST", "/tracks/ui?menu=" + urllib.parse.quote(_summits_track.pop()) + "&action=delete&confirm=1")
    c.srv.call("POST", "/beenthere/run")


SCREENS = SCREENS + [("tracks-summits", scr_tracks_summits, end_tracks_summits, "screen")]
# end T507


# T526: the Navigation and tracking page's last row is Busy roads (after T515's Peak names, below Panorama steering): the
# settings-navigation screen scrolls to it whole, its help and its three choices, as T330 did for Panorama steering.
STEERING_ROW_TEXTS = ("Busy roads", "Avoid", "Balanced", "Prefer")
# end T526
# T548: the page's last row is Water in the sky views (after T526's Busy roads): the screen scrolls to it whole, with Busy
# roads' last choice above it.
STEERING_ROW_TEXTS = ("Prefer", "Water in the sky views")
# end T548


def find_node(sem, pred):
    for w in sem.get("windows") or []:
        for n in w.get("merged") or []:
            if pred(n) and n.get("clickable"):
                return n
    return None


def tap_centre(dev, n):
    b = n["boundsPx"]
    dev.shell("input", "tap", str((b[0] + b[2]) // 2), str((b[1] + b[3]) // 2))
    time.sleep(1.5)


def tap_settings(c, sem):
    n = find_node(sem, lambda n: label_of(n) == "Settings")
    if not n:
        return None
    tap_centre(c.dev, n)
    ok = bool((c.srv.ok("GET", "/settings/layout") or {}).get("open"))
    c.srv.call("POST", "/settings/ui?open=0")
    return n, "settings sheet open (GET /settings/layout open)", ok


def tap_activity(c, sem):
    n = find_node(sem, lambda n: (n.get("contentDescription") or "").startswith("Activity:"))
    if not n:
        return None
    tap_centre(c.dev, n)
    ok = bool((c.srv.ok("GET", "/tracks/picker") or {}).get("open"))
    c.srv.call("POST", "/tracks/picker?open=close")
    return n, "activity picker open (GET /tracks/picker open)", ok


def tap_trip_details(c, sem):
    n = find_node(sem, lambda n: label_of(n).startswith("Trip details"))
    if not n:
        return None
    before = bool(((c.srv.ok("GET", "/route?wait=0") or {}).get("tripDetails") or {}).get("open"))
    tap_centre(c.dev, n)
    after = bool(((c.srv.ok("GET", "/route?wait=0") or {}).get("tripDetails") or {}).get("open"))
    c.srv.call("POST", f"/route/details?open={1 if before else 0}")
    return n, f"Trip details open flips ({before} to {after})", after != before


def tap_profile_close(c, sem):
    n = find_node(sem, lambda n: label_of(n) == "Close")
    if not n:
        return None
    tap_centre(c.dev, n)
    t = c.srv.ok("GET", "/tracks") or {}
    ok = not (t.get("profile") or {}).get("open", bool(t.get("profile")))
    return n, "the profile closed (GET /tracks profile)", ok


TAPS = {"map": [tap_settings, tap_activity], "route": [tap_trip_details], "profile": [tap_profile_close]}


# T373: the frame is taken between two reads of the semantics that agree, so a layout that moves while the frame is
# taken (the readout strip's caption changing and the layout rule moving what stands beside it) is caught and taken
# again rather than read as text on the map. Every labelled node's place is compared by its key (key_label), the live
# readout's own nodes left out (their words change by design); a pair of reads that differs by more than STEADY_PX at an
# edge, or a node that came or went, takes the frame again (after a settle), up to FRAME_TRIES times. The screen's entry
# has `frameTries`, and `unsteady` (the keys that still moved) when the last try did not hold. A screen whose drawing can
# stand in another arrangement than its semantics sets `drawn_check(raster, sem)` (recording-stale): a frame it answers
# with a reason is taken again the same way.
FRAME_TRIES = 6
STEADY_PX = 4


def places(sem):
    """{(window, label key): sorted bounds} of the unmerged trees' labelled nodes outside the live readout."""
    out = {}
    for wi, w in enumerate(sem.get("windows") or []):
        nodes = w.get("unmerged") or []
        live = in_layer(nodes, DYNAMIC_TAGS)
        for n in nodes:
            lab = label_of(n)
            if not lab or n["id"] in live or not n.get("boundsPx"):
                continue
            out.setdefault((wi, key_label(lab)), []).append(tuple(n["boundsPx"]))
    return {k: sorted(v) for k, v in out.items()}


def shifted(a, b, tol=STEADY_PX):
    """The label keys whose places differ between two reads (a node that came or went, or an edge past `tol` px)."""
    out = []
    for k in sorted(set(a) | set(b), key=str):
        pa, pb = a.get(k) or [], b.get(k) or []
        if len(pa) != len(pb) or any(abs(x - y) > tol for ra, rb in zip(pa, pb) for x, y in zip(ra, rb)):
            out.append(k[1])
    return out


def snapshot(c, name, scale, layer, tags=frozenset()):
    """One screen: settled frame, semantics, dump, layout; the findings. On a screen opened over the map (`layer` "screen")
    the map's own controls (`tags`) are left out of the checks and listed as one `covered` finding where they lie under it."""
    dev, srv = c.dev, c.srv
    settle(dev)
    c.frame_tries, c.unsteady = 0, []
    for _try in range(FRAME_TRIES):
        if _try:
            settle(dev, timeout=4.0)
        # A fresh fix at the same place just before the frame: the readout strip dims its words a few seconds after the
        # last fix ("no fix 8 s"), which made a slow screen's strip a contrast finding in one sweep and not the next.
        srv.call("POST", f"/location?lat={PARADISE[0]}&lon={PARADISE[1]}&accuracy=8")
        time.sleep(0.5)
        before = srv.ok("GET", "/semantics")
        _, raster = dev.frame()
        t = time.time()
        sem = srv.ok("GET", "/semantics")
        sem_ms = round((time.time() - t) * 1000)
        c.frame_tries += 1
        c.unsteady = shifted(places(before), places(sem))
        if not c.unsteady and getattr(c, "drawn_check", None):
            miss = c.drawn_check(raster, sem)  # T373: a screen whose drawing can lag its layout (recording-stale)
            if miss:
                c.unsteady = [miss]
        if not c.unsteady:
            break
        log(f"{name}: the layout moved across the frame ({', '.join(c.unsteady[:6])})"
            f"{'; taken again' if _try < FRAME_TRIES - 1 else '; kept, listed as unsteady'}")
    density = sem.get("density") or 1.0
    screen = sem.get("screenPx") or [raster.w, raster.h]
    nodes = dev.nodes()
    findings, texts_read = [], 0
    merged_all = []
    for w in sem.get("windows") or []:
        merged, unmerged = w.get("merged") or [], w.get("unmerged") or []
        if layer == "screen" and tags:
            mine = in_layer(merged, tags)
            cov = covered_finding(merged, mine, screen, density)
            if cov:
                findings.append(cov)
            merged = [n for n in merged if n["id"] not in mine]
            unmine = in_layer(unmerged, tags)
            unmerged = [n for n in unmerged if n["id"] not in unmine]
        merged_all += merged
        findings += size_findings(merged, screen, density)
        findings += unlabelled_findings(merged, screen, density)
        findings += overlap_findings(merged, screen, density)
        tf, n = text_findings(unmerged, screen, density, raster)
        findings += tf
        texts_read += n
    if layer == "map":
        code, layout = srv.call("GET", "/layout")
        if code == 200:
            findings += layout_away(layout, density)
    return raster, sem, findings, {"semanticsMs": sem_ms, "semanticsWalkMs": sem.get("ms"), "nodes": len(merged_all),
                                    "clickable": len(clickables(merged_all, screen)), "textsRead": texts_read,
                                    "dump": dump_counts(nodes, density), "density": density}


def counts(findings):
    out = {k: 0 for k in KINDS}
    for f in findings:
        out[f["kind"]] += 1
    out["under24"] = sum(1 for f in findings if f.get("under24"))
    out["contrastAdvisory"] = sum(1 for f in findings if f["kind"] == "contrast" and f.get("advisory"))
    return out


def run(args):
    t0 = time.time()
    os.makedirs(args.out, exist_ok=True)
    dev = firstrun.Device(args.serial, args.out)
    srv = Srv(dev.exe, args.serial, args.port)
    c = Ctx(dev, srv, args)
    report = {"part": "a11y", "ok": False, "serial": args.serial, "fontScales": [], "screens": [], "errors": []}
    seed = {"packsCopied": []}
    for src, name in ((args.dem, "dem.pmtiles"), (args.osm, "osm.pmtiles")):
        if src and startup.push_pack(dev.exe, args.serial, src, name):
            seed["packsCopied"].append(name)
    if seed["packsCopied"]:
        restart_app(c)
    srv.ok("GET", "/health")
    tid, gpx = startup.seed_gpx(0, 400)
    have = {t.get("id") for t in (srv.ok("GET", "/tracks").get("tracks") or [])}
    if tid not in have:
        srv.ok("POST", "/tracks/import", body=gpx.encode("utf-8"), ctype="application/gpx+xml")
    c.track_id = tid
    seed["track"] = tid
    report["seed"] = seed
    before = (dev.shell("settings", "get", "system", "font_scale", check_ok=False) or "").strip()
    report["fontScaleBefore"] = before
    if not debug.screen_is_normal("font_scale", before):  # T594
        log(f"the text size was {before} before the run, not 1.0")
    wanted = [s for s in SCREENS if not args.screens or s[0] in args.screens]
    if args.no_first_run:
        wanted = [s for s in wanted if s[0] != "first-run"]
    shot = 0
    rasters, sheet_reps = [], []
    try:
        for scale in args.font_scales:
            if not set_font_scale(dev, srv, scale):
                report["errors"].append(f"font scale {scale} not read back by GET /semantics")
            report["fontScales"].append(scale)
            srv.ok("POST", f"/location?lat={PARADISE[0]}&lon={PARADISE[1]}&accuracy=8")  # the same fix for every run
            srv.ok("POST", f"/camera?lat={RAINIER_VIEW[0]}&lon={RAINIER_VIEW[1]}&zoom={RAINIER_VIEW[2]}")
            close_all(srv)
            time.sleep(1.0)
            tags = set()
            for w in srv.ok("GET", "/semantics?tree=merged").get("windows") or []:
                tags |= map_tags(w.get("merged") or [])
            report.setdefault("mapTags", sorted(tags))
            for name, setup, teardown, layer in wanted:
                sname = f"{name}:{scale:.1f}"
                entry = {"screen": sname, "fontScale": scale}
                ts = time.time()
                close_all(srv)
                try:
                    c.best_start = None
                    c.drawn_check = None  # T373: set by a screen whose drawing can lag its layout (recording-stale)
                    setup(c)
                    raster, sem, findings, info = snapshot(c, sname, scale, layer, tags)
                    entry.update(info)
                    entry["frameTries"] = c.frame_tries  # T373
                    if c.unsteady:
                        entry["unsteady"] = c.unsteady[:12]
                    if c.best_start is not None:  # T280: the start-time line the frame was taken with
                        entry["bestStart"] = c.best_start
                        log(f"{sname}: start-time line {json.dumps(c.best_start)}")
                    taps = []
                    for tap in TAPS.get(name, []) if not args.no_taps else []:
                        try:
                            got = tap(c, sem)
                        except (OSError, RuntimeError) as e:
                            got = None
                            taps.append({"tap": tap.__name__, "error": str(e)[:200]})
                        if got:
                            n, effect, ok = got
                            taps.append({"tap": tap.__name__, "label": label_of(n), "effect": effect, "ok": ok})
                            if not ok:
                                findings.append(finding("tapMissed", n, info["density"], effect=effect))
                    entry["taps"] = taps
                    entry["counts"] = counts(findings)
                    entry["findings"] = findings
                    shot += 1
                    path = os.path.join(args.out, f"{shot:02d}-{sname.replace(':', '-')}.png")
                    marked = mark(raster, findings)
                    check.encode_png(marked, path)
                    dev.place(path)  # T295: the frame's sidecar, the area GET /camera shows (a name, never a coordinate)
                    entry["png"] = path
                    rasters.append(marked)
                    sheet_reps.append({"index": shot, "label": sname, "ok": True, "failed": []})
                except Exception as e:  # a screen that cannot be reached is listed with its reason
                    entry["skipped"] = f"{type(e).__name__}: {str(e)[:300]}"
                    log(f"{sname}: skipped: {entry['skipped']}")
                finally:
                    try:
                        if teardown:
                            teardown(c)
                    except Exception as e:
                        report["errors"].append(f"{sname} teardown: {e}")
                entry["seconds"] = round(time.time() - ts, 1)
                if "counts" in entry:
                    log(f"{sname}: {entry['counts']} in {entry['seconds']} s")
                report["screens"].append(entry)
    finally:
        try:
            end_first_run(c)
        except Exception as e:
            report["errors"].append(f"packs back: {e}")
        close_all(srv)
        # T594: 1.0 on an emulator, never a size a run that died left behind.
        dev.shell("settings", "put", "system", "font_scale", debug.screen_restore(args.serial, "font_scale", before), check_ok=False)
    # the baseline
    entries = [entry_of(s["screen"], f) for s in report["screens"] for f in s.get("findings") or [] if not f.get("advisory")]
    cand = os.path.join(args.out, "baseline-candidate.json")
    with open(cand, "w", encoding="utf-8", newline="\n") as f:
        f.write(baseline_text(entries, taken=time.strftime("%Y-%m-%d")))
    report["baselineCandidate"] = cand
    new = []
    if args.baseline:
        missing = not os.path.isfile(args.baseline)  # every finding is new: the first run, whose candidate becomes the file
        base = [] if missing else load_baseline(args.baseline)
        new, gone, matched, moved = compare(base, entries)
        report["baseline"] = {"file": args.baseline, "entries": len(base), "matched": matched, "new": new, "moved": moved,
                              "gone": gone, **({"missing": True} if missing else {})}
        report["counts"] = {"new": len(new), "moved": len(moved), "gone": len(gone), "matched": matched}
    for s, rep in zip([s for s in report["screens"] if "png" in s], sheet_reps):
        ns = [e for e in new if e["screen"] == s["screen"]]
        rep["ok"] = not ns
        k = s["counts"]
        rep["failed"] = [f"NEW {len(ns)}"] if ns else []
        rep["label"] = f"{s['screen']} {k['under48']}/{k['unlabelled']}/{k['overlap'] + k['duplicate']}/{k['textOutside']}/{k['contrast']}"
        s["new"] = len(ns)
    sheet = os.path.join(args.out, "a11y-sheet.png")
    if rasters:
        check.contact_sheet(sheet_reps, rasters, sheet, thumb_w=270, cols=6)
        report["sheet"] = sheet
    skipped = [s["screen"] for s in report["screens"] if "skipped" in s]
    report["skipped"] = skipped
    report["totals"] = counts([f for s in report["screens"] for f in s.get("findings") or []])
    report["screensChecked"] = sum(1 for s in report["screens"] if "counts" in s)
    report["seconds"] = round(time.time() - t0, 1)
    report.update(firstrun.capture_report())  # the sweep's steps.tsv line counts the capture retries
    report["ok"] = not new and not report["errors"] and (args.allow_skips or not skipped) and report["screensChecked"] > 0
    return report


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    ap.add_argument("--serial", help="the emulator or phone (required except with --replay)")
    ap.add_argument("--port", type=int, help="host port forwarded to the app's debug server (required except with --replay)")
    ap.add_argument("--replay", default="", help="T319: a saved run's report (the sweep's a11y.json) compared with --baseline, "
                    "no device")
    ap.add_argument("--prune", action="store_true", help="T491: with --replay, strike the baseline's gone entries and "
                    "re-record its moved ones in the file (never adds a new one)")
    ap.add_argument("--font-scales", default="1.0,2.0")
    ap.add_argument("--screens", default="", help="comma-separated screen names (default: all)")
    ap.add_argument("--baseline", default="")
    ap.add_argument("--dem", default="")
    ap.add_argument("--osm", default="")
    ap.add_argument("--no-first-run", action="store_true")
    ap.add_argument("--no-taps", action="store_true")
    ap.add_argument("--allow-skips", action="store_true")
    ap.add_argument("--out", default=os.path.join(REPO, "out", "a11y"))
    args = ap.parse_args()
    if args.replay:
        if not args.baseline:
            ap.error("--replay needs --baseline")
        try:
            report = replay(args.replay, args.baseline)
        except (OSError, ValueError) as e:
            print(json.dumps({"part": "a11y", "ok": False, "error": f"{type(e).__name__}: {e}"}))
            sys.exit(2)
        if args.prune and not report.get("error"):
            report["pruned"] = dict(zip(("struck", "rerecorded"), prune_baseline(args.baseline, report, time.strftime("%Y-%m-%d"))))
        print(json.dumps(report, indent=1))
        sys.exit(0 if report["ok"] else 1)
    if not args.serial or args.port is None:
        ap.error("--serial and --port are required (except with --replay)")
    args.font_scales = [float(x) for x in args.font_scales.split(",") if x.strip()]
    args.screens = [x for x in args.screens.split(",") if x]
    try:
        report = run(args)
    except Exception as e:
        report = {"part": "a11y", "ok": False, "error": f"{type(e).__name__}: {e}"}
    print(json.dumps(report, indent=1))
    sys.exit(0 if report.get("ok") else 1)


if __name__ == "__main__":
    main()
