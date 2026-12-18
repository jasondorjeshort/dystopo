# 0086. Flights at a chosen point, the view location's height and a followed flight, decided together

Date: 2026-12-18
Status: promoted to ADR 0085 (amendment)

Record: `../decisions/0085-the-view-location.md`, section Amendment 2026-12-18, and its specification
`../decisions/0085-following-and-the-place-line.md`. Critic: `0086-critic-review.md` (11 objections, all resolved below).

## Question

The owner's answer of 2026-12-18 on `docs/ideas/2026-12-15-flights-at-a-chosen-point-and-a-view-location-you-control.md`
("Proposal first, whole idea") asks for the whole idea to be decided in one proposal before any pass is built: (1) where
the flight poll centres while the sky views stand at a chosen point, (2) the view location's model (a height: ground, eye
height, a typed number, a flight level; "in the air"; following a flight), (3) the place line a shared screenshot carries.
The use: a screenshot sent to a friend showing the aircraft she should see in her sky now.

**ADR 0085 (2026-12-15) already accepted most of part 1 and the frame of part 2** (a `ViewLocation` model staged on T510's
`ViewSource`: stage 1 flights at a chosen point with the poll fix, stage 2 a height in both views, stage 4 `Aboard(hex)`
deferred), and the board queues it (`docs/TASKS.md`, "High, no wave guaranteed"). The triage Question of 2026-12-18 did
not cite it. This proposal therefore (a) re-examines part 1 with the request budget written out, and confirms ADR 0085;
(b) decides what ADR 0085 left open or deferred: the height entries, "in the air", following (stage 4, decided now, built
after stage 2's measurement), and the place line. It is recorded as an amendment of ADR 0085, not a second record.

## Constraints that matter here

- Platforms: JVM and Android now, iOS later (`shared` commonMain pure Kotlin); permissive licences; offline first; every
  feature agent-drivable (devtool command, debug route) with unit tests in `shared`; agents write all code; ADR 0025.
- ADR 0077: every view reads the same inputs; the view location is one documented divergence from the phone's position;
  the Horizon view, the Panorama and the Sky list never stand at different heights for one place; a new reader joins `/agree`.
- ADR 0078 and ADR 0068: one show key for flights in every view, one data switch (Flight tracking).
- Fair use of the shared feed (`CLAUDE.md`; `sources.json` `adsblol-live`): one request per refresh interval whoever
  asks (`AircraftPoller` KDoc), no bulk, own User-Agent. The feed's terms are under "Feed terms" below.
- ADR 0023: no Wi-Fi gate. ADR 0031: what users see is built in alpha and shown; ADR 0044: a setting only where practice
  or users split. No other product names in user-visible text. A new data flow is flagged, not guessed (ADR 0031).
- ADR 0085 rule 8 and T510 (the owner, 2026-12-13): the place is held in memory only, kept on the way back to the map,
  let go only by "Back to here" or an opening at the fix.
- The owner, 2026-11-20 (T317): a view of another place must never read as your own sky.
- **The owner's rulings of 2026-12-18** (relayed by the coordinator, during the review):
  1. Following moves with the aircraft: "I guess best to move with the aircraft if we're 'following' it". This
     supersedes the 2026-11-21 "frozen at the tap" (`docs/ideas/2026-11-20-the-view-from-that-plane.md`).
  2. Following is a source of the view location: "this is another special case of the 'view location', one is where it
     follows your location and another now is following an airplane"; ships next, not built now: "ship paths are also
     public and the same 'show' and 'follow' logic applies as to an airplane". The model must take them without rework.
  3. The place line at a chosen point: "No 'of you', coarse place": no distance and direction from the phone; the place
     by its nearest public name, else coordinates rounded to about 1 km; the time as a local clock with a numeric UTC
     offset ("14:05 UTC-7").
  4. Privacy-mode screenshots are an idea for later (`docs/ideas/2026-12-18-privacy-mode-screenshots.md`, untriaged);
     the place-line rule here may later become that mode's default. Not decided here.

## What exists (read on `main`, 2026-12-18; checked by the critic)

- **Holder.** T510 merged with ADR 0085's step 0 names: `ViewSource` (`Here` | `At(point, via)`), `ViewVia`,
  `ViewLocationRule` in `shared/.../horizon/ViewLocation.kt`; the app holder `app/horizon/ViewLocationHolder.kt`;
  `HorizonUi.point` reads it (`HorizonScreen.kt:175-176`). Stage 1 is not built: no `Height`, resolver or `layersOff`.
- **Gate.** `HorizonPlace.layers`/`disabled` (`shared/.../horizon/HorizonPlace.kt:95-121`) turn Satellites and Flights off
  at a chosen point with one sentence, `HERE_ONLY`. The three screens pass `flightsAt = fix?.takeIf { layers.flights }`
  (`HorizonScreen.kt:395`, `PanoramaScreen.kt:193`, `SkyListScreen.kt:167`).
- **Poll.** `AircraftPoller` (`app/aircraft/AircraftPoller.kt`): one loop, the latest ask decides the query (`:244`),
  centre rounded to 0.1 degree, one request per `AIRCRAFT_REFRESH_S` (default 20 s; choices 10, 20, 30, 60, 120, 180 s).
  A first ask resets `lastPollAt` and polls at once (`:162-171`); `SkyViewEffects.kt:105-112` (keyed on `started`, the
  rounded centre and the Sky range) releases and re-asks, so every centre change and every return from the background is
  a request outside the interval; `settingsChanged` (`:187-191`) also polls at once.
- **The map's layer does not poll the fix.** `AircraftLayer.askForTheView` (`:261-268`) asks for the viewport's centre
  and corners and releases while a sky view is open (`FlightAsks.mapReason` `horizonViewOpen`): one centre at a time.
- **Cache.** None on disk (ODbL, memory only). The tracker keeps aircraft by age (`staleS` 30 s, `dropS` 60 s at 20 s),
  with no record of which query an aircraft came from.
- **The eye for flights.** `HorizonData.flightsFor` (`HorizonData.kt:698`) takes it from the swept profile, and without a
  profile from the phone's fix: at a chosen point not yet swept, aircraft would be measured from the phone.
- **Height.** `HorizonUi.altitudeFor` (`HorizonScreen.kt:217-218`): a point's `altM` (debug), else the fix's altitude
  while Flying or looking down, else eye height. The Panorama sweeps at `Viewshed.EYE_HEIGHT_M` always
  (`PanoramaData.kt:312`) and re-sweeps on a nearest-ridge threshold of 100 m to 1 km (`PanoramaData.kt:244`,
  `SweepPacing.moveThresholdM`); the Horizon view aloft uses a threshold growing with height (`Gnss.kt:388-389`,
  `LookDown.moveThresholdM`). The Sky list's `PanoramaData.request` (`SkyListScreen.kt:188`) takes no height.
- **`viewFrom`** (T321, T469; `HorizonScreen.kt:314-317`): one way into the holder (`ViewVia.PEAK`), not a control.
- **Place line.** `HorizonPlace.line` (`HorizonPlace.kt:179-192`): "Your location", "At <name>, <distance> <dir> of you"
  or "<distance> <dir> of you"; `coord` prints four decimals. The Horizon view and the Panorama draw the feed's credit on
  the plot while flights draw (`HorizonScreen.kt:514`, `PanoramaScreen.kt:299`); `app/skylist/` draws none. No in-app
  share of a sky view: the screenshot is the system's.

## Prior art

From the survey of 2026-12-18 (`out/w58/survey-flights-chosen-point.md` in the main checkout; ADR 0039, its feed section
ADR 0044), with ADR 0085's survey of 2026-12-15 behind it:
- No app found shows live aircraft in a sky or camera view at a place the phone is not at; flight trackers' camera views
  use the phone's fix; "another place" is their map or a 3D scene. Part 1 has no precedent; the feed's terms shape it.
- Height: a place plus an optional height, default the ground at eye level; a typed height is an advanced or API control.
- Following a flight is a 3D or cockpit mode on a selected aircraft in two flight trackers, never a sky view's state.
- Nobody found prints place, height and time on a screenshot; data age is told in help text. Part 3 is novel (ADR 0031).

## Feed terms (re-read 2026-12-18 from `https://api.adsb.lol/api/openapi.json`, `info.version` 0.0.2, and `https://www.adsb.lol/docs/open-data/api`)

- No key: 500 requests a day per IP; key tiers: anonymous (30 days, no account) 500, adhoc (free, request form) 1,000,
  feeder 7,200, sponsor up to 360,000. Every `/v2/` path is metered. Over quota: 429 with `Retry-After`; the 429 body names
  the window that tripped: "30-second, 1-minute, 1-hour or 1-day for unkeyed traffic"; "the sub-day windows allow bursts
  above the daily rate" (no figures published).
- The daily window: "a fixed 24h bucket, not midnight UTC" (OpenAPI); "a fixed 24-hour bucket aligned to the Unix epoch,
  not a midnight reset; use Retry-After to find when it ends" (docs page). An epoch-aligned 86,400 s bucket would end at
  00:00 UTC, so the two sentences disagree with their own arithmetic; `Retry-After` is the authority.
- `/v2/lat/{lat}/lon/{lon}/dist/{radius}`, the form the app uses, is marked deprecated; `/v2/point/{lat}/{lon}/{radius}`
  is its live twin (both to 250 nm). The archived repository's README said limits were "dynamic", never "none" (the first
  draft's claim was wrong).
- Unkeyed traffic is counted per public address; on mobile data that address is often shared (carrier NAT), so the 500 is
  not the phone's own.

## Request budget (the arithmetic every part-1 option is held to)

| Interval (s) | Requests an hour, one centre | 500 a day last | Two centres each at the interval | Two alternating |
|---|---|---|---|---|
| 10 (minimum) | 360 | 1.4 h | 720 an hour, 0.7 h | 360, each centre every 20 s |
| 20 (default) | 180 | 2.8 h | 360, 1.4 h | 180, each every 40 s (stale a quarter of the time: ages 30 to 40 s) |
| 60 | 60 | 8.3 h | 120, 4.2 h | 60, each every 120 s |
| 180 (maximum) | 20 | 25 h (the whole day) | 40, 12.5 h | 20, each every 360 s |

A centre change today adds one request at once. A followed aircraft changes the rounded centre every 25 to 50 s at cruise
(0.1 degree is 11.1 km of latitude, 7.9 km of longitude at 45 degrees north, 5.6 km at 60; both axes rounded), so without
ADR 0085 rule 1 following would add up to about 150 requests an hour; with it, none.

## Part 1: where the flight poll centres

### 1A. The view location replaces the fix as the sky views' centre (ADR 0085 stage 1, confirmed; chosen)

The sky owner asks at the resolved view location, whatever the source; the map keeps its viewport and releases under a
sky view. Moving parts: the three `flightsAt` lines read the resolver; the effect replaces the ask in place; a
**feed-neutral request rule** in `shared` (interval, last request and the ask's change in; "now", "at <ms>" or "no" out)
that `AircraftPoller` calls on a first ask, a centre change, a return from the background and `settingsChanged`, so a
second feed calls the same rule with its own interval; a per-centre answered state (ADR 0085 rule 2). Budget: column 2.
Worst wait for a new place: the interval in force, up to 180 s, not 20 s; the waiting line says when ("Flights here in
about 40 s", computed by the rule, pure and tested). The map after a sky view: a first ask under the same rule; it draws
the kept aircraft that fall in its view and its status line reads waiting until its answer. If the owner finds the wait
too long, the lever is an amendment of rule 1 (a changed centre waits at most the default interval), its cost added to
this table; not proposed now. Exit cost: `SkyViewEffects.kt`, the three screens' `flightsAt` lines and `AircraftPoller`'s
`request`/`settingsChanged` revert; the pure rule stays. User settings: none (the interval already is one).

### 1B. Two centres while the point is far from the fix (rejected)

Both each interval halves the day (column 4); alternating keeps the budget but every aircraft is stale a quarter of the
time at the default (column 5). Needs a tracker partition by query and a reader of the fix's aircraft while the views
stand elsewhere, which does not exist. Returns if such a reader is wanted.

### 1C. One wider circle covering both while they are near (rejected)

One query between them reaching both (within 250 nm); larger answers; the same missing reader as 1B. Returns with it.

## Part 2: the view location's model

### 2a. Height (2a-i chosen)

- **2a-i. In the holder, per source (ADR 0085 rule 4, confirmed).** `Height` = `Ground` | `AboveGround(m)` |
  `AboveSea(m)` | `FromSource`; the resolver gives one `ViewFix` all three views read. Entries at `At`: Ground (default;
  eye height always added; the summit rule on a named peak), Above ground (typed), Above sea level (typed; `FL350` read
  as 350 x 100 ft = 10,668 m above sea level, "about" on the line: a flight level is a pressure altitude, several hundred
  metres off the geometric one, mostly with the air column's temperature), In the air (2b). An unparsable entry
  (`FL3500`, a unit slip, a negative above-ground) is refused with a line naming the accepted forms; the parser's tests
  include the refusals. A height set at `Here` makes an `At` at the fix. Exit cost: `ViewLocation.kt`'s `Height` and
  resolver, the control's composable; memory only, nothing migrates. Settings: none.
- **2a-ii. A second control independent of the source** (a session `viewHeight` beside `lookOverride`): carries a height
  across places, no answer for `FromSource`, a third branch in `altitudeFor`; ADR 0085's rejected option A. Rejected.
- **2a-iii. A synced default height setting:** practice does not split, a synced key is a format change (ADR 0033). The
  reversal path only.

**Prerequisite (ADR 0077):** the Panorama and the Sky list sweep at the resolved height before any control ships, with
the Panorama's re-sweep threshold aloft taken from `LookDown.moveThresholdM` as the Horizon view's is. Where the aloft
sweep's measured cap bites, the place line says how far the land is drawn ("Land drawn to 150 km", a draft).

### 2b. "In the air" (2b-i chosen)

- **2b-i. A height entry, not a switch.** `AboveGround(m)` at or above 300 m with a default the owner picks (draft:
  3,000 m); long range, no summit rule; looking down stays its own toggle.
- **2b-ii. A switch that stands the view aloft and looks down:** couples where and which way, which T408 kept apart;
  "off" has two meanings. Rejected; returns if the owner's look finds the entry hidden.

### 2c. Following (2c-i chosen, generalised by ruling 2)

- **2c-i. A source case, `Following(target)`, moving with the target.** `target = (kind, id)`: `kind` `aircraft` (id the
  ICAO hex) now, `vessel` (an MMSI) later. The resolver takes a **neutral moving fix** (`lat`, `lon`, `altM?`, the
  altitude's basis, `courseDeg?`, `asOfMs`, `lost`) that the app fills from whichever tracker holds the target, so
  `shared/.../horizon/` never imports `aircraft`. `Height.FromSource` by kind: aircraft, the geometric altitude, else the
  pressure altitude with the line saying so; a target with no altitude (a vessel), the sea surface plus eye height, or a
  typed `AboveSea`. Ways in: the aircraft card (`app/aircraft/AircraftCard.kt`) and the sky views' pick, one `ViewVia`
  `followed`. Rules:
  - the poll centres on the target's rounded position under 1A's rule (no request outside the interval);
  - the target is left out of its own view's layers, the Sky list and the nearest card (it stands at the eye);
  - the Panorama re-sweeps on the height-scaled threshold (2a's prerequisite), its sweeps a minute measured;
  - bearing: the view opens facing the target's course, then the bearing is the user's (it does not turn with the course);
  - lost (no position for `dropS`, landed, out of coverage): the view stays at the last position with the line saying
    so ("Lost <label> at 14:05 UTC-7"), the source still `Following` with `lost`; it resumes by itself if the target is
    seen again, since the poll stays centred there; "Back to here" lets go; it never snaps home by itself;
  - the mark gains the course as a wedge from the neutral fix.
  A second kind adds a tracker, a `sources.json` entry with its fair-use reading, a data switch, a show key, one `kind`
  and one `FromSource` row; no change to `ViewFix`, the resolver's signature or the three views. Exit cost: the case, the
  neutral fix, the card's button, the mark's wedge; memory only.
- **2c-ii. Frozen at the tap** (the 2026-11-21 answer): superseded by ruling 1. Its "Move to the flight" would have needed
  an `At` remembering a hex, the followed case in disguise.
- **2c-iii. A follow mode beside the source:** two holders of "where", against ADR 0077. Rejected.

### 2d. Where it is stored

Memory only (ADR 0085 rule 8). A persisted place or height is a new stored format (a proposal, ADR 0033).

## Part 3: the place line on the shared screenshot (3A chosen, by ruling 3)

- **3A. One line, one shape at every non-`Here` source, whatever layers draw.** Parts: the place, the height when not the
  ground, "Flights as of <time>" when flights draw. The place: "At <name>" for a named peak or place chosen by name;
  else "Near <name>" for the nearest named peak or town the views already hold offline within 5 km (no new read); else
  coordinates to two decimals (about 1 km). No distance or direction from the phone. The time: the phone's local clock
  with a numeric UTC offset ("Flights as of 14:05 UTC-7"), pure in `shared` given the offset; it is the last answered
  poll at this centre (ADR 0085 rule 2), not the frame's clock, since drawn positions are moved up from that answer. The
  Sky list gains the feed's credit while flights are listed (the other two views draw it). `PlaceLine` gains `heightM`,
  `flightsAsOfMs` and the coarse place. At `Here` the line is unchanged. Whether this rule later becomes the default of a
  privacy mode is the privacy-mode idea's (ruling 4). Exit cost: `HorizonPlace.line` and the three screens' band.
- **3B. The line plus a stamp in the plot:** two places to read, crowds the round plot at font scale 2.0. Rejected.
- **3C. A share action writing a captioned image:** the credit is already on the plot in two views (the first draft's
  reason was false); its one gain is a tap instead of the system's gesture. A later idea, not a pass.

## Recommendation

1A, 2a-i, 2b-i, 2c-i as `Following(target)`, 2d, 3A, recorded as an amendment of ADR 0085. Passes (each with a debug
route or devtool command and `shared` tests; ADR 0085 rule 9's `/viewlocation`, `/agree`, `devtool viewlocation`):

- **P1a (0.8): the request rule.** The feed-neutral rule, the effect's replace in place, `settingsChanged` and the
  background return through it, the per-centre answered state, the waiting line's time; no gate changes; merges alone.
  Done when: `FlightAsksTest` and the rule's own test; `GET /aircraft` `polls` over a replayed hop sequence equals the
  elapsed time over the interval rounded up; a background-and-return adds none.
- **P1b (1.0): the model and flights at a chosen point.** `Height`, the resolver, `layersOff`, flights at `At`, the
  Satellites reason, the eye from the `ViewFix` always (sea level plus eye height with no ground, the line saying the
  height is unknown), the place line (3A), the Sky list's credit, `/viewlocation`, `/agree`, `devtool viewlocation`.
  Done when: `ViewLocationTest` (`At` with and without ground, the line's three place forms); `devtool viewlocation` at
  Mont Blanc with a recorded file, with and without terrain; frames of the three views at a chosen point.
- **P2a (1.0, after P1b): heights in the Panorama and Sky list, no control.** The sweep at the resolved height, the aloft threshold,
  the cap and its line. Done when: `devtool panorama --area rainier --eye-m 3000` and `10000` timed and capped; `/agree`
  one height across the three views at `POST /viewlocation?height=agl:3000`; sweeps a minute over a replayed cruise leg.
- **P2b (1.0): the height control.** 2a-i and 2b-i, `FL` parsing with refusals, the line's height. Done when: two typed
  heights inside the old band keep two horizons; frames at font scales 1.0 and 2.0; strings in the report.
- **P3a (0.8): `Following` in `shared`.** The case, the neutral moving fix, the `FromSource` table, the lost rule, the
  self-exclusion; `POST /viewlocation?source=follow&kind=aircraft&id=` over a replayed file. Done when: unit tests of the
  lost and resume rule; requests over a replayed hour of following within 3600 / interval + 2. Built after P2a merges.
- **P3b (0.7): the ways in and the mark.** The card's button, the sky pick, the wedge, the bearing rule. Done when: frames
  aloft at Rainier from a replayed aircraft; the target absent from its own layers.
- **Before P3a:** a 10 s interval held for ten minutes from one address with `devtool aircraft --record` (inside its 240
  allowance), to see whether a sub-day window answers.
- **Waiting for the owner's look (ADR 0031):** every string ("Flights as of <time>", the waiting line, "Near <name>", the
  Satellites reason, the height entries, "In the air"'s default, the follow button, "Lost <label>", the land-drawn line),
  the control's form, the 5 km for "Near".

## What would change this recommendation

- A reader of the fix's aircraft while the views are elsewhere is wanted (1B or 1C).
- P1a's `polls` exceeds one per interval over the hop sequence (the rule is redesigned before P1b).
- The 10 s measurement or field reports show a sub-day 429 (the minimum interval rises; following waits).
- The feed requires a key, or a 429 is seen outside the day's count in the field: then the key question is its own
  decision (stay unkeyed, a per-install anonymous key, a user-supplied key), not an interval.
- P2a's aloft sweep does not fit the cap at 10,000 m (the In the air default drops, or the aloft land is coarser).
- Users split on the default height (2a-iii); the owner wants the offset or finer coordinates back (a privacy mode).
- No ship feed fits the aircraft feed's shape anywhere useful (the `vessel` kind waits; the model still stands).

## Predictions (checkable)

- When P1a merges: `polls` over the replayed hop sequence equals the elapsed time over the interval, rounded up, and a
  background-and-return adds no request.
- When P2a merges: a replayed cruise leg at 10,000 m makes at most 5 Panorama sweeps a minute (230 m/s is 13.8 km a
  minute over `LookDown.moveThresholdM`'s 3 km at 10,000 m, `MOVE_SHARE` 0.3; a slower sweep makes fewer).
- When the first non-aircraft kind is built: it adds a `kind` and a `FromSource` row and changes no field of `ViewFix` and
  no line of the resolver's signature.

## Claims to verify

- The feed's terms as quoted under "Feed terms" (re-read 2026-12-18; the two pages' daily-boundary wording disagrees).
- A ship feed for a later `sources.json` entry, not added now: Digitraffic (Fintraffic) AIS,
  `https://meri.digitraffic.fi/api/ais/v1/locations` with `latitude`, `longitude`, `radius` (km), CC BY 4.0 ("Source:
  Fintraffic / digitraffic.fi, license CC 4.0 BY"), no key found, Finnish waters only; rate limits not read. No global,
  keyless, permissive point-and-radius AIS feed was found (the critic's read, 2026-12-18).
- The cell-crossing time (25 to 50 s) and the flight-level offset are arithmetic, not cited sources.
- The 5 km "Near" radius and the names held offline at a far place: unmeasured (P1b reports how often each form appears
  at the public areas).

## Critic's objections and responses

1. Serious, 2c superseded; moving not yet buildable (Panorama pacing aloft, the target in its own layers, lost and resume,
   bearing). **Accepted**: 2c-i chosen per ruling 1; P2a takes the height-scaled threshold with a sweep count; the target
   is excluded; lost stays and resumes by itself when seen again; the view opens on the course, then the bearing is the
   user's; stage 4 built after P2a.
2. Serious, the model names an aircraft. **Accepted**: `Following(target = (kind, id))`, the neutral moving fix, the
   `FromSource` table with a no-altitude row, the feed-neutral rule, `source=follow&kind=&id=`; ships out of scope.
3. Serious, the measurement rides with the feature; P3 too large. **Accepted**: P1a/P1b and P3a/P3b; P2a says what the
   user reads when the cap bites.
4. Serious, the waiting line has no time and the map changes silently. **Accepted**: the line gives the wait from the
   rule; the worst case is the interval in force (180 s); `settingsChanged` and the background return go through the
   rule; the map's state is named. A capped wait is offered as a later amendment of rule 1, not adopted.
5. Serious, the place line protects the sender against the friend. **Accepted with the owner's ruling 3**: one shape at
   every non-`Here` source; no "of you"; a named place, a near name, or two decimals; the privacy mode left to its idea.
6. Minor, the registry stale; the key fallback is not one. **Accepted**: "Feed terms" rewritten from the live pages;
   `sources.json` `adsblol-live` corrected in this change; the key question named as its own decision with triggers; the
   10 s measurement before P3a. The limited line's wording ("Daily flight data limit reached" on a sub-day 429) and the
   move to `/v2/point` go to a chore (reference `docs/reference/android-online.md`, `AircraftText.quotaLine`).
7. Minor, 3C priced on a false credit claim; the Sky list lacks the credit. **Accepted**: no share pass; the Sky list's
   credit in P1b.
8. Minor, figures. **Accepted**: 25 to 50 s; several hundred metres, mostly temperature; a quarter; P3's "one extra
   request" removed (the count is the interval's); refusals of a bad height specified and tested.
9. Minor, flights measured from the phone without a profile. **Accepted**: the eye from the `ViewFix` always (P1b).
10. Minor, the zone abbreviation. **Accepted with the owner's ruling 3**: the phone's clock with a numeric UTC offset.
11. Minor, nothing can fail. **Accepted**: three predictions above; exit costs in files.
