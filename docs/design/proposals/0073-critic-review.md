# 0073. Critic review: routes in areas kept as tiles, two layers

Date: 2026-12-01
Reviewer: critic agent (read-only on the proposal; measurements in the T412 worktree and a scratch folder)
Verdict: **REVISE.** The direction is right and well measured for layer B alone; the join of A and B, B's refusal
path, the z7-in-areas coupling and navigation along B are not designed yet. 0 blocking, 6 serious, 8 minor.

Read: `CLAUDE.md`, the proposal at d87a85d4, the spike at cd8aa3d0 and its `out/t412/*.json`, PLANNING › Routing,
ADR 0025, 0049, 0060, 0066 (and 0071 for background work), `routing/Router.kt`, `TiledGraph.kt`, `RoutingGraph.kt`,
`RoutingGraphBuilder.kt`, `androidApp/.../routing/RoutePlanner.kt`, `RouteControls.kt`, `online/DirectSources.kt`,
`online/HeapGuard.kt`, `areas/AreaOfInterest.kt`, `nav/Navigator.kt`, `tilebuild/PROFILE.md`, and
`docs/ideas/2026-11-07-search-and-routes-find-nothing-outside-a-pack.md`.

## Claims verified

| # | Claim | Finding | Source |
|---|---|---|---|
| 1 | z6 to z10 carry no `oneway`; classes as listed | **Holds, two small corrections.** `oneway: 0` at every zoom in all three surveys. z8 also carries `rail` (111 features, with `subclass`), not only `expressway`. `brunnel` is on 1.2% of z8 features (14/1150) and 1.9% of z9 (50/2678), not "under 1% at z6 to z9"; z10 is 11% (435/3868). z9 and z10 also carry `ramp`, `layer`, `toll`, `access`; z7 carries only `class`, `network`, `brunnel` (38/2056 US). | `out/t412/{west,wa,us}.json` `survey` |
| 2 | Reference distances | 229.3 and 548.0 km are PLANNING line 269 (GraphHopper on the Washington extract) verbatim. The others are consistent with commonly published mileages (I-90 Seattle to Spokane about 279 mi, I-40 LA to NY about 2,790 mi, and so on); not re-fetched. Note the table compares lengths, not paths: a shorter-than-reference result (Boise 783.8 against about 805) can hide a false junction. | PLANNING › Routing, T77 |
| 3 | US z7 at 2 units builds within 192 MB | **Holds, with a thin margin.** Rerun with the installed spike: `-Xmx192m` succeeds (142,390 nodes, 200,983 edges, identical to the proposal); `-Xmx160m` and `-Xmx128m` fail with `OutOfMemoryError` in `RoutingGraphBuilder.build`. So the real need is between 160 and 192 MB on the desktop, against the guard's estimate of 325 MB (`estimatePeakBytes(591,291)`). | runs `--tag critic-192/160/128`, `out/t412/critic-*` |
| 4 | `SegmentGrid` and `addCrossings` cells are fixed in metres | Holds: `RoutingGraph.kt:658` `CELL_M = 200.0`; `RoutingGraphBuilder.kt:655` `CROSSING_CELL_M = 60.0`; the spike's 16-unit floor at line 519. | source |
| 5 | The public source's terms | Holds, with wording: the terms say "at most 3,000 tiles **and** at most 50 MB" (both, not either), "at most 4 parallel requests", "a unique User-Agent", no automated collection "except for offline downloads". They now also say "Larger areas or long routes can be saved as several separate downloads, each started by the user", each within the limits; ADR 0060 (2026-11-11) records that they "say nothing of splitting". Long routes are named explicitly, which supports 4a and a corridor download. | https://openfreemap.org/tos/ (fetched 2026-12-01) |
| 6 | Prior art | Holds. OsmAnd: two-level clusters, min-cut border points, precomputed shortcuts, planet car data "around a mere 800MB", "about 0.5% per profile", CH rejected for flexibility, storage, regional maps and updates, Dijkstra at the ends, A* per shortcut, full A* fallback beyond about 50 recomputations. Valhalla: level 0 is motorway, trunk, primary in 4 degree tiles; level 1 secondary and tertiary in 1 degree; level 2 local in 0.25 degree. Organic Maps: `CalculateSubrouteLeapsOnlyMode` is in `libs/routing/index_router.cpp` (code search). | docs.osmand.net/blog/fast-routing, valhalla.github.io/valhalla/concepts/tiles, GitHub code search |
| 7 | Areas hold z8 and deeper only | Holds: `AreaDetail.MIN_ZOOM = 8` (`AreaOfInterest.kt:351`), and `TripCorridor.MIN_ZOOM = 8`. See objection 3 for what changing it touches. | source |

