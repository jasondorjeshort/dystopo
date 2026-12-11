# Waves

Updated: 2026-12-11, at commit 9deff450, by the main session in the main checkout
Summary: active; the waves of the board, `docs/TASKS.md`, run by the wave skill; wave 57 running
Resume: `docs/reference/machines.md` (the second PC, label `dorje-pc`, 48 GB), the `wave` and `brief` skills, the board `docs/TASKS.md` (## Wave 57: its paragraph holds the Order, Files in series and Verification), the last closed wave's record `docs/tasks/wave-56.md`.
Waiting: v0.1.56-alpha on your phone; an idle hour for this PC's startup budget (For the owner, below)

## Now

- **Wave 57** (fourteen tasks, about 18.6 points; the 7-day meter read 6 against the hold of 97). **Merged:** T483 (ad0da827), T482 (8ae2f5f1), T474 (4e93122f; ADR 0084, the two-step verification). **T481** (head 2dedd98a, pushed): the runner's `verify-task.ps1 -Checks` read `RESULT: ok` (tool tests 611 s, hooks 530 s) after one rerun with the tool-tests ceiling at 1800 s; a Sonnet judge is reading it (no verdict at this handoff); its report is `out/w57/T481-verify/report.txt`, the merge message goes under `out/w57/merge/`. **T473** (an Opus implementer continuing after the PC's reboot; local 44d07b60 plus uncommitted edits in `~/Documents/src/dystopo-wt/T473`, nothing pushed; scratch `out/w57/T473b/`; emulator `dystopo35-T473`): the Gradle lane's one agent, verified by the single verifier.
- **Verifying on this PC:** `verify-task.ps1`'s checks need Git's `bash` on PATH for `test-hooks.js`; the wrapper `out/w57/T481-verify/run.ps1` prepends it and removes a leftover verify worktree. The tool tests ran 611 to 900 s here: give them 1800 s. From T475 the two-step way; measure T475 and T476 with `tools/agent-cost.py`, then remove the stopgap `CLAUDE_CODE_SUBAGENT_PROMPT_CACHE_TTL=1h` from the untracked `.claude/settings.local.json`.
- **Panorama camera:** ADR 0083 accepted (5ac3b110) with the owner's answers (names and crest lines; the main camera's whole frame at 1x fitted, the drawing running on over black strips; Camera only while following; the permission sentence). Items 4, 8, 9 before passes 2 and 3; passes 0a and 1 are not on the board yet.
- The live viewer runs on 8765 (restarted after the reboot; PID in `out/coordinator-pids.txt`). Wave 56 closed (v0.1.56-alpha); no hold on `main`; held branches `T402`, `T412`. Bike weights: finding `docs/findings/2026-12-11-bike-weights-survey.md`, waiting for the owner to wake them.

## Next

1. **First in a fresh session:** the agents may have died with it. Read `git ls-remote origin 'task/T47*' 'task/T48*'`, `git worktree list`, the T473 worktree's status and log. A pushed branch without a report gets a verifier that writes the report from its commits; an unpushed worktree gets a fresh implementer continuing from it (never delete it unread). No T481 verdict on record: launch a Sonnet judge on `out/w57/T481-verify/run/judge-input.md` and the report beside it (the `brief` skill's Judge).
2. T481 on MERGE: the merge sequence, then a Haiku cleanup (its branch, worktree `T481`, and `T481-verify` if left).
3. T473 on its report: the single verifier (Sonnet, `brief` skill), the merge, the cleanup with its AVD. Then the Gradle lane one at a time: T475, T476, T484, T477, T470, T478, T479, T485, T480.
4. Triage (the scan): an ADR prediction dated 2026-12-01 still has no Outcome; ADR 0064's last prediction is due an outcome (held) and a pointer to 0083.
5. The wave's close: sweep (T481's known file in force once merged), release, brainstorm offer; ADR 0083's passes 0a and 1 into the next wave's plan.
6. Later: a leftover `git stash` entry `adr0083` holds content committed in 5ac3b110 (the owner's to drop); on the first PC the chores in `git show d0d3487a:docs/HANDOFF.md` (Next 6) and wave 54's costs.

## For the owner

- **v0.1.56-alpha on your phone:** offline maps update themselves on opening, the long bike route in your large area (T472), the volume-key zoom. Still open from v0.1.55: an interrupted download resumes with nothing fetched twice.
- **After T477 ships:** a read of the pressure warning on your phone (it should say which clock and stop repeating).
- **Strings to adjust:** T471's and T443d's, in their log entries (2026-12-08 and 2026-12-09).
- **Idea Questions:** `node .claude/hooks/queue-list.js ideas`, rows marked `question`.
- **This PC's startup budget** (a chore, `dorje-pc`) needs the PC otherwise idle for about an hour; wave 57's close reads `startup` red without it: say when. Still open: the tile-host letter, the flight's diagnostic report, wireless adb.

## Open findings

- `docs/findings/2026-10-26-routing-graph-build-runs-out-of-memory-on-the-phone.md` (background CPU items; T473 touches the build's notification, not its memory).
- `docs/findings/2026-12-05-closing-sweep-on-the-second-pc.md`, `docs/findings/2026-12-05-sky-agree-flying-spread-over-tolerance-at-one-zoom.md` (T481's first known-red entry), `docs/findings/2026-12-07-emulator-faults-at-the-wave-55-close-sweep.md`.
- The rest: `node .claude/hooks/queue-list.js findings --status open`.
