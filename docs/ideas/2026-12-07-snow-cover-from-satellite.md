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
