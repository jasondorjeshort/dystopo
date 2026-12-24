---
date: 2026-12-23
kind: feature
related: [2026-12-07-glove-mode-volume-keys-zoom.md, 2026-12-23-the-map-over-the-lock-screen.md, 2026-12-23-tilt-moves-the-map-while-a-key-is-held.md, 2026-10-31-ask-the-map-by-voice.md]
---

# Three views on a held volume key: where I am, what's next, the whole route

Source: coordinator (claude-opus-5-6), the owner asked how the phone could be used in mitts; offered and accepted by the owner; not sanity-checked.

The owner, 2026-12-23, on controls in mitts: "zoom in, out, move a quarter turn n/s/e/w, kind of thing. But it sounds
very tedious." Instead of steps, the map jumps to a useful frame: the position close up, the next stretch of the route,
the whole route. Holding a volume key steps through the three; a short press zooms as now.

Anchor: `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/map/VolumeKeyZoom.kt`: a held key repeats
the zoom today, which this would replace.

The owner agreed on 2026-12-23 ("All of that sounds good"): hold volume up steps through the three views, hold volume
down speaks (`2026-12-23-one-press-speaks-where-you-are.md`), short presses zoom; for the winter wave, not wave 62. No
double presses: each zoom would wait for a second press. The owner added: "Holding a key could flip key movement", read
by the coordinator as a hold that switches the keys from zooming to moving the map.

Tried by the owner in the mitts, 2026-12-23: "The volume keys work. Mitts won't fit in my pocket at all but I can get the
phone out." So these controls are for the phone in the hand.

## Open
- The switch to moving the map: which hold it takes, how two keys cover four directions, how the mode shows and ends.
- How long "the next stretch" is: a distance, a time, or to the next junction.
- Without a route: the position, the recorded track, the area around.
