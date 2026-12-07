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

## Survey (2026-12-02, ADR 0039; public sources thin)

Sky and AR apps treat the camera axis (out of the back) as "pointing" when the phone is upright (Stellarium says so; PeakFinder's upright mode implies it); none documents a top-edge pointer or a persistent "you are pointing here" reticle (their documented marks guide toward a target); PeakFinder drops compass tracking when the phone lies flat; Sun Seeker keeps a flat compass view beside an AR view. Marking both axes would be new.
Technical: device frame X right, Y along the top edge, Z out of the screen; top edge = R column Y, camera = minus R column Z (`getRotationMatrixFromVector`); azimuth atan2(east, north), elevation asin(up), no Euler angles. The two axes are singular in opposite poses (camera vertical when flat, top edge vertical when pointed at the zenith), so each is well behaved where the other is not.
Recommendation: two distinct marks, both always drawn in north-up and follow views: a reticle (ring and dot) for the camera axis, a chevron for the top edge; plotted by azimuth and elevation (inside the horizon ring above 0 degrees, outside below) with an elevation figure; the camera mark emphasised upright and the top-edge mark flat, the other dimmed never hidden, with hysteresis around 55 to 65 degrees of tilt; a mark within about 5 degrees of vertical fades and keeps its last azimuth. The Panorama uses the camera axis. No setting to start (ADR 0044). To check on a phone: magnetic heading accuracy, and whether the top-edge mark distracts in follow mode.


The owner, 2026-12-02, on the recommendation: "I like the ring and chevron."

Plan: one implementer (Opus-class), after T469 merges (`HorizonScreen.kt` is edited in series: T468, T469, then this; T470 is queued behind them). The owner chose the survey's recommendation (2026-12-02: "I like the ring and chevron."). Build in the Horizon view: two marks drawn in north-up and Follow, by azimuth and elevation (inside the 0 degree ring above 0, outside below, the rim past the level as T424 sets it), with an elevation figure: a ring-and-dot reticle for the camera axis (minus R column Z) and a chevron for the top-edge axis (R column Y); the camera mark emphasised held upright and the chevron flat, the other dimmed, never hidden, hysteresis near 55 to 65 degrees of tilt; a mark within about 5 degrees of vertical fades and keeps its last azimuth. The Horizon view reads only a heading today, so add a rotation-vector listener while the view is open, reusing `PanoramaFollow`'s and `PhoneAttitude.quat`/`axes` (a pure function in `shared/.../horizon/` for the two axes' azimuth and elevation, with tests in `shared/src/commonTest`: upright, flat, zenith, the display rotations). Files: `app/horizon/SkyViewParts.kt` (the symbols, drawn by a helper the Panorama idea reuses), `HorizonScreen.kt` (the draw call only, last in the series), `HorizonRoutes.kt` (`drawn.facing` with both marks' az/el, and a debug attitude as `/panorama`'s simulated one), `docs/reference/android-horizon-view.md`, a help line (`HelpRegistryTest`). No setting (ADR 0044: not yet). Verify: `check`; frames on the emulator with a simulated upright, flat and tilted attitude, viewed; the magnetic accuracy and the chevron's distraction in Follow are for a phone, listed in the report. Not here: the Panorama's mark (its own idea, same symbol, camera axis; build after this).
