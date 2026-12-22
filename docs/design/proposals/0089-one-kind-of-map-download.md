# 0089. One kind of map download: areas over one store of blocks, archives as a way to deliver them

Date: 2026-12-22
Status: promoted to ADR 0089 (fourth version with the critic's third look taken in; it read 3551847d, aeeb35ee and
2825de32; the first version is at 148ec5b8)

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
- The public tile host's terms: at most 3,000 tiles and at most 50 MB per download, 4 parallel requests, started by the user.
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
- **One tile is one file**, with an fsync each (3.1 to 4.4 ms, `docs/reference/android-app.md`, T279). 400,000 files ran an emulator with a 6 GB data
  partition out of inodes (T443j). France is about 1.44 million map tiles.
- **Whole cells at every zoom double a small download**: x2.03 for a 5 km circle, mostly from z10 to z12 (T466).

## Prior art

**Downloads in map apps** (survey of 2026-12-22; four apps' help pages refused automated reads and rest on search
summaries). Common: a size before the download, one list with rename and delete. One app was confirmed to resize a
saved area. One documents that overlapping tiles are stored once and that deleting may free nothing.

**Documented methods**, and what is taken from each:

| Part | Method and source | Taken | Not taken |
|---|---|---|---|
| Downloading | level-triggered reconciliation (Kubernetes controllers); mark from roots (Nix, OSTree) | wanted minus held, repeated; with its companions: a generation on the list, make before break, recorded releases (tombstones) | reference counts: they drift after a crash |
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
- **Wanted**: computed from the areas, never stored as truth: for each square and layer the deepest depth any area asks
  for (question 2). A maximum does not depend on order or history.
- **Dataset**: `(source, layer, schema)`; the version is a field of a block. Outdoors tiles are their own dataset, so two
  schemas never share a key. A file of unknown origin is its own dataset, named by its content hash.
- **Held**: blocks of a dataset, committed whole.
- **Reconciler**: compares wanted with held, fetches what is missing, and repeats. Resume, reboot, reshape and removal
  are this one path; no job remembers a list of tiles.
- **Delivery**: how blocks arrive: tile requests; an archive built by the user's server, read by ranges so it needs no
  space of its own; a server's ready-made archive; an imported file; a peer. Each ends in the same call that commits a
  block. The planner chooses; the user never sees which.
- An imported file becomes an area of the file's bounds, "From a file", with Edit shape like any other.

**The source.** One setting of the phone, as today: the user's server or the public host. A server is known by an
identity it announces, not by its address; an older server without one is known by its address.

**When a want is met.** Where the picked block (question 4) is complete to the wanted depth and is, by steps 2 and 3 of the
pick alone, at least as good as what the source would give. Downloads and refreshes use this one test. Age and names
never make ground "missing", so a changed address, a new version or an imported outdoors file fetches nothing again.

**When met ground is refreshed.** Where the source's data is newer than the picked block's the block is not **protected**,
and the source's block would be at least as good as the picked one by steps 2 and 3. Where it would be worse the ground keeps
its age, and the row shows that age and offers "Update from <the source>" with what is lost, as for a file. This is
ordinary refresh work: oldest first, inside the daily amount, replaced block by block. "Newer" means a later data date,
which a server announces and the public host's build name carries; versions of two sources are never compared; a block or
source with no data date counts by fetched-at under ADR 0060's ages (30 days for the map, 365 for elevation).

**Protected blocks** came with an imported file, or from a peer where the source has no such dataset, or are a pack
still mounted: nobody can fetch them again. They
belong to their own area, are never refreshed over and never deleted for losing a pick. Ground held twice this way is
paid for twice, and the row says so. The row also shows the file's age and offers "Update from <the source>", which says
what is lost ("Trail grades from the file go") and fetches the source's blocks and releases the file's as each is committed. Protection lasts as long as
the block's own area: when that area is removed or reshaped away from a block that another area still wants, the block
becomes an ordinary one, refreshed and replaced like any other, and the confirmation says so.

**What is deleted: only what was released.** An act releases blocks, and nothing else does:
1. The user's Remove, smaller shape, less detail, "Update from ..." or Remove on Storage: exactly the blocks its confirmation counted, which
   is what was wanted before the act and is not after.
2. The app's own ends: a trip released, a read ahead of a navigation expired, a sky view's peak names dropped. The same
   difference, for that one ask.
3. A copy that lost the pick to a newly committed block, if it is not protected: after that commit, never before.

