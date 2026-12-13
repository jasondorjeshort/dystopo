---
date: 2026-12-13
kind: question
related: [2026-11-20-horizon-view-from-another-place-and-saying-where-it-is.md, 2026-11-20-the-view-from-that-plane.md, 2026-12-01-a-recorded-flight-replayed-through-the-look-down-view.md]
---

# The view location marked on the map

Source: the owner, in conversation, 2026-12-13, on a more consistent "view from a location".

The Horizon and Panorama views can stand somewhere other than the phone (a long-press card, a search result, a peak's
"View from here", and soon a flight, a typed position or a point dragged along a route), but the map does not show
where that is. The owner wants the current view location marked on the map in its own style, for example a red
outline, distinct from the blue dot of the phone's position and from the waypoints' dots, so the three never read
as one another. Anchors: the map's position dot and waypoint symbols (`androidApp/.../app/` map layers),
`HorizonPlace` (`shared/.../horizon/HorizonPlace.kt`), `ViewSwitch.openAtSelection` (`app/controls/ViewSwitch.kt`).

The owner, 2026-12-13: "This is its own research project but really comes before any further expansion to the
view-from-here tools." So a survey first (`brief` skill, `benchmark.md`): how other map apps mark a chosen or
viewing point against the own position and saved points (shape, colour, colour-blind safety, what happens when
two coincide), and whether the marker also shows the view's facing.

## Open
- Whether the marker is shown only while a sky view is away from the phone, or always for the last place viewed.
- Whether it carries the heading (a wedge or cone) and, for a flight or a route, the height.
- Dragging the marker to move the view (the route scrubbing case) or a fixed marker only.

Plan: wave 58 (the owner, 2026-12-13: "I think this marker change fits in wave 58"), two steps. (1) A read-only Sonnet survey (`brief` skill, `benchmark.md`): how map apps mark a chosen or viewing point beside the own-position dot and saved points (shape, colour, colour-blind contrast, coincident marks, a facing wedge); about 0.3 points. (2) An Opus build pass from the survey, built in alpha and shown with screenshots (ADR 0031): the map draws the sky views' current place when it is not the phone's fix (`HorizonPlace`, `shared/.../horizon/HorizonPlace.kt`, read through `ViewSwitch`) in its own style, a red outline as the owner's starting point, distinct from the blue position dot and the waypoint dots; `GET /horizon` (or the map's debug route) reports whether the marker is drawn and where; a frame in the sweep's sky part at a chosen point and at the fix; about 1.0 point. The Open points are the survey's to answer and the coordinator's to settle under ADR 0031. Collision to check at board write: wave 58's Panorama passes own `PanoramaScreen.kt` and `PanoramaLens.kt`; this pass stays on the map side and in `HorizonPlace`.
