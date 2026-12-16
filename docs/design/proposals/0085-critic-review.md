# 0085 critic review: the view location

Date: 2026-12-15
Reviewed: `0085-the-view-location.md` (status under review), `main` at 66271a2a, `task/T510` at 362aebd7.

Verdict in one line: the direction (C, staged on T510's closed type) is right and D's rejection holds; stage 1 as written
rests on two claims the code contradicts (the poll's cost, the Panorama's height) and takes one decision that belongs to
another pending proposal (the clock). No blocking objection; four serious, six minor.

## Claims verified

| Claim | Result | Evidence |
|---|---|---|
| T510's `ViewSource`, `ViewMark.after`, `ViewPlace` as quoted; not on `main` | Confirmed | `git show task/T510:shared/.../horizon/ViewMark.kt`: sealed `ViewSource` with `Here` and `At(point, via)`, `ViewVia` of five keys, `ViewMark.after` releasing on `BACK_TO_HERE`, `OPEN_AT_FIX`, `DEBUG_CLOSE`; the KDoc names `Along(track, cursor)` and `Aboard(hex)`. `app/horizon/ViewPlace.kt`: Compose state, `set`, `release`, `setAltitude`. Neither file exists on `main`. |
| The poller polls one query, the latest request's | Confirmed | `AircraftPoller.kt:53-58` (KDoc), `:244` (`asks.entries.maxByOrNull { it.value.at }`). |
| "once per interval whoever asks" | **False for a changed centre** | `AircraftPoller.kt:164-170`: an owner with no kept ask is `first`, which sets `lastPollAt = 0` and ticks at once. The sky views' effect is keyed on the rounded centre and releases in `onDispose` before it asks again (`SkyViewEffects.kt:105-113` on `main`), so every centre change is a `first` ask and an immediate request. Objection 1. |
| The map releases while a sky view covers it | Confirmed | `AircraftLayer.kt:263-266`; `pauseReason()` (`:227-234`) passes `skyOpen = HorizonUi.open` to `FlightAsks.mapReason`. |
| All three sky views centre the request on the fix | Confirmed | `HorizonScreen.kt` (the `SkyViewHolds(... flightsAt = fix?.takeIf { layers.flights } ...)` line, within two lines of 380), `PanoramaScreen.kt:193`, `SkyListScreen.kt:167`. T510 changes only Back's ladder in `SkyViewEffects.kt`, not the poll. |
| Sky angles come from the profile's point | Confirmed | `HorizonData.kt:579-583` (`HorizonFlights.Eye.of(profile)`, the fix only without a profile); `HorizonFlights.of` measures every aircraft from that eye. |
| The tracker's distances are from the phone | Confirmed | `AircraftPoller.kt:253` passes `observer()` (`:345-348`, `Position.now()`) to `AircraftTracker.view`; `AircraftTracker.kt:228-234`. |
| The tracker keeps the old centre's aircraft until their drop time | Confirmed (was "unverified") | `AircraftTracker.kt:174-177` prunes by age only; `onFetch` never clears on a new query; `dropS` is 60 s at a 20 s interval and 450 s at 180 s (`Aircraft.kt:146-147`). The feed's state stays `LIVE` across the change. Objection 4. |
| No Wi-Fi gate on flights | Confirmed | `AircraftPoller.kt:221-226` (off, nobodyAsks, background); `live()` checks only that a network is up (`:313`); ADR 0023. |
| 500 a UTC day per IP, 20 s default | Confirmed in the repo's records | `Aircraft.kt` (`REFRESH_DEFAULT_S = 20`, `DAILY_REQUESTS = 500`, choices 10 to 180 s); `sources.json` `adsblol-live` `updateCadence`; finding `2026-11-20-aircraft-layer-sources-and-display.md` line 31. Not re-read from the feed's own site today (its API repository is archived). |
| Aloft from 300 m above ground | Confirmed | `LookDown.kt:36`, `:51`. |
| "a lower `altM` stands at eye height" | **Wrong reading** | `LookDown.kt:54` clamps to at least eye height; it does not reduce a height to eye height. `Gnss.kt:618-632` passes the real height above ground to `Horizon.sweep` in both branches; 300 m only picks the long range and drops the summit rule. A height of 25 m is swept at 25 m. Objection 5. |
| The Panorama honours a chosen point's `altM` | **It does not, and not at the fix either** | `PanoramaData.kt:249`: `LayeredSkyline.sweep(..., Viewshed.EYE_HEIGHT_M, p.summit)`, a constant. `aloftAt` (`:301-309`) only picks the names' purpose and is false for a chosen point. Objection 2. |
| D's injection path | Confirmed | `app/Position.kt:12-14`, `:32-33`: while fixes are injected only injected ones count, for every reader of the one position (ADR 0077 decision 2). The rejection reasoning is sound. |
| Prior art: PeakVisor | Confirmed | peakvisor.com/api: `lat`, `lng`, optional `alt`; without it "the camera stands on the ground at the point, at eye level". |
| Prior art: SkySafari | Confirmed | The location help page lists the four ways; elevation is one of the required details; a map pin gets "a best guess about the elevation and time zone". |
| Prior art: Flightradar24 | Partly | The cited article confirms "select an aircraft and then ... the 3D view button". It does not mention cockpit or outside views, and the limit is a number of free sessions (more by an advertisement or a subscription), not an account gate. Nothing rests on the difference. |
| Other prior art (Stellarium, PhotoPills, TPE, Google Earth, Organic Maps, OsmAnd) | Not re-read | Spot checks above agreed with the survey; none of these carries the recommendation. |

## The strongest case against C, and for the best alternative

The best alternative is A, and the case is this. The thing being modelled lives in memory, is stored nowhere, synced
nowhere and read by no other tool: by the project's own test it is barely a major choice, and A's exit cost is honestly
low. The owner's use (a screenshot of a friend's sky) is A plus an honest time line. C's extra value is entirely in
stages 3 and 4, and the proposal concedes that neither is designed: the Panorama aloft is unmeasured, the replay's design
pass has not run, and "stage 1's type may need a change when `Along` is designed". A model written before its two hardest
cases exist is a guess about them; the four ways in that "grew" in `HorizonUi` are cited as the cost of A, but T510 has
already folded them into one holder and one closed type, so most of what C promises over A is on `task/T510` today.

