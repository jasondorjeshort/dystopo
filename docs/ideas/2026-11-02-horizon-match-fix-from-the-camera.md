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
New: 2026-12-11, folded from the idea "fix the compass and position from the camera on the Panorama" (2026-11-22) (claude-opus-5-5): deliver the match on the full-screen Panorama, the owner marking the camera's skyline against the drawn one and the app offsetting the heading (T331's manual correction made automatic); the owner's deferral there (2026-11-22, multiple choice at triage) was T331 merged (done, 2026-11-22) and the full-screen Panorama question (`2026-11-22-the-panorama-fills-the-screen-and-the-list-becomes-a-fourth-view.md`) answered, then one proposal folding both.

Question: do you want a measurement pass first, before any camera flow: a devtool command that scores
synthetic skyline frames and a handful of photos you take at a known public summit against the DEM's
skyline, reporting the position error and the failure cases (canopy, fog, a flat horizon)? Recommendation:
yes, as T166 was for the terrain fix; the camera screen, the fix as a terrain-fix measurement and the
viewshed's stage 3 then share one proposal built on the numbers.
Answer: as recommended (owner, 2026-11-11: "use recommendations" for every older open Question).
2026-11-21, the coordinator's list after wave 44, recorded on the owner's "we can record them all": two more outputs of the same match, for the measurement pass to report beside the position error. (1) The heading: with the position known, sliding the camera's skyline edge along the computed one gives the compass error directly, so the Panorama's Follow the phone would need no hand-set offset (ADR 0064, item 2, builds the drag offset first; this replaces the drag where a skyline shows). The pass should give the heading error in degrees per photo. (2) A stored photo with no place in it: the same search run on a still image, "where was this taken?", which also places you without GPS from one picture. Its hard part is the search area, since nothing bounds it as the last fix does here; a region the user names, or the downloaded areas, is the first bound. Photos that carry their place are the other idea, `2026-11-21-peak-names-for-your-old-photos.md`.
