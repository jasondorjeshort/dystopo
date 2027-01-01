package io.github.jasondorjeshort.dystopo.app

import io.github.jasondorjeshort.dystopo.app.routing.PaceSettings
import io.github.jasondorjeshort.dystopo.app.routing.RoutePlanner
import io.github.jasondorjeshort.dystopo.app.routing.RouteSession
import io.github.jasondorjeshort.dystopo.routing.RouteResult
import io.github.jasondorjeshort.dystopo.routing.TravelMode
import io.github.jasondorjeshort.dystopo.routing.RouteChip
import io.github.jasondorjeshort.dystopo.routing.TripKind

/**
 * Debug routes for offline route planning (T45; registered with one line in [Routes]):
 * - `POST /route?from=lat,lon&to=lat,lon[&mode=hike|bike|drive|crow][&name=][&wait=ms][&profile=1]`: plans on the
 *   active pack's trail graph (building it on first use; waits up to `wait`, default 120000 ms; T263: without `mode=`, the
 *   current activity's, as a new route on the map) and
 *   shows it on the map like a long-press pair would. 200 with the route, 422 with `error` and
 *   `message` when there is none (off the network, not connected), 503 while the graph is not ready. T255: a failure's
 *   `reason` is the ends' coverage (`vector`, `tiles-only`, `no-map`); at an end no vector archive covers, the card's
 *   "Routes need an offline map or a downloaded area here" line, 422 even while a graph elsewhere is not ready (`empty_graph`). T119: it answers
 *   once the route is the session's (`RouteSession.plan` publishes it on the main thread before returning), so a
 *   request right after it (`GET /route`, `GET /nav/directions?route=current`, `POST /nav/start?route=current`) has it.
 *   T108: `mode=crow` is the straight line with the DEM pack's heights (no graph, never 503); its `route` has
 *   `bearingDeg` and one arrival in `instructions`. T256: shown as "Line", the geodesic, anywhere; no heights: no `profile`.
 * - `GET /route[?profile=1][&wait=ms][&breakdown=1]`: the current route (or failure) and the card's state. T217: `wait` is
 *   how long the computed blocks (`water`, `exposure`, `bestStart`, `pastEffort`) wait for their answer (default 10 s each;
 *   `wait=0` answers at once, `computing` until then). T290: `breakdown=1` adds `breakdown`, the drive's cost table as the
 *   drive search sums it (devtool `route --breakdown`'s object: `prefer`, `metric`, `drivingSide`, `totals`, `edges`,
 *   `turns`) with `state` `ready` and `ms`; `state` `unavailable` and a `reason` for a route with no steps on the phone
 *   (restored from the session file after a relaunch, planned by a server, not a drive; a release build keeps none).
 * - `GET /route/status`: the graph for the active pack (status, build progress, timings, size). T149: `guard` (the last
 *   build's admission: `estimateBytes`, `limitBytes`, `refused`, `stage` `now|afterTrim|afterWait|refused|forced`,
 *   `waitedMs`, `testLimit`, and `size`, what `RoutingGraphBuilder.measure` read), `heapStartBytes` and `peakHeapBytes`
 *   (the heap when the build started and its peak through it), `message` when refused; `guardNow` (the limit now:
 *   `testMaxBytes`, `spareBytes`, `limitBytes`). Status `waiting` while the build waits for the guard, `refused` after.
 *   T432 (ADR 0073, layer A): `areaRouting`, also with no pack (then the top level is `status` `no-pack`): `areas` (each area
 *   kept as tiles a route has used: `status` `loading|measuring|waiting|building|ready|refused|error`, `tiles`, `nodes`,
 *   `buildMs`, `loadMs`, `scanMs`, `heapStartBytes`, `peakHeapBytes`, `guard` with `size`, `routes` `area` or `discs`),
 *   `discs` (the end discs kept, at most four: `tiles`, `nodes`, `bytes`, `buildMs`, `peakHeapBytes`, `radiiM`, each `plans`'
 *   sizes tried), `last` (the last route's `ends`: per end `layer` `pack|area|disc|none`, `area`, `radiusM`, `buildMs`,
 *   `peakHeapBytes`) and `discRule`. `POST /route/guard?maxBytes=` caps the area graphs and the discs too, so a cap under an
 *   area's estimate forces its routes onto discs; `POST /route/areas/reset` drops every area graph and disc held in memory
 *   (the next route loads or builds them again); `?files=1` deletes the area graphs' files as well, so the next route
 *   measures and builds under the guard's limit (`deletedFiles`).
 * - T281: `POST /route?...&overlayMinKm=<km>` sets the distance from which drives go through the drive overlay (40 by
 *   default; kept until set again), so a drive in a public pack exercises the level-1 cells (`driveOverlay` in
 *   `/route/status`: `built`, `buildMs`).
 * - T434 (ADR 0073, layer B): `GET /route/status` `roads`: B's state for the route card
 *   (`RoadsLayer.Status`): `state` `held|building|missing|roads_refused|error|stale`, `held`, `tiles` (the z7 tiles the areas hold),
 *   `rows` (the countries whose roads row is held), `offers` (each country an area touches with no row: `country`, `name`, `tiles`,
 *   `bytes`) and `getBytes` (their sum, what Get fetches), `nodes`, `edges`, `fileBytes`, `buildMs`, `loadMs`, `peakHeapBytes`,
 *   `heapStartBytes`, `estimateBytes`, `needBytes` (refused), `fingerprint`, `builtFingerprint`, `error`, and `build` (the last build
 *   or load: `status`, `size` (the coarse measure), `guard`, `rebuildReason`, `timingsMs`, `healed`, `progress`,
 *   `waitedForScreenMs`). `POST /route/build?roads=1[&force=1][&rebuild=1][&wait=ms]` builds B now (read from its file when current
 *   unless `rebuild=1`; `force=1` without asking the heap guard) and answers when it is held, refused or failed (at most `wait`,
 *   default 120000 ms), 409 `roads_refused` when refused, 404 `roads_missing` with no z7 tile held.
 * - T448 (ADR 0073, task 4 on the phone): a drive whose ends lie on different maps (or one on none) routes across B
 *   (`LongRoutes`); `route` then has `layers` (`layer` `a|b|connector|edge|straight`, `first`, `last`, `distanceM`),
 *   `metersByLayer` and `join`; `card.longRoute` has the card's `lines` (the approximate sentences), `metersByLayer`, and on a
 *   failure `roads` (B's state), `offer` ("Roads for long routes: Get (about 28 MB)") with `offerBytes`, `tryAgain`, and `get` (the
 *   last Get); `ui.overlayStyles` counts the line's features `solid|dashed|dotted`. A failure for want of B has `error`
 *   `roads_missing`; refused by the heap guard, `reason` `roads_refused` and `needBytes` (the card's "Long routes need about
 *   <n> MB ..."); still building, `reason` `roads-building`. `POST /route/tryagain[?wait=1]` is the card's Try again (B's refusal
 *   asked again now), `POST /route/roads/get` the card's Get (each offered row fetched; answers what started). `GET /route/status`
 *   `longRoutes`: the last join (`how` `joined|joined-after-local|local`, `apart`, `maps`, `details`, `bOpenMs`, `prepMs`,
 *   `routeMs`, `result`, `layers`, `join`; T578d: `room`, what it asked of the heap, and `memoryShort`; `POST /route` answers 422 with
 *   `reason` `memory`, and with `routeStays`, the id, where the card keeps the route it had). `GET /nav` `options` has `approximateAlongM`, `approximateOffRouteM` (150),
 *   `approximateBackOnRouteM` (100) and `offRouteMNow`; `GET /nav/speech` has `skippedOnRoads`.
 * - T465 (the owner's report on v0.1.54): a drive's end on no map joins B by a straight line (`join.endMap` or `startMap`
 *   `no map`, the card's "No map is downloaded at the end; ..."). A walk, hike or bike route whose ends lie on maps apart (or one
 *   on no map away from the other's) fails at once, before any graph is measured or built: 422 `not_connected` with `reason`
 *   `drive-only`, `maps`, `apartM` and the card's "Walks, hikes and bike routes stay on one downloaded map, ..."; `card.actions`
 *   then starts with `planAsDrive` ("Plan as a drive"; also on `discs-apart`), which `POST /route/planasdrive` taps (the Drive
 *   chip's tap: the same ends planned as a drive; 409 when not offered). `GET /route/status` `longRoutes.footAcross` is the last
 *   such refusal (`mode`, `maps`, `apartM`, `ms`); `areaRouting.last.ms` splits the last selection's time (`areas`: each end's area
 *   graph loaded, built or measured and refused, `discs`, `total`); an area graph whose estimate exceeds the whole heap less the
 *   reserve is refused without the guard's 10 s wait and kept refused while the area is unchanged (`areas[].neverFits`).
 * - T472 (an area's graph by partitions, read on demand): `areaRouting.areas[]` adds `build` (`partitioned`, or `one-pass` for
 *   an area read above z11), `partitions` (T578a below, and
 *   `measure`: `partitions`, `sampledTiles`, `ms`, `densest` with its `x`, `y`, `tiles`, `vertices` and `estimateBytes`, and
 *   `onePassEstimateBytes`), `peakPartitionBytes` (the densest partition's estimate: what the heap guard admitted, and what
 *   `neverFits` reads; `guard.size` stays one pass's), 
 *   `refusedPartition` (a piece refused: `x`, `y`, `estimateBytes`), `readsOnDemand` (the file opened
 *   for ranged reads) and `progress` in partitions. `areaRouting.last.ends[].discBecause` says why an end is on a disc
 *   (`refused`, `building`: past the plan's wait while its area's graph builds, `unbuilt`: the build is over and the end's
 *   block has no piece, `error`, `search-limit`) and `last.building`;
 *   such a walk, hike or bike route that finds no path says "The route network for this area is still being built; try
 *   again in a moment" (`reason` `area-building`), not the discs-apart line. `settleLimit` is the last search's limit (an
 *   end on an area's graph: `AreaRouting.areaMaxSettled`, else 600,000); past it a drive joins discs on B and a walk, hike or
 *   bike route fails 422 `search_limit` with `reason` `area-search-limit`, the card's "This route is too long to search on
 *   foot or by bike on this phone. Plan between closer points, or plan it as a drive" and "Plan as a drive";
 *   `longRoutes.areaFallback` is the last such fallback (`mode`, `maxSettled`, `fallback` `discs-and-roads|sentence`, `discs`,
 *   `result`, `ms`).
 * - T473 (ADR 0071; the build under the download's notification): `GET /route/status` `build` is the last area build this
 *   process (`area`, `name`, `done`, `of` in pieces, `state` `running|paused|done|cancelled|refused|error`), or with none an
 *   area marked cancelled or refused at its stamp (`state` the mark, `done` and `of` null); `owed` (each area whose graph is
 *   missing or stale: `area`, `name`, `why`) and `marks` (each area's mark: `mark` `built|cancelled|refused`, `current` at its
 *   stamp). `areaRouting.areas[].userCancelled` marks a build the user cancelled. While a route waits for an area's graph the
 *   card reads "Building routes for <area>: N of M" in place of "Planning the route..."; a route found past the wait on discs while the
 *   graph builds reads "Routes in <area> are still being built; this route uses the roads near each end".
 * - T578a (ADR 0089 item 11: one routing piece a map block, shared by every area and map over it): `GET /route/status` `pieces` is
 *   the store (`dir`, `blocks`, `files`, `bytes`) and this process's work: `built`, `builtMs`, `lastBuilt` (the last blocks, `11/x/y`),
 *   `adopted`, `adoptedMs` (taken over from a graph file of an earlier release or one shipped with a map, not built), T583a: `fetched`,
 *   `fetchedMs`, `lastFetched` (those the server had ready) and `server` (null without one: `down`, its `asks` by answer, `inFlight`,
 *   `pausedMs`, `without`, `why`; `docs/reference/android-debug-routes.md` names the answers), and `holes`
 *   (the pieces routes found gone, replaced or damaged, with why; healed by the next route's check). Each pack's `pieces` has its
 *   own `built`, `adopted`, `fetched` and `peakPieceBytes`, its `progress` counts `pieces`; packs and areas have `lookMs`, the look at what there is; `areaRouting.areas[].partitions` has `count` (the
 *   area's blocks), `current`, `built`, `adopted`, `fetched`, `answering` (the blocks a route can use now) and `resumedFrom` (current before
 *   this run). `POST /route/build` and `/route/areas/reset?files=1` delete the pieces of the blocks concerned, also a neighbour's.
 * - T578b: a route builds its own pieces first (`RouteAsk`). `pieces.ask` is the last such ask (`status` as a build's, `done`, `of`,
 *   `built`, `fetched`, `blocks`, `replaced`: a later route's took its place; `plan`: what the whole plan asked for, in how many `asks`, as its
 *   one notification counts it), `pieces.leftOut` the blocks not tried now (`why`, `times`, `pauseMs`, `leftMs`), `packs[].firstUse` true for a map's first build alone. `GET /route` `ui.waiting` is the line the card shows
 *   while it waits ("Preparing routes: 1 of 3 pieces"), and (T578c) `ui.says` the card's `heading` (null: the route's own) and `line` as they
 *   are drawn; `planSteps` of `GET /route/status` is what the route planned last was planned in, the card's own plans after it included: the `cost` of
 *   each plan (null: no route) and, between them, how many pieces each round `asked` for, `last` true for the one with all that is left, `leftMs` how long that took to find; T578d: a drive joined over the major roads has `straight` and `unbuilt` (how many blocks it runs over that could be built) with each cost, and `rule` (1 to 4, `RouteSteps`; T578e: 4, the blocks the best way could run over) and `blocks` with each round; `kept` true with the last cost: the rounds ended on plans without a route, and the one found earlier is shown, whose entry this is.
 *   T630a: `serverAsk` (null with no server set) is the last plan's one ask at the user's server, in ms since that plan began: `phoneFailedMs`
 *   (the phone's own search), `askedMs`, `firstRoundMs` (the first pieces asked for after that failure), `endMs`, `beside` (whether the phone had
 *   pieces to go on with meanwhile) and `state` (`not-asked|waiting|route|none|closed`; closed: the phone had its own route, or nobody waited any more).
 *   A `not_connected` route says where the way stops: `stopLat`, `stopLon`,
 *   `stopM` (from the end), `stopRoad`, `stopSide`, `stopPlace`, `stopWhy` (`preparing|unbuilt|refused|unread|edge|ends`), `search` (the search's words).
 * - T559 (issue #39): such a route (or one failed `area-building`) is planned again on the area's graph once it is ready, while the
 *   card holds the same route, ends and mode (`GraphBuilds.whenEnded`); while navigating, or with the name field open, nothing
 *   changes until that is over, and a route saved or exported stays. `areaRouting.replan` has `waiting` (the networks a route
 *   waits for), `last` (`area`, `at`, `end` `ready|gone|refused|cancelled|failed`) and `card` (what the card did: `did`
 *   `planned|kept|failed|said|same|held|dropped`, `routeBefore`, `rounds` (T578b: how often blocks its searches met were asked for, 8 at most); `same`: no tile, piece or fault changed since the route was planned, so it is not planned again). A build that ended without a graph changes the card's line and the failure's `reason` (`area-not-built`, T614: `ended` as `last.end`) only. `build.owed[].why` adds `format`: a graph marked built in another format (an upgrade).
 *   A pack's graph is among them as `pack:<name>` (`build.area`, `build.owed`, `build.marks`, `areaRouting.replan`): owed when its
 *   file is there but not current (`format`, `stale`) or a use builds it (`missing`, `requested`), built under the same
 *   notification; `packs[].status` adds `paused` (off the screen, no notified job) and `cancelled` (the notification's Cancel).
 * - `POST /route/build[?force=1]`: rebuild the graph (progress in `/route/status` and `/packs`); T149: answers once the
 *   build is admitted (the state, status `building`), or refused (409, `error` `graph_refused`, `message` the route
 *   card's sentence, `graph`), at most 30 s; `force=1` builds without asking the heap guard (for measurement).
 * - T149: `POST /route/guard?maxBytes=<n>` sets the limit graph builds are compared with instead of the heap free now
 *   (tests; nothing waits then), `?clear=1` drops it; answers `guardNow`'s keys plus each pack's `size` measured now.
 *   `POST /route` on a refused graph is the same 409 as `POST /route/build`.
 * - `POST /route/longpress?lat=&lon=`: what a long-press on the map does (start, then end).
 * - `POST /route/mode?mode=hike|bike|drive|crow`: switch mode and plan again; T49: answers after the new route is
 *   planned and shown (the card state, plus `route` like `GET /route`).
 * Route results list the named trails they follow (`via`, T49); `GET /route` has the last camera fit
 * (`ui.lastFit`) and where the bottom panels sit (`ui.layout`: route card, track panels, `overlap`).
 * - `POST /route/save[?name=]`: save the current route as GPX in `files/routes/`.
 * - `GET /route/saved`: saved routes. `GET /route/gpx`: the current route as GPX (a `<rte>` without times).
 *   T137: `GET /route/gpx?track=1&kmh=<n>` is the same route as a `<trk>` resampled to one fix a second at `n` km/h
 *   ([TimedTrack]; the first fix at the request's whole second, heights interpolated), so the drive replay is
 *   `POST /route`, `GET /route/gpx?track=1&kmh=40`, `POST /location/replay` with that body; 400 without `kmh` (or
 *   with one outside 0 to 300), 404 with no route. T146: `POST /location/replay?route=current&kmh=40` replays the same
 *   fixes with no body (no 1 MiB limit); the briefs' drive replay and `tools/android-battery.py` use it.
 * - `POST /route/export`: write the current route's GPX to `files/exports/`.
 * - T65: `POST /route/import/pick`: opens the Routes list and the system file picker, as its Import does (pick a GPX
 *   in the picker; it is imported as routes and the last one opens); `GET /route/import`: the last pick's result.
 * - `POST /route/clear`: clear the route, the markers and the card; T65: also closes the route editor, so a
 *   kept route's line leaves the map too (`closedTrip` names it; the route stays in the trip store).
 * T217, the planning card: `POST /route` and `GET /route` gain `card` (read first, never waiting): `headline` (the header
 * line by the settings now), `drawnHeadline` (the one the card last drew), `basis` (the line under it), `actions` (each
 * `id`, `label`, `primary`, `style` `filled|outlined|text|overflow`; the overflow's `items`), `moreOpen`, and `lines`:
 * `water`, `exposure`, `bestStart`, `pastEffort`, each `state` `working|ready|none` and `text`, the words on the card (null
 * for `pastEffort`, which draws no working line). `ui.summary` is `headline`.
 * T479: `POST /route/card?expanded=1|0` is the card's More or Less (compact again also closes the directions); `ui.layout.card`
 * in `GET /route` has `expanded`, `compact` (as drawn; null with no card), the drawn `actions` ids, `dragPx` (the card's top,
 * where a drag up expands it) and `columnFolded` (the left column folded to the search box while a card shows).
 * T485: `ui.layout.card.lastFitTap` (`folded` when the card's Fit folded the expanded card first, `freeBandPx`, `atMs`);
 * `ui.lastFit` adds `cardTopDp`, `atMs` and `landed` once the camera stops (with `endsPx`, the route's ends on the screen); T541: `navCardPx`.
 * T276, the route's kind ([io.github.jasondorjeshort.dystopo.routing.TripKinds]): `POST /route` takes `kind=everyday|backcountry`
 * with `mode=hike` (a tapped Walk or Hike: reason `tap`, held through re-plans until Clear or a new route); without it the
 * route on foot is guessed from its share in town (reason `share`, or `unknown` when the share is not known: Hike). `ui`
 * has `tripKind` (`everyday`, `backcountry`; null on foot while planning), `tripKindReason` (`mode`, `share`, `tap`,
 * `unknown`), `townShare` and `townShareThreshold`, `chip` (the chip lit: `walk`, `hike`, `bike`, `drive`, `line`),
 * `chips`, `tapped` and `computed` (the water, terrain and best-start computations so far, which an everyday route does
 * not move). An everyday route's `card.lines` are all `none` with `everyday` true, and `water`, `exposure`, `bestStart`
 * and `pastEffort` answer `state` `everyday`. `POST /route/mode?chip=walk|hike|bike|drive|line[&wait=1]` taps a chip as
 * the card does: Walk and Hike on a route on foot change only its kind (nothing is planned again).
 * T278, Trip details: `GET /route` has `tripDetails`: `shown` (the row is drawn: a backcountry route, or an everyday Bike as
 * its override), `open` (the per-device key `tripDetailsOpen`, through the settings registry, not synced), `override`
 * (the row on an everyday Bike, whose lines are computed only while it is open), `summary` (the row's line from what has
 * answered now: "3 water crossings · steepest slope 38 degrees", "Working out water and terrain", or "Water, terrain and
 * start time" for lines not worked out), `drawnSummary` (as the row last drew it; null while open), `title`, `waterMarkers`
 * (T567: how many water markers the map has for the route). While the row
 * is folded `water`, `exposure`, `bestStart` and `pastEffort` answer as before T278 (the water list's own disclosure,
 * `POST /route/water?open=`, unchanged). `POST /route/details?open=1|0` opens or folds the row as a tap does and stores it;
 * answers `tripDetails`. T502: `tripDetails.grade` is the trail-grade line under the row (`line`, null when none shows),
 * its sheet's `totals`, `rows` and `help`, and `open` (a tap on the line); the figures are `route.grades`.
 * - `POST /route/more?open=1|0`: opens or closes the card's three-dot overflow (a tap on it); answers `card`.
 * - T423: `POST /route/savename?open=1|0` is the card's Save (the name field opens, filled with the automatic name once
 *   worked out) or the field's Cancel; `POST /route/savename?name=<text>` types that name in the field and Saves (the route is
 *   kept under it; `name=` empty keeps the automatic name, as an untouched field does). 409 with no route on the card.
 *   Answers `card` (`card.saveName`: `open`, `text`, `auto`, `edited`; `card.actions` holds the field's Save and Cancel).
 * - `POST /route/lines?holdMs=<n>`: the next water and terrain computations wait `n` ms first (0 clears), so the working
 *   state can be read and viewed; answers `holdMs`. An answer already computed for the same points still shows at once.
 * T65: `route` (in `POST /route` and `GET /route`) has the route's one set of numbers, distance, `ascentM`,
 * `descentM` and `timeS` from [io.github.jasondorjeshort.dystopo.model.RouteSummary] of its points (what the card,
 * the kept route, the trip card and navigation show); the router's own graph-based climb and time are under `graph`.
 * The route card is hidden while navigating (`ui.cardHidden`).
 * T114, route to here:
 * - `POST /route/to?lat=&lon=[&mode=][&wait=1]`: what the long-press card's "Route to here" does: a route from the
 *   phone's position (the newer of the recorder's last fix and the map's device fix) to the point, in the card's mode
 *   (or `mode`). With no fix it waits for one (`ui.phase` `waitingFix`, or `noLocation` while location is off or not
 *   permitted) and plans on the first. `wait=1` answers once it has planned or started to wait; like `GET /route`.
 * - `POST /route/from?open=1|0`: opens or closes the From choices under the From line (its Change);
 *   `POST /route/from?choice=here|map|swap[&wait=1]` taps one: Your location, Choose on map (the next long-press, or
 *   `POST /route/longpress`, is the start), Swap. 409 when the card does not offer it now (`ui.fromChoices`).
 * `GET /route` `ui` has `from` and `to` (`kind` `fix` or `point`, `label` as the card shows it; a fix's `source`
 * `recorder` or `device`, `fixTime`, `ageS` when planned and `stale`, older than [io.github.jasondorjeshort.dystopo.app.routing.RouteOrigin.STALE_S]),
 * `fromOpen`, `fromChoices`, `location` (`on`, `off`, `noPermission`), `waitingForFix` and `routeTo` (the last route to
 * here: `at`, `origin`, `waited`, and once a fix came `fixAfterMs` and `polls`). T192: `ends` (`from`, `to`: the `line`
 * as the card draws it, the pack feature within 100 m that `named` it, else "a point on the map"; `radiusM`); `layout`
 * adds the card's height cap under the top chips and its scroll; `water.list` the list's rows as drawn and its scroll.
 * T187, water along the route ([io.github.jasondorjeshort.dystopo.app.routing.RouteWater]; computed, never stored):
 * `POST /route` and `GET /route` gain `water` (waits up to 10 s for it): `enabled` (the `waterAlongRoute` setting),
 * `state` `ready|computing|noRoute|error`, the card's `card` and `longest` lines and the list's `hint`, `lengthM`,
 * `count`, `sources`, `longestGapM` and `longestGap` (`fromM`, `toM`; as `devtool water`'s `longestGapM`), `zoom`,
 * `packs`, `ms`, `stats` (`WaterStats`: tiles, `drainageLayer`, crossings, merged, dropped), `open` (the list is shown),
 * and `items` in route order (`devtool water`'s fields plus `source`, `gapToNextM` and the list's `row`).
 * - `GET /route/water[?trip=1]`: the same for the route on the map, or (`trip=1`) the trip open in the editor; 404 with none.
 * - `POST /route/water?open=1|0[&trip=1]`: opens or closes the list under the card's water line (a tap on it); answers like the GET.
 * T184 ([io.github.jasondorjeshort.dystopo.app.routing.PaceSettings]): `POST /route` and `GET /route` gain `range` (the
 * `timeEstimateForm` setting, `shown`, the card's `headline` and `line`, the active fit's statistic under `fit`, and
 * `PaceRange.estimate`: `form` `range|typical` (`plain` for drive and crow), `reason`, `timeS`, `aboutS`, `lowS`, `highS`,
 * `lowFactor`, `highFactor`) and `pastEffort` (waits up to 10 s: `state` `matched|partial|none|computing|mode`, the card's
 * `line`, `best`, `latest` and `partial` with `trackId`, `coverage`, `ordered`, `toleranceM`, `direction`, `startMs`,
 * `elapsedS`, `onRoute`; the counts, `ms`, `read`, `skipped` and the `rule`).
 * T195, the route's terrain ([io.github.jasondorjeshort.dystopo.app.routing.RouteExposure]; computed from the DEM pack
 * under the route at z14, never stored): `POST /route` and `GET /route` gain `exposure` (waits up to 10 s): `state`
 * `ready|computing|noRoute|mode|noDem|noData|error`, `pack`, `ms`, `open` (the sheet is shown), and as `devtool
 * exposure` prints them `lengthM`, `mode`, `totalTimeS`, `samples`, `sampleM`, `zoom`, `cellM`, `noDataM`, `bands`
 * (`30to34`, `35up`: `distanceM`, `timeS`), `over30`, `over35`, `facing` (each compass side of the ground over 30
 * degrees with its distance and time), `facingShown` (the sides the card names), `ridge` (`distanceM`, `timeS`,
 * `ringM`, `thresholdM`), the card's `card`, the sheet's `times` and `ridgeLine`, `help`, and `stretches` (`kind`
 * `slope|ridge`, `fromM`, `toM`, `distanceM`, `timeS`, `over35M`, `maxSlopeDeg`, `facing`, `lat`, `lon`, the sheet's
 * `row`). Drive routes answer `state` `mode`.
 * - `GET /route/exposure`: the same for the route on the map; 404 with none.
 * - `POST /route/exposure?open=1|0`: opens or closes the sheet under the card's terrain line (a tap on it); like the GET.
 * T209, the start time ([io.github.jasondorjeshort.dystopo.app.routing.RouteBestStart]; computed once per plan, never
 * stored): `POST /route` and `GET /route` gain `bestStart` (waits up to 10 s; the sweep of a 10 km route takes longer on a
 * phone, so poll): `state` `ready|computing|noRoute|mode|noData|error`, the card's `line`, `ms`, `temperature` (`tempC`
 * at the route's lowest point and its `source` `station|synthetic|noStation|stale|noHeight`), `now` and `clockOffsetMs`
 * (`POST /nav/shade` `at=` and `tempC=` apply), and as `devtool shade --best-start` prints them `aim` `shade|sun`, `kind`
 * `pick|current|deadline|none|any|noDay`, `pick`, `current`, `tomorrow`, the window (`from`, `to`), `walkMin`, `deadline`
 * (T218: the turn-back clock's at the end: `kind`, `at`, `terrain`, `byTerrain`), `marginMin`, `latestStart`, `rule`, `table`
 * (each start: `start`, `shadeFraction`, `sunFraction`, the minutes in each light, `deadlineMet`, `pass`
 * `grid|refine|current|latest`) and `stats` (`starts`, `rays`, `msPerStart`, `readMs`, `marchMs`, `rereads`).
 */
