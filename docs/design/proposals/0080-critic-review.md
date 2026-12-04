# Critic review of proposal 0080 (the map draped over the land in the Panorama, major roads first)

Date: 2026-12-04
Reviewer: critic agent (read-only on the proposal; one rerun of the spike, offline from the cache)

Read: `CLAUDE.md`; the proposal; `shared/.../dem/Horizon.kt` (`RayMarch.maxTangent`, `crest`, `Horizon.sweep`);
`shared/.../horizon/LayeredSkyline.kt`, `PanoramaScene.kt`, `PanoramaAim.kt` (`PanoramaSweep.steps`);
`shared/.../dem/Viewshed.kt` (`peakZoom`, `peakBandM`, `readPeaks`); `androidApp/.../app/panorama/PanoramaData.kt`,
`PanoramaPlot.kt` (`drawGround`); `androidApp/.../app/horizon/HorizonData.kt` (`readPeaksAt`); the spike
`devtool/.../PanoramaRoadsSpike.kt`; ADRs 0064, 0068, 0073, 0075, 0077, 0078, 0079; `docs/TASKS.md` (T420, T434,
T437, T448, T449); `docs/reference/android-panorama-view.md`, `android-online.md`, `android-horizon-view.md`,
`devtool-commands.md`; `tilebuild/PROFILE.md`.

## Claims verified

