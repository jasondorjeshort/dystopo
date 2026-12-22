# 0079. Wants over one cell store, and elevation sources as data

Date: 2026-12-03
Status: accepted (the technical decision after the critic; the owner chose "Promote parts 1 and 2", 2026-12-03, by
multiple choice; what users see is built as written in alpha and adjusted afterwards, ADR 0031; amended 2026-12-05, below)
Superseded in part by 0089 (`0089-one-kind-of-map-download.md`): items 4 and 5, the "Pack behind the want" rule, the shape of item 2's cell.

Record: proposal `../proposals/0079-one-model-for-map-data-wants-a-cell-store-and-sources-as-data.md` (parts 1 and
2; its part 3, bulk map data without a central server, is not decided here) and `../proposals/0079-critic-review.md`
(3 blocking, 10 serious, 5 minor; all accepted, one with change). Prior art: the proposal's two surveys of
2026-12-03. Supersedes in part: the area record of ADR 0027 and ADR 0041 (the shapes, the cover, the manifest between
devices and the version rules stand) and ADR 0056's join of two lists (the noun and the chip stand). ADR 0060 is
not superseded in any part; this decision is built on its ledger.

## Context

The owner, 2026-12-03: offline maps, tiles and downloads "should all be the same thing. Each thing is a polygon that
gives its resolution. Overlapping polygons don't need to duplicate, but take the highest resolution from the two";
sources should be formalised by "what each source covers and what it is lacking"; no central server. Read in the
code at 0910f1c4: the phone holds archive files (packs), areas as pinned tiles and cached tiles, joined only at read
time by `packs/Holdings.kt` (ADR 0066); an area's shape cannot change; "Download this area" and "Draw an area" are
two entrances; of ADR 0060 only the store's move is merged, so there is no cell ledger; `BestSource`
(`sources/elevation/LidarSource.kt`) lays the elevation sources in an order written in Kotlin, and the registry's
coverage is a sentence and sometimes a box. The critic measured that the same tile is a gzip member in the public
planet file and plain bytes from the instance, so nothing here may rest on a hash of bytes as they arrive.

## Decision

