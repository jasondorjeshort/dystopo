---
date: 2026-12-20
status: resolved
area: sweep / wave 59's closing sweep and its counted rerun
---

# Wave 59's closing sweep: three reds after the fix, ruled at the release and left for the next wave

## Question

The closing sweep `out/sweep-20261220-w59` (at 4e644bb9) was red on `a11y`, `features-sky` and `update`. T552
answered `a11y`; the counted rerun `out/sweep-20261220-w59-rerun` (at 270fca0f, parts check, device-tour, routes,
a11y, features, features-sky, update, apk-strings) was red on `check`, `features-sky` and `update`. Are any of them
defects that should stop v0.1.59-alpha?

## What was tried

- `check`: the JUnit record of `:androidApp:testDebugUnitTest` read. T527's
  `RenderQueueTest.manyContourWindowsOverAColdSourceAllFinishOnTwoWorkers` failed at line 101: "each tile rendered
  once, whoever asked: {10/499/400=2}", while the sweep's emulator loaded the PC. The same code passed `check` in the
  first sweep. A stopped T553 implementer ran the test 40 rounds on a quiet PC: no duplicate.
- `features-sky`: both sweeps ran out the 2700 s table ceiling (2711 s in the first) after 7 emulator restarts at the
  6 GB line, about 180 s each. Its one failed step, `sky-agree` (Flying, elevations 246, 246 and 249.1 m), is the
  known case in `tools/sweep-known.json` (until 61; finding
  `docs/findings/2026-12-05-sky-agree-flying-spread-over-tolerance-at-one-zoom.md`); the timeout hides that match.
  A timed-out part writes no line to T528's record, so the record never lifts its ceiling.
- `update`: `real-api` failed with "The update check did not work". The releases API answered 404 without a token:
  the repository had been made private by accident after wave 58's sweep. The owner made it public again the same day.
- `upgrade` (the draft check `out/sweep-20261221-draft59`, after the ruling): a track still recording when 0.1.59
  was installed over 0.1.58 was missing from the Tracks list (`survived` 75 s against about 40 s; the store's files
  intact). Two reruns (`out/sweep-20261221-draft59-upgrade`, `-upgrade2`) kept it; 0.1.57 to 0.1.58 kept it too.

## Result

None is a product defect that stops the release. `check` is a timing-sensitive test: under load a caller can ask
for a tile after its render has finished and left the in-flight set, or the queue has a real dedupe gap. A duplicate
render wastes work and draws the same tile, so it stays a test question until shown otherwise. `features-sky` is
the tool's ceiling. `update` was the repository's visibility. The owner asked (2026-12-20) that findings go to the
next wave rather than delay the release further; the coordinator ruled the counted rerun green by hand on these
grounds, and the release's log entry names both folders.

## Next

1. The render queue test (the board's Later): find whether a caller can miss a finished render (a gap in
   `RenderQueue.kt`) or only the test's timing; make it hold under load, 30 runs beside a CPU load.
   **Done (T554):** a real gap in the queue, not the test. An asker read the cache (a miss) and only then joined the
   in-flight set; a render that was kept and left the set between the two was made a second time. A job now looks at the
   cache again when it is claimed (`SharedRenders`' `kept`); a test forces the interleaving.
2. **Done (T555).** features-sky's ceiling: exclude the in-part restarts from the counted time, or split the part, or raise its
   table value; a timed-out part should still let a known case match.
3. upgrade's `survived`: whether a track recording at the install can drop out of the list (the app's recording
   store at a kill) or the step reads the list too early; a wait or a retry only once the first is ruled out.
   **Done (T557):** neither; the step read the list while its own Back was closing it. No track was lost, and none was
   recording: `create-data` had finished it. The run's own frames show it (`ui/upgrade/08-new-map.png` draws the track
   before the list was read, the Routes screen seconds later, `09-routes-list.png`, says "Tracks · 1"). On a busy guest
   the list opened after `tracks_list`'s 5 s wait, so `tracks_bar` sent Back, and the next `uiautomator dump` fell into
   the closing: the title, the count chips and the bar's chips, but no row. The published 0.1.59 gave that same dump
   again when the taps took effect late (2 of 5 tries at 1.86 to 1.91 s; none after the fix). `tracks_bar` no longer
   takes such a dump for the bar's, and `tracks_list` reads again when the All chip counts rows the dump lacks; a list
   that counts 0 fails at once. `survived` reports the chips (`listCounts`). The store at a kill, tried apart on 0.1.59: a
   track being recorded when `install -r` (2 of 2) or `kill -9` (1 of 1) ended the app was listed and recording again
   after the next start, the cut noted as a gap.
4. **Done (T556).** update's `real-api`: when the API answers 404, report the repository's visibility as the reason instead of
   reading it as a product red.
