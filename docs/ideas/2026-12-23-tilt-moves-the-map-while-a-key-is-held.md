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

Waits: the owner, 2026-12-24, of three choices: "Wait for a winter hike". Trigger: the owner has used the three views (`2026-12-23-a-held-volume-key-steps-through-three-views.md`) on a winter hike and says whether the map still needs moving by hand; then tilt on the held volume up, or the keys switched to moving along the route.
