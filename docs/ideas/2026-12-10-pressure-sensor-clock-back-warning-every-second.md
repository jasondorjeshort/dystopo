---
date: 2026-12-10
kind: bug
related: []
---

# The readout logs "clock went back" from the pressure sensor once a second

Seen over wireless adb on the owner's phone, v0.1.56-alpha, 2026-12-10: `DystopoClock` logs
`event=readoutClockBack source=pressure:sensor` about once a second for minutes on end, `backS` steady near 1,289 s
(the sensor's input times about 21.5 minutes behind the latest time the readout holds), `fixClockOffsetMs` 0 or 1.
The finding `docs/findings/2026-11-26-gps-time-fault-restarts-the-readout-over-and-over.md` (resolved by T385) handled
a GPS fix with a wrong time; this source is the pressure sensor, whose event timestamps the readout appears to compare
against wall-clock time from another source. To read: how the pressure source converts `SensorEvent.timestamp`
(elapsed-realtime nanoseconds) to the readout's time, whether the readout restarts its window each time (as the GPS
case did) or only logs, and whether the warning should be rate-limited once the offset is steady.
