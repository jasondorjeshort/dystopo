# 0085 specification: following, the height entries, the place line and the passes (Amendment 2026-12-18)

Date: 2026-12-18
Under: ADR 0085, section Amendment 2026-12-18. Record: proposal `../proposals/0086-flights-at-a-chosen-point-height-and-a-followed-flight.md`
and `../proposals/0086-critic-review.md` (0 blocking, 5 serious, 6 minor; all resolved).

ADR 0085's model, rules 1 to 11 and stages 1 and 2 stand; this file adds to them. What humans see (every string, the
height control's form, the "In the air" default, the 5 km "Near" radius) is built in alpha and shown in the task report
for the owner to adjust (ADR 0031).

## 1. The poll centre and the request rule

- The sky views' flights poll at the resolved view location, whatever the source (proposal option 1A). Two centres and a
  wider covering circle are rejected while no reader of the fix's aircraft exists away from it.
- Rule 1 of ADR 0085 becomes a **feed-neutral rule** in `shared` (the interval, the last request's time and the ask's
  change in; now, at a time, or no out). `AircraftPoller` calls it on a first ask, a centre change, a return from the
  background and `settingsChanged` (`AircraftPoller.kt:162-171`, `:187-191`; `SkyViewEffects.kt:105-112` replaces the ask
  in place). A later feed (ships) calls the same rule with its own interval.
