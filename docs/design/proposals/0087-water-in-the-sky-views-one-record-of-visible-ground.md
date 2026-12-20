# 0087. Water in the sky views: one record of the visible ground for areas and draped lines

Date: 2026-12-19
Status: under review

## Question

How water (lakes, ocean, wide rivers), and later the land-cover classes, get drawn in the Panorama and the Horizon view,
and whether that shares one mechanism with ADR 0080's draped roads (decided, not built). Today the views keep outlines
only: `LayeredSkyline` holds one `HorizonProfile` each at 3, 10 and 30 km and at the view range, and
`PanoramaPlot.drawGround` fills each ring in one `PanoramaTints` grey; no ground point is kept per pixel or per sample.
Water is wave 59's (T545 to T548), roads stay in the board's Later, so the choice made now is the one roads inherit. In
ten years the right answer is one record of what each ray saw, read by every layer drawn on the land (areas, lines,
points), with a 3D renderer the only thing that replaces it.

## Constraints that matter here

- Platforms, licensing, offline first, agent-drivable, agents write the code, the design goals (ADR 0025); `shared`
  `commonMain` stays pure Kotlin.
- ADR 0080 item 1: the returned tangent, distance, `reached`, `empty` and every drawn skyline stay unchanged; the 3, 10
  and 30 km sweeps and their goldens untouched.
- ADR 0080 item 3 and the idea's Plan: water comes from the `water` layer of the tiles the names read already reads
  (z12 to about 27 km, z11 to about 53 km, z10 to about 107 km at 47 degrees north: `Viewshed.peakBandM`), under the
  names purpose, no new online read, holding or flow. Land cover is decoded only behind a debug switch (`?classes=all`).
