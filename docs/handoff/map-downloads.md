# Map downloads

Updated: 2026-12-26 19:04, by D61 (main session, first checkout)
Summary: active; the final map download design is ADR 0089; wave 61 builds it, one long wave with an alpha inside
Resume: ADR 0089, `docs/reference/machines.md`, `docs/reference/verifying-a-task.md` (first section), the `wave` skill, wave 61 in `docs/TASKS.md`; on the first PC first `out/wave61-state.md` (gitignored; its last section "RESUME HERE" holds scripts, APKs, reviews, strings, agents)

## Now

- 31 of 48 tasks are merged (T609 the last, 808bbe61); each one's **Status:** line on the board is the record. No release between T573a's commits 6b and 7.
- **The chain**, one merge: T572a, T572b, T573a, T573b, T573c (94a6a669; every device step green, no tile lost), with T574, then T575 and T576 on top. T576's branch is its head. Merge bodies: scratchpad, `T573b/`, `T573c/`, `T576/merge-body.txt`.
- T574 (8146cfbb): its device turn runs since 18:13 on 2026-12-26.
- T575 (7be3d1f4) accepted. T576 (d4d9a95e, holds T575 and T573c): review 2 MERGE WITH NOTES, its notes mended, CI green, review 3 accepted it; the turn's own loss check is being made stricter, then its device turn (`T576/turn.sh`, about 55 min) follows T574. **T575 does not reach `main` without T576's line in `outgrown`** (an older area that the mover has finished counts with its whole cells), and T576's stored key `madeInBlocks` ships in the same release as the chain.
- T572d (ab9152d9): device turns over, nothing red; the faint seam past a map's box is on `main` too, so a finding (text in `T572d/finding.md`, filed with the merge). The timing on the PC found some views 5 to 7.5 % slower: a map read twice for the same cells. A one-line mend brings every view within 5 %, heights the same to the bit; it is being committed with its test, then T572d merges.
- T578d (9211e2e0): the search back is out (T578e); the search forward notes the pieces missing at the end; no straight line in 68 replayed drives. Its memory guard ends a drive only within 15 MB of where `main` runs out. Review 5: MERGE WITH NOTES, one serious, mended (a plan refused for memory answered "found"); speed as `main`'s. Waits for: CI, review 6, the second table, the third device turn.
- T583a (20f9a77f): reviewed twice, MERGE WITH NOTES. Takes T578d's new head and T573c's, then `server-pieces`, whose server runs without `--no-build-graphs` on a devtool built after T582.
- T609 is merged (808bbe61): the chain meets `SearchShards.scan` and `PickedPlaces.kt` as changed there. T610 (the sweep made ready, cut from `task/T573c`): accepted at 774158e3, CI green; the sweep before the chain's merge proves it (scratchpad, `T610/what-to-read.md`).

## Next

1. The one emulator, in this order: T574 (since 18:13 on 2026-12-26, about 1 h 45, on the APK of 94a6a669); T575 and T576 together (`edit-shape`, `list-states`, `blocks-area`, `asks`, `parts-older`, the a11y screens; T576's APK); T578d's third turn; T583a's `server-pieces`. APKs by `bash tools/ci-apk.sh <commit> <out.apk>`, no build on the PC.
2. T572d and T578d merge by themselves, each after its turn. `tools/areas-part.py` conflicts between T578d and the chain (two steps side by side: keep both).
3. The chain and T574: one merge, after a sweep with `areas`, `features`, `upgrade`, `network`, `two-maps`. T572d and T572a conflict in `docs/reference/android-online.md`; T574 with T580 and T578b in `android-app.md` ("Search inside an area kept as tiles": keep their text and T574's first sentence).
4. T583a, T575, T576, T610, then the block alpha. Before it, in a release build: the cold start of an edge tile (T600: about 430 ms in debug) and the listing of 5,000 blocks at a start (1.8 s in debug, limit 0.7); both `blocks-move` steps by hand (the sweep skips them); the `areas` part's ceiling and its second server, cut off from the public map host; a real screenshot in the sweep's boot check.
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
