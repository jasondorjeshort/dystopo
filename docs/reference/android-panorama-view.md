---
verified: 2026-12-19
source: observed on an API 35 emulator at Paradise and at Mount Rainier's summit in the Rainier pack (T326, T327, T330, T331, T344, T351, T468, T469, T497, T514, T515, T529)
---

# The Panorama view

The third view of the switch ("Map | Horizon | Panorama | List"; ADR 0064, its Plan built in three passes, waves 44 to 46,
the idea file deleted with the third): the land's skyline one way, as through a lens, beside the Horizon view's round
plot of the whole sky, steered by a drag or by the phone itself (Follow phone, below). Code: `app/panorama/` (the
screen, the plot, the terrain and sweeps, Follow, the routes), the scene, the aim and the phone's attitude in
`shared/.../horizon/` (`PanoramaScene`, `PanoramaAim`, `PanoramaSweep`, `LayeredSkyline`, `LensView`, `PhoneAttitude`,
`AttitudeFilter`, `OffView`'s `HeadingCorrection`; devtool `panorama` draws the same scene, `devtool-commands.md`).
Debug routes: `android-debug-routes.md` (Panorama view). The choices it is built by are wave 45's (a) to (j) and wave
46's (a) to (j) in `docs/tasks/` (the waves' records) and `docs/TASKS.md` while a wave is open.

## Opening, the place and the switch

- **The switch** (`app/controls/ViewSwitch.kt`, `android-horizon-view.md` › The switch): from the map, "Panorama" opens
  the view at the map's selection by the same call as "Horizon" (`ViewSwitch.openAtSelection`: an open long-press card,
  else a search result's marker, else the fix); between the sky views (Horizon, Panorama, List) the view keeps the place
  it stands on and a picked peak; "Map" closes any. The pure rule is `HorizonPlace.switchAction` and `switched` (`SkyView`).
- **One open state** (choice i): `HorizonUi.open` is true for either sky view and `HorizonUi.view` says which; the
  Panorama's own state (the aim) is `PanoramaUi`'s. "Sky from here", "View from here" and "Back to here" are the Horizon
  view's and act on the same point; Back lets go of a pick, then a chosen point, then closes (`SkyViewEffects`).
- **The aim at opening** (choice c; T426: read again after the display turns, The screen › Wide when held sideways; an opening is the segment from the map or from the Horizon view, or from the List
  when the List was not opened from the Panorama (T344: `SkyList.keepsAim`); a "View from here" hop and "Back to here"
  keep the aim, and so does a return from the List opened from the Panorama): 60 degrees across the plot's width, the tilt that puts the level line two thirds
  down, and the bearing by `HorizonPlace.openingBearing`: toward a picked peak, else at the fix the compass heading (the
  compass starts at the opening; its first reading within 1.5 s is taken once unless the user has steered), else north.
  `GET /panorama` `aim.opening` says which (`peak`, `heading`, `heading-late`, `north`). On an emulator the rotation
  vector reads the magnetic north, so at Paradise the heading is about 14.5 degrees true (the declination) when it comes
  in time; `POST /camera/heading?deg=` sets a simulated one.

## The screen

- **Layout** (T351, step one's second half of the owner's Answer of 2026-11-22; the survey's layout, ADR 0067): the plot
  is the whole window inside the system bars and the cutout, upright and on its side (411 by 842 dp upright and 866 by
  363 dp on its side on the API 35 Pixel 6 emulator), the view switch over its lower left; the system bars stay (the
  strip under the status bar carries the sky). There is no pane. `GET /panorama` `overlays.plotIsWindow` and
  `drawn.plotDp` = `drawn.windowDp` say so. (Before T351: the plot at most 45 percent of the window's height upright,
  the pane under it or at its right.)
- **Wide when held sideways** (T426; the owner, 2026-12-02: the Panorama usable on its side with auto-rotate off;
  `app/panorama/PanoramaOrientation.kt`): while the Panorama is on screen the activity asks for the sensor's orientation
  (`SCREEN_ORIENTATION_SENSOR`), the rotation lock not consulted, so held sideways either way the view is wide with its
  labels upright, and held upright it stays upright as before. Leaving it (Map, Horizon, List, Back, closing) puts back
  the request the activity had (none), so the map and the other views keep the system's rotation. Sensor landscape (wide
  even held upright) was tried first and left: held upright it drew the view on its side to the user, and the heading
  sensor then took in the phone's side edge (about 45 degrees off). The activity handles the change itself
  (`configChanges`), so nothing is lost; Follow's attitude and the heading sensor take the display's rotation. A turn of
  the display while the view is open after an opening on the compass (`heading`, `heading-late`, or `north` at the fix
  for want of a reading) and before any steering takes the compass again once it settles (at least 1 s, then until two
  readings 300 ms apart agree within 0.3 degrees, at most 6 s more; `aim.opening` `heading-rotated`): the reading at the
  opening came while the display was still upright. On the emulator held sideways at Paradise: opened at 59.6 degrees,
  then 15.4 about 5 s after the turn (the compass at rest reads 14.6). No setting (ADR 0044: one practice asked for).
  `GET /panorama` `orientation` (`holding`, `requested`, `previous`, `displayRotationDeg`).
- **The overlays** (T351; `shared/.../horizon/PanoramaOverlays.kt`, the pure rule, and `PanoramaOverlaysTest`; hosted by
  `app/panorama/PanoramaLens.kt`'s `LensOverlays`): each overlay is a box placed by one rule; the towns' and the
  flights' names keep off every box (the edge arrow's included: T331's follow-up), the peaks' names no longer do (T514,
  The names below: they pass under the overlays). The tape along the top; at the upper right "Layers"
  and the Settings gear at its right (the gear alone above it when the two do not fit in one row); at the upper left a column of the place line with
  "Back to here" (at a chosen point only; at the fix the lens shows no place line, the plot's spoken label still starts
  with it), a picked peak's line with "View from here" and the weak-compass line, beside the upper right buttons while
  280 dp is left there, else under them across the width (a plate that would run into a lower one goes under the upper
  right buttons when it fits there, else wraps left of the lower right column, T622); at the lower right the zoom buttons, "1x" at Zoom in's left (T500), and "Follow phone" above them (lifted above
  the switch when the switch reaches under them, as on a 360 dp phone at font 2.0); at the lower left the compass
  correction's line and then the flights' credit, in the band beside the switch while each fits there whole, else
  stacked above it; the edge arrow at its edge point, else the nearest place clear of every box (a move along its edge
  counting a third of one across). The waiting line ("Reading the terrain...") and a flight's card stand in the free band
  between the upper and the lower overlays. Each plate is asked its size for the width it may take (its intrinsic
  size), so text wraps at large fonts and nothing is cut. The rule promises no overlap at font 1.0 on any window and at
  font 2.0 on a Pixel 6's window but for everything at once on its side (a chosen point's line, a pick, the weak-compass
  line and a correction together are taller than 363 dp); a smaller window at 2.0 can still crowd. `GET /panorama`
  `overlays` (`boxes` by key in the Compose root, `overlap`, `free`).
- **Layers** (T351; the survey: the layers behind one control): the button opens a panel under it at the right (at most
  360 dp wide): the heading "Panorama view" with its help, then "Show:" with the Horizon view's toggles (Satellites,
  Peaks, Sun, and Flights while Flight tracking is on; the same synced settings; at a chosen point Satellites and
  Flights disabled with the sentence why). A tap outside the panel, Back (before the target's step) or "Layers" again
  closes it; the lens does not turn while it is open. `POST /panorama?layers=1|0`; `GET /panorama` `layersOpen`,
  `layersPx`. **What the lens no longer shows without a tap:** the heading "Panorama view" and its help, the layer
  toggles (behind Layers) and, at the fix, the "Your location" line.
- **No list button** (T622, the owner; T344 had put a "List view" button beside "Layers"): the switch's "List" is the
  way into the List. No Close button.
- **The List view** (T344; `app/skylist/`, the owner's Answer of 2026-11-22, step one's first half): the switch's fourth
  segment, "List", opens one page for the same place and moment: the place line and
  "List view" with its help (they stay), a picked peak's line, then a list that scrolls: "Show:" with the Horizon view's
  toggles (Satellites, Peaks, Sun, and Flights while Flight tracking is on: the same synced settings; at a chosen point
  Satellites and Flights disabled with the Horizon view's sentence), the terrain line, then the Flights, Peaks (its count
  says the view range), Sun and Satellites sections in the Horizon view's order (`SkyList.PARTS`; `SkyListTest` holds the
  List to the pane's parts). Its data is the Panorama's (`PanoramaData`, the steps the plot last asked for). A tap on a
  peak's row, on the sun's "Now ..." line while it is up or on a satellite's row shows the Panorama turned to it (the
  target's rule below; a second tap on the List's row does not let it go); a flight's row opens its card over the list.
  The list's viewport ends above the switch. Back is the sky views' ladder (a picked flight, a picked peak, a chosen
  point, then the view closes). After Satellites the page leaves room for the viewshed's places to go (not built). Debug:
  `GET /skylist`, `POST /skylist?open=1|row=` (`android-debug-routes.md`).
