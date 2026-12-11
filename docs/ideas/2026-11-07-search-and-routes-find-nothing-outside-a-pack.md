---
date: 2026-11-07
kind: bug
related: [2026-11-04-areas-update-themselves-by-how-you-use-them.md]
---

# Search and routing find nothing where the map draws plenty: both index packs only, never the downloaded tiles

The owner, 2026-11-07 (v0.1.22-alpha), at a second airport: "Gate search worked in [the first airport] but not in
[the second], though both gates are on the map. This may be part of a pattern of map elements not being found
somehow. Other times routes aren't found even when they recently were and are very obvious." The screenshot
shows the gates E1 to E10 drawn and labelled, the chip reading "Online · no data here", and "No places match" for
"e5".

What the code does: the search index is built per vector archive, a pack's `.pmtiles`
(`androidApp/.../app/search/PlaceSearch.kt`, `ensure`: "decodes every tile at the top zoom and two lower ones" of
the archive; `shared`'s `search/`), and the routing graph likewise per pack (`routing/RoutePlanner.kt`, T149, T189).
A map the phone draws from the online tile cache, whether fetched by looking or saved by "Download this region"
as a tile area (T153's "Tiles only" path, every box over 3 degrees or 20,000 tiles), has no index and no graph: the
tiles are there, so the gates draw, and nothing reads them for search or routes. That is the pattern the owner
sees: where a pack covers the view (a server pack, an imported pair, or a small region that took the pack path),
search and routes work; where only tiles cover it, both fail, and nothing on screen says why. "No places match"
and a route that is not found read as the data's fault.

## Open

- Say why, first: a search over a view with no pack says "Search needs a map pack here; this area has map tiles
  only" (and the route card its equivalent, as T153's card already does when planning a download), with a link to
  Offline maps; the chip's card (T236) names whether the view has a pack.
- Then build from tiles: an index and a graph read from the cached tiles of a downloaded area (the cells idea's
  unit would bound the work), or the server building both for a tile area as it does for a pack (T189's shipped
  graph, ADR 0049); which, after a measurement of the index's and graph's size for a city-sized tile area on the
  phone (T149's limits).
- A device test: a view over an online-only airport, the gate drawn, `GET /search?q=` naming the reason.

2026-11-10 (triage): ~~say why, first~~ and the device test: built by T255 (`MapCoverage`, "Search needs an offline
map here; this area has map tiles only" with its Offline maps link, the route card's sentence, reason codes in
`GET /search` and the route reply). Left: searching and routing on tiles alone.

Came up again: 2026-11-24, the owner (screenshots from v0.1.43-alpha), at the phone's own place inside two drawn areas downloaded in direct mode, both rows reading "Map only" and "From direct://sources" in Offline maps (one under 1 GB at z8-15, one of tens of GB over a large part of the country): search says "Search needs an offline map here; this area has map tiles only", routes do not work, and the owner, online and holding the deepest download the app offers, called it "the original" issue. New: direct mode is now the common way a map gets onto the phone, so an area of tiles is the main case, not a side case; the routing graph from tiles is wanted as much as search; and the row's "Map only" does not tell the user that search and routes will not work there (say it on the row and in "Draw an area" before the download).

Came up again: 2026-11-24, the owner (v0.1.43-alpha, Horizon and Panorama screenshots at the same tile-only place). New: folded in from the idea of the blank Panorama and missing peaks at two overlapping downloads (deleted in this commit; git has it): the Panorama's blank was fixed by T340 (terrain draws on v0.1.43), and what is left is the peak read asking packs only (`HorizonData.kt:167`), so the Horizon view, the Panorama and the List name no peaks inside an area kept as tiles. This pass reads peak names from the area's vector tiles with search's index.

Priority: first in wave 49, by the owner's choice of 2026-11-24 (multiple choice); the pass takes the Horizon view's peaks from the same tile read, and the routing graph from tiles is measured and planned in it.

2026-11-29 (triage, taking in the two `New:` lines of 2026-11-26 and 2026-11-27 and the plan they answered): both
built in wave 49. T377 (claude-opus-5-5): search inside an area kept as tiles (an index from the area's cached vector
tiles, search's own coverage, the rewritten sentences, the debug fixture `POST /areas/fixture/tiles`). T378
(claude-opus-5-5): the peaks from an area's tiles (the Horizon view, the Panorama and the List read such an area
through T377's read, no index, in ADR 0066's lookup order; the names line names the area). Left: the routing graph
from tiles, still wanted (the owner, 2026-11-24). T377 measured it on the greenwich area (its merge commit,
47f65111): about 432,000 routable vertices in the 90 z14 tiles of a 93 square km box, a build peak of 172 MB fitted
and 258 MB with the margin (`RoutingGraphBuilder.estimatePeakBytes`), which fits the emulator's heap; a whole city is
past the one-pass builder's limit of about 1.2 million vertices (T149), so it needs ADR 0049's graph built by
partitions (its step C, which waits on the owner's z10 answer) or a graph a server ships, and direct mode has no
server.

Came up again: 2026-12-01, the owner (v0.1.48-alpha, after search was confirmed fixed on the phone): "Long routing (across the country) still doesn't work. Even with limited roads from a low res map it feels like it should." New: the owner chose, by multiple choice, "Both layers": the bounded pass above for full detail near a route's ends, plus a major-roads graph built from an area's coarse zooms (small enough for a phone at continental scale) for a long route's middle; a short proposal and critic settle how the two layers join before the build; after wave 52's release, task numbers from T412.

Came up again: 2026-12-11, a finding (`../findings/2026-12-02-the-views-read-different-positions-and-names.md`, resolved by T429 and T430, ADR 0077): whether place search reads online names or only packs, areas and the cache was left out of ADR 0077 as the owner's choice, and no Question for it stands yet; it is the one item of that finding still open.

Question: which way do routes inside an area kept as tiles go, now that one pass cannot build a city's graph on the
phone?
Options: (1) a bounded pass now, and the larger build as a proposal after it (recommended: the builder the app has
makes the graph from an area's tiles wherever its estimate fits the heap, which covers a backcountry area and part of
a town, and a larger area's row and the route card then say it is too large for routes on this phone; the two large
areas of 2026-11-24 are probably past that limit, which is why the proposal follows); (2) the proposal first and no
bounded pass: a graph built by partitions from an area's tiles (ADR 0049's step C carried to areas), one build for
every size; (3) wait: routes stay with offline maps, and an area's row keeps reading "no routes".

Answer: "Bounded pass now" (the owner, 2026-11-29, by multiple choice: option 1).
