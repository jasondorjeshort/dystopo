---
date: 2026-12-23
kind: feature
related: [2026-12-23-a-held-volume-key-steps-through-three-views.md, 2026-12-23-the-map-over-the-lock-screen.md]
---

# Tilt moves the map while a volume key is held

Source: the owner, 2026-12-23, asking about controls in mitts: "Or something like tilt controls? How would we even build something like that?"

Tilting the phone slides the map that way, only while a volume key is held, so walking and an unsteady hand move
nothing; letting go stops it. The angle at the press is level, so the phone need not be flat. After the three views,
if they leave a need to move the map by hand.

Anchor: `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/map/VolumeKeyZoom.kt` (the held key, which
the three views also want: only one can have it).

Last in line: both holds were given to other uses on 2026-12-23, so tilt has no key now.

## Open
- Speed against angle, and the still zone in the middle: only a real phone in real mitts can tune it.

Question: both held volume keys are taken (up steps the three views, down speaks), so should the map also be movable by hand
in mitts, and how? This also settles your "Holding a key could flip key movement".
1. Not until you have used the three views on a winter hike (recommended): position, next stretch and whole route may leave
   nothing to move the map for, and tilt needs tuning in real mitts anyway.
2. Tilt, on the same held volume up: the hold steps to the next view as planned, and if you keep holding, tilting the phone
   slides the map until you let go. No new key, but a slow release could nudge the map.
3. The keys move instead of zooming: volume up kept held for about two seconds switches them, then up goes ahead along the
   route and down goes back, and the same long hold returns to zoom. No sensor, but it is a mode you can forget you are in,
   and it needs a route or a track.

Answer:
