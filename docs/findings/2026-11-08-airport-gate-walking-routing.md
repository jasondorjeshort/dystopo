---
date: 2026-11-08
status: open
area: routing / airports (research)
---

# OSM maps airport gates, but a walkable gate-to-gate graph exists at only a few hubs

## Question

Does open data support gate-to-gate walking routes inside airports, and what could Dystopo build
from it? Research dated 2026-11-05 to 2026-11-08.

## What was tried

- **OSM gate and indoor tagging**: taginfo counts, the OSM wiki and forum threads on gates, corridors,
  security and airside tags: [osm_gate_and_indoor_data.md](2026-11-08-airport-gate-walking-routing/osm_gate_and_indoor_data.md).
- **Measurement on live OSM data**: Overpass snapshots of 14 airports on the evening of 2026-11-05
  (every gate, terminal, indoor feature and walkway in each aerodrome bounding box). Each gate was
  snapped to the nearest walkway within 30 m; ways join only where they share an OSM node; the
  count is the gates in the one connected component holding the most gates. No `level` check, no
  security lines, one-ways or step-only links. Nine more airports (Dubai, Haneda, Istanbul, Denver,
  Delhi, Pudong, Los Angeles, Singapore, Incheon) were planned but not measured: the public Overpass
  servers kept returning 502 and 504. Raw data and scripts are in the gitignored
  `out/airport-osm-data/` and `out/airport-osm-scripts/`:
  [osm_airport_measurements.md](2026-11-08-airport-gate-walking-routing/osm_airport_measurements.md).
- **Sources outside OSM and their licences** (open government sets, aviation AMDB, IMDF vendors,
  flight APIs): [non_osm_sources_and_licences.md](2026-11-08-airport-gate-walking-routing/non_osm_sources_and_licences.md).
- **Existing tools and proposals** (consumer apps, routing engines, trackers):
  [existing_tools_and_proposals.md](2026-11-08-airport-gate-walking-routing/existing_tools_and_proposals.md),
  with the primary-source re-check in
  [tools_primary_source_check.md](2026-11-08-airport-gate-walking-routing/tools_primary_source_check.md).
- **Fit with Dystopo's profile, graph and router** (file:line reads of the working tree):
  [engineering_and_dystopo_fit.md](2026-11-08-airport-gate-walking-routing/engineering_and_dystopo_fit.md).

## Result

