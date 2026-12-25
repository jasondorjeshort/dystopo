# Map downloads

Updated: 2026-12-25, at commit 47f5e072, by D61 (main session, first checkout)
Summary: active; the final map download design is ADR 0089; wave 61 builds it, one long wave with an alpha inside
Resume: ADR 0089, `docs/reference/machines.md`, `docs/reference/verifying-a-task.md` (first section), the `wave` skill, wave 61 in `docs/TASKS.md`; on the first PC also `out/wave61-state.md` (gitignored: APKs, device steps, agents)

## Now

- 23 of 44 tasks are merged; each one's **Status:** line on the board is the record. `main` is green.
- Six are in work, all pushed. The emulator takes them in this order; none merges before its device steps are read and its judge or reviewer has said MERGE:
  1. T602 (d374762e, reviewed): a view was drawn three times since T565b. An app start over a map's edge now fetches and redraws nothing. Its other steps run; then six tours against v0.1.60, alone on the PC: "until whole" within 10%.
  2. T569 (90b5a506, holds T602, reviewed): the sky views on the pick. It hid Foss Peak and High Rock at a map's edge; mended, to be shown. Also the cold Horizon opening with maps alone (2.4 s against 1.6 s before T602 was in), then the sky steps. A text and test commit is local in its worktree.
  3. T580 (7cd4a32f, moving): search shards. Its first device run was partly red; it mends them and reports, then a short second run.
  4. T578b (02bf8bff, reviewed, holds an older T580): pieces on use. Takes T580 in again, one new APK for both; T580 merges first.
  5. T568 (32110cdd, holds T602, reviewed): contours, shade and cliff ticks on the pick. Nothing seen on a device yet.
  6. T574 (7a7a2ecf, off `main`, nine review points fixed): the editor opens on the whole view as seen at the tap; Full from z12, Medium from z8, Less below.
- No release until T567 to T569, T578a, T578b, T580 and T602 are all in. This PC fits one emulator and one build at a time, and no build beside timings.

## Next

1. Finish the six in that order. T574 conflicts with T580 and T578b in `docs/reference/android-app.md` ("Search inside an area kept as tiles"): keep their text and T574's first sentence.
2. T572a (its board entry holds what the reviews left it), then T572b, T573a to T573c: one merge from T572a to T573c.
3. T583a, T575, T576, then the block alpha. Before it: the cold-start time of an edge tile in a release build (T600: about 430 ms in debug).
4. T585, T586, T583b, T587, T589 to T591, the closing sweep, the last alpha. The sweep adds: the update from v0.1.60, a graph rebuild on a device, a two-phone run, nav-landscape, summit-log, `route-build-notified`.
5. At the close: the update from the base (Hatchery `main` 8ff857e holds both of this project's carry-backs), and T595's follow-ups carried back.
6. Wave 62 is a short one for this wave's bugs and T604 (on the board); every other feature waits.
7. The scan: the ADR predictions due an Outcome are the bullets of `docs/ideas/2026-12-11-adr-predictions-due-checklist.md`, the coordinator's to run.

## For the owner

- Nothing blocks. To send when they like: the letter to the map host (`docs/operator/2026-12-22-send-the-letter-to-the-map-host.md`, about 3 minutes); no bulk read of its planet file until it answers.
- Issue #39 stays open until a long route build has run on their phone.
- They may object to T574's default detail (z12 around Rainier: about 100 MB against 9 MB today) and will be shown T569's sheet, T574's frames and T578b's new strings.
- `stash@{0}` ("T584 undone rebase, only main files") is theirs to drop. The branches `task/T412` (ADR 0073's spike) and `task/T402` (on the board) stay unmerged on purpose.

## Open findings

- `docs/findings/2026-12-05-sky-agree-flying-spread-over-tolerance-at-one-zoom.md`: cause read, T572a mends it.
- `docs/findings/2026-12-22-the-app-gone-in-the-tours-quiet-wait.md`: the next tour that loses the app names the reason.
- On T602's branch: MapLibre can stop drawing before the picture is whole; cause unknown.
