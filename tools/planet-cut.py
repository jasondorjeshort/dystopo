"""T442: measure cutting a region from a clustered PMTiles planet archive by byte ranges, within the host's terms.

Reads only what a figure needs: the header and root directory, the leaf directories that cover the shape, and,
for timing and the decoded-content comparison, a sample of cells. Every request goes through one fetcher that
sends the app's User-Agent, never has more than 4 requests in flight (OpenFreeMap's published limit, ADR 0060),
keeps fetched ranges in --cache so a re-run costs nothing, and appends one line per request to --log; `cost`
sums that log per host.

    python -I tools/planet-cut.py plan   --url <pmtiles> --poly state.poly --cache <dir> --log <file> [--max-zoom 14]
    python -I tools/planet-cut.py sample --url <pmtiles> --poly state.poly --cache <dir> --log <file>
                                         [--cells 4] [--block-mib 16] [--parallel-mib 4] [--seed 1]
    python -I tools/planet-cut.py diff   --url-a <older> --url-b <newer> --poly state.poly --cache <dir> --log <file>
                                         [--sample-cells 20] [--seed 1]
    python -I tools/planet-cut.py cost   --log <file>

Each prints one JSON object. The shape is an Osmosis .poly file (Geofabrik publishes one per extract). A tile is
in the shape when its centre is inside a ring or a ring's edge crosses it, at the deepest zoom; a lower zoom's
tiles are the parents of those. A cell is ADR 0060's vector cell: 8 by 8 tiles, `(z, x >> 3, y >> 3)`.
"""
import argparse
import gzip
import hashlib
import json
import math
import os
import random
import sys
import threading
import time
import urllib.request
from concurrent.futures import ThreadPoolExecutor

USER_AGENT = "dystopo-devtool/0.1 (+https://github.com/jasondorjeshort/dystopo)"
MAX_PARALLEL = 4
CELL_SHIFT = 3


# ---------------------------------------------------------------------------------------------- tile ids


def _rotate(n, x, y, rx, ry):
    if ry == 0:
        if rx == 1:
            x = n - 1 - x
            y = n - 1 - y
        x, y = y, x
    return x, y


def zxy_to_tileid(z, x, y):
    """The PMTiles v3 tile id: the tiles of all lower zooms, then the Hilbert index at z."""
    acc = ((1 << (2 * z)) - 1) // 3
    d = 0
    s = (1 << z) // 2
    while s > 0:
        rx = 1 if (x & s) else 0
        ry = 1 if (y & s) else 0
        d += s * s * ((3 * rx) ^ ry)
        x, y = _rotate(s, x, y, rx, ry)
        s //= 2
    return acc + d


# ---------------------------------------------------------------------------------------------- directories


def read_varint(b, pos):
    shift = 0
    out = 0
    while True:
        c = b[pos]
        pos += 1
        out |= (c & 0x7F) << shift
        if c < 0x80:
            return out, pos
        shift += 7


def write_varint(n):
    out = bytearray()
    while True:
        c = n & 0x7F
        n >>= 7
        if n:
            out.append(c | 0x80)
        else:
            out.append(c)
            return bytes(out)


def parse_directory(raw):
    """A decompressed PMTiles v3 directory -> list of (tile_id, offset, length, run_length)."""
    n, pos = read_varint(raw, 0)
    ids, runs, lens, offs = [], [], [], []
    last = 0
    for _ in range(n):
        v, pos = read_varint(raw, pos)
        last += v
        ids.append(last)
    for _ in range(n):
        v, pos = read_varint(raw, pos)
        runs.append(v)
    for _ in range(n):
        v, pos = read_varint(raw, pos)
        lens.append(v)
    for i in range(n):
        v, pos = read_varint(raw, pos)
        if v == 0 and i > 0:
            offs.append(offs[i - 1] + lens[i - 1])
        else:
            offs.append(v - 1)
    return [(ids[i], offs[i], lens[i], runs[i]) for i in range(n)]


def encode_directory(entries):
    """The inverse of parse_directory (uncompressed), for tests."""
    out = bytearray(write_varint(len(entries)))
    last = 0
    for e in entries:
        out += write_varint(e[0] - last)
        last = e[0]
    for e in entries:
        out += write_varint(e[3])
    for e in entries:
        out += write_varint(e[2])
    for i, e in enumerate(entries):
        if i > 0 and e[1] == entries[i - 1][1] + entries[i - 1][2]:
            out += write_varint(0)
        else:
            out += write_varint(e[1] + 1)
    return bytes(out)


