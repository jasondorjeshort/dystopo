# Wave 52 (planned 2026-11-30; looking down from a plane, for the owner's flight of 2026-12-02)

**Planned on the owner's word of 2026-11-30**, by multiple choice: "Flip + lag fix", released as v0.1.49-alpha by Tuesday
night 2026-12-01 (the owner flies Wednesday). **Launched beside v0.1.48-alpha's work** (T405 to T407 and its sweep, the
other session's; it takes T410 and up), the owner, 2026-11-30: "Nominally we could start now. Particularly if we raise
the limit on number of emulators", then by multiple choice "Four, sweep's timings noted": `emulators.max` is 4 (ADR 0070
amended, pushed by the v0.1.48 session); v0.1.48's sweep may read high timed parts (startup), rerun before being read as
a regression. No other flight fixes: the owner, "everything that bugged me on the last flight was already reported".
T402 (two-lane sweep) stays parked. Two implementers at once; **T409 merges first**, T408 rebases on it and wires the one
call; merges wait for v0.1.48's hold on `main` to lift, and land by Tuesday afternoon (Eastern) so the closing sweep and
the draft check fit before night; if T408 slips, T409 ships alone. Neither task touches `app/search/`, `app/areas/`,
`AreaDownload`, `RegionDownload`, `AreaTiles.kt`, `PlaceSearch.kt` or `OfflineMapList.kt` (wave 51's). Each task adds its
own named step function to `tools/android-ui.py` and one registration line, under a comment naming the task closed by
`# end Tnn` (the second to merge rebases). No research agents: the look-down design is the owner's own (2026-11-20, in
the window-seat idea) and pass one's Plan is triaged; the toggle is not a setting (one practice, ADR 0044: the view
follows the activity, overridden in place for the session). **After the critic** (2026-11-30, launch after edits): the
Horizon view's sweep, height and cache live in `Gnss.kt` and the plot clamps to 0..90 in `SkyPlot.kt`, now in T408's
Owns; there is no offline world elevation, so looking down needs downloaded areas along the route (an owner action);
the emulator's injected fixes carried no altitude, speed, course or age, and the recorder path stamps every fix "now",
both T409's; the moved position goes through a new `positionNow()` so waypoints, navigation and the recorder keep the
raw fix; there is no flying detector, so the flip reads the activity (Flying, picked or remembered); T408 is cut to
peaks only (aircraft below, lakes and glaciers and course-up go to Later) with fixed caps. Allowance: the 7-day meter
read 52 at planning (this session's usage file; resets 2026-12-04), two tasks at 1.5, 2 for the wave and 0.5 for the
release: 5.5, adding up to 57.5, under the hold of 97. At the close (2026-12-01, v0.1.49-alpha published) the meter read 55 (three tasks with T411, one sweep with two counted reruns, a critic and a release; about 4.5M fresh tokens over the wave's agents: T408 3.1M and T409 2.8M with the critic and the sweep counted in both, T411 0.3M), inside the figure, so the per-task figure stands.

### T408. The Horizon view turned over: looking down from the air

**Goal:** pass two of `docs/ideas/2026-11-10-window-seat-mode-with-the-fix-moved-up-to-now.md` as the owner described it
(2026-11-20): "an inversion of the current horizon mode: looking down instead of up ... the same view, just flipped."
The round plot's centre is the nadir, its rings are angles below the level (rim = level); the skyline and the named
peaks below are drawn there at their depression angle and bearing (`PlotGeometry.at` in `SkyPlot.kt` stops clamping to
0..90 for this mode). The observer stands at the phone's height above the ground (GPS altitude minus the ground there),
not at eye height: the sweep in `Gnss.kt` takes that height, a range of 200 km (terrain) at a coarse zoom
(`Horizon.windowsAround`'s coarse ring), names to 120 km from downloaded areas and the open maps only while flying (no
online peak reads at that range, ADR 0060's limits); the horizon cache is keyed by height as well, with a move threshold
that grows with height (not 100 m at 250 m/s). Terrain comes from the open maps, downloaded areas, and online elevation
when a connection exists; with none of them the view says so (its existing "no terrain" state). The view flips by
itself when the activity is Flying (`LiveReadout`'s activity, picked or remembered), with a "Looking down" / "Looking
up" toggle on the view to override for the session. Peaks only: no aircraft, lakes, glaciers or course-up in this task.
**Owns:** `androidApp/.../app/horizon/*`, `app/gnss/Gnss.kt` (the horizon section and the one call to T409's
`positionNow()` under Flying), `app/gnss/SkyPlot.kt` (the flip), `shared/.../horizon/HorizonPlace.kt` (a height on
`HorizonPoint`), `HorizonLayers.kt`, `HorizonLabels.kt`, `LabelProjection.kt`, `PeakRim.kt`, `shared/.../dem/Horizon.kt`
(range and coarse windows, if needed), a new `shared/.../horizon/LookDown.kt` and tests, its own step function in
`tools/android-ui.py`, `docs/reference/android-horizon-view.md`, the Horizon view section of `android-debug-routes.md`.
**Interacts with:** T409, through `MapController.positionNow()`: T409 adds it and merges first; T408 calls it from
`Gnss`'s position under Flying. T408's verifier runs one scenario across both: T409's replay at 10 km with a 3 s lag,
the Horizon view looking down.
**Done when:** `check` green; a unit test places a peak at its computed depression angle; `GET /horizon` with a chosen
point and `altM=10000&down=1` (metres above sea level; through the chosen-point path, no dependence on T409) at a
point 40 km from Mount Rainier's summit in the `rainier` pack reads the summit at about 8.1 degrees below level
(5,608 m below the eye over 40 km, plus curvature less refraction; within 0.5 degree; the report states the figure) and draws it in the flipped plot; the sweep's time and the process's memory with the three
kept horizons measured on the emulator; frames viewed upright at font 1.0 and on its side at font 2.0; a new step
`horizon-down` in `features-sky` saves the frame `horizon-down`, and `sweep-diff.py --check-first horizon-down` on the
branch finds it; strings in the report (ADR 0031).
**Checks:** none (the emulator's).
**Status: merged.** Verifier MERGE WITH NOTES on 0f2e2aae, then MERGE on the wiring delta 662a8439: `check` green (7023 tests), tour 10/10, Mount Rainier at -8.11° from 10 km, the crossing scenario looking down under Flying and up On foot; follow-ups in the log entry.

### T409. The phone's own fix moved up to now when flying

**Goal:** pass one of the same idea, as its Plan says: a pure extrapolation in `shared` (the fix, its speed and course,
its age; capped at 10 s and used only above a speed floor) with a test. `MapController.positionNow()` returns the moved
position under Flying and the raw fix otherwise; `lastLocation` stays the raw fix (waypoints, navigation, the recorder
and the other readers keep it). The puck stands at `positionNow()` with the fix itself faint behind it under Flying.
The fix's age is real on every path: `onRecorder` (which stamps the rebuilt fix "now", `MapController.kt` near line 653)
carries the fix's own elapsed time, or its age from `kept.time`, so a recorded flight extrapolates. `GET /readout`
reports `extrapolatedM` and the fix's age; the diagnostic dump keeps recent fix ages by provider, so Wednesday's flight
says whether the lag is the receiver's or the fused provider's. For the emulator: `POST /location` and the location
replay take `altM`, `speed`, `bearing` and `lagMs`, and a synthetic public flight fixture (a straight line past
Mount Rainier at 10 km and 230 m/s) is added.
**Owns:** a new `shared/.../readout/FixAhead.kt` and test, `MapController.kt` (`positionNow()`, the puck's position,
`fixElapsedMs`, `injectLocation`, `onRecorder`), `app/LocationPuck.kt`, `controls/ScaleBarRoutes.kt` (the readout
route), `tracking/Replay.kt`, the `POST /location` parameters in `Routes.kt`, the diagnostic dump's fix-age section, the
fixture, devtool's `readout` command (`--fix-age`), its own step function in `tools/android-ui.py`, the Live readout
section of `android-debug-routes.md`, `devtool-commands.md`'s readout line.
**Interacts with:** T408, through `positionNow()` (above); T409 merges first.
**Done when:** `check` green; `devtool readout` on the fixture with `--fix-age 3s` reports the moved position (about
690 m ahead at 230 m/s); on the emulator the fixture replayed with `lagMs=3000` under Flying: `GET /readout` shows
`extrapolatedM` near 690 and the fix age near 3000 ms, and a frame shows the puck and the faint fix apart; a step
`fix-ahead` in the `flights` debug part (or `features`, named in the report) saves the frame `fix-ahead`; a recorded
replay's fix age is not 0; strings in the report.
**Checks:** none (the emulator's).
**Status: merged.** Verifier MERGE WITH NOTES on 95e39a05: `check` green, FixAheadTest 6/0, tour 10/10, the readout under Flying and a recorded replay's fix age seen on the emulator; follow-ups in the log entry.

### T411. The closing sweep's two reds from wave 52: the fix's faint dot named, the look-down frame inside a public area

**Goal:** the closing sweep of 2026-12-01 (`dystopo-wt/sweep-w52/out/sweep-20261201-w52`, on cc509bf0) read two reds this
wave caused. (1) `a11y`: the long-press check (T383) failed on `dystopo-location-fix-dot`, T409's faint fix mark, which no
mark in `MapMarks` names; it joins the position mark's layers (`MapMarks.POSITION`), so a press on it reads "Your
position". (2) `diff`: the frame `horizon-down` was left out as outside the public areas (its fix 40 km west of the summit
lies outside `rainier`'s box in `areas.json`), so `-First horizon-down` matched nothing; `HORIZON_DOWN_FIX` moves inside
that box, still 10,000 m up, and the step's expectations and the docs that quote the point follow. The device tour's
offline check (`noRoadsRendered` in tour 1, roads 4 in tour 2) is a flake read by a counted rerun, not this task.
**Owns:** `app/tracking/MapMarks.kt` and `MapMarksTest`, `tools/android-ui.py` (`HORIZON_DOWN_FIX` and `horizon_down_step`),
the docs that quote the old point.
**Done when:** `check` green; on the emulator `GET /map/marks` lists no `unnamed` with the fix dot drawn (Flying, a
3 s lag) and `tools/android-a11y.py`'s long-press screen passes; the `horizon-down` step on the release build saves its
frame from the new point with the flipped plot and named peaks (viewed), and `sweep-diff.py` against the previous sweep
does not leave it out (`leftOut` empty for it).
**Checks:** none (the emulator's).
**Status: merged.** Verifier MERGE on 7bdafdfe: `check` green, `/map/marks` unnamed [] with the fix dot drawn, the a11y long-press screen ok, the release build's horizon-down frame inside rainier; follow-up in the log entry.

### Owner action for wave 52

- Before Wednesday's flight, download areas along the route (medium detail is enough): in the air with no Wi-Fi the
  look-down view has terrain and peak names only inside downloaded areas.

### Later from wave 52's plan

- The look-down view: aircraft below, lakes and glaciers below, course-up, a world elevation overview for offline flights.

