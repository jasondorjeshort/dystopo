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

New: 2026-12-07, survey agent (claude-sonnet-5-5), read by the coordinator (claude-opus-5-5): a US-first, online-only, server-fetched and cached first version is feasible with no GRIB decoding: perimeters from the WFIGS current-perimeters ArcGIS FeatureServer (bbox GeoJSON, no key; licence not stated on the service, probably US public domain, to confirm before a sources.json entry), hotspots from the NASA FIRMS area API (CSV, free key per user, so one project key kept on the server; whether a shared key is allowed is unclear; acknowledgement wording published), a 48-hour smoke forecast from the NWS ndgd surface-smoke ImageServer (WMS and exportImage, hourly steps, issued 6Z and 12Z, public domain, labelled not an official forecast), and smoke now from NOAA HMS daily smoke shapefiles (whole-continent file, converted on the server; terms page unreachable); wider: EFFIS for Europe (CC BY 4.0, WMS), CWFIS for Canada (WMS/WFS, licence unverified), CAMS for a global forecast (free account, GRIB/NetCDF, a render step; the first weather-source decision); gaps: no national Australian perimeter feed and no permissive smoke-now source outside North America; nothing suits a downloaded map beyond a timestamped snapshot.
New: 2026-12-07, the owner: "This is similar to airplane tracking: online-only, live data. We need to be clear about that for both and on how it's different from downloaded maps. I think I want to do this for wave 57." So the layers are online only (no pack copy), the new data flow is confirmed, and the scope takes in the Flights layer too: both say plainly in the app that they are live online data, shown only with a connection and never part of a downloaded map; earmarked for wave 57.
New: 2026-12-07, the owner: "US-first is fine for the first version. We can go ahead and research other countries now though." The first version takes the US sources above; a second survey of the other regions runs now.
New: 2026-12-07, survey agent (claude-sonnet-5-5), second round outside the US, read by the coordinator (claude-opus-5-5): most permissive and least work first: NASA GIBS pre-rendered WMTS tiles in EPSG 3857 (global VIIRS thermal anomalies and satellite aerosol optical depth, the best smoke-now candidate outside North America; no key; terms page to read), FIRMS CSV through the project server (global hotspots; nothing public on one key serving many users, so ask FIRMS before shipping and never ship the key in the app), EFFIS WMS for Europe (CC BY 4.0, raster only, no vector perimeters found), Digital Earth Australia Hotspots WFS (CC BY 4.0, every 10 min) and the NSW RFS GeoJSON (CC BY), CWFIS for Canada (OGL-Canada on some layers; its fireM3 hotspots and satellite perimeters also name an end-user agreement, so treat as not permissive until read; two GeoServers coexist, read GetCapabilities first), BC and Alberta ArcGIS perimeters once their licences are read; not permissive or unverified: Victoria (access by form), Tasmania (CC BY-SA), INPE Brazil (site notice CC BY-ND), South Africa AFIS (no API); gaps: vector current perimeters outside North America and Australia, open smoke-forecast tiles outside the US.
New: 2026-12-07, coordinator (claude-opus-5-5), from the owner asking whether raw smoke data exists to draw our own overlay: the NWS smoke ImageServer is not xyz tiles but serves any bbox by exportImage or WMS, and the raw single-band float grid (about 2.7 km, hourly to 48 h) by WCS or a float TIFF export (unverified against this service), which the existing reader `shared/.../tiff/GeoTiff.kt` could decode through `MercatorWindow` with our own colour ramp and legend once it reads striped as well as tiled TIFFs; raw HRRR-Smoke GRIB2 on AWS is the heavier fallback.
New: 2026-12-07, the owner: "I think I'd rather download the raw smoke data and build the overlay ourselves." So the smoke forecast is fetched as the raw float grid (WCS or a float TIFF export, HRRR-Smoke GRIB2 as the fallback) and drawn by our own colour ramp and legend, not taken as the service's rendered images.
New: 2026-12-07, the owner: "Weather and smoke/fire can both fit - first pass, likely buggy - into wave 57 I think. We haven't actually talked about fire though: zones of fire such as are dislayed at inciweb or watch duty. \"Watch duty\", an android app and probably full web site, is something to follow." So the fire half (perimeters, incident points, evacuation zones and how they are shown) gets its own survey with Watch Duty and InciWeb as the references; first pass in wave 57.
New: 2026-12-07, survey agent (claude-sonnet-5-5) on how fire apps show fire, read by the coordinator (claude-opus-5-5): all draw official perimeters (WFIGS, in California also the FIRIS feed on data.ca.gov) with incident points (acres, containment, start date) and layer hotspots and smoke over them; perimeters lag (Watch Duty: a missing one "usually means the fire has not been mapped yet"), and none found shows a per-layer "as of" time, which Dystopo can; Watch Duty's terms forbid automated access and reuse (no API), so it is a reference only; evacuation zones have no open statewide or national feed: Genasys Protect geometry needs a signed agreement, county ArcGIS services carry static zones only ("do not refer to this data for real time evacuation"), order status lives in county systems; recommended first pass: WFIGS perimeters and incident points with a tap card, FIRMS hotspots, smoke from the raw grid, an "as of" line per layer, a line that this is live online data not part of downloaded maps, empty-layer wording on the lines of "Not all fires are mapped; a new fire may not appear for hours; check the local fire agency"; later: evacuation zones (a link out to the official page meanwhile, never stale or guessed zones), NWS red-flag warnings, cameras; no brand of another app in user-visible text.
New: 2026-12-07, the owner, when wave 56 became a second map-focused release: "This pushes back the fire map plan for the next wave - adjust this in docs, we can just have it as an unnumbered future medium-high priority for a wave." No longer earmarked for wave 57; listed under `docs/TASKS.md` › Queued for later waves (medium-high), with weather and smoke as one first pass.
