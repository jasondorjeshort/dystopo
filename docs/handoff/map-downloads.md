# Map downloads

Updated: 2026-12-25, at commit 4195addf, by D61 (main session, first checkout)
Summary: active; the final map download design is ADR 0089; wave 61 builds it, one long wave with an alpha inside
Resume: ADR 0089, `docs/reference/machines.md`, `docs/reference/verifying-a-task.md` (first section), the `wave` skill, wave 61 in `docs/TASKS.md`; on the first PC also `out/wave61-state.md` (gitignored: APKs, device steps, agents)

## Now

- 27 of 46 tasks are merged; each one's **Status:** line on the board is the record.
- APKs for device runs come from GitHub since T607: `bash tools/ci-apk.sh <commit> <out.apk>`, no build on the PC.
- Built, green in CI and reviewed; each waits for the one emulator, in this order, then a judge, then the merge:
  1. T568 (99191f6f): contours, shade and cliff ticks on the pick. Its untimed part runs; its timed part (about 50 min, the PC alone) comes after T578b.
  2. T578b (737cc447): pieces on use. Last turn about 110 min.
  3. T572d (e373e3bc): elevation, by itself, about 66 min.
  4. T574 (7e2e7b23): the editor's first view and detail, about 2 h 20; it takes merged `main` first.
- T572a (blocks download): its review found three serious faults, mended in a fix round now; device turn 2 to 3 h after T574.
- T572b (today's areas move into blocks): designed, criticised, revised; built from T572a's mended head. T573a (the reconciler): its design is under revision after the critic.
- No release until T568 and T578b are in too. This PC fits one emulator and one build at a time, and no build beside timings.

## Next

1. Finish the four in that order. T574 conflicts with T580 and T578b in `docs/reference/android-app.md` ("Search inside an area kept as tiles"): keep their text and T574's first sentence. T572d and T572a conflict in `docs/reference/android-online.md`.
2. T572a, T572b, T573a, T573b, T573c: one merge, each branch cut from the one before.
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