Why I still side with C: the height is a second axis (ground, above ground, above sea, from the source) that A leaves as a
bare `altM` with no way to say "above ground" and no place for the clamp; a pure resolver in `shared` with a test is the
cheapest way to give the three views one answer (ADR 0077) and iOS the same rule; and `layersOff` as a table is what lets
Satellites and Flights carry separate reasons. That is a stage 1 worth building. What A's case does win is scope: stage 1
should carry only what it can exercise (no `Clock`, no cases for `Aboard` or `Along` in the type, no promise about the
Panorama it cannot keep). With that cut, C's stage 1 is "A with a `Height` type, a resolver and a rule table", and the
later stages stay proposals of their own size.

## Hidden coupling

- **Clocks.** "The clock is part of the location" decides, in passing, the question of the pending one-clock proposal
  (`docs/ideas/2026-11-21-one-clock-for-the-whole-app-past-and-future.md`, Plan: a proposal; five ideas wait on it):
  whether time is app-wide (the map's shade, the sky views' date) or per view. Objection 3.
- **The flight feed.** The poll's centre becomes anything a source can produce. With `Aboard` that is a centre moving
  at cruise speed through the request path that polls at once on every change. Objection 1.
- **Navigation, the recorder, sync.** None found, and that is C's merit over D: nothing enters `app/Position.kt`, nothing
  is stored. One edge: the tracker has one observer for the map and the sky views. Objection 7.
