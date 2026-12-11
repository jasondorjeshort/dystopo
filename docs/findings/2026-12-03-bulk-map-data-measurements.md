---
date: 2026-12-03
status: open
area: map data / bulk without a central server (ADR 0079, proposal 0079 part 3)
---

# A state cut from the public planet is about 76 range requests and 378 MB; 40% of its z14 cells change in a week

## Question

The figures proposal 0079's part 3 waits for (task T442): bytes, requests and time to cut the state around `rainier`
at z13 and z14 from the public planet archive by byte ranges, and what that costs the host; the public instance's tile
count for the same shape; the share of z14 cells whose content changes between two consecutive runs; a per-cell
listing's size; Planetiler's time and memory for the state; footprint mask sizes; the seam step at a forested
Copernicus edge with and without a perimeter bias. Then which "What would change this recommendation" lines fired.

## What was tried

**One shape for every figure:** Geofabrik's polygon for its Washington extract (`washington.poly`, 104 vertices,
214,747 km² with its buffer and coastal water), because it is the shape of the extract Planetiler builds from, so the
cut, the instance count and the build cover the same ground. Tiles of the shape: `TileCover.of` with no margin, the rule
of `area-plan` and the phone's areas. The archive: OpenFreeMap's planet runs `20261115_080022_pt` and
`20261122_124456_pt` (OSM data of 2026-11-09 and 2026-11-16, consecutive weeks; 87.6 GB, clustered, z0 to z14).

