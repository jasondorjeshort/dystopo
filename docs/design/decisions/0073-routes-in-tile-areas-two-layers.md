# 0073. Routes in areas kept as tiles: full detail at the ends, a major-roads layer between

Date: 2026-12-01
Status: accepted; its data section's sentence that `AreaDetail` does not change is superseded by 0075

Record: proposal `../proposals/0073-routes-in-tile-areas-two-layers.md` and `../proposals/0073-critic-review.md`.
The measurement spike stays on branch `task/T412` (not merged).

## Context

Areas downloaded in direct mode (tiles from the public OpenMapTiles-schema source, no server) are how a map usually
reaches the phone, and nothing routes on them: search reads an area's tiles since T377, routes read packs only
(`RoutePlanner`, T149, T189; the idea of 2026-11-07). The owner, 2026-12-01, after v0.1.48-alpha: "Long routing
(across the country) still doesn't work. Even with limited roads from a low res map it feels like it should." Three
choices by multiple choice that day: "Both layers" (full detail near a route's ends plus a major-roads graph for the
middle), "With each area" (the coarse roads arrive as their own row with every area download), and "One tap" (areas
already on a phone get them by one tap, never silently).

Verified (the proposal's Measurements, the critic's reruns): the public tiles at z7 carry motorway, trunk and primary
and no `oneway` or `maxspeed` at z6 to z10; the contiguous US at z7 is 264 tiles (about 28 MB), a graph of 143,915
nodes and 5.64 MB, built in about 2.6 s on the desktop inside 192 MB of heap (fails at 160 MB); the T149 estimate
overstates it about 1.8x (325 MB). Generalisation breaks junctions at tile borders (healed by a 2-tile-unit snap) and
drops interchange ramps (healed by a 1 km ahead-only join); with both, every drive with a reference is within 3.8%
(Seattle to Yakima 227.2 km against 229.3). A joined Sea-Tac to Yakima route was legal (handovers of 3 m and 45 m, no
U-turn); from Paradise the end box held no primary road, which is why end discs grow. Prior art (OsmAnd HH routing,
Organic Maps' cross-mwm leaps, Valhalla's level 0 of motorway, trunk and primary) joins a top level to detailed ends at
directed transition points, and builds the top level exactly from the full graph; B departs on the last point because
direct mode has no full graph, hence its approximate labelling and its successor (4d).

The public source's terms (openfreemap.org/tos, read 2026-12-01): each download at most 3,000 tiles **and** 50 MB,
and "larger areas or long routes can be saved as several separate downloads, each started by the user". ADR 0060's
statement that the terms say nothing of splitting is out of date as of 2026-12-01 (noted here; ADR 0060 is not edited).

## Decision