def parse_header(b):
    if b[:7] != b"PMTiles" or b[7] != 3:
        raise ValueError("not a PMTiles v3 archive")
    u = lambda o: int.from_bytes(b[o:o + 8], "little")
    return {
        "rootOffset": u(8), "rootLength": u(16), "metadataOffset": u(24), "metadataLength": u(32),
        "leafOffset": u(40), "leafLength": u(48), "dataOffset": u(56), "dataLength": u(64),
        "addressedTiles": u(72), "tileEntries": u(80), "tileContents": u(88),
        "clustered": b[96], "internalCompression": b[97], "tileCompression": b[98], "tileType": b[99],
        "minZoom": b[100], "maxZoom": b[101],
    }


def decompress(b, kind):
    return gzip.decompress(b) if kind == 2 else b


# ---------------------------------------------------------------------------------------------- the shape


def read_poly(path):
    """An Osmosis .poly file -> (outer rings, holes), each a list of (lon, lat)."""
    with open(path, encoding="utf-8") as f:
        lines = [ln.strip() for ln in f]
    outer, holes = [], []
    i = 1
    while i < len(lines):
        name = lines[i]
        i += 1
        if name == "END" or name == "":
            continue
        ring = []
        while lines[i] != "END":
            lon, lat = lines[i].split()[:2]
            ring.append((float(lon), float(lat)))
            i += 1
        i += 1
        (holes if name.startswith("!") else outer).append(ring)
    return outer, holes


def lon_to_x(lon, n):
    return (lon + 180.0) / 360.0 * n


def lat_to_y(lat, n):
    r = math.radians(lat)
    return (1.0 - math.log(math.tan(r) + 1.0 / math.cos(r)) / math.pi) / 2.0 * n


def _inside(px, py, rings):
    c = False
    for ring in rings:
        n = len(ring)
        for k in range(n):
            x1, y1 = ring[k]
            x2, y2 = ring[(k + 1) % n]
            if (y1 > py) != (y2 > py) and px < x1 + (py - y1) * (x2 - x1) / (y2 - y1):
                c = not c
    return c


def cover(outer, holes, z):
    """Tiles at z in the shape: centre inside (even-odd over all rings), or touched by a ring's edge."""
    n = 1 << z
    proj = [[(lon_to_x(lo, n), lat_to_y(la, n)) for lo, la in r] for r in outer + holes]
    tiles = set()
    xs = [p[0] for r in proj for p in r]
    ys = [p[1] for r in proj for p in r]
    for ty in range(int(min(ys)), int(max(ys)) + 1):
        for tx in range(int(min(xs)), int(max(xs)) + 1):
            if _inside(tx + 0.5, ty + 0.5, proj):
                tiles.add((tx, ty))
    for r in proj:
        for k in range(len(r)):
            x1, y1 = r[k]
            x2, y2 = r[(k + 1) % len(r)]
            steps = max(1, int(max(abs(x2 - x1), abs(y2 - y1)) * 8))
            for s in range(steps + 1):
                t = s / steps
                tiles.add((int(x1 + (x2 - x1) * t), int(y1 + (y2 - y1) * t)))
    return tiles


def pyramid(outer, holes, max_zoom):
    """{z: set of (x, y)} for z in 0..max_zoom, lower zooms as parents of the deepest."""
    out = {max_zoom: cover(outer, holes, max_zoom)}
    for z in range(max_zoom - 1, -1, -1):
        out[z] = {(x >> 1, y >> 1) for x, y in out[z + 1]}
    return out


# ---------------------------------------------------------------------------------------------- fetching


