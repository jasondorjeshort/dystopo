# Waves

Updated: 2026-12-15, at commit 4735d3ac, by D58 in the second checkout (`~/Documents/src/dystopo 2`)
Summary: active; the waves of the board, `docs/TASKS.md`; wave 58 launched 2026-12-14 (T491-T519), coordinated by D58
Resume: `docs/reference/machines.md` (the second PC, label `dorje-pc`, 48 GB; its JDK is `C:\Program Files\Java\jdk-21`, never the first PC's path), the `wave`, `brief`, `sweep` and `release` skills, the board `docs/TASKS.md` (the wave paragraph holds order, lanes and files in series), the last closed wave's record `docs/tasks/wave-57.md`.

## Now

- **Wave 58 merged:** T491, T512, T496, T493, T494, T495, T513, T492, T497, T498, T500 (6a395bf6), T511 (df9ab96a). Their cleanup chore (branches, worktrees, AVDs; it also retries `dystopo-wt/T500-verify`) was launched before this session's /clear; `origin/task/T500` and `origin/task/T511` were still on the remote at 13:16: check, relaunch if it is gone.
- **In verification, both from the first clone** (it alone holds the release key that `install-map`, `upgrade` and `update` need): **T503** (lane A, settings search, head 53fe6c11; `-Mapped`, 18 parts; in `features-routes` at 13:16; out `out/w58/scratch/T503-v/verify-1`) and **T499** (lane B, look-down layers, head 3748471d, seen on the remote; `-Mapped -SweepParts features-sky`, started 12:20; out `out/w58/scratch/T499-v/verify-1`, its report `T499-v/report.txt`). Each: a Haiku runner waits for the exit, then a fresh Sonnet judge (`brief` skill, `verifier.md`), then the merge sequence.
- **Lanes after them:** A: T505, T508, T516, T518, T519. B: T510 (after T499 merges), T501 with the rainier SAC chore, T502, T517, T504, T506, T507; T509 near the end, PC alone; T514, T515 after their predecessors. T516-T519 added 2026-12-15 (the owner's alpha-report bugs; critic folded, ADR 0040 amended for T519).
- **Timing and meter:** the owner, 2026-12-15: "No need to worry about finish timing on this wave" and "Don't worry about the usage meter. If it runs out we'll just delay." The Thursday 15:00 ETA said on 12-14 no longer binds. The 7-day meter read 84 at 10:40 (hold 97, reset 2026-12-17 21:00 Denver), running about 2x the figures. Account: the owner's.
- **Machine rules learnt this wave:** `android-emu.ps1` takes even consoles 5554-5682 only; a `-Mapped` verify on console E uses E+2 as bothunits' second phone, so keep it free; a sweep's `-BasePort` B puts network-server on B+5, so B is never 8760; a verify runner may hand back before its run exits: its brief says to wait. Scratch per task `out/w58/scratch/<task>[-v]/` in the second checkout; worktrees `~/Documents/src/dystopo-wt/Tnn`, AVDs under `~/Android/avd`.

## Next

1. On each runner's report: launch the judge; on MERGE, the merge sequence (`wave` skill), the log entry, the cleanup chore; then the lane's next task (`brief` skill, `implementer.md`, Opus).
2. **Tool follow-ups for the board's Later:** `install()`'s package guard matches substrings; `sweep-parts.py` `judge_startup` crashes on an empty `startup.json`; T499's: `android-debug-routes.md` lacks `POST /horizon?sunAt=`, SunSection's "Now below the horizon." beside the drawn sun, peaks-tiles' read error after a between-step reboot. T509 keeps the one catch `PlaceSearch.kt:324`.
3. **The update from the base**: nine base commits `389844ab..7ffada30` (read 2026-12-13); `update-from-hatchery` on `task/hatchery-<sha7>`, then its own offer.
4. **Triage (the scan)**: an ADR prediction dated 2026-12-01 still has no Outcome; ADR 0064's last prediction is due an outcome and a pointer to 0083. The brainstorm ideas of 9ec13bcf (four, untriaged).
5. Later: the board's `## Later` (wave 57's lifted follow-ups, read beyond two strikes); the SyntaxWarning at `tools/android-ui.py` about line 7552; the stash entry `adr0083` (the owner's to drop); the first PC's chores in the handoff at d0d3487a (Next 6); the stale remote branches `origin/task/T402` and `origin/task/T412`.

## For the owner

- **Strings to adjust:** T470's, T471's, T443d's, T473's, T477's, T478's, T479's and T480's (log entries and merge commits, 2026-12-08 to 2026-12-13); T499's in its report (`out/w58/scratch/T499-v/report.txt`) until it merges.
- **Idea Questions:** `node .claude/hooks/queue-list.js ideas`, rows marked `question`. The slow-releases idea has your `New:` line on how much the release tests (triage reads it).

## Open findings

- `docs/findings/2026-12-14-sweep-timeout-kills-the-reboots-adb-not-the-part.md` (a follow-up task for the board's Later; until then stop a timed-out part's orphan by PID).
- `docs/findings/2026-12-13-route-build-notification-count-dip.md` (known-red until T508), `docs/findings/2026-12-13-startup-composition-disk-read-intermittent.md` (T509).
- The rest: `node .claude/hooks/queue-list.js findings --status open`.
