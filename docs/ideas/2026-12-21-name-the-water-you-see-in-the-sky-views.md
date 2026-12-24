---
date: 2026-12-21
kind: feature
related: [2026-12-02-water-in-the-horizon-and-panorama.md]
---

# Name the water you see in the sky views

Source: coordinator (claude-opus-5-5), a wave close; offered and accepted by the owner; not sanity-checked.

Tapping a lake or the sea in the Horizon view or the Panorama names it with its distance ("Lake Thun, 14 km"): the
record of visible water (ADR 0087) joined with the names tiles' water labels. Anchors:
`shared/src/commonMain/kotlin/io/github/jasondorjeshort/dystopo/horizon/SkyGround.kt`, `SkyNames.kt` beside it.

Plan: one Opus-class pass. (1) `shared`, a pure lookup beside `SkyGround.kt`: a bearing and angle give the water span, the distance of the
ground at that angle (from the record's rises) and the shape there (`TileClasses.shapeAt`). Its name is the `water_name` label inside the
shape, tried at that zoom and then at the coarser ones already read, as a lake cut at a tile's edge may have its label in the next tile.
Read labels as lines as well as points: public tiles give lakes as lines up to z13 (counted in cached tiles, 2026-12-24). A river takes
its `waterway` line's name; with no label the class is said ("Lake, 14 km"). (2) App: in both views (`PanoramaPlot.kt`,
`HorizonScreen.kt`) a tap on drawn water that hits no peak, flight, satellite or sun shows a card like `PickedPeak` (`SkyViewParts.kt`).
(3) A debug pick by bearing and angle on both views' routes and on `devtool panorama --water`. Verify: `SkyGroundTest` (a label in the
next tile, a line label, a river, none); frames at `niederhorn` (Lake Thun), `crown-point` (the Columbia), `cannon-beach` (the sea).
Out of scope: names drawn without a tap, streams, the camera look (it draws no water), any new online read. Strings in the report.
