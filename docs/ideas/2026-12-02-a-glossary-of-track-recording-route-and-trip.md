---
date: 2026-12-02
kind: chore
related: []
---

# A glossary: track, recording, route, trip, waypoint, against GPX

The owner, 2026-12-02: "'track' (saved) and 'recording' (ongoing) are a bit different. Though recordings may be treated as tracks, I suppose. Of course 'route' is the other choice in the gpx format, along with...point?"

An independent read-only check (2026-12-02, after the owner asked for one) read the code at 79eda248: the interface uses track, recording, route, trip ("Download each trip's map"), flight and waypoint; track versus recording is consistent ("Recording now" / "Last track"); trip and route overlap for planned paths. GPX has trk (recorded), rte (planned), wpt (points). Wanted: a one-page glossary mapping the interface words to GPX, and a decision on trip versus route. Small.
