package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.app.AppSettings
import io.github.jasondorjeshort.dystopo.app.ContourCache
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.Request
import io.github.jasondorjeshort.dystopo.app.Response
import io.github.jasondorjeshort.dystopo.app.blocks.BlockGather
import io.github.jasondorjeshort.dystopo.app.blocks.ext
import io.github.jasondorjeshort.dystopo.app.online.OnlineFetcher
import io.github.jasondorjeshort.dystopo.app.online.OnlineService
import io.github.jasondorjeshort.dystopo.app.packs.PacksUi
import io.github.jasondorjeshort.dystopo.app.trips.Trips
import io.github.jasondorjeshort.dystopo.areas.AreaDetail
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.BlockContent
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockNeed
import io.github.jasondorjeshort.dystopo.areas.BlockState
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.MapSchema
import io.github.jasondorjeshort.dystopo.areas.TripCorridor
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson

/**
 * Debug routes for areas of interest (T75; registered with one line in `Routes`):
 * - `GET /areas`: every area (kind, pinned, state, bytes, estimate, coverage now: tiles present out of the
 *   manifest's, per route), the cache, the running download and the prefetch state. `GET /areas/{id}`: one;
 *   `GET /areas/{id}/manifest`: its manifest with the tile lists.
 * - `POST /areas/download`: downloads an area. The area as a JSON body (`{"kind": "corridor", "line": [[lon, lat], ...],
 *   "bufferM": 500, "minZoom": 8, "maxZoom": 15}`, see [AreaOfInterest]) or query parameters (`bbox=w,s,e,n`,
 *   `line=lat,lon;lat,lon`, or `trip=<trip id or prefix>` for a kept route's corridor; with `bufferM`, `minZoom`,
 *   `maxZoom`, `name`, `contours=1`). A box is "Download this region" (a pack); a corridor is fetched into the tile
 *   cache and pinned. `GET /areas/download`: progress; `DELETE /areas/download`: cancel. T157: `demMaxZoom` (body or
 *   query) caps the elevation below `maxZoom` (vector to `min(maxZoom, 14)`), or `detail=full|medium|less|roads` in the query sets
 *   the zooms (medium: `maxZoom` 14, `demMaxZoom` 13; its id differs from the less and full ones'); a box with a cap is
 *   refused (400: a region pack holds one zoom range).
 * - T95: `POST /areas/plan` with the same parameters: the corridor's manifest size, tiles per route, and whether the
 *   pinned budget allows it (`fits`, `refusal`), with nothing started (what a trip's Offline button shows). T369: a box
 *   (`bbox=`) is planned as "Download this area" plans it, as a rectangle; with no server set the plan's `cap` (`direct`,
 *   `vectorTiles`, `maxTiles` 3000, `maxBytes` 50000000, `over`, `refusal`) is the public vector source's cap, and over it
 *   `refusal` is the cap's sentence ("This area needs about 4,700 map tiles, and the public map source allows 3,000 a
 *   download. ..."), ahead of the budget's; every start refuses alike (409 with the sentence). `GET /areas/download` `cap`
 *   (`vectorBytes` fetched, `stopped` at 50 MB); `GET /areas/countries` `direct`, `overCap` and each row's `vectorTiles`
 *   per detail (state `over_cap`); `GET /areas/picker` `overCap` and `cap`; `GET /areas/resume` `why` `cap` for a record
 *   over it (not resumed by itself while no server is set; `autoResume.stopped` `cap`).
 *   `GET /areas` and `GET /areas/{id}` give each area's `versions` (per source, what its tiles were fetched at),
 *   `olderThanSource` (the content names whose version the source has moved on from; empty when current, null when
 *   unknown; T573a: by the area's blocks where they say it) and `coverage.atOlderVersion` (tiles found only at the area's own older version). Downloading an area
 *   again is its Update.
 * - T573a: they also give `standing` ([AreaStanding]): how a finished area lies in its blocks, what its row goes by where `speaks` is true:
 *   `blocks`, of them `missing` (`lacking`: a tile of it is nowhere on the phone) and `newer` at the source (`newerIn` its layers; null: not
 *   known), `heldBack`, and of its `tiles` `tilesHeld` and `tilesDone` (what an update does not have to fetch). T619: `bytesLeft` is about
 *   what makes it whole ([io.github.jasondorjeshort.dystopo.areas.TileSizes]). Null: the record alone says it.
 * - `POST /areas/{id}/pin?on=0|1`: pin or unpin (T91: 409 for a pack-backed area, which is never evicted); `DELETE /areas/{id}`: remove (a box's pack is deleted, a corridor's
 *   tiles leave the cache).
 * - T106: `POST /areas/{id}/retry` is the card's Retry (the corridor downloaded again, as Download again; 409 for a
 *   pack-backed area); `POST /areas/{id}/dismiss` its Dismiss on a failed, partial or refused download: the message
 *   goes, the area keeps what it has (`done` when whole, else `partial`) or is removed when nothing of it is on the
 *   phone (`removed` true). `GET /areas` also has `fromOtherSource` per area (fetched from a source the phone no
 *   longer reads: then `olderThanSource` names what it holds, and Update fetches it from the source set now and
 *   deletes the old source's tiles in its cover) and `pinnedBySource` (pinned tiles and bytes per source cache key,
 *   `inUse` when the phone reads that source now).
 * - `POST /areas/trim?mb=N`: sets the online cache's cap to N MB now (not saved; `restore=1` goes back to the
 *   setting) and evicts unpinned tiles down to it; answers the cache before and after and every area's coverage,
 *   which is how "pinned areas survive a trim" is checked.
 * - `GET /areas/prefetch`, `POST /areas/prefetch?on=0|1`: "ahead on the route" while navigating ([AheadPrefetch]).
 * - `POST /areas/ui?open=1|0`: the Areas screen. T221: `detail=<id>` taps that area's row (its zooms and bounds open or close);
 *   T234: or a row id of `GET /areas/rows` (`pack:<name>`, `area:<id>`). T585: `updateFrom=<id>` opens the row of an opened file's area on
 *   the question of "Update from ..." (`updateFrom=0` takes it back); the action itself is `POST /areas/rows/action` with the row's own word.
 * - `POST /areas/ui?show=true|false[&catalog=1|0][&fold=1|0][&full=1][&detail=]`: open or close the Offline maps list (T235,
 *   ADR 0056 B1b: the one list; for screenshots; `POST /packs/ui` is its older name); `catalog=1` opens the fold "More ways to add a
 *   map" and its "From server" section (the list at its lower height, catalog outlines on the map, camera fitted to them);
 *   `fold=1|0` opens or closes the fold alone; `full=1` is the "Full list" action (the full height, the catalog closed). T222:
 *   `detail=cat:<id>` opens a catalog row's detail and `pack:<name>` (or `job:<name>`) or `area:<id>` a row of the list, as a tap
 *   on it does (empty: none). Answers `visible`, `detail`, `rowDetail` (the list's open rows), `catalogOpen`, `foldOpen` (null:
 *   open while the list is empty), `height` (`full` or `lower`), `firstVisibleItem` and `localRows` (every row of the list).
 * - T585: `GET /areas/files`, the areas made of opened files ([io.github.jasondorjeshort.dystopo.app.packs.FileAreas]): per area its note
 *   (`archives`: `dataset`, `first` and `second` account, `gone`, `stays` why the copy stays, `unread`, `need`, `tries`; `updating`, `removed`) and
 *   `copies`, how many of its files' copies are on the phone; `progress`, `source`, this `start`, `unreadable` notes.
 * - T234 (ADR 0056, B1a), the one list of offline maps ([OfflineMapList]): `GET /areas/rows` gives
 *   `{rows:[{id,name,bytes,state,tone,detail,actions,pack,recordId,bounds,detailOpen}],count,ms}`, in the sheet's order, one row per
 *   pack name (`pack:<name>`: on the phone, named by a record, downloading, the region job's) and one per record with no pack or
 *   unreadable (`area:<id>`); `state` is the row's word as drawn, `actions` the labels its opened row offers. `POST
 *   /areas/rows/action?id=<row id>&action=<label>` runs one as its tap does (Remove: every record naming the pack, then the pack and
 *   its download; an update or a trail-network fetch is only stopped) and answers its `result` with the rows after it.
 *   T406: an area's Update, Download again or Retry while another area downloads is queued behind it (`result.queued`, `behind`,
 *   `position`; the row reads "Update queued", or "Waiting" for a Retry; `GET /areas/download` `queued`), and an area's Remove while
 *   its download again runs or waits only stops it (`result.areaStopped`). T416: while the online cache's index is built, any of the
 *   three is queued for the count at once (`behind` `count`; the row adds "Starts by itself once the map tiles are counted.") and
 *   the count's end starts it, decided with the tiles counted.
 *   T342: each row's `off` is its "Use on this phone" switch (true: the map is off, false: on, null: a row without one);
 *   `POST /areas/rows/off?id=pack:<name>&off=1|0` sets it as the switch does, without a restart (`name=<pack>` for `id`), and
 *   answers its `result` (`off`, `records` changed, `listed`, `offNames`, `active`, `inUse`) with the rows after it.
 *   T366: each row's `level` (`full`, `medium`, `less`, `low`, `off`; [DetailOutline]) and `outline` (`colour`, `width`, `dash`,
 *   `dots`, `fill`, `night`: how its outline and swatch are drawn in the map's palette now).
 *   T421 (ADR 0075): each row's `section` (`yours`, `app`: "Your areas", then "Downloaded by the app"); the app's rows are the sky
 *   views' kept reads (`area:<id>`), `app:trip` ("Held for this trip", while navigating) and `app:world` ("World overview (built
 *   in)"). At the top `sections` (`yours`, `app`: `heading` as drawn, `count`, `bytes`) and `budget` (`inUseBytes` the offline
 *   budget in use, the pinned tiles and the world overview's copy; `rowsBytes` the rows that count in it; `diffBytes`; `budgetMb`;
 *   `pinnedTilesBytes`, `worldOverviewBytes`, `tripBytes`; `rowsCounted` their ids; `indexing`). `GET /areas` carries the same
 *   `budget`; `GET /areas/prefetch` `heldBytes` the trip's row's size.
 * - T221, a removal you can see: `DELETE /areas/{id}` answers when the tiles are gone (`ms`, `tilesDeleted`); until then the area
 *   stays in `GET /areas` and `GET /areas/{id}` with `state` `removing` and `removing` (`done`, `total`, `line` as the row reads
 *   it, `ms`). `chunkDelayMs=N` (0 to 10000) waits after each chunk of 256 tiles, so a screenshot can catch the row.
 *   Each area in `GET /areas` has `detailOpen` and `detailLines` (what a tap on its row opens). The removal is in memory only.
 *   `GET /areas/picker` `fit`: the camera's last fitted `box` (a country's: `countryBox`) and its `centre`, the point at the middle
 *   of the band above the card; `GET /camera`'s centre lies below that point, since the card covers the map's lower part.
 *   T574: `camera` (`easing`; `back`, the `lat, lon, zoom` Cancel goes back to; `handlesInReach`); `wait=ms` waits for the camera
 *   too. `POST /areas/picker/cancel` is the card's Cancel (the camera goes back), `/areas/picker/close` only shuts the editor.
 * - T130, the corridor every trip keeps ([TripCorridors]): `GET /areas/trips` (the width setting `widthM`, `notKept`
 *   trips, `notes` (why a trip has none: over the budget, no source), `queued`, `refusals`, `lastRun` and every trip's
 *   `corridors` with their width); `POST /areas/trips[?wait=ms]` runs a reconcile (answers after it with `wait`). A
 *   trip's area carries its `tripId`; `POST /areas/{id}/pin?on=0` and `DELETE /areas/{id}` on one also stop keeping that
 *   trip (not made again until Keep offline, `POST /routes/{id}/corridor?keep=1`, or Pin). The width is
 *   `POST /settings?tripCorridorM=` (0 off, 100 to 10000 m; 1000 by default), also the default `bufferM` of `?trip=`.
 * - T136: the width syncs (`app.tripCorridorM`); raising `pinnedCacheMb` retries a refused corridor (T573a: and any other refused area); a trip edited during its
 *   corridor's download cancels it (`lastRun.cancelled`), and `GET /areas/download` keeps the ended downloads in `recent`
 *   (newest first, five); `GET /areas` `outline.corridors` is every kept corridor, with `drawn` while the sheet shows it.
 * - T140 (ADR 0041): polygon areas. `POST /areas/plan` and `POST /areas/download` take a polygon body
 *   (`{"kind": "polygon", "rings": [[[lon, lat], ...], ...], "bufferM": 0, "minZoom": 8, "maxZoom": 15, "name": ...}`, rings
 *   even-odd, holes and parts as more rings) or `ring=lat,lon;lat,lon;...` (more rings after `|`), and the area around a
 *   point as `around=lat,lon&radiusM=` (the one-point corridor up to 20 km, a 48-vertex polygon circle beyond). The plan of
 *   a drawn area or a disc is made on the phone and adds `shape` (box, corridor, disc, polygon), `manifestVersion`,
 *   `sizeLine` ("About 170 MB (1,300 tiles) at full detail"), `timeLine` and `seconds` (at the last completed download's
 *   speed; null before the first), `lessDetail` (z8 to z13: `zooms`, `bytes`, `tiles`, `line` "Less detail (about 30 MB)",
 *   `fits`, `refusal`) with `offerLessDetail` (when the full plan is refused); T157: `mediumDetail` (`zooms` 8 to 14,
 *   `demMaxZoom` 13, `id`, `bytes`, `tiles`, `line` "Medium detail (about 60 MB)", `fits`, `refusal`), and every plan's
 *   `demMaxZoom` and `detail` (`full`, `medium`, `less`, or null for other zooms). Over the budget its `refusal` is "This area is about 450 MB; 1.6 GB of your 2 GB offline budget is in use. Make the
 *   area smaller, choose less detail, or raise the budget in Settings › Storage." `GET /areas` gives each area
 *   `needsNewerApp` (a record of a version or kind this build cannot read, kept as it was, pinned by its `bounds` and
 *   `zooms`; `needsNewerAppReason` the raw sentence; Pin, Retry and Dismiss answer 409), a polygon's `rings`, `vertices`
 *   and `areaKm2`, a disc's `radiusM`, and `files` (records in `areas.json` and in the sibling `areas2.json`).
 *   `GET /areas/download` `recent` no longer repeats the job shown above it; `GET /areas/trips` `lastRun` is the last run
 *   that made, refused, cancelled or released a corridor (a run that did nothing leaves it).
 * - T142 (ADR 0041 §5), the area picker ([AreaPicker]), so the sheet is scripted and screenshotted:
 *   - `GET /areas/countries[?find=text][&wait=ms]`: the bundled countries ([CountrySizes]; all, or `Countries.find`'s matches
 *     in its order), each with `code`, `name`, `nameLong`, `continent`, the row's `detail` (`full`, `medium` or `less`: the
 *     deepest that fits the budget), `zooms`, `demMaxZoom`, `state` (`measuring`, `fits`, `over_budget`, `too_large`),
 *     `greyed`, `sizeText` (T157: the three sizes, "Less 28 MB · Medium 40 MB · Full 230 MB"), `sentence` (a greyed row's),
 *     `bytes`, `tiles`, `less`, `medium` and `full` (each `bytes`, `tiles`, `id`: what the download asks for), `downloaded` (the row's mark) and `downloadedId`; with
 *     `wait` it measures the rows first. At the top `measured`, `greyed`, `tooLargeNames`, `pinnedBytes`, `budgetMb`, `heapTiles`
 *     (T152: the tiles the tile cache index holds comfortably; said, never a refusal), T170 `coverCache` (`CountrySizes.coverStats`).
 *     `POST /areas/countries[?filter=text]` opens the list in the sheet with that filter.
 *   - `POST /areas/country?code=<ADM0_A3 or ISO>[&detail=full|medium|less|roads]`: the country's summary (the default detail without `detail`).
 *   - T574 (ADR 0089 item 12), the one editor and its entrances: `POST /areas/draw[?map=1]`: the polygon on the current view, at the
 *     view's detail ("Draw an area" in the list; with `map=1` the map's "Download this area", whose Cancel goes back to the map);
 *     `[?ring=lat,lon;lat,lon;...]` that ring instead, at full detail, the camera on it. `POST /areas/around?at=lat,lon[&radiusM=][&name=]
 *     [&sheet=1]`: the circle ("Download around here"; a search result's with `name`). `POST /areas/country` above: a country's outline.
 *   - `GET /areas/picker[?wait=ms]` (also `GET /areas/draw`): the editor's state: `mode`, `shape` (`polygon`, `circle`, `country`),
 *     `title`, `name`, `detail`, `planned` (the figures are of the shape in view), `fetchLine` (the live line, "Downloads about 128 MB
 *     (1,414 tiles)") and `fetch` (`tiles` and `bytes` to fetch, `heldTiles` of `areaTiles` on the phone, `mapTiles` of them only in a map, `areaBytes`, `heldKnown`), `details` (each
 *     of the four: `label`, `tiles`, `bytes`), `hint`, `timeLine`, `heldLine`, `nothingNew`, `refusal`, `taps`, `tapsLine`, `button`,
 *     `canDownload` (false while the shape in view is measured), `zooms`, `demMaxZoom`, `id`, `full`, `medium`, `less` and `roads` (the plans), `drawing`
 *     (`ring`, `vertices`, `areaKm2`, `canUndo`, gesture counters), `circle` (`lat`, `lon`, `radiusM`, `radiusText`, `handle`,
 *     `place`), `country`, `fit`. `wait` answers once `planned` (or the time is up).
 *   - `POST /areas/draw/touch?op=drag&index=i[&mid=1]&to=lat,lon`, `op=tap&at=lat,lon` and `op=hold&index=i` act through the map
 *     view's own touch dispatch, as a finger would (drag a vertex or the midpoint after it, tap the map, long-press a vertex); with
 *     a circle up `op=drag&to=lat,lon` drags its handle. `POST /areas/draw/undo` is Undo. Each answers the state (`wait` as above).
 *   - `POST /areas/picker?detail=full|medium|less|roads&name=&radiusM=&step=up|down`: the editor's choices (`step`: the circle's
 *     radius as TalkBack steps it); `POST /areas/picker/download` its Download (202, the download's start; 409 with the refusal, or
 *     while the shape in view is measured); `POST /areas/picker/close` Cancel.
 *   - `POST /areas/{id}/rename?name=`: the card's Rename.
 * - T575 (ADR 0089): `POST /areas/{id}/edit[?wait=ms]` is the row's "Edit shape": the editor on the area's stored shape and detail; 409 with the
 *   sentence for the user where that cannot be edited (a trip's, a country, a roads row, a kind of map without a shape). `GET /areas/picker` then
 *   has `editing` (`id`, `name`, `detail`, `changed`, `newId`, `downloadBytes`, `downloadTiles`, `freesBytes`, `waits`: no source is set, `heldSquares`:
 *   the squares tinted; T619: `downloadMapTiles`, and `renewsTiles` with the sentence `renewsLine`: of these tiles those that replace older ones), `fetchLine` "Downloads 40 MB, frees 12 MB", `button` "Save", `canDownload` whether Save may go, `saving`; the routes above
 *   change the shape and the detail, and `POST /areas/picker/download` is Save: it answers when what is freed is gone (`id`, `fromId`, `line`,
 *   `downloadBytes`, `freedBytes`, `tilesDeleted`, `started`, or `why` the download did not start). With `ring=` or `detail=` or `name=` and
 *   `save=1[&chunkDelayMs=N]` the edit is made at once, without the editor.
 * - T575: `POST /areas/draw/point?go=next|previous|north|south|east|west`: the point controls; `drawing.point` and `drawing.pointLine` say which
 *   corner and how far it has gone since it was chosen.
 * - T152 (ADR 0041 §3's T152 note): no heap refusal. Every plan (`POST /areas/plan`, the picker's `full` and `less`) carries
 *   its estimate (`bytes`, `estimated`, `sizeLine` "About ..."), `rows` (the rows of tiles its manifest covers), `refused` (the budget's
 *   refusal only), `pastHeapLimit` and `heapTiles` (past the tile cache index's comfortable size: said, and Download proceeds)
 *   and `manifestMs`; `GET /areas/draw` adds `refused`, `pastHeapLimit` and `heapTiles` for the plan shown.
 *   In direct mode a download is exempt from the session cap (`GET /online` `direct.sessionCapExempt`).
 * - T151, interrupted downloads ([ResumeCheck]): a record carries `cancelled` once the user cancelled it, `autoResume` (`failures`,
 *   `attempts`, `nextAt`, `stopped`: `failures` or `refused` with `budgetMb`, `runFrom`, `trigger`), and the `cursor` that a version
 *   before the blocks left in it, which nothing writes now. `GET /areas/resume`: the last check (`triggers`, `ms`, `records`,
 *   `unfinished` with each one's `why`: running, ending, cancelled, stopped, refused, backoff, ready; `started`, `waitingFor`,
 *   `note`, `nextAt`), `runs`, `triggersSeen`, `queued`, `timerAt`, `repairedAtStart` (records found left downloading),
 *   `unfinishedNow` (the same read now, nothing started) with `nowMs`, `backoffMs`, `maxFailures`. `POST /areas/resume[?trigger=]`
 *   runs a check now (trigger `debug` by default, which skips a backoff's wait like app start; `backoff` does not).
 *   `GET /areas/download` `resume`: `trigger`, `stalled`, `stalledByNetwork`, `pausedBy`. `DELETE /areas/{id}` answers `ms`; each area's `coverage` adds `rows` and `ms`
 *   (counted row by row).
 * - T573a: `GET /areas/download` `loop`: the one loop that fetches, renews and deletes ([AreaLoop]): the area `at` work, `busy`, `stopped` by the system, what it
 *   `waitsFor` (build, network, count, versions), `building`, `opensAt` (the back-off), its `runs`, `trouble`, the `taps` stored (one stays until its area
 *   has everything), `choose` and `unsettled` (times) and the `releases` not carried out yet (`kind`, `area`, `at`, `blocks`). While `at` is another
 *   area or null the job shown may be an earlier tap's: `POST /areas/download` stores the tap and answers, and with another area at work
 *   it answers `queued` and `behind` instead of `download`.
 * - T572a: the fixtures of T377 and T434 write their tiles as a download does, in blocks (`blocks`: how many ended how); `loose=1`
 *   leaves them loose, as an area from before T572a has them.
 * - T377, the fixture for "an area kept as tiles" (wave 49; T378 and T386 reuse it): `POST /areas/fixture/tiles?pack=<name>`
 *   records a drawn area as a finished tile area from tiles already on the phone, with no request to the network: the area
 *   (a polygon `ring=lat,lon;...`, by default a ring around Paradise on Mount Rainier; `detail=full|medium|less`, medium by
 *   default; `name=`, "Paradise tiles" by default) gets the vector tiles of its download's rows that the pack <name>'s vector
 *   archive holds, copied into the online cache under the keys an area download writes (`Areas.keyPrefixes`, the current
 *   version), a manifest of those rows (the vector item only: tiles the pack lacks are left out, the elevation is not
 *   seeded) and a record `done`, pinned, from the online source in use (409 without one). `skipOpen=1` copies as a download
 *   does next to an open map ([Reconciler]): a tile an open map answers is left out of the cache but stays in the
 *   manifest, so the area holds fewer tiles than its shape (with the pack on, none). Answers `id`, `name`, `zooms`,
 *   `copied`, `skippedOpenMap` and `outsidePack` per zoom, `bytes`, `ms`, `keyPrefix`, `network` false and the record.
 *   `DELETE /areas/{id}` removes it with its tiles. The pack is read even while it is off (`POST /areas/rows/off`).
 *   T378: `dem=1` (default off) also copies the pack's elevation tiles of the area's elevation rows (its download's `dem` item,
 *   to the detail's elevation zoom) under the keys a download writes, and the manifest gets that item: the area then holds its
 *   terrain with the pack off and no network (the sky views' step); answers add `demCopied` per zoom and `demBytes`.
 * - T386, T576: an area with added detail that waits carries `raise` (`minZoom`, `maxZoom`, `demMaxZoom` held, `deferred`); `POST
 *   /areas/rows/action?action=Start` starts it. Its shape and detail are changed by `POST /areas/{id}/edit` alone.
 * - T576: `GET /areas/{id}/remove` is what the row's Remove says before it is made: `frees`, `shared` (stays, other saved areas use it), `beside` (goes with an area beside it), `ofFile`
 *   (stays, a map file's), `unreadable`, `line`, `ms`. `POST /areas/ui?remove=<id>` opens the row with its question (`remove=0` takes it back).
 *   `GET /areas/rows` gives each row's `stateLine`, what the closed row says (null: nothing), beside `state`. Debug builds: `POST
 *   /areas/fixture/state?id=<area>&as=full|network|closed|failing|budget|nosource|cap|raise|done` writes the area's record as a download that ended
 *   so leaves it, its tiles untouched, and answers its row; `POST /areas/fixture/unused?id=<area>` takes the area off the list and leaves its blocks,
 *   as nothing else does: `unusedMaps` of `GET /storage` counts them.
 * - T618, what the list costs ([SheetTimes]): `GET /areas/rows` gives `parts`, the ms of each part of its own read, which counts all that is due first; it and
 *   `GET /areas/opens`, which reads nothing and says too whether the block files and the loose tiles are `listed` since the start, give `openings`, the last twelve of the sheet, times by the phone's clock from the tap: `rowsMs` (the first rows drawn),
 *   `countedMs` (a list with no row still being counted), `openMs`, `closed`, `reads` with `readMs`, `countMs` (what the counts took), `first` (the parts of the first
 *   read) and `said` (per row its lines, one after the other). `POST /areas/counts?holdMs=<ms>` holds each count back that long, for a frame of the rows meanwhile
 *   (0: not), and `forget=1` drops the remembered counts and the last list, as a start of the app does. Debug builds: `POST
 *   /areas/fixture/large?blocks=<n>[&part=85][&small=<n>]` makes up an unfinished area at Bonneville of at least that many blocks, `part` percent of
 *   them on the phone, and `small` finished ones beside it, their tiles made up; a source must be set, and nothing is fetched. Minutes for 20,000 blocks.
 *   T620: `?id=<area>&more=<n>` lands what is missing of the next `n` map blocks (0: none) of that area, its record left alone, and answers `whole` (its whole blocks) and
 *   `looks` (`GET /holdings` `picks.whole`), each before and after, every block of the area (`of`) asked for at both.
 * - T407, a large area's Update: a start queued behind another download (T406) and refused at its turn says why on its row
 *   (the record's `error`) while the next queued one runs. The fixture takes `older=dem` (or `older=dem,osm`): the record holds the elevation as an area from before T398's
 *   content version did (`dem` ""), and with `osm` an older vector version too, so `olderThanSource` names them; its manifest then
 *   carries the area's whole elevation item (not copied: an Update fetches it).
 * - T413, an area left by an earlier run of the whole area: the fixture takes `state=done|partial|failed|cancelled|downloading`
 *   (done by default; the others with the cursor an older version leaves, which nothing reads), `refused=cap` (the record's `error` the cap's
 *   sentence of the shape's whole manifest and its resumes stopped, as v0.1.47 left a large area whose Update the cap refused; 400
 *   for a shape within the cap) and `planned=whole` (its planned bytes the shape's estimate); answers `elevationOnly` (an Update
 *   fetches its elevation alone). `fill=1` keeps the shape's vector tiles the pack lacks as empty tiles (counted in `outsidePack`), so
 *   a large area holds its whole shape as a downloaded one does. With `older=dem` and `dem=1` the elevation tiles are copied and the
 *   manifest keeps the shape's estimated elevation item, so an Update's budget check counts the net change against real bytes. `GET /areas/rows`' row of such an area, older in `dem` alone with its vector tiles held, reads
 *   "Update available" (or "Update queued" while it waits) without the earlier run's reason, and its Update or Retry runs elevation only.
 * - T573b (ADR 0089), an area that takes several taps in direct mode: `POST /areas/plan` `cap.fetchTiles` (the vector tiles its download takes
 *   now: whole blocks with their overview, less what is on the phone; `vectorTiles` are the shape's own), `cap.taps` (how many taps those take;
 *   all three null with a server set and for what the cap refuses) and `cap.tapsLine` (the Download card's sentence, null for one tap); `GET
 *   /areas/picker` `taps` and `tapsLine`, by the same count. `POST /areas/download` starts it, as the card does.
 * - T573b, an area an older app saved in parts (ADR 0074): its record is read as one area: `partial` and stopped for the `cap` between two parts,
 *   as any download when one was under way, `done` during an Update; `heldInPart` while some of it is on the phone. The fixtures: `POST
 *   /areas/download?...&parts=before` records the area as a build before there were parts did (`state=` done by default, nothing fetched; T576: with `made=1` as this app makes a new one, `madeInBlocks`), and
 *   `parts=older[&count=3][&saved=1][&started=1][&updating=1]` as one with parts did.
 * - T434 (ADR 0073, the roads rows; [RoadsRows]): `GET /areas/roads` gives `rows` (each roads row on the phone: `country`, `name`,
 *   `id`, `state`, `bytes`, `tiles`, `error`), `offers` (each country an area touches with no row: `country`, `name`, `tiles`,
 *   `bytes`), `holders` (the areas the offers come from, with the countries each touches) and `lastAreaStart` (the last new area's
 *   tap: `area`, `countries`, `held`, `started`). `POST /areas/roads/get?country=<code>` is the offer's Get (as `POST
 *   /areas/rows/action?id=app:roads:<code>&action=Get (about …)`): the row recorded and started, or queued behind a download. `GET
 *   /areas/rows` lists a roads row in the `app` section titled "Roads for long routes, <country>" and an offer as `app:roads:<code>`
 *   with the one action "Get (about N MB)". The fixture `POST /areas/fixture/roads?pack=<name>[&country=USA]` records country's row
 *   as downloaded from the pack's own z7 tiles inside it (copied into the cache under the keys a download writes; nothing fetched;
 *   409 with no online source), and B is made again as after a download: answers `id`, `country`, `copied`, `tilesOfRow`, `bytes`,
 *   `ms` and the record; `DELETE /areas/{id}` removes it.
 * - T464 (ADR 0074's amendment): the fixture `POST /areas/download?...&parts=capped` records an area as its
 *   first download left it at the 50 MB of one tap ("0% saved", "Continue"), nothing fetched.
 * - T573a (ADR 0089; by cell before it, T443b, T443c): `GET /areas/cells[?id=<area>][&tile=<osm|dem>/<z>/<x>/<y>]` gives `ledger`, the record of
 *   the loose tiles by cell (`state` loading, ready, building or failed, `why`, the file's and the live records' bytes, `cells`, `records`,
 *   `heapBytes`, `head` {`follows`, `pending`} (the rule in `docs/reference/android-online.md`), `appends`, `flushes`, `syncs`, `compactions`,
 *   `removedByIndex`, `load`, `rebuild` and `buildMs`, T443j's below), and of an area how it stands **by its blocks**: `standing`
 *   ([AreaStanding.json]: `blocks`, `missing`, `lacking`, `newer`, `newerIn`, `heldBack`, `tiles`, `tilesHeld`, `tilesDone`, `edges`, `speaks`),
 *   `states` (by layer, how many of its blocks are `met`, `stale`, `better`, `missing`), `heldBack` (up to 20 blocks that three runs failed on),
 *   `current` (`current` of `cells` places, `line` as the row has it), `lastFetchedAt`, `olderThanSource`, `autoResume`, `schemas` (T564: its map
 *   tiles from the source in use by schema: `tiles` and `byZoom`, each `outdoors`, `mixed`, `public`, `unknown`) and with `tile=` `servedAt` (where
 *   that tile is read from now with no network: `source`, `version`, `current`, `key`, `schema`). Debug builds:
 *   `POST /areas/fixture/older?id=<area>&blocks=<n>` writes the first n of the area's blocks again as version "0", long ago, and puts "0" in the record, as an
 *   Update cut short leaves an area; `POST /areas/fixture/cells?id=<area>&fail=<n>` does so with n map blocks and holds them back, as if three
 *   runs had failed on them. Both answer `blocks`, `older` and what `GET` says; 409 where no block is here as the source has it. `GET /areas/resume`
 *   has `chain.refusals` (each record whose download Android refused the foreground: `id`, `name`, `state`, `refusedAt`; it finishes once the
 *   app is opened); a record's `autoResume` carries `foregroundRefusedAt` while set.
 * - T443j (ADR 0071, the ledger's first build on a large store): `ledger.state` reads `building` while the ledger is built from the
 *   index, and `ledger.rebuild` is the build of this process (null when the ledger followed the index): `phase` scanning, writing,
 *   paused (the screen left with no notified job: ADR 0071 §3) or done (failed), `why`, `keys`, `keysScanned`, `keysNotKept`, `cells`
 *   (this run's scan), `written` (cells appended across the build, a run cut by a kill included), `position` (the last cell written and
 *   journalled, in the build's order), `resumedFrom` (the journal's position this run went on from, null for a fresh build) with
 *   `skippedAsWritten`, `resumes`, `batches`, `pauses`, `pausedMs`, `scanMs`, `scanLockedMs` (its time inside its chunks, holding the cache's
 *   lock), `writeMs`, `buildMs` (active, the runs before a kill
 *   included), `heapBytes` (the scan's arrays at their peak), `restarts` (a Clear started it over), `lateCells`, `fetchedAtFromAreas` and
 *   `fetchedAtBuildTime` (cells dated by an area record, by the build's time), `startedAt`, `at`, `pace`; `ledger.buildMs` the same
 *   figure at the top. `POST /areas/ledger/build?scanMs=<0..60000>&writeMs=<0..60000>[&forget=1]` sets the pace of the next builds
 *   (a sleep after each chunk of the scan and each batch written, so Home or a kill can land midway; both 0 clears it) and with
 *   `forget=1` deletes the ledger's header, so the next start builds it as after a v0.1.54 run; answers `pace` and `forgot`.
 * - T444c (the want's specification §3, pass 2; `files/areas/wants.json`): `GET /wants` lists every want (`id` the local id, `name`,
 *   `contentId`, `recordId` the `GET /areas` id it is shown as, or null for a pack found by its file, `pack`, `kind` `area`, `pack`,
 *   `pack-file`, `record` (a record kept opaque), `stub` (a stub adopted) or `opaque` (a want this build cannot read), `asks`,
 *   `heading`, `flags`, `state`, `bounds`, `maxZoom`, `stubs` written for it, `holding`, `opaque`), with `count`, `counts` by kind,
 *   `asks` by reason, `records`, `packFiles` (the reconcile's last list), `stubsAdopted` and `storeLost` (this start's import), `import`
 *   (`first`, `ms`, `copied`, `copiesDeleted` and every counter of the import), `saveCount`, `saves`, `lastSaveMs`, `maxSaveMs`,
 *   `fileBytes`, `stubs`, `copies` (each `*.pre-wants` copy with `importedAt` and `deleteAt`, 30 days on), `unreadable`, `offPacks`,
 *   `frozen`; it reads the pack files first, which runs the reconcile, so a pack pushed by adb has its want at once.
 *   `POST /wants/fixture/unreadable[?name=&bbox=w,s,e,n&maxZoom=]` (debug builds) adds a stub adopted as after a lost store (a box
 *   near Paradise at zooms 8 to 12 by default): its row reads "This area's details could not be read. Its tiles are kept."; answers
 *   the record and its row id. `?lose=1` instead cuts `wants.json` in half and stops this process's saves, so the next start loses
 *   the store and adopts every stub (`storeLost` true, the old file kept as `wants.json.bad`).
 * - T443c: T377's fixture writes the ledger's records of the tiles it copies (`cellRecords`), each cell at its keys'
 *   version; with `older=osm` (a source with a vector version) its vector tiles are kept under version "0", so an Update fetches them.
 * - T443d (ADR 0060's refresh settings, as amended): `GET /areas/refresh` gives the two settings (`keepMapsUpToDate`,
 *   `backgroundUpdatesMb`), `usedTodayBytes` (what automatic work received today, by local day), `count` (`usedTodayBytes`,
 *   `limitBytes`, `localDay`, `resetsAt`, `reached`, `line` as the Storage screen draws it, `notification` as the download's
 *   notification adds it), `days` (each area's days with its "Updating over about N days" line), `timerAt` (the next local day's
 *   check) and `job` (the running job's `refresh`: `countedBytes`, `limitStopped`). `POST /areas/refresh?now=1[&clockMs=<epoch ms>][&limitBytes=<n>][&start=0][&asServer=1]` (debug builds) sets
 *   the counter's clock (`clockMs=0` puts it back) and a limit below the smallest setting (`limitBytes=0` puts the setting's back),
 *   then runs the opening's refresh now as a new run (`now=1`; `start=0` plans and records the days, nothing started; `asServer=1`
 *   with it plans as with a server set); answers `check` and the refresh as `GET`: the resume check's result, or with `start=0` the
 *   `plan` by blocks ([io.github.jasondorjeshort.dystopo.areas.BlockRefreshPlan]), `usedTodayBytes` and `limitBytes`. `GET /areas/download`
 *   `refresh` is the job's block.
 * - T473 (the route network built under the download's notification): `POST /areas/fixture/graph-stale?id=<area>[&ask=1]` (debug
 *   builds) drops a held area's graph as if never built (its state, file, staging and mark: `AreaRouting.dropGraph`), so a
 *   restart or an opening builds it again; `ask=1` asks the build-only work now; `holdMs=<ms>` (with or without `id`) holds the
 *   build that long before each partition, so a test sees one under way (0 ends it). Answers `deleted`, `holdMs`, `owed` and `ask`.
 *   `GET /areas/resume` `chain.build` is the build-only work (`enqueued`, `running`, `work`, `runs`, `last`, `lastAsk`,
 *   `building`, `pendingBuild`); `last.graphs` the check's ask on an opening.
 * - T578a: `POST /areas/fixture/old-graph?id=<area>` or `?pack=<map in use>` (debug builds) puts its route network back as the last
 *   release before the routing pieces left it: one graph file of version 8 (an area's with its mark), its pieces deleted, so the
 *   next opening or route takes it over. Answers `bytes` and `owed`.
 * - T578b: `POST /areas/fixture/pieces?do=<changed|refreshed|due|hole|fail|mend>&id=<area>` or `&blocks=<x>/<y>,...` (z11 map blocks; debug
 *   builds) makes the routing pieces of those blocks ones of other tiles than are held, as after an update the user asked for or
 *   (`refreshed`) an automatic one, ends the wait of the latter (`due`), deletes them (`hole`), or deletes them and has their tiles fail as a damaged
 *   file would (`fail`) until `mend`. Answers `blocks` done. `do=cancel` is the notification's Cancel of "Your route" (`cancelled`).
 * - T508 (the user-initiated job, [DownloadJobService]): `GET /areas/download` adds `runner` (`job`, `worker` or null), `jobId`,
 *   `jobPending` and `job` ([DownloadJobService.json]; also `GET /areas/download/job`). `POST /areas/download/job` (debug builds):
 *   `fail=1|0` forces `RESULT_FAILURE` on every schedule (the fallback to the chain) or not, `probe=N` a job that only holds its
 *   notification N seconds, `cancel=1` cancels the job with the system.
 */
