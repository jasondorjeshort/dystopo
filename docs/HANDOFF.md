# Handoff

Coordinator state. Subagents follow their brief, not this file. Format from the Hatchery base.
Updated: 2026-11-30, at the commit that carries this file (v0.1.47-alpha published; wave 51's close to do), by the main session in the second clone
Resume: this file, `docs/reference/machines.md` (its second-clone paragraph), the `wave` skill, the last closed wave's record
`docs/tasks/wave-50.md` (and `wave-49.md` for the larger wave before it), the board's Later in `docs/TASKS.md`.

## Now

- **v0.1.47-alpha is published** (a pre-release, 2026-11-30 05:54 UTC, read back from GitHub; tag on a46bb784, versionCode 2771). Wave 51's eight merged tasks (T396 to T401, T403, T404); the closing sweep green on 97b5274f after one counted rerun of `device-tour`; the draft checked by `sweep.ps1 -FromDraft` in 2,660 s, all green. The log entry of 2026-11-30 has the figures. The hold on `main` is cleared.
- **T402 is stopped and moved to wave 52** (the owner chose "Release sooner", 2026-11-30): branch `task/T402` at 5da321a5 and worktree `dystopo-wt/T402` [no-check: a sibling folder] kept; its board entry's Status says what is built and what is left.
- **Wave 51 is not closed yet:** the board still carries it; its close (the `wave` skill's Close) is Next 1.
- **On the PC:** no emulator of this session runs. Two `java.exe` (PIDs 87116, 3104) were up after the sweeps, likely Gradle daemons of the sweep worktrees, not stopped. `dystopo-wt/sweep-w51` [no-check: a sibling folder] holds `out\sweep-20261129-w51` (the next release's `-Prev`) and `-rerun`; `dystopo-wt/rel-047` [no-check: a sibling folder] the draft's check (`out\sweep-20261130-rel047`). The main checkout is the phone session's (`task/gps-clock-log`); `dystopo-wt/T365` holds the flight recordings.

## Next

1. Close wave 51 (`wave` skill, Close): the cost reading, the record `docs/tasks/wave-51.md` [no-check: written at the close], the merged tasks' follow-ups into Later, ADR 0072's first prediction (expected not met), the brainstorm offer. Four ADR predictions fall due 2026-12-01 (ADR 0043, 0048 twice, 0052). Wave 52 then: T402 resumed, routes in tile areas, the rescue screen, the two findings of 2026-11-27; the next triage turns the five answered Questions into their blocks.
2. Candidates from the board's Later: the owner's screenshots of 2026-11-29 (the finding of that day, four fixes; the owner chose the viewshed reading online elevation and direct mode's elevation to z14 for views and downloads, built in the next wave after the triage; and the waypoint card's Rename and Delete); T395's follow-ups (the unbounded windows its audit listed in the tile, pack-server and shade paths; a sweep step that long-presses with no DEM pack; the emulator script pushing a pack by default); the two open findings of 2026-11-27; the kept folder's write through a temporary document; `/screenshot` answering before the labels are placed; the `release` skill's step 5 naming what `features` needs on a fresh emulator (met again at this release: the debug build, its location grant, the Rainier pack, a clean save folder); the Kotlin compile running out of heap (twice on 2026-11-28).
3. Chores: `inv-viewpoint` [no-check: a sibling folder] needs `-DiscardChanges` (its probe is saved); `sweep-w50` can go once nothing points at it; the main checkout's `tools/verify-task.ps1` is behind origin/main (verifiers use a worktree's copy); `dystopo-wt/T396-verify` [no-check: a sibling folder] is held by an unnamed process (retry its removal); `dystopo-wt/T396`, `inv-viewpoint` and `sweep-w49c` [no-check: sibling folders] are the main checkout's worktrees, to remove from there when its session is idle; the verify guide should say `first-run`'s server flow needs `:tilebuild:installDist` and the Rainier packs in the worktree (T398's verifier); `sweep-w48` stays while a sweep's `-DataDir` points at its `out`. Start the live viewer on 8765 if the owner wants it.

## Waiting on user

- **v0.1.47-alpha on your phone:** offered by the app's own check. On a summit, "What can I see from here" should name the peaks with no offline map (online names, kept); the map draws coarse, then sharpens. After a day with it in the background, the read the board's Owner actions asks for (ADR 0071's first prediction).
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