**1. The want.** A want is what the user or the app asked for: a shape (ADR 0041's polygon, corridor or box, or a
named region), a depth per layer (elevation, map; ADR 0075's four details are presets over them), flags for routing
and search, a name, and a reason (the user's own, "held for this trip", "seen from the Horizon view", "roads for long
routes"). Wants replace the area records and the packs' rows; the Offline maps list shows wants, under ADR 0075's
two headings by reason, plus the built-in overview's row, which has none. Existing area records and packs are
migrated (ADR 0033); a record a build cannot read is kept opaque as ADR 0041 §2 says.

**2. What is held.** ADR 0060's cells, key unchanged: `(source, route, z, x >> k, y >> k)`, the content version a
field. A want asks a mask per cell; the store wants the OR of all wants' masks. Extending, shrinking, changing a
depth and removing a want are one act: recompute the union, fetch wanted minus held, release held minus wanted
(the cache's budget then treats released tiles as any browsed tile). No cell belongs to a want. No content id is
introduced; ids stay ADR 0060's, per instance, for staleness.

**3. Adds and frees.** Before any change the row or the picker says what it adds and what it frees, in bytes,
counting a cell shared with another want as neither.

**4. An archive stays a pack.** A PMTiles pair is read through `Holdings` as today and is not in the ledger. The
planner subtracts a pack's coverage (from its directory, at plan time) from wanted minus held, so a want a pack
covers fetches nothing there. A pack arrives with a want of its own bounds; its row's size is the file's. Removing
that want removes the file unless another want is satisfied by it, which the confirmation says in words.

**5. The map layer's schema is per want.** A want is drawn from the public schema, or from the outdoors profile
where a pack covers the whole want; the change is one act with its size. `Holdings` keeps its per-tile rule and
never mixes two schemas in a tile.

**6. Derived data.** ADR 0073's A graph and the search rows are keyed by the cell set of their partition (this
replaces the area fingerprint). They are used while stale, rebuilt at most once per refresh of a want and only for
partitions whose cells changed; a route planned meanwhile carries "Map updated since this was built".

**7. One entrance.** "Download this area" opens the polygon editor on the visible rectangle; a want's row has "Edit
shape", which opens it on the stored shape; both show item 3's line as the shape moves. A pack's own want is not
reshaped: its row offers "Draw an area inside it". Strings and screenshots in the task report (ADR 0031).

**8. Elevation sources as data.** Each `dem` entry of `sources.json` gains `type` (`dtm` or `dsm`), `resolutionM`,
`captured`, `verticalDatum` and `geoid` as ids, `accuracyM` where the provider states one, `access` (a catalogue
collection, a fixed tile-name scheme, or a search API), `lifecycle` (`fixed` or `ongoing`), an optional `priority`
with a `why`, and `footprint`: a z10 tile mask as rows `[y, x0, x1]` with its date, built by a devtool command from
the providers' catalogues and tile grids and shipped as a resource.

**9. The rank.** `BestSource`'s order is computed per output cell size: finer effective resolution first, at the
same class bare earth over a surface model, then newer capture; `priority` wins where set. Overlapping lidar
surveys stay newest on top. The merge stays priority with `NaN` fall-through and the feather. **No averaging.**

**10. The footprint gates only `fixed` sources.** For an `ongoing` source the provider's live index stays the truth
when there is a network; the footprint is the planner's estimate and the offline answer. `GET /holdings` reports
each footprint's date; a devtool flag and a debug route bypass the gate.

**11. Named regions** (countries, states) are shipped cell masks built by the same command from Natural Earth's
admin 0 and admin 1 with a buffer, the simplified outline only drawn; a region that crosses the antimeridian is two
parts.

**Build order.** (1) ADR 0060's step 3, cells with the ledger and S1; (2) the want record, the union and
difference, adds and frees, pack satisfaction, the migration; (3) the editor as the one entrance; (4) the source
fields, the footprint command and the rank, beside 1 to 3; (5) named regions in the picker.

**Out of scope, each with its trigger.**
- Bulk map data without a central server (a range cut from a planet archive, a signed catalogue of mirrors,
  content ids, mounted archives in the ledger): the proposal's part 3. Revived as its own proposal when the
  measurement chore (T442) reports and the public host has answered the owner's question, or by 2027-01-15 without
  the answer.
- A seam bias correction where a surface model lies under bare earth: built only if T442 measures a step the
  feather leaves at a forested edge.
- The iOS transfer driver: decided when the iOS port starts. The desktop app: its own proposal, with the owner's
  choice on shipping the LGPL builder; until then the desktop holder is `devtool serve`.
- Android's user-initiated transfer job and the stop reasons on a row: with part 3's proposal, or earlier as its
  own task if a download on Android 15 meets the six-hour limit in the owner's use.

**Amended 2026-12-03 (wave 55's plan; two read-only surveys and the plan's critic; the coordinator's, technical).**
- Item 8's fields: one `resolutionM` cannot describe a source with two products or with overviews, so an entry
  lists `products` (each with its id, `resolutionM` and footprint); `captured` is a range (`from`, `to`);
  `verticalDatumId` and `geoid` are new ids beside the free-text `verticalDatum`; `priority` is pairwise (`over`
  an id, with its `why`), not a number. `lifecycle` means the footprint: `fixed` only when the footprint covers at
  least 99 percent of the source's country, otherwise `ongoing`; content refresh stays `updateCadence`.
- Item 9's order, made exact: the larger of native resolution and output cell, in steps of a factor of two; bare
  earth over a surface model; the finer native resolution; the newer capture only between two products of one
  provider; the id. The read cut-offs by cell size are a cost rule apart from the rank. Guarded by an order test
  at every cell size and a compare against the hand order, since no golden reads the composite.
- Item 10: a source that is `ongoing` and reads a pinned list (no live index) keeps the list as its truth.
- Items 1 to 4: the want's stored form is `../proposals/0079-the-want-record-specification.md` (T451, two critic
  rounds, adopted 2026-12-03): the zoom triple stored and the depths derived; a list of asks on one want per
  content; a local id beside the content id of today's area form, so manifests, the server and peers do not change;
  one store file, with stubs under the old names that a v0.1.53 build keeps opaque; two layers, a sky view's read
  a map want with a view ask; item 4's rule for a pack kept, with an explicit "Remove anyway".

## Consequences

- Easier: overlapping maps cost their overlap once by rule; a change of shape costs the difference; the ideas
  that wait on cells (subscriptions, distance-aware detail, the split between phones) have one record to write
  against; a new elevation source is a registry entry and a footprint.
- Harder: the union must stay cheap over tens of GB of holdings; the migration turns two stored records into one,
  and a want (per-layer depths, flags, pack satisfaction) has no area-record form, so leaving this means a
  migration that loses those or keeping the record under another name.
- Maintained: the footprint files (a devtool run when a fixed source changes; ongoing ones age and say their
  date); the `priority` overrides, each with its `why`.
- Rejected: three objects with cells for areas only (two entrances and remove-and-redownload stay); archives
  mounted in the ledger with a content hash as identity (bytes differ by transport, elevation has no canonical
  bytes, a third record of presence); everything as archive files (every edit rewrites files); an explicit order
  only for sources (every new source judged against all others by hand); a computed rank with no override.
- Would supersede this: part 3 proving a canonical content id, which would bring archives into the ledger.

Predictions (the trigger scan reads these).
- Prediction, check at the merge of build step 2: on the sweep's emulator, removing one of two overlapping wants
  fetches zero bytes and frees exactly the bytes of the cells outside the other.
- Prediction, check at the merge of build step 2: the union and difference over the largest holding in the sweep
  take under one second on the emulator. If not, wants keep a cell mask on disk.
- Prediction, check two releases after build step 4 ships: no golden changed outside the places its task report
  listed, and at most three entries carry `priority`.
- Prediction, check by 2027-06-01: a phone that never saw a desktop holds the state around `rainier` after at most
  one tap. If not, part 3 failed and the phone-only user is where ADR 0074 left them.

## Amendment 2026-12-05 (wave 55's second half; the owner's answers by multiple choice, the rest the coordinator's after the critic)

- The specification's "v0.1.53" (the frozen reader, the downgrade, the old peer, the second fixture) means the last
  release before pass 2 ships: v0.1.54-alpha. Pass 2 (T444c) comes before T443c, so the per-cell summary lives in the
  want's progress and there is one migration.
- A roads row (T434) writes no stub: a downgrade round trip loses the row in the old build and its tiles come back by
  its own tap, a cost the downgrade run states; ADR 0033's "never drops silently" is met by this line and the report.
- The owner: "Download this area" always opens the polygon editor once polygon downloads build routing and search, and
  "Keep offline around here" opens it with the circle drawn; a shape that fills its box, where the box fits the server,
  is downloaded as a pack of that box behind the want, so trail detail and the shipped graph are kept ("Pack behind the
  want"); the outdoors style for tile areas is a later proposal.
- Item 6's partition is the cell: a z14 vector cell is one z11 graph tile (ADR 0049's C), so the graph and the search
  rows are rebuilt by changed cell (the owner: "Build it now").
- After round 2's critic: the countries' card, the radius chips and the typed radius go (the owner: "Remove both"). The
  coordinator's: a state is a polygon with the tolerance as buffer, as a country is (no `region` kind yet); a pack
  subtracts from a want per whole cell (item 5 read per tile); the vehicle rule takes drawn rectangles, polygons and
  circles filling at least half their box (a starting figure, measured in T445's report), never a named region; a
  circle stays the `around` kind; Edit shape on a pack-backed want fetches the added area as tiles and keeps the pack.
- After T459 (proposal `../proposals/0081-the-partition-is-the-cell.md`, its 19 objections answered; the coordinator's):
  item 6's graph partition is the z11 tile, a z14 piece plus a z13 piece only where a Less want holds area no z14 tile
  covers (rule (iii), monotone); search is a z8 shard split down to z10 by tile bytes with hysteresis, plus one overview
  shard for z6 and z7; pieces are shared by every want, used stale and rebuilt on use at most once a calendar day or after
  a tapped refresh; a partition builds from held data only, elevation at z13, and starts no fetch (so a Full want's climb
  figures come from z13, shown in T457's report). Borders join by the tolerant twin (100% of 807 crossings within 1 m).
- After T456's measurements (2026-12-05), the owner: the z13-to-z14 seam left 41 to 63 seam nodes in 200 with no twin,
  past proposal 0081's 1 in 50 trigger; "Deepest needs to win", and, by multiple choice, whole cells ("my original idea
  was we'd have this grid and if you downloaded an area if anything in it was requested it would go to that resolution").
  Item 2 now reads: a want asks whole cells; any tile of a cell a want's cover reaches makes the whole cell wanted, in
  every layer, and a cell is held at the deepest depth any want asks of it. A download grows to whole cells at its edges
  (a z14 cell is one z11 tile, about 15 km on a side at mid-latitudes). Item 6 follows: a z11 partition is never mixed;
  it is built from z14 when a z14 cell is held there and from z13 only when none is, so rule (iii)'s cut piece goes.
  The seam between depths stays at partition borders, joined by the twin at a tolerance T457 measures. Built by T466
  (pure) and read by T457. The coordinator's, after T456: the twin ambiguity over 1 in 200 (Greenwich 7.6, London 7.1)
  is answered by building a cell's neighbours' border bands together when a partition is built (proposal 0081's
  response; a changed cell dirties up to eight neighbours), in T457.
