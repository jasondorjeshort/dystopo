---
date: 2026-12-02
kind: feature
related: [2026-11-22-flights-have-two-switches-and-the-map-view-has-no-way-to-hide-them.md]
---

# Water drawn in the Panorama and Horizon view

The owner, 2026-12-02: "pano and horizon mode should show water. Flying over lakes this would be very nice. If sky remains white, water could be blue ... area ... when you can actually see water similar to the current distance shading, not just marking a stream that has 0 width (we should also have an option to show streams though)."

Wanted: lakes and wide rivers as filled areas (blue), shaded by distance like the land, only where the water is actually visible from the viewpoint; streams (zero width) a separate option.

Anchors: the sky views' layers `shared/src/commonMain/kotlin/io/github/jasondorjeshort/dystopo/horizon/HorizonLayers.kt`, `shared/src/commonMain/kotlin/io/github/jasondorjeshort/dystopo/horizon/LayeredSkyline.kt`, `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/panorama/PanoramaLayers.kt`, `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/panorama/PanoramaPlot.kt`; the water polygons would come from the map's vector tiles (tile-only areas as well as packs; `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/horizon/HorizonData.kt` shows how peaks are read). No water layer exists in the views today.

## Open
- The visibility test for a flat surface; what an offline area holds at low detail.

Plan: one read-only survey first, priority medium-high (the owner, 2026-12-11: "This should be highish priority imo... This probably needs new debugging locations (worldwide) chosen, like in Lake Loise or places looking down ON a lake"). It settles how to test that a flat water polygon is seen from the viewpoint against the layered skyline, what the water polygons hold in a tile-only area and a low-detail pack, and proposes public test viewpoints worldwide (a lakeside such as Lake Louise, points looking down on a lake) as `areas.json` entries. The coordinator writes the build Plan from it.
