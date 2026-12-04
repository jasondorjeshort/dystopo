# 0080. The map draped over the land in the Panorama, major roads first

Date: 2026-12-04
Status: under review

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
- **Layer B exists** (ADR 0073, T433): a phone-wide major-roads graph from z7 tiles (motorway, trunk, primary), whose
  tiles are kept per country as the "Roads for long routes" row once an area is downloaded.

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

Where this proposal departs: none of substance; it adds the measurement that most major roads seen from a summit lie
in a band under a degree tall near the far skyline (below), which bears on labels and on the zoom.

## Measurements (the spike, `devtool panorama-roads`)

A devtool command on this branch (`devtool/.../PanoramaRoadsSpike.kt`, `docs/reference/devtool-commands.md`, end
block): the `transportation` lines of the public OpenMapTiles-schema source (tunnels left out) at one zoom per band
(z12 to 10 km, z10 to 30 km, z8 to the 100 km range), densified (30 m, or 0.2 percent of the distance), stood 1 m above
the Panorama's own terrain (the viewshed's plan, `--source best`), tested three ways, drawn over the `panorama`
drawing. Desktop JVM on the second PC, `--no-daemon`, tiles from the cache after the first run; phone figures are
estimated from the documented ratio of the emulator's sweep time to the desktop's (about 1.4: the 0.5 degree sweep at Paradise to 100 km took 0.20 s on the emulator, `android-panorama-view.md`, and 0.145 s here), doubled for a real phone as an upper guess.

| Viewpoint (public), view | Vertices | Visible (ray) | Ray test | Viewshed + lookup | Agree ray/raster | Polar 64 agree |
|---|---|---|---|---|---|---|
| Paradise 46.786,-121.735, major | 20,387 | 0 | 203 ms (10 µs/v) | 386 + 15 ms | 100% | n/a |
| Paradise, major to minor roads | 23,238 | 26 (all within 10 km) | 233 ms | 392 + 10 ms | 99.9% | n/a |
| Mount St. Helens summit (highest within 300 m), toward Rainier | 17,616 | 10,847 | 552 ms (31 µs/v) | 414 + 9 ms | 77.7% | 95.7% |
| Mount Rainier summit (highest within 200 m), west | 22,628 | 14,366 | 342 ms (15 µs/v) | 372 + 11 ms | 89.0% | 97.1% |

- **Tiles per place**: 34 tiles (16 at z12, 9 to 12 at z10, 9 at z8), 0.6 to 1.7 MB, read and decoded in 90 to 115 ms
  from the cache (first fetch at Paradise: 13 tiles, 0.3 MB). The z8 band is the bulk (1.09 MB for 9 tiles).
- **Per frame**: projecting every visible vertex through the lens costs 1.6 to 2.4 ms for 11k to 14k vertices on the
  desktop; only 130 to 725 of them are on a 60 degree view, so culling by bearing first brings it under 0.3 ms. The
  spike's Java2D drawing, segment by segment, took 10 to 25 ms; one path per run per class is the build's shape.
- **Where the roads are**: from the summits, most visible major roads lie 1.5 to 3 degrees below the level, in a band
  under a degree tall above the far skyline's foot, 30 to 100 km out (PNGs: Rainier's summit facing 250, St. Helens
  facing 20 and at 15 degrees across facing 355). At 60 degrees across they read as fine coloured threads in the far
  ridges; zoomed to 15 degrees they are clear lines. From Paradise, a bowl, no motorway, trunk or primary road is in
  sight at all, and 26 vertices of the Paradise road itself with minor roads included.
