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
New: 2026-12-04, the owner: "We might need to drop the shading but keep ridge lines." Over the camera the overlay may be the crest lines and names only, without the land's shading; the crest lines are `2026-12-04-ridge-lines-vanish-where-two-ridges-share-a-shade.md`, and the picture button on every view is `2026-12-04-a-picture-button-on-every-view-to-the-gallery-and-clipboard.md`.
