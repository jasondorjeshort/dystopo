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
