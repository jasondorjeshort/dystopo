# 0079. The want record: its fields, its two ids, its store and what a peer is served (specification, T451)

Date: 2026-12-03
Status: draft (a specification under ADR 0079, items 1 to 4; no code; adopted by an amendment of ADR 0079, the coordinator's)

## Question

ADR 0079 decides that wants replace the area records and the packs' rows, and is silent on what a phone stores and what
another phone reads; T444's first draft then chose "an id stable across edits (peers and trips name it)" on a premise the
code contradicts. This fixes, before any want code: the record's fields, its identity, its store and a downgrade, the
peer routes, a pack's want, the readers of `Areas.all()`, ADR 0074's parts, and T444 in passes. In ten years a new
shape, layer or reason should be one enumerated value and one version step, read or refused by rule.

## Constraints that matter here

- `shared` commonMain stays pure Kotlin; every feature is agent-drivable; offline first; the design goals (ADR 0025).
- The owner (ADR 0079, Context): "should all be the same thing. Each thing is a polygon that gives its resolution.
  Overlapping polygons don't need to duplicate, but take the highest resolution from the two"; and "all downloads use the
  same final format" (`docs/ideas/2026-12-02-every-download-is-a-preselected-polygon-in-the-editor.md`).
- ADR 0033: user data migrates, with a fixture test (§2); a build that stops understanding another refuses with a
  sentence, a counter and a test, never importing a misread record (§3). ADR 0041 §2: version, then kind, then fields;
  an unreadable record is kept opaque. ADR 0079: the manifest between devices stands; a pack is not in the ledger.
- Wave 54 owns `app/areas/`, `AreaOfInterest.kt`, `DetailChange.kt`, `AreaPicker.kt` and entries of `Holdings.kt` while
  this is written; T443 builds the masks, the union and both differences in `areas/Cells.kt`.

## Prior art

None new: ADR 0079's surveys settled the model, and the wave's survey of 2026-12-03 (`research-edit-area.md`) found no
app that documents an identity for a kept map across a reshape. The choices here are technical.

## What the code does today

- **Identity is content.** `AreaOfInterest.id` is `a` plus 16 hex of the SHA-256 of shape and zooms; the record
  (`Areas.Record`), the manifest files (`Areas.manifestFile`), the id check of a download (`AreaDownload.start`,
  `serverManifest`), the server (`BuildRoutes`, `POST /area`) and derived files (`AreaRouting.sweepOrphans`) all use it.
- **Peers**: `PeerServe` lists each record's JSON less `area` and serves one manifest by id; `PeerSources.refresh` keeps
  the list as raw maps, the Share screen casts each `id` to a string, and `PeerSources.area` parses the manifest
  (`AreaManifest.parse`, the version first) and starts its own download from `m.area`.

## 1. Fields and JSON

`shared/.../areas/Want.kt`, pure. One stored want (a key not listed is kept and written back):

```
{"id": "w3f9c2a7b1e04d5a6", "version": 1, "name": "Rainier", "reason": "user", "createdAt": 1764700000000,
 "shape": {"kind": "polygon", "rings": [[[-121.9, 46.7], [-121.6, 46.7], [-121.6, 47.0], [-121.9, 46.7]]], "bufferM": 0},
 "depths": {"elevation": {"max": 13}, "map": {"min": 8, "max": 14}},
 "flags": {"keep": true, "routing": true, "search": true},
 "bounds": [-121.9, 46.7, -121.6, 47.0], "maxZoom": 14, "progress": {"state": "done", "bytes": 0, "versions": {}}}
```

- **`shape`**: `box` (`bbox`), `corridor` (`line`, `bufferM`; one point is a disc), `polygon` (`rings`, `bufferM`), with
  `AreaOfInterest.json`'s keys and rounding; `region` (a shipped mask's id) is reserved and refused until T447b.
