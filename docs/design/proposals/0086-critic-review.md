# 0086 critic review: flights at a chosen point, the view location's height and a followed flight

Date: 2026-12-18
Reviewed: `0086-flights-at-a-chosen-point-height-and-a-followed-flight.md` (status under review), `main` at c1f9dacb.
No Gradle and no emulator were run (a verify held the PC); everything below is from reading the code and records and
from the feed's public documents fetched today.

Verdict in one line: parts 1, 2a, 2b, 2d and 3A are right and stay inside ADR 0085; part 2c's recommendation is
overtaken by the owner's rulings of 2026-12-18 and its model names an aircraft where the owner now wants "a followed
public object"; the pass split puts the fair-use measurement in the same pass as the feature it guards. No blocking
objection; five serious, six minor.

## Rulings that arrived during the review (the owner, 2026-12-18, relayed by the coordinator)

Taken as settled, not argued here:
1. Following a flight **moves with the aircraft** ("best to move with the aircraft if we're following it"). This
   supersedes the 2026-11-21 "frozen at the tap". 2c-ii is therefore not the recommendation; 2c-i is.
2. Following is **another source of the view location**: the phone's fix is one followed thing, an aircraft another,
   ships next ("ship paths are also public and the same show and follow logic applies as to an airplane"). Ships are
   not built now; the model must take them without rework. Objection 2 judges the proposal against this.

## Claims verified

| Claim | Result | Evidence |
|---|---|---|
| The feed's limit: 500 a day per IP without a key, 429 with Retry-After, against a README saying "no rate limits" | **The registry holds; the README never said "none"; three details are new** | `https://api.adsb.lol/api/openapi.json` (fetched 2026-12-18, `info.version` 0.0.2): "No key: 500 requests/day per IP"; "Over quota returns `429` with a `Retry-After` header"; "Unkeyed traffic is limited per IP; the daily window is a fixed 24h bucket, not midnight UTC"; the 429 text names the window that tripped, "30-second, 1-minute, 1-hour or 1-day for unkeyed traffic"; "the sub-day windows allow bursts above the daily rate" (no figures published). `https://www.adsb.lol/docs/open-data/api/` ("published 2026-10-18, updated 2026-12-04") says the same 500 and describes the daily window as "a fixed 24-hour bucket aligned to the Unix epoch, not a midnight reset"; the two pages disagree on whether that boundary is UTC midnight. The archived repository's README (`https://github.com/adsblol/api`, "archived by the owner on Nov 19, 2026") reads "Rate limits are dynamic based on the environment load" and "In the future, you will require an API key which you can obtain by feeding adsb.lol": not "no rate limits", and superseded by the live pages. Key tiers now exist: "anonymous (30 days, no account): 500/day", "adhoc (free, request form): 1,000/day", "feeder ...: 7,200/day"; "Keyed traffic is limited per key". All `/v2/` paths are metered. Read through a fetch tool that summarises pages, so the quotes should be re-read by whoever edits the registry. Objection 6. |
| `/v2/point/{lat}/{lon}/{nm}` and `/v2/lat/.../lon/.../dist/...` both reach 250 nm | Confirmed, with a catch | Same document: radius 0 to 250 nm on both; the `lat/lon/dist` form, the one `sources.json` `url` and the app use, is listed as a **deprecated alias**. |
| The map asks its viewport, not the fix, and releases under a sky view | Confirmed | `AircraftLayer.kt:262-268` (`AircraftQuery.forView` of the viewport, `release` when `foregroundReason != null`); `:227-234` passes `skyOpen = HorizonUi.open`; `FlightAsks.mapReason` returns `horizonViewOpen`. |
| The first-ask path and the effect's release on a centre change | Confirmed | `AircraftPoller.kt:162-171` (`had == null` sets `lastPollAt = 0L` and ticks); `SkyViewEffects.kt:105-112` (keyed on `started`, the rounded centre and the sky range; `onDispose` releases). Note the key includes `started`: a return from the background is also a first ask today. |
| Alternating centres pass `staleS` | Confirmed; one figure wrong | `Aircraft.kt:128`, `:137`, `:144`: `staleS(20) = max(30, 1.5 x 20) = 30 s`; 40 s between answers passes it. "Drawn stale half the time" is a quarter (ages 30 to 40 s of each 40 s). Nothing rests on it: 1B is ruled out for fair use. |
| The Panorama's and Sky list's fixed eye height | Confirmed | `PanoramaData.kt:312` (`Viewshed.EYE_HEIGHT_M`); `SkyListScreen.kt:188` (`PanoramaData.request` takes no height). |
| A cruise aircraft crosses a 0.1 degree cell every 40 to 60 s | **Optimistic** | Arithmetic: 0.1 degree of latitude is 11.1 km, 48 s at 230 m/s; 0.1 degree of longitude is 7.9 km at 45 degrees north (34 s) and 5.6 km at 60 degrees (24 s); the centre is rounded on both axes, so a diagonal course changes it at the sum of the two rates; a tailwind ground speed of 300 m/s shortens all of them. 25 to 50 s is the honest range, so "up to 90 requests an hour" without rule 1 is nearer 150. Rule 1 bounds it either way. |
| `FL350` is 10,668 m; differs from geometric altitude by "up to a few hundred metres with the day's pressure" | Figure too small, cause misnamed | 35,000 ft x 0.3048 = 10,668 m (exact). The offset is mostly the air column's temperature, not the surface pressure: a column 10 K warmer than standard is about 4 % thicker (10 / 253), some 420 m at this level; with a 30 hPa surface anomaly (about 250 m) the two can pass 600 m. Arithmetic, not a cited source. Immaterial to the view (the horizon from 10.7 km moves by a few kilometres); the line's "about" covers it. |
| The 2026-11-21 frozen-at-the-tap answer | Confirmed, and superseded | `docs/ideas/2026-11-20-the-view-from-that-plane.md`, the dated paragraph: a multiple-choice pick of the recommended option, whose stated reason was cost (the downward band and the long range), both since built for the Horizon view (T408). Superseded by ruling 1. |
| No in-app share of a sky view | Confirmed | `ACTION_SEND` appears in `OpenWith.kt` (receiving), `reports/DiagnosticDump.kt` and `SaveFile.kt` only. |
| "The attribution ... the source requires" needs 3C to be in what is sent | **Wrong for two views** | The Horizon view and the Panorama already draw the credit on the plot while flights draw (`HorizonScreen.kt:514`, tag `horizonFlightsCredit`; `PanoramaScreen.kt:299`), so a system screenshot carries it. `app/skylist/` has no credit at all. Objection 7. |
| The survey's prior art | Not re-read | Its Gaps line is honest; nothing in the recommendation rests on a single app's page. |

