# 0085. The view location: one tracked place the sky views stand at, its source, height and mark

Date: 2026-12-15
Status: under review (revised on the critic's 10 objections, `0085-critic-review.md`)

## Question

What model the app keeps for the place the sky views (Horizon, Panorama, List) look from. The owner, 2026-12-15 (alpha 57
report; `docs/ideas/2026-12-15-flights-at-a-chosen-point-and-a-view-location-you-control.md`): the name is **"view
location"**, one tracked thing the app models closely: a **Tracker** (its source: the phone's GPS, a point picked on a map,
a flight followed, a recorded track replayed or a route scrubbed), an **editable height** (ground, eye height, a typed
number, "in the air"), and an **Identifier** (its own mark on the map, apart from the blue position dot and the
waypoints). The first use: aircraft shown at a chosen point, so a screenshot tells a friend what she should see in her
sky; satellites there are useless and stay off with a reason. Why now: T510 (wave 58, lane B) has built the first holder
and mark; the flight, typed, hop-history and replay ideas wait on it. In ten years: every sky view reads one resolved view
location, each source is one case of one closed type, and each layer's availability at a place is one pure rule
(Predictions below make this checkable).

## Constraints that matter here

- Platforms: JVM and Android now, iOS later (`shared` commonMain pure Kotlin, no `java.*`); permissive licences; offline
  first; every feature agent-drivable (devtool command, debug route); agents write all code; the design goals (ADR 0025).
- ADR 0077: every view reads the same inputs; a divergence is documented or it is a bug; a new reader joins `/agree`. The
  view location is one documented divergence from the phone's position, never one per view, and the Horizon view and the
  Panorama never stand at different heights for one place (the coordinator, 2026-12-15).
- ADR 0078 and ADR 0068: one show key for flights, one data switch (Flight tracking); the sky views are one owner.
- ADR 0023: no Wi-Fi gates. Fair use of the shared feed (`.claude/rules/dependencies-and-sources.md`; `sources.json`
  `adsblol-live`: 500 requests a UTC day per IP without a key): no more requests than the user's interval allows.
- ADR 0031 and ADR 0044: what users see is built in alpha and shown; a user setting only where practice or users split.
- The owner (2026-11-20, T317): a view of another place must never be read as your own sky (the place line, "Back to here").
- The owner (2026-12-13, T510): the place is kept after returning to the map, never let go by itself, held in memory only.
- Time is not decided here: the one-clock idea (`docs/ideas/2026-11-21-one-clock-for-the-whole-app-past-and-future.md`,
  Plan: a proposal merging `SunClock` and `HorizonUi.date`) owns whether time is app-wide.

## What exists (read from the code, 2026-12-15; checked again against the critic's citations)

- **The point.** `HorizonPoint(lat, lon, name, tagM, altM)` (`shared/.../horizon/HorizonPlace.kt:16`), `HorizonUi.point`
  in memory. `HorizonPlace.source/layers/disabled/reason/line` (pure): at a chosen point Satellites and Flights off, both
  with `HERE_ONLY`; looking down (T499) Satellites only. Ways in: "Sky from here" (`HorizonData.pointFor`), a search result
  through the switch, a peak's "View from here" (`HorizonUi.viewFrom`, T321; T469's tagged height into the summit rule),
  `ViewSwitch.openAtSelection` (`HorizonPlace.switchFrom`).
- **Height, Horizon view.** `HorizonUi.altitudeFor` (`HorizonScreen.kt:203-212`): a chosen point's `altM` (debug only,
  `POST /horizon/ui?lat=&lon=&altM=`), else the fix's altitude while Flying or looking down, else null (eye height 1.7 m).
  `Gnss.kt:618-632` sweeps at the real height above the ground (`LookDown.heightAboveGround`, at least eye height); 300 m
  above ground (`LookDown.AIR_MIN_M`) only switches to the 200 km range and drops the summit rule. Kept horizons answer an
  altitude within max(30 m, 5 % of the height) (`LookDown.sameHeight`, `Gnss.kt:392-394`), a band made for GPS jitter.