object RouteRoutes {
    fun handle(app: DystopoApp, r: Request): Response? {
        io.github.jasondorjeshort.dystopo.app.trips.TripRoutes.handle(app, r)?.let { return it } // T60: /routes (trips)
        if (r.path != "/route" && !r.path.startsWith("/route/")) return null
        longRoutes(app, r)?.let { return it } // T448
        return when (r.method to r.path) {
            "POST" to "/route" -> {
                val (fromLat, fromLon) = latLon(r.query["from"]) ?: return bad("from=lat,lon required")
                val (toLat, toLon) = latLon(r.query["to"]) ?: return bad("to=lat,lon required")
                val mode = r.query["mode"]?.let { TravelMode.of(it) ?: return bad("mode must be ${TravelMode.labels}") } ?: RouteSession.newRouteMode() // T263: the activity's
                // T276: the kind a tap on Walk or Hike would hold; without it the planner guesses (on foot).
                val kind = r.query["kind"]?.let { TripKind.of(it) ?: return bad("kind must be everyday or backcountry") }
                if (kind != null && mode != TravelMode.HIKE) return bad("kind= is for mode=hike (Walk or Hike); the other modes have their own kind")
                RouteSession.newRoute(kind)
                val wait = r.query["wait"]?.toLongOrNull()?.coerceIn(0, 300_000) ?: RouteSession.WAIT_MS
                r.query["overlayMinKm"]?.toDoubleOrNull()?.let { RoutePlanner.overlayMinM = it * 1000 } // T281: kept until changed
                val t0 = System.nanoTime()
                val result = try {
                    RouteSession.plan(fromLat, fromLon, toLat, toLon, mode, r.query["name"] ?: "Route", wait)
                } catch (e: RoutePlanner.NotReady) {
                    // T149: a build the heap guard refused is a 409 with the card's sentence, not a "try again" 503.
                    if (e.state?.status == "refused") return refused(app)
                    return Response.json(mapOf("error" to "graph_not_ready", "graph" to RoutePlanner.json(app)), 503)
                }
                val ms = (System.nanoTime() - t0) / 1_000_000
                when (result) {
                    is RouteResult.Found -> Response.json(linkedMapOf("planMs" to ms, "card" to RouteSession.cardJson(), "route" to RouteSession.routeJson(result.plan, r.query["profile"] == "1"), "graph" to RoutePlanner.json(app),
                        "water" to io.github.jasondorjeshort.dystopo.app.routing.RouteWater.json(result.plan.route.points, waterOpen(app, false)), // T187
                        "range" to PaceSettings.rangeJson(result.plan), "pastEffort" to pastEffort(result.plan), // T184; T276
                        "exposure" to io.github.jasondorjeshort.dystopo.app.routing.RouteExposure.json(result.plan.route.points, result.plan.mode, exposureOpen(app)), // T195
                        "bestStart" to io.github.jasondorjeshort.dystopo.app.routing.RouteBestStart.json(result.plan))) // T209
                    is RouteResult.Failed -> Response.json(result.json() + mapOf("planMs" to ms), 422)
                }
            }
            "GET" to "/route" -> {
                val state = current(app, r.query["profile"] == "1", r.query["wait"]?.toLongOrNull()?.coerceIn(0, 60_000) ?: 10_000)
                // T290: the drive's cost table, only when asked (it prices the route again; the plan paid nothing for it).
                Response.json(if (r.query["breakdown"] == "1") state + ("breakdown" to RoutePlanner.breakdownJson(RouteSession.plan)) else state)
            }
            "POST" to "/route/details" -> { // T278: the Trip details row, as a tap on it
                val open = when (r.query["open"]) { "1", "true" -> true; "0", "false" -> false; else -> return bad("open=1|0 required") }
                app.map.onMain { io.github.jasondorjeshort.dystopo.app.routing.TripDetails.setOpen(open) }
                Response.json(io.github.jasondorjeshort.dystopo.app.routing.TripDetails.json())
            }
            "POST" to "/route/card" -> { // T479: the card's More and Less (expanded or compact)
                val open = when (r.query["expanded"]) { "1", "true" -> true; "0", "false" -> false; else -> return bad("expanded=1|0 required") }
                app.map.onMain { io.github.jasondorjeshort.dystopo.app.routing.RouteCardUi.expanded = open; if (!open) RouteSession.directionsOpen = false }
                Response.json(io.github.jasondorjeshort.dystopo.app.routing.RouteCardUi.json())
            }
            "POST" to "/route/more" -> { // T217: the card's three-dot overflow
                val open = when (r.query["open"]) { "1", "true" -> true; "0", "false" -> false; else -> return bad("open=1|0 required") }
                app.map.onMain { RouteSession.moreOpen = open }
                Response.json(RouteSession.cardJson())
            }
            "POST" to "/route/savename" -> { // T423: the card's Save and its name field
                val name = r.query["name"]
                val open = r.query["open"]
                if (name == null && open !in listOf("1", "0")) return bad("open=1|0 or name= required")
                val ok = app.map.onMain {
                    val p = RouteSession.plan?.takeIf { RouteSession.phase == "route" } ?: return@onMain false
                    when {
                        name != null -> io.github.jasondorjeshort.dystopo.app.routing.RouteSaveUiState.save(p, name)
                        open == "1" -> io.github.jasondorjeshort.dystopo.app.routing.RouteSaveUiState.open(p, RouteSession.from, RouteSession.to)
                        else -> io.github.jasondorjeshort.dystopo.app.routing.RouteSaveUiState.close()
                    }
                    true
                }
                if (!ok) return Response.json(mapOf("error" to "no route on the card"), 409)
                Response.json(RouteSession.cardJson())
            }
            "POST" to "/route/lines" -> { // T217: holds the water and terrain computations, to see the card's working state
                val ms = r.query["holdMs"]?.toLongOrNull()?.takeIf { it in 0..60_000 } ?: return bad("holdMs=0..60000 required")
                io.github.jasondorjeshort.dystopo.app.routing.LineState.holdMs = ms
                Response.json(mapOf("holdMs" to ms))
            }
"GET" to "/route/water", "POST" to "/route/water" -> water(app, r) // T187
            "GET" to "/route/exposure", "POST" to "/route/exposure" -> exposure(app, r) // T195
            "GET" to "/route/status" -> Response.json(roadsStatus(app, RoutePlanner.json(app) ?: mapOf("error" to "active pack has no vector archive")) + ("pieces" to io.github.jasondorjeshort.dystopo.app.routing.RoutePieces.json())) // T432: never null now; T434: `roads`; T578a: `pieces`
            "POST" to "/route/build" -> {
                if (r.query["roads"] == "1") return roadsBuild(app, r) // T434
                // T149: answers once the build is admitted, refused or failed (at most 30 s); force=1 skips the heap guard.
                val s = RoutePlanner.ensure(app, rebuild = true, force = r.query["force"] == "1") ?: return Response.json(mapOf("error" to "active pack has no vector archive"))
                RoutePlanner.awaitDecision(s, 30_000)
                if (s.status == "refused") refused(app) else Response.json(s.json())
            }
            "POST" to "/route/areas/reset" -> { // T432: the area graphs and discs are made again by the next route
                val deleted = io.github.jasondorjeshort.dystopo.app.routing.AreaRouting.forgetAll(if (r.query["files"] == "1") app else null)
                Response.json(io.github.jasondorjeshort.dystopo.app.routing.AreaRouting.json() + ("deletedFiles" to deleted))
            }
            "POST" to "/route/guard" -> { // T149: the heap guard's limit for tests
                if (r.query["clear"] == "1") RoutePlanner.guardMaxBytes = null
                r.query["maxBytes"]?.let { v -> RoutePlanner.guardMaxBytes = v.toLongOrNull()?.takeIf { it >= 0 } ?: return bad("maxBytes must be a whole number of bytes, 0 or more") }
                Response.json(RoutePlanner.guardJson(app, measure = true))
            }
            "POST" to "/route/longpress" -> {
                val lat = r.query["lat"]?.toDoubleOrNull() ?: return bad("lat and lon required")
                val lon = r.query["lon"]?.toDoubleOrNull() ?: return bad("lat and lon required")
                app.map.onMain { RouteSession.longPress(lat, lon) }
                Response.json(RouteSession.json())
            }
            "POST" to "/route/to" -> { // T114: Route to here
                val lat = r.query["lat"]?.toDoubleOrNull()?.takeIf { it in -90.0..90.0 } ?: return bad("lat and lon required")
                val lon = r.query["lon"]?.toDoubleOrNull()?.takeIf { it in -180.0..180.0 } ?: return bad("lat and lon required")
                val mode = r.query["mode"]?.let { TravelMode.of(it) ?: return bad("mode must be ${TravelMode.labels}") }
                RouteSession.routeTo(lat, lon, wait = r.query["wait"] == "1", travel = mode)
                app.map.onMain { } // the UI updates posted by the plan have run
                Response.json(current(app, r.query["profile"] == "1"))
            }
            "POST" to "/route/from" -> { // T114: the From line's Change and its choices
                r.query["open"]?.let { o -> app.map.onMain { RouteSession.fromOpen = o == "1" && RouteSession.fromChoices().isNotEmpty() } }
                val choice = r.query["choice"]
                if (choice != null) {
                    if (choice !in listOf("here", "map", "swap")) return bad("choice must be here, map or swap")
                    if (choice !in RouteSession.fromChoices()) return Response.json(mapOf("error" to "the card does not offer $choice now", "ui" to RouteSession.json()), 409)
                    val wait = r.query["wait"] == "1"
                    when (choice) {
                        "here" -> RouteSession.fromHere(wait)
                        "map" -> app.map.onMain { RouteSession.chooseOnMap() }
                        else -> RouteSession.swap(wait)
                    }
                }
                app.map.onMain { }
                Response.json(current(app, r.query["profile"] == "1"))
            }
            "POST" to "/route/mode" -> {
                // T276: `chip=` taps a chip as the card does (Walk and Hike hold their kind); `mode=` changes the mode alone.
                val chip = r.query["chip"]?.let { c -> RouteChip.entries.firstOrNull { it.key == c } ?: return bad("chip must be ${RouteChip.entries.joinToString("|") { it.key }}") }
                if (chip != null) RouteSession.tapChip(chip, wait = true)
                else RouteSession.changeMode(TravelMode.of(r.query["mode"]) ?: return bad("mode must be ${TravelMode.labels}, or chip="), wait = true)
                app.map.onMain { } // T49: the UI updates posted by the plan have run
                Response.json(current(app, r.query["profile"] == "1"))
            }
            "POST" to "/route/save" -> {
                val f = RouteSession.save(r.query["name"]) ?: return Response.json(mapOf("error" to "no route"), 404)
                Response.json(mapOf("file" to f.path, "bytes" to f.length(), "saved" to RoutePlanner.saved(app).size))
            }
            "POST" to "/route/export" -> {
                val f = RouteSession.exportGpx() ?: return Response.json(mapOf("error" to "no route"), 404)
                Response.json(mapOf("file" to f.path, "bytes" to f.length()))
            }
            "GET" to "/route/saved" -> Response.json(mapOf("dir" to RoutePlanner.routesDir(app).path, "routes" to RoutePlanner.saved(app)))
            "GET" to "/route/gpx" -> {
                // T137: `track=1&kmh=<n>` is the route as a timed track for `POST /location/replay`; the plain path is unchanged.
                val track = r.query["track"]?.let { it == "1" || it == "true" } ?: false
                val kmh = if (!track) null else r.query["kmh"]?.toDoubleOrNull()?.takeIf { it > 0 && it <= TimedTrack.MAX_KMH }
                    ?: return bad("track=1 needs kmh=<speed in km/h>, above 0 and at most ${TimedTrack.MAX_KMH.toInt()}")
                val p = RouteSession.plan ?: return Response.json(mapOf("error" to "no route"), 404)
                val body = if (kmh != null) TimedTrack.gpx(p.route, kmh, System.currentTimeMillis() / 1000 * 1000) else RoutePlanner.gpx(p.route)
                Response(200, "application/gpx+xml; charset=utf-8", body.toByteArray())
            }
            "POST" to "/route/import/pick" -> { // T65: the Routes list's Import (system file picker)
                app.map.onMain {
                    io.github.jasondorjeshort.dystopo.app.trips.Trips.listOpen = true
                    io.github.jasondorjeshort.dystopo.app.routing.RouteImportPicker.requests++
                }
                Response.json(io.github.jasondorjeshort.dystopo.app.routing.RouteImportPicker.json())
            }
            "GET" to "/route/import" -> Response.json(io.github.jasondorjeshort.dystopo.app.routing.RouteImportPicker.json())
            "POST" to "/route/clear" -> {
                // T65: also closes the route editor, so a kept route's line goes too (the route stays in the trip store).
                val closed = io.github.jasondorjeshort.dystopo.app.trips.Trips.editingId
                app.map.onMain { RouteSession.clear(); io.github.jasondorjeshort.dystopo.app.trips.Trips.close() }
                Response.json(RouteSession.json() + mapOf("closedTrip" to closed))
            }
            else -> Response.notFound()
        }
    }