- **ADR 0077's cross-check.** A new reader must join `/agree`; the proposal's debug surface does not. Objection 8.
- **iOS.** The resolver is pure and fits. `ViewVia` puts Android's ways in (long press, search, peak, kept, debug) into
  `shared`; harmless, but each new control adds an enum case to the model. Not an objection.

## Mechanisms that refuse, and who lifts them

| Mechanism | Who lifts it, from where, mid-session | Does the message say so |
|---|---|---|
| Satellites off at `At` and `Aboard` | The user, "Back to here" on the place line or the mark's card | The reason says "only at your location"; it does not name "Back to here". The wording is the owner's; the model allows it. |
| Flights off under `Recorded` ("Flights show live only.") | The user, by leaving the recording | No lift named. Stage 4; see objection 3, which removes it from this decision. |
| `AboveSea` clamped to eye height above the ground | The user, by typing a higher number | **Silent as proposed.** Objection 5. |
| `Aboard` whose aircraft drops out freezes as `At` | The user, "Back to here" or picking again | "as of <time>" is stated; acceptable. |
| Flights waiting for the first answer at a new centre | Time (one poll); nobody can hurry it | **No state and no message exist.** Objection 4. |
| The day's 500 requests, a 429 | Time (UTC midnight, Retry-After); unchanged by this proposal | The existing quota line says so. |
| The place held in memory, back to `Here` on process death | By design (T510, the owner) | Not a refusal. |

## Pre-mortem

Ten years on, the regret is that the view location became the app's second position and its second clock. It started as
"where the sky views stand", then took a time of its own for the replay, while the app-wide clock arrived separately for
the sun and the shade. Every feature after that (the sun on a route, the shadow forecast, planes that passed over a hike,
a navigation preview) had to choose between `Position` and the view location and between the app's time and the
location's, each choice was documented as a divergence because ADR 0077 allows documented ones, and `/agree` could list
them but not say which was right. The owner met the alpha 57 class of report again: two views, two places, two times.
The line that should have caught it is under Details: "**Time.** The clock is part of the location." A second, smaller
regret is the day the feed blocked the app's User-Agent after followed flights polled several times an interval; the line
that should have caught that is under Gating: "which costs nothing extra (the interval bounds requests, not the centre)".

## Objections

1. **Serious: the poll's cost claim is false as the code stands; a changed centre polls at once, outside the interval.**
   Evidence: `AircraftPoller.request` treats an owner with no kept ask as first and forces a poll (`:164-170`); the sky
   views' effect releases and asks again whenever the rounded centre or the sky range changes (`SkyViewEffects.kt:105-113`).
   Today that is rare because the centre is the fix. Stage 1 makes it one request per newly chosen point (a person's
   pace, tolerable, but not "the same count"); stage 2's hop history makes it one per step back; stage 3's `Aboard`
   crosses a tenth of a degree every 30 to 50 s at cruise speed, so at a 180 s setting the app asks four to six times as
   often as the user chose and the quota line's "about N h at this rate" is wrong; at the default 20 s every crossing
   restarts the interval early. The proposal's own third reversal condition ("a measurement shows a moving centre costs
   more than one request an interval") is met by reading the code. Fair use of a shared free feed is a project rule.
   Resolves it: stage 1 owns the fix. The owner's ask is replaced, not released, on a centre change, and a first ask
   polls at once only when no poll ran within the interval; the rule lives in `shared` beside `FlightAsks` with a test
   ("several centre changes inside one interval make one request"); the stage 1 report gives `requests` from
   `GET /aircraft` over a replayed hop sequence. The Gating paragraph is corrected in place.

