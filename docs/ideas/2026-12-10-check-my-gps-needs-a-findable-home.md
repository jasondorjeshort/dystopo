---
date: 2026-12-10
kind: question
related: [2026-11-19-check-my-compass-beside-check-my-gps.md, 2026-12-10-pressure-sensor-clock-back-warning-every-second.md]
---

# "Check my GPS" needs a home a user can find

Source: the owner, 2026-12-10, looking for the check on v0.1.56-alpha: "Why would it be...in the horizon view?" and
"this needs to be relocated. I'm not sure where though."

Today the check is reachable only by turning on the Satellites layer of the Horizon or List view and scrolling its
panel (`gnss/GnssScreen.kt` `SatellitesSection`, `horizon/HorizonScreen.kt:492`); T308 folded T307's GPS screen into
the Horizon view and the check went with it. The "More actions" menu beside it holds only "Reset assistance data".
Candidate homes, for a survey (the project's rule for a flow users see that is in doubt): a row in Settings ›
Navigation; a "Sensors" page holding the GPS check, the compass check
(`2026-11-19-check-my-compass-beside-check-my-gps.md`) and each input's clock offset
(`2026-12-10-pressure-sensor-clock-back-warning-every-second.md`); the help line of a readout fault linking straight to
the check. T470 (Settings as a screen) is the moment to place it.

Waits: the owner, 2026-12-10: "I think this should be part of a major rework, but I have no idea where it lives. In this imagined rework we can leave the GPS running longer SPECIFICALLY in a single location, testing not only the quality of the signal but getting a more accurate altitude and pressure over time." Trigger: a sensors rework is planned; it takes in the findable home and the long stationary check (signal quality, altitude, pressure over time).
