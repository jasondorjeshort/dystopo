# Map downloads

Updated: 2026-12-29, at commit 086907778, by D62 (main session, first checkout)
Summary: active; the map download design of ADR 0089; wave 62 builds the rest and ships as v0.1.62-alpha
Resume: ADR 0089, `docs/reference/machines.md`, `docs/reference/verifying-a-task.md` (first section), the `wave` skill, wave 62 in `docs/TASKS.md` (its plan: `docs/tasks/wave-61.md`); on the first PC first `out/wave61-state.md` (gitignored, serves wave 62 too: commands, reviews, agents; read its last lines first)

## Now

- **T586** (maps from another phone): fdce47fc7 on `task/T586`, CI green, being judged by reading. Its two-phone run went red on 2026-12-29: the transfer was whole, then the receiving phone, offline, did not finish drawing. Likely cause: MapLibre gives up on our own loopback server after 10 s and never asks for that tile again (older than the branch); it waits 120 s now. Not shown on a device yet: the pair runs next.
- **T621** (a pinned map for the sweep's server) is merged: ecaab2081. An areas step needs the set `out/areas-cache` in the main checkout (`python -I tools/areas-cache.py check` says whether it is there).
- **T622** (the Panorama's "List view" button goes; the owner) is merged: 3e56d8923; its frames were sent to the owner.
- **T620** (routes and search wait for a large unfinished area): a3b6dff99 on `task/T620`, CI green, judged "ready for the device run" at 71e1355ed; its implementer takes in `main` and runs its steps on an emulator. New string to show: "Checking the downloaded area here...".
- **T587** (packs become areas): 719ac7213 on `task/T587`, CI green, reviewed: FIX. **The delete of a file does not ask whether the blocks are synced to the disk; T585, on `main` and in no release, has the same line, so v0.1.62-alpha does not ship without this fix.** A fix round runs; then the same review of the change, then its device run (the `upgrade` part from v0.1.61-alpha).
- **T583b** (a refresh fetches only what changed): being built on `task/T583b`, code and CI only.
- Code on `main` since v0.1.61-alpha: T585, T618, T619, T621, T622; no hold. The weekly meter read 60 % on 2026-12-29 (resets Dec 31, 21:00).

## Next

1. T586: the fix round's report, a judge, the merge, log, cleanup. The pair needs 21 GB free (load gate at 15 GB); on this PC `JAVA_HOME` is `C:\Program Files\Java\jdk-21`.
2. T620: the device run, an independent repeat of its steps (`tools/areas-scenario.ps1`), the judge on the change since 71e1355ed with the JSON and the frames, the merge.
3. T587: the fix round, the review, the device run by a single verifier (a kill and a restart watched), the merge; then T583b, then T589 to T591 and T578e (T583b and T578e may be dropped if late). Emulators in this order: T620, T586's pair, T587.
4. The closing sweep, whole, and v0.1.62-alpha. It adds: the update from v0.1.60, a graph rebuild on a device, a two-phone run, nav-landscape, summit-log, the checks in the board's Later that were made weaker, and `edit-shape` (T619's last fixes ran on the implementer's emulator only). `pieces-plan` was red in both whole `areas` runs (an idea of 2026-12-28); `startup` can be red by `tiles` alone.
5. At the close: the update from the base (Hatchery `main` 8ff857e held both carry-backs) and T595's follow-ups carried back. T608 (another session's) stays off `main` until v0.1.62-alpha.
6. Wave 63: the bugs (the ideas of 2026-12-26 to 2026-12-29, the route card's two gaps), the owner's two choices below, T604 and T623 (both in `SkyGround.kt`). Triage (the scan): predictions are due since 2026-12-01 (`docs/ideas/2026-12-11-adr-predictions-due-checklist.md`).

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