    private fun current(app: DystopoApp, profile: Boolean, waitMs: Long = 10_000): Map<String, Any?> = linkedMapOf(
        "card" to RouteSession.cardJson(), // T217: first, so it says what the card shows at the request, before the waits below
        "ui" to RouteSession.json(),
        "route" to RouteSession.plan?.let { RouteSession.routeJson(it, profile) },
        "failure" to RouteSession.failure?.json(),
        "graph" to RoutePlanner.json(app),
        "water" to io.github.jasondorjeshort.dystopo.app.routing.RouteWater.json(RouteSession.plan?.route?.points, waterOpen(app, false), waitMs), // T187
        "range" to PaceSettings.rangeJson(RouteSession.plan), "pastEffort" to pastEffort(RouteSession.plan, waitMs), // T184; T276
        "exposure" to io.github.jasondorjeshort.dystopo.app.routing.RouteExposure.json(RouteSession.plan?.route?.points, RouteSession.plan?.mode, exposureOpen(app), waitMs), // T195
        "bestStart" to io.github.jasondorjeshort.dystopo.app.routing.RouteBestStart.json(RouteSession.plan, waitMs), // T209
        "tripDetails" to io.github.jasondorjeshort.dystopo.app.routing.TripDetails.json(), // T278: after the waits above, so its summary has their answers
    )