class Fetcher:
    """Range GETs with the app's User-Agent, at most MAX_PARALLEL in flight, cached on disk, each logged."""

    def __init__(self, cache, log):
        self.cache = cache
        self.log = log
        self.gate = threading.BoundedSemaphore(MAX_PARALLEL)
        self.lock = threading.Lock()
        os.makedirs(cache, exist_ok=True)

    def _path(self, url, start, length):
        key = hashlib.sha256(url.encode()).hexdigest()[:16]
        return os.path.join(self.cache, f"{key}-{start}-{length}.bin")

    def cached(self, url, start, length):
        path = self._path(url, start, length)
        if os.path.exists(path):
            with open(path, "rb") as f:
                return f.read()
        return None

    def store(self, url, start, body):
        with open(self._path(url, start, len(body)), "wb") as f:
            f.write(body)

    def get(self, url, start, length, purpose, keep=True):
        """Bytes [start, start + length); from the cache when kept before (then no request is made)."""
        path = self._path(url, start, length)
        if keep and os.path.exists(path):
            with open(path, "rb") as f:
                return f.read()
        req = urllib.request.Request(url, headers={
            "User-Agent": USER_AGENT, "Range": f"bytes={start}-{start + length - 1}", "Accept-Encoding": "identity"})
        with self.gate:
            t0 = time.perf_counter()
            with urllib.request.urlopen(req, timeout=120) as r:
                first = r.read(1)
                ttfb = time.perf_counter() - t0
                body = first + r.read()
                status = r.status
            total = time.perf_counter() - t0
        if len(body) != length:
            raise IOError(f"asked {length} bytes at {start}, got {len(body)} (status {status})")
        with self.lock, open(self.log, "a", encoding="utf-8") as f:
            f.write(json.dumps({"host": urllib.request.urlparse(url).hostname, "purpose": purpose, "start": start,
                                "bytes": len(body), "status": status, "ttfbS": round(ttfb, 4),
                                "totalS": round(total, 4), "at": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())})
                    + "\n")
        if keep:
            with open(path, "wb") as f:
                f.write(body)
        return body


class Archive:
    def __init__(self, url, fetcher):
        self.url = url
        self.f = fetcher
        head = fetcher.get(url, 0, 16384, "header+root")
        self.h = parse_header(head)
        h = self.h
        if h["rootOffset"] + h["rootLength"] <= 16384:
            raw = head[h["rootOffset"]:h["rootOffset"] + h["rootLength"]]
        else:
            raw = fetcher.get(url, h["rootOffset"], h["rootLength"], "root")
        self.root = parse_directory(decompress(raw, h["internalCompression"]))
        self.leaves = {}
        self.wanted = set()

    def dir_cost(self):
        """Requests and bytes a cold reader spends on directories for every leaf looked up so far: the header with
        the root in one request, then adjacent leaves in one request each run."""
        runs = ranges(list(self.wanted), 0)
        return 1 + len(runs), 16384 + sum(e - s for s, e in runs)

    def _load_leaves(self, wanted):
        """Fetch the leaf directories at leaf-section offsets [wanted], adjacent ones in one request."""
        self.wanted |= set(wanted)
        wanted = sorted(set(wanted) - set(self.leaves))
        h = self.h
        missing = []
        for off, ln in wanted:
            body = self.f.cached(self.url, h["leafOffset"] + off, ln)
            if body is None:
                missing.append((off, ln))
            else:
                self.leaves[(off, ln)] = parse_directory(decompress(body, h["internalCompression"]))
        runs = []
        for off, ln in missing:
            if runs and runs[-1][1] == off:
                runs[-1][1] = off + ln
                runs[-1][2].append((off, ln))
            else:
                runs.append([off, off + ln, [(off, ln)]])

        def one(run):
            start, end, parts = run
            body = self.f.get(self.url, h["leafOffset"] + start, end - start, "leaf directories", keep=False)
            out = []
            for p in parts:
                part = body[p[0] - start:p[0] - start + p[1]]
                self.f.store(self.url, h["leafOffset"] + p[0], part)
                out.append((p, parse_directory(decompress(part, h["internalCompression"]))))
            return out

        with ThreadPoolExecutor(MAX_PARALLEL) as ex:
            for got in ex.map(one, runs):
                for p, entries in got:
                    self.leaves[p] = entries

    def lookup(self, ids):
        """{tile_id: (offset, length)} for the ids present, reading leaves as needed (two levels at most here)."""
        ids = sorted(ids)
        root_ids = [e[0] for e in self.root]
        need = {}
        out = {}
        import bisect
        for tid in ids:
            i = bisect.bisect_right(root_ids, tid) - 1
            if i < 0:
                continue
            e = self.root[i]
            if e[3] == 0:
                need.setdefault((e[1], e[2]), []).append(tid)
            elif tid < e[0] + e[3]:
                out[tid] = (e[1], e[2])
        self._load_leaves(need.keys())
        for key, tids in need.items():
            entries = self.leaves[key]
            lids = [e[0] for e in entries]
            for tid in tids:
                i = bisect.bisect_right(lids, tid) - 1
                if i < 0:
                    continue
                e = entries[i]
                if e[3] == 0:
                    raise ValueError("a third directory level; not handled")
                if tid < e[0] + e[3]:
                    out[tid] = (e[1], e[2])
        return out

    def tile_range(self, off, ln):
        return self.h["dataOffset"] + off, ln


