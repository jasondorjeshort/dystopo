# 0080. The map draped over the land in the Panorama, major roads first

Date: 2026-12-04
Status: promoted to ADR 0080 (2026-12-04; the owner answered the look, and the Horizon view draws the same as the Panorama)

## Question

The Panorama (ADR 0064, `docs/reference/android-panorama-view.md`) draws the land as skyline layers at 3, 10 and 30 km
and the view range, names peaks and towns, and draws the sun, satellites and flights; nothing of the map lies on the
land. The owner, 2026-12-01: "Drawing a full map would be awesome but might be niche - but no, looking down off a peak
at roads is very normal", and by multiple choice "Proposal, main roads first" (idea
`docs/ideas/2026-12-01-roads-seen-from-a-peak-the-map-draped-in-the-panorama.md`, task T420). Decided here: how map
lines reach the Panorama's terrain (which data, which test hides them behind the land, where the work runs), which
classes at which distance, labels, and what the user sees and switches. In ten years the same path should carry rivers,
lake shores, town outlines and trails as further layers, and should not stand in the way of a full 3D map if one comes.

## Constraints that matter here

- Platforms: JVM and Android now, iOS later (`shared` commonMain pure Kotlin); permissive licences only; offline first;
  every feature agent-drivable (devtool command, debug route); agents write all code; the design goals (ADR 0025).
- **One scene for two drawers.** The Panorama's geometry is built in `shared` (`PanoramaScene`) and drawn by the
  phone's Canvas (`PanoramaPlot.kt`) and devtool (`panorama`) alike; a new layer follows that split.
- **Frame budget.** A drag or Follow rebuilds the scene every frame: measured 1.5 to 8 ms a build on the emulator inside
  16.7 ms (`android-panorama-view.md`). Whatever is per place is done off the main thread with the sweeps
  (`PanoramaData`); per frame only a rotation of precomputed directions.
- **Every view reads the same inputs** (ADR 0077): vector data comes through the one source resolver (`Holdings`: the
  maps, areas, the cache, online under Mobile data and the session limit), as the Panorama's peaks and towns already do.
- **Fair use of the public tile source** (CLAUDE.md, Rules): cached, few parallel requests, within the published limits.
- **No other product names** in user-visible text; **no Wi-Fi gates** (ADR 0023); a user setting only where apps or
  users split (ADR 0044); **what humans see** is built in alpha and adjusted by the owner (ADR 0031), so the look waits
  on the owner.
- **Layer B is decided** (ADR 0073; its builder T433 merged): a phone-wide major-roads graph from z7 tiles (motorway,
  trunk, primary), whose tiles the "Roads for long routes" row will keep per country once an area is downloaded (T434,
  unmerged at this writing); ADR 0079 then moves every holding under wants and cells (wave 55).
- **The names read already holds tiles over the view** (T430, ADR 0075): the Panorama reads whole OpenMapTiles-schema
  tiles at z10 to z12 over the view range for the peaks' names, online kept as a row, offline from packs and areas.

## Prior art

One read-only survey (2026-12-04, Sonnet-class, `brief/benchmark.md`); public sources are thin, so absence in a source
is not proof of absence in the app.

- **Skyline and panorama apps draw no map lines.** PeakFinder (terrain, peak names, sun and moon, a visibility range
  slider; peakfinder.com/mobile), Udeuschle's generator (summits only; udeuschle.de/help_01_en.htm) and ViewRanger
  Skyline (labels for peaks, places, lakes, towns, passes up to about 20 miles; no lines) draw labels, not roads.
- **Orbit 3D maps drape the map as a texture**, so the terrain hides roads for free: Gaia GPS 3D (any catalogue map in
  3D, Premium), FATMAP (satellite with trails, lifts, jeep roads), Mapy.com 3D (trails and paths by map type),
  PeakVisor's 3D map (trails, huts, cable cars; roads not documented). None of these is a first-person view from a
  point; none documents occlusion, width or fade.
