# Handoff

Coordinator state. Subagents follow their brief, not this file. Format from the Hatchery base.
Updated: 2026-12-05, at commit 8ae5e920, by the main session in the second PC's clone `dystopo 2`, before a /clear [no-check: a sibling folder]
Resume: this file, `docs/reference/machines.md` (The second PC), the `wave` skill, the board `docs/TASKS.md` (wave 55, "The second half, re-planned 2026-12-05" and its Round 2 paragraph), the last closed wave's record `docs/tasks/wave-54.md`.

## Now

- **This clone's session coordinates wave 55** (the owner, 2026-12-05) on the owner's account; the 7-day meter read 51% at the last /clear, no 5-hour meter shown. The wave 56 session (the main checkout) may also push `main`: run `main-news.sh` before every merge.
- **Merged this session:** T444h, T459, T455, T443h, T463, T443i, T461 (51d1e4e1), T454b (86f55f6b), T462 (47f1d609); each logged and cleaned up. ADR 0074 amended (6fa30fef, after a survey and a critic): the cap's byte count kept across a resume, a download stopped at the cap continues on its tap; T464 builds it.
- **In flight across the /clear** (their reports arrive in the new session as agent messages; when one arrives as "not delivered", read the agent's transcript under the project's `subagents/` folders; reports and briefs in `out/wave55/` [no-check: gitignored]):
  - T454 (emulator lane, the sweep harness): pushed, `origin/task/T454` at 3359428f; report `out/wave55/T454-report.txt` [no-check: gitignored]. A Sonnet verifier runs `-SweepThrough two-maps -SweepArgs "-EmuLimitGB 14"` with `DYSTOPO_MACHINE=second` in its own environment, on the AVD `dystopo35-T454` (one to two hours).
  - T465 (the owner's v0.1.54 report: a long drive from inside a large area fails after about 20 s with the end-disc line): an Opus implementer in phase 1 (reading only, no Gradle or emulator); resume it by its id with "lane free" when T454's verifier reports, then T464.
  - T456 (pure lane, the partitioned graph): an Opus implementer, worktree `dystopo-wt/T456`, packs under `out/wave55/T456/` [no-check: gitignored], no commit yet. The format stop may end it with a report (then the owner chooses rule (ii) or the deepest zoom per partition). Then a Sonnet verifier.
- **Machine:** worktrees are registered to the sibling clone `dystopo`; a verify worktree belongs to the clone that ran `verify-task.ps1` (remove it with `-Main`). Width: two Gradle agents, one always without an emulator. Memory is tight (T454b's verifier sweep was guard-stopped at the 4 GB free-RAM floor). The live viewer on 8765 is not running.
- **Wave 56** (the other session, the owner's choice): a fixup wave (the peak-mark tie, the summit viewshed, the readout blinks, the routing OOM). No map-data changes.

## Next

1. On each verifier's MERGE, the merge sequence (header and log files written with Write; a Python edit beside a git word in one Bash call trips git-guard, so run them apart), then a Haiku cleanup chore against the `dystopo` clone (T454's adds its AVD once `adb devices` lists no emulator).
2. Emulator lane after T454: T465's phase 2 (first), T464 (a terms fix), T443b, T443j, T443e, T444c, then round 2's series to the cut line after T445. Pure lane after T456: T460, the v0.1.54 debug APK chore.
3. Before the next closing sweep on this PC: a verify worktree's `upgrade` and `update` fail on the release APK's signing key (INSTALL_FAILED_UPDATE_INCOMPATIBLE; T454b's status line).
4. Triage (the scan): the ADR predictions due since 2026-12-01 (ADR 0043, ADR 0048 twice, ADR 0052) and the two review points of the context trim (6338df01).
5. Later: a finding for `TileCacheTest > awaitReadyDoesNotTimeOutWhileTheWalkIsHeld`; on the first PC the chores in `git show d0d3487a:docs/HANDOFF.md` (Next 6) and wave 54's costs.

## Waiting on user

- **v0.1.54-alpha on your phone:** (the long drive failed: T465) Main roads only in the picker, and search in a place you browsed but never downloaded. Tell me what you see.
- **This PC's machine label** (after T454 merges): the user variable `DYSTOPO_MACHINE=second`, or a chore writes the gitignored `machine.local.json` in the main checkout; without it this PC reads the first PC's startup budget. Say which.
- **This PC's startup budget** (a chore after T454) needs the PC otherwise idle for about an hour, before the second skipped closing sweep: say when. Still open: the tile-host letter, the flight's diagnostic report, v0.1.48 to v0.1.53 on the phone, wireless adb.

## Open findings

- `docs/findings/2026-12-05-closing-sweep-on-the-second-pc.md` (T454 answers it) and `docs/findings/2026-12-05-sky-agree-flying-spread-over-tolerance-at-one-zoom.md` (its next step is a follow-up of T454b).
- Also open: `docs/findings/2026-11-08-airport-gate-walking-routing.md`, and the `open` rows of `docs/findings/README.md`. The cold-start updater finding (2026-12-02) is fixed by T440 and waits to be marked resolved.