- **`depths`**: one entry per layer, a layer being a tile route of the cell key: `elevation` (`dem`), `map` (`osm`),
  `names` (`peaks`, the sky views' kept reads, `OnlinePeaks.isPeakArea`). `max` is the deepest zoom asked, `min` the
  shallowest; `elevation` has none (it starts at the source's lowest, `AreaOfInterest.demZooms`). ADR 0075's presets:
  Full is elevation 15 with map 8 to 14, Medium 13 with 8 to 14, Less 13 with 8 to 13, Roads map 7 to 7 alone.
- **`flags`**: `keep` (false is today's unpinned "May be cleared": listed, asking nothing of the union), `routing` and
  `search` (derived data wanted; T444b reads them), `off` (a pack's want switched off), `contours`; an unknown one is kept.
- **`reason`**, enumerated, each with its heading (ADR 0075): `user` and `trip` (with `tripId`) under "Your areas";
  `view` (with `view`: `horizon`, `viewshed`, `panorama`) and `roads` (T434's rows) under "Downloaded by the app".
  `navigation` (the stretch ahead) is the same type in memory, never written. The built-in overview has no want.
- **`pack`**: the archive that satisfies this want (section 5). **`bounds`** and **`maxZoom`** are always written, so a
  build that reads nothing else still pins a box. **`progress`**: fetching state, none of it what was asked: today's
  `state`, `source`, sizes, `error`, `versions`, `cursor`, `cancelled`, `autoResume` and `parts`, and `holding` (section
  6). The migration copies every record key it does not map into `progress` unchanged, so T443c's per-source summary
  survives a release between T443c and T444 (objection 16).
- **Reading**: `version`, then `shape.kind`, then the layer names, then `reason`, then the fields; a failure of any keeps
  the record opaque (raw JSON written back, a box pinned, its row saying it needs a newer app). `version` is 1.
- **The name clash**: `packs/HeldHere.kt` nests a class `Want` (an ask: a detail and a routing flag). The new type is
  `areas.Want`; the nested one is left alone by the pure pass and renamed `HeldHere.Ask` by T445, which owns its callers.
- Shows it built right: `WantTest` (a byte-equal round trip; each refusal in the reading order gives an opaque want
  with its box; an unknown flag and key survive a save); `devtool wants --parse <file>`.

## 2. Two ids: a local id that never changes, a content id that is derived and never stored

- **Content id**: `Want.areaForm()` is the `AreaOfInterest` whose route zooms (`DetailChange.routeZooms`) equal the
  want's depths, or null (a `region`, or depths no zoom triple writes); the content id is `areaForm().id`, today's id bit
  for bit. Manifests and their file names, the id checks of `AreaDownload.start` and `serverManifest`, the server, the
  peer routes and derived files keep using it. A want with no area form gets `c` plus 16 hex of the SHA-256 of its
  canonical shape and depths, used only in manifest version 4 (section 4).
- **An edit** keeps the local id, the row, the name and the flags; the content id changes, the old one's manifest files
  go and its derived files are swept, as `Areas.rekey` does, until T444b keys them by cells.
- **One want per content id.** Asking for content already wanted returns that want (ADR 0027: "the same area asked
  twice ... is one area"); of two reasons the stronger stays (`user`, `trip`, `roads`, `view`).

| | The local id's form | Cost |
|---|---|---|
| L1 | `w` plus 16 hex from a random source the caller hands in | new ids at the migration; a redraw on collision; usable unchanged if wants are ever synced |
| L2 | the content id at birth, frozen | no new ids; an id that looks like content and is not; a new want of an edited want's first shape collides |
| L3 | a counter in the store (`w1`, `w2`) | readable; not unique across phones, so a later sync re-keys |

Recommended: **L1**. Nothing persisted names the local id but the store (`trip-corridors.json` holds trip ids; manifests
and derived files hold content ids), so L2 saves nothing and brings a collision rule. The local id never leaves the phone.
Shows it built right: the property `migrate(r).areaForm().id == r.id` over every readable record of the fixtures; an
edit in `WantTest` keeps `id` and changes the content id; `GET /wants` prints both.

## 3. The store, the migration and a downgrade

`files/areas/wants.json`: `{"version": 1, "wants": [...], "unreadable": [...]}`, written to a temporary file and renamed
(`Areas.writeAtomically`'s way) by a new `app/areas/Wants.kt`; today `Areas.changed` rewrites `areas.json` and the
sibling `areas2.json` (`AreaFiles`) at every change, cursor saves included. **One file or two**: a second file for
`progress` keeps the user's records out of those writes, at the price of two files that can disagree. Recommended:
**one**; T444 follows T443b, where per-cell progress is the ledger's and `progress` changes at state changes only.

**The migration is an import, pure in `shared`** (`WantMigration`, over the text `AreaFiles.decode` takes), **run at
every start**: a readable record becomes a want (shape from `area`; `map` from `osmZooms`; `elevation.max` from `demTop`
unless below the first zoom, `Areas.lookupHoldings`' rule; `isPeakArea`'s form becomes `names` with `reason: view`;
`tripId` gives `reason: trip`; `pinned` gives `keep`; `raise` gives `holding`; the old id goes to `migratedFrom`); an
opaque record becomes an opaque want holding its raw JSON; an entry with no id or bounds goes to `unreadable`; records
naming a pack fold (section 5). The originals are copied aside once (`areas.json.pre-wants`, `areas2.json.pre-wants`).

| | The old names afterwards | A downgraded v0.1.53 finds | Cost |
|---|---|---|---|
| D1 | absent | an empty list; every kept tile unpinned, so its cache trims a large store to the cache's cap | kept tiles deleted by a downgrade; areas absent until the next upgrade |
| D2 | the old files, frozen | the old list, naming tiles later wants released; its resume fetches them with no tap; its edits conflict | a misread record (ADR 0033 §3) |
| D3 | a readable projection of the wants, kept current | the old list, true | a two-way merge at every upgrade; the sibling file's rule for good |
| D4 | stubs: `areas.json` empty, `areas2.json` holding per want one record that v0.1.53 keeps opaque (`version` 4, `id` the content id, `name`, `bounds`, `zooms`, `pinned`, `want`: the local id) | each area as a row saying it needs a newer app, its tiles pinned by its box, never resumed or fetched; Remove works | two files written at a save, as today; the import's stub rule |

Recommended: **D4** (objection 17, by "the test that shows its reader is safe", not the rename the wave's paragraph
expected: D1 costs the owner's kept tiles at a downgrade). It is ADR 0041 §2's own mechanism: `Record.parse` refuses the
version, `opaqueOf` pins the box, and `ResumeCheck`'s `unfinished` and `AreaDownload.start` leave such a record alone.
A pack's want writes no stub (the old build lists the file itself); `offPacksIn` then reads nothing, so a map that was
off reads on there, the loss ADR 0033 accepted for `Record.off`. The import ignores entries with `want`, takes in any
other record once, and in a file the old build rewrote (it drops a top-level key) reads a missing stub as its Remove.
Shows it built right: `WantMigrationTest` over a v0.1.53 fixture (every kind of record the code writes, an opaque one
and an entry with no id; public places) and the v0.1.10 and v0.1.13 fixtures; the stub files through `AreaFiles.decode`
(v0.1.53's reader is today's) give only opaque records whose pins hold every tile the wants' masks hold, `unfinished`
false for each; a stub file with a new record and a missing stub imports one want and removes one. On the emulator:
`part_upgrade` from the v0.1.53 APK, pinned bytes in `GET /debug/cache` equal before and after, nothing fetched.

## 4. Peers and the manifest

- **P1. The routes and the manifest stay; the wire id is the content id.** A want with an area form is listed with the
  keys the old reader shows (`id`, `name`, `kind`, `content`, `pack`, `bytes`, `tiles`, `state`, `hasManifest`, plus
  `reason`) and served as today's manifest, version 1 to 3. A want with no area form is listed by its `c` id and served
  as **manifest version 4** (`want`: shape and depths, in place of `area`), which every build since v0.1.11 refuses at
  `AreaManifest.checkVersion` before reading anything else, with ADR 0041's sentence.
- **P2. New routes (`/peer/wants`), the old frozen**: two lists to keep true, the old emptying silently. **P3. The old
  routes answer nothing**: a v0.1.53 peer sees a phone with no areas and no reason, a silent drop.

Recommended: **P1**. Until T447b ships `region` every want has an area form, so T444 changes no byte a v0.1.53 peer
reads; version 4 is reserved here, first written and read by T447b (`AreaManifest.VERSION` moves then). An opaque want
is not listed. **A new phone with a v0.1.53 peer's list** shows the raw list as now; Get reads the manifest (version 1 to
3), makes a want from `m.area` and `m.name` with `reason: user` and downloads as today; the peer's `id` is a handle for
the request, the content id is computed here. **The refusal (ADR 0033 §3)**: `PeerSources.area` catches `NeedsNewerApp`,
counts it (`areasRefused` in `GET /share/peers`) and shows `NeedsNewerApp.USER_SENTENCE` over the raw sentence.
Shows it built right: `PeerWantTest`: every list entry of a migrated fixture has a string `id` equal to the record's id
before; a version-4 manifest with no `area` key draws `NeedsNewerApp` from `AreaManifest.parse` at `VERSION` 3 and the
counter moves; a v0.1.53 manifest fixture becomes a want whose content id is the manifest's.

## 5. Packs

- **The fold (objection 36).** Today a pack is a file, sometimes with records naming it (`RegionDownload.recordOf`,
  `PeerSources.area`), joined into one row by `OfflineMapList.rows`. One want per pack name P: the newest readable
  record naming P gives the name, `createdAt`, `source`, shape and depths (its content id stays); with no record the
  header gives the bounds and the archives' zooms; `flags.off` when a record naming P is off or `PackSet.storedOff`
  lists P; `routing` and `search` with a map archive; `pack: "P"`. Older records naming P leave their ids in
  `migratedFrom`. A record whose pack file is gone stays a want with `pack` set (today's "Not on this phone").
- **A pack's want asks no cells.** It adds nothing to the union; its coverage is subtracted from the other wants'
  wanted-minus-held (`AreaDownload.fetchTile`'s per-tile rule, moved to plan time so the size line counts it).
- **Arrivals, one seam.** `PackManager.onDownloaded` is reached by every arrival and makes the want, told the origin:
  the catalog (`PackCatalogClient.download`), a link (`PackDownloader.start`, from `PacksScreen` and `PacksRoutes`), an
  import (`PackManager.importFiles`), a peer (`PeerSources.download`; `PeerSources.area` stops writing a finished record
  before the file exists), a region build (`RegionDownload.recordFinished` gives the name, start time and source; the
  phone's own build comes through `importFiles`). **A reconcile at load** gives any pack file without a want its own.
- **Removal.** ADR 0079 item 4 keeps the file while another want is satisfied by it; T444's draft, from the survey,
  allows removal with what stops working said first. Both cannot hold. Keeping the file leaves bytes with no row
  (against ADR 0075) and the reconcile would hand the file its want back. Recommended: **Remove removes the file**; the
  confirmation names each want drawn from it and what it must then fetch ("Rainier is drawn from this map and will
  need about 48 MB"), and that fetch waits for a tap. Built and shown (ADR 0031).
- Shows it built right: on a debug emulator each arrival leaves exactly one want naming the pack in `GET /wants`; a
  pack pushed by adb has one after a restart; `POST /areas/plan` for a want inside a pack reports zero bytes there; the
  fold's counts in `WantMigrationTest` (a pack with one record, with two, with none; a record with no file).

## 6. The union, an edit and a trip

`shared/.../areas/WantUnion.kt` over T443's `Cells.kt`: a want's masks come from `TileCover` per layer and zoom with the
manifest's margin (`AreaManifest.tileItems`); the wanted set is the union over every want with `keep` and no `pack`, an
opaque want giving its box, less the packs' coverage. `WantUnion.diff(before, after, held)` returns the fetch, the
release, the fetch's estimate (`AreaManifest.estimate`, labelled so) and the release's cells (measured on the phone).
**Order**: ADR 0079 item 2 gives none for an edit that adds and drops; today nothing is dropped before its replacement
is held (`Record.Raise`; the trip's swap of two records, each naming its trip by `Record.tripId`). So an edit writes
the new shape and depths at once and keeps the old in `progress.holding`; the union takes both; when the fetch ends
`holding` is cleared and the difference released. **A trip's corridor** is the want with `reason: trip` and that
`tripId`: `TripCorridors.reconcile`, which today tests `it.id == want.id`, compares content ids and edits the want.
Shows it built right: `WantUnionTest` (two overlapping wants at `rainier`: removing one fetches nothing and releases
exactly the cells outside the other; a pack inside a want leaves the fetch; `holding` keeps the old cells);
`devtool wants --synthetic` times the union and both differences over a state-sized polygon, planned and not fetched.

## 7. The readers of `Areas.all()`

The store pass keeps `Areas.all()`, `list`, `get`, `holdings()` and `lookupHoldings()` answering as now through an
**area-shaped view**: one `Record` per want with an area form (`id` the content id, `area` the form, `progress` as
fields) and an opaque `Record` per opaque want. It is total until T447b, which converts what is left.

| Reader | Today | With wants |
|---|---|---|
| `PeerServe`, `PeerSources.area` | records by id | section 4, in the pack pass |
| `Storage` (the pinned count, `olderThanSource`) | pinned records with no pack | wants with `keep` and no `pack`; staleness from T443c |
| `Reports.recentStats`, `Reports.known`, `RegionDownload.takenNames` | states, bytes, every name | the same; `known` keeps every want's name, opaque included, or a report leaks a place name |
| `HorizonData` (peak sources) | kept records, the reads' manifests | wants with `names` or `map`, by their masks |
| `TripRoutes.corridorJson`, `TripControls`, `TripCorridors` | records by `tripId` | wants by `reason: trip` and `tripId` |
| `AreaRouting`, `AreaTiles.areas`, `PlaceSearch.sweepOrphans` | record ids as file keys | the view, until T444b's cell keys |
| `TileService` (`areasNow`, `areaZooms`), `PacksRoutes`, `OnlineOverlay` | records and holdings | the view, then the union's cells (T444b) |
| `FirstRun.areaBoxes`, `PacksScreen`, `AreasScreen`, `OfflineMapList` | records as boxes and rows | one row per want (`want:<local id>`), jobs and removals as now |
| `AreaDownload`, `ResumeCheck.decide`, `DownloadWorker` | records and cursors | wants and `progress`; the ledger after T443b |

Shows it built right: the view over the migrated fixture equals the records read from the old files, field by field
(the folded pack records excepted); `GET /areas` on the upgraded emulator equals the route before, ids included.

## 8. ADR 0074's parts and the direct-mode cap (objection 18)

The cap counts a download the user started, so it applies to **an act's fetch, not to a want**: the wanted-minus-held
vector tiles of a new want, an edit or a raise (as `DetailChange.raiseManifest` already counts added tiles alone). Over
it, that fetch is cut by `AreaParts.of`, a tap per part. The cut stays stable because it is over a plan frozen at the
first tap (the manifest saved under the content id, as `startPart` saves it), not over a difference that shrinks as
parts land; `progress.parts` counts against that plan. An edit is a new content id: a new plan and cut over what is
then missing. T434's roads rows are wants and cut alike. A part's edge may cross a cell
(T443b's walk): the part's mask is intersected with the cell's.
Shows it built right: `DirectCapTest` and `AreaPartsTest` gain an edited want whose additions pass the cap (parts over
the additions only); T445's and T447b's Done when carry a direct-mode run.

## T444 in four passes (objection 4)

**Pass 1, the pure want (beside wave 54).** Owns: new `Want.kt`, `WantUnion.kt` and `WantMigration.kt` (the import and
the stubs) in `shared/src/commonMain/kotlin/io/github/jasondorjeshort/dystopo/areas/`, their tests in
`shared/src/commonTest/kotlin/io/github/jasondorjeshort/dystopo/areas/`, the v0.1.53 fixture under
`shared/src/commonTest/resources/`, new `devtool/src/main/kotlin/io/github/jasondorjeshort/dystopo/devtool/WantsCommand.kt`,
end blocks in `Main.kt` beside it and in `docs/reference/devtool-commands.md`. Nothing under `androidApp`; it calls and
does not edit `AreaOfInterest.kt`, `DetailChange.kt`, `Holdings.kt`, `HeldHere.kt`. After T443.
Interacts with: T443 (masks, differences); T449 (the Roads mapping line waits for pass 2).
Done when: the pure tests of sections 1, 2, 3, 5 and 6; `devtool wants --parse`, `--migrate <folder>` and `--synthetic`
each print one JSON object; `check` green.

**Pass 2, the store swap.** Owns: new `androidApp/.../app/areas/Wants.kt`; `Areas.kt` (the view; `rekey` and
`applyDetail` as an edit with `holding`; pins from the union), `TripCorridors.kt`, `AheadPrefetch.kt`,
`app/horizon/OnlinePeaks.kt` (reasons), `AreaRoutes.kt` (`GET /wants`; end block), the migration test with the v0.1.53
fixture and the record as T443c leaves it (`androidApp/src/test/resources/areas/`), the mapping lines for T434's rows
and T449's level, an end block in `part_upgrade` (`tools/android-ui.py`), `docs/reference/android-app.md` and
`android-debug-routes.md`. After pass 1, T443c, and wave 54's T434 and T449.
Interacts with: T443b, T443c (`progress`, the ledger); T434 (`reason: roads`); T444b (the readers left on the view).
Done when: section 3's and 7's lines with both fixtures; numbers from a debug build on the emulator, the rows by taps
in the release `part_upgrade`; `check` green.

**Pass 3, packs and peers.** Owns: `app/packs/PackManager.kt` (`onDownloaded`, `delete`), `PackDownloader.kt` (the origin
handed on; after T450), `app/online/RegionDownload.kt`, `app/share/PeerSources.kt` and `PeerServe.kt`, `Wants.kt` (the
reconcile), `AreaDownload.kt` (`plan` subtracts pack coverage), `OfflineMapList.kt` (the pack row), tests. After pass 2.
Interacts with: T450 (`PackDownloader.kt`); T443b (`AreaDownload.kt`, in series).
Done when: section 4's and 5's lines; `check` green.

**Pass 4, adds and frees, and removal.** Owns: `WantUnion.kt` (bytes), `Areas.kt` (`remove` as a difference),
`AreasScreen.kt`, `OfflineMapList.kt` (row ids, the confirmation), `AreaRoutes.kt` (`POST /wants/diff`, the dry removal;
end block), a `features` step `wants-overlap` with its place in `tools/test_android_ui.py`, an a11y screen
`want-remove-confirm` (`tools/android-a11y.py`), reference pages. After pass 3.
Interacts with: T445 (the editor shows the same diff); T443b (`GET /areas/cells`).
Done when: ADR 0079's first two predictions on a debug emulator by `POST /wants/diff`, the second also over the
synthetic want; the confirmation's frames by taps in the release step; strings in the report; `check` green.

## Recommendation

L1, one file, D4, P1, one want per pack name made at `onDownloaded` with a reconcile, Remove removing the file,
`holding` for an edit, the cap per act, four passes with the pure one now. None is the owner's under ADR 0031: no flow
is removed (Unpin stays as `keep`), no data goes anywhere new (the local id stays on the phone), the app's identity is
untouched; the removal confirmation is what users see, built and shown in the report.

## What would change this recommendation

- Wants are to be synced between phones: the local id then travels and is reviewed with the sync rule.
- Pass 2's tests find a v0.1.53 path that reads an opaque record as data: D1, with its cost said to the owner.
- The union over the synthetic want passes a second on the emulator: a cell mask on disk (ADR 0079's second prediction).
- The owner wants a kept map never to lose its file to a Remove: item 4 as written, with a row for a file so kept.

## What ADR 0079 must say when it adopts this

1. A want has a local id (`w` plus 16 random hex, never sent to another device) and a derived content id, the id ADR
   0027 and ADR 0041 define; manifests, peers, the server and derived files use the content id. One want per content id.
2. Item 1: the layers are `elevation`, `map` and `names`; the reasons are `user`, `trip`, `view`, `roads`, with
   `navigation` in memory, under ADR 0075's two headings. The record names its trip.
3. The store is `files/areas/wants.json`; the old files are imported at every start and then hold stubs an older
   build keeps opaque (ADR 0041 §2), so a downgrade keeps the tiles and says each area needs a newer app.
4. Item 2: nothing is released before its replacement is held (`progress.holding`). Item 4: a pack's own want asks no
   cells; one per pack name, made at `onDownloaded` and by the reconcile; its removal as section 5 has it, or as written.
5. The manifest between devices: versions 1 to 3 unchanged for a want with an area form; version 4 reserved for one
   without, first written with `region`, refused by the version check and counted.
6. ADR 0074 (an amendment line there too): the cap and the parts apply to an act's fetch over a frozen plan.

## Claims to verify

- Every pack arrival reaches `PackManager.onDownloaded` (`PackDownloader`'s run end; `importFiles`); `PeerSources.refresh`
  never parses a list entry, and the Share screen needs a string `id` and a `name`.
- `AreaManifest.parse` checks `version` before `area` at tag `v0.1.53-alpha` (read there: `VERSION` 3).
- At `v0.1.53-alpha` a version-4 record with `id` and `bounds` is kept opaque, pinned, written back and never resumed.
- Not answered, and why: the stored form of T434's roads rows and T449's Roads level (neither is on `main` at 32e0a361)
  and T443c's summary key (not built). The carried keys of section 1 keep all three from blocking pass 1.

## Critic's objections and responses

(none yet)
