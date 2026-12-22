# 0089. One kind of map download: areas over one store of blocks, archives as a way to deliver them

Date: 2026-12-22
Status: under review (second version, rewritten after a clean-sheet design, two studies of documented algorithms and a
storage measurement; the first version is at 148ec5b8)

## Question

What is the final shape of downloaded maps on the phone: what the user has, what is on disk, which copy answers where
several overlap, and how an archive file fits? The owner, 2026-12-22, wants to "lock in and get to the final map-tiles
design" and chose "One kind only": everything downloaded is an area in one shared store; a pack file is one way to
deliver tiles. That reverses ADR 0079 item 4 and pulls ADR 0060's deferred P3 forward. The owner's picture: "Maps are
basically streamed overlays on top of each other, informing how overlapping works." And: "Lets look at this with a
fresh eye as though we were designing it from scratch. There's probably documented algorithms we can use."

In ten years: a user draws a shape and has a map there. Overlapping ground is stored once at the deepest detail asked
for. Map, elevation, routing and search never disagree about which copy they read. A new way to deliver tiles changes
no reader.

Four questions: (1) the model; (2) the unit; (3) the layout on disk; (4) which copy answers.

## How this version was made

A designer was given the owner's wishes, the measured facts and the constraints, and told not to read this project's
designs (it saw the subjects of two commits, so it knew that archives were to be a delivery). Two studies looked for
documented algorithms. Compared with this proposal's first version:

| Topic | First version | Clean sheet | Studies | Now |
|---|---|---|---|---|
| Model | one store, archive as delivery | the same | not asked | kept |
| What drives downloads | plan, jobs, a ledger | no job state: wanted minus held, repeated | the same, from Kubernetes and Nix | **changed** |
| Unit | 8 by 8 or 4 by 4 tiles at each zoom | one square through its zooms, a size per layer | exact tiles; squares only for bookkeeping | **changed** |
| Pick | per z11 square, depth before schema | per square: complete, depth, schema, age | per square, schema before depth | clean sheet's |
| Layout | a file per cell | SQLite | SQLite first; files if it fails a test | a file per block, measured |
| Shipped routing graph | dropped | shipped as pieces for large areas | not covered | **changed** |

## Constraints that matter here

- `shared` commonMain stays pure Kotlin (iOS later); permissive dependencies; offline first; every part
  agent-drivable; the design goals (ADR 0025); user data migrated (ADR 0033).
- The owner's: polygons with a resolution; overlaps cost once; "Deepest needs to win"; a reshape fetches only the
  difference; one editor; automatic refresh with a daily amount (ADR 0060).
- The public tile host's terms: 3,000 tiles or 50 MB per download, 4 parallel requests, started by the user.
- The routing partition is the z11 tile (proposal 0081).

## What the code does today (read at 73c5b994)

- **The store cannot say which schema a tile has.** Areas and cache are declared `OPENMAPTILES` in code. Outdoors tiles
  under the same keys would be drawn wrongly and replaced by public ones at the next refresh, with no error.
- **Precedence is four rules.** Map: outdoors first at any depth, then depth. Elevation: depth. Routing: a pack whose
  box holds the route's end wins at any age or depth, and overlapping copies then join one graph (finding
  `2026-12-21-a-pack-answers-a-route-before-a-newer-area.md`: 11,344 m against 7,465 m). Search: all are asked.
- **Several features read packs only:** water along a route, exposure, the name at a route's end, known heights, been
  there, cliff side. With areas alone they are blank and nothing says so.
- **An area downloaded over a pack has holes** where the pack answered (`AreaDownload.inAnyPack`).
- **One tile is one file**, with an fsync each (3.1 to 4.4 ms). 400,000 files ran an emulator with a 6 GB data
  partition out of inodes. France is about 1.44 million map tiles.
- **Whole cells at every zoom double a small download**: x2.03 for a 5 km circle, mostly from z10 to z12 (T466).

## Prior art

**Downloads in map apps** (survey of 2026-12-22; four apps' help pages refused automated reads and rest on search
summaries). Common: a size before the download, one list with rename and delete. One app was confirmed to resize a
saved area. One documents that overlapping tiles are stored once and that deleting may free nothing.

**Documented methods**, and what is taken from each:

| Part | Method and source | Taken | Not taken |
|---|---|---|---|
| Downloading | level-triggered reconciliation (Kubernetes controllers); mark from roots (Nix, OSTree) | wanted minus held, repeated; free what no area wants | reference counts: they drift after a crash |
| Coverage | region quadtree on the tile pyramid; multi-order coverage maps (IVOA MOC 2.0) | sorted keys per level, union by maximum depth | S2 cells (they do not line up with tiles); Roaring bitmaps (not needed at 60,000 blocks) |
| Overlap in one store | MapLibre's offline database | tiles shared by all areas | its row per area and tile: millions of rows |
| Mosaic | ordered sources with fall-through (rio-tiler, GDAL) | one ordered pick; elevation falls through where empty | merging vector sources: they draw twice (seen in Organic Maps) |
| Refresh order | Cho and Garcia-Molina on crawlers | oldest checked first | chasing what changes most |
| Updates | flat manifest of hashes (casync, Steam) | one hash per block | Merkle trees: at 40% changed they prune little |
| Routing in pieces | Valhalla's tiles; customizable route planning | independent pieces joined at borders | overlay shortcuts, until long routes prove slow |
| Derived data | verifying traces (Build Systems à la Carte) | key by input hashes; an unchanged output stops the chain | a build engine |

One warning from the field: in OsmAnd's issue 27224 a map won by its bounding box, the destination's roads were never
loaded, and the route stopped about 2 km short without a word. Our routing picks by box today.

## Question 1. The model

### A. Finish ADR 0079 as decided: areas in the store, archives mounted beside it

A pack gets a want, the planner subtracts its coverage, removal is refused while another want needs it. Cost: least
new code. Risks: every reader keeps two sources and a rule; a pack cannot be reshaped or partly freed; the packs-only
readers are fixed one by one. Who else: map apps with region files beside a tile cache.
Exit cost: high and growing with each reader. Moving parts: none new, two stores stay.

### B. One store; an archive is a delivery; a reconciler

- **Area**: a shape, a depth per layer, a name, a reason. The only thing the user has, and the only stored intent.
- **Wanted**: computed from the areas, never stored as truth: for each block the deepest depth any area asks for.
  A maximum does not depend on order or history. Removing an area recomputes it.
- **Dataset**: `(source, layer, schema)`; the version is a field of a block. Outdoors tiles are their own dataset, so two
  schemas never share a key. A file of unknown origin is its own dataset, named by its content hash; it never refreshes.
- **Held**: blocks of a dataset (question 2), committed whole.
- **Reconciler**: fetch wanted minus held, free held minus wanted, repeat until nothing is left. Resume, reboot, reshape
  and removal are this one path; no job remembers a list of tiles.
- **Delivery**: how blocks arrive: tile requests; an archive built by the user's server; a server's ready-made
  archive; an imported file; a peer. Each ends in the same call that commits a block. The planner chooses; the
  user never sees which. An archive is read as it arrives where it can be, and deleted once its blocks are committed.
- An imported file becomes an area of the file's bounds, "From a file", with Edit shape like any other.

**Safety rules the reconciler needs**, since a wrong "wanted" deletes maps: an area list that is missing or unreadable
frees nothing; a block is freed only by a run that read every area; a fetch that ends after its area went is checked
again at commit.

Cost: every pack reader moves to one lookup; the unpacker; migration; tools that name packs. Risks: an archive may need
its own size plus its blocks for a while; many files change. Who else: MapLibre's offline database; Mapbox's TileStore
fetches only missing or expired tiles of a region (search summary).
Exit cost: medium; blocks export back to an archive with the writer the devtool has.
Moving parts: the block store, the unpacker, the dataset table are new; the pack set, pack jobs, `ShippedGraphs`, the
on/off switch, the primary pack and the pack-and-area precedence go.

### C. One kind on the screen, archives still mounted underneath

An archive is an immutable segment the index points into. No unpacking. Risks: a reshape or refresh cannot free space
inside it, so deleted parts need markers (as in overlayfs) or compaction (as in Haystack); two forms on disk for good.
Exit cost: high. Moving parts: a segment index, markers, a compactor.

**User settings, all options:** the two of ADR 0060 (automatic refresh, daily amount) and no new one. Detail is a
choice per area.