- **The plot** (`PanoramaPlot.kt`) draws T324's scene: the skylines at 3, 10 and 30 km and the view range far to near,
  each tinted from the style's tokens between the paper's line tone and the hillshade's shadow (night by the map's night
  colours), the sky from the paper's light at the level to a cool tone overhead, the level line dashed, the bearing tape
  on a plate along the top, the candidates' small triangles and the names of the place's layout (T514, The names below;
  T437: each triangle's base on its mark, and a peak in sight marked on the drawn skyline as the Horizon view marks
  it, `Viewshed.snapMarks`, against the view range's skyline at the finest step swept; `android-horizon-view.md` › the
  peaks; the skylines' march refines each crest it stepped over, `RayMarch.refine`; T468: a shared top goes to the peak
  standing at the ground's distance, a peak behind the ridge is hidden, no mark stands above the drawn line, and a leader
  line starts at its triangle's tip; T469: at a chosen point every skyline stands under T397's summit rule, as the Horizon
  view does, `HorizonPlace.summitRule`, and the observer's own feature is no peak in view; `GET /panorama` `work.observer`) (the plot writes `HorizonUi.namedKeys`, so the list's rows bold the names drawn), each on a plate of the card's
  colour with a thin edge (a pale plate with no edge read as a blob lying over a ridge), a hollow triangle an outline
  only. A tap on a name picks its peak.
  While nothing is ready a line stands in the plot (the reason, "Reading the terrain..." while the terrain is read, then
  "Working out the skyline...": T340).
- **Steering** (choice d): a horizontal drag turns without end, a vertical drag tilts (45 degrees below the level to
  straight up), a pinch and the "Zoom in" and "Zoom out" buttons (48 dp, `PanoramaScene.zoomButtons`) zoom from 100 to 10
  degrees, and "1x" (T500, below) zooms to the camera's arc, all through `PanoramaAim`. T514: the peaks' names need no
  hold through a gesture (a frame only filters the layout); the towns' and the flights' keep their offsets during a drag
  or a pinch and are placed again when it ends (choice g). The plot's node says "Panorama from: <place line>; Facing <compass> <bearing>°,
  <field of view>° across; Peaks: ..." and carries four actions: Turn left and Turn right (half the field of view), Look
  up and Look down (10 degrees).

## The names (T514)

The peaks' names stand fixed against the terrain: made once per place, a frame only shows them (the idea of 2026-12-02,
the finding `docs/findings/2026-12-07-sky-view-names-churn-on-pan-and-a-stable-rule.md`, Been et al.'s active ranges).
Code: `shared/.../horizon/SkyNames.kt` (`SkyNamesTest`), `PeakRim`'s candidates, the place's layout in
`PanoramaData.names`; devtool `sky-names` replays it (`devtool-commands.md`).

