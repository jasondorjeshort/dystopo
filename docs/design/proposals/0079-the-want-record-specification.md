# 0079. The want record: its fields, its two ids, its store and what a peer is served (specification, T451)

Date: 2026-12-03
Status: revised after critic review 1 (a specification under ADR 0079, items 1 to 4; no code; adopted by an amendment of ADR 0079, the coordinator's)

## Question

ADR 0079 decides that wants replace the area records and the packs' rows, and is silent on what a phone stores and what
another phone reads. This fixes, before any want code: the record's fields, its identity, its store and a downgrade,
the peer routes, a pack's want, the readers of `Areas.all()`, ADR 0074's parts, and T444 in passes. In ten years a new
shape, layer or reason should be one enumerated value and one version step, read or refused by rule.

## Constraints that matter here

- `shared` commonMain stays pure Kotlin; every feature is agent-drivable; offline first; the design goals (ADR 0025).
- The owner (ADR 0079, Context): "Overlapping polygons don't need to duplicate, but take the highest resolution from
  the two"; and "all downloads use the same final format".
- ADR 0033: user data migrates, with a fixture test (§2); a build that stops understanding another refuses with a
  sentence, a counter and a test, never importing a misread record (§3). ADR 0041 §2: version, then kind, then fields;
  an unreadable record is kept opaque. ADR 0079: the manifest between devices stands; a pack is not in the ledger; item
  1 has two layers; item 4 keeps a pack's file while another want is satisfied by it.
- Wave 54 owns `app/areas/`, `AreaOfInterest.kt`, `DetailChange.kt`, `AreaPicker.kt` and entries of `Holdings.kt` while
  this is written; T443 builds the masks, the union and both differences in `areas/Cells.kt`.

## Prior art

None new: ADR 0079's surveys settled the model, and the wave's survey of 2026-12-03 (`research-edit-area.md`) found no
app that documents an identity for a kept map across a reshape. The choices here are technical.

## What the code does today

- **Identity is content.** `AreaOfInterest.id` is `a` plus 16 hex of the SHA-256 of the shape and the zoom triple
  (`minZoom`, `maxZoom`, `:dem<z>` for a `demMaxZoom`); the record (`Areas.Record`), the manifest files, the id check
  of a download (`AreaDownload.start`, `serverManifest`), the server (`BuildRoutes`, `POST /area`) and derived files
  (`AreaRouting.sweepOrphans`) all use it. The triple is not a function of what is held: 15 and 16 fetch the same.
- **Peers**: `PeerServe` lists each record's JSON less `area` and serves one manifest by id; `PeerSources.refresh` keeps
  raw maps, and `PeerSources.area` parses the manifest (`AreaManifest.parse`, the version first) and downloads `m.area`.
- **Kept is pinned at a version.** `OnlineFetcher.dropUnheld` deletes a `dem` or `osm` tile of a version that is not
  the source's current one unless `AreaPins.holds` finds a cover whose own `versions` name that version; it runs at any
  Remove, unpin, lower and download end. A box alone does not keep a tile.
- **Since the tag**: `git diff v0.1.53-alpha HEAD` shows nothing for `OnlineFetcher.kt`; for `TripCorridors.kt`, four
  fields moved from `mutableStateOf` to `objectStateOf` and the import (five lines); `Areas.kt` the same in seven.

## 1. Fields and JSON

`shared/.../areas/Want.kt`, pure. One stored want (a key not listed is kept and written back):

```
{"id": "w3f9c2a7b1e04d5a6", "version": 1, "name": "Rainier", "createdAt": 1764700000000,
 "asks": [{"reason": "user"}, {"reason": "trip", "tripId": "t4c1"}],
 "shape": {"kind": "polygon", "rings": [[[-121.9, 46.7], [-121.6, 46.7], [-121.6, 47.0], [-121.9, 46.7]]], "bufferM": 0},
 "area": {"minZoom": 8, "maxZoom": 14, "demMaxZoom": 13},
 "depths": {"elevation": {"max": 13}, "map": {"min": 8, "max": 14}},
 "flags": {"keep": true, "routing": true, "search": true},
 "bounds": [-121.9, 46.7, -121.6, 47.0], "maxZoom": 14, "progress": {"state": "done", "bytes": 0, "versions": {}}}
```

- **`shape`**: `box`, `corridor` (one point is a disc), `polygon`, with `AreaOfInterest.json`'s keys and rounding;
  `region` (a shipped mask's id) is reserved and refused until T447b. **`area`**: the zoom triple, verbatim, of a want
  with an area form (every want but a pack found by its file, until T447b): what the content id is made of.
- **`depths`**: one entry per layer, ADR 0079's two: `elevation` (`max`) and `map` (`min`, `max`). For a want with
  `area` it is **derived from the triple at every read and written for other readers; the triple wins**, by one table:
  `map` is `minZoom` to the lesser of `maxZoom` and 14, none when `minZoom` is past 14; `elevation.max` is `demMaxZoom`,
  or `maxZoom` without one (the source clamps it, `AreaOfInterest.demZooms`); an ask of reason `view` (the peak form,
  `OnlinePeaks.areaFor`: to 12, `demMaxZoom` 0) has no `elevation`, as the read fetches none. ADR 0075's presets stay
  triples (`DetailChange`); T449's Roads triple gets its row in pass 2.
- **`asks`**: who wants it, never empty (section 2). Reasons, strongest first: `user`; `trip` (with `tripId`: a saved
  trip's corridor, today's record with `tripId`); `roads` (T434's rows); `view` (with `kind`: `horizon`, `viewshed`,
  `panorama`, read at the migration from the name's title, `OnlinePeaks.titleOf`; absent when it matches none). The
  row's heading is the strongest ask's: `user` and `trip` under "Your areas", `roads` and `view` under "Downloaded by
  the app" (ADR 0075). `navigation`, the stretch ahead (`AheadPrefetch`; the row `OfflineMapList.TRIP_HELD`, id
  `TRIP_ID`, under the app's heading; ADR 0079's "held for this trip"), is the same type in memory, never written.
- **`flags`**: `keep` (false is today's unpinned "May be cleared": listed, asking nothing of the union), `routing` and
  `search` (T444b reads them), `off` (a pack's want), `released` (section 5), `contours`; an unknown one is kept.
- **`pack`**: the archive that satisfies this want (section 5). **`bounds`** and **`maxZoom`** are always written: a
  promise that a reader which understands nothing else can still pin a box. **`progress`**: fetching state, none of it
  what was asked: today's `state`, `source`, sizes, `error`, `versions`, `cursor`, `cancelled`, `autoResume`, `parts`,
  and `holding` (section 6); every record key the migration does not map is carried here unchanged (objection 16).
- **Reading**: `version`, `shape.kind`, the layer names, each ask's reason, then the fields; a failure keeps the record
  opaque (ADR 0041 §2). `HeldHere.Want` (an ask) is not this type; T445 renames it `HeldHere.Ask`.
- Shows it built right: `WantTest` (a byte-equal round trip; each refusal in the reading order gives an opaque want
  with its box; an unknown flag and key survive a save; the table row by row); `devtool wants --parse <file>`.

## 2. Two ids, and asks

- **Content id**: `AreaOfInterest(shape, area).id`, computed from the stored shape and triple and never stored: today's
  id bit for bit, by construction (finding 2). Manifests and their file names, the id checks, the server, the peer
  routes, the stubs and derived files keep using it. A want with no `area` and no `pack` (first with `region`, T447b)
  gets `c` plus 16 hex of the SHA-256 of its shape and depths; `w`, `a` and `c` cannot collide in `Areas.get`.

| | The local id's form | Cost |
|---|---|---|
| L1 | `w` plus 16 hex from a random source the caller hands in | new ids at the migration; a redraw on collision; usable unchanged if wants are ever synced |
| L2 | the content id at birth, frozen | no new ids; an id that looks like content and is not; a new want of an edited want's first shape collides |
| L3 | a counter in the store (`w1`, `w2`) | readable; not unique across phones, so a later sync re-keys |

The local id is the row's handle, unchanged by an edit. Recommended: **L1**: nothing persisted names it but the store
(`trip-corridors.json` holds trip ids; manifests, stubs and derived files hold content ids). It is never sent or served.

- **One want per content id, several asks** (finding 3). The manifest, the fetch and `progress` are one per content,
  so the want is; who asked is the list. Asking for content already wanted adds the ask and fetches nothing. A Remove
  takes one ask away (the row's: the user's; a trip's by `TripCorridors.release`, `tripId` alone); the want and its
  cells go with the last. A row whose Remove leaves asks says so first ("Still kept for the trip Rainier loop") and
  moves to the heading of what is left. Two trips over one route are two asks. **A pack's own want is outside the
  rule**: it is keyed by `pack`, and one found by its file has no `area` and no content id.
- **An edit** is one ask's and keeps the local id for the user: edited by the user, the other asks move to a new want
  holding the old content (nothing fetched or released); edited by the app (a trip's corridor changed), that ask moves
  to the want with the new content, or a new one. **Into content already wanted**: where that want has a `user` ask
  the edit is refused with today's sentence (`Areas.DETAIL_TAKEN`; the lift is another detail or removing the other),
  as `Areas.rekey` refuses now; otherwise its asks join the edited want and it goes. The old content's manifest files
  go and its derived files are swept, as `rekey` does, until T444b keys them by cells.
- Shows it built right: `WantIdTest`: `contentId(fromRecord(r)) == r.id` over every readable record of the fixtures
  (a kept peak read, a `demMaxZoom` 0 area at zoom 7, triples to 15 and 16 over one shape); `WantAsksTest`: two trips
  over one route and width, one released, the want and the other ask stay; a user's ask over a trip's want, its Remove
  leaves the trip's ask and `TripCorridors.reconcile` asks nothing; two packs with equal bounds are two wants; an edit
  into a user's content is refused, into a view's merges, with others asking splits. `GET /wants` prints ids and asks.

## 3. The store, the migration and a downgrade

`files/areas/wants.json`: `{"version": 1, "wants": [...], "unreadable": [...]}`, by a new `app/areas/Wants.kt`. **One
file or two**: a second file for `progress` keeps the user's records out of the cursor's writes, at the price of two
files that can disagree. Recommended: **one**; T444 follows T443b, where per-cell progress is the ledger's.

**The migration is an import, pure in `shared`** (`WantMigration`, over the text `AreaFiles.decode` takes), **run at
every start**: a readable record becomes a want (shape and triple from `area`; `tripId` gives a `trip` ask, the
`isPeakArea` form a `view` ask, otherwise `user`; `pinned` gives `keep`; `raise` gives `holding`; the old id a note,
`migratedFrom`); an opaque record an opaque want holding its raw JSON; an entry with no id or bounds goes to
`unreadable`; records naming a pack fold (section 5). The same mapping runs both ways (`fromRecord`, `toRecord`).

| | The old names afterwards | A downgraded v0.1.53 finds | Cost |
|---|---|---|---|
| D1 | absent | an empty list; nothing pinned, so `TileCache.trimIfOver` trims the store to the cache's cap | kept tiles deleted by a downgrade (ADR 0041 rejected this as a silent drop) |
| D2 | the old files, frozen | the old list, naming tiles later wants released; its resume fetches them with no tap | a misread record (ADR 0033 §3) |
| D3 | a readable projection of the wants, kept current | the old list, true | a two-way merge at every upgrade, for good |
| D4 | stubs: `areas.json` empty, `areas2.json` holding records v0.1.53 keeps opaque | each area as a row saying it needs a newer app, its tiles kept, never resumed or fetched; Remove works | two files written at a save, as today; the import's rules below |

Recommended: **D4**, ADR 0041 §2's own mechanism (objection 17: chosen by the test of its reader, not the rename).

- **The stub** (finding 1) has no `area` key, which makes `Record.parse` keep it opaque at any version, and every
  record-level key `opaqueOf` reads: `id` (the content id), `name`, `bounds`, `zooms` (the triple's first two), `pinned`
  (`keep`), `state`, `source`, `versions`, `bytes`, `estimateBytes`, `tiles`, `createdAt`, `downloadMs`, and `stub: 1`;
  no local id. `versions` is what lets `dropUnheld` hold the tiles of an area older than its source. A want holding two
  versions of one name (T443c) writes one stub per version map (ids `<content id>.2`, `.3`, with `stubOf`). A pack's
  own want writes none (the old build lists the file); `PackSet.storeOff` is written for every off map, so it stays
  off there, and `offPacksIn`, which `PackSet.open` calls before the records load, reads `wants.json`.
- **The downgrade's cost, said** (minors 14, 15): a stub pins its **box**, every route, to any depth
  (`AreaPins.Cover.contains` counts a deeper tile by its ancestor), so browsed tiles inside a corridor's or a view's
  box count in the old build's pinned budget; with a server set that build plans a stubbed trip corridor at each
  reconcile, `AreaDownload.start` refuses, and the trip card carries the newer-app sentence.
- **Write order** (finding 5): the originals copied aside once (`*.pre-wants`), then `wants.json` (temporary file,
  sync, rename), then the stubs, which carry the store's save count at top level.
- **The import, one pass over the old names**: a record without `stub` (the old build wrote it) is taken in first,
  joining the want of its content id; a stub whose id no want has becomes an opaque want pinned by its box and
  versions, counted (`stubsAdopted`); only when the save count is gone (the old build rewrote the file) is a want whose
  stub is missing, and which this pass did not touch, removed as that build's Remove. `wants.json` unreadable: kept as
  `wants.json.bad`, every stub adopted, `storeLost` counted, each row reading "This area's details could not be read.
  Its tiles are kept." A map file gone after a downgrade is the row "Not on this phone", as on any build:
  `PackManager.delete` leaves no mark in the records to tell a delete from a vanished file (minor 18).
- **Their end** (minor 19): the copies are deleted at the first start 30 days after the import; the stubs are written
  until ADR 0079 retires them, a line in its Review section, due at the tenth release after pass 2.
- Shows it built right, in `shared` (pass 1): `WantMigrationTest` over the v0.1.53 fixture and copies of the v0.1.10
  and v0.1.13 ones; `StubTest`: each stub has no `area` and every key of a written list; an `AreaPins` built from the
  stub's box and `versions` answers `holds(source, name, v, tile)` for `osm` and `dem` over every tile of the want's
  mask with the source's current version moved past `v` (the question `dropUnheld` asks; `isPinned` is not the test),
  and fails with `versions` left out; a truncated `wants.json` beside stubs adopts every one; a stub file with a new
  record over a stub's id and one stub missing imports one and removes one. On the old reader itself (pass 2, finding
  4): a frozen copy of the tag's `Record.parse`, `opaqueOf`, `AreaFiles`, `opaquePinArea`, `unfinished` and the
  `dropUnheld` predicate (`git show v0.1.53-alpha:`) as test code, run over the stubs; and one device run: the tag's
  debug build over the new one (`adb install -r -d`), `GET /areas` all opaque, one row removed, the others' pinned
  bytes in `GET /debug/cache` unchanged; then the new build again, one want gone, nothing fetched.

## 4. Peers and the manifest

- **P1. The routes and the manifest stay; the wire id is the content id.** A want with `area` is listed with the keys
  the old reader shows and served as today's manifest, versions as today. A want with a `c` id is served with `want`
  (shape and depths) in place of `area`, at **the next unused manifest version when it is first written** (finding 7:
  wave 54's Roads may take 4), which every build since v0.1.11 refuses at `AreaManifest.checkVersion`.
- **P2. New routes (`/peer/wants`), the old frozen**: two lists to keep true, the old emptying silently. **P3. The old
  routes answer nothing**: a v0.1.53 peer sees a phone with no areas and no reason, a silent drop.

Recommended: **P1**. Until T447b every listed want has `area`, so T444 changes no byte a v0.1.53 peer reads. An opaque
want is not listed. **What a peer is served**: the manifest, then tiles by `PeerServe.tile`, which asks the packs
first, so a want a pack satisfies is served in the pack's profile, as since T356. **A v0.1.53 peer's list** is shown
raw as now; Get reads the manifest and makes a want from `m.area` and `m.name` with a `user` ask. **The refusal (ADR
0033 §3)**: `PeerSources.area` catches every `IllegalArgumentException` of `AreaManifest.parse` (a manifest without
`area` at a known version throws a plain one), counts it (`areasRefused` in `GET /share/peers`) and shows
`NeedsNewerApp.USER_SENTENCE` over the raw sentence; the lift is an update of the app, which the sentence says.
Shows it built right: `PeerWantTest`: every list entry of a migrated fixture has a string `id` equal to the record's
before; a manifest with `want` and no `area` is refused by `AreaManifest.parse` above `VERSION` and at `VERSION` (pass
3's app test: the counter moves both times); a v0.1.53 manifest fixture becomes a want of the manifest's id.

## 5. Packs

- **The fold (objection 36).** Today a pack is a file, sometimes with records naming it (`RegionDownload.recordOf`,
  `PeerSources.area`), joined into one row by `OfflineMapList.rows`. One want per pack name P: the newest readable
  record naming P gives the name, `createdAt`, `source`, shape and triple (older ones leave ids in `migratedFrom`);
  with no record the header gives `bounds` and the archives' zooms as `depths`, and there is no `area`; `flags.off`
  when a record naming P is off or `PackSet.storedOff` lists P. A record whose file is gone stays a want with `pack`.
- **A pack's want asks no cells.** It adds nothing to the union; its coverage is subtracted from the other wants'
  wanted-minus-held. At plan time the coverage is the archives' header boxes and zooms (as `Holdings.Stored` has them;
  no directory is walked, minor 25), labelled an estimate; `AreaDownload.fetchTile`'s per-tile rule stays the truth.
- **Arrivals, one seam, with a carrier** (finding 8). `PackManager.onDownloaded` makes or completes the want. The
  origin (the asked shape and triple, start time, source, a peer's `m.name` and `m.area`) is saved with the download
  job, as `job.region` is, and handed to `importFiles` by its callers (`RegionDownload`'s own build, `ImportPicker`),
  so it is there at the seam and after a kill, for the catalog and a peer (`PackCatalogClient.download`,
  `downloadFrom`), a link, an import and a region build. `PeerSources.area` stops writing a finished record before the
  file exists. `PackManager.onUpdated` (an update, `LocalPackBuild`'s sharpen) refreshes `bounds` and `depths`. **The
  reconcile** gives a pack file without a want its own, from the header, whenever `PackManager`'s list is read anew.
- **Removal is ADR 0079 item 4 as written** (the coordinator's decision on finding 6; this document had recommended
  removing the file). Remove on a map's row, when no other want is satisfied by the file (its mask meets the pack's
  coverage in cells held nowhere else): the file and the want go. Otherwise the file is kept, the want is marked
  `flags.released`, and the row stays, says why, and offers an explicit second removal that names what each dependent
  want would then fetch; that fetch is item 5's act (the map's profile to the online source's), sized, and waits for
  a tap. A released map's file goes by itself with the last such want: the ADR's first prediction, zero bytes.
- Shows it built right: on a debug emulator each arrival leaves exactly one want naming the pack in `GET /wants`, also
  after the process is stopped between the file's rename and the seam; a pack pushed by adb has one without a restart;
  `POST /areas/plan` for a want inside a pack reports zero bytes there; a Remove with a dependent want keeps the file
  and fetches nothing, and removing the dependent then deletes it; the fold's counts in `WantMigrationTest` (a pack
  with one record, with two, with none; a record with no file; two record-less packs with equal bounds).

## 6. The union, an edit and a trip

`shared/.../areas/WantUnion.kt` over T443's `Cells.kt`: a want's masks come from `TileCover` per layer and zoom with the
manifest's margin; the wanted set is the union over every want with `keep` and no `pack`, an opaque want giving its
box, less the packs' coverage. A want names no source: the cell key's source is the fetch's. Tiles below zoom 10 are
their own cells (ADR 0060 C2). `WantUnion.diff(before, after, held)` gives the fetch, its estimate and the release.

- **A view is a `map` want** (finding 13; ADR 0079 keeps two layers). Its tiles are the map's vector tiles
  (`TilesItem(ROUTE, "pbf", "/osm/{z}/{x}/{y}.pbf")`), filed under the cache route `peaks` since T403 so the map's
  lookup would not see them and the row would pin only its own. Where a held tile is filed is a fact of the ledger,
  not a layer: until T444b a `view` ask's cells are held and fetched under `peaks` as now, the union is taken per held
  route, and **a view's disc inside a kept area is held twice, as today**. T444b files them under `osm` (one copy; a
  view inside a kept area fetches nothing) and has `Areas.lookupHoldings` leave out a want asked only by `view`.
- **An edit holds before it releases** (finding 10). ADR 0079 item 2 gives no order. Today a raise holds first
  (`Record.Raise`), and a trip does not: `TripCorridors.make` unpins the stale corridor, which runs `dropUnheld`, then
  plans the new one, and that order is what lets the budget pass. With wants, an edit writes the new shape and triple
  at once and keeps the held ones in `progress.holding`; the union takes both. `holding` ends in one of two ways:
  **completion** (cleared, the difference released) or **revert** (the want returns to the held shape and triple, as
  choosing the held detail again does today, and what was fetched beyond it is released). A cancel, a deferral
  (`Raise.deferred`) and a wait for a tap leave `holding` set, with resume and revert offered as a cancelled raise has
  them; a refusal by the budget or the cap reverts at once, and a trip's card then reads not kept (`notKept`). The
  budget counts the act's fetch, wanted minus held. One `holding`: a second edit replaces the target only.
- **A trip's corridor** is the want with a `trip` ask of that `tripId`; `TripCorridors.reconcile` compares content ids.
- Shows it built right: `WantUnionTest` (two overlapping wants at `rainier`: removing one fetches nothing and releases
  exactly the cells outside the other; a pack's box inside a want leaves the fetch; a cancel keeps both sets, a revert
  and a refused budget release the new alone; a second edit keeps the first original); `devtool wants --synthetic`
  times the union and both differences over a state-sized polygon and a pack's box, planned and not fetched.

## 7. The readers and writers of `Areas`

The store pass keeps `Areas.all()`, `list`, `get`, `holdings()`, `lookupHoldings()` **and the writers `Areas.put` and
`Areas.update`** (8 and 16 call sites, none edited) working through a **two-way area-shaped view** (finding 9):
`toRecord` gives one `Record` per want with `area` (`id` the content id, `tripId` the first trip ask's, `pinned` from
`keep`, `off` from `flags.off`, the state fields from `progress`, `raise` from `holding`) and an opaque one per opaque
want; `fromRecord` writes them back, a `tripId` adding an ask, a changed `area` being an edit. Total until T447b.

| Reader | Today | With wants |
|---|---|---|
| `PeerServe`, `PeerSources.area` | records by id | section 4, pass 3 |
| `TripCorridors`, `AheadPrefetch`, `OnlinePeaks.read` (its `put` over its own id) | records by `tripId` and by form | asks, pass 2 |
| `AreaDownload`, `ResumeCheck`, `DownloadWorker`, `RegionDownload` | records and cursors | the view, not edited by pass 2; `progress` then the ledger (T443b) |
| `AreasScreen`, `OfflineMapList` | records as rows, ids `pack:` and `area:` | the view; pass 4 moves rows to `want:<local id>` |
| `Storage`, `Reports` (`recentStats`, `known`), `HorizonData`, `TripRoutes.corridorJson`, `TripControls`, `FirstRun.areaBoxes`, `PacksRoutes`, `PacksScreen`, `OnlineOverlay` | records | the view, not edited; `Reports.known` must keep every want's name, opaque included, or a report leaks a place name |
| `AreaRouting`, `AreaTiles.areas`, `PlaceSearch.sweepOrphans`, `TileService` (`areasNow`, `areaZooms`) | record ids as file keys, holdings | the view, not edited, until T444b's cells |

**Row ids** (minor 20): `pack:<name>` and `area:<content id>` until pass 4, then `want:<local id>` with both old forms
as aliases in `/areas/ui`, `/areas/rows/off` and `PacksRoutes`; `/areas/{id}` takes either id or a prefix.
Shows it built right: `RecordViewTest` (pass 1, over record JSON): `toRecord(fromRecord(r)) == r` for every readable
record of both fixtures, the folded pack records listed; `GET /areas` on the upgraded emulator equals the route before.

## 8. ADR 0074's parts and the direct-mode cap (objection 18, finding 11)

ADR 0074 stands as written: the cut is of the area (`AreaParts.of(whole)`, "the same area always gives the same
parts"), `startPart` saves the whole area's manifest under the id and the running part in `<id>.part.json`, and nothing
is frozen. Two rules change, both from the difference. **Whether a want is cut** is asked of the act's fetch, the
vector tiles wanted and not held (as `DetailChange.raiseManifest` counts added tiles alone): under the cap it is one
download. **Over it**, the parts are the area's own, each fetching what it lacks, and a part that lacks nothing is
saved with no tap; the cut can always be made again and no part's fetch passes the cap. An edit is a new content id
and a new cut. An Update on a split area works as now (`Parts.updating`); T434's roads rows keep their parts "each
started by the area's own tap". `Parts.saved` stops being a holdings fact once T443b's ledger says what is held
(`Areas.heldCells` reads it). A part's edge may cross a cell: its mask is intersected. Pass 4 builds it for a new
want that overlaps a held one, T445 for an edit.
Shows it built right: `DirectCapTest` and `AreaPartsTest` gain a want over the cap whole and under it by the difference
(one download), and one over it with two parts held (no tap, the cut equal to `AreaParts.of`'s); a direct-mode run.

## What the owner sees (ADR 0031: built, and shown in the pass's report)

| Where | String | Pass |
|---|---|---|
| a map's row after Remove, another want drawn from it | "Kept: Rainier is drawn from this map", action "Remove anyway" | 4 |
| the second removal's confirmation | "Rainier is drawn from this map and will need about 48 MB to stay kept." with "Remove anyway" and "Cancel" | 4 |
| an area's Remove that leaves an ask | "Still kept for the trip Rainier loop" | 4 |
| a row adopted from a stub after the store was lost | "This area's details could not be read. Its tiles are kept." | 2 |
| a peer's area this build cannot read | `NeedsNewerApp.USER_SENTENCE`, unchanged | 3 |

## T444 in four passes (objection 4)

No pass leaves `main` half migrated (findings 9, 11): after pass 2 every area and every pack file has a want and every
writer reaches the store; passes 3 and 4 change what a want does. Every pass's Checks start with `./gradlew check`.

**Pass 1, the pure want (beside wave 54).** Owns: new `Want.kt`, `WantUnion.kt`, `WantMigration.kt` (the import, the
fold, the stubs, `fromRecord` and `toRecord`) in `shared/src/commonMain/kotlin/io/github/jasondorjeshort/dystopo/areas/`;
`WantTest`, `WantIdTest`, `WantAsksTest`, `WantMigrationTest`, `StubTest`, `WantUnionTest`, `RecordViewTest` and
`PeerWantTest` in `shared/src/commonTest/kotlin/io/github/jasondorjeshort/dystopo/areas/`; under
`shared/src/commonTest/resources/areas/` a hand-written `areas-v0.1.53.json` and `areas2-v0.1.53.json` (a box, a
corridor, a disc and a polygon; triples to 14, 15 and 16 and with `demMaxZoom`; a `demMaxZoom` 0 area at zoom 7; a
kept peak read under each title; a trip corridor; a raise; an area in parts; an unpinned one; pack records, one off,
one with no file; an opaque record; an entry with no id; public places), copies of `areas-v0.1.10.json`,
`areas-v0.1.13.json` and `areas2-v0.1.13.json` from `androidApp/src/test/resources/areas/` (finding 12), and a v0.1.53
manifest; new `devtool/src/main/kotlin/io/github/jasondorjeshort/dystopo/devtool/WantsCommand.kt`, end blocks in
`Main.kt` beside it and in `docs/reference/devtool-commands.md`. Nothing under `androidApp`; it calls and does not edit
`AreaOfInterest.kt`, `AreaPins.kt`, `AreaManifest.kt`, `DetailChange.kt`, `Holdings.kt`, `HeldHere.kt`. After T443.
Interacts with: T443 (masks, union, differences; no more is asked of it); T449 (its Roads row waits for pass 2).
Done when: the eight tests; `devtool wants --parse`, `--migrate <folder>` and `--synthetic` each print one JSON object
(`--migrate` prints shapes: fixtures of public places only, never a folder pulled from a phone). Checks: the JSON.

**Pass 2, the store swap.** Owns: new `androidApp/.../app/areas/Wants.kt` (the store, the write order, the reconcile);
`Areas.kt` (the two-way view; `rekey` and `applyDetail` as an edit with `holding`; pins from the union and the
versions; `offPacksIn`), `TripCorridors.kt`, `AheadPrefetch.kt`, `app/horizon/OnlinePeaks.kt` (asks), `PackManager.kt`
(the reconcile's call where the list is read; `storeOff`), `AreaRoutes.kt` (`GET /wants` with its counters; end
block); under `androidApp/src/test/`, the frozen v0.1.53 reader and a second fixture of every kind the last released
build writes (T434's roads row, T449's Roads area, an area in parts and a raise as T443b leaves them, T443c's summary,
beside pass 1's kinds); the table rows for T434 and T449; an end block in `part_upgrade` (`tools/android-ui.py`);
`docs/reference/android-app.md` and `android-debug-routes.md`. After pass 1, T443c, and wave 54's T434 and T449.
Interacts with: T443b, T443c (`progress`, the ledger); T434 (`roads`); T444b (the readers left on the view).
Done when: section 3's lines on the old reader and section 7's with both fixtures; a pack pushed by adb has a want.
Checks: a debug build's numbers on the emulator; the downgrade run, its v0.1.53 debug APK built by a chore agent from
a worktree at the tag; the rows by taps in the release `part_upgrade`.

**Pass 3, packs and peers.** Owns: `app/packs/PackManager.kt` (`onDownloaded`, `onUpdated`), `PackDownloader.kt` (the
origin on the job; after T450), `PackCatalogClient.kt`, `app/firstrun/ImportPicker.kt`, `app/online/RegionDownload.kt`,
`app/share/PeerSources.kt` and `PeerServe.kt`, `AreaDownload.kt` (`plan` subtracts pack coverage), tests. After pass 2.
Interacts with: T450 (`PackDownloader.kt`); T443b (`AreaDownload.kt`, in series).
Done when: section 4's lines and section 5's but removal. Checks: each arrival on a debug emulator; the peer lines
between two emulators, as the `bothunits` part pairs two phones, one running the v0.1.53 debug APK.

**Pass 4, adds and frees, removal, the cap.** Owns: `WantUnion.kt` (bytes), `Areas.kt` (`remove` as an ask removed and
a difference), `PackManager.kt` (`delete`, `released`), `AreaDownload.kt` (the cap by the difference, a part that
lacks nothing), `AreasScreen.kt`, `OfflineMapList.kt` (row ids, the strings above), `AreaRoutes.kt` and `PacksRoutes.kt`
(`POST /wants/diff`, the dry removal, the aliases; end blocks), `DirectCapTest`, `AreaPartsTest`, a `features` step
`wants-overlap` with its place in `tools/test_android_ui.py`, an a11y screen `want-remove-confirm`
(`tools/android-a11y.py`), reference pages. After pass 3.
Interacts with: T445 (the editor shows the same diff; an edit's parts); T443b (`GET /areas/cells`).
Done when: ADR 0079's first two predictions on a debug emulator by `POST /wants/diff`, the first also for a pack, the
second over the synthetic want; section 8's lines; the strings in the report. Checks: the frames by taps in the
release step; the a11y screen; a direct-mode run.

## Recommendation

L1, one want per content id with a list of asks, the stored triple, two layers, one file, D4 with whole stubs, P1, one
want per pack name with a seam and a reconcile, removal as ADR 0079 item 4 has it, `holding`, ADR 0074's cut, four
passes. None is the owner's under ADR 0031 (no flow removed, no new data flow); the table's strings are shown.

## What would change this recommendation

- Wants are to be synced between phones: the local id then travels and is reviewed with the sync rule.
- The frozen reader or the downgrade run finds a v0.1.53 path that reads a stub as data or drops its tiles: D1.
- The union over the synthetic want passes a second on the emulator: a cell mask on disk (ADR 0079's second prediction).

## What ADR 0079 must say when it adopts this

1. A want has a local id (`w` plus 16 random hex, never sent or served) and a derived content id, the id ADR 0027 and
   ADR 0041 define, computed from the stored shape and zoom triple (`area`), from which `depths` is derived. Manifests,
   peers, the server, the stubs and derived files use it. Without a triple: a `c` id; a pack's own want: its name.
2. One want per content id, with a list of asks: `user`, `trip` (the saved trip's corridor), `roads`, `view`;
   `navigation` ("held for this trip") in memory. An ask is removed alone; the want goes with the last; an edit is one
   ask's, refused into another user's content and merged otherwise. The record names its trip.
3. Item 1 keeps two layers. A view is a `map` want; the `peaks` cache route and the second copy last until T444b.
   `keep` false asks nothing; `off`, `released`, `contours` are flags; `bounds` and `maxZoom` are promised to readers.
4. The store is `files/areas/wants.json`, written before the stubs; the old files are imported at every start (new
   records first, a missing stub a Remove only in a file the old build rewrote, an orphan stub adopted) and hold stubs
   with every key `opaqueOf` reads, so a downgrade keeps the tiles at their versions. The stubs' review date, the
   copies' 30 days, and the area-shaped view's end (T447b).
5. Item 2: nothing is released before its replacement is held (`holding`); the budget counts the act's fetch.
6. Item 4: a pack's own want asks no cells; one per pack name, made at `onDownloaded` with its origin and by the
   reconcile; a missing file is the row "Not on this phone"; removal as written, with `released` and the second removal.
7. The manifest between devices: unchanged for a want with a triple; one without is first written at the next unused
   version; a peer's refusal covers every parse failure, with the sentence and `areasRefused`.
8. ADR 0074 (a line there too): the cap asks the act's fetch; the cut stays the area's; a part that lacks nothing is
   saved with no tap; `Parts.saved` is not a holdings fact after T443b.

## Claims to verify

- Every pack arrival reaches `PackManager.onDownloaded` (`PackDownloader`'s run end, not for an update or `graphOnly`;
  `importFiles`). At the tag, `Record.parse` keeps a record without `area` opaque at any version (the frozen reader)
  and `dropUnheld` holds a stub's tiles at a moved source version (the downgrade run).
- Not verified: what a v0.1.53 peer's map shows of tiles served from a pack's profile into its `osm` route (since T356).
- Not answered, and why: the stored forms of T434's roads and country rows and T449's Roads level (none is on `main`)
  and T443c's summary key (not built). Section 1's carried keys and pass 2's fixture keep them out of pass 1's bytes.

## Critic's objections and responses

Review 1 (2026-12-03): adopt after revision; 3 blocking, 10 serious, 14 minor. Line by line in the task's report.

- **Blocking 1, 2, 3** (the stub loses kept tiles; depths cannot give the ids back; one reason loses asks): accepted.
  Whole stubs and the `holds` test (section 3); the stored triple (sections 1, 2); a list of asks (section 2).
- **Serious 4 to 13**: accepted. 6 is the coordinator's decision for ADR 0079 item 4 as written. 11 with a change: no
  frozen plan file; the cut stays the area's and a held part costs no tap. 13: two layers; the second copy to T444b.
- **Minor 14 to 27**: accepted. 18 with a change: a vanished map file stays "Not on this phone", since the old
  build's delete leaves nothing in the records to tell it from a Remove.