**Layer B, major roads.** One phone-wide graph file, `roads-z7-graph.idx`, built by `RoutingGraphBuilder` in a coarse
mode from every held z7 tile (motorway, trunk, primary): snap and crossing tolerance 2 tile units, a 16-unit floor on
the crossing grid's cell, the nearest-edge index's cell scaled to the zoom, and an interchange heal joining a
dangling primary-or-larger end to a primary-or-larger line ahead of it (within 60 degrees) up to 1 km. Undirected;
times from class speeds. Fingerprinted by the tiles present and their source builds, read from ADR 0066's Holdings;
built after a download adds z7 tiles (ADR 0071's rules) and on demand at the first long route. B never mixes in z8.

**Its data, the roads rows.** Every area download also fetches, once, the z7 major-roads tiles of every country its
polygon touches (`CountryList`), as an Offline maps row of its own ("Roads for long routes", removable), shared by
all areas in that country; a country past 3,000 tiles or 50 MB is fetched as several downloads started by the area's
own. `AreaDetail`, an area's `minZoom` and `AreaDetail.of` do not change. Areas already on a phone: at the next start
Offline maps shows "Roads for long routes: Get (about 28 MB)" and the route card offers the same when a route leaves
the areas; nothing is fetched without that tap. Counted in the daily limit (ADR 0060).

**Layer A, full detail.** Per area from its deepest zoom through `TileSetSource` (`<area>-graph.idx`, rebuilt on the
area's fingerprint) where the heap estimate fits; otherwise an end disc at route time: R = 5 km, halved to a 1 km
floor while it does not fit, doubled up to 40 km while it reaches no primary-or-larger road; discs in an LRU of four
inside the routing cache budget. Where several cover an end: a pack's graph, then the area's A, then a disc.

**The join.** One search with a phase bit: A from the start; one A-to-B transition from an A node on a
primary-or-larger road onto the nearest point of a B edge within 150 m, in a B direction within 90 degrees of the A
heading; B; one B-to-A transition by the same rule; A to the end. The B edge entered is never travelled back and no B
edge is used twice; B edges are clipped by held A coverage. One A holding both ends routes alone, as today. Connectors
cost their length at 50 km/h. Last fallback when a disc grown to 40 km holds no B road: a straight connector, named.

**What the user sees** (built in alpha, the owner adjusts; ADR 0031): B's stretch drawn dashed and the card "Detailed
for the first 12 km and the last 8 km. In between, major roads from a coarse map: distance and time are approximate.";
the fallback's "The start is 11.7 km from the nearest major road on this map; that stretch is a straight line.";
offline with no roads row, "Long routes need the major roads between here and there. Get them in Offline maps."

**Navigation on B.** Each route step carries its layer, kept in saved trips (a format change, ADR 0033). On B the
off-route threshold is 150 m (50 m elsewhere), no turn is spoken at a B junction, only class changes are announced,
and a reroute re-plans the whole route. The card offers the corridor download (ADR 0025 principle 5, ADR 0028); once
held, the route re-plans on A and the dashes go.

**Refusals and their lifts.** B is judged by a coarse estimate (`48 MiB + 250 B x vertices, x1.2`, fitted in the first
task against a measured peak). Refused, B has its own state `roads_refused` in `GET /route/status` and the sentence
"Long routes need about <n> MB of memory the phone does not have free now. Close other apps and try again."; lifted by
the guard's retry, the card's "Try again", and in debug builds `POST /route/build?roads=1&force=1`; never
`GRAPH_TOO_LARGE`'s "download a smaller area". A disc below its floor: "This end is in a part of the map too dense to
route on this phone now; move the end or try again" (the same retry).

**Tasks, in order:** (1) the builder's coarse mode with unit tests and `devtool route --coarse`; (2) the roads rows and
the B file; (3) A per area and end discs; (4) the joined search, the card and navigation; (5) a sweep fitness line
surveying one z7 region per source build (classes present, interior dead ends, Seattle to Yakima) that fails on a
change. No user settings: each choice is bound by the data or the heap (ADR 0044).

Out of scope, with triggers: **4d**, an exact major-roads graph built from OSM by `tilebuild` and published per
continent as a release asset, replaces B when the project publishes graph builds on a schedule, or when B's fitness
line fails twice in a quarter. A continent at z8 as the roads row: if the public source lifts its per-download cap.

## Consequences

Long routes work from direct-mode areas with no server, on the engine the app has. Costs: about 28 MB per country on
the phone; a second graph file and its rebuilds; B's figures are approximate (undirected, no ramps, overpasses read as
junctions), so the card, the dashes and navigation must keep saying so; the saved-trip format gains a layer flag; B
rests on another party's generalisation, watched by the fitness line; the roads rows are a new download the user
sees in Offline maps. Rejected: z6 (misses I-82), z8 (over the cap for the US as one download; two generalisations at
area edges if mixed), z10 (too large), B per area (seams), online coarse reads per route (collection, not a download),
ends snapped straight onto B (wrong in town and in the backcountry), `DriveOverlay` with B as a level (needs A
everywhere). Superseded by 4d's ADR when its trigger fires.

Predictions (the trigger scan reads these):
- Prediction, check when task 1 merges: on an API 35 emulator the US z7 B builds under the coarse guard in under 30 s.
- Prediction, check when task 4 merges: a devtool tour of five end pairs (Sea-Tac, Yakima, Spokane, Portland, Paradise inside a Rainier area held whole) finds no B U-turn, uses a straight connector at no end, and every drive with a reference is within 5% of it. Outcome (T435, 2026-12-04): missed as written, then met under the amendment below. Four drives within 3%; Paradise to Yakima 66% long through the trigger "a drive more than 10% over its reference with no straight connector: revisit 2a", then 12.6% short with the map-edge transition (judged at 15%); no B U-turn, no straight connector.
- Prediction, check by 2027-03-01: the owner's own cross-country drive plans on the phone from the owner's areas and roads rows with no step beyond the one tap.

Amended 2026-12-02: task 3 (layer A per area and end discs) is built first, as T432, because it alone routes a trip inside one area, the owner's case that day (a full-detail state-sized direct area that would not route); tasks 1, 2, 4 and 5 follow as T433 to T436.

Amended 2026-12-03 (T433): the coarse estimate is `8 MiB + 250 B x vertices, x1.2`, fitted against the measured peaks (the US z7 B passed in 112 MiB on ART; the 48 MiB base gave 2.1 times that); the Refusals paragraph keeps the first figure as written. Task 4 is built as T435 (the join, in shared and devtool) and T448 (the phone); ADR 0075's Roads level as T449.

Amended 2026-12-03 (T436): the fitness line is the sweep part `roads-fitness` (`tools/roads-fitness.py`, `devtool roads-survey`, the baseline `tools/roads-b-baseline.json`; bands in `docs/reference/release-realism.md`). The source build is the planet build id in the TileJSON's tile URL. "Fails" in 4d's trigger means the verdict `new build: re-baseline` (`counts4d: true` in the part's report and in `summary.json`), counted once per build: a figure outside its band under a new build; a `regression` on the baseline's own build is our code or the cache, not the source, and does not count.

Amended 2026-12-04 (T435, the 2a trigger): **map-edge transition.** Where a road of secondary class or larger leaves a detailed map's held tiles (its node on the tiles' outer boundary with the road continuing outward; a dead end inside the map never qualifies), the join may cross to the nearest point of B outside the end maps within 5 km by an edge connector, B's direction within 90 degrees of the road's heading there, costed at its length at 50 km/h; the same from B onto such a road at the destination map's edge. Edge connectors are their own approximate layer (`edge`), recorded with their length on the handover, not the named straight fallback; the 150 m primary-or-larger transition is unchanged. On the tour this moved Paradise to Yakima from 66% long by the west entrance to the reference's SR 123 and US 12 route, 12.6% short: the 4.3 km connector stood in for about 21 km of mountain road. The tour judges a drive with an approximate connector within 15%, others within 5%; no detour factor is added to a connector's cost.

Amended 2026-12-05 (T459; proposal `../proposals/0081-the-partition-is-the-cell.md` and its critic review, adopted by the coordinator after the critic): **layer A is per partition, not per area.** The graph is one piece per held z11 tile shared by every want (ADR 0079 item 6 as amended). An end's map is the partitions its disc reaches (the 5 to 40 km disc rule unchanged). A drive longer than `DIRECT_JOIN_KM` (100 km to start, set from T456's settle counts) goes straight to the join over B; a shorter one searches the local partitions first and joins on `SEARCH_LIMIT`, `NOT_CONNECTED`, an unbuilt partition (a hole) or a 128 MB budget of loaded pieces; other modes stay local within `MAX_SETTLED`. A hole mid-route is crossed on B for a drive and named for other modes. ADR 0049 C's refusal sentence drops "a smaller area". Built as T457.

