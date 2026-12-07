---
date: 2026-12-02
kind: bug
related: [2026-11-19-gnss-signal-recorded-with-each-track-point.md]
---

# The sky plot says when no satellite is heard, and its numbers avoid the ring labels

The owner, 2026-12-02, after a flight: "I really think my gps is dying even though it passed the gps test several times ... maybe I'm not getting reception in this large airplane?" The screenshot: about thirty satellites on the sky plot while the readout said "no fix 1 h"; the 60° ring label ran into a satellite's number ("460°") and the N marker sat on a satellite at the rim.

An independent read-only check (2026-12-02, after the owner asked for one) read the code at 79eda248: `SkyPlot.kt` draws every satellite `GnssStatus` lists, filled only when C/N0 > 0 and thick only when `usedInFix`; thirty hollow marks with no fix are positions predicted from almanac or ephemeris with nothing received. The summary line "used of in view" (`GnssScreen.kt`) is the real count. A metal fuselage attenuates strongly; reports say electrochromic airliner windows block GNSS whatever the seat (anecdotes, not measurements). The phone is most likely fine.

Wanted (small): a line in words when nothing is heard ("Hearing 0 of 30 satellites: indoors or in an aircraft?"); satellite numbers placed to avoid the ring labels and compass letters (reuse `RimGeometry`, as the peak names do, `android-horizon-view.md`).

Plan: one implementer (Opus-class), built in alpha with screenshots and the new string (ADR 0031). Files:
`androidApp/.../app/gnss/SkyPlot.kt` and `GnssScreen.kt`. Add a line in words when satellites are listed but none has
C/N0 above 0: "Hearing 0 of N satellites: indoors or in an aircraft?" (the count a pure function with a test, a
fixture of thirty hollow marks, a mixed case, none listed); place satellite numbers so they avoid the ring labels and the
compass letters, reusing `io.github.jasondorjeshort.dystopo.horizon.RimGeometry` (the plot already imports it at
`SkyPlot.kt` line 189) with a test that no number's box overlaps a label's. Verify: the debug route that feeds the sky
plot a synthetic `GnssStatus` on the emulator, screenshots at default and font scale 2.0, the 60 degree ring with a
satellite near it and one at the N marker. Out of scope: the GNSS signal recording
(`2026-11-19-gnss-signal-recorded-with-each-track-point.md`) and the lost-fix diagnosis. No board task overlaps.