| Claim | Verdict | Evidence |
|---|---|---|
| `RayMarch.maxTangent` skips a block only when its ground lies below the line the ray must beat, so the running maximum is unchanged across a skip | **True** | `Horizon.kt` 357-381: `floorLine` is the minimum over the block of `eye + line*s + c*s^2` (convex, ends and vertex checked); a block is skipped only when `block[0] < floorLine`, i.e. every sample in it has tangent below `line = max(best, floorTan)`; the sweep passes `floorTan = -inf`. The early exit (line 354) also leaves the maximum unchanged (rows past it are the final `best`). **But** see objection 3: T437's crest refinement raises `best` retroactively, one sample late, and its bracket can straddle a row's range. |
| The public source's `transportation`: z7 motorway, trunk, primary; secondary from z10 (the claim says "z8 and z10"); z12 tertiary and minor; `brunnel` from z8 or lower | **True for the public source, with corrections** | Decoded the cached build `20261122_124456_pt` (scratch script, every cached tile per zoom): z7 (287 tiles) motorway 546, trunk 620, primary 608, plus `*_construction` classes and ferry; `brunnel` present at z7 (bridges, 4 tunnels). z8 (12 tiles): motorway, trunk, primary, rail, ferry, **no secondary**; brunnel present. z10: secondary 164. z12: tertiary 1,163, minor 2,188. **Own packs differ**: `tilebuild/PROFILE.md` gives `brunnel` at **z12+ only** (objection 2). |
| `transportation_name` carries `ref` from z8 | **Partly** | Public z8: `transportation_name` holds trunk (53, all with ref) and motorway (43) only, **no primary**; z10 primary 8. Packs: z8-14 with `ref` (`PROFILE.md`). A tapped primary road beyond 30 km has no name at z8 (objection 8). |
| The roads rows keep z7 tiles per country on the phone once an area is downloaded | **Not yet true** | ADR 0073 decides it; T434, which builds it, is planned in wave 54 and **not merged** (`docs/TASKS.md`: T433 and T436 merged, T434 has no Status line). The storage then moves under ADR 0079's wants (wave 55). Objection 5. |
| The emulator/desktop ratio about 1.4 | **Not supported** | `android-panorama-view.md` 228-230: the 100 km figure (0.20 s at 0.5 degrees) was measured with "the pack ends inside the range", i.e. less terrain than the spike's `--source best`, and before T437 (merged 2026-12-03) added crest refinement to the sweep, which the spike runs with. Unlike workloads in both directions. Objection 7. |
| No survey source shows a first-person road panorama | Accepted as stated (the benchmark's caveat); not re-surveyed. |
| Spike figures (St. Helens) | **Reproduced** | Rerun `panorama-roads --from 46.1912,-122.1944 --summit-m 300 --name helens --bearing 20 --polar 64`, `--no-daemon`, nothing fetched: 17,616 vertices, 10,847 visible by ray, 31.3 µs/vertex, raster agreement 77.7%, polar 95.7%, table 184,320 bytes, z8 band 1,086,366 bytes for 9 tiles. **New from the same JSON**: every vertex (17,615) lies in the 30-100 km band; the 10 and 30 km bands hold none. The polar table drew 10,655 against the rays' 10,847: of 752 disagreements, **280 drawn where the ray says hidden** and **472 hidden where the ray says visible** (objection 4). |

## Objections

### 1. Serious: the far band's data is a new online read beside one the Panorama already makes

**Evidence.** The Panorama's names read (`HorizonData.readPeaksAt`, T430) reads `Viewshed.readPeaks` at
`peakZoom` for the range: at 100 km and 47 degrees north `peakZoom` is z10 (`floor(log2(27,300 km / 25 km)) = 10`),
and `readPeaks` reads z12 to `peakBandM(12)` (about 27 km), z11 to about 53 km and **z10 over the whole 100 km
square**. These are whole OpenMapTiles-schema tiles: the `transportation` layer is in them. Online they are fetched by
`OnlinePeaks.read` and kept as the "Seen from the Panorama, 100 km around ..." row (ADR 0075); offline they come from
the same packs, areas and cache. S1 instead asks z12 to 10 km, z10 to 30 km and **z8 to 100 km**: z8 is a tile set no
other sky-view reader asks for, and it is the bulk of S1's bytes (1.09 of 1.7 MB per place, reproduced). So S1 adds,
per place, an online read of about 1 MB that duplicates ground already held at a finer zoom, a second holding to list
(ADR 0075's rule: "a holding added later gets its row in the same change") and, after wave 55, a want with a reason of
its own (ADR 0079 decision 1). That is a new data flow, which CLAUDE.md › Decisions says is flagged to the owner, not
built; the proposal does not flag it, and it sits badly with the fair-use rule (no fetching what is already held).
z10 also carries secondary roads, so the first build would get secondary to 100 km for free if the owner wants it.

**Resolve.** Make S1 "the `transportation` layer of the tiles the names read already reads" (same zooms, same
purpose, same kept row), measured in the spike: vertices, decode ms and the z10-vs-z8 geometry at 30-100 km. Keep a
separate z8 read only where the names read has no tile, and if it stays, list it as a new data flow among the owner's
questions with its bytes per place.

### 2. Serious: tunnels cannot be left out of the project's own packs at the bands' zooms

**Evidence.** `tilebuild/PROFILE.md`, `transportation`: "`brunnel` | bridge, tunnel or ford (**z12+**)". ADR 0079
decision 5 keeps the outdoors profile as a want's schema where a pack covers it. S1 reads packs first (the resolver's
order), so at z10 and z8 a pack's tunnel is an ordinary road. Its vertices stand on the ground above the tunnel and
pass the visibility test (they lie on the surface facing the observer), so it is drawn over the mountain. The public
area `montblanc` has exactly this case: the Mont Blanc tunnel's road, 11.6 km under the massif, drawn across the
glaciers from any summit around it. The public source does carry `brunnel` at z7 to z10 (verified), so the spike,
which reads only the public source, could not see this.

**Resolve.** One of: read tunnels from z12 where the member holds z12 and subtract them; or add `brunnel` (tunnel
only) at z7+ in `tilebuild`'s profile, which is the clean fix but means rebuilt packs (a tilebuild task); or, per
member, use the public schema's lines when the pack's schema lacks `brunnel` at that zoom. State the choice, and add
the Mont Blanc tunnel as a unit or devtool fixture ("a known tunnel is never drawn"). Also state that the
`*_construction` classes are left out (they are present from z7; the spike drops them only because the class match is
exact).

### 3. Serious: option C's row write is not what the spike measured, and T437's refinement makes the naive write wrong

**Evidence.** The proposal says the table costs "a comparison per sample", that "the sweep's results do not change",
and that "the three checkpoints and the view range are members, so the drawn layers are rows of the table". Today
`LayeredSkyline.sweep` runs **one `Horizon.sweep` per range** (four for 100 km); the spike emulates the table the same
way (64 separate sweeps, `polar.sweeps` 672 ms). A single sweep writing rows differs in two ways that matter since
T437:
- `crest` refines the crest at `s1` only when the sample after it, at `s`, has been taken (`Horizon.kt` 397-402), and
  searches the bracket `[s0, hi]`, so `best` can rise to a point `climbS` lying either before or after a row's range
  `r_k` that the march has already passed. A row written "when `s` crosses `r_k`" can include ground beyond `r_k`
  (a too-high row hides roads just in front of a ridge) or miss a refined crest just short of it.
- A separate sweep to `r_k` clamps its final refinement to `min(rangeM, ...)` (line 415); a long sweep does not, so if
  the drawn near layers become rows of the long sweep they change slightly against today's goldens (T437's sag
  tests), contrary to "results do not change".
