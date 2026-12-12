---
date: 2026-12-01
kind: feature
related: [2026-11-10-window-seat-mode-with-the-fix-moved-up-to-now.md, 2026-11-22-peaks-you-saw-today-in-the-trip-report.md]
---

# A recorded flight replayed through the look-down view

Source: coordinator (claude-opus-5-5), the owner's brainstorm request after a release (v0.1.49-alpha, wave 52); offered and accepted by the owner; not sanity-checked.

After a flight, scrub its recorded track on a timeline and see the look-down Horizon view (T408) from each point: what
was below at 14:32. The recording keeps position, altitude and time; the view already takes a chosen point and an
altitude (`GET /horizon?altM=`, the chosen-point path). Anchors: `androidApp/.../tracking/Replay.kt`,
`shared/.../horizon/LookDown.kt`. Outranks "Peaks you saw today, in the trip report" as its flight-shaped case.

Question: build the flight scrub, and in which shape? Today `Replay.kt` only feeds a track back as live fixes (T311, a debug and test tool), so a user-facing timeline that opens the look-down view at a chosen recorded point (with its altitude and time) is a new flow, and it needs a screen for a saved track and the view's chosen-point path (`HorizonScreen.kt`, which wave 56's T468 and T469 hold in series). (a) a short design pass first (recommended: where the scrubber lives, whether the Horizon view gets a time-of-flight line, and how it relates to the trip-report idea are the owner's calls, and the build waits for wave 56 anyway); (b) fold it into "Peaks you saw today, in the trip report" as that idea's flight case; (c) not now, left at rest.

Answer: as recommended: a short design pass first (the owner, 2026-12-11).
