# Wave 59

Updated: 2026-12-20, at commit 0a0b31f3, by D59 in the main checkout (`~/Documents/src/dystopo`)
Summary: active; the waves of the board, `docs/TASKS.md`; wave 59 closing (13 tasks, all merged), coordinated by D59
Resume: `docs/reference/machines.md` (the second PC, label `dorje-pc`, 48 GB; its JDK is `C:\Program Files\Java\jdk-21`, never the first PC's path), the `wave`, `brief`, `sweep` and `release` skills, the board `docs/TASKS.md` (the wave paragraph holds order, lanes, files in series and the water lines), ADR 0087 for the water tasks, the last closed wave's record `docs/tasks/wave-58.md`.

## Now

- **Merged (all 13, each logged and cleaned up; SHAs and verdicts in the log and `CHANGELOG.md`):** T524, T525, T526, T527 (the crash fix), T528, T529, T544 (ADR 0087), T545 to T548 (water), T550 (the load gate), T551. Judge notes worth keeping: T524's FIX on a `routes` red was not reproduced in four solo runs; ADR 0087's predictions: T545's held, T546's missed at two of three. The live server runs on 8765 from main (PID in `out/coordinator-pids.txt`), graphs at version 8.
- **Closing sweep red** (`out/sweep-20261220-w59` at 4e644bb9): `a11y` (one new contrast finding, the Navigation card's water line on `navigation-offroute:1.0`), `features-sky` (2711 s against its 2700 s ceiling after six emulator restarts at the 6 GB line), `update` (`real-api`, read as network). The hold is cleared. **T552** (the line's colour) is building (Opus). Agent ids in `out/w59/scratch/agent-ids.txt` (gitignored).
- **Launches pass the load gate** (`wave` skill, T550): `tools/pc-load.ps1 -Gate -CostGB <n>`, run by the launched agent or a chore. The java in session 0 (6 to 8 GB) is the owner's other app's production server (its scheduled task), not a lane.
- **Two verifications at once** need distinct `-SweepArgs "-BasePort ..."`: the default 8980 put both on serve-live 8982 (T528's first run).
- **Phone tests (T549, side session):** a merge whose change needs the owner's phone files a `docs/operator/` entry (wave skill, Merge step 6); T527's is filed; the release pushes the to-test line.
- **Water joined wave 59** (2cf56d4e; the owner through D60, 2026-12-19: "square-pegged into the current wave"): T545 to T548 follow ADR 0087 where the board text differs; one at a time beside the lanes, never a third Gradle lane.
- **Board format:** keep a blank line before every `### Tnn` heading: `merge-log.py` ends a task at the next blank line, and two Status lines landed one task late (fixed at 339be357).
- **RAM with the Hatchery session** (the owner, 2026-12-15): announce heavy launches to a running Hatchery session first; under 6 GB free, emulator steps pause. `emulator-5676` (AVD `dystopo35-us`) is the crash investigation's.
- **The meter:** 16% of the week (2026-12-19 evening); next reset Dec 24 21:00 Denver. Account: the owner's (status line).
- **Machine rules learnt in wave 58:** `android-emu.ps1` takes even consoles 5554-5682 only; a `-Mapped` verify on console E uses E+2, so keep it free; a sweep's `-BasePort` B puts network-server on B+5, so B is never 8760; `avdmanager delete avd` needs `ANDROID_AVD_HOME`; each clone's `worktree-remove.ps1` refuses the other clone's worktrees.

## Next

1. T552: a Haiku runner (`-Mapped -SweepParts a11y`) and a Sonnet judge, the merge. Then message D60, set the hold, and run the counted rerun: `sweep-parts.py --range f231eda7..<main> --red a11y,features-sky,update --rerun-of out/sweep-20261220-w59` (`wave` skill, Close step 3); write `tools/startup-judged.json` (`startup` passed in the red sweep).
2. On green: the release v0.1.59-alpha (`release` skill; README status line at its step 8; T527's to-test entry), clear the hold; then the move chore, the cost lines, the brainstorm offer, the Hatchery check. **Then wave 60** (T530-T543): paste the plan from the second checkout's `out/w60/plan.md` after the move; re-read the files wave 59 touched [no-check: in the second checkout's gitignored out/].
3. **Triage (the scan)**: an ADR prediction dated 2026-12-01 still has no Outcome; ADR 0064's last prediction is due an outcome and a pointer to 0083. The brainstorm ideas of 9ec13bcf (four, untriaged).
4. Later: `merge-log.py` should end a task's paragraph at the next heading too, and keep `## Unreleased` after a release cut (restored by hand at 7d3d7fa1); the `routes` part should record which graph each route used (T524's follow-up); the SyntaxWarning at `tools/android-ui.py` about line 7655; the first PC's chores in the handoff at d0d3487a (Next 6); the stale remote branches `origin/task/T402` and `origin/task/T412`; held verify worktrees `dystopo-wt/T526-verify` (2026-12-20), `dystopo-wt/T502-verify`, `T503-verify`, `T508-verify` (exit 4); the weather and winter waves the owner delayed on 2026-12-13.

## For the owner

- **After the release:** read the diagnostics file's `direct` section from your phone after panning far from a pack (T527's follow-up; a phone heap dump if it still runs out of memory).
- **Strings to adjust:** waves 57 and 58's tasks with new strings (their log entries and merge commits, 2026-12-08 on).
- **Idea Questions:** `node .claude/hooks/queue-list.js ideas`, rows marked `question`. The slow-releases idea has your `New:` line on how much the release tests (triage reads it).

## Open findings

- `docs/findings/2026-12-19-panning-far-from-a-pack-starts-hundreds-of-threads.md` (the heap half open; the phone's reading after the release).
- `docs/findings/2026-12-14-sweep-timeout-kills-the-reboots-adb-not-the-part.md` (a follow-up task for the board's Later; until then stop a timed-out part's orphan by PID).
- The rest: `node .claude/hooks/queue-list.js findings --status open`.
