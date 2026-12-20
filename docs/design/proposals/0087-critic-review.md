# Critic review of proposal 0087 (water in the sky views: one record of the visible ground)

Date: 2026-12-19
Reviewed: `0087-water-in-the-sky-views-one-record-of-visible-ground.md` at ce4b5e84 (branch `task/T544`).
Method: code and docs read in the worktree; counting and arithmetic only. No Gradle, server, emulator or devtool run, so
every claim that needs a DEM sample is marked "not run" below. Public places only.

Verdict in one line: option C's core (record the rises of the running maximum at the one place the sweep already tests
them) is right and should be built; the proposal around it has 0 blocking, 7 serious and 3 minor objections, most of them
text and sequencing rather than mechanism. Two of its "Claims to verify" fail as written (ocean is NaN; one list for both
views).

## Claims to verify: what the sources say

1. **Visibility is the `t > best` maximum plus crest climbs; every skip and exit lies below it. Holds.**
   `shared/.../dem/Horizon.kt`: the rise test is line 392 (`if (t > best)`); crest climbs set `best = climbT` at lines
   372 to 374, 398 to 400 and 414 to 419, with `climbS` strictly between the neighbouring samples (`crest`, lines 434 to
   481). The skip (lines 357 to 385) requires the block's maximum, taken with a one-cell margin
   (`TerrainLayer.maxLevels`), to lie under the lowest point of the convex line `eye + line*s + curvature*s^2` over the
   block, with `line = max(best, floorTan)`; `Horizon.sweep` passes no `floorTan` (line 837), so the line is `best`. The
   exit (line 354) compares the bound of ground at `terrain.maxElevation` with `line`. I checked the case the comment
   does not mention, an eye above every cell (`dz < 0`, the aloft sweep): the bound then rises with distance up to
   `sqrt(|dz|/curvature)`, but no earlier sample can have reached it while it rises, so the exit cannot fire early.
   One caveat for the ocean rule: the exit bounds ocean at 0 m only while `terrain.maxElevation >= 0`; true for every
   window that holds a coast, worth one `require` or a comment, not a design change.
2. **Ocean cells are NaN in the DEM the views read, not 0. Fails for most ocean a view can see.** NaN comes only from a
   1 degree Copernicus cell with no file (`sources/elevation/CopernicusSource.kt` line 13 and line 85; `sources.json`:
   "no tiles over open ocean"); inside a coastal cell the reader returns the file's values as they are (no water mask
   in the reader). What the phone reads is Terrarium tiles: `Terrarium.decode` (`dem/Terrarium.kt`) cannot return NaN,
   and `TileWindows.encodeTerrarium` (`dem/TileWindows.kt` lines 91 to 99) writes NaN as 0 m ("Terrarium has no no-data
   value ... the only no-data left is open ocean, where 0 is right"). Tiles with no source at all are left out
   (`serverlib/.../BuildRoutes.kt` line 541; `devtool-commands.md`, `skippedNoData`), and only there does the phone see
   NaN (or an overzoomed ancestor, `tiles/DemPyramid.kt` lines 40 to 42). So from `table-mountain` or `fiordland` the
   sea near the coast is 0 m with data and the sea in file-less cells farther out is NaN. Not run: the coast sample.
   See objection 1.
3. **Lakes are flat in the DEM. Not verified.** Nothing in the repository states it, and it needs the
   `devtool panorama --water` run the proposal names. Left to T545; the mid and far windows (52 to 208 m cells) mix a
   shore cell with its bank under the bilinear read, so the first and last water samples of a ray are not at lake level.
4. **At most about 350 samples per ray at 100 km. Holds as an upper figure; the typical rise count is not "far fewer"
   where water is in view.** `step = max(minStepM, s * growth)` (line 411), `STEP_GROWTH = 0.02`: 50 one-cell steps,
   then `ln(range / (50 cells)) / ln(1.02)`. The Horizon view's first cell is z14 (`ShadeTiles.POINT_ZOOM = 14`, 6.5 m
   at 47 degrees north): 50 + 289 = 339. The Panorama's is z13 (`Viewshed.BAND_CELL_M[0] = 15`, 13 m): 50 + 254 = 304.
   Aloft to 200 km adds 35. Crest climbs add at most one entry each. See objection 5 for the rise count.
