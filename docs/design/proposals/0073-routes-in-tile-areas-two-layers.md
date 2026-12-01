# 0073. Routes in areas kept as tiles: a full-detail layer at the ends, a major-roads layer between

Date: 2026-12-01
Status: draft (T412; written with a measurement spike, before the critic)

## Question

Areas downloaded in direct mode (tiles from the public OpenMapTiles-schema source, no server) are now the usual way a
map reaches the phone, and nothing routes on them: search reads an area's tiles since T377, routes still read packs only
(`RoutePlanner`, T149, T189). The owner, 2026-12-01: "Long routing (across the country) still doesn't work. Even with
limited roads from a low res map it feels like it should", and by multiple choice "Both layers": **A**, the bounded
pass chosen on 2026-11-29 (a full-detail graph built on the phone from an area's own z13/z14 tiles wherever the heap
estimate fits), used near a route's ends; **B**, a major-roads graph built from coarse zooms, small enough for a phone
at continental scale, for a long route's middle. This proposal settles which zooms and classes make B (measured), how A
and B join, where both are built and kept, what happens with no area under the way, and what the route card says. In
ten years it should read as the phone's own two-level hierarchy (the shape every offline router has), fed by whatever
vector tiles the phone holds, with the server's shipped graphs (ADR 0049) and remote router (T77) as faster paths.

## Constraints that matter here

- Platforms: JVM and Android now, iOS later (`commonMain` pure Kotlin); permissive licences only; offline first; every
  feature agent-drivable (devtool command, debug route); agents write all code; the design goals (ADR 0025).
- One router: `TileRouter`, `RoutingGraphBuilder` and the graph file stay the only engine (PLANNING › Routing); B is
  built by the same builder, not a second one.
- The phone's heap: the one-pass builder's guard is `48 MiB + 300 B x vertices, x1.5` (T149); about 1.2 M vertices is
  the practical limit; the search budget on the phone is 600,000 settled nodes.