    /** T276: `pastEffort`, not computed for the session's everyday route (`state` `everyday`). */
    private fun pastEffort(plan: io.github.jasondorjeshort.dystopo.routing.PlannedRoute?, waitMs: Long = 10_000): Map<String, Any?>? =
        if (plan != null && RouteSession.isEveryday(plan.route.points)) linkedMapOf("state" to "everyday") else PaceSettings.pastEffortJson(plan, waitMs)

    /** T195: `GET|POST /route/exposure[?open=1|0]`: the terrain of the route on the map. */
    private fun exposure(app: DystopoApp, r: Request): Response {
        val plan = RouteSession.plan ?: return Response.json(mapOf("error" to "no route"), 404)
        if (r.method == "POST") {
            val open = when (r.query["open"]) { "1", "true" -> true; "0", "false" -> false; else -> return bad("open=1|0 required") }
            app.map.onMain { io.github.jasondorjeshort.dystopo.app.routing.ExposureUi.routeOpen = open }
        }
        return Response.json(io.github.jasondorjeshort.dystopo.app.routing.RouteExposure.json(plan.route.points, plan.mode, exposureOpen(app)))
    }

    private fun exposureOpen(app: DystopoApp): Boolean =
        runCatching { app.map.onMain { io.github.jasondorjeshort.dystopo.app.routing.ExposureUi.routeOpen } }.getOrDefault(false)

