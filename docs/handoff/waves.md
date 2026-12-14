# Waves

Updated: 2026-12-14, at commit f82b03f2, by D58 in the second checkout (`~/Documents/src/dystopo 2`)
Summary: active; the waves of the board, `docs/TASKS.md`; wave 58 launched 2026-12-14 (T491-T512), coordinated by D58
Resume: `docs/reference/machines.md` (the second PC, label `dorje-pc`, 48 GB; its JDK is `C:\Program Files\Java\jdk-21`, never the first PC's path), the `wave`, `brief`, `sweep` and `release` skills, the board `docs/TASKS.md`, the last closed wave's record `docs/tasks/wave-57.md`.

## Now

- **Wave 58** (launched 2026-12-14 by D58 from the second checkout): merged T491, T512, T496, T493, T494, T495. The owner's measurement run is over (resumed 2026-12-14 09:20, after a /clear: the earlier agents cannot be resumed by id from this session). T492's fix round rebased and pushed by a chore at 5794cf1a (four commits); its delta runner (Haiku) runs `verify-task -Mapped -SweepParts features -Checks` on console 5662, host 8703 into `out/w58/scratch/T492-v/run2/` (report `T492-v/report-2.txt`; the first judge's FIX was search-cache red right after an in-part reboot, answered by a 75 s guest-uptime wait); then a small judge. T513 implementer (Sonnet) launched in lane A: worktree `dystopo-wt/T513`, AVD `dystopo35-T513`, console 5664, host 8705. T495's naming run: 10 cold launches, no undeclared read (`out/w58/scratch/T495-naming/`); T509 keeps the one catch `PlaceSearch.kt:324`. Next in lane A after T513: T497; lane B after T492: T498, T511. A stale lock `~/.dystopo/emulators/emulator-5672.json` (T495-naming, emulator gone) is left for the guard. Scratch per task `out/w58/scratch/Tnn[-v]/` in the second checkout. D57 added T514 and T515 (the owner's ask).
- **T514 and T515 added** 2026-12-14 by the owner's ask in the main checkout's session (stable peak names: the rule, 1.5; its Fewer / Normal / More key, 0.8): critic read done (Fable, `launch after edits`, all folded); in the wave paragraph's series and allowance (about 94 of 97); ready to launch when their predecessors merge.
- Order and lanes: the wave paragraph. Worktrees `~/Documents/src/dystopo-wt/Tnn`, AVDs `dystopo35-Tnn` under `~/Android/avd`; agents' scratch `out/w58/scratch/Tnn/` in the second checkout. The plan's scratch: `out/w58/` there (plan, board draft, surveys, T510's critic reads).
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

- `docs/findings/2026-12-13-network-and-update-red-only-inside-a-full-sweep.md` (wave 58's bisect), `docs/findings/2026-12-13-route-build-notification-count-dip.md` (a known limit in the 0.1.57 notes; known-red until wave 58), `docs/findings/2026-12-13-startup-composition-disk-read-intermittent.md` (wave 58).
- The rest: `node .claude/hooks/queue-list.js findings --status open`.
