---
date: 2026-12-05
kind: feature
related: [2026-10-29-viewshed-and-peak-labels.md, 2026-11-02-horizon-match-fix-from-the-camera.md]
---

# The Panorama's zoom: a button to the camera's field of view, and a wider zoom-out

The owner, 2026-12-05: the Panorama view needs a "zoom to camera size" button. A phone's camera shows
a fixed arc; the Panorama zoomed all the way out shows a good deal more, and perhaps its widest
should be the whole 360 degrees. The button brings it back to a sensible default: what the camera
would show. The caveat: the camera's arc varies by phone and by lens, so it should come from the phone.

Anchor: `shared/.../horizon/PanoramaAim.kt` (`MIN_FOV_DEG` to `MAX_FOV_DEG`, 10 to 100 degrees today,
60 at opening), `PanoramaScene.zoomButtons`, `app/panorama/PanoramaLens.kt` (the zoom buttons and
"Follow phone" at the lower right). Facts: `docs/reference/android-panorama-view.md`, Steering.

**The camera's arc can be read from the phone.** Camera2's `CameraCharacteristics` give the sensor's
physical size (`SENSOR_INFO_PHYSICAL_SIZE`, mm) and the lens's focal lengths
(`LENS_INFO_AVAILABLE_FOCAL_LENGTHS`, mm); across = 2·atan(sensor width / 2f), per axis. Reading
characteristics opens no camera; whether these two keys need the camera permission (some keys do
since API 29, `getKeysNeedingPermission`) is to check on a device. Points that make "the camera's
arc" less than one number:
- Most phones have several back cameras (ultrawide, main, tele) behind one logical camera. The
  camera app's "1x" is the main one; take the back-facing camera with the focal length the system
  lists first, or the logical camera's default zoom of 1.0 (`CONTROL_ZOOM_RATIO_RANGE`, API 30).
- The sensor is usually 4:3; a 16:9 photo or video crops it, so the arc across differs by mode.
- Upright the phone's short side is across, sideways the long side: the button takes the axis that
  matches how the lens is held.
- A main camera is typically about 65 to 75 degrees across its long side, wider than the opening's 60.
- The emulator reports made-up values; a phone measurement settles it.

**Zooming out to 360.** The lens is a pinhole projection (`LensView`: `focalPx = width / 2 /
tan(fov / 2)`, a hard limit of 150 degrees in `LensView.MAX_FOV_DEG`); it stretches badly past about
120 and cannot reach 180. A 360 view needs another projection at wide zooms (cylindrical: bearing
straight across the width), blended from or switched over at some field, and the labels, tape and
layers placed by it. Bigger than the button; it can be its own step.

Agent-testable: a debug route reporting the camera arc read (per camera, per axis, and the source
keys), `GET /panorama`'s field of view after the button.

## Open

- The button's look and place (beside the zoom buttons; an icon or "1x"), and its spoken label.
- Whether the opening's 60 becomes the camera's arc too, or stays and only the button uses it.
- Whether 360 is wanted now, and the projection past the pinhole's range.
- Front camera, or the back only (the back: the Panorama points away from the user).