    /** T187: `GET|POST /route/water[?trip=1][&open=1|0]`: the water of the route on the map or of the trip being edited. */
    private fun water(app: DystopoApp, r: Request): Response {
        val trip = r.query["trip"] == "1"
        val points = (if (trip) io.github.jasondorjeshort.dystopo.app.trips.Trips.editing?.path?.points else RouteSession.plan?.route?.points)
            ?: return Response.json(mapOf("error" to if (trip) "no trip open" else "no route"), 404)
        if (r.method == "POST") {
            val open = when (r.query["open"]) { "1", "true" -> true; "0", "false" -> false; else -> return bad("open=1|0 required") }
            app.map.onMain { if (trip) io.github.jasondorjeshort.dystopo.app.routing.WaterUi.tripOpen = open else io.github.jasondorjeshort.dystopo.app.routing.WaterUi.routeOpen = open }
        }
        return Response.json(io.github.jasondorjeshort.dystopo.app.routing.RouteWater.json(points, waterOpen(app, trip)) + mapOf("of" to if (trip) "trip" else "route"))
    }

    private fun waterOpen(app: DystopoApp, trip: Boolean): Boolean =
        runCatching { app.map.onMain { if (trip) io.github.jasondorjeshort.dystopo.app.routing.WaterUi.tripOpen else io.github.jasondorjeshort.dystopo.app.routing.WaterUi.routeOpen } }.getOrDefault(false)

