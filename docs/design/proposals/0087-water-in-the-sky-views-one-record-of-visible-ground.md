# 0087. Water in the sky views: one record of the visible ground for areas and draped lines

Date: 2026-12-19
Status: promoted to ADR 0087

## Question

How water (lakes, ocean, wide rivers), and later the land-cover classes, get drawn in the Panorama and the Horizon view,
and whether that shares one mechanism with ADR 0080's draped roads (decided, not built). Today the views keep outlines
only: the Panorama's `LayeredSkyline` holds one `HorizonProfile` each at 3, 10 and 30 km and at the view range, the
Horizon view one `Horizon.sweep` profile, and `PanoramaPlot.drawGround` fills each ring in one `PanoramaTints` grey; no
ground point is kept per sample. Water is wave 59's (T545 to T548), roads stay in the board's Later, so the choice made
now is the one roads inherit. In ten years the right answer is one record of what each ray saw, read by every layer drawn
on the land, with a 3D renderer the thing that replaces it when a countable trigger fires.

## Constraints that matter here

- Platforms, licensing, offline first, agent-drivable, agents write the code, the design goals (ADR 0025, principle 3:
  derived data bounded); `shared` `commonMain` stays pure Kotlin.
- ADR 0080 item 1: the returned tangent, distance, `reached`, `empty` and every drawn skyline stay unchanged; the 3, 10
  and 30 km sweeps and their goldens untouched.
- ADR 0080 item 3 and the idea's Plan: water comes from the `water` layer of the tiles the names read already reads
  (z12 to about 27 km, z11 to about 53 km, z10 to about 107 km at 47 degrees north: `Viewshed.peakBandM`), under the
  names purpose, no new online read, holding or flow; aloft that purpose reads offline sources only, to 120 km
  (`LookDown.NAMES_M`). Land cover is decoded only behind a debug switch.
