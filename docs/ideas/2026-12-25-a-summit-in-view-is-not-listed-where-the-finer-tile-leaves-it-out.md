---
date: 2026-12-25
kind: bug
related: []
---

# A summit in view is not listed where the finer tile leaves it out

Source: coordinator (claude-opus-5-6), from T569's judge and the raw peak lists of its emulator run.

From ten points near Paradise, Point Success (4302 m, 7 km away, clearance +0.2 degrees) is in view, and neither v0.1.60
nor `main` with T569 lists it. `main` just before T569 did, from a coarse tile (z10 or z6) viewed earlier.

Cause, read from the code: `HorizonData.readPeaks` counts a coarser tile's peak only where no finer tile's peaks were
read (`Ground.answers`, `named = true`), so that a summit two copies spell differently is not listed twice. The finer
tile read there names other peaks and not this one, probably because its peak layer is thinned by rank. Not yet checked:
which copy left it out, and at which zoom it has the name.

A way to look at first: a coarser tile's peak is dropped only when the finer ground has a peak near it (T569's 200 m, or
the same height), instead of any named peak in the tile. Test: a z12 tile with one peak and a z10 tile with two, 2 km
apart, lists both; two spellings of one summit still list it once. On the device: the ten points of T569.

Plan: one Opus-class pass, the diagnosis first. (1) Read the peak layer of every held tile over Point Success, z12 down to
z6, per copy, and write down which has the name and which leaves it out. If no finer tile there names another peak, the cause
above is wrong: stop and report. (2) The rule stands in two places and both change: `HorizonData.readPeaks` (`answers(...,
named = true)`) and `coarserFromCache` (`answers` without `named`, and the finer viewed tiles in `viewed`). A tile viewed
earlier, as in the case above, comes through the second. Where the finer tile names peaks, a coarser tile's peak is dropped
only when one already found is the same summit: within 200 m, or the same height within a somewhat larger radius. Keep that
radius well under the distance to a neighbour summit of nearly the same height (check Liberty Cap against Point Success).
(3) What stays: a finer tile whose peak layer is known and empty still hides (T569), the same name within `SAME_PEAK_M` is one.
Verify: the two tests above in `HorizonDataPeaksTest`, the first red before the change, once for each of the two places; all
its present tests unchanged; on the emulator `GET /horizon` `peaks` from T569's ten points lists Point Success, and no summit twice.
Out of scope: the time the names take to read (T569's other follow-up). No open task of wave 61 owns `HorizonData.kt`.
