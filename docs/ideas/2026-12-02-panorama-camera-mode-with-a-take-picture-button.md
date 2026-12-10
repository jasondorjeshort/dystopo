---
date: 2026-12-02
kind: feature
related: [2026-11-22-fix-the-compass-and-position-from-the-camera-on-the-panorama.md, 2026-11-22-the-panorama-fills-the-screen-and-the-list-becomes-a-fourth-view.md, 2026-11-02-horizon-match-fix-from-the-camera.md]
---

# The Panorama's camera mode: live camera under the overlay, a take-picture button, a wiggle to calibrate

Priority: **high** (the owner, 2026-12-04).

The owner, 2026-12-02: "That pano camera mode ... it's time. Complete with a take-picture button and, perhaps, a wiggle-to-adjust-the-compass calibration to help things line up. More research, probably for an upcoming wave."

Wanted: the camera preview behind the Panorama's overlay (peak names, skyline, shading); a button that saves the picture with the labels; a gesture (waving the phone, as maps apps ask for a figure eight) to improve the compass so the overlay lines up. The related ideas hold the camera fix and the full-screen layout; this one is the mode itself.

Anchors: `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/panorama/PanoramaScreen.kt`, `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/panorama/PanoramaCorrection.kt` (the heading correction), `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/panorama/PanoramaLens.kt`, `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/panorama/PanoramaSteering.kt`; `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/share/` for the picture.

## Open
- Lens field of view per phone, the camera permission flow, calibration research; for an upcoming wave.

Came up again: 2026-12-04, the owner, reporting on the current version: "I really want the camera mode with an overlay of the pano on top of the actual camera, in pano view."

Question: how to start the camera mode, which is too big for one pass (CameraX or Camera2 preview, the lens arc, the camera permission flow, the picture, a compass wiggle) and which ADR 0064 holds until the measurement pass of `2026-11-02-horizon-match-fix-from-the-camera.md` has numbers? (a) a proposal first (`proposal` skill, critic, ADR) that cuts it into passes: preview with the overlay and the camera permission, then the take-picture button on top of the picture-button idea, then the compass wiggle (recommended: ADR 0064 already states the shape, a dependency the app leans on is a major choice, and the compass idea is separate); (b) skip the proposal and build only the preview plus overlay behind a Follow-phone option, one pass, leaving the wiggle and picture for later; (c) not now. Over the camera the overlay may drop the shading and keep only crest lines and names (the owner, 2026-12-04), which depends on the ridge-lines Plan. Related: the zoom-to-camera-arc Plan reads the same lens characteristics and should land first; the picture-button Plan is the shared primitive. No wave 56 task overlaps (T468 and T469 touch the sweep, not the screen).

Answer: (a) a proposal first (the owner, 2026-12-10, choosing the recommended option; the same day: "Also high priority: the camera-behind-the-pano-mode first pass").
