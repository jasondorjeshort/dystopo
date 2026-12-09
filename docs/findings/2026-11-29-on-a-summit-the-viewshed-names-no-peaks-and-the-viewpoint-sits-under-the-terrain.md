---
date: 2026-11-29
status: resolved
promoted_to: docs/reference/android-horizon-view.md
area: android / viewshed, Horizon view, online elevation (direct sources)
---

# On a summit with no map pack: the viewshed names no peaks, the viewpoint sits under the terrain, the peak mark sits off the relief

## Question

The owner, on v0.1.46-alpha with no map pack, long-pressed near a high summit and saw (1) "What can I see from
here" list no peaks ("No named peaks: the offline maps here have no peak names.") while the Horizon view at the same
summit named five or six; (2) the Horizon view "At <summit>" draw the land rising to about 30 degrees ("highest 31°
toward SE", a few feet away, "from the offline map"), a lower neighbour 150 m away about 10 degrees up, and the viewshed show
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
a few metres elsewhere: the owner's "a few feet away"); peaks are placed by their OSM `ele` unless the DEM differs by over 150 m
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
mechanism on a sharper summit with coarser cells: 31° at one cell is a rise of about 0.6 of the cell, and a neighbour 150 m away whose
tag is a little lower stands 10° up only if the observer's DEM ground is about 25 m under the summit's tag. Not measured
at the owner's place (not named here); a hypothesis there, reproduced in kind at Rainier.

**3. With no server the phone's relief is z12 data at every zoom; no raster shift.** `DirectSources.DEFAULT_MAX_ZOOM`
= 12 (`online/DirectSources.kt:965`, 26 m cells at Rainier); z13-15 tiles are bilinear from z12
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

**Resolution (2026-12-08).** The four fixes this finding proposed (its Next until this date, in git history) are built: 1 by T396 and T403 (the viewshed reads names where the
Horizon view does, and both read the online map); 2 by T397 (the summit rule, `HorizonPlace.summitRule`, shared
`SummitRule`) and T469 (the Panorama and the List view at a chosen point stand under it, and a picked peak's "View
from here" passes its tag: at Gibraltar Rock the Panorama's ground 3863 m against the Horizon view's 3863.5 m, and
Gibraltar Rock not listed as a peak); 3 by T398 and T404 (direct mode views at z12 sharpening to z14, downloads at
z14); 4 by T398 for the phone's credit (it reads the tiles on disk). The rule is documented in
`docs/reference/android-horizon-view.md` and `android-panorama-view.md`.

## Next

What remains, carried to the board's Later (2026-12-08): Liberty Cap's viewshed sees 13.5 % of the ground within 300 m against the
15 % the summit fix aimed for; the server path's elevation credit still lists the default sources, not the tiles' provenance; from
Columbia Crest the separate "Mount Rainier" node 231 m east is still listed (the own-feature rule matches the same
name or two fine cells only).