A release is written down with the area list's generation before anything is deleted, so a kill half-way finishes later;
each block is checked against the current list again just before it goes. A commit is checked the same way: tiles, levels or
staged tiles that no area wants at that moment are dropped, not committed. Less detail releases the levels below the new
depth; the block is rewritten, then replaced. **Whatever is held, unwanted and not
released stays**, is read like any other block, and meets a want again without a fetch. Storage lists it: "Maps no saved
area uses: 1.2 GB. Remove". So a wrong "wanted" can waste space, never lose a map. A list that is missing or
unreadable stops new downloads and deletes; T444c's screen offers to restore the areas from what is held.

Cost: every pack reader moves to one lookup; the unpacker; migration; tools that name packs. Risks: an archive may need
its own size plus its blocks for a while; many files change. Who else: MapLibre's offline database; Mapbox's TileStore
fetches only missing or expired tiles of a region (search summary).
Exit cost: high once the pack readers are deleted (the last step): blocks export to archives with the devtool's writer,
but mounting archives again means writing those readers again. Until that step it is low.
Moving parts, new: the block store and its format, the reconciler with its record of releases, the dataset table, loose trunk tiles
beside blocks, the unpacker, the shim for old archives, the queue of routing pieces, the server's listing. Gone: the pack
set, pack jobs, `ShippedGraphs`, the on/off switch, the primary pack, the pack-and-area precedence.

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
  with its z14 and z15 (21 tiles). Shallower tiles are the **trunk**.
- **U3. Exact tiles**, squares for bookkeeping only. Least data; but a routing piece is then built from part of a
  square, and the depth can change inside it, where T456 found 41 to 63 of 200 seam nodes with no partner.

**Wanted, exactly.** Per layer, from an area's cover (with the planner's one-tile margin) and its depth d:
- *Map, d of 11 or more:* every z11 square the cover reaches, to depth d.
- *Elevation, d of 13 or more:* every z13 square the cover reaches, to depth d; and, where the area has the map at z11 or
  deeper, all 16 z13 tiles of each of its z11 squares, so a routing piece never has heights for part of its roads.
- *Trunk:* every ancestor of the above, up to z8. An area shallower than a block's root (Main roads only at z7, elevation
  capped at z12) is trunk only: the tiles of its cover at its depth, and their ancestors. With the map at z11 or deeper
  that elevation is the whole of each z11 square too (its four z12 tiles).
- Trunk tiles are single files, wanted, pinned and picked per tile. A block's header names its root zoom and levels, so a
  deeper source later adds a second level of block and changes no existing one.

Tiles and estimated MB (arithmetic on the grid with that margin; 160 kB an elevation tile, 10 to 30 kB a map tile;
elevation z8 to z15, map z8 to z14). U1's row for the 5 km circle agrees with the planner's own (1,446 tiles, 139 MB):

| Shape | U3 exact | U1 today | U2 blocks |
|---|---|---|---|
| 5 km circle, Rainier | 526 tiles, 60 MB | 1,428, 127 MB | 832, 82 MB |
| 20 km circle, Rainier | 3,993, 500 MB | 5,962, 645 MB | 4,803, 552 MB |
| Rainier park box | 7,690, 979 MB | 9,512, 1,109 MB | 8,440, 1,032 MB |

U2 keeps the grid's gains (complete or absent, one routing piece, no seams of depth inside a square) and drops about
60% of its extra data. "Complete to depth d" becomes one fact of one block.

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
| Delete every other square | 1.27 s | 0.02 s | 10.3 s (see below) |
| Space back at once | all | all | none until a vacuum |
| Bytes on disk over the payload | +12% | +0.3% | +4.6% |
| Files and folders | 33,844 | 639 | 3 |
| Replace one map tile, p50 | 11.6 ms | 13.7 ms | 4.2 ms |
| Read a map tile, page cache dropped once, p50 / p99 | 0.91 / 5.0 ms | 0.94 / 2.2 ms | 2.2 / 4.7 ms |
| Read an elevation tile, the same | 1.3 / 5.4 ms | 1.7 / 5.7 ms | 3.4 / 8.9 ms |
| Map tile read with the cache dropped before every read, p50 | 13.9 ms | 12.0 ms | 3.8 ms |

Two of L3's rows were made worse by the harness: Android's SQLite overwrites deleted pages unless told not to, which it
was not, and the vacuum (57 s, a 305 MB log) ran as one transaction instead of in steps. One run on f2fs, the file
system of many phones, gave the same order (map write 289, 11.2 and 24.2 s).

