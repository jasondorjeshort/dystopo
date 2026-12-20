# 0080. Roads draped over the land in the sky views, major roads first

Date: 2026-12-04
Status: accepted

Record: proposal `../proposals/0080-the-map-draped-in-the-panorama-major-roads-first.md` and
`../proposals/0080-critic-review.md`.

## Context

The owner, 2026-12-01: "looking down off a peak at roads is very normal"; a proposal, major roads first. T420 wrote it
with a measurement spike (`devtool panorama-roads`, merged as a spike) and a benchmark (skyline apps draw no roads;
orbit 3D maps drape the map behind a layer toggle); the critic (0 blocking, 6 serious, 5 minor) was answered in full,
three objections with changes. Measured on the desktop from public viewpoints: the names read already holds 234 to 243
tiles (about 4.1 MB) a place, whose `transportation` layer decodes in 35 to 42 ms into 25k to 31k road vertices; one
line-of-sight ray per vertex costs 0.5 to 0.9 s; a polar table bracketing the certain cases leaves 17 to 25 percent of
vertices to the ray at 128 rows, the certain cases off the ray by 0.1 to 0.7 percent; from Paradise no major road is in
sight, from the St. Helens and Rainier summits 62 to 64 percent of major-road points are, mostly in a band under a
degree near the far skyline.

The owner's answers, 2026-12-04, by multiple choice: roads **on by default**; **major roads everywhere plus secondary
within about 30 km** in the first build; **no labels**, a tap names the road; the Roads row in **both the picture and
the List view**; and "Horizon and panorama should likely display the same in this! Rule (guideline) of symmetry!",
which reverses the proposal's Horizon-view divergence.

## Decision

1. **The visibility test** (proposal option C with A): the view range's sweep keeps, per bearing bin of the 0.5 degree
   sweep only, the highest tangent at distance at most `r_k` for 128 rows spaced geometrically from 1 km to the view
   range, recorded as samples land (refined samples at their own distance) and prefix-maximised at the ray's end
   (`RayMarch.maxTangent` gains an optional rows array; the returned tangent, distance and every drawn skyline are
   unchanged; the 3, 10 and 30 km sweeps stay separate, their goldens untouched). Per vertex: below the row short of it,
   hidden; at or above the row past it, visible; between, one ray marched as the sweep marches (crest refinement on)
   decides. 369 kB a place. Roads wait for the 0.5 degree sweep.
2. **Draw order**: each road run is drawn just after the ground layer of its range band, before the nearer layers
   (`PanoramaScene.layers`, far to near); labels and marks above everything.
3. **Data** (S1): the `transportation` layer of the tiles the names read already reads (z12 to about 27 km, z11 to
   about 53 km, z10 beyond, at 100 km and 47 degrees north), under the names purpose, the same row, **no new online
   read, no new holding, no new data flow**; online and offline where the names are, with their limits (none aloft).
   Classes: motorway, trunk, primary everywhere; **secondary within 30 km**; `*_construction` and ferries out by exact
   class match. `Holdings` gains no purpose; `/agree` gains a `roads` line per view (sources and zooms, equal to the
   names' by construction).
4. **Tunnels**: never drawn. Areas and the cache hold public tiles, which carry `brunnel` from z7. The project's packs
   carry it from z12 only (`tilebuild/PROFILE.md`): until the tilebuild follow-up adds `brunnel` at z10 and z11, a pack
   member's z10 and z11 roads are drawn only where that pack's own z12 tiles show no tunnel within two z12 units. A
   fixture: the Mont Blanc tunnel is never drawn, from public tiles or the `montblanc` pack.
5. **Both sky views, symmetrically**: the Panorama and the Horizon view draw the same roads from the same data and the
   same test, behind one synced key `skyRoads` (ADR 0068: the sky views are one owner with one key), with a "Roads" row
   beside Satellites, Peaks, Sun and Flights in each view's Layers panel and in the List view's toggles. The Horizon
   view draws them wherever it draws ground (its look-down view, and the ground side of its ring); where its round plot
   shows only sky, no road falls in view. A divergence found in the build is reported with screenshots, not decided by
   the implementer (the owner's symmetry guideline).
6. **What the user sees**: on by default; no labels on the view; a tap on a road shows its name and number on the card
   the peaks use, from `transportation_name` in the same tiles. Colours and widths start at the spike's (motorway
   red-orange, trunk orange, primary amber, secondary a lighter amber; opacity falling with distance to 40 percent at
   the range; 2.4, 2.0, 1.7 dp at 3 km falling with the square root of distance, at least 0.6 dp), for the owner to
   adjust from the build's screenshots (ADR 0031). A setting because the apps split (ADR 0044).
7. **The roads line**: under the Roads row, one sentence naming why roads are missing and the lift, so "none in sight"
   never reads as "no data": none in sight; no offline map covers the view (Offline maps); the online data limit is
   reached (Settings › Sources); mobile data is off for the online map (Settings › Sources); not read while flying
   (lifted on landing). Wording is the owner's to adjust (proposal U2 lists the first strings).
8. **Agent-drivable**: `devtool panorama --roads` (replacing the spike) with `--reference` running every vertex by ray;
   `GET /panorama` and the Horizon view's route report `roads` (counts by class and band, visible, drawn, the test's ms,
   rows, ambiguous, rays, sources, zooms, `reason`); `POST /panorama?roads=1|0`; a `features-sky` step reads
   `roads.reason` and the counts at the Rainier pack's summit, in both views.
