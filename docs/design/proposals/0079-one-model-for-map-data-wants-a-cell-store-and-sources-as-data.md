# 0079. One model for map data: wants, one cell store, sources as data, and bulk without a central server

Date: 2026-12-03
Status: under review (revised on the critic's 18 objections, `0079-critic-review.md`: one document, three parts;
parts 1 and 2 are put for promotion, part 3 is a direction that returns as its own proposal after measurements)

## Question

The owner, 2026-12-03: "With the map packs, tiles, and downloads I strongly think these should all be the same
thing. Each thing is a polygon that gives its resolution. Overlapping polygons don't need to duplicate, but take the
highest resolution from the two"; sources should be formalised by "what each source covers and what it is lacking
that needs to come from somewhere else"; "I really don't want users to worry about the source"; downloads and
building run "in the background, with notifications"; and "The goal is not to have any central server", with distributed
servers on users' desktops, "possibly supported by a central rally point", on Android, iOS and Windows/Linux
desktop. Today the phone holds three different objects (offline maps as archive files, areas as pinned tiles, cached
tiles), the elevation merge order is written in Kotlin, a whole state's map exists only where someone ran the
desktop tool, and of ADR 0060 only the store's move is built. The owner asked for one proposal; the critic showed
it held five decisions, four without options. So this document keeps the whole picture and decides in parts:
**part 1**, the model of what the user asks for and what a device holds; **part 2**, sources and their coverage as
data, and the merge rule; **part 3**, bulk map data with no central server, recorded as a direction with its open
choices and the measurements that must come first. In ten years a new source, a mirror, a peer and a platform
should each be an entry or a driver, never a new kind of download.

## Constraints that matter here

- Platforms: JVM and Android now; iOS and a Windows/Linux desktop app are in scope for the design (the owner,
  2026-12-03). The planner, the store's rules and the catalogues are pure Kotlin in `shared` commonMain; only the
  transfer driver and the notification are per platform. Permissive dependencies only; offline first; every feature
  agent-drivable; agents write all code; the design goals (ADR 0025).
- **No central server** (the owner, 2026-12-03). Answered by multiple choice the same day: a static file mirror the
  project pays for is "Allowed, one of many"; a phone-only user gets "Public schema, richer from peers"; the question
  to the public tile host about its planet file is drafted for the owner to send, and that file is usable only on
  a yes.
- A user must not need a desktop to get a state's map; a user with a desktop may serve their own phones and others.
- Free shared sources: the literal terms and fair use (`CLAUDE.md`, Rules). The public tile instance's terms: "at
  most 3,000 tiles and at most 50 MB" per offline download, "at most 4 parallel requests", larger areas "as several
  separate downloads", each started by the user; ADR 0060's "no background refresh from the public instance" and
  ADR 0074's "finishing a part never starts the next" stand. No Wi-Fi gates (ADR 0023).
- What stands and is built on: ADR 0060's cell, ledger, staleness, failures, transports T1 and T2 and refresh
  settings (accepted; only its step 2, the move, is merged); ADR 0066's one lookup with depth first
  (`packs/Holdings.kt`); ADR 0041's polygon and tile cover; ADR 0056's noun; ADR 0075's rule that every holding is
  listed; ADR 0073's two routing layers; ADR 0046's resumable download.
- Elevation is `Float` metres in EGM2008 with `NaN` for no data; coverage edges are feathered with `Composite.over`.
- Alpha (ADR 0033): stored formats may change with a migration; ADR 0031: what users see is built and shown; a new
  data flow is flagged, not guessed.

## Prior art

Two read-only surveys of 2026-12-03 (ADR 0044, technical variant), corrected by what the critic measured.

**Merging elevation sources.** The common practice (Mapterhorn's pipeline read from its code, USGS's seamless 1 m
product, the Tilezen terrain tiles): rank sources by resolution, then recency or quality; one source per pixel;
no-data filled from the next source down; smoothing only in a narrow band at the seam. Nobody averages a lidar
model with a global one. Averaging is used only for repeated observations of one sensor with a per-pixel error map
(TanDEM-X raw DEM fusion, inverse variance, about 5 to 8% gain in standard deviation). No surveyed mosaic handles
the step where a surface model (Copernicus) meets bare earth under forest. Delta Surface Fill (Grohman, Kroenung
and Strebeck 2006) is a void-fill method that carries the difference at a void's edge into the fill; a bias taken
along a seam and feathered out is its relative, not the method itself. Laplacian pyramid blending is not used on
elevation by any project read. Our 300 m feather (ten cells of the coarser source) is within practice.

