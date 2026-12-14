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

Question: build it as a plain measurement (a distance, "closer" or "farther" with the rate, and the ring), with no
advice such as "go down now", reached from the glance view, even though the idea asked at what distance it should say
to go down? Recommended: yes. The way-down survey of 2026-10-31 settled "no lightning advice in the app's voice"
(`WayDownText`, `nav/WayDown.kt`), and the glance view is the screen that already lists the minute's events. There is
no position card to put it on, and the pressure card shows only on a pressure fall.
Answer:
