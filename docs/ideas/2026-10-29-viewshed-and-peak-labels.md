---
date: 2026-10-29
kind: feature
related: [2026-10-29-sun-and-shade-on-terrain.md]
---

# Peak names on the camera's view of the skyline

Stages 1 and 2 of this idea are built (T182): "What can I see from here" draws the ground visible from a
long-pressed point or the position (`shared/.../dem/Viewshed.kt`, `androidApp/.../app/viewshed/`, devtool
`viewshed`), and lists the named peaks in view with elevation, distance, true bearing and whether each stands on
the skyline. What remains is stage 3.

**Camera labels.** A camera preview with the names of the peaks in view placed by bearing and elevation angle,
corrected by matching the DEM's rendered horizon line to the skyline edge in the image, since the phone's compass
alone is off by 5 to 15 degrees near metal or after a bad calibration. The inputs exist: `Viewshed.peaks` gives
each peak's bearing, distance, apparent angle and skyline flag; the sweep's `HorizonProfile` is the DEM's horizon
line every few hundredths of a degree (`dem/Horizon.kt`); the heading is read (`androidApp/.../controls/Heading.kt`).
Three or more waves.

## Open

- Stage 3 needs a camera dependency (CameraX, Apache-2.0) and the camera permission, which the app does not ask for
  today: a new permission the owner should see before it is built.
- Benchmark first (ADR 0039): how established apps present skyline labels, and what the user is told about accuracy.

Waits: the owner, 2026-10-29: "eventually yes" for the camera stage, the compass not accurate enough alone. Stages 1 and 2 are built (T182). Triggers for stage 3, the labels over the camera aligned by the skyline match: the measurement pass of `2026-11-02-horizon-match-fix-from-the-camera.md` and the camera passes of ADR 0083.
