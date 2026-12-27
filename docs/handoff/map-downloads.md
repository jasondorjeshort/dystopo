# Map downloads

Updated: 2026-12-26 22:17, by D61 (main session, first checkout)
Summary: active; the final map download design is ADR 0089; wave 61 builds it, one long wave with an alpha inside
Resume: ADR 0089, `docs/reference/machines.md`, `docs/reference/verifying-a-task.md` (first section), the `wave` skill, wave 61 in `docs/TASKS.md`; on the first PC first `out/wave61-state.md` (gitignored; its last section "RESUME HERE" holds scripts, APKs, reviews, strings, agents)

## Now

- 32 of 48 tasks are merged (T572d the last, f7aa20a5); each one's **Status:** line on the board is the record. No release between T573a's commits 6b and 7.
- **The chain**, one merge: T572a, T572b, T573a, T573b, T573c (94a6a669; every device step green, no tile lost), with T574, then T575 and T576 on top. T576's branch is its head. Merge bodies: scratchpad, `T573b/`, `T573c/`, `T576/merge-body.txt`.
- T574 (8c6b27f4): accepted, CI green; its device turn lost no tile, and the two mends it led to (the card's line about a coarser map; an Update counts as a download for the redraws) are proven on a device only by `two-maps` in the joined sweep (scratchpad, `T574/for-the-sweep.md`; the Panorama during an Update by hand).
- T575 (7be3d1f4) accepted. T576 (d4d9a95e, holds T575 and T573c): review 2 MERGE WITH NOTES, its notes mended, CI green, review 3 accepted it; the turn's own loss check is being made stricter, then its device turn (`T576/turn.sh`, about 55 min) follows T574. **T575 does not reach `main` without T576's line in `outgrown`** (an older area that the mover has finished counts with its whole cells), and T576's stored key `madeInBlocks` ships in the same release as the chain.
- T572d is merged (f7aa20a5), its light line in the shade an open finding; the chain meets `docs/reference/android-online.md` as changed there.
- T578d (93319db6): accepted, CI green, six reviews; its third device turn (`T578d/turn3.sh`, up to 2 h) follows T576's. Known: with 30 % of the pieces missing at random 10 of 68 drives are 25 to 115 % dearer than the best (`main` does worse there); the mend is T578e's.
- **T583a's branch is the one joined head**: 31618307, CI green, holding T576 8777aee1, T578d 93319db6, `main` d43cf981, T610 774158e3 and T574 8c6b27f4 (scratchpad, `T583a/join-notes.md`; APK `T583a/joined.apk`). One Fable review of the join runs since 22:16 (`T583a/review-join/review.md`). Its own step `server-pieces` (`T583a/turn.sh`, 25 min) follows T578d's turn. A later mend means one more merge, CI and APK (35 min).
- T609 is merged (808bbe61): the chain meets `SearchShards.scan` and `PickedPlaces.kt` as changed there. T610 (the sweep made ready, cut from `task/T573c`): accepted at 774158e3, CI green; the sweep before the chain's merge proves it (scratchpad, `T610/what-to-read.md`).

## Next

1. The one emulator, in this order: T575 and T576 together (since 20:29 on 2026-12-26, about 1 h; `edit-shape`, `list-states`, `blocks-area`, `asks`, `parts-older`, the a11y screens; T576's APK); T578d's third turn; T583a's `server-pieces`. APKs by `bash tools/ci-apk.sh <commit> <out.apk>`, no build on the PC.
2. T578d merges by itself after its turn. `tools/areas-part.py` conflicts between T578d and the chain (two steps side by side: keep both).
3. The joined head (`task/T583a`): review, `server-pieces`, then the whole sweep with `areas`, `features`, `upgrade`, `network`, `two-maps`, then one merge into `main` (the merge bodies of each task are in the scratchpad), and the block alpha.
4. Before that alpha, in a release build: the cold start of an edge tile (T600: about 430 ms in debug) and the listing of 5,000 blocks at a start (1.8 s in debug, limit 0.7); by hand, as the sweep skips them: `blocks-move`, `blocks-move-long`, `parts-older`, `search-other-server`.
5. T585, T586, T583b, T587, T589 to T591, the closing sweep, the last alpha. The sweep adds: the update from v0.1.60, a graph rebuild on a device, a two-phone run, nav-landscape, summit-log, `route-build-notified`.
6. At the close: the update from the base (Hatchery `main` 8ff857e holds both carry-backs) and T595's follow-ups carried back. T608 (another session's) stays off `main` until the last alpha.
7. Wave 62: this wave's bugs (the two ideas of 2026-12-26 on ground and shade among them) and T604. The scan: the predictions due are in `docs/ideas/2026-12-11-adr-predictions-due-checklist.md`, the coordinator's to run.

## For the owner

- Nothing blocks. The alpha is estimated for Tuesday 29 or Wednesday 30 December, Wednesday more likely; one alpha, no earlier smaller one unless they ask.
- To send when they like: the letter to the map host (`docs/operator/2026-12-22-send-the-letter-to-the-map-host.md`, about 3 minutes); no bulk read of its planet file until it answers.
- Issue #39 stays open until a long route build has run on their phone. `stash@{0}` is theirs to drop. The branches `task/T412` and `task/T402` stay unmerged on purpose.
- To show at the alpha: T574's default detail (about 100 MB against 9 MB around Rainier) and frames, the new strings, and what the loop changes (a tap waits its turn; a cancel stays until a tap; map tiles once viewed below z8 over an area are no longer kept for good).

## Open findings

- `docs/findings/2026-12-05-sky-agree-flying-spread-over-tolerance-at-one-zoom.md`: T572d mends it.
- `docs/findings/2026-12-22-the-app-gone-in-the-tours-quiet-wait.md`: the next tour that loses the app names the reason.
- `docs/findings/2026-12-25-the-app-did-not-answer-once-in-a-search-step.md`: waits for the sweep's boot check.
- `docs/findings/2026-12-24-maplibre-stops-drawing-before-the-picture-is-whole.md`: cause unknown; not seen again.
