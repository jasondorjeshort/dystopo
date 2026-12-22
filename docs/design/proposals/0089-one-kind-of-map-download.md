# 0089. One kind of map download: areas over one store, archives as a way to deliver them

Date: 2026-12-22
Status: draft (to be compared with a clean-sheet design and a study of documented algorithms, on the owner's word; the storage layout, question 2, waits for its measurement; then the critic)

## Question

What is the final shape of downloaded maps on the phone: what the user has, what is on disk, which copy answers where
several overlap, and how an archive file fits? The owner, 2026-12-22, wants to "lock in and get to the final map-tiles
design" and "try to finish it in the next wave", and chose "One kind only": everything downloaded is an area in one
shared store; a pack file is one way to deliver tiles, unpacked into it. That reverses ADR 0079 item 4 (an archive
stays a pack) and pulls ADR 0060's deferred P3 forward. The owner's picture: "Maps are basically streamed overlays on
top of each other, informing how overlapping works."

In ten years: a user draws a shape and has a map there. Where shapes overlap the ground is stored once at the deepest
detail asked for. The map, elevation, routing and search never disagree about which copy they read. A new way to
deliver tiles (a bulk host, a neighbour's phone, a file) adds a delivery and changes no reader.

Three questions, in order: (1) the model; (2) how kept tiles lie on disk; (3) which copy answers.

## Constraints that matter here

- `shared` commonMain stays pure Kotlin (iOS later); permissive dependencies; offline first; every part
  agent-drivable (a devtool command or debug route); the design goals (ADR 0025).
- Settled by the owner and kept: polygons with a resolution; overlaps cost once and take the deepest (2026-12-03,
  "Deepest needs to win", 2026-12-05); whole cells; a reshape fetches only the difference; one editor as the one
  entrance; automatic refresh with a daily amount (ADR 0060); countries' card and radius chips gone (ADR 0079).
- The public tile host's terms: 3,000 tiles or 50 MB per download, 4 parallel requests, started by the user. Bulk reads
  of its planet file are out until it answers (the letter is the owner's to send).
- The routing partition is the z11 tile, which is one z14 vector cell (proposal 0081); search is by shards over cells.
- User data is migrated (ADR 0033): maps already on a phone survive the change.

## What the code does today (read at 73c5b994)

- **The store cannot say which schema a tile has.** Areas and cache are declared `OPENMAPTILES` in code
  (`Areas.lookupHoldings`, `OnlineTiles`). Outdoors tiles (trail grade, cliffs, springs, drive limits) put under the
  same keys would be drawn wrongly and replaced by public ones at the next refresh, with no error.
- **Precedence is four different rules.** Map: outdoors pack first at any depth, then depth. Elevation: depth, no
  schema. Routing: a pack whose box holds the route's end wins, whatever its age or depth, and all overlapping
  copies then join one graph (finding `2026-12-21-a-pack-answers-a-route-before-a-newer-area.md`: 11,344 m against
  7,465 m for one route). Search: none, all indexes are asked.
- **Several features read packs only:** water along a route, exposure, the name at a route's end, known heights, been
  there, cliff side. With areas alone they are blank, and nothing says so.
- **An area downloaded over a pack has holes.** The fetch skips each tile a pack answers (`AreaDownload.inAnyPack`), so
  removing the pack leaves the area incomplete.
- **One tile is one file**, with an fsync each (3.1 to 4.4 ms) and an entry in an in-memory index. Measured to 200,000
  files on the phone's path and 400,000 on an emulator, where a 6 GB data partition ran out of inodes. France is about
  1.44 million tiles.
- **A pack ships a routing graph** bound to its archive's fingerprint; it ships no search index.

## Prior art

Two surveys of 2026-12-22 (four apps' help pages refused automated reads, so those rows rest on search summaries).

- **Downloads.** Common: a size before the download, one list with rename and delete. Resizing a saved area is
  confirmed in one app. One app documents that shared tiles are stored once and that deleting one of two overlapping
  maps may free nothing, which surprises users unless said first. No app was found that fetches a whole area coarsely
  and then sharpens it, nor one with a view of which parts are ready; one topo app marks a partial grid square red.
- **Storage.** MapLibre's ancestor keeps overlapping regions in one SQLite database with a tile-to-region table, and
  runs an incremental vacuum after a region is deleted. Apps that ship one file per region have data built by a publisher
  that does not overlap freely. PMTiles cannot be changed in place. SQLite reads 10 kB blobs about 35% faster than
  files, and files win above about 100 kB (sqlite.org, 2011 and 2017); vector tiles are below that line, elevation above.

## Question 1. The model

### A. Finish ADR 0079 as decided: areas in the store, archives mounted beside it

The carried board tasks as written: a pack gets a want, the planner subtracts its coverage, removal is refused while
another want needs the pack. Cost: least new code, about the carried tasks. Risks: every reader keeps two sources and
a precedence rule; a pack cannot be reshaped or partly freed; the packs-only readers are fixed one by one. Who else:
map apps with region files beside a tile cache.
Exit cost: high and growing; each new reader is written against both. Moving parts: none new, two stores stay.

### B. One store; an archive is a delivery

- **Area** (ADR 0079's want): a shape, a depth per layer, a name, a reason. The only thing the user has.
- **Dataset**: where tiles came from and in which schema: `(source, route, schema, version)`. Outdoors tiles get their
  own route (`outdoors`), so two schemas never share a key and an old reader never meets one by mistake. A file of
  unknown origin is its own dataset, named by its content hash, and never refreshes.
- **Cell**: ADR 0060's unit, with the ledger's facts. Held tiles are cells of a dataset.
- **Delivery**: how wanted cells arrive: tile requests; an archive built by the user's server for the shape's box; a
  ready-made archive from a server's catalogue; an imported file; a peer. Each ends in one call that writes a cell.
  The archive is a temporary file, unpacked cell by cell and deleted. The planner chooses the delivery (today's
  "vehicle rule"), and the user never sees which.
- An imported file becomes an area of the file's bounds, "From a file". Its row is like any other: Edit shape works,
  and an added part is fetched from the current source.

Cost: every pack reader moves to the store's one lookup; import and unpack; migration; peers and tools that name
packs. Risks: an archive needs its own size plus its unpacked cells for a while; graphs that a pack shipped are built on
the phone instead; the change touches many files at once. Who else: the MapLibre family's offline database.
Exit cost: medium; the store exports cells back to an archive with the writer the devtool already has.
Moving parts: the unpacker and the dataset table are new; the pack set, the pack jobs, `ShippedGraphs`, the on/off
switch and the pack-and-area precedence go.

### C. One kind on the screen, archives still mounted underneath

The list shows areas only, and an archive is an immutable segment the store's index points into. No unpacking and no
double space. Risks: reshaping or refreshing a part cannot free space inside an archive; holes and overlays appear in
the index; two storage forms for good. It hides the second kind without removing it. Who else: log-structured stores,
which pay for this with compaction.
Exit cost: high (the same two forms as A). Moving parts: a segment index, a compactor if space is to come back.

**User settings, all options:** the two of ADR 0060 (automatic refresh, daily amount) and no new one. Detail stays a
choice per area, not a setting.

## Question 2. How kept tiles lie on disk

Kept cells are complete by rule (whole cells, ADR 0079), so a cell can be written once and replaced whole.

| | L1. A file per tile (today) | L2. A file per kept cell | L3. One SQLite database |
|---|---|---|---|
| What it is | temp, fsync, rename per tile | an index of offsets, the tiles, a checksum; temp, fsync, rename | rowid table, WAL, one writer |
| Files at 1 to 5 million tiles | 1 to 5 million | about 30,000 to 300,000 (estimate) | a few |
| Remove or refresh a cell | immediate, 16 to 64 deletes | one delete or rename | rows, then a vacuum to return space |
| A new dependency | none | none | a bundled SQLite in `shared` |
| Exit cost | baseline | unpack to tiles | export every row |
| Moving parts | none | our own versioned format | a database, its checkpoints and vacuum |

In all three, browsed tiles stay loose files under the cache budget: they arrive one at a time and their cells are
partial. **Measurement:** running on an emulator (writes with a commit per cell, reads at p50 and p99, start-up, space
returned after deleting half, the cost of replacing one tile). Results and the choice go here.

## Question 3. Which copy answers

### P1. Per tile, one order for every reader

Today's `Holdings` order used everywhere. Simple, but a road network can change datasets at any tile border, which is
where graphs fail to join, and one place may be drawn from one copy and routed on another.

### P2. Per column, one pick for every reader

A column is one z11 tile with everything under it: one z14 vector cell, one routing partition. For each column and
layer the store picks **one** dataset; the map, water, names, routing and search read that pick. The order:

1. a complete kept cell before a partial one;
2. the deeper (the owner: "take the highest resolution from the two");
3. at equal depth the outdoors schema before the public one (it carries trail grade, cliffs, springs, drive limits);
4. the newer data;
5. the dataset's key, so the answer is stable.

At zooms shallower than 11 the same order runs per cell of that zoom. Where the pick has no tile, the drawing falls through: the next
dataset, browsed tiles, online, a deeper ancestor, the built-in overview. Routing and search never fall through
to browsed tiles (as now). Elevation uses the same order without step 3, and keeps its blend where depth changes.

This is the owner's stack of overlays made exact: overview at the bottom, then browsed, then kept, and within
kept the deepest on top. One route search reads one copy per column, which closes the finding of 2026-12-21.
Cost: a pick table per column, recomputed when a cell lands or goes. Risk: step 2 before step 3 changes today's rule:
a z14 public area now beats a z13 outdoors one, so trail grade is lost there although it was on the phone.

## What the user sees (built in alpha, ADR 0031)

1. **One entrance.** "Download this area" opens the polygon editor on the view. A search result (a park, an airport),
   a country or "around here" opens the same editor with its shape drawn.
2. **The editor holds shape and detail**, with one live line: "Downloads 40 MB (120 MB already on this phone)", or for
   a saved area "Downloads 40 MB, frees 12 MB".
3. **Usable while it downloads.** The whole area coarsely first, then finer, the open view first: "Map ready, adding
   detail: 60%". Routes and search say so while they lag. The outline shades what is not there yet.
4. **One list, one kind of row**: name, detail, size, and a state only when something is not current.
5. **Remove says what comes back**: "Frees 40 MB. 120 MB stays: other saved areas use it."

**Flows that go (the owner, 2026-12-22: "Those are all fine"):** the separate Detail sheet (into the editor); a pack's "Use on this phone"
switch (nothing replaces it: with one copy per place there is nothing to switch between); "With routing and place
search" against "Map only" (every area routes and searches, as far as its detail carries it); the separate pack rows
and their Update button; choosing a "primary" pack.

## Recommendation

**B, with P2.** The layout (question 2) follows the measurement; the working assumption is L2.

- B over A: the defects listed above come from two stores with a rule per reader. A keeps both and asks each future
  reader to get it right. B over C: C keeps the second form on disk and cannot give space back.
- P2 over P1: the column is already the routing partition, so one pick per column makes "which copy" one question for
  the map, routes and search.
- The shipped graph goes. A rural partition is estimated at about 4 s on the phone (proposal 0081), and T457 builds
  only changed ones. If building a large catalogue area takes too long, a server can ship partition graphs beside the
  archive, keyed by the cell's content: an addition, not a second path.
- Trail detail still depends on the user's server: only it can build outdoors tiles. In direct mode an area has the
  public schema. Unchanged by this proposal; the size line says which one an area will get.

**Migration.** At the first opening each installed pack is unpacked, one at a time, in the background with a
notification; its row reads "Preparing, N%". It resumes after a stop, and the archive is deleted only when all its
cells are in the ledger. Until then a read-only shim serves the archive; the shim is deleted two releases later. With
too little space the row says how much is needed and offers Remove. Areas saved over a pack are re-planned afterwards,
which fills their holes from the unpacked cells.

**Build order** (tasks for the next wave; each leaves the app working):
1. Datasets with a schema in the store, and the outdoors route. No behaviour changes. **The first step.**
2. The pick per column, pure in `shared`, with a devtool command that prints it for a place.
3. The kept-cell layout of question 2, and the move of tiles already kept.
4. Every reader on the one lookup: map, elevation, contours and shade, water, exposure, names, been there, sky views.
5. Routing by partitions on the pick (T457 rewritten); search shards on the pick (T458).
6. The unpacker as the end of every delivery: server build, catalogue, import, peers; then the migration.
7. The planner's delivery choice; refresh for archive-delivered cells (T443k rewritten: only changed cells are written).
8. The editor as the one entrance, Edit shape, adds and frees, the list (T445, T445b, T445c, T444e, T444g, T443e).
9. Pack code, routes and tools removed; the sweep's `two-maps` part rewritten for two overlapping areas.

T444d (packs as wants) and the "pack behind the want" rule fall away. T444f, T444i, T447b and T443f keep their
goals and are re-read against `main`.

## What would change this recommendation

- The measurement shows SQLite reading as fast as a cell file and returning at least 90% of the space after a delete:
  L3 instead of L2. B and P2 stand.
- Unpacking plus building routes for a catalogue area of about 1 GB takes over 30 minutes on the owner's phone: the
  server ships partition graphs, or C is looked at again for imported files only.
- The host allows bulk reads of its planet file: a new delivery; nothing else moves.
- The pick order loses trail grades in a place the owner uses: steps 2 and 3 swap for zooms 13 and 14.

## Claims to verify

- Areas and cache are assumed `OPENMAPTILES`: `Areas.kt` (`lookupHoldings`), `online/OnlineTiles.kt`.
- Water, exposure, end names, known heights and been there read packs only: `routing/RouteWater.kt`,
  `routing/RouteExposure.kt`, `routing/RouteControls.kt`, `tracking/LongPressMenu.kt`, `beenthere/BeenThereStore.kt`.
- A pack wins at a route's end without a look at age or depth: `routing/AreaRouting.kt` (`select`).
- The cell key can carry an `outdoors` route with no change of format: `areas/Cells.kt`, `areas/CellLedgerFormat.kt`,
  `online/TileIndex.kt` (at most 2,047 prefix groups).
- An archive clipped to a box leaves partial cells at its edge, and an edge tile may be incomplete unless `wholeTiles`
  is set: `packs/PackPrecedence.kt`. The unpacker must store such a cell as partial, never as complete.
- The walk fetches coarse zooms first inside an area, and T443i's ranker keeps that: `areas/RefreshPlan.kt`.
- A z14 vector cell is exactly one z11 tile: 8 by 8 tiles, `areas/Cells.kt`.
- Whether today's v0.1.x peers can still read an area sent by a phone with no packs: `share/PeerServe.kt`.
- About 4 s for a rural partition is proposal 0081's estimate, not a figure from the owner's phone.

## Critic's objections and responses

(none yet)