- **The coarse zoom against the bands** (layer B's geometry is the z7 lines of the same classes): z7 lies a median of
  12 to 13 m and a 95th percentile of 55 to 63 m from the z10 and z8 lines; as an angle at its distance, a 95th
  percentile of 0.17 degrees at 10 to 30 km and 0.05 beyond 30 km (at 60 degrees across, 18 px per degree: 3 px and
  1 px; at 15 degrees across, 72 px per degree: 12 px and 4 px). Within 10 km the z7 tiles held no line in either view.
- **The tests disagree mostly at 30 to 100 km**, where the viewshed's cells are 240 m: a cell is visible when any ray
  sample in it is, so a road on the far side of a coarse cell is often called hidden (the raster said visible for 64 to
  84 percent of what the rays saw). The polar table, emulated by 64 skylines at ranges spaced geometrically from 1 km
  (each a full sweep here; a real one costs nothing extra, below), agreed with the rays on 96 to 97 percent and looked
  each vertex up in 16 to 19 ms for about 20k. A ray without crest refinement disagreed with the drawn skyline next to
  a slope (St. Helens 58 m below its summit: the drawn ground rose 7 degrees within 10 m while the ray's first sample at
  13 m missed it), so any test must march as the skylines do.

## Options

The choices are in three parts that combine: the occlusion test (A to D), the data (S1 to S3), and what the user sees
(U1 to U3).

### A. One line-of-sight ray per vertex

Each vertex is tested as a peak is (`Viewshed.peaks`' ray, `RayMarch.maxTangent` to its distance less two cells, crests
refined as the skylines are), visible when its own tangent plus half a cell reaches the ray's. Exact against the march;
no change to shared code; independent of the sweep's step. Cost 10 to 31 µs a vertex on the desktop, 0.2 to 0.55 s per
place, so up to about 0.4 to 1.1 s on a phone per place and range, off the main thread after the first skyline; scales with
vertices, so rivers and trails later multiply it. Setting: none.
Exit cost: nil (a function). Moving parts: one more step in `PanoramaData` per place.

### B. The viewshed raster

One `Viewshed.compute` over the same terrain (0.37 to 0.41 s desktop) and a lookup per vertex (10 ms). Reuses the
viewshed the Horizon view already computes for its overlay, where it is computed. Its cells are 15, 60 and 240 m by
band, so beyond 30 km it hides 16 to 36 percent of the road the rays see; its rays do not refine crests, so it disagrees
with the drawn skyline near the observer. Setting: none. Exit cost: nil. Moving parts: a viewshed per place in the
Panorama, which it does not compute today (memory: its three rasters, about a million cells each).

### C. A polar visibility table kept by the sweep

`LayeredSkyline`'s sweep keeps, per bearing bin, the running highest tangent at N ranges spaced geometrically from 1 km
to the view range (N = 64: 184 kB at 0.5 degrees; the three checkpoints and the view range are members, so the drawn
layers are rows of the table). A vertex is visible when its angle plus half a cell reaches the table's row at the range
just short of it, the two bins either side taken. The ray already holds the running maximum, and a skipped block only
skips ground below it, so writing the row at each checkpoint costs a comparison per sample (`RayMarch.maxTangent` gains
an optional output array; the sweep's results do not change). Lookup 16 to 19 ms for 20k vertices desktop; agrees with
A on 96 to 97 percent, leniently between two rows (terrain between the row's range and the vertex is not seen). The
same table answers "is this point in sight" for later layers (rivers, trails, a tapped place) at no further cost, and is
ADR 0064's line-of-sight primitive in the Panorama's own frame. Setting: N, fixed by measurement, not a user setting.
Exit cost: a parameter of the shared march, removable. Moving parts: the table per kept scene (two places kept).

### D. The map as a texture on a terrain mesh

What the orbit 3D apps do: render map tiles onto a triangulated DEM with a depth buffer (OpenGL ES, or a renderer's 3D
terrain), first person. Occlusion is free and every map feature comes at once (the owner's "full map"). It replaces the
Panorama's 2D Canvas scene for a 3D engine: a new rendering path on the phone, none in devtool, nothing in `shared`
(the scene split goes), a GPU memory budget, and labels and the skyline style redone. The scope of a separate proposal
(a rendering engine: the `proposal` skill's major choice). Setting: none. Exit cost: high. Moving parts: a 3D renderer.

### Draw order (with A or C)

Each road run is drawn just after the ground layer of the range band it lies in and before the nearer layers are
filled (far to near, as `PanoramaScene.layers` are): a road between 10 and 30 km is drawn after the 30 km layer and
covered by the 10 km and 3 km layers wherever their ground is higher. The checkpoints' occlusion then holds to the pixel,
whatever the vertex test's tolerance; the test is needed only within a band. Labels and marks stay above everything.

### S1. Map vector tiles through the one resolver

The `transportation` layer of the tiles the resolver answers for a window (open maps, areas, the cache, online under the
same rules as the Panorama's peaks), one zoom per band: z12 within 10 km, z10 to 30 km, z8 beyond (34 tiles, 0.6 to 1.7
MB per place at 100 km, most of it z8). Same data as the map, so the Panorama and the map agree (ADR 0077). Offline it
has what the user's packs and areas hold, usually a box much smaller than the 100 km view; online it spends the session
limit (ADR 0060) like the peaks' online read. Classes per band: motorway, trunk and primary everywhere; secondary to 30
km and tertiary to 10 km once the first layer is seen (the survey's thinning; z10 carries secondary, z12 the rest).
Tunnels left out, bridges kept. Exit cost: nil. Moving parts: a third reader beside peaks and towns.

### S2. Layer B's z7 tiles for the far band

The z7 tiles the "Roads for long routes" row keeps per country (ADR 0073), read directly (not the graph), for major
roads beyond 10 km wherever S1 has nothing deeper. Error at 0.05 degrees beyond 30 km and 0.17 at 10 to 30 km (95th
percentile), within a pixel to three at the opening's 60 degrees. Works offline across a whole country wherever an area
was downloaded, where packs and areas end a few km out. Classes: motorway, trunk, primary only (what z7 carries).
Exit cost: nil. Moving parts: none new (the tiles exist for routing).

### S3. Layer B's graph

The healed, snapped graph (`roads-z7-graph.idx`): its edges hold the same z7 lines snapped by up to two units (about
100 m at Rainier's latitude) plus the heal's connector lines of up to 1 km that are not roads, and it is built only
after a long route asks. No gain over S2 and two kinds of error. Rejected; kept as the record.

### U1. Always on

Roads drawn whenever data is there. Simplest; the survey found no app drawing roads without a way to turn them off, and
Google Earth's guide names clutter as the reason to turn them off. Setting: none.

### U2. A Roads row in the Layers panel, one show key (recommended shape)

"Roads" beside Satellites, Peaks, Sun and Flights under "Show:" in the Panorama's Layers panel and in the List view's
toggles, one synced key (`skyRoads`) as ADR 0078 made Flights one key for every view; on by default. The Horizon view's
round plot draws the sky and the skyline only and gets no roads, so the row is the Panorama's and the List's (the List
shows the key; it draws no lines). No data switch: roads come from data the phone already reads for the map. A user
setting because the apps split (skyline apps none, 3D maps all) and a wrong default clutters a view some users keep
for peaks (ADR 0044); default on because the owner's words make roads the expected case. `POST /panorama?roads=1|0`,
`GET /panorama` `roads` (counts by class and band, visible, drawn, the test's ms, the sources).

### U3. A control for classes or distance

A picker for which classes or how far. The survey found none in any app; the thinning by distance is one practice.
Not recommended (ADR 0044: one practice is clear); kept as the record.

### Labels

The visible major roads lie mostly in a band under a degree tall near the far skyline, where peak names already
crowd. Options: (L1) no road labels, a tap on a road shows its name and number on the card the peaks use (`ref` and
`name` from `transportation_name`, z8 and deeper); (L2) up to three numbered roads labelled ("I-5", "SR 410") by the
towns' pass of `HorizonLabels.placeAround`, after peaks and towns, none forced; (L3) every visible road named. L1 first,
L2 when the owner asks for labels on the land (a matter of look).

## Recommendation

**C for the test, with the band draw order, S1 with S2 behind it for the data, U2 for what the user sees, and L1 for
labels.** C costs nothing measurable in the sweep, agrees with a ray per vertex on 96 to 97 percent, and is exact at the
drawn checkpoints by the draw order; the same table serves rivers, trails and a tapped place later, where A's cost grows
with every vertex. A stays as the reference in devtool (the spike's ray test) and as the fallback if the table's
leniency between rows shows on the PNGs. S1 keeps the Panorama on the map's data (ADR 0077); S2 makes the far band work
offline across a country, the common case from a summit, at an error of about a pixel at the opening's zoom. U2 follows
the survey and ADR 0078's one-key pattern.

**The decision waits on the owner where it is a matter of look** (ADR 0031, the skill's rule): whether roads are on by
default, their colours (the spike: motorway red-orange, trunk orange, primary amber, opacity falling with distance to
40 percent at the range) and widths (2.4, 2.0 and 1.7 dp at 3 km, falling with the square root of distance, at least
0.6 dp), whether the List shows the row, and labels (L1 or L2). The build shows them in the task report with
screenshots, as alpha does.

**First implementation step**: `shared/horizon/DrapedLines.kt` (pure: lines in, vertices densified, stood on the
terrain, tested against the table, directions out) with `LayeredSkyline` keeping the table (`RayMarch.maxTangent`'s
optional rows; tests: the sweep's profiles unchanged, a synthetic ridge hiding a line beyond it, the draw order at a
checkpoint); `PanoramaScene.Layer` gains its band's road runs in px; `devtool panorama --roads` draws them (replacing
this spike); then the phone: `PanoramaData` reads the lines with the peaks (a reader in the resolver, S2 behind S1),
`PanoramaPlot` strokes one path per class per band, the Layers row and `skyRoads`, the debug route, a sweep step that
reads `GET /panorama` `roads` at the Rainier pack's summit. Rivers, lake shores and town outlines follow as their own
tasks on the same table and draw order; trails after them (their own class thinning: within 10 km).

## What would change this recommendation

- The phone's table write in the sweep costs more than 10 percent of the sweep's time (measured in the build): A, run
  once per place after the first skyline, instead.
- The table's leniency between rows shows on the PNGs (a road visible through a ridge between two rows): more rows, or
  A for vertices within a row's tolerance of the table.
- The owner finds the far threads clutter at the opening's zoom: draw roads only at 30 degrees across or narrower, or
  default the row off.
- Typical viewpoints show almost nothing (Paradise showed no major road): the layer's value rests on summits, and
  secondary roads to 30 km move into the first build.
- A 3D map renderer is adopted for another reason (D): the Panorama's map layers move onto it.
- The public source drops `class` or `brunnel` from `transportation`, or the roads rows are withdrawn (ADR 0073): S1
  alone, and the far band offline is lost.

## Claims to verify

- `RayMarch.maxTangent` skips a block only when its highest ground lies below the line the ray must beat, so the
  running maximum is unchanged across a skip (`shared/.../dem/Horizon.kt`, the block skip, its KDoc).
- The public source's `transportation` at z7 carries motorway, trunk and primary, z8 and z10 secondary, z12 tertiary and
  minor, and `brunnel` from z8 or lower (OpenMapTiles schema; `devtool roads-survey` `featuresByClass` at z7; the
  spike's `tiles` by band; `tilebuild/PROFILE.md` for the packs).
- `transportation_name` carries `ref` from z8 (`tilebuild/PROFILE.md`; the public schema).
- The roads rows keep z7 tiles per country on the phone once an area is downloaded (ADR 0073, its roads rows; T434).
- The ratio of about 1.4 between the emulator's and the desktop's for the sweeps (`android-panorama-view.md`: 0.20 s for the 0.5 degree
  sweep at Paradise to 100 km against the spike's 0.145 s); a real phone is unmeasured.
- No survey source shows an app drawing roads in a first-person panorama; the absence rests on thin sources
  (the benchmark's caveat).

## Critic's objections and responses

(none yet)
