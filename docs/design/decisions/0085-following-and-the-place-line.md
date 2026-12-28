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
- The worst wait for a new place was the interval in force (up to 180 s); section 7 adds a distance trigger, so a move
  past the distance setting polls within about 10 s. The waiting line states the wait ("Flights here in about 40 s"),
  from the rule's own inputs. The map, back from a sky view, asks under the same rule: it draws the kept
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
| P1a | 1.2 | Sections 1 and 7's rule (time and distance settings), the answered state, the waiting line's time, section 7's holds and header budget; no gate changes; merges alone | `polls` over a replayed hop sequence equals the interval's ticks plus one per hop past the distance, never two within 10 s; hops inside the distance add none; a background-and-return adds none; a replayed 429 with and without `Retry-After` holds as section 7 says |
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
| The `vessel` kind | The owner asks for ships and a feed passes the registry (corrected 2026-12-27: the 2026-12-18 note that no global keyless feed exists was wrong. Candidate: Open Waters AIS, https://openwaters.io/api/ais/, anonymous, `/v1/vessels?bbox=`, free open-source apps allowed, licence and credit per record; its AISHub share may not be passed on raw from 2027-01-01; measured 2026-12-28 00:53 to 00:59 UTC, one sample, 1 by 1 degree boxes, AIS aids and base stations counted too: 9273 records at 16 ports, 2422 without AISHub's (a lower bound: one source is named per vessel); without them Los Angeles, Houston, Piraeus, Hong Kong, Cape Town, Santos and Mumbai are empty; Lagos and two open-ocean boxes were empty with them. Records name their `source`, so the app can leave AISHub's out. Fallback: Digitraffic, CC BY 4.0, Finnish waters only) |
| The key row of section 7 (shape settled there) | The operators' answer (Owner actions), a 429 outside the day's count in the field, the 10 s measurement answering 429, or the feed requiring a key |
| Two centres or a covering circle | A reader of the fix's aircraft while the views stand elsewhere |
| A captioned share image | The owner asks for one tap in place of the system screenshot |

## 7. The feed key and the first wait (decided 2026-12-18)

Two researchers and a critic (scratch, not kept; the critic read the feed's OpenAPI and made three requests). Facts
found: every position path is metered (`/v2/point/...` is the current one, the app's `/v2/lat/...` is its deprecated
alias; only `/0/me`, `/0/my` and the route set are free); metered answers carry `x-ratelimit-limit`, `-remaining` and
`-reset` (undocumented); keyless traffic has 30 s, 1 min, 1 h and 1 day windows, numbers unpublished, and a 429's body
names the one that tripped; an invalid key answers 401 with no keyless fallback; anonymous keys (no account, a
puzzle, a month) exist and the app cannot mint them.

**Rule 1 amended: the update interval has a time and a distance** (the owner, 2026-12-18: "the distance is the
relevant part, not dropping the time. We should have both a distance and a time setting for this update interval. But
the distance should be relatively large, as the query already covers a large area"; flying and driving alike).
- A poll comes on the time interval (the existing setting) or early when the view centre is more than the distance
  setting from the last answered centre, or the view no longer fits the last answered circle. The same rule in every
  mode: a hop, a pan, a moving phone, `Following`.
- An early poll waits a 2 s settle and never comes within 10 s of the last request (fair use, not a setting). No token
  bucket (with the floor it never binds).
- The distance setting's default is large and set in P1a by the survey rule (`benchmark.md`), not below the
  smallest query radius.
- The waiting line is "Flights here in about N s", N from this rule.

**Holds.** A 429 is held for its `Retry-After`, worded by the window its body names, with a clock time for a long hold
and its levers (another network; a key, once the row exists). The doubling backoff (60 s to 900 s, jittered) only for
an answer without a usable header. Never a computed midnight. The budget reads the feed's rate-limit headers; the
local count is the fallback and advice. All of this goes into P1a, with the chore's move to `/v2/point/...`.

**The key, shape settled, built on section 6's trigger.** No key by default; no bundled key; no project proxy. An
optional device-local "Flight feed key" row naming the feed (the owner, 2026-12-18: "Yes, name it"), sent as
`x-api-key` to the registry's host only: redirects off for that fetch, excluded from device transfer, redacted from
`GET /settings`. A 401 is its own state, lifted by clearing or replacing the key. A hold is scoped to the credential.
The help and the registry note say a key identifies its holder. About 0.7 of a pass.