Amended 2026-12-05 (T465, the coordinator's): an end on no detailed map joins B by the straight connector, named on the card, as the disc's last fallback does. Built in shared `JoinedRouter` for a drive whose end no map covers at all (B held; within the connector's 40 km; an end inside a map with no road near it stays off the network); the card says "No map is downloaded at the end; the 1.4 mi from it to the nearest major road is a straight line." Measured on the T465 emulator runs (API 35, the US roads row from the public source, a Grand Canyon area forced onto end discs by the guard's test cap): Grand Canyon Village to a point near I-80 at Bonneville on no map, 1,017.1 km, the end's connector 2,241.7 m to the motorway; for comparison the same runs' area fallbacks (a map with no primary road near B) were 9,295.9 m into the Rainier area from the Grand Canyon disc, and 9,283.6 m and 17,799.0 m between the Rainier and Furnace Creek areas.

Amended 2026-12-27 (T613): **the straight line where the end's map has transitions that do not lead to the end, and ground that only lies between.** Since T578b areas in z11 blocks that touch are one map, so the transitions of another area kept the fallback from an end no major road reaches (seen in the sweep: US 12 to Paradise with a third area beside them, planned by v0.1.60, was refused). Now, after a search that found nothing, a walk goes back from the end over the roads a car may take to it, against the one-ways; the straight line is allowed when it meets no transition and no piece still to be built. It is bounded by the search's own limit of settled junctions and asks for its memory; at the bound, or with no memory, the answer stays the failure, which says so (`endRoads`: `island`, `exit`, `missing`, `limit`, `memory`). The start needs no walk: its transitions are counted as the search comes to them. The same change of maps closed B wherever a third area in the blocks between holds ground: a drive that finds nothing is searched once more with B clipped only by the ground that hangs together with each end. A drive that was found before is not changed by either.