The 96 to 97 percent agreement was therefore measured for a table built by separate sweeps, not for the write the
first implementation step specifies.

**Resolve.** Specify the row as "the highest tangent among samples at distance at most `r_k`, refined samples
included at their own distance" (record per row bin as samples land, a prefix maximum at the ray's end), and say
whether the drawn layers stay separate sweeps or become rows. Unit test: on synthetic terrain with a crest straddling
a row, rows equal separate sweeps to `r_k` within the refinement's tolerance. Re-measure agreement with the real
single-sweep write in the spike before the ADR. (A side benefit worth stating if rows replace the four sweeps: the
three inner sweeps go, which cuts the sweep's cost.)

### 4. Serious: the table's error is mostly where the roads are, both ways, and the triggers that would catch it cannot fail

**Evidence.** The recommendation rests on "exact at the drawn checkpoints by the draw order". In the rerun at St.
Helens no vertex lies within 30 km; all 17,615 are in the 30-100 km band, which has no checkpoint inside it, so the
draw order contributes nothing there and the table alone decides. The disagreement is not only "lenient between
rows": 280 vertices drawn where the ray says hidden (a road through the near side of a ridge) and 472 hidden where it
is visible (the two-bin maximum), out of 10,847 the rays show. The rows are 7.6 percent of the distance apart (64
rows geometric from 1 to 100 km), about 4 km of unexamined ground in front of a road at 55 km. The triggers in "What
would change" are "shows on the PNGs" and "almost nothing" at typical viewpoints: an eye judgement and an unquantified
word, which cannot fail.

**Resolve.** Use the table to bracket instead of to decide: with `row_before(d)` (rows short of the vertex) and
`row_after(d)` (the first row beyond it), a vertex below `row_before` is hidden for certain and one at or above
`row_after` is visible for certain (the row's extra ground lies beyond the vertex and cannot hide it); only vertices between the
two get option A's ray. That is exact up to the march's own sampling, keeps C's cost for the bulk, and makes A's
cost scale with the ambiguous share rather than with every vertex; measure that share in the spike (expected a few
percent). Then write the triggers as numbers the devtool reference reports: for example "vertices drawn where the
reference ray says hidden, per place at the three public viewpoints, at most 0.5 percent" and "visible major-road
vertices on the opening's view from the Rainier pack's summit at least N".

### 5. Serious: S2 and the reader rest on work that is not built and on a store about to be replaced; the proposal names neither

**Evidence.** S2's "Moving parts: none new (the tiles exist for routing)": the roads rows are T434, unmerged; a
"Main roads only" area is T449, after T434. ADR 0079 (accepted 2026-12-03) replaces the area records with wants and
cells over the next wave (T443b, T444c store swap, T444b schema per want and derived data keyed by cells); the
proposal does not cite it. ADR 0077 decision 3 requires a new reader to be a named `Holdings` purpose citing its
record where it diverges, and its Consequences say "a new view or reader must join the holder and the resolver, and
`/agree`"; reading z7 for the Panorama's far band while the map draws z8 and deeper is such a divergence, and the
proposal names neither the purpose nor the `/agree` entry. Building the reader now on `Holdings` as it is means
rebuilding it after T444c.

**Resolve.** State the order: the build after T434 (S2) and after T444c (the store), or S1 alone first with S2 a
follow-up. Name the purpose (for example `Holdings.Purpose.roads(aloft)`, with the aloft rule of the names purpose:
no online read aloft, ADR 0060) and the `/agree` line for roads (sources and zooms per view). If objection 1's
resolution is taken, the purpose is the names purpose and most of this falls away.

### 6. Serious: every way roads go missing is silent, and none names its lift

**Evidence.** Roads are absent when: the session's data limit is reached (`directSessionMb`, lifted in Settings ›
Sources or a new session); mobile data is off for the online source (`directOnMobileData`, Settings › Sources); the
fix is aloft (no online read by the names-aloft rule); no pack, area or roads row covers the far band (lifted by
Offline maps, "Roads for long routes: Get", once T434 exists); the Roads row is off (the Layers panel). The proposal's
only report is `GET /panorama` `roads` for agents. The peaks already have user sentences for the same causes
(`android-horizon-view.md`: "No peak names: the online data limit for this session ... is reached", the terrain
line's "No elevation data here (no offline map, no online source)"). At Paradise the true answer is "no major road in
sight", which looks the same as "no road data". A refusal with no lift shown is the case the brief calls an
objection.

**Resolve.** A roads line in the Panorama's Layers panel (or beside the peaks' line) in the same sentence style:
"No major road in sight from here." against "Roads: none read here (no offline map covers the view; mobile data is off
for the online map in Settings › Sources)", each cause naming its lift; the same reasons in `GET /panorama`
`roads.reason`; a `features-sky` step that reads it. Wording is the owner's (ADR 0031); the existence of the line is
not taste.

