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
