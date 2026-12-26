# Map downloads

Updated: 2026-12-25, at commit 8e17ee11, by D61 (main session, first checkout)
Summary: active; the final map download design is ADR 0089; wave 61 builds it, one long wave with an alpha inside
Resume: ADR 0089, `docs/reference/machines.md`, `docs/reference/verifying-a-task.md` (first section), the `wave` skill, wave 61 in `docs/TASKS.md`; on the first PC also `out/wave61-state.md` (gitignored: APKs, device steps, agents)

## Now

- 28 of 47 tasks are merged; each one's **Status:** line on the board is the record. T578b went in on 2026-12-25 at night.
- APKs for device runs come from GitHub since T607: `bash tools/ci-apk.sh <commit> <out.apk>`, no build on the PC. One emulator at a time, and nothing heavy beside timings.
- The emulator's order (each one's app is green in CI and reviewed; heads, APKs and scripts in `out/wave61-state.md`):
  1. T568 (6d99abf7): contours, shade and cliff ticks on the pick. Running: `turnD1.sh`, `turnD2.sh`, then `turnA.sh` timed. Then its merge, which completes the release unit.
  2. T572a (99820557, on T572b's APK of 2c871108): the second half of its device run. Its first hour lost no tile.
  3. T572b (2c871108): `blocks-move` and `blocks-move-long`, 70 to 125 min. Exit 3 means a tile was lost: keep the phone's folder.
  4. T573a's device step for the loop (its script is being written).
  5. T572d (e373e3bc): elevation, by itself, about 60 min. 6. T574 (7e2e7b23): the editor, about 2 h 20; takes merged `main` first. 7. T578c.
- T573a: the switch to the loop (6b, e8bad238) is green and in review (d61eef23..e8bad238); commit 7 (Remove safe against a kill) is being written. No release may fall between 6b and 7.
- No release until T568 is in too.

## Next

1. Finish the emulator's list. T574 conflicts with T580 and T578b in `docs/reference/android-app.md` ("Search inside an area kept as tiles"): keep their text and T574's first sentence. T572d and T572a conflict in `docs/reference/android-online.md`.
2. T572a, T572b, T573a (then commits 8 and 9), T573b, T573c: one merge, each branch cut from the one before; T573a takes `main` with T578b and T568 in it first.
3. T578c, T583a, T575, T576 and the lost place at an area's edge (T580's Status line), then the block alpha. Before it: the cold-start time of an edge tile in a release build (T600: about 430 ms in debug), both `blocks-move` steps by hand (the sweep skips them), the `areas` part's 1,200 s ceiling, the sweep's boot check.
4. T585, T586, T583b, T587, T589 to T591, the closing sweep, the last alpha. The sweep adds: the update from v0.1.60, a graph rebuild on a device, a two-phone run, nav-landscape, summit-log, `route-build-notified`.
5. At the close: the update from the base (Hatchery `main` 8ff857e holds both of this project's carry-backs), and T595's follow-ups carried back.
6. Wave 62 is a short one for this wave's bugs (T569's follow-ups among them) and T604 (on the board); every other feature waits.
7. The scan: the ADR predictions due an Outcome are the bullets of `docs/ideas/2026-12-11-adr-predictions-due-checklist.md`, the coordinator's to run.

## For the owner

- Nothing blocks. To send when they like: the letter to the map host (`docs/operator/2026-12-22-send-the-letter-to-the-map-host.md`, about 3 minutes); no bulk read of its planet file until it answers.
- Issue #39 stays open until a long route build has run on their phone.
- They may object to T574's default detail (z12 around Rainier: about 100 MB against 9 MB today) and will be shown T574's frames, T578b's new strings and what the switch to the loop changes (a tap waits its turn instead of being refused; a cancel stays until a tap; map tiles once viewed below z8 over an area are no longer kept for good).
- `stash@{0}` ("T584 undone rebase, only main files") is theirs to drop. The branches `task/T412` (ADR 0073's spike) and `task/T402` (on the board) stay unmerged on purpose.

## Open findings

- `docs/findings/2026-12-05-sky-agree-flying-spread-over-tolerance-at-one-zoom.md`: cause read, T572d mends it.
- `docs/findings/2026-12-22-the-app-gone-in-the-tours-quiet-wait.md`: the next tour that loses the app names the reason.
- `docs/findings/2026-12-25-the-app-did-not-answer-once-in-a-search-step.md`: a second hang was the emulator's graphics after a boot; the sweep's boot wants a real screenshot before the block alpha.
- `docs/findings/2026-12-24-maplibre-stops-drawing-before-the-picture-is-whole.md`: cause unknown; not seen again in forty first starts.
