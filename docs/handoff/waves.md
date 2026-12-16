# Waves

Updated: 2026-12-16, at commit ad45d1d8, by D58 in the second checkout (`~/Documents/src/dystopo 2`)
Summary: active; the waves of the board, `docs/TASKS.md`; wave 58 launched 2026-12-14 (T491-T519), coordinated by D58
Resume: `docs/reference/machines.md` (the second PC, label `dorje-pc`, 48 GB; its JDK is `C:\Program Files\Java\jdk-21`, never the first PC's path), the `wave`, `brief`, `sweep` and `release` skills, the board `docs/TASKS.md` (the wave paragraph holds order, lanes and files in series), the last closed wave's record `docs/tasks/wave-57.md`.

## Now

- **Wave 58 merged:** T491, T512, T496, T493, T494, T495, T513, T492, T497, T498, T500, T511, T503, T499, T505 (caefe7ef; judge MERGE WITH NOTES: the combined features order with T499's `horizon-down` first runs on a device in the post-wave sweep; a red `open-with` or `horizon-down` there looks at that first). T505's cleanup chore launched (Haiku; branch, both worktrees from the first clone's `worktree-remove.ps1`, AVD `dystopo35-T505`). `dystopo-wt/T503-verify` may stay held.
- **Re-verifying:** **T510** (fix round done: head b1d82399, rebased on 231e2976; f1a72e12 the stale-check fix (the injected fix's lag kept inside the emulator's uptime, `vm_stale_lag`, the stale frame last), b1d82399 the ADR 0085 step 0 rename (ViewLocation, ViewLocationRule, ViewLocationTest, ViewLocationHolder, ViewLocationOverlay; ViewSource kept); both sky halves green incl. view-marker, check green 1314 s; report `out/w58/scratch/T510/report.txt` with a Fix round section). Haiku runner launched about 04:50: `-SweepParts features-sky,a11y -SweepArgs "-BasePort 9100"`, console 5670, host 8716, out `out/w58/scratch/T510-v/verify-2`; then a small Sonnet judge (the FIX at `out/w58/scratch/T510-v/judge/`, the delta, the new judge-input). Follow-ups: clamp `fixElapsedMs` for a negative injected stamp; `POST /horizon?viewFrom=` 404s for online-sourced peaks; an a11y screen for the view card. T501 waits for T510's merge.
- **Implementing:** **T516** (lane A; Opus implementer launched 2026-12-16 about 02:15; worktree `dystopo-wt\T516` of the first clone, console 5662 (5664 free), host 8712, `-BasePort` 8850, scratch `out/w58/scratch/T516/`, report `report.txt` there; it waits for 8 GB free before booting). T508 merged 4395222a, logged 4499ec6a, `route-build-count-dip` struck; its cleanup chore (branch, both worktrees, AVD) launched at the same time.
- **RAM with the Hatchery session** (the owner, 2026-12-15: cooperate on this PC's memory): each heavy launch is announced to Hatchery first; its hook suites ended at 01:20 ("done"; its workshop update after that runs no suite); T510's implementer got "go" at 01:15 (console 5676, host 8720, -BasePort 8840) and T508's verify (-AllowBehind rerun, last part features-routes) runs beside it; under 6 GB free, emulator steps pause. T501 (lane B) after T510 merges.
- **Worktrees from the first clone:** its `worktree-remove.ps1` refuses a worktree of another repository, so a cleanup or judge brief runs `~\Documents\src\dystopo\tools\worktree-remove.ps1`, not this checkout's.
- **Lanes after them:** A: T516, T518, T519. B: T501 with the rainier SAC chore, T502, T517, T504, T506, T507; T509 near the end, PC alone; T514, T515 after their predecessors. A verify that starts before another merge lands goes stale: check `git merge-tree` against main before the merge sequence.
- **Base update staged** (Hatchery, 2026-12-16 about 02:50, on the owner's approval): worktree `.claude/worktrees/hatchery-update` of this checkout, branch `hatchery-update` at 58500235 with 29 files staged (base line to ec46b51), message `.git/worktrees/hatchery-update/hatchery-update-message.txt` (11 Left-for-this-project lines; the first blocks the merge: `./gradlew check`'s 1800 s ceiling on the hook harness, which roughly doubled). Take it after T510 merges: one Opus agent (the `update-from-hatchery` skill, state `staged`) reviews the three hand-merged files (test-hooks.js, triage/SKILL.md, brief/SKILL.md), commits, runs `node .claude/hooks/test-hooks.js` and a measured check, works the Left lines; the guard level (git.refusals) is a question for the owner. Also left: the held `dystopo-wt\T508-verify` worktree (exit 4, an unnamed holder), retried later; carry back to Hatchery `verifier.md`'s PowerShell-tool line (5bd780d8) if the base's brief has the same runner step.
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
