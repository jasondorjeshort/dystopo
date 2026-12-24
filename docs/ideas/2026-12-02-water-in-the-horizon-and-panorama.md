---
date: 2026-12-02
kind: feature
related: [2026-11-22-flights-have-two-switches-and-the-map-view-has-no-way-to-hide-them.md]
---

# Water drawn in the Panorama and Horizon view

The owner, 2026-12-02: "pano and horizon mode should show water. Flying over lakes this would be very nice. If sky remains white, water could be blue ... area ... when you can actually see water similar to the current distance shading, not just marking a stream that has 0 width (we should also have an option to show streams though)."

Wanted: lakes and wide rivers as filled areas (blue), shaded by distance like the land, only where the water is actually visible from the viewpoint; streams (zero width) a separate option.

Anchors: the sky views' layers `shared/src/commonMain/kotlin/io/github/jasondorjeshort/dystopo/horizon/HorizonLayers.kt`, `shared/src/commonMain/kotlin/io/github/jasondorjeshort/dystopo/horizon/LayeredSkyline.kt`, `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/panorama/PanoramaLayers.kt`, `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/panorama/PanoramaPlot.kt`; the water polygons would come from the map's vector tiles (tile-only areas as well as packs; `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/horizon/HorizonData.kt` shows how peaks are read).

## Built (wave 59)

Water (ocean, lakes, wide rivers, ponds) in both sky views, blue, faded toward the layer's grey with distance, only where
the sweep sees it: ADR 0087 (one record of the visible ground, classes attached after the sweep), built in T545 (`shared`,
`devtool panorama --water`), T546 (the phone, the debug routes) and T547 (the public viewpoints in `areas.json` tagged
`sky-water`, the `features-sky` step `sky-water`; `docs/reference/android-horizon-view.md`); the synced `skyWater`
setting in T548. The fade ramp is shared with `2026-12-02-distance-shading-more-distinctive-and-in-the-horizon-view.md`
(its `Use:` line).

## Open

What the build left, each wanted in the owner's words above or named by ADR 0087:
- Streams, the owner's "option to show streams": zero-width lines, out of ADR 0087's scope; they are draped lines, built
  against the record or ADR 0080's rows with the roads (the board's Later).
- "Colour land like the map", a later switch, off by default (ADR 0087 Deferred names these conditions): a per-band
  coverage measurement of `landcover` (z7 to z14, merged and thinned below z13: blobs at z10 to z11 and a change at each
  band switch, so land colour may go blotchy at range), the roads build, the shared fade ramp, and the map-matching
  colours held to `MapOptions.kt`'s classes by a StyleParityTest-style check. The classes are drawn today under the
  debug `classes=all` only.
- Narrow water the record's sampling misses (ADR 0087's T546 prediction, missed at `table-mountain` and Rainier's summit;
  T547 measured 8 of 55 shapes in sight to 30 km untouched from `niederhorn` and 14 of 120 from `crown-point`): a finer
  record (ADR 0087 Consequences, thinning) if it shows on the phone.

Plan: streams only, one Opus-class pass after ADR 0080's roads build, which makes `.../horizon/DrapedLines.kt` and is not built yet.
(1) `shared`: the draped lines also take `waterway`: rivers from the names read's tiles, streams within about 10 km from z13. Public
tiles hold no stream below z13 (counted in cached tiles, 2026-12-24) and the names read stops at z12 (`TileClasses.finest`), so z13 is
read from maps held on the phone only, never online (ADR 0087 item 6). No tunnels, no river line inside a water polygon.
(2) App: a synced "Streams" switch beside Water in the sky views and the List, off by default (the owner's word was "option"), with a
line saying why none show. (3) `streams` in `GET /panorama` and `GET /horizon`, a debug switch and a `devtool panorama` flag.
Verify: unit tests (behind a ridge, a tunnel, a river in a lake); PNGs and phone frames at `rainier` and `niederhorn`; skylines unchanged.
Out of scope: names, drainage lines, the camera look, the other two items above. On landing, remove this block and the streams item but
keep the file: land colour still needs its coverage measurement and the roads, the finer record a sighting on the phone.
