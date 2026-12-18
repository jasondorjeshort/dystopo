# 0086. Flights at a chosen point, the view location's height and a followed flight, decided together

Date: 2026-12-18
Status: under review

## Question

The owner's answer of 2026-12-18 on `docs/ideas/2026-12-15-flights-at-a-chosen-point-and-a-view-location-you-control.md`
("Proposal first, whole idea") asks for the whole idea to be decided in one proposal before any pass is built: (1) where
the flight poll centres while the sky views stand at a chosen point, (2) the view location's model (a height: ground, eye
height, a typed number, a flight level; "in the air"; following a flight), (3) the place line a shared screenshot carries.
The use: a screenshot sent to a friend showing the aircraft she should see in her sky now.

**ADR 0085 (2026-12-15) already accepted most of part 1 and the frame of part 2** (a `ViewLocation` model staged on T510's
`ViewSource`: stage 1 flights at a chosen point with the poll fix, stage 2 a height in both views, stage 4 `Aboard(hex)`
deferred), and the board queues it (`docs/TASKS.md`, "High, no wave guaranteed"). The triage Question of 2026-12-18 did
not cite it. This proposal therefore (a) re-examines part 1 with the request budget written out, and confirms or amends
ADR 0085; (b) decides what ADR 0085 left open or deferred: the height control's entries and where it lives, "in the
air", following a flight (stage 4, brought forward to a decision now, built later), and the place line. In ten years:
one resolved view location read by every sky view, each source one case, the feed's requests bounded by the interval
whatever the place does, and a screenshot that says by itself where, how high and when.

## Constraints that matter here

- Platforms: JVM and Android now, iOS later (`shared` commonMain pure Kotlin); permissive licences; offline first; every
  feature agent-drivable (devtool command, debug route) with unit tests in `shared`; agents write all code; ADR 0025.
- ADR 0077: every view reads the same inputs; the view location is one documented divergence from the phone's position;
  the Horizon view, the Panorama and the Sky list never stand at different heights for one place; a new reader joins `/agree`.
- ADR 0078 and ADR 0068: one show key for flights in every view, one data switch (Flight tracking).
- Fair use of the shared feed (`CLAUDE.md`; `sources.json` `adsblol-live`: 500 requests a UTC day per IP without a key,
  429 with Retry-After): one request per refresh interval whoever asks (`AircraftPoller` KDoc), no bulk, own User-Agent.
- ADR 0023: no Wi-Fi gate. ADR 0031: what users see is built in alpha and shown; ADR 0044: a setting only where practice
  or users split. No other product names in user-visible text. A new data flow is flagged, not guessed (ADR 0031).
- ADR 0085 rule 8 and T510 (the owner, 2026-12-13): the place is held in memory only, kept on the way back to the map,
  let go only by "Back to here" or an opening at the fix.
- The owner, 2026-11-20 (T317): a view of another place must never read as your own sky.
- The owner, 2026-11-21 (`docs/ideas/2026-11-20-the-view-from-that-plane.md`): the view from a plane is **frozen at the
  tap**; the 2026-12-15 idea asks for a view that **moves with** the aircraft. The two answers conflict (part 2c).

## What exists (read on `main`, 2026-12-18)

- **Holder.** T510 merged with ADR 0085's step 0 names: `ViewSource` (`Here` | `At(point, via)`), `ViewVia` (longPress,
  search, peak, kept, debug), `ViewLocationRule` in `shared/.../horizon/ViewLocation.kt`; the app holder
  `app/horizon/ViewLocationHolder.kt`; `HorizonUi.point` reads it (`HorizonScreen.kt:175-176`). Stage 1 is not built:
  no `Height`, no resolver, no `layersOff`.
- **Gate.** `HorizonPlace.layers(effective, moved, down)` and `disabled` (`shared/.../horizon/HorizonPlace.kt:95-121`)
  turn Satellites and Flights off at a chosen point with one sentence, `HERE_ONLY`. The three screens pass
  `flightsAt = fix?.takeIf { layers.flights }` (`HorizonScreen.kt:395`, `PanoramaScreen.kt:193`, `SkyListScreen.kt:167`).
- **Poll.** `AircraftPoller` (`app/aircraft/AircraftPoller.kt`): one loop, the latest ask decides the query (`:244`),
  centre rounded to 0.1 degree, one request per `AIRCRAFT_REFRESH_S` (default 20 s, `AircraftRules.REFRESH_DEFAULT_S`).
  A first ask resets `lastPollAt` and polls at once (`:164-170`); `SkyViewEffects.kt:105-111` releases and re-asks on
  every centre change, so each change is a request outside the interval (ADR 0085 rule 1, unfixed).