- **Layers sit behind a toggle**: Google Earth's Roads layer (major roads when far, smaller ones nearer; a community
  guide advises turning roads off to study landforms: clutter), Gaia's overlays, PeakVisor's topo layers.
- **Common practice**: roads, where drawn, are part of the map on the terrain, behind a layer toggle, thinned by class
  with distance. **Outliers**: the skyline apps (labels only), closest to the Panorama today. **The survey's
  recommendation**: lines tested against the land, never drawn through it; major roads to the view range and smaller
  ones only near; a "Roads" row in the Layers panel, on by default (the apps split, ADR 0044); no class or distance
  picker; labels only for numbered major roads, later; rivers and lakes as follow-ups.

Where this proposal departs: it adds a line saying why roads are missing (none in the survey documents one), and the measurement that most major roads seen from a summit lie
in a band under a degree tall near the far skyline (below), which bears on labels and on the zoom.

## Measurements (the spike, `devtool panorama-roads`)

A devtool command on this branch (`devtool/.../PanoramaRoadsSpike.kt`, `docs/reference/devtool-commands.md`, end
block): the `transportation` lines of the public OpenMapTiles-schema source (classes matched exactly, so the
`*_construction` classes and ferries are out; tunnels left out by `brunnel`) at one zoom per distance band, densified
(30 m, or 0.2 percent of the distance), stood 1 m above the Panorama's own terrain (the viewshed's plan, `--source
best`), tested against the land, drawn over the `panorama` drawing. Desktop JVM on the second PC, `--no-daemon`, tiles
from the cache after the first run. **Phone figures are unmeasured**: the only comparable emulator figure (the 0.5
degree sweep at Paradise to 100 km, 0.20 s, `android-panorama-view.md`) was taken over less terrain and before T437's
crest refinement, so it gives no ratio (critic, objection 7); the build measures on the emulator.

**First run** (bands z12 to 10 km, z10 to 30 km, z8 to 100 km):

| Viewpoint (public), view | Vertices | Visible (ray) | Ray test | Viewshed + lookup | Agree ray/raster | Polar 64 agree |
|---|---|---|---|---|---|---|
| Paradise 46.786,-121.735, major | 20,387 | 0 | 203 ms (10 µs/v) | 386 + 15 ms | 100% | n/a |
| Paradise, major to minor roads | 23,238 | 26 (all within 10 km) | 233 ms | 392 + 10 ms | 99.9% | n/a |
| Mount St. Helens summit (highest within 300 m), toward Rainier | 17,616 | 10,847 | 552 ms (31 µs/v) | 414 + 9 ms | 77.7% | 95.7% |
| Mount Rainier summit (highest within 200 m), west | 22,628 | 14,366 | 342 ms (15 µs/v) | 372 + 11 ms | 89.0% | 97.1% |

**Revision run** (`--bands names`: the zooms and bands the Panorama's names read already reads, `Viewshed.readPeaks` at
`peakZoom`: z12 to 26.7 to 27.1 km, z11 to 53 to 54 km, z10 to 100 km; and the bracket, below):

| Summit | Tiles (z12, z11, z10) | Bytes | Decode | Vertices | Visible (ray) | All rays | Bracket 64 rows: ambiguous, rays | 128 rows: ambiguous, rays | Certain cases against the ray |
|---|---|---|---|---|---|---|---|---|---|
| St. Helens | 81, 81, 81 | 4.16 MB | 35 ms | 25,439 | 17,402 | 856 ms | 33.6%, 273 ms | 16.8%, 159 ms | 122 (0.5%) at 64, 187 (0.7%) at 128 |
| Rainier | 81, 81, 72 | 4.09 MB | 42 ms | 30,717 | 21,316 | 527 ms | 47.6%, 268 ms | 24.6%, 119 ms | 24 (0.1%) at 64, 35 (0.1%) at 128 |

