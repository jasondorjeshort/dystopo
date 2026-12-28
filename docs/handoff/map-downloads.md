# Map downloads

Updated: 2026-12-27 17:15, by D61 (main session, first checkout)
Summary: active; the final map download design is ADR 0089; wave 61 builds it, one long wave with an alpha inside
Resume: ADR 0089, `docs/reference/machines.md`, `docs/reference/verifying-a-task.md` (first section), the `wave` skill, wave 61 in `docs/TASKS.md`; on the first PC first `out/wave61-state.md` (gitignored; its last section "RESUME HERE" holds scripts, APKs, reviews, strings, agents)

## Now

- **Merged 2026-12-27:** the chain (28d395a7), T615 (9e5eda47, an area's true size after the move), T614 (62d83a8e, the refused route's advice, with mends of `upgrade`, `network` and `two-maps`). No kept tile was lost in any run.
- **T612** (1887df22, CI green, judged MERGE WITH NOTES) waits only for its timed runs, PC alone: `startup` before and after, then `android-cold-start.py` over four stores, about 1 h 45 min. The owner, 2026-12-27: not before the night; first look at 02:00 on 2026-12-28, then every hour. T583a's agent holds the emulator and waits by itself; not begun by 07:00, it reports.
- Gates of the block alpha, on the RELEASE build: `network` is met (6 of 6). `upgrade` with `area-previous`, `area-moved` and `area-alive` is not: the move lost nothing, the row's size was wrong (T615 mends it, no device run yet).
- `two-maps` runs once more before the alpha: T368 was red once at the step's own stub (its queue of 5, inferred). Red again with the queue of 128 means the app's 5 s skip of a server after one failed connect.

## Next

1. Judge T612's figures (ceilings 78 ms for `tiles`, 43 ms for `pending`), merge it, log it.
2. The release APK of `main` with T612, T614 and T615: `upgrade` (it also looks at T615: the debug route's `move` reaches `done` with `toCount` 0, a kill while it says `counting`), then `two-maps`. By hand: `search-other-server`, the Panorama during an Update. `asked-open` stays red by its own step.
3. The block alpha (`release` skill). Its notes: a stopped area's row can fall from 79% to 70% after the update, nothing is lost; areas an older version saved show a larger size, the map around their edge counted now.
4. T585, T586, T583b, T587, T589 to T591, T578e, the closing sweep, the last alpha. The sweep adds: the update from v0.1.60, a graph rebuild on a device, a two-phone run, nav-landscape, summit-log; and the checks in the board's Later that were made weaker.
5. At the close: the update from the base (Hatchery `main` 8ff857e holds both carry-backs) and T595's follow-ups carried back. T608 (another session's) stays off `main` until the last alpha.
6. Wave 62: this wave's bugs (the two ideas of 2026-12-26 on ground and shade, the route card's two gaps) and T604. The scan: the predictions due are in `docs/ideas/2026-12-11-adr-predictions-due-checklist.md`, the coordinator's to run.

## For the owner

- Nothing blocks. The alpha is estimated for Tuesday 29 or Wednesday 30 December, Wednesday more likely; one alpha, no earlier smaller one unless they ask.
- To send when they like: the letter to the map host (`docs/operator/2026-12-22-send-the-letter-to-the-map-host.md`, about 3 minutes); no bulk read of its planet file until it answers.
- Issue #39 stays open until a long route build has run on their phone. `stash@{0}` is theirs to drop. The branches `task/T412` and `task/T402` stay unmerged on purpose.
- To show at the alpha: T574's default detail (about 100 MB against 9 MB around Rainier) and frames, the new strings, and what the loop changes (a tap waits its turn; a cancel stays until a tap; map tiles once viewed below z8 over an area are no longer kept for good).

## Open findings

- `docs/findings/2026-12-05-sky-agree-flying-spread-over-tolerance-at-one-zoom.md`: T572d.
- `docs/findings/2026-12-22-the-app-gone-in-the-tours-quiet-wait.md`: the next tour that loses the app names the reason.
- `docs/findings/2026-12-25-the-app-did-not-answer-once-in-a-search-step.md`: waits for the sweep's boot check.
- `docs/findings/2026-12-27-a-route-card-can-keep-a-preparing-line-with-nothing-at-work.md`: wave 62.
- `docs/findings/2026-12-24-maplibre-stops-drawing-before-the-picture-is-whole.md`: cause unknown; not seen again.
