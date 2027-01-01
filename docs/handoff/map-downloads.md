# Map downloads

Updated: 2026-12-31, at commit 4c950d9df, by D62 (main session, first checkout)
Summary: active; ADR 0089's map downloads; wave 62's sweep is green by a rerun and a ruling, hand checks run, then v0.1.62-alpha
Resume: ADR 0089, `docs/reference/machines.md`, the `wave`, `sweep` and `release` skills, wave 62 in `docs/TASKS.md` (its plan: `docs/tasks/wave-61.md`); on the first PC first `out/wave61-state.md` (gitignored, serves wave 62 too; read its last lines first)

## Now

- T635 and T636 are merged. The counted rerun (`out/sweep-20261231-w62-rerun`, 4c950d9df) and the quiet repeats count as green; `startup`'s three stages are ruled by hand (the log entry of 2026-12-31). `hold/main` stands (D62's), kept through the release.
- In flight, a Sonnet agent, no code: the update from v0.1.60 (`out/sweep-20261231-w62-from60`), what `packs-rebuilt` proves, a two-phone run with v0.1.61 beside it, and the finding of a route build with 0 pieces. `nav-landscape`, `summit-log` and `edit-shape` were green in the rerun.

## Next

1. Read that agent's report. A red of the app is mended first; a step's or the machine's goes to Later.
2. Release v0.1.62-alpha (`release` skill). Notes: the Status lines of T586, T587, T587b and wave 62's tasks. The release sweep folder is the closing sweep's, with the rerun named.
3. The close (`wave` skill): the records, `tools/startup-judged.json`, the reds traced to their tasks (none to the app), the update from the base (Hatchery `main` 8ff857e held both carry-backs), T595's follow-ups carried back, the brainstorm offer. T608 (another session's) stays off `main` until the alpha is out.
4. Wave 63 is preplanned on the board (T604 with T623, T624 to T634); before launch: the alpha's bugs, each entry re-read, the surveys, the critic, the checks in the board's Later that were made weaker. Triage (the scan): predictions are due since 2026-12-01 (`docs/ideas/2026-12-11-adr-predictions-due-checklist.md`).

## For the owner

- To show at the alpha: the first-start card ("Downloading your first map", "Importing your first map", what it says after a failure); T574's default detail (about 100 MB against 9 MB around Rainier); the new strings; a tap waits its turn, a cancel stays until a tap, map tiles once viewed below z8 over an area are no longer kept for good; T619: closer sizes, a download that ends at the budget.
- To be told when no emulator runs: they want to update a screen recorder whose file the emulators hold.
- To send when they like: the letter to the map host (`docs/operator/2026-12-22-send-the-letter-to-the-map-host.md`); no bulk read of its planet file until it answers.
- Issue #39 stays open until a long route build has run on their phone. `stash@{0}` is theirs to drop. `task/T412` and `task/T402` stay unmerged on purpose.

## Open findings

- `docs/findings/2026-12-29-a-route-build-with-0-pieces-after-a-whole-refresh.md`: a step before the release if there is room.
- `docs/findings/2026-12-29-the-download-percent-stood-still-for-24-s.md`: a second red of `list-opens` is looked at in the app, not in the limit.
- Wave 63: `docs/findings/2026-12-31-the-start-is-slower-in-three-stages.md`, `docs/findings/2026-12-29-no-tile-was-answered-for-11-s-after-a-cold-start-offline.md`, `docs/findings/2026-12-29-contour-lines-vanish-along-a-kept-trip-without-elevation.md`, `docs/findings/2026-12-27-a-route-card-can-keep-a-preparing-line-with-nothing-at-work.md`.