- **Tiles per place**: the first run's own bands took 34 tiles, 0.6 to 1.7 MB (the z8 band 1.09 MB of it); the names
  read's tiles are 234 to 243, about 4.1 MB, but they are already read and kept for the names wherever the Panorama
  named peaks (ADR 0075's "Seen from the Panorama" row online; the packs, areas and cache offline), so roads from them
  cost no new read; decoding their `transportation` layer took 35 to 42 ms. The z10 band carries secondary roads too.
- **Per frame**: projecting every visible vertex through the lens costs 1.6 to 2.4 ms for 11k to 14k vertices on the
  desktop; only 130 to 725 of them are on a 60 degree view, so culling by bearing first brings it under 0.3 ms. The
  spike's Java2D drawing, segment by segment, took 10 to 25 ms; one path per run per class is the build's shape.
- **Where the roads are**: from the summits, most visible major roads lie 1.5 to 3 degrees below the level, in a band
  under a degree tall above the far skyline's foot, 30 to 100 km out (PNGs: Rainier's summit facing 250, St. Helens
  facing 20 and at 15 degrees across facing 355); at St. Helens every major-road vertex is in the 30 to 100 km band.
  At 60 degrees across they read as fine coloured threads in the far ridges; zoomed to 15 degrees they are clear
  lines. From Paradise, a bowl, no motorway, trunk or primary road is in sight at all, and 26 vertices of the Paradise
  road itself with minor roads included.
