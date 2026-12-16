# Waves

Updated: 2026-12-16, at commit 4f62a5fa, by D58 in the second checkout (`~/Documents/src/dystopo 2`)
Summary: active; the waves of the board, `docs/TASKS.md`; wave 58 launched 2026-12-14 (T491-T519), coordinated by D58
Resume: `docs/reference/machines.md` (the second PC, label `dorje-pc`, 48 GB; its JDK is `C:\Program Files\Java\jdk-21`, never the first PC's path), the `wave`, `brief`, `sweep` and `release` skills, the board `docs/TASKS.md` (the wave paragraph holds order, lanes and files in series), the last closed wave's record `docs/tasks/wave-57.md`.

## Now

- **Wave 58 merged:** T491, T512, T496, T493, T494, T495, T513, T492, T497, T498, T500, T511, T503, T499, T505, T508, T510 (each log entry has its notes; T505's: a red `open-with` or `horizon-down` in the post-wave sweep looks at the combined features order first). `dystopo-wt/T503-verify` and `T508-verify` may stay held (exit 4).
- **T510 merged** 2026-12-16 (5ab12509, logged e61cad16; judge MERGE WITH NOTES; cleanup done). Its a11y red is one baseline entry no branch changed (`download-card-over:1.0` textOutside "z#", struck by T483): every a11y run is red on it until T502 re-adds it (board edit 4f62a5fa); tell each judge it is known.
- **Verifying:** **T502** (lane B; head 24d36215 on 88549906; report `out/w58/scratch/T502/report.txt`: grades T3 and up on the card, every grade from T3 named, highest first (the idea said the highest alone; reported, ADR 0031); the a11y entry re-added; `RS_WALK_MB` now Chamonix to (45.9080, 6.8620), route-screen and route-fit green; mtb idea filed; its check ran before its last two commits). Haiku runner launched about 08:40: `-Mapped -SweepParts features-routes,a11y`, console 5662 (+5664), host 8712, `-BasePort 8850`, out `out/w58/scratch/T502-v/verify-1`; this session watches the summary; then a Sonnet judge (tell it `upgrade`/`update` red is the keystore). Its implementer's `git stash pop` applied the shared `adr0083` stash in its worktree once; restored, the stash kept. T517 after its merge.
- **T516 merged** 2026-12-16 (94e967a2, logged d4afa87d; MERGE WITH NOTES; cleanup chore launched). Its follow-up for the board's Later: `verify-task.ps1` in a worktree has no release keystore, so `upgrade`/`update` are red in every mapped verify that reaches them. **Implementing:** **T518** (lane A; Opus, launched about 09:10; worktree `dystopo-wt/T518`, console 5680, host 8724, `-BasePort 8880`; report to `out/w58/scratch/T518/report.txt`; verify `-Mapped -SweepParts features-routes,recenter,a11y`). T502's verify started at 88549906, before T516 merged: check `git merge-tree` against main before merging it (both add features-routes steps).
- **RAM with the Hatchery session** (the owner, 2026-12-15: cooperate on this PC's memory): announce each heavy launch to Hatchery first and wait for its answer; under 6 GB free, emulator steps pause. Hatchery, 2026-12-16 about 05:30: nothing heavy there before the reset; it messages before any suite.
- **Worktree removal:** each clone's `worktree-remove.ps1` refuses the other clone's worktrees (implementer worktrees are the first clone's, verify worktrees this checkout's): a brief names this checkout's script and the first clone's as the fallback.
- **Lanes after them:** A: T516, T518, T519. B: T501 with the rainier SAC chore, T502, T517, T504, T506, T507; T509 near the end, PC alone; T514, T515 after their predecessors. A verify that starts before another merge lands goes stale: check `git merge-tree` against main before the merge sequence.
- **Base update staged** (Hatchery, 2026-12-16 about 02:50, on the owner's approval): worktree `.claude/worktrees/hatchery-update` of this checkout, branch `hatchery-update` at 58500235 with 29 files staged (base line to ec46b51), message `.git/worktrees/hatchery-update/hatchery-update-message.txt` (11 Left-for-this-project lines; the first blocks the merge: `./gradlew check`'s 1800 s ceiling on the hook harness, which roughly doubled). Take it at the next free Gradle slot (T510 has merged): one Opus agent (the `update-from-hatchery` skill, state `staged`) reviews the three hand-merged files (test-hooks.js, triage/SKILL.md, brief/SKILL.md), commits, runs `node .claude/hooks/test-hooks.js` and a measured check, works the Left lines; the guard level (git.refusals) is a question for the owner. Also left: the held `dystopo-wt\T508-verify` worktree (exit 4, an unnamed holder), retried later; carry back to Hatchery `verifier.md`'s PowerShell-tool line (5bd780d8) if the base's brief has the same runner step.
- **Timing and meter:** the owner, 2026-12-15: "No need to worry about finish timing on this wave" and "Don't worry about the usage meter. If it runs out we'll just delay." The 7-day meter read 94 at 05:26 on 12-16 (hold 97, reset 2026-12-17 21:00 Denver): T516's judge fits; the next implementers likely wait for the reset.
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
