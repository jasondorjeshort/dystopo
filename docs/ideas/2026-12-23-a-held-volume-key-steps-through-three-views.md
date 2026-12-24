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

Plan: one Opus-class pass, second of the mitts controls (order: wave 62's key pass, the lock screen, this, the spoken press,
voice, tilt). (1) The keys, under "Volume keys zoom the map" with the map in front: short zooms; held up steps the views; held
down is the spoken press's (nothing until it lands); a press begun while the app speaks is the system's volume. (2)
`VolumeKeyZoom.kt`: short acts at the release, a hold once at `FLAG_LONG_PRESS`; a press keeps the owner its key down gave it.
(3) A new pure `KeyViews.kt`, one view a hold: position (recentre's close zoom, following), next stretch, whole route
(`CameraFit.fit`, not following); a pan or zoom starts over; a label names the view. Next stretch: 1 km on foot, 10 km driving,
a survey first (ADR 0044). No route: position, the track's last 1 km, the whole track; no track: position, the area around.
(4) Short presses zoom the Panorama too (the owner, 2026-12-24, recorded from an offer), by its zoom buttons' step
(`PanoramaLens.kt`), where `VolumeKeyZoom.decide` leaves the keys to the system today (`Why.SKY_VIEW`); nothing while its camera is
on, as a pinch does nothing there (ADR 0083 item 6); a hold does nothing there, and the other sky views stay the system's.
(5) Verify: unit tests; a debug route that steps a view and reports its bounds; `volume-zoom` in `tools/android-ui.py` (a long
press is two levels there today); frames at Rainier, the Panorama's among them; help and `docs/reference/android-app.md`; that the
keys reach the app over the lock screen (unconfirmed, check first). Out of scope: moving the map by hand (the tilt idea), speech.
