# OSM completeness for gate-to-gate walking at airports (measured 2026-11-05)

## How complete and routable is OSM data at real airports?

### Takeaway
Of 14 airports measured from live OSM data (Overpass snapshots timestamped 2026-11-06 UTC, i.e. the evening of 2026-11-05 local), 5 are routable gate-to-gate today (ATL, BOS, DFW, ORD, SLC; AMS borderline), 5 partly (CDG, CPH, JFK, LHR, ZRH), FRA is thin because the aerodrome bounding box looks truncated, and MAD and SEA are effectively gates-only for routing. Gate nodes exist almost everywhere, but a single connected walking network that reaches most gates is the exception. The other airports (DXB, HND, IST, DEN, DEL, PVG, LAX, SIN, ICN) are NOT measured.

### Cited Findings (all measured by me; no external citations except the last section)
Source for all numbers: live OSM data via the Overpass API, mirror https://maps.mail.ru/osm/tools/overpass/api/interpreter and https://z.overpass-api.de/api/interpreter, base timestamps 2026-11-06T03:21Z to 04:57Z. Data (c) OpenStreetMap contributors, ODbL. Scripts: `out/airport-osm-scripts/` (fetch.py, analyze.py, route.py); raw JSON: `out/airport-osm-data/`; analysis output `_analysis.json` there.

Table 1: object counts inside each aerodrome's bounding box. "Gates/ref" = aeroway=gate, and how many have ref. Indoor = objects with any indoor=* tag (incl. indoor=no/wall/door); "room/area/corr" = indoor=room, area or corridor only. Levels = distinct values of level/level:ref on indoor features and walk ways. Counts of nodes/ways/relations are summed as objects.

| Airport | Gates / with ref | aeroway=terminal | Indoor=* objects (room/area/corr) | Distinct levels | security_control | border_control | airside=* | conveying=* ways | railway objects (types) |
|---|---|---|---|---|---|---|---|---|---|
| AMS | 99 / 98 | 16 | 378 (91) | 5 | 0 | 7 | 43 | 61 | 98 (rail 92, platform 6; no people mover) |
| ATL | 201 / 201 | 24 | 306 (0) | 4 | 0 | 0 | 0 | 34 | 99 (subway 74 = Plane Train, monorail 12, rail 13) |
| BOS | 113 / 113 | 8 | 598 (53) | 7 | 3 | 0 | 1 | 80 | 20 (subway 16, station 1, rail 3) |
| CDG | 279 / 220 | 34 | 1214 (116) | 20 | 1 | 1 | 0 | 70 | 190 (subway 95, rail 91, entrances 4) |
| CPH | 83 / 82 | 10 | 39 (0) | 2 | 0 | 5 | 0 | 1 | 0 |
| DFW | 168 / 168 | 12 | 700 (1) | 6 | 0 | 0 | 14 | 117 | 70 (monorail 34, light_rail 21, rail 15; Skylink) |
| FRA | 14 / 14 | 4 | 17 (14) | 3 | 0 | 8 | 16 | 0 | 14 (rail) |
| JFK | 137 / 136 | 10 | 376 (0) | 8 | 0 | 0 | 98 | 70 | 93 (light_rail; AirTrain) |
| LHR | 122 / 122 | 13 | 1533 (12) | 14 | 1 | 0 | 53 | 274 | 75 (rail 32, subway 21, monorail 10, platform 8, stop 2, station 2) |
| MAD | 66 / 64 | 3 | 80 (43) | 4 | 0 | 0 | 0 | 0 | 6 |
| ORD | 219 / 211 | 20 | 2239 (924) | 33 | 0 | 0 | 0 | 100 | 98 (light_rail 49, subway 33, rail 16; ATS) |
| SEA | 103 / 103 | 11 | 758 (205) | 13 | 0 | 1 | 19 | 112 | 21 (light_rail 20, platform 1) |
| SLC | 87 / 87 | 3 | 147 (7) | 4 | 0 | 0 | 39 | 26 | 26 (light_rail 21, rail 5) |
| ZRH | 105 / 104 | 23 | 896 (1) | 15 | 11 | 9 | 5 | 158 | 103 (rail 95, funicular 8) |

