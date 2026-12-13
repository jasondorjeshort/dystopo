# Waves

Updated: 2026-12-13, at commit cf51c4db, by the main session in the main checkout
Summary: active; the waves of the board, `docs/TASKS.md`, run by the wave skill; wave 57 running
Resume: `docs/reference/machines.md` (the second PC, label `dorje-pc`, 48 GB), the `wave` and `brief` skills, the board `docs/TASKS.md` (## Wave 57: its paragraph holds the Order, Files in series and Verification), the last closed wave's record `docs/tasks/wave-56.md`.
Waiting: v0.1.56-alpha on your phone; where the startup disk-read fix goes (For the owner, below)

## Now

- **Wave 57** (seventeen tasks with T488, about 20 points; the 7-day meter read 58 on the morning of 2026-12-13 against the hold of 97). **Merged (15):** T475, T483, T482, T474, T481, T473, T487, T486, T484, T476, T477, T470, T488, T478 (85eafb0a), T479 (6b2cf612, after a Sonnet merge of main for `android-ui.py`). **Implementing, launched 2026-12-13 morning, two Gradle lanes:** T485 (worktree `dystopo-wt/T485`, AVD `dystopo35-T485`, console 5630, host 8730, sweep base 8740) and T480 (`dystopo-wt/T480`, `dystopo35-T480`, 5640, 8770, 8780); both share `RouteControls.kt` and `android-ui.py` end blocks: the second to merge runs `git merge origin/main` and a plain push. Each runs its own verify at the pushed head into `out/w57/<T>/verify`; then a Sonnet judge, merge. T480's threshold (default 70 %) is set by the coordinator from its sample counts.
- **Known red on this PC:** the `rainier` download in features-routes ended `partial` with no error twice (T478's verify 360 of 2406, T479's re-verify 1425 of 2406); look into it before the closing sweep.
- **Verification cost (T474's measure):** a runner and a judge about 235k fresh tokens against 2.1M a verifier before the split. Brief narrow `-SweepParts` with `-Avd`, `-AvdHome ~\Android\avd`, `-EmuPort`, `-Port`, `-SweepArgs "-BasePort <n>"`; never `-Mapped` here (18 parts, 3.7 h, low memory). `verify-task.ps1` takes only a `Tnn` task id.
- **This PC's launch budget merged** (e7a6b724, 14 quiet runs; first frame ceiling 6277 ms, mean 4451). Nine runs were red only on an intermittent undeclared disk read in the startup composition stage: finding `docs/findings/2026-12-13-startup-composition-disk-read-intermittent.md`. `tools/startup-judged.json` at the close; a ceiling rule from the spread later (T487's Status line).
- **Verifying on this PC:** checks need Git's `bash` on PATH; `-Out` outside the verify worktree; `test-hooks.js` near its 900 s ceiling under load. Live viewer on 8765 (PID in `out/coordinator-pids.txt`). No hold on `main`; held branches `T402`, `T412`. Panorama camera: ADR 0083 accepted; passes 0a and 1 not on the board yet.

## Next

1. **First in a fresh session:** list the remote task branches and the worktrees; a pushed branch without a judged verify gets a judge on its `out/w57/<T>/verify`; an unpushed worktree gets a fresh implementer continuing from it (never delete it unread).
2. T485 and T480 reports: a Sonnet judge each, merge (the second merges main first).
3. Cleanup chore (Haiku): T478 and T479 (remote branches, worktrees `dystopo-wt/<T>` and `<T>-verify`, `branch -d`, AVDs), `budget-dorje-pc` (worktree, branch), the held `dystopo-wt/T476` (exit 4 before), T470's worktrees.
4. Triage (the scan): an ADR prediction dated 2026-12-01 still has no Outcome; ADR 0064's last prediction is due an outcome (held) and a pointer to 0083.
5. The wave's close: the partial-download red first, then sweep (`tools/sweep-known.json`; exit 3 means tool reds only, a counted rerun), release, brainstorm offer; ADR 0083's passes 0a and 1, the "After T486" entry and the disk-read finding into the next wave's plan; a chore for `test-hooks.js`'s ceiling and `verify-task.ps1`'s default `-Out`.
6. Later: a leftover stash entry `adr0083` holds content committed in 5ac3b110 (the owner's to drop); on the first PC the chores in the handoff at d0d3487a (Next 6) and wave 54's costs.

## For the owner

- **v0.1.56-alpha on your phone:** offline maps update themselves on opening, the long bike route in your large area (T472), the volume-key zoom.
- **After the next release:** the pressure warning (T477), the compact route card and folded column (T479), the "Routes: …" and Background work lines (T478).
- **Strings to adjust:** T471's, T443d's, T473's, T477's, T478's and T479's, in their log entries (2026-12-08 to 2026-12-13).
- **Decide:** the startup disk-read fix, this wave's end or the next wave (the finding above).
- **Idea Questions:** `node .claude/hooks/queue-list.js ideas`, rows marked `question`. Still open: the tile-host letter, the flight's diagnostic report, wireless adb.

## Open findings

- `docs/findings/2026-12-13-startup-composition-disk-read-intermittent.md`, `docs/findings/2026-11-05-emulator-private-bytes-grow-per-cold-launch.md`, `docs/findings/2026-12-05-closing-sweep-on-the-second-pc.md`, `docs/findings/2026-12-07-emulator-faults-at-the-wave-55-close-sweep.md`.
- The rest: `node .claude/hooks/queue-list.js findings --status open`.