object AreaRoutes {
    private val item = Regex("^/areas/(a[0-9a-f]{4,16})(/manifest|/pin|/retry|/dismiss|/rename|/edit|/remove)?$") // T575: /edit; T576: /remove

    fun handle(app: DystopoApp, r: Request): Response? {
        if (r.path != "/areas" && !r.path.startsWith("/areas/") && r.path != "/wants" && !r.path.startsWith("/wants/") && r.path != "/packs/ui") return null // T444c: /wants
        return try {
            route(app, r)
        } catch (e: NoSuchElementException) {
            Response.json(mapOf("error" to e.message), 404)
        } catch (e: IllegalArgumentException) {
            Response.json(mapOf("error" to e.message), 400)
        } catch (e: IllegalStateException) {
            Response.json(mapOf("error" to e.message), 409)
        }
    }

    /** `POST /areas/ui?show=`, see the class comment. */
    private fun listUi(app: DystopoApp, r: Request): Response {
        val show = r.query["show"] != "false"
        fun flag(k: String) = r.query[k]?.let { it == "1" || it == "true" }
        val catalog = flag("catalog")
        val fold = flag("fold")
        val answer = app.map.onMain {
            PacksUi.visible = show
            if (catalog != null) PacksUi.catalogOpen = catalog
            if (catalog == true) PacksUi.fitRequest++
            if (fold != null) { PacksUi.foldOpen = fold; if (!fold) PacksUi.catalogOpen = false } // T235
            if (flag("full") == true) { PacksUi.catalogOpen = false; PacksUi.lowered = false } // T235: "Full list"
            r.query["detail"]?.let { d -> // T222; T235: a row of the one list opens as its tap does
                val row = d.replace(Regex("^job:"), OfflineMapList.PACK)
                when {
                    d.isEmpty() -> { PacksUi.detail = null; Areas.detailOpen = emptySet() }
                    d.startsWith("cat:") -> PacksUi.detail = d
                    row.startsWith(OfflineMapList.AREA) -> Areas.detailOpen += row.removePrefix(OfflineMapList.AREA)
                    else -> Areas.detailOpen += row
                }
            }
            linkedMapOf(
                "visible" to show, "detail" to PacksUi.detail, "rowDetail" to Areas.detailOpen.toList(),
                "catalogOpen" to PacksUi.catalogOpen, "foldOpen" to PacksUi.foldOpen, "height" to (if (PacksUi.catalogOpen || PacksUi.lowered) "lower" else "full"),
            )
        }
        return Response.json(answer + mapOf("firstVisibleItem" to PacksUi.firstVisibleItem, "localRows" to PacksUi.localRows)) // T57
    }