    private fun latLon(s: String?): Pair<Double, Double>? {
        val p = s?.split(',')?.map { it.trim().toDoubleOrNull() } ?: return null
        val lat = p.getOrNull(0) ?: return null
        val lon = p.getOrNull(1) ?: return null
        if (p.size != 2 || lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        return lat to lon
    }

    private fun bad(message: String) = Response.json(mapOf("error" to message), 400)

    /** T149: the heap guard refused the graph build: 409 with the route card's sentence and the graph state (`guard`). */
    private fun refused(app: DystopoApp) =
        Response.json(linkedMapOf("error" to "graph_refused", "message" to io.github.jasondorjeshort.dystopo.app.routing.GRAPH_TOO_LARGE, "graph" to RoutePlanner.json(app)), 409)
}

/**
 * T137: a route as a timed track (pure; `TimedTrackTest`): its line resampled at one fix a second at a constant speed,
 * the first fix on the route's first point at [TimedTrack.of]'s `startMs`, each next one `kmh / 3.6` metres further
 * along the line (great-circle distance, linear between the route's points, heights interpolated where both ends have
 * one), and the last fix on the route's last point (less than a second after the one before it). Replayed through
 * `POST /location/replay` it drives navigation at that speed; the route's own GPX has no times, and replayed bare it
 * moved a whole route segment a second. Replaces `tools/android-battery.py`'s own resampling.
 */
object TimedTrack {
    const val MAX_KMH = 300.0