- **Height, Panorama: none.** `PanoramaData.kt:249` sweeps `LayeredSkyline.sweep(..., Viewshed.EYE_HEIGHT_M, ...)` at a
  constant eye height at every place, the fix included; `aloftAt` (`:301-309`) only picks the names' purpose.
- **Look-down** (T408, `LookDown.down`): orientation, from the activity or the view's toggle; separate from where.
- **Time.** `HorizonUi.date` (`HorizonScreen.kt:124`) sets the sky views' day; the sun's times use the phone's zone at any
  place (`HorizonData.kt:507`, `TimeZone.getDefault()`).
- **T510, on `task/T510`, not yet merged:** `ViewSource` (pure, `shared/.../horizon/ViewMark.kt`): `Here` | `At(point,
  via)`; `ViewMark.after` the lifetime rule; `ViewMark.chosen` stores a point within 50 m of the fix with no height as
  `Here`; `app/horizon/ViewPlace.kt` the holder; `ViewPlaceOverlay.kt` the near-black pin, on top of the puck at the fix;
  a `MapMarks` "Current view" entry with "Back to here"; `GET /horizon` `marker`. Its diff touches 26 files.
- **The flight poll** (`app/aircraft/AircraftPoller.kt`): one loop; `request(owner, lat, lon, radiusNm)`; the latest ask
  decides the query (`:244`), centre rounded to 0.1°; the tick polls when the interval has passed (`AIRCRAFT_REFRESH_S`,
  default 20 s, 10 to 180 s). But **an owner with no kept ask is "first" and polls at once** (`:164-170`: `lastPollAt =
  0`), and the sky views' effect, keyed on the rounded centre and Sky range, releases in `onDispose` and asks again
  (`SkyViewEffects.kt:105-113`): every centre change is an immediate request outside the interval. The sky views ask as
  owner `horizon` at the fix (`HorizonScreen.kt:380`, `PanoramaScreen.kt:193`, `SkyListScreen.kt:167`), radius 15, 30 or
  100 nm by Sky range; the map releases while covered (`AircraftLayer.kt:263-266`), so one centre at a time.
- **The tracker** keeps aircraft by age only (`AircraftTracker.kt:174-177`, 60 s at 20 s): after a centre change the old
  circle's aircraft stay and the state stays `LIVE`; nothing records which query an aircraft came from. `AircraftView.atMs`
  is the tick's time (`:256`). Sky angles come from the profile's eye (`HorizonData.flightsFor`); the tracker's distances
  from the phone (`observer()`, `:345-348`), and geometric altitudes use the phone's geoid undulation (`:277`).
- **Gating.** No Wi-Fi gate on flights (`pauseReason()`: off, nobody asks, background; ADR 0023). Moving the centre
  changes no network policy; it does change the request count through the "first" path above, which stage 1 fixes.

## Prior art

From the benchmark agent's report (2026-12-15; ADR 0039). Common practice: GPS plus a picked point is universal;
following an aircraft exists only in flight trackers; a replayed track as the observer has no precedent found. Height: a
typed number or an offset above ground, ground at eye level by default. Every location-bound layer is computed for the
chosen place (nobody disables them). The mark: a distinct coloured pin apart from the GPS dot; photo tools show direction
and height on it. Nobody says "view location".
- PeakVisor "Teleport": current location by default; the web panorama takes lat/lng and an optional altitude, eye level
  on the ground otherwise (peakvisor.com/android_tutorial_en.html, peakvisor.com/api; critic confirmed).
- SkySafari: four ways (current, map pin with estimated elevation and time zone, list or search, saved sites); everything
  for the site; elevation required (userguide.skysafariastronomy.com/app-specific/settings-help/time-and-coordinates-help/location-help).
