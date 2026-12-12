---
date: 2026-10-31
kind: feature
---

# The readout bar and the turn-back clock on a watch

On a hike the phone stays in the pocket and the glance goes to the wrist. A Wear OS companion showing the readout bar
(elevation and climb), the turn-back clock and its colours, the next water, and the storm arrow, fed by the phone
over the Wear data layer; a complication for the watch face with the clock's time; haptics for the margin and the
turn time so the phone's notification need not be heard. A moonshot: a new module, a second APK, the Wear tooling in
the emulator matrix, and a design that keeps `shared` pure. The first slice is one screen mirroring the readout
strip's JSON, which the device tour can drive through the same debug routes. Open: whether to start with a tile for
third-party watch faces instead of an app, and the battery cost on the watch.

Recorded 2026-10-31 at the close of wave 23 from the coordinator's list, moonshots included at the owner's invitation.

Plan: a proposal (the owner, 2026-11-11: as recommended, "yes eventually, but as a proposal first"): Wear OS, one tile (not a full app) showing the readout strip's JSON (`GET /readout` › `bar`) and `TurnClock.json`, a complication with the turn-back time, haptics from `TurnAlerts`. It settles the Wear data layer library (the first Play services dependency: its licence and the no-Play-services builds), the second APK on the release path and the emulator matrix. Low priority.
