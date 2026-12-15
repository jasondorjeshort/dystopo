# Waves

Updated: 2026-12-14, at commit 9467391b, by D58 in the second checkout (`~/Documents/src/dystopo 2`)
Summary: active; the waves of the board, `docs/TASKS.md`; wave 58 launched 2026-12-14 (T491-T512), coordinated by D58
Resume: `docs/reference/machines.md` (the second PC, label `dorje-pc`, 48 GB; its JDK is `C:\Program Files\Java\jdk-21`, never the first PC's path), the `wave`, `brief`, `sweep` and `release` skills, the board `docs/TASKS.md`, the last closed wave's record `docs/tasks/wave-57.md`.

## Now

- **Wave 58** (launched 2026-12-14 by D58 from the second checkout): merged T491, T512, T496, T493, T494, T495, T513, T492, T497 (50cdae19; the T497-verify worktree is still listed), T498 (cda048a8, MERGE WITH NOTES: five sweep reds, none its own; cleanup done). The owner: keep both lanes through memory spikes. Lane A T500: fix head 10081c31 (features-sky's ceiling 2700 s on dorje-pc; check green; its own `panorama-1x` green, frames `dystopo-wt/T500/out/t500/fix1/`); verify-2 and verify-3 at 10081c31 both failed features-sky at `install-map` (no package on a fresh emulator, "Activity class does not exist"), verify-3 with no orphan (finding 2026-12-14-sweep-timeout-kills-the-reboots-adb-not-the-part covers the orphan only); verify-1 at 42962dae got past install-map. Judge (Sonnet): RERUN, the guest (about 85%): code byte-identical to verify-1's, main docs-only since the fork, the APK sound; the debug build too "does not exist" after device-boot ran it, and startup never launched. After T511's quiet runs: a runner probe (fresh AVD, install the release APK, `am start`; on failure `cmd package resolve-activity`, `pm list packages -u`, logcat for PackageManager, `df /data`), then features-sky alone. Tool follow-ups: `install()`'s package guard matches substrings; `sweep-parts.py` `judge_startup` crashes on an empty `startup.json`. Lane B T511: Opus implementer (worktree from the `dystopo` clone, emulator-5668, host 8709, sweeps `-BasePort 8790`); **quiet window granted about 21:40**: lane A launches nothing that loads the PC until T511 reports its runs done (run 1 about 1.5 h; up to about 8 h if widened). T511 stops and reports if its own install-map fails the same way (that would be main). **Release key:** only the clone `~/Documents/src/dystopo` has it; a verify run from this second clone registers its worktree here and `upgrade`/`update` go red (INSTALL_FAILED_UPDATE_INCOMPATIBLE), so a runner whose parts include them runs `verify-task.ps1` from that clone. Ports: a sweep's `-BasePort` B puts network-server on B+5, so B is never 8760 (8765 reserved; T498's first verify failed in 1.3 s on it). ETA for the alpha, said to the owner 2026-12-14 14:25 to compare with the real finish: Thursday 2026-12-17 about 15:00 Denver (earliest Wednesday 23:00, Friday 10:00 with a red close); basis 17 tasks left at 8 to 10 merges a day in two lanes, a closing sweep after T501, one fix-and-rerun, 2 h of release. T495's naming run: 10 cold launches, no undeclared read (`out/w58/scratch/T495-naming/`); T509 keeps the one catch `PlaceSearch.kt:324`. Next: lane B T511 after T498 merges; lane A T503 after T500. A stale lock `~/.dystopo/emulators/emulator-5672.json` (T495-naming, emulator gone) is left for the guard. Scratch per task `out/w58/scratch/<task>[-v]/` in the second checkout. D57 added T514 and T515 (the owner's ask).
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
