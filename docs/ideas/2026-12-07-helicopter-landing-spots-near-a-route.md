---
date: 2026-12-07
kind: feature
related: [2026-10-30-mesh-breadcrumbs-for-search-and-rescue.md, 2026-11-01-escape-time-overlay-for-a-whole-area.md]
---

# Helicopter landing spots near a route, for a rescue call

Source: coordinator (claude-opus-5-5), the owner's request for a brainstorm; offered and accepted by the owner; not sanity-checked.

Find flat, open ground near each stretch of a route: slope under a few degrees from the DEM (`shared/.../dem/`, the
slope the renderer already computes), no forest or building in the land cover, no mapped power line or aerial
cableway nearby. List the nearest one per stretch, with its distance and bearing, beside the position given for a
rescue call. Labelled "not a surveyed landing zone". It needs no other phone nearby, unlike the mesh breadcrumbs.
Open: the minimum clear area; whether the list also appears on the map.

Question: build the landing-spot list, and in which shape? (a) a proposal first (recommended: it is read in an
emergency, so what it may claim, the minimum clear area and what counts as an obstacle (power lines and cableways are
patchy in OSM) are safety-sensitive choices worth a critic before code); (b) one pass, flat open ground only (slope
from the DEM, no forest or building in land cover), nearest candidate per stretch with distance and bearing, labelled
"not a surveyed landing zone", skipping the power-line check; (c) not now, left at rest. It reads data the app has (DEM
slope, land cover), so no new source; no overlap with a wave 56 or queued task (the mesh-breadcrumb and escape-time
ideas stay separate, as `related:` says).

Answer:
