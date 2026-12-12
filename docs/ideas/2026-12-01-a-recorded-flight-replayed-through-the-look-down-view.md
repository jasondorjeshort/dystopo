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

Plan: a short design pass (the owner, 2026-12-11, as recommended): a Fable-class reader writes a one-page design into the report: where the scrubber over a saved track lives, whether the Horizon view gets a time-of-flight line, the chosen-point path into `HorizonScreen.kt`, and how it relates to `2026-11-22-peaks-you-saw-today-in-the-trip-report.md`. The owner's picks then become the build pass.
