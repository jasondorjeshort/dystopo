# Handoff

Coordinator state. Subagents follow their brief, not this file. Format from the Hatchery base.
Updated: 2026-12-05, at commit 15bbec39, by the main session in the second PC's clone `dystopo 2` [no-check: a sibling folder]
Resume: this file, `docs/reference/machines.md` (The second PC), the `wave` skill, the board `docs/TASKS.md` (wave 55, "The second half, re-planned 2026-12-05" and its Round 2 paragraph), the last closed wave's record `docs/tasks/wave-54.md`.

## Now

- **This clone's session coordinates wave 55** (the owner, 2026-12-05) on the owner's account; the 7-day meter read 51% after the /clear, no 5-hour meter shown. The wave 56 session (the main checkout) may also push `main`: run `main-news.sh` before every merge.
- **Merged this session:** T444h, T459, T455, T443h, T463, T443i, then after the /clear T461 (51d1e4e1), T454b (86f55f6b, MERGE WITH NOTES: features-sky judged alone, as the map answered nearly every device part) and T462 (47f1d609); each logged. ADR 0074 amended (6fa30fef, after a survey and a critic): the cap's byte count kept across a resume, a download stopped at the cap continues on its tap; T464 builds it.
- **In flight** (reports and briefs in `out/wave55/` [no-check: gitignored]; a finished agent's resume after a /clear may not reach this session: read its transcript under the project's `subagents/` folders):
  - T456 (pure lane, the partitioned graph): an Opus implementer, worktree `dystopo-wt/T456`, its packs under `out/wave55/T456/`; the format stop may end it with a report (the owner's choice then); then a Sonnet verifier.
  - T454 (emulator lane, the sweep harness): an Opus implementer, AVD `dystopo35-T454`, ports 8701 and 5580; then a Sonnet verifier with `-SweepThrough two-maps -SweepArgs "-EmuLimitGB 14"`.
  - A Haiku cleanup chore for T462.
- **Machine:** worktrees are registered to the sibling clone `dystopo`; a verify worktree belongs to the clone that ran `verify-task.ps1` (remove it with `-Main`). Width: two Gradle agents, one always without an emulator. Memory is tight: T454b's verifier sweep had its emulator guard-stopped at the 4 GB free-RAM floor. The live viewer on 8765 is not running.
- **Wave 56** (the other session, the owner's choice): a fixup wave (the peak-mark tie, the summit viewshed, the readout blinks, the routing OOM). No map-data changes.

## Next

1. On each verifier's MERGE, the merge sequence (header and log files written with Write), then a Haiku cleanup chore against the `dystopo` clone.
2. Pure lane after T456: T460, the v0.1.54 debug APK chore. Emulator lane after T454: T464 (a terms fix, first), T443b, T443j, T443e, T444c, then round 2's series to the cut line after T445.
3. Before the next closing sweep on this PC: a verify worktree's `upgrade` and `update` fail on the release APK's signing key (INSTALL_FAILED_UPDATE_INCOMPATIBLE; T454b's status line).
4. Triage (the scan): the ADR predictions due since 2026-12-01 (ADR 0043, ADR 0048 twice, ADR 0052) and the two review points of the context trim (6338df01). Later: a finding for `TileCacheTest > awaitReadyDoesNotTimeOutWhileTheWalkIsHeld`; on the first PC the chores in `git show d0d3487a:docs/HANDOFF.md` (Next 6) and wave 54's costs.

## Waiting on user

- **v0.1.54-alpha on your phone:** a long drive between two downloaded areas, Main roads only in the picker, and search in a place you browsed but never downloaded. Tell me what you see.
- **This PC's startup budget** (a chore after T454) needs the PC otherwise idle for about an hour, before the second skipped closing sweep: say when. Still open: the tile-host letter, the flight's diagnostic report, v0.1.48 to v0.1.53 on the phone, wireless adb.

## Open findings

- `docs/findings/2026-12-05-closing-sweep-on-the-second-pc.md` (T454 answers it) and `docs/findings/2026-12-05-sky-agree-flying-spread-over-tolerance-at-one-zoom.md` (its next step is a follow-up of T454b).
- Also open: `docs/findings/2026-11-08-airport-gate-walking-routing.md`, and the `open` rows of `docs/findings/README.md`. The cold-start updater finding (2026-12-02) is fixed by T440 and waits to be marked resolved.
