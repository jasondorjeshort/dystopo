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

New: 2026-12-13, the owner, in conversation (claude-opus-5-5): one "current view" mark tied to the point the sky views stand at, always: at the phone's position the blue dot itself shows it is the current view, and when the view moves elsewhere ("Sky from here", a peak's "View from here", a typed point) the mark follows that point and leaves the blue dot plain. Today "Sky from here" marks nothing at the place (the inconsistency). Shape, the owner: "A triangle around it...? Dunno. Triangle inside it?"

New: 2026-12-13, the owner, by multiple choice (claude-opus-5-5): the place the sky views look from is kept after returning to the map, and the switch with nothing selected reopens there; "Back to here" lets it go. The critic (Fable): peaks and campsites are already small triangles, so the mark is an elongated pointer; the build is T509 in wave 58's board draft.

New: 2026-12-13, the owner, by multiple choice after the second critic read (claude-opus-5-5): the mark is a pin-style locator, its tip on the place and resting on top of the blue dot at the fix, no facing in this pass (a wedge later, from a source with its own heading); system Back keeps the place as the switch's Map does; a kept place is never let go by itself (only "Back to here" or the process ending).

New: 2026-12-13, the owner (claude-opus-5-5): "here" follows you as you move, a special case of the view's source, with more to come (a point dragged along a route); the holder's source is a closed type, `Here` or a fixed `At`, later a moving cursor, and a point picked within 50 m of the fix is stored as `Here`.

Plan: wave 58 (the owner, 2026-12-13: "I think this marker change fits in wave 58"); survey done (`out/w58/survey-view-marker.md` on this PC, Sonnet: apps mark a viewing point with its own glyph showing its facing, never a red ring; red is taken on this map by the trail dashes, the search dot `#d0352b` and the track and route ends; a ring reads as the accuracy circle). Coordinator's design under ADR 0031, the owner adjusts from the frames: the current view's mark is a triangle, its apex toward the view's heading (the facing the survey wants, in one glyph; nothing else on the map is a triangle), drawn near-black (`#1a1a1a`) with a white halo, a colour no other mark uses (the owner, 2026-12-13: "I have no opinion on color, just that it doesn't overlap with other uses"; taken: red trails, search, ends; green starts and the Viewpoint; orange planned route, avalanche band and tapped aircraft; yellow waypoints; blue position and water; magenta and violet track and trip), so the shape and the halo carry it on relief, red trails and in colour blindness. At the fix the triangle sits around the blue dot; away from it, the triangle stands at the place with a small filled dot inside at the exact point, and the blue dot is plain. Both of the owner's variants (around and inside) drawn in the report's frames, the build choosing one and saying why. Shown while the sky views have a place (the fix's when none is chosen); facing from the last view's heading. Not a setting (ADR 0044). Drag and the typed position are later passes.
