# 0085. The view location: one tracked place the sky views stand at, its source, height, clock and mark

Date: 2026-12-15
Status: under review

## Question

What model the app keeps for the place the sky views (Horizon, Panorama, List) look from. The owner, 2026-12-15 (alpha 57
report; `docs/ideas/2026-12-15-flights-at-a-chosen-point-and-a-view-location-you-control.md`): the name is **"view
location"**, and it should be one tracked thing the app models closely: a **Tracker** (where it comes from: the phone's GPS,
a point picked on a map, a flight followed, a recorded track replayed or a route scrubbed), an **editable height** (ground,
eye height, a typed number, "in the air"), and an **Identifier** (its own mark on the map, distinct from the blue position
dot and the waypoints). The first use: aircraft shown at a chosen point, so a screenshot tells a friend what she should see
in her sky; satellites there are useless and stay off with a reason. Why now: T510 (wave 58, lane B) has just built the
first holder and mark; the flight, typed, hop-history and replay ideas all wait on it, and each would otherwise grow its own
path. In ten years: every sky feature reads one resolved view location (position, height, heading, clock, how it was
chosen), every source is one case of one closed type, and every layer's availability at a place is one pure rule.

## Constraints that matter here

- Platforms: JVM and Android now, iOS later (`shared` commonMain pure Kotlin, no `java.*`); permissive licences; offline
  first; every feature agent-drivable (devtool command, debug route); agents write all code; the design goals (ADR 0025).
- ADR 0077: every view reads the same inputs; a divergence is documented or it is a bug. The view location is a documented
  divergence from the phone's position by design, so it must be one, not one per view.
- ADR 0078 and ADR 0068: one show key for flights, one data switch (Flight tracking); the sky views are one owner that asks.
- ADR 0023: no Wi-Fi gates; data use steered by visible limits. Fair use of the shared feed
  (`.claude/rules/dependencies-and-sources.md`; `sources.json` `adsblol-live`: 500 requests a UTC day per IP without a key).
- ADR 0031 and ADR 0044: what users see is built in alpha and shown; a user setting only where practice or users split.
- The owner (2026-11-20, T317): a view of another place must never be read as your own sky (the place line, "Back to here").
- The owner (2026-12-13, T510): the place is kept after returning to the map, never let go by itself, held in memory only.
- Privacy: no view location is written to tracked files, logs or sync; examples use public places only.

## What exists (read from the code, 2026-12-15)

- **The point.** `HorizonPoint(lat, lon, name, tagM, altM)` (`shared/.../horizon/HorizonPlace.kt:16`); `HorizonUi.point`
  (`app/horizon/HorizonScreen.kt`, 12 readers) held in memory. `HorizonPlace.source/layers/disabled/reason/line`
  (pure): at a chosen point Satellites and Flights are off, both with `HERE_ONLY` ("Satellites and flights show only at
  your location."); looking down (T499) only Satellites. The ways in: "Sky from here" (long-press card,
  `HorizonData.pointFor`), a search result through the switch, a peak's "View from here" (`HorizonUi.viewFrom`, T321;
  T469 carries the peak's tagged height into the summit rule), `ViewSwitch.openAtSelection` (`HorizonPlace.switchFrom`).
