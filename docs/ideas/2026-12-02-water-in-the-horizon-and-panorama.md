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

Map data in the sky views is decided but not built: ADR 0080's draped roads are the board's Later (T420's follow-up; no
`DrapedLines.kt` yet), so water shares their prerequisites (the tile read, the class lookup) and is planned beside them.
The colour ramp is shared with `2026-12-02-distance-shading-more-distinctive-and-in-the-horizon-view.md`: plan both together.

## Survey (2026-12-19, Sonnet-class, read-only; timings and coordinates unverified)
- The views hold outlines only: `LayeredSkyline` is one `HorizonProfile` per range (3, 10, 30 km, the view range), and
  `PanoramaPlot.drawGround` fills each ring in one tint (far 0xc9bca7 to near 0x4a3f36; the sky is pale blue, so water's
  blue must stay distinct from it). No ground point per pixel is kept.
- The visibility test is the sweep's own: `RayMarch` marks a sample seen when its tangent beats the running best
  (`Horizon.kt` about `:392`). Recording the visible spans (bearing bin, angle low and high, class, distance) in the long
  sweep, against a class grid rasterised from the `water` polygons on each DEM `MercatorWindow`, colours water at the
  DEM's own height: a lake behind a ridge fails, a lake below an overlook passes, and painter's order inside a band is
  not needed. This is close to ADR 0080's rejected option D, so the build squares it with ADR 0080's rows first.
- Ocean is NaN in the DEM: where the class is ocean and the DEM has no data, the sweep takes 0 m (EGM2008).
- Data at range (47 N): z12 to about 27 km, z11 to about 53 km, z10 to about 107 km, z9 beyond. `water` holds lakes and
  wide rivers from z6 (small polygons dropped below z13, so lakes narrower than a few hundred metres vanish past about
  50 km); streams are lines. `landcover` is z7 to z14, merged and thinned below z13: blobs at z10 to z11 and a change at
  each band switch, so land colour would go blotchy at range. A z7-only Roads area holds no usable water; the world
  overview (z0 to z5) has Natural Earth lakes and ocean only.
- Practice: one peak-identification app draws water and land textures in its 3D panorama; aerial perspective (paler,
  less contrast with distance) is the usual depth cue. Keep water's luminance inside the land ramp and fade it toward
  the layer's grey, not the sky's blue, or a far lake merges with the sky.
- Test viewpoints proposed (coordinates to check against the DEM): a Lake Louise lakeside; a summit above Lake Thun;
  an ocean coast at sea level; Moraine Lake hidden behind a ridge from Lake Louise (the negative case); a wide river
  from Crown Point above the Columbia; the existing `dead-sea`, `flevoland`, `fiordland` and `table-mountain`.

## Open
- Water's spans against ADR 0080's rows: one mechanism for roads and water, or two.
- Phone timings of the class grid and the water decode.
- The land-cover switch waits on a per-band coverage measurement, the roads build, the shared fade ramp (the owner's
  choice with the distance-shading idea) and the map-matching colours (`MapOptions.kt`'s classes; a StyleParityTest-style
  check).

Plan: water first, built by class (shape 3), in wave 60 (the owner, 2026-12-19: "I think we can fit this into 60"; the
draft `out/w60/plan.md` in the second checkout, T544 to T547 there [no-check: scratch, regenerable]). The land-cover
classes ride in the same table behind a debug switch only, no user setting, so sizing, sampling and colours are tuned
with everything drawn together (the owner: "It's how all the things draw together that's going to need some trial and
error to get things like sizing, sampling, and colors right"; no strong opinion on roads or terrain type). Roads (ADR
0080's rows, lines) stay in the board's Later; the proposal keeps the shared read open for them. Four passes, about 3.2:
(0) a short proposal and critic squaring visible spans with ADR 0080's rows, an ADR amendment out of it (0.4);
(1) `shared` (1.0, land-cover classes in the table): a pure class grid on each DEM window, optional span capture in the long sweep (the 3, 10 and 30 km
sweeps and their goldens untouched), the ocean rule, a class-to-colour table as data; tests: a synthetic lake, a ridge
hiding a lake, a lake below a summit, ocean; `devtool panorama --water [--reference]` (JSON spans, ms, class counts, a PNG,
a brute-force check);
(2) the phone (1.2, `?classes=all` for debug): the `water` layer in the peaks' tile read, the spans drawn between the ground fills in the Panorama
and the Horizon view alike (ADR 0080 item 5); a synced `skyWater` setting, on by default, beside Peaks and Sun in the
Layers panels and the List, with a "why no water" line; `GET /panorama` and `GET /horizon` `water` (counts, spans, ms,
sources, zooms, reason) and `POST /panorama?water=1|0`;
(3) checks (0.6): the new `areas.json` viewpoints checked against the DEM, a `features-sky` step with frames at them,
the docs, and the fade ramp agreed with the distance-shading idea. Water's blue, its fade and the setting's strings are
built in alpha and shown (ADR 0031). "Colour land like the map" is a later switch, off by default, on the Open list's
conditions.
