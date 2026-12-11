# Waves

Updated: 2026-12-11, at commit 55fb5fea, by the main session in the main checkout
Summary: active; the waves of the board, `docs/TASKS.md`, run by the wave skill; wave 57 running
Resume: `docs/reference/machines.md` (the second PC, label `dorje-pc`, 48 GB), the `wave` and `brief` skills, the board `docs/TASKS.md` (## Wave 57: its paragraph holds the Order, Files in series and Verification), the last closed wave's record `docs/tasks/wave-56.md`.
Waiting: v0.1.56-alpha on your phone; an idle hour for this PC's startup budget (For the owner, below)

## Now

- **Wave 57** (fifteen tasks with T486, about 19.7 points; the 7-day meter read 6 against the hold of 97). **Merged:** T483 (ad0da827), T482 (8ae2f5f1), T474 (4e93122f; ADR 0084), T481 (567c402f; cleanup confirmed done).
- **T473** (Opus implementer, fix round): the single verifier (Sonnet) found the product right on every live check (notification, the start without a screen, network off) and returned FIX for the sweep: the 620 s step pushed `features` past its 2100 s ceiling (guard stop at 12.0 GB, then the ceiling). The coordinator's brief: move the step to `features-sky`, or a part of its own if that half lacks the server; name `areas/AreasScreen.kt` in Outside Owns; prove it with `verify-task.ps1 -SweepParts`. Pushed so far: 4e7febe7, "the route build is a sweep part of its own, features-routes" (report not in yet). The owner, 2026-12-11: its own run on 4e7febe7 (`-SweepParts features,features-routes`, about 75 min from 15:20) is the verification; no runner repeats it, a Sonnet judge reads its `judge-input.md` (the report names the path and sha). Scratch `out/w57/T473b/`, `out/w57/T473-verify/` (its `run.ps1` is the wrapper pattern); AVD `dystopo35-T473`.
- **T486** (added 2026-12-11; the owner chose "Split" after a Fable critic, `out/w57/T486-review/review-1.md`): the emulator's growth measured per step of `features` and `two-maps` under three GPU modes, part durations against the last sweep; no default changed. The stop mechanism is a queued entry after it (Queued for later waves).
- **Verifying on this PC:** `verify-task.ps1`'s checks need Git's `bash` on PATH (the wrappers prepend it). Tool tests ran 611 to 900 s here: give them 1800 s. From T475 the two-step way; measure T475 and T476 with `tools/agent-cost.py`, then remove the stopgap `CLAUDE_CODE_SUBAGENT_PROMPT_CACHE_TTL=1h` from the untracked `.claude/settings.local.json`. The live viewer on 8765 is wanted (PID in `out/coordinator-pids.txt`). No hold on `main`; held branches `T402`, `T412`. Panorama camera: ADR 0083 accepted (5ac3b110); passes 0a and 1 not on the board yet.

## Next

1. **First in a fresh session:** read `git ls-remote origin 'task/T47*' 'task/T48*'`, `git worktree list`, the T473 worktree's status and log. A pushed branch without a report gets a verifier that writes the report from its commits; an unpushed worktree gets a fresh implementer continuing from it (never delete it unread).
2. T473 on its fix report: check that the new `features-routes` part is in `sweep.ps1`'s run order, ceilings and `tools/sweep-parts.json`, and documented; a Sonnet judge on the implementer's run (no runner); the merge; the cleanup with its AVD.
3. The Gradle lane one at a time: T475, T486, T476, T484, T477, T470, T478, T479, T485, T480 (T475 on is verified the two-step way).
4. Triage (the scan): an ADR prediction dated 2026-12-01 still has no Outcome; ADR 0064's last prediction is due an outcome (held) and a pointer to 0083.
5. The wave's close: sweep (`tools/sweep-known.json` in force; exit 3 means tool reds only, a counted rerun), release, brainstorm offer; ADR 0083's passes 0a and 1 and T486's follow-up entry into the next wave's plan.
6. Later: a leftover `git stash` entry `adr0083` holds content committed in 5ac3b110 (the owner's to drop); on the first PC the chores in `git show d0d3487a:docs/HANDOFF.md` (Next 6) and wave 54's costs.

## For the owner

- **v0.1.56-alpha on your phone:** offline maps update themselves on opening, the long bike route in your large area (T472), the volume-key zoom. Still open from v0.1.55: an interrupted download resumes with nothing fetched twice.
- **After T477 ships:** a read of the pressure warning on your phone (it should say which clock and stop repeating).
- **Strings to adjust:** T471's and T443d's, in their log entries (2026-12-08 and 2026-12-09); T473's new strings come with its merge.
- **Idea Questions:** `node .claude/hooks/queue-list.js ideas`, rows marked `question` (the sweep-fixes idea of 2026-12-11 bears on T486's follow-up).
- **This PC's startup budget** (a chore, `dorje-pc`) needs the PC otherwise idle for about an hour; wave 57's close reads `startup` red without it: say when. Still open: the tile-host letter, the flight's diagnostic report, wireless adb.

## Open findings

- `docs/findings/2026-11-05-emulator-private-bytes-grow-per-cold-launch.md`, `docs/findings/2026-12-05-closing-sweep-on-the-second-pc.md` (T486 measures both), `docs/findings/2026-12-07-emulator-faults-at-the-wave-55-close-sweep.md`.
- `docs/findings/2026-10-26-routing-graph-build-runs-out-of-memory-on-the-phone.md` (background CPU items), `docs/findings/2026-12-05-sky-agree-flying-spread-over-tolerance-at-one-zoom.md` (a known-red entry).
- The rest: `node .claude/hooks/queue-list.js findings --status open`.
