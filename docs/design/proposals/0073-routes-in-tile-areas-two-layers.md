# 0073. Routes in areas kept as tiles: a full-detail layer at the ends, a major-roads layer between

Date: 2026-12-01
Status: draft, revised on the critic's 14 objections (`0073-critic-review.md`); the owner's answer on the new data
flow (2026-12-01) is in 4a

## Question

Areas downloaded in direct mode (tiles from the public OpenMapTiles-schema source, no server) are the usual way a map
reaches the phone, and nothing routes on them: search reads an area's tiles since T377, routes read packs only
(`RoutePlanner`, T149, T189). The owner, 2026-12-01: "Long routing (across the country) still doesn't work. Even with
limited roads from a low res map it feels like it should", and by multiple choice "Both layers": **A**, the bounded
pass chosen on 2026-11-29 (a full-detail graph built on the phone from an area's own z13/z14 tiles where the heap
allows), near a route's ends; **B**, a major-roads graph from coarse zooms, small enough for a phone at continental
scale, for the middle. This settles B's zooms and classes (measured), how A and B join, where both are built and kept,
what happens with no area under the way, what the card and navigation do on B, and how B is refused. In ten years it
should read as the phone's own two-level hierarchy, with an exact published top level (4d) replacing B when it exists.

## Constraints that matter here

- Platforms: JVM and Android now, iOS later (`commonMain` pure Kotlin); permissive licences only; offline first; every
  feature agent-drivable; agents write all code; the design goals (ADR 0025).
- One engine: `TileRouter`, `RoutingGraphBuilder` and the graph file; B is built by the same builder in a coarse mode.
- The phone's heap: the one-pass guard is `48 MiB + 300 B x vertices, x1.5` (T149), fitted on z14 graphs; the search
  budget on the phone is 600,000 settled nodes.
