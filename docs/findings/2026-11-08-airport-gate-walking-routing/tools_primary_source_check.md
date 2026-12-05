# Primary-source check: open-source tools, proposals and commercial claims for gate-to-gate airport walking routing

Date of research: 2026-11-05. Method: `gh` CLI (read-only), hn.algolia.com API, community.openstreetmap.org Discourse search API, direct curl of vendor pages, plus WebSearch where a page could not be fetched. GitHub's search quota (30/min) was hit once; I waited and re-ran the affected queries.

## 1. GitHub: dedicated projects and issues on routing-engine and map-app trackers

### Takeaway
No repository does airport gate-to-gate walking routing from OSM. The engine trackers hold generic indoor-routing issues (several concern airports or terminals only as examples) and none asks for gate routing. Every tracker's indoor routing is partial or unfinished.

### Cited Findings
- Valhalla: indoor support (corridors, stairs, elevators, escalators) was added in PR 3509. In July 2022 a maintainer said both room-to-room on one floor and across floors "should work already", but there is no way to select a level or floor for an origin or destination; where hallways on two floors overlap, the result depends on data ordering. — [valhalla #3650 "Indoor Navigation", open, created 2022-06-07](https://github.com/valhalla/valhalla/issues/3650); [valhalla #3469 "Indoor routing support proposal", closed, 2021-12-22](https://github.com/valhalla/valhalla/issues/3469)
- Valhalla: "Foot routing through access=private ways on airport tarmac", open, created 2025-07-22. It is about outdoor tarmac routing producing bogus paths, not terminals. — [valhalla #5399](https://github.com/valhalla/valhalla/issues/5399)
- Valhalla: "highway=corridor results in surface=compacted", open, 2024-09-26. — [valhalla #4905](https://github.com/valhalla/valhalla/issues/4905)
- GraphHopper: "Indoor Routing", open, created 2016-01-20. Maintainer text: indoor routing is "already possible in principle" because the graph is agnostic, but real-world use needs OSMReader support for indoor data, an elevation/level-aware location lookup, improved turn instructions and area routing. Earlier "Indoor routing" #215 (closed, 2014-05-29) and "Indoor new direction Instruction" #607 (closed, 2015-12-16). — [graphhopper #646](https://github.com/graphhopper/graphhopper/issues/646); [#215](https://github.com/graphhopper/graphhopper/issues/215); [#607](https://github.com/graphhopper/graphhopper/issues/607)
- OSRM: "Support foot routing along `highway=corridor`", closed, created 2021-10-04. The request names airports among the multimodal buildings that matter; it was closed (last update 2024-08-08), and I did not read the closing comment. "Indoor Navigation" #6257, closed, 2022-06-09. "Routing on aeroway runway & taxiways" #6288, closed, 2022-07-26. — [osrm #6142](https://github.com/Project-OSRM/osrm-backend/issues/6142); [#6257](https://github.com/Project-OSRM/osrm-backend/issues/6257); [#6288](https://github.com/Project-OSRM/osrm-backend/issues/6288)
- OpenTripPlanner: "can't route over indoor area" (London Bridge station areas), closed, created 2024-10-07; the issue states OTP 2.6.0 does not consider indoor areas. "Improved indoor navigation: Lifts, stairs and escalators", closed, 2025-08-28, last update 2025-12-19. "Improvements to indoors elevation handling", closed, 2024-09-26. — [OTP #6118](https://github.com/opentripplanner/OpenTripPlanner/issues/6118); [#6829](https://github.com/opentripplanner/OpenTripPlanner/issues/6829); [#6092](https://github.com/opentripplanner/OpenTripPlanner/issues/6092)
- BRouter: only "'indoor' to lookups.dat", closed, 2016-06-17. Nothing about airports. — [brouter #59](https://github.com/abrensch/brouter/issues/59)
- openrouteservice: search for "airport" returned two unrelated issues (#2109, #1196); search for "indoor" returned nothing. — [ors #2109](https://github.com/GIScience/openrouteservice/issues/2109)
- Organic Maps: "Add support for indoor routing", open, created 2022-10-03; "add support for indoor mapping", open, 2021-09-17; "List places inside big venues", open, 2024-09-19; "Better routing to the Airport destinations", open, 2023-09-23; "Bad routing in Madrid-Barajas Airport", open, 2024-08-24; "No route found from hk airport to hotel", open, 2024-09-18; "Foot routing through access=private ways on airport tarmac", open, 2021-09-11. All are about reaching or leaving airports, not gate routing. — [om #3523](https://github.com/organicmaps/organicmaps/issues/3523); [#1308](https://github.com/organicmaps/organicmaps/issues/1308); [#9321](https://github.com/organicmaps/organicmaps/issues/9321); [#6096](https://github.com/organicmaps/organicmaps/issues/6096); [#9080](https://github.com/organicmaps/organicmaps/issues/9080); [#9306](https://github.com/organicmaps/organicmaps/issues/9306); [#1284](https://github.com/organicmaps/organicmaps/issues/1284)
- OsmAnd: "Support for indoor maps", open, created 2017-03-17, updated 2026-10-08 (mentions routing as a "possible" extra). "Make airport searches search for terminals, not the center of the area including runways", open, 2016-10-27. "Investigate how far airport search results are from terminals and departures", open, created 2026-10-30 (investigation only, no code). — [OsmAnd #3559](https://github.com/osmandapp/OsmAnd/issues/3559); [#3210](https://github.com/osmandapp/OsmAnd/issues/3210); [#26873](https://github.com/osmandapp/OsmAnd/issues/26873)
- CoMaps: the GitHub repo is a read-only mirror (`has_issues: false`) of Codeberg (https://codeberg.org/comaps/comaps), so no issues could be searched on GitHub. Codeberg's API search returned HTTP 500 for my queries, so CoMaps is unchecked. — [GitHub mirror](https://github.com/comaps/comaps)
- Dedicated projects: repository searches turned up only gate-ASSIGNMENT optimisation (scheduling, e.g. [marco-cheung/airport-gate-assignment-problem](https://github.com/marco-cheung/airport-gate-assignment-problem), [burnpiro/airport-ai](https://github.com/burnpiro/airport-ai)), generic indoor routing ([Navigine/Indoor-Routing-Library](https://github.com/Navigine/Indoor-Routing-Library), [Esri/indoor-routing-xamarin](https://github.com/Esri/indoor-routing-xamarin), [select-8/pgrouting_functions](https://github.com/select-8/pgrouting_functions)) and two small terminal-wayfinding demo apps ([abdelrhmanhesham1/gate-buddy-frontend](https://github.com/abdelrhmanhesham1/gate-buddy-frontend), [Aurora-Bay-Airpot/aurora-passenger-app](https://github.com/Aurora-Bay-Airpot/aurora-passenger-app)); I did not open the last two. Code search for `aeroway=gate` returned only style files (Organic Maps/MAPS.ME icons, utymap, hootenanny mapcss) and taginfo data.

### Inferences
- Engines accept indoor graphs in principle (Valhalla most explicitly), but nobody has packaged an airport-specific pipeline, and level selection is the known weak point.

### Gaps
- Issue bodies of OSRM #6142, OTP #6829 and OsmAnd #3559 were read only as excerpts; comment threads (and why #6142 was closed) were not read.
- CoMaps (Codeberg) not searched. Maps.me and Magic Earth not searched.
- Searches cannot see private repos or code outside GitHub (GitLab, Codeberg).

### Exact queries run (all returned nothing relevant unless listed above)
- `gh search repos`: "airport gate walking" (0), "gate to gate routing" (0), "airport terminal routing osm" (0), "airport indoor routing gates" (0), "aeroway=gate routing" (0), "airport routing osm" (0), "airport walking" (0), "airport gate" (gate assignment only), "indoor routing", "terminal wayfinding", "layover", "connection walking time airport" (0), "airport osm indoor" (0), "airport pathfinding gates terminal" (0), "indoor osm routing" (0).
- `gh search issues` (global): "airport gate walking routing" (0), "gate to gate airport route" (0 relevant; "gate to gate" returned unrelated), "airport terminal indoor routing gates" (0).
- `gh search code`: "aeroway=gate routing", "aeroway gate walking" (style files only).
- `gh search issues "airport"` and `"indoor"` with `--repo` for graphhopper/graphhopper, valhalla/valhalla, Project-OSRM/osrm-backend, abrensch/brouter, opentripplanner/OpenTripPlanner, GIScience/openrouteservice, osmandapp/OsmAnd, organicmaps/organicmaps, comaps/comaps; plus "terminal gate" (graphhopper through ors, before the quota was hit) .

## 2. Hacker News

### Takeaway
Nothing on HN is a thread about gate-to-gate walking times, a tool for it, or an abandoned attempt. Hits are generic comments or old indoor-map news.

### Cited Findings
- "Prague Airport launches indoor terminal map in Apple Maps", 2020-01-16, 2 points. — [HN 22068009](https://news.ycombinator.com/item?id=22068009)
- "Apple Maps hopes to keep you from getting lost at the airport", 2017-12-15. — [HN 15934048](https://news.ycombinator.com/item?id=15934048)
- "Google Maps Takes a Stab at Bing with Indoor Maps Feature for Airports and Malls", 2011-11-29. — [HN 3291974](https://news.ycombinator.com/item?id=3291974)
- "United Rolls Out Tool to Prevent Missed Connections", 2019-06-17, 1 point. I did not open it. — [HN 20200651](https://news.ycombinator.com/item?id=20200651)
- "Bluetooth beacons power an augmented reality wayfinding at London's Airport", 2017-08-17 (Gatwick). — [HN 15034108](https://news.ycombinator.com/item?id=15034108)
- Two comments about open-source indoor web maps (a museum map project and a retail indoor-navigation startup); neither is about airports. — [HN 41789383](https://news.ycombinator.com/item?id=41789383); [HN 44755619](https://news.ycombinator.com/item?id=44755619)

### Inferences
- Zero Show HN or Ask HN hits for an OSM airport router suggests no visible attempt there; this is absence-of-evidence from a keyword search.

### Gaps
- Algolia full-text search matches comments loosely; a relevant comment could be missed.

### Exact queries (hn.algolia.com/api/v1/search, 8 hits each)
"airport gate walking time"; "airport indoor maps"; "airport terminal navigation"; "missed connection tool"; "gate to gate walking"; "airport OpenStreetMap indoor" (2 hits total); "airport wayfinding".

## 3. Reddit and community.openstreetmap.org

### Takeaway
No OSM forum thread asks for gate-to-gate routing. The forum's airport threads are about tagging entrances and jet bridges. Reddit could not be queried directly (the JSON endpoint returned an HTML page to my client); only indirect evidence from search.

### Cited Findings
- OSM forum: "Correct way to tag an airport jetway/jet bridge?" (2022-11-07); "Specify an entrance to an airport" (2024-10-09); "How to tag entrances for routing" (2026-01-26); "Entrance=entrance and how to map entrance only entrances" (2023-04-29); "[RFC] Feature Proposal - One-way for pedestrians" (2024-09-01). These show tagging/routing friction, not a gate-routing request. — [jetway](https://community.openstreetmap.org/t/correct-way-to-tag-an-airport-jetway-et-bridge/5131); [airport entrance](https://community.openstreetmap.org/t/specify-an-entrance-to-an-airport/119922); [entrances for routing](https://community.openstreetmap.org/t/how-to-tag-entrances-for-routing/141007)
- Reddit via search: commenters estimate gate-to-gate walks by hand and one advised entering the gate number in Google Maps walking mode. — [Reddit mirror, MSP thread](https://reddit.sentinel-team.org/posts/1qpbvyt/snapshots/2026-01-28T22%3A51%3A33.400908Z)

### Gaps
- No Reddit thread in r/openstreetmap, r/gis or r/programming was found or read directly; the "abandoned attempts and reasons" part is unanswered.

### Exact queries
OSM forum search API: "airport gate routing"; "gate to gate walking airport"; "indoor routing airport terminal". Reddit: direct search JSON failed; WebSearch "reddit OpenStreetMap airport gate routing walking time between gates".

## 4. OpenIndoor and indoor= (indoorequal.org)

### Takeaway
Neither is a router. indoor= is a viewer for OSM indoor data. openindoor.io is not a live project (a bare WordPress "Hello world" site).

### Cited Findings
- indoorequal.org's own meta description: "indoor= is a map that display indoor data from OpenStreetMap". The page is a JS app; I found no routing claim or roadmap in the served HTML (not a full read of the app). — [indoorequal.org](https://indoorequal.org/)
- openindoor.io, fetched 2026-11-05, shows a default WordPress site with one "Hello world!" post dated July 2026 and a Vietnamese-language theme menu; no product content. — [openindoor.io](https://openindoor.io/)

### Gaps
- No roadmap page was located for either; the GitHub repo search "openindoor" returned a large unreviewed list that I did not triage.

## 5. Commercial claims verified from primary pages

### Takeaway
FlightQueue and Flighty are verified against their own pages. FlightQueue is explicitly NOT turn-by-turn and uses OSM gate positions with a distance-to-minutes rate. Flighty's own help page describes step-based timing, not a gate-to-gate path. TripIt's help page still lists estimated walking times between any two points. Google and Apple official pages could not be read for gate-to-gate; only Apple's availability list was confirmed.

### Cited Findings
- FlightQueue (page fetched directly): "Gate positions come from OpenStreetMap contributors"; minutes are distance converted "using a rate calibrated against the walk times airports publish themselves"; airport-published times shown unchanged for JFK, Newark and LaGuardia; estimates "within a minute or two"; Premium $6.99/month. FAQ: "Is this the same as indoor navigation? No. We do not give you turn-by-turn directions inside the terminal." Cross-terminal pairs are not given a walking time; the page says which mode (train, bus, re-clear security). Attribution: the phrase "OpenStreetMap contributors" in the how-it-works step; the page HTML contains no "ODbL", no licence link and no "(c) OpenStreetMap" credit (the only "copyright" string was in generic markup). Terminal-map pages exist for ATL, DFW, LHR, SIN, CDG, AMS and Las Vegas. — [FlightQueue Gate Walk Times](https://flightqueue.com/features/gate-walk-times)
- LoungePair (not in the first pass): uses OSM for gates, roads and terminal outlines under ODbL, credits it in each image, publishes an alterations file, and states "Distances are measured in a straight line" and "A guide, not a navigation aid." Walking times and distances are LoungePair's own. — [LoungePair maps](https://www.loungepair.com/maps/)
- Flighty Connection Assistant (official help page): included with Flighty Pro, works for any airline and airport; a personalised estimate from route, airport, nationality, bag re-check, seat; steps may include deplaning, immigration, bag re-check, security, "transfer between terminals (walking, air train, shuttle bus, etc.)" and "reach your departure gate"; predicts gates from historical gates; uses MCT as baseline with status relaxed/normal/tight/at risk. The page text I read does not claim a drawn gate-to-gate path or per-gate walk distance. Offline: the separate help page says Flighty works offline using last-received data, which does not state that Connection Assistant works offline. — [Flighty Connection Assistant help](https://flighty.com/help/connection-assistant); [Flighty offline help](https://flighty.com/help/offline-mode)
- TripIt Pro Interactive Airport Maps (help page, "Modified Tue, Mar 24"; year not shown): search for a gate or amenity, step-by-step walking instructions, "Estimated walking times between any two points in the airport"; internet needed the first time, then offline for the rest of the trip; where no Pro map exists, only the Apple/Google/airport-provided interior is shown. The airport list is long (for example ATL, AMS, BOS, DEN, DFW). So the page still offers it as of its last edit, which contradicts the 2023 user claim noted in the first pass. — [TripIt help](https://help.tripit.com/en/support/solutions/articles/103000063375-interactive-airport-maps)
- Apple Maps: Apple's own feature-availability page has "Indoor Maps Airports" (it lists, for example, MAD, AMS, ATH, AUS, ZRH) and a separate malls list. Whether a user can route gate to gate is not stated on any Apple page I could read; the Apple support guide pages returned only the table of contents. A 2018 news report says walking directions to a boarding gate are possible. — [Apple feature availability](https://www.apple.com/ios/feature-availability/); [Geoawesomeness, 2017](https://geoawesomeness.com/how-to-use-apple-indoor-maps-in-airports/) (secondary)
- Google Maps: the support.google.com URLs I tried returned 404 and Google's blog URL 404'd; no official help page was read. News coverage: Indoor Live View (AR) at Sydney Airport in Nov/Dec 2023 works in walking mode to destinations such as gates. — [Pickr](https://www.pickr.com.au/news/2023/google-maps-adds-ar-live-view-directions-for-sydney-airport/); [Sydney Airport](https://www.sydneyairport.com.au/corporate/media/corporate-newsroom/sydney-airport-introduces-indoor-google-maps-at-terminals) (secondary). Whether a user can set a gate as origin and another as destination is unverified.
- United app: the United web page I guessed returned no response; the Skift page for the June 2025 announcement loaded but I read only its navigation. The claims in the first pass (7 hubs, turn-by-turn, walk times) therefore remain secondary. — [Skift](https://skift.com/2025/06/25/united-airlines-refreshes-app-with-new-features-for-connecting-flights/); [AirlineGeeks](https://airlinegeeks.com/2025/06/25/airline-s-app-gives-countdown-walking-directions-to-connecting-flights/)
- Schiphol Wayfinding API: schiphol.nl returns HTTP 403 to curl and to WebFetch; developer.schiphol.nl redirects to a login. A search snippet says it provides routes between POIs with approximate walking times. Unverified from the primary page. — [Schiphol developer center](https://schiphol.nl/en/developer-center/page/our-wayfinding-api-explored)

### Inferences
- FlightQueue's OSM attribution is the bare phrase, not an ODbL notice. Whether that meets ODbL attribution (which expects a credit and notice of the licence) is a legal question I did not research; LoungePair is a better-documented example of ODbL practice on the same data.
- Both OSM-gate commercial products use distance, not a computed path: FlightQueue says so outright and LoungePair says "straight line".

### Gaps
- Google's and Apple's official help pages, United's feature page, and Schiphol's API page could not be read.
- Flighty's release notes were not read; Flighty's Connection Assistant launch date (July 2026) is from the first pass's secondary coverage only.

## 6. Not-yet-checked products (one line each)

- App in the Air: shut down; the app was pulled from stores 19 Sept 2024 and sources disagree on whether data export lasted to 19 Oct 2024. Its domain now shows "LiFE in the Air", an airline inflight-retail SaaS. Defunct. — [AlternativeTo news](https://alternativeto.net/news/2024/9/app-in-the-air-to-shut-down-on-september-19-2024-users-advised-to-export-their-data-now); [appintheair.mobi](https://www.appintheair.mobi/)
- GateGuru (original, TripAdvisor): reported discontinued 18 Jan 2019 (secondary: AlternativeTo, PitchBook). An unrelated "GateGuru" (c) 2026 Lewis Meadows is on the App Store, a leave-for-airport timer. Original gateguru.com did not respond. Defunct (original). — [AlternativeTo](https://alternativeto.net/software/gateguru/about); [App Store](https://apps.apple.com/mx/app/gateguru/id6757622895)
- FLIO: flio.com returned a server error (HTTP 500, Passenger) on 2026-11-05; a PhocusWire article (undated) reports the company being sold to SOS Travel; the App Store listing exists but I did not read it. Status unclear, likely dormant. — [PhocusWire](https://www.phocuswire.com/flio-startup-airport-app); [App Store](https://apps.apple.com/gb/app/flio/id963836358)
- Delta (Fly Delta): interactive airport maps with walking directions, offline mode; a 2017 launch used LocusLabs wayfinding technology; a 2024 Delta page mentions wayfinding on the Today tab. Source mix is secondary and old. — [FutureTravelExperience 2017](https://www.futuretravelexperience.com/2017/02/delta-enhances-app-offline-airport-maps-wayfinding/); [APEX](https://apex.aero/?p=9705); [Delta](https://www.delta.com/content/www/en_US/mobile.html)
- American, Lufthansa, Heathrow, DFW apps: searched, no usable result; unverified.
- Changi (iChangi): only low-reliability 2026 blogs claim walking times to gates and AR; an older Changi press release describes terminal maps without turn-by-turn. Unverified. — [Changi press release](https://changi-airport.mynewsdesk.com/pressreleases/smoother-travelling-experience-with-new-ichangi-hd-app-for-ipad-801752)

### Exact web searches run
"GateGuru app discontinued shut down"; "App in the Air app shut down discontinued"; "Google Maps airport indoor directions gate to gate support"; "Apple Maps indoor maps airports directions between gates"; "support.google.com maps indoor maps airports Indoor Live View directions"; "Fly Delta app airport map walking directions gate connection"; "Changi Airport app indoor navigation gate walking time Heathrow app wayfinding DFW app"; "reddit OpenStreetMap airport gate routing walking time between gates"; "FLIO airport app discontinued Lufthansa app airport navigation gate walking".

## Overall answer to "do open-source tools or proposals exist?"
No open-source gate-to-gate airport router or proposal turned up in GitHub repo, issue and code searches, HN, or the OSM forum. What exists is (a) generic indoor-routing support, partial, in Valhalla, GraphHopper and OTP, with open issues, and (b) closed-source products that take OSM gate positions and convert distance to time (FlightQueue, LoungePair), which is the nearest thing to an OSM-based design in the wild.