**Choice: L2.** Its writes are about twice as fast as L3's in ranges that do not overlap, a delete is one unlink, and it
reads no worse than today. L3 wins where one tile is replaced and on isolated cold reads. Counts and bytes carry over
to a phone; times do not. Not measured: real flash, power loss, blocks of 85 tiles at mixed zooms.

**The block file.** Versioned; a header (dataset, root, levels, depth, the source's version, fetched-at); an index with,
per tile, its offset, length, a CRC32C (checks one read without reading the block), the server's content hash (for
refreshing, below) and a mark for "asked, and the source has none"; then the tiles. Written to a temporary name, synced,
renamed, the folder synced. The files are the truth of what is held; the ledger (failures, last checked) is rebuilt from
them and names nothing they do not. Presence is read from file names, never by opening every block.
Numbers of files: 5 million map tiles are about 60,000 blocks; 5 million elevation tiles would be about 240,000.

Browsed tiles stay single files under the cache budget. A block still arriving is collected in memory (up to about 3 MB)
and committed once. When a download stops (the cap, Cancel, no network) its tiles are written to a staging folder that no
budget evicts, and the next run starts from them. A kill loses the blocks in flight and nothing else.

## Question 4. Which copy answers

### P1. Per tile, one order for every reader

Simple, but a road network can change datasets at any tile border, and one place may be drawn from one copy and routed
on another.

### P2. Per block, one pick for every reader

For each block and layer the store picks **one** dataset; map, water, names, routing and search read that pick:

1. complete to the wanted depth, judged by the tiles it holds, never by an outline (a tile the source is known not to
   have counts as held);
2. the deeper (the owner: "take the highest resolution from the two");
3. at equal depth the outdoors schema (trail grade, cliffs, springs, drive limits), then public, then unknown origin;
4. the newer data (so between schemas age does not count: an old outdoors file outranks fresher public tiles until
   "Update from ..." is tapped);
5. the dataset's key, so the answer is stable.

**Corrected in the ADR when the wave was planned (2026-12-22):** a server's map is one dataset with the schema marked per tile; what the
pick lacks is drawn from a browsed tile of that zoom, online, the pick's ancestor, the overview; search reads browsed
tiles last (T439). Routing never reads them. For
elevation step 3 is ADR 0079 item 9's rank of sources (finer survey, bare earth over a surface model); its blend stays
where depth changes.

This is the owner's stack of overlays made exact, and it closes the finding of 2026-12-21. Neither study found a
published comparison of per tile, per block and per region: P2 rests on reasoning and on the failures above. One study
puts schema before depth. It matters only where an outdoors copy is shallower than a public one, since both reach z14;
an outdoors file cut at z13 is the case. Depth first follows the owner's words.

## Fetching, refreshing, deriving

- **Order.** First the trunk of every new area, which draws all of it coarsely; then blocks, the open view first, then
  outward. New areas before refreshes; T443i's tiers stay among refreshes, oldest checked first within a tier.
- **The public host's cap.** One tap grants 3,000 tiles and 50 MB, both binding. The grant (tiles, bytes, the largest tile
  seen, T464) is the one piece of stored state the reconciler spends, so a restart cannot exceed it. It buys about 35
  map blocks, 15 on dense ground. "Part k of n" becomes "60% saved. Continue (about 3 more taps)": the next grant's
  worth of blocks in the fetch order, never started without the tap. ADR 0074's rule stands; its fixed cut goes.
- **Blocks that cannot be completed.** A tile the source answers with "none" is recorded and counts as held. A failure
  is counted per block; three failed runs hold it back, with ADR 0060's Retry and one try per automatic run (T443e's
  row). A file never gets requests: what it lacks is wanted from the source, if there is one.
- **Knowing what changed.** The server lists, per wanted block, one hash, and for a block that differs its tiles' hashes,
  computed over decoded content in a stable order without the builder's ids; the phone stores them as listed. It fetches the tiles that differ and rewrites
  the block (14 to 30 ms measured). A block that came without hashes (the public host, a file) refreshes whole the first time. Of z14 squares 40% changed in a week as stored; in the 20 decoded, 79 of 1,187 tiles
  had a real change (T442), so about 3% of z14 tiles against 16% of squares: a small sample. Their ancestors change more often; by bytes it
  is perhaps 10%, unmeasured.