5. **The names read's bands match `Viewshed.peakBandM`. Holds.** `Viewshed.kt` line 524: world width at the latitude
   over `2^zoom`, times 4. At 47 degrees north 27,300 km: 26.7 km (z12), 53.3 km (z11), 106.6 km (z10);
   `peakZoom(100 km)` is 10 (line 518). `HorizonData.readPeaksAt` is at line 485. At 60 degrees north the last zoom
   is z9; the claim's "at 47 degrees north" covers that.
6. **`water` carries `class` ocean from z6 in the packs. Holds for the packs** (`tilebuild/PROFILE.md` lines 88 to 95;
   `OutdoorsProfile.kt` line 205, `setMinZoom(OSM_WATER_MIN_ZOOM)`; z0 to z5 from Natural Earth). **For the public
   tiles: not verified here**; no file in the repository pins the public schema's `water` classes by zoom. The names
   read never goes below z9, so only z9 to z12 matters. `PROFILE.md` line 95 also lists `intermittent`, which the
   proposal never mentions (objection 8).
7. **The shorter sweeps agree with the long sweep's rises up to their range. Holds, with the exception named and one
   more.** `LayeredSkyline.sweep` runs `Horizon.sweep` per range over one terrain at one step; the march's samples do
   not depend on `rangeM` except the loop bound and the last crest's bracket (`hi = minOf(rangeM, ...)`, line 415). The
   further exception: `crest` returns early when `t1 + REFINE_SLOPE * (hi - lo) / 2 / s1 < best` (line 439), and a
   shorter `hi` can fail that test where the long sweep's passes, so the long record can hold a climb inside a shorter
   range that the shorter ring lacks. Harmless for water (a crest is higher than both neighbours, never a flat
   surface), and the draw order (spans before the nearer fills) hides the other direction.