## Question 2. The unit

The owner's grid stands: if anything in a square is asked for, the square goes to that depth. The question is its shape.

- **U1. A square at every zoom** (today): 8 by 8 map tiles or 4 by 4 elevation tiles, per zoom. A z12 square covers a
  z9 tile, so a small shape pulls in shallow tiles far around it.
- **U2. One square through its zooms: a block.** Map: a z11 tile with its z12 to z14 (85 tiles). Elevation: a z13 tile
  with its z14 and z15 (21 tiles). Everything shallower is the **trunk**: single tiles, held when they lie above a
  wanted block.
- **U3. Exact tiles**, squares for bookkeeping only. Least data; but a routing piece is then built from part of a
  square, and the depth can change inside it, where T456 found 41 to 63 of 200 seam nodes with no partner.

Tiles and estimated MB, elevation at z8 to z15 and map at z8 to z14 (arithmetic on the grid; 160 kB an elevation tile,
10 to 30 kB a map tile; no margin):

| Shape | U3 exact | U1 today | U2 blocks |
|---|---|---|---|
| 5 km circle, Rainier | 270 tiles, 33 MB | 788, 72 MB | 478, 51 MB |
| 20 km circle, Rainier | 3,305, 424 MB | 4,822, 546 MB | 4,204, 494 MB |
| Rainier park box | 6,828, 884 MB | 8,844, 1,021 MB | 7,964, 956 MB |

U2 keeps the grid's gains (complete or absent, one routing piece, no seams of depth inside a square) and drops about
half of its extra data. "Complete to depth d" becomes one fact of one block.

## Question 3. How kept blocks lie on disk

| | L1. A file per tile (today) | L2. A file per block | L3. SQLite, a file per dataset |
|---|---|---|---|
| What it is | temp, fsync, rename per tile | an index of offsets, the tiles, a checksum; temp, fsync, rename | rowid table, WAL, one writer, a transaction per block |
| Files at 5 million map tiles | 5 million | about 60,000 | a few |
| Remove or refresh a block | immediate, 21 to 85 deletes | one delete or rename | rows, then a vacuum to return space |
| Dependency | none | none | SQLDelight, already in `shared` for tracks |
| Exit cost | baseline | unpack to tiles | export every row |
| Moving parts | none | our own versioned format | a database, its checkpoints and vacuum |

The surveys split: the storage survey chose L2, the clean sheet and the second study L3, all by reasoning. So it was
measured (2026-12-22, an emulator at API 35 on ext4, about 577 MB per layout: 500 squares of 64 map tiles of about
10 kB, 100 of 16 elevation tiles of about 160 kB; median of three runs, other work on the PC):

| | L1 | L2 | L3 |
|---|---|---|---|
| Write the map squares, durable commit each | 198 s | 6.4 s | 12.2 s |
| Write the elevation squares | 10.4 s | 2.5 s | 5.4 s |
| Delete every other square | 1.27 s | 0.02 s | 10.3 s, then a 57 s vacuum |
| Space back at once | all | all | none until the vacuum; its log grew to 305 MB |
| Bytes on disk over the payload | +12% | +0.3% | +4.6% |
| Files and folders | 33,844 | 639 | 3 |
| Replace one map tile, p50 | 11.6 ms | 13.7 ms | 4.2 ms |
| Read a map tile, page cache dropped once, p50 / p99 | 0.91 / 5.0 ms | 0.94 / 2.2 ms | 2.2 / 4.7 ms |
| Read an elevation tile, the same | 1.3 / 5.4 ms | 1.7 / 5.7 ms | 3.4 / 8.9 ms |
| Map tile read with the cache dropped before every read, p50 | 13.9 ms | 12.0 ms | 3.8 ms |

**Choice: L2.** It writes, deletes and returns space best and reads no worse than today. L3 wins where one tile is
replaced and on isolated cold reads; the reconciler replaces whole blocks, so the first does not arise. Counts and
bytes carry over to a phone; times do not, though the write and delete gaps are wide. Not measured: real flash, power
loss, a checksum's cost. Two consequences: which blocks are held is read from file names and the ledger, never by
opening every block (1.8 s against 0.03 s for 200,000 tiles); a block is fetched whole into memory and committed once.
File numbers: 5 million map tiles are about 60,000 blocks; 5 million elevation tiles would be about 240,000.