Two measurements of my own (no device; 20 new z14 tiles fetched sequentially over the public `sea-tac` box with the
devtool's User-Agent, everything else from the shared cache):

- **B's position error against full detail** (z7 tile 20/44 against z14 over `sea-tac`, every 25 m along each z7
  motorway, trunk and primary line, distance to the nearest z14 line of the same class): motorway p50 8 m, p90 26 m,
  max 75 m; primary p50 10 m, p90 38 m, max 91 m; trunk max 34 m. None over 100 m, so the proposal's 100 m
  connector radius holds on flat urban ground, with little to spare. Not measured in mountains (no major road in
  the cached Rainier tiles).
- **Why Seattle to Yakima is +9% at z7.** The proposal says "no secondary". The z7 tile 21/45 holds I-82 between
  Ellensburg and Yakima, but its north end stops **593 to 891 m** from I-90 (the interchange's ramps exist only from
  z9). A 2-unit snap (about 104 m) cannot join it, so the route left the motorway for 164 km of primary. The
  component-share metric does not see this: I-82 is in the largest component through its other end. The US z7
  graph at 2 units still has **7,471 interior dead ends** (`deadEnds.interior`); the proposal reports only those
  with another component within 50 m (0).

## Objections

1. **Serious: motorway-to-motorway interchanges come apart at z7, and the spike's metric hides it.**
   Evidence: the I-82 gap above. Coarse zooms drop ramps, so wherever two motorways meet through ramps alone (a
   T or Y interchange, not an X crossing that the missing `brunnel` fuses), the coarse lines end hundreds of metres
   apart. The "0 dead ends within 50 m of another component" figure and the 98 to 99.6% largest share both miss
   same-component gaps. The +9% case is put down to the class set, so 1b's "within 1 to 4%" understates the error
   on routes that change motorway at a ramp interchange.
   Resolve: add a dead-end heal to the coarse mode (a motorway or trunk end of degree 1 joined to the nearest B
   line of motorway or trunk class within, say, 1 km, costed at its length, and only where the line is not the end's
   own twin carriageway). Report dead ends by distance to *any* other line, not only another component. Rerun the
   drive table with Yakima and a few more motorway-to-motorway pairs (I-5 to I-90, I-84 to I-82). Correct the +9%
   explanation in the proposal.