8. **`EYE_HEIGHT_M` and `observerGround` are the same for the record as for the profile. Holds by construction** if the
   record is written inside the same `maxTangent` call (`Horizon.sweep` lines 826 to 837). It stops holding if the
   record gets its own pass (objection 2's second resolution), which must then take the profile's `observer.groundM`
   rather than compute it again.

Two statements in "What the code says" are not on the list and are wrong:

- "The windows (`Horizon.windowsTo`) ... some 2.3 million cells": that is the Horizon view's terrain
  (`Gnss.kt` line 616). The Panorama reads `Viewshed.plan` (`PanoramaData.kt` line 392): z13 to 5 km, z11 to 30 km, z9
  beyond at 47 degrees north, windows of 787, 1,171 and 965 cells a side, about 2.9 million cells.
- "A layer with any NaN cell is never skipped, so ocean windows are marched sample by sample": true only where the ocean
  is NaN (claim 2); 0 m ocean is skipped like any ground below the line, which is correct but is not where "the ocean
  rule hooks in".

## The strongest case against C, and for the best alternative

The best alternative is not B or D; it is **A staged: capture spans only in T545, touch nothing in ADR 0080, and widen
the capture to the full record in the roads build if roads want it.** The case: the capture hook is one place
(the rise test and the three climb sites), so "spans now, all rises later" is the same edit made twice, each time
behind its own bit-identical test; ADR 0080's item 1 is an accepted decision with a spike's measurements behind it
(369 kB, 17 to 25 percent ambiguous, 0.1 to 0.7 percent wrong), and C replaces it with an untested structure up to six
times larger in a proposal about water, while roads sit in Later with no date; the argument C makes against A ("two
records that can disagree") describes a state that exists only if roads are built on rows after water is built on
spans, which nobody has decided. A also keeps the record out of memory entirely until a consumer needs it.

Why I still side with C's mechanism: the debug switch the owner asked for (`classes=all`) colours nearly every rise, so
A's span capture with the switch on is C's record under another name; building it as spans and then again as rises
costs the hot loop and its proof twice; and a full record is what the brute-force reference in T545 wants to compare
against. What A gets right, and C should take from it, is restraint about ADR 0080 (objection 4) and about what the
sweep must know while it runs (objection 2).

## Hidden coupling: decisions this one quietly makes

- **Roads' visibility test** is rewritten (item 1) on numbers measured for a different structure (objection 4).
- **Sweep before tiles becomes tiles before sweep** in both views, or a second sweep (objection 2).
- **Water resolution is tied to the DEM pyramid of whichever view draws it** (class grid "one byte per DEM cell"): the
  Panorama gets 13 m cells to 5 km and 52 m to 30 km, the Horizon view 104 m cells from 830 m out
  (`Horizon.NEAR_CELLS = 128` at z14, then z10). ADR 0080 item 5 asks for the same data and the same test in both.
- **Water inherits the names purpose's limits**, so aloft it comes from offline sources only and to 120 km of a 200 km
  view (`LookDown.NAMES_M`, `RANGE_M`; `Holdings.Purpose.names(aloft)` in `HorizonData.kt` line 270). The owner's
  sentence was "Flying over lakes this would be very nice". The board defers frames aloft to wave 60 (T546, R3-4); the
  proposal says nothing, and its measurement viewpoints include no raised eye (objections 5 and 6).
- **Option D's trigger** is reworded into one clause that cannot fire and one that fires on an impression (objection 7).
- **The record's cache key** (ADR 0025 principle 2) now includes the tile sources, their zooms and the class set, not
  only the terrain, if the class is written during the sweep.

## Mechanisms that refuse, deny or fail closed

| Mechanism | Who lifts it, where, in session | Does the proposal (or a message) say so |
|---|---|---|
| `skyWater` off | the user, the Layers panel of either view and the List, at once | named as a setting; the place is in the idea's Plan and T548, not in the proposal |
| Land cover only under `classes=all` | an agent or the owner on a **debug build**, `POST /panorama?classes=all` (T546) or `devtool panorama --classes`; not on a release build at all (`.claude/rules/android.md` line 14) | no: the proposal names the switch, not where it lives or that a release build has none |
| No new online read (names purpose) | the user: Offline maps, Settings › Sources (data limit, mobile data); aloft nobody, lifted by landing | no "water line" in the proposal; ADR 0080 item 7 has one for roads, T546 has `water.reason` |
| Fallback "water at the 30 km sweep's reach only" | nobody; a build-time retreat | no message, no reason value; a 100 km view would silently lose far water |
| Record "kept for the finest sweep only" | nobody; automatic | not said whether water shows during the coarse sweep or waits (ADR 0080: roads wait for 0.5 degree) |
| A lake narrower than a step is missed | nobody | silent; the stated excuse is wrong (objection 9) |
| No class source at the place (a z7-only area, the world overview) | the user, by downloading a map | T545 reports it in JSON; the proposal does not carry a user-facing reason |
| Record off by default (optional argument) | the caller | code-level, fine |

The fallback row and the aloft row are refusals with no documented lift: objection 6.

## Pre-mortem

Ten years on, the regret is that the rise list became the sky views' private 2.5D scene format. Water, then land cover,
roads, trails, shores, a snow line and cast shadows were each written against per-bin step lists, in two views whose
terrains, bin steps and eyes differ, and each layer's defects (columns, dashed rivers, shores a cell wide, seams at band
switches) were patched on the draw side one at a time: quads across bins, class mips, a finer record step. None of the
patches was large enough to reopen the 3D renderer, and the trigger that was supposed to reopen it could not fire: with a
record exact in distance, the share of road vertices left to the ray only falls, so "more than half its vertices to the
ray" was never going to be true, and the other clause waited on the owner rejecting a picture that was always one patch
from acceptable. The line that should have caught it is C's "Exit cost: low. Rows are one pass over the list; a 3D
renderer (D) would replace the record and keep the class table, the tile decode and the colours": it prices the record
and not its consumers, and it sits beside a trigger rewritten in the same proposal so that the exit is never taken.

## Objections

1. **Serious. The ocean claim is wrong, and the ocean rule is designed around the rarer case.**
   Evidence: claim 2 above (`TileWindows.encodeTerrarium`, `Terrarium.decode`, `CopernicusSource.kt` lines 13 and 85).
   Most sea within sight of a coast reaches the sweep as 0 m with data; it is an ordinary rise whose class reads ocean,
   with no `seen` maximum involved. NaN sea exists only where no tile exists. Consequences the proposal does not draw:
   the `seen` maximum is a second running maximum in the hottest loop for the tile-less case alone; no-data that is not
   ocean (a pack's edge, a void) and is not under an ocean polygon must stay no-data; and T545's ocean fixture, if it is
   all-NaN, tests the path the phone takes least.
   Resolves it: correct the constraint and the claim; T545's ocean tests cover 0 m ocean, NaN ocean and the join of the
   two in one ray (no step in the span at the join); the T545 report states the share of ocean samples that were NaN at
   `table-mountain` and `fiordland`; a comment or `require` for `maxElevation >= 0` at the exit.

2. **Serious. Both views sweep before they read tiles; a class written during the sweep needs the tiles first.**
   Evidence: `PanoramaData.work` sweeps (line 312) and only then reads the peaks' tiles (`if (p.found == null)`, the
   lines after), which may be an online download (`OnlinePeaks.read` in `HorizonData.readPeaksAt`); the Horizon view's
   `Gnss.sweep` (line 631) finishes before `HorizonData.read` starts from `h.profile` and `h.terrain`.
   `PanoramaSweep.steps` returns only the 1 degree step when it is fine enough for the field of view (about 80 degrees
   and wider on a 1080 px plot: 11.2 px a degree against `MAX_RUN_PX = 12`), so there is not always a later sweep to
   carry the record. As written, C either delays the first skyline behind a tile read (against T324's "a drag never
   waits on a sweep") or sweeps the long range again, and toggling `classes=all` or a late tile arrival forces a
   re-sweep. None of this is in Cost or in T545's 1.0.
   Resolves it, in order of preference: (a) the sweep records distance and tangent only, plus the no-data samples that
   would be rises at 0 m as flagged candidates in their own short list; classes are attached afterwards by one lookup
   per rise at its ground point, and the ocean candidates are merged in or dropped by class. The sweep then needs no
   tiles, the record's key is the terrain's, the class switch and `tint=` need no re-sweep, and roads read a record with
   no class in it. (b) A dedicated record pass after the tile read, taking the profile's observer ground, with its ms
   named against the long sweep's. Either way the ADR says which, before T545 fixes `classAt`'s place in the API.

3. **Serious. "Both views from one list" is not what the code allows; the Horizon view is not a `LayeredSkyline`.**
   Evidence: the Horizon view calls `Horizon.sweep` directly (`Gnss.kt` lines 631 and 632) at the default 1 degree step
   (360 bins), on `windowsTo` or `windowsAloft` terrain, at `heightM`, with one profile and no bands; the Panorama calls
   `LayeredSkyline.sweep` on `Viewshed.plan` terrain at 1 to 0.1 degree and `EYE_HEIGHT_M`. C's Moving parts line ("one
   optional record in `RayMarch` and `LayeredSkyline`") leaves the Horizon view without a record; "drawn per band after
   its fill" has no meaning there; the 2.3 million cell figure is the Horizon view's while the Panorama's is about 2.9
   million; a lake 2 km off is sampled on 13 m class cells in one view and 104 m in the other.
   Resolves it: the record is an output of `Horizon.sweep` (T545 already owns it), stated per view with its bins, first
   cell and grid size; the class read is not bound to "one byte per DEM cell" where the DEM window is coarse near the
   viewer (resolution (a) of objection 2 removes the grid from the sweep altogether); the ADR says the two views share
   the mechanism and the class source but not the samples, and that a visible difference is reported with frames (ADR
   0080 item 5).

4. **Serious. ADR 0080 item 1 is rewritten on numbers measured for another structure, and its change trigger cannot
   fire.**
   Evidence: the spike's bracket already tests the two half-bin neighbours (`PanoramaRoadsSpike.kt`, `bins(k)`:
   `angleAt(az -+ stepDeg / 2)`, hidden under the minimum, visible over the maximum), so the measured 17 to 25 percent
   ambiguous already contains the two-bin disagreement; replacing rows by an exact prefix maximum can only move vertices
   out of "ambiguous". "The two-bin bracket leaves more road vertices to the ray than 17 to 25 percent" is therefore a
   prediction that cannot fail. What can fail is not predicted: the certain cases' error (0.1 to 0.7 percent with rows)
   once the binary search has to reproduce the spike's margin (`max(2 cells, 0.5 percent of d)` short of the vertex,
   half a cell of tolerance), and the cost of reading a record up to six times the rows' size (369 kB against 2.3 MB
   at 0.5 degree) from 25k to 31k vertices. The proposal also keeps the record "for the finest sweep only", while ADR
   0080 keeps roads on the 0.5 degree sweep.
   Resolves it: the amendment to item 1 reads "the rows may be derived from ADR 0087's record; the roads build chooses
   rows or the record by re-running the spike's measurement over the record", and nothing more; the vacuous trigger is
   replaced by "certain cases differ from the reference ray on more than 1 percent of vertices, or roads take more than
   1.5 s after the sweep at Rainier's summit" (ADR 0080's own predictions, unchanged).

