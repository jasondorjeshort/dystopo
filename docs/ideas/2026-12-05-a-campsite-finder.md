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

Question: how do you want the campsite finder built? (a) a proposal first (recommended: it is a moonshot that mixes four
inputs (flat ground, distance from water, wind shelter, sun) with a legal-status layer the app lacks, so the ranking
rule and what it may promise should be decided and criticised before code); (b) one pass, flat ground plus distance
from water only, using the slope the renderer computes and `routing/WaterAlong.kt`, shown as candidate markers near a
route or point, labelled "not checked for camping rules"; PAD-US land status, wind and sun left for later; (c) not now,
left at rest. Any land-status source needs its own `sources.json` entry first and your choice of source. No overlap with
a wave 56 or queued task.

Answer: as recommended: a proposal first (the owner, 2026-12-11).