- Stellarium: an altitude box; editing makes a "New Location" (answers.launchpad.net/stellarium/+question/280429).
- PhotoPills: one red observer's pin, dragged or long-pressed, a terrain altitude and a height offset, a black subject pin
  (photopills.com/user-guide-2, search summaries only). The Photographer's Ephemeris: red viewer pin, grey direction pin,
  an elevation offset per pin (photoephemeris.com/en-GB/help/photo-ephemeris-web/sightline-analysis-tool). Sun Surveyor:
  typed coordinates.
- Flightradar24: select an aircraft, then its 3D view; the aircraft is the observer; free sessions are limited
  (support.fr24.com/support/solutions/articles/3000123424-the-flightradar24-3d-view).
- Google Earth: eye altitude in the status bar (support.google.com/earth/answer/1067429). Organic Maps, OsmAnd: position
  arrow and accuracy circle (organicmaps.app/faq/map/can-not-find-position/, builder.osmand.net/docs/user/map/interact-with-map).
- Not found: Gaia GPS, CalTopo observer height, FlightAware, Windy, Strava, Komoot, open-source panorama tools.
- Survey's recommendation: one tracked view location with a source; location-bound layers computed for it; height ground
  plus a typed offset; a distinct pin; "Back to here" and the place line; "view location" in the interface; no setting.

## Options

### A. Minimal: lift the flights gate, add a height field, T510's mark as is

