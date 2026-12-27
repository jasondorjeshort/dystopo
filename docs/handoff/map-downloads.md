# Map downloads

Updated: 2026-12-27 10:20, by D61 (main session, first checkout)
Summary: active; the final map download design is ADR 0089; wave 61 builds it, one long wave with an alpha inside
Resume: ADR 0089, `docs/reference/machines.md`, `docs/reference/verifying-a-task.md` (first section), the `wave` skill, wave 61 in `docs/TASKS.md`; on the first PC first `out/wave61-state.md` (gitignored; its last section "RESUME HERE" holds scripts, APKs, reviews, strings, agents)

## Now

- 32 of 48 tasks are merged (T572d the last, f7aa20a5); each one's **Status:** line on the board is the record. No release between T573a's commits 6b and 7.
- **The chain**, one merge: T572a, T572b, T573a, T573b, T573c (94a6a669; every device step green, no tile lost), with T574, then T575 and T576 on top. T576's branch is its head. Merge bodies: scratchpad, `T573b/`, `T573c/`, `T576/merge-body.txt`.
- T574 (8c6b27f4): accepted, CI green; its device turn lost no tile, and the two mends it led to (the card's line about a coarser map; an Update counts as a download for the redraws) are proven on a device only by `two-maps` in the joined sweep (scratchpad, `T574/for-the-sweep.md`; the Panorama during an Update by hand).
- T575 and T576: device turn done 22:19 on 2026-12-26, no kept tile lost, no app mend; Remove, Edit shape and the update beside an older area free exactly what they say. **T575 does not reach `main` without T576's line in `outgrown`** (an older area that the mover has finished counts with its whole cells), and T576's stored key `madeInBlocks` ships in the same release as the chain.
- T572d is merged (f7aa20a5), its light line in the shade an open finding; the chain meets `docs/reference/android-online.md` as changed there.
- T578d (93319db6): accepted, device turn done 00:25 on 2026-12-27, no app fault; it merges with the joined head. Known, for T578e: with 30 % of the pieces missing at random 10 of 68 drives are 25 to 115 % dearer than the best (`main` does worse there); no "Try again" after 8 rounds. Not explained for certain: the first 146 km drive took 579 s against `main`'s 461 s, on a busier PC.
- **T583a's branch is the one joined head**: 74f3fef6 (CI green), the app of 0203fdfa and `tools/` mends, holding T576 4436899f, T578d 93319db6, `main` d43cf981, T610 774158e3 and T574 8c6b27f4 (scratchpad, `T583a/join-notes.md`; APK `T583a/joined.apk`). Its Fable review: MERGE WITH NOTES, nothing blocking (`T583a/review-join/review.md`), mended. Device turn from v0.1.60: `blocks-move-long` (its first whole green) and `parts-older` green, no tile lost; `blocks-move` and `server-pieces` green after mends of their checks.
- T609 is merged (808bbe61): the chain meets `SearchShards.scan` and `PickedPlaces.kt` as changed there. T610 (the sweep made ready, cut from `task/T573c`): accepted at 774158e3, CI green; the sweep before the chain's merge proves it (scratchpad, `T610/what-to-read.md`).

## Next

1. The one emulator: free since 10:15. `asked-open` stays red by its own step: the size asked for during a download is not measured (its two areas share their blocks). APKs by `bash tools/ci-apk.sh <commit> <out.apk>`, no build on the PC.
2. The whole sweep of 74f3fef6 was cut at 10:11 on 2026-12-27 by a restart of the session; its results stand up to and with `recenter` (folder: state file). Reds: `features`, `long-route`: **the merge waits for T613** (a drive v0.1.60 made is refused; built); `features-routes`, `route-build-notified`: a card left at "Preparing routes", **cause being read, the merge waits for it too**. The others are scripts: `device-tour`, `a11y`, `areas` (no kept tile lost); `startup` (25 ms, ceilings stay) is T612, two small faults of areas T611. T611, T613 and the script patches are joined in `task/T583a-2` (2e187cd7, CI green, not run on a device); T612 merges after it.
3. On `task/T583a-2`, once red 6 is placed: the reds again, and the parts the cut sweep never ran (`permissions`, `diagnostics`, `upgrade`, `background`, `network`, `update`, `apk-strings`; scratchpad, `T583a/rerun.md`), then one merge into `main`, and the block alpha.
4. Before that alpha, in a measuring build (release settings with debug routes, never published): the cold start of an edge tile, and cold launches at 0 and 5,000 blocks (T612: the first tile can wait for the listing). By hand: `search-other-server`, the Panorama above; the move steps are green.
5. T585, T586, T583b, T587, T589 to T591, the closing sweep, the last alpha. The sweep adds: the update from v0.1.60, a graph rebuild on a device, a two-phone run, nav-landscape, summit-log, `route-build-notified`.
6. At the close: the update from the base (Hatchery `main` 8ff857e holds both carry-backs) and T595's follow-ups carried back. T608 (another session's) stays off `main` until the last alpha.
7. Wave 62: this wave's bugs (the two ideas of 2026-12-26 on ground and shade among them) and T604. The scan: the predictions due are in `docs/ideas/2026-12-11-adr-predictions-due-checklist.md`, the coordinator's to run.

## For the owner

- Nothing blocks. The alpha is estimated for Tuesday 29 or Wednesday 30 December, Wednesday more likely; one alpha, no earlier smaller one unless they ask.
- To send when they like: the letter to the map host (`docs/operator/2026-12-22-send-the-letter-to-the-map-host.md`, about 3 minutes); no bulk read of its planet file until it answers.
- Issue #39 stays open until a long route build has run on their phone. `stash@{0}` is theirs to drop. The branches `task/T412` and `task/T402` stay unmerged on purpose.
- To show at the alpha: T574's default detail (about 100 MB against 9 MB around Rainier) and frames, the new strings, and what the loop changes (a tap waits its turn; a cancel stays until a tap; map tiles once viewed below z8 over an area are no longer kept for good).

## Open findings

- `docs/findings/2026-12-05-sky-agree-flying-spread-over-tolerance-at-one-zoom.md`: T572d.
- `docs/findings/2026-12-22-the-app-gone-in-the-tours-quiet-wait.md`: the next tour that loses the app names the reason.
- `docs/findings/2026-12-25-the-app-did-not-answer-once-in-a-search-step.md`: waits for the sweep's boot check.
- `docs/findings/2026-12-24-maplibre-stops-drawing-before-the-picture-is-whole.md`: cause unknown; not seen again.
