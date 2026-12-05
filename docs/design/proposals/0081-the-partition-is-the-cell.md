# 0081. The partition is the cell: the routing graph and the search index shared across wants

Date: 2026-12-05
Status: revised after the critic's review (`0081-critic-review.md`, 2 blocking, 9 serious, 8 minor; every objection
answered below, none rejected outright); adopted by amendments of ADR 0073 and ADR 0079, the coordinator's; figures
marked **waits on T456** come from T456's report.

## Question

ADR 0079 item 6 keys ADR 0073's layer A graph and the search rows "by the cell set of their partition", and leaves the
partition undefined; its amendment of 2026-12-05 says "the partition is the cell" because a z14 vector cell is exactly one
z11 graph tile. This proposal settles what the partition is for the graph and for search, whether layer A stays per area
(per want), what a want shallower than z14 gets, what the upgrade does with today's per-area graph and search files, and
(after the critic) how a long route reaches layer B once nothing is per want. It is needed now because T457 (the graph on
the phone), T458 (search on the phone) and T460 (the shard planner, pure) are written against it and wait on its
adoption, and T456 (ADR 0049's C in `shared` and the devtool, not yet launched) builds the unit it rests on. In ten years
the answer should read as derived data that follows the store: every held cell routes and is found, whichever want asked
for it, each piece rebuilt alone when its cell changes, every piece bounded by the store's geometry rather than by a
want's size, and a route longer than one search can settle crossing on layer B, as ADR 0073 built it to.

## Constraints that matter here

- Platforms: JVM and Android now, iOS later (`shared` commonMain stays pure Kotlin); permissive licences only; offline
  first; every feature agent-drivable (a devtool command or a debug route); agents write all code; the design goals
  (ADR 0025; principle 2, every cache key names its inputs; principle 3, derived caches bounded; principle 5, routing
  tiled at a fixed zoom).
- One engine: `TileRouter`, `RoutingGraphBuilder` and the version 6 graph file. ADR 0049: "version 6 stays"; a new graph
  version, a byte change or z12 files need an amendment and a critic first (T456's format stop). `TiledGraph` requires
  one tile zoom across its files (`TiledGraph.kt:298-301`) and shipped pack graphs are z11.
- The heap: a one-pass build is admitted at `(48 MiB + 300 B x vertices) x 1.5` (`RoutingGraphBuilder.kt:870-884`); an
  index at `(12 MiB + 1.0 x the tiles' bytes) x 1.5` (`PlaceSearch.kt:434-443`; T405's note says the 1.0 weight covers
  the peak about twice); the emulator's heap is 576 MB with about 475 MB free for a build (ADR 0049 Context). One build at
  a time across graphs, indexes and layer B (`HeapGuard.buildTurn`).
- The phone's settle budget: `MAX_SETTLED = 600,000` (`RoutePlanner.kt:568`); a 570 km statewide drive in full detail
  settles 0.5 to 1.2 million (`Router.kt:619`). Today a state-sized area's graph is refused by the heap guard, so such a
  drive goes on end discs and layer B; that refusal is what bounds the detailed search now.
- The cell (ADR 0060, ADR 0079 item 2): `(source, route, z, x >> k, y >> k)` with a tile mask; no cell below z10; vector
  cells 8 by 8 tiles, DEM cells 4 by 4 (`shared/.../areas/Cells.kt:184-200`). So a z14 `osm` cell is one z11 tile and a z13
  one is one z10 tile; a z13 DEM cell is one z11 tile.
- Wants hold every zoom from z8 to their top (`AreaDetail`, `shared/.../areas/AreaOfInterest.kt:352-356`: Full vector to
  z14 and elevation to z15, Medium vector z14 and elevation z13, Less both to z13; Main roads only z7, which is layer B's).
  So every map want holds elevation at z13 wherever it holds cells. A want carries `routing` and `search` flags
  (`shared/.../areas/Want.kt:80-87`).
- ADR 0071: derived data is built on use, never at a start or after a background download. ADR 0079 item 6: used while
  stale, rebuilt at most once per refresh and only where cells changed, a route planned meanwhile carries "Map updated
  since this was built". ADR 0060 as amended: a background refresh over the daily limit goes "a day at a time".
- ADR 0033 §2: routing graphs and indexes are derived data, invalidated by a version or key, never misread; user data is
  not touched here.
- The public source's terms and the fair-use rule (`CLAUDE.md` › Rules): nothing here may fetch more from it, and a
  derived build fetches nothing at all.

## Prior art

none. ADR 0049 settled the build unit (C: one z11 graph tile at a time, version 6 unchanged, after T149's and T169's
survey of BRouter, OsmAnd, Organic Maps and Mapbox, all of which read a prebuilt structure in pieces), ADR 0073 settled
the two layers and their join, and ADR 0079 settled the store the options key on (cells, the union of wants, derived data
per partition). The question left is which square of that store a piece is, which is this project's own geometry.

## Today, in the code

- **Graph.** One file per area, `files/areas/<id>-graph.idx` (`app/routing/AreaRouting.kt:93-95`), built in one pass from
  the area's deepest zoom capped at 14 (`:119-128`, `:152-178`), keyed by the area's id, versions and tile count (`:84`),
  so any change rebuilds it whole; refused areas route on end discs (`:242-259`). The selection adds the graphs of the two
  ends' areas only (`:337-369`). The builder builds the whole graph and splits it into z11 tiles only at encode
  (`shared/.../routing/RoutingGraphBuilder.kt:190-191`, `GraphTiles.kt:227-229`).
- **Elevation on the phone.** The phone builds with `Trips.demSampler()` (`AreaRouting.kt:176`), which is
  `PointRead.sampler(Mode.BEHIND, "route")` (`app/trips/Trips.kt:126`, `:139`): the deepest elevation held at the point up
  to z15 from packs, the tile cache and area cells, with edge blends (`app/terrain/TerrainRead.kt:376-405`), and in
  `BEHIND` mode a fetch of the point's tile wherever the network stores deeper than what answered
  (`PointRule.behindZoom`, `:573-578`). `DemElevation`'s z13 (`routing/Elevation.kt:13-17`) is the devtool's and the
  server's sampler, not the phone's.
- **What caps those fetches** (traced for this revision). They go through T368's queue (`OnlineTiles.fetchBehind`,
  `app/online/OnlineTiles.kt:193-242`): once per tile while in flight or landed, on the map views' lane. ADR 0060's daily
  limit does not apply (it counts background refreshes, not view fetches). With the phone's own sources the network's
  stored elevation depth is `DirectSources.maxZoom`, z12 by default (`DirectSources.kt:359`, `:1256`), so a vertex inside
  a held z13 cell asks nothing (`behindZoom` returns null when the network is not deeper); fetches happen where no
  elevation is held, and stop at the session cap of 300 MB (`DirectSources.notice()`, `:132-136`) except while an area
  download runs, which exempts every source read (`exempt`, `:149-157`). With a server the stored depth is the server's
  `demMaxZoom` (z15 when it declares none, `OnlineTiles.kt:718`) and no session cap applies (`onlineMember` gives a reason
  only offline or in direct mode, `:119-129`): a Medium or Less holding asks z15 tiles under every vertex, up to 256 per
  z11 tile, uncapped. So the critic's figure (about 345,000 tiles for a 1,350-partition holding) holds for a phone with a
  server.
- **The join.** `LongRoutes.of` (`app/routing/LongRoutes.kt:73-79`) returns the local router when both ends' maps have
  one key; when the maps' boxes touch it tries the local router first and the join after `NOT_CONNECTED` or
  `SEARCH_LIMIT`; otherwise straight to `JoinedRouter` (drives only). `AreaRouting.endMap` (`:688-709`) keys an end by its
  area id or its disc, with a box and the tiles that clip layer B (`DetailLayer`, `JoinedRouter.kt:23`).
- **The router already joins many files.** `TiledGraph` takes a list of graph files with one tile zoom
  (`TiledGraph.kt:298-311`) and joins pieces of different files at boundary nodes; `Router.kt:1152` and `:1267` ask for
  the tolerant twin (within `JOIN_M = 2 m`, `TiledGraph.kt:65-82`, `:167`) whenever the two pieces' sources differ. Each
  tile lookup walks every file (`:307`, `:309`); `GraphPieces` is the interface a new reader implements (`:127`). The
  component refusal (`Router.kt:999-1012`) is conclusive only within one source, and within one file only when one part
  never reaches the file's edge; its message names `source.file` (`:1011`). `GraphTileCache` holds 32 MB of pieces
  (`TiledGraph.kt:286`), but a search keeps every piece it touches.
- **Search.** One index per area, `files/areas/<id>-search.idx` (`app/search/PlaceSearch.kt:43-51`), keyed by a fingerprint
  of the tiles present (`app/search/AreaTiles.kt:104-138`); too large, it scans fewer zooms (`PlaceSearch.kt:464`,
  `:520-529`, T405) or is refused; a stale index stays searchable while the new one builds (`:670`); every ready index is
  decoded whole and kept (`:493`, `:577`, `:661`). `SearchIndex.search` runs the one-typo scan inside an index whenever a
  token of four or more letters has no prefix match in that index (`SearchIndex.kt:92-101`); `MultiPackSearch` asks every
  index for the full limit, drops fuzzy hits when any index matched as typed, and lists one name of one kind (or of one
  line-ness across maps) within 1 km once (`shared/.../search/MultiPackSearch.kt:16-47`). The builder merges a line's
  pieces inside one index and places it at a middle vertex (`SearchIndexBuilder.kt:36-41`, `:254-256`). `SearchIndex` is
  read only by `PlaceSearch`, `PackManager`'s cleanup and the devtool's `search`; another version is refused and rebuilt
  (`SearchIndex.kt:253-254`, `PlaceSearch.kt:493-501`).
- **Storage.** `GET /storage` has rows for packs, online tiles, kept tiles, contours and shading, and source data
  (`app/storage/Storage.kt:187-225`); no row counts `files/areas/*-graph.idx`, `*-search.idx`, `files/routing/` or
  `files/search/`.
- **The ledger holds no bytes per cell** (`shared/.../areas/CellLedgerFormat.kt`); `WantUnion.bytes` is an estimate from
  tile counts (`WantUnion.kt:83-84`).

## Measured and estimated figures used below

From the record: Rainier's pack graph is 312,356 bytes over 20 z11 tiles (ADR 0049; about 16 KB a tile); T432 built a
70-tile Rainier area in 4.1 s at a 70 MB peak on the emulator (`docs/PLANNING.md`, 2026-12-02), with 2 dead ends in 678
tile-border nodes, a figure for borders inside one build joined by the builder's 1 m snap; `rainier-park` holds about
106 routable vertices a z14 tile (`AreaRouting.kt:392-395`); a Greenwich test set of 90 z14 tiles held about 4,800
vertices a tile (432,000) and another of 122 tiles gave a 1.42 MB index at 207 KB of unpacked tile a tile
(`docs/PLANNING.md:322`; T405 in `PlaceSearch.kt:446-456`), both larger than the 56 tiles the public `greenwich` box holds;
rural tiles near Paradise are about 4.5 KB with 0.3 KB of index each (T405); T76 measured the Rainier pack at 3.45 MB in
memory for 57,826 vertices (about 60 bytes a vertex). Tile counts from `areas.json` boxes (computed, reproduced by the
critic): `rainier` 6 z11 tiles and 110 z14 tiles, one z8 tile; `rainier-park` 12 and 396, one z8; `greenwich` 4 and 56,
two z8 (it straddles the meridian); a city-sized box at `greenwich`'s latitude and density (0.8 by 0.42 degrees,
synthetic) 25 and 1,184, four z8; a state-sized box (8 by 3.5 degrees at 47 degrees north, synthetic) 1,350 and 84,960,
thirty z8.

The critic's measurements over the public vector tiles in the main checkout's cache (method in the review):
- **Border crossings built from each side alone**: 807 `transportation` crossings over 325 pairs of adjacent z14 tiles;
  60% at the identical position, 79% within E6 rounding, **100% within 1 m**, none unmatched, none over 2 m. Not
  measured: z13 pairs, a z13 side against a z14 side, dense city pairs, two content versions across one border.
- **What z13 carries of z14** (67 z13 tiles with all four z14 children): `minor` 99%, `tertiary` 99%, `path/path` 84%,
  `path/footway` 83%, `service` 66%, `track` 60%, `path/cycleway` 51%, `path/steps` 34%; in the one qualifying tile inside
  the public `rainier` box, z13 carries 1 of 7 paths, 25% of their length.

| Unit | Rural (Rainier density) | Dense (Greenwich density) |
|---|---|---|
| One z11 partition, full cell of 64 z14 tiles | about 6,800 vertices; estimate 78 MB to build; about 4 s; about 16 KB on disk; about 0.4 MB in memory | about 307,000 vertices; estimate 214 MB to build; file 1.5 to 3 MB; about 18 MB in memory (**all wait on T456**) |
| The city box in one pass (1,184 tiles) | not applicable | about 5.7 million vertices; estimate over 2.6 GB: refused |
| One z8 shard, full (4,096 z14 tiles plus z12, z10) | about 18 MB of tiles; estimate 46 MB; index about 1.3 MB | about 850 MB of tiles; estimate 1.3 GB: **does not fit** |
| One z9 shard, full (1,024 z14 tiles) | about 5 MB; estimate 25 MB | about 212 MB; estimate 336 MB: fits only with little else held |
| One z10 shard, full (256 z14 tiles) | about 1 MB; estimate 20 MB | about 53 MB; estimate 98 MB |

The dense rows are estimates from the formulas above with T405's, T377's and T76's per-tile figures; T456 measures the
densest z11 tile of T149's city pack and ADR 0049's 3 degree box, and the partition rows are corrected from its report.
The dense z8 row is the finding that shapes option B's search half: a fixed z8 shard over a city does not fit.

## Options

### A. The partition is a want's cell set

Each want with `routing` has one graph file and each want with `search` one index, keyed by its local id and by the
versions of its cells (T444b1's draft rule: "one want's cell set at the map route at the depths the graph or the index
reads"). With T456's builder the file is built a z11 body at a time, so a large want's graph no longer meets the one-pass
limit; a changed cell rebuilds its bodies and the file is rewritten around them. The index stays one per want.
- **Border exactness.** Inside a want, T456's border table and the builder's own snap (the only join measured on tile
  areas). Between two wants, the router's tolerant twins across files (the critic's measurement: all within 1 m). A route
  reads only the wants whose files the selection adds: today the two ends' (`AreaRouting.kt:357-367`), and
  `LongRoutes` tries one router over both ends' maps when their boxes touch; a third want lying between two that do not
  touch is not read unless the selection learns to add every want along the way.
- **Overlap.** A cell held by two wants is built, stored and loaded twice; `TiledGraph` gets two pieces at one tile and
  joins them by twins, which is correct but doubles the search's work there, so a precedence among wants is needed. A
  "Keep offline around here" circle inside a drawn state builds its 6 to 12 partitions twice (seconds to a minute rural).
- **Long routes.** Unchanged: an end has "a map" with a key and a box, so `LongRoutes` works as it does today; a
  state-sized want's graph, no longer refused, raises objection 2's settle question for A too.
- **Files and sizes.** One graph and one index per want: Rainier 2 files (about 0.1 MB graph); the city box 2 files, the
  graph about 25 bodies (**sizes wait on T456**), the index estimate about 386 MB (fits only on an empty heap, otherwise
  fewer zooms); the state box 2 files, its index past any phone heap (T405's fewer zooms: it finds fewer places, as
  today).
- **Merge in `MultiPackSearch`.** N = the number of wants (tens), as today.
- **Staleness while a rebuild runs.** The graph: the old file is used until the rewritten one is renamed over it; the
  index: the whole want's index rebuilds (minutes for a state), the old one searchable meanwhile.
- **A want shallower than z14.** Its graph from its deepest zoom, as today; the question does not arise per want.
- **Edit shape and removal.** A changed shape changes the want's cell set: its graph and index are rebuilt for the new
  cells; a removed want deletes its two files.
- **Settings.** None (each limit is the heap's or the data's, ADR 0044).
- Exit cost: low. Both files are derived; moving to B later deletes them and rewrites the keying in `AreaRouting.kt` and
  `PlaceSearch.kt`.
- Moving parts: per-want file naming by local id; a precedence between overlapping wants' graphs; a selection that adds
  the wants along a route; T405's fewer-zooms path kept.

### B. The partition is a fixed square of the store, shared by every want

**The graph per z11 tile.** One partition per z11 tile in which some want with `routing` holds a cell; at z14 that is
exactly one `osm` cell. Each partition is its own version 6 file with one tile entry (`GraphTileFile.encode(source, zoom,
tiles)` takes a list, `GraphTiles.kt:229`; no byte change), `files/routing/partitions/<x>-<y>-graph.idx`, built by T456's
per-partition entry from the tiles held in that square alone. An empty partition (water, ice) writes a file with no tile
entry, so it is not rebuilt at every use. Precedence at a tile: a pack's graph, then the partition. A pack that
satisfies a want leaves no held cell under it (ADR 0079 item 4), so no partition is built there.
- **What it is built from** (objections 1 and 14). Vector: the tiles of the routing wants' masks ORed (wants with
  `routing` off add nothing), at the build zoom of "A want shallower than z14" below. Elevation: a **partition sampler**,
  held only, at one fixed zoom, z13, which every map want holds wherever it holds cells: the z13 DEM cell under the
  partition (the same square); where the store holds no z13 DEM cell there, the deepest pack covering the partition read
  at z13; else the held ancestor cells (z12, then z11 and z10); else no elevation (flat costs, as a build with no sampler).
  It never reads the tile cache, never runs in `BEHIND` mode and starts no fetch; it is `DemElevation`'s zoom, so a phone
  partition and a devtool or server build of the same tiles agree (`DemElevation` defaults to z13, "plenty for grades
  along a trail", `routing/Elevation.kt:13-17`). The cost: a Full want's
  climb figures come from z13 rather than z15 (a change of figures on the route card, listed in T457's report, ADR 0031).
- **Its key** (the header's fingerprint): the builder's version, the build zoom, every (source, cell, mask, version)
  read, and the elevation input (the DEM cell and its version, or the pack's name and build, or the ancestor cells).
  Two builds of one partition from one key give identical bytes (T457's Done-when; `PointRead`'s `behind.route` counter
  does not move during a build).
- **Reading.** A new `GraphPieces` implementation (`PartitionPieces`) over the partition directory opens the one file at a
  tile on demand, so a lookup is one file whatever the holding's size (instead of `TiledGraph`'s walk over every file);
  packs' graphs stay in a `TiledGraph` beside it. It knows which held partitions are not built yet or were refused, and
  records each one a search touched (a **hole**).
- **Borders: the tolerant join by design** (objection 3). Partitions are built apart, so every border between two
  partitions is joined by the router's tolerant twin (the pieces' sources differ, `Router.kt:1152`), never by one build's
  snap. The requirement on T456's per-partition entry: lines clipped at the z11 border (a z14 tile border) from the
  partition's own tiles, no snap across it, component labels and open flags computed for the partition alone. The
  critic's sample puts every crossing within 1 m; what is not measured (a dense city, a z13 side against a z14 side, two
  content versions) T456 reports: border nodes with no twin, with a twin over 1 m, and with more than one candidate
  within 2 m, for Greenwich and Rainier built as separate partitions. A route across a border is therefore judged by its
  edge sequence and a length within 0.5% of the one-pass route, not by identity. Adjacent downloads route across their
  shared border, since nothing is per want.

**The join under partitions** (objection 2; ADR 0073's join, unchanged in its search, given ends to work on).
- **An end's map.** The partitions an end's disc reaches, with today's disc rule (R = 5 km, doubled up to 40 km while it
  reaches no primary-or-larger road): key `parts:` and the end's partition, box the reached partitions' box, the
  `DetailLayer` over `PartitionPieces` restricted to them with their held tiles at the build zoom (which clip B). A pack
  end keeps today's `pack:` map.
- **Which search runs.** Walking, cycling and every mode but drive: the local search over the partition store, bounded by
  `MAX_SETTLED`, as today ("only a drive crosses on B"). A drive: when the ends lie more than `DIRECT_JOIN_KM` apart (crow
  line; a starting figure of 100 km, set from T456's settle counts, below) it goes straight to the join over the two
  ends' maps and B; otherwise the local search first, and the join when that ends in `SEARCH_LIMIT`, `NOT_CONNECTED`, a
  hole, or the byte budget below. So a statewide drive never asks the detailed search for more than it can settle, and
  "no want is too large to route" holds in the form ADR 0073 gives it: detailed near the ends, major roads between.
- **Bounds at route time** (objection 9). One search holds at most a byte budget of pieces (`approxBytes`, a starting
  figure of 128 MB, set from T456's in-memory size of a dense partition; past it, `SEARCH_LIMIT`, so a drive joins), on
  top of the settle budget; `GraphTileCache` keeps its 32 MB between searches.
- **A hole in the middle.** A drive crosses it on B (the join, above). Any other mode fails with the holes named: still
  being built ("Part of the map between here and there is still being prepared for routes: 3 of 12 pieces. Keep the app
  open and try again.") or refused ("Part of the map between here and there needs more memory than this phone has free
  now. Close other apps and try again."; new strings, ADR 0031), and the holes go on the build queue (stage 2, below). A
  refused partition at an end routes that end on today's disc. ADR 0049 C's refusal sentence ("a smaller area or a
  server-built pack lifts it") loses "a smaller area", which no longer helps: a pack with a shipped graph is the lever.
- **Where it lives.** `RoutePlanner.kt`, `LongRoutes.kt` and `AreaRouting.kt` in T457's Owns; T457's Done-when: a drive
  across a held state-sized box (or ADR 0049's 3 degree box as partitions in the devtool, if the emulator cannot hold the
  state) with only the ends' partitions built returns a joined route within the plan's wait; the same drive with every
  partition built returns a route, not the limit.
- **Building** (objection 5; ADR 0071, on use only). Stage 1: the ends' maps' partitions, within the plan's wait. Stage 2:
  the holes a planned route met (its corridor), in the order met, while the route card is open, with the card's progress
  ("Preparing routes: 4 of 9 pieces"), stopped when the card closes. Nothing else this wave: the rest of the holding is
  not built ahead; build-ahead after a download would be an amendment of ADR 0071 with visible progress and a pause, and
  with the join a drive needs only stage 1. A build asked by a use (a route's end, a search shard the user is typing
  against) takes the heap guard's turn ahead of any stage 2 item; the queue yields between partitions.
- **The component refusal** (objection 18). With one-tile files the fast refusal survives only for a part closed inside
  one z11 tile; ends on two networks otherwise fail by a full search to the settle budget (then, for a drive, the join).
  T457 reports how often that happens on the tour; a store-wide component table (labels per partition, merged across
  borders by the twins) is its own task, numbered by the coordinator. `separate()`'s message names a place, not
  `source.file` ("the start's part stays inside the map near the start"; T457 rewords it in `shared`, or gives a
  partition source a display name).

**Search per z8 shard, split by bytes.** A shard is a z8 tile holding cells of a want with `search`; it scans the zooms
`SearchIndexBuilder.zoomsFor` gives for each depth held in it (z10, z12, z14; z9, z11, z13 where only a Less want holds;
`SearchIndexBuilder.kt:242-245`). One overview shard holds the z6 and z7 tiles held (the roads rows' z7 names search lost
in waves 53 and 54). The cache's index stays its own partition, the cells outside every want (T439). Files
`files/search/shards/<z>-<x>-<y>-search.idx` and `files/search/shards/overview-search.idx`.
- **The split rule** (objection 7). Because a full z8 shard over a city does not fit (the table), a shard whose held
  tiles' bytes pass a budget splits into its four z9 children, and those into z10, the floor. Hysteresis: split above the
  budget, merge four children back only when their sum falls under half of it, so one refreshed tile does not flap a
  shard. At the floor a z10 shard still over the budget keeps T405's fewer-zooms path for that shard alone (it finds
  the larger places there, as today), so nothing is refused outright. The budget: a starting figure of 64 MB of unpacked
  tiles, set by T458 after it re-measures the estimate's weight against the real peak (T405's note: about half). The
  bytes are the store's tile file sizes per cell, read by the phone and passed to T460's planner as an input (the ledger
  holds no bytes; `WantUnion.bytes` is an estimate).
- **Border exactness.** A point near a shard border sits in the neighbouring tiles' buffers, so both shards index it at
  the same position and the 1 km rule lists it once. A line (a river, a trail, a road) crossing a border becomes one entry
  in each shard, placed at each part's middle vertex, often more than 1 km apart: listed twice. Fix: an entry keeps its
  cluster's box (`SearchIndex` version 2), and `MultiPackSearch` treats two line entries of one folded name and family
  from different shards as one when their boxes lie within the builder's line link distance. This also fixes the same
  duplicate between two adjacent areas today. Version 2's reader accepts version 1 (an entry with no box is a point), so
  packs' and the cache's indexes keep their files until their own rebuild (objection 13); v0.1.54 refuses a version 2
  file by version and rebuilds its own, and never reads `files/search/shards/`.
- **The merge** (objection 8). `MultiPackSearch` asks each shard for exact and prefix matches first and runs the one-typo
  pass only when no shard answered (a `fuzzy` parameter on `SearchIndex.search`; both in `shared`, in T460's Owns).
  Without that, every shard that does not hold the name walks every token on every keystroke past the fourth, which is
  the whole holding's tokens per query. With it, the added cost is N lookups and a sort of up to N x 20 hits. T460 times
  N = 1,000 synthetic shards on the JVM with the query present in one of them (under 50 ms a query); T458 times the same
  on the emulator (under 100 ms); over either, a bound-based skip of far shards.
- **Resident memory** (objection 6). Shards are decoded on demand and kept in an LRU by decoded bytes, a resident budget
  of 64 MB to start (the city box's four shards are about 58 MB). Each shard carries a small prefix summary built with it
  (a derived side file, `<shard>-search.sum`, kept resident for every shard), so a query loads only the shards that can
  answer, nearest the query's centre first; when those exceed the budget they are loaded in turn and dropped, within a
  time budget, and a list cut short says so ("More places may match farther away"; a new string, ADR 0031). T458 reports
  resident bytes for the city box and the summaries' total size. A shard build is admitted against the spare heap after
  the resident shards, so the budget also protects a dense partition build.
- **A hit's name.** A hit names the want whose shape holds it (the smallest, as `PlaceSearch.areaAt` names an area
  today), never a shard; the wording is unchanged.

**Shared by both halves.**
- **Files and sizes.** Rainier 6 partitions (about 16 KB each) and 1 shard; `rainier-park` 12 and 1; `greenwich` 4
  partial partitions (about 14 tiles each) and 2 shards; the city box 25 partitions (the full ones 1.5 to 3 MB, **waits on
  T456**) and 4 shards (about 61 MB of tiles each, just under the budget; a metro filling whole z8 tiles splits towards
  z10); the state box 1,350 and about 30. The partition count is a sixty-fourth of the z14 tiles, which the store already
  keeps one file each.
- **Bounded** (objection 17). The pieces are bounded by the held cells, not by a cap: the graph about 0.3 to 0.6% of the
  tiles' bytes (ADR 0049's figures), the index about 7 to 24% (T405's). They are counted in a new Storage row, "Route
  network and place index" (derived, with Clear: deleted and rebuilt on use), with `app/storage/Storage.kt` in one task's
  Owns line (the coordinator's choice). No separate cap or LRU on disk: evicting a held cell's piece only defers its
  rebuild to the next use (ADR 0025 principle 3 read for derived data of held cells; the resident memory has its LRU).
- **Staleness under "a day at a time"** (objection 11; ADR 0079 item 6 restated per piece). A changed cell dirties its
  pieces (one partition, four for a z13 cell under the shallow rule below; one shard). A dirty piece is used stale and
  rebuilt on its next use at most once a calendar day, or at once after a refresh the user tapped; a route planned on a
  stale piece carries "Map updated since this was built". Pieces are built only on use, so a day's rebuild work is the
  pieces that day's routes and searches touch, not the holding. Worked row, the state box with a seventh of its vector
  cells refreshed a day: about 193 of 1,350 partitions dirty a day, of which a drive rebuilds the few its ends reach (1 to
  4 each, about 4 s rural each) and a walking route its corridor; nearly all 30 shards are dirty every day (a z8 shard
  holds 64 z14 cells; the chance none moved is about 1 in 20,000), each rebuilt at most once a day when a query asks it
  (a rural shard is about 18 MB of tiles; its build time **waits on T458**). T443i's ranker, if it groups a shard's cells
  within one priority class, makes a shard's cells move on the same day (a suggestion for its entry, not a requirement).
- **Edit shape and removal** (objection 15). No act on derived data: a cell the union releases loses its partition and
  shard file at the next sweep, which compares the directories with the held routing and search cells. The sweep runs
  only on a complete union: it skips when the wants file failed to read or any want is kept opaque (ADR 0079 item 1); it
  runs after the first frame on the routing and search workers, never at a start without a screen.
- **Settings.** None: the partition is the store's geometry, the split budget and the resident budget the heap's
  (ADR 0044).
- Exit cost: medium (objection 16). Every file is derived and version 6 is unchanged, but leaving B is rebuilding A: the
  per-want states, sweeps and status fields T457 and T458 remove, T405's general path, and the join's end maps, a wave's
  phone lane; plus reverting `MultiPackSearch`'s line rule and the index version (a rebuild).
- Moving parts: the partition directory and its sweep; the partition sampler; the dirty set from the ledger's versions
  (T443b, T443c); `PartitionPieces` with its holes; the join's end maps and `DIRECT_JOIN_KM`; the two-stage build queue;
  the shard planner with its split rule and hysteresis (T460); the shard summaries and resident LRU; `SearchIndex` version
  2 and the cross-shard line merge; the two-pass merge; a hit's want name; the upgrade sweep (below).

### C. Graphs built by a server for each want

The phone sends a want's cell set to its server, which builds the graph (and could build the index) from its packs or
the public source and serves it as derived data, as ADR 0049's B does for packs.
- **Border exactness.** Exact inside a want (one server build); between wants, as A.
- **Files and sizes.** As A, built on the server; no phone heap limit for the build.
- **Merge in `MultiPackSearch`.** As A.
- **Staleness while a rebuild runs.** The server rebuilds on a refresh; the phone fetches the new file and uses the old
  one meanwhile; a want refreshed with no server keeps its stale graph.
- **A want shallower than z14.** As A, on the server.
- **What it misses.** Every want with no server (direct mode, ADR 0073's usual case), imports and peers still need A or B
  on the phone, so it adds a path rather than replacing one. For tile wants drawn from the public source the server would
  fetch tiles in bulk on users' behalf, against the fair-use rule. ADR 0049 rejected it as F ("online routing, out of scope
  until corridors route offline").
- **Settings.** None.
- Exit cost: medium. A server route and its job, a phone download kind, and the catalogue fields for it, each kept a wave
  for older phones.
- Moving parts: a server build endpoint and queue, a phone job per want, version and fingerprint checks as T189's, and
  A or B for every phone without a server.

## The two added questions (critic's 3 of round 2)

**What a want shallower than z14 gets.** Under B, three answers.
- (i) No layer A: the want routes on end discs and layer B, said on its row with today's "routes plan near their ends"
  line. A Less-detail area routes on its own graph today (`AreaRouting.kt:119-128`), so this removes a working flow
  (ADR 0031: flagged). Rejected: it removes a flow for no gain.
- (ii) The draft's rule: one build zoom per partition, the shallowest top zoom among the routing wants touching it.
  **Rejected after the critic (objection 4):** adding a Less state turns every Full or Medium partition under it into a
  z13 build, and z13 carries 84% of path length, 60% of track and 34% of steps (25% of the paths in the measured Rainier
  tile), so adding a want makes another want's routing worse and rebuilds its partitions.
- (iii) **Recommended: monotone, two pieces where depths mix.** A partition with z14 tiles held has a z14 piece from them
  (the routing wants' masks ORed). Where the partition also holds z13 tiles outside that coverage (a Less want's), a z13
  piece is built from those z13 tiles cut to the z14 squares no held z14 tile covers (the builder already clips a tile's
  lines to a square; here the square is a z14 tile's), its file `<x>-<y>-z13-graph.idx` beside the z14 one. The two join
  at the cut by the tolerant twin. A partition held only at z13 has the z13 piece alone (one z13 cell feeds four
  partitions and dirties four). Adding a Less want never changes a route between two points inside a Full want (T457's
  test). Two things T456 states before T457 builds it: how the cut piece marks boundary nodes on z14 borders without a
  byte change (`GraphTileCache.get` sets `joinZoom = max(source.zoom, tileZoom)`, so a z13 header alone would not), or
  that it meets the format stop; and the z13-to-z14 crossing distances (the critic measured only z14 pairs). If the cut
  needs a byte change, the fallback is the deepest zoom per partition with the z13-only part of a mixed partition on
  discs and B, which is monotone for the deeper want only; that choice goes to the owner with T456's figures.
  Nothing below z13 gets A: the only shallower wants are Main roads only (z7), which are layer B's.

Search has no such question: a shard is keyed by its z8 tile whatever depth it holds, and scans each depth's zooms.

**What an upgrade does with the per-area files.** Under B (and with renamed files under A):
- **Who deletes, and when** (objection 12). An idempotent delete of `files/areas/*-graph.idx`, `*-search.idx` and their
  `.tmp` files whenever the partition sweep runs (after the first frame, on the routing and search workers; deleting is
  not building, so ADR 0071 holds). No done marker: after a downgrade and an upgrade, the files v0.1.54 built are deleted
  again. Today's sweeps keyed by area id (`AreaRouting.kt:397-406`, `PlaceSearch.kt:385-402`) go with them.
  `files/search/viewed-earlier-search.idx` and B's `files/routing/roads-z7-graph.idx` stay.
- **How the bytes are read.** No `GET /storage` row counts these files today (`Storage.kt:187-225`), so T457's and T458's
  "bytes read in `GET /storage`" cannot be met as written. Recommended: a `legacy` block in `GET /route/status` and
  `GET /search/status` (files and bytes found, deleted, when; in the owned `RouteRoutes.kt` and `SearchRoutes.kt`), and
  the Storage row above for the partitions and shards.
- **What else rebuilds.** Nothing on the graph side (version 6 unchanged). Search: shards are new; packs' and the cache's
  version 1 indexes stay readable (objection 13); nothing is rebuilt for the version alone.
- **A downgrade.** v0.1.54 finds no per-area files and rebuilds its own on use; it never reads or deletes the partition
  and shard directories, whose bytes stay until the next upgrade reuses them where their keys still match.

## Recommendation

**B, with the partition sampler, the join under partitions, the monotone shallow rule (iii), the two-stage build queue,
the shard split with hysteresis, the resident budget and the two-pass merge; the upgrade deletes the per-area files
idempotently.** It is the only option where the work and the files follow the store rather than the wants: overlapping
wants cost their overlap once, as ADR 0079 item 2 asks of the tiles; every piece is bounded by the store's geometry; a
long drive crosses on layer B, so the detailed search stays within its settle budget; a changed cell rebuilds one
partition and one shard, on use; it needs no format change to the graph and works with no server (C serves only phones
that have one). It agrees with ADR 0025 principle 5. The critic's measurement removes the largest technical doubt:
sides built apart join through the tolerant twin the router already uses, all within 1 m in 807 crossings. Its costs are
moving parts on the phone (listed above) and separate-file costs (tolerant joins at every partition border, a slower
refusal of disconnected ends).

Changed from the draft: elevation is the partition sampler (held, z13, no fetch), not the phone's point read; the join
under partitions is new and B is no longer "unchanged"; the border join is the tolerant one, not exact; (iii) replaces
(ii); the build queue's third stage is cut; search gains hysteresis, a floor, a resident budget, summaries and a two-pass
merge; the index reader accepts version 1; the upgrade marker goes; the exit cost is medium.

**Order.** T456's entry is amended first (below) and it reports the densest partition, the in-memory size, the border
and seam statistics and the settle counts; then T460 plans shards with the split rule and the two-pass merge; then T457
and T458 on the phone, in that order. If the wave must cut, search by shards (T458, T460) is the part to move below the
cut line, keeping per-want indexes one more wave: nothing else on the board depends on it and its design has the most
open figures (the critic's view, taken).

## What would change this recommendation

- T456's densest z11 partition does not fit the emulator's free heap (its build estimate over 475 MB): the partition
  becomes smaller, which `TiledGraph`'s one tile zoom, the shipped z11 pack graphs and T456's format stop all forbid
  without an amendment of ADR 0049 and a critic; the work stops for it (objection 10). The fallback to write then: four
  quarter files that each carry one z11 tile entry and join at z12 borders through `joinZoom`.
- T456's separately built partitions leave more than 1 border node in 200 with no twin within 2 m, or more than 1 in 200
  with two candidates within 2 m (Greenwich, Rainier): B builds a cell's neighbours' border bands together (a changed
  cell then dirties up to eight neighbours), or falls back to A with T456's staged build per want.
- T456's settle counts over ADR 0049's 3 degree box put a 100 km drive over 600,000 settles: `DIRECT_JOIN_KM` is set
  lower; if a 25 km drive does, the local search for drives is dropped in favour of the join.
- T460's 1,000 synthetic shards take over 50 ms a query on the JVM, or T458's over 100 ms on the emulator: shards grow
  (z7) or far shards are skipped by a bound.
- T457's drive across the state box with only the ends built does not return within the plan's wait: the end maps
  shrink (the disc's 40 km cap lowered) or stage 1 builds only the end's own partition first.
- A z13 piece beside a z14 piece leaves more than 1 seam node in 50 with no twin (T456's z13-to-z14 figures, T457's
  Less-detail line): the cut piece is dropped and the owner chooses between (ii) and the deepest-zoom fallback of (iii).
- Listing the partition directory at a start costs more than 50 ms on the emulator (T457 measures): the partitions move
  into one container file per z8 tile.

## Claims to verify

Checked by the critic (`0081-critic-review.md`, Claims to verify; rows 1 to 10):
- A z14 `osm` cell is one z11 tile and a z13 DEM cell one z11 tile: holds.
- A one-tile version 6 file is valid and needs no byte change: holds (a z13-built piece has boundary nodes on z13 borders
  only, which matters for (iii)'s cut piece).
- `TiledGraph` joins across files exactly first, then within 2 m, and walks every file per lookup; the component refusal
  is conclusive only inside one file: holds, and every cross-partition join is a tolerant one.
- The phone's graph builds sample elevation at z13: **false**; corrected above (Today, in the code; the partition
  sampler).
- The selection adds only the ends' areas' graphs: holds.
- A line crossing two indexes is listed twice beyond 1 km: holds from the code, not measured.
- The dense shard figures and the full z8 shard over a city not fitting: hold.
- No `GET /storage` row counts per-area files: holds.
- Less-detail areas route on their own z13 graph: holds; public z13 tiles carry the paths a trail route needs: **false
  as worded** (the measurement above); (iii) answers it.
- Traced for this revision: T368's queue and the daily limit against the sampler's fetches (Today, in the code).
- Still open: the partition sizes, times, in-memory size and the densest tile, the border and seam statistics, the
  settle counts (**waiting on T456**); a shard's build time, the estimate's weight, resident bytes (**waiting on T458**).

## Critic's objections and responses

The review is `0081-critic-review.md` (2026-12-05, read at 40c9d2c8). Every objection is taken; none is rejected.

1. **(Blocking) The partition build's elevation is not z13, its key is incomplete, and build-along could bulk-fetch.**
   Accepted. Traced: in direct mode the network stores z12 by default, so held z13 cells ask nothing and fetches happen
   only where no elevation is held, capped by the 300 MB session cap except during a download; with a server the stored
   depth is z15 and nothing caps it; ADR 0060's daily limit never applies. Resolution: the partition sampler (held only,
   z13, then a pack at z13, then ancestors; never the cache, never `BEHIND`, no fetch) and a key naming exactly those
   inputs; T457's Done-when gains the `behind.route` counter and identical bytes from two builds.
2. **(Blocking) "B unchanged" is false; long routes have no path to layer B and the detailed search is unbounded.**
   Accepted. Resolution: "The join under partitions": an end's map is the partitions its disc reaches; drives over
   `DIRECT_JOIN_KM` (100 km to start, set from T456's settle counts) go straight to the join, shorter drives search
   locally first and join on `SEARCH_LIMIT`, `NOT_CONNECTED`, a hole or the byte budget; other modes stay local within
   `MAX_SETTLED`; `RoutePlanner.kt` and `LongRoutes.kt` join T457's Owns, with the state-box Done-when.
3. **(Serious) Border exactness is asserted and measured otherwise.** Accepted. The cross-partition join is the tolerant
   twin by design; "exact" and "the 2 m tolerance is never used" are gone; T456 reports twin statistics; a route across a
   border is judged by edge sequence and length within 0.5%; a trigger is set at 1 in 200.
4. **(Serious) Rule (ii) makes one want's routing worse when another is added.** Accepted with change: (iii), two pieces
   where depths mix, monotone; (ii) kept as rejected with the critic's z13 figures; the cut piece's boundary marking and
   the z13-to-z14 seam are T456's to report, with a fallback that goes to the owner only if the cut needs a byte change.
5. **(Serious) The third build-along stage is not "on use" and has no place in the heap guard's turn.** Accepted: the
   third stage is cut; stage 2 is the planned route's holes while the card is open, with progress; a use-asked build
   takes the turn ahead of any queued item; build-ahead would be an amendment of ADR 0071, not this wave.
6. **(Serious) Search memory moves to the query, unbounded.** Accepted: a resident LRU of 64 MB to start, per-shard
   prefix summaries so only answering shards load, nearest first, a cut-short list that says so; T458 reports resident
   bytes.
7. **(Serious) The split rule flaps, has no floor behaviour, and needs bytes the planner lacks.** Accepted: hysteresis
   (merge below half the budget); a floor shard keeps T405's fewer zooms; the budget set after T458 re-measures the
   weight; bytes are the store's tile sizes per cell passed to T460 (the ledger holds none, verified).
8. **(Serious) The merge cost is misdescribed; the test cannot run where stated.** Accepted: the fuzzy pass runs only
   when no shard answered (`MultiPackSearch` and `SearchIndex` in T460's Owns); N = 1,000 timed on the JVM in T460 and on
   the emulator in T458, with figures.
9. **(Serious) Dense partitions at route time; a refused partition mid-route.** Accepted: a per-search byte budget (128 MB
   to start, from T456's in-memory size); a hole mid-route is crossed on B for a drive and named for other modes, with
   the pack as the lever; ADR 0049 C's "a smaller area" goes from the refusal sentence.
10. **(Serious) T456's entry does not build what B needs; the z12 fallback is not "still B".** Accepted: T456's entry is
    amended before it launches (below); the smaller-partition fallback stops for an amendment and a critic.
11. **(Serious) "At most once per refresh" has no meaning for shared pieces under a day-at-a-time refresh.** Accepted:
    restated per piece (stale, rebuilt on use at most once a calendar day, or at once after a tapped refresh) with the
    state box's worked row; shard build time waits on T458.
12. **(Minor) The upgrade marker strands files after a downgrade.** Accepted: no marker; an idempotent delete at every
    partition sweep.
13. **(Minor) Index version 2 under-described.** Accepted with change: version 2's reader accepts version 1, so packs'
    and the cache's indexes are not rebuilt for the version; the downgrade path stated.
14. **(Minor) Which tiles and which key are loose.** Accepted: the routing wants' masks ORed; the key lists every
    (source, cell, mask, version) and the elevation input; an empty partition writes a file with no tile entry.
15. **(Minor) The sweep can delete what it should keep.** Accepted: complete union only, skipped when a want is opaque or
    the wants file failed to read; after the first frame, never at a start without a screen.
16. **(Minor) Exit cost and triggers that cannot fail.** Accepted: exit cost medium with its parts; every trigger has a
    figure and the task that reads it.
17. **(Minor) "Settings: none" against ADR 0025 principle 3.** Accepted with change: bounded as a share of held tiles,
    counted in the new Storage row with Clear; no disk cap, since evicting a held cell's piece only defers its rebuild;
    resident memory has its LRU.
18. **(Minor) The component refusal is lost nearly everywhere; a file name reaches the user.** Accepted: the cost stated
    in full; `separate()`'s message names a place; the store-wide component table becomes its own task.
19. **(Minor) Small corrections.** Accepted: T432's figure is a one-build figure; T456 is not yet launched; A's route
    line mentions `LongRoutes`' one router over touching maps; the Greenwich tile sets are named.

## For adoption (the coordinator's)

- **ADR 0079, item 6, amended:** the partition is the z11 tile for the graph (one file per held z11 tile, a second z13
  piece where depths mix, rule (iii)) and the z8 shard split to z10 by bytes with hysteresis for search, plus one
  overview shard; shared by every want; a piece is used stale and rebuilt on use at most once a calendar day or after a
  tapped refresh; partitions build from held data only, elevation by the partition sampler, and start no fetch.
- **ADR 0073, amended:** layer A is per partition, not per area; an end's map is the partitions its disc reaches; a
  drive over `DIRECT_JOIN_KM` goes straight to the join, a shorter one joins after the local search fails, hits a hole
  or the byte budget; a hole mid-route is crossed on B for a drive and named otherwise; ADR 0049 C's refusal sentence
  drops "a smaller area".
- **Task entries before launch:** T456 gains a per-partition entry point (one partition from its own tiles, own-side
  borders, labels and open flags for the partition alone; a test that two partitions built apart, in both orders, give
  the same bytes and route across their border by the tolerant twin), the twin and seam statistics, a dense partition's
  in-memory `approxBytes`, the settle counts over ADR 0049's 3 degree box at 25, 50, 100 and 150 km, and (iii)'s cut-piece
  question under its format stop; its Greenwich criterion holds inside one build only. T457 takes the partition sampler,
  the join under partitions (`RoutePlanner.kt`, `LongRoutes.kt` in Owns; the state-box Done-when), rule (iii), the
  two-stage queue, the hole strings, `separate()`'s wording (a `shared` file in its Owns or T456's), the identical-bytes
  and `behind.route` checks, and the Storage row if the coordinator gives it `Storage.kt`; "B unchanged" goes. T458 takes
  the resident LRU and summaries, the floor's fewer zooms (T405's path retires except there), the weight re-measure, the
  emulator merge timing, and the status-route `legacy` block in place of "bytes read in `GET /storage`". T460 takes the
  split with hysteresis and bytes per cell as input (in place of "the shard zoom a parameter"), the two-pass merge
  (`MultiPackSearch.kt`, `SearchIndex.kt` in Owns), version 2 reading version 1 if it is the task that bumps the version,
  and the JVM timing of N = 1,000; its Done-when's "z8 and z9 both planned" becomes "a dense shard splits, a refreshed one
  does not flap, a floor shard is marked fewer-zooms".
