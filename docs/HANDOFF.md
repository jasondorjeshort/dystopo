# Handoff

Coordinator state. Subagents follow their brief, not this file. Format from the Hatchery base.
Updated: 2026-12-06, at commit 951484cb, by the main session in the second PC's clone `dystopo 2`, before a /clear, the closing sweep running [no-check: a sibling folder]
Resume: this file, `docs/reference/machines.md` (The second PC), the `wave` skill (A hold on main), the `sweep` and `release` skills, the board `docs/TASKS.md` (wave 55, "The second half, re-planned 2026-12-05" and its Round 2 paragraph), the last closed wave's record `docs/tasks/wave-54.md`.

## Now

- **This clone's session coordinates wave 55** on the owner's account; the 7-day meter read 87% (hold 97, resets 2026-12-10), no 5-hour meter shown. The wave 56 session (the main checkout on the first PC) may also push `main`: run `main-news.sh` before every merge.
- **A mid-wave release tonight** (the owner, 2026-12-06: "Mid-wave, tonight"). **The closing sweep runs** (a Sonnet agent, started about 16:35 in the `dystopo` clone on main 951484cb, folder `out/sweep-20261206-w55` there [no-check: gitignored], `-EmuLimitGB 14 -Prev out/sweep-20261204-w54 -First cells-resume,part-cap`); at 18:20 its `steps.tsv` read 0 for check through bothunits and `startup` skip (this PC's label `dorje-pc` in `machine.local.json`, skip 1 of 2, as planned). Its report goes to `out/wave55/w55-sweep.txt` [no-check: gitignored] here and arrives as a message after the /clear. **A hold on `main` stands** (`hold/main` 90f0bf78, set by this session; it refuses this session's pushes too: clear, push, set again).
- **Merged this session:** T444h, T459, T455, T443h, T463, T443i, T461, T454b, T462, T456, T454, T465, T466, T460, T464, T443b (b73d062d), T443j (ec09166a; startup unread on a 400k store, for the first PC's sweep); each logged and cleaned up. Live task branches: only the older held `T402` and `T412`.
- A /clear does not end running agents: before judging one lost, find its newest transcript (`agent-<id>.jsonl`) in every session folder of the project; never launch a second agent onto its emulator. The v0.1.54 debug APK for T444c: `out/v0.1.54-debug/` in the `dystopo` clone [no-check: gitignored], versionName 0.1.0-dev, versionCode 1.

## Next

1. On the sweep's report: green, keep the hold and run the `release` skill from the `dystopo` clone (`-Prev` this sweep; the notes name T465's long-drive fix, whole cells, the ledger and its first build, the cap's count across a resume); red, a counted rerun by `sweep-parts.py --rerun-of`, or a fix. Clear the hold when the release is published or abandoned, then write `tools/startup-judged.json` `lastClose` 55 (startup skipped, `judged` unchanged).
2. Emulator lane after the release: T443e (its Opus brief drafted in the session scratchpad `coord/T443e-implementer-brief.md`, filled with ec09166a; if lost, rebuild it from the `brief` skill), T444c, then round 2's series to the cut line after T445. Width: two Gradle agents, one always without an emulator; pass `-Out` to every `verify-task.ps1` run; worktrees registered to the `dystopo` clone.
3. The allowance: 87 of 97 leaves about eight tasks before the reset (1.0 a task); cut T458 first. The rest wait for 2026-12-10.
4. Known on this PC, not yet fixed: a verify worktree's `upgrade` and `update` fail on the release APK's signing key (T454b's status line); `features` on a kept AVD fails four steps when a second pack covers Paradise (`_paradise_pack` in `tools/android-ui.py` switches off only "rainier"); add to the closing-sweep finding.
5. Triage (the scan): ADR predictions due since 2026-12-01 (ADR 0043, ADR 0048 twice, ADR 0052) and the two review points of the context trim (6338df01).
6. Later: a finding for `TileCacheTest > awaitReadyDoesNotTimeOutWhileTheWalkIsHeld`; on the first PC the chores in `git show d0d3487a:docs/HANDOFF.md` (Next 6) and wave 54's costs; the stray worktree `dystopo-wt/T442`; a Gradle daemon started 12:00 not this session's.

## Waiting on user

- **v0.1.54-alpha on your phone:** Main roads only in the picker, and search in a place you browsed but never downloaded. Tell me what you see.
- **This PC's startup budget** (a chore, `dorje-pc`) needs the PC otherwise idle for about an hour before wave 57's close: say when. The other PC needs no label (it reads the default budget); if it ever gets one, a label without a person's name. Still open: the tile-host letter, the flight's diagnostic report, v0.1.48 to v0.1.53 on the phone, wireless adb.

## Open findings

- `docs/findings/2026-12-05-closing-sweep-on-the-second-pc.md` (resolve once this PC is budgeted) and `docs/findings/2026-12-05-sky-agree-flying-spread-over-tolerance-at-one-zoom.md` (a follow-up of T454b).
- Also open: `docs/findings/2026-11-08-airport-gate-walking-routing.md`, and the `open` rows of `docs/findings/README.md`. The cold-start updater finding (2026-12-02) is fixed by T440 and waits to be marked resolved.
