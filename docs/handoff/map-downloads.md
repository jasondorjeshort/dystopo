# Map downloads

Updated: 2026-12-29, at commit 0637003c3, by D62 (main session, first checkout)
Summary: active; the map download design of ADR 0089; wave 62 builds the rest and ships as v0.1.62-alpha
Resume: ADR 0089, `docs/reference/machines.md`, `docs/reference/verifying-a-task.md` (first section), the `wave` skill, wave 62 in `docs/TASKS.md` (its plan: `docs/tasks/wave-61.md`); on the first PC first `out/wave61-state.md` (gitignored: scripts, reviews, strings, agents; read its last lines first)

## Now

- **The block alpha is out: v0.1.61-alpha** (2026-12-28), and wave 61 ends with it: a wave has its alpha's number (the owner, 2026-12-29). Its checks and known faults: the log's entry of that day. Since then T585, T618 and T619 are merged (7b1b0867f, the last code on `main`), logged and cleaned up; no hold on `main`.
- **T586** (maps from another phone): 257d845fb on `task/T586`, CI green, judged by reading "merge once the device run is green"; the two-phone run waits for 16 GB on the load gate.
- **T621** (a pinned map for the sweep's server): being built on `task/T621` (e07aee48d pushed, not reported). Until it lands the areas steps are red on every build ("failed 4: the network stopped answering"): the public map's weekly version changed on 2026-12-29 at 04:42; it is not the app.
- The weekly meter read 59 % on 2026-12-29 (resets Dec 31, 21:00).

## Next

1. T586: an independent two-phone run of 257d845fb (`tools/android-two-phones.py`; the commands are in `out/wave61-state.md`; its APK is built first), the judge on its JSON and frames, then merge, log, cleanup.
2. T621's report, then a verification and the merge; before any areas step or the sweep.
3. T620 (routes and search wait for a large unfinished area): launch an implementer when a lane is free; two heavy lanes are the ceiling.
4. Then T583b, T587, T589 to T591 and T578e (T583b and T578e may be dropped if late).
5. The closing sweep, whole, and v0.1.62-alpha. It adds: the update from v0.1.60, a graph rebuild on a device, a two-phone run, nav-landscape, summit-log, the checks in the board's Later that were made weaker, and `edit-shape` (T619's last fixes ran on the implementer's emulator only). `pieces-plan` was red in both whole `areas` runs (an idea of 2026-12-28); `startup` can be red by `tiles` alone.
6. At the close: the update from the base (Hatchery `main` 8ff857e held both carry-backs) and T595's follow-ups carried back. T608 (another session's) stays off `main` until v0.1.62-alpha.
7. Wave 63: this wave's bugs (the ideas of 2026-12-26 to 2026-12-29, the route card's two gaps) and T604. The scan: predictions are due since 2026-12-01 (`docs/ideas/2026-12-11-adr-predictions-due-checklist.md`), the coordinator's to run.

## For the owner

- Nothing blocks. Answered on 2026-12-29: a changed shape does not renew map tiles that are only old (A in `docs/ideas/2026-12-29-an-edit-of-the-shape-renews-map-tiles-old-by-age.md`); to build in wave 63.
- To send when they like: the letter to the map host (`docs/operator/2026-12-22-send-the-letter-to-the-map-host.md`, about 3 minutes); no bulk read of its planet file until it answers.
- Issue #39 stays open until a long route build has run on their phone. `stash@{0}` is theirs to drop. The branches `task/T412` and `task/T402` stay unmerged on purpose.
- To show at the alpha: T574's default detail (about 100 MB against 9 MB around Rainier) and frames, the new strings, and what the loop changes (a tap waits its turn; a cancel stays until a tap; map tiles once viewed below z8 over an area are no longer kept for good); T619: closer sizes, and a download that ends at the budget.

## Open findings

- `docs/findings/2026-12-05-sky-agree-flying-spread-over-tolerance-at-one-zoom.md`: T572d.
- `docs/findings/2026-12-22-the-app-gone-in-the-tours-quiet-wait.md`: the next tour that loses the app names the reason.
- `docs/findings/2026-12-25-the-app-did-not-answer-once-in-a-search-step.md`: waits for the sweep's boot check.
- `docs/findings/2026-12-27-a-route-card-can-keep-a-preparing-line-with-nothing-at-work.md`: wave 63.
- `docs/findings/2026-12-24-maplibre-stops-drawing-before-the-picture-is-whole.md`: cause unknown; not seen again.
