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

Plan: built as T510 on the board (wave 58, lane B, after T499 merges; the owner, 2026-12-13: "I think this marker
change fits in wave 58"); T510's entry in `docs/TASKS.md` is the brief and replaces the triangle design written here
before. It takes in the owner's decisions of 2026-12-13: one current-view mark tied to the place the sky views stand
at, following the fix at the phone and the chosen place away from it (the blue dot then plain); the place kept after
returning to the map, the switch with nothing selected reopening there, system Back keeping it, and only "Back to
here" or the process ending letting it go; the mark a pin-style locator, its tip on the place and resting on top of
the blue dot at the fix, near-black with a white halo, no facing in this pass (a wedge later, from a source with its
own heading); the view's source a closed type, `Here` (follows the fix) or a fixed `At`, later a moving cursor, a point
picked within 50 m of the fix stored as `Here`. Out of scope, as T510 says: facing, dragging the mark, a typed
position. T510's branch deletes this file.
