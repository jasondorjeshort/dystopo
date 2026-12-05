# Handoff

Coordinator state. Subagents follow their brief, not this file. Format from the Hatchery base.
Updated: 2026-12-05, after 73ae7866, by the main session in the second PC's clone `dystopo 2` [no-check: a sibling folder]
Resume: this file, `docs/reference/machines.md` (The second PC), the `wave` skill, the board `docs/TASKS.md` (wave 55, "The second half, re-planned 2026-12-05" and its two rounds), the last closed wave's record `docs/tasks/wave-54.md`.

## Now

- **This clone's session coordinates wave 55** (the owner, 2026-12-05). A chores session in the main checkout also pushes the board and handoff, so run `main-news.sh` before every merge. Account: the owner's. The 7-day meter read 48% at 2026-12-05's resume; no 5-hour meter is shown.
- **Merged today:** T450 (12c29e1b), T446b (f7b3e458), T454c (db5f18f9), T443g (b1fbb134). Round 2 passed its critic (`launch after edits`, answered in 73ae7866), so the whole second half is launchable in the board's order.
- **In flight** (scratch in `out/wave55/` [no-check: gitignored]):
  - T444h: pushed at 7d25e447, its own verify `ok`; a Haiku verifier (`-Checks`, no emulator) is running. Report in `out/wave55/T444h-report.txt` [no-check: gitignored].
  - T455: Opus implementer, worktree `dystopo-wt/T455`; no report yet.
  - T459: proposal 0081 drafted on `task/T459` (40c9d2c8); its critic is running.
- **Width on this PC** (the owner): at most two agents that use Gradle, and one of them always has no emulator. Verifiers and chores count. The live viewer on 8765 is not running. The emulator lane (T454b first) has not started: both slots held pure work.
- **Wave 56** (the other session, Dystopo 56, the owner's choice): a fixup wave in this order: the peak-mark tie (finding addendum d8d86694), the summit viewshed (finding 2026-11-29), the readout blinks (finding 2026-11-23), the routing OOM (finding 2026-10-26). No map-data changes in it.

## Next

1. T444h's verifier, then the merge sequence. Then T443h (pure lane, after T444h) and the emulator lane's T454b in the freed slots.
2. T455's verifier when it reports. T459's critic, then the revision and the coordinator's adoption; T457, T458, T460 are re-read against the adopted text before they launch.
3. Then the board's order: pure lane T463, T443i, T461, T462, T456, T460, the v0.1.54 debug APK chore; emulator lane T454, T443b, T443j, T443e, T444c, then round 2's series to the cut line after T445.
4. A Haiku chore starts the live server from the main checkout when a Gradle slot is free.
5. Triage (the scan): the ADR predictions due since 2026-12-01 (ADR 0043, ADR 0048 twice, ADR 0052) and the two review points of the context trim (6338df01).
6. Later: `TileCacheTest > awaitReadyDoesNotTimeOutWhileTheWalkIsHeld` fails under load on this PC (main too; T444h's report): a finding. On the first PC: the chores in `git show d0d3487a:docs/HANDOFF.md` (Next 6) and wave 54's costs.

## Waiting on user

- **v0.1.54-alpha on your phone:** a long drive between two downloaded areas, Main roads only in the picker, and search in a place you browsed but never downloaded. Tell me what you see.
- **This PC's startup budget** (a chore from T454) needs the PC otherwise idle for about an hour. It must run before the second skipped closing sweep, so say when. Still open: the tile-host letter, the flight's diagnostic report, v0.1.48 to v0.1.53 on the phone, wireless adb.

## Open findings

- New 2026-12-05 (T454, T454b and T455 answer them):
  - `docs/findings/2026-12-05-closing-sweep-on-the-second-pc.md`
  - `docs/findings/2026-12-05-peaks-tiles-window-reaches-past-its-seeded-tiles.md`
  - `docs/findings/2026-12-05-sky-agree-flying-spread-over-tolerance-at-one-zoom.md`
  - `docs/findings/2026-12-05-range-cache-kept-pre-republish-blocks-after-t269.md`
- Also open: `docs/findings/2026-11-08-airport-gate-walking-routing.md`, and the `open` rows of `docs/findings/README.md`. The cold-start updater finding (2026-12-02) is fixed by T440 and waits to be marked resolved.
