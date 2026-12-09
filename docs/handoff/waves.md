# Waves

Updated: 2026-12-09, at commit b24d5e76, by the main session (D56) in the main checkout
Summary: active; the waves of the board, `docs/TASKS.md`, run by the wave skill
Resume: `docs/reference/machines.md` (the second PC, label `dorje-pc`, 48 GB), the `wave` and `brief` skills, the board `docs/TASKS.md` (Wave 56, Queued for later waves, the carried map-data section), the last closed wave's record `docs/tasks/wave-55.md`.
Waiting: whether a chore may delete the stray folder `survey-label-stability`; the long bike route and v0.1.55 on your phone; an idle hour for this PC's startup budget (For the owner, below)

## Now

- **Wave 56 is merged, 7 of 7:** T468, T472, T469 (1430ab35), T471 (4d3330da), T444c (2368ff4f), T443c (24bbc455), T443d (f101533f; logged b24d5e76; one FIX round for four a11y baseline lines, then a delta verifier's MERGE; its follow-ups, the zero-byte walk after a kill first, in its Status line). Every task branch, worktree and AVD of the wave is cleaned. Account: the owner's, the second PC.
- **The closing sweep runs** (Sonnet agent, from b24d5e76): `out/sweep-20261209-w56`, its log `out/sweep-20261209-w56.log`, the agent's report to `out/sweep-20261209-w56/report.txt`; `-EmuLimitGB 16` (wave 55's follow-up), `-Prev out/sweep-20261206-w55`, `-First` checked (missingCount 0). **A hold on `main` stands** (`hold/main` at 68866a10, set by this session): clear it when the summary is read and a red answered, or keep it through the release. This handoff commit waits locally until the hold lifts.
- This PC: emulators pass a 12 GB guard (`-PrivateLimitGB 12`); after a guard stop or a reboot, stale `multiinstance.lock` / `hardware-qemu.ini.lock` in the AVD folder block the next boot until deleted. `verify-task.ps1`: pass `-Out` explicitly; its worktree is always `<root>/<Task>-verify`. A debug build defaults to the live server on 8765: verifiers point the app at their own server first (one pulled about 800 tiles from 8765 by accident). `test-hooks.js` can hit its 900 s ceiling inside `check` under load: rerun it alone once.
- Meter: the 7-day read 91% at the sweep's launch against the hold of 97 (resets 2026-12-10, 21:00 Denver), mostly other projects' agents; the sweep and release about 2.5; no 5-hour meter shown. The live viewer is wanted on 8765 (`out/coordinator-pids.txt`; it runs inside a Gradle daemon). Live held branches: `T402`, `T412`.

## Next

1. The sweep's report: green, the release (`release` skill; README status there), keeping the hold through it; red, the gate after a fix (`wave` skill, Close step 3). Then write `tools/startup-judged.json` (`lastClose` 56; `startup` skips here, so `judged` stays), the wave's costs (`agent-cost.py`), the wave record chore and the brainstorm offer. A fresh session with no sweep agent running reads `out/sweep-20261209-w56/summary.json`, or relaunches the sweep if it never finished.
2. Known on the sweep: `features-sky`'s sky-agree Flying spread; the a11y baseline's 1 moved and 14 gone entries (a prune, T443d's Status line).
3. Triage (the scan): an ADR prediction dated 2026-12-01 has no Outcome line.
4. On the owner's yes: a chore deletes the folder `dystopo-wt/survey-label-stability` (not a registered worktree; the classifier refused it unasked; branch `survey/label-stability` is the owner's) [no-check: sibling folder].
5. Later: on the first PC the chores in `git show d0d3487a:docs/HANDOFF.md` (Next 6) and wave 54's costs.

## For the owner

- **The long bike route in your large area**, on the wave's release (T472).
- **v0.1.55-alpha on your phone:** an area download interrupted (kill the app, airplane mode) resumes with nothing fetched twice. Still open: v0.1.54's Main roads only, and search in a place browsed but not downloaded.
- **Strings to adjust:** T471's ("Volume keys zoom the map", off by default) in its log entry; T443d's two Storage rows, the days-left line, the notification and two help texts, in its log entry once merged.
- **44 idea Questions**: `node .claude/hooks/queue-list.js ideas`, rows marked `question`; none blocks wave 56.
- **This PC's startup budget** (a chore, `dorje-pc`) needs the PC otherwise idle for about an hour; wave 56's close skips `startup`, wave 57's reads red without it: say when. Still open: the tile-host letter, the flight's diagnostic report, wireless adb.

## Open findings

- `docs/findings/2026-10-26-routing-graph-build-runs-out-of-memory-on-the-phone.md` (T472 built its core, Addendum; the background CPU items stay open).
- `docs/findings/2026-12-07-emulator-faults-at-the-wave-55-close-sweep.md` (crashes at launch before the restart; a clean boot after it).
- `docs/findings/2026-12-07-sky-view-names-churn-on-pan-and-a-stable-rule.md` (the stable naming rule; feeds the research idea's build Plan).
- `docs/findings/2026-12-05-closing-sweep-on-the-second-pc.md` (resolve once this PC is budgeted) and `docs/findings/2026-12-05-sky-agree-flying-spread-over-tolerance-at-one-zoom.md`.
- Also open: `docs/findings/2026-11-08-airport-gate-walking-routing.md`, and the `open` rows of `docs/findings/README.md`. The cold-start updater finding (2026-12-02) is fixed by T440 and waits to be marked resolved.
