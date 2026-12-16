# Waves

Updated: 2026-12-16, at commit ad45d1d8, by D58 in the second checkout (`~/Documents/src/dystopo 2`)
Summary: active; the waves of the board, `docs/TASKS.md`; wave 58 launched 2026-12-14 (T491-T519), coordinated by D58
Resume: `docs/reference/machines.md` (the second PC, label `dorje-pc`, 48 GB; its JDK is `C:\Program Files\Java\jdk-21`, never the first PC's path), the `wave`, `brief`, `sweep` and `release` skills, the board `docs/TASKS.md` (the wave paragraph holds order, lanes and files in series), the last closed wave's record `docs/tasks/wave-57.md`.

## Now

- **Wave 58 merged:** T491, T512, T496, T493, T494, T495, T513, T492, T497, T498, T500, T511, T503, T499, T505 (caefe7ef; judge MERGE WITH NOTES: the combined features order with T499's `horizon-down` first runs on a device in the post-wave sweep; a red `open-with` or `horizon-down` there looks at that first). T505's cleanup chore launched (Haiku; branch, both worktrees from the first clone's `worktree-remove.ps1`, AVD `dystopo35-T505`). `dystopo-wt/T503-verify` may stay held.
- **Fix round:** **T510** (lane B; judge FIX on 2ac5d490, 2026-12-16 00:25: `view-marker`'s stale check red in a whole sweep, the lagged fix never held; the whole-sweep verify widened to 20 parts since the branch touches `tools/android-ui.py`; startup red with the PC shared, sky-agree the known spread though `knownRed` read empty, worth a look). Implementer resumed: code now, its emulator (console 5676, host 8720, `-BasePort` 8840) only on the coordinator's "go" after the Hatchery suites. Files in `out/w58/scratch/T510-v/judge/`. Follow-ups in the report: `POST /horizon?viewFrom=` 404s for online-sourced peaks, an a11y screen for the view card. Lane B's T501 waits for T510's merge.
- **Verifying:** **T508** (lane A, head 892191f8; report `out/w58/scratch/T508/report.txt`). Run 1 (`verify-1`, `-AllowBehind -Mapped -SweepParts features-routes`): check 8360/0, features-routes ok with no dip, startup red but not judged (PC busy; tracking stage and the `PlaceSearch.kt:324` read, both T509's); the scenario was skipped (a red sweep stops later steps, and a `-Mapped` sweep stops its own emulator, so `-Mapped` with `-Scenario` never runs the scenario: a tool follow-up). Sonnet judge: MERGE WITH NOTES (frames in `out/w58/scratch/T508-v/judge/`; the verify worktree was held, removal refused, for the cleanup chore). Scenario-only Haiku runner launched 01:40 (`-Only fetch,worktree,base,boot,scenario,stop,guard,judge-input`, console 5670, host 8716, out `verify-2`); its judge-input goes to a small judge, then the merge. At its merge, strike `route-build-count-dip` in `tools/sweep-known.json` (the implementer left it).
- **RAM with the Hatchery session** (the owner, 2026-12-15: cooperate on this PC's memory): each heavy launch is announced to Hatchery first; its hook suites ended at 01:20 ("done"; its workshop update after that runs no suite); T510's implementer got "go" at 01:15 (console 5676, host 8720, -BasePort 8840) and T508's verify (-AllowBehind rerun, last part features-routes) runs beside it; under 6 GB free, emulator steps pause. Then T516 (lane A) after T508 merges, T501 (lane B) after T510 merges.
- **Worktrees from the first clone:** its `worktree-remove.ps1` refuses a worktree of another repository, so a cleanup or judge brief runs `~\Documents\src\dystopo\tools\worktree-remove.ps1`, not this checkout's.
- **Lanes after them:** A: T516, T518, T519. B: T501 with the rainier SAC chore, T502, T517, T504, T506, T507; T509 near the end, PC alone; T514, T515 after their predecessors. A verify that starts before another merge lands goes stale: check `git merge-tree` against main before the merge sequence.
- **Timing and meter:** the owner, 2026-12-15: "No need to worry about finish timing on this wave" and "Don't worry about the usage meter. If it runs out we'll just delay." The Thursday 15:00 ETA said on 12-14 no longer binds. The 7-day meter read 84 at 10:40 (hold 97, reset 2026-12-17 21:00 Denver), running about 2x the figures. Account: the owner's.
- **Machine rules learnt this wave:** `android-emu.ps1` takes even consoles 5554-5682 only; a `-Mapped` verify on console E uses E+2 as bothunits' second phone, so keep it free; a sweep's `-BasePort` B puts network-server on B+5, so B is never 8760; a verify runner may hand back before its run exits: its brief says to wait. Scratch per task `out/w58/scratch/<task>[-v]/` in the second checkout; worktrees `~/Documents/src/dystopo-wt/Tnn`, AVDs under `~/Android/avd`.

## Next

1. On each runner's report: launch the judge; on MERGE, the merge sequence (`wave` skill), the log entry, the cleanup chore; then the lane's next task (`brief` skill, `implementer.md`, Opus).
2. T509 keeps the one catch `PlaceSearch.kt:324`. ETA (said to the owner 2026-12-15, not binding): the wave ends about Fri 12-18 to Sat 12-19; lane B's serial tasks set it.
3. **The update from the base**: nine base commits `389844ab..7ffada30` (read 2026-12-13); `update-from-hatchery` on `task/hatchery-<sha7>`, then its own offer.
4. **Triage (the scan)**: an ADR prediction dated 2026-12-01 still has no Outcome; ADR 0064's last prediction is due an outcome and a pointer to 0083. The brainstorm ideas of 9ec13bcf (four, untriaged).
5. Later: the board's `## Later` (wave 57's lifted follow-ups, read beyond two strikes); the SyntaxWarning at `tools/android-ui.py` about line 7552; the stash entry `adr0083` (the owner's to drop); the first PC's chores in the handoff at d0d3487a (Next 6); the stale remote branches `origin/task/T402` and `origin/task/T412`.

## For the owner

- **Strings to adjust:** T470's, T471's, T443d's, T473's, T477's, T478's, T479's and T480's (log entries and merge commits, 2026-12-08 to 2026-12-13); T499's (its log entry and merge commit, 2026-12-15).
- **Idea Questions:** `node .claude/hooks/queue-list.js ideas`, rows marked `question`. The slow-releases idea has your `New:` line on how much the release tests (triage reads it).

## Open findings

- `docs/findings/2026-12-14-sweep-timeout-kills-the-reboots-adb-not-the-part.md` (a follow-up task for the board's Later; until then stop a timed-out part's orphan by PID).
- `docs/findings/2026-12-13-route-build-notification-count-dip.md` (known-red until T508), `docs/findings/2026-12-13-startup-composition-disk-read-intermittent.md` (T509).
- The rest: `node .claude/hooks/queue-list.js findings --status open`.