- **The map's layer does not poll the fix.** `AircraftLayer.askForTheView` (`:261-268`) asks for the map viewport's
  centre and corners; it releases while a sky view is open (`FlightAsks.mapReason` `horizonViewOpen`). So "one centre at
  a time" already holds and "the map's layer keeps the fix's" is not today's behaviour (the idea's framing corrected).
- **Cache.** None on disk (ODbL, memory only). The tracker keeps aircraft by age (`AircraftRules.staleS` 30 s,
  `dropS` 60 s at 20 s; `STALE_INTERVALS` 1.5), with no record of which query an aircraft came from.
- **Height.** `HorizonUi.altitudeFor` (`HorizonScreen.kt:217-218`): a point's `altM` (debug `POST /horizon/ui?altM=`),
  else the fix's altitude while Flying or looking down, else eye height. The Panorama sweeps at
  `Viewshed.EYE_HEIGHT_M` always (`PanoramaData.kt:312`); the Sky list's `PanoramaData.request` (`SkyListScreen.kt:188`)
  takes no height. Aloft is 300 m above ground (`LookDown.AIR_MIN_M`); kept horizons match within
  `LookDown.sameHeight`'s band.
- **`viewFrom`** (T321, T469; `HorizonScreen.kt:314-317`): a picked peak's "View from here", now one way into the holder
  (`openAt(..., ViewVia.PEAK)`), carrying the peak's tagged height into the summit rule. It is a way in, not a control.
- **Look-down** (T408, `LookDown.down`): orientation from the activity or the view's toggle, separate from where.
- **Place line.** `HorizonPlace.line` (`HorizonPlace.kt:179-192`): "Your location", "At <name>, <distance> <dir> of
  you" or "<distance> <dir> of you"; no height, no time. No in-app share of a sky view: the screenshot is the system's.

## Prior art

From the survey of 2026-12-18 (`out/w58/survey-flights-chosen-point.md` in the main checkout; ADR 0039, its feed
section ADR 0044), with ADR 0085's survey of 2026-12-15 behind it:
- **No app found shows live aircraft in a sky or camera view at a place the phone is not at.** Flight trackers' camera
  views use the phone's fix and compass; "another place" is their map or a 3D scene. Part 1 has no precedent to copy; the
  feed's terms shape it.
- **Height**: where a viewpoint moves it is a place plus an optional height, default the ground at eye level; a typed
  height is an advanced or API control (two terrain-panorama apps' embed APIs take an altitude or offset; a globe app
  shows and sets the eye altitude freely).
- **Following a flight** is a 3D or cockpit mode on a selected aircraft in two flight trackers (one paid for the full
  form), never a state of a sky view.
- **The picture's label**: nobody found prints place, height and time on a screenshot; data age is told in help text
  ("a few seconds", "about 30 s"). Part 3 is novel (ADR 0031: build in alpha, the owner adjusts).
- **Feed**: the registry's 500 a UTC day per IP against a README that says "no rate limits" (the API repository archived
  2026-11-19); treat the registry as the rule. A point query `/v2/point/{lat}/{lon}/{nm}` and the used
  `/v2/lat/.../lon/.../dist/...` both reach 250 nm.

## Request budget (the arithmetic every part-1 option is held to)

| Interval (s) | Requests an hour, one centre | 500 a day last | Two centres each at the interval | Two alternating |
|---|---|---|---|---|
| 10 (minimum) | 360 | 1.4 h | 720 an hour, 0.7 h | 360, each centre every 20 s |
| 20 (default) | 180 | 2.8 h | 360, 1.4 h | 180, each every 40 s (past `staleS` 30 s) |
| 60 | 60 | 8.3 h | 120, 4.2 h | 60, each every 120 s |
| 180 (maximum) | 20 | 25 h (the whole day) | 40, 12.5 h | 20, each every 360 s |

The budget is the address's, shared by the map, the sky views and any other phone behind the same IP (a household's
router). A centre change today adds one request at once (the "first" path); a followed flight at cruise crosses a
0.1 degree cell roughly every 40 to 60 s, so without ADR 0085 rule 1 it would add up to 90 requests an hour.

## Part 1: where the flight poll centres

### 1A. The view location replaces the fix as the sky views' centre (ADR 0085 stage 1, confirmed)