aerialway=*: 0 at every airport measured. highway=elevator objects: AMS 32, ATL 2, BOS 23, CDG 140, CPH 2, DFW 90, FRA 0, JFK 31, LHR 216, MAD 1, ORD 85, SEA 52, SLC 14, ZRH 117.

Table 2: walkable network and gate connectivity. Walkable ways = highway=footway/corridor/steps/elevator/pedestrian/path, excluding foot=no/access=no and bare highway=path (no foot=yes and no level). "Indoor-ish" subset = highway=corridor/elevator, or indoor=yes/corridor/area/room, or any level tag. Gate snap = nearest point on any walkable segment; gate counted as reachable only if snap <= 30 m. "In largest gate component" = most gates sharing one connected component of the graph (the component with the most gates, not the one with the most nodes, because the node-biggest one is often the apron/road network). Share = gates in that component / all gates. Level IS IGNORED: ways join only where they share a coordinate (OSM node), no level matching, so stacked levels do not falsely join, but nothing is checked for one-way, stairs-only or steps accessibility. Segment lengths are planar metres.

| Airport | Indoor-ish ways / length | All walkable length | Gates snapped <=30 m (all ways) | Median snap (m) | Gates in largest gate component, all walkable ways | Share | Same, indoor-ish ways only (share) | Grade (judgement) |
|---|---|---|---|---|---|---|---|---|
| AMS | 172 / 12.9 km | 51 km | 88 of 99 | 16.4 | 86 | 87% | 84 of 99 (85%) | routable (borderline; many snaps 10-30 m) |
| ATL | 458 / 19.1 km (347 highway=corridor) | 40 km | 201 of 201 | 1.0 | 177 | 88% | 177 (88%) | routable |
| BOS | 591 / 21.9 km (10 corridor) | 153 km | 113 of 113 | 0.0 | 112 | 99% | 106 (94%) | routable |
| CDG | 994 / 35.9 km | 68 km | 208 of 279 | 7.4 | 87 | 31% | 87 (31%) | partly |
| CPH | 39 / 3.7 km (22 corridor) | 32 km | 70 of 83 | 8.7 | 55 | 66% | 55 (66%) | partly |
| DFW | 725 / 27.9 km (338 corridor) | 32 km | 168 of 168 | 0.0 | 124 | 74% | 124 (74%) | routable |
| FRA | 1 / 0.9 km | 23 km | 6 of 14 | >600 for median (no ways nearby) | 6 | 43% | 6 (43%) | partly/unreliable (see caveat) |
| JFK | 517 / 20.1 km | 85 km | 137 of 137 | 0.0 | 79 | 58% | 32 (23%) | partly |
| LHR | 1284 / 36.7 km | 120 km | 92 of 122 | 8.7 | 41 | 34% | 22 (18%) | partly |
| MAD | 0 / 0 km | 22 km | 0 of 66 | >600 (none within 30 m) | 0 | 0% | none | gates only |
| ORD | 1662 / 40.8 km (1207 corridor) | 60 km | 219 of 219 | 0.0 | 186 | 85% | 186 (85%) | routable |
| SEA | 567 / 12.2 km (119 corridor) | 101 km | 103 of 103 | 6.2 | 7 | 7% | 1 (1%) | gates only (network fragmented: 112 indoor components) |
| SLC | 210 / 10.5 km (124 corridor) | 38 km | 87 of 87 | 0.0 | 68 | 78% | 65 (75%) | routable |
| ZRH | 665 / 16.2 km (36 corridor) | 94 km | 104 of 105 | 0.0 | 72 | 69% | 72 (69%) | partly (borderline routable) |

Grade rule I applied (judgement, not a standard): routable = >=70% of gates in one connected component and gates snap <=30 m; partly = 25-70%; gates only = under 25% or no walkable ways near gates; nothing = no gates.

Also measured: BOS node-count of indoor-ish ways: gates all snap at 0 m median because many gates are mapped on the walkway itself.