5. **Serious. The rise-count trigger is set where geometry says it fires, and it measures the wrong thing.**
   Evidence: over ground a height H below the eye the tangent is `-H/s - c*s` with `c = (1 - 0.13) / (2 * 6,371,000)
   = 6.83e-8`, rising until `s = sqrt(H/c)`: 66 km for 300 m, 121 km for 1,000 m. From a summit over lowland, over a
   lake or the sea, or from the air, nearly every sample to 100 km is a rise: about 300 a bin in the Panorama, 340 in
   the Horizon view, wherever water fills the view. "Average over about 120" is likely true at Rainier's summit and
   Mont Blanc on arrival, which by the proposal's own text sends the design to rows or to A, while the same section
   calls the 2.3 MB worst case bounded and acceptable. The quantity that matters is bytes per kept place at the finest
   step: 3,600 bins at 0.1 degree is 9.9 to 11.3 MB of worst case per place, `PanoramaData.KEEP = 2` places plus the
   stand-in, and ADR 0025 principle 3 wants derived data bounded.
   Resolves it: state the budget in bytes per place and per view; decide now what keeps it (the record at 0.5 degree
   only, as ADR 0080 had it, with spans alone at finer steps; or dropping a rise that lies within a stated tolerance of
   the line between its neighbours, which collapses a plain or a sea to a handful of entries and leaves the prefix
   maximum within that tolerance); add a raised-eye case to T545's numbers (`devtool panorama` with an eye 1,000 to
   3,000 m above `flevoland` or the sea off `table-mountain`), since that is the worst case and the owner's first use.