The sky owner (`FlightAsks.SKY`) asks at the resolved view location; the map keeps asking at its own viewport and still
releases while a sky view is open, so one centre at a time. Moving parts: the three `flightsAt` lines read the resolver;
`SkyViewEffects.kt:105-111` replaces the ask in place (no release between); `AircraftPoller.request` polls a first ask at
once only when no poll ran within the interval (the rule pure in `shared` beside `FlightAsks`, ADR 0085 rule 1); a
per-centre answered state (rule 2) so a new place shows a waiting line, not the old circle's aircraft under `LIVE`.
Budget: column 2, unchanged from today. "Back to here" restores the fix's centre through the holder; nothing else to do.
Cost: a new place waits up to one interval (20 s) for its first answer. Exit cost: the three lines and the effect revert;
the pure rule stays useful. User settings: none; the interval is already one (Settings, 10 to 180 s).
Passes: inside P1 below. Done when: `FlightAsksTest` (four centre changes in one interval make one request; a first ask
after a quiet interval polls at once); `GET /aircraft` `polls` over a replayed hop sequence (`devtool aircraft
--record`'s file through the poller's `replay`) shows one request per interval; on the emulator a chosen point near
Mont Blanc with a recorded file draws aircraft in the Horizon, Panorama and Sky list, `/agree` reports one centre.

### 1B. Two centres while the point is far from the fix

The poller holds two sky queries (the fix and the point) and serves both. Two forms: both each interval (column 4, the
day's budget halves to 1.4 h at the default) or alternating (column 5: the budget holds, each centre is answered every
40 s, past `staleS` so every aircraft at both places is drawn stale half the time; `staleS` would have to scale with the
centre count). Moving parts: a list of queries per owner in `AircraftPoller`, a per-query tracker partition (the tracker
has no query record today), the answered state per centre, a reader for the fix's aircraft while the views stand
elsewhere. **No reader exists**: the sky views draw one place, the map does not ask while they are open. The only
consumer would be a later "aircraft near me" alert or a split view. Exit cost: the partition in the tracker. User
settings: none. Passes: P1 plus about 0.7 for the partition and the stale rule. Done when: the same tests with two
centres, `polls` at twice or at one per interval, stale share measured.

### 1C. One wider circle covering both while they are near

When the fix and the point are within the radius limit together (both inside 250 nm of their midpoint), one query
centred between them at the radius reaching both; else 1A. Budget: column 2. Moving parts: a cover rule in `shared`; the
answer is larger (a 250 nm circle over a busy region is several hundred aircraft, bytes per poll measured first); the sky
views filter by Sky range from the eye anyway. Gains the fix's aircraft for a reader that does not exist (as 1B), for a
point near enough to matter only when the friend is close. Exit cost: the rule. Settings: none. Passes: P1 plus 0.3.

**Part 1 choice: 1A.** It is the only option inside today's budget with a reader for everything it fetches. 1B and 1C
answer a question nobody asks yet; either returns if a reader of the fix's aircraft while away is wanted.

## Part 2: the view location's model

### 2a. Height: where it lives and what it offers

- **2a-i. In the holder, per source (ADR 0085 rule 4, confirmed).** `Height` = `Ground` | `AboveGround(m)` |
  `AboveSea(m)` | `FromSource`, part of the `ViewLocation` beside the source; the resolver turns it into one `ViewFix`
  that all three views read. Entries offered at `At`: Ground (default; the summit rule on a named peak, as `viewFrom`
  gives today), Eye height is Ground (the 1.7 m is always added), Above ground (typed), Above sea level (typed; a flight
  level typed as `FL350` read as 350 x 100 ft above sea level, an approximation stated on the line, since a flight
  level is a pressure altitude), In the air (part 2b). A height set at `Here` makes an `At` at the fix (rule 4). Exit
  cost: the type and resolver (memory only, nothing migrates). User settings: none (the survey's one practice: ground by
  default). Where shown: one control on the place line's band, the same in the Horizon view and the Panorama (and the
  Sky list's header), waiting for the owner's look.
