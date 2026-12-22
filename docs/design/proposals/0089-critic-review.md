# Critic's review of proposal 0089 (one kind of map download)

Date: 2026-12-22
Read at: 3551847d (`main`). Read only: no Gradle, no emulator, no server. Run for this review: the coordinator's grid
script (`<scratchpad>/cells89.py`) again with three variants, and the summary script over the storage harness's raw
output (`<scratchpad>/storage-bench/raw/`). Two web reads: the public tile host's terms and the Android 15 build file
of the platform's SQLite.

**Verdict in one line:** B with U2, L2 and P2 is the right direction and I would not reopen any of the four choices,
but the text cannot be locked as written: 2 blocking, 8 serious, 7 minor. Both blocking objections are holes in the
two things the proposal says are final (what "wanted" means across datasets, and what the unit is below a block's
root), not reasons to prefer A or C.

## Claims to verify: what the sources say

| # | Claim | Finding |
|---|---|---|
| 1 | Areas and cache are declared `OPENMAPTILES` | **Holds.** `app/areas/Areas.kt:436` and `app/online/OnlineTiles.kt:100` pass the constant; nothing reads a schema from the tiles. |
| 2 | Packs-only readers | **Holds.** Each reads `tiles.packs.osmCandidates` (`app/Packs.kt:143`), archives only: `RouteWater.kt:108-111`, `RouteExposure.kt:26,89`, `RouteControls.kt:1291`, `LongPressMenu.kt:239`, `BeenThereStore.kt:209-220`. |
| 3 | A pack wins at a route's end | **Holds.** `AreaRouting.select`, `AreaRouting.kt:769`: `if (inPack(la, lo)) { out += End(la, lo, "pack"); continue }`, before any area is looked up; the finding of 2026-12-21 gives the 11,344 m and 7,465 m. |
| 4 | An area over a pack has holes | **Holds.** `AreaDownload.kt:1338-1344` (`inAnyPack`), used by the walk and the plan (`:1576`). |
| 5 | The storage table | **Reproduces from the raw output**, median of three: 198 s, 6.4 s, 12.2 s; 10.4, 2.5, 5.4 s; files 33,844, 639, 3; +12%, +0.3%, +4.6%. Two L3 rows are shaped by the harness (objection 5). The harness also ran once on f2fs, which the proposal does not report and which agrees (map write 289, 11.2, 24.2 s). |
| 6 | The table of question 2 | **Reproduces exactly** from the script (270, 788, 478 tiles and so on). It is not the planner: T466's own figures for the 5 km circle are 553 to 1,446 tiles, 68.5 to 138.9 MB (`docs/PLANNING.md`, 2026-12-06), about twice the table's "today" (objection 15). |
| 7 | `wholeTiles` and clipped edges | **Holds.** `PackPrecedence.kt:44,71,109-115`: only an archive from the public source keeps whole edge tiles; any other archive's edge tile is clipped and `contains` is false for it. |
| 8 | What the ledger, the want record and `RefreshPlan` lose | **Not answered by the proposal.** From the code: the ledger's record (`CellLedgerFormat.kt:6-11`) holds a tile mask per cell, two versions of one cell at once, a failure count and reserved per-tile hashes; `RefreshPlan.kt:124-136` ranks cells and starts one ADR 0074 part a tap. A block has no mask, one hash, and no stated place for failures or parts (objections 3, 4, 10). |
| 9 | Weekly refresh sizes | **The inputs hold** (T442: 526 of 1,314 z14 cells differ, about 16% decoded from a sample of 40; `docs/PLANNING.md`, 2026-12-03). The France figure is a scaling, as stated. Both assume a server; direct mode refreshes nothing by itself (`RefreshPlan.kt:129`). |
| 10 | "About 4 s a rural piece; no figure from a phone" | **Out of date.** T472 measured 421 partitions in 2,068 s on the emulator, 4.9 s each, peak heap 167 MB (`docs/PLANNING.md`, 2026-12-08). Still no phone figure. |
| 11 | SQLDelight in `shared` | **Holds.** `shared/build.gradle.kts:3,135,141`, version 2.1.0 (Apache-2.0). The iOS driver is unchecked, as stated; L2 does not need it. |
| 12 | The host's terms | **Read today:** "at most 3,000 tiles and at most 50 MB", "at most 4 parallel requests", "Larger areas or long routes can be saved as several separate downloads, each started by the user and each within these limits." Both limits bind; the proposal's "or" should read "and". |
| 13 | Search summaries (Kubernetes, TileStore, S2, CRP, Roaring) | Not re-read. Nothing below rests on them except the reconciler, whose known companion patterns are missing (objection 1, 13). |

Not traced to a committed record: "an fsync each (3.1 to 4.4 ms)" and "400,000 files ran an emulator out of inodes".
The harness's own environment file supports the second in kind: its 12 GB data partition has 786,432 inodes, one per
16 kB, so a 6 GB one has about 393,000. `TileCache.kt:1355,1578` do sync each tile.

### Runs for this review

The grid script, 5 km and 20 km circles at Rainier, three variants:
- **Elevation in direct mode.** `DirectSources.DEFAULT_MAX_ZOOM = 12` (`DirectSources.kt:1442`). With elevation at z8
  to z12 the 5 km circle is 11 elevation tiles and the 20 km circle 65: no elevation block exists at all, every tile
  is trunk.
- **Heights for a whole routing piece.** U2 with z13 elevation completed over each z11 map block: 325 tiles and
  52.0 MB against the table's 305 and 48.8 (5 km); 3,103 and 496.5 MB against 3,005 and 480.8 (20 km).
- **With a one-tile margin, as the planner keeps.** 5 km, both layers: exact 60 MB, U1 127 MB, U2 73.5 MB. U2 then
  drops four fifths of U1's extra, more than the "about half" claimed. The direction of the table is safe.

## The strongest case against B, and for the best alternative

The best alternative is not A as written but **A finished through the lookup**: keep ADR 0060's cells, the ledger
and the wants that waves 55 and 56 built (T443 to T443j, T444c, T466), and (1) put the schema in the cell's source
key; (2) change one pure function, `WantUnion.wholeCells`, from whole cells per zoom to U2's column; (3) put P2's
pick in `Holdings` with a mounted archive as one more holding judged by its tiles per block, and make
`AreaRouting.select` ask it; (4) move the five packs-only readers to that lookup; (5) take ADR 0060's deferred C3,
a cell as one file, whose trigger (file count limits phones) has now fired. That closes every defect in "What the code
does today" except "a pack cannot be reshaped or partly freed", deletes no user file, needs no migration that cannot
be undone, and steps 1 to 4 are work B needs anyway. Its cost is the one the proposal names: two forms on disk for
good, and every later reader written against a lookup that hides two stores.

Why B still wins: the owner chose one kind, a pack that cannot be reshaped is a second kind in all but name, and the
measured file count and write times say the loose-tile store must change whatever is decided about archives. But the
alternative shows the order B should be built in (objection 8): everything users notice comes from the pick and the
lookup, which can land over today's stores; the new store, the reconciler and the unpacker are then swaps beneath a
lookup, and the irreversible step comes last.

## Hidden coupling found

- **The z11 tile becomes five units at once:** the download unit, the file, the hash, the pick and the routing piece.
  Proposal 0081 chose z11 for the graph's heap; 0089 inherits it for storage and refresh. A later change to any one
  (a z10 piece because builds are slow, a z12 block because small circles round up) is a format migration of all five.
- **"The reconciler replaces whole blocks" decides refresh granularity.** One hash per block makes every changed tile
  cost 85. ADR 0060's S2 (per-tile hashes, "only differing tiles are fetched") is dropped without being named.
- **The pick makes schema a property of ground, not of an area.** ADR 0079 item 5 let a want choose its schema; P2
  step 3 chooses for it, and a file of unknown age then outranks fresher public tiles at equal depth for ever.
- **Dropping `ShippedGraphs` makes a server's piece format an interface** between the server's builder and the
  phone's, bit for bit under one key (objection 6).
- **L2 quietly settles ADR 0060's T3 and 0079's content ids:** a block's identity is `(dataset, position)`, never its
  content, so identical ocean or empty tiles are stored per block. Fine, but it is a decision.

## Every mechanism that refuses, denies or fails closed

| Mechanism | Who lifts it, from where, mid-session | Does its message say so |
|---|---|---|
| An unreadable area list frees nothing | **Not stated.** T444c built an unreadable-store screen; the proposal does not say the block store reuses it, nor what the user can do | No message specified: objection 9 |
| The host's cap, a tap per download | The user's tap; ADR 0074's "Download part k+1" | The row's wording under blocks is not written: objection 3 |
| Too little space to unpack | Freeing space, or Remove; then the shim's removal two releases later takes the choice away | Says how much is needed; does not say the pack stops working later: objection 7 |
| "A route reaches its end or says it could not" | **Not stated** (refresh the older neighbour? download the gap?) | No sentence given: objection 9 |
| A file of unknown origin never refreshes and ranks last | **Nobody.** The user cannot declare its schema or replace it in place | No: objection 9 |
| A block that failed is held back (ADR 0060, Retry) | Today: Retry on the row, once per automatic run | The proposal keeps no failure state at all: objection 4 |
| The daily amount | Update now, Settings (ADR 0060) | Yes, unchanged |
| A piece too dense to build | 0081's sentence and retry | Unchanged, but the shipped graph that lifted it goes: objection 6 |

## Pre-mortem

Ten years on, the regret is the day a release changed what a dataset is called. A server moved to a new address, or a
schema version was bumped, or a build's area list read as valid but short; "wanted" was computed against the new
names, "held" carried the old, and the reconciler did exactly what it was written to do: it freed forty gigabytes as
held minus wanted and queued the same forty as wanted minus held, on a phone that was offline at a trailhead the next
morning. No job had failed and no error was shown, because a level-triggered loop has no notion of "this is too much
to delete". The line that should have caught it is "Reconciler: fetch wanted minus held, free held minus wanted,
repeat until nothing is left", with three safety rules that guard only an unreadable list. Kubernetes controllers,
which the proposal cites, earned their deletion protection, finalizers and observed generations from this failure.

## Objections

### Blocking

**1. "Wanted" has no dataset, so what satisfies a want, and what may be freed, is undefined wherever two datasets
meet.** Wanted is "for each block the deepest depth any area asks for"; held is "blocks of a dataset". Nothing says
which dataset's block satisfies a want. Every state the brief asks about turns on it:
- *A source changed.* `source` is part of the dataset. Today a tile under any source's prefix counts as held
  (`Areas.cellMask`, `Areas.kt:583`). If satisfaction means the current source, a changed server address frees and
  refetches everything (the pre-mortem). If it means any dataset, say so.
- *A dataset superseded, a schema bumped.* The old block must answer until the new one is committed. The proposal says
  this for routing pieces only.
- *Two datasets for one block; a file area beside a refreshing one.* An outdoors file and a public area overlap. Either
  the public copy is not fetched (the area never refreshes there, and is frozen at the file's age) or it is, loses
  the pick at step 3, and is then either freed (and fetched again at the next refresh, for ever) or kept (the overlap
  paid twice, against "overlaps cost once", with Remove's "frees" figure wrong unless bytes are counted per dataset).
- *An area edited while it downloads.* The commit is checked against the areas again; the free is not. A run that read
  the list before an edit can free a block the edit has just asked for.
- *A version downgrade.* An older build sees its area records and none of its tiles (objection 7).
Resolve by writing, as part of the model: (a) the satisfaction rule (a want for a layer is met by a complete block of
any dataset at or past its depth; a refresh fetches the area's own dataset only where its copy would win the pick or
the winning copy cannot refresh, and then the loser is freed after the commit, make before break); (b) frees happen
only as the direct result of a user's act in this run (remove, reshape, lower detail), and every other "held, not
wanted" block is demoted to the cache budget, which ADR 0079 item 2 already says, so a wrong "wanted" costs nothing
until space is needed; (c) the area list carries a generation, and a free is checked against the current one as a
commit is; (d) a run that would free more than a stated share with no user act stops and says so, with its lift
(a button on Storage, a debug route). Add the states above as property tests beside invariant 5.

**2. The unit is not defined below a block's root, which is where the default user's elevation lies, and U2 leaves a
routing piece with part of its heights.** (a) "The trunk: single tiles, held when they lie above a wanted block."
In direct mode elevation stops at z12 (run above), below the z13 root: there is no wanted elevation block, so by the
rule as written no elevation is held. The same holds for a Roads row at z7 and any detail whose depth is under the
root. (b) Today a z13 elevation cell is exactly a z11 tile (`Cells.kt`, 4 by 4), so a partition's heights are whole
at z13, which proposal 0081 and T457 rely on. Under U2 a z13 elevation tile is a block root, wanted only where the
shape reaches: a z11 routing piece then has roads with heights and roads without, and its climb figures change with
the neighbouring area. The table's saving on elevation comes partly from this. (c) The trunk also needs its own pick:
a z9 tile lies over 16 blocks that may pick differently. Resolve: define wanted as a depth per z11 square and layer
with the tiles it implies at every zoom (trunk included, whole per square up to z13 for elevation: 52.0 against
48.8 MB for the 5 km circle, so cheap); say that trunk tiles stay loose files with a per-tile pick; restate the table
for direct mode. Then "complete to depth d" really is one fact.

### Serious

**3. Direct mode under the cap is not designed.** "No job remembers a list of tiles" meets three things that are job
state: ADR 0074's parts are a stable cut of the plan, indexed, with "Part k of n saved"; T464 keeps a tap's counted
bytes with its cursor so a restart cannot exceed 50 MB; and "open view first, then outward" reorders what a part is.
A block "fetched whole into memory and committed once" that meets the cap at tile 60 of 85 is lost and fetched again
on the next tap, charged twice to the host. Whole blocks are otherwise tolerable under the cap: 3,000 tiles is 35 map
blocks a tap, and T461's dense ground (34 to 72 kB a tile) about 15 by bytes. Resolve: name the tap's grant (tiles,
bytes, largest tile seen) as stored state the reconciler spends; stage a block's tiles in the browsed cache so a tap
that ends mid-block wastes nothing; define a part as the next grant's worth of blocks in the fetch order and say what
the row reads; add the stop at "and", not "or".

**4. Some blocks can never be complete, and the reconciler has no way to stop asking.** A clipped archive's edge
blocks (claim 7), a coastal block whose ocean tiles the source does not serve, a file that stops at z13 under a z14
want. Pick step 1 demotes them, correctly; but held never equals wanted there, invariant 3 fails, and "repeat until
nothing is left" becomes a request loop against the host. ADR 0060's held-back cells (three failed runs, Retry, once
per automatic run; `CellRecord.failures`) are not carried over. Resolve: the block index records "asked, the source
has none" per tile, distinct from absent; completeness is "every tile present or known empty"; a dataset that cannot
be fetched (a file) satisfies only what it holds and the rest of the want falls to the area's own source; failures
and hold-back live in the ledger per block, with T443e's row and Retry kept.

**5. The storage measurement supports L2's writes and deletes in kind, but two L3 rows were decided by the harness,
and the argument against per-tile replacement is circular.**
- Android builds SQLite with `-DSQLITE_SECURE_DELETE` (the platform's `Android.bp`, Android 15), so deleted pages are
  overwritten unless `PRAGMA secure_delete` is turned off; `Bench.java` (the `Sql` store) never sets it. The 10.3 s
  delete and its 88 MB log are that default, plus a page cache dropped just before (`full`, the delete step).
- The 57 s and the 305 MB log are one `PRAGMA incremental_vacuum` over 73,869 pages inside one transaction. In steps
  the log is bounded. And a store that mostly grows need not return pages to the system at all; it reuses them.
- "The reconciler replaces whole blocks, so the first does not arise" follows from choosing L2 and one hash per block,
  not from the data. At T442's rates a France-sized map layer costs about 1.8 GB a week in whole blocks; with a hash
  per tile in the server's listing (1.4 kB a block) the phone fetches the changed tiles and rewrites the block
  locally in 14 to 30 ms (the replace row). That is likely several times less data and was not weighed.
- Not measured, as the proposal says: flash, power loss. Also not: blocks of 85 mixed-zoom tiles up to about 3 MB.
L2 still stands: its write gap (6.4 against 12.2 s, ranges not overlapping; f2fs the same way) and O(1) delete do
not depend on these. Resolve: restate the two rows honestly; decide per-tile hashes now, since it sets the listing
format and the block index; put a checksum per tile in the index (objection 12).

**6. Routing pieces: the key is incomplete, a figure is stale, and what today's users lose is not said.** (a) The key
is "the pick and the hashes of its tiles and heights", but ADR 0079 as amended builds a piece's border bands together
with its neighbours' ("a changed cell dirties up to eight neighbours"). Without the neighbours' hashes and the
builder's version in the key, invariant 9 fails and "a sent piece and a built one are the same thing" is false at
every edge of the phone's holdings, where the server had a neighbour and the phone has none. (b) 4.9 s a partition is
measured (claim 10): the measured state is about 107 minutes on an emulator. (c) Today a pack arrives with its graph
(`ShippedGraphs.kt`) and an area's graph is built as a stage of the download (T473); the first long drive also builds
T77's drive overlay once, 313 to 373 s in T472's run, which the prior-art table lists as "not taken". After the
change a migrated pack has no pieces until they are built or sent: say what routes do meanwhile (discs and the B
join exist), whether the overlay survives per piece, and that a server's pack still ships pieces from the first
release, or pack users regress. (d) Borders between schemas are unmeasured: T456's 1.94 m is one source on both
sides. Resolve (a) in the text; (b) to (d) as lines in step 5's task with a measured tour.

**7. The migration is one-way and deletes files that cannot be fetched again.** An imported archive of unknown
origin exists nowhere else; after "its archive is deleted when all its blocks are held" the only copy is in a format
first shipped that release, never tested for power loss. A downgrade to the previous alpha finds area records with no
tiles and pack rows with no files; ADR 0033 §3 asks for a plain refusal and a test, and the want record's
specification had both. "Deleted two releases later" turns the low-space refusal into a loss with no lift. Resolve:
loose area tiles move first (they can be fetched again); archives are unpacked a release later, verified by reading
every block back against the archive before the delete; the shim stays while any archive remains; the downgrade's
behaviour is one stated line with its test; alpha users with packs get the release note.

**8. The build order puts the riskiest parts first, cannot leave the app working at steps 2 and 3 as written, and is
not one wave.** Step 2 moves kept tiles into blocks before step 4 moves the readers: the map is blank between them
unless step 2 already carries the tile readers. Step 3's reconciler runs while packs are still mounted (until step 6)
and must keep `inAnyPack`'s subtraction or it fetches everything a pack covers. Steps 4, 5 and 6 each hold several
tasks; step 5 is T457 and T458, carried unbuilt since wave 55. Fifteen one-point tasks reach about step 4. Resolve:
order by the alternative above: the pure core; the pick in `Holdings` and `select` (closes the 2026-12-21 finding);
the packs-only readers on the lookup; the dataset in the key; then the block store and reconciler for areas; and in a
second wave pieces, the unpacker, the server's hashes and the removals. State the wave cut and what each wave ships.

**9. Three refusals have no lift, there are no predictions, and two cost lines understate.** The table above:
the unreadable area list, the route that could not reach its end, and the file that never refreshes. The proposal has
no Predictions section, and "What would change this recommendation" has no figure or date in any line ("reads stall
the map", "wait minutes", "more often than T456 measured"): none can fail. B's exit cost, "medium; blocks export back
to an archive", holds only until step 9 deletes the pack readers; after that leaving B means writing them again.
B's moving parts omit the reconciler, the loose trunk, the shim, the piece queue and the server's listing. Resolve:
write each lift and sentence; add predictions with dates and figures (for instance: on the sweep's emulator removing
one of two overlapping areas fetches nothing and frees exactly the other's blocks; a kill at any point refetches at
most one block; the owner's phone opens a held z14 view with no tile over a stated time); correct the two lines.

**10. What is thrown away is not stated.** By the code: `Cells.kt`, `CellLedgerFormat.kt`, `CellProgress.kt`,
`CellVersions.kt`, `RefreshPlan.kt`, `AreaParts.kt`, `WantUnion.kt` and `app/online/CellLedger.kt` are keyed by the
per-zoom cell with a tile mask, about 3,400 lines merged in waves 55 and 56, with T443j's ledger build and T461's
pack subtraction; plus `AreaGraphStaging.kt`, the pack classes and the server's graph shipping. Much is a rekey, not a
loss (the journal, the ranker's tiers, the allowance), but the mask, the parts and the per-area graph file go.
Resolve: one table, kept, rekeyed or deleted, per file; it is also the honest input to the wave's size.

### Minor

**11. The pick's steps 3 and 4.** At equal depth an outdoors copy wins at any age. Give it a bound (say, the public
copy wins when the outdoors one is older by more than a stated time and cannot refresh) or say plainly it has none
and let the row show the age.

**12. One checksum per block cannot check a single tile read** without reading up to 3 MB. Table formats (LevelDB's
blocks, zip entries) carry a CRC per entry; put a CRC32C per tile in the index and keep the block's hash for refresh.
Say which is the truth for presence, file names or the ledger, and that the other is rebuilt from it.

**13. Documented methods: applied fairly, three companions missing.** Level-triggered reconciliation is right, but it
comes with observed generations, finalizers and deletion protection (objection 1). Cho and Garcia-Molina's result
favours uniform revisits, which "oldest first" is; with a server's listing it only orders work under the daily
amount. Missing: make-before-break replacement, a tombstone grace before space is reclaimed, and ranged reads of an
archive on the user's own server as a delivery that needs no unpack space.

**14. Depths are fixed in the block's shape:** 85 and 21 tiles assume map to z14 and elevation to z15. Say what a
deeper source does (a second level of block, or refused), since the format is meant to be kept.

**15. The table of question 2 understates "today" by about two** against the planner (claim 6) and omits the margin.
With it U2's case is stronger. Replace the script's rows with the planner's once step 1 exists.

**16. Small corrections:** "or" to "and" for the cap; the 4 s line (claim 10); cite or drop the fsync and inode
figures; report the f2fs run.

**17. Direct mode's refresh is one sentence** ("age, and only on a tap"). A state is some 36 parts (T442), so keeping
it current is 36 taps a time. Say that this is the answer for a user with no server, or what else is.

## Recommendation

Adopt B with U2, L2 and P2 after a revision; do not reopen the four choices. The owner's wishes survive the evidence:
the grid holds (U2 keeps it and costs less than today's, more clearly so with the planner's margin), and "deepest
first" holds as pick step 2, with the one caveat of objection 11 on what follows it. The revision must close
objection 1 (the satisfaction rule, frees only on a user's act, the generation check, the bulk guard) and objection 2
(the unit below the root, whole heights per square) before anything is locked, because those are the definitions
every invariant test will be written against; it should decide per-tile hashes (5), give direct mode its grant (3)
and incomplete blocks an end state (4), fix the piece key (6), and reorder the build so the pick and the readers land
first and the unpack last (7, 8). With those the design can be called final. Confidence that B is the right model:
about 80%. That L2 is the right layout: about 75%; the residual is real flash and power loss, which only a phone run
settles, and the proposal's fallback to L3 behind the same store interface is sound. That P2 per block is right:
about 75%, resting on reasoning as the proposal admits. That the whole of it fits one wave of fifteen points: under
20%; that the first half as reordered does (core, pick, readers, dataset key, block store and reconciler for areas):
about 60%. Residual risks after the revision: piece build time on a real phone with no server; borders between
schemas; the trunk's loose files on a country-sized low-detail area; and one-way migration of files the user
imported.

## Second look, at aeeb35ee

Read whole at aeeb35ee; `<scratchpad>/cells89b.py` run again; no Gradle, emulator or server. **Verdict:** the shape
is now right and needs no change of design, but it cannot be locked yet: the new text on satisfying, refreshing and
freeing opened 1 blocking and 6 serious holes, each closed by a sentence or two. 2 minor.

### The 17 objections

| # | Status | What is left |
|---|---|---|
| 1 (blocking) | Closed in part | Satisfaction, make before break, the generation and a guard are all there. Left: objections 18 to 21 below, all inside the new rules. |
| 2 (blocking) | **Closed** | See the premise, below. One clause: an area with the map at z11 or deeper and elevation capped at z12 gets exact z12 tiles, so its pieces again have part of their heights; give it the four z12 tiles of each z11 square. |
| 3 | Closed in part | The grant, the row's words and "and" are right. Staging is objection 22. |
| 6 | Closed in part | Neighbours, builder version, T472's figure, discs meanwhile, the overlay, the shipped graph kept: all there. The band's definition and the rebuild after a refresh are objection 23. |
| 8 | Closed in part | The two-wave order is the right one. Steps 2, 7 and 8 are objection 24. |

**Closed** outright: 4, 5 (the hash's definition is objection 25), 7, 9 and 10. Minor ones not closed: **16** in one
word (invariant 10 still reads "3,000 tiles or 50 MB"); on 13 the proposal declines a grace before reclaiming, and
objection 21 says why that needs another look.

**The premise of objection 2.** I was wrong and the correction is right: `DEFAULT_DOWNLOAD_MAX_ZOOM = 14`
(`DirectSources.kt:1448`); 12 (`:1442`) is the browsing depth. Direct-mode downloads do reach elevation blocks; the
hole was real only for areas shallower than a root, which "Wanted, exactly" now covers.

### The figures that changed

- **The question 2 table reproduces exactly** from `cells89b.py`, all three rows. "About 60% of the extra" is 67%, 64%
  and 59%: fair. "Within 9% of the planner" (127 against 139 MB) holds; the prediction "under 75%" has room (65%).
- **"About 3% of all tiles" is right as arithmetic and narrow as a claim.** T442's finding, lines 74 to 77: 79 of the
  changed squares' 1,187 tiles differ in features; times 40% is 2.7%. But those are z14 tiles. A block also holds
  their ancestors, which change when any descendant does and are larger: by the proposal's own bytes per tile that is
  near 10% of a block's bytes. France is then about 450 MB a week, still inside the daily amount, so the conclusion
  stands; write "3% of z14 tiles, perhaps 10% of bytes, unmeasured".
- "14 to 30 ms" is the replace row; the blocks a tap and the 36 taps hold; the inode figure is in T443j's log entry.

### New objections

**18. Serious. "What satisfies a want" and "What a refresh fetches" contradict each other, and "would win the pick"
can refetch everything.** (a) A first download over ground an imported file of unknown schema holds is satisfied
("any dataset"), so nothing is fetched; yet the refresh rule fetches there, since the public copy would win step 3. The
same ground is met and not met. (b) "The area's own source" has no referent: an area is "a shape, a depth per layer, a
name, a reason". Today the source is the phone's one setting, and its key is an address (`CellKey.source`,
`Cells.kt:6-7`). (c) After a server's address changes, its copy is a new dataset at equal depth and schema; it "would
win the pick" at step 4 if a day newer, or at step 5 by the order of two keys, and the whole collection is fetched
again: the case the satisfaction rule was written to stop. Resolve with one predicate used by both downloads and
refreshes: a want is met where the pick among held complete blocks is at least as good, by steps 2 and 3 only, as the
phone's current source would give; a refresh fetches only where that pick is the current source's own and stale. Say
that "source" is the server's announced identity, never its address, and that steps 4 and 5 never start a fetch.

**19. Serious. Rule 1 lets any act delete everything unwanted, and so lifts the guard.** "Blocks no area wants are
deleted in that run" and the guard applies only "with no act of kind 1 behind it". Removing a small area in a run where
"wanted" is wrong for another reason deletes it all, with no unpin and no guard. Resolve: an act frees exactly the set
its confirmation counted (wanted before the act minus wanted after, under one generation); anything else unwanted in
that run goes through rules 3 and 4.

**20. Blocking. Rule 2 deletes an imported file's data, without a tap, when a deeper public copy arrives.** A
"From a file" area holds outdoors blocks to z13. An overlapping area asks z14; the public copy is committed, wins step
2, and by rule 2 the file's blocks are "a copy that lost the pick" and are deleted. The file's area still exists (any
dataset satisfies it) and now shows public tiles; the trail grades cannot be fetched again; and "What would change
this" promises to swap steps 2 and 3 if the owner loses trail grades this way, when the data is already gone. The
answer to objection 11 refuses to drop trail grades "on a day the user did not choose"; this rule does. Resolve: a
loser is deleted only if its dataset can be fetched again and no area was made from it; a file's or a peer's blocks
are wanted by their own area while it exists and go only by Remove or "Update from ...". Say that this overlap is paid
twice. In the first wave the same exemption covers a mounted pack, which cannot be deleted in part.

**21. Serious. The guard is blind to rate and to size, and "unpinned" can mean "deleted".** (a) Rule 3 moves
unpinned blocks to the browsed cache's budget; with that cache at its budget they are evicted at once, and invariant 5
allows it. So below 5% an unpin is a delete with no tap. (b) A fault that drops 4% a run never trips the guard and
empties the store in twenty-five runs. (c) With twenty blocks held, 5% is one block: every release the app makes for
itself (a prefetch ahead that expires, a view's peak names) trips it, and those releases are not "the user's act or a
trip's release". (d) Whether an unpinned block still satisfies a want and is still read by routing is not said.
Resolve: count unpins with no act over a window (say seven days) against what was held at its start, with an absolute
floor; name the app's own releases as acts; an unpinned block is not evicted for a stated time unless the phone is
short of space, re-pins without a fetch, and is read until evicted. That is the grace the answer to objection 13
declined; without it rule 3 protects nothing on a full cache.

**22. Serious. Staging in the browsed cache loses to the budget and brings L1's cost back.** (a) Staged tiles are
evictable; with the cache at its budget a block of up to 3 MB can lose its first tiles before its last arrive and
never complete, each try charged to the host's grant. (b) Invariant 4 and the first prediction now say a kill refetches
"at most the tiles in flight". That needs every tile written durably as its own file before the block's commit: 85
syncs, creates and deletes a block, the 198 s row that L2 was chosen to avoid. Resolve: staged tiles of a wanted,
unfinished block are exempt from eviction and counted in the area's size; they are written without a sync (the
harness's unsynced loose writes cost 0.2 to 0.4 ms a tile, and T279 already treats an empty file as a miss) or kept
in memory and spilled only when a download stops; the invariant then reads "at most the blocks in flight after a kill,
at most the tiles in flight after a stop".

**23. Serious. A piece's key can be read as circular.** "The hash of each neighbour's border band" does not say
band of what. If it is the neighbour's built piece, A's key needs B's output and B's needs A's: no fixed point, and
a change travels down a chain of neighbours. If it is the neighbour's tiles inside the band, a change stops after one
ring and invariant 9 can be tested. Say inputs only, with the band's width, hashed without the builder's ids (or 40%
of pieces rebuild weekly where 16% changed), and say when a refreshed block's piece is rebuilt: ADR 0079's rule (stale
until used, at most once a day) or at the refresh, which at 4.9 s a piece is tens of minutes a week for a state.

**24. Serious. Steps 2, 7 and 8 do not leave the app working as ordered.** Step 7's reconciler compares wanted
with held blocks, and until step 8 every area's tiles are loose files: it sees nothing held and fetches every area
again (in direct mode, shows them unsaved and asks for taps). Either step 8 comes first (it needs only steps 1 and 6),
or step 7 counts pinned loose tiles as staged and assembles blocks from them, which is then the migration. Areas saved
before T466 hold exact tiles, so their edge blocks are incomplete after the move: say that they are fetched, and under
whose tap. Step 2 changes a key every held tile is found by: say the schema is added so that a tile without one reads
as the public schema, or step 2 alone orphans the store.

**25. Minor. The tile's content hash is not defined.** ADR 0079 found one tile's bytes differ by transport. Say the
hash is the server's, over decoded content without ids, stored as listed; a block that arrived with none (the public
host, a file) refreshes whole the first time.

**26. Minor. Elevation's pick falls to "the newer data" between sources**, so a public copy fetched later outranks a
server's finer survey at the same zoom. ADR 0079 item 9's rank belongs between steps 2 and 4 for elevation.

### Can it be locked?

Not as it stands; after these sentences, yes. No further option work or measurement is needed. To change: "What
satisfies a want" and "What a refresh fetches" (one predicate, steps 2 and 3 only, the source's identity: 18); freeing
rule 1 ("the set its confirmation counted": 19); rule 2 (not for a dataset that cannot be fetched again, nor a mounted
pack: 20); rules 3 and 4 (the window, the floor, the app's own releases, a time before eviction: 21); "Browsed tiles
... are the staging place", invariant 4 and the first prediction (22); "the hash of each neighbour's border band" and
when pieces rebuild (23); build steps 2, 7 and 8 (24); invariant 10's "or"; "3% of z14 tiles"; and 25 and 26.

With those, I would promote it. Confidence in B, L2 and P2 is unchanged (about 80, 75 and 75%); that the first wave
fits fifteen points as now ordered, about 60%.

## Third look, at 2825de32

Read: the diff from aeeb35ee and the paragraphs around it. No Gradle, emulator or server. **Verdict:** both departures
are sound, and the first is better than what I proposed. Two sentences are still missing; the rest is wording.

**Objections 18 to 26.** Closed: 19, 20, 21, 22, 23, 25, 26. Closed in part: 18 (objections 27 and 29) and 24
(objection 31). On 21, dropping the guard and the unpinning is right: with deletes tied to a recorded release, no
fault in "wanted" has a path to a delete, and no share, window or floor is left to tune. I tried the states asked for:
- *A release killed half-way, then an edit that wants the ground again.* Safe: the record resumes, each block is
  checked against the current list, the wanted one stays and meets the want with no fetch.
- *A protected block incomplete under a deeper want.* Safe: the want is unmet, the source's block is fetched and wins
  step 1, the file's copy stays, the ground is paid twice and the row says so. Drawn and routed from the source's copy.
- *A changed address, a new version.* Safe: met by steps 2 and 3; the dates are equal, so nothing refreshes.

### New objections

**27. Serious. A refresh from a source that is worse than what is held either loops or drops detail without a tap.**
The phone holds outdoors blocks from the user's server; the source is then set to the public host, or to a server
with the plain schema. The ground is met. It is also refreshed: "the source's data is newer than the picked block's
and the block is not protected". The public block is fetched and committed, and loses step 3 to the older outdoors
block. If the loser is kept or deleted, the pick is still the old block, still older than the source, and the same
ground is fetched at every refresh for ever: taps and the host's bytes for nothing in direct mode, the daily amount
for nothing with a server. If "replaced block by block" means the outdoors block goes, trail grades are lost with no
confirmation, which the answer to objection 11 rules out. The same holds for a source shallower than what is held.
Closing sentence, in "When met ground is refreshed": "and only where the source's block would be at least as good as
the picked one by steps 2 and 3; where it would be worse the ground keeps its age, and the row shows that age and
offers 'Update from <the source>' with what is lost, as for a file."

**28. Serious. Protection outlives the area it belongs to, leaving ground frozen with no lift.** A file's area F
overlaps an ordinary area X. The user removes F. The release is "what was wanted before the act and is not after",
so the file's blocks under X are not released: X still wants that ground. They stay protected ("never refreshed over
and never deleted for losing a pick"), but the row that showed their age and offered "Update from ..." is gone.
Closing sentence, in "Protected blocks": "Protection lasts as long as the block's own area: when that area is removed
or reshaped away from a block that another area still wants, the block becomes an ordinary one, refreshed and
replaced like any other, and the confirmation says so."

**29. Minor, wording. "Newer" is not defined between sources.** A block's "source's version" is a string of one
source; the public host announces a build, not a date of data; elevation sources announce neither. Add: "Newer means
a later data date, which a server announces and the public host's build name carries; versions of two sources are
never compared; a block or source with no data date counts by fetched-at under ADR 0060's ages (30 days for the map,
365 for elevation)."

**30. Minor, wording. The check at a commit was dropped with the old rule 5.** A refresh that is rewriting a block
to z14 when the user lowers the detail, or a download that ends after its area went, commits ground no release will
ever name: it stays, and the "frees" figure the user confirmed is wrong. No map is lost. Add after "just before it
goes": "A commit is checked the same way: tiles, levels or staged tiles that no area wants at that moment are dropped,
not committed. Less detail releases the levels below the new depth; the block is rewritten, then replaced."

**31. Minor, wording.** (a) Between steps 7 and 8 the old walk still runs and counts loose tiles, so it would see the
assembled areas as empty; step 7's own text already needs the reconciler ("fetched like any missing ones"). Write:
"Steps 7 and 8 merge together." (b) "Update from ..." should fetch first: "fetches the source's blocks and releases
the file's as each is committed", or a tap offline blanks the ground. (c) The Storage screen's Remove is an act of
kind 1; list it. (d) A peer's blocks that the current source could give again need no protection: "came with an
imported file, or from a peer where the source has no such dataset".

**Lock it** once the two sentences of 27 and 28 are in; 29 to 31 can go in with them or into the ADR's text. No further
look is needed.
