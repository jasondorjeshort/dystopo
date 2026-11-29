# Handoff

Coordinator state. Subagents follow their brief, not this file. Format from the Hatchery base.
Updated: 2026-11-29, at the commit that carries this file (wave 51 open: four implementers launched), by the main session in the second clone
Resume: this file, `docs/reference/machines.md` (its second-clone paragraph), the `wave` skill, the last closed wave's record
`docs/tasks/wave-50.md` (and `wave-49.md` for the larger wave before it), the board's Later in `docs/TASKS.md`.

## Now

- **Wave 51 is open** (`docs/TASKS.md` › Wave 51: eight tasks, T396 to T403, after its critic; the owner's "Fixes + release speed"). Running: the implementers of T397 (summit rule, emulator 5570), T398 (direct-mode z14 and the credit, 5572), T400 (the draft check as a sweep run, `-EmuPort 5580`) and T401 (the map from changed files to sweep parts, no emulator), all Opus, worktrees `dystopo-wt/Tnn` [no-check: sibling folders]. Next by the wave's order: verifiers as each reports; T396 after T397 merges; T399 as a slot frees; T403 after T396 and T398; T402 last and alone. ADR 0024 was amended (the gate after a fix) and ADR 0060 gained the peak-names line, both 2026-11-29.
- **Wave 50 is closed and v0.1.46-alpha is published** (a pre-release, 2026-11-29 00:59 UTC, read back from GitHub; tag on a4bc024c): one hotfix task, T395, for issue #35 (a 1 GB `OutOfMemoryError` when a long press asks for the sun line on a phone with no DEM pack). Issue #35 is closed from the release. The log entries of 2026-11-28 have the diagnosis, the sweep (one full run, one counted rerun of `check` and `two-maps`, both first failures the machine's) and the draft's checks (`features` 22 of 25 there, the three for the agent's emulator, all green in the sweep). No hold stands on `main`.
- **Cost:** the 7-day meter read 34 at planning and 37 at the close (2026-11-29 01:00 UTC), against 4.25 figured; the figures stand. T395's four agents took 1.1M fresh tokens. The hold is 97; the next reset is 2026-12-04 04:00 UTC.
- **The close's other steps:** the wave's record is `docs/tasks/wave-50.md` and T395's follow-ups are one line in the board's Later (the board was trimmed by three lines to fit its cap). Hatchery has no commit past this project's base line (fetched 2026-11-29), so no update. No brainstorm offer: this session already made its one, after wave 49's close; no rest review (the last was 2026-11-26). `sweep-w49` and `sweep-w49b` were already gone.
- **On the PC:** no emulator, server or Gradle process of this session runs; the live viewer on 8765 is down. The main checkout is the phone session's and sits on the merged branch `task/gps-clock-log`. `dystopo-wt/sweep-w50` [no-check: a sibling folder] holds the release's sweep folders (`out\sweep-20261128-w50` and `-rerun`, the next release's `-Prev`); `dystopo-wt/T365` holds the flight recordings.

## Next

1. Run wave 51 by its order (the triage of 2026-11-29 is done; the owner's answers are in the ideas; routes in tile areas, the rescue screen and the two findings of 2026-11-27 are wave 52's). Four ADR predictions fall due 2026-12-01 (ADR 0043, 0048 twice, 0052); ADR 0072's first is checked at wave 51's close (the owner: the hotfix wave does not count). The next triage turns the five answered Questions into their blocks.
2. Candidates from the board's Later: the owner's screenshots of 2026-11-29 (the finding of that day, four fixes; the owner chose the viewshed reading online elevation and direct mode's elevation to z14 for views and downloads, built in the next wave after the triage; and the waypoint card's Rename and Delete); T395's follow-ups (the unbounded windows its audit listed in the tile, pack-server and shade paths; a sweep step that long-presses with no DEM pack; the emulator script pushing a pack by default); the two open findings of 2026-11-27; the kept folder's write through a temporary document; `/screenshot` answering before the labels are placed; the `release` skill's step 5 naming what `features` needs on a fresh emulator (met again at this release: the debug build, its location grant, the Rainier pack, a clean save folder); the Kotlin compile running out of heap (twice on 2026-11-28).
3. A chore when an agent next runs: remove the investigation's worktree `dystopo-wt/inv-viewpoint` [no-check: a sibling folder] (a scratch probe command uncommitted, copied to the session's scratchpad); remove `dystopo-wt/sweep-w49c` [no-check: a sibling folder] (superseded as `-Prev` by `sweep-w50`); `sweep-w48` stays while a sweep's `-DataDir` points at its `out`. Start the live viewer on 8765 if the owner wants it.

## Waiting on user

- **v0.1.46-alpha on your phone:** the update is offered by the app's own check. A long press zoomed in close, away from any offline elevation map, should now show the sun line within a few seconds. After a day with it in the background, the read the board's Owner actions asks for (ADR 0071's first prediction).
- **Your phones:** both dropped off wireless adb on 2026-11-26; reconnect them when you next need them.
- **For your eye, wave 49** (each merge commit's body has its sentences; v0.1.45-alpha's before-and-after sheet shows the screens): the glance view while GPS searches (T384), the GPS clock lines (T385), a saved area's Detail sheet (T386), the long press's marks (T383), search and peaks inside a downloaded area (T377, T378), the first launch's recentre (T382), the kept folder (T380).
- **Wave 48's wording and looks, the flight recordings in `dystopo-wt/T365/out/flights/`, ADR 0067's step two:** as the handoff of 2026-11-26 listed them (`git show 64007414:docs/HANDOFF.md`).
- **Hatchery:** six ideas titled `For the base: ` wait here for Hatchery's triage.

## Open findings

- `docs/findings/2026-11-29-on-a-summit-the-viewshed-names-no-peaks-and-the-viewpoint-sits-under-the-terrain.md`: open (an investigation at Rainier of the owner's screenshots; its Next is four tasks).
- `docs/findings/2026-11-27-an-areas-elevation-source-is-sometimes-missing-from-a-terrain-read.md`, `2026-11-27-a-download-restarted-in-the-background-waits-for-the-screen.md`: open (tasks for the next wave).
- `docs/findings/2026-11-25-tile-cache-index-walk-loops-in-the-background.md`: open for its Next 2 alone, the owner's day in the background on a phone.
- `docs/findings/2026-11-26-the-error-of-a-guessed-flight-position-measured-from-two-recordings.md`, `2026-11-24-the-map-render-thread-never-rests-while-flights-are-drawn.md`, the five planning findings of 2026-11-23: open.
- `docs/findings/2026-11-22-research-for-the-clock-the-moving-horizon-and-the-full-screen-panorama.md`, `2026-11-20-aircraft-layer-sources-and-display.md`, `2026-11-18-github-rate-limit-reddened-two-sweep-parts.md`, `2026-11-16-research-for-pending-ideas.md`, `2026-11-15-a-drive-as-a-speed-profile.md`, `2026-11-05-emulator-private-bytes-grow-per-cold-launch.md` (guarded), `2026-10-26-routing-graph-build-runs-out-of-memory-on-the-phone.md`: open.
