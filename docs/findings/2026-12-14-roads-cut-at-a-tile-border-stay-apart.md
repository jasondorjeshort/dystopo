---
date: 2026-12-14
status: resolved (T524)
area: routing
promoted_to: shared/src/commonMain/kotlin/io/github/jasondorjeshort/dystopo/routing/RoutingGraphBuilder.kt (BORDER_JOIN_M, joinAtBorders), docs/reference/devtool-commands.md (route area, borderEnds)
---

# Roads cut at a tile border can stay apart in the routing graph, and drives detour round the gap

## Question

The owner, 2026-12-14, on v0.1.57-alpha in a large held area (private; described generically): a drive left a
paved highway for about 8 km of unpaved county roads, longer and slower than staying on the highway and the paved
road that leaves it. Why did the drive planner prefer the detour?

## What was tried

An Opus-class agent rebuilt the place on the PC from the same public OpenMapTiles-schema tiles the phone's area was
built from (`route omt-pack --bbox`, `route --pack --mode drive --breakdown --against quick`, and `route area`, the
phone's build path), probed the roads with short drives on both sides of the suspect points, and decoded the raw
tiles. The first guess, unpaved roads with no surface tag priced as paved, was wrong: the tiles tag those roads
unpaved and the planner already charges them 1.25x.

## Result

A graph connectivity fault, not a pricing one. The paved road (secondary) and the highway itself (trunk) each run
almost along a z14 tile border for a stretch; each tile simplifies the line a little differently, so where a road
meets the border at a shallow angle the cut point moves along the border, and the two cut ends land just over a
metre apart (1.02 m and about 1.2 m). `RoutingGraphBuilder.SNAP_M` is 1.0 m, so the pieces never join; `route area`
lists both pairs among its `borderJoins` dead ends. Every probe eastbound across the cut on the paved road routed
back. The plan the graph allows: 22.4 km, 2,165 s (the owner's detour, reproduced to the metre on both build paths).
The road as it really runs, joined: about 16.9 km, about 870 s.

The phone's own breakdown was not read: the running app was the release build, which has no debug routes.

T524 (2026-12-19) built the border join: after the 1 m snap, a line's end cut at a tile border and still used by that
line alone joins the nearest such end on the same border from the other side (same level, class and name, each the
other's nearest) within `RoutingGraphBuilder.BORDER_JOIN_M`; the partitioned build carries the cut ends in its border
band and stays byte for byte the one pass's; graph version 7. The width came from `route area`'s new `borderEnds`
bands (each cut end's nearest end across): on `rainier-park` and `mont-blanc` no cut end had one within 25 m (0 and 1
ends; the one at 45.935598, 6.877441 has none), nor on `sea-tac` and boxes round Spokane and Portland (1, 3 and 6 ends);
round Yakima the one pair at 5 to 10 m (5.3 m) was a parking aisle and a service road each ending just past the border,
which must stay apart; the owner's pairs lay 1.0 to 1.2 m apart. W = 3 m sits between. `borderJoins` dead ends:
`rainier-park` 2 before and after, `mont-blanc` 4 and 4, none of them a cut end with a partner (a path passing a tile
corner, real ends); the public drives (`route --tour`) did not move. The owner's case: the drive 22,410 m / 2,165 s
before, 17,257 m / 904 s after (the area's border dead ends 4 to 0); the whole trip's drive 97.4 km / 5,506 s before,
92.2 km / 4,250 s after. Its walk and bike still find no route: the highway the ends lie on is closed to them, which is
the bike and foot weights' task.

## Next (when this was open)

Join pieces cut at a tile border with a wider tolerance than other vertices: 3 to 5 m between cut points on the same
border, for lines of compatible class (the builder already marks clipped points for bridges and tunnels). Measure the
`borderJoins` dead-end count before and after on `rainier-park` and `mont-blanc`, and the six public drives of
`docs/reference/devtool-commands.md` (they should not move, or the report says why). A synthetic test: one road
clipped into two tiles with cut points 1.5 m apart along a shallow-angle border must route through. The same fault
breaks walk and bike routes on the same roads, so it lands before the bike and foot weights (idea
`docs/ideas/2026-12-10-bike-routes-shut-out-of-trunk-roads.md`).