    fun of(points: List<io.github.jasondorjeshort.dystopo.model.RoutePoint>, kmh: Double, startMs: Long): List<io.github.jasondorjeshort.dystopo.model.TrackPoint> {
        require(kmh > 0) { "kmh must be above 0" }
        if (points.isEmpty()) return emptyList()
        val step = kmh / 3.6
        val out = ArrayList<io.github.jasondorjeshort.dystopo.model.TrackPoint>()
        fun add(lat: Double, lon: Double, ele: Double?, ms: Long) { out += io.github.jasondorjeshort.dystopo.model.TrackPoint(lat, lon, ele, ms) }
        val first = points.first()
        add(first.lat, first.lon, first.ele, startMs)
        var along = 0.0 // metres from the start to segment a's start
        var next = step // metres from the start of the next fix
        for (i in 1 until points.size) {
            val a = points[i - 1]
            val b = points[i]
            val d = io.github.jasondorjeshort.dystopo.gpx.TrackStats.distanceM(a.lat, a.lon, b.lat, b.lon)
            while (d > 0 && next <= along + d) {
                val t = (next - along) / d
                val ele = if (a.ele != null && b.ele != null) a.ele!! + (b.ele!! - a.ele!!) * t else null
                add(a.lat + (b.lat - a.lat) * t, a.lon + (b.lon - a.lon) * t, ele, startMs + out.size * 1000L)
                next += step
            }
            along += d
        }
        val last = points.last()
        val lastFix = out.last()
        if (points.size > 1 && (lastFix.lat != last.lat || lastFix.lon != last.lon)) {
            val restS = (along - (next - step)) / step // the part of a second the last stretch takes
            add(last.lat, last.lon, last.ele, lastFix.time!! + kotlin.math.max(1L, Math.round(restS * 1000)))
        }
        return out
    }