- **Coarser zooms against finer ones**: z7 (layer B's geometry) lies a median of 12 to 13 m and a 95th percentile of
  55 to 63 m from the first run's z10 and z8 lines (as an angle, 0.17 degrees at 10 to 30 km and 0.05 beyond: 3 px and
  1 px at the opening's 18 px per degree, 12 px and 4 px at 15 degrees across); z8 lies a median of 6 m and a 95th
  percentile of 26 to 29 m (0.03 degrees beyond 30 km) from the names read's z10 to z12 lines. Within 10 km the z7 tiles
  held no line in either view.
- **The tests disagree mostly at 30 to 100 km**, where the viewshed's cells are 240 m: a cell is visible when any ray
  sample in it is, so a road on the far side of a coarse cell is often called hidden (the raster said visible for 64 to
  84 percent of what the rays saw). The polar table, emulated by 64 or 128 skylines at ranges spaced geometrically from
  1 km (each a separate sweep here, not the single-sweep write the build specifies, objection 3), used alone agreed with
  the rays on 95.6 to 97.5 percent, wrong both ways (at St. Helens 280 vertices drawn where the ray says hidden and 472
  hidden where it says visible). Used as a bracket (option C below) it leaves 17 to 25 percent of the vertices to the
  ray at 128 rows (31 to 48 percent at 64), so the rays cost 119 to 159 ms instead of 527 to 856 ms; its certain cases
  differ from the ray on 0.1 to 0.7 percent, which comes from deciding by the table's 0.5 degree bins where the ray
  runs at the vertex's own bearing (the build tests the certain cases at the vertex's bearing between bins, or widens
  the bracket by the bins' difference). The spike's bracket lookup is unoptimised (94 to 196 ms; linear searches and
  boxed pairs). A ray without crest refinement disagreed with the drawn skyline next to a slope (St. Helens 58 m below
  its summit: the drawn ground rose 7 degrees within 10 m while the ray's first sample at 13 m missed it), so any test
  must march as the skylines do.

## Options

The choices are in three parts that combine: the occlusion test (A to D), the data (S1 to S3), and what the user sees
(U1 to U3).

### A. One line-of-sight ray per vertex

Each vertex is tested as a peak is (`Viewshed.peaks`' ray, `RayMarch.maxTangent` to its distance less two cells, crests
refined as the skylines are), visible when its own tangent plus half a cell reaches the ray's. Exact against the march;
no change to shared code; independent of the sweep's step. Cost 10 to 34 µs a vertex on the desktop, 0.2 to 0.86 s per
place over the names read's tiles; unmeasured on a phone; off the main thread after the first skyline, the progressive
pattern the peaks follow. A ray's cost grows with its length, so near layers (trails within 10 km) cost less per vertex
than far roads. Setting: none. Exit cost: nil (a function). Moving parts: one more step in `PanoramaData` per place.

### B. The viewshed raster

One `Viewshed.compute` over the same terrain (0.37 to 0.41 s desktop) and a lookup per vertex (10 ms). Reuses the
viewshed the Horizon view already computes for its overlay, where it is computed. Its cells are 15, 60 and 240 m by
band, so beyond 30 km it hides 16 to 36 percent of the road the rays see; its rays do not refine crests, so it disagrees
with the drawn skyline near the observer. Setting: none. Exit cost: nil. Moving parts: a viewshed per place in the
Panorama, which it does not compute today (memory: its three rasters, about a million cells each).

### C. A polar table that brackets, the ray deciding the rest (revised: critic, objections 3 and 4)

The view range's sweep (the outer of `LayeredSkyline`'s sweeps) keeps, per bearing bin, the highest tangent among its
samples at distance at most `r_k` for N rows `r_k` spaced geometrically from 1 km to the view range, refined samples
included at their own distance (`climbS`): recorded per row bin as samples land, then a prefix maximum over the rows at
the ray's end, so a crest refined after the march passed `r_k` still lands in the right row (T437's one-sample-late
refinement). `RayMarch.maxTangent` gains an optional rows array; the returned tangent, distance and every drawn skyline
are unchanged, and **the drawn layers stay separate sweeps** (the 3, 10 and 30 km sweeps and their goldens are
untouched; making them rows of the long sweep would save three sweeps but change their final refinement against T437's
sag tests, a later choice). A block skip only skips ground below the running maximum (verified, the critic's claims
table), so the rows are right across skips. Then per vertex: below the row short of it (`r_k <= d` less two cells) it is
hidden for certain; at or above the first row past it it is visible for certain (that row's extra ground lies beyond
the vertex); between the two, option A's ray decides. So the answer is A's up to the bins' resolution, at A's cost for
the ambiguous share only (17 to 25 percent at 128 rows, measured with emulated rows). **N = 128**, kept for the 0.5
degree sweep only (`PanoramaSweep.steps` sweeps 1, 0.5, 0.25 and 0.1 degrees; the table is not written by the others):
128 x 720 x 4 B = 369 kB a place, 737 kB for the two places kept; at 0.1 degrees it would be 1.8 MB, which is why not.
Roads wait for the 0.5 degree sweep (0.15 to 0.4 s desktop after the first); a scene still on the 1 degree sweep draws
none. Unit tests: rows equal separate sweeps to `r_k` on synthetic terrain with a crest straddling a row (within the
refinement's tolerance); the sweep's profiles unchanged with rows on; a vertex behind a synthetic ridge between two rows
decided by the ray. Setting: none (N is measured). Exit cost: low for roads, growing with each later layer that leans on
the same rows (rivers, outlines, trails), bounded by D's trigger below. Moving parts: the rows per kept place; the ray
for the ambiguous vertices.

### D. The map as a texture on a terrain mesh

What the orbit 3D apps do: render map tiles onto a triangulated DEM with a depth buffer (OpenGL ES, or a renderer's 3D
terrain), first person. Occlusion is free and every map feature comes at once (the owner's "full map"). It replaces the
Panorama's 2D Canvas scene for a 3D engine: a new rendering path on the phone, none in devtool, nothing in `shared`
(the scene split goes), a GPU memory budget, and labels and the skyline style redone. The scope of a separate proposal
(a rendering engine: the `proposal` skill's major choice). Setting: none. Exit cost: high. Moving parts: a 3D renderer.

### Draw order (with A or C)

Each road run is drawn just after the ground layer of the range band it lies in and before the nearer layers are
filled (far to near, as `PanoramaScene.layers` are): a road between 10 and 30 km is drawn after the 30 km layer and
covered by the 10 km and 3 km layers wherever their ground is higher. This holds the checkpoints to the pixel whatever
the vertex test's tolerance, but it adds nothing in the 30 km to view-range band, where the measured roads mostly are
(critic, objection 4): there the vertex test alone decides, which is why C brackets rather than decides. Labels and
marks stay above everything.

### S1. The `transportation` layer of the tiles the names read already reads (revised: critic, objection 1)

The Panorama's names read (`HorizonData.readPeaksAt`, `Viewshed.readPeaks` at `peakZoom`) already reads whole
OpenMapTiles-schema tiles over the view range: at 100 km and 47 degrees north z12 to about 27 km, z11 to about 53 km and
z10 to the range, through the one resolver under the names purpose (ADR 0077 decision 3; open maps, areas, the cache,
online kept as the "Seen from the Panorama" row, ADR 0075). S1 reads the `transportation` layer of those same tiles:
z12 within 27 km, z11 to 53 km, z10 beyond, the same purpose, the same row, **no new online read and no new holding**;
online and offline exactly where the names are (and with the names' limits: no online read aloft, ADR 0060). Measured:
234 to 243 tiles, about 4.1 MB a place already held, 35 to 42 ms to decode the layer, 25k to 31k vertices. Classes:
motorway, trunk and primary everywhere; secondary is in z10 and deeper, so secondary to the view range costs nothing
more if the owner wants it (an owner question). The spike's first bands (z12, z10, z8: a z8 read no other reader asks
for, 1.09 MB a place, the bulk) are rejected and kept as the record. Exit cost: nil. Moving parts: a second layer read
from tiles already decoded for peaks.

**Tunnels** (critic, objection 2). The public source carries `brunnel` at z7 to z12 (the critic decoded the cached
build); the project's own packs carry it at z12 and deeper only (`tilebuild/PROFILE.md`), so at z10 and z11 a pack's
tunnel is an ordinary road, and its vertices on the mountain above it would pass the test (the Mont Blanc tunnel, 11.6
km under the massif in the public `montblanc` area). The schema needs `brunnel` (tunnel at least) on `transportation`
at z10 and z11, the zooms the Panorama reads below z12: **a tilebuild follow-up** (the profile and rebuilt packs).
Until a pack carries it, a pack member's z10 and z11 roads are drawn only where that pack's own z12 tiles show no
tunnel within two z12 units of the line (packs hold every zoom over their box, so the z12 tiles are local reads; areas
and the cache hold public tiles, which carry `brunnel`). A fixture: the Mont Blanc tunnel is never drawn, from the
public tiles and from the `montblanc` pack. `*_construction` classes and ferries are out by the exact class match.

### S2. Layer B's z7 tiles as the offline fallback (revised: critic, objections 1 and 5)

The z7 tiles the "Roads for long routes" row keeps per country (ADR 0073), read directly (not the graph), for major
roads beyond 10 km only where the names purpose has no tile (offline, no pack, area or cache over that part of the
view). Error 0.05 degrees beyond 30 km and 0.17 at 10 to 30 km (95th percentile). **Not built yet**: the roads rows are
T434 (wave 54, unmerged at this writing), and ADR 0079 moves holdings under wants and cells (T443b, the store swap
T444c, wave 55). So S2 comes after both, as a follow-up; reading z7 for the Panorama while the map draws deeper is a
divergence, so it is a `Holdings` purpose of its own (`roadsFallback`, citing ADR 0073 and this record) with its line in
`/agree`. Exit cost: nil. Moving parts: none new (the tiles exist for routing).

### S3. Layer B's graph

The healed, snapped graph (`roads-z7-graph.idx`): its edges hold the same z7 lines snapped by up to two units (about
100 m at Rainier's latitude) plus the heal's connector lines of up to 1 km that are not roads, and it is built only
after a long route asks. No gain over S2 and two kinds of error. Rejected; kept as the record.

### U1. Always on

Roads drawn whenever data is there. Simplest; the survey found no app drawing roads without a way to turn them off, and
Google Earth's guide names clutter as the reason to turn them off. Setting: none.

### U2. A Roads row in the Layers panel, one sky-view key, and a roads line (recommended shape)

"Roads" beside Satellites, Peaks, Sun and Flights under "Show:" in the Panorama's Layers panel and in the List view's
toggles, one synced key (`skyRoads`): the sky views are one owner with one key (ADR 0068; ADR 0078 is flights' map
toggle, not this). The Horizon view's round plot draws the sky above the skyline and the skyline ring, never the ground
inside it, so it draws no roads and shows no row: a documented divergence from ADR 0068's one row per sky view (critic,
objection 10). On by default. No data switch: roads come from tiles the phone already reads for the names. A user
setting because the apps split (skyline apps none, 3D maps all) and a wrong default clutters a view some users keep for
peaks (ADR 0044).

**The roads line** (critic, objection 6): under the Roads row (and in the List with the toggles), one sentence in the
peaks' style, naming why roads are missing and the lift, so "none in sight" never looks like "no data":
- "No major road in sight from here." (roads read, none visible; Paradise's case);
- "Roads: none read here. No offline map covers the view: download an area in Offline maps.";
- "Roads: not read online. The online data limit for this session is reached (Settings › Sources).";
- "Roads: not read online. Mobile data is off for the online map (Settings › Sources).";
- "Roads: not read online while flying." (the names-aloft rule; lifted on landing);
- "Roads: off." is the row itself.
The wording is the owner's to adjust (ADR 0031); the line's existence is not taste. `GET /panorama` `roads`: counts by
class and band, visible, drawn, the test's ms (rows, ambiguous, rays), the sources and zooms, `reason`;
`POST /panorama?roads=1|0`; a `features-sky` step reads `roads.reason` and the counts at the Rainier pack's summit.

### U3. A control for classes or distance

A picker for which classes or how far. The survey found none in any app; the thinning by distance is one practice.
Not recommended (ADR 0044: one practice is clear); kept as the record.

### Labels

The visible major roads lie mostly in a band under a degree tall near the far skyline, where peak names already crowd.
Options: (L1) no road labels, a tap on a road shows its name and number on the card the peaks use, from
`transportation_name` in the same tiles (the names read's zooms: the public source's z10 carries primary roads' names,
its z8 did not; packs carry `ref` from z8); (L2) up to three numbered roads labelled ("I-5", "SR 410") by the towns'
pass of `HorizonLabels.placeAround`, after peaks and towns, none forced; (L3) every visible road named. L1 first, L2
when the owner asks for labels on the land (a matter of look).

## Recommendation

**C as a bracket with A deciding the ambiguous vertices, with the band draw order; S1 (the names read's own tiles) for
the data, S2 as an offline fallback after T434 and ADR 0079's store swap; U2 with the roads line; L1 for labels.** The
bracket keeps A's answer (exact against the march up to the table's bins) at about a quarter of A's ray cost, and the
same rows serve later layers; S1 adds no read, no holding and no new data flow, follows ADR 0077's one input per
purpose and the fair-use rule, and brings secondary roads for free; U2 follows the survey and ADR 0068's one key, and
the roads line makes every absence say why and how to lift it.

**The decision waits on the owner where it is a matter of look** (ADR 0031, the skill's rule): whether roads are on by
default, their colours (the spike: motorway red-orange, trunk orange, primary amber, opacity falling with distance to
40 percent at the range) and widths (2.4, 2.0 and 1.7 dp at 3 km, falling with the square root of distance, at least
0.6 dp), labels (L1 or L2), whether the List shows the row, whether secondary roads within 30 km (or to the range, free
from z10) come in the first build, and the roads line's wording. The build shows them in the task report with
screenshots, as alpha does.

**Dependencies and build order** (critic, objection 5): (1) S1 with C and U2 need nothing unmerged: the names read and
its purpose exist (T430); the roads ride the names purpose, so `Holdings` gains no purpose for them and `/agree` gains a
`roads` line per view (sources and zooms; equal to the names' by construction). (2) The tilebuild follow-up for
`brunnel` at z10 and z11, any time; the z12 subtraction stands until packs are rebuilt. (3) S2 after T434 merges and
after T444c (ADR 0079's store swap), with its `roadsFallback` purpose and `/agree` line. **First implementation step**:
`shared/horizon/DrapedLines.kt` (pure: lines in from decoded tiles, vertices densified, stood on the terrain, decided by
the bracket and the ray, directions out) with the rows in `RayMarch.maxTangent` and `LayeredSkyline` (the unit tests in
C); `PanoramaScene.Layer` gains its band's road runs in px; `devtool panorama --roads` draws them (replacing this
spike, with `--reference` running every vertex by ray to report the certain cases against it); then the phone:
`PanoramaData` decodes `transportation` with the peaks, `PanoramaPlot` strokes one path per class per band, the Layers
row, the roads line, `skyRoads`, the debug route and the sweep step. Rivers, lake shores and town outlines follow as
their own tasks on the same rows and draw order; trails after them (within 10 km).

## What would change this recommendation

Each figure is reported by `devtool panorama --roads --reference` (and the phone's `GET /panorama` `roads`) at the
three public viewpoints (Paradise, St. Helens' summit, Rainier's summit):
- The bracket's certain cases differ from the reference ray on more than 1 percent of a place's vertices (measured 0.1
  to 0.7 percent with emulated rows): the build's bin handling is wrong, or A alone.
- The ambiguous share exceeds 30 percent at 128 rows at either summit (measured 17 to 25 percent): more rows, or A
  alone.
- Writing the rows costs more than 10 percent of the 0.5 degree sweep's time on the emulator: A alone, run after the
  first skyline.
- Roads take more than 1.5 s after the 0.5 degree sweep on the emulator at Rainier's summit (the rays for the ambiguous
  share, unmeasured on a phone): fewer vertices (coarser spacing far out) or the rays in parallel.
- Fewer than 300 visible major-road vertices on the opening's view (60 degrees across) from Rainier's summit facing 250
  (measured 725 with the first bands): the layer's value from summits is in doubt; secondary roads move into the first
  build.
- The owner finds the far threads clutter at the opening's zoom: draw roads only at 30 degrees across or narrower, or
  default the row off.
- A third draped layer leaves more than 50 percent of its vertices ambiguous (rivers in valleys just behind ridges are
  the worst case): the 2D path has reached its limit, and D's proposal is written.
- The public source drops `class` or `brunnel` from `transportation`: S1 changes with it; the tunnel rule needs the
  rebuilt packs.

## Claims to verify

- `RayMarch.maxTangent` skips a block only when its highest ground lies below the line the ray must beat (verified by
  the critic); T437's refinement raises the maximum one sample late, which the rows' prefix maximum absorbs (C).
- The public source's `transportation`: z7 motorway, trunk, primary; z8 the same, no secondary; secondary from z10;
  tertiary and minor at z12; `brunnel` from z7 (the critic's decode of the cached build); packs: `brunnel` at z12+ only
  (`tilebuild/PROFILE.md`).
- `transportation_name`: the public z8 holds motorway and trunk only, z10 primary; packs z8 to z14 with `ref`.
- The names read's zooms and bands: `Viewshed.readPeaks` (z12 to `peakBandM(12)`, z11 to `peakBandM(11)`, z10 over the
  range at 100 km and 47 degrees north); the Panorama's names purpose (T430, `android-panorama-view.md`).
- The roads rows (S2) are not built until T434 merges; ADR 0079's store swap is T444c.
- No survey source shows an app drawing roads in a first-person panorama; the absence rests on thin sources (the
  benchmark's caveat).

## Critic's objections and responses

Critic review: `0080-critic-review.md` (0 blocking, 6 serious, 5 minor). The coordinator ruled on the technical
points (2026-12-04); responses below.

1. **Serious: the far band was a new online read beside the names read.** Response: true; S1 now reads the
   `transportation` layer of the tiles the names read already holds (z12, z11, z10), the same purpose and row, no new
   read or holding; the z8 band is rejected and kept as the record; measured (4.1 MB already held, 35 to 42 ms decode,
   z8 against them 0.03 degrees at 95 percent). S2 is the offline fallback only. Resolution: accepted.
2. **Serious: tunnels in packs at z10 and z11.** Response: the schema needs `brunnel` at z10 and z11 (a tilebuild
   follow-up); until then a pack's z10 and z11 roads are drawn only where its own z12 tiles show no tunnel; the Mont
   Blanc tunnel as a fixture; construction classes and ferries out by the exact match, stated. Resolution: accepted.
3. **Serious: the row write is not what the spike measured; T437's refinement.** Response: the row is specified as the
   prefix maximum of samples at distance at most `r_k`, refined samples at their own distance; the drawn layers stay
   separate sweeps (goldens unchanged); the unit test against separate sweeps is in C. The bracket makes the rows'
   small errors cost only ambiguous-share, not wrong answers. The spike still emulates rows by separate sweeps; the
   real write is measured in the build against the triggers. Resolution: accepted with change (measured in the build).
4. **Serious: the table's error is where the roads are; triggers cannot fail.** Response: C now brackets and A
   decides the ambiguous vertices; measured at both summits: ambiguous 17 to 25 percent at 128 rows (not the critic's
   predicted few percent), rays 119 to 159 ms instead of 527 to 856, certain cases 0.1 to 0.7 percent against the ray
   (bins, to be fixed in the build); every trigger is now a number the devtool and the debug route report. Resolution:
   accepted.
5. **Serious: S2 and the reader rest on unbuilt work and a store about to be replaced.** Response: S1 rides the names
   purpose, so it needs nothing unmerged and adds no purpose; `/agree` gains a `roads` line; S2 waits for T434 and
   T444c, with its own `roadsFallback` purpose and `/agree` line; the build order is stated. Resolution: accepted.
6. **Serious: every absence is silent.** Response: the roads line under the Roads row names each reason and its lift
   ("No major road in sight from here." against each cause), `roads.reason` in `GET /panorama`, a `features-sky` step;
   the wording is the owner's (ADR 0031). Resolution: accepted.
7. **Minor: the phone estimate rests on unlike measurements.** Response: the ratio is withdrawn; phone figures are
   marked unmeasured, the build measures them (a trigger). Resolution: accepted.
8. **Minor: L1 has no name for far primary roads at z8.** Response: names come from `transportation_name` in the names
   read's tiles (public z10 carries primary). Resolution: accepted.
9. **Minor: the table's size for one step only.** Response: kept for the 0.5 degree sweep only, 369 kB a place at 128
   rows (737 kB for two places; 1.8 MB at 0.1 degrees, hence not); roads wait for that sweep. Resolution: accepted.
10. **Minor: citations.** Response: ADR 0064's "line-of-sight primitive" removed; the key cites ADR 0068; the Horizon
    view's missing row is stated as a divergence; the three visibility answers (the Horizon view's viewshed overlay,
    the peaks' rays, the Panorama's bracket) are a documented divergence under ADR 0077 rule 1: the overlay's 240 m
    cells may shade a road's cell the Panorama draws, and the `/agree` `roads` line says so. Resolution: accepted.
11. **Minor: C's exit cost understated.** Response: low for roads, growing with each layer on the same rows; D gains a
    trigger (a third layer more than 50 percent ambiguous). Resolution: accepted.