### Route sanity (BOS only, own graph, 1.3 m/s walking speed)
Graph routes between gate pairs (all walkable ways; indoor-ish only gives the same except the first pair): E3 to A10: 1030 m (13.2 min; indoor-only 1145 m, 14.7 min); A1 to A22: 725 m (9.3 min); B1 to B38: 538 m (6.9 min); C8 to C34: 522 m (6.7 min); A10 to B10: 677 m (8.7 min).
- Published comparison found: forum timings for the Terminal E to Terminal A walk via the connecting bridge: 15 min 40 s at normal pace from an E-terminal lounge to the A checkpoint; 10 min for a fast walker from baggage claim; gate-to-gate 15-25 min; parking guides say 15-20 min and 0.8-1 mile. — [Tripadvisor thread](https://www.tripadvisor.com/ShowTopic-g1-i10702-k15335247-Boston_Logan_Airport_Terminal_E_to_Terminal_A_walkable-Air_Travel.html), [FlyerTalk thread](https://www.flyertalk.com/forum/delta-air-lines-skymiles/2169596-boston-logan-transfer-terminal-e.html) (I saw these only as search-result summaries, not fetched pages; user-generated, not official). My OSM E3 to A10 route of 13-15 min sits inside that forum range. I did not find an official Massport walking time, and BOS is the only airport sanity-checked. CPH: no official gate-to-gate walking time found (only 40-45 min minimum connection times and an unverified forum remark "10 minutes between terminals").

### Inferences
- Gate objects are near-universal where terminals are mapped, but gates alone say nothing about routability: JFK has 137 gates at 0 m snap yet only 58% share (and 23% on indoor-ish ways), SEA 103 gates but 7%.
- The best performers (ATL, ORD, DFW, BOS, SLC) share a pattern: many highway=corridor ways (ATL 347, DFW 338, ORD 1207, SLC 124) or a dense indoor footway network, and gates mapped on or within a metre of the network.
- Fragmentation, not absence, is the usual failure (LHR 39 indoor components, SEA 112, CDG 98): levels connected only by elevator/steps ways that may not share nodes, or terminal networks not joined to each other. Because I ignore level and join only on shared coordinates, some fragmentation could be genuine (missing links) rather than an artifact; I did not separate the two.
- Real US hubs (ATL, ORD, DFW, BOS) look the most complete; European/Asian hubs measured are mixed. Do not generalise to the unmeasured ones.
- Security (amenity=security_control, barrier=border_control) and airside=* are patchy: no consistent tagging, so airside/landside routing cannot be derived from tags in general (ZRH has security 11 / border 9; most others 0-1).
- People movers are tagged as railway (ATL, DFW, JFK, ORD, SEA, LHR); gate-to-gate routing across them would need modelling them as routable links, not just footways.

### Gaps
- NOT MEASURED: DXB, HND, IST, DEN, DEL, PVG, LAX, SIN, ICN. Reason: Overpass 502/504; the run was stopped by the coordinator after about 1h45m. (Public Overpass servers returned 502/504 Gateway Time-out intermittently on large queries.)
- Endpoint results: overpass-api.de: connection failed ("Failed to connect to overpass-api.de:443 after 21215 ms") on first try; overpass.private.coffee: timed out / 504; overpass.kumi.systems: timed out (curl 28); maps.mail.ru: worked, but with frequent 504s on large queries, so I split queries into parts and retried; z.overpass-api.de worked later with some 502/504. QLever, ohsome and postpass fell back untested for data (postpass returned 308 and then timed out; ohsome metadata returned 200 but was not used).
- Worldwide count of aerodromes with at least one gate: skipped on coordinator's instruction.
- FRA caveat: only 14 gates found and 14 sit within 300 m of the bbox edge; the OSM aerodrome relation's bounding box evidently does not cover the terminals (my query area is the aerodrome object's bbox). FRA numbers are therefore unreliable. MAD (41 of 66 gates within 300 m of the edge), CPH (55 of 83), CDG (18) and AMS (43) have the same kind of edge exposure; AMS and CPH area numbers may undercount. LHR 15 near the edge.
- The bbox is rectangular and includes neighbouring roads and non-airport footways, so "all walkable length" overstates airport walkways (e.g. BOS 153 km). Indoor-ish length is the better measure of terminal mapping.
- Gate snap is to the nearest way segment, not an explicit entrance; a 30 m snap may cross a wall or a security line. No check for accessibility, one-ways, or steps-only links; level ignored.
- Counts for duplicate objects: BOS has duplicate gate refs E10/E11/E12/E14 (e.g. a gate mapped twice); not de-duplicated.
- ODbL data; all airports named are public.
