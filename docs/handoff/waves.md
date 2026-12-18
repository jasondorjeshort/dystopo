# Waves

Updated: 2026-12-17 about 22:55, T507 verifying, T514 launched (two lanes after the reset), by D58 in the second checkout (`~/Documents/src/dystopo 2`)
Summary: active; the waves of the board, `docs/TASKS.md`; wave 58 launched 2026-12-14 (T491-T519), coordinated by D58
Resume: `docs/reference/machines.md` (the second PC, label `dorje-pc`, 48 GB; its JDK is `C:\Program Files\Java\jdk-21`, never the first PC's path), the `wave`, `brief`, `sweep` and `release` skills, the board `docs/TASKS.md` (the wave paragraph holds order, lanes and files in series), the last closed wave's record `docs/tasks/wave-57.md`.

## Now

- **Wave 58 merged:** 24 tasks, every one but T507, T509, T514, T515 (the board's Status lines; T505's note: a red `open-with` or `horizon-down` in the closing sweep looks at the combined features order first). `dystopo-wt/T503-verify`, `T508-verify` may stay held (exit 4).
- **Known reds for every judge:** `upgrade`/`update` `INSTALL_FAILED_UPDATE_INCOMPATIBLE` (no release keystore in a verify worktree, T516's follow-up); `sky-agree`. Seen once each, unrelated: `features-sky` `horizonflights`, `first-run` `download` (T518's verify), `search` "Mowich" (T502's verify-2; green in verify-3), `device-tour` run 1 `worldOverviewNotDrawn` (europe-z5, T519's verify). `T502-verify` is held too (exit 4). Rerun them in the closing sweep.
- **T507 reported** (head 3bd7140f, `out/w58/scratch/T507/report.txt`); its runner's `verify-task -Mapped -SweepParts features-routes,a11y` started 19:23 (map runs every device part; out `out/w58/scratch/T507-v/verify-1`, worktree `dystopo-wt/T507-verify`, AVD T507v console 5680, port 8724); the runner agent handed back early, the script still runs: read the summary, then judge, merge, cleanup (AVDs dystopo35-T507 and T507v).
- **T514 launched** 2026-12-17 about 22:55 (Opus; worktree `dystopo-wt/T514`, AVD dystopo35-T514 console 5610, ports 8880-8889; report to `out/w58/scratch/T514/report.txt`). [no-check: written when it reports] A judge compares `startup` against this machine's `launch-budget-dorje-pc.json` (T506's follow-up).
- **RAM with the Hatchery session** (the owner, 2026-12-15: cooperate on this PC's memory): announce each heavy launch to a running Hatchery session first (none listed at 22:50); under 6 GB free, emulator steps pause.
- **Worktree removal:** each clone's `worktree-remove.ps1` refuses the other clone's worktrees (implementer worktrees are the first clone's, verify worktrees this checkout's): a brief names this checkout's script and the first clone's as the fallback.
- **Lanes after them:** B: T507 (verifying); A: T514 (building); then T515 after T514; T509 last, PC alone; the base update at a free Gradle slot. A verify that starts before another merge lands goes stale: check `git merge-tree` against main before the merge sequence.
- **Base update staged** (Hatchery, 2026-12-16, the owner approved): worktree `.claude/worktrees/hatchery-update`, branch `hatchery-update` at 58500235, 29 files staged (base line to ec46b51), message `.git/worktrees/hatchery-update/hatchery-update-message.txt` (11 Left lines; the first, the hook harness's 1800 s ceiling in `check`, blocks the merge). One Opus agent (`update-from-hatchery`, state `staged`) at a free Gradle slot; the guard level (git.refusals) is the owner's question. Also: carry back to Hatchery `verifier.md`'s PowerShell-tool line (5bd780d8) if the base's brief has the same runner step.
- **The meter** reset 2026-12-17 21:00 Denver (0% at 22:47; next reset Dec 24 21:00). The owner, after the reset: "Usage is reset so we can go at normal pace": two Gradle/emulator lanes again (the wave paragraph's rule); the one-at-a-time ruling of 17:18 ended with the reset. 2026-12-15: "Don't worry about the usage meter. If it runs out we'll just delay."
- **Machine rules learnt this wave:** `android-emu.ps1` takes even consoles 5554-5682 only; a `-Mapped` verify on console E uses E+2 as bothunits' second phone, so keep it free; a sweep's `-BasePort` B puts network-server on B+5, so B is never 8760; a verify runner may hand back before its run exits: its brief says to wait. `avdmanager delete avd` needs `ANDROID_AVD_HOME` set to `~/Android/avd`. Scratch `out/w58/scratch/<task>[-v]/`; worktrees `~/Documents/src/dystopo-wt/Tnn`.

## Next

1. On each runner's report: launch the judge; on MERGE, the merge sequence (`wave` skill), the log entry, the cleanup chore; then the lane's next task (`brief` skill, `implementer.md`, Opus).
2. T509 keeps the one catch `PlaceSearch.kt:324`. ETA (said to the owner 2026-12-15, not binding): the wave ends about Fri 12-18 to Sat 12-19; lane B's serial tasks set it.
3. **The update from the base**: nine base commits `389844ab..7ffada30` (read 2026-12-13); `update-from-hatchery` on `task/hatchery-<sha7>`, then its own offer.
4. **Triage (the scan)**: an ADR prediction dated 2026-12-01 still has no Outcome; ADR 0064's last prediction is due an outcome and a pointer to 0083. The brainstorm ideas of 9ec13bcf (four, untriaged).
5. Later: the board's `## Later` (wave 57's lifted follow-ups, read beyond two strikes); the SyntaxWarning at `tools/android-ui.py` about line 7552; the stash entry `adr0083` (the owner's to drop); the first PC's chores in the handoff at d0d3487a (Next 6); the stale remote branches `origin/task/T402` and `origin/task/T412`.

## For the owner

- **Strings to adjust:** waves 57 and 58's tasks with new strings (their log entries and merge commits, 2026-12-08 on).
- **Idea Questions:** `node .claude/hooks/queue-list.js ideas`, rows marked `question`. The slow-releases idea has your `New:` line on how much the release tests (triage reads it).

## Open findings

- `docs/findings/2026-12-14-sweep-timeout-kills-the-reboots-adb-not-the-part.md` (a follow-up task for the board's Later; until then stop a timed-out part's orphan by PID).
- `docs/findings/2026-12-13-route-build-notification-count-dip.md` (known-red until T508), `docs/findings/2026-12-13-startup-composition-disk-read-intermittent.md` (T509).
- The rest: `node .claude/hooks/queue-list.js findings --status open`.