### 7. Minor: the phone cost estimate for option A rests on a ratio of unlike measurements

**Evidence.** See Claims (the 1.4 ratio). Only A's phone estimate (0.4 to 1.1 s) and the doubling for a real phone
use it; C's case does not depend on it. **Resolve.** Mark the phone figures as unmeasured, or measure one emulator
sweep after T437 at a viewpoint with full coverage; the build's trigger ("more than 10 percent of the sweep's time")
already measures C on the device.

### 8. Minor: L1's tap card has no name for far primary roads

**Evidence.** Claims table: public z8 `transportation_name` holds motorway and trunk only. **Resolve.** Read names at
the names read's z10 (objection 1) or say in L1 that primary roads beyond the z10 band show their class only.

### 9. Minor: the table's size is given for one step only

**Evidence.** `PanoramaSweep.STEPS` are 1, 0.5, 0.25 and 0.1 degrees; the Panorama keeps a skyline per step and two
places (`PanoramaData.Place.skylines`). At 0.1 degrees a 64-row float table is 3600 x 64 x 4 = 922 kB, not 184 kB.
**Resolve.** Say the table is kept for the finest step only (or for each), and its worst size; say which step's bins
the vertex test reads while a finer sweep is pending.

### 10. Minor: citations that do not say what the proposal says

**Evidence.** ADR 0064 contains no "line-of-sight primitive" (grep: no match for "primitive" or "line of sight"); the
project's principle that line of sight is one computation is about the viewshed (`Viewshed.compute`) being reused, and
option C adds a third visibility answer beside the viewshed raster and the peaks' rays, which disagree with each other
(raster 77.7 percent against the rays at St. Helens). The one sky-view key follows ADR 0068 ("the sky views (Horizon,
Panorama, List) are one owner with one key"), not ADR 0078, which is flights' map toggle; under ADR 0068 the Horizon
view would show the row too, which the proposal leaves out without saying why. **Resolve.** Cite ADR 0068, say why
the Horizon view has no row, and record the three visibility answers as a documented divergence (ADR 0077 rule 1:
the Horizon view's viewshed overlay may shade a road's cell the Panorama draws).

### 11. Minor: C's exit cost is understated

**Evidence.** "Exit cost: a parameter of the shared march, removable" is true on the day the roads alone use it. The
proposal's own plan puts rivers, lake shores, town outlines, trails and tapped places on the same table and draw
order; after those, removing it means re-testing every layer. **Resolve.** Say so: exit cost low for roads, growing
with each layer; the trigger for D (below) is what bounds it.

## The strongest case against the recommendation

Option A alone is exact against the march the skyline is drawn with, needs no change to `RayMarch` or its goldens,
and costs 0.2 to 0.55 s per place on the desktop, off the main thread after the first skyline: roads arriving a
second after the ridges is the same progressive pattern the peaks already follow. Its cost argument ("scales with
vertices, so rivers and trails multiply it") is weaker than stated: a ray's cost grows with its length, and trails,
the layer with the most vertices, are near (the proposal thins them to 10 km), where rays are short and cheap. C
buys speed with a shared-march change, a second set of rows per step and a measured error in both directions in the
band where the roads are. The best alternative is therefore not A alone but the bracket of objection 4: C's rows
decide the certain cases, A the ambiguous few, which keeps C's speed and A's exactness.

On data, the case against S1 as written is objection 1: the Panorama already holds whole tiles at z10 to z12 over the
view range wherever it named the peaks. Reading roads from those tiles is the option most in keeping with ADR 0077
(one input per purpose), with fair use, and with ADR 0075/0079's holdings; S2 then becomes an offline fallback after
T434 and wave 55, not a co-equal source.

## Hidden coupling

- **Later layers.** The table and draw order become the occlusion path for every draped layer; rivers sit in valley
  floors immediately behind ridges, the worst case for row gaps. The bracket (objection 4) removes most of that risk.
- **The Horizon view.** It shares the sky views' key (ADR 0068) and owns the viewshed overlay that disagrees with C;
  the proposal decides for it (no roads) without saying so (objection 10).
- **ADR 0077's resolver and ADR 0079's wants.** A new reader and possibly a new holding kind, decided implicitly
  (objections 1 and 5).
- **The 3D path (D).** Its only trigger is "adopted for another reason": nothing in this proposal would ever argue
  for it, however many layers pile onto the 2D path. A trigger such as "a third draped layer needs a test the table
  cannot bracket" would keep D honest.

## Refusals and their lifts

| Mechanism | Who lifts it, from where, while running | Said to the user? |
|---|---|---|
| Session data limit on the online read | The user: Settings › Sources (`directSessionMb`), or a new session | No (objection 6) |
| Mobile data off for the online source | The user: Settings › Sources (`directOnMobileData`) | No (objection 6) |
| Aloft: no online read (names-aloft rule, ADR 0060) | Landing (the fix below 300 m above ground) | No; and the rule is not stated for roads (objection 5) |
| No offline member for the far band | The user: Offline maps, an area or the roads row's Get (after T434) | No (objection 6) |
| Roads row off | The user: the Layers panel row, `POST /panorama?roads=` | The row itself shows it |
| Tunnels left out | Not a refusal; but unhonoured for packs (objection 2) | n/a |

## Pre-mortem

It is 2036 and the draped layers are the Panorama's most reported bug. Roads came first and looked right from the
three test summits, so rivers, trails and outlines were laid on the same polar table; rivers in the valleys just
behind ridges were drawn through the ridges, trails at 2 to 5 km flickered between rows as the step changed, and each
fix added rows, margins or special cases to the shared march until the skyline itself drifted from its goldens. On
the data side, the far band's own z8 read became a holding kind of its own, listed, counted, migrated through two
store reworks and still duplicating tiles the names read held, while packs drew the Alpine tunnels over the glaciers
for years because their schema never carried `brunnel` below z12. The lines that should have caught it: "agrees with
A on 96 to 97 percent, leniently between two rows" (it was both ways, in the one band that mattered) and "The same
table answers 'is this point in sight' for later layers ... at no further cost"; and on data, S1's "one zoom per
band: ... z8 beyond" with no comparison against the tiles already read.

## Recommendation

The proposal is sound in its shape and well measured: draping lines in the existing 2D scene (not D), the band draw
order, the precomputed directions with a per-frame rotation, U2's one sky-view key and L1 are right, and its owner
questions (default, colours, widths, labels, the List row) are the right look questions. I would accept it with
three changes before the ADR: (1) data from the tiles the names read already holds (z12/z11/z10, same purpose and
row), z7 roads rows only as an offline fallback after T434 and wave 55, any remaining separate read flagged to the
owner as a new data flow; (2) the occlusion test as C's rows bracketing and A's ray deciding the ambiguous vertices,
with the row write specified against T437's refinement and re-measured from a real single-sweep write; (3) a
user-visible roads line naming each reason and its lift, and a tunnel rule that holds for packs. Add one owner
question the proposal lacks if (1) is not taken: whether the Panorama may make an online read of its own for roads.
Confidence: high on objections 1, 2 and 6 (read in code and data), moderate-high on 3 and 4 (measured once at one
viewpoint; the bracket's ambiguous share is a prediction to measure).
Residual risks if revised as above: the z10 geometry's vertex count and decode time at 100 km on a phone
(unmeasured); summits with no major road in sight making the layer feel empty (Paradise); and the owner finding the
far threads clutter at the opening's zoom, which the proposal already lists.
