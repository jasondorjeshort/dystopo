---
date: 2026-10-31
kind: feature
---

# When to cross: snowmelt timing for each stream crossing from the catchment's sun

T187 lists a route's stream crossings with their catchment; T181 can say how many hours of direct sun that catchment
gets by the hour of day. The mountaineer's rule is to cross melt-fed streams early, before the day's sun has melted
the snow above. Compute, per crossing, when the catchment above it comes into the sun and how much of it lies above
a snow line the user sets (or a default by month and latitude), and say "cross before 11:00" on the crossing's row
and in the spoken line, with the reason. Pair it with the storm warning's pressure trend for a rain spike. A moonshot
on the data side (no snow cover source offline) but cheap to build as a sun-timing rule, which is most of the signal.
Open: the snow line as a setting or a seasonal default; what to say when the catchment is small (nothing).

Recorded 2026-10-31 at the close of wave 23 from the coordinator's list, moonshots included at the owner's invitation.


Plan: one implementer (Opus-class), the facts first as the owner answered ("as recommended", the owner, 2026-11-11: "use
recommendations"): no "cross before 11:00" instruction yet, only the facts behind it. In `shared`, trace each crossing's
catchment outline upstream with `dem/FlowGrid.kt` over a DEM window, capped by area, from the crossing that
`routing/WaterAlong.kt` gives (it carries only `catchmentKm2`); then the fraction of traced cells in sun hour by hour from
`render/CastShadow.kt` at a coarse zoom, giving "in sun from 08:10" and the hour half is lit. A snow-line user setting
(off unless set, ADR 0044) adds "60 percent above 2,500 m". The row in `app/routing/RouteWater.kt` and the spoken line in
`WaterText.spoken` gain the clause for crossings over `WaterParams.flowingFromKm2`; small catchments say nothing. Verify:
`shared/src/commonTest` on a synthetic valley, a devtool or debug-route JSON for a public area (Rainier), screenshots of
the row. Out of scope: the instruction wording, the rain-spike pairing with the pressure trend. The folded-in live
stream gauges (latest USGS reading and trend at a gauged crossing, cached for offline) are a second pass that starts with
a `sources.json` entry (USGS water data, public domain; other countries to be surveyed); do not start it in this pass.
