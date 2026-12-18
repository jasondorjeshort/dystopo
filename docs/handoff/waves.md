# Waves

Updated: 2026-12-18 10:55, T520 merged (verify check ceiling 4200 s), T514 verify-3 running, T515 pushed and verifying beside it, T509 waiting for the PC alone, by D58 in the second checkout (`~/Documents/src/dystopo 2`)
Summary: active; the waves of the board, `docs/TASKS.md`; wave 58 launched 2026-12-14 (T491-T519), coordinated by D58
Resume: `docs/reference/machines.md` (the second PC, label `dorje-pc`, 48 GB; its JDK is `C:\Program Files\Java\jdk-21`, never the first PC's path), the `wave`, `brief`, `sweep` and `release` skills, the board `docs/TASKS.md` (the wave paragraph holds order, lanes and files in series), the last closed wave's record `docs/tasks/wave-57.md`.

## Now

- **Wave 58 merged:** 26 tasks (T520 added 2026-12-18), every one but T509, T514, T515 (the board's Status lines; T505's note: a red `open-with` or `horizon-down` in the closing sweep looks at the combined features order first). `dystopo-wt/T503-verify`, `T508-verify` may stay held (exit 4).
- **Known reds for every judge:** `upgrade`/`update` `INSTALL_FAILED_UPDATE_INCOMPATIBLE` (no release keystore in a verify worktree, T516's follow-up); `sky-agree`. Seen once each, unrelated: `features-sky` `horizonflights`, `first-run` `download` (T518's verify), `search` "Mowich" (T502's verify-2; green in verify-3), `device-tour` run 1 `worldOverviewNotDrawn` (europe-z5, T519's verify). `T502-verify` is held too (exit 4). Rerun them in the closing sweep.
- **T507 merged** 9eebe63f (MERGE WITH NOTES; logged fd105b31; cleaned up). Its verify's reds not the branch's: `a11y` (navigation-offroute "Heading up"/"Recenter" swap) and `network` (download-killed, PC busy): rerun both in the closing sweep.
- **T514 round 2 pushed** 34c5140c (camera turn/roll and round-plot names held, town frame at Chamonix, Normal at Mont Blanc 3.22 with the plate margin at 1 dp). The coordinator's ruling: keep 1 dp, the Done when's hard figure; Columbia Crest Normal 2.43 against today's 2.74 is a follow-up of T514's merge (T515 does not tune levels; the judge is told). Runner verify-2 (`-SweepParts features-sky,a11y`, the delta; AVD dystopo35-T514v console 5680, port 8724) FAILED at `check`: the 2400 s ceiling (toolsTest silent after its last file at 09:43; `test_android_ui.py` FAILED). Cause: the hook-test lane (about 2050 s, silent) outran verify's 2400 s; `test_android_ui.py` passes alone (load). Fixed by **T520** (merged 554ecf5f, logged c106dd33; cleanup chore launched). Runner verify-3 (`-AllowBehind`, out `T514-v/verify-3`) launched 10:50; then a small judge.
- **RAM with the Hatchery session** (the owner, 2026-12-15: cooperate on this PC's memory): announce each heavy launch to a running Hatchery session first (the workshop session at 10:50: no window needed, 18 GB free); under 6 GB free, emulator steps pause.
- **Worktree removal:** each clone's `worktree-remove.ps1` refuses the other clone's worktrees (implementer worktrees are the first clone's, verify worktrees this checkout's): a brief names this checkout's script and the first clone's as the fallback.
- **Lanes:** A: T514 re-verifying; T515 pushed ab80c126 on top of T514's 34c5140c (report `out/w58/scratch/T515/report.txt`; follow-ups there); its runner verify-1 (`-Mapped -SweepParts features-sky,a11y -AllowBehind`, AVD dystopo35-T515v console 5620, port 8860) launched 11:40. It merges after T514 with no rebase while T514 merges as 34c5140c; a T514 FIX means a T515 rebase and rerun; B: T509 pushed 01c7e8d4 (frame confirmed `PlaceSearch.viewedState`, read off main; untimed runs clean; report `out/w58/scratch/T509/report.txt`, which names the host: keep that out of the merge body); its verify (`-SweepParts startup`, three timed runs) waits for the PC alone, after T515's verify A verify that starts before another merge lands goes stale: check `git merge-tree` against main before the merge sequence.
- **Base update merged** 639bed16 (base line ec46b51; cleaned up). Its follow-ups are in the merge body: `git.refusals` and the judge question (the owner's), a pre-push comment, `UpdateFeedTest.kt:107`'s URL password, brief/chore.md "step 10", and `tools/test_verify_task.py` failing in a checkout path with a space (toolsTest red in this checkout). Also: carry back `verifier.md`'s PowerShell-tool line (5bd780d8) if the base's brief has it.
- **The meter** reset 2026-12-17 21:00 Denver (0% at 22:47; next reset Dec 24 21:00). The owner, after the reset: "Usage is reset so we can go at normal pace": two Gradle/emulator lanes again (the wave paragraph's rule); the one-at-a-time ruling of 17:18 ended with the reset. 2026-12-15: "Don't worry about the usage meter. If it runs out we'll just delay."
- **Machine rules learnt this wave:** `android-emu.ps1` takes even consoles 5554-5682 only; a `-Mapped` verify on console E uses E+2 as bothunits' second phone, so keep it free; a sweep's `-BasePort` B puts network-server on B+5, so B is never 8760; a verify runner may hand back before its run exits: its brief says to wait. `avdmanager delete avd` needs `ANDROID_AVD_HOME` set to `~/Android/avd`. Scratch `out/w58/scratch/<task>[-v]/`; worktrees `~/Documents/src/dystopo-wt/Tnn`.

## Next

1. On each runner's report: launch the judge; on MERGE, the merge sequence (`wave` skill), the log entry, the cleanup chore; then the lane's next task (`brief` skill, `implementer.md`, Opus).
2. T509 keeps the one catch `PlaceSearch.kt:324`. ETA (said to the owner 2026-12-18, not binding): release about Sat 12-19 early morning to midday, with T515 started beside T514's verify; T515's verify then T509's timed one set it.
3. **After the base update**: the skill's step 11 offer (the brainstorm, base and workflow groups) at the wave close.
4. **Triage (the scan)**: an ADR prediction dated 2026-12-01 still has no Outcome; ADR 0064's last prediction is due an outcome and a pointer to 0083. The brainstorm ideas of 9ec13bcf (four, untriaged).
5. Later: the board's `## Later` (wave 57's lifted follow-ups, read beyond two strikes); the SyntaxWarning at `tools/android-ui.py` about line 7552; the stash entry `adr0083` (the owner's to drop); the first PC's chores in the handoff at d0d3487a (Next 6); the stale remote branches `origin/task/T402` and `origin/task/T412`.

## For the owner

- **Strings to adjust:** waves 57 and 58's tasks with new strings (their log entries and merge commits, 2026-12-08 on).
- **Idea Questions:** `node .claude/hooks/queue-list.js ideas`, rows marked `question`. The slow-releases idea has your `New:` line on how much the release tests (triage reads it).

## Open findings

- `docs/findings/2026-12-14-sweep-timeout-kills-the-reboots-adb-not-the-part.md` (a follow-up task for the board's Later; until then stop a timed-out part's orphan by PID).
- `docs/findings/2026-12-13-route-build-notification-count-dip.md` (known-red until T508), `docs/findings/2026-12-13-startup-composition-disk-read-intermittent.md` (T509).
- The rest: `node .claude/hooks/queue-list.js findings --status open`.
