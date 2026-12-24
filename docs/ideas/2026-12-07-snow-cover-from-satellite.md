---
date: 2026-12-07
kind: feature
related: [2026-10-31-cross-before-noon-stream-timing.md, 2026-10-30-season-aware-routing.md, 2026-12-24-winter-routes-on-the-map.md]
---

# Snow cover from satellite as a dated layer

Source: coordinator (claude-opus-5-5), the owner's request for a brainstorm; offered and accepted by the owner; not sanity-checked. Moonshot.

Show where snow lay on the most recent clear satellite pass, with the date. The candidate is Sentinel-2's snow
index (Copernicus data, free and open with attribution; a `sources.json` entry first), read per cell when online
by the range reader the elevation sources already use on cloud files (`shared/.../sources/`), then kept for offline
use. It would give the crossing-timing idea its missing snow line and season-aware routing real data. Open: cloud
cover (fall back to the last clear pass and say how old it is), the band math on the phone or on a server, and the
data's size per cell.

Added 2026-12-24 (coordinator, claude-opus-5-6; offered and accepted by the owner): a second candidate, for the US, is
the daily snow analysis SNODAS (https://nsidc.org/data/g02158): snow depth and water content on a 1 km grid over the
contiguous US, every day, with no cloud gaps. A depth answers what a cover map cannot, the owner's walking route "in the
middle of winter in 5' of snow" (`2026-10-30-season-aware-routing.md`). Against it: the US only, too coarse for one
slope, and the licence wording on its page has to be settled before a `sources.json` entry.

Plan: a proposal first (the owner, 2026-12-11, as recommended): the source and licence (candidates: Sentinel-2 via Copernicus, and SNODAS for depth in the US; the source is the owner's choice and gets a `sources.json` entry first), clouds, whether the band maths runs on the phone or a server, per-cell size, and the snow line or depth it hands to season-aware routing and stream timing.
