# 0083, specification: the passes and the debug surface of the Panorama's camera mode

Date: 2026-12-11
Status: accepted (a specification under `0083-the-panoramas-camera-mode-in-passes.md`, which decides; this file
holds its tables)

Record: the pass table and the routes of proposal `../proposals/0083-the-panorama-camera-mode.md`, read with the
owner's item 2 answer as the ADR states it (the whole frame fitted, no fill, no view port). The proposal keeps the
full "Verified by" text of each pass.

## The passes

Sizes in the board's units, about one implementer task each unit.

| Pass | What | Size |
|---|---|---|
| 0a | CameraX to 1.5.3; `licenseCheck`, the licence report and notices; the scanner re-checked. Needs no answer. | 0.3 |
| 0 | The "1x" zoom-to-camera-arc button (its own Plan). Pass 1 does not wait on it: whichever launches first writes the lens reader and the arc function in `shared`. | 1.0 (0.7 after pass 1) |
| 1 | Live preview under the overlay, after T470 and 0a: the emulator probe (written to `docs/reference/android-emulator.md`), the camera owner with the scanner moved onto it, the permission helper, the Camera item, the bound Preview, the field of view upright and on its side, the one look, the freeze (a tap holds the frame and the raw attitude of that instant), the filter's parameters, the unbinding. Acceptance on the owner's phone at a public summit: freeze, drag one name onto its peak, the largest offset of the other named peaks in the frame, again after a quarter turn; bound 2 degrees. | 1.8 (1.5 after pass 0) |
| 1b | The look as a synced three-way setting, only if the owner takes it after seeing pass 1. | 0.5 |
| 2 | Take picture with labels: `ImageCapture` in the same binding, the raw attitude nearest the image's timestamp (the source reported), the overlay drawn again at the picture's size, the target rotation set on every display rotation, the gallery and clipboard as the picture-button Plan says, no place in the file's metadata. After that Plan, after pass 1's figure from the phone, and after items 4 and 8. | 1.0 |
| 3 | Alignment on known peaks and the per-camera override; first measures whether a tilt correction is needed. After item 9. Moves before pass 2 if pass 1's figure is over its bound. Bound on the phone: 1 degree. | 1.5 |
| 4 | Horizon-match correction (`ImageAnalysis`). Still held by the measurement pass of `docs/ideas/2026-11-02-horizon-match-fix-from-the-camera.md`, then its own proposal. | 1.0, then about 2.0 |
| 5 | The figure eight as a hint line that reports when the sensor's own accuracy status improves. | 0.3 |


The overlay files are edited in series (`PanoramaOverlays.kt`, its test, `PanoramaScreen.kt`, `PanoramaRoutes.kt`,
`tools/a11y-baseline.json`): T470, then pass 0 and pass 1 as they launch, then the picture button.

Pass 1's tool step (`tools/android-ui.py`, `panorama-camera`) takes frames of the sentence and the dialog, refused
once, refused for good, granted upright and on its side, frozen, Settings opened over the Panorama (`bound` false)
and closed (`bound` true), the scanner opened and closed over it, and after Home (`bound` false). Unit tests in
`shared` cover the fit and centre arithmetic and the order of sources; `PanoramaOverlaysTest` runs with the backdrop
on. If the probe finds that the emulator's camera delivers no frames, the still is the only automated proof of pass
1, the frames of binding come from the phone, and the pass reports that before it goes on.

## The debug surface

`GET /panorama` gains a `backdrop` block:

| Field | What |
|---|---|
| `on` | The per-device value. |
| `permission` | `granted`, `denied`, `blocked` or `unasked`. |
| `bound` | The provider's `isBound` for the backdrop's use case, never a flag. |
| `cameraId`, `frames`, `frozen` | The bound camera, the count of frames arrived, whether a frame is held. |
| `streamPx`, `viewPx`, `previewPx` | The stream's size, the plot's box and the image's fitted rectangle, each with its `centrePx`, so a difference of centres shows. |
| `fovDeg` | Sensor, stream and shown, per axis (shown equals the stream's while the frame is fitted whole). |
| `source` | `intrinsics`, `characteristics`, `fallback` or `override`. |
| `filter` | The attitude filter's rest and lag in force. |
| `error` | Why the backdrop is absent; for a blocked permission it names `adb shell pm grant`. |

`POST /panorama` gains `backdrop=camera|none|<file>` (a still in place of the camera), `backdropFov=` (the match's
own parameter, since `fov=` already sets the aim), `freeze=`, `filterRest=` and `filterLagMs=`. While the backdrop
is on, `fov=`, `zoom=` and `pinch=` answer 409 with the reason.

The still is the emulator's proof: a `devtool panorama` render of Paradise or of Mount Rainier's summit pushed as
the backdrop at a known field of view must sit under the camera look's lines to the pixel, and the same file
misdeclared exercises pass 3. It is drawn through the app's own scaling, so it checks the lens and the box, not
`PreviewView`'s transform; that is checked by the emulator's turn test where the probe allows it, and by the
phone's frozen frame.
