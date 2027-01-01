# Dystopo

[![CI](https://github.com/jasondorjeshort/dystopo/actions/workflows/ci.yml/badge.svg)](https://github.com/jasondorjeshort/dystopo/actions/workflows/ci.yml)

Open-source, offline-first topographic maps for the backcountry. Dystopo builds its own hillshade, slope shading
and labelled contours from public elevation data (USGS 3DEP lidar, swissALTI3D, Copernicus), draws OpenStreetMap
trails, water and names over them, and packs a region into files a phone can use with no signal. Android first;
a server and a desktop tool come with it, iOS later.

<p>
<img src="docs/images/browser-matterhorn.png" width="49%" alt="The Matterhorn in the browser viewer: swissALTI3D hillshade, contours in metres, OpenStreetMap trails and peaks">
<img src="docs/images/browser-everest.png" width="49%" alt="Mount Everest and Lhotse in the browser viewer, from Copernicus elevation rendered on demand">
</p>
<p>
<img src="docs/images/phone-rainier.png" width="24%" alt="The Android app at the summit of Mount Rainier, contours in feet">
<img src="docs/images/phone-mont-blanc.png" width="24%" alt="The Android app on the Mont Blanc massif, contours in metres">
<img src="docs/images/browser-rainier.png" width="49%" alt="Mount Rainier in the browser viewer from a region pack, with climbing routes">
</p>
<p>
<img src="docs/images/browser-mont-blanc.png" width="49%" alt="The Mont Blanc massif in the browser viewer from a region pack">
<img src="docs/images/android-tour-sheet.png" width="49%" alt="Device tour contact sheet: ten views of Mount Rainier on the Android emulator, all passing">
</p>

**Status (January 2027): alpha, [v0.1.62-alpha](https://github.com/jasondorjeshort/dystopo/releases/tag/v0.1.62-alpha) (one universal APK, server and devtool zips). v0.1.62-alpha: every map on the phone is an area in one list, whether downloaded, opened from a file or taken from another phone, and map files from before are turned into areas after the update; the first-start card says what it downloads and why it failed; Offline maps opens at once; an update from your own server fetches only the tiles that changed; Edit shape names sizes near what comes; a drive between two offline maps needs far fewer road pieces. v0.1.61-alpha: offline maps are kept as one set of map blocks, so areas that overlap share what they have in common, are updated piece by piece and can be reshaped (Edit shape); one screen downloads every kind of area, with one line of what it fetches; the list says what is missing, and Remove says what it frees and what stays; routes work in the finished parts of an area and are prepared piece by piece, or taken ready from your own server; search lists what every area and map holds once; an update moves the maps saved before without a download. v0.1.60-alpha: at a place you choose, the Horizon view and the Panorama have a Height control (Ground, Above ground, Above sea level, In the air; metres, feet or a flight level); the sky views show the flights around that place, with a line saying where and when, and a Flight tracking: Distance setting; a sky view opened after a move stays empty until the right land is ready; a route network that must be rebuilt after an update builds under a notification and goes on when you leave the app; importing or updating a map no longer risks the old one; flight labels no longer crowd a busy airport. v0.1.59-alpha: the Horizon view and the Panorama draw the lakes, rivers and sea you can see from where you stand (a Water button on each and a Water in the sky views setting); a Busy roads setting (Avoid, Balanced, Prefer) for walking and bike routes, with Balanced reweighed so bike routes may use main roads open to them; roads cut where two map tiles meet join, so routes no longer detour around the gap; panning far from any downloaded area no longer starts hundreds of threads (the freezes and crashes on 0.1.57); a Panorama peak's name slides off the edge instead of vanishing; the navigation card's water line reads more easily. Under the hood: the test tooling measures the PC's load before starting emulators, part time limits follow the recorded run times, and things to test on a phone reach the release notes. v0.1.58-alpha: the Panorama can sit over the phone's live camera (tried on the emulator only), with a tap to freeze the frame, and a "1x" button zooms it to the camera's arc (the camera is one owner for the app, the QR scanner moved onto it); peak names in the Panorama and the Horizon view keep their places while you turn and zoom, with a Peak names setting (Fewer, Normal, More); the Horizon view's heading is right in landscape; flights and the sun below you show when you look down, and a grayed button says why when tapped; the map marks the place the sky views look from, kept after you return to the map, with "Back to here" on its card; the route card names the trail's grade (mountain hiking T3 and up, poorly visible, informal) and says "Reroute from here" when you leave the planned route; the drive navigation card's time follows the route's plan, in landscape the navigation card keeps to the start side, and the compact route card shows Clear; search in Settings; open a GPX route or a map pack from another app ("Open with Dystopo"); a restarted download keeps its notification (a user-initiated transfer job on Android 14 and later); a summit log: the summits each recorded track reached, listed on the Tracks page; a loop from here, planned in the tools first (`devtool route --loop`); a cold start no longer reads a search file on the main thread; CameraX 1.5.3. Under the hood: the sweep stops the emulator on the host's free memory and reboots it between steps, and its fixes from wave 55's close. v0.1.57-alpha: planning a route leaves the map in view (the card opens compact, More and Less, the left column folds, the readout steps aside while you plan at rest); Settings is a screen opened from a gear on every view; drive directions name the road; the route card says which road a bike or walking route avoided; "Already on this phone" in place of Download around for a place the phone holds; routes are built under the download's notification, with a "Routes:" line per area and a Background work list; a pressure sensor with a wrong clock is corrected instead of restarting the readout. v0.1.56-alpha: offline maps keep themselves up to date when the app opens, under a daily limit (Automatically or Only when I tap Update; 1 GB a day by default), and an area being refreshed reads "N of M places current"; walks, hikes and bike routes across a very large downloaded area route in full detail end to end, the routing data built in parts; a near summit keeps its peak mark and a hidden peak behind it is no longer drawn above the skyline; the Panorama at a chosen summit stands on its top; the volume keys can zoom the map (off by default); the phone's area records moved to a new format. v0.1.55-alpha: an area download keeps a record of the map cells on the phone and resumes with only what is missing, after a kill, a restart or a lost network; an area takes every cell its outline touches, whole; a download stopped at the public source's 50 MB limit keeps its count across a resume and goes on part by part with "Continue part 1"; a long drive from inside a large area no longer fails after about 20 seconds, and a walk between maps too far apart offers "Plan as a drive". v0.1.54-alpha: long drives between downloaded areas, in detail near each end and on the country's major roads (drawn dashed, approximate) in between, with the roads offered as a download of their own; a Main roads only level in the area picker; search finds places in the map viewed earlier; peak marks stand on the Panorama's drawn skyline; no crash when the app opens during an update check. v0.1.53-alpha: routes inside an area downloaded as map tiles alone; the map, the Horizon view and the Panorama use one position, the newest fix; one Show flights switch for every view and a Flights toggle on the map; a recording renamed by tapping its name and a route named as it is saved. v0.1.52-alpha, a fast release of fixes from a flight: the Horizon view draws the land below the horizon (and the look-down view above it) with no white flash; the Horizon view and Panorama take elevation and names from the map viewed earlier when offline outside downloaded areas; the Panorama stays wide whatever the rotation lock; Offline maps lists what the app downloaded by itself; a saved track picked from the list brings the map to it. v0.1.51-alpha: towns and cities named in the Horizon view (looking up and looking down while Flying) and the Panorama; a large area from the direct sources downloads in parts, each within the source's limit and started by a tap; an Update tapped while an area's map tiles are counted starts by itself; no notice over a map that draws, one line over a blank one. v0.1.50-alpha, fixes: the Horizon view and the Panorama no longer blank while you drive or fly (the last skyline stays up until the next is ready); an area's Update that needs only new elevation starts whatever an earlier download left, and a refusal by the offline budget says why; "Download this area" is no longer offered inside an area held at full detail, and a far search result gets a row to show or clear it. Wave 52, v0.1.49-alpha, for a window seat: while the activity is Flying the Horizon view turns over and looks down, its centre straight below, the land shaded to about 200 km and the peaks below named to about 120 km from offline maps and downloaded areas, from the GPS altitude; and the position dot is drawn where the aircraft is now, moved ahead for the age of the GPS fix, with the fix itself faint behind it. v0.1.48-alpha, a fix release for v0.1.47: search inside downloaded areas works again (its index is kept while rebuilt and a large area is indexed for its larger places); an area being updated reads "Updating" or "Update queued"; a large area's Update fetches only the newer elevation, so the public map source's limit no longer refuses it, and a refused download no longer holds up the others; lowering an area's detail works offline. Wave 51, v0.1.47-alpha, fixes from a summit: "What can I see from here" names the peaks in view, reads online elevation without an offline map and stands on a chosen summit's top; peak names come from the online map where no offline map has them, kept on the phone as a "Peak names" download; without an offline map the map draws coarse at once and sharpens to full detail behind, and online elevation reaches a downloaded area's detail; the elevation credit names the sources used; a long press on a waypoint offers Rename and Delete. Wave 50, v0.1.46-alpha, one fix: a long press on a phone with no offline elevation map no longer runs out of memory working out the sun line (problem report #35). Wave 49, v0.1.45-alpha, mostly fixes: search and the peak names of the Horizon, Panorama and List work inside a downloaded area with no offline map; "Keep a folder" on Tracks and routes writes every track and route as a GPX file into a folder you pick and keeps it up to date, removing a file only when you delete its track; a Coordinate format setting (decimal degrees, degrees and minutes, degrees minutes seconds, or UTM) for the glance view, a long press and waypoints; a saved area has a Detail sheet to raise or lower its detail; a long press names every dot and symbol on the map; the glance view says what it is doing while GPS searches and shows the position with its accuracy, and two lines tell a wrong GPS clock from a wrong phone clock; a first launch moves to your position when the first fix arrives; the activity picker no longer covers the recording panel; the app does no work in the background unless a notification says so, and the tile store's housekeeping no longer runs there. Wave 48, v0.1.44-alpha: one answer to what the phone holds at a place, used by the map, the Horizon and Panorama, the status chip, the Download card, search and the elevation readout (the finest of an offline map, a downloaded area, tiles viewed earlier, then online); finer terrain from online is fetched behind what the phone holds and swapped in without a blank; shading and contours blend at the edge of a detailed map instead of stepping; the status chip's card lists what the phone holds at the centre of the view; saved maps are outlined by their detail level with a label and a key; the readout bar's elevation holds through a GPS jump, and a dimmed or "?" value says why in the glance view; flights on the map have their own switch and flight tracking moved to Data and storage; with no server set a download stays inside the public map source's limits (3,000 map tiles and 50 MB) and a trip's map waits for a tap; a freeze at the largest text size fixed. Wave 47, v0.1.43-alpha: the Horizon view and the Panorama read the land one way, the finest offline map first, a coarser one where it ends, then online, and the peaks come from whichever map has them; a map that fails to open is listed with its reason; the Download card says what the phone already holds there and offers nothing where nothing would be new; the status chip reads Offline in airplane mode; at country scale the map fetches the richer online map behind the world overview ("More detail from online", on by default); the Panorama fills the screen, its list moved to a fourth view, List (Map | Horizon | Panorama | List); a recording left without a location for days is asked about instead of giving a turn-back time; the map opens about 50 ms sooner. Wave 46, v0.1.42-alpha: air pressure has its own unit setting (mbar by default; hPa, inHg or mmHg), apart from feet and metres; the Panorama can follow the phone as you point it (a Follow phone button and a setting), with a drag to adjust the compass and a note when the compass needs calibrating; a long-pressed place says whether you can see it from where you stand, or how far away the ridge that hides it is; a note while recording when the GPS signal stays unusually weak; and a phone that holds a downloaded area no longer says it has no map. Wave 45, v0.1.41-alpha: the Panorama view on the phone, the third segment of the switch (Map | Horizon | Panorama): the land's skyline in layers as you would see it looking sideways, with the peaks' names, today's sun and its path, the GPS satellites and the flights; drag to turn and tilt, pinch or use two buttons to zoom, tap a row or a name to turn to it, and an arrow at the edge points back to it when it is out of view; the Horizon view's Close button is gone (the Map segment and Back leave it); a crash of debug builds at launch after a reinstall fixed. Wave 44, v0.1.40-alpha: a peak picked in the Horizon view has a "View from here" button that shows the sky from its top, and the Horizon switch opens at the place selected on the map (a long-pressed point or a search result); the first-run card takes its place among the map's controls instead of covering them; under it, the first pass of a Panorama view (the lens and its names, in the tools only so far). Wave 43, v0.1.39-alpha: the Map | Horizon switch sits in the same bottom-left place in both views; flights can refresh every 2 or 3 minutes, the line under the setting says how long the day's requests last, and a flight's card says how high it is above the ground; "Sky from here" on the long-press card shows another place's sky, with an amber line saying where it is and Back to here. Wave 42: a tapped flight shows a dotted estimate of its path from the origin airport to where the phone first saw it, and a setting draws faint route lines on every flight to compare; a rare crash after turning the phone with flights on fixed. Wave 41: Flights, off until turned on in Settings: live aircraft around the map you are viewing, drawn by kind with trails, call sign and route ("SEA > DEN") where the schedule data fits, a card with altitude, speed, distance and direction; and the same flights as dots in the Horizon view, hollow behind the terrain, with a list closest first (a preliminary v0.1.36-alpha went out first for testing on the phone). Wave 40, v0.1.35-alpha: a Map | Horizon switch on the map, and the Horizon view names the closest peaks first, including one just hidden behind nearer ground. Wave 39: the Horizon view, a square sky plot with buttons to show the peaks on your skyline, today's sun with when it clears and leaves the ridge, and the GPS satellites. Before it, v0.1.33-alpha (wave 38): a GPS status screen with the satellites, the land's skyline from the offline map and a two-minute "Check my GPS" (Healthy, Weak signal or May be a hardware fault). Before it, v0.1.32-alpha (wave 35): Report a problem's diagnostics end in Share and Open GitHub issue, and "Report recent stats" sends a phone's start times, tile store and memory without names or places; the rest was the tools that test each build (retries, a public-area label on every test screenshot, one signing script). Before it, v0.1.31-alpha (wave 34) was tooling, and showed the card's fuel saving on town drives to be overstated (the fix is next); v0.1.30-alpha (wave 33) made drive routes pay for their turns, so a side road reached by two left turns no longer beats the main road, and added a setting that plans drives for least time, for least fuel (an estimate for an average car, with the saving against the least-time route on the card) or quickly, without the turns; v0.1.29-alpha moved kept maps out of the app's cache, added the activity chip and folded the route card's backcountry lines into one Trip details row. Tested on emulators, and from wave 36 the sweep also runs on a real phone over wireless debugging (`tools/sweep.ps1 -Phone`), a debug build installed beside the release app without touching it.**
a release will carry can be built from source today (below). Expect rough edges.

## Features

**Terrain**
- Elevation read straight from public cloud files: USGS 3DEP (10 m, and 1 m lidar where flown), the national models
  of Switzerland, Austria, Norway, Canada and New Zealand, and Copernicus GLO-30 (the rest of the world, 30 m). All
  converted to one vertical datum (EGM2008) and blended with feathered seams, so source edges do not show.
- Hillshade (single or multi-directional), slope shading (avalanche slope angles or plain steepness), contours with readable intervals
  per zoom, index lines and labels in feet or metres.

**Map**
- OpenStreetMap trails, roads, water, glaciers, peaks with elevations, huts and place names, from an outdoors
  profile built with Planetiler, or from OpenFreeMap tiles anywhere in the world.
- Region packs are standard [PMTiles](https://github.com/protomaps/PMTiles) archives (elevation and vectors) that
  other PMTiles tools can open.

**Android app** (Compose + MapLibre Native)
- **Works with no signal.** Download a country, an area you draw or the circle around a place, at the detail you
  choose; hillshade, contours, place search and routes then run on the phone. No server is needed: the phone reads the
  public sources itself, or your own server when you set one. With a server set, downloaded areas keep themselves up
  to date under a daily data limit.
- **Routes** on foot, by bike, by car or in a straight line, planned on the phone. Hike and bike times come from your
  own tracks once there are enough of them; drives go for least time or least fuel; the card adds steep ground, water
  along the way and the best time to start.
- **Navigation** with turn directions (spoken if you like), an off-route alert with a reroute button, and a turn-back
  time worked out from the sunset and your pace.
- **While you move:** a bar with elevation, climb, speed, course and pressure; while a track records, a warning when
  the pressure falls fast; on foot, a position estimated from the barometer and the trails when GPS is poor.
- **Tracks:** recording with the screen off, waypoints, elevation profiles, GPX import and export, a folder of GPX files
  kept up to date, a list of the summits you reached, and a report or a map sheet to print.
- **The land around you:** the Horizon view (the whole sky on a round plot: the skyline with peaks and towns by name,
  water, the sun's path, satellites), the Panorama (the same land through a lens you steer by hand or by pointing the
  phone, over the live camera if you like) and a List of what is in view, from where you stand or from a place and a
  height you pick.
- **Flights** around you on the map and in those views, with their route where it is known (off by default; needs a
  connection).
- Map options: hillshade style and strength, slope shading, sun and shade at an hour you choose, contour interval and
  label density, layers, night mode.
- Sync of tracks, waypoints and settings between devices: through a file, an always-on server, or directly with
  another phone on the same Wi-Fi or anywhere through the server relay (an end-to-end encrypted 16-character code or QR), with a deterministic merge.
- One universal APK on the release page, updated from inside the app; a local build also writes a smaller one per CPU
  type.

**Server and desktop**
- `devtool serve --live` renders any place on earth on demand in the browser and builds packs for a box.
- A standalone server (config file, pack catalog, token, Dockerfile) that the phone browses, downloads from and
  syncs with.
- A command-line tool (`devtool`) that renders PNGs, inspects PMTiles and vector tiles, plans routes and runs a
  sync simulator, all printing JSON.

**Tested by machines**: everything is driven through JSON-speaking tools and a debug server in the app. The tests, with
golden images for rendering, run on every push; the world tour (the public places tagged `world` in `areas.json`), a
browser tour and a device tour on an emulator run in the sweeps before releases. See [CONTRIBUTING.md](CONTRIBUTING.md).

## Try it

Requires JDK 21 and Git. On Windows use `gradlew` in place of `./gradlew`. Downloaded data is cached in `cache/`
and output goes to `out/`.

### Desktop: render and browse

```
./gradlew check                                        # build and run all tests
./gradlew :devtool:run --args="render --area rainier"  # out/rainier-best-z13.png and a JSON report
./gradlew :devtool:run --args="areas"                  # the named public areas
./gradlew :devtool:run --args="serve --live --port 8687"
```

Then open http://localhost:8687/ for the live viewer: pan anywhere, and the elevation and base map are fetched
and rendered on demand (the first view of a new place takes 10 to 30 s; after that it is cached). The panel builds
a pack of the visible box. All commands: `./gradlew :devtool:run --args="--help"`, and [docs/reference/devtool-commands.md](docs/reference/devtool-commands.md).

### Server

```
./gradlew :server:installDist
server/build/install/server/bin/server        # 0.0.0.0:8080; --config my-server.json, --print-config
```

It serves live hillshade, contours and base map anywhere, builds and hosts region packs, lists them in a catalog
and is the always-on sync peer for phones. Configuration, Docker, TLS behind a reverse proxy, the token and the
limits: [docs/SERVER.md](docs/SERVER.md).

### Phone

Needs the Android SDK (`powershell -ExecutionPolicy Bypass -File tools\android-sdk.ps1` installs one on Windows
without admin rights and writes `local.properties`).

```
./gradlew :androidApp:assembleDebug        # androidApp/build/outputs/apk/debug/androidApp-debug.apk
./gradlew :androidApp:assembleRelease      # one APK per CPU type in androidApp/build/outputs/apk/release/
```

**On a real phone.** During alpha the release page offers one file, the universal APK, which runs on every phone; a local build also writes one APK per CPU type (`androidApp-arm64-v8a-release.apk` fits almost every phone made since 2017). Install it: copy it over and open it (allow installs from that app), or `adb install`. The
first start has no map yet and says so, with ways to get one, all in the app:

- **No server: straight from the public sources.** With no server set the phone reads the elevation data itself
  (Copernicus worldwide, USGS 3DEP in the US, the Swiss, Austrian, Norwegian, Canadian and New Zealand national
  models) and the map from OpenFreeMap, and draws hillshade and contours on the phone. "Show the map around me" goes
  to your location; "Download the map around me" saves a 16 km box as a pack on the phone, which then works with no
  network. It works on any network, mobile data included: a first view of a new place downloads tens of megabytes
  and takes about a minute, and the per-session limit in Settings › Sources (300 MB by default) is the brake; mobile
  data can be turned off for it there. Glyphs and map icons come with the app.
- **Set your server, then download.** Run the server on a computer at home (above), open Settings › Sources on the
  phone, type its address, for example `http://192.168.1.20:8080` (the computer's address on your Wi-Fi), tap Save
  and Test: Test shows how many packs the server has. Then "Download the map around me" (your location; the server
  builds the pack) or "Choose from server" (its catalog). Plain `http://` works only for home-network addresses
  (10.x, 172.16-31.x, 192.168.x, 169.254.x, `.local` names); a server reachable from the internet needs `https://`
  (TLS in front of it: docs/SERVER.md).
- **Import.** Copy `<name>-dem.pmtiles` (and `<name>-outdoors.pmtiles`, the trails and names) to the
  phone, tap "Import" and pick both.
- **Push from a computer** (developers): `tools\android-release.ps1 -Serial <serial> -Name <pack>` installs the
  release build and pushes `out\<pack>-dem.pmtiles` and its glyphs and sprites; `tools\android-push-pack.ps1` does
  the same for the debug build.

Build offline maps with the live viewer's "Build a map here", the server's `/build`, or `devtool tiles` and `tilebuild`
(see [docs/reference/](docs/reference/README.md)). `tools\android-emu.ps1 -Build` boots a headless emulator, installs the debug app and pushes the
Rainier pack in one step.

## Installing on a phone

- **Get the APK** from the [releases page](https://github.com/jasondorjeshort/dystopo/releases): during alpha there is one file, `dystopo-<version>-universal.apk`. Open it on the phone and allow installs from your browser when asked. New alphas install over old ones and keep your tracks, trips and settings; every build is signed with the same key.
- **"Google doesn't know this publisher" / blocked by Play Protect:** tap *More details*, then *Install anyway*. That is a one-time choice for this app. The durable fix, registering the publisher and signing key with Google's developer verification, is on the owner's list; until then expect the dialog on first install.
- **Updates, in the app:** once a day (and when you tap *Check for updates* in Settings) the app looks at this
  repository's releases, on Wi-Fi or mobile data. When a newer alpha is out it downloads the universal APK, checks it
  against the release's `SHA256SUMS.txt` and checks that it is signed with the same key as the app you have (it refuses
  and says why otherwise), then shows *Update to <version>* on the map and as a notification. *Install* opens
  Android's installer; the first time, Android asks you to allow installs from Dystopo (*Settings*, switch on, back),
  then *Update*. Your tracks, trips, packs and settings stay. *Not now* (or cancelling the installer) skips that
  version until you check by hand. Android never lets a sideloaded app update itself silently, so the one tap is the
  minimum.
- **Updates, without the app's check:** [Obtainium](https://github.com/ImranR98/Obtainium) works too: add this
  repository, turn on *include pre-releases*, and filter the asset name on `universal`. Or download the new APK from
  the releases page and open it; it installs over the old one.
- **Map data:** first launch offers *Show the map around me* and *Download the map around me* (any network, no server
  needed), a server under Settings › Sources, or importing pack files.

## Documentation

- [docs/PLANNING.md](docs/PLANNING.md): design, decisions and the development log with measurements.
- [docs/TASKS.md](docs/TASKS.md): the task board.
- [docs/SERVER.md](docs/SERVER.md): running the server.
- [CLAUDE.md](CLAUDE.md): the rules for the coding agents that build most of Dystopo; every command, route and setup step is in [docs/reference/](docs/reference/README.md), the decisions in [docs/design/decisions/](docs/design/decisions/README.md).
- [CONTRIBUTING.md](CONTRIBUTING.md): how work is done here, privacy and licence rules.
- [CHANGELOG.md](CHANGELOG.md): what has been merged.

## Licence

- **Code**: GNU General Public License v3 ([LICENSE](LICENSE)). The project may also offer other terms later
  (for example an app-store exception); that is why its own dependencies are kept permissive.
- **Dependencies**: all permissively licensed (Apache-2.0, MIT, BSD, EPL and similar), enforced by the build;
  the build-side OSM tool may use LGPL libraries. Full list with versions: [NOTICES.md](NOTICES.md).
- **Map data keeps its sources' licences**: OpenStreetMap data is ODbL 1.0 (© OpenStreetMap contributors), so
  vector packs built from it are ODbL too; USGS 3DEP is public domain; Copernicus DEM is free with attribution;
  swissALTI3D is free with the source named (swisstopo). Every pack and rendered image records its sources, and
  the app shows the credits for what is on screen. Details: [NOTICES.md](NOTICES.md) and
  [docs/PLANNING.md › Licensing](docs/PLANNING.md#licensing).
- Text in rendered images uses Noto Sans (SIL Open Font License 1.1).

Screenshots: the browser views come from `tools/demo-check.py` against `devtool serve --live`, the phone views
from the app's debug server on an emulator. All show public places.
