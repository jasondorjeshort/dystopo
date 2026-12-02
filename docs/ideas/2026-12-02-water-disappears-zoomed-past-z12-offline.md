---
date: 2026-12-02
kind: bug
related: [2026-11-22-a-downloaded-map-must-never-make-the-view-worse-than-online.md]
---

# Offline, over a large lake, the water disappears when zoomed in past about z12.9

The owner, 2026-12-02: "Zooming in too much as we fly across [a large lake] makes the water disappear. Z12 (12.9) works then anything beyond that shows blank (or some random boundaries)."

Seen on a flight, offline, with the map from tiles viewed earlier: a large water body draws up to z12.9; beyond it the map is blank or shows stray boundaries. Suspects: the cached tiles stop at z12 and the overzoom draws badly, or the water polygon is clipped per tile.

To reproduce: cache a view of a public lake from `areas.json`, go offline, view at 12.9 and 13.5. Anchors: `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/TileService.kt`, `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/ContourCache.kt`, the tile-only path in `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/areas/AreaDownload.kt`. Compare with the online view (the related idea's rule).
