# Map downloads

Updated: 2026-12-29 02:26, by D62 (D61 renamed, main session, first checkout)
Summary: active; the final map download design is ADR 0089; wave 61 builds it, one long wave with an alpha inside
Resume: ADR 0089, `docs/reference/machines.md`, `docs/reference/verifying-a-task.md` (first section), the `wave` skill, wave 61 in `docs/TASKS.md`; on the first PC first `out/wave61-state.md` (gitignored; its last section "RESUME HERE" holds scripts, APKs, reviews, strings, agents)

## Now

- **The block alpha is out: v0.1.61-alpha** (2026-12-28, main 8a49820a; `hold/main` is cleared). Its checks: the log's entry of that day. No kept tile was lost in any run.
- Known in it: "Routes: not built" for 1 to 2 s after the update with the network on; `pieces-plan` red in both whole `areas` runs (the notification of a route in several steps, an idea of 2026-12-28); `startup` can be red by `tiles` alone (78 and 79 ms, ceiling 78).
- The held view on the owner's phone: 0.49 s against 0.60 s before, so ADR 0089's prediction holds. While the tiles move into blocks an opening can take over 1 s.

## Next

1. The owner's look at the alpha: T574's default detail, the new strings, what the loop changes (below).
2. Cleanup is done up to T618 (2026-12-29); the next chore follows T586 and T619.
3. T585 (89f15acaa) and T618 (bfc19d023) are merged. T586 is in a fix round: a block from another phone could take away one that another area reads; its review and a two-phone run follow, and its merge meets T618 in `MadeInBlocksTest.kt` (the union). T619 is built (f4c9d0dff) and before its merge. Since 2026-12-29 04:42 the areas steps are red on every build ("failed 4"): the public map's new weekly version, not the app; T621 pins it and goes first.
4. After them: T621 (before any areas step or the sweep), T620 (routes and search wait for a large unfinished area; when a lane is free), T583b, T587, T589 to T591, T578e, the closing sweep, the last alpha. The sweep adds: the update from v0.1.60, a graph rebuild on a device, a two-phone run, nav-landscape, summit-log; and the checks in the board's Later that were made weaker.
5. At the close: the update from the base (Hatchery `main` 8ff857e holds both carry-backs) and T595's follow-ups carried back. T608 (another session's) stays off `main` until the last alpha.
6. Wave 62: this wave's bugs (the two ideas of 2026-12-26 on ground and shade, the route card's two gaps) and T604. The scan: the predictions due are in `docs/ideas/2026-12-11-adr-predictions-due-checklist.md`, the coordinator's to run.

## For the owner

- Nothing blocks. One question: should a changed shape also renew map tiles that are only old (`docs/ideas/2026-12-29-an-edit-of-the-shape-renews-map-tiles-old-by-age.md`; A recommended: no).
- To send when they like: the letter to the map host (`docs/operator/2026-12-22-send-the-letter-to-the-map-host.md`, about 3 minutes); no bulk read of its planet file until it answers.
- Issue #39 stays open until a long route build has run on their phone. `stash@{0}` is theirs to drop. The branches `task/T412` and `task/T402` stay unmerged on purpose.
- To show at the alpha: T574's default detail (about 100 MB against 9 MB around Rainier) and frames, the new strings, and what the loop changes (a tap waits its turn; a cancel stays until a tap; map tiles once viewed below z8 over an area are no longer kept for good).

## Open findings

- `docs/findings/2026-12-05-sky-agree-flying-spread-over-tolerance-at-one-zoom.md`: T572d.
- `docs/findings/2026-12-22-the-app-gone-in-the-tours-quiet-wait.md`: the next tour that loses the app names the reason.
- `docs/findings/2026-12-25-the-app-did-not-answer-once-in-a-search-step.md`: waits for the sweep's boot check.
- `docs/findings/2026-12-27-a-route-card-can-keep-a-preparing-line-with-nothing-at-work.md`: wave 62.
- `docs/findings/2026-12-24-maplibre-stops-drawing-before-the-picture-is-whole.md`: cause unknown; not seen again.
