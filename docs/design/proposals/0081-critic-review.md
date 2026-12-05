# Critic's review of proposal 0081 (the partition is the cell)

Date: 2026-12-05
Read at: 40c9d2c8 (`task/T459`). Read only; no Gradle, no emulator. Two measurements were run with Python over the
public vector tiles already in the main checkout's cache (method under "Measurements run for this review").

**Verdict in one line:** B is the right option, but the text is not adoptable as written: 2 blocking, 9 serious,
8 minor. Both blocking objections are holes in the design (what a partition build reads for elevation, and how a long
route reaches layer B once nothing is per want), not reasons to prefer A.

## Claims to verify: what the sources say

| # | Claim | Finding |
|---|---|---|
| 1 | A z14 `osm` cell is one z11 tile; a z13 DEM cell is one z11 tile | **Holds.** `Cells.kt:184-200`: `MIN_CELL_ZOOM = 10`, `DEM_SHIFT = 2`, `VECTOR_SHIFT = 3`; `GraphTiler.ZOOM = 11` (`GraphTiles.kt`, the `GraphTiler` object). |
| 2 | A one-tile version 6 file is valid, no byte change | **Holds.** `GraphTileFile.encode(source, zoom, tiles)` writes `varint(sorted.size)` with no minimum; the build zoom fits `source.zoom` (u8) and the key fits `source.fingerprint` and `demFingerprint` (strings). One thing it implies: `GraphTileCache.get` sets `joinZoom = max(source.zoom, tileZoom)`, so a z13-built piece has boundary nodes on z13 borders only, which are among a z14 neighbour's. |
| 3 | `TiledGraph` joins across files exactly first, then within 2 m, walks every file per lookup; the component refusal is conclusive only inside one file | **Holds, and is stronger than stated.** `GraphPiece.twin` (`TiledGraph.kt:65-82`), `JOIN_M = 2.0`, `pieces()` maps over every archive. `Router.kt:1152` and `:1267` call `twin(..., tolerant = q.graph.source != p.graph.source)`: with one file per partition every cross-partition join is a tolerant one. `separate()` (`Router.kt:999-1012`) returns null when the sources differ **and** when both parts are open and `fileCount != 1`, so inside one partition it is conclusive only when one part never reaches the partition's edge (objection 18). |
| 4 | The phone's graph builds sample elevation at z13 | **False on the phone.** `AreaRouting.kt:176` builds with `Trips.demSampler()`, which is `PointRead.sampler(PointRead.Mode.BEHIND, "route")` (`Trips.kt:126`, `:139`). `PointRead` (`app/terrain/TerrainRead.kt:257-275`, `:376-405`, `:457-471`) reads the deepest elevation held at the point up to z15, from packs, the tile cache and area cells, with edge blends, and in `BEHIND` mode starts a fetch of the point's tile at the network's stored depth wherever that is deeper than what answered (`PointRule.behindZoom`, `:573-578`; "More detail from online" is default on, `DirectPrefs.kt:37`). `DemElevation`'s z13 (`routing/Elevation.kt:13-17`) is the devtool's and the server's sampler. Objection 1. |
| 5 | The selection adds only the ends' areas' graphs | **Holds.** `AreaRouting.select` (`:337-369`) loops over `ends` only. |
| 6 | A line crossing two indexes is listed twice beyond 1 km; buffer points are indexed by both | **Holds from the code** (`SearchIndexBuilder` KDoc and `anchor`, `MultiPackSearch.kt:36-42`); not measured. |
| 7 | 207 KB a Greenwich tile, the index estimate, a full dense z8 shard does not fit 475 MB | **Holds.** `PlaceSearch.kt:434-457`: `(12 MiB + 1.0 x bytes) x 1.5`. 4,096 x 207 KB = 848 MB, estimate 1.29 GB; z9 337 MB; z10 98 MB; the 64 MB budget 115 MB. T405's own note says the estimate covers the peak about twice, so the real z8 peak (about 0.8 of the bytes, 680 MB) does not fit either. |
| 8 | No `GET /storage` row counts per-area graph or search files | **Holds.** `Storage.kt:187-225`: packs, online, pinned, derived (contours and shading), sources; `files/areas/` is in none and not in `totalBytes`. T457's and T458's "bytes read in `GET /storage`" cannot be met as written. |
| 9 | Less-detail areas route on their own z13 graph; public z13 tiles carry the paths and tracks a trail route needs | **First half holds** (`AreaRouting.deepest`, `:119-128`). **Second half is false as worded** (measured, below): over 67 z13 tiles with all four z14 children, z13 carries 84% of `path/path` length, 83% of footway, 60% of track, 66% of service, 34% of steps; in the one tile inside the public `rainier` box that qualified (13/1325/2888) z13 carries 1 of 7 `path/path` features, 25% of their length. Objection 4. |
| 10 | Partition sizes and times | Waiting on T456, as the proposal says. The arithmetic of the table reproduces from `RoutingGraphBuilder.kt:870-884`: 6,800 vertices 78 MB, 307,000 vertices 214 MB, 5.7 million 2.6 GB. |

