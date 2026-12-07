---
date: 2026-12-02
kind: feature
related: [2026-12-02-north-up-horizon-marks-the-phones-facing.md]
---

# Panorama marks the facing direction with the same symbol as the Horizon view

The owner, 2026-12-02: "We can probably just mark both. But let's do a research run." (see the Horizon view's facing idea).

The owner, 2026-12-02: "Similar for pano mode but a bit different. I guess we just mark the facing direction with the same symbol. But is the facing different in pano mode? In horizon I was imagining an axis going through the top of the phone (the longest axis, in normal phone orientation) but in pano mode it's the camera facing. Both of these ideas need some research and sanity checking."

The question: the Horizon view's facing is the phone's long axis; the Panorama's, held upright to look through, is the camera's (the back of the phone). One symbol, two axes, and the Panorama may need to switch axis with the phone's orientation.

Anchors: `shared/src/commonMain/kotlin/io/github/jasondorjeshort/dystopo/horizon/PhoneAttitude.kt` (the back of the phone), `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/panorama/PanoramaFollow.kt`, `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/panorama/PanoramaPlot.kt`, `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/panorama/PanoramaSteering.kt`.

## Open
- Which axis in which phone orientation; research and a sanity check against the sensors before any build.

Plan: one implementer (Opus-class), after the Horizon view's facing idea (`2026-12-02-north-up-horizon-marks-the-phones-facing.md`) merges, since it takes that pass's ring-and-dot reticle and its pure azimuth/elevation function. The survey (recorded on that idea, ADR 0039) answers this idea's question: the Panorama, held upright to look through, uses the camera axis (the back of the phone), so the mark is the same reticle with no chevron; the owner chose "the ring and chevron" for the pair (2026-12-02). Draw it in `PanoramaPlot.kt` by the plot's azimuth/elevation mapping; in Follow phone (`PanoramaFollow.kt`, `PanoramaSteering.kt`) it sits at the view's centre, so it matters in Drag steering, where the plot is aimed elsewhere (the mark is then the phone's pointing, and an off-screen edge arrow like `OffView`'s may show when it is outside the field of view); held flat the camera axis is vertical and the mark fades as in the Horizon view. Add `GET /panorama` `drawn.facing` (az, el, onView), a test in `shared/src/commonTest`, a help line, `docs/reference/android-panorama-view.md`. Verify: `check`; `panorama_step` frames with a simulated attitude in Drag and Follow, viewed. Wave 56's T468 and T469 also edit `PanoramaPlot.kt` / `PanoramaData.kt`: this builds after them.
