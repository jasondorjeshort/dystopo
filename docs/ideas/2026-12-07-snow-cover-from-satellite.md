---
date: 2026-12-07
kind: feature
related: [2026-10-31-cross-before-noon-stream-timing.md, 2026-10-30-season-aware-routing.md]
---

# Snow cover from satellite as a dated layer

Source: coordinator (claude-opus-5-5), the owner's request for a brainstorm; offered and accepted by the owner; not sanity-checked. Moonshot.

Show where snow lay on the most recent clear satellite pass, with the date. The candidate is Sentinel-2's snow
index (Copernicus data, free and open with attribution; a `sources.json` entry first), read per cell when online
by the range reader the elevation sources already use on cloud files (`shared/.../sources/`), then kept for offline
use. It would give the crossing-timing idea its missing snow line and season-aware routing real data. Open: cloud
cover (fall back to the last clear pass and say how old it is), the band math on the phone or on a server, and the
data's size per cell.

Question: do you want satellite snow cover, and from which source and in which shape? (a) a proposal first (recommended:
a new data flow and a moonshot; the source and licence (Sentinel-2 via Copernicus is the candidate), clouds, whether the
band math runs on the phone or a server, and per-cell size are all open, and a `sources.json` entry comes first and the
source is your choice); (b) a smaller first pass, a survey agent first on the free snow products (Sentinel-2, MODIS
and others, with licence and size), nothing built until you pick; (c) not now, left at rest. It would supply the snow
line for `2026-10-31-cross-before-noon-stream-timing.md` and `2026-10-30-season-aware-routing.md`; no wave 56 or queued
task overlaps.

Answer: as recommended: a proposal first (the owner, 2026-12-11).