Browsed tiles and the trunk stay single tiles; browsed ones stay under the cache budget.

## Question 4. Which copy answers

### P1. Per tile, one order for every reader

Simple, but a road network can change datasets at any tile border, and one place may be drawn from one copy and routed
on another.

### P2. Per block, one pick for every reader

For each block and layer the store picks **one** dataset; map, water, names, routing and search read that pick:

1. complete to the wanted depth, judged by the tiles it holds, never by an outline;
2. the deeper (the owner: "take the highest resolution from the two");
3. at equal depth the outdoors schema (trail grade, cliffs, springs, drive limits), then public, then unknown origin;
4. the newer data;
5. the dataset's key, so the answer is stable.

A tile the pick lacks is drawn from its ancestor in the same dataset, then from browsed tiles, online, and the overview.
Routing and search never read browsed tiles (as now). Elevation has no step 3 and keeps its blend where depth changes.

This is the owner's stack of overlays made exact, and it closes the finding of 2026-12-21. Neither study found a
published comparison of per tile, per block and per region: P2 rests on reasoning and on the failures above. One study
puts schema before depth. It matters only where an outdoors copy is shallower than a public one, since both reach z14;
an outdoors file cut at z13 is the case. Depth first follows the owner's words.

## Fetching, refreshing, deriving

- **Order.** First the trunk of every new area, which draws all of it coarsely; then blocks, the open view first, then
  outward. New areas before refreshes; T443i's tiers stay among refreshes, oldest checked first within a tier.
- **Knowing what changed.** With a server: one hash per block over tiles written in a stable order without the
  builder's ids, listed for the wanted blocks. Of z14 squares 40% changed in a week as stored, and about 16% once ids and
  order are left out (T442; 40 squares decoded).
  From the public host: age, and only on a tap.
- **Cost of keeping up.** Elevation hardly changes and is most of the bytes (Rainier park box: 932 of 956 MB). At the
  measured state's sizes, 40% of its map layer is about 135 MB a week, and about 1.8 GB for a France-sized one: both
  inside 1 GB a day.
- **Routing pieces**, one per map block, keyed by the pick and the hashes of its tiles and heights. Borders join by the
  tolerant twin T456 measured (within 1.94 m). Where neighbours of different age do not meet, the road ends there.
  **A route reaches its end or says it could not.** A stale piece answers until its successor is committed.
- **Build time is the weak point.** At an estimated 4 s a rural piece, the measured state (1,314 blocks) is about 90
  minutes and France many hours. So pieces are built near the user and on use, not all at once; and a server sends pieces
  with its archives, under the same key, so a sent piece and a built one are the same thing.
- **Search** keeps T460's shards, over the pick.

## What the user sees (built in alpha, ADR 0031)

1. **One entrance.** "Download this area" opens the polygon editor on the view. A search result, a country or "around
   here" opens the same editor with its shape drawn.
2. **The editor holds shape and detail**, with one live line: "Downloads 40 MB (120 MB already on this phone)", or for
   a saved area "Downloads 40 MB, frees 12 MB". The held squares are tinted, so the rounding is visible.
3. **Usable while it downloads**: "Map ready, adding detail: 60%". Routes and search say so while they lag.
4. **One list, one kind of row**: name, detail, size, and a state only when something is not current.
5. **Remove says what comes back**: "Frees 40 MB. 120 MB stays: other saved areas use it." The space returns at once.

**Flows that go (the owner, 2026-12-22: "Those are all fine"):** the separate Detail sheet; a pack's "Use on this phone"
switch; "With routing and place search" against "Map only"; the separate pack rows and their Update button; choosing a
primary pack.

## Recommendation

**B, with U2, L2 and P2.**

- B over A: the defects above come from two stores with a rule per reader. B over C: C cannot give space back.
- U2 over U1: about half the extra data. U2 over U3: whole routing pieces.
- L2 over L3: space comes back at once, and no vacuum. Its format is ours to keep: versioned, with a checksum.
- P2 over P1: the block is already the routing piece, so "which copy" is one question.
- Trail detail still depends on the user's server or a file: only they carry outdoors tiles.

