# Waves

Updated: 2026-12-11, at commit 0979ec05, by the main session in the main checkout
Summary: active; the waves of the board, `docs/TASKS.md`, run by the wave skill; wave 57 running
Resume: `docs/reference/machines.md` (the second PC, label `dorje-pc`, 48 GB), the `wave` and `brief` skills, the board `docs/TASKS.md` (## Wave 57: its paragraph holds the Order, Files in series and Verification), the last closed wave's record `docs/tasks/wave-56.md`.
Waiting: v0.1.56-alpha on your phone; an idle hour for this PC's startup budget (For the owner, below)

## Now

- **Wave 57** (fifteen tasks with T486, about 19.7 points; the 7-day meter read 12 at 15:13 against the hold of 97). **Merged:** T483 (ad0da827), T482 (8ae2f5f1), T474 (4e93122f; ADR 0084), T481 (567c402f), T473 (56096db6; its cleanup chore launched: remote branch, worktrees `T473` and `T473-verify`, AVD).
- **T475** pushed at 98f6e2e3 (report `out/w57/T475/report.md`); its verify run is red only at the `features` ceiling (2101 s, killed in `drive`, every step before it ok, `around-held` included; the emulator grew 7.3 GB to 11.9 GB). A Sonnet judge (launched 2026-12-11 about 17:20) decides whether the red is the task's. **Verification shape** (the owner, 2026-12-11, on T473): the implementer's own `verify-task.ps1 -SweepParts features` run is the verification; a Sonnet judge reads its `judge-input.md`, no runner. The implementer offered moving `around-held` to `features-routes` (about 620 s there): left for T486's numbers.
- **T486** (Opus implementer, launched 2026-12-11 about 17:25; the owner chose "Split" after a Fable critic, `out/w57/T486-review/review-1.md`): worktree `dystopo-wt/T486`, ports 8720-8724, AVD `dystopo35-T486` on console 5584, scratch `out/w57/T486/`; the emulator's growth per step of `features` and `two-maps` under three GPU modes, part durations against the last sweep; no default changed. The stop mechanism is a queued entry after it (Queued for later waves).
- **Verifying on this PC:** `verify-task.ps1`'s checks need Git's `bash` on PATH (the wrappers prepend it). Tool tests ran 611 to 900 s here: give them 1800 s. From T475 the two-step way; measure T475 and T476 with `tools/agent-cost.py`, then remove the stopgap `CLAUDE_CODE_SUBAGENT_PROMPT_CACHE_TTL=1h` from the untracked `.claude/settings.local.json`. The live viewer on 8765 is wanted (PID in `out/coordinator-pids.txt`). No hold on `main`; held branches `T402`, `T412`. Panorama camera: ADR 0083 accepted (5ac3b110); passes 0a and 1 not on the board yet.

## Next

1. **First in a fresh session:** read `git ls-remote origin 'task/T47*' 'task/T48*'`, `git worktree list`, the T486 worktree's status and log, and `out/w57/T475/` for the judge's verdict. A pushed branch without a report gets a judge on its verify folder (or a verifier that writes the report from its commits); an unpushed worktree gets a fresh implementer continuing from it (never delete it unread).
2. T475 on the judge's MERGE: the merge; the cleanup (branch, worktrees `T475` and `T475-verify` after T486 has copied what it needs from the latter, AVD `dystopo35-T475`). The same chore retries T473's leftovers: the worktree `dystopo-wt/T473` (refused, exit 4: held by a process the Restart Manager does not name, likely an idle Gradle daemon an earlier T473 agent started; ask the owner before stopping it) and then the local branch `task/T473` (`-f` to aad8a046, upstream origin/main, `-d`). Remote branch, `T473-verify` and the AVD are gone. T473's follow-ups (in its Status line): `$draftDefaultParts` against `sweep-parts.json`'s default for `features-routes`, a `sweep-known.json` entry or not; the release skill's step 5 part list follows whichever.
3. The Gradle lane one at a time, after T486: T476, T484, T477, T470, T478, T479, T485, T480.
4. Triage (the scan): an ADR prediction dated 2026-12-01 still has no Outcome; ADR 0064's last prediction is due an outcome (held) and a pointer to 0083.
5. The wave's close: sweep (`tools/sweep-known.json` in force; exit 3 means tool reds only, a counted rerun), release, brainstorm offer; ADR 0083's passes 0a and 1 and T486's follow-up entry into the next wave's plan.
6. Later: a leftover `git stash` entry `adr0083` holds content committed in 5ac3b110 (the owner's to drop); on the first PC the chores in `git show d0d3487a:docs/HANDOFF.md` (Next 6) and wave 54's costs.

## For the owner

- **v0.1.56-alpha on your phone:** offline maps update themselves on opening, the long bike route in your large area (T472), the volume-key zoom. Still open from v0.1.55: an interrupted download resumes with nothing fetched twice.
- **After T477 ships:** a read of the pressure warning on your phone (it should say which clock and stop repeating).
- **Strings to adjust:** T471's, T443d's and T473's, in their log entries (2026-12-08, 2026-12-09, 2026-12-11).
- **Idea Questions:** `node .claude/hooks/queue-list.js ideas`, rows marked `question` (the sweep-fixes idea of 2026-12-11 bears on T486's follow-up).
- **This PC's startup budget** (a chore, `dorje-pc`) needs the PC otherwise idle for about an hour; wave 57's close reads `startup` red without it: say when. Still open: the tile-host letter, the flight's diagnostic report, wireless adb.

## Open findings

- `docs/findings/2026-11-05-emulator-private-bytes-grow-per-cold-launch.md`, `docs/findings/2026-12-05-closing-sweep-on-the-second-pc.md` (T486 measures both), `docs/findings/2026-12-07-emulator-faults-at-the-wave-55-close-sweep.md`.
- `docs/findings/2026-10-26-routing-graph-build-runs-out-of-memory-on-the-phone.md` (background CPU items), `docs/findings/2026-12-05-sky-agree-flying-spread-over-tolerance-at-one-zoom.md` (a known-red entry).
- The rest: `node .claude/hooks/queue-list.js findings --status open`.
