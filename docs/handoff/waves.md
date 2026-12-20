# Waves

Updated: 2026-12-19, T524 merged, T525 launched, T527 in verification, by D59 in the main checkout (`~/Documents/src/dystopo`)
Summary: active; the waves of the board, `docs/TASKS.md`; wave 59 launched 2026-12-19 (T524-T529), coordinated by D59
Resume: `docs/reference/machines.md` (the second PC, label `dorje-pc`, 48 GB; its JDK is `C:\Program Files\Java\jdk-21`, never the first PC's path), the `wave`, `brief`, `sweep` and `release` skills, the board `docs/TASKS.md` (the wave paragraph holds order, lanes and files in series), the last closed wave's record `docs/tasks/wave-58.md`.

## Now

- **Wave 59 on the board:** lane A T524 (border join), T525 (bike and foot weights), T526 (Busy roads); lane B T527 (the panning thread burst), T528 (sweep ceilings from the record, and the sky-agree entry to `until: 61`), T529 (Panorama names at the edge). Two Gradle/emulator lanes. The crash fix ships with the wave (the owner, 2026-12-19). Private case files for T524, T525 and T527 go in their briefs only (paths, never their content). **T524 merged** a096de98 (its log 7d3d7fa1): the judge's FIX on a `routes` red (no way names) was not reproduced in four solo runs, so MERGE WITH NOTES; **T525 launched** (Opus, console 5620, ports 8720/8730); **T527** in verification (its runner launched before a `/clear`). Agent ids for resumes: `out/w59/scratch/agent-ids.txt` in the main checkout.
- **Wave 58 closed** 2026-12-19: record `docs/tasks/wave-58.md`, v0.1.58-alpha published, `hold/main` lifted; the base update merged (133c1fb2, `docs/handoff/base-updates.md`). `git.refusals` is strict (6de54ac2): agents get per-verb refusals.
- **RAM with the Hatchery session** (the owner, 2026-12-15): announce heavy launches to a running Hatchery session first; under 6 GB free, emulator steps pause.
- `emulator-5676` (AVD `dystopo35-us`, owner `lowheap-us` in its lock file) is the crash investigation's; T527 boots its own AVD by serial.
- **The meter:** 12% of the week at planning (2026-12-19); next reset Dec 24 21:00 Denver.
- **Machine rules learnt in wave 58:** `android-emu.ps1` takes even consoles 5554-5682 only; a `-Mapped` verify on console E uses E+2, so keep it free; a sweep's `-BasePort` B puts network-server on B+5, so B is never 8760; `avdmanager delete avd` needs `ANDROID_AVD_HOME`; each clone's `worktree-remove.ps1` refuses the other clone's worktrees.

## Next

1. Per lane on each merge: T526 after T525; T529 after T528 (T527 merged 9f270a3f, T528 launched). After T525 merges, a chore rebuilds the live server's shipped graphs. **Water** (T544-T548, added to wave 59 on the owner's word through D60): T544 runs from D60, which messages when its ADR is on `main`; then T545 (after T529 and that ADR), T546 (single verifier), T548 (after T526), T547, one at a time beside the two lanes, never a third Gradle lane.
1a. **Wave 60 (T530-T543, the water tasks moved into 59), after wave 59's close** (D60's message, 2026-12-19, quoting the owner: "put it on the board so the 60 coordinator can fit it right in overnight"): right after wave 59's move chore, paste `~/Documents/src/dystopo 2/out/w60/plan.md` (round 3, critic-reviewed three times) from "## Wave 60" through C1 above "## Queued for later waves"; renumber only if wave 59 added tasks; re-read the files wave 59 touched (`out/w60/owns-checks.md` in that checkout, section 4) [no-check: in the second checkout's gitignored out/]; then launch it (T544 at once; lanes as the plan gives). Amend ADR 0085's prediction when T530 merges. Pasting before the move would trip the board's 300-line check.
2. On each runner's report: the judge; on MERGE, the merge sequence (`wave` skill), the log entry, the cleanup chore.
3. **Triage (the scan)**: an ADR prediction dated 2026-12-01 still has no Outcome; ADR 0064's last prediction is due an outcome and a pointer to 0083. The brainstorm ideas of 9ec13bcf (four, untriaged).
4. Later: the release cut renames `## Unreleased` in `CHANGELOG.md` and adds no new one, so the next `merge-log.py` fails (restored by hand at 7d3d7fa1; the `release` skill or `merge-log.py` should keep it); the SyntaxWarning at `tools/android-ui.py` about line 7655; the stash entry `adr0083` (the owner's to drop); the first PC's chores in the handoff at d0d3487a (Next 6); the stale remote branches `origin/task/T402` and `origin/task/T412`; held verify worktrees `dystopo-wt/T502-verify`, `T503-verify`, `T508-verify` (exit 4); the weather and winter waves the owner delayed on 2026-12-13.

## For the owner

- **Strings to adjust:** waves 57 and 58's tasks with new strings (their log entries and merge commits, 2026-12-08 on).
- **Idea Questions:** `node .claude/hooks/queue-list.js ideas`, rows marked `question`. The slow-releases idea has your `New:` line on how much the release tests (triage reads it).

## Open findings

- `docs/findings/2026-12-14-sweep-timeout-kills-the-reboots-adb-not-the-part.md` (a follow-up task for the board's Later; until then stop a timed-out part's orphan by PID).
- The rest: `node .claude/hooks/queue-list.js findings --status open`.