9. **Code**: pure `shared/.../horizon/DrapedLines.kt` (lines from decoded tiles, densified, stood on the terrain,
   decided, directions out); the rows in `RayMarch` and `LayeredSkyline`; `PanoramaScene.Layer` gains its band's runs;
   on the phone the views decode `transportation` with the peaks and stroke one path per class per band.

**Deferred**, each with its trigger: S2, the z7 "Roads for long routes" tiles as the offline fallback for major roads
beyond 10 km where the names purpose has no tile, as a `Holdings` purpose `roadsFallback` with its `/agree` line, after
T434 and T444c (ADR 0079's store swap) merge. The tilebuild `brunnel` at z10 and z11, any time; the z12 subtraction
stands until packs are rebuilt. Labels on the land (up to three numbered roads, L2), when the owner asks. Rivers, lake
shores and town outlines on the same rows and draw order, then trails within 10 km, each its own task. A 3D renderer
(option D), when a third draped layer leaves more than half its vertices ambiguous.

**Out of scope**: drawing the routing graph B (snapped, with heal connectors; rejected); a class or distance picker
(no app has one; ADR 0044, one practice).

## Consequences

Roads cost no download, no holding and no new flow; they appear wherever peak names do. The rows add 369 kB a kept
place and a write per sample to the long sweep; later draped layers reuse them, which raises the exit cost of option
C with each layer, bounded by D's trigger. The pack tunnel rule reads a pack's z12 tiles for its z10 and z11 roads
until packs are rebuilt. The Horizon view gains a layer it did not have, and every sky-view feature from now on is
held to the symmetry guideline.

Supersede when a 3D terrain renderer replaces the 2D scenes, or the public source drops `class` or `brunnel`.

- Prediction, check when the build merges: at the three public viewpoints, the bracket's certain cases differ from the
  reference ray on at most 1 percent of a place's vertices, and the ambiguous share stays at most 30 percent at 128 rows.
- Prediction, check when the build merges: writing the rows costs at most 10 percent of the 0.5 degree sweep's time on
  the emulator, and roads take at most 1.5 s after it at Rainier's summit.
- Prediction, check when the build merges: from Paradise the first build draws secondary roads in sight within 30 km
  (the reason the owner chose them), and the roads line never reads "none read" where the names were read.
- Prediction, check by 2027-03-01: the owner keeps roads on by default after seeing them on the phone.

## Amendment 2026-12-19: water's record of the visible ground (ADR 0087)

ADR 0087 (T544) adds one record of the visible ground to `Horizon.sweep`. Three things here change, the rest stands:
- Item 1: the rows may be derived from ADR 0087's record; the roads build chooses rows or the record by re-running the
  spike's measurement over it.
- Deferred, "Rivers, lake shores and town outlines on the same rows and draw order": water areas (lakes, wide rivers,
  ocean) are ADR 0087's spans; streams, lake shores, town outlines and trails within 10 km are draped lines against the
  record or the rows, each its own task.
- Option D's trigger keeps its wording and gains ADR 0087's countable clauses (a second draw-side correction for the
  record's sampling, or the ground layers passing 8 ms a frame on the emulator).