- ADR 0080 item 5: both views alike; filled classes are drawn between the ground fills (after their band's fill, before
  the nearer bands'), faded toward the land's grey, never toward the sky's blue.
- Ocean is NaN in the DEM: it is taken as 0 m (EGM2008) for the spans only.
- The Panorama sweeps coarse first, then finer (`PanoramaAim.STEPS`: 1, 0.5, 0.25, 0.1 degrees); ADR 0080 kept rows on
  the 0.5 degree sweep only.
- Land cover goes blotchy past z12 (the survey); that limits the debug switch's look, not the mechanism.

## Prior art

From the survey of 2026-12-19 recorded in `docs/ideas/2026-12-02-water-in-the-horizon-and-panorama.md` (Survey, Open,
Plan); no new survey (ADR 0044: the choice is in doubt but the technical variant already ran). Practice: one
peak-identification app draws water and land textures in a 3D panorama; skyline apps draw no map data; aerial
perspective (paler, less contrast with distance) is the usual depth cue, and water must fade toward the ground's tone or
a far lake merges with the sky. Technically, every 2D answer reduces to the running maximum along a ray: a sample is seen
when its tangent beats the best so far (`RayMarch.maxTangent`, `shared/.../dem/Horizon.kt`, the `t > best` test about
line 392). ADR 0080's rows quantise that maximum at 128 distances; the survey's spans record where it rises.

## What the code says (read, not run)

- The sweep marches each bin outward; `best` rises at a sample (`t > best`) or at a crest climb (`climbT` at `climbS`,
  a distance before the current sample, T437). Blocks wholly below `max(best, floorTan)` are skipped and the ray exits
  when no farther ground can beat the line: everything skipped is hidden, so a record of the rises loses nothing seen.
- Samples per ray: one-cell steps to about 50 cells, then 2 percent growth: some 290 more to 100 km, so at most about
  350 rises per bin (every sample a rise only on ground rising steadily away), usually far fewer.
- A layer with any NaN cell is never skipped (`TerrainLayer.skippable`), so ocean windows are marched sample by sample:
  the NaN branch is where the ocean rule hooks in.
- The windows (`Horizon.windowsTo`) stay under about 1,300 cells a side; at 100 km some 2.3 million cells in all, so a
  class grid of one byte per DEM cell is about 2.3 MB.
- The `water` layer carries `class` ocean, lake, river, pond (`tilebuild/PROFILE.md`); `routing/WaterAlong.kt` already
  decodes it for lakes and ponds.

## Options

### A. Two mechanisms: the survey's spans for areas, ADR 0080's rows for lines

What it is: the long sweep gains two optional outputs. Spans: a class grid rasterised from the `water` polygons on each
DEM `MercatorWindow`; at each rise the class at the sample is read and consecutive rises of one class are merged into a
span (bin, angle low and high, class, nearest distance). Rows: as ADR 0080 item 1, 128 prefix-max tangents per bin from
1 km to the range, a bracket per road vertex and one ray for the ambiguous ones.
Constraints: unchanged outputs (both are side records); no new read; spans drawn per band after its fill.
Cost: spans about 0.3 of T545's 1.0; rows stay roads' own cost later. Two writes per sample in the long sweep once both
exist. Risks: two records of the same function, which can disagree (rows at 128 distances, spans at every sample), so a
road crossing a lake shore may show on water the spans call hidden.
Exit cost: low for each alone; dropping either later rewrites its consumer.
Moving parts: a class grid and span list (water); a row table, a bracket and a ray pass (roads).
User settings: `skyWater`, `skyRoads`; the mechanism none.

### B. One mechanism: ADR 0080's rows for both

What it is: build the rows first (roads' T420 follow-up), then draw areas from them: per bin, intersect the water
polygons with the ray (entry and exit distances), take the water's height from the DEM (0 m for ocean), and decide the
visible part of each crossing against the rows; between rows, march a ray.
Constraints: unchanged outputs; no new read.
Cost: the rows (roads' build) brought forward before any water, then polygon-ray intersection per bin (720 bins at
0.5 degree times every polygon a bin crosses) plus rays for the ambiguous crossings. Water would slip a wave (the
board's note on T545 and T547).
Risks: it assumes a flat surface between entry and exit; land cover is not flat, so the debug classes would need the
DEM sampled along each crossing, which is the march again. A 128-row bracket over a lake 40 km out leaves most of its
edge ambiguous (rows some 3 km apart there).
Exit cost: low (rows are ADR 0080's anyway), but the area pass is thrown away when land cover arrives.
Moving parts: the rows, a polygon-ray intersector, an ambiguous-ray pass for areas.
User settings: as A.

### C. One record: the rises of the running maximum, with their class (recommended)

What it is: the long sweep, when asked, keeps per bin the list of rises: each time the running maximum rises, its
distance, tangent and class (one byte from the class read; `land` where no polygon covers the sample). A crest climb is
inserted at its own distance and drops later rises it now covers, so the list stays one monotone step function. From it:
- **Spans** (water now, land cover behind the switch): consecutive rises of one non-land class merge into a span; its
  angles run from the rise before to its last tangent, its distance is its first rise's (for the band and the fade).
- **Draped lines** (roads later; streams, shores, trails after): the prefix maximum at any distance is a binary search in
  the list, exact at the sweep's own samples. ADR 0080's bracket stays, but over the two neighbouring bins instead of
  over rows: hidden in both, hidden; visible in both, visible; else one ray.
- **The ocean rule**: a second maximum, `seen`, starts equal to `best`; where a sample is NaN and the class read says
  ocean, `seen` takes the tangent of 0 m. Rises are recorded against `seen`; `best`, `bestS`, `reached`, the step count
  and the skip and exit tests keep reading `best` (`seen >= best`, so what they skip is still hidden), so item 1 holds.
- **The class read** is an interface (`classAt(gx, gy, distancePx)`), first backed by the survey's grid on each DEM
  window, rasterised from the polygons decoded with the peaks; a lookup on demand at the rises is the fallback should the
  grid cost too much on the phone (only rises and NaN samples ask).
Constraints: unchanged outputs (a side record, off by default; the goldens run without it); no new read (the names
tiles' `water`, and `landcover` only with the switch); drawn per band after the fill; fading is the table's.
Cost: T545 as sized (1.0): the record, the grid, the table, the tests. Roads later read the record instead of building
rows: ADR 0080's rows, their 369 kB and the row write are not built. Memory: at most about 350 rises a bin (9 bytes
each: distance and tangent as floats, the class) is 2.3 MB at 0.5 degree in the worst case; typical counts are a claim
to measure. The 128 rows stay derivable from the list in one pass, which bounds the memory risk.
Risks: a lake narrower than a sample step is missed (600 m steps at 30 km; z10 and z11 tiles drop such lakes anyway);
the class at a rise stands for the ground since the rise before (a shore drawn up to a sample early); 0.5 degree bins show
as columns unless the draw joins same-class spans of neighbouring bins into quads (pass 2's job). At 0.1 degree the
record is five times larger: kept for the finest sweep only, a coarser one's dropped.
Who else: the record is the classic horizon-occlusion buffer of 2D terrain renderers (the floating horizon); the
survey's practice (aerial perspective, a texture in 3D) is the look, not the method.
Exit cost: low. Rows are one pass over the list; a 3D renderer (D) would replace the record and keep the class table,
the tile decode and the colours.
Moving parts: one optional record in `RayMarch` and `LayeredSkyline`, a class grid per window, a class-to-colour table
as data; roads add a vertex test over the record, no second structure.
User settings: `skyWater` (on by default, the idea's Plan; the apps split, ADR 0044), later `skyRoads` (ADR 0080);
land cover a debug switch only (the owner, 2026-12-19); the record, the grid and the bracket are not settings (one
practice, ADR 0044).

### D. A 3D terrain renderer (ADR 0080's option D)

What it is: a mesh from the DEM windows with a class (and later road) texture, drawn with a depth buffer: visibility of
every layer per pixel.
Constraints: replaces the 2D scenes (ADR 0080's supersession trigger); `shared` keeps the mesh build, the drawing moves
to a platform renderer; the goldens and `StyleParityTest`-style checks start over.
Cost: several waves; a renderer per platform (iOS later). Risks: battery and memory on the phone; the skyline outline
and the peak marks re-derived from a mesh.
Exit cost: high (a renderer and its tests). Moving parts: a GPU path, mesh building, texture baking per band.
User settings: none new by itself; a "3D" switch only if both scenes lived side by side (not wanted).
Trigger not fired: no draped layer is built yet.

## Recommendation

C: one record of the visible ground per bin (the rises of the running maximum with their class), from which water's
spans are drawn now and roads' vertex test reads later. It is the survey's span capture taken one step further: record
every rise, not only the coloured ones, and ADR 0080's rows become a view of it rather than a second write. It meets
item 1 (a side record against a second maximum for the ocean), needs no new read, draws both views from one list, and
leaves land cover to a switch on the same table. Against A it removes a second record that can disagree with the first;
against B it does not hold water behind roads or assume flat ground.

First step (T545): the record in `RayMarch.maxTangent` behind an optional argument, the class grid on each window, the
ocean rule, the class-to-colour table; tests on a synthetic lake, a ridge hiding a lake, a lake below a summit, ocean
from a coast, and one that the profile is bit-identical with and without the record; `devtool panorama --water
[--reference]` reporting the rises per bin (mean, max), the record's bytes and ms, the spans, and a brute-force check.

What ADR 0080 should become (the coordinator's amendment):
- Item 1: "the view range's sweep keeps, per bin, the rises of its running maximum (distance, tangent, class; ADR 0087)
  instead of 128 rows; a vertex is decided over its two neighbouring bins, else by one ray. The rows are derivable from
  the record if its memory asks for them." The measured predictions keep their numbers and read "ambiguous" as the
  two-bin bracket's.
- Deferred, "Rivers, lake shores and town outlines on the same rows and draw order, then trails within 10 km" becomes:
  "Water areas (lakes, wide rivers, ocean) as spans of the visible-ground record (ADR 0087, wave 59); streams, lake
  shores, town outlines and trails within 10 km as draped lines tested against the same record, each its own task."
- Option D's trigger, "when a third draped layer leaves more than half its vertices ambiguous", becomes: "when a
  draped-line layer leaves more than half its vertices to the ray, or when the owner rejects the spans' bin steps in
  the frames after the drawing joins neighbouring bins."

## What would change this recommendation

- The rises per bin at the public viewpoints (Rainier's summit, Paradise, Mont Blanc) average over about 120 on the
  emulator, or the record costs more than 10 percent of the sweep's time: then derive the rows (C keeps its spans, roads
  read rows) or record spans only (A).
- The class grid costs over 300 ms on the emulator at a 100 km range: the lookup on demand first; if that also fails,
  water at the 30 km sweep's reach only.
- Frames show lakes cut at band switches (z12 to z11 to z10 coverage changing) worse than the ground's own grey steps:
  the class read samples one zoom across a band, not the record's fault, but it may push the look toward D.
- The two-bin bracket leaves more road vertices to the ray than ADR 0080's 17 to 25 percent at 128 rows: roads keep rows
  derived from the record (no change to water).
- The owner asks for land cover by default at range: the blotchiness past z12 makes D's texture the better carrier.

## Claims to verify

- Visibility in the sweep is exactly the `t > best` running maximum plus crest climbs, and every skip or early exit lies
  below it (`shared/.../dem/Horizon.kt`, `RayMarch.maxTangent`, the skip block and the exit test).
- Ocean cells are NaN in the DEM sources the views read (not 0 or a fill value), so the NaN branch is where the rule
  hooks in (`sources.json`, the DEM readers; a sample at a coast from `areas.json`'s `table-mountain` or `fiordland`).
- Lakes are flat at their surface in the DEM, so water's spans start at the shore and not on a noisy surface (one public
  lake, Lake Louise's, in `devtool panorama --water`).
- At most about 350 samples per ray at 100 km from the step rule (`Horizon.STEP_GROWTH`, the first step `mpp`); the
  typical rise count is unmeasured.
- The names read's per-band zooms match `Viewshed.peakBandM` (z12 to about 27 km, z11 to about 53 km, z10 beyond at 47
  degrees north; `HorizonData.readPeaksAt` about line 485).
- The `water` layer carries `class` ocean from z6 in both the public tiles and the packs (`tilebuild/PROFILE.md`,
  `water`), so the ocean rule needs no other source.
- The rings drawn from the shorter sweeps agree with the long sweep's rises up to their range (`LayeredSkyline`'s doc:
  the same samples up to that range), so a span never pokes above a nearer band's skyline; a crest refined at a shorter
  range's end is the exception to look at.
- `Viewshed.EYE_HEIGHT_M` and a summit's ground (`observerGround`) are the same for the record as for the profile.

## Critic's objections and responses

(none yet)
