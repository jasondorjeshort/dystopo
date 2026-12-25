# Map downloads

Updated: 2026-12-25, at commit 1f9fb8da, by D61 (main session, first checkout)
Summary: active; the final map download design is ADR 0089; wave 61 builds it, one long wave with an alpha inside
Resume: ADR 0089, `docs/reference/machines.md`, `docs/reference/verifying-a-task.md` (first section), the `wave` skill, wave 61 in `docs/TASKS.md`; on the first PC also `out/wave61-state.md` (gitignored: APKs, device steps, agents)

## Now

- 26 of 46 tasks are merged; each one's **Status:** line on the board is the record.
- Three are in work, all pushed. The emulator takes them in this order; none merges before its device steps are read and its judge or reviewer has said MERGE:
  1. T578b (holds T580 at 12ee898d, reviewed): pieces on use. Its device turn began about 07:55 on the joint APK; it keeps logs for the hang T580 met once. Then it merges `main`.
  2. T568 (47d93907, reviewed): contours, shade and cliff ticks on the pick. Scripts ready; it merges `main` and needs a new APK. About 2 h, the last 46 min timed and alone. Its turn also runs T602's two open steps (an area added with a source online, `edge-trails` during a download) and T580's three (`area-readers`, `clear-restart`, `search-map`).
  3. T574 (7a7a2ecf, off an older `main`, nine review points fixed): the editor opens on the whole view as seen at the tap; Full from z12, Medium from z8, Less below. It merges `main` and needs a new APK.
- No release until T568 and T578b are in too. This PC fits one emulator and one build at a time, and no build beside timings.

## Next

1. Finish the three in that order. T574 conflicts with T580 and T578b in `docs/reference/android-app.md` ("Search inside an area kept as tiles"): keep their text and T574's first sentence.
2. T572d (elevation, by itself, in work since 2026-12-25). T572a (designed 2026-12-25, a critic reads the design; built after the three above), then T572b, T573a to T573c: one merge from T572a to T573c.
3. T583a, T575, T576 and the lost place at an area's edge (T580's Status line), then the block alpha. Before it: the cold-start time of an edge tile in a release build (T600: about 430 ms in debug).
4. T585, T586, T583b, T587, T589 to T591, the closing sweep, the last alpha. The sweep adds: the update from v0.1.60, a graph rebuild on a device, a two-phone run, nav-landscape, summit-log, `route-build-notified`.
5. At the close: the update from the base (Hatchery `main` 8ff857e holds both of this project's carry-backs), and T595's follow-ups carried back.
6. Wave 62 is a short one for this wave's bugs (T569's follow-ups among them) and T604 (on the board); every other feature waits.
7. The scan: the ADR predictions due an Outcome are the bullets of `docs/ideas/2026-12-11-adr-predictions-due-checklist.md`, the coordinator's to run.

## For the owner

- Nothing blocks. To send when they like: the letter to the map host (`docs/operator/2026-12-22-send-the-letter-to-the-map-host.md`, about 3 minutes); no bulk read of its planet file until it answers.
- Issue #39 stays open until a long route build has run on their phone.
- They may object to T574's default detail (z12 around Rainier: about 100 MB against 9 MB today) and will be shown T574's frames and T578b's new strings.
- `stash@{0}` ("T584 undone rebase, only main files") is theirs to drop. The branches `task/T412` (ADR 0073's spike) and `task/T402` (on the board) stay unmerged on purpose.

## Open findings

- `docs/findings/2026-12-05-sky-agree-flying-spread-over-tolerance-at-one-zoom.md`: cause read, T572d mends it.
- `docs/findings/2026-12-22-the-app-gone-in-the-tours-quiet-wait.md`: the next tour that loses the app names the reason.
- `docs/findings/2026-12-25-the-app-did-not-answer-once-in-a-search-step.md`: a second hang was the emulator's graphics after a boot; the sweep's boot wants a real screenshot before the block alpha.
- `docs/findings/2026-12-24-maplibre-stops-drawing-before-the-picture-is-whole.md`: cause unknown; not seen again in forty first starts.