Also read and found as the proposal says: `ViewLocation.kt` (closed `ViewSource`, `Here` and `At`, five `ViewVia`
keys, no `Height`); `HorizonPlace.kt:95-123`, `:179-191`; `HorizonScreen.kt:217-218`, `:395`; `PanoramaScreen.kt`
and `SkyListScreen.kt:167`; the budget table's arithmetic (500 / 360, / 180, / 60, / 20).

Two things the proposal does not state, found on the way:
- `HorizonData.flightsFor` (`HorizonData.kt:698`) takes the eye from the swept profile and, **without a profile, from
  the phone's fix**. At a chosen point with no terrain held or not yet swept, aircraft would be measured from the phone.
  Objection 9.
- The Panorama decides when to sweep again by the nearest ridge (`PanoramaData.kt:244`, `SweepPacing.moveThresholdM`,
  100 m to 1 km); the Horizon view aloft uses a threshold that grows with height (`Gnss.kt:388-389`,
  `LookDown.moveThresholdM`). Objection 1.

## The strongest case against the recommendation, and for the best alternative

With 2c settled by the owner, the live alternative is not an option letter but a scope: **build P1 and stop; let the
rest be ADR 0085's own staging**. The case: the owner's use is a screenshot of a friend's sky, which is P1 alone. ADR
0085 already decided the model, the poll rule, the answered state, the height table and the debug surface three days
ago; of this proposal's 4.8 passes, 1.8 restate stage 1, 2.0 restate stage 2, and the only new technical content is the
`FL` reading, a default for "In the air", the place line's parts and stage 4 brought forward. Deciding stage 4 before
stage 2's aloft measurement exists is the thing ADR 0085's option B was rejected for ("designs interfaces nobody has
seen"), and ADR 0085's trigger for stage 4 says so: "Stage 2 merged and the Panorama aloft measured".

Why I still side with deciding the whole idea now: the owner asked for exactly that ("Proposal first, whole idea") and
has since ruled on following; a decision is not a build, and the proposal keeps the builds staged. The rulings also
change the shape of stage 4 (a followed object, not an aircraft), and that is far cheaper to write into the model's
names before `Height.FromSource` and the resolver exist than after. What the alternative does win: the ADR that follows
should be an **amendment of ADR 0085** (stage 4's shape, the entries, the place line), not a second record that restates
stages 1 and 2, and stage 4 keeps its trigger (P2a's measurement) as a gate on the build.

On the four options the review was asked to press:
- **Frozen against moving.** Settled (ruling 1). For the record, the proposal's cost case for frozen was weaker than it
  read: the Horizon view already paces a moving observer aloft (built for a phone in a plane), so after P2a the
  increment of moving over frozen is the proposal's own 0.5 pass, and frozen-then-moving would have built two forms.
  Frozen also had defects of its own that carry over as requirements on moving: see objection 1.
- **Dropping "<distance> <direction> of you".** The privacy point is real (a distance and a 16-point bearing from a
  place the reader knows fix the sender to an arc), but the proposal's replacement is worse for a third party:
  objection 5.
- **The pass split.** Objection 3.
- **A captioned share image.** Not needed: objection 7.

## Does the model generalise to "follow a moving public object"?

Partly. What already generalises:
- 1A puts every sky layer's request at the **resolved view location**, whatever the source. Following a ship would
  centre the flights' poll on the ship and the ships' request on it too; following an aircraft centres a ship feed on
  the aircraft. No second centre, no new rule.
- ADR 0085 rule 1 (a changed centre never asks outside the interval) and rule 2 (answered state per centre) are about
  a centre, not about aircraft.
- `layersOff` is a table by layer; `FlightAsks`' KDoc already states the pattern as general ("an overlay is one data
  switch and one show key per view").
- "Lost: stay at the last position as an `At`, never snap home" applies to any followed object.

What hard-codes aircraft and would need to change (all cheap now: nothing is built, nothing is stored):
1. **The source case.** `Aboard(hex)` names a seat and an ICAO address. Make it `Following(target)` with
   `target = (kind, id)`; `kind` is `aircraft` now, `vessel` later (an MMSI). `ViewVia` gains one way in per kind or
   one `followed`.
2. **The resolver's input.** ADR 0085 rule 5 lists "later the aircraft view and the track". The resolver should take a
   neutral moving fix (`lat`, `lon`, `altM?`, `courseDeg?`, `asOfMs`, the altitude's basis, `lost`) that the app fills
   from whichever tracker holds the target, so `shared/.../horizon/` never imports the aircraft package.
3. **`Height.FromSource`.** It must be defined for a source with no altitude: a vessel resolves to the sea surface plus
   eye height (or a typed `AboveSea`, a bridge height). The proposal's "geometric altitude, else barometric with the
   line saying so" is the aircraft's row of a table that needs a second row.
4. **The poll rule's home.** "Replace in place; at once only when no request ran within the interval" is to be pure in
   `shared` "beside `FlightAsks`". Put it in a feed-neutral rule (interval and last request in, decision out) that
   `AircraftPoller` calls, so a second feed calls the same rule with its own interval. `AircraftPoller` is a
   singleton with its own tracker and quota; a ship feed is a sibling, not a mode of it.
5. **The contract is "positions for a circle", not "a poll".** One free ship source streams over a socket
   (below); stale and drop ages are per feed (a moored ship reports every few minutes; `staleS` 30 s is an aircraft's).
6. **The debug surface and strings.** `POST /viewlocation?source=flight&hex=` becomes `source=follow&kind=aircraft&id=`;
   `GET /viewlocation` `source` gains `{kind: "following", target: {kind, id}}`; the place line's parts name "the
   followed thing's label, its height if any, as of" rather than a flight.
7. **The mark.** The wedge takes a course from the neutral fix; nothing aircraft-specific.

With those, a ship is a new tracker, a `sources.json` entry, a data switch and a show key, one `kind`, and one row in
the height table: no change to `ViewFix`, the resolver's shape or the three views. That is the test ADR 0085's fourth
prediction already sets for stage 5 and it should be set for ships too (objection 11).

**A ship feed, checked cheaply (does not block):**
- Digitraffic (Fintraffic, Finland): `https://meri.digitraffic.fi/api/ais/v1/locations` takes `latitude`, `longitude`
  and `radius` (km), with `mmsi`, `from`, `to` (its OpenAPI document, fetched today); "Fintraffic's open data is
  licensed under the Creative Commons 4.0 By license", credit line "Source: Fintraffic / digitraffic.fi, license CC 4.0
  BY" (`https://www.digitraffic.fi/en/terms-of-service/`); no key found. Point plus radius, permissive, attribution
  only: it fits the aircraft feed's shape exactly, but covers Finnish waters. Rate limits and request headers were not
  on the pages read.
- A global free stream exists that needs a free key and takes bounding boxes over a WebSocket, in beta with no service
  level; its terms could not be read from a primary page today, and a key inside an open-source app is its own
  problem. Unverified.
- No global, keyless, permissively licensed point-plus-radius AIS feed was found. A ship layer would start regional or
  wait for a source; either way it gets its registry entry, licence and fair-use terms first (`CLAUDE.md`, Rules).

## Hidden coupling

- **The feed's keys.** The proposal treats "500 a day per IP" as the fixed ground. The feed now has key tiers, and a
  phone on mobile data usually shares its public address with many strangers (carrier NAT), so the unkeyed 500 is not
  the phone's or even the household's. A followed flight is the first feature that spends the day's allowance for as
  long as it is open. Shipping it decides, by default, that the project stays unkeyed until a 429 says otherwise; a
  per-install anonymous key or a project key in a public app are both decisions nobody has taken. Objection 6.
- **The place line as a publication.** Part 3 turns a status band into the caption of a picture meant to be sent. Its
  content rules (what locates whom, the credit, whose clock) then bind every later source: a ship's name, a typed
  position, a replayed track. Objection 5.
- **The poll rule and the map.** With rule 1 the map, returning from a sky view whose place was kept (T510), is a
  first ask that no longer polls at once: its viewport waits up to one interval where today it is immediate. The map
  has no waiting line. Objection 4.
- **`At` with a flight inside it.** Moot after ruling 1, but note for the record: frozen with "Move to the flight" would
  have needed an `At` that remembers a hex, the followed case in disguise.
- **ADR 0077.** P2a brings the Panorama and the Sky list to the resolved height; the proposal says so and gates the
  control on it. No coupling missed there.
- **Navigation, the recorder, sync, iOS.** None found; memory only, pure resolver.

## Mechanisms that refuse, and who lifts them

| Mechanism | Who lifts it, from where, mid-session | Does the message say so |
|---|---|---|
| Satellites off at a chosen point or a followed object | The user, "Back to here" on the band or the mark's card | The draft reason says why, not how to lift; the button sits on the same band. Acceptable; the words are the owner's. |
| Flights "waiting for the first answer here" after a centre change | Time only: up to one interval, which is the user's setting, **up to 180 s** | **No.** The line gives no time, and the only way to hurry it (changing the interval in Settings, which resets `lastPollAt`, `AircraftPoller.kt:187-191`) is undocumented and defeats the rule. Objection 4. |
| The feed's 429 | Time (Retry-After, which may be a 30-second window or the day's); debug `POST /aircraft?limit=0` | The existing line says the day's requests are spent ("about 0 requests left today (UTC)"), which is wrong when a sub-day window tripped. Existing behaviour, made more likely by following. Objection 6. |
| The app's own count of 500 | Not a refusal: `AircraftPoller.live` stops only on a 429's pause (`:310-320`); the count is advice | n/a |
| A height above ground where no terrain is held (ADR 0085 rule 4: "the others wait for terrain and the line says so") | The user, by going online or holding the area; a far place usually has none offline | The proposal does not restate the line or its lift, and P1's flights need an eye there before any height control exists. Objection 9. |
| A followed object lost (dropped, landed, out of coverage) | The user: "Back to here", or following again when it reappears | "Stays at its last position ... and the line says so": acceptable. Whether the view resumes by itself when the target reappears is not said. Objection 1. |
| `AboveSea` under the ground, clamped (ADR 0085 rule 4) | The user, a higher number | The line shows the height in effect. Fine. |
| A typed height that does not parse (`FL3500`, a unit slip) | The user, retyping | Not specified. Minor, inside objection 8. |
| The aloft sweep capped (P2a) | Nobody; a design limit | "The report says what the cap costs"; what the user is told is not specified. Inside objection 3. |

## Pre-mortem

Ten years on, the regret is that the picture people sent each other was designed as a status band. The sky view at a
friend's place became the thing Dystopo was known for, and what travelled with it was whatever the amber line happened
to say: for a place with no name, a friend's home to four decimals; a time in the sender's zone abbreviation that the
reader three zones away misread; in one view no credit for the feed. Each new source (a ship, a typed position, a
replay) added its own words to the same line. Meanwhile the feature rested on an unkeyed allowance counted per address
on networks where an address is shared by thousands; the first season of followed flights met 429s that the app
reported as "the day's requests are spent", the feed moved to keys, and the answer on file was to raise the interval.
The lines that should have caught it: under 3A, "the place (named, or coordinates)", and under "What would change this
recommendation", "a key becomes required (the interval's floor rises; following waits)", which answers a question
about identity with a number.

## Objections

1. **Serious: part 2c's recommendation is superseded, and 2c-i as written is not yet buildable as "moves with it".**
   Evidence: ruling 1. Beyond the ruling: (a) the Panorama re-sweeps on a nearest-ridge threshold of 100 m to 1 km
   (`PanoramaData.kt:244`), which at 230 m/s is a new place every 0.4 to 4 s, while the Horizon view aloft already
   uses the height-scaled threshold (`Gnss.kt:388-389`); 2c-i says only that "the sweep's pacing decides how often".
   (b) The followed aircraft is itself in the feed at zero distance from the eye; nothing says it is left out of the
   Flights layer, the Sky list and the card. (c) Whether the view resumes when a lost target reappears, and whether the
   Panorama's bearing turns with the course or only opens along it, are not said. (d) "Move to the flight" and the
   frozen line's strings fall away.
   Resolves it: 2c-i is the recommendation; P2a's "Done when" adds the aloft threshold for the Panorama with its sweep
   count over a replayed cruise leg (`pacing.sweepsRun` in `GET /panorama`); the followed target is excluded from its
   own view's layers; the loss rule states "no automatic resume; following again is the user's"; or the opposite, but
   stated; the bearing rule is one sentence. Stage 4 keeps ADR 0085's trigger: built after P2a's measurement.

2. **Serious: the model names an aircraft where the owner wants a followed public object.**
   Evidence: ruling 2; `Aboard(hex)`, "`via` flight", "`Height.FromSource` (geometric altitude, else barometric)",
   `POST /viewlocation?source=flight&hex=`, the poll rule "beside `FlightAsks`", ADR 0085 rule 5's "the aircraft
   view". The seven changes are listed under "Does the model generalise" above.
   Resolves it: the revision adopts `Following(target = (kind, id))`, the neutral moving fix as the resolver's input,
   the `FromSource` table with a no-altitude row, the feed-neutral request rule, and the neutral debug route, and says
   in one paragraph what a second kind adds (a tracker, a registry entry, a data switch, a show key, a `kind`). Ships
   themselves stay out of scope and get their own registry entry and fair-use reading first.

3. **Serious: P1 is 1.8 passes with the measurement that guards the feed inside the feature it guards; P3 is now 1.5.**
   Evidence: ADR 0085 sized stage 1 as "one implementer pass"; this proposal adds the "as of" time and the line's
   change and calls it 1.8 without splitting. Its own reversal condition ("P1's `polls` count shows more than one
   request per interval ... the poll rule is redesigned first") cannot act as a gate when the rule, the gate's lifting
   and the three screens land together. The rule and the per-centre answered state are pure, testable offline and
   already wrong on `main` (a return from the background and every map-to-sky switch is an at-once request today).
   Resolves it: P1a (about 0.8): the feed-neutral request rule, the replace-in-place effect, the answered state, the
   waiting line's inputs, `FlightAsksTest`, `polls` over a replayed hop sequence; it changes no gate and can merge
   alone. P1b (about 1.0): `Height`, the resolver, `layersOff`, flights at `At`, the Satellites reason, the line's
   parts, `/viewlocation`, `/agree`, `devtool viewlocation`. P3 splits the same way: the `Following` case, resolver
   and replay test first; the card's button, the pick and the mark's wedge second. P2a states what the user reads when
   the aloft cap bites.

4. **Serious: the waiting line has no lift and understates its wait; the same rule changes the map with no line at all.**
   Evidence: "a new place waits up to one interval (20 s)" is the default; the setting goes to 180 s
   (`Aircraft.kt:176`), so the first use (choose the friend's place, take the picture) can wait three minutes behind
   "waiting for the first answer here". The user's only lever is an accident of `settingsChanged`. On the way back to
   the map with the place kept, the map's ask is a first ask that today polls at once and under rule 1 does not.
   Resolves it, without re-opening rule 1: the waiting line says when ("Flights here in about 40 s", from the rule's
   own inputs, so it is pure and testable); the revision states the worst case as the interval in force, not 20 s;
   `settingsChanged` goes through the same rule; the map's state after a sky view is named (it shows the kept
   aircraft that fall in its view and its status line says waiting, or the proposal says why not). If the owner finds
   three minutes too long, the lever to offer is a cap on the wait at the default interval for a changed centre, with
   its request arithmetic written into the budget table; that is an amendment to rule 1 and should be put as one.

5. **Serious: the place line's content is decided for the sender's privacy and against a third party's.**
   Evidence: 3A drops "<distance> <direction> of you" "at a chosen point when flights draw" and states the place as
   "named, or coordinates". `HorizonPlace.coord` prints four decimals (about 11 m). The use is a picture of the sky at
   a friend's home, which usually has no name: the line would print her position to a house, on an image that can be
   forwarded, to protect an offset the sender chose to send to someone who mostly knows where the sender lives. The
   condition "when flights draw" also makes the line change shape with a layer toggle. And the offset is the line the
   owner approved for T317 ("never read as your own sky"); ADR 0031 flags a removed flow rather than guessing it.
   Resolves it: one rule for the line at a chosen point, independent of layers; for an unnamed place the picture
   carries no coordinates finer than the poll's own 0.1 degree, or a nearest named place where the map holds one; the
   offset's fate is put to the owner as a closed choice with both pictures (keep as today; move it to the mark's card
   and off the band; drop it), not shipped as a default. The whole line then goes in the task report (ADR 0031).

6. **Minor: the registry is right on the number and stale on the rest; the proposal's fallback for a key is not one.**
   Evidence: the claims table. `updateCadence` says "a UTC day" where the feed says a fixed 24 h bucket (and its two
   pages disagree on the boundary); sub-day windows exist with unpublished limits, so the 10 s minimum interval is
   unverified against the 30-second and 1-minute windows; the `url` is the deprecated alias; key tiers exist. A 429
   from a sub-day window is shown as the day's limit (`AircraftSource.kt:16`, `AircraftText.quotaLine`).
   Resolves it: a chore corrects `sources.json` `adsblol-live` and `docs/reference/android-online.md` from the live
   pages and moves to `/v2/point`; the limited line reads its wait from Retry-After and does not claim the day is
   spent unless it is; the proposal's "What would change" names the key question as its own decision (unkeyed,
   per-install anonymous key, or none and a user-supplied key) with the trigger "a 429 seen outside the day's count
   in the field, or the feed's pages requiring a key". One measurement worth having before P3: a 10 s interval held
   for ten minutes from one address with `devtool aircraft --record`, inside its 240 allowance, to see whether a
   sub-day window answers.

7. **Minor: 3C is priced on a claim that is false for two views, and the third view has the gap.**
   Evidence: the Horizon view and the Panorama draw "Flights: ADSB.lol contributors (ODbL)" on the plot while flights
   draw; `app/skylist/` draws none.
   Resolves it: no share pass. 3A is enough for a system screenshot. The Sky list gains the credit while flights are
   listed (P1b). 3C stays a later idea with its honest reason: one tap instead of the system's gesture.

8. **Minor: figures.** The cell-crossing time is 25 to 50 s, not 40 to 60; the flight-level offset is several hundred
   metres and mostly temperature; "stale half the time" is a quarter; P3's "one extra request at most for the hop"
   contradicts rule 1 (no request outside the interval: the count over the hop is the interval's, not plus one). An
   unparsable typed height has no stated answer.
   Resolves it: corrected in place; `FL` parsing's tests include the refusals and the line they produce.

9. **Minor: at a place with no terrain held, flights would be measured from the phone.**
   Evidence: `HorizonData.kt:698` falls back to the fix's position when there is no profile. Offline first, a far
   place commonly has no terrain; online it has none for the first seconds.
   Resolves it: the eye for the sky layers comes from the resolved `ViewFix` always (sea level plus eye height when
   `groundM` is null, the line saying the height is unknown); `ViewLocationTest` covers `At` with no ground; the
   `devtool viewlocation` run at Mont Blanc is repeated with no terrain.

10. **Minor: the "as of" clock's default is the least readable choice for the reader of the picture.**
    A zone abbreviation is ambiguous across regions and is not computable in `commonMain` without platform data; the
    friend is by construction somewhere else. It is the owner's question (ADR 0085), so put it with objection 5's
    choice: a numeric offset ("14:32 UTC-8") is unambiguous and pure; the place's own time needs a zone lookup.
    Resolves it: the revision lists the three with one picture each and recommends the numeric offset.

11. **Minor: little here can fail later.** One prediction (a followed flight's hourly requests), inherited from ADR
    0085. "Exit cost low" appears three times with no file named; the ten-year sentence cannot be false.
    Resolves it: predictions the trigger scan can read. When P1a merges: `polls` over the replayed hop sequence equals
    the elapsed time over the interval, rounded up, and a background-and-return adds none. When P2a merges: a replayed
    cruise leg at 10,000 m makes at most N Panorama sweeps a minute (N from the measurement). When the first
    non-aircraft kind is built: it adds a `kind` and changes no field of `ViewFix` and no line of the resolver's
    signature. Exit costs in files, as ADR 0085 gives them.

## Recommendation

Accept the proposal's choices for parts 1, 2a, 2b, 2d and 3A (1A, 2a-i, 2b-i, memory only, one extended line): they are
right, they stay inside ADR 0085, and the feed's live documents confirm the budget they are held to. Revise 2c to the
owner's rulings: the view moves with the followed thing, and the case is `Following(target)` over a neutral moving fix
so that a ship is a new kind and not a new model (objections 1 and 2). Split P1 so the request rule and its measurement
merge before the gate lifts (objection 3), give the waiting line a time (objection 4), and put the place line's three
open contents (the offset, an unnamed place's precision, the clock) to the owner as one closed choice with pictures
before P1b's strings are written (objections 5 and 10). Record the result as an amendment to ADR 0085, not a parallel
ADR. Residual risks after that: the feed is unkeyed, counted per shared address, with sub-day windows nobody has
measured, and its key question is still untaken; the Panorama aloft is unmeasured until P2a, and stage 4 should not be
briefed before it; no global free ship feed was found, so "ships next" may start regional; the height control's form is
the owner's and may reshape the band. Confidence that the revised recommendation is the right one: about 80 percent;
that objections 1 to 5 are real as stated: high for 1(a), 3, 4 and 5 (read from the code and the proposal's own text),
high for 2 given the ruling, moderate for 1(b) and 1(c), which are omissions rather than errors.