    private fun route(app: DystopoApp, r: Request): Response {
        graphStaleRoutes(app, r)?.let { return it } // T473
        oldGraphRoute(app, r)?.let { return it } // T578a
        piecesRoute(app, r)?.let { return it } // T578b
        refreshRoutes(r)?.let { return it } // T443d
        standingRoutes(r)?.let { return it } // T443b, T443c, T573a
        ledgerRoutes(r)?.let { return it } // T443j
        wantRoutes(r)?.let { return it } // T444c
        pointRoute(app, r)?.let { return it } // T575
        picker(app, r)?.let { return it } // T142
        jobRoutes(app, r)?.let { return it } // T508
        when (r.method to r.path) {
            "GET" to "/areas" -> return Response.json(Areas.json() + ("budget" to budgetJson(OfflineMapList.rows(offlineMapInputs())))) // T421
            "GET" to "/areas/download" -> return Response.json((AreaDownload.json() ?: mapOf("state" to "idle")) + jobJson(app) + ("loop" to AreaLoop.json())) // T508: the runner
            "DELETE" to "/areas/download", "POST" to "/areas/download/cancel" -> return Response.json(mapOf("cancelled" to AreaDownload.cancel(), "download" to AreaDownload.json()))
            "POST" to "/areas/download" -> return Response.json(download(r), 202)
            "POST" to "/areas/plan" -> return Response.json(AreaDownload.plan(planArea(area(r).second)).json())
            "POST" to "/areas/trim" -> return Response.json(trim(r))
            "GET" to "/areas/trips" -> return Response.json(TripCorridors.json()) // T130
            "POST" to "/areas/trips" -> { // T130: a reconcile now (`wait=ms` answers after it)
                TripCorridors.request("debug route")
                r.query["wait"]?.toLongOrNull()?.let { TripCorridors.drain(it.coerceIn(0, 600_000)) }
                return Response.json(TripCorridors.json())
            }
            "GET" to "/areas/resume" -> return Response.json(ResumeCheck.json()) // T151
            "POST" to "/areas/resume" -> return Response.json(ResumeCheck.runNow(r.query["trigger"]?.takeIf { it.isNotBlank() } ?: ResumeCheck.TRIGGER_DEBUG))
            "GET" to "/areas/prefetch" -> return Response.json(AheadPrefetch.json())
            "POST" to "/areas/prefetch" -> {
                r.query["on"]?.let { AheadPrefetch.enabled = it == "1" || it == "true" }
                return Response.json(AheadPrefetch.json())
            }
            "POST" to "/packs/ui" -> return listUi(app, r) // the older name, which tools/ asks
            "POST" to "/areas/ui" -> {
                if ("show" in r.query) return listUi(app, r)
                val open = r.query["open"] != "0"
                app.map.onMain {
                    Areas.screenOpen = open
                    // T221: as a tap on the row; T234: a row id of `GET /areas/rows` too (`pack:<name>`, `area:<id>`).
                    r.query["detail"]?.let { d -> Areas.get(d.removePrefix(OfflineMapList.AREA))?.let { Areas.toggleDetail(it.id) } ?: d.takeIf { it.startsWith(OfflineMapList.PACK) || it.startsWith(OfflineMapList.APP) }?.let { Areas.toggleDetail(it) } } // T421: `app:trip`, `app:world`
                    r.query["remove"]?.let { s -> // T576
                        val id = Areas.get(s.removePrefix(OfflineMapList.AREA))?.id
                        if (id != null) { Areas.detailOpen = Areas.detailOpen + id; Areas.rowWanted = id }
                        Areas.removeAsk = id
                    }
                    r.query["updateFrom"]?.let { s -> // T585
                        val id = Areas.get(s.removePrefix(OfflineMapList.AREA))?.id
                        if (id != null) { Areas.detailOpen = Areas.detailOpen + id; Areas.rowWanted = id }
                        Areas.updateAsk = id
                    }
                }
                return Response.json(mapOf("open" to open))
            }
            "GET" to "/areas/files" -> return Response.json(io.github.jasondorjeshort.dystopo.app.packs.MapFiles.json()) // T585
            "GET" to "/areas/rows" -> return Response.json(rowsJson()) // T234
            "POST" to "/areas/rows/off" -> { // T342: a map's "Use on this phone"
                val name = r.query["name"] ?: r.query["id"]?.removePrefix(OfflineMapList.PACK)?.takeIf { r.query["id"]!!.startsWith(OfflineMapList.PACK) }
                    ?: throw IllegalArgumentException("id=pack:<name> (GET /areas/rows) or name=<map>")
                val off = when (r.query["off"]) { "1", "true" -> true; "0", "false" -> false; else -> throw IllegalArgumentException("off=1|0") }
                return Response.json(linkedMapOf("id" to OfflineMapList.PACK + name, "result" to io.github.jasondorjeshort.dystopo.app.packs.PackManager.get(app).setOff(name, off)) + rowsJson())
            }
            "POST" to "/areas/fixture/tiles" -> return Response.json(seedTileArea(app, r.query)) // T377: the wave's fixture
            "GET" to "/areas/roads" -> return Response.json(RoadsRows.json()) // T434
            "POST" to "/areas/roads/get" -> return Response.json(RoadsRows.get(r.query["country"] ?: throw IllegalArgumentException("country=<code> (GET /areas/roads offers)")) + rowsJson()) // T434
            "POST" to "/areas/fixture/roads" -> return Response.json(seedRoadsRow(app, r.query)) // T434
            "POST" to "/areas/rows/action" -> { // T234: a row's action, as its tap
                val inputs = offlineMapInputs(app)
                val id = r.query["id"] ?: throw IllegalArgumentException("id=<row id> (GET /areas/rows)")
                val row = OfflineMapList.rows(inputs).firstOrNull { it.id == id } ?: throw NoSuchElementException("no row '$id' (GET /areas/rows)")
                val action = r.query["action"] ?: throw IllegalArgumentException("action=<one of ${row.actions}>")
                return Response.json(linkedMapOf("id" to id, "action" to action, "result" to runRowAction(row, action, inputs, app)) + rowsJson())
            }
        }
        val m = item.matchEntire(r.path) ?: return Response.notFound()
        val id = m.groupValues[1]
        if (r.method == "GET" && m.groupValues[2].isEmpty()) Areas.removals.firstOrNull { it.record.id == id }?.let { return Response.json(removalJson(it)) } // T221
        val rec = Areas.get(id) ?: throw NoSuchElementException("no area '$id'")
        return when (r.method to m.groupValues[2]) {
            "GET" to "" -> Response.json(rec.json() + mapOf("olderThanSource" to Areas.outdated(rec), "standing" to Areas.standing(rec)?.json(), "coverage" to Areas.coverage(rec), "manifest" to Areas.manifest(rec.id)?.summary()))
            "GET" to "/manifest" -> Response.json(Areas.manifest(rec.id)?.json() ?: throw NoSuchElementException("area $id has no manifest (a pack-backed area: see its pack)"))
            "POST" to "/pin" -> Response.json(TripCorridors.userPin(rec.id, r.query["on"] != "0").json()) // T130: on a trip's corridor, also Keep offline or Stop keeping
            "POST" to "/retry" -> Response.json(retry(rec), 202) // T106: the card's Retry (a download again)
            "POST" to "/dismiss" -> Response.json(mapOf("area" to Areas.dismiss(rec.id)?.json(), "removed" to (Areas.get(rec.id) == null))) // T106
            // T130: a trip's corridor removed by hand is not made again. T221: `chunkDelayMs` slows the deletes for a screenshot.
            "DELETE" to "" -> Response.json(TripCorridors.userRemove(rec.id, r.query["chunkDelayMs"]?.toLongOrNull()?.coerceIn(0, 10_000) ?: 0))
            "POST" to "/rename" -> Response.json(rename(rec.id, r.query["name"] ?: throw IllegalArgumentException("name=<new name>")).json()) // T142
            "GET" to "/remove" -> { // T576
                val t0 = System.nanoTime()
                Response.json(Areas.removeFigure(rec).json() + ("ms" to (System.nanoTime() - t0) / 1_000_000))
            }
            "POST" to "/edit" -> editRoute(app, r, rec.id) // T575
            else -> Response.notFound()
        }
    }

