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
