# 0087. Water in the sky views: one record of the visible ground, classes attached after the sweep

Date: 2026-12-19
Status: accepted

Record: proposal `../proposals/0087-water-in-the-sky-views-one-record-of-visible-ground.md` and
`../proposals/0087-critic-review.md`.

## Context

The owner, 2026-12-02 and 2026-12-19: water (lakes, ocean, wide rivers) in the Panorama and the Horizon view, blue and
shaded by distance, only where it is visible; water first, land cover behind a debug switch, no user setting for it
(`docs/ideas/2026-12-02-water-in-the-horizon-and-panorama.md`, its Survey and Plan). The views keep outlines only, and
ADR 0080's draped roads (128 prefix-max rows per bin) are decided but not built, so the mechanism chosen for water is the
one roads inherit. T544 wrote the proposal (spans for areas and rows for lines; rows for both; one record; a 3D
renderer); a Fable critic found 0 blocking, 7 serious and 3 minor objections, all accepted (one with a change); the
coordinator chose the one record, amended as the critic recommended.

Verified by reading the code (the critic's claims 1, 4, 5, 7 and 8): visibility in the sweep is the `t > best` running
maximum plus crest climbs (`RayMarch.maxTangent`, `shared/.../dem/Horizon.kt`), every skip and exit lying below it; at
most about 304 samples a ray to 100 km in the Panorama and 339 in the Horizon view; the names read's zoom bands follow
`Viewshed.peakBandM`. Found by the critic: sea reaches the sweep mostly as 0 m with data (Terrarium cannot carry NaN;
`TileWindows.encodeTerrarium` writes no-data as 0 m), NaN only where no tile exists; both views sweep before they read the
names tiles; the Horizon view calls `Horizon.sweep` once at 1 degree and is not a `LayeredSkyline`.

## Decision

1. **The record.** `Horizon.sweep` gains an optional output (off by default): per bin, each rise of the running maximum
   as distance and tangent (two floats), written at the sweep's own rise test and at crest climbs (a climb inserted at
   its own distance, dropping the later rises it covers: one monotone step function). A no-data sample whose tangent at
   0 m would beat `best` is kept as a flagged candidate in its own short list (one compare in the NaN branch). No class
   is read during the sweep. The returned tangent, distance, `reached`, `empty` and every drawn skyline are unchanged
   (ADR 0080 item 1); a test holds the profile bit-identical with and without the record.
2. **Per view.** The Panorama asks for the record on the view range's sweep only (not the 3, 10 and 30 km ones) at
   0.5 degree; finer skylines draw the 0.5 degree record's spans; where only the 1 degree sweep runs (a wide field of
   view) it carries the record until a 0.5 degree one replaces it. The Horizon view asks for it on its one 1 degree sweep
   at its own height and terrain. The views share the mechanism and the class source, not the samples; a visible
   difference is reported with frames (ADR 0080 item 5).
3. **Budget**, bytes per kept place, fixed by construction: Panorama at most 720 bins times about 305 entries times 8
   bytes, 1.8 MB; Horizon view 1.1 MB aloft; with `PanoramaData.KEEP = 2` and the stand-in, at most about 6 MB.
   Thinning near-collinear rises is the named reduction if a finer record is ever wanted; not built now.
4. **Classes after the sweep.** Once the names tiles are read: one lookup per rise at its ground point in the decoded
   `water` polygons, at the names read's zoom for that distance (z12 to about 27 km, z11 to about 53 km, z10 beyond at
   47 degrees north). Classes ocean, lake, river, pond; `intermittent` water and unknown classes read as land. Flagged
   candidates under an ocean polygon merge in as rises at 0 m (dropping the later rises they cover); the rest are dropped
   and stay no-data. The class resolution is the tiles', the same in both views. The record's cache key is the terrain's
   (place, eye, step); the classes' adds the tile sources, their zooms and the class set; toggling a class or a late
   tile needs no re-sweep.
5. **Spans and drawing.** Consecutive rises of one non-land class merge into a span (bin, angle low and high, class,
   first distance). Spans are drawn after their band's ground fill and before the nearer bands' (ADR 0080 item 5), in
   both views, faded toward the land's grey, not the sky's blue; same-class spans of neighbouring bins are joined into
   quads. A class-to-colour table is data in `shared`. Water is not drawn in the camera look (it draws no fills).
   2027-01-01 (T604, T623): the ground nearer than a bin's first rise has its class too, from straight down, its shore found
   between the observer's point and the rise (the record gains the ground's height under the observer), and a span partly
   behind the lens is cut, not dropped; no water stands above the eye's level (a rise whose own point is water more than 2 m
   above the eye is land, water found along a step ends at the height it is seen at).
