---
date: 2026-11-22
kind: feature
related: [2026-11-02-horizon-match-fix-from-the-camera.md, 2026-11-19-a-weak-gps-note-while-recording.md]
---

# Moonshot: a three-peak fix, a position from pointing the phone at named peaks

Status: **untriaged** (an idea of the coordinator's own from wave 46's work, offered when the owner asked "Any ideas out of this wave? Moonshots welcome." and recorded on the owner's word, 2026-11-22: "Record them all; we'll triage and think through them later."). The anchors are files wave 46 wrote or read; nothing else here was checked against the code or measured.

When the GPS is weak or wrong (the case `shared/src/commonMain/kotlin/io/github/jasondorjeshort/dystopo/gnss/WeakSignalWatch.kt` now notices while recording), the user points the phone at three peaks they can name, taps each, and gets a position: the old resection, with the phone as the sighting compass. The trick that makes it better than a compass: it can use the angles **between** the peaks, which the gyroscope in the rotation vector measures well over a few seconds, so the compass's error (often 10 degrees or more) drops out; the peaks' elevation angles against the terrain give a check and a height.

Differs from the two camera ideas (`related:`): no camera and no image matching, only the attitude (`shared/src/commonMain/kotlin/io/github/jasondorjeshort/dystopo/horizon/PhoneAttitude.kt`) and the pack's peaks; it could be built and tested long before the camera work, and its arithmetic is pure and testable on synthetic peaks.

## Open

- How good it is: the error from pointing by hand (a degree or two per sight?) against the peaks' distances; a devtool simulation would say before any phone work.
- Pointing needs a sight: the phone's edge, or the Panorama's centre mark in Follow with the drawing dragged onto the real peak (T331's heading correction is half of this gesture already).
- What the app does with the answer: show it beside the GPS fix with its error ellipse, never replace the fix silently.
- Two peaks and the barometer's height might do where three are not in view.

Plan: one Opus-class simulation pass (the owner's A, 2026-11-22). A pure resection in `shared/.../horizon/` from the angles between named peaks and their elevation angles, commonTest on synthetic peaks, and a devtool command placing synthetic sights at `rainier` and `montblanc` with 1 to 3 degrees of pointing error, reporting the position error per geometry as JSON. The phone flow is decided on these numbers.
