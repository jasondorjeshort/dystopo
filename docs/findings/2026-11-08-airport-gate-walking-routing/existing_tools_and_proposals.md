# Existing tools and proposals for gate-to-gate walking routing inside airports

Research depth: about 12 tool calls. Most claims are from search-result summaries plus a few page fetches; where a primary page was not read, that is marked. Date of research: 2026-11-05.

## Consumer products: do any give a real gate A to gate B route and time, and offline?

### Takeaway
Yes, several consumer products do. Flighty (July 2026), TripIt Pro (since 2017), FlightQueue (paid tier, gate positions from OpenStreetMap), United's app (7 hubs, 2025) and GateFit (2026) give gate-to-gate walking info. Google Maps and Apple Maps have airport indoor maps, but their gate-to-gate routing is only partly documented in what I found. Offline support is documented only for TripIt, and only for maps already opened.

### Cited Findings
- FlightQueue "Gate Walk Times" (Premium, listed at $6.99/month): gate-to-gate times for connections, longest walk per terminal, a warning when two gates need a train or bus. Gate positions come from OpenStreetMap contributors. Minutes are derived from distance at a rate "calibrated against the walk times airports publish themselves". Where an airport publishes its own times, it shows those unchanged (JFK, Newark and LaGuardia are the named examples). It claims accuracy "within a minute or two", which is a vendor claim. It shows distance only when the terminal for a gate is unknown. Coverage is strongest at large and mid-size airports. Offline behaviour is not stated. Read directly on the vendor page. — [FlightQueue](https://flightqueue.com/features/gate-walk-times)
- FlightQueue's JFK Terminal 8 page gives an example of gate 20 to gate 32, about 6-12 minutes over 480 m (search-result summary, page not fetched). — [FlightQueue JFK T8](https://flightqueue.com/john-f-kennedy-international-airport-terminal-8)
- Flighty "Connection Assistant" launched July 2026. It estimates arrival and departure gate, gate range and concourse from historical flight data, and rates a connection as relaxed, normal, tight or risky. It gives step-by-step instructions with walking directions, plus whether you must re-clear security or re-check a bag. The App Store listing says both gates are highlighted on a map with your live location. Reported through secondary coverage, and the paywall detail is unconfirmed. Whether the route is a drawn path or just a distance is unclear in what I read. — [9to5Mac](https://9to5mac.com/2026/07/07/flighty-update-adds-powerful-new-connection-assistant-feature/); [Euronews](https://www.euronews.com/travel/2026/07/08/this-flight-app-is-making-airport-connections-less-stressful); [FareCompare](https://www.farecompare.com/news/new-travel-app-feature-takes-the-stress-out-of-airport-connections/); [Thrifty Traveler](https://thriftytraveler.com/news/travel/flighty-upgrades-connection-assistant/); [App Store](https://apps.apple.com/app/apple-store/id1358823008)
- TripIt Pro "Interactive Airport Maps" (launched 2017, Pro subscription): estimated walking times between any two points, with gate-to-gate and terminal-to-terminal directions. The help page says internet is needed the first time a map is opened, then it is available offline for the rest of the trip. A 2023 user review claims gate-to-gate directions had been removed, which conflicts with the help page. — [TripIt help](https://help.tripit.com/en/support/solutions/articles/103000063375-interactive-airport-maps); [Android Central](https://www.androidcentral.com/tripit-launches-airport-map-navigation-pro-users); [PR Newswire](https://prnewswire.com/news-releases/tripit-pro-takes-the-hassle-out-of-getting-to-your-gate-300501448.html)
- United app (June 2025): a connections section with a countdown, "customized turn-by-turn directions" with estimated walk times, and flight status. Airports: Chicago O'Hare, Denver, Houston, Los Angeles, Newark, San Francisco, Washington Dulles. 350,000 beta users and a 98% connection success rate are United's own figures. The data source for the directions is not stated. — [AirlineGeeks](https://airlinegeeks.com/2025/06/25/airline-s-app-gives-countdown-walking-directions-to-connecting-flights/); [Skift](https://skift.com/2025/06/25/united-airlines-refreshes-app-with-new-features-for-connecting-flights/)
- GateFit (iOS, developer Trevor Lawrence / TREVBEATS MULTIMEDIA LLC, version 1.0 released 5 April, year not shown on the page): enter a current gate and destination gate and it maps direct, scenic or loop walking routes, framed as a fitness app. It claims "real gate data" without naming a source, and the listing is inconsistent on airport count (60 vs 51). Offline not stated. — [App Store](https://apps.apple.com/bb/app/gatefit/id6761311492)
- Google Maps Indoor Live View (AR walking guidance to gates, lounges and so on) was announced at Sydney Airport in December 2023. Older Google indoor maps for airports (for example Gatwick, Sydney, Broward) are venue-provided. Whether Maps computes a timed route from one arbitrary gate to another was not verified from a primary source. Reddit commenters say entering a gate number in walking mode navigates to it. — [Australian Traveller](https://australiantraveller.com/nsw/sydney/google-indoor-live-view-sydney-airport); [Gatwick](https://moodiedavittreport.com/gatwick-airport-unveils-europes-biggest-google-indoor-maps-and-indoor-streetview); [Sydney Airport](https://www.sydneyairport.com.au/corporate/media/corporate-newsroom/sydney-airport-introduces-indoor-google-maps-at-terminals)
- Apple Maps indoor maps: gates, security, lounges and shops, public areas only (including post-security). 34 airports at the December 2017 launch, and one 2022 analysis counted 122 airports. Whether it gives gate-to-gate turn-by-turn was not confirmed. — [AppleInsider](https://appleinsider.com/articles/17/12/14/apple-details-indoor-maps-coverage-of-34-airports-multiple-malls); [Apple Indoor Maps](https://register.apple.com/resources/indoor/program/indoor_maps); [Justin O'Beirne](https://justinobeirne.com/apple-maps-indoor-airport-map-coverage)
- Airport-owned apps: the Schiphol Wayfinding API (developer center) returns routes between points of interest with approximate walking times; it is an airport API, not open source (page returned 403 when fetched, so this is from a search snippet). The ATL app reportedly shows estimated walking times between gates (secondary claim only). — [Schiphol developer center](https://schiphol.nl/en/developer-center/page/our-wayfinding-api-explored)
- Commercial indoor-map vendors that sell airport wayfinding to airports: Mappedin and MapsPeople. — [Mappedin](https://www.mappedin.com/resources/blog/product-101-mappedin-airports/); [MapsPeople](https://www.mapspeople.com/industries/airport-spatial-data)

### Inferences
- The consumer products fall into two groups. One uses a proprietary or venue-supplied indoor map, such as TripIt, Apple, Google and airport apps. The other uses a crowd-sourced gate point with a distance-to-minutes conversion, such as FlightQueue. FlightQueue's design (OSM gate nodes plus calibrated speed) is the closest to what an OSM-based project could do.
- It is unclear whether FlightQueue uses a true indoor path or straight-line/graph distance between gate points. Its wording ("we hold the position of every gate") suggests position-based distance, not routing.

### Gaps
- Not checked at all: App in the Air, FLIO, LoungeBuddy, Delta Fly Delta, American, Lufthansa, Changi, Heathrow and DFW apps. GateGuru and FLIO status (defunct or not) is unconfirmed; I found no source on either.
- Offline behaviour of Flighty, FlightQueue, United and GateFit is not documented in what I read.
- A "gate2gate" app was mentioned by a Reddit commenter in a search summary only; unverified.

## Open-source and OSM tools

### Takeaway
I found no router or OSM map app that documents routing through terminals to gates, and no dedicated open-source airport gate-walking project. OSM has the tagging vocabulary (aeroway=gate, highway=footway + indoor=yes), but community threads show the data and engine support are patchy.

### Cited Findings
- OSM tags gates as aeroway=gate with ref=* on a node, defined as the bounded space in the terminal where passengers wait before boarding. — [OSM wiki Tag:aeroway=gate](https://wiki.openstreetmap.org/wiki/Tag:aeroway=gate)
- Community advice is to map interior walkways as highway=footway + indoor=yes, because routing engines do not use highway=corridor for walking routes (statements by a Lyft OSM policy lead and a forum poster). — [OSM help: airport terminal corridors](https://help.openstreetmap.org/questions/74003/airport-terminal-corridors); [community: jet bridge tagging](https://community.openstreetmap.org/t/aeroway-jet-bridge/5131)
- In the O'Hare thread, terminals had jetways added only as building=yes with indoor=corridor, and the suggestion was to draw jet bridges as footways. — [community: jet bridge tagging](https://community.openstreetmap.org/t/aeroway-jet-bridge/5131)
- A 2011 routing mailing-list exchange argued indoor routing over area polygons needs different algorithms and tooling. A 2013 Midway question showed OpenTripPlanner failing to route to the airport because routing data lagged OSM. — [OSM routing list 2011](https://lists.openstreetmap.org/pipermail/routing/2011-May/001141.html); [OSM help: Midway](https://help.openstreetmap.org/questions/21103/unable-to-make-routing-at-midway-airport/)
- Nominatim (2025) describes using entrance data for large sites such as airports so a router reaches the terminal, not a centroid; this is about arriving at the airport, not routing inside it. — [Nominatim](https://nominatim.org/2025/09/13/entrances.html)
- Academic overview of indoor spaces in OSM: "Indoor Spaces in OpenStreetMap". — [UdG](https://dugi-doc.udg.edu/handle/10256/7652)
- Generic open-source indoor routing exists but is not airport-specific: WayFinder (CuriosityWeekends, graph shortest path web app) and Navigine's open indoor routing library. A "Glidepath" hackathon project (HackTech, Oradea) claims browser airport routing, but I found no repository. — [WayFinder](https://github.com/CuriosityWeekends/WayFInder); [Navigine](https://navigine.com/open-source/)
- Organic Maps, CoMaps and OsmAnd searches turned up no issue or thread about gate routing; the one airport item was an unrelated Organic Maps fix for airport search results with empty names. — [Organic Maps news](https://2634212b.organicmaps.pages.dev/news)

### Inferences
- A gate-to-gate router for OSM would need a pedestrian graph through terminals. That is only as good as local indoor mapping, which varies by airport, and FlightQueue's disclaimer that coverage is strongest at large and mid-size airports points the same way.

### Gaps
- I did not read GraphHopper, Valhalla, OSRM, BRouter, OpenTripPlanner or openrouteservice docs or issue trackers directly; their indoor handling is unconfirmed (OTP does have some level/elevator support in general, but I did not verify airport use).
- No GitHub issue search was done on OsmAnd, Organic Maps, CoMaps, Maps.me or Magic Earth repos; "no result" means only that web search found none.
- OpenIndoor and indoor= routing projects were not researched.

## Web tools and tables for connection feasibility

### Takeaway
There are articles and studies of airport walking and layover needs, plus FlightQueue's web pages for gate walk times. I found no free web tool with an authoritative gate-pair distance table.

### Cited Findings
- Upgraded Points ranked 25 major US airports by recommended connection time using 14 factors, including terminal walking time (IAH longest, DCA shortest at about 50 minutes). Secondary news coverage. — [Upgraded Points](https://upgradedpoints.com/news/layover-time-study/)
- TripInfo published data on walks from check-in to the nearest and furthest gates at US airports. — [TripInfo](https://www.tripinfo.com/itm/articles/data-reveals-the-longest-and-shortest-us-airport-walks)
- A listicle-type page, "Airport Connection Time Planner", exists (low-quality site). — [agentcalc](https://agentcalc-cloudflare-public.pages.dev/airport-connection-time-planner)
- FlightQueue has per-terminal web pages (see above).
- Caveat repeated across articles: published walk times ignore crowds, construction and broken walkways.

### Inferences
- Most "how long between gates" content is anecdote or airport-level ranking, not a computed gate-pair table.

### Gaps
- No primary check of "can I make this connection" sites beyond these; minimum connection time (MCT) tables from airlines/IATA were not researched.

## Academic work

### Takeaway
Walking distance is a core cost in the airport gate assignment problem (a quadratic assignment problem), but I found no public dataset of real gate-to-gate distances; studies use synthetic data or private carrier data.

### Cited Findings
- Gate assignment minimizes total passenger walking distance: transfer passengers by gate-to-gate distance times transfer volume, others by distance from entrance or security to the gate. This makes it a quadratic assignment problem. — [arXiv 1301.3535](https://arxiv.org/pdf/1301.3535.pdf); [Virginia Tech QPAP model](https://vtechworks.lib.vt.edu/handle/10919/43811); [Bilkent](https://repository.bilkent.edu.tr/bitstream/11693/77571/3/Exact_and_heuristic_solution_approaches_for_the_airport_gate_assignment_problem.pdf)
- One US-hub study says earlier work used fictitious transfer data because carriers do not publish it; it obtained one day of real data from a major carrier but did not release it. — [Duke Scholars](https://scholars.duke.edu/publication/1493037)
- A 2024 Japanese study used Haneda Terminal 3 and found transfer volume had little effect there, because transfers pass security (conference abstract). — [JAMS abstract](https://jams.jp/scm/abstract/e-2024/abst2024-9.pdf)
- A 2023 paper used a Chinese airport dataset for stand assignment with boarding distance. — [Journal of Advanced Transportation, via DOAJ](https://doaj.org/article/93bcecf2f65b4dcc82a9680bda4719d0)

### Inferences
- The gate-distance matrices inside these papers are likely hand-measured per airport and small; none was confirmed to be downloadable.

### Gaps
- Not searched: passenger-flow simulation and airport indoor-navigation papers; whether Karsu 2021 (Omega) or Cai 2021 (IEEE Trans. Cybernetics) supplementary data exists was not verified.

## Public demand and abandoned attempts

### Takeaway
The need is visible in consumer press and travel forums (missed-connection anxiety), and products launched in 2025-2026 respond to it. I found no Hacker News or r/openstreetmap thread, and no documented failed attempts with reasons.

### Cited Findings
- Reddit threads (via a mirror, summarised by search) mostly share personal gate-to-gate times; commenters recommend Google Maps walking mode, FlightQueue and a "gate2gate" app. Not verified individually. — [Reddit mirror](https://reddit.sentinel-team.org/posts/1qqey4g/snapshots/2026-01-29T22%3A20%3A33.547081Z)
- Big-name moves: United (2025) and Flighty (2026) both shipped connection walking features, which suggests demand. — see consumer section.
- Reported accuracy limitation: estimates ignore crowds, construction, broken walkways. — [Dallas News](https://dallasnews.com/arts-entertainment/travel/2024/11/06/its-a-long-walk-through-the-airport-heres-your-survival-guide)

### Inferences
- Reasons attempts are hard, supported by the OSM threads: indoor data is sparse and inconsistent, routing engines ignore corridors, and air-side/security-zone and train/bus transfers complicate a pure walking graph (FlightQueue warns when gates need a train or bus).

### Gaps
- No Hacker News results (search tool did not index it well; hn.algolia.com not queried directly).
- No community.openstreetmap.org thread specifically requesting gate-to-gate routing found.
- No evidence found about defunct projects (GateGuru, FLIO) or reasons for abandonment.
