# Changelog

One line per merged task, newest first, grouped by release (the Phase 0 log in [docs/PLANNING.md](docs/PLANNING.md) has the measurements and findings behind each line; task goals are in [docs/TASKS.md](docs/TASKS.md)). Releases are tag-driven drafts published by hand after verification (CLAUDE.md › Publishing); alphas ship on GitHub Releases.

## Unreleased

### 2027-01-02

- T639: No "needs an offline map" above results, and the start report has the system's times [two small bugs]
- T638: A "the source has none" note does not hide a real tile [a bug, finding of 2026-12-29]

### 2027-01-01

- T625: A changed shape fetches only the new ground
- T624: A summit in view is listed even where the finer tile leaves it out
- T634: Shareable areas: the proposal [design only; the building is a later wave]

## v0.1.62-alpha (2026-12-31)

### 2026-12-31

- T635: A cut-off phone keeps its maps, and packs-full fills until Android rests [the closing sweep's reds, 2026-12-31]
- T636: The areas steps and AreaStandingTest read true [the closing sweep's reds, 2026-12-31]

### 2026-12-30

- T591: The tools and docs follow
- T590b: The first-start card stays after a failed download
- T578e: A drive between two maps finds its way with few pieces built
- T590: Pack rows, pack graphs and pack indexes go
- T589: The region build, the main-map choice, "Use on this phone" and "Download from a link" go
- T587b: A search finds the same over a converted map [from T587's verification, 2026-12-29; before the alpha]

### 2026-12-29

- T587: The packs on the phone become areas (the irreversible step)
- T583b: A refresh fetches only what changed
- T586: Maps from another phone are areas
- T620: Routes and search do not wait for a whole unfinished area [a bug, found in T618, 2026-12-29; before the last alpha]
- T622: The Panorama's "List view" button goes [the owner, 2026-12-29; small, before v0.1.62-alpha]
- T621: The areas steps do not depend on the week's public map [a tool's bug, found in T619, 2026-12-29; before the closing sweep and any run of an areas step]
- T619: The size and the taps an area is said to need are near what it takes [a bug, the owner on v0.1.61-alpha, 2026-12-28; before the last alpha]
- T618: Offline maps shows its rows at once [a bug, the owner on v0.1.61-alpha, 2026-12-28; before the last alpha]

### 2026-12-28

- T585: A file you open becomes an area

## v0.1.61-alpha (2026-12-28)

### 2026-12-28

- T617: An area counted anew keeps its "Routes: ready" [`upgrade` of 2026-12-28; before the block alpha]
- T616: `upgrade` allows the heading's size its small change too [its run of 2026-12-28; before the block alpha]
- T612: The start with many blocks, measured, and its two slower stages [the sweep of 2026-12-27; before the block alpha]

### 2026-12-27

- T614: A route refused for want of memory says again what to do [a step back from v0.1.60, the reruns of 2026-12-27; before the block alpha]
- T615: An area's size is true once its map has moved into blocks [the release build's upgrade run of 2026-12-27; before the block alpha]
- T613: A drive that ends where no major road reaches is made again [a step back from v0.1.60, the sweep of 2026-12-27; before the chain's merge]
- T611: An area on an offline map asks for nothing the map has, and counts itself by what it asks [the sweep of 2026-12-27]
- T583a: Ready pieces from the server
- T578d: A long route across two maps asks for the pieces it meets
- T576: The list, Remove and Storage say what is true
- T575: Edit shape
- T574: The editor as the one entrance (ADR 0089 item 12)
- T573c: Trips, reads ahead, roads rows and peak names through the reconciler
- T573b: The public host's grant (item 9)
- T573a: The reconciler, and only releases delete (ADR 0089 items 6 and 7; build step 8)
- T572b: What today's areas hold moves into blocks (second half)
- T572a: Downloads commit blocks (build step 7, first half)
- T610: The sweep is ready for the block alpha

### 2026-12-26

- T572d: One rule for the elevation at a point (from T569; taken out of T572a on 2026-12-25)
- T609: A place at an area's edge stays found beside a deeper area (from T580)
- T578c: A route planned no more than it must, and a card that says what the app does
- T568: Contours, shade and the cliff side on the pick

### 2026-12-25

- T578b: Pieces on use, and long drives over them
- T607: Debug APKs from CI (2026-12-25)
- T606: The home site behind a proxy on another machine, open to the LAN [the owner, 2026-12-25; not a wave 61 task]
- T580: Search by shards over the pick (takes the places of T458 and T565c)
- T569: The sky views on the pick
- T602: A view is drawn once, not three times [a bug, T600's tours, 2026-12-24]

### 2026-12-24

- T605: The server image's build fetches its libraries once [a bug, 2026-12-24: two red runs in an afternoon]
- T567: The features that ignore areas (ADR 0089, Context)
- T578a: Routes over pieces on the phone (closes finding 2026-12-21; with T578b in T457's place)
- T603: CI's image job does not depend on the extract host [a bug, 2026-12-24: three red runs in a day]
- T600: A map cut to a box keeps its trails to its edge [the coordinator, 2026-12-24: T565b's report and review]
- T565b: One pick for the map and elevation (ADR 0089 item 5)
- T601: Lake names at middle zooms on public tiles [a bug, the triage of 2026-12-24]
- T599: A tile made in an instant is not stuck in the server's memory [the coordinator, 2026-12-24: a chance red read]

### 2026-12-23

- T598: The server notices a new public map by itself [the coordinator, 2026-12-23: T581's review]
- T581: The server says what changed (ADR 0089 item 10; step 12)
- T565a: One door to a held tile (`HeldReader`; a pure move)
- T582: The server's ready routing pieces
- T593: The other saves that delete first, and the tile index's fold (T592's follow-up; wave 60's finding)
- T584: The unpacker (ADR 0089 items 4 and 8; step 13)
- T571: Room to work: a pure move, the sweep part and the figures before
- T597: A server that could not read a region's outline once asks again [the coordinator, 2026-12-23]
- T596: The graph build joins a way at a z11 border it leaves cut today [the coordinator, 2026-12-23]
- T570: The block file and its store (ADR 0089 item 4)
- T564: A stored tile knows its schema, a server its name (ADR 0089 item 2 as corrected)
- T595: CI on `main` is green again, and a red one is seen [the coordinator, 2026-12-23]
- T577: The routing piece: its key, and many of them read as one map (ADR 0089 item 11; step 10)
- T594: The closing sweep of wave 60: two steps red at normal text size, and a sweep left at double size [the coordinator, 2026-12-23]

## v0.1.60-alpha (2026-12-23)

### 2026-12-22

- T557: upgrade's `survived` loses the track recorded at the install (wave 59's close) [W59R]
- T592: A map or the area list is never lost to a failed rename (bug, found 2026-12-22)
- T534: The sky views' first second shows old data (idea 2026-12-02)
- T563: The pure core: wanted, blocks, the pick, releases (ADR 0089 items 3, 5, 6, 7)
- T554: The render queue renders a tile twice under load (wave 59's close) [W59R]
- T562: Small faults in the test and log tools [coordinator, 2026-12-22]
- T541: A route fit in landscape honours the card's side (T518's follow-up)
- T543: `LocalLifecycleOwner` deprecation (T494's follow-up)
- T542: `POST /horizon?viewFrom=` 404s for online-sourced peaks (T510's follow-up)
- T533: P2b: the height control and `FL` parsing (with T499's sun line)
- T539: Flights crowd the map near a busy airport (idea 2026-12-02)
- T556: update's `real-api` names a private repository (wave 59's close) [W59R]
- T559: Routing after the v0.1.59 upgrade: a rebuild that stops at Home, a route lost at the build's end, an OOM (issue #39) [owner, 2026-12-21]
- T560: The verify script runs a task's own steps (ADR 0088) [coordinator, 2026-12-21]
- T532: P2a: the Panorama and the Sky list at the height, measured (no control)
- T540: A cut update download is retried (T511's follow-up)
- T538: The trip card header runs under the top row at font 2 (idea 2026-12-13)
- T561: The hook tests run in parts [coordinator, 2026-12-21]
- T536: A network position ends a GPS gap every 20 s (idea 2026-12-13)

### 2026-12-21

- T531: P1b: the model and flights at a chosen point, the place line, `/viewlocation` (with the rename)
- T535: The sky plot says when no satellite is heard (idea 2026-12-02)
- T530: P1a: the feed-neutral request rule, time and distance, the holds and the header budget (with the chore)
- T558: A hung emulator boot is caught in minutes and recovered (finding 2026-12-21) [owner, 2026-12-21]
- T537: A long press on the readout bar does nothing (idea 2026-12-03)
- T555: features-sky's ceiling counts its emulator restarts (wave 59's close) [W59R]

## v0.1.59-alpha (2026-12-20)

### 2026-12-20

- T552: The Navigation card's water line meets 4.5:1 (from the closing sweep `sweep-20261220-w59`; before the release)
- T551: Water only where it is seen: the narrow-water lookup and ocean on rock (from T547's report; before the release)
- T547: Water: viewpoints, the sweep step, the shared ramp (the idea's pass 3; after T548)
- T548: Water on the phone: the setting and its rows (the idea's pass 2, settings half; after T526 and T546) [R3-5, R3-7]
- T546: Water on the phone: both views drawn, the debug routes (the idea's pass 2, drawing half; after T545) [R3-7]
- T526: A Busy roads setting for bike and foot (the idea's Plan item 3; after T525)
- T545: Water, `shared`: the class grid, span capture, the class table (the idea's pass 1; after T529 and T544)
- T525: Bike and foot weights: the fix (idea 2026-12-10, its Plan items 1, 2, 4, 5; after T524)
- T550: The PC's load, measured: a sampler and a launch gate in place of the fixed lane count (the owner, 2026-12-19; beside the lanes)
- T529: Panorama: a peak's name slides off the edge instead of vanishing (the owner on v0.1.58-alpha, 2026-12-19)

### 2026-12-19

- T528: The sweep's time limits follow the record (the queued "After T486", time half; record-based only)
- T549: Things to test this release reach the owner: `docs/operator/`, the notes' `to-test` block, the push (the owner, 2026-12-19; built beside wave 59, tied to none of its lanes)
- T544: Water: the proposal squaring visible spans with ADR 0080's rows (no Gradle; run from D60)
- T527: Hotfix: panning with no pack under the view starts hundreds of threads (issues #36, #37, #38; the owner's crash on v0.1.57-alpha)
- T524: Roads cut at a tile border join (finding 2026-12-14; the owner's report on v0.1.57-alpha)

## v0.1.58-alpha (2026-12-19)

### 2026-12-19

- T523: The `maplibre` ceiling on this PC follows the cost T508 moved (added 2026-12-19; the closing sweep's red)
- T522: The startup `tracking` stage grew this wave (added 2026-12-19; the closing sweep's red)
- T521: The sky-names check reads a layout one frame late as unexplained (added 2026-12-19; the closing sweep's red)

### 2026-12-18

- T509: Startup: the named read leaves the main thread (the startup disk read, the fix half; after T495's naming run)
- T515: Peak names: Fewer / Normal / More (the setting; split from T514 by the critic; after T514 and T503)
- T514: Stable peak names in the sky views: the rule (idea 2026-12-02; the owner's add, 2026-12-14: "put it on the board for wave 58"; the setting split out as T515 by the critic)
- T520: The verify `check` step outlives the tool tests (added 2026-12-18; blocks T514's, T515's and T509's verifies)

### 2026-12-17

- T507: The summit log, second half: the Summits list (after T506)
- T506: The summit log, first half: the matcher and the index (idea 2026-12-11; the owner: "We should definitely build our own summit log.")
- T504: A loop from here, pass 1 (idea 2026-12-11; after T502)
- T517: The compact route card shows Clear (idea 2026-12-15; the owner's alpha report; added 2026-12-15; after T502)
- T519: Reroute from here: a button on the off-route banner (the reroute idea's first pass; the owner's alpha report; added 2026-12-15; after T516 and T518)
- T502: The route card names the trail's grade (idea 2026-12-11)

### 2026-12-16

- T518: In landscape the navigation card keeps to the start side (idea 2026-12-15; the owner's alpha report; added 2026-12-15)
- T516: The drive navigation card's time follows the plan, not a flat 45 km/h (idea 2026-12-15; the owner's alpha report; added 2026-12-15)
- T510: The current view marked on the map: a locator that follows the place the sky views look from (the owner's add, 2026-12-13; after T499 merges)
- T508: A restarted download keeps its notification: a user-initiated transfer job (idea 2026-12-11; a bug)

### 2026-12-15

- T505: Open with Dystopo (idea 2026-12-11)
- T499: Flights and the sun below you, and a grayed button says why (idea 2026-12-07)
- T503: Search in Settings (idea 2026-12-11)
- T511: The network and update parts red only inside a full sweep: the bisect and the fix (the owner, 2026-12-13: "Release now", the red left for this wave; after T492 and T498; its runs with the PC alone)
- T500: The "1x" button: zoom to the camera's arc (ADR 0083 pass 0; after T497)

### 2026-12-14

- T498: The sweep's fixes from wave 55's close (idea 2026-12-11; after T492)
- T497: The live camera under the Panorama, with the freeze (ADR 0083 pass 1)
- T492: The sweep's emulator stop on the host's headroom, and a reboot between steps (the owner, 2026-12-13: "Adaptive stop"; the queued "After T486")
- T513: The route-build count dip, the tool side (finding 2026-12-13; split from T508 by the paste's critic; lane A, early)
- T495: Startup: each launch saves the StrictMode frames (the startup disk read, the tool half; the owner, 2026-12-13: "Next wave is fine")
- T494: CameraX 1.4.2 to 1.5.3 (ADR 0083 pass 0a)
- T493: The Horizon's heading in landscape: the remap sign (the compass audit, 2026-12-13)
- T496: The TileCache await test under load, and the hooks test's ceiling (a chore)
- T512: The changes sheet loads within its time (the coordinator, 2026-12-13; a chore)
- T491: The a11y baseline settled on main (wave 57's follow-ups; a chore)

## v0.1.57-alpha (2026-12-13)

### 2026-12-13

- T490: Two sweep steps brought up to wave 57's screens (added 2026-12-13 by the coordinator, from the closing sweep)
- T489: The features-routes download poll waits through a resumable partial (added 2026-12-13 by the coordinator, before the closing sweep)
- T480: The route card says which road it avoided (idea 2026-12-10)
- T485: The route-planning screen, second half: the readout steps aside and Fit frames the free map (idea 2026-12-10)
- T479: The route-planning screen leaves the map visible: the column folds, the card opens compact (idea 2026-12-10, first half)
- T478: What the app is doing, said in a release build (idea 2026-12-10)

### 2026-12-12

- T488: The features parts' ceilings on this PC (added 2026-12-12 by the coordinator, from T470's verification)
- T470: Settings is a screen, opened from a gear on every view (the owner, 2026-12-06; idea 2026-11-22, the views as equal tabs, its Answer)
- T477: Each input's clock checked at arrival; the fault names its source (idea 2026-12-10)
- T476: Drive directions name the road (idea 2026-12-10, way b)
- T484: The bike route that climbs a pass, pinned as a test (idea 2026-12-10, its Answer)
- T486: The emulator's growth measured step by step, and each part's time against the last sweep (the owner, 2026-12-11; the first half of a split)

### 2026-12-11

- T487: The launch budget tracks each stage's mean and standard deviation (the owner, 2026-12-11)
- T475: "Download around" hidden for a place the phone already holds (idea 2026-12-07)
- T473: The route network is built under the download's notification (the owner, 2026-12-10; ADR 0071)
- T481: A sweep that is red only for a new product fault (the owner, 2026-12-09)
- T474: Verification in two steps: a runner that waits once, a judge that reads (the owner, 2026-12-09 and 2026-12-10)
- T482: The release notes' known limits kept short (idea 2026-12-10; a chore)
- T483: The a11y baseline's gone entries struck (T443d's follow-up; a chore)

## v0.1.56-alpha (2026-12-09)

### 2026-12-09

- T443d: Keep offline maps up to date: the two settings, the day's counter, the opening's refresh (ADR 0060 as amended)
- T443c: Staleness per cell, on the phone (ADR 0060, S1; T443h's phone half)
- T444c: The store swap: wants on the phone, the area-shaped view (the specification's pass 2)

### 2026-12-08

- T471: The volume keys zoom the map, as a setting (the owner, 2026-12-07; idea 2026-12-07, glove mode)
- T469: A chosen summit in the Panorama, and "View from here", stand on the top (finding 2026-11-29, Next 2's leftovers)
- T472: One held area routes in full detail end to end: its graph built by partitions, read on demand (the owner's report on v0.1.55, 2026-12-07)

### 2026-12-07

- T468: The peak-mark tie: a near summit keeps its mark, a hidden peak behind it is hidden (the owner's report, 2026-12-05; finding 2026-12-02, Addendum)

## v0.1.55-alpha (2026-12-07)

### 2026-12-07

- T467: The closing sweep's two-maps red: a download's `inPacks` and the Panorama's sources (wave 55's closing sweep)

### 2026-12-06

- T443j: The ledger's first build on a large store (ADR 0071; T443b's split, the critic's objection 4)
- T443b: The ledger on the phone: the walk by cell, failures, resume as wanted minus present (ADR 0060, build step 3)
- T464: A download's byte count kept across a resume; a download stopped at the cap continues on its tap (ADR 0074's amendment of 2026-12-05)
- T460: The search shard planner, pure (T458's pure part; ADR 0079 item 6 as T459 settles it)
- T466: Whole cells: a want asks every cell its cover reaches whole, at the deepest depth asked (ADR 0079's amendment after T456)
- T465: A long drive from inside a large area fails after about 20 s with the end-disc line (the owner's report on v0.1.54, 2026-12-05)

### 2026-12-05

- T454: The closing sweep's harness: restore after a stop, the memory trace, per-PC startup budgets (wave 54's closing sweep)
- T456: ADR 0049 C: the routing graph built one z11 partition at a time, in `shared` and the devtool
- T462: The editor's rules, pure (T445's, T445b's and T447b's pure parts)
- T454b: Two `features-sky` step fixes: the peaks-tiles window, sky-agree's fields (wave 54's closing sweep)
- T461: What an act fetches, pure: a pack's subtraction per cell and the cap by the difference (T444d's and T444g's pure parts)
- T443i: The store-wide download ranker, pure (ADR 0060's order as amended 2026-12-05)
- T463: `HeldHere.Want` becomes `Ask` (the specification's §1; a chore-sized task)
- T443h: Versions per cell and the per-cell holding rule, pure (T443c's pure part; ADR 0060, S1)
- T455: The range cache: a length check, a visible legacy drop (wave 54's closing sweep)
- T459: Proposal: the partition is the cell; graph and search shared across wants (ADR 0079 item 6; for T457, T458, T460)
- T444h: The want's pure code meets wave 54's rows; the v0.1.54 fixture (the specification's pass 1, corrected)
- T443g: The walk by cell and resume as wanted minus present, pure (T443b's pure part; ADR 0060, build step 3)
- T454c: The parts map's rules for wave 55's folders and `roads-fitness` (T436's follow-up)
- T446b: The computed rank and the footprint gate (ADR 0079, items 9 and 10)
- T450: A pack's resume never sends a weak tag (ADR 0060, build step 6, first half)

## v0.1.54-alpha (2026-12-05)

### 2026-12-04

- T448: B on the phone: the dashes, the card, saved trips and navigation (ADR 0073, task 4, second half)
- T453: features-sky after the one resolver: `viewshed`, `peaks-online`, `sky-agree` (added 2026-12-03 from T437's verification)
- T449: The Roads level in the area picker (ADR 0075)
- T435: The joined search on B, in shared and devtool (ADR 0073, task 4, first half)
- T434: The roads rows and the B file (ADR 0073, task 2)
- T447: Named regions as masks: the states (ADR 0079, item 11)
- T446c: The footprints of the growing sources (ADR 0079, item 8)
- T420: Proposal: the map draped over the land in the Panorama, major roads first
- T436: A sweep fitness line for B (ADR 0073, task 5)

### 2026-12-03

- T446: Elevation sources as data: the fields, the mask, the three fixed footprints (ADR 0079, item 8 as amended 2026-12-03)
- T444: The pure want: the record, the asks, the union, the import (ADR 0079, items 1 to 4; the specification's pass 1)
- T437: Peak marks on the drawn skyline; summits not stepped over (finding 2026-12-02-peak-marks-float-above-the-drawn-skyline)
- T433: Layer B's builder: the coarse mode and `devtool route --coarse` (ADR 0073, task 1)
- T443: Cells: the key, the masks, the ledger's format (ADR 0060, build step 3, the pure part; ADR 0079, item 2)
- T451: Specification: the want record, its id, its store and what a peer is served (ADR 0079, items 1 to 4; the critic's objection 5)
- T442: Measurements for bulk map data without a central server (ADR 0079, out of scope's trigger; proposal 0079 part 3)
- T439: Place search reads the map viewed earlier (the tile cache) too (ADR 0077; T430's question)
- T452: `merge-log.py` reads a lettered task id
- T441: The release check's `drive` step runs the drive it was written for, or says it cannot
- T440: A cold start with an update check in flight does not crash (finding 2026-12-02-updater-state-read-before-it-exists-crashes-a-cold-start)
- T430: One source resolver for elevation and names, the same range, and the `/agree` cross-check (ADR 0077, decisions 3 to 5)

## v0.1.53-alpha (2026-12-03)

### 2026-12-03

- T438: The v0.1.53 sweep's two reds: the download-retry step and twelve new a11y findings; the stalled diff

### 2026-12-02

- T432: Routes inside a tile area: layer A per area and end discs (ADR 0073, task 3, taken first)
- T431: Flights: one show switch for every view and a toggle on the map; Settings rows live; a sweep step for settings shown twice (ADR 0078)
- T429: One position for every view: newest fix wins, a network fix used and named (ADR 0077, decision 2)
- T428: Idle Gradle and Kotlin daemons exit after ten minutes
- T427: The `peaks-tiles` step accepts the map viewed earlier beside the area (T425's test follow-up)
- T423: Name a track while recording it; name a route as you save it

## v0.1.52-alpha (2026-12-02)

### 2026-12-02

- T426: The Panorama always wide: its long side horizontal whatever the rotation lock
- T425: The Horizon view and Panorama offline outside downloaded areas: elevation and names from the map viewed earlier
- T424: The Horizon view draws the land below 0° (and the look-down view above it); no white flash when it turns over
- T421: Offline maps: "Your areas", then "Downloaded by the app" listing everything the phone holds by itself (ADR 0075)
- T422: A saved track or route picked from the list: the map fits it; "Zoom to track" on its card

## v0.1.51-alpha (2026-12-02)

### 2026-12-01

- T419: Towns and cities named in the Horizon view, the look-down view and the Panorama
- T418: No notice while the map draws; over a blank view one line, "No offline map here · Offline maps"
- T417: A large area in direct mode downloads in parts, each started by a tap (ADR 0074)
- T416: Update tapped while the map tiles are counted waits and starts by itself

## v0.1.50-alpha (2026-12-01)

### 2026-12-01

- T415: The Horizon view and the Panorama never blank while you move; their sweeps paced
- T413: A large area whose earlier run stopped updates its elevation only
- T414: No "Download this area" inside an area held at full detail; a far search point's offer named and clearable

## v0.1.49-alpha (2026-12-01)

### 2026-12-01

- T411: The closing sweep's two reds from wave 52: the fix's faint dot named, the look-down frame inside a public area

### 2026-11-30

- T408: The Horizon view turned over: looking down from the air
- T409: The phone's own fix moved up to now when flying

## v0.1.48-alpha (2026-11-30)

### 2026-11-30

- T407: A large area's Update: elevation only, no blocked queue, detail lowered in place
- T406: An area being updated says "Updating", not "Update available"
- T405: Hotfix: search's index runs out of memory since v0.1.47-alpha
- T410: The emulator wait test reads its own cap

## v0.1.47-alpha (2026-11-30)

### 2026-11-29

- T403: Peak names from the online map, kept as an offline download
- T404: Map views draw coarse first and sharpen to z14 behind
- T398: Direct mode's elevation reaches z14, and the elevation credit names its sources
- T396: The viewshed names peaks where the Horizon view does, reads online elevation, and stands on a named point
- T399: A long press on a waypoint offers Rename and Delete
- T400: The release's check of the draft is one sweep run
- T397: A chosen viewpoint on a summit stands on its top
- T401: A map from changed files to sweep parts: the verifier's sweep and the gate after a fix

## v0.1.46-alpha (2026-11-28)

### 2026-11-28

- T395: The long press's composed elevation pyramid starts at the point's zoom and allocates a gigabyte

## v0.1.45-alpha (2026-11-28)

### 2026-11-28

- T394: The device tour's second run loses its forward, and one retry does not recover
- T393: The update offer never shows on the map since the launch stages wait for the first frame
- T391: The closing sweep's three red assertions: a refresh that upgrades nothing, a route's reason inside a tiles-only area, a terrain read's error offline
- T392: Four launch stages over their ceilings

### 2026-11-27

- T378: Peak names inside a downloaded area: the Horizon view, the Panorama and the List
- T380: Keep tracks and routes as GPX files in a folder you pick
- T388: A coordinate format setting
- T387: No launch stage works at a start without a screen
- T383: A long press names every mark the map draws
- T382: A first launch with no map takes a fix that comes after four seconds
- T386: Change a saved area's detail and keep its shape
- T385: A GPS fix with a wrong time no longer restarts the readout
- T390: The tile cache's walk resumes after a kill, and one change no longer costs a whole walk
- T381: The map's layout holds at the largest font, and the activity picker lies over nothing
- T377: Search inside a downloaded area, from its tiles
- T384: The glance view says GPS is searching, and shows the position
- T379: The tile cache's index walk: none without a screen

### 2026-11-26

- T375: The emulator script waits for a free slot
- T376: Work already launched can be resumed at the hold
- T389: The glance view's lines hold their place; a log of the GPS clock (the branch `task/gps-clock-log`)
- T365: A recorder for flight polls, and the error of a guessed position measured from it

## v0.1.44-alpha (2026-11-26)

### 2026-11-25

- T373: The a11y part's other lines that come and go: the stale-recording screen, the route screens' moved lines
- T358: The point readers take the lookup: the readout, the pressure card, the route tools
- T360: The coverage panel under the status chip
- T357: The join at a map's edge, cell by cell
- T359: The coverage readers take the lookup: the chip, the Download offer, search
- T372: The glance screen's a11y finding that comes and goes
- T366: Offline maps' outlines coloured by detail, with a second cue and a key
- T368: The network where it is finer, behind what the phone holds
- T369: The cap on a direct-mode download, and a trip's corridor by a tap

### 2026-11-24

- T370: Flight tracking's rows move from Map options to Data and storage
- T371: The bar's measure never settles at font 2.0: the interface freezes
- T364: Flights: "Show flights" for the map, and nothing runs while nothing shows them
- T356: Everything the phone holds, ranked by depth: the tile paths and the downloads
- T361: "Show first" becomes "Start here"
- T355: Direct mode's requests inside the public vector source's terms: four at once for downloads, a named app, the registry
- T363: Why a value on the bar is a dash, a "?" or dimmed: a mark on the bar, the reason in the glance view
- T354: The lookup and the order: depth first, one function for what the phone holds
- T362: The readout's elevation holds through a jump and does not blink

## v0.1.43-alpha (2026-11-24)

### 2026-11-24

- T353: Wave 47's closing sweep fixes

### 2026-11-23

- T341: Why a view is sparse, as a route; then the empty map between the world overview and the maps
- T351: The Panorama's lens fills the window, its overlays placed by one rule
- T344: The Panorama's pane becomes the List view, the switch's fourth segment
- T343: The Download card says what the phone already holds there, and the chip and the button follow one rule
- T348: A recording left for days no longer reads as active with a turn-back warning
- T347: The launch's `map.attach` gives back what each wave added
- T342: Turn an offline map off without deleting it
- T352: The Horizon view's peaks step past a map with none, and a map that does not open says so
- T350: A proposal: one "what does the phone hold here?" lookup for every reader
- T340: The Horizon view and the Panorama read terrain one way: the finest map, a coarser one where it ends, then the online source
- T346: A zoom label by the scale bar, as an option
- T345: The tools' tests run with check
- T339: One fixture of two overlapping maps for the emulator, and a sweep part that reads what the phone says on it
- T349: The coordinator's tools: news from `main` before a push, and a worktree removed by one script

## v0.1.42-alpha (2026-11-22)

### 2026-11-22

- T338: The launch budget's `mapview` ceiling raised to 138 ms (the host slower; no merge the cause)
- T331: The Panorama's heading correction, the weak-compass line, the arrow as a sign, and the sweep's steps
- T337: A pressure unit setting, millibar by default, apart from feet and metres
- T334: "Can I see it from here?": one line on the long-press card
- T333: A note while recording when the GPS signal stays unusually weak
- T330: The Panorama follows the phone: the sensor, the steering setting and its button
- T332: The no-map messages ask whether the phone holds a map: found by reproduction, then one rule
- T329: The Panorama's lens rolls and looks anywhere: the phone's attitude, its filter and the heading correction in `shared`
- T335: The sweep's diff step cannot be silent, and a launch check reads only its own launch

## v0.1.41-alpha (2026-11-22)

### 2026-11-22

- T336: The sweep's Panorama step takes the target's bearing from the app's own row, not from a number
- T327: The Panorama's other layers, a list row that turns the view, and the edge arrow
- T326: The Panorama view on the phone: the third segment, the lens plot, drag, tilt and zoom
- T328: A launch crash keeps its stack, and the start-up walker that throws is found
- T325: The Horizon view's pane becomes parts two views can host, and its Close button goes

### 2026-11-21

- T324: The Panorama's scene in `shared`: what the lens draws, the aim and the arithmetic of its gestures

## v0.1.40-alpha (2026-11-21)

### 2026-11-21

- T321: A peak's "View from here", and the switch opens the Horizon view at the map's selected place
- T323: The first-run card keeps its filled action whole: the readout yields first
- T320: The first-run card takes its place among the map's controls
- T322: The Panorama view, pass one: names placed through a projection, the lens view, and devtool `panorama`
- T319: The sweep's two checks: screen names against its frames, and the a11y baseline matched by label

## v0.1.39-alpha (2026-11-21)

### 2026-11-21

- T318: The sweep's a11y findings after wave 43
- T317: The sky from a long-pressed point, and a line saying where the Horizon view stands
- T316: Flight refresh of 2 and 3 minutes, and height above the ground on the card
- T315: The Map | Horizon switch in the same place in every view

## v0.1.38-alpha (2026-11-21)

### 2026-11-21

- T314: Flight route lines: the path before the app saw the plane, and a setting for which flights show them

## v0.1.37-alpha (2026-11-21)

### 2026-11-21

- T313: The sweep's drive step (a duplicate helper name in android-ui.py)
- T311 round 3: Routes for flights near their airports (arriving and departing aircraft; flight numbers with leading zeros or a letter)
- T312 round 2: Flights in the Horizon view at large text and sideways; names clear of the compass letters; the toggles on one row
- T311 round 2: The map's controls above the flight card; the card whole when sideways; the aircraft's kind on the card
- T311 follow-up: NOTICES.md credits the flight data sources

## v0.1.36-alpha (2026-11-20, preliminary)

### 2026-11-20

- T312: Flights in the Horizon view: aircraft at their bearing and elevation angle
- T311: Flights on the map: live aircraft with origin and destination

## v0.1.35-alpha (2026-11-20)

### 2026-11-20

- T310: The sweep's Horizon step and the switch under the first-run card
- T309: A Map | Horizon button on the map, and the closest peaks first on the rim

## v0.1.34-alpha (2026-11-20)

### 2026-11-19

- T308: The Horizon view: the square sky, layer toggles for Satellites, Peaks and Sun

## v0.1.33-alpha (2026-11-19)

### 2026-11-19

- T307: The GPS view: satellites, the terrain's horizon and "Check my GPS"

### 2026-11-18

- T306: The startup budget set again from the spread of identical code
- T305: The red parts of the 2026-11-18 sweep: `device-tour`, `startup`, `diagnostics`, `update`
- T304: The phone parts over wireless debugging: a failed adb read is not a change

### 2026-11-17

- T303: The owner's phone in the sweep, pass one: a debug package of its own and `-Phone <serial>`

## v0.1.32-alpha (2026-11-17)

### 2026-11-16

- T301: Report a problem > Send diagnostics: after the file is saved, Share sends it to an app you pick, and Open GitHub issue starts an issue with the file's summary (version, phone, memory, the last starts) for you to attach the file to
- T302: "Report recent stats" replaces "Report the last start": the median of the recent starts against the limits the app is tested against, the map tile store, offline maps by state and the app's memory use, with no names, tracks or locations
- T300: Tooling: the sweep's drive step puts back the setting and the map it changed, and the accessibility check pins the navigation screen's state
- T295: Tooling: every phone screenshot of the sweep names the public area it shows, and the before-and-after sheet leaves out any that is outside them
- T299: Tooling: the sweep's Mont Blanc routes run from a task's own copy, and the test phone starts with an altitude
- T293: Tooling: one script signs the sweep's release builds; no copy of the release key is made
- T292: Tooling: a sweep part that fails because the test phone dropped runs once more, and every rerun is counted
- T294: Tooling: the accessibility baseline reads a size the same in kB and MB
- T296: Tooling: a task's checks run by script, in the sweep's order
- T298: Tooling: what each agent costs is recorded
- T297: Tooling: the release notes' fixed sections are written by a script

## v0.1.31-alpha (2026-11-16)

### 2026-11-16

- T289: Tooling: every release sweep plans the same 24 public routes and draws them before and after, so a route that moved between two releases shows on one sheet
- T288: Tooling: the release sweep opens the Plan drives for row, its help and a drive's route card under each of its three values; a screen name asked for first that matches no screenshot fails the sweep
- T291: devtool `route --profile` prices a finished drive as a speed profile (slowing for bends, turns and junctions, then regaining speed); no route changed. It showed the card's fuel saving on town drives to be overstated

### 2026-11-15

- T290: devtool `route --breakdown` explains a drive's cost edge by edge and turn by turn, against another way of planning if asked, and `--price` prices a GPX line the same way; no route changed
- T287: Tooling: every test emulator boots with a position on a public area, so no screenshot of the sweep shows a map elsewhere

## v0.1.30-alpha (2026-11-15)

### 2026-11-15

- T285: Drives can be planned for least fuel on the phone: Plan drives for has three values (Least time, Least fuel, Quicker planning), and the card of a least-fuel route says about how much fuel it saves against the least-time route and the minutes it adds
- T286: A least-fuel drive through a tunnel or over a bridge is priced on the straight grade between its two ends, not on the mountain above it or the valley below
- T284: Least fuel as a way to plan a drive (devtool `route --prefer fuel`, the server's `prefer=fuel`): a model of an average car that favours steady roads and fewer climbs and turns; every drive reports a fuel index for comparing routes
- T283: Turn costs know the driving side: where traffic keeps left, the turn across traffic is the right one
- T282: Drive routes pay for turns: a side road of the same speed reached by two left turns no longer beats the main road for being a few yards shorter; a drive's planned time counts the seconds its turns cost; a new setting, Plan drives for (Least time, Quicker planning)

### 2026-11-14

- T281: The drive search works on directed road segments, the base the turn costs stand on; no route changed

## v0.1.29-alpha (2026-11-14)

### 2026-11-14

- T280: The app no longer stalls for a few hundredths of a second early in its launch (it reserves room for its open files once, at the start); developer tooling: the sweep's launch and accessibility checks no longer depend on the time of day or on what an earlier part left behind

### 2026-11-13

- T270: Developer tooling: the sweep now checks every screen's controls for touch size, labels, overlap and text contrast at normal and largest text, against a recorded baseline; no control is under the 48 dp touch size, and the contrast and screen-reader findings are listed for later; nothing a user sees changes
- T279: A map tile left empty by a sudden power loss is no longer shown as a blank patch for ever: it is dropped and fetched again, and tiles are now written safely to storage before they count as saved
- T273: Developer tooling: the emulator script can save and load snapshots, and every boot waits for the guest's storage; the sweep keeps rebooting between parts (a load does not give all the memory back); nothing a user sees changes
- T268: The sweep times the app's launch stage by stage over a seeded store and fails when one runs over its ceiling
- T266: The app's launch is a declared list of stages, checked by a test and timed stage by stage (debug builds report it); nothing a user sees changes
- T263: The current activity is the app's mode: a chip on the map names it and opens the picker, a new route starts in its mode, and a new setting lets Record start at once without asking; the Record-as picker scrolls in landscape at large text
- T278: Trip details folded into one row on a backcountry route card; Walk or Hike kept with a saved trip and honoured when it is navigated; a bike route mostly on streets reads as everyday
- T267: The online tile store leaves the cache directory, so Android's Clear cache and a low-storage trim no longer take kept maps; kept tiles can no longer be evicted before the kept areas have loaded

## v0.1.28-alpha (2026-11-13)

### 2026-11-13

- T277: The track profile's Close is no longer covered on a phone whose window is not edge to edge; Close sits at the header's right edge, and a swipe down or Back closes the profile
- T276: An everyday route hides the backcountry lines: Walk beside Hike in the planner, chosen by how much of the route runs on streets

## v0.1.27-alpha (2026-11-11)

### 2026-11-11

- T275: The sweep's red parts: the overview's chip at z5 under a server, the tour's ceiling, the probe (first half, before the alpha)

### 2026-11-10

- T274: The world overview's water edge at the antimeridian (first half, before the sweep; small)
- T265: The whole world on one screen: tracks split at the seam, a Fit on both cards, zoom 1 (lane B, after T269, T264 and T262)
- T272: The manager's second pass, the notification's Pause and Finish, a waypoint as the return point (lane A, after T262)
- T269: A validator for the COG range-block cache (lane B, after T264; no emulator)
- T264: A bundled world overview, measured first (lane B, first)
- T262: The tracks and routes manager, and the vanished track (lane A, first)
- T271: The privacy scanner reads a diagnostic dump without false positives (alongside; no Gradle; small)

## v0.1.26-alpha (2026-11-10)

### 2026-11-10

- T257: The readout: course as a point and degrees, pressure when the phone has it, an extended readout (lane B, after T250)
- T256: "Line": the straight route follows the geodesic and works anywhere (lane A, after T255)

## v0.1.25-alpha (2026-11-10)

### 2026-11-10

- T258: Report a problem sends a diagnostic dump; a devtool command reads it (lane A, last)
- T255: Search and routes say why they find nothing where only tiles cover the map (lane B)
- T260: A gap in a recorded track is bridged with a dashed line (lane A, after T251 and T253; small)
- T254: Offline: a missing tile is cut from the nearest tile on the phone, never blank (lane B)
- T253: The recording panel: Hide, not X; Pause, then Finish (lane A, after T252 and T251)

### 2026-11-09

- T252: The turn-back card off by default, on with a tap, honest about its clock (lane A)
- T251: The recorded track in the air: one position on the map, the flagged fixes counted (lane B)
- T250: The barometer: Automatic, Always or Never; off in the air; a climb that says what it knows (lane A, after T248)
- T261: The device tour's cards step fails at font scale 2.0 in landscape on `main` (lane A, after T247; small; blocks the release)
- T249: The tile index kept on disk, and the walk made cheap (lane B; T242's follow-ups)
- T247: The update row's words and one quiet retry (lane A; small)
- T246: The verifier script (lane A, first)
- T248: One registry for the phone's settings (lane B, first; no visible change)
- T244: Proposal 0060: downloads as a synchronisation in cells (no Gradle; alongside)
- T245: Proposal 0061: the launch as a staged state machine in `shared` (no Gradle; alongside)
- T259: The before-and-after sheet (no Gradle; alongside)

## v0.1.24-alpha (2026-11-08)

### 2026-11-08

- T243: The long-press card's "Route to here" node sat above its drawing after T239 (the control tag's modifier order)
- T240: One check for Compose state made off the main thread
- T239: Layout B: the compass, the chips and the side columns read the rule

### 2026-11-07

- T241: Layout A2: the measuring node, and `GET /layout` read from it
- T238: Layout A1: ADR 0053's build step 2, the manifest's whole surface
- T237: ADR 0056 B2: the words
- T236: ADR 0056 B3: what the status chip says

## v0.1.23-alpha (2026-11-07)

### 2026-11-07

- T242: The online tile cache's index off the main thread and compact (the owner's startup freeze over a large cache)
- T235: ADR 0056 B1b: one list, one name
- T234: ADR 0056 B1a: the rows of one list

## v0.1.22-alpha (2026-11-07)

### 2026-11-07

- T229: The launch's first frame does not wait for the track database

## v0.1.21-alpha (2026-11-06)

### 2026-11-06

- T233: The sweep under the emulator guard
- T232: Gate labels from z15
- T230: Airport gate labels, a map option, and gate search
- T231: An emulator guard in the boot script
- T228: A trace of every start, reported through Report a problem

### 2026-11-05

- T227: Readable release stacks and a freeze's true length

## v0.1.20-alpha (2026-11-05)

### 2026-11-05

- T224: The map screen's layout, measured in one place: the pure rule, the route that sees every overlap, the chips kept off the credit line
- T226: A first-launch crash and taps that reach through a sheet
- T222: Downloads that say what happened and what to do next
- T221: Downloaded areas: a removal you can see, a country that opens on its land, the lines that were missing
- T220: First launch and the Share screen: one clear first choice, the code first

### 2026-11-04

- T219: Routes and tracks: named routes, a titled tracks sheet, files saved where the user picks, plain feedback
- T217: The planning card: one primary action, plain names, a quieter header, lines that say they are working
- T218: Clock times follow the phone's 12/24-hour setting; the turn-back speech and the start-time lines say what is true now
- T223: Settings and small strings: sentences that parse, round numbers, one toggle, technical details out of the way
- T225: Proposal: one name and one list for downloaded maps, and what the status chip says

## v0.1.19-alpha (2026-11-03)

### 2026-11-03

- T212: The cards at large font scales: the route card caps and scrolls, the warning card keeps off the scale bar and compass
- T213: Your tracks leave the mapped trail here: the divergence detector and its marker
- T216: The attested install identity, the phone half (ADR 0051, stage 1a: the Keystore key, the routes, the cross-phone check), launched when T211 has merged
- T209: The best start time for a route: the start with the most terrain shade on a hot day, the most sun otherwise
- T210: The glance view: the readout's figures fill the screen in huge type
- T208: One definition of the shared controls, step 1: the map options' registry, the generated document and the first checks

### 2026-11-02

- T211: The attested install identity, the shared half (ADR 0051, stage 1a: the parser, the records, the policy, the verifier, `devtool attest`)
- T214: Proposal: bushwhacking, the grid A* cost model
- T215: Proposal: the dwell box, an area kept after you linger zoomed in

## v0.1.18-alpha (2026-11-02)

### 2026-11-02

- T207: Sweep finding: the pack-mode page at phone width has no scale bar
- T203: A position from the terrain when the GPS is gone: the live source on the phone
- T204: The readout's defects: the pressure-source jump, the stale-barometer gate, the strip at font scale 2.0
- T202: The shipped graph is there before the first route: the server builds every pack's missing graph at start and on refresh
- T206: One definition of the controls and settings across platforms: the inventory, the survey and proposal 0053
- T205: The site's follow-ups: `-HttpsPort`, a ports script, the page's title and credits, the layout line

### 2026-11-01

- T199: The home site: the installed server and a TLS proxy as Windows scheduled tasks that start with the PC
- T201: Hooks: `emulator-stop.js` leaves an emulator alone while the agent has background work; the sweep's small defects
- T200: The map as the front door: opens at the visitor's location, fits a phone

## v0.1.17-alpha (2026-11-01)

### 2026-11-01

- T196: After a storm warning: the quickest way off exposed ground (after T195 and T197)
- T197: One tap at a summit or sign calibrates the altimeter (after T192)
- T195: A route's terrain exposure: steep ground, aspects, ridge time

### 2026-10-31

- T191: Tools: the sweep's per-part timeout, bounded waits, the console-port wait
- T194: Shade along the route at the time you reach it (after T193)
- T192: The reviewer's defects at the close of wave 23, and two card follow-ups (first; before T195 and T197)
- T190: Emulators: a lock with a cap, and close on done (first; the owner's priority)
- T193: The turn-back deadline from the terrain sunset at the route's end
- T198: A trip report page after a recording

## v0.1.16-alpha (2026-10-31)

### 2026-10-31

- T189: ADR 0049's B: the routing graph ships with a server-built pack
- T184: The arrival time as a range, and "you did this trail in" (after T187)
- T183: The phone's printed sheet (after T167)
- T182: The viewshed: what can I see from here, and the peaks in view (after T181; its phone files after T188)
- T187: Water along the route on the phone (after T179 and T180)
- T185: Tools: the empty screenshot capture, the merge-log refusal, the forward loss (after T176)

### 2026-10-30

- T178: The storm warning from the barometer's trend (after T177)
- T188: Sun and shade on the phone: the chip, the slider, the point answer (after T181)
- T177: The readout bar: always drawn beside the scale, elevation and climb side by side
- T180: The way back on a recording: the clock on screen, the trailhead, and the retrace fix
- T181: Sun and shade on the terrain in `shared`: the horizon sweep, the cast shadow, the point answer
- T176: The position button zooms, and grows to two or three controls
- T179: Water along a route in `shared`: the crossings, their class from the terrain, and the truth table
- T186: Proposal: the phone-to-phone transport between signed copies (positions, condition notes, breadcrumbs, pressure)

## v0.1.15-alpha (2026-10-30)

### 2026-10-30

- T175: Sweep leftovers 16: the crow route 500, the Record-as picker in the release-realism script, NOTICES (added at the close, 2026-10-30)
- T173: The sea-level pressure from public weather stations (after T161)
- T161: The readout on the phone (after T160 and T172)
- T172: The activity picker, the profile rows, the diagnostics rows, the exemption prompt (after T159)
- T163: The turn-around clock (when an emulator slot frees)
- T164: Route times fitted to your own tracks (after T171)
- T170: Sweep and tooling leftovers 15, and the small follow-ups of wave 21
- T159: Recording on the phone: the GPS stays on, the notification, the watchdog, the restart (after T158 and T162)
- T174: The drainage layer in the OSM archive (after T165, when the wave has room)
- T160: The live readout estimator in `shared` (after T158)
- T171: The track smoother and the stop cut (after T158)
- T166: Terrain-matched position without GPS: the measurement
- T167: The printed map sheet: devtool and the live viewer
- T162: The open view: the most recent of the last fix, the saved view and the pack's view; the `MapViewport` start-up crash
- T169: Proposal: the routing graph shipped with a pack, and the streaming build
- T165: Streams from the DEM: the algorithm and the devtool
- T158: The recorder core in `shared`: accuracy kept, gaps as data, activity profiles
- T168: Closed waves move out of the board: the rules (step A)

### 2026-10-28

- T157: A middle detail tier: elevation to z13 with vector to z14 (after T153)

## v0.1.14-alpha (2026-10-28)

### 2026-10-28

- T154: Sweep and tooling leftovers 14

### 2026-10-27

- T155: DEM tiles whose online fetch failed are answered again
- T153: The top "Download this region" button through the size-first card (after T152)
- T156: Interrupted area downloads survive the background and the process: the WorkManager chain (after T151)
- T151: Interrupted area downloads: the cursor, the repair at start and the cheap check (after T152)
- T152: Downloads past the heap limit: an estimate instead of nothing, the walk as rows, the download proceeds
- T150: The app rests in the background: the location listener, the polling loops, the activity stack, StrictMode in debug builds
- T149: No whole-pack graph or search build behind a download or at launch, and a graph build bounded by the heap

### 2026-10-26

- T148: The issue link stops asking for a paste that repeats the body

## v0.1.13-alpha (2026-10-26)

Offline areas can now be picked three ways: a country from a bundled list (Natural Earth boundaries, grouped by continent with a filter box, each country's size measured on the phone and opened at less detail unless full detail fits the budget), a disc around a point ("Keep offline around here" from the long-press menu or a search result, with presets and a radius), or a shape drawn on the map (corners added by tap, dragged, removed by a long press, with Undo), each ending in a summary that gives the size first with "Less detail" one tap away. Under the hood areas are polygons with a tile cover, a per-ring limit and a manifest version that older builds decline politely. Every build gains a Diagnostics row (heap, memory, trims, the previous process's exit reason, Copy report through a scrubber that removes locations) and Report a problem (crashes, freezes and kills kept on the phone, the last five, opened as a GitHub issue with locations removed). The UI thread no longer waits on a lock: two freezes after saving a view as a pack are gone, a watchdog in every build writes one dump per freeze, and a stalled map tile is refreshed without a reload. Navigation card chips lay out in the card's own pass, and a route can be replayed at a set speed for tests. Tooling: the sweep's both-units part by default, a build lock for parallel emulator starts, the memory probe's fallback levels.

### 2026-10-25

- T142: The area picker, first pass (second half; after T140 and T141 merge)
- T145: Crashes, freezes and kills kept on the phone and filed as a GitHub issue (second half; after T143 and T144 merge)
- T146: Phone follow-ups of wave 19: the chips and the replay
- T143: The Diagnostics row: heap and memory on every build, and the report scrubber
- T140: Polygon areas: the kind, the cover, the readers, the server and the phone's plan
- T144: The UI thread never waits: the freeze after saving a pack, a watchdog, and the OSM refresh
- T147: Tooling leftover sweep 13
- T141: The bundled country set from Natural Earth

## v0.1.12-alpha (2026-10-24)

The app asks Android for a large heap (192 MB to 576 MB on the API 35 emulator), so the phone's own rendering of an unseen place no longer waits on memory: cold views at zooms 8 to 11 went from 119 to 245 s to 84 to 138 s, and a memory-pressure trim also empties the decoded elevation blocks and the geoid memo. A roads-and-labels tile whose download stalled is fetched again after a short wait and drawn in place with no map reload. The navigation card gains a speaker button that mutes spoken directions for this navigation only and a notice with Dismiss when the phone has no text-to-speech engine or no English voice; the online indicator stays below the card while navigating. The Offline areas sheet opens over the trip editor without the trip card showing through, the trip corridor width is synced between phones, an edit during a corridor download cancels the old download first, and a raised pinned budget builds a corridor that was refused. Tooling: a route exported as a timed track for replays and the battery script, the update check's fixtures follow the build under test, a two-phone both-units part in the sweep.

### 2026-10-24

- T138: The memory follow-ups of T127, and the stalled online tile
- T137: Navigation card follow-ups, and a timed track from the route
- T139: Tooling leftover sweep 12
- T136: Offline areas and trip corridor follow-ups

## v0.1.11-alpha (2026-10-24)

Spoken turn directions, off by default: with the setting on, the phone says each turn once as the navigation card shows it, in your units, through the phone's own voice. Every saved or planned trip keeps a 1 km corridor offline around it by default (a setting from off to 10 km), counted against the pinned budget. The navigation card's header shrinks to its icon's height, the scale bar stays below the card and is measured on its own row under tilt, and the debug UI routes answer 503 in the background. The phone's own rendering with no server is admitted by the free heap and its caches are trimmed on memory pressure, so a cold view after a long session no longer runs out of memory (slower at zooms 8 to 11; a larger heap is a follow-up). A battery script measures tracking, navigation and an idle map per scenario on a real phone. Decided: stops and reroute (ADR 0040), polygon areas in the manifest (ADR 0041), uploading tracks to OpenStreetMap (ADR 0042, proposed). Tooling: the update check's tag follows the build, a two-emulator both-units check, the carry-back push policy, and the device tour's direct step honest with a server.

### 2026-10-23

- T135: Wave 18 sweep fix: the direct step with a server (#22)
- T133: Proposal 0041: polygon areas in the manifest (#15)
- T126: Spoken turn directions (#19)
- T127: The direct view out of memory after a full tour (#21)
- T134: Proposal 0042: OpenStreetMap trace upload (#14)
- T128: Android layout follow-ups of waves 14 to 17, and the background UI routes (#18)
- T130: An automatic corridor around every saved and planned route (#17)
- T131: Battery measurement on a real phone (#16)
- T129: Tooling leftover sweep 11, and the pending carry-backs (#20)
- T132: Proposal 0040: stops and reroute (#13)

## v0.1.10-alpha (2026-10-21)

Help pop-ups place themselves beside their icon and shrink their text a step at a time rather than cover it, and the navigation card gains help icons and texts (the card, no GPS fix, off route); at large font scales the card keeps the turn text whole (smaller steps, up to three lines, whole-word wrapping) and follows the font scale up to 1.5; the route fit and the trip editor's fit clear the chips at the top. The base-map fetch gives up on a stalled host within seconds instead of 30 s a try, so a view whose base map is unreachable still shows hillshade and contours; debug routes that need the map answer 503 with a reason while the app is in the background; the phone keeps a request log (`GET /stats/requests`) that feeds `cache-replay`; trip routes answer only after the main thread has applied the change (a race that could name the wrong trip or lose an offline offer); the routes tour records the body of every failed answer. Process: every pushed commit carries the owner's identity and the push scan accepts attribution trailers and GitHub's web committer; the base updated to Hatchery f7f41af (the guard reads `git rebase --exec`, the scan's range is bounded by the remote, the base's records arrive under `docs/hatchery/`); the server manual notes how older browser trips gain directions on the phone; the docs' hike example matches the tour.

### 2026-10-21

- T122: Android layout: font scale 2.0, the nav bar's help icons, the fit paddings (#12)
- T124: Android leftover sweep 10 (#10)
- T123: Android: the online fetch stall guard, the background debug routes, the phone request log (#11)
- T125: Desktop, server and tooling leftover sweep 10 (#8)
- T121: Update from Hatchery to its current main, and the ownership map (#9)
- T120: The push scan: attribution trailers and GitHub's merge committer (#7)

## v0.1.9-alpha (2026-10-18)

Route to here from where the phone is: the long-press card offers Route to here (one tap, planned from the phone's fix in the last mode), Waypoint here and Route from here (the two-tap flow), and the route card names both ends with Go first, a Change menu for the start (Your location, Choose on map, Swap), the fix's age when it is old, a wait when there is no fix yet, and an offer to turn location on; turn directions gain "then" cues ("Head northeast, then bear left") derived at display time, so saved trips and older phones are unaffected; the browser's Trips box saves directions with a trip and the sync simulator round-trips a browser bundle; help pop-ups close what they opened, the Storage rows and the Data and storage subtitle get icons, placements read "Settings › ... › ..."; the scale bar hides when the chips leave no room; the pinned cache goes to 1 TB with a free-space warning; a route is in place before the planner answers, so the directions request right after planning no longer answers 404 (the sweep's one red line). Process: the ideas folder in the base's grammar and the `triage` skill, the guard lets a subagent integrate `main`, the path-anchor check covers the board and the planning record.

### 2026-10-18

- T119: The routing tour's directions line fails in the post-wave sweep (#6)
- T115: Android leftover sweep 9 (#5)
- T114: Route to here, from where the phone is (#4)
- T116: Desktop, server and tooling leftover sweep 9 (#3)
- T117: The guard lets a subagent integrate `main`, and the Hatchery carry-back (#2)
- T118: The ideas folder in the base's grammar, and the `triage` skill (#1)

## v0.1.8-alpha (2026-10-16)

Help pop-ups behind a question-mark icon on every Map options row, the Offline areas sheet, the Settings rows, the track bar and the long-press card; turn directions saved with a trip, so a trip synced to a phone with no map pack still navigates, and a crow mode (a straight line with bearing and elevation profile) in the devtool, the server, the browser and the phone; one cache budget over online tiles, contours and shading, and source data, with presets, floors and derived-first eviction, the rule chosen by replaying a server log; the drive no longer cuts the Sunrise Point hairpin, an unsaved route survives a font scale restart, the credit line keeps up with the view, the update offer asks during navigation and installs when it ends, the share gate counts wrong codes per phone, the recentre button hides when the chips leave no room, a hidden scale bar reads back nothing; the server answers a stalled request body with 408 and the soak counts unanswered requests; the browser's Trips box lists directions and offers crow; the sweep sheet fits one capture; the release ships no stale tour sheet. Process: a critic pass on every wave plan, the git guard ignores shell redirections, ADRs 0033 and 0034.

### 2026-10-16

- T109: Help pop-ups behind a question-mark icon (#114)
- T111: Desktop, server and tooling leftover sweep 8 (#115)
- T110: Android leftover sweep 8 (#112)
- T113: The git guard and a force push from a detached verifier worktree (#113)
- T112: One cache budget over the per-kind caps (#111)
- T108: Directions stored with a trip, a crow mode, and the routing follow-ups of T102 (#110)

## v0.1.7-alpha (2026-10-15)

Turn directions in hike, bike and drive, text first; the recentre button's north-up, free-rotate and facing modes with one orientation state for the app; a scale bar and miles with one decimal everywhere; avalanche and steepness slope shadings with a legend, on the phone, the server and the devtool; settings grouped by theme; offline areas from another source update, pinned tiles survive a cache clear, the cards report their edges and wrap at font scale 2.0; the share gate hardened; the demo page's Trips box, the browser's slope select and scale bar, joined curved Arabic labels; the shade tiles' hole over a pack edge with a dead server closed. Process: the poisoned build-cache entry understood and the app's main compiles uncached, the sweep sets the app's server and waits for a quiet emulator, the status line in exec form, no product names in user-visible text with a check in `check`, ADRs 0031 and 0032.

### 2026-10-15

- T106: Android leftover sweep 7 (#109)
- T105: Sweep, build and tooling follow-ups (#108)
- T100: The recentre button's three orientation modes (#104)
- T107: Desktop and server leftover sweep 7 (#105)
- T103: Settings in tabs (#107)
- T102: Turn directions in hike, bike and drive (#106)
- T104: Two slope shadings, the shade tiles' hole over a pack edge, no product names in user text (#103)
- T101: A scale bar, and miles above feet (#102)

## v0.1.6-alpha (2026-10-14)

A cold view from the phone's own sources within 15 s to contours, with every stage of it measured; pinned areas and route corridors keep their map across a source version change, and the Offline button shows the size first; waypoints anywhere and a recentre button; kept peers restored across restarts, whole replies over a slow path, and a sharer's code that kept peers cannot rotate; one drive time, a wide overlay level and robustness on long drives; font scale 2.0 without overlaps; contour lines over a pack when the set server is unreachable; a freshly installed build checks for updates at once. Process: an owner override for the usage gate, the hooks run from the project directory, the sweep's update part on the sheet, ADRs 0029 and 0030.

### 2026-10-14

- T98: The z8 contour miss in the device tour, again (#101)
- T99: The sweep's update part, its sheet, `steps.tsv`, and the hook paths (#100)
- T88: The 15 s cold view and the direct-source leftovers (#96)
- T95: Pinned tiles survive a source version change; the Offline button shows the size first (#99)
- T96: Kept peers never rotate the sharer's code; a bounded linger (#98)
- T97: Server and devtool doc follow-ups of T89 and T92 (#97)
- T91: Android leftover sweep 6 (#95)
- T92: Desktop and server leftover sweep 6 (#93)
- T90: Peer sources: kept across restarts, whole replies over a slow path (#94)
- T89: Routing leftovers: one drive time, the z8 overlay, robustness (#92)

### 2026-10-13

- T93: A recentre button (the trivial version) (#91)
- T94: Usage gate: an owner override file, here and in Hatchery (#90)

## v0.1.5-alpha (2026-10-13)

Drive mode to and between trailheads on packs built with road data; long drives across packs planned through the server and navigated offline after a corridor download; areas of interest (download a trip's corridor, pin it, prefetch ahead on the route); bounded caches with a Storage screen and content versions on online tiles; one phone serving its packs to others over the sealed share link; a cold view from the phone's own sources at a third of the bytes; the first-launch crash in the navigation overlay fixed; the z8 contour miss fixed. Process: CLAUDE.md is rules plus pointers, with references, findings, ADRs and skills.

### 2026-10-13

- T87: Wave 12 sweep leftovers (#87)
- T84: Hatchery alignment (#86)
- T78: Peer sources on a trip (#84)
- T86: First-launch crash in the navigation overlay (#85)
- T85: Contours from the hillshade zoom on the phone (T80 follow-ups) (#82)
- T77: Long-distance routing (#83)

### 2026-10-12

- T75: Areas of interest: manifests, corridors, pinning, prefetch (#81)
- T74: Cache coherence and storage budgets (#80)
- T73: Drive mode: to the trailhead and between trailheads (#79)

## v0.1.4-alpha (2026-10-11)

Built-in updates from the releases page (checksum and certificate verified, one tap); mobile data allowed by default, no Wi-Fi gates; alpha releases ship the universal APK only.

- T83: In-app updates from GitHub Releases (#78)

## v0.1.3-alpha (2026-10-11)

The phone reads the elevation sources itself (no server needed), the Android 8 to 10 location crash and the missing notification prompt fixed, tiled routing across pack borders, bundled fonts and icons, server metrics and limits, the release-realism sweep.

- T81: Release realism sweep (#77)
- T80: The phone reads the sources itself (no Dystopo server required) (#76)
- T82: Server soak and operations (#75)
- T76: Tiled routing graph and cross-pack routes (#74)

## v0.1.2-alpha (2026-10-10), the first published alpha

Everything from the start of the project to the first-run fix (T79), plus the app version now coming from the release tag (versionName is the tag, versionCode the commit count). `v0.1.0-alpha` and `v0.1.1-alpha` were tagged earlier the same day and never published: the first dead-ended on a fresh phone, the second still reported version 0.1.0.

### 2026-10-10

- T79: First run on a real phone (#73)
- T71: One-command sweeps (#72)
- T66: Desktop and server leftover sweep 5 (#70)
- T72: Sync over the internet: TLS, discovery and a public peer (#71)
- T65: Android leftover sweep 5 (#69)
- T70: Map quality sweep (#68)
- T69: Canada and New Zealand elevation (#67)
- T67: Users on the server and trip sharing (#66)
- T68: Route planning in the browser (#65)
- T63: Cold start and tile scheduling (#64)
- T57: Android leftover sweep 4 (#63)
- T61: Navigation mode (#61)
- T58: Desktop and server leftover sweep 4 (#62)
- T60: Trips: routes as first-class items (#60)
- T64: Outdoors profile for phone-built regions and larger server packs (#59)
- T59: Norway and Austria bare-earth elevation (#57)
- T62: Public release preparation (#58)
- Wave 9 sweeps on main (coordinator, no PR)
- T49: Android leftover sweep 3 (#54)
- T51: Sync hardening (#56)
- T53: Pack catalog on the phone (#53)
- T50: Desktop and server leftover sweep 3 (#55)
- T54: Phone-to-phone sync on a local network (#52)
- T55: Release build (#51)
- T52: Standalone server module (#49)
- T56: swissALTI3D elevation source (#50)
- Wave 8 sweeps on main (coordinator, no PR)
- T42: DEM decode speed (#48)
- T41: Android leftover sweep 2 (#45)
- T45: Offline route planning over the trail network (#46)
- T44: Sync core and simulator (#44)
- T46: Outdoors packs from the server via Overpass (#42)
- T47: Map options on the phone (#43)
- T48: Continuous integration (#47)
- T43: Desktop leftover sweep 2 (#41)
- Wave 7 sweeps on main (coordinator, no PR)
- T33: Android leftover sweep (#40)
- T38: Online mode on the phone (#39)
- T36: Sprite sheet, POI collision and contour label density (#38)
- T40: Tracks polish (#37)
- T28: Android tour and multi-emulator scripts (#31)
- T34: Desktop leftover sweep (#36)
- T35: Contour tracing speed and warm-up (#35)
- T39: Offline place search (#34)
- T37: Server pack build from live sources (#33)
- T32: Live world mode for the viewer (#32)
- T29: Region packs on the device (#26)
- T27: Debug screenshots, location puck, loopback server hardening (#25)
- T25: Labels on the device and text scale (#27)
- T31: Tracks on the phone (#28)
- T30: Attribution and sources on the device (#30)
- T26: Contour tile performance and cache identity (#29)

### 2026-10-09

- T10: Android shell (#24)
- T23: Leftover sweep (#22)
- T24: Tracks, waypoints and GPX (#23)
- T20a: Renderer style for the outdoors schema (#21)
- T19: Sources and formats sweep (#20)
- T20b: The browser demo reads the outdoors schema (#18)
- T21: Datums beyond CONUS (#19)
- T22: The lidar → 10 m seam on real data (#17)
- T16: Outdoors profile (#16)
- T13: OSM over terrain (#15)
- T11a: Rendering and DEM follow-ups (#14)
- T17: World tour (#13)
- T18: Browser demo tour (#12)
- T12: DEM region packs (#11)
- T11b: Hardening sweep (#10)
- T9: Data source registry (#9)
- T8: Golden-image tests (#7)
- T7: Dependency license check (#8)
- T2: Slope-angle shading and multidirectional hillshade (#6)
- T6: OSM → PMTiles with Planetiler (#5)
- T4: DEM tile export (#4)
- T1: Contour readability (#3)
- T3: PMTiles v3 (#2)
- T5: MVT decoder (#1)

### 2026-10-09, before the task board

- Global coverage + common vertical datum
- 1 m lidar + first compositing
- USGS 3DEP 1/3″ source + `devtool compare`
- First pipeline working
