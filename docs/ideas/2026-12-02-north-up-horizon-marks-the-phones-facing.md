---
date: 2026-12-02
kind: feature
related: [2026-12-02-pano-marks-the-facing-direction.md]
---

# North-up Horizon view marks which way the phone is facing

The owner, 2026-12-02, asked which axis is "facing": "We can probably just mark both. But let's do a research run." (the camera axis and the top-edge axis, each its own mark, pending the survey).

The owner, 2026-12-02, after a flight: "North-up mode in horizon view, we should show which direction the phone is facing. This is a 3d spot above or below the horizon. Maybe we do that even when following the phone but it's always on the forward axis (a few degrees up or down). This should just be its own distinctive symbol."

Seen: with the view fixed to north the user cannot tell where the phone points. Wanted: a distinct mark at the bearing and tilt of the phone's long axis (through the top of the phone in its normal orientation), above or below the horizon line; when following the phone it sits on the forward axis, a few degrees up or down.

Anchors: bearing and tilt of the back of the phone are `shared/src/commonMain/kotlin/io/github/jasondorjeshort/dystopo/horizon/PhoneAttitude.kt`; the view is `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/horizon/HorizonScreen.kt` and `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/horizon/SkyViewParts.kt`. The long axis is not the back-of-phone axis `PhoneAttitude` reads, so this needs its own axis; research how compass and sky apps mark the pointing direction before choosing the symbol.

## Open
- Whether the mark shows while following the phone.
- One symbol shared with the Panorama (the related idea).