What it is: `HorizonPlace.disabled(moved)` drops Flights; the three `flightsAt` lines pass `HorizonPlace.source(point,
fix)`; Satellites get their own reason. A height field on the place line edits `HorizonPoint.altM` (above sea level).
Constraints: meets the first use in one pass; ADR 0078 and 0068 untouched. The request path's "first" poll must still be
fixed (it is A's cost too). Height is absolute only, with no "above ground" and no place for the clamp's message; the
Panorama ignores it, a divergence A would have to fix or document.
Cost: one small pass. Risks: each later source adds its own branch through `HorizonUi`, `altitudeFor`, `flightsAt` and
the place line; the layer rule stays a "moved" boolean that cannot give separate reasons.
Who else: PeakVisor's Teleport (a point and an optional altitude).
Exit cost: low now (three effect lines, one rule); grows with each source added on top.
Moving parts: none new. User settings: none.

### B. A `ViewLocation` model in `shared`, all sources at once

What it is: `shared/.../horizon/ViewLocation.kt` (pure): a sealed source (`Here`, `At`, `Aboard(hex)`, `Along(track,
cursor)`), a `Height`, a resolver to a `ViewFix`, a `layersOff` table, all built in one pass with the height control, a
followed flight and a track scrubber.
Constraints: ADR 0077 by construction; iOS-ready. But `Aboard` needs the Panorama aloft (unbuilt, unmeasured) and `Along`
a scrubber whose design pass has not run, and `Along` raises the clock question the one-clock proposal owns.
Cost: large; three undesigned interfaces in one task. Risks: interfaces built before the owner sees them; a large diff
across files other lanes edit. Who else: SkySafari and PhotoPills (one observer object); Flightradar24 (aircraft as observer).
Exit cost: as C, plus the unbuilt cases' readers. Moving parts: as C, plus the following sources' per-second re-resolve.
User settings: none.

### C. A `ViewLocation` model staged on T510's type (recommended)

What it is: the model of B entered through T510's closed `ViewSource`, cases added only by the pass that builds them; the
holder grows a `Height`; a pure resolver and `layersOff` in `shared`.
- **Step 0, mechanical:** T510's `ViewPlace`/`ViewSource`/`ViewMark` renamed to `ViewLocation` names in a commit with
  nothing else in it (or a fix-up on `task/T510` before it merges: the coordinator's call).
- **Stage 1, the model and flights at a chosen point:** `Here` and `At`; the `Height` type and the resolver (heights in
  use today only: `Ground`, the summit rule, `FromSource` at the fix, the debug `altM`); `layersOff` replacing
  `HorizonPlace.disabled/reason` (Flights on at `At`, Satellites off with their own reason); the three `flightsAt` lines
  read the resolved place; the request path fixed (below); the per-centre answered state and the place line's time;
  `GET|POST /viewlocation`, `/agree` lines, `devtool viewlocation`. **No height control users see.**
- **Stage 2, height in both views:** the Panorama sweeps at the resolved height (below and above 300 m, its range aloft
  measured with `devtool panorama --eye-m` and capped), and only then the height control ships, in both views at once.
- **Stage 3:** a typed position (`At`, `via = typed`); hop history (a stack of sources).
- **Stage 4:** `Aboard(hex)`, following an aircraft, its heading as the mark's wedge; after stage 2.
- **Stage 5:** `Along(track, cursor)`: its own proposal after the 2026-12-01 design pass and the one-clock proposal.
Constraints: as B, each stage a pass that waits on nothing undesigned; no Horizon/Panorama height divergence ever ships.
Cost: step 0 a short mechanical pass; stage 1 one implementer pass (pure model and tests, the poll fix and its test, about
six app files, a route, `/agree`, a devtool command, a tour step); stage 2 one pass with a measurement.
Risks: stage 5 may need the type changed (in memory only, so a refactor with no migration); the feed's unkeyed allowance
makes any growth in flight features fragile.
Who else: as B; SkySafari separates a location from the ways it is set.
Exit cost: leaving means the three sky screens (`HorizonScreen.kt`, `PanoramaScreen.kt`, `SkyListScreen.kt`),
`SkyViewEffects.kt`, `HorizonData.kt`, `PanoramaData.kt` and `HorizonRoutes.kt` read `HorizonUi.point` and
`altitudeFor` again, and `HorizonPlace.disabled/reason` return; nothing is stored, so no data migrates.
Moving parts: the resolver (called on the sky views' existing one-second tick); the answered state in the poller.
User settings (ADR 0044): none. Defaults from the survey's single practice: `At` on the ground at eye height, the summit
rule on a named peak, `Here` as today; units per ADR 0022; flights at a point governed by the one show key (ADR 0078).
A setting returns only if users split on a default height.

### D. The view location as a simulated fix (inject positions into the position holder)

What it is: the view location fed into `app/Position.kt` as injected fixes, as the debug GPX replay does
(`app/tracking/Replay.kt`; `Position.kt:12-14`, `:32-33`: while injecting, only injected fixes count).
Constraints: breaks ADR 0077's one position and T317's rule: the puck, the recorder, navigation, the readout, the Glance
widget and the card read the fake, each needing a guard; Satellites would still be the phone's.
Cost: small to start, unbounded after. Risks: a recorded track or trip report written from a fake fix; a recorded fake
at a friend's place (privacy). Who else: mock-location developer tools; no map app.
Exit cost: high once records hold fake fixes (a cleanup of user data, ADR 0033).
Moving parts: an injection path live in release builds. User settings: none would make it safe.

## Details for C

- **Where state lives.** In memory (T510, the owner): no synced setting (a new data flow, ADR 0031 item 3), no persisted
  last place. A process death returns to `Here`.
- **"Back to here"** releases any source to `Here`; system Back and the switch's "Map" keep the place (T510).
- **The poll (stage 1, a fix to existing code).** On a centre change the sky views replace their ask in place (no release
  between); a first ask polls at once only when no poll ran within the interval; the rule lives in `shared` beside
  `FlightAsks` with a test ("several centre changes inside one interval make one request"); the report gives `polls` from
  `GET /aircraft` over a replayed hop sequence. Cost: a newly chosen place may wait up to one interval for its first answer.
- **Answered at this centre.** The poller records the last successful poll per query; the resolved place's centre has
  answered (time) or not. Not yet: the Flights layer shows a waiting line, not an empty sky; offline or limited, it says
  so. The place line's time is that poll's: "Flights as of 14:32". `asOfMs` in `ViewFix` is reserved for when a source's
  own position was true (an aircraft's, a track point's), null for `Here` and `At`.
- **Time.** The view location takes its day and time from the one clock when that proposal lands; meanwhile from
  `HorizonUi.date`, as today. No clock in this model.
- **Source by height** (the resolver; `groundM` null where no terrain is held):

  | Source | Height offered | Default | No ground known |
  |---|---|---|---|
  | `Here` | none (stage 1); `FromSource` | fix altitude while Flying or looking down, else eye height | eye height over the fix's altitude, as today |
  | `At` | `Ground`, `AboveGround(m)`, `AboveSea(m)` (stage 2) | `Ground`, summit rule on a named peak | `AboveSea` as given; `Ground`/`AboveGround` wait for terrain, the line says so |
  | `Aboard` (stage 4) | `FromSource` | the aircraft's altitude | as given |

  A height set at `Here` makes it an `At` at the fix (it stays put; T510's `chosen` already turns a point without a height
  near the fix into `Here`). `AboveSea` under the ground is clamped to eye height and the line shows the height in effect.
  "In the air" is a height 300 m or more above ground (long range, no summit rule); look-down stays its own toggle.
- **Resolver inputs:** the source and height; the fix (position, altitude, undulation); the activity and the look-down
  override (`altitudeFor`'s inputs); the ground at the place (nullable); later the aircraft view and the track.
- **Kept horizons.** A user-set height matches a kept horizon exactly; the 30 m / 5 % band stays for heights from the fix.
- **The tracker** keeps the phone as its observer (the map's order and JSON unchanged); the sky views' card takes its
  distance from the eye, as `HorizonFlights.of` computes it. The phone's geoid undulation applied at a far place (tens of
  metres in altitude) is a documented divergence in stage 1, in `docs/reference/android-horizon-view.md`.
- **Identifier.** T510's pin unchanged; its card adds the height from stage 2; a facing wedge with `Aboard`; dragging with
  `Along`. Never blue, never a waypoint's shape.
- **Debug surface.** `GET /viewlocation`: `{source: {kind, via}, height: {mode, valueM, inEffectM}, fix: {lat, lon, altM,
  groundM, aloft}, layersOff: {layer: reason}, flights: {centre, answered, answeredAtMs}, marker}`; `POST
  /viewlocation?source=here|at&lat=&lon=&height=ground|agl:<m>|msl:<m>`. `GET /agree` (`AgreeRoutes.kt`) reports per sky
  view the place, the height in effect and the flights' centre against the resolved fix. `devtool viewlocation --area
  rainier --at <lat>,<lon> [--height agl:<m>] [--aircraft <recorded file>]` prints the resolved fix, the layers off and the
  aircraft placed, offline. `ViewLocationTest` in commonTest.
- **Strings (new, ADR 0031):** "Satellites show only at your location: they are the ones your phone hears."; "Flights as
  of <time>"; a waiting line for flights at a new place; "<distance> from the view location"; stage 2's height control
  entries ("Ground", "Above ground", "Above sea level", "In the air").
- **Owner questions:** (1) whose time the "as of" line uses: recommended the phone's time with its zone abbreviation
  ("Flights as of 14:32 PST"), unambiguous for the friend and needing no zone lookup for the place; alternatives the
  place's local time (needs an offline zone lookup) or UTC. (2) The height control's form (stage 2).

## Recommendation

**C**, step 0 then stage 1: the model (`Here`, `At`, `Height`, resolver, `layersOff`) and flights at a chosen point,
with the poll fixed to stay within the interval and an honest waiting and "as of" state. The height control waits for
stage 2, when the Panorama sweeps at the same height: the Panorama has no observer height today (`PanoramaData.kt:249`),
and a low-height parameter is small but aloft needs the 200 km range, the coarse windows and a measured time cap, the work
the plane idea already prices; shipping the control for the Horizon view alone would be the divergence ADR 0077 forbids.
B designs three interfaces nobody has seen; A ships the use as fast but repeats the branching; D puts a fake position
where the recorder and navigation read it. The owner decides the strings, the time zone and the control's form.

## What would change this recommendation

- T510 merges without a closed `ViewSource` in `shared` (then the model is written fresh).
- Stage 1's measurement shows a changed centre still costs more than one request an interval (then the poll fix is
  redesigned before any following source).
- The replay design or the one-clock proposal needs a holder of its own: stage 5 becomes its own model.
- The owner wants the place kept across restarts or synced (a stored format, a proposal, ADR 0033).
- Users split on the default height (a setting, ADR 0044).

## Predictions (checkable)

- When stage 2 merges, no file under `app/horizon/`, `app/panorama/` or `app/skylist/` reads the fix, the point or an
  altitude for the view's place except through the resolver (a grep in the report).
- Stage 1's report: four centre changes within one 20 s interval make one feed request (`GET /aircraft` `polls`).
- When stage 4 merges, a followed flight's requests in an hour stay within 3600 / interval plus two.
- Stage 5's design pass adds a source case and changes no field of `ViewFix`.

## Claims to verify

- T510's types as quoted: `git show task/T510:shared/src/commonMain/kotlin/io/github/jasondorjeshort/dystopo/horizon/ViewMark.kt`.
- The "first" poll on a centre change: `AircraftPoller.kt:164-170`; `SkyViewEffects.kt:105-113`.
- The Panorama's constant eye height: `PanoramaData.kt:249`; `devtool panorama --eye-m` (`PanoramaCommand.kt:92`).
- The Horizon view's real-height sweep and the cache band: `Gnss.kt:392-394`, `:618-632`; `LookDown.kt:42-63`.
- The tracker prunes by age only and has no per-query record: `AircraftTracker.kt:174-177`, `onFetch`.
- No Wi-Fi gate: `AircraftPoller.pauseReason()`; ADR 0023. Quota and interval: `Aircraft.kt:177-180`, `sources.json`.
- The sun's zone is the phone's: `HorizonData.kt:507`.
- Whether `shared` holds a geoid model that could give the undulation at the centre: unverified.
- The survey's prior art (PhotoPills from search summaries only).

## Critic's objections and responses

1. Serious, a changed centre polls at once, outside the interval. Checked: `request` sets `lastPollAt = 0` for a first ask
   and the effect releases and re-asks on every centre change. **Accepted**: stage 1 fixes the request path with a test
   and a measured count; What exists and Gating restated; the reversal condition now names the measurement.
2. Serious, the Panorama has no observer height. Checked: `PanoramaData.kt:249` passes `Viewshed.EYE_HEIGHT_M`.
   **Accepted with change**: not the critic's (a) (low heights in the Panorama, aloft documented as divergent), because a
   Horizon/Panorama height divergence is not allowed; the control moves to stage 2 with the Panorama's height.
3. Serious, `Clock` pre-empts the one-clock proposal. **Accepted**: removed; time comes from the one clock when it lands,
   `HorizonUi.date` meanwhile; "Flights show live only." left with it.
4. Serious, "as of" has no honest source and the wait is undefined. Checked: `atMs` is the tick's time, the tracker keeps
   the old circle under `LIVE`. **Accepted**: a per-centre answered state, a waiting line, the line's time from that poll;
   the time zone listed as an owner question with a recommended default.
5. Minor, the height section misread the code; the band swallows small edits; a silent clamp. **Accepted**: corrected;
   exact match for user-set heights; the height in effect shown.
6. Minor, no source-by-height table; resolver inputs incomplete; no-ground case. **Accepted**: the table and inputs.
7. Minor, one tracker observer; the geoid at a far place. **Accepted**: the tracker stays the phone's; the sky card from
   the eye; the undulation a documented divergence.
8. Minor, `/agree` missing. **Accepted**: added.
9. Minor, nothing checkable; boilerplate exit cost. **Accepted**: Predictions; C's exit cost in files.
10. Minor, the rename rides with the model. **Accepted**: step 0, its own mechanical commit.
Also from the review's table: the Flightradar24 line corrected (free sessions limited, not an account gate).