- **2a-ii. A second control, independent of the source.** A session `viewHeight` beside `lookOverride` in `HorizonUi`,
  applied to any source. Simple to add, but it survives a change of place (a 10,000 m height carried from a summit to a
  valley floor), it has no answer for `FromSource` (a followed flight's own altitude), and `altitudeFor` grows a third
  branch per source; ADR 0085 rejected this shape (its option A) for the same reasons. Exit cost low. Settings: none.
- **2a-iii. A synced setting for the default height, with 2a-i per place.** A Settings row "View height" (Ground,
  eye, a number). Practice does not split (survey: ground at eye level everywhere), so ADR 0044 gives no ground; a new
  synced key is a format change (ADR 0033). Kept only as the reversal path.

**Prerequisite either way (ADR 0077):** the Panorama and the Sky list sweep at the resolved height before any control
ships. Low heights are a parameter (`PanoramaData.kt:312`); aloft needs the 200 km range and coarse windows the Horizon
view already uses aloft, its time measured with `devtool panorama --eye-m` at Rainier and capped (ADR 0085 stage 2).

### 2b. "In the air"

- **2b-i. A height entry, not a switch (ADR 0085 rule 4).** "In the air" is `AboveGround(m)` at or above 300 m with a
  default the owner picks (draft: 3,000 m), so the long range applies and the summit rule drops; looking down stays the
  view's own toggle, and the view offers it (its existing button) without turning it on. One concept (height), one
  control. Settings: none.
- **2b-ii. A switch that stands the view aloft and looks down** (the survey's item 3: T408's look-down without a phone
  in the air). It couples where and which way, which T408 kept apart (`LookDown.down` reads the activity and the
  override); turning it off has two possible meanings (back to the ground, or look up again). Settings: none.

Choice: 2b-i. 2b-ii returns if the owner's look finds the entry hidden.

### 2c. Following a flight

- **2c-i. A source case, `Aboard(hex)`, moving with the aircraft (ADR 0085 stage 4).** Entered from the aircraft card
  (`app/aircraft/AircraftCard.kt`, a new button) and the sky views' flight pick, `via` flight; the resolver reads the
  tracker's moved-up position each second, `Height.FromSource` (geometric altitude, else barometric with the line saying
  so); the mark (`ViewLocationOverlay.kt`) gains the track as a wedge. The poll centre is the aircraft's rounded position
  (1A's rule keeps it to one request per interval; prediction: an hour's requests at most 3600 / interval + 2). When the
  aircraft is lost (dropped after `dropS`, landed, out of coverage) the view stays at its last position as an `At`
  (`via` flight) and the line says so, never snapping home. Needs 2a's Panorama aloft. Exit cost: the case and its
  readers. Settings: none. Pass: P3, about 1.5.
