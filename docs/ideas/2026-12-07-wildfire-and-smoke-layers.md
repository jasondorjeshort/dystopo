---
date: 2026-12-07
kind: feature
related: [2026-11-20-airspace-and-flight-restrictions-for-drone-flyers.md, 2026-11-20-firefighting-and-rescue-aircraft-picked-out.md, 2026-11-20-moonshot-contrail-forecast.md]
---

# Wildfire and smoke as map layers

Source: the owner, 2026-12-07, in conversation, asking for it to be recorded for later analysis.

What: show active fires (perimeters, satellite hotspots) and smoke (where it is now, and a forecast if a source has
one) as layers on the map, toggled like Flights. The panorama and the horizon stay as they are; this is the 2D map.

Why it suits Dystopo: an outdoor map is read where fires burn, and "is that smoke coming my way, is the trailhead
inside a perimeter" is a planning question before a trip and a safety one during it.

Anchors: the live-layer precedent is the aircraft layer
(`androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/aircraft/`: `AircraftPoller.kt`,
`AircraftLayer.kt`, `FlightsToggle.kt`, `AircraftRoutes.kt`) and `shared/.../aircraft/`; a fire layer would follow
the same poller, layer, toggle and debug route shape. Every source gets a `sources.json` entry first.

Research first (the main cost): a survey pass (`brief` skill, `benchmark.md`, technical variant) to find public
sources with permissive terms, no or a free key, and courteous fetch limits. Candidates to check, none verified yet:
- Fire perimeters: the US interagency perimeter service (NIFC), Canada's wildfire information system, Europe's
  forest fire information system.
- Hotspots: NASA FIRMS (satellite detections, global; needs a free key).
- Smoke now: NOAA's analyst-drawn smoke polygons (Hazard Mapping System).
- Smoke forecast: NOAA's HRRR-Smoke (US) or Copernicus atmosphere forecasts (global). These are weather-model output,
  so weather and smoke share a source here; satellite fire and smoke products are separate.

## Open
- Online only, or carried in a downloaded map? Fire data is hours old at best; a pack copy is stale by the trailhead.
- Wording so an empty layer is never read as "no fire here" (a safety matter, as for the firefighting aircraft).
- Coverage outside the US and Canada, and whether a US-only first version is acceptable.
- A smoke forecast would be the project's first weather source, which is the trigger the contrail idea waits on.
- A new online data flow, so the owner confirms it before building (CLAUDE.md, Decisions).
