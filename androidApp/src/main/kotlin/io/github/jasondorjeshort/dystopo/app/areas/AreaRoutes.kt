package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.app.AppSettings
import io.github.jasondorjeshort.dystopo.app.ContourCache
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.Request
import io.github.jasondorjeshort.dystopo.app.Response
import io.github.jasondorjeshort.dystopo.app.online.OnlineService
import io.github.jasondorjeshort.dystopo.app.trips.Trips
import io.github.jasondorjeshort.dystopo.areas.AreaDetail
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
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
 *   known), `heldBack`, and of its `tiles` `tilesHeld` and `tilesDone` (what an update does not have to fetch). Null: the record alone says it.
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
 *   T234: or a row id of `GET /areas/rows` (`pack:<name>`, `area:<id>`).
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
 * - T136: the width syncs (`app.tripCorridorM`); raising `pinnedCacheMb` retries a refused corridor; a trip edited during its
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
 *     `bytes`, `tiles`, `less`, `medium` and `full` (each `bytes`, `tiles`, `id`, `estimated`: the full detail is estimated
 *     from z14's cover when its floor is past the budget), `downloaded` (the row's mark) and `downloadedId`; with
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
 *     of the four: `label`, `tiles`, `bytes`), `hint`, `timeLine`, `heldLine`, `nothingNew`, `refusal`, `parts`, `partsLine`, `button`,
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
 * - T152 (ADR 0041 §3's T152 note): no heap refusal. Every plan (`POST /areas/plan`, the picker's `full` and `less`) carries
 *   its estimate (`bytes`, `estimated`, `sizeLine` "About ..."), `rows` (what the download walks), `refused` (the budget's
 *   refusal only), `pastHeapLimit` and `heapTiles` (past the tile cache index's comfortable size: said, and Download proceeds)
 *   and `manifestMs`; `GET /areas/draw` adds `refused`, `pastHeapLimit` and `heapTiles` for the plan shown.
 *   `GET /areas/download` `rows`: `planned`, `done` (whole), `wholePrefix` (the rows before this index of the walk
 *   are whole) and `lastWhole` (`z`, `route`, `y`, `x0`, `x1`), `order` (zoom, route, y, x0); T572a: the walk goes by block, and
 *   `cells.blocks` says how many ended how (`committed`, `staged`, `held`, `dropped`, `stopped`, `full`, `failed`), `fromPhones`, `looseLeft`. In direct mode a
 *   download is exempt from the session cap (`GET /online` `direct.sessionCapExempt`).
 * - T151, interrupted downloads ([ResumeCheck]): a record carries `cursor` (`z`, `route`, `y`, `x0`, `x1` of the last row of
 *   the whole prefix, `wholeRows`, `failed` rows per route and zoom with `failedTiles`, `savedAt`) while unfinished,
 *   `cancelled` once the user cancelled it, and `autoResume` (`failures`, `attempts`, `nextAt`, `stopped`: `failures` or
 *   `refused` with `budgetMb`, `runFrom`, `trigger`). `GET /areas/resume`: the last check (`triggers`, `checkMs`, `records`,
 *   `unfinished` with each one's `why`: running, ending, cancelled, stopped, refused, backoff, ready; `started`, `waitingFor`,
 *   `note`, `nextAt`), `runs`, `triggersSeen`, `queued`, `timerAt`, `repairedAtStart` (records found left downloading),
 *   `unfinishedNow` (the same read now, nothing started) with `nowMs`, `backoffMs`, `maxFailures`. `POST /areas/resume[?trigger=]`
 *   runs a check now (trigger `debug` by default, which skips a backoff's wait like app start; `backoff` does not).
 *   `GET /areas/download` `resume`: `trigger`, `from` (the cursor it resumed from), `skippedTiles`, `failedAgain`, `stalled`,
 *   `stalledByNetwork`, `cursorSaves`, `cursor`. `DELETE /areas/{id}` answers `ms`; each area's `coverage` adds `rows` and `ms`
 *   (counted row by row).
 * - T573a: `GET /areas/download` `loop`: the one loop that fetches, renews and deletes ([AreaLoop]): the area `at` work, `busy`, `stopped` by the system, what it
 *   `waitsFor` (build, network, count, versions), `opensAt` (the back-off), its `runs`, `trouble` and the `taps` stored.
 * - T572a: the fixtures of T377 and T434 write their tiles as a download does, in blocks (`blocks`: how many ended how); `loose=1`
 *   leaves them loose, as an area from before T572a has them.
 * - T377, the fixture for "an area kept as tiles" (wave 49; T378 and T386 reuse it): `POST /areas/fixture/tiles?pack=<name>`
 *   records a drawn area as a finished tile area from tiles already on the phone, with no request to the network: the area
 *   (a polygon `ring=lat,lon;...`, by default a ring around Paradise on Mount Rainier; `detail=full|medium|less`, medium by
 *   default; `name=`, "Paradise tiles" by default) gets the vector tiles of its download's rows that the pack <name>'s vector
 *   archive holds, copied into the online cache under the keys an area download writes (`Areas.keyPrefixes`, the current
 *   version), a manifest of those rows (the vector item only: tiles the pack lacks are left out, the elevation is not
 *   seeded) and a record `done`, pinned, from the online source in use (409 without one). `skipOpen=1` copies as a download
 *   does next to an open map (`AreaDownload.fetchTile`): a tile an open map answers is left out of the cache but stays in the
 *   manifest, so the area holds fewer tiles than its shape (with the pack on, none). Answers `id`, `name`, `zooms`,
 *   `copied`, `skippedOpenMap` and `outsidePack` per zoom, `bytes`, `ms`, `keyPrefix`, `network` false and the record.
 *   `DELETE /areas/{id}` removes it with its tiles. The pack is read even while it is off (`POST /areas/rows/off`).
 *   T378: `dem=1` (default off) also copies the pack's elevation tiles of the area's elevation rows (its download's `dem` item,
 *   to the detail's elevation zoom) under the keys a download writes, and the manifest gets that item: the area then holds its
 *   terrain with the pack off and no network (the sky views' step); answers add `demCopied` per zoom and `demBytes`.
 * - T386, a saved area's detail changed with its shape kept (`DetailChange` in `shared`): `GET /areas/{id}/detail` gives
 *   `detail` (the recorded zooms' `full`, `medium`, `less`), `held` and `label` (what it holds whole: below `detail` while a raise
 *   waits or runs), `zooms`, `demMaxZoom`, `bytes`, `raise` (`minZoom`, `maxZoom`, `demMaxZoom` held, `deferred` after Later, the
 *   target's `label`, the added `tiles`, `vectorTiles`, `bytes`), `offered`, `refusal` (why no Detail: a trip's corridor "Its detail
 *   follows the trip.", a download running, not finished), `lowering` (`to`, `done`, `total`, `ms` while tiles are freed),
 *   `sheetOpen`, `choice`, and `options`: the sheet's three choices (`detail`, `label`, `now`, `pending`, `line`, `note`, `confirm`,
 *   `bytes`, `delta`, `freedBytes`, `counted`, `added` {`bytes`, `tiles`, `vectorTiles`}, `refusal`, `overCap`, `change` {`from`,
 *   `to`, `added` and `dropped` zooms per route, `fromId`, `toId`}, `id`). `POST /areas/{id}/detail?level=less|medium|full[&start=0]
 *   [&chunkDelayMs=]` makes the change as the sheet's confirm does and answers when it is made: a lower re-keys the record (the new
 *   `id`, `fromId`), frees the dropped zooms' tiles no other area or pin holds (`freedBytes`, `tilesDeleted`, `bytesBefore`,
 *   `bytes` counted again, `waitedForIndex`) and fetches nothing; a raise re-keys it with its `raise` and saves the added tiles'
 *   manifest (`raise`: `tiles`, `vectorTiles`, `bytes`, `perRoute` zooms, `deferred`), then starts their download (`download`), or
 *   with `start=0` ("Later") leaves it waiting, not started by the launch's resume check (`GET /areas/resume` `why` `deferred`).
 *   Over the public source's cap (direct mode, the added vector tiles alone) or the budget it answers 409 with the sentence and
 *   changes nothing. `POST /areas/rows/action?action=Start` starts a raise that waits; `action=Detail` opens the sheet.
 *   `POST /areas/ui?sheet=<id>` opens the row and its sheet (`sheet=0` closes it), `choose=less|medium|full` shows a choice's
 *   confirm. `GET /areas` adds `lowerings`; each record carries `raise` while one waits or runs.
 * - T407, a large area's Update: a start queued behind another download (T406) and refused at its turn says why on its row
 *   (the record's `error`) while the next queued one runs. `GET /areas/download` adds the job's `elevationOnly` (an Update of an
 *   area older in its elevation alone: its DEM tiles alone, no vector tile, so the public source's cap counts none). The fixture takes `older=dem` (or `older=dem,osm`): the record holds the elevation as an area from before T398's
 *   content version did (`dem` ""), and with `osm` an older vector version too, so `olderThanSource` names them; its manifest then
 *   carries the area's whole elevation item (not copied: an Update fetches it).
 * - T413, an area left by an earlier run of the whole area: the fixture takes `state=done|partial|failed|cancelled|downloading`
 *   (done by default; a cursor at the saved manifest's last row for the others), `refused=cap` (the record's `error` the cap's
 *   sentence of the shape's whole manifest and its resumes stopped, as v0.1.47 left a large area whose Update the cap refused; 400
 *   for a shape within the cap) and `planned=whole` (its planned bytes the shape's estimate); answers `elevationOnly` (an Update
 *   fetches its elevation alone). `fill=1` keeps the shape's vector tiles the pack lacks as empty tiles (counted in `outsidePack`), so
 *   a large area holds its whole shape as a downloaded one does. With `older=dem` and `dem=1` the elevation tiles are copied and the
 *   manifest keeps the shape's estimated elevation item, so an Update's budget check counts the net change against real bytes. `GET /areas/rows`' row of such an area, older in `dem` alone with its vector tiles held, reads
 *   "Update available" (or "Update queued" while it waits) without the earlier run's reason, and its Update or Retry runs elevation only.
 * - T417 (ADR 0074), an area in parts in direct mode: `POST /areas/plan` `cap.parts` (how many parts the plan downloads in, 1 within the
 *   cap or with a server set) and `cap.partsLine` (the Download card's sentence); `GET /areas/picker` `parts`, `partsLine` and `button`
 *   ("Save in n parts"). `POST /areas/download?...&parts=save` saves an area over the cap in parts with none downloaded (the card's
 *   button; 409 within the cap or with a server set); `parts=before` records it as a build before T417 did (no `parts`, `state=`
 *   done by default, nothing fetched), for the migration. Each record carries `parts` (`count`, `saved`, `started`, `updating`,
 *   `passVersions`) while it is in parts; `GET /areas/{id}` adds `partsDetail` (the record's figures, `states` per part: `saved`,
 *   the record's state for the part started, `waiting`; and the cut: `zoom`, `range`, per part `vectorTiles`, `vectorBytes`,
 *   `rectangles`), null for an area in one part. `GET /areas/download` `part` (`part`, `of`, `vectorTiles`, `maxTiles`) while a part
 *   runs; `GET /areas/rows`' row reads "Part k of n saved" ("Part k of n updated" during an Update) with the action "Download part
 *   k+1" ("Update part k+1"), run by `POST /areas/rows/action`; `GET /areas/resume` `why` `tap` for a record whose next part waits.
 * - T434 (ADR 0073, the roads rows; [RoadsRows]): `GET /areas/roads` gives `rows` (each roads row on the phone: `country`, `name`,
 *   `id`, `state`, `bytes`, `tiles`, `parts`, `error`), `offers` (each country an area touches with no row: `country`, `name`, `tiles`,
 *   `bytes`), `holders` (the areas the offers come from, with the countries each touches) and `lastAreaStart` (the last new area's
 *   tap: `area`, `countries`, `held`, `started`). `POST /areas/roads/get?country=<code>` is the offer's Get (as `POST
 *   /areas/rows/action?id=app:roads:<code>&action=Get (about …)`): the row recorded and started, or queued behind a download. `GET
 *   /areas/rows` lists a roads row in the `app` section titled "Roads for long routes, <country>" and an offer as `app:roads:<code>`
 *   with the one action "Get (about N MB)". The fixture `POST /areas/fixture/roads?pack=<name>[&country=USA]` records country's row
 *   as downloaded from the pack's own z7 tiles inside it (copied into the cache under the keys a download writes; nothing fetched;
 *   409 with no online source), and B is made again as after a download: answers `id`, `country`, `copied`, `tilesOfRow`, `bytes`,
 *   `ms` and the record; `DELETE /areas/{id}` removes it.
 * - T464 (ADR 0074's amendment): `GET /areas/download` `cap` adds `carriedBytes` (the count an earlier run of the same tap kept with
 *   the cursor, 0 for a tap), `largestTile`, `savedBytes` (the count last written ahead of the bytes) and `trigger`; a record's
 *   `cursor` carries `vectorBytes` and `largestTile`. The fixture `POST /areas/download?...&parts=capped` records an area as its
 *   first download left it at the 50 MB (in parts: "Part 1 of n stopped at 50 MB", "Continue part 1"; else "Part saved",
 *   "Continue"), nothing fetched.
 * - T443b (ADR 0060, the cell ledger and the walk by cell): `GET /areas/cells?id=<area>` gives `ledger` (`state` loading, ready,
 *   building or failed, `why`, the file's and the live records' bytes, `cells`, `records`, `heapBytes`, `head` {`follows`, `pending`}
 *   (the rule in `docs/reference/android-online.md`), `appends`, `flushes`, `syncs`, `compactions`, `removedByIndex`, `load`, `rebuild`
 *   and `buildMs`, T443j's below), the area's `cells` now (T443g's summary: `cells`, `present`, `absent`, `stale`, `heldBack`, `tiles`,
 *   `tilesPresent`, `tilesMissing`, `complete`), `heldBack` (up to 20 cells with their failures), `lastRun` (the walk by cell now or
 *   last: `cells`, `wholeCells`, `atStart`, `atEnd`, `completed`, `failed`, `heldBackNow`, `retried`, `lastDone`, `cursorCompared`,
 *   `disagreements`), `fetched` (`fetchedBytes`, `fetchedTiles`, `refetchedBytes`, `refetchedTiles`: tiles this download fetched from
 *   the network twice, across its runs), `refetchedBytes`, `areaBytes` (the record's), `refetchedShare` and (T564) `schemas` (the
 *   area's map tiles from the source in use by schema: `tiles` and `byZoom`, each `outdoors`, `mixed`, `public`, `unknown`; `servedAt`
 *   has the one tile's `schema`). Without `id`, the ledger alone.
 *   `POST /areas/fixture/cells?id=<area>&fail=<n>` (debug builds) holds back n cells of the area's deepest map zoom: each gets a
 *   record of three failed runs never made whole, so the walk passes it by and `heldBack` names it; answers the cells and the summary
 *   (409 while the ledger is not ready). `GET /areas/resume` adds `disagreements` (each area's last run by cell: the cells its cursor
 *   counted whole that the ledger never had whole; empty when they agree) and `chain.refusals` (each record whose download Android
 *   refused the foreground: `id`, `name`, `state`, `refusedAt`; it finishes once the app is opened); a record's `autoResume` carries
 *   `foregroundRefusedAt` while set. `GET /areas/download` adds `cells` (the run's walk by cell) and `fetchedLog`.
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
 * - T443c (ADR 0060, S1, staleness per cell): `GET /areas/cells?id=<area>[&tile=<route>/<z>/<x>/<y>]` adds `stale` (cells the ledger
 *   has whole at another version), `current` (the want's "N of M places current" from its summary alone: `current`, `cells`, `all`,
 *   `line`), `summary` (the want's `cellVersions`), `lastFetchedAt` (its real last download, else the record's estimate),
 *   `olderThanSource` and `servedAt` (where a tile is read from now, as a lookup with no network: `source`, `version`, `current`,
 *   `key`, its `cell` and the cell's ledger `cellVersions`; with `tile=` that tile's, else `refreshed` and `unrefreshed`: a held tile
 *   of the deepest vector cell at the current version and of the deepest not). `POST /areas/fixture/older?id=<area>
 *   &cells=<n>` (debug builds; T457 and T458) marks the first n of the area's cells (the walk's order) older: their records at the
 *   version they must carry taken off and one at "0" appended, the want's summary moved; answers `cells`, `summary`, `current`,
 *   `olderThanSource`. T377's fixture writes the ledger's records of the tiles it copies (`cellRecords`), each cell at its keys'
 *   version; with `older=osm` (a source with a vector version) its vector tiles are kept under version "0", so an Update fetches them.
 * - T443d (ADR 0060's refresh settings, as amended): `GET /areas/refresh` gives the two settings (`keepMapsUpToDate`,
 *   `backgroundUpdatesMb`), `usedTodayBytes` (what automatic work received today, by local day), `count` (`usedTodayBytes`,
 *   `limitBytes`, `localDay`, `resetsAt`, `reached`, `line` as the Storage screen draws it, `notification` as the download's
 *   notification adds it), `run` (the automatic run under way or the last: `started` areas, `heldBackTried`, `outcome`), `last` (its
 *   last step: the plan's `json`, `days` per area, `started`, `outcome`), `days` (each area's days with its "Updating over about N
 *   days" line), `timerAt` (the next local day's check) and `job` (the running job's `refresh`: `countedBytes`, `limitStopped`,
 *   `heldBackWalked`). `POST /areas/refresh?now=1[&clockMs=<epoch ms>][&limitBytes=<n>][&start=0][&asServer=1]` (debug builds) sets
 *   the counter's clock (`clockMs=0` puts it back) and a limit below the smallest setting (`limitBytes=0` puts the setting's back),
 *   then runs the opening's refresh now as a new run (`now=1`; `start=0` plans and records the days, nothing started; `asServer=1`
 *   with it plans as with a server set); answers the resume check's result and the refresh as `GET`. `GET /areas/download`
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
    private val item = Regex("^/areas/(a[0-9a-f]{4,16})(/manifest|/pin|/retry|/dismiss|/rename|/detail)?$") // T386: /detail

    fun handle(app: DystopoApp, r: Request): Response? {
        if (r.path != "/areas" && !r.path.startsWith("/areas/") && r.path != "/wants" && !r.path.startsWith("/wants/")) return null // T444c: /wants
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

    private fun route(app: DystopoApp, r: Request): Response {
        graphStaleRoutes(app, r)?.let { return it } // T473
        oldGraphRoute(app, r)?.let { return it } // T578a
        piecesRoute(app, r)?.let { return it } // T578b
        refreshRoutes(r)?.let { return it } // T443d
        staleRoutes(r)?.let { return it } // T443c: before T443b's (it adds to `GET /areas/cells`)
        cellRoutes(r)?.let { return it } // T443b
        ledgerRoutes(r)?.let { return it } // T443j
        wantRoutes(r)?.let { return it } // T444c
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
            "POST" to "/areas/ui" -> {
                val open = r.query["open"] != "0"
                app.map.onMain {
                    Areas.screenOpen = open
                    // T221: as a tap on the row; T234: a row id of `GET /areas/rows` too (`pack:<name>`, `area:<id>`).
                    r.query["detail"]?.let { d -> Areas.get(d.removePrefix(OfflineMapList.AREA))?.let { Areas.toggleDetail(it.id) } ?: d.takeIf { it.startsWith(OfflineMapList.PACK) || it.startsWith(OfflineMapList.APP) }?.let { Areas.toggleDetail(it) } } // T421: `app:trip`, `app:world`
                    // T386: `sheet=<id>` opens that area's row and its Detail sheet (`sheet=0` closes it), `choose=` picks a choice
                    r.query["sheet"]?.let { s ->
                        val id = Areas.get(s.removePrefix(OfflineMapList.AREA))?.id
                        if (id != null) Areas.detailOpen = Areas.detailOpen + id
                        Areas.detailChoice = null
                        Areas.detailSheet = id
                    }
                    r.query["choose"]?.let { c -> Areas.detailChoice = c.takeIf { it in PICKER_DETAILS } }
                }
                return Response.json(mapOf("open" to open))
            }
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
            "GET" to "" -> Response.json(rec.json() + mapOf("olderThanSource" to Areas.outdated(rec), "standing" to Areas.standing(rec)?.json(), "coverage" to Areas.coverage(rec), "manifest" to Areas.manifest(rec.id)?.summary(), "partsDetail" to Areas.partsJson(rec))) // T417
            "GET" to "/manifest" -> Response.json(Areas.manifest(rec.id)?.json() ?: throw NoSuchElementException("area $id has no manifest (a pack-backed area: see its pack)"))
            "POST" to "/pin" -> Response.json(TripCorridors.userPin(rec.id, r.query["on"] != "0").json()) // T130: on a trip's corridor, also Keep offline or Stop keeping
            "POST" to "/retry" -> Response.json(retry(rec), 202) // T106: the card's Retry (a download again)
            "POST" to "/dismiss" -> Response.json(mapOf("area" to Areas.dismiss(rec.id)?.json(), "removed" to (Areas.get(rec.id) == null))) // T106
            // T130: a trip's corridor removed by hand is not made again. T221: `chunkDelayMs` slows the deletes for a screenshot.
            "DELETE" to "" -> Response.json(TripCorridors.userRemove(rec.id, r.query["chunkDelayMs"]?.toLongOrNull()?.coerceIn(0, 10_000) ?: 0))
            "POST" to "/rename" -> Response.json(rename(rec.id, r.query["name"] ?: throw IllegalArgumentException("name=<new name>")).json()) // T142
            "GET" to "/detail" -> Response.json(detailJson(rec)) // T386
            "POST" to "/detail" -> { // T386: the sheet's choice, run here (answers when the tiles are freed or the raise is set)
                val level = r.query["level"]?.let { AreaDetail.byKey(it) } ?: throw IllegalArgumentException("level must be ${DETAILS.joinToString(", ")}")
                val start = r.query["start"] != "0"
                Response.json(AreaDownload.changeDetail(rec.id, level, start, r.query["chunkDelayMs"]?.toLongOrNull()?.coerceIn(0, 10_000) ?: 0))
            }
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
                    detail?.let { AreaPicker.detailChoice = it }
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
    private fun pickerState(app: DystopoApp, q: Map<String, String>): Map<String, Any?> {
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
            fun m(x: CountryMeasure?, id: String?) = x?.let { linkedMapOf("bytes" to it.bytes, "tiles" to it.tiles, "tooLarge" to it.tooLarge, "estimated" to it.estimated, "id" to id, "vectorTiles" to it.vectorTiles) }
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
        val rows = OfflineMapList.rows(offlineMapInputs())
        val open = Areas.detailOpen
        return linkedMapOf(
            "rows" to rows.map { it.json(it.detailKey in open) }, "count" to rows.size,
            "sections" to OfflineMapList.Section.values().associate { sec -> // T421: each section's heading, rows and total
                val mine = rows.filter { it.section == sec }
                sec.key to linkedMapOf("heading" to if (sec == OfflineMapList.Section.APP) OfflineMapList.appHeading(rows) else OfflineMapList.YOUR_AREAS, "count" to mine.size, "bytes" to mine.sumOf { it.bytes })
            },
            "budget" to budgetJson(rows), // T421
            "ms" to Math.round((System.nanoTime() - t0) / 1e5) / 10.0,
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
                    // As AreaDownload.fetchTile: a tile an open map answers is not fetched (with the pack off, none is).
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

    /** T386: `GET /areas/{id}/detail` (see the object comment). */
    private fun detailJson(rec: Areas.Record): Map<String, Any?> {
        val refusal = AreaDownload.detailRefusal(rec)
        val raise = Areas.raiseManifest(rec.id)
        return linkedMapOf(
            "id" to rec.id, "name" to rec.name, "detail" to AreaDetail.of(rec.area)?.key, "held" to AreaDetail.of(rec.heldArea)?.key, "label" to detailLabel(rec.heldArea),
            "zooms" to listOf(rec.area.minZoom, rec.area.maxZoom), "demMaxZoom" to rec.area.demMaxZoom, "state" to rec.state, "bytes" to rec.bytes, "tiles" to rec.tiles,
            "raise" to rec.raise?.json()?.plus(mapOf("label" to detailLabel(rec.area), "tiles" to raise?.tileCount, "vectorTiles" to raise?.vectorTileCount, "bytes" to raise?.bytes)),
            "offered" to OfflineMapList.detailOffered(rec), "refusal" to refusal,
            "lowering" to Areas.lowerings.firstOrNull { it.id == rec.id }?.let { linkedMapOf("to" to it.to, "done" to it.done, "total" to it.total, "ms" to System.currentTimeMillis() - it.startedAt) },
            "sheetOpen" to (Areas.detailSheet == rec.id), "choice" to Areas.detailChoice,
            "options" to if (refusal == null) runCatching { AreaDownload.detailOptions(rec.id).map { it.json() } }.getOrElse { listOf(mapOf("error" to it.message)) } else null,
        )
    }

    /** T106: Retry on an area card: the same corridor downloaded again (a pack-backed area is a region pack: 409). */
    private fun retry(rec: Areas.Record): Map<String, Any?> {
        check(rec.pack == null) { "area ${rec.name} is the pack ${rec.pack}: download a region again from the pack list" }
        check(rec.opaque == null) { "area ${rec.name}: ${io.github.jasondorjeshort.dystopo.areas.NeedsNewerApp.USER_SENTENCE}" } // T140
        return AreaDownload.start(rec.area, rec.name, rec.tripId)
    }

    private fun download(r: Request): Map<String, Any?> {
        val (tripId, area) = area(r)
        // T417: `parts=save` saves an area over the cap in parts, none downloaded (the Download card's "Save in n parts");
        // `parts=before` records it as a build before T417 left a large area (no `parts`, `state=` done by default), nothing fetched.
        when (r.query["parts"]) {
            "save" -> return AreaDownload.saveInParts(area, r.query["name"] ?: area.name ?: defaultName(area, java.time.LocalDate.now()))
            "before" -> return recordBefore(area, r.query)
            "capped" -> return AreaDownload.recordCapped(area, r.query["name"] ?: area.name ?: "Stopped at the cap") // T464: the sweep's frame
        }
        return AreaDownload.start(area, r.query["name"], tripId, contours = r.query["contours"] == "1")
    }

    /** T417: `POST /areas/download?parts=before`: [area] recorded as before T417 (no `parts`), its manifest saved, nothing fetched. */
    private fun recordBefore(area: AreaOfInterest, q: Map<String, String>): Map<String, Any?> {
        val fetcher = OnlineService.get(DystopoApp.instance).fetcher ?: throw IllegalStateException("no online source in use")
        check(Areas.get(area.id) == null) { "area ${area.id} is on the phone already" }
        val m = AreaDownload.localManifest(area, fetcher.server)
        val name = q["name"] ?: area.name ?: "Before parts"
        Areas.saveManifest(m)
        Areas.put(Areas.Record(id = area.id, name = name, area = area.withName(name), createdAt = System.currentTimeMillis(), state = q["state"] ?: "done", source = fetcher.server, estimateBytes = m.bytes, tiles = m.tileCount))
        return linkedMapOf("id" to area.id, "vectorTiles" to m.vectorTileCount, "record" to Areas.get(area.id)?.json(), "partsDetail" to Areas.partsJson(Areas.get(area.id)!!))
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

// T443b
/** T443b: `GET /areas/cells`, `POST /areas/fixture/cells` ([AreaRoutes]' comment); null for any other path. */
private fun cellRoutes(r: Request): Response? = when (r.method to r.path) {
    "GET" to "/areas/cells" -> Response.json(cellsJson(r.query["id"]))
    "POST" to "/areas/fixture/cells" -> Response.json(holdBackCells(r.query["id"] ?: throw IllegalArgumentException("id=<area>"), r.query["fail"]?.toIntOrNull()?.takeIf { it in 1..64 } ?: throw IllegalArgumentException("fail=1..64")))
    else -> null
}

private fun cellsJson(id: String?): Map<String, Any?> {
    val ledger = OnlineService.get().cells
    val out = linkedMapOf<String, Any?>("ledger" to ledger.json())
    if (id == null) return out
    val rec = Areas.get(id) ?: throw NoSuchElementException("no area '$id'")
    val p = runCatching { AreaDownload.cellProgressOf(rec) }.getOrNull()
    val fetched = AreaDownload.fetchedJson(rec.id)
    val refetched = (fetched?.get("refetchedBytes") as? Number)?.toLong() ?: 0L
    val areaBytes = maxOf(rec.bytes, (fetched?.get("fetchedBytes") as? Number)?.toLong() ?: 0L)
    out += linkedMapOf(
        "id" to rec.id, "name" to rec.name, "state" to rec.state, "cells" to p?.summary()?.json(),
        "heldBack" to p?.heldBack()?.take(20)?.map { it.json() }, "lastRun" to AreaDownload.lastCellRun(rec.id), "fetched" to fetched,
        "refetchedBytes" to refetched, "areaBytes" to areaBytes, "refetchedShare" to if (areaBytes > 0) Math.round(refetched * 1e6 / areaBytes) / 1e6 else null,
        "autoResume" to rec.autoResume?.json(),
        "schemas" to p?.let { schemasJson(it) }, // T564
    )
    return out
}

/** T564: the area's map tiles in the tile cache at the version its cells must carry, by schema ([io.github.jasondorjeshort.dystopo.app.online.CellLedger.schemaCounts]). */
private fun schemasJson(p: io.github.jasondorjeshort.dystopo.areas.CellProgress): Map<String, Any?>? {
    val online = OnlineService.get()
    val s = online.fetcher?.sourceList?.firstOrNull() ?: return null
    val route = io.github.jasondorjeshort.dystopo.areas.AreaManifest.ROUTE_OSM
    val prefix = listOf(s.prefix(route))
    val cells = p.wanted.walk().filter { it.key.route == route }.map { it.key to p.freshness.version(it.key) }
    val wanted = p.wanted
    return online.cells.schemaCounts(cells) { Areas.cellMask(prefix, "pbf", it) and wanted.mask(it) }
}

/** T443b's fixture: [n] cells of [id]'s deepest map zoom held back (three failed runs, never made whole). */
private fun holdBackCells(id: String, n: Int): Map<String, Any?> {
    val rec = Areas.get(id) ?: throw NoSuchElementException("no area '$id'")
    val ledger = OnlineService.get().cells
    check(ledger.ready) { "the cell ledger is ${ledger.state}" }
    val p = AreaDownload.cellProgressOf(rec) ?: throw IllegalStateException("area ${rec.name} has no manifest or no source")
    val cells = p.statuses().toList()
    val osm = cells.filter { it.key.route == io.github.jasondorjeshort.dystopo.areas.AreaManifest.ROUTE_OSM }.ifEmpty { cells }
    val deepest = osm.maxOfOrNull { it.key.z } ?: throw IllegalStateException("area ${rec.name} wants no cell")
    val chosen = osm.filter { it.key.z == deepest }.take(n)
    for (s in chosen) ledger.append(io.github.jasondorjeshort.dystopo.areas.CellRecord(s.key, p.freshness.version(s.key), 0L, io.github.jasondorjeshort.dystopo.areas.CellProgress.HOLD_BACK_RUNS))
    val after = AreaDownload.cellProgressOf(rec)
    return linkedMapOf("id" to rec.id, "cells" to chosen.map { it.key.toString() }, "summary" to after?.summary()?.json(), "heldBack" to after?.heldBack()?.map { it.json() })
}
// end T443b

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
/**
 * T443c: `GET /areas/cells` with T443b's figures and, for an area, `stale` (its cells stale now: the ledger has them whole at another
 * version), `current` (its want's "N of M places current": `current`, `cells`, `all`, `line`, from the summary alone), `summary` (the
 * want's `cellVersions`), `lastFetchedAt` (its real last download, else the record's estimate) and `servedAt` (where a tile is read
 * from now: `source`, `version`, `current`, `key`): with `tile=<route>/<z>/<x>/<y>` that tile's, else one tile of the deepest vector cell
 * at the current version (`refreshed`) and one of the deepest not (`unrefreshed`), each with its `cell` and the cell's ledger versions.
 * `POST /areas/fixture/older?id=<area>&cells=<n>` (debug builds) marks the first n of the area's cells (the walk's order) older.
 */
private fun staleRoutes(r: Request): Response? = when (r.method to r.path) {
    "GET" to "/areas/cells" -> Response.json(cellsJson(r.query["id"]) + (r.query["id"]?.let { staleJson(it, r.query["tile"]) } ?: emptyMap()))
    "POST" to "/areas/fixture/older" -> Response.json(Areas.markCellsOlder(
        r.query["id"] ?: throw IllegalArgumentException("id=<area>"),
        r.query["cells"]?.toIntOrNull()?.takeIf { it in 1..100_000 } ?: throw IllegalArgumentException("cells=1..100000"),
    ))
    else -> null
}

private fun staleJson(id: String, tile: String?): Map<String, Any?> {
    val rec = Areas.get(id) ?: throw NoSuchElementException("no area '$id'")
    val fetcher = OnlineService.get().fetcher
    val ledger = OnlineService.get().cells
    val p = runCatching { AreaDownload.cellProgressOf(rec) }.getOrNull()
    val statuses = p?.statuses()?.toList().orEmpty()
    fun served(route: String, z: Int, x: Int, y: Int): Map<String, Any?> {
        val ext = if (route == io.github.jasondorjeshort.dystopo.areas.AreaManifest.ROUTE_DEM) "png" else "pbf"
        val key = io.github.jasondorjeshort.dystopo.areas.Cells.keyOf(fetcher?.serverKey ?: "", route, z, x, y)
        return linkedMapOf(
            "tile" to "$route/$z/$x/$y", "cell" to key.toString(), "cellVersions" to io.github.jasondorjeshort.dystopo.areas.CellVersions.held(key, ledger.records(key))?.versions,
        ) + (fetcher?.servedAt(route, "$z/$x/$y.$ext") ?: mapOf("version" to null))
    }
    fun firstTile(s: io.github.jasondorjeshort.dystopo.areas.CellStatus): Map<String, Any?>? { // the first the phone holds, else the first
        var first: Map<String, Any?>? = null
        var held: Map<String, Any?>? = null
        io.github.jasondorjeshort.dystopo.areas.Cells.forEachTile(s.key, s.wanted) { x, y ->
            if (held == null) served(s.key.route, s.key.z, x, y).let { if (first == null) first = it; if (it["version"] != null) held = it }
        }
        return held ?: first
    }
    val servedAt: Any? = if (tile != null) {
        val t = tile.split('/')
        require(t.size == 4 && t.drop(1).all { it.toIntOrNull() != null }) { "tile=<route>/<z>/<x>/<y>" }
        served(t[0], t[1].toInt(), t[2].toInt(), t[3].toInt())
    } else {
        val osm = statuses.filter { it.key.route == io.github.jasondorjeshort.dystopo.areas.AreaManifest.ROUTE_OSM }
        fun deepest(present: Boolean) = osm.filter { (it.state == io.github.jasondorjeshort.dystopo.areas.CellState.PRESENT) == present }.maxByOrNull { it.key.z }
        linkedMapOf("refreshed" to deepest(true)?.let(::firstTile), "unrefreshed" to deepest(false)?.let(::firstTile))
    }
    val current = Areas.placesCurrent(rec)
    return linkedMapOf(
        "stale" to statuses.count { it.state == io.github.jasondorjeshort.dystopo.areas.CellState.STALE },
        "current" to current?.let { c -> c.json() + ("line" to OfflineMapList.refreshingLine(c, null)) },
        "summary" to Areas.cellSummary(rec)?.json(), "lastFetchedAt" to Areas.lastDownloadAt(rec), "olderThanSource" to Areas.outdated(rec),
        "servedAt" to servedAt,
    )
}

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
            r.query["start"] == "0" -> AutoRefresh.step(listOf(ResumeCheck.TRIGGER_DEBUG), mayStart = false, planOnly = true, asServer = r.query["asServer"] == "1")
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
