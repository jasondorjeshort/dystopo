---
date: 2026-12-07
kind: bug
related: [2026-12-07-tap-a-point-to-read-its-slope.md]
---

# Minor contours vanish on rough rock: the steep cut reads cell-to-cell slope, and contour tiles stop at z15

Status: the owner saw areas of the live web page (and the phone) where only the index contours draw, in steep alpine terrain on 1 m lidar (2026-12-07). A read-only investigation the same day (Opus agent, on the live server, a personal area, described here only generically):

- No defect in the tiles: every DEM tile there came from the same source and code path, and a rebuild of the contour tiles from the cached DEM was byte-identical. The DEM has no stair-steps or seams.
- `Contours.cutSteep` (`shared/.../render/Contours.kt`, called from `ContourTiles.build` with `minSpacing` 3 screen px) tests the gradient between neighbouring grid cells. At a z15 contour tile (spec zoom 16, cells of about 2 m) the threshold works out near 48 degrees; on rock and talus 24 to 30% of cells exceed it, against 4 to 6% on the smooth slopes beside, so about half of the minor line length is cut there (minor to index length ratio about 1.7 to 1.9, against 3.6 to 4.0 uncut). The remaining pieces are short (under 12 px are dropped) and draw at 0.7 px and 0.6 opacity over dark shading, so the area reads as having none.
- Contour tiles end at z15 (`LiveTiles.LIVE_MAX_ZOOM` as `contourMaxZoom`), so at map zoom 15.5 to 16 a line cut for being under 3 px from its neighbour is 4 to 6 px from it on screen.
- The cut follows the terrain, not tiles; a faint hillshade seam at a DEM tile edge made it look tile-bounded.

Plan: (the owner, 2026-12-07, choosing "smooth + z16" from four options) one implementer pass.
1. `cutSteep` decides steepness from the gradient over a fixed ground distance of a few metres (or the equivalent cells at the grid's scale) instead of cell to cell, so short rock faces do not cut minor lines on slopes that are moderate overall; `commonTest` tests with synthetic rough terrain (small steep steps on a moderate slope keep their minor lines; a uniformly steep face still cuts), goldens updated and viewed.
2. Contour tiles served to z16 on the live server (`serverlib/.../LiveTiles.kt`, the `contourMaxZoom` it reports) and on the phone where its live contours stop, with `ContourStyle`'s table and `ContourTiles.plan` checked for spec zoom 17 (a z16 tile reads past the live DEM's z15: oversampled or overzoomed, the implementer's choice, stated in the report); `LiveTiles.CONTOUR_CACHE_VERSION` and the phone's `ContourCache.VERSION` bumped.
3. The report renders a public steep rock area (Rainier or Mont Blanc from `areas.json`) at z15 and z16 before and after, with minor-to-index length ratios, and views the PNGs. The smoothing distance chosen is written where the slope readout idea (`2026-12-07-tap-a-point-to-read-its-slope.md`) can reuse it.
