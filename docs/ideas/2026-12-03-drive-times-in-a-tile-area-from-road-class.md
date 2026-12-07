---
date: 2026-12-03
kind: feature
related: []
---

# Drive times in a tile area from the road's class

Source: coordinator (claude-opus-5-5), a wave close; offered and accepted by the owner; not sanity-checked.

T432: routes inside an area held as map tiles alone come out about 14 % quicker than with an offline map (Paradise to Longmire), because the tiles carry no speed limits. Wanted: in the tile graph builder (shared routing, layer A of ADR 0073), a speed per road class and surface, fitted against the packs' maxspeed on the public areas, so the two agree within a few per cent. Above the bar beside "Drive speed falls on winding roads": a larger error, in every tile area.

Plan: one implementer (Opus-class), after T472 merges (it also edits tile-graph building; no file overlap expected, but the
speed fit is measured on the graph T472 builds). Today the tile graph's coarse and tile modes clear `maxspeedKmh`
(`shared/.../routing/RoutingGraphBuilder.kt`, `coarseAttrs` and `WayAttrs.of`), so `CostModel.speedKmh`
(`shared/.../routing/Router.kt`) falls back to one class speed per `WayClass`, which is the 14 % gap T432 measured. Change:
a per-class and per-surface default speed table used when a tile-built edge has no `maxspeed`, fitted to the packs'
`maxspeed` (mean posted speed per class and surface) on the public areas in `areas.json` (Rainier, Mont Blanc, Glacier/Waterton,
Bonneville), with the fit's inputs and the table's source recorded in the table's KDoc; a pack graph with its own `maxspeed`
stays as it is. Verify: a test in `shared/src/commonTest/.../routing/` that the table is monotone by class; the devtool route
command run on the same Paradise-to-Longmire pair (public) from tiles and from a pack, both JSON times in the report, within a
few per cent; `./gradlew check` (goldens untouched). Out of scope: winding-road slowing ("Drive speed falls on winding
roads"), turn costs, any phone UI. If the fit shows no single table agrees within a few per cent on all public areas, stop and
report as a Question (a per-country table is the owner's call).