- **Height.** `HorizonUi.altitudeFor` (`HorizonScreen.kt:211`): a chosen point's `altM` (debug only: `POST
  /horizon/ui?lat=&lon=&altM=`, `HorizonRoutes.kt:189`), else the fix's altitude while Flying or looking down, else null
  (eye height, `Horizon.EYE_HEIGHT_M` 1.7 m). Aloft is 300 m above ground or more (`LookDown.AIR_MIN_M`); below it the eye
  height holds (`LookDown.heightAboveGround`). `Gnss.horizonAt(lat, lon, summit, altM, follow)` keys kept horizons by
  height too (`Gnss.kt:436`, `HORIZON_KEEP` 3).
- **Look-down** (T408, `LookDown.down`): orientation, from the activity (Flying) or the view's toggle; separate from where.
- **T510, on `task/T510`, not yet merged:** `ViewSource` (pure, `shared/.../horizon/ViewMark.kt`): `Here` | `At(point,
  via)` with `ViewVia` longPress, search, peak, kept, debug; `ViewMark.after(source, event)` the lifetime rule;
  `app/horizon/ViewPlace.kt` the one holder (Compose state, `set`, `release`, `setAltitude`); `ViewPlaceOverlay.kt` the
  pin-style near-black locator with a white halo, on top of the puck at the fix, no facing; a `MapMarks` entry
  "Current view" with "Back to here"; `GET /horizon` `marker`. Its KDoc names the later cases `Along(track, cursor)` and
  `Aboard(hex)`.
- **The flight poll** (`app/aircraft/AircraftPoller.kt`): one loop; callers `request(owner, lat, lon, radiusNm)`; "the
  latest request decides the query"; the centre rounded to 0.1°; one request per refresh interval whoever asks
  (`AIRCRAFT_REFRESH_S`, default 20 s, choices 10 to 180 s); polls only while Flight tracking is on, someone asks and the
  app is in the foreground; the day's count in `AircraftQuota` (500, `AircraftRules.DAILY_REQUESTS`). The sky views ask as
  owner `horizon` (`SkyViewEffects.kt:104-112`) at `holds.flightsAt`, which every sky view sets to **the fix**, and only
  while the layer draws (`HorizonScreen.kt:380`, `PanoramaScreen.kt:193`, `SkyListScreen.kt:167`); radius by Sky range
  15, 30 or 100 nm (`HorizonData.radiusNm`). The map asks for its view's centre and releases while covered
  (`AircraftLayer.kt:266`), so one centre is polled at a time. Angles in the sky views come from the profile's own point and
  eye (`HorizonData.flightsFor`, `HorizonFlights.Eye.of(profile)`); the tracker's distances for the card come from the
  phone (`AircraftPoller.observer()` from `Position.now()`).
- **Gating.** No Wi-Fi gate exists for flights: Flight tracking is the data switch, polled over any network (ADR 0023).
  Moving the poll's centre from the fix to the view location changes neither the network policy nor the count: still one
  request per interval, one centre, the same radius, the same quota. "The poll is centred on the fix" was a plumbing choice
  of T312, not a policy. The one new spend is that a following source moves the centre, which costs nothing extra (the
  interval bounds requests, not the centre).

## Prior art

From the benchmark agent's report (2026-12-15; ADR 0039). Common practice: GPS plus a picked point is universal; following
an aircraft exists only in flight trackers; a replayed track as the observer has no precedent found. Height: a typed
number or an offset above ground, ground at eye level by default. Every location-bound layer is computed for the chosen
place (nobody disables them). The mark: a distinct coloured pin separate from the GPS dot; photo tools show direction and
height on it. Nobody says "view location".
- PeakVisor "Teleport": default current location; the web panorama takes lat/lng and an optional altitude, eye level on
  the ground otherwise (peakvisor.com/android_tutorial_en.html, peakvisor.com/api).
- SkySafari: four ways to set a location (current, map pin with estimated elevation, list or search, saved sites);
  everything computed for the site; elevation a required value
  (userguide.skysafariastronomy.com/app-specific/settings-help/time-and-coordinates-help/location-help).
- Stellarium: an altitude box; editing makes a "New Location" (answers.launchpad.net/stellarium/+question/280429).
- PhotoPills: one red observer's pin, dragged or long-pressed, everything for its lat, lon and altitude, an optional manual
  terrain altitude and a height offset; a black pin for the subject; colour-blind safety undocumented
  (photopills.com/user-guide-2, search summaries only).
- The Photographer's Ephemeris: red viewer pin, grey direction pin, an elevation offset per pin
  (photoephemeris.com/en-GB/help/photo-ephemeris-web/sightline-analysis-tool). Sun Surveyor: any place, typed coordinates.
- Flightradar24: select a flight, then a 3D outside or cockpit view; the aircraft is the observer; account-gated
  (support.fr24.com/support/solutions/articles/3000123424-the-flightradar24-3d-view).
- Google Earth: eye altitude in the status bar; Pegman (support.google.com/earth/answer/1067429). Organic Maps, OsmAnd:
  position arrow and accuracy circle; OsmAnd's My Position button blue, white or grey
  (organicmaps.app/faq/map/can-not-find-position/, builder.osmand.net/docs/user/map/interact-with-map).
- Not found: Gaia GPS, CalTopo observer height, FlightAware, Windy, Strava, Komoot, open-source panorama tools.
- The survey's recommendation: one tracked view location with a source; location-bound layers computed for it (flights by
  a per-point query); height ground plus a typed offset, an aircraft's own altitude; a distinct pin by shape and colour,
  facing shown, draggable and long-press placeable, on top of the GPS dot when they coincide; keep "Back to here" and the
  place line; "view location" in the interface; no user setting needed. Open in the survey: whether a per-point fetch is a
  Wi-Fi-gate question; answered above (What exists, Gating): it is not.

## Options

### A. Minimal: lift the flights gate, add a height field, T510's mark as is

What it is: `HorizonPlace.disabled(moved)` drops Flights; the three `SkyViewHolds(flightsAt = ...)` lines pass
`HorizonPlace.source(point, fix)` instead of the fix; Satellites keep a reason of their own ("Satellites show only at your
location: they are the ones your phone hears."). A height row on the amber place line edits `HorizonPoint.altM` through
`ViewPlace.setAltitude` (metres above sea level; empty is ground). The place line adds "flights as of <time>". No new type.
Constraints: meets the first use in about one task; ADR 0078 and 0068 untouched (same owner, same key); fair use as
established. Height is absolute only (no "above ground" without reading the DEM at the UI, which `altM` does not carry).
Cost: one implementer pass, small (three effect lines, one pure rule and its test, a height field, docs, a tour step).
Risks: every later source (typed position, a flight, a replay) adds its own branch through `HorizonUi`, `altitudeFor`,
`flightsAt` and the place line, which is how today's four ways in grew; time is nowhere in the model, so a replay's clock
becomes a fifth reader; the layer rule stays a "moved" boolean that cannot say "live only" or "the phone only".
Who else: PeakVisor's Teleport is this shape (a point and an optional altitude).
Exit cost: low now; grows with each source added on top (each one's branch rewritten when a model arrives later).
Moving parts: none new; the sky request's centre moves.
User settings: none; flights at a point follow the one show key (ADR 0078).

### B. A `ViewLocation` model in `shared`, all sources at once

What it is: in `shared/.../horizon/ViewLocation.kt` (pure): `ViewLocation(source, height, clock)` with a sealed `source`
(`Here`, `At(point, via)`, `Aboard(hex)`, `Along(trackId, cursorMs)`), a `Height` (`Ground`, `AboveGround(m)`,
`AboveSea(m)`, `FromSource`), and a `Clock` (`Live`, `Recorded(atMs)`). A pure resolver
`ViewLocation.resolve(inputs): ViewFix(lat, lon, altM, groundM, headingDeg?, asOfMs, live, kind)` takes the fix, the
aircraft view, the track's points and the DEM's ground as inputs. One rule `layersOff(fix): Map<HorizonLayer, reason>`
replaces `HorizonPlace.disabled/reason`. T510's `ViewPlace` holds a `ViewLocation`; `HorizonUi.point`, `altitudeFor`,
`flightsAt`, the place line and `ViewPlaceOverlay` read the `ViewFix`. Built in one pass: flights at a point, the height
control, "View from this flight" following the aircraft, and a scrubber over a saved track.
Constraints: ADR 0077 satisfied by construction (one divergence, one resolver); iOS-ready (pure); agent-testable (the
resolver is unit-tested; one debug route). Fair use: the poll centre is the resolved fix; one owner, one centre.
Cost: large: the resolver and its tests are cheap, but `Aboard` needs the Panorama aloft at cruise range (the plane idea's
measured cap, unbuilt) and `Along` needs a scrubber whose design pass (the 2026-12-01 idea's Plan) has not run; one task
would carry three undesigned interfaces.
Risks: the replay and follow interfaces built before the owner sees them; a large diff across `HorizonScreen.kt`,
`SkyViewEffects.kt`, `PanoramaScreen.kt`, `SkyListScreen.kt` and the overlay, colliding with wave work on those files.
Who else: SkySafari and PhotoPills keep one observer object with its altitude; Flightradar24 makes the aircraft the observer.
Exit cost: medium: the model is one file and its readers read one `ViewFix`; leaving it means reinstating per-source paths.
Moving parts: the resolver; a following source re-resolves each second (the sky views' existing tick); the poll centre
moves with `Aboard`.
User settings: none required (the survey found one practice); see C for the defaults.

### C. B's model, staged on T510's type (recommended)

What it is: the model of B, entered through T510's closed `ViewSource` rather than beside it: `ViewSource` gains cases as
they are built, and the holder grows `height` and `clock`. T510's `ViewPlace` and `ViewMark` names become `ViewLocation`
(the owner's word) in stage 1, while they are a week old and few readers exist.
- **Stage 1 (what exists, made whole):** `Here` and `At` with a `Height` and the resolver; `layersOff` (Flights on at `At`,
  the poll centred on the resolved place; Satellites off with their own reason); a height control on the place line
  (Ground, a number above ground, a number above sea level, "In the air"); the place line names height and, while flights
  draw away from the fix, the time their positions are from; `GET|POST /viewlocation`; `devtool viewlocation`.
  `viewFrom`, "Sky from here", search and the switch become setters of `At`; `HorizonUi.setAltitude` becomes the height.
- **Stage 2:** a typed position (`At` with `via = typed`, the plane idea's pass (1)); hop history as a stack of sources
  (the 2026-11-20 idea's Plan).
- **Stage 3:** `Aboard(hex)`: follows the aircraft, `Height.FromSource`, heading from its track, the mark's wedge (T510
  deferred facing to the first source with a heading); the plane idea's Panorama aloft and its range cap measured there.
  The owner's earlier "frozen at the tap" (2026-11-21) becomes a choice inside it: follow, or `At` at the tap.
- **Stage 4:** `Along(trackId, cursorMs)` with `Clock.Recorded`: after the 2026-12-01 design pass; the mark draggable
  along the line as the cursor.
Constraints: as B, and each stage is a task-sized pass that waits on nothing undesigned. ADR 0077's "one divergence" holds
from stage 1. Fair use and gating as established; `Aboard` moves the centre, never adds one.
Cost: stage 1 is one implementer pass (pure model and tests, about six app files that T510 already touched, a route, a
devtool command, a tour step); later stages as their ideas already size them.
Risks: stage 1's type may need a change when `Along` is designed (mitigated: the type is closed and in memory only, so a
change is a refactor with no migration); renaming T510's names costs a pass over its readers (small, all in `app/horizon/`).
Who else: as B; the staging follows SkySafari's split of a location from the ways it is set.
Exit cost: low to medium, as B, paid per stage; nothing is stored, so no data migrates.
Moving parts: as B, added stage by stage.
User settings (ADR 0044): none in stage 1. Defaults, all from the survey's single practice: `At` stands on the ground at
eye height (1.7 m); a named peak keeps T397's summit rule; `Here` keeps today's rule (the fix's altitude while Flying or
looking down). Units follow ADR 0022. Flights at a point are not a setting: the one show key (ADR 0078) governs them, and
the survey found no app that withholds a layer at a chosen place. A setting would come back only if users split on a
default height (a photographer's tripod, a tower), and then as the researched default plus choices, not now.

### D. The view location as a simulated fix (inject positions into the position holder)

What it is: the view location is fed into `app/Position.kt` as an injected fix, as the debug GPX replay does
(`app/tracking/Replay.kt`, `POST /location/replay`), with a flag; every reader then "just works" at the chosen place,
height included (the fix's altitude), following a flight or a track by injecting its positions.
Constraints: breaks ADR 0077's one position (the phone's) and the owner's T317 rule: the puck, the recorder, navigation,
the readout, the Glance widget and the aircraft card's distances would all read the fake; every one needs a "but not
this" guard, which is A's branching moved into every reader. Satellites would still be the phone's.
Cost: small to start, unbounded after (each reader audited). Risks: a recorded track or a trip report written from a fake
fix; personal-location privacy (a recorded fake at a friend's place). Who else: mock-location developer tools; no map app.
Exit cost: high once records exist with fake fixes in them (a cleanup of user data, ADR 0033).
Moving parts: an injection path live in release builds. User settings: none would make it safe.

## Details that hold for C (and for B)

- **Where state lives.** In memory, as T510 decided with the owner: no synced setting (a place is not a preference, and
  syncing it is a new data flow, ADR 0031 item 3), no persisted last view location (a stored place the owner did not ask
  for; privacy). A process death returns to `Here`. The height chosen for `At` lives with that `At`; a new `At` starts on
  the ground.
- **"Back to here"** releases any source to `Here` (`ViewMark.after`, `BACK_TO_HERE`), from the place line or the mark's
  card; system Back and the switch's "Map" keep the place (T510). With hop history (stage 2), the view's own Back steps.
  An `Aboard` whose aircraft drops out of the feed freezes as `At` at its last position and height, "as of <time>", rather
  than jumping home.
- **Time.** The clock is part of the location. `Live`: everything now. `Recorded(atMs)`: the sun, the moon and the place
  line at the recording's time; Flights off with a reason (the feed is live only); Satellites off. The place line states
  the time the aircraft positions are from whenever the view is away from the fix: "Flights as of 14:32".
- **Layers by place** (`layersOff`, pure, one table): `Here`+`Live`: all as set (looking down, Satellites off as T499).
  `At`/`Aboard`+`Live`: Satellites off ("Satellites show only at your location: they are the ones your phone hears."),
  Flights on (the followed aircraft itself left out of its own sky). `Recorded`: Satellites and Flights off, each with its
  reason. Sun, Peaks, Towns, Roads: everywhere.
- **Height.** `Ground` (DEM plus 1.7 m; the summit rule on a named peak), `AboveGround(m)`, `AboveSea(m)` (clamped to eye
  height above the ground, as `LookDown.heightAboveGround` does), `FromSource` (the fix while Flying, the aircraft's
  altitude, the track's). "In the air" is not a second state: it is a height of 300 m or more above ground, which
  `LookDown.aloft` already reads; the control's "In the air" entry sets a cruise height and lets look-down's `auto` turn
  the view over. Where (the view location) and which way (look-down) stay separate.
- **The poll.** The sky views ask at `ViewFix`'s rounded position instead of the fix: one owner, one centre, the map's own
  request released while covered (ADR 0068). Not two centres: the idea's "both centres when far" is dropped; the map's own
  Flights layer keeps its view's centre when it is in front. The card's distance reads from the view location while the
  view is away from the fix, said as such ("12 km from the view location").
- **Identifier.** T510's locator unchanged in stage 1 (near-black, white halo, tip on the place, on top of the puck at the
  fix); its card adds the height. A facing wedge arrives with the first source that has a heading (stage 3); dragging with
  `Along` (stage 4). The view location's mark is never blue and never a waypoint's shape.
- **Debug surface.** `GET /viewlocation`: `{source: {kind, via, hex?, trackId?, cursorMs?}, height: {mode, valueM},
  fix: {lat, lon, altM, groundM, headingDeg, asOfMs, live, aloft}, layersOff: {layer: reason}, flightsCentre, marker}`;
  `POST /viewlocation?source=here|at&lat=&lon=&height=ground|agl:<m>|msl:<m>` (later `aboard&hex=`, `along&track=&atMs=`).
  `GET /horizon` keeps `point` and `marker` as views of it; `POST /horizon/ui?altM=` maps onto `msl:`. `devtool
  viewlocation --area rainier --at <lat>,<lon> --height agl:2 [--aircraft <recorded file>]` prints the resolved fix, the
  layers off with reasons and the aircraft placed (from a recorded feed file, offline). `ViewLocationTest` in commonTest.
- **Strings (new, for the owner, ADR 0031):** "Satellites show only at your location: they are the ones your phone hears.";
  "Flights as of <time>"; "Flights show live only."; the height control's "Ground", "Above ground", "Above sea level",
  "In the air"; "<distance> from the view location". "View location" names the thing in help and the mark's card.

## Recommendation

**C**, stage 1 first. It ships the first use (flights at a chosen point, the poll centred there, Satellites off with a
reason) and the editable height in one pass, on the type T510 already made closed, and it gives every later source (typed,
hop history, a followed flight, a replay) one place to land. B carries the same model but makes one task design three
interfaces nobody has seen; A ships the use as fast but repeats the branching each later source would multiply; D puts a
fake position where the recorder, navigation and the puck read it.
What the owner decides (what humans see, ADR 0031): the height control's form and its entries, and the strings above; the
coordinator decides the model after the critic.
First step: after T510 merges, a stage 1 task: rename `ViewPlace`/`ViewSource` to `ViewLocation`, add `Height`, `Clock`
(only `Live` built), the resolver, `layersOff` replacing `HorizonPlace.disabled/reason`, the three `flightsAt` lines read
from the resolved fix, the height control, the place line's time, `/viewlocation`, `devtool viewlocation`; verified at
Paradise and Mont Blanc on the emulator with a recorded aircraft file (`POST /aircraft/replay`), frames viewed at font 2.0.

## What would change this recommendation

- T510's merge changes `ViewSource` so that it is not a closed type in `shared` (then B's model is written fresh).
- The 2026-12-01 design pass finds a replay needs a holder of its own (a timeline outside the sky views): B's type loses
  `Along`, C's stage 4 becomes its own proposal.
- The feed's terms or a measurement show a moving centre costs more than one request an interval (then `Aboard` polls at
  a slower step or keeps the tap's centre).
- The owner wants the view location kept across restarts or synced (then a stored format, a proposal of its own, ADR 0033).
- Users split on the default height (then a setting with the researched default, ADR 0044).

## Claims to verify

- T510's `ViewSource`, `ViewMark.after` and `ViewPlace` are as quoted: `git show task/T510:shared/src/commonMain/kotlin/io/github/jasondorjeshort/dystopo/horizon/ViewMark.kt` and `.../app/horizon/ViewPlace.kt`; not on `main` as of this writing.
- The poller polls one query, the latest request's, once per interval whoever asks: `app/aircraft/AircraftPoller.kt`
  (KDoc lines 53-58; `tick()`, `asks.maxByOrNull { it.value.at }`).
- The map releases its request while a sky view covers it: `app/aircraft/AircraftLayer.kt:266`.
- All three sky views centre the request on the fix: `HorizonScreen.kt:380`, `PanoramaScreen.kt:193`,
  `SkyListScreen.kt:167`; `SkyViewEffects.kt:104-112`.
- Sky angles come from the profile's point, so flights at `At` place correctly once polled: `HorizonData.flightsFor`
  (`HorizonFlights.Eye.of(profile)`). The tracker's own distances are from the phone: `AircraftPoller.observer()`.
- The aircraft tracker keeps aircraft outside the new centre's radius until its drop time, so a centre change shows the old
  place's aircraft briefly: `shared/.../aircraft/AircraftTracker.kt` (`onFetch`, `view`), unverified.
- No Wi-Fi gate on flights: ADR 0023; `AircraftPoller.pauseReason()` names only off, nobody asks, background.
- The quota is 500 a UTC day per IP and 20 s the default interval: `shared/.../aircraft/Aircraft.kt:177-180`,
  `AircraftQuota.kt`; `sources.json` `adsblol-live`.
- Aloft starts at 300 m above ground and a lower `altM` stands at eye height: `LookDown.kt:36`, `:54`.
- The Panorama honours a chosen point's `altM` today: unverified (`PanoramaData.kt:301-307` reads only the fix's
  altitude); stage 1 must check it and make it read the resolved fix.
- The survey's prior art, from the sources listed (PhotoPills from search summaries only).

## Critic's objections and responses

(none yet)
