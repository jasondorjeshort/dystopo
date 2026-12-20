# Waves

Updated: 2026-12-20, at commit 53eac51e, by D59 in the main checkout (`~/Documents/src/dystopo`)
Summary: active; the waves of the board, `docs/TASKS.md`; wave 59 running (12 tasks, 10 merged), coordinated by D59
Resume: `docs/reference/machines.md` (the second PC, label `dorje-pc`, 48 GB; its JDK is `C:\Program Files\Java\jdk-21`, never the first PC's path), the `wave`, `brief`, `sweep` and `release` skills, the board `docs/TASKS.md` (the wave paragraph holds order, lanes, files in series and the water lines), ADR 0087 for the water tasks, the last closed wave's record `docs/tasks/wave-58.md`.

## Now

- **Merged:** T524 (a096de98; the judge's FIX on a `routes` red with no way names was not reproduced in four solo runs, so MERGE WITH NOTES), T527 (9f270a3f, the crash fix, ships with the wave: the owner, 2026-12-19), T528 (e952a78a, MERGE WITH NOTES), T544 (a55ba455, merged by D60: proposal and ADR 0087), T529 (b4e7b10e, MERGE), T550 (d3b774cf, MERGE; the `wave` skill's load gate rule at 53eac51e). T525 (087db3b5, MERGE WITH NOTES: startup not judged, PC busy; sky-agree known). T545 (d4258f48, MERGE WITH NOTES; ADR 0087's two T545 predictions held, outcomes in the ADR). T526 (b2d1ceee, MERGE WITH NOTES: tour not judged, PC busy; busy classes only). T546 (c6758985, MERGE WITH NOTES; ADR 0087's T546 prediction missed at two of three, outcome in the ADR). Each logged and cleaned up (T546's chore running). The live server runs on 8765 from main (PID in `out/coordinator-pids.txt`), graphs at version 8.
- **Building, side by side** (to reach the release sooner; they meet only in end blocks of `tools/android-ui.py`): T548 (Opus, `dystopo-wt/T548`, console 5640, sweep `-BasePort 9500`) and T547 (Opus, `dystopo-wt/T547`, console 5630, `-BasePort 9600`). Reports in `out/w59/scratch/<Tnn>/report.txt`; agent ids in `out/w59/scratch/agent-ids.txt` (gitignored).
- **Launches pass the load gate** (`wave` skill, T550): `tools/pc-load.ps1 -Gate -CostGB <n>`, run by the launched agent or a chore. The owner to identify a service java of about 8 GB running since 2026-12-16.
- **Two verifications at once** need distinct `-SweepArgs "-BasePort ..."`: the default 8980 put both on serve-live 8982 (T528's first run).
- **Phone tests (T549, side session):** a merge whose change needs the owner's phone files a `docs/operator/` entry (wave skill, Merge step 6); T527's is filed; the release pushes the to-test line.
- **Water joined wave 59** (2cf56d4e; the owner through D60, 2026-12-19: "square-pegged into the current wave"): T545 to T548 follow ADR 0087 where the board text differs; one at a time beside the lanes, never a third Gradle lane.
- **Board format:** keep a blank line before every `### Tnn` heading: `merge-log.py` ends a task at the next blank line, and two Status lines landed one task late (fixed at 339be357).
- **RAM with the Hatchery session** (the owner, 2026-12-15): announce heavy launches to a running Hatchery session first; under 6 GB free, emulator steps pause. `emulator-5676` (AVD `dystopo35-us`) is the crash investigation's.
- **The meter:** 16% of the week (2026-12-19 evening); next reset Dec 24 21:00 Denver. Account: the owner's (status line).
- **Machine rules learnt in wave 58:** `android-emu.ps1` takes even consoles 5554-5682 only; a `-Mapped` verify on console E uses E+2, so keep it free; a sweep's `-BasePort` B puts network-server on B+5, so B is never 8760; `avdmanager delete avd` needs `ANDROID_AVD_HOME`; each clone's `worktree-remove.ps1` refuses the other clone's worktrees.

## Next

1. On T548's and T547's reports: verify (T548 a runner with its `-Scenario` and a judge; T547 `-SweepThrough features-sky` or its step, or the Haiku variant if its Done when reads wholly from Checks), merge each, cleanup. **Watch:** `carbon-river-z13` failed its settle check in three verify tours after T525 merged (T529's before it passed): load, or the phones' one-time graph rebuild (version 8) running under the tour; the closing sweep on a quiet PC decides.
2. Close: the post-wave sweep with the PC quiet, the release (v0.1.59-alpha), the move chore. **Then wave 60** (T530-T543; D60's message quoting the owner: "put it on the board so the 60 coordinator can fit it right in overnight"): paste `~/Documents/src/dystopo 2/out/w60/plan.md` from "## Wave 60" through C1 above "## Queued for later waves" after the move (before it trips the board's 300-line check); re-read the files wave 59 touched (`out/w60/owns-checks.md` in that checkout, section 4) [no-check: in the second checkout's gitignored out/]; launch; amend ADR 0085's prediction when T530 merges.
3. **Triage (the scan)**: an ADR prediction dated 2026-12-01 still has no Outcome; ADR 0064's last prediction is due an outcome and a pointer to 0083. The brainstorm ideas of 9ec13bcf (four, untriaged).
4. Later: `merge-log.py` should end a task's paragraph at the next heading too, and keep `## Unreleased` after a release cut (restored by hand at 7d3d7fa1); the `routes` part should record which graph each route used (T524's follow-up); the SyntaxWarning at `tools/android-ui.py` about line 7655; the stash entry `adr0083` (the owner's to drop); the first PC's chores in the handoff at d0d3487a (Next 6); the stale remote branches `origin/task/T402` and `origin/task/T412`; held verify worktrees `dystopo-wt/T526-verify` (2026-12-20), `dystopo-wt/T502-verify`, `T503-verify`, `T508-verify` (exit 4); the weather and winter waves the owner delayed on 2026-12-13.

## For the owner

- **After the release:** read the diagnostics file's `direct` section from your phone after panning far from a pack (T527's follow-up; a phone heap dump if it still runs out of memory).
- **Strings to adjust:** waves 57 and 58's tasks with new strings (their log entries and merge commits, 2026-12-08 on).
- **Idea Questions:** `node .claude/hooks/queue-list.js ideas`, rows marked `question`. The slow-releases idea has your `New:` line on how much the release tests (triage reads it).

## Open findings

- `docs/findings/2026-12-19-panning-far-from-a-pack-starts-hundreds-of-threads.md` (the heap half open; the phone's reading after the release).
- `docs/findings/2026-12-14-sweep-timeout-kills-the-reboots-adb-not-the-part.md` (a follow-up task for the board's Later; until then stop a timed-out part's orphan by PID).
- The rest: `node .claude/hooks/queue-list.js findings --status open`.
