# 0083. The Panorama's camera mode: CameraX behind the drawing, the camera's whole frame, built in passes

Date: 2026-12-11
Status: accepted (open points 1 and 2 go to the owner before pass 1; items 4, 8 and 9 before passes 2 and 3)

Record: proposal `../proposals/0083-the-panorama-camera-mode.md` (revised on the critic's 12 objections; its section
"The owner's answers (2026-12-11)" is binding) and `../proposals/0083-critic-review.md`; tables in the sibling
`0083-passes-and-debug-surface.md`. The proposal keeps the prior art, the dependency checklist and the open claims.

## Context

The owner asked twice for the phone's camera behind the Panorama's drawing (2026-12-02, 2026-12-04), chose "a
proposal first" on 2026-12-10 and named the first pass high priority. ADR 0064 item 3 fixes the shape: an option of
Follow the phone, a backdrop and a field of view to match, no new view. Open were what delivers the image, how the
drawing is matched to it, and the order of building.

Read for the proposal and by the critic, from published metadata, not built: CameraX is in the app at 1.4.2 for the
QR scanner (T57); its artifacts declare Apache-2.0 (`camera-core` also BSD); the AAR metadata says `minCompileSdk=35`
at 1.5.3 and 36 from 1.6, so 1.5.3 is the newest line for the app's compile SDK 35 and the build file's comment
("1.4.x is the newest line") is wrong. The critic upheld the option at about 85 percent and found that lifecycle
binding alone does not give ADR 0071's rule (T470's Settings covers a Panorama that stays composed and started; the
scanner's `unbindAll()` is shared), that the first reversal test could not fail, and that the box and the centre of
the match were unspecified. All twelve objections are answered in the proposal.

Two sentences of ADR 0064 change, and nothing else of it: item 3's "not built until the measurement pass ... has
numbers" is lifted for passes 1 to 3 by the owner's answer of 2026-12-10 and stays on pass 4; the consequence "its
permission stays out of the app until then" was already untrue (the scanner asks it). ADR 0064's last prediction
holds: a backdrop and a field-of-view match on the Panorama screen, no new view.

## Decision

1. **The library: CameraX at 1.5.3, in the `PreviewView` the app already uses.** Step 0a moves `camera-camera2`,
   `camera-lifecycle` and `camera-view` from 1.4.2 to 1.5.3 and corrects the build file's comment; no artifact is
   added by name and **`camera-compose` is not added** (it fits the toolchain, but offers no frame to the debug route
   or the freeze; `PreviewView` has `getBitmap()`). If the build refuses 1.5.3, the mode stays on 1.4.2, which has
   everything passes 1 to 3 use, and this record takes a dated line saying so. Camera2 directly and a still from the
   system camera are rejected (the proposal's options B and C; C's fair form, the frozen frame, is in pass 1).
2. **One camera owner for the app**, used by the backdrop and the scanner: each binds and unbinds its own use cases,
   never `unbindAll()`. The backdrop is bound only while all of these hold (ADR 0071): following, the backdrop on,
   the Panorama the top view (nothing of Settings, Share, Storage, the scanner or a first-run card over it), the
   activity started. `bound` is read from the provider (`isBound`), not from a flag. The one experimental opt-in
   (`Camera2CameraInfo`, for the bound camera's id and characteristics) stays in the binder file.
3. **The field of view is computed in `shared`**, a pure function, from sources in this order of trust: the override
   (pass 3, per camera id and stream aspect, with Reset), `LENS_INTRINSIC_CALIBRATION` where the phone offers it, the
   camera's characteristics (sensor size, focal length, active and pixel arrays), last a fallback of 65 degrees
   across the long side, said on screen in the frozen state. The result sets the lens while the backdrop is on; the
   drawing knows a field of view, where the image's centre is, the heading correction and that a live image stands
   behind it (the attitude filter's rest and lag become parameters), and nothing about camera sessions.
4. **The framing is the owner's item 2 answer** (next section): the whole frame of the main camera at 1x, fitted in
   the plot's own box, black where the shapes differ; the drawing's field of view is the camera's.
5. **The debug surface**: a `backdrop` block on `GET /panorama` (named so because "camera" is the map's camera
   there) and `POST /panorama?backdrop=camera|none|<file>`, which puts **a still in place of the camera** for
   emulators; the fields and parameters are in `0083-passes-and-debug-surface.md`.
6. **The owner's other answers (2026-12-11).** Item 1: names and crest lines, no fills, no setting (the layered
   skylines' lines until the crest-line rule lands; dark lines with a light casing, colours fixed for contrast);
   pass 1b stays an offer. Item 3 (not asked; built and shown, ADR 0031): black. Item 5: the Camera button, an item
   of the lower right column under Follow phone in `PanoramaOverlays.kt`, is shown **only while following**. Item 6
   (not asked): the zoom buttons and the "1x" item leave the column and the pinch does nothing while the camera is
   on. Item 7, the sentence before the system dialog: "Dystopo uses the camera to show the view behind the names. The
   view stays on this phone unless you save or share a picture." The permission is asked at the first switch-on
   through one helper shared with the scanner (a stored "asked" flag, the state re-read on resume); refused once,
   the toggle returns to off and a later tap asks again; refused for good, one line with a button to the system's
   settings. The backdrop's on or off is a per-device value, off by default, remembered, not synced.
7. **The passes, in this series**: 0a (CameraX 1.5.3, size 0.3), 0 (the "1x" button, its own Plan, 1.0), 1 (live
   preview with the freeze, 1.8, after T470 and 0a, not waiting on pass 0), 1b (the look as a setting, 0.5, an
   offer), 2 (take picture with labels, 1.0), 3 (alignment and the override, 1.5), 4 (horizon match, held), 5 (the
   figure-eight hint, 0.3). The table, with the acceptance figures on the owner's phone (2 degrees after pass 1,
   1 degree after pass 3), is in `0083-passes-and-debug-surface.md`.

Deferred, each with what revives it: the Compose viewfinder (when it offers a frame read and a view port, or
`PreviewView` is deprecated or fails a trigger below); pass 1b (the owner, after pass 1); camera zoom, cropping the
image (the owner asks; it changes item 6); pass 4 (its measurement pass); a newer CameraX line (the app's move to
compile SDK 36). The release's dependency read watches CameraX.

## The owner's item 2 answer, and what it changes

The question offered fill (cropped, about 35 degrees across upright) or fit. The owner took neither as asked: "We
want this to show just as the zoomed-out camera would, covering the whole screen (no cropped) but at whatever zoom
that enforces." The coordinator's reading, which this record builds on: **the camera's whole frame at its widest
zoom, as the phone's own camera shows it at 1x, not cropped to the plot's box; the drawing's field of view is set by
the camera's, not by the zoom controls; where the frame's shape and the screen's differ, the strips are black**
(item 3's answer). Against the proposal's text:
- **Fill is no longer the default; there is no fill.** The image is fitted whole in the plot's box and centred
  (`PreviewView`'s fit, not its fill), on the stream of the sensor's own aspect, the main camera at zoom ratio 1.
  The image's centre stays the box's centre, so the critic's objection 4 is still met; `previewPx` is the fitted
  rectangle and reports it.
- **The 35-degree figure goes.** With the proposal's typical values (70 degrees on the long side of a 4:3 frame, 55
  on the short), upright the frame fills the box's width and about six tenths of its height: about **55 degrees
  across**, 70 up and down, black above and below. On its side it fills the height and about six tenths of the
  width: 70 across, 55 up and down, black left and right. Typical values, replaced by the phone's.
- **The lens is defined on the image's rectangle, not on the box**: the focal length in px is the image's width over
  twice the tangent of half the camera's angle across it. The function of item 3 loses its crop to the box's aspect
  (`fovDeg`'s shown equals the stream's; the field stays so a later crop keeps the shape).
- **The saved picture no longer shares a crop with the screen**, because the screen has none: the proposal's 9:20
  strip of about 45 percent of the frame does not arise, and pass 2 needs no view port (`getViewPort()`). Item 4's
  two main options now nearly coincide; it is asked again in new words before pass 2 (open point 4).
- **Unchanged**: item 6 (the owner's "at whatever zoom that enforces" reads the same way), the freeze, the figures
  of passes 1 and 3, the routes, the sizes.

## Open points

Points 1 and 2 were answered by the owner on 2026-12-11, by multiple choice, after this was written: the drawing
runs on over the black strips (1), and the lens is the main camera at 1x (2); a pass for the ultra-wide lens was not
asked for. Pass 1 builds the strips with the drawing running on, at `PanoramaAim`'s limit where the box needs it.
1. **Does the drawing run on over the black strips, or stop at the image's edge?** The proposal's fit option said
   "the drawing running on past its edges"; the owner's answer names neither. Run on: names, lines and the tape over
   black, and on its side the box then spans about 99 degrees for a 70-degree camera (more for a wider one), at or
   past the 100 degrees `PanoramaAim` takes. Stop: the plot is clipped to the image and the tape with it. The
   registration is the same either way (the lens is the image's).
2. **"The zoomed-out camera": 1x, or the phone's widest lens?** The reading is the main camera at 1x. If the owner
   means the lowest zoom the phone offers, that is on many phones another physical lens behind the same camera (the
   proposal's source on a ratio under 1), with its own characteristics, more distortion than a pinhole lens draws,
   and an override per lens: more than pass 1 as sized.
3. **"Covering the whole screen" and "no cropped" cannot both hold** where the shapes differ; the reading keeps the
   whole frame. Every way to cover more is a crop (a taller stream, fill, the image under the bars). Pass 1's report
   shows the frames upright and on its side with the share of the box the image takes; the owner adjusts (ADR 0031).
4. **Items 4, 8 and 9**, asked before their passes: the saved picture's frame (in new words: whether it carries
   anything beyond the sensor's frame with names across it), a copy without names, the second alignment gesture.
5. Facts only a build, an emulator or the phone settle: the proposal's "Claims to verify".

## Consequences

- The camera is one backdrop behind the one lens: the `shared` arithmetic, the look, the correction and the routes
  outlive a change of camera library; the camera owner and the binder are the two files that would be rewritten.
- Costs: the app leans on CameraX beyond one scanner and on one experimental API; it sits two minor lines behind the
  newest until compile SDK 36; one more artifact in the closure (`featurecombinationquery`; `jspecify` if new); a
  second backdrop implementation (the still), the frozen-frame state, a fixed palette, a per-device key, the shared
  "asked" flag, and from pass 3 the override store.
- Fitting the whole frame leaves about four tenths of the plot's box black on a tall phone, both ways up; that is
  the price of "no cropped", shown to the owner in pass 1 (open point 3).
- The mode's central claim, names on peaks in a live image, is a number only the owner's phone gives; pass 2 waits
  for the first one. An emulator proves binding, permission, rotation and the arithmetic, not registration.

We would change this record when:
- `PreviewView` cannot give the route or the freeze a frame, or draws above the Compose canvas: a `TextureView` of
  our own under the same binder, or the Compose viewfinder if it has gained a frame.
- On the phone the characteristics are more than about 3 degrees off the measured field of view at 1x and the
  override cannot hold it (a lens switch behind the logical camera): Camera2 for the physical camera.
- **The reversal**: with one name dragged onto its peak in a frozen frame at a public summit, another named peak is
  more than 2 degrees off, or the figure does not hold after a quarter turn: pass 3 moves before pass 2. If pass
  3's override cannot bring it within 1 degree, ADR 0064's own reversal applies (its item 3 goes) and the frozen
  picture aligned by hand becomes the mode.
- No setting of the filter's rest and lag keeps the names on a turning or resting image within the bound: the
  drawing takes the attitude at each frame's timestamp, a pass of its own.
- The owner wants the picture without a live view first: the still as pass 1, the live view after.
- Prediction, check when pass 1 is merged: `androidx.camera` is imported by the camera owner, the binder and the
  scanner only, and `PanoramaScene.build` and `HorizonLabels.place` took no camera argument.
- Prediction, check after the first phone session with the backdrop: the computed field of view is within 3 degrees
  of the measured one at 1x.
- Prediction, check after pass 1's phone session, and again after pass 3's: with one name dragged on, the other
  named peaks in a frozen frame are within 2 degrees after pass 1 and within 1 degree after pass 3.
