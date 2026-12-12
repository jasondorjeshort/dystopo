# Waves

Updated: 2026-12-12, at commit 8ff23bca, by the main session in the main checkout
Summary: active; the waves of the board, `docs/TASKS.md`, run by the wave skill; wave 57 running
Resume: `docs/reference/machines.md` (the second PC, label `dorje-pc`, 48 GB), the `wave` and `brief` skills, the board `docs/TASKS.md` (## Wave 57: its paragraph holds the Order, Files in series and Verification), the last closed wave's record `docs/tasks/wave-56.md`.
Waiting: v0.1.56-alpha on your phone (For the owner, below)

## Now

- **Wave 57** (sixteen tasks with T486 and T487, about 20 points; the 7-day meter read 18 at 20:30 on 2026-12-11 against the hold of 97). **Merged:** T475, T483, T482, T474 (ADR 0084), T481, T473, T487 (eb0e0970), T486 (6f44c1f1). Nothing running.
- **T486** verified the lighter way as a trial: a Sonnet judge on the implementer's own `verify-task.ps1` run at the merged head, no runner (the owner's memory: verification costs more than it finds). Keep it for a task whose implementer ran verify-task at its pushed head; a task with an emulator scenario still gets a runner.
- **The startup budget chore** (Sonnet, `dorje-pc`): the PC restarted at 02:18 on 2026-12-12 with 2 of 8 green runs (`out/budget-dorje-pc/run-2`, `run-3`; run 1 red, run 4 cut off) [no-check: untracked]. **Rerun tonight, when the owner says "bed"**: keep runs 2 and 3, six more from run 5 (`out/budget-dorje-pc/loop.ps1` starts at 2 and would overwrite them: change it first). The untracked `tools/launch-budget-dorje-pc.json` [no-check: untracked] in the main checkout is a placeholder: delete it before `--set-budget` writes the real one in the worktree, branch `task/budget-dorje-pc`; `tools/startup-judged.json` updated; a Haiku verifier, merge. Then a ceiling rule from the spread (T487's Status line). T476 runs in the meantime (the owner, 2026-12-12, "Tonight" to that offer).
- **Verifying on this PC:** `verify-task.ps1`'s checks need Git's `bash` on PATH. Tool tests ran 611 to 900 s here: give them 1800 s. Measure T475 and T476 with `tools/agent-cost.py`, then remove the stopgap `CLAUDE_CODE_SUBAGENT_PROMPT_CACHE_TTL=1h` from the untracked `.claude/settings.local.json`. The live viewer on 8765 (PID in `out/coordinator-pids.txt`). No hold on `main`; held branches `T402`, `T412`. Panorama camera: ADR 0083 accepted (5ac3b110); passes 0a and 1 not on the board yet.

## Next

1. **First in a fresh session:** list the remote task branches and the worktrees; a pushed branch without a report gets a judge; an unpushed worktree gets a fresh implementer continuing from it (never delete it unread).
2. T473's worktree `dystopo-wt/T473` refused removal a fourth time (2026-12-12; the Restart Manager names no holder: a shell or window with its working directory inside; a reboot frees it); then the local branch `task/T473` (`-f` to aad8a046, upstream origin/main, `-d`). T473's follow-ups are in its Status line.
3. The Gradle lane one at a time, after the budget chore: T476, T484, T477, T470, T478, T479, T485, T480.
4. Triage (the scan): an ADR prediction dated 2026-12-01 still has no Outcome; ADR 0064's last prediction is due an outcome (held) and a pointer to 0083.
5. The wave's close: sweep (`tools/sweep-known.json` in force; exit 3 means tool reds only, a counted rerun), release, brainstorm offer; ADR 0083's passes 0a and 1 and the "After T486" entry (T486's recommendation in its log entry) into the next wave's plan.
6. Later: a leftover stash entry `adr0083` holds content committed in 5ac3b110 (the owner's to drop); on the first PC the chores in the handoff at d0d3487a (Next 6) and wave 54's costs.

## For the owner

- **v0.1.56-alpha on your phone:** offline maps update themselves on opening, the long bike route in your large area (T472), the volume-key zoom. Still open from v0.1.55: an interrupted download resumes with nothing fetched twice.
- **After T477 ships:** a read of the pressure warning on your phone (it should say which clock and stop repeating).
- **Strings to adjust:** T471's, T443d's and T473's, in their log entries (2026-12-08, 2026-12-09, 2026-12-11).
- **Idea Questions:** `node .claude/hooks/queue-list.js ideas`, rows marked `question` (the sweep-fixes idea of 2026-12-11 bears on T486's follow-up).
- **This PC's startup budget** (a chore, `dorje-pc`): overnight, when you say "bed" (free until 8 to noon), after T487 merges; the chore waits out other emulators, Gradle and host load before each run, drops a run under load, and reports each stage's mean and deviation. Still open: the tile-host letter, the flight's diagnostic report, wireless adb.

## Open findings

- `docs/findings/2026-11-05-emulator-private-bytes-grow-per-cold-launch.md`, `docs/findings/2026-12-05-closing-sweep-on-the-second-pc.md` (T486 measured both: about 0.33 GB a cold start in every GPU mode; cause unknown), `docs/findings/2026-12-07-emulator-faults-at-the-wave-55-close-sweep.md`.
- `docs/findings/2026-10-26-routing-graph-build-runs-out-of-memory-on-the-phone.md` (background CPU items), `docs/findings/2026-12-05-sky-agree-flying-spread-over-tolerance-at-one-zoom.md` (a known-red entry).
- The rest: `node .claude/hooks/queue-list.js findings --status open`.
