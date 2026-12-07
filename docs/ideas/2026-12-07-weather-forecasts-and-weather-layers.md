---
date: 2026-12-07
kind: feature
related: [2026-12-07-wildfire-and-smoke-layers.md, 2026-11-20-moonshot-contrail-forecast.md, 2026-11-01-pre-trip-briefing-for-a-route-and-a-date.md, 2026-11-24-refraction-from-the-weather-for-long-sight-lines.md]
---

# Weather forecasts and weather layers

Source: the owner, 2026-12-07, in conversation, asking about the feasibility of weather data while planning the wildfire and smoke layers.

What: forecast weather on the map and for a place or a route: point forecasts (hourly temperature, wind, rain, snow
for a trail or a summit), gridded overlays (rain, wind, temperature, cloud) and perhaps radar.

Why it suits Dystopo: the weather is the first question before a hike. Unlike fire data, a forecast stays useful for a
day or two, so the forecast for a trip could be saved with a downloaded map and read offline on the trail.

Anchors: the app already fetches live weather station reports (`awc-metar` in `shared/src/commonMain/resources/sources.json`,
kind `weather`; `docs/reference/android-online.md`, Weather station pressure; `shared/.../readout/PressureTrend.kt`).
The smoke forecast in the wildfire idea is a model grid drawn by our own ramp, read through
`shared/.../tiff/GeoTiff.kt` and `MercatorWindow`; weather grids would share that pipeline, so the two are worth
designing together. The pre-trip briefing lacks a forecast for a future date, and the contrail idea waits on a
weather source.

## Open
- Sources: point-forecast APIs, gridded model data (raw grids, as the owner chose for smoke), radar; licences, keys,
  limits and coverage (a survey runs now).
- Phone-fetched or through the project server, and caching under the fair-use rule.
- What is saved with a downloaded map, and how its age is shown.
- GRIB2 decoding for global models: on the server, or avoided by a source that serves grids in another form.

New: 2026-12-07, the owner: "Weather and smoke/fire can both fit - first pass, likely buggy - into wave 57 I think." Earmarked for wave 57 beside the wildfire and smoke layers, a first pass.
New: 2026-12-07, survey agent (claude-sonnet-5-5), read by the coordinator (claude-opus-5-5): point forecasts are easy and keyless: NWS api.weather.gov gridpoints for the US (public domain, 7 days hourly, raw JSON with snow level, gusts, thunder probability; User-Agent with contact required, rate limit unpublished) and MET Norway Locationforecast globally (CC BY 4.0, about 9 days; its terms ask mobile apps to go through a caching proxy, honour Expires and If-Modified-Since, under 20 requests a second for the whole app); Open-Meteo is free only for non-commercial use and silent on server caching, its server AGPL, so not without the owner's word and a question to them; gridded overlays have no free GRIB-free US source unless the NDFD ArcGIS WCS returns raw values (a hands-on probe), so NBM GRIB2 via the NOMADS filter (bbox and variable subset, about 100 kB per field per hour for 100 km) decoded on the server into float GeoTIFFs for `GeoTiff.kt`; Environment Canada GeoMet WCS serves GeoTIFF by bbox (open licence, Canada and global); ECMWF open data and GFS are global GRIB2 (CC BY 4.0, public domain); radar (MRMS GRIB2, OPERA HDF5) needs decoding and is deferred; a downloaded map can carry hourly arrays for its centre and a coarse lattice (a few hundred kB) with the issue time; a server GRIB2 decoder is a dependency the whole project would lean on (proposal and ADR) and may serve raw HRRR-Smoke too.
New: 2026-12-07, the owner, when wave 56 became a second map-focused release: "This pushes back the fire map plan for the next wave - adjust this in docs, we can just have it as an unnumbered future medium-high priority for a wave." No longer earmarked for wave 57; listed under `docs/TASKS.md` › Queued for later waves (medium-high), with weather and smoke as one first pass.
