---
date: 2026-12-23
status: open
area: android / offline areas, the tile store
---

# The offline areas before blocks: what a circle, a removal and a held view cost

## Question

ADR 0089 predicts what its blocks change: a removal of one of two overlapping areas frees exactly what the other does not
hold, a 5 km circle at Full takes under 75% of the bytes, a held z14 view is within 0.2 s. What are the figures on `main`
before the first block (5e9107ca, with T571's move of the removal code, which changes no behaviour)?

## What was tried

`tools/areas-part.py` (the sweep's part `areas`) with `--circle-runs 3 --open-runs 10`: a debug build on an emulator (API 35,
pixel_6, 4 cores, 3 GB), against the PC's own `serve --live` with the Rainier maps and the shared cache. That server's
way out was a dead proxy, so a tile not on the PC failed instead of loading the public host (it fetched none). Circles of
5 km at Full: A round 46.853,-121.76 and B round 46.853,-121.71, 3.8 km apart. The maps over Rainier were off. Tiles and
bytes are the store's files (`stat`), those no area holds cleared first; "on disk" is `stat`'s blocks, 4 KB here.

## Result

**A circle at Full (A), three runs.** Each run stored 1,414 tiles, 119,375,709 bytes, 128,057,344 on disk. In the first run
4 contour tiles the phone had made for the view came on top, held with the area (1,418 tiles; 119,462,548 bytes). Elevation
is 692 tiles, 109.2 MB (z15 alone 288, 44.1 MB); vector 722 tiles, 10.1 MB. Downloads: 45.2, 38.8 and 48.2 s.

**The sheet's figure is under 60% of it.** The plan says 554 tiles, 68.7 MB (three of three): it counts the tiles the circle
touches with their margin, while the download takes every 8 by 8 cell they reach, whole. The 75% prediction is to be read
against the store's 119.4 MB, not against the sheet.

**One of two overlapping circles removed (B), three runs.** B added 352 tiles, 25,922,119 bytes. Remove deleted 34 of them,
3,381,050 bytes (three of three; 141, 134 and 150 ms), 13% of what only B held. The other 318, 22.5 MB, stayed (323 files
in the third run, 5 of them not from B's download): unpinned, so the cache's budget may evict them later. From the code:
`Areas.remove` walks the saved plan's rows, not the whole cells the download took. An area downloaded by the plain tap
did the same. A stayed whole each time.

**The held z14 view, opened cold by a link with the network off** (17 tiles: 9 elevation, 4 vector, 4 contour), ms, ten openings:

| From | Values | Median |
|---|---|---|
| the process's start to the last tile | 8259 10688 10272 9901 9403 12140 9836 8217 8362 8839 | 9620 |
| the first tile asked to the last answered | 169 199 364 119 167 408 167 87 148 562 | 168 |
| the process's start to MapLibre fully loaded | 8733 12116 10654 10380 9846 12850 10209 8798 8812 9020 | 10028 |

The opening before them, on a new store (it walks the files and makes contours): last tile 10889, from the first asked 3391.

**What an emulator cannot tell.** The openings spread over 3.9 s (the PC was shared with other work), so 0.2 s cannot be
read from the first row; the middle row is nearest the store's own share. The PC's disk and file cache stand for the phone's
storage, which is what that prediction doubts: it stays for the owner's phone to settle. Tile counts and bytes carry over;
bytes on disk follow the phone's own block size.

**Found on the way: a clear, the same tiles again and a kill, and the index forgets them.** The store was emptied, the circle
downloaded again (1,417 entries, 1,417 files), and 40 s later the process was stopped: the next start's index held 1 entry
with all 1,417 files still on disk, uncounted and out of reach of Clear. That sequence was run once; 1,352 and 1,362
files left behind by a clear in other runs fit it. The cause, confirmed in the code (T593 mends it):
`TileCache.replay` notes a removed key in `removed`, and a later put of that key in the same journal is then refused
(`removed?.contains(key) != true`). On a phone: clear the tiles or remove an area, download it again, and the app is stopped
before the journal is folded. The part works round it: it deletes what a clear leaves (`orphans` in its report).

**Also seen, not looked into.** On a phone just made, with its only map switched off in the running app and the cache cleared, the
map stayed `notFullyLoaded`, `frameNotFullyRendered` with no tile pending for over 60 s (read on one new
emulator; on another the same wait ran out with no reason read). The part starts the app again after the switch and waits for the tiles instead.

## Next

- The same command at the block alpha's sweep, read against ADR 0089's predictions.
- The forgotten entries: mended in T593 (the last record of a key counts, and a removal beside a put records nothing); the part's step
  `clear-restart` runs the sequence.
