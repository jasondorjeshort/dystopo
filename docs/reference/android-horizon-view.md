---
verified: 2026-12-18
source: observed on an API 35 emulator at Paradise in the Rainier pack (T307, T308, T312 with T311's replay, T317 at the summit; T468; T499 aloft west of the summit; T510 the current view on the map; T514 the stable names); moved from android-app.md in T308
---
[length: reference; one section per layer or mode of the Horizon view, each read on its own from the headings]

# The Horizon view

The map view's counterpart (the owner, 2026-11-19): the sky around the phone on one square plot, with layers turned on
and off by toggle buttons. Code: `app/horizon/` (the screen, the peaks and the sun, the routes), `app/gnss/` (the
satellites layer, and the plot itself in `SkyPlot.kt`), `shared/.../horizon/` (the layers, the sun's path, the rim's
peaks). T408: while Flying it looks down (below, Looking down). Debug routes: `android-debug-routes.md` (Horizon view, GPS view). The "Map | Horizon" switch is T309's, in one
place in every view since T315 (below).

## The switch (T309, T315)

The owner, 2026-11-20: "Yeah, I want this as a real button." A two-segment "Map | Horizon" control (`app/controls/ViewSwitch.kt`;
the survey in `docs/ideas/2026-11-19-the-horizon-view-beside-the-map-view.md` put it at the bottom). T315, the owner: the
toggle "in the same place in every view". One anchor, defined in `ViewSwitch.kt`: the window's bottom-left corner, 8 dp in
from the left inset and 8 dp up from the bottom inset (the system bars and the display cutout), each segment at least 48 dp
tall, its text at map chrome's capped font scale (`MapChrome`), the segments in the order `ViewSwitch.SEGMENTS`. T326:
three segments, "Map | Horizon | Panorama" (`SkyView`; the Panorama view is `android-panorama-view.md`); the anchor grew
to the right, 249 dp at font scale 1.0 and 294 dp at 2.0 (capped at 1.3). The same rectangle on the map (Map selected),
on the Horizon view and on the Panorama view, whatever cards are up, in both orientations and at every font scale.

- **On the map** the switch is not on the layout rule's ladder and never hides: the rule reserves its rectangle in its
  frame (`OverlayLayout.switchRect`, `horizonSwitch` in `GET /layout`), the credit line stands beside it at its right, and
  the scale bar, the readout strip and the position buttons stand above it. T326 (wave 45's choice (h), revised after
  its verifier): where the room beside the three segments is under 240 dp (`OverlayLayout.CREDIT_BESIDE_MIN`,
  `creditRoomBeside`, `creditAbove`: pure, no text measured), the credit line stands above the switch across the window
  and the lower controls above it; with 240 dp or more it stays beside the switch. Either way it keeps its line cap (two
  lines, three with the Flights layer's notice, ellipsised; a tap opens the full credits; T344: when the cap cuts the line
  while the Flights layer draws, the feed's notice goes first, `CreditLine.noticeFirst`, so the ellipsis never falls on it).
  T344: with the fourth segment the switch is 298 dp wide at font 1.0 (12 dp of padding a side per segment, 16 before). On a 411 dp phone it stands
  above at every font scale; at 914 dp on its side it is beside. The cards and panels drawn by their own code
  (the route card, the trip card, the update offer, the flights card, the track panels, the first-run card) stand on
  `AttributionInsets.bottom`, the higher of the credit line and the switch (`ViewSwitch.floorDp`). T309's ladder rung and
  T310's `firstRunCard` hiding are gone; so is the switch's height in the route card's cap (`BottomPanels.mapRowDp`), which
  hid it at font scale 2.0 when the route was planned before the font was raised.
- **On the Horizon view** the same anchored control is drawn over the content. In portrait the scroll area's viewport
  ends the switch's height and 8 dp above the bottom (T344, T325's follow-up: before, it ran under the switch and the
  Sky plot row passed under it mid-scroll), so no row passes under it; in landscape
  the square plot ends 8 dp above it (its side is the height less that room) and the right pane is clear of it. A flight's
  card in portrait stands above it. `GET /horizon` `drawn`: `switchPx` (in the Compose root, as `GET /layout`'s), and
  `paneOverSwitch`, `switchRoomDp`.

"Horizon" opens the view, "Map" closes it, as Back does once it has let go of a pick (T510: a chosen place is kept by both, below, The current view on the map) (T325: the view has no Close button; the owner, 2026-11-21: "it should just go away"). T321 (the owner, 2026-11-21: "If we select a different
location on the map and switch to horizon view we want the horizon from THAT location, not ours"): "Horizon" opens the view
at the map's selected place when there is one (`ViewSwitch.openAtSelection`, by `HorizonPlace.switchFrom`, one rule a
Panorama segment calls too): an open long-press card first (as its "Sky from here": on a named feature within a fingertip,
at the feature and named; the card closes), else a search result's marker while it is on the map (named; the marker
stays), else the fix. T510: a kept place comes after the card and before the fix, and a search marker wins over it only
when the result was chosen after the place was kept (`SwitchFrom.KEPT`, `from` `kept`). A peak picked inside the view is not the map's selection. T326: "Panorama" from the map does the
same; between Horizon and Panorama the view changes and keeps its place and a picked peak (`HorizonPlace.switchAction`).
T344: the fourth segment, "List" (the List view, `android-panorama-view.md` › The List view), does the same; T622: it is the one way into the List, from the Panorama too.
Each segment is a tab (`selectable`, `Role.Tab`), tags `horizonSwitch.map`, `horizonSwitch.horizon`,
`horizonSwitch.panorama` and `horizonSwitch.list`; the group's label "Map, horizon, panorama or list view". Debug:
`POST /horizon/switch?to=map|horizon|panorama|list` answers both rectangles (`map`, `view`), `showing` and `viewPx`. No compass shortcut: MapLibre's compass shows only while the map is turned, and its
tap resets north. Every map frame of a sweep made before T315 differs by it (the switch, the credit line and every lower
control moved).

## The screen (T308)

The switch or Settings › Navigation and tracking › "Horizon view ›" (the page's last two rows: the link, then "Sky plot";
the row's id is still `gnssStatus`, "GPS status" before T308) opens it over the map, day or night as the map style is (the style's
paper, ink and terrain tokens, through `NightColors` at night; light status-bar icons at night). The plot is a square
`min(width, height)` of the window inside the system bars, fixed at the top in portrait (411 dp on a Pixel 6 AVD) and
at the left in landscape (363 dp); the rest is a heading that stays ("Horizon view" and its help; T325: no Close; a picked peak's
line under it) over an area that scrolls: "Show:" with the toggles (Satellites, Peaks, Sun, and T312's Flights while Flight tracking is on; a tick and a filled
button when on), "Sky plot:" (Follow the phone, North up), the terrain line and the band's legend, then the Peaks, Sun
and Satellites sections in that order (the satellites' list is the long one, so it comes last). Back lets go of the
menu, the confirmation, a picked flight, a picked peak and a chosen point, then closes. T325: the pane is built of parts a second
sky view hosts around its own plot (`app/horizon/SkyViewParts.kt`, `SkyViewSections.kt`, and the effects in one call,
`SkyViewEffects.kt`); `HorizonUi` stays the one open state. The plot keeps T307's rim (the horizon), rings at 30 and 60
degrees, N E S W with north marked, and the land's skyline as a band; it turns with the compass in "Follow the phone"
(`Heading.setGnssWanted`, held while the view is open and started). The compass's heading (`HeadingSensor.headingDeg`,
`app/nav/NavDevice.kt`) is where the screen's top as drawn and the back of the phone point, their level parts summed; the
top is the phone's +y at display rotation 0, +x at 90, -y at 180 and -x at 270: Android's documented remap
(`SensorManager.remapCoordinateSystem`, `(AXIS_Y, AXIS_MINUS_X)` at `ROTATION_90`) and `PhoneAttitude.axes`' up, the
Panorama's. T493: before, 90 and 270 were swapped, so the heading read 180 degrees off with the phone flat in landscape;
`HeadingRemapTest` pins both tables to the documented remap. On the emulator: `adb emu sensor set acceleration 0:0:9.81`
and `magnetic-field -10:17.32:-45` (flat, the phone's top toward magnetic 30), then `settings put system
accelerometer_rotation 0` and `user_rotation 1` or `3`: `GET /camera` `orientation.heading.compass.magneticDeg` reads 120
at 90 and 300 at 270 (`GET /horizon` `drawn.rotationDeg` the true heading, the declination added).

Each toggle is a synced switch (`horizonSatellites`, `horizonPeaks`, `horizonSun`, T419's `horizonTowns`, `app.` in the sync log; on by
default; no settings row: the buttons set them through `SettingsRoutes.apply`). With Satellites off the GNSS is not
held (`GET /horizon` `gnss.held` false, `engine` off). Either way the view stands on the one position (T429, ADR 0077:
`Gnss.position` reads `app/Position.kt`, every listener's newest fix, a GPS fix winning over a network fix only while
younger than 10 s; before T429, with Satellites on, the GNSS listener's own GPS fix, never aged, so after a flight the
view kept a fix an hour old while the map showed the network's): the skyline, the peaks and the sun move after
`POST /location`. On a coarse fix (accuracy past 100 m, or a network fix with none) the place line reads "Approximate
position, ±3 km" (the accuracy in the user's units) in place of "Your location", and on a fix a minute old or more its
age ("Last fix 1 h ago"; both: "Approximate position, ±3 km, 1 h ago"); the Panorama then shows the line too (at the
fix it otherwise shows none), and the List. With every layer off the plot shows the skyline alone.

**The terrain's horizon** is T307's: `Horizon.sweep` at the position (1 degree bearings, eye height 1.7 m, out to the view
range: T430, ADR 0077; T437: each crest the ray's 2 percent steps stepped over is searched cell by cell, `RayMarch.refine`,
so a summit 80 km out is not drawn 0.15 degrees low), on a thread of its own, kept with the terrain it read until the position moves 100 m. T415: while the view follows a moving
fix it never clears: the last skyline, its names, the sun and the satellites stay drawn until the next sweep and its peak
names are ready, then swap in one frame (only the first sweep after opening shows "Working out..."; T534: opened again after
a move too, never the last place's land). The sweeps are
paced (`shared/.../horizon/SweepPacing.kt`): one at a time, the latest position winning; the next no sooner than 1.5
times the last sweep's time after the last start, at least 1 s (5 s while Flying), at most 15 s; and the move that sweeps again grows
with the nearest ridge (the bearing a ridge at r turns over a move d is about d/r: 1 degree, 100 m to 1 km; aloft 30% of
the height, T408). The Panorama and the List follow the same way (`PanoramaData.requestFix`). `GET /horizon` and
`GET /panorama` report it as `pacing`. While the view stays open the last skyline stands in within 5 km of the fix (50 km in the air or while Flying) while it was used in the last 2 minutes. At Paradise it took 0.6 s on a settled
emulator and 123 s on one just booted (T307 saw 129 s once). T340: the terrain comes from **the merged read** the
Panorama and the viewshed share (`app/terrain/TerrainRead.kt` over the pure rule `shared/.../dem/MergedTerrain.kt`), cell
by cell: what the phone holds whose box holds the cell, the deepest first (then the newer data; the map chosen last plays no
part), T569: but in each elevation tile first the copy the map draws it from (`HeldFirst` over the door,
`android-online.md` › One pick for the map and elevation): a downloaded area's tile whole, with no fade at its box, in every cell it holds (whole cells, kilometres past its outline); a map's, or all
the maps meeting at a finer map's edge, blended as the map's tiles are; a browsed one deeper than the map; where the map's box cuts the tile, the map's whole tile, unfaded, where the file holds its edge tiles whole (`PackPrecedence.wholeElevation`, T602), browsed there or not, as the map draws it (T572d); else the map's cells inside the box and a browsed tile's past it (the phone's own online tiles below z12 have half the detail, `DirectSources.renderDem`), where the map draws the browsed tile alone; where nothing holds the
tile itself, whoever has the nearest wider one (a map past its box too, by its whole tile that reaches there), before it the online source's deeper tiles where no map lies, over a map only by depth, or those viewed earlier alone (never a coarser one); then the online elevation source (the map's online DEM
through the same fetcher, so the same Mobile data and session limit rules; ahead of a map only at zooms the map does not store, T572d); then what a map's whole tiles hold past its
box. Each source is asked only for the rectangle still missing, so a ring inside a fine map never reaches the network. The
zoom is the deepest map's whose box holds the point (capped at z14), else the online source's; T572d: no coarser than the depth of what
the phone holds at the point (`Holdings.pointDepth`, the one rule, which the readout reads at): so z13 inside a z11 map where a z13 tile was viewed (not one viewed at z15 alone: the views go to z14, the readout to z15). The terrain line names what
answered: "Terrain: highest 31° toward NE, 3.2 km away; from the 2 offline maps and the online source." ("offline map",
"2 offline maps", "online source", or a map and the online source; T396: a downloaded area's cells read "downloaded
area", "offline map and the downloaded area", "downloaded area and the online source" (`TerrainText.from`)). A horizon kept from before a map opened or closed is swept again, T569: one from before a downloaded area was finished, changed or removed, or had a tile stored again in place, too (wherever it lies; not while a download runs; a new name changes nothing), and so is one lacking cells
(or none at all) once the network comes back (`TerrainRead.Epoch`). `GET /horizon` `horizon.terrain`: `text`, `maps`,
`online`, `complete`, `cells` (by source), `missing`, `tiles`, `bytes`, `asked` (T569: what the pick cost the read: `tiles` asked about and their `ms`, and `picks` worked out for blocks not yet known with `picksMs`, whoever asked meanwhile). From a summit the highest angle is negative: at
Mount Rainier's summit it reads -1° from the maps and from the online source alike, which is the ground falling away
around the top, not a fault (T340's check).

**Peaks** (`HorizonData.peaksFor`): the named peaks of the `mountain_peak` layer within the profile's range, from the
open maps and, T378, the downloaded areas (no index). `Viewshed.readPeaks` reads them over
T352's tile read `HorizonData.PeakTiles`: per tile the sources that hold it in the order of the door the map draws from
(T569: `HorizonData.inDoorOrder` over `HeldTiles.at`: the pick of its block, the other copies that hold it whole, then the kept
online reads, a clipped one, the overview last), so a peak has the name and height the map shows there, and an area names its
peaks from the copies its tiles lie under, whatever server is set now (before, one from another server named none) and however far
its download is; a source whose tile holds no named peak is
stepped past to the next, so a fine map without them never hides a coarser map's; a peak in two sources' tiles is read
once, from the first that holds it. Each zoom has a pick of its own, so a coarser zoom's peak counts only where no finer
tile's peaks were read, by the peak's own coordinates (T569, `HorizonData.Ground`: a clipped map answers inside its box only,
a zoom only as far as it is read), or two copies' spellings would name one summit twice; read under the tile service's lease, so a map activated meanwhile closes nothing under
it. The zooms read are z12 down to z9 (the layer is thinned below z13), so an area at Less (z8 to z13) gives the same
peaks as one at Medium or Full; only its rank against a map changes (its depth is 13). The read runs only when a sky view
asks for it (ADR 0071: no tile is read at a start, after a download or in the background), on the view's worker thread
(`dystopo-horizon-peaks`; the Panorama's `dystopo-panorama`; a long press's on a thread of its own), never the main
thread. The Panorama and a long press's named feature read through the same rule. The Peaks line ends with the maps that
gave the names ("Names from the offline map rainier-wide.", "... maps A and B.", "Names from 3 offline maps."; an area by
its name as its Offline maps row shows it and, T396, by its kind: "Names from the downloaded area Paradise tiles.", "Names
from the offline map rainier and the downloaded area Paradise tiles."; `peaks.maps` in `GET /horizon`,
T378: `peaks.sources` each map's `name` and `kind` (`map`, `area`, `overview`) and `peaks.areaTilesRead`, the tiles areas
answered) and tested on the same terrain and profile
(`Viewshed.peaks(terrain, horizon, peaks)`, the overload on a `HorizonProfile`: no viewshed sweep), once per horizon on
a thread of its own. T309 (the owner, 2026-11-20: "if there's a MUCH closer peak just barely out of sight we definitely
want to show it"): the **candidates** are the peaks in sight or just out of sight, hidden by no more than 60 m of height
(`PeakRim.HIDDEN_M`; a height, not an angle). The list has them all, closest first (the name, bold when the plot names
it; height, distance, compass point and bearing; "just out of sight" on a hidden one). The plot's names come from a
ranking and a placement meant for later layers too (`shared/.../horizon/HorizonLabels.kt`, every weight a first guess to
tune against real rims): the score `4.0 Dn + 2.5 Hn + 1.5 An + 1.0 Pn + 0.5 En` (distance `1 / (1 + d / 2 km)`, the
clearance over 1.5° (0.5 just out of sight), the apparent angle over 6°, the prominence on a log scale to 1000 m (the elevation over the median of
the candidates within 5 km), the elevation in the candidates' range), +10 for the highest skyline peak (always named),
×0.9 out of sight (the closest candidate also always named, T309's fix round for Alta Vista), × the kind's weight; then, highest first, each name at the nearest of the places around its triangle (four steps
inward along the radius, and beside it either side along the rim) where its box touches no name, leader line, ring
label, hour label or the sun's arc, and only where no name already placed
stands within the density gap in bearing (`4° × sqrt(nLocal / 5)`, at least 2°, nLocal the candidates within ±15°). A name set more than 10 dp from its triangle gets a thin leader line to it (the ink at reduced alpha, 1 dp; T468: from the
triangle's tip), which crosses no other name. **T514 replaces that ranking and placing for the peaks** (the towns' and
the flights' keep it, placed around the peaks' names): the names are the Panorama's stable rule
(`android-panorama-view.md` › The names; `SkyNames`, the same candidates and score) laid out once per place on the
plot's one scale, on the peaks' worker (`dystopo-horizon-peaks`, `HorizonData.rimNamesFor`): a name keeps 12 dp from
earlier marks in px (not by bearing, so looking down a peak below and a rim peak on one bearing are both named) and off
the ring labels; the sun's arc and its hour labels are no longer kept off (the names draw over them). In the Phone
orientation the plot turns under upright names: a layout is tested at every turn within 30 degrees of the turn it was
made at (`SkyNames.TURN_ARC_DEG`) and made again past that, the last layout's names and places kept (a name the ring
labels kept out at one turn may come back at the next); the last eight layouts are kept, so turning back to a turn or to
North up shows the names laid out there, and a new layout starts from the state of the same orientation's. The state is carried
from one horizon to the next while the view stands at the phone's position, dropped at a chosen point. `GET /horizon`
`names` (`level`, `layouts`, `layoutMs`, `turning`, `turnDeg`, `here`, `layoutNames`, `noRoom`, `considered`, `shown`).
T515: the level is the synced `skyPeakNames` (Fewer, Normal, More; Normal by default), shared with the Panorama: the pane's
line "Peak names: Fewer | Normal | More" under the layer toggles (beside them, not inside: the List has none), the shape of
LookToggle, tags `peakNames.<level>`, muted while Peaks is off and saying why on a tap (`peakNamesReason`, T499's rule); a
change drops the kept layouts of the other level and lays the names out once (`names.layouts` up by one). A triangle is solid in sight and hollow just out of sight, its base on its mark (T437: 10 dp wide,
8.5 dp tall). T437 (finding 2026-12-02-peak-marks-float-above-the-drawn-skyline; the owner: "peak display should be lined
up with the topo, ignoring their listed elevation"): the mark of a peak in sight is on the drawn skyline
(`Viewshed.snapMarks`), at its highest local top within max(0.3°, the bearing 300 m subtends) of the peak, else on the line
at the peak's own bearing; only where the skyline's ground there lies at the peak's distance (within 600 m or 5 %, the
ground's distance taken on the great circle, `Viewshed.groundDistanceM`), at most 150 m above the peak's height (any way
below it) and no lower than the line at its bearing. T468 (the finding's Addendum; the owner, 2026-12-05): two peaks on one
top, the one whose distance best matches the ground's there keeps it (then the higher listed), so a near summit keeps the
ridge's mark from a higher one 400 m behind it; every other peak in sight with no top of its own (a tie's loser, or one
with nothing to snap to) is hidden when its DEM top stands behind the ground in front of it, else drawn at its own bearing
on the line where the line's ground there is its own, else at its own angle; no mark stands above the drawn line. The
sight test: where the tag alone makes a peak visible, the DEM's top within 300 m of the node (the ground in front left
out) decides. A peak in front of a higher far ridge, or hidden, keeps its own apparent angle (below the line). The name,
the list and the line keep the listed height (`PeakView.json` adds `markBearingDeg`, `markAngleDeg` and `snapped`).
names are drawn over the satellites on a plate of the sky's colour (T308's stroke halo showed as a ghost "M" where
"Mount Rainier" crossed the skyline band's edge). A tap on a name or a row picks the peak: its line ("Little Tahoma, 11138 ft, 4.5 mi, NNE 14°")
under the heading and its name in the link colour; a second tap, the line's × or Back lets it go. At Paradise (T308): 149
peaks read from 47 tiles in 0.6 s, 20 on the skyline, 6 named under T308's rule (Little Tahoma, Unicorn Peak, Plummer
Peak, Chutla Peak, Osborne Mountain, Mount Rainier); T309's figures are in its merge commit.

**Peak names from the online map** (T403; `horizon/OnlinePeaks.kt`; the owner, 2026-11-29: "Get them from openfreemap or
osm, but cache for offline download", ADR 0060's line "Peak names for a view"). The Horizon view and the viewshed
(`HorizonData.readPeaksAt` with the resolver's `NAMES` purpose; T430: the Panorama too, its kept row "Seen from the
Panorama, 100 km around ...") hand the tiles no open map and no area answered
(`PeakRead.unanswered`, `Viewshed.readPeaks`' bands: about 110 tiles at 30 km, 240 at 100 km) to `OnlinePeaks.read`, an
offline download the press starts: the tiles the online cache holds are taken first with no request
(`OnlineFetcher.cachedOnly`); before any request it is refused with a sentence when no online source is in use, mobile
data is off for it, the session's online data limit is reached (the read counts in that limit: unlike an area download it
does not run exempt), the phone is offline, the public map source's 3,000 tiles a download would be passed, or the space
for downloads is full; the rest go through the online fetcher inside `DirectSources.download` (the source's download
permits, at most 4 requests at once, the app's User-Agent) on 4 threads, stopped at its 50 MB. Everything obtained is
kept as an area kept as tiles (state `done`, pinned): the disc of the range from the coarsest band to z12 with the
elevation capped at z0 (`OnlinePeaks.areaFor`, so it claims no elevation tile), its manifest the vector tiles it holds
under a cache route of their own (`<source>/peaks/z/x/y.pbf`, `OnlinePeaks.ROUTE`: a map tile already cached is copied, one
fetched for the names leaves the map's keys, so the map's lookup and its "viewed earlier" never count them; its pins hold
that route alone, `Areas.isPinned`, never the map's tiles in its disc),
named by the view that kept it, "Seen from the Horizon view, 30 km around Liberty Cap" or "What can I see from here, 30 km around
Liberty Cap" (T421, ADR 0075; "Peak names, ..." before, shown as "Seen from the sky views, ..."; the point's name, the
feature in the kept z12 tile, or its coordinates). It is listed in Offline maps under "Downloaded by the app" (T421: its line
names what it holds, Show on map and Remove) and removed as any area is (`Areas.peakNames`: a row of its own kind, which is no map: the
holdings, the lookup and tile serving, the chip's "on this phone", search and the no-map message leave it out), and the next press there reads it through `keptPeaks` (kind
`online`) with no request, also offline; a second read at the same place and range adds to the same record (T569: with another server set since, the tiles read before move under it, but for those another kept read still reads there). The line then
ends "Names from the online map, kept on this phone." (after the others: "... the offline map wide and the online map,
kept on this phone."); refused, it reads "No peak names: " and the reason ("the online data limit for this session (300
MB) is reached. Raise it in Settings › Sources, or download an area here.", "the phone is offline. Connect once and the
names are kept on this phone for offline use, or download an area here.", "mobile data is turned off for the online map
in Settings › Sources.", "the online map did not answer. Try again in a minute."; the viewshed's "No named peaks: " and
the same); with no source and no refusal "No peak names here: no offline map, downloaded area or online map has any."
`GET /horizon` `peaks.online` and `POST /viewshed` `result.peakOnline` (`OnlinePeaks.Result.json`): `wanted`,
`fromCache`, `fetched`, `missing`, `failed`, `bytes`, `maxInFlight`, `parallel`, `ms`, `refusal`
(`noSource|mobileDataOff|limit|offline|cap|budget|noAnswer`), `reason`, `area`, `name`, `keptTiles`, `userAgent`,
`direct`, `stoppedAtCap`, `lastError`; null when no read ran. One read at a time; only a press starts one. The sweep's
`features-sky` step `peaks-online` (frames `viewshed-online-names`, `horizon-online-names`, `viewshed-online-limit`).

**Offline, the map viewed earlier** (T425; the owner, flying offline on 2026-12-02 across a country outside his downloaded
areas: peaks named on the map, none in the views). With no network (`OnlineUi.hasNetwork`, the one rule) every sky view's
read (`HorizonData.readPeaksAt` and `readTownsAt`: the Horizon view standing and aloft, the Panorama, the List, the
viewshed) asks the online map's vector tiles the phone holds (the tile cache, "viewed earlier": `OnlineFetcher.cachedOnly`
on the `osm` route, never the network) after every offline source (`HorizonData.withCache`, kind `cache`), and then, as
the map in flight is looked at from z6 to z10 and the cache then holds no z12 tile near the point, the cached tiles at
each zoom from z11 down to z6 over the whole range for the names the bands missed (`HorizonData.coarserFromCache`; the
same name within 1.5 km is one peak; T569: and none where a finer tile, an empty one too, answered for the ground the peak
stands on, whatever its name there; a map without the peak layer, `PackPrecedence.hasPeaks`, never answers). Those tiles are thinned, so the names are the larger peaks, those the map showed.
The line ends "Names from the map viewed earlier." (after the others: "... the offline map wide and the map viewed
earlier."); `GET /horizon` `peaks.sources` kind `cache` and `peaks.cacheZooms`, the coarser zooms the last offline read
found cached tiles at. T430 (ADR 0077 decision 3): the cache is a member online too: after the T403 read where it runs (that
read takes the cached tiles first and keeps them), otherwise (from the air, a refused read, or every tile answered) after the
offline sources with its coarser tiles, so on in-flight Wi-Fi the views name what the map drew. The elevation was already read from the cache
offline (T340's online member answers from the fetcher's cache first, its tiles at whatever zoom it holds, overzoomed
down to the source's first zoom: z8 for the public sources, z6 for a server); T425 names it: with no network the terrain
line reads "from the map viewed earlier" and ", coarse" where the finest cached zoom that answered has cells wider than
50 m (`TerrainText.viewed`; `horizon.terrain` adds `onlineZooms`, the cached tiles by zoom, `viewedEarlier` and
`viewedCellM`). Aloft the cache holds what the map showed along the way, so the far windows are often partly empty
(`horizon.terrain.missing`). The sweep's `features-sky` step `peaks-viewed` (the map viewed around the Jungfrau at z6 to
z10, then airplane mode; frames `horizon-viewed-earlier`, `panorama-viewed-earlier`).

**One range, one names rule; the cross-check** (T430, ADR 0077 decisions 3 to 5; finding
`2026-12-02-the-views-read-different-positions-and-names`). The owner on a plain beside an airport: no mountains in the Horizon
view while the Panorama named peaks 63 miles away. On the ground both sky views now read to the view range (`viewRange`,
Settings > Map > View range: 10, 30 or 100 km; `HorizonData.viewRangeM`, `Gnss.groundRangeM`), the names within it at one zoom
(`HorizonData.namesZoom`, `Viewshed.peakZoom`), by one rule: the source resolver (`shared/.../packs/Holdings.kt`
`Holdings.resolve`) gives each reader its ordered members and network policy per purpose: `terrain` (maps, areas' held cells,
the cache, the online source; ADR 0066), `names` (maps and areas in the lookup's order, the world overview, the cache, an online
read kept as an area), `namesAloft` (the same without the online read: ADR 0060's limits; the Horizon view looking down and the
Panorama at a fix that stands aloft by the same test, Flying or looking down and 300 m above the ground), `search` and `routing`
(their records below). Before T430 the Horizon view stopped at 30 km (`Horizon.DEFAULT_RANGE_M`), the Panorama read no online
names, the cache was asked only offline and the two views read the names at different zooms. Beyond 30 km the sweep reads
`Horizon.windowsTo`'s layers (the look-down's: at 47 degrees north from z14, z10 to 60 km and z9 to 100 km, about 2.3 million
cells); to 30 km the windows are as before. A kept horizon of another range is dropped when the setting changes. The help
lines give the view range in the user's units ("the land's skyline within 100 km", "Named peaks within 100 km").
Kept divergences, each with its record: the look-down's ranges are the Horizon view's (T408: 200 km of terrain, names to
120 km at their own zoom; T532: the Panorama's and the List's aloft too); the Panorama and the viewshed read the point's elevation on
the viewshed's plan (15, 60 and 240 m cells: T182, T326), the Horizon view at the deepest map's zoom there (T340, capped at
z14); search reads maps and areas only (T39, T377: whether it reads the cache or online is the owner's Question, ADR 0077);
routing reads packs and tile areas (ADR 0066 out of scope, ADR 0073). The two views' compass is not unified: the Horizon view
reads the compass held flat (`Heading`), the Panorama the attitude sensor's lens (`PanoramaFollow`; the finding's item 10,
open). `GET /agree?lat=&lon=[&altM=]` (debug, `app/AgreeRoutes.kt`, `android-debug-routes.md`) asks each view's own reader at
one point and lists every disagreement with its record or "no reason"; the sweep's `features-sky` step `sky-agree` runs it at
`rainier` (Camp Muir) and `mont-blanc` (the Aiguille du Midi) online, in airplane mode with the cache warm and while Flying 10 km
up, with the frames `sky-agree-<place>-horizon` and `sky-agree-<place>-panorama` (the Horizon view naming peaks beyond 30 km,
the Panorama aimed at one of them); each `/agree` it reports and its Flying failure carry the readout's zooms
(`readoutZoom`, `readoutHeldZoom`), its `readout.source`, the Horizon view's elevation zoom and the terrain read (`terrain`), T454b.

**Sun** (`HorizonData.sunFor`, `shared/.../horizon/SunPath.kt`): the day's path at the point (the date whose solar noon
it is, `Sun.dayAt`, or a `date=` from the debug route), sampled every 5 minutes down to 1 degree below the horizon and
drawn at the sun's centre, solid in view and dashed behind the terrain, with a dot and the hour (the phone's zone) on
each whole hour; the sun now as T307 drew it. The section: where the sun is now, "Clears the terrain at …, goes behind
it at …" with any gaps behind a peak, the hours of sun, and the flat horizon's sunrise and sunset. The terrain times are
`Sun.onTerrain` on the plot's own profile (the upper limb's), the call the turn-around clock reaches through
`ShadeTiles.pointAnswer` (`ShadeService.terrainAt`): `GET /horizon?compare=1` at Paradise for 2026-11-19 gave the same
sunrise and sunset to the millisecond (`sunsetDifferenceMs` 0). Over the flat horizon while there is no profile.

The sweep opens the view in `android-ui.py features` (step `horizon`, by the map's switch since T309, the view's Map
segment closing it; frames `horizon`, `horizon-scrolled` and, T315, `horizon-end` at the end of the scroll; `gps` and
`gps-plot` before T308; T315: it fails unless the switch's rectangle on the view is the map's, `switchMapPx` and
`switchViewPx`, and nothing of the view lies under it at the end of the scroll, `underSwitch`; T353: a node the bare map
had, same text within the same bounds, is the map's under the view and not counted, such as the credit line, whose 48 dp
touch target above the four-segment switch reaches 3 dp into it) and `android-a11y.py`
(screen `horizon`, `gps` before T308).

## Past the level (T424)

The owner, 2026-12-02, after the first flight: "we draw nothing below 0 degrees ... If you're at the top of a mountain
you'll see nothing, as everything is below you? And similarly in looking down mode you can't see anything above you ... we
want to show the full horizon regardless." Before T424 the rim was the level and everything past it sat on the rim. Now
the rim stands **past the level** by `LookDown.beyondDeg`: looking up, the lowest skyline angle below 0° plus a 3° margin
(`BEYOND_MARGIN_DEG`); looking down, the highest skyline angle above 0° plus the margin; at least the margin, rounded up to
a whole degree (so the rings hold still while the view follows a moving fix), at most 30° (`BEYOND_MAX_DEG`). The level
is a ring inside the rim, labelled "0°" as before; the rim carries its own angle ("−11°" up, "+24°" down) at the lower
right (`RimGeometry.RIM_LABEL_DEG`, 135° on screen, kept clear of names); the land is drawn out to the rim, so the land
below 0° from a summit and the land above 0° looking down from the ground show, and their peaks are named where they
stand (`LookDown.plotFraction(el, down, beyondDeg)`, `PlotGeometry`/`RimGeometry` `beyondDeg`). Not a setting (ADR 0044:
one rule, measured; the depth follows the skyline).

- **Measured** (API 35 emulator, the Rainier pack): at Columbia Crest (`POST /horizon/ui?lat=46.8529&lon=-121.7604`) the
  skyline runs from −7.7° to −1.85°, the rim at −11°, the level at 0.89 of the radius, nine peaks named below the level;
  from 10,000 m 5.4 km west of the summit looking down the skyline runs from −4.6° to −3.1°, the rim at +3°; at Paradise
  on the ground looking down it runs to +20.7°, the rim at +24°.
- **No white first frame** (the owner: "Changing to horizon mode in looking down mode starts with the sky view before
  flipping to the ground ... annoying flash of white"): looking down with no horizon yet the disc is drawn as land
  (`SkyPlot` `landPending`), not as sky; the sweep then draws the skyline (1.1 s later on the emulator, cold). Before,
  the disc was the sky's colour until the sweep came.
- **No land** (the sweep found no elevation, as offline outside any map or downloaded area, which T425 addresses): the plot
  says "No land data here" under its centre and the look line gives the sweep's own reason ("No elevation data at this
  point, so no terrain horizon: the flat horizon is used."); before, the look line read "Under 300 m above the ground"
  at any height.
- **Routes**: `GET /horizon` `drawn.beyondDeg`, `rimLabel`, `levelFraction`, `skylineMinDeg`, `skylineMaxDeg`,
  `landPending`, `noLand`, `firstFrames` (the plot's frames in the first 3 s after the view came on screen),
  `openings` (T534: how often a view on screen counted as opened again).
- **Sweep**: `android-ui.py features` (half `sky`) step `horizon-down`: after frame `horizon-down`, the view closed, the fix
  moved 20 km and the view opened again by the switch, still looking down; no frame grabbed in its first 1.5 s may show
  the plot's inner disc as sky (`firstFrames`, `skyFrames`; frame `horizon-down-first`). The summit's land below 0° is in
  step `horizon`'s frame `horizon-point` (the view at the summit by "Sky from here").

## Below you, and a muted button says why (T499)

The owner, 2026-12-07: "In horizon view, satellites sun and flights are all grayed out. Why is that? Clicking on them should
tell you. This is a major UI failing", then "Should be able to see flights below me though", and of the sun "No need to
gray it out anyway". Code: `shared/.../horizon/HorizonPlace.kt` (`layers`, `disabled`, `reason`, `sunBelow`,
`sunPathBelow`), `HorizonFlights.kt` (`of`'s `down` and `terrain`, `hiddenOver`, `SkyRange.admits`' `down`),
`app/horizon/SkyViewParts.kt` (`LayerToggles`), `HorizonScreen.kt`.

- **Flights below you.** Looking down the Flights button is live and the layer holds the aircraft below the level, at their
  angle down on the flipped plot (dots, tails, names, a tap opens the card); those above the level stay on the looking-up
  view. Sky range's Overhead mirrors: 45° and more below the level. From the air the skyline is the far edge of the land
  (200 km out), never the ridge in front of a low aircraft, so T312's test on the profile cannot hide anything; looking down
  an aircraft below the skyline is tested along its own ray over the sweep's terrain (`HorizonFlights.hiddenOver`, a
  `RayMarch` stopping 2 % short of it), hollow when the ground stands in its line of sight. Looking up the rule is T312's,
  unchanged. The section's count reads "3 flights below you, closest first." ("... straight below (more than 45° down)
  ...", "... below you within 50 km ..."; none: "No flight below you now.").
- **The sun below the level.** The Sun button is live. Looking down the sun is drawn where it stands while it is below the
  level and no more than half a degree under the land's edge at its azimuth (the skyline's angle there; `sunBelow`
  `shown`): from 10 km the edge is about 3° down, so the sun just set over the flat horizon is still in view. Its path is
  drawn there too, every minute from a degree under the edge to a degree over the level: sunset's run and sunrise's, apart,
  solid over the edge and dashed under it, no hour marks. A line under the look line says "The sun is 2.1° below the level,
  toward SW."; with the sun at or above the level (`above`) it says "The sun is above you: see Looking up." and nothing is
  drawn; under the land's edge (`under`, the night) neither. On the ground the edge stands above the level, so nothing of
  the sun is drawn looking down.
- **Satellites** stay muted looking down (the GNSS the phone hears is the sky above it).
- **A muted button says why.** In every sky view (the Horizon view, the Panorama's Layers panel, the List: all host
  `LayerToggles`) a muted button still takes a tap: its reason shows in the line under the toggles (tag
  `horizonLayerReason`, read out as it changes; in place of "Satellites and flights show only at your location." at a chosen
  point), and a second tap lets it go. By its case (`HorizonPlace.reason`): looking down "Satellites show only when looking
  up.", at a chosen point "Satellites and flights show only at your location.", both sentences when both apply. The button
  stays muted, without a tick; its reason is its state to screen readers. The reason held is `HorizonUi.layerReason`, let go
  when the view opens, moves or closes.
- **Routes**: `GET /horizon` `flights` looking down too (with `down`), `disabled` (the reasons by layer), `sunBelow`
  (`state`, `altitudeDeg`, `azimuthDeg`, `edgeDeg`, `pathSamples`, `line`); `POST /horizon?sunAt=<ISO instant>|none`
  pins the Sun layer to one instant (debug; as the Panorama's `sunAt=`); `drawn` adds `disabledReasons`, `layerReason`,
  `sunBelow`, `sunBelowPathDrawn`, `sunAt`, `flightsDown` (the KDoc atop `HorizonRoutes.kt`).
- **Sweep**: `android-ui.py features` (half `sky`) step `horizon-down`, after T408's part: by taps, "Looking down" and the
  muted Satellites tapped at the fix (frame `horizon-down-reason-here`); then on the debug build beside the release one, at
  5,000 m 6 km west of Mount Rainier's summit with a synthetic replay (an aircraft below in sight, one low behind the
  mountain, one above the level): frame `horizon-down-flights`; the Sun layer pinned to just after sunset: frame
  `horizon-down-sun`; at a chosen point the muted Satellites tapped in the Horizon view (`horizon-down-reason-point`), the
  Panorama's Layers panel (`panorama-layers-reason`) and the List (`panorama-list-reason`).

## Towns and cities (T419)

The owner, 2026-12-01: "the option for towns and cities to show on the horizon and pano views". A layer of its own in
every sky view (the Horizon view looking up and down, the Panorama, the List), its toggle "Towns and cities" beside the
others (`HorizonLayer.TOWNS`, the synced `horizonTowns`, on by default; ADR 0068: one show key for the sky views).

- **Read** (`HorizonData.readTownsAt`, `TownRim.read`): the `place` layer's named `city`, `town` and `village` points
  (no hamlet, suburb or locality) within the names' reach (the plot's 30 km, the Panorama's view range, 120 km aloft),
  in the peak read's zoom bands and from the same sources in the same lookup order (`PeakTiles` on the `place` layer: a
  source whose tile has none is stepped past), in the same worker job as the peaks, so the names of both swap with the
  skyline in one frame (T415's `settle`, which asks for the read while either layer is on). The towns start no online
  read: where the peaks' online read kept whole tiles, the towns are read from them too.
- **Sight** (`TownRim.views`, `candidates`): each tested as a peak with no tag (the DEM's ground under the point,
  `Viewshed.peaks`); a town in sight or just out of sight as a peak is (hidden by under `PeakRim.HIDDEN_M`, 60 m: a town
  spreads over its valley floor where its point is one DEM spot; at Rainier, valley villages 20 to 30 km off came out
  hidden by 47 to 78 m) is listed and may be named, the just hidden one with a hollow square and "just out of sight" on
  its row; one hidden by more (behind a ridge) is not shown.
- **Rank** (`TownRim.score`): class (city 3, town 2, village 0.8), a capital's bonus (1 national, 0.5 a state's), the
  source's `rank` where its tiles carry one (the online map's; our packs do not), nearness (2 / (1 + d / 10 km)).
  Population is in neither schema, so the class stands in for it.
- **Placement** (`HorizonLabels.placeLayers`' `towns`, `placeAround`): after the peaks and before the flights, kept off
  every peak name's box, triangle and leader (and the compass), none forced, at most `TownRim.MAX_NAMED` (6) a view; a
  town whose square lies under a peak's name is not named. So a peak's name wins every collision with a town's.
- **Style** (`drawTownNames`): a small filled square in the ink, edged in the sky's colour (the Panorama's card colour),
  and the name in italics on the names' plate; the peaks keep their triangles and upright names.
- **List**: a "Towns and cities" section before Peaks (a short list, as Flights; the count line "3 towns and cities in view or just out of sight
  within 30 km, closest first.", or "No town or city in view or just out of sight within 30 km."; each row the name in italics, bold while named, then "Town ·
  12 km · SW 224°", "City, capital" for a capital, " · 8° below" while looking down, " · just out of sight"). Help `horizon.towns`.
- **Routes**: `GET /horizon` `towns` (`HorizonData.townsJson`: `tested`, `candidates`, `maxNamed`, `named`, each
  candidate with `name`, `kind`, `capital`, `rank`, `distanceM`, `bearingDeg`, `angleDeg`, `clearanceDeg`, `score`,
  `order`, `named`; `hidden`), `drawn.townsDrawn`, `drawn.townsListed`; `POST /horizon?towns=1|0` or
  `layers=...,towns`. `GET /panorama` `layers.towns` (`listed`, `names`, `onView`), `drawn.townsDrawn`,
  `drawn.townsListed`; `GET /skylist` `drawn.towns`.

## Another place (T317)

The owner, 2026-11-20: the skyline is computed from the DEM for any point, but a view of another place must never be read
as your own sky. "Sky from here" on the long-press card (after "What can I see from here"; `tracking/LongPressMenu.kt`)
opens the view for the pressed point: on a named feature (a peak, a saddle or a pass of the pack's `mountain_peak` layer,
z13 then z12 as T197 reads them) within a fingertip or 100 m, at the feature and named (`HorizonData.pointFor`; T396: with the
feature's tagged height, `point.tagM`, so T397's summit rule may stand the view on the tag when it lies within 50 m of the
DEM; `horizon.observer` says how the ground was chosen). The viewshed's press stands on a named feature the same way
(`android-app.md`, What can I see from here). The terrain's
horizon, the peaks and the sun are the point's (`Gnss.horizonAt(lat, lon)`; T321: up to `Gnss.HORIZON_KEEP`, 3, horizons
are kept, the least recently used dropped first but never the one at the fix, so "Back to here" and a hop between points
sweep nothing again); T531: the Satellites layer does not draw there (the GNSS the phone hears), its button shown without
a tick and muted, with "Satellites show only at your location: they are the ones your phone hears." under the toggles
(T499: a tap says why, below, Below you); Flights draw there, polled at the place (below, The view location). The synced
settings are not touched (`shared/.../horizon/HorizonPlace.kt`: `source`, `layers`, `layersOff`).

- **The place line**, always shown: just below the plot in portrait, at the top of the right pane in landscape, above the
  heading. At the fix (or within 50 m of it, `HorizonPlace.HERE_M`): "Your location" beside a dot in the link colour.
  Elsewhere, bold on an amber band with a 2 dp edge; T531: the place alone, never a distance or direction from the phone
  (below, The view location: "At Mount Rainier", "Near <name>", "46.85, -121.76", with the height and the flights' time).
  The plot's spoken label starts "Horizon from: <the line>".
- **"Back to here"** (a filled button at the band's right, tag `horizonBackToHere`) returns to the fix. A chosen point is
  held in memory only: never snapped back on a timer, gone when the app restarts. T510: Back and the switch's "Map" keep
  it and the map marks it (below, The current view on the map); "Back to here" and an opening at the fix let it go.
- **"View from here"** (T321): the picked peak's line under the heading carries a button of its own (at least 48 dp tall,
  tag `horizonViewFromHere`; the rest of the line still lets the peak go; above font scale 1.3 it stands under the line): the view moves to stand on the peak, named
  (`HorizonPlace.pointOf`, "At Little Tahoma"), the pick let go and the list scrolled to its top. From a chosen point it hops.
- **Debug**: `POST /horizon/ui?lat=&lon=` and `?back=1`, `POST /horizon?viewFrom=<peak name>` (T542: a peak `GET /horizon` lists
  for the view as it stands), `POST /horizon/switch?to=horizon`
  (answers `from` and `point`), `GET /horizon` `point`, `placeLine`, `horizonSweeps` and `horizonsKept` (`android-debug-routes.md`).
  Sweep: `android-ui.py features` step `horizon` checks "Your location" at the fix, then `sky_from_here`: the map at the
  summit, a long-press, "Sky from here" (frame `horizon-point`), the place line, the Satellites toggle without a tick, and
  "Back to here" back to "Your location"; T321, by taps: `horizon_from_switch` (a long-press card open at the summit, the
  switch's "Horizon": frame `horizon-from-switch`, the card closed after) and `horizon_from_peak` (the switch with nothing
  selected at "Your location", frame `horizon-switch-here`; Mount Rainier's row picked, `horizon-peak-picked`; its "View from here": frame
  `horizon-from-peak`). `android-a11y.py` screen `horizon-elsewhere`: the view at the summit with a peak picked.

## The current view on the map (T510)

The owner, 2026-12-13: "if I do 'sky from here' it shows nothing at the location (inconsistent)... if it's our current
position and the current view it shows one way, but if we move the current view somewhere else that ... follows the
point we're viewing from and leaves the current location." A survey and two critic reads came before (wave 58); the
owner's four choices of 2026-12-13 are built.

- **One holder** (`app/horizon/ViewLocationHolder.kt`): where the sky views look from is a `ViewLocationSource` (`shared/.../horizon/ViewLocation.kt`,
  pure, `ViewLocationTest`): `Here` (the default: the views and the mark follow the fix as the phone moves) or `At(point, via)`, a
  fixed place (`via` `longPress|search|peak|kept|debug`). `HorizonUi.point` reads it (null at `Here`), so the Horizon view,
  the Panorama and the List are unchanged. A place chosen within `HorizonPlace.HERE_M` (50 m) of the fix with no height of
  its own (no tag, no altitude) is stored as `Here`, so a point picked where you stand follows you. Later sources are
  further cases: a point along a route or a replayed flight under a cursor, a live flight (the first with a facing of its
  own), a typed position as an `At`.
- **Its lifetime** (`ViewLocationRule.after`, `HorizonPlace.switched`): kept after returning to the map, by the switch's "Map" and
  by system Back (a view at a chosen place goes straight to the map); let go by "Back to here" (in a view, or on the
  mark's card) and by an opening at the fix (the Settings row, the weak-signal line, the help's `show`, debug `open=1`;
  debug `open=0` too, so a tour step starts clean). Never let go by itself; in memory only, so a restart returns to the fix.
  The switch with nothing selected reopens at the kept place (`SwitchFrom.KEPT`, above, The switch).
- **The mark** (`app/horizon/ViewLocationOverlay.kt`): a locator, not a heading: a screen-aligned pointer standing above the
  place, apex down, its tip on the point; its fill 10 by 20 dp near-black `#1a1a1a` with a white eye near the top, a
  2.5 dp white halo and a 1 dp dark hairline outside it (18 by 28 dp in all); it never rotates (no facing in this pass).
  Shown whenever a fix or a kept place exists, view open or not. At the fix it is drawn on the position puck's own source,
  its tip resting on the top of the puck's white ring (12 dp above the point), so it follows the puck, Flying's moved
  position and the grey stale puck included; away from the fix it stands at the place and the blue dot is plain. Its two
  symbol layers (`dystopo-view-place-mark`, `dystopo-view-place-fix`) are kept above the search result's and the tracks'
  marks (re-raised after a search result is shown and every 2 s while the app is in front); only the puck may stand over
  them. Achromatic by construction (no colour carries the difference from the blue dot, the red search dot, the dark-brown
  peak triangles, apex up, or the aircraft silhouettes).
- **The card**: at the fix a press on the pointer names the position ("Your position (GPS, ±8 m)"). Away from it the
  card reads "Current view, the sky views look from here" with its help ("Current view") and the action "Back to here"
  (`MapMarks` `view`, before `search`; `POST /map/longpress/back-to-here`).
- **Debug**: `GET /horizon` `marker` (`android-debug-routes.md`). Sweep: `android-ui.py features` step `view-marker`
  (features-sky, the debug build beside the release one): its frames `view-marker-fix`, `-fix-moved`, `-stale`, `-flying`,
  `-longpress`, `-reopen-kept`, `-system-back`, `-peak-z13`, `-peak-z15`, `-search`, `-z10`, `-trail`, `-flights`,
  `-night`, `-card`, `-back-to-here`, each with its `marker` quoted and the pointer's fill found dark above the point.

## The view location (T531)

ADR 0085 stage 1 (`docs/design/decisions/0085-the-view-location.md`, as amended; its specification
`0085-following-and-the-place-line.md` sections 1 and 4): one resolved place every sky view and its layers stand at.

- **The model** (`shared/.../horizon/ViewLocation.kt`, pure, `ViewLocationTest`): the holder's `ViewLocationSource` (`Here`,
  `At`) and a `Height` (`Ground`, `AboveGround(m)`, `AboveSea(m)`, `FromSource`) resolve to a `ViewFix`
  (`ViewLocationResolver.resolve`: the source, the height, the fix, looking down and Flying, the ground at the place).
  Defaults: `Here` the fix's altitude while Flying or looking down, else the ground at eye height; `At` the ground at eye
  height (the summit rule on a named peak), or a debug `altM` as `AboveSea`. `AboveGround` waits for the ground (none held:
  "Height unknown"); `AboveSea` under the ground is clamped to eye height. The height control (T533, below) and
  `POST /viewlocation?height=` set one; a height set at `Here` makes it an `At` at the fix. The holder notes the ground
  each sky view's sweep stands on (`ViewLocationHolder.noteGround`). In memory only.
- **Layers** (`HorizonPlace.layersOff`, which replaced `disabled/reason`): at a chosen point Flights draw and Satellites are
  off with "Satellites show only at your location: they are the ones your phone hears."; looking down Satellites are off
  with "Satellites show only when looking up." (both sentences when both apply).
- **Flights**: the three views poll at the resolved place (`ViewLocationHolder.centre`; the fix at `Here`), owner
  `horizon`; a changed centre replaces the ask in place (`SkyViewEffects`), so T530's request rule decides when the feed is
  asked (a new place waits for the settle or the interval; the waiting line says how long). The eye for the layer is the
  resolved one always (`HorizonData.flightsFor`, `ViewFix.eyeM`): the profile's ground plus eye height, the altitude aloft,
  sea level plus eye height where no ground is held. The tracker keeps the phone as its observer (the map's nearest order
  and `GET /aircraft` unchanged); a sky view's flight card is measured from the view's eye instead (`HorizonFlights.seenFrom`,
  ADR 0085 rule 7), so it agrees with the plot. Divergence (ADR 0085 rule 7): the aircraft's altitudes take the phone's geoid undulation
  even at a far place (tens of metres of altitude error there; no geoid model on the phone).
- **The place line at a chosen point** (`shared/.../horizon/ViewLocationPlaceLine.kt`, `ViewLocationPlaceLineTest`;
  `ViewLocationHolder.line`): the parts joined by " · ": the place ("At <name>" when chosen by name; else "Near <name>", the
  nearest peak or town already held (the Horizon view's last read, the Panorama's kept places) within 5 km; else the
  coordinates to two decimals); the height when not the ground ("6000 m above sea level", "300 m above ground", "Height
  unknown"); "Flights as of 14:05 UTC-8" while Flights draw and the poll at this centre answered (`AircraftPoller
  .answeredAtMs`), the phone's clock in its 12/24-hour form (T218) with its numeric UTC offset ("UTC" at zero; CLDR's short
  form with UTC for GMT, T531's survey). No distance or direction from the phone (the owner,
  2026-12-18: "No 'of you', coarse place"). At `Here` the line is unchanged ("Your location", or the fix's note).
- **The List's credit**: under its Flights section while flights are listed (tag `skyListFlightsCredit`), as the Horizon
  view and the Panorama carry it.
- **Debug**: `GET|POST /viewlocation`, `GET /agree` `viewPlace`, `viewHeightM`, `flightsCentre` (`android-debug-routes.md`);
  `devtool viewlocation` (`devtool-commands.md`). Sweep: `android-ui.py features` step `view-location` (features-sky,
  the debug build beside the release one): the views at Mount Rainier's summit with the replay fixture, frames
  `view-location-horizon`, `-panorama`, `-list` with the place line read on screen and from each route, GET
  /viewlocation checked; four centre changes within about 4 s and `GET /aircraft` `polls` over the next 16 s (ADR 0085's
  prediction: one; a replay makes no live request, so `requests` stays); a height `msl:6000` said on the line over the skyline
  swept there (`view-location-height`; T532: after `GET /horizon?wait=` answers with that sweep).

### The Panorama and the List at the height (T532, ADR 0085 stage 2)

The Panorama and the List sweep at the view location's height, as the Horizon view does (`HorizonUi.altitudeFor`; pure
rules in `shared/.../horizon/PanoramaReach.kt`, `PanoramaHeightSweepTest`; the work in `PanoramaData`). `GET /agree` has one
`viewHeightM` in all of them.

- **Reach.** From 300 m above the ground they read the Horizon view's windows aloft: 200 km of land, names to 120 km, no
  online names, whatever the view range. Under 300 m the view range, the eye at its height above the ground.
- **The time cap.** The reach costs the sweep little (rays step by a share of the distance), so the cap is on the
  terrain read. Tiles held, all of it is read in under 0.7 s; at a new place online the land to 60 km took 3 to 30 s and
  the far window 0.1 to 2.4 s more (emulator, T532), so the cap bites on a slow connection. The land to 60 km is read
  first; if the far window is not read 6 s after the place was started (`PanoramaReach.CAP_MS`; 3 s after the near land
  when that took longer), the near land is drawn and the place line ends "Land drawn to 60 km" (at the fix too); the far
  land is drawn when its read ends. At the fix a place with the near land alone never replaces one with all of it.
- **Sweeping again.** Past 30 % of the height above the ground (`LookDown.moveThresholdM`), no sooner than 2 ms per metre of
  that height, 5 to 12 s (`PanoramaReach.paceMs`): at most 5 places a minute at 10,000 m, over high ground too. A place
  drawn only once complete skips the coarse step, so it is one sweep.
- **A place left.** A chosen point's place that another replaces before it is drawn (the point, then its height) ends its
  read at the next online tile, so the next does not wait for it (`PanoramaData.left`, `pacing.left`).
- **Kept places.** A height the user set matches a kept place exactly; the fix's altitude keeps T408's band.
- **An altitude under the ground** (a GPS error) stands at eye height in the resolver as in the sweeps, so the flights' eye
  and the terrain's agree (`ViewLocationResolver`, `clamped`).
- **Flights below** the level are tested along their own ray from the air in these views too (T499's `hiddenOver`). Not
  mirrored: Sky range's Overhead, and the line saying where the sun is while it is below the level.
- **Debug**: `GET /panorama` `work.height`, `pacing`; `POST /panorama?farHold=1|0`. Sweep: `android-ui.py features` step
  `panorama-height` (features-sky, before `view-location`).

### The height control (T533, ADR 0085 stage 2)

"Height: Ground | Above ground | Above sea level | In the air" at a chosen point (`HeightControl`, `SkyViewParts.kt`; tags
`viewHeight.<ground|agl|msl|air>`), in the Horizon view's pane under "Looking up | Looking down" and at the top of the
Panorama's Layers panel; not drawn at `Here`. One height for every sky view (`ViewLocationHolder.choose`); a new place
starts at Ground again, and the kept place reopened from the map (`ViewVia.KEPT`) stands at the height it was left at.

- **The entries** (`HeightEntry`, `shared/.../horizon/ViewHeightParser.kt`): Ground stands at eye height; In the air at
  3,000 m above the ground, both at one tap. Above ground and Above sea level open a field and change nothing until
  "Set" or the keyboard's Done. The lit entry is read from the height: 300 m or more above the ground is "In the air",
  whichever entry it was typed under.
- **What the field takes** (`ViewHeightParser`, `ViewHeightParserTest`): a number alone is in the unit setting's unit; `3000 m`
  and `9800 ft` name theirs; thousands grouped by a comma or a space; at most two decimals, so "3.000" and "3,5" are
  refused, not guessed; 0 (above sea level -500 m) to 20,000 m. `FL350` is 350 x 100 ft above sea level under any entry, kept beside the height as
  `ViewLocationHolder.flightLevel`, and the place line and the line under the field say "about" (a pressure altitude). Anything
  else changes nothing, and the line under the field names the forms.
- **The line under it** (`HorizonText.heightLine`): the other reference of the height ("That is 7392 m above sea level
  here."), a height under the ground, or one waiting for the ground to be read (it settles when a sweep reads it).
  T534: its ground is the chosen place's or none, never the one at the phone, and the line is drawn again when a sweep notes
  it (`NotedGround`, `NotedGroundTest`).
- **One altitude.** A height above the ground keeps the ground it was set from (the held elevation, else the sweep's), so
  the sweeps, the flights' eye, the water and `/agree` stand at one altitude.
- **Two horizons.** A chosen point's height matches a kept horizon exactly in the Horizon view too (`Gnss.HorizonState
  .answers`; ADR 0085 rule 6); the fix's altitude keeps T408's band.
- **The sun's line** (`HorizonText.sunNow`, `sunUp`): by the drawn horizon at the sun's bearing. From a height the land's
  edge lies below the level, and the sun between the two is "Now in view, 1.2° below the level, toward SW."; the
  plot looking up, the Panorama and the List's row follow the same rule.
- **Debug**: `POST /viewlocation?typed=<text>&entry=agl|msl|air`; `GET /viewlocation` `height.entry`, `flightLevel`, `line`. Sweep:
  `android-ui.py features` step `view-height` (features-sky, before `panorama-height`).

## Looking down (T408)

Pass two of the window-seat idea, as the owner described it (2026-11-20): "an inversion of the current horizon mode: looking
down instead of up ... the same view, just flipped." Code: `shared/.../horizon/LookDown.kt` (pure: the flip, the plot's
radius, the cache's rules), `Horizon.windowsAloft`, the sweep in `Gnss.kt`, `PlotGeometry`/`SkyPlot` and `RimGeometry`.

- **The flip.** The view looks down by itself while the activity is Flying (`LiveReadout.activity()`: the recording's, else
  the one picked or remembered; there is no flying detector). "Looking up | Looking down", the first row of the scrolling
  area (tags `horizonLookUp`, `horizonLookDown`, at least 48 dp tall, the selected one filled), overrides it until the app
  restarts (`HorizonUi.lookOverride`, in memory; not a setting, ADR 0044: one practice, the view follows the activity).
- **The plot turned over.** The rim is the level, the centre the nadir, the rings 30 and 60 degrees below the level,
  labelled "−30°" and "−60°" (`LookDown.plotFraction`, `plotAngle`, `ringLabel`); north and east stand as on the map below.
  The land is the shaded area inside the skyline (the whole disc where the skyline stands above the level) and the sky the
  ring between it and the rim; T424: the rim stands past the level (below, Past the level). T499: only Satellites is muted
  (`HorizonPlace.layers` and `disabled` with `down`); the sun and the flights draw where they stand below the level (below,
  Below you). Before T499 Satellites, Sun and Flights were all muted and a tap on them did nothing. The look line stands
  under the toggles. Each peak row adds its angle below the level ("8° below"). The plot's spoken label adds "Looking down".
- **The observer aloft.** At the fix the view stands at the fix's altitude (the receiver's mean-sea-level figure on API 34,
  else its altitude, `Gnss.altitudeM`) while Flying or looking down; at a chosen point at the point's `altM` (debug only).
  The height is the altitude less the ground there (the fine window's bilinear value, at least eye height). From 300 m above
  the ground (`LookDown.AIR_MIN_M`) the sweep is **aloft**: 1 degree bearings out to 200 km (`LookDown.RANGE_M`), over three
  windows (`Horizon.windowsAloft`): the fine one as on foot (128 cells), a middle one at least three zooms coarser to 60 km,
  and a coarse one to 200 km, each at the finest zoom whose half side stays within 640 cells (40 km west of Mount Rainier's
  summit: z14, z10 and z8, 68 thousand, 1.33 million and 0.93 million cells). Below 300 m the observer stands at eye height over the usual 30 km. The names reach 120 km (`LookDown.NAMES_M`)
  from the open maps and the downloaded areas only: no online peak read at that range (ADR 0060's limits), so a flight over
  ground no map holds shows the land (from the online elevation when a connection exists) without names. With no terrain
  at all the view says so as before (the terrain line's reason).
- **The cache.** A kept horizon answers a call at the same height (within 5 % of the height, at least 30 m) within a
  distance that grows with the height (`LookDown.moveThresholdM`: 100 m on foot, 30 % of the height aloft, 3 km at 10 km
  up, about 12 s at 250 m/s). While the next is swept, the last horizon (and its peaks) from the air stands in, so the
  view does not blank every few kilometres. Up to `Gnss.HORIZON_KEEP` (3) are kept as before.
  T534 (the owner, 2026-12-22), a view opened again after the phone moved: only land swept for its own place (within the move
  that sweeps again) is drawn, else none, with no names and no water, until its sweep is ready: looking up the empty sky, looking
  down the land disc, the Panorama its "Reading the terrain..." line. Not moved, its land is there at once. A stand-in is only
  what was asked for or drawn since the opening (`app/horizon/SkyOpening.kt`: the horizon, `HorizonUi.settle`'s last skyline, the
  names from the air and the last names laid out; the Panorama and the List, one place between them, drop the fix's old place in
  `PanoramaData.requestFix`). The app brought back with a sky view open, a place chosen and "Back to here" are openings too
  (`HorizonUi.openedAgain`); land drawn at a fix over 10 s older than the opening is not drawn since it (back in the app the
  first fix is the one from before leaving). While the view stays open and the phone moves, the stand-in holds: on the ground within 5 km and
  2 minutes, at an altitude (a chosen point's too) within 50 km and 2 minutes since its last use (`SweepPacing.standsIn`, for
  `Gnss.standIn` and `lastFromAir` alike; before T534 the air's last fallback had no limit). An open view asks each second, which renews the 2 minutes; at 250 m/s
  it keeps a stand-in while a sweep takes under about 100 s (two sweeps' way within 50 km). `drawn.firstFrames` (`GET /panorama` `firstFrames`) says it: `fromM`, how far from the
  view's place the land drawn was swept, `namesFromM`, the same for its names, and `waterSpans`. Sweep: `android-ui.py features` step `sky-first-second`
  (features-sky, before `view-height`), which fails on another place's land, names or water after
  an opening, on an open view that blanks as the phone moves, and on land past the limits.
- **Measured** (T408, API 35 emulator, the Rainier pack and the online elevation, `POST /horizon/ui?lat=46.8529&lon=-122.2855&altM=10000&down=1`):
  Mount Rainier at 8.11 degrees below the level (computed 8.11: 5,608 m below the eye over 40.1 km, plus curvature less
  refraction), Columbia Crest named as the dominant peak; the sweep 1.8 s with its tiles cached (231 s the first time on a
  just-booted emulator fetching 200 km of online elevation, 3 to 7 s for a new place 40 km on); 156 peaks tested, 9 named,
  in 0.3 to 0.5 s; with three horizons aloft kept the Java heap 114 MB and the process's PSS 253 MB.
- **The look line** under the toggles: "From 10,000 m, 9,610 m above the ground: the land to 200 km and the peak names to
  120 km; the centre is straight down." (`HorizonText.lookLine`; also "No altitude from the GPS yet: looking down from eye
  height.", "Looking down from eye height: the centre is straight down." at a chosen point on the ground, "Under 300 m above
  the ground: looking down from eye height.", "Working out the land below...").
- **Debug**: `GET|POST /horizon?down=1|0|auto&altM=<m>|none`, `POST /horizon/ui?lat=&lon=&altM=` (`android-debug-routes.md`).
- **Sweep**: `android-ui.py features` (half `sky`) step `horizon-down`, by taps on the release build: the emulator's fix
  moved 5.4 km west of Mount Rainier's summit at 10,000 m (T411: inside the `rainier` area; `emu geo fix` with an altitude), the view opened by the switch,
  "Looking down" (frame `horizon-down`), T424's reopening at a second place (frame `horizon-down-first`), "Looking up",
  the fix back at Paradise, "Map".
- **The position under Flying** is T409's `MapController.positionNow()` (the fix moved along its course and speed for its
  age, at most 10 s, from 20 m/s), read by `Gnss.position`; off Flying the raw fix. T429: both are the one position's
  (`Position.now()`), and a network fix is never moved ahead.

## Flights (T312)

The fourth layer, "Flights": T311's aircraft (`app/aircraft/AircraftPoller.kt`, feed data in memory only) on the plot.
Code: `shared/.../horizon/HorizonFlights.kt` (pure: the sky position, the terrain test, the tails, Sky range, the labels),
`HorizonLabels.placeLayers` (the two passes), `app/horizon/` (drawing, list, card, routes).

- **When:** the "Flights" button shows only while Flight tracking (T311's setting, off by default) is on; its own toggle
  is the one show key for flights, `mapFlights` (T431, ADR 0078: shared with the map's Flights toggle and Settings › Map
  options › Show flights; the old `horizonFlights` is folded into it at load), synced and on by default
  (`HorizonLayers.effective` / `buttons`). While the view is open, started and
  the layer on, it asks the poller as owner `horizon` (`AircraftPoller.request`, released on close or when the layer goes
  off) for the view location (T531: the phone's position at `Here`, the chosen place at `At`), rounded to 0.1° by the poller, at a radius by Sky range: Overhead 15 nm, Near 30 nm, All
  100 nm (185 km, where a cruising aircraft stands about 1° above a flat horizon). The map's own request is released while
  the view is open (T311), so one query is polled.
- **Where:** each aircraft at its bearing and elevation angle from the profile's own point and eye height (`groundM +
  observerHeightM`; T531: the resolved view location's eye without one, never the phone's fix) by T311's `AircraftGeo.elevationAngleDeg` (the earth's curvature,
  no refraction). Below 0° it stands at its angle down to the rim, past which it sits on the rim (T424). T499: looking down
  the layer holds the aircraft below the level (above, Below you). Aircraft on the ground are left out of the layer and the list (the owner,
  2026-11-20); one with no altitude has no angle and is left out (`noAltitude`).
- **Hollow** when hidden by the terrain, meaning below `HorizonProfile.angleAt(bearing)` **and** farther than the ridge's
  `distanceAt(bearing)` (a helicopter below the ridge line but in front of the ridge is in sight; the profile's refraction,
  k θ / 2, is added to the aircraft's angle for this test only), or when its position is stale (T311's rule, 30 s at the default refresh; T316 scales it with the interval, 1.5 intervals at 120 and 180 s, as the help says). The dot is
  filled in T311's altitude colour with an ink edge, or hollow (sky inside an altitude-coloured ring); its tail is its
  last 90 s (T311's trail), dashed while hollow. An emergency (7700, 7600, 7500, or the feed's emergency field) gets a red
  ring around its dot and its row's dot, a shape and not a colour alone; the row says "Emergency (7700)".
- **Labels:** "call sign > destination code" ("ASA1409 > SEA"), the call sign alone without a plausible route
  (`LabelKind.AIRCRAFT`). Placed in a second pass: the peaks' names are placed exactly as without flights, then the
  flights' names around them, the peaks' boxes, triangles and leader lines blocked, the closest flight not forced; so peak
  names never move with the aircraft, and no flight name covers a peak's. `HorizonUi.names` stays peaks-only. Round 2: flight
  names also keep off N E S W and the north mark (`RimGeometry.compassBoxes`, the second pass only); the ring labels
  (0°, 30°, 60°) are blocked in both passes.
- **List:** a "Flights" section after Peaks, closest first: the count line ("3 flights in the air around you, closest
  first.", or the range's own), the feed's message when it has one ("No flight data: offline" and T311's others), then
  each flight: its dot as drawn, the label, and kind · distance · compass bearing · angle · altitude (T311's formatter: the
  user's units and the flight level) · "behind the terrain" or the stale age.
- **Card:** a tap on a dot (within 24 dp), its name or its row opens T311's `FlightCard`, hosted inside `HorizonScreen`
  over the pane's lower part (the map's card would open under the view); its Close, a second tap or Back closes it.
- **Credit:** while the layer draws, the feed's credit (`AircraftPoller.credit`: "ADSB.lol contributors (ODbL)", or the
  replay's line) in the plot square's lower left corner, outside the circle (10 dp, sized like the plot's labels, so it does not grow
  onto the plot at large text; two lines at most).
- **Toggles:** "Show:" and the four buttons fit one row at the default font on a 411 dp phone (6 dp gaps, 10 dp padding;
  round 2); larger text wraps.
- **Sweep:** `android-ui.py features` step `horizonflights` (release, by taps: the Sky range row, then airplane mode and
  Flight tracking on, the view's Flights toggle and offline line); `android-ui.py horizonflights` (debug, T311's replay:
  plot, list, card, font scale 2.0, landscape); `android-a11y.py` screen `horizon-flights`.
- **Sky range** (Settings › Navigation and tracking, after Sky plot; `skyRange`, synced; ADR 0044: the apps split, the
  finding `docs/findings/2026-11-20-aircraft-layer-sources-and-display.md`): Overhead (above 45°), Near (within 50 km, a
  first guess), All (the default).

## The satellites (T307)

T307 built this as the GPS view; T308 made it the Horizon view's Satellites layer (`app/gnss/`; the verdict and the summary are `shared/.../gnss/GnssHealth.kt`). Its section of the scrolling area, top to bottom: the heading "Satellites" with its menu, the summary (satellites used of in view, the four best C/N0 and their mean, the systems, the band line "L1 + L5" or "L1 only" from the carrier frequencies, accuracy, fix age, height from the GPS and from the map, speed, course, time to first fix, the fix's time); "Check my GPS" and its verdict; the legend with the ramp in dB-Hz; the satellites heard, used first then by signal (two lines each above font scale 1.3). The layout, the setting and the verdict's figures come from the two surveys in the idea of 2026-11-19 (the idea file was deleted with T307; its text is in git). While the view is open with Satellites on, and only while the activity is started, it holds the GNSS (`Gnss.hold`): a `GnssStatus.Callback` and its own GPS listener on the recorder's looper, both removed when the last holder lets go; "Follow the phone" runs the app's one compass (`Heading.setGnssWanted`). Time to first fix is the app's own: from the first `MapController.startDeviceLocation` of the process to its first GPS fix. The terrain's horizon is `Horizon.sweep` at the position (1 degree bearings, eye height 1.7 m) over T340's merged read (above), on a thread of its own, kept until the position moves 100 m; at Paradise it took 0.5 to 2.3 s on a quiet emulator and 129 s once on one just booted under the map's first tiles; with no elevation data the plot has no band and the line says why. "Check my GPS" reads the status once a second for 120 s, stops with a message if the position moves more than 20 m, and judges: healthy (T4, the mean of the four strongest of the best system above the terrain, at least 35 dB-Hz, and at least 4 used), "May be a hardware fault" (T4 under 25, nothing above the terrain over 30, at least 8 heard above it), else weak signal; satellites behind the terrain (under its angle plus 2 degrees) never count against the phone; the first fix is shown, not judged. The fault verdict's 25 is uncalibrated. The menu's "Reset assistance data" asks first, then `sendExtraCommand` (`delete_aiding_data`, time and orbit injection; `ACCESS_LOCATION_EXTRA_COMMANDS`) and says whether the phone took it. The last check rides in Send diagnostics (`diagnostic-dump.md`, section `gnss`). On the plot each satellite is a shape per system filled on a colour-blind-safe C/N0 ramp, a thick outline when used in the fix, the number beside it, a ring when heard on a second band. T535 (the idea of 2026-12-02: thirty hollow marks on a flight read as a dying GPS): when satellites are listed but none is heard (no C/N0 above 0), the plot says so in words below its centre, "Hearing 0 of 30 satellites: indoors or in an aircraft?" (`SkyHearing`, `GnssText.hearingNone`), also the summary's Satellites row and the plot's description, and `GET /gnss` `drawn.unheard` gives the count; each number stands right of its mark, else left, below or above, the first side clear of the ring labels, the compass letters and the north mark (`SatNumbers`, through `RimGeometry` as the names keep off them; the Panorama's lens keeps the right). The synthetic case `unheard` (`GnssCases`) lists thirty, one by the 60 degree ring's label and one at N. The sweep step `gnss` (features-sky, the end of `FEATURES_SKY`; cold-starts the debug build) pins the Satellites layer on, the Peaks, Sun and Towns off and North up, opens the view by `POST /gnss/ui?open=1` and saves `gnss` (case `unheard`, `drawn.unheard` 30) and `gnss-open` (case `open`, no line). Routes: `GET|POST /gnss`, `/gnss/ui`, `/gnss/check`, `/gnss/reset` (`android-debug-routes.md`).

## Water: the record of the visible ground (T545)

ADR 0087's shared half; the phone's half is T546's (next section), the setting T548's. Code: `shared/.../dem/Horizon.kt` (`GroundRecord`), `shared/.../horizon/SkyGround.kt`,
`LayeredSkyline.sweep(record =)`, `PanoramaScene.build(ground =)`; measured with `devtool panorama --water`
(`docs/reference/devtool-commands.md`).

- **The record.** `Horizon.sweep(record = true)` keeps, per bin, each rise of the ray's running maximum (distance and
  tangent, two floats; a crest climb inserted at its own distance, the rises it hides dropped) and, apart, the samples
  without data whose ground at 0 m would have been seen (the sea beyond the tiles). Off by default; the profile is bit for
  bit the same either way. The Panorama asks for it on the view range's sweep only, at 0.5 degree (1 degree where that is
  the finest); the Horizon view will ask on its one 1 degree sweep at its own height (T546). At most 720 bins times about
  310 rises times 8 bytes, 1.8 MB a place (1.78 MB measured from 2,000 m over `flevoland`).
- **Classes after the sweep.** Once the names tiles are read, each rise is looked up in the `water` polygons of those tiles
  at the names read's zoom for its distance (`TileClasses`: z12 to about 27 km, z11 to about 53 km, then the coarsest,
  `Viewshed.peakBandM`); ocean, lake, river and pond are water, `intermittent` water and unknown classes land. A no-data
  sample under an ocean polygon joins as a rise at 0 m; elsewhere it stays no data. `landcover` (wood, wetland, rock,
  glacier) only under the debug switch `classes=all`. Toggling a class or a late tile needs no new sweep.
- **Spans.** Consecutive rises of one class make a span (bin, angles from the rise before to its last rise, class, first
  and last distance); `PanoramaScene` projects each into a quad with the layer it is drawn after (the nearest range at or
  past its first distance). The colours are data (`SkyGround.TABLE`): the map style's fills (`DefaultOsmStyle`: water
  `#a5cbe9`, wood `#7fb069` at 0.30, wetland `#8fc1b5` at 0.35, rock `#d9d4cc` at 0.25, glacier `#eef6ff` at 0.65), held
  to the style by `SkyGroundTest`.
- **Known limits.** Water narrower than a step (2 percent of the distance) is hit or missed bin by bin: of the water
  polygons in sight within 30 km, no span touched 61 to 86 percent at the public places measured (mostly under 600 m
  wide): ADR 0087's trigger for "any water since the sample before" (a few percent) is passed.
- **The ground at your feet** (T604). The ground nearer than a bin's first rise (one elevation cell, 5 to 30 m) is classed by
  its two ends, the observer's own point and the first rise: water at both runs from straight down (-90 degrees); where
  only one is water the shore is found by halving the stretch with the class lookup, its height taken as straight between
  the ends; land at both stays land (a pond wholly inside the cell is not seen). The height rules (the ocean's 2 m, none
  above the eye) hold there too, so a sea rock is land down to its foot; the record keeps the ground's height under the
  observer for it (`GroundRecord.groundM`). `PanoramaScene.groundQuads` cuts a span at the lens, off the view, where it
  runs behind it, instead of dropping it.

## Water on the phone (T546)

ADR 0087 items 2, 5, 8 and 9 on the phone, in both sky views. Code: `app/horizon/SkyWater.kt` (the switch, the ramp, the
read and the drawing), `HorizonData.withClassTiles` and `waterFor`, `PanoramaData.water` (the Panorama's record and its
water), `PanoramaPlot.drawGround`, `gnss/SkyPlot.kt` (`ground`, drawn on the skyline band), `HorizonScreen`; the routes'
KDoc in `PanoramaRoutes.kt` and `HorizonRoutes.kt`; shared `horizon/SkyGround.kt`.

- **The read.** No new online read: the `water` (and under `classes=all` the `landcover`) features come from the tiles the
  peaks' names read reads, under the names purpose, by the same zooms (`HorizonData.namesZoom`, `TileClasses`: z12 to
  about 27 km, z11 to about 53 km, then the coarsest), from the first map that answers a tile (an offline pack or area, the
  map viewed earlier, online only where the names read is online). The tiles are read and decoded once per place and
  class set; the lookups and the merge run on the peaks' worker after the names read, so the skyline and the names never
  wait for the water.
- **The records.** The Panorama keeps the record on the view range's sweep at 0.5 degree (the 1 degree one standing in
  until it lands) while the switch is on; the Horizon view on its one 1 degree sweep (`Gnss.sweep`). A place swept while the
  switch was off is swept once more with it when the switch is turned on.
