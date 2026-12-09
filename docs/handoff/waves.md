# Waves

Updated: 2026-12-09, at commit f7211772, by the main session in the main checkout
Summary: active; the waves of the board, `docs/TASKS.md`, run by the wave skill
Resume: `docs/reference/machines.md` (the second PC, label `dorje-pc`, 48 GB), the `wave` and `brief` skills, the board `docs/TASKS.md` (Wave 56, Queued for later waves, the carried map-data section), the last closed wave's record `docs/tasks/wave-55.md`.
Waiting: whether a chore may delete the stray folder `survey-label-stability`; the long bike route and v0.1.55 on your phone; an idle hour for this PC's startup budget (For the owner, below)

## Now

- **Wave 56 is 6 of 7 merged:** T468, T472, T469 (1430ab35), T471 (4d3330da), T444c (2368ff4f), T443c (24bbc455; its age rule for unversioned direct-mode vector is a follow-up in its Status line, not T443d's). T443c and T444c fully cleaned (branches, worktrees, AVDs). Account: the owner's, the second PC.
- **T443d** is pushed (`task/T443d`, head 0ab800e4 on ca89f673) and with its Sonnet verifier (AVD `dystopo35-T443dv`; brief `~/AppData/Local/Temp/w56/T443d-verify-brief.txt`, report to `w56/T443d-verify/report.txt`). It judges three things: whether every opening after a process kill posts an "Updating" notification for a walk that fetches nothing (FIX if a small in-Owns change hides it); the report's `check` counts against main's 8080; four behaviour changes the implementer made from its device run. Implementer's report, with every new string: `w56/T443d/handover.txt` (not tracked).
- This PC: emulators pass a 12 GB guard (`-PrivateLimitGB 12`); after a guard stop or a reboot, stale `multiinstance.lock` / `hardware-qemu.ini.lock` in the AVD folder block the next boot until deleted. `verify-task.ps1`: pass `-Out` explicitly; its worktree is always `<root>/<Task>-verify`. A debug build defaults to the live server on 8765: verifiers point the app at their own server first (one pulled about 800 tiles from 8765 by accident). `test-hooks.js` can hit its 900 s ceiling inside `check` under load: rerun it alone once.
- Meter: the 7-day read 83% at T443d's verify against the hold of 97 (resets 2026-12-10, 21:00 Denver), mostly other projects' agents; allowance about 15.5 points; no 5-hour meter shown. The live viewer is wanted on 8765 (`out/coordinator-pids.txt`; it runs inside a Gradle daemon). Live held branches: `T402`, `T412`.

## Next

1. T443d: on the verifier's MERGE, the merge sequence (the entry from `w56/T443d/handover.txt` and the verifier's report), then a Haiku cleanup (worktree `T443d`, and `T443d-verify` if left; AVDs `dystopo35-T443d`, `dystopo35-T443dv`). On FIX, a Sonnet fix-up on the branch, then a delta verifier. A fresh session with no verifier running and no report relaunches the verifier from its brief.
2. Close (`wave` skill, Close the wave): README status, the closing sweep (watch `area-routes` for T472, `two-maps` for the 12 GB guard, T468's `features-sky` on device, the "On foot ›" contrast on `activity-picker` seen once in T444c's first verify), then the release.
3. Triage (the scan): an ADR prediction dated 2026-12-01 has no Outcome line.
4. On the owner's yes: a chore deletes the folder `dystopo-wt/survey-label-stability` (not a registered worktree; the classifier refused it unasked; branch `survey/label-stability` is the owner's) [no-check: sibling folder].
5. Later: on the first PC the chores in `git show d0d3487a:docs/HANDOFF.md` (Next 6) and wave 54's costs.

## For the owner

- **The long bike route in your large area**, on the wave's release (T472).
- **v0.1.55-alpha on your phone:** an area download interrupted (kill the app, airplane mode) resumes with nothing fetched twice. Still open: v0.1.54's Main roads only, and search in a place browsed but not downloaded.
- **Strings to adjust:** T471's ("Volume keys zoom the map", off by default) in its log entry; T443d's two Storage rows, the days-left line, the notification and two help texts, in its log entry once merged.
- **44 idea Questions**: `node .claude/hooks/queue-list.js ideas`, rows marked `question`; none blocks wave 56.
- **This PC's startup budget** (a chore, `dorje-pc`) needs the PC otherwise idle for about an hour before wave 56's close: say when. Still open: the tile-host letter, the flight's diagnostic report, wireless adb.

## Open findings

- `docs/findings/2026-10-26-routing-graph-build-runs-out-of-memory-on-the-phone.md` (T472 built its core, Addendum; the background CPU items stay open).
- `docs/findings/2026-12-07-emulator-faults-at-the-wave-55-close-sweep.md` (crashes at launch before the restart; a clean boot after it).
- `docs/findings/2026-12-07-sky-view-names-churn-on-pan-and-a-stable-rule.md` (the stable naming rule; feeds the research idea's build Plan).
- `docs/findings/2026-12-05-closing-sweep-on-the-second-pc.md` (resolve once this PC is budgeted) and `docs/findings/2026-12-05-sky-agree-flying-spread-over-tolerance-at-one-zoom.md`.
- Also open: `docs/findings/2026-11-08-airport-gate-walking-routing.md`, and the `open` rows of `docs/findings/README.md`. The cold-start updater finding (2026-12-02) is fixed by T440 and waits to be marked resolved.
