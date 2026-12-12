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

Plan: a proposal (the owner, 2026-11-11: as recommended; both prerequisites, ADR 0049's B and the sun-and-shade work, have landed): the cost model is a routing-engine change (`CostModel` is time only) and aspect on edges a graph format step. It starts with the comfort factor (shade on summer ascents, an opt-in cost) and keeps avalanche terrain display only, deferring to the rockfall and avalanche proposal (`2026-12-07-rockfall-runout-below-cliffs.md`); an ADR 0044 survey decides one switch or one setting per factor.
