# Handoff

Coordinator state. Subagents follow their brief, not this file. Format from the Hatchery base.
Updated: 2026-12-05, after f35be272, by the main session in the second PC's clone `dystopo 2` [no-check: a sibling folder]
Resume: this file, `docs/reference/machines.md` (The second PC), the `wave` skill, the board `docs/TASKS.md` (wave 55, "The second half, re-planned 2026-12-05" and its two rounds), the last closed wave's record `docs/tasks/wave-54.md`.

## Now

- **This clone's session coordinates wave 55** (the owner, 2026-12-05). The wave 56 session (the main checkout) may also push `main`, so run `main-news.sh` before every merge. The 7-day meter read 48% at the resume; no 5-hour meter is shown.
- **Merged today:** T450, T446b, T454c, T443g, T444h (fa4a56c7), T459 (c60d73fb: proposal 0081 adopted, ADR 0073 and 0079 amended; T456, T457, T458, T460 carry it on the board), T455 (b51d1460).
- **In flight** (scratch `out/wave55/` [no-check: gitignored]):
  - T454b (emulator lane): Opus implementer, AVD `dystopo35-T454b`, console 5580, host 8701.
  - T443h (pure lane): Opus implementer.
  - T455's cleanup chore (Haiku).
- **Worktrees** are registered to the sibling clone `dystopo` (its `git worktree` and `worktree-remove.ps1`); a verify worktree belongs to the clone that ran `verify-task.ps1` (pass `-Main`).
- **Width on this PC** (the owner): at most two agents that use Gradle, one of them always without an emulator; verifiers and chores count. The live viewer on 8765 is not running.
- **Wave 56** (the other session, the owner's choice): a fixup wave: the peak-mark tie (finding addendum d8d86694), the summit viewshed (2026-11-29), the readout blinks (2026-11-23), the routing OOM (2026-10-26). No map-data changes.

## Next

1. As T454b and T443h report: a verifier each (T454b Sonnet with `-Mapped -SweepParts features-sky` on its AVD; T443h Haiku `-Checks`), then the merge sequence.
2. Then by the board's order: pure lane T463, T443i, T461, T462, T456, T460, the v0.1.54 debug APK chore; emulator lane T454, T443b, T443j, T443e, T444c, then round 2's series to the cut line after T445.
3. A Haiku chore starts the live server from the main checkout when a Gradle slot is free.
4. Triage (the scan): the ADR predictions due since 2026-12-01 (ADR 0043, ADR 0048 twice, ADR 0052) and the two review points of the context trim (6338df01).
5. Later: a finding for `TileCacheTest > awaitReadyDoesNotTimeOutWhileTheWalkIsHeld`, red under load on this PC and on `main`. On the first PC: the chores in `git show d0d3487a:docs/HANDOFF.md` (Next 6) and wave 54's costs.

## Waiting on user

- **v0.1.54-alpha on your phone:** a long drive between two downloaded areas, Main roads only in the picker, and search in a place you browsed but never downloaded. Tell me what you see.
- **This PC's startup budget** (a chore from T454) needs the PC otherwise idle for about an hour. It must run before the second skipped closing sweep, so say when. Still open: the tile-host letter, the flight's diagnostic report, v0.1.48 to v0.1.53 on the phone, wireless adb.

## Open findings

- New 2026-12-05 (T454 and T454b answer them):
  - `docs/findings/2026-12-05-closing-sweep-on-the-second-pc.md`
  - `docs/findings/2026-12-05-peaks-tiles-window-reaches-past-its-seeded-tiles.md`
  - `docs/findings/2026-12-05-sky-agree-flying-spread-over-tolerance-at-one-zoom.md`
- Also open: `docs/findings/2026-11-08-airport-gate-walking-routing.md`, and the `open` rows of `docs/findings/README.md`. The cold-start updater finding (2026-12-02) is fixed by T440 and waits to be marked resolved.