Also checked: the tile counts from `areas.json` reproduce exactly for `rainier` (6 z11, 110 z14, one z8),
`rainier-park` (12, 396, one) and `greenwich` (4, 56, two); a synthetic city and state box give 30 and 1,216, and
1,410 and 85,775 with my placement, the same size as the proposal's 25 and 1,184, 1,350 and 84,960. "2 dead ends in 678
border nodes" is from `docs/reference/android-app.md` › Routes inside an area kept as tiles, and it is a figure for
tile borders **inside one build** (joined by the builder's 1 m snap), not for two files (objection 3).

### Measurements run for this review

A hand-written MVT reader (Python standard library, not committed) over the public vector tiles in the main checkout's
`cache/openfreemap/`, four planet versions; no network.

- **Border crossings from each side.** For 325 pairs of horizontally adjacent z14 tiles of one version, every
  `transportation` line was cut at the shared border from each tile's own bytes, and each west-side crossing matched to
  the nearest east-side crossing of the same class and brunnel: 807 crossings; 482 at the identical position (60%),
  641 within half a microdegree of latitude (79%, about what survives the builder's rounding to E6), **807 within 1 m**,
  none unmatched, none over 2 m. So a border node built from one side alone differs from its neighbour's in a fifth to
  two fifths of crossings, and always by less than `SNAP_M`. Not measured: z13 pairs, dense city pairs (few in the
  cache), two versions across one border.
- **What z13 holds of z14.** For 67 z13 tiles whose four z14 children are in the same version, the summed line length
  per class at z13 against its children (buffers included at both zooms, so within a few percent): `minor` 99%,
  `tertiary` 99%, `path/path` 84%, `path/footway` 83%, `service` 66%, `track` 60%, `path/cycleway` 51%, `path/steps`
  34%.

## The strongest case against B, and for A

A (a want's cell set, with T456's staged builder) changes far less this wave. The graph of a want is one build, so every
border inside it is joined by the builder's own snap, which is the only join that has been measured on tile areas.
`LongRoutes` keeps working unchanged because an end still has "a map" with a key and a box (objection 2 does not
arise). The search index keeps its format, no line rule is added, no split rule, no directory, no build-along queue;
T405's fewer-zooms path stays as a fallback that at least finds the larger places. T456 removes the one-pass heap
limit for the graph either way, so A's remaining limits are the search index of a very large want and the double
build of an overlap. The overlap is real but small in the common case the proposal names (a circle of 6 to 12
partitions inside a state: seconds to a minute of rural build, tens of kilobytes each). A's exit cost to B really is
low, since both are derived data. And B in one wave is nine moving parts on the phone across T457, T458 and T460,
all behind one emulator lane that is already thirteen tasks long.

Why B still wins: the owner asked for the final form this wave, with many overlapping wants and downloads that keep
up; ADR 0025 principle 5 says "routing is tiled, not per pack: graph tiles at a fixed zoom"; A leaves a state-sized
want with a search index no phone can build whole and makes a rebuild after one changed cell a rewrite of a want's
file; and A needs its own new parts to match B (a precedence between overlapping wants' graphs, a selection that adds
the wants along a route). The measurement above also removes the largest technical doubt about B: independently built
sides of a border do join, at 100% within 1 m in the sample, through the tolerant join the router already has. So the
alternative worth taking from A is not A itself but its caution: B with the two holes closed and three parts cut or
made explicit (objections 5, 6, 7).

## Hidden coupling found

- **Elevation:** the partition's key names one z13 DEM cell; the build reads up to z15 from packs, the tile cache and
  area cells, and may start fetches (objection 1).
- **Layer B's join:** `LongRoutes.of` and `JoinedRouter` are written on "each end's map" (a key, a box, a tile set);
  the heap refusal of a large area is what keeps the detailed search inside `MAX_SETTLED` today (objection 2).
- **The heap guard's single turn:** `HeapGuard.buildTurn` is shared by the graph, the search index and layer B's
  build; a build-along queue of partitions holds it against a shard the user is waiting on (objection 5). Loaded
  indexes lower `spareBytes`, which is the limit a dense partition build is admitted against (objection 6).
- **The refusal sentence of ADR 0049 C** ("a smaller area or a server-built pack lifts it") is false once the unit is
  fixed geometry: a smaller want leaves the same partition (objection 9).
- **T456's entry** is written for one build over one tile source with a border table in the snap band and a staging
  cursor; B needs a partition built alone, in any order, from its own side (objection 10).
- **`separate()`'s message** names `source.file` to the user (`Router.kt:1010`, "the start's part stays inside
  ..."); a partition's file name would appear there (objection 18).
- **The wants file's opaque records** (ADR 0079 item 1: a record a build cannot read is kept opaque): a sweep that
  compares the directory with the union deletes what an unread want holds (objection 15).

## Every mechanism that refuses, denies or fails closed

| Mechanism | Who lifts it, from where, during a session | Does its message say so |
|---|---|---|
| The heap guard refuses a partition build (`HeapGuard.admitBuild`) | Nobody by hand in a release build; it is asked again by the next use after `REFUSED_RETRY_MS` (30 s) when the heap has room. A debug build: `POST /route/guard?maxBytes=` and `POST /route/build?force=1` (`RouteRoutes.kt` KDoc). The user's only lever is a pack with a shipped graph there. | No. The proposal gives a disc for a refused partition at an **end** and no sentence; a refused partition in the **middle** of a route is a silent hole. ADR 0049 C's sentence would name a lever (a smaller area) that no longer works. |
| A route meets a partition not yet built ("the network is still being built") | Time, while the app is on screen (ADR 0071); nothing else. | Not as written: today's string names neither how many partitions remain nor that leaving the screen pauses it. |
| The search reaches `MAX_SETTLED` (600,000 on the phone, `RoutePlanner.kt:568`) | Nobody; a server when one is set (`FallbackRouter`). | The message says the limit; under B it is the answer to a long drive inside one holding, where layer B should have been tried (objection 2). |
| The component refusal is not conclusive across files | Not a refusal: it fails open into a full search to the limit. | Then the limit's message, which does not say the ends are on separate networks. |
| The heap guard refuses a shard at the z10 floor | Retry after 30 s; no hand lever; T405's fewer-zooms path is retired by T458. | Not specified; an old index stays searchable if one exists, otherwise names there are silently absent. |
| `SearchIndex.decode` refuses another version | Automatic: `PlaceSearch` records the message as `rebuildReason` and rebuilds (`PlaceSearch.kt:493-501`). | Yes ("search index version 2, expected 1"), in `GET /search/status`. |
| The upgrade sweep's "done" marker | Nobody: once written the sweep never runs again (objection 12). | No message. |
| T456's format stop (z12 files, any byte change) | The coordinator, by an amendment of ADR 0049 and a critic. | Yes, on the board; but the proposal's first fallback (z12 partitions) is exactly what it stops (objection 10). |
| The Storage row's Clear | The user, in Storage; rebuilt on use. | To be written (ADR 0031). |

## Pre-mortem

It is February. B shipped in v0.1.56 and was half reverted in v0.1.58. The first report came from the owner's own
phone: after downloading a state at Medium detail, a drive across it that used to plan in seconds on end discs and
the major roads now said the network was still being built, then, an hour of screen time later, "no route found
within the search limit", because both ends were in one store and nothing sent the route to layer B. While the
build-along queue worked through 1,400 partitions the phone was warm, the search box waited behind it for the heap
guard's turn, and the online tile cache filled with z15 elevation tiles nobody had asked for, since every vertex of
every partition asked for its tile "behind"; the daily limit was spent by breakfast. A Full-detail circle around a
trailhead inside that state lost a fifth of its paths the day the state was added, because the partition's build zoom
became the shallowest want's. A city user's search worked, with four shards resident at 58 MB, until a dense partition
build was refused for want of spare heap and the route silently detoured around the hole. Each of these was one line
in the proposal ("B unchanged", "the sampler reads z13", "then the rest of the held routing cells", "the cost is a
Full circle inside a Less state routing at z13") that nobody had to argue with before the tasks launched.

## Objections

### Blocking

**1. A partition build's elevation input is not what the proposal says: the key is wrong and the build fetches.**
Evidence: claim 4 above. The key "the version of the z13 DEM cell under it" names one input; the sampler reads the
deepest tile held at each vertex up to z15 (a Full want holds elevation to z15, `AreaOfInterest.kt` `AreaDetail.FULL`),
any pack's DEM, and the tile cache, so a partition's bytes depend on state its key does not name (ADR 0025 principle 2:
"every cache key names its inputs and its version"), and two neighbours built on different days can disagree on a
border node's height. Worse, in `BEHIND` mode each vertex whose held elevation is shallower than the network's asks for
its tile at the network's depth (`PointRead.behind`, default setting on). Today that happens for the one area with a
route end. Under B's build-along ("then the rest of the held routing cells") it happens for every held partition: a
Medium or Less state holds elevation to z13, a z11 tile has 256 z15 tiles under it, so a 1,350-partition holding can
ask for up to about 345,000 elevation tiles, the very bytes Medium detail was chosen to avoid. That breaks the
proposal's own constraint ("nothing here may fetch more from it") and the fair-use rule. I did not trace whether T368's
queue or the daily limit caps the fetches; a cap would turn a bulk fetch into a starved queue for the readout, not make
it right.
Resolves it: the proposal states the partition build's sampler: held only, the store's cells at one fixed zoom (z13,
ancestors where z13 is absent), never the cache, never `BEHIND`; the key names exactly the DEM cells that sampler can
read (the z13 cell, and the shallower cells when it is absent); T457's Done-when asserts `PointRead`'s `behind.route`
counter does not move during a partition build and that two builds of one partition give identical bytes. If pack
elevation is to count, the pack's identity goes in the key.

**2. "B unchanged" is not true: with one shared store, a long route has no path to layer B, and the detailed search
is no longer bounded.**
Evidence: `LongRoutes.of` (`LongRoutes.kt:73-79`) returns the local router when both ends' maps have one key, tries
the local router first when the maps' boxes touch, and falls to `JoinedRouter` only on different keys.
`AreaRouting.endMap` (`:688`) keys an end by its area id, with the area's box and its tile set as the `DetailLayer` B is
clipped by. The proposal defines none of these for a partition store. If the key is the store, two circles 400 km apart
are "one map" and the join is never tried; if the key is the partition, every route across one border is "apart".
Inside one large holding the search runs on full detail alone: the phone's budget is `MAX_SETTLED = 600,000`
(`RoutePlanner.kt:568`), and `Router.kt:619` records that a 570 km statewide drive settles 0.5 to 1.2 million. Today a
state-sized area never gets there because the heap guard refuses its graph and the route goes discs plus B; B removes
that refusal and with it the accidental bound. So the owner's own case from ADR 0073 ("routing across the state")
regresses for exactly the wants this wave adds (a state picked by name), and "no want is too large to route" is
unsupported. The same gap decides what a route does at an unbuilt or refused partition in its middle: the proposal says
"still being built", when layer B across the gap is available and is what ADR 0073's join was built for.
Resolves it: a section "The join under partitions" that defines an end's map (for example the built partitions within
a radius of the end, as a disc is today, with key, box and tile set), the rule that sends a drive to the join (ends
farther apart than a figure, or the local search ending in `SEARCH_LIMIT`, `NOT_CONNECTED` or an unbuilt partition),
and what clips B; `RoutePlanner.kt` and `LongRoutes.kt` in T457's Owns; a Done-when: a drive across a held state-sized
box with only the two ends' partitions built returns a joined route within the plan's wait, and the same drive with
every partition built returns a route, not the limit.

### Serious

**3. Border exactness is asserted, measured otherwise, and the design should rest on the tolerant join instead.**
Evidence: the border measurement above (60% identical, 79% within E6 rounding, 100% within 1 m). "Then the exact twin
matches and the 2 m tolerance is never used" is false for a fifth to two fifths of crossings when each side is built
from its own tiles; the one-pass builder hides this with its 1 m snap (`RoutingGraphBuilder.kt:102-105`, `:335-352`).
The good news is that the tolerant join suffices in the sample, and since every partition is its own `GraphSource`
the router already uses it (claim 3), with no capability bit and no version 7. What follows: (a) "identical to the
one-pass route" cannot be the test across a border (T456's Greenwich criterion holds inside one build only; the
proposal's own trigger "differs from the one-pass route" would fire on sub-metre noise); (b) a tolerant twin is the
nearest same-level boundary node within 2 m, so in a dense city two different lines crossing a border within 2 m of
each other can be joined; this was not measurable from the cache; (c) T432's 2 of 678 is a one-build figure; (d) two
partitions built from different content versions (a day-at-a-time refresh) can differ by more than 2 m where a way
was edited.
Resolves it: the proposal says the cross-partition join is the tolerant one by design and drops "exact"; T456 reports,
for Greenwich and Rainier built as separate partitions, border nodes with no twin, with a twin over 1 m, and with more
than one candidate within 2 m; T457's criterion becomes the same edge sequence and a length within a stated tolerance;
a number is set for "dead ends at a seam" (see 16).

**4. Rule (ii)'s build zoom makes one want's routing worse when another want is added.**
Evidence: "the shallowest top zoom among the routing wants whose cells touch it", so adding a Less state turns every
Full or Medium partition under it into a z13 build. Claim 9's measurement: z13 holds 84% of path length, 60% of track,
66% of service, 34% of steps, and in a Rainier tile a quarter of the paths. The proposal's own "claims to verify"
marks the z13 content "not checked here". This breaks the proposal's ten-year sentence ("every held cell routes ...
whichever want asked for it"), makes adding a want non-monotone, rebuilds other wants' partitions when a Less want
comes or goes, and removes detail from a working flow (a Full area routes at z14 today), which ADR 0031 flags.
Resolves it: a monotone rule. The simplest I can see: a partition is built at z14 from the z14 tiles the store holds
there whenever a z14 cell exists in it (whatever its mask), and at z13 only where no z14 tile is held in the
partition; the part of a mixed partition held only at z13 routes on discs and layer B. Or two keyed builds for a mixed
partition, the z13 one clipped by the z14 mask. Either way a test: adding a Less want never changes the route between
two points inside a Full want. If the owner prefers (ii) as written, it is the owner's choice with the measured
figures in front of them.

**5. The build-along queue's third stage is not "on use", and the queue has no place in the heap guard's turn.**
Evidence: "then the rest of the held routing cells in `Cells.ORDER`": one 2 km walk starts about 90 minutes of rural
builds for a state (the proposal's figure), far more where dense, while the proposal's own trigger list says build-ahead
after a tapped download "needs an amendment of ADR 0071". Building what no route asked for is the same thing by another
door. `HeapGuard.buildTurn` gives one build at a time across graphs, indexes and layer B (`AreaRouting.kt:159`,
`PlaceSearch.kt` `build`), so a shard the user is typing against waits behind the queue. Nothing says what the user
sees, how it stops, or what it costs in battery (ADR 0071's measure).
Resolves it: either cut the third stage this wave (ends first, then the corridor of the route being planned, nothing
else) or decide it openly as an amendment of ADR 0071 with visible progress, a pause, and a yield rule: a build asked by
a use (a route's end, a search) takes the turn ahead of any build-along item. With objection 2's join, a route no
longer needs the middle built at all, which removes most of the reason for the queue.

**6. Search's memory moves from the build to the query, with no bound.**
Evidence: `PlaceSearch` decodes every ready index whole (`SearchIndex.decode(s.file.readBytes())`, `:493`, `:577`,
`:661`) and nothing evicts one. T405 measured 49 KB of live index a dense tile and 0.3 KB a rural one
(`PlaceSearch.kt:446-456`). Today a large dense area is refused or thinned, so its index is small or absent. Under B
the city box's four shards are about 58 MB resident, a metro filling one z8 tile about 200 MB, and a dense country more
than the heap, held for as long as search has been used. That also lowers the spare heap a dense partition build
(estimate 210 MB) is admitted against. "No want is too large to search" is therefore not shown; ADR 0025 principle 3
asks derived caches to be bounded.
Resolves it: a resident budget for shards (bytes, least recently used, nearest the query's centre first) with a stated
answer for a query that would need more (which shards are asked, and what the list says about the rest), or a
per-shard summary that lets a far shard be skipped without loading it; T458 reports resident bytes for the city box.

**7. The split rule flaps, has no floor behaviour, and needs an input the planner's entry does not have.**
Evidence: a shard splits when its held bytes pass 64 MB. A refresh that moves a shard across the line deletes one
index and builds four, or the reverse, for a change of one tile; there is no hysteresis. At the z10 floor a tile denser
than Greenwich (the proposal's densest sample is a London suburb) passes the budget with nowhere to go, and T458 retires
T405's fewer-zooms path, so the answer there is a refusal nobody can lift (the table above). The planner (T460, pure)
must now take bytes per cell; the board's T460 takes "the shard zoom a parameter" and tests "z8 and z9 both planned".
The 1.0 weight is known to be about twice the real peak (T405's note), so the budget is also set against a figure the
code says is conservative.
Resolves it: hysteresis (split above the budget, merge only below half of it); the floor's behaviour written (keep
T405's fewer zooms for a floor shard, or a z11 level); the estimate's weight re-measured in T458 before the budget is
fixed; T460's entry rewritten for the split with the bytes' source named (the ledger, if it holds bytes per cell;
I did not verify that it does).

**8. The merge cost is misdescribed, and its test does not exist where the proposal says.**
Evidence: `SearchIndex.search` (`SearchIndex.kt:92-101`) runs the one-typo scan inside each index whenever a token of
four or more letters has no prefix match **in that index**. With one index per holding that is the rare miss; with N
shards it is every shard that does not hold the name, which is nearly all of them for nearly every query, on every
keystroke past the fourth. The cost per query is therefore a walk of every token of the holding, not "N lookups and a
sort"; `MultiPackSearch` then throws those fuzzy hits away (`:29-30`). The proposal calls this a fallback. The stated
check, "T460's synthetic merge of 1,000 shards takes over 100 ms a query on the emulator", cannot be run: T460 is a
pure task with no emulator, and its Done-when has no merge test.
Resolves it: `MultiPackSearch` asks each shard for exact and prefix matches first and runs the fuzzy pass only when
none answered (a change in `shared`, so in T460's or T458's Owns); a test with N = 1,000 synthetic shards and a query
present in one of them, timed on the JVM in T460 and on the emulator in T458, with the figure that changes the design.

**9. Dense partitions at route time, and a refused partition in the middle of a route.**
Evidence: `GraphTileCache.DEFAULT_MAX_BYTES` is 32 MB ("every graph tile of a few national-park packs"), and a search
holds strong references to every piece it touches. T76 measured the Rainier pack at 3.45 MB in memory for 57,826
vertices, about 60 bytes a vertex; a full dense partition (307,000 vertices) is then about 18 MB in memory (an
estimate; T456 can measure it), so a drive across the city box holds several partitions at once, outside any guard,
beside the resident indexes of objection 6. Today that box is refused and routes on discs. Separately, the heap guard
admits by the spare heap of this phone at this moment, so a phone with a smaller heap than the emulator's refuses
partitions the emulator builds; the proposal gives a refused partition a disc at an end, and says nothing of one in the
middle of a route, where the search just finds a hole.
Resolves it: T456 reports a dense partition's `approxBytes` in memory; the proposal says what bounds the pieces a
route holds (the settle budget, a byte budget, or the join of objection 2 for anything long); a refused partition on a
route's way is named in the result (which partition, why, and that a pack with a shipped graph lifts it) and crossed on
layer B.

**10. T456's entry does not build what B needs, and the z12 fallback is not "still B".**
Evidence: T456's Goal is ADR 0049 C's: one build over a tile source, "a border table in the snap band so twins across
a border are exact", a staging cursor, the encoder writing bodies as it goes. B needs one partition built alone, in any
order, on any day, from the tiles on its own side, with its component labels and open flags computed for that
partition alone; the staging file and the border table serve the pack case only. The proposal says T456 is "in
flight"; it has not started, and the board's order line re-reads T457, T458 and T460 against the adoption but not
T456. The first fallback ("the partition becomes the z12 tile, four files per cell, still B") meets three walls:
`TiledGraph` requires one tile zoom across all files (`TiledGraph.kt:299-301`) and shipped pack graphs are z11; T456's
format stop names z12 files; ADR 0049 pinned z11 pending this measure.
Resolves it: T456's entry is amended before it launches (a per-partition entry point; own-side borders; a test that
two partitions built separately, in both orders, give the same bytes and route across the border); the z12 fallback is
written out (four quarter files that each carry one z11 tile entry and join at z12 borders through `joinZoom`, or z12
tile files and what happens to packs), or the proposal says that case stops for an amendment.

**11. "At most once per refresh" has no meaning for shared pieces under a refresh that runs a day at a time.**
Evidence: ADR 0079 item 6's rule is per want. The owner's final form is a slow rolling refresh (T443i's ranker, "a
day at a time"). A z8 shard covers up to 64 z14 cells plus the z12 and z10 cells over them, so it is dirty after every
day in which any of them moved, and is rebuilt at the next search each time (a full rural shard about 18 MB of tiles;
a dense z9 shard 212 MB, minutes); a z13 cell dirties four partitions, and eight more if T456's border table reads the
neighbour's band. The proposal has no estimate of the rebuild work a week of trickle refresh causes for the state
box, and "a rebuild is one shard, not a want" hides that the shard may be rebuilt seven times where a want was rebuilt
once.
Resolves it: the rule restated per piece (a dirty piece is used stale and rebuilt on use at most once per stated
interval, or once the cells under it have all reached one version), and one worked row: the state box, a seventh of
its cells refreshed a day, pieces rebuilt and seconds spent per day.

### Minor

**12. The upgrade sweep's marker strands files after a downgrade.** v0.1.54 rebuilds per-area files on use; the next
upgrade finds the marker and never deletes them, and the per-area sweeps are gone. Resolves it: no marker; an
idempotent delete of `files/areas/*-graph.idx`, `*-search.idx` and their `.tmp` files whenever the partition sweep runs.

**13. Search index version 2 is under-described (ADR 0033).** What I found: no server, peer or pack file carries a
search index (`SearchIndex` is read only by `PlaceSearch`, `PackManager`'s cleanup and the devtool's `search`); a
v0.1.54 phone or devtool that meets a version 2 file refuses it by version and rebuilds its own, never misreads it
(`SearchIndex.kt:253-254`, `PlaceSearch.kt:493-501`), and never reads `files/search/shards/`. So the change is safe.
Unsaid: bumping `VERSION` also invalidates every pack's index and the cache's, each rebuilt on first use after the
upgrade (T149: 55 s and 133 MB for the 3 degree pack) and again after a downgrade. Resolves it: the proposal lists
those rebuilds, or the reader accepts version 1 (an entry without a box is a point) so packs keep their files.

**14. Which tiles a partition is built from, and its key, are loose.** "Any want's tiles" includes tiles held only by
wants with `routing` off; "the cell's mask and version" is singular, yet two sources' cells can lie in one z11 tile;
an empty partition (water, ice) needs a file or a marker or it is rebuilt at every use. Resolves it: the mask is the
OR of the routing wants' masks; the key lists every (source, cell, mask, version) read; an empty partition writes a
file with no tile entry.

**15. The directory sweep can delete what it should keep.** "A cell the union releases loses its partition at the next
sweep" trusts the union. A wants file read incompletely, or an opaque want written by a newer build, makes the union
smaller than what is held. Resolves it: the sweep runs only on a complete union, skips when any want is opaque, and
the proposal says when it runs (after the first frame, on the routing worker, never at a start without a screen).

**16. Exit cost and four of the six triggers cannot fail.** "Exit cost: low" for B counts the directories and not
what T457 and T458 remove (the per-area states, sweeps and status fields, T405's path) or the join's rework; leaving B
is rebuilding A, a wave's phone lane. "Waits too long", "more than a few dead ends", "its startup budget" and "differs
from the one-pass route" carry no number or a number that fires on noise. Resolves it: exit cost stated as medium with
its parts; each trigger gets a figure and the task that reads it (for example: the first route across the state box
within the plan's wait; no more than 1 border node in 200 without a twin; the directory listing under a stated
milliseconds on the emulator).

**17. "Settings: none" against ADR 0025 principle 3.** Derived caches are to be "always bounded, with a cap, LRU and
one settings screen for the budgets". The partitions and shards are bounded only as a share of the held tiles.
Resolves it: one sentence saying so with the share (the graph about 0.3 to 0.6% of a pack by ADR 0049's figures, the
index about 7 to 24% of the tiles' bytes by T405's), which budget the new Storage row counts in, and `Storage.kt` in a
task's Owns line, as the proposal already asks.

**18. The component refusal is lost nearly everywhere, and a file name reaches the user.** Claim 3: with one-tile
files, two parts in one partition that both reach its edge are not refused either, so the fast answer survives only
for a part closed inside one z11 tile; everything else is a search to 600,000 settles that loads every partition in
reach. The proposal mentions only the two-partition case. `separate()`'s message would read "stays inside
330-721-graph.idx". Resolves it: the cost stated in full; a display name for a partition's `source.file` or the
message reworded in T457; the store-wide component table named as a task, not "later if measured".

**19. Small corrections.** T432's 2 of 678 is cited for borders between wants and is a one-build figure. "T456 (in
flight)" should read "not yet launched". Option A's line that a route "crosses only the wants whose files the selection
adds" omits that `LongRoutes` already tries one router over both ends' maps when they touch. The Greenwich "90 tiles"
and "122 tiles" are different tile sets from the 56 the box holds; say which.

## Recommendation

Adopt B after a revision, not as written. B is the only option that meets the owner's final form (overlap paid once,
pieces that follow the store, adjacent downloads that join), it agrees with ADR 0025 principle 5, and the measurement
run here supports its riskiest assumption in a better form than the proposal states it: sides built apart join through
the tolerant twin, all within 1 m in 807 crossings. The revision must close objections 1 and 2 before T457 launches
(the partition build's sampler and key; the join under partitions), should take the monotone build zoom of objection 4
to the owner with the z13 figures, cut or openly decide the build-along's third stage (5), and give search a resident
budget, a split with hysteresis and a merge that does not run the fuzzy pass per shard (6, 7, 8); T456's entry is
amended before it starts (10). With those, I would launch. Confidence that B is the right option: about 80%. Confidence
that B's graph half lands whole this wave: about 60%; that the search half does as specified: about 40%, and if the
wave must cut, search by shards (T458, T460) is the part to move below the cut line, keeping per-want indexes one more
wave, because nothing else on the board depends on it and its design has the most open figures. Residual risks even
after the revision: the densest z11 tile not fitting (T456's first number), mis-joins of close parallel lines at dense
borders, seams between partitions of different content versions, and route-time memory in a dense city on a phone
with a smaller heap than the emulator's.
