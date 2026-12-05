# OSM data for airport gates and terminal interiors (basis for gate-to-gate walking routing)

Method note: taginfo figures were fetched on 2026-11-05 (taginfo reports "current as of 2026-11-05" on the pages that state a date). Overpass API (overpass-api.de, overpass.private.coffee, overpass.kumi.systems) and QLever were NOT reachable from this environment (shell had no network; WebFetch timed out or got 403). So there are no per-airport measured counts here; every statement about individual airports' completeness is a gap, not a finding.

## How are gates tagged, and how many exist worldwide?

### Takeaway
`aeroway=gate` is an approved tag used almost entirely on nodes (21,719 of 21,724 objects); the wiki says it should not be used on ways and gives no rule for linking a gate to a terminal. About 13.7k `aeroway=jet_bridge` ways exist, so gate-to-walkway connectivity is not guaranteed by the schema.

### Cited Findings
- `aeroway=gate`: 21,724 objects worldwide: 21,719 nodes, 5 ways, 0 relations (taginfo, 2026-11-05) — [taginfo](https://taginfo.openstreetmap.org/api/4/tag/overview?key=aeroway&value=gate)
- Wiki: approved tag; "may be used on nodes", "should not be used on ways"; relations discouraged except multipolygons; `ref=*` carries the gate number/name — [Tag:aeroway=gate](https://wiki.openstreetmap.org/wiki/Tag:aeroway=gate)
- The wiki's how-to says gate nodes are usually stand-alone and placed a short distance outside the terminal near where the airbridge meets the plane, which conflicts with its own description of a gate as inside the terminal. It gives no way to link a gate to a terminal feature. If passengers bus out from a gate, map the terminal waiting spot — [Tag:aeroway=gate](https://wiki.openstreetmap.org/wiki/Tag:aeroway=gate)
- Aeroways page: terminal = `aeroway=terminal` area (plus `building=*`); gate = node, usually inside the terminal; gate is "not the same as" `aeroway=parking_position` (node or way on an apron), and gate names/locations need not match parking positions — [Aeroways](https://wiki.openstreetmap.org/wiki/Aeroways)
- Related counts (taginfo 2026-11-05): `aeroway=terminal` 10,396 (517 nodes, 9,409 ways, 470 relations); `aeroway=jet_bridge` 13,705; `aeroway=parking_position` 131,255; `aeroway=holding_position` 43,000; `aeroway=aerodrome` 46,369 (includes small airfields); `aeroway=apron` 48,924 — [taginfo aeroway values](https://taginfo.openstreetmap.org/api/4/tags/list?key=aeroway&sortname=count_all&sortorder=desc&rp=40) ; [terminal](https://taginfo.openstreetmap.org/api/4/tag/overview?key=aeroway&value=terminal)
- `aeroway=jet_bridge`: de facto (not formally approved), mapped as a way; companion tags `ref=*` and `highway=corridor`; the wiki does not explain its relation to gate — [Tag:aeroway=jet_bridge](https://wiki.openstreetmap.org/wiki/Tag:aeroway=jet_bridge)
- Talk page (2016): Kastrup maps `aeroway=gate` as nodes inside terminals with boarding structures only `building=yes`; Sturup puts `building=yes` and `aeroway=gate` on the boarding structures, so practice differs per airport — [Talk:Aeroways](https://wiki.openstreetmap.org/wiki/Talk:Aeroways)
- Forum (Nov 2022, Chicago O'Hare): jetways tagged `building=yes` plus an `indoor=corridor` way; a mapper's change to `aeroway=jet_bridge` was reverted. One jet bridge can serve several gate numbers (example M21-M23), so a participant suggested gate refs at bridge ends and a routing way centred in the corridor area; another noted `jet_bridge` was never fully defined. Outcome: "OSM has no single mapping method" — [OSM forum thread](https://community.openstreetmap.org/t/aeroway-jet-bridge/5131)
- Forum and talk page suggest `building=airport_gate` has been proposed/used by some mappers, in conflict with generic `building=gate` — [forum thread](https://community.openstreetmap.org/t/how-to-map-security-control-indoor-in-airports/119759) (osmuser63783's post)

### Inferences
- With ~21.7k gate nodes against ~46k aerodromes (mostly small fields) and 10.4k terminals, gate coverage is plausibly partial even at large airports, but this was not measured per airport.
- Because gate nodes are conventionally placed outside the building at the airbridge, a router needs a snapping step (nearest footway/jet-bridge end) and cannot assume a gate node lies on the walkable network. Whether a given gate's `ref` is complete or unique per airport is unmeasured.
- Parking_position (131k) vastly outnumbers gate (21.7k): stand data is much more complete than gate data, but stands are aircraft positions, not passenger gates.

### Gaps
- Per-airport counts of gates, share with `ref`, share within 30 m of a footway. Overpass was unreachable; this is the first query to run (e.g. `nwr[aeroway=aerodrome][iata=XXX]; map_to_area; node(area)[aeroway=gate]`).

## Simple Indoor Tagging and how widely it is used in terminals

### Takeaway
SIT is widely used overall (1.08M `indoor=*` objects) but the corridor/routing conventions are split, and nothing found shows its adoption specifically in airport terminals.

### Cited Findings
- `indoor=*`: 1,084,753 objects (427,877 nodes, 625,295 ways, 31,581 relations); top values `yes` 395,940, `room` 269,558, `no` 204,366 (taginfo 2026-11-05) — [taginfo key indoor](https://taginfo.openstreetmap.org/api/4/key/overview?key=indoor)
- SIT: `indoor=room|area|corridor|wall|level|door`; `level=*` mandatory on indoor elements (single, lists `0;1`, ranges); `level:ref=*` for the signposted label; `repeat_on`; `highway=steps`/`elevator`; `conveying=yes` on escalator ways; `min_level`/`max_level`/`non_existent_levels` on buildings. The page names Munich Airport once, only as an example of local level notation (level 3 is ground there) — [Simple Indoor Tagging](https://wiki.openstreetmap.org/wiki/Simple_Indoor_Tagging)
- Corridor tagging: `highway=corridor` 82,240 uses; `highway=elevator` 58,993; `highway=steps` 2,154,065 (all globally, not indoor only) (taginfo) — [taginfo highway values](https://taginfo.openstreetmap.org/api/4/key/values?key=highway&filter=all&sortname=count_all&sortorder=desc&rp=60)
- Forum (2019): two de facto schemes, `highway=corridor` and `highway=footway`+`indoor=yes` (more taginfo examples); a SIT author said corridor "isn't really a fully thought-out solution"; none of gpRouting, Valhalla, OSRM has built-in indoor routing or SIT polygon-to-graph conversion; the thread names no airports — [Indoor routing ways and tags](https://community.openstreetmap.org/t/indoor-routing-ways-and-tags/87359)
- O'Hare thread (2022) shows the same split: `highway=corridor` vs `highway=footway`+`indoor=yes`; `highway=corridor` intended for lines not areas (Mateusz Konieczny) — [forum thread](https://community.openstreetmap.org/t/aeroway-jet-bridge/5131)
- A prior academic prototype maps indoor spaces in OSM with multimodal routing on OpenTripPlanner (search-result summary only, not read in full) — [Universitat de Girona](https://dugi-doc.udg.edu/handle/10256/7652)

### Inferences
- A gate-to-gate router must accept at least two corridor encodings (`highway=corridor`, `highway=footway`+`indoor=yes`) plus area-only `indoor=corridor`/`room` polygons that need centreline generation.
- Level handling needs `level`, ranges and `level:ref`; local level numbering differs (Munich example).

### Gaps
- Share of `indoor=*` objects inside `aeroway=terminal`/aerodrome areas: not measured (no Overpass).

## How many major airports have a connected walkable network reaching gates; good and bad examples

### Takeaway
I could not measure this. No source found names well-mapped or poorly-mapped airports with numbers.

### Cited Findings
- The October 2024 forum thread asked for examples of well-mapped airports; the thread names none and the request went unanswered — [forum thread](https://community.openstreetmap.org/t/how-to-map-security-control-indoor-in-airports/119759)
- An older OSM Help question on whether to model terminal corridors as rooms or highways and whether to connect every gate to a corridor network shows no answer in the archive — [help.openstreetmap.org](https://help.openstreetmap.org/questions/74003/airport-terminal-corridors)
- O'Hare, Kastrup and Sturup are documented only as examples of differing gate/jet-bridge tagging, not as measured completeness (sources above).
- A web search for detailed indoor mapping of Frankfurt, Munich, Schiphol, Changi, Hamburg found no source on them — search result summary, no URL to cite.

### Inferences
- The absence of any recommended "well-mapped airport" list in a 2024 thread suggests no community-agreed reference set exists; treat the coverage rate as unknown and plan to measure it.

### Gaps
- Entire question: needs Overpass/QLever sampling of the top ~50 airports (gate count, `ref`, indoor footways with `level`, connectivity of gates to the footway graph, components count). Not achievable here. Indoor viewers (OpenLevelUp, indoorequal) were not fetched.

## Security, airside/landside, passport control, people movers, conveyors, level connectors, access

### Takeaway
Conventions exist for pieces (security, border control, conveyors, steps/elevators) but airside/landside and access limits are unsettled; no wiki rule for airport interior routing exists.

### Cited Findings
- `amenity=security_control`: 287 uses (186 nodes, 92 ways, 9 relations); "in use"; node on a way, way for a row of controls, or area; may be one- or two-way with `oneway`/`oneway:foot`; the page says nothing about airside/landside or access tagging — [taginfo](https://taginfo.openstreetmap.org/api/4/tag/overview?key=amenity&value=security_control); [wiki](https://wiki.openstreetmap.org/wiki/Tag:amenity=security_control)
- `barrier=border_control`: 9,628 uses (8,237 nodes, 1,340 ways, 51 relations) — [taginfo](https://taginfo.openstreetmap.org/api/4/tag/overview?key=barrier&value=border_control). The wiki limits it to nodes, per the forum poster — [forum thread](https://community.openstreetmap.org/t/how-to-map-security-control-indoor-in-airports/119759)
- `airside=*` ("whether you have to have been through security to access this place at an airport"): 3,201 objects (1,901 nodes, 1,285 ways, 15 relations), 262 users; values yes 1,756, no 749, domestic 382, international 309 — [taginfo](https://taginfo.openstreetmap.org/api/4/key/overview?key=airside)
- Oct 2024 forum: options debated were `access=permit`+`permit=boarding_pass` for post-security areas (Minh Nguyen), `airside=yes/no` as a location indicator for corridors/escalators/POIs like `indoor=*`, `schengen`/`not_schengen` values, `amenity=lounge`, and earlier `access=arrivals|departures` (removed by iD as unrecognised). Participants said consumers handle unknown access values inconsistently. No consensus reached — [forum thread](https://community.openstreetmap.org/t/how-to-map-security-control-indoor-in-airports/119759)
- 2013 wiki talk: "I haven't come across any separation of air-side and land-side in OSM"; suggested roads and terminal buildings = landside — [Talk:Aeroways](https://wiki.openstreetmap.org/wiki/Talk:Aeroways)
- `conveying=yes`: 16,774 uses (157 nodes, 16,455 ways, 162 relations); SIT uses it on escalator steps ways — [taginfo](https://taginfo.openstreetmap.org/api/4/tag/overview?key=conveying&value=yes); [SIT](https://wiki.openstreetmap.org/wiki/Simple_Indoor_Tagging). Moving walkway tagging specifically (`highway=footway`+`conveying=forward|backward|reversible`) not verified in a fetched source.
- Level connectors: `highway=steps` and `highway=elevator` per SIT — [SIT](https://wiki.openstreetmap.org/wiki/Simple_Indoor_Tagging). A forum poster said staircases and lifts were an open question for corridor-based routing (SK53, 2019) — [thread](https://community.openstreetmap.org/t/indoor-routing-ways-and-tags/87359)
- The Aeroways page gives no guidance on indoor mapping, airside/landside or people movers; it only mentions `amenity=security_control` and `amenity=check_in` as proposals — [Aeroways](https://wiki.openstreetmap.org/wiki/Aeroways)

### Inferences
- `airside=*` has about 3.2k objects total, so it cannot be relied on as a global filter; routing would need a fallback (e.g. reachability from gates, level, or `access=permit`).
- Security_control at 287 uses against thousands of airports means most checkpoints are not mapped as such; connectivity between landside and airside might be fabricated by an absent checkpoint, or broken by walls drawn across it.
- Airside trains/people movers: nothing found; tagging (e.g. `railway=*` with `public_transport` stops) is unverified.

### Gaps
- People-mover and airside train tagging, moving-walkway tag norms, and `access` practice on airport footways: no source fetched.

## Community guidance, discussion and projects

### Takeaway
Wiki guidance is thin; the active discussion is a handful of forum threads (2019 indoor routing, 2022 jet bridges, 2024 security control). I found no dedicated airport indoor project or StreetComplete/MapComplete quest.

### Cited Findings
- Wiki Aeroways, `aeroway=gate`, `aeroway=jet_bridge` and `amenity=security_control` pages as above; a jet bridge wiki page was created by a forum participant on 15 Nov 2022 — [forum thread](https://community.openstreetmap.org/t/aeroway-jet-bridge/5131)
- 2011 blog: some airports had gate nodes floating on the apron; the author argued gates belong at or inside the terminal edge — [Toby's Blog](http://ksmapper.blogspot.com/2011/01/airports-part-2.html) (as summarised by search; page not read)
- Search found no OSM-based router with gate-to-gate airport support and no end-to-end project — search summary (WebSearch, opinionated; not a proof of absence)

### Inferences
- A router project would be breaking new ground rather than reusing a community standard.

### Gaps
- StreetComplete, MapComplete and mailing-list searches were not done; their absence is not confirmed.

## Licence

### Takeaway
ODbL: attribution plus share-alike for altered/built-upon data; a routing graph built from OSM is very likely a Derivative Database, and small extractions can be insubstantial.

### Cited Findings
- Using OSM data requires displaying the OSM attribution and stating it is available under ODbL; a link to the copyright page can satisfy this. Altered or built-upon data may be distributed only under ODbL — [OSM copyright](https://www.openstreetmap.org/copyright)
- OSMF Produced Work guideline: output intended to let people extract the original data is a Derivative Database; images/maps are usually Produced Works; publishing a Produced Work requires making the underlying (derived) database available per ODbL 4.6; the page says nothing on routing or apps — [Produced Work guideline](https://osmfoundation.org/wiki/Licence/Community_Guidelines/Produced_Work_-_Guideline)
- OSMF "Substantial" guideline: under 100 features one-off is insubstantial; over 100 only if non-systematic; areas up to 1,000 inhabitants are insubstantial; repeated small extractions count as one large one. "Village map OK, town map not OK" — [Substantial guideline](https://osmfoundation.org/wiki/Licence/Community_Guidelines/Substantial_-_Guideline)
- ODbL has applied since 12 Sep 2012 — [Open Database License wiki](https://wiki.openstreetmap.org/wiki/Open_Database_License)

### Inferences
- A pre-built gate graph shipped inside an app and derived from systematically extracted airport footways is probably a Derivative Database: offer it under ODbL and credit OSM. Merely routing live on-device and showing a path is more like a Produced Work, but the guidelines give no routing example, so legal review is advisable. Merging with proprietary airport data raises collective vs derivative questions (not researched).

### Gaps
- No OSMF statement specific to routing graphs; the Geocoding and Horizontal Map Layers guidelines were not read.