**Coverage as data.** STAC is the standard catalogue; swisstopo, LINZ, NRCan and Copernicus publish it, 3DEP's
footprints are the WESM work-unit file (3.83 GB as published, the critic), Kartverket and BEV use fixed tile
grids. Mapterhorn keeps one metadata record per source and polygonises coverage into one small vector archive a
client reads to credit the visible sources. Provenance is per tile as a list of source ids (Tilezen).

**Bulk map data without a build server.** Every established offline app ships files built centrally from servers
or donated mirrors; none builds from raw OpenStreetMap on a phone. The outlier that needs no server is a planet
archive clustered so that a region is a few byte ranges. Public planets: OpenFreeMap weekly (the OpenMapTiles
schema we already draw; the critic read run `20261122_124456_pt`: 87.6 GB, clustered, z0 to z14, a cold tile in
three requests, 0.46 to 1.5 s to first byte; its README calls range latency on such files "terrible"; its terms
are silent on the planet files), Protomaps daily (its own schema, z15, about 120 GB; "hotlinking to these downloads
are discouraged"), VersaTiles (Shortbread, no terms stated). `sac_scale` is absent from OpenMapTiles (the critic);
full outdoor detail comes only from our Planetiler profile on a raw extract. An aligned 8 by 8 block of tiles is one
contiguous run of Hilbert ids, so a cell, and any aligned block of cells, is one byte range in a clustered archive
(the critic). **The same tile is a gzip member in the planet file and plain bytes from the instance** (the critic,
measured), so a hash of bytes as they arrive does not identify content.

**Distribution.** Common practice: a static origin, a mirror list shipped in the app, a hash per file; a
zero-egress bucket holds 120 GB for about $2 a month. Content-addressed chunk stores (desync, OSTree, Steam's
depots; ADR 0060's prior art) make holders interchangeable for identical bytes. Torrents and IPFS are awkward in
the background on phones.

**Background work.** Android 14+: a user-initiated data transfer job (scheduled while the app is visible, outside
standby quotas, with a notification; the system or the user can stop it). Android 15's limit of "6 hours in a
24-hour period" on a `dataSync` foreground service already applies to this app (target 35). iOS: a background
`URLSession` hands whole transfers to the system and penalises many small tasks; `Range` on such a task is not
documented either way; iOS 26's continued processing task starts in the foreground and can be ended abruptly.
Desktop: nothing restricts a process.

## Part 1. The model: options

### A. Keep three objects; finish cells for areas only

Offline maps stay archive files with a box, areas become ADR 0060's cells, the cache stays a cache; ADR 0066's
lookup joins them at read time. An area cannot share tiles with another by rule (only by the store's accident), a
change of shape is remove and download again, and "Download this area" and "Draw an area" stay two entrances. Cost:
ADR 0060's remaining steps only. Risk: subscriptions, distance-aware detail and the split between phones (ideas of
2026-11-22) are each written against two records. Exit cost: none; nothing new is stored. Moving parts: the ledger.

### B. Wants over ADR 0060's ledger; an archive stays a pack that satisfies a want (recommended)

- **A want** is what the user or the app asked for: a shape (ADR 0041's polygon, corridor or box; a named region is
  a shipped cell mask with a polygon outline for drawing), a depth per layer (elevation, map; ADR 0075's four
  details are presets), flags for routing and search, a name and a reason (the user's, "held for this trip", "seen
  from the Horizon view", "roads for long routes"). The Offline maps list shows wants, plus the built-in overview's
  row (ADR 0075), which has no want.
- **What is held** is ADR 0060's cells, their key unchanged: `(source, route, z, x >> k, y >> k)` with the content
  version a field. A want asks a mask per cell; the store wants the OR of all masks. Extend, shrink, raise or lower
  a depth and remove are one act: recompute the union, fetch wanted minus held, release held minus wanted. No cell
  belongs to a want, so removing one want never costs another a download. Before a change the row says what it adds
  ("adds 120 MB") and what it frees. **No content id is needed for any of this**; ids stay what ADR 0060 made them
  (per instance, for staleness) until part 3.
- **An archive** (a PMTiles pair from a desktop or a mirror) stays a pack, read through `Holdings` as today and not
  in the ledger. A want whose shape and depths a pack's directory covers is satisfied by it and fetches nothing
  there; the planner subtracts the pack's coverage (computed from its directory at read time) from wanted minus
  held. A pack arrives with a want of its own bounds, so it is a row like any other; its row's size is the file's,
  surplus included. Removing that want removes the file unless another want is satisfied by it, which the
  confirmation says.
- **The map layer's schema is chosen per want, not per cell:** a want is drawn from the public schema or upgraded to
  the outdoors profile as a whole (one change, its size shown) where a pack covers it; `Holdings` keeps the per-tile
  rule for what is drawn, and never mixes two schemas inside a tile.
- **Derived data** (ADR 0073's A graph, the search rows) is keyed by the set of cells of its partition, replacing
  the area fingerprint; it is usable while stale, rebuilt at most once per refresh of a want and only for
  partitions whose cells changed, and a route planned meanwhile says "Map updated since this was built".
- Meets the constraints: the owner's sentence holds for everything kept as tiles; nothing here needs a server;
  the terms are kept because the transports and their rules are ADR 0060's and ADR 0074's, unchanged.
- Cost: ADR 0060's step 3 (cells with S1) first, then the want record with the migration of area records and of
  packs' rows, the union and difference, the editor as the one entrance: four or five tasks over two waves.
- Risks: the union over the owner's real holdings (tens of GB) is unmeasured; a pack that half covers a want leaves
  a join the user sees as two depths (ADR 0066's edge join is the answer and is built).
- Exit cost: a want with per-layer depths, flags and pack satisfaction has no area-record form, so leaving means a
  migration back that loses the flags, or keeping the want record under another name; the tiles and packs
  themselves are untouched. Moving parts: the ledger (ADR 0060's), the want file, the planner's subtraction.
- Settings (ADR 0044): none new; ADR 0060's refresh settings stand.

### B+. As B, with archives mounted in the ledger and every cell identified by a content hash

The first draft's recommendation: a cell's bytes live in the store's tree or in a byte range of a mounted archive,
its identity "the hash of its tile hashes", so a mirror, a peer and a public archive are one thing to the code.
The critic's objections 1 and 4 stand against it: bytes differ by transport (measured), elevation is rendered on
the device and has no canonical bytes, a cut cell has no id, and the ledger would be a third record of presence
beside `TileIndex` and the archive's own directory, wrong whenever a file changes outside the app. It is the
natural end of part 3 if a canonical id proves out there; not chosen now. Exit cost: high (an id scheme in stored
data and in released apps). Moving parts: a hash pass over every archive, a listing per archive.

### C. Everything is an archive

Every want materialises as PMTiles files (the phone already writes one, `online/LocalPackBuild.kt`). One reader,
and a want is shared as a file. But overlap duplicates bytes unless archives are per cell, an archive cannot change
in place (`PmtilesWriter` clusters in tile order; the triage note of 2026-11-02), so every edit and refresh rewrites
files, and staleness per cell needs a ledger anyway. Exit cost: archives unpack to tiles. Moving parts: a rewrite
job per edit and room for two copies while it runs.

## Part 2. Sources as data: options

### S1. A computed rank

Registry entries gain descriptive fields and `BestSource`'s order is computed: finer effective resolution first, at
the same class bare earth over a surface model, then newer capture. Adding a source is an entry. Risk: a nominal
resolution does not say when a product is a resampling of a coarser one, and the right order depends on the output
cell size (`LidarSource.useful` already drops lidar above a 20 m cell); a surprise is fixed only by changing the
rule. Exit cost: the fields stay useful; the rule is one function. Moving parts: none at run time.

### S2. An explicit order

Each entry carries `priority`, a number; the stack is sorted by it. Predictable and exactly today's behaviour as
data. Risk: every new source needs a judgement against all others, and the reasons live in commit messages.
Exit cost: none. Moving parts: none.

### S3. Computed, with `priority` as the override (recommended)

S1's rank per output cell size, with an optional `priority` that wins where set, each use carrying a `why`. Today's
fixed order becomes data with at most the US and Canada overlap needing the override (to be shown by the goldens).

**Under any of them:**
1. Fields per `dem` entry: `type` (`dtm` or `dsm`), `resolutionM`, `captured`, `verticalDatum` and `geoid` as ids,
   `accuracyM` where stated, `access` (a STAC collection, a fixed tile-name scheme, or a search API), `lifecycle`
   (`fixed` or `ongoing`), and `footprint`: a z10 tile mask as rows `[y, x0, x1]` with its date, built by a devtool
   command from the providers' catalogues and tile grids and shipped as a resource.
2. **A footprint gates only `fixed` sources.** For an `ongoing` one (3DEP lidar, HRDEM, LINZ) the live index stays
   the truth when there is a network, as `LidarSource` asks it today; the footprint is the planner's estimate and
   the offline answer. `GET /holdings` reports each footprint's date; a devtool flag and a debug route bypass the
   gate.
3. The merge stays priority with `NaN` fall-through and the feather. **No averaging.** Overlapping lidar surveys
   stay newest on top. A seam bias correction (the difference along the edge where a `dsm` lies under a `dtm`,
   feathered out over the band) is built only if the measurement shows a step the feather leaves.
4. Provenance per output tile stays the list of source ids; attribution in a view is the ids of the tiles shown.
5. A named region is a shipped cell mask built by the same command from Natural Earth's admin 0 and admin 1
   (public domain, 14.9 MB zipped at 1:10m before masking), with a buffer so a coast or a river border is inside;
   curves and islands cost nothing in a mask, and the simplified outline is only drawn.

## Part 3. Bulk without a central server: the direction, not yet a decision

What the first draft proposed and the critic showed to be unready. Recorded so the measurements aim at it; it
returns as proposal "bulk without a server" with real options.
- **The route:** a region cut from a clustered planet archive by byte ranges (a cell or an aligned block of cells is
  one range; the transfer unit is a block of about 16 to 64 MB, the ledger unit stays the cell), from a mirror that
  permits it; beside ADR 0060's T1 (the public instance, user-started parts) and T2 (peers), which stay.
- **The rally point** as a signed static catalogue of archives, hashes and mirrors. Open: who signs (TLS and a
  hash with no signature; a pinned key per catalogue; a project root with a delegated catalogue key, never the
  release key), sequence and expiry, rotation and the sentence a phone shows when a key is retired; a catalogue's
  reach (only the archives it lists, never ahead of the project's without the user choosing it per want); derived
  data accepted only from the project's key or the user's own paired desktop; the consent sentence for "this
  server sees which areas you download" (a new data flow, the owner's); the weekly job that lists and signs a
  planet run, who runs it and where (if the answer is the owner's desktop, that is the single point this design
  must then name).
- **Content ids**, if wanted: a hash over the decoded tile payload, equal only among copies of one build of one
  schema; elevation rendered on a device identified by its inputs, never by bytes; a cut cell verified per tile;
  the two tiles the critic measured as the test vector. One total order of builds per layer; a cell is never
  replaced by an older build.
- **Platforms.** `shared` plans requests as whole byte ranges with resumable results. Android: a user-initiated
  data transfer job for what the user starts; building runs inside it only while it fetches, otherwise as expedited
  work with a time budget per partition; the row says why a job stopped, and a debug route reports the last stop
  reason; ADR 0046's chain stays the floor below 14 and for refresh. iOS: its own decision when the port starts
  (per-cell files beside the archive if `Range` is refused there). Desktop: its own proposal (toolkit, packaging,
  and whether an app may ship `tilebuild`'s LGPL builder: the owner's choice); until then the desktop holder is
  `devtool serve`.
- **A pre-merged public terrain archive** is further off: 512 px WebP needs a decoder, no datum is stated, 151
  sources must be credited. An idea file, not part of this decision.

## Recommendation

**Part 1: B. Part 2: S3. Part 3: measure, then propose.** B is the owner's model stated exactly for everything kept
as tiles (a polygon with a resolution; overlaps held once; an edit downloads the difference), it is ADR 0060 and
ADR 0066 carried to their end, and nothing in it is thrown away whichever way part 3 lands. A changed flow ("Download
this area" opening the editor, a pack's row becoming a want) is shown to the owner in the task reports (ADR 0031).

**Build order.**
1. ADR 0060's step 3: cells with the ledger and S1 staleness, as accepted.
2. The want record over the ledger: the migration, the union and difference, adds and frees, pack satisfaction.
3. The editor as the one entrance ("Download this area" opens it on the visible rectangle; a row's "Edit shape").
4. The source fields, the footprint command and the rank (devtool and `shared`; may run beside 1 to 3).
5. Named regions as masks in the picker.
6. In parallel, a measurement chore for part 3: bytes, requests and time to cut the state around `rainier` at z13
   and z14 from the public planet file, from a desktop and from a phone on mobile data, and the requests it costs
   the file's host; the public instance's tile count for the same shape; the share of z14 cells whose decoded
   content differs between two consecutive runs; the size of a per-cell listing; Planetiler's time and memory for
   that state; footprint sizes; the seam step at a forested Copernicus edge with and without the bias correction.

Supersedes on promotion: the area record of ADR 0027 and ADR 0041 (the shape and the cover stand) and ADR 0056's
join of two lists (one list of wants; the noun stands). ADR 0060 is not superseded in any part.

**Predictions (for the ADR's scan).**
- At the merge of step 2: on the sweep's emulator, removing one of two overlapping wants fetches zero bytes and
  frees exactly the bytes of cells outside the other.
- At the merge of step 2: the union and difference over the largest holding in the sweep take under one second.
- Within two releases of step 4: no golden changed outside the places its task report listed.
- By 2027-06-01: a phone that never saw a desktop holds the state around `rainier` after at most one tap. If not,
  part 3 failed and the phone-only user is where ADR 0074 left them.

## What would change this recommendation

- The union and difference over the owner's holdings take more than a second: wants keep a cell mask on disk.
- The goldens show the computed rank wrong in more places than `priority` can carry in a handful of entries: S2.
- Step 6 shows two consecutive planet runs differ in most cells: per-cell refresh is no better than a whole
  download, and part 3 is designed around whole regional archives.
- The public host answers no and no archive in a schema we draw may be mirrored: part 3's phone-only route is a
  mirror of our own profile's archives from a volunteer's desktop, or ADR 0074's parts.

## Claims to verify

Checked by the critic (`0079-critic-review.md`, Claims verified): no ledger in the code and only ADR 0060's step 2
merged; the planet file's size, clustering and request counts; the terms as quoted; Android's two claims; the
prices and the 2 GiB asset limit; `sac_scale` absent from OpenMapTiles; WESM's size; Natural Earth's size.
Still open, for step 6 or part 3's proposal:
- The licence under which the public planet file may be copied to a mirror (ODbL as a produced work or a database).
- `sac_scale` in the Protomaps and Shortbread schemas (not re-read).
- iOS: `Range` on background download tasks; the continued processing task's network allowance and time limit.
- Planetiler's time and memory for a state; the footprint masks' sizes (unmeasured).
- ed25519 in pure Kotlin under a permissive licence (one thin MIT candidate, the critic; `dependency.md` if used).

## Critic's objections and responses

Review: `0079-critic-review.md` (3 blocking, 10 serious, 5 minor; verdict "revise and split").

1. **Blocking: the cell id is not transport-independent.** Accepted. B needs no content id and keeps ADR 0060's
   key; the id's definition moved to part 3 with the critic's terms and test vector; B+ records the rejected form.
2. **Blocking: five decisions, four without options.** Accepted with change: the owner asked for one proposal, so
   one document in three parts; part 1 and part 2 each have options and are put for promotion; the catalogue, the
   range transport, the desktop app and the iOS driver are not decided here.
3. **Blocking: no trust model for catalogues.** Accepted; the catalogue is out of this decision and its open
   points are listed in part 3, the consent sentence as the owner's.
4. **Serious: three records of presence.** Accepted, the smaller path: an archive stays a pack, joined at read time.
5. **Serious: derived data under weekly refresh, churn unmeasured.** Accepted: the rule is in B; the changed-cell
   share is in step 6.
6. **Serious: the supersede list removed T2 and loosened two rules.** Accepted: ADR 0060 is not superseded; the two
   rules are restated in Constraints.
7. **Serious: the weekly listing and signing job.** Accepted; named in part 3 as an open point with its key.
8. **Serious: the footprint as a gate fails closed for ongoing sources.** Accepted: part 2, item 2.
9. **Serious: iOS and the transfer unit.** Accepted: ledger unit and transfer unit separated; iOS its own decision.
10. **Serious: Android's building vehicle and the job's stops.** Accepted: part 3, Platforms.
11. **Serious: the desktop app is a new product and touches the licence rule.** Accepted: its own proposal; the
    licence question is the owner's when it is written.
12. **Serious: no predictions; exit cost and moving parts understated.** Accepted: both lines rewritten, four
    predictions added.
13. **Serious: the bulk route decided before its measurement.** Accepted: part 3 waits for step 6 and the host.
14. **Minor: named regions and the vertex budget.** Accepted: a shipped cell mask, the polygon only drawn.
15. **Minor: a patchwork of two schemas.** Accepted: the schema is chosen per want.
16. **Minor: the pre-merged terrain archive.** Accepted: out of the decision, an idea file.
17. **Minor: rank per output cell size; the correction misnamed.** Accepted: S3 and the Prior art paragraph.
18. **Minor: three statements.** Accepted: the listing id left as ADR 0060 defines it, the overview's row named,
    "each started by the user" quoted.