- **2c-ii. Frozen at the tap (the owner's answer of 2026-11-21).** "View from this flight" makes an `At` at the
  aircraft's moved-up position and altitude as of the tap, `via` flight; the line says "as of"; a "Move to the flight"
  action re-takes it. No moving observer, no per-second re-sweep (a Panorama aloft re-swept as the place moves 250 m/s is
  the cost 2c-i carries: the sweep's pacing, `SweepPacing.kt`, decides how often). Smaller (about 1.0) and inside the
  2026-11-21 answer. Exit cost low; 2c-i can replace it later as a new case.
- **2c-iii. A separate follow mode beside the source** (a `following: hex?` in `HorizonUi` that rewrites an `At` each
  poll). Two holders of "where", against ADR 0085's one closed source and ADR 0077; rejected on the same grounds as 2a-ii.

Choice: the owner's (the two answers conflict). Recommended: 2c-ii first, since the screenshot use needs no moving
observer and its pass is smaller; 2c-i when the owner confirms "moves with it" is wanted over the 2026-11-21 answer.

### 2d. Where it is stored

Memory only (ADR 0085 rule 8): height and source together in `ViewLocationHolder`; a process death returns to `Here`.
A persisted last place or height is a new stored format (a proposal, ADR 0033) and waits for the owner to ask.

## Part 3: the place line on the shared screenshot

What it must state: the place (named, or coordinates), the height in effect when it is not the ground, and when the
aircraft positions are from. Drawn positions are moved up to the frame's time from the last answer (`AircraftTracker`),
so the honest stamp is the last answered poll at this centre (ADR 0085 rule 2), not the frame's clock.

- **3A. One amber line, extended.** "At <place>, <height>, flights as of <time zone>" on the existing band
  (`HorizonPlace.line` returns the parts; the screen joins them). The relative offset "<distance> <dir> of you" stays
  off this line at a chosen point when flights draw, because a screenshot sent on reveals the sender's distance and
  direction from the friend's place (a privacy point the owner may overrule). Moving parts: `PlaceLine` gains `heightM`
  and `flightsAsOfMs`. Exit cost low. Settings: none. In P1 (time) and P2 (height).
- **3B. The line plus a stamp in the plot.** The place line as today; a small "Flights <time zone>" stamp drawn inside
  the plot's corner, so a cropped screenshot keeps it. Two places to read; the stamp crowds the round plot at font scale
  2.0. Exit cost low. Settings: none.
- **3C. A share action that writes a captioned image.** "Share this view" renders the plot with a caption footer
  (place, height, time, the attribution "Flights: ADSB.lol contributors (ODbL)" the source requires on a shown map) and
  opens the share sheet. Moving parts: an offscreen render of each view, a `FileProvider` path (`DiagnosticDump.kt`
  already shares a file this way), a new user flow (flagged, ADR 0031). Exit cost: the flow and its render. About 1.25.

Time format and age: an absolute time, since a relative age ("12 s old") is false by the time the friend reads it.
Whose clock is ADR 0085's open owner question (default the phone's time with its zone abbreviation). Waiting (no answer
since the centre changed): "Flights: waiting for the first answer here"; offline or limited: the existing quota line.

Choice: 3A now; 3C as a later pass if the owner wants the attribution and caption guaranteed in what is sent.

## Recommendation

1A, 2a-i with 2b-i and 2d, 2c-ii, 3A: ADR 0085 confirmed for parts 1 and 2's frame, amended by adding the entries, the
flight-level reading, the frozen flight view as stage 4's first form and the place line's parts. Passes, each with a
debug route and devtool command and `shared` tests (ADR 0085 rule 9's `/viewlocation`, `/agree`, `devtool viewlocation`):

- **P1 (1.8, = ADR 0085 stage 1 plus 3A's time):** model, resolver, `layersOff`, the poll rule, answered state, flights
  at a chosen point, Satellites' own reason. Done when: as 1A; the "as of" time equals `answeredAtMs`; the line omits the
  offset at a chosen point; `ViewLocationTest`, `FlightAsksTest`; frames at Mont Blanc from a point with a recorded file.
- **P2a (1.0, no control):** the Panorama and Sky list sweep at the resolved height; `devtool panorama --area rainier
  --eye-m 3000` and `10000` timed and capped; `/agree` shows one height across the three views at
  `POST /viewlocation?height=agl:3000`. **P2b (1.0):** the height control (2a-i, 2b-i, `FL` parsing in `shared` with
  tests), the line's height. Done when: two typed heights inside the old band keep two horizons; the frames at both font
  scales; strings in the report.
- **P3 (1.0):** "View from this flight", frozen (2c-ii), from the card and the sky pick; `POST /viewlocation?source=flight&hex=`
  over a replayed file; the line "From <flight>, <altitude>, as of <time>". Done when: one extra request at most for the
  hop; the frames aloft at Rainier from a replayed aircraft.
- **Waiting for the owner's look (ADR 0031):** every string here ("Flights as of <time>", the waiting line, the
  Satellites reason, the height entries, "In the air"'s default, "View from this flight", "Move to the flight"), the
  control's form, the offset dropped from the line, the "as of" clock, and 2c-i against 2c-ii.

## What would change this recommendation

- The owner wants the view to move with the aircraft now (2c-i in P3, after P2a's aloft measurement).
- A reader of the fix's aircraft while the views are elsewhere is wanted (1B or 1C).
- P1's `polls` count shows more than one request per interval over the hop sequence (the poll rule is redesigned first).
- The feed's real limit proves lower than 500 or a key becomes required (the interval's floor rises; following waits).
- P2a's measured aloft sweep does not fit the cap at 10,000 m (the In the air default drops, or the Panorama aloft is
  coarser and documented).
- Users split on the default height (2a-iii, ADR 0044).
- The owner wants the caption and attribution guaranteed in what is sent (3C).

## Claims to verify

- The feed's limit: `sources.json` `adsblol-live` `updateCadence` (500 a UTC day per IP, 429) against the public README
  ("no rate limits"), https://github.com/adsblol/api and https://api.adsb.lol/api/openapi.json; unverified which holds.
- The map asks its viewport, not the fix, and releases under a sky view: `AircraftLayer.kt:261-268`,
  `FlightAsks.mapReason`.
- The first-ask path: `AircraftPoller.kt:162-171`; the effect's release on a centre change: `SkyViewEffects.kt:105-111`.
- Alternating centres pass `staleS`: `AircraftRules.STALE_S`, `STALE_INTERVALS`, `staleS` in `aircraft/Aircraft.kt`.
- The Panorama's and Sky list's fixed eye height: `PanoramaData.kt:312`, `SkyListScreen.kt:188`.
- A cruise aircraft crosses a 0.1 degree cell every 40 to 60 s (0.1 degree of latitude is about 11 km; 230 m/s).
- `FL350` as 10,668 m above sea level differs from the geometric altitude by up to a few hundred metres with the
  day's pressure (standard atmosphere): unverified figure.
- The 2026-11-21 frozen-at-the-tap answer: `docs/ideas/2026-11-20-the-view-from-that-plane.md`, its dated paragraph.
- No in-app share of a sky view exists today (searched `ACTION_SEND`: open-with and the diagnostic dump only).
- The survey's prior art; several of its help pages returned 403 (its Gaps line).

## Critic's objections and responses

(none yet)
