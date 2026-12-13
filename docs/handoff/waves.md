# Waves

Updated: 2026-12-13, at commit 42860c2b, by the main session in the main checkout
Summary: active; the waves of the board, `docs/TASKS.md`, run by the wave skill; wave 57 running
Resume: `docs/reference/machines.md` (the second PC, label `dorje-pc`, 48 GB), the `wave` and `brief` skills, the board `docs/TASKS.md` (## Wave 57: its paragraph holds the Order, Files in series and Verification), the last closed wave's record `docs/tasks/wave-56.md`.
Waiting: v0.1.56-alpha on your phone (For the owner, below)

## Now

- **Wave 57** (seventeen tasks with T488, about 20 points; the 7-day meter read 48 on the evening of 2026-12-12 against the hold of 97). **Merged (13):** T475, T483, T482, T474, T481, T473, T487, T486, T484, T476, T477, T470 (d7003509), T488 (8cf91ea6). **Pushed, verifying one at a time:** T478 (423534f3; its run into `out/w57/T478/verify2`, started 2026-12-13 01:08, outlived the session that launched it and was still in `a11y` at 01:40; a run is alive while `verify-task.ps1` and `qemu-system-x86_64-headless.exe` are, whatever the log's last line; a duplicate launched by mistake was stopped before its emulator), then T479 (ccc584e0; same command with `-Avd dystopo35-T479 -EmuPort 5620 -Port 8720`, `verify3`). Reports in `out/w57/<T>/implementer-report.md`; a Sonnet judge each, then merge. Both first verifies died of low memory: `-Mapped` widened them to 17 to 19 parts. Brief `-SweepParts <parts>` without `-Mapped`, with `-Avd`, `-EmuPort`, `-Port`, and `-SweepArgs "-BasePort 8720"` (8982 was held), one verify at a time.
- **Verification cost (T474's measure):** T476's runners and judge 235k fresh tokens, T475's whole task 286k, against 2.1M a verifier before the split. T477 was verified with no runner (the implementer's own verify-task at the pushed head) and a judge: keep that for tasks whose implementer runs verify-task. The stopgap 1h subagent cache TTL is removed from `.claude/settings.local.json`. A `-Mapped` sweep here ran 18 parts in 3.7 h: brief narrow `-SweepParts`.
- **The startup budget chore** (Sonnet, `dorje-pc`): 2 of 8 green runs so far (`out/budget-dorje-pc/run-2`, `run-3`) [no-check: untracked]. **Rerun when the owner says "bed"**, the PC otherwise idle: keep runs 2 and 3, six more from run 5 (`out/budget-dorje-pc/loop.ps1` starts at 2 and would overwrite them: change it first). The untracked placeholder `tools/launch-budget-dorje-pc.json` [no-check: untracked] in the main checkout is deleted before `--set-budget` writes the real one in the worktree, branch `task/budget-dorje-pc`; `tools/startup-judged.json` updated; a Haiku verifier, merge. Then a ceiling rule from the spread (T487's Status line).
- **Verifying on this PC:** `verify-task.ps1`'s checks need Git's `bash` on PATH; pass `-Out` outside the verify worktree. `test-hooks.js` runs about 740 s of its 900 s ceiling and times out under load (T477's red). The memory guard stops `features` at 12 GB (open finding 2026-11-05). The live viewer on 8765 (PID in `out/coordinator-pids.txt`). No hold on `main`; held branches `T402`, `T412`. Panorama camera: ADR 0083 accepted; passes 0a and 1 not on the board yet.

## Next

1. **First in a fresh session:** list the remote task branches and the worktrees; a pushed branch without a report gets a judge; an unpushed worktree gets a fresh implementer continuing from it (never delete it unread). Verify output is under `out/w57/<T>/verify`.
2. When `verify2` ends, read `out/w57/T478/verify2/verify-summary.txt` (a red with no `judge-input.md`: rerun with `-AvdHome ~\Android\avd -AllowBehind`, this PC's AVDs), a Sonnet judge, merge T478; then T479. Then T485 and T480 (Files in series), their steps in `FEATURES_ROUTES` too. Hold launches when the owner says "bed".
3. Retry the held `dystopo-wt/T476` removal (exit 4, unnamed holder), then `git branch -d task/T476`; T470's worktrees after its merge.
4. Triage (the scan): an ADR prediction dated 2026-12-01 still has no Outcome; ADR 0064's last prediction is due an outcome (held) and a pointer to 0083.
5. The wave's close: sweep (`tools/sweep-known.json` in force; exit 3 means tool reds only, a counted rerun), release, brainstorm offer; ADR 0083's passes 0a and 1 and the "After T486" entry into the next wave's plan; a chore for `test-hooks.js`'s ceiling and `verify-task.ps1`'s default `-Out`.
6. Later: a leftover stash entry `adr0083` holds content committed in 5ac3b110 (the owner's to drop); on the first PC the chores in the handoff at d0d3487a (Next 6) and wave 54's costs.

## For the owner

- **v0.1.56-alpha on your phone:** offline maps update themselves on opening, the long bike route in your large area (T472), the volume-key zoom. Still open from v0.1.55: an interrupted download resumes with nothing fetched twice.
- **After the next release (T477 merged):** a read of the pressure warning on your phone (it should say which clock and stop repeating).
- **Strings to adjust:** T471's, T443d's, T473's and T477's, in their log entries (2026-12-08 to 2026-12-12).
- **Idea Questions:** `node .claude/hooks/queue-list.js ideas`, rows marked `question` (the sweep-fixes idea of 2026-12-11 bears on T486's follow-up).
- **This PC's startup budget:** overnight, when you say "bed" (free until 8 to noon). Still open: the tile-host letter, the flight's diagnostic report, wireless adb.

## Open findings

- `docs/findings/2026-11-05-emulator-private-bytes-grow-per-cold-launch.md`, `docs/findings/2026-12-05-closing-sweep-on-the-second-pc.md` (T486 measured both: about 0.33 GB a cold start in every GPU mode; cause unknown), `docs/findings/2026-12-07-emulator-faults-at-the-wave-55-close-sweep.md`.
- `docs/findings/2026-10-26-routing-graph-build-runs-out-of-memory-on-the-phone.md` (background CPU items), `docs/findings/2026-12-05-sky-agree-flying-spread-over-tolerance-at-one-zoom.md` (a known-red entry).
- The rest: `node .claude/hooks/queue-list.js findings --status open`.
