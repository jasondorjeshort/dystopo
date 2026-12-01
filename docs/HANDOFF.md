# Handoff

Coordinator state. Subagents follow their brief, not this file. Format from the Hatchery base.
Updated: 2026-12-01, at the commit that carries this file (v0.1.49-alpha published, wave 52; wave 51's and wave 52's record moves to do), by the wave 52 session (first clone's worktree `dystopo-wt/coord-w52`), over the hotfix session's text of 2026-11-30
Resume: this file, `docs/reference/machines.md` (its second-clone paragraph), the `wave` skill, the last closed wave's record
`docs/tasks/wave-50.md`, the board's Later in `docs/TASKS.md`. Two sessions share this file: the hotfix session (wave 51, T412 and up: T413, T414 in flight) and the wave 52 session (T408, T409, T411; done but for its record).

## Now

- **v0.1.48-alpha is published** (a pre-release, 2026-12-01 01:47 UTC, read back from GitHub; tag on 2aae0d7f, versionCode 2792): the hotfix for v0.1.47 of the owner's three reports (T405 search memory, T406 "Updating" / "Update queued", T407 a large area's elevation-only Update), with T410. The log entry of 2026-11-30 has the sweep's three runs and the figures. The hold on `main` is cleared and the wave 52 session told.
- **v0.1.49-alpha is published** (a pre-release, 2026-12-01 07:40 UTC, read back from GitHub; tag on 3448a711, versionCode 2812): wave 52 for the owner's flight of 2026-12-02: T408 the Horizon view looking down while Flying, T409 the position moved ahead for the fix's age while Flying, T411 the closing sweep's two reds (the fix dot named, the look-down frame inside `rainier`). The log entry of 2026-12-01 has the sweep, its two counted reruns and the draft's checks. The hold on `main` is cleared and the hotfix session told.
- **The next release's `-Prev`:** `dystopo-wt/sweep-w52/out/sweep-20261201-w52-combined` [no-check: a sibling folder] (the full sweep on cc509bf0 with the T411 rerun's a11y and features-sky frames; the reruns in `-tour` and `-t411` beside it; a worktree of the first clone). `sweep-048` is no longer `-Prev`.
- **Wave 51 is not closed yet** (Next 1). T402 is in wave 52 (branch `task/T402` at 5da321a5 kept).
- **On the PC:** no emulator of either wave runs but the hotfix session's T413/T414 (5660, 5670).

## Next

1. Close wave 51 (`wave` skill, Close): the cost reading, `docs/tasks/wave-51.md` [no-check: written at the close], follow-ups into Later (T405, T406, T407's lists in their log entries), ADR 0072's first prediction, the brainstorm offer. Four ADR predictions fall due 2026-12-01 (ADR 0043, 0048 twice, 0052).
2. Wave 52's close: the hotfix session moves waves 51 and 52 together after v0.1.50 (one run of the recipe's script for 51 and 52; moving 52 alone failed the board's 300-line check, the board being 538 lines, and Later may need trimming); move wave 52 to `docs/tasks/wave-52.md` [no-check: written at the close] by the recipe (its follow-ups: T409's no fallback to the readout's speed and course, the fix-ahead step outside the default sweep; T408's first look-down sweep from downloaded areas on a phone unmeasured; T411's long press on the faint fix dot alone; and the plan's Later line: aircraft, lakes and glaciers below, course-up, a world elevation overview); the brainstorm offer. Its close reading is in the wave paragraph (meter 55; 4.5M fresh tokens). Chores: the local branches `task/T408`, `task/T409` in the first clone (`task/T411` is gone) refuse `-d` until its checkout's `main` catches up (never `-D`); worktrees `coord-w52` and, once it stops being `-Prev`, `sweep-w52`.
3. After the flight (2026-12-02): ask the owner for the diagnostic dump; its fix ages by provider say whether the lag is the receiver's or the fused provider's (the window-seat idea's open question), and how the look-down view and the moved dot behaved.
4. Fix the briefs' traps met at this release (the release or sweep skill): a sweep needing the release key runs in a worktree of the clone holding it; `-EmuPort` is even within 5554-5682; a new worktree needs `local.properties` and `:tilebuild:installDist`.
5. Candidates from the board's Later, as the handoff at 9e0e3317 listed them (`git show 9e0e3317:docs/HANDOFF.md`).
6. Chores: remove worktrees `T405`, `T405-verify`, `T406`, `T406-verify`, `T407`, `T407-verify`, `T410`, `rel-047`, `rel-048`, `rel-048t` and `sweep-048` once nothing points at them (keep `sweep-048` while it is `-Prev`; `sweep-048k` and `sweep-w51` [no-check: sibling folders] belong to the first clone); delete the merged task branches; `inv-viewpoint` needs `-DiscardChanges`; the AVD `dystopo35-T406v` was left by its sweep.

## Waiting on user

- **v0.1.48-alpha on your phone:** offered by the app's own check. Search in your areas should answer again (a very large area may say "Larger places only"); an Update in progress reads "Updating" or "Update queued"; the large area's Update fetches only elevation; lowering detail works offline. Tell me what you see; the phone-scale index was not reproduced on emulators.
- **Before Wednesday's flight, v0.1.49-alpha:** download areas along your route (medium detail is enough): in the air without Wi-Fi the look-down view has land and peak names only inside downloaded areas. Pick Flying in the readout so the view turns over and the dot moves ahead. After the flight, a diagnostic report (Settings, Report a problem) carries the GPS fix ages.
- **Your phones:** reconnect wireless adb when you next need them checked.
- **Earlier items** (wave 49's and 48's screens for your eye, the flight recordings, ADR 0067's step two, the six `For the base: ` ideas for Hatchery): as `git show 9e0e3317:docs/HANDOFF.md` lists them.

## Open findings

- As listed at 9e0e3317 (`git show 9e0e3317:docs/HANDOFF.md`): the summit viewshed finding of 2026-11-29, the two of 2026-11-27, the background index walk of 2026-11-25 (its Next 2), and the older open findings there.
