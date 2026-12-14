---
date: 2026-12-13
kind: bug
related: []
---

# With no GPS fix, each network position reads as a 20 s "GPS lost" in the glance view

Source: the owner, 2026-12-13, on v0.1.57-alpha on the phone, a screenshot of the glance view and a copied diagnostics report; the owner: "I'm not sure what is going on here."

The glance view's "In the last minute" list read "GPS lost for 20 s, 18 s ago", "... 38 s ago", "... 58 s ago" while the
accuracy line said "GPS searching for 30 min 48 s: no satellites heard yet" and the position line "Not GPS: network
position". The two disagree: GPS had been out for half an hour, not lost three times for 20 s. Beside it, "fix age 17 s"
stood in black over "Best signal: none heard yet".

What the report showed (release build, 35 min after a cold start): every one of the 25 fixes was `provider=network`,
arriving 20 s apart for the last nine minutes; the `gnss` section read `inView=0 used=0` over 24 status callbacks; the
`clocks` section showed the pressure sensor's offset learned once and no relearn, and the log held no clock-back restart,
so this is not T477's fault under another name.

Read in the code, not run: with a network position chosen, `LiveReadout.onMapFix`
(`androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/readout/LiveReadout.kt`, the `sameClassAsChosen`
line) passes network fixes to the readout; `Readout.kt` (`shared/src/commonMain/kotlin/io/github/jasondorjeshort/dystopo/readout/Readout.kt`,
the `latch.onFix` call) records a `ReadoutFault.GAP` whenever a fix arrives later than `gapMs` (5 s, or three intervals)
after the one before, whatever its provider; `ReasonText.fault` words every gap "GPS lost for ...". A network provider
that reports every 20 s therefore writes one line per fix.

Wanted: the list says what is true (one ongoing "No GPS fix for 30 min", or nothing while the accuracy line already says
so), a gap between network positions is not worded as GPS lost, and the "fix age" label says whose fix it is when the
position is not GPS.

To reproduce on a debug emulator: no GPS fixes, then `POST /location` with `provider=network` every 20 s, and read the
glance view (`GET /readout`, its `recent` list).

## Open

- Whether the gap lines showed before T477: the every-second clock restarts on this phone may have hidden them, so the
  owner saw them as new on v0.1.57-alpha. Not traced.
- No satellites heard in 30 minutes is more than poor reception usually gives. The report cannot tell an indoor phone
  from an engine that never started: the `gnss` section's `engine=off` is the GPS view's own listener, released when
  that view is closed. A read with the GPS view open, outdoors, would tell.
- The pressure sensor's offset was 7 min here and about 21 min on 2026-12-10, across a restart of the phone; whether it
  is fixed per boot or grows (a sensor clock that stops in deep sleep) is not known. T477 relearns either way.