    /** T142: the picker's routes (see the object comment); null for any other path. */
    private fun picker(app: DystopoApp, r: Request): Response? {
        val q = r.query
        return when (r.method to r.path) {
            "GET" to "/areas/countries" -> Response.json(countries(q))
            "POST" to "/areas/countries" -> {
                app.map.onMain { AreaPicker.openCountries(); q["filter"]?.let { AreaPicker.filter = it } }
                Response.json(pickerState(app, q))
            }
            "POST" to "/areas/country" -> {
                val code = q["code"] ?: throw IllegalArgumentException("code=<country code> (GET /areas/countries)")
                val detail = q["detail"]?.also { require(it in PICKER_DETAILS) { "detail must be ${PICKER_DETAILS.joinToString(", ")}" } }
                app.map.onMain { AreaPicker.openCountry(code, detail) }
                Response.json(pickerState(app, q))
            }
            "POST" to "/areas/draw" -> {
                val ring = q["ring"]?.let { s -> (AreaOfInterest.fromQuery(mapOf("ring" to s)).shape as io.github.jasondorjeshort.dystopo.areas.AreaShape.Polygon).rings.single() }
                check(app.map.onMain { AreaPicker.startDraw(ring, fromMap = q["map"] == "1") }) { "the map is not laid out, or the view crosses the 180th meridian" }
                Response.json(pickerState(app, q))
            }
            "GET" to "/areas/draw", "GET" to "/areas/picker" -> Response.json(pickerState(app, q))
            "POST" to "/areas/draw/undo" -> {
                app.map.onMain { AreaDraw.undo() }
                Response.json(pickerState(app, q))
            }
            "POST" to "/areas/draw/touch" -> {
                check(app.map.onMain { AreaDraw.active }) { "not drawing (POST /areas/draw first)" }
                fun point(k: String) = q[k]?.split(',')?.mapNotNull { it.trim().toDoubleOrNull() }?.takeIf { it.size == 2 } ?: throw IllegalArgumentException("$k=lat,lon")
                fun index() = q["index"]?.toIntOrNull() ?: throw IllegalArgumentException("index=<vertex>")
                val ok = when (q["op"]) {
                    "drag" -> point("to").let { (lat, lon) ->
                        app.map.onMain { if (AreaPicker.mode is AreaPicker.Mode.Around) AreaDraw.simulateEdgeDrag(lat, lon) else AreaDraw.simulateDrag(index(), q["mid"] == "1", lat, lon) }
                    }
                    "tap" -> point("at").let { (lat, lon) -> app.map.onMain { AreaDraw.simulateTap(lat, lon) } }.also {
                        Thread.sleep(android.view.ViewConfiguration.getDoubleTapTimeout() + 200L) // the vertex lands once no second tap came
                    }
                    "hold" -> app.map.onMain { AreaDraw.simulatePress(index()) }?.let { t0 ->
                        Thread.sleep(android.view.ViewConfiguration.getLongPressTimeout() + 250L)
                        app.map.onMain { AreaDraw.simulateRelease(t0) }
                        true
                    } ?: false
                    else -> throw IllegalArgumentException("op must be drag, tap or hold")
                }
                check(ok) { "the handle or the point is off screen" }
                Response.json(pickerState(app, q))
            }
            "POST" to "/areas/around" -> {
                val at = q["at"]?.split(',')?.mapNotNull { it.trim().toDoubleOrNull() }?.takeIf { it.size == 2 } ?: throw IllegalArgumentException("at=lat,lon")
                val radius = q["radiusM"]?.let { it.toDoubleOrNull() ?: throw IllegalArgumentException("radiusM must be metres") }
                app.map.onMain { AreaPicker.startAround(at[0], at[1], q["name"]?.trim()?.ifEmpty { null }, fromSheet = q["sheet"] == "1", radiusM = radius) }
                Response.json(pickerState(app, q))
            }
            "POST" to "/areas/picker" -> {
                val detail = q["detail"]?.also { require(it in PICKER_DETAILS) { "detail must be ${PICKER_DETAILS.joinToString(", ")}" } }
                val radius = q["radiusM"]?.let { it.toDoubleOrNull() ?: throw IllegalArgumentException("radiusM must be metres") }
                val step = q["step"]?.also { require(it == "up" || it == "down") { "step must be up or down" } }
                app.map.onMain {
                    detail?.let { AreaPicker.choose(it) }
                    q["name"]?.let { AreaPicker.name = it }
                    radius?.let { AreaPicker.setRadius(it) }
                    step?.let { AreaPicker.stepRadius(up = it == "up") }
                }
                Response.json(pickerState(app, q))
            }
            "POST" to "/areas/picker/download" -> Response.json(AreaPicker.download(), 202)
            "POST" to "/areas/picker/cancel" -> { // T574: the card's Cancel: the camera goes back too
                app.map.onMain { AreaPicker.back() }
                Response.json(pickerState(app, q))
            }
            "POST" to "/areas/picker/close", "DELETE" to "/areas/picker" -> {
                app.map.onMain { AreaPicker.close() }
                Response.json(pickerState(app, q))
            }
            else -> null
        }
    }