- **Water since the sample before** (ADR 0087 Deferred, fired by T545's 61 to 86 percent untouched): a rise read as land
  also looks up the water between the sample before it and itself, across the bin's width (a convex quad tested against the
  water shapes of a 16 by 16 grid per tile). A far shore already water is not looked up again. Measured with `devtool
  panorama --water --reference`, water polygons in sight within 30 km that no rise touches: `fiordland` 0 of 3 (0 before),
  `table-mountain` 10 of 71 (14 percent; 43 before), Rainier's summit 2 of 21 (10 percent; 18 before). ADR 0087's T546
  prediction (5 percent) held only at `fiordland`: those left are ponds 15 to 19 km out with 1 to 10 visible viewshed cells
  that no 0.5 degree ray rises over (the record's sampling, not the lookup).
- **Only where it is seen** (T551, ADR 0087 items 4 and 5). The step behind a rise is read only when the ray saw it: the
  sample before was the rise before, and of the step only where water no higher than the land at either end could clear
  the line of sight over the rise before (`SkyGround.waterSeen`: none above the eye's level; from just past the rise before
  when looking down). T623: no water stands above the eye's level. A rise whose own point is water more than 2 m above the
  eye is land (`SkyGround.EYE_TOLERANCE_M`, for the elevation's error at a shore, measured at `lake-louise`: of the lake's
  40 rises above the eye 33 read within 2 m of it, 7 from there to 10 m); what the 2 m keep is drawn up to the level only,
  as is a lake whose next sample stands over the 2 m (its polygon over the far bank's foot).
  Water found along the step ends at the height it is seen at, not at the far bank. Rivers follow the rule too, so a steep
  river seen from below is land. Seen at `kona-lava-plain`: ponds up the slope, some 6 degrees above the level at 99 to 105
  degrees, were drawn before and are not now. A rise whose sample before lay hidden (behind a ridge) is looked up at its own point only: the record
  keeps no hidden sample's height, so it cannot place where the line of sight meets the ground. An ocean rise more than 2 m
  from 0 m is land (rock under the ocean polygon; the DEM's sea reads within 2 m at 96.5 to 99.8 percent of the ocean rises
  at `cannon-beach`, `table-mountain` and `fiordland`, the next metre 0.06 to 0.16 percent). Measured (100 km, untouched to
  30 km, T546/T547 then T551): `fiordland` 0 of 3, 0; `table-mountain` 10 of 71, 10; Rainier's summit 2 of 21, 6;
  `niederhorn` 8 of 55, 11; `crown-point` 14 of 120, 19; `cannon-beach` 0 of 7, 1; `lake-louise` 0 of 1, 0. The shapes
  lost hold 1 to 5 visible cells each. Below Lake Louise's moraine (15 km) 11 spans with no water in sight fell to 1 (the
  point lookup's own); Haystack Rock and the fjord walls lost their blue columns.
- **Drawing.** Each span is drawn between the ground fills: in the Panorama after its layer's fill and before that layer's
  ridge line and the nearer layers (`drawGround`); on the Horizon view's round plot over the skyline band, under the rings.
  The colour is the class's (`SkyGround.TABLE`, the map style's) faded toward the layer's grey with distance, never toward
  the sky: `SkyWater.FADE_AT_RANGE` (0.6 at the view range), `RAMP_POWER` (1, linear), in `SHADES` (24) steps; at night the
  water keeps the night palette's dimming. The camera's look (ADR 0083) draws none.
- **The switch.** `SkyWater.on` (in memory, on by default) turns the layer on and off in both views; T548's setting writes
  it. `SkyWater.landCover` (`classes=all`) and `SkyWater.tints` (`tint=`) are debug only.
- **Cost.** ADR 0087's line: the lookups and the merge after the tiles' read at 100 km, 300 ms on the phone; past it the
  fallback (water to 30 km, `reason` `range`) is due. Measured on the emulator (API 35, the `rainier` pack, 100 km): at
  Columbia Crest 116 ms on the Panorama's 0.5 degree record (1,441 spans, 48 tiles at z12, z11 and z10), 50 to 53 ms on
  its 1 degree one, 66 ms on the Horizon view's, 142 ms with `classes=all`; above a pond on the park's north-west side
  63 ms. No fallback is built. The sweeps with and without the water's record took the same time within the run's
  spread (1 degree 300 to 408 ms with, 300 to 317 without; 0.25 degree, which keeps none, 571 to 595 and 529 to 569).
  `GET /panorama` and `GET /horizon` `water.ms.afterRead` report it on every place.

## Water: the viewpoints and the sweep step (T547)

**The viewpoints.** Five public places in `areas.json`, tagged `sky-water`, each area's centre the viewpoint (no
`expectedElevation`, so the world tour leaves them out); each centre checked against the DEM. Run one with
`devtool panorama --area <name> --peaks-online --water --reference` (`docs/reference/devtool-commands.md`); measured
2026-12-20 at 100 km (spans; nearest to farthest km by class; water shapes in sight to 30 km and those no span touches,
`water.untouched.to30km`; `reference.share`):

