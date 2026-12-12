---
date: 2026-12-07
kind: feature
related: [2026-10-31-cross-before-noon-stream-timing.md]
---

# Tide windows for coastal routes: when a shoreline stretch can be passed

Source: coordinator (claude-opus-5-5), the owner's request for a brainstorm; offered and accepted by the owner; not sanity-checked.

Some coastal routes can only be walked at low tide: headlands, beach stretches below cliffs. Predict tides offline
from the harmonic constants of the nearest public tide station (NOAA publishes these in the public domain; the
source needs a `sources.json` entry first; other countries' agencies to be surveyed). Find the stretches of a route
that run along the shoreline (OSM coastline, the `osm-water-polygons` source) and show "passable 09:10 to 13:40" on
the route card for the chosen date, with the tide height the window assumes. Open: how a stretch's critical height
is known (an OSM tag where mapped, the DEM's beach height otherwise, or a value the user sets). The owner,
2026-12-07: "Oh coastal tides! Definitely."

Question: build the tide windows, and from which source? You said "Definitely", so the choice left is the source and shape.
(a) a proposal first with a survey of sources (recommended: a new data flow and licence choice is yours, NOAA harmonic
constants are public domain but cover the US only, and how a stretch's critical height is known is open); (b) one pass
for US coasts only: NOAA constants as a `sources.json` entry first, offline harmonic prediction in `shared`, shoreline
stretches from the OSM coastline, "passable 09:10 to 13:40" on the route card with the assumed height, the critical
height a user-set value defaulting to the DEM beach height; other countries later; (c) not now, left at rest. No wave 56
or queued task overlaps.

Answer: as recommended: a proposal with a source survey first (the owner, 2026-12-11).
