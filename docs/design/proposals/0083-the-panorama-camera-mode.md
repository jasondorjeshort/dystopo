# 0083. The Panorama's camera mode, cut into passes

Date: 2026-12-11
Status: under review

## Question

How the phone's camera comes to stand behind the Panorama's drawing, and in what order it is built. The owner asked for the mode on 2026-12-02 and again on 2026-12-04 ("the camera mode with an overlay of the pano on top of the actual camera, in pano view"), chose "a proposal first" on 2026-12-10 and named the first pass high priority the same day (`docs/ideas/2026-12-02-panorama-camera-mode-with-a-take-picture-button.md`). ADR 0064 item 3 already fixes the shape: the camera is an option of Follow the phone, a backdrop and a field of view to match, no new view. Three things are open: what delivers the camera's image (the dependency the mode leans on), how the drawing is matched to it, and the cut into passes with what proves each. In ten years the camera should still be one backdrop behind the one lens, replaceable without touching the scene, the labels or the correction rule; the drawing knows a field of view and a heading correction and nothing about camera sessions.

Two records change with the ADR this becomes. ADR 0064 item 3 holds the camera "until the measurement pass of the horizon-match idea has numbers": the owner's answer of 2026-12-10 lifts that for passes 1 to 3 here, and the hold stays on pass 4 only. ADR 0064's consequence "its permission stays out of the app until then" was already untrue: the QR scanner (T57) declares and asks the camera permission.

## Constraints that matter here

- Platforms: Android now (minSdk 26, compileSdk 35), iOS later: the field-of-view arithmetic and the correction rule are pure Kotlin in `shared`; the session code is `androidApp`'s. Licensing: permissive only (`.claude/rules/dependencies-and-sources.md`, `licenseCheck` in `./gradlew check`). Offline first: nothing here uses a network. Agent-drivable: every pass has a debug route and a frame. The design goals (ADR 0025) are not touched: no cache, download or transport is added.
- **CameraX is already in the app**: `androidx.camera:camera-camera2`, `camera-lifecycle` and `camera-view` at 1.4.2 (`androidApp/build.gradle.kts`, T57), used by `app/share/QrScanner.kt` (a `PreviewView` in an `AndroidView`, `Preview` plus `ImageAnalysis`, the permission asked at opening). The build file says 1.4.x is the newest line that compiles against API 35.
- **The lens is a pinhole** (`LensView`: `focalPx = width / 2 / tan(fov / 2)`), so the match is one number: the field of view across the plot's width for the frame as shown. `PanoramaAim` takes 10 to 100 degrees.
- **Follow the phone exists** (T329 to T331): the attitude from the rotation vector, a heading correction by a drag along the level line ("Compass adjusted N° east", Reset, never kept between sessions; tilt and roll from gravity, never corrected), the weak-compass line (`CompassHint`), the screen kept on while following.
- **No silent work** (ADR 0071): the camera runs only while the Panorama is on screen, following, with the backdrop on; Home unbinds it.
- **Three Plans meet here**: the zoom-to-camera-arc button (`docs/ideas/2026-12-05-panorama-zoom-to-the-cameras-field-of-view.md`: the reader of the lens characteristics, "should land first"), the picture button (`docs/ideas/2026-12-04-a-picture-button-on-every-view-to-the-gallery-and-clipboard.md`: the shared capture primitive), the crest lines (`docs/ideas/2026-12-04-ridge-lines-vanish-where-two-ridges-share-a-shade.md`: what the overlay keeps over a photo).
- "Camera" already means the map's camera in the debug surface (`GET /camera`, `POST /camera/heading`); the Panorama's block is named `backdrop` to keep the two apart.
- No other product names in user-visible text; a picture's place is private by default (the shared-map-picture idea's rule: no place in the file's metadata).

## Prior art

From the read-only survey of 2026-12-11 (wave 57; ADR 0039 and ADR 0044; public pages only, nothing installed). Rows resting on search summaries or store text, not a fetched maker's page, are marked (s).

- **The camera is a mode of the one panorama, one button away** (PeakFinder's manual [1]; PeakVisor's store page, where the camera is the default screen [3]); this is ADR 0064.
- **Every app admits compass error and corrects by dragging the drawing onto a known landmark** (a peak or the sun), shows that a correction stands and lets the user cancel it: PeakFinder [1][2 (s)], PeakVisor before its automatic fix [4][5 (s)], two sun and sky apps [10][11]. The figure eight is referred to in help text and left to the system; it is not an app feature anywhere read.
- **Outliers.** PeakVisor replaced the drag with an automatic correction from the visible mountains (it claims well under 1 degree; no independent test) [4]: the horizon-match idea as a product, the long-term target. Google's Live View matches the camera to street imagery because a city compass can be wrong by up to 180 degrees [13]; it needs a network and imagery. One iOS app burns labels into the photo at capture [9]; the others label afterwards.
- **The picture**: a shutter that writes a photo; names are added at export in PeakFinder [1] and in PeakVisor's photo flow (drag to align, tap a name to hide it, save) [6].
- **Layers over the camera are a user choice** with names always available: PeakVisor has shaded, silhouettes only and labels only [3][6]; PeakFinder toggles the silhouettes [1].
- **Compass error to absorb**: about 5 degrees for a phone magnetometer [4]; field studies up to 30 [18]; "many tens of degrees" near metal [11]; "a few degrees" even calibrated [10]. One pixel on a 1080 px view 65 degrees across is about 0.06 degrees, so any residual shows.
- **Technical.** CameraX sits on Camera2 and is the recommended route for new apps; Preview, ImageCapture and ImageAnalysis bind together in one call; `Camera2CameraInfo` reads the characteristics and `Camera2Interop` writes capture requests (both experimental opt-ins) [14]. A Compose viewfinder (`CameraXViewfinder`) exists [15]. The field of view per axis is 2 * atan(size / (2 * focal length)) from `SENSOR_INFO_PHYSICAL_SIZE` and `LENS_INFO_AVAILABLE_FOCAL_LENGTHS`; the shown frame is narrower (the active array inside the pixel array, then the crop to the stream's aspect); any key may be null [16][17]. A CameraX thread reports a zoom ratio just under 1 switching the lens on one phone with the EXIF focal length not following [16]; a claim that 20 to 30 percent of makers report wrong angles is secondary and unverified [16 (s)]. Conclusion carried here: compute a first guess from the characteristics and let one measurement against a known skyline override it, stored per camera.
- **Not established**: both skyline apps' permission wording and field-of-view source; PeakLens, the iOS peak apps, ViewRanger Skyline, FATMAP and Gaia; any open-source AR internals.

Sources: [1] peakfinder.com/mobile/manual; [2] peakfinder.com/support and /mobile/compass; [3] the PeakVisor App Store page; [4] peakvisor.com/en/news/most-precise-compass.html; [5] peakvisor.com/tutorial; [6] peakvisor.com/en/news/identify_mountains_in_photos.html; [9] an App Store listing; [10] getviewpoint.app/faq; [11] photoephemeris.com/en/help/tpe-for-ios/using-ar-in-tpe; [13] research.google/blog/using-global-localization-to-improve-navigation; [14] developer.android.com/media/camera/camerax and /architecture; [15] developer.android.com/jetpack/androidx/releases/camera-viewfinder; [16] the camerax-developers thread gQUeQh2DCHU and a Stack Overflow answer; [17] developer.android.com/reference/android/hardware/camera2/CameraCharacteristics; [18] two papers on magnetometer calibration.

## What was read and worked out for this proposal

- **Licence, read from the published POMs** (2026-12-11): `camera-core`, `camera-camera2`, `camera-lifecycle`, `camera-view` and `camera-video` 1.4.2 declare "The Apache Software License, Version 2.0"; `camera-core` also declares a BSD licence for the libyuv code it bundles. The app's last licence report already lists them as permissive. `camera-compose` 1.7.0 (the newest on Google's Maven that day) declares Apache-2.0 and depends on Compose `ui` and `foundation` 1.11.2, the Kotlin standard library 2.2.20, `viewfinder-compose`, `viewfinder-core` and `kotlinx-coroutines-guava`; the app is on the Compose BOM 2025.05.01 and Kotlin 2.2.0.
- **The full-window frame is narrow when upright.** A main camera about 70 degrees across its long side on a 4:3 sensor is about 55 across its short side. Filling a 9:20 window upright keeps the long side and crops the short side to six tenths: about 35 degrees across. On its side the window shows the full 70 across and about 35 up and down. So the camera view upright is nearer the Panorama zoomed in than its opening of 60; the numbers are arithmetic on typical values, to be replaced by the phone's.
- **Nothing of the three Plans above is built yet** (no reader of the lens characteristics, no gallery save, no crest-line rule in the tree at 342fa835).