| Area | The place, the DEM there | Spans | Water | To 30 km, untouched |
|---|---|---|---|---|
| `lake-louise` | the east lakeshore, 1,737 to 1,743 m, the lake 1,734 m | 474 | lake 0 to 1.9, pond 7.5 | 1, 0 (share 0.94) |
| `moraine-lake-hidden` | the road below the Rockpile, 1,846 to 1,849 m; the moraine between rises to 1,893 m | 0 | none: Moraine Lake, under 1 km away, is out of sight | 0, 0 (1.0) |
| `niederhorn` | the summit, 1,940 to 1,951 m, above Lake Thun | 463 | lake 5.2 to 79.8, river 6.3 to 93.9, pond 17.8 to 19.1 | 55, 8 (0.70) |
| `cannon-beach` | the beach by Haystack Rock, 1 to 2 m | 471 | ocean 0.1 to 13.1, every sea sample data at 0 m | 7, 0 (0.89) |
| `crown-point` | Vista House, 217 to 225 m above the Columbia | 1,218 | river 0.7 to 48.6, lake 0.9 to 51.5, pond 5.5 to 28.5 | 120, 14 (0.98) |

From the Lake Louise shore Moraine Lake, 11 km away behind the ridge, has no span either; the zero-span case stands below
the Rockpile because the shore sees Lake Louise itself. Seen in the PNGs: at `cannon-beach` columns of blue climb Haystack
Rock's face where the ocean polygon covers the rock (the class was the polygon's, whatever the height; T551 holds the
ocean to 2 m of 0 m, above); at
`niederhorn` one untouched shape is a 1.5 km wide tile piece of Lake Thun 10.9 km out with 22 visible cells.