**Migration.** Each installed pack is unpacked in the background with a notification, resumable; its row reads
"Preparing, N%". Its archive is deleted when all its blocks are held. A read-only shim serves it until then and is
deleted two releases later. With too little space the row says how much is needed and offers Remove. Loose tiles of
today's areas become blocks the same way, and the reconciler fills the holes under old packs.

**Build order** (each step leaves the app working):
1. Pure in `shared`, with property tests and a devtool command: blocks, wanted, the pick. **The first step.**
2. The block store and the dataset table; today's kept tiles moved into it.
3. The reconciler in place of the walk per area, with its safety rules; the order of fetching.
4. Every reader on the one lookup: map, elevation, contours, shade, water, exposure, names, been there, sky views.
5. Routing pieces and search shards on the pick (T457 and T458 rewritten).
6. The unpacker as the end of every delivery; then the migration of packs.
7. The editor as the one entrance, Edit shape, the list, the states (T445, T445b, T445c, T444e, T443e).
8. The server's block hashes and routing pieces; refresh by them.
9. Pack code, routes and tools removed; the sweep's `two-maps` part rewritten for two overlapping areas.

T444d, T443k's pack step and the "pack behind the want" rule fall away. T444f, T444g, T444i, T447b and T443f keep their
goals and are re-read against `main`.

## Invariants (the property tests of steps 1 and 3)

1. Wanted depends only on the set of areas, not on order; adding an area never lowers a depth.
2. The blocks of a shape cover it; every wanted block's trunk is wanted.
3. After a run with no failure held equals wanted, and a second run does nothing.
4. Stopped at any point and started again, it ends in the same state; at most the block in flight is fetched twice.
5. No wanted block is ever freed. An unreadable area list frees nothing.
6. A reader sees a block wholly old or wholly new.
7. The pick is a copy that exists, whatever the order of arrival; removing it reveals the next.
8. A route over pieces equals the route over one graph of the same tiles, however areas divide the ground.
9. Pieces and shards built step by step equal a clean rebuild.
10. The public host gets no request without a tap, and at most 3,000 tiles or 50 MB for one.

## What would change this recommendation

- On the owner's phone, reads from block files stall the map where the same reads from a database do not: L3. B, U2 and
  P2 stand either way.
- Real tiles break invariant 8 at borders more often than T456 measured: pieces overlap by a band.
- Routes in a large area wait minutes for pieces on the owner's phone, with no server: pieces are built during the
  download, as today.
- The host allows bulk reads: a new delivery; nothing else moves.
- The pick loses trail grades in a place the owner uses: steps 2 and 3 of the pick swap.

## Claims to verify

- Areas and cache are assumed `OPENMAPTILES`: `areas/Areas.kt` (`lookupHoldings`), `online/OnlineTiles.kt`.
- Packs-only readers: `routing/RouteWater.kt`, `RouteExposure.kt`, `RouteControls.kt`, `tracking/LongPressMenu.kt`,
  `beenthere/BeenThereStore.kt`.
- A pack wins at a route's end: `routing/AreaRouting.kt` (`select`, `inPack`).
- The storage table: a throwaway harness outside the repository, run by an agent and read by the coordinator; the
  squares measured hold 64 and 16 tiles, the proposed blocks 85 and 21.
- The table of question 2: arithmetic on the tile grid by the coordinator's script, not a run of the planner; the byte
  figures are means. T466's x2.03 is the planner's own figure for the 5 km circle.
- An archive clipped to a box leaves incomplete edge tiles unless `wholeTiles` is set (`packs/PackPrecedence.kt`): the
  unpacker must never call such a block complete.
- What the ledger (T443, T443b), the want record (T444c) and `RefreshPlan` (T443i) lose when the key becomes a block.
- The weekly refresh sizes: France scaled by tile count from one state's bytes, and the state's own changed share.
- About 4 s for a rural piece is proposal 0081's estimate; no figure from a phone exists.
- SQLDelight is a dependency of `shared` (`shared/build.gradle.kts`); its driver on iOS is not checked.
- Kubernetes, Mapbox TileStore, S2, customizable route planning and Roaring were read as search summaries only.

## Critic's objections and responses

(none yet)
