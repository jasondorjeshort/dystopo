---
date: 2026-12-10
kind: bug
related: [2026-12-10-route-planning-screen-too-full.md, 2026-11-14-the-route-ahead-spoken.md, 2026-10-13-spoken-directions-and-detail-levels.md]
---

# Drive directions say "the road" instead of the road's name or number

The owner, 2026-12-10, on v0.1.56-alpha, a long drive planned on the phone: "directions that don't give the road
name like this are... useless" (a screenshot, not kept: it names a private place). Every step reads "Turn left onto
the road 6.0 mi", "Turn left to stay on the road, then turn right 0.2 mi", and so on.

Cause (read from the code, not yet measured): the phone's areas and the cached online tiles are OpenMapTiles
(OpenFreeMap) archives, and OpenMapTiles keeps road names and refs in the `transportation_name` layer, not on the
`transportation` lines the routing graph is built from. `WayAttrs` (`shared/.../routing/WayClass.kt`, its KDoc says
so) therefore gets no `name` and no `ref`, and `Directions.classWord` falls back to "the road". Our own outdoors-profile
packs carry `name` on roads at z14 only (`tilebuild/PROFILE.md`), so they name roads; the phone mostly holds the other
kind. The coarse middle of a long route (z7 roads rows) has no names either, though `transportation_name` carries
motorway and trunk refs at low zooms.

Wanted: every drive instruction names the road it means: the name, else the ref ("I 80", "US 50"), else the class
word as now. Two ways to get there, to be chosen at triage: (a) the graph build joins `transportation_name` lines to
the `transportation` edges they lie on, per tile, so names enter the graph (a graph format change, built in alpha
per ADR 0033); or (b) the directions step looks up the nearest `transportation_name` line at each maneuver, a few
dozen lookups per route with no graph change. (b) looks cheaper; (a) also helps rerouting, the route-ahead line and
the "same name" merging that `Directions` already does (names would also collapse steps like "Turn left to stay on
the road", which are artefacts of unnamed segments). Check on `rainier` and `montblanc` with an OpenFreeMap pack,
long and short drives, and on the coarse middle.

Plan: way (b) now, one Opus-class implementer, about one task; way (a) waits for T457 (it bumps `GraphTileFile.VERSION`, 6 today, which rebuilds every held area's graph, sane only once wave 57's build-under-a-notification task runs rebuilds in the open, and it sits in T457's build files). The coordinator's choice after the 2026-12-10 code read: the graph already has a per-edge name table (`GraphTiles.kt`), so (a) is only the join, but (b) needs no format change and no rebuild.
- `shared/.../routing/Directions.kt`: `label` takes a name lookup (a function from a maneuver's point and bearing to name and ref, or null) and uses it before `classWord`; the "same name" merging reads the looked-up names, so "to stay on the road" steps merge.
- A new lookup in `shared/.../routing/`: the nearest `transportation_name` line within a small tolerance whose bearing agrees with the outgoing edge, from the held vector tile at the maneuver's point; the app side passes tiles from `AreaTiles` and the cache; the coarse middle reads the low-zoom refs where the tile has them.
- Call site in `RoutePlanner.kt` or `RouteSession.kt`, on the planning thread, with the tile reads bounded per route.
- Verify: commonTest on a fixture tile with a named line beside an unnamed `transportation` edge; `route` on `rainier` and `montblanc` with an OpenFreeMap-schema pack, long and short drives, printing the directions as JSON with names or refs and no "the road" where the tile names the road; an emulator screenshot of the directions list; `./gradlew check`.
- Out of scope: names in the graph (way a), rerouting's and the route-ahead line's names, foot and bike wording.
