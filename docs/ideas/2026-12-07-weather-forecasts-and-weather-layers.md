---
date: 2026-12-07
kind: feature
related: [2026-11-20-firefighting-and-rescue-aircraft-picked-out.md, 2026-11-20-moonshot-contrail-forecast.md, 2026-11-01-pre-trip-briefing-for-a-route-and-a-date.md, 2026-11-24-refraction-from-the-weather-for-long-sight-lines.md, 2026-12-11-avalanche-danger-as-an-overlay.md]
---

# Weather forecasts and weather layers, with wildfire and smoke

Source: the owner, 2026-12-07, in conversation, asking about the feasibility of weather data while planning the wildfire and smoke layers.

What: forecast weather on the map and for a place or a route: point forecasts (hourly temperature, wind, rain, snow
for a trail or a summit), gridded overlays (rain, wind, temperature, cloud) and perhaps radar.

Why it suits Dystopo: the weather is the first question before a hike. Unlike fire data, a forecast stays useful for a
day or two, so the forecast for a trip could be saved with a downloaded map and read offline on the trail.

Anchors: the app already fetches live weather station reports (`awc-metar` in `shared/src/commonMain/resources/sources.json`,
kind `weather`; `docs/reference/android-online.md`, Weather station pressure; `shared/.../readout/PressureTrend.kt`).
The smoke forecast (below) is a model grid drawn by our own ramp, read through
`shared/.../tiff/GeoTiff.kt` and `MercatorWindow`; weather grids would share that pipeline, so the two are worth
designing together. The pre-trip briefing lacks a forecast for a future date, and the contrail idea waits on a
weather source.

## Open
- Sources: point-forecast APIs, gridded model data (raw grids, as the owner chose for smoke), radar; licences, keys,
  limits and coverage (a survey runs now).
- Phone-fetched or through the project server, and caching under the fair-use rule.
- What is saved with a downloaded map, and how its age is shown.
- GRIB2 decoding for global models: on the server, or avoided by a source that serves grids in another form.

## Wildfire and smoke (folded in 2026-12-11 from the idea of 2026-12-07)

The owner, 2026-12-07: active fires (perimeters, satellite hotspots) and smoke (now, and a forecast) as layers on the 2D
map, toggled like Flights, on the aircraft layer's shape (`androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/aircraft/`:
poller, layer, toggle, debug route); "is that smoke coming my way, is the trailhead inside a perimeter" is a planning
and a safety question. Settled by the owner: live online data shown only with a connection, never in a downloaded map,
and both layers (Flights too) say so; US first; smoke fetched as the raw forecast grid and drawn by our own ramp and
legend; fire shown as the fire apps do (official perimeters with incident points and a tap card, hotspots and smoke
over them, an "as of" line per layer, no other product's name in user-visible text); weather and smoke one pass,
queued in `docs/TASKS.md` for a later wave at medium-high priority. The survey's recommended contents: WFIGS current
perimeters and incident points (ArcGIS FeatureServer, no key; licence to confirm), NASA FIRMS hotspots through the
project server (one project key on the server, never in the app; ask FIRMS whether one key may serve many users), the
NWS surface-smoke ImageServer's raw float grid (about 2.7 km, hourly to 48 h, public domain, read by
`shared/.../tiff/GeoTiff.kt` once it reads striped TIFFs), and empty-layer wording on the lines of "Not all fires are
mapped; a new fire may not appear for hours; check the local fire agency" (a safety matter). Later: evacuation zones
(a link to the official page, never stale or guessed zones), red-flag warnings, cameras, HMS smoke polygons, and
outside the US NASA GIBS, EFFIS (CC BY 4.0), Digital Earth Australia Hotspots, CWFIS, CAMS; Watch Duty's terms
forbid automated use, a reference only. Licences to confirm before any `sources.json` entry: WFIGS, HMS, CWFIS, the
FIRMS key.


Use: 2026-12-11, the owner (claude-opus-5-5): the daily avalanche danger forecast is part of the weather pass (`2026-12-11-avalanche-danger-as-an-overlay.md`): "The daily forecast is part of the weather pass, no? But yes we should do that as well eventually."

Use: 2026-12-13, coordinator (claude-fable-5-2): "will the summit be above the clouds?", the forecast cloud top against the elevation model, as a tint on the map and a line on the route card; offered and accepted by the owner, not sanity-checked.

Plan: one proposal covering weather and the smoke and fire pass (the owner, 2026-12-11: (a)), `proposal` skill, a critic, an ADR: the first weather source (the NWS surface-smoke grid; CAMS as the global model), the server fetch and cache under the fair-use rule, the licences listed above, the raw-grid format and its decode (`tiff/GeoTiff.kt` striped TIFFs), what a downloaded map keeps of a forecast and how its age shows, online-only labelling, whether point forecasts come before grids, and the avalanche forecast zones as a named later layer (`2026-12-11-avalanche-danger-as-an-overlay.md`). Then the build as tasks on the Flights layer's shape.
