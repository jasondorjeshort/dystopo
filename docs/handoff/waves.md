# Waves

Updated: 2026-12-14, at commit 9467391b, by D58 in the second checkout (`~/Documents/src/dystopo 2`)
Summary: active; the waves of the board, `docs/TASKS.md`; wave 58 launched 2026-12-14 (T491-T512), coordinated by D58
Resume: `docs/reference/machines.md` (the second PC, label `dorje-pc`, 48 GB; its JDK is `C:\Program Files\Java\jdk-21`, never the first PC's path), the `wave`, `brief`, `sweep` and `release` skills, the board `docs/TASKS.md`, the last closed wave's record `docs/tasks/wave-57.md`.

## Now

- **Wave 58** (launched 2026-12-14 by D58 from the second checkout): merged T491, T512, T496, T493, T494, T495, T513 (488e37f6), T492 (0575b2b5, after a fix round and a rebase onto T513; cleanup done, T495's AVD deleted too), T497 (50cdae19, MERGE WITH NOTES after a fix round; log 173a7dcf; cleanup chore running, the T497-verify worktree removal was refused once by an unnamed holder). Claude Code's memory reaper killed T498's verify mid-sweep (reached `release`, all ok but `startup`, PC busy) and T500's `check` inside `:shared:jvmTest` at one spike; the owner: keep both lanes ("We shouldn't reduce our agents because of one spike"). Running: lane B T498's verify rerun 2 at ff8a3bde (`-SweepThrough update -BasePort 8770 -Checks -Scenario`, out `out/w58/scratch/T498-v/verify-2`, emulator-5674), then a Sonnet judge; lane A T500: verify at 42962dae FIX (check ok 8306 tests; features-sky timed out at 2100 s counted, reboots excluded, before `panorama-1x` ran; on main the part already counted about 2060 s at T497's verify); fix round by a fresh Opus implementer (the first one's transcript was lost to the /clear): `$featuresCeilingByMachine` dorje-pc gains `'features-sky' = 2700` (T488's pattern), fix head 10081c31 (check green; its own `panorama-1x` green on emulator-5666, frames `dystopo-wt/T500/out/t500/fix1/`). Verify-2 RERUN per its judge (guest black, both packages gone); the cause found after: verify-1's features-sky `android-ui.py` (PID 30372) outlived its ceiling, which killed the reboot's adb instead (finding 2026-12-14-sweep-timeout-kills-the-reboots-adb-not-the-part), and drove emulator-5670 under verify-2. Running: the runner stops PID 30372, then verify-3 on a fresh verify worktree (`T500-v/verify-3`, emulator-5670), then a Sonnet judge. A Gradle daemon PID 10844 (14:35, unattributed) left alone. Ports: a sweep's `-BasePort` B puts network-server on B+5, so B is never 8760 (8765 reserved; T498's first verify failed in 1.3 s on it). ETA for the alpha, said to the owner 2026-12-14 14:25 to compare with the real finish: Thursday 2026-12-17 about 15:00 Denver (earliest Wednesday 23:00, Friday 10:00 with a red close); basis 17 tasks left at 8 to 10 merges a day in two lanes, a closing sweep after T501, one fix-and-rerun, 2 h of release. T495's naming run: 10 cold launches, no undeclared read (`out/w58/scratch/T495-naming/`); T509 keeps the one catch `PlaceSearch.kt:324`. Next: lane B T511 after T498 merges; lane A T503 after T500. A stale lock `~/.dystopo/emulators/emulator-5672.json` (T495-naming, emulator gone) is left for the guard. Scratch per task `out/w58/scratch/<task>[-v]/` in the second checkout. D57 added T514 and T515 (the owner's ask).
- **T514 and T515 added** 2026-12-14 by the owner's ask in the main checkout's session (stable peak names: the rule, 1.5; its Fewer / Normal / More key, 0.8): critic read done (Fable, `launch after edits`, all folded); in the wave paragraph's series and allowance (about 94 of 97); ready to launch when their predecessors merge.
- Order and lanes: the wave paragraph. Worktrees `~/Documents/src/dystopo-wt/Tnn`, AVDs `dystopo35-Tnn` under `~/Android/avd`; agents' scratch `out/w58/scratch/<task>/` in the second checkout. The plan's scratch: `out/w58/` there (plan, board draft, surveys, T510's critic reads).
- Wave 57 closed (record f25b801c), v0.1.57-alpha published 2026-12-14.
- Account: the owner's; the 7-day meter read 65 at the paste (hold 97; reset 2026-12-17 21:00 Denver); the wave figured about 25.7 points.

## Next

1. **The brainstorm offer**: made by D57's session after the release (9ec13bcf: four ideas recorded, untriaged).
2. **The update from the base**: nine base commits `389844ab..7ffada30` (read 2026-12-13); `update-from-hatchery` on `task/hatchery-<sha7>`, then its own offer.
3. **Triage (the scan)**: an ADR prediction dated 2026-12-01 still has no Outcome; ADR 0064's last prediction is due an outcome and a pointer to 0083.
4. **The board's `## Later`**: the lifted wave 57 follow-ups are unread beyond two strikes; read them when wave 58 is drawn (D58's, or the next wave's planner).
5. Later: the SyntaxWarning at `tools/android-ui.py` about line 7552 (an invalid escape `\)`); the stash entry `adr0083` (the owner's to drop); the first PC's chores in the handoff at d0d3487a (Next 6); the stale remote branches `origin/task/T402` and `origin/task/T412`.

## For the owner

- **In v0.1.57-alpha:** the compact route card and folded column (T479), Fit folding an expanded card and the readout hiding while you plan at rest (T485), "Avoids US 12 (closed to bikes here)" (T480), Settings as a screen from a gear on every view (T470), the "Routes: …" and Background work lines (T478), the pressure clock line (T477).
- **Strings to adjust:** T470's, T471's, T443d's, T473's, T477's, T478's, T479's and T480's, in their log entries and merge commits (2026-12-08 to 2026-12-13).
- **Idea Questions:** `node .claude/hooks/queue-list.js ideas`, rows marked `question`. The slow-releases idea has your `New:` line on how much the release tests (triage reads it).

## Open findings

- `docs/findings/2026-12-14-sweep-timeout-kills-the-reboots-adb-not-the-part.md` (a follow-up task for the board when wave 58's Later is read; until then stop a timed-out part's orphan by PID).
- `docs/findings/2026-12-13-network-and-update-red-only-inside-a-full-sweep.md` (wave 58's bisect), `docs/findings/2026-12-13-route-build-notification-count-dip.md` (a known limit in the 0.1.57 notes; known-red until wave 58), `docs/findings/2026-12-13-startup-composition-disk-read-intermittent.md` (wave 58).
- The rest: `node .claude/hooks/queue-list.js findings --status open`.
