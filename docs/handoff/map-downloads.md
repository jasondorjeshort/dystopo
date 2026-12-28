# Map downloads

Updated: 2026-12-28 07:50, by D61 (main session, first checkout)
Summary: active; the final map download design is ADR 0089; wave 61 builds it, one long wave with an alpha inside
Resume: ADR 0089, `docs/reference/machines.md`, `docs/reference/verifying-a-task.md` (first section), the `wave` skill, wave 61 in `docs/TASKS.md`; on the first PC first `out/wave61-state.md` (gitignored; its last section "RESUME HERE" holds scripts, APKs, reviews, strings, agents)

## Now

- **The block alpha is being released: v0.1.61-alpha** (the `release` skill; `hold/main` stands until it is published or abandoned). All its tasks are merged: the chain (28d395a7), T612, T614 to T617 (last 83075520). No kept tile was lost in any run.
- Gates met: `network` (release build), `upgrade` from v0.1.60 (release APK of 3d54d646: 1,890 tiles, 0 lost, the size right), `two-maps` (T368 25 of 25), a kill between the last block and the count, `search-other-server`, the Panorama during a download, T617's four updates from v0.1.60.
- The last gate is the check of the draft (`tools/sweep.ps1 -FromDraft v0.1.61-alpha`): it runs `upgrade` on the published file, which holds T617; and `areas` on a debug build of the tag, since T615 and T617 changed what follows a move.
- Known: `startup` can be red by `tiles` alone (78 and 79 ms, ceiling 78); with the network on a row says "Routes: not built" for 1 to 2 s after the update, then mends itself.

## Next

1. Read the draft's sweep, write the notes, publish, clear the hold, log it.
2. The notes say: a stopped area's row can fall from 79% to 70% after the update, nothing is lost; areas an older version saved show a larger size, the map around their edge counted now.
3. The owner's look at the alpha: T574's default detail, the new strings, what the loop changes (below).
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