6. **Serious. Two refusals have no lift and no message; a third has a lift the proposal does not name.**
   Evidence: the table above. "Water at the 30 km sweep's reach only" is offered as a fallback with no `reason` and no
   line for the user. Aloft, water follows `NAMES_ALOFT` (offline sources, 120 km) with nothing said. `classes=all`
   exists on debug builds only, so the owner's trial and error happens in agents' frames or on a debug install, which
   the proposal should say rather than leave to be discovered.
   Resolves it: the ADR carries a water line as ADR 0080 item 7 does for roads (none in sight; no offline map covers the
   view; the online data limit; mobile data off; aloft: from downloaded maps only, to 120 km), each with its lift, and
   the same values in `water.reason`; any range fallback gets a reason value and a line; one sentence says where
   `classes=all` and `tint=` live and that release builds have neither.

7. **Serious. Option D's reworded trigger has one clause that cannot fire and one with no measure.**
   Evidence: objection 4 (the ray's share only falls under an exact record, so "more than half its vertices to the ray"
   is weaker than ADR 0080's already distant "more than half ambiguous"); "the owner rejects the spans' bin steps" turns
   an impression of one frame into the trigger for a multi-wave renderer while cheaper answers exist (a finer record
   step, quads), and it is the only clause left alive. See the pre-mortem.
   Resolves it: keep ADR 0080's trigger wording and add a countable one, for example "a second draw-side correction
   for the record's sampling (after the join of neighbouring bins) is asked for by any layer", or "the sky views'
   drawing of ground layers passes N ms a frame on the emulator"; the owner's rejection is a question to the owner at
   that point, not an automatic trigger.

8. **Minor. `intermittent` water and unknown classes are not in the class read.**
   Evidence: `PROFILE.md` line 95; `areas.json` holds `bonneville` and `death-valley`, where the largest "lakes" in view
   are dry. A class byte of ocean, lake, river, pond paints them blue.
   Resolves it: the table carries `intermittent` (drawn as land, or its own entry behind the switch) and maps an unknown
   class to land; one fixture.

9. **Minor. The excuse for missed narrow water is wrong by the profile's own rule.**
   Evidence: "a lake narrower than a sample step is missed (600 m steps at 30 km; z10 and z11 tiles drop such lakes
   anyway)". `PROFILE.md` line 39: polygons smaller than 2 px are dropped below z13; 2 px at z11 is about 104 m at 47
   degrees north, at z10 about 208 m. Lakes and rivers between about 100 and 600 m wide stay in the tiles and are hit or
   missed bin by bin: a dashed river, a small lake that flickers between neighbouring bins. (The survey's "a few hundred
   metres vanish past about 50 km" agrees with 208 m, not with 600 m.)
   Resolves it: T545's reference check counts water polygons in sight that no span touches, by width and distance; if
   the count is not small, the class at a rise is "any water since the sample before" (a coarser class level per
   window, or the lookup over the step), stated as a known follow-up rather than discovered in frames.

10. **Minor. Costs C's "Moving parts" and "Exit cost" lines leave out.**
    Evidence: `PanoramaScene.build` runs on every frame of a drag ("the outlines cost a rotation per bin"); spans add
    four projections each per frame, tens of thousands with `classes=all`. Joining same-class spans of neighbouring bins
    into quads is handed to "pass 2" (T546, already 1.2). The camera look draws no fills (`drawCrestLines`,
    `PanoramaPlot.kt` line 306), so water's place there is undecided. The record's cache key is not stated (objection
    2).
    Resolves it: the lines name these; T545 reports the scene's build ms with spans on at a wide field of view; the ADR
    says water is not drawn in the camera look, or how.

## Recommendation

Build C, amended: the rises of the running maximum are the right single record, because the sweep already computes
exactly that function, A's spans are the same capture filtered, and with the owner's debug switch on the two are the
same data. Change four things before the ADR: write the record without classes and attach them after the sweep, with
no-data samples kept as flagged candidates (objection 2, which also answers most of 1, 3 and the cache key); leave ADR
0080 item 1 standing with one sentence that its rows may be derived from the record, the choice made by measurement in
the roads build (objection 4); state the record's budget in bytes with the reduction chosen and a raised-eye
measurement (objection 5); and carry the water line with its lifts, and a countable trigger for D (objections 6 and 7).
I expect the amended T545 to stay near 1.0: the class lookup leaves the hot loop and the bit-identical test gets
simpler, against a small merge step and one more measurement; if the coordinator wants no change to T545's shape, the
dedicated record pass (objection 2, resolution b) costs one extra long sweep per place instead and should be named as
such. Confidence: about 80 percent that C's mechanism is the right one over A, B and D for water now; about 60 percent
that classify-after is cheaper than a second pass within T545, since I could not time either. Residual risks if all of
this is accepted: lake flatness and the public tiles' `water` classes are unverified until T545 runs; seams where the
class source changes zoom at 27 and 53 km; the Horizon view's 1 degree bins, which will show as columns before anything
else does; and the long-run risk in the pre-mortem, which only a live trigger for D addresses.