    /** The picker's state; with `wait=ms`, once the size line is of the shape in view (or the time is up). */
    internal fun pickerState(app: DystopoApp, q: Map<String, String>): Map<String, Any?> {
        val until = System.currentTimeMillis() + (q["wait"]?.toLongOrNull() ?: 0L).coerceIn(0, 300_000)
        while (true) {
            val j = app.map.onMain { AreaPicker.json() }
            val still = (j["camera"] as? Map<*, *>)?.get("easing") != true // T574: and the camera has landed
            if ((still && (j["planned"] == true || j["mode"] == null || j["mode"] == "countries")) || System.currentTimeMillis() >= until) return j
            Thread.sleep(100)
        }
    }

    /** T142: `GET /areas/countries`: the rows as the list shows them (see the object comment). */
    private fun countries(q: Map<String, String>): Map<String, Any?> {
        val all = io.github.jasondorjeshort.dystopo.boundaries.Countries.all
        val list = q["find"]?.let { io.github.jasondorjeshort.dystopo.boundaries.Countries.find(it, all) } ?: all
        val codes = list.map { it.code }
        val wait = (q["wait"]?.toLongOrNull() ?: 0L).coerceIn(0, 600_000)
        if (wait > 0) { CountrySizes.requestExtra(codes); CountrySizes.await(codes, wait) }
        val pinned = Areas.budgetBytes() // T421: the budget in use
        val budget = AppSettings.pinnedCacheMb
        val sizes = CountrySizes.entries
        val records = Areas.all()
        val direct = AreaDownload.direct() // T369
        val rows = list.map { c ->
            val e = sizes[c.code]
            val rec = records.firstOrNull { r -> e != null && r.id in e.ids }
            val row = countryRow(e, pinned, rec?.takeIf { it.pinned }?.bytes ?: 0L, budget, direct)
            fun m(x: CountryMeasure?, id: String?) = x?.let { linkedMapOf("bytes" to it.bytes, "tiles" to it.tiles, "tooLarge" to it.tooLarge, "id" to id, "vectorTiles" to it.vectorTiles) }
            val detail = AreaDetail.byKey(row.detail) ?: AreaDetail.LESS
            c to linkedMapOf(
                "code" to c.code, "iso3" to c.iso3, "name" to c.name, "nameLong" to c.nameLong, "continent" to c.continent, "toleranceM" to c.toleranceM,
                "detail" to row.detail, "zooms" to listOf(AreaDetail.MIN_ZOOM, detail.maxZoom), "demMaxZoom" to detail.demMaxZoom,
                "state" to row.state.name.lowercase(), "greyed" to row.greyed, "sizeText" to row.sizeText, "sentence" to row.sentence,
                "bytes" to row.bytes, "tiles" to row.tiles, "less" to m(e?.less, e?.lessId), "medium" to m(e?.medium, e?.mediumId), "full" to m(e?.full, e?.fullId),
                "downloaded" to downloadMark(rec?.state), "downloadedId" to rec?.id,
            )
        }
        return linkedMapOf(
            "total" to all.size, "shown" to rows.size, "measured" to rows.count { it.second["state"] != "measuring" },
            "greyed" to rows.count { it.second["greyed"] == true }, "tooLargeNames" to rows.filter { it.second["state"] == "too_large" }.map { it.first.name },
            "direct" to direct, "overCap" to rows.count { it.second["state"] == "over_cap" }, // T369
            "pinnedBytes" to pinned, "budgetMb" to budget, "heapTiles" to AreaDownload.heapTiles(), "coverCache" to CountrySizes.coverStats, // T170
            "countries" to rows.map { it.second },
        )
    }

    /** T234: `GET /areas/rows`: the one list's rows as the sheet draws them, with `detailOpen` per row, and how long the read took. */
    private fun rowsJson(): Map<String, Any?> {
        val t0 = System.nanoTime()
        val parts = SheetTimes.Parts()
        val rows = OfflineMapList.rows(offlineMapInputs(t = parts))
        val open = Areas.detailOpen
        return linkedMapOf(
            "rows" to rows.map { it.json(it.detailKey in open) }, "count" to rows.size,
            "sections" to OfflineMapList.Section.values().associate { sec -> // T421: each section's heading, rows and total
                val mine = rows.filter { it.section == sec }
                sec.key to linkedMapOf("heading" to if (sec == OfflineMapList.Section.APP) OfflineMapList.appHeading(rows) else OfflineMapList.YOUR_AREAS, "count" to mine.size, "bytes" to mine.sumOf { it.bytes })
            },
            "budget" to budgetJson(rows), // T421
            "ms" to Math.round((System.nanoTime() - t0) / 1e5) / 10.0,
            "parts" to parts.json(), "openings" to SheetTimes.json(), // T618
        )
    }

    /**
     * T421 (ADR 0075's prediction): the offline budget in use ([Areas.budgetBytes]: the pinned tiles and the world overview's copy)
     * against the sum of the rows that count in it ([OfflineMapList.budgetRowsBytes]); `diffBytes` the budget less the rows. Before
     * T421 the budget was `pinnedTilesBytes` alone.
     */
    private fun budgetJson(rows: List<OfflineMapList.Row>): Map<String, Any?> {
        val inUse = Areas.budgetBytes()
        val sum = OfflineMapList.budgetRowsBytes(rows)
        return linkedMapOf(
            "inUseBytes" to inUse, "rowsBytes" to sum, "diffBytes" to inUse - sum, "budgetMb" to AppSettings.pinnedCacheMb,
            "pinnedTilesBytes" to OnlineService.get(DystopoApp.instance).cache.pinnedBytes,
            "worldOverviewBytes" to io.github.jasondorjeshort.dystopo.app.firstrun.WorldOverview.storedBytes(DystopoApp.instance.filesDir),
            "tripBytes" to rows.firstOrNull { it.id == OfflineMapList.TRIP_ID }?.bytes,
            "rowsCounted" to rows.filter { it.section == OfflineMapList.Section.APP || OfflineMapList.IN_BUDGET in it.detail }.map { it.id },
            "indexing" to !OnlineService.get(DystopoApp.instance).cache.ready,
        )
    }

    /**
     * T369: a box's plan as "Download this area" plans it ([regionArea]: the box as a rectangle at its zooms), so `POST
     * /areas/plan?bbox=` reads the size and the cap's refusal; any other shape as it is.
     */
    private fun planArea(a: AreaOfInterest): AreaOfInterest {
        val s = a.shape as? io.github.jasondorjeshort.dystopo.areas.AreaShape.Box ?: return a
        return regionArea(io.github.jasondorjeshort.dystopo.packs.PackBounds(s.west, s.south, s.east, s.north), a.maxZoom, a.name).let { it.withZooms(a.minZoom, a.maxZoom, a.demMaxZoom) }
    }

    /** T377: the fixture's default ring, around Paradise on Mount Rainier (a public place), inside the Rainier pack. */
    /** T413: the record states the fixture writes (`state=`). */
    private val FIXTURE_STATES = listOf("done", "partial", "failed", "cancelled", "downloading")

    internal const val FIXTURE_RING = "46.781,-121.752;46.781,-121.718;46.797,-121.718;46.797,-121.752"

    /**
     * T377: `POST /areas/fixture/tiles` (see the object comment): a drawn area recorded as a finished tile area from the vector
     * tiles of the pack [q] names, copied into the online cache; nothing is fetched. T378: with `dem=1` its elevation tiles too.
     */
    private fun seedTileArea(app: DystopoApp, q: Map<String, String>): Map<String, Any?> {
        val t0 = System.currentTimeMillis()
        val packName = q["pack"] ?: throw IllegalArgumentException("pack=<name> (GET /areas/rows: pack:<name>)")
        val listed = io.github.jasondorjeshort.dystopo.app.packs.PackManager.get(app).find(packName) ?: throw NoSuchElementException("no pack '$packName' on the phone")
        val vector = listed.files.vector ?: throw IllegalArgumentException("pack '$packName' has no vector archive")
        val service = OnlineService.get(app)
        val fetcher = service.fetcher ?: throw IllegalStateException("no online source in use (an area's tiles are kept under its keys)")
        val ring = (AreaOfInterest.fromQuery(mapOf("ring" to (q["ring"] ?: FIXTURE_RING))).shape as io.github.jasondorjeshort.dystopo.areas.AreaShape.Polygon).rings.single()
        val detail = AreaDetail.byKey(q["detail"] ?: "medium") ?: throw IllegalArgumentException("detail must be ${DETAILS.joinToString(", ")}")
        val name = q["name"]?.trim()?.ifEmpty { null } ?: "Paradise tiles"
        val area = AreaOfInterest(io.github.jasondorjeshort.dystopo.areas.AreaShape.Polygon(listOf(ring)), AreaDetail.MIN_ZOOM, AreaDetail.MIN_ZOOM + 1).at(detail).withName(name)
        val skipOpen = q["skipOpen"] == "1"
        // T413: `fill=1`: the shape's vector tiles the pack lacks are kept as empty tiles, so the area holds its whole shape (a large one)
        val fill = q["fill"] == "1"
        val emptyTile = ByteArray(0) // a vector tile with no layer (the cache keeps tiles unzipped, as the pack reader gives them)
        val item = AreaDownload.localManifest(area, fetcher.server).items.filterIsInstance<io.github.jasondorjeshort.dystopo.areas.TilesItem>()
            .first { it.route == io.github.jasondorjeshort.dystopo.areas.AreaManifest.ROUTE_OSM }
        val prefix = olderOsmPrefix(q, fetcher) ?: Areas.keyPrefixes(item.route, fetcher.server, held = false).first() // T443c: `older=osm` keeps them at "0"
        val packs = runCatching { app.tiles.packs }.getOrNull()
        val held = HashMap<Int, io.github.jasondorjeshort.dystopo.areas.TileSet>()
        val copied = sortedMapOf<Int, Int>()
        val skipped = sortedMapOf<Int, Int>()
        val outside = sortedMapOf<Int, Int>()
        var bytes = 0L
        io.github.jasondorjeshort.dystopo.app.FileRangeSource(vector).use { src ->
            val reader = io.github.jasondorjeshort.dystopo.pmtiles.PmtilesReader.open(src, mapOf(io.github.jasondorjeshort.dystopo.pmtiles.Compression.GZIP to io.github.jasondorjeshort.dystopo.app.gunzip))
            for ((z, set) in item.tiles) set.forEachRow { y, x0, x1 ->
                for (x in x0..x1) {
                    val tile = reader.tile(z, x, y) ?: if (fill) emptyTile else null
                    if (tile == null || tile === emptyTile) outside[z] = (outside[z] ?: 0) + 1
                    if (tile == null) continue
                    held.getOrPut(z) { io.github.jasondorjeshort.dystopo.areas.TileSet(z) }.add(x, y)
                    // As the loop does: a tile an open map answers is not fetched (with the pack off, none is).
                    if (skipOpen && packs?.osmFor(z, x, y) != null) {
                        skipped[z] = (skipped[z] ?: 0) + 1
                        continue
                    }
                    service.cache.put(prefix + "/" + z + "/" + x + "/" + y + "." + item.ext, tile)
                    bytes += tile.size
                    copied[z] = (copied[z] ?: 0) + 1
                }
            }
        }
        val tiles = io.github.jasondorjeshort.dystopo.areas.TilesItem(item.route, item.ext, item.url, held.toSortedMap(), bytes)
        // T378: `dem=1` copies the pack's elevation tiles of the area's elevation rows too, under the keys a download writes, so
        // the area holds its terrain with the pack off and no network (the sky views' fixture); default off (T377, T386).
        val demCopied = sortedMapOf<Int, Int>()
        var demBytes = 0L
        val demItem = if (q["dem"] != "1") null else {
            val dem = listed.files.dem ?: throw IllegalArgumentException("pack '$packName' has no elevation archive")
            val want = AreaDownload.localManifest(area, fetcher.server).items.filterIsInstance<io.github.jasondorjeshort.dystopo.areas.TilesItem>()
                .firstOrNull { it.route == io.github.jasondorjeshort.dystopo.areas.AreaManifest.ROUTE_DEM } ?: throw IllegalStateException("the area's manifest has no elevation item")
            val demPrefix = Areas.keyPrefixes(want.route, fetcher.server, held = false).first()
            val demHeld = HashMap<Int, io.github.jasondorjeshort.dystopo.areas.TileSet>()
            io.github.jasondorjeshort.dystopo.app.FileRangeSource(dem).use { src ->
                val reader = io.github.jasondorjeshort.dystopo.pmtiles.PmtilesReader.open(src, mapOf(io.github.jasondorjeshort.dystopo.pmtiles.Compression.GZIP to io.github.jasondorjeshort.dystopo.app.gunzip))
                for ((z, set) in want.tiles) set.forEachRow { y, x0, x1 ->
                    for (x in x0..x1) {
                        val tile = reader.tile(z, x, y) ?: continue
                        demHeld.getOrPut(z) { io.github.jasondorjeshort.dystopo.areas.TileSet(z) }.add(x, y)
                        service.cache.put(demPrefix + "/" + z + "/" + x + "/" + y + "." + want.ext, tile)
                        demBytes += tile.size
                        demCopied[z] = (demCopied[z] ?: 0) + 1
                    }
                }
            }
            io.github.jasondorjeshort.dystopo.areas.TilesItem(want.route, want.ext, want.url, demHeld.toSortedMap(), demBytes)
        }
        bytes += demBytes
        // T407: `older=dem[,osm]`: recorded as an area from before T398's content version (and an older vector version), its
        // manifest with the whole elevation item an Update fetches.
        val older = q["older"].orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        require(older.all { it == "dem" || it == "osm" }) { "older must name dem and/or osm" }
        // T413: with `dem=1` too, an older elevation keeps the shape's estimated item, as a downloaded area's manifest does
        val wholeDem = if ("dem" in older) AreaDownload.localManifest(area, fetcher.server).items.filterIsInstance<io.github.jasondorjeshort.dystopo.areas.TilesItem>()
            .firstOrNull { it.route == io.github.jasondorjeshort.dystopo.areas.AreaManifest.ROUTE_DEM } else null
        val versions = fetcher.currentVersions().mapValues { (_, names) -> names.mapValues { (n, v) -> if (n == "dem" && "dem" in older) "" else if (n == "osm" && "osm" in older && v.isNotEmpty()) "0" else v } }
        Areas.saveManifest(io.github.jasondorjeshort.dystopo.areas.AreaManifest(
            area.id, name, area, io.github.jasondorjeshort.dystopo.areas.AreaManifest.STATUS_READY, listOfNotNull(wholeDem ?: demItem, tiles),
            source = "phone (debug fixture from the pack $packName)", generatedAt = java.time.Instant.now().toString(),
        ))
        val old = Areas.get(area.id)
        // T413: the record as an earlier run of the whole area left it: `state=`, `refused=cap` (the cap's sentence of the shape's
        // whole manifest, not resumed by itself, as v0.1.47's refused Update wrote it), `planned=whole` (the shape's estimate), and a
        // cursor at the saved manifest's last row for a state a resume reads it in.
        val state = q["state"] ?: "done"
        require(state in FIXTURE_STATES) { "state must be ${FIXTURE_STATES.joinToString(", ")}" }
        val whole = if (q["refused"] == "cap" || q["planned"] == "whole") AreaDownload.localManifest(area, fetcher.server) else null
        val capLine = if (q["refused"] == "cap") capRefusalLine(whole!!.vectorTileCount.toLong(), lessDetailHelps(area)) ?: throw IllegalArgumentException("refused=cap: the shape's ${whole.vectorTileCount} vector tiles are within the cap; draw a larger ring") else null
        val cursor = if (state == "done") null else Areas.manifest(area.id)?.walk()?.let { w -> w.lastOrNull()?.let { DownloadCursor(it, w.count(), savedAt = System.currentTimeMillis()) } }
        Areas.put(Areas.Record(
            id = area.id, name = name, area = area, createdAt = old?.createdAt ?: System.currentTimeMillis(), pinned = true, state = state,
            source = fetcher.server, bytes = bytes, estimateBytes = whole?.bytes ?: bytes, tiles = copied.values.sum() + demCopied.values.sum(), versions = versions, // T407: `older`
            downloadMs = System.currentTimeMillis() - t0,
            error = capLine, cursor = cursor, autoResume = capLine?.let { AutoResume(stopped = AutoResume.STOP_CAP) }, // T413
        ))
        val blocks = if (q["loose"] == "1") null else fixtureBlocks(area.id, prefix, held, demItem) // T572a: as a download leaves them
        val recorded = fixtureCellRecords(fetcher, prefix, item.ext, held, demItem) // T443c: the ledger's records of the tiles copied
        return linkedMapOf<String, Any?>("cellRecords" to recorded, "blocks" to blocks) + linkedMapOf(
            "id" to area.id, "name" to name, "pack" to packName, "detail" to detail.key, "zooms" to held.keys.sorted(), "skipOpen" to skipOpen,
            "copied" to copied.mapKeys { it.key.toString() }, "skippedOpenMap" to skipped.mapKeys { it.key.toString() },
            "outsidePack" to outside.mapKeys { it.key.toString() }, "demCopied" to demCopied.mapKeys { it.key.toString() }, "demBytes" to demBytes,
            "bytes" to bytes, "ms" to System.currentTimeMillis() - t0, "keyPrefix" to prefix, "network" to false, "area" to Areas.get(area.id)?.json(),
            "older" to Areas.get(area.id)?.let { Areas.older(it) }, "vectorTilesOfShape" to AreaDownload.localManifest(area, fetcher.server).vectorTileCount, // T407
            "elevationOnly" to Areas.get(area.id)?.let { AreaDownload.elevationOnly(it, wait = true) }, // T413: what an Update of it fetches
        )
    }

