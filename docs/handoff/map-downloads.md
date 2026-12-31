# Map downloads

Updated: 2026-12-30, at commit 8431d2ffb, by D62 (main session, first checkout)
Summary: active; the map download design of ADR 0089; wave 62 builds the rest and ships as v0.1.62-alpha
Resume: ADR 0089, `docs/reference/machines.md`, `docs/reference/verifying-a-task.md` (first section), the `wave` skill, wave 62 in `docs/TASKS.md` (its plan: `docs/tasks/wave-61.md`); on the first PC first `out/wave61-state.md` (gitignored, serves wave 62 too: commands, reviews, agents; read its last lines first)

## Now

- **T590b** (`task/T590b`, 90b0f89a5, CI green, diff read and mended): the first-start card stays after a failure; it has the emulator now for `first-run` and three frames.
- **T591** (`task/T591`, 059b30367, CI green): the tools and docs are written; its device runs come after T590b.
- Code on `main` since v0.1.61-alpha: T578e, T583b, T585, T586, T587, T587b, T589, T590, T618, T619, T620, T621, T622; no hold. The weekly meter read 66 % (resets Dec 31, 21:00; hold 97).

## Next

1. T590b: its device report, a small check, `main` taken in, the merge.
2. T591: `two-maps` whole and `a11y` at both text sizes on the emulator, `main` taken in, the time limit of `two-maps` in `tools/sweep.ps1` raised by that run (1500 s now; it took 1700 and 2063 s), a judge, the merge; the board's stale lines it lists are struck.
3. The closing sweep, whole, and v0.1.62-alpha. It adds: the update from v0.1.60, a graph rebuild on a device, a two-phone run (`tools/android-two-phones.py`, 21 GB free), nav-landscape, summit-log, the checks in the board's Later that were made weaker, and `edit-shape`. The areas steps need `out/areas-cache` (`python -I tools/areas-cache.py check`). `pieces-plan` was red in both whole `areas` runs; T578e mended a race in it, not run on a device since; `startup` can be red by `tiles` alone. The release notes' lines are in the Status lines of T586, T587 and T587b.
4. At the close: the update from the base (Hatchery `main` 8ff857e held both carry-backs) and T595's follow-ups carried back. T608 (another session's) stays off `main` until v0.1.62-alpha.
5. Wave 63 is preplanned on the board (its section in `docs/TASKS.md`: T604 with T623, T624 to T634); before launch: the bugs of v0.1.62-alpha, each entry re-read, the surveys, the critic. Triage (the scan): predictions are due since 2026-12-01 (`docs/ideas/2026-12-11-adr-predictions-due-checklist.md`).

## For the owner

- Approved on 2026-12-30, for this release: while the first map downloads, the first-start card is titled "Downloading your first map" and hides "Download the map around me" with its line; both come back after a failure. In T590; its frames are owed to them. T589's frames were sent. Added by the coordinator, to show with them: "Importing your first map" during an Import, and the card stays after a failure and says why.
- Answered on 2026-12-29: "Download from a link" goes; the server's ready-made maps stay until named, shareable areas replace them: `docs/ideas/2026-12-29-an-area-can-be-shared-by-name-from-a-server-or-a-person.md`.
- Chosen on 2026-12-29, for wave 63: `docs/ideas/2026-12-29-an-edit-of-the-shape-renews-map-tiles-old-by-age.md` and `docs/ideas/2026-12-29-an-area-can-show-how-old-its-map-data-is.md`.
- To send when they like: the letter to the map host (`docs/operator/2026-12-22-send-the-letter-to-the-map-host.md`); no bulk read of its planet file until it answers.
- Issue #39 stays open until a long route build has run on their phone. `stash@{0}` is theirs to drop. `task/T412` and `task/T402` stay unmerged on purpose.
- To show at the alpha: T574's default detail (about 100 MB against 9 MB around Rainier), the new strings, and what the loop changes (a tap waits its turn; a cancel stays until a tap; map tiles once viewed below z8 over an area are no longer kept for good); T619: closer sizes, and a download that ends at the budget.

## Open findings

- `docs/findings/2026-12-29-the-download-percent-stood-still-for-24-s.md`: a second red of `list-opens` is looked at in the app, not in the limit.
- `docs/findings/2026-12-29-a-route-build-with-0-pieces-after-a-whole-refresh.md`: a step before the release if there is room.
- `docs/findings/2026-12-29-no-tile-was-answered-for-11-s-after-a-cold-start-offline.md`, `docs/findings/2026-12-29-contour-lines-vanish-along-a-kept-trip-without-elevation.md`, `docs/findings/2026-12-27-a-route-card-can-keep-a-preparing-line-with-nothing-at-work.md`: wave 63.
- `docs/findings/2026-12-05-sky-agree-flying-spread-over-tolerance-at-one-zoom.md`: T572d.
- Seen again in the closing sweep or not: `docs/findings/2026-12-22-the-app-gone-in-the-tours-quiet-wait.md`, `docs/findings/2026-12-25-the-app-did-not-answer-once-in-a-search-step.md`, `docs/findings/2026-12-24-maplibre-stops-drawing-before-the-picture-is-whole.md`.
