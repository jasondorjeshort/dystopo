---
date: 2026-12-02
kind: feature
related: [2026-10-30-phones-as-a-barometer-network.md]
---

# Record the pressure, with each track point and as its own graph

The owner, 2026-12-02: "Recording the pressure could be cool. What was my lowest pressure on this flight? ... Even more interesting by far for hiking (or storm chasing!)."

Wanted: the barometer reading stored with the track, extremes in the trip report (lowest, highest, change over the day), and a pressure graph beside the elevation one; a falling trend as a note for weather.

Anchors: the sensor is read in `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/readout/Barometer.kt`; the recorder `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/tracking/` and the track database (schema changes follow `.claude/rules/trackdb.md`); the trip report `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/trips/`. Cabin pressure on a flight is not weather; label it so.

## Open
- Storage cost per point; whether to sample slower than the fix.