def ranges(intervals, gap):
    """Merge (start, length) byte intervals whose gaps are at most [gap] -> list of [start, end)."""
    merged = []
    for s, ln in sorted(set(intervals)):
        e = s + ln
        if merged and s <= merged[-1][1] + gap:
            merged[-1][1] = max(merged[-1][1], e)
        else:
            merged.append([s, e])
    return merged


def blocks(merged, block):
    """Requests when each range is fetched in pieces of at most [block] bytes."""
    return sum(max(1, math.ceil((e - s) / block)) for s, e in merged)


def shape_index(archive, pyr):
    ids = {}
    for z, tiles in pyr.items():
        for x, y in tiles:
            ids[zxy_to_tileid(z, x, y)] = (z, x, y)
    return ids, archive.lookup(ids.keys())


# ---------------------------------------------------------------------------------------------- commands


def cmd_plan(a):
    f = Fetcher(a.cache, a.log)
    arc = Archive(a.url, f)
    outer, holes = read_poly(a.poly)
    pyr = pyramid(outer, holes, a.max_zoom)
    ids, found = shape_index(arc, pyr)
    per_zoom = {}
    for z in sorted(pyr):
        tz = [t for t, v in ids.items() if v[0] == z]
        present = [found[t] for t in tz if t in found]
        uniq = set(present)
        per_zoom[z] = {"tilesInShape": len(tz), "tilesPresent": len(present), "uniqueContents": len(uniq),
                       "bytes": sum(ln for _, ln in uniq)}
    report = {"url": a.url, "header": arc.h, "maxZoom": a.max_zoom, "perZoom": per_zoom, "cuts": {}}
    for top in sorted({13, a.max_zoom}):
        if top > a.max_zoom:
            continue
        iv = [arc.tile_range(*found[t]) for t, v in ids.items() if v[0] <= top and t in found]
        uniq = set(iv)
        cut = {"tiles": sum(per_zoom[z]["tilesPresent"] for z in range(top + 1)),
               "uniqueContents": len(uniq), "bytes": sum(ln for _, ln in uniq)}
        for gap_name, gap in (("gap0", 0), ("gap64KiB", 65536), ("gap1MiB", 1 << 20)):
            m = ranges(iv, gap)
            cut[gap_name] = {"ranges": len(m), "bytesFetched": sum(e - s for s, e in m),
                             "requestsInBlocksOf16MiB": blocks(m, 16 << 20),
                             "requestsInBlocksOf64MiB": blocks(m, 64 << 20)}
        cells = {(x >> CELL_SHIFT, y >> CELL_SHIFT) for (x, y) in pyr[top]}
        cut["cellsAtDeepestZoom"] = len(cells)
        report["cuts"][f"z0-{top}"] = cut
    # A listing per ADR 0060 S2: 16 bytes per tile present; a cell key and a 64-bit presence mask per cell.
    for z in sorted({13, a.max_zoom}):
        cells = {}
        for t, (zz, x, y) in ids.items():
            if zz == z and t in found:
                cells.setdefault((x >> CELL_SHIFT, y >> CELL_SHIFT), 0)
                cells[(x >> CELL_SHIFT, y >> CELL_SHIFT)] += 1
        n_tiles = sum(cells.values())
        report.setdefault("listing", {})[f"z{z}"] = {
            "cells": len(cells), "tiles": n_tiles, "bytesHashes": n_tiles * 16,
            "bytesWithKeysAndMasks": n_tiles * 16 + len(cells) * (8 + 8),
            "tilesPerCellMean": round(n_tiles / max(1, len(cells)), 2)}
    report["directoryRequests"], report["directoryBytes"] = arc.dir_cost()
    print(json.dumps(report, indent=1))


def cell_ranges(arc, ids, found, z):
    """{cell: (start, end, tiles)} for the cells at z, each as the span of its tiles' bytes in the archive."""
    cells = {}
    for t, (zz, x, y) in ids.items():
        if zz != z or t not in found:
            continue
        s, ln = arc.tile_range(*found[t])
        c = cells.setdefault((x >> CELL_SHIFT, y >> CELL_SHIFT), [None, None, []])
        c[0] = s if c[0] is None else min(c[0], s)
        c[1] = s + ln if c[1] is None else max(c[1], s + ln)
        c[2].append((t, s, ln))
    return cells


def cmd_sample(a):
    """Cold latency on single cells and throughput on one block, one request and MAX_PARALLEL requests at once."""
    f = Fetcher(a.cache, a.log)
    arc = Archive(a.url, f)
    outer, holes = read_poly(a.poly)
    pyr = pyramid(outer, holes, a.max_zoom)
    ids, found = shape_index(arc, pyr)
    cells = cell_ranges(arc, ids, found, a.max_zoom)
    rnd = random.Random(a.seed)
    # Contiguous cells only (one range each); the spread is the span over the tiles' bytes.
    contiguous = [c for c, v in cells.items() if v[1] - v[0] == sum(ln for _, _, ln in v[2])]
    pick = rnd.sample(sorted(contiguous), min(a.cells, len(contiguous)))
    singles = []
    for c in pick:
        s, e, _ = cells[c]
        t0 = time.perf_counter()
        f.get(a.url, s, e - s, "sample: one cell", keep=False)
        singles.append({"bytes": e - s, "seconds": round(time.perf_counter() - t0, 3)})
    # One block of block-mib from the middle of the shape's z max bytes, then MAX_PARALLEL pieces of parallel-mib.
    iv = sorted(arc.tile_range(*found[t]) for t, v in ids.items() if v[0] == a.max_zoom and t in found)
    mid = iv[len(iv) // 2][0]
    blk = a.block_mib << 20
    t0 = time.perf_counter()
    f.get(a.url, mid, blk, "sample: one block", keep=False)
    one_block = {"bytes": blk, "seconds": round(time.perf_counter() - t0, 3)}
    piece = a.parallel_mib << 20
    starts = [mid + blk + k * piece for k in range(MAX_PARALLEL)]
    t0 = time.perf_counter()
    with ThreadPoolExecutor(MAX_PARALLEL) as ex:
        list(ex.map(lambda s: f.get(a.url, s, piece, "sample: parallel pieces", keep=False), starts))
    par = {"requests": MAX_PARALLEL, "bytes": piece * MAX_PARALLEL, "seconds": round(time.perf_counter() - t0, 3)}
    print(json.dumps({"url": a.url, "singleCells": singles, "oneBlock": one_block, "parallel": par}, indent=1))


# -------------------------------------------------------------------------------- decoded content (MVT)


def _pb_fields(b):
    """Top-level protobuf fields of [b] -> list of (field number, wire type, value)."""
    pos = 0
    out = []
    while pos < len(b):
        key, pos = read_varint(b, pos)
        num, wt = key >> 3, key & 7
        if wt == 0:
            v, pos = read_varint(b, pos)
        elif wt == 2:
            ln, pos = read_varint(b, pos)
            v = bytes(b[pos:pos + ln])
            pos += ln
        elif wt == 1:
            v = bytes(b[pos:pos + 8])
            pos += 8
        elif wt == 5:
            v = bytes(b[pos:pos + 4])
            pos += 4
        else:
            raise ValueError(f"wire type {wt}")
        out.append((num, wt, v))
    return out


def mvt_features(tile, with_ids=False):
    """A decoded MVT -> sorted list of (layer, type, geometry bytes, sorted (key, value) tags[, feature id]): the
    content with the features' order left out, and their ids unless [with_ids]."""
    feats = []
    for num, _, layer in _pb_fields(tile):
        if num != 3:
            continue
        name, keys, values, fs = b"", [], [], []
        for n, _, v in _pb_fields(layer):
            if n == 1:
                name = v
            elif n == 2:
                fs.append(v)
            elif n == 3:
                keys.append(v)
            elif n == 4:
                values.append(v)
        for fb in fs:
            tags, gtype, geom, fid = [], 0, b"", None
            for n, wt, v in _pb_fields(fb):
                if n == 1:
                    fid = v
                elif n == 2:
                    p, t = 0, []
                    while p < len(v):
                        x, p = read_varint(v, p)
                        t.append(x)
                    tags = sorted((keys[t[i]], values[t[i + 1]]) for i in range(0, len(t), 2))
                elif n == 3:
                    gtype = v
                elif n == 4:
                    geom = v
            feats.append((name, gtype, geom, tuple(tags)) + ((fid,) if with_ids else ()))
    feats.sort()
    return feats


def cmd_diff(a):
    """The share of cells at max zoom whose content differs between two runs.

    Stage A, directories only: a cell differs when a tile is present in one run only or its stored length differs.
    Stage B, a sample of cells of each kind read from both runs: decoded bytes equal or not; if not, the feature
    multisets (layer, type, geometry, tags) with and without the feature ids (order left out either way). The
    estimate weighs each kind's sampled rate by its stage A count."""
    f = Fetcher(a.cache, a.log)
    arcs = [Archive(a.url_a, f), Archive(a.url_b, f)]
    outer, holes = read_poly(a.poly)
    pyr = pyramid(outer, holes, a.max_zoom)
    z = a.max_zoom
    tiles = {zxy_to_tileid(z, x, y): (z, x, y) for x, y in pyr[z]}
    founds = [arc.lookup(tiles.keys()) for arc in arcs]
    cells = {}
    for t, (_, x, y) in tiles.items():
        cells.setdefault((x >> CELL_SHIFT, y >> CELL_SHIFT), []).append(t)
    changed_by_dir, same_by_dir, empty = [], [], 0
    tiles_changed = tiles_present = 0
    for c, ts in cells.items():
        ch = False
        any_present = False
        for t in ts:
            pa, pb = founds[0].get(t), founds[1].get(t)
            if pa or pb:
                any_present = True
                tiles_present += 1
            if (pa is None) != (pb is None) or (pa and pb and pa[1] != pb[1]):
                ch = True
                tiles_changed += 1
        if not any_present:
            empty += 1
        elif ch:
            changed_by_dir.append(c)
        else:
            same_by_dir.append(c)
    n = len(changed_by_dir) + len(same_by_dir)
    report = {"runs": [a.url_a, a.url_b], "zoom": z, "cellsInShape": len(cells), "cellsWithNoTile": empty,
              "cellsWithTiles": n, "stageA": {
                  "cellsLengthOrPresenceDiffers": len(changed_by_dir), "cellsAllLengthsEqual": len(same_by_dir),
                  "share": round(len(changed_by_dir) / max(1, n), 4),
                  "tilesPresentEitherRun": tiles_present, "tilesLengthOrPresenceDiffers": tiles_changed,
                  "tileShare": round(tiles_changed / max(1, tiles_present), 4)}}
    rnd = random.Random(a.seed)

    def read_cell(c):
        out = []
        for i, arc in enumerate(arcs):
            ts = sorted(t for t in cells[c] if t in founds[i])
            spans = [arc.tile_range(*founds[i][t]) for t in ts]
            got = {}
            for s, e in ranges(spans, 65536):
                body = f.get(arc.url, s, e - s, "diff: cell", keep=True)
                for t, (ts0, ln) in zip(ts, spans):
                    if s <= ts0 < e:
                        got[t] = gzip.decompress(body[ts0 - s:ts0 - s + ln]) if arc.h["tileCompression"] == 2 \
                            else body[ts0 - s:ts0 - s + ln]
            out.append(got)
        return out

    def judge(sample):
        res = {"cells": len(sample), "decodedBytesDiffer": 0, "featuresOrIdsDiffer": 0, "featuresDiffer": 0,
               "tiles": 0, "tilesDecodedBytesDiffer": 0, "tilesIdsOnly": 0, "tilesFeaturesDiffer": 0,
               "layersWithFeatureChanges": {}}
        for c in sample:
            ga, gb = read_cell(c)
            kinds = set()
            for t in set(ga) | set(gb):
                res["tiles"] += 1
                if ga.get(t) == gb.get(t):
                    continue
                res["tilesDecodedBytesDiffer"] += 1
                kinds.add("bytes")
                if t not in ga or t not in gb:
                    res["tilesFeaturesDiffer"] += 1
                    kinds |= {"ids", "features"}
                    continue
                fa, fb = mvt_features(ga[t]), mvt_features(gb[t])
                if fa != fb:
                    res["tilesFeaturesDiffer"] += 1
                    kinds |= {"ids", "features"}
                    lost = {}
                    for x in fa:
                        lost[x] = lost.get(x, 0) + 1
                    for x in fb:
                        lost[x] = lost.get(x, 0) - 1
                    for x, v in lost.items():
                        if v:
                            name = x[0].decode("utf-8", "replace")
                            res["layersWithFeatureChanges"][name] = res["layersWithFeatureChanges"].get(name, 0) + 1
                elif mvt_features(ga[t], True) != mvt_features(gb[t], True):
                    res["tilesIdsOnly"] += 1
                    kinds.add("ids")
            res["decodedBytesDiffer"] += "bytes" in kinds
            res["featuresOrIdsDiffer"] += "ids" in kinds
            res["featuresDiffer"] += "features" in kinds
        return res

    k = a.sample_cells
    sa = rnd.sample(sorted(changed_by_dir), min(k, len(changed_by_dir)))
    sb = rnd.sample(sorted(same_by_dir), min(k, len(same_by_dir)))
    before = sum(1 for _ in open(a.log, encoding="utf-8")) if os.path.exists(a.log) else 0
    report["stageB"] = {"fromLengthDiffers": judge(sa), "fromLengthsEqual": judge(sb)}
    after = sum(1 for _ in open(a.log, encoding="utf-8")) if os.path.exists(a.log) else 0
    report["stageB"]["requests"] = after - before
    ra = report["stageB"]["fromLengthDiffers"]
    rb = report["stageB"]["fromLengthsEqual"]
    share_a = len(changed_by_dir) / max(1, n)
    for kind, key in (("decodedBytes", "decodedBytesDiffer"), ("featuresWithIds", "featuresOrIdsDiffer"),
                      ("featuresWithoutIds", "featuresDiffer")):
        pa = ra[key] / max(1, ra["cells"])
        pb = rb[key] / max(1, rb["cells"])
        report.setdefault("estimate", {})[kind] = round(share_a * pa + (1 - share_a) * pb, 4)
    report["directoryCost"] = [arc.dir_cost() for arc in arcs]
    print(json.dumps(report, indent=1))


def cmd_cost(a):
    per = {}
    with open(a.log, encoding="utf-8") as f:
        for line in f:
            r = json.loads(line)
            p = per.setdefault(r["host"], {"requests": 0, "bytes": 0, "byPurpose": {}})
            p["requests"] += 1
            p["bytes"] += r["bytes"]
            q = p["byPurpose"].setdefault(r["purpose"], {"requests": 0, "bytes": 0})
            q["requests"] += 1
            q["bytes"] += r["bytes"]
    print(json.dumps(per, indent=1))


def main(argv=None):
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = p.add_subparsers(dest="cmd", required=True)
    for name in ("plan", "sample", "diff"):
        s = sub.add_parser(name)
        if name == "diff":
            s.add_argument("--url-a", required=True)
            s.add_argument("--url-b", required=True)
            s.add_argument("--sample-cells", type=int, default=20)
        else:
            s.add_argument("--url", required=True)
        s.add_argument("--poly", required=True)
        s.add_argument("--cache", required=True)
        s.add_argument("--log", required=True)
        s.add_argument("--max-zoom", type=int, default=14)
        s.add_argument("--seed", type=int, default=1)
        if name == "sample":
            s.add_argument("--cells", type=int, default=4)
            s.add_argument("--block-mib", type=int, default=16)
            s.add_argument("--parallel-mib", type=int, default=4)
    s = sub.add_parser("cost")
    s.add_argument("--log", required=True)
    a = p.parse_args(argv)
    {"plan": cmd_plan, "sample": cmd_sample, "diff": cmd_diff, "cost": cmd_cost}[a.cmd](a)


if __name__ == "__main__":
    sys.exit(main())
