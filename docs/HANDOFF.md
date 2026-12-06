# Handoff

Coordinator state. Subagents follow their brief, not this file. Format from the Hatchery base.
Updated: 2026-12-06, at commit 84678423, by the main session in the second PC's clone `dystopo 2` [no-check: a sibling folder]
Resume: this file, `docs/reference/machines.md` (The second PC), the `wave` skill, the board `docs/TASKS.md` (wave 55, "The second half, re-planned 2026-12-05" and its Round 2 paragraph), the last closed wave's record `docs/tasks/wave-54.md`.

## Now

- **This clone's session coordinates wave 55** (the owner, 2026-12-05) on the owner's account; the 7-day meter read 72% (resets 2026-12-10), no 5-hour meter shown. The wave 56 session (the main checkout) may also push `main`: run `main-news.sh` before every merge.
- **Merged this session:** T444h, T459, T455, T443h, T463, T443i, T461, T454b, T462, T456, T454 (the a11y red ruled unrelated), T465 (the owner's long-drive report: the route was a hike; "Plan as a drive"), T466 (whole cells), T460 (e5b08ecb; the whole-cell outer ring left unscanned, a T458 follow-up), T464 (4de6a9bf; its follow-ups on T443d and T443f); each logged and cleaned up. ADR 0079 amended after T456 (the owner: the deepest zoom wins, every download rounds out to whole cells); T457's entry rewritten to match; T466's follow-ups on T443b and T444c.
- **In flight:** T443b (emulator lane, the ledger on the phone): an Opus implementer in `dystopo-wt/T443b` on AVD `dystopo35-T443b`, console 5630, its server on 8730; report due at `out/wave55/T443b-report.txt` [no-check: gitignored]. The second slot is empty: round 2's pure tasks are all merged.
- **The v0.1.54 debug APK** (for T444c's downgrade): `out/v0.1.54-debug/` in the `dystopo` clone [no-check: gitignored], sha256 63b310f2...; a debug build reports versionName 0.1.0-dev, versionCode 1.
- **Machine:** worktrees are registered to the sibling clone `dystopo`; a verify worktree belongs to the clone that ran `verify-task.ps1` (remove it with `-Main`). Width: two Gradle agents, one always without an emulator. Memory is tight. The live viewer on 8765 is not running. `origin/task/T402` and `T412` are older held branches, untouched this session.

## Next

1. On T443b's report: a Sonnet verifier with its emulator (it runs Done when's (c), the reboot with airplane mode on), then the merge sequence (replace a report's home paths before it becomes the message: the push scan refuses them), the log, a Haiku cleanup chore against the `dystopo` clone (the AVDs too).
2. Emulator lane after T443b: T443j, T443e, T444c, then round 2's series to the cut line after T445. The second slot: a release (T460, T464, T465, T466 on `main`) after a closing sweep, or a phone task's pure part.
3. The wave's allowance: the meter rose 59 to 72 this session; read it before each launch against the hold of 97 and the round 2 figure in the board's Round 2 paragraph.
4. Before the next closing sweep on this PC: a verify worktree's `upgrade` and `update` fail on the release APK's signing key (T454b's status line); the a11y moved offender (recording:2.0) re-baselined (T454's status line).
5. Triage (the scan): the ADR predictions due since 2026-12-01 (ADR 0043, ADR 0048 twice, ADR 0052) and the two review points of the context trim (6338df01).
6. Later: a finding for `TileCacheTest > awaitReadyDoesNotTimeOutWhileTheWalkIsHeld`; on the first PC the chores in `git show d0d3487a:docs/HANDOFF.md` (Next 6) and wave 54's costs; the stray worktree `dystopo-wt/T442`.

## Waiting on user

- **v0.1.54-alpha on your phone:** Main roads only in the picker, and search in a place you browsed but never downloaded. Tell me what you see.
- **This PC's machine label** (T454 merged): the user variable `DYSTOPO_MACHINE=second`, or a chore writes the gitignored `machine.local.json` in the main checkout; without it this PC reads the first PC's startup budget. Say which.
- **This PC's startup budget** (a chore) needs the PC otherwise idle for about an hour, before the second skipped closing sweep: say when. Still open: the tile-host letter, the flight's diagnostic report, v0.1.48 to v0.1.53 on the phone, wireless adb.

## Open findings

- `docs/findings/2026-12-05-closing-sweep-on-the-second-pc.md` (T454 merged; resolve once this PC is labelled and budgeted) and `docs/findings/2026-12-05-sky-agree-flying-spread-over-tolerance-at-one-zoom.md` (a follow-up of T454b).
- Also open: `docs/findings/2026-11-08-airport-gate-walking-routing.md`, and the `open` rows of `docs/findings/README.md`. The cold-start updater finding (2026-12-02) is fixed by T440 and waits to be marked resolved.
