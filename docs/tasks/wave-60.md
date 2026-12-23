# Wave 60: the view location's stages 1 and 2 (ADR 0085 as amended), and the sky views' and readout's open bugs (planned 2026-12-19)

**Theme:** the owner, 2026-12-19, chose the view location (queue item "High, no wave guaranteed", the owner 2026-12-15),
then its scope: "P1 + P2" (P1a, P1b, P2a, P2b of `0085-following-and-the-place-line.md` §5; following, P3a and P3b, goes to
wave 61 after a release carrying P1 and P2) [C4]. Step 0's rename is two files and goes into P1b [C3]. Off-theme bug fixes
ride along (the owner, 2026-12-14), chosen for touching the sky views, the readout and flights, or as plain bugs from wave
58's follow-ups; T510's `viewFrom` 404 is on theme [C15].
**Left out:** roads in the sky views (ADR 0080's build; lines, a different mechanism, after wave 59's T544 settles the shared read); bike routes shut out of trunk roads (has a Plan; `Router.kt` and the country table are T525/T526's; next wave
on their result); "Every Your location says when it is a network fix" (crosses P2b's `SkyViewParts.kt`; after T536);
following, P3a and P3b (the owner, 2026-12-19, wave 61).
**Joined at wave 59's close** (the owner, 2026-12-20: its closing sweep's reds go to the next wave; finding
`docs/findings/2026-12-20-wave-59-closing-sweep-reds-ruled-at-release.md`): T554 to T557.
**Launch:** after wave 59's close, so no Owns line meets one of wave 59's (the critic checked: none does).
**Order:** two Gradle/emulator lanes on this PC (three on the 128 GB PC: split lane B after T540).
Lane A (in series): T530, T531, T532, T533, then T554.
Lane C (owner, 2026-12-21, outside the plan): T559, after the PC load gate passes.
Lane B (in series): T555 (before T535: features-sky is at its ceiling), T537, T558 (joined 2026-12-21 on the owner's word after a wedged netsimd hung every boot that day; next, since every later verify boots), T535, T536, T540, T556, T557, T539, T538, T541, T542 (after T531 merges), then T534 (after T533 merges), then T543 (after T534
merges or stops) [R3-12]. T560 (2026-12-21, the coordinator's, ADR 0088's tool; about 0.4 points) runs beside the lanes: no
Gradle until its one emulator run.
Water moved to wave 59 (the owner, 2026-12-19: "I had meant for this one task to be square-pegged into the current
wave, which is actually 59"): T544 to T548 run there; T533 here adds the frames aloft over water [R3-4].
T534 may stop for the owner (its Plan: a deliberate stand-in is the owner's choice), so it runs after lane A's sky-view
tasks and gates nothing [C5]. Chore C1 (no Gradle) any time before wave 61's P3a, while no lane polls the live feed [C17].
**Files in series** [C1, C2, R3-12]: `HorizonScreen.kt` (T531, T533, T534); `PanoramaScreen.kt` (T531, T533);
`SkyListScreen.kt` (T531, T532); `SkyViewEffects.kt` (T531, T534, T543); `SkyViewSections.kt` and `SkyViewParts.kt` (T531,
T533); `PanoramaScene.kt` and `PanoramaData.kt` (T532); `AircraftPoller.kt` (T530, T531); the settings files (T530);
`MapInsets.kt` (T538 reads, T541 edits); the readout files and `GlanceView.kt` (T537, T536, T539); `ViewLocationHolder.kt`
(T531, T533); `HorizonData.kt` (T531, T533) [S7]; `HorizonRoutes.kt` (T531, then T542 by an end block after T531's merge); `android-horizon-view.md` (one
section each from T531, T532, T533, T534).
Shared by end blocks under a `# Tnn` comment closed by `# end Tnn`: `tools/android-ui.py` (T530, T531, T533, T534, T535,
T541, T556, T557, each its own steps; T556 and T557 in series, the `update` part's steps); `tools/sweep.ps1` (T555 alone), `tools/a11y-baseline.json` (T533, T538, T541, each its own entries; the flaky
`download-card-over:1.0` "z#" entry is T541's to settle, T510's follow-up [C13]), `docs/reference/android-horizon-view.md`
(T531, T532, T534, each its own section), `docs/reference/android-debug-routes.md` (any task adding a route).
**Formats (ADR 0033):** `AircraftQuota.encode()` (`AircraftQuota.kt:39`) is a stored form; T530 adds the hold's window and
reads an old form as a hold with no window [C7]. One synced settings key (T530's distance). The height (T533) is view
location state, not a setting.
**Settings (ADR 0044):** the distance is a setting by the owner's words (spec §7: "We should have both a distance and a time
setting"). R1 found no published distance rule; its default is designed: 50 km, choices 25, 50, 100, 200 km and Off (time
only). A fraction of the last answered radius was weighed and not taken: the owner asked for a distance, the
circle-no-longer-fits trigger already covers the wide-radius case, and at 50 km the distance adds at most about 18 polls an
hour flying at 250 m/s even at the 250 nm radius [C8].
**Strings shown, not asked (ADR 0031):** "Flights here in about N s", "Flights as of 14:05 UTC-7", "At/Near <name>", the
hold lines by window, the height entries and their refusal line, "Hearing 0 of N satellites", the network-fix label, the
sun line, the update's cut-download sentence.
**Verification:** each task by its own steps (ADR 0088, from 2026-12-21); runner and judge (ADR 0084) for all; the single verifier for T533 (frames at two heights, a look the
scripts do not record).
**Allowance** [C16]: the 7-day meter at 14 at drafting (it holds part of wave 59, which with its water tasks adds about
14); fourteen tasks; lane A 4.6 (T530 1.4, T531 1.0, T532 1.0, T533 1.2), lane B 7.3 (T537 0.4, T535 0.8, T536 1.0, T540
0.5, T542 0.5, T539 1.0, T538 1.0, T541 0.8, T534 1.0, T543 0.3), critic rounds 0.9 (spent), R1 and the water survey 0.4
(spent), C1 0.1, the single verifier +0.2, closing sweep 2, release 0.5: about 16.0 points, about 44 with wave 59, under
the hold (97). At launch (2026-12-21, wave 59 closed): the meter at 32; T554 to T557 join at 1.8 (T554 0.5, T555 0.5, T556
0.2, T557 0.6): about 17.8 points still to spend at most, about 50, under the hold. T558 joins 2026-12-21 at 0.8 with its critic: about 18.6, about 51, under the hold.

### T530. P1a: the feed-neutral request rule, time and distance, the holds and the header budget (with the chore)
**Goal:** spec §1 and §7 and §5's chore. The rule in `shared` (interval, last request, ask change in; now, at a time, or no
out), the distance trigger (2 s settle, 10 s floor, the circle-fit trigger always on), the waiting line's N. Holds: today
`AircraftQuota.limited` holds for `Retry-After` and falls back to midnight (`AircraftQuota.kt:23-25`); missing are the
window the 429's body names, the doubling backoff (60 to 900 s, jittered) for an answer without a usable header, never a
computed midnight, and the `x-ratelimit-*` budget (`AircraftPoller.kt:474` reads `Retry-After` only) [C7]. The request
moves to `/v2/point/...`; the limited line stops calling a sub-day 429 the day's limit; the `adsblol-live` registry patch
(`out/w58/scratch/p0086/sources-adsblol.patch`, `git apply --check` clean 2026-12-19). The distance row with help text and
search keywords (T503).
**Owns:** `shared/.../aircraft/AircraftSource.kt`, `AircraftQuota.kt`, `AircraftQuery.kt`, `AircraftText.kt`, a new rule file
and its test there; `app/aircraft/AircraftPoller.kt`, `AircraftRoutes.kt`; `sources.json`'s `adsblol-live` entry; the
distance row, an end block in each of T526's list [C6]: `app/AppSettings.kt`, `app/sync/SettingsSync.kt`,
`app/settings/SettingsLayout.kt`, `SettingsPages`, `SettingsRoutes`, `AndroidControls` ROWS, `controls.json`,
`SettingsRegistryTest`, `HelpRegistryTest`, `SettingsRoutesTest`, `tools/android-ui.py` (`settings-mirrors`),
`tools/android-a11y.py` if the row needs it, `tools/a11y-baseline.json`; `android-online.md`, `android-app.md`.
**Done when:** §5's P1a row: `polls` over a replayed hop sequence equals the interval's ticks plus one per hop past the
distance, never two within 10 s; hops inside the distance add none; a background-and-return adds none; a replayed 429
with and without `Retry-After`, and with a body naming a window, holds as §7 says (unit tests, and the replay route's JSON
quoted); an old stored quota form reads back; the settings step that opens the Flights page shows the distance row (step
name from the chore at paste).
**Interacts with:** T531 (the rule's centre input).
**Checks:** (the rule's test classes are NEW with these names; the replay's `polls` is the judge's, read from the
scenario's saved JSON)
```
{"checks":[
 {"name":"rule-tests","run":["{wt}/gradlew.bat",":shared:jvmTest","--tests","*AircraftRequestRuleTest*","--tests","*AircraftQuotaTest*","--no-daemon"],"exit":0,"timeout":2400},
 {"name":"settings-tests","run":["{wt}/gradlew.bat",":androidApp:testDebugUnitTest","--tests","*SettingsRegistryTest*","--tests","*HelpRegistryTest*","--tests","*SettingsRoutesTest*","--no-daemon"],"exit":0,"timeout":2400}]}
```
**Status:** merged 2026-12-21 (3e6dfe9c), MERGE WITH NOTES on the fifth verify run; features-sky's sky-water step not run (old ceiling on the branch). Follow-ups: the Flights page in the a11y screens; AircraftTracker's LIMITED text.

### T531. P1b: the model and flights at a chosen point, the place line, `/viewlocation` (with the rename)
**Goal:** ADR 0085 stage 1 with spec §1 and §4: `Here`/`At`, `Height`, the pure resolver, `layersOff` replacing
`HorizonPlace`'s `disabled/reason` (ADR 0085 line 40); the eye from the `ViewFix` always (`HorizonData.flightsFor`); the
three `flightsAt` lines (`HorizonScreen.kt:398`, `PanoramaScreen.kt:193`, `SkyListScreen.kt:167`) as §4's place line
("At <name>", "Near <name>" within 5 km of a held name, else two-decimal coordinates; "Flights as of <time> UTC<offset>");
the Sky list's credit; `GET|POST /viewlocation`, `/agree`, `devtool viewlocation`; satellites off at a chosen point with
their reason on tap. First commit, mechanical: `ViewSource` to `ViewLocationSource` and `ViewMarkAt` to `ViewLocationMark`
(`ViewLocation.kt:24`, `:38`; users `ViewLocationHolder.kt`, `ViewLocationOverlay.kt`, `HorizonPlaceTest`,
`ViewLocationTest`) [C3].
**Owns:** `shared/.../horizon/ViewLocation.kt`, `HorizonPlace.kt`, a new pure place-line file; `app/horizon/HorizonScreen.kt`
(the flights line), `HorizonRoutes.kt` (the KDoc, `viewFrom` at `:48`), `HorizonData.kt` (`flightsFor`), `SkyViewEffects.kt` (the ask),
`SkyViewParts.kt` (the place line), `shared/.../horizon/HorizonFlights.kt` [S7], `ViewLocationHolder.kt`, `ViewLocationOverlay.kt`, a new
`ViewLocationRoutes.kt`; `app/panorama/PanoramaScreen.kt` (the flights line); `app/skylist/SkyListScreen.kt` (the line and
credit); `app/AgreeRoutes.kt`; `AircraftPoller.kt` (the centre); a new `devtool/.../ViewLocationCommand.kt` and its line in `devtool/.../Main.kt`; their tests (`ViewLocationPlaceLineTest` NEW); `tools/android-ui.py`
(an end block); `android-horizon-view.md` (its section), `android-debug-routes.md`, `devtool-commands.md`.
**Done when:** §5's P1b row: `ViewLocationTest` with and without ground; `devtool viewlocation` at Mont Blanc with a
recorded file, with and without terrain (JSON quoted); frames of the Horizon view, the Panorama and the Sky list at a chosen
point with the place line read in each, from the steps the chore names at paste (`horizon-point`, `horizon-flights` if they
run) [C10].
**Interacts with:** T530 (the centre), T532 (the eye's height).
**Checks:**
```
{"checks":[{"name":"viewlocation-tests","run":["{wt}/gradlew.bat",":shared:jvmTest","--tests","*ViewLocationTest*","--tests","*HorizonPlaceTest*","--tests","*ViewLocationPlaceLineTest*","--no-daemon"],"exit":0,"timeout":2400}]}
```
**Status:** merged 2026-12-21 (68a09a5a), MERGE WITH NOTES. Follow-ups: the `view-location` step's height frame waits a fixed 3 s and showed no skyline in the verified run (T532); the List says "flights in the air around you" at a chosen point (`HorizonText.flightsCount`); at the phone's own place with a GPS altitude under the ground plus eye height, the flights' eye is not clamped as the sweep's is (`ViewLocationResolver`, `Height.FromSource`; read, not reproduced; T532).

### T532. P2a: the Panorama and the Sky list at the height, measured (no control)
**Goal:** spec §2's last item: both sweep at the resolved height; the aloft re-sweep threshold `LookDown.moveThresholdM`; a
time cap aloft chosen from the measurement, the line saying how far the land is drawn where it bites. T499's follow-up "the
Panorama and List do not mirror looking down" is read here and either done or recorded [C13].
**Owns:** `shared/.../horizon/PanoramaScene.kt`, `app/panorama/PanoramaData.kt`, `LensView.kt`, `shared/.../horizon/LookDown.kt` (`moveThresholdM` at `:57`) [S7], `SkyListScreen.kt` (the height), `SkyNames.kt` only if names
depend on the height; their tests; `android-horizon-view.md` (its section).
**Done when:** §5's P2a row: `devtool panorama --area rainier --eye-m 3000` and `10000` timed (times in the report); one
height in `/agree`; over a replayed cruise leg at 10,000 m at most 5 sweeps a minute (ADR 0085's figure) [C14]; the cap's
line in a frame where it bites. The height sweeps keep `record = true` (T546's water reads it: `PanoramaData.kt`, `Gnss.kt`),
and `GET /panorama` `water` still answers at 3,000 and 10,000 m [S7].
From T531: `tools/android-ui.py`'s `view-location` step waits for the sweep (`GET /horizon`) before its height frame, not a
fixed 3 s, and the frame at 6000 m shows the skyline (T531's verified run showed none: settle whether the sweep was
unfinished or the land is missing); the flights' eye and the sweep's eye agree when a GPS altitude lies under the ground
plus eye height (`ViewLocationResolver`), with a test.
**Checks:** (`PanoramaHeightSweepTest` NEW; timings and the sweep rate are the judge's)
```
{"checks":[{"name":"height-tests","run":["{wt}/gradlew.bat",":shared:jvmTest","--tests","*PanoramaHeightSweepTest*","--tests","*LookDownTest*","--tests","*PanoramaSceneTest*","--no-daemon"],"exit":0,"timeout":2400}]}
```
**Status:** merged 2026-12-22 (ee71934d), MERGE WITH NOTES. Follow-ups: reading the coarse far window first would show land at a new place in about 2 s instead of 3 to 30 (it changes ADR 0085's cap); no hysteresis at 300 m above the ground, so GPS height noise there can flip the reach (the Horizon view has the same rule); a features step for the ended read (a cold point, then a height: `pacing.left` at least 1); read, not seen: on a slow connection in cruise every new place may stay capped while a whole older one is not kept; the Horizon view may wait behind a replaced place the same way; the water's cost at height is not timed on a phone; T499's rest (Overhead, the sun line in the Panorama and List).

### T533. P2b: the height control and `FL` parsing (with T499's sun line)
**Goal:** spec §2: Ground (default), Above ground, Above sea level, In the air (`AboveGround` 3,000 m draft default); `FL<nnn>`
as `AboveSea` with "about"; unparsable input refused naming the accepted forms; Horizon and Panorama together (ADR 0077).
T499's follow-up: SunSection (`SkyViewSections.kt:215`) stops saying "Now below the horizon." while the sun is drawn above
it: the line follows the drawn horizon's altitude at the sun's bearing, not the astronomical one [C2, C14]. (`POST /horizon?sunAt=` is
documented already, T499: `HorizonRoutes.kt` KDoc and `android-debug-routes.md` [S7].)
The line's text is built in `app/horizon/HorizonText.kt:76-78` (`altDeg < -0.5`), not in `SkyViewSections.kt`.
From T532: the Panorama's and the List's help say "your view range"; from 300 m above the ground it is 200 km of land and
names to 120 km (`PanoramaScreen.kt:432`, `SkyListScreen.kt:307`, that line only): one sentence each, true at both heights.
**Owns:** `HorizonScreen.kt` (the control), `SkyViewSections.kt`, `SkyViewParts.kt` (the height line), `HorizonText.kt` and
its test (the sun line), `PanoramaScreen.kt` (the control), `ViewLocationHolder.kt` (the height), `HorizonData.kt` (`waterFor` `:549` and
`flightsFor` follow the view's height) [S7], a new pure parser in
`shared/.../horizon/` and its test `ViewHeightParserTest` (NEW); `tools/android-ui.py` and `tools/a11y-baseline.json` (end
blocks); `android-horizon-view.md` (its section).
**Done when:** §5's P2b row: two typed heights inside the old band keep two horizons; frames at font 1.0 and 2.0; the step
that opens the Horizon view at a chosen point shows the control (name at paste); a sunAt frame with the sun just up reads
the new line. With wave 59's water merged: one frame of each view at 3,000 m above ground over a
lake from offline tiles, and one aloft with no map reading the "why no water" line [R3-4]. Single verifier.
**Checks:**
```
{"checks":[{"name":"height-parser","run":["{wt}/gradlew.bat",":shared:jvmTest","--tests","*ViewHeightParserTest*","--no-daemon"],"exit":0,"timeout":2400}]}
```
**Status:** merged 2026-12-22 (80b6619c), MERGE WITH NOTES. To T534: the help's "In the air starts" (the entry lights from 300 m) and the line under the field without its ground half after a font change. Follow-ups: over ground not held yet "Above ground" stands at eye height first, so map tiles are read online for it and kept for the view aloft; "Download a map here, or land." reads oddly at a chosen height; peak names are cut at the round plot's edge (at Ground too).

### T534. The sky views' first second shows old data (idea 2026-12-02)
**Goal:** the idea's Plan, debug-first; when the cause is the deliberate stand-in, it stops and reports (the owner's choice).
From T533's verifier, whatever the first part's outcome: the height control's help says "In the air starts <3000 m> above the
ground", but the entry lights from 300 m (`LookDown.AIR_MIN_M`): say what a tap does; and the line under the field can miss
its ground half after a font change while `GET /viewlocation` has it (likely `ViewLocationHolder.ground`, a volatile Compose
does not observe), with a test or a frame.
**Owns:** `ViewLocationHolder.kt` and `SkyViewParts.kt` (T533's two notes); `SkyViewEffects.kt`, `SkyViewHolds`, `HorizonScreen.kt` and `HorizonUi` (the remembered state), `app/gnss/Gnss.kt`
(`HORIZON_KEEP`), `SkyWater.kt` (`revision`, `rimDrawn`: per-fix state) [S7], the tests the Plan names under `androidApp/src/test`; `tools/android-ui.py` (an end block);
`android-horizon-view.md` (The cache); deletes the idea file when done [C5, C12].
**Done when:** the idea's reproduction's 100 ms frames show no horizon for the old fix (up, down, Panorama), quoted with
`drawn.firstFrames`, and no water spans for the old fix in those frames [S7]; or the stop report with the frames.
**Checks:** none.
**Status:** merged 2026-12-22 (59f7a612), MERGE WITH NOTES. Follow-ups: (1) back in the app after a move, the old fix is the position until a new one arrives, so its land and names draw first, then empty, then the right land (`Gnss.horizonAt`, `PanoramaData.requestFix`); holding that view empty costs "not moved: the land at once" and needs a timeout; settled, left as it is (the owner, 2026-12-22: "A is fine"); the `return` case sets the new fix first and cannot see it; (2) Horizon to Panorama or List and back counts as an opening, so switching while moving goes empty; (3) `back-here` and `return` do not wait for their own land, and no unit test covers `fixCounts` in `horizonAt`, the removal in `requestFix` or the two `openedAgain` hooks; (4) looking up, the empty sky has no waiting word in sight.

### T535. The sky plot says when no satellite is heard (idea 2026-12-02)
**Goal, Owns, Done when:** the idea's Plan (`app/gnss/SkyPlot.kt`, `GnssScreen.kt`, the pure count and the label-overlap
test; `tools/android-ui.py` end block if a frame is added); the `gnss` step's frame (name confirmed at paste); deletes the
idea file. **Checks:** (both classes NEW)
```
{"checks":[{"name":"skyplot-tests","run":["{wt}/gradlew.bat",":androidApp:testDebugUnitTest","--tests","*SkyPlotCountTest*","--tests","*SkyPlotLabelOverlapTest*","--no-daemon"],"exit":0,"timeout":2400}]}
```
**Status:** merged 2026-12-21 (891dc017), MERGE WITH NOTES. Follow-ups: the plate over the marks could move to the emptiest sector (the owner may adjust); a satellite's number still avoids labels only, not other marks (24 on the pentagon by 11, 194 under square 8); `peaks-online` red once with all 111 tiles from the cache.

### T536. A network position ends a GPS gap every 20 s (idea 2026-12-13)
**Goal:** the idea's Plan (its "ReadoutTest" is no class: the cases go in `ReadoutNetworkGapTest`, NEW). **Owns:**
`shared/.../readout/Readout.kt`, `app/help/ReasonText.kt`, `app/readout/LiveReadout.kt` (the provider, `:160-175`),
`GlanceText.kt` and `GlanceView.kt` (the fix-age label), the new test; deletes the idea file [C12].
**Done when:** the Plan's cases in `ReadoutNetworkGapTest`; the reproduction's `GET /readout` `recent` quoted; a11y
`glance` frames viewed. **Checks:**
```
{"checks":[{"name":"gap-tests","run":["{wt}/gradlew.bat",":shared:jvmTest","--tests","*ReadoutNetworkGapTest*","--tests","*PositionRuleTest*","--tests","*ReadoutReasonsTest*","--no-daemon"],"exit":0,"timeout":2400}]}
```
**Status:** merged 2026-12-22 (cff67c84), MERGE WITH NOTES. Follow-ups: the readout bar's caption still says "fix age" for a network fix (`StripText.kt`); "late GPS fix skipped" could name GPS for a late network fix (read in the code, not seen); the glance view on its side and in the night style was not looked at.

### T537. A long press on the readout bar does nothing (idea 2026-12-03)
**Goal, Owns, Done when:** the idea's Plan (`ReadoutStrip.kt:372`; its `GlanceView.kt` label, before T536 in lane B);
Sonnet-class implementer; deletes the idea file.
**Checks:** none.
**Status:** merged 2026-12-21 (3c6dd2aa), MERGE WITH NOTES. Follow-ups: a long press in the bar's padding strip (about 6 dp at each side) still reaches the map; moving `pointerInput` before `.padding` in `ReadoutStrip.kt` would cover it, if the owner wants the edge to do nothing too.

### T538. The trip card header runs under the top row at font 2 (idea 2026-12-13)
**Goal, Owns, Done when:** the idea's Plan (`app/trips/TripControls.kt`, reads `MapInsets`; `tools/a11y-baseline.json` its
two entries); `trip-offer` at 1.0 and 2.0; deletes the idea file. **Checks:** none.
**Status:** merged 2026-12-22 (6f6e4f5e), MERGE WITH NOTES. Follow-ups: at 2.0 the trip's end marker can sit partly under the Waypoint chip after the fit; the card over the activity picker or the recording panel at 2.0 was not tried, and the comment in `TripControls.kt` names the Tracks list instead of them; a possible flicker in a narrow window when the cap falls back to the top row and the chips hide (read, not seen).

### T539. Flights crowd the map near a busy airport (idea 2026-12-02)
**Goal:** the idea's Plan, without the readout "?" (that read is T536's area; T539 records it as a finding if seen) [C12].
**Owns:** `shared/.../aircraft/Aircraft.kt` (`AircraftRules`), `app/aircraft/AircraftLayer.kt`, the own-position layer's
order in its file (named in the report; not `MapMarks.kt`), the rule's test; deletes the idea file.
**Done when:** the Plan's replay frames at z7, z8.4 and z10 before and after. **Interacts with:** T530 (the replay route).
**Checks:** (`AircraftCrowdRuleTest` NEW)
```
{"checks":[{"name":"crowd-rule","run":["{wt}/gradlew.bat",":shared:jvmTest","--tests","*AircraftCrowdRuleTest*","--tests","*AircraftTest*","--no-daemon"],"exit":0,"timeout":2400}]}
```
**Status:** merged 2026-12-22 (2399687a), MERGE WITH NOTES. Follow-ups: why z10 draws about half of the picked labels (6 of 12 on the final head, 11 of 13 on the build before the last merge of main; UAL817D has no visible obstacle); silhouettes still cover parts of town names; the readout's "?" beside elevation while the position shows (first z7 frame, T363's mark), its reason not read.

### T540. A cut update download is retried (T511's follow-up)
**Goal:** a cut download (`ProtocolException`, `EOFException`, the connection-class errors `DownloadStatus.kt:94` lists)
gets its own retryable kind in `UpdateFailure` (today `OTHER`, and `retryable` is SERVER or TIMEOUT only, `Updater.kt:594`),
with its sentence; the APK download goes through `withOneRetry` (`:206` wraps the check; the implementer confirms the
download's path and wraps it if not) [C11].
The APK download is `private fun download(...)` at `:528`, outside `withOneRetry` today.
**Owns:** `app/update/Updater.kt` and `UpdateFailureTest.kt`. **Done when:** a test where a truncated body fails once then
succeeds and reports one retry; a test that a 4xx is still not retried; the sentence in the report. **Checks:**
```
{"checks":[{"name":"update-retry","run":["{wt}/gradlew.bat",":androidApp:testDebugUnitTest","--tests","*UpdateFailureTest*","--tests","*UpdaterColdStartTest*","--no-daemon"],"exit":0,"timeout":2400}]}
```
**Status:** merged 2026-12-22 (1fa9b445), MERGE WITH NOTES. Follow-ups: the exception classes Android's HTTP client throws for a cut were not seen on a device; a reset inside the TLS handshake still reads as OTHER, not retried; `check()`'s KDoc in `Updater.kt` names only a 5xx or a timeout before the added sentence; a cut download is fetched again from byte 0, possibly on mobile data.

### T541. A route fit in landscape honours the card's side (T518's follow-up)
**Goal:** `FitPadding` (`app/MapInsets.kt:80`) takes the card's side in landscape, not the top chrome only [C12]; T510's
flaky `download-card-over:1.0` "z#" baseline entry settled (re-added or the rule made advisory) [C13].
**Owns:** `app/MapInsets.kt` (`FitPadding`), `FitPaddingTest`, `tools/a11y-baseline.json` (its entries), `tools/android-ui.py`
(an end block). **Done when:** a `FitPaddingTest` case for landscape with the card open; a landscape frame with the route
clear of the card (`features-routes` / `route-fit`). **Checks:**
```
{"checks":[{"name":"fit-padding","run":["{wt}/gradlew.bat",":androidApp:testDebugUnitTest","--tests","*FitPaddingTest*","--no-daemon"],"exit":0,"timeout":2400}]}
```
**Status:** merged 2026-12-22 (6d46279c), MERGE WITH NOTES. To T557: the `route-fit` step's two gaps. Follow-ups: on its side at font 2.0 on a large display size the readout strip hides about the lower 60% of a fitted route, its start included (the padding cannot fix it sideways: no room beside the strip), and the route card fills the map; the marked "z#" baseline line keeps its old bounds. Trip and track fits and the free-tracking card were not run on a device.

### T542. `POST /horizon?viewFrom=` 404s for online-sourced peaks (T510's follow-up)
**Goal:** a peak `GET /horizon` lists (Mount Rainier, online-sourced) can be chosen with `viewFrom`; also `/gnss/ui?open=0`
clears the kept place (T510's second follow-up) if the cause is the same handler. The handler (`HorizonRoutes.kt:151-153`)
matches by peak name; the likely cause is `HorizonData.peaks?.candidates` missing online-sourced peaks. Starts after T531
merges (both edit `HorizonRoutes.kt`).
**Owns:** the `viewFrom` handler in `HorizonRoutes.kt` (an end block; T531 owns its KDoc), `app/gnss/GnssRoutes.kt` only
for the `open=0` case, the test (`OnlinePeaksTest` extended or a NEW `HorizonViewFromTest`).
**Done when:** `POST /horizon?viewFrom=Mount%20Rainier` answers 200 with the place (JSON quoted). **Checks:** the unit test
(the route's 200 is the judge's, from the scenario's saved reply):
```
{"checks":[{"name":"viewfrom-tests","run":["{wt}/gradlew.bat",":androidApp:testDebugUnitTest","--tests","*OnlinePeaksTest*","--tests","*HorizonViewFromTest*","--no-daemon"],"exit":0,"timeout":2400}]}
```
**Status:** merged 2026-12-22 (94659710), MERGE WITH NOTES. Follow-ups: `/gnss/ui?open=0` keeps the chosen place (its own handler, about two lines in `GnssRoutes.kt`; `tools/android-a11y.py` calls it); `ViewLocationHolder.held()` reads the peaks read last for "Near <name>", its effect not checked; the 5 s wait is per lookup, so a request can take 10 to 15 s; aloft, a stand-in horizon can answer the lookup.

### T543. `LocalLifecycleOwner` deprecation (T494's follow-up)
**Goal:** the deprecated import moved to the lifecycle library's at `CameraBackdrop.kt:31,:174`, `SkyViewEffects.kt:12`,
`QrScanner.kt:36,:138` [C5]. **Owns:** those three files (imports and calls only). **Done when:** the build log's
deprecation warnings for it gone (quoted grep). **Checks:** none.
**Status:** merged 2026-12-22 (94659710, with T542), MERGE. The camera backdrop and the QR scanner were compiled, not opened on a device.

### T554. The render queue renders a tile twice under load (wave 59's close) [W59R]
**Goal:** finding `docs/findings/2026-12-20-wave-59-closing-sweep-reds-ruled-at-release.md`, Next 1: find whether a caller
can miss a finished render (a gap in `RenderQueue.kt` between leaving the in-flight set and the cache) or only the test's
timing (`RenderQueueTest.manyContourWindowsOverAColdSourceAllFinishOnTwoWorkers`, line 101); fix the one it is.
**Owns:** `app/online/RenderQueue.kt`, `RenderQueueTest.kt`. **Done when:** the cause named with evidence; the test passes
30 runs beside a CPU load (counts in the report); the finding's Next 1 marked. **Checks:**
```
{"checks":[{"name":"render-queue","run":["{wt}/gradlew.bat",":androidApp:testDebugUnitTest","--tests","*RenderQueueTest*","--no-daemon"],"exit":0,"timeout":2400}]}
```
**Status:** merged 2026-12-22 (9615ddf4), MERGE WITH NOTES. To T557: a logcat timeout that escapes the tour's crash and app-gone readings. Follow-ups: no unit test drives `DirectSources.keptRender` or its wiring; the tour's offline and per-view `/features` readings are still taken once, so a style reload can turn them red; in its two world views a layer drawn late now passes.

### T555. features-sky's ceiling counts its emulator restarts (wave 59's close) [W59R]
**Goal:** the finding's Next 2: the part's counted time leaves out the in-part restarts at the 6 GB line (about 180 s
each), or the part splits, or the table value rises (pick one, say why); a timed-out part still lets a known case in
`sweep-known.json` match. **Lands before T535's verify**: T535 adds a `gnss` step to this part, which already runs at its
2,700 s ceiling (`tools/sweep.ps1:452`). **Owns:** `tools/sweep.ps1` (the ceiling and timeout handling),
`tools/sweep-parts.py` / `sweep-parts.json` if the split is chosen, `tools/test_sweep_summary.py`,
`docs/reference/verifying-a-task.md` if behaviour it states changes. No Gradle. **Done when:** a unit case for a timed-out
part matching a known case; a `features-sky` run's record with the counted time and restarts shown. **Checks:**
`python tools/test_sweep_summary.py` exit 0.
**Status:** merged 2026-12-21 (87ee2001), MERGE WITH NOTES. Follow-ups: android-emu.ps1 stops its own qemu after a boot timeout (a hung boot left the console held and errored every later part of T555's verify); device-tour's Mont Blanc z9 @offline step red twice in T555's verify (onlineViewFetchedNothing); let a run ending on known reds alone feed the record; peaks-tiles' network read in the implementer's run; the 2026-12-14 finding can move to resolved.

### T556. update's `real-api` names a private repository (wave 59's close) [W59R]
**Goal:** the finding's Next 3: when the releases API answers 404, the step says the repository is not public (or not
reachable without a token) instead of a product red; the app's own message is unchanged. **Owns:** the `update` step's
`real_api` in `tools/android-ui.py` (an end block, `:5580`), `docs/reference/` line for the step if it names the reasons.
No Gradle. **Done when:** the step's result for a 404 quoted (simulated). **Checks:** none (judge reads the quote).
**Status:** merged 2026-12-22 (00b257b4), MERGE WITH NOTES. Follow-ups: in T557 (the releases address pinned by a test, the earlier check's 404 without a new failure line, the skip named by the release skill).

### T557. upgrade's `survived` loses the track recorded at the install (wave 59's close) [W59R]
**Goal:** the finding's Next 3: whether a track recording at the install can drop out of the list (the app's recording
store at a kill, `app/tracking/`) or the step reads the list too early (`survived` in `tools/android-ui.py:5542`,
`same_first_track`); a wait or a retry only once the store is ruled out. **Owns:** the `survived` step (an end block; in
series with T556, same step family), and `app/tracking/` files only if the store is the cause, with a unit test.
From T556's judge: a unit test pins the app's releases address (`UpdateFeed.DEFAULT_API`; a wrong one would read as T556's
skip); the `real_api_step` test gets an earlier check's 404 with no failure line in this check; the `release` skill quotes
`skippedSteps` when it reads the sweep's summary (one line; `test_android_ui.py`, `UpdateFeedTest`, that skill).
From T541's judge, in the `route-fit` step (`tools/android-ui.py`): on a timeout `_rf_fit` returns the previous fit, which has
already landed, so `fit_drive` also asks that the fit is newer than the last one; `fit_box_clear` also asks `landed.inView`.
From T554's judge, in `tools/android_debug.py` (and `test_android_debug.py`): a `TimeoutExpired` of `adb logcat` or `dumpsys` with the
emulator gone escapes `raise_if_crashed` and `app_death`, so the tour ends in a traceback with no `tour.json`; it still fails, but says why.
**Done when:** the cause named with evidence (the list read at intervals after the update, or the store's write order);
the `update` part's `survived` green twice running. **Checks:** a test class if the store changes (named in the report).
**Status:** merged 2026-12-22 (94e0d52c), MERGE WITH NOTES. Follow-ups: (1) the closing sweep must show `upgrade`'s and `update`'s `survived` green with release-signed builds; (2) a closing list caught in two dumps running gets a Back on the bare map (`tracks_bar`, it fails loudly); (3) `route-fit` run outside the sweep does not close another app's "isn't responding" dialog and names it "no Fit on the expanded card"; (4) release 0.1.59 logs an UnsupportedOperationException in `StartupTrace.readStartInfo`.

### T594. The closing sweep of wave 60: two steps red at normal text size, and a sweep left at double size [the coordinator, 2026-12-23]
**Goal:** the closing sweep `sweep-20261222-w60` ran at font scale 2.0 from the device tour's retry to its end: the emulator died inside the
tour's cards step, before it set the scale back. The counted rerun `sweep-20261223-w60-rerun` at 1.0 left `features-sky` red on two steps.
(a) `view-height`: aloft over the place with no map the Horizon view says "No land data here" and gives no reason for the water, while T534's
own run of the step drew the land: name the cause (an earlier step's leftover, the source, or the app) with evidence before any fix.
(b) `horizon-down`: with T533's height row the muted Satellites' reason lands under the view bar; the step brings it on screen. (c) `sweep.ps1` sets
text size, display size and rotation to normal after every boot and before each device part, and names what it found; the tools never put back
a size they did not find normal.
**Owns:** `tools/sweep.ps1`, `tools/android-ui.py` (the two steps), `tools/android-check.py`, `tools/android-startup.py`, `tools/android-a11y.py`, their tests; app files only if (a) is the app's fault.
**Done when:** (a)'s cause is named; `horizon-down` and `view-height` green within the sweep's `features-sky` order; a sweep started on an emulator at 2.0 runs its parts at 1.0 and says so. **Checks:** none.
Follow-up for a later wave: a muted layer's reason, when it lands out of sight, is brought into view in the app.
**Status:** merged 2026-12-23 (70111645), MERGE WITH NOTES. Follow-ups: `android-check.py`'s rotation restore on a phone writes back whatever the read gave (the digits-only guard went), and an unset auto-rotate comes back as 1; the cards and a11y restores and the reset after a reboot not yet run on a device from a value that was not normal; other `android-ui.py` steps that set 2.0 put back what they found.

### T558. A hung emulator boot is caught in minutes and recovered (finding 2026-12-21) [owner, 2026-12-21]
**Goal:** finding `docs/findings/2026-12-21-a-wedged-netsimd-hangs-every-new-emulator.md`'s Next, in
`tools/android-emu.ps1` (the owner, 2026-12-21: restart netsimd periodically, "put it through a real review process";
the critic's edits applied, K1-K12). The diagnosis is probable, not proven (K1): (2) and (3) help whatever the cause.
(1) Before a boot, inside the `Local\dystopo-emulator-locks` mutex and after the own lock is written (K3): when no other
lock is live (booting ones count), adb lists no `emulator-*` in any state and no `qemu-system-*`/`emulator*` process
runs, stop a leftover `netsimd.exe` by the PID in `%TEMP%\netsim.ini`, after checking that the PID's image is the SDK's
`netsimd.exe` and that it started before the ini was written; never by name, never while any emulator runs (API 35
guests reach 10.0.2.2 through it, and `bothunits` pairs over it). When a boot is called hung and the reset is not
allowed, the script exits with its own code and one line naming netsimd's PID and start time and the emulators that
block the reset, so the coordinator can drain the lanes and reset: the owner's "periodically" in a two-lane PC (K2).
(2) A boot watchdog in the wait loop (`:904-947`): hung when, `-BootHangSeconds` (default 180) after the start, all
hold: the log has no "Monitoring duration of emulator setup", adb has never listed the serial as `device`, and the
qemu's private bytes grew under 0.3 GB from the first sample (K5, K6: a healthy boot also reads 3.6 GB at 2 s). The
60-minute bound stays otherwise. The verdict line quotes the log's last line, the `netsim startup` count, the adb state
and the private bytes.
(3) On a hung, timed-out or exited-before-boot emulator (`:941-947`, where 0xC0000005 and code-1 exits land; K7): stop
the own qemu and emulator.exe by the lock's PIDs after checking their image (the own `$proc` tree when none was
recorded), free the lock and the guard, retry once (after (1)); `tools/sweep.ps1`'s second try then finds free ports.
(4) `-Stop` waits for the lock's qemu and emulator.exe PIDs to exit, not only for adb; the code-1 exit's cause (the log
file still held is the guess, `Start-Detached` `:220-224`) is named with evidence, not covered with a sleep (K8).
Decisions are tested through a decide-only mode that reads a figures file and cannot boot, as
`android-emu-guard.ps1 -Decide` does (K11). Thresholds are script parameters, not `policy.json` keys.
**Owns:** `tools/android-emu.ps1`, `tools/test_android_emu_wait.py`, a new `tools/test_android_emu_boot.py`,
`docs/reference/android-emulator.md`, the finding (its Result and status; resolved only if the cause is shown). Not
`tools/sweep.ps1` (K9: its two tries work once the ports are freed). No Gradle beyond `check`. Its emulator runs use an
AVD and console of their own while lane A verifies.
**Done when:** tests cover the watchdog (hung; progressing; adb `device` with no log line; slow growth not called hung),
the netsimd rule (a live lock, an adb `offline` serial and an unlocked qemu process each block it; none allows it; a
wrong image is left), the three stop paths; a real boot measured while another emulator runs a sweep part; a same-AVD
boot right after `-Stop`; a forced hang on an AVD of its own through a seam that touches only its own process (for
example `-qemu -S`, or a private `TEMP` for that one child; never `netsim.ini`, which every emulator of the account
reads; K10), called hung within 4 minutes, its qemu gone by PID, ports free, the retry's result quoted. A real netsimd
reset is quoted only if no other emulator ran; otherwise the refusal line is.
**Checks:** (the forced-hang command is added to the verify's Checks once the implementer names it)
```
{"checks":[{"name":"emu-wait","run":["python","-I","tools/test_android_emu_wait.py"],"exit":0},{"name":"emu-boot","run":["python","-I","tools/test_android_emu_boot.py"],"exit":0},{"name":"emu-guard","run":["python","-I","tools/test_android_emu_guard.py"],"exit":0}]}
```
**Verifier:** a runner with `-SweepParts device-boot,bothunits` (not `-Mapped`: the script reaches every device part),
the Checks and the forced hang; then a judge. **Follow-ups named, not built:** `-netsim-args "--instance <n>"` per lane
(emulator 37.2.12 has no `-no-netsim`; one trial); `.claude/hooks/emulator-stop.js` SIGKILL as a wedge trigger; the
sweep's reboot note carrying the verdict line.
**Status:** merged 2026-12-21 (c48e6bda), MERGE WITH NOTES. Follow-ups: `tools/sweep.ps1` treats exit 5 as "drain and reset" and carries the verdict line in its reboot note; the sweep's 60 s wait before a reboot can shrink now that `-Stop` waits for the kill helper; `-netsim-args "--instance <n>"` per lane (one trial); `.claude/hooks/emulator-stop.js` SIGKILL as a wedge trigger; the finding stays open until the next wedge's verdict and netsimd lines are read.

### T559. Routing after the v0.1.59 upgrade: a rebuild that stops at Home, a route lost at the build's end, an OOM (issue #39) [owner, 2026-12-21]
**Goal:** the owner's report on v0.1.59-alpha (a Samsung phone on Android 12, API 31, release build, `LARGE_HEAP` 512 MB):
"building routes" for minutes, then no route. Read from the phone's logcat by the coordinator (2026-12-21):
(1) `GraphTileFile.VERSION` 6 to 8 (T524, T525) made a state-sized held area's graph owed; it rebuilt by partitions in the
app's process (`DystopoRouting` "N of 367 partitions", heap peak 354 MB, over 8,000 s cumulative), with **no notification**,
and paused at Home ("no screen and no notified job"). An area downloaded long ago has no download run to build it under
T473's notification; the route request (`AreaRouting.kt:747`) and the opening (`ResumeCheck.kt:171`) only `askBuild`, and
`dumpsys jobscheduler` afterwards held no Dystopo job at all. Find why the build-only work did not take the build under
its notification (never enqueued, ended at once, or the foreground refused: API 31 refuses a background foreground start)
and make an owed graph build under the notification from a start on screen (the opening, a route request, the row's
Build), carrying on at Home. (2) With the app kept open the build completed, yet the route asked during it still said no
route; Cancel and asking again worked. Not reproduced by the owner: find whether a route waiting on `area-building` is
re-run (or its discs replaced) when the graph becomes ready, and make it so. (3) Issue #39: OOM at the 512 MB growth limit
two minutes after a start, in whatever thread allocated next (OkHttp; `TileCache.put` through `CacheBudget.poke`'s
`FileTrees` walk). Just before, `DystopoHeap`: "trim (before a build (search map viewed earlier)): heap 268 -> 272 MB" and
"build search map viewed earlier: refused, estimate 352 MB, limit -45 MB". Name what held about 270 MB (the area graph read
on demand, the direct sources, the tile caches) with a heap figure from the emulator on the same shape, and fix the holder
or bound it; the heap guard's refusal path must leave the app alive. The owner's further idea, not required here: after a
download wait a quiet spell before building, so several downloads build together.
**Owns:** `app/routing/AreaRouting.kt`, `app/areas/DownloadWorker.kt` (the build-only work and `askBuild`),
`app/areas/ResumeCheck.kt` (`graphTrigger` only), `app/online/HeapGuard.kt`, `app/cachebudget/CacheBudget.kt` and
`BudgetEngine.kt` (the walk only), the route's wait in `app/RouteRoutes.kt`, their tests, `tools/android-ui.py` (an
end block `# T559`), `docs/reference/android-debug-routes.md` and `android-app.md` (their routing lines). No other wave-60
task owns any of these.
**Done when:** each of (1) to (3) has its cause named with evidence (a log line, a test or a heap figure); on the emulator
with `POST /areas/fixture/graph-stale?id=<area>` on a public area (`rainier-park`): opened on screen, the notification
"Building routes: N of M pieces" shows within 10 s and the build goes on at Home (`GET /route/status` `build.state`
`running` with the app in the background, `dumpsys notification` quoted); a route asked mid-build is answered on the area's
graph once it is ready, without a second ask (`last.ends[].layer` `area`); the heap figures before and after the fix;
`features-routes` `route-build-notified` green; `./gradlew check` green. The API 31 behaviour is reasoned from the code and
the platform docs if no API 31 image is installed; a phone test entry in `docs/operator/` for the owner.
**Amended** (the coordinator, 2026-12-22): the 10 s is judged as displayed to notification, at most 5 s, the total recorded and red over 30 s: at 10.4 to 19.8 s
in all, the app's own part was 1.2 to 3.9 s and the rest the debug build's cold start on a loaded PC, which the `startup` part judges. Widened by the fix rounds:
pack graphs build under the notification too, a re-plan leaves a running navigation alone, and the `features-routes` ceiling.
**Checks:** none.
**Verifier:** a runner with `-Mapped -SweepParts features-routes`; then a judge.
**Status:** merged 2026-12-22 (6b7bf386), MERGE WITH NOTES. Follow-ups: in Later (T559); the phone test passed on v0.1.60-alpha (2026-12-23; no long rebuild ran); issue #39 is still open.

### T560. The verify script runs a task's own steps (ADR 0088) [coordinator, 2026-12-21]
**Goal:** `tools/verify-task.ps1 -Steps <names>`: after the boot it builds the release APK, runs `android-ui.py features`
with those steps and `--apk`, and lists each step that ran with its result in `verify-summary.json` and `judge-input.md`;
a named step that did not run fails the step. `android-ui.py --feature-steps` exits 2 on a name outside the chosen half,
naming it. `verify-task.ps1` stops creating `<wt>-verify/out/verify` before its worktree step, which then refuses the
folder (T535's follow-up). `sweep-parts.py --branch task/Tnn` falls back to `origin/task/Tnn`.
**Owns:** `tools/verify-task.ps1`, `tools/test_verify_task.py`, `tools/sweep-parts.py`, `tools/test_sweep_parts.py`,
`tools/android-ui.py` (the `--feature-steps` check only), `tools/test_android_ui.py` (an end block),
`docs/reference/verifying-a-task.md`, `.claude/skills/brief/verifier.md` (The task's own steps).
**Interacts with:** T531 and T535 (`android-ui.py`'s step list; names are read from it, never copied).
**Done when:** the tests cover a good name, an unknown one, a name of the other half, a named step missing from the
result, and a fresh worktree with the default `-Out`; one real run on an emulator with `-Steps sky-water` reads green.
**Checks:**
```
{"checks":[{"name":"verify-task-tests","run":["python","-I","tools/test_verify_task.py"],"exit":0,"timeout":1200},{"name":"sweep-parts-tests","run":["python","-I","tools/test_sweep_parts.py"],"exit":0},{"name":"android-ui-tests","run":["python","-I","tools/test_android_ui.py"],"exit":0}]}
```
**Status:** merged 2026-12-22 (d69b6b54), FIX then MERGE WITH NOTES. Follow-ups: a tag pushed on an ancestor while the APK builds refuses a right APK (red, a rerun clears it); `--apk` and `{wt}` under a path with a space are not proven by a run.

### T561. The hook tests run in parts [coordinator, 2026-12-21]
**Goal:** `toolsTest` runs `.claude/hooks/test-hooks.js` in independent parts side by side, so it no longer hits its 3600 s
ceiling. T560's `check` went red on that ceiling twice on 2026-12-21, with other lanes running (1900 to 3045 s before, T552). Measure first where the time
goes (git and node starts per case; a virus scanner reads each). Every case still runs in every run: the parts' counts
sum to the whole's, and a case in no part fails the run. Cases that share state stay in one part.
**Owns:** `tools/run-tool-tests.py`, its test, `.claude/hooks/test-hooks.js` (a part selector only: a base file, so a
departure row in ADR 0038 and a carry-back), `docs/reference/devtool-commands.md` (its lines).
**Done when:** a run with the PC otherwise idle is green, lists the same case ids as the unsplit run, and takes under half its
time; at most four parts at once.
**Checks:** none (the timing needs an idle PC; the runner's `check` covers the rest).
**Status:** merged 2026-12-22 (31fbf117), MERGE WITH NOTES. Follow-ups: a left-out case whose id is a digit prefix of another's is not missed (T562); the idle-PC figure at the wave's close; the carry-back to Hatchery (ADR 0038's row, "to send"); a template repository for the PV, GW and PJ cases would save about 11 git starts each (base-owned; for the carry-back).

### T562. Small faults in the test and log tools [coordinator, 2026-12-22]
**Goal:** (1) `run-tool-tests.py`'s check of the hook parts misses a left-out case whose id is a digit prefix of another's
(GO19 of GO190; T561's judge reproduced it): compare whole ids, family ids (GW20a) still matching. (2) `merge-log.py`
looks for `**Done when:**` past the task's own section, so a task written "**Goal, Owns, Done when:**" got its Status line
under the next task (T535, T537): stay inside the section, end at the next heading, and keep `## Unreleased` after a cut.
(3) Hook case AM08's one second reads 1034 ms on a loaded PC (357 ms alone): measure against a node start taken in the
same run, or a limit that a loaded PC holds, still red for a slow parse. (4) `ShareListenerTest` line 278 was red once
under load (expected 1, was 0; T561): the cause named, the product or the test fixed.
**Owns:** `tools/run-tool-tests.py`, `tools/merge-log.py`, their tests, AM08 in `.claude/hooks/test-hooks.js` (a base file:
ADR 0038's row), `ShareListenerTest` and the listener only if it is the cause.
**Done when:** a test per fault, red before its fix; (4) with evidence. **Checks:** none (the runner's `check` covers them).
**Status:** merged 2026-12-22 (ccad0cb8), MERGE WITH NOTES. Follow-ups: the 10 hook ids that are both a case and a family need a mark in the harness's "elsewhere:" line (base-owned); the carry-back of AM08, AM13 and AM14 (ADR 0038's row, with the agent-meter row); AM13 can go red if the measured start is about 1 s slower than both starts beside it.

### C1. The ten-minute measure of a 10 s interval (spec §5, before wave 61's P3a)
A Haiku chore: `devtool aircraft --record` at a 10 s interval for ten minutes from one address at Rainier, inside the
240-request allowance, while no lane polls the live feed; it reports every status code, the `x-ratelimit-*` headers'
course and any 429's body. A 429 fires spec §6's key-row trigger: recorded for wave 61, not built here [C4].

### Sweep steps per task (checked 2026-12-19 by a chore, `sweep-diff.py --check-first`; these replace "at paste") [C10]
- T530: `features-sky` / `flights` (frame `flights-row`) and `settings-mirrors` (`mirrors-flights-row-*`) show the distance row.
- T531: `features-sky` / `horizon` (`horizon-point`), `horizonflights` (`horizon-flights`), `panorama`, and `horizon-down`
  (`panorama-list-reason`, the Sky list) show the place line.
- T532: `features-sky` / `panorama` and `horizon-down` frames at a height.
- T533: `features-sky` / `horizon` (`horizon-point`) and a11y `horizon-flights-1.0`/`-2.0` show the control.
- T534: `features-sky` / `horizon` (`horizon-from-switch`).
- T535: no step opens the GNSS screen: T535 adds a `gnss` step to `features-sky` (an end block in `tools/android-ui.py`, registered in all five places: `FEATURES_SKY` `:3677`, the step tuples `:3675-3676` and `:3686`, the table ending `:4016` [S7]; if
  the part list lives in `tools/sweep-parts.json` or `sweep.ps1`, that one line is named in the report).
- T536: a11y `glance` (`glance-1.0`, `-2.0`, `glance-position`).
- T538: a11y `trip-offer` (`-1.0`, `-2.0`).
- T539: no flights-crowd frame in the sweep; its replay frames are the task's own, the judge reads them.
- T541: `features-routes` / `route-fit` gains a landscape frame (an end block).
- `horizonflights`' `plot`, `list`, `card`, `font2` and `landscape` frames are not in the sweep: a later sweep task, not this wave.