- The worst wait for a new place is the interval in force (up to 180 s). The waiting line states it ("Flights here in
  about 40 s"), from the rule's own inputs. The map, back from a sky view, asks under the same rule: it draws the kept
  aircraft in its view and its status line reads waiting until its answer.
- The eye for the sky layers is the resolved `ViewFix` always (`HorizonData.flightsFor`, `HorizonData.kt:698`, no longer
  falls back to the phone): with no ground held, sea level plus eye height, the line saying the height is unknown.

## 2. Height entries

- At `At`: Ground (default, eye height added, the summit rule on a named peak), Above ground, Above sea level, In the air.
- A flight level typed as `FL<nnn>` is `AboveSea(nnn x 100 ft)`, shown with "about" (a pressure altitude, several hundred
  metres off the geometric one). Unparsable input is refused with a line naming the accepted forms; tests cover refusals.
- "In the air" is an entry, `AboveGround(m)` at 300 m or more (draft default 3,000 m), not a switch; look-down stays its
  own toggle.
- Before the control ships, the Panorama and the Sky list sweep at the resolved height (ADR 0085 stage 2); the Panorama's
  re-sweep threshold aloft is `LookDown.moveThresholdM` (30 % of the height above ground), as the Horizon view's; where the
  measured aloft cap bites, the line says how far the land is drawn.

## 3. Following (stage 4 decided; built after stage 2's measurement)

- The owner, 2026-12-18: "I guess best to move with the aircraft if we're 'following' it" (supersedes 2026-11-21's
  "frozen at the tap"); "this is another special case of the 'view location', one is where it follows your location and
  another now is following an airplane"; ships later: "ship paths are also public and the same 'show' and 'follow' logic
  applies as to an airplane".
- Source case `Following(target)`, `target = (kind, id)`: `aircraft` with the ICAO hex now; `vessel` with an MMSI later.
  It replaces the `Aboard(hex)` ADR 0085 named. One `ViewVia` `followed`; ways in: the aircraft card and the sky views' pick.
- The resolver reads a **neutral moving fix** (`lat`, `lon`, `altM?`, the altitude's basis, `courseDeg?`, `asOfMs`,
  `lost`) the app fills from the target's tracker; `shared/.../horizon/` imports no feed package.
- `Height.FromSource` by kind: aircraft, the geometric altitude, else the pressure altitude, said on the line; a target
  without an altitude (a vessel), the sea surface plus eye height, or a typed `AboveSea`.
- The poll centres on the target's rounded position under section 1's rule. The target is left out of its own view's
  Flights layer, the Sky list and the nearest card. The view opens facing the course; the bearing is then the user's.
- Lost (no position for `dropS`, landed, out of coverage): the view stays at the last position, the line says so, the
  source stays `Following` with `lost` and resumes by itself when the target is seen again; "Back to here" lets go;
  nothing snaps home by itself. The mark gains the course as a wedge.
- A second kind adds a tracker, a `sources.json` entry with its licence and fair-use reading first, a data switch, a show
  key, a `kind` and a `FromSource` row; it changes no field of `ViewFix` and not the resolver's signature.
- Debug: `POST /viewlocation?source=follow&kind=aircraft&id=<hex>`; `GET /viewlocation` `source` reports
  `{kind: "following", target: {kind, id}, lost}`.

## 4. The place line at a non-`Here` source

- The owner, 2026-12-18: "No 'of you', coarse place". One shape whatever layers draw: the place, the height when not the
  ground, "Flights as of <time>" when flights draw. No distance or direction from the phone.
- The place: "At <name>" when chosen by name; else "Near <name>", the nearest named peak or town already held offline
  within 5 km (no new read); else coordinates to two decimals (about 1 km).
- The time: the phone's local clock with a numeric UTC offset ("Flights as of 14:05 UTC-7"), the last answered poll at
  this centre (rule 2), formatted in `shared` given the offset. This settles ADR 0085's open "as of" time basis.
- The Sky list draws the feed's credit while flights are listed (the Horizon view and the Panorama already do).
- At `Here` the line is unchanged. A privacy mode that might take this rule as its default is
  `docs/ideas/2026-12-18-privacy-mode-screenshots.md`'s, undecided. A captioned share image is not a pass.

## 5. Passes (sizes in implementer passes; each with a debug route or devtool command and `shared` tests)

| Pass | Size | Content | Done when |
|---|---|---|---|
| P1a | 0.8 | Section 1's rule, the answered state, the waiting line's time; no gate changes; merges alone | `polls` over a replayed hop sequence equals elapsed time over the interval, rounded up; a background-and-return adds none |
| P1b | 1.0 | ADR 0085 stage 1's model and flights at a chosen point, the eye from the `ViewFix`, section 4's line, the Sky list's credit, `/viewlocation`, `/agree`, `devtool viewlocation` | `ViewLocationTest` with and without ground; `devtool viewlocation` at Mont Blanc with a recorded file, with and without terrain; frames of the three views |
| P2a | 1.0 | Heights in the Panorama and Sky list, the aloft threshold and cap, no control | `devtool panorama --area rainier --eye-m 3000` and `10000` timed; one height in `/agree`; sweeps a minute over a replayed cruise leg |
| P2b | 1.0 | Section 2's control and `FL` parsing | two typed heights inside the old band keep two horizons; frames at font scales 1.0 and 2.0 |
| P3a | 0.8 | `Following`, the neutral fix, `FromSource` table, lost and resume, self-exclusion | unit tests; a replayed hour of following within 3600 / interval + 2 requests |
| P3b | 0.7 | The card's button, the sky pick, the wedge, the bearing rule | frames aloft at Rainier from a replayed aircraft; the target absent from its own layers |

Order: P1a, P1b, P2a, P2b, P3a, P3b. Before P3a: a 10 s interval held ten minutes from one address with `devtool
aircraft --record` (inside its 240 allowance) to see whether a sub-day window answers. A chore: the limited line stops
calling a sub-day 429 the day's limit, the request moves from the deprecated `/v2/lat/.../lon/.../dist/...` to
`/v2/point/...`, and `docs/reference/android-online.md` follows.

## 6. Deferred, with triggers

| Item | Trigger |
|---|---|
| The `vessel` kind | The owner asks for ships and a feed passes the registry (Digitraffic, CC BY 4.0, covers Finnish waters only; no global keyless feed found, 2026-12-18) |
| The feed key question (unkeyed, a per-install anonymous key, a user-supplied key) | A 429 outside the day's count in the field, the 10 s measurement answering 429, or the feed requiring a key |
| A capped first wait (an amendment of rule 1) | The owner finds the interval's wait too long at a chosen point |
| Two centres or a covering circle | A reader of the fix's aircraft while the views stand elsewhere |
| A captioned share image | The owner asks for one tap in place of the system screenshot |
