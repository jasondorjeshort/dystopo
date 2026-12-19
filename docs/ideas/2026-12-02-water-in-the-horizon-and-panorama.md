---
date: 2026-12-02
kind: feature
related: [2026-11-22-flights-have-two-switches-and-the-map-view-has-no-way-to-hide-them.md]
---

# Water drawn in the Panorama and Horizon view

The owner, 2026-12-02: "pano and horizon mode should show water. Flying over lakes this would be very nice. If sky remains white, water could be blue ... area ... when you can actually see water similar to the current distance shading, not just marking a stream that has 0 width (we should also have an option to show streams though)."

Wanted: lakes and wide rivers as filled areas (blue), shaded by distance like the land, only where the water is actually visible from the viewpoint; streams (zero width) a separate option.

Anchors: the sky views' layers `shared/src/commonMain/kotlin/io/github/jasondorjeshort/dystopo/horizon/HorizonLayers.kt`, `shared/src/commonMain/kotlin/io/github/jasondorjeshort/dystopo/horizon/LayeredSkyline.kt`, `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/panorama/PanoramaLayers.kt`, `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/panorama/PanoramaPlot.kt`; the water polygons would come from the map's vector tiles (tile-only areas as well as packs; `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/horizon/HorizonData.kt` shows how peaks are read). No water layer exists in the views today.

## Colour by class, water first (the owner, 2026-12-19)

The owner, 2026-12-19: water (ocean, lakes) in a watery blue instead of the land's greys; "The counter argument I suppose is
that this means bringing in map data as well as topographic, at which points you might want to use the same map shading
colors the underlying map uses (green and brown depending on terrain coverage)"; then "even if we just do water first
(likely)".

Three shapes were weighed:
1. Water only, blue and shaded by distance, land grey. The landmark people look for; one class; reads in sunlight.
2. Every map class in the map's colours (`MapOptions.kt` maps `wood`, `wetland`, `rock` and `glacier` to the land-cover
   group, plus water), fading toward the sky colour with distance (aerial perspective, a depth cue of its own). It matches
   the map, but the pictures get busier, each sweep reads more polygons, and far ground comes from low-zoom tiles whose
   land cover is coarse, so colour may go blotchy or stop in bands at range where the grey ramp now carries depth.
3. The direction taken (the coordinator's recommendation, the owner's "water first (likely)"): the renderer colours by
   the ground class at the point each ray meets, so the class-to-colour map is data; water ships first; "Colour land like
   the map" follows as a switch once the survey shows what low-zoom land cover holds at 50 km and beyond.

Map data in the sky views is already decided (roads draped by ADR 0080); the open part is how many classes get colour.
The colour ramp is shared with `2026-12-02-distance-shading-more-distinctive-and-in-the-horizon-view.md`: plan both together.

## Open
- The visibility test for a flat surface; what an offline area holds at low detail.
- Whether the sky views' renderer knows the ground point behind each pixel or column (which makes each extra class cheap).
- What water and land cover the tiles hold at the zooms the far bands read.

Plan: one read-only survey first (widened 2026-12-19 by the owner's word, launched that day), priority medium-high (the
owner, 2026-12-11: "This should be highish priority imo... This probably needs new debugging locations (worldwide) chosen,
like in Lake Loise or places looking down ON a lake"). It settles how to test that a flat water polygon is seen from the
viewpoint against the layered skyline; whether the renderer knows the ground point per pixel or column; what water and
land-cover polygons hold in a tile-only area and a low-detail pack at the zooms each distance band reads; how terrain and
sky apps colour distant land and water; and proposes public test viewpoints worldwide (a lakeside such as Lake Louise,
points looking down on a lake) as `areas.json` entries. The coordinator writes the build Plan from it: water first, built
by class (shape 3 above).