- **Cost of keeping up.** Elevation hardly changes and is most of the bytes. A France-sized map layer is about 4.6 GB:
  1.8 GB a week in whole blocks as stored, perhaps 450 MB by tiles. Both are inside 1 GB a day.
- **With no server** nothing refreshes by itself: the terms want a tap for each download. The row says how old the map
  is; a state is about 36 taps to refresh. That is the answer until the host allows more.
- **Routing pieces**, one per map block. The key: the pick, the hashes of its map tiles and z13 heights, the hash of
  each neighbour's **input** tiles that touch the shared edge (or "absent"), and the builder's version. Inputs only, so a
  change stops after one ring of neighbours. A changed piece is rebuilt when a route next uses it, at most once a day,
  or after a tapped Update; until then the old one answers. Borders join by the tolerant twin T456 measured
  (within 1.94 m, one source on both sides; between schemas unmeasured, step 10). A server's piece carries the same key: inside
  a delivered area it matches and is used; at its rim, where the phone holds other neighbours, the phone builds its own.
- **A route reaches its end or says it could not**: "This route stops at <place>: the maps on each side do not join
  here." with "Update both maps" where a source can.
- **Build time is the weak point.** T472 measured 4.9 s a piece on the emulator, so the measured state (1,314 blocks) is
  about 107 minutes and France many hours; no phone figure exists. Pieces are built during the download under its
  notification as now (T473), nearest first, and on use. Until a piece exists its ends use discs joined over the
  major roads, as today. T77's drive overlay stays, computed per piece when the piece is built rather than on the first
  drive (313 to 373 s then).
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
- U2 over U1: about 60% of the extra data gone. U2 over U3: whole routing pieces.
- L2 over L3: space comes back at once, and no vacuum. Its format is ours to keep: versioned, with a checksum.
- P2 over P1: the block is already the routing piece, so "which copy" is one question.
- Trail detail still depends on the user's server or a file: only they carry outdoors tiles.

**Migration**, in two releases, the irreversible part last.
1. *First release:* the tiles of today's areas become blocks (they can be fetched again); packs stay mounted as one more
   holding under the same lookup.
2. *A later release:* packs are unpacked in the background with a notification, resumable. Every block is read back
   and compared with the archive before the archive is deleted. The shim that serves an archive stays as long as one
   exists; there is no date on it. With too little space the row reads "Needs N GB free to finish. The map works meanwhile."
3. *Going back a version:* the older app finds its area records and no tiles, and shows the areas as not downloaded; its
   Download fetches them again. A pack already unpacked is gone for it. The release notes say so, and tell anyone with an
   imported file to keep the original. A test covers the first two sentences.

**Build order: two waves.** The pick and the readers go first, over today's stores; the new store then slides in under
the lookup; the unpacking comes last.

*First wave: what users notice.*
1. Pure in `shared`, with property tests and a devtool command: wanted, blocks, the pick, the freeing rules. **The first
   step.**
