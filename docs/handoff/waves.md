# Waves

Updated: 2026-12-17, after T504's report at meter 99, by D58 in the second checkout (`~/Documents/src/dystopo 2`)
Summary: active; the waves of the board, `docs/TASKS.md`; wave 58 launched 2026-12-14 (T491-T519), coordinated by D58
Resume: `docs/reference/machines.md` (the second PC, label `dorje-pc`, 48 GB; its JDK is `C:\Program Files\Java\jdk-21`, never the first PC's path), the `wave`, `brief`, `sweep` and `release` skills, the board `docs/TASKS.md` (the wave paragraph holds order, lanes and files in series), the last closed wave's record `docs/tasks/wave-57.md`.

## Now

- **Wave 58 merged:** T491, T512, T496, T493, T494, T495, T513, T492, T497, T498, T500, T511, T503, T499, T505, T508, T510, T516, T518, T502, T519, T517 (each log entry has its notes; T505's: a red `open-with` or `horizon-down` in the post-wave sweep looks at the combined features order first). `dystopo-wt/T503-verify` and `T508-verify` may stay held (exit 4).
- **Known reds for every judge:** `upgrade`/`update` `INSTALL_FAILED_UPDATE_INCOMPATIBLE` (no release keystore in a verify worktree, T516's follow-up); `sky-agree`. Seen once each, unrelated: `features-sky` `horizonflights`, `first-run` `download` (T518's verify), `search` "Mowich" (T502's verify-2; green in verify-3), `device-tour` run 1 `worldOverviewNotDrawn` (europe-z5, T519's verify). `T502-verify` is held too (exit 4). Rerun them in the closing sweep.
- **T504 reported** 2026-12-17 about 17:00 (branch head 577b3e1e on 5366da3a; its own `-Checks` run ok, check 8449 tests; report in this checkout's `out/w58/scratch/T504/report.txt`). The meter read **99** after it: no new agent, so its runner (`-Checks` plus check) and judge (Sonnet; the judge views the `route --loop` PNGs the runner regenerates) launch after the 21:00 reset. Check `git merge-tree` against main first. An empty untracked `BackgroundWork.kt` (0 bytes, 16:24, during T506) sits at this checkout's root: T504's cleanup chore deletes it.
- **T506 reported** 2026-12-17 about 17:20 (head 6c7bbeb3; check green; emulator backfill matched 4 tracks; report in `out/w58/scratch/T506/report.txt`; edits outside Owns: `Routes.kt`, `MapController.kt`, `Tracking.kt`, `PointReadersTest.kt`, `BackgroundWork.kt` Snapshot). After the reset: its runner `-Mapped` (features-routes holds `background-work`), judge, merge; the cleanup deletes AVDs dystopo35-T506 and T506v. Follow-up: a flight fixture with no activity "reaches" Mildred Point.
- **RAM with the Hatchery session** (the owner, 2026-12-15: cooperate on this PC's memory): announce each heavy launch to Hatchery first and wait for its answer; under 6 GB free, emulator steps pause. Hatchery, 2026-12-16 about 05:30: nothing heavy there before the reset; it messages before any suite.
- **Worktree removal:** each clone's `worktree-remove.ps1` refuses the other clone's worktrees (implementer worktrees are the first clone's, verify worktrees this checkout's): a brief names this checkout's script and the first clone's as the fallback.
- **Lanes after them:** A: T516, T518, T519. B: T501 with the rainier SAC chore, T502, T517, T504, T506, T507; T509 near the end, PC alone; T514, T515 after their predecessors. A verify that starts before another merge lands goes stale: check `git merge-tree` against main before the merge sequence.
- **Base update staged** (Hatchery, 2026-12-16 about 02:50, on the owner's approval): worktree `.claude/worktrees/hatchery-update` of this checkout, branch `hatchery-update` at 58500235 with 29 files staged (base line to ec46b51), message `.git/worktrees/hatchery-update/hatchery-update-message.txt` (11 Left lines; the first blocks the merge: the hook harness's 1800 s ceiling in `check`). Take it at a free Gradle slot: one Opus agent (`update-from-hatchery`, state `staged`) reviews the three hand-merged files, commits, runs `node .claude/hooks/test-hooks.js` and a measured check, works the Left lines; the guard level (git.refusals) is the owner's question. Also: carry back to Hatchery `verifier.md`'s PowerShell-tool line (5bd780d8) if the base's brief has the same runner step.
- **2026-12-17 09:20:** the owner lifted the 7-day hold until the reset (grant file, project scope, until the meter's `resets_at`, 2026-12-18 04:00 Denver), one agent at a time; then (the owner, same day): "I bet we can run two sub agents at once until we get to 99%": **two at a time, no new launch at 99**; asked about two Gradle builds at once (same day): "Continue two at once until we hit 99%." T506 (Opus) launched beside T504 (worktree `dystopo-wt/T506`, emulator console 5600, host ports 8870-8879).
- **Timing and meter:** the owner, 2026-12-15: "No need to worry about finish timing on this wave" and "Don't worry about the usage meter. If it runs out we'll just delay." The meter read 99 at about 17:00 on 12-17 (reset 21:00 Denver): launches wait; T506 (launched at 98) runs on and a resume of it passes.
- **Machine rules learnt this wave:** `android-emu.ps1` takes even consoles 5554-5682 only; a `-Mapped` verify on console E uses E+2 as bothunits' second phone, so keep it free; a sweep's `-BasePort` B puts network-server on B+5, so B is never 8760; a verify runner may hand back before its run exits: its brief says to wait. `avdmanager delete avd` needs `ANDROID_AVD_HOME` set to the AVD folder (`machines.md`) in the chore's shell (it defaults to `~/.android/avd` and says no such AVD). Scratch per task `out/w58/scratch/<task>[-v]/` in the second checkout; worktrees `~/Documents/src/dystopo-wt/Tnn`, AVDs under `~/Android/avd`.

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
