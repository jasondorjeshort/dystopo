# Handoff

Coordinator state. Subagents follow their brief, not this file. Format from the Hatchery base.
Updated: 2026-12-05, at commit 694eb9c2, by the main session in the second PC's clone `dystopo 2` [no-check: a sibling folder]
Resume: this file, `docs/reference/machines.md` (The second PC), the `wave` skill, the board `docs/TASKS.md` (wave 55, "The second half, re-planned 2026-12-05" and its Round 2 paragraph), the last closed wave's record `docs/tasks/wave-54.md`.

## Now

- **This clone's session coordinates wave 55** (the owner, 2026-12-05) on the owner's account; the 7-day meter read 51% after the /clear, no 5-hour meter shown. The wave 56 session (the main checkout) may also push `main`: run `main-news.sh` before every merge.
- **Merged this session:** T444h, T459, T455, T443h, T463, T443i, then after the /clear T461 (51d1e4e1) and T454b (86f55f6b, MERGE WITH NOTES: features-sky judged alone, as the map answered nearly every device part); each logged.
- **In flight** (reports and briefs in `out/wave55/` [no-check: gitignored]; a finished agent's resume after a /clear may not reach this session: read its transcript under the project's `subagents/` folders):
  - T462 (pure lane, the editor's rules): an Opus implementer, worktree `dystopo-wt/T462`; then a Haiku verifier (`-Checks`).
  - T454 (emulator lane, the sweep harness): an Opus implementer, AVD `dystopo35-T454`, ports 8701 and 5580; then a Sonnet verifier with `-SweepThrough two-maps -SweepArgs "-EmuLimitGB 14"`.
  - A Haiku cleanup chore for T461 and T454b (branches, worktrees, the `dystopo35-T454b*` AVDs).
- **Machine:** worktrees are registered to the sibling clone `dystopo`; a verify worktree belongs to the clone that ran `verify-task.ps1` (remove it with `-Main`). Width: two Gradle agents, one always without an emulator. Memory is tight: T454b's verifier sweep had its emulator guard-stopped at the 4 GB free-RAM floor. The live viewer on 8765 is not running.
- **Wave 56** (the other session, the owner's choice): a fixup wave (the peak-mark tie, the summit viewshed, the readout blinks, the routing OOM). No map-data changes.

## Next

1. On each verifier's MERGE, the merge sequence (header and log files written with Write), then a Haiku cleanup chore against the `dystopo` clone.
2. Pure lane after T462: T456, T460, the v0.1.54 debug APK chore. Emulator lane after T454: T443b, T443j, T443e, T444c, then round 2's series to the cut line after T445.
3. **A decision before T444g** (T461's follow-up): a dense part measured 3.2 times its estimate (the Netherlands, central Amsterdam: 107.5 MB against 33.8), so the real 50 MB cap stops it about halfway. Options: a density factor per region, a lower part limit on dense ground, re-cutting from bytes fetched. A survey agent, then a task.
4. Before the next closing sweep on this PC: a verify worktree's `upgrade` and `update` fail on the release APK's signing key (INSTALL_FAILED_UPDATE_INCOMPATIBLE; T454b's status line).
5. Triage (the scan): the ADR predictions due since 2026-12-01 (ADR 0043, ADR 0048 twice, ADR 0052) and the two review points of the context trim (6338df01). Later: a finding for `TileCacheTest > awaitReadyDoesNotTimeOutWhileTheWalkIsHeld`; on the first PC the chores in `git show d0d3487a:docs/HANDOFF.md` (Next 6) and wave 54's costs.

## Waiting on user

- **v0.1.54-alpha on your phone:** a long drive between two downloaded areas, Main roads only in the picker, and search in a place you browsed but never downloaded. Tell me what you see.
- **This PC's startup budget** (a chore after T454) needs the PC otherwise idle for about an hour, before the second skipped closing sweep: say when. Still open: the tile-host letter, the flight's diagnostic report, v0.1.48 to v0.1.53 on the phone, wireless adb.

## Open findings

- `docs/findings/2026-12-05-closing-sweep-on-the-second-pc.md` (T454 answers it) and `docs/findings/2026-12-05-sky-agree-flying-spread-over-tolerance-at-one-zoom.md` (its next step is a follow-up of T454b).
- Also open: `docs/findings/2026-11-08-airport-gate-walking-routing.md`, and the `open` rows of `docs/findings/README.md`. The cold-start updater finding (2026-12-02) is fixed by T440 and waits to be marked resolved.