2. The schema in the source key; a stored tile without one reads as the public schema, so nothing held is orphaned.
3. The pick in `Holdings` and `AreaRouting.select`, a mounted archive judged by its tiles (closes the 2026-12-21 finding).
4. The packs-only readers on that lookup: water, exposure, end names, known heights, been there, cliff side.
5. Contours, shade and sky views on it, with their cache identities.
6. The block store with its crash tests, read through the lookup.
7. Today's area tiles assembled into blocks; the downgrade test. A block at the edge of an area saved before T466 lacks
   tiles: they go to staging and are fetched like any missing ones (from the public host under the area's next tap).
8. The reconciler: releases, the grant, held-back blocks, the order. Packs' coverage is still subtracted. Steps
   7 and 8 merge together.
9. The editor as the one entrance (T445, T445c); Edit shape with adds and frees (T445b, T444e); the list and its states.

*Second wave: packs go.*
10. Routing pieces on the pick, shared by all areas (T457 rewritten), with a measured tour across a border of schemas.
11. Search shards on the pick (T458).
12. The server's listing of hashes and its pieces; refresh by tiles.
13. The unpacker behind every delivery (server build, catalogue, import, peers), then the migration of packs.
14. Pack code, routes and tools removed; the sweep's `two-maps` part rewritten for two overlapping areas.

After the first wave a pack is still a row of its own; after the second there is one kind. T444d, T443k's pack step and
the "pack behind the want" rule fall away. T444f, T444i, T447b and T443f are re-read against `main`.

**What happens to the code of waves 55 and 56:**

| Code | Fate |
|---|---|
| `areas/Want.kt`, `Wants.kt` (the want record, its store, the lost-list screen) | kept |
| `RefreshPlan.kt` (tiers, daily amount, days left) | kept, keyed by block; its pack step goes |
| `CellLedgerFormat.kt`, `online/CellLedger.kt` (journal, compaction, failures) | rekeyed by block; the tile mask goes; the rebuild reads file names |
| `Cells.kt`, `WantUnion.kt`, `CellProgress.kt`, `CellVersions.kt` | rewritten smaller on blocks; their tests are the oracle; T461's pack subtraction goes in the second wave |
| `AreaParts.kt` | deleted; the grant replaces it |
| `search/SearchShards.kt`, the partitioned graph build (T456, T472) | kept; the per-area staging and graph file go in the second wave |
| `TileCache.kt`, `TileIndex.kt` | kept for browsed and trunk tiles |
| `packs/` in app and `shared`, `Packs.kt`, `PacksRoutes.kt`, `RegionDownload.kt` | deleted in the second wave, but for the archive reader and writer |

## Invariants (the property tests of steps 1 and 8)

1. Wanted depends only on the set of areas, not on order; adding an area never lowers a depth.
2. The blocks of a shape cover it; every wanted block's trunk is wanted.
3. After a run with no failure every want is met or its rest is known absent or held back; a second run does nothing.
4. Stopped or killed at any point and started again, it ends in the same state. After a stop no tile is fetched twice;
   after a kill at most the blocks in flight are.
5. A block is deleted only if a release names it and no area wants it at that moment, or it lost the pick and is not
   protected. An unreadable list, a changed address, a new schema version, an edit during a run or any fault in "wanted"
   deletes nothing.
6. A reader sees a block wholly old or wholly new.
7. The pick is a copy that exists, whatever the order of arrival; removing it reveals the next.
8. A route over pieces equals the route over one graph of the same tiles, however areas divide the ground.
9. Pieces and shards built step by step equal a clean rebuild.
10. The public host gets no request without a tap, and at most 3,000 tiles and 50 MB for one.

## Refusals and who lifts them

| Refusal | What it says, and the lift |
|---|---|
| The area list cannot be read | T444c's screen: "Your list of areas could not be read. The maps are still here." Restore from what is held |
| Held but wanted by no area: not deleted | Storage: "Maps no saved area uses: N GB. Remove"; a debug route |
| The host's cap | "Continue (about n more taps)" on the row |
| Too little space | names the space needed; free some, a smaller shape, less detail |
| A held-back block | "N places could not be fetched", Retry |
| A route that cannot reach its end | names the place; "Update both maps" |
| A file does not refresh | shows its age; "Update from <source>" |

## Predictions

- At the first wave's sweep: removing one of two overlapping areas fetches nothing and frees exactly the other's
  complement, in bytes; a kill refetches at most the blocks in flight, a stop nothing.
- At the first wave's sweep: a 5 km circle at Full takes under 75% of the bytes the release before took.
- At the first wave's sweep: the finding's bike route is 7,465 m (within 1%) with the wide pack on and with it off.
- By 2027-02-28, on the owner's phone: opening a held z14 view shows its last tile within 0.2 s of the time the release
  before took. If not, L3 is measured on that phone.
- Two releases after the second wave: no report of a map that vanished without a tap. One such report reopens the
  rules of release.

## What would change this recommendation

- The phone prediction above fails and the same reads from a database pass: L3. B, U2 and P2 stand.
- In step 10's tour more than 1 in 50 border roads between two schemas have no partner: pieces overlap by a band, or
  the pick prefers its neighbour's schema at equal depth.
- A piece takes over 10 s on the owner's phone: without a server, large areas build routes along roads first.
- The host allows bulk reads: a new delivery; nothing else moves.
- The owner loses trail grades somewhere they use, to a deeper public copy: steps 2 and 3 of the pick swap.

## Claims to verify

- Areas and cache are assumed `OPENMAPTILES`: `areas/Areas.kt` (`lookupHoldings`), `online/OnlineTiles.kt`.
- Packs-only readers: `routing/RouteWater.kt`, `RouteExposure.kt`, `RouteControls.kt`, `tracking/LongPressMenu.kt`,
  `beenthere/BeenThereStore.kt`.
- A pack wins at a route's end: `routing/AreaRouting.kt` (`select`, `inPack`).
- The storage table: a throwaway harness outside the repository, run by an agent and read by the coordinator; the
  squares measured hold 64 and 16 tiles, the proposed blocks 85 and 21.
- The table of question 2: the coordinator's script on the tile grid; step 1 replaces it with the planner's figures.
- An archive clipped to a box leaves incomplete edge tiles unless `wholeTiles` is set (`packs/PackPrecedence.kt`): the
  unpacker must never call such a block complete.
- The weekly refresh sizes: France scaled by tile count from one state's bytes, and the state's own changed share.
- 4.9 s a piece is T472's emulator figure; no figure from a phone exists.
- SQLDelight is a dependency of `shared` (`shared/build.gradle.kts`); its driver on iOS is not checked.
- Kubernetes, Mapbox TileStore, S2, customizable route planning and Roaring were read as search summaries only.

## Critic's objections and responses

The review is `0089-critic-review.md` (2 blocking, 8 serious, 7 minor). All are accepted, four with a change. Its
second look, at aeeb35ee, adds objections 18 to 26 and closes or narrows the first 17; the answers below are to the text as it is
now.

1. **Wanted has no dataset (blocking).** Accepted, with a change: see 18 to 21.
2. **The unit below a block's root (blocking).** Accepted, with a correction. "Wanted, exactly" defines trunk-only
   areas and whole z13 heights per routing square; the table is redone with both. The premise that direct-mode elevation
   stops at z12 holds for browsing only: downloads read to z14 (`DirectSources.DEFAULT_DOWNLOAD_MAX_ZOOM`, T398). The hole
   was real for Main roads only and for capped elevation.
3. **Direct mode under the cap.** Accepted: the grant, staging in the browsed cache, the row's words, "and".
4. **Blocks that can never be complete.** Accepted: "the source has none" is recorded, failures and hold-back per block.
5. **The storage rows and per-tile replacement.** Accepted: the rows are restated, the f2fs run reported, hashes are per
   tile and a refresh fetches tiles.
6. **Routing pieces.** Accepted: the key has the neighbours and the builder's version; T472's figure; what routes do
   until pieces exist; the overlay per piece; the border between schemas is measured in step 10. Pack users keep the
   shipped graph until the release that also sends pieces.
7. **One-way migration.** Accepted: areas first, packs a release later, each block compared before the delete, no date
   on the shim, the downgrade stated and tested.
8. **Build order.** Accepted: two waves, the pick and the readers first.
9. **Lifts, predictions, cost lines.** Accepted: the two new sections, figures in "What would change", both lines
   corrected.
10. **What is thrown away.** Accepted: the table by file.
11. **Schema over age.** Accepted as "say it has none": no bound in time, since a bound would drop trail grades on a day the
    user did not choose. The row shows the age and offers the update.
12. **A checksum per tile; the truth for presence.** Accepted: CRC32C per tile; the files are the truth.
13. **Missing companions.** Accepted: generation, make before break, ranged reads, and releases written down before
    a delete.
14. **Fixed depths.** Accepted: the header names root and levels.
15. **The table understates today.** Accepted: redone with the margin; it now agrees with the planner within 9%.
16. **Small corrections.** Taken. The fsync and inode figures do have records, now cited.
17. **Direct mode's refresh.** Accepted: said plainly.
18. **Two rules that contradict; the source; a refetch by name (serious).** Accepted, with a change: one test for downloads and
    refreshes, by steps 2 and 3 of the pick; the source defined, with an announced identity. The change: a refresh is not
    limited to blocks of the same source, or ground from a replaced server would never be refreshed.
19. **Any act lifts the guard (serious).** Accepted: an act releases exactly the set its confirmation counted.
20. **A file's data deleted without a tap (blocking).** Accepted: protected blocks.
21. **The guard is blind to rate and size (serious).** Accepted, by dropping the guard and unpinning altogether. What is unwanted
    and not released stays and is listed. That needs no share, window or floor, and no fault can turn into a delete.
22. **Staging (serious).** Accepted: memory first, a folder no budget evicts on a stop.
23. **The band (serious).** Accepted: inputs only; when a piece is rebuilt is stated.
24. **Steps 2, 7 and 8 (serious).** Accepted: the tiles move before the reconciler; a missing schema reads as public; old edge
    blocks are fetched.
25. **The hash (minor).** Accepted. 26. **Elevation's rank (minor).** Accepted.
27. **A refresh from a worse source (serious).** Accepted, the critic's sentence. 28. **Protection outlives its area (serious).**
    Accepted, the critic's sentence. 29 to 31 **(minor, wording).** Taken as written.
