# Map downloads

Updated: 2026-12-26, at commit 8eb5b6c7, by D61 (main session, first checkout)
Summary: active; the final map download design is ADR 0089; wave 61 builds it, one long wave with an alpha inside
Resume: ADR 0089, `docs/reference/machines.md`, `docs/reference/verifying-a-task.md` (first section), the `wave` skill, wave 61 in `docs/TASKS.md`; on the first PC first `out/wave61-state.md` (gitignored; its last section "RESUME HERE" holds scripts, APKs, reviews, strings, agents)

## Now

- 28 of 47 tasks are merged; each one's **Status:** line on the board is the record. No release until T568 is in, and none between T573a's commits 6b and 7.
- T568 (4553ac49, green): the untimed turn found one app fault, an area added, removed and added again was not redrawn; mended (`"none"` as the tag) and read by the coordinator. Still to come: `turnE.sh` on the new APK, then about 50 min timed with the PC alone (`turnA.sh`), then its merge.
- T572a's second half, then T572b's steps: on the emulator since 00:12 on 2026-12-26.
- T573a (e79061e7, green): commit 7 (Remove safe against a kill) reviewed MERGE WITH NOTES; the review's mends and commits 8 and 9 are in work, their delta still to review; never run on a device.
- T578c (ec12fa92, green): the app code is reviewed and done; its device checks are being tightened, then it waits for the emulator.
- Waiting for the emulator, green and reviewed: T572d (e373e3bc). T574 (7e2e7b23) takes merged `main` first. Both need fresh agents.

## Next

1. The one emulator, in this order: T572a's second half (on T572b's APK); T572b's `blocks-move` and `blocks-move-long` (70 to 125 min; exit 3 means a tile was lost: keep the phone's folder); T568's `turnE.sh` and `turnA.sh`; T573a's device step; T572d (about 60 min); T574 (about 2 h 20); T578c. APKs by `bash tools/ci-apk.sh <commit> <out.apk>`, no build on the PC.
2. Merge T568 as soon as its turn is green; then T573a merges `main` (T578b and T568 in it).
3. T572a, T572b, T573a (commits 8 and 9 after 7), T573b, T573c: one merge, each branch cut from the one before, after a sweep with `areas`, `features`, `upgrade`, `network`, `two-maps`. T572d and T572a conflict in `docs/reference/android-online.md`; T574 with T580 and T578b in `android-app.md` ("Search inside an area kept as tiles": keep their text and T574's first sentence); T574 and T578c both change `RouteSession.kt`.
4. T578c, T583a, T575, T576 and the lost place at an area's edge (T580's Status line), then the block alpha. Before it: the cold-start time of an edge tile in a release build (T600: about 430 ms in debug), both `blocks-move` steps by hand (the sweep skips them), the `areas` part's 1,200 s ceiling, a real screenshot in the sweep's boot check.
5. T585, T586, T583b, T587, T589 to T591, the closing sweep, the last alpha. The sweep adds: the update from v0.1.60, a graph rebuild on a device, a two-phone run, nav-landscape, summit-log, `route-build-notified`.
6. At the close: the update from the base (Hatchery `main` 8ff857e holds both carry-backs) and T595's follow-ups carried back. T608 (another session's) stays off `main` until the last alpha.
7. Wave 62: this wave's bugs (`docs/ideas/2026-12-26-the-ground-stays-coarse-after-an-area-is-removed.md` among them) and T604. The scan: the predictions due are in `docs/ideas/2026-12-11-adr-predictions-due-checklist.md`, the coordinator's to run.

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
