---
date: 2026-10-30
kind: feature
---

# Arrival and turn-back times as a range, and "you did this trail in"

T164's `shared/.../routing/PaceFit.kt` fits a pace to the user's recorded tracks and has the scatter
of the fit, and the track store holds every past recording. Show the route card's time as a range
("4:10 to 4:50") from the fit's spread rather than one number, let T163's clock use the pessimistic
end for the turn-back, and when a planned route overlaps a recorded track, say so with the recorded
time ("you did this trail in 3:52 in June"). Open: how wide a range reads as useful rather than
vague (the benchmark pass, ADR 0039); matching a route to a past track needs the overlap measure
`NavPath` already has or the trail-corrections matcher.

2026-10-31 (T184, implementer's note, placed above the Question so the queue still lists it as open): the first pass is built: the route card's "about 4:30" over "4:10 to 4:50" from a whole-track statistic, "you did this trail in", and the setting Route times: Show as (Range or One number). The turn-back clock is unchanged; the Question below still waits for your answer.

2026-11-16, for drives (the coordinator, not asked of the owner): `routing/SpeedProfile.kt` (T291) prices a drive under a low, a first and a high set of limits (`ProfileLimits`), and the public mountain drives' times move by 2 to 18 % of the table's time across them (finding `docs/findings/2026-11-15-a-drive-as-a-speed-profile.md`). That is a range for a drive's time with no tracks at all, and one a fit to the driver's own drives would narrow (`2026-11-15-drive-and-hike-pace-learn-from-your-own-tracks.md`, the drive half).

Plan: two passes (the owner, 2026-11-11: as recommended). Pass one (Opus-class): the route card's arrival as a range for hikes and the "you did this trail in" line, the turn-around clock unchanged; the range's width from a whole-track statistic (each recorded track's real time against `PaceFit`'s prediction, measured with `devtool pace-fit`, then an ADR 0039 survey sets the width), the match through `routing/TrackMatch.kt`. Drives already have T291's `ProfileLimits` low and high. Pass two: the turn-around clock (`nav/TurnAround.kt`) reads the slow end.
