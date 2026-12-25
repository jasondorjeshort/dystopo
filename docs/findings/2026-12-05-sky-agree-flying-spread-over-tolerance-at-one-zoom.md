---
date: 2026-12-05
status: open
area: android / the /agree cross-check, features-sky sky-agree
---

# sky-agree's Flying place: the readout differs from both sky views by 3.1 m at the same zoom

## Question

`features-sky`'s `sky-agree` step was red twice in wave 54's closing sweep on the second PC, the second time on a
fresh emulator (`out/sweep-20261204-w54-rerunA`, main 329672e2): `Flying: /agree undocumented`, elevationM horizon
246, panorama 246, readout 249.1, reason none. The tolerance is 3.0 m. Product or test?

## What was tried

A read-only reading of both runs' `features-sky.json` against `AgreeRoutes.kt` (about lines 58 and 107-155),
`TerrainRead.kt` (`PointRead`, about lines 419-450) and T453's commits (0030cf1c, 2e3b3bba, 7a6dafd6, 4d3bba8b).

## Result

- The values were the same in both runs, so leftover packs don't explain it. The Flying place is outside both
  Rainier packs and the step switches the debug build to the direct sources, so the PC's download cache is
  probably not involved.
- The horizon reads `TerrainRead.pointZoom` at z14, the panorama the same at z13 (both 246); the readout is
  `PointRead.at(..., HELD)`, held cells only, to z15. `POINT_RECORD` attaches only when the readout's zoom differs
  from the horizon's (`AgreeRoutes.kt` about line 155); it was not attached, so both read z14. A 3.1 m spread at the
  same zoom means different underlying data, not sampling: a held tile kept past its source's stored depth is one
  candidate, not confirmed.
- The step's `_agree_brief` (`tools/android-ui.py` about line 7409) drops `unchecked.readoutZoom`,
  `readoutHeldZoom`, `readout.source` and `terrain`, which would tell the cases apart.
- T453 kept equal zooms at 3.0 m on purpose; its verifier saw the step green on the other PC (values not logged).
  T430's 3.6 m note at Rainier with no pack (a Later line) is the same family. No other wave 54 commit touches
  this code.
- v0.1.54-alpha was released with this step red on the owner's word (2026-12-05).
- **T454b's counted run (2026-12-05;** `sweep.ps1 -Only features-sky`, a fresh API 35 emulator on the second PC,
  `-DeviceServer direct`, main 3a2de532 plus the step changes; the part's first run was stopped by the emulator guard at
  the RAM floor, the retry is the counted run): still red with the same values, `elevationM` horizon 246, panorama 246,
  readout 249.1, reason none. The four fields: `readoutZoom` 14, `readoutHeldZoom` null, `readout.source` `default`,
  the Horizon view's `elevationZoom` 14; `terrain.answered`: text "online source", `maps` [], `online` true, complete,
  cells online 50, `onlineZooms` z13 1 and z14 1. So the zoom is the same and **the sources differ**: no held cell at
  the point, so the point read took its top cell from `default`, the Rainier pair the emulator's boot pushes as the
  unnamed pack (`android-push-pack.ps1`), while the sky views read the online source. The pack's DEM header bounds end at
  -121.95 (z8 to z14) and the Flying place is at -122.29, so the readout's z14 is probably the pack's coarser tiles
  overzoomed (not confirmed). The earlier claim that the place is outside both packs holds for their bounds, not for
  what the point read takes from them. At rainier (Camp Muir) the readout read `default` at z14 too and agreed; at
  mont-blanc it read `cache` z13 (held z13) against the Horizon view's z12, within tolerance. No tolerance change.
- **T569's counted runs (2026-12-24;** API 35 emulator, direct sources, the maps `rainier` and `montblanc` on a clean
  install, Horizon at Camp Muir first and then the Flying place): v0.1.60 and T569's branch at 5c8367ed give the same red, two
  reads each, with the same three values. Without the Rainier map on the debug build the step is green. So the fault is
  older than T569.
- **The cause of the readout's 249.1 m.** `GET /holdings` shows the Rainier map at the Flying place in the elevation tile
  9/82/180 alone, as an edge tile (the box ends at -121.95); from 10/164/360 down it holds nothing there. The readout is
  on that z9 tile, the sky views on the deeper tiles of the online source (246 m).
  1. `Holdings.pointZoom` (`shared/.../packs/Holdings.kt`, about line 372) takes a map's own maximum, 14, for a point its
     box does not hold but its coarsest tiles reach (`inReach`, `MergedTerrain.wholeTileReach`).
  2. `PointRead.here` (`TerrainRead.kt`, about lines 576 and 580) looks for held tiles only from z15 down to that number,
     so a held z13 tile is never looked at, and the map's z9 cells answer, enlarged.
  3. The answer names the zoom it was read at (about line 658), so the z9 cells are called "zoom 14".
  It breaks the read's own rule, "everything the phone holds is ranked by stored depth at the point" (ADR 0066 decision 3).
- What the point has is kept for 30 s (`HERE_MS`), so a z14 tile the sky views fetch there is seen only by a later read.
- **A second case where the readout can differ (read from the code at T569's 90b5a506, not seen on a phone):** a tile that a map's
  box cuts and that was also viewed online, with an online source that stores deeper than the map (its stored maximum above
  the map's, under "More detail from online"). The sky views then leave the map out and take the online tile whole
  (`HeldFirst.of`, `onlineByDepth`). The readout and the composed point read never do: `PointRead`'s `HeldFirst` is made with
  `onlineByDepth = false`, and `ComposedCells` puts the maps `cut` names first whatever the online source stores. So over the same tile the views
  stand on the online cells and the readout on the map's. With the phone's own sources as they are set (views to z12) and a map to z14 it does not arise.

- **The mend (T572d, 2026-12-25; tests and CI, the device step not run yet).** The depth at a point has one rule,
  `Holdings.pointDepth`: the deepest zoom at which a tile on the phone counts there; a map past its box counts at the zoom of the
  tile that reaches the point. `PointRead` reads at it and names it, so at the Flying place it reads the z13 or z14 tile
  viewed there, or without one the map's z9 tile, called z9. The views' windows are no coarser than it; past a map's box they
  may be deeper on purpose, since they reach on into the map (`Holdings.pointZoom`).
- **The second case is mended too.** The network counts no deeper than the window that is read (`MergedTerrain.order`), so at a zoom the
  map stores, the views take the map's cells as the readout does, whatever the source stores beyond it. A map that holds its edge
  tiles whole has them in the door like any other tile (`PackPrecedence.contains`), so the drawing, the views and the
  readout take one copy there.
- **From the review:** the views looked for a map's wide tile five zooms up at most, so where a map from z8 reaches a point by its
  z8 tile alone, the Horizon (z14 windows) stood on a viewed z8 tile and the others on the map's. They look as far up as
  the rule does now (`HeldFirst`), to the first zoom of a map or an area that reaches the tile.
- **Left, a known limit:** the views go to z14, so ground viewed at z15 alone counts for the readout and not for them.
- **Kept as it was:** a tile the map's own browsing fetched is seen by the readout up to `HERE_MS` late. One a view's read fetched is seen at once now.

## Next

Add those four fields to `_agree_brief` and the Flying error text, run `-Only features-sky` once, then either
extend the record (a held zoom set, or different sources) or fix the read if source and zoom are the same. The
tolerance is not widened without that evidence.

T454b did the first half, T572d the mend. Left: `sky-agree` whole on a clean install with both maps, its flying case green, and the three
views at the point near Mont Blanc; then this is resolved.