- **Once per place, on the view's worker** (`dystopo-panorama`), over the whole circle: the candidates held with a margin
  (in at 60 m hidden, kept to 90 m), an absolute score (apparent relief at slant distance, prominence, clearance, slant
  distance) kept within 0.4 of the last, the dominant kept unless beaten by 20 m, then a greedy pass in the last layout's
  order gives each name a fixed place round its mark (today's six: four steps above with a leader, the two sides) and the
  least zoom from which it clears every earlier name and mark (a 1 dp margin between plates, a 12 dp gap to earlier marks) in local
  angles (bearing across times the cosine of the angle up, the angle up), held 4 degrees by 1 minus the cosine of the
  bearing apart for the lens's bend. Made again on a finer step's peaks, the online names landing, a new place (the
  map's epoch, the range, the fix past the pacing threshold), the level or the plot's width; each run takes the last
  layout's state (at the fix the state of the place drawn before is carried; a chosen point starts afresh). A name the
  last layout had no room for stays out while its score holds (not on the turning round plot); one it had stays a quarter past the narrowest view.
- **A frame only filters**: a name shows once the field of view is narrow enough (its least zoom) and its plate, its
  triangle or its leader meets the view (T529: its mark may be past the edge, so a name slides off the edge with its
  triangle instead of vanishing whole as the triangle crosses it; the owner, 2026-12-19, no pinning to the edge; behind
  the viewer it is gone), at a fixed offset from its mark: no collision test per frame and no hold through a gesture, so a turn, a drag, a
  zoom or the phone's attitude moves no name against its mark. Names are clipped by the view's sides and pass under the
  tape, the buttons and the plates (the owner, 2026-12-08); the towns' and the flights' names still keep off them and are
  placed around the fixed peak names. A picked peak is drawn on top, at its layout place, else at the first place clear of
  its own mark (it may overlap another name; the collision margin is the layout's 1 dp). Before the place's first layout
  lands (a few to a hundred milliseconds) the marks stand unnamed. The names are drawn 12 dp, so the font scale changes
  neither the names nor the layout.
- **Levels** (a layout parameter; T515 puts it on the synced setting `skyPeakNames`, Normal by default, one key with the
  Horizon view: the row "Peak names" in Settings › Navigation and tracking under Panorama steering, and "Peak names: Fewer |
  Normal | More" under the toggles in the Layers panel, tags `peakNames.<level>`, muted while Peaks is off with its reason on
  a tap, `peakNamesReason`; a change lays the place's names out once, `names.layouts` up by one): Fewer shows Normal's names with a score of 4 or more
  and the dominant; More lays out a second pass after Normal's that may move a Normal name to a stacked place (two more
  steps up, side rows one and two up) where it shows from a wider view, and adds names Normal had no room for there. The
  levels nest on every frame by construction (`SkyNamesTest`).
- **Roll**: the layout is unrolled; rolled, the names keep their places and stay upright, and may overlap (devtool
  `sky-names` counts them).
- `GET /panorama` `names` (`level`, `layouts`, `layoutMs`, `layout`, `shown`: `android-debug-routes.md`). The
  `features-sky` step `sky-names` drives it.

## The other layers, the target and the edge arrow (T327)

- **The layers through the lens** (`PanoramaLayers.kt`), drawn as the round plot draws them but where they fall (nothing
  sits on a rim; a mark below the level line stays where it is): the Sun's day path solid in view and dashed behind the
  terrain, its hour dots and labels, the sun now while it is up (`SkyPlot.kt`'s `sunMark`); the satellites' marks and
  numbers (`satelliteMark`); the flights' tails, dots, rings and names (`HorizonScreen.kt`'s `drawFlightLayer` through a
  projection) and the feed's credit in the plot's lower left. The order, bottom up: the ground, the sun, the satellites,
  the flights, the peaks' marks and names, the tape. The flights' names are the second pass of `placeLayers` against the
  peaks' names as placed (kept off their boxes, marks and leaders; the closest not forced), so no peak name moves for a
  flight's; during a drag, a pinch or a turn they keep their offsets. T419: the towns and cities
  (`android-horizon-view.md` › Towns and cities) are a pass between, `HorizonLabels.placeAround` against the scene's
  peak names (`placeTownNames`; at most six, none forced, held during a gesture), their squares and italic names on the
  card's plate; the flights then keep off the towns' names too. The holds are the Horizon view's:
  the GNSS while Satellites draws, the flights' poller (owner `horizon`) while Flights draws, neither at a chosen point,
  both let go when the view closes (`SkyViewEffects`).
- **One target** (`PanoramaTarget.kt`, the pure rule `PanoramaTargets.next`): a tap on a row (a peak, the sun's "Now ..."
  line while the sun is up, a flight, a satellite) or on a name or mark on the plot makes it the target and turns the
  view to it by `PanoramaAim.turnTo` (the shorter way round; the tilt only when it would be off the view), over 300 ms
  with the names held, at once when the system's animations are off. A peak's pick and a flight's card are the target as
  picked; a pick kept across the switch is the target at the opening; the newest choice wins. Back lets go of a sun or
  satellite target first, then a flight, then a peak (then the chosen point, then the view closes); the pick's ×, the
  card's Close, a second tap on the row or a tap on empty plot let it go. A target below the tilt's limit turns the view
  to its bearing at -45 degrees and its arrow reads "down".
- **The edge arrow**: while the target is off the view, a plate at the edge `OffView` gives (6 dp inside, under the
  tape, off the zoom buttons' corner) with the arrow and its line ("Mount Rainier, 40° left"), at least 48 dp tall, its
  spoken label the line; a tap turns the view to the target. It goes when the target is in view or let go.

## Follow phone (T330, T331; wave 46's choices (a) to (j))

- **The setting** `panoramaSteering` (`drag`, the default, or `follow`; synced; ADR 0044: the apps split): the row
  "Panorama steering" under Sky range in Settings › Navigation and tracking ("Drag" and "Follow phone"; help
  `settings.panoramaSteering`), and the plot's third button "Follow phone" above the zoom buttons (48 dp, right-aligned
  with them, a switch drawn filled in the link colour when on; names keep off its box, the edge arrow off the corner the
  three stand in). On a phone with no attitude sensor the button is absent, the row's line says the view turns by
  dragging, and a synced `follow` acts as Drag there (`PanoramaSteering.follows`) without changing the setting.
- **The source** (`app/nav/NavDevice.kt` `AttitudeSensor`, held through `controls/Heading.setAttitudeWanted`): the
  rotation vector at 20 ms, else the geomagnetic rotation vector; only while the view is open in Follow and the app is
  in the foreground. In Follow the heading sensor's hold that Drag's opening takes is dropped (`SkyViewHolds.compass`).
  Android hands over the values and the display's rotation; `PanoramaFollow` turns them through `PhoneAttitude.quat`,
  `AttitudeFilter.step`, `PhoneAttitude.axes` and `turned` by the app's declination (`Compass`) into the aim
  (`PanoramaAim.follow`, the bearing held near the poles by the aim before). A simulated attitude from the debug route
  goes the same way. On the API 35 emulator the sensor is `rotationVector`, delivered at 50 Hz, status 3, with no
  noise: held upright at Paradise it reads facing 14.6° true (magnetic north plus the declination).
- **Resting** (choice c): while the filter rests the aim is not written, so the scene is not rebuilt and the names stay
  placed; while it moves each name keeps its offset from its mark (as in a drag) and they are placed again when it
  rests. The screen is kept on while following (the Compose view's `keepScreenOn`) and no longer.
- **What changes in Follow**: the lens rolls and looks anywhere (T329); names, tape labels, hour labels and the three
  buttons stay upright; the sky's gradient runs straight up the sky at a roll. The plot's spoken label reads "Panorama
  from: <place line>; Following the phone; Facing <compass> <bearing>°, <tilt>, <field of view>° across" (tilt "12° up",
  "5° down" or "level"), and the four turn and look actions are absent. A pinch and the zoom buttons change the field of
  view only (a pinch's drift corrects nothing). A row's or a name's tap sets the target and turns nothing; the edge arrow
  says which way to turn the phone, by the screen's axes (`OffView.of(..., follow = true)`: "Mount Rainier, 40° left",
  also "up" and "down"), and is a sign there: no edge and no tap, its line still its spoken label (`arrow.clickable`
  false). Back's ladder is Drag's.
- **The heading correction** (T331, choice (f); `PanoramaCorrection` is its pure rule): a one-finger drag in Follow
  turns the drawing about the vertical by the finger's travel along the drawn level line (`HeadingCorrection.dragDeg`,
  the travel within the touch slop included), so a name follows the finger; the travel across the line does nothing.
  The names are held during the drag and placed after it. The correction is degrees added to the phone's true bearing
  (positive east) with the declination (`PanoramaFollow.axesOf`), and a change turns the drawn aim at once, resting or
  not. While one stands, a plate at the lower left (T351: beside the switch when it fits there whole, else above it;
  sized for the widest line, wrapping as it needs, clear of the buttons' column; its box given to the scene's names and
  to the arrow, the overlays' rule) reads `HeadingCorrection.line` ("Compass adjusted 4° east",
  "Compass adjusted 0°" when it comes back to none) with "Reset" (48 dp). The plot's node carries "Adjust compass left"
  and "Adjust compass right" (a degree each, left the view's bearing less) in place of Drag's four actions. A zoom, a
  pinch and a target keep it; Reset, leaving Follow and closing the view drop it; it is never kept between sessions.
- **The weak-compass line** (T331, choice (h); `CompassHint`): while following, the attitude sensor's own accuracy
  status at 1 (low) or 0 (unreliable) for over 2 s shows "Compass needs calibrating: move the phone in a figure 8" on a
  plate in the lens's upper left column (T351; before, under the plot); a better status or leaving Follow takes it away at once,
  and the view never refuses to draw. The API 35 emulator's sensor reports 3 (high), so the line never shows there
  without `POST /panorama?compassStatus=`.
- **The opening in Follow** (choice (j)) is the phone's attitude at once (`aim.opening` `attitude`); Drag's opening stands
  only when no sample came in 1.5 s, and the first sample replaces it. **Leaving Follow** (choice (e)): the roll goes to
  zero and the tilt to Drag's limits at once (`PanoramaAim.toDrag`); the bearing and the field of view stay.
- **The strip under the status bar** (T331, T326's note) carries the plot's sky on upward (`skyBrush` moved down by
  the strip's height) instead of blank paper.
- **Measured on the emulator** (wave 46, T330's and T331's reports; software rendering, first values for the real
  phone): a simulated quarter turn reaches 90 percent in 173 to 197 ms; under a 0.2 degree jitter the drawn attitude's
  spread is 0.15 of the samples' and the view rests; a steady 30 °/s turn with the Sun, Satellites, Flights and Peaks
  on draws 40 to 70 frames a second, each scene build at most 6 to 8 ms and each draw pass at most 11 ms (the opening's
  first frames included), inside a 16.7 ms frame. The layers' text paints and the hours' calendar are made once per
  plot (`LensPaints`), not per frame.
- **A drag measured** (T331): at Paradise, facing 20 degrees off Mount Rainier, a 300 px swipe right to left moved its
  mark 301 px with the finger and set 18.4 degrees east (the angle at the centre 17.95); at roll 30 the same swipe set
  16.05 (its travel along the slanted line 15.7) and the mark moved along the line; Reset put every name back to the px.

## The camera behind the Panorama (T497; ADR 0083 pass 1)

- **The switch**: "Camera" (48 dp, a switch drawn filled in the link colour when on, `panoramaCamera` test tag) stands
  under Follow phone, only while the view follows the phone. Its state is a per-device key (`panoramaCamera`, off by
  default, never synced, no Settings row). While it is on the zoom buttons leave the column (Camera moves to its foot,
  Follow phone above it) and a pinch does nothing: the camera fixes the field of view.
- **The permission** (`app/camera/CameraPermission.kt`): never asked, the first tap shows a plate in the lens's upper left
  column, "Dystopo uses the camera to show the view behind the names. The view stays on this phone unless you save or
  share a picture." with "Continue" (the system's dialog) and "Not now". Refused, the switch returns to off. Refused for
  good (the system no longer asks), a tap shows "Camera access is off for Dystopo. You can turn it on in the phone's
  settings." with "Open settings" (the app's page in the system's settings) and "Not now".
- **The picture** (`app/camera/CameraBackdrop.kt`, the owner `CameraOwner.kt`): CameraX `Preview` into a `PreviewView`,
  FIT_CENTER, the whole frame fitted in the plot's box, no crop, black strips where it does not fill. Bound only while
  the switch is on, the view follows the phone, the Panorama is the top view (not Settings, the QR scanner, Share,
  Storage, Sync status, Packs or the glance over it) and the activity is started (ADR 0071); each use case is bound and
  unbound by itself (the QR scanner too, never `unbindAll`). The stream's aspect follows the box (4:3 or 16:9).
- **The lens on the picture** (`shared/.../horizon/CameraLens.kt`): the field of view is, in order, a debug override,
  the lens intrinsics (focal length in pixels), the characteristics (focal length, sensor size, pixel and active array,
  the stream's crop), else 65 degrees across the long side. The box's field of view is the image's angle across scaled
  by the box's width over the image's width (`boxFovDeg`), so the lens maps the image rectangle exactly onto the
  picture; on its side the box is wider than the image and spans more (82 degrees for the emulator's 52; the aim takes
  up to 140, `PanoramaAim.CAMERA_MAX_FOV_DEG`). The drawing runs on over the black strips.
- **The camera look**: no sky, no ground fills; each ridge's crest is a dark line (1.5 dp) on a white casing (3.5 dp),
  far to near; names, marks, the tape and the layers as before; the strip under the status bar is black.
- **The freeze**: a tap on the plot away from a name holds the frame (the last picture drawn over the live one) and the
  phone's raw attitude, so the lines stay put on it; the plate reads "Frozen: tap the view to go live." (with "Field of
  view assumed N° across." when the angle is the fallback). Another tap lets it go; the heading correction is kept.
- **The filter**: `AttitudeFilter.Params` carries the rest and the lag (the defaults T330 measured);
  `POST /panorama?filterRest=&filterLagMs=` sets them for tuning on a phone.
- **Measured on the emulator** (T497; the emulated camera, 51.7 by 40.0 degrees): upright the image fills 0.65 of the
  1080 by 2209 px box (1080 by 1440 px, centred), the box 40.0 degrees across; on its side 0.56 of the box (1272 by
  954 px in 2272 by 954), the box 81.8 degrees across.

## "1x": the camera's arc (T500; ADR 0083 pass 0)

- **The button**: "1x" (48 dp square, drawn as the zoom buttons, `panoramaOneX` test tag, spoken "1x, zoom to the
  camera's view") stands at Zoom in's left, a button's margin apart (`PanoramaOverlays` `ONE_X`; the column's height
  unchanged), in Drag and in Follow, and leaves with the zoom buttons while the camera is on (ADR 0083 item 6).
- **What it does** (`PanoramaOneX`, `shared/.../horizon/CameraLens.kt` `arc`): the field of view becomes the main camera's
  angle across the display as the phone is held now, about the plot's centre (a pinch's change: in Drag the direction at
  the centre stays; in Follow only the field of view changes), held to the zoom's 10 to 100 degrees. The main camera is
  the first back camera the camera manager lists; its stream the sensor's own aspect (4:3, or 16:9 for a sensor that
  wide); the axis across the display follows the sensor's orientation against the display's rotation (upright the
  sensor's short side on a phone, on its side the long side); the angles come from the intrinsics, else the
  characteristics, else 65 degrees across the long side. Reading the characteristics opens no camera. The opening stays
  60 degrees; back camera only; no 360 (that needs another projection).
- **Measured on the emulator** (T500; the emulated camera's figures are made up, so these check the arithmetic and the
  button only, a phone's figure is still wanted): camera "1", focal 3.3 mm on a 3.2 by 2.4 mm sensor, orientation 90,
  zoom ratio 1 to 10, no key withheld: upright 39.97 degrees across (51.73 down), on its side 51.73 (16:9: 30.51
  upright). The step `panorama-1x` (features-sky) presses it upright (81.79 to 39.97) and on its side (57.22 to 51.73),
  then checks it is gone with the camera on.

## The terrain, the sweeps and what is kept (choice f)

The terrain is read to the `viewRange` setting on the viewshed's plan (`Viewshed.plan` and `Viewshed.terrain`) through
T340's merged read, the Horizon view's (`android-horizon-view.md`, The screen: the open maps cell by cell, the deepest
first, a coarser one where it ends, T569: in each tile first the copy the map draws it from, a downloaded area's as a map's; then
the online elevation source under the same Mobile data and limit rules, then a map's whole tiles past its box), off the main thread (`PanoramaData`). T425: with no network its names come from the map viewed earlier too and its terrain line says so (`android-horizon-view.md` › Offline, the map viewed earlier). Before T340 it read the offline maps alone, so a
place outside every map said "No elevation data here" while the Horizon view drew the online skyline. While the terrain is
read the plot says "Reading the terrain..." and then "Working out the skyline..."; where there is none it says the Horizon
view's own sentence (no maps and no online source: "No elevation data here (no offline map, no online source), ..."; none
at the point: "No elevation data at this point, ..."), the terrain line says the same and the Peaks section says "No
terrain horizon here, so no peaks on it." instead of waiting. A place kept from before a map opened or closed, or (T569) a
downloaded area was finished, changed (not renamed) or removed, is read again, and so is one lacking cells (or none) once the network comes back. `GET /panorama` `work.terrain`: `text`,
`maps`, `online`, `complete`, `cells`, `missing`, `tiles`, `bytes`, and `network` (the online source gave cells). Then the skylines are swept
round the whole circle at `PanoramaSweep.steps` for the zoom: 1 degree first, then the step fine enough (0.5 at 60
degrees on a 1080 px plot, 0.1 at 10). The scenes of two places are kept (the fix's and one other), each by place within
100 m, range and step; a changed `viewRange` drops the other ranges and sweeps again. The peaks are read once per place
and range at `Viewshed.peakZoom` (`HorizonData.namesZoom`, the Horizon view's) and tested on the farthest skyline, again on
each finer one. T430 (ADR 0077 decision 3): by the Horizon view's rule, the source resolver's purpose: on the ground `names`,
so where no offline map and no area answers the names are read from the online map and kept as an area, "Seen from the
Panorama, 100 km around ..." (`OnlinePeaks.View.PANORAMA`; before T430 the Panorama read no online names), and the map viewed
earlier is asked online too; at the fix aloft (Flying or looking down, 300 m or more above the ground: the Horizon view's
test) `namesAloft`, no online read (ADR 0060's limits). T532: from 300 m above the ground, at the fix or a chosen point, it stands at
the height and reads the Horizon view's 200 km (`android-horizon-view.md` › The Panorama and the List at the height).
`GET /panorama` `work.peaks` adds `purpose`, `rangeM`, `zoom` and `online` (the online read's outcome). The Horizon view
now reads to the same view range (`android-horizon-view.md`, One range, one names rule). The point's elevation is the
viewshed's plan's (its fine band's 15 m cells, z13 at Rainier) where the Horizon view's is the deepest map's (z14): a
kept divergence (T182, T326: the Panorama sweeps the whole circle at several steps, so it shares the viewshed's plan of
cell sizes, which bounds its cost); `GET /agree` reports it with that record. T378: they come from the
open maps and the downloaded areas kept as tiles, in ADR 0066's lookup order, through the Horizon view's read
(`android-horizon-view.md`, Peaks), so the Panorama and the List name the peaks of an area with no map there;
`GET /panorama` `work.peaks.maps` names the area as its Offline maps row does. Measured on a settled
emulator at Paradise, a fresh process: 30 km, 51 tiles, 8.5 MB, 0.53 s, the 1 degree sweep 0.28 s, the 0.5 degree 0.16
s, the first skyline 1.06 s after the tap; 100 km, 54 tiles, 9.0 MB (the pack ends inside the range), 0.63 s, 0.38 s
and 0.20 s, the first skyline 1.27 s; the 0.1 degree sweep at 10 degrees, 534k samples, 0.78 s. Just after a boot the
same terrain read took 70 s. The scene is built on the main thread: a 30-step drag measured 1.5 to 6.5 ms a frame (the
first build of a process 18 to 24 ms).