    /**
     * T434: `POST /areas/fixture/roads` (see the object comment): country's roads row recorded as downloaded from the z7 tiles the pack
     * [q] names holds inside it, copied into the online cache under the keys a download writes; nothing is fetched.
     */
    private fun seedRoadsRow(app: DystopoApp, q: Map<String, String>): Map<String, Any?> {
        val t0 = System.currentTimeMillis()
        val packName = q["pack"] ?: throw IllegalArgumentException("pack=<name> (GET /areas/rows: pack:<name>)")
        val listed = io.github.jasondorjeshort.dystopo.app.packs.PackManager.get(app).find(packName) ?: throw NoSuchElementException("no pack '$packName' on the phone")
        val vector = listed.files.vector ?: throw IllegalArgumentException("pack '$packName' has no vector archive")
        val fetcher = OnlineService.get(app).fetcher ?: throw IllegalStateException("no online source in use (a row's tiles are kept under its keys)")
        val country = io.github.jasondorjeshort.dystopo.boundaries.Countries.byCode(q["country"] ?: "USA") ?: throw NoSuchElementException("no country '${q["country"]}'")
        val area = io.github.jasondorjeshort.dystopo.routing.RoadsLayer.roadsArea(country) ?: throw IllegalArgumentException("no area holds ${country.name}")
        val item = AreaDownload.localManifest(area, fetcher.server).items.filterIsInstance<io.github.jasondorjeshort.dystopo.areas.TilesItem>().single()
        val prefix = Areas.keyPrefixes(item.route, fetcher.server, held = false).first()
        val held = HashMap<Int, io.github.jasondorjeshort.dystopo.areas.TileSet>()
        var copied = 0
        var bytes = 0L
        io.github.jasondorjeshort.dystopo.app.FileRangeSource(vector).use { src ->
            val reader = io.github.jasondorjeshort.dystopo.pmtiles.PmtilesReader.open(src, mapOf(io.github.jasondorjeshort.dystopo.pmtiles.Compression.GZIP to io.github.jasondorjeshort.dystopo.app.gunzip))
            for ((z, set) in item.tiles) set.forEachRow { y, x0, x1 ->
                for (x in x0..x1) {
                    val tile = reader.tile(z, x, y) ?: continue
                    held.getOrPut(z) { io.github.jasondorjeshort.dystopo.areas.TileSet(z) }.add(x, y)
                    OnlineService.get(app).cache.put("$prefix/$z/$x/$y.${item.ext}", tile)
                    bytes += tile.size
                    copied++
                }
            }
        }
        check(copied > 0) { "the pack '$packName' holds no z7 tile inside ${country.name}" }
        Areas.saveManifest(io.github.jasondorjeshort.dystopo.areas.AreaManifest(
            area.id, country.name, area, io.github.jasondorjeshort.dystopo.areas.AreaManifest.STATUS_READY,
            listOf(io.github.jasondorjeshort.dystopo.areas.TilesItem(item.route, item.ext, item.url, held.toSortedMap(), bytes)),
            source = "phone (debug fixture from the pack $packName)", generatedAt = java.time.Instant.now().toString(),
        ))
        Areas.put(Areas.Record(
            id = area.id, name = country.name, area = area, createdAt = System.currentTimeMillis(), pinned = true, state = "done",
            source = fetcher.server, bytes = bytes, estimateBytes = bytes, tiles = copied, versions = fetcher.currentVersions(), downloadMs = System.currentTimeMillis() - t0,
        ))
        val blocks = if (q["loose"] == "1") null else fixtureBlocks(area.id, prefix, held, null) // T572a
        io.github.jasondorjeshort.dystopo.app.routing.AreaRouting.Roads.changed(app) // as a download that saved z7 tiles does
        return linkedMapOf(
            "blocks" to blocks,
            "id" to area.id, "country" to country.code, "name" to country.name, "pack" to packName, "copied" to copied, "tilesOfRow" to item.count,
            "bytes" to bytes, "ms" to System.currentTimeMillis() - t0, "keyPrefix" to prefix, "network" to false, "area" to Areas.get(area.id)?.json(),
        )
    }

    /** T106: Retry on an area card: the same corridor downloaded again (a pack-backed area is a region pack: 409). */
    private fun retry(rec: Areas.Record): Map<String, Any?> {
        check(rec.pack == null) { "area ${rec.name} is the pack ${rec.pack}: download a region again from the pack list" }
        check(rec.opaque == null) { "area ${rec.name}: ${io.github.jasondorjeshort.dystopo.areas.NeedsNewerApp.USER_SENTENCE}" } // T140
        return AreaDownload.startOrQueue(rec)
    }

    private fun download(r: Request): Map<String, Any?> {
        val (tripId, area) = area(r)
        // T417: `parts=before` records it as a build before there were parts did (`state=` done by default), nothing fetched.
        when (r.query["parts"]) {
            "before" -> return recordBefore(area, r.query)
            "older" -> return AreaDownload.recordCapped( // T573b
                area, r.query["name"] ?: area.name ?: "Saved in parts",
                linkedMapOf("count" to (r.query["count"]?.toIntOrNull() ?: 3), "saved" to (r.query["saved"]?.toIntOrNull() ?: 1), "started" to (r.query["started"] == "1"), "updating" to (r.query["updating"] == "1")),
            )
            "capped" -> return AreaDownload.recordCapped(area, r.query["name"] ?: area.name ?: "Stopped at the cap") // T464: the sweep's frame
        }
        return AreaDownload.start(area, r.query["name"], tripId, contours = r.query["contours"] == "1")
    }

    /** T417: `POST /areas/download?parts=before`: [area] recorded as a build before there were parts did, its manifest saved, nothing fetched. T576: `made=1`: as this app makes a new one. */
    private fun recordBefore(area: AreaOfInterest, q: Map<String, String>): Map<String, Any?> {
        val fetcher = OnlineService.get(DystopoApp.instance).fetcher ?: throw IllegalStateException("no online source in use")
        check(Areas.get(area.id) == null) { "area ${area.id} is on the phone already" }
        val m = AreaDownload.localManifest(area, fetcher.server)
        val name = q["name"] ?: area.name ?: "Before parts"
        Areas.saveManifest(m)
        Areas.put(Areas.Record(id = area.id, name = name, area = area.withName(name), createdAt = System.currentTimeMillis(), state = q["state"] ?: "done", source = fetcher.server, estimateBytes = m.bytes, tiles = m.tileCount, madeInBlocks = q["made"] == "1"))
        return linkedMapOf("id" to area.id, "vectorTiles" to m.vectorTileCount, "record" to Areas.get(area.id)?.json())
    }

    /** The area a request names (JSON body, `trip=`, or query parameters) and the trip it is for. */
    private fun area(r: Request): Pair<String?, AreaOfInterest> {
        val q = r.query
        val body = r.bodyText.trim()
        return when {
            body.startsWith("{") -> {
                val doc = MiniJson.parseObject(body)
                @Suppress("UNCHECKED_CAST")
                null to AreaOfInterest.parse((doc["area"] as? Map<String, Any?>) ?: doc)
            }
            q["trip"] != null -> tripArea(q["trip"]!!, q)
            else -> null to AreaOfInterest.fromQuery(q)
        }
    }

    /**
     * The corridor of kept route [key] (id or prefix): its line, `bufferM` (T130: default the trip corridor setting,
     * [TripCorridors.widthM], 1 km unless changed; 500 m before), zooms 8 to 15, or (T91) 8 to 13 for a drive
     * ([corridorMaxZoom]); `minZoom`/`maxZoom` override. The shape is [TripCorridor.area], the same as the automatic corridor's.
     */
    fun tripArea(key: String, q: Map<String, String> = emptyMap()): Pair<String, AreaOfInterest> {
        val plans = Trips.store { it.routePlans() }
        val p = plans.firstOrNull { it.id == key } ?: plans.filter { key.length >= 4 && it.id.startsWith(key) }.singleOrNull()
            ?: throw NoSuchElementException("no kept route '$key' (GET /routes)")
        val buffer = q["bufferM"]?.let { it.toDoubleOrNull() ?: throw IllegalArgumentException("bufferM must be a number") } ?: TripCorridors.widthM()
        return p.id to TripCorridors.areaOf(p, buffer, q["minZoom"]?.toIntOrNull(), q["maxZoom"]?.toIntOrNull(), q["name"])
    }

    private fun trim(r: Request): Map<String, Any?> {
        val cache = OnlineService.get(DystopoApp.instance).cache
        val before = cache.json()
        val beforeAreas = Areas.all().associate { it.id to Areas.coverage(it)["share"] }
        val mb = if (r.query["restore"] == "1") AppSettings.onlineCacheMb else (r.query["mb"]?.toLongOrNull() ?: throw IllegalArgumentException("mb=<megabytes> or restore=1"))
        require(mb in 0..65_536) { "mb must be 0 to 65536" }
        cache.resize(mb * ContourCache.MB)
        return linkedMapOf(
            "capMb" to mb, "saved" to false, "before" to before, "after" to cache.json(),
            "evicted" to ((cache.json()["evictions"] as Long) - (before["evictions"] as Long)),
            "areas" to Areas.all().map { a -> linkedMapOf("id" to a.id, "name" to a.name, "pinned" to a.pinned, "coverageBefore" to beforeAreas[a.id], "coverage" to Areas.coverage(a)) },
        )
    }
}