**Terms.** At most 4 requests in flight, the app's User-Agent (`dystopo-devtool/0.1 (+<project URL>)`), every request
logged. From the coordinator's scope decision of the same day: **directory reads only** from the planet file while the
owner's letter to the host is unanswered (proposal 0079: the file is usable only on a yes). Before that decision a
first script (`tools/planet-cut.py`, the first commit of T442's branch, removed in its second) had read tile data for a decoded comparison
of 40 cells; those figures are kept below, marked, and nothing more was read.

Commands (devtool from this branch, run as `java -cp "devtool/build/install/devtool/lib/*" ...MainKt <args>`, the same
as `./gradlew :devtool:run --args="<args>"`; `<P>` is `https://btrfs.openfreemap.com/areas/planet`):
1. `planet-cut plan --url <P>/20261122_124456_pt/tiles.pmtiles --poly washington.poly --cache <scratchpad>/rcache --log <scratchpad>/requests.jsonl`
2. `planet-cut diff --url-a <P>/20261115_080022_pt/tiles.pmtiles --url-b <P>/20261122_124456_pt/tiles.pmtiles --poly washington.poly` (same cache and log)
3. `planet-cut pilot` (no network; `$DYSTOPO_CACHE/openfreemap`, three runs of 2026-10-18, 10-25 and 11-01)
4. `area-plan --ring "$RING" --ranges 0-14,0-13 --margin 0` (and `--margin 1`), with
   `RING=$(awk 'NF==2 {printf "%s%.6f,%.6f", (n++?";":""), $2, $1}' washington.poly)`
5. Planetiler: `java [-Xmx3g] -cp "tilebuild/build/install/tilebuild/lib/*" io.github.jasondorjeshort.dystopo.tilebuild.MainKt --extract <cache>/osm/north-america-us-washington-latest.osm.pbf --max-zoom 14 --profile outdoors|openmaptiles --out <scratchpad>/build/wa.pmtiles`,
   wall time and the process's peak working set sampled every 0.5 s by PowerShell; this PC: 24 threads, 48 GB RAM,
   the extract (365 MB) and Planetiler's auxiliary data already cached.
6. `seam-bias --area garibaldi --top hrdem --zoom 13`, `seam-bias --area glacier-waterton --top 3dep --zoom 13 --low-below-m 1700 --high-above-m 2100`
   (and `--area garibaldi --top 3dep` to see where 3DEP lies); bias median over 1 km of edge, faded out over 1 km.

## Result

**1. The cut, from the directories (command 1).** z0 to z13: 26,843 tiles, 23,441 distinct contents, 122,691,670 bytes
as stored (gzip). z0 to z14: 105,518 tiles, 90,106 contents, **336,519,082 bytes**. Byte ranges for z0 to z14: 584
exactly; **64 ranges, 377,432,286 bytes** when gaps up to 1 MiB are read through (202 ranges, 342.8 MB at 64 KiB gaps);
in blocks of at most 16 MiB 76 requests, of 64 MiB 65. For z0 to z13: 346 exact, 41 ranges and 148.6 MB at 1 MiB gaps.
Directories: 12 requests, 809,709 bytes (the header with the root in one, then 11 runs of adjacent leaves). So a state
cut is **76 requests and about 378 MB** (12 plus 64), or 88 requests in 16 MiB blocks.

**2. Time: waits on the host's answer** (no tile data may be read). Arithmetic only: with the critic's cold first-byte
times of 0.46 s to 1.5 s, 76 requests 4 at a time spend 9 s to 29 s waiting; 378 MB take 60 s at 50 Mbit/s and 300 s at
10 Mbit/s. **From an emulator: not taken** (coordinator, the same day): the app has no remote range reader and an
emulator rides this PC's network; deferred to the owner's phone with part 3's proposal.

**3. What a cut costs the host:** 76 to 88 reads (Class B on a bucket: about $0.00003 at $0.36 a million) and the bytes
above. This task's own cost to the host (`requests.jsonl`, plus four curl requests): 109 requests (one a HEAD) and
9,096,072 bytes, of which directories 18 requests and 1,110,052 bytes, tile data 87 requests and 7,980,443 bytes
(before the scope decision), the run list and two `osm_date` files 5,577 bytes; never more than 4 in flight. Nothing
was asked of the public tile instance. Geofabrik: 2 requests, 3,624 bytes (the polygon and a redirect).

**4. The public instance for the same shape (command 4):** 106,127 tiles at z0 to z14 (79,258 at z14), 26,869 at z0 to
z13; with the app's one tile of margin 109,169 and 28,419. Served as plain bytes: 338,350,222 stored bytes over every
tile position times 1.34 to 1.40 (the critic's two tiles; the sample in 6 gave about 1.39) is 453 MB to 474 MB. Parts under
the terms (3,000 tiles, 50 MB): **36 parts by tiles** (37 with the margin), 10 by bytes; tiles bind. z0 to z13: 9 parts.

**5. Changed share between consecutive runs (command 2, directories only):** a z14 cell (8 by 8 tiles) counts as changed
when a tile is present in one run only or its stored length differs: **526 of 1,314 cells (40.0%)**; 17,532 of 78,675
tiles (22.3%). A lower bound: a change keeping the stored length is not seen. Cost: 5 requests, 264,633 bytes for the
older run's z14 leaves (the newer run's came from the plan).
**6. Decoded, before the scope decision (tile data; not to be repeated until the host answers):** 20 cells drawn from the
changed set, 20 from the unchanged one (seed 1). Changed set: 20 of 20 differ in decoded bytes, 8 of 20 in features once
ids and order are left out; of their 1,187 tiles, 684 differ, **605 only in feature ids**, 79 in features (most in
`transportation` and `transportation_name`, then `waterway`, `poi`). Unchanged set: 0 of 20 differ (1,220 tiles). So
stored length is a faithful proxy here: decoded-byte share 40.0% (at most 49% with the rule of three on the 0 of 20),
and by features without ids about **16%** (8 of 20 has a 95% Wilson interval of 23% to 60%, so 9% to 24% of cells).
**Pilot (command 3, no network):** where the cache holds a tile under two consecutive runs, z12 changed 7 of 67 and 8 of
62 tiles, z11 0 of 20 and 0 of 17, z14 0 of 6, z9 and below mostly changed; no z14 cell is complete in both runs, so
the pilot gives no cell share. Method limits: feature equality compares geometry bytes and tag values exactly, so a
vertex moved by one unit counts; ids are Planetiler's and renumber when line merging changes.

**7. A per-cell listing** (ADR 0060 S2: 16 bytes a tile, a key and a 64-bit mask a cell): z14 1,314 cells, 78,675
tiles, **1,279,824 bytes**; z13 362 cells, 324,192 bytes. The planet by the same rule: 54,703,522 tile entries times
16 bytes is 875 MB (4.4 GB if all 276,262,595 addressed tiles, ocean runs included, were listed); one 16-byte id per z14
cell instead is 4,194,304 cells and 67 MB. Which counts as "a cell listing" is part 3's choice; both are stated.

**8. Planetiler for the state (command 5):** outdoors profile, default heap (12 GB maximum): **2 min 8 s**, peak working
set 8.8 GB, live heap after GC at most 2.1 GB, 245,334,115 bytes out (126,986 tiles). With `-Xmx3g`: 1 min 57 s, peak
working set 4.4 GB. OpenMapTiles profile: 3 min 57 s, peak working set 8.9 GB, live heap at most 2.8 GB, 318,643,100
bytes (against the planet cut's 336.5 MB of the same schema).

**9. Footprint mask sizes:** from T446's report (T446 builds the footprint command; not measured here).

**10. The seam (command 6).** The edge's outermost cells of the bare-earth source; the hard step is Copernicus minus it
there. No land cover is in the window, so elevation stands for it: below 1,200 m (garibaldi) or 1,700 m
(glacier-waterton) is the forested band, above 1,800 m or 2,100 m the alpine one.

| Edge, z13 (12.3 m to 12.5 m cells) | cells | hard step median, p90 | largest jump after feather | ramp grade median, p90 | with bias: residual median, abs p90 | ramp median, p90 |
|---|---|---|---|---|---|---|
| garibaldi HRDEM, forested | 155 | 16.7 m, 35.2 m | 0.05 m | 5.9%, 14.6% | -1.0 m, 17.5 m | 2.2%, 6.8% |
| garibaldi HRDEM, alpine | 699 | 0.6 m, 10.3 m | | 0.7%, 4.9% | -0.5 m, 8.0 m | 0.7%, 4.4% |
| glacier-waterton 3DEP, forested | 632 | 7.3 m, 13.5 m | 0.09 m | 1.8%, 5.5% | 0.4 m, 7.5 m | 0.8%, 2.7% |
| glacier-waterton 3DEP, alpine | 353 | -1.8 m, 1.4 m | | 0.8%, 5.2% | -1.6 m, 9.4 m | 0.7%, 5.3% |

The ramp grade is the feather's own term, `|Copernicus - top| * |grad s|`; the bias's fade adds a median 0.36% (p90
2.8%) beyond the edge at garibaldi. In `best`, 3DEP covers 53% of the garibaldi box and lies between the two there.
Viewed: both composites' hillshades at z13 (`out/garibaldi-seam-bias-z13.png`, `out/glacier-waterton-seam-bias-z13.png`)
show no step at either edge; the panels differ only faintly on the forested slopes.

**Which lines fired.** None. "Two consecutive planet runs differ in most cells": not fired (40.0% of z14 cells by stored
length, a lower bound confirmed by the sample; about 16% by features without ids); the decoded comparison over the whole
state waits on the host. "The public host answers no": not fired, no answer yet. The union timing and the goldens are
build steps 2 and 4, not measured here. **The seam:** the feather leaves no step (a 5 cm to 9 cm largest jump); it
leaves a canopy ramp of a median 6% grade over 300 m at garibaldi's forested edge (17 m of Copernicus canopy), which the
perimeter bias cuts to 2%. By ADR 0079's wording (a step the feather leaves) the correction is not triggered; whether a
17 m ramp is worth the correction is a judgement on the hillshade, where it was not visible at z13.

## Next

- The host's answer: then the timed cut (a whole state at 4 requests, from a desktop and from the owner's phone on mobile
  data) and the decoded changed share over all 1,314 cells with `planet-cut` reading tile data.
- Footprint mask sizes from T446's report.
- The seam at z14 and z15 in the owner's eye, at garibaldi's forested edge, before deciding on the bias.

Built so far (2026-12-11): T446 and T446b (footprint measurements); still unbuilt: the host's answer and the timed cut are still pending; waits on proposal 0079 part 3.
