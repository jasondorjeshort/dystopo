---
date: 2026-12-02
status: resolved
promoted_to: docs/reference/android-horizon-view.md
area: horizon
---

# Peak marks float above the drawn skyline

## Question

The owner, 2026-12-02, with two Panorama frames of a high range 30 to 80 km away (the place is private): "a lot of peaks really do not line up with the topo... this looks like hundreds of feet of difference", and "I find this more noticeable looking up than down." Bad data, or our maths?

## What was tried

A read-only investigation on the `copernicus` source (30 m) with jshell scripts against the devtool classpath, from Paradise, the rim of Mount St. Helens, south of Mount Adams, Crystal Mountain and the Great St Bernard; single rays and whole skylines at the phone's settings against a fine reference march (0.1% step growth). The projection and the curvature formula were read in the code, not run.

## Result

**Resolved 2026-12-11.** Built and merged in wave 56: T437 (142c909f, 763374dc) snaps each mark to the drawn skyline, and T468 (b65e4f46, 9db1706c) is the 2026-12-05 addendum's tie by distance with the hidden loser; the rule lives in `docs/reference/android-horizon-view.md` and `android-panorama-view.md`. No leftover.


The marks are right; the drawn skyline sags below summits. Mount Rainier from the rim of Mount St. Helens (79.6 km): listed elevation 1.332 degrees, finest DEM summit 1.346, drawn skyline 1.185 to 1.194; the mark is 0.147 degrees (204 m) above the skyline. Mount St. Helens from south of Adams (54 km): 0.110 degrees (103 m).

1. **The ray's step grows to 2% of the distance** (`Horizon.STEP_GROWTH = 0.02`, `shared/.../dem/Horizon.kt`, used by `sweep`): 1.6 km at 80 km, so the ray rarely lands on a top and the skyline takes the highest sample. The angle lost is about slope times step, so it does not shrink with distance and is worst at steep near summits. Whole skylines: median 0.03 degrees, 90th percentile 0.10 to 0.26, worst 0.37. About 130 m of the 204 m above.
2. **The mark uses the listed height, the terrain the DEM** (`Viewshed.kt`, the DEM used only past a 150 m disagreement). Copernicus shaves sharp tops: Grandes Jorasses 4,208 listed against 4,158, Mont Blanc du Tacul 4,248 against 4,202; at 14 km, 50 m is 0.2 degrees. Rounded volcanoes agree within about 20 m.
3. **The coarse far layer** (z9, about 210 m cells past 30 km; `Viewshed.plan`, `BAND_CELL_M`): a median 0.015 to 0.03 degrees, about 30 to 40 m at 80 km.
4. Ruled out: curvature and refraction (one formula, k 0.13, for skyline and marks: `Horizon.dropM`, `RayMarch`, the marks in `Viewshed.kt`).
5. Ruled out: the projection at any pitch or zoom (marks through `LensView.project`, the skyline through `LensOutline.project` with the same `lens.toCamera`; the Horizon view uses `LookDown.plotFraction` for both).
6. Presentation: the triangle straddles the mark (tip 5 dp above, base 3.5 dp below, `PanoramaPlot.kt`); 0.15 degrees is about 3 px at the opening 60 degree view and 16 px zoomed to 10 degrees.
7. Horizontal: the DEM top's bearing is within 0.1 degree of the mark for the volcanoes; OSM node error was not measured (no pack in `out/`).

"More noticeable looking up" fits causes 1 and 2 (steep near summits lose most angle; near peaks sit high above the viewer) and zooming in to look at them; the projection does not depend on pitch.

Prior art: PeakVisor aligns its summit positions to its elevation model (peakvisor.com/en/news/most-precise-mountains.html); USGS published automated location correction of named summits to the DEM (usgs.gov, "Automated location correction and spot height generation for named summits").

## Next (done)

T437: snap each mark to the drawn skyline's local maximum near its bearing (the listed height kept for the text only), refine the march around each new best sample so summits are not stepped over, optionally stand the triangle on the mark; a unit test on a synthetic cone and a devtool gap check from three public viewpoints.

## Addendum 2026-12-05: T437's tie gives a near summit to a hidden peak behind it

The owner, 2026-12-05, with a Panorama frame about 5 km from a ridge (the place is private): the nearer, slightly lower summit is the skyline; a higher summit about 400 m behind it is just out of sight. The app drew the hidden peak's mark on the ridge's top and the near peak's mark floating above the ridge.

Read in the code (not yet measured):

1. Both peaks snap to the same skyline bin: `snapOne` accepts skyline ground within `SNAP_DEPTH_M` (600 m) of a peak's own distance, so the far peak counts as standing on the near ridge.
2. The tie in `snapMarks` keeps the higher listed peak (T437's rule for the Grandes Jorasses' points), so the far peak takes the point and the near peak reverts to its own angle (listed height and node position), above the drawn line.
3. Likely also: the far peak passes the sight test on its listed height plus `PEAK_TOLERANCE_M` (10 m) where the DEM would hide it.

Next (the owner, 2026-12-05: a wave 56 task): the tie goes to the peak whose distance best matches the skyline ground's (`horizon.distanceM`) at that bin; a losing peak is hidden when it is behind the ridge, else drawn on the line at its own bearing, never above it; the sight test re-checked with the DEM height where the listed height alone makes a peak visible. Unit tests on a synthetic two-summit ridge at 5 km (near lower summit, far higher one 400 m behind) and on T437's Grandes Jorasses case.