- The public source's terms (https://openfreemap.org/tos/, read by the critic 2026-12-01): automated collection only as
  offline downloads, each **at most 3,000 tiles and at most 50 MB** (both), at most 4 parallel requests, a unique
  User-Agent; and now "larger areas or long routes can be saved as several separate downloads, each started by the
  user". ADR 0060's line that the terms "say nothing of splitting" is out of date (to be noted there by the ADR).
  A read that keeps nothing is collection and is not built (T403's rule).
- Areas hold z8 and deeper (`AreaDetail.MIN_ZOOM = 8`; Full and Medium to z14, Less to z13).
- What humans see is built in alpha and shown in the report (ADR 0031); a new data flow is the owner's (answered, 4a).

## Prior art

Technical variant (ADR 0044), 2026-12-01; the critic re-checked each row.

| Router | Long-distance structure | Ends | Source |
|---|---|---|---|
| OsmAnd (HH routing) | Two levels over area clusters: border points by a min-cut on passability, precomputed shortcuts; planet car data about 800 MB, about 0.5% per profile; CH rejected (regional maps, updates, profile parameters) | Dijkstra on the detailed map to every border point of the end clusters; each shortcut refined by A* in its cluster; full A* beyond about 50 recomputations | [docs.osmand.net/blog/fast-routing](https://docs.osmand.net/blog/fast-routing) |
| Organic Maps | Per map file a cross-mwm section of transition points with precomputed weights; `LeapsOnly` searches the leaps, then refines the joints per file | Detail in the end files | `libs/routing/index_router.cpp` (`CalculateSubrouteLeapsOnlyMode`), github.com/organicmaps/organicmaps |
| Valhalla | Level 0 motorway, trunk, primary in 4 degree tiles; level 1 secondary, tertiary in 1 degree; level 2 local in 0.25 degree | Local level only near origin and destination | [valhalla.github.io/valhalla/concepts/tiles](https://valhalla.github.io/valhalla/concepts/tiles/), [mapzen.com/blog/valhalla-2.0](https://mapzen.com/blog/valhalla-2.0) |
| OSRM, GraphHopper | CH or multi-level Dijkstra over one prebuilt graph (GraphHopper's Washington import: 2 GB of heap, T77) | Exact | PLANNING › Routing, T77 |
| This project | `DriveOverlay`: z11 and z8 cells' border shortcuts over one pack's graph tiles | Tiles within 5 km of each end in full | `routing/DriveOverlay.kt` |

Common practice: a top level of motorway, trunk and primary (Valhalla's level 0 is B's class set), ends in full
detail, levels joined at **explicit directed transition points**, and the top level **precomputed exactly** from the
full graph. B departs on the last point (it is built from cartographic generalisation, because direct mode has no
full graph on the phone); hence its figures are labelled approximate, its health is checked by a fitness line, and 4d
is its named successor. OpenMapTiles documents no zoom range per class ([openmaptiles.org/schema](https://openmaptiles.org/schema/)).

## Measurements

Spike, not for merge: `devtool spike-coarse-graph` and `devtool spike-ab` (`devtool/.../CoarseGraphSpikeCommand.kt`,
`AbJoinSpikeCommand.kt`) and three marked builder switches (`snapUnits`; `healM`; a 16-unit floor on the crossing
grid's cell, without which a z6 build ran out of a 2 GB heap in `addCrossings`). Public source build
20261122_124456_pt, sequential requests, the devtool's User-Agent; at most about 940 tiles in round 1 and 16 in round 2.

What the coarse tiles carry (every `transportation` feature counted): z6 motorway, trunk; z7 adds primary; z8 the
same plus `expressway` and `rail`; z9 and z10 add secondary, `ramp`, `layer`, `toll`, `access`. **No `oneway` and no
`maxspeed` at any of z6 to z10.** `brunnel` on 0.6% of z6, 1.8% of US z7, 1.2% of z8, 1.9% of z9, 11% of z10
features. One tile unit is about 104 m at 47 N on z6, 52 m on z7, 26 m on z8.

| Box, zoom (tiles) | Snap | Nodes | Edges | Largest component, km share (count) | Graph bytes (tiled) | Build |
|---|---|---|---|---|---|---|
| West, z6 (20) | 1 m / 2u | 7,619 / 7,532 | 11,130 / 9,463 | 0.951 (81) / 0.988 (24) | 322 / 272 KB | 0.5 / 0.4 s |
| West, z7 (48) | 1 m / 2u | 15,157 / 13,676 | 22,436 / 18,642 | 0.963 (166) / 0.983 (35) | 659 / 557 KB | 0.6 / 0.2 s |
| West, z8 (165) | 1 m / 2u | 18,639 / 17,810 | 27,483 / 24,763 | 0.85 (252) / 0.988 (54) | 837 / 739 KB | 0.7 / 0.3 s |
| Washington, z10 (368) | 1 m / 2u | 38,930 / 33,681 | 49,639 / 47,595 | 0.789 / 0.958 | 1.26 / 1.19 MB | 1.1 / 0.4 s |
| US, z6 (84) | 1 m / 2u | 57,653 / 52,537 | 85,118 / 67,978 | 0.967 / 0.985 | 2.35 / 1.88 MB | 1.4 / 2.1 s |
| US, z7 (264) | 1 m / 2u | 166,727 / 142,390 | 254,581 / 200,983 | 0.982 (1,224) / 0.996 (193) | 6.94 / 5.56 MB (7.9) | 3.2 / 2.6 s |
| US, z7, 2u + heal 1 km | | 143,915 | 205,804 | 0.996 (63) | 5.64 MB | 2.6 s |

West -125,39.3,-104.3,49.2; Washington -124.8,45.5,-116.9,49.0; US the contiguous states. **Heap:** US z7 at 2u
builds in `-Xmx192m` and fails in 160m and 128m (critic's rerun), against the guard's 325 MB: the z14-fitted estimate
overstates a coarse build by about 1.8x. At 1 m, generalisation breaks junctions (497 dead ends on west z8 with another
component within 50 m, 209 at tile borders, where two tiles simplified one road differently); at 2u those are 0.

**Interchange heal (round 2, the critic's objection 1).** Coarse zooms drop ramps, so a motorway that meets another
only through ramps stops hundreds of metres short (I-82's north end, 593 to 891 m from I-90). The heal joins a dangling
end of a primary-or-larger line to the nearest point ahead of it (within 60 degrees of its heading) on another
primary-or-larger line within 1 km. US z7, 2u: 3,235 ends joined; interior dead ends (any class, measured to **any**
other line) 7,352 -> 4,130, of which within 100 m of a line 3,413 -> 1,647; 2 km instead of 1 km joins 834 more and
changes no drive below.

Drives (km; US z7 graph; ends snapped up to 25 km; references: PLANNING › T77's GraphHopper figures, otherwise
approximate published road distances, claim 2):

| Drive | Reference | 2u | 2u + heal | Change |
|---|---|---|---|---|
| Seattle to Spokane | about 449 | 445.9 | 445.9 | 0 |
| Seattle to Yakima (I-90 to I-82) | 229.3 | 250.7 | 227.2 | -9.4% |
| Bellingham to Walla Walla | 548.0 | 544.0 | 564.7 | +3.8% |
| Seattle to Portland | about 280 | 278.6 | 278.6 | 0 |
| Seattle to Boise | about 805 | 783.8 | 797.7 | +1.8% |
| Portland to Salt Lake City (I-84) | about 1,230 | 1,321.6 | 1,227.7 | -7.1% |
| Seattle to Denver | about 2,120 | 2,195.7 | 2,095.8 | -4.5% |
| Chicago to Denver | about 1,614 | 1,609.4 | 1,609.4 | 0 |
| Dallas to Atlanta (I-20) | about 1,255 | 1,256.8 | 1,256.8 | 0 |
| Los Angeles to New York | about 4,490 | 4,449.5 | 4,449.5 | 0 |
| Seattle to New York | about 4,590 | 4,575.1 | 4,571.3 | -0.1% |
| Tacoma to Ellensburg; Yakima to Boise | (none fetched) | 192.6; 571.7 | 192.6; 571.7 | 0 |

No drive changes by more than 10%; the three that shorten move to their references, so no false junction shows. With
the heal every referenced drive is within 3.8% (the earlier "within 1 to 4%" missed Yakima's +9% and Portland's +7%,
whose cause was the interchange gap, not the class set). Searches settled up to 215,000 nodes in under 0.8 s on the
desktop. Pictures (viewed): `out/t412/west-z8-s0.0.png` against `-s2.0.png` (Montana and southern Idaho cut off at 1 m,
joined at 2u) and `us-z7-s2.0.png` (the drives follow I-90, I-80, I-40, I-75; red specks are ferries and construction).

**A plus B, one drive each way of joining (round 2, objection 2).** `spike-ab` builds A from the z14 tiles of a box
round each end, B as above, and joins them by directed, edge-projected transitions (Option 2a as revised):

| Drive | A boxes (z14 tiles, nodes) | Exits tried | Handover out | Handover in | Legs, km (A, B, A) | Total | U-turn |
|---|---|---|---|---|---|---|---|
| Sea-Tac airport to Yakima | 20, 20,790; 16, 8,655 | 1,194 primary-or-larger A nodes; 555 with no B within 150 m; 636 directions refused by heading | 3 m, A motorway to B motorway, 41 degrees | 45 m, A motorway to B primary, 4 degrees | 5.9, 226.9, 4.1 | 236.8 km, 2.3 h | none (B edge entered never travelled back; no B edge twice) |
| Paradise (Rainier) to Yakima | 8, 274; 16, 8,655 | 0: no primary road in the 4 by 3 km box | the fallback: a straight 11.7 km from the box edge to a B primary toward Ashford | 0 m, motorway, 13 degrees | 7.6, 214.5, 3.7 | 237.5 km, 3.1 h | none |

A keeps its one-ways by construction (the search reads `ONEWAY` per edge). The Paradise drive is the critic's case 2b
made real: the real way leaves the park east on Stevens Canyon Road and SR 123 (secondary and tertiary, not in B),
roughly 150 to 160 km (claim 2); a disc that holds no B road sends the route the wrong way. Hence the disc grows
(Question 3).

Layer A, from T377 (47f65111): the greenwich area's 90 z14 tiles (93 square km of city) hold about 432,000 vertices,
258 MB with the margin: a town or a backcountry area fits whole, a city district at most.

## Options

### Question 1: which zoom and classes make B

**1a. z6 (motorway, trunk).** US 1.9 MB, but Seattle to Yakima +63% (I-82 drawn only from z7).
**1b. z7 (motorway, trunk, primary), 2-unit snap, 1 km heal (recommended).** US 5.6 MB, 264 tiles, about 28 MB, a
build inside 192 MB; drives within 3.8%. One zoom, one snap scale. Valhalla's level-0 class set.
**1c. z8.** Already in every area; twice the geometry; the US is about 1,100 tiles and over 50 MB as one download
(estimated). Mixing z8 where held with z7 elsewhere (the critic's suggestion) is rejected: two generalisations and two
snap scales meet at every area edge, and under the owner's 4a answer every area brings z7 anyway.
**1d. z10.** Washington alone is 368 tiles; rejected for B, it is A's job.
Exit cost of 1b (for all, objection 7): the roads rows on phones (about 28 MB per country), the B file, the card's
and navigation's B handling, the saved trips' layer flags; moving to z8 or 4d deletes the rows (one Offline maps
migration, ADR 0033) and rebuilds B. User setting: none (an engineering constant; users do not split on it).

### Question 2: how A and B join

**2a. Directed transitions, edge-projected, B masked under A (recommended, revised).** The search runs in three
phases with a phase bit in its state (as `DriveSearch` carries state): A from the start; **one** A-to-B transition
from an A node reached on a primary-or-larger road onto the nearest point of a B **edge** within 150 m, only in a B
direction within 90 degrees of the A heading; B; **one** B-to-A transition into the finish side's A by the same rule;
A to the end. The B edge entered is never travelled back and a B edge is never used twice (no U-turn through a shared
B node, the critic's divided-highway case; a unit test with two carriageways 30 m apart). B edges are **clipped** by
the held A coverage (the disc or the area polygon), not dropped by their endpoints. If one A holds both ends and
connects them, A alone, as today. Measured above. Costs: connectors at their length and 50 km/h; B at class speeds.
Moving parts: a connector step kind beside `Router.kt`'s -1 (twin) and -2/-3 (partial ends), a per-step layer flag in
the route result, the phase bit. Exit cost: the view and the flag.

**2b. B first, then A along the corridor.** Two searches; a B choice near an end is never revisited. Kept as the
re-plan after a corridor download (Navigation, below), not as the join.

**2c. Ends straight onto B.** Wrong in town and, as Paradise shows, in the backcountry; kept only as the last fallback
when the grown disc still holds no B road within 40 km, and the card names it.

**2d. A hierarchy like `DriveOverlay` with B as a level.** Needs A everywhere; rejected for B.

The route card where B carried part of the way (words for the owner to adjust, ADR 0031): "Detailed for the first
12 km and the last 8 km. In between, major roads from a coarse map: distance and time are approximate." B's stretch
draws dashed. With the fallback: "The start is 11.7 km from the nearest major road on this map; that stretch is a
straight line." Not settings (one behaviour each).

**Navigation on B (objection 5).** The route result carries the layer per step and the saved trip keeps it (a format
change listed in the task report, ADR 0033). On a B stretch the off-route threshold widens from 50 m to 150 m (B is
up to 91 m off the real road on flat ground, critic's measure), no turn is spoken at a B junction (overpasses are
junctions there: no `brunnel` at z7) and only class changes are announced ("Continue on the motorway for 120 km");
a reroute on B re-plans the whole route, not from the B geometry. The card offers the **corridor download** of ADR 0025
principle 5 and ADR 0028 (the route's z8 to z14 tiles, as several user-started downloads within the terms); once held,
the route re-plans on A along the corridor (2b) and the dashes go. Not a setting.

### Question 3: where the graphs are built and kept

**3a. B: one phone-wide file (recommended).** `roads-z7-graph.idx`, built from every held z7 tile through
`TileListSource`, fingerprinted by the tiles present **and their source builds**, read from ADR 0066's Holdings rather
than a walk of the store (objection 13); built after a download that adds z7 tiles (ADR 0071: on screen or under the
download's job) and on demand at the first long route. Mixed weekly builds are expected (objection 10): the heal
joins seams, and a unit test builds B over two builds' tiles of one region and counts seam dead ends.
**3b. B per area.** Rejected: B files would meet on shared borders that the 2-unit snap joins only inside one build.

**Refusal of B (objection 4).** A coarse-mode estimate (`48 MiB + 250 B x vertices, x1.2`; to be fitted in the first
task against a measured peak, with a unit test) replaces the z14 one, which refuses US z7 at 325 MB though it needs
160 to 192. If refused, B has its own state `roads_refused` in `GET /route/status` and its own sentence: "Long routes
need about 230 MB of memory the phone does not have free now. Close other apps and try again." The lift: the guard's
own retry after `REFUSED_RETRY_MS`, the card's "Try again", and in debug builds `POST /route/build?roads=1&force=1`.
`GRAPH_TOO_LARGE`'s "download a smaller area" is never shown for B (B does not shrink with an area).

**A: per area when its estimate fits, else end discs (recommended).** The bounded pass: the area's deepest zoom (z14,
or z13 for Less) through `TileSetSource`, kept as `<area>-graph.idx`, rebuilt on the area's fingerprint. Too large:
an **end disc** at route time, R = 5 km, halved while the estimate does not fit down to a floor of 1 km, and **grown**
(doubled up to 40 km, within the estimate) while the disc reaches no road of primary or larger. Below the floor:
"This end is in a part of the map too dense to route on this phone now; move the end or try again" (lift: the same
retry). Discs are kept in an LRU of four inside the routing cache's byte budget (objection 9; ADR 0025 principle 3).
Ranking where several cover an end (objection 13): a pack's graph (shipped or built), then the area's A, then a disc.
The row says "Routes: detailed near your route's ends" for an area past A's estimate. User setting: none.

### Question 4: no downloaded area under the way

**4a. The roads row comes with each area (decided).** The owner, 2026-12-01, by multiple choice of four (with each
area / offered on the card / by country in Offline maps / inside areas only): **"With each area"**: every area download
also fetches the coarse major-roads tiles (z7) of its country once, shown in Offline maps as its own row the user can
remove; long routes then work with no further step. The row is its own holding, so `AreaDetail`, an area's `minZoom`
and `AreaDetail.of` do not change (objection 3). **Its country**: every country the area's polygon touches, from the
app's country table (`CountryList`), one row each, fetched once and shared by all areas in it (an area across the
Canadian border brings both). A country whose z7 is over 3,000 tiles or 50 MB is fetched as several downloads, all
started by the area's own download (the terms' "each started by the user"). Counted in the daily limit (ADR 0060);
the card names the limit if it stops one. **Areas already on phones**: proposed, the next start on screen shows one
line in Offline maps, "Long routes: get the major roads of United States (28 MB)", with a Get button, and the route
card offers the same tap when a long route needs it; not fetched without a tap, because the terms want downloads
started by the user and this one has no user action behind it. **For the owner** (the one point left): this tap, or
fetch them automatically at the next start as if with the area. B reads z7 only (1c's rejection).

**4b. Online coarse tiles per route, not kept.** Rejected: collection, not a download.
**4c. Say why only.** Kept as the sentence offline with no roads row: "Long routes need the major roads between here
and there. Get them in Offline maps."

**4d. An exact major-roads graph built once by the project and published (objection 6).** `tilebuild` reads an OSM
extract, `RoutingGraphBuilder` builds motorway, trunk and primary at z14 detail (ramps, one-ways, bridges, exact
junctions), and the file is published as a static release asset per continent, which the phone already knows how to
fetch without a server; joined to A exactly as 2a. Costs: a continental build job and its refresh (GraphHopper's
Washington import alone took 2 GB of heap, T77; ADR 0049's server builds took 49 to 70 s for one state), the ODbL's
share-alike on a derived database (as for packs), a new data flow, and a file of an estimated 30 to 60 MB for the
contiguous US (5 to 10 times B's vertices, not measured). Exit cost: the publishing job. Moving parts: a release
workflow step, a catalog line, a download row. **When it replaces B**: once the project publishes builds on a schedule
(the release workflow), or when B's fitness line fails twice in a quarter; B is the step before 4d, not the end state.

## Recommendation

**1b + 2a + 3a + 4a, with 4d as the named successor.** B: z7 motorway, trunk and primary, 2-unit snap, 1 km heal, one
phone-wide file from the roads rows that come with each area; A: the area's own graph where it fits, else end discs
with a floor and growth; one search with directed edge-projected transitions; the card and navigation name and treat
B's stretch as approximate; the corridor download makes it exact. Tasks: (1) the builder's coarse mode (`snapUnits`,
`healM`, the cell floor, a scaled `SegmentGrid` cell, the coarse estimate) with unit tests and `devtool route
--coarse`; (2) the roads row and the B file; (3) A per area and end discs; (4) the joined search, card and navigation;
(5) the fitness line (objection 11): the sweep surveys one z7 region per source build (classes present, interior dead
ends, the Seattle to Yakima drive) and fails on a change.

## What would change this recommendation

- The project publishes graph builds on a schedule, or B's fitness line fails twice in a quarter: 4d.
- The public source lifts its per-download cap: the roads row could be a continent at z8.
- A phone build of US z7 over 30 s or over the coarse estimate: B per country.
- A drive in the A plus B tour more than 10% over its reference with no straight connector: revisit 2a's radius and
  heading rule.

Predictions (the ADR's trigger scan reads these):
- When task 1 merges: on an API 35 emulator the US z7 B builds under the coarse guard in under 30 s; fails if refused
  or slower.
- When task 4 merges: a devtool tour of five end pairs (Sea-Tac, Yakima, Spokane, Portland, Paradise inside a Rainier
  area held whole) finds no B U-turn, uses a straight connector at no end, and every drive with a reference is within
  5% of it.
- By 2027-03-01: the owner's own cross-country drive plans on the phone from his areas and roads rows with no further
  step; a dated line here says whether it did.

## Claims to verify

1. The tiles' classes and fields per zoom, `oneway` absent at z6 to z10: the spike's `survey` (`out/t412/*.json`).
2. The reference distances (449, 280, 805, 1,230, 2,120, 1,614, 1,255, 4,490, 4,590 km; Paradise to Yakima by SR 123
   and US 12 about 150 to 160 km): any public route planner; 229.3 and 548.0 are PLANNING › T77's.
3. US z7 builds within 192 MB and not 160 MB (`JAVA_OPTS=-Xmx192m devtool spike-coarse-graph --zooms 7
   --box=-124.9,24.6,-66.9,49.2 --snap-units 2 --routes ""`).
4. The heal table (`--heal-m 0,1000,2000`, `out/t412/usheal.json`) and the A plus B runs (`devtool spike-ab`, with
   `--from 46.7860,-121.7350 --from-box=-121.76,46.77,-121.70,46.80` for Paradise; `out/t412/ab-*.json`).
5. The terms as quoted (https://openfreemap.org/tos/).
6. The prior art as cited.
7. `AreaDetail.MIN_ZOOM = 8`; `Navigator.offRouteM = 50`; `CELL_M` and `CROSSING_CELL_M` fixed in metres.

## Critic's objections and responses

| # | Severity | Objection | Response | Resolution |
|---|---|---|---|---|
| 1 | Serious | Interchanges come apart at z7; the metric hides it | Heal of 1 km ahead-only, measured: Yakima 250.7 -> 227.2, Portland to Salt Lake -7.1%, no drive changed over 10%; dead ends now reported to any line; Yakima's cause corrected | Accepted |
| 2 | Serious | The join unmeasured; U-turns; no connector in a rural disc; mask by endpoints | 2a rewritten as directed, edge-projected, once-each transitions with clipping; measured Sea-Tac to Yakima (legal, 3 m and 45 m handovers) and Paradise (no primary in the disc: the disc now grows to 40 km before the named straight fallback) | Accepted with change |
| 3 | Serious | z7 in areas changes the area model; existing areas get no B | The owner's "With each area": a roads row of its own, `AreaDetail` untouched; existing areas get a one-tap offer (the owner may choose automatic); B reads z7 only, z8 mixing rejected because two generalisations meet at every area edge | Accepted with change |
| 4 | Serious | B's refusal path, the 1.8x estimate, the wrong sentence; no disc floor | A coarse estimate, B's own state, sentence and lifts; the disc's 1 km floor and sentence | Accepted |
| 5 | Serious | Navigation along B | Layer flag per step (format change, ADR 0033), 150 m off-route on B, no turns at B junctions, whole re-plan, the corridor download re-plans on A | Accepted |
| 6 | Serious | The exact published graph not evaluated | Option 4d at the same depth and the first "What would change" line | Accepted |
| 7 | Minor | Boilerplate exit costs | Stated under 1b and 2a | Accepted |
| 8 | Minor | No falsifiable prediction | Three predictions | Accepted |
| 9 | Minor | Disc cache unbounded | LRU of four in the routing cache budget | Accepted |
| 10 | Minor | Mixed weekly builds | Builds in the fingerprint; a seam test | Accepted |
| 11 | Minor | Dependence on another party's generalisation | The sweep's fitness line (task 5) | Accepted |
| 12 | Minor | 4a's extent by country fails across borders | Every country the polygon touches; the corridor download covers the rest | Accepted with change |
| 13 | Minor | ADR 0066 not mentioned; ranking | B and the mask read Holdings; pack, then area A, then disc | Accepted |
| 14 | Minor | Small inaccuracies | Terms "and", `brunnel` shares, z8's `rail`, Yakima's cause corrected in place | Accepted |