2. **Serious: the join (2a) is the new design and was not measured; as written it allows illegal U-turns and may
   find no connector at all.**
   Evidence: (a) connectors go "from each A node on a road of primary or larger to every B node within 2 B units".
   A divided highway's two carriageways at z14 lie 20 to 40 m apart, both within 100 m of the same B node. A
   bidirectional search can then go northbound on A, onto the connector, through the B node and back onto the
   southbound carriageway, a U-turn on a motorway at about 200 m of cost, inside the stretch the card calls
   "Detailed". (b) B nodes are junctions only: US z7 is 691,162 km over 200,983 edges, 3.4 km per edge on average
   and far more on rural interstates. An end disc of 3 to 5 km (Question 3) round a rural or backcountry end can hold
   no B node and no A primary road, so 2a finds nothing and falls to 2c's straight line. (c) "B edges whose both ends
   lie inside a held A coverage are dropped": with 3 km edges and 3 to 5 km discs, almost no B edge has both ends
   in a disc, so B is masked almost nowhere and the search may prefer B's unrestricted, oneway-free primary over A's
   correct one near the ends. (d) The prior art the proposal cites (OsmAnd's border points, Organic Maps' transition
   points) joins levels at explicit, directed transition points, not by proximity everywhere.
   Resolve: before the ADR, a spike run of A plus B (the cached Rainier z14 tiles or `sea-tac`'s with the cached z7
   US set; for example Paradise to Seattle and `sea-tac` to Spokane), with a dual-carriageway unit test. Change the
   rule to directed transitions: at the start side A to B only, at the finish side B to A only, once each (a phase
   bit in the search state, as `DriveSearch` already carries state), from A nodes on or near the disc's boundary or
   on primary roads, to the nearest point on a B *edge* (projected, as the router's partial end edges already do),
   not only to B nodes. Mask B by the disc or area polygon, clipping B edges, not by both endpoints. Grow a disc that
   holds no primary road until it does or the guard stops it (and say so on the card).

3. **Serious: "an area's download would add its own z7 tiles" quietly changes the area model; the owner's existing
   areas get no B.**
   Evidence: `AreaDetail.of` matches on `area.minZoom == MIN_ZOOM` (`AreaOfInterest.kt:357`); `DetailChange`,
   `AreaDownload.kt:1278`'s description, `AreaRoutes`, `Areas.kt:804` and `devtool area-plan` all key off it. Moving
   `MIN_ZOOM` to 7 makes every area held today report no detail; keeping 8 means the z7 tiles are a separate kind of
   holding the proposal does not name. The owner's areas (direct-mode, one small full, one very large medium, both
   z8 and deeper) hold z8 everywhere under them, which the spike shows routes as well as z7 at 2 units (west z8 at
   2 units: 0.988 share, drives within 1% of z7's), yet under 1b they give no B until re-downloaded or until 4a,
   which is the owner's to approve. If the owner declines 4a, the recommendation delivers nothing for long routes.
   Resolve: say how z7 enters an area (a companion holding outside `AreaDetail`, its own row in ADR 0060's cells,
   counted in the area's 3,000-tile and 50 MB budget) and how existing areas gain it (an Update the user starts).
   Better, let B read z8 where it is held and z7 elsewhere, per z7 tile (use its four z8 children when all are held),
   joined by the 2-unit snap and the heal of objection 1 at those tile borders; then the owner's areas route their
   middles at once and 4a only extends B beyond them.

4. **Serious: B's refusal path is unspecified, its estimate is wrong by about 1.8x, and the sentence a refusal
   shows would give wrong advice.**
   Evidence: B is "built by the same builder", so `RoutePlanner`'s guard applies: `HeapGuard.admitBuild` against
   `estimatePeakBytes(inputVertices)` = 325 MB for US z7, while the build needs 160 to 192 MB (claim 3). A phone
   with 200 to 320 MB free is refused needlessly. A refused build is state `refused` with `GRAPH_TOO_LARGE`: "This
   map is too large to route across on this phone; download a smaller area for routing"
   (`RouteControls.kt:821`). For B that is false: B is phone-wide, and a smaller area does not shrink it. Who lifts
   it: the guard retries by itself after `REFUSED_RETRY_MS`; `POST /route/build?force=1` and `POST /route/guard` lift
   it in debug builds only; the user has no lift, and the sentence does not name one. The same holds for the end
   disc: R "halves until the estimate fits" with no floor, so a dense centre whose 600 m disc still does not fit
   ends in a refusal the proposal does not word.
   Resolve: fit a coarse-mode per-vertex constant (the spike's figures give it) and check it in a unit test against
   a measured peak; give B its own state and sentence ("Long routes need memory the phone does not have free now;
   close other apps or try again", with the retry), a debug route and a `GET /route/status` entry; give the disc a
   floor and its own sentence. List both in the proposal with who lifts them.

5. **Serious: navigation along B's stretch is not designed.**
   Evidence: `Navigator.offRouteM` defaults to 50 m (`nav/Navigator.kt:13`). B's geometry is 26 to 38 m off at
   p90 and up to 91 m off on flat ground (measurement above), more on mountain curves, and B has false junctions at
   every overpass (no `brunnel` at z7) and no ramps. A user who navigates a cross-country route will get off-route
   alerts and, if reroute is on, reroutes along the dashed stretch, and spoken turns at junctions that do not exist.
   ADR 0025 principle 5 says a long route is "saved as geometry plus a corridor download (ADR 0028)"; the proposal
   does not offer the corridor download that would replace B by A along the way, and the terms now explicitly allow
   "long routes ... as several separate downloads, each started by the user".
   Resolve: the route result carries which stretches are B (a per-step flag, kept in the saved trip; a data format
   change listed in the report, ADR 0033); navigation on a B stretch widens the off-route threshold (about 150 m) and
   speaks only road changes by class or name, not turns; the card offers the corridor download, after which the
   route is re-planned on A.

6. **Serious: the strongest alternative, an exact major-roads graph built once and published, is not evaluated.**
   Evidence: the proposal states the departure itself: every cited router precomputes the top level from the full
   graph, and B is the only one built from cartographic generalisation. The project already has the pieces for the
   exact version: `tilebuild` reads the OSM extract, `RoutingGraphBuilder` builds graphs, ADR 0049 B ships graphs as
   derived files, and the app already downloads its own releases from the project's repository without a Dystopo
   server. A motorway-trunk-primary graph built at z14 detail (ramps, `oneway`, bridges) for a continent, published
   as a static file, gives exact junctions and no OFM-schema dependence. It is not "routing that needs a server":
   it is data, like 4a. Its costs are real: a continent-scale build job and its refresh, ODbL share-alike for a
   derived database (as for packs), a new data flow (the owner's to decide, as 4a is), and a file of perhaps tens
   of MB per continent (not measured).
   Resolve: add it as option 4d with its cost (and a quick estimate of its size from the Washington extract), and as
   a "What would change" trigger, so the ADR records B as the step before it rather than the end state.

7. **Minor: the exit costs and moving parts are boilerplate.** 1a to 1c say "Exit cost: none (a zoom number)". After
   1b ships, phones hold z7 downloads (28 MB per country), B files and changed area records; moving to z8 or an
   exact graph leaves dead downloads on every phone and a migration. 2a's "Moving parts: none outside the router"
   misses the route result (a connector step kind beside the twin's -1 and the partial edge's -2/-3 in
   `Router.kt:1030`), the dashed polyline (the result must carry provenance per step), the card's kilometre counts,
   and the saved trip. Resolve: state these.

8. **Minor: no falsifiable prediction.** The "What would change" lines are triggers, not predictions with a date.
   Resolve: add predictions the ADR can check, for example "on the owner's phone the US z7 B builds under the guard
   in under 30 s; the ten drive references stay within 5% after the heal; the A plus B tour finds no U-turn and no
   2c fallback on the five sample ends."

9. **Minor: the end-disc cache has no bound.** "Cached by its tile set's fingerprint" with no cap, against ADR 0025
   principle 3 (derived caches always bounded). Resolve: an LRU of a few discs inside the routing cache budget.

10. **Minor: B mixes weekly builds.** z7 tiles kept at different times come from different OFM builds (a planet
    weekly, ADR 0060); one B over them may have seams the single-build spike never met. Resolve: a test that builds B
    over two builds' tiles of one region and counts dead ends at the seams; the heal of objection 1 likely covers it.

11. **Minor: B depends on another party's generalisation choices.** If OFM's profile moves primary to z8 or changes
    simplification, B degrades without an error. The project's own profile puts primary at z7 too
    (`tilebuild/PROFILE.md` line 152), which helps. Resolve: a fitness line in the sweep that surveys the classes
    and the dead ends of one z7 region per source build and fails on a change.

12. **Minor: 4a's extent.** "A country's (or a drawn box's) z7 tiles" needs a country table and fails across
    borders (Seattle to Vancouver). The route's own bounding box at z7 with a margin, user-started from the card,
    is simpler, inside the terms (LA to NY is about 200 z7 tiles), and kept for later routes. Offer both.

13. **Minor: ADR 0066 is not mentioned.** "Every held z7 tile" and "a held A coverage" are new answers to "what does
    the phone hold here"; ADR 0066 puts that in one `packs/Holdings.kt`. Its decision put "the routing graph's own
    sources" out of scope, so this is not a breach, but B's fingerprint and the mask should read Holdings rather than
    walk the store on their own. Also say how a pack's graph (T149, T189) and an area's A rank when both cover an end.

14. **Minor: small inaccuracies.** The terms are "3,000 tiles and 50 MB", not "or" (Constraints, 4a); the `brunnel`
    share and z8's `rail` (claim 1 above); Yakima's explanation (objection 1).

## Refusals and who lifts them

| Mechanism | Refuses what | Lift, from where, during a session | Message says so? |
|---|---|---|---|
| Heap guard on B (inherited, not stated) | B's build | Automatic retry after `REFUSED_RETRY_MS`; debug `force=1`, `/route/guard`; no user lift | No: `GRAPH_TOO_LARGE` advises a smaller area (objection 4) |
| Heap guard on A per area | A whole area | Degrades to end discs (no refusal) | The row's "Routes: detailed near your route's ends" does |
| End-disc halving | A for a disc | No floor stated; nothing named | Not worded (objection 4) |
| Search limit (600,000 settled) | A long search | Existing `SEARCH_LIMIT`; unchanged | Existing sentence |
| Terms: no per-route fetch | B where nothing is held | The user starts the 4a download from the card | Yes ("Download them (28 MB)"); 4c's sentence when offline |
| Daily download limit (ADR 0060) | The 4a download | Settings › daily limit, during the session | Not mentioned in the proposal; the card should name it |
| Per-download cap (3,000 tiles and 50 MB) | A larger 4a box | Several user-started downloads (the terms allow) | Not mentioned |

## Pre-mortem

It is 2036 and the project regrets B. The phone-built approximate layer worked well enough on the first drives that
it became the long-route engine for good: nobody built the exact top level, because "it works". Users navigated
dashed stretches with false junctions at overpasses, interchanges that came apart (I-82's kind, never healed because
the component share looked fine), off-route alarms every few kilometres, and a few U-turns at connectors near town.
Then the public source changed its low-zoom profile and B lost its primary roads without any check failing, and the
z7 downloads on every phone were dead weight. The line that should have caught it is the proposal's own "None builds
the top level from cartographic generalisation as B does; that is the departure": it named the departure and then
gave it no fitness line, no supersede trigger towards an exact graph, and an exit cost of "none".

## Recommendation

Keep 1b (z7, with z8 read where held) and 3a (one phone-wide B file), and keep A per area with end discs; the spike
is careful and its B figures stand, including my rerun of the heap figure (fits 192 MB, fails 160 MB). Revise
before the ADR: heal interchange gaps and re-measure (objection 1); replace 2a's proximity connectors with directed,
edge-projected transitions and measure A plus B once (objection 2); say how z7 enters areas and let B read the z8
the owner already holds (objection 3); give B and the disc their own calibrated guard, sentences and lifts
(objection 4); design navigation on B and offer the corridor download (objection 5); record the exact published
major-roads graph as option 4d and as the supersede trigger (objection 6). The first task (the builder's coarse mode
with `snapUnits`, the cell floors, the scaled `SegmentGrid` and the heal, plus `devtool route --coarse`) is safe to
start now; the join and the area changes should wait for the revision. Confidence: about 75% that this revised
shape is right for the next year; lower (about 50%) that a generalised B is the right long-term layer rather than an
exact published one.
