---
date: 2026-12-10
kind: bug
related: []
---

# The readout logs "clock went back" from the pressure sensor once a second

Seen over wireless adb on the owner's phone, v0.1.56-alpha, 2026-12-10: `DystopoClock` logs
`event=readoutClockBack source=pressure:sensor` about once a second for minutes on end, `backS` steady near 1,289 s
(the sensor's input times about 21.5 minutes behind the latest time the readout holds), `fixClockOffsetMs` 0 or 1.
The owner, 2026-12-10: the warning "was reported a few releases ago, and has not gone away. This is the first time
we've tied it to the pressure sensor". So the fix recorded in
`docs/findings/2026-11-26-gps-time-fault-restarts-the-readout-over-and-over.md` (resolved by T385) did not hold on
the phone: that finding blamed a GPS fix with a wrong time; this source is the pressure sensor, and the pressure values themselves are fine (the readout showed a plausible
pressure). Read by the coordinator, 2026-12-10: in the logged pairs the latest time is the phone's wall clock at the
log line and the pressure input is 1,289 s before it, so the sensor's `SensorEvent.timestamp` runs about 21.5 minutes
behind `SystemClock.elapsedRealtimeNanos()` on this phone (the phone up 6.7 days; uptime against realtime differs by
4.7 days, so it is not an uptime base). `Barometer.kt:71` turns the timestamp into wall time trusting it, so every
sample looks stale beside the next fix, and `Readout.clockCheck` restarts the readout (windows, filter, climb) about
once a second, and the user sees "Phone clock went back". T385 learned an offset for fixes (`fixClockOffsetMs`); the
pressure source has none.

The owner, the same day: where the software knows the source of such an error it should say so, and recurring issues
of this kind want a general fix. Suggested scope: (1) each input source's timestamps are checked against their arrival
time at the boundary (`Barometer.kt` for pressure, beside T385's fix check), a steady offset is learned and corrected,
and a sample stamped far from its arrival is stamped at arrival; (2) the fault names its source: the clock-back reason
and its help line (`help/ReasonText.kt` `CAUSE_CLOCK`, today always "Phone clock went back") say which clock is off and
by how much, e.g. "Pressure sensor's clock is 21 min behind; corrected" (ADR 0031: wording shown in the report);
(3) a restart from a source whose offset is already known does not repeat; (4) a JVM test replays a pressure stream
stamped 1,289 s behind with fixes on time and expects no restart, and the diagnostics dump carries each source's
learned offset.

Plan: one Opus-class implementer, no emulator needed for the core, one phone read after.
- `androidApp/.../readout/Barometer.kt` (line 71): compare each sample's wall time with its arrival time; learn a steady offset (median of the first few, as T385 does for fixes in `ClockLog.kt` and the fix path of `shared/.../readout/Readout.kt`), apply it, and stamp a sample far from arrival at arrival. The offset logic is pure and lives in `shared/.../readout/` so commonTest covers it.
- `Readout.clockCheck` (`Readout.kt:1200`): a source whose offset is already known does not restart the readout again; the restart reason carries the source and the offset.
- `androidApp/.../help/ReasonText.kt` (`CAUSE_CLOCK`, line 169) names the source and the size: "Pressure sensor's clock is 21 min behind; corrected" (ADR 0031; the strings in the report); the diagnostics dump (`docs/reference/diagnostic-dump.md`, `ClockLog.kt`) carries each source's learned offset.
- Verify: a commonTest replaying a pressure stream stamped 1,289 s behind with fixes on time expects no restart and a learned offset; a stream with genuinely backward fixes still restarts; `./gradlew check`; update the dump doc and the `docs/findings/2026-11-26-gps-time-fault-restarts-the-readout-over-and-over.md` Next line (the fix did not hold for the pressure source).
- Out of scope: the GPS fix path beyond reuse, the compass and other sources (the stamp check is written so a second source can call it), the Check my GPS home.
