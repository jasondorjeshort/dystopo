---
date: 2026-11-02
kind: feature
related: [2026-10-29-viewshed-and-peak-labels.md, 2026-10-31-offline-three-d-terrain-view.md]
---

# A fix from the horizon: point the camera at the skyline and match it to the elevation model

T203 (wave 26) pins a position along the trails from the barometer and the pace; it fans out on flat
ground and knows nothing off the trail graph. The phone has another sensor the terrain can answer: the
camera. The viewshed code (T182, `shared/.../viewshed/`) already computes the skyline the DEM predicts
from a point in every direction; the reverse problem, "which point on the map sees this skyline", is a
search over candidates near the last fix (the terrain fix's particle cloud is a ready set) scoring the
camera frame's horizon line against each candidate's predicted skyline, with the compass giving the
azimuth and the accelerometer the pitch. One photo of the ridge line gives a fix where the GPS is gone,
on or off trail, and a second from a different bearing pins it; the barometer height constrains the
third axis. No network, no new data: the DEM pack and the sensors.

- **Pipeline:** the frame's horizon by a simple sky/ground edge (brightness and the sky's colour, pitch
  from the accelerometer), the DEM's skyline per candidate (T182's ray march, reused), a score (the edge
  curves' distance after aligning the azimuth), the best candidates fed back to the terrain fix's cloud.
- **Shown:** the camera view with the predicted skyline drawn over the real one as the user turns, so
  the match is visible; a tap takes the fix with its spread and a "from the horizon" source word.
- **Agent-testable:** a devtool command renders the DEM skyline at a known point and scores synthetic
  frames; a unit test on a rendered horizon; the phone's debug route takes a frame file.

## Open

- Canopy, fog and night defeat it; it must say so instead of guessing (a score threshold).
- Camera permission is a new flow for the owner (ADR 0031 flags it).
- Whether it lives in the terrain-fix source as one more measurement or as its own action.

Recorded 2026-11-02 at the close of wave 26 from the coordinator's list at the owner's invitation
("moonshots welcome"). Untriaged and not sanity checked: the premises have not been read against the code.

2026-11-02 (triage): the skyline exists (`dem/Horizon.kt`, `sweep` gives an angle per bearing with earth
curvature and refraction; T182 uses it), the camera permission and CameraX are already in the app for the
QR scanner, and the terrain fix is a particle filter over trail edges, so its cloud is trail-bound and
two thousand particles are too many skyline sweeps: candidates would be clustered. No sky/ground edge
detection, no scoring and no pitch reading exist. The viewshed idea's stage 3 is the same matching with a
different output (peak names), and waits on its own proposal on your word.

Came up again: 2026-11-22, coordinator brainstorm (Opus 5.5), offered after the 2026-11-22 triage as "find where a photo was taken from its skyline alone" and folded here by the owner at the triage of the same day. New: candidates narrowed by the user ("somewhere around here"), searched with the best-view ranking's skyline-per-candidate machinery run backwards; gives place and heading.

Came up again: 2026-12-26, the owner, asking how a photo of a mountain skyline could be lined up with exactly where it was taken, in the app or with internet tools. New: two stages, a coarse skyline search and then a refinement on hand-tapped or matched points at different distances (near ridges against far summits), since the skyline alone fixes the heading much better than the place; the lens's field of view is one more unknown when the EXIF is gone; a road or trail in the frame narrows the candidates. The search needs a region first: at 100 m spacing all land is about 15 billion spots (not practical), a 6,600 km² national park about 660,000 (a PC, with a coarse first pass), a 230 km road at 50 m about 4,600 (easy). So the flow would be: the user names a park, a road or a circle on the map, the app ranks the best few spots with each drawn skyline beside the photo, the user picks one, then it refines; a photo with no clue at all needs online image recognition for the region first. Precedent, from memory and not checked: an ETH Zurich study of 2012 searched all of Switzerland by a precomputed skyline index and placed 88% of its photos within 1 km. The owner, 2026-12-26: "we don't need to do work at this time."

Plan: one Opus-class measurement pass (the owner, 2026-11-11: as recommended), now ADR 0083's pass 4 prerequisite
(`0083-passes-and-debug-surface.md`: the horizon-match correction is held by this pass, then its own proposal). A
devtool command scores synthetic skyline frames and a handful of the owner's photos at a known public summit against
the DEM's skyline (`dem/Horizon.kt`), reporting the position error, the heading error in degrees per photo (the
compass offset the Panorama's Follow needs, ADR 0064 item 2) and the failure cases (canopy, fog, a flat horizon); a
finding. Folded on 2026-12-11 from the compass-from-the-camera idea: the same frames are also scored as the
full-screen Panorama would use them, the match giving a heading offset in place of T331's drag (the manual alignment
is ADR 0083's pass 3); the report gives that offset's error per photo beside the position's. Where ADR 0083's
`POST /panorama backdrop=<file>` exists by then, the pass feeds its photos through it so the frames match the camera
mode's projection. Candidates near a point the user gives ("somewhere around here") are in scope as the search's
input. The camera screen, the fix and the viewshed's stage 3 then share one proposal on its numbers, with ADR 0083's
camera mode. Out of scope: any app UI.
