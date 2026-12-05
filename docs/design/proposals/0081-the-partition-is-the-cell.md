# 0081. The partition is the cell: the routing graph and the search index shared across wants

Date: 2026-12-05
Status: draft

## Question

ADR 0079 item 6 keys ADR 0073's layer A graph and the search rows "by the cell set of their partition", and leaves the
partition undefined; its amendment of 2026-12-05 says "the partition is the cell" because a z14 vector cell is exactly one
z11 graph tile. This proposal settles what the partition is for the graph and for search, whether layer A stays per area
(per want), what a want shallower than z14 gets, and what the upgrade does with today's per-area graph and search files.
It is needed now because T457 (the graph on the phone), T458 (search on the phone) and T460 (the shard planner, pure) are
written against it and wait on its adoption, and T456 (ADR 0049's C in `shared` and the devtool) is building the unit it
rests on. In ten years the answer should read as derived data that follows the store: every held cell routes and is found,
whichever want asked for it, each piece rebuilt alone when its cell changes, with no limit that grows with a want's size.

## Constraints that matter here

- Platforms: JVM and Android now, iOS later (`shared` commonMain stays pure Kotlin); permissive licences only; offline
  first; every feature agent-drivable (a devtool command or a debug route); agents write all code; the design goals
  (ADR 0025).
- One engine: `TileRouter`, `RoutingGraphBuilder` and the version 6 graph file. ADR 0049: "version 6 stays"; a new graph
  version needs an amendment and a critic first (T456's format stop).
- The heap: a one-pass build is admitted at `(48 MiB + 300 B x vertices) x 1.5` (`RoutingGraphBuilder.kt:871-883`); an
  index at `(12 MiB + 1.0 x the tiles' bytes) x 1.5` (`PlaceSearch.kt:434-443`); the emulator's heap is 576 MB with about
  475 MB free for a build (ADR 0049 Context).
- The cell (ADR 0060, ADR 0079 item 2): `(source, route, z, x >> k, y >> k)` with a tile mask; no cell below z10; vector
  cells 8 by 8 tiles, DEM cells 4 by 4 (`shared/.../areas/Cells.kt:183-200`). So a z14 `osm` cell is one z11 tile and a z13
  one is one z10 tile; a z13 DEM cell is one z11 tile.
- Wants hold every zoom from z8 to their top (`AreaDetail`, `shared/.../areas/AreaOfInterest.kt:352-356`: Full and Medium
  to z14, Less to z13; Main roads only z7, which is layer B's). A want carries `routing` and `search` flags
  (`shared/.../areas/Want.kt:80-87`).
- ADR 0071: derived data is built on use, never at a start or after a background download. ADR 0079 item 6: used while
  stale, rebuilt at most once per refresh and only where cells changed, a route planned meanwhile carries "Map updated since
  this was built".
- ADR 0033 §2: routing graphs and indexes are derived data, invalidated by a version or key, never misread; user data is
  not touched here.
- The public source's terms and the fair-use rule (`CLAUDE.md` › Rules): nothing here may fetch more from it.

## Prior art

none. ADR 0049 settled the build unit (C: one z11 graph tile at a time, version 6 unchanged, after T149's and T169's
survey of BRouter, OsmAnd, Organic Maps and Mapbox, all of which read a prebuilt structure in pieces) and ADR 0079 settled
the store the options key on (cells, the union of wants, derived data per partition). The question left is which square
of that store a piece is, which is this project's own geometry.

## Today, in the code

- **Graph.** One file per area, `files/areas/<id>-graph.idx` (`app/routing/AreaRouting.kt:93-95`), built in one pass from
  the area's deepest zoom capped at 14 (`:119-128`, `:152-178`), keyed by the area's id, versions and tile count (`:84`),
  so any change rebuilds it whole; refused areas route on end discs (`:242-259`). The selection adds the graphs of the two
  ends' areas only (`:337-369`). The builder builds the whole graph and splits it into z11 tiles only at encode
  (`shared/.../routing/RoutingGraphBuilder.kt:190-191`, `GraphTiles.kt:227-229`).
- **The router already joins many files.** `TiledGraph` takes a list of graph files with one tile zoom (`TiledGraph.kt:298-311`)
  and joins pieces of different files at boundary nodes: exactly first, then within `JOIN_M = 2 m` (`:65-82`, `:167`;
  `Router.kt:1152`, `:1267`). Two limits for many files: each tile lookup walks every file (`TiledGraph.kt:307`, `:309`), and
  the component summary refuses a disconnected pair at once only within one file (`Router.kt:1002-1010`).
- **Search.** One index per area, `files/areas/<id>-search.idx` (`app/search/PlaceSearch.kt:43-51`), keyed by a fingerprint
  of the tiles present (`app/search/AreaTiles.kt:104-138`); too large, it scans fewer zooms (`PlaceSearch.kt:464`,
  `:520-529`, T405) or is refused; a stale index stays searchable while the new one builds (`:670`). `MultiPackSearch` asks
  every index for the full limit, sorts, and lists one name of one kind (or of one line-ness across maps) within 1 km once
  (`shared/.../search/MultiPackSearch.kt:16-47`). The builder merges a line's pieces inside one index (2.5 max-zoom tile
  widths) and places it at a middle vertex (`SearchIndexBuilder.kt:36-41`, `:254-256`).
- **Storage.** `GET /storage` has rows for packs, online tiles, kept tiles, contours and shading, and source data
  (`app/storage/Storage.kt:189-225`); no row counts `files/areas/*-graph.idx`, `*-search.idx`, `files/routing/` or
  `files/search/`.

## Measured and estimated figures used below

From the record: Rainier's pack graph is 312,356 bytes over 20 z11 tiles (ADR 0049; about 16 KB a tile); T432 built a
70-tile Rainier area in 4.1 s at a 70 MB peak on the emulator (`docs/PLANNING.md`, 2026-12-02); `rainier-park` holds about
106 routable vertices a z14 tile (`AreaRouting.kt:392-395`); `greenwich` holds about 4,800 a z14 tile (432,000 in 90
tiles) and 207 KB of unpacked tile a z14 tile, its index 1.42 MB for 122 tiles (`docs/PLANNING.md:322`; T405 in
`PlaceSearch.kt:446-456`); rural tiles near Paradise are about 4.5 KB with 0.3 KB of index each (T405). Tile counts from
`areas.json` boxes (computed): `rainier` 6 z11 tiles and 110 z14 tiles, one z8 tile; `rainier-park` 12 and 396, one z8;
`greenwich` 4 and 56, two z8 (it straddles the meridian); a city-sized box at `greenwich`'s latitude and density (0.8 by
0.42 degrees, synthetic) 25 and 1,184, four z8; a state-sized box (8 by 3.5 degrees at 47 degrees north, synthetic)
1,350 and 84,960, thirty z8.

| Unit | Rural (Rainier density) | Dense (Greenwich density) |
|---|---|---|
| One z11 partition, full cell of 64 z14 tiles | about 6,800 vertices; estimate 78 MB; about 4 s; about 16 KB on disk | about 307,000 vertices; estimate 210 MB; file 1.5 to 3 MB (**waits on T456**) |
| The city box in one pass (1,184 tiles) | not applicable | about 5.7 million vertices; estimate over 2.6 GB: refused |
| One z8 shard, full (4,096 z14 tiles plus z12, z10) | about 18 MB of tiles; estimate 46 MB; index about 1.3 MB | about 850 MB of tiles; estimate 1.3 GB: **does not fit** |
| One z9 shard, full (1,024 z14 tiles) | about 5 MB; estimate 25 MB | about 212 MB; estimate 336 MB: fits only with little else held |
| One z10 shard, full (256 z14 tiles) | about 1 MB; estimate 20 MB | about 53 MB; estimate 98 MB |

The dense partition and shard rows are estimates from the formulas above with T405's and T377's per-tile figures; T456
measures the densest z11 tile of T149's city pack and ADR 0049's 3 degree box, and the partition rows are corrected from
its report. The dense z8 row is the finding that shapes option B's search half: a fixed z8 shard over a city does not fit.

## Options

### A. The partition is a want's cell set

Each want with `routing` has one graph file and each want with `search` one index, keyed by its local id and by the
versions of its cells (T444b1's draft rule: "one want's cell set at the map route at the depths the graph or the index
reads"). With T456's builder the file is built a z11 body at a time, so a large want's graph no longer meets the one-pass
limit; a changed cell rebuilds its bodies and the file is rewritten around them. The index stays one per want.
- **Border exactness.** Inside a want, T456's border table (exact twins). Between two wants, the router's twins across
  files (exact, else 2 m): wants hold whole z14 tiles, whose lines end at tile borders, and T432 measured 2 dead ends in 678
  border nodes over `rainier-park`, both at a tile corner. But a route crosses only the wants whose files the selection
  adds: today the two ends' (`AreaRouting.kt:357-367`), so a third want lying between them is not read unless the
  selection learns to add every want along the way.
- **Overlap.** A cell held by two wants is built, stored and loaded twice; `TiledGraph` gets two pieces at one tile and
  joins them by twins, which is correct but doubles the search's work there, so a precedence among wants is needed. A
  "Keep offline around here" circle inside a drawn state builds its 6 to 12 partitions twice.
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
builder from the tiles held in that square through the store (any want's tiles, any source the per-tile rule picks). Its
key (the header's fingerprint) is the build zoom, the cell's mask and version, and the version of the z13 DEM cell under
it (a z13 DEM cell is the same square, and the sampler reads z13: `routing/Elevation.kt:13-17`). Precedence: a pack's graph,
then the partition, then an end disc for a refused partition; B unchanged. A pack that satisfies a want leaves no held cell
under it (ADR 0079 item 4), so no partition is built there.
- **Reading.** A new `GraphPieces` over the partition directory opens the one file at a tile on demand, so a lookup is one
  file whatever the holding's size (instead of `TiledGraph`'s walk over every file, `TiledGraph.kt:307`); packs' graphs
  stay in a `TiledGraph` beside it.
- **Border exactness.** Partitions are built at different times, so a border is joined by the router's twins, not by
  one build's snap. The requirement on T456's builder: a partition's border nodes are a function of the tiles on its own
  side of the line alone (lines clipped at the z11 border, which is a z14 tile border, and no snap across it), so the two
  sides agree whichever was built first; then the exact twin matches and the 2 m tolerance is never used. If T456's border
  table needs the neighbour's tiles in the `SNAP_M` band, a changed cell also dirties its neighbours' border tables (eight
  at most). Adjacent downloads route across their shared border, since nothing is per want.
- **Building.** On use (ADR 0071): the ends' partitions first within the plan's wait, as A is today; then, while the app is
  on screen, the partitions along the straight line between the ends, then the rest of the held routing cells in
  `Cells.ORDER`. A route whose search meets a partition not yet built says the network is still being built (today's
  string). A state-sized holding is about 1,350 partitions, about 90 minutes of rural builds in all, the same work A does
  per want, paid once for overlapping wants (**times wait on T456**).
- **Cost of separate files.** The component summary is conclusive only inside one file (`Router.kt:1002-1010`), so ends on
  two networks in two partitions fail by a full search to the planner's limit, not at once; a store-wide component table
  is the later fix if T457 measures it.

**Search per z8 shard, split by bytes.** A shard is a z8 tile holding cells of a want with `search`; it scans the zooms
`SearchIndexBuilder.zoomsFor` gives for each depth held in it (z10, z12, z14; z9, z11, z13 where only a Less want holds;
`SearchIndexBuilder.kt:242-245`). Because a full z8 shard over a city does not fit (the table), a shard whose held tiles'
bytes pass a budget splits into its four z9 children, and those into z10, the floor (the budget a starting figure of 64 MB
of unpacked tiles, an estimate of about 115 MB; T458 measures z8 against z9 as T460's entry asks, and the budget replaces a
fixed shard zoom). One overview shard holds the z6 and z7 tiles held (the roads rows' z7 names search lost in waves 53 and
54). The cache's index stays its own partition, the cells outside every want (T439). Files
`files/search/shards/<z>-<x>-<y>-search.idx` and `files/search/shards/overview-search.idx`.
- **Border exactness.** A point near a shard border sits in the neighbouring tiles' buffers, so both shards index it at the
  same position and the 1 km rule lists it once. A line (a river, a trail, a road) crossing a border becomes one entry in
  each shard, placed at each part's middle vertex, often more than 1 km apart: listed twice. Fix: an entry keeps its
  cluster's box (`SearchIndex` version 2, a derived format read only by the phone and the devtool, rebuilt on the version,
  ADR 0033 §2), and `MultiPackSearch` treats two line entries of one folded name and family from different shards as one
  when their boxes lie within the builder's line link distance. This also fixes the same duplicate between two adjacent
  areas today and under A.
- **Merge cost.** N = the shards held plus packs plus the cache: 1 for Rainier, 2 for `greenwich`, 4 for the city box,
  about 30 for the state box, several hundred for a country-sized holding. Each index answers with a binary search over its
  tokens (`SearchIndex.kt:143-148`, `:161-168`) and scores its candidates; the candidates over all shards are those of one
  index of the same places, so the added cost is N lookups and a sort of up to N x 20 hits (14,000 at N = 700), and the
  duplicate loop stops at the limit (`MultiPackSearch.kt:32-45`). The one-typo fallback walks every token of every shard
  (`SearchIndex.kt:151-159`), and common tokens repeat in every shard. T460's test measures a synthetic N = 1,000; a
  bound-based skip of far shards is the fallback.
- **A hit's name.** A hit names the want whose shape holds it (the smallest, as `PlaceSearch.areaAt` names an area today),
  never a shard; the wording is unchanged.

**Shared by both halves.**
- **Files and sizes.** Rainier 6 partitions (about 16 KB each) and 1 shard; `rainier-park` 12 and 1; `greenwich` 4
  partial partitions (about 14 tiles each, a fraction of a full dense cell) and 2 shards; the city box 25 partitions (the
  full ones 1.5 to 3 MB, **waits on T456**) and 4 shards (about 61 MB of tiles each, just under the budget; a metro
  filling whole z8 tiles splits towards z10); the state box 1,350 and about 30. The partition count is a sixty-fourth of
  the z14 tiles, which the store already keeps one file each.
- **Staleness while a rebuild runs.** A changed cell dirties one partition (four when built from z13, below) and one
  shard; the old file is used until the new one is renamed over it, the route carries the line, the old index stays
  searchable; a rebuild is one partition (seconds) or one shard, not a want.
- **Edit shape and removal.** No act on derived data: a cell the union releases loses its partition and shard file at the
  next sweep, which compares the partition directory with the held routing and search cells.
- **Settings.** None: the partition is the store's geometry, the split budget the heap's (ADR 0044).
- Exit cost: low. Every file is derived and version 6 is unchanged; leaving deletes the partition and shard directories
  and the new `GraphPieces`, and reverts `MultiPackSearch`'s line rule and the index version (a rebuild).
- Moving parts: the partition directory and its sweep; the dirty set from the ledger's versions (T443b, T443c); the
  `GraphPieces` over the directory; the build-along queue; the shard planner with its split rule (T460); `SearchIndex`
  version 2 and the cross-shard line merge; a hit's want name; the upgrade sweep (below).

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

**What a want shallower than z14 gets.** Under B, two answers.
- (i) No layer A: the want routes on end discs (which already read a want's deepest zoom, `AreaRouting.kt:242-249`) and
  layer B, said on its row with today's "routes plan near their ends" line. A Less-detail area routes on its own graph
  today (`AreaRouting.kt:119-128`, `docs/reference/android-app.md` › The trail graph), so this removes a working flow
  (ADR 0031: flagged).
- (ii) **Recommended:** a graph from the want's deepest zoom, keyed by the z11 tile all the same. A z13 cell is a z10 tile,
  so one z13 cell feeds four partitions and dirties four. A partition's build zoom is the shallowest top zoom (capped at
  14) among the routing wants whose cells touch it: z14 where only Full or Medium wants touch it, z13 where a Less want
  does. That keeps each partition one zoom with no seam inside it; the cost is a Full circle inside a Less state routing at
  z13 inside the overlap. A seam between a z13 and a z14 partition joins where twins fall within 2 m (the lines are
  generalised differently on each side); the same seam exists today between a Less area and a Full one. Nothing below z13
  gets A: the only shallower wants are Main roads only (z7), which are layer B's.

Search has no such question: a shard is keyed by its z8 tile whatever depth it holds, and scans each depth's zooms.

**What an upgrade does with the per-area files.** Under B (and with renamed files under A):
- **Who deletes, and when.** A one-time sweep at the first start after the upgrade, on the routing and search workers
  after the first frame (ADR 0061's later gate; deleting is not building, so ADR 0071 holds), marked done by a version
  file in `files/routing/partitions/` and in `files/search/shards/`. It deletes `files/areas/*-graph.idx`, `*-search.idx`
  and their `.tmp` files; today's sweeps keyed by area id (`AreaRouting.kt:397-406`, `PlaceSearch.kt:385-402`) go with
  them. `files/search/viewed-earlier-search.idx` and B's `files/routing/roads-z7-graph.idx` stay.
- **How the bytes are read.** No `GET /storage` row counts these files today (`Storage.kt:189-225`), so T457's and T458's
  "bytes read in `GET /storage`" cannot be met as written. Recommended: a `legacy` block in `GET /route/status` and
  `GET /search/status` (files and bytes found, deleted, when; in the owned `RouteRoutes.kt` and `SearchRoutes.kt`), and a
  Storage row for the partitions and shards ("Route network and place index", derived, clearable: a clear deletes them and
  they are rebuilt on use), which needs `app/storage/Storage.kt` in one task's Owns line (the coordinator's choice).
- **A downgrade.** v0.1.54 finds no per-area files and rebuilds its own on use; it never reads or deletes the partition
  and shard directories, whose bytes stay until the next upgrade reuses them where their keys still match.

## Recommendation

**B, with (ii) for shallow wants and the one-time sweep for the upgrade.** It is the only option where the work and the
files follow the store rather than the wants: overlapping wants cost their overlap once, as ADR 0079 item 2 asks of the
tiles; every piece is bounded by the store's geometry, so no want is too large to route or to search (A keeps the search
limit, and its graph needs a precedence and a selection along the route to match B's adjacency); a changed cell rebuilds
one partition and one shard; it needs no format change to the graph and works with no server (C serves only phones that
have one). Its costs are moving parts on the phone (the directory, its sweep, the build-along queue, the split rule, the
index version and the line merge) and separate-file costs the router already carries (twins, a slower refusal of
disconnected ends). First step: T456 (in flight) reports the densest partition and whether border nodes depend on the
neighbour's band; then T460 plans shards with the split rule; then T457 and T458 on the phone, in that order.

## What would change this recommendation

- T456's densest z11 partition does not fit the emulator's free heap: the partition becomes the z12 tile (four files per
  cell, still B; "the partition is the cell" no longer holds and the dirty rule names four).
- Independently built neighbours do not join exactly (T457's route across two separately downloaded Rainier areas, or a
  Greenwich route across a partition border, differs from the one-pass route): B builds a cell's neighbours' border bands
  together, or falls back to A with T456's staged build per want.
- T460's synthetic merge of 1,000 shards takes over 100 ms a query on the emulator: shards grow (z7) or far shards are
  skipped by a bound.
- The first route across a large holding waits too long for its partitions (T457's report): build-ahead after a tapped
  download, which needs an amendment of ADR 0071.
- A z13 partition beside a z14 one leaves more than a few dead ends at the seam (T457's Less-detail line): the build zoom
  becomes the deepest per partition, with discs across the seam.
- Listing the partition directory at a start costs more than its startup budget: the partitions move into one container
  file per z8 tile.

## Claims to verify

- A z14 `osm` cell is one z11 tile and a z13 DEM cell one z11 tile (`Cells.kt:183-200`, `GraphTiles.kt:37`).
- A one-tile version 6 file is valid and needs no byte change (`GraphTiles.kt:220-257`).
- `TiledGraph` joins pieces of different files exactly first, then within 2 m, and walks every file per lookup
  (`TiledGraph.kt:65-82`, `:167`, `:298-311`); the component refusal is conclusive only inside one file
  (`Router.kt:1002-1010`).
- The phone's graph builds sample elevation at z13 (`routing/Elevation.kt:13-17`; the phone's sampler is
  `app/trips/Trips.kt:139`, whose zoom the critic should confirm).
- The selection adds only the ends' areas' graphs (`AreaRouting.kt:337-369`).
- A line crossing two indexes is listed twice beyond 1 km (`SearchIndexBuilder.kt:36-41`, `:254-256`;
  `MultiPackSearch.kt:36-42`); points in a tile's buffer are indexed by both neighbours.
- The dense shard figures: 207 KB a Greenwich tile and the index estimate (`PlaceSearch.kt:434-457`); the full z8 shard
  over a city does not fit 475 MB free.
- No `GET /storage` row counts per-area graph or search files (`Storage.kt:189-225`).
- Less-detail areas route on their own z13 graph today (`AreaRouting.kt:119-128`); public z13 tiles carry the paths and
  tracks a trail route needs (not checked here: the critic or T457 reads a Rainier z13 tile's `transportation` classes).
- The partition sizes, times and the densest tile: **waiting on T456**.

## Critic's objections and responses

(none yet)