    /**
     * The timed track as GPX 1.1, one line per fix with coordinates to 7 decimals (1 cm) and heights to 0.1 m: about 100
     * bytes a fix, so a track fits the loopback server's 1 MiB request body (`POST /location/replay`) up to about 10,000
     * fixes, 2.8 hours (the Paradise to Sunrise drive at 40 km/h is about 7,400). Written through
     * [io.github.jasondorjeshort.dystopo.gpx.Gpx.write], pretty-printed, it took 158 bytes a fix and the drive was refused
     * with a 413.
     */
    fun gpx(route: io.github.jasondorjeshort.dystopo.model.Route, kmh: Double, startMs: Long): String {
        val pts = of(route.points, kmh, startMs)
        val speed = if (kmh % 1.0 == 0.0) kmh.toInt().toString() else kmh.toString()
        val sb = StringBuilder(256 + pts.size * 104)
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        sb.append("<gpx version=\"1.1\" creator=\"").append(io.github.jasondorjeshort.dystopo.gpx.Gpx.CREATOR).append("\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n")
        sb.append("<trk><name>").append(xml(route.name)).append("</name><desc>Timed at ").append(speed).append(" km/h, one fix a second</desc>")
        route.type?.let { sb.append("<type>").append(xml(it)).append("</type>") }
        sb.append("<trkseg>\n")
        for (p in pts) {
            sb.append("<trkpt lat=\"").append(fixed(p.lat, 7)).append("\" lon=\"").append(fixed(p.lon, 7)).append("\">")
            p.ele?.let { sb.append("<ele>").append(fixed(it, 1)).append("</ele>") }
            sb.append("<time>").append(io.github.jasondorjeshort.dystopo.gpx.GpxFormat.formatTime(p.time!!)).append("</time></trkpt>\n")
        }
        sb.append("</trkseg></trk></gpx>\n")
        return sb.toString()
    }

    /**
     * T146: the timed track as a [io.github.jasondorjeshort.dystopo.model.Track] for `POST /location/replay?route=current`,
     * the same fixes as [gpx] without the text (coordinates unrounded), so a replay of any length needs no request body.
     */
    fun track(route: io.github.jasondorjeshort.dystopo.model.Route, kmh: Double, startMs: Long): io.github.jasondorjeshort.dystopo.model.Track =
        io.github.jasondorjeshort.dystopo.model.Track(
            id = "timed-route", name = route.name,
            segments = listOf(io.github.jasondorjeshort.dystopo.model.TrackSegment(of(route.points, kmh, startMs))),
            type = route.type,
        )

    private fun fixed(v: Double, decimals: Int): String =
        java.math.BigDecimal(v).setScale(decimals, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()

    private fun xml(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
}

// T434 (ADR 0073, layer B): `GET /route/status` `roads` and `POST /route/build?roads=1` (the object comment).
private fun roadsStatus(app: DystopoApp, status: Map<String, Any?>): Map<String, Any?> =
    LinkedHashMap(status).apply {
        this["build"] = runCatching { io.github.jasondorjeshort.dystopo.app.routing.AreaRouting.buildJson(app) }.getOrElse { mapOf("error" to it.message) } // T473
        this["roads"] = runCatching {
            io.github.jasondorjeshort.dystopo.app.routing.AreaRouting.Roads.status(app).json() + io.github.jasondorjeshort.dystopo.app.routing.AreaRouting.Roads.json()
        }.getOrElse { mapOf("error" to it.message) }
    }

private fun roadsBuild(app: DystopoApp, r: Request): Response {
    val roads = io.github.jasondorjeshort.dystopo.app.routing.AreaRouting.Roads
    val wait = r.query["wait"]?.toLongOrNull()?.coerceIn(0, 600_000) ?: 120_000
    val s = roads.ensure(app, rebuild = r.query["rebuild"] == "1", force = r.query["force"] == "1")
        ?: return Response.json(mapOf("error" to "roads_missing", "roads" to roads.status(app).json()), 404)
    s.finished.await(wait, java.util.concurrent.TimeUnit.MILLISECONDS)
    val body = roads.status(app).json() + roads.json()
    return if (s.status == "refused") Response.json(mapOf("error" to "roads_refused") + body, 409) else Response.json(body)
}
// end T434

// T448 (ADR 0073, the phone's long routes): `POST /route/tryagain` and `POST /route/roads/get` (the object comment).
private fun longRoutes(app: DystopoApp, r: Request): Response? = when (r.method to r.path) {
    "POST" to "/route/tryagain" -> {
        val wait = r.query["wait"] == "1"
        if (!RouteSession.canTryAgain()) Response.json(mapOf("error" to "the card offers no Try again now", "card" to RouteSession.cardJson()), 409)
        else {
            RouteSession.tryAgain(wait)
            Response.json(linkedMapOf("card" to RouteSession.cardJson(), "ui" to RouteSession.json(), "failure" to RouteSession.failure?.json(),
                "route" to RouteSession.plan?.let { RouteSession.routeJson(it, false) }))
        }
    }
    "POST" to "/route/roads/get" -> Response.json(RouteSession.getRoads() + ("card" to RouteSession.cardJson()))
    "POST" to "/route/planasdrive" -> { // T465: the failure card's "Plan as a drive"
        if (!io.github.jasondorjeshort.dystopo.app.routing.LongRoutes.offersDrive(RouteSession.mode, RouteSession.failure)) {
            Response.json(mapOf("error" to "the card offers no Plan as a drive now", "card" to RouteSession.cardJson()), 409)
        } else {
            RouteSession.tapChip(RouteChip.DRIVE, wait = true)
            app.map.onMain { }
            Response.json(linkedMapOf("card" to RouteSession.cardJson(), "ui" to RouteSession.json(), "failure" to RouteSession.failure?.json(),
                "route" to RouteSession.plan?.let { RouteSession.routeJson(it, false) }))
        }
    }
    else -> null
}
// end T448
