---
date: 2026-12-01
kind: feature
related: [2026-12-13-the-view-location-marked-on-the-map.md, 2026-12-01-a-flight-corridor-download.md, 2026-11-10-window-seat-mode-with-the-fix-moved-up-to-now.md, 2026-11-22-peaks-you-saw-today-in-the-trip-report.md]
---

# A recorded flight replayed through the look-down view

Source: coordinator (claude-opus-5-5), the owner's brainstorm request after a release (v0.1.49-alpha, wave 52); offered and accepted by the owner; not sanity-checked.

After a flight, scrub its recorded track on a timeline and see the look-down Horizon view (T408) from each point: what
was below at 14:32. The recording keeps position, altitude and time; the view already takes a chosen point and an
altitude (`GET /horizon?altM=`, the chosen-point path). Anchors: `androidApp/.../tracking/Replay.kt`,
`shared/.../horizon/LookDown.kt`. Outranks "Peaks you saw today, in the trip report" as its flight-shaped case.

Plan: a short design pass (the owner, 2026-12-11, as recommended), after T510 (wave 58) has merged: the owner,
2026-12-13, put the current view's mark before any further view-from-here work. A Fable-class reader writes a one-page
design into the report: where the scrubber over a saved track lives, whether the Horizon view gets a time-of-flight
line, and how it relates to `2026-11-22-peaks-you-saw-today-in-the-trip-report.md`. Taken in from 2026-12-13: the same
scrubber over a flight route downloaded from public flight data (its terms: the research in
`2026-12-01-a-flight-corridor-download.md`), dragged forward and back along the line on the map to move the view
location; the scrub feeds T510's holder (`app/horizon/ViewPlace.kt`) as the moving-cursor source T510's report
sketches, not a path of its own, and T510's mark follows the cursor. The owner's picks then become the build pass.
