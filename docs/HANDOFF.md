# Handoff

Coordinator state. Subagents follow their brief, not this file. Format from the Hatchery base.
Updated: 2026-12-06, at commit ffe5d583, by the main session in the second PC's clone `dystopo 2`, T443j in verification, a mid-wave release decided [no-check: a sibling folder]
Resume: this file, `docs/reference/machines.md` (The second PC), the `wave` skill, the board `docs/TASKS.md` (wave 55, "The second half, re-planned 2026-12-05" and its Round 2 paragraph), the last closed wave's record `docs/tasks/wave-54.md`.

## Now

- **This clone's session coordinates wave 55** (the owner, 2026-12-05) on the owner's account; the 7-day meter read 77% (resets 2026-12-10), no 5-hour meter shown. The wave 56 session (the main checkout) may also push `main`: run `main-news.sh` before every merge.
- **Merged this session:** T444h, T459, T455, T443h, T463, T443i, T461, T454b, T462, T456, T454, T465, T466, T460 (e5b08ecb; the whole-cell outer ring left unscanned, a T458 follow-up), T464 (4de6a9bf; follow-ups on T443d and T443f), T443b (b73d062d; whole cells grew the area 41% while the plan and budget count manifest tiles, for T443d, T444c, T444g; startup RED on the verifier's busy PC, re-read at the next sweep); each logged and cleaned up. ADR 0079 amended after T456 (the deepest zoom wins, whole cells).
- **In flight:** T443j (emulator lane, the ledger's first build on a large store): the implementer reported (`origin/task/T443j` 5b6fd0b9, report `out/wave55/T443j-report.txt` [no-check: gitignored]); its Sonnet verifier runs (launched 14:25, agent a4bbb69980e5f4dda, AVD `dystopo35-T443j` on console 5632, brief in the session scratchpad `coord/`). T443e's implementer brief is drafted there too (fill in T443j's merge SHA). A /clear does not end running agents: before judging one lost, find its newest transcript (`agent-<id>.jsonl`) in every session folder of the project, and never launch a second agent onto its emulator (a duplicate verifier ran once that way).
- **The v0.1.54 debug APK** (for T444c's downgrade): `out/v0.1.54-debug/` in the `dystopo` clone [no-check: gitignored], sha256 63b310f2...; it reports versionName 0.1.0-dev, versionCode 1.
- **Machine:** label `dorje-pc` (the owner, 2026-12-06; `machine.local.json` in both clones, written by a chore), so `startup` skips with its reason until its budget exists. Worktrees are registered to the sibling clone `dystopo`; pass `-Out` to every `verify-task.ps1` run (the board's Later). Width: two Gradle agents, one always without an emulator; the second slot is empty (round 2's pure tasks all merged). The live viewer on 8765 is not running. `origin/task/T402` and `T412` are older held branches.

## Next

1. On T443j's report: a Sonnet verifier (`-Out` to its own folder, its own AVD port pair), then the merge sequence, the log and a Haiku cleanup chore against the `dystopo` clone.
2. **A mid-wave release tonight** (the owner, 2026-12-06, "Mid-wave, tonight"): after T443j merges and is cleaned up, set the hold on `main`, a Sonnet sweep agent runs the closing sweep in the `dystopo` clone (`-EmuLimitGB 14`, `-AvdHome ~/Android/avd`, `-Prev out/sweep-20261204-w54`, `-First` checked by `sweep-diff.py --check-first`), nothing else on an emulator meanwhile; green: the `release` skill. Then the emulator lane: T443e, T444c, round 2's series to the cut line after T445.
3. The wave's allowance: the meter rose 59 to 77 across this session; about fourteen phone tasks remain above the cut line, near the hold of 97 at 1.0 a task: read the meter before each launch, and cut at T458 and T460 first if it runs short.
4. Before the next closing sweep on this PC: a verify worktree's `upgrade` and `update` fail on the release APK's signing key (T454b's status line); the a11y moved offender (recording:2.0) re-baselined (T454's status line); `two-maps` guard-stops at 12 GB with two emulators (T464's status line). On a kept AVD, `features`' search-tiles, area-routes, search-cache and long-route fail when a second pack covers Paradise: `_paradise_pack` in `tools/android-ui.py` switches off only "rainier" (T443b's verifier; add it to the closing-sweep finding).
5. Triage (the scan): the ADR predictions due since 2026-12-01 (ADR 0043, ADR 0048 twice, ADR 0052) and the two review points of the context trim (6338df01).
6. Later: a finding for `TileCacheTest > awaitReadyDoesNotTimeOutWhileTheWalkIsHeld`; on the first PC the chores in `git show d0d3487a:docs/HANDOFF.md` (Next 6) and wave 54's costs; the stray worktree `dystopo-wt/T442`.

## Waiting on user

- **v0.1.54-alpha on your phone:** Main roads only in the picker, and search in a place you browsed but never downloaded. Tell me what you see.
- **This PC's startup budget** (a chore) needs the PC otherwise idle for about an hour, before the second skipped closing sweep: say when. Still open: the tile-host letter, the flight's diagnostic report, v0.1.48 to v0.1.53 on the phone, wireless adb.

## Open findings

- `docs/findings/2026-12-05-closing-sweep-on-the-second-pc.md` (resolve once this PC is labelled and budgeted) and `docs/findings/2026-12-05-sky-agree-flying-spread-over-tolerance-at-one-zoom.md` (a follow-up of T454b).
- Also open: `docs/findings/2026-11-08-airport-gate-walking-routing.md`, and the `open` rows of `docs/findings/README.md`. The cold-start updater finding (2026-12-02) is fixed by T440 and waits to be marked resolved.
