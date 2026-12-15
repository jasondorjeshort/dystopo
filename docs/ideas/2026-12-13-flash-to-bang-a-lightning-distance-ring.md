---
date: 2026-12-13
kind: feature
related: [2026-10-30-safe-return-planner.md, 2026-12-07-weather-forecasts-and-weather-layers.md]
---

# Flash to bang: tap at the lightning, tap at the thunder, and the map draws the distance

Source: coordinator (claude-fable-5-2), the owner asked; offered and accepted by the owner; not sanity-checked.

A hiker counts the seconds between a flash and its thunder to know how far the storm is. The app could do the count
and the map: one tap at the flash, one at the thunder, and a ring at that distance around the position (about 343 m
a second), with the time of the count. A second count says whether the storm is closing, and how fast.

Anchor: `shared/src/commonMain/kotlin/io/github/jasondorjeshort/dystopo/nav/WayDown.kt`, which already names
lightning as a reason to go down; the ring would sit beside the way down. Needs no data and no connection.
Lever: a safety figure that costs one small screen and works anywhere.

## Open
- Where the two taps live (the readout, the way-down card, a tool of its own), and how large the targets are.
- The wording of the result: a distance and "closing" or "moving away", and at what distance it says to go down now.
- The speed of sound with temperature and height: worth the correction or not.

Plan: (the owner, 2026-12-14: "Plain measure, glance", as recommended) one Opus-class implementer pass. (1) `shared`:
a pure `FlashToBang` in `nav/` (beside `WayDown.kt`) taking the two tap times, giving the distance at 343 m/s (no
temperature or height correction), and, from two or more counts, "closer" or "farther" with the rate in distance per
minute; unit tests in `shared/src/commonTest` (one count, closing, receding, a count past 60 s refused as no thunder
heard). (2) App: a "Flash to bang" entry reached from the glance view, two large targets (flash, then thunder), a
result line in the user's units with the count's time, and a ring at that distance around the position on the map,
cleared by a tap or after 30 minutes. No advice in the app's voice: no "go down now", no "safe" (`WayDownText`, the
2026-10-31 survey). (3) A debug route that posts two counts and returns the JSON result, and the ring in a screenshot
(`docs/reference/android-debug-routes.md`). Verify: the unit tests, the route, screenshots of the targets and the
ring at font 1.0 and 2.0. Out of scope: counting the thunder by microphone
(accepted as a later pass at the 2026-12-14 offer: one tap at the flash, the onset detected), any advice, weather data.
