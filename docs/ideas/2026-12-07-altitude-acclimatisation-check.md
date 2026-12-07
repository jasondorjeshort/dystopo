---
date: 2026-12-07
kind: feature
related: [2026-10-30-pace-and-climb-zones-with-a-tone.md]
---

# An acclimatisation check: the nightly gain in sleeping height on a multi-day trip

Source: coordinator (claude-opus-5-5), the owner's request for a brainstorm; offered and accepted by the owner; not sanity-checked.

Above about 3,000 m, the common rule of thumb is to raise the sleeping height by no more than about 300 to 500 m a
night. For a multi-day route (camps marked as waypoints) or a recorded trip (each night's stop, from
`shared/.../gpx/TrackStops.kt`), list each night's sleeping height and flag the nights that break the rule. Label it
a rule of thumb, not medical advice. Open: where camps come from on a planned route; whether the threshold is a setting.

Plan: one implementer (Opus-class). Recorded trips first, where the data exists: `shared/.../gpx/TrackStops.kt` gives each
night's stop; add a small pure function in `shared` (new file beside it, or in `gpx/`) that takes the nightly sleeping
heights and returns per night the height, the gain on the night before and a flag where the sleeping height is above
3,000 m and the gain exceeds a threshold (default 500 m a night, kept as constants with a named setting hook; the figure
to be checked against a public source and quoted in the KDoc). Show it as a short list on the trip summary
screen with the line "a rule of thumb, not medical advice". Planned multi-day routes (camps as waypoints) are a second
step once the first is seen on real trips; do not invent camp detection now. Verify: tests in `shared/src/commonTest`
with a synthetic multi-night track (public area, e.g. Rainier-like heights), plus a devtool or debug-route JSON if a
trip command already exists, and screenshots of the list. Out of scope: medical wording beyond the disclaimer,
other altitude rules. Related: `2026-10-30-pace-and-climb-zones-with-a-tone.md` stays separate.
