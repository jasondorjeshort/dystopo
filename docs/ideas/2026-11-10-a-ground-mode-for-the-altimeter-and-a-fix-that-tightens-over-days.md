---
date: 2026-11-10
kind: feature
related: [2026-10-30-phones-as-a-barometer-network.md, 2026-11-07-accelerometer-for-climb-rate-and-activity.md]
---

# A ground mode that sets the altimeter from the elevation model, and a fix that tightens over days

T197 sets the altimeter from one tap at a summit, pass or sign (`ReadoutEstimator.pin`, `shared/.../readout/KnownHeights.kt`,
`POST /readout/calibrate`), and T160's filter takes the DEM height on foot once per 150 m under 20 degrees
(`shared/.../readout/ElevationFilter.kt`). What neither does is set the height from the ground under the phone on
purpose: the DEM knows the ground to a metre, but a phone in a hand, a pocket or a pack is one to two metres above
it and moving. The owner, 2026-11-10: "This has already been suggested and we should do, but it needs its own mode.
You need the phone on the ground (or a given distance off the ground); even walking with it can make a measurable
distance off the ground."

- **The ground mode:** an action "Set my height from the ground here" that asks for the phone's height above the
  ground (0 on the ground; a typed figure, remembered), waits until the accelerometer says the phone is still, reads
  the DEM at the fix with its slope (a steep cell adds sigma; the position's own accuracy adds more), and pins the
  filter as T197 does with a sigma from those parts; the mark reads "Set from the ground".
- **A fix that tightens over days.** The owner: "we should be able to keep the phone in a single place for days to
  get a more accurate fix, like how they use gps to geofix mountain summits; this implies we know an uncertainty
  level for the fix and can drop it over time, but we could then show that 95% confidence interval. Would need
  research and math." A static mode that keeps every fix while the phone is still, averages them with their reported
  accuracies and the error's correlation over minutes (fixes an hour apart are nearer independent than fixes a
  second apart), and shows the position and the 95 % ellipse shrinking on the map; the result can be kept as a
  waypoint with its uncertainty, or pin the altimeter with that height.
- Agent-testable: `devtool readout` with a still log reports the pin and its sigma; the averaging as a pure function
  in `shared` with a test on synthetic correlated noise; `POST /readout/calibrate?ground=1` on the emulator.

## Open

- Research first (ADR 0044): how static GNSS averaging on a phone behaves (the error is far from white: multipath
  and the satellite geometry drift over hours, so the gain is slower than one over root n), what Android's raw
  measurements (`GnssMeasurement`) add, and how surveyors state a summit fix's confidence.
- Whether the still detector is the accelerometer idea's step detector or a smaller one of its own.

2026-11-17, from conversation: the barometer, GNSS and DEM read three heights at once on the emulator at Paradise (1,586.5, 1,647.5 and 1,654.2 m, `GET /readout` in T299's verification). Idea: the altimeter learns this phone's sensor offsets over many hikes, re-anchoring the barometer quietly where the height is known. The owner: "We don't need to just do this on summits; it should be related to the update-from-topo-data click we want to have": every ground-mode set (this file's first pass), not only a summit, is a calibration point the learned offset is built from. Recorded, not triaged.

Plan: two passes, the ground mode first; this file stays for the second. Pass one, one implementer (Opus-class):
"Set my height from the ground here" beside T197's pin (`ReadoutEstimator.pin`, `POST /readout/calibrate?ground=1`): the
phone's height above the ground asked once and remembered (a plain setting in the phone's registry, not synced), a still
test of its own on the accelerometer (variance under a threshold for 3 s; not the step detector, which is not built), the
DEM read at the fix with its slope, and a sigma from the slope, the fix's accuracy and the DEM's own error; the mark reads
"Set from the ground". Taking in the entry of 2026-12-02: the GNSS screen (`androidApp/.../app/gnss/GnssScreen.kt`) and
the readout gain "Above the land" (the filtered height minus the DEM at the fix, both in EGM2008, `NaN` and a dash when
either is missing) beside the phone's height and the land's height, shown while Flying and on request elsewhere; a pure
function in `shared/.../readout/` with a test (a flat cell, a steep cell, no DEM). Done when: `check` green with the sigma
and above-land tests; on the emulator the action pins from the Rainier pack's DEM, `GET /readout` shows the mark and the
above-land value; strings listed (ADR 0031). Before pass two, a read-only research agent (ADR 0044, `benchmark.md`'s
technical variant) on static averaging of a phone's fixes: the error's correlation time, what `GnssMeasurement` adds, how
a surveyed summit states its confidence; pass two builds the averaging as a pure function in `shared` from that report.
Out of scope in pass one: the shrinking ellipse on the map, the learned sensor offsets. No board task overlaps.
