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

Question: this changes the track database and adds a quantity the user sees, so in what pieces? (a) two passes, the data
first (recommended: pass one stores the barometer's reading, sampled no faster than 1 per 10 s, with the track in a
schema migration per `.claude/rules/trackdb.md`, puts the lowest, highest and change in the trip report labelled "cabin
pressure, not weather" while Flying, and adds "Pressure altitude" as a readout entry that is never labelled elevation;
pass two adds the graph and the falling-trend note once the stored data has been seen); (b) everything in one pass
including the graph and a second pressure unit (mbar, inHg); (c) not now, left at rest. Storage cost per point is the open
item: pass one's report measures it.

Answer: as recommended: two passes, the data first, the graph and trend after (the owner, 2026-12-11).
