# Handoff

Coordinator state. Subagents follow their brief, not this file. Format from the Hatchery base.
Updated: 2026-12-06, at commit 3d8f5bdd, by the main session in the second PC's clone `dystopo 2` [no-check: a sibling folder]
Resume: this file, `docs/reference/machines.md` (The second PC), the `wave` skill, the board `docs/TASKS.md` (wave 55, "The second half, re-planned 2026-12-05" and its Round 2 paragraph), the last closed wave's record `docs/tasks/wave-54.md`.

## Now

- **This clone's session coordinates wave 55** (the owner, 2026-12-05) on the owner's account; the 7-day meter read 59%, no 5-hour meter shown. The wave 56 session (the main checkout) may also push `main`: run `main-news.sh` before every merge.
- **Merged this session:** T444h, T459, T455, T443h, T463, T443i, T461, T454b, T462, T456 (b42ed25f), T454 (a9fe45d4; the a11y red ruled unrelated), T465 (e41646d6), T466 (6546d024); each logged. ADR 0074 amended (T464 builds it). ADR 0079 amended after T456 (c4e95f28, the owner): the deepest zoom wins and every download rounds out to whole cells; T457's entry rewritten to match; T466's follow-ups on T443b and T444c.
- **In flight** (reports arrive as agent messages; when one arrives as "not delivered", read the agent's transcript under the project's `subagents/` folders; reports and briefs in `out/wave55/` [no-check: gitignored]):
  - T464 (emulator lane, the cap's count across a resume): an Opus implementer, worktree `dystopo-wt/T464`, AVD `dystopo35-T464` console 5610, report to `out/wave55/T464-report.txt` [no-check: gitignored].
  - T460 (pure lane, the search shard planner): an Opus implementer, worktree `dystopo-wt/T460`, report to `out/wave55/T460-report.txt` [no-check: gitignored]. A Haiku chore cleans up T465, T466, the AVD `dystopo35-T465-b` and this clone's `dystopo-wt/T454-verify`.
- **Machine:** worktrees are registered to the sibling clone `dystopo`; a verify worktree belongs to the clone that ran `verify-task.ps1` (remove it with `-Main`). Width: two Gradle agents, one always without an emulator. Memory is tight (T454b's verifier sweep was guard-stopped at the 4 GB free-RAM floor). The live viewer on 8765 is not running.
- **Wave 56** (the other session, the owner's choice): a fixup wave (the peak-mark tie, the summit viewshed, the readout blinks, the routing OOM). No map-data changes.

## Next

1. On each verifier's MERGE, the merge sequence (a report's home paths are replaced before it becomes the message: the push scan refuses them), then a Haiku cleanup chore against the `dystopo` clone.
2. Emulator lane after T464: T443b, T443j, T443e, T444c, then round 2's series to the cut line after T445. Pure lane after T460: the v0.1.54 debug APK chore (or a release, the fixes T465 and T466 being on `main`).
3. Before the next closing sweep on this PC: a verify worktree's `upgrade` and `update` fail on the release APK's signing key (INSTALL_FAILED_UPDATE_INCOMPATIBLE; T454b's status line).
4. Triage (the scan): the ADR predictions due since 2026-12-01 (ADR 0043, ADR 0048 twice, ADR 0052) and the two review points of the context trim (6338df01).
5. Later: a finding for `TileCacheTest > awaitReadyDoesNotTimeOutWhileTheWalkIsHeld`; on the first PC the chores in `git show d0d3487a:docs/HANDOFF.md` (Next 6) and wave 54's costs.

## Waiting on user

- **v0.1.54-alpha on your phone:** Main roads only in the picker, and search in a place you browsed but never downloaded. Tell me what you see. (The long drive: T465; the route was planned as a hike.)
- **This PC's machine label** (T454 merged): the user variable `DYSTOPO_MACHINE=second`, or a chore writes the gitignored `machine.local.json` in the main checkout; without it this PC reads the first PC's startup budget. Say which.
- **This PC's startup budget** (a chore after T454) needs the PC otherwise idle for about an hour, before the second skipped closing sweep: say when. Still open: the tile-host letter, the flight's diagnostic report, v0.1.48 to v0.1.53 on the phone, wireless adb.

## Open findings

- `docs/findings/2026-12-05-closing-sweep-on-the-second-pc.md` (T454 merged: its Result line is on `main`; resolve once this PC is labelled and budgeted) and `docs/findings/2026-12-05-sky-agree-flying-spread-over-tolerance-at-one-zoom.md` (its next step is a follow-up of T454b).
- Also open: `docs/findings/2026-11-08-airport-gate-walking-routing.md`, and the `open` rows of `docs/findings/README.md`. The cold-start updater finding (2026-12-02) is fixed by T440 and waits to be marked resolved.