/**
 * T91 (the T77 follow-up): the deepest zoom a trip's corridor fetches by default. A drive is seen from a car at
 * z13 at most (z8 to z15 was 134 MB for an 84 km drive), a walk or ride wants the trail detail of z15.
 */
internal fun corridorMaxZoom(type: String?): Int = TripCorridor.maxZoom(type) // T130: in shared

// T443b, T443c, T573a
/** `GET /areas/cells`, `POST /areas/fixture/cells` and `POST /areas/fixture/older` ([AreaRoutes]' comment); null for any other path. */
private fun standingRoutes(r: Request): Response? {
    fun id() = r.query["id"] ?: throw IllegalArgumentException("id=<area>")
    fun count(name: String) = r.query[name]?.toIntOrNull()?.takeIf { it in 1..100_000 } ?: throw IllegalArgumentException("$name=1..100000")
    return Response.json(when (r.method to r.path) {
        "GET" to "/areas/cells" -> linkedMapOf<String, Any?>("ledger" to OnlineService.get().cells.json()) + r.query["id"]?.let { standingJson(it, r.query["tile"]) }.orEmpty()
        "POST" to "/areas/fixture/cells" -> makeOlder(id(), count("fail"), heldBack = true)
        "POST" to "/areas/fixture/state" -> leaveAs(id(), r.query["as"] ?: throw IllegalArgumentException("as=full|network|closed|failing|budget|nosource|cap|raise|done")) // T576
        "POST" to "/areas/fixture/unused" -> orphan(id()) // T576
        "POST" to "/areas/fixture/large" -> r.query["more"]?.let { ManyBlocks.more(id(), it.toIntOrNull()?.takeIf { n -> n in 0..1_000 } ?: throw IllegalArgumentException("more=0..1000")) } /* T620 */ ?: ManyBlocks.make(count("blocks"), r.query["part"]?.toIntOrNull()?.coerceIn(0, 100) ?: 85, r.query["small"]?.toIntOrNull()?.coerceIn(0, 500) ?: 0) // T618
        "GET" to "/areas/opens" -> io.github.jasondorjeshort.dystopo.app.online.OnlineService.get(DystopoApp.instance).let { mapOf("listed" to (it.blocks.listed && it.cache.ready), "openings" to SheetTimes.json()) } // T618
        "POST" to "/areas/counts" -> { // T618
            r.query["holdMs"]?.toLongOrNull()?.let { AreaCounts.holdMs = it.coerceIn(0, 60_000) }
            if (r.query["forget"] == "1") AreaCounts.forget()
            mapOf("holdMs" to AreaCounts.holdMs)
        }
        "POST" to "/areas/fixture/older" -> makeOlder(id(), count("blocks"), heldBack = false)
        else -> return null
    })
}

// T576
/** [AreaRoutes]' comment. */
private fun leaveAs(id: String, how: String): Map<String, Any?> {
    check(io.github.jasondorjeshort.dystopo.app.BuildConfig.DEBUG) { "debug builds only" }
    val r = Areas.get(id) ?: throw NoSuchElementException("no area '$id'")
    check(r.pack == null && r.opaque == null) { "not an area of tiles" }
    val stop = AutoResume(failures = 3, stopped = AutoResume.STOP_FAILURES) // so that nothing goes on by itself under the picture
    fun part(error: String?, resume: AutoResume = stop) = r.copy(state = "partial", error = error, autoResume = resume, raise = null)
    val left = when (how) {
        "full" -> part(PHONE_FULL)
        "network" -> part(RESUME_STALLED)
        "closed" -> part(RESUME_INTERRUPTED)
        "failing" -> part(RESUME_STOPPED)
        "budget" -> part(areaBudgetError(1L shl 40, 1L shl 30, 0L, 1024L))
        "nosource" -> part(AreaDownload.NO_SOURCE)
        "cap" -> part(CAP_STOP_PREFIX + ".", AutoResume(stopped = AutoResume.STOP_CAP))
        "raise" -> r.copy(state = "done", error = null, autoResume = null, raise = Areas.Record.Raise(r.area.minZoom, r.area.maxZoom - 1, r.area.demMaxZoom, deferred = true))
        "done" -> r.copy(state = "done", error = null, autoResume = null, raise = null)
        else -> throw IllegalArgumentException("as=full|network|closed|failing|budget|nosource|cap|raise|done")
    }
    Areas.update(id) { left }
    return linkedMapOf("as" to how, "row" to OfflineMapList.rows(offlineMapInputs()).firstOrNull { it.recordId == id }?.json())
}

private fun orphan(id: String): Map<String, Any?> {
    check(io.github.jasondorjeshort.dystopo.app.BuildConfig.DEBUG) { "debug builds only" }
    if (Areas.get(id) == null) throw NoSuchElementException("no area '$id'")
    Areas.loopBook.remove(id)
    return linkedMapOf("left" to id, "unusedMaps" to Areas.unusedMaps()?.let { linkedMapOf("bytes" to it.bytes, "line" to it.line) })
}
// end T576

private fun standingJson(id: String, tile: String?): Map<String, Any?> {
    val rec = Areas.get(id) ?: throw NoSuchElementException("no area '$id'")
    val blocks = AreaLoop.blocksOf(id)
    val standing = AreaLoop.standing(rec)
    val current = OfflineMapList.placesOf(standing, null)
    return linkedMapOf(
        "id" to rec.id, "name" to rec.name, "state" to rec.state, "standing" to standing?.json(),
        "states" to BlockLayer.entries.associate { l -> l.route to blocks.filter { it.key.layer == l }.groupingBy { it.state.name.lowercase() }.eachCount().toSortedMap() },
        "heldBack" to blocks.filter { it.state != BlockState.MET && AreaLoop.isHeldBack(it.key) }.take(20).map { it.key.toString() },
        "current" to current?.let { it.json() + ("line" to OfflineMapList.refreshingLine(it, null)) },
        "lastFetchedAt" to Areas.lastDownloadAt(rec), "olderThanSource" to Areas.outdated(rec), "autoResume" to rec.autoResume?.json(),
        "schemas" to schemasJson(blocks), "servedAt" to tile?.let(::servedJson),
    )
}

/** T564: the map tiles of [blocks] that are held as the source gives them now, by schema. */
private fun schemasJson(blocks: List<BlockNeed>): Map<String, Any?>? {
    val service = OnlineService.get()
    val copy = service.fetcher?.sourceList?.firstOrNull()?.prefix(BlockLayer.MAP.route) ?: return null
    val byZoom = sortedMapOf<Int, java.util.TreeMap<MapSchema, Int>>()
    for (n in blocks) if (n.key.layer == BlockLayer.MAP) {
        val files = service.blocks.files(n.key).filter { it.copyName == copy }
        BlockTiles.forEach(n.key, n.depth) { z, x, y ->
            files.firstNotNullOfOrNull { service.blocks.info(it, z, x, y)?.takeIf { t -> t.bytes != null } }?.let { byZoom.getOrPut(z) { java.util.TreeMap() }.merge(it.schema, 1) { a, b -> a + b } }
        }
    }
    fun named(m: Map<MapSchema, Int>) = m.entries.associate { it.key.key to it.value }
    val all = java.util.TreeMap<MapSchema, Int>()
    for (m in byZoom.values) for ((s, n) in m) all.merge(s, n) { a, b -> a + b }
    return linkedMapOf("tiles" to named(all), "byZoom" to byZoom.entries.associate { "${it.key}" to named(it.value) })
}

/** Where [tile] is read from now, with no network. */
private fun servedJson(tile: String): Map<String, Any?> {
    val t = tile.split('/')
    val layer = BlockLayer.entries.firstOrNull { it.route == t[0] }
    require(layer != null && t.size == 4 && t.drop(1).all { it.toIntOrNull() != null }) { "tile=<osm|dem>/<z>/<x>/<y>" }
    return linkedMapOf<String, Any?>("tile" to tile) + (OnlineService.get().fetcher?.servedAt(layer.route, t.drop(1).joinToString("/") + "." + layer.ext) ?: mapOf("version" to null))
}

/**
 * The first [n] of area [id]'s blocks that are here as the source has them now, written again as version "0", from before the age at which any
 * copy is old: an Update cut short leaves an area so. [heldBack]: map blocks alone, and three runs failed to renew them.
 */
private fun makeOlder(id: String, n: Int, heldBack: Boolean): Map<String, Any?> {
    if (Areas.get(id) == null) throw NoSuchElementException("no area '$id'")
    val service = OnlineService.get()
    val source = service.fetcher?.sourceList?.firstOrNull() ?: throw IllegalStateException("no online source in use")
    val here = AreaLoop.blocksOf(id).asSequence().filter { !heldBack || it.key.layer == BlockLayer.MAP }
        .mapNotNull { b -> service.blocks.copies(b.key).firstOrNull { !it.inTrunkFile && it.copyName == source.prefix(b.key.layer.route) } }.take(n).toList()
    check(here.isNotEmpty()) { "the area has no block as the source has it now" }
    for (h in here) {
        val c = service.blocks.content(h) ?: throw IllegalStateException("the block ${h.id} cannot be read")
        val at = System.currentTimeMillis() - h.layer.maxAgeMs - 86_400_000L
        service.blocks.commit(BlockContent(h.key, BlockGather.metaOf(source.prefixAt(h.layer.route, "0")), at, c.tiles, c.rank.takeIf { h.layer != BlockLayer.MAP }), frees = listOf(h.id))
    }
    // As a record is until its Update has all: at the version before.
    val old = here.mapNotNullTo(HashSet()) { OnlineFetcher.VERSION_OF[it.layer.route] }.associateWith { "0" }
    Areas.update(id) { it.copy(versions = it.versions + (source.key to it.versions[source.key].orEmpty() + old)) }
    if (heldBack) AreaLoop.holdBack(here.map { it.key })
    return linkedMapOf<String, Any?>("blocks" to here.map { it.key.toString() }, "older" to "0") + standingJson(id, null)
}
// end T443b, T443c, T573a

/** T443j: `POST /areas/ledger/build` ([AreaRoutes]' comment); null for any other path. */
private fun ledgerRoutes(r: Request): Response? {
    if (r.method != "POST" || r.path != "/areas/ledger/build") return null
    fun ms(name: String): Long = r.query[name]?.let { it.toLongOrNull()?.takeIf { v -> v in 0..60_000 } ?: throw IllegalArgumentException("$name must be 0..60000") } ?: 0L
    val pace = io.github.jasondorjeshort.dystopo.app.online.CellLedger.Pace(ms("scanMs"), ms("writeMs"))
    val app = DystopoApp.instance
    io.github.jasondorjeshort.dystopo.app.online.CellLedger.Pace.write(java.io.File(app.filesDir, io.github.jasondorjeshort.dystopo.app.online.CellLedger.PACE_FILE), pace)
    val forgot = r.query["forget"] == "1" && OnlineService.get().cells.headFile.delete()
    return Response.json(linkedMapOf("pace" to mapOf("scanMs" to pace.scanMs, "writeMs" to pace.writeMs), "forgot" to forgot))
}
// end T443j

// T444c
/** T444c: `GET /wants`, `POST /wants/fixture/unreadable` ([AreaRoutes]' comment); null for any other path. */
private fun wantRoutes(r: Request): Response? = when (r.method to r.path) {
    "GET" to "/wants" -> {
        runCatching { io.github.jasondorjeshort.dystopo.app.packs.PackManager.get().list() } // the pack files read anew: the reconcile
        Response.json(Areas.wantsJson())
    }
    "POST" to "/wants/fixture/unreadable" -> Response.json(unreadableFixture(r.query))
    else -> if (r.path == "/wants" || r.path.startsWith("/wants/")) Response.json(mapOf("error" to "no route ${r.method} ${r.path}"), 404) else null
}

private fun unreadableFixture(q: Map<String, String>): Map<String, Any?> {
    if (q["lose"] == "1") return Areas.breakStoreFixture()
    val b = (q["bbox"] ?: "-121.76,46.77,-121.70,46.81").split(',').map { it.trim().toDoubleOrNull() ?: throw IllegalArgumentException("bbox=w,s,e,n") }
    require(b.size == 4 && b[0] < b[2] && b[1] < b[3]) { "bbox=w,s,e,n" }
    val maxZoom = q["maxZoom"]?.toIntOrNull()?.takeIf { it in 8..15 } ?: 12
    val rec = Areas.adoptStubFixture(q["name"]?.takeIf { it.isNotBlank() } ?: "Paradise, Mount Rainier", io.github.jasondorjeshort.dystopo.packs.PackBounds(b[0], b[1], b[2], b[3]), maxZoom)
    return linkedMapOf("id" to rec.id, "row" to OfflineMapList.AREA + rec.id, "name" to rec.name, "detailsLost" to Areas.detailsLost(rec), "line" to Areas.DETAILS_LOST, "record" to rec.json())
}
// end T444c

// T443c
/** T443c: `older=osm` on T377's fixture: its vector tiles kept under the vector version "0" (the record's), so an Update refetches them. */
private fun olderOsmPrefix(q: Map<String, String>, fetcher: io.github.jasondorjeshort.dystopo.app.online.OnlineFetcher): String? {
    if ("osm" !in q["older"].orEmpty().split(',').map { it.trim() }) return null
    val s = fetcher.sourceList.firstOrNull { it.key == fetcher.serverKey } ?: return null
    if (s.versions["osm"].isNullOrEmpty()) return null // the record keeps a source with no vector version as it is
    return s.prefixAt(io.github.jasondorjeshort.dystopo.areas.AreaManifest.ROUTE_OSM, "0")
}

