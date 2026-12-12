---
date: 2026-12-02
kind: chore
related: []
---

# A glossary: track, recording, route, trip, waypoint, against GPX

The owner, 2026-12-02: "'track' (saved) and 'recording' (ongoing) are a bit different. Though recordings may be treated as tracks, I suppose. Of course 'route' is the other choice in the gpx format, along with...point?"

An independent read-only check (2026-12-02, after the owner asked for one) read the code at 79eda248: the interface uses track, recording, route, trip ("Download each trip's map"), flight and waypoint; track versus recording is consistent ("Recording now" / "Last track"); trip and route overlap for planned paths. GPX has trk (recorded), rte (planned), wpt (points). Wanted: a one-page glossary mapping the interface words to GPX, and a decision on trip versus route. Small.

Question: which word does the interface use for a planned path, trip or route? The glossary itself is settled work, but
the wording is what users read, and it hinges on this choice. (a) route for a planned path, trip kept only where a
trip is a trip (the "Download each trip's map" string becomes "route's map"), then one glossary page in
`docs/reference/` mapping track, recording, route, waypoint and flight to GPX trk, rte and wpt (recommended: it matches
the GPX terms, so import, export and the help agree); (b) trip for the planned path, route only for GPX's rte on
import and export; (c) write the glossary of today's words and leave the overlap, noting it as known.

Answer: as recommended: "route" for a planned path, "trip" only where it is a trip, plus a glossary page (the owner, 2026-12-11).
