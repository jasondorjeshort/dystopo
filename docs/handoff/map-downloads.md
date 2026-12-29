# Map downloads

Updated: 2026-12-29, at commit 6869bb501, by D62 (main session, first checkout)
Summary: active; the map download design of ADR 0089; wave 62 builds the rest and ships as v0.1.62-alpha
Resume: ADR 0089, `docs/reference/machines.md`, `docs/reference/verifying-a-task.md` (first section), the `wave` skill, wave 62 in `docs/TASKS.md` (its plan: `docs/tasks/wave-61.md`); on the first PC first `out/wave61-state.md` (gitignored, serves wave 62 too: commands, reviews, agents; read its last lines first)

## Now

- **T586** (maps from another phone): 257d845fb on `task/T586`, CI green. Its two-phone run went red on 2026-12-29: the transfer was whole, then the receiving phone, offline, did not finish drawing (three contour tiles timed out). An implementer looks for the cause, fixes it and repeats the run; then a judge reads the change since ea8e4d1c9, the JSON and the frames.
- **T621** (a pinned map for the sweep's server): ca2962266 on `task/T621`, CI green, judged "merge with notes"; a small fix round runs. Not merged before two things: the origin of three groups of elevation tiles outside the boxes of `areas.json` is traced, and `clear-restart` (red once, one file the index lacks) has passed three repeats. Until it lands the areas steps are red on every build ("failed 4: the network stopped answering"); it is not the app.
- **T622** (the Panorama's "List view" button goes; the owner): 89e190550 on `task/T622`, CI green; a verifier runs its steps on one emulator.
- **T620** (routes and search wait for a large unfinished area): 71e1355ed on `task/T620`, CI green; a judge reads it. Its device run (step `whole-blocks`) needs T621 merged. New string to show: "Checking the downloaded area here...".
- **T587** (packs become areas) and **T583b** (a refresh fetches only what changed): being built on their branches, code and CI only.
- No code on `main` since 7b1b0867f (T585, T618, T619 merged); no hold. The weekly meter read 60 % on 2026-12-29 (resets Dec 31, 21:00).

## Next

1. T586: the fix round's report, a judge, the merge, log, cleanup. The pair needs 21 GB free (load gate at 15 GB); on this PC `JAVA_HOME` is `C:\Program Files\Java\jdk-21`.
2. T621: the fix round, `clear-restart` three times by a runner, the judge on the delta, the merge; then the set is copied into the main checkout before the worktree goes (the command: `out/wave61-state.md`). Before any areas step or the sweep.
3. T622: the verifier's report, the merge.
4. T620: the judge, the device run after T621's merge, the merge; then T587 (a single verifier, a kill and a restart watched) and T583b, then T589 to T591 and T578e (T583b and T578e may be dropped if late). Two heavy lanes are the ceiling.
5. The closing sweep, whole, and v0.1.62-alpha. It adds: the update from v0.1.60, a graph rebuild on a device, a two-phone run, nav-landscape, summit-log, the checks in the board's Later that were made weaker, and `edit-shape` (T619's last fixes ran on the implementer's emulator only). `pieces-plan` was red in both whole `areas` runs (an idea of 2026-12-28); `startup` can be red by `tiles` alone.
6. At the close: the update from the base (Hatchery `main` 8ff857e held both carry-backs) and T595's follow-ups carried back. T608 (another session's) stays off `main` until v0.1.62-alpha.
7. Wave 63: the bugs (the ideas of 2026-12-26 to 2026-12-29, the route card's two gaps), the owner's two choices below and T604. Triage (the scan): predictions are due since 2026-12-01 (`docs/ideas/2026-12-11-adr-predictions-due-checklist.md`).

## For the owner

- Nothing blocks. Chosen on 2026-12-29, for wave 63: a changed shape fetches only the new ground (`docs/ideas/2026-12-29-an-edit-of-the-shape-renews-map-tiles-old-by-age.md`), and an area shows its map data's date (`docs/ideas/2026-12-29-an-area-can-show-how-old-its-map-data-is.md`).
- To send when they like: the letter to the map host (`docs/operator/2026-12-22-send-the-letter-to-the-map-host.md`, about 3 minutes); no bulk read of its planet file until it answers.
- Issue #39 stays open until a long route build has run on their phone. `stash@{0}` is theirs to drop. The branches `task/T412` and `task/T402` stay unmerged on purpose.
- To show at the alpha: T574's default detail (about 100 MB against 9 MB around Rainier) and frames, the new strings, and what the loop changes (a tap waits its turn; a cancel stays until a tap; map tiles once viewed below z8 over an area are no longer kept for good); T619: closer sizes, and a download that ends at the budget; T622: the button is gone.

## Open findings

- `docs/findings/2026-12-05-sky-agree-flying-spread-over-tolerance-at-one-zoom.md`: T572d.
- `docs/findings/2026-12-22-the-app-gone-in-the-tours-quiet-wait.md`: the next tour that loses the app names the reason.
- `docs/findings/2026-12-25-the-app-did-not-answer-once-in-a-search-step.md`: waits for the sweep's boot check.
- `docs/findings/2026-12-27-a-route-card-can-keep-a-preparing-line-with-nothing-at-work.md`: wave 63.
- `docs/findings/2026-12-24-maplibre-stops-drawing-before-the-picture-is-whole.md`: cause unknown; not seen again.
