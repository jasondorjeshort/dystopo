# Non-OSM sources of airport gate locations and terminal walking networks, with licences

Research date: 2026-11-05. Several primary pages could not be fetched (FAA PDFs returned HTTP 403; Apple/Overture/Mapbox licence text not shown by the fetcher), so some claims rest on search-result snippets and are flagged. Policy lens: open-source offline app, permissive-licence-only dependencies/data.

## 1. Open map datasets (Overture, building footprints, OurAirports, OpenFlights, FAA, Eurocontrol, airport open data)

### Takeaway
No open, non-OSM dataset found that holds both gate positions and an interior pedestrian network for airports worldwide. Public-domain OurAirports and the FAA Airport Diagram open data (buildings/aprons, not gates, 4 airports at launch) are the only clearly usable open sets, and neither has gates. Overture's Buildings/Transportation themes are ODbL (share-alike, not permissive); Places is CDLA-Permissive 2.0.

### Cited Findings
- OurAirports: "All data is released to the Public Domain, and comes with no guarantee of accuracy or fitness for use." Files: airports, airport-frequencies, airport-comments, runways, navaids, countries, regions. No gate or terminal file is listed. Also on GitHub. — [OurAirports data](https://ourairports.com/data/)
- OpenFlights airports.dat/routes.dat are described as ODbL v1.0 (starter-code README and OpenFlights blog); a 2015 mailing-list quote of its licensing page says contents under Database Contents License, attribution and share-alike of public derived works required, and commercial licences "available on request". It says airport data derived from OurAirports/DAFIF is public domain. Airport-level points only, no gates. Snippet-level evidence; the current openflights.org Data page was not read. — [OSM talk-fr 2015 thread](https://lists.openstreetmap.org/pipermail/talk-fr/2015-August/077812.html), [OpenFlights blog](https://blog.openflights.org/2009/02/03/airport-and-airline-databases-released/)
- Overture Maps themes: Addresses, Base, Buildings, Divisions, Places, Transportation (plus Core and System modules). The schema landing page does not mention levels, indoor features, gates or aeroways. — [Overture schema docs](https://docs.overturemaps.org/schema/)
- Overture release notes: "Data in the Buildings theme is licensed under ODbL" (sources: OSM, Esri Community Maps, Microsoft ML Building Footprints, Google Open Buildings); Places "CDLA Permissive 2.0"; Transportation and Base ODbL (2023-2024 notes; current licences not re-verified). Buildings schema has `height` (m) and a `level` (Z-order, 0 = ground) field. — [Overture release notes](https://docs.overturemaps.org/release/page/15), [Overture base guide](https://docs.overturemaps.org/guides/base)
- Overture 0.7.0 changelog said gates motivated a removed `reason` property and that gate-type features would be covered by later barrier schema work (2023; no follow-up confirmed). — [changelog mirror](https://data.safetycli.com/changelogs/overturemaps)
- FAA Airport Diagram open data: FAA AIS announced publishing airport-diagram feature-class GIS to the FAA Open Data site (adds-faa.opendata.arcgis.com) from the 7 Aug 2025 cycle, each 56-day cycle. Feature classes: Taxiways, Aprons, Buildings, Hot Spots, Special Movement Areas, Stopways, Airport Beacons, Wind Indicators, Runways. First airports: SFO, LAS, TPA, SAN, more planned. Captured under DO-272D rules. No gate/stand class listed. I could not confirm the release actually went live or which airports exist now. — [FAA ADDS 25-01 (via search snippet)](https://www.faa.gov/AIR_TRAFFIC/FLIGHT_INFO/AERONAV/safety_alerts/media/ADDS_25-01_DPN_Open_Data_Release.pdf), [FAA briefing](https://www.faa.gov/air_traffic/flight_info/aeronav/acf/media/Briefings/Airport_Diagram_Open_Data.pdf)
- Esri's FAA 18B airport schema (a commercial ArcGIS Aviation Airports extension) includes a Gate feature class; this is a schema for airport-owned survey data, not a public dataset. FAA airport GIS data held by publicly owned airports may be public record under state/local freedom-of-information law (secondary source, not tested). — [Esri FAA 18B schema](https://pro.arcgis.com/en/pro-app/3.4/help/production/aviation/faa-18b-schema.htm), [search overview](https://catalog.data.gov/dataset/aviation-facilities-f66ce)
- SFO Museum (not the airport) publishes SFO gate locations as Who's On First style GeoJSON/SQLite (2019 blog: gate primary point moved to the terminal/jetway doorway). Its repositories use "Community Data License Agreement - Permissive - Version 1.0". The fetched README did not say which airports/gates it holds; coverage is likely SFO only. — [sfomuseum-data on GitHub](https://github.com/sfomuseum-data/sfomuseum-data-whosonfirst), [aaronland 2019 post](https://aaronland.info/weblog/2019/01/14/things/)
- Searches found no official open release of indoor gate maps by SFO (airport), Changi, Heathrow or Schiphol. Schiphol's developer portal offers flight APIs (see section 4), not geometry. — search results listed in [MapsPeople blog](https://blog.mapspeople.com/why-accurate-airport-maps-are-hard-to-get-and-why-they-matter)
- Mapbox Indoor v3 tileset: "covers 200+ airports"; gates appear as labels in `indoor_label` (class/shape_type `gate`), within a facility>floor>room hierarchy. Page states nothing on licence, caching or pricing; it is a Mapbox commercial product. — [Mapbox Indoor v3](https://docs.mapbox.com/data/tilesets/reference/mapbox-indoor-v3/)
- MapsPeople sells airport spatial data: "over 300 structured airport layouts" delivered as IMDF and GeoJSON, paid subscription. It notes airports share no common format; some give digital maps, others only floorplans. — [MapsPeople](https://www.mapspeople.com/industries/airport-spatial-data), [blog](https://blog.mapspeople.com/why-accurate-airport-maps-are-hard-to-get-and-why-they-matter)

### Inferences
- Policy fit: OurAirports (public domain), CDLA-Permissive sets (SFO Museum, Overture Places) and FAA open data (US government, licence terms not read) can be used; ODbL sets (Overture Buildings/Transportation, OpenFlights) carry share-alike on derived databases, so would not meet a strictly permissive-only policy if bundled. This is a policy judgement, not a legal opinion.
- Building outlines from Overture/Microsoft/Google give terminal footprints at best; none give gates or interior corridors.
- Practical open gate coverage outside OSM appears to be near zero beyond a few hand-curated airports.

### Gaps
- Microsoft Building Footprints and Google Open Buildings licence texts were not read (Google is commonly cited as CC BY 4.0 / ODbL; unverified here). Whether Overture has any current indoor/level-of-detail feature for airports was not confirmed beyond the schema index.
- FAA Open Data terms of use and actual current airport list not verified (403 on PDFs). Eurocontrol/national AIP and airport developer portals (Changi, Heathrow, SFO) not individually checked; no evidence of open gate geometry found.

## 2. Aviation standards (AMDB, AIXM): contents, distributors, cost

### Takeaway
AMDB (RTCA DO-272 / EUROCAE ED-99, current cited revision D) includes parking stand areas as a standard feature class, i.e. apron stand polygons/points, not interior terminal networks. It is distributed commercially (Jeppesen, L3Harris, others) or to aviation stakeholders under agreements; no public price found and it is not open.

### Cited Findings
- DO-272 sets requirements for Airport Mapping Databases; features are points, lines, polygons such as runway thresholds, taxiway guidance lines and parking stand areas. Current revision cited in ICAO material: DO-272D/ED-99D. — [Skybrary AMDB](https://skybrary.aero/articles/airport-mapping-database-amdb), [ICAO NACC WP](https://www.icao.int/NACC/Documents/Meetings/2023/AGATF01/WGAGATF1-WP10.pdf)
- A Jeppesen paper describes generating a world-wide set of about 300 AMDB airports compliant with DO-200A/ED-76 and DO-272/ED-99. — [IEEE Xplore](https://ieeexplore.ieee.org/document/5731201)
- Other vendors (L3Harris, SATPALDA) describe AMDB products without public prices; an AWS Marketplace listing prices by contract. — [L3Harris sell sheet](https://www.l3harris.com/sites/default/files/2023-07/Aerodrome-Mapping-SellSheet-sas-62833-Digital.pdf), [AWS Marketplace](https://aws.amazon.com/marketplace/pp/prodview-rd2pmnly4hkx6)
- Eurocontrol: AIXM 5.1 data is available to EAD Data Users who have signed the EAD User Agreement; a free test agreement exists for samples; a SWIM registry entry says EAD data may be used to integrate into products but "reselling EAD data is prohibited". Specimen aerodrome mapping data is for ANSPs, AISPs and aerodrome operators. — [Eurocontrol AIXM page](https://ext.eurocontrol.int/aixm_confluence/x/WoFj), [AMD supporting material](https://ext.eurocontrol.int/aixm_confluence/x/7gJ9Aw), [SWIM registry](https://eur-registry.swim.aero/node/123)
- FAA's open airport-diagram data uses DO-272D capture rules, so the FAA is the one government route that mirrors AMDB openly (see section 1).

### Inferences
- AMDB/AIXM would give apron stand positions at best; gates (jet bridge doors) and walking networks are outside scope. Licensing excludes redistribution in an open app.

### Gaps
- No public price for any AMDB product; Garmin and Lufthansa Systems distribution terms were not researched. No source confirming that AMDB stand features carry gate names/numbers (the standard has a stand/parking attribute for identifiers, not verified here). EAD User Agreement text not found.

## 3. Indoor mapping formats and vendors

### Takeaway
IMDF and IndoorGML are open specifications for data, but the airport datasets built on them (Apple, Mappedin, MapsIndoors, Pointr, Mapbox, MapsPeople, Esri) are closed or paid, delivered via SDKs. No airport's IMDF was found published openly.

### Cited Findings
- Apple Indoor Maps Program: no fees for registration, IMDF use or indoor positioning; airports were the only property type at release; maps are "always based on data Apple receives directly from the account established by the organization that owns or operates the facility"; airports are asked for permission; Apple "does not provide APIs for indoor navigation". — [Apple Indoor Maps](https://register.apple.com/indoor), [program resources](https://register.apple.com/resources/indoor/program/additional_resources)
- IMDF conforms to RFC 7946 (GeoJSON); OGC adopted IMDF 1.0.0 as a Community Standard on 23 Feb 2021. Apple's spec page links separate "IMDF Terms of Use" and "License" pages, and is copyrighted by Apple (2021); I could not read their text. Modeling instructions exist for airports, malls, stations. — [Apple IMDF](https://register.apple.com/resources/imdf/), [OGC IMDF](https://www.ogc.org/standards/indoor-mapping-data-format/)
- OGC IndoorGML: version 2.0 current (Part 1, doc 22-045r5), also 1.1; "intentionally focuses on modelling indoor spaces for navigation purposes"; licence of the standard not stated on the page (OGC copyright 2026). — [OGC IndoorGML](https://www.ogc.org/standards/indoorgml/)
- Mappedin: Android SDK listed as "Closed Source"; sold on annual licensing plus onboarding fee; own map requires a Pro licence; MVF described as its open vector format. — [Mappedin enterprise](https://developer.mappedin.com/enterprise), [Maven Central](https://central.sonatype.com/artifact/com.mappedin.sdk/mappedin)
- Pointr (end user agreement covers Cloud CMS and SDKs) and MapsIndoors (SDKs) are commercial; map-data licence text not found. — [Pointr EUA](https://www.pointr.tech/end-user-agreement), [MapsIndoors docs](https://docs.mapsindoors.com/products)
- Google Maps Platform: secondhand quotes of Terms s3.2.3 bar exporting/storing Google Maps Content outside the Services and caching except as the Service Specific Terms permit. Google indoor-specific terms not found. — [Cesium forum quoting terms](https://community.cesium.com/t/saving-google-map-data/31228)

### Inferences
- Even where airports consent, Apple/Google/Mapbox data is only available through their apps/SDKs under terms inconsistent with bundling offline. Only a direct deal with an airport, or reading IMDF data an airport itself chooses to publish, would work.

### Gaps
- Apple IMDF Terms of Use and licence text not read. Esri ArcGIS Indoors terms, Atrius/LocusLabs terms, and whether any airport publishes its own IMDF were not found. Mappedin/MapsIndoors/Pointr data-ownership clauses not read.

## 4. Flight and gate APIs

### Takeaway
These return a gate name for a flight, not a position; they only help once you have a gate geometry to look it up. Free tiers exist but carry personal-use, storage and caching limits.

### Cited Findings
- Schiphol Flight API: gate field, piers B-H; basic use free, commercial needs agreement; for helping passengers/collectors, with competitive analysis and commercial uses excluded; data may be stored at most 24 hours; "as is". Developer portal migrating in 2026 (re-register). — [Flight API conditions](https://developer.schiphol.nl/apis/flight-api/conditions), [General terms](https://developer.schiphol.nl/terms-and-conditions), [Business FAQs](https://schiphol.nl/en/developer-center/page/business-faqs-on-how-to-work-with-our-apis)
- FlightAware AeroAPI Personal License (July 2026): personal/home/recreational/academic use; allows storing data and derivative works; excludes distribution and commercial use; attribution required. Reported $5 monthly free credit (third-party, conflicting reports on higher tiers). `gate_origin` availability on personal tier not confirmed. — [Personal License PDF](https://www.flightaware.com/commercial/aeroapi/AeroAPI_Personal_License_Jul2026_v2.pdf), [AeroAPI](https://www.flightaware.com/aeroapi/)
- AviationStack: free plan listed at 100 requests (older sources say 500/month); responses carry departure/arrival terminal and gate, null if the airline has not reported; HTTPS on free plan disputed. — [AviationStack pricing](https://aviationstack.com/pricing)

### Inferences
- A distributed open-source app cannot embed any of these keys or cache their data under Schiphol/FlightAware terms; user-supplied keys are the only consistent pattern.

### Gaps
- Cirium and OAG flight-status API terms and prices not researched.

## 5. Connection data and airport maps

### Takeaway
OAG MCTs are commercial and unpublished; they give minutes per airport/terminal pair, not routes. No source on airport PDF map licensing was located.

### Cited Findings
- OAG says it holds over 157,000 industry-standard MCTs plus airline exceptions, configurable by carrier, terminal, equipment and codeshare; supplies GDS providers (Travelport). Licence terms and pricing not published; contact through the vendor. — [OAG MCT](https://www.oag.com/schedules/minimum-connection-times), [OAG MCT guide](https://www.oag.com/hubfs/Inbound-Services/OAG-Guide-to-MCTs-Explained.pdf), [Travelport deal](https://www.travelagentcentral.com/running-your-business/travelport-gds-selects-oag-airline-data-supply)

### Inferences
- Walking times between gates would have to be computed from geometry, not taken from MCT.

### Gaps
- No evidence located on airline/airport-published walking times, or terms of use on airport terminal-map PDFs.

## 6. Copyright and database-right limits

### Takeaway
In the US, bare facts such as positions are not copyrightable (Feist), though a map drawing or compilation may be thinly protected; the EU has a sui generis database right and the CJEU treated map-derived geographic data as protected extraction. Vendor APIs add contractual limits regardless.

### Cited Findings
- Commentary on Feist: uncreative listings of facts get no US protection; GIS databases may be protected as compilation or map but thinly; the US has no database right. — [Janssen & Dumortier via UIC repository](https://repository.law.uic.edu/jitpl/vol24/iss2/2), [OSM legal-talk](https://lists.openstreetmap.org/pipermail/legal-talk/2008-March/000844.html)
- EU Database Directive (1996) gives a 15-year renewable sui generis right against extraction/reutilisation of substantial parts; CJEU Freistaat Bayern v Verlag Esterbauer is read as holding map-derived geographic data protected independently of the map's copyright. — [Fieldfisher on CJEU case](https://www.fieldfisher.com/en/insights/fieldfisher-advises-ordnance-survey-on-landscape-changing-cjeu-case), [OSM case law](https://wiki.openstreetmap.org/wiki/Case_law)
- Schiphol and FlightAware terms retain ownership and restrict storage/redistribution (section 4); Eurocontrol EAD prohibits reselling.

### Inferences
- Observing and recording a handful of gate positions yourself is lowest-risk; tracing airport PDFs is a grey area (drawing copyright, EU database right if systematic extraction), particularly outside the US. Not legal advice.

### Gaps
- Nothing found on floor plans or architectural drawings specifically, tracing airport PDF maps, or per-country (Netherlands, Singapore, UK) positions. Needs a lawyer or per-airport permission if relied upon.