- ADR 0080 item 5: both views alike; filled classes drawn between the ground fills (after their band's fill, before the
  nearer bands'), faded toward the land's grey, never toward the sky's blue.
- Sea reaches the sweep mostly as 0 m with data: Terrarium tiles cannot carry NaN and `TileWindows.encodeTerrarium`
  writes no-data as 0 m; NaN is left only where no tile exists (open ocean far from a coast, `skippedNoData`).
- The two views sweep differently: the Panorama runs `LayeredSkyline.sweep` on `Viewshed.plan` terrain (z13 to 5 km, z11
  to 30 km, z9 beyond at 47 degrees north, about 2.9 million cells) at 1, 0.5, 0.25 or 0.1 degree at eye height; the
  Horizon view runs one `Horizon.sweep` at 1 degree on `windowsTo` or `windowsAloft` terrain (about 2.3 million cells at
  100 km) at its height above ground. Both sweep before they read the names tiles (`PanoramaData.work`, `Gnss.sweep`).
- Land cover goes blotchy past z12 (the survey); that limits the debug switch's look, not the mechanism.

## Prior art

From the survey of 2026-12-19 recorded in `docs/ideas/2026-12-02-water-in-the-horizon-and-panorama.md` (Survey, Open,
Plan); no new survey (ADR 0044: the technical variant already ran). Practice: one peak-identification app draws water and
land textures in a 3D panorama; skyline apps draw no map data; aerial perspective (paler, less contrast with distance) is
the usual depth cue, and water must fade toward the ground's tone or a far lake merges with the sky. Technically, every
2D answer reduces to the running maximum along a ray: a sample is seen when its tangent beats the best so far
(`RayMarch.maxTangent`, `shared/.../dem/Horizon.kt`, `if (t > best)` at line 392). ADR 0080's rows quantise that maximum
at 128 distances; the survey's spans record where it rises; the classic name is the floating horizon.

## What the code says (read, not run; the critic's review checked each line)

- The sweep marches each bin outward; `best` rises at a sample or at a crest climb (`climbT` at `climbS`, between the
  neighbouring samples, T437). Blocks wholly below `max(best, floorTan)` are skipped and the ray exits when no farther
  ground can beat the line (`Horizon.sweep` passes no `floorTan`): what is skipped is hidden, so a record of the rises
  loses nothing seen. The exit bounds 0 m sea only while `terrain.maxElevation >= 0` (true for any window with a coast).
- Samples per ray: one-cell steps to 50 cells, then 2 percent growth: about 304 to 100 km in the Panorama (13 m first
  cell), 339 in the Horizon view (6.5 m), 35 more aloft to 200 km; a crest climb adds at most one entry.
- Over ground a height H below the eye the tangent `-H/s - c*s` rises out to `sqrt(H/c)` (66 km for 300 m, 121 km for
  1,000 m): from a summit over lowland, over a lake or the sea, or aloft, nearly every sample is a rise.
- The `water` layer carries `class` ocean, lake, river, pond and `intermittent` (`tilebuild/PROFILE.md`); polygons under
  2 px are dropped below z13 (about 104 m at z11, 208 m at z10 at 47 degrees north). `routing/WaterAlong.kt` already
  decodes it for lakes and ponds.

## Options

### A. Two mechanisms: the survey's spans for areas, ADR 0080's rows for lines

What it is: the long sweep gains two optional outputs. Spans: a class read at each rise, consecutive rises of one class
merged (bin, angle low and high, class, nearest distance). Rows: as ADR 0080 item 1, 128 prefix-max tangents per bin, a
bracket per road vertex and one ray for the ambiguous ones. Staged (the critic's strongest case): spans only now, ADR 0080
untouched, the full record only if the roads build wants it.
Constraints: unchanged outputs (side records); no new read.
Cost: spans about 0.3 of T545's 1.0; rows stay roads' cost later; the capture hook is edited twice if roads later want
the full record. Risks: with `classes=all` nearly every rise is coloured, so the spans become the full record under
another name; two records of one function can disagree where both exist.
Exit cost: low for each alone. Moving parts: a class read and span list (water); a row table, bracket and ray pass (roads).
User settings: `skyWater`, `skyRoads`; the mechanism none.

### B. One mechanism: ADR 0080's rows for both

What it is: rows first (roads' build), then areas from them: per bin, intersect the water polygons with the ray, take the
surface height from the DEM (0 m for sea), decide the visible part of each crossing against the rows, a ray between rows.
Constraints: unchanged outputs; no new read.
Cost: the rows brought forward before any water (water slips a wave), then polygon-ray intersection per bin plus rays.
Risks: assumes a flat surface between entry and exit, so land cover needs the DEM sampled along each crossing (the march
again); rows some 3 km apart at 40 km leave most of a far lake's edge ambiguous.
Exit cost: low (rows are ADR 0080's), but the area pass is discarded when land cover arrives.
Moving parts: the rows, a polygon-ray intersector, a ray pass for areas. User settings: as A.

### C. One record: the rises of the running maximum, classes attached after (chosen, revised on the critic)

What it is: `Horizon.sweep`, when asked, returns beside its profile a record per bin: each rise of the running maximum
as distance and tangent (two floats), a crest climb inserted at its own distance and dropping the later rises it covers,
so the list stays one monotone step function. No class is read during the sweep. A no-data sample whose tangent at 0 m
would beat `best` is kept as a flagged candidate in its own short list (one compare in the NaN branch, no second running
maximum in the loop). After the names tiles are read:
- **Classes**: one lookup per rise at its ground point (bin bearing and distance to a position) in the decoded `water`
  polygons, at the names read's zoom for that distance; unknown classes and `intermittent` water read as land. Flagged
  candidates under an ocean polygon are merged in as rises at 0 m (the later rises they cover dropped); the rest are
  dropped and stay no-data. The class resolution is the tiles', the same in both views, not a DEM cell.
- **Spans**: consecutive rises of one non-land class merge into a span: angles from the rise before to its last tangent,
  its first distance for the band and the fade.
- **Draped lines** (roads later; streams, shores, trails after): the prefix maximum at any distance is a binary search
  in the record. ADR 0080 item 1 stands; its rows may be derived from the record, and the roads build chooses rows or the
  record by re-running the spike's measurement over it.
Per view: the Panorama asks for the record on the view range's sweep (not the 3, 10 and 30 km ones) at 0.5 degree, as
ADR 0080 kept roads; at a finer step the 0.5 degree record's spans are drawn under the finer skyline; at a wide field of
view, where only the 1 degree sweep runs, that sweep carries the record until a 0.5 degree one replaces it. The Horizon
view asks for it on its one 1 degree sweep, at its own height and terrain. The two share the mechanism and the class
source, not the samples; a visible difference is reported with frames (ADR 0080 item 5).
Constraints: unchanged outputs (off by default; a test that the profile is bit-identical with and without it); no new
read; the sweep needs no tiles, so the first skyline never waits on a tile read and the class switch or a late tile
needs no re-sweep.
Cost: T545 near its 1.0: the record and candidates in the loop, the lookup and merge after, the table, the tests, a
raised-eye measurement. Memory budget per kept place, fixed by construction: Panorama at most 720 bins times about 305
entries times 8 bytes, 1.8 MB; Horizon view 360 times about 375 times 8 bytes, 1.1 MB aloft. With `PanoramaData.KEEP = 2`
and the stand-in, at most about 6 MB for the Panorama.
Further costs: `PanoramaScene.build` projects each span's four corners every frame of a drag (tens of thousands with
`classes=all`); joining same-class spans of neighbouring bins into quads is T546's; the camera look draws no fills
(`drawCrestLines`), so water is not drawn there.
Risks: narrow water (about 100 to 600 m wide, kept in z10 and z11 tiles) is hit or missed bin by bin, a dashed river or
a flickering lake; the class at a rise stands for the ground since the rise before; seams where the tiles' zoom changes
at 27 and 53 km; the Horizon view's 1 degree bins show as columns first.
Exit cost: rows are one pass over the record; a 3D renderer (D) replaces the record and every consumer written against
it, keeping the class table, the tile decode and the colours. The exit grows with each consumer; D's trigger bounds it.
Moving parts: one optional record and candidate list from `Horizon.sweep`, a class lookup over decoded polygons, a merge,
a class-to-colour table as data. Cache key: the record's is the terrain's (place, eye, step); the classes' adds the tile
sources, their zooms and the class set.
User settings: `skyWater` (on by default, the idea's Plan; the apps split, ADR 0044); land cover a debug switch only (the
owner, 2026-12-19); the record, the lookup and the bracket are not settings (one practice, ADR 0044).

### D. A 3D terrain renderer (ADR 0080's option D)

What it is: a mesh from the DEM windows with a class (and later road) texture, drawn with a depth buffer.
Constraints: replaces the 2D scenes (ADR 0080's supersession trigger); the drawing moves to a platform renderer; the
goldens start over. Cost: several waves; a renderer per platform. Risks: battery and memory on the phone; the skyline
and peak marks re-derived from a mesh. Exit cost: high. Moving parts: a GPU path, meshes, textures per band.
User settings: none new by itself. Trigger not fired: no draped layer is built yet.

## Recommendation

C as revised: one record of the visible ground per bin, distance and tangent only, written in the sweep's own rise test;
classes attached after the tiles are read; no-data kept as flagged candidates for the sea beyond the tiles. It is the
survey's capture made class-free: the sweep needs no tiles and its key stays the terrain's, the debug switch costs no
re-sweep, and roads later read a record with no class in it or rows derived from it. ADR 0080 item 1 stands; the record
only adds a choice for the roads build. Against staged A: with the owner's debug switch the spans are the record, so
building them twice costs the hot loop and its proof twice. Against B: water does not wait for roads, and land cover is
not flat. Against D: no trigger has fired.

First step (T545): the record and candidates as an optional output of `Horizon.sweep`; the lookup, the merge and the
class table after the sweep; tests on a synthetic lake, a ridge hiding a lake, a lake below a summit, 0 m sea, NaN sea and
their join in one ray (no step in the span), `intermittent` water read as land, and the profile bit-identical with and
without the record; `devtool panorama --water [--reference]` reporting rises per bin (mean, max), bytes per place, the
record's ms against the sweep's, the lookup's ms, spans, NaN share of sea samples at `table-mountain` and `fiordland`,
water polygons in sight that no span touches (by width and distance), the scene's build ms with spans at a wide field of
view, and the same at a raised eye (1,000 to 3,000 m over `flevoland` or the sea off `table-mountain`).

Refusals, each with its lift and its line (the water line under the Water row, as ADR 0080 item 7 has for roads; the same
values in `water.reason`; wording the owner's to adjust):
- None in sight: no lift; "No water in sight".
- No offline map covers the view and no online read: Offline maps, or Settings › Sources; "No map here holds water".
- The online data limit is reached, or mobile data is off: Settings › Sources; "Online map paused (Settings › Sources)".
- Aloft: from downloaded maps only, to 120 km: lifted by downloading a map or by landing; "In the air: water from
  downloaded maps, to 120 km".
- Water to 30 km only, the fallback if the far lookup proves too slow on the phone: no lift in session (a build-time
  retreat), reason `range`, "Water shown to 30 km".
- Land cover (`classes=all`) and the colour override (`tint=`): debug builds only (`POST /panorama?classes=all`,
  `devtool panorama --classes`); a release build has neither.

What ADR 0080 should take: one dated amendment pointing at ADR 0087 for the item 1 sentence (rows may be derived from the
record; the roads build chooses by measurement), the Deferred "rivers, lake shores" line (water areas are ADR 0087's
spans; streams, shores, town outlines and trails are draped lines against the record or rows, each its own task), and
option D's trigger (ADR 0080's wording kept, plus a countable clause, below).

## What would change this recommendation

- The record's write costs more than 10 percent of the long sweep's time on the emulator, at ground or at a raised eye:
  spans only (staged A), the record left to the roads build.
- The lookup and merge cost more than 300 ms after the tile read at a 100 km range on the emulator: water to 30 km (the
  fallback above, with its line), then a class grid per window as the survey had it.
- Water polygons in sight that no span touches are more than a few percent at 30 km: the class at a rise becomes "any
  water since the sample before" (a lookup over the step).
- Option D: ADR 0080's "a third draped layer leaves more than half its vertices ambiguous", or a second draw-side
  correction for the record's sampling (after the join of neighbouring bins) asked for by any layer, or the drawing of
  ground layers passing 8 ms a frame on the emulator at the widest field of view. An owner's rejection of the frames is a
  question to the owner at that point, not a trigger.

## Claims to verify

- Visibility in the sweep is exactly the `t > best` maximum plus crest climbs, every skip and exit below it (held, the
  critic's claim 1).
- Lakes are flat in the DEM; the shore cells of the mid and far windows mix with the bank under the bilinear read (not
  run; T545's Lake Louise frame).
- The public tiles' `water` classes at z9 to z12 match the packs' (not pinned in the repository; T545's lookup reports
  unknown classes).
- The rings of the shorter sweeps agree with the long record up to their range, except crests climbed near a shorter
  range's end (held with that exception, the critic's claim 7; harmless for water).
- The record is written inside the same `maxTangent` call, so eye height and the observer's ground are the profile's.

## Critic's objections and responses

Review: `0087-critic-review.md` (0 blocking, 7 serious, 3 minor). The coordinator decided C, amended as the critic
recommends.

1. Serious. Ocean is mostly 0 m with data, not NaN; the `seen` maximum served the rare case. Response: the constraint and
   the claim are corrected; 0 m sea is an ordinary rise whose class reads ocean; NaN sea is a flagged candidate merged
   after by class (objection 2), so no second maximum runs in the loop; T545 tests 0 m, NaN and the join and reports the
   NaN share. Resolution: accepted.
2. Serious. Both views sweep before they read tiles; a class read during the sweep needs them first. Response: the record
   is distance and tangent only, classes attached after the tile read, no-data samples kept as flagged candidates
   (the critic's resolution a). Resolution: accepted.
3. Serious. The Horizon view is not a `LayeredSkyline`; one list for both views is not what the code allows. Response:
   the record is an output of `Horizon.sweep`, stated per view (bins, step, terrain, eye); the views share the mechanism
   and class source, not the samples; the class resolution is the tiles', not a DEM cell; the cell counts corrected.
   Resolution: accepted.
4. Serious. ADR 0080 item 1 was rewritten on numbers measured for rows, with a trigger that cannot fire. Response: item 1
   stands; one sentence that rows may be derived from the record, the roads build choosing by measurement; the vacuous
   trigger removed. Resolution: accepted.
5. Serious. The rise-count trigger fires where geometry says it must and measures the wrong thing. Response: the budget
   is bytes per kept place and view, fixed by the 0.5 degree record (1 degree where that is the finest, and in the
   Horizon view); T545 measures at a raised eye. Thinning near-collinear rises is not taken now: the budget holds without
   it. Resolution: accepted with change.
6. Serious. Refusals without a lift or a message. Response: the water line with each lift, the 30 km fallback's reason
   and line, aloft from downloaded maps to 120 km, and `classes=all` on debug builds only. Resolution: accepted.
7. Serious. Option D's reworded trigger cannot fire or has no measure. Response: ADR 0080's wording kept, plus two
   countable clauses (a second draw-side correction; 8 ms a frame); the owner's rejection is a question. Resolution:
   accepted.
8. Minor. `intermittent` and unknown classes. Response: both read as land; one fixture (a dry lake, `bonneville`).
   Resolution: accepted.
9. Minor. The narrow-water reason was wrong (2 px, not a 600 m step). Response: corrected in C's Risks; T545 counts
   water in sight that no span touches, with "any water since the sample before" as the named follow-up. Resolution:
   accepted.
10. Minor. Missing cost lines. Response: C names the per-frame span projection, the quads in T546, no water in the
    camera look, and the cache key. Resolution: accepted.

Nothing was rejected.
