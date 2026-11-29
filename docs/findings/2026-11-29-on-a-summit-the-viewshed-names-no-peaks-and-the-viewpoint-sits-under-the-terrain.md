---
date: 2026-11-29
status: open
area: android / viewshed, Horizon view, online elevation (direct sources)
---

# On a summit with no map pack: the viewshed names no peaks, the viewpoint sits under the terrain, the peak mark sits off the relief

## Question

The owner, on v0.1.46-alpha with no map pack, long-pressed near a high summit and saw (1) "What can I see from
here" list no peaks ("No named peaks: the offline maps here have no peak names.") while the Horizon view at the same
summit named five or six; (2) the Horizon view "At <summit>" draw the land rising to about 30 degrees ("highest 31°
toward SE, 25 ft away; from the offline map"), a lower neighbour 150 m away about 10 degrees up, and the viewshed show
only scattered green; (3) the peak triangle sit tens of metres off the hillshade's high ground at z13.3 and the relief
look smooth and stretched at z16.7, credited "Elevation: Copernicus, USGS". Why, and what is the fix?

## What was tried

- Code read at 79dfde18 (v0.1.46-alpha). A devtool probe (scratch, not committed) at Rainier: for 5 named summits and
  all 75 named peaks within 12 km of Columbia Crest (the outdoors pack's `mountain_peak`, z13), the DEM around each
  node per source and zoom: the Rainier DEM pack (z6-14), the live `best` tiles (`LiveTiles.generateBest`, what the
  phone renders with no server), the phone's direct mode (those tiles to z12, deeper zooms bilinear from z12, as
  `DirectSources.synthesize` does) and `BestSource` fetched straight into a z17 window (0.8 m cells) as truth;
  `Horizon.sweep` at z14 and `Viewshed.compute` (30 km) from the node and from the DEM top within 30 and 60 m.
- Emulator (API 35, debug build of 79dfde18): (A) the Rainier pack; (B) the pack off and a tile area seeded from it
  (`POST /areas/fixture/tiles ... dem=1`); (C) no pack, no area, direct sources (`POST /settings?server=`); (D) direct
  sources and a full-detail area downloaded around Gibraltar Rock (`POST /areas/around`, picker, download: 409 tiles).
  Long press, `POST /viewshed`, `POST /horizon/ui?lat=&lon=` at Liberty Cap, Gibraltar Rock, Point Success, Columbia
  Crest; screenshots viewed. The owner's phone was not available.

## Result

**1. The viewshed reads peak names from the map packs only; the Horizon view also reads downloaded areas.**
`ViewshedSession.compute` (`viewshed/ViewshedSession.kt:186-190`) asks `app.tiles.packs.osmCandidates` (the open
packs and the world overview, z0-5: no peaks). The Horizon view, the Panorama and the named-point lookup ask
`HorizonData.readPeaksAt` / `sourcesOf` (`horizon/HorizonData.kt:205-241`): the packs and, since T378, every area kept
as tiles. With an area and no pack (case B) at Liberty Cap: viewshed `peakTiles` 0, `demPacks` ["area:Summit tiles"],
"62 mi around, no peaks in view (4.1 s)" and the owner's sentence word for word (`ViewshedSheet.kt:76`,
`ViewshedText.kt:23`), the map labelling Liberty Cap beside it; the Horizon view at the same point named 91 candidates
from that area (`peaks.sources` kind `area`). So the owner's phone held a downloaded area there (inference: the named
"At <summit>", the peak list and "from the offline map" all need an area or a pack; `TerrainText.from` counts an area,
`area:<name>`, as an "offline map", `TerrainRead.kt:51-67,193`). With nothing downloaded (case C) neither view names
peaks: the viewshed stops at "No elevation data here: download an offline map around this point first." (its DEM is
offline only, `ViewshedSession.kt:181`) and the Horizon view, reading the online DEM, says "No offline map with peak
names here, so no peaks." No view reads the online vector tiles (OpenFreeMap, which has `mountain_peak`) for names.

