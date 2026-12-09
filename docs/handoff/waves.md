# Waves

Updated: 2026-12-08, at commit 4b8a074e, by the main session in the main checkout
Summary: active; the waves of the board, `docs/TASKS.md`, run by the wave skill
Resume: `docs/reference/machines.md` (the second PC, label `dorje-pc`, 48 GB), the `wave` and `brief` skills, the board `docs/TASKS.md` (Wave 56, Queued for later waves, the carried map-data section), the last closed wave's record `docs/tasks/wave-55.md`.
Waiting: the long bike route and v0.1.55 on your phone, and an idle hour for this PC's startup budget (For the owner, below)

## Now

- **Wave 56 is 2 of 7 merged:** T468, T472 (5d36be5d). **T469** (`task/T469` at e6ad470d, rebased on f65d0f8e) is with its Sonnet verifier, no verdict yet. The implementer's report, which becomes the merge body, is at `~/AppData/Local/Temp/w56/T469-verify/report.txt` (not tracked); the implementer's worktree `dystopo-wt/T469` stays until the merge. Account: the owner's, the second PC.
- Emulators on this PC after the restart: boots are clean; pass a 12 GB guard on routing-heavy runs (`-PrivateLimitGB 12`, the sweep's `-EmuLimitGB 12`). After a guard stop, a stale `multiinstance.lock` in the AVD folder blocks the next boot (exit code 1) until deleted (T472's log entry).
- Left, in series, one Gradle-using agent at a time: T471, then the store lane T444c, T443c, T443d. The v0.1.55 debug APK for T444c's downgrade run is built (`out/apk/`, gitignored). Allowance about 15.5 points; the 7-day meter read 18% at launch and 69% late on 2026-12-08, mostly other projects' agents (resets 2026-12-10, 21:00 Denver); no 5-hour meter is shown. A live viewer on 8765 is wanted.
- **Queued for later waves** (board section): T470, Settings as a screen (high); wildfire, smoke and weather, a first pass (medium-high). Plan-ready, after T470: stable peak names with the Fewer / Normal / More setting (`docs/ideas/2026-12-02-research-a-better-rule-for-which-names-the-sky-views-show.md`). Live task branches besides T469: the older held `T402` and `T412`.

## Next

1. T469: on MERGE, the merge sequence, then resolve the finding of 2026-11-29 with its remainders as Later lines (Liberty Cap's 13.5% against 15%, the server path's credit list, the second "Mount Rainier" node still listed from Columbia Crest). A fresh session without the verifier's verdict launches a new Sonnet verifier on e6ad470d with that report. Then a Haiku chore cleans T469.
2. T471's implementer (Opus), its verifier (Sonnet), the merge; then T444c, T443c, T443d the same way.
3. The closing sweep watches `area-routes` (T472's Status line) and confirms T468's `features-sky` on device.
4. Triage (the scan): an ADR prediction dated 2026-12-01 has no Outcome line.
5. A chore at the next cleanup: delete the folder `dystopo-wt/survey-label-stability` (not a registered worktree; branch `survey/label-stability` is the owner's to delete) [no-check: sibling folder].
6. Later: on the first PC the chores in `git show d0d3487a:docs/HANDOFF.md` (Next 6) and wave 54's costs.

## For the owner

- **The long bike route in your large area**, on the wave's release (T472).
- **v0.1.55-alpha on your phone:** an area download interrupted (kill the app, airplane mode) resumes with nothing fetched twice. Still open: v0.1.54's Main roads only, and search in a place browsed but not downloaded.
- **44 idea Questions** (42 from the 2026-12-07 triage): `node .claude/hooks/queue-list.js ideas`, rows marked `question`; none blocks wave 56.
- **This PC's startup budget** (a chore, `dorje-pc`) needs the PC otherwise idle for about an hour before wave 56's close: say when. Still open: the tile-host letter, the flight's diagnostic report, wireless adb.

## Open findings

- `docs/findings/2026-10-26-routing-graph-build-runs-out-of-memory-on-the-phone.md` (T472 built its core, Addendum; the background CPU items stay open).
- `docs/findings/2026-12-07-emulator-faults-at-the-wave-55-close-sweep.md` (crashes at launch before the restart; a clean boot after it).
- `docs/findings/2026-12-07-sky-view-names-churn-on-pan-and-a-stable-rule.md` (the stable naming rule; feeds the research idea's build Plan).
- `docs/findings/2026-12-05-closing-sweep-on-the-second-pc.md` (resolve once this PC is budgeted) and `docs/findings/2026-12-05-sky-agree-flying-spread-over-tolerance-at-one-zoom.md`.
- Also open: `docs/findings/2026-11-08-airport-gate-walking-routing.md`, and the `open` rows of `docs/findings/README.md`. The cold-start updater finding (2026-12-02) is fixed by T440 and waits to be marked resolved.
