---
date: 2026-12-07
kind: feature
related: [2026-11-20-airspace-and-flight-restrictions-for-drone-flyers.md, 2026-11-20-firefighting-and-rescue-aircraft-picked-out.md, 2026-11-20-moonshot-contrail-forecast.md, 2026-12-07-weather-forecasts-and-weather-layers.md]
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
- Wording so an empty layer is never read as "no fire here" (a safety matter, as for the firefighting aircraft).
- A smoke forecast would be the project's first weather source, which is the trigger the contrail idea waits on.
- Licences to confirm before any `sources.json` entry (WFIGS, HMS, CWFIS) and whether one FIRMS key may be shared.


Question: how is this first pass (wildfire, smoke and weather together; unnumbered, queued for a later wave at medium-high priority in `docs/TASKS.md`, no longer earmarked for wave 57, the owner 2026-12-07) started? Settled by the owner so far: the layers are live online data like the Flights layer, shown only with a connection, never part of a downloaded map, and both say so in the app (Flights included); US first, other regions researched but later; smoke is fetched as the raw forecast grid and drawn by our own colour ramp and legend (not the service's rendered images; HRRR-Smoke GRIB2 the fallback); fire follows how the fire apps show it (official perimeters with incident points and a tap card, hotspots and smoke over them, an "as of" line per layer, no other product's name in user-visible text); weather and smoke are one pass. The survey's recommended contents: WFIGS current perimeters and incident points (ArcGIS FeatureServer, no key; licence unstated, probably US public domain, to confirm), NASA FIRMS hotspots through the project server (a free key per user, so one project key kept on the server and never in the app; whether one key may serve many users is unclear, ask FIRMS first), the NWS surface-smoke ImageServer's raw float grid (about 2.7 km, hourly to 48 h, public domain, read by `shared/.../tiff/GeoTiff.kt` once it reads striped TIFFs as well as tiled), empty-layer wording on the lines of "Not all fires are mapped; a new fire may not appear for hours; check the local fire agency". Later: evacuation zones (no open feed: a link to the official page meanwhile, never stale or guessed zones), red-flag warnings, cameras, smoke now from HMS polygons, and outside the US NASA GIBS tiles, EFFIS (Europe, CC BY 4.0), Digital Earth Australia Hotspots, CWFIS (Canada, licence to read), CAMS as a global forecast (a render step); known gaps are vector perimeters outside North America and Australia and an open smoke forecast outside the US. Watch Duty's terms forbid automated use, so it is a reference only. Still open, and a major choice (a new data source family, a new overlay format and a server fetch): (a) a proposal first (`proposal` skill: a critic, then an ADR) that settles the server fetch and cache against the fair-use rule, the licences to confirm before any `sources.json` entry (WFIGS, HMS, CWFIS, the FIRMS key), the raw-grid format and its decode, and the online-only labelling, then the build as tasks on the Flights layer's shape (`app/aircraft/`: poller, layer, toggle, debug route) (recommended: three new sources and a first weather source are involved, ADR 0044 and the Decisions rule send a major choice through a proposal, and the survey already supplies its evidence); (b) skip the proposal and build only the fire half now (WFIGS perimeters and incident points, FIRMS hotspots, the online-only label), leaving smoke and weather for a later proposal, if the owner wants something shippable sooner; (c) leave at rest until the map-data rework (T443e to T447b) has landed.

Answer:
