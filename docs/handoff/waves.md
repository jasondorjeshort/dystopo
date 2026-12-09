# Waves

Updated: 2026-12-09, at commit ca89f673, by the main session in the main checkout
Summary: active; the waves of the board, `docs/TASKS.md`, run by the wave skill
Resume: `docs/reference/machines.md` (the second PC, label `dorje-pc`, 48 GB), the `wave` and `brief` skills, the board `docs/TASKS.md` (Wave 56, Queued for later waves, the carried map-data section), the last closed wave's record `docs/tasks/wave-55.md`.
Waiting: the long bike route and v0.1.55 on your phone, and an idle hour for this PC's startup budget (For the owner, below)

## Now

- **Wave 56 is 6 of 7 merged:** T468, T472, T469 (1430ab35), T471 (4d3330da), T444c (2368ff4f), T443c (24bbc455; its age rule for unversioned direct-mode vector is a follow-up in its Status line, not T443d's). **T443d** is pushed (`task/T443d`, head 0ab800e4 on ca89f673) and with its Sonnet verifier (AVD `dystopo35-T443dv`, 5582/8708; brief `w56/T443d-verify-brief.txt`, report to `w56/T443d-verify/report.txt`); the verifier judges whether every opening after a process kill posts an "Updating" notification for a walk that fetches nothing (the report's follow-up; a FIX if a small in-Owns change hides it). Implementer's report: `w56/T443d/handover.txt`, with every new string. T443c and T444c fully cleaned. Account: the owner's, the second PC.
- Emulators on this PC: pass a 12 GB guard (`-PrivateLimitGB 12`; `verify-task.ps1` takes no `-EmuLimitGB`). After a guard stop, a stale `multiinstance.lock` in the AVD folder blocks the next boot until deleted. A verify's `-KeepEmulator` keeps nothing under `-Mapped` (the sweep boots and stops its own).
- `test-hooks.js` passes on `main` alone (1633 passed, 0 failed, about 7 min) but hit its 900 s ceiling twice inside T471's verify `check` beside a sweep: a verifier may use `check -x toolsTest` plus the implementer's full `check` on the same head, and say so.
- Left: T443d (verifying). The v0.1.55 debug APK is in `out/apk/` (gitignored). Allowance about 15.5 points; the 7-day meter read 18% at launch, 75% late on 2026-12-08 and 77% early on 2026-12-09 78% after the reboot and 83% at T443d's verify, mostly other projects' agents (resets 2026-12-10, 21:00 Denver); no 5-hour meter is shown. The live viewer runs on 8765 (`out/coordinator-pids.txt`). Queued for later waves (board): T470 Settings as a screen (high); wildfire, smoke and weather (medium-high); stable peak names after T470. Live held branches: `T402`, `T412`.

## Next

1. T443d: on the verifier's MERGE the merge sequence and a Haiku cleanup. A fresh session with no verifier running and no report relaunches the verifier from its brief. Cleanup: worktree `T443d` (and `T443d-verify` if left), AVDs `dystopo35-T443d`, `dystopo35-T443dv`.
2. Close (`wave` skill, Close the wave): README status, then the closing sweep.
3. The closing sweep: watch `area-routes` (T472), `two-maps` (12 GB guard twice in T469's verify), and confirm T468's `features-sky` on device; then the release.
4. Triage (the scan): an ADR prediction dated 2026-12-01 has no Outcome line.
5. Ask the owner first (the classifier refused it in a chore): delete the folder `dystopo-wt/survey-label-stability` (not a registered worktree; branch `survey/label-stability` is the owner's to delete) [no-check: sibling folder].
6. Later: on the first PC the chores in `git show d0d3487a:docs/HANDOFF.md` (Next 6) and wave 54's costs.

## For the owner

- **The long bike route in your large area**, on the wave's release (T472).
- **v0.1.55-alpha on your phone:** an area download interrupted (kill the app, airplane mode) resumes with nothing fetched twice. Still open: v0.1.54's Main roads only, and search in a place browsed but not downloaded.
- **T471's strings** ("Volume keys zoom the map", off by default) are in its log entry for you to adjust; the glove idea's larger-buttons half is an open Question.
- **44 idea Questions**: `node .claude/hooks/queue-list.js ideas`, rows marked `question`; none blocks wave 56.
- **This PC's startup budget** (a chore, `dorje-pc`) needs the PC otherwise idle for about an hour before wave 56's close: say when. Still open: the tile-host letter, the flight's diagnostic report, wireless adb.

## Open findings

- `docs/findings/2026-10-26-routing-graph-build-runs-out-of-memory-on-the-phone.md` (T472 built its core, Addendum; the background CPU items stay open).
- `docs/findings/2026-12-07-emulator-faults-at-the-wave-55-close-sweep.md` (crashes at launch before the restart; a clean boot after it).
- `docs/findings/2026-12-07-sky-view-names-churn-on-pan-and-a-stable-rule.md` (the stable naming rule; feeds the research idea's build Plan).
- `docs/findings/2026-12-05-closing-sweep-on-the-second-pc.md` (resolve once this PC is budgeted) and `docs/findings/2026-12-05-sky-agree-flying-spread-over-tolerance-at-one-zoom.md`.
- Also open: `docs/findings/2026-11-08-airport-gate-walking-routing.md`, and the `open` rows of `docs/findings/README.md`. The cold-start updater finding (2026-12-02) is fixed by T440 and waits to be marked resolved.
