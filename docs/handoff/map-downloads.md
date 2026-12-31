# Map downloads

Updated: 2026-12-31, at commit 022a5e9a9, by D62 (main session, first checkout)
Summary: active; ADR 0089's map downloads; wave 62's closing sweep is red, two fixes in flight, then v0.1.62-alpha
Resume: ADR 0089, `docs/reference/machines.md`, `docs/reference/verifying-a-task.md` (first section), the `wave`, `sweep` and `release` skills, wave 62 in `docs/TASKS.md` (its plan: `docs/tasks/wave-61.md`); on the first PC first `out/wave61-state.md` (gitignored, serves wave 62 too; read its last lines first)

## Now

- Every task of wave 62 is merged. The whole closing sweep (`out/sweep-20261230-w62`, commit 022a5e9a9) ended product-red: `check`, `startup`, `areas`, `features-routes`, `upgrade`. The rest is green, `pieces-plan` and `joined` included; its sheets are read and hold nothing back. `hold/main` stands (D62's), kept through the release.
- `task/T635` (766360ff9, pushed; `features-routes`, `upgrade`), in flight: both reds are the sweep tools' fault, no map lost or damaged by the app was found. A phone cut off lost the list of the maps set aside; `packs-full` left 233 MB free. Mended; not yet reported: both parts whole on its head, and CI.
- `task/T636` (4e97023f4, not pushed; `areas`, `check`), in flight: `refresh-difference` and the unit test `AreaStandingTest` read as the step's and the test's fault; it has commits for those and for `list-states` (Remove said 4.6 MB and freed 4.3 MB), whose cause it has not reported. It touches app code (`AreaStanding.kt`, the timer as a parameter).
- `startup`, ruled by hand, no blocker: `packs` 180 ms of 130, `tiles` 102 of 78, `pending` 52 of 43; for wave 63 (the board's Later).

## Next

1. Take the reports of T635 and T636 (a session that lost the agents finds the work in the two worktrees). Each gets a runner and a judge, then the merge sequence; the hold is lifted for each push of `main` and set again.
2. The counted rerun on the new `main`: `python -I tools/sweep-parts.py --range 022a5e9a9..<main> --red check,startup,areas,features-routes,upgrade --rerun-of out/sweep-20261230-w62` gives the command. The areas steps need `out/areas-cache` (`python -I tools/areas-cache.py check`).
3. By hand: the update from v0.1.60, a graph rebuild on a device, a two-phone run (`tools/android-two-phones.py`, 21 GB free), `nav-landscape`, `summit-log`, the checks in the board's Later that were made weaker, and `edit-shape`.
4. Release v0.1.62-alpha (`release` skill). Notes: the Status lines of T586, T587, T587b and wave 62's tasks.
5. The close (`wave` skill): the records, `tools/startup-judged.json`, the reds traced to their tasks, the update from the base (Hatchery `main` 8ff857e held both carry-backs), T595's follow-ups carried back, the brainstorm offer. T608 (another session's) stays off `main` until the alpha is out.
6. Wave 63 is preplanned on the board (T604 with T623, T624 to T634); before launch: the alpha's bugs, each entry re-read, the surveys, the critic. Triage (the scan): predictions are due since 2026-12-01 (`docs/ideas/2026-12-11-adr-predictions-due-checklist.md`).

## For the owner

- To show at the alpha: the first-start card ("Downloading your first map", "Importing your first map", what it says after a failure); T574's default detail (about 100 MB against 9 MB around Rainier); the new strings; a tap waits its turn, a cancel stays until a tap, map tiles once viewed below z8 over an area are no longer kept for good; T619: closer sizes, a download that ends at the budget.
- To be told when no emulator runs: they want to update a screen recorder whose file the emulators hold.
- To send when they like: the letter to the map host (`docs/operator/2026-12-22-send-the-letter-to-the-map-host.md`); no bulk read of its planet file until it answers.
- Issue #39 stays open until a long route build has run on their phone. `stash@{0}` is theirs to drop. `task/T412` and `task/T402` stay unmerged on purpose.

## Open findings

- `docs/findings/2026-12-29-a-route-build-with-0-pieces-after-a-whole-refresh.md`: a step before the release if there is room.
- `docs/findings/2026-12-29-the-download-percent-stood-still-for-24-s.md`: a second red of `list-opens` is looked at in the app, not in the limit.
- Wave 63: `docs/findings/2026-12-29-no-tile-was-answered-for-11-s-after-a-cold-start-offline.md`, `docs/findings/2026-12-29-contour-lines-vanish-along-a-kept-trip-without-elevation.md`, `docs/findings/2026-12-27-a-route-card-can-keep-a-preparing-line-with-nothing-at-work.md`.