**The sweep step** `sky-water` (`tools/android-ui.py`, the end of `FEATURES_SKY`; it cold-starts the debug build, so the
sweep may reboot its emulator before it). On the debug build with the Rainier pack, at T546's two places: Columbia Crest,
the Panorama aimed at the lakes 15 to 19 km out (bearing 72, tilt -6, 30 degrees across; frame
`sky-water-panorama-summit`) and the Horizon view (`sky-water-horizon-summit`); above the pond on the park's north-west
side, the Panorama aimed at it (298, -4, 40; `sky-water-panorama-pond`), then `water=0` there
(`sky-water-panorama-off`). T604: on the sea 1.3 km off the coast under Table Mountain (-33.95, 18.362; past the pack, so
the direct sources read online, View range 30 km, the server put back after), the Panorama level toward the land (90, 0, 60;
`sky-water-panorama-sea`) and the Horizon view looking down (`down=1`; `sky-water-horizon-sea-down`), each with water from
straight down in every bearing (`water.straightDown`). Each view's `water` must show spans and quads drawn (`off`: reason
`off`, none drawn). Nothing
in it follows the clock or an earlier step: the Sun, Satellites, Towns and the camera off, Flights hidden while Flight
tracking is on, the night style off, Drag, North up, the view range 100 km, `water=1&classes=water&tint=reset`, the places
through `POST /horizon/ui` (no fix); all put back after.
Measured on the emulator (API 35, 2026-12-20): 90 s (features-sky's ceiling on this PC is 2,700 s); the summit's
Panorama 1,449 spans, 20 quads on the view, 141 ms after the tiles' read; the Horizon view 944 spans, all drawn on the
rim band (faint at the default fade, as T546 found); the pond 21 spans; `water=0` none.
