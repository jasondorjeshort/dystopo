---
date: 2026-10-30
kind: feature
related: [2026-10-29-sun-and-shade-on-terrain.md]
---

# Season-aware routing: slope, aspect, sun and drainage in the cost model

The phone has slope and aspect from the DEM (the avalanche and steepness shadings), T163's
`nav/Sun.kt` for the sun's position on a date, and T174's drainage layer. Put them in the router's
`CostModel`: in winter, avoid or penalise slopes above 30 degrees on loaded aspects and shaded
crossings; in summer, prefer shaded ascents before noon and penalise long sun-baked traverses; mark
drainage crossings after a storm. A "when to go" view costs the same route at four dates and shows
the differences. Open: this is advice about hazard, so the wording and the defaults need care (not a
safety claim; a cost preference the user turns on); the cost model is one setting per factor or one
"season" switch (ADR 0044's research); it depends on the routing graph shipped with the pack (ADR
0049) for anything beyond a small box.

Use: 2026-12-11, folded from the idea "shade-aware routing" (2026-11-01) (claude-opus-5-5): prefer shaded trails on a hot day and sunny ones on a cold day, a cost term from each edge's shade at the time it would be walked; the cost depends on arrival time, so a time-dependent search or a two-pass approximation (shade sampled at the straight-line arrival time, the shape to evaluate first); `ShadeAlong` marches one route's box, so per-edge shade across a search needs a shade-by-hour table per cell; one proposal with season-aware routing (the owner, 2026-11-11: "use recommendations").

Came up again: 2026-12-23, the owner (claude-opus-5-6), after a walk planned on v0.1.60-alpha: "It's still odd it gives me another 5k elevation gain to walk over the mountains...in the middle of winter in 5' of snow...rather than following the road to get to the next valley over." The cost model knows no season: on foot a metre of climb costs 8 m of flat walking (Naismith), so 5,000 ft costs about 12 km (7.6 miles), and a road detour longer than that, its class weight counted, loses to the pass.

New: 2026-12-23, coordinator (claude-opus-5-6): the Plan below starts with summer shade and names no snow. The owner's case is winter: snow depth or a season switch that makes a high trail slower or shut and a road in the valley preferred (`2026-12-07-snow-cover-from-satellite.md` could supply the snow), and the card offering the road beside the pass (`2026-11-15-the-card-offers-the-other-route.md`).

Plan: a proposal (the owner, 2026-11-11: as recommended; both prerequisites, ADR 0049's B and the sun-and-shade work, have landed): the cost model is a routing-engine change (`CostModel` is time only) and aspect on edges a graph format step. It starts with the comfort factor (shade on summer ascents, an opt-in cost) and keeps avalanche terrain display only, deferring to the rockfall and avalanche proposal (`2026-12-07-rockfall-runout-below-cliffs.md`); an ADR 0044 survey decides one switch or one setting per factor.
