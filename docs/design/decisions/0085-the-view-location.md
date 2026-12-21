# 0085. The view location: one tracked place the sky views stand at

Date: 2026-12-15
Status: accepted for the technical parts (the model, the poll fix, the staging); what humans see is left to the owner, below

Record: proposal `../proposals/0085-the-view-location.md` and `../proposals/0085-critic-review.md` (ten objections, all resolved in the Decision).

## Context

The owner (2026-12-15, alpha 57 report; idea `docs/ideas/2026-12-15-flights-at-a-chosen-point-and-a-view-location-you-control.md`)
wants one tracked "view location" the sky views (Horizon, Panorama, List) look from: a source (the phone's GPS, a picked
point; later a typed position, a followed flight, a replayed track), a height, and its own mark on the map. First use:
aircraft shown at a chosen point, so a screenshot tells a friend what she should see; satellites there stay off with a
reason. T510 (wave 58) built the first holder, the closed `ViewSource` (`Here` | `At(point, via)`), `ViewMark.after` and
the near-black pin; it is not yet on `main`.

What forced the shape (read from the code, 2026-12-15, checked by the critic):
- ADR 0077: every sky view reads the same inputs; the view location is one documented divergence from the phone's
  position, and the Horizon view and the Panorama never stand at different heights for one place. The Panorama sweeps at a
  constant eye height at every place (`PanoramaData.kt:249`); the Horizon view sweeps at the real height
  (`Gnss.kt:618-632`).
- The flight poll: an owner with no kept ask polls at once (`AircraftPoller.kt:164-170`) and the sky views' effect
  releases and asks again on every centre change (`SkyViewEffects.kt:105-113`), so a changed centre requests outside the
  interval. The tracker keeps the old circle's aircraft under `LIVE` (`AircraftTracker.kt:174-177`). The feed allows 500
  requests a UTC day per IP (`sources.json` `adsblol-live`); ADR 0023 (no Wi-Fi gates), ADR 0078 and ADR 0068 (one show key).
- ADR 0031 and ADR 0044: what users see is built in alpha and shown; a setting only where practice splits.
- Time is the one-clock idea's (`docs/ideas/2026-11-21-one-clock-for-the-whole-app-past-and-future.md`), not this model's.
- Survey (ADR 0039; proposal "Prior art"): a picked point plus GPS is universal, height is ground plus a typed offset,
  location-bound layers are computed for the chosen place, the mark is a distinct pin.

## Decision

Option C of the proposal, as revised: a `ViewLocation` model in `shared` entered through T510's closed `ViewSource`, cases
added only by the pass that builds them. Staged:

- **Step 0, mechanical.** T510's `ViewPlace`, `ViewSource`, `ViewMark` renamed to `ViewLocation` names in a commit with
  nothing else in it (or a fix-up on `task/T510` before it merges: the coordinator's call).
- **Stage 1, the model and flights at a chosen point.** `Here` and `At` only. A `Height` type and a pure resolver to a
  `ViewFix` in `shared/.../horizon/ViewLocation.kt`, with heights in use today (`Ground`, the summit rule, `FromSource` at
  the fix, the debug `altM`). `layersOff` replaces `HorizonPlace.disabled/reason`: Flights on at `At`, Satellites off with
  their own reason (looking down keeps its rule). The three `flightsAt` lines (`HorizonScreen.kt`, `PanoramaScreen.kt`,
  `SkyListScreen.kt`) read the resolved place. The poll fix, answered state, debug surface and strings as below. **No height
  control users see.**
- **Stage 2, height in both views.** The Panorama sweeps at the resolved height, below and above 300 m above ground (its
  range aloft measured with `devtool panorama --eye-m` and capped); only then does the height control ship, in both views
  at once. This is how ADR 0077 holds: no Horizon/Panorama height divergence ever ships.
- **Stages 3 to 5 (deferred, below).**

Rules the critic's objections settled:

1. **A changed poll centre never polls outside the interval.** On a centre change the sky views replace their ask in place
   (no release between); a first ask polls at once only when no poll ran within the interval. The rule is pure, in `shared`
   beside `FlightAsks`, with a test ("several centre changes inside one interval make one request"); the stage report gives
   `polls` from `GET /aircraft` over a replayed hop sequence. Cost: a new place may wait up to one interval for its first
   answer.
2. **Answered state per centre.** The poller records the last successful poll per query. A centre that has not answered
   shows a waiting line on the Flights layer, not an empty sky; offline or limited, it says so. The place line's time is
   that poll's ("Flights as of <time>"). `ViewFix.asOfMs` is only for a source's own position time (an aircraft, a track
   point), null for `Here` and `At`.
3. **No `Clock` in the model.** The view location takes its day and time from `HorizonUi.date` as today, and from the one
   clock when that proposal lands. A replay's relation to the clock is decided by the clock proposal or stage 5's own.
4. **Source by height** (`groundM` null where no terrain is held): `Here`: no control in stage 1; default the fix's altitude
   while Flying or looking down, else eye height (as today). `At` (stage 2): `Ground`, `AboveGround(m)`, `AboveSea(m)`;
   default `Ground`, the summit rule on a named peak; with no ground known `AboveSea` as given, the others wait for
   terrain and the line says so. `Aboard` (stage 4): `FromSource`. A height set at `Here` makes it an `At` at the fix
   (T510's `chosen` already turns a point near the fix without a height into `Here`). `AboveSea` under the ground is
   clamped to eye height and the line shows the height in effect. "In the air" is 300 m or more above ground (long range,
   no summit rule); look-down stays its own toggle.
5. **Resolver inputs:** the source and height; the fix (position, altitude, undulation); the activity and the look-down
   override (`altitudeFor`'s inputs); the ground at the place (nullable); later the aircraft view and the track.
6. **Kept horizons.** A user-set height matches a kept horizon exactly; the 30 m / 5 % band (`LookDown.sameHeight`) stays
   for heights from the fix. A test covers two typed heights inside the band.
7. **The tracker keeps the phone as its observer** (the map's nearest order and JSON unchanged). The sky views' card takes
   its distance from the eye, as `HorizonFlights.of` computes it. The phone's geoid undulation applied at a far place (tens
   of metres of altitude) is a documented divergence in `docs/reference/android-horizon-view.md`.
8. **State lives in memory only** (T510, the owner): no synced setting, no persisted place; a process death returns to
   `Here`. "Back to here" releases any source to `Here`; system Back and the switch's "Map" keep the place.
9. **Debug surface.** `GET /viewlocation`: `{source: {kind, via}, height: {mode, valueM, inEffectM}, fix: {lat, lon, altM,
   groundM, aloft}, layersOff: {layer: reason}, flights: {centre, answered, answeredAtMs}, marker}`; `POST
   /viewlocation?source=here|at&lat=&lon=&height=ground|agl:<m>|msl:<m>`. `GET /agree` (`AgreeRoutes.kt`) reports per sky
   view the place, the height in effect and the flights' centre against the resolved fix (ADR 0077: a new reader joins
   `/agree`). `devtool viewlocation --area rainier --at <lat>,<lon> [--height agl:<m>] [--aircraft <recorded file>]` prints
   the resolved fix, layers off and aircraft placed, offline. `ViewLocationTest` in commonTest. Public areas only.
10. **Identifier.** T510's pin unchanged (never blue, never a waypoint's shape); its card adds the height from stage 2.
11. **User settings (ADR 0044): none.** Defaults from the survey's single practice. A setting returns only if users split on
    a default height.

Out of scope: any stored or synced place; injecting positions into `app/Position.kt`; any clock.

### Left to the owner (ADR 0031)

These are NOT decided here; the technical model allows each.
- **The time basis of the "Flights as of" line.** Stage 1 default until the owner says: the phone's time with its zone
  abbreviation ("Flights as of 14:32 PST"), unambiguous for the friend and needing no zone lookup; the owner may change it
  (alternatives: the place's local time, which needs an offline zone lookup; UTC).
- **The height control's form and entries** (stage 2); the proposal's entries ("Ground", "Above ground", "Above sea
  level", "In the air") are drafts.
- **Every new string**, including "Satellites show only at your location: they are the ones your phone hears.", "Flights
  as of <time>", the waiting line, and "<distance> from the view location". Built in alpha and shown in the task report
  (ADR 0031); the owner adjusts.

### Deferred items and the trigger that revives each

| Item | Trigger |
|---|---|
| Stage 3: a typed position (`At`, `via = typed`); hop history (a stack of sources) | Stage 2 merged and the owner wants either |
| Stage 4: `Aboard(hex)`, following an aircraft, its heading as the mark's wedge | Stage 2 merged and the Panorama aloft measured; its own pass, poll count checked (prediction below) |
| Stage 5: `Along(track, cursor)`, a replayed or scrubbed track | Its own proposal after the 2026-12-01 design pass and the one-clock proposal |
| One clock for the app | The one-clock proposal; the view location then reads it |
| A place kept across restarts or synced | The owner asks (a stored format: a proposal, ADR 0033) |
| A height setting | Users split on the default height (ADR 0044) |
| The geoid undulation at the centre | `shared` holds a geoid model (unverified today) and the far-place error matters on a plot |

## Rejected alternatives

- **A. Minimal: lift the flights gate, add a height field.** Fastest to the first use, but each later source adds its own
  branch through `HorizonUi`, `altitudeFor`, `flightsAt` and the place line; the layer rule stays one "moved" boolean that
  cannot give separate reasons; height is absolute only with no place for "above ground" or the clamp; the Panorama would
  diverge. It is the fallback if stage 1 does not fit one pass.
- **B. A `ViewLocation` with all sources at once.** Designs three interfaces nobody has seen (`Aboard` needs the
  Panorama aloft, unmeasured; `Along` needs a scrubber whose design pass has not run and raises the clock question) in one
  large diff across files other lanes edit.
- **D. The view location as a simulated fix.** Injecting into `app/Position.kt` (as the debug replay does) breaks ADR 0077's
  one position and T317's rule: the puck, recorder, navigation, readout, widget and card read the fake, each needing a
  guard; a recorded track or trip report could carry a fake fix at a friend's place; the injection path would live in
  release builds; Satellites would still be the phone's.

## Consequences

Easier: one answer to "where does the sky stand" for three views and later iOS; separate reasons per layer; the feed's
request count bounded by the interval whatever the centre does. Harder: a new place waits up to one interval for flights;
the Panorama must learn a height (stage 2) before any control ships, so the first use arrives without a height control.
Costs: a short mechanical rename pass; stage 1 one implementer pass (pure model and tests, the poll fix and its test, about
six app files, a route, `/agree`, a devtool command, a tour step); stage 2 one pass with a measurement. Stage 5 may need the
type changed (memory only: a refactor, no migration). The feed's unkeyed allowance makes growth in flight features fragile.
Exit cost, in files: `HorizonScreen.kt`, `PanoramaScreen.kt`, `SkyListScreen.kt`, `SkyViewEffects.kt`, `HorizonData.kt`,
`PanoramaData.kt` and `HorizonRoutes.kt` read `HorizonUi.point` and `altitudeFor` again and `HorizonPlace.disabled/reason`
return; nothing is stored. Supersede if T510 merges without a closed `ViewSource` in `shared`, if stage 1's measurement
shows a changed centre still costs more than one request an interval (the poll fix is redesigned first), or if replay or
the one-clock proposal needs a holder of its own.

Predictions (the trigger scan reads these):
- Prediction, check when stage 1 merges: four centre changes within one 20 s interval make one feed request (`GET
  /aircraft` `polls`, in the stage report).
  Outcome 2026-12-21, read early at P1a (T530): held; four hops within 3 s made one request (the circle-fit trigger).
- Prediction, check when stage 2 merges: no file under `app/horizon/`, `app/panorama/` or `app/skylist/` reads the fix, the
  point or an altitude for the view's place except through the resolver (a grep in the report).
- Prediction, check when stage 4 merges: a followed flight's requests in an hour stay within 3600 / interval plus two.
- Prediction, check when stage 5's design pass runs: it adds a source case and changes no field of `ViewFix`.

## Amendment 2026-12-18: following, the height entries and the place line

Proposal 0086 (the owner's "Proposal first, whole idea", 2026-12-18) and its critic review decide what this record left
open; the specification is `0085-following-and-the-place-line.md`. Stands: the model, rules 1 to 11, stages 1 and 2.
Changed: rule 1 becomes a feed-neutral request rule that also covers a return from the background and a settings change;
stage 1 splits into P1a (the rule, merged alone) and P1b; the sky layers' eye is the resolved fix always. Stage 4 is
`Following(target = (kind, id))` over a neutral moving fix, moving with the target (the owner, 2026-12-18: "I guess best
to move with the aircraft if we're 'following' it"; ships later), built after stage 2's measurement. The place line at a
chosen point names no distance or direction from the phone, gives a coarse place and "Flights as of 14:05 UTC-7" (the
owner, 2026-12-18: "No 'of you', coarse place"), which settles the time basis left to the owner above. Predictions:
- When P1a merges: `polls` over a replayed hop sequence equals elapsed time over the interval, rounded up; a background return adds none.
  Outcome 2026-12-21 (T530 merged): held in part. A background return added none, and hops inside the distance added none.
  The count did not equal elapsed time over the interval: 8 polls in 115 s at 20 s, because each poll past the distance
  restarts the interval; it equals the specification's own form (interval ticks plus one per hop past the distance, never
  two within 10 s; minimum gap 10.0 s), which is the one to check from now on.
- When P2a merges: a replayed cruise leg at 10,000 m makes at most 5 Panorama sweeps a minute.
- When the first non-aircraft kind is built: no field of `ViewFix` and not the resolver's signature changes.