- The public source's terms (ADR 0060's owner paragraph, `DirectSources.kt` T355): automated collection only as offline
  downloads, each at most 3,000 tiles or 50 MB, 4 parallel requests, the app's User-Agent, kept; a read that keeps
  nothing is collection and is not built (T403's rule for peaks).
- Areas hold z8 and deeper only (`AreaDetail.MIN_ZOOM = 8`; Full and Medium to z14, Less to z13).
- What humans see (the card's sentences, a new download row) is built in alpha and shown in the report (ADR 0031); a new
  data flow is flagged to the owner, not guessed (`CLAUDE.md`, Decisions).

## Prior art

Technical variant (ADR 0044), researched 2026-12-01:

| Router | Long-distance structure | Ends | Source |
|---|---|---|---|
| OsmAnd (HH routing, 2023+) | Two levels over "area clusters": border points found by a min-cut on passability only, precomputed shortcuts between them; planet car data about 800 MB, about 0.5% of map size per profile; CH rejected (regional maps, frequent updates, profile parameters) | Dijkstra on the detailed map from the start to every border point of its cluster (and into the finish), Dijkstra on the border-point graph between, each shortcut refined by A* inside its cluster; full A* as a fallback when too many shortcuts must be recomputed | [docs.osmand.net/blog/fast-routing](https://docs.osmand.net/blog/fast-routing) |
| Organic Maps | Per map file a cross-mwm section of transition points with precomputed weights; `LeapsOnly` mode searches only those "leaps", then picks candidates per highway category and refines the joints in each file | Start and finish searched in their own files' detail | `libs/routing/index_router.cpp` (`CalculateSubrouteLeapsOnlyMode`, `kLeapsStageContribution`), `cross_mwm_connector.hpp`, github.com/organicmaps/organicmaps |
| Valhalla | Three tile levels: 0 = motorway, trunk, primary in 4 degree tiles; 1 = secondary, tertiary in 1 degree; 2 = local in 0.25 degree; transitions between levels; motorways stored on level 0 only since 2.0 | Local level expanded only near origin and destination (hierarchy limits) | [valhalla.github.io/valhalla/concepts/tiles](https://valhalla.github.io/valhalla/concepts/tiles/), [mapzen.com/blog/valhalla-2.0](https://mapzen.com/blog/valhalla-2.0) |
| OSRM, GraphHopper | Contraction hierarchies or multi-level Dijkstra (customizable route planning, Delling et al.) over one whole prebuilt graph; GraphHopper's Washington import was 2 GB of heap (T77's measurement) | Exact, the same graph throughout | PLANNING › Routing, T77 |
| This project (T77, T89) | `DriveOverlay`: z11 cells' border shortcuts (level 1) and z8 cells (level 2) over one pack's graph tiles | Tiles within 5 km of each end in full | `routing/DriveOverlay.kt` |

The common practice is a hierarchy whose top level holds motorway, trunk and primary (Valhalla's level 0 is exactly
B's class set) and whose ends are searched in full detail; all of them **precompute** the top level from the full
graph so it is exact. None builds the top level from cartographic generalisation as B does; that is the departure,
forced by direct mode having no full graph anywhere on the phone, and the reason B's figures are labelled approximate.
OpenMapTiles documents no zoom ranges per class, only that "at lower zoom levels, major highways from Natural Earth are
used" ([openmaptiles.org/schema](https://openmaptiles.org/schema/)); the classes per zoom below are measured.

## Measurements (the spike)

`devtool spike-coarse-graph` (T412 measurement spike, `devtool/.../CoarseGraphSpikeCommand.kt`; not for merge as is):
fetches the public source's tiles over a box at given zooms (sequential, the devtool's User-Agent, cached in
`cache/openfreemap/<build>/`; at most about 940 tiles fetched over the whole spike, no run over 400), writes one PMTiles per zoom,
builds with today's `RoutingGraphBuilder`, and reports components, dead ends, bytes, heap, drives and a PNG. Build
20261122_124456_pt. Two builder changes were needed (both marked in the spike): a floor of 16 units on the crossing
grid's cell (at z6 the 60 m cell is a fraction of a tile unit; the first run ran out of a 2 GB heap in
`addCrossings`), and `snapUnits`, the snap and crossing tolerance in tile units of the read zoom instead of 1 m.

What the coarse tiles carry (`transportation` layer, every feature counted): z6 motorway and trunk; z7 adds primary;
z8 the same plus `expressway`; z9 and z10 add secondary and `ramp`. **No `oneway` at any of z6 to z10**, no `maxspeed`,
`brunnel` on under 1% of features at z6 to z9; `ferry` present (not routable in `WayClass`). One tile unit is about
104 m at 47 N on z6, 52 m on z7, 26 m on z8, 6.5 m on z10.

| Box, zoom (tiles) | Snap | Nodes | Edges | Largest component, km share (count) | Graph bytes (tiled file) | Build |
|---|---|---|---|---|---|---|
| West, z6 (20) | 1 m | 7,619 | 11,130 | 0.951 (81) | 322 KB (575 KB) | 0.5 s |
| West, z6 | 2 units | 7,532 | 9,463 | 0.988 (24) | 272 KB (506 KB) | 0.4 s |
| West, z7 (48) | 1 m | 15,157 | 22,436 | 0.963 (166) | 659 KB (1.0 MB) | 0.6 s |
| West, z7 | 2 units | 13,676 | 18,642 | 0.983 (35) | 557 KB (885 KB) | 0.2 s |
| West, z8 (165) | 1 m | 18,639 | 27,483 | 0.85 (252); motorway+trunk 0.32 | 837 KB (1.17 MB) | 0.7 s |
| West, z8 | 2 units | 17,810 | 24,763 | 0.988 (54) | 739 KB (1.06 MB) | 0.3 s |
| Washington, z9 (108) | 1 m / 2 units | 45,684 / 34,586 | 59,353 / 49,354 | 0.867 / 0.95 | 1.37 / 1.14 MB | 1.0 / 0.4 s |
| Washington, z10 (368) | 1 m / 2 units | 38,930 / 33,681 | 49,639 / 47,595 | 0.789 / 0.958 | 1.26 / 1.19 MB | 1.1 / 0.4 s |
| Contiguous US, z6 (84) | 1 m / 2 units | 57,653 / 52,537 | 85,118 / 67,978 | 0.967 / 0.985 | 2.35 / 1.88 MB | 1.4 / 2.1 s |
| Contiguous US, z7 (264) | 1 m | 166,727 | 254,581 | 0.982 (1,224) | 6.94 MB (9.45 MB) | 3.2 s |
| Contiguous US, z7 | 2 units | 142,390 | 200,983 | 0.996 (193) | 5.56 MB (7.9 MB) | 2.6 s |

Boxes: West -125,39.3,-104.3,49.2 (Seattle to Denver); Washington -124.8,45.5,-116.9,49.0; contiguous US
-124.9,24.6,-66.9,49.2. Desktop JVM. The US z7 archive is 28.4 MB (23.0 MB fetched for its 216 new tiles); its graph
holds 13 MB in memory. **Heap:** the US z7 build at 2 units succeeds in `-Xmx192m` and fails in 128m, against the
guard's estimate of 325 MB (591,291 input vertices; the per-vertex constant is fitted on z14 graphs). The route that
followed ran out of 384 MB in `SegmentGrid` (the nearest-edge index: a fixed metre cell, and z7 segments span
kilometres), which is also why the first US route took 12 to 15 s on a 3 GB heap and later ones 0.5 s.

**Connectivity.** At 1 m the coarse graphs break where generalisation moved a junction: dead ends with a node of
another component within 50 m number 497 on west z8 (209 of them on a tile border, where the two tiles simplified the
same road differently) and 194 on US z7 (179 at a border). At 2 units both counts are 0, and the largest component
holds 98.3 to 99.6% of the km at z7 and z8. What stays apart is real: ferry-only islands (Vancouver Island, the San
Juans), roads under construction, roads leaving the box. Four units at z7 and z8 fuses dual carriageways (motorway km
drops 18 to 28%) without improving the largest share; 2 units is the measured choice.

Sample drives (drive mode, `TileRouter` on the whole graph, ends snapped up to 25 km; references: the GraphHopper
figures in PLANNING › T77, otherwise approximate published road distances, see Claims):

| Drive | Reference | z6 | z7 | z8 | z10 | 1 m, z8 |
|---|---|---|---|---|---|---|
| Seattle to Spokane | about 449 km (I-90) | 444.9 | 445.9 | 446.9 | 449.3 | 510.3 |
| Seattle to Yakima | 229.3 km (GraphHopper) | 373.9 | 250.7 | 254.3 | 228.6 | 375.8 |
| Bellingham to Walla Walla | 548.0 km (GraphHopper) | 668.2 | 544.1 | 561.3 | 568.5 | 680.9 |
| Seattle to Portland | about 280 km | 281.4 | 278.6 | 278.8 | 279.1 | 278.9 |
| Seattle to Boise | about 805 km | 952.9 | 783.8 | 816.7 | n/a | 967.4 |
| Seattle to Denver | about 2,120 to 2,200 km | 2,209 | 2,196 | 2,199 | n/a | 2,799 |
| Los Angeles to New York (US box) | about 4,490 km (I-40) | 4,448 | 4,450 | n/a | n/a | z7 1 m: 4,570 |
| Seattle to New York (US box) | about 4,590 km (I-90) | 4,568 | 4,575 | n/a | n/a | z7 1 m: 4,860 |
| Chicago to Denver (US box) | about 1,614 km (I-80, I-76) | 1,611 | 1,609 | n/a | n/a | z7 1 m: 1,608 |

US z7 searches settled 25,000 to 215,000 nodes in 0.1 to 0.8 s on the desktop (inside the phone's 600,000 budget).
**The pictures** (`out/t412/west-z8-s0.0.png` against `-s2.0.png`, `us-z7-s2.0.png`, viewed): at 1 m Montana's and
southern Idaho's networks draw red (cut off from the main component) and the Seattle to Denver line wanders through
central Oregon; at 2 units the whole west draws grey but for the ferry islands; on the US z7 picture the five long
drives follow the interstates one would name (I-90, I-80, I-40, I-75) with a few red specks (construction, islands).

Layer A, re-read from T377 (merge 47f65111): the greenwich area's 90 z14 tiles (93 square km of city) hold about
432,000 routable vertices, a build peak of 172 MB fitted and 258 MB with the margin. So A fits a town or a backcountry
area whole, a city district at most; a city or a region is past it.

## Options

### Question 1: which zoom and classes make B

**1a. z6 (motorway, trunk).** Smallest (US 1.9 MB, 84 tiles), but it misses links a long drive needs: Seattle to Yakima
373.9 km against 229.3 (the motorway between Ellensburg and Yakima is drawn only from z7), Bellingham to Walla Walla
+22%. No area holds z6. Exit cost: none (a zoom number). Moving parts: a z6 download.

**1b. z7 (motorway, trunk, primary).** US 5.6 MB, 264 tiles, about 28 MB of tiles, a build inside 192 MB. Drives within
1 to 4% of the references (Yakima +9%: no secondary). One download of a country's z7 fits the public source's cap
(3,000 tiles, 50 MB) for the contiguous US. No area holds z7 today: an area's download would add its own z7 tiles (a
few dozen) and a country-sized B is its own download. Valhalla's level 0 is this class set. Exit cost: none. Moving
parts: z7 in area downloads, a "roads for long routes" download, one B file.

**1c. z8 (the same classes, finer).** Every area already holds z8, so no new download where areas are; geometry twice
as fine. But B then exists only under the user's areas, so "across the country" works only for a user who downloaded
the country; and the US at z8 is about 1,100 tiles and, from the west box's density, roughly 270,000 edges, 8 MB and
over the cap's 50 MB as one download (estimated, not measured). Exit cost: none. Moving parts: one B file.

**1d. z10 (adds secondary).** Washington alone is 368 tiles; the US would be about 16 times z8's tile count, past the
cap and the phone; the drives are no better than z7 where A covers the ends. Rejected for B; it is A's job.

User setting (ADR 0044): none. Which zoom feeds B is an engineering constant; users do not split on it.

### Question 2: how A and B join

**2a. One search over A, B and connectors, B masked under A (recommended).** At route time the search sees A's pieces
around each end (an area's A graph, or an end disc, Question 3), B, and **connector edges**: from each A node on a road
of primary or larger to every B node within 2 B units (about 100 m on z7), costed by their straight length at the
road's speed. B edges whose both ends lie inside a held A coverage are dropped from the view, so the route is detailed
wherever A exists and B fills only the gap (Valhalla's hierarchy limits; OsmAnd's detailed ends). A route whose ends
share one connected A takes A alone, as today. Implemented as a `GraphPieces` view (`TileRouter`'s `View` already
merges pieces and the overlay) with one more piece kind; A* stays admissible (connectors cost at least their length).
Risk: a coarse B geometry can turn where no ramp exists (no `brunnel` at coarse zooms, so overpasses become junctions);
the error lands in the approximate stretch. Exit cost: the view and the connector rule (one file). Moving parts: none
outside the router.

**2b. B first, then A along the corridor.** Snap both ends to B, route on B, then re-route in A wherever an area
covers the corridor. Two searches and a corridor cut; a B choice that A would have avoided (a better local road near
an end) is never revisited. Exit cost: low. Moving parts: a corridor builder.

**2c. Ends straight onto B, no A.** Snap each end to the nearest B node; a straight connector from the end. Simplest
and what the card can show today; the first and last kilometres are wrong in town (B holds no residential street).
Exit cost: none. Moving parts: none. Kept as the fallback where no A exists at an end.

**2d. A hierarchy like `DriveOverlay`: B as a level over A's cells.** Exact shortcuts need A everywhere, which is
exactly what direct mode lacks; it only helps where A covers the whole way (one large area), and there the existing
overlay already works once A exists. Rejected for B; noted as the step after (ADR 0049's step C) if areas grow.

The route card, wherever B carried part of the way (the words are the owner's to adjust, ADR 0031): "Detailed for the
first 12 km and the last 8 km. In between, major roads from a coarse map: distance and time are approximate." The
polyline draws B's stretch dashed. Times on B use the class speeds (no `maxspeed` at coarse zooms). Not a setting
(one behaviour; the user cannot choose a precision the data lacks).

### Question 3: where the graphs are built and kept

**3a. B: one phone-wide file, rebuilt when the held z7 set changes (recommended).** `roads-z7-graph.idx` beside the
areas, built from every held z7 tile (the areas' and the long-routes download's) through a `TileListSource` whose
fingerprint is the tiles present, as search's index (T377); built in the background after a download that adds z7
tiles (ADR 0071: on screen or under the download's notified job), and on demand at the first long route if missing.
One file, so B never needs joining across areas. Measured: US z7 in 2.6 s on the desktop, under 192 MB of heap.

**3b. B per area.** Each area its own B; two areas' Bs meet on shared z7 borders, which the 2-unit snap does inside one
build but `GraphPiece.twin` (2 m) does not across files. More files, a border join to write; no gain.

**A, either way: per area when its estimate fits, else end discs (recommended).** The bounded pass the owner chose:
`RoutingGraphBuilder` over the area's deepest zoom (z14, or z13 for Less detail) through `TileSetSource` when
`estimatePeakBytes` fits the free heap, kept as `<area>-graph.idx` and rebuilt on the area's fingerprint. An area too
large is not refused: at route time A is built for an **end disc**, the area's tiles within R of each end (R starts at
5 km and halves until the estimate fits; a dense city centre fits about 3 km), cached by its tile set's fingerprint.
The row says "Routes: detailed near your route's ends" instead of "too large". The alternative, refusing large areas
(the bounded pass alone), leaves the owner's two large areas without detail anywhere; ADR 0049's partitions (step C)
remain the way to make a whole large area detailed.

User setting: none (heap-bound, not a preference).

### Question 4: no downloaded area under the way

**4a. B from a "roads for long routes" offline download (recommended).** A country's (or a drawn box's) z7 tiles as
one offline download inside the source's terms (US: 264 tiles, about 28 MB, under 3,000 tiles and 50 MB; 4 parallel
requests; the app's User-Agent; counted in the daily limit; kept, and rendering the overview at z7 too), offered on
the route card when a long route finds no B under its middle: "Long routes need the major roads in between. Download
them (28 MB)". Never fetched silently per route (that would be collection, ADR 0060). With a server set, the remote
router (T77) is asked first as today. **This is a new data flow: flagged for the owner** (offer on the card, or also
in Offline maps by country, or bundled with every area's z7).

**4b. Online coarse tiles per route, not kept.** Rejected by the terms' rule above.

**4c. Say why only.** "This route needs an offline map between X and Y." Honest, and leaves the owner's request
unmet; kept as the sentence when offline with no B.

## Recommendation

**1b + 2a + 3a + 4a.** B is a z7 motorway, trunk and primary graph built by today's builder with a 2-unit snap and two
coarse-zoom fixes (the crossing cell floor, a scaled `SegmentGrid`), one phone-wide file from every held z7 tile;
A is each area's own full-detail graph where the heap allows, else end discs; one search runs over A, connectors and
B with B masked under A; the card names the approximate stretch; a z7 "roads for long routes" download covers the
middle where no area lies. It meets the owner's ask with measured figures (US-wide B in 5.6 MB, cross-country drives
within 1 to 4%), uses one router and one builder, and keeps to the public source's terms. First step: one task that
adds the builder's coarse mode (`snapUnits`, the cell floor, the grid cell) with unit tests and a `devtool route
--coarse` over held z7 tiles, then the phone's B file and the joined search; A's bounded pass and the end discs as the
second task; the download row and card sentences as the third, after the owner's answer on 4a.

## What would change this recommendation

- The public source agrees to lift its per-download cap (ADR 0060's request): 1c (z8, already in areas) becomes as
  good as 1b for a country and saves the extra download.
- A phone build of US z7 over 192 MB or over 30 s (claim 3): B per country instead of one file.
- A route test where 2-unit snapping makes a false junction that changes a drive by more than 10%: 1 unit plus a
  border-only heal.
- The server's shipped graphs (ADR 0049 B) reach direct mode (a catalog for direct users): A from shipped graphs.

## Claims to verify

1. OpenFreeMap's z6 to z10 carry no `oneway` and the classes listed: run the spike's `survey` (`out/t412/*.json`).
2. The reference distances (about 449, 280, 805, 2,120 to 2,200, 4,490, 4,590, 1,614 km): any public route planner;
   229.3 and 548.0 km are PLANNING › T77's GraphHopper figures.
3. US z7 builds within 192 MB on the desktop (`JAVA_OPTS=-Xmx192m devtool spike-coarse-graph --zooms 7 --box=-124.9,
   24.6,-66.9,49.2 --snap-units 2 --routes ""`); not yet measured on a phone.
4. The `SegmentGrid` and `addCrossings` cells are fixed in metres (`RoutingGraph.kt` `CELL_M`, `RoutingGraphBuilder`
   `CROSSING_CELL_M`) and blow up on coarse segments.
5. The public source's terms as quoted (https://openfreemap.org/tos/, ADR 0060).
6. OsmAnd's, Organic Maps' and Valhalla's structures as cited (the links above).
7. Areas hold z8 and deeper only (`AreaDetail.MIN_ZOOM`).

## Critic's objections and responses

(none yet)