2. **Serious: the Panorama has no observer height at all, so stage 1's height control is either a new ADR 0077
   divergence or much larger than costed.** Evidence: `PanoramaData.kt:249` sweeps at a constant eye height for every
   place; `aloftAt` changes only which names are read. The proposal lists this as "unverified; stage 1 must check it and
   make it read the resolved fix", but there is nothing to re-point: the sweep's height above the ground, its range from
   altitude and its time are the "Panorama aloft" work the proposal itself prices as large under B and schedules for
   stage 3. As written, a user who sets 3,000 m gets a Horizon view from 3,000 m and a Panorama from the ground under
   one place line, while the Constraints say ADR 0077 is "satisfied by construction".
   Resolves it: the ADR says which. Either (a) stage 1 passes heights below 300 m above ground to
   `LayeredSkyline.sweep` (it takes an eye height; `devtool panorama --eye-m` exists, so the cost can be measured without
   a device first) and for heights aloft the Panorama stays on the ground with a stated line and a documented divergence
   until stage 3; or (b) the height control ships for the Horizon view only and says so. Either way the stage 1 brief
   names the Panorama and the List explicitly and `/agree` reports each view's height (objection 8).

3. **Serious: `Clock` inside the view location pre-empts the one-clock proposal, and stage 1 would ship a type it cannot
   exercise.** Evidence: the 2026-11-21 idea's Plan is a proposal that "merges `SunClock` and the sky views' date
   (`HorizonUi.date`)" into one app-wide view time with "Back to now"; `HorizonUi.date` already exists
   (`HorizonScreen.kt:124`). Proposal 0085 neither cites that idea nor says how a location's `Recorded(atMs)` relates to
   the app's time or to `HorizonUi.date`; stage 1 builds `Clock` with only `Live`, which no test can distinguish from no
   clock. The pre-mortem above is this objection.
   Resolves it: remove `Clock` from the model this ADR decides. `ViewFix` keeps `asOfMs` as a fact about a source's
   position (when the aircraft or the track point was there). Whether a replay sets the app's time or carries its own is
   decided by the clock proposal or by stage 4's own proposal, citing each other. The "Flights show live only." string
   leaves this decision with it.

4. **Serious: "Flights as of <time>" has no honest source, and the state between choosing a place and its first answer
   is undefined; this is the first use's whole point.** Evidence: `AircraftView.atMs` is the tick's time, new every
   second (`AircraftPoller.kt:256`); the tracker keeps the previous centre's aircraft and its `LIVE` state across a
   centre change and has no notion of which query an aircraft came from. So in the seconds after a point is chosen (or
   for as long as the phone is offline or limited) the view at the new place shows whatever of the old circle overlaps,
   usually nothing, under a live state: a screenshot of an empty sky that is not known to be empty. `ViewFix.asOfMs` is
   the location's time, not the feed's; the proposal uses one name for both.
   Resolves it: the model carries, beside the resolved fix, the last successful poll whose query was the current centre
   (time, or none yet); the Flights layer at a place with none yet shows waiting, not an empty sky; the place line's time
   is that poll's; `GET /viewlocation` `flightsCentre` reports the centre, whether it has answered and when; a test with
   `POST /aircraft/replay` covers choose, wait, answer. One thing the model forces on the owner: whose time zone the
   line is in. The sky views use the phone's zone at a chosen point today (`HorizonData.kt:507`), and the screenshot goes
   to someone who may be in another; the question is the owner's (ADR 0031) but the ADR should list it with the strings.

5. **Minor: the height section misreads the code, the kept-horizon cache will swallow small edits, and the sea-level
   clamp is silent.** Evidence: heights between eye height and 300 m are swept at their real height (`Gnss.kt:618-632`),
   so "below it the eye height holds" is wrong and "In the air is a height of 300 m or more" is only about range. But a
   kept horizon answers any altitude within the larger of 30 m and 5 percent of the height (`LookDown.sameHeight`,
   `Gnss.kt:392-394`), a band made for GPS jitter: an edit from 5 m to 25 m above ground returns the kept horizon and the
   control looks dead. The proposal cites that keying as support. And `AboveSea` below the ground is clamped with no
   word to the user.
   Resolves it: a user-set height is matched exactly (the band stays for a height from the fix); a test for two typed
   heights inside the band; the control or the place line shows the height in effect when it differs from the one typed.

