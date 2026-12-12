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

Came up again, 2026-12-02 (after the flight): pressure as a pressure altitude ("10k feet of pressure, regardless of weather or pressurization"), and mbar, inHg and feet together, or secondary units for everything. The independent check: `Altimeter.pressureAltitudeM` exists in shared; "Pressure altitude" as a readout entry is small but must be labelled so it is never read as elevation (cabin pressure reads about 6 to 8 thousand feet); a second pressure unit fits the scale bar's Both units; checkboxes for every quantity would be settings bloat. The Glance view already exists (`GlanceView.kt`).

Plan: two passes, the data first (the owner, 2026-12-11, as recommended). Pass one (Opus-class): the barometer's reading stored with the track, at most one sample per 10 s, a schema migration per `.claude/rules/trackdb.md`; the trip report's lowest, highest and change, labelled "cabin pressure, not weather" while Flying; "Pressure altitude" as a readout entry never labelled elevation; the storage per point measured in the report. Pass two, after the stored data has been seen: the graph and the falling-trend note.
