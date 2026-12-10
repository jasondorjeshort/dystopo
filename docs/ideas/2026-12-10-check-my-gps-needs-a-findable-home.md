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