## Options

### A. CameraX Preview under the Compose overlay (the libraries already here)

A backdrop composable beside `PanoramaPlot`: a `PreviewView` in an `AndroidView` under the plot's canvas, a `Preview` use case bound to the activity's lifecycle with the back camera, as `QrScanner.kt` does today; the plot stops painting its sky and ground and draws the camera look (below). The field of view comes from a pure function in `shared` (sensor size, focal length, active and pixel arrays, the stream's aspect, the window's aspect and which side is across) fed by `CameraManager.getCameraCharacteristics` for the bound camera's id; it sets `PanoramaAim`'s field of view while the backdrop is on. Pass 2 adds `ImageCapture` to the same binding inside one view port, so the saved crop is the preview's. Pass 4 adds `ImageAnalysis`, which the QR scanner already uses.

- Constraints: no new artifact and no version change (A1). Pure parts in `shared`; the binder is about one file. Lifecycle binding gives ADR 0071's rule for free (bound only while the composable is in the tree and the activity is started). Agent-drivable through `PreviewView.getBitmap()` and a screen capture.
- Variant A2, the Compose viewfinder (`camera-compose`): no `AndroidView`, but it moves CameraX to 1.7.0 and with it Compose, the Kotlin standard library and, by the build file's note, the compile SDK. That is a toolchain move for one composable; A1 loses nothing the passes need. A2 is taken when the app moves to that Compose line for its own reasons.
- Cost: pass 1 as sized below. Risks: a `SurfaceView` under Compose is the well-trodden path, but frame capture for the debug route must be checked in both of `PreviewView`'s modes; the characteristics may be wrong or null (a fallback of 65 degrees across the long side and the override of pass 3); per-frame crop and focal length are behind an experimental interop if ever needed.
- Settings (ADR 0044): the backdrop's on or off is a per-device value, not synced (the permission and the lens are this phone's), off by default, remembered; what the overlay keeps over the camera is a synced setting because practice splits (below); the field-of-view override is a per-camera calibration with Reset, not a preference and not a settings row. Not settings: the back camera, the permission flow, the drag correction (one practice).
- Who else: the recommended route for new Android apps [14]; this app's own scanner.
- Exit cost: the backdrop composable and the binder are rewritten for Camera2 (option B) or another library; the `shared` arithmetic, the routes, the look and the correction stay. No data migrates (the override is two numbers per camera).
- Moving parts: one more bound use case; one per-device key, one synced key; a `backdrop` block on `GET /panorama`.

