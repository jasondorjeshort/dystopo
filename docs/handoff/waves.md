# Waves

Updated: 2026-12-12, at commit 5f9826b9, by the main session in the main checkout
Summary: active; the waves of the board, `docs/TASKS.md`, run by the wave skill; wave 57 running
Resume: `docs/reference/machines.md` (the second PC, label `dorje-pc`, 48 GB), the `wave` and `brief` skills, the board `docs/TASKS.md` (## Wave 57: its paragraph holds the Order, Files in series and Verification), the last closed wave's record `docs/tasks/wave-56.md`.
Waiting: v0.1.56-alpha on your phone (For the owner, below)

## Now

- **Wave 57** (sixteen tasks with T486 and T487, about 20 points; the 7-day meter read 18 at 20:30 on 2026-12-11 against the hold of 97). **Merged:** T475, T483, T482, T474 (ADR 0084), T481, T473, T487, T486, T484, T476 (3781d807), T477 (9ebd7ce4). **Running:** T470 (Opus, launched 2026-12-12 evening, emulator console 5600, host 8710; runs its own `verify-task -Mapped -SweepParts features,a11y` before hand-over). Each gets a Sonnet judge on its `judge-input.md`.
- **Verification cost (T474's measure):** T476's runners and judge 235k fresh tokens, T475's whole task 286k, against 2.1M a verifier before the split. The stopgap 1h subagent cache TTL is removed from `.claude/settings.local.json`. A `-Mapped` sweep on this PC ran 18 parts in 3.7 h for T476: brief narrow `-SweepParts` instead.
- **T476 worktrees** `dystopo-wt/T476` and `T476-verify` refuse removal (an unnamed holder, as T473's did until it freed); then `git branch -d task/T476` (upstream already origin/main). T473's worktree and branch are gone.
- **The startup budget chore** (Sonnet, `dorje-pc`): the PC restarted at 02:18 on 2026-12-12 with 2 of 8 green runs (`out/budget-dorje-pc/run-2`, `run-3`; run 1 red, run 4 cut off) [no-check: untracked]. **Rerun tonight, when the owner says "bed"**: keep runs 2 and 3, six more from run 5 (`out/budget-dorje-pc/loop.ps1` starts at 2 and would overwrite them: change it first). The untracked `tools/launch-budget-dorje-pc.json` [no-check: untracked] in the main checkout is a placeholder: delete it before `--set-budget` writes the real one in the worktree, branch `task/budget-dorje-pc`; `tools/startup-judged.json` updated; a Haiku verifier, merge. Then a ceiling rule from the spread (T487's Status line). T476 runs in the meantime (the owner, 2026-12-12, "Tonight" to that offer).
- **Verifying on this PC:** `verify-task.ps1`'s checks need Git's `bash` on PATH; pass `-Out` outside the verify worktree. Tool tests ran 611 to 900 s here: give them 1800 s. The memory guard stops `features` at 12 GB (open finding 2026-11-05). The live viewer on 8765 (PID in `out/coordinator-pids.txt`). No hold on `main`; held branches `T402`, `T412`. Panorama camera: ADR 0083 accepted (5ac3b110); passes 0a and 1 not on the board yet.

## Next

1. **First in a fresh session:** list the remote task branches and the worktrees; a pushed branch without a report gets a judge; an unpushed worktree gets a fresh implementer continuing from it (never delete it unread).
2. Judge and merge T470 when it reports. The a11y item `download-card-over` (textOutside, "z#") showed in both T476's and T477's runs: on `main` already; T470 re-records the baseline and was told to name it.
3. The Gradle lane, two at once: T478, T479, T485, T480 (after T470 merges: T478 and T479 rebase on it). Hold launches for the budget chore when the owner says "bed".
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
