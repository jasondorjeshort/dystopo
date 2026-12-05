---
date: 2026-12-05
status: resolved (T454b, merged 86f55f6b)
area: tools / android-ui.py features-sky, the peaks-tiles step
---

# peaks-tiles' coarse window at the 30 km View range reaches past the tiles the step seeds

## Question

`features-sky`'s `peaks-tiles` step was red in wave 54's closing sweep on the second PC, both with leftover
fixture packs (`out/sweep-20261204-w54`) and on a fresh emulator (`out/sweep-20261204-w54-rerunA`), main 329672e2:
with the pack and the network off, the terrain horizon reads `complete: False`, 11103 cells missing. Product or test?

## What was tried

A read-only reading of both runs' `features-sky.json` against `tools/android-ui.py` `peaks_tiles_step` (about lines
6455-6620; the assertion about line 6528) and `Horizon.windowsAround` (`Horizon.kt`, about lines 676-693).

## Result

- The figure is the same in both runs, 11103, so leftover packs don't explain it.
- At the default 30 km View range the windows are z13 261x261 (68121 cells) and z10 579x579 (335241 cells),
  403362 in all. The run reported 392259 answered (20083 by the area, 372176 by the cache): the difference is
  exactly 11103.
- The step seeds 1, 2 and 4 tiles at z8, z9 and z10 around Paradise (`seeded.copied`, `demCopied`). Those tiles end
  about 28.3 km north of the point; the 30 km radius plus the margin reaches about 1.9 km past them, about 19
  rows of the z10 window (19 x 579 ≈ 11000). The geometry is the same on any machine.
- Earlier greens (T453's three full runs) probably had a northern tile in the debug build's cache from an earlier
  step; which one was not found. The open finding `2026-11-27-an-areas-elevation-source-is-sometimes-missing-from-a-terrain-read.md`
  records the same step answering differently from run to run.
- No wave 54 commit changes the windows, the range or the offline cache reads (T437 touched only the skyline march).
- v0.1.54-alpha was released with this step red on the owner's word (2026-12-05).
- **T454b (2026-12-05):** the step pins the View range to 10 km and puts it back in its `finally` (20 km is not a
  choice: `Viewshed.RANGES_KM` is 10, 30, 100; at 20 km the z10 window's west edge, about 19.6 km from Paradise, would be
  reached too). The counted `sweep.ps1 -Only features-sky` on a fresh API 35 emulator (second PC, `-DeviceServer direct`;
  the part's first run was stopped by the emulator guard at the RAM floor, its retry is the counted run): `peaks-tiles`
  ok, `viewRange` was 30, pinned 10, restored 30; terrain with the pack off and no network `complete: True`, cells 20083
  from the area and 86847 from the cache, `readErrors` 0; 22 names from the area (Paradise tiles, then the map viewed
  earlier), 21 with the pack beside it, 21 from the pack alone. The step's names now reach 6.2 mi (10 km), not 30 km.

## Next

Resolved by T454b (merged 86f55f6b): the step pins the View range to 10 km and restores it; its verifier's features-sky run had peaks-tiles green again (viewRange was 30, pinned 10, restored 30).