6. **Minor: the source by height table is not written down for `Here`.** The idea asks for a view "forced into the air on
   a flight"; the proposal says `Here` "keeps today's rule" and that a height "lives with that `At`", and T510's
   `ViewMark.chosen` turns a point near the fix with no height into `Here`. Whether a user can set a height at `Here`,
   and whether it then follows them, is undecided. The resolver's listed inputs also omit the activity and the look-down
   override that `altitudeFor` reads (`HorizonScreen.kt:203-212`), and `groundM` is unknown wherever no terrain is held
   (offline first): the type must allow that and say what `AboveGround` and the clamp do then.
   Resolves it: one table in the ADR (each source against each height, with the no-ground case) and the full input list.

7. **Minor: one tracker observer serves the map and the sky views.** "The card's distance reads from the view location"
   would, if done in the tracker, also move the map's nearest-aircraft order and JSON (`AircraftCard.kt:150`,
   `AircraftLayer.kt:620`) to a place the map's user is not at, since T510 keeps the place on the way back to the map.
   Relatedly the poll converts geometric altitudes with the phone's own geoid undulation (`AircraftPoller.kt:277`,
   `AircraftTracker.kt:259-261`), which at a far place is off by tens of metres: small on the plot, but a divergence.
   Resolves it: the tracker's observer stays the phone; the sky views' card takes its distance from the eye, as
   `HorizonFlights.of` already computes it; the undulation at a far place is named as a documented divergence or fixed.

8. **Minor: `/agree` is missing from the debug surface.** ADR 0077: "A new view or reader must join the holder and the
   resolver, and `/agree`." The view location is the largest documented divergence the app has.
   Resolves it: `AgreeRoutes.kt` reports, per sky view, the place, the height in effect and the flights' centre against
   the resolved fix; the sweep runs it at a chosen point with a height. It would have caught objection 2 by itself.

9. **Minor: nothing in the proposal can be checked later.** The ten-year sentence cannot fail; C's exit cost ("low to
   medium, as B, paid per stage") is close to boilerplate; there is no prediction for the ADR.
   Resolves it: predictions with dates, for example: when stage 3 merges, no file under `app/horizon/`, `app/panorama/`
   or `app/skylist/` reads the fix, the point or an altitude for the view's place except through the resolver (a grep in
   the report); stage 4's design pass changes no field of `ViewFix`; a followed flight's requests in an hour stay within
   the interval's count plus a stated margin. An exit cost in files: which readers return to `HorizonUi.point`.

10. **Minor: the rename rides in the same pass as the model, the control, the route and the command.** T510's names are
    in `tools/android-ui.py`, `tools/test_android_ui.py`, three reference docs, two tests and `GET /horizon` `marker`
    (its diff: 26 files). "Small, all in `app/horizon/`" understates it, and the pass also edits `HorizonScreen.kt`,
    which other lanes touch.
    Resolves it: the rename is its own mechanical commit, first, with nothing else in it (or a fix-up on `task/T510`
    before it merges, the coordinator's call); the model follows.

## Recommendation

Adopt C, with stage 1 narrowed and corrected: `Here` and `At`, a `Height` type, a pure resolver and `layersOff` in
`shared`; no `Clock` and no unbuilt source cases in the decided model (objection 3); the request path fixed so a changed
centre never polls outside the interval, with a test and a measured count (objection 1); the Panorama's height stated
honestly as either a low-height sweep or a documented divergence (objection 2); and a per-centre "answered" state behind
the time line (objection 4). The minor objections are brief items, not redesigns. D's rejection is right and should
stand; A is the fallback if the corrected stage 1 does not fit one pass. Residual risks after the fixes: the feed's
unkeyed allowance and its archived API repository make any growth in flight features fragile; stage 3's Panorama aloft
is still unmeasured; the time-zone and height-control forms are the owner's and may reshape the place line. Confidence
that corrected C is the right choice: about 75 percent; that the four serious objections are real as stated: high for 1,
2 and 4 (read from the code), moderate for 3 (it depends on how the clock proposal is meant to relate, which no record
states).