/**
 * T572a: the loose tiles a fixture copied for area [id] written as a download leaves them, in blocks and kept aside: how many blocks ended
 * how. With `loose=1` a fixture leaves them loose, as an area from before T572a has them.
 */
private fun fixtureBlocks(id: String, osmPrefix: String, held: Map<Int, io.github.jasondorjeshort.dystopo.areas.TileSet>, demItem: io.github.jasondorjeshort.dystopo.areas.TilesItem?): Map<String, Any?> {
    val service = OnlineService.get()
    val fetcher = service.fetcher ?: throw IllegalStateException("no online source in use")
    val gather = io.github.jasondorjeshort.dystopo.app.blocks.BlockGather(
        service.blocks, service.heldReader, { Areas.wantedBlocks.now().let { io.github.jasondorjeshort.dystopo.app.blocks.BlockGather.Wanted(it.commits, it.generation) } },
        copyOf = { layer -> if (layer == io.github.jasondorjeshort.dystopo.areas.BlockLayer.MAP) osmPrefix else Areas.keyPrefixes(layer.route, fetcher.server, held = false).first() },
        fetch = { _, _ -> }, dropLoose = { keys -> keys.forEach { service.cache.remove(it) } },
    )
    val ends = sortedMapOf<String, Int>()
    for ((route, tiles) in listOf(io.github.jasondorjeshort.dystopo.areas.AreaManifest.ROUTE_OSM to held, io.github.jasondorjeshort.dystopo.areas.AreaManifest.ROUTE_DEM to demItem?.tiles.orEmpty())) {
        for (want in io.github.jasondorjeshort.dystopo.areas.CellBlocks.of(io.github.jasondorjeshort.dystopo.areas.Cells.of(fetcher.serverKey, route, tiles))) {
            ends.merge(gather.gather(want).state.name.lowercase(), 1) { a, b -> a + b }
        }
    }
    Areas.markBlocks(id, looseLeft = false)
    return ends + mapOf("blocksOnly" to (Areas.get(id)?.blocksOnly == true))
}

/**
 * T443c: T377's fixture writes the ledger's records of the tiles it copied, as the ledger's first build would (T443j: each cell at its
 * key's version, made whole an hour ago): the vector tiles under [osmPrefix] ([held]), the elevation tiles of [demItem] when copied.
 * The cell count, or null while the ledger is not ready.
 */
private fun fixtureCellRecords(
    fetcher: io.github.jasondorjeshort.dystopo.app.online.OnlineFetcher, osmPrefix: String, ext: String,
    held: Map<Int, io.github.jasondorjeshort.dystopo.areas.TileSet>, demItem: io.github.jasondorjeshort.dystopo.areas.TilesItem?,
): Int? {
    val ledger = OnlineService.get().cells
    if (!ledger.ready) return null
    val at = System.currentTimeMillis() - 3_600_000L
    val source = fetcher.serverKey
    var n = 0
    fun add(route: String, version: String, tiles: Map<Int, io.github.jasondorjeshort.dystopo.areas.TileSet>) =
        io.github.jasondorjeshort.dystopo.areas.Cells.of(source, route, tiles).forEach { c -> ledger.append(io.github.jasondorjeshort.dystopo.areas.CellRecord(c.key, version, at)); n++ }
    add(io.github.jasondorjeshort.dystopo.areas.AreaManifest.ROUTE_OSM, osmPrefix.substringAfterLast('/').substringAfter('@', ""), held)
    demItem?.let { d -> add(d.route, fetcher.sourceList.firstOrNull { it.key == source }?.versions?.get("dem") ?: "", d.tiles) }
    ledger.flush()
    return n
}
// end T443c

// T443d
/** T443d: `GET /areas/refresh`, `POST /areas/refresh` ([AreaRoutes]' comment); null for any other path. */
private fun refreshRoutes(r: Request): Response? = when (r.method to r.path) {
    "GET" to "/areas/refresh" -> Response.json(AutoRefresh.json())
    "POST" to "/areas/refresh" -> {
        r.query["clockMs"]?.let { v ->
            val ms = v.toLongOrNull() ?: throw IllegalArgumentException("clockMs=<epoch ms>, 0 for the system's clock")
            RefreshCount.clockOffsetMs = if (ms == 0L) 0L else ms - System.currentTimeMillis()
        }
        r.query["limitBytes"]?.let { v ->
            val n = v.toLongOrNull()?.takeIf { it >= 0 } ?: throw IllegalArgumentException("limitBytes=<bytes>, 0 for the setting's limit")
            RefreshCount.limitOverride = n.takeIf { it > 0 }
        }
        val check = when {
            r.query["now"] != "1" -> null
            r.query["start"] == "0" -> AutoRefresh.planOnly(asServer = r.query["asServer"] == "1")
            else -> ResumeCheck.runNow(ResumeCheck.TRIGGER_DEBUG)
        }
        Response.json(linkedMapOf("check" to check) + AutoRefresh.json())
    }
    else -> null
}
// end T443d

// T473
/** T473: `POST /areas/fixture/graph-stale` ([AreaRoutes]' comment), debug builds; null for any other path. */
private fun graphStaleRoutes(app: DystopoApp, r: Request): Response? {
    if (r.method != "POST" || r.path != "/areas/fixture/graph-stale") return null
    if (!io.github.jasondorjeshort.dystopo.app.BuildConfig.DEBUG) return Response.json(mapOf("error" to "debug builds only"), 403)
    val routing = io.github.jasondorjeshort.dystopo.app.routing.AreaRouting
    r.query["holdMs"]?.let { v -> routing.holdMs = v.toLongOrNull()?.coerceIn(0, 60_000) ?: throw IllegalArgumentException("holdMs=0..60000 (a hold before each partition)") }
    val rec = r.query["id"]?.let { id -> Areas.get(id) ?: throw NoSuchElementException("no area '$id'") }
    if (rec == null && r.query["holdMs"] == null) throw IllegalArgumentException("id=<area> (GET /areas) and/or holdMs=<ms>")
    val deleted = rec?.let { routing.dropGraph(app, it.id) }
    val ask = if (r.query["ask"] == "1") DownloadWorker.askBuild("graph-stale fixture") else null
    return Response.json(linkedMapOf("id" to rec?.id, "deleted" to deleted, "holdMs" to routing.holdMs, "owed" to io.github.jasondorjeshort.dystopo.app.routing.GraphBuilds.owed(app).map { it.id }, "ask" to ask))
}
// end T473

// T578a
/** `POST /areas/fixture/old-graph?id=<area>|pack=<map>` ([AreaRoutes]' comment), debug builds; null for any other path. */
private fun oldGraphRoute(app: DystopoApp, r: Request): Response? {
    if (r.method != "POST" || r.path != "/areas/fixture/old-graph") return null
    if (!io.github.jasondorjeshort.dystopo.app.BuildConfig.DEBUG) return Response.json(mapOf("error" to "debug builds only"), 403)
    val routing = io.github.jasondorjeshort.dystopo.app.routing.AreaRouting
    val bytes = r.query["id"]?.let { id -> routing.oldGraph(app, Areas.get(id) ?: throw NoSuchElementException("no area '$id'")) }
        ?: r.query["pack"]?.let { p -> io.github.jasondorjeshort.dystopo.app.routing.RoutePlanner.oldGraph(app, p) ?: throw NoSuchElementException("no map in use '$p'") }
        ?: throw IllegalArgumentException("id=<area> or pack=<map>")
    return Response.json(linkedMapOf("bytes" to bytes, "owed" to io.github.jasondorjeshort.dystopo.app.routing.GraphBuilds.owed(app).map { it.id }))
}
// end T578a

// T508
/** T508: `GET /areas/download`'s runner fields: `runner` (`job`, `worker` or null), `jobId`, `jobPending`, and `job` ([DownloadJobService.json]). */
private fun jobJson(app: DystopoApp): Map<String, Any?> {
    val job = DownloadJobService.json(app)
    return linkedMapOf("runner" to DownloadJobService.runner(), "jobId" to DownloadJobService.JOB_ID, "jobPending" to (job["pending"] != null), "job" to job)
}

/**
 * T508: `GET /areas/download/job` ([DownloadJobService.json]); `POST /areas/download/job`: `fail=1|0` makes every schedule answer
 * `RESULT_FAILURE` (the fallback to the chain) or not; `probe=N` schedules a job that only holds its notification N seconds (the
 * platform's behaviour after a kill; on screen only); `cancel=1` cancels the job with the system. Debug builds; null for any other path.
 */
private fun jobRoutes(app: DystopoApp, r: Request): Response? {
    if (r.path != "/areas/download/job") return null
    if (r.method == "GET") return Response.json(DownloadJobService.json(app))
    if (r.method != "POST") return null
    if (!io.github.jasondorjeshort.dystopo.app.BuildConfig.DEBUG) return Response.json(mapOf("error" to "debug builds only"), 403)
    r.query["fail"]?.let { DownloadJobService.forceFailure = it == "1" }
    val probe = r.query["probe"]?.let { v -> v.toLongOrNull()?.takeIf { it in 1..86_400 } ?: throw IllegalArgumentException("probe=<seconds, 1..86400>") }
    val scheduled = probe?.let { s -> DownloadJobService.schedule(app, null, 0L, s).let { if (scheduled(it)) "success" else "failure" } }
    if (r.query["cancel"] == "1" && android.os.Build.VERSION.SDK_INT >= 34) app.getSystemService(android.app.job.JobScheduler::class.java).cancel(DownloadJobService.JOB_ID)
    return Response.json(linkedMapOf("probe" to scheduled) + DownloadJobService.json(app))
}
// end T508

// T578b
/** `POST /areas/fixture/pieces` ([AreaRoutes]' comment), debug builds; null for any other path. */
private fun piecesRoute(app: DystopoApp, r: Request): Response? {
    if (r.method != "POST" || r.path != "/areas/fixture/pieces") return null
    if (!io.github.jasondorjeshort.dystopo.app.BuildConfig.DEBUG) return Response.json(mapOf("error" to "debug builds only"), 403)
    val pieces = io.github.jasondorjeshort.dystopo.app.routing.RoutePieces
    if (r.query["do"] == "cancel") return Response.json(mapOf("cancelled" to io.github.jasondorjeshort.dystopo.app.routing.RouteAsk.cancel()))
    val act = r.query["do"]?.takeIf { it in pieces.FIXTURES } ?: throw IllegalArgumentException("do=${pieces.FIXTURES.joinToString("|")}|cancel")
    val blocks = r.query["blocks"]?.split(',')?.map { b ->
        b.split('/').mapNotNull { it.toIntOrNull() }.takeIf { it.size == 2 }?.let { (x, y) -> io.github.jasondorjeshort.dystopo.app.routing.Square(x, y) } ?: throw IllegalArgumentException("blocks=<x>/<y>,... at z11")
    } ?: r.query["id"]?.let { id -> io.github.jasondorjeshort.dystopo.app.routing.AreaRouting.blocksOf((Areas.get(id) ?: throw NoSuchElementException("no area '$id'")).id).toList() } ?: throw IllegalArgumentException("id=<area> or blocks=<x>/<y>,...")
    return Response.json(linkedMapOf("do" to act, "blocks" to blocks.filter { pieces.fixture(app, it, act) }.map { "${it.x}/${it.y}" }))
}
// end T578b

// T575
/** `POST /areas/{id}/edit` ([AreaRoutes]' comment). */
private fun editRoute(app: DystopoApp, r: Request, id: String): Response {
    val q = r.query
    if (q["save"] == "1") {
        val rec = Areas.get(id) ?: throw NoSuchElementException(EDIT_GONE)
        Areas.editRefusal(rec)?.let { throw IllegalStateException(it) }
        val stored = rec.stored
        val was = EditForm.of(stored.shape)!!
        val now = q["ring"]?.let { s -> EditForm.of(AreaOfInterest.fromQuery(mapOf("ring" to s)).shape) } ?: was
        val detail = q["detail"]?.let { AreaDetail.byKey(it) ?: throw IllegalArgumentException("detail must be ${PICKER_DETAILS.joinToString(", ")}") }
        return Response.json(Areas.reshape(id, editedArea(stored, was, now, detail), q["name"].orEmpty(), q["chunkDelayMs"]?.toLongOrNull()?.coerceIn(0, 10_000) ?: 0))
    }
    AreaPicker.startEdit(id)
    return Response.json(AreaRoutes.pickerState(app, q))
}

/** `POST /areas/draw/point` ([AreaRoutes]' comment); null for any other path. */
private fun pointRoute(app: DystopoApp, r: Request): Response? {
    if (r.method != "POST" || r.path != "/areas/draw/point") return null
    val go = r.query["go"]
    val side = PointStep.entries.firstOrNull { it.key == go }
    require(side != null || go == "next" || go == "previous") { "go must be next, previous, north, south, east or west" }
    check(app.map.onMain { AreaDraw.active && AreaDraw.ring.isNotEmpty() }) { "not drawing (POST /areas/draw first)" }
    check(side == null || app.map.onMain { AreaDraw.chosen != null }) { "no point is chosen (go=next)" }
    app.map.onMain { if (side == null) AreaDraw.choose(if (go == "next") 1 else -1) else AreaDraw.step(side, io.github.jasondorjeshort.dystopo.app.AppSettings.units) }
    return Response.json(AreaRoutes.pickerState(app, r.query))
}
// end T575
