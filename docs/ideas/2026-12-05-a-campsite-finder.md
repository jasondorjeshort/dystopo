---
date: 2026-12-05
kind: feature
related: [2026-11-21-one-clock-for-the-whole-app-past-and-future.md]
---

# A campsite finder

Source: coordinator (claude-opus-5-5), the owner's request for a brainstorm (an experiment run outside this tree, three offers from one commit); offered and accepted by the owner; not sanity-checked. Moonshot.

Rank places to camp near a route or a point from data the app already reads: flat ground from the elevation grid, at
least a set distance from water (`routing/WaterAlong.kt`; 60 m is the common leave-no-trace figure, to be checked),
shelter from the prevailing wind from the terrain, and optionally morning sun (`horizon/SunPath.kt`; the one-clock idea
names "will this campsite get morning sun"). Where camping is allowed needs land status, which the app lacks today
(PLANNING's overlay table lists PAD-US as a candidate; it needs a `sources.json` entry first), so a first version
marks candidates without promising they are legal.


2026-12-11: merged from `2026-12-07-helicopter-landing-spots-near-a-route.md` (the owner: "This is the same thing as campsite search (just a different scale and openness requirement). Merge them. Proposal first though."). One finder, two scales: a campsite (a tent-sized flat spot) and a helicopter landing spot (a larger flat, open area clear of obstacles); the one proposal covers both. The absorbed file, verbatim below its title:

Source: coordinator (claude-opus-5-5), the owner's request for a brainstorm; offered and accepted by the owner; not sanity-checked.

Find flat, open ground near each stretch of a route: slope under a few degrees from the DEM (`shared/.../dem/`, the
slope the renderer already computes), no forest or building in the land cover, no mapped power line or aerial
cableway nearby. List the nearest one per stretch, with its distance and bearing, beside the position given for a
rescue call. Labelled "not a surveyed landing zone". It needs no other phone nearby, unlike the mesh breadcrumbs.
Open: the minimum clear area; whether the list also appears on the map.

Was Question: build the landing-spot list, and in which shape? (a) a proposal first (recommended: it is read in an
emergency, so what it may claim, the minimum clear area and what counts as an obstacle (power lines and cableways are
patchy in OSM) are safety-sensitive choices worth a critic before code); (b) one pass, flat open ground only (slope
from the DEM, no forest or building in land cover), nearest candidate per stretch with distance and bearing, labelled
"not a surveyed landing zone", skipping the power-line check; (c) not now, left at rest. It reads data the app has (DEM
slope, land cover), so no new source; no overlap with a wave 56 or queued task (the mesh-breadcrumb and escape-time
ideas stay separate, as `related:` says).

Was Answer: "This is the same thing as campsite search (just a different scale and openness requirement). Merge them. Proposal first though." (the owner, 2026-12-11).

Question: how do you want the campsite finder built? (a) a proposal first (recommended: it is a moonshot that mixes four
inputs (flat ground, distance from water, wind shelter, sun) with a legal-status layer the app lacks, so the ranking
rule and what it may promise should be decided and criticised before code); (b) one pass, flat ground plus distance
from water only, using the slope the renderer computes and `routing/WaterAlong.kt`, shown as candidate markers near a
route or point, labelled "not checked for camping rules"; PAD-US land status, wind and sun left for later; (c) not now,
left at rest. Any land-status source needs its own `sources.json` entry first and your choice of source. No overlap with
a wave 56 or queued task.

Answer: as recommended: a proposal first (the owner, 2026-12-11).
