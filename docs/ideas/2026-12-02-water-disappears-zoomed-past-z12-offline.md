---
date: 2026-12-02
kind: bug
related: [2026-11-22-a-downloaded-map-must-never-make-the-view-worse-than-online.md]
---

# Offline, over a large lake, the water disappears when zoomed in past about z12.9

The owner, 2026-12-02: "Zooming in too much as we fly across [a large lake] makes the water disappear. Z12 (12.9) works then anything beyond that shows blank (or some random boundaries)."

Seen on a flight, offline, with the map from tiles viewed earlier: a large water body draws up to z12.9; beyond it the map is blank or shows stray boundaries. Suspects: the cached tiles stop at z12 and the overzoom draws badly, or the water polygon is clipped per tile.

To reproduce: cache a view of a public lake from `areas.json`, go offline, view at 12.9 and 13.5. Anchors: `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/TileService.kt`, `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/ContourCache.kt`, the tile-only path in `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/areas/AreaDownload.kt`. Compare with the online view (the related idea's rule).

Plan: one implementer (Opus-class) to reproduce, find the root cause and fix it when small, otherwise record a finding.
No board task covers it; wave 56's T444c, T443c and T443d own `AreaDownload.kt` (only read it here; a fix in
`TileService.kt` or the style's overzoom path is clear of them). Steps: on the emulator, hold or cache a public lake view
(Bonneville from `areas.json`, or a lake in `rainier`/`glacier`), go offline, load the view at z12.9 and z13.5 through the
debug routes and take PNGs; compare with the online render at the same views. Check which tiles are served (the cache's
deepest zoom, whether `TileService.kt` overzooms the z12 tile or returns a 404 or empty tile; `ContourCache.kt`) and
whether a water polygon is clipped per tile in the pack or in the style's `water` layer maxzoom. Fix the cause, add a test
(a tile-service test of the overzoom of a water-only tile, or a golden under `StyleParityTest`) and keep the online view
unchanged. Report PNGs before and after. Out of scope: the "never worse than online" rule generally (the related idea).