Dependency checklist (`dependency.md`; CameraX, which the app now leans on beyond one scanner):
1. Camera sessions, surfaces, rotation and aspect handling across devices, with its table of device quirks: not under a page.
2. Apache-2.0 (`camera-core` also BSD for libyuv), read from the POMs; on this project's allowed list. ADR 0001 is the base's record and is not in this repository; Apache-2.0 is compatible with GPL-3.0 and not with GPL-2.0-only.
3. 1.7.0 the newest on Google's Maven on 2026-12-11; the app holds 1.4.2. Open issues and response time: unknown.
4. Google's AndroidX camera team; head count unknown.
5. Already in the closure (five `androidx.camera` artifacts among the 118 of the app's licence report); A1 adds none; A2 adds four and moves Compose and Kotlin.
6. No: its tests live in AndroidX. Our use is exercised on the emulator's camera through the routes.
7. It reads no input from outside the phone: frames from the device's own camera; pass 1 decodes none.
8. Nobody today; the ADR should name the release's dependency read as the watcher.
9. Option B, about three files; see Exit cost.
10. The backdrop goes black or absent and `GET /panorama` `backdrop.error` says why; the drawn Panorama returns with one tap or by itself. `/share/scan` loses its frames.

### B. Camera2 directly

The app owns the `CameraDevice`, the capture session, a `TextureView` or `SurfaceView`, the transform for rotation and aspect, the reopen after an error or a second app taking the camera, and the still capture. It chooses the physical camera and the stream size itself and reads each frame's crop region and focal length from the capture result, so the field of view is exact per frame without an experimental interop.

- Constraints: platform API only, so no licence or version question; but CameraX stays in the app for the scanner unless that is rewritten too, so no dependency leaves. The pure parts are the same as A's. Agent-drivable the same way.
- Cost: several hundred lines of session and transform code where A has tens, and the device-specific failures CameraX exists to absorb land on a project whose only real phone is the owner's; an emulator shows none of them. Pass 1 would grow by about one task, pass 2 by half of one.
- Settings: as A. Who else: older camera apps and those needing manual control; not the survey's concern.
- Exit cost: low toward A (delete the session code, bind a use case). Moving parts: the session state machine, the surface transform, the reopen rules; no new dependency.

### C. No live preview: a captured still under the overlay

The mode takes one photo (the system camera through an intent, or a picked picture) and shows it frozen under the drawing; the user drags the drawing onto the land, as PeakVisor's photo flow does [6]. No continuous camera, little battery, a steady frame that is far easier to align than a shaking live view, and the picture is the product.

- Constraints: no session code at all. But the system camera runs outside the app, so the phone's attitude at the shutter is not known and every picture starts from a hand alignment in bearing, tilt, roll and field of view (EXIF gives the focal length, rarely a bearing). An app that declares the camera permission must hold it to launch the capture intent, so the permission flow is not avoided. It is `docs/ideas/2026-11-21-peak-names-for-your-old-photos.md` more than what the owner asked for twice: the drawing over the live camera, turning with the phone.
- Settings: none beyond the look. Exit cost: nothing lost; its screen becomes the frozen state of A. Moving parts: an intent or a picker, an EXIF read, a four-way manual alignment.
- Kept from it: a **frozen frame** inside A. Pass 2's shutter and pass 3's alignment both hold the frame with the attitude it was taken at, so the drag is made on a still.

### The overlay's look over the camera (with A or B)

The owner, 2026-12-04: over the camera the overlay may drop the shading and keep crest lines and names. Proposed: while the backdrop is on, the plot paints no sky, no ground fill and no depth tint; it draws the skylines' lines at the swept ranges (the layered skylines the scene already holds, until the crest-line rule of the ridge-lines Plan lands and replaces them), each a dark line with a light casing so it reads over sky and rock alike; names on their plates, the triangles, the tape, the target's arrow; the sun, satellites, flights and roads as the Layers panel has them. Colours are fixed for contrast, not taken from the day or night theme. A synced setting "Over the camera": Names only, Names and crest lines (default), Names and shaded land (the tints at part opacity); practice splits three ways [3][6]. The zoom buttons and the pinch are off while the backdrop is on in pass 1 (the lens is the camera's at 1x; a zoom ratio can switch lenses [16]); Follow's drag stays the heading correction. Framing: the camera fills the window (cropped, about 35 degrees across upright) against fitting the whole frame with the drawing running on past its edges; fill is proposed, as every app read does. The toggle: a "Camera" button beside "Follow phone", shown only while following and only on a phone with a back camera. Permission: asked at the first switch-on with one sentence before the system dialog ("Dystopo uses the camera to show the view behind the names. Nothing leaves the phone."); refused, the toggle returns to off and the Panorama is as today; refused for good, one line with a button to the system's settings; never asked again unprompted.

## The passes (A; sizes in the board's units, about one implementer task each unit)

| Pass | What | Size | Verified by |
|---|---|---|---|
| 0 | The lens reader and the zoom-to-camera button: the zoom-to-arc idea's own Plan, unchanged, landing first. If it has not landed, pass 1 carries the reader and grows by a third. | 1.0 (its own Plan) | Its Plan: unit tests on the arc function, a route reporting the arc per camera and axis. |
| 1 | Live preview under the overlay: the Camera button, the permission flow, the bound Preview, the field of view fed to the aim for the frame as shown (upright and on its side), the camera look, the unbinding on leaving Follow, the view or the screen. | 1.5 | `GET /panorama` `backdrop`: `on`, `permission` (`granted`, `denied`, `blocked`, `unasked`), `bound`, `cameraId`, `frames`, `streamPx`, `viewPx`, `fovDeg` (sensor, stream and shown, per axis), `source` (`characteristics`, `fallback`, `override`), `error`; `POST /panorama?backdrop=camera\|none\|<file>` (a still in place of the camera) and `fov=`. A `tools/android-ui.py` step `panorama-camera`: frames of the dialog, refused, granted upright and sideways, and after Home (`bound` false). Unit tests in `shared` on the crop arithmetic. |
| 2 | Take picture with labels: `ImageCapture` in the same view port, the attitude and correction taken at the exposure, the overlay drawn again at the picture's size by the picture button's helper, saved to the gallery and the clipboard as that Plan says; the frozen frame shown until dismissed. After the picture-button Plan (1.0, its own). | 1.0 | A route that fires the shutter and reports the saved URI, size, the aim used and the names drawn; the PNG viewed. |
| 3 | Alignment on a known peak and the per-device field of view: freeze, drag a name onto its peak (the heading correction, as now), a pinch on the frozen frame widens or narrows the match (an override stored per camera id and stream aspect, with Reset); the pass first measures on the owner's phone whether a tilt correction is needed before adding one (wave 46 fixed tilt to gravity). | 1.5 | `backdrop.fovDeg.source` `override` and the stored value; with a rendered still as the backdrop, a drag and a pinch that bring a peak's mark onto its place within a stated number of px; frames. |
| 4 | Horizon-match correction: `ImageAnalysis` finds the sky's edge, the skyline's slide gives a heading correction offered as the drag's is ("Compass adjusted N° east", cancellable). Still held by the horizon idea's measurement pass and sized again by the proposal that idea's Answer asks for. | 1.0 measurement, then about 2.0 | The devtool scoring command of that idea; a route taking a frame file and reporting the correction and its score. |
| 5 | The figure eight, a hint only: the weak-compass line exists; add a line in the alignment state that says to move the phone in a figure eight and that reports when the sensor's own accuracy status improves. Android offers no call that runs a calibration, and detecting the wave itself adds nothing the status does not say. | 0.3 | `POST /panorama?compassStatus=` (exists) and the line's text in `GET /panorama`; a frame. |

**What an emulator can show.** Its back camera is a made-up scene (a room or a moving pattern), so it proves: the dialog and both refusals (`adb shell pm grant` and `revoke`), that frames arrive under the drawing (the `frames` count rising, camera pixels beneath the names in a screen capture), binding and unbinding by the lifecycle, the rotation upright and sideways, the reported characteristics (made-up values) through the arithmetic, and the shutter's file. If the virtual scene turns with the emulator's virtual sensors, a known turn compares the scene's shift in px with the tape's, which checks the field-of-view match against the emulator's own claim. The still backdrop closes most of the rest: a `devtool panorama` render of Paradise or of Mount Rainier's summit pushed as the backdrop at a known field of view must sit under the camera look's lines to the pixel, and the same file misdeclared exercises pass 3. **What only a phone shows:** whether the characteristics are right, the residual error after the drag, steadiness, heat and battery; these go to the owner's list with each release, at a public place.

## Recommendation

**Option A1: CameraX's Preview in the `PreviewView` the app already ships, under the Compose plot, the field of view computed in `shared` from the camera's characteristics with a per-camera override, built in the passes above.** It adds no dependency and no version change, the lifecycle binding is ADR 0071's rule, the scanner proves the path on this app, and the parts that would outlive a change of camera library (the arithmetic, the look, the correction, the routes) are kept apart from the one file that binds it. B buys per-frame exactness the passes do not yet need at about one and a half tasks and the device quirks; C is not the mode the owner asked for and survives as the frozen frame. ADR 0064's prediction holds: a backdrop and a field-of-view match on the Panorama screen, no new view.

The technical choice is the coordinator's after the critic. **What humans see and touch waits on the owner** (the `proposal` skill's rule): the look over the camera and its three-way setting with its default, fill against fit, the Camera button's place and word, the zoom controls off in the mode, the permission sentence and the refusal lines, and whether a saved picture also keeps a copy without names. Each has a proposed answer above; pass 1 is not launched on them until the owner has answered or has said to build and show (ADR 0031).

First step: pass 0 (the zoom-to-arc Plan) with the crop arithmetic included, since pass 1 reads its output.

## What would change this recommendation

- `PreviewView` cannot give the debug route a frame, or draws above the Compose canvas on some path: then A2 or a `TextureView` of our own (B's surface, A's binder).
- On the owner's phone the characteristics give a field of view more than about 3 degrees off the measured one at 1x and the override cannot hold it (a lens switch behind the logical camera): then B for the physical camera and the per-frame crop.
- The app moves to the newer Compose line anyway: then A2 at that move.
- Pass 1 on a real phone shows the names cannot be brought within about a degree of their peaks by the drag: ADR 0064's own reversal (item 3 goes), and C's frozen picture becomes the mode.
- The owner wants the picture without a live view first: C as pass 1, A after.

## Claims to verify

- CameraX's licence: Apache-2.0 for the five 1.4.2 artifacts and BSD beside it on `camera-core` (the `.pom` files under `~/.gradle/caches/modules-2/files-2.1/androidx.camera/`, and `androidApp/build/reports/licenses/licenses.json`); `camera-compose` 1.7.0 Apache-2.0 with the dependencies listed (`dl.google.com/android/maven2/androidx/camera/camera-compose/1.7.0/camera-compose-1.7.0.pom`). Read from the POMs, not from a `LICENSE` file of the source tree.
- "1.4.x is the newest line that compiles against API 35" is the build file's comment, not re-tested; which compile SDK 1.7.0 asks for was not read.
- `PreviewView.getBitmap()` returns the frame in both implementation modes, and a Compose canvas over it composes correctly in a screen capture (AndroidX reference; the scanner shows the second on this app).
- Reading `SENSOR_INFO_PHYSICAL_SIZE`, `LENS_INFO_AVAILABLE_FOCAL_LENGTHS` and the array sizes needs no camera permission (`CameraCharacteristics.getKeysNeedingPermission` on a device; the zoom-to-arc idea leaves it open).
- `ImageCapture` and `Preview` in one `UseCaseGroup` with a `ViewPort` save the crop the preview shows, at 1.4.2 [14].
- An app that declares the camera permission needs it granted to launch the capture intent (the `MediaStore.ACTION_IMAGE_CAPTURE` reference); it bears on C only.
- The emulator's back camera: which scene this project's AVD has (`hw.camera.back` in its `config.ini`), whether it turns with the virtual sensors and whether its reported characteristics agree with what it renders. General knowledge here, read from no page.
- Revoking a permission over adb ends the app's process (so the refusal step restarts the app).
- Android has no public call that starts a compass calibration (the survey's general knowledge; the `SensorManager` reference).
- The field-of-view arithmetic of "What was read and worked out" uses typical values; the idea's "65 to 75 degrees across the long side" is itself unmeasured.
- The survey's rows marked (s), and its gaps, as listed under Prior art.

## Critic's objections and responses

(none yet)
