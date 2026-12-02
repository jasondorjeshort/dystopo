---
date: 2026-12-02
kind: bug
related: []
---

# A long track, shown or recording, stays light on the map and the main thread

The owner, 2026-12-02: "I clicked show on an older track and the app ground nearly to a halt. It's important we remain responsive and do things like loading on secondary threads, but memory or cpu flooding are still hard to avoid." Not reproducible.

An independent read-only check (2026-12-02, after the owner asked for one) read the code at 79eda248; suspects: no simplification anywhere (`TrackOverlay.features` sends every point of every shown track as GeoJSON, rebuilt in `show()`); while recording, `refreshUi` (`Tracking.kt`) copies all live points once a second through `trackFor(activeId)` and computes gaps over the copy (twice with the recording's profile open); `liveData` carries the whole recording to `setGeoJson` from the main thread up to twice a second; a long flight at 1 s adds about 36,000 points per 10 hours, so the cost grows each tick. Opening an old track while recording adds a full `store.track` read and its profile.

Plan shape (one pass, measure first): a synthetic 50,000-point track and a long replay, timing the refresh and overlay ticks; then a cached simplified geometry per track and zoom, a live line grown incrementally, live stats without copying points. Treat as a bug.
