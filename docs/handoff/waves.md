# Waves

Updated: 2026-12-11, after the PC's reboot mid-wave, by the main session in the main checkout
Summary: active; the waves of the board, `docs/TASKS.md`, run by the wave skill; wave 57 running
Resume: `docs/reference/machines.md` (the second PC, label `dorje-pc`, 48 GB), the `wave` and `brief` skills, the board `docs/TASKS.md` (## Wave 57: its paragraph holds the Order, Files in series and Verification), the last closed wave's record `docs/tasks/wave-56.md`.
Waiting: v0.1.56-alpha on your phone; an idle hour for this PC's startup budget (For the owner, below)

## Now

- **Wave 57 is planned and launched** (2026-12-11; the owner: "Sounds good. Let's plan and do the wave."): T473 to T485 with T470, fourteen tasks, about 18.6 points on a 7-day meter at 0 (hold 97). The critic (Fable) said `launch after edits`, 0 blocking, 9 serious, 8 minor, all answered in the entries (c5b5383c). **Merged: T483** (ad0da827), **T482** (8ae2f5f1, log 6060a6ae; Sonnet chore, Haiku verifier on Checks; cleanup chore launched). **After a reboot mid-wave** (both implementers died): T474 had pushed 6a2c5e16 with no report, so a Sonnet verifier also writes the report (`out/w57/T474-verify/report.txt`); T473 had 69857eac plus 8 uncommitted files and a failed device run (`out/w57/T473/run1.log`), so a fresh Opus implementer continues in the same worktree (scratch `out/w57/T473b/`, emulator `dystopo35-T473`, console 5570, host 8696); a Haiku chore restarts the live viewer. Scratch under `out/w57/<Tnn>/`; merge messages under `out/w57/merge/`.
- **T473 is verified by the single verifier**; from T475 the two-step way once T474 merges; measure on T475 and T476 with `tools/agent-cost.py`, then remove this PC's stopgap `CLAUDE_CODE_SUBAGENT_PROMPT_CACHE_TTL=1h` from the untracked `.claude/settings.local.json`.
- **Panorama camera:** proposal 0083 written (bad0cca7, Fable, from a Sonnet prior-art survey in `out/w57/pano-survey-1.md`); its critic's review (Fable): `docs/design/proposals/0083-critic-review.md`, revised on all 12 objections (f00c5e06: CameraX to 1.5.3 as step 0a); the owner's nine items (the proposal's Open items) are being asked; then the ADR; what humans see waits on the owner (the proposal lists the open items).
- **Bike weights:** the survey is the finding `docs/findings/2026-12-11-bike-weights-survey.md` (a836cca7); the idea's Plan waits for the owner to wake the weights (setting and profile change are theirs).
- The live viewer runs on 8765 (PID in `out/coordinator-pids.txt`). Wave 56 is closed (v0.1.56-alpha, record `docs/tasks/wave-56.md`); no hold on `main`; held branches `T402`, `T412`.

## Next

1. **First in a fresh session:** the agents of the session of 2026-12-11 may have been stopped with it. Read `git ls-remote origin 'task/T47*' 'task/T48*'`, `git worktree list` and each worktree's `git status` and log (`~/Documents/src/dystopo-wt/T473`, `T474`, `T482`, `T483`), and `ls docs/design/proposals/` for the 0083 critic's review. A pushed branch with its report missing gets a verifier that also writes the report from the branch's commits; an unpushed worktree gets a fresh implementer briefed to continue from its commits (never delete it unread); a missing review means relaunching the critic. Stop any leftover emulator only by serial (`dystopo35-T473`, console 5570).
2. As each implementer reports: a verifier (T473 single, Sonnet; T482, T483 Haiku on their Checks; T474 Haiku on its Checks plus a read of the ADR), then the merge sequence. Gradle lane after T473: T475, T476, T484, T477, T470, T478, T479, T485, T480 (one at a time); T481 after T474 merges.
3. Proposal 0083: its critic's review is in (1 blocking: the CameraX version ground; 6 serious); revise the proposal for every objection (an Opus or Fable writer, the review's path in its brief), then the `adr` skill; the owner's open items (the look over the camera, fill or fit, the button) go to the owner by multiple choice.
4. The wave's close: sweep (T481's known-red file in force if merged), release, brainstorm offer.
5. Later: the a11y baseline is pruned by T483; on the first PC the chores in `git show d0d3487a:docs/HANDOFF.md` (Next 6) and wave 54's costs.

## For the owner

- **v0.1.56-alpha on your phone:** offline maps update themselves on opening, the long bike route in your large area (T472), the volume-key zoom. Still open from v0.1.55: an interrupted download resumes with nothing fetched twice.
- **After T477 ships:** a read of the pressure warning on your phone (it should say which clock and stop repeating).
- **Strings to adjust:** T471's and T443d's, in their log entries (2026-12-08 and 2026-12-09).
- **Idea Questions:** `node .claude/hooks/queue-list.js ideas`, rows marked `question`.
- **This PC's startup budget** (a chore, `dorje-pc`) needs the PC otherwise idle for about an hour; wave 57's close reads `startup` red without it: say when. Still open: the tile-host letter, the flight's diagnostic report, wireless adb.

## Open findings

- `docs/findings/2026-10-26-routing-graph-build-runs-out-of-memory-on-the-phone.md` (background CPU items; T473 touches the build's notification, not its memory).
- `docs/findings/2026-12-05-closing-sweep-on-the-second-pc.md`, `docs/findings/2026-12-05-sky-agree-flying-spread-over-tolerance-at-one-zoom.md` (T481's first known-red entry), `docs/findings/2026-12-07-emulator-faults-at-the-wave-55-close-sweep.md`.
- `docs/findings/2026-12-11-bike-weights-survey.md` (new); the rest: `node .claude/hooks/queue-list.js findings --status open`.