6. **Data.** The `water` layer of the tiles the names read already reads, under the names purpose: no new online read,
   holding or flow (ADR 0080 item 3). Land cover (`landcover`'s classes in the same table) is decoded only under
   `classes=all`.
7. **Setting and the water line.** A synced `skyWater`, on by default, beside Peaks and Sun in each view's Layers panel
   and the List (the apps split, ADR 0044). Under the Water row one line names why water is missing, with its lift, the
   same values in `water.reason` (wording the owner's to adjust, ADR 0031): none in sight; no map here holds water
   (Offline maps, Settings › Sources); the online map paused, data limit or mobile data (Settings › Sources); in the air,
   water from downloaded maps only, to 120 km (download a map, or land); and, only if the fallback in Deferred is taken,
   `range`, "Water shown to 30 km" (no lift in session).
8. **Debug only.** `classes=all` and the colour override `tint=` exist on debug builds only (`POST /panorama?classes=all`,
   `devtool panorama --classes`); a release build has neither.
9. **Agent-drivable.** `devtool panorama --water [--reference]` (JSON spans, rises per bin mean and max, bytes per place,
   the record's ms against the sweep's, the lookup's ms, class counts, the NaN share of sea samples, water polygons in
   sight that no span touches by width and distance, a PNG, a brute-force check); `GET /panorama` and `GET /horizon`
   report `water` (counts, spans, ms, sources, zooms, reason); `POST /panorama?water=1|0`.
10. **Roads.** ADR 0080 item 1 stands. Its rows may be derived from the record in one pass; the roads build chooses rows
    or the record by re-running the spike's measurement over the record (ADR 0080's predictions unchanged).

**Sizing (T545, `shared`, about 1.0):** the record and candidates in `Horizon.sweep`, the lookup, the merge and the class
table after the sweep; tests on a synthetic lake, a ridge hiding a lake, a lake below a summit, 0 m sea, NaN sea and their
join in one ray (no step in the span), a dry lake (`intermittent`), the bit-identical profile; the devtool numbers in
item 9 at ground and at a raised eye (1,000 to 3,000 m over `flevoland` or the sea off `table-mountain`), plus the
scene's build ms with spans at a wide field of view. The quads and the water line are T546's.

**Deferred**, each with its trigger:
- Water to 30 km only (the line in item 7): if the lookup and merge cost more than 300 ms after the tile read at 100 km
  on the emulator; then a class grid per DEM window, the survey's form.
- "Any water since the sample before" at a rise: if water polygons in sight that no span touches pass a few percent at
  30 km (narrow water, 100 to 600 m wide, hit or missed bin by bin).
- Spans only, the record left to the roads build: if the record's write costs more than 10 percent of the long sweep's
  time on the emulator, at ground or at a raised eye.
- "Colour land like the map" as a user switch: the idea's Open list's conditions.
- A 3D renderer (ADR 0080 option D): ADR 0080's trigger, or a second draw-side correction for the record's sampling
  (after the quads) asked for by any layer, or the sky views' ground layers passing 8 ms a frame on the emulator at the
  widest field of view. An owner's rejection of the frames is a question to the owner, not this trigger.

**Out of scope**: streams (lines) in this build; they are draped lines against the record or rows, with the roads.

## Consequences

Water costs no download, no holding and no new flow, and appears wherever peak names do. The sweep never waits on a tile
read and the debug switch needs no re-sweep. Each kept place holds up to 1.8 MB more in the Panorama; every frame of a
drag projects the spans' corners. The record is a new structure later layers are written against, so D's exit cost grows
with each consumer; the countable trigger bounds it. Narrow water flickers bin by bin until the deferred lookup is built;
seams may show where the tiles' zoom changes at 27 and 53 km; the Horizon view's 1 degree bins show as columns first.

Supersede when a 3D terrain renderer replaces the 2D scenes, or the public source drops `water`'s `class`.

- Prediction, check when T545 merges: the record's write costs at most 10 percent of the long sweep's time at Rainier's
  summit and at a raised eye over `flevoland`, and the profile is bit-identical with and without it.
  Outcome (2026-12-20, T545 at d4258f48): held: medians of 20 runs 4.0 percent at the summit and 2.2 at 2,000 m
  over `flevoland` (best 1.5 and 4.1); the profile bit-identical by test and by equal skyline hashes.
- Prediction, check when T545 merges: at `table-mountain` and `fiordland` at least 90 percent of sea samples in sight
  come as 0 m with data, not NaN.
  Outcome (2026-12-20, T545 at d4258f48): held: 100 percent as data at both (99.7 and 97.6 percent within 2 m of
  0 m); the narrow-water trigger in Deferred fired (61 to 86 percent of water polygons untouched at 30 km): T546.
- Prediction, check when T546 merges: water polygons in sight at 30 km that no span touches are at most 5 percent.
  Outcome (2026-12-20, T546 at c6758985): missed at two of three: with the Deferred lookup built, fiordland 0 of 3,
  the Rainier summit 2 of 21 (10 percent), table-mountain 10 of 71 (14 percent), from 18 of 21 and 43 of 71 before; the
  rest are ponds 12 to 19 km out with a few visible cells no 0.5 degree ray rises over: the record's sampling, not the
  lookup. No supersede trigger fired; a finer record (Consequences: thinning) is the lever if it matters on the phone.
- Prediction, check by 2027-03-01: the owner keeps `skyWater` on by default after seeing it on the phone.