**Gates are mapped; a connected walkway network is the scarce part.** OSM holds 21,724
`aeroway=gate` objects (21,719 nodes) ([taginfo](https://taginfo.openstreetmap.org/api/4/tag/overview?key=aeroway&value=gate)),
and at the large airports measured nearly every gate has its number. The wiki gives no level,
terminal, security or airside tags for gates and contradicts itself on placement (inside the
terminal, or outside where the airbridge meets the plane), so a router cannot assume a gate lies on
the walkable network ([wiki](https://wiki.openstreetmap.org/wiki/Tag:aeroway=gate)). Terminal
walkways use two encodings (`highway=corridor`, about 70k uses; `highway=footway` + `indoor=yes`,
about 79k). Separation tags are sparse: `amenity=security_control` 287 uses, `airside=*` about 3,200
objects. Licensing is not an obstacle: ODbL, already shipped as registry id `osm`; a derived gate
graph stays ODbL with credit.

**Measured airports** (upper bound: no level or security check). 5 of 14 had at least 70% of gates
in one component (Boston, Atlanta, Chicago O'Hare, Salt Lake City, Dallas/Fort Worth), Amsterdam
borderline; the other 8 partial, fragmented or gates-only.

| Airport | Gates (with ref) | Indoor-ish walkway length | Gates in largest component | Grade |
|---|---|---|---|---|
| Boston | 113 (113) | 21.9 km | 99% | routable |
| Atlanta | 201 (201) | 19.1 km | 88% | routable |
| Amsterdam | 99 (98) | 12.9 km | 87% | routable (borderline: many snaps of 10 to 30 m) |
| Chicago O'Hare | 219 (211) | 40.8 km | 85% | routable |
| Salt Lake City | 87 (87) | 10.5 km | 78% | routable |
| Dallas/Fort Worth | 168 (168) | 27.9 km | 74% | routable |
| Zurich | 105 (104) | 16.2 km | 69% | partly |
| Copenhagen | 83 (82) | 3.7 km | 66% | partly |
| New York JFK | 137 (136) | 20.1 km | 58% (23% on indoor ways only) | partly |
| Frankfurt | 14 (14) | 0.9 km | 43% | unreliable (bounding box missed the terminals) |
| London Heathrow | 122 (122) | 36.7 km | 34% (18% on indoor ways only) | partly |
| Paris CDG | 279 (220) | 35.9 km | 31% | partly |
| Seattle-Tacoma | 103 (103) | 12.2 km | 7% | gates only (112 separate indoor fragments) |
| Madrid | 66 (64) | 0 km | 0% | gates only |

Fragmentation, not absence, is the usual failure: Seattle has 103 gates all within 30 m of a
walkway but 112 indoor pieces. Heathrow and CDG fragment likewise, most likely where floors join only
by elevators or stairs that share no nodes with corridors, or terminals are unlinked. The best
airports have dense `highway=corridor` mapping (O'Hare 1,207 ways, Atlanta 347, Dallas/Fort Worth
338). Sanity check: on Boston's graph at 1.3 m/s, Terminal E gate E3 to Terminal A gate A10 is
1,030 m, about 13 minutes, against forum reports of 15 to 25 minutes (user posts; one airport).
People movers (Plane Train, Skylink, AirTrain, ATS) are tagged as railways, so a walking graph sees
gaps. The 1.3 m/s pace comes from Young 1999, seen only as a figure quoted by a later paper; confirm
before it becomes a constant.

**Outside OSM there is no open gate-plus-walkway dataset.** OurAirports (public domain), the FAA
airport-diagram open data (no gate class; what is live now unconfirmed) and Overture (no indoor or
gate features) hold no gates. The only open gate set found is the SFO Museum's (CDLA-Permissive 1.0),
most likely SFO only. AMDB (Jeppesen, L3Harris, Eurocontrol) is closed and holds stand areas, not
walkways. IMDF is an open spec, but airport datasets sit behind vendor SDKs (Mapbox Indoor 200+
airports, MapsPeople 300+); no airport was found publishing its own. Flight APIs give a gate name,
not a position, with storage limits (Schiphol: at most 24 hours, no commercial use).

**Tools.** Commercial gate-to-gate products exist (United's turn-by-turn at 7 hubs, Flighty, TripIt
Pro on proprietary or airport-supplied maps). The two on OSM, FlightQueue and LoungePair, convert
straight-line or point-to-point distance to minutes and do not route a path. No open-source router
or map app offers gate-to-gate routing and no proposal turned up. Valhalla's multi-level routing "isn't
supported yet"; GraphHopper's indoor issue (#646) has been open since 2016; OSRM closed its corridor
request (#6142) in 2024. No engine models airside/landside, security flow or people movers. CoMaps'
Codeberg tracker could not be searched.

**Dystopo today drops every tag this needs.** `tilebuild/PROFILE.md:44` lists aeroways as a non-goal;
no gate points, and no `level`, `indoor` or `conveying` on lines; `highway=corridor`, elevators and
escalators never reach tiles (`OutdoorsProfile.kt:72`); `WayClass.classify` returns null for them
(`WayClass.kt:33-41`); the graph's only level is ground, bridge or tunnel in 2 bits. Hazard:
`RoutingGraphBuilder.kt:102-105` adds a junction wherever two segments cross in plan view except at
bridges and tunnels, so corridors on different floors would weld together; feeding the "routable"
airports into today's builder gives false floor shortcuts. Crow mode already gives a labelled "not
a path to walk" straight line (`Crow.kt:22-30`, `Router.kt:44`). ADR 0028 already rejected GraphHopper
(LGPL) and Valhalla (C++, a second network); indoor routing does not change that.

**Conclusion.** Gate positions are nearly solved in OSM; the connected, level-tagged walkway
network varies by airport, Boston 99% to Madrid 0%, and a real router would likely do worse than
the table at borderline airports.

## Next

Open: no decision made. For the owner and coordinator, smallest first (the report's list):

1. **Gate labels on the map.** Small to medium, one task: `aeroway=gate` nodes (ref, name, level) at
   z14 as a new class or layer, optionally `aeroway=terminal` outlines; style rule, goldens,
   `StyleParityTest`, schema bump, `PROFILE.md`, pack rebuilds. No registry change (credited as `osm`).
2. **Gate search.** Small after 1: a gate `PlaceKind`, classifier mapping, a ref-aware display name
   ("Gate B12, <airport>"); new strings shown in the task report (alpha rule).
3. **Labelled straight-line estimate.** Small, after 1 and 2: crow mode with gates as endpoints, flat
   pace, "straight line, lower bound" label, optionally a range. No published terminal detour factor
   exists, so a factor needs research, possibly a setting under ADR 0044. Matches FlightQueue and
   LoungePair, works offline.
4. **Level-aware terminal route.** Large: proposal, critic and ADR; profile keeps `level`, elevators
   and steps; a signed floor field replaces the bridge/tunnel bits, no crossings between levels,
   vertical edges, a `DYSG` v7 bump (ADR 0049 fallback handles it), elevator and stair costs, level
   snapping, a level selector. Useful at few airports; no security, immigration or airside trains.
   A per-airport readiness check (gate share in one component, with levels) should come first.