**2. The observer stands on the DEM at the OSM node, below a nearby cell, and compares itself with tagged heights.**
`Horizon.sweep` and `Viewshed.compute` take the ground as the bilinear DEM at the point (`dem/Horizon.kt:521-523`,
`dem/Viewshed.kt:361-363`); the first ray sample is one fine cell out (`Horizon.kt:532`, z14: 6.5 m at Rainier,
about 7.4 m = 24 ft farther south: the owner's "25 ft"); peaks are placed by their OSM `ele` unless the DEM differs by over 150 m
(`Viewshed.kt:557-560`). Nothing snaps the observer to the summit or uses its tagged height. Measured at Rainier:

| summit (tag) | truth z17 at node / top within 30 m | pack z14 node | direct-mode node (z12 data) | direct z14 top within 30 m |
|---|---|---|---|---|
| Columbia Crest (4392) | 4390.2 / 4391.4 | 4390.1 | 4386.1 | 4387.0 at 17 m |
| Liberty Cap (4297) | 4301.4 / 4302.2 | 4299.6 (z13: 4297.4) | 4293.2 | 4295.3 at 21 m |
| Point Success (4302) | 4309.4 / 4311.3 | 4309.4 | 4305.3 | 4306.1 at 4 m |
| Gibraltar Rock (3863) | 3862.3 / 3864.1 | 3861.5 | 3847.7 | 3853.0 at 18 m |
| Steamboat Prow (2940) | 2955.4 / 2959.2 | 2955.2 | 2949.5 | 2953.1 at 27 m |

(Metres, EGM2008.) Effects: Horizon at Gibraltar Rock over direct-mode data has 51 of 360
bearings whose highest ground is within two cells of the observer (2 with the pack's z14, 0 from the DEM top 17.5 m
away); in case D the view at Gibraltar Rock read ground 3848 and drew Gibraltar Rock itself 1 m away at 85.2° near the
zenith (`Viewshed.kt:555` skips only d < 1 m), and from Columbia Crest the "Mount Rainier" node 231 m east at 1.05°
(0.08° over the pack). The viewshed's fine level is z13 (`BAND_CELL_M` 15 m), coarser than the Horizon's z14: from the
Liberty Cap node (pack, case A, phone and devtool agree: ground 4297.4, visible 0.233) its highest is 6.6° at 9.8 m and
1 % of the ground within 300 m is seen; from the z13 top 11 m away (+3.2 m) 16 % within 300 m and 0.31 overall
(screenshots: a few green cells at the node against the summit's east slopes green). The owner's numbers fit the same
mechanism on a sharper summit with 30 m cells: 31° at one cell is a 6 m rise in 7.4 m, and a neighbour 150 m away whose
tag is a little lower stands 10° up only if the observer's DEM ground is about 25 m under the summit's tag. Not measured
at the owner's place (not named here); a hypothesis there, reproduced in kind at Rainier.

**3. With no server the phone's relief is z12 data at every zoom; no raster shift.** `DirectSources.DEFAULT_MAX_ZOOM`
= 12 (`online/DirectSources.kt:965`, 26 m cells at Rainier, about 30 m farther south); z13-15 tiles are bilinear from z12
(`DirectSources.kt:349`, `synthesize`), for the map's hillshade and contours and for an area downloaded at "full"
detail (case D's manifest: DEM z8-15, 222 of its 274 DEM tiles at z13-15, none with more detail than z12). Hence the
smooth, faceted relief at z16.7 (screenshot) and summits shaved and moved: node to DEM top within 100 m, 75 peaks:
z15 (real) median 12.4 m, p90 73.8 m; direct-mode z14 median 17.2 m, p90 96.9 m. No systematic shift: mean offset
(-2.0 ± 2.7 m east, +2.0 ± 3.2 m north) at z15 and (-1.5 ± 3.0, -1.3 ± 3.7) direct; the tile path against `BestSource`
fetched into the same z15 window: RMS 0.00 m at shift (0, 0), 0.74 m one column off, 1.2 m one row off. The MVT
decode places points at tile + extent fraction (`Viewshed.kt:514-515`): no half-pixel there either. So the offsets
are OSM placement plus the z12 cap, scattered. Copernicus does not draw in the US: `BestSource` lays 3DEP over it and
skips its reads where 3DEP covers the window (`sources/elevation/LidarSource.kt:400-410`); every Rainier tile's
provenance read `3dep, geoid18, egm2008`. The credit names both because it lists `DEFAULT_ONLINE_IDS`
(`online/OnlineService.kt:885`, `creditsFor` about line 904), not the tiles' provenance. (A lake-by-lake comparison was
not made; the registration test covers the DEM path.)

What established tools do (from their documentation as known, not re-read here): ArcGIS Viewshed takes an observer
offset above the surface (`OFFSETA`) and an optional observer surface height (`SPOT`) that overrides the DEM; GRASS
`r.viewshed` takes `observer_elevation` above the ground (default 1.75 m). Snapping to a local maximum is not claimed
for any tool.

## Next

Each a task of its own; the first two can go in one wave (different files), the third needs the owner's word on cost.

1. **The viewshed reads names where the Horizon view does, and both read the online map.** Owns:
   `androidApp/.../viewshed/ViewshedSession.kt`, `ViewshedSheet.kt`, `ViewshedText.kt`, `ViewshedRoutes.kt` (KDoc),
   `androidApp/.../horizon/HorizonData.kt` (`sourcesOf`: a `PeakSource` for the online vector tiles, cache first, the
   network under the fetcher's rules, last in the lookup order), `docs/reference/android-debug-routes.md`,
   `android-app.md`. The viewshed calls `HorizonData.readPeaksAt(lat, lon, rangeM, peakZoom)` and reports `peakMaps`;
   the "no names" sentence names what was read. Done when: on the emulator with the pack off and a tile area (case B)
   `POST /viewshed` at Liberty Cap lists peaks (`peakTiles` > 0, Columbia Crest in view); with direct sources, no pack
   and no area, the Horizon view at Liberty Cap names peaks from the online tiles and is "At Liberty Cap". Question
   for the owner first: should the viewshed also read the online DEM (T340's open question), or keep "download first"
   with no pack and no area? (a) read online, capped like the Horizon view (recommended); (b) keep offline only. Answered (the owner,
   2026-11-29): "Read online".
2. **The viewpoint stands on the summit.** Owns: `shared/.../dem/Horizon.kt`, `shared/.../dem/Viewshed.kt`, a test
   in `shared/src/commonTest/.../dem/`, `androidApp/.../gnss/Gnss.kt` (`sweep`), `androidApp/.../horizon/HorizonData.kt`
   (`pointFor` carries the feature's tag), `androidApp/.../viewshed/ViewshedSession.kt` (the long press on a named
   feature as the Horizon view does), `devtool/.../ViewshedCommand.kt` and `ShadeCommand.kt` (`--point`) for the
   check, `docs/reference/devtool-commands.md`. Rule to build: the ground is the highest of the bilinear value, the DEM's
   highest cell within one fine cell (at least 20 m) and, on a named summit, its tag when within 50 m of the DEM; the
   observer's own feature (same name, or within two fine cells) is not a peak in view. Done when: over direct-mode
   data at Gibraltar Rock the bearings whose highest lies within two cells go from 51 to 0 and Gibraltar Rock is not
   listed at 85°; the Liberty Cap viewshed (pack) sees at least 15 % of the ground within 300 m (1 % now); the unit test
   holds a synthetic cone with the point one cell off its top.
3. **Direct-mode elevation deeper than z12.** Owns: `androidApp/.../online/DirectSources.kt`,
   `androidApp/.../areas/AreaDownload.kt` (the plan's DEM rows), `docs/reference/android-online.md`, `docs/PLANNING.md`
   (design). At least: an area download in direct mode renders its z13-14 DEM rows from the sources rather than storing
   z12 upsampled (or stops at z12 and says so); the view's own cap is the owner's choice of cost: (a) z13 for views,
   z14 for downloads (recommended); (b) z14 for both; (c) keep z12. Answered (the owner, 2026-11-29): "z14 for both". Done when: a full-detail area downloaded in direct
   mode at Rainier gives the Horizon view ground at Gibraltar Rock within 1 m of 3861.5 (3847.7 now), with the bytes
   and the render time per view and per area in the report.
4. Small, any wave: the elevation credit names the tiles' provenance (3DEP at Rainier, no Copernicus) instead of the
   default list; "from the offline map" says "downloaded area" for an `area:` source (`TerrainText.from`,
   `HorizonData.namesFrom`).
